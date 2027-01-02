package app.aaps.workflow

import androidx.collection.LongSparseArray
import app.aaps.core.data.time.AppTimeZone
import app.aaps.core.data.aps.SMBDefaults
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.AIV
import app.aaps.core.data.model.CA
import app.aaps.core.data.model.TE
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.AutosensData
import app.aaps.core.interfaces.aps.AutosensDataStore
import app.aaps.core.interfaces.aps.AutosensResult
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.calibration.CalibrationContext
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.graph.AbsIobGraphData
import app.aaps.core.interfaces.overview.graph.ActivityGraphData
import app.aaps.core.interfaces.overview.graph.AutoIsfGraphData
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.DominantIsf
import app.aaps.core.interfaces.overview.graph.dominantIsfAt
import app.aaps.core.interfaces.overview.graph.BgRange
import app.aaps.core.interfaces.overview.graph.BgType
import app.aaps.core.interfaces.overview.graph.BgiGraphData
import app.aaps.core.interfaces.overview.graph.CobFailOverPoint
import app.aaps.core.interfaces.overview.graph.CobGraphData
import app.aaps.core.interfaces.overview.graph.DevSlopeGraphData
import app.aaps.core.interfaces.overview.graph.DeviationDataPoint
import app.aaps.core.interfaces.overview.graph.DeviationType
import app.aaps.core.interfaces.overview.graph.DeviationsGraphData
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.interfaces.overview.graph.PillStatusRow
import app.aaps.core.interfaces.overview.graph.IobGraphData
import app.aaps.core.interfaces.overview.graph.RatioGraphData
import app.aaps.core.interfaces.overview.graph.TimeRange
import app.aaps.core.interfaces.overview.graph.VarSensGraphData
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.profiling.Profiler
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventAutosensCalculationFinished
import app.aaps.core.interfaces.rx.events.EventBucketedDataCreated
import app.aaps.core.interfaces.smoothing.DisplayRawSmoothing
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.interfaces.workflow.CalculationWorkflow
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.aps.IsfForCarbs
import app.aaps.core.objects.autoisf.hypoPredictionMgdl
import app.aaps.core.objects.autoisf.mjStateFromNote
import app.aaps.core.objects.autoisf.rawDelta5Mgdl
import app.aaps.core.objects.autoisf.ukfDeltaMgdl
import app.aaps.core.objects.extensions.combine
import app.aaps.core.utils.carbModelRatePer5Min
import app.aaps.core.objects.workflow.WorkOutcome
import app.aaps.workflow.iob.fromCarbs
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToLong
import kotlin.time.Instant

/**
 * Merged worker covering: BG load+smooth, bucketed data prep, BG readings prep,
 * IOB/COB autosens (oref1 or oref), and the IOB/autosens graph data pass.
 *
 * [PrepareGraphData.bgDataReload] controls the optional initial DB load+smooth pass.
 * [PrepareGraphData.emitFinalProgress] is set when this phase is the last in the chain (HISTORY);
 * otherwise [PostCalculationRunner] emits the final signal.
 *
 * The steps that only fill the graphs run through [graphStep], so an error in them does not stop the
 * loop.
 */
