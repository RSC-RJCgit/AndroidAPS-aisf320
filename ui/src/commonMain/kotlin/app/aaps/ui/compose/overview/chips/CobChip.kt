package app.aaps.ui.compose.overview.chips

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MarqueeDefaults
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.stringResource

/**
 * @see CobChipPreview
 * @see CobChipZeroPreview
 * @see CobChipBlinkingPreview
 */
@Composable
internal fun CobChip(
    state: CobUiState,
    showIcon: Boolean = true,
    modifier: Modifier = Modifier,
    largeCarbSuggestion: Boolean = false,
    /** "slow absorption" under the value while [CobUiState.slowAbsorption]. Upstream (U) graph mode only (2026-12-11 merge). */
    showSlowAbsorption: Boolean = false
) {
    // When carbs are required, flash only the icon (attention cue) and let the text scroll
    // (basicMarquee) instead of wrapping — so the numbers stay crisp/readable while the icon blinks.
    // The scroll repeats for as long as carbs are required. With the default 3 runs it stops at the
    // start of the text, and the required amount at the end stays cut off (#5322). Without carbs
    // required the default stays, so a normal COB text that does not fit does not scroll forever.
    val marqueeIterations = if (state.carbsReq > 0) Int.MAX_VALUE else MarqueeDefaults.Iterations
    val iconAlphaModifier = if (state.carbsReq > 0) {
        val infiniteTransition = rememberInfiniteTransition(label = "cobBlink")
        val alphaState = infiniteTransition.animateFloat(
            initialValue = 1f,
            targetValue = 0.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 800),
                repeatMode = RepeatMode.Reverse
            ),
            label = "cobAlpha"
        )
        Modifier.graphicsLayer { alpha = alphaState.value }
    } else {
        Modifier
    }

    // Name the whole chip, not the icon. state.text is only a bare value like "45 g", which says
    // nothing about what it measures. It goes on the Surface because the icon is dropped when the
    // row is too narrow and no carbs are required (see IobCobChips) and the label would go with it.
    //
    // Only the noun belongs here, never the value - a description on a merging node is added
    // beside the children rather than replacing them, so repeating the value says it twice.
    // See ChipAnnouncementTest.
    val chipDescription = stringResource(CoreUiStrings.cob)
    // The large carb suggestion keeps its own size, 1.5625 x bodyMedium: still larger than chipValueTextStyle.
    val bodyStyle = MaterialTheme.typography.bodyMedium
    val textStyle = if (largeCarbSuggestion && state.carbsReq > 0) {
        bodyStyle.copy(fontSize = bodyStyle.fontSize * 1.5625f)
    } else chipValueTextStyle
    Surface(
        shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
        // A value, not a state: no fill, the icon carries the colour. See chipShade
        color = Color.Transparent,
        modifier = modifier
            .heightIn(min = AapsSpacing.chipHeight)
            // This chip has no onClick, so unlike its siblings it does not merge on its own.
            .semantics(mergeDescendants = true) { contentDescription = chipDescription }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = AapsSpacing.medium, vertical = AapsSpacing.small)
        ) {
            if (showIcon) {
                Icon(
                    imageVector = ElementType.COB.icon(),
                    // Decorative: the Surface above names the chip and carries the value.
                    contentDescription = null,
                    tint = ElementType.COB.color(),
                    modifier = Modifier
                        .size(AapsSpacing.chipIconSize)
                        .then(iconAlphaModifier)
                )
            }
            Column(modifier = Modifier.padding(start = if (showIcon) AapsSpacing.medium else 0.dp)) {
                Text(
                    text = state.text,
                    style = textStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = marqueeIterations)
                )
                if (showSlowAbsorption && state.slowAbsorption) {
                    Text(
                        text = stringResource(CoreUiStrings.cob_slow_absorption),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
