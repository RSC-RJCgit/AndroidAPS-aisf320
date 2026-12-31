package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.math.floor

// Daytime only, 08:00 until 22:00. Raises the acceleration weight to its high value.
// Overnight back-off rules stay in force because this window does not cover them.
internal fun acceUpShouldFire(
    ready: Boolean,
    minuteOfDay: Int,
    acce: Double,
    bg: Double,
    profilePercent: Int,
    ttActive: Boolean,
    noMjRemains: Boolean,
    steroidsOn: Boolean,
): Boolean =
    ready && acce <= 0.5 && minuteInWindow(minuteOfDay, 8 * 60, 22 * 60) &&
        bg >= 108.1 && profilePercent == 100 && !ttActive && (noMjRemains || steroidsOn)

// Alert only. A fast rise with at least 1000 steps in the last hour, or (2026-11-22) in the last 3 hours. The caller logs it.
internal fun exerciseLimitShouldFire(ready: Boolean, bg: Double, delta: Double, steps60: Int, steps180: Int = 0): Boolean =
    ready && bg >= 126.1 && delta >= 7.2 && (steps60 >= 1000 || steps180 >= 1000)

// Midnight until 06:00. Lowers the IOB threshold to 22%, or 35% after sustained carbs.
// The acceleration cap stays 0.35 either way. Steps of 100 or more keep this closed.
// A value already at or under the cap is left alone.
// A fast rise, and either over 9.5 mmol/L or within 150 minutes of a bolus or a carb entry,
// is not pushed under the insulin already on board. The percent is then the smallest one
// whose unit limit sits strictly above that insulin.
// Fast means delta and short delta above 0.2 mmol/L, and long delta above 0.1 mmol/L.
internal data class NightCeiling(val iob: Int?, val acce: Double?)

internal fun nightRiseHoldsIobLimit(
    delta: Double,
    shortDelta: Double,
    longDelta: Double,
    bg: Double,
    bolusAgeMinutes: Int,
    carbAgeMinutes: Int?,
): Boolean {
    if (delta <= 0.2 * 18.0182) return false
    if (shortDelta <= 0.2 * 18.0182) return false
    if (longDelta <= 0.1 * 18.0182) return false
    val overNineFive = bg > 9.5 * 18.0182
    val recentBolus = bolusAgeMinutes < 150
    val recentCarbs = carbAgeMinutes != null && carbAgeMinutes < 150
    return overNineFive || recentBolus || recentCarbs
}

// Smallest whole percent whose unit value is strictly above [iob]. Null when that is impossible.
internal fun iobPercentStrictlyAbove(iob: Double, maxIob: Double, reduction: Double): Int? {
    if (iob <= 0.0 || maxIob <= 0.0 || reduction <= 0.0) return null
    val raw = iob * 100.0 / (maxIob * reduction)
    if (raw >= 100.0) return null
    return (floor(raw).toInt() + 1).coerceIn(1, 100)
}

internal fun nightIobCeiling(
    ready: Boolean,
    minuteOfDay: Int,
    steps60: Int,
    iobTh: Int,
    acce: Double,
    cobSustained: Boolean,
    holdAboveIob: Boolean = false,
    iob: Double = 0.0,
    maxIob: Double = 0.0,
    reduction: Double = 1.0,
    stuckHighOverBar: Boolean = false,
): NightCeiling? {
    if (!ready || steps60 >= 100 || !minuteInWindow(minuteOfDay, 0, 6 * 60)) return null
    // 2026-12-26, per explicit request: a confirmed stuck high relaxes the cap to the same 35 the sustained-COB case uses, and
    // no further. 26 Dec 01:00-02:25 on v3: glucose 10.3-10.8 mmol with insulinReq 0.5-1.1 U every cycle and IOB 2.17-2.30 U
    // against a 2.09 U ceiling, so every SMB was refused by about a tenth of a unit. The caller checks that the glucose is over
    // the bar now, not only that the latch is set, so the relaxation ends as the high does. The night of 6-7 August 2026 that
    // this ceiling exists for ran at 7.2-8.6 mmol with no latch, so it is untouched. The acce cap is never relaxed.
    val cap = if (cobSustained || stuckHighOverBar) 35 else 22
    val capUnits = if (maxIob > 0.0 && reduction > 0.0) cap / 100.0 * maxIob * reduction else Double.POSITIVE_INFINITY
    val raised = if (holdAboveIob && capUnits <= iob) iobPercentStrictlyAbove(iob, maxIob, reduction) else null
    val iobWrite = when {
        raised != null -> if (iobTh != raised) raised else null
        iobTh > cap -> cap
        else -> null
    }
    val lowerAcce = if (acce > 0.35) 0.35 else null
    if (iobWrite == null && lowerAcce == null) return null
    return NightCeiling(iobWrite, lowerAcce)
}

