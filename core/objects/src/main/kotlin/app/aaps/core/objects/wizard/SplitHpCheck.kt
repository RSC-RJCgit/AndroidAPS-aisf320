package app.aaps.core.objects.wizard

import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.objects.extensions.round
import kotlin.math.roundToLong

enum class SplitHpCheck { Wait, Hold, Allow }

/** Follow-up carb doses need a recent HP1 prediction from the glucose sample. */
fun splitHpCheck(hpMilliMmol: Long, measuredAt: Long, now: Long): SplitHpCheck {
    if (measuredAt <= 0L || measuredAt > now || now - measuredAt > 300_000L) return SplitHpCheck.Wait
    return if (hpMilliMmol < 4_000L) SplitHpCheck.Hold else SplitHpCheck.Allow
}


/** Estimate HP1 from recent glucose and the active profile when AutoISF has no usable reading. */
internal fun localSplitHpCheck(
    glucoseStatusProvider: GlucoseStatusProvider,
    iobCobCalculator: IobCobCalculator,
    profile: Profile?,
    now: Long,
): SplitHpCheck {
    if (profile == null) return SplitHpCheck.Wait
    val glucose = glucoseStatusProvider.getGlucoseStatusData() ?: return SplitHpCheck.Wait
    if (glucose.date <= 0L || glucose.date > now || now - glucose.date > 300_000L) return SplitHpCheck.Wait
    val mmol = 18.0182
    val isf = (profile.getIsfMgdl("localSplitHpCheck") / mmol).takeIf { it.isFinite() && it > 0.0 }
        ?: return SplitHpCheck.Wait
    val ic = profile.getIc().takeIf { it.isFinite() && it > 0.0 } ?: return SplitHpCheck.Wait
    val iob = iobCobCalculator.calculateIobFromBolus().round().iob +
        iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round().basaliob
    val cob = iobCobCalculator.getCobInfo("localSplitHpCheck").displayCob ?: return SplitHpCheck.Wait
    val predicted = glucose.glucose / mmol - iob * isf +
        0.25 * (glucose.shortAvgDelta + glucose.delta) / mmol + cob * isf / ic
    if (!predicted.isFinite()) return SplitHpCheck.Wait
    return splitHpCheck((predicted * 1000.0).roundToLong(), glucose.date, now)
}

internal fun splitHpRisingFloor(glucoseMgdl: Double?, deltaMgdl: Double?, shortDeltaMgdl: Double?): Boolean =
    glucoseMgdl != null && deltaMgdl != null && shortDeltaMgdl != null &&
        glucoseMgdl >= 126.1 /* 7.0 mmol */ && deltaMgdl > 0.0 && shortDeltaMgdl > 0.0

/**
 * 2026-11-26, per explicit request: the insulinReq cap on carb-split and protein/fat parts is skipped while BG is 7.5 mmol or
 * more and a fresh HP1 is 6.0 mmol or more. 26 Nov Live: a 1.30 U carb split waited at BG 12.6-12.8 and HP1 8.3 because
 * insulinReq read 0 right after a 5.80 U bolus. Below the BG limit, HP1 under 6.0, or HP1 missing or stale, the cap stays.
 * 2026-11-27, per explicit request: BG 6.5 mmol or more (was 7.5), and the delayed bolus checks use it too.
 * 2026-12-18, per explicit request: from BG 7.0 mmol the HP1 limit drops to 5.0, because at that level the part is owed for
 * food already eaten and HP1 sits near the target by design. 18 Dec Live 23:53 and 00:53: fpu3 and fpu5 were capped to one
 * pump step at BG 6.9 and 7.4 with HP1 under 6.0, and BG went on from 6.7 to 8.2 by 02:50 on a target of 5.4.
 */
fun insReqCapWaived(glucoseMgdl: Double?, hpMilliMmol: Long, measuredAt: Long, now: Long): Boolean {
    if (glucoseMgdl == null || measuredAt <= 0L || measuredAt > now || now - measuredAt > 300_000L) return false
    if (glucoseMgdl >= 126.1 /* 7.0 mmol */ && hpMilliMmol >= 5_000L) return true
    return glucoseMgdl >= 117.1 /* 6.5 mmol */ && hpMilliMmol >= 6_000L
}

/**
 * 2026-11-27, per explicit request: the delayed bolus is given in full (no insulinReq cap) at the first check after the hypo
 * wait ends: BG 6.0 mmol or more, both deltas rising, and a fresh HP1 of 6.0 or more. 27 Nov Live: released at Db15 (12:44)
 * but 1.55 of 2.04 U came over 50 min, InsReq-capped to 0.06-0.2 U after the SMBs.
 */
fun delayedFullRelease(glucoseMgdl: Double?, deltaMgdl: Double?, shortDeltaMgdl: Double?, hpMilliMmol: Long, measuredAt: Long, now: Long): Boolean {
    if (glucoseMgdl == null || deltaMgdl == null || shortDeltaMgdl == null) return false
    if (measuredAt <= 0L || measuredAt > now || now - measuredAt > 300_000L) return false
    return glucoseMgdl >= 108.1 /* 6.0 mmol */ && deltaMgdl > 0.0 && shortDeltaMgdl > 0.0 && hpMilliMmol >= 6_000L
}

