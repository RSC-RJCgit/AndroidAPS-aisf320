package app.aaps.ui.compose.overview.graphs

import app.aaps.core.data.ui.MarkerTier
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import app.aaps.core.data.configuration.Constants
import app.aaps.core.graph.vico.AdaptiveStep
import app.aaps.core.graph.vico.Square
import app.aaps.core.interfaces.overview.graph.BasalGraphData
import app.aaps.core.interfaces.overview.graph.IobGraphData
import app.aaps.core.interfaces.overview.graph.BolusType
import app.aaps.core.interfaces.overview.graph.DominantIsf
import app.aaps.core.interfaces.overview.graph.TherapyEventType
import app.aaps.core.interfaces.overview.graph.DeviationType
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.interfaces.overview.graph.SeriesType
import app.aaps.core.interfaces.overview.graph.TreatmentGraphData
import app.aaps.ui.UiStrings
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.LocalDecimalFormatter
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.interfaces.utils.DecimalFormatter
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.VicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.VicoZoomState
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.Position
import com.patrykandpatrick.vico.compose.common.component.LineComponent
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import com.patrykandpatrick.vico.compose.common.component.TextComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.data.ExtraStore
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.delay

/**
 * CartesianChartModelProducer.update() skips notifying receivers (and thus skips recomputing axis
 * ranges) when a transaction's partials AND extraStore are both unchanged from the last one. Since
 * scrolling/zooming re-submits identical series data (only the axis ranges changed), stashing
 * the axis setup here forces the extraStore to differ, so Vico actually reprocesses the
 * transaction instead of silently dropping it.
 */
private val AXIS_SCALE_KEY = ExtraStore.Key<AxisScale>()

/** Updated while drawing so taps use the current plot bounds, scroll and zoom. */
private class StepsTapTarget : Decoration {
    private var bounds: Rect? = null
    private var originX = 0f
    private var minX = 0.0
    private var minutesPerPixel = 0.0

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            bounds = layerBounds
            originX = layerBounds.left + layerDimensions.startPadding - scroll
            minX = ranges.minX
            minutesPerPixel = if (layerDimensions.xSpacing > 0f) ranges.xStep / layerDimensions.xSpacing else 0.0
        }
    }

    fun timestampAt(position: Offset, minTimestamp: Long): Long? {
        val plot = bounds ?: return null
        if (position !in plot || minutesPerPixel <= 0.0) return null
        return minTimestamp + ((minX + (position.x - originX) * minutesPerPixel) * 60_000.0).toLong()
    }
}

/** The largest manual bolus and carbs entry of the loaded range: the markers are sized against them, see [TieredPointProvider]. */
private val MAX_MANUAL_BOLUS_KEY = ExtraStore.Key<Double>()
private val MAX_CARBS_KEY = ExtraStore.Key<Double>()

/** The axis setup that a scroll or zoom can change. Equal values mean the axes did not change. */
private data class AxisScale(
    val primary: CartesianLayerRangeProvider,
    val secondary: CartesianLayerRangeProvider,
    val basal: CartesianLayerRangeProvider,
    val startAxisItemPlacer: VerticalAxis.ItemPlacer
)

/**
 * Secondary graphs are much shorter than the BG graph, so Vico's ItemPlacer thins out a denser
 * tick request to avoid label overlap — and it does so by doubling the step rather than picking a
 * still-nice one, dropping the top boundary in the process (a max of 50 renders as 0/20/40 instead
 * of 0/25/50). Requesting fewer ticks up front avoids that thinning.
 *
 * IOB only occupies the bottom half of its graph (basal reserves the top half — see
 * `iobBasalScale`), so it has roughly half the vertical pixels per tick that a full-height graph
 * does, and needs the more conservative count.
 */
internal const val IOB_GRAPH_TICK_COUNT = 3


/**
 * Lowest top of the steps graph's axis in steps (2026-11-20, per explicit request; was the highest top, 2026-11-19): the axis
 * reaches the highest step count of the last 6 hours (the loaded 24 hours until 2026-11-21), but never less than this, so a walk (S60 495-585 on 20 Nov) is not
 * cut off at 200.
 */
internal const val STEPS_AXIS_MIN_TOP = 200.0

/** Tick count for series that use the graph's full height (COB, BGI/DEV/ACTIVITY/STEPS, VAR_SENS/HEART_RATE, DEV_SLOPE). */
internal const val SECONDARY_GRAPH_TICK_COUNT = 5

/**
 * Tick count for SENSITIVITY's pivot scale specifically — lower than [SECONDARY_GRAPH_TICK_COUNT]
 * so Vico's step thinning never has anything to thin (3 ticks always fit, at any graph height),
 * guaranteeing the 100% pivot itself is always one of the displayed labels. Vico's step-based
 * ItemPlacer only controls tick spacing, not count — when a denser request doesn't fit the
 * available height it multiplies the step by an integer to compensate, which can drop the pivot
 * (it isn't always one of the surviving ticks) and jumps unpredictably between tick counts as the
 * graph is resized. There's no API for "always keep this value" short of a custom ItemPlacer
 * overriding tick selection, which was tried and reverted for being too dense on some screens —
 * this lower request sidesteps the whole mechanism instead.
 */
internal const val SENS_PIVOT_TICK_COUNT = 3

/**
 * Wraps a step-based [VerticalAxis.ItemPlacer], filtering out labels/gridlines outside
 * [visibleMin]..[visibleMax]. Two independent uses:
 * - IOB/basal combo graph: the axis extends past the actual IOB data range to reserve headroom
 *   for the basal overlay (see the `iobBasalScale` computation), so labels should stop at the real
 *   data boundary ([visibleMax]) instead of continuing into the reserved band above it.
 * - Dual-axis combos where primary is zero-floor-style: its axis is pushed below its own real
 *   floor purely to align its zero with the secondary/pivot series (see `dualAxisRanges`), so
 *   labels should stop at primary's own real floor ([visibleMin]) instead of showing a fake
 *   negative tick for a series that never actually goes negative.
 * Delegates everything else (margins, measurement, overlap-based thinning) to [delegate].
 */
internal class ClampedVerticalAxisItemPlacer(
    private val delegate: VerticalAxis.ItemPlacer,
    private val visibleMin: () -> Double = { Double.NEGATIVE_INFINITY },
    private val visibleMax: () -> Double = { Double.POSITIVE_INFINITY }
) : VerticalAxis.ItemPlacer by delegate {

    override fun getLabelValues(
        context: CartesianDrawingContext,
        axisHeight: Float,
        maxLabelHeight: Float,
        position: Axis.Position.Vertical
    ): List<Double> = delegate.getLabelValues(context, axisHeight, maxLabelHeight, position).filter { it in visibleMin()..visibleMax() }

    override fun getLineValues(
        context: CartesianDrawingContext,
        axisHeight: Float,
        maxLabelHeight: Float,
        position: Axis.Position.Vertical
    ): List<Double>? = delegate.getLineValues(context, axisHeight, maxLabelHeight, position)?.filter { it in visibleMin()..visibleMax() }
}

/**
 * General-purpose secondary graph composable.
 *
 * Renders any combination of series types on a single chart.
 * Each series type has its own color and rendering style:
 * - IOB: Blue line with area fill + bolus markers (SMBs, normal boluses, extended boluses)
 * - COB: Orange adaptive-step line with area fill + carbs markers + failover dots
 * - Simple line series (AbsIOB, BGI, Sensitivity, VarSens, DevSlope): Colored line with gradient fill
 * - Deviations: Per-type colored step lines with gradient fill (POSITIVE/NEGATIVE/EQUAL/UAM/CSF)
 * - Steps: S5, S15, S30 and S60 as four lines, each in its own colour
 * - Heart rate: Thin curved line, one per stretch of readings, so it has a break where the watch sent nothing
 */
