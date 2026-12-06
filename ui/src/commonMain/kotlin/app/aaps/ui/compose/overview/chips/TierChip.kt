package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import app.aaps.core.keys.StringKey
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale

/**
 * Fork (2026-11-25, per explicit request): the coded tier of the running profile, right of the profile chip.
 * tAS / tBS / tCS = Standard tier A / B / C, tAL / tBL / tCL = Low tier A / B / C. A profile set in two tier roles shows
 * both (tAS·tCL). With no tier match: St100..St250 for a steroid role, S or L for the current Standard or Low role, and
 * otherwise the tier of the current Standard (or Low) role, as tA / tB / tC. A tap opens the coded profile roles list.
 */
@Composable
fun TierChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    Surface(
        onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() },
        shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier.heightIn(min = AapsSpacing.chipHeight * LocalAapsScale.current)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = AapsSpacing.medium)) {
            Text(
                text = label,
                style = chipValueTextStyle, // same size as the numbers beside the BG circle (2026-12-05)
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1
            )
        }
    }
}

private val tierChipRoles = listOf(
    "tAS" to StringKey.ApsAutoIsfStandard100ProfileName,
    "tBS" to StringKey.ApsAutoIsfStandard105ProfileName,
    "tCS" to StringKey.ApsAutoIsfStandard110ProfileName,
    "tAL" to StringKey.ApsAutoIsfLow70ProfileName,
    "tBL" to StringKey.ApsAutoIsfLow80ProfileName,
    "tCL" to StringKey.ApsAutoIsfLow90ProfileName,
)

private val steroidChipRoles = listOf(
    "St100" to StringKey.ApsAutoIsfSteroid100ProfileName,
    "St110" to StringKey.ApsAutoIsfSteroid110ProfileName,
    "St130" to StringKey.ApsAutoIsfSteroid130ProfileName,
    "St150" to StringKey.ApsAutoIsfSteroid150ProfileName,
    "St190" to StringKey.ApsAutoIsfSteroid190ProfileName,
    "St250" to StringKey.ApsAutoIsfSteroid250ProfileName,
    "St300" to StringKey.ApsAutoIsfSteroid300ProfileName,
)

/** Every role the chip reads, so the chip can refresh when one of them changes (2026-12-06). */
internal val tierChipRoleKeys: List<StringKey> = tierChipRoles.map { it.second } + steroidChipRoles.map { it.second } +
    listOf(StringKey.ApsAutoIsfStandardProfileName, StringKey.ApsAutoIsfLowProfileName)

/**
 * The [TierChip] text for [runningName] (the running profile without percent or time shift); empty hides the chip.
 * 2026-12-06, per explicit request: names match without spaces at the ends and without capitals, and a profile in no
 * role still shows the tier the current Standard role is at (tA / tB / tC), so the chip does not go missing.
 */
fun tierChipLabel(runningName: String, role: (StringKey) -> String): String {
    fun norm(name: String) = name.trim().lowercase()
    val running = norm(runningName)
    if (running.isEmpty()) return ""
    fun matches(key: StringKey) = norm(role(key)).let { it.isNotEmpty() && it == running }
    val tiers = tierChipRoles.filter { matches(it.second) }.map { it.first }
    if (tiers.isNotEmpty()) return tiers.joinToString("·")
    steroidChipRoles.firstOrNull { matches(it.second) }?.let { return it.first }
    if (matches(StringKey.ApsAutoIsfStandardProfileName)) return "S"
    if (matches(StringKey.ApsAutoIsfLowProfileName)) return "L"
    // In no role: the tier of the current Standard role, else of the current Low role
    fun tierOf(roleKey: StringKey): String? {
        val name = norm(role(roleKey))
        if (name.isEmpty()) return null
        return tierChipRoles.firstOrNull { norm(role(it.second)) == name }?.first?.take(2)
    }
    return tierOf(StringKey.ApsAutoIsfStandardProfileName) ?: tierOf(StringKey.ApsAutoIsfLowProfileName) ?: ""
}
