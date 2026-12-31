package app.aaps.plugins.aps.openAPSAutoISF

/** Above this share of max IOB, RiseRelief stops waiving the late fast-rise halving. */
internal const val RISE_RELIEF_IOB_SHARE = 0.36

/**
 * Is RiseRelief still allowed to waive the late fast-rise halving? (2026-12-31, per explicit request.)
 *
 * RiseRelief turns the halving off for any rise over 8.0 mmol/L, and had no insulin-on-board condition of its own.
 * Measured on the live phone on 31 December, it opened at 10:46 with 2.97 U on board and stayed open to 11:15,
 * by which time 5.13 U was on board and 2.15 U of the day's 3.45 U had been given between 8.5 and 11.4 mmol/L.
 * Glucose peaked at 11.37 and then fell to 3.6.
 *
 * The relief is meant for the start of a rise, where the halving holds back a loop that has not yet given much.
 * Once the insulin is stacked, the same relief keeps the brake off at exactly the point where the doses already
 * given have not shown up yet, so this closes it again. On the live settings max IOB is 9.5 U, so the share is
 * 3.42 U, which is over the 2.97 U the relief opened at and under the 3.47 U of the next cycle. It is a share and
 * not a number of units, so it follows max IOB. [maxIob] of 0 or less means the share is not known, and then the
 * relief is left as it was.
 *
 * Only the late fast-rise halving reads this. The other user of [DetermineBasalAutoISF.riseReliefActive], the
 * HardStack guard, is left as it was.
 */
internal fun riseReliefWaivesLateFastRise(iob: Double, maxIob: Double): Boolean {
    if (maxIob <= 0.0) return true
    return iob < RISE_RELIEF_IOB_SHARE * maxIob
}
