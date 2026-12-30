package app.aaps.ui.compose.overview.graphs

import app.aaps.core.data.ui.MarkerTier
import app.aaps.core.data.time.AppTimeZone
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BolusGraphPoint
import app.aaps.core.interfaces.overview.graph.DominantIsf
import app.aaps.core.interfaces.overview.graph.ExtendedBolusGraphPoint
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.interfaces.overview.graph.BasalGraphData
import app.aaps.core.interfaces.overview.graph.SeriesType
import app.aaps.ui.compose.overview.chips.largeModeOn
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import com.patrykandpatrick.vico.compose.common.data.ExtraStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import com.patrykandpatrick.vico.compose.common.component.LineComponent
import com.patrykandpatrick.vico.compose.common.DashedShape
import app.aaps.core.ui.compose.AapsTheme
import androidx.compose.foundation.shape.CircleShape

/**
 * Shared utilities for Vico graphs in AAPS.
 *
 * CRITICAL: All graphs MUST use the same x-coordinate system to ensure proper alignment.
 * This uses whole minutes from minTimestamp to avoid label repetition and precision errors.
 *
 * **Graph Alignment (3 pillars):**
 * All graphs MUST have identical x-axis configuration for pixel-based scroll/zoom sync:
 * 1. `rangeProvider = CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX)` — same X range
 * 2. `getXStep = { _, _, _ -> 1.0 }` — same xStep (1 minute per unit)
 * 3. Normalizer line ([createNormalizerLine] + [NORMALIZER_X]/[NORMALIZER_Y] dummy series) —
 *    ensures identical maxPointSize across all charts → same xSpacing and unscalable padding
 *
 * **Scroll/Zoom Synchronization:**
 * - BG graph (primary): scrollEnabled = true, zoomEnabled = true
 * - Secondary graphs: scrollEnabled = false, zoomEnabled = false
 * - Pixel-based sync: snapshotFlow { bgScrollState.value to bgZoomState.value }
 * - See OverviewGraphsSection for full implementation
 *
 * **Point Connectors:**
 * - Adaptive step graphs (COB): Use `AdaptiveStep` - steps for steep angles (>45°), lines for gradual
 * - Fixed step graphs (IOB, AbsIOB): Use `Square` PointConnector from core.graph.vico
 * - Smooth graphs (Activity, BGI, Ratio): Use default connector (no pointConnector parameter)
 */

/**
 * Convert timestamp to x-value (whole minutes from minTimestamp).
 *
 * CRITICAL: This is the standard x-coordinate calculation for ALL graphs.
 * - Uses whole minutes (not milliseconds or fractional hours)
 * - Prevents label repetition (Vico increments by 1)
 * - Avoids precision errors with decimals
 *
 * @param timestamp The data point timestamp in milliseconds
 * @param minTimestamp The reference timestamp (start of graph time range)
 * @return X-value in whole minutes from minTimestamp
 */
fun timestampToX(timestamp: Long, minTimestamp: Long): Double =
    ((timestamp - minTimestamp) / 60000).toDouble()

/**
 * True when the axis of [timeRange] is longer than a window of [windowMinutes], so the graph can scroll. When it
 * fits in the window, Vico's scroll limit (`maxValue`) stays 0.
 */
fun axisLongerThan(timeRange: Pair<Long, Long>, windowMinutes: Double): Boolean =
    timestampToX(timeRange.second, timeRange.first) > windowMinutes

/**
 * Creates a time formatter for X-axis labels showing hours (HH format).
 *
 * @param minTimestamp The reference timestamp for x-value calculation
 * @return CartesianValueFormatter that converts x-values back to time labels
 */
@Composable
fun rememberTimeFormatter(minTimestamp: Long, masterZone: TimeZone? = null): CartesianValueFormatter {
    val timeZone = masterZone ?: AppTimeZone.current()
    return remember(minTimestamp, timeZone) {
        CartesianValueFormatter { _, value, _ ->
            val timestamp = minTimestamp + (value * 60000).toLong()
            // Always 24 hour, as SimpleDateFormat("HH") was: on an axis a bare 12 hour label would
            // not say which half of the day it belongs to.
            val local = Instant.fromEpochMilliseconds(timestamp)
                .toLocalDateTime(timeZone)
            timeAxisLabel(local.hour, local.minute)
        }
    }
}

/**
 * Label step for the overview time axis, in minutes.
 * Two hours or less uses 15. Three hours or less uses 30. Longer ranges stay on the hour.
 * A long range can still widen to every 2 hours when the hour labels no longer fit.
 */
internal fun timeAxisStepMinutes(visibleMinutes: Double): Int = when {
    visibleMinutes <= 120.0 -> 15
    visibleMinutes <= 180.0 -> 30
    else -> 60
}

/** Hour label, or hour and minute when the tick is not on the hour. */
internal fun timeAxisLabel(hour: Int, minute: Int): String {
    val hourText = hour.toString().padStart(2, '0')
    if (minute == 0) return hourText
    return hourText + ":" + minute.toString().padStart(2, '0')
}

@OptIn(ExperimentalTime::class)
internal fun minutesUntilNextStep(minTimestamp: Long, stepMinutes: Int, timeZone: TimeZone = AppTimeZone.current()): Int {
    val minute = Instant.fromEpochMilliseconds(minTimestamp)
        .toLocalDateTime(timeZone)
        .minute
    val intoStep = minute % stepMinutes
    return if (intoStep == 0) 0 else stepMinutes - intoStep
}

/**
 * Time labels for the overview graphs.
 * Short ranges use 15 or 30 minute steps. Longer ranges stay on the hour.
 */
@Composable
fun rememberBottomAxisItemPlacer(minTimestamp: Long, masterZone: TimeZone? = null): HorizontalAxis.ItemPlacer {
    val timeZone = masterZone ?: AppTimeZone.current()
    return remember(minTimestamp, timeZone) {
        ShortRangeTimeAxisPlacer(
            hourly = alignedTimePlacer(minTimestamp, 60, timeZone, padExtremes = true),
            halfHour = alignedTimePlacer(minTimestamp, 30, timeZone, padExtremes = false),
            quarterHour = alignedTimePlacer(minTimestamp, 15, timeZone, padExtremes = false),
        )
    }
}

private fun alignedTimePlacer(
    minTimestamp: Long,
    stepMinutes: Int,
    timeZone: TimeZone,
    padExtremes: Boolean,
): HorizontalAxis.ItemPlacer {
    val offset = minutesUntilNextStep(minTimestamp, stepMinutes, timeZone)
    return HorizontalAxis.ItemPlacer.aligned(
        spacing = { stepMinutes },
        offset = { offset },
        addExtremeLabelPadding = padExtremes,
    )
}

/**
 * Picks the 15, 30, or 60 minute placer from the range on screen.
 * Measurement stays on the hourly placer, so a long range can still drop to every 2 hours.
 */
private class ShortRangeTimeAxisPlacer(
    private val hourly: HorizontalAxis.ItemPlacer,
    private val halfHour: HorizontalAxis.ItemPlacer,
    private val quarterHour: HorizontalAxis.ItemPlacer,
) : HorizontalAxis.ItemPlacer by hourly {

    override fun getLabelValues(
        context: CartesianDrawingContext,
        visibleXRange: ClosedFloatingPointRange<Double>,
        fullXRange: ClosedFloatingPointRange<Double>,
        maxLabelWidth: Float,
    ): List<Double> {
        val minutes = visibleXRange.endInclusive - visibleXRange.start
        val placer = when (timeAxisStepMinutes(minutes)) {
            15 -> quarterHour
            30 -> halfHour
            else -> hourly
        }
        return placer.getLabelValues(context, visibleXRange, fullXRange, maxLabelWidth)
    }
}

/**
 * Default zoom level for graphs - shows 3 hours of data (180 minutes).
 */
const val DEFAULT_GRAPH_ZOOM_MINUTES = 180.0

/**
 * What the overview graphs show when they open: 2 hours, ending at the current time (2026-11-28, per explicit request). The
 * 3 hour default above stays the measure for the clean-graph and label rules.
 */
const val OVERVIEW_START_ZOOM_MINUTES = 120.0

/** What the wide landscape layout opens on (2026-12-04, per explicit request): 30 minutes, the same as MIN_GRAPH_ZOOM_MINUTES. */
const val WIDE_LANDSCAPE_START_ZOOM_MINUTES = 30.0

/**
 * Maximum zoom-in level — never show fewer than this many minutes.
 * Prevents Vico's internal label/constraint math from overflowing at extreme zoom
 * (Compose `Constraints` can't represent the resulting data-label widths → crash).
 */
const val MIN_GRAPH_ZOOM_MINUTES = 30.0

/**
 * Grace period after the last user pan/zoom during which auto-scroll on new BG is suppressed,
 * so the viewport doesn't snap back while the user is examining the graph.
 * 5 minutes since 2026-11-18, per explicit request: at 60 s a look back in time was cut short by the next reading
 * (iPhone 18 Nov 06:59:19).
 */
const val INTERACTION_GRACE_MS = 300_000L

/** Startup guard in GraphsSection: how long after opening it keeps putting the current time on the right edge, how often it checks, and how many minutes early the window may end before it acts. */
const val STARTUP_GUARD_MS = 180_000L

/** A lower graph that moves counts as a finger drag only within this long of a real touch on the graphs area (GraphsSection). */
const val GRAPH_TOUCH_WINDOW_MS = 3_000L

/**
 * After any zoom change (a pinch, or the copy of it to the other graphs), a lower graph's scroll move within this long
 * is a side effect of the zoom, not a finger drag (2026-11-18, per explicit request). iPhone 18 Nov 07:00:33: a pinch on
 * the main graph was copied down, the lower graphs' scroll shifted with it and pulled every graph toward now.
 */
const val ZOOM_SETTLE_MS = 600L

/** How long after the last copied move a still-moving graph (a fling) counts as the user's move. */
const val GRAPH_FLING_CHAIN_MS = 1_000L

/** How long a place sent to the graphs still counts as ours when a lower graph lands on it late (2026-11-27, flicker fix). */
const val SHARED_ECHO_MS = 3_000L

/** How close (main-graph scroll pixels) a lower graph must land to a sent place to count as catching up (2026-11-27). */
const val SHARED_ECHO_PX = 2f

/** Fallback wait for empty data, after every graph has drawn its model. */
const val GRAPHS_READY_TIMEOUT_MS = 3_000L

const val STARTUP_GUARD_INTERVAL_MS = 5_000L
const val STARTUP_GUARD_GAP_MINUTES = 2.0

/**
 * How far past the current time the visible window may end before the startup guard pulls it back (2026-12-30, per
 * explicit request).
 *
 * Every graph is made with `Scroll.Absolute.End`, which is the end of the predictions, so the right-hand end is where a
 * graph starts and something has to pull it back to the current time. The guard used to act only when the current time
 * was off one edge, and a graph parked on the end of the predictions still shows it, a couple of hours in from the
 * right edge, so the guard looked at that window for its whole life and did nothing. At rest the window ends on the
 * current time, so a window ending this much later was not placed by us.
 */
