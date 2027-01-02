package app.aaps.ui.compose.overview.graphs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.endOf
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BgRange
import app.aaps.core.interfaces.overview.graph.BolusGraphPoint
import app.aaps.core.interfaces.overview.graph.BolusType
import app.aaps.core.interfaces.overview.graph.CalibrationGraphPoint
import app.aaps.core.interfaces.overview.graph.CarbsGraphPoint
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.interfaces.overview.graph.RunningModeSegment
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.overview.graph.TherapyEventGraphPoint
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.LocalDecimalFormatter
import app.aaps.core.ui.compose.LocalProfileUtil
import app.aaps.core.ui.compose.icons.IcBgCheck
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.profileManagement.codedRoleLabel
import app.aaps.ui.compose.overview.chips.toIcon
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import com.patrykandpatrick.vico.compose.cartesian.marker.Interaction
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

// Press and hold on any graph: a dot on the reading in the BG graph, a line in every graph and a pill with the values.

/** Max distance from the finger's time for a reading or value, in ms. */
private const val INSPECT_MATCH_MS = 5 * 60_000L

/**
 * Max distance from the finger's own time for a treatment, in ms.
 *
 * Matched against the finger, not against the reading the pill snapped to: a marker is drawn at its
 * exact time on the BG graph, so a treatment between two readings must still be listed when it is
 * held. The same window as [INSPECT_MATCH_MS], so anything visible under the finger is in the pill.
 */
private const val INSPECT_TREATMENT_MS = INSPECT_MATCH_MS

/** How long the pill stays after the finger is lifted. */
private const val INSPECT_LINGER_MS = 2_000L

/** How long the pill stays after a tap on the treatment belt. Longer than after a hold, so a note can be read. */
private const val INSPECT_TAP_LINGER_MS = 4_000L

/** A long note in the pill is cut after this many lines, so the pill does not grow far into the BG graph. */
private const val PILL_EVENT_MAX_LINES = 2

private val PILL_ICON_SIZE = 14.dp

/** The carbs icon fills more of its box than the insulin icon. */
private val PILL_COB_ICON_SIZE = 12.dp

/**
 * Shared between Vico and the compose side. The [controller] sets [targetX] from the finger; the
 * compose side snaps it to a reading and sets [shownX], [dotValue] and [dotColor].
 */
@Stable
class GraphInspectState {

    /** True from the long press until the finger is lifted. */
    var fingerDown by mutableStateOf(false)

    /** Set by the touch layer. Not a state: only read in callbacks. */
    var pointerDown = false

    /**
     * True from a second finger until every finger is lifted (2026-11-17, per explicit request). Vico's long press follows
     * only the first finger, so on the iPhone it still fired in a pinch whose first finger rested (11:43:13, 11:43:25),
     * opened the pill in the top bar and cut the pinch. A long press is refused while this is set.
     */
    var multiTouch = false

    private var windowFocused = true
    private var layoutSize: IntSize? = null

    /** The graphs' logger, set by [GraphInspectEffects], for the press lines (2026-11-16). */
    var log: (String) -> Unit = {}

    /**
     * Starts a hold at [px] from the graph's own geometry (2026-11-16, per explicit request): the backup for a finger press
     * that the graph library missed, see [graphInspectTouch]. False when a hold runs already or cannot start.
     */
    internal fun startHoldAt(px: Float): Boolean {
        if (fingerDown || !pointerDown || !windowFocused) return false
        val x = xAtPx(px) ?: return false
        targetX = x
        fingerDown = true
        return true
    }

    /** For the press lines in the log */
    internal fun pressState(): String = "pointerDown=$pointerDown focused=$windowFocused graph drawn=${pxPerX > 0f}"

    /** One owner watches the whole graph area, including mouse exit and button release. */
    internal fun onPointerState(pressed: Boolean, startsPress: Boolean = false) {
        val wasPressed = pointerDown
        // A real press in the graphs is proof that the window has focus (2026-11-16, per explicit request, finger and mouse).
        // A late or missed focus update (after a screenshot, Control Center, a return to the app) refused every press until then.
        if (pressed && startsPress && !windowFocused) {
            windowFocused = true
            log("Graph inspect: press while the window counted as unfocused - taken as focused")
        }
        pointerDown = pressed && windowFocused && (wasPressed || startsPress)
        if (!pointerDown) {
            fingerDown = false
        } else if (startsPress || !wasPressed) {
            // A new click must not inherit a hold whose release was lost outside the window.
            fingerDown = false
            onTouchDown()
        }
    }

    /** Desktop focus changes can lose the mouse-up event; discard the held inspection explicitly. */
    fun onWindowFocusChanged(focused: Boolean) {
        if (focused != windowFocused) log("Graph inspect: window focus $focused")
        windowFocused = focused
        if (focused) return
        clearInspection()
    }

    /** Rotation and split layout can replace a chart without a mouse-up or focus change. */
    internal fun onLayoutSizeChanged(size: IntSize) {
        if (layoutSize == size) return
        layoutSize = size
        clearInspection()
    }

    internal fun clearInspection() {
        pointerDown = false
        fingerDown = false
        tapX = null
        pill = null
        targetX = null
        shownX = null
    }

    /**
     * How the graphs map x to pixels, set by [InspectLine] on every draw and read only in
     * [fingerX] and [xAtPx]. Not state. The graphs share one x axis, so the last graph drawn speaks
     * for all. [originPx] is where x = [minX] is drawn, scroll included.
     */
    var pxPerX = 0f
    var originPx = 0f
    var minX = 0.0
    var maxX = 0.0

    /** Graph x under the finger, in minutes from the start of the graph. */
    var targetX by mutableStateOf<Double?>(null)

    /** Graph x of the reading that is shown. */
    var shownX by mutableStateOf<Double?>(null)

    /** What the pill shows, or null when it is hidden. Set by [GraphInspectOverlay]. */
    var pill by mutableStateOf<InspectData?>(null)

    /**
     * Graph x of a tap on the treatment belt, or null. A tap shows the pill for that time with no
     * finger on the graph, see [beltController]. Cleared when the pill goes away.
     */
    var tapX by mutableStateOf<Double?>(null)

