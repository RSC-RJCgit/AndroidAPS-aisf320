package app.aaps.ui.compose.overview.graphs

import app.aaps.core.interfaces.overview.graph.GraphConfig
import app.aaps.core.interfaces.overview.graph.SeriesType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** A graph whose height the pencil changes. */
internal sealed class GraphHeightTarget(val storeKey: String) {

    object Main : GraphHeightTarget("bg")
    object Iob : GraphHeightTarget("iob")
    object Graph5 : GraphHeightTarget("g5")

    /**
     * G2 onwards: [index] 0 is G2. [expectedSeries] guards a Detailed height change: after "Remove graph" the index can point
     * at another graph, and then nothing is written.
     */
    class Secondary(val index: Int, val expectedSeries: List<SeriesType>) : GraphHeightTarget("s$index")
}

/**
 * The heights of the Simple graphs (2026-12-03, per explicit request). The pencil on each graph changes them in Simple, and
 * they are saved, so they stay after a restart. A graph the pencil never changed keeps its built-in Simple height. The
 * Detailed heights are kept apart, in the graph layout setting.
 */
internal data class SimpleGraphHeights(val heights: Map<String, Int> = emptyMap()) {

    /** The Simple height of [target]: the saved one, else the built-in one. */
    fun height(target: GraphHeightTarget, iosOrDesktop: Boolean, config: GraphConfig): Int =
        heights[target.storeKey] ?: builtInHeight(target, iosOrDesktop, config)

    fun with(target: GraphHeightTarget, height: Int): SimpleGraphHeights =
        copy(heights = heights + (target.storeKey to height.coerceIn(GraphConfig.DEFAULT_GRAPH_HEIGHT_DP, maxHeight(target))))

    fun toJson(): String = buildJsonObject { heights.forEach { (key, value) -> put(key, value) } }.toString()

    companion object {

        fun fromJson(json: String): SimpleGraphHeights {
            val obj = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return SimpleGraphHeights()
            return SimpleGraphHeights(obj.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.intOrNull?.let { key to it } }.toMap())
        }

        /** The Simple heights before they could be changed (2026-11-21); iOS and Windows have their own. */
        fun builtInHeight(target: GraphHeightTarget, iosOrDesktop: Boolean, config: GraphConfig): Int = when (target) {
            GraphHeightTarget.Main         -> SIMPLE_BG_HEIGHT_DP
            GraphHeightTarget.Iob          -> if (iosOrDesktop) SIMPLE_SECONDARY_HEIGHT_DP else SIMPLE_IOB_HEIGHT_DP
            GraphHeightTarget.Graph5       -> if (iosOrDesktop) SIMPLE_LAST_GRAPH_HEIGHT_DP else config.graph5Height
            is GraphHeightTarget.Secondary -> simpleSecondaryHeightDp(target.index, iosOrDesktop)
        }

        fun maxHeight(target: GraphHeightTarget): Int = when (target) {
            GraphHeightTarget.Main, GraphHeightTarget.Graph5 -> GraphConfig.MAX_BG_GRAPH_HEIGHT_DP
            else                                             -> GraphConfig.MAX_GRAPH_HEIGHT_DP
        }
    }
}
