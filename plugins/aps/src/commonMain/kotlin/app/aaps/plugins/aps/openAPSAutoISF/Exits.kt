package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.data.configuration.Constants
import kotlin.math.abs

private const val MMOL_TO_MGDL = Constants.MMOLL_TO_MGDL

// The 3426 app writes and reads coded targets at 18.0 mg/dL per mmol/L; this app's own constant is 18.01559. A coded TT from a
// 3426 client (or a KMP client, which sends at 18.0) therefore matched nothing here. Both scales are accepted (2026-10-08).
private const val MMOL_TO_MGDL_3426 = 18.0

/**
 * How long a reduction is left alone before the 5.7 exit may end it (2026-12-27, per explicit request). The same 15 minutes
 * the 3426 app uses. See [tt57FullExit] for the band where Set50 and this exit are both true.
 */
internal const val REDUCTION_END_GRACE_MINUTES = 15

internal fun ttNear(ttMgdl: Double, targetMmol: Double, toleranceMmol: Double): Boolean =
    abs(ttMgdl - targetMmol * MMOL_TO_MGDL) <= toleranceMmol * MMOL_TO_MGDL ||
        abs(ttMgdl - targetMmol * MMOL_TO_MGDL_3426) <= toleranceMmol * MMOL_TO_MGDL_3426

// The running profile is the safety name and the phone battery is back above 1%. Null is a battery level the phone has
// not reported yet (2026-10-28): it is not taken as "back above 1%".
internal fun batteryOver1ShouldFire(ready: Boolean, running: String, safetyName: String, batteryPercent: Int?): Boolean =
    ready && safetyName.isNotBlank() && running == safetyName && batteryPercent != null && batteryPercent > 1

// Full recovery from the 5.7 mmol temp target, or from a reduction below 100% with no temp target at all (2026-12-27, per
// explicit request). Set50 sets no temp target, so this exit used to return at once on every cycle of a Set50 night and not one
// of off1-off5 was ever read, while Usual2forTH, the 50%'s own reversion, is daytime only. These are the recovery tests the
// night needs, and a temp target is incidental to the question they ask. See the 3426 copy for the live case.
// [reducedPercent] is the percentage of a reduction that runs now, or null when none does. off2 is checked first.
// A missing UKF delta must be passed as -9999 so off3 stays closed.
// [reductionAgeMinutes] is how long that reduction has run, or null when none does: a reduction younger than
// REDUCTION_END_GRACE_MINUTES is left alone, because Set50 and this exit share a band of glucose and delta where both are
// true at the same reading. Set50 block 4 fires at 7.0 mmol or less with delta -0.20 or lower, off2 stands down at 6.0 or
// more with delta -0.25 or higher, so from 6.0 to 7.0 with a delta of -0.20 to -0.25 a 50% can be ended on the reading that
// started it. Live 27 Dec: Set50 at 23:02 (g=6.8 d=-0.23), off2 at 23:03.
//
// 2026-12-29, per explicit request: the exit asks two separate questions, and the reduction leg never reads the temp target.
// [ttEligible] is "a 5.7 mmol target runs that this exit may cancel". [reductionEligible] is "a reduction below 100% runs
// that is older than the grace and may be ended". Either one opens the exit. Before this a target at any other value closed
// the whole exit, so a reduction could not be ended while another target ran: on the night of 28-29 December a 6.8 mmol
// target was set at 00:41 for 150 minutes, which would have held the 50% until 03:11. Overnight this exit is the only thing
// that can end a reduction, because Usual2forTH stops at 20:00 and BasalUp does not start until 07:00. "No temp target" was
// never a test for ending a reduction; it belongs to the 5.7 reversal alone.
//
// The grace now guards the reduction leg at all times, not only with no temp target. It does not hold a young reduction that
// a 5.7 target has already opened the exit for, because the caller still writes the 100% switch on every fire. That needs the
// 50%'s own 5.7 target (see fiftyPcMakes57ShouldFire) to be up inside the first 15 minutes, and it is not quick: 28 Dec Live,
// Set50 at 21:36:48 and its target only at 22:59:44, 83 minutes later. Left as found rather than guarded for a case not yet seen.
internal fun tt57FullExit(
    ready: Boolean,
    ttMgdl: Double?,
    reducedPercent: Int?,
    reductionAgeMinutes: Int?,
    bg: Double,
    delta: Double,
    shortDelta: Double,
    longDelta: Double,
    iob: Double,
    cob: Double,
    ukfDelta5: Double,
    steps15: Int,
    steps30: Int,
    steps60: Int,
): String? {
    if (!ready) return null
    // The 5.7 target this exit may cancel. A target at any other value is simply not this exit's target: it leaves the
    // target leg shut and the reduction leg alone.
    val ttEligible = ttMgdl != null && ttNear(ttMgdl, 5.7, 0.1)
    // The reduction this exit may end. A reduction that has only just started is left alone (see the grace note above).
    val reductionEligible = reducedPercent != null && reductionAgeMinutes != null &&
        reductionAgeMinutes >= REDUCTION_END_GRACE_MINUTES
    if (!ttEligible && !reductionEligible) return null
    val off2 = bg >= 108.1 && delta >= -4.50 && shortDelta >= -4.50
    // 2026-11-22, per explicit request: floor 5.0 mmol (90.1, was 4.5). Live's 183 off3 resets since Aug: 136 at BG 4.5-5.0, after which
    // BG fell below 4.5 within an hour 12.5% of the time and Set50 fired again within 30 min 27 times (the overnight 50% <-> 100% flip-flop).
    val off3 = cob <= 4.0 && bg >= 90.1 && iob <= 0.8 && ukfDelta5 >= 1.8 && delta >= 1.8
    val off4 = bg >= 108.1 && delta >= 5.40 && shortDelta >= 3.60 && steps30 <= 300
    val off5 = bg > 108.1 && delta in 1.80..14.41 && shortDelta >= 1.80
    val off1 = bg <= 99.1 && delta in 9.01..14.41 && shortDelta in 0.90..14.41 && longDelta in 0.90..9.01 &&
        steps60 <= 500 && steps15 <= 100 && steps30 <= 200
    return when {
        off2 -> "off2"
        off3 -> "off3"
        off4 -> "off4"
        off5 -> "off5"
        off1 -> "off1"
        else -> null
    }
}

