package app.aaps.core.ui.compose.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Icon for very fast carbs.
 * A tumbler with a straw and a drink line: juice, a soft drink, glucose tablets.
 *
 * @see IcFastCarbsIconPreview
 */
val IcFastCarbs: ImageVector by lazy {
    ImageVector.Builder(
        name = "IcFastCarbs",
        defaultWidth = 48.dp,
        defaultHeight = 48.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.0f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // Glass, a little narrower at the base
            moveTo(7.2f, 6.4f)
            lineTo(16.8f, 6.4f)
            lineTo(15.2f, 20.4f)
            lineTo(8.8f, 20.4f)
            close()
            // Drink line
            moveTo(7.8f, 11.2f)
            lineTo(16.2f, 11.2f)
            // Straw
            moveTo(13.2f, 6.4f)
            lineTo(18f, 2.8f)
        }
    }.build()
}
