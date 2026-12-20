package app.aaps.core.interfaces.overview.graph

import app.aaps.core.interfaces.overview.graph.GraphConfig.Companion.MAX_GRAPH_HEIGHT_DP
import kotlinx.coroutines.flow.StateFlow

/**
 * Series types available for all graphs (BG primary and secondary).
 * Each type maps to a data flow in OverviewDataCache.
 * IOB implicitly includes bolus markers, COB implicitly includes carbs markers.
 *
 * Not all types are allowed on all graphs — the UI enforces allowed sets per graph type.
 * BG graph: only BASAL, ACTIVITY.
 * Secondary graphs: all types.
 */
enum class SeriesType {

    IOB,
    ABS_IOB,
    COB,
    BGI,
    DEVIATIONS,
    SENSITIVITY,
    VAR_SENSITIVITY,
    DEV_SLOPE,
    HEART_RATE,
    STEPS,
    ACTIVITY,
    PREDICTIONS,
    ACCE_ISF,
    BG_ISF,
    PP_ISF,
    DURA_ISF,
    FINAL_ISF,
    IOB_TH,
    RAW_BG,
    UKF_BG,

    /** AutoISF fork: the BG parabola, an overlay of the BG graph only (2026-11-14, from blaqone's AAPS-autoISF) */
    BG_PARABOLA,

    /**
     * HP1, the hypo prediction the FPU and HP1-override gates read, an overlay of the glucose graphs only
     * (2026-12-20, per explicit request). In glucose units, so it reads against the BG line itself. The status
     * text line shows HP2 instead, which differs only in taking the UKF 5 minute change in place of the raw one.
     */
    HP1
}

/**
 * Secondary graph entry: series list + per-graph height (dp).
 * Max 3 series per graph. Height is per-graph user-adjustable.
 */
data class SecondaryGraph(
    val series: List<SeriesType>,
    val height: Int = GraphConfig.DEFAULT_GRAPH_HEIGHT_DP
)

/**
 * Configuration for the overview graphs.
 *
 * The BG graph is the only fixed graph. It shows basal, boluses, SMBs, carbs and meter values
 * itself, with optional overlays toggled via [bgOverlays]. Every graph below it is chosen by the user, IOB
 * and COB included, so by default there is none.
 *
 * @param bgOverlays       Overlay toggles for the BG graph ([SeriesType.ACTIVITY], [SeriesType.PREDICTIONS]).
 * @param secondaryGraphs  Ordered list of user-configurable secondary graph configurations.
 *   IOB cannot appear here (it has a dedicated fixed slot). Each graph is a List (not Set) to
 *   preserve selection order:
 *   - list[0] = left axis (start), list[1] = right axis (end), list[2] shares the left axis.
 *   Max 3 series per graph. FIFO: adding a 4th deselects the oldest.
 */
data class GraphConfig(
    val bgOverlays: List<SeriesType> = listOf(SeriesType.ACTIVITY, SeriesType.PREDICTIONS, SeriesType.BG_PARABOLA),
    // 2026-10-24, per explicit request: the graphs a new install starts with (until the graphs are changed and saved).
    // G1 (this fixed IOB graph) IOB and COB; G2 acce and pp ISF; G3 final, dura and bg ISF; G4 iobTH; G5 steps.
    val iobOverlays: List<SeriesType> = listOf(SeriesType.COB),
    val bgHeight: Int = DEFAULT_GRAPH_HEIGHT_DP,
    val iobHeight: Int = DEFAULT_GRAPH_HEIGHT_DP,
    /** Graph 5 (second copy of the glucose graph, shown last). Adjustable up to [MAX_BG_GRAPH_HEIGHT_DP] like the main graph. */
    val graph5Height: Int = DEFAULT_GRAPH_HEIGHT_DP,
    val secondaryGraphs: List<SecondaryGraph> = listOf(
        SecondaryGraph(listOf(SeriesType.ACCE_ISF, SeriesType.PP_ISF)),
        SecondaryGraph(listOf(SeriesType.FINAL_ISF, SeriesType.DURA_ISF, SeriesType.BG_ISF)),
        SecondaryGraph(listOf(SeriesType.IOB_TH)),
        SecondaryGraph(listOf(SeriesType.STEPS))
    )
) {

    companion object {

        /** Maximum number of secondary graphs allowed */
        const val MAX_SECONDARY_GRAPHS = 5

        /** Default graph height in dp (minimum value — user-adjustable up to [MAX_GRAPH_HEIGHT_DP]) */
        const val DEFAULT_GRAPH_HEIGHT_DP = 100

        /**
         * Default height of the BG graph in dp. Higher than the others: its axis starts at 0 and
         * basal sits under the low mark, so the curve needs the room.
         */
        const val DEFAULT_BG_GRAPH_HEIGHT_DP = 200
        /** Maximum height of the other graphs in dp: the same as the main graph (2026-10-21, per explicit request; was 250). */
        const val MAX_GRAPH_HEIGHT_DP = 600

        /** Main glucose graph. */
        // 2026-10-16, per explicit request: was 500.
        const val MAX_BG_GRAPH_HEIGHT_DP = 600
    }
}

/**
 * Repository for graph configuration persistence.
 * Loads/saves GraphConfig and exposes it as a reactive StateFlow.
 */
interface GraphConfigRepository {

    /** Current graph configuration, updated reactively on changes */
    val graphConfigFlow: StateFlow<GraphConfig>

    /** Update and persist graph configuration */
    fun update(config: GraphConfig)
}
