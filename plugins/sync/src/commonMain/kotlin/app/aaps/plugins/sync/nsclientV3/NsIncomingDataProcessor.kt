package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.alerts.NightscoutAnnouncements
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.insulin.InsulinType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.smoothing.DisplayRawSmoothing
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.DoubleNonKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.plugins.sync.SyncStrings
import app.aaps.plugins.sync.nsclientV3.data.trioProfileUnitsRecord
import app.aaps.plugins.sync.nsclientV3.data.trioPushInfoRecord
import app.aaps.core.utils.calibratedLibre
import app.aaps.core.utils.libreSpecial
import app.aaps.core.nssdk.localmodel.entry.NSMbgV3
import app.aaps.core.nssdk.localmodel.entry.NSSgvV3
import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.localmodel.treatment.NSBolus
import app.aaps.core.nssdk.localmodel.treatment.NSBolusWizard
import app.aaps.core.nssdk.localmodel.treatment.NSCarbs
import app.aaps.core.nssdk.localmodel.treatment.NSEffectiveProfileSwitch
import app.aaps.core.nssdk.localmodel.treatment.NSExtendedBolus
import app.aaps.core.nssdk.localmodel.treatment.NSOfflineEvent
import app.aaps.core.nssdk.localmodel.treatment.NSProfileSwitch
import app.aaps.core.nssdk.localmodel.treatment.NSTemporaryBasal
import app.aaps.core.nssdk.localmodel.treatment.NSTemporaryTarget
import app.aaps.core.nssdk.localmodel.treatment.NSTherapyEvent
import app.aaps.core.nssdk.localmodel.treatment.NSTreatment
import app.aaps.core.objects.extensions.fromStoredJson
import app.aaps.core.ui.CoreUiStrings
import app.aaps.plugins.sync.nsclientV3.extensions.toBolus
import app.aaps.plugins.sync.nsclientV3.extensions.toBolusCalculatorResult
import app.aaps.plugins.sync.nsclientV3.workers.SecondaryRawStore
import app.aaps.plugins.sync.nsclientV3.workers.fillMissingRaw
import app.aaps.plugins.sync.nsclientV3.workers.glucoseFromSecondarySite
import app.aaps.plugins.sync.nsclientV3.workers.rawFromSecondarySite
import app.aaps.plugins.sync.nsclientV3.workers.rawIsCopyOfSgv
import app.aaps.plugins.sync.nsclientV3.extensions.toCAL
import app.aaps.plugins.sync.nsclientV3.extensions.toCarbs
import app.aaps.plugins.sync.nsclientV3.extensions.toEffectiveProfileSwitch
import app.aaps.plugins.sync.nsclientV3.extensions.toExtendedBolus
import app.aaps.plugins.sync.nsclientV3.extensions.toFood
import app.aaps.plugins.sync.nsclientV3.extensions.toGV
import app.aaps.plugins.sync.nsclientV3.extensions.toProfileSwitch
import app.aaps.plugins.sync.nsclientV3.extensions.toRunningMode
import app.aaps.plugins.sync.nsclientV3.extensions.toTemporaryBasal
import app.aaps.plugins.sync.nsclientV3.extensions.toTemporaryTarget
import app.aaps.plugins.sync.nsclientV3.extensions.toTherapyEvent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.max

