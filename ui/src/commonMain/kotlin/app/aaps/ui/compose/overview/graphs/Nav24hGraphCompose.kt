package app.aaps.ui.compose.overview.graphs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.interfaces.overview.graph.BgRange
import app.aaps.core.interfaces.overview.graph.BolusType
import app.aaps.core.ui.compose.AapsTheme
import kotlin.math.abs

/**
 * Small navigator strip under the IOB graph, in the style of LoopFollow.
 *
 * It always shows the whole loaded window (about 24 hours) and never scrolls or zooms itself, so it is a map of the day
 * rather than another graph. A light band marks the part of the day the main graph is showing. A released tap or horizontal drag moves
 * the main graph to that time, keeping its current zoom; the other graphs follow through the usual sync in
 * `GraphsSection`.
 *
 * It draws only from the flows the other graphs already use, so it loads nothing and calculates nothing of its own.
 */
@Composable
fun Nav24hGraphCompose(
    viewModel: GraphViewModel,
    derivedTimeRange: Pair<Long, Long>?,
    visibleRange: Pair<Long, Long>?,
    nowTimestamp: Long,
    onPick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val bgReadings by viewModel.bgReadingsFlow.collectAsStateWithLifecycle()
    val treatments by viewModel.treatmentGraphFlow.collectAsStateWithLifecycle()
    val iobData by viewModel.iobGraphFlow.collectAsStateWithLifecycle()
    val basalData by viewModel.basalGraphFlow.collectAsStateWithLifecycle()
    val targetData by viewModel.targetLineFlow.collectAsStateWithLifecycle()
    val chartConfig by viewModel.chartConfigFlow.collectAsStateWithLifecycle()

    val lowColor = AapsTheme.generalColors.bgLow
    val inRangeColor = Color.White
    val highColor = AapsTheme.generalColors.bgHigh
    // 2026-12-20, per explicit request: the strip has a black background and no green in-range band, as in LoopFollow. The
    // low and high marks are kept as two faint lines, so the range can still be read without the filled colour. Black is
    // written here rather than taken from the theme because LoopFollow's strip is black in both themes, which is the point.
    val backgroundColor = Color.Black
    val markColor = AapsTheme.generalColors.graphGrid
    val targetColor = AapsTheme.elementColors.tempTarget
    val insulinColor = AapsTheme.elementColors.insulin
    val carbsColor = AapsTheme.elementColors.carbs
    val iobColor = AapsTheme.generalColors.iobPrediction
    val basalColor = AapsTheme.elementColors.tempBasal
    // 2026-12-30, per explicit request: each layer can be switched off from the pencil on the "HP2= " line. The bands are
    // worked out below from the layers that are on, so switching one off gives its room to the others.
    val preferences = LocalPreferences.current
    val showBg by preferences.observe(BooleanNonKey.Nav24hShowBg).collectAsStateWithLifecycle()
    val showTarget by preferences.observe(BooleanNonKey.Nav24hShowTarget).collectAsStateWithLifecycle()
    val showTreatments by preferences.observe(BooleanNonKey.Nav24hShowTreatments).collectAsStateWithLifecycle()
    val showIob by preferences.observe(BooleanNonKey.Nav24hShowIob).collectAsStateWithLifecycle()
    val showBasal by preferences.observe(BooleanNonKey.Nav24hShowBasal).collectAsStateWithLifecycle()
    // On the black background the frame and the current-time line have to be light in both themes, so they are not taken
    // from the theme either: in the light theme onSurface is nearly black and both lines disappeared.
    val frameColor = Color.White
    val nowColor = Color.White

    val rangeStart = derivedTimeRange?.first ?: return
    // The current time, not the end of the window the main graph uses. With predictions on, that window reaches hours into
    // the future, and the strip then ended well past now: the band stopped short of the right edge while the graphs were
    // still following the current time (2026-12-18, reported). The maxOf keeps the whole band in view when the main graph
    // is dragged forward into the forecast.
    val rangeEnd = maxOf(nowTimestamp, visibleRange?.second ?: nowTimestamp)
        .coerceAtMost(derivedTimeRange.second)
    if (rangeEnd <= rangeStart) return
    val span = (rangeEnd - rangeStart).toDouble()

    val pick by rememberUpdatedState(onPick)
    val currentSpan by rememberUpdatedState(span)

    Canvas(
        modifier = modifier
            .pointerInput(rangeStart) {
                awaitEachGesture {
                    val width = size.width.toFloat()
                    if (width <= 0f) return@awaitEachGesture
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = down.position
                    val gesture = DayNavGesture(viewConfiguration.touchSlop)
                    val spanAtDown = currentSpan
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val offset = change.position - start
                        when (gesture.action(offset.x, offset.y, change.pressed)) {
                            DayNavAction.Cancel -> break
                            DayNavAction.Wait -> continue
                            DayNavAction.Pick -> {
                                change.consume()
                                pick(xToTime(change.position.x, width, rangeStart, spanAtDown))
                            }
                        }
                        if (!change.pressed) break
                    }
                }
            }
            .fillMaxSize()
    ) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        // Glucose on top, the treatment markers under it, then the IOB and basal lines along the bottom. The shares below
        // are the old fixed 0.70 / 0.14 / 0.16 split (2026-12-30, per explicit request), but a layer that is switched off
        // gives its share to the rest instead of leaving a gap.
        val bgShare = if (showBg || showTarget) 0.70f else 0f
        val markerShare = if (showTreatments) 0.14f else 0f
        val lineShare = if (showIob || showBasal) 0.16f else 0f
        val shareTotal = (bgShare + markerShare + lineShare).takeIf { it > 0f } ?: 1f
        val bgBottom = height * (bgShare / shareTotal)
        val markerTop = bgBottom
        val markerBottom = markerTop + height * (markerShare / shareTotal)
        val iobTop = markerBottom

        fun x(timestamp: Long): Float = ((timestamp - rangeStart) / span).toFloat() * width

        // Glucose scale, the same rule as the main graph: the marks are included even when no reading reaches them.
        val values = bgReadings.map { it.value }
        val yMax = maxOf(values.maxOrNull() ?: chartConfig.highMark, chartConfig.highMark)
        val yMin = minOf(values.minOrNull() ?: chartConfig.lowMark, chartConfig.lowMark)
        val ySpan = (yMax - yMin).takeIf { it > 0.0 } ?: 1.0
        fun y(value: Double): Float = (bgBottom - ((value - yMin) / ySpan) * bgBottom).toFloat()

        // The black background, then the low and high marks as two faint lines in place of the old filled band
        drawRect(color = backgroundColor, topLeft = Offset(0f, 0f), size = Size(width, height))
        listOf(chartConfig.lowMark, chartConfig.highMark).forEach { mark ->
            val py = y(mark)
            drawLine(
                color = markColor.copy(alpha = 0.45f),
                start = Offset(0f, py),
                end = Offset(width, py),
                strokeWidth = 1.dp.toPx()
            )
        }

        // Target line, a step through the stored transition points
        val targets = if (!showTarget) emptyList() else targetData.targets.filter { it.timestamp in rangeStart..rangeEnd }
        if (targets.isNotEmpty()) {
            val path = Path()
            var started = false
            targets.forEachIndexed { index, point ->
                val px = x(point.timestamp)
                val py = y(point.value)
                if (!started) {
                    path.moveTo(px, py)
                    started = true
                } else {
                    path.lineTo(px, py)
                }
                val nextX = targets.getOrNull(index + 1)?.let { x(it.timestamp) } ?: width
                path.lineTo(nextX, py)
            }
            drawPath(path, color = targetColor, style = Stroke(width = 1.dp.toPx()))
        }

        // Glucose dots
        val dotRadius = 1.2.dp.toPx()
        if (showBg) bgReadings.forEach { reading ->
            if (reading.timestamp < rangeStart || reading.timestamp > rangeEnd) return@forEach
            val color = when (reading.range) {
                BgRange.HIGH -> highColor
                BgRange.LOW  -> lowColor
                else         -> inRangeColor
            }
            drawCircle(color = color, radius = dotRadius, center = Offset(x(reading.timestamp), y(reading.value)))
        }

        // Treatment markers, no labels: SMB a diamond, a bolus a triangle, carbs a dot
        val markerMid = (markerTop + markerBottom) / 2f
        val markerSize = (markerBottom - markerTop) * 0.4f
        if (showTreatments) treatments.boluses.forEach { bolus ->
            if (!bolus.isValid || bolus.timestamp < rangeStart || bolus.timestamp > rangeEnd) return@forEach
            val px = x(bolus.timestamp)
            if (bolus.bolusType == BolusType.SMB) drawDiamond(px, markerMid, markerSize * 0.8f, insulinColor)
            else drawTriangle(px, markerMid, markerSize, insulinColor)
        }
        if (showTreatments) treatments.carbs.forEach { carb ->
            if (!carb.isValid || carb.timestamp < rangeStart || carb.timestamp > rangeEnd) return@forEach
            drawCircle(color = carbsColor, radius = markerSize * 0.5f, center = Offset(x(carb.timestamp), markerMid))
        }

        // IOB line along the bottom, on its own scale around zero
        val iobPoints = if (!showIob) emptyList() else iobData.iob.filter { it.timestamp in rangeStart..rangeEnd }
        if (iobPoints.isNotEmpty()) {
            val iobHeight = height - iobTop
            val iobMax = maxOf(iobPoints.maxOf { it.value }, 0.0)
            val iobMin = minOf(iobPoints.minOf { it.value }, 0.0)
            val iobSpan = (iobMax - iobMin).takeIf { it > 0.0 } ?: 1.0
            val path = Path()
            iobPoints.forEachIndexed { index, point ->
                val px = x(point.timestamp)
                val py = (iobTop + iobHeight - ((point.value - iobMin) / iobSpan) * iobHeight).toFloat()
                if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, color = iobColor, style = Stroke(width = 1.dp.toPx()))
        }

        // 2026-12-30, per explicit request: the basal rate actually delivered, as a step line in the same bottom band as
        // IOB. Its own scale, so the shape reads on a strip this short even when the rate never gets near the maximum.
        val basalPoints = if (!showBasal) emptyList() else basalData.actualBasal.filter { it.timestamp in rangeStart..rangeEnd }
        if (basalPoints.isNotEmpty()) {
            val basalHeight = height - iobTop
            val basalTop = basalData.scaleTop.takeIf { it > 0.0 }
                ?: maxOf(basalPoints.maxOf { it.value }, basalData.maxBasal, 0.1)
            val path = Path()
            basalPoints.forEachIndexed { index, point ->
                val px = x(point.timestamp)
                val py = (iobTop + basalHeight - (point.value / basalTop).coerceIn(0.0, 1.0) * basalHeight).toFloat()
                if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
                // A basal rate holds until the next point, so the line steps rather than slopes.
                val nextX = basalPoints.getOrNull(index + 1)?.let { x(it.timestamp) } ?: width
                path.lineTo(nextX, py)
            }
            drawPath(path, color = basalColor, style = Stroke(width = 1.dp.toPx()))
        }

        // The current time
        val nowX = x(nowTimestamp)
        if (nowX in 0f..width) {
            drawLine(color = nowColor, start = Offset(nowX, 0f), end = Offset(nowX, height), strokeWidth = 1.dp.toPx())
        }

        // The part of the day the main graph is showing
        visibleRange?.let { (from, to) ->
            val left = x(from.coerceIn(rangeStart, rangeEnd))
            val right = x(to.coerceIn(rangeStart, rangeEnd))
            if (right > left) {
                drawRect(color = frameColor.copy(alpha = 0.18f), topLeft = Offset(left, 0f), size = Size(right - left, height))
                drawRect(
                    color = frameColor,
                    topLeft = Offset(left, 0f),
                    size = Size(right - left, height),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }
    }
}

