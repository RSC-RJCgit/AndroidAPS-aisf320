package app.aaps.plugins.sync.nsclientV3

import androidx.annotation.OpenForTesting
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.watchOnlyClient
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.sync.DataSyncSelector
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.sync.nsclientV3.extensions.onlyNsIdAdded
import app.aaps.plugins.sync.nsclientV3.keys.NsclientBooleanKey
import app.aaps.plugins.sync.nsclientV3.workers.bgUploadAllowed
import app.aaps.plugins.sync.nsclientV3.workers.glucoseFromSecondarySite
import app.aaps.plugins.sync.nsclientV3.workers.uploadSiteIsBgSite
import app.aaps.plugins.sync.nsclientV3.keys.NsclientLongKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@Inject
class DataSyncSelectorV3(
    private val preferences: Preferences,
    private val aapsLogger: AAPSLogger,
    private val dateUtil: DateUtil,
    private val profileFunction: ProfileFunction,
    private val activePlugin: ActivePlugin,
    private val profileRepository: ProfileRepository,
    private val persistenceLayer: PersistenceLayer,
    private val storeDataForDb: StoreDataForDb,
    private val config: Config,
    private val nsClientRepository: NSClientRepository,
    private val nsClientV3Plugin: () -> NSClientV3Plugin
) : DataSyncSelector {

    data class QueueCounter(
        var bolusesRemaining: Long = -1L,
        var carbsRemaining: Long = -1L,
        var bcrRemaining: Long = -1L,
        var ttsRemaining: Long = -1L,
// NSCv3 doesn't support food update
//        var foodsRemaining: Long = -1L,
        var gvsRemaining: Long = -1L,
        var calsRemaining: Long = -1L,
        var tesRemaining: Long = -1L,
        var dssRemaining: Long = -1L,
        var tbrsRemaining: Long = -1L,
        var ebsRemaining: Long = -1L,
        var pssRemaining: Long = -1L,
        var epssRemaining: Long = -1L,
        var rmsRemaining: Long = -1L
    ) {

        fun size(): Long =
            bolusesRemaining +
                carbsRemaining +
                bcrRemaining +
                ttsRemaining +
// NSCv3 doesn't support food update
//                foodsRemaining +
                gvsRemaining +
                calsRemaining +
                tesRemaining +
                dssRemaining +
                tbrsRemaining +
                ebsRemaining +
                pssRemaining +
                epssRemaining +
                rmsRemaining

        /** Nothing left to send ("Watch only", see `skipLocalRecordsForWatchOnly`). */
        fun clear() {
            bolusesRemaining = 0L; carbsRemaining = 0L; bcrRemaining = 0L; ttsRemaining = 0L; gvsRemaining = 0L; calsRemaining = 0L
            tesRemaining = 0L; dssRemaining = 0L; tbrsRemaining = 0L; ebsRemaining = 0L; pssRemaining = 0L; epssRemaining = 0L
            rmsRemaining = 0L
        }
    }

    private val queueCounter = QueueCounter()
    private val isPaused get() = preferences.get(NsclientBooleanKey.NsPaused)

    override fun queueSize(): Long = queueCounter.size()


    // 2026-10-18: also with the NSClient BG source when BG comes from the second (Live) site, see bgUploadAllowed().
    // The addresses are read only when they decide the answer.
    val bgUploadEnabled: Boolean
        @OpenForTesting get() {
            val uploadOn = preferences.get(BooleanKey.BgSourceUploadToNs)
            val nsClientBgSource = activePlugin.activeBgSource is NSClientSource
            if (!uploadOn || !nsClientBgSource) return uploadOn
            val bgFromLiveSite = glucoseFromSecondarySite(preferences.get(BooleanKey.NsClientSecondaryEnabled), preferences.get(BooleanKey.NsClientBgFromLiveSite), preferences.get(BooleanKey.NsClientRawFromSecondary))
            if (!bgFromLiveSite || config.AAPSCLIENT) return false
            return bgUploadAllowed(
                uploadOn = true,
                nsClientBgSource = true,
                bgFromLiveSite = true,
                isClient = false,
                primaryUrl = preferences.get(StringKey.NsClientUrl),
                secondaryUrl = preferences.get(StringKey.NsClientSecondaryUrl)
            )
        }

    /**
     * Why a Virtual-pump master uploads nothing to its main site, or null (2026-10-30, per explicit request): it reads BG
     * from that site ([uploadSiteIsBgSite]; before a BG source is elected the source counts as Nightscout), a real looper
     * uploads there ([NSClientV3Plugin.realLooperOnMainSite]), or the first check of the site has not finished.
     * Never on a real master or a client.
     */
    val mainSiteUploadBlock: MainSiteUploadBlock?
        get() {
            if (!nsClientV3Plugin().virtualOnlyMaster) return null
            if (bgSiteIsMainSite) return MainSiteUploadBlock.BG_SITE
            val plugin = nsClientV3Plugin()
            if (!plugin.mainSiteLooperChecked) return MainSiteUploadBlock.NOT_CHECKED
            return if (plugin.realLooperOnMainSite(dateUtil.now())) MainSiteUploadBlock.REAL_LOOPER else null
        }

    val mainSiteUploadBlocked: Boolean get() = mainSiteUploadBlock != null

    private val bgSiteIsMainSite: Boolean
        get() = uploadSiteIsBgSite(
            virtualOnlyMaster = true,
            nsClientBgSource = runCatching { activePlugin.activeBgSource is NSClientSource }.getOrDefault(true),
            secondaryEnabled = preferences.get(BooleanKey.NsClientSecondaryEnabled),
            bgFromSecondarySwitch = preferences.get(BooleanKey.NsClientBgFromLiveSite),
            rawFromSecondary = preferences.get(BooleanKey.NsClientRawFromSecondary),
            primaryUrl = preferences.get(StringKey.NsClientUrl),
            secondaryUrl = preferences.get(StringKey.NsClientSecondaryUrl)
        )

    /**
     * True on a full phone whose pump is the virtual pump.
     * Upload is allowed. The Nightscout screen warns to check the site.
     *
     * NSClient starts before ConfigBuilder has elected a pump. Asking then hits
     * [app.aaps.core.interfaces.plugin.ActivePlugin.activePumpInternal] and the plugin fails to start.
     * Until the app is initialized this is false, so start can finish. The warning appears on the next status read.
     */
    internal fun virtualPumpSelected(): Boolean {
        if (!config.appInitialized) return false
        return !config.AAPSCLIENT && activePlugin.activePump.selectedActivePump() is VirtualPump
    }

    /**
     * True when a client would send a change to a record that already has a Nightscout id.
     * A client must not change data that belongs to the master: temp basals, extended boluses,
     * effective profile switches, running modes, bolus wizard results, BG and calibrations.
     * Its copy can be different from the site, for example after the Nightscout site was changed.
     * The update would then overwrite the master's record, or fail with 404 again and again.
     * New records made on the client (no Nightscout id yet) are still sent.
     */
    internal fun clientMustNotUpdate(nightscoutId: String?): Boolean = config.AAPSCLIENT && nightscoutId != null

    /** A client never adds a BG reading to Nightscout (2026-11-20, per explicit request); see processChangedGlucoseValues. */
    internal fun clientMustNotAddBg(): Boolean = config.AAPSCLIENT

    /**
     * True for the delete of a BG reading or a calibration on a read-only ("v3 style only") client, which sends it as a 3.4
     * client does (2026-10-23, per explicit request; see `RoleBranch.CLIENT_REMOVABLE`). Any other change to those stays
     * the master's. Temp targets, profile switches and notes are not blocked for a client at all.
     */
    /** Moves every upload cursor to the newest local record without sending it (see "Watch only" in [doUpload]). */
    private suspend fun skipLocalRecordsForWatchOnly() {
        preferences.put(NsclientLongKey.BolusLastSyncedId, persistenceLayer.getLastBolusId() ?: 0L)
        preferences.put(NsclientLongKey.CarbsLastSyncedId, persistenceLayer.getLastCarbsId() ?: 0L)
        preferences.put(NsclientLongKey.BolusCalculatorLastSyncedId, persistenceLayer.getLastBolusCalculatorResultId() ?: 0L)
        preferences.put(NsclientLongKey.TemporaryTargetLastSyncedId, persistenceLayer.getLastTemporaryTargetId() ?: 0L)
        preferences.put(NsclientLongKey.GlucoseValueLastSyncedId, persistenceLayer.getLastGlucoseValueId() ?: 0L)
        preferences.put(NsclientLongKey.CalibrationEntryLastSyncedId, persistenceLayer.getLastCalibrationEntryId() ?: 0L)
        preferences.put(NsclientLongKey.TherapyEventLastSyncedId, persistenceLayer.getLastTherapyEventId() ?: 0L)
        preferences.put(NsclientLongKey.DeviceStatusLastSyncedId, persistenceLayer.getLastDeviceStatusId() ?: 0L)
        preferences.put(NsclientLongKey.TemporaryBasalLastSyncedId, persistenceLayer.getLastTemporaryBasalId() ?: 0L)
        preferences.put(NsclientLongKey.ExtendedBolusLastSyncedId, persistenceLayer.getLastExtendedBolusId() ?: 0L)
        preferences.put(NsclientLongKey.ProfileSwitchLastSyncedId, persistenceLayer.getLastProfileSwitchId() ?: 0L)
        preferences.put(NsclientLongKey.EffectiveProfileSwitchLastSyncedId, persistenceLayer.getLastEffectiveProfileSwitchId() ?: 0L)
        preferences.put(NsclientLongKey.RunningModeLastSyncedId, persistenceLayer.getLastRunningModeId() ?: 0L)
        queueCounter.clear()
        nsClientRepository.updateQueueSize(0)
    }

    internal fun readOnlyClientDelete(isValid: Boolean): Boolean =
        config.AAPSCLIENT && !isValid && preferences.get(BooleanKey.NsClientReadOnlyClient)

    override suspend fun doUpload() {
        nsClientRepository.updateStatus(nsClientV3Plugin().status)
        // 2026-12-02, per explicit request: a "Watch only" client sends nothing, and moves past what it saved, so a hand note
        // made now is never uploaded later, also after Watch only is turned off.
        if (preferences.watchOnlyClient(config)) {
            skipLocalRecordsForWatchOnly()
            return
        }
        // A client uploads nothing. Everything it does goes to the master through the settings collection, and the
        // master writes the records. What is left on a client stays on the phone: a note like "AndroidAPS started",
        // or a change it would only send back (a record from NS shortened or removed here). Its NS token may also
        // be allowed to write to settings only.
        // Fork: a read-only client (for a master without client control, such as 3.4) still uploads. Its temp targets,
        // profile switches and notes reach that master only through Nightscout.
        val siteOpen = !isPaused && !nsClientV3Plugin().reportMainSiteUploadBlock(mainSiteUploadBlock)
        val uploadOn = siteOpen &&
            (if (config.AAPSCLIENT) preferences.get(BooleanKey.NsClientReadOnlyClient) else preferences.get(BooleanKey.NsClientUploadData))
        // On a master BG has its own switch, Upload BG to NS (2026-10-31, per explicit request): it goes with Upload data off
        // too, and Upload data on with it off sends everything but BG (processChangedGlucoseValues reads bgUploadEnabled).
        val bgOnly = !uploadOn && siteOpen && !config.AAPSCLIENT && preferences.get(BooleanKey.BgSourceUploadToNs)
        if (uploadOn && virtualPumpSelected()) {
            aapsLogger.warn(LTag.NSCLIENT, "Virtual pump: check this Nightscout is not the live upload site")
            nsClientRepository.addLog("● WARN", "Virtual pump: check this Nightscout is not the live upload site")
        }
        if (uploadOn) {
            queueCounter.bolusesRemaining = (persistenceLayer.getLastBolusId() ?: 0L) - preferences.get(NsclientLongKey.BolusLastSyncedId)
            queueCounter.carbsRemaining = (persistenceLayer.getLastCarbsId() ?: 0L) - preferences.get(NsclientLongKey.CarbsLastSyncedId)
            queueCounter.bcrRemaining = (persistenceLayer.getLastBolusCalculatorResultId() ?: 0L) - preferences.get(NsclientLongKey.BolusCalculatorLastSyncedId)
            queueCounter.ttsRemaining = (persistenceLayer.getLastTemporaryTargetId() ?: 0L) - preferences.get(NsclientLongKey.TemporaryTargetLastSyncedId)
// NSCv3 doesn't support food update
//            queueCounter.foodsRemaining = (persistenceLayer.getLastFoodId() ?: 0L) - preferences.get(NsclientLongKey.FoodLastSyncedId)
            queueCounter.gvsRemaining = (persistenceLayer.getLastGlucoseValueId() ?: 0L) - preferences.get(NsclientLongKey.GlucoseValueLastSyncedId)
            queueCounter.calsRemaining = (persistenceLayer.getLastCalibrationEntryId() ?: 0L) - preferences.get(NsclientLongKey.CalibrationEntryLastSyncedId)
            queueCounter.tesRemaining = (persistenceLayer.getLastTherapyEventId() ?: 0L) - preferences.get(NsclientLongKey.TherapyEventLastSyncedId)
            queueCounter.dssRemaining = (persistenceLayer.getLastDeviceStatusId() ?: 0L) - preferences.get(NsclientLongKey.DeviceStatusLastSyncedId)
            queueCounter.tbrsRemaining = (persistenceLayer.getLastTemporaryBasalId() ?: 0L) - preferences.get(NsclientLongKey.TemporaryBasalLastSyncedId)
            queueCounter.ebsRemaining = (persistenceLayer.getLastExtendedBolusId() ?: 0L) - preferences.get(NsclientLongKey.ExtendedBolusLastSyncedId)
            queueCounter.pssRemaining = (persistenceLayer.getLastProfileSwitchId() ?: 0L) - preferences.get(NsclientLongKey.ProfileSwitchLastSyncedId)
            queueCounter.epssRemaining = (persistenceLayer.getLastEffectiveProfileSwitchId() ?: 0L) - preferences.get(NsclientLongKey.EffectiveProfileSwitchLastSyncedId)
            queueCounter.rmsRemaining = (persistenceLayer.getLastRunningModeId() ?: 0L) - preferences.get(NsclientLongKey.RunningModeLastSyncedId)
            nsClientRepository.updateQueueSize(queueCounter.size())
            processChangedGlucoseValues()
            processChangedCalibrationEntries()
            processChangedBoluses()
            processChangedCarbs()
            processChangedBolusCalculatorResults()
            processChangedTemporaryBasals()
            processChangedExtendedBoluses()
            processChangedProfileSwitches()
            processChangedEffectiveProfileSwitches()
            processChangedTempTargets()
// NSCv3 doesn't support food update
//            processChangedFoods()
            processChangedTherapyEvents()
            processChangedDeviceStatuses()
            processChangedRunningModes()
            processChangedProfileStore()
            storeDataForDb.updateNsIds()
            aapsLogger.debug(LTag.NSCLIENT, "Remaining: $queueCounter")
        } else if (bgOnly) {
            queueCounter.gvsRemaining = (persistenceLayer.getLastGlucoseValueId() ?: 0L) - preferences.get(NsclientLongKey.GlucoseValueLastSyncedId)
            nsClientRepository.updateQueueSize(queueCounter.size())
            processChangedGlucoseValues()
            storeDataForDb.updateNsIds()
        }
        nsClientRepository.updateStatus(nsClientV3Plugin().status)
    }

    override suspend fun resetToNextFullSync() {
        preferences.remove(NsclientLongKey.GlucoseValueLastSyncedId)
        preferences.remove(NsclientLongKey.CalibrationEntryLastSyncedId)
        preferences.remove(NsclientLongKey.TemporaryBasalLastSyncedId)
        preferences.remove(NsclientLongKey.TemporaryTargetLastSyncedId)
        preferences.remove(NsclientLongKey.ExtendedBolusLastSyncedId)
        preferences.remove(NsclientLongKey.FoodLastSyncedId)
        preferences.remove(NsclientLongKey.BolusLastSyncedId)
        preferences.remove(NsclientLongKey.CarbsLastSyncedId)
        preferences.remove(NsclientLongKey.BolusCalculatorLastSyncedId)
        preferences.remove(NsclientLongKey.TherapyEventLastSyncedId)
        preferences.remove(NsclientLongKey.ProfileSwitchLastSyncedId)
        preferences.remove(NsclientLongKey.EffectiveProfileSwitchLastSyncedId)
        preferences.remove(NsclientLongKey.RunningModeLastSyncedId)
        preferences.remove(NsclientLongKey.ProfileStoreLastSyncedId)

        val lastDeviceStatusDbId = persistenceLayer.getLastDeviceStatusId()
        if (lastDeviceStatusDbId != null) preferences.put(NsclientLongKey.DeviceStatusLastSyncedId, lastDeviceStatusDbId)
        else preferences.remove(NsclientLongKey.DeviceStatusLastSyncedId)
    }

    @OpenForTesting
    fun confirmLastBolusIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.BolusLastSyncedId)) {
            preferences.put(NsclientLongKey.BolusLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedBoluses() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.BolusLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastBolusId() ?: 0L
            var startId = preferences.get(NsclientLongKey.BolusLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.BolusLastSyncedId, 0)
                startId = 0
            }
            queueCounter.bolusesRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementBolus(startId)?.let { bolus ->
                lastId = bolus.second.id
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    bolus.first.id == bolus.second.id && bolus.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring Bolus. Loaded from NS: ${bolus.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    bolus.first.onlyNsIdAdded(bolus.second)                                   -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring Bolus. Only NS id changed: ${bolus.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    bolus.first.ids.nightscoutId == null                                      -> {
                        cont = nsClientV3Plugin().nsAdd("treatments", DataSyncSelector.PairBolus(bolus.first, bolus.second.id), " $startId/$lastDbId") == true
                        if (cont) added++
                    }
                    // with nsId = update if it's modified record
                    bolus.first.ids.nightscoutId != null && bolus.first.id != bolus.second.id -> {
                        cont = nsClientV3Plugin().nsUpdate("treatments", DataSyncSelector.PairBolus(bolus.first, bolus.second.id), "$startId/$lastDbId") == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastBolusIdIfGreater(bolus.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "Bolus: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastCarbsIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.CarbsLastSyncedId)) {
            preferences.put(NsclientLongKey.CarbsLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedCarbs() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.CarbsLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastCarbsId() ?: 0L
            var startId = preferences.get(NsclientLongKey.CarbsLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.CarbsLastSyncedId, 0)
                startId = 0
            }
            queueCounter.carbsRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementCarbs(startId)?.let { carb ->
                lastId = carb.second.id
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    carb.first.id == carb.second.id && carb.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring Carbs. Loaded from NS: ${carb.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    carb.first.onlyNsIdAdded(carb.second)                                  -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring Carbs. Only NS id changed: ${carb.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    carb.first.ids.nightscoutId == null                                    -> {
                        cont = nsClientV3Plugin().nsAdd("treatments", DataSyncSelector.PairCarbs(carb.first, carb.second.id), "$startId/$lastDbId") == true
                        if (cont) added++
                    }
                    // with nsId = update if it's modified record
                    carb.first.ids.nightscoutId != null && carb.first.id != carb.second.id -> {
                        cont = nsClientV3Plugin().nsUpdate("treatments", DataSyncSelector.PairCarbs(carb.first, carb.second.id), "$startId/$lastDbId") == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastCarbsIdIfGreater(carb.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "Carbs: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastBolusCalculatorResultsIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.BolusCalculatorLastSyncedId)) {
            preferences.put(NsclientLongKey.BolusCalculatorLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedBolusCalculatorResults() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.BolusCalculatorLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastBolusCalculatorResultId() ?: 0L
            var startId = preferences.get(NsclientLongKey.BolusCalculatorLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.BolusCalculatorLastSyncedId, 0)
                startId = 0
            }
            queueCounter.bcrRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementBolusCalculatorResult(startId)?.let { bolusCalculatorResult ->
                lastId = bolusCalculatorResult.second.id
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    bolusCalculatorResult.first.id == bolusCalculatorResult.second.id && bolusCalculatorResult.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring BolusCalculatorResult. Loaded from NS: ${bolusCalculatorResult.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    bolusCalculatorResult.first.onlyNsIdAdded(bolusCalculatorResult.second)                                                   -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring BolusCalculatorResult. Only NS id changed: ${bolusCalculatorResult.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    bolusCalculatorResult.first.ids.nightscoutId == null                                                                      -> {
                        cont = nsClientV3Plugin().nsAdd(
                            "treatments",
                            DataSyncSelector.PairBolusCalculatorResult(bolusCalculatorResult.first, bolusCalculatorResult.second.id),
                            "$startId/$lastDbId"
                        ) == true
                        if (cont) added++
                    }
                    // a client does not change master data
                    clientMustNotUpdate(bolusCalculatorResult.first.ids.nightscoutId) -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring BolusCalculatorResult. Client does not update master data: ${bolusCalculatorResult.second.id}")
                        ignored++
                    }
                    // with nsId = update if it's modified record
                    bolusCalculatorResult.first.ids.nightscoutId != null && bolusCalculatorResult.first.id != bolusCalculatorResult.second.id -> {
                        cont = nsClientV3Plugin().nsUpdate(
                            "treatments",
                            DataSyncSelector.PairBolusCalculatorResult(bolusCalculatorResult.first, bolusCalculatorResult.second.id),
                            "$startId/$lastDbId"
                        ) == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastBolusCalculatorResultsIdIfGreater(bolusCalculatorResult.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "BolusCalculatorResult: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastTempTargetsIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.TemporaryTargetLastSyncedId)) {
            preferences.put(NsclientLongKey.TemporaryTargetLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedTempTargets() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.TemporaryTargetLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastTemporaryTargetId() ?: 0L
            var startId = preferences.get(NsclientLongKey.TemporaryTargetLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.TemporaryTargetLastSyncedId, 0)
                startId = 0
            }
            queueCounter.ttsRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementTemporaryTarget(startId)?.let { tt ->
                lastId = tt.second.id
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    tt.first.id == tt.second.id && tt.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring TemporaryTarget. Loaded from NS: ${tt.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    tt.first.onlyNsIdAdded(tt.second)                                -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring TemporaryTarget. Only NS id changed: ${tt.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    tt.first.ids.nightscoutId == null                                -> {
                        cont = nsClientV3Plugin().nsAdd("treatments", DataSyncSelector.PairTemporaryTarget(tt.first, tt.second.id), "$startId/$lastDbId") == true
                        if (cont) added++
                    }
                    // existing with nsId = update
                    tt.first.ids.nightscoutId != null                                -> {
                        cont = nsClientV3Plugin().nsUpdate("treatments", DataSyncSelector.PairTemporaryTarget(tt.first, tt.second.id), "$startId/$lastDbId") == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastTempTargetsIdIfGreater(tt.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "TemporaryTarget: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    /*
        @OpenForTesting
        fun confirmLastFoodIdIfGreater(lastSynced: Long) {
            if (lastSynced > preferences.get(NsclientLongKey.FoodLastSyncedId)) {
                preferences.put(NsclientLongKey.FoodLastSyncedId, lastSynced)
            }
        }

        @OpenForTesting
        suspend fun processChangedFoods() {
            var cont = true
            while (cont) {
                if (isPaused) return
                val lastDbId = persistenceLayer.getLastFoodId() ?: 0L
                var startId = preferences.get(NsclientLongKey.FoodLastSyncedId)
                if (startId > lastDbId) {
                    aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                    preferences.put(NsclientLongKey.FoodLastSyncedId, 0)
                    startId = 0
                }
                queueCounter.foodsRemaining = lastDbId - startId
                nsClientRepository.updateQueueSize(queueCounter.size())
                persistenceLayer.getNextSyncElementFood(startId)?.let { food ->
                    when {
                        // new record with existing NS id => must be coming from NS => ignore
                        food.first.id == food.second.id && food.first.ids.nightscoutId != null ->
                            aapsLogger.info(LTag.NSCLIENT, "Ignoring Food. Loaded from NS: ${food.second.id} ")
                        // only NsId changed, no need to upload
                        food.first.onlyNsIdAdded(food.second)                                  ->
                            aapsLogger.info(LTag.NSCLIENT, "Ignoring Food. Only NS id changed ID: ${food.second.id} ")
                        // without nsId = create new
                        food.first.ids.nightscoutId == null                                    ->
                            cont = nsClientV3Plugin().nsAdd("food", DataSyncSelector.PairFood(food.first, food.second.id), "$startId/$lastDbId") == true
                        // with nsId = update
                        food.first.ids.nightscoutId != null                                    ->
                            cont = nsClientV3Plugin().nsUpdate("food", DataSyncSelector.PairFood(food.first, food.second.id), "$startId/$lastDbId") == true
                    }
                    if (cont) confirmLastFoodIdIfGreater(food.second.id)
                } ?: run {
                    cont = false
                }
            }
        }
    */
    @OpenForTesting
    fun confirmLastGlucoseValueIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.GlucoseValueLastSyncedId)) {
            preferences.put(NsclientLongKey.GlucoseValueLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedGlucoseValues() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.GlucoseValueLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastGlucoseValueId() ?: 0L
            var startId = preferences.get(NsclientLongKey.GlucoseValueLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.GlucoseValueLastSyncedId, 0)
                startId = 0
            }
            queueCounter.gvsRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementGlucoseValue(startId)?.let { gv ->
                lastId = gv.second.id
                if (bgUploadEnabled) {
                    when {
                        // new record with existing NS id => must be coming from NS => ignore
                        gv.first.id == gv.second.id && gv.first.ids.nightscoutId != null -> {
                            aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring GlucoseValue. Loaded from NS: ${gv.second.id}")
                            ignored++
                        }
                        // only NsId changed, no need to upload
                        gv.first.onlyNsIdAdded(gv.second)                                -> {
                            aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring GlucoseValue. Only NS id changed: ${gv.second.id}")
                            ignored++
                        }
                        // A client adds no BG readings to its Nightscout (2026-11-20, per explicit request): Flip3's client was copying
                        // the BG it read from its second site into its main site (five.ns.com.hr) every minute, so that site looked as if
                        // a master fed it. Its deletes of BG readings (readOnlyClientDelete) still go out.
                        gv.first.ids.nightscoutId == null && clientMustNotAddBg()        -> {
                            aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring GlucoseValue. A client adds no BG to Nightscout: ${gv.second.id}")
                            ignored++
                        }
                        // without nsId = create new
                        gv.first.ids.nightscoutId == null                                -> {
                            cont = nsClientV3Plugin().nsAdd("entries", DataSyncSelector.PairGlucoseValue(gv.first, gv.second.id), "$startId/$lastDbId") == true
                            if (cont) added++
                        }

                        // a client does not change master data
                        clientMustNotUpdate(gv.first.ids.nightscoutId) && !readOnlyClientDelete(gv.first.isValid) -> {
                            aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring GlucoseValue. Client does not update master data: ${gv.second.id}")
                            ignored++
                        }

                        else                                                             -> {  //  gv.first.interfaceIDs.nightscoutId != null
                            cont = nsClientV3Plugin().nsUpdate("entries", DataSyncSelector.PairGlucoseValue(gv.first, gv.second.id), "$startId/$lastDbId") == true
                            if (cont) updated++
                        }
                    }
                }
                if (cont) confirmLastGlucoseValueIdIfGreater(gv.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "GlucoseValue: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    fun confirmLastCalibrationEntryIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.CalibrationEntryLastSyncedId)) {
            preferences.put(NsclientLongKey.CalibrationEntryLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedCalibrationEntries() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.CalibrationEntryLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastCalibrationEntryId() ?: 0L
            var startId = preferences.get(NsclientLongKey.CalibrationEntryLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.CalibrationEntryLastSyncedId, 0)
                startId = 0
            }
            queueCounter.calsRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementCalibrationEntry(startId)?.let { cal ->
                lastId = cal.second.id
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    cal.first.id == cal.second.id && cal.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring CalibrationEntry. Loaded from NS: ${cal.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    cal.first.onlyNsIdAdded(cal.second)                                 -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring CalibrationEntry. Only NS id changed: ${cal.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    cal.first.ids.nightscoutId == null                                  -> {
                        cont = nsClientV3Plugin().nsAdd("entries", DataSyncSelector.PairCalibrationEntry(cal.first, cal.second.id), "$startId/$lastDbId") == true
                        if (cont) added++
                    }

                    // a client does not change master data
                    clientMustNotUpdate(cal.first.ids.nightscoutId) && !readOnlyClientDelete(cal.first.isValid) -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring CalibrationEntry. Client does not update master data: ${cal.second.id}")
                        ignored++
                    }

                    else                                                                -> {  //  cal.first.ids.nightscoutId != null
                        cont = nsClientV3Plugin().nsUpdate("entries", DataSyncSelector.PairCalibrationEntry(cal.first, cal.second.id), "$startId/$lastDbId") == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastCalibrationEntryIdIfGreater(cal.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "CalibrationEntry: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastTherapyEventIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.TherapyEventLastSyncedId)) {
            preferences.put(NsclientLongKey.TherapyEventLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedTherapyEvents() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.TherapyEventLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastTherapyEventId() ?: 0L
            var startId = preferences.get(NsclientLongKey.TherapyEventLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.TherapyEventLastSyncedId, 0)
                startId = 0
            }
            queueCounter.tesRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementTherapyEvent(startId)?.let { te ->
                lastId = te.second.id
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    te.first.id == te.second.id && te.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring TherapyEvent. Loaded from NS: ${te.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    te.first.onlyNsIdAdded(te.second)                                -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring TherapyEvent. Only NS id changed: ${te.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    te.first.ids.nightscoutId == null                                -> {
                        cont = nsClientV3Plugin().nsAdd("treatments", DataSyncSelector.PairTherapyEvent(te.first, te.second.id), "$startId/$lastDbId") == true
                        if (cont) added++
                    }
                    // nsId = update
                    te.first.ids.nightscoutId != null                                -> {
                        cont = nsClientV3Plugin().nsUpdate("treatments", DataSyncSelector.PairTherapyEvent(te.first, te.second.id), "$startId/$lastDbId") == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastTherapyEventIdIfGreater(te.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "TherapyEvent: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastDeviceStatusIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.DeviceStatusLastSyncedId)) {
            preferences.put(NsclientLongKey.DeviceStatusLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedDeviceStatuses() {
        var cont = true
        var added = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.DeviceStatusLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastDeviceStatusId() ?: 0L
            var startId = preferences.get(NsclientLongKey.DeviceStatusLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.DeviceStatusLastSyncedId, 0)
                startId = 0
            }
            queueCounter.dssRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementDeviceStatus(startId)?.let { deviceStatus ->
                lastId = deviceStatus.id
                cont = nsClientV3Plugin().nsAdd("devicestatus", DataSyncSelector.PairDeviceStatus(deviceStatus, lastDbId), "$startId/$lastDbId") == true
                if (cont) {
                    added++; confirmLastDeviceStatusIdIfGreater(deviceStatus.id)
                }
                // with nsId = ignore
            } ?: run {
                cont = false
            }
        }
        if (added > 0)
            aapsLogger.info(LTag.NSCLIENT, "DeviceStatus: from=$firstId to=$lastId added=$added")
    }

    @OpenForTesting
    fun confirmLastTemporaryBasalIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.TemporaryBasalLastSyncedId)) {
            preferences.put(NsclientLongKey.TemporaryBasalLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedTemporaryBasals() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.TemporaryBasalLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastTemporaryBasalId() ?: 0L
            var startId = preferences.get(NsclientLongKey.TemporaryBasalLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.TemporaryBasalLastSyncedId, 0)
                startId = 0
            }
            queueCounter.tbrsRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementTemporaryBasal(startId)?.let { tb ->
                lastId = tb.second.id
                val profile = profileFunction.getProfile(tb.first.timestamp)
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    tb.first.id == tb.second.id && tb.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring TemporaryBasal. Loaded from NS: ${tb.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    tb.first.onlyNsIdAdded(tb.second)                                -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring TemporaryBasal. Only NS id changed: ${tb.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    tb.first.ids.nightscoutId == null                                -> {
                        cont = nsClientV3Plugin().nsAdd("treatments", DataSyncSelector.PairTemporaryBasal(tb.first, tb.second.id), "$startId/$lastDbId", profile) == true
                        if (cont) added++
                    }
                    // a client does not change master data
                    clientMustNotUpdate(tb.first.ids.nightscoutId) -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring TemporaryBasal. Client does not update master data: ${tb.second.id}")
                        ignored++
                    }
                    // with nsId = update
                    tb.first.ids.nightscoutId != null                                -> {
                        cont = nsClientV3Plugin().nsUpdate("treatments", DataSyncSelector.PairTemporaryBasal(tb.first, tb.second.id), "$startId/$lastDbId", profile) == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastTemporaryBasalIdIfGreater(tb.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "TemporaryBasal: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastExtendedBolusIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.ExtendedBolusLastSyncedId)) {
            preferences.put(NsclientLongKey.ExtendedBolusLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedExtendedBoluses() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.ExtendedBolusLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastExtendedBolusId() ?: 0L
            var startId = preferences.get(NsclientLongKey.ExtendedBolusLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.ExtendedBolusLastSyncedId, 0)
                startId = 0
            }
            queueCounter.ebsRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementExtendedBolus(startId)?.let { eb ->
                lastId = eb.second.id
                val profile = profileFunction.getProfile(eb.first.timestamp)
                if (profile != null) {
                    when {
                        // new record with existing NS id => must be coming from NS => ignore
                        eb.first.id == eb.second.id && eb.first.ids.nightscoutId != null -> {
                            aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring ExtendedBolus. Loaded from NS: ${eb.second.id}")
                            ignored++
                        }
                        // only NsId changed, no need to upload
                        eb.first.onlyNsIdAdded(eb.second)                                -> {
                            aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring ExtendedBolus. Only NS id changed: ${eb.second.id}")
                            ignored++
                        }
                        // without nsId = create new
                        eb.first.ids.nightscoutId == null                                -> {
                            cont = nsClientV3Plugin().nsAdd("treatments", DataSyncSelector.PairExtendedBolus(eb.first, eb.second.id), "$startId/$lastDbId", profile) == true
                            if (cont) added++
                        }
                        // a client does not change master data
                        clientMustNotUpdate(eb.first.ids.nightscoutId) -> {
                            aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring ExtendedBolus. Client does not update master data: ${eb.second.id}")
                            ignored++
                        }
                        // with nsId = update
                        eb.first.ids.nightscoutId != null                                -> {
                            cont = nsClientV3Plugin().nsUpdate("treatments", DataSyncSelector.PairExtendedBolus(eb.first, eb.second.id), "$startId/$lastDbId", profile) == true
                            if (cont) updated++
                        }
                    }
                } else {
                    aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring ExtendedBolus. No profile: ${eb.second.id}")
                    ignored++
                }
                if (cont) confirmLastExtendedBolusIdIfGreater(eb.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "ExtendedBolus: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastProfileSwitchIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.ProfileSwitchLastSyncedId)) {
            preferences.put(NsclientLongKey.ProfileSwitchLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedProfileSwitches() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.ProfileSwitchLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastProfileSwitchId() ?: 0L
            var startId = preferences.get(NsclientLongKey.ProfileSwitchLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.ProfileSwitchLastSyncedId, 0)
                startId = 0
            }
            queueCounter.pssRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementProfileSwitch(startId)?.let { ps ->
                lastId = ps.second.id
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    ps.first.id == ps.second.id && ps.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring ProfileSwitch. Loaded from NS: ${ps.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    ps.first.onlyNsIdAdded(ps.second)                                -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring ProfileSwitch. Only NS id changed: ${ps.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    ps.first.ids.nightscoutId == null                                -> {
                        cont = nsClientV3Plugin().nsAdd("treatments", DataSyncSelector.PairProfileSwitch(ps.first, ps.second.id), "$startId/$lastDbId") == true
                        if (cont) added++
                    }
                    // with nsId = update
                    ps.first.ids.nightscoutId != null                                -> {
                        cont = nsClientV3Plugin().nsUpdate("treatments", DataSyncSelector.PairProfileSwitch(ps.first, ps.second.id), "$startId/$lastDbId") == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastProfileSwitchIdIfGreater(ps.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "ProfileSwitch: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastEffectiveProfileSwitchIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.EffectiveProfileSwitchLastSyncedId)) {
            preferences.put(NsclientLongKey.EffectiveProfileSwitchLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedEffectiveProfileSwitches() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.EffectiveProfileSwitchLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastEffectiveProfileSwitchId() ?: 0L
            var startId = preferences.get(NsclientLongKey.EffectiveProfileSwitchLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.EffectiveProfileSwitchLastSyncedId, 0)
                startId = 0
            }
            queueCounter.epssRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementEffectiveProfileSwitch(startId)?.let { ps ->
                lastId = ps.second.id
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    ps.first.id == ps.second.id && ps.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring EffectiveProfileSwitch. Loaded from NS: ${ps.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    ps.first.onlyNsIdAdded(ps.second)                                -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring EffectiveProfileSwitch. Only NS id changed: ${ps.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    ps.first.ids.nightscoutId == null                                -> {
                        cont = nsClientV3Plugin().nsAdd("treatments", DataSyncSelector.PairEffectiveProfileSwitch(ps.first, ps.second.id), "$startId/$lastDbId") == true
                        if (cont) added++
                    }
                    // a client does not change master data
                    clientMustNotUpdate(ps.first.ids.nightscoutId) -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring EffectiveProfileSwitch. Client does not update master data: ${ps.second.id}")
                        ignored++
                    }
                    // with nsId = update
                    ps.first.ids.nightscoutId != null                                -> {
                        cont = nsClientV3Plugin().nsUpdate("treatments", DataSyncSelector.PairEffectiveProfileSwitch(ps.first, ps.second.id), "$startId/$lastDbId") == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastEffectiveProfileSwitchIdIfGreater(ps.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "EffectiveProfileSwitch: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastRunningModeIdIfGreater(lastSynced: Long) {
        if (lastSynced > preferences.get(NsclientLongKey.RunningModeLastSyncedId)) {
            preferences.put(NsclientLongKey.RunningModeLastSyncedId, lastSynced)
        }
    }

    @OpenForTesting
    suspend fun processChangedRunningModes() {
        var cont = true
        var ignored = 0
        var added = 0
        var updated = 0
        var lastId = 0L
        val firstId = preferences.get(NsclientLongKey.RunningModeLastSyncedId)
        while (cont) {
            if (isPaused) return
            val lastDbId = persistenceLayer.getLastRunningModeId() ?: 0L
            var startId = preferences.get(NsclientLongKey.RunningModeLastSyncedId)
            if (startId > lastDbId) {
                aapsLogger.info(LTag.NSCLIENT, "Resetting startId: $startId lastDbId: $lastDbId")
                preferences.put(NsclientLongKey.RunningModeLastSyncedId, 0)
                startId = 0
            }
            queueCounter.rmsRemaining = lastDbId - startId
            nsClientRepository.updateQueueSize(queueCounter.size())
            persistenceLayer.getNextSyncElementRunningMode(startId)?.let { rm ->
                lastId = rm.second.id
                when {
                    // new record with existing NS id => must be coming from NS => ignore
                    rm.first.id == rm.second.id && rm.first.ids.nightscoutId != null -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring RunningMode. Loaded from NS: ${rm.second.id}")
                        ignored++
                    }
                    // only NsId changed, no need to upload
                    rm.first.onlyNsIdAdded(rm.second)                                -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring RunningMode. Only NS id changed: ${rm.second.id}")
                        ignored++
                    }
                    // without nsId = create new
                    rm.first.ids.nightscoutId == null                                -> {
                        cont = nsClientV3Plugin().nsAdd("treatments", DataSyncSelector.PairRunningMode(rm.first, rm.second.id), "$startId/$lastDbId") == true
                        if (cont) added++
                    }
                    // a client does not change master data
                    clientMustNotUpdate(rm.first.ids.nightscoutId) -> {
                        aapsLogger.debug(LTag.NSCLIENT_SYNC, "Ignoring RunningMode. Client does not update master data: ${rm.second.id}")
                        ignored++
                    }
                    // existing with nsId = update
                    rm.first.ids.nightscoutId != null                                -> {
                        cont = nsClientV3Plugin().nsUpdate("treatments", DataSyncSelector.PairRunningMode(rm.first, rm.second.id), "$startId/$lastDbId") == true
                        if (cont) updated++
                    }
                }
                if (cont) confirmLastRunningModeIdIfGreater(rm.second.id)
            } ?: run {
                cont = false
            }
        }
        if (ignored + added + updated > 0)
            aapsLogger.info(LTag.NSCLIENT, "RunningMode: from=$firstId to=$lastId ignored=$ignored added=$added updated=$updated")
    }

    @OpenForTesting
    fun confirmLastProfileStore(lastSynced: Long) {
        preferences.put(NsclientLongKey.ProfileStoreLastSyncedId, lastSynced)
    }

    override fun profileReceived(timestamp: Long) {
        preferences.put(NsclientLongKey.ProfileStoreLastSyncedId, timestamp)
    }

    @OpenForTesting
    suspend fun processChangedProfileStore() {
        if (isPaused) return
        val lastSync = preferences.get(NsclientLongKey.ProfileStoreLastSyncedId)
        val lastChange = preferences.get(LongNonKey.LocalProfileLastChange)
        if (lastChange == 0L) return
        if (lastChange > lastSync) {
            // Snapshot once so the validity check and JSON read see the same store.
            val profileStore = profileRepository.profile.value ?: return
            if (!profileStore.allProfilesValid) return
            // v3 needs `date`, and the store always carries one - it is written unconditionally by the
            // single producer, ProfileRepositoryImpl.createAndStoreConvertedProfile, and pinned by a
            // test there. This used to patch it in when missing, which could never fire.
            // Mark the upload with this master's owner ID, so the fork's clients can tell it from another master's
            // upload to the same site (2026-11-08). The ID is made on the first upload when the setting is empty.
            val ownerId = preferences.get(StringKey.NsClientProfileOwnerId).trim().ifEmpty {
                ProfileStoreOwner.newOwnerId().also { preferences.put(StringKey.NsClientProfileOwnerId, it) }
            }
            val profileJson = ProfileStoreOwner.tag(profileStore.getData(), ownerId)
            val now = dateUtil.now()
            if (nsClientV3Plugin().nsAdd("profile", DataSyncSelector.PairProfileStore(profileJson, now), "") == true)
                confirmLastProfileStore(now)
        }
    }
}
