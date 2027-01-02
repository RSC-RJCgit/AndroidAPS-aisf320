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
 * The AutoISF rows of the loop at [timestamp], for the inspect pill (2027-01-02, per explicit request).
 *
 * Unlike [inspectStatusLines] these follow the held reading, so holding and moving along the graph shows the loop of that
 * time. The row nearest the reading is taken, within 5 minutes, the same rule as [inspectInsulinReq] and
 * [inspectStepSamples]; further away than that nothing is drawn, rather than a value from another time.
 */
internal fun pillStatusLines(data: AutoIsfGraphData, timestamp: Long, showSteps: Boolean = true): List<String> {
    val row = data.pillStatus.minByOrNull { abs(it.timestamp - timestamp) }
        ?.takeIf { abs(it.timestamp - timestamp) <= 5 * 60_000L } ?: return emptyList()
    return listOf(row.isf, row.steps.takeIf { showSteps } ?: "", row.ratio).filter { it.isNotBlank() }
}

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
