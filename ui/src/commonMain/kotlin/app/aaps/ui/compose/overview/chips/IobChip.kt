package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.stringResource

/**
 * The icon is a small IOB area with an arrow (2026-12-14, per explicit request, after upstream's insulin-now chip): it
 * shows which way the last loop run moves insulin, see [insulinDirection]. Faint when there is no change. It uses the
 * colour of the IOB prediction line.
 *
 * @see IobChipPreview
 * @see IobChipZeroPreview
 * @see IobChipLessPreview
 */
@Composable
internal fun IobChip(
    state: IobUiState,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onDoubleClick: () -> Unit = {},
    showIcon: Boolean = true,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    // Disable the clickable Surface's 48dp minimum interactive size so the chip keeps its
    // compact height and stays vertically aligned with the (non-clickable) CobChip.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        // Name the whole chip, not the icon. state.text is only a bare value like "1.20 U", so
        // without a noun a screen reader cannot tell it from a bolus. It goes on the Surface and
        // not on the Icon because the icon is dropped when the row is too narrow (see IobCobChips)
        // and the label would go with it.
        //
        // Only the noun belongs here, never the value. A contentDescription on a merging node does
        // NOT replace the children: SemanticsNode.emitFakeNodes inserts it as an extra child, so
        // the child Text is still read. Putting the value in both makes it announced twice.
        // Measured in ChipAnnouncementTest: the merged node keeps ContentDescription and Text side
        // by side, giving "IOB" then "1.20 U".
        val chipDescription = stringResource(CoreUiStrings.iob)
        val directionText = stringResource(state.direction.toDescription())
        val iconColor = AapsTheme.generalColors.iobPrediction
        Surface(
            shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
            // A value, not a state: no fill, the icon carries the colour. See chipShade
            color = Color.Transparent,
            modifier = modifier
                .heightIn(min = AapsSpacing.chipHeight)
                .combinedClickable(
                    onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() },
                    onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() },
                    onDoubleClick = onDoubleClick,
                )
                .semantics { contentDescription = chipDescription; stateDescription = directionText }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = AapsSpacing.medium, vertical = AapsSpacing.small)
            ) {
                if (showIcon) {
                    Icon(
                        imageVector = state.direction.icon(),
                        // Decorative: the Surface above names the chip and says the direction.
                        contentDescription = null,
                        tint = if (state.direction == InsulinDirection.NONE) iconColor.copy(alpha = IOB_DIRECTION_QUIET_ALPHA) else iconColor,
                        modifier = Modifier.size(AapsSpacing.chipIconSize)
                    )
                }
                Text(
                    text = state.text,
                    style = chipValueTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = if (showIcon) AapsSpacing.medium else 0.dp)
                )
            }
        }
    }
}
