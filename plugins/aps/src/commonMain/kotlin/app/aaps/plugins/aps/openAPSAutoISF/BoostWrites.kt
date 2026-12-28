package app.aaps.plugins.aps.openAPSAutoISF

/**
 * Settings a strong or mild boost raises.
 * A strong boost sets the IOB threshold to 71 and, unless [caution] is set, the profile percent to 110 for 2 minutes.
 * Both boosts raise the post-meal weight. Neither raises the acceleration weight.
 * The SMB delivery ratio is a separate number from [boostedDeliveryRatio].
 * A mild mark also starts a 2-minute 5.0 target when no temp target is already active.
 */
internal data class BoostRaise(
    val iobTh: Int?,
    val profilePercent: Int?,
    val profileMinutes: Int,
    val raisePpWeight: Boolean,
)

internal fun boostRaises(strong: Boolean, caution: Boolean): BoostRaise = if (strong) {
    BoostRaise(
        iobTh = 71,
        profilePercent = if (caution) null else 110,
        profileMinutes = 2,
        raisePpWeight = true,
    )
} else {
    BoostRaise(
        iobTh = null,
        profilePercent = null,
        profileMinutes = 0,
        raisePpWeight = true,
    )
}

/** A target is applied only when it sits above the baseline. A lower target would not be put back. */
internal fun raiseAbove(target: Int?, baseline: Int): Int? = target?.takeIf { it > baseline }

/**
 * SMB delivery ratio for a rise boost, from the mild base.
 * A strong rise adds 0.03, or 0.015 when [caution] is set.
 * A mild rise adds 0.15, or 0.075 when [caution] is set.
 * A mild failsafe passes [caution] false, so it keeps the full 0.15.
 * [activity] (see [activityFactor]) multiplies the increment.
 */
internal fun boostedDeliveryRatio(mildBase: Double, strong: Boolean, caution: Boolean, activity: Double = 1.0): Double {
    val increment = when {
        strong && caution -> 0.015
        strong -> 0.03
        caution -> 0.075
        else -> 0.15
    }
    return (mildBase + increment * activity).coerceIn(0.1, 1.0)
}

/**
 * Activity factor, added 2026-10-18 per explicit request: 0 when IOB is at or above 40% of max IOB, 0.5 while walking (the
 * same movement test as StuckHighRescue: S5 > 20, S30 > 100 or S60 > 300), 1 otherwise. It scales the Tier 3 UAM boost
 * scale, the UAM Tier3 pseudo-wizard FPU and BMild's ratio boost. 17 Oct Live: about 3 U went in between 17:00 and 17:15
 * while walking, and BG fell from 9.9 to 3.6.
 */
// 2026-11-24: [walkingScale] is the walking value (0.5, or 0.75 / 1.0 on a confirmed rise, see walkingRiseScale()).
internal fun activityFactor(iob: Double, maxIob: Double, steps5: Int, steps30: Int, steps60: Int, walkingScale: Double = 0.5): Double = when {
    // 2026-12-03: a small allowance, because 0.40 * 9.5 is 3.8000000000000003 in floating point, so IOB 3.8 was not counted
    iob >= 0.40 * maxIob - 1e-9 -> 0.0
    isWalking(steps5, steps30, steps60) -> walkingScale
    else -> 1.0
}

/** The walking test of [activityFactor], also used to halve the dura boost (`duraWalkingFactor`). */
internal fun isWalking(steps5: Int, steps30: Int, steps60: Int): Boolean = steps5 > 20 || steps30 > 100 || steps60 > 300

/** The careportal note for an activity factor below 1, or null at 1. */
internal fun activityFactorNote(factor: Double): String? = when {
    factor >= 1.0 -> null
    factor <= 0.0 -> "ActF0"
    else -> "ActF.5"
}

/**
 * The profile a timed percent goes on when the caller names none (2026-12-28, per explicit request): the profile switch that
 * was ASKED for, and the effective one only when nothing is waiting.
 *
 * [requestedName] comes from the newest profile switch, which is written at once. [effectiveName] comes from the effective
 * switch, which only catches up when the switch takes effect, so it still names the OLD profile for a moment after a switch.
 * A block that switches and then boosts read the effective name, so it wrote the old profile back at that percent and undid
 * its own switch: StuckHighRescue escalates both roles to Tier C and switches the running profile before its 130% for 30
 * minutes, and the pod change block switches to Standard before its 130% for 60 minutes.
 */
internal fun percentProfileName(requestedName: String?, effectiveName: String): String =
    requestedName?.trim()?.takeIf { it.isNotBlank() } ?: effectiveName