@OptIn(FlowPreview::class)
@Composable
fun SecondaryGraphCompose(
    viewModel: GraphViewModel,
    seriesTypes: List<SeriesType>,
    scrollState: VicoScrollState,
    zoomState: VicoZoomState,
    derivedTimeRange: Pair<Long, Long>?,
    nowTimestamp: Long,
    scaleLookbackHours: Int,
    scaleTimeRange: Pair<Long, Long>? = null,
    activityOverlay: Boolean = false,
    cobOverlay: Boolean = false,
    fitIobCob: Boolean = true,
    hideBasal: Boolean = false,
    showSmbDoseLabels: Boolean = false,
    secondaryMarks: SecondaryMarks = SecondaryMarks.NONE,
    /** The visible window as times (ms), from the drawn model's own start (2026-11-19) */
    onVisibleRangeChanged: ((Pair<Long, Long>?) -> Unit)? = null,
    /** While holding the BG graph, a line at the inspected time. Null turns it off. */
    inspect: GraphInspectState? = null,
    /** Filled with this graph's layout on each draw, for the time-based scroll and zoom sync (see ChartGeometry). */
    geometryHolder: ChartGeometryHolder? = null,
    /** A label drawn at the plot's bottom left, just above the time labels (the G1 label). Null draws none. */
    cornerLabel: String? = null,
    /**
     * Simple graphs (2026-11-21, per explicit request): the curves only, without the time row, the steps legend, the SMB and
     * bolus marks, the hourly IOB and basal values and the insulin totals row.
     */
    simpleGraph: Boolean = false,
    modifier: Modifier = Modifier,
    masterZone: TimeZone? = null,
    basalSnapshot: BasalGraphData? = null,
    onRenderReady: (Boolean) -> Unit = {}
) {
    val dateUtil = LocalDateUtil.current
    if (seriesTypes.isEmpty()) return

    // Ensure DEV_SLOPE is always primary — it needs primary to render both dsMax and dsMin lines
    val orderedTypes = remember(seriesTypes) {
        val mustBePrimary = setOf(SeriesType.DEV_SLOPE, SeriesType.DEVIATIONS)
        if (seriesTypes.size >= 2 && seriesTypes[0] !in mustBePrimary && seriesTypes[1] in mustBePrimary)
            listOf(seriesTypes[1], seriesTypes[0])
        else
            seriesTypes
    }

    val hasRealTimeRange = derivedTimeRange != null
    val (minTimestamp, maxTimestamp) = derivedTimeRange ?: run {
        val now = dateUtil.now()
        val dayAgo = now - Constants.GRAPH_TIME_RANGE_HOURS * 60 * 60 * 1000L
        dayAgo to now
    }

    val modelProducer = remember { CartesianChartModelProducer() }
    val minX = 0.0
    val maxX = remember(minTimestamp, maxTimestamp) {
        timestampToX(maxTimestamp, minTimestamp)
    }
    // Only a key of the cached series below. Null until the real range is known: those series are empty then, and
    // a real range in the same minutes as the stand-in one kept them empty until the data changed (#5418).
    val stableTimeRange = remember(hasRealTimeRange, minTimestamp / 60000, maxTimestamp / 60000) {
        if (hasRealTimeRange) minTimestamp to maxTimestamp else null
    }

    // =========================================================================
    // Collect data flows — only for selected series types
    // =========================================================================

    // Primary series = left axis. Up to two more lines can share that axis when they use the
    // same units, or the second line can take the right axis.
    val primaryType = orderedTypes[0]
    val secondaryType = orderedTypes.getOrNull(1)
    val thirdType = orderedTypes.getOrNull(2)
    val shareAxis = orderedTypes.size >= 2 && (
        orderedTypes.all { it in AUTO_ISF_SERIES_TYPES } ||
            orderedTypes.all { it == SeriesType.BGI || it == SeriesType.DEVIATIONS }
        )
    val isDualAxis = secondaryType != null && !shareAxis
    val primaryTypes = when {
        shareAxis -> orderedTypes
        thirdType != null && thirdType in AUTO_ISF_SERIES_TYPES && primaryType in AUTO_ISF_SERIES_TYPES ->
            listOf(primaryType, thirdType)
        thirdType != null &&
            (thirdType == SeriesType.BGI || thirdType == SeriesType.DEVIATIONS) &&
            (primaryType == SeriesType.BGI || primaryType == SeriesType.DEVIATIONS) ->
            listOf(primaryType, thirdType)
        else -> listOf(primaryType) + listOfNotNull(thirdType)
    }

    val hasIob = primaryType == SeriesType.IOB
    val hasCob = primaryType == SeriesType.COB
    val fitWindow = fitIobCob && orderedTypes.size == 1 && (hasIob || hasCob)

    // Collect flows for primary series (includes share flow for DEV and BGI if together on the same graph with shareAxis true)
    val iobData = if (hasIob) viewModel.iobGraphFlow.collectAsStateWithLifecycle().value else null
    val cobData = if (hasCob) viewModel.cobGraphFlow.collectAsStateWithLifecycle().value else null
    val cobOverlayData = if (cobOverlay && hasIob && !hasCob) viewModel.cobGraphFlow.collectAsStateWithLifecycle().value else null
    val treatmentData = if (hasIob || hasCob || showSmbDoseLabels || secondaryMarks != SecondaryMarks.NONE) viewModel.treatmentGraphFlow.collectAsStateWithLifecycle().value else null
    val absIobData = if (primaryType == SeriesType.ABS_IOB) viewModel.absIobGraphFlow.collectAsStateWithLifecycle().value else null
    val bgiData = if (SeriesType.BGI in primaryTypes) viewModel.bgiGraphFlow.collectAsStateWithLifecycle().value else null
    val deviationsData = if (SeriesType.DEVIATIONS in primaryTypes) viewModel.deviationsGraphFlow.collectAsStateWithLifecycle().value else null
    val ratioData = if (primaryType == SeriesType.SENSITIVITY) viewModel.ratioGraphFlow.collectAsStateWithLifecycle().value else null
    val varSensData = if (primaryType == SeriesType.VAR_SENSITIVITY) viewModel.varSensGraphFlow.collectAsStateWithLifecycle().value else null
    val needsAutoIsf = orderedTypes.any { it in AUTO_ISF_SERIES_TYPES || it == SeriesType.IOB_TH }
    val autoIsfData = if (needsAutoIsf) viewModel.autoIsfGraphFlow.collectAsStateWithLifecycle().value else null
    val devSlopeData = if (primaryType == SeriesType.DEV_SLOPE) viewModel.devSlopeGraphFlow.collectAsStateWithLifecycle().value else null
    val hrData = if (primaryType == SeriesType.HEART_RATE) viewModel.heartRateGraphFlow.collectAsStateWithLifecycle().value else null
    val stepsData = if (SeriesType.STEPS in orderedTypes) viewModel.stepsGraphFlow.collectAsStateWithLifecycle().value else null
    // Activity data: either as primary series OR as overlay (on IOB graph)
    val needsActivity = primaryType == SeriesType.ACTIVITY || (activityOverlay && hasIob)
    val activityData = if (needsActivity) viewModel.activityGraphFlow.collectAsStateWithLifecycle().value else null
    // Basal overlay only when IOB is primary and single-axis (no room for basal with dual-axis)
    // Fork: kept here also when Settings > AutoISF "Basal on the BG graph (as v3)" draws it on the BG graph (2026-11-09, per
    // explicit request; before, it moved from here to the BG graph).
    // 2026-11-19, per explicit request: Settings > AutoISF "No basal on the IOB graph" (only with basal on the BG graph) leaves it
    // out here. With no basal layer the IOB graph's own no-basal scale gives IOB and COB the whole height.
    val iobGraphWithoutBasal = viewModel.graphDisplay.collectAsStateWithLifecycle().value.iobGraphWithoutBasal
    val basalData = if (hasIob && !isDualAxis && !hideBasal && !iobGraphWithoutBasal) basalSnapshot ?: viewModel.basalGraphFlow.collectAsStateWithLifecycle().value else null

    // Collect flow for secondary (right axis) series - (emptyList() if DEV and BGI together)
    val secondaryLineData = if (!isDualAxis) emptyList() else when (secondaryType) {
        SeriesType.IOB             -> viewModel.iobGraphFlow.collectAsStateWithLifecycle().value.let {
            it.iob.map { p -> GraphDataPoint(p.timestamp, p.value) }
        }

        SeriesType.ABS_IOB         -> viewModel.absIobGraphFlow.collectAsStateWithLifecycle().value.absIob
        SeriesType.COB             -> viewModel.cobGraphFlow.collectAsStateWithLifecycle().value.cob
        SeriesType.BGI             -> viewModel.bgiGraphFlow.collectAsStateWithLifecycle().value.bgi
        SeriesType.DEVIATIONS      -> viewModel.deviationsGraphFlow.collectAsStateWithLifecycle().value.deviations.map {
            GraphDataPoint(it.timestamp, it.value)
        }

        SeriesType.SENSITIVITY     -> viewModel.ratioGraphFlow.collectAsStateWithLifecycle().value.ratio.map {
            // Stored as 100*(ratio-1), display shifted by +100 to show as percentage (90%, 110%) —
            // must match the same shift applied when SENSITIVITY is primary (see processedSimpleSeries).
            GraphDataPoint(it.timestamp, it.value + 100.0)
        }
        SeriesType.VAR_SENSITIVITY -> viewModel.varSensGraphFlow.collectAsStateWithLifecycle().value.varSens
        SeriesType.ACCE_ISF,
        SeriesType.BG_ISF,
        SeriesType.PP_ISF,
        SeriesType.DURA_ISF,
        SeriesType.FINAL_ISF,
        SeriesType.IOB_TH          -> autoIsfData?.pointsFor(secondaryType) ?: emptyList()
        SeriesType.DEV_SLOPE       -> viewModel.devSlopeGraphFlow.collectAsStateWithLifecycle().value.dsMax
        SeriesType.HEART_RATE      -> viewModel.heartRateGraphFlow.collectAsStateWithLifecycle().value.segments.flatten()
        SeriesType.STEPS           -> viewModel.stepsGraphFlow.collectAsStateWithLifecycle().value.steps
        SeriesType.ACTIVITY        -> viewModel.activityGraphFlow.collectAsStateWithLifecycle().value.activity
        SeriesType.PREDICTIONS     -> emptyList() // UI-only overlay flag, not a secondary series
        SeriesType.RAW_BG, SeriesType.UKF_BG, SeriesType.BG_PARABOLA -> emptyList()
    }

    // Cache last non-empty treatment data to survive reset() cycles
    val lastTreatmentData = remember { mutableStateOf(treatmentData ?: TreatmentGraphData(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())) }
    if (treatmentData != null && (treatmentData.boluses.isNotEmpty() || treatmentData.carbs.isNotEmpty() || treatmentData.extendedBoluses.isNotEmpty())) {
        lastTreatmentData.value = treatmentData
    }

    // =========================================================================
    // Process all series into x/y coordinates
    // =========================================================================

    // Simple line series processing (excludes BASAL — it's a fixed flipped overlay on IOB)
    val processedSimpleSeries = remember(
        stableTimeRange, absIobData, bgiData, ratioData, varSensData, devSlopeData, hrData, stepsData, activityData, autoIsfData, primaryType
    ) {
        if (!hasRealTimeRange) return@remember emptyList()
        buildList {
            absIobData?.absIob?.takeIf { it.isNotEmpty() }?.let {
                add(SeriesType.ABS_IOB to processPoints(it, minTimestamp, minX, maxX))
            }
            bgiData?.let {
                if (it.bgi.isNotEmpty()) add(SeriesType.BGI to processPoints(it.bgi, minTimestamp, minX, maxX))
                // TODO: differentiate prediction line style (e.g., dashed) from historical
                if (it.bgiPrediction.isNotEmpty()) add(SeriesType.BGI to processPoints(it.bgiPrediction, minTimestamp, minX, maxX))
            }
            ratioData?.ratio?.takeIf { it.isNotEmpty() }?.let { pts ->
                // Stored as 100*(ratio-1), display shifted by +100 to show as percentage (90%, 110%)
                val shifted = pts.map { GraphDataPoint(it.timestamp, it.value + 100.0) }
                add(SeriesType.SENSITIVITY to processPoints(shifted, minTimestamp, minX, maxX))
            }
            varSensData?.varSens?.takeIf { it.isNotEmpty() }?.let {
                add(SeriesType.VAR_SENSITIVITY to processPoints(it, minTimestamp, minX, maxX))
            }
            devSlopeData?.let {
                if (it.dsMax.isNotEmpty()) add(SeriesType.DEV_SLOPE to processPoints(it.dsMax, minTimestamp, minX, maxX))
                // dsMin tagged separately via DEV_SLOPE_MIN marker (see below)
            }
            // One line per stretch, so the line has a break where the watch sent nothing. x is whole minutes, and
            // two readings in the same minute would draw a vertical stroke.
            hrData?.segments?.forEach { segment ->
                add(SeriesType.HEART_RATE to processPoints(segment, minTimestamp, minX, maxX).distinctBy { it.first })
            }
            // S5, S15, S30, S60 in this order; the slots below give each its own colour by this order (2026-10-18)
            stepsData?.takeIf { SeriesType.STEPS in primaryTypes }?.let { data ->
                listOf(data.steps, data.steps15, data.steps30, data.steps60).forEach { points ->
                    add(SeriesType.STEPS to processPoints(points, minTimestamp, minX, maxX))
                }
            }
            if (primaryType == SeriesType.ACTIVITY) {
                activityData?.let {
                    if (it.activity.isNotEmpty()) add(SeriesType.ACTIVITY to processPoints(it.activity, minTimestamp, minX, maxX))
                    if (it.activityPrediction.isNotEmpty()) add(SeriesType.ACTIVITY to processPoints(it.activityPrediction, minTimestamp, minX, maxX))
                }
            }
            for (type in primaryTypes) {
                if (type in AUTO_ISF_SERIES_TYPES || type == SeriesType.IOB_TH) {
                    autoIsfData?.pointsFor(type)?.takeIf { it.isNotEmpty() }?.let {
                        add(type to processPoints(it, minTimestamp, minX, maxX))
                    }
                }
            }
        }
    }

    // DevSlope min line — separate from simple series for distinct color
    val processedDevSlopeMin = remember(devSlopeData, stableTimeRange) {
        if (!hasRealTimeRange || devSlopeData == null || devSlopeData.dsMin.isEmpty()) return@remember emptyList()
        processPoints(devSlopeData.dsMin, minTimestamp, minX, maxX)
    }

    // Deviation line data — split by DeviationType for per-type colored lines with gradient fill.
    // Each type series has ALL x-coordinates; y=0 where the point's type doesn't match.
    // With Square connector this creates filled step-rectangles at each deviation point.
    val processedDeviationLines = remember(deviationsData, stableTimeRange) {
        if (!hasRealTimeRange || deviationsData == null || deviationsData.deviations.isEmpty())
            return@remember null
        val filtered = deviationsData.deviations
            .map { Triple(timestampToX(it.timestamp, minTimestamp), it.value, it.deviationType) }
            .filter { it.first in minX..maxX }
            .sortedBy { it.first }
        if (filtered.isEmpty()) return@remember null
        val allX = filtered.map { it.first }
        val typeValueMap = filtered.associate { it.first to (it.second to it.third) }
        // Build per-type y arrays: real value where type matches, 0.0 otherwise
        val perType = DeviationType.entries.associateWith { type ->
            allX.map { x ->
                val (value, pointType) = typeValueMap[x]!!
                if (pointType == type) value else 0.0
            }
        }
        // Only include types that have at least one non-zero value
        val activeTypes = perType.filter { (_, ys) -> ys.any { it != 0.0 } }
        ProcessedDeviationLines(allX, activeTypes)
    }

    // IOB line processing
    val processedIob = remember(iobData, stableTimeRange) {
        if (!hasRealTimeRange || iobData == null) return@remember emptyList()
        processPoints(iobData.iob, minTimestamp, minX, maxX)
    }

    // IOB treatment overlays processing
    val processedIobTreatments = remember(lastTreatmentData.value, stableTimeRange, simpleGraph, hasIob) {
        if (!hasRealTimeRange || !hasIob || simpleGraph) return@remember ProcessedIobOverlays.EMPTY
        processIobOverlays(lastTreatmentData.value, minTimestamp, minX, maxX)
    }

    // COB line processing
    val processedCob = remember(cobData, stableTimeRange) {
        if (!hasRealTimeRange || cobData == null) return@remember Pair(emptyList(), emptyList())
        val cobFiltered = processPoints(cobData.cob, minTimestamp, minX, maxX)
        val failoverFiltered = cobData.failOverPoints.map { timestampToX(it.timestamp, minTimestamp) to it.cobValue }
            .let { filterToRange(it, minX, maxX) }
        cobFiltered to failoverFiltered
    }

    // COB carbs overlay processing
    val processedCarbs = remember(lastTreatmentData.value, stableTimeRange, hasCob) {
        if (!hasRealTimeRange || !hasCob) return@remember emptyList()
        val pts = lastTreatmentData.value.carbs.map { timestampToX(it.timestamp, minTimestamp) to it.amount }
        filterToRange(pts, minX, maxX)
    }

    // Flipped basal overlay — fixed on IOB graphs, rendered as a second chart layer.
    // Uses negative Y values so area fill goes upward to y=0 (the top of the basal layer).
    val processedBasalProfile = remember(basalData, stableTimeRange) {
        if (!hasRealTimeRange || basalData == null) return@remember emptyList()
        val top = basalScaleTop(basalData)
        val pts = processStepPoints(basalData.profileBasal, minTimestamp, minX, maxX)
        pts.map { (x, y) -> x to -basalScaleHeight(y, top) } // negate: y=0 at top, -1 (full height) at bottom; see basalScaleHeight
    }
    fun flipBasal(points: List<GraphDataPoint>): List<Pair<Double, Double>> {
        if (!hasRealTimeRange || basalData == null) return emptyList()
        val top = basalScaleTop(basalData)
        return processStepPoints(points, minTimestamp, minX, maxX).map { (x, y) -> x to -basalScaleHeight(y, top) }
    }
    val processedAcceBasal = remember(basalData, stableTimeRange) { flipBasal(basalData?.acceTemp.orEmpty()) }
    val processedBgBasal = remember(basalData, stableTimeRange) { flipBasal(basalData?.bgTemp.orEmpty()) }
    val processedPpBasal = remember(basalData, stableTimeRange) { flipBasal(basalData?.ppTemp.orEmpty()) }
    val processedDuraBasal = remember(basalData, stableTimeRange) { flipBasal(basalData?.duraTemp.orEmpty()) }
    val processedBasalActual = remember(basalData, stableTimeRange) {
        if (!hasRealTimeRange || basalData == null) return@remember emptyList()
        val top = basalScaleTop(basalData)
        val pts = processStepPoints(basalData.actualBasal, minTimestamp, minX, maxX)
        pts.map { (x, y) -> x to -basalScaleHeight(y, top) }
    }

    val hasBasalLayer = hasIob && basalData != null && !isDualAxis

    val rawCobOverlay = remember(cobOverlayData, stableTimeRange) {
        if (!hasRealTimeRange || cobOverlayData == null) emptyList()
        else processPoints(cobOverlayData.cob, minTimestamp, minX, maxX).filter { it.second.isFinite() }
    }

    // Process secondary (right axis) series
    val processedSecondary = remember(secondaryLineData, stableTimeRange) {
        if (!hasRealTimeRange || secondaryLineData.isEmpty()) return@remember emptyList()
        processPoints(secondaryLineData, minTimestamp, minX, maxX)
    }

    // SMB delivery, acceleration weight, and post-meal weight. Drawn only on the graph that shows
    // the IOB threshold, in the bottom half of that axis. Each line has its own fixed scale.
    val iobThOnLeft = SeriesType.IOB_TH in primaryTypes
    val iobThOnRight = isDualAxis && secondaryType == SeriesType.IOB_TH
    val bottomHalfRaw = remember(autoIsfData, stableTimeRange, iobThOnLeft, iobThOnRight) {
        // Since 2026-10-04 these lines are drawn on Graph 5 (top band) instead, so the IOB threshold graph no longer shows them.
        if (!SHOW_BOTTOM_HALF_LINES_ON_IOB_TH_GRAPH) return@remember null
        if (!hasRealTimeRange || autoIsfData == null || (!iobThOnLeft && !iobThOnRight)) return@remember null
        BottomHalfRaw(
            smb = processPoints(autoIsfData.smbDelivery, minTimestamp, minX, maxX),
            acce = processPoints(autoIsfData.acceWeight, minTimestamp, minX, maxX),
            pp = processPoints(autoIsfData.ppWeight, minTimestamp, minX, maxX),
        )
    }

    // Visible-window bounds (same x-unit as processed* points — minutes from minTimestamp) for
    // windowing the Y-axis scale to only the currently scrolled/zoomed portion of this graph's
    // own chart, instead of the full loaded time range.
    // The reporter writes into a StateFlow holder (not Compose state) on every draw pass — see
    // VisibleRangeHolder — and we collect it here, keeping Compose state writes off the draw path.
    // The axis ranges below are windowed to it, and the model is rebuilt when they change — Vico
    // only reliably re-applies axis ranges via a real modelProducer.runTransaction, not merely by
    // swapping the CartesianLayerRangeProvider instance.
    val visibleRangeHolder = remember { VisibleRangeHolder() }
    val visibleRangeReporter = rememberVisibleRangeReporter(visibleRangeHolder)

    var visibleRange by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var settledVisibleRange by remember { mutableStateOf<Pair<Double, Double>?>(null) }

    // Keep labels current during a drag without polling while the app is idle.
    LaunchedEffect(visibleRangeHolder) {
        visibleRangeHolder.value.collect {
            visibleRange = it
            delay(50)
        }
    }
    // Axis model rebuilds wait until the finger stops, as in beta1.
    LaunchedEffect(visibleRangeHolder) {
        visibleRangeHolder.value.debounce(280).collect { settledVisibleRange = it }
    }
    // G2 scales from the shared time window. Its own model redraw can change its plot width and
    // reported viewport, which would otherwise feed back into the next scale calculation.
    val settledMinX = scaleTimeRange?.let { timestampToX(it.first, minTimestamp) } ?: settledVisibleRange?.first
    val settledMaxX = scaleTimeRange?.let { timestampToX(it.second, minTimestamp) } ?: settledVisibleRange?.second
    // IOB graph (2026-11-12, per explicit request): its axis is fitted with one screen of look-ahead on each side, so a
    // scroll no longer pushes the IOB curve past the scale (into the basal band) before the refit. Other graphs keep
    // the visible window.
    val (scaleMinX, scaleMaxX) = if (hasIob) lookAheadRange(settledMinX, settledMaxX) else settledMinX to settledMaxX

    // Expose this graph's own (already debounced) visible window upward — used by BgGraphCompose
    // to window its own axis from this graph's synced scroll/zoom instead of attaching its own
    // decoration (that was tried and found to break BG's own pinch-zoom gesture handling).
    // As times (2026-11-19, per explicit request), counted from the start the drawn model was built from, not the current
    // range: after a long time away the two were 10 hours apart and the startup guard moved the view 10 hours back.
    val currentOnVisibleRangeChanged by rememberUpdatedState(onVisibleRangeChanged)
    LaunchedEffect(settledVisibleRange) {
        val origin = visibleRangeHolder.originMs
        currentOnVisibleRangeChanged?.invoke(
            settledVisibleRange?.let { (fromX, toX) ->
                origin?.let { (it + (fromX * 60_000.0).toLong()) to (it + (toX * 60_000.0).toLong()) }
            }
        )
    }

    val visibleMinX = visibleRange?.first
    val visibleMaxX = visibleRange?.second

    // Use the same settled window as the synced plots. The old lookback and the extra screen
    // on each side are only for the legacy IOB scale.
    val mealScale = remember(fitWindow, hasIob, processedIob, processedCob, processedIobTreatments, rawCobOverlay, settledMinX, settledMaxX, hasBasalLayer) {
        if (!fitWindow) null else mealGraphScale(
            hasIob, if (hasIob) processedIob else processedCob.first, processedIobTreatments.extBoluses,
            processedCob.second, rawCobOverlay, settledMinX, settledMaxX, hasBasalLayer
        )
    }
    val processedCobOverlay = remember(rawCobOverlay, processedIob, mealScale) {
        if (mealScale != null) rawCobOverlay.map { it.first to mealScale.project(it.second) }
        else {
            val peak = rawCobOverlay.maxOfOrNull { it.second }?.coerceAtLeast(0.1) ?: return@remember emptyList()
            val iobTop = processedIob.maxOfOrNull { it.second }?.coerceAtLeast(0.1) ?: 0.1
            rawCobOverlay.map { it.first to it.second * (iobTop * 0.5 / peak) }
        }
    }

    // Union of Y values across all primary-layer series (IOB, COB, simple series, DevSlope-min,
    // deviation lines), windowed to the visible scroll/zoom range — computed once here since the
    // IOB+basal scale, the activity overlay scale, the dual-axis alignment, the single-axis
    // nice-scale dispatch, and the generic auto-range fallback below all need the exact same union.
    // Carb markers are in here because they are in the model. `hasPrimaryData` counts them, so a
    // graph holding nothing but carb markers claims to have data - and if the range union left them
    // out, every branch that needs a non-empty union (dual-axis alignment, the single-axis nice
    // scale, the auto-range) returned null while the "no data" branch was skipped, so the axis fell
    // through to Vico's raw auto-range over the model. That is reachable on a cold start: carbs come
    // straight from the database, COB waits for the calculation workflow, and in between the axis was
    // sized to the carb amounts alone. Measured on a Pixel with COB+ABS after a restart:
    // `primaryY=[null..null] n=0` against `modelY=[0.0..43.0] slots=[CarbsMarker]`, giving an axis of
    // 0..44 that a COB curve reaching 148 was drawn straight through.
    // Deliberately does NOT include the activity overlay: that one is mapped into this axis' units
    // (see processedActivityOverlay below), so feeding it back in here would be circular.
    // Fork (kept in the 2026-10-16 merge): windowed to the SETTLED range, so the axis is rebuilt once the finger stops.
    // 2026-11-19, per explicit request: the IOB and steps graphs keep a nearly fixed axis instead: the highest value of the
    // whole loaded 24 hours, steps at least STEPS_AXIS_MIN_TOP. 2026-11-26, per explicit request: IOB is no longer cut off at 5 U
    // (7.05 U on 25 Nov ran flat along the top); its axis reaches the real peak of the window below.
    // Their axis then does not change when a scroll or pinch stops, so that no longer rebuilds their model (a redraw that cost
    // 1.2-1.4 s on Android, uncompiled).
    val nearlyFixedAxis = primaryType == SeriesType.IOB || primaryType == SeriesType.STEPS
    val axisMinX = if (nearlyFixedAxis) null else scaleMinX
    val axisMaxX = if (nearlyFixedAxis) null else scaleMaxX
    // IOB uses the selected recent window when the full-day top exceeds 1.5 U. Steps always use the recent window.
    val nowMinute = nowTimestamp / 60_000L
    val primaryYValues = remember(
        processedIob, processedCob, processedCarbs, processedSimpleSeries, processedDevSlopeMin, processedDeviationLines, axisMinX, axisMaxX,
        primaryType, minTimestamp, nowMinute, scaleLookbackHours, visibleMinX, visibleMaxX, fitWindow
    ) {
        if (fitWindow) return@remember emptyList<Double>()
        fun windowed(fromX: Double?, toX: Double?) =
            windowedPrimaryY(fromX, toX, processedIob, processedCob.first, processedCarbs, processedSimpleSeries, processedDevSlopeMin, processedDeviationLines)
        val dayValues = windowed(axisMinX, axisMaxX)
        val values = if (!nearlyFixedAxis) dayValues else {
            val nowX = timestampToX(nowTimestamp, minTimestamp)
            val recentValues = windowed(nowX - scaleLookbackHours * 60.0, nowX)
            nearlyFixedAxisValues(dayValues, recentValues, if (primaryType == SeriesType.IOB) INSULIN_COLUMN_SHORT_LOOKBACK_ABOVE_U else null)
        }
        when {
            values.isEmpty()                    -> values
            primaryType == SeriesType.STEPS     -> {
                val visiblePeak = if (visibleMinX != null && visibleMaxX != null)
                    windowed(visibleMinX, visibleMaxX).maxOrNull()
                else dayValues.maxOrNull()
                values + maxOf(STEPS_AXIS_MIN_TOP, visiblePeak ?: 0.0)
            }
            else                                -> values
        }
    }

    // Zero-floor nice range of the primary layer, windowed — 0 if the visible window has no
    // negative IOB, else a disparity-aware negative sliver (never centering zero).
    // Deliberately NOT conditioned on hasBasalLayer: the IOB+basal axis below is built from it,
    // and so is the activity overlay, which needs the room the axis leaves on each side of zero
    // whether or not basal is drawn.
    val primaryDataNiceRange = remember(primaryYValues) {
        if (primaryYValues.isEmpty()) null
        else zeroFloorNiceRange(primaryYValues.min(), primaryYValues.max().coerceAtLeast(0.1), IOB_GRAPH_TICK_COUNT)
    }
    // IOB (with basal overlay active): reserve the top BASAL_HEIGHT_FRACTION of the height for
    // basal, ABOVE the actual data range (not above y=0 — those only coincide when nice.min is 0;
    // when IOB has a negative excursion, reserving "above 0" would eat into the negative portion's
    // share and let positive IOB data creep into the fraction of the axis meant for basal).
    // Solving for axisMax such that
    // (nice.max - nice.min) / (axisMax - nice.min) == (1 - BASAL_HEIGHT_FRACTION) gives:
    // axisMax = nice.min + (nice.max - nice.min) / (1 - BASAL_HEIGHT_FRACTION)
    // — this reduces to the simpler nice.max / (1 - frac) exactly when nice.min == 0. The tick
    // step comes from the un-inflated nice range, so gridlines in the data region stay clean.
    // Result pairs the final (inflated) axis range with the un-inflated data max — the latter is
    // where tick labels must stop (see ClampedVerticalAxisItemPlacer) so they don't extend into
    // the reserved basal band above the actual IOB data.
    val iobBasalScaleResult = remember(hasBasalLayer, primaryDataNiceRange) {
        if (!hasBasalLayer) return@remember null // auto-range when no basal
        val nice = primaryDataNiceRange ?: return@remember null
        val axisMax = nice.min + (nice.max - nice.min) / (1 - BASAL_HEIGHT_FRACTION)
        NiceScale(nice.min, axisMax, nice.step) to nice.max
    }
    val iobBasalScale = iobBasalScaleResult?.first
    val iobDataMax = iobBasalScaleResult?.second

    // Activity overlay — mapped into the IOB axis' own units, zero activity on IOB zero. The IOB
    // scale is never changed to fit it: the curve gets the room the IOB axis already leaves, which
    // is the data region below the reserved basal band above zero and IOB's own negative sliver
    // below zero (usually none, so a negative activity tail is clipped there).
    // Both the activity range and the IOB range come from the visible window only.
    // The room comes from primaryDataNiceRange rather than from the IOB+basal axis, so that the
    // overlay does not quietly vanish when that axis is absent. With basal drawn the two are the
    // same range. Without it (IOB paired with a second series on its own axis) the real axis is
    // the zero-aligned dual-axis range, which always contains this nice range — never clips it,
    // see fractionAlignedNiceRange — so the curve is sized a little conservatively but still sits
    // inside the frame with its zero on the axis' zero.
    // Fork (kept over upstream's low-mark scaling in the 2026-10-16 merge): the peak sits at 80% of the IOB top, as on 3426.
    val processedActivityOverlay = remember(activityOverlay, hasIob, activityData, processedIob, stableTimeRange, mealScale, settledMinX, settledMaxX) {
        if (!hasRealTimeRange || !activityOverlay || !hasIob || activityData == null) return@remember Pair(emptyList(), emptyList())
        val maxAct = activityData.maxActivity
        if (maxAct <= 0.0) return@remember Pair(emptyList(), emptyList())
        val iobMaxY = processedIob.maxOfOrNull { it.second }?.coerceAtLeast(0.1) ?: 0.1
        val scale = if (mealScale == null) iobMaxY * 0.8 / maxAct else {
            val all = (activityData.activity + activityData.activityPrediction).filter { it.value.isFinite() }
            val visible = all.filter {
                val x = timestampToX(it.timestamp, minTimestamp)
                (settledMinX == null || x >= settledMinX) && (settledMaxX == null || x <= settledMaxX)
            }
            mealScale.activityFactor(visible.ifEmpty { all }.map { it.value })
        }
        val hist = activityData.activity
            .map { timestampToX(it.timestamp, minTimestamp) to (it.value * scale) }
            .let { filterToRange(it, minX, maxX) }
        val pred = activityData.activityPrediction
            .map { timestampToX(it.timestamp, minTimestamp) to (it.value * scale) }
            .let { filterToRange(it, minX, maxX) }
        hist to pred
    }

    // Single source of truth for the primary layer: build the (x, y, slot) specs synchronously,
    // in the exact order they are emitted to the model below. Deriving the line styles,
    // hasPrimaryData and the Y-range from this list (instead of from slot state set asynchronously
    // inside the LaunchedEffect) keeps the model, styles and axis range consistent within a single
    // frame. Otherwise the range provider races the model and the graph briefly renders against a
    // stale 0..1 axis until the next recomposition ("renders wrong, then fixes itself").
    val primarySeries = remember(
        processedDeviationLines, processedIob, processedIobTreatments, processedCob,
        processedCarbs, processedSimpleSeries, processedDevSlopeMin, processedActivityOverlay,
        processedCobOverlay,
        showSmbDoseLabels,
        treatmentData,
        bottomHalfRaw,
        iobThOnLeft,
        settledMinX,
        settledMaxX,
    ) {
        buildList {
            // Deviation lines (per-type step lines) — first so other series draw on top
            processedDeviationLines?.series?.forEach { (type, yValues) ->
                add(PrimarySeriesSpec(processedDeviationLines.allX, yValues, SeriesSlot.DeviationLine(type)))
            }
            // IOB line
            if (processedIob.isNotEmpty())
                add(PrimarySeriesSpec(processedIob.map { it.first }, processedIob.map { it.second }, SeriesSlot.IobLine))
            // IOB overlays: SMBs (small, medium, large), normal boluses, extended boluses
            processedIobTreatments.extBoluses.forEach { (start, end, amount) ->
                add(PrimarySeriesSpec(listOf(start, end), listOf(amount, amount), SeriesSlot.ExtBolus))
            }
            // COB line + failover dots + carbs markers
            val (cobFiltered, failoverFiltered) = processedCob
            if (cobFiltered.isNotEmpty())
                add(PrimarySeriesSpec(cobFiltered.map { it.first }, cobFiltered.map { it.second }, SeriesSlot.CobLine))
            if (failoverFiltered.isNotEmpty())
                add(PrimarySeriesSpec(failoverFiltered.map { it.first }, failoverFiltered.map { it.second }, SeriesSlot.FailoverDots))
            // Simple line series
            var stepsIndex = 0
            processedSimpleSeries.forEach { (type, pts) ->
                val slot = if (type == SeriesType.STEPS) SeriesSlot.StepsLine(stepsIndex++) else SeriesSlot.SimpleLine(type)
                if (pts.isNotEmpty())
                    add(PrimarySeriesSpec(pts.map { it.first }, pts.map { it.second }, slot))
            }
            // DevSlope min (separate slot for magenta color)
            if (processedDevSlopeMin.isNotEmpty())
                add(PrimarySeriesSpec(processedDevSlopeMin.map { it.first }, processedDevSlopeMin.map { it.second }, SeriesSlot.DevSlopeMin))
            // Activity overlay (scaled) — only when activityOverlay=true on IOB graph
            val (actHist, actPred) = processedActivityOverlay
            if (actHist.isNotEmpty())
                add(PrimarySeriesSpec(actHist.map { it.first }, actHist.map { it.second }, SeriesSlot.ActivityOverlay))
            if (actPred.isNotEmpty())
                add(PrimarySeriesSpec(actPred.map { it.first }, actPred.map { it.second }, SeriesSlot.ActivityOverlay))
            if (processedCobOverlay.isNotEmpty())
                add(PrimarySeriesSpec(processedCobOverlay.map { it.first }, processedCobOverlay.map { it.second }, SeriesSlot.CobLine))
            if (iobThOnLeft && bottomHalfRaw != null) {
                val axisSource = processedSimpleSeries.firstOrNull { it.first == SeriesType.IOB_TH }?.second.orEmpty()
                addAll(bottomHalfSpecs(bottomHalfRaw, axisSource, settledMinX, settledMaxX))
            }
        }
    }
    val rightOverlays = remember(bottomHalfRaw, iobThOnRight, processedSecondary, settledMinX, settledMaxX) {
        if (!iobThOnRight || bottomHalfRaw == null) emptyList()
        else bottomHalfSpecs(bottomHalfRaw, processedSecondary, settledMinX, settledMaxX)
    }
    val hasPrimaryData = primarySeries.isNotEmpty()

    // =========================================================================
    // Line styles
    // =========================================================================

    val seriesColors = rememberSeriesColors()
    val normalizerLine = remember { createNormalizerLine() }
    // Line styles (2026-11-19): in their own function, so this one stays small enough for Android to compile
    val lineStyles = rememberSecondaryGraphLines(primarySeries, seriesColors, normalizerLine)
    val lines = lineStyles.lines
    val basalLines = lineStyles.basalLines

    // =========================================================================
    // Chart rendering
    // =========================================================================

    val timeFormatter = rememberTimeFormatter(minTimestamp, masterZone)
    val bottomAxisItemPlacer = rememberBottomAxisItemPlacer(minTimestamp, masterZone)
    val nowLineColor = MaterialTheme.colorScheme.onSurface
    val nowLine = rememberNowLine(minTimestamp, nowTimestamp, nowLineColor)
    // Upstream's press-and-hold inspect line (2026-10-16 merge), drawn with our labels.
    val inspectLine = rememberInspectLine(inspect)
    val stepsTapTarget = remember { StepsTapTarget() }
    val stepsTapReporter = stepsTapTarget.takeIf { stepsData != null }
    val renderReporter = remember { GraphRenderReporter() }
    // Labels and decorations (2026-11-19): in their own function, so this one stays small enough for Android to compile
    val baseDecorations = rememberSecondaryGraphDecorations(
        viewModel, showSmbDoseLabels, secondaryMarks, treatmentData, iobData, basalData, basalSnapshot, hasBasalLayer, minTimestamp,
        nowTimestamp, masterZone, seriesColors, geometryHolder, cornerLabel, renderReporter, nowLine, visibleRangeReporter, inspectLine,
        stepsTapReporter, simpleGraph,
    )

    val decorations = withGramLabels(baseDecorations, mealScale, seriesColors.cob)

    // Dual-axis zero alignment.
    // Why: Vico computes each vertical axis range independently, so y=0 on the
    // left axis lands at a different pixel row than y=0 on the right axis. When
    // both selected series can cross zero (e.g. IOB vs BGI), misaligned zeros
    // are visually misleading — a point "above zero" on one axis can appear
    // below a point that is "below zero" on the other. We compute a shared zero
    // fraction from both data extents and extend each side's range to match it.
    // Only applied to true dual-axis case (no basal overlay, secondary present).
    val dualAxisRanges = remember(isDualAxis, hasBasalLayer, primaryYValues, processedSecondary, scaleMinX, scaleMaxX) {
        dualAxisRangesFor(isDualAxis, hasBasalLayer, primaryYValues, processedSecondary, scaleMinX, scaleMaxX, primaryType, secondaryType)
    }

    // Empty graph (only the normalizer series at y=0) would auto-range to a degenerate [0,0]
    // Y-axis and render an invisible frame. Anchor a default 0..1 range so the axis/grid/now-line
    // still draw, matching the BG graph's empty frame (BG is anchored by its in-range belt).
    // A (near-)constant primary series (e.g. a flat COB) is degenerate the same way: Vico collapses
    // its auto-range to 0..1 and clips the data, so derive an explicit range for that case too.
    val primaryConstantRange = remember(primarySeries) {
        val ys = primarySeries.flatMap { it.y }
        if (ys.isEmpty()) return@remember null
        val dataMin = ys.min()
        val dataMax = ys.max()
        if (dataMax - dataMin >= 1e-6) return@remember null // non-degenerate → let Vico auto-range
        val low = minOf(0.0, dataMax)
        low to maxOf(dataMax, low + 1.0)
    }
    // Single-axis, non-basal, non-degenerate case (e.g. standalone BGI/DevSlope/VarSens graphs):
    // Vico's own auto-range would compute from the full loaded model, not the visible window —
    // same flattening/clipping problem the basal and dual-axis cases solve above — so window it
    // here too, using the same union-of-primary-series helper.
    val primaryAutoRange = remember(hasBasalLayer, dualAxisRanges, primaryYValues) {
        if (hasBasalLayer || dualAxisRanges != null) return@remember null
        if (primaryYValues.isEmpty()) return@remember null
        val dataMin = primaryYValues.min()
        val dataMax = primaryYValues.max()
        if (dataMax - dataMin >= 1e-6) dataMin to dataMax
        else { // degenerate (near-flat) windowed subset — pad so Vico doesn't collapse the axis
            val low = minOf(0.0, dataMax)
            low to maxOf(dataMax, low + 1.0)
        }
    }
    // Single-axis nice-scale dispatch, by series-type rule (only when neither the IOB+basal combo
    // nor a dual-axis combo already claimed the primary axis): COB always starts at 0 with a nice
    // max; BGI/DEVIATIONS/ACTIVITY/STEPS/ABS_IOB are zero-floored (disparity-aware negative
    // excursion, same rule as IOB); VAR_SENSITIVITY/HEART_RATE are free-range (no zero anchor);
    // SENSITIVITY/DEV_SLOPE are pivot-centered (pivot always lands exactly at mid-axis). Takes
    // precedence over primaryConstantRange/primaryAutoRange for these specific series types.
    val primarySingleAxisScale = remember(primaryType, dualAxisRanges, hasBasalLayer, primaryYValues) {
        if (dualAxisRanges != null || hasBasalLayer || primaryYValues.isEmpty()) return@remember null
        when (primaryType) {
            // 2026-11-19, per explicit request: IOB without the basal layer ("No basal on the IOB graph") keeps the zero-floored
            // scale it has with basal, minus the basal band. Before this it fell to the raw min..max of the visible window, so the
            // axis could start well above 0 and a small IOB change filled the whole height.
            SeriesType.IOB                                    -> zeroFloorNiceRange(primaryYValues.min(), primaryYValues.max().coerceAtLeast(0.1), IOB_GRAPH_TICK_COUNT)
            SeriesType.COB                                    -> niceScale(0.0, primaryYValues.max().coerceAtLeast(0.0), SECONDARY_GRAPH_TICK_COUNT)
            in ZERO_FLOOR_SERIES_TYPES                         -> zeroFloorNiceRange(primaryYValues.min(), primaryYValues.max(), SECONDARY_GRAPH_TICK_COUNT)
            SeriesType.VAR_SENSITIVITY, SeriesType.HEART_RATE  -> niceScale(primaryYValues.min(), primaryYValues.max(), SECONDARY_GRAPH_TICK_COUNT)
            in AUTO_ISF_SERIES_TYPES                           -> isfAxis(primaryYValues.max())
            SeriesType.IOB_TH                                  -> iobThAxis(primaryYValues.min(), primaryYValues.max())
            SeriesType.SENSITIVITY                             -> niceScaleAroundPivot(primaryYValues.min(), primaryYValues.max(), 100.0, SENS_PIVOT_TICK_COUNT, SENS_MIN_DEVIATION)
            SeriesType.DEV_SLOPE                               -> niceScaleAroundPivot(primaryYValues.min(), primaryYValues.max(), 0.0, SECONDARY_GRAPH_TICK_COUNT)
            else                                               -> null
        }
    }
    // Dynamic tick step for the start axis' ItemPlacer — null falls back to Vico's own automatic
    // spacing for series that don't have a "nice" rule yet.
    val primaryYStep = iobBasalScale?.step ?: primarySingleAxisScale?.step
    val primaryRangeProvider = remember(maxX, mealScale, iobBasalScale, dualAxisRanges, hasPrimaryData, primarySingleAxisScale, primaryConstantRange, primaryAutoRange) {
        when {
            mealScale != null -> CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX, minY = mealScale.left.min, maxY = mealScale.plotTop)
            // Legacy basal overlay reserves the top band for basal.
            iobBasalScale != null        -> CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX, minY = iobBasalScale.min, maxY = iobBasalScale.max)
            // Dual-axis: use zero-aligned primary range so zeros line up with secondary axis
            dualAxisRanges != null       -> CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX, minY = dualAxisRanges.aMin, maxY = dualAxisRanges.aMax)
            // No data: anchor a default range so the empty frame is visible
            !hasPrimaryData              -> CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX, minY = 0.0, maxY = 1.0)
            // Single-axis nice-scale dispatch (COB / zero-floor / free-range / pivot — see primarySingleAxisScale)
            primarySingleAxisScale != null -> CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX, minY = primarySingleAxisScale.min, maxY = primarySingleAxisScale.max)
            // Constant series (whole loaded range is flat): explicit range so it isn't collapsed to 0..1 and clipped
            primaryConstantRange != null -> CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX, minY = primaryConstantRange.first, maxY = primaryConstantRange.second)
            // Single-axis: window the range to the visible portion instead of Vico's full-model auto-range
            primaryAutoRange != null     -> CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX, minY = primaryAutoRange.first, maxY = primaryAutoRange.second)
            else                         -> CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX)
        }
    }
    // The flipped basal layer (2026-11-18, per explicit request, replacing the 17 Nov look-ahead while scrolling): log curve,
    // scaled once to the highest basal in the whole loaded period, so a scroll or pinch never refits or rebuilds it.
    // Low basal draws as small columns when a tall temp is in the loaded period; the log curve keeps them readable.
    // Fixed: full column height always fills BASAL_HEIGHT_FRACTION of the graph (2026-11-19)
    val basalMaxY = remember { basalScaleAxisMax(BASAL_HEIGHT_FRACTION) }
    // Empty strip above 0 (2026-10-14): the columns start one text line down, so the hourly basal peak numbers
    // (pinned to the top edge) sit above the columns instead of on them.
    val basalRangeProvider = remember(maxX, basalMaxY) {
        CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX, minY = -basalMaxY, maxY = BASAL_LABEL_STRIP * basalMaxY)
    }

    // Secondary axis line style (colored by series type)
    val secondaryAxisColor = secondaryType?.let { seriesColors.colorFor(it) } ?: Color.Gray
    val secondaryAxisLine = remember(secondaryAxisColor) {
        LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(secondaryAxisColor)),
            areaFill = LineCartesianLayer.AreaFill.single(
                fill = Fill(Color.Transparent)
            )
        )
    }
    val secondaryAxisLines = remember(secondaryAxisLine, rightOverlays, seriesColors, normalizerLine) {
        buildList {
            // The normalizer first, as in `lines` above
            add(normalizerLine)
            add(secondaryAxisLine)
            rightOverlays.forEach { spec ->
                add(
                    when (spec.slot) {
                        SeriesSlot.SmbDelivery -> bottomHalfLine(SMB_DELIVERY_COLOR)
                        SeriesSlot.AcceWeight  -> bottomHalfLine(seriesColors.acceIsf)
                        SeriesSlot.PpWeight    -> bottomHalfLine(seriesColors.ppIsf)
                        else                   -> secondaryAxisLine
                    }
                )
            }
        }
    }
    // Secondary range: zero-aligned counterpart to primary when available, otherwise auto-range.
    val secondaryRangeProvider = remember(maxX, dualAxisRanges) {
        if (dualAxisRanges != null)
            CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX, minY = dualAxisRanges.bMin, maxY = dualAxisRanges.bMax)
        else
            CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX)
    }

    // Build chart layers
    // Simple graphs: no point margins above and below the plot (CompactLineCartesianLayer, 2026-11-21, per explicit request)
    val primaryLayer = rememberGraphLineLayer(
        lineProvider = LineCartesianLayer.LineProvider.series(lines),
        rangeProvider = primaryRangeProvider,
        verticalAxisPosition = Axis.Position.Vertical.Start,
        compact = simpleGraph
    )

    // Common axis components
    val startAxisItemPlacer = remember(primaryYStep, iobDataMax, dualAxisRanges?.primaryLabelFloor, mealScale) {
        if (mealScale != null) return@remember mealScale.leftPlacer()
        val stepPlacer = VerticalAxis.ItemPlacer.step({ primaryYStep })
        val dataMax = iobDataMax
        val labelFloor = dualAxisRanges?.primaryLabelFloor
        when {
            dataMax != null   -> ClampedVerticalAxisItemPlacer(stepPlacer, visibleMax = { dataMax })
            labelFloor != null -> ClampedVerticalAxisItemPlacer(stepPlacer, visibleMin = { labelFloor })
            else               -> stepPlacer
        }
    }

    // Rebuilt only when the data or the axes change, not on every scroll step
    val axisScale = AxisScale(primaryRangeProvider, secondaryRangeProvider, basalRangeProvider, startAxisItemPlacer)
    // One transaction after the other, and none is cancelled half-way (upstream #5376, ported 2026-10-27). An effect keyed
    // on these inputs cancelled the running transaction instead. When that came just after Vico had stopped the animation
    // of the one before, the lines stayed part-way between the old and the new scale while the labels showed the new one.
    // Now the newest input waits for the running transaction, and the inputs in between are skipped.
    val modelInputs = listOf<Any?>(
        processedSimpleSeries,
        processedDevSlopeMin,
        processedDeviationLines,
        processedIob,
        processedIobTreatments,
        processedCob,
        processedCarbs,
        processedBasalProfile,
        processedBasalActual,
        processedAcceBasal,
        processedBgBasal,
        processedPpBasal,
        processedDuraBasal,
        processedSecondary,
        processedActivityOverlay,
        processedCobOverlay,
        rightOverlays,
        maxX,
        axisScale
    )
    val renderToken = remember(modelInputs) { GraphRenderToken() }
    ReportGraphReady(renderReporter, renderToken, !hasRealTimeRange || settledVisibleRange != null, onRenderReady)
    val latestModelInputs by rememberUpdatedState(modelInputs)
    val latestSubmit by rememberUpdatedState<suspend () -> Unit>({
        // Always populate the model — even with no data / no real time range — so the chart frame
        // (axes, grid, now-line) renders the empty-state normalizer series instead of staying blank.
        // (Matches TreatmentBeltGraphCompose.) When data is absent the processed* lists are empty,
        // so only the normalizer is emitted; the primary range provider anchors an empty 0..1 axis.
        modelProducer.runTransaction {
            // Primary line layer — emit in the exact order of `primarySeries` so the line styles
            // (built from the same list) map 1:1 to the series.
            lineModel {
                // Normalizer first — ensures identical maxPointSize across all charts, see `lines`
                series(x = normalizerX(maxX), y = NORMALIZER_Y)
                primarySeries.forEach { spec -> series(x = spec.x, y = spec.y) }
            }

            // Block 2 → Basal layer (end axis, flipped) OR secondary series layer (end axis)
            if (hasBasalLayer) {
                lineModel {
                    if (processedBasalActual.size >= 2) {
                        series(x = processedBasalActual.map { it.first }, y = processedBasalActual.map { it.second })
                    } else {
                        series(x = listOf(0.0, 1.0), y = listOf(0.0, 0.0))
                    }
                    if (processedBasalProfile.size >= 2) {
                        series(x = processedBasalProfile.map { it.first }, y = processedBasalProfile.map { it.second })
                    } else {
                        series(x = listOf(0.0, 1.0), y = listOf(0.0, 0.0))
                    }
                    // Fork: the AutoISF factor basal lines, one series each, in the order of basalLines.
                    fun addFactor(points: List<Pair<Double, Double>>) {
                        if (points.size >= 2) series(x = points.map { it.first }, y = points.map { it.second })
                        else series(x = listOf(0.0, 1.0), y = listOf(0.0, 0.0))
                    }
                    addFactor(processedAcceBasal)
                    addFactor(processedBgBasal)
                    addFactor(processedPpBasal)
                    addFactor(processedDuraBasal)
                }
            } else if (isDualAxis) {
                lineModel {
                    // Normalizer for end axis layer, first as in secondaryAxisLines
                    series(x = normalizerX(maxX), y = NORMALIZER_Y)
                    if (processedSecondary.isNotEmpty()) {
                        series(x = processedSecondary.map { it.first }, y = processedSecondary.map { it.second })
                    } else {
                        series(x = listOf(0.0, 1.0), y = listOf(0.0, 0.0))
                    }
                    // Fork: SMB delivery / acce weight / pp weight on the right axis, in the order of secondaryAxisLines.
                    rightOverlays.forEach { spec -> series(x = spec.x, y = spec.y) }
                }
            }

            // Forces Vico to reprocess this transaction even when the series data above is
            // identical to last time (see AXIS_SCALE_KEY doc) — otherwise scrolling/zooming
            // would re-submit the same partials and get silently skipped, never picking up the
            // updated primaryRangeProvider.
            extras {
                it[GRAPH_RENDER_TOKEN] = renderToken
                // The start time this model's x values count from, see GRAPH_ORIGIN_MS
                it[GRAPH_ORIGIN_MS] = minTimestamp
                it[AXIS_SCALE_KEY] = axisScale
                processedIobTreatments.maxManualBolus?.let { max -> it[MAX_MANUAL_BOLUS_KEY] = max }
                processedCarbs.maxOfOrNull { carbs -> carbs.second }?.let { max -> it[MAX_CARBS_KEY] = max }
            }
        }
    })
    LaunchedEffect(modelProducer) {
        snapshotFlow { latestModelInputs }.collect { latestSubmit() }
    }

    val startAxis = VerticalAxis.rememberStart(
        itemPlacer = startAxisItemPlacer,
        label = rememberTextComponent(
            style = TextStyle(color = MaterialTheme.colorScheme.onSurface),
            minWidth = TextComponent.MinWidth.fixed(30.dp)
        ),
        guideline = LineComponent(fill = Fill(AapsTheme.generalColors.graphGrid))
    )
    // Fork (restored after the 2026-10-16 merge, per explicit request): every graph below BG shows its own time labels.
    val bottomAxis = HorizontalAxis.rememberBottom(
        valueFormatter = timeFormatter,
        itemPlacer = bottomAxisItemPlacer,
        // 10 sp (2026-11-21, per explicit request): the default size let neighbouring times overlap.
        label = rememberTextComponent(
            style = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
        ),
        guideline = LineComponent(fill = Fill(AapsTheme.generalColors.graphGrid))
    )
    // Simple graphs had no time axis at all from 2026-11-21, so its space went to the plot. Back on every graph
    // (2026-12-19, per explicit request): with the graph heights raised there is room for it, and without the axis the
    // dotted hour lines went too, so a spike on the steps graph could not be lined up against the main graph.

    val latestStepsData by rememberUpdatedState(stepsData)
    val display by viewModel.graphDisplay.collectAsStateWithLifecycle()
    val showStepText = viewModel.showStepText(display)
    val latestMinTimestamp by rememberUpdatedState(minTimestamp)
    var selectedStepSamples by remember { mutableStateOf(emptyList<Pair<Int, GraphDataPoint>>()) }
    if (showStepText && selectedStepSamples.isNotEmpty()) {
        val stepLabels = listOf(CoreUiStrings.graph_steps_s5, CoreUiStrings.graph_steps_s15, CoreUiStrings.graph_steps_s30, CoreUiStrings.graph_steps_s60)
        AlertDialog(
            onDismissRequest = { selectedStepSamples = emptyList() },
            title = { Text(stringResource(CoreUiStrings.steps_shortname)) },
            text = {
                Column {
                    selectedStepSamples.forEach { (index, sample) ->
                        Text(stringResource(CoreUiStrings.graph_steps_sample, stringResource(stepLabels[index]), sample.value.roundToInt(), graphTimestamp(dateUtil, sample.timestamp, masterZone, showDate = true)))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedStepSamples = emptyList() }) { Text(stringResource(CoreUiStrings.close)) }
            }
        )
    }

    // Press and hold works here too. The marker draws nothing, it only hands the time under the
    // finger to the shared inspect state; the line, the dot and the pill are drawn elsewhere.
    val inspectMarker = remember(inspect) { inspect?.let { SilentInspectMarker } }
    val defaultMarkerController = CartesianMarkerController.rememberShowOnPress()
    val markerController = inspect?.controller ?: defaultMarkerController

    // Not while the main graph's insulin-total columns are on (2026-11-20, per explicit request): their values sit on the columns
    val insulinLabels = remember(iobData?.insulinByMinute, visibleMinX, visibleMaxX, minTimestamp, display.bgGraphInsulinColumns, simpleGraph) {
        val samples = iobData?.insulinByMinute.orEmpty()
        if (samples.isEmpty() || display.bgGraphInsulinColumns || simpleGraph) return@remember emptyList()
        val start = visibleMinX?.let { minTimestamp + (it * 60_000.0).toLong() } ?: samples.minOf { it.timestamp }
        val end = visibleMaxX?.let { minTimestamp + (it * 60_000.0).toLong() }
            ?: (samples.maxOf { it.timestamp } + 60_000L)
        insulinLabelsFor(samples, start, end)
    }
    Column(modifier = modifier.fillMaxWidth()) {
        // Legend of the step count lines (2026-10-19), each name in its line's colour
        if (primaryType == SeriesType.STEPS && stepsData != null && !simpleGraph) {
            Row(
                // The graph title (for example, "G5 STEPS") is overlaid by GraphsSection at the top-left.
                // Keep S5/S15/S30/S60 on the same horizontal row, starting after that title.
                modifier = Modifier.fillMaxWidth().padding(start = 100.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                listOf(CoreUiStrings.graph_steps_s5, CoreUiStrings.graph_steps_s15, CoreUiStrings.graph_steps_s30, CoreUiStrings.graph_steps_s60)
                    .forEachIndexed { i, label ->
                        Text(
                            text = stringResource(label),
                            style = MaterialTheme.typography.labelSmall,
                            color = STEPS_LINE_COLORS[i],
                            maxLines = 1
                        )
                    }
            }
        }
        // The scales belong to the three lines in the bottom half of this graph. Since 2026-10-04 those lines are drawn on
        // Graph 5 instead (SHOW_BOTTOM_HALF_LINES_ON_IOB_TH_GRAPH is off), so the legend row stayed behind describing
        // lines that are not here. It is shown only when the lines are, and then packed to the left instead of
        // spread across the whole width.
        if ((iobThOnLeft || iobThOnRight) && SHOW_BOTTOM_HALF_LINES_ON_IOB_TH_GRAPH) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(CoreUiStrings.graph_smb_delivery_scale),
                    style = MaterialTheme.typography.labelSmall,
                    color = SMB_DELIVERY_COLOR,
                    maxLines = 1
                )
                Text(
                    text = stringResource(CoreUiStrings.graph_acce_weight_scale),
                    style = MaterialTheme.typography.labelSmall,
                    color = seriesColors.acceIsf,
                    maxLines = 1
                )
                Text(
                    text = stringResource(CoreUiStrings.graph_pp_weight_scale),
                    style = MaterialTheme.typography.labelSmall,
                    color = seriesColors.ppIsf,
                    maxLines = 1
                )
            }
        }
        val chartModifier = Modifier.fillMaxWidth().weight(1f).then(
            if (stepsData == null || !showStepText) Modifier else Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var moved = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.size > 1 || event.changes.any { (it.position - down.position).getDistance() > viewConfiguration.touchSlop }) moved = true
                        if (event.changes.none { it.pressed }) {
                            val up = event.changes.firstOrNull { it.id == down.id }
                            if (!moved && up != null && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                                val time = stepsTapTarget.timestampAt(up.position, latestMinTimestamp)
                                val data = latestStepsData
                                if (time != null && data != null) {
                                    selectedStepSamples = listOf(data.steps, data.steps15, data.steps30, data.steps60)
                                        .mapIndexedNotNull { index, points ->
                                            points.minByOrNull { abs(it.timestamp - time) }?.let { index to it }
                                        }
                                    if (selectedStepSamples.isNotEmpty()) up.consume()
                                }
                            }
                            break
                        }
                    } while (true)
                }
            }
        )
        if (hasBasalLayer) {
            val basalLayer = rememberGraphLineLayer(
                lineProvider = LineCartesianLayer.LineProvider.series(basalLines),
                rangeProvider = basalRangeProvider,
                verticalAxisPosition = Axis.Position.Vertical.End,
                compact = simpleGraph
            )
            CartesianChartHost(
                chart = rememberCartesianChart(
                    primaryLayer, basalLayer,
                    startAxis = startAxis,
                    bottomAxis = bottomAxis, decorations = decorations, getXStep = { _, _, _ -> 1.0 },
                    marker = inspectMarker, markerVisibilityListener = inspect?.visibilityListener, markerController = markerController
                ),
                modelProducer = modelProducer,
                animationSpec = null,
                modifier = chartModifier,
                scrollState = scrollState, zoomState = zoomState
            )
        } else if (isDualAxis) {
            val secondaryLayer = rememberGraphLineLayer(
                lineProvider = LineCartesianLayer.LineProvider.series(secondaryAxisLines),
                rangeProvider = secondaryRangeProvider,
                verticalAxisPosition = Axis.Position.Vertical.End,
                compact = simpleGraph
            )
            CartesianChartHost(
                chart = rememberCartesianChart(
                    primaryLayer, secondaryLayer,
                    startAxis = startAxis,
                    bottomAxis = bottomAxis, decorations = decorations, getXStep = { _, _, _ -> 1.0 },
                    marker = inspectMarker, markerVisibilityListener = inspect?.visibilityListener, markerController = markerController
                ),
                modelProducer = modelProducer,
                animationSpec = null,
                modifier = chartModifier,
                scrollState = scrollState, zoomState = zoomState
            )
        } else {
            CartesianChartHost(
                chart = rememberCartesianChart(
                    primaryLayer,
                    startAxis = startAxis,
                    bottomAxis = bottomAxis, decorations = decorations, getXStep = { _, _, _ -> 1.0 },
                    marker = inspectMarker, markerVisibilityListener = inspect?.visibilityListener, markerController = markerController
                ),
                modelProducer = modelProducer,
                animationSpec = null,
                modifier = chartModifier,
                scrollState = scrollState, zoomState = zoomState
            )
        }
        if (insulinLabels.size == 12) {
            Row(modifier = Modifier.fillMaxWidth()) {
                insulinLabels.forEach { label ->
                    Text(
                        text = label,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * The labels and other decorations of [SecondaryGraphCompose], moved out of it unchanged (2026-11-19, per explicit request),
 * for the same reason as [dualAxisRangesFor]. Each `remember` works as it did inline: this is called once per
 * recomposition, always at the same place. Returns the decoration list the chart draws.
 */
@Composable
private fun rememberSecondaryGraphDecorations(
    viewModel: GraphViewModel,
    showSmbDoseLabels: Boolean,
    secondaryMarks: SecondaryMarks,
    treatmentData: TreatmentGraphData?,
    iobData: IobGraphData?,
    basalData: BasalGraphData?,
    basalSnapshot: BasalGraphData?,
    hasBasalLayer: Boolean,
    minTimestamp: Long,
    nowTimestamp: Long,
    masterZone: TimeZone?,
    seriesColors: SeriesColors,
    geometryHolder: ChartGeometryHolder?,
    cornerLabel: String?,
    renderReporter: Decoration,
    nowLine: Decoration,
    visibleRangeReporter: Decoration,
    inspectLine: Decoration?,
    stepsTapReporter: Decoration?,
    simpleGraph: Boolean,
): List<Decoration> {
    val dateUtil = LocalDateUtil.current
    val smbDoseFormatter = LocalDecimalFormatter.current
    val basalColor = AapsTheme.elementColors.tempBasal
    val acceColor = AapsTheme.generalColors.acceIsf
    val bgIsfColor = AapsTheme.generalColors.bgIsf
    val ppColor = AapsTheme.generalColors.ppIsf
    val duraColor = AapsTheme.generalColors.duraIsf
    val smbText = rememberTextMeasurer(cacheSize = LABEL_TEXT_CACHE_SIZE)
    val bgDots = if (showSmbDoseLabels || secondaryMarks == SecondaryMarks.NOTES) viewModel.bgReadingsFlow.collectAsStateWithLifecycle().value else emptyList()
    val smbStack = remember(showSmbDoseLabels, treatmentData, minTimestamp, bgDots, acceColor, bgIsfColor, ppColor, duraColor) {
        if (!showSmbDoseLabels) return@remember emptyList()
        val smbs = treatmentData?.boluses.orEmpty().filter { it.bolusType == BolusType.SMB && it.amount > 0.0 }
        val dots = bgDots
        val stack = smbStackIndex(smbs.map { it.timestamp })
        smbs.mapIndexed { index, smb ->
            val kind = dots.minByOrNull { abs(it.timestamp - smb.timestamp) }?.dominantIsf
            SmbStackItem(
                x = timestampToX(smb.timestamp, minTimestamp),
                label = smbDoseFormatter.to2Decimal(smb.amount),
                stackIndex = stack[index],
                color = when (kind) {
                    DominantIsf.ACCE -> acceColor
                    DominantIsf.BG   -> bgIsfColor
                    DominantIsf.PP   -> ppColor
                    DominantIsf.DURA -> duraColor
                    else             -> Color.White
                },
            )
        }
    }
    val smbLabelSize = rememberSmbLabelSize()
    val smbNumbers = remember(smbStack, smbText, smbLabelSize) {
        SmbStackLabels(smbStack, smbText, pinToBottom = true, stackStepFraction = 0.65f, labelSize = smbLabelSize)
    }
    // Actual basal (U/h step points), only collected for the SMB-totals graph. Used for the "b0.35" line above each total.
    val basalForTotals = if (secondaryMarks == SecondaryMarks.SMB_TOTALS) (basalSnapshot ?: viewModel.basalGraphFlow.collectAsStateWithLifecycle().value).actualBasal else emptyList()
    val smbTotals = remember(secondaryMarks, treatmentData, minTimestamp, smbText, basalForTotals, nowTimestamp) {
        if (secondaryMarks != SecondaryMarks.SMB_TOTALS) return@remember null
        val doses = treatmentData?.boluses.orEmpty().filter { it.amount > 0.0 }.map { it.timestamp to it.amount }
        val totals = smbTimedTotals(doses)
        val stack = smbStackIndex(totals.map { it.first }, windowMs = 30 * 60_000L)
        // 2026-10-08, per explicit request: the time of the last dose inside each total's 20-minute window.
        val lastDoseInWindow = totals.map { total -> doses.filter { it.first in (total.first - 20 * 60_000L)..total.first }.maxOfOrNull { it.first } }
        // 2026-10-07, per explicit request: a basal line. 2026-10-08: from the LAST dose of the PRECEDING stack to this total's own
        // time (up to now). 2026-10-24, per explicit request: also a label where basal drops to zero after a stack, the next
        // stack counts from that drop, and the first total counts from the last zero temp basal start (see totalsBasal).
        val basal = totalsBasal(basalForTotals, totals, lastDoseInWindow, nowTimestamp)
        val items = totals.mapIndexed { index, total ->
            val basalLine = basal.perTotal[index]?.let { "b" + smbDoseFormatter.to2Decimal(it) }
            SmbStackItem(
                x = timestampToX(total.first, minTimestamp),
                label = formatBolusLabel(total.second, smbDoseFormatter),
                stackIndex = stack[index],
                color = Color(0xFFFFFF00),
                subLabel = basalLine,
            )
        }
        // The drop-to-zero labels: the basal line only, in its light blue
        val dropItems = basal.drops.map { (time, units) ->
            SmbStackItem(x = timestampToX(time, minTimestamp), label = "b" + smbDoseFormatter.to2Decimal(units), stackIndex = 0, color = Color(0xFF64C8FF))
        }
        SmbStackLabels(items + dropItems, smbText, pinToBottom = true, stackStepFraction = 0.65f)
    }
    val noteMarks = remember(secondaryMarks, treatmentData, minTimestamp, bgDots, smbText, acceColor, bgIsfColor, ppColor, duraColor, masterZone) {
        if (secondaryMarks != SecondaryMarks.NOTES) return@remember emptyList()
        val notes = visibleCareNotes(
            // ANNOUNCEMENT included: care-portal announcements such as the Tier 3 UAM boost "B" are text labels on the
            // 3426 notes graph. They also stay as icons on the treatment belt.
            treatmentData?.therapyEvents.orEmpty().filter {
                it.eventType == TherapyEventType.GENERAL || it.eventType == TherapyEventType.GENERAL_WITH_DURATION ||
                    it.eventType == TherapyEventType.ANNOUNCEMENT
            }.map { it.timestamp to it.label }
        )
        var anchor = Long.MIN_VALUE
        val arrows = notes.map { note ->
            val first = anchor == Long.MIN_VALUE || note.first - anchor >= 25 * 60_000L
            if (first) anchor = note.first
            val kind = bgDots.minByOrNull { abs(it.timestamp - note.first) }
                ?.takeIf { abs(it.timestamp - note.first) <= 10 * 60_000L }
                ?.dominantIsf
            val color = when (kind) {
                DominantIsf.ACCE -> acceColor
                DominantIsf.BG -> bgIsfColor
                DominantIsf.PP -> ppColor
                DominantIsf.DURA -> duraColor
                else -> Color(0xFFFFFF00)
            }
            val clock = graphTimestamp(dateUtil, note.first, masterZone).replace(":", "")
            SmbStackItem(
                x = timestampToX(note.first, minTimestamp),
                label = if (first) clock else "",
                stackIndex = 0,
                color = color,
            )
        }
        val stack = smbStackIndex(notes.map { it.first }, windowMs = 25 * 60_000L)
        val texts = notes.mapIndexed { index, note ->
            SmbStackItem(
                x = timestampToX(note.first, minTimestamp),
                label = note.second,
                stackIndex = stack[index],
                color = arrows[index].color,
            )
        }
        listOf(
            NoteArrows(arrows, smbText),
            // 2026-10-21, per explicit request: the notes nearly touch. At half a line each covered half of the one below it,
            // and a full line (the text box includes space above and below the letters) left gaps. The SMB stacks above went
            // from 0.5 to 0.65 to match.
            SmbStackLabels(texts, smbText, pinToBottom = true, stackStepFraction = 0.75f),
        )
    }
    // One label per hour, counted back from now. The newest is drawn first, so it always shows.
    val iobPeaks = remember(iobData, nowTimestamp, simpleGraph) {
        if (simpleGraph) emptyList() else hourlyPeaks(iobData?.iob.orEmpty(), nowTimestamp)
    }
    val basalPeaks = remember(basalData, nowTimestamp, hasBasalLayer, simpleGraph) {
        // 2026-11-20, per explicit request: also every column above the profile basal
        if (hasBasalLayer && !simpleGraph) basalLabelPoints(basalData?.actualBasal.orEmpty(), basalData?.profileBasal.orEmpty(), nowTimestamp) else emptyList()
    }
    val peakLabels = remember(iobPeaks, basalPeaks, minTimestamp, smbText, seriesColors.iob, basalColor, basalData) {
        val basalTop = basalScaleTop(basalData)
        listOf(
            RecentPeakLabels(
                iobPeaks.map { PeakMark(timestampToX(it.timestamp, minTimestamp), it.value, smbDoseFormatter.to2Decimal(it.value)) },
                seriesColors.iob, smbText
            ),
            RecentPeakLabels(
                // At the column's own height on the basal scale; the text stays the real rate (2026-11-19)
                basalPeaks.map { PeakMark(timestampToX(it.timestamp, minTimestamp), -basalScaleHeight(it.value, basalTop), smbDoseFormatter.to2Decimal(it.value)) },
                basalColor, smbText, endAxis = true, pinToTop = true
            )
        )
    }
    val geometryReporter = rememberChartGeometryReporter(geometryHolder)
    val cornerLabelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurface)
    val cornerLabelMark = remember(cornerLabel, cornerLabelStyle, smbText) {
        cornerLabel?.let { PlotCornerLabelDecoration(it, cornerLabelStyle, smbText) }
    }
    val decorations = remember(renderReporter, nowLine, visibleRangeReporter, smbNumbers, smbTotals, noteMarks, peakLabels, inspectLine, geometryReporter, stepsTapReporter, cornerLabelMark) {
        listOf(renderReporter, nowLine, visibleRangeReporter, smbNumbers) + listOfNotNull(smbTotals) + noteMarks + peakLabels +
            listOfNotNull(inspectLine, geometryReporter, stepsTapReporter, cornerLabelMark)
    }
    return decorations
}

/**
 * The zero-aligned ranges of a dual-axis graph, see the comment where [SecondaryGraphCompose] calls it. Moved out of that
 * function unchanged (2026-11-19, per explicit request): Android does not compile a method past its instruction limit
 * ("Method exceeds compiler instruction limit: 19794"), so the graph ran slowly, uncompiled.
 */
private fun dualAxisRangesFor(
    isDualAxis: Boolean,
    hasBasalLayer: Boolean,
    primaryYValues: List<Double>,
    processedSecondary: List<Pair<Double, Double>>,
    scaleMinX: Double?,
    scaleMaxX: Double?,
    primaryType: SeriesType,
    secondaryType: SeriesType?,
): AlignedRanges? {
    if (!isDualAxis || hasBasalLayer) return null
    val secondaryY = windowedY(processedSecondary, scaleMinX, scaleMaxX)
    if (primaryYValues.isEmpty() || secondaryY.isEmpty()) return null

    // An ISF line keeps the UK scale (1.0 in the middle, the peak at the top). An IOB
    // threshold line keeps zero in the middle. The other series keeps its own numbers.
    val primaryIsIsf = primaryType in AUTO_ISF_SERIES_TYPES
    val secondaryIsIsf = secondaryType in AUTO_ISF_SERIES_TYPES
    val primaryIsTh = primaryType == SeriesType.IOB_TH
    val secondaryIsTh = secondaryType == SeriesType.IOB_TH
    if (primaryIsIsf || secondaryIsIsf || primaryIsTh || secondaryIsTh) {
        val left = when {
            primaryIsIsf -> isfAxis(primaryYValues.max())
            primaryIsTh  -> iobThAxis(primaryYValues.min(), primaryYValues.max())
            else         -> null
        }
        val right = when {
            secondaryIsIsf -> isfAxis(secondaryY.max())
            secondaryIsTh  -> iobThAxis(secondaryY.min(), secondaryY.max())
            else           -> null
        }
        return AlignedRanges(
            left?.min ?: primaryYValues.min(),
            left?.max ?: primaryYValues.max(),
            right?.min ?: secondaryY.min(),
            right?.max ?: secondaryY.max()
        )
    }

    val primaryIsPivot = primaryType == SeriesType.SENSITIVITY || primaryType == SeriesType.DEV_SLOPE
    val secondaryIsPivot = secondaryType == SeriesType.SENSITIVITY || secondaryType == SeriesType.DEV_SLOPE
    if (primaryIsPivot != secondaryIsPivot) {
        // Exactly one side is pivot-centered (SENS/DEV_SLOPE), the other zero-floor-style
        // (e.g. COB, BGI) — see [pivotZeroFloorPairing] for how each side's range is built.
        val isSensPivot = primaryType == SeriesType.SENSITIVITY || secondaryType == SeriesType.SENSITIVITY
        val pivot = if (isSensPivot) 100.0 else 0.0
        val pivotMinDeviation = if (isSensPivot) SENS_MIN_DEVIATION else 0.0
        val pivotTickCount = if (isSensPivot) SENS_PIVOT_TICK_COUNT else SECONDARY_GRAPH_TICK_COUNT
        return if (primaryIsPivot) {
            val pairing = pivotZeroFloorPairing(primaryYValues, secondaryY, pivot, pivotMinDeviation, pivotTickCount)
            // Primary is the pivot itself here — its own axis is fully meaningful in both
            // directions, no label clamping needed.
            AlignedRanges(pairing.pivotNice.min, pairing.pivotNice.max, -pairing.zeroFloorHalf, pairing.zeroFloorHalf)
        } else {
            val pairing = pivotZeroFloorPairing(secondaryY, primaryYValues, pivot, pivotMinDeviation, pivotTickCount)
            // Primary is the zero-floor side, pushed into a symmetric container purely to
            // align its zero with the pivot's center — its own real floor (e.g. 0 for COB)
            // must still be the lowest label shown, or its axis reads as if COB/BGI/etc. can
            // go negative when it can't.
            AlignedRanges(-pairing.zeroFloorHalf, pairing.zeroFloorHalf, pairing.pivotNice.min, pairing.pivotNice.max, primaryLabelFloor = pairing.zeroFloorMin)
        }
    }
    if (primaryIsPivot || secondaryIsPivot) {
        // Both sides pivot-centered (SENS + DEV_SLOPE together — unusual but possible): keep
        // the existing pivot-aware zero alignment, both are symmetric around their own pivot
        // anyway so the old mechanism is adequate here.
        val primaryPivot = if (primaryType == SeriesType.SENSITIVITY) 100.0 else 0.0
        val secondaryPivot = if (secondaryType == SeriesType.SENSITIVITY) 100.0 else 0.0
        return alignZeros(primaryYValues.min(), primaryYValues.max(), secondaryY.min(), secondaryY.max(), primaryPivot, secondaryPivot)
    }

    // Neither series is pivot-centered (e.g. COB + VAR_SENSITIVITY, or BGI + STEPS): primary
    // stays nice-scaled and zero-floored, secondary stays raw. Each series' own "negative
    // fraction" is computed independently — primary from its nice bounds, secondary from its
    // raw bounds — and the shared target is their average, so neither curve's height dominates
    // the compromise. Each axis is then widened just enough to hit that shared fraction,
    // anchored at whichever of its own real/nice bounds avoids clipping (see
    // fractionAlignedRange / fractionAlignedNiceRange) so nothing is ever clipped.
    val primaryNice = zeroFloorNiceRange(primaryYValues.min(), primaryYValues.max().coerceAtLeast(0.1), SECONDARY_GRAPH_TICK_COUNT)
    val primaryFraction = if (primaryNice.max > primaryNice.min) -primaryNice.min / (primaryNice.max - primaryNice.min) else 0.0

    val secondaryMax = secondaryY.max().coerceAtLeast(0.1)
    val secondaryFraction = if (secondaryY.min() < 0.0) -secondaryY.min() / (secondaryMax - secondaryY.min()) else 0.0

    val sharedFraction = (primaryFraction + secondaryFraction) / 2.0

    val (aMin, aMax) = fractionAlignedNiceRange(primaryNice.min, primaryNice.max, sharedFraction)
    val (bMin, bMax) = fractionAlignedRange(secondaryY.min(), secondaryMax, sharedFraction)
    // primaryNice.min is primary's own real floor (0 unless it has a genuine negative sliver);
    // aMin can be pushed below that purely to align zero with secondary — clamp labels back to
    // primary's own floor so its axis never shows a fake negative tick.
    return AlignedRanges(aMin, aMax, bMin, bMax, primaryLabelFloor = primaryNice.min)
}

/** The line styles of the [SecondaryGraphCompose] layers, built by [rememberSecondaryGraphLines]. */
private class SecondaryGraphLines(val lines: List<LineCartesianLayer.Line>, val basalLines: List<LineCartesianLayer.Line>)

/**
 * The line styles of [SecondaryGraphCompose], moved out of it unchanged (2026-11-19, per explicit request), for the same
 * reason as [dualAxisRangesFor].
 */
@Composable
private fun rememberSecondaryGraphLines(
    primarySeries: List<PrimarySeriesSpec>,
    seriesColors: SeriesColors,
    normalizerLine: LineCartesianLayer.Line,
): SecondaryGraphLines {
    val iobLineStyle = rememberIobLineStyles()
    val cobLineStyle = rememberCobLineStyles()

    val smbDoseFormatter = LocalDecimalFormatter.current
    val smbDoseColor = AapsTheme.elementColors.insulin
    val smbDoseLine = remember(smbDoseColor, smbDoseFormatter) {
        LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
            areaFill = null,
            pointProvider = LineCartesianLayer.PointProvider.single(
                LineCartesianLayer.Point(component = ShapeComponent(fill = Fill(smbDoseColor), shape = TriangleShape), size = 10.dp)
            ),
            dataLabel = TextComponent(textStyle = TextStyle(color = Color.White, fontSize = 10.sp)),
            dataLabelPosition = Position.Vertical.Top,
            dataLabelValueFormatter = CartesianValueFormatter { _, value, _ -> formatBolusLabel(value, smbDoseFormatter) }
        )
    }

    // The normalizer comes first, here and in the model below (upstream #5376, ported 2026-10-27). Vico pairs lines and
    // series by index, and when the series of this graph change it draws the new lines with the old model until the new
    // model is built. With the normalizer at index 0 it is still paired with itself then, so the point spacing stays the
    // same as in the other graphs. When it came last, the spacing shrank for that moment, Vico cut the scroll down to the
    // new end, and the graph stayed shifted sideways.
    val lines = remember(primarySeries, seriesColors, iobLineStyle, cobLineStyle, normalizerLine, smbDoseLine) {
        buildList {
            add(normalizerLine)
            for (spec in primarySeries) {
                add(
                    when (val slot = spec.slot) {
                        is SeriesSlot.DeviationLine -> createColumnLine(deviationColor(slot.type))
                        SeriesSlot.IobLine          -> iobLineStyle.iobLine
                        SeriesSlot.SmallSmb         -> iobLineStyle.smallSmbLine
                        SeriesSlot.MediumSmb        -> iobLineStyle.mediumSmbLine
                        SeriesSlot.LargeSmb         -> iobLineStyle.largeSmbLine
                        SeriesSlot.NormalBolus      -> iobLineStyle.bolusLine
                        SeriesSlot.ExtBolus         -> iobLineStyle.extBolusLine
                        SeriesSlot.CobLine          -> cobLineStyle.cobLine
                        SeriesSlot.FailoverDots     -> cobLineStyle.failoverDotsLine
                        SeriesSlot.CarbsMarker      -> cobLineStyle.carbsLine
                        SeriesSlot.SmbDoseLabel     -> smbDoseLine
                        SeriesSlot.DevSlopeMin      -> createDevSlopeMinLine()
                        SeriesSlot.ActivityOverlay  -> createSeriesLine(SeriesType.ACTIVITY, seriesColors)
                        SeriesSlot.SmbDelivery      -> bottomHalfLine(SMB_DELIVERY_COLOR)
                        SeriesSlot.AcceWeight       -> bottomHalfLine(seriesColors.acceIsf)
                        SeriesSlot.PpWeight         -> bottomHalfLine(seriesColors.ppIsf)
                        is SeriesSlot.SimpleLine    -> createSeriesLine(slot.type, seriesColors)
                        is SeriesSlot.StepsLine     -> createStepsLine(slot.index)
                    }
                )
            }
        }
    }

    // Basal layer line styles — same as BG graph (profile dashed, actual solid with fill)
    val basalColor = AapsTheme.elementColors.tempBasal
    val basalProfileLine = remember(basalColor) {
        LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(basalColor)),
            stroke = LineCartesianLayer.LineStroke.Dashed(
                thickness = 1.dp,
                cap = StrokeCap.Round,
                dashLength = 1.dp,
                gapLength = 2.dp
            ),
            areaFill = null,
            interpolator = Square
        )
    }
    val basalActualLine = remember(basalColor) {
        LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(basalColor)),
            stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 1.dp),
            areaFill = LineCartesianLayer.AreaFill.single(Fill(basalColor.copy(alpha = 0.3f))),
            interpolator = Square
        )
    }
    val acceColor = AapsTheme.generalColors.acceIsf
    val bgIsfColor = AapsTheme.generalColors.bgIsf
    val ppColor = AapsTheme.generalColors.ppIsf
    val duraColor = AapsTheme.generalColors.duraIsf
    fun coloredBasal(color: Color) = LineCartesianLayer.Line(
        fill = LineCartesianLayer.LineFill.single(Fill(color)),
        stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 1.dp),
        areaFill = LineCartesianLayer.AreaFill.single(Fill(color.copy(alpha = 0.7f))),
        interpolator = Square
    )
    val acceBasalLine = remember(acceColor) { coloredBasal(acceColor) }
    val bgBasalLine = remember(bgIsfColor) { coloredBasal(bgIsfColor) }
    val ppBasalLine = remember(ppColor) { coloredBasal(ppColor) }
    val duraBasalLine = remember(duraColor) { coloredBasal(duraColor) }
    val basalLines = remember(basalActualLine, basalProfileLine, acceBasalLine, bgBasalLine, ppBasalLine, duraBasalLine) {
        listOf(basalActualLine, basalProfileLine, acceBasalLine, bgBasalLine, ppBasalLine, duraBasalLine)
    }
    return SecondaryGraphLines(lines, basalLines)
}

