package app.aaps.plugins.aps.openAPSAutoISF

/**
 * Steroid two-tier drop (2026-11-29, per explicit request). [ladder] is the Steroid tier profiles A-F in order (Steroid 100, 110,
 * 130, 150, 190, 250). Returns the profile two tiers below [running] (e.g. E Steroid190 -> C Steroid130; B and C both go to A), or
 * null when [running] is not on the ladder above A, or the target is blank or the same profile.
 */
internal fun steroidTwoTiersDown(running: String, ladder: List<String>): String? {
    if (running.isBlank()) return null
    val index = ladder.indexOf(running)
    if (index < 1) return null
    return ladder[(index - 2).coerceAtLeast(0)].trim().takeIf { it.isNotBlank() && it != running }
}

/** A new drop waits this long after the previous one, so one low episode does not drop the restored profile again. */
internal const val STEROID_DROP_REPEAT_MS = 3 * 3_600_000L