    /** How far from [tapX] an icon on the belt can be and still be the one tapped, in graph x. */
    var tapRadiusX = 0.0

    /** Where the line is drawn, or null when no finger is down and no tapped time is shown. */
    val lineX: Double? get() = if (fingerDown || tapX != null && pill != null) shownX else null
    var dotValue by mutableStateOf<Double?>(null)
    var dotColor by mutableStateOf(Color.Unspecified)

    val controller: CartesianMarkerController = object : CartesianMarkerController {
        override val acceptsLongPress: Boolean = true

        // Only a long press starts it; it ends on lift or zoom
        override fun shouldAcceptInteraction(interaction: Interaction, targets: List<CartesianMarker.Target>): Boolean =
            when (interaction) {
                is Interaction.LongPress -> (pointerDown && windowFocused && !multiTouch).also { accepted ->
                    if (!accepted) log("Graph inspect: long press refused, ${if (multiTouch) "two fingers down" else pressState()}")
                }
                is Interaction.Move -> pointerDown && windowFocused && fingerDown
                // The parent may already have cleared fingerDown. Vico still needs the closing
                // interaction; rejecting it keeps Vico's previous marker position active.
                is Interaction.Release, is Interaction.Zoom, is Interaction.Exit -> true
                else                                                              -> false
            }

        override fun shouldShowMarker(interaction: Interaction, targets: List<CartesianMarker.Target>): Boolean {
            // Vico can deliver a queued callback after the touch layer has already seen release.
            val show = pointerDown && windowFocused &&
                (interaction is Interaction.LongPress && !multiTouch || interaction is Interaction.Move && fingerDown)
            fingerDown = show
            if (show) targetX = fingerX(interaction.point.x, targets.firstOrNull())
            return show
        }
    }

    /**
     * The treatment belt: the same press and hold as every graph, and a tap shows the pill for the
     * tapped time. The belt had a Vico tooltip of its own before. Vico cannot close a tooltip from
     * outside, so it stayed over the belt and the BG graph until a second tap in the belt.
     *
     * The tap's x comes from the graph's own geometry, not from Vico's targets. Vico clears its
     * targets whenever the chart is measured and fills them again only when it draws, and the belt
     * seldom draws, so a tap often got none. [iconRadiusPx] is how near to an icon the finger has
     * to be for the icon's event to count as tapped, see [beltTapTimestamp].
     */
    fun beltController(iconRadiusPx: Float): CartesianMarkerController = object : CartesianMarkerController {
        override val acceptsLongPress: Boolean = true

        override fun shouldAcceptInteraction(interaction: Interaction, targets: List<CartesianMarker.Target>): Boolean =
            interaction is Interaction.Tap || controller.shouldAcceptInteraction(interaction, targets)

        override fun shouldShowMarker(interaction: Interaction, targets: List<CartesianMarker.Target>): Boolean {
            if (interaction !is Interaction.Tap) return controller.shouldShowMarker(interaction, targets)
            if (!windowFocused) return false
            tapRadiusX = if (pxPerX > 0f) (iconRadiusPx / pxPerX).toDouble() else 0.0
            tapX = xAtPx(interaction.point.x)
            return false
        }
    }

    /** A new touch on the graphs closes the pill that stays after a lift or a tap. */
    fun onTouchDown() {
        if (fingerDown) return
        tapX = null
        pill = null
    }

    /**
     * The graph x under the finger. Vico snaps to the nearest point of the held graph, and that
     * stops at its last point: the COB graph has nothing after now, the BG graph has predictions.
     * The finger's distance from that point in pixels gives the finger's own x, so a hold on any
     * graph reaches as far as the BG graph. Clamped to the graph's range.
     *
     * Without a point, the graph's own geometry, see [xAtPx]. Vico has no points after the chart
     * was measured until it draws again, which for a graph that seldom changes can be a while.
     */
    internal fun fingerX(fingerPx: Float, nearest: CartesianMarker.Target?): Double? {
        nearest ?: return xAtPx(fingerPx)
        if (pxPerX <= 0f || maxX < minX) return nearest.x
        return (nearest.x + (fingerPx - nearest.canvasX) / pxPerX).coerceIn(minX, maxX)
    }

    /** The graph x drawn at [px], clamped to the graph's range. Null before a graph was drawn. */
    internal fun xAtPx(px: Float): Double? {
        if (pxPerX <= 0f || maxX < minX) return null
        return (minX + (px - originPx) / pxPerX).coerceIn(minX, maxX)
    }

    val visibilityListener: CartesianMarkerVisibilityListener = object : CartesianMarkerVisibilityListener {
        // Vico also hides the marker when the finger leaves the plotted area. Keep inspecting while it is down.
        override fun onHidden(marker: CartesianMarker) {
            if (!pointerDown) fingerDown = false
        }
    }
}

/**
 * The marker of every graph. It draws nothing: it is only there so Vico delivers the time under
 * the finger to the shared [GraphInspectState], whichever graph the user presses and holds. The
 * line and the dot are drawn by [InspectLine], so they show in every graph no matter which one
 * is held.
 */
object SilentInspectMarker : CartesianMarker

/**
 * The dashed line at the shown reading, in every graph, drawn like [NowLine]. With [dotOnReading]
 * also the dot on the reading, for the BG graph. Vico snaps the finger to its own nearest point
 * (it can be a basal or an IOB point), so the x comes from the state, which holds the reading.
 */