@SingleIn(AppScope::class)
@Inject
class NsIncomingDataProcessor(
    private val aapsLogger: AAPSLogger,
    private val nsClientSource: NSClientSource,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val nsClient: NsClient,
    private val profileFunction: ProfileFunction,
    private val profileRepository: ProfileRepository,
    private val storeDataForDb: StoreDataForDb,
    private val config: Config,
    private val profileStoreProvider: () -> ProfileStore,
    private val notificationManager: NotificationManager,
    // A provider: the alert core reaches the Nightscout client through the shared silence link
    private val nightscoutAnnouncements: () -> NightscoutAnnouncements,
    private val nsClientRepository: NSClientRepository,
    private val displayRawSmoothing: DisplayRawSmoothing,
    private val secondaryRawStore: SecondaryRawStore,
    private val rh: TextResolver,
    private val fullSyncSources: FullSyncSources
) {

    /**
     * Insulin to stamp on an incoming record that carries none — uploaded by an older AAPS or by a non-AAPS
     * client. `BS.iCfg` / `PS.iCfg` / `EPS.iCfg` are non-null, so the alternative to guessing here is discarding
     * the record, and losing the user's history on a restore is the worse outcome.
     *
     * The running profile's insulin is the best available answer, but it is still only a guess: for a record
     * from months ago the correct value is whatever was in force *then*, which would need a suspending,
     * per-record `getProfile(timestamp)` — and on the full sync of a fresh install that history has not been
     * imported yet anyway. [InsulinType.OREF_RAPID_ACTING] backstops exactly that case (nothing in force,
     * because the very profile switches that would establish it are arriving in this same batch); it matches
     * what a fresh install seeds, with the same translated name. Read per record, not hoisted, so records later
     * in a batch pick up a profile switch that landed earlier in it.
     *
     * [recordDia] is the DIA a profile switch from AAPS 3.x carries itself, and it wins: it is the DIA that
     * record was dosed with. Then the running insulin's name cannot go with it, because a name carries its
     * curve ("… 75m 6h U100"), so the insulin is named after its peak. The concentration is 1.0: a record
     * from 3.x is older than concentration, and 1.0 leaves its doses as they were.
     */
    private fun fallbackICfg(recordDia: Double? = null): ICfg {
        // Fork: on a read-only client the insulin chosen in Insulin settings comes first. Its master (v3) sends no insulin
        // at all, so the running profile's insulin here is itself only an earlier guess.
        val running = readOnlyClientICfg() ?: profileFunction.runningICfg.value ?: InsulinType.OREF_RAPID_ACTING.getICfg(rh)
        if (recordDia == null) return running
        return ICfg(
            insulinLabel = rh.gs(InsulinType.fromPeak(running.insulinPeakTime).label),
            insulinEndTime = (recordDia * 3600 * 1000).toLong(),
            insulinPeakTime = running.insulinPeakTime,
            concentration = 1.0
        )
    }

    private fun readOnlyClientICfg(): ICfg? =
        if (config.AAPSCLIENT && preferences.get(BooleanKey.NsClientReadOnlyClient))
            ICfg.fromStoredJson(preferences.get(StringNonKey.ReadOnlyClientInsulin))
        else null

    /** The time of the newest announcement raised, so one that arrives again (a reload, a reconnect) does not ring again. */
    private var lastAnnouncementAt = 0L

    /**
     * A careportal announcement as a WARNING alert: one chime and a card, ended by the user's answer
     * (`_docs/ALARMS.md`, step 3). Only one from the last hour: an older one is history, not news.
     */
    private fun announce(therapyEvent: TE) {
        if (!preferences.get(BooleanKey.NsClientNotificationsFromAnnouncements)) return
        val now = dateUtil.now()
        if (therapyEvent.timestamp + T.mins(ANNOUNCEMENT_VALID_MINUTES).msecs() <= now) return
        if (therapyEvent.timestamp <= lastAnnouncementAt) return
        lastAnnouncementAt = therapyEvent.timestamp
        nightscoutAnnouncements().announce(therapyEvent.timestamp, therapyEvent.note ?: "")

    }

    /**
     * Whether BG from Nightscout is taken: when Nightscout is the BG source (always on a client), or during
     * a Full sync. A removed reading follows the same rule as a new one, so a phone that does not take BG
     * from Nightscout cannot lose its readings to a delete made there. In a Full sync a master then takes only
     * the readings an AAPS master wrote, see [takesInFullSync].
     */
    fun acceptsGlucose(doFullSync: Boolean): Boolean =
        nsClientSource.isEnabled() || doFullSync

    /**
     * Whether a Full sync on a master takes a record written by [subject]: only when an AAPS master wrote it, see
     * [FullSyncSources]. A record without a subject (written through API v1) is not taken.
     */
    private fun takesInFullSync(subject: String?): Boolean = fullSyncSources.accepts(subject)

    /**
     * Preprocess list of SGVs
     *
     * @param advanceInitialLoadCursor true only for the REST load that pages forward through history.
     *   It moves the first-load cursor to the newest record seen, so the next page starts after this
     *   one. A live websocket frame must NOT pass true: during a first load it would jump the cursor
     *   to now, and the whole history behind it - profile switches included - is then never fetched.
     *   Defaults to false so a new caller cannot cause that by forgetting.
     *
     * @return true if there was a reading with a valid time, also one a Full sync left out: the REST load then
     *   goes on to the next page
     */
    fun processSgvs(sgvs: Any, doFullSync: Boolean, fromLiveSite: Boolean = false, advanceInitialLoadCursor: Boolean = false): Boolean {
        // Objective0
        preferences.put(BooleanNonKey.ObjectivesBgIsAvailableInNs, true)

        // The second site is the glucose source. Main-site readings are dropped.
        // A full app often has xDrip selected and "Receive CGM" off, so a live-site
        // batch must still be stored. Otherwise the switch downloads glucose and throws it away.
        if (!fromLiveSite && !doFullSync && bgFromLiveSite()) return false
        if (!fromLiveSite && !acceptsGlucose(doFullSync)) return false

        var latestDateInReceivedData: Long = 0
        // Counts only (2026-10-27, per explicit request): the whole page made lines of up to 160 KB, so during a first load
        // the 5 MB log rolled over every 30 seconds and a crash was gone before it could be read
        aapsLogger.debug(LTag.NSCLIENT, "Received NS Data: ${if (sgvs is List<*>) batchSpan(sgvs.size, sgvs.mapNotNull { (it as? NSSgvV3)?.date }) else sgvs::class.simpleName}")
        val glucoseValues = mutableListOf<GV>()

        if (sgvs is List<*>) { // V3 client

            val rawFill = !fromLiveSite && rawFromSecondarySite(
                preferences.get(BooleanKey.NsClientSecondaryEnabled),
                preferences.get(BooleanKey.NsClientRawFromSecondary)
            )
            // Every reading with a time counts, also one older than a reading before it in the list. The REST
            // load after the first one (entries/history) comes in the order Nightscout stored the records
            // (srvModified), not in reading time: a backfilled reading, or a change to an older one (a new
            // value, a removal), comes after a newer reading. The newest time was also used as a filter
            // here (since a8fc73c8ad, 2023), so those were dropped, and the load cursor moved past them for
            // good (#5664). The newest time is still tracked, for the first load cursor and the alarms below.
            val notAfter = dateUtil.now() + T.mins(1).msecs()
            // Nightscout as the BG source takes every reading; a Full sync without it only those of a master. A
            // reading that is not taken still moves the newest time, so the load goes on to the next page.
            // The live (second) site's BG is never filtered by writer: the user chose that site as the BG source
            // (2026-12-11 merge, secondary NS plan).
            val everyReading = nsClientSource.isEnabled() || fromLiveSite
            for (i in 0 until sgvs.size) {
                val nsSgv = sgvs[i] as NSSgvV3
                val sgv = nsSgv.toGV()
                // Trio's site writes filtered and unfiltered as copies of sgv. That is no raw, so the second site fills it.
                if (rawFill && nsSgv.rawIsCopyOfSgv()) {
                    sgv.noise = null
                    sgv.raw = null
                }
                // The id on a live-site reading belongs to that other Nightscout.
                // The uploader skips any glucose that already has an id, so the
                // main site never receives it. Drop the other id here. A later
                // upload then stores this site's own id on the same row.
                if (fromLiveSite) sgv.ids.nightscoutId = null
                if (sgv.timestamp in 1..<notAfter) {
                    if (everyReading || takesInFullSync(nsSgv.subject)) glucoseValues += sgv
                    latestDateInReceivedData = max(latestDateInReceivedData, sgv.timestamp)
                } else
                    aapsLogger.debug(LTag.NSCLIENT, "Ignoring record with wrong timestamp: $sgv")
            }
        }
        if (latestDateInReceivedData > 0 && advanceInitialLoadCursor) nsClient.updateLatestBgReceivedIfNewer(latestDateInReceivedData)
        if (glucoseValues.isNotEmpty()) {
            // xDrip on this phone is already dropped while the live site supplies BG.
            // Do not run that slope on the live site's own glucose. The number would
            // follow the slope switch and look like an xDrip reading.
            if (!fromLiveSite && preferences.get(BooleanKey.FslApplySmoothing) && !config.AAPSCLIENT) applyLibre(glucoseValues)
            // After the Libre step, which keeps the reading's own value as its raw: only a reading still without raw takes
            // the secondary site's reading of the same minute (iOS, see SecondaryRawStore). The BG value is never changed.
            if (!fromLiveSite && rawFromSecondarySite(preferences.get(BooleanKey.NsClientSecondaryEnabled), preferences.get(BooleanKey.NsClientRawFromSecondary))) {
                val filled = fillMissingRaw(glucoseValues, secondaryRawStore.snapshot()).associateBy { it.timestamp }
                for (i in glucoseValues.indices) filled[glucoseValues[i].timestamp]?.let { glucoseValues[i] = it }
            }
            storeDataForDb.addToGlucoseValues(glucoseValues)
        }
        // A page whose readings were all left out still lets the load go on
        return latestDateInReceivedData > 0
    }

    private fun bgFromLiveSite(): Boolean = glucoseFromSecondarySite(
        preferences.get(BooleanKey.NsClientSecondaryEnabled),
        preferences.get(BooleanKey.NsClientBgFromLiveSite),
        preferences.get(BooleanKey.NsClientRawFromSecondary),
    )

    // Raw Libre becomes slope * value + offset, then LibreSpecial. UKF set 1 replaces that when the batch has two points.
    private fun applyLibre(values: MutableList<GV>) {
        val slope = preferences.get(DoubleKey.FslCalSlope)
        val offset = preferences.get(DoubleKey.FslCalOffset)
        val alpha = preferences.get(DoubleKey.FslSmoothAlpha)
        val maxGap = preferences.get(IntNonKey.FslMaxSmoothGap).toDouble()
        val unitFactor = if (profileFunction.getUnits() == GlucoseUnit.MMOL) Constants.MMOLL_TO_MGDL else 1.0
        val useUkf = preferences.get(BooleanNonKey.ApsAutoIsfFslUseUkfSmoothing)
        values.sortBy { it.timestamp }
        val calibrated = values.map { calibratedLibre(it.value, slope, offset, unitFactor) }
        val ukf = if (useUkf && values.size >= 2) {
            displayRawSmoothing.smoothForDisplay(values.indices.reversed().map { values[it].timestamp to calibrated[it] }).asReversed()
        } else null
        var lastSmooth = preferences.get(DoubleNonKey.FslLastSmooth)
        var lastTime = preferences.get(LongNonKey.FslSmoothLastTimeRaw)
        values.forEachIndexed { index, gv ->
            val elapsed = if (lastTime < 0L) 0.0 else (gv.timestamp - lastTime) / 60000.0
            val special = libreSpecial(calibrated[index], lastSmooth, elapsed, alpha, maxGap)
            gv.noise = gv.noise ?: gv.value
            gv.raw = gv.raw ?: calibrated[index]
            gv.value = ukf?.getOrNull(index) ?: special
            lastSmooth = special
            lastTime = gv.timestamp
        }
        preferences.put(DoubleNonKey.FslLastSmooth, lastSmooth)
        preferences.put(LongNonKey.FslSmoothLastTimeRaw, lastTime)
    }

    /**
     * Preprocess list of calibration mbg entries (AAPS-marked). Used on follower instances so they
     * can re-fit the same calibration curve as the master.
     *
     * @return true if there was an accepted calibration entry
     */
    fun processCalibrations(mbgs: List<NSMbgV3>, doFullSync: Boolean): Boolean {
        if (!config.AAPSCLIENT && !doFullSync) return false
        val taken = if (config.AAPSCLIENT) mbgs else mbgs.filter { takesInFullSync(it.subject) }
        if (taken.isEmpty()) return false
        val calibrationEntries = taken.map { it.toCAL() }
        aapsLogger.debug(LTag.NSCLIENT, "Received NS calibrations: ${calibrationEntries.size}")
        storeDataForDb.addToCalibrationEntries(calibrationEntries.toMutableList())
        return calibrationEntries.isNotEmpty()
    }

    /**
     * Preprocess list of treatments
     *
     * A client takes them all. A master takes them only in a Full sync, and then only those an AAPS master
     * wrote ([takesInFullSync]): it takes changes from paired clients through client control, never directly
     * from Nightscout.
     *
     * @param advanceInitialLoadCursor true only for the REST load that pages forward through history.
     *   It moves the first-load cursor to the newest record seen, so the next page starts after this
     *   one. A live websocket frame must NOT pass true: during a first load it would jump the cursor
     *   to now, and the whole history behind it - profile switches included - is then never fetched.
     *   Defaults to false so a new caller cannot cause that by forgetting.
     *
     * @return true if there was an accepted treatment
     */
    fun processTreatments(treatments: List<NSTreatment>, doFullSync: Boolean, advanceInitialLoadCursor: Boolean = false): Boolean {
        try {
            var latestDateInReceivedData: Long = 0
            // One line per page, counts per kind (2026-10-27, per explicit request), not one full line per treatment
            aapsLogger.debug(
                LTag.NSCLIENT,
                "Received NS treatments: ${batchSpan(treatments.size, treatments.mapNotNull { it.date })} " +
                    treatments.groupingBy { it::class.simpleName }.eachCount()
            )
            for (treatment in treatments) {
                val date = treatment.date ?: continue
                if (date > latestDateInReceivedData) latestDateInReceivedData = date
                val accept = config.AAPSCLIENT || (doFullSync && takesInFullSync(treatment.subject))

                when (treatment) {
                    is NSBolus                  ->
                        if (accept)
                            storeDataForDb.addToBoluses(treatment.toBolus(fallbackICfg()))

                    is NSCarbs                  ->
                        if (accept)
                            storeDataForDb.addToCarbs(treatment.toCarbs())

                    is NSTemporaryTarget        ->
                        if (accept) {
                            if (treatment.duration > 0L) {
                                // not ending event
                                if (treatment.targetBottomAsMgdl() !in Constants.TT_RANGE_MGDL
                                    || treatment.targetTopAsMgdl() !in Constants.TT_RANGE_MGDL
                                    || treatment.targetBottomAsMgdl() > treatment.targetTopAsMgdl()
                                ) {
                                    aapsLogger.debug(LTag.NSCLIENT, "Ignored TemporaryTarget $treatment")
                                    continue
                                }
                            }
                            storeDataForDb.addToTemporaryTargets(treatment.toTemporaryTarget())
                        }

                    is NSTemporaryBasal         ->
                        if (accept)
                            storeDataForDb.addToTemporaryBasals(treatment.toTemporaryBasal())

                    is NSEffectiveProfileSwitch ->
                        if (accept) {
                            treatment.toEffectiveProfileSwitch(dateUtil, ::fallbackICfg)?.let { effectiveProfileSwitch ->
                                storeDataForDb.addToEffectiveProfileSwitches(effectiveProfileSwitch)
                            }
                        }

                    is NSProfileSwitch          ->
                        if (accept) {
                            treatment.toProfileSwitch(profileRepository, dateUtil, ::fallbackICfg)?.let { profileSwitch ->
                                storeDataForDb.addToProfileSwitches(profileSwitch)
                            }
                        }

                    is NSBolusWizard            ->
                        if (accept)
                            treatment.toBolusCalculatorResult()?.let { bolusCalculatorResult ->
                                storeDataForDb.addToBolusCalculatorResults(bolusCalculatorResult)
                            }

                    is NSTherapyEvent           -> {
                        val therapyEvent = treatment.toTherapyEvent()
                        if (accept) storeDataForDb.addToTherapyEvents(therapyEvent)
                        // Shown also when therapy events are not stored: this is the only way an announcement arrives
                        if (therapyEvent.type == TE.Type.ANNOUNCEMENT) announce(therapyEvent)
                    }

                    is NSOfflineEvent           ->
                        if (accept)
                            treatment.toRunningMode().let { runningMode ->
                                storeDataForDb.addToRunningModes(runningMode)
                            }

                    is NSExtendedBolus          ->
                        if (accept)
                            treatment.toExtendedBolus().let { extendedBolus ->
                                storeDataForDb.addToExtendedBoluses(extendedBolus)
                            }
                }
            }
            if (advanceInitialLoadCursor && latestDateInReceivedData > 0)
                nsClient.updateLatestTreatmentReceivedIfNewer(latestDateInReceivedData)
            return latestDateInReceivedData > 0
        } catch (error: Exception) {
            aapsLogger.error("Error: ", error)
            nsClientRepository.addLog("◄ ERROR", error.message)
        }
        return false
    }

    fun processFood(data: Any) {
        aapsLogger.debug(LTag.NSCLIENT, "Received Food Data: $data")

        try {
            val foods = mutableListOf<FD>()
            if (data is List<*>) {
                for (i in 0 until data.size)
                    foods += (data[i] as NSFood).toFood()
            }
            storeDataForDb.addToFoods(foods)
        } catch (error: Exception) {
            aapsLogger.error("Error: ", error)
            nsClientRepository.addLog("◄ ERROR", error.message)
        }
    }

    /**
     * Keep how to reach Trio from the newest Trio profile in [profiles] (oldest first).
     *
     * A profile that is not Trio's leaves the stored details alone (2026-11-07): an AAPS phone uploading its own
     * profile to the same site must not cut the Client off from Trio. Details stored for another site are never used,
     * because [trioPushInfo] checks the site, so changing the Nightscout URL still drops them.
     */
    fun processTrioPushInfo(profiles: List<JsonObject>) {
        val site = preferences.get(StringKey.NsClientUrl)
        val pushInfo = profiles.asReversed().firstNotNullOfOrNull { trioPushInfoRecord(it, site) } ?: return
        if (preferences.get(StringNonKey.NsClientTrioPushInfo) != pushInfo)
            preferences.put(StringNonKey.NsClientTrioPushInfo, pushInfo)
    }

    /**
     * Take over a profile store from Nightscout.
     *
     * A **paired client** does not: its profiles come from the master over the client-control sync
     * channel, and accepting the Nightscout copy as well would give two writers for one list, fighting
     * through [LongNonKey.LocalProfileLastChange]. An **unpaired client** has no other source and needs
     * profiles to display and calculate with, so it keeps accepting them (read-only — it cannot edit).
     * A **master** takes it only in a Full sync, which is how a new main phone gets the profiles, and then only one
     * an AAPS master wrote ([takesInFullSync]; upstream rule since the 2026-12-11 merge, the "Receive profile store"
     * switch is gone). While a secondary Nightscout is on, the profile store comes from that site only.
     *
     * A store from the main site is also taken only from one uploader ([ProfileStoreOwner], 2026-11-08): the one in
     * "Accept profile store only from", learned from the first store loaded when that is empty.
     */
    suspend fun processProfile(profileJson: JsonObject, doFullSync: Boolean, fromSecondary: Boolean = false) {
        if (!fromSecondary) {
            val units = trioProfileUnitsRecord(profileJson, preferences.get(StringKey.NsClientUrl)).orEmpty()
            if (preferences.get(StringNonKey.NsClientTrioProfileUnits) != units)
                preferences.put(StringNonKey.NsClientTrioProfileUnits, units)
            // How to reach this Trio by a remote command (2026-10-29)
            processTrioPushInfo(listOf(profileJson))
        }
        // The secondary site is exempt from the master rule below: the user chose it as the profile source
        val accept = when {
            fromSecondary -> !preferences.get(BooleanKey.NsClientSecondaryGlucoseOnly)
            preferences.get(BooleanKey.NsClientSecondaryEnabled) && !preferences.get(BooleanKey.NsClientSecondaryGlucoseOnly) -> false
            config.AAPSCLIENT -> !nsClient.masterOrPairedClientFlow.value
            else -> doFullSync && takesInFullSync((profileJson["subject"] as? JsonPrimitive)?.contentOrNull)
        }
        if (accept) {
            val store = profileStoreProvider().with(profileJson)
            val createdAt = store.getStartDate()
            val lastLocalChange = preferences.get(LongNonKey.LocalProfileLastChange)
            aapsLogger.debug(LTag.PROFILE, "Received profileStore: createdAt: $createdAt Local last modification: $lastLocalChange")
            if (createdAt > lastLocalChange || createdAt % 1000 == 0L) { // whole second means edited in NS
                val owner = ProfileStoreOwner.identify(profileJson)
                val decision =
                    if (fromSecondary) ProfileStoreOwner.Decision.ACCEPT
                    else ProfileStoreOwner.decide(owner, preferences.get(StringKey.NsClientProfileAcceptFrom))
                if (decision == ProfileStoreOwner.Decision.IGNORE) {
                    ignoreProfileStore(owner)
                    return
                }
                // Only acknowledge the profile to NS after a successful import. If the import
                // fails (storage exception), leave NS believing the profile wasn't synced so it
                // re-pushes on the next sync round.
                val result = profileRepository.loadFromNs(store)
                if (result.isSuccess) {
                    if (decision == ProfileStoreOwner.Decision.ACCEPT_AND_LEARN) {
                        preferences.put(StringKey.NsClientProfileAcceptFrom, owner)
                        aapsLogger.debug(LTag.PROFILE, "Profile store owner learned: $owner")
                    }
                    nsClient.dataSyncSelector.profileReceived(store.getStartDate())
                } else {
                    aapsLogger.error(LTag.PROFILE, "loadFromNs failed; not acknowledging profile to NS", result.exceptionOrNull())
                }
                aapsLogger.debug(LTag.PROFILE, "Received profileStore: $profileJson")
            }
        }
    }

    /** A profile store from another uploader: logged every time, the notification once per uploader. */
    private fun ignoreProfileStore(owner: String) {
        val wanted = preferences.get(StringKey.NsClientProfileAcceptFrom).trim()
        val text = "Profile store from $owner ignored: profiles are taken only from $wanted"
        aapsLogger.warn(LTag.PROFILE, text)
        nsClientRepository.addLog("● IGNORED", text)
        if (preferences.get(StringNonKey.NsClientProfileOwnerLastIgnored) != owner) {
            preferences.put(StringNonKey.NsClientProfileOwnerLastIgnored, owner)
            notificationManager.post(NotificationId.NS_PROFILE_OWNER_IGNORED, SyncStrings.ns_profile_owner_ignored_notification.withArgs(owner, wanted))
        }
    }

    /** "500 from 05/09 06:27:15 to 06/09 02:53:19" for the log: how many records and the time they span. */
    private fun batchSpan(count: Int, dates: List<Long>): String =
        if (dates.isEmpty()) "$count"
        else "$count from ${dateUtil.dateAndTimeAndSecondsString(dates.min())} to ${dateUtil.dateAndTimeAndSecondsString(dates.max())}"

    private companion object {

        /** How long after it was written an announcement still rings. */
        const val ANNOUNCEMENT_VALID_MINUTES = 60L
    }
}
