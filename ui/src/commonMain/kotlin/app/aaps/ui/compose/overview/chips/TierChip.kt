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
import app.aaps.core.interfaces.aps.configuredProfileRole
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
    "tAS" to StringKey.ApsAutoIsfStandardTierAProfileName,
    "tBS" to StringKey.ApsAutoIsfStandardTierBProfileName,
    "tCS" to StringKey.ApsAutoIsfStandardTierCProfileName,
    "tAL" to StringKey.ApsAutoIsfLowTierAProfileName,
    "tBL" to StringKey.ApsAutoIsfLowTierBProfileName,
    "tCL" to StringKey.ApsAutoIsfLowTierCProfileName,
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
 * The tier a standing reduction would go back to, as "-A", "-B" or "-C", so the chip reads "tAL-B".
 *
 * 2026-12-23, per explicit request, to match 3426's chip. 3426 reads a saved role key; there is none here, because
 * `restorationProfileName` works the restore profile out again each time. So this follows the same route it does:
 * which ladder the running profile sits in, then that ladder's current role, then that role's tier. The ladders and
 * both role names are preferences the chip already reads, and `configuredProfileRole` is the loop's own matcher, so
 * this is the same answer rather than a second opinion.
 *
 * Empty when the running profile is in no ladder, when the role names no tier, or when no reduction is standing:
 * outside a reduction nothing is going to be restored, so a tier here would be a promise the loop has not made. The
 * loop also falls back to the running profile when the role names a profile that does not exist, and the running
 * profile's own tier is already the chip's main label, so nothing is added for that case either.
 */
fun restoreTierSuffix(runningName: String, reductionRuns: Boolean, role: (StringKey) -> String): String {
    if (!reductionRuns) return ""
    val running = runningName.trim()
    val standard = standardLadderKeys.map { role(it).trim() }
    val low = lowLadderKeys.map { role(it).trim() }
    val match = configuredProfileRole(running, standard, low) ?: return ""
    val restoreKey = if (match.low) StringKey.ApsAutoIsfLowProfileName else StringKey.ApsAutoIsfStandardProfileName
    val restoreName = role(restoreKey).trim()
    if (restoreName.isEmpty()) return ""
    val tier = tierChipRoles.firstOrNull { role(it.second).trim() == restoreName }?.first ?: return ""
    return "-${tier[1]}"
}

/** The two ladders, in rung order, as the loop builds them. */
private val standardLadderKeys = listOf(
    StringKey.ApsAutoIsfStandardTierAProfileName,
    StringKey.ApsAutoIsfStandardTierBProfileName,
    StringKey.ApsAutoIsfStandardTierCProfileName,
)
private val lowLadderKeys = listOf(
    StringKey.ApsAutoIsfLowTierAProfileName,
    StringKey.ApsAutoIsfLowTierBProfileName,
    StringKey.ApsAutoIsfLowTierCProfileName,
)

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
