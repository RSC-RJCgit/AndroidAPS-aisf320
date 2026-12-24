package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.interfaces.aps.configuredRoleRung

internal data class RoleNudge(
    val smbBaseline: Double,
    val mildRatio: Double,
)

// The Low profile for a 50% reduction. When the running profile sits on a Standard or Low rung, it is the Low rung of that
// same letter, so the reduction follows the tier you are running even if the saved roles lag behind. Otherwise it is Low current.
internal fun lowNameForRunning(running: String, standardRungs: List<String>, lowRungs: List<String>, lowCurrent: String): String {
    val index = ladderIndexOf(running, standardRungs).takeIf { it >= 0 } ?: ladderIndexOf(running, lowRungs)
    val rung = lowRungs.getOrNull(index)?.trim().orEmpty()
    return rung.ifBlank { lowCurrent }
}

// A hypo-driven drop to a lower tier is skipped when the event fell between 01:00 and 07:00,
// or when the 60 minute step count is over 1000.
internal fun hypoTierDropBlocked(eventMinuteOfDay: Int, steps60: Int): Boolean =
    steps60 > 1000 || inHypoIgnoreWindow(eventMinuteOfDay)

/** The day window of the tier B floor: 09:00 until 23:00 (2026-12-24, per explicit request). */
internal const val DAY_TIER_B_FLOOR_START_MINUTE = 9 * 60
internal const val DAY_TIER_B_FLOOR_END_MINUTE = 23 * 60

/** Glucose above which the floor goes on: 8.0 mmol/L. */
internal const val DAY_TIER_B_FLOOR_ON_MGDL = 144.1
/** The short delta the floor needs as well: 0.2 mmol/L. */
internal const val DAY_TIER_B_FLOOR_ON_SHORT_DELTA_MGDL = 3.6
/**
 * The long delta that puts the floor on by itself, with glucose over 8.0: 0.1 mmol/L (2026-12-24, per explicit request).
 * A slow rise that never reaches 0.2 on the short delta still holds glucose up, so it should hold the tier up too.
 */
internal const val DAY_TIER_B_FLOOR_ON_LONG_DELTA_MGDL = 1.8
/** Glucose under which the floor comes off again, before the day window ends: 7.5 mmol/L. */
internal const val DAY_TIER_B_FLOOR_OFF_MGDL = 135.1

internal fun inDayTierBFloorWindow(minuteOfDay: Int): Boolean =
    minuteOfDay in DAY_TIER_B_FLOOR_START_MINUTE until DAY_TIER_B_FLOOR_END_MINUTE

// Whether glucose and its trend, inside the day window, call for the tier B floor. The other guards
// (a recent low, a hypo alarm still unwinding, an MJ tier limit, the tier already being B or C) are checked by the caller.
//
// Two ways in, over 8.0 mmol/L either way (2026-12-24, per explicit request): a short delta of 0.2, or a long delta of 0.1
// while the short delta is not negative. The long delta averages over a longer run, so on its own it would also fire on a
// rise that has just turned over and is coming down again; the short delta test keeps the floor off while glucose falls.
internal fun dayTierBFloorDue(minuteOfDay: Int, bg: Double, shortDelta: Double, longDelta: Double): Boolean =
    inDayTierBFloorWindow(minuteOfDay) && bg > DAY_TIER_B_FLOOR_ON_MGDL &&
        (shortDelta >= DAY_TIER_B_FLOOR_ON_SHORT_DELTA_MGDL ||
            (longDelta >= DAY_TIER_B_FLOOR_ON_LONG_DELTA_MGDL && shortDelta >= 0.0))

// Whether a floor that is on has run its course: the day window has ended, or glucose has come back under 7.5 mmol/L.
internal fun dayTierBFloorOver(minuteOfDay: Int, bg: Double): Boolean =
    !inDayTierBFloorWindow(minuteOfDay) || bg < DAY_TIER_B_FLOOR_OFF_MGDL

/** The tier the floor sets: B, rung 1 of the shared role ladder. */
internal const val DAY_TIER_B_FLOOR_TIER_INDEX = 1

/**
 * Whether a floor that is on has to stand down, given the tier now in force. A tier moved since the floor set it -- by hand,
 * or by a hypo reset that drops every role to tier A, or raised further to tier C -- wins, and the floor lets its mark go
 * rather than writing a saved tier over a later decision made on better information.
 *
 * The caller asks this before the glucose and day-window gates, and must keep doing so (2026-12-24). With it behind those
 * gates, a floor whose tier had been taken from it stayed marked on for as long as glucose stayed high, so it could not go
 * on again: 24 Dec Live, the floor went on at 14:14 and Usual2forTH put the profile back 21 seconds later, after which
 * glucose sat above 8.0 for two and a half hours with no floor under it.
 */
internal fun dayTierBFloorStandsDown(liveTierIndex: Int): Boolean = liveTierIndex != DAY_TIER_B_FLOOR_TIER_INDEX