class InspectLine(
    private val state: GraphInspectState,
    private val color: Color,
    private val dotOnReading: Boolean = false,
    private val strokeWidthPx: Float = 2f,
    private val dashLengthPx: Float = 6f,
    private val gapLengthPx: Float = 4f
) : Decoration {

    private val dotCenter = ShapeComponent(fill = Fill(Color.White), shape = CircleShape)

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val xStep = ranges.xStep
            if (xStep == 0.0) return
            // Before the line itself, so the mapping is fresh when the long press comes, see GraphInspectState.fingerX
            state.pxPerX = (layerDimensions.xSpacing / xStep).toFloat()
            state.originPx = layerBounds.left + layerDimensions.startPadding - scroll
            state.minX = ranges.minX
            state.maxX = ranges.maxX
            val x = state.lineX ?: return
            val canvasX = layerBounds.left +
                layerDimensions.startPadding +
                layerDimensions.xSpacing * ((x - ranges.minX) / xStep).toFloat() -
                scroll
            if (canvasX < layerBounds.left || canvasX > layerBounds.right) return
            with(mutableDrawScope) {
                drawLine(
                    color = this@InspectLine.color,
                    start = Offset(canvasX, layerBounds.top),
                    end = Offset(canvasX, layerBounds.bottom),
                    strokeWidth = strokeWidthPx,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashLengthPx, gapLengthPx), 0f)
                )
            }
            if (!dotOnReading) return
            val value = state.dotValue ?: return
            val yRange = ranges.getYRange(Axis.Position.Vertical.Start)
            val canvasY = layerBounds.bottom - ((value - yRange.minY) / yRange.length).toFloat() * layerBounds.height
            val outer = 7.dp.pixels
            val inner = 3.dp.pixels
            ShapeComponent(fill = Fill(state.dotColor), shape = CircleShape)
                .draw(context, canvasX - outer, canvasY - outer, canvasX + outer, canvasY + outer)
            dotCenter.draw(context, canvasX - inner, canvasY - inner, canvasX + inner, canvasY + inner)
        }
    }
}

/** The [InspectLine] for one graph, or null when [state] is null. [dotOnReading] is true for the BG graph only. */
@Composable
fun rememberInspectLine(state: GraphInspectState?, dotOnReading: Boolean = false): InspectLine? {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
    return remember(state, color, dotOnReading) { state?.let { InspectLine(it, color, dotOnReading) } }
}

/**
 * While inspecting, consumes moves so the graph does not scroll. Vico still uses consumed moves
 * for the marker, but not for scrolling.
 * The parent watches release for every graph, so moving between graphs cannot leave a held state.
 */
fun Modifier.graphInspectTouch(state: GraphInspectState, graph: String): Modifier = pointerInput(state) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressedCount = event.changes.count { it.pressed }
            if (pressedCount == 0) state.multiTouch = false
            // Two fingers are a pinch (2026-11-17, per explicit request): a hold that ran already ends, and the moves go
            // through to the chart's zoom. On the iPhone a pinch whose first finger rested first was taken as a hold.
            if (pressedCount > 1) {
                state.multiTouch = true
                if (state.fingerDown) {
                    state.fingerDown = false
                    state.log("Graph inspect: second finger, hold ended for a pinch")
                }
                continue
            }
            if (state.fingerDown && event.type == PointerEventType.Move) event.changes.forEach { it.consume() }
        }
    }
}.pointerInput(state) {
    // Backup hold for a finger (2026-11-16, per explicit request). On the iPhone a second long press opened no pill and
    // logged no "hold started". The graph library's own long press is lost when the chart is rebuilt during its wait,
    // when the page or the graph takes a slightly drifting finger as a scroll, and when the press only stopped a page
    // fling. This node is not rebuilt with the chart and sees the press first, so after the long-press time with the
    // finger still within the touch slop it starts the hold itself.
    // 2026-11-26, per explicit request: a held left mouse button too. On Windows the main graph's own long press never started
    // (no "hold started" logged) while the subgraphs' did. The button state is read from the event, as desktop can keep a mouse
    // pointer "pressed" after release. Other mouse buttons are left alone.
    // One line per press in the log says which path started the hold, or why none did.
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val mouse = down.type == PointerType.Mouse
        if (mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
        val slop = viewConfiguration.touchSlop
        // How far the finger went, and on which graph (2026-12-20). Without this the log could not tell a drag that the
        // graphs refused from an ordinary drag on the main graph, which moves everything through another path and writes
        // nothing: 54 presses and 9 shares in one log said nothing either way. A mostly up or down drag is the page
        // scrolling, which is not meant to move the graphs at all.
        var moved = Offset.Zero
        val stopped: String? = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis + BACKUP_HOLD_EXTRA_MS) {
            var reason: String? = null
            while (reason == null) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val changes = event.changes
                val change = changes.firstOrNull { it.id == down.id }
                if (change != null) moved = change.position - down.position
                val held = change != null && (if (mouse) event.buttons.isPrimaryPressed else change.pressed)
                reason = when {
                    !mouse && changes.count { it.pressed } > 1             -> "second finger"
                    change == null || !held                                -> if (mouse) "released" else "lifted"
                    (change.position - down.position).getDistance() > slop -> "moved"
                    else                                                    -> null
                }
            }
            reason
        }
        val outcome = when {
            stopped != null                  -> if (state.fingerDown) "hold by the graph" else "no hold ($stopped)"
            state.fingerDown                 -> "hold by the graph"
            state.startHoldAt(down.position.x) -> "hold by the backup"
            else                             -> "no hold (${state.pressState()})"
        }
        val way = when {
            abs(moved.x) <= slop && abs(moved.y) <= slop -> "still"
            abs(moved.y) > abs(moved.x)                  -> "up or down"
            else                                         -> "sideways"
        }
        state.log(
            "Graph inspect: ${if (mouse) "mouse" else "finger"} press on $graph, $outcome, " +
                "$way dx=${moved.x.roundToInt()} dy=${moved.y.roundToInt()}"
        )
    }
}

/** The backup hold waits this much longer than the library's own long press, so the library's hold comes first when it works. */
private const val BACKUP_HOLD_EXTRA_MS = 60L

/**
 * Closes the pill that stays after a lift or a tap as soon as the graphs are touched again. Only
 * watches, in the Initial pass, and consumes nothing, so the touch still scrolls, holds and taps.
 */
fun Modifier.closesInspectPillOnTouch(state: GraphInspectState): Modifier = onSizeChanged(state::onLayoutSizeChanged).pointerInput(state) {
    try {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressed = event.type != PointerEventType.Exit && event.changes.any { change ->
                    if (change.type == PointerType.Mouse) event.buttons.isPrimaryPressed else change.pressed
                }
                // Desktop may keep a mouse pointer in the event after its button is released.
                state.onPointerState(pressed, startsPress = event.type == PointerEventType.Press)
            }
        }
    } finally {
        state.clearInspection()
    }
}