private fun insulinLabelsFor(samples: List<GraphDataPoint>, start: Long, end: Long): List<String> {
    val span = end - start
    if (span <= 0L) return emptyList()
    val totals = DoubleArray(12)
    for (sample in samples) {
        if (sample.timestamp < start || sample.timestamp >= end) continue
        val slot = ((sample.timestamp - start) * 12 / span).toInt().coerceIn(0, 11)
        totals[slot] += sample.value
    }
    return totals.map { insulinTotalLabel(it) }
}

private fun insulinTotalLabel(value: Double): String {
    val hundredths = round(value * 100.0).toInt()
    val sign = if (hundredths < 0) "-" else ""
    val absHundredths = abs(hundredths)
    val text = "$sign${absHundredths / 100}.${(absHundredths % 100).toString().padStart(2, '0')}"
    return when {
        text == "0.00" || text == "-0.00" -> "0"
        text.startsWith("0.") -> text.drop(1)
        text.startsWith("-0.") -> "-" + text.drop(2)
        else -> text
    }
}

// =========================================================================
// Series slot identifiers (for matching line styles to data series)
// =========================================================================

/** One primary-layer series: its x/y data plus the slot that selects its line style. */
private class PrimarySeriesSpec(val x: List<Double>, val y: List<Double>, val slot: SeriesSlot)

