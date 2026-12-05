package app.aaps.ui.compose.overview.graphs

import app.aaps.core.interfaces.overview.graph.GraphConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The screen mode a graph height belongs to (2026-12-04, per explicit request): portrait, wide landscape or split landscape,
 * each in normal and in large mode. Six modes, each with its own heights.
 */
internal fun graphHeightMode(landscape: Boolean, split: Boolean, large: Boolean): String {
    val screen = when {
        landscape && split -> "split"
        landscape          -> "wide"
        else               -> "portrait"
    }
    return if (large) "$screen-large" else "$screen-normal"
}

internal const val DEFAULT_GRAPH_HEIGHT_MODE = "portrait-normal"

/** The key of a Detailed height. G2 onwards by their series, so a removed or moved graph does not take another graph's height. */
internal fun detailedHeightKey(target: GraphHeightTarget): String = when (target) {
    GraphHeightTarget.Main         -> "bg"
    GraphHeightTarget.Iob          -> "iob"
    GraphHeightTarget.Graph5       -> "g5"
    is GraphHeightTarget.Secondary -> "g:" + target.expectedSeries.joinToString("+") { it.name }
}

/** The graph type a height belongs to: Simple, Upstream (U) or Detailed (2026-12-05, per explicit request: U got its own). */
internal enum class GraphHeightSet { Simple, Upstream, Detailed }

/**
 * The heights the pencil set, per mode (see [graphHeightMode]): `{"wide-large": {"s:bg": 120, "d:g:IOB+COB": 90}}`, "s:" for a
 * Simple height, "u:" for an Upstream one, "d:" for a Detailed one. So each of the 6 modes has 3 sets of heights.
 * A mode with no height saved for a graph uses the height that applied before 2026-12-04: the Simple height in
 * [SimpleGraphHeights], or the Detailed one in the graph layout. A U graph with no U height of its own uses the height it used
 * before 2026-12-05: the Simple one for the main graph and G1, the Detailed one for the graphs below.
 */
internal data class GraphHeightsByMode(val modes: Map<String, Map<String, Int>> = emptyMap()) {

    fun simple(mode: String, target: GraphHeightTarget): Int? = modes[mode]?.get("s:" + target.storeKey)

    fun detailed(mode: String, target: GraphHeightTarget): Int? = modes[mode]?.get("d:" + detailedHeightKey(target))

    fun upstream(mode: String, target: GraphHeightTarget): Int? = modes[mode]?.get("u:" + detailedHeightKey(target))

    fun with(mode: String, set: GraphHeightSet, target: GraphHeightTarget, height: Int): GraphHeightsByMode {
        val key = when (set) {
            GraphHeightSet.Simple   -> "s:" + target.storeKey
            GraphHeightSet.Upstream -> "u:" + detailedHeightKey(target)
            GraphHeightSet.Detailed -> "d:" + detailedHeightKey(target)
        }
        val value = height.coerceIn(GraphConfig.DEFAULT_GRAPH_HEIGHT_DP, SimpleGraphHeights.maxHeight(target))
        return copy(modes = modes + (mode to (modes[mode].orEmpty() + (key to value))))
    }

    fun toJson(): String = buildJsonObject {
        modes.forEach { (mode, heights) -> put(mode, buildJsonObject { heights.forEach { (key, value) -> put(key, value) } }) }
    }.toString()

    companion object {

        fun fromJson(json: String): GraphHeightsByMode {
            val obj = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return GraphHeightsByMode()
            return GraphHeightsByMode(obj.mapValues { (_, heights) ->
                runCatching { heights.jsonObject.mapValues { it.value.jsonPrimitive.int } }.getOrDefault(emptyMap())
            })
        }
    }
}