/**
 * How many pixels at the top of this layout a scrolling parent cuts off, or 0 when its top is in view.
 * [boundsInWindow] leaves out what the parents cut off, [positionInWindow] does not.
 */
internal fun LayoutCoordinates.hiddenTopPx(): Int =
    (boundsInWindow().top - positionInWindow().y).roundToInt().coerceAtLeast(0)

/**
 * For the pill: places it [hiddenTop] pixels lower than its place in the layout, with the value from
 * [hiddenTopPx]. It takes no height, so the layout below it does not move, and it is drawn over the
 * graphs. The pill was at the top of the graphs, and the scrolling parent cut it off (#5805).
 */
internal fun Modifier.belowHiddenTop(hiddenTop: () -> Int): Modifier = this
    .zIndex(1f)
    .layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, 0) { placeable.place(0, hiddenTop()) }
    }

/**
 * Snaps the finger, or a tap on the treatment belt, to a reading, gives haptic feedback for the
 * finger and shows the pill until [INSPECT_LINGER_MS] after the lift, or [INSPECT_TAP_LINGER_MS]
 * after a tap. A new touch on the graphs closes it sooner, see [closesInspectPillOnTouch]. Uses
 * snapshotFlow, not effect keys, so a move only recomposes when the reading changes.
 */
@Composable
fun GraphInspectOverlay(
    inspect: GraphInspectState,
    graphViewModel: GraphViewModel,
    bgReadings: List<BgDataPoint>,
    minTimestamp: Long?,
    modifier: Modifier = Modifier
) {
    GraphInspectEffects(inspect, graphViewModel, bgReadings, minTimestamp)
    GraphInspectPillOf(inspect, graphViewModel, modifier)
}

/**
 * The working part of [GraphInspectOverlay]: snaps the finger to a reading, vibrates and hides the pill after the lift.
 * Called by the graphs themselves, which are always on screen (2026-10-28). It used to run inside the pill that the top
 * bar draws, so when the top bar drew the pill of graphs that had gone (after the wide / split toggle in landscape), the
 * graphs on screen got no pill and no vibration until the app was restarted.
 */
@Composable
fun GraphInspectEffects(
    inspect: GraphInspectState,
    graphViewModel: GraphViewModel,
    bgReadings: List<BgDataPoint>,
    minTimestamp: Long?
) {
    val iobGraph by graphViewModel.iobGraphFlow.collectAsStateWithLifecycle()
    // Read through the delegate inside the effect below, so a hold always sees the newest loop rows
    val autoIsfLoop by graphViewModel.autoIsfGraphFlow.collectAsStateWithLifecycle()
    val cobGraph by graphViewModel.cobGraphFlow.collectAsStateWithLifecycle()
    val basalGraph by graphViewModel.basalGraphFlow.collectAsStateWithLifecycle()
    val treatmentGraph by graphViewModel.treatmentGraphFlow.collectAsStateWithLifecycle()
    val runningModeGraph by graphViewModel.runningModeGraphFlow.collectAsStateWithLifecycle()
    val predictions by graphViewModel.predictionsFlow.collectAsStateWithLifecycle()
    val currentBgReadings by rememberUpdatedState(bgReadings)
    val currentMinTimestamp by rememberUpdatedState(minTimestamp)
    val haptic = LocalHapticFeedback.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused

    LaunchedEffect(inspect, windowFocused) {
        inspect.onWindowFocusChanged(windowFocused)
    }
    SideEffect { inspect.log = graphViewModel::logInspect }

    LaunchedEffect(inspect, haptic) {
        snapshotFlow { Triple(inspect.fingerDown, inspect.targetX, inspect.tapX) }.collect { (fingerDown, targetX, tapX) ->
            val x = if (fingerDown) targetX else tapX
            val min = currentMinTimestamp
            if (x == null || min == null) return@collect
            val fingerTimestamp = min + (x * 60_000).toLong()
            val data = inspectDataAt(
                timestamp = if (fingerDown) fingerTimestamp
                else beltTapTimestamp(fingerTimestamp, (inspect.tapRadiusX * 60_000).toLong(), treatmentGraph.therapyEvents),
                bgReadings = currentBgReadings,
                predictions = predictions,
                iob = iobGraph.iob,
                loopIob = autoIsfLoop.loopIob,
                profileTiers = autoIsfLoop.profileTiers,
                cob = cobGraph.cob,
                actualBasal = basalGraph.actualBasal,
                profileBasal = basalGraph.profileBasal,
                boluses = treatmentGraph.boluses,
                carbs = treatmentGraph.carbs,
                calibrations = treatmentGraph.calibrations,
                therapyEvents = treatmentGraph.therapyEvents,
                runningModes = runningModeGraph.segments
            )
            if (fingerDown && data.timestamp != inspect.pill?.timestamp) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            inspect.shownX = timestampToX(data.timestamp, min)
            inspect.dotValue = data.bg?.value
            inspect.pill = data
        }
    }
    LaunchedEffect(inspect, haptic) {
        snapshotFlow { inspect.fingerDown }.collect {
            if (it) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                graphViewModel.logInspect("Graph inspect: hold started")
            }
        }
    }
    LaunchedEffect(inspect) {
        snapshotFlow { Triple(inspect.fingerDown, inspect.pill, inspect.tapX) }.collectLatest { (fingerDown, pill, tapX) ->
            if (!fingerDown && pill != null) {
                delay(if (tapX != null) INSPECT_TAP_LINGER_MS else INSPECT_LINGER_MS)
                inspect.pill = null
                inspect.tapX = null
            }
        }
    }

    val dotColor = inspect.pill?.bg?.range?.inspectColor() ?: Color.Unspecified
    SideEffect { inspect.dotColor = dotColor }
}