const val STARTUP_GUARD_PAST_NOW_MS = 900_000L

/**
 * Calls [onGesture] during a horizontal drag or pinch, again when it ends, and on a
 * horizontal or modified mouse wheel event. Vertical page scrolling does not count.
 *
 * [onGestureEnd] is called every time the last finger leaves, a vertical page scroll included, so a caller
 * that blocks itself while a page scroll runs can let itself go again.
 *
 * Taps do not count. Scroll or zoom changes made by code do not reach here, which is the point: the
 * "use scroll or zoom on BG chart" objective must only be completed by the user.
 *
 * Events are observed in the [PointerEventPass.Initial] pass and never consumed, so the chart still
 * gets every event.
 */
fun Modifier.onScrollOrZoomGesture(
    onVerticalScroll: () -> Unit = {},
    onGestureEnd: () -> Unit = {},
    /**
     * The moment a drag is first judged, with the movement that decided it (2026-12-20, per explicit request). The judgement is
     * made once, when the drag passes touch slop, and a drag judged vertical stays vertical however far sideways it then goes.
     * While it is vertical the caller's page-scroll flag is set, the graph sync counts every graph move as the graph's own and
     * puts it back, so a drag like that does nothing. This reports it so the log can show whether a drag that looked frozen was
     * one of those, rather than leaving it to be guessed at. [vertical] true is a page scroll; dx and dy are in pixels.
     */
    onDragJudged: (vertical: Boolean, dx: Float, dy: Float) -> Unit = { _, _, _ -> },
    /**
     * Where a drag judged vertical had got to when the finger lifted (2026-12-20, per explicit request). Read with
     * [onDragJudged]: a drag judged vertical on a few pixels that then ran a long way sideways is the case worth finding, and
     * only the pair of lines shows it.
     */
    onVerticalDragEnded: (dx: Float, dy: Float) -> Unit = { _, _ -> },
    onGesture: () -> Unit
): Modifier = pointerInput(onGesture, onVerticalScroll, onGestureEnd, onDragJudged, onVerticalDragEnded) {
    awaitPointerEventScope {
        var downPosition: Offset? = null
        var moved = false
        var verticalDrag = false
        var travelled = Offset.Zero
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.filter { it.pressed }
            val start = downPosition
            when {
                event.type == PointerEventType.Scroll -> {
                    if (event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isShiftPressed ||
                        event.changes.any { abs(it.scrollDelta.x) > abs(it.scrollDelta.y) }
                    ) onGesture() else onVerticalScroll()
                }

                pressed.isEmpty()                     -> {
                    if (verticalDrag) onVerticalDragEnded(travelled.x, travelled.y)
                    if (moved) onGesture()
                    // Every lift, a vertical page scroll included. onGesture fires on a lift only after a horizontal drag,
                    // so a page scroll left the caller's "page scrolling" flag set until the next horizontal drag. The graph
                    // sync then read the next place any graph reported as a move the graph made by itself and pulled every
                    // graph back to the main graph's place, which is the jump back after a scroll (2026-12-19). A callback
                    // of its own, not onGesture: onGesture also stamps the last touch time, and a page scroll must not earn
                    // permission to navigate time.
                    onGestureEnd()
                    downPosition = null
                    moved = false
                    verticalDrag = false
                    travelled = Offset.Zero
                }

                start == null                         -> downPosition = pressed.first().position

                pressed.size > 1 -> {
                    moved = true
                    onGesture()
                }

                moved -> onGesture()

                verticalDrag -> {
                    travelled = pressed.first().position - start
                    onVerticalScroll()
                }

                !verticalDrag -> {
                    val distance = pressed.first().position - start
                    if (distance.getDistance() > viewConfiguration.touchSlop) {
                        travelled = distance
                        if (abs(distance.x) > abs(distance.y)) {
                            moved = true
                            onDragJudged(false, distance.x, distance.y)
                            onGesture()
                        } else {
                            // Keep this page scroll vertical even if the finger later drifts sideways.
                            verticalDrag = true
                            onDragJudged(true, distance.x, distance.y)
                            onVerticalScroll()
                        }
                    }
                }
            }
        }
    }
}

/**
 * Fraction of the graph height occupied by the basal overlay.
 *
 * The basal layer lives on its own (end) axis; the rest of the height is left for the primary data.
 * Two coupled formulas derive from this single value and MUST stay in sync — keep them expressed in
 * terms of this constant rather than hard-coded numbers:
 * - Basal axis max  = `maxBasal / BASAL_HEIGHT_FRACTION` → maxBasal plots at this fraction of the height.
 * - Primary axis max = `dataMax / (1 - BASAL_HEIGHT_FRACTION)` → primary (IOB) data fills the remaining
 *   height, reserving the basal fraction at the edge. Used by SecondaryGraphCompose (basal at top);
 *   BgGraphCompose overlays basal at the bottom and has no primary reservation.
 *
 * e.g. 0.5 → basal occupies half the height, the primary data the other half.
 */
const val BASAL_HEIGHT_FRACTION = 0.5

/**
 * Basal column height on both graphs, a fixed scale (2026-11-19, per explicit request, chosen on the scale examples page):
 * 0 U/h has no column; any rate above 0 is [BASAL_SCALE_FLOOR] of full height plus the rest on a log curve with
 * [BASAL_SCALE_KNEE], reaching full height at [top] (the day's highest basal, at most the max basal setting, see
 * [basalScaleTop]; for the insulin-total columns see [insulinColumnTop]). A rate above [top] is
 * drawn at full height. With a 5 U/h top, 5.0 / 2.5 / 1.0 / 0.5 / 0.1 U/h draw at 100% / 82% / 60% / 46% / 24%.
 * Scrolling and zooming never change it: the main graph used to refit to the visible window and the IOB graph to the
 * 24 hour maximum. The numbers shown (hourly peaks, tap readout) stay real rates.
 */
// 0.25 U/h (2026-11-19, per explicit request; was 1.0, which drew 74% / 48% / 34% / 20% for 2.5 / 1.0 / 0.5 / 0.1)
const val BASAL_SCALE_KNEE = 0.25
// 15% (2026-11-19, per explicit request; was 30%): low basal columns stand less tall
const val BASAL_SCALE_FLOOR = 0.15

/** Height as a fraction of full height, 0..1. */
internal fun basalScaleHeight(rate: Double, top: Double): Double {
    if (!(rate > 0.0)) return 0.0
    val fullAt = if (top > 0.0) top else rate
    val curve = ln(1.0 + rate / BASAL_SCALE_KNEE) / ln(1.0 + fullAt / BASAL_SCALE_KNEE)
    return (BASAL_SCALE_FLOOR + (1.0 - BASAL_SCALE_FLOOR) * curve).coerceAtMost(1.0)
}

/**
 * The rate drawn at full height (2026-11-19, per explicit request): the highest basal loaded (the last 24 hours), at most the
 * max basal setting. Before this it was always the max basal setting, so a day that never went above 1 U/h drew short columns
 * against a 5 U/h top. Either one alone when the other is unknown.
 */
internal fun basalScaleTop(data: BasalGraphData?): Double {
    val setting = data?.scaleTop?.takeIf { it > 0.0 }
    val highest = data?.maxBasal?.takeIf { it > 0.0 }
    return when {
        setting != null && highest != null -> minOf(setting, highest)
        else                               -> setting ?: highest ?: 1.0
    }
}

/**
 * Insulin-total columns on the BG graph (2026-11-19, per explicit request), see Settings > AutoISF "Insulin total columns on
 * the BG graph": slices of [sliceMs] (a twelfth of the shown span, as the totals row) on a grid from [from], each the insulin
 * delivered in it, counted as in [insulinIntervalTotals]. The grid starts at the loaded range's start, so scrolling does not
 * move the slices; only a zoom (a new slice width) does. Returns (slice start, units) for every slice up to [to].
 */
internal fun insulinSliceTotals(
    from: Long,
    to: Long,
    sliceMs: Long,
    now: Long,
    basal: List<GraphDataPoint>,
    boluses: List<BolusGraphPoint>,
    extended: List<ExtendedBolusGraphPoint>,
): List<Pair<Long, Double>> {
    if (to <= from || sliceMs <= 0L) return emptyList()
    val count = ((to - from + sliceMs - 1) / sliceMs).toInt()
    return (0 until count).map { i ->
        val s = from + sliceMs * i
        s to insulinBetween(s, s + sliceMs, now, basal, boluses, extended)
    }
}

/**
 * Full height of the insulin-total columns (2026-11-19, per explicit request): the day's largest slice, at most the max bolus
 * setting + 0.3 U. A slice above it is drawn at full height.
 */
internal fun insulinColumnTop(totals: List<Pair<Long, Double>>, maxBolus: Double): Double {
    val largest = totals.maxOfOrNull { it.second }?.takeIf { it > 0.0 }
    val cap = (maxBolus + 0.3).takeIf { maxBolus > 0.0 }
    return when {
        largest != null && cap != null -> minOf(largest, cap)
        else                           -> largest ?: cap ?: 1.0
    }
}

/**
 * Full height of the insulin-total columns uses [insulinColumnTop] over the loaded day. Above
 * [INSULIN_COLUMN_SHORT_LOOKBACK_ABOVE_U], only the
 * slices of the last 6 hours before [now] count, so one big meal early in the day does not flatten the rest.
 */
internal fun insulinColumnTopLookBack(totals: List<Pair<Long, Double>>, maxBolus: Double, now: Long, lookbackHours: Int): Double {
    val dayTop = insulinColumnTop(totals, maxBolus)
    if (dayTop <= INSULIN_COLUMN_SHORT_LOOKBACK_ABOVE_U) return dayTop
    val recent = totals.filter { it.first >= now - lookbackHours * 60 * 60_000L && it.first <= now }
    return if (recent.isEmpty()) dayTop else insulinColumnTop(recent, maxBolus)
}

/** Above this full height (U) the insulin-total columns use the selected recent window. */
internal const val INSULIN_COLUMN_SHORT_LOOKBACK_ABOVE_U = 1.5

/**
 * One insulin-total column (2026-11-20, per explicit request): [start]..[end], [units] delivered in it, and [isf], the ISF colour
 * at its start (the reading nearest the start, as the SMB labels pick theirs). NONE keeps the basal colour.
 */
internal data class InsulinColumn(val start: Long, val end: Long, val units: Double, val isf: DominantIsf)

/** Readings further than this from a column's start leave it in the basal colour. */
private const val INSULIN_COLUMN_COLOUR_REACH_MS = 15 * 60_000L

/**
 * The insulin-total columns from [insulinSliceTotals]: each one coloured by the reading nearest its start, unless [coloured] is
 * false (Settings "Uniform green BG", as for the basal columns).
 */
