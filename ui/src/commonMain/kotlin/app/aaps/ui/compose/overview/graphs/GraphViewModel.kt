package app.aaps.ui.compose.overview.graphs

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.BCR
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.nsclient.UploaderBatteryEstimate
import app.aaps.core.interfaces.overview.graph.GraphConfig
import app.aaps.core.interfaces.overview.graph.GraphConfigRepository
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.overview.graph.SeriesType
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.ui.compose.overview.OverviewStatsSummary
import app.aaps.ui.compose.stats.calculateAgpStatsData
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile

/** What a long press on the basal-rate icon or the IOB icon shows on the main graph. */
@Immutable
data class GraphDisplay(
    val basalToggleIndex: Int = 0,
    val showSmbLabels: Boolean = true,
    /** False hides the text lines on the main graph and graph 5 (the hypoprediction line stays). Settings > AutoISF, or List 3. */
    val showTextLines: Boolean = true,
    val showStepText: Boolean = true,
    /** Fork: Settings > AutoISF "Basal on the BG graph (as v3)": basal upright on the BG graph instead of on the IOB graph. */
    val basalOnBgGraph: Boolean = false,
    /** Fork (2026-11-19): Settings > AutoISF "No basal on the IOB graph". Only counts while [basalOnBgGraph] is on. */
    val basalOffIobGraph: Boolean = false,
    /** Fork (2026-11-19): Settings > AutoISF "Insulin total columns on the BG graph". Only counts while [basalOnBgGraph] is on. */
    val insulinTotalColumns: Boolean = false,
) {
    /** The IOB graph leaves basal out: only while basal is on the BG graph, so it never vanishes from both. */
    val iobGraphWithoutBasal: Boolean get() = basalOnBgGraph && basalOffIobGraph

    /** The BG graph's columns show insulin totals instead of basal: only while basal is on the BG graph. */
    val bgGraphInsulinColumns: Boolean get() = basalOnBgGraph && insulinTotalColumns

    val showSmbArrows: Boolean get() = basalToggleIndex == 0
    val uniformGreenBg: Boolean get() = basalToggleIndex == 2
}

/** Shortest gap between two graph-sync log lines of one kind. */
private const val GRAPH_SYNC_LOG_GAP_MS = 2_000L

/**
 * ViewModel for Overview graphs (Compose/Vico version).
 *
 * Architecture: Independent Series Updates
 * - Each series (BG readings, bucketed, IOB, COB, etc.) has its own StateFlow
 * - UI collects each flow separately
 * - Only the changed series triggers recomposition
 * - Time range is derived from all series (recalculates as data arrives)
 *
 * Workers emit to cache flows → ViewModel exposes flows → UI collects independently
 */