/** The drawing part of [GraphInspectOverlay]: the pill for [inspect], or nothing while no reading is shown. */
@Composable
fun GraphInspectPillOf(inspect: GraphInspectState, graphViewModel: GraphViewModel, modifier: Modifier = Modifier) {
    val autoIsfGraph by graphViewModel.autoIsfGraphFlow.collectAsStateWithLifecycle()
    val stepsGraph by graphViewModel.stepsGraphFlow.collectAsStateWithLifecycle()
    val display by graphViewModel.graphDisplay.collectAsStateWithLifecycle()
    val showSteps = graphViewModel.showStepText(display)
    val data = inspect.pill
    if (data != null) GraphInspectPill(
        data = data,
        modifier = modifier,
        stepSamples = if (showSteps) inspectStepSamples(stepsGraph, data.timestamp) else emptyList(),
        insulinReq = inspectInsulinReq(autoIsfGraph, data.timestamp),
        masterZone = rememberMasterGraphTimeZone(),
        statusLines = pillStatusLines(autoIsfGraph, data.timestamp, showSteps)
    )
}

/**
 * iOS only: the heartbeat line and the silent audio line, written by `IosRileyLinkHeartbeat` (2026-10-28, per explicit
 * request). Shown in the AIV dialog. Empty with the heartbeat
 * off, or with its "Show heartbeat status" switch off.
 */
@Composable
private fun heartbeatStatusLines(): List<String> {
    if (LocalConfig.current.platform != AppPlatform.Ios) return emptyList()
    val preferences = LocalPreferences.current
    val status by preferences.observe(StringNonKey.IosHeartbeatOverviewStatus).collectAsStateWithLifecycle()
    val heartbeatOn by preferences.observe(BooleanKey.IosRileyLinkHeartbeat).collectAsStateWithLifecycle()
    val showStatus by preferences.observe(BooleanKey.IosHeartbeatShowOnOverview).collectAsStateWithLifecycle()
    return if (heartbeatOn && showStatus) status.lines().filter { it.isNotBlank() } else emptyList()
}

/** The values at one reading. Null means no data near that time. */
data class InspectData(
    val timestamp: Long,
    val bg: BgDataPoint?,
    val iob: Double?,
    val cob: Double?,
    val basal: Double?,
    val tbrState: TbrState,
    val boluses: List<BolusGraphPoint>,
    val carbs: List<CarbsGraphPoint>,
    val measured: List<String>,
    /** Short average change of UKF raw glucose per 5 min at this reading, in the user's units. Null without UKF raw. */
    val ukfShortDelta: Double? = null,
    /** The running mode at that time, or null for closed loop, which the belt does not colour either. */
    val runningMode: RM.Mode? = null,
    /** The treatment belt's events at that time: notes, exercise, announcements. */
    val events: List<TherapyEventGraphPoint> = emptyList(),
    /** The running profile and tier in force at that time, e.g. "Standard 2 · tAS" (2026-12-06). See [profileTierAt]. */
    val profileTier: String? = null
)

/** The nearest reading to [timestamp], with the values and treatments at its time. */
fun inspectDataAt(
    timestamp: Long,
    bgReadings: List<BgDataPoint>,
    predictions: List<BgDataPoint>,
    iob: List<GraphDataPoint>,
    cob: List<GraphDataPoint>,
    actualBasal: List<GraphDataPoint>,
    profileBasal: List<GraphDataPoint>,
    boluses: List<BolusGraphPoint>,
    carbs: List<CarbsGraphPoint>,
    calibrations: List<CalibrationGraphPoint>,
    therapyEvents: List<TherapyEventGraphPoint>,
    runningModes: List<RunningModeSegment> = emptyList(),
    /** The loop's own IOB per loop row (AutoISF rows). Shown in place of [iob] when a row is within 3 minutes (2026-11-20). */
    loopIob: List<GraphDataPoint> = emptyList(),
    /** The running profile and tier per loop row (2026-12-06, per explicit request); see [profileTierAt] for which one shows. */
    profileTiers: List<Pair<Long, String>> = emptyList()
): InspectData {
    // The time snaps to a reading or, after the last reading, to a prediction point. So a hold on
    // any graph steps through the same times as a hold on the BG graph, in steps of a reading, not
    // of a pixel. Only a reading has a glucose value to show.
    val bg = bgReadings.nearest(timestamp) { it.timestamp }
    val time = bg?.timestamp ?: predictions.nearest(timestamp) { it.timestamp }?.timestamp ?: timestamp
    // Basal is stored at each change
    val basal = actualBasal.lastOrNull { it.timestamp <= time }?.value
    return InspectData(
        timestamp = time,
        bg = bg,
        // The loop's own IOB where a loop row is close (2026-11-20, per explicit request): on a client the IOB curve could
        // differ from the loop phone's by 1.5 U (2.8 against Live's 1.28 at 00:12 on 20 Nov), while the AutoISF table showed the
        // loop's. The IOB curve is only used between loop rows or without them.
        iob = loopIob.nearest(time) { it.timestamp }?.takeIf { abs(it.timestamp - time) <= LOOP_IOB_REACH_MS }?.value
            ?: iob.nearest(time) { it.timestamp }?.value,
        cob = cob.nearest(time) { it.timestamp }?.value,
        basal = basal,
        tbrState = tbrState(basal, profileBasal.lastOrNull { it.timestamp <= time }?.value),
        // Treatments are matched against the finger, not against the snapped reading — see
        // INSPECT_TREATMENT_MS
        boluses = boluses.filter { it.isValid && abs(it.timestamp - timestamp) <= INSPECT_TREATMENT_MS },
        carbs = carbs.filter { it.isValid && abs(it.timestamp - timestamp) <= INSPECT_TREATMENT_MS },
        measured = calibrations
            .filter { it.isValid && abs(it.timestamp - timestamp) <= INSPECT_TREATMENT_MS }
            .map { it.label } +
            therapyEvents
                .filter { it.glucoseUserUnits != null && abs(it.timestamp - timestamp) <= INSPECT_TREATMENT_MS }
                .map { it.label },
        // What the treatment belt shows at that time. The pill is drawn over the belt.
        runningMode = runningModes.lastOrNull { time in it.startTime..it.endTime }?.mode
            ?.takeIf { it != RM.Mode.CLOSED_LOOP && it != RM.Mode.RESUME },
        // Matched against the finger like the treatments above (fork, see INSPECT_TREATMENT_MS)
        events = therapyEvents.filter { event ->
            event.isOnBelt() &&
                (abs(event.timestamp - timestamp) <= INSPECT_TREATMENT_MS || event.duration > 0 && time in event.timestamp..endOf(event.timestamp, event.duration))
        },
        ukfShortDelta = bg?.let { ukfShortDelta(bgReadings, it) },
        profileTier = profileTierAt(profileTiers, time)
    )
}