internal fun insulinColumnsOf(totals: List<Pair<Long, Double>>, sliceMs: Long, readings: List<BgDataPoint>, coloured: Boolean): List<InsulinColumn> {
    val sorted = if (coloured) readings.sortedBy { it.timestamp } else emptyList()
    val times = sorted.map { it.timestamp }
    fun isfAt(time: Long): DominantIsf {
        if (times.isEmpty()) return DominantIsf.NONE
        val i = times.binarySearch(time).let { if (it >= 0) it else -it - 1 }
        val near = listOfNotNull(sorted.getOrNull(i - 1), sorted.getOrNull(i)).minByOrNull { abs(it.timestamp - time) }
            ?: return DominantIsf.NONE
        return if (abs(near.timestamp - time) <= INSULIN_COLUMN_COLOUR_REACH_MS) near.dominantIsf else DominantIsf.NONE
    }
    return totals.map { (start, units) -> InsulinColumn(start, start + sliceMs, units, isfAt(start)) }
}

/** Step points for one colour's columns: up at the column's start, down at its end, zero between columns. */
internal fun insulinColumnSteps(columns: List<InsulinColumn>): List<GraphDataPoint> {
    val points = mutableListOf<GraphDataPoint>()
    for (column in columns.sortedBy { it.start }) {
        if (column.units <= 0.0) continue
        if ((points.lastOrNull()?.timestamp ?: Long.MIN_VALUE) < column.start) points.add(GraphDataPoint(column.start, 0.0))
        points.add(GraphDataPoint(column.start + 1L, column.units))
        points.add(GraphDataPoint(column.end - 1L, column.units))
        points.add(GraphDataPoint(column.end, 0.0))
    }
    return points
}

/** Axis max for a basal layer drawn in [basalScaleHeight] fractions, so full height fills [heightFraction] of the graph. */
internal fun basalScaleAxisMax(heightFraction: Double): Double = 1.0 / heightFraction

/** Empty space above the flipped basal columns on graph 1, as a share of the basal scale (about 13% of the graph), for the hourly basal peak numbers. */
const val BASAL_LABEL_STRIP = 0.15

/**
 * Height of the profile icon of a 100% profile on the BG graph, as a fraction of the axis height.
 *
 * The icon is drawn at `percentage / 100 * EPS_HEIGHT_FRACTION` of the height, so a weaker profile
 * sits lower and a stronger one higher. See [epsY].
 */
const val EPS_HEIGHT_FRACTION = 0.75

/**
 * Highest the profile icon may go, as a fraction of the axis height.
 *
 * A profile of more than about 127% would otherwise be drawn above the top edge of the graph and
 * never be seen; it is pinned here instead. The room left above holds the upper half of the icon.
 */
const val EPS_MAX_HEIGHT_FRACTION = 0.95

/**
 * Y of the profile icon of a profile running at [percentage], in the units of the BG axis that runs
 * from [axisMin] to [axisMax].
 *
 * Both bounds must be the ones of the axis that is drawn (the visible window), not of the whole
 * loaded range. With the bounds of the whole range the icon moves away from its height, and out of
 * the graph, as soon as the window is zoomed or scrolled to a different range of values.
 */
fun epsY(percentage: Int, axisMin: Double, axisMax: Double): Double {
    val fraction = (percentage / 100.0 * EPS_HEIGHT_FRACTION).coerceIn(0.0, EPS_MAX_HEIGHT_FRACTION)
    return axisMin + fraction * (axisMax - axisMin)
}

/**
 * Filters data points to only include those within the valid x-axis range.
 *
 * Use this when you have data that might extend beyond the visible time range
 * and you want to exclude out-of-range points from rendering.
 *
 * A point whose y is NaN or infinite is dropped too: Vico cannot draw it and crashes (#5525).
 * [app.aaps.ui.compose.overview.OverviewDataCacheImpl] already removes and reports such values, so
 * this is only the last check.
 *
 * @param dataPoints List of (x, y) coordinate pairs
 * @param minX Minimum X value for the graph range
 * @param maxX Maximum X value for the graph range
 * @return Filtered and sorted list of (x, y) pairs within [minX, maxX]
 */
fun filterToRange(
    dataPoints: List<Pair<Double, Double>>,
    minX: Double,
    maxX: Double
): List<Pair<Double, Double>> {
    return dataPoints
        .filter { (x, y) -> x in minX..maxX && y.isFinite() }
        .sortedBy { (x, _) -> x }  // CRITICAL: Sort by x-value for Vico
}

/**
 * Target point size for layout normalization across all synchronized graphs.
 * Must be >= the largest actual point size used in any graph (the 48dp bolus triangle on graph 0).
 *
 * Every graph includes an invisible normalizer line with this point size (via [createNormalizerLine]).
 * This ensures all charts have the same maxPointSize, which makes Vico compute identical:
 * - `xSpacing` (maxPointSize + pointSpacing) → same content width → pixel scroll sync works
 * - `unscalableStartPadding` (maxPointSize / 2) → same content offset → no start alignment shift
 *
 * Without this, each chart's different point sizes cause different layout, breaking pixel-based sync.
 */
val NORMALIZER_POINT_SIZE: Dp = 48.dp

/**
 * Creates an invisible line with [NORMALIZER_POINT_SIZE] transparent points.
 * Include this in every chart's lines list to normalize layout across synchronized graphs.
 */
fun createNormalizerLine(): LineCartesianLayer.Line =
    LineCartesianLayer.Line(
        fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
        areaFill = null,
        pointProvider = LineCartesianLayer.PointProvider.single(
            LineCartesianLayer.Point(
                component = ShapeComponent(fill = Fill(Color.Transparent), shape = SafeCircleShape),
                size = NORMALIZER_POINT_SIZE
            )
        )
    )

/**
 * Y data for the normalizer dummy series. Always add this to every chart's lineModel block.
 * Two points at y=0, invisible, just to occupy a series slot for the normalizer line.
 */
val NORMALIZER_Y = listOf(0.0, 0.0)

/**
 * X data for the normalizer dummy series spanning the full chart range.
 * Must reach [maxX] so Vico computes the same scrollable content width across all charts.
 * Without this, charts without prediction data (IOB, COB) have shorter scroll extent
 * than the BG chart, causing them to stop following when scrolling into the forecast area.
 */
fun normalizerX(maxX: Double): List<Double> = listOf(0.0, maxX)

/**
 * Triangle shape pointing upward (apex at top center, flat base at bottom).
 *
 * Used for rendering SMB markers on graphs. The triangle sits on the X axis
 * with the point facing up, making it visually distinct from circle dots.
 */
/**
 * A circle for chart points. Compose's `CircleShape` throws when the box width or height is not a
 * real number. A bad scroll or a bad reading used to kill the overview that way. This shape draws
 * nothing instead.
 */
val SafeCircleShape: Shape = GenericShape { size, _ ->
    if (size.width.isFinite() && size.height.isFinite() && size.width > 0f && size.height > 0f) {
        addOval(Rect(0f, 0f, size.width, size.height))
    }
}

val TriangleShape: Shape = GenericShape { size, _ ->
    val baseHalf = size.width * 0.3f         // Narrow base for sharper triangle
    val cx = size.width / 2f
    moveTo(cx, 0f)                           // Top center (apex)
    lineTo(cx + baseHalf, size.height / 2f)  // Right base
    lineTo(cx - baseHalf, size.height / 2f)  // Left base
    close()
}

/**
 * Inverted triangle shape pointing downward (flat base at top, apex at bottom).
 *
 * Used for a manual bolus on the BG and IOB graphs, and for carbs on the COB graph. The apex sits at the data point's
 * y-coordinate with the base above it, so it points at the value.
 */
val InvertedTriangleShape: Shape = invertedTriangleShape()

/**
 * [InvertedTriangleShape] with its apex [tipInset] of the box above the box centre, so the tip
 * stops short of the data point. The base is narrowed by the same share: in a box grown by twice
 * the inset the triangle keeps the proportions of the plain shape and only moves away from the
 * point. The BG graph uses it to keep a marker's tip outside the reading dot.
 */
fun invertedTriangleShape(tipInset: Float = 0f): Shape = GenericShape { size, _ ->
    val baseHalf = size.width * 0.3f * (1f - 2f * tipInset)   // Narrow base for sharper triangle
    val cx = size.width / 2f
    moveTo(cx - baseHalf, 0f)                                 // Top left (base)
    lineTo(cx + baseHalf, 0f)                                 // Top right (base)
    lineTo(cx, size.height * (0.5f - tipInset))               // Bottom center (apex)
    close()
}

/**
 * Triangle pointing upward, drawn in the lower half of its box: apex at the data point's
 * y-coordinate, flat base below it.
 *
 * Vico centers a point component on its data point, and both [TriangleShape] and
 * [InvertedTriangleShape] draw in the upper half of the box, so neither can sit below a point.
 * This one does, which is what the carbs half of a treatment marker on the BG graph needs: the
 * bolus points down at the reading from above ([InvertedTriangleShape]) and the carbs point up at
 * it from below, so both tips meet at the moment on the curve.
 * Same proportions as the other two.
 */
val TriangleBelowShape: Shape = triangleBelowShape()

/** [TriangleBelowShape] with its apex [tipInset] of the box below the box centre, see [invertedTriangleShape]. */
fun triangleBelowShape(tipInset: Float = 0f): Shape = GenericShape { size, _ ->
    val baseHalf = size.width * 0.3f * (1f - 2f * tipInset)   // Narrow base for sharper triangle
    val cx = size.width / 2f
    moveTo(cx, size.height * (0.5f + tipInset))               // Top center (apex), at the data point
    lineTo(cx + baseHalf, size.height)                        // Right base
    lineTo(cx - baseHalf, size.height)                        // Left base
    close()
}

/**
 * Size of a treatment marker (manual bolus, carbs) per [MarkerTier], the same on every graph.
 * The largest, with the BG graph's tip gap added on both sides, must stay within [NORMALIZER_POINT_SIZE].
 */
internal val MarkerTier.markerSize: Dp
    // About 15% smaller since 2026-11-15, per explicit request (were 12, 17 and 22 dp)
    get() = when (this) {
        MarkerTier.SMALL  -> 10.dp
        MarkerTier.MEDIUM -> 14.dp
        MarkerTier.LARGE  -> 19.dp
    }

/**
 * Draws every point of a treatment series in the size of its amount: [tierOf] against the largest
 * amount of its kind in the loaded range, which the chart model carries under [maxAmountKey]. The
 * y of a point is its amount.
 *
 * One series with a size per point, not one series per size: Vico shortens a label only against
 * its neighbours in the same series, so with three series the labels of two close boluses of
 * different size would be drawn over each other.
 */
internal data class TieredPointProvider(
    private val shape: Shape,
    private val color: Color,
    private val maxAmountKey: ExtraStore.Key<Double>
) : LineCartesianLayer.PointProvider {

    private val points = MarkerTier.entries.associateWith { tier ->
        LineCartesianLayer.Point(component = ShapeComponent(fill = Fill(color), shape = shape), size = tier.markerSize)
    }

    override fun getPoint(entry: LineCartesianLayerModel.Entry, extraStore: ExtraStore): LineCartesianLayer.Point =
        points.getValue(tierOf(entry.y, extraStore.getOrNull(maxAmountKey)))

    override fun getLargestPoint(extraStore: ExtraStore): LineCartesianLayer.Point = points.getValue(MarkerTier.LARGE)
}

