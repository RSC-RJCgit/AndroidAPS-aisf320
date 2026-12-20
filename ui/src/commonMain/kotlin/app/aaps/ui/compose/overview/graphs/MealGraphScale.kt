package app.aaps.ui.compose.overview.graphs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import app.aaps.core.interfaces.overview.graph.SeriesType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.LocalDecimalFormatter
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.overview.graphs.upstream.AxisBounds
import app.aaps.ui.compose.overview.graphs.upstream.AxisRange
import app.aaps.ui.compose.overview.graphs.upstream.NiceVerticalAxisItemPlacer
import app.aaps.ui.compose.overview.graphs.upstream.NoLabelsAxisItemPlacer
import app.aaps.ui.compose.overview.graphs.upstream.SeriesSlot as UpstreamSlot
import app.aaps.ui.compose.overview.graphs.upstream.SeriesSpec
import app.aaps.ui.compose.overview.graphs.upstream.activityOverlayScale
import app.aaps.ui.compose.overview.graphs.upstream.axisRange
import app.aaps.ui.compose.overview.graphs.upstream.axisRuleOf
import app.aaps.ui.compose.overview.graphs.upstream.graphAxes
import app.aaps.ui.compose.overview.graphs.upstream.niceAxisLabelValues
import app.aaps.ui.compose.overview.graphs.upstream.windowedValues
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.common.Position
import com.patrykandpatrick.vico.compose.common.component.TextComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent

/** Bounds before reserving the space above the curves for the basal columns. */
internal data class MealGraphScale(
    val left: AxisBounds,
    val leftLabels: AxisRange?,
    val grams: AxisBounds?,
    val gramLabels: AxisRange?,
    val basalFraction: Double
) {
    val plotTop = left.min + (left.max - left.min) / (1.0 - basalFraction)

    fun leftPlacer(): VerticalAxis.ItemPlacer =
        leftLabels?.let { NiceVerticalAxisItemPlacer(it.min, it.max) } ?: NoLabelsAxisItemPlacer

    // Vico's end layer already draws the inverted basal columns. Only project the drawn
    // curve. The data, inspection values and right-hand tick labels stay in grams.
    fun project(value: Double): Double {
        val right = grams ?: return value
        return left.min + (value - right.min) * (left.max - left.min) / (right.max - right.min)
    }

    fun activityFactor(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        return activityOverlayScale(values.min(), values.max(), 0.0, left.max, -left.min).scale
    }
}

internal fun mealGraphScale(
    iob: Boolean,
    primary: List<Pair<Double, Double>>,
    extended: List<Triple<Double, Double, Double>>,
    failover: List<Pair<Double, Double>>,
    overlay: List<Pair<Double, Double>>,
    from: Double?,
    to: Double?,
    basal: Boolean
): MealGraphScale {
    fun spec(points: List<Pair<Double, Double>>, slot: UpstreamSlot) =
        SeriesSpec(points.map { it.first }, points.map { it.second }, slot)

    val lines = buildList {
        add(spec(primary, if (iob) UpstreamSlot.IobLine else UpstreamSlot.CobLine))
        if (iob) {
            for ((start, end, amount) in extended) {
                // A horizontal segment can cross the whole viewport with both ends outside it.
                val x = if (from != null && to != null && start <= to && end >= from) maxOf(start, from) else start
                add(SeriesSpec(listOf(x, end), listOf(amount, amount), UpstreamSlot.ExtBolus))
            }
        } else add(spec(failover, UpstreamSlot.CobFailoverDots))
    }
    val left = axisRange(axisRuleOf(if (iob) SeriesType.IOB else SeriesType.COB), windowedValues(lines, from, to))
    val right = if (iob && overlay.isNotEmpty())
        axisRange(axisRuleOf(SeriesType.COB), windowedValues(listOf(spec(overlay, UpstreamSlot.CobLine)), from, to))
    else null
    val bounds = graphAxes(left, right)
    return MealGraphScale(
        if (left == null && right != null) right.bounds else bounds.left,
        left, bounds.right, right, if (basal) BASAL_HEIGHT_FRACTION else 0.0
    )
}

/** Match the upstream inside labels without changing the plot width or the shared time axis. */
internal class GramLabels(
    private val scale: MealGraphScale,
    private val label: TextComponent,
    private val format: (Double) -> String
) : Decoration {
    override fun drawOverLayers(context: CartesianDrawingContext) {
        val bounds = scale.grams ?: return
        val ticks = scale.gramLabels ?: return
        val plot = context.layerBounds
        val height = plot.height * (1.0 - scale.basalFraction).toFloat()
        val line = label.getHeight(context, "0")
        if (height < line || line <= 0f) return
        val values = niceAxisLabelValues(bounds.min, bounds.max, height, line, ticks.min, ticks.max)
        var previous = Float.POSITIVE_INFINITY
        for (value in values) {
            val fraction = ((value - bounds.min) / (bounds.max - bounds.min)).toFloat()
            val y = (plot.bottom - fraction * height).coerceIn(plot.bottom - height + line / 2, plot.bottom - line / 2)
            if (previous - y < line) continue
            label.draw(context, format(value), plot.right - 2f, y, horizontalPosition = Position.Horizontal.Start)
            previous = y
        }
    }
}

@Composable
internal fun withGramLabels(base: List<Decoration>, scale: MealGraphScale?, color: Color): List<Decoration> {
    if (scale == null || scale.grams == null) return base
    val label = rememberTextComponent(style = TextStyle(color = color, fontSize = 11.sp))
    val formatter = LocalDecimalFormatter.current
    val grams = stringResource(CoreUiStrings.units_grams)
    return remember(base, scale, label, formatter, grams) {
        base + GramLabels(scale, label) { value ->
            when {
                value == value.toLong().toDouble() -> formatter.to0Decimal(value, grams)
                value * 10 == (value * 10).toLong().toDouble() -> formatter.to1Decimal(value, grams)
                else -> formatter.to2Decimal(value, grams)
            }
        }
    }
}
