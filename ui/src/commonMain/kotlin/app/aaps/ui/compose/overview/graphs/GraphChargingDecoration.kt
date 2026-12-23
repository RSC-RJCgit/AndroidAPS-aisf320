package app.aaps.ui.compose.overview.graphs

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import app.aaps.core.interfaces.nsclient.ChargingChange
import app.aaps.core.interfaces.overview.graph.TherapyEventGraphPoint
import app.aaps.core.interfaces.overview.graph.TherapyEventType
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration

internal data class GraphTopMark(val timestamp: Long, val label: String)

// The master logs suspicion at the drop and confirmation on rebound. Never infer
// a stop from elapsed time or from a missing reading.
internal fun graphTopMarks(changes: List<ChargingChange>, events: List<TherapyEventGraphPoint>): List<GraphTopMark> {
    val marks = changes.map { GraphTopMark(it.timestamp, if (it.charging) "C" else "c") }
    val compression = events.mapNotNull { event ->
        // A note written by the loop carries a one minute duration, so it arrives as GENERAL_WITH_DURATION, not
        // GENERAL (2026-12-23). Accepting only GENERAL meant no compression mark was ever drawn: the 23 December
        // CompSusp at 07:28 reached the client and the graph still showed nothing.
        if (event.eventType != TherapyEventType.GENERAL && event.eventType != TherapyEventType.GENERAL_WITH_DURATION)
            return@mapNotNull null
        when (event.label.trim()) {
            "CompSusp" -> GraphTopMark(event.timestamp, "X")
            "CompConf" -> GraphTopMark(event.timestamp, "x")
            else -> null
        }
    }
    return (marks + compression).distinct().sortedBy { it.timestamp }
}

@Composable
internal fun rememberGraphTopDecoration(
    minTimestamp: Long,
    changes: List<ChargingChange>,
    events: List<TherapyEventGraphPoint>
): Decoration? {
    val marks = remember(changes, events) { graphTopMarks(changes, events) }
    if (marks.isEmpty()) return null
    val color = MaterialTheme.colorScheme.onSurface
    val measurer = rememberTextMeasurer()
    return remember(minTimestamp, marks, color, measurer) {
        GraphTopDecoration(minTimestamp, marks, color, measurer)
    }
}

private class GraphTopDecoration(
    private val minTimestamp: Long,
    private val marks: List<GraphTopMark>,
    private val color: Color,
    private val measurer: TextMeasurer
) : Decoration {
    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            if (ranges.xStep == 0.0) return
            var previousRight = Float.NEGATIVE_INFINITY
            for (mark in marks) {
                val x = (mark.timestamp - minTimestamp) / 60_000.0
                val center = layerBounds.left + layerDimensions.startPadding +
                    layerDimensions.xSpacing * ((x - ranges.minX) / ranges.xStep).toFloat() - scroll
                if (!center.isFinite() || center < layerBounds.left || center > layerBounds.right) continue
                with(mutableDrawScope) {
                    val label = measurer.measure(
                        mark.label,
                        TextStyle(color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    )
                    val left = (center - label.size.width / 2f).coerceAtMost(layerBounds.right - label.size.width).coerceAtLeast(layerBounds.left)
                    // Keep close marks at the correct time, staggering their heights.
                    val top = if (left < previousRight) layerBounds.top + label.size.height else layerBounds.top
                    if (top == layerBounds.top) previousRight = left + label.size.width
                    drawText(label, topLeft = Offset(left, top))
                }
            }
        }
    }
}