/**
 * Creates a line for BG prediction series.
 * Transparent connecting line with small filled circle points in the given color.
 * Each prediction type (IOB, COB, UAM, ZT, aCOB) uses a different color.
 */
fun createPredictionLine(color: Color): LineCartesianLayer.Line =
    LineCartesianLayer.Line(
        fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
        areaFill = null,
        pointProvider = LineCartesianLayer.PointProvider.single(
            LineCartesianLayer.Point(
                component = ShapeComponent(
                    fill = Fill(color),
                    shape = SafeCircleShape
                ),
                size = 4.dp
            )
        )
    )

/**
 * "Now" vertical dotted line decoration for Vico charts.
 * Draws a dotted vertical line at the current time position across the full chart height.
 * Shared across all graphs (BG, IOB, COB, Treatment Belt) for consistent "now" indication.
 *
 * @param nowX The x-value for "now" (minutes from minTimestamp, via [timestampToX])
 * @param color The line color
 * @param strokeWidthPx Line stroke width in pixels
 * @param dashLengthPx Dash segment length in pixels
 * @param gapLengthPx Gap between dashes in pixels
 */
class NowLine(
    private val nowX: Double,
    private val color: Color,
    private val strokeWidthPx: Float = 2f,
    private val dashLengthPx: Float = 6f,
    private val gapLengthPx: Float = 4f
) : Decoration {

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val xStep = ranges.xStep
            if (xStep == 0.0) return

            // Convert x-value to canvas coordinate (mirrors Vico's internal getDrawX logic)
            val canvasX = layerBounds.left +
                layerDimensions.startPadding +
                layerDimensions.xSpacing * ((nowX - ranges.minX) / xStep).toFloat() -
                scroll

            // Skip if outside visible area
            if (canvasX < layerBounds.left || canvasX > layerBounds.right) return

            with(mutableDrawScope) {
                drawLine(
                    color = this@NowLine.color,
                    start = Offset(canvasX, layerBounds.top),
                    end = Offset(canvasX, layerBounds.bottom),
                    strokeWidth = strokeWidthPx,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(dashLengthPx, gapLengthPx), 0f
                    )
                )
            }
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other ||
            other is NowLine &&
            nowX == other.nowX &&
            color == other.color &&
            strokeWidthPx == other.strokeWidthPx

    override fun hashCode(): Int {
        var result = nowX.hashCode()
        result = 31 * result + color.hashCode()
        result = 31 * result + strokeWidthPx.hashCode()
        return result
    }
}

/**
 * Remember a [NowLine] decoration for the current time.
 * @param nowTimestamp current time in millis — pass a ticker value so the line updates periodically
 */
enum class SecondaryMarks { NONE, SMB_TOTALS, NOTES }

/** 20-minute windows. The label time is the end of the window, and the number is the insulin in it. */
internal fun smbTimedTotals(events: List<Pair<Long, Double>>, windowMs: Long = 20 * 60_000L): List<Pair<Long, Double>> {
    if (events.isEmpty()) return emptyList()
    val sorted = events.sortedBy { it.first }
    val totals = mutableListOf<Pair<Long, Double>>()
    var start = 0L
    for (event in sorted) {
        if (start == 0L || event.first - start >= windowMs) {
            start = event.first
            val end = start + windowMs
            val total = sorted.filter { it.first in start..end }.sumOf { it.second }
            totals.add(end to total)
        }
    }
    return totals
}

// Success export notes stay off the graph. "Logs" is the one that still shows.
private val hiddenGraphNotes = setOf("ACEs", "AVLs", "AVCs", "UKCs", "UKCn")

// Exact short labels copied from the other app. Anything else is the first 5 characters.
private val noteShortNames = mapOf(
    "HiBrk" to "HiBrk",
    "HiBrkCut" to "HBCut",
    "HiBrkDay" to "HBDay",
    "HiBrkDayMid" to "HBMid",
    "HiBrkDayCut" to "HBDCt",
    "HiBrkTwilight" to "HBTwi",
    "HiBrkTwilightCut" to "HBTCt",
    "ActTToff1" to "AcTf1",
    "ActTToff2" to "AcTf2",
    "BMildFS" to "BmFS",
    "EvCapR" to "EvCaR",
    "NtCapR" to "NtCaR",
    "LocPhOn" to "LPhOn",
    "LocPhOff" to "LPhOf",
    "SaAutoOn" to "SaAOn",
    "SaAutoOff" to "SaAOf",
    "UKF1VOn" to "U1VOn",
    "UKF1VOff" to "U1VOf",
    "MJ active" to "MJact",
    "SteroidsON" to "StON",
    "SteroidsOff" to "StOf",
    "Steroids130" to "St130",
    "Steroids150" to "St150",
    "Steroids190" to "St190",
    "Steroids250" to "St250",
    "Steroids300" to "St300",
    "OldSensorOff" to "OSOff",
    "OldSensorNewDay1" to "OSNd1",
    "OldSensorNewDay2" to "OSNd2",
    "OldSensorNewDay3" to "OSNd3",
    "OldSensor1" to "OS1",
    "OldSensor2" to "OS2",
    "OldSensor3" to "OS3",
    "OldPodBst" to "OPBst",
    "OldPodBstOff" to "OPBOf",
    "AdbStOk" to "AdSOk",
    "AdbStNg" to "AdSNg",
    "TierSetA" to "TSetA",
    "TierSetB" to "TSetB",
    "TierSetC" to "TSetC",
    "MoreMJ" to "MoreM",
    "MoreMJ2" to "MorM2",
)

/** Short graph label. A known note uses its map entry. Anything else keeps 5 characters. */
internal fun abbreviateCareNote(label: String): String {
    val trimmed = label.trim()
    noteShortNames[trimmed]?.let { return it }
    val first = trimmed.substringBefore('|').trim()
    noteShortNames[first]?.let { return it }
    return first.take(5)
}

/**
 * Live's delayed bolus notes ("Db10 delayed bolus: 0.4U delivered…", "Db20 delayed bolus: covered…") differ every
 * time, so the exact-text check never saw them as repeats and each attempt got its own line (2026-10-20, per explicit
 * request). They all count as one note, "Db", for that check.
 */
private val delayedBolusNote = Regex("""^Db\d+\s+delayed bolus""")

/** The text a note is compared by when looking for a repeat in one stack. */
internal fun careNoteRepeatKey(label: String): String =
    if (delayedBolusNote.containsMatchIn(label)) "Db" else label

/**
 * Drop success log notes and a repeated label inside one 25 minute stack: the first one stays.
 * A repeat is the same text, or another delayed bolus note (see [careNoteRepeatKey]).
 * The label on the way out is already shortened.
 */
internal fun visibleCareNotes(notes: List<Pair<Long, String>>): List<Pair<Long, String>> {
    val out = mutableListOf<Pair<Long, String>>()
    var anchor = Long.MIN_VALUE
    val seen = mutableSetOf<String>()
    for ((time, label) in notes.sortedBy { it.first }) {
        val full = label.trim()
        if (full.isEmpty()) continue
        if (full != "Logs" && full in hiddenGraphNotes) continue
        if (anchor == Long.MIN_VALUE || time - anchor >= 25 * 60 * 1000L) {
            anchor = time
            seen.clear()
        }
        if (!seen.add(careNoteRepeatKey(full))) continue
        out.add(time to abbreviateCareNote(full))
    }
    return out
}

data class SmbStackItem(
    val x: Double,
    val label: String,
    val stackIndex: Int,
    val anchorY: Double? = null,
    val color: Color = Color.White,
    val columnX: Double? = null,
    val stemUnits: Int = 1,
    val belowAnchor: Boolean = false,
    /** Optional second line drawn just above [label], for example the basal since the preceding SMB total. */
    val subLabel: String? = null,
    val subColor: Color = Color(0xFF64C8FF),
    val tapTimestamp: Long? = null,
    /** Baseline arrow only: drawn upside down, pointing down at the low mark with its shaft rising into the green band. */
    val mirrored: Boolean = false,
)

/**
 * Basal insulin in units delivered from [from] to [to]. [points] are step points (time, U/h): each rate holds until the next
 * point, and the last point only ends the previous step.
 */
internal fun basalBetween(points: List<GraphDataPoint>, from: Long, to: Long): Double {
    if (points.size < 2 || to <= from) return 0.0
    var total = 0.0
    for (i in 0 until points.size - 1) {
        val segStart = maxOf(points[i].timestamp, from)
        val segEnd = minOf(points[i + 1].timestamp, to)
        if (segEnd > segStart) total += points[i].value * (segEnd - segStart) / 3_600_000.0
    }
    return total
}

/**
 * The insulin totals row (2026-11-19, per explicit request, ported from the 3426 app's INSULIN_INTERVAL_TOTAL row): exactly [SLICES]
 * equal slices of the shown span [from]..[to], each the insulin delivered in it - basal (the actual rate, step points) plus every
 * valid bolus and SMB, plus the extended boluses (the overview only loads them when the pump does not fake temp basals with them).
 * Nothing is counted after [now].
 */
internal fun insulinIntervalTotals(
    from: Long,
    to: Long,
    now: Long,
    basal: List<GraphDataPoint>,
    boluses: List<BolusGraphPoint>,
    extended: List<ExtendedBolusGraphPoint>,
): List<Double> {
    if (to <= from) return emptyList()
    val span = to - from
    return (0 until INSULIN_TOTAL_SLICES).map { i ->
        val s = from + span * i / INSULIN_TOTAL_SLICES
        val e = from + span * (i + 1) / INSULIN_TOTAL_SLICES
        insulinBetween(s, e, now, basal, boluses, extended)
    }
}

/** Insulin delivered from [s] to [e], nothing after [now]: basal, every valid bolus and SMB, and extended boluses. */
internal fun insulinBetween(
    s: Long,
    e: Long,
    now: Long,
    basal: List<GraphDataPoint>,
    boluses: List<BolusGraphPoint>,
    extended: List<ExtendedBolusGraphPoint>,
): Double {
    val deliveredTo = minOf(e, now)
    val basalUnits = basalBetween(basal, s, deliveredTo)
    val bolusUnits = boluses.filter { it.isValid && it.timestamp >= s && it.timestamp < e && it.timestamp <= now }.sumOf { it.amount }
    val extendedUnits = extended.sumOf { eb ->
        val overlap = minOf(deliveredTo, eb.timestamp + eb.duration) - maxOf(s, eb.timestamp)
        if (overlap > 0L) eb.rate * overlap / 3_600_000.0 else 0.0
    }
    return basalUnits + bolusUnits + extendedUnits
}

/** Slices in the insulin totals row, the same as the 3426 app. */
internal const val INSULIN_TOTAL_SLICES = 12

/** A total as the 3426 app shows it: "0" for nothing, ".35" under 1 U, "1.20" from 1 U. */
internal fun insulinTotalText(units: Double): String {
    val cents = kotlin.math.round(units * 100.0).toLong()
    if (cents <= 0L) return "0"
    val text = "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
    return if (cents < 100L) text.removePrefix("0") else text
}