/**
 * Short average change of UKF raw glucose per 5 min at [at], the way AAPS works out its short average delta: the mean of
 * (now - then) / minutes * 5 over the readings 2.5 to 17.5 min earlier. Null when [at] or every earlier reading has no UKF raw.
 */
internal fun ukfShortDelta(readings: List<BgDataPoint>, at: BgDataPoint): Double? {
    if (at.ukfValue <= 0.0) return null
    val changes = readings.mapNotNull { point ->
        val minutes = (at.timestamp - point.timestamp) / 60_000.0
        if (point.ukfValue <= 0.0 || minutes < 2.5 || minutes > 17.5) null else (at.ukfValue - point.ukfValue) / minutes * 5.0
    }
    return if (changes.isEmpty()) null else changes.average()
}

/**
 * The time a tap on the treatment belt stands for: the time of the icon under the finger, or the
 * finger's own time beside the icons. An icon is about 17 minutes wide on a 6 h graph, so the time
 * under the finger could snap to a reading the tapped event does not belong to, and the pill then
 * did not list it (seen on a phone). A duration event has an icon at both ends.
 */
internal fun beltTapTimestamp(fingerTimestamp: Long, radiusMs: Long, events: List<TherapyEventGraphPoint>): Long =
    events
        .filter { it.isOnBelt() }
        .flatMap { if (it.duration > 0) listOf(it.timestamp, endOf(it.timestamp, it.duration)) else listOf(it.timestamp) }
        .minByOrNull { abs(it - fingerTimestamp) }
        ?.takeIf { abs(it - fingerTimestamp) <= radiusMs }
        ?: fingerTimestamp

/** Same rule as the TBR chip in the overview. */
internal fun tbrState(basal: Double?, profileBasal: Double?): TbrState = when {
    basal == null || profileBasal == null -> TbrState.NONE
    abs(basal - profileBasal) < 0.01      -> TbrState.NONE
    basal > profileBasal                  -> TbrState.HIGH
    else                                  -> TbrState.LOW
}

/** COB in whole grams, or null at 0 g so it is left out. */
internal fun shownCob(cob: Double?): Int? = cob?.roundToInt()?.takeIf { it > 0 }

/** A loop row further than this from the shown time leaves the IOB to the IOB curve. */
private const val LOOP_IOB_REACH_MS = 3 * 60_000L

/**
 * The running profile and tier at [time]: the last loop row at or before it, or null before the first row on the graph.
 *
 * A state, not a sample (2026-12-25, per explicit request). It used to ask for a loop row within [LOOP_IOB_REACH_MS],
 * the rule the loop's own IOB uses, and showed nothing at all when none was that close. IOB changes every minute, so
 * that rule is right for IOB; the running profile only changes when a role change or a profile switch happens, and both
 * of those are drawn on the treatment belt in this same pill. So the last row at or before the time is the true answer,
 * however long ago it was. On 24 Dec the loop had no rows from 12:31 to 13:36 while readings came every minute, and a
 * hold anywhere in that hour showed the time, glucose, IOB, COB and basal but no profile and no tier.
 *
 * Takes the greatest timestamp rather than the last entry, because the rows are not sorted where they are built.
 */
internal fun profileTierAt(profileTiers: List<Pair<Long, String>>, time: Long): String? =
    profileTiers.filter { it.first <= time }.maxByOrNull { it.first }?.second

/** The pill's profile and tier text (2026-12-06, per explicit request: yellow). */
private val PILL_PROFILE_TIER_YELLOW = Color(0xFFFFD600)

private fun <T> List<T>.nearest(timestamp: Long, time: (T) -> Long): T? =
    minByOrNull { abs(time(it) - timestamp) }?.takeIf { abs(time(it) - timestamp) <= INSPECT_MATCH_MS }

/** BG range to the BG color of the graph. */
@Composable
internal fun BgRange.inspectColor(): Color = when (this) {
    BgRange.HIGH     -> AapsTheme.generalColors.bgHigh
    BgRange.IN_RANGE -> AapsTheme.generalColors.bgInRange
    BgRange.LOW      -> AapsTheme.generalColors.bgLow
}

/**
 * Time, glucose, IOB, COB, basal rate and treatments at the shown reading.
 *
 * [statusLines] are the AutoISF rows of the loop at the held reading, under the rest (2027-01-02, per explicit request).
 * They were only in the AutoISF dialog before, so the pill never showed the ISF factors, the weights, the target of the
 * time or the hypo prediction. They follow the reading, so moving along the graph moves them as well.
 */
