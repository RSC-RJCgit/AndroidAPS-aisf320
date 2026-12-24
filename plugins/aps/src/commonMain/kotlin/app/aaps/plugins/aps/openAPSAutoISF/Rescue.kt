package app.aaps.plugins.aps.openAPSAutoISF

// Glucose is at least 8.5 mmol and IOB is under 40% of max (and under 3.0 U). HP2 over 6.5 raises the SMB ratio,
// anything at or under 6.5 lowers the target instead. A missing prediction stays closed.
// [nightRising] is still passed but no longer lowers the bar (night 7.5 mmol bar withdrawn 2026-10-08).
// Never while BG is falling or while walking (2026-10-18), see [stuckHighBlockReason].
//
// 2026-12-25, per explicit request: the second test was "HP2 within 1.0 mmol of target", and anything between that
// and 6.5 fell through to no branch at all. With a 5.5 mmol target the two met at 6.5 and there was no gap, but the
// target is whatever an active temp target says, and the brake targets are 4.2 to 5.0. At 4.2 the gap ran from 5.2
// to 6.5, wider than the branch under it, so on a low brake target the rescue was mostly switched off - and a low
// brake target means another rule is already correcting a high. The target test only ever subtracted cases, never
// added one, so it is gone and the split is the single number it always was in practice.
internal enum class StuckHighBranch { RATIO, TARGET }

internal fun stuckHighBranch(
    ready: Boolean,
    bg: Double,
    iob: Double,
    maxIob: Double,
    hp: Double?,
    nightRising: Boolean = false,
    delta: Double = 1.0,
    shortDelta: Double = 0.0,
    steps5: Int = 0,
    steps30: Int = 0,
    steps60: Int = 0,
    homeRoutine: Boolean = true,
): StuckHighBranch? {
    // 2026-10-08: the night 7.5 mmol bar is withdrawn. A large SMB at BG 7.7 at 02:29 led to a hypo.
    val bar = 153.1
    if (!ready || hp == null || bg < bar) return null
    if (stuckHighBlockReason(iob, maxIob, delta, shortDelta, steps5, steps30, steps60, homeRoutine) != null) return null
    return if (hp > 6.5) StuckHighBranch.RATIO else StuckHighBranch.TARGET
}

/**
 * Why StuckHighRescue must not fire, or null when it may. 2026-10-18: 17 Oct Live it fired at 17:05 (IOB 3.13, S60 443) and
 * again at 17:38 (BG falling 0.58 mmol / 5 min, IOB 3.75, S60 581); IOB reached 4.8 and BG fell to 3.6 at 18:54 while walking.
 * - "iob": IOB at or above the smaller of 40% of max IOB and 3.0 U
 * - "fall": BG falling (delta not above 0, or short average delta below 0)
 * - "away": not Monday to Thursday, or not in the home time zone (2026-12-17, per explicit request, same as 3426, see
 *   HomeTimeZone.kt). This rescue is built on home routine, so a travel day or a weekend should not get it.
 * - "steps": walking, the same movement test as the PP weight revert (S5 > 20, S30 > 100 or S60 > 300)
 */
internal fun stuckHighBlockReason(
    iob: Double,
    maxIob: Double,
    delta: Double,
    shortDelta: Double,
    steps5: Int,
    steps30: Int,
    steps60: Int,
    homeRoutine: Boolean = true,
): String? = when {
    iob >= minOf(0.40 * maxIob, 3.0) -> "iob"
    delta <= 0.0 || shortDelta < 0.0 -> "fall"
    !homeRoutine                     -> "away"
    steps5 > 20 || steps30 > 100 || steps60 > 300 -> "steps"
    else -> null
}

/**
 * FallRescue (2026-10-18): a low TT (below 5.0 mmol, longer than 10 min, so not a short command TT) is still running while
 * BG falls at least 0.3 mmol / 5 min, IOB is 2.5 U or more and S30 is 150 or more. The caller replaces the TT with 6.5 mmol
 * for 60 min and alerts. 17 Oct Live this would have fired at about 17:30 (BG 9.4, IOB 4.2, S30 484), 85 min before the low.
 */
