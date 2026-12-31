package app.aaps.ui.compose.overview.graphs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BgType
import app.aaps.core.interfaces.overview.graph.BolusType
import app.aaps.core.interfaces.overview.graph.GraphConfig
import app.aaps.core.interfaces.overview.graph.SecondaryGraph
import app.aaps.core.interfaces.overview.graph.SeriesType
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.core.ui.CoreUiStrings
import app.aaps.ui.compose.boundedHeight
import app.aaps.ui.compose.overview.applyGraphMode
import app.aaps.ui.compose.overview.chips.largeModeOn
import app.aaps.ui.compose.overview.graphs.upstream.BgGraphCompose as UpstreamBgGraphCompose
import app.aaps.ui.compose.overview.graphs.upstream.SecondaryGraphCompose as UpstreamSecondaryGraphCompose
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.ui.UiStrings
import app.aaps.core.ui.compose.blockSystemEdgeGesture
import app.aaps.core.ui.compose.isLandscape
import app.aaps.core.ui.compose.LocalDecimalFormatter
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.LocalProfileUtil
import app.aaps.core.ui.compose.NumberInputRow
import app.aaps.core.ui.compose.rowAction
import app.aaps.core.ui.compose.stringResource
import com.patrykandpatrick.vico.compose.cartesian.Scroll
import com.patrykandpatrick.vico.compose.cartesian.VicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.VicoZoomState
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import kotlin.math.roundToInt
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlin.math.abs

/**
 * Overview graphs section using Vico charts.
 *
 * Pattern: Observe Primary + Sync to Secondary
 * - Each graph has its OWN VicoScrollState and VicoZoomState
 * - A drag on any graph moves every graph, including the main one.
 * - A pinch on any graph sets the same width on every graph.
 *
 * Secondary graphs are config-driven via [GraphConfig.secondaryGraphs].
 * Scroll/Zoom states are pre-allocated (up to [GraphConfig.MAX_SECONDARY_GRAPHS])
 * to avoid dynamic composable state issues with Vico's remember-based states.
 */
/** Heights of the Simple graphs (2026-11-21, per explicit request), in dp. The saved heights are kept for Detailed. */
internal const val SIMPLE_BG_HEIGHT_DP = 200
internal const val SIMPLE_IOB_HEIGHT_DP = 150
internal const val SIMPLE_SECONDARY_HEIGHT_DP = 100

/**
 * Simple graph heights on iOS and Windows (2026-11-21, per explicit request): G1 to G3 [SIMPLE_SECONDARY_HEIGHT_DP], G4 and G5
 * [SIMPLE_LOWER_HEIGHT_DP], the last graph (the BG copy) [SIMPLE_LAST_GRAPH_HEIGHT_DP]. Android keeps the heights above.
 */
internal const val SIMPLE_LOWER_HEIGHT_DP = 130
internal const val SIMPLE_LAST_GRAPH_HEIGHT_DP = 300

/** Height of secondary graph [index] (0 = G2) in Simple graphs on iOS and Windows ([iosOrDesktop]) or on Android. */
/**
 * The main graph's overlays in Simple graphs: only the Raw and UKF raw BG lines, as their switches say (2026-11-21, per
 * explicit request), and the insulin activity line when it is ticked (2026-12-03, per explicit request). Kept out of
 * GraphsSection on purpose, see GraphViewModel.showGraph5.
 */
internal fun simpleBgOverlays(overlays: List<SeriesType>): List<SeriesType> =
    overlays.filter { it == SeriesType.RAW_BG || it == SeriesType.UKF_BG || it == SeriesType.ACTIVITY }

internal fun simpleSecondaryHeightDp(index: Int, iosOrDesktop: Boolean): Int =
    if (iosOrDesktop && index >= 2) SIMPLE_LOWER_HEIGHT_DP else SIMPLE_SECONDARY_HEIGHT_DP

/** Fixed graph layout used in simple mode: BG (no overlays), IOB+BAS (no overlays), COB */
private val SIMPLE_MODE_CONFIG = GraphConfig(
    bgOverlays = emptyList(),
    iobOverlays = emptyList(),
    secondaryGraphs = listOf(SecondaryGraph(listOf(SeriesType.COB)))
)

/**
 * How many recent readings the spoken description of the BG graph lists.
 *
 * Five is about twenty-five minutes, which is enough to hear where the glucose is heading without
 * turning the description into a list nobody will sit through.
 */
private const val RECENT_VALUES_SPOKEN = 5

/** Gives each graph section a number for the log (2026-10-29), to see whether a hold after the landscape toggle reaches a section that is gone */
private var nextGraphSectionId = 1

/** Moves the pill up over the treatment belt (48 dp, of which 16 dp overlap the BG graph). */
private val INSPECT_PILL_OFFSET = (-32).dp

/** Width of the layout switch button in the screen's top right corner, which covers the first graph's corner in split. */
private val SPLIT_SWITCH_BUTTON_WIDTH = 48.dp

/** Size of the edit button (pencil) on a graph. The icon in it is 16 dp. */
private val GRAPH_EDIT_BUTTON_SIZE = 28.dp

// How far the day navigator strip is indented on the left, so it starts where the graphs' plots start rather than at the
// screen edge (2026-12-19, per explicit request). The same 36 dp the graph labels in this file use to clear the value axis.
private val NAV24H_START_INDENT = 36.dp

// 2026-12-30, per explicit request: the range the pencil on the "HP2= " line offers for the strip's height. The floor is
// where the three bands still read; above the ceiling it stops being a strip and becomes another graph.
internal const val NAV24H_MIN_HEIGHT_DP = 32
internal const val NAV24H_MAX_HEIGHT_DP = 160

/**
 * The day navigator's right margin (2026-12-20, per explicit request).
 *
 * Not the same as the left one, and it cannot be. The left 36 dp clears the graphs' value axis, which is real width the plots
 * do not have. On the right the graphs have no axis at all - their end axis is not drawn - so their plots run to the screen
 * edge and "the same as the other graphs" strictly means nothing at all. This is a small tidiness margin instead, so the
 * strip does not sit hard against the edge. Change the number freely; it lines the strip up with nothing in particular.
 */
private val NAV24H_END_INDENT = 8.dp

/** Which way a predicted curve is travelling, which decides the sentence spoken for it. */
internal enum class PredictionDirection { UP, DOWN, FLAT }

/**
 * The point of a predicted curve worth saying out loud, and which way it lies from [current].
 *
 * The furthest excursion from the current glucose, not the last point: a curve that dips to 3.2
 * before settling at 6.0 matters for the dip, and "heading down to" is how a user describes it.
 * A curve that only rises therefore reports its peak, one that only falls reports its trough, and
 * one that goes nowhere reports the value it holds.
 *
 * [values] must already be in the user's units. Returns null for an empty curve.
 */
internal fun predictionExtreme(values: List<Double>, current: Double): Pair<Double, PredictionDirection>? {
    if (values.isEmpty()) return null
    val highest = values.max()
    val lowest = values.min()
    val up = highest - current
    val down = current - lowest
    return when {
        up > down -> highest to PredictionDirection.UP
        down > up -> lowest to PredictionDirection.DOWN
        else      -> current to PredictionDirection.FLAT
    }
}

/**
 * The predicted curves in the order they are spoken, with the name each is spoken by.
 *
 * Carbs first because a meal is what a user is most often checking on, then insulin, then the two
 * that only appear in some setups. Absorbed COB exists on AMA only and is simply absent otherwise.
 */
private val PREDICTION_SPOKEN_ORDER = listOf(
    BgType.COB_PREDICTION to UiStrings.a11y_prediction_name_cob,
    BgType.IOB_PREDICTION to UiStrings.a11y_prediction_name_iob,
    BgType.A_COB_PREDICTION to UiStrings.a11y_prediction_name_acob,
    BgType.UAM_PREDICTION to UiStrings.a11y_prediction_name_uam,
    BgType.ZT_PREDICTION to UiStrings.a11y_prediction_name_zt
)

/** Series types available as BG graph overlays */
private val BG_OVERLAY_SERIES =
    listOf(SeriesType.ACTIVITY, SeriesType.PREDICTIONS, SeriesType.RAW_BG, SeriesType.UKF_BG, SeriesType.BG_PARABOLA)

/** Series types available for user-configurable secondary graphs (IOB + UI-only overlays excluded) */
internal val CONFIGURABLE_SERIES = SeriesType.entries.filter {
    it != SeriesType.IOB && it != SeriesType.PREDICTIONS && it != SeriesType.RAW_BG && it != SeriesType.UKF_BG && it != SeriesType.BG_PARABOLA
}