/** The times the basal [points] (step points, U/h) go from above zero to zero: a zero temp basal starts. */
internal fun basalZeroDrops(points: List<GraphDataPoint>): List<Long> =
    points.zipWithNext().filter { (a, b) -> a.value > 0.0 && b.value <= 0.0 }.map { it.second.timestamp }.distinct()

/** A drop to zero is labelled only from this long after the stack's last SMB... */
internal const val ZERO_DROP_MIN_MS = 10 * 60_000L

/** ...and only when at least this much basal ran since then (units). */
internal const val ZERO_DROP_MIN_U = 0.05

/**
 * The basal ("b") labels of the SMB totals graph (2026-10-24, per explicit request).
 *
 * [perTotal]: for each total, the basal from the latest of the preceding stack's last SMB and that stack's drop label, to
 * this total's time (or now). The first total has no preceding stack in the data, so it counts from the last zero temp
 * basal start before its stack, or from the start of the basal data.
 * [drops]: after a stack, the first drop to zero that comes at least [ZERO_DROP_MIN_MS] after its last SMB, with at least
 * [ZERO_DROP_MIN_U] of basal since then, and before the next stack starts: (time, basal since the last SMB).
 */
internal data class TotalsBasal(val perTotal: List<Double?>, val drops: List<Pair<Long, Double>>)

internal fun totalsBasal(
    basal: List<GraphDataPoint>,
    totals: List<Pair<Long, Double>>,
    lastDose: List<Long?>,
    now: Long,
    windowMs: Long = 20 * 60_000L
): TotalsBasal {
    if (basal.size < 2 || totals.isEmpty()) return TotalsBasal(totals.map { null }, emptyList())
    val zeroStarts = basalZeroDrops(basal)
    val dropAfter = totals.indices.map { i ->
        val last = lastDose.getOrNull(i) ?: return@map null
        val until = minOf(totals.getOrNull(i + 1)?.let { it.first - windowMs } ?: now, now)
        zeroStarts.asSequence()
            .filter { it > last && it <= until }
            .map { it to basalBetween(basal, last, it) }
            .firstOrNull { (time, units) -> time - last >= ZERO_DROP_MIN_MS && units >= ZERO_DROP_MIN_U }
    }
    val perTotal = totals.mapIndexed { i, total ->
        val previousLast = if (i > 0) lastDose.getOrNull(i - 1) else null
        val from = if (previousLast != null) maxOf(previousLast, dropAfter[i - 1]?.first ?: previousLast)
        else zeroStarts.lastOrNull { it < total.first - windowMs } ?: basal.first().timestamp
        basalBetween(basal, from, minOf(total.first, now))
    }
    return TotalsBasal(perTotal, dropAfter.filterNotNull())
}

// Within each 10-minute run, the newest dose is index 0 (closest to the anchor). Older doses stack further up.
internal fun smbStackIndex(timestamps: List<Long>, windowMs: Long = 35 * 60_000L): List<Int> {
    if (timestamps.isEmpty()) return emptyList()
    val order = timestamps.indices.sortedBy { timestamps[it] }
    val index = IntArray(timestamps.size)
    var anchor = Long.MIN_VALUE
    var bucketStart = 0
    fun close(end: Int) {
        val count = end - bucketStart
        for (i in 0 until count) index[order[bucketStart + i]] = count - i - 1
    }
    for (pos in order.indices) {
        val time = timestamps[order[pos]]
        if (anchor != Long.MIN_VALUE && time - anchor >= windowMs) {
            close(pos)
            bucketStart = pos
        }
        if (anchor == Long.MIN_VALUE || time - anchor >= windowMs) anchor = time
    }
    close(order.size)
    return index.toList()
}

/** Newest time in each stack bucket. Older doses draw on that column instead of their own time. */
internal fun smbColumnTimes(timestamps: List<Long>, windowMs: Long = 35 * 60_000L): List<Long> {
    if (timestamps.isEmpty()) return emptyList()
    val result = LongArray(timestamps.size)
    val order = timestamps.indices.sortedBy { timestamps[it] }
    var anchor = Long.MIN_VALUE
    var start = 0
    fun close(end: Int) {
        if (end <= start) return
        val newest = timestamps[order[end - 1]]
        for (i in start until end) result[order[i]] = newest
    }
    for (pos in order.indices) {
        val time = timestamps[order[pos]]
        if (anchor != Long.MIN_VALUE && time - anchor >= windowMs) {
            close(pos)
            start = pos
        }
        if (anchor == Long.MIN_VALUE || time - anchor >= windowMs) anchor = time
    }
    close(order.size)
    return result.toList()
}

/** Arrow at an SMB (or zero bolus) time. The tip points up. [pinToBottom] sits it on the bottom edge of the graph. */
class SmbArrows(
    private val items: List<SmbStackItem>,
    private val pinToBottom: Boolean = false,
    /** Size of the BGL arrow, 1 = an SMB arrow. A zero bolus uses a larger one. */
    private val scale: Float = 1f,
) : Decoration {

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val xStep = ranges.xStep
            val yRange = ranges.getYRange(Axis.Position.Vertical.Start)
            val yLength = yRange.length
            if (xStep == 0.0 || yLength == 0.0) return
            for (item in items) {
                val canvasX = layerBounds.left +
                    layerDimensions.startPadding +
                    layerDimensions.xSpacing * ((item.x - ranges.minX) / xStep).toFloat() -
                    scroll
                if (canvasX < layerBounds.left || canvasX > layerBounds.right) continue
                with(mutableDrawScope) {
                    // Sizes follow the 3426 graph (PointsWithLabelGraphSeries Shape.SMB), where d is one scaled
                    // pixel unit (1 sp). Baseline arrow: 6d wide, 5d tall, shaft 4.5d x dose units. BGL arrow:
                    // 10.8d tall, 3.6d wide, fixed 4.5d shaft, tip just under the BGL dot (dot is 6 dp across).
                    val d = 1.sp.toPx()
                    val unit = 18.sp.toPx() * 0.25f
                    val tip: Float
                    val base: Float
                    val foot: Float
                    val stroke: Float
                    val half: Float
                    if (pinToBottom) {
                        val units = item.stemUnits.coerceAtLeast(1)
                        val markAnchor = item.anchorY
                        if (markAnchor != null) {
                            // 3426: the baseline arrow's tip sits on the bottom of the green band (the low mark), its shaft
                            // runs down from the head by dose units. (It used to sit on the bottom edge of the whole graph.)
                            tip = layerBounds.bottom - layerBounds.height * ((markAnchor - yRange.minY) / yLength).toFloat()
                            // A mirrored arrow (the red steps arrow, 2026-10-29) meets the SMB arrow tip to tip and rises instead
                            val dir = if (item.mirrored) -1f else 1f
                            base = tip + dir * 5f * d
                            foot = base + dir * unit * units
                        } else {
                            foot = layerBounds.bottom - 2f
                            base = foot - unit * units
                            tip = base - 5f * d
                        }
                        stroke = if (units >= 4) 4f else 2f
                        half = 3f * d
                    } else {
                        val anchorY = item.anchorY ?: return@with
                        val dotY = layerBounds.bottom - layerBounds.height * ((anchorY - yRange.minY) / yLength).toFloat()
                        tip = dotY + 4.dp.toPx()
                        base = tip + 10.8f * d * scale
                        foot = base + unit * scale
                        stroke = 2f * scale
                        half = 1.8f * d * scale
                    }
                    val path = Path().apply {
                        moveTo(canvasX, tip)
                        lineTo(canvasX + half, base)
                        lineTo(canvasX - half, base)
                        close()
                    }
                    drawPath(path, item.color)
                    drawLine(item.color, Offset(canvasX, base), Offset(canvasX, foot), strokeWidth = stroke)
                }
            }
        }
    }
}

/**
 * A small dot at each carb split or delayed bolus check that gave nothing (2026-11-18, per explicit request), in the insulin
 * colour, the colour of a meal bolus. [points] are minutes from minTimestamp, like the other marks, with the BG reading nearest
 * that time. 2026-11-21, per explicit request: the dot sits just above that BG dot (it was a row at the top of the graph,
 * which went unseen); without a reading, or off the scale, it keeps to the top or bottom edge.
 * The 3426 app draws the same dot (Shape.DOSE_CHECK_DOT) in its magenta.
 */
class DoseCheckDots(
    private val points: List<Pair<Double, Double?>>,
    private val color: Color,
) : Decoration {

    override fun drawOverLayers(context: CartesianDrawingContext) {
        if (points.isEmpty()) return
        with(context) {
            val xStep = ranges.xStep
            if (xStep == 0.0) return
            val yRange = ranges.getYRange(Axis.Position.Vertical.Start)
            with(mutableDrawScope) {
                val radius = 2.5.dp.toPx()
                val top = layerBounds.top + 6.dp.toPx()
                for ((x, bg) in points) {
                    val canvasX = layerBounds.left +
                        layerDimensions.startPadding +
                        layerDimensions.xSpacing * ((x - ranges.minX) / xStep).toFloat() -
                        scroll
                    if (canvasX < layerBounds.left || canvasX > layerBounds.right) continue
                    // Just above the BG dot (6 dp across): its centre, half the dot, a gap and this dot's radius
                    val y = if (bg == null || yRange.length == 0.0) top
                    else (layerBounds.bottom - layerBounds.height * ((bg - yRange.minY) / yRange.length).toFloat() - 3.dp.toPx() - 3.dp.toPx() - radius)
                        .coerceIn(top, layerBounds.bottom - radius)
                    drawCircle(color, radius, Offset(canvasX, y))
                }
            }
        }
    }
}

/**
 * Text layouts each label measurer keeps. The default is 8, and a graph can show more labels than that at once
 * (notes, arrows, SMB numbers), so every draw frame re-laid-out the text and scrolling the synced graphs got slow.
 */
internal const val LABEL_TEXT_CACHE_SIZE = 128

/** Full SMB label size. Used when the window is 500 dp tall or taller. 9.6 sp = 80% of the old 12 sp (7.2 sp was too small). */
internal const val SMB_LABEL_FULL_SP = 9.6f

/** Window height where SMB labels are full size. Shorter windows use a smaller label. */
internal const val SMB_LABEL_REFERENCE_HEIGHT_DP = 500f

/**
 * SMB label size for the main graph and graph 2.
 * At a window height of 500 dp the size is [SMB_LABEL_FULL_SP]. A shorter window scales it down by the same
 * fraction. A taller window stays at [SMB_LABEL_FULL_SP].
 */
internal fun smbLabelSize(screenHeightDp: Float): TextUnit {
    if (screenHeightDp <= 0f) return SMB_LABEL_FULL_SP.sp
    val scale = (screenHeightDp / SMB_LABEL_REFERENCE_HEIGHT_DP).coerceAtMost(1f)
    return (SMB_LABEL_FULL_SP * scale).sp
}

/** How much larger the SMB labels are in large mode (2026-12-04, per explicit request). */
internal const val SMB_LABEL_LARGE_MODE_FACTOR = 1.5f