internal fun fallRescueDue(ttLowMgdl: Double?, ttDurationMs: Long, iob: Double, delta: Double, steps30: Int): Boolean =
    ttLowMgdl != null && ttLowMgdl < 90.0 /* 5.0 mmol */ && ttDurationMs > 10 * 60_000L &&
        iob >= 2.5 && delta <= -5.4 /* 0.3 mmol */ && steps30 >= 150

internal fun stuckHighRatio(current: Double, maxRatio: Double): Double = (current + 0.20).coerceAtMost(maxRatio)

internal fun poorResponseRatio(current: Double, maxRatio: Double): Double = (current + 0.05).coerceAtMost(maxRatio)

// 2.0 mmol under the current target, and never under 4.0 mmol.
internal fun rescueTargetMgdl(targetBg: Double): Double = (targetBg - 36.0).coerceAtLeast(72.1)

// Stage 1 is 6 to 8 minutes after the dose and a rise of 0.3 mmol. Stage 2 is 14 to 16 minutes and 0.5 mmol.
// Stage 1 wins when both could match. Returns 1, 2, or null.
internal fun poorResponseStage(
    minutesSinceDose: Double,
    riseMgdl: Double,
    stillRising: Boolean,
    noDecel: Boolean,
    iobRoom: Boolean,
    stage1Ready: Boolean,
    stage2Ready: Boolean,
): Int? {
    if (!iobRoom || !stillRising || !noDecel) return null
    if (minutesSinceDose in 6.0..8.0 && riseMgdl >= 5.4 && stage1Ready) return 1
    if (minutesSinceDose in 14.0..16.0 && riseMgdl >= 9.0 && stage2Ready) return 2
    return null
}

internal fun shouldLatchBigDose(smbDelivered: Double, recentBoost: Boolean): Boolean =
    smbDelivered >= 0.6 && recentBoost

internal data class UnexplainedHighState(val since: Long, val mealSeen: Boolean)

// Over 8.0 mmol starts the clock. Carbs or a recent UAM boost mark the stretch as explained.
// A reading at or under 8.0 mmol clears it.
//
// The mark goes again once nothing explains the high any more, and the clock restarts from that moment (2026-12-24), so
// the rule reads "2 hours of high with nothing explaining it". It used to hold for the whole stretch, which left the
// backstop shut for as long as glucose stayed over 8.0, however long ago the meal was. 24 Dec Live: a meal at 14:31 marked
// a stretch that ran to the end of the day, and glucose sat between 10.5 and 12.6 from 16:23 to 20:35 with no carbs on
// board at all, which is the case this rule exists for.
internal fun nextUnexplainedHigh(
    now: Long,
    highNow: Boolean,
    mealNow: Boolean,
    since: Long,
    mealSeen: Boolean,
): UnexplainedHighState {
    if (highNow) {
        if (since == 0L) return UnexplainedHighState(now, mealSeen = false)
        if (mealNow && !mealSeen) return UnexplainedHighState(since, mealSeen = true)
        if (!mealNow && mealSeen) return UnexplainedHighState(now, mealSeen = false)
        return UnexplainedHighState(since, mealSeen)
    }
    if (since != 0L) return UnexplainedHighState(0L, mealSeen = false)
    return UnexplainedHighState(since, mealSeen)
}

internal fun unexplainedHighIsSustained(now: Long, since: Long): Boolean =
    since != 0L && now - since >= 2 * 3_600_000L

// Block 1 is 01:00 until 06:00 and not on the Low name. The HnAM tag uses a tighter falling gate.
// Block 2 is 05:00 until 05:30. Returns the block name, or null.
internal fun offHighBlock(
    ready: Boolean,
    minuteOfDay: Int,
    bg: Double,
    delta: Double,
    shortDelta: Double,
    longDelta: Double,
    profilePercent: Int,
    onLowProfile: Boolean,
    ttActive: Boolean,
    steroidsOff: Boolean,
    nightHighTag: Boolean,
): String? {
    if (!ready || onLowProfile || ttActive || !steroidsOff) return null
    val block1 = if (nightHighTag) {
        minuteInWindow(minuteOfDay, 60, 6 * 60) && bg < 117.1 &&
            delta <= 0.0 && shortDelta <= 0.0 && longDelta <= 0.0 && profilePercent >= 100
    } else {
        minuteInWindow(minuteOfDay, 60, 6 * 60) && bg < 135.1 && delta <= -0.9 && profilePercent >= 100
    }
    val block2 = minuteInWindow(minuteOfDay, 5 * 60, 5 * 60 + 30) && bg <= 135.1 && profilePercent == 100
    return when {
        block1 -> "1"
        block2 -> "2"
        else -> null
    }
}

