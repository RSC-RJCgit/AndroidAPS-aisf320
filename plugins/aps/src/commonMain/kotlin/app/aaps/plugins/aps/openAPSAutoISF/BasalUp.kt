package app.aaps.plugins.aps.openAPSAutoISF

// True from [startMinute] until [endMinute]. An end that is earlier than the start wraps past midnight.
internal fun minuteInWindow(minuteOfDay: Int, startMinute: Int, endMinute: Int): Boolean {
    return if (startMinute <= endMinute) minuteOfDay in startMinute until endMinute
    else minuteOfDay >= startMinute || minuteOfDay < endMinute
}

// BasalUp. Glucose is stable or rising, outside a fresh-pod and high-step window,
// on a Low-family profile at 100%, from 07:00 until midnight.
// A pod age of 6 hours or less, or 72 hours or more, can open it. So can MJ3, no MJ left, or 12:00-18:00.
// Steps over 30 minutes above 600 still close it. Steps over 60 minutes above 1000 close it too,
// unless the shorter windows have already dropped (5 min at 0, 15 min at 30 or less, 30 min at 200 or less).
internal fun basalUpShouldFire(
    ready: Boolean,
    bg: Double,
    delta: Double,
    profilePercent: Int,
    minuteOfDay: Int,
    steps5: Int,
    steps15: Int,
    steps60: Int,
    steps30: Int,
    podHours: Double?,
    onLowFamily: Boolean,
    mj3: Boolean,
    noMjRemains: Boolean,
    steps180: Int = 0,
): Boolean {
    if (!ready || !onLowFamily || profilePercent != 100) return false
    if (bg < 81.1 || delta < 3.6) return false
    if (basalUpStepBrake(steps5, steps15, steps30, steps60, steps180)) return false
    if (!minuteInWindow(minuteOfDay, 7 * 60, 0)) return false
    return basalUpMjGateOpen(minuteOfDay, podHours, mj3, noMjRemains)
}

/** The MJ and pod condition: a pod age of 6 hours or less or 72 or more, no MJ left, MJ3, or 12:00-18:00. */
internal fun basalUpMjGateOpen(minuteOfDay: Int, podHours: Double?, mj3: Boolean, noMjRemains: Boolean): Boolean {
    val podOk = podHours != null && (podHours >= 72.0 || podHours <= 6.0)
    val afternoon = minuteInWindow(minuteOfDay, 12 * 60, 18 * 60)
    return podOk || noMjRemains || mj3 || afternoon
}

/**
 * True when BasalUp would have fired but only the MJ and pod condition stopped it. Every other test is open: ready, Low-family
 * profile at 100%, glucose and delta over the bars, steps brake open, and inside 07:00-00:00. Used for the overview alert.
 */
internal fun basalUpHeldByMjGate(
    ready: Boolean,
    bg: Double,
    delta: Double,
    profilePercent: Int,
    minuteOfDay: Int,
    steps5: Int,
    steps15: Int,
    steps60: Int,
    steps30: Int,
    podHours: Double?,
    onLowFamily: Boolean,
    mj3: Boolean,
    noMjRemains: Boolean,
    steps180: Int = 0,
): Boolean {
    if (!ready || !onLowFamily || profilePercent != 100) return false
    if (bg < 81.1 || delta < 3.6) return false
    if (basalUpStepBrake(steps5, steps15, steps30, steps60, steps180)) return false
    if (!minuteInWindow(minuteOfDay, 7 * 60, 0)) return false
    return !basalUpMjGateOpen(minuteOfDay, podHours, mj3, noMjRemains)
}

/** True when the step count should keep BasalUp closed. A quiet recent window ignores the 60 (and 180) minute count. */
internal fun basalUpStepBrake(steps5: Int, steps15: Int, steps30: Int, steps60: Int, steps180: Int = 0): Boolean {
    if (steps30 > 600) return true
    val recentDropped = steps5 <= 0 && steps15 <= 30 && steps30 <= 200
    if (recentDropped) return false
    // 2026-11-22, per explicit request: [steps180] of 1000 or more counts as high steps too (default 0 for the tests)
    return steps60 > 1000 || steps180 >= 1000
}

/**
 * "BsUpAM" (2026-12-03, per explicit request): a morning path of BasalUp, 08:00-12:00, for when only the MJ and pod condition
 * holds BasalUp back. 3 Dec Live: Low tier A from 07:11, glucose rising slowly 6.6 -> 8.0 after 08:00 on MJ2 with a 33 h pod,
 * so BasalUp could not open before 12:00. MJ2 follows a low (4.2 at 05:33 that day), so this path needs glucose 7.5 mmol/L or
 * more, a steady rise (delta and short delta 0.1 mmol/L or more), no glucose under 4.5 in the last 3 hours, and HP1 at or
 * above the current SMB target offset.
 * The steps brake and the rest are the same as BasalUp. [low3hMgdl] or [hp1] null (no data) keeps it closed.
 *
 * 2026-12-26, per explicit request: [targetBgOffsetMmol] replaces the fixed 6.0 mmol/L this gate used to need. The offset is
 * worked out every loop run and says where the loop is aiming, so the gate moves with it. It comes from the last run,
 * which is at most one cycle old; the offset only changes with the hour and the profile, so that is close enough. A value of
 * 0.0 or less means no run yet and keeps the gate closed.
 */
internal fun basalUpMorningShouldFire(
    ready: Boolean,
    bg: Double,
    delta: Double,
    shortDelta: Double,
    profilePercent: Int,
    minuteOfDay: Int,
    stepBrake: Boolean,
    onLowFamily: Boolean,
    mjGateOpen: Boolean,
    steroidsOff: Boolean,
    tempTargetSet: Boolean,
    low3hMgdl: Double?,
    hp1: Double?,
    targetBgOffsetMmol: Double,
): Boolean {
    if (!ready || mjGateOpen || !onLowFamily || profilePercent != 100) return false
    if (!minuteInWindow(minuteOfDay, 8 * 60, 12 * 60)) return false
    if (bg < 135.1 /* 7.5 mmol */ || delta < 1.8 /* 0.1 mmol */ || shortDelta < 1.8 /* 0.1 mmol */) return false
    if (stepBrake || !steroidsOff || tempTargetSet) return false
    if (low3hMgdl == null || low3hMgdl < 81.1 /* 4.5 mmol */) return false
    return hp1 != null && targetBgOffsetMmol > 0.0 && hp1 >= targetBgOffsetMmol
}