// Smaller exit from the same 5.7 mmol target. Cancels the target only.
// [mildConfirmed] is the mild-boost rise, recomputed while the target is still on.
internal fun tt57LightExit(
    ready: Boolean,
    ttMgdl: Double?,
    bg: Double,
    iob: Double,
    cob: Double,
    mildConfirmed: Boolean,
): String? {
    if (!ready || ttMgdl == null || !ttNear(ttMgdl, 5.7, 0.1)) return null
    val new2 = bg >= 147.7 && iob <= 1.6 && cob <= 4.0
    val new3 = bg >= 117.1 && iob <= 0.8 && cob <= 4.0
    return when {
        new2 -> "N2"
        new3 -> "N3"
        mildConfirmed -> "Mld"
        else -> null
    }
}

// Mild rise while a 5.7 mmol target is still on. The live mild gate itself stays closed until the target ends.
internal fun tt57MildConfirmed(
    boostOn: Boolean,
    minuteOfDay: Int,
    daytimeBypass: Boolean,
    bg: Double,
    delta: Double,
    rawDelta5: Double,
    rawDelta1: Double,
    iobChange5: Double,
    smbCount5: Int,
    onLowProfile: Boolean,
    /** True while an MJ cycle runs: every MJ state but NOMJremains, so MJ2 and MJ3 count (2026-12-31). */
    mjCycleOn: Boolean,
    readyBg3: Boolean,
    steps5: Int,
    steps30: Int,
    smbIntervalSec: Double,
    deliveryBaseline: Double,
): Boolean {
    if (!boostOn) return false
    val stackK = if (smbIntervalSec <= 70.0) 1.10 else 1.0
    val scale = deliveryBaseline / 0.17
    val rawFloor = bg < 162.1 || rawDelta1 >= 4.5 * stackK
    val suppressed = smbCount5 <= 1 && rawDelta5 >= 5.4 && rawDelta5 < 14.4 && rawDelta1 < 14.4
    val inWindow = minuteInWindow(minuteOfDay, 8 * 60 + 30, 24 * 60) || daytimeBypass
    return inWindow &&
        ((iobChange5 > 0.40 * stackK * scale && delta >= 5.4 * stackK) || suppressed) &&
        rawDelta5 >= 5.4 * stackK && rawDelta5 < 14.4 * stackK &&
        rawFloor && rawDelta1 < 14.4 * stackK &&
        !onLowProfile && !mjCycleOn && readyBg3 &&
        steps5 <= 20 && steps30 <= 100 &&
        !(bg < 135.1 && iobChange5 > 0.8)
}

