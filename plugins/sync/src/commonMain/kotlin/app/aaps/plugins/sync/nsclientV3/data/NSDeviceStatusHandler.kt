package app.aaps.plugins.sync.nsclientV3.data

import app.aaps.core.data.model.LiveSteps
import app.aaps.core.data.model.SC
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.OverviewData
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventNsClientStatusUpdated
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.workflow.CalculationWorkflow
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.nssdk.localmodel.devicestatus.NSDeviceStatus
import app.aaps.core.utils.safeGetString
import app.aaps.core.utils.safeGetStringAllowNull
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import app.aaps.plugins.sync.nsclientV3.NsWorkCounter
import app.aaps.plugins.sync.nsclientV3.workers.stepsFromPrimarySite
import app.aaps.core.objects.autoisf.legacyAutoIsfListValues
import app.aaps.core.objects.autoisf.loopPhoneRoleNames
import app.aaps.core.objects.notes.CareportalNoteStatus
import app.aaps.core.objects.notes.NoteSmsTexts
import app.aaps.core.objects.overview.MasterFreeStorage
import app.aaps.core.objects.overview.MasterGraphTimeZone
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.max
import kotlin.math.min

/*
{
    "_id": "594fdcec327b83c81b6b8c0f",
    "device": "openaps://Sony D5803",
    "pump": {
        "battery": {
            "percent": 100
        },
        "status": {
            "status": "normal",
            "timestamp": "2017-06-25T15:50:14Z"
        },
        "extended": {
            "Version": "1.5-ac98852-2017.06.25",
            "PumpIOB": 1.13,
            "LastBolus": "25. 6. 2017 17:25:00",
            "LastBolusAmount": 0.3,
            "BaseBasalRate": 0.4,
            "ActiveProfile": "2016 +30%"
        },
        "reservoir": 109,
        "clock": "2017-06-25T15:55:10Z"
    },
    "openaps": {
        "suggested": {
            "temp": "absolute",
            "bg": 115.9,
            "tick": "+5",
            "eventualBG": 105,
            "snoozeBG": 105,
            "predBGs": {
                "IOB": [116, 114, 112, 110, 109, 107, 106, 105, 105, 104, 104, 104, 104, 104, 104, 104, 104, 105, 105, 105, 105, 105, 106, 106, 106, 106, 106, 107]
            },
            "sensitivityRatio": 0.81,
            "variable_sens": 137.3,
            "COB": 0,
            "IOB": -0.035,
            "reason": "COB: 0, Dev: -18, BGI: 0.43, ISF: 216, Target: 99; Eventual BG 105 > 99 but Min. Delta -2.60 < Exp. Delta 0.1; setting current basal of 0.4 as temp. Suggested rate is same as profile rate, no temp basal is active, doing nothing",
            "timestamp": "2017-06-25T15:55:10Z"
        },
        "iob": {
            "iob": -0.035,
            "basaliob": -0.035,
            "activity": -0.0004,
            "time": "2017-06-25T15:55:10Z"
        }
    },
    "uploaderBattery": 93,
    "created_at": "2017-06-25T15:55:10Z",
    "NSCLIENT_ID": 1498406118857
}
 */