@Inject
class PrepareGraphDataRunner(
    private val aapsLogger: AAPSLogger,
    private val workflowChainData: WorkflowChainData,
    private val dateUtil: DateUtil,
    private val rxBus: RxBus,
    private val persistenceLayer: PersistenceLayer,
    private val activePlugin: ActivePlugin,
    private val profileFunction: ProfileFunction,
    private val profileUtil: ProfileUtil,
    private val preferences: Preferences,
    private val config: Config,
    private val profiler: Profiler,
    private val decimalFormatter: DecimalFormatter,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    fabricPrivacy: FabricPrivacy,
    private val scope: CoroutineScope,
    private val autosensDataProvider: () -> AutosensData,
    private val displayRawSmoothing: DisplayRawSmoothing,
) : CalculationPhase {

    private val errorReports = CalculationErrorReports(fabricPrivacy)

    /**
     * Runs one prepare phase.
     *
     * [isStopped] is asked between phases so a replaced chain gives up promptly. It is the executor's
     * flag for this run; the maths does not need to know what stopped it.
     */
    override suspend fun run(job: String, generation: Long, isStopped: () -> Boolean): WorkOutcome {
        val data = workflowChainData.prepareFor(job, generation)
            ?: return WorkOutcome.StaleInput

        // ===== Phase 1: Load BG into ads + smooth (was LoadBgDataWorker) =====
        if (data.bgDataReload) {
            data.iobCobCalculator.ads.loadBgData(data.end)
            data.iobCobCalculator.ads.smoothData()
            rxBus.send(EventBucketedDataCreated())
            // Not clearCache(): a new BG changes nothing in the IOB of the past, and without the cache the
            // whole history was calculated again for every BG. Cleared here since 2021 (36040b7ed2); the two
            // problems the clear hid are fixed: the time zone (full reset on a change) and the basal cache
            // that held another caller's profile (removed). A diagnostic shadow of the cache found no other
            // difference in 85,082 values over 12 hours. History changes still invalidate from their time.
            data.iobCobCalculator.bgDataReloaded()
        }
        if (isStopped()) return WorkOutcome.Stopped

        // Before anything is picked with the window: the post pass moves it on only at the end of the run (#5614).
        // Fork: the master graph time zone (AppTimeZone), as everywhere else in the graphs
        if (data.liveWindow) data.overviewData.moveLiveWindowTo(Instant.fromEpochMilliseconds(dateUtil.now()), AppTimeZone.current())

        // ===== Phase 2: Bucketed data → cache (was PrepareBucketedDataWorker) =====
        graphStep("prepareBucketedData") { prepareBucketedData(data) }
        if (isStopped()) return WorkOutcome.Stopped

        // ===== Phase 3: BG readings → cache (was PrepareBgDataWorker) =====
        graphStep("prepareBgData") { prepareBgData(data) }

        data.signals.emitProgress(CalculationWorkflow.ProgressData.DRAW_BG, 100)
        if (isStopped()) return WorkOutcome.Stopped

        // ===== Phases 4 & 5: IOB/COB autosens + graph data prep (was IobCobOref* + PrepareIobAutosens) =====
        // True once this run no longer owns the chain: it was stopped, or a newer generation took the
        // slot. Asked again right before the result is published, see publishAds().
        val superseded = { isStopped() || workflowChainData.prepareFor(job, generation) == null }
        if (activePlugin.activeSensitivity.isOref1) runIobCobOref1(data, isStopped, superseded) else runIobCobOref(data, isStopped, superseded)
        if (isStopped()) return WorkOutcome.Stopped
        graphStep("prepareIobAutosensGraphData") { prepareIobAutosensGraphData(data, isStopped) }
        if (isStopped()) return WorkOutcome.Stopped
        data.signals.emitProgress(CalculationWorkflow.ProgressData.DRAW_IOB, 100)

        // ===== Phase 6: Final progress emit (terminal worker only) =====
        if (data.emitFinalProgress) {
            data.signals.emitProgress(CalculationWorkflow.ProgressData.DRAW_FINAL, 100)
        }

        return WorkOutcome.Success
    }

    /**
     * Runs a step that only fills the graphs, so that an error in it does not stop the loop (#5662).
     *
     * The loop runs after this phase, and only when the phase succeeds. It needs the glucose data and the
     * IOB and COB pass, and these still fail the phase when they throw. It needs nothing that these steps
     * write: they fill the overview cache, which only the screens read. The IOB graph step also fills the
     * IOB cache of the calculator, which the loop reads, but a value is stored there only when it is
     * complete. So an error here should cost the graph, not the loop run for this glucose reading. With
     * bad data that stays in the graph window, it used to cost every run until the data was out of it.
     *
     * The graph then keeps its old values, and nothing on the screen shows it. So the error is logged
     * every time and sent to Crashlytics once per kind, see [CalculationErrorReports]. Throwable, as in
     * the executor: whatever the step throws, the graph is all it can cost.
     */
    private suspend fun graphStep(step: String, body: suspend () -> Unit) {
        try {
            body()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val message = "Graph step $step failed, the calculation goes on without it"
            aapsLogger.error(LTag.AUTOSENS, message, e)
            errorReports.report(message, e)
        }
    }

    /**
     * The carbs belonging to one 5 minute bucket, taken from the span read once per calculation pass.
     *
     * This used to be a database query of its own for every bucket, with `from = bgTime - 5min + 1` and
     * `to = bgTime`. That query keeps rows where `(timestamp + duration) > from AND timestamp <= to`,
     * expands any entry that has a duration into 15 minute ticks, and then drops the expanded entries
     * outside `from..to`. Both bounds only widen when the whole span is read at once, and the expansion
     * of an entry does not depend on the window, so the single read is a superset of every per-bucket
     * read and the timestamp test below selects the same rows out of it.
     *
     * The `+1` is the #4596 guard: without it two neighbouring buckets both count a carb that falls on
     * the boundary they share. `internal` so it can be unit-tested.
     */
    internal fun carbsForBucket(windowCarbs: List<CA>, bgTime: Long): List<CA> =
        windowCarbs.filter { it.timestamp in (bgTime - T.mins(5).msecs() + 1)..bgTime }

    /** The result of [deviationSlopes]. The default values are the ones used when there is no hour of rows to read. */
    internal data class DeviationSlopes(val fromMaxDeviation: Double = 0.0, val fromMinDeviation: Double = 999.0)

    /**
     * The deviation slopes over the last hour, for the meal detection: from the highest and from the lowest
     * average deviation in that hour to [avgDeviation] at [bgTime]. The oref1 and the oref pass both use it.
     *
     * The rows of that hour are the rows after [hourAgoIndex] in [table]. The row of [bgTime] is not there yet.
     * A full hour has 11 rows, but a reading below 39, a reading without a profile or a gap in the readings
     * gets no row, so there can be fewer. Then only the rows that are there are read. Before, the read went
     * past the end of the table, the IOB and COB pass failed and the loop did not run for that reading.
     *
     * `internal` so it can be unit-tested.
     */
    internal fun deviationSlopes(table: LongSparseArray<AutosensData>, hourAgoIndex: Int, avgDeviation: Double, bgTime: Long): DeviationSlopes {
        var slopeFromMaxDeviation = 0.0
        var slopeFromMinDeviation = 999.0
        var maxDeviation = 0.0
        var minDeviation = 999.0
        val lastIndex = min(hourAgoIndex + 11, table.size() - 1)
        for (index in hourAgoIndex + 1..lastIndex) {
            val ad = table.valueAt(index)
            aapsLogger.debug(LTag.AUTOSENS) { ">>>>> past=${index - hourAgoIndex} ad=$ad" }
            val deviationSlope = (ad.avgDeviation - avgDeviation) / (ad.time - bgTime) * 1000 * 60 * 5
            if (ad.avgDeviation > maxDeviation) {
                slopeFromMaxDeviation = min(0.0, deviationSlope)
                maxDeviation = ad.avgDeviation
            }
            if (ad.avgDeviation < minDeviation) {
                slopeFromMinDeviation = max(0.0, deviationSlope)
                minDeviation = ad.avgDeviation
            }
        }
        return DeviationSlopes(slopeFromMaxDeviation, slopeFromMinDeviation)
    }

    // ---------- Phase 1 helpers (LoadBgDataWorker logic) ----------

    private suspend fun AutosensDataStore.loadBgData(to: Long) {
        val start = to - T.hours((24 + 10 /* max dia */).toLong()).msecs()
        // there can be some readings with time in close future (caused by wrong time setting on sensor)
        // so add 2 minutes
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(start, to + T.mins(2).msecs(), false)
        dataLock.withLock {
            bgReadings = readings
            aapsLogger.debug(LTag.AUTOSENS) { "BG data loaded. Size: ${bgReadings.size} Start date: ${dateUtil.dateAndTimeString(start)} End date: ${dateUtil.dateAndTimeString(to)}" }
            createBucketedData(aapsLogger, dateUtil)
            // Drop autosens entries that fell out of the window this run works on. Nothing can ask for
            // them any more: every reader is bounded either by the bucketed data built above or by the
            // detection start, and both live inside [start, to].
            //
            // The cut is `start`, so it follows this run's own `to` and never the wall clock. The
            // history browser runs the same code on its own store with `to` in the past, and a cut
            // taken from `now` would empty that store on every step.
            //
            // This runs on the LIVE store in phase 1, on purpose. Phase 4 works on a clone whose
            // publish is skipped when the run is superseded, which is exactly the case where the table
            // needs pruning most, and it mutates that clone's table outside this lock.
            pruneOlderThan(start, aapsLogger, dateUtil)
        }
    }

    private suspend fun AutosensDataStore.smoothData() {
        val workingCopy = dataLock.withLock {
            bucketedData?.map { it.copy(smoothed = null, calibrated = null) }?.toMutableList()
        } ?: return
        val calibrated = activePlugin.activeCalibration.calibrate(workingCopy, CalibrationContext.NONE)
        val smoothed = activePlugin.activeSmoothing.smooth(calibrated)
        dataLock.withLock {
            bucketedData = smoothed
        }
    }

    // ---------- Phase 2 (PrepareBucketedDataWorker logic) ----------

    private suspend fun prepareBucketedData(data: PrepareGraphData) {
        val bucketedData = data.iobCobCalculator.ads.getBucketedDataTableCopy() ?: return
        if (bucketedData.isEmpty()) {
            aapsLogger.debug("No bucketed data.")
            return
        }
        // Refresh the 24h window so history navigation doesn't inherit a stale range. The horizon is
        // kept rather than rewritten, see keptEndTime.
        val newToTime = data.overviewData.toTime
        val newFromTime = newToTime - T.hours(Constants.GRAPH_TIME_RANGE_HOURS.toLong()).msecs()
        val newEndTime = keptEndTime(data.cache.timeRangeFlow.value?.endTime, newToTime)
        data.cache.updateTimeRange(TimeRange(fromTime = newFromTime, toTime = newToTime, endTime = newEndTime))

        val highMark = preferences.get(UnitDoubleKey.OverviewHighMark)
        val lowMark = preferences.get(UnitDoubleKey.OverviewLowMark)
        val autoIsfRows = persistenceLayer.getAutoIsfValuesFromTimeToTime(newFromTime, newToTime)

        val bucketedDataPoints = bucketedData
            .filter { it.timestamp in newFromTime..newToTime }
            .map { value ->
                val valueInUnits = profileUtil.fromMgdlToUnits(value.recalculated)
                val range = when {
                    valueInUnits > highMark -> BgRange.HIGH
                    valueInUnits < lowMark  -> BgRange.LOW
                    else                    -> BgRange.IN_RANGE
                }
                BgDataPoint(
                    timestamp = value.timestamp,
                    value = valueInUnits,
                    range = range,
                    type = BgType.BUCKETED,
                    filledGap = value.filledGap,
                    dominantIsf = dominantFor(value.timestamp, autoIsfRows)
                )
            }
        data.cache.updateBucketedData(bucketedDataPoints)
    }

    // ---------- Phase 3 (PrepareBgDataWorker logic) ----------

    private suspend fun prepareBgData(data: PrepareGraphData) {
        val toTime = data.overviewData.toTime
        val fromTime = toTime - T.hours(Constants.GRAPH_TIME_RANGE_HOURS.toLong()).msecs()
        val bgReadingsArray = persistenceLayer.getBgReadingsDataFromTimeToTime(fromTime, toTime, false)

        val highMarkInUnits = preferences.get(UnitDoubleKey.OverviewHighMark)
        val lowMarkInUnits = preferences.get(UnitDoubleKey.OverviewLowMark)
        val autoIsfRows = persistenceLayer.getAutoIsfValuesFromTimeToTime(fromTime, toTime)

        val newestFirstRaw = bgReadingsArray
            .filter { it.timestamp in fromTime..toTime && (it.noise ?: 0.0) > 10.0 }
            .sortedByDescending { it.timestamp }
        val smoothedRaw = displayRawSmoothing.smoothForDisplay(newestFirstRaw.map { it.timestamp to it.noise!! })
        // 2026-11-16, per explicit request (as 3426): with the switch on, the UKF line uses the libre slope and offset, so it can be
        // compared with the BG line. Off (default) leaves it as smoothed. Display only.
        val ukfCalibrated = preferences.get(BooleanKey.Ukf1ApplyLibreCalibration)
        val ukfSlope = preferences.get(DoubleKey.FslCalSlope)
        val ukfOffsetMgdl = preferences.get(DoubleKey.FslCalOffset) * if (profileUtil.units == GlucoseUnit.MMOL) Constants.MMOLL_TO_MGDL else 1.0
        val ukfByTime = newestFirstRaw.mapIndexedNotNull { index, bg ->
            smoothedRaw.getOrNull(index)?.let { bg.timestamp to if (ukfCalibrated) max(40.0, it * ukfSlope + ukfOffsetMgdl) else it }
        }.toMap()

        val bgDataPoints = bgReadingsArray
            .filter { it.timestamp in fromTime..toTime }
            .map { bg ->
                val valueInUnits = profileUtil.fromMgdlToUnits(bg.value)
                BgDataPoint(
                    timestamp = bg.timestamp,
                    value = valueInUnits,
                    range = when {
                        valueInUnits > highMarkInUnits -> BgRange.HIGH
                        valueInUnits < lowMarkInUnits  -> BgRange.LOW
                        else                           -> BgRange.IN_RANGE
                    },
                    type = BgType.REGULAR,
                    dominantIsf = dominantFor(bg.timestamp, autoIsfRows),
                    rawValue = bg.noise?.takeIf { it > 10.0 }?.let { profileUtil.fromMgdlToUnits(it) } ?: 0.0,
                    ukfValue = ukfByTime[bg.timestamp]?.let { profileUtil.fromMgdlToUnits(it) } ?: 0.0,
                    utcOffset = bg.utcOffset
                )
            }

        // Keeps the horizon the post phase put there, see keptEndTime.
        val endTime = keptEndTime(data.cache.timeRangeFlow.value?.endTime, toTime)
        data.cache.updateTimeRange(TimeRange(fromTime = fromTime, toTime = toTime, endTime = endTime))
        data.cache.updateBgReadings(bgDataPoints)
    }

    // ---------- Phase 4: IOB/COB oref1 (was IobCobOref1Worker) ----------

    private suspend fun runIobCobOref1(data: PrepareGraphData, isStopped: () -> Boolean, superseded: () -> Boolean) {
        val start = dateUtil.now()
        try {
            aapsLogger.debug(LTag.AUTOSENS, "AUTOSENSDATA thread started: ${data.reason}")
            if (!profileFunction.isProfileValid("IobCobThread")) {
                aapsLogger.debug(LTag.AUTOSENS, "Aborting calculation thread (No profile): ${data.reason}")
                return
            }
            val oldestTimeWithData = data.iobCobCalculator.calculateDetectionStart(data.end, data.limitDataToOldestAvailable)
            // work on local copy and set back when finished
            val ads = data.iobCobCalculator.ads.clone()
            val bucketedData = ads.bucketedData
            val autosensDataTable = ads.autosensDataTable
            if (bucketedData == null || bucketedData.size < 3) {
                aapsLogger.debug(LTag.AUTOSENS) { "Aborting calculation thread (No bucketed data available): ${data.reason}" }
                return
            }
            val prevDataTime = ads.roundUpTime(bucketedData[bucketedData.size - 3].timestamp)
            aapsLogger.debug(LTag.AUTOSENS) { "Prev data time: " + dateUtil.dateAndTimeString(prevDataTime) }
            var previous = autosensDataTable[prevDataTime]
            // These three inputs depend only on the fixed detection start, so read them once here instead
            // of inside detectSensitivity, which is called for every bucketed data point in the loop below.
            val sensitivityProfile = profileFunction.getProfile()
            val siteChanges = persistenceLayer.getTherapyEventDataFromTime(oldestTimeWithData, TE.Type.CANNULA_CHANGE, true)
            val profileSwitches = persistenceLayer.getProfileSwitchesFromTime(oldestTimeWithData, true)
            // Same idea for the carbs. This used to be one database call per bucketed data point, so a cold
            // start over the full 24h + DIA window made about 400 round trips, each a suspend call hopping to
            // the IO dispatcher. On the incremental path only the newest bucket or two is computed, which is
            // why it was never felt there.
            //
            // One call over the whole span is a superset of every per-bucket call: the query keeps rows with
            // (timestamp + duration) > from AND timestamp <= to, both bounds widen here, and the expansion of
            // a carb entry depends only on the entry itself. So the filter in the loop picks exactly the same
            // rows out of it.
            val windowCarbs = persistenceLayer.getCarbsFromTimeToTimeExpanded(
                ads.roundUpTime(bucketedData[bucketedData.size - 1].timestamp) - T.mins(5).msecs() + 1,
                ads.roundUpTime(bucketedData[0].timestamp),
                true
            )
            // Loaded when the first bucket needs it, see isfForCarbsFrom
            var isfForCarbs: IsfForCarbs? = null
            // start from oldest to be able sub cob
            for (i in bucketedData.size - 4 downTo 0) {
                data.signals.emitProgress(CalculationWorkflow.ProgressData.IOB_COB_OREF, 100 - (100.0 * i / bucketedData.size).toInt())
                if (isStopped()) {
                    aapsLogger.debug(LTag.AUTOSENS, "Aborting calculation thread (trigger): ${data.reason}")
                    return
                }
                // check if data already exists
                var bgTime = bucketedData[i].timestamp
                bgTime = ads.roundUpTime(bgTime)
                if (bgTime > ads.roundUpTime(dateUtil.now())) continue
                var existing: AutosensData?
                if (autosensDataTable[bgTime].also { existing = it } != null) {
                    previous = existing
                    continue
                }
                val profile = profileFunction.getProfile(bgTime)
                if (profile == null) {
                    aapsLogger.debug(LTag.AUTOSENS, "Aborting calculation thread (no profile): ${data.reason}")
                    continue
                }
                aapsLogger.debug(LTag.AUTOSENS, "Processing calculation thread: ${data.reason} ($i/${bucketedData.size})")
                val autosensData = autosensDataProvider()
                autosensData.time = bgTime
                if (previous != null) autosensData.activeCarbsList = previous.cloneCarbsList() else autosensData.activeCarbsList = ArrayList()

                var avgDelta: Double
                var delta: Double
                val bg: Double = bucketedData[i].recalculated
                if (bg < 39 || bucketedData[i + 3].recalculated < 39) {
                    aapsLogger.error("! value < 39")
                    continue
                }
                autosensData.bg = bg
                delta = bg - bucketedData[i + 1].recalculated
                avgDelta = (bg - bucketedData[i + 3].recalculated) / 3
                val carbsIsf = isfForCarbs ?: isfForCarbsFrom(bucketedData[i].timestamp).also { isfForCarbs = it }
                val sens = bucketIsfForCarbs(carbsIsf, profile, bgTime, bucketedData[i].timestamp, i)
                val iob = data.iobCobCalculator.calculateFromTreatmentsAndTemps(bgTime, profile)
                val bgi = -iob.activity * sens * 5
                val deviation = delta - bgi
                val avgDeviation = ((avgDelta - bgi) * 1000).roundToLong() / 1000.0
                var slopes = DeviationSlopes()

                // https://github.com/openaps/oref0/blob/master/lib/determine-basal/cob-autosens.js#L169
                if (i < bucketedData.size - 16) { // we need 1h of data to calculate minDeviationSlope
                    val hourAgo = bgTime + 10 * 1000 - 60 * 60 * 1000L
                    val hourAgoData = ads.getAutosensDataAtTime(hourAgo)
                    if (hourAgoData != null) {
                        val initialIndex = autosensDataTable.indexOfKey(hourAgoData.time)
                        aapsLogger.debug(LTag.AUTOSENS) { ">>>>> bucketed_data.size()=" + bucketedData.size + " i=" + i + " hourAgoData=" + hourAgoData.toString() }
                        slopes = deviationSlopes(autosensDataTable, initialIndex, avgDeviation, bgTime)
                    } else {
                        aapsLogger.debug(LTag.AUTOSENS) { ">>>>> bucketed_data.size()=${bucketedData.size} i=$i hourAgoData=null" }
                    }
                }
                // Use exclusive start (+1ms) to avoid double-counting carbs at window boundaries
                // when consecutive 5-min windows share a boundary timestamp (issue #4596)
                val recentCarbTreatments = carbsForBucket(windowCarbs, bgTime)
                for (recentCarbTreatment in recentCarbTreatments) {
                    autosensData.carbsFromBolus += recentCarbTreatment.amount
                    val isAAPSOrWeighted = activePlugin.activeSensitivity.isMinCarbsAbsorptionDynamic
                    if (recentCarbTreatment.amount > 0) {
                        val sensForCarbs = carbsIsf.isfMgdl(profile, recentCarbTreatment.timestamp)
                        val ic = profile.getIc(recentCarbTreatment.timestamp)
                        autosensData.activeCarbsList.add(fromCarbs(recentCarbTreatment, isOref1 = true, isAAPSOrWeighted, sensForCarbs, ic, aapsLogger, dateUtil, preferences))
                    }
                    autosensData.pastSensitivity += "[" + decimalFormatter.to0Decimal(recentCarbTreatment.amount) + "g]"
                }

                // if we are absorbing carbs
                if (previous != null && previous.cob > 0) {
                    val totalMinCarbsImpact = preferences.get(DoubleKey.ApsSmbMin5MinCarbsImpact)
                    val ci = max(deviation, totalMinCarbsImpact)
                    if (ci != deviation) autosensData.failOverToMinAbsorptionRate = true
                    autosensData.this5MinAbsorption = ci * profile.getIc(bgTime) / sens
                    autosensData.cob = max(previous.cob - autosensData.this5MinAbsorption, 0.0)
                    autosensData.mealCarbs = previous.mealCarbs
                    autosensData.deductAbsorbedCarbs()
                    autosensData.usedMinCarbsImpact = totalMinCarbsImpact
                    autosensData.absorbing = previous.absorbing
                    autosensData.mealStartCounter = previous.mealStartCounter
                    autosensData.type = previous.type
                    autosensData.uam = previous.uam
                }
                val isAAPSOrWeighted = activePlugin.activeSensitivity.isMinCarbsAbsorptionDynamic
                autosensData.removeOldCarbs(bgTime, isAAPSOrWeighted)
                autosensData.cob = max(autosensData.cob + autosensData.carbsFromBolus, 0.0)
                autosensData.mealCarbs += autosensData.carbsFromBolus
                autosensData.deviation = deviation
                autosensData.bgi = bgi
                autosensData.sens = sens
                autosensData.delta = delta
                autosensData.avgDelta = avgDelta
                autosensData.avgDeviation = avgDeviation
                autosensData.slopeFromMaxDeviation = slopes.fromMaxDeviation
                autosensData.slopeFromMinDeviation = slopes.fromMinDeviation

                // If mealCOB is zero but all deviations since hitting COB=0 are positive, exclude from autosens
                if (autosensData.cob > 0 || autosensData.absorbing || autosensData.mealCarbs > 0) {
                    autosensData.absorbing = deviation > 0
                    if (autosensData.mealStartCounter > 60 && autosensData.cob < 0.5) {
                        autosensData.absorbing = false
                    }
                    if (!autosensData.absorbing && autosensData.cob < 0.5) {
                        autosensData.mealCarbs = 0.0
                    }
                    if (autosensData.type != "csf") {
                        autosensData.mealStartCounter = 0
                    }
                    autosensData.mealStartCounter++
                    autosensData.type = "csf"
                } else {
                    val currentBasal = profile.getBasal(bgTime)
                    if (iob.iob > 2 * currentBasal || autosensData.uam || autosensData.mealStartCounter < 9) {
                        autosensData.mealStartCounter++
                        autosensData.uam = deviation > 0
                        autosensData.type = "uam"
                    } else {
                        autosensData.type = "non-meal"
                    }
                }

                when (autosensData.type) {
                    "non-meal" -> {
                        when {
                            abs(deviation) < Constants.DEVIATION_TO_BE_EQUAL -> {
                                autosensData.pastSensitivity += "="
                                autosensData.validDeviation = true
                            }

                            deviation > 0                                    -> {
                                autosensData.pastSensitivity += "+"
                                autosensData.validDeviation = true
                            }

                            else                                             -> {
                                autosensData.pastSensitivity += "-"
                                autosensData.validDeviation = true
                            }
                        }
                    }

                    "uam"      -> {
                        autosensData.pastSensitivity += "u"
                    }

                    else       -> {
                        autosensData.pastSensitivity += "x"
                    }
                }

                // add one neutral deviation every 2 hours to help decay over long exclusion periods
                // Local wall clock, exactly what GregorianCalendar read before.
                val local = Instant.fromEpochMilliseconds(bgTime).toLocalDateTime(AppTimeZone.current())
                val minute = local.minute
                val hours = local.hour
                if (minute in 0..4 && hours % 2 == 0) autosensData.extraDeviation.add(0.0)
                previous = autosensData
                if (bgTime < dateUtil.now()) autosensDataTable.put(bgTime, autosensData)
                aapsLogger.debug(LTag.AUTOSENS) {
                    "Running detectSensitivity from: " + dateUtil.dateAndTimeString(oldestTimeWithData) + " to: " + dateUtil.dateAndTimeString(bgTime) + " lastDataTime:" + ads.lastDataTime(dateUtil)
                }
                val sensitivity = activePlugin.activeSensitivity.detectSensitivity(ads, oldestTimeWithData, bgTime, sensitivityProfile, siteChanges, profileSwitches)
                aapsLogger.debug(LTag.AUTOSENS, "Sensitivity result: $sensitivity")
                autosensData.autosensResult = sensitivity
                aapsLogger.debug(LTag.AUTOSENS) { autosensData.toString() }
            }
            publishAds(data, ads, superseded)
        } finally {
            data.signals.emitProgress(CalculationWorkflow.ProgressData.IOB_COB_OREF, 100)
            aapsLogger.debug(LTag.AUTOSENS) { "AUTOSENSDATA thread ended: ${data.reason}" }
            profiler.log(LTag.AUTOSENS, "IobCobOref1Thread", start)
        }
    }

    // ---------- Phase 4: IOB/COB oref (was IobCobOrefWorker) ----------

    private suspend fun runIobCobOref(data: PrepareGraphData, isStopped: () -> Boolean, superseded: () -> Boolean) {
        val start = dateUtil.now()
        try {
            aapsLogger.debug(LTag.AUTOSENS) { "AUTOSENSDATA thread started: ${data.reason}" }
            if (!profileFunction.isProfileValid("IobCobThread")) {
                aapsLogger.debug(LTag.AUTOSENS) { "Aborting calculation thread (No profile): ${data.reason}" }
                return
            }
            val oldestTimeWithData = data.iobCobCalculator.calculateDetectionStart(data.end, data.limitDataToOldestAvailable)
            // work on local copy and set back when finished
            val ads = data.iobCobCalculator.ads.clone()
            val bucketedData = ads.bucketedData
            val autosensDataTable = ads.autosensDataTable
            if (bucketedData == null || bucketedData.size < 3) {
                aapsLogger.debug(LTag.AUTOSENS) { "Aborting calculation thread (No bucketed data available): ${data.reason}" }
                return
            }
            val prevDataTime = ads.roundUpTime(bucketedData[bucketedData.size - 3].timestamp)
            aapsLogger.debug(LTag.AUTOSENS) { "Prev data time: " + dateUtil.dateAndTimeString(prevDataTime) }
            var previous = autosensDataTable[prevDataTime]
            // These three inputs depend only on the fixed detection start, so read them once here instead
            // of inside detectSensitivity, which is called for every bucketed data point in the loop below.
            val sensitivityProfile = profileFunction.getProfile()
            val siteChanges = persistenceLayer.getTherapyEventDataFromTime(oldestTimeWithData, TE.Type.CANNULA_CHANGE, true)
            val profileSwitches = persistenceLayer.getProfileSwitchesFromTime(oldestTimeWithData, true)
            // One call for the whole span instead of one per bucketed data point - see the same hoist in the
            // first calculation block above for why it is equivalent.
            val windowCarbs = persistenceLayer.getCarbsFromTimeToTimeExpanded(
                ads.roundUpTime(bucketedData[bucketedData.size - 1].timestamp) - T.mins(5).msecs() + 1,
                ads.roundUpTime(bucketedData[0].timestamp),
                true
            )
            // Loaded when the first bucket needs it, see isfForCarbsFrom
            var isfForCarbs: IsfForCarbs? = null
            // start from oldest to be able to sub cob
            for (i in bucketedData.size - 4 downTo 0) {
                data.signals.emitProgress(CalculationWorkflow.ProgressData.IOB_COB_OREF, 100 - (100.0 * i / bucketedData.size).toInt())
                if (isStopped()) {
                    aapsLogger.debug(LTag.AUTOSENS) { "Aborting calculation thread (trigger): ${data.reason}" }
                    return
                }
                // check if data already exists
                var bgTime = bucketedData[i].timestamp
                bgTime = ads.roundUpTime(bgTime)
                if (bgTime > ads.roundUpTime(dateUtil.now())) continue
                var existing: AutosensData?
                if (autosensDataTable[bgTime].also { existing = it } != null) {
                    previous = existing
                    continue
                }
                val profile = profileFunction.getProfile(bgTime)
                if (profile == null) {
                    aapsLogger.debug(LTag.AUTOSENS) { "Aborting calculation thread (no profile): ${data.reason}" }
                    continue
                }
                aapsLogger.debug(LTag.AUTOSENS) { "Processing calculation thread: ${data.reason} ($i/${bucketedData.size})" }
                val autosensData = autosensDataProvider()
                autosensData.time = bgTime
                if (previous != null) autosensData.activeCarbsList = previous.cloneCarbsList() else autosensData.activeCarbsList = ArrayList()

                var avgDelta: Double
                var delta: Double
                val bg: Double = bucketedData[i].recalculated
                if (bg < 39 || bucketedData[i + 3].recalculated < 39) {
                    aapsLogger.error("! value < 39")
                    continue
                }
                autosensData.bg = bg
                delta = bg - bucketedData[i + 1].recalculated
                avgDelta = (bg - bucketedData[i + 3].recalculated) / 3
                val carbsIsf = isfForCarbs ?: isfForCarbsFrom(bucketedData[i].timestamp).also { isfForCarbs = it }
                val sens = bucketIsfForCarbs(carbsIsf, profile, bgTime, bucketedData[i].timestamp, i)
                val iob = data.iobCobCalculator.calculateFromTreatmentsAndTemps(bgTime, profile)
                val bgi = -iob.activity * sens * 5
                val deviation = delta - bgi
                val avgDeviation = ((avgDelta - bgi) * 1000).roundToLong() / 1000.0
                var slopes = DeviationSlopes()

                // https://github.com/openaps/oref0/blob/master/lib/determine-basal/cob-autosens.js#L169
                if (i < bucketedData.size - 16) {
                    val hourAgo = bgTime + 10 * 1000 - 60 * 60 * 1000L
                    val hourAgoData = ads.getAutosensDataAtTime(hourAgo)
                    if (hourAgoData != null) {
                        val initialIndex = autosensDataTable.indexOfKey(hourAgoData.time)
                        aapsLogger.debug(LTag.AUTOSENS) { ">>>>> bucketed_data.size()=" + bucketedData.size + " i=" + i + " hourAgoData=" + hourAgoData.toString() }
                        slopes = deviationSlopes(autosensDataTable, initialIndex, avgDeviation, bgTime)
                    } else {
                        aapsLogger.debug(LTag.AUTOSENS) { ">>>>> bucketed_data.size()=${bucketedData.size} i=$i hourAgoData=null" }
                    }
                }
                // Use exclusive start (+1ms) to avoid double-counting carbs at window boundaries (issue #4596)
                val recentCarbTreatments = carbsForBucket(windowCarbs, bgTime)
                for (recentCarbTreatment in recentCarbTreatments) {
                    autosensData.carbsFromBolus += recentCarbTreatment.amount
                    val isAAPSOrWeighted = activePlugin.activeSensitivity.isMinCarbsAbsorptionDynamic
                    if (recentCarbTreatment.amount > 0) {
                        val sensForCarbs = carbsIsf.isfMgdl(profile, recentCarbTreatment.timestamp)
                        val ic = profile.getIc(recentCarbTreatment.timestamp)
                        autosensData.activeCarbsList.add(fromCarbs(recentCarbTreatment, isOref1 = false, isAAPSOrWeighted, sensForCarbs, ic, aapsLogger, dateUtil, preferences))
                    }
                    autosensData.pastSensitivity += "[" + decimalFormatter.to0Decimal(recentCarbTreatment.amount) + "g]"
                }

                if (previous != null && previous.cob > 0) {
                    var totalMinCarbsImpact = 0.0
                    if (activePlugin.activeSensitivity.isMinCarbsAbsorptionDynamic) {
                        for (ii in autosensData.activeCarbsList.indices) {
                            val c = autosensData.activeCarbsList[ii]
                            totalMinCarbsImpact += c.min5minCarbImpact
                        }
                    } else {
                        totalMinCarbsImpact = preferences.get(DoubleKey.ApsAmaMin5MinCarbsImpact)
                    }
                    val ci = max(deviation, totalMinCarbsImpact)
                    if (ci != deviation) autosensData.failOverToMinAbsorptionRate = true
                    autosensData.this5MinAbsorption = ci * profile.getIc(bgTime) / sens
                    autosensData.cob = max(previous.cob - autosensData.this5MinAbsorption, 0.0)
                    autosensData.deductAbsorbedCarbs()
                    autosensData.usedMinCarbsImpact = totalMinCarbsImpact
                }
                val isAAPSOrWeighted = activePlugin.activeSensitivity.isMinCarbsAbsorptionDynamic
                autosensData.removeOldCarbs(bgTime, isAAPSOrWeighted)
                autosensData.cob = max(autosensData.cob + autosensData.carbsFromBolus, 0.0)
                autosensData.deviation = deviation
                autosensData.bgi = bgi
                autosensData.sens = sens
                autosensData.delta = delta
                autosensData.avgDelta = avgDelta
                autosensData.avgDeviation = avgDeviation
                autosensData.slopeFromMaxDeviation = slopes.fromMaxDeviation
                autosensData.slopeFromMinDeviation = slopes.fromMinDeviation

                // calculate autosens only without COB
                if (autosensData.cob <= 0) {
                    when {
                        abs(deviation) < Constants.DEVIATION_TO_BE_EQUAL -> {
                            autosensData.pastSensitivity += "="
                            autosensData.validDeviation = true
                        }

                        deviation > 0                                    -> {
                            autosensData.pastSensitivity += "+"
                            autosensData.validDeviation = true
                        }

                        else                                             -> {
                            autosensData.pastSensitivity += "-"
                            autosensData.validDeviation = true
                        }
                    }
                } else {
                    autosensData.pastSensitivity += "C"
                }
                previous = autosensData
                if (bgTime < dateUtil.now()) autosensDataTable.put(bgTime, autosensData)
                aapsLogger.debug(LTag.AUTOSENS) {
                    "Running detectSensitivity from: ${dateUtil.dateAndTimeString(oldestTimeWithData)} to: ${dateUtil.dateAndTimeString(bgTime)} lastDataTime:${ads.lastDataTime(dateUtil)}"
                }
                val sensitivity = activePlugin.activeSensitivity.detectSensitivity(ads, oldestTimeWithData, bgTime, sensitivityProfile, siteChanges, profileSwitches)
                aapsLogger.debug(LTag.AUTOSENS) { "Sensitivity result: $sensitivity" }
                autosensData.autosensResult = sensitivity
                aapsLogger.debug(LTag.AUTOSENS, autosensData.toString())
            }
            publishAds(data, ads, superseded)
        } finally {
            data.signals.emitProgress(CalculationWorkflow.ProgressData.IOB_COB_OREF, 100)
            aapsLogger.debug(LTag.AUTOSENS) { "AUTOSENSDATA thread ended: ${data.reason}" }
            profiler.log(LTag.AUTOSENS, "IobCobThread", start)
        }
    }

    /**
     * Puts the locally computed store back into the live calculator, but only while this run still
     * owns the chain.
     *
     * The run works on a clone taken at the start of the phase, and it can outlive the moment it was
     * replaced. Stopping is cooperative: the run sees its stop flag at its next check, at the top of
     * the bucket loop, up to one bucket away. `stopCalculation()` waits for that only a few seconds,
     * and a start that replaces the run does not wait at all. The caller then invalidates the live
     * store and starts a new chain while this run may still be alive. Without the check below this
     * run would write its clone, taken before that invalidation, over the state the new chain has
     * already prepared: a lost update (issue #5066).
     *
     * The check makes the window small but cannot close it completely, because the caller invalidates
     * the store before it registers the new generation.
     *
     * [EventAutosensCalculationFinished] is sent either way. It only asks its listeners to refresh, and
     * the graph data in `data.cache` was written by this run whether or not the store was published.
     */
    private fun publishAds(data: PrepareGraphData, ads: AutosensDataStore, superseded: () -> Boolean) {
        if (superseded()) aapsLogger.debug(LTag.AUTOSENS) { "Skipping ads publish (superseded): ${data.reason}" }
        else data.iobCobCalculator.ads = ads
        // On the app scope, not a bare Thread: same fire-and-forget timing as before, but plain
        // Kotlin. NOTE this still outlives a superseded chain, exactly as the thread did.
        scope.launch {
            delay(1000)
            rxBus.send(EventAutosensCalculationFinished(data.triggeredByNewBG))
        }
    }

    /**
     * The stored loop results the buckets from [oldestReading] on need. Loaded when the first bucket is
     * calculated: the buckets go from the oldest, and most runs calculate only the newest one or two, so
     * this reads about one day of results and not the whole span of the cache. The 5 minutes before cover
     * the carbs of that first bucket.
     */
    private suspend fun isfForCarbsFrom(oldestReading: Long): IsfForCarbs =
        IsfForCarbs.load(persistenceLayer, oldestReading - T.mins(5).msecs(), dateUtil.now())

    /**
     * The ISF for carbs of one bucket, the same on a master and on its clients (issue #5404).
     *
     * The loop results count up to the bucket's own reading, [readingTime], not up to [bgTime], which is
     * rounded up to the next minute. The loop run that this reading starts ends inside that minute. It would
     * count or not depending on whether it had finished when the bucket was calculated, and a master
     * calculates the bucket before its loop runs. The profile ISF, when it applies, is read at [bgTime], as
     * it always was.
     */
    private fun bucketIsfForCarbs(isfForCarbs: IsfForCarbs, profile: EffectiveProfile, bgTime: Long, readingTime: Long, index: Int): Double =
        isfForCarbs.isfMgdl(profile, bgTime, resultsUntil = readingTime).also {
            // The newest bucket only, once per run: enough to compare a master and its client
            if (index == 0) aapsLogger.debug(LTag.AUTOSENS) { "ISF for carbs at ${dateUtil.dateAndTimeAndSecondsString(readingTime)}: $it" }
        }

    // ---------- Phase 5: IOB/autosens graph data (was PrepareIobAutosensGraphDataWorker) ----------

    private suspend fun prepareIobAutosensGraphData(data: PrepareGraphData, isStopped: () -> Boolean) {
        val cacheTimeRange = data.cache.timeRangeFlow.value
        val fromTime = cacheTimeRange?.fromTime ?: data.overviewData.fromTime
        // The cached end already holds the horizon: the two passes before this one keep it instead of
        // rewriting it, see keptEndTime. Nothing to widen here.
        val endTime = cacheTimeRange?.endTime ?: data.overviewData.endTime

        data.signals.emitProgress(CalculationWorkflow.ProgressData.PREPARE_IOB_AUTOSENS_DATA, 0)

        val now = dateUtil.now()
        var time = fromTime
        var maxActivity = 0.0
        val showCarbModel = preferences.get(BooleanKey.ApsAutoIsfShowCarbModelCurve)
        val recentCarbs = if (showCarbModel) {
            persistenceLayer.getCarbsFromTimeToTimeExpanded(fromTime - T.hours(6).msecs(), endTime, true)
        } else emptyList()
        val carbModelList: MutableList<GraphDataPoint> = ArrayList()
        var maxCarbModel = 0.0
        // A future time has no autosens data. The future BGI therefore takes the ISF for carbs as it is now.
        // The past BGI uses the same ISF, so the line goes on at "now" with no jump (#5304).
        val isfForFuture = if (endTime > now) IsfForCarbs.load(persistenceLayer, now, now) else null

        val iobListCompose: MutableList<GraphDataPoint> = ArrayList()
        val absIobListCompose: MutableList<GraphDataPoint> = ArrayList()
        val cobListCompose: MutableList<GraphDataPoint> = ArrayList()
        val cobFailOverListCompose: MutableList<CobFailOverPoint> = ArrayList()
        val activityListCompose: MutableList<GraphDataPoint> = ArrayList()
        val activityPredictionListCompose: MutableList<GraphDataPoint> = ArrayList()
        val bgiListCompose: MutableList<GraphDataPoint> = ArrayList()
        val bgiPredictionListCompose: MutableList<GraphDataPoint> = ArrayList()
        val deviationsListCompose: MutableList<DeviationDataPoint> = ArrayList()
        val ratioListCompose: MutableList<GraphDataPoint> = ArrayList()
        val dsMaxListCompose: MutableList<GraphDataPoint> = ArrayList()
        val dsMinListCompose: MutableList<GraphDataPoint> = ArrayList()

        val adsData = data.iobCobCalculator.ads.clone()

        while (time <= endTime) {
            if (isStopped()) return
            val progress = (time - fromTime).toDouble() / (endTime - fromTime) * 100.0
            data.signals.emitProgress(CalculationWorkflow.ProgressData.PREPARE_IOB_AUTOSENS_DATA, progress.toInt())
            val profile = profileFunction.getProfile(time)
            if (profile == null) {
                time += 5 * 60 * 1000L
                continue
            }
            val iob = data.iobCobCalculator.calculateFromTreatmentsAndTemps(time, profile)
            val baseBasalIob = data.iobCobCalculator.calculateAbsoluteIobFromBaseBasals(time)
            val absIob = IobTotal.combine(iob, baseBasalIob)
            val autosensData = adsData.getAutosensDataAtTime(time)

            iobListCompose.add(GraphDataPoint(time, iob.iob))
            absIobListCompose.add(GraphDataPoint(time, absIob.iob))

            if (autosensData != null) {
                cobListCompose.add(GraphDataPoint(time, autosensData.cob))
                if (autosensData.failOverToMinAbsorptionRate) {
                    cobFailOverListCompose.add(CobFailOverPoint(time, autosensData.cob))
                }

                val deviationType = when {
                    autosensData.type == "uam"          -> DeviationType.UAM
                    autosensData.type == "csf"          -> DeviationType.CSF
                    autosensData.pastSensitivity == "C" -> DeviationType.CSF
                    autosensData.pastSensitivity == "+" -> DeviationType.POSITIVE
                    autosensData.pastSensitivity == "-" -> DeviationType.NEGATIVE
                    else                                -> DeviationType.EQUAL
                }
                deviationsListCompose.add(DeviationDataPoint(time, autosensData.deviation, deviationType))

                ratioListCompose.add(GraphDataPoint(time, 100.0 * (autosensData.autosensResult.ratio - 1)))

                dsMaxListCompose.add(GraphDataPoint(time, autosensData.slopeFromMaxDeviation))
                dsMinListCompose.add(GraphDataPoint(time, autosensData.slopeFromMinDeviation))
            }

            if (time <= now) {
                autosensData?.let { bgiListCompose.add(GraphDataPoint(time, iob.activity * it.sens * 5.0)) }
            } else if (isfForFuture != null) {
                val isf = isfForFuture.isfMgdl(profile, time, resultsUntil = now)
                bgiPredictionListCompose.add(GraphDataPoint(time, iob.activity * isf * 5.0))
            }

            if (time <= now) activityListCompose.add(GraphDataPoint(time, iob.activity))
            else activityPredictionListCompose.add(GraphDataPoint(time, iob.activity))
            if (iob.activity > maxActivity) maxActivity = iob.activity
            else if (-iob.activity > maxActivity) maxActivity = -iob.activity
            if (showCarbModel) {
                var sum = 0.0
                for (carb in recentCarbs) {
                    val minutes = (time - carb.timestamp) / 60_000.0
                    sum += carbModelRatePer5Min(carb.amount, minutes)
                }
                carbModelList.add(GraphDataPoint(time, sum))
                if (sum > maxCarbModel) maxCarbModel = sum
            }

            time += 5 * 60 * 1000L
        }

        val iobPredictionsListCompose: MutableList<GraphDataPoint> = ArrayList()
        val lastAutosensData = adsData.getLastAutosensData("GraphData", aapsLogger, dateUtil)
        val lastAutosensResult = lastAutosensData?.autosensResult ?: AutosensResult()
        val isTempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) != null
        val iobPredictionArray = data.iobCobCalculator.calculateIobArrayForSMB(lastAutosensResult, SMBDefaults.exercise_mode, SMBDefaults.half_basal_exercise_target, isTempTarget)
        for (i in iobPredictionArray) {
            iobPredictionsListCompose.add(GraphDataPoint(i.time, i.iob))
        }
        aapsLogger.debug(LTag.AUTOSENS, "IOB prediction for AS=" + decimalFormatter.to2Decimal(lastAutosensResult.ratio) + ": " + data.iobCobCalculator.iobArrayToString(iobPredictionArray))

        // Only time and value: reading whole APS results decoded all their JSON on every run (#5248)
        val varSensListCompose = persistenceLayer.getVariableSensitivities(fromTime, endTime)
            .map { GraphDataPoint(it.timestamp, profileUtil.fromMgdlToUnits(it.valueMgdl)) }

        // A client does not work out IOB itself (2026-11-20, per explicit request): the loop phone's IOB from its status, or when
        // that history is missing or empty, the loop phone's IOB from its loop results (the AutoISF rows). Its own sum of the
        // synced boluses and temp basals differed from Live by 1.5 U on 20 Nov (2.8 against 1.28 at 00:12).
        val reportedIob = if (config.AAPSCLIENT)
            processedDeviceStatusData.trioIobHistory(preferences.get(StringKey.NsClientUrl), fromTime, min(endTime, now.toLong()))
                ?.takeIf { it.isNotEmpty() }
                ?: persistenceLayer.getAutoIsfValuesFromTimeToTime(fromTime, endTime).sortedBy { it.timestamp }
                    .map { GraphDataPoint(it.timestamp, it.iob) }
        else null
        data.cache.updateIobGraph(
            if (reportedIob != null) IobGraphData(iob = reportedIob, predictions = emptyList())
            else IobGraphData(iob = iobListCompose, predictions = iobPredictionsListCompose, insulinByMinute = insulinByMinute(data.iobCobCalculator, fromTime, endTime))
        )
        data.cache.updateAbsIobGraph(AbsIobGraphData(absIob = absIobListCompose))
        data.cache.updateCobGraph(CobGraphData(cob = cobListCompose, failOverPoints = cobFailOverListCompose))
        data.cache.updateActivityGraph(
            ActivityGraphData(
                activity = activityListCompose,
                activityPrediction = activityPredictionListCompose,
                maxActivity = maxActivity,
                carbModel = carbModelList,
                maxCarbModel = maxCarbModel,
            )
        )
        data.cache.updateBgiGraph(BgiGraphData(bgi = bgiListCompose, bgiPrediction = bgiPredictionListCompose))
        data.cache.updateDeviationsGraph(DeviationsGraphData(deviations = deviationsListCompose))
        data.cache.updateRatioGraph(RatioGraphData(ratio = ratioListCompose))
        data.cache.updateDevSlopeGraph(DevSlopeGraphData(dsMax = dsMaxListCompose, dsMin = dsMinListCompose))
        data.cache.updateVarSensGraph(VarSensGraphData(varSens = varSensListCompose))
        val autoIsfRows = persistenceLayer.getAutoIsfValuesFromTimeToTime(fromTime, endTime)
        val latestAutoIsf = autoIsfRows.maxByOrNull { it.timestamp }
        val hypoPrediction = latestAutoIsf?.let { row -> hypoPredictionMmol(row, autoIsfRows, data) }
        // The text lines describe the loop now, so an old row is not shown. The graph lines above keep every row.
        val statusTime = min(endTime, dateUtil.now())
        val currentAutoIsf = currentStatusRow(autoIsfRows, statusTime)
        // The UKF changes of the row shown now (2026-12-17, per explicit request), from the same helper the AutoISF history
        // uses, so the delta list and the history agree.
        val currentAutoIsfIndex = currentAutoIsf?.let { row -> autoIsfRows.indexOfFirst { it.timestamp == row.timestamp } }
            ?.takeIf { it >= 0 }
        val ukfDelta5Mgdl = currentAutoIsfIndex?.let { ukfDeltaMgdl(autoIsfRows, it, 5) }
        val ukfDelta15Mgdl = currentAutoIsfIndex?.let { ukfDeltaMgdl(autoIsfRows, it, 15) }
        // 2026-12-12, per explicit request: the loop's insulinReq for graph 5, from the loop results (the AIV rows do not keep it;
        // the AutoISF history's "Req" column reads the same field). A client has the loop phone's results from Nightscout.
        // 2027-01-01, per explicit request: the offset band for the status line, read straight from the newest loop result,
        // the way the 3426 app's own chip reads it. The AIV row carried it for a day and could not: the glucose row has no
        // column for it, so it was dropped on the way into the database and every row read back said 0.0, which made the
        // line fall back to the loop target for ever -- the very number the label does not mean. The reason is already in
        // the database, on the master and on a client through Nightscout, and needs no new column.
        val latestApsReason = persistenceLayer.getApsResults(fromTime, endTime).maxByOrNull { it.date }?.reason
        val insulinReqPoints = persistenceLayer.getApsResults(fromTime, endTime).mapNotNull { result ->
            runCatching { result.json()?.get("insulinReq")?.jsonPrimitive?.doubleOrNull }.getOrNull()
                ?.takeIf { it.isFinite() }?.let { GraphDataPoint(result.date, it) }
        }.sortedBy { it.timestamp }
        // HP1 at every loop row, for the glucose graph (2026-12-20, per explicit request). The raw (Libre) change comes from the
        // same place the AutoISF history's HP column reads it: the noise field of the glucose readings, newest first, with the
        // window reaching back before the first row so the oldest row has something to compare with. A row whose raw change
        // cannot be worked out is left out, so the line has a gap there instead of a made-up value. The points are in the
        // user's glucose units, like every other point the glucose graph draws.
        val rawReadingsForHp1 = persistenceLayer
            .getBgReadingsDataFromTimeToTime(fromTime - 10 * 60_000L, endTime, false)
            .map { it.timestamp to it.noise?.takeIf { noise -> noise > 10.0 } }
        val hp1Points = autoIsfRows.mapNotNull { row ->
            rawDelta5Mgdl(row.timestamp, rawReadingsForHp1)
                ?.let { GraphDataPoint(row.timestamp, profileUtil.fromMgdlToUnits(hypoPredictionMgdl(row, it))) }
        }.sortedBy { it.timestamp }
        // The same rows for the inspect pill, one per loop row (2027-01-02, per explicit request). The four lines below
        // describe the newest loop, so in the pill they stood still while the held reading moved. These follow the reading.
        // Only values the row itself keeps are here: the step counts go because the pill draws them as its own tiles, and
        // the target line goes, except TG, the row's own loop target, which joins the ratio line: the offset, the boost and
        // the threshold of that line are all of now, not of the row.
        // The notes are read once and each row's MJ state is worked out from them, the same reading as latestMjState, so
        // the pill costs no database call per row.
        val mjNotes = persistenceLayer.getTherapyEventDataFromTime(fromTime - T.hours(24).msecs(), TE.Type.NOTE, ascending = false)
        val pillStatusRows = autoIsfRows.mapIndexed { index, row ->
            val hp2 = ukfDeltaMgdl(autoIsfRows, index, 5)
                ?.let { oneDecimal(profileUtil.fromMgdlToUnits(hypoPredictionMgdl(row, it))) } ?: "--"
            val mj = mjNotes.filter { it.timestamp <= row.timestamp }.firstNotNullOfOrNull { mjStateFromNote(it.note ?: "") } ?: "NOM"
            val tg = if (row.targetMgdl == 0.0) "" else "TG=${oneDecimal(profileUtil.fromMgdlToUnits(row.targetMgdl))} "
            PillStatusRow(
                timestamp = row.timestamp,
                isf = statusIsfLine(row),
                steps = "MJ=$mj HP2=$hp2",
                ratio = tg + statusRatioLine(row, autoIsfRows)
            )
        }
        data.cache.updateAutoIsfGraph(
            AutoIsfGraphData(
                acce = autoIsfRows.map { GraphDataPoint(it.timestamp, it.acceIsf) },
                bg = autoIsfRows.map { GraphDataPoint(it.timestamp, it.bgIsf) },
                pp = autoIsfRows.map { GraphDataPoint(it.timestamp, it.ppIsf) },
                dura = autoIsfRows.map { GraphDataPoint(it.timestamp, it.duraIsf) },
                finalIsf = autoIsfRows.map { GraphDataPoint(it.timestamp, it.finalIsf) },
                iobTh = autoIsfRows.filter { it.iobThEffective != 0.0 }.map { GraphDataPoint(it.timestamp, it.iobThEffective) },
                smbDelivery = autoIsfRows.map { GraphDataPoint(it.timestamp, it.smbDeliveryRatio) },
                acceWeight = autoIsfRows.map { GraphDataPoint(it.timestamp, it.acceIsfWeight) },
                ppWeight = autoIsfRows.map { GraphDataPoint(it.timestamp, it.ppIsfWeight) },
                insulinReq = insulinReqPoints,
                loopIob = autoIsfRows.map { GraphDataPoint(it.timestamp, it.iob) },
                profileTiers = autoIsfRows.filter { it.profileTier.isNotBlank() }.map { it.timestamp to it.profileTier },
                hp1 = hp1Points,
                hypoPrediction = hypoPrediction,
                hypoPredictionAt = latestAutoIsf?.timestamp,
                statusTarget = currentAutoIsf?.let { statusTargetLine(it, latestApsReason) },
                statusIsf = currentAutoIsf?.let { statusIsfLine(it) },
                statusShortDelta = currentAutoIsf?.let { profileUtil.fromMgdlToSignedStringInUnits(it.shortAvgDelta) },
                statusLongDelta = currentAutoIsf?.let { profileUtil.fromMgdlToSignedStringInUnits(it.longAvgDelta) },
                statusAcceleration = currentAutoIsf?.bgAcceleration?.takeIf { it.isFinite() }
                    ?.let { decimalFormatter.to2Decimal(profileUtil.fromMgdlToUnits(it)) },
                statusRawDelta5Mgdl = currentAutoIsf?.let { rawDelta5Mgdl(it.timestamp, rawReadingsForHp1) }?.takeIf { it.isFinite() },
                statusUkfDelta5Text = ukfDelta5Mgdl?.let { profileUtil.fromMgdlToSignedStringInUnits(it) },
                statusUkfDelta15Text = ukfDelta15Mgdl?.let { profileUtil.fromMgdlToSignedStringInUnits(it) },
                statusRatio = currentAutoIsf?.let { statusRatioLine(it, autoIsfRows) },
                statusSteps = statusStepsLine(currentAutoIsf?.timestamp ?: statusTime, hypoPrediction.takeIf { currentAutoIsf != null }, onlyWithSteps = currentAutoIsf == null),
                pillStatus = pillStatusRows,
            )
        )

        data.signals.emitProgress(CalculationWorkflow.ProgressData.PREPARE_IOB_AUTOSENS_DATA, 100)
    }

    // Same formula as hypoPrediction2Mmol: (glucose - IOB) + 0.25*short delta + 0.25*UKF 5 minute change + COB/12, all in mmol.
    // The 5 minute change is the stored UKF glucose minus the stored value about 5 minutes earlier.
    // 2026-10-24, per explicit request: the earlier row may be up to 12 minutes back (was 8), and the UKF change is scaled to
    // 5 minutes. When it cannot be worked out (no UKF value, or no earlier row), the newest row's own 5 minute delta is used,
    // so the line no longer disappears on a client whose rows arrive late or without a UKF value.
    private suspend fun hypoPredictionMmol(latest: AIV, rows: List<AIV>, data: PrepareGraphData): Double {
        val older = if (latest.ukfRawBgl == 0.0) null else rows
            .filter { it.ukfRawBgl != 0.0 && it.timestamp in (latest.timestamp - 12 * 60_000)..(latest.timestamp - 3 * 60_000) }
            .maxByOrNull { it.timestamp }
        val mmol = 18.0182
        val ukfDelta5 = older?.let { (latest.ukfRawBgl - it.ukfRawBgl) * 5 * 60_000.0 / (latest.timestamp - it.timestamp) } ?: latest.delta
        val cob = data.iobCobCalculator.getMealDataWithWaitingForCalculationFinish().mealCOB
        return (latest.glucose / mmol - latest.iob) +
            0.25 * (latest.shortAvgDelta / mmol) +
            0.25 * (ukfDelta5 / mmol) +
            cob / 12.0
    }

    /**
     * The top of the SMB offset band, in the user's units, with boost and the IOB threshold.
     *
     * 2027-01-01, per explicit request: this used to print `row.targetMgdl`, the loop target, which a temp target moves and
     * which is a different number from the offset band the label names. The offset now comes from [reason], the newest loop
     * result, which both masters write as `targetBgOffset:` already in the user's units, so it is printed as it stands and
     * NOT put through a unit conversion. A reason that does not carry the token, on an old build or before the first loop
     * run, falls back to the loop target, so the line is never blank.
     */
    private fun statusTargetLine(row: AIV, reason: String?): String {
        val fromReason = reason?.let { TARGET_BG_OFFSET_REGEX.find(it)?.groupValues?.get(1) }
        val target = fromReason
            ?: if (row.targetMgdl == 0.0) "--" else oneDecimal(profileUtil.fromMgdlToUnits(row.targetMgdl))
        val boost = if (preferences.get(BooleanKey.ApsAutoIsfUamBoostEnabled)) "On" else "Off"
        val th = preferences.get(IntKey.ApsAutoIsfIobThPercent)
        return "targetOffset= $target  Boost= $boost  TH=$th%"
    }

    // A factor of 1.0, and an SMB ratio of 0, show as -- so an unchanged line stays short.
    private fun statusIsfLine(row: AIV): String {
        val smb = if (row.smbDeliveryRatio == 0.0) "--" else twoDecimals(row.smbDeliveryRatio)
        return "f=${factorOrDash(row.finalIsf)} ac=${factorOrDash(row.acceIsf)} bg=${factorOrDash(row.bgIsf)} pp=${factorOrDash(row.ppIsf)} du=${factorOrDash(row.duraIsf)} smb=$smb"
    }

    // Graph 1 ratio line: delivery ratio, accel weight, Libre slope, BG acceleration, IOB change over 5 minutes.
    private fun statusRatioLine(row: AIV, rows: List<AIV>): String {
        val slope = if (row.fslCalSlope == 0.0) "--" else twoDecimals(row.fslCalSlope)
        val iod = iobChangeOver5Min(row, rows)?.let { twoDecimals(it) } ?: "--"
        return "DR=${twoDecimals(row.smbDeliveryRatio)} AW=${twoDecimals(row.acceIsfWeight)} LS=$slope acce=${twoDecimals(row.bgAcceleration)} IOd5=$iod"
    }

    /**
     * The newest AutoISF row, but only while it is current: at most [STATUS_MAX_AGE_MS] before [at].
     * A master that does not run AutoISF (for example vanilla 3.4.2.6 with SMB) never sends these rows, so a client
     * following it must not keep showing an old row left in its database (2026-10-16).
     */
    internal fun currentStatusRow(rows: List<AIV>, at: Long): AIV? =
        rows.filter { it.timestamp <= at + 60_000L }.maxByOrNull { it.timestamp }?.takeIf { at - it.timestamp <= STATUS_MAX_AGE_MS }

    // onlyWithSteps: with no current AutoISF row, the line is shown only when there are step counts.
    private suspend fun statusStepsLine(at: Long, hypo: Double?, onlyWithSteps: Boolean): String? {
        val steps = persistenceLayer.getLastStepsCountFromTimeToTime(at - 20 * 60_000L, at + 60_000L)
        if (steps == null && onlyWithSteps) return null
        val s5 = steps?.steps5min ?: 0
        val s15 = steps?.steps15min ?: 0
        val s30 = steps?.steps30min ?: 0
        val s60 = steps?.steps60min ?: 0
        val hp = hypo?.let { oneDecimal(it) } ?: "--"
        // 2026-12-20, per explicit request: HP2, not HP. This is the hypo prediction built with the UKF 5 minute change; the
        // HP1 overlay on the glucose graph is the raw-change one the FPU and HP1-override gates read.
        return "S5=$s5 S15=$s15 S30=$s30 S60=$s60 MJ=${latestMjState(at)} HP2=$hp"
    }

    // Nearest AutoISF row about 5 minutes earlier, within 3 minutes. Null when none is close enough.
    private fun iobChangeOver5Min(current: AIV, rows: List<AIV>): Double? {
        val target = current.timestamp - 5 * 60_000L
        val prior = rows.minByOrNull { abs(it.timestamp - target) } ?: return null
        if (abs(prior.timestamp - target) > 3 * 60_000L) return null
        return current.iob - prior.iob
    }

    // Latest MJ care-portal note in the last 24 hours. No note means NOM.
    private suspend fun latestMjState(at: Long): String {
        val notes = persistenceLayer.getTherapyEventDataFromTime(at - T.hours(24).msecs(), TE.Type.NOTE, ascending = false)
        // The same reading of the notes as the MJ column of the AutoISF table
        return notes.filter { it.timestamp <= at }.firstNotNullOfOrNull { mjStateFromNote(it.note ?: "") } ?: "NOM"
    }

    private fun factorOrDash(value: Double): String = if (value == 1.0 || value == 0.0) "--" else twoDecimals(value)

    private fun oneDecimal(value: Double): String {
        val tenths = round(value * 10.0).toInt()
        val sign = if (tenths < 0) "-" else ""
        val absTenths = abs(tenths)
        return "$sign${absTenths / 10}.${absTenths % 10}"
    }

    private fun twoDecimals(value: Double): String {
        val hundredths = round(value * 100.0).toInt()
        val sign = if (hundredths < 0) "-" else ""
        val absHundredths = abs(hundredths)
        val frac = (absHundredths % 100).toString().padStart(2, '0')
        return "$sign${absHundredths / 100}.$frac"
    }

    private fun dominantFor(timestamp: Long, rows: List<AIV>): DominantIsf =
        dominantIsfAt(
            timestamp = timestamp,
            rows = rows,
            timeOf = { it.timestamp },
            acceOf = { it.acceIsf },
            bgOf = { it.bgIsf },
            ppOf = { it.ppIsf },
            duraOf = { it.duraIsf }
        )

    private suspend fun insulinByMinute(calculator: IobCobCalculator, windowStart: Long, windowEnd: Long): List<GraphDataPoint> {
        // Not in Simple graphs, on clients too since 2026-12-03 (per explicit request): nothing in Simple shows it
        if (preferences.get(BooleanNonKey.ApsAutoIsfSimpleGraphs)) return emptyList()
        // Not in Simple mode (2026-12-03, per explicit request), as in v3: it saves battery
        if (!preferences.get(BooleanKey.ApsAutoIsfShowInsulinTotals) || preferences.simpleMode) return emptyList()
        val minuteMs = T.mins(1).msecs()
        val count = ((windowEnd - windowStart) / minuteMs).toInt()
        if (count <= 0) return emptyList()
        val units = DoubleArray(count)
        var index = 0
        var minute = windowStart
        while (index < count) {
            val profile = profileFunction.getProfile(minute)
            if (profile != null) units[index] += calculator.getBasalData(profile, minute).tempBasalAbsolute / 60.0
            minute += minuteMs
            index++
        }
        persistenceLayer.getBolusesFromTimeToTime(windowStart, windowEnd, true)
            .filter { it.isValid && it.timestamp in windowStart until windowEnd }
            .forEach { bolus ->
                val slot = ((bolus.timestamp - windowStart) / minuteMs).toInt()
                if (slot in units.indices) units[slot] += bolus.amount
            }
        if (!activePlugin.activePump.isFakingTempsByExtendedBoluses) {
            persistenceLayer.getExtendedBolusesStartingFromTimeToTime(windowStart - T.hours(12).msecs(), windowEnd, true)
                .filter { it.isValid && it.duration > 0L && !it.isEmulatingTempBasal }
                .forEach { extended ->
                    for (slot in units.indices) {
                        val slotStart = windowStart + minuteMs * slot
                        val slotEnd = slotStart + minuteMs
                        val overlap = minOf(slotEnd, extended.end) - maxOf(slotStart, extended.timestamp)
                        if (overlap > 0L) units[slot] += extended.rate * overlap / T.hours(1).msecs().toDouble()
                    }
                }
        }
        return buildList {
            for (slot in units.indices) {
                if (units[slot] != 0.0) add(GraphDataPoint(windowStart + minuteMs * slot, units[slot]))
            }
        }
    }

    companion object {

        /** How old the newest AutoISF row may be before the text lines above the graph are hidden. */
        const val STATUS_MAX_AGE_MS = 15 * 60_000L

        /**
         * Reads the offset band out of a loop reason, in the user's own units. The colon has to be there: the reason also
         * holds the line `targetBgOffset = min(targetBgOrig + varOffset, 7.0): ...`, which names the same value but would
         * give the 7.0 of the formula to a looser pattern.
         */
        private val TARGET_BG_OFFSET_REGEX = Regex("""targetBgOffset:\s*(-?[0-9.]+)""")
    }
}