// Overnight lows are often sensor compression, so hypo events between 01:00 and 07:00 are ignored.
internal fun inHypoIgnoreWindow(minuteOfDay: Int): Boolean = minuteInWindow(minuteOfDay, 60, 7 * 60)

// Whether the name saved when Tier C switched on may be written back to a role.
// The live role must still hold the name Tier C gave it, so a later change is kept. A blank [tierCName]
// means Tier C left that role alone. The saved name must also still be a stored profile.
internal fun tierCRoleRestorable(saved: String, live: String, tierCName: String, savedInStore: Boolean): Boolean =
    saved.isNotBlank() && savedInStore && live == tierCName.ifBlank { saved }

// Which saved name in [rungs] matches [name]. Blank names do not match. -1 when none do.
internal fun ladderIndexOf(name: String, rungs: List<String>): Int {
    if (name.isBlank()) return -1
    return rungs.indexOfFirst { it.isNotBlank() && it == name }
}

// 0 is letter A. 1 is letter B or C. B and C share one band, so B to C does not nudge twice.
internal fun roleTierBandForIndex(index: Int): Int = if (index <= 0) 0 else 1

// The letter already stored on Standard Current and Low Current.
// A name that is not on its ladder is ignored. Both missing means letter A.
internal fun sharedRoleLadderIndex(standardName: String, lowName: String, standardRungs: List<String>, lowRungs: List<String>): Int {
    val standardIndex = ladderIndexOf(standardName, standardRungs)
    val lowIndex = ladderIndexOf(lowName, lowRungs)
    if (standardIndex < 0 && lowIndex < 0) return 0
    if (standardIndex < 0) return lowIndex
    if (lowIndex < 0) return standardIndex
    return maxOf(standardIndex, lowIndex)
}

// The letter in force. The running profile wins when its bare name is on a ladder,
// even when Low Current still points at an older name.
// -1 only when neither Current nor the running name is on a ladder.
internal fun sourceRoleRung(
    standardName: String,
    lowName: String,
    runningName: String,
    standardRungs: List<String>,
    lowRungs: List<String>,
): Int = configuredRoleRung(runningName, standardName, lowName, standardRungs, lowRungs)

internal fun runningOnLowLadder(runningName: String, lowCurrent: String, lowRungs: List<String>): Boolean {
    if (runningName.isBlank()) return false
    if (runningName == lowCurrent) return true
    return ladderIndexOf(runningName, lowRungs) >= 0
}

// The profile names for one letter. A blank ladder slot uses the fallback current name.
// Null when either side is still blank.
internal fun sharedRungNames(
    index: Int,
    lowRungs: List<String>,
    standardRungs: List<String>,
    lowCurrent: String,
    standardAnchor: String,
    standardCurrent: String,
): Pair<String, String>? {
    if (index !in lowRungs.indices || index !in standardRungs.indices) return null
    val low = lowRungs[index].ifBlank { lowCurrent }
    if (low.isBlank()) return null
    val standard = standardRungs[index].ifBlank { standardAnchor }.ifBlank { standardCurrent }
    if (standard.isBlank()) return null
    return low to standard
}

// Off the ladder, a step up starts at letter A. A step down stays off the ladder.
// On the ladder, the move stops at the first letter and the last letter.
internal fun ladderStepIndex(currentIndex: Int, ladderSize: Int, stepUp: Boolean): Int {
    if (currentIndex == -1) return if (stepUp) 0 else -1
    if (ladderSize <= 0) return -1
    return (currentIndex + if (stepUp) 1 else -1).coerceIn(0, ladderSize - 1)
}

/** Defaults of the SMB delivery baseline and the mild boost ratio. The automatic step down does not go below them. */
internal const val SMB_BASELINE_DEFAULT = 0.14
internal const val MILD_BOOST_DEFAULT = 0.20

// Moves the SMB baseline by 0.01 and the mild ratio by 0.25 when the band changes.
// A to B/C goes up. B/C to A goes down. The same band, including B to C, returns null.
// 2026-12-11, per explicit request: the step down stops at the defaults (0.14 / 0.20). A value already lower, set by hand,
// is not raised and not lowered further.
internal fun roleTierDeliveryNudge(previousBand: Int, newBand: Int, smbBaseline: Double, mildRatio: Double): RoleNudge? {
    if (previousBand == newBand) return null
    if (previousBand == 0 && newBand == 1) {
        return RoleNudge(
            smbBaseline = (smbBaseline + 0.01).coerceAtMost(0.5),
            mildRatio = (mildRatio + 0.25).coerceAtMost(1.0),
        )
    }
    if (previousBand == 1 && newBand == 0) {
        return RoleNudge(
            smbBaseline = (smbBaseline - 0.01).coerceAtLeast(minOf(smbBaseline, SMB_BASELINE_DEFAULT)),
            mildRatio = (mildRatio - 0.25).coerceAtLeast(minOf(mildRatio, MILD_BOOST_DEFAULT)),
        )
    }
    return null
}