/** Where on the strip a touch landed, as a time. */
private fun xToTime(x: Float, width: Float, rangeStart: Long, span: Double): Long =
    rangeStart + ((x.coerceIn(0f, width) / width).toDouble() * span).toLong()

private fun DrawScope.drawDiamond(centerX: Float, centerY: Float, half: Float, color: Color) {
    val path = Path().apply {
        moveTo(centerX, centerY - half)
        lineTo(centerX + half, centerY)
        lineTo(centerX, centerY + half)
        lineTo(centerX - half, centerY)
        close()
    }
    drawPath(path, color = color)
}

private fun DrawScope.drawTriangle(centerX: Float, centerY: Float, half: Float, color: Color) {
    val path = Path().apply {
        moveTo(centerX, centerY - half)
        lineTo(centerX + half, centerY + half)
        lineTo(centerX - half, centerY + half)
        close()
    }
    drawPath(path, color = color)
}

internal enum class DayNavAction { Wait, Pick, Cancel }

/** Only a released tap or a horizontal drag selects a time. Leave vertical movement to the page. */
internal class DayNavGesture(private val slop: Float) {
    private var direction = DayNavAction.Wait

    fun action(dx: Float, dy: Float, pressed: Boolean): DayNavAction {
        if (direction != DayNavAction.Wait) return direction
        // Use the same distance and direction test as the parent onScrollOrZoomGesture.
        direction = when {
            Offset(dx, dy).getDistance() > slop -> if (abs(dx) > abs(dy)) DayNavAction.Pick else DayNavAction.Cancel
            !pressed -> DayNavAction.Pick
            else -> DayNavAction.Wait
        }
        return direction
    }
}
