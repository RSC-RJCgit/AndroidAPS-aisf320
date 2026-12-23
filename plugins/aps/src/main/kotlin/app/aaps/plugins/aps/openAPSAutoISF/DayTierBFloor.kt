package app.aaps.plugins.aps.openAPSAutoISF

/**
 * The day tier B floor (2026-12-24, per explicit request). Between 09:00 and 23:00, glucose over 8.0 mmol/L with a short
 * delta of 0.2 mmol/L or more raises the lowest profile tier to B. It comes off at 23:00, or sooner once glucose is back
 * under 7.5 mmol/L. The time of day, and the other guards, are checked by the caller.
 */

/** Glucose above which the floor goes on: 8.0 mmol/L. */
internal const val DAY_TIER_B_FLOOR_ON_MGDL = 144.1

/** The short delta the floor needs as well: 0.2 mmol/L. */
internal const val DAY_TIER_B_FLOOR_ON_SHORT_DELTA_MGDL = 3.6

/** Glucose under which the floor comes off again, before the day window ends: 7.5 mmol/L. */
internal const val DAY_TIER_B_FLOOR_OFF_MGDL = 135.1

/** Whether glucose and its trend call for the floor. */
internal fun dayTierBFloorBgTrigger(bgMgdl: Double, shortDeltaMgdl: Double): Boolean =
    bgMgdl > DAY_TIER_B_FLOOR_ON_MGDL && shortDeltaMgdl >= DAY_TIER_B_FLOOR_ON_SHORT_DELTA_MGDL

/** Whether glucose has come back far enough for a floor that is on to be taken off before 23:00. */
internal fun dayTierBFloorBgRelease(bgMgdl: Double): Boolean = bgMgdl < DAY_TIER_B_FLOOR_OFF_MGDL