private sealed class SeriesSlot {
    data class DeviationLine(val type: DeviationType) : SeriesSlot()
    data object IobLine : SeriesSlot()
    data object SmallSmb : SeriesSlot()
    data object MediumSmb : SeriesSlot()
    data object LargeSmb : SeriesSlot()
    data object NormalBolus : SeriesSlot()
    data object ExtBolus : SeriesSlot()
    data object CobLine : SeriesSlot()
    data object FailoverDots : SeriesSlot()
    data object CarbsMarker : SeriesSlot()
    data object SmbDoseLabel : SeriesSlot()
    data class SimpleLine(val type: SeriesType) : SeriesSlot()
    /** One of the step count lines: 0 = S5, 1 = S15, 2 = S30, 3 = S60. */
    data class StepsLine(val index: Int) : SeriesSlot()
    data object DevSlopeMin : SeriesSlot()
    data object ActivityOverlay : SeriesSlot()
    data object SmbDelivery : SeriesSlot()
    data object AcceWeight : SeriesSlot()
    data object PpWeight : SeriesSlot()
}

private class BottomHalfRaw(
    val smb: List<Pair<Double, Double>>,
    val acce: List<Pair<Double, Double>>,
    val pp: List<Pair<Double, Double>>,
)

internal val SMB_DELIVERY_COLOR = Color(0xFFFF9800)

