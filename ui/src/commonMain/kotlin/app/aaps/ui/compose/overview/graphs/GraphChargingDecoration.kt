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
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration

@Composable
internal fun rememberChargingDecoration(minTimestamp: Long, changes: List<ChargingChange>): Decoration? {
    if (changes.isEmpty()) return null
    val color = MaterialTheme.colorScheme.onSurface
    val measurer = rememberTextMeasurer()
    return remember(minTimestamp, changes, color, measurer) {
        ChargingDecoration(minTimestamp, changes, color, measurer)
    }
}

private class ChargingDecoration(
    private val minTimestamp: Long,
    private val changes: List<ChargingChange>,
    private val color: Color,
    private val measurer: TextMeasurer
) : Decoration {
    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            if (ranges.xStep == 0.0) return
            for (change in changes) {
                val x = (change.timestamp - minTimestamp) / 60_000.0
                val center = layerBounds.left + layerDimensions.startPadding +
                    layerDimensions.xSpacing * ((x - ranges.minX) / ranges.xStep).toFloat() - scroll
                if (!center.isFinite() || center < layerBounds.left || center > layerBounds.right) continue
                with(mutableDrawScope) {
                    val label = measurer.measure(
                        if (change.charging) "C" else "c",
                        TextStyle(color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    )
                    val left = (center - label.size.width / 2f).coerceAtMost(layerBounds.right - label.size.width).coerceAtLeast(layerBounds.left)
                    drawText(label, topLeft = Offset(left, layerBounds.top))
                }
            }
        }
    }
}
