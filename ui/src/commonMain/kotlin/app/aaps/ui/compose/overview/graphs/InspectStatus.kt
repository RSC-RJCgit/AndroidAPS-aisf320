package app.aaps.ui.compose.overview.graphs

import app.aaps.core.interfaces.overview.graph.AutoIsfGraphData
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.interfaces.overview.graph.StepsGraphData
import kotlin.math.abs

/** These rows describe the latest loop, even when the graph is held at an older time. */
internal fun inspectStatusLines(data: AutoIsfGraphData, showSteps: Boolean = true): List<String> =
    listOfNotNull(data.statusIsf, data.statusSteps.takeIf { showSteps }, data.statusRatio, data.statusTarget)
        .filter { it.isNotBlank() }

/** The loop's insulinReq nearest [timestamp], within 5 minutes, or null. */
internal fun inspectInsulinReq(data: AutoIsfGraphData, timestamp: Long): Double? =
    data.insulinReq.minByOrNull { abs(it.timestamp - timestamp) }?.takeIf { abs(it.timestamp - timestamp) <= 5 * 60_000L }?.value

/** Keep each sample's own time: step counts need not have the same time as glucose. */
internal fun inspectStepSamples(data: StepsGraphData, timestamp: Long): List<Pair<Int, GraphDataPoint>> =
    listOf(data.steps, data.steps15, data.steps30, data.steps60).mapIndexedNotNull { index, points ->
        points.minByOrNull { abs(it.timestamp - timestamp) }
            ?.takeIf { abs(it.timestamp - timestamp) <= 5 * 60_000L }
            ?.let { index to it }
    }

/**
 * The same rows for the inspect pill, which already shows st5 to st60 as its own tiles (2027-01-02, per explicit request).
 * Repeating the counts there would push the rest of the pill out of view, so the steps row keeps only MJ and the hypo
 * prediction, which are on that row as well and are on nobody's other row. The row goes altogether when nothing is left.
 */
internal fun pillStatusLines(data: AutoIsfGraphData, showSteps: Boolean = true): List<String> =
    inspectStatusLines(data, showSteps).mapNotNull { line ->
        if (line != data.statusSteps) line else withoutStepCounts(line).takeIf { it.isNotBlank() }
    }

/** Drops S5, S15, S30 and S60 from a status row and keeps the rest in their order. A row of other text is left alone. */
internal fun withoutStepCounts(line: String): String {
    val pairs = statusLinePairs(line)
    if (pairs.isEmpty()) return line
    return pairs.filterNot { it.first in STEP_COUNT_NAMES }.joinToString(" ") { "${it.first}=${it.second}" }
}

private val STEP_COUNT_NAMES = setOf("S5", "S15", "S30", "S60")

/**
 * The pairs of one status line, e.g. "f=0.70 ac=-- targetOffset= 133.0" to (f, 0.70), (ac, --), (targetOffset, 133.0), for
 * the pill's tiles (2026-11-15, per explicit request). Empty when the line is not made of name=value pairs (such as the
 * iOS heartbeat lines), which then stay plain text.
 */
internal fun statusLinePairs(line: String): List<Pair<String, String>> {
    val pairs = STATUS_PAIR.findAll(line).map { it.groupValues[1] to it.groupValues[2] }.toList()
    val covered = STATUS_PAIR.findAll(line).sumOf { it.value.length }
    return if (pairs.isEmpty() || covered < line.count { !it.isWhitespace() } * 0.8) emptyList() else pairs
}

private val STATUS_PAIR = Regex("""([A-Za-z][A-Za-z0-9]*)=\s*([^\s]+)""")