/** The SMB / acce weight / pp weight lines moved to the Graph 5 top band. Set true to bring them back on the IOB threshold graph. */
private const val SHOW_BOTTOM_HALF_LINES_ON_IOB_TH_GRAPH = false

private fun bottomHalfLine(color: Color): LineCartesianLayer.Line =
    LineCartesianLayer.Line(
        fill = LineCartesianLayer.LineFill.single(Fill(color)),
        stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 1.5.dp),
        areaFill = null
    )

/** Map the three readings onto the bottom half of the IOB threshold axis that [axisSource] uses. */
private fun bottomHalfSpecs(
    raw: BottomHalfRaw,
    axisSource: List<Pair<Double, Double>>,
    minX: Double?,
    maxX: Double?,
): List<PrimarySeriesSpec> {
    val axisMin = -iobThPeak(windowedY(axisSource, minX, maxX))
    return buildList {
        fun add(points: List<Pair<Double, Double>>, scaleMax: Double, slot: SeriesSlot) {
            if (points.size < 2) return
            add(
                PrimarySeriesSpec(
                    points.map { it.first },
                    points.map { bottomHalfY(it.second, scaleMax, axisMin) },
                    slot
                )
            )
        }
        add(raw.smb, SMB_DELIVERY_SCALE_MAX, SeriesSlot.SmbDelivery)
        add(raw.acce, ACCE_WEIGHT_SCALE_MAX, SeriesSlot.AcceWeight)
        add(raw.pp, PP_WEIGHT_SCALE_MAX, SeriesSlot.PpWeight)
    }
}