@OptIn(FlowPreview::class)
@Composable
fun GraphsSection(
    graphViewModel: GraphViewModel,
    isSimpleMode: Boolean,
    modifier: Modifier = Modifier,
    fitWholeWindow: Boolean = false,
    /**
     * Insulin and carbs on board, already formatted, for the spoken description of the BG graph.
     * The overview passes them; the history browser must NOT, because these are CURRENT values and
     * announcing them beside a past day would state something untrue about insulin.
     */
    iobText: String? = null,
    cobText: String? = null,
    /** Height of the bars drawn over the end of this section (the overview's preview mode), added to the space at its end. */
    overlaidBarsHeight: Dp = 0.dp,
    splitLayout: Boolean = false
) {
    val dateUtil = LocalDateUtil.current
    val masterZone = rememberMasterGraphTimeZone()
    val savedGraphConfig by graphViewModel.graphConfigFlow.collectAsStateWithLifecycle()
    val scaleLookbackHours by LocalPreferences.current.observe(IntNonKey.GraphScaleLookbackHours).collectAsStateWithLifecycle()
    // In simple mode: fixed layout (BG, IOB+BAS, COB — no overlays, no editing)
    val graphConfig = if (isSimpleMode) SIMPLE_MODE_CONFIG else savedGraphConfig

    // Zoom.x(...) allocates a fresh (non-equal, unmemoized) lambda instance on every call.
    // rememberVicoZoomState's underlying rememberSaveable is keyed on initialZoom/minZoom/maxZoom
    // by reference, so passing a freshly-allocated Zoom on every recomposition of this composable
    // tears down and recreates the VicoZoomState — resetting the zoom level back to initialZoom.
    // Memoize these once so all zoom states below stay stable across recompositions.
    // 2026-11-28, per explicit request: the overview opens on 2 hours, ending at the current time (was the 3 hour default)
    val defaultZoom = remember { Zoom.x(OVERVIEW_START_ZOOM_MINUTES) }
    // 2026-12-04, per explicit request: the wide landscape layout opens in Detailed graphs, on 30 minutes ending at the current
    // time. Once each time it opens (a rotation, the toggle to wide, the start of the app); S and U still switch after that, and
    // they open on the 2 hours. Portrait and split landscape keep the 2 hours. Not in the history browser.
    val wideLandscapeZoom = remember { Zoom.x(WIDE_LANDSCAPE_START_ZOOM_MINUTES) }
    val wideLandscape = isLandscape() && !splitLayout && !fitWholeWindow
    val graphPreferences = rememberGraphDisplayPreferences(wideLandscape)
    // 2026-11-28, per explicit request: a new key each time the graphs open, so every visit starts on those 2 hours at now
    // instead of the zoom and place saved from the last visit. A plain remember: it lives as long as this screen does.
    val graphOpenKey = remember { Any() }
    val bgMinZoom = remember { Zoom.x(Constants.GRAPH_TIME_RANGE_HOURS * 60.0) }
    val bgMaxZoom = remember { Zoom.x(MIN_GRAPH_ZOOM_MINUTES) }

    // Where the graphs start. The overview is a live view, so the last six hours anchored at the
    // right edge is what the user wants. The history browser shows one chosen day, and its window
    // ends at that day's midnight - the same six hours would be the late evening only, and for
    // today it would be hours that have not happened yet, which reads as an empty graph. There it
    // starts fully zoomed out, which is exactly the day, because the view model spans the axis over
    // the whole window in that mode. Both pick one of the zoom objects above rather than allocating
    // a new one - see the note above on why a fresh Zoom instance tears the state down.
    val startZoom = when {
        fitWholeWindow               -> bgMinZoom
        wideLandscape && graphPreferences.detailed -> wideLandscapeZoom
        else                         -> defaultZoom
    }

    // BG graph - primary interactive.
    // Wrapped in key(bgViewportResetTrigger) so bumping the trigger tears down and recreates both
    // states from scratch, snapping them back to their initial values (Scroll.Absolute.End /
    // startZoom). This is deliberate: VicoZoomState.zoom(Zoom) is pinch-gesture-oriented
    // (it applies a ratio anchored on the current canvas center via an async pendingScroll flow)
    // and produced a wrong end state when used to "reset to a fixed default" — recreating the
    // state objects is simpler and matches the exact positioning Vico itself already uses on first
    // composition. Only reset on real inactivity (rare, never mid-gesture), so this doesn't
    // reintroduce the "churn during an active gesture" issues found elsewhere in this file.
    // IMPORTANT: every effect below that reads bgScrollState/bgZoomState.value MUST be keyed on
    // them (not just Unit) — otherwise it keeps a stale reference to the abandoned pre-reset
    // objects forever, comparing live secondary-graph state against a frozen stale value and
    // firing wrong corrections (this caused the secondary graphs to visibly "dance"/flash on the
    // first attempt at this).
    var bgViewportResetTrigger by remember { mutableIntStateOf(0) }
    // 2026-12-30, per explicit request: the day strip sheet, opened by the pencil on the "HP2= " line.
    var editingNav24h by remember { mutableStateOf(false) }
    // Vico zooms on every mouse wheel event by itself, about the pointer, even when the event was already
    // consumed. On desktop that added a second zoom to each Ctrl + wheel step (too much per notch) and moved
    // the time at the right edge. Desktop zoom goes only through zoomStep below; Vico's direct zoom calls
    // still work with this off. Phones and tablets keep Vico's pinch zoom.
    val vicoZoomEnabled = LocalConfig.current.platform != AppPlatform.Desktop
    val (bgScrollState, bgZoomState) = key(bgViewportResetTrigger) {
        rememberSafeScrollState(openKey = graphOpenKey,
            scrollEnabled = true,
            initialScroll = Scroll.Absolute.End
        ) to rememberSafeZoomState(openKey = graphOpenKey,
            zoomEnabled = vicoZoomEnabled,
            initialZoom = startZoom,
            minZoom = bgMinZoom,
            maxZoom = bgMaxZoom
        )
    }

    // Pre-allocate secondary graph scroll/zoom states (up to MAX_SECONDARY_GRAPHS)
    // The same zoom bounds as the BG graph (upstream 761dc737ff has the same fix): without them Vico clamps each graph to
    // "the whole axis fills the width", so with little history their now line sat to the right of the BG one.
    // These are always created to keep Compose's remember slots stable.
    // A drag here moves the other lower graphs. A pinch uses the same width limits as the main graph,
    // so the copied width is not clamped back.
    val sec0scroll = rememberSafeScrollState(openKey = graphOpenKey, scrollEnabled = true, initialScroll = Scroll.Absolute.End)
    val sec0zoom = rememberSafeZoomState(openKey = graphOpenKey, zoomEnabled = vicoZoomEnabled, initialZoom = startZoom, minZoom = bgMinZoom, maxZoom = bgMaxZoom)
    val sec1scroll = rememberSafeScrollState(openKey = graphOpenKey, scrollEnabled = true, initialScroll = Scroll.Absolute.End)
    val sec1zoom = rememberSafeZoomState(openKey = graphOpenKey, zoomEnabled = vicoZoomEnabled, initialZoom = startZoom, minZoom = bgMinZoom, maxZoom = bgMaxZoom)
    val sec2scroll = rememberSafeScrollState(openKey = graphOpenKey, scrollEnabled = true, initialScroll = Scroll.Absolute.End)
    val sec2zoom = rememberSafeZoomState(openKey = graphOpenKey, zoomEnabled = vicoZoomEnabled, initialZoom = startZoom, minZoom = bgMinZoom, maxZoom = bgMaxZoom)
    val sec3scroll = rememberSafeScrollState(openKey = graphOpenKey, scrollEnabled = true, initialScroll = Scroll.Absolute.End)
    val sec3zoom = rememberSafeZoomState(openKey = graphOpenKey, zoomEnabled = vicoZoomEnabled, initialZoom = startZoom, minZoom = bgMinZoom, maxZoom = bgMaxZoom)
    val sec4scroll = rememberSafeScrollState(openKey = graphOpenKey, scrollEnabled = true, initialScroll = Scroll.Absolute.End)
    val sec4zoom = rememberSafeZoomState(openKey = graphOpenKey, zoomEnabled = vicoZoomEnabled, initialZoom = startZoom, minZoom = bgMinZoom, maxZoom = bgMaxZoom)

    // Collect nowTimestamp ONCE so all graphs use the same value (avoids separate recompositions every 30s)
    val nowTimestamp by graphViewModel.nowTimestamp.collectAsStateWithLifecycle()

    // Collect time range ONCE so all graphs use the exact same values in the same frame.
    // Without this, each graph independently collects derivedTimeRange via
    // collectAsStateWithLifecycle(), which can recompose in different frames —
    // causing minTimestamp divergence and scroll misalignment (pixel position
    // maps to different time when x-axis ranges differ).
    val derivedTimeRange by graphViewModel.derivedTimeRange.collectAsStateWithLifecycle()

    // One basal snapshot for all graphs: columns and their scales must use the same data.
    val basalSnapshot by graphViewModel.basalGraphFlow.collectAsStateWithLifecycle()

    // BG's own visible window, sourced from the fixed IOB graph's already-computed visible range
    // (its scroll/zoom are synced to BG's, see the sync LaunchedEffect below) — not from a
    // decoration on BG's own chart, since that was tried and found to break BG's pinch-zoom
    // gesture handling.
    // As times in ms (2026-11-19, per explicit request), see SecondaryGraphCompose's onVisibleRangeChanged
    var iobVisibleRange by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    val visibleMinutes = iobVisibleRange?.let { (start, end) -> (end - start) / 60_000.0 }
    val isDesktop = LocalConfig.current.platform == AppPlatform.Desktop
    val windowSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = with(LocalDensity.current) { windowSize.width.toDp().value.toDouble() }
    // Phones: the SMBs in the visible window count too (see useCleanGraphForPhone)
    val treatments by graphViewModel.treatmentGraphFlow.collectAsStateWithLifecycle()
    val smbsInView = if (isDesktop) 0 else iobVisibleRange?.let { (from, to) ->
        treatments.boluses.count { it.bolusType == BolusType.SMB && it.isValid && it.timestamp in from..to }
    } ?: 0
    val cleanGraphForWindow =
        if (isDesktop) useCleanGraphForDesktopWindow(visibleMinutes, DEFAULT_GRAPH_ZOOM_MINUTES, windowWidthDp, splitLayout)
        else useCleanGraphForPhone(visibleMinutes, smbsInView, landscape = windowSize.width > windowSize.height, splitLayout = splitLayout)
    // Desktop: a long press on the IOB or basal icon ends the clean graph until the zoom changes.
    val cleanGraphOverride by graphViewModel.cleanGraphOverride.collectAsStateWithLifecycle()
    SideEffect { graphViewModel.cleanGraphCanBeOverridden = isDesktop && cleanGraphForWindow }
    var overrideStartMinutes by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(cleanGraphOverride) { overrideStartMinutes = if (cleanGraphOverride) visibleMinutes else null }
    LaunchedEffect(visibleMinutes) {
        val start = overrideStartMinutes
        // Scrolling keeps the width, so only a real zoom (more than 1 minute) ends the override
        if (start != null && visibleMinutes != null && abs(visibleMinutes - start) > 1.0) graphViewModel.clearCleanGraphOverride()
    }
    val automaticCleanGraph = cleanGraphForWindow && !cleanGraphOverride
    // The setting decides only whether the automatic clean graph also hides the text lines (2026-10-21, per explicit
    // request). The SMB labels and the arrows are hidden in any case.
    val cleanGraphHidesTextLines by LocalPreferences.current.observe(BooleanKey.ApsAutoIsfAutoCleanGraph).collectAsStateWithLifecycle()
    // Simple graphs (2026-11-21, per explicit request; the chip next to AIV): the main graph superclean at SIMPLE_BG_HEIGHT_DP, G1 at
    // SIMPLE_IOB_HEIGHT_DP, G2 onwards curves only at SIMPLE_SECONDARY_HEIGHT_DP, without their heading and time rows. The last
    // graph (the BG copy) is unchanged. Display only: the saved heights stay for Detailed.
    val simpleGraphs by LocalPreferences.current.observe(BooleanNonKey.ApsAutoIsfSimpleGraphs).collectAsStateWithLifecycle()
    // The Simple heights the pencil set, see SimpleGraphHeights (2026-12-03, per explicit request)
    val simpleHeights by graphViewModel.simpleHeights.collectAsStateWithLifecycle()
    // "U" graphs (2026-11-27, per explicit request): the main and IOB graphs drawn by upstream's own code (graphs/upstream).
    // G2 and below stay as in Detailed. Simple wins when both are set.
    val upstreamGraphs by LocalPreferences.current.observe(BooleanNonKey.ApsAutoIsfUpstreamGraphs).collectAsStateWithLifecycle()
    val upstreamMode = upstreamGraphs && !simpleGraphs
    val hideG2ThroughG4InSimple by LocalPreferences.current.observe(BooleanKey.HideG2G3InSimpleGraphs).collectAsStateWithLifecycle()
    val hideG2ThroughG4InUpstream by LocalPreferences.current.observe(BooleanKey.HideG2G4InUpstreamGraphs).collectAsStateWithLifecycle()
    val hideG2ThroughG4 = graphViewModel.hasNonAutoIsfGraphSource() || (simpleGraphs && hideG2ThroughG4InSimple) ||
        (upstreamMode && hideG2ThroughG4InUpstream)
    // iOS and Windows have their own Simple heights (2026-11-21, per explicit request), see simpleSecondaryHeightDp
    val simpleIosOrDesktop = LocalConfig.current.platform != AppPlatform.Android
    // 2026-12-04, per explicit request: each screen mode keeps its own heights, see GraphHeightsByMode
    val heightsByMode by graphViewModel.heightsByMode.collectAsStateWithLifecycle()
    val heightMode = graphHeightMode(landscape = windowSize.width > windowSize.height, split = splitLayout, large = largeModeOn())
    SideEffect { graphViewModel.heightMode = heightMode }
    fun simpleHeight(target: GraphHeightTarget): Int =
        heightsByMode.simple(heightMode, target) ?: simpleHeights.height(target, simpleIosOrDesktop, graphConfig)
    // 2026-12-05, per explicit request: U graphs keep their own heights too. Without one, a U graph uses the height it used before.
    fun upstreamHeight(target: GraphHeightTarget): Int? = if (upstreamMode) heightsByMode.upstream(heightMode, target) else null
    fun detailedHeight(target: GraphHeightTarget, saved: Int): Int =
        upstreamHeight(target) ?: heightsByMode.detailed(heightMode, target) ?: saved

    // Settle further before feeding into BG specifically: unlike the secondary graphs (which are
    // non-interactive and unaffected by frequent updates), BG has live pinch-zoom. Updating its
    // axis range on every ~80ms tick during an active gesture kept changing the Y-axis label
    // width/layerDimensions mid-gesture and broke pinch-zoom. Only update once the window has
    // been stable for a bit, i.e. after the gesture ends.
    var iobVisibleRangeSettled by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    LaunchedEffect(Unit) {
        snapshotFlow { iobVisibleRange }
            .debounce(400)
            .collect { iobVisibleRangeSettled = it }
    }

    // Already times (2026-11-19)
    val bgVisibleTimeRange = iobVisibleRangeSettled

    // Treatment belt graph - non-interactive, synced from BG
    val beltScrollState = rememberSafeScrollState(openKey = graphOpenKey,
        scrollEnabled = false,
        initialScroll = Scroll.Absolute.End
    )
    val beltZoomState = rememberSafeZoomState(openKey = graphOpenKey,
        zoomEnabled = false,
        initialZoom = startZoom,
        minZoom = bgMinZoom,
        maxZoom = bgMaxZoom
    )

    // Fixed IOB graph. A drag here moves the other lower graphs, not the main graph.
    val iobScrollState = rememberSafeScrollState(openKey = graphOpenKey, scrollEnabled = true, initialScroll = Scroll.Absolute.End)
    val iobZoomState = rememberSafeZoomState(openKey = graphOpenKey, zoomEnabled = vicoZoomEnabled, initialZoom = startZoom, minZoom = bgMinZoom, maxZoom = bgMaxZoom)

    // Graph 5 is a second copy of the main glucose graph. A drag here moves the other lower graphs.
    val g5ScrollState = rememberSafeScrollState(openKey = graphOpenKey, scrollEnabled = true, initialScroll = Scroll.Absolute.End)
    val g5ZoomState = rememberSafeZoomState(openKey = graphOpenKey, zoomEnabled = vicoZoomEnabled, initialZoom = startZoom, minZoom = bgMinZoom, maxZoom = bgMaxZoom)
    // In Simple graphs only, worked out in GraphViewModel.showGraph5 (2026-12-03)
    val showGraph5 by graphViewModel.showGraph5.collectAsStateWithLifecycle()
    // The 24 hour navigator strip under the IOB graph. Not in the history browser, which already shows a whole window.
    val showNav24h by graphViewModel.showNav24h.collectAsStateWithLifecycle()
    val graph5BglOnly by graphViewModel.graph5BglOnly.collectAsStateWithLifecycle()
    val showGraph5Now = rememberUpdatedState(showGraph5)

    // Active graph count — rememberUpdatedState so coroutines always read the latest value
    // without writing to state during composition. Unattached states are no-ops for
    // .zoom()/.scroll(), but we skip them to avoid redundant calls.
    val activeCount by rememberUpdatedState(
        graphConfig.secondaryGraphs.size.coerceAtMost(GraphConfig.MAX_SECONDARY_GRAPHS)
    )

    // Which secondary graphs the layout below actually draws. hideG2ThroughG4 leaves the first three out, so nothing is
    // composed for them and no chart is attached to their scroll states: scroll() does nothing and their own max never
    // changes. The sync wrote to them all the same, and once the realign arrived it asked them to move every few seconds
    // for as long as the app ran (iPhone 19 Dec: graph 1 left at 9551.0 with its own max stuck at 9574.0 for half an
    // hour, fourteen realign lines, not one of which could take). Every loop in the sync reads this (2026-12-20).
    val drawnSecondaries by rememberUpdatedState((0 until activeCount).filter { !hideG2ThroughG4 || it >= 3 })

    // What each secondary graph shows, for the log, so a line names the graph rather than only its number: a reader had
    // to guess which index was the steps graph, and guessed wrong (2026-12-20). Held in state so the log lines written
    // from the long-lived coroutines below use the current configuration, not the one the coroutine started with.
    val secondaryNames by rememberUpdatedState(
        (0 until GraphConfig.MAX_SECONDARY_GRAPHS).map { i ->
            val series = graphConfig.secondaryGraphs.getOrNull(i)?.series.orEmpty()
            if (series.isEmpty()) "graph ${i + 1} (sec$i)" else "graph ${i + 1} (sec$i, ${series.joinToString("+") { it.name }})"
        }
    )

    // All secondary scroll/zoom states in arrays for indexed access (keyed to rebuild if state identity changes)
    val secScrollStates = remember(sec0scroll, sec1scroll, sec2scroll, sec3scroll, sec4scroll) {
        arrayOf(sec0scroll, sec1scroll, sec2scroll, sec3scroll, sec4scroll)
    }
    val secZoomStates = remember(sec0zoom, sec1zoom, sec2zoom, sec3zoom, sec4zoom) {
        arrayOf(sec0zoom, sec1zoom, sec2zoom, sec3zoom, sec4zoom)
    }

    // 2026-10-24, per explicit request: each graph's layout, so scroll and zoom are copied as times (see ChartGeometry). The BG
    // graph's big markers give it other pixel steps than the lower graphs, so the same pixels or zoom factor meant another time.
    // The sync below works in main (BG) graph units: a lower graph's values are turned into them when read, and back into
    // that graph's own units when written. A graph without a layout yet (or the belt, which is not drawn) is left as it is.
    // A scope for the graph sync log alone, declared here because the sync runs above zoomScope (2026-12-19).
    val graphLogScope = rememberCoroutineScope()
    val bgGeometry = remember { ChartGeometryHolder() }
    val iobGeometry = remember { ChartGeometryHolder() }
    val g5Geometry = remember { ChartGeometryHolder() }
    val secGeometry = remember { Array(secScrollStates.size) { ChartGeometryHolder() } }
    fun geometryOf(scroll: VicoScrollState): ChartGeometry? = when {
        scroll === bgScrollState  -> bgGeometry.value
        scroll === iobScrollState -> iobGeometry.value
        scroll === g5ScrollState  -> g5Geometry.value
        else                      -> secScrollStates.indexOfFirst { it === scroll }.takeIf { it >= 0 }?.let { secGeometry[it].value }
    }
    // The holder itself, not only its value: the graph sync log reads its draw counter (2026-12-19).
    fun holderOf(scroll: VicoScrollState): ChartGeometryHolder? = when {
        scroll === bgScrollState  -> bgGeometry
        scroll === iobScrollState -> iobGeometry
        scroll === g5ScrollState  -> g5Geometry
        else                      -> secScrollStates.indexOfFirst { it === scroll }.takeIf { it >= 0 }?.let { secGeometry[it] }
    }
    fun geometryOfZoom(zoom: VicoZoomState): ChartGeometry? = when {
        zoom === bgZoomState  -> bgGeometry.value
        zoom === iobZoomState -> iobGeometry.value
        zoom === g5ZoomState  -> g5Geometry.value
        else                  -> secZoomStates.indexOfFirst { it === zoom }.takeIf { it >= 0 }?.let { secGeometry[it].value }
    }
    fun zoomFor(scroll: VicoScrollState): Float = when {
        scroll === bgScrollState  -> bgZoomState.value
        scroll === iobScrollState -> iobZoomState.value
        scroll === g5ScrollState  -> g5ZoomState.value
        else                      -> secScrollStates.indexOfFirst { it === scroll }.takeIf { it >= 0 }?.let { secZoomStates[it].value } ?: 0f
    }
    /** A main graph scroll as the scroll that shows the same time on [target]. */
    // Null when the target graph's layout or zoom is not known yet, so the copy sites leave it alone rather than
    // writing the main graph's own pixels into a graph of a different width (2026-12-19).
    fun scrollForGraph(mainScroll: Float, target: VicoScrollState): Float? =
        convertScrollOrNull(mainScroll, bgGeometry.value, bgZoomState.value, geometryOf(target), zoomFor(target))
    /**
     * [scroll] of [source] in main graph units, or NaN when that cannot be worked out.
     *
     * NaN rather than the scroll itself (2026-12-19): a graph reports a zoom of 0 until it has been measured once, and
     * handing its own pixels back as though they were the main graph's made the sync read a move the graph never made.
     * The scan below skips a graph whose place is not finite, so it is left alone until it has a layout.
     */
    fun scrollInMain(scroll: Float, source: VicoScrollState): Float =
        convertScrollOrNull(scroll, geometryOf(source), zoomFor(source), bgGeometry.value, bgZoomState.value) ?: Float.NaN
    fun zoomForGraph(mainZoom: Float, target: VicoZoomState): Float = convertZoom(mainZoom, bgGeometry.value, geometryOfZoom(target))
    fun zoomInMain(zoom: Float, source: VicoZoomState): Float = convertZoom(zoom, geometryOfZoom(source), bgGeometry.value)

    // Set just before this code moves the main graph, so that move is not counted as a finger drag.
    val skipInteractionUntilMs = remember { longArrayOf(0L) }
    // Only horizontal drags and pinches permit a lower graph to drive the shared timeline.
    // A page scroll must not turn a lower graph's layout change into time navigation.
    val lastTouchMs = remember { longArrayOf(0L) }
    val pageScrolling = remember { booleanArrayOf(false) }
    // When a move was last copied to the other graphs. A fling keeps going after the finger lifts, on iOS for more
    // than GRAPH_TOUCH_WINDOW_MS. It then counted as "moved by itself" and the other graphs were pulled back while the
    // flung one kept going (2026-10-20). Each copy keeps the move counted as the user's for GRAPH_FLING_CHAIN_MS more.
    val lastShareMs = remember { longArrayOf(0L) }
    fun recentTouch(): Boolean {
        if (pageScrolling[0]) return false
        val now = dateUtil.now()
        return now - lastTouchMs[0] < GRAPH_TOUCH_WINDOW_MS ||
            (lastTouchMs[0] != 0L && now - lastShareMs[0] < GRAPH_FLING_CHAIN_MS)
    }
    // The live overview stays on the current time until the user drags the main graph.
    var followNow by remember { mutableStateOf(!fitWholeWindow) }
    var placedOnNow by remember(bgScrollState) { mutableStateOf(false) }
    // Lay out and draw every graph before revealing them. Scroll settling alone does not mean
    // Vico has applied the basal ranges to the model it draws.
    var renderedGraphs by remember {
        mutableStateOf(emptyMap<Int, Boolean>())
    }
    val expectedGraphs = buildSet {
        // Upstream's main and IOB graphs (U mode) do not report when they are drawn
        if (!upstreamMode) {
            add(-1) // Main BG
            add(-2) // Fixed IOB
        }
        for (i in 0 until activeCount) {
            if ((!hideG2ThroughG4 || i >= 3) && graphConfig.secondaryGraphs[i].series.isNotEmpty()) add(i)
        }
        if (showGraph5) add(-3)
    }
    val allGraphsRendered = expectedGraphs.all { renderedGraphs[it] == true }
    val latestAllGraphsRendered by rememberUpdatedState(allGraphsRendered)
    // 2026-12-19: basalSnapshot and derivedTimeRange are deliberately NOT keys here. A client that follows a busy
    // master gets a new TemporaryBasal row every second or two, and each one reset this to false, so holdGraphFrame
    // kept drawing the frame from before and the graphs looked frozen for minutes on end (iPhone 19 Dec 19:17-19:21,
    // fifteen rebuilds in four minutes, and no touch reached the graphs at all in that time). Data that only changes
    // what a chart draws is updated in place. The held frame is for a real rebuild: a new scroll state, a config
    // change, or graph 5 appearing.
    var graphsReady by remember(bgScrollState, bgZoomState, graphConfig, showGraph5) { mutableStateOf(false) }
    // How often the basal data changed since the graphs were last built, for the "ready" line below (2026-12-19).
    val basalChanges = remember(bgScrollState, bgZoomState) { intArrayOf(0) }
    LaunchedEffect(basalSnapshot) { basalChanges[0]++ }
    // What made the graphs build again, so the log tells a rebuild from a freeze (2026-12-19). The first pass is
    // the first build, not a rebuild, so it says nothing.
    val rebuildSeen = remember { booleanArrayOf(false) }
    LaunchedEffect(graphConfig, showGraph5) {
        if (!rebuildSeen[0]) {
            rebuildSeen[0] = true
            return@LaunchedEffect
        }
        graphViewModel.graphSyncLog("rebuild", "graph config or graph 5 changed - every graph is built again")
    }
    val graphsHiddenSince = remember(bgScrollState, bgZoomState) { dateUtil.now() }
    // 2026-12-31, per explicit request: placedOnNow says only that the placement ran, not that the graph ended up on
    // now. A graph still parked on Scroll.Absolute.End satisfied it, so the frame was shown and the startup guard then
    // moved it, which is the jump that reads as "lands on the end, then corrects itself". Wait for a window that really
    // ends near now. Upstream's IOB graph does not report its visible range, so it cannot be asked.
    val windowEndsOnNow = upstreamMode ||
        iobVisibleRangeSettled?.let { it.second <= nowTimestamp + STARTUP_GUARD_PAST_NOW_MS } == true
    val positionSettled = (placedOnNow && windowEndsOnNow) ||
        (bgScrollState.maxValue.isFinite() && bgScrollState.maxValue <= 24f)
    // U mode: upstream's IOB graph does not report its visible range
    val graphsSettled = positionSettled && derivedTimeRange != null && (upstreamMode || iobVisibleRangeSettled != null)
    LaunchedEffect(bgScrollState, bgZoomState, graphConfig, showGraph5, basalSnapshot, derivedTimeRange, graphsSettled, allGraphsRendered) {
        if (graphsReady || !allGraphsRendered) return@LaunchedEffect
        if (!graphsSettled) {
            // Empty data may never give a scroll range. Only that case may use the fallback.
            if (derivedTimeRange != null) return@LaunchedEffect
            delay(GRAPHS_READY_TIMEOUT_MS)
        }
        // Let child effects mark the new window pending before accepting an older model.
        withFrameNanos { }
        if (!latestAllGraphsRendered) return@LaunchedEffect
        graphsReady = true
        graphViewModel.graphSyncLog(
            "ready",
            "all graph models drawn after ${dateUtil.now() - graphsHiddenSince} ms, basal changes since the graphs were made: ${basalChanges[0]}"
        )
    }
    // 2026-11-27, per explicit request: never stay hidden. 27 Nov 21:53 (Windows client) the graphs stayed hidden for 3 minutes
    // because one graph never reported it was drawn, until a D/S/U switch rebuilt them. With data in place, they are shown
    // GRAPHS_READY_TIMEOUT_MS later whatever is still missing, and the log names what was missing.
    val latestExpectedGraphs by rememberUpdatedState(expectedGraphs)
    val latestPositionSettled by rememberUpdatedState(positionSettled)
    val latestIobRangeSettled by rememberUpdatedState(iobVisibleRangeSettled != null)
    LaunchedEffect(bgScrollState, bgZoomState, graphConfig, showGraph5, basalSnapshot, derivedTimeRange) {
        if (derivedTimeRange == null) return@LaunchedEffect
        delay(GRAPHS_READY_TIMEOUT_MS)
        if (graphsReady) return@LaunchedEffect
        val missing = latestExpectedGraphs.filter { renderedGraphs[it] != true }.sorted()
        graphsReady = true
        graphViewModel.graphSyncLog(
            "ready",
            "by timeout after ${dateUtil.now() - graphsHiddenSince} ms: missing $missing positionSettled=$latestPositionSettled " +
                "iobRangeSettled=$latestIobRangeSettled upstreamMode=$upstreamMode simple=$simpleGraphs"
        )
    }
    // The basal scroll hold of 17 Nov (chk516) is gone again (2026-11-17, per explicit request): it froze the graphs during a
    // pinch or a drag (iPhone 05:54-05:55, 44 pinches in a row). Graph 1 now fits its basal with look-ahead while scrolling
    // instead, see SecondaryGraphCompose's basalMaxY.
    val latestTimeRange = rememberUpdatedState(derivedTimeRange)
    val latestNow = rememberUpdatedState(nowTimestamp)
    // For the two-finger gesture log (2026-11-19): its pointer loop starts once, so it reads the current states through these
    val latestGraphsReady = rememberUpdatedState(graphsReady)
    val latestBgZoomState = rememberUpdatedState(bgZoomState)
    val latestIobZoomState = rememberUpdatedState(iobZoomState)
    val latestBgScrollState = rememberUpdatedState(bgScrollState)

    SideEffect {
        graphViewModel.aivHistoryEndTime = if (followNow) null
        else (bgVisibleTimeRange?.second ?: derivedTimeRange?.second)?.coerceAtMost(nowTimestamp)
    }

    // A drag on any graph is copied to every graph, including the main one. Until that lands,
    // do not treat the old position as a new drag.
    val pendingScroll = remember { floatArrayOf(Float.NaN) }
    // The scroll and zoom this code last wrote. A graph moving toward that value is catching up.
    // A graph moving away from it is the finger.
    val appliedScroll = remember { floatArrayOf(Float.NaN) }
    val appliedZoom = remember { floatArrayOf(Float.NaN) }
    // The chart under the finger. scroll() on that chart waits until the finger lifts, and that
    // wait blocks the copy to every chart listed after it. Leave this one alone.
    val drivingScroll = remember { arrayOfNulls<VicoScrollState>(1) }
    // 2026-11-27, per explicit request: the places this code sent to the graphs in the last few seconds (time, main-graph scroll).
    // A lower graph that lands on one of them late is catching up, not a finger. 27 Nov Client2 05:17-05:18: such late
    // catch-ups were shared back as drags, so every ~2 s all graphs jumped to the previous place and then on (the flicker).
    val recentSharedPlaces = remember { ArrayDeque<Pair<Long, Float>>() }
    fun isSharedEcho(scroll: Float): Boolean {
        val now = dateUtil.now()
        while (recentSharedPlaces.isNotEmpty() && now - recentSharedPlaces.first().first > SHARED_ECHO_MS) recentSharedPlaces.removeFirst()
        return recentSharedPlaces.any { abs(it.second - scroll) <= SHARED_ECHO_PX }
    }

    // Observe BG graph scroll/zoom and sync to belt + active secondary graphs
    // Keys include ALL state objects — identical pattern to the original working sync
    LaunchedEffect(
        bgScrollState, bgZoomState, beltScrollState, beltZoomState,
        iobScrollState, iobZoomState,
        sec0scroll, sec0zoom, sec1scroll, sec1zoom,
        sec2scroll, sec2zoom, sec3scroll, sec3zoom,
        sec4scroll, sec4zoom
    ) {
        var lastZoom = Float.NaN
        var lastSentScroll = Float.NaN
        // Do not report a user interaction from here: the scroll/zoom values also change without the user
        // (viewport reset on a new BG, the prediction nudge, Vico's initial scroll to the end). Real gestures
        // are reported by onScrollOrZoomGesture on the BG chart.
        snapshotFlow { bgScrollState.value to bgZoomState.value }
            .conflate()
            .collect { (scroll, zoom) ->
                val skip = drivingScroll[0]
                val drawn = drawnSecondaries
                // NaN is not equal to NaN, so an unready zoom would be copied on every tick.
                // A zoom that is not a real number is left alone. Multiplying it keeps the NaN,
                // and the chart crashes.
                if (zoom.isFinite() && zoom > 0f && zoom != lastZoom) {
                    lastZoom = zoom
                    appliedZoom[0] = zoom
                    if (beltZoomState.value.isFinite()) beltZoomState.copyFactorIfDifferent(zoomForGraph(zoom, beltZoomState))
                    if (iobZoomState.value.isFinite()) iobZoomState.copyFactorIfDifferent(zoomForGraph(zoom, iobZoomState))
                    if (showGraph5Now.value && g5ZoomState.value.isFinite()) g5ZoomState.copyFactorIfDifferent(zoomForGraph(zoom, g5ZoomState))
                    for (i in drawn) {
                        if (secZoomStates[i].value.isFinite()) secZoomStates[i].copyFactorIfDifferent(zoomForGraph(zoom, secZoomStates[i]))
                    }
                }
                // Before the chart has a width, the scroll value is 0. Copying that 0 replaces
                // the initial "recent time" position on the other graphs.
                // A zoom-only tick must not copy the scroll.
                if (scroll.isFinite() && bgScrollState.maxValue > 1f &&
                    (lastSentScroll.isNaN() || abs(scroll - lastSentScroll) > 1f)
                ) {
                    lastSentScroll = scroll
                    pendingScroll[0] = Float.NaN
                    appliedScroll[0] = scroll
                    beltScrollState.copyPixelsIfDifferent(scrollForGraph(scroll, beltScrollState), skip)
                    iobScrollState.copyPixelsIfDifferent(scrollForGraph(scroll, iobScrollState), skip)
                    if (showGraph5Now.value) g5ScrollState.copyPixelsIfDifferent(scrollForGraph(scroll, g5ScrollState), skip)
                    for (i in drawn) secScrollStates[i].copyPixelsIfDifferent(scrollForGraph(scroll, secScrollStates[i]), skip)
                }
            }
    }

    // 2026-12-19, per explicit request: a graph that draws for the first time after a move kept a wrong place. The sync
    // above pushes only when the main graph's scroll changes, and convertScroll() hands back the main graph's own pixels when
    // the target's layout is not known yet (see ChartGeometry), so a graph whose layout arrives after that push stays where
    // the unconverted value put it until the next move. The steps graph showed it most: its four-digit labels make its plot
    // narrower than the main graph's, so the same pixels land at another time. A graph reports here once it has drawn, and by
    // then its layout is known, so put the main graph's current place and zoom on every graph again. The startup guard below
    // did this too, but only while nothing had been touched and only for its first minutes.
    LaunchedEffect(renderedGraphs, derivedTimeRange) {
        if (fitWholeWindow) return@LaunchedEffect
        val mainScroll = bgScrollState.value
        if (!mainScroll.isFinite() || bgScrollState.maxValue <= 1f) return@LaunchedEffect
        val skip = drivingScroll[0]
        val mainZoom = bgZoomState.value
        val drawn = drawnSecondaries
        if (mainZoom.isFinite() && mainZoom > 0f) {
            for (i in drawn) {
                if (secZoomStates[i].value.isFinite()) secZoomStates[i].copyFactorIfDifferent(zoomForGraph(mainZoom, secZoomStates[i]))
            }
        }
        for (i in drawn) secScrollStates[i].copyPixelsIfDifferent(scrollForGraph(mainScroll, secScrollStates[i]), skip)
    }

    // Back in the foreground (2026-11-16, per explicit request): on iOS the graphs stay alive in the background, so after
    // "Away for 8304s" they opened on the hours they showed before, not on now. Each return counts here; it follows the
    // current time again, puts it on the right edge at once and starts the startup guard below again.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var foregroundCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifecycle) {
        var wasResumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        lifecycle.currentStateFlow.collect { state ->
            val resumed = state.isAtLeast(Lifecycle.State.RESUMED)
            if (resumed && !wasResumed) foregroundCount++
            wasResumed = resumed
        }
    }
    LaunchedEffect(bgScrollState, foregroundCount) {
        if (foregroundCount == 0 || fitWholeWindow) return@LaunchedEffect
        val nowMs = dateUtil.now()
        // A finger on the graphs right now keeps its place
        if (nowMs - lastTouchMs[0] < GRAPH_TOUCH_WINDOW_MS) return@LaunchedEffect
        followNow = true
        val range = latestTimeRange.value
        graphViewModel.graphSyncLog("foreground", "back in the foreground - rangeFirst=${range?.first} bgScroll=${bgScrollState.value} bgMax=${bgScrollState.maxValue}")
        if (range == null) return@LaunchedEffect
        skipInteractionUntilMs[0] = nowMs + 1000L
        bgScrollState.scroll(scrollSoNowIsAtEnd(range.first, nowMs))
    }

    // 2026-11-28, per explicit request: a D/S/U switch builds another main graph, which kept no place or opened elsewhere. As on a
    // return to the foreground, it follows the current time again and puts now on the right edge, once the new graph has its
    // layout; the sync above copies that to the other graphs. Since 2026-12-30 a change of window size counts too, see below.
    // 2026-12-30, per explicit request: the window size belongs in this key as much as the mode does. An iPhone Duo
    // opening or closing rebuilds the graph without changing the mode, so a key of the mode alone never fired and the
    // graph stayed where it was, which is the right-hand end. A rotation is the same kind of change.
    val graphModeKey = when {
        upstreamMode -> "U"
        simpleGraphs -> "S"
        else         -> "D"
    } + " ${windowSize.width}x${windowSize.height}"
    // The layout last placed (a plain holder, not state): the first composition and a recomposition in the same layout move nothing
    val placedGraphMode = remember { arrayOf(graphModeKey) }
    LaunchedEffect(bgScrollState, graphModeKey) {
        if (graphModeKey == placedGraphMode[0]) return@LaunchedEffect
        placedGraphMode[0] = graphModeKey
        if (fitWholeWindow) return@LaunchedEffect
        // 2026-12-30, per explicit request: the scroll the user made belongs to the graph that has just gone, so the
        // new graph starts with no touch history. Without this the startup guard below stays switched off for the rest
        // of the run (it skips on !followNow, and its safety net only fires when lastTouchMs is still 0), and this
        // placement is then the only thing that can put now back on the right edge. When it loses the race with the new
        // layout, the graph opens at Scroll.Absolute.End - the end of the predictions, with now off to the left. Seen
        // going from wide landscape detailed, after a scroll, to simple portrait.
        lastTouchMs[0] = 0L
        // The new chart has no width yet: wait up to 3 s for its layout
        val waitUntil = dateUtil.now() + 3_000L
        while (bgScrollState.maxValue <= 24f && dateUtil.now() < waitUntil) delay(100L)
        val nowMs = dateUtil.now()
        followNow = true
        val range = latestTimeRange.value
        graphViewModel.graphSyncLog("mode", "graph mode $graphModeKey - rangeFirst=${range?.first} bgScroll=${bgScrollState.value} bgMax=${bgScrollState.maxValue}")
        if (range == null) return@LaunchedEffect
        skipInteractionUntilMs[0] = nowMs + 1000L
        bgScrollState.scroll(scrollSoNowIsAtEnd(range.first, nowMs))
    }

    // Startup guard (2026-10-07): a cold start sometimes left every graph on the OLDEST hours, with the current time off
    // the right edge, and neither the placement below nor the next reading moved it back. For the first
    // STARTUP_GUARD_MS, while the user has not touched a graph (followNow) and the visible window ends well before
    // now, put the current time on the right edge again; the sync above copies it to the other graphs. The println
    // lines (tag "GraphStart", visible in logcat) record what the placement and sync steps see, to find the real cause.
    // Also runs again after each return to the foreground (2026-11-16).
    LaunchedEffect(bgScrollState, foregroundCount) {
        if (fitWholeWindow) return@LaunchedEffect
        val startedAt = dateUtil.now()
        // The IOB window the guard last corrected (2026-11-19), see the check below
        var guardCorrectedWindow: Pair<Long, Long>? = null
        while (dateUtil.now() - startedAt < STARTUP_GUARD_MS) {
            // Fast at first (the lower graphs come up on stale positions in the first seconds), then relaxed.
            delay(if (dateUtil.now() - startedAt < 30_000L) 1_000L else STARTUP_GUARD_INTERVAL_MS)
            val range = latestTimeRange.value
            val visible = iobVisibleRange
            val nowMs = dateUtil.now()
            val sinceInteraction = nowMs - graphViewModel.lastInteractionMs
            println(
                "GraphStart guard: followNow=$followNow placedOnNow=$placedOnNow range=${range?.first} " +
                    "visible=$visible bgScroll=${bgScrollState.value} bgMax=${bgScrollState.maxValue} sinceInteractionMs=$sinceInteraction"
            )
            // Safety net (2026-10-08): followNow can only be cleared by a finger. If nothing has ever touched the graphs since
            // start, it was cleared by a misread startup move, so put it back.
            if (!followNow && lastTouchMs[0] == 0L) {
                graphViewModel.graphSyncLog("guard", "followNow was false with no touch since start - following the current time again")
                followNow = true
            }
            // 2026-11-18, per explicit request: once a finger has touched the graphs since this run started, the guard is done.
            // A new reading had set followNow again and the guard then pulled a scrolled-back view to now (iPhone 06:59:24).
            if (lastTouchMs[0] >= startedAt) continue
            // 2026-12-30, per explicit request: an interaction from BEFORE this run started belonged to the graph that
            // has gone, and must not hold the guard off. lastInteractionMs lives on the view model and so survives a
            // rebuild, while INTERACTION_GRACE_MS is 5 min and the guard itself only lives 3 (STARTUP_GUARD_MS), so a
            // touch anywhere in the 5 min before the rebuild switched the guard off for the whole of its life. Any
            // scroll, zoom or tap on the day strip did it, on every platform. The touch test above already compares
            // against startedAt; this now does the same, and still yields to a finger that is working now.
            val interactedThisRun = graphViewModel.lastInteractionMs >= startedAt
            if (!followNow || range == null || (interactedThisRun && sinceInteraction < INTERACTION_GRACE_MS)) continue
            // The lower graphs (IOB, the secondary graphs, graph 5, the belt) start from their own first-layout positions,
            // such as 2043 px = about 14 hours back, and nothing copies the main graph's place onto them until the main
            // graph moves. While nothing has been touched, put every one of them on the main graph's place.
            val mainScroll = bgScrollState.value
            if (placedOnNow && mainScroll.isFinite() && bgScrollState.maxValue > 24f) {
                beltScrollState.copyPixelsIfDifferent(scrollForGraph(mainScroll, beltScrollState), null)
                iobScrollState.copyPixelsIfDifferent(scrollForGraph(mainScroll, iobScrollState), null)
                if (showGraph5Now.value) g5ScrollState.copyPixelsIfDifferent(scrollForGraph(mainScroll, g5ScrollState), null)
                for (i in drawnSecondaries) secScrollStates[i].copyPixelsIfDifferent(scrollForGraph(mainScroll, secScrollStates[i]), null)
            }
            if (visible == null) continue
            // Now off either edge (2026-11-16): a window that starts after now does not show it either. Compared as times
            // (2026-11-19): in minutes from two different starts it once saw now 600 min off a window that ended on it.
            // 2026-12-30, per explicit request: also when the window runs well past now (STARTUP_GUARD_PAST_NOW_MS).
            // The two tests above fire only when now is off an edge. A graph parked on Scroll.Absolute.End - the end of
            // the predictions, which is where every graph is made - still shows now, a couple of hours in from the right
            // edge, so neither test was true and the guard logged its line and moved nothing for the whole three
            // minutes. That is the graph opening at the right-hand end, on every platform.
            val guardGapMs = (STARTUP_GUARD_GAP_MINUTES * 60_000).toLong()
            if (visible.second < nowMs - guardGapMs || visible.first > nowMs || visible.second > nowMs + STARTUP_GUARD_PAST_NOW_MS) {
                val nowX = timestampToX(nowMs, range.first)
                // 2026-11-19, per explicit request: once only for the same window. The window here is the IOB graph's, and that
                // graph cannot scroll past its last data, so when the data ends a few minutes before now the window never
                // moves and the guard used to scroll the main graph every 1-5 s for minutes (iPhone 17:57-17:58, 284 lines).
                val previous = guardCorrectedWindow
                if (previous != null && abs(visible.first - previous.first) < 60_000L && abs(visible.second - previous.second) < 60_000L) {
                    graphViewModel.graphSyncLog(
                        "guard",
                        "window did not move after the last correction (data ends ${(nowMs - visible.second) / 60_000L} min before now) - guard stops"
                    )
                    break
                }
                guardCorrectedWindow = visible
                graphViewModel.graphSyncLog(
                    "guard",
                    "window ${timestampToX(visible.first, range.first)}..${timestampToX(visible.second, range.first)} min, " +
                        "now is at $nowX min - putting now on the right edge"
                )
                skipInteractionUntilMs[0] = nowMs + 1000L
                bgScrollState.scroll(scrollSoNowIsAtEnd(range.first, nowMs))
            }
        }
    }

    // Auto-scroll when new BG value arrives
    val bgInfoState by graphViewModel.bgInfoState.collectAsStateWithLifecycle()
    var lastBgTimestamp by remember { mutableLongStateOf(0L) }

    LaunchedEffect(bgInfoState.bgInfo?.timestamp) {
        val newTimestamp = bgInfoState.bgInfo?.timestamp ?: return@LaunchedEffect
        if (lastBgTimestamp != 0L && newTimestamp > lastBgTimestamp) {
            // Skip auto-reset while user is interacting with the graph
            val sinceInteraction = dateUtil.now() - graphViewModel.lastInteractionMs
            if (sinceInteraction < INTERACTION_GRACE_MS) {
                lastBgTimestamp = newTimestamp
                return@LaunchedEffect
            }
            // Keep the hours the user is already looking at. Slide the window so the current
            // time is the right edge. Recreating the zoom state here used to snap back to 6 hours.
            val timeRange = derivedTimeRange
            graphViewModel.graphSyncLog("newReading", "timeRangeFirst=${timeRange?.first} bgScroll=${bgScrollState.value} bgMax=${bgScrollState.maxValue}")
            if (fitWholeWindow || timeRange == null) {
                bgScrollState.scroll(Scroll.Absolute.End)
            } else {
                followNow = true
                skipInteractionUntilMs[0] = dateUtil.now() + 1000L
                bgScrollState.scroll(scrollSoNowIsAtEnd(timeRange.first, dateUtil.now()))
            }
        }
        lastBgTimestamp = newTimestamp
    }

    // Opening puts the current time on the right edge. A drag on any graph moves every graph,
    // including the main one. A pinch on any graph sets the same width on every graph.
    // A rebuild that jumps a graph back to the start is not a drag.
    // Keyed on bgScrollState/bgZoomState (not Unit) — MUST restart when they're recreated by a
    // reset, otherwise this keeps comparing secondary graphs against a stale, abandoned pre-reset
    // reference forever and fires wrong corrections.
    var lastMainScroll by remember { mutableFloatStateOf(Float.NaN) }
    var lastMainMax by remember { mutableFloatStateOf(Float.NaN) }
    var lastMainZoom by remember { mutableFloatStateOf(Float.NaN) }
    val lastFollowerScroll = remember { FloatArray(8) { Float.NaN } }
    val lastFollowerZoom = remember { FloatArray(8) { Float.NaN } }
    // Which graphs are parked on their own last pixel right now (2026-12-19, for the stuck log below).
    // Keyed by the graph's name, not by its place in the list below: that list grows and shrinks with the graph count
    // and with graph 5, so a flag read at one length described a different graph at another. That is why one "stuck
    // started" for the IOB graph in the log of 19 Dec has no end (2026-12-20).
    val followerPinned = remember { mutableMapOf<String, Boolean>() }
    // When any graph's zoom last changed, see ZOOM_SETTLE_MS
    val lastZoomChangeMs = remember { longArrayOf(0L) }
    // 2026-10-20: why the main graph was set up again. A whole new graph area ("sectionShown") is a new screen; a
    // "stateNew" alone means the main graph's position and zoom were made again inside the same screen.
    DisposableEffect(Unit) {
        graphViewModel.graphSyncLog("sectionShown", "graph area shown")
        onDispose { graphViewModel.graphSyncLog("sectionGone", "graph area removed") }
    }
    LaunchedEffect(bgScrollState, bgZoomState) {
        graphViewModel.graphSyncLog(
            "stateNew",
            "main graph state made: scroll=${bgScrollState.value} max=${bgScrollState.maxValue} zoom=${bgZoomState.value} followNow=$followNow"
        )
    }

    LaunchedEffect(bgScrollState, bgZoomState) {
        snapshotFlow {
            val drawn = drawnSecondaries
            Triple(
                // The main graph's width rides along (2026-11-12, per explicit request): without it, a width that arrived
                // after the first check waited for the next 30 s clock tick, and the graphs stayed hidden until then
                // (desktop Client2, "drawn after 30173 ms" on return from the bolus calculator).
                //
                // Its scroll rides along too (2026-12-20, per explicit request). A snapshotFlow only runs again when a value
                // read inside this block changes, and the main graph's own position was not one of them: it was read in the
                // collect below, which is too late to wake anything. So dragging the main graph woke nothing, and the lower
                // graphs waited for the next clock tick before they followed. The iPhone log of 20 Dec shows five drags
                // between 12:01:30 and 12:01:59 with no share at all, then the first at 12:02:00 and every later drag kept up
                // within a second or two. It also explains why dragging a LOWER graph always worked: every lower graph's own
                // scroll is in the list below, so those woke the flow while the main graph could not.
                Triple(latestTimeRange.value, bgScrollState.maxValue, bgScrollState.value),
                latestNow.value,
                // In main graph units (2026-10-24), so every comparison below is between equal units
                buildList {
                    add(scrollInMain(iobScrollState.value, iobScrollState) to zoomInMain(iobZoomState.value, iobZoomState))
                    for (i in drawn) {
                        add(scrollInMain(secScrollStates[i].value, secScrollStates[i]) to zoomInMain(secZoomStates[i].value, secZoomStates[i]))
                    }
                    if (showGraph5Now.value) add(scrollInMain(g5ScrollState.value, g5ScrollState) to zoomInMain(g5ZoomState.value, g5ZoomState))
                }
            )
        }
            .conflate()
            .collect { (rangeAndMax, now, states) ->
                val range = rangeAndMax.first
                val bgScroll = bgScrollState.value
                val bgMax = bgScrollState.maxValue
                // The chart reports NaN until it has a size. Copying that crashes the point draw.
                if (!bgScroll.isFinite() || !bgMax.isFinite()) return@collect
                val bgZoom = bgZoomState.value
                val zoomOk = bgZoom.isFinite() && bgZoom > 0f
                // 2026-12-19: a graph sitting on its own last pixel cannot move, so it never reports a place, and
                // every other line in this log stays silent about it. That is the freeze seen on the phone: the graph
                // under the finger does not follow. Log it once when it starts and once when it ends, not every tick.
                if (placedOnNow && bgMax > 24f) {
                    val followers = buildList {
                        add("graph 0 (iob)" to iobScrollState)
                        for (i in drawnSecondaries) add(secondaryNames[i] to secScrollStates[i])
                        if (showGraph5Now.value) add("graph 5" to g5ScrollState)
                    }
                    // The main graph is well away from its own end, so no other graph should be parked on its end.
                    // 2026-12-20, per explicit request: 96 px, not 48. The main graph rests with the current time on the right
                    // edge, and the axis runs about 73 px past that time, so at rest it always sits about 73 px short of its own
                    // end. At 48 px that resting state counted as "well away", and every lower graph sitting quietly on its end
                    // was reported as stuck - dozens a day, each ending a second or two later when nothing had happened. The
                    // threshold has to be wider than the resting gap or the line reports the graphs standing still.
                    val mainAwayFromEnd = bgMax - bgScroll > 96f
                    followers.forEach { (name, state) ->
                        val own = state.value
                        val ownMax = state.maxValue
                        val pinned = mainAwayFromEnd && own.isFinite() && ownMax.isFinite() && ownMax > 24f && ownMax - own <= 1f
                        if (pinned != (followerPinned[name] ?: false)) {
                            followerPinned[name] = pinned
                            // 2026-12-20, per explicit request: the drawing width of both graphs. The x scales already agree in
                            // this log (same minX, xStep and spacing) and every graph is handed the same time range, so equal
                            // content with unequal maximum scrolls can only mean unequal drawing widths. These two numbers say
                            // which graph is the narrow one and by how much, which is the last thing the log does not report.
                            graphViewModel.graphSyncLog(
                                if (pinned) "stuck started" else "stuck ended",
                                "$name own=$own ownMax=$ownMax bgScroll=$bgScroll bgMax=$bgMax " +
                                    "ownWidth=${geometryOf(state)?.layerWidth?.toInt() ?: "?"} " +
                                    "mainWidth=${bgGeometry.value?.layerWidth?.toInt() ?: "?"}"
                            )
                        }
                    }
                }
                // The first layout often stores the start as 0, or at the axis end, which can be
                // the next hour. Once there is a real width, put the current time on the right edge.
                if (!placedOnNow && bgMax > 24f && (fitWholeWindow || range != null)) {
                    graphViewModel.graphSyncLog("place", "followNow=$followNow bgScroll=$bgScroll bgMax=$bgMax rangeFirst=${range?.first} now=$now")
                    lastMainMax = bgMax
                    // 2026-12-30, per explicit request: only a finger can really clear followNow, which is the rule the
                    // startup guard's own safety net already uses. A zoom settling after the first layout was read as a
                    // pinch and cleared it, and the else branch below then left the graph on Scroll.Absolute.End and set
                    // placedOnNow, so this placement never ran again and nothing moved the graph off the right-hand end
                    // for the rest of the run.
                    val followingNow = followNow || lastTouchMs[0] == 0L
                    if (!fitWholeWindow && followingNow && range != null) {
                        skipInteractionUntilMs[0] = dateUtil.now() + 1000L
                        bgScrollState.scroll(scrollSoNowIsAtEnd(range.first, now))
                        // The first value is often still 0, the oldest hour. Keep asking until
                        // the current time is actually on the right, then a later drag can move it.
                        if (bgScroll > 24f) placedOnNow = true
                    } else {
                        if (bgScroll < 1f) bgScrollState.scroll(Scroll.Absolute.End)
                        placedOnNow = true
                    }
                    lastMainScroll = bgScrollState.value
                    for (i in lastFollowerScroll.indices) lastFollowerScroll[i] = Float.NaN
                    for (i in lastFollowerZoom.indices) lastFollowerZoom[i] = Float.NaN
                    pendingScroll[0] = Float.NaN
                    return@collect
                }
                // A model rebuild can clamp the scroll to the oldest time. That is not a finger drag.
                val wasAtEnd = !lastMainScroll.isNaN() && !lastMainMax.isNaN() && abs(lastMainScroll - lastMainMax) < 48f
                val rebuiltToStart = bgMax > 24f && bgScroll < 1f && lastMainScroll > 24f &&
                    !lastMainMax.isNaN() && abs(bgMax - lastMainMax) > 24f
                val axisGrew = !lastMainMax.isNaN() && bgMax - lastMainMax > 24f
                lastMainMax = bgMax
                if (rebuiltToStart) {
                    graphViewModel.graphSyncLog("rebuiltToStart", "followNow=$followNow bgScroll=$bgScroll bgMax=$bgMax lastMainScroll=$lastMainScroll")
                    if (followNow && !fitWholeWindow && range != null) {
                        skipInteractionUntilMs[0] = dateUtil.now() + 1000L
                        bgScrollState.scroll(scrollSoNowIsAtEnd(range.first, now))
                    } else if (wasAtEnd) {
                        bgScrollState.scroll(Scroll.Absolute.End)
                    } else {
                        bgScrollState.scroll(Scroll.Absolute.pixels(lastMainScroll.coerceAtMost(bgMax)))
                    }
                    lastMainScroll = bgScrollState.value
                    for (i in lastFollowerScroll.indices) lastFollowerScroll[i] = Float.NaN
                    for (i in lastFollowerZoom.indices) lastFollowerZoom[i] = Float.NaN
                    pendingScroll[0] = Float.NaN
                    return@collect
                }
                // 2026-10-22, per explicit request: new data made the axis longer. A full sync or a new install loads the
                // data in pieces, oldest first, and the scroll is kept in pixels, so the window stayed on the end of the data
                // loaded at that moment (02:50 last night instead of now). The startup guard stops after 3 minutes, before a
                // full sync ends. While following the current time, put it on the right edge again.
                if (axisGrew && followNow && !fitWholeWindow && range != null) {
                    graphViewModel.graphSyncLog("axisGrew", "bgScroll=$bgScroll bgMax=$bgMax rangeFirst=${range.first} now=$now")
                    skipInteractionUntilMs[0] = dateUtil.now() + 1000L
                    bgScrollState.scroll(scrollSoNowIsAtEnd(range.first, now))
                    lastMainScroll = bgScrollState.value
                    for (i in lastFollowerScroll.indices) lastFollowerScroll[i] = Float.NaN
                    for (i in lastFollowerZoom.indices) lastFollowerZoom[i] = Float.NaN
                    pendingScroll[0] = Float.NaN
                    return@collect
                }
                if (lastMainScroll.isNaN()) lastMainScroll = bgScroll
                if (bgMax <= 1f) return@collect
                // A zoom change on any graph this tick (see ZOOM_SETTLE_MS): the lower graphs' scroll moves that follow it
                // are not finger drags.
                val tickMs = dateUtil.now()
                val anyZoomMoved = (zoomOk && !lastMainZoom.isNaN() && abs(bgZoom - lastMainZoom) > 0.001f) ||
                    states.indices.any { i ->
                        i < lastFollowerZoom.size && !lastFollowerZoom[i].isNaN() && states[i].second.isFinite() &&
                            abs(states[i].second - lastFollowerZoom[i]) > 0.001f
                    }
                if (anyZoomMoved) lastZoomChangeMs[0] = tickMs
                val zoomSettling = tickMs - lastZoomChangeMs[0] < ZOOM_SETTLE_MS
                // 2026-11-22, per explicit request: a pinch keeps the left edge in place, so zooming in pushed the current time off
                // the right edge and left the graphs on past hours (iPhone 22 Nov 09:05, 09:42). When the current time was on
                // screen before the pinch, or the pinch moves into future time, put now back on the right edge.
                // A pinch wholly in earlier data keeps its position.
                suspend fun keepNowAfterPinch(scrollBefore: Float, zoomBefore: Float): Boolean {
                    val geometry = bgGeometry.value ?: return false
                    if (range == null || fitWholeWindow || !scrollBefore.isFinite() || !zoomBefore.isFinite() || zoomBefore <= 0f) return false
                    val nowX = timestampToX(now, range.first)
                    if (!nowX.isFinite()) return false
                    val rightBefore = geometry.rightEdgeX(scrollBefore, zoomBefore)
                    val rightAfter = geometry.rightEdgeX(bgScrollState.value, bgZoomState.value)
                    if (!followNow && (rightBefore == null || rightBefore < nowX - 1.0) &&
                        (rightAfter == null || rightAfter <= nowX)
                    ) return false
                    graphViewModel.graphSyncLog("pinchKeepsNow", "anchoring the right edge at now ($nowX min)")
                    skipInteractionUntilMs[0] = dateUtil.now() + 1000L
                    bgScrollState.scroll(scrollSoNowIsAtEnd(range.first, now))
                    lastMainScroll = bgScrollState.value
                    followNow = true
                    return true
                }
                // The main graph moved. Its own effect already copies that place to the other graphs.
                // A lower graph that is still on the old place is not a finger, so it must not pull the main graph back.
                if (abs(bgScroll - lastMainScroll) > 1f) {
                    val scrollBefore = lastMainScroll
                    lastMainScroll = bgScroll
                    pendingScroll[0] = Float.NaN
                    appliedScroll[0] = bgScroll
                    if (zoomOk && (lastMainZoom.isNaN() || abs(bgZoom - lastMainZoom) > 0.001f)) {
                        graphViewModel.graphSyncLog(
                            "mainZoom",
                            "zoom $lastMainZoom -> $bgZoom scroll $scrollBefore -> $bgScroll max=$bgMax followNow=$followNow " +
                                // 2026-11-19: whether the time span really changed, and what changed under it
                                "touch=${recentTouch()} ${bgGeometry.value?.describe(bgZoom) ?: "layout unknown"}"
                        )
                        // 2026-10-21, per explicit request: a pinch on the main graph is the user's too. It kept "follow now" on, so the next
                        // reading moved the window back to the current time. A zoom made by code (the -/+ buttons) is not.
                        if (recentTouch() && dateUtil.now() > skipInteractionUntilMs[0] && !keepNowAfterPinch(scrollBefore, lastMainZoom)) {
                            followNow = false
                            graphViewModel.onGraphInteraction()
                        }
                        lastMainZoom = bgZoom
                        appliedZoom[0] = bgZoom
                    }
                    for (i in states.indices) {
                        if (i < lastFollowerScroll.size && states[i].first.isFinite()) lastFollowerScroll[i] = states[i].first
                        if (i < lastFollowerZoom.size && states[i].second.isFinite()) lastFollowerZoom[i] = states[i].second
                    }
                    return@collect
                }
                // A drag on a lower graph moves every other graph, including the main one.
                // scroll() on the chart under the finger waits until the finger lifts. That wait
                // used to stop the copy, so the other charts never moved during the drag.
                // A jump back to the start while the main graph is still showing hours is a rebuild.
                fun driverAt(index: Int): VicoScrollState {
                    if (index <= 0) return iobScrollState
                    // The scan above lists only the graphs that are drawn, so step through that same list. Counting
                    // every graph here picked the wrong one whenever a graph was hidden (2026-12-20).
                    val drawn = drawnSecondaries
                    val secondaryIndex = index - 1
                    return if (secondaryIndex < drawn.size) secScrollStates[drawn[secondaryIndex]] else g5ScrollState
                }
                suspend fun shareScroll(place: Float, driver: VicoScrollState?, graphIndex: Int = -1) {
                    if (!recentTouch() || (followNow && dateUtil.now() <= skipInteractionUntilMs[0])) {
                        // No finger on the graphs: a lower graph moved by itself (startup position, rebuild). It must not
                        // pull the main graph away from the current time. Put the lower graphs back on the main graph's place.
                        // 2026-12-19, per explicit request: which graph reported the place, and what the copy below tries to
                        // put on it. The iPhone log showed this line every 2 seconds with an unchanged place (19 Dec 11:30 local,
                        // 35 s and then 70 s), so the copy was not holding, but the line said neither which graph it was nor what
                        // value it was given. graphIndex is the place in the list this tick reads: 0 is the IOB graph, 1 upwards
                        // are the secondary graphs in order, and the last one is graph 5 while it is shown. -1 means the caller
                        // had no index, so the place came from an earlier share and not from one graph.
                        val stuck = if (graphIndex >= 0) driverAt(graphIndex) else null
                        val asked = stuck?.let { scrollForGraph(bgScroll, it) }
                        // 2026-12-19, per explicit request: this graph's own x range beside the main graph's. The id added
                        // earlier stayed the same over six ticks, so the state is not built again and the place it starts on
                        // is not the cause. The copy lands and the value is back on the graph's own maximum to the pixel five
                        // seconds later, and landing on exactly the maximum is what Vico's own clamp does: it holds the scroll
                        // inside zero to the maximum, so anything worked out past the end becomes the end. The one place left
                        // in Vico that works the scroll out again runs only when this chart's own first x or its step moves.
                        // So: if ownMinX walks while mainMinX stays put, that is it, and a place in pixels must not be copied
                        // to a graph whose x range differs. If both stay put, Vico is not the one writing it and the search
                        // has to start again.
                        val stuckGeometry = stuck?.let { geometryOf(it) }
                        graphViewModel.graphSyncLog(
                            "shareScroll ignored",
                            "graph $graphIndex place=$place bgScroll=$bgScroll bgMax=$bgMax " +
                                "own=${stuck?.value} ownMax=${stuck?.maxValue} copying=$asked " +
                                "ownMinX=${stuckGeometry?.minX} ownStep=${stuckGeometry?.xStep} " +
                                "ownSpacing=${stuckGeometry?.baseSpacing} " +
                                "ownWidth=${stuckGeometry?.layerWidth?.toInt() ?: "?"} " +
                                "mainWidth=${bgGeometry.value?.layerWidth?.toInt() ?: "?"} " +
                                "mainMinX=${bgGeometry.value?.minX} mainStep=${bgGeometry.value?.xStep}"
                        )
                        beltScrollState.copyPixelsIfDifferent(scrollForGraph(bgScroll, beltScrollState), null)
                        iobScrollState.copyPixelsIfDifferent(scrollForGraph(bgScroll, iobScrollState), null)
                        if (showGraph5Now.value) g5ScrollState.copyPixelsIfDifferent(scrollForGraph(bgScroll, g5ScrollState), null)
                        for (i in drawnSecondaries) secScrollStates[i].copyPixelsIfDifferent(scrollForGraph(bgScroll, secScrollStates[i]), null)
                        // 2026-12-19, per explicit request: what the graph reads back straight after the copy. The line above
                        // showed graph 1 on its own maximum on every tick, 72 px away from the value it had just been given, so
                        // either the copy lands and something puts it back before the next tick, or the copy never takes at all.
                        // Those two need opposite repairs. now == asked says the copy landed and was undone; now == max says it
                        // did not take. Read it with the "ignored" line of the same tick.
                        if (stuck != null) {
                            // 2026-12-19, per explicit request: which scroll state object this is. The settled line showed the
                            // copy landing to the decimal and the graph back on its own maximum five seconds later, and Vico
                            // cannot be the one putting it back: its auto scroll is off by default, it applies the initial
                            // scroll once, and its only other move needs the first time or the step to change, which the log
                            // shows constant. Nothing here scrolls a lower graph to its end after it is made, so the open
                            // question is whether the state object itself is new. A new object starts on Scroll.Absolute.End,
                            // which is exactly where the graph keeps turning up. An id that changes from tick to tick says the
                            // state is being built again; an id that stays says something else writes the value.
                            graphViewModel.graphSyncLog(
                                "shareScroll settled",
                                "graph $graphIndex asked=$asked now=${stuck.value} max=${stuck.maxValue} id=${stuck.hashCode()}"
                            )
                            // 2026-12-19, per explicit request: the same value read again a moment later, and how many times
                            // the graph was drawn in between. The copy lands to the decimal and the graph is back on its own
                            // maximum five seconds later, and nothing in Vico can be writing it: its auto scroll is off, it
                            // applies the initial scroll once, the state object is never built again (the id holds), its one
                            // other move needs the first x or the step to change and the log shows both unchanged, and its
                            // clamp can only pull a value down. So this splits the question in two. Still the asked value
                            // after the wait means the copy holds and something resets it later in the five seconds. Back on
                            // the maximum already means the reset comes with the next frame, and the draw count says whether
                            // the graph was drawn in between. Read in its own job so the sync does not wait for it.
                            val holder = holderOf(stuck)
                            val drawsBefore = holder?.draws
                            graphLogScope.launch {
                                delay(300)
                                graphViewModel.graphSyncLog(
                                    "shareScroll later",
                                    "graph $graphIndex asked=$asked after300ms=${stuck.value} max=${stuck.maxValue} " +
                                        "drawsBefore=$drawsBefore drawsNow=${holder?.draws}"
                                )
                            }
                        }
                        return
                    }
                    graphViewModel.graphSyncLog("shareScroll", "place=$place bgScroll=$bgScroll bgMax=$bgMax placedOnNow=$placedOnNow followNowWas=$followNow")
                    pendingScroll[0] = place
                    appliedScroll[0] = place
                    drivingScroll[0] = driver
                    recentSharedPlaces.addLast(dateUtil.now() to place)
                    if (recentSharedPlaces.size > 12) recentSharedPlaces.removeFirst()
                    lastShareMs[0] = dateUtil.now()
                    followNow = false
                    graphViewModel.onGraphInteraction()
                    skipInteractionUntilMs[0] = dateUtil.now() + 1000L
                    bgScrollState.copyPixelsIfDifferent(place, driver)
                    // Our copy moved the main graph. Record it now so the next tick does not
                    // treat that move as a finger on the main graph and drop the rest of the drag.
                    lastMainScroll = bgScrollState.value
                    beltScrollState.copyPixelsIfDifferent(scrollForGraph(place, beltScrollState), driver)
                    iobScrollState.copyPixelsIfDifferent(scrollForGraph(place, iobScrollState), driver)
                    if (showGraph5Now.value) g5ScrollState.copyPixelsIfDifferent(scrollForGraph(place, g5ScrollState), driver)
                    for (i in drawnSecondaries) secScrollStates[i].copyPixelsIfDifferent(scrollForGraph(place, secScrollStates[i]), driver)
                }
                if (!pendingScroll[0].isNaN()) {
                    var newer: Float? = null
                    var newerIndex = -1
                    for (i in states.indices) {
                        if (zoomSettling) break
                        if (i >= lastFollowerScroll.size) break
                        val scroll = states[i].first
                        val prev = lastFollowerScroll[i]
                        if (!scroll.isFinite() || scroll < 1f || prev.isNaN()) continue
                        val moved = abs(scroll - prev) > 1f
                        val toward = abs(scroll - pendingScroll[0]) < abs(prev - pendingScroll[0])
                        if (moved && !toward && isSharedEcho(scroll)) {
                            graphViewModel.graphSyncLog("shareScroll echo ignored", "graph $i at $scroll, a place sent earlier")
                            continue
                        }
                        if (moved && !toward) {
                            newer = scroll
                            newerIndex = i
                            break
                        }
                    }
                    if (newer != null) {
                        shareScroll(newer, driverAt(newerIndex), newerIndex)
                    } else {
                        val place = pendingScroll[0]
                        shareScroll(place, drivingScroll[0])
                        pendingScroll[0] = Float.NaN
                    }
                } else {
                    var finger: Float? = null
                    var fingerIndex = -1
                    for (i in states.indices) {
                        if (zoomSettling) break
                        if (i >= lastFollowerScroll.size) break
                        val scroll = states[i].first
                        if (!scroll.isFinite()) continue
                        val prev = lastFollowerScroll[i]
                        val rebuild = scroll < 1f && bgScroll > 24f
                        val moved = !prev.isNaN() && abs(scroll - prev) > 1f
                        val towardApplied = !appliedScroll[0].isNaN() &&
                            abs(scroll - appliedScroll[0]) < abs(prev - appliedScroll[0])
                        if (moved && !rebuild && !towardApplied && isSharedEcho(scroll)) {
                            graphViewModel.graphSyncLog("shareScroll echo ignored", "graph $i at $scroll, a place sent earlier")
                            continue
                        }
                        if (moved && !rebuild && !towardApplied) {
                            finger = scroll
                            fingerIndex = i
                            break
                        }
                    }
                    if (finger != null && finger.isFinite()) {
                        shareScroll(finger, driverAt(fingerIndex), fingerIndex)
                    }
                }
                // A graph can be left behind. Its layout was not known when the others were moved, so the copy was
                // skipped (see scrollForGraph), and nothing put it right afterwards: it stayed where it was, usually
                // on its own last pixel, while the main graph showed another time. Seen on the iPhone on 19 Dec at
                // 23:13: graph 4 sat on its own maximum with the main graph some hours back, and no touch moved it.
                // Once the finger is off the graphs, line every graph up with the main one again. This cannot fight a
                // drag, because it waits for the touch window to pass, and it does nothing when a graph is already
                // where it belongs.
                if (!recentTouch() && dateUtil.now() > skipInteractionUntilMs[0] && !zoomSettling) {
                    suspend fun realign(state: VicoScrollState, name: String) {
                        // The main graph is read here and not taken from the top of this tick: the scan and the copies
                        // above suspend, and the main graph can move a long way in between. A stale place was written to
                        // a graph, and the next tick then read that graph as having moved itself and copied over it
                        // (iPhone 19 Dec 22:25:18: the IOB graph was put at 2075 while the main graph was at 10174).
                        val mainNow = bgScrollState.value
                        if (!mainNow.isFinite()) return
                        val want = scrollForGraph(mainNow, state) ?: return
                        val own = state.value
                        if (!own.isFinite() || !want.isFinite() || abs(own - want) <= 1f) return
                        graphViewModel.graphSyncLog(
                            "realign",
                            "$name was left at $own, its own max is ${state.maxValue}, the main graph is at $mainNow of ${bgScrollState.maxValue} - putting it at $want"
                        )
                        state.copyPixelsIfDifferent(want, null)
                    }
                    realign(beltScrollState, "belt")
                    realign(iobScrollState, "graph 0 (iob)")
                    if (showGraph5Now.value) realign(g5ScrollState, "graph 5")
                    for (i in drawnSecondaries) realign(secScrollStates[i], secondaryNames[i])
                }
                // A pinch on any graph sets the same width on every graph, including the main one.
                // A small change counts. The old check waited for a big jump, so a normal pinch was
                // written back and the other graphs never changed width.
                if (zoomOk) {
                    val mainZoomMoved = !lastMainZoom.isNaN() && abs(bgZoom - lastMainZoom) > 0.001f
                    if (mainZoomMoved) {
                        // 2026-10-20: a pinch on the main graph, with where it was before and after
                        graphViewModel.graphSyncLog(
                            "mainZoom",
                            "zoom $lastMainZoom -> $bgZoom scroll $lastMainScroll -> $bgScroll max=$bgMax followNow=$followNow " +
                                "touch=${recentTouch()} ${bgGeometry.value?.describe(bgZoom) ?: "layout unknown"}"
                        )
                        if (recentTouch() && dateUtil.now() > skipInteractionUntilMs[0] && !keepNowAfterPinch(lastMainScroll, lastMainZoom)) {
                            followNow = false
                            graphViewModel.onGraphInteraction()
                        }
                        lastMainZoom = bgZoom
                        appliedZoom[0] = bgZoom
                    } else {
                        var zoomFinger: Float? = null
                        var zoomFingerIndex = -1
                        for (i in states.indices) {
                            if (i >= lastFollowerZoom.size) break
                            val zoom = states[i].second
                            val prev = lastFollowerZoom[i]
                            if (!zoom.isFinite() || zoom <= 0f || prev.isNaN()) continue
                            val moved = abs(zoom - prev) > 0.001f
                            val towardApplied = !appliedZoom[0].isNaN() &&
                                abs(zoom - appliedZoom[0]) < abs(prev - appliedZoom[0])
                            if (moved && !towardApplied) {
                                zoomFinger = zoom
                                zoomFingerIndex = i
                                break
                            }
                        }
                        // 2026-10-08: only a pinch with a finger on the graphs counts. 8 Oct 17:09:02 the lower graphs' zoom
                        // settling after the first layout was taken for a pinch, cleared followNow and disabled the startup
                        // guard, leaving the graphs on old hours for 3 minutes.
                        if (zoomFinger != null && zoomFinger.isFinite() && zoomFinger > 0f && recentTouch()) {
                            followNow = false
                            graphViewModel.onGraphInteraction()
                            skipInteractionUntilMs[0] = dateUtil.now() + 1000L
                            bgZoomState.copyFactorIfDifferent(zoomFinger)
                            if (beltZoomState.value.isFinite()) beltZoomState.copyFactorIfDifferent(zoomForGraph(zoomFinger, beltZoomState))
                            if (iobZoomState.value.isFinite()) iobZoomState.copyFactorIfDifferent(zoomForGraph(zoomFinger, iobZoomState))
                            if (showGraph5Now.value && g5ZoomState.value.isFinite()) g5ZoomState.copyFactorIfDifferent(zoomForGraph(zoomFinger, g5ZoomState))
                            val zoomCount = activeCount
                            for (i in 0 until zoomCount) {
                                if (secZoomStates[i].value.isFinite()) secZoomStates[i].copyFactorIfDifferent(zoomForGraph(zoomFinger, secZoomStates[i]))
                            }
                            lastMainZoom = zoomFinger
                            appliedZoom[0] = zoomFinger
                            // 2026-10-20: the place too, not only the width. A pinch zooms around the fingers, so each
                            // graph ended the same width but on a different time, until a drag lined them up again.
                            val pinchedPlace = states.getOrNull(zoomFingerIndex)?.first
                            graphViewModel.graphSyncLog("pinch", "graph=$zoomFingerIndex zoom=$zoomFinger place=$pinchedPlace bgScroll=$bgScroll")
                            if (pinchedPlace != null && pinchedPlace.isFinite()) shareScroll(pinchedPlace, driverAt(zoomFingerIndex), zoomFingerIndex)
                        } else if (lastMainZoom.isNaN()) {
                            lastMainZoom = bgZoom
                            appliedZoom[0] = bgZoom
                        } else {
                            val sharedZoom = appliedZoom[0]
                            if (!sharedZoom.isNaN() && sharedZoom > 0f) {
                                var needsCopy = false
                                for (i in states.indices) {
                                    val zoom = states[i].second
                                    if (!zoom.isFinite() || abs(zoom - sharedZoom) <= 0.001f) continue
                                    val prev = if (i < lastFollowerZoom.size) lastFollowerZoom[i] else Float.NaN
                                    val movingAway = !prev.isNaN() && abs(zoom - sharedZoom) > abs(prev - sharedZoom)
                                    if (!movingAway) needsCopy = true
                                }
                                if (needsCopy || (bgZoom.isFinite() && abs(bgZoom - sharedZoom) > 0.001f)) {
                                    if (abs(bgZoom - sharedZoom) > 0.001f) bgZoomState.copyFactorIfDifferent(sharedZoom)
                                    if (beltZoomState.value.isFinite()) beltZoomState.copyFactorIfDifferent(zoomForGraph(sharedZoom, beltZoomState))
                                    if (iobZoomState.value.isFinite()) iobZoomState.copyFactorIfDifferent(zoomForGraph(sharedZoom, iobZoomState))
                                    if (showGraph5Now.value && g5ZoomState.value.isFinite()) g5ZoomState.copyFactorIfDifferent(zoomForGraph(sharedZoom, g5ZoomState))
                                    val zoomCount = activeCount
                                    for (i in 0 until zoomCount) {
                                        if (secZoomStates[i].value.isFinite()) secZoomStates[i].copyFactorIfDifferent(zoomForGraph(sharedZoom, secZoomStates[i]))
                                    }
                                }
                            }
                        }
                    }
                }
                for (i in states.indices) {
                    if (i < lastFollowerScroll.size && states[i].first.isFinite()) lastFollowerScroll[i] = states[i].first
                    if (i < lastFollowerZoom.size && states[i].second.isFinite()) lastFollowerZoom[i] = states[i].second
                }
                if (zoomOk && lastMainZoom.isNaN()) lastMainZoom = bgZoom
            }
    }


    // Wheel zoom keeps the time already at the right edge, including a historical time.
    val zoomScope = rememberCoroutineScope()
    val wheelZoomMutex = remember(bgZoomState) { Mutex() }
    val zoomStep: (Int) -> Unit = { direction ->
        graphViewModel.onGraphInteraction()
        zoomScope.launch {
            wheelZoomMutex.withLock {
                val current = bgZoomState.value
                if (current.isFinite() && current > 0f) {
                    val factor = if (direction > 0) current * ZOOM_STEP else current / ZOOM_STEP
                    // 2026-10-18: a zoom that starts with "now" at the right edge ends there too. On Windows the window
                    // used to move left after a zoom step, so the current time went off the right edge.
                    val atNow = bgScrollState.value >= bgScrollState.maxValue - 2f
                    skipInteractionUntilMs[0] = dateUtil.now() + 1000L
                    // 2026-10-21: around the middle of the window, so the time in the centre stays; at "now" the right edge stays
                    bgZoomState.animateZoom(Zoom.fixed(factor), animationSpec = tween(0), bias = if (atNow) 1f else 0.5f)
                    if (atNow) bgScrollState.scroll(Scroll.Absolute.End)
                }
            }
        }
    }
    // Our own pinch (2026-11-20, per explicit request), see graphPinchZoom: the ratio of the finger distance zooms the main
    // graph (the others follow it), around the point between the fingers; with "now" at the right edge it stays there, as
    // with the − + buttons. In order through the same lock as the buttons and the wheel.
    val pinchZoom: (Float, Float) -> Unit = { ratio, bias ->
        graphViewModel.onGraphInteraction()
        zoomScope.launch {
            wheelZoomMutex.withLock {
                val current = bgZoomState.value
                if (current.isFinite() && current > 0f && ratio.isFinite() && ratio > 0f) {
                    val rangeStart = derivedTimeRange?.first?.takeUnless { fitWholeWindow }
                    val geometry = bgGeometry.value
                    val now = nowTimestamp
                    val nowX = rangeStart?.let { timestampToX(now, it) }
                    val rightBefore = geometry?.rightEdgeX(bgScrollState.value, current)
                    val atNow = nowX != null && nowX.isFinite() &&
                        (followNow || (rightBefore != null && rightBefore >= nowX - 1.0))
                    val atHistoryEnd = fitWholeWindow && bgScrollState.value >= bgScrollState.maxValue - 2f
                    bgZoomState.animateZoom(Zoom.fixed(current * ratio), animationSpec = tween(0), bias = if (atNow || atHistoryEnd) 1f else bias)
                    if (atHistoryEnd) bgScrollState.scroll(Scroll.Absolute.End)
                    val rightAfter = geometry?.rightEdgeX(bgScrollState.value, bgZoomState.value)
                    if (rangeStart != null && nowX != null && nowX.isFinite() &&
                        (atNow || (rightAfter != null && rightAfter > nowX))
                    ) {
                        skipInteractionUntilMs[0] = dateUtil.now() + 1000L
                        followNow = true
                        bgScrollState.scroll(scrollSoNowIsAtEnd(rangeStart, now))
                    }
                }
            }
        }
    }
    // The pinch handler is set up once and must not restart mid-pinch on a recomposition, so it calls the newest action
    val latestPinchZoom by rememberUpdatedState(pinchZoom)
    val panStep: (Float) -> Unit = { px ->
        followNow = false
        zoomScope.launch {
            val target = (bgScrollState.value + px).coerceIn(0f, bgScrollState.maxValue)
            bgScrollState.scroll(Scroll.Absolute.pixels(target))
        }
    }

    // 2026-10-18, per explicit request: on phones and tablets too (was desktop only), next to pinch zoom.
    val showZoomButtons = !LocalInspectionMode.current
    // Scale only the displayed height; keep the saved portrait heights for the graph editor.
    val graphHeightScale = if (isLandscape()) 2f / 3f else 1f
    // 2026-11-24, per explicit request: Windows (master and client, Detailed and Simple, portrait and landscape) draws every
    // graph at 80% except the last one (the BG copy); iOS in Detailed only draws the main graph and the IOB graph at 80%.
    val platformNow = LocalConfig.current.platform
    val desktopGraphScale = if (platformNow == AppPlatform.Desktop) 0.8f else 1f
    val iosDetailedMainScale = if (platformNow == AppPlatform.Ios && !simpleGraphs) 0.8f else 1f
    val zoomEndPadding = 32.dp + if (isLandscape()) AapsTheme.spacing.extraLarge else 0.dp
    // Set by the BG graph, read by every graph
    val inspect = remember { GraphInspectState() }
    // For the log only (2026-10-29): this section's number and where its BG graph is on screen. Not state, so a move does not recompose.
    val sectionId = remember { nextGraphSectionId++ }
    val bgGraphPlace = remember { arrayOf("not placed") }

    GraphColumn(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
            .then(if (isLandscape()) Modifier.blockSystemEdgeGesture() else Modifier)
            // Diagnostics (2026-11-19, per explicit request): one log line per two-finger gesture, whether or not it zoomed.
            // Watches only (nothing consumed), so Vico's own pinch and drag are unchanged. Final pass (was Initial), so it
            // sees whether the graphs below took the moves: AAPSClient2 12:56:20, a pinch 2 s after a zoom changed nothing
            // with the graphs ready. The finger spread at start and end says whether the fingers moved apart enough.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var startMs = 0L
                    var fingers = 0
                    var readyAtStart = true
                    var heldDuring = false
                    var holdAtStart = false
                    var bgZoomBefore = Float.NaN
                    var iobZoomBefore = Float.NaN
                    var bgScrollBefore = Float.NaN
                    var spreadStart = Float.NaN
                    var spreadEnd = Float.NaN
                    var twoFingerMoves = 0
                    var consumedMoves = 0
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        val pressed = event.changes.filter { it.pressed }
                        val down = pressed.size
                        val spread = if (down >= 2) (pressed[0].position - pressed[1].position).getDistance() else Float.NaN
                        if (startMs == 0L && down >= 2) {
                            startMs = dateUtil.now()
                            fingers = down
                            readyAtStart = latestGraphsReady.value
                            heldDuring = !readyAtStart
                            holdAtStart = inspect.fingerDown
                            bgZoomBefore = latestBgZoomState.value.value
                            iobZoomBefore = latestIobZoomState.value.value
                            bgScrollBefore = latestBgScrollState.value.value
                            spreadStart = spread
                            spreadEnd = spread
                            twoFingerMoves = 0
                            consumedMoves = 0
                        } else if (startMs != 0L) {
                            fingers = maxOf(fingers, down)
                            if (!latestGraphsReady.value) heldDuring = true
                            if (down >= 2) {
                                spreadEnd = spread
                                if (pressed.any { it.positionChanged() }) {
                                    twoFingerMoves++
                                    if (pressed.any { it.isConsumed }) consumedMoves++
                                }
                            }
                            if (down == 0) {
                                val bgZoomAfter = latestBgZoomState.value.value
                                val iobZoomAfter = latestIobZoomState.value.value
                                val zoomed = abs(bgZoomAfter - bgZoomBefore) > 0.0005f || abs(iobZoomAfter - iobZoomBefore) > 0.0005f
                                graphViewModel.graphGestureLog(
                                    "two-finger ${dateUtil.now() - startMs} ms, $fingers fingers, " +
                                        "${if (zoomed) "zoomed" else "NO ZOOM"}: main $bgZoomBefore -> $bgZoomAfter, " +
                                        "IOB $iobZoomBefore -> $iobZoomAfter, main scroll $bgScrollBefore -> ${latestBgScrollState.value.value}, " +
                                        "graphs ${if (readyAtStart) "ready" else "redrawing"} at start" +
                                        (if (heldDuring) ", held (redrawing) during it" else "") +
                                        ", spread ${spreadStart.roundToInt()} -> ${spreadEnd.roundToInt()} px" +
                                        ", moves $twoFingerMoves (taken by the graphs $consumedMoves)" +
                                        if (holdAtStart) ", hold active at start" else ""
                                )
                                startMs = 0L
                            }
                        }
                    }
                }
            }
            .graphPinchZoom { ratio, bias -> latestPinchZoom(ratio, bias) }
            .graphZoomControls(zoomStep, panStep, isHolding = { inspect.fingerDown })
            .onScrollOrZoomGesture(
                onVerticalScroll = {
                    // Cancel any recent horizontal drag/fling permission as soon as a page scroll starts.
                    pageScrolling[0] = true
                },
                // The finger has left the screen, so the page scroll is over. Without this the flag stayed set until the
                // next horizontal drag or pinch, and recentTouch() returned false the whole time, so a graph the user then
                // dragged was pushed straight back (2026-12-19, seen in the iPhone log at 14:27 local: the steps graph
                // reported 4646 with a finger on it and was put back to 18873).
                onGestureEnd = { pageScrolling[0] = false },
                // 2026-12-20, per explicit request: say which way a drag was judged and on what movement. A drag judged
                // vertical is a page scroll for the whole of its life, so anything a graph then moves is put straight back and
                // the drag does nothing. Read with the press line of the same second, which names the graph under the finger.
                onDragJudged = { vertical, dx, dy ->
                    graphViewModel.graphSyncLog(
                        "drag judged",
                        "${if (vertical) "page scroll, locked for the rest of this drag" else "graph drag"} " +
                            "at dx=${dx.roundToInt()} dy=${dy.roundToInt()}"
                    )
                },
                onVerticalDragEnded = { dx, dy ->
                    graphViewModel.graphSyncLog(
                        "drag judged",
                        "the page scroll ended having moved dx=${dx.roundToInt()} dy=${dy.roundToInt()}"
                    )
                }
            ) {
                pageScrolling[0] = false
                lastTouchMs[0] = dateUtil.now()
            }
            // Upstream (2026-10-27 port): a touch anywhere on the graphs closes the inspect pill
            .closesInspectPillOnTouch(inspect)
            // Draw the pending models off screen while keeping the last ready frame visible.
            .holdGraphFrame(graphsReady)
    ) {
        // BG Graph - primary interactive graph
        var editingBgOverlays by remember { mutableStateOf(false) }

        // The graph is drawn, so a screen reader gets nothing from it at all - a chart contributes
        // no semantics node of its own. Describe it instead: the recent readings newest first,
        // because the current value is what matters most and a listener may stop there, plus what
        // is on board. The description goes on the graph itself rather than the Box, so the edit
        // button beside it stays a separate control.
        val bgReadings by graphViewModel.bgReadingsFlow.collectAsStateWithLifecycle()
        val profileUtil = LocalProfileUtil.current
        val decimalFormatter = LocalDecimalFormatter.current
        val recentValues = remember(bgReadings, profileUtil.units) {
            // BgDataPoint.value is ALREADY in the user's units, so it must not be converted again -
            // only formatted. The unit decides the decimals; the "detect" helpers guess that from
            // the magnitude and would read a very high mmol/l reading as mg/dl.
            newestReadings(bgReadings, RECENT_VALUES_SPOKEN)
                .joinToString(", ") {
                    if (profileUtil.units == GlucoseUnit.MGDL) decimalFormatter.to0Decimal(it.value)
                    else decimalFormatter.to1Decimal(it.value)
                }
        }
        val graphDescription = when {
            recentValues.isEmpty()                 -> null
            iobText != null && cobText != null     -> stringResource(
                UiStrings.a11y_bg_graph_summary,
                recentValues,
                stringResource(InterfacesStrings.confirmation_line, stringResource(CoreUiStrings.iob), iobText),
                stringResource(InterfacesStrings.confirmation_line, stringResource(CoreUiStrings.cob), cobText)
            )

            else                                   -> stringResource(UiStrings.a11y_bg_graph_summary_values_only, recentValues)
        }

        // The predicted curves are drawn and nothing else on the screen states them, so they were
        // out of reach entirely. Each curve gets one sentence naming where it is heading, which is
        // what a listener can actually hold in their head - reading a whole series of points back
        // would be unusable. Reported as the biggest excursion from the current glucose rather than
        // the final point, because a curve that dips to 3.2 before settling at 6.0 matters for the
        // dip, and that is the reading of "heading up to" or "down to" a user means.
        val predictions by graphViewModel.predictionsFlow.collectAsStateWithLifecycle()
        val currentValue = remember(bgReadings) { newestReadings(bgReadings, 1).firstOrNull()?.value }
        val unitLabel = if (profileUtil.units == GlucoseUnit.MMOL) stringResource(CoreUiStrings.mmol) else stringResource(CoreUiStrings.mgdl)
        // Nothing is said about curves the user has switched off the graph.
        val predictionsVisible = SeriesType.PREDICTIONS in graphConfig.bgOverlays
        val predictionExtremes = remember(predictions, currentValue, predictionsVisible) {
            if (!predictionsVisible || currentValue == null) emptyList()
            else PREDICTION_SPOKEN_ORDER.mapNotNull { (type, name) ->
                predictionExtreme(predictions.filter { it.type == type }.map { it.value }, currentValue)
                    ?.let { (value, direction) -> Triple(name, value, direction) }
            }
        }
        // map, not joinToString: the latter is not inline, so a @Composable call cannot sit in its
        // lambda. The finished sentences are joined afterwards, as the graph summary joins its values.
        val predictionSentences = predictionExtremes.map { (name, value, direction) ->
            // BgDataPoint.value is ALREADY in the user's units, as above: format, never convert.
            val shown = stringResource(
                CoreUiStrings.value_with_unit,
                if (profileUtil.units == GlucoseUnit.MGDL) decimalFormatter.to0Decimal(value) else decimalFormatter.to1Decimal(value),
                unitLabel
            )
            when (direction) {
                PredictionDirection.UP   -> stringResource(UiStrings.a11y_prediction_rises, stringResource(name), shown)
                PredictionDirection.DOWN -> stringResource(UiStrings.a11y_prediction_falls, stringResource(name), shown)
                PredictionDirection.FLAT -> stringResource(UiStrings.a11y_prediction_flat, stringResource(name), shown)
            }
        }
        val predictionDescription =
            if (predictionSentences.isEmpty()) null
            else stringResource(UiStrings.a11y_predictions, predictionSentences.joinToString(" "))

        // Upstream's touch-to-inspect (2026-10-16 merge), without its 16 dp shift up: that shift sat the graph under the
        // treatment belt strip, which this fork removed on 2026-09-26.
        GraphPanel(
            modifier = Modifier
                .onGloballyPositioned { coordinates ->
                    val b = coordinates.boundsInWindow()
                    bgGraphPlace[0] = "at ${b.left.roundToInt()},${b.top.roundToInt()} size ${coordinates.size.width}x${coordinates.size.height}" +
                        if (coordinates.isAttached) "" else " (detached)"
                }
                .graphInspectTouch(inspect, "main")
        ) {
            if (upstreamMode) UpstreamBgGraphCompose(
                viewModel = graphViewModel,
                bgOverlays = graphConfig.bgOverlays,
                scrollState = bgScrollState,
                zoomState = bgZoomState,
                // 2026-11-28, per explicit request: its own layout for the sync (was the Simple graph's old one)
                geometryHolder = bgGeometry,
                derivedTimeRange = derivedTimeRange,
                nowTimestamp = nowTimestamp,
                visibleTimeRange = bgVisibleTimeRange,
                inspect = inspect,
                modifier = Modifier
                    .fillMaxWidth()
                    // 2026-11-27, per explicit request: the Simple height in U mode too
                    .height((upstreamHeight(GraphHeightTarget.Main) ?: simpleHeight(GraphHeightTarget.Main)).dp * graphHeightScale * desktopGraphScale)
                    .onScrollOrZoomGesture {
                        graphViewModel.onGraphInteraction()
                        followNow = false
                        drivingScroll[0] = null
                    }
            ) else BgGraphCompose(
                viewModel = graphViewModel,
                basalSnapshot = basalSnapshot,
                onRenderReady = { renderedGraphs = renderedGraphs + (-1 to it) },
                masterZone = masterZone,
                automaticCleanGraph = automaticCleanGraph || simpleGraphs,
                cleanGraphHidesTextLines = cleanGraphHidesTextLines,
                bgOverlays = if (simpleGraphs) simpleBgOverlays(graphConfig.bgOverlays) else graphConfig.bgOverlays,
                superClean = simpleGraphs,
                onEditNav24h = if (showNav24h && !fitWholeWindow) ({ editingNav24h = true }) else null,
                scrollState = bgScrollState,
                zoomState = bgZoomState,
                geometryHolder = bgGeometry,
                derivedTimeRange = derivedTimeRange,
                nowTimestamp = nowTimestamp,
                scaleLookbackHours = scaleLookbackHours,
                visibleTimeRange = bgVisibleTimeRange,
                inspect = inspect,
                modifier = Modifier
                    .fillMaxWidth()
                    .height((if (simpleGraphs) simpleHeight(GraphHeightTarget.Main) else detailedHeight(GraphHeightTarget.Main, graphConfig.bgHeight)).dp * graphHeightScale * desktopGraphScale * iosDetailedMainScale)
                    .onScrollOrZoomGesture {
                        graphViewModel.onGraphInteraction()
                        followNow = false
                        drivingScroll[0] = null
                    }
                    .then(
                        // Merging, not a bare semantics block: a described node is reached by linear
                        // screen-reader navigation only when it is a leaf or a merging parent. This one
                        // has a child (the chart's own node, which carries no text), so unmerged it was
                        // skipped in both directions and could be reached only as the first step from
                        // the glucose circle or at the wrap point after the last tab - measured with
                        // TalkBack on a phone. Merging absorbs that empty child, so the words do not
                        // change and no action comes with it; the edit button is a clickable sibling and
                        // stays its own stop.
                        if (graphDescription != null) Modifier.semantics(mergeDescendants = true) { contentDescription = graphDescription }
                        else Modifier
                    )
            )
            val mainAutoIsf by graphViewModel.autoIsfGraphFlow.collectAsStateWithLifecycle()
            // 2026-11-24, per explicit request: on a master and a client, Detailed and Simple. A current loop row shows "HP2=6.2";
            // a late one (a client waiting on a slow master upload) still shows, with its age, up to 2 h: "HP2=6.2 (23m)".
            // 2026-12-20, per explicit request: named HP2, not HP, because this is the hypo prediction built with the UKF 5
            // minute change. The HP1 overlay on the graph is the other one, built with the raw change, and it is the value the
            // FPU and HP1-override gates read. Both were on screen as "HP" and could not be told apart.
            val hpText = mainAutoIsf.hypoPrediction?.let { hp ->
                val ageMin = mainAutoIsf.hypoPredictionAt?.let { ((nowTimestamp - it) / 60_000L).coerceAtLeast(0L) }
                when {
                    mainAutoIsf.statusIsf != null      -> "HP2=${oneDecimalText(hp)}"
                    ageMin != null && ageMin <= 120L   -> "HP2=${oneDecimalText(hp)} (${ageMin}m)"
                    else                               -> null
                }
            }
            val batteryText = if (fitWholeWindow) null else graphViewModel.uploaderBatteryLabel(nowTimestamp)
            val shownSpanText = shownGraphSpanText(bgVisibleTimeRange)
            if (shownSpanText != null || hpText != null || batteryText != null || showZoomButtons || !isSimpleMode) {
                Row(
                    // 2026-12-06, per explicit request: in the split layout the layout switch button sits over this corner
                    // and hid the pencil, so the row moves left of it there
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 4.dp + if (splitLayout) SPLIT_SWITCH_BUTTON_WIDTH else 0.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    shownSpanText?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    }
                    hpText?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(end = 4.dp))
                    }
                    batteryText?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(end = 4.dp))
                    }
                    if (showZoomButtons) GraphZoomButtons(zoomStep)
                    if (!isSimpleMode) GraphEditButton(
                        onClick = { editingBgOverlays = true },
                        graphName = stringResource(CoreUiStrings.glucose)
                    )
                }
            }
            // Own composable, so a finger move does not recompose this section. On the main screen it is drawn over the
            // top bar (TopBarPillHost, 2026-10-27, per explicit request); elsewhere, as before, over the top of BG.
            val pillHost = LocalTopBarPillHost.current
            if (pillHost == null) {
                GraphInspectOverlay(
                    inspect = inspect,
                    graphViewModel = graphViewModel,
                    bgReadings = bgReadings,
                    minTimestamp = derivedTimeRange?.first,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = INSPECT_PILL_OFFSET)
                        .padding(top = 2.dp, start = 36.dp, end = 36.dp)
                )
            } else {
                // The finger, the vibration and the linger run here, with the graphs; the host only draws the pill (2026-10-28)
                GraphInspectEffects(
                    inspect = inspect,
                    graphViewModel = graphViewModel,
                    bgReadings = bgReadings,
                    minTimestamp = derivedTimeRange?.first
                )
                var pill by remember { mutableStateOf<TopBarPillHost.Pill?>(null) }
                DisposableEffect(pillHost, inspect, graphViewModel) {
                    val added = pillHost.add(inspect = inspect, graphViewModel = graphViewModel)
                    pill = added
                    graphViewModel.logInspect("Graph inspect: section $sectionId added to the top bar, now ${pillHost.size}")
                    onDispose {
                        pillHost.remove(added)
                        graphViewModel.logInspect("Graph inspect: section $sectionId removed from the top bar, now ${pillHost.size}")
                    }
                }
                // Says, once per hold, whether the top bar draws this pill (2026-10-28), to find the 24db split problem
                LaunchedEffect(pillHost, inspect, sectionId) {
                    snapshotFlow { inspect.pill != null }.collect { shown ->
                        if (shown) pill?.let {
                            graphViewModel.logInspect(
                                "Graph inspect: pill shown by section $sectionId, BG graph ${bgGraphPlace[0]}, ${pillHost.size} in the top bar, drawn here=${pillHost.isDrawn(it)}, summary open=${pillHost.summaryContent != null}"
                            )
                        }
                    }
                }
            }
        }
        // A node of its own rather than more text on the graph above, so a listener reaches the
        // readings first and swipes once to decide whether she wants the forecast, instead of having
        // to sit through it every time. It needs real bounds to be reachable at all, hence a 1 dp
        // strip: invisible on screen, present in the accessibility tree.
        predictionDescription?.let { description ->
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .semantics { contentDescription = description }
            )
        }
        if (editingBgOverlays) {
            GraphSeriesBottomSheet(
                title = stringResource(CoreUiStrings.graph_bg),
                selectedSeries = graphConfig.bgOverlays,
                availableSeries = BG_OVERLAY_SERIES,
                height = graphViewModel.editorHeight(GraphHeightTarget.Main, simpleIosOrDesktop),
                maxHeight = GraphConfig.MAX_BG_GRAPH_HEIGHT_DP,
                onHeightChange = { h -> graphViewModel.editHeight(GraphHeightTarget.Main, h) },
                onToggle = { type ->
                    val current = graphConfig.bgOverlays.toMutableList()
                    if (type in current) current.remove(type) else current.add(type)
                    graphViewModel.updateGraphConfig(graphConfig.copy(bgOverlays = current))
                },
                onDismiss = { editingBgOverlays = false }
            )
        }
        if (editingNav24h) Nav24hBottomSheet(onDismiss = { editingNav24h = false })
        // The 24 hour navigator strip (2026-12-18, per explicit request), in the style of LoopFollow. It draws the whole
        // loaded window and never scrolls or zooms itself; a touch or a drag moves the main graph, and the sync above
        // carries the other graphs with it. Directly under the main graph, above the IOB graph (2026-12-19, per
        // explicit request): it used to sit under the IOB graph.
        // 2026-12-30, per explicit request: the strip's own height, set from the pencil on the "HP2= " line.
        val nav24hHeightDp by LocalPreferences.current.observe(IntNonKey.Nav24hHeightDp).collectAsStateWithLifecycle()
        if (showNav24h && !fitWholeWindow && derivedTimeRange != null) {
            Nav24hGraphCompose(
                viewModel = graphViewModel,
                derivedTimeRange = derivedTimeRange,
                visibleRange = iobVisibleRange,
                nowTimestamp = nowTimestamp,
                onPick = { centre ->
                    val range = derivedTimeRange ?: return@Nav24hGraphCompose
                    graphViewModel.onGraphInteraction()
                    val half = (iobVisibleRange?.let { (it.second - it.first) / 2 }) ?: 0L
                    zoomScope.launch {
                        if (centre + half >= nowTimestamp) {
                            // Reaching the right-hand end follows the current time again, as the − + buttons do.
                            followNow = true
                            bgScrollState.scroll(scrollSoNowIsAtEnd(range.first, nowTimestamp))
                        } else {
                            followNow = false
                            bgScrollState.scroll(Scroll.Absolute.x(timestampToX(centre, range.first), bias = 0.5f))
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    // 2026-12-30, per explicit request: was -8 dp, which pulled the strip up over the "HP2= " line at the
                    // foot of the main graph and covered about half of it. The strip now starts below that line.
                    .offset(y = 0.dp)
                    // 2026-12-19, per explicit request: indented on the left like the other graphs, so the strip starts where
                    // their plots start instead of at the screen edge. The graphs keep their value axis there, and 36 dp is
                    // what the labels in this file already use to clear it.
                    .padding(start = NAV24H_START_INDENT, end = NAV24H_END_INDENT)
                    // 2026-12-20, per explicit request: lower than it was (84 dp), closer to LoopFollow's own strip.
                    // 2026-12-30: 56 dp is now only the default; the pencil on the "HP2= " line changes it.
                    .height(nav24hHeightDp.dp * graphHeightScale * desktopGraphScale)
            )
        }
        // Fixed IOB graph (Graph 1) with optional Activity overlay
        var editingIobOverlays by remember { mutableStateOf(false) }
        val iobDisplay by graphViewModel.graphDisplay.collectAsStateWithLifecycle()
        val iobHeight = if (simpleGraphs) simpleHeight(GraphHeightTarget.Iob) else detailedHeight(GraphHeightTarget.Iob, graphConfig.iobHeight)
        val hideG1Basal = graphViewModel.hideG1Basal(iobDisplay, simpleGraphs)
        // 2026-12-06, per explicit request: in Simple graphs G1 leaves the activity line out when the main graph shows it
        val g1Overlays = if (simpleGraphs && SeriesType.ACTIVITY in simpleBgOverlays(graphConfig.bgOverlays))
            graphConfig.iobOverlays - SeriesType.ACTIVITY else graphConfig.iobOverlays
        val iobPanelHeight = iobHeight.dp * graphHeightScale * desktopGraphScale * iosDetailedMainScale * (if (hideG1Basal) 0.67f else 1f)
        // Fork (restored after the 2026-10-16 merge): the graphs below BG keep their time labels and full height,
        // each drawn 8 dp higher as before. Upstream's pull-up covered the BG graph's own time labels.
        GraphPanel(modifier = Modifier.offset(y = (-8).dp).graphInspectTouch(inspect, "graph 0 (iob)")) {
            if (upstreamMode) UpstreamSecondaryGraphCompose(
                viewModel = graphViewModel,
                // 2026-11-27, per explicit request: COB and Activity too when ticked in the IOB graph's options (upstream draws
                // them on the graph's second axis)
                seriesTypes = listOf(SeriesType.IOB) + graphConfig.iobOverlays.filter { it == SeriesType.COB || it == SeriesType.ACTIVITY },
                scrollState = iobScrollState,
                zoomState = iobZoomState,
                geometryHolder = iobGeometry,   // 2026-11-28, per explicit request: its own layout for the sync
                // 2026-12-19, per explicit request: in U mode this is the IOB graph, and the day navigator strip takes its
                // window from here. Without it the strip was given a null range: it drew no band and its tap maths fell back
                // to a half-window of zero, so a tap landed half a window away from the time under the finger.
                onVisibleRangeChanged = { iobVisibleRange = it },
                derivedTimeRange = derivedTimeRange,
                nowTimestamp = nowTimestamp,
                inspect = inspect,
                modifier = Modifier
                    .fillMaxWidth()
                    // 2026-11-27, per explicit request: the Simple G1 height in U mode too
                    .height((upstreamHeight(GraphHeightTarget.Iob) ?: simpleHeight(GraphHeightTarget.Iob)).dp * graphHeightScale * desktopGraphScale)
            ) else SecondaryGraphCompose(
                viewModel = graphViewModel,
                masterZone = masterZone,
                seriesTypes = listOf(SeriesType.IOB),
                cobOverlay = SeriesType.COB in graphConfig.iobOverlays,
                fitIobCob = graphPreferences.fitIobCob,
                scrollState = iobScrollState,
                zoomState = iobZoomState,
                geometryHolder = iobGeometry,
                hideBasal = hideG1Basal,
                derivedTimeRange = derivedTimeRange,
                nowTimestamp = nowTimestamp,
                scaleLookbackHours = scaleLookbackHours,
                activityOverlay = SeriesType.ACTIVITY in g1Overlays,
                onVisibleRangeChanged = { iobVisibleRange = it },
                basalSnapshot = basalSnapshot,
                onRenderReady = { renderedGraphs = renderedGraphs + (-2 to it) },
                inspect = inspect,
                simpleGraph = simpleGraphs,
                // 2026-10-24, per explicit request: a label again, like the other graphs ("G1 IOB COB Basal Max rates"),
                // at the bottom left because the hourly basal peak numbers use the top line of this graph. Drawn by the chart
                // at its plot's bottom (2026-10-30): a fixed gap above the graph's edge still covered the time labels.
                // 2026-11-24, per explicit request: "Basal  Max rates" moved up beside the -/+ buttons (below), out of this label.
                cornerLabel = (
                    listOf(stringResource(UiStrings.graph_short_number, 1), stringResource(CoreUiStrings.iob)) +
                        g1Overlays.map { stringResource(seriesShortNameId(it)) }
                    ).joinToString("  "),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(iobPanelHeight)
            )
            if (showZoomButtons) GraphZoomButtons(zoomStep, Modifier.align(Alignment.TopEnd).padding(end = zoomEndPadding))
            // 2026-11-24, per explicit request: "Basal  Max rates" at the top, just left of the -/+ buttons (28 dp each in
            // portrait, full touch targets in landscape, see GraphZoomButtons). Not when basal is left off the IOB graph.
            if (!hideG1Basal) {
                val zoomButtonsWidth = if (!showZoomButtons) 0.dp
                else if (isLandscape()) 96.dp + AapsTheme.spacing.small else 56.dp
                Text(
                    text = stringResource(UiStrings.graph_label_basal) + "  " + stringResource(UiStrings.graph_label_max_rates),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = zoomEndPadding + zoomButtonsWidth + 4.dp, top = 6.dp)
                )
            }
            if (!isSimpleMode) {
                GraphEditButton(
                    onClick = { editingIobOverlays = true },
                    graphName = stringResource(CoreUiStrings.iob),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 4.dp, top = 2.dp)
                )
            }
        }
        if (editingIobOverlays) {
            GraphSeriesBottomSheet(
                title = stringResource(CoreUiStrings.iob) + " / " + stringResource(CoreUiStrings.basal_shortname),
                selectedSeries = graphConfig.iobOverlays,
                showIobCobScale = !upstreamMode,
                availableSeries = listOf(SeriesType.ACTIVITY, SeriesType.COB),
                height = graphViewModel.editorHeight(GraphHeightTarget.Iob, simpleIosOrDesktop),
                onHeightChange = { h -> graphViewModel.editHeight(GraphHeightTarget.Iob, h) },
                onToggle = { type ->
                    val current = graphConfig.iobOverlays.toMutableList()
                    if (type in current) current.remove(type) else current.add(type)
                    graphViewModel.updateGraphConfig(graphConfig.copy(iobOverlays = current))
                },
                onDismiss = { editingIobOverlays = false }
            )
        }

        // Secondary graphs — config-driven (labels start at "Graph 2")
        var editingGraphIndex by remember { mutableIntStateOf(-1) }
        for (i in 0 until activeCount) {
            if (hideG2ThroughG4 && i < 3) continue
            val secondary = graphConfig.secondaryGraphs[i]
            GraphPanel(modifier = Modifier.offset(y = (-8).dp).graphInspectTouch(inspect, secondaryNames[i])) {
                SecondaryGraphCompose(
                    viewModel = graphViewModel,
                    masterZone = masterZone,
                    inspect = inspect,
                    seriesTypes = secondary.series,
                    fitIobCob = graphPreferences.fitIobCob,
                    basalSnapshot = basalSnapshot,
                    onRenderReady = { renderedGraphs = renderedGraphs + (i to it) },
                    showSmbDoseLabels = i == 0 && !simpleGraphs,
                    secondaryMarks = when {
                        simpleGraphs -> SecondaryMarks.NONE
                        i == 1       -> SecondaryMarks.SMB_TOTALS
                        i == 2       -> SecondaryMarks.NOTES
                        else         -> SecondaryMarks.NONE
                    },
                    simpleGraph = simpleGraphs,
                    scrollState = secScrollStates[i],
                    zoomState = secZoomStates[i],
                    geometryHolder = secGeometry[i],
                    derivedTimeRange = derivedTimeRange,
                    nowTimestamp = nowTimestamp,
                    scaleLookbackHours = scaleLookbackHours,
                    scaleTimeRange = if (i == 0) bgVisibleTimeRange else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((if (simpleGraphs) simpleHeight(GraphHeightTarget.Secondary(i, secondary.series)) else detailedHeight(GraphHeightTarget.Secondary(i, secondary.series), secondary.height)).dp * graphHeightScale * desktopGraphScale)
                )
                // Name at the top left and the pencil at the top right, as before the merge: the bottom is the time labels.
                // 2026-10-24, per explicit request: numbered (G2 is the first of these), full strength instead of 60%, and
                // with what the graph draws besides its curves.
                if (!simpleGraphs) GraphLabel(
                    number = i + 2,
                    // The same graphs as showSmbDoseLabels and secondaryMarks above
                    names = secondary.series.map { stringResource(seriesShortNameId(it)) } + when (i) {
                        0    -> listOf(stringResource(UiStrings.graph_label_smb))
                        1    -> listOf(stringResource(UiStrings.graph_label_stack_totals))
                        2    -> listOf(stringResource(UiStrings.graph_label_notes))
                        else -> emptyList()
                    },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 36.dp, top = 2.dp)
                )
                // Simple graphs (2026-11-27, per explicit request): the steps graph keeps its name and the coloured S5/S15/S30/S60
                // legend, drawn over the top of the plot so the graph keeps its Simple height. The other Simple graphs stay bare.
                if (simpleGraphs && SeriesType.STEPS in secondary.series) Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 36.dp, top = 2.dp)
                ) {
                    GraphLabel(number = i + 2, names = secondary.series.map { stringResource(seriesShortNameId(it)) })
                    listOf(CoreUiStrings.graph_steps_s5, CoreUiStrings.graph_steps_s15, CoreUiStrings.graph_steps_s30, CoreUiStrings.graph_steps_s60)
                        .forEachIndexed { index, label ->
                            Text(
                                text = stringResource(label),
                                style = MaterialTheme.typography.labelSmall,
                                color = STEPS_LINE_COLORS[index],
                                maxLines = 1
                            )
                        }
                }
                if (showZoomButtons && !simpleGraphs) GraphZoomButtons(zoomStep, Modifier.align(Alignment.TopEnd).padding(end = zoomEndPadding))
                // The pencil in Simple graphs too (2026-12-03, per explicit request): there it sets the Simple height
                if (!isSimpleMode) {
                    GraphEditButton(
                        onClick = { editingGraphIndex = i },
                        graphName = seriesListLabel(secondary.series),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 4.dp, top = 2.dp)
                    )
                }
            }
        }
        // Graph 5 (second copy of the glucose graph with the SMB / acce weight / pp weight / profile basal lines in its
        // top band) is the LAST graph, below every secondary graph, as on 3426. Its scroll/zoom is already synced as the
        // last entry of the shared list above.
        if (showGraph5) {
            var editingGraph5 by remember { mutableStateOf(false) }
            // Press and hold shows the same pill and time line as the other graphs (2026-10-29, per explicit request).
            // Simple graphs: drawn 8 dp higher like the graphs above it, so no gap opens before it (2026-11-21, per explicit request)
            Box(modifier = Modifier.then(if (simpleGraphs) Modifier.offset(y = (-8).dp) else Modifier).graphInspectTouch(inspect, "graph 5")) {
                BgGraphCompose(
                    viewModel = graphViewModel,
                    masterZone = masterZone,
                    automaticCleanGraph = automaticCleanGraph,
                    cleanGraphHidesTextLines = cleanGraphHidesTextLines,
                    bgOverlays = graphConfig.bgOverlays,
                    scrollState = g5ScrollState,
                    zoomState = g5ZoomState,
                    geometryHolder = g5Geometry,
                    derivedTimeRange = derivedTimeRange,
                    nowTimestamp = nowTimestamp,
                    scaleLookbackHours = scaleLookbackHours,
                    visibleTimeRange = bgVisibleTimeRange,
                    inspect = inspect,
                    topBandLines = true,
                    bglOnly = graph5BglOnly,
                    isGraph5 = true,
                    basalSnapshot = basalSnapshot,
                    onRenderReady = { renderedGraphs = renderedGraphs + (-3 to it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((if (simpleGraphs) simpleHeight(GraphHeightTarget.Graph5) else detailedHeight(GraphHeightTarget.Graph5, graphConfig.graph5Height)).dp * graphHeightScale)
                )
                if (showZoomButtons) GraphZoomButtons(zoomStep, Modifier.align(Alignment.TopEnd).padding(end = zoomEndPadding))
                if (!isSimpleMode) {
                    GraphEditButton(
                        onClick = { editingGraph5 = true },
                        graphName = stringResource(CoreUiStrings.graph_number, 5),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 4.dp, top = 2.dp)
                    )
                }
            }
            if (editingGraph5) {
                // Height only: graph 5's lines are fixed (it shows what the main graph's overlays show, plus the four top band lines).
                GraphSeriesBottomSheet(
                    title = stringResource(CoreUiStrings.graph_number, 5),
                    selectedSeries = emptyList(),
                    availableSeries = emptyList(),
                    height = graphViewModel.editorHeight(GraphHeightTarget.Graph5, simpleIosOrDesktop),
                    maxHeight = GraphConfig.MAX_BG_GRAPH_HEIGHT_DP,
                    onHeightChange = { h -> graphViewModel.editHeight(GraphHeightTarget.Graph5, h) },
                    onToggle = { },
                    onDismiss = { editingGraph5 = false }
                )
            }
        }
        if (editingGraphIndex >= 0 && editingGraphIndex < activeCount) {
            // Read once. The lambdas below can run after the sheet has closed and the index is
            // already -1: NumberInputRow saves a focused field when it leaves the screen.
            val index = editingGraphIndex
            val editing = graphConfig.secondaryGraphs[index]
            GraphSeriesBottomSheet(
                title = stringResource(CoreUiStrings.graph_number, index + 2),
                selectedSeries = editing.series,
                showIobCobScale = editing.series.singleOrNull() == SeriesType.COB,
                availableSeries = CONFIGURABLE_SERIES,
                height = graphViewModel.editorHeight(GraphHeightTarget.Secondary(index, editing.series), simpleIosOrDesktop),
                // GraphViewModel.editHeight uses the current config, not a captured one, see GraphHeightTarget.Secondary
                onHeightChange = { h -> graphViewModel.editHeight(GraphHeightTarget.Secondary(index, editing.series), h) },
                onToggle = { type ->
                    val graphs = graphConfig.secondaryGraphs.toMutableList()
                    val current = graphs[index].series.toMutableList()
                    if (type in current) {
                        current.remove(type)
                    } else {
                        current.add(type)
                        if (current.size > 3) current.removeAt(0) // FIFO: drop oldest
                    }
                    if (current.isEmpty()) {
                        // Auto-remove graph when all series deselected
                        graphs.removeAt(index)
                        editingGraphIndex = -1
                    } else {
                        graphs[index] = graphs[index].copy(series = current)
                    }
                    graphViewModel.updateGraphConfig(graphConfig.copy(secondaryGraphs = graphs))
                },
                onRemoveGraph = {
                    val graphs = graphConfig.secondaryGraphs.toMutableList()
                    graphs.removeAt(index)
                    editingGraphIndex = -1
                    graphViewModel.updateGraphConfig(graphConfig.copy(secondaryGraphs = graphs))
                },
                onDismiss = { editingGraphIndex = -1 }
            )
        }
        // Add graph button. In simple mode, or with all graphs added, it stays as an invisible placeholder: its height
        // is part of the space below the last graph, and the spacer alone is lower than the QuickLaunch toolbar.
        val canAddGraph = !isSimpleMode && activeCount < GraphConfig.MAX_SECONDARY_GRAPHS
        var showAddSheet by remember { mutableStateOf(false) }
        TextButton(
            onClick = { showAddSheet = true },
            enabled = canAddGraph,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (canAddGraph) Modifier else Modifier.alpha(0f).clearAndSetSemantics {})
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(CoreUiStrings.graph_add), style = MaterialTheme.typography.labelMedium)
        }
        if (canAddGraph && showAddSheet) {
            var newGraphSeries by remember { mutableStateOf(emptyList<SeriesType>()) }
            var newGraphHeight by remember { mutableIntStateOf(GraphConfig.DEFAULT_GRAPH_HEIGHT_DP) }
            GraphSeriesBottomSheet(
                title = stringResource(CoreUiStrings.graph_new),
                selectedSeries = newGraphSeries,
                availableSeries = CONFIGURABLE_SERIES,
                height = newGraphHeight,
                onHeightChange = { newGraphHeight = it },
                onToggle = { type ->
                    val current = newGraphSeries.toMutableList()
                    if (type in current) {
                        current.remove(type)
                    } else {
                        current.add(type)
                        if (current.size > 3) current.removeAt(0)
                    }
                    newGraphSeries = current
                },
                onDismiss = {
                    if (newGraphSeries.isNotEmpty()) {
                        val graphs = graphConfig.secondaryGraphs.toMutableList()
                        graphs.add(SecondaryGraph(newGraphSeries, newGraphHeight))
                        graphViewModel.updateGraphConfig(graphConfig.copy(secondaryGraphs = graphs))
                    }
                    newGraphSeries = emptyList()
                    newGraphHeight = GraphConfig.DEFAULT_GRAPH_HEIGHT_DP
                    showAddSheet = false
                }
            )
        }
        // Spacer so the last graph / Add button isn't covered by QuickLaunch toolbar
        Spacer(Modifier.height(48.dp + overlaidBarsHeight))
    }
}