@Composable
fun GraphInspectPill(
    data: InspectData,
    modifier: Modifier = Modifier,
    stepSamples: List<Pair<Int, GraphDataPoint>> = emptyList(),
    insulinReq: Double? = null,
    masterZone: TimeZone? = null,
    statusLines: List<String> = emptyList()
) {
    val dateUtil = LocalDateUtil.current
    val profileUtil = LocalProfileUtil.current
    val decimalFormatter = LocalDecimalFormatter.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f),
        shadowElevation = 2.dp,
        modifier = modifier
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall),
            modifier = Modifier.padding(horizontal = AapsSpacing.large)
        ) {
            // 2026-12-21, per explicit request: the details wrap onto as many lines as they need again. A plain Row cannot
            // wrap, and the horizontal scroll that went with it put the overflow out of sight behind a sideways drag, so a
            // long press showed only as much as fitted on one line.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall),
                modifier = Modifier.padding(vertical = AapsSpacing.small)
            ) {
                PillText(graphTimestamp(dateUtil, data.timestamp, masterZone), MaterialTheme.colorScheme.onSurfaceVariant)
                data.bg?.let { bg ->
                    val text = if (profileUtil.units == GlucoseUnit.MGDL) decimalFormatter.to0Decimal(bg.value) else decimalFormatter.to1Decimal(bg.value)
                    PillText(text, bg.range.inspectColor())
                    // UKF raw glucose and its short delta (2026-10-18)
                    data.ukfShortDelta?.let { change ->
                        val mgdl = profileUtil.units == GlucoseUnit.MGDL
                        val value = if (mgdl) decimalFormatter.to0Decimal(bg.ukfValue) else decimalFormatter.to1Decimal(bg.ukfValue)
                        val delta = if (mgdl) decimalFormatter.to1Decimal(change) else decimalFormatter.to2Decimal(change)
                        PillText(stringResource(UiStrings.inspect_ukf_raw, value, delta), MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                data.iob?.let {
                    PillItem(ElementType.INSULIN.icon(), stringResource(InterfacesStrings.format_insulin_units, it), ElementType.INSULIN.color())
                }
                shownCob(data.cob)?.let {
                    PillItem(ElementType.COB.icon(), stringResource(InterfacesStrings.format_carbs, it), ElementType.COB.color(), iconSize = PILL_COB_ICON_SIZE)
                }
                data.basal?.let {
                    PillItem(data.tbrState.toIcon(), stringResource(CoreUiStrings.pump_base_basal_rate, it), ElementType.TEMP_BASAL.color())
                }
                // Same triangles as the BG and IOB graphs: a manual bolus down, an SMB up, carbs up
                data.boluses.forEach { bolus ->
                    PillTriangleItem(pointsUp = bolus.bolusType == BolusType.SMB, text = bolus.label, color = ElementType.INSULIN.color())
                }
                data.carbs.forEach { carbs -> PillTriangleItem(pointsUp = true, text = carbs.label, color = ElementType.CARBS.color()) }
                // Calibration or BG check, same icon as on the BG graph
                data.measured.forEach { label ->
                    PillItem(IcBgCheck, label, AapsTheme.elementColors.bgCheck)
                }
                // The treatment belt's items, same icons and colours as on the belt
                // The loop's running profile and tier at that time, in yellow (2026-12-06, per explicit request)
                data.profileTier?.let { PillText(it, PILL_PROFILE_TIER_YELLOW) }
                data.runningMode?.let { mode ->
                    PillItem(mode.toIcon(), mode.label(), mode.beltColor(AapsTheme.elementColors))
                }
                data.events.forEach { event ->
                    PillItem(
                        event.eventType.beltIcon(), pillEventLabel(event.label), event.eventType.beltColor(AapsTheme.elementColors),
                        maxLines = PILL_EVENT_MAX_LINES
                    )
                }
                stepSamples.forEach { (index, point) ->
                    val minutes = listOf(5, 15, 30, 60)[index]
                    PillText("st$minutes ${point.value.roundToInt()}", MaterialTheme.colorScheme.onSurface)
                }
                insulinReq?.let {
                    PillText("IRq " + stringResource(InterfacesStrings.format_insulin_units, it), MaterialTheme.colorScheme.onSurface)
                }
            }
            // The AutoISF rows of the held reading, under its items. Plain pill text, not the boxed tiles of the AutoISF
            // dialog (2027-01-02, per explicit request): the boxes made the pill read as a second copy of that dialog.
            statusLines.forEach { line ->
                PillText(line, MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
internal fun CurrentLoopStatus(graphViewModel: GraphViewModel) {
    val autoIsf by graphViewModel.autoIsfGraphFlow.collectAsStateWithLifecycle()
    val display by graphViewModel.graphDisplay.collectAsStateWithLifecycle()
    val lines = inspectStatusLines(autoIsf, graphViewModel.showStepText(display)) + heartbeatStatusLines()
    lines.forEach { line ->
        val pairs = statusLinePairs(line)
        if (pairs.isEmpty()) PillText(line, MaterialTheme.colorScheme.onSurface)
        else StatusTiles(pairs)
    }
}

/** One status line as tiles; the ISF factors in their graph line colours (ACCE, BG, PP, DURA and FINAL as on G2/G3). */
@Composable
private fun StatusTiles(pairs: List<Pair<String, String>>) {
    val colors = AapsTheme.generalColors
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall),
        verticalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall),
        modifier = Modifier.padding(bottom = AapsSpacing.extraSmall)
    ) {
        pairs.forEach { (name, value) ->
            val valueColor = when (name) {
                "f"  -> colors.finalIsf
                "ac" -> colors.acceIsf
                "bg" -> colors.bgIsf
                "pp" -> colors.ppIsf
                "du" -> colors.duraIsf
                else -> MaterialTheme.colorScheme.onSurface
            }
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun PillText(text: String, color: Color, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun PillItem(icon: ImageVector, text: String, color: Color, iconSize: Dp = PILL_ICON_SIZE, maxLines: Int = Int.MAX_VALUE) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(PILL_ICON_SIZE)) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(iconSize))
        }
        PillText(text, color, maxLines)
    }
}

/** The running mode's name. */
@Composable
private fun RM.Mode.label(): String = stringResource(
    when (this) {
        RM.Mode.CLOSED_LOOP, RM.Mode.RESUME -> CoreUiStrings.closedloop
        RM.Mode.OPEN_LOOP                   -> CoreUiStrings.openloop
        RM.Mode.CLOSED_LOOP_LGS             -> CoreUiStrings.lowglucosesuspend
        RM.Mode.DISABLED_LOOP               -> CoreUiStrings.disabled_loop
        RM.Mode.SUPER_BOLUS                 -> CoreUiStrings.superbolus
        RM.Mode.DISCONNECTED_PUMP           -> CoreUiStrings.disconnected
        RM.Mode.SUSPENDED_BY_PUMP           -> InterfacesStrings.pumpsuspended
        RM.Mode.SUSPENDED_BY_USER           -> InterfacesStrings.loopsuspended
        RM.Mode.SUSPENDED_BY_DST            -> CoreUiStrings.loop_suspended_by_dst
    }
)

@Composable
private fun PillTriangleItem(pointsUp: Boolean, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall)) {
        PillTriangle(pointsUp = pointsUp, color = color)
        PillText(text, color)
    }
}

