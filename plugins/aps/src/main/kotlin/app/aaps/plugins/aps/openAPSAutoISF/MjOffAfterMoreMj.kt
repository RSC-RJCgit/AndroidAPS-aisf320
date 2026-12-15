package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.math.roundToLong

/*
 * MJoff-3 (2026-12-15, per explicit request): MJ goes back to NOMJremains when MoreMJ set MJ3 (from NOMJremains) more than 6 and
 * at most 12 hours ago, BG did not go below 4.0 in the last 6 hours, and BG is over 6.5 now. Without it MJ3 from MoreMJ at 06:00
 * stayed until 12:00 with BG of 10.5 or more, or until midnight.
 */

private const val HOUR_MS = 3_600_000L

private fun shownMmol(mgdl: Double): Double = (mgdl / 18.0182 * 10.0).roundToLong() / 10.0

/** [low6hMgdl] is the lowest BG of the last 6 hours, null when there are no readings (then it is not safe, so false). */
internal fun mjOffAfterMoreMjDue(now: Long, moreMjMj3At: Long, low6hMgdl: Double?, bgMgdl: Double): Boolean {
    if (moreMjMj3At <= 0L) return false
    val age = now - moreMjMj3At
    if (age <= 6 * HOUR_MS || age > 12 * HOUR_MS) return false
    val low = low6hMgdl ?: return false
    if (shownMmol(low) < 4.0) return false
    return shownMmol(bgMgdl) > 6.5
}

/** 22:00 up to 06:00, the night of the evening and night rules. When MJ ends then, the running profile stays as it is. */
internal fun isMjNight(minuteOfDay: Int): Boolean = minuteOfDay >= 22 * 60 || minuteOfDay < 6 * 60