/**
 * The [count] newest readings, newest first.
 *
 * Sorted here rather than trusted: the graph data comes newest first, and reading it as oldest
 * first made the screen reader speak the readings from 24 hours ago instead of the current ones.
 */
internal fun newestReadings(readings: List<BgDataPoint>, count: Int): List<BgDataPoint> =
    readings.sortedByDescending { it.timestamp }.take(count)

// =========================================================================
// Graph label generation
// =========================================================================

/**
 * The label on a graph below the BG graph (2026-10-24, per explicit request): "G2 Acce PP SMB". The graph number, then what
 * it shows. In the theme's text colour at full strength, which is white in the dark theme.
 */
@Composable
private fun GraphLabel(number: Int, names: List<String>, modifier: Modifier = Modifier) {
    Text(
        text = (listOf(stringResource(UiStrings.graph_short_number, number)) + names).joinToString("  "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
    )
}

/** Generate a short label from the series types in a graph (e.g., "IOB", "COB", "BGI / DEV") */
@Composable
private fun seriesListLabel(seriesList: List<SeriesType>): String {
    val names = seriesList.map { stringResource(seriesShortNameId(it)) }
    return names.joinToString(" / ")
}

/** String resource ID for the short name of a series type */
private fun seriesShortNameId(type: SeriesType): TextRef = when (type) {
    SeriesType.IOB             -> CoreUiStrings.iob
    SeriesType.ABS_IOB         -> CoreUiStrings.abs_insulin_shortname
    SeriesType.COB             -> CoreUiStrings.cob
    SeriesType.BGI             -> CoreUiStrings.bgi_shortname
    SeriesType.DEVIATIONS      -> CoreUiStrings.deviation_shortname
    SeriesType.SENSITIVITY     -> CoreUiStrings.sensitivity_shortname
    SeriesType.VAR_SENSITIVITY -> CoreUiStrings.variable_sensitivity_shortname
    SeriesType.DEV_SLOPE       -> CoreUiStrings.devslope_shortname
    SeriesType.HEART_RATE      -> CoreUiStrings.heartRate_shortname
    SeriesType.STEPS           -> CoreUiStrings.steps_shortname
    SeriesType.ACTIVITY        -> CoreUiStrings.activity_shortname
    SeriesType.PREDICTIONS     -> CoreUiStrings.predictions_shortname
    SeriesType.ACCE_ISF        -> CoreUiStrings.acce_isf_shortname
    SeriesType.BG_ISF          -> CoreUiStrings.bg_isf_shortname
    SeriesType.PP_ISF          -> CoreUiStrings.pp_isf_shortname
    SeriesType.DURA_ISF        -> CoreUiStrings.dura_isf_shortname
    SeriesType.FINAL_ISF       -> CoreUiStrings.final_isf_shortname
    SeriesType.IOB_TH          -> CoreUiStrings.iob_threshold_shortname
    SeriesType.RAW_BG          -> CoreUiStrings.raw_bg_shortname
    SeriesType.UKF_BG          -> CoreUiStrings.ukf_bg_shortname
    SeriesType.BG_PARABOLA     -> CoreUiStrings.bgParabola_shortname
}

// =========================================================================
// Graph edit button + series picker bottom sheet
// =========================================================================

/**
 * Small − and + on a lower graph (2026-10-20, per explicit request). They zoom every graph together, the same as the
 * buttons above the main graph, and keep the current time at the right edge when it was there. So a lower graph can be
 * zoomed without a pinch, which could put the graphs out of line.
 */
@Composable
private fun GraphZoomButtons(zoomStep: (Int) -> Unit, modifier: Modifier = Modifier) {
    val landscape = isLandscape()
    // Let Material provide full touch targets in landscape instead of squeezing them into 28 dp.
    val buttonModifier = if (landscape) Modifier else Modifier.size(28.dp)
    val iconSize = if (landscape) AapsTheme.spacing.chipIconSize else 18.dp
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(if (landscape) AapsTheme.spacing.small else 0.dp)
    ) {
        IconButton(onClick = { zoomStep(-1) }, modifier = buttonModifier) {
            Icon(Icons.Filled.Remove, contentDescription = null, modifier = Modifier.size(iconSize))
        }
        IconButton(onClick = { zoomStep(1) }, modifier = buttonModifier) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(iconSize))
        }
    }
}

