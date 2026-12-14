package app.aaps.plugins.aps.openAPSAutoISF

/** Low ladder rung the night floor switches to: Low tier C (Profile90). */
internal const val NIGHT_LOW_FLOOR_RUNG = 2

/** The night floor ends at 06:00 (minute of the day). */
internal const val NIGHT_LOW_FLOOR_END_MINUTE = 6 * 60

/** The night floor runs at least this long before a Dev at or under 0 can end it early. */
internal const val NIGHT_LOW_FLOOR_MIN_MINUTES = 30

/**
 * 2026-12-13, per explicit request: from 00:00 up to 06:00, while the loop's deviation (Dev) is positive, the running
 * profile is not lower than Low tier C (Profile90). 13 Dec Live: Profile70 and Profile80 ran all night, Dev stayed
 * +0.2 to +3.6, the loop gave 5.45 U against 3.26 U of profile basal and BG still sat at 6.5-7.1.
 *
 * 2026-12-14, per explicit request: one switch up to 06:00 instead of a new 30-min switch every half hour. 14 Dec Live:
 * twelve 30-min switches from 00:02 to 06:00, and each one moved the tier roles and MildBst (0.20 / 0.45). The switch
 * ends early by [nightFloorShouldEnd].
 *
 * Returns the minutes for a timed switch to Low tier C, or null when the floor does not apply. It only lifts a plain
 * permanent 100% Low tier A or B profile (no Set50 block or other timed or percent switch is replaced), and not after
 * a BG under 4.5 mmol in the last hour.
 */
internal fun nightLowFloorMinutes(
    minuteOfDay: Int, deviationMgdl: Double?, runningLowRung: Int, plainPermanent100: Boolean, noRecentLow: Boolean
): Int? {
    if (minuteOfDay !in 0 until NIGHT_LOW_FLOOR_END_MINUTE) return null
    if (deviationMgdl == null || deviationMgdl <= 0.0) return null
    if (runningLowRung !in 0 until NIGHT_LOW_FLOOR_RUNG) return null
    if (!plainPermanent100 || !noRecentLow) return null
    return (NIGHT_LOW_FLOOR_END_MINUTE - minuteOfDay).coerceAtLeast(5)
}

/**
 * 2026-12-14, per explicit request: whether the night floor switch ends before 06:00. At once on a BG under 4.5 mmol or
 * the hypo-alarm revert. After [NIGHT_LOW_FLOOR_MIN_MINUTES], also when Dev is 0 or lower (the 30-min switches used to
 * stop this way, by running out).
 */
internal fun nightFloorShouldEnd(minutesRunning: Long, deviationMgdl: Double?, bgMgdl: Double, hypoRevert: Boolean): Boolean {
    if (bgMgdl < 81.1 /* 4.5 mmol */ || hypoRevert) return true
    return minutesRunning >= NIGHT_LOW_FLOOR_MIN_MINUTES && deviationMgdl != null && deviationMgdl <= 0.0
}

/**
 * 2026-12-14, per explicit request: the profile name the tier rules use. While the night floor switch runs, that is the
 * Low profile it replaced, so the switch does not move the tier roles (and MildBst with them), and the morning step,
 * Set50 and the other tier rules work from the real tier. 14 Dec: the morning step fired at 06:06, five minutes after
 * the floor; inside a floor switch it would have read tier C.
 */
internal fun nightFloorRoleName(running: String, floorTarget: String, floorFrom: String, floorUntilMs: Long, nowMs: Long): String =
    if (floorFrom.isNotBlank() && floorTarget.isNotBlank() && running == floorTarget && nowMs < floorUntilMs) floorFrom else running

/**
 * 2026-12-15, per explicit request: whether the night floor record (the profile it replaced and its end time) can be
 * cleared. Only once its end time has passed. 15 Dec Live: at 03:42 HnAM put Profile110 on top of the floor for 30 min.
 * The floor saw "not my profile" and cleared its record, so when Profile90 came back at 04:12 nothing ended it early:
 * it ran to 06:00 while BG fell from 6.8 to 4.9 with Dev negative, with neutral 0.6 U/h temps at 05:14 and 06:02.
 */
internal fun nightFloorRecordExpired(floorFrom: String, floorUntilMs: Long, nowMs: Long): Boolean =
    (floorFrom.isNotBlank() || floorUntilMs != 0L) && nowMs >= floorUntilMs