// From 22:00 until 06:00 the hypo prediction is not required.
// Earlier, a missing prediction stays open. A prediction under 5.0 mmol also opens it.
internal fun offHighShouldAct(minuteOfDay: Int, hp: Double?): Boolean =
    minuteInWindow(minuteOfDay, 22 * 60, 6 * 60) || hp == null || hp < 5.0

// 08:00 until 01:00. No temp target, and steroids off.
// The last meal event (carbs, or the last manual bolus while extended carbs are active) must be at least 40 minutes old.
// The caller sets 4.2 mmol for 5 minutes.
internal fun stuckRisingShouldRequest(
    ready: Boolean,
    minuteOfDay: Int,
    ttActive: Boolean,
    steroidsOff: Boolean,
    bg: Double,
    delta: Double,
    shortDelta: Double,
    longDelta: Double,
    cob: Double,
    iob: Double,
    steps60: Int,
    steps180: Int,
    mealAgeMinutes: Int,
    afterShower: Boolean = false,
): Boolean {
    // 2026-12-17, per explicit request (same as 3426): not just after a shower. Steam and warm skin make the sensor read a
    // rise that is not real, and the shower cap in DetermineBasalAutoISF only limits the SMB size, not this target.
    if (!ready || ttActive || !steroidsOff || afterShower) return false
    if (!minuteInWindow(minuteOfDay, 8 * 60, 60)) return false
    return slowRiseCriteriaMet(bg, delta, shortDelta, longDelta, cob, iob, steps60, steps180, mealAgeMinutes)
}

// 40 to 59 minutes after a meal event the wider delta bands are allowed as well as the gentle test.
// From 60 minutes on only the gentle test applies. (This replaced a delayed-bolus lookup on 2026-10-06.)
internal fun slowRiseWideBandsApply(mealAgeMinutes: Int): Boolean = mealAgeMinutes < 60

// Glucose 6.0 to 9.0 mmol, small carbs, IOB 0.4 to 6.0 (2026-12-17, per explicit request, same as 3426, was 0.8; over the 8
// mornings to 17 Dec the median morning IOB was 0.39 U, so 0.8 passed only 27% of loop runs and 0.4 passes 48%).
// The meal event must be at least 40 minutes old.
// Gentle test: all three deltas above 0 and under 0.15 mmol. Wide test: all three in one common band of
// 0.15-0.25, 0.20-0.30 or 0.25-0.35 mmol, only while the meal event is under 60 minutes old.
internal fun slowRiseCriteriaMet(
    bg: Double,
    delta: Double,
    shortDelta: Double,
    longDelta: Double,
    cob: Double,
    iob: Double,
    steps60: Int,
    steps180: Int,
    mealAgeMinutes: Int,
): Boolean {
    if (listOf(bg, delta, shortDelta, longDelta, cob, iob).any { !it.isFinite() }) return false
    if (bg !in (6.0 * 18.0)..(9.0 * 18.0) || cob !in 0.0..8.0 || iob !in 0.4..6.0) return false
    if (steps60 !in 0 until 600 || steps180 !in 0 until 1000) return false
    if (mealAgeMinutes < 40) return false
    val slowCeiling = 0.15 * 18.0
    if (delta > 0.0 && shortDelta >= 0.0 && longDelta >= -0.5 && listOf(delta, shortDelta, longDelta).all { it < slowCeiling }) return true
    if (!slowRiseWideBandsApply(mealAgeMinutes)) return false
    return listOf(0.15 to 0.25, 0.20 to 0.30, 0.25 to 0.35).any { (low, high) ->
        listOf(delta, shortDelta, longDelta).all { it >= low * 18.0 && it <= high * 18.0 }
    }
}