/** Small pencil icon button overlaid on a graph */
/**
 * What the 24 hour navigator strip draws, and how tall it is (2026-12-30, per explicit request). Opened by the pencil on
 * the "HP2= " line, which is the line the strip sits beside.
 *
 * Not [GraphSeriesBottomSheet], which works on [SeriesType]: of the five layers here only IOB is one, and widening that
 * enum, which drives the real chart series, for a strip this small would be the wrong way round.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Nav24hBottomSheet(onDismiss: () -> Unit) {
    val preferences = LocalPreferences.current
    val sheetState = rememberModalBottomSheetState()
    val layers = listOf(
        BooleanNonKey.Nav24hShowBg to UiStrings.nav24h_layer_bg,
        BooleanNonKey.Nav24hShowTarget to UiStrings.nav24h_layer_target,
        BooleanNonKey.Nav24hShowTreatments to UiStrings.nav24h_layer_treatments,
        BooleanNonKey.Nav24hShowIob to UiStrings.nav24h_layer_iob,
        BooleanNonKey.Nav24hShowBasal to UiStrings.nav24h_layer_basal
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .boundedHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(text = stringResource(UiStrings.nav24h_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            val height by preferences.observe(IntNonKey.Nav24hHeightDp).collectAsStateWithLifecycle()
            NumberInputRow(
                labelRef = CoreUiStrings.graph_height,
                value = height.toDouble(),
                onValueChange = { preferences.put(IntNonKey.Nav24hHeightDp, it.toInt()) },
                valueRange = NAV24H_MIN_HEIGHT_DP.toDouble()..NAV24H_MAX_HEIGHT_DP.toDouble(),
                step = 8.0,
                formatAsInt = true
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(bottom = 16.dp)
            ) {
                for ((key, label) in layers) {
                    val on by preferences.observe(key).collectAsStateWithLifecycle()
                    FilterChip(
                        selected = on,
                        onClick = { preferences.put(key, !on) },
                        label = { Text(stringResource(label)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun GraphEditButton(
    onClick: () -> Unit,
    graphName: String,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(GRAPH_EDIT_BUTTON_SIZE),
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
        )
    ) {
        Icon(
            imageVector = Icons.Filled.Edit,
            // One per graph, so it names its graph: "Edit: COB", not "Edit" four times.
            contentDescription = rowAction(CoreUiStrings.switch_to_edit, graphName),
            modifier = Modifier.size(16.dp)
        )
    }
}

/** Bottom sheet with toggleable FilterChips for series selection + optional remove button */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun GraphSeriesBottomSheet(
    title: String,
    selectedSeries: List<SeriesType>,
    availableSeries: List<SeriesType>,
    height: Int,
    maxHeight: Int = GraphConfig.MAX_GRAPH_HEIGHT_DP,
    onHeightChange: (Int) -> Unit,
    onToggle: (SeriesType) -> Unit,
    onDismiss: () -> Unit,
    onRemoveGraph: (() -> Unit)? = null,
    showIobCobScale: Boolean = false
) {
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        // Scrolls like the other sheets. Without it a window shorter than the content (large font, small
        // screen, landscape, keyboard open) cut off the last row of chips, and the sheet could jump (#5478).
        // boundedHeight: in landscape on the iPhone the sheet gave no height limit, and the scroll crashed (2026-12-03).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .boundedHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium
                )
                if (onRemoveGraph != null) {
                    TextButton(onClick = onRemoveGraph) {
                        Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(CoreUiStrings.remove))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            NumberInputRow(
                labelRef = CoreUiStrings.graph_height,
                value = height.toDouble(),
                onValueChange = { onHeightChange(it.toInt()) },
                valueRange = GraphConfig.DEFAULT_GRAPH_HEIGHT_DP.toDouble()..maxHeight.toDouble(),
                step = 10.0,
                formatAsInt = true
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(bottom = 16.dp)
            ) {
                if (showIobCobScale) {
                    val preferences = LocalPreferences.current
                    val fit by preferences.observe(BooleanNonKey.FitIobCobToWindow).collectAsStateWithLifecycle()
                    FilterChip(
                        selected = fit,
                        onClick = { preferences.put(BooleanNonKey.FitIobCobToWindow, !fit) },
                        label = { Text(stringResource(UiStrings.graph_fit_iob_cob)) }
                    )
                }
                for (type in availableSeries) {
                    FilterChip(
                        selected = type in selectedSeries,
                        onClick = { onToggle(type) },
                        label = { Text(stringResource(seriesShortNameId(type))) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }
        }
    }
}

// Vico waits until the finger is off a chart before scroll() runs. Calling it on the chart
// under the finger blocks every chart copied after that one, so the drag never reaches them.
// `skip` is that chart. A chart already at the target is left alone too.
private suspend fun VicoScrollState.copyPixelsIfDifferent(place: Float?, skip: VicoScrollState? = null) {
    if (this === skip || place == null) return
    val current = value
    if (!current.isFinite() || !place.isFinite() || abs(current - place) <= 1f) return
    scroll(Scroll.Absolute.pixels(place))
}

private suspend fun VicoZoomState.copyFactorIfDifferent(factor: Float) {
    val current = value
    if (!current.isFinite() || current <= 0f || factor <= 0f || abs(current - factor) <= 0.001f) return
    zoom(Zoom.fixed(factor))
}

// Vico saves the zoom factor. A saved NaN is kept, the point position becomes NaN, and the chart crashes.
// This slot is new, so the old NaN is left behind. A bad factor is replaced before it is stored.
private const val SAFE_ZOOM_SLOT = "finite-zoom"

/** One wheel notch, key press or button tap changes the time span by this factor. */
private const val ZOOM_STEP = 1.08f
private const val SAFE_SCROLL_SLOT = "finite-scroll"
private const val VICO_MAX_ZOOM = 10f
private const val MIN_USABLE_ZOOM = 0.0001f

@Composable
private fun rememberSafeZoomState(
    openKey: Any,
    zoomEnabled: Boolean,
    initialZoom: Zoom,
    minZoom: Zoom = Zoom.Content,
    maxZoom: Zoom? = null,
): VicoZoomState {
    val defaultMax = remember { Zoom.max(Zoom.fixed(VICO_MAX_ZOOM), Zoom.Content) }
    val resolvedMax = maxZoom ?: defaultMax
    val safeInitial = remember(initialZoom) { initialZoom.ifNotUsable(1f) }
    val safeMin = remember(minZoom) { minZoom.ifNotUsable(MIN_USABLE_ZOOM) }
    val safeMax = remember(resolvedMax) { resolvedMax.ifNotUsable(VICO_MAX_ZOOM) }
    // openKey: a new one each time the graphs open, so the saved zoom of the last visit is not restored (2026-11-28)
    return key(SAFE_ZOOM_SLOT, openKey) {
        rememberVicoZoomState(
            zoomEnabled = zoomEnabled,
            initialZoom = safeInitial,
            minZoom = safeMin,
            maxZoom = safeMax,
        )
    }
}

private fun Zoom.ifNotUsable(fallback: Float): Zoom = Zoom { context, layerDimensions, bounds ->
    val zoom = getValue(context, layerDimensions, bounds)
    if (zoom.isFinite() && zoom > 0f) zoom else fallback
}

private fun ChartGeometry.rightEdgeX(scroll: Float, zoom: Float): Double? {
    if (!scroll.isFinite() || !zoom.isFinite()) return null
    val minutes = minutesShown(zoom) ?: return null
    return (xAt(scroll, zoom) + minutes).takeIf { it.isFinite() }
}

/** Scroll that puts the current time on the right edge of the chart. */
private fun scrollSoNowIsAtEnd(minTimestamp: Long, nowTimestamp: Long): Scroll.Absolute {
    val nowX = timestampToX(nowTimestamp, minTimestamp)
    return if (nowX.isFinite()) Scroll.Absolute.x(nowX, bias = 1f) else Scroll.Absolute.End
}

// Vico also saves the scroll. A saved NaN is kept, every point's x becomes NaN, and the same
// circle crash follows. This slot is new, so the old NaN is left behind.
@Composable
private fun rememberSafeScrollState(
    openKey: Any,
    scrollEnabled: Boolean,
    initialScroll: Scroll.Absolute,
): VicoScrollState {
    val safeInitial = remember(initialScroll) { initialScroll.ifNotUsable() }
    return key(SAFE_SCROLL_SLOT, openKey) {
        rememberVicoScrollState(
            scrollEnabled = scrollEnabled,
            initialScroll = safeInitial,
        )
    }
}

private fun Scroll.Absolute.ifNotUsable(): Scroll.Absolute =
    Scroll.Absolute { context, layerDimensions, bounds, maxValue ->
        val scroll = getValue(context, layerDimensions, bounds, maxValue)
        if (scroll.isFinite() && scroll >= 0f) scroll else 0f
    }

private data class GraphDisplayPreferences(val detailed: Boolean, val fitIobCob: Boolean)

// Keep preference collection out of the large GraphsSection method. Android rejected
// its generated bytecode on the overview screen.
@Composable
private fun rememberGraphDisplayPreferences(wideLandscape: Boolean): GraphDisplayPreferences {
    val startPreferences = LocalPreferences.current
    val fitIobCob by startPreferences.observe(BooleanNonKey.FitIobCobToWindow).collectAsStateWithLifecycle()
    LaunchedEffect(wideLandscape) {
        if (wideLandscape) {
            // 2026-12-04, per explicit request: wide landscape opens in Detailed. Since 2026-12-31 it no longer writes over the
            // mode you picked, which is kept in StringNonKey.ApsAutoIsfGraphModeChosen, so your pick comes back below.
            startPreferences.put(BooleanNonKey.ApsAutoIsfSimpleGraphs, false)
            startPreferences.put(BooleanNonKey.ApsAutoIsfUpstreamGraphs, false)
        } else {
            // 2026-12-31, per explicit request: every other layout comes back to the mode you picked, also after a restart.
            // Blank means nothing is picked yet, and then the graphs are left as they are.
            val chosen = startPreferences.get(StringNonKey.ApsAutoIsfGraphModeChosen)
            if (chosen.isNotEmpty()) applyGraphMode(startPreferences, chosen)
        }
    }
    val simpleGraphsNow by startPreferences.observe(BooleanNonKey.ApsAutoIsfSimpleGraphs).collectAsStateWithLifecycle()
    val upstreamGraphsNow by startPreferences.observe(BooleanNonKey.ApsAutoIsfUpstreamGraphs).collectAsStateWithLifecycle()
    val detailedNow = !simpleGraphsNow && !upstreamGraphsNow
    return remember(detailedNow, fitIobCob) { GraphDisplayPreferences(detailedNow, fitIobCob) }
}

// Keep these functions non-inline. Inlining every chart into GraphsSection produced
// a single method that the Android verifier rejected on the Flip5.
@Composable
private fun GraphColumn(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = modifier, content = content)
}

@Composable
private fun GraphPanel(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier = modifier, content = content)
}
