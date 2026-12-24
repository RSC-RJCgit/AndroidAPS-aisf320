package app.aaps.plugins.aps.openAPSAutoISF

/**
 * SustainedHighTierC (2026-12-24, per explicit request): glucose over 10.5 mmol without a break for two hours raises the
 * role tier to C, whatever the cause. A meal does not excuse it, which is what sets this rule apart from the backstop in
 * `nextUnexplainedHigh`: that one fires only when nothing explains the high, this one only cares that the high has lasted.
 *
 * The one way out is the predicted landing point. HP2 under 5.5 mmol means the fall is already on its way, so raising the
 * tier would pile on at the wrong moment. An unknown HP2 holds it back too, the same caution StuckHighRescue takes.
 */

/** The bar the stretch has to stay over: 10.5 mmol. */
internal const val SUSTAINED_HIGH_MGDL = 189.2

/** How long it has to stay over the bar. */
internal const val SUSTAINED_HIGH_MS = 2 * 3_600_000L

/** HP2 at or over this lets the rule fire; under it the fall has already started. */
internal const val SUSTAINED_HIGH_HP_FLOOR = 5.5

/**
 * The start of the over-the-bar stretch: [now] when it opens, the time it opened while it lasts, and 0 once glucose is
 * back at or under the bar. One reading at or under the bar ends the stretch, as for the 8.0 mmol tracker.
 */
internal fun nextSustainedHigh(now: Long, bgMgdl: Double, since: Long): Long =
    if (bgMgdl <= SUSTAINED_HIGH_MGDL) 0L else if (since == 0L) now else since

/** Whether the stretch has lasted long enough and the prediction does not say the fall has started. */
internal fun sustainedHighTierCDue(now: Long, since: Long, hp: Double?): Boolean =
    since != 0L && now - since >= SUSTAINED_HIGH_MS && hp != null && hp >= SUSTAINED_HIGH_HP_FLOOR