@Composable
internal fun rememberSmbLabelSize(): TextUnit {
    val heightPx = LocalWindowInfo.current.containerSize.height
    val heightDp = with(LocalDensity.current) { heightPx.toDp().value }
    val size = smbLabelSize(heightDp)
    return if (largeModeOn()) size * SMB_LABEL_LARGE_MODE_FACTOR else size
}

class SmbStackLabels(
    private val items: List<SmbStackItem>,
    private val textMeasurer: TextMeasurer,
    private val pinToBottom: Boolean,
    private val stackStepFraction: Float = 0.6f,
    private val labelSize: TextUnit = 12.sp,
    private val onBounds: ((List<Pair<SmbStackItem, Rect>>) -> Unit)? = null,
) : Decoration {

    override fun drawOverLayers(context: CartesianDrawingContext) {
        onBounds?.invoke(emptyList())
        val hitBounds = mutableListOf<Pair<SmbStackItem, Rect>>()
        with(context) {
            val xStep = ranges.xStep
            if (xStep == 0.0) return
            // A stack that carries second lines steps two lines apart, so an older label never overlaps a newer one's second line.
            val twoLine = items.any { it.subLabel != null }
            for (item in items) {
                if (item.label.isEmpty()) continue
                val style = TextStyle(color = item.color, fontSize = labelSize, fontWeight = FontWeight.Bold)
                val xValue = item.columnX ?: item.x
                val canvasX = layerBounds.left +
                    layerDimensions.startPadding +
                    layerDimensions.xSpacing * ((xValue - ranges.minX) / xStep).toFloat() -
                    scroll
                if (canvasX < layerBounds.left || canvasX > layerBounds.right) continue
                val layout = textMeasurer.measure(item.label, style)
                val steep = item.columnX != null
                val step = layout.size.height * if (steep) 1.2f else stackStepFraction * (if (twoLine) 2f else 1f)
                val drawX = canvasX - if (steep) item.stackIndex * 4f else 0f
                val yRange = ranges.getYRange(Axis.Position.Vertical.Start)
                val yLength = yRange.length
                val anchor = if (pinToBottom || item.anchorY == null || yLength == 0.0) {
                    layerBounds.bottom - 4f
                } else {
                    layerBounds.bottom - layerBounds.height * ((item.anchorY - yRange.minY) / yLength).toFloat()
                }
                with(mutableDrawScope) {
                    val top = if (item.belowAnchor) {
                        anchor + 16.dp.toPx()
                    } else {
                        anchor - layout.size.height - item.stackIndex * step
                    }
                    drawText(layout, topLeft = Offset(drawX - layout.size.width / 2f, top))
                    if (onBounds != null) hitBounds.add(item to Rect(
                        drawX - layout.size.width / 2f, top,
                        drawX + layout.size.width / 2f, top + layout.size.height,
                    ).inflate(8.dp.toPx()))
                    item.subLabel?.let { sub ->
                        val subLayout = textMeasurer.measure(sub, TextStyle(color = item.subColor, fontSize = labelSize, fontWeight = FontWeight.Bold))
                        drawText(subLayout, topLeft = Offset(drawX - subLayout.size.width / 2f, top - subLayout.size.height))
                    }
                }
            }
        }
        onBounds?.invoke(hitBounds)
    }
}

/** Down arrows in the top part of the graph. The label is the trigger time, and only the first of a group has one. */
class NoteArrows(
    private val items: List<SmbStackItem>,
    private val textMeasurer: TextMeasurer,
) : Decoration {

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val xStep = ranges.xStep
            if (xStep == 0.0) return
            for (item in items) {
                val canvasX = layerBounds.left +
                    layerDimensions.startPadding +
                    layerDimensions.xSpacing * ((item.x - ranges.minX) / xStep).toFloat() -
                    scroll
                if (canvasX < layerBounds.left || canvasX > layerBounds.right) continue
                val shaftStart = layerBounds.top + layerBounds.height * 0.22f
                val shaftEnd = shaftStart + 16f
                val tip = shaftEnd + 12f
                val half = 5f
                val path = Path().apply {
                    moveTo(canvasX, tip)
                    lineTo(canvasX + half, shaftEnd)
                    lineTo(canvasX - half, shaftEnd)
                    close()
                }
                with(mutableDrawScope) {
                    drawLine(item.color, Offset(canvasX, shaftStart), Offset(canvasX, shaftEnd), strokeWidth = 2f)
                    drawPath(path, item.color)
                    if (item.label.isNotEmpty()) {
                        val style = TextStyle(color = item.color, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        val layout = textMeasurer.measure(item.label, style)
                        drawText(layout, topLeft = Offset(canvasX - layout.size.width / 2f, shaftStart - layout.size.height))
                    }
                }
            }
        }
    }
}

@Composable
fun rememberNowLine(minTimestamp: Long, nowTimestamp: Long, color: Color): NowLine {
    return remember(minTimestamp, nowTimestamp, color) {
        NowLine(nowX = timestampToX(nowTimestamp, minTimestamp), color = color)
    }
}

/**
 * Holder for the latest visible x-range, written from [VisibleRangeReporter.drawOverLayers] on
 * every draw pass.
 *
 * Deliberately NOT a Compose `State`: writing Compose state synchronously from the draw phase
 * fights with Vico's own gesture-driven scroll/zoom mutations — the resulting invalidate-during-draw
 * starves pinch-zoom gesture recognition (observed: zoom became unresponsive). A [StateFlow] write
 * invalidates nothing: it only schedules the collector, which runs after the draw pass and writes
 * real Compose state there. Equal values are not emitted, so a redraw without scroll or zoom (or no
 * draw at all, e.g. the app in background) wakes nobody. Do not replace this with a polling loop.
 */
class VisibleRangeHolder {
    private val _value = MutableStateFlow<Pair<Double, Double>?>(null)
    val value: StateFlow<Pair<Double, Double>?> = _value.asStateFlow()

    /**
     * The time x = 0 stands for in the model that drew [value] (see [GRAPH_ORIGIN_MS]), null when the model carries none.
     * Set before [value], so a collector of [value] always finds the matching one here.
     */
    var originMs: Long? = null
        private set

    fun report(range: Pair<Double, Double>, origin: Long?) {
        originMs = origin
        _value.value = range
    }
}

/**
 * The time (ms) that x = 0 stands for in a chart model (2026-11-19, per explicit request). The overview's time range can move
 * before a chart's model is rebuilt - after 10.6 h away it moved 10 hours while the IOB graph still drew its old model - so x
 * values read off a drawn chart are turned into times with the start its own model was built from, never the current one.
 */
internal val GRAPH_ORIGIN_MS = ExtraStore.Key<Long>()

/**
 * Reports the currently visible x-range (same "minutes from minTimestamp" unit as [timestampToX])
 * into [holder] on every draw pass. Purely observational — draws nothing, and never touches
 * Compose state directly (see [VisibleRangeHolder]).
 *
 * Inverse of [NowLine]'s x-value-to-canvas transform: canvasX = layerBounds.left + startPadding +
 * xSpacing * ((x - minX) / xStep) - scroll. Solving for x at the left/right edges of layerBounds
 * gives the visible x-range.
 */
class VisibleRangeReporter(
    private val holder: VisibleRangeHolder
) : Decoration {

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val xStep = ranges.xStep
            val xSpacing = layerDimensions.xSpacing
            if (xStep == 0.0 || xSpacing <= 0f) return

            val visibleMinX = ranges.minX + xStep * (scroll - layerDimensions.startPadding) / xSpacing
            val visibleWidth = xStep * layerBounds.width / xSpacing
            holder.report(visibleMinX to (visibleMinX + visibleWidth), model.extraStore.getOrNull(GRAPH_ORIGIN_MS))
        }
    }

    // No equals/hashCode overrides on purpose. Vico compares decorations to decide what to redraw,
    // and this one must compare by identity: two reporters writing to different holders are not
    // interchangeable. A plain (non-data) class already gets exactly that from Any - reference
    // equality and an identity hash - on every platform. The previous explicit pair said the same
    // thing through System.identityHashCode, which does not exist outside the JVM.
}

/**
 * Remember a [VisibleRangeReporter] decoration that writes the visible x-range into [holder]
 * on every draw pass.
 */
@Composable
fun rememberVisibleRangeReporter(holder: VisibleRangeHolder): VisibleRangeReporter {
    return remember(holder) { VisibleRangeReporter(holder) }
}

/**
 * A graph's layout as last drawn, without the zoom, so a scroll place can be turned into a time and back (2026-10-24, per
 * explicit request). Vico sizes each graph from its largest point marker: half of it is added at each end, and it sets the
 * width of one x step. The BG graph has big markers and the lower graphs small ones, so the same scroll pixels or zoom factor
 * meant a different time on each graph. The graphs are kept together in times through this instead.
 *
 * The zoom multiplies [baseSpacing] and [baseScalableStart]; [unscalableStart] (the marker part) stays the same.
 */
class ChartGeometry(
    val minX: Double,
    val xStep: Double,
    val baseSpacing: Float,
    val baseScalableStart: Float,
    val unscalableStart: Float,
    /** Width of the drawing area in px, 0 when not known (2026-11-19, for the minutes-shown log) */
    val layerWidth: Float = 0f
) {

    private fun startPadding(zoom: Float): Float = unscalableStart + baseScalableStart * zoom

    /** Minutes the drawing area shows at this [zoom], or null without a known width (2026-11-19). */
    fun minutesShown(zoom: Float): Double? =
        if (layerWidth > 0f && zoom > 0f && baseSpacing > 0f) layerWidth * xStep / (baseSpacing * zoom) else null

    /** The layout in one line for the graph sync log: minutes shown, width, x step and spacing (2026-11-19). */
    fun describe(zoom: Float): String =
        "shown=${minutesShown(zoom)?.let { (it * 10).toLong() / 10.0 } ?: "?"} min width=${layerWidth.toInt()}px " +
            "xStep=$xStep spacing=$baseSpacing"

    /** The x value (minutes from the axis start) at the left edge for this [scroll] at this [zoom]. */
    fun xAt(scroll: Float, zoom: Float): Double = minX + xStep * (scroll - startPadding(zoom)) / (baseSpacing * zoom)

    /** The scroll that puts [x] at the left edge at this [zoom]. */
    fun scrollFor(x: Double, zoom: Float): Float = (startPadding(zoom) + baseSpacing * zoom * (x - minX) / xStep).toFloat()
}

/** Written on each draw by [ChartGeometryReporter] and read by the scroll and zoom sync. A plain field, not Compose state. */
class ChartGeometryHolder {

    var value: ChartGeometry? = null

    /**
     * How many times the graph has been drawn (2026-12-19, for the graph sync log). A plain counter, not Compose state,
     * so reading it starts no recomposition. It says whether the graph was drawn again between two ticks of the sync.
     */
    var draws: Int = 0
}

/**
 * Records the graph's layout ([ChartGeometry]) into [holder] on each draw. Draws nothing and touches no Compose state, the
 * same rule as [VisibleRangeReporter], so it is safe on the BG graph's pinch zoom.
 */
