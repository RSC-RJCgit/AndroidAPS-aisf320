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

// The notes that change the MJ state (button, List 1 codes, MJ2old/MJ3old, MJoff, MoreMJ). "MJrec" and "MJtA" do not.
private val MJ_STATE_NOTES = setOf("MJ active", "NOMJremains", "MJ2", "MJ3", "MJ4", "MJs2", "MJs3", "MJsAc", "MJsNO", "MoreMJ", "MoreMJ2")

/**
 * 2026-12-15, per explicit request: when MJ3 runs but its start time is not saved (MoreMJ ran on an older build, 15 Dec 06:00),
 * the time of the newest MJ state note of [notes] (time, text) if that note is "MoreMJ". Null when a later note changed MJ.
 */
internal fun moreMjMj3AtFromNotes(notes: List<Pair<Long, String>>): Long? {
    val newest = notes.filter { (_, text) -> text.trim() in MJ_STATE_NOTES || text.trim().startsWith("MJoff-") }
        .maxByOrNull { it.first } ?: return null
    return if (newest.second.trim() == "MoreMJ") newest.first else null
}

/**
 * MoreMJ's MJ3 path needs a real low in the last 24 hours (2026-12-16, per explicit request): [low24hMgdl] (the lowest BG, null
 * when there are no readings) shown as 3.4 or lower. Before, any hypo alarm counted, also a silent fall prediction at night.
 */
internal fun moreMjLowSeen(low24hMgdl: Double?): Boolean = low24hMgdl != null && shownMmol(low24hMgdl) < 3.5
