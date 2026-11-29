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

/** How long a Set50 from a Steroid tier profile may still be put back by Usual2forTH (the same 12 h as the Set50 restore). */
internal const val SET50_STEROID_RESUME_MAX_MS = 12 * 3_600_000L

/**
 * 2026-11-30, per explicit request: the Steroid tier profile a Set50 saved, while it still waits to come back. After a Set50 that
 * ends overnight (22:00-06:00) the end of the 50% stays on the profile two tiers lower, and Usual2forTH does not run while Steroids
 * is ON, so nothing put the saved profile back. Usual2forTH's blocks now do, as for a two-tier drop.
 *
 * Returns [saved] when [markAt] is under 12 h old, [saved] is on the [ladder] above A, and [running] is still the profile two tiers
 * lower that Set50 used. Null otherwise (also when someone has switched to another profile since).
 */
internal fun set50SteroidResume(saved: String, running: String, ladder: List<String>, markAt: Long, now: Long): String? {
    if (markAt <= 0L || markAt > now || now - markAt > SET50_STEROID_RESUME_MAX_MS) return null
    val name = saved.trim()
    if (ladder.indexOf(name) < 1) return null
    val dropped = steroidTwoTiersDown(name, ladder) ?: return null
    return name.takeIf { running.trim() == dropped }
}

/**
 * 2026-11-30, per explicit request: [name] is a Steroid tier B-G profile (Steroid 110-300) on the [ladder]. A switch to one of these
 * sets Steroids ON (30 Nov Live 21:31: Steroid190 chosen by hand left Steroids Off, so the night ran as if there were no steroid
 * course). Steroid100 (A) is not one: it is also the profile the steroid Off button goes to.
 */
internal fun steroidCourseProfile(name: String, ladder: List<String>): Boolean {
    val trimmed = name.trim()
    return trimmed.isNotBlank() && ladder.drop(1).any { it.trim() == trimmed }
}