class ChartGeometryReporter(private val holder: ChartGeometryHolder) : Decoration {

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val xStep = ranges.xStep
            if (xStep == 0.0 || zoom <= 0f || layerDimensions.xSpacing <= 0f) return
            holder.draws++
            holder.value = ChartGeometry(
                minX = ranges.minX,
                xStep = xStep,
                baseSpacing = layerDimensions.xSpacing / zoom,
                baseScalableStart = layerDimensions.scalableStartPadding / zoom,
                unscalableStart = layerDimensions.unscalableStartPadding,
                layerWidth = layerBounds.width
            )
        }
    }
}

/** Remember a [ChartGeometryReporter] for [holder], or null when there is no holder. */
@Composable
fun rememberChartGeometryReporter(holder: ChartGeometryHolder?): ChartGeometryReporter? =
    remember(holder) { holder?.let { ChartGeometryReporter(it) } }

/**
 * The [scroll] of a graph laid out as [from] (at zoom [fromZoom]) turned into the scroll that shows the same time at the
 * left edge of a graph laid out as [to] (at [toZoom]). Without both layouts it is returned as it is.
 */
fun convertScroll(scroll: Float, from: ChartGeometry?, fromZoom: Float, to: ChartGeometry?, toZoom: Float): Float =
    convertScrollOrNull(scroll, from, fromZoom, to, toZoom) ?: scroll

/**
 * [scroll] of [from] in [to]'s own pixels, or null when it cannot be worked out.
 *
 * Null where [convertScroll] gives the scroll back unchanged. A caller that only compares may use the unchanged
 * value, but a caller that WRITES must not: the two graphs have different widths, so the main graph's pixels put a
 * lower graph in the wrong place, and the sync then reads that as the graph moving itself and copies over it
 * (2026-12-19, found on the desktop: the IOB graph kept jumping back to the main graph's own scroll value).
 */
fun convertScrollOrNull(scroll: Float, from: ChartGeometry?, fromZoom: Float, to: ChartGeometry?, toZoom: Float): Float? {
    if (from == null || to == null || !scroll.isFinite() || fromZoom <= 0f || toZoom <= 0f) return null
    val converted = to.scrollFor(from.xAt(scroll, fromZoom), toZoom)
    return if (converted.isFinite()) converted else null
}

/** A zoom factor for [from] turned into the factor that shows the same minutes per width on [to]. */
fun convertZoom(zoom: Float, from: ChartGeometry?, to: ChartGeometry?): Float {
    if (from == null || to == null || !zoom.isFinite() || zoom <= 0f || to.baseSpacing <= 0f) return zoom
    val converted = zoom * from.baseSpacing / to.baseSpacing
    return if (converted.isFinite() && converted > 0f) converted else zoom
}

// =========================================================================
// Nice-numbers axis scaling ("Nice Numbers for Graph Labels", Paul Heckbert)
// =========================================================================
//
// Vico's default Y-axis item placer divides a fixed [minY, maxY] range into evenly-spaced
// ticks with no rounding, so an arbitrary data-driven range (e.g. 12.39..57.39) produces ugly
// tick labels (12.39, 27.39, 42.39...). These helpers snap axis bounds and tick spacing to
// round numbers (1, 2, 5, 10, 20, 50... times a power of ten) instead.

/** A "nice" axis range: bounds and tick spacing all rounded to 1/2/5/10 x 10^n. */
data class NiceScale(val min: Double, val max: Double, val step: Double)

/**
 * Rounds [range] to a value of the form 1/2/2.5/5/10 x 10^n. [round] chooses the nearest such
 * value (used for tick spacing) vs. always rounding up (used for axis bounds, so the bound never
 * clips inside the data). [range] must be > 0.
 *
 * The round-up variant includes a 2.5 tier (a known variant of Heckbert's original {1,2,5,10}
 * set) to avoid an overly coarse jump between the 2 and 5 tiers — e.g. without it, a BG max of
 * 210 would round all the way up to 300 (skipping straight from a 50-step scale to a 100-step
 * one); with it, 210 rounds to 250 first, only reaching 300 once the value exceeds 250.
 */
private fun niceNum(range: Double, round: Boolean): Double {
    val exponent = floor(log10(range))
    val fraction = range / 10.0.pow(exponent)
    val niceFraction = if (round) {
        when {
            fraction < 1.5 -> 1.0
            fraction < 3.0 -> 2.0
            fraction < 7.0 -> 5.0
            else           -> 10.0
        }
    } else {
        when {
            fraction <= 1.0 -> 1.0
            fraction <= 2.0 -> 2.0
            fraction <= 2.5 -> 2.5
            fraction <= 5.0 -> 5.0
            else            -> 10.0
        }
    }
    return niceFraction * 10.0.pow(exponent)
}

/**
 * Standard nice-ify: snaps [min, max] and the tick spacing to round numbers. Free-range, no
 * zero or pivot anchoring — used for series like VAR_SENSITIVITY and HEART_RATE.
 */
fun niceScale(min: Double, max: Double, maxTickCount: Int = 5): NiceScale {
    val low = if (min.isFinite()) min else 0.0
    val high = if (max.isFinite()) max else low
    val safeMax = if (high > low) high else low + 1.0
    val range = niceNum(safeMax - low, round = false)
    val step = niceNum(range / (maxTickCount - 1), round = true)
    return NiceScale(floor(low / step) * step, ceil(safeMax / step) * step, step)
}

/** Rounds [value] up to the nearest nice number (1/2/5/10 x 10^n). Used for a lone axis bound. */
fun niceUp(value: Double): Double {
    if (value <= 0.0) return 0.0
    return niceNum(value, round = false)
}

/**
 * Rounds [value] (expected negative) further negative to the nearest nice magnitude — e.g.
 * -0.3 -> -0.5, -0.07 -> -0.1 (but -0.05 is already nice and is left unchanged). Used to give a
 * small negative excursion its own clean bound, decoupled from a much larger positive-side scale
 * (see [zeroFloorNiceRange]).
 */
fun niceNegativeSliver(value: Double): Double {
    if (value >= 0.0) return 0.0
    return -niceNum(-value, round = false)
}

/**
 * Minimum half-width for SENSITIVITY's pivot scale (see [niceScaleAroundPivot]'s `minDeviation`
 * param) — below this, snap to a fixed 95%/100%/105% scale instead of nice-ifying a near-zero
 * deviation (e.g. a SENS ratio sitting flat around 100%).
 */
const val SENS_MIN_DEVIATION = 5.0

/**
 * Nice-ify a symmetric deviation around [pivot] (e.g. SENSITIVITY around 100%, DEV_SLOPE
 * around 0), so [pivot] always lands exactly in the middle of the axis. Nice-ifying [min, max]
 * directly (via [niceScale]) would not preserve that centering.
 */
fun niceScaleAroundPivot(min: Double, max: Double, pivot: Double, maxTickCount: Int = 5, minDeviation: Double = 0.0): NiceScale {
    val safeMin = if (min.isFinite()) min else pivot
    val safeMax = if (max.isFinite()) max else pivot
    val rawDeviation = maxOf(abs(pivot - safeMin), abs(safeMax - pivot))
    // Below the floor (e.g. SENS sitting flat around 100%): snap to a fixed 3-tick scale
    // (pivot-minDeviation, pivot, pivot+minDeviation) instead of nice-ifying a near-zero range,
    // which would otherwise produce an overly tight, non-round scale (e.g. 99/99.5/100/100.5/101).
    if (minDeviation > 0.0 && rawDeviation <= minDeviation) return NiceScale(pivot - minDeviation, pivot + minDeviation, minDeviation)
    val deviation = if (rawDeviation > 0.0) rawDeviation else 1.0
    val niceDeviation = niceNum(deviation, round = false)
    val step = niceNum(2 * niceDeviation / (maxTickCount - 1), round = true)
    val steppedDeviation = ceil(niceDeviation / step) * step
    return NiceScale(pivot - steppedDeviation, pivot + steppedDeviation, step)
}

/**
 * Series that are 0-floored by default (see [zeroFloorNiceRange]): mostly-positive, allowing a
 * disparity-aware negative excursion without ever centering zero. IOB follows the same rule but
 * isn't included here — its basal-overlay combo graph has its own dedicated range computation
 * (SecondaryGraphCompose's `primaryYMaxResult`) that calls [zeroFloorNiceRange] directly.
 */
val ZERO_FLOOR_SERIES_TYPES = setOf(SeriesType.BGI, SeriesType.DEVIATIONS, SeriesType.ACTIVITY, SeriesType.STEPS, SeriesType.ABS_IOB)

/**
 * AutoISF axis used by the UK graphs. The highest factor touches the top.
 * The bottom is the mirror of that peak around 1.0, so 1.0 stays in the middle.
 * A flat line at 1.0 gets a tiny gap so the axis does not collapse.
 */
fun isfAxis(peak: Double): NiceScale {
    val safePeak = if (peak.isFinite()) peak else 1.0
    val maxY = if (safePeak <= 1.0) 1.0 + 1.0e-6 else safePeak
    val minY = 2.0 - maxY
    return NiceScale(minY, maxY, (maxY - minY) / (SECONDARY_GRAPH_TICK_COUNT - 1).toDouble())
}

/**
 * IOB threshold axis. The largest absolute value touches the top and the bottom,
 * so zero stays in the middle, the same way the UK IOB threshold line is scaled.
 */
fun iobThAxis(min: Double, max: Double): NiceScale {
    val peak = iobThPeak(listOf(min, max))
    return NiceScale(-peak, peak, (2.0 * peak) / (SECONDARY_GRAPH_TICK_COUNT - 1).toDouble())
}

/** SMB delivery ratio fills the bottom half at 1.0. */
const val SMB_DELIVERY_SCALE_MAX = 1.0

/** Acceleration weight is stored as 0 to 1. 1.0 is 100% and fills the bottom half. */
const val ACCE_WEIGHT_SCALE_MAX = 1.0

/** Post-meal weight setting. 0.20 fills the bottom half. */
const val PP_WEIGHT_SCALE_MAX = 0.20

/**
 * Largest absolute IOB threshold in [values], at least 0.1.
 * That peak is the top and the bottom of [iobThAxis], so zero stays in the middle.
 */
fun iobThPeak(values: List<Double>): Double {
    val raw = values.maxOfOrNull { abs(it) } ?: 0.1
    return if (raw.isFinite()) raw.coerceAtLeast(0.1) else 0.1
}

/**
 * Place one reading in the bottom half of an IOB threshold axis.
 * Zero sits on the bottom edge. [scaleMax] sits on the middle, where the IOB threshold is zero.
 * A value past [scaleMax] stays on that middle line.
 */
fun bottomHalfY(value: Double, scaleMax: Double, axisMin: Double): Double {
    if (!value.isFinite() || !scaleMax.isFinite() || scaleMax <= 0.0 || !axisMin.isFinite()) return axisMin
    val fraction = (value / scaleMax).coerceIn(0.0, 1.0)
    if (fraction == 1.0) return 0.0
    return axisMin * (1.0 - fraction)
}

/** AutoISF factor lines. They sit around 1.0, so the axis is centered there. */
val AUTO_ISF_SERIES_TYPES = setOf(
    SeriesType.ACCE_ISF,
    SeriesType.BG_ISF,
    SeriesType.PP_ISF,
    SeriesType.DURA_ISF,
    SeriesType.FINAL_ISF
)

