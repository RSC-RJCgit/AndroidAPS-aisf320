package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.math.roundToInt

// 2026-12-31, per explicit request (same as 3426): the one-shot test states MJ5 and MJ6 are gone, with the blocks that
// cleared each of them. Every MJ state but NOMJremains is now a real one, so a gate can read `!NOMJremains`.
//
// 2027-01-01, per explicit request (same as 3426): MJ4 is back, as the fourth day of the cycle rather than a test state,
// and nothing clears a leftover state any more. MJ5 and MJ6 are never set, by code or by hand, so there was nothing left
// for the clearing block to find.

/**
 * Leaves MJ3 or MJ4. Block 1 is 12:00 until 21:04 when glucose is at least 10.5 mmol, from either state. Block 2 is
 * midnight until 00:30, from MJ4 only. Block 3 is the MoreMJ rule, from MJ3 only. Returns the block name, or null.
 *
 * 2027-01-01, per explicit request (same as 3426): MJ4 now sits between MJ3 and the end of the cycle, which the two timed
 * blocks had to be told apart for.
 *  - Block 1 still fires from MJ3, so a cycle that has already run high enough in the day ends on day 3 as it did before,
 *    and the MJ4 day only happens when the cycle was still running at midnight.
 *  - Block 2 had to move to MJ4 and lose the second half of its window. Reading MJ3 over 00:00-01:00, it ended the cycle
 *    at 00:00 on day 4, half an hour before [mj4OldShouldFire] could set MJ4, so the MJ4 day could never have happened.
 *    Reading MJ4 over the same window is no better: MJ4 is set at 00:35 and this block, still open, would clear it in the
 *    same loop run. Closing at 00:30, before MJ4's own window opens, keeps the two apart, and MJ4 then ends at the NEXT
 *    midnight.
 *  - Block 3 stays on MJ3. It is about an MJ3 that MoreMJ set, which the caller's stored time records, so it has no
 *    meaning for MJ4.
 */
internal fun mjOffBlock(
    ready: Boolean,
    mj3: Boolean,
    minuteOfDay: Int,
    bg: Double,
    afterMoreMj: Boolean = false,
    mj4: Boolean = false,
): String? {
    if (!ready || (!mj3 && !mj4)) return null
    val daytime = minuteInWindow(minuteOfDay, 12 * 60, 21 * 60 + 4) && bg >= 189.2
    val midnight = mj4 && minuteInWindow(minuteOfDay, 0, 30)
    return when {
        daytime -> "1"
        midnight -> "2"
        afterMoreMj && !mj4 -> "3"
        else -> null
    }
}

// Block 3 (2026-12-15, per explicit request, same as 3426): MoreMJ set MJ3 (from NOMJremains) more than 6 and at most 12 hours
// ago, BG did not go below 4.0 in the last 6 hours ([low6hMgdl], null = no readings = not safe), and BG is over 6.5 now.
internal fun mjOffAfterMoreMjDue(now: Long, moreMjMj3At: Long, low6hMgdl: Double?, bgMgdl: Double): Boolean {
    if (moreMjMj3At <= 0L) return false
    val age = now - moreMjMj3At
    if (age <= 6 * 3_600_000L || age > 12 * 3_600_000L) return false
    val low = low6hMgdl ?: return false
    if (shownMmol(low) < 4.0) return false
    return shownMmol(bgMgdl) > 6.5
}

private fun shownMmol(mgdl: Double): Double = (mgdl / 18.0182 * 10.0).roundToInt() / 10.0

// 22:00 up to 06:00, the night of the evening and night rules. When MJ ends then, the running profile stays as it is.
internal fun isMjNight(minuteOfDay: Int): Boolean = minuteOfDay >= 22 * 60 || minuteOfDay < 6 * 60

// Advances MJ from "MJ active" to MJ2 between 02:10 and 03:10.
internal fun mj2OldShouldFire(ready: Boolean, mjActive: Boolean, minuteOfDay: Int): Boolean =
    ready && mjActive && minuteInWindow(minuteOfDay, 2 * 60 + 10, 3 * 60 + 10)

// Advances MJ from MJ2 to MJ3 between 01:05 and 02:05.
internal fun mj3OldShouldFire(ready: Boolean, mj2: Boolean, minuteOfDay: Int): Boolean =
    ready && mj2 && minuteInWindow(minuteOfDay, 1 * 60 + 5, 2 * 60 + 5)

/**
 * Advances MJ from MJ3 to MJ4 between 00:35 and 00:45, the fourth day of the cycle (2027-01-01, per explicit request,
 * same as 3426).
 *
 * MJ4 carries MJ3's behaviour for one more day. Every gate that asks whether a cycle is running reads "any state but
 * NOMJremains", so MJ4 is in that window with nothing to add. The narrow gates stay as they are: the Standard tier A hold
 * is "MJ active" and "MJ2" only, so MJ4 gives the role back exactly as MJ3 does.
 */
internal fun mj4OldShouldFire(ready: Boolean, mj3: Boolean, minuteOfDay: Int): Boolean =
    ready && mj3 && minuteInWindow(minuteOfDay, 0 * 60 + 35, 0 * 60 + 45)

// True when the low-profile switch should run. The accel weight and IOB threshold still change
// when this is false, as long as [mjRecentShouldTune] is true.
internal fun mjRecentShouldSwitchLow(
    tune: Boolean,
    minuteOfDay: Int,
    hp: Double?,
    rescueActive: Boolean,
): Boolean = tune && !rescueActive && (minuteInWindow(minuteOfDay, 22 * 60, 6 * 60) || (hp != null && hp < 5.0))