/**
 * 2026-11-27, per explicit request: a high fast rise (BG over 8.5 mmol, Delta >= +0.2 and SDelta >= +0.15 mmol per 5 min, the
 * loop's StepBrakesOff release) takes the steps cut off the delayed bolus, carb-split and protein/fat parts. 27 Nov Live 13:39:
 * fpu2 cut x0.25 for heavy activity at BG 12.4 and rising.
 */
fun followUpHighFastRise(glucoseMgdl: Double?, deltaMgdl: Double?, shortDeltaMgdl: Double?): Boolean =
    glucoseMgdl != null && deltaMgdl != null && shortDeltaMgdl != null &&
        glucoseMgdl > 153.1 /* 8.5 mmol */ && deltaMgdl >= 3.6 /* 0.2 mmol */ && shortDeltaMgdl >= 2.7 /* 0.15 mmol */

/**
 * 2026-11-29, per explicit request: a protein/fat part may also go while BG is over 8.0 mmol, Delta and SDelta are both above
 * -0.2 mmol per 5 min, and a fresh HP1 is 6.0 mmol or more. 29 Nov Live 22:35-22:45: fpu3 (0.25 U) was cancelled at BG
 * 9.9-10.1, Delta -0.03 to -0.16 and HP1 6.8, because the other rule needs both deltas above -0.05 mmol.
 */
fun fpuHighSlowFallAllows(glucoseMgdl: Double?, deltaMgdl: Double?, shortDeltaMgdl: Double?, hpMilliMmol: Long, measuredAt: Long, now: Long): Boolean {
    if (glucoseMgdl == null || deltaMgdl == null || shortDeltaMgdl == null) return false
    if (measuredAt <= 0L || measuredAt > now || now - measuredAt > 300_000L) return false
    return glucoseMgdl > 144.1 /* 8.0 mmol */ && deltaMgdl > -3.6 /* -0.2 mmol */ && shortDeltaMgdl > -3.6 /* -0.2 mmol */ &&
        hpMilliMmol >= 6_000L
}

/**
 * 2026-11-29, per explicit request: a protein/fat part keeps the insulinReq cap while Delta or SDelta is below zero, also when
 * [insReqCapWaived] would skip it. A part given while BG falls then never goes over what the loop asks for.
 * 2026-12-18, per explicit request: the floor is -0.10 mmol per 5 min, not zero, the same figure [fpuLowIobSlowFallAllows]
 * uses. A wobble of that size is sensor noise, not a fall. 18 Dec Live: fpu7 at SDelta -0.03 and fpu8 at SDelta -0.02, both
 * at BG 7.5 on a target of 5.4, were capped to 0.15 and 0.05 U.
 */
fun fpuCapWaiverAllowed(deltaMgdl: Double?, shortDeltaMgdl: Double?): Boolean =
    deltaMgdl != null && shortDeltaMgdl != null && deltaMgdl > -1.8 /* -0.10 mmol */ && shortDeltaMgdl > -1.8 /* -0.10 mmol */

/**
 * 2026-12-13, per explicit request: a protein/fat part may also go while BG is 6.0 mmol or more, Delta and SDelta are both
 * above -0.10 mmol per 5 min and IOB is under 1.0 U. 13 Dec Live 01:52-02:12: fpu6 (0.30 U) was cancelled at BG 6.4-6.7,
 * Delta -0.02 to -0.13 and IOB 0.2-0.4 U; BG then rose from 6.4 to 8.4 by 04:00. The insulinReq cap still decides how much.
 */
fun fpuLowIobSlowFallAllows(glucoseMgdl: Double?, deltaMgdl: Double?, shortDeltaMgdl: Double?, iob: Double?): Boolean {
    if (glucoseMgdl == null || deltaMgdl == null || shortDeltaMgdl == null || iob == null) return false
    return glucoseMgdl >= 108.0 /* 6.0 mmol */ && deltaMgdl > -1.8 /* -0.10 mmol */ && shortDeltaMgdl > -1.8 /* -0.10 mmol */ &&
        iob < FPU_LOW_IOB_U
}

/** Below this IOB, in U, a slowly falling BG of 6.0 mmol or more lets a protein/fat part go (see fpuLowIobSlowFallAllows). */
const val FPU_LOW_IOB_U = 1.0

/**
 * How much of a protein/fat part goes in at its own check, read from the glucose then (2026-12-31, per explicit request).
 *
 * Under 9.0 mmol/L only half the part goes in. The glucose checks above let a part go from 5.5 mmol while rising, so a part
 * can land well before the meal has shown itself. Half of it then waits instead of all of it going in.
 *
 * The held half is not dropped. It joins what the insulinReq cap holds back, so it is checked again in 10 minutes or carried
 * to the next part, the same way the walking cut has been held since 2026-11-28. A meal that does rise past 9.0 still gets
 * its units, one part later. A meal that never rises lets them run out at the end of the series, with the usual note.
 *
 * A missing reading leaves the part whole. The caller stops on a missing or stale reading of its own before reaching this,
 * so it is only called with a real one.
 */
fun fpuBelowNineFactor(glucoseMgdl: Double?): Double =
    if (glucoseMgdl != null && glucoseMgdl < 162.1 /* 9.0 mmol */) FPU_BELOW_NINE_SHARE else 1.0

/** The share of a protein/fat part that goes in while BG is under 9.0 mmol/L (see fpuBelowNineFactor). */
const val FPU_BELOW_NINE_SHARE = 0.5
