package app.aaps.ui.compose.overview.graphs

import app.aaps.core.interfaces.overview.graph.BasalGraphData
import app.aaps.ui.compose.overview.graphs.upstream.AxisRule
import app.aaps.ui.compose.overview.graphs.upstream.axisRange

/** Use upstream's rounded zero-based range for heights, leaving the actual amounts unchanged. */
private fun columnTop(peak: Double): Double =
    axisRange(AxisRule.ZeroFloor, listOf(peak))?.max?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0

internal fun linearColumnHeight(value: Double, top: Double): Double =
    if (value.isFinite() && value > 0.0 && top > 0.0) (value / top).coerceAtMost(1.0) else 0.0

internal fun visibleInsulinTop(columns: List<InsulinColumn>, window: Pair<Long, Long>): Double {
    val (from, to) = window
    val valid = columns.asSequence().filter { it.units.isFinite() && it.units >= 0.0 }
    val peak = valid.filter { it.start < to && it.end > from }.maxOfOrNull { it.units }
    return columnTop(peak ?: valid.maxOfOrNull { it.units } ?: 0.0)
}

internal fun visibleBasalTop(data: BasalGraphData, window: Pair<Long, Long>): Double {
    val (from, to) = window
    var visible: Double? = null
    var loaded = 0.0
    // Each step is in effect until the next point. The final point closes the series.
    for (line in listOf(data.profileBasal, data.actualBasal, data.acceTemp, data.bgTemp, data.ppTemp, data.duraTemp)) {
        for (i in 0 until line.lastIndex) {
            val point = line[i]
            if (!point.value.isFinite() || point.value < 0.0) continue
            loaded = maxOf(loaded, point.value)
            if (point.timestamp < to && line[i + 1].timestamp > from)
                visible = maxOf(visible ?: 0.0, point.value)
        }
    }
    return columnTop(visible ?: loaded)
}
