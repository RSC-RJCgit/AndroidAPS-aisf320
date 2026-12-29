package app.aaps.plugins.aps.openAPSAutoISF

/**
 * Overnight rise that should use the Standard profile.
 * The window is 00:00 until 07:00. 117.1 mg/dL is 6.5 mmol/L. 1.8 mg/dL is 0.1 mmol/L.
 * All three deltas must be rising. The caller switches profile for 65 minutes and does not change the IOB threshold.
 *
 * 2026-12-29, per explicit request: the window used to start at 02:00, which left 00:00 to 02:00 with no overnight high
 * rule, while the other night guards already start at midnight or 01:00. The clock is not what protects here: the 6.5
 * mmol floor with all three deltas rising is a confirmed, sustained rise, so it cannot answer noise or a climb out of a
 * low. The floor itself is unchanged, because a climb from 5.0 after a low belongs to the Low rung rules instead.
 */
internal fun highNightShouldFire(
    ready: Boolean,
    tempTargetSet: Boolean,
    steroidsOff: Boolean,
    minuteOfDay: Int,
    bg: Double,
    delta: Double,
    shortDelta: Double,
    longDelta: Double,
): Boolean = ready &&
    !tempTargetSet &&
    steroidsOff &&
    timeWindowContains(minuteOfDay, 0, 0, 7, 0) &&
    bg > 117.1 &&
    delta >= 1.8 &&
    shortDelta >= 1.8 &&
    longDelta >= 1.8