// The 8.0 mmol hyp target. The match is 0.001 mg/dL, the same tight check as 3.2.1.
internal fun t80OffShouldFire(
    ready: Boolean,
    ttMgdl: Double?,
    bg: Double,
    delta: Double,
    steps5: Int,
    steps15: Int,
    steps30: Int,
    steps60: Int,
): Boolean {
    if (!ready || ttMgdl == null || abs(ttMgdl - 8.0 * MMOL_TO_MGDL) > 0.001) return false
    val stepsOk = steps60 <= 1500 && steps30 <= 300 && steps5 <= 50 && steps15 <= 500
    val riseOk = (bg >= 126.1 && delta >= 3.6) || (bg >= 117.1 && delta >= 5.4)
    return stepsOk && riseOk
}

// A temp target in the 6.5 to 7.6 mmol band. New1 wins over new2. The caller only cancels the target.
internal fun activityTtExit(ready: Boolean, ttMgdl: Double?, bg: Double, delta: Double, iob: Double, cob: Double): String? {
    if (!ready || ttMgdl == null) return null
    if (ttMgdl < 6.5 * MMOL_TO_MGDL || ttMgdl > 7.6 * MMOL_TO_MGDL) return null
    val new1 = delta >= 1.8 && bg >= 162.1 && cob >= 4.0 && iob <= 2.0
    val new2 = bg >= 144.1 && iob <= 0.8 && delta >= 0.0
    return when {
        new1 -> "1"
        new2 -> "2"
        else -> null
    }
}

// 10:00 until 22:00. Temp target at or under 4.4 mmol, carbs on board, rising, almost no IOB.
internal fun carbsStop1ShouldFire(
    ready: Boolean,
    ttMgdl: Double?,
    cob: Double,
    delta: Double,
    iob: Double,
    minuteOfDay: Int,
): Boolean = ready && ttMgdl != null && ttMgdl <= 79.3 && cob >= 10.0 && delta >= 3.6 && iob <= 0.3 &&
    minuteInWindow(minuteOfDay, 10 * 60, 22 * 60)

// Three ways to leave a carb temp target. Block 1 stays closed while the active target is the mild 5.0 mmol hold.
internal fun carbsStop57Block(
    ready: Boolean,
    ttMgdl: Double?,
    cob: Double,
    iob: Double,
    bg: Double,
    delta: Double,
    minutesSinceBolus: Int,
    ownMildTt: Boolean,
): String? {
    if (!ready || ttMgdl == null) return null
    val block1 = cob > 10.0 && ttMgdl <= 106.3 && ttMgdl >= 82.9 && iob >= 2.2 && bg >= 90.1 && delta >= 0.0 && !ownMildTt
    val block2 = cob > 10.0 && bg >= 90.1 && delta >= 0.9 && ttMgdl >= 111.7 && ttMgdl < 115.3 && iob <= 2.2
    val block3 = minutesSinceBolus <= 10 && ttMgdl >= 102.7 && ttMgdl <= 104.5 && bg >= 90.1 && delta >= 0.0
    return when {
        block1 -> "1"
        block2 -> "2"
        block3 -> "3"
        else -> null
    }
}

// Profile is 100%, no temp target, steroids off. Sets acceleration 0.50, Standard for 30 minutes, and IOB threshold 70.
internal fun carbsThOffBlock(
    ready: Boolean,
    profilePercent: Int,
    ttActive: Boolean,
    steroidsOff: Boolean,
    bg: Double,
    delta: Double,
    shortDelta: Double,
    acce: Double,
    iobTh: Int,
    minutesSinceBolus: Int,
): String? {
    if (!ready || profilePercent != 100 || ttActive || !steroidsOff) return null
    val block1 = shortDelta <= -1.8 && delta <= -1.8 && bg > 90.1 && bg <= 153.1 && minutesSinceBolus >= 80 &&
        (iobTh >= 71 || acce <= 0.03)
    val block2 = bg <= 198.2 && (acce <= 0.49 || acce >= 0.51) && iobTh >= 71 && iobTh <= 96 && bg >= 171.2
    return when {
        block1 -> "1"
        block2 -> "2"
        else -> null
    }
}