// Night window 00:00 until 08:00, profile 100%, no temp target, MJ cycle on, cannula under 72 hours.
internal fun mjRecentShouldTune(
    ready: Boolean,
    steroidsOff: Boolean,
    mjCycleOn: Boolean,
    ttActive: Boolean,
    profilePercent: Int,
    minuteOfDay: Int,
    bg: Double,
    delta: Double,
    cannulaHours: Double?,
): Boolean {
    if (!ready || !steroidsOff || !mjCycleOn || ttActive || profilePercent != 100) return false
    if (!minuteInWindow(minuteOfDay, 0, 8 * 60)) return false
    val hours = cannulaHours ?: return false
    if (hours >= 72.0) return false
    return bg <= 144.1 || delta <= 1.8
}

// Returns "MJ2" for the hypo-alarm path, "MJ3" when there has been no raw high in 48 hours.
// The hypo path wins when both match. Closed from midnight until 06:00.
// [mjOffReady] is false for 65 minutes after MJoff.
// 2026-12-16, per explicit request (same as 3426): the MJ3 path needs a real low, BG under 3.5 in the last 24 hours
// ([realLowWithin24h], see [moreMjLowSeen]), not any hypo alarm. 3426 Live 15 Dec: a silent night alarm at 23:52 (BG 4.5, raw 3.3,
// a fall prediction) set MJ3 at 23:53 and again at 06:00.
// 2026-10-21, per explicit request: the MJ3 path also needs a hypo alarm in the last 24 hours and
// very few steps (under 50 in 60 minutes, under 500 in 180). Without them it set MJ3 at 06:00 every day: MJoff puts MJ back
// to NOMJremains at 00:00-01:00, and "no high in 48 hours" alone was nearly always true.
internal fun moreMjTarget(
    ready: Boolean,
    mjOffReady: Boolean,
    minuteOfDay: Int,
    acceWeight: Double,
    steps180: Int,
    steps60: Int,
    noMjRemains: Boolean,
    bg: Double,
    profilePercent: Int,
    cob: Double,
    minutesSinceBolus: Int,
    alarmRecent: Boolean,
    iob: Double,
    noRecentHigh: Boolean,
    realLowWithin24h: Boolean,
): String? {
    if (!ready || !mjOffReady || !minuteInWindow(minuteOfDay, 6 * 60, 24 * 60)) return null
    val hypo = acceWeight <= 0.11 &&
        steps180 <= 400 &&
        steps60 <= 200 &&
        noMjRemains &&
        minuteInWindow(minuteOfDay, 10 * 60 + 30, 22 * 60) &&
        bg < 99.1 &&
        profilePercent == 50 &&
        cob <= 0.0 &&
        minutesSinceBolus > 210 &&
        alarmRecent &&
        iob >= 0.2
    if (hypo) return "MJ2"
    if (noRecentHigh && noMjRemains && realLowWithin24h && steps60 < 50 && steps180 < 500) return "MJ3"
    return null
}

// The next Standard/Low letter, or null when the morning step does not run.
// [hp] is null when the raw 5 minute change is missing. High needs glucose above 5.0 for 8 hours.
// Normal needs glucose between 4.5 and 7.0 for 8 hours, and an MJ cycle that is still on.
internal fun morningRoleIndex(
    ready: Boolean,
    steroidsOff: Boolean,
    minuteOfDay: Int,
    hp: Double?,
    mjKnown: Boolean,
    noMjRemains: Boolean,
    recentBgHigh: Boolean,
    recentBgNormal: Boolean,
    sourceIndex: Int,
    ladderSize: Int,
): Int? {
    if (!ready || !steroidsOff || !minuteInWindow(minuteOfDay, 3 * 60, 7 * 60)) return null
    val high = hp != null && hp > 6.0 && mjKnown && noMjRemains && recentBgHigh
    val normal = hp != null && hp < 5.0 && mjKnown && !noMjRemains && recentBgNormal
    if (!high && !normal) return null
    val index = if (sourceIndex < 0) {
        if (high) 0 else -1
    } else {
        ladderStepIndex(sourceIndex, ladderSize, high)
    }
    return index.takeIf { it >= 0 }
}

// Eight hours of glucose stay inside the bounds. A gap over 2 hours, a stale newest reading,
// or less than 60% of the minutes present keeps this closed. Bounds are exclusive.
internal fun recentBgStaysInRange(
    now: Long,
    hours: Int,
    samples: List<Pair<Long, Double>>,
    minMgdl: Double?,
    maxMgdl: Double?,
): Boolean {
    if (hours <= 0) return false
    val windowStart = now - hours * 3_600_000L
    val sorted = samples.filter { it.first in windowStart..now }.sortedBy { it.first }
    if (sorted.isEmpty()) return false
    val coveredMinutes = sorted.map { it.first / 60_000L }.distinct().count()
    if (coveredMinutes < (hours * 60 * 0.60).roundToInt()) return false
    if (sorted.last().first < now - 10 * 60_000L) return false
    if (sorted.first().first - windowStart > 120 * 60_000L) return false
    if (sorted.zipWithNext().any { (older, newer) -> newer.first - older.first > 120 * 60_000L }) return false
    return sorted.all { (_, value) ->
        (minMgdl == null || value > minMgdl) && (maxMgdl == null || value < maxMgdl)
    }
}

/** A real low for MoreMJ: [low24hMgdl], the lowest BG of the last 24 hours (null = no readings), shown as 3.4 or lower. */
internal fun moreMjLowSeen(low24hMgdl: Double?): Boolean = low24hMgdl != null && shownMmol(low24hMgdl) < 3.5