/**
 * Same proportions as [TriangleShape] and [invertedTriangleShape]. Those only fill the top half of
 * their box, so the triangle is drawn here to be centered.
 */
@Composable
private fun PillTriangle(pointsUp: Boolean, color: Color) {
    Canvas(modifier = Modifier.size(PILL_ICON_SIZE)) {
        val baseHalf = size.width * 0.3f
        val height = size.width * 0.5f
        val cx = size.width / 2f
        val top = (size.height - height) / 2f
        val bottom = top + height
        val path = Path().apply {
            if (pointsUp) {
                moveTo(cx, top)
                lineTo(cx + baseHalf, bottom)
                lineTo(cx - baseHalf, bottom)
            } else {
                moveTo(cx - baseHalf, top)
                lineTo(cx + baseHalf, top)
                lineTo(cx, bottom)
            }
            close()
        }
        drawPath(path, color)
    }
}

/** "SetRole <key>=<profile>" note text, e.g. "SetRole autoisf_standard105_profile_name=Standard 2". */
private val SET_ROLE_NOTE = Regex("""^SetRole\s+(\S+?)=(.*)$""", RegexOption.DOT_MATCHES_ALL)

/** What a delayed-dose note says happened. */
internal enum class DelayedDoseAction { CANCELLED, WAITING, MOVED }

/**
 * A delayed-dose note in short form (2027-01-02, per explicit request).
 *
 * [parts] names the protein/fat parts, for example "3 of 8" or "3-8", and is null for a carb split, which always covers
 * everything still to come.
 */
internal data class DelayedDoseNote(val action: DelayedDoseAction, val parts: String?)

/**
 * The start of a delayed-dose note, as BolusWizard writes it: one letter for what happened, the dose, then either
 * "Carb split" or "Protein/fat" and the parts, up to " of the <time> bolus". The long tail, the dose and the reason are
 * left out of the pill on purpose - the Treatments tab keeps the note in full.
 */
private val DELAYED_DOSE_NOTE = Regex("""^([CDM])[\d.]+\s+(?:(Carb split)|Protein/fat\s+(.+?))\s+of the\b""")

/** Each "fpuN" in the parts phrase: one for a single part, two for a range such as "fpu3 of 8 to fpu8 (last of 8)". */
private val DELAYED_DOSE_PART = Regex("""fpu(\d+)""")

/** The "of N" of the parts phrase. The last match wins, so "fpu3 of 8 to fpu8 (last of 8)" still gives 8. */
private val DELAYED_DOSE_TOTAL = Regex("""of\s+(\d+)""")

/** Reads a delayed-dose note, or null when [label] is not one. Kept out of the composable so it can be tested. */
internal fun delayedDoseNote(label: String): DelayedDoseNote? {
    val match = DELAYED_DOSE_NOTE.find(label.trim()) ?: return null
    val action = when (match.groupValues[1]) {
        "C"  -> DelayedDoseAction.CANCELLED
        "D"  -> DelayedDoseAction.WAITING
        else -> DelayedDoseAction.MOVED
    }
    if (match.groupValues[2].isNotEmpty()) return DelayedDoseNote(action, null)
    val phrase = match.groupValues[3]
    val numbers = DELAYED_DOSE_PART.findAll(phrase).map { it.groupValues[1] }.toList()
    if (numbers.isEmpty()) return null
    val total = DELAYED_DOSE_TOTAL.findAll(phrase).lastOrNull()?.groupValues?.get(1)
    val parts = when {
        numbers.size > 1 -> "${numbers.first()}-${numbers.last()}"
        total != null    -> "${numbers.first()} of $total"
        else             -> numbers.first()
    }
    return DelayedDoseNote(action, parts)
}

/** The short text of a delayed-dose note, or null where there is none for it (a moved carb split never happens). */
@Composable
private fun delayedDoseLabel(note: DelayedDoseNote): String? = when {
    note.parts != null                         -> when (note.action) {
        DelayedDoseAction.CANCELLED -> stringResource(UiStrings.pill_fpu_cancelled, note.parts)
        DelayedDoseAction.WAITING   -> stringResource(UiStrings.pill_fpu_waiting, note.parts)
        DelayedDoseAction.MOVED     -> stringResource(UiStrings.pill_fpu_moved, note.parts)
    }

    note.action == DelayedDoseAction.CANCELLED -> stringResource(UiStrings.pill_split_cancelled)
    note.action == DelayedDoseAction.WAITING   -> stringResource(UiStrings.pill_split_waiting)
    else                                       -> null
}

/**
 * A belt event's text for the pill. A "SetRole" note shows the role's own name instead of its stored key
 * (2026-12-07, per explicit request): "Role Standard tier B = Standard 2", or "Role Standard tier B cleared" when
 * nothing follows "=". The note itself is unchanged, the masters read the key.
 *
 * A delayed-dose note is shortened too (2027-01-02, per explicit request): the whole note is about 95 characters, and the
 * pill only cut it after two lines, which hid the rest and pushed the other items out. "no fpu 3 of 8" says the same thing
 * in the space of one item; the dose and the reason stay in the Treatments tab.
 */
@Composable
private fun pillEventLabel(label: String): String {
    val delayed = delayedDoseNote(label)
    if (delayed != null) {
        val short = delayedDoseLabel(delayed)
        if (short != null) return short
    }
    val match = SET_ROLE_NOTE.find(label.trim()) ?: return label
    val role = codedRoleLabel(match.groupValues[1])
    val profile = match.groupValues[2].trim()
    return if (profile.isEmpty()) stringResource(UiStrings.pill_set_role_cleared, role)
    else stringResource(UiStrings.pill_set_role, role, profile)
}