// =========================================================================
// Data processing helpers
// =========================================================================

/**
 * The settled window widened by one screen-width on each side (2026-11-12, per explicit request; the basal scale had the
 * same until 16 Nov). The axis is only refitted after a scroll settles, so a scroll of up to one screen then meets no
 * value outside the scale already set. Null in, null out.
 */
internal fun lookAheadRange(minX: Double?, maxX: Double?): Pair<Double?, Double?> {
    if (minX == null || maxX == null) return minX to maxX
    val width = (maxX - minX).coerceAtLeast(0.0)
    return (minX - width) to (maxX + width)
}

/**
 * Y-values of [points] restricted to [visibleMinX]..[visibleMaxX], falling back to the full
 * (unwindowed) values when the visible window currently has no points (e.g. scrolled into a
 * future gap with no data).
 */
internal fun windowedY(points: List<Pair<Double, Double>>, visibleMinX: Double?, visibleMaxX: Double?): List<Double> {
    fun inWindow(x: Double) = visibleMinX == null || visibleMaxX == null || x in visibleMinX..visibleMaxX
    return points.filter { inWindow(it.first) }.map { it.second }.ifEmpty { points.map { it.second } }
}

/**
 * Value in effect at [x] for a sparse change-point-only step series — [points] only stores a new
 * entry when the value changes (see `rebuildBasalGraph`), so a narrow zoom window can contain zero
 * literal points even though the series has a well-defined value throughout it. The value actually
 * in effect at any [x] is whatever the most recent point at-or-before [x] holds (falls back to the
 * first point if [x] precedes all of them).
 */