/**
 * Zero-floor axis range, disparity-aware: when the negative excursion is tiny relative to the
 * positive side (ratio >= [disparityRatio]), one shared nice tick spacing across the whole
 * range would make the small negative part look arbitrary — so the two sides are nice-ified
 * independently instead (a small negative sliver just large enough to show the excursion, plus
 * a normal positive-side scale). When the two sides are comparable in magnitude, a single
 * unified nice scale spans the whole range, negative and positive sharing the same tick step.
 * Used for IOB and [ZERO_FLOOR_SERIES_TYPES].
 */
fun zeroFloorNiceRange(dataMin: Double, dataMax: Double, maxTickCount: Int = 5, disparityRatio: Double = 10.0): NiceScale {
    if (!dataMin.isFinite() || !dataMax.isFinite()) return niceScale(0.0, 1.0, maxTickCount)
    if (dataMin >= 0.0) return niceScale(0.0, dataMax, maxTickCount)
    val absMin = -dataMin
    val ratio = if (absMin > 0.0) dataMax / absMin else Double.MAX_VALUE
    return if (ratio >= disparityRatio) {
        val niceMax = niceUp(dataMax)
        val niceMin = niceNegativeSliver(dataMin)
        val step = niceNum(niceMax / (maxTickCount - 1), round = true)
        NiceScale(niceMin, niceMax, step)
    } else {
        niceScale(dataMin, dataMax, maxTickCount)
    }
}

// =========================================================================
// Activity overlay scaling
// =========================================================================

/**
 * Fraction of the space above the zero line that the activity overlay's positive peak may use.
 *
 * The activity curve is never the primary series of a graph — it is always drawn on top of another
 * series (BG or IOB), inside that host's own axis, and its own axis is never shown. So it only
 * needs to stay inside the frame and keep a readable height; it deliberately does not fill the
 * host's full range.
 */
const val ACTIVITY_HEIGHT_FRACTION = 0.8

/**
 * Linear map of an activity curve into a host graph's Y coordinates: activity 0 is drawn at
 * [zeroLevel], and one unit of activity is [scale] host units. See [activityOverlayScale].
 */
data class ActivityOverlayScale(val zeroLevel: Double, val scale: Double) {

    /** Host-axis Y coordinate for an activity [value]. */
    fun map(value: Double) = zeroLevel + value * scale
}

/**
 * Scale factor for drawing the insulin activity curve inside a host graph's axis.
 *
 * The activity overlay has no axis of its own — Vico only has a start and an end vertical axis and
 * both are already taken on every graph that shows activity, so the points must be converted into
 * the host axis' own units before they reach the model. This computes that conversion.
 *
 * The host scale is never modified to fit the activity. The caller passes the room that already
 * exists on each side of [zeroLevel] and the result is sized to fit inside it:
 * - positive side: the nice-ified activity max plots at [heightFraction] of [roomAbove], leaving a
 *   margin below the top of the host graph.
 * - negative side: the nice-ified activity min plots at most at [roomBelow] below [zeroLevel]. No
 *   margin here — [roomBelow] is already small, and a negative excursion is the rare case.
 *
 * One single factor is used for both sides, so the curve stays linear. The smaller of the two
 * limits wins — meaning a deep negative excursion shrinks the whole curve rather than clipping it.
 * A window holding only negative activity is scaled by its negative side alone.
 *
 * When [roomBelow] is 0 the negative side is ignored and the positive side keeps its full scale;
 * the negative tail is then clipped at the host's floor. This is reachable on the BG graph: the BG
 * axis floor is `floor(dataMin / step) * step` and `dataMin` is itself floored at the low mark, so
 * a low mark that is an exact multiple of the step (80/90/100 mg/dL, 4.0/5.0 mmol/L) lands the axis
 * floor exactly on the low mark whenever the visible window holds no BG below it. Accepted: the
 * alternative would move the BG scale, which must stay untouched.
 *
 * [activityMin] and [activityMax] are taken from the visible window only, like every other scale in
 * these graphs. They are nice-ified ([zeroFloorNiceRange]) even though no label is ever drawn from
 * them, so the curve's height steps in discrete jumps instead of wobbling on every scroll tick.
 *
 * A window whose activity is zero everywhere returns a zero scale, so the caller draws nothing.
 */
fun activityOverlayScale(
    activityMin: Double,
    activityMax: Double,
    zeroLevel: Double,
    roomAbove: Double,
    roomBelow: Double,
    heightFraction: Double = ACTIVITY_HEIGHT_FRACTION
): ActivityOverlayScale {
    // Activity is zero across the whole window (no insulin on board) — there is no curve to draw.
    // This has to be caught before the nice-ification: zeroFloorNiceRange(0.0, 0.0) comes back as
    // 0..1, because niceScale widens a zero-width range by 1 so that it always has a usable tick
    // step. That would give a positive scale and draw a flat line on [zeroLevel] — on the BG graph
    // that is the low mark, the bottom edge of the in-range belt, where it reads as a second
    // target line.
    if (activityMin == 0.0 && activityMax == 0.0) return ActivityOverlayScale(zeroLevel, 0.0)
    val nice = zeroFloorNiceRange(activityMin, activityMax, SECONDARY_GRAPH_TICK_COUNT)
    val positiveLimit = if (nice.max > 0.0) roomAbove * heightFraction / nice.max else Double.MAX_VALUE
    val negativeLimit = if (nice.min < 0.0 && roomBelow > 0.0) roomBelow / -nice.min else Double.MAX_VALUE
    val scale = minOf(positiveLimit, negativeLimit)
    // Both sides unconstrained means there is nothing to draw (no data, or no room at all on the
    // only side that has data) — a zero scale makes the caller skip the series.
    return ActivityOverlayScale(zeroLevel, if (scale == Double.MAX_VALUE) 0.0 else maxOf(scale, 0.0))
}

// Upstream helpers taken in the 2026-11-26 dev41 merge, for its belt graph and its new tests

/**
 * The second tier of the overview graphs, at a little more than half the strength of its colour: what
 * the loop calculates or guesses. On BG the basal, the SMBs and the profile switch, on the belt the COB
 * failover dots, and every series line on the graphs below BG (IOB, COB and the others). BG, boluses,
 * carbs and meter values are the first tier, at full colour. A line that runs the whole width at full
 * colour has more ink than all the BG dots together, and drew the eye away from BG.
 */
internal const val SECOND_TIER_ALPHA = 0.6f

/**
 * The grid of the overview graphs, the lines at the axis labels and the hour lines: round dots in the
 * grid colour with space between them. Much less ink than a solid line, while each dot stays crisp, so
 * the grid is there when you look for it and does not pull the eye. Round dots and not dashes, so it is
 * not mistaken for the dashed "now" line or the profile basal. The baselines (BG 0, the zero line) stay
 * solid: they are the floor the areas stand on, not grid.
 */
@Composable
internal fun rememberGridLine(): LineComponent {
    val color = AapsTheme.generalColors.graphGrid
    return remember(color) {
        LineComponent(
            fill = Fill(color.copy(alpha = (color.alpha * GRID_DOT_STRENGTH).coerceAtMost(1f))),
            thickness = GRID_DOT_SIZE,
            shape = DashedShape(shape = CircleShape, dashLength = GRID_DOT_SIZE, gapLength = GRID_DOT_GAP)
        )
    }
}

/** Steps the time labels can use, in minutes: whole hours, half hours and quarter hours. */
internal val TIME_LABEL_STEPS = listOf(60, 30, 15)

/**
 * Least room from one time label to the next, so that labels such as "21:30" do not touch. In sp, so it
 * grows with the font size like the labels do.
 */
internal val MIN_TIME_LABEL_SPACING = 56.sp

/**
 * The step of the time labels: the shortest of [TIME_LABEL_STEPS] that still leaves [minSpacingPx]
 * between two labels at [pxPerMinute]. Whole hours when even they are closer than that; then Vico
 * leaves out labels by itself, as before.
 */
internal fun timeLabelStep(pxPerMinute: Float, minSpacingPx: Float): Int =
    TIME_LABEL_STEPS.lastOrNull { it * pxPerMinute >= minSpacingPx } ?: TIME_LABEL_STEPS.first()

/**
 * The x values of the time labels every [step] minutes from [visibleStart] to [visibleEnd], with one
 * more on each side so a label does not pop in at the edge while scrolling, inside [minX]..[maxX].
 * [hourOffset] is the x of the first whole hour, so the labels fall on whole, half or quarter hours.
 */
internal fun timeLabelValues(visibleStart: Double, visibleEnd: Double, minX: Double, maxX: Double, hourOffset: Int, step: Int): List<Double> {
    val offset = hourOffset % step
    val first = floor((visibleStart - offset) / step) * step + offset
    return generateSequence(first) { it + step }
        .takeWhile { it <= visibleEnd + step }
        .filter { it in minX..maxX }
        .toList()
}

/**
 * The highest basal rate in the visible window, in U/h, or 0.0 when there is no basal. The BG graph
 * scales basal to it, so the highest basal in view has the same height whatever was given earlier
 * in the day.
 *
 * [profile] and [actual] are the processed step series (see [processStepPoints]).
 *
 * They are stored sparsely, only where the rate changes (see `rebuildBasalGraph`). A zoom window
 * inside one constant segment, for example a long zero temp, has no point of either series. So the
 * points in the window are not enough: the rate in effect at the window start ([stepValueAt]) counts
 * too, for both series. A high temp basal that started one minute before the window and runs for two
 * hours is drawn across the whole window, but has no point inside it. There is deliberately no
 * fallback to the whole day's values, which flattened the basal when the window held no point.
 * [maxBasal] is used only when the window holds no basal above zero.
 */
internal fun basalWindowMax(
    profile: List<Pair<Double, Double>>,
    actual: List<Pair<Double, Double>>,
    visibleMinX: Double?,
    visibleMaxX: Double?,
    maxBasal: Double
): Double {
    if (maxBasal <= 0.0) return 0.0
    fun inWindow(x: Double) = visibleMinX == null || visibleMaxX == null || x in visibleMinX..visibleMaxX
    val inside = (profile + actual).filter { inWindow(it.first) }.map { it.second }
    val atStart = listOfNotNull(
        visibleMinX?.let { stepValueAt(profile, it) },
        visibleMinX?.let { stepValueAt(actual, it) }
    )
    return (inside + atStart).maxOfOrNull { abs(it) }?.takeIf { it > 0.0 } ?: maxBasal
}

/** Size of a dot of the grid, see [rememberGridLine]. */
internal val GRID_DOT_SIZE = 1.dp

/** Space between two dots of the grid, see [rememberGridLine]. */
internal val GRID_DOT_GAP = 6.dp


/**
 * The grid dots are this many times as strong as the theme's grid colour, which is made for solid lines
 * (the baselines and the ticks keep it). A dot covers far less than a line, so it can be crisp, and the
 * gaps keep the grid light.
 */
internal const val GRID_DOT_STRENGTH = 1.5f