@Suppress("SpellCheckingInspection")
@SingleIn(AppScope::class)
@Inject
class NSDeviceStatusHandler(
    private val preferences: Preferences,
    private val config: Config,
    private val dateUtil: DateUtil,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val aapsLogger: AAPSLogger,
    private val persistenceLayer: PersistenceLayer,
    private val overviewData: OverviewData,
    private val calculationWorkflow: CalculationWorkflow,
    private val rxBus: RxBus,
    // Plain CoroutineScope: AppCoroutineBindings binds the one application scope under this type too.
    private val appScope: CoroutineScope,
    private val nsClientV3Plugin: () -> NSClientV3Plugin,
    private val activePlugin: ActivePlugin,
    private val profileUtil: ProfileUtil,
    private val apsResultProvider: () -> APSResult,
    // Deferred: the calculation reaches the plugins, and this handler belongs to one of them
    private val iobCobCalculator: () -> IobCobCalculator,
    // A device status that arrives on the websocket starts the two coroutines below. They are counted, so
    // Android keeps the CPU awake until they end.
    private val nsWorkCounter: NsWorkCounter
) {

    /** One batch is stored at a time, so the check for results already stored sees the batch before. */
    private val storeLock = Mutex()

    init {
        // The master's last free storage is shown again at once after a restart (2026-11-15, per explicit request)
        // Each change of the top bar's free storage (shown / greyed / missing) is logged, with why (2026-11-15, per explicit request)
        MasterFreeStorage.log = { aapsLogger.debug(LTag.NSCLIENT, it) }
        try {
            MasterFreeStorage.restore(preferences.get(StringNonKey.ClientMasterFreeStorage))
        } catch (error: Exception) {
            aapsLogger.warn(LTag.NSCLIENT, "Could not restore the master's free storage: ${error.message}")
        }
    }

    /** A live push and a downloaded batch both count. The status time is what the 9-minute check uses. */
    fun handleNewData(deviceStatuses: Array<NSDeviceStatus>) {
        val accepted = mutableListOf<ParsedDeviceStatus>()
        val apsResults = mutableListOf<ReceivedResult>()
        val unreadable = Unreadable()
        for (i in deviceStatuses.size - 1 downTo 0) {
            val nsDeviceStatus = deviceStatuses[i]
            try {
                // Decode the whole document first, so each part is updated only from a value that could be read.
                // A part that could not be read is skipped on its own and the rest still lands: a bad loop result
                // no longer costs the pump panel as well (2026-12-18).
                val parsed = parseDeviceStatus(nsDeviceStatus, unreadable)
                if (config.AAPSCLIENT) {
                    updatePumpData(nsDeviceStatus, parsed.pumpClock)
                    updateDeviceData(nsDeviceStatus, parsed.createdAt)
                    updateOpenApsData(nsDeviceStatus, parsed.suggested, parsed.enacted, apsResults)
                    updateUploaderData(nsDeviceStatus, parsed.createdAt)
                }
                if (config.APS) {
                    nsDeviceStatus.pump?.let { preferences.put(BooleanNonKey.ObjectivesPumpStatusIsAvailableInNS, true) }  // Objective 0
                    receiveLiveLoop(nsDeviceStatus, parsed.createdAt)
                }
                accepted += parsed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                unreadable.add("${nsDeviceStatus.device}: ${error.message ?: error::class.simpleName}")
            }
        }
        if (unreadable.count > 0)
            aapsLogger.warn(LTag.NSCLIENT, "Device statuses, parts skipped because they could not be read: ${unreadable.count}. The first: ${unreadable.first}")
        // This display field also works with older loop-result shapes the current APS parser cannot read.
        if (deviceStatuses.any { it.openaps?.suggested?.containsKey(MasterGraphTimeZone.FIELD) == true }) {
            takeMasterGraphTimeZone(deviceStatuses.asList(), preferences.get(StringKey.NsClientUrl).trim())
        }
        if (config.AAPSCLIENT && accepted.isNotEmpty()) {
            val trioStatuses = accepted.filter { it.status.device == "Trio" }
            if (trioStatuses.isNotEmpty()) {
                val points = trioStatuses.mapNotNull { parsed ->
                    val result = parsed.suggested ?: return@mapNotNull null
                    val timestamp = result.timestamp ?: return@mapNotNull null
                    val value = result.IOB?.takeIf { it.isFinite() } ?: return@mapNotNull null
                    GraphDataPoint(timestamp, value)
                }
                try {
                    processedDeviceStatusData.storeTrioIob(preferences.get(StringKey.NsClientUrl), points, dateUtil.now())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    aapsLogger.error(LTag.NSCLIENT, "Could not save reported Trio IOB", error)
                }
            }
            // One missed live push must not end the link. A downloaded status counts too.
            // The time on the status is used, not the time it was received. A status with no
            // time is skipped. A time older than 9 minutes does not keep the master reachable.
            val newestCreatedAt = accepted
                .mapNotNull { it.createdAt }
                .maxOrNull() ?: 0L
            if (newestCreatedAt > 0L) nsClientV3Plugin().bumpDevicestatusHeartbeat(newestCreatedAt)
            // Rebuild predictions once for the newest data in this batch.
            launchReceivedStatusWork("predictions") { calculationWorkflow.runOnReceivedPredictions(overviewData) }
            if (apsResults.isNotEmpty()) launchReceivedStatusWork("APS history") { storeApsResults(apsResults) }
            val noteReports = accepted
                .filter { it.suggested != null && it.status.device?.startsWith("openaps://") == true }
                .sortedByDescending { it.createdAt }
                .mapNotNull { it.status.openaps?.suggested?.get(CareportalNoteStatus.FIELD) }
            if (noteReports.isNotEmpty()) launchReceivedStatusWork("Careportal note text") {
                val now = dateUtil.now()
                val texts = mutableMapOf<Long, String>()
                noteReports.forEach { report ->
                    CareportalNoteStatus.decode(report, now).forEach { (time, text) ->
                        if (time !in texts) texts[time] = text
                    }
                }
                NoteSmsTexts.recoverMissing(preferences, texts, now)
            }
            rxBus.send(EventNsClientStatusUpdated())
        }
    }

    internal fun takeMasterGraphTimeZone(statuses: List<NSDeviceStatus>, site: String) {
        if (!config.AAPSCLIENT && (!config.APS || activePlugin.activePump.selectedActivePump() !is VirtualPump)) return
        if (site.isBlank() || site != MasterGraphTimeZone.selectedSite(preferences)) return
        takeMasterFreeStorage(statuses)
        val latestAllowed = dateUtil.now() + 5 * 60_000L
        val own = "openaps://${config.deviceModelForUpload}"
        statuses.mapNotNull { status ->
            val device = status.device ?: return@mapNotNull null
            if (!device.startsWith("openaps://") || device.equals(own, ignoreCase = true)) return@mapNotNull null
            val time = status.date ?: graphReportTime(status.createdAt) ?: return@mapNotNull null
            if (time in 1L..latestAllowed) time to status else null
        }.sortedBy { it.first }.forEach { (time, status) -> updateUploaderData(status, time) }
        val latest = statuses.asSequence().mapNotNull { status ->
            if (status.device?.startsWith("openaps://") != true) return@mapNotNull null
            val suggested = status.openaps?.suggested ?: return@mapNotNull null
            val field = suggested[MasterGraphTimeZone.FIELD] as? JsonPrimitive ?: return@mapNotNull null
            val zone = field.takeIf { it.isString }?.content?.let(MasterGraphTimeZone::parseZone) ?: return@mapNotNull null
            val reportTime = status.date ?: graphReportTime(status.createdAt) ?: graphReportTime(suggested.safeGetString("timestamp")) ?: return@mapNotNull null
            if (reportTime in 1L..latestAllowed) reportTime to zone else null
        }.maxByOrNull { it.first } ?: return
        launchReceivedStatusWork("master graph time zone") {
            MasterGraphTimeZone.saveNewest(preferences, site, latest.first, latest.second)
        }
    }

    /** The master's free storage, sent beside masterTimeZone (2026-11-14): keep the newest for the top-bar clock. */
    private fun takeMasterFreeStorage(statuses: List<NSDeviceStatus>) {
        val now = dateUtil.now()
        // A saved value first, so an older status after a restart cannot replace a newer saved one
        MasterFreeStorage.restore(preferences.get(StringNonKey.ClientMasterFreeStorage))
        var changed = false
        statuses.forEach { status ->
            if (status.device?.startsWith("openaps://") != true) return@forEach
            val suggested = status.openaps?.suggested ?: return@forEach
            val gb = (suggested[MasterFreeStorage.FIELD] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: return@forEach
            val at = status.date ?: graphReportTime(status.createdAt) ?: graphReportTime(suggested.safeGetString("timestamp")) ?: return@forEach
            if (MasterFreeStorage.remember(gb, at, now)) changed = true
        }
        // Saved, so a restart keeps showing it (2026-11-15, per explicit request)
        if (changed) preferences.put(StringNonKey.ClientMasterFreeStorage, MasterFreeStorage.encoded())
    }

    private fun graphReportTime(raw: String?): Long? = raw?.let {
        // runCatching would also swallow a CancellationException, and the read runs on the websocket coroutine:
        // a cancelled read would be logged as a bad date and the coroutine would carry on (2026-12-18).
        it.toLongOrNull() ?: try {
            dateUtil.fromISODateString(it)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            null
        }
    }

    private data class ParsedDeviceStatus(
        val status: NSDeviceStatus,
        val createdAt: Long?,
        val pumpClock: Long?,
        val suggested: RT?,
        val enacted: RT?
    )

    private fun parseDeviceStatus(status: NSDeviceStatus, unreadable: Unreadable): ParsedDeviceStatus {
        fun timestamp(value: String?, field: String): Long? = value?.let {
            val parsed = try {
                dateUtil.fromISODateString(it)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                null
            }
            // 2026-12-18: a part whose time cannot be read is skipped on its own, and the batch's one warning
            // names the field. This used to throw, and the catch in handleNewData then dropped the WHOLE
            // document, so a bad pump clock also cost the loop row, the uploader row and the IOB block.
            if (parsed == null || parsed <= 0L) {
                unreadable.add("$field \"$it\" from ${status.device}")
                null
            } else parsed
        }
        // 2026-12-18: the time of a device status is its `date`, and `created_at` is read only without it. It used to
        // be the other way round, and a `created_at` that could not be read threw, which made handleNewData drop the
        // WHOLE status: a client lost the master's pump, loop, uploader and IOB blocks together, silently, when a
        // Nightscout wrote created_at as a number. It is read leniently now, like the graph reads it a few lines above.
        val createdAt = status.date?.takeIf { it > 0L } ?: graphReportTime(status.createdAt)
        val pumpClock = timestamp(status.pump?.clock, "pump.clock")
        val suggestedClock = timestamp(status.openaps?.suggested?.safeGetString("timestamp"), "suggested.timestamp")
        val enactedClock = timestamp(status.openaps?.enacted?.safeGetString("timestamp"), "enacted.timestamp")
        val suggested = if (config.AAPSCLIENT && suggestedClock != null)
            status.openaps?.suggested?.let { readLoopResultOrNull(status, it, suggestedClock, "loop result", unreadable) } else null
        val enacted = if (config.AAPSCLIENT && enactedClock != null)
            status.openaps?.enacted?.let { readLoopResultOrNull(status, it, enactedClock, "enacted", unreadable) } else null
        return ParsedDeviceStatus(status, createdAt, pumpClock, suggested, enacted)
    }

    // Counted, so the Android service keeps the CPU awake until the work for a device status ends.
    private fun launchReceivedStatusWork(label: String, work: suspend () -> Unit) {
        nsWorkCounter.launch(appScope) {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                aapsLogger.error(LTag.NSCLIENT, "Received device status $label failed: ${error.message}")
            }
        }
    }

    /**
     * A loop result as it came with a device status. Older clients stored it with [deviceStatusTime], not
     * with the master's own time, so a result stored by them is found by that time.
     */
    private class ReceivedResult(val apsResult: APSResult, val deviceStatusTime: Long)

    /**
     * Stores the master's loop results that are not stored yet, then tells the calculation about them.
     *
     * The ISF for carbs is worked out from these, on the master from its own (`IsfForCarbs`), so the client
     * needs every one of them, older ones too: those that come with the 48 hours loaded after a start, and
     * those the master sent while this phone was offline. A result already stored comes again with every
     * load after a start and is skipped by its time.
     */
    private suspend fun storeApsResults(received: List<ReceivedResult>) = storeLock.withLock {
        val from = received.minOf { min(it.apsResult.date, it.deviceStatusTime) }
        val to = received.maxOf { max(it.apsResult.date, it.deviceStatusTime) }
        val stored = persistenceLayer.getLoopSensitivities(from, to).map { it.timestamp }.toSet()
        val newResults = received
            .filter { it.apsResult.date !in stored && it.deviceStatusTime !in stored }
            .map { it.apsResult }
            .distinctBy { it.date }
        newResults.forEach { persistenceLayer.insertOrUpdateApsResult(it) }
        newResults.minOfOrNull { it.date }?.let { iobCobCalculator().apsResultsStored(it) }
    }

    /**
     * What could not be read in one batch. Logged once at its end, not once for each document: a client loads
     * the last 48 hours after every start, and one kind of bad data is then in hundreds of them (#5414).
     */
    private class Unreadable {

        var count = 0
            private set
        var first: String? = null
            private set

        fun add(what: String) {
            if (count++ == 0) first = what
        }
    }

    private fun updateDeviceData(deviceStatus: NSDeviceStatus, createdAt: Long?) {
        createdAt ?: return
        processedDeviceStatusData.device?.let { if (createdAt < it.createdAt) return } // take only newer record
        deviceStatusDisplayName(deviceStatus.device)?.let {
            processedDeviceStatusData.device = ProcessedDeviceStatusData.Device(createdAt, it)
        }
    }

    private fun updatePumpData(nsDeviceStatus: NSDeviceStatus, clock: Long?) {
        val pump = nsDeviceStatus.pump ?: return
        clock ?: return
        processedDeviceStatusData.pumpData?.let { if (clock < it.clock) return } // take only newer record

        // create new status and process data
        processedDeviceStatusData.pumpData = ProcessedDeviceStatusData.PumpData().also { deviceStatusPumpData ->
            deviceStatusPumpData.clock = clock
            pump.status?.status?.let { deviceStatusPumpData.status = it }
            pump.reservoir?.let { deviceStatusPumpData.reservoir = it }
            pump.reservoirDisplayOverride?.let { deviceStatusPumpData.reservoirDisplayOverride = it }
            pump.battery?.percent?.let {
                deviceStatusPumpData.isPercent = true
                deviceStatusPumpData.percent = it
            }
            pump.battery?.voltage?.let {
                deviceStatusPumpData.isPercent = false
                deviceStatusPumpData.voltage = it
            }
            pump.extended?.let {
                val extended = StringBuilder()
                // Plain text, not HTML. This used to build "<b>key:</b> value<br>" and the overview
                // stripped the markup straight back out before showing it.
                //
                // The values are whatever uploaded this device status - another AAPS, an older one,
                // or a different app entirely - so anything they marked up is flattened here, at the
                // point the foreign data arrives, rather than at every place that displays it.
                it.keys.forEach { key -> extended.appendLine("$key: ${it[key].toPlainText()}") }
                deviceStatusPumpData.extended = extended.toString()
                deviceStatusPumpData.activeProfileName = it.safeGetStringAllowNull("ActiveProfile", null)
            }
        }
    }

    private var requestedTrioProfileForSite: String? = null

    /** A loop result this client cannot decode costs only that result, and names itself in the batch's warning. */
    private fun readLoopResultOrNull(status: NSDeviceStatus, data: JsonObject, clock: Long, what: String, unreadable: Unreadable): RT? =
        try {
            readLoopResult(status, data, clock)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            unreadable.add("$what from ${status.device}: ${error.message}")
            null
        }

    private fun readLoopResult(status: NSDeviceStatus, data: JsonObject, clock: Long): RT {
        if (status.device != "Trio") return RT.deserialize(data.toString()).apply { timestamp = clock }
        val site = preferences.get(StringKey.NsClientUrl)
        val units = trioSourceUnits(preferences.get(StringNonKey.NsClientTrioProfileUnits), site, clock)
        if (units == null && requestedTrioProfileForSite != site) {
            // Fetch the source profile again even when a previous build already imported it.
            requestedTrioProfileForSite = site
            nsClientV3Plugin().lastLoadedSrvModified.collections.profile = 0L
            aapsLogger.debug(LTag.NSCLIENT, "Trio target units are not known; source profile refresh requested")
        }
        return receivedLoopResult(status.device, data, units).apply { timestamp = clock }
    }

    /** @param apsResults collects the loop result of this device status, to be stored with the batch */
    private fun updateOpenApsData(nsDeviceStatus: NSDeviceStatus, suggested: RT?, enacted: RT?, apsResults: MutableList<ReceivedResult>) {
        if (suggested != null) {
            val clock = suggested.timestamp
            if (clock != null && clock > processedDeviceStatusData.openAPSData.clockSuggested) {
                processedDeviceStatusData.openAPSData.suggested = suggested
                storeReceivedAutoIsf(suggested, clock, enacted?.rate)
                mirrorAutomationStates(suggested)
                nsDeviceStatus.device?.let { storeReceivedSteps(it, clock, suggested.reason.toString()) }
                processedDeviceStatusData.openAPSData.clockSuggested = clock
                val report = nsDeviceStatus.openaps?.suggested
                val legacy = (report?.get("autoIsfSettingsSnapshot") as? JsonPrimitive)?.takeIf { it.isString }?.content
                val values = report?.get("autoIsfListValues") as? JsonObject
                // This display field is optional. A malformed entry must not affect the loop result.
                val snapshot = ProcessedDeviceStatusData.AutoIsfListSnapshot(
                    clock,
                    legacyAutoIsfListValues(legacy) + (values?.mapNotNull { (key, element) ->
                        (element as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { key to it }
                    }?.toMap().orEmpty())
                )
                processedDeviceStatusData.openAPSData.autoIsfListSnapshot.update { previous ->
                    if (previous == null || previous.timestamp < clock) snapshot else previous
                }
                if (processedDeviceStatusData.openAPSData.autoIsfListSnapshot.value === snapshot) copyLoopPhoneRoles(snapshot.values, clock)
            }
            // Stored also when older than the newest one, see storeApsResults
            if (clock != null) {
                val apsResult = apsResultProvider().with(suggested).apply {
                    // The time the master stored it with. The device status carries the time the loop
                    // finished, up to a few seconds later. The ISF for carbs puts every result into a
                    // 5 minute slot and a 24 hour window, and only the same time puts it into the same one.
                    suggested.deliverAt?.let { date = it }
                }
                when {
                    // A result that does not say which algorithm made it cannot be stored: `toDb` throws.
                    // It is still shown from the data above.
                    apsResult.algorithm == APSResult.Algorithm.UNKNOWN ->
                        aapsLogger.debug(LTag.NSCLIENT, "APS result without algorithm from ${nsDeviceStatus.device}, not stored")
                    // Calculated nothing, and the master did not store it either. Also shown from the data above.
                    apsResult.stoppedEarly -> Unit
                    else -> apsResults.add(ReceivedResult(apsResult, clock))
                }
            }
        }
        if (enacted != null) {
            val clock = enacted.timestamp
            if (clock != null && clock > processedDeviceStatusData.openAPSData.clockEnacted) {
                processedDeviceStatusData.openAPSData.enacted = enacted
                processedDeviceStatusData.openAPSData.clockEnacted = clock
            }
        }
    }

    /**
     * A full phone on the virtual pump keeps the live phone's loop row and step counts.
     * It does not copy the live phone's pump state, and it ignores its own Nightscout echo.
     */
    private fun receiveLiveLoop(deviceStatus: NSDeviceStatus, createdAt: Long?) {
        if (config.AAPSCLIENT) return
        if (activePlugin.activePump.selectedActivePump() !is VirtualPump) return
        val device = deviceStatus.device ?: return
        val own = "openaps://${config.deviceModelForUpload}"
        if (device != "Trio" && (!device.startsWith("openaps://") || device.equals(own, ignoreCase = true))) return
        if (device.startsWith("openaps://")) updateUploaderData(deviceStatus, createdAt)
        val suggested = deviceStatus.openaps?.suggested ?: return
        val timestamp = suggested.safeGetString("timestamp") ?: return
        val clock = runCatching { dateUtil.fromISODateString(timestamp) }.getOrNull() ?: return
        val now = dateUtil.now()
        if (clock <= 0L || clock > now) return
        val rt = runCatching { readLoopResult(deviceStatus, suggested, clock) }.getOrElse { error ->
            aapsLogger.error(LTag.NSCLIENT, "Live loop result was not stored: ${error.message}")
            return
        }
        val enactedRate = deviceStatus.openaps?.enacted?.let { e -> runCatching { readLoopResult(deviceStatus, e, clock).rate }.getOrNull() }
        storeReceivedAutoIsf(rt, clock, enactedRate)
        if (stepsFromPrimarySite(preferences.get(BooleanKey.NsClientSecondaryEnabled) && !preferences.get(BooleanKey.NsClientSecondaryGlucoseOnly)) &&
            preferences.get(BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual) &&
            now - clock <= LiveSteps.MAX_AGE_MS
        ) {
            storeReceivedSteps(device, clock, rt.reason.toString())
        }
    }

    /**
     * Step counts from the secondary Nightscout. Used only while that site is on, so a virtual
     * pump follows the live phone rather than this phone's own Nightscout.
     */
    /**
     * Returns one line saying what happened to each row, for the Nightscout log: why nothing was taken when this is
     * skipped, or how many rows came from this phone, were too old, had no loop result, had no step lines, or were kept.
     */
    fun takeLiveSteps(deviceStatuses: List<NSDeviceStatus>): String {
        if (stepsFromPrimarySite(preferences.get(BooleanKey.NsClientSecondaryEnabled) && !preferences.get(BooleanKey.NsClientSecondaryGlucoseOnly))) return "skipped: secondary site is off"
        if (!preferences.get(BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual)) return "skipped: step import is off"
        if (config.AAPSCLIENT) return "skipped: this is a client"
        if (activePlugin.activePump.selectedActivePump() !is VirtualPump) return "skipped: pump is not the Virtual pump"
        val now = dateUtil.now()
        val own = "openaps://${config.deviceModelForUpload}"
        var fromThisPhone = 0
        var notLoopPhone = 0
        var noLoopResult = 0
        var tooOld = 0
        var noStepLines = 0
        var kept = 0
        val otherPhones = mutableSetOf<String>()
        for (deviceStatus in deviceStatuses) {
            val device = deviceStatus.device
            if (device == null || !device.startsWith("openaps://")) {
                notLoopPhone++
                continue
            }
            if (device.equals(own, ignoreCase = true)) {
                fromThisPhone++
                continue
            }
            otherPhones += device
            val suggested = deviceStatus.openaps?.suggested
            val timestamp = suggested?.safeGetString("timestamp")
            val clock = timestamp?.let { runCatching { dateUtil.fromISODateString(it) }.getOrNull() }
            if (suggested == null || clock == null || clock <= 0L) {
                noLoopResult++
                continue
            }
            if (clock > now || now - clock > LiveSteps.MAX_AGE_MS) {
                tooOld++
                continue
            }
            val reason = runCatching { RT.deserialize(suggested.toString()).reason.toString() }.getOrNull()
            if (reason == null) {
                noLoopResult++
                continue
            }
            if (storeReceivedSteps(device, clock, reason)) kept++ else noStepLines++
        }
        return "own=$fromThisPhone, other phones=${otherPhones.ifEmpty { "none" }}, no loop result=$noLoopResult, " +
            "older than 20 min=$tooOld, no step lines=$noStepLines, kept=$kept, not a loop phone=$notLoopPhone"
    }

    /** True when the reason had the step lines and the sample was queued for storing. */
    private fun storeReceivedSteps(device: String, clock: Long, reason: String): Boolean {
        val buckets = LiveSteps.buckets(reason)
        if (!LiveSteps.hasDosingBuckets(buckets)) return false
        launchReceivedStatusWork("steps") {
            val already = persistenceLayer.getStepsCountFromTimeToTime(clock, clock)
            if (already.any { it.timestamp == clock && it.device.equals(device, ignoreCase = true) }) return@launchReceivedStatusWork
            persistenceLayer.insertOrUpdateStepsCounts(
                listOf(
                    SC(
                        timestamp = clock,
                        duration = 5 * 60_000L,
                        steps5min = buckets.getValue(5),
                        steps10min = buckets[10] ?: 0,
                        steps15min = buckets.getValue(15),
                        steps30min = buckets.getValue(30),
                        steps60min = buckets.getValue(60),
                        steps180min = buckets.getValue(180),
                        device = device
                    )
                )
            )
        }
        return true
    }

    /** A client, or a full phone on the virtual pump, keeps the live phone's loop row. */
    private fun keepsReceivedAutoIsf(): Boolean {
        if (config.AAPSCLIENT) return true
        if (!config.APS) return false
        return activePlugin.activePump.selectedActivePump() is VirtualPump
    }

    /**
     * A client keeps a read-only copy of the loop phone's automation states, from its newest loop result (2026-10-21, per
     * explicit request). The States dialog then shows the loop phone's real values; only the loop phone changes them.
     */
    private fun mirrorAutomationStates(rt: RT) {
        if (!config.AAPSCLIENT) return
        val values = rt.automationStatesValues ?: return
        val current = rt.automationStatesCurrent ?: return
        if (preferences.get(StringNonKey.AutomationStateValues) != values) preferences.put(StringNonKey.AutomationStateValues, values)
        if (preferences.get(StringNonKey.AutomationCurrentStates) != current) preferences.put(StringNonKey.AutomationCurrentStates, current)
    }

    private fun storeReceivedAutoIsf(rt: RT, clock: Long, enactedRate: Double?) {
        if (!keepsReceivedAutoIsf()) return
        val row = receivedAutoIsfRow(clock, rt, enactedRate) { profileUtil.convertToMgdl(it, profileUtil.units) } ?: return
        launchReceivedStatusWork("AutoISF history") {
            val already = persistenceLayer.getAutoIsfValuesFromTimeToTime(clock, clock)
            if (already.any { it.timestamp == clock }) return@launchReceivedStatusWork
            persistenceLayer.insertAutoIsfValue(row)
        }
    }

    /**
     * 2026-11-26, per explicit request: a client keeps the loop phone's coded profile roles as its own, so its roles list, tier
     * chip, Settings and exports show Live's names (a v3 Live never sends its settings the v4 way, so clients kept their
     * built-in defaults). Written as received from sync: nothing is sent back. A role picked on the client still goes to Live
     * as the usual SetRole note, and comes back here once Live has applied it.
     */
    private fun copyLoopPhoneRoles(values: Map<String, String>, clock: Long) {
        if (!config.AAPSCLIENT) return
        loopPhoneRoleNames(values).forEach { (key, name) ->
            if (preferences.get(key) != name) {
                preferences.putRemote(key, name, clock)
                aapsLogger.info(LTag.NSCLIENT, "Loop phone role ${key.key} = '$name' kept on this client")
            }
        }
    }

    /**
     * 2026-11-26, per explicit request: the loop phone's battery history, oldest first, so the battery forecast ("Bat%=NN to
     * HHMM") starts at the real unplug time after this client starts, not at its first reading. Live sends isCharging with every
     * status, so the change from charging to unplugged is in this history. Each phone's readings are replayed into a fresh
     * forecast, and the reading this client held already goes on top when it is newer. Only "openaps://" phones.
     */
    fun seedUploaderBattery(statuses: List<NSDeviceStatus>) {
        data class Reading(val clock: Long, val battery: Int, val charging: Boolean?)
        statuses.mapNotNull { status ->
            val device = status.device?.takeIf { it.startsWith("openaps://") } ?: return@mapNotNull null
            val clock = status.date ?: graphReportTime(status.createdAt) ?: return@mapNotNull null
            val battery = status.uploaderBattery ?: status.uploader?.battery ?: return@mapNotNull null
            device to Reading(clock, battery, status.isCharging)
        }.groupBy({ it.first }, { it.second }).forEach { (device, readings) ->
            val held = processedDeviceStatusData.uploaderMap[device]?.let { Reading(it.clock, it.battery, it.isCharging) }
            val uploader = ProcessedDeviceStatusData.Uploader()
            (readings.sortedBy { it.clock } + listOfNotNull(held)).forEach { reading ->
                if (reading.clock > uploader.clock) {
                    uploader.battery = reading.battery
                    uploader.clock = reading.clock
                    uploader.isCharging = reading.charging
                    uploader.batteryEstimate.record(reading.clock, reading.battery, reading.charging)
                    uploader.chargingHistory.record(reading.clock, reading.charging)
                }
            }
            if (uploader.clock > 0L) processedDeviceStatusData.uploaderMap[device] = uploader
            aapsLogger.debug(LTag.NSCLIENT, "Battery history of $device: ${readings.size} readings, unplugged ${uploader.batteryEstimate.unpluggedSnapshot().ifEmpty { "not known" }}")
        }
    }

    private fun updateUploaderData(nsDeviceStatus: NSDeviceStatus, clock: Long?) {
        clock ?: return
        val device = nsDeviceStatus.device ?: return
        val battery = nsDeviceStatus.uploaderBattery ?: nsDeviceStatus.uploader?.battery ?: return
        val isCharging = nsDeviceStatus.isCharging

        var uploader = processedDeviceStatusData.uploaderMap[device]
        // check if this is new data
        if (uploader == null || clock > uploader.clock) {
            if (uploader == null) uploader = ProcessedDeviceStatusData.Uploader()
            uploader.battery = battery
            uploader.clock = clock
            uploader.isCharging = isCharging
            uploader.batteryEstimate.record(clock, battery, isCharging)
            uploader.chargingHistory.record(clock, isCharging)
            processedDeviceStatusData.uploaderMap[device] = uploader
        }
    }
}

/** Known loop uploaders use different device-name formats. */
internal fun deviceStatusDisplayName(device: String?): String? = when {
    device == "Trio" -> device
    device?.startsWith("openaps://") == true -> device.removePrefix("openaps://")
    else -> null
}

/**
 * Flattens any markup a foreign uploader put in a device-status value.
 *
 * Kept identical to what the overview used to do before showing the text, so nothing that renders
 * correctly today starts showing raw tags.
 */
private fun Any?.toPlainText(): String =
    toString()
        .replace("<br>", "\n")
        .replace(Regex("<[^>]*>"), "")
        .replace("&nbsp;", " ")