internal fun stepValueAt(points: List<Pair<Double, Double>>, x: Double): Double? =
    points.lastOrNull { it.first <= x }?.second ?: points.firstOrNull()?.second

/**
 * Axis values of the IOB and steps graphs (2026-11-21, per explicit request): [recentValues] (the last 6 hours up to now) instead
 * of [dayValues] (the loaded 24 hours), but for IOB ([onlyAbove] = 1.5 U) only when the 24-hour top is over that. With no recent
 * values the 24 hours are kept.
 */
internal fun nearlyFixedAxisValues(dayValues: List<Double>, recentValues: List<Double>, onlyAbove: Double?): List<Double> = when {
    recentValues.isEmpty()                                                -> dayValues
    onlyAbove != null && (dayValues.maxOrNull() ?: 0.0) <= onlyAbove      -> dayValues
    else                                                                  -> recentValues
}

/**
 * Union of y-values across all primary-layer series (IOB, COB, simple series, DevSlope-min,
 * deviation lines), restricted to [visibleMinX]..[visibleMaxX]. Falls back to the full
 * (unwindowed) union when the visible window currently has no points across ANY of these series
 * (e.g. scrolled into a future gap with no data) — the union is computed first, then the fallback
 * applies to the whole set, so windowed points from one series are never mixed with unwindowed
 * points from another.
 *
 * [processedDeviationLines] stores y-values per type without paired x, so pairs are reconstituted
 * by zipping each type's y-array against the shared allX before filtering.
 */
internal fun windowedPrimaryY(
    visibleMinX: Double?,
    visibleMaxX: Double?,
    processedIob: List<Pair<Double, Double>>,
    processedCobY: List<Pair<Double, Double>>,
    processedCarbs: List<Pair<Double, Double>>,
    processedSimpleSeries: List<Pair<SeriesType, List<Pair<Double, Double>>>>,
    processedDevSlopeMin: List<Pair<Double, Double>>,
    processedDeviationLines: ProcessedDeviationLines?
): List<Double> {
    fun inWindow(x: Double) = visibleMinX == null || visibleMaxX == null || x in visibleMinX..visibleMaxX
    fun deviationY(filterToWindow: Boolean): List<Double> =
        processedDeviationLines?.let { lines ->
            lines.series.values.flatMap { ys ->
                lines.allX.zip(ys)
                    .filter { (x, _) -> !filterToWindow || inWindow(x) }
                    .map { it.second }
            }
        } ?: emptyList()

    val windowed = buildList {
        addAll(processedIob.filter { inWindow(it.first) }.map { it.second })
        addAll(processedCobY.filter { inWindow(it.first) }.map { it.second })
        addAll(processedCarbs.filter { inWindow(it.first) }.map { it.second })
        for ((_, pts) in processedSimpleSeries) addAll(pts.filter { inWindow(it.first) }.map { it.second })
        addAll(processedDevSlopeMin.filter { inWindow(it.first) }.map { it.second })
        addAll(deviationY(filterToWindow = true))
    }
    return windowed.ifEmpty {
        buildList {
            addAll(processedIob.map { it.second })
            addAll(processedCobY.map { it.second })
            addAll(processedCarbs.map { it.second })
            for ((_, pts) in processedSimpleSeries) addAll(pts.map { it.second })
            addAll(processedDevSlopeMin.map { it.second })
            addAll(deviationY(filterToWindow = false))
        }
    }
}

@Suppress("SameParameterValue")
private fun processPoints(points: List<GraphDataPoint>, minTimestamp: Long, minX: Double, maxX: Double): List<Pair<Double, Double>> {
    val pts = points.map { timestampToX(it.timestamp, minTimestamp) to it.value }
    return filterToRange(pts, minX, maxX)
}

/**
 * [processPoints] for a step series that has to reach the right edge of the axis.
 *
 * A step series stores a point only where the value changes (see `rebuildBasalGraph`), plus one
 * closing point at the end of the range it was built for. That closing point is the only thing that
 * carries the line from the last change to the edge, and it is regularly **outside** [maxX]:
 * `OverviewDataCacheImpl.graphEndTime` ends the basal at the newest prediction time, while the axis
 * ends at `TimeRange.toTime` whenever the predictions overlay is off. [filterToRange] then drops it
 * and the line simply stops at the last change - up to an hour short of the edge, because
 * `OverviewData.toTime` is the current time rounded **up** to a whole hour.
 *
 * So the last point is clamped to [maxX] instead of dropped, carrying the value that
 * [stepValueAt] says is in effect there. That is correct however far the producer overshoots, and
 * it cannot fall out of step with the axis again: the producer's end is always at or past [maxX]
 * (equal to it when predictions are on), never before it.
 *
 * Only for step series. On a sampled line (IOB, COB, activity) the same clamp would invent a
 * reading that was never taken.
 */
internal fun processStepPoints(points: List<GraphDataPoint>, minTimestamp: Long, minX: Double, maxX: Double): List<Pair<Double, Double>> {
    val pts = points.map { timestampToX(it.timestamp, minTimestamp) to it.value }.sortedBy { it.first }
    val inRange = filterToRange(pts, minX, maxX)
    if (inRange.isEmpty() || inRange.last().first >= maxX) return inRange
    val edgeValue = stepValueAt(pts, maxX) ?: return inRange
    return inRange + (maxX to edgeValue)
}

/**
 * Process IOB treatment overlays: split SMBs by size, extract boluses and extended boluses.
 * An SMB is sized like a treatment marker ([tierOf]) against the largest SMB of the loaded range,
 * a manual bolus against the largest manual bolus (see [ProcessedIobOverlays.maxManualBolus]).
 */
@Suppress("SameParameterValue")
internal fun processIobOverlays(data: TreatmentGraphData, minTimestamp: Long, minX: Double, maxX: Double): ProcessedIobOverlays {
    // SMBs of the loaded range, not only the visible window: a marker must not change size while the graph is scrolled
    val smbs = data.boluses.filter { it.bolusType == BolusType.SMB && timestampToX(it.timestamp, minTimestamp) in minX..maxX }
    // SMBs stand on the zero line, so the size cannot come from the y of the point: one series per size
    val smbAmounts = smbs.map { it.amount }
    val smbsByTier = smbs.groupBy({ tierOf(it.amount, smbAmounts) }) { timestampToX(it.timestamp, minTimestamp) to 0.0 }
    val smallSmbs = smbsByTier[MarkerTier.SMALL].orEmpty()
    val mediumSmbs = smbsByTier[MarkerTier.MEDIUM].orEmpty()
    val largeSmbs = smbsByTier[MarkerTier.LARGE].orEmpty()

    val normalBoluses = data.boluses.filter { it.bolusType == BolusType.NORMAL }
    val bolusFiltered = if (normalBoluses.isNotEmpty()) {
        filterToRange(normalBoluses.map { timestampToX(it.timestamp, minTimestamp) to it.amount }, minX, maxX)
    } else emptyList()

    val extBoluses = data.extendedBoluses.mapNotNull { eb ->
        val startX = timestampToX(eb.timestamp, minTimestamp)
        val endX = timestampToX(eb.timestamp + eb.duration, minTimestamp)
        if (endX < minX || startX > maxX) return@mapNotNull null
        val clampedStart = startX.coerceIn(minX, maxX)
        val clampedEnd = endX.coerceIn(minX, maxX)
        if (clampedStart == clampedEnd) return@mapNotNull null
        Triple(clampedStart, clampedEnd, eb.amount)
    }

    return ProcessedIobOverlays(
        filterToRange(smallSmbs, minX, maxX),
        filterToRange(mediumSmbs, minX, maxX),
        filterToRange(largeSmbs, minX, maxX),
        bolusFiltered, extBoluses
    )
}

internal data class ProcessedIobOverlays(
    val smallSmbs: List<Pair<Double, Double>>,
    val mediumSmbs: List<Pair<Double, Double>>,
    val largeSmbs: List<Pair<Double, Double>>,
    /** (x, amount) of each manual bolus, drawn at its amount and sized by it, see [TieredPointProvider]. */
    val normalBoluses: List<Pair<Double, Double>>,
    val extBoluses: List<Triple<Double, Double, Double>>
) {

    /** The largest manual bolus of the loaded range, which the sizes of the manual bolus markers are measured against. */
    val maxManualBolus: Double? get() = normalBoluses.maxOfOrNull { it.second }

    companion object {

        val EMPTY = ProcessedIobOverlays(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    }
}

// =========================================================================
// Line styles
// =========================================================================

/** Color map for simple line series */
data class SeriesColors(
    val iob: Color,
    val absIob: Color,
    val cob: Color,
    val bgi: Color,
    val deviations: Color,
    val sensitivity: Color,
    val varSensitivity: Color,
    val devSlope: Color,
    val heartRate: Color,
    val steps: Color,
    val activity: Color,
    val acceIsf: Color,
    val bgIsf: Color,
    val ppIsf: Color,
    val duraIsf: Color,
    val finalIsf: Color,
    val iobTh: Color
) {

    fun colorFor(type: SeriesType): Color = when (type) {
        SeriesType.IOB             -> iob
        SeriesType.ABS_IOB         -> absIob
        SeriesType.COB             -> cob
        SeriesType.BGI             -> bgi
        SeriesType.DEVIATIONS      -> deviations
        SeriesType.SENSITIVITY     -> sensitivity
        SeriesType.VAR_SENSITIVITY -> varSensitivity
        SeriesType.DEV_SLOPE       -> devSlope
        SeriesType.HEART_RATE      -> heartRate
        SeriesType.STEPS           -> steps
        SeriesType.ACTIVITY        -> activity
        SeriesType.PREDICTIONS     -> activity // unused — PREDICTIONS is a BG overlay flag, not a secondary series
        SeriesType.RAW_BG          -> Color(0xFFFF0000)
        SeriesType.UKF_BG          -> Color(0xFF4FC3F7)
        SeriesType.ACCE_ISF        -> acceIsf
        SeriesType.BG_ISF          -> bgIsf
        SeriesType.PP_ISF          -> ppIsf
        SeriesType.DURA_ISF        -> duraIsf
        SeriesType.FINAL_ISF       -> finalIsf
        SeriesType.IOB_TH          -> iobTh
        SeriesType.BG_PARABOLA     -> Color(0xFFFF00FF) // unused here: a BG graph overlay, not a lower graph series
    }
}

@Composable
fun rememberSeriesColors(): SeriesColors {
    val general = AapsTheme.generalColors
    val iobColor = general.iobPrediction
    val cobColor = general.cobPrediction
    val onSurface = MaterialTheme.colorScheme.onSurface
    return remember(iobColor, cobColor, onSurface, general.acceIsf, general.bgIsf, general.ppIsf, general.duraIsf, general.finalIsf) {
        SeriesColors(
            iob = iobColor,                         // #1e88e5 blue (matches @color/iob)
            absIob = iobColor,                      // same blue as IOB
            cob = cobColor,                         // #FB8C00 orange (matches @color/cob)
            bgi = Color(0xFF00EEEE),                // cyan (matches @color/bgi)
            deviations = Color(0xFF00EEEE),         // cyan (matches @color/bgi — legacy uses per-type colors)
            sensitivity = onSurface,                // #000000 light / #FFFFFF dark (matches @color/ratio)
            varSensitivity = onSurface,             // same as sensitivity
            devSlope = Color(0xFFFFFF00),            // yellow (matches @color/devSlopePos)
            heartRate = Color(0xFFFFFF66),           // pale yellow (matches @color/heartRate #FFFFFF66)
            steps = Color(0xFF66FFB8),              // mint green (matches @color/steps)
            activity = Color(0xFFD3F166),           // lime green (matches @color/activity)
            acceIsf = general.acceIsf,
            bgIsf = general.bgIsf,
            ppIsf = general.ppIsf,
            duraIsf = general.duraIsf,
            finalIsf = general.finalIsf,
            iobTh = Color(0xFF00FFFF)
        )
    }
}

/**
 * Step count line colours, S5, S15, S30, S60 (2026-10-19): four clearly different colours, so the lines can be told
 * apart. S5 keeps the usual steps colour. The legend above the graph uses the same list.
 */
internal val STEPS_LINE_COLORS = listOf(
    Color(0xFF66FFB8),   // S5  mint green (matches @color/steps)
    Color(0xFFFFD600),   // S15 yellow
    Color(0xFFFF6D00),   // S30 deep orange
    Color(0xFFFF4081)    // S60 pink
)

/** Step count lines: S5 a little thicker, each line in its own colour from [STEPS_LINE_COLORS]. */
private fun createStepsLine(index: Int): LineCartesianLayer.Line {
    return LineCartesianLayer.Line(
        fill = LineCartesianLayer.LineFill.single(Fill(STEPS_LINE_COLORS[index.coerceIn(0, STEPS_LINE_COLORS.lastIndex)])),
        stroke = LineCartesianLayer.LineStroke.Continuous(thickness = if (index == 0) 2.dp else 1.5.dp),
        areaFill = null
    )
}

/** DevSlope min line — magenta, no fill (matches @color/devSlopeNeg #FF00FF) */
private fun createDevSlopeMinLine(): LineCartesianLayer.Line {
    return LineCartesianLayer.Line(
        fill = LineCartesianLayer.LineFill.single(Fill(Color(0xFFFF00FF))),
        areaFill = null
    )
}

/** Create a line style for a given series type, matching legacy rendering */
fun createSeriesLine(type: SeriesType, colors: SeriesColors): LineCartesianLayer.Line {
    val color = colors.colorFor(type)
    return when (type) {
        // Step function with area fill (like IOB)
        SeriesType.ABS_IOB                                                       -> LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            areaFill = LineCartesianLayer.AreaFill.single(
                Fill(Brush.verticalGradient(listOf(color.copy(alpha = 0.3f), Color.Transparent)))
            ),
            interpolator = Square
        )
        SeriesType.FINAL_ISF -> LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 2.dp),
            areaFill = null
        )
        // Dashed, same weight as the UK IOB threshold line.
        SeriesType.IOB_TH -> LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            stroke = LineCartesianLayer.LineStroke.Dashed(
                thickness = 1.5.dp,
                cap = StrokeCap.Round,
                dashLength = 2.dp,
                gapLength = 2.dp
            ),
            areaFill = null
        )
        // Line only, no fill. The four factors are thinner than the final line (UK uses 3 px and 8 px).
        SeriesType.DEV_SLOPE, SeriesType.SENSITIVITY, SeriesType.VAR_SENSITIVITY,
        SeriesType.ACCE_ISF, SeriesType.BG_ISF, SeriesType.PP_ISF, SeriesType.DURA_ISF -> LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 1.5.dp),
            areaFill = null
        )
        // Thin curved line, no fill, one per stretch of readings
        SeriesType.HEART_RATE                                                    -> LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 1.5.dp),
            areaFill = null,
            interpolator = LineCartesianLayer.Interpolator.cubic()
        )
        // Default: smooth line with gradient area fill
        else                                                                     -> LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            areaFill = LineCartesianLayer.AreaFill.single(
                Fill(Brush.verticalGradient(listOf(color.copy(alpha = 0.3f), Color.Transparent)))
            )
        )
    }
}

