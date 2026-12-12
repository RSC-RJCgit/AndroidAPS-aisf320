package app.aaps.plugins.aps.openAPSAutoISF

/** Low ladder rung the night floor switches to: Low tier C (Profile90). */
internal const val NIGHT_LOW_FLOOR_RUNG = 2

/** Length of one night floor switch, in minutes. It ends by itself, so the floor stops soon after Dev turns negative. */
internal const val NIGHT_LOW_FLOOR_MINUTES = 30

/**
 * 2026-12-13, per explicit request: from 00:00 up to 06:00, while the loop's deviation (Dev) is positive, the running
 * profile is not lower than Low tier C (Profile90). 13 Dec Live: Profile70 and Profile80 ran all night, Dev stayed
 * +0.2 to +3.6, the loop gave 5.45 U against 3.26 U of profile basal and BG still sat at 6.5-7.1.
 *
 * Returns the minutes for a timed switch to Low tier C, or null when the floor does not apply. It only lifts a plain
 * permanent 100% Low tier A or B profile (no Set50 block or other timed or percent switch is replaced), and not after
 * a BG under 4.5 mmol in the last hour.
 */
internal fun nightLowFloorMinutes(
    minuteOfDay: Int, deviationMgdl: Double?, runningLowRung: Int, plainPermanent100: Boolean, noRecentLow: Boolean
): Int? {
    if (minuteOfDay !in 0 until 6 * 60) return null
    if (deviationMgdl == null || deviationMgdl <= 0.0) return null
    if (runningLowRung !in 0 until NIGHT_LOW_FLOOR_RUNG) return null
    if (!plainPermanent100 || !noRecentLow) return null
    return minOf(NIGHT_LOW_FLOOR_MINUTES, 6 * 60 - minuteOfDay).coerceAtLeast(5)
}