@Stable
@AssistedInject
class GraphViewModel(
    @Assisted cache: OverviewDataCache,
    @Assisted private val fullWindow: Boolean,
    private val graphConfigRepository: GraphConfigRepository,
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val rh: TextResolver,
    private val persistenceLayer: PersistenceLayer,
    private val config: Config,
    private val activePlugin: ActivePlugin,
    private val profileUtil: ProfileUtil,
    // 2026-11-26, per explicit request: not nullable. Metro has no binding for the nullable type, so `ProcessedDeviceStatusData? = null`
    // always stayed null and a client never showed the loop phone's battery ("Bat%=NN to HHMM").
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
) : ViewModel() {

    @AssistedFactory
    interface Factory {

        /**
         * @param fullWindow span the x-axis over the whole calculated window rather than over the
         *   data in it. The overview wants the data hugged, so the axis does not reserve empty space
         *   around a gap in readings. The history browser wants the whole chosen day, so that a day
         *   whose readings start late still draws as a day, and today draws as a day with the
         *   remaining hours empty.
         */
        fun create(cache: OverviewDataCache, fullWindow: Boolean): GraphViewModel
    }

    // 2026-12-06, per explicit request: in Simple graphs G1 leaves basal out whenever the main graph shows it (Simple draws no
    // insulin columns, so basal is there on any device)
    fun hideG1Basal(display: GraphDisplay, simpleGraphs: Boolean): Boolean =
        display.iobGraphWithoutBasal || (simpleGraphs && display.basalOnBgGraph) ||
            (!simpleGraphs && config.APS && !config.AAPSCLIENT && display.basalOnBgGraph && !display.bgGraphInsulinColumns)

    fun uploaderBatteryLabel(now: Long): String? {
        if (!config.AAPSCLIENT && activePlugin.activePump.selectedActivePump() !is VirtualPump) {
            return UploaderBatteryEstimate.local.label(now, dateUtil)
        }
        return masterUploader()?.batteryEstimate?.label(now, dateUtil)
    }

    fun masterChargingChanges() = masterUploader()?.chargingHistory?.changes.orEmpty()

    private fun masterUploader(): ProcessedDeviceStatusData.Uploader? {
        val status = processedDeviceStatusData
        val uploaders = status.activeUploaders
        val reported = if (config.AAPSCLIENT) status.device?.device?.let { uploaders["openaps://$it"] ?: uploaders[it] } else null
        return reported ?: uploaders.filterKeys { it.startsWith("openaps://") }.values.maxByOrNull { it.clock }
    }

    fun hasNonAutoIsfGraphSource(): Boolean {
        val algorithm = if (config.AAPSCLIENT) processedDeviceStatusData.getAPSResult()?.algorithm
        else activePlugin.activeAPS?.algorithm
        return algorithm != null && algorithm.name != "AUTO_ISF"
    }

    private val _graphDisplay = MutableStateFlow(GraphDisplay())
    suspend fun calculationForBolus(timestamp: Long, amount: Double): BCR? = try {
        val records = persistenceLayer.getBolusCalculatorResultsFromTime(timestamp - CALCULATION_BEFORE_BOLUS_MS, false).filter { it.isValid }
        val stamp = matchingCalculationTimestamp(timestamp, amount, records.map { it.timestamp to it.totalInsulin })
        records.singleOrNull { it.timestamp == stamp }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        aapsLogger.error(LTag.UI, "Could not read graph bolus calculation", error)
        null
    }

    val graphDisplay: StateFlow<GraphDisplay> = _graphDisplay.asStateFlow()

    /** For the press-and-hold pill, which is drawn in composables that have no logger of their own. CORE, not UI: UI is off by default. */
    fun logInspect(message: String) = aapsLogger.debug(LTag.CORE, message)

    /**
     * Second copy of the main glucose graph. Off until the Graph 5 switch is turned on, and in Simple graphs only, never in
     * Detailed or U (2026-12-03, per explicit request). Worked out here, not in GraphsSection: a plain boolean there made
     * Android reject the R8 release build of that very large function (VerifyError, 2026-12-03).
     */
    val showGraph5: StateFlow<Boolean> = combine(
        preferences.observe(BooleanKey.ApsAutoIsfShowGraph5),
        preferences.observe(BooleanNonKey.ApsAutoIsfSimpleGraphs)
    ) { on, simple -> on && simple }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * The 24 hour navigator strip under the IOB graph. Worked out here and not in GraphsSection for the same reason as
     * showGraph5 above: a plain boolean in that very large function made Android reject the R8 release build.
     */
    val showNav24h: StateFlow<Boolean> = preferences.observe(BooleanKey.ApsAutoIsfShowNav24h)
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Graph 5 without the insulin activity and carb lines (2026-11-16). */
    val graph5BglOnly: StateFlow<Boolean> = preferences.observe(BooleanKey.ApsAutoIsfGraph5BglOnly)

    /** Max IOB setting. The profile basal line on Graph 5 uses 0 to 30% of it as its scale. */
    val smbMaxIob: Double get() = preferences.get(DoubleKey.ApsSmbMaxIob)

    /** End of the window being browsed. Null while the overview follows now. */
    var aivHistoryEndTime: Long? = null

    private val _statsSummary = MutableStateFlow<OverviewStatsSummary?>(null)
    val statsSummary: StateFlow<OverviewStatsSummary?> = _statsSummary.asStateFlow()
    private var statsSummaryJob: Job? = null

    /** Read only when opened or when its period changes; no background statistics timer. */
    fun openStatsSummary(days: Int = 7) {
        val period = days.takeIf { it in listOf(7, 30) } ?: 7
        val end = (_statsSummary.value?.endTime ?: aivHistoryEndTime ?: dateUtil.now()).coerceAtMost(dateUtil.now())
        val start = end - period * 24 * 60 * 60_000L
        statsSummaryJob?.cancel()
        _statsSummary.value = OverviewStatsSummary(endTime = end, days = period)
        statsSummaryJob = viewModelScope.launch {
            try {
                val result = withContext(aapsIoDispatcher) {
                    val rows = persistenceLayer.getBgReadingsDataFromTimeToTime(start, end, true)
                    calculateAgpStatsData(
                        rows.filter { it.timestamp in start..end && it.value.isFinite() },
                        profileUtil.convertToMgdlDetect(preferences.get(UnitDoubleKey.OverviewLowMark)),
                        profileUtil.convertToMgdlDetect(preferences.get(UnitDoubleKey.OverviewHighMark))
                    )
                }
                _statsSummary.value = OverviewStatsSummary(endTime = end, days = period, data = result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                aapsLogger.error(LTag.UI, "Could not load overview glucose statistics", error)
                _statsSummary.value = OverviewStatsSummary(endTime = end, days = period, failed = true)
            }
        }
    }

    fun closeStatsSummary() {
        statsSummaryJob?.cancel()
        _statsSummary.value = null
    }

    fun showStepText(display: GraphDisplay): Boolean =
        !config.APS || config.AAPSCLIENT || activePlugin.activePump.selectedActivePump() !is VirtualPump || display.showStepText

    /**
     * Desktop only: true after a long press while the automatic clean graph was shown. The graph then shows the
     * normal display again. The graphs clear it when the zoom changes.
     */
    private val _cleanGraphOverride = MutableStateFlow(false)
    val cleanGraphOverride: StateFlow<Boolean> = _cleanGraphOverride.asStateFlow()

    /** Set by the graphs: true on desktop while the automatic clean graph is shown. */
    var cleanGraphCanBeOverridden = false

    fun clearCleanGraphOverride() {
        _cleanGraphOverride.value = false
    }

    /** A long press during the automatic clean graph only ends the clean graph. Returns true when it did that. */
    private fun overrideCleanGraph(): Boolean {
        if (!cleanGraphCanBeOverridden || _cleanGraphOverride.value) return false
        _cleanGraphOverride.value = true
        return true
    }

    /** Basal-rate icon: arrows on, arrows off, then plain green dots. */
    fun onBasalIconLongPress() {
        if (overrideCleanGraph()) {
            _graphDisplay.update { it.copy(basalToggleIndex = 0) }
            return
        }
        _graphDisplay.update { it.copy(basalToggleIndex = (it.basalToggleIndex + 1) % 3) }
    }

    /** IOB icon: show or hide the SMB numbers, and go back to coloured dots with arrows. */
    fun onIobIconLongPress() {
        if (overrideCleanGraph()) {
            _graphDisplay.update { it.copy(showSmbLabels = true, basalToggleIndex = 0) }
            return
        }
        _graphDisplay.update { it.copy(showSmbLabels = !it.showSmbLabels, basalToggleIndex = 0) }
    }

    // Chart config - updates when high/low mark preferences change
    private val _chartConfigFlow = MutableStateFlow(
        ChartConfig(
            highMark = preferences.get(UnitDoubleKey.OverviewHighMark),
            lowMark = preferences.get(UnitDoubleKey.OverviewLowMark)
        )
    )
    val chartConfigFlow: StateFlow<ChartConfig> = _chartConfigFlow.asStateFlow()

    init {
        // Update chart config when high/low mark preferences change
        // drop(1) skips the initial emission (already set in field initializer)
        preferences.observe(UnitDoubleKey.OverviewHighMark)
            .drop(1)
            .onEach { highMark -> _chartConfigFlow.update { it.copy(highMark = highMark) } }
            .launchIn(viewModelScope)
        preferences.observe(UnitDoubleKey.OverviewLowMark)
            .drop(1)
            .onEach { lowMark -> _chartConfigFlow.update { it.copy(lowMark = lowMark) } }
            .launchIn(viewModelScope)
        preferences.observe(BooleanNonKey.ApsAutoIsfCleanGraphRequested)
            .onEach { requested ->
                if (!requested) return@onEach
                _graphDisplay.update { it.copy(showSmbLabels = false, basalToggleIndex = 2) }
                preferences.put(BooleanNonKey.ApsAutoIsfCleanGraphRequested, false)
            }
            .launchIn(viewModelScope)
        // List 3 "Graph back to normal" (TT 5.246): undoes the clean-graph combo above.
        preferences.observe(BooleanNonKey.ApsAutoIsfGraphResetRequested)
            .onEach { requested ->
                if (!requested) return@onEach
                _graphDisplay.update { it.copy(showSmbLabels = true, basalToggleIndex = 0) }
                preferences.put(BooleanNonKey.ApsAutoIsfGraphResetRequested, false)
            }
            .launchIn(viewModelScope)
        // 2026-10-10: the graph text lines follow Settings > AutoISF "Show the text lines" (List 3 turns it off).
        preferences.observe(BooleanKey.ApsAutoIsfShowGraphText)
            .onEach { show -> _graphDisplay.update { it.copy(showTextLines = show) } }
            .launchIn(viewModelScope)
        preferences.observe(BooleanKey.VirtualShowStepText)
            .onEach { show -> _graphDisplay.update { it.copy(showStepText = show) } }
            .launchIn(viewModelScope)
        preferences.observe(BooleanKey.OverviewBasalOnBgGraph)
            .onEach { onBg -> _graphDisplay.update { it.copy(basalOnBgGraph = onBg) } }
            .launchIn(viewModelScope)
        preferences.observe(BooleanKey.OverviewBasalOffIobGraph)
            .onEach { off -> _graphDisplay.update { it.copy(basalOffIobGraph = off) } }
            .launchIn(viewModelScope)
        preferences.observe(BooleanKey.OverviewInsulinTotalColumns)
            .onEach { visible -> _graphDisplay.update { it.copy(insulinTotalColumns = visible) } }
            .launchIn(viewModelScope)
    }

    // Graph configuration (which series on which graph)
    val graphConfigFlow: StateFlow<GraphConfig> = graphConfigRepository.graphConfigFlow

    fun updateGraphConfig(config: GraphConfig) = graphConfigRepository.update(config)

    /** The Simple graph heights, see [SimpleGraphHeights] (2026-12-03, per explicit request). */
    internal val simpleHeights: StateFlow<SimpleGraphHeights> = preferences.observe(StringNonKey.ComposeSimpleGraphHeights)
        .map { SimpleGraphHeights.fromJson(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SimpleGraphHeights.fromJson(preferences.get(StringNonKey.ComposeSimpleGraphHeights)))

    /** The heights per screen mode, see [GraphHeightsByMode] (2026-12-04, per explicit request). */
    internal val heightsByMode: StateFlow<GraphHeightsByMode> = preferences.observe(StringNonKey.ComposeGraphHeightsByMode)
        .map { GraphHeightsByMode.fromJson(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, GraphHeightsByMode.fromJson(preferences.get(StringNonKey.ComposeGraphHeightsByMode)))

    /** The screen mode the graphs are drawn in now, see [graphHeightMode]. GraphsSection sets it. */
    internal var heightMode: String = DEFAULT_GRAPH_HEIGHT_MODE

    /** True in U graphs (Simple wins when both are set). */
    private fun upstreamGraphsOn(): Boolean =
        preferences.get(BooleanNonKey.ApsAutoIsfUpstreamGraphs) && !preferences.get(BooleanNonKey.ApsAutoIsfSimpleGraphs)

    /** True while [target] is drawn at its Simple height: in Simple graphs, and for the main graph and G1 also in U mode. */
    private fun usesSimpleHeight(target: GraphHeightTarget): Boolean =
        preferences.get(BooleanNonKey.ApsAutoIsfSimpleGraphs) ||
            (upstreamGraphsOn() && (target == GraphHeightTarget.Main || target == GraphHeightTarget.Iob))

    /** The height the pencil shows for [target]: the Simple, U or Detailed one, whichever is drawn now. */
    internal fun editorHeight(target: GraphHeightTarget, iosOrDesktop: Boolean): Int {
        val config = graphConfigFlow.value
        if (upstreamGraphsOn()) heightsByMode.value.upstream(heightMode, target)?.let { return it }
        if (usesSimpleHeight(target)) {
            return heightsByMode.value.simple(heightMode, target) ?: simpleHeights.value.height(target, iosOrDesktop, config)
        }
        heightsByMode.value.detailed(heightMode, target)?.let { return it }
        return when (target) {
            GraphHeightTarget.Main         -> config.bgHeight
            GraphHeightTarget.Iob          -> config.iobHeight
            GraphHeightTarget.Graph5       -> config.graph5Height
            is GraphHeightTarget.Secondary -> config.secondaryGraphs.getOrNull(target.index)?.height ?: GraphConfig.DEFAULT_GRAPH_HEIGHT_DP
        }
    }

    /**
     * A height set with the pencil: saved as the Simple, U or Detailed height, whichever graph type is drawn now, for the screen
     * mode the graphs are in now only (2026-12-04, per explicit request; U got its own heights on 2026-12-05).
     */
    internal fun editHeight(target: GraphHeightTarget, height: Int) {
        val set = when {
            preferences.get(BooleanNonKey.ApsAutoIsfSimpleGraphs) -> GraphHeightSet.Simple
            upstreamGraphsOn()                                    -> GraphHeightSet.Upstream
            else                                                  -> GraphHeightSet.Detailed
        }
        val updated = heightsByMode.value.with(heightMode, set, target, height)
        preferences.put(StringNonKey.ComposeGraphHeightsByMode, updated.toJson())
    }

    // Individual series flows - each can trigger independent recomposition
    val bgReadingsFlow: StateFlow<List<BgDataPoint>> = cache.bgReadingsFlow
    val bucketedDataFlow: StateFlow<List<BgDataPoint>> = cache.bucketedDataFlow
    val predictionsFlow: StateFlow<List<BgDataPoint>> = cache.predictionsFlow

    // Secondary graph flows
    val iobGraphFlow = cache.iobGraphFlow
    val absIobGraphFlow = cache.absIobGraphFlow
    val cobGraphFlow = cache.cobGraphFlow
    val activityGraphFlow = cache.activityGraphFlow
    val bgiGraphFlow = cache.bgiGraphFlow
    val deviationsGraphFlow = cache.deviationsGraphFlow
    val ratioGraphFlow = cache.ratioGraphFlow
    val devSlopeGraphFlow = cache.devSlopeGraphFlow
    val varSensGraphFlow = cache.varSensGraphFlow
    val autoIsfGraphFlow = cache.autoIsfGraphFlow
    val heartRateGraphFlow = cache.heartRateGraphFlow
    val stepsGraphFlow = cache.stepsGraphFlow
    val bgParabolaGraphFlow = cache.bgParabolaGraphFlow
    val treatmentGraphFlow = cache.treatmentGraphFlow
    val epsGraphFlow = cache.epsGraphFlow
    val basalGraphFlow = cache.basalGraphFlow
    val targetLineFlow = cache.targetLineFlow
    val runningModeGraphFlow = cache.runningModeGraphFlow

    // NSClient status (pump/openAPS/uploader from Nightscout)
    val nsClientStatusFlow = cache.nsClientStatusFlow

    // =========================================================================
    // BG Info Section (Overview info display)
    // =========================================================================

    // Ticker flow for periodic updates (every 30 seconds) — used for timeAgo text and now line
    private val ticker30s = flow {
        while (true) {
            emit(dateUtil.now())
            delay(30_000L)
        }
    }

    /** Current time updated every 30s — use as key for now line position */
    val nowTimestamp: StateFlow<Long> = ticker30s.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = dateUtil.now()
    )

    // Ticker for the age of the BG value, which is shown in seconds (2026-11-15, from blaqone's AAPS-autoISF)
    private val ticker1s = flow {
        while (true) {
            emit(dateUtil.now())
            delay(1_000L)
        }
    }

    // BG info UI state - combines bgInfo with the age of the value, updated every second
    val bgInfoState: StateFlow<BgInfoUiState> = combine(
        cache.bgInfoFlow,
        ticker1s
    ) { bgInfo, now ->
        BgInfoUiState(
            bgInfo = bgInfo,
            timeAgoText = bgAgeText(bgInfo?.timestamp, now)
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = BgInfoUiState(bgInfo = null, timeAgoText = "")
    )

    // Derived time range from actual data (recalculates as series arrive).
    // Predictions extend the axis into the future so those points fit.
    // Otherwise the live graph ends at the current time. toTime is the current time
    // rounded up to the next hour, and that left an empty stretch past now.
    val derivedTimeRange: StateFlow<Pair<Long, Long>?> = combine(
        cache.bgReadingsFlow,
        cache.bucketedDataFlow,
        cache.predictionsFlow,
        cache.timeRangeFlow,
        graphConfigFlow
    ) { bgReadings, bucketedData, predictions, cacheTimeRange, graphConfig ->
        val showPredictions = SeriesType.PREDICTIONS in graphConfig.bgOverlays
        val effectivePredictions = if (showPredictions) predictions else emptyList()
        // Kept apart, because only one of the two may set the left edge. Predictions are future
        // points; a set holding nothing else has its minimum at roughly now.
        val historyTimestamps = (bgReadings + bucketedData).map { it.timestamp }
        val allTimestamps = historyTimestamps + effectivePredictions.map { it.timestamp }

        // fullWindow takes the same branch as "no data at all": the axis is the calculated window,
        // not the extent of what happens to be in it. Without this a day whose readings start in the
        // evening gets an axis only as wide as those readings, and zooming out to the whole day then
        // leaves the readings squashed into a corner instead of filling the day.
        val now = dateUtil.now()
        val range = if (allTimestamps.isEmpty() || fullWindow) {
            cacheTimeRange?.let {
                val upper = when {
                    showPredictions -> it.endTime
                    fullWindow -> it.toTime
                    else -> now
                }
                Pair(it.fromTime, upper)
            } ?: run {
                // Clean DB: no data and no cached range (worker never ran) — fall back to the
                // default window so the axis frame still renders instead of staying blank.
                Pair(now - Constants.GRAPH_TIME_RANGE_HOURS * 3600_000L, now)
            }
        } else {
            // History only, never predictions - issue #5111. Predictions are future points, so when
            // the glucose and bucketed flows are empty and a loop run has published some, the
            // minimum of everything sits at roughly now: the axis became [now, now + horizon], the
            // current time was pinned to the left edge with no past behind it, the prediction was
            // the only thing drawn, and it could not be scrolled back because that was the whole
            // range. It came right on the next reading, which refilled the glucose flow and pulled
            // the edge back. Reported as "offline for a while, then it starts loading data".
            //
            // With no history at all, the calculated window is the honest left edge: it is the same
            // 24 hours the branch above uses, so an empty graph keeps the axis it had.
            // Never more than GRAPH_TIME_RANGE_HOURS back (2026-11-19, per explicit request): after 10.6 h in the background
            // the readings still held the old day, so the axis came back about 34 hours wide until the calculation caught up.
            // (History Browse takes the fullWindow branch above and keeps its day.)
            val oldestShown = now - Constants.GRAPH_TIME_RANGE_HOURS * 3600_000L
            val minTime = (historyTimestamps.minOrNull()?.coerceAtLeast(oldestShown))
                ?: cacheTimeRange?.fromTime
                ?: oldestShown
            val maxTime = allTimestamps.maxOrNull() ?: return@combine null
            // Predictions may sit past now. With them off, stop at now instead of the next hour.
            val effectiveMax = if (showPredictions) {
                val cacheUpper = cacheTimeRange?.endTime
                if (cacheUpper != null) maxOf(maxTime, cacheUpper) else maxTime
            } else {
                maxOf(maxTime, now)
            }
            Pair(minTime, effectiveMax)
        }
        // The right edge every series is measured against. A series that stops before this is drawn
        // short of the axis, which is what a basal line ending before "now" looks like. `by` names
        // which input won: `data` is a point past the cached range, `now` is the current time,
        // and `range` is the cached window.
        aapsLogger.debug(LTag.UI) {
            val cacheUpper = cacheTimeRange?.let { if (showPredictions) it.endTime else it.toTime }
            val dataMax = allTimestamps.maxOrNull()
            val by = when {
                !fullWindow && showPredictions && cacheUpper != null && dataMax != null && dataMax > cacheUpper -> "data"
                !fullWindow && !showPredictions -> "now"
                else -> "range"
            }
            "Graph axis: to=${dateUtil.dateAndTimeAndSecondsString(range.second)} " +
                "by=$by " +
                "data=${dataMax?.let { dateUtil.dateAndTimeAndSecondsString(it) } ?: "none"} " +
                "range=${cacheUpper?.let { dateUtil.dateAndTimeAndSecondsString(it) } ?: "none"} " +
                "now=${dateUtil.dateAndTimeAndSecondsString(dateUtil.now())} " +
                "predictions=${if (showPredictions) "on" else "off"}"
        }
        range
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    init {
        aapsLogger.debug(LTag.UI, "GraphViewModel initialized - exposing independent series flows")
    }

    @Volatile var lastInteractionMs: Long = 0L
        private set

    fun onGraphInteraction() {
        preferences.put(BooleanNonKey.ObjectivesScaleUsed, true)
        lastInteractionMs = dateUtil.now()
    }

    private val lastGraphSyncLogMs = mutableMapOf<String, Long>()

    /**
     * One line about how the graphs were kept in step, into the app log (2026-10-20). These lines went to the
     * developer console only, so an exported log never showed why the lower graphs lost their place. At most one line
     * of each [kind] every 2 seconds: a drag repeats the same decision many times a second.
     */
    /**
     * One line per two-finger gesture on the graphs, never throttled (2026-11-19, per explicit request): iPhone 06:47:20 and
     * 06:47:23 two-finger presses changed no zoom and left no trace, because the sync lines only appear when a zoom changes.
     */
    fun graphGestureLog(message: String) {
        aapsLogger.debug(LTag.CORE, "GraphGesture: $message")
    }

    fun graphSyncLog(kind: String, message: String) {
        // Only called from the graphs' own effects, on the main thread, so the map needs no lock
        val now = dateUtil.now()
        if (now - (lastGraphSyncLogMs[kind] ?: 0L) < GRAPH_SYNC_LOG_GAP_MS) return
        lastGraphSyncLogMs[kind] = now
        // CORE, not UI (2026-11-17, per explicit request): UI is off by default, so the iPhone logs showed none of these while
        // the graph jittered on opening and pinches failed. Still one line per kind every 2 seconds.
        aapsLogger.debug(LTag.CORE, "GraphSync $kind: $message")
    }

    override fun onCleared() {
        super.onCleared()
        aapsLogger.debug(LTag.UI, "GraphViewModel cleared")
    }

    /**
     * Age of the BG value: in seconds up to 10 minutes (a 1 minute CGM sends a new value every minute, so whole
     * minutes say too little), above it in minutes as before.
     */
    private fun bgAgeText(timestamp: Long?, now: Long): String {
        if (timestamp == null) return ""
        val ageMs = (now - timestamp).coerceAtLeast(0L)
        return if (ageMs < 10 * 60 * 1000L) rh.gs(InterfacesStrings.secago, (ageMs / 1000L).toInt())
        else dateUtil.minAgo(rh, timestamp)
    }
}
