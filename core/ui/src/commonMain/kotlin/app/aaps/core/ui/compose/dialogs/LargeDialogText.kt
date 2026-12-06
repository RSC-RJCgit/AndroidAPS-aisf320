package app.aaps.core.ui.compose.dialogs

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle

/** How much larger a popup's text is in large mode, about titleMedium to titleLarge as on the chips. */
private const val LARGE_DIALOG_TEXT_SCALE = 1.3f

/**
 * 2026-12-06, per explicit request: the popups of the overview chips that grow in large mode (IOB, TBR, sensitivity, tier) show
 * large text too. [large] false draws [content] unchanged. A typography change, not a density one, so it reaches the dialog's
 * own window.
 */
@Composable
fun LargeDialogText(large: Boolean, content: @Composable () -> Unit) {
    if (!large) {
        content()
        return
    }
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme,
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography.scaled(LARGE_DIALOG_TEXT_SCALE),
        content = content
    )
}

private fun TextStyle.scaled(f: Float): TextStyle = copy(
    fontSize = if (fontSize.isSp) fontSize * f else fontSize,
    lineHeight = if (lineHeight.isSp) lineHeight * f else lineHeight
)

private fun Typography.scaled(f: Float): Typography = Typography(
    displayLarge = displayLarge.scaled(f), displayMedium = displayMedium.scaled(f), displaySmall = displaySmall.scaled(f),
    headlineLarge = headlineLarge.scaled(f), headlineMedium = headlineMedium.scaled(f), headlineSmall = headlineSmall.scaled(f),
    titleLarge = titleLarge.scaled(f), titleMedium = titleMedium.scaled(f), titleSmall = titleSmall.scaled(f),
    bodyLarge = bodyLarge.scaled(f), bodyMedium = bodyMedium.scaled(f), bodySmall = bodySmall.scaled(f),
    labelLarge = labelLarge.scaled(f), labelMedium = labelMedium.scaled(f), labelSmall = labelSmall.scaled(f)
)