// 06:00 until 08:00, quiet, flat or falling, IOB threshold in the 17% to 39% band.
// The caller sets the threshold to 15% and the acceleration weight to 0.50, then switches to Low.
internal fun twilightTh15ShouldFire(
    ready: Boolean,
    minuteOfDay: Int,
    steps60: Int,
    bg: Double,
    ttActive: Boolean,
    iobTh: Int,
    steroidsOff: Boolean,
    delta: Double,
): Boolean =
    ready && minuteInWindow(minuteOfDay, 6 * 60, 8 * 60) && steps60 <= 10 &&
        bg <= 117.1 && !ttActive && iobTh > 16 && iobTh <= 39 && steroidsOff && delta <= 0.0

// 01:00 until 06:00. Fires when the IOB threshold is outside the 22% band.
// Writing 22 is what stops the next loop. The caller also sets acceleration to 0.35.
internal fun nightAcceShouldFire(
    ready: Boolean,
    minuteOfDay: Int,
    iobTh: Int,
    cob: Double,
    ttActive: Boolean,
    bg: Double,
    steroidsOff: Boolean,
    acce: Double,
): Boolean =
    ready && minuteInWindow(minuteOfDay, 60, 6 * 60) && (iobTh >= 23 || iobTh <= 21) &&
        cob <= 0.0 && !ttActive && bg <= 108.1 && steroidsOff && acce >= 0.08

// Three morning branches. All of them need steroids off. The caller sets acceleration 0.50 and IOB 16%.
// Block 3's second check (under 40) is already true when the threshold is 16. It is kept so the rule matches.
internal fun semiTwilightBlock(
    ready: Boolean,
    minuteOfDay: Int,
    steps180: Int,
    bg: Double,
    delta: Double,
    shortDelta: Double,
    longDelta: Double,
    ttActive: Boolean,
    iobTh: Int,
    acce: Double,
    steroidsOff: Boolean,
): String? {
    if (!ready || !steroidsOff) return null
    val block1 = minuteInWindow(minuteOfDay, 6 * 60, 9 * 60) && steps180 >= 10 && !ttActive && iobTh <= 15
    val block2 = minuteInWindow(minuteOfDay, 2 * 60, 9 * 60) && bg >= 180.2 && acce <= 0.025 && !ttActive
    val block3 = minuteInWindow(minuteOfDay, 6 * 60, 10 * 60 + 30) && bg >= 126.1 &&
        longDelta >= 0.0 && delta >= 1.8 && shortDelta >= 0.0 && iobTh == 16 && iobTh < 40
    return when {
        block1 -> "1"
        block2 -> "2"
        block3 -> "3"
        else -> null
    }
}

/**
 * A sustained overnight rise that has already passed the SMB offset target (2026-12-31, per explicit request).
 *
 * [nightRiseHoldsIobLimit] opens only when glucose is over 9.5 mmol/L or a meal event is under 150 minutes old.
 * Measured on the live phone on 31 December, the 02:00 rise ran from 5.3 to 8.6 mmol/L with no meal, so neither branch
 * opened. The ceiling held 22% of max IOB, which was 1.67 U, and the insulin on board sat pinned at 1.66 to 1.72 U
 * from 02:41 while the loop was still asking for more. The rise peaked at 8.64, short of the 9.5 bar.
 *
 * The offset target is the level an SMB has to clear before it is given at all, so glucose above it is already past
 * the point where the band holds dosing back. It follows the profile schedule and the time-of-day offset, so this
 * moves with them and does not need a second number kept in step.
 *
 * The delta bars are the same as [nightRiseHoldsIobLimit]. A [targetBgOffsetMgdl] of 0 means the offset is not known
 * yet, and then this never opens.
 */
internal fun nightRiseAboveOffsetTarget(
    delta: Double,
    shortDelta: Double,
    longDelta: Double,
    bg: Double,
    targetBgOffsetMgdl: Double,
): Boolean {
    if (delta <= 0.2 * 18.0182) return false
    if (shortDelta <= 0.2 * 18.0182) return false
    if (longDelta <= 0.1 * 18.0182) return false
    return targetBgOffsetMgdl > 0.0 && bg > targetBgOffsetMgdl
}

/**
 * True when a write that would raise iobTH must be skipped, because NightIobCeiling owns the window (2026-12-31, per explicit
 * request, same as 3426): 00:00 to 06:00, and not while the hour's step count says you are up and about (the same
 * `steps60 >= 100` that block stands down on).
 *
 * A boost used to raise iobTH to 70 and the night ceiling pulled it back in the same loop run. 3426 Live, 29 December 03:10
 * to 03:39: BMild fired three times and the night cap answered each one, nine notes in half an hour. The raise never reached
 * a dosing decision, because the APS calculation reads iobTH near the start of the run, before either write. So this changes
 * no insulin. It stops a write that was undone before anything could read it.
 */
internal fun iobThRaiseBlocked(level: Int, current: Int, minuteOfDay: Int, steps60: Int): Boolean =
    level > current && minuteInWindow(minuteOfDay, 0, 6 * 60) && steps60 < 100