// =========================================================================
// IOB line styles (bolus markers)
// =========================================================================

data class IobLineStyles(
    val iobLine: LineCartesianLayer.Line,
    val smallSmbLine: LineCartesianLayer.Line,
    val mediumSmbLine: LineCartesianLayer.Line,
    val largeSmbLine: LineCartesianLayer.Line,
    val bolusLine: LineCartesianLayer.Line,
    val extBolusLine: LineCartesianLayer.Line
)

@Composable
fun rememberIobLineStyles(): IobLineStyles {
    val iobColor = AapsTheme.generalColors.iobPrediction
    val smbColor = AapsTheme.elementColors.insulin
    val extBolusColor = AapsTheme.elementColors.extendedBolus
    val decimalFormatter = LocalDecimalFormatter.current

    val bolusLabelComponent = remember(smbColor) {
        TextComponent(textStyle = TextStyle(color = smbColor, fontSize = 16.sp))
    }
    val bolusValueFormatter = remember {
        CartesianValueFormatter { _, value, _ -> formatBolusLabel(value, decimalFormatter) }
    }
    val extBolusLabelComponent = remember(extBolusColor) {
        TextComponent(textStyle = TextStyle(color = extBolusColor, fontSize = 16.sp))
    }
    val extBolusValueFormatter = remember {
        CartesianValueFormatter { _, value, _ -> formatBolusLabel(value, decimalFormatter) }
    }

    return remember(iobColor, smbColor, extBolusColor, bolusLabelComponent, bolusValueFormatter, extBolusLabelComponent, extBolusValueFormatter) {
        IobLineStyles(
            iobLine = LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(iobColor)),
                areaFill = LineCartesianLayer.AreaFill.single(
                    Fill(Brush.verticalGradient(listOf(iobColor.copy(alpha = 1f), Color.Transparent)))
                ),
                interpolator = Square
            ),
            smallSmbLine = LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
                areaFill = null,
                pointProvider = LineCartesianLayer.PointProvider.single(
                    LineCartesianLayer.Point(component = ShapeComponent(fill = Fill(smbColor), shape = TriangleShape), size = 10.dp)
                )
            ),
            mediumSmbLine = LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
                areaFill = null,
                pointProvider = LineCartesianLayer.PointProvider.single(
                    LineCartesianLayer.Point(component = ShapeComponent(fill = Fill(smbColor), shape = TriangleShape), size = 16.dp)
                )
            ),
            largeSmbLine = LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
                areaFill = null,
                pointProvider = LineCartesianLayer.PointProvider.single(
                    LineCartesianLayer.Point(component = ShapeComponent(fill = Fill(smbColor), shape = TriangleShape), size = 22.dp)
                )
            ),
            // A manual bolus points down, with its tip on its amount, the same as on the BG graph. SMBs
            // point up, so a manual bolus among them still reads as one. Sized as on the BG graph
            bolusLine = LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
                areaFill = null,
                pointProvider = TieredPointProvider(InvertedTriangleShape, smbColor, MAX_MANUAL_BOLUS_KEY),
                dataLabel = bolusLabelComponent,
                dataLabelPosition = Position.Vertical.Top,
                dataLabelValueFormatter = bolusValueFormatter
            ),
            extBolusLine = LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(extBolusColor)),
                areaFill = null,
                dataLabel = extBolusLabelComponent,
                dataLabelPosition = Position.Vertical.Top,
                dataLabelValueFormatter = extBolusValueFormatter
            )
        )
    }
}

// =========================================================================
// COB line styles (carbs markers)
// =========================================================================

data class CobLineStyles(
    val cobLine: LineCartesianLayer.Line,
    val failoverDotsLine: LineCartesianLayer.Line,
    val carbsLine: LineCartesianLayer.Line
)

@Composable
fun rememberCobLineStyles(): CobLineStyles {
    val cobColor = AapsTheme.generalColors.cobPrediction
    val carbsColor = AapsTheme.elementColors.carbs
    val decimalFormatter = LocalDecimalFormatter.current

    val carbsLabelComponent = remember(carbsColor) {
        TextComponent(textStyle = TextStyle(color = carbsColor, fontSize = 14.sp))
    }
    val carbsValueFormatter = remember {
        CartesianValueFormatter { _, value, _ -> formatCarbsLabel(value, decimalFormatter) }
    }

    return remember(cobColor, carbsColor, carbsLabelComponent, carbsValueFormatter) {
        CobLineStyles(
            cobLine = LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(cobColor)),
                areaFill = LineCartesianLayer.AreaFill.single(
                    Fill(Brush.verticalGradient(listOf(cobColor.copy(alpha = 1f), Color.Transparent)))
                ),
                interpolator = AdaptiveStep
            ),
            failoverDotsLine = LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
                areaFill = null,
                pointProvider = LineCartesianLayer.PointProvider.single(
                    LineCartesianLayer.Point(component = ShapeComponent(fill = Fill(cobColor), shape = SafeCircleShape), size = 6.dp)
                )
            ),
            // Sized as on the BG graph
            carbsLine = LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
                areaFill = null,
                pointProvider = TieredPointProvider(InvertedTriangleShape, carbsColor, MAX_CARBS_KEY),
                dataLabel = carbsLabelComponent,
                dataLabelPosition = Position.Vertical.Top,
                dataLabelValueFormatter = carbsValueFormatter
            )
        )
    }
}

// =========================================================================
// Label formatters (shared with IOB/COB graph composables)
// =========================================================================

/** Formats bolus amount: 1.0->"1", 1.2->"1.2", 0.8->".8" (drop leading zero) */
internal fun formatBolusLabel(value: Double, decimalFormatter: DecimalFormatter): String {
    if (value == 0.0) return ""
    val formatted = decimalFormatter.to2Decimal(value).trimEnd('0').trimEnd('.').trimEnd(',')
    return if (formatted.startsWith("0.")) formatted.substring(1) else formatted
}

/** Formats carbs amount: 45.0->"45", 7.5->"7.5", 0.0->"" */
private fun formatCarbsLabel(value: Double, decimalFormatter: DecimalFormatter): String {
    if (value == 0.0) return ""
    return decimalFormatter.to1Decimal(value).trimEnd('0').trimEnd('.').trimEnd(',')
}

// =========================================================================
// Deviation line styles (per-type step lines with gradient fill)
// =========================================================================

private val DEVIATION_COLOR_POSITIVE = Color(0xC000FF00) // green (matches @color/deviationGreen)
private val DEVIATION_COLOR_NEGATIVE = Color(0xC0FF0000) // red (matches @color/deviationRed)
private val DEVIATION_COLOR_EQUAL = Color(0x72000000)    // black (matches @color/deviationBlack)
private val DEVIATION_COLOR_UAM = Color(0xFFC9BD60)      // yellow (matches @color/uam)
private val DEVIATION_COLOR_CSF = Color(0xC8666666)      // grey (matches @color/deviationGrey)

private fun deviationColor(type: DeviationType): Color = when (type) {
    DeviationType.POSITIVE -> DEVIATION_COLOR_POSITIVE
    DeviationType.NEGATIVE -> DEVIATION_COLOR_NEGATIVE
    DeviationType.EQUAL    -> DEVIATION_COLOR_EQUAL
    DeviationType.UAM      -> DEVIATION_COLOR_UAM
    DeviationType.CSF      -> DEVIATION_COLOR_CSF
}

/** Columns: a step line with solid area fill and no stroke. Used for the deviations (one color per type) and the steps. */
private fun createColumnLine(color: Color): LineCartesianLayer.Line {
    return LineCartesianLayer.Line(
        fill = LineCartesianLayer.LineFill.single(Fill(color)),
        stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 0.dp),
        areaFill = LineCartesianLayer.AreaFill.single(Fill(color.copy(alpha = 0.5f))),
        interpolator = Square
    )
}

/** Processed deviation data split by type for multi-series line rendering */
internal data class ProcessedDeviationLines(
    val allX: List<Double>,
    val series: Map<DeviationType, List<Double>>
)

/**
 * Aligned y-ranges for primary (a*) and secondary (b*) axes — zeros share the same fractional
 * position. [primaryLabelFloor], when set, is primary's own real floor (below which its axis was
 * artificially extended purely for zero-alignment) — the start axis' tick placer clamps labels to
 * it so primary never shows a fake tick below a value it can actually reach.
 */
internal data class AlignedRanges(val aMin: Double, val aMax: Double, val bMin: Double, val bMax: Double, val primaryLabelFloor: Double? = null)

/** Result of [pivotZeroFloorPairing]: the pivot side's full nice range, and the zero-floor side's symmetric container (half-width, and its own real floor for label clamping). */
internal data class PivotZeroFloorPairing(val pivotNice: NiceScale, val zeroFloorHalf: Double, val zeroFloorMin: Double)

/**
 * Builds the two ranges for a dual-axis combo where exactly one side is pivot-centered
 * (SENS/DEV_SLOPE) and the other is zero-floor-style (e.g. COB, BGI): the pivot side gets a full
 * nice-scaled symmetric range around [pivot] — unconditionally, no branching on where its bounds
 * happen to sit relative to the pivot, so it never flips between "centered" and "pinned" between
 * recomputes. The zero-floor side gets a symmetric (-half,+half) container sized from its own
 * zero-floor nice range, so its zero lands exactly at the pivot's center (same pixel row) and its
 * curve — normally never negative — fills only the upper half, scaled nicely up to its own real
 * max (any rare negative sliver still fits, just not symmetric-looking, since half also covers it).
 * [pivotTickCount] lets the pivot side request fewer ticks than [zeroFloorY]'s own (see
 * [SENS_PIVOT_TICK_COUNT]).
 */
internal fun pivotZeroFloorPairing(pivotY: List<Double>, zeroFloorY: List<Double>, pivot: Double, minDeviation: Double, pivotTickCount: Int): PivotZeroFloorPairing {
    val pivotNice = niceScaleAroundPivot(pivotY.min(), pivotY.max(), pivot, pivotTickCount, minDeviation)
    val zeroFloorNice = zeroFloorNiceRange(zeroFloorY.min(), zeroFloorY.max().coerceAtLeast(0.1), SECONDARY_GRAPH_TICK_COUNT)
    val zeroFloorHalf = maxOf(-zeroFloorNice.min, zeroFloorNice.max)
    return PivotZeroFloorPairing(pivotNice, zeroFloorHalf, zeroFloorNice.min)
}

/**
 * Adjusts two y-ranges so [aPivot]/[bPivot] land at the same fractional height on both axes.
 * Pivots default to 0.0 (true zero) for every series except SENSITIVITY, whose "no change" value
 * is 100% — treating 100 as SENSITIVITY's pivot lets it align with another series' zero exactly
 * like two zero-crossing series would (e.g. SENS at 100% and IOB at 0 both land in the middle).
 *
 * Implemented by shifting both ranges into pivot-relative space, reusing the plain zero-based
 * alignment logic, then shifting the result back.
 */
internal fun alignZeros(aMin: Double, aMax: Double, bMin: Double, bMax: Double, aPivot: Double = 0.0, bPivot: Double = 0.0): AlignedRanges? {
    val shifted = alignZerosAtOrigin(aMin - aPivot, aMax - aPivot, bMin - bPivot, bMax - bPivot) ?: return null
    return AlignedRanges(shifted.aMin + aPivot, shifted.aMax + aPivot, shifted.bMin + bPivot, shifted.bMax + bPivot)
}

/**
 * Adjusts two y-ranges so y=0 lands at the same fractional height on both axes.
 *
 * Strategy: whenever either series crosses (or touches) zero, symmetrize each
 * axis around zero independently — both zeros then sit at the mid of their
 * own axis, so they share the same pixel row regardless of the individual
 * scales. When both series are strictly positive or strictly negative, zero
 * is pinned to the edge and no stretching is needed.
 *
 * Why this over a "shared zero fraction p" approach: an extension-only
 * alignment breaks down when one series is all-negative and the other is
 * bipolar (target p → 1 requires clipping positive data). Symmetrize-on-cross
 * is simpler, always works without clipping, and matches how the old
 * OverviewFragment aligned bipolar series (see GraphData.kt lines 150/151).
 */
internal fun alignZerosAtOrigin(aMin: Double, aMax: Double, bMin: Double, bMax: Double): AlignedRanges? {
    // Treat touching zero (min=0 or max=0) as crossing — the zero line is in-range either way.
    val aCrosses = aMin <= 0 && aMax >= 0
    val bCrosses = bMin <= 0 && bMax >= 0
    return when {
        // At least one series straddles zero → symmetrize both around zero so zeros align at mid.
        // Degenerate case: if one side is all zeros (half=0) we still symmetrize it using the
        // other side's half (or 1.0 if both are all zero) so Vico gets a non-empty range and the
        // zero line still lands at mid.
        aCrosses || bCrosses -> {
            val aHalfRaw = maxOf(-aMin, aMax)
            val bHalfRaw = maxOf(-bMin, bMax)
            if (aHalfRaw <= 0 && bHalfRaw <= 0) return null // both completely flat at zero
            val fallback = maxOf(aHalfRaw, bHalfRaw, 1.0)
            val aHalf = if (aHalfRaw > 0) aHalfRaw else fallback
            val bHalf = if (bHalfRaw > 0) bHalfRaw else fallback
            AlignedRanges(-aHalf, aHalf, -bHalf, bHalf)
        }
        // Both strictly positive → pin zeros to bottom (use 0 as shared floor).
        aMin > 0 && bMin > 0 -> AlignedRanges(0.0, aMax, 0.0, bMax)
        // Both strictly negative → pin zeros to top (use 0 as shared ceiling).
        aMax < 0 && bMax < 0 -> AlignedRanges(aMin, 0.0, bMin, 0.0)
        // One all-positive, one all-negative (neither touches zero) → no useful shared alignment.
        else                 -> null
    }
}

/**
 * Builds an axis range that keeps [dataMin, dataMax] fully in view while placing zero at
 * [targetFraction] of the axis height. Anchors at dataMin first, stretching only the max to hit
 * the fraction; if that would still clip dataMax, anchors at dataMax instead and stretches the
 * min further negative. Either branch guarantees no clipping, for any fraction in range.
 */
internal fun fractionAlignedRange(dataMin: Double, dataMax: Double, targetFraction: Double): Pair<Double, Double> {
    val fraction = targetFraction.coerceIn(0.0, 0.9)
    if (fraction <= 0.0) return dataMin.coerceAtMost(0.0) to dataMax
    val candidateMax = dataMin * (fraction - 1.0) / fraction
    return if (candidateMax >= dataMax) dataMin to candidateMax
    else (-fraction / (1.0 - fraction) * dataMax) to dataMax
}

/**
 * Same construction as [fractionAlignedRange], but whichever bound ends up stretched to hit
 * [targetFraction] is rounded to a nice value too — used for the primary axis, which must stay
 * nice-scaled even when its range is widened to align with a secondary axis' zero.
 */
internal fun fractionAlignedNiceRange(niceMin: Double, niceMax: Double, targetFraction: Double): Pair<Double, Double> {
    val fraction = targetFraction.coerceIn(0.0, 0.9)
    if (fraction <= 0.0) return niceMin to niceMax
    val candidateMax = niceMin * (fraction - 1.0) / fraction
    return if (candidateMax >= niceMax) niceMin to niceUp(candidateMax)
    else niceNegativeSliver(-fraction / (1.0 - fraction) * niceMax) to niceMax
}

