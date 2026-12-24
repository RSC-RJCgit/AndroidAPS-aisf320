package app.aaps.plugins.aps.openAPSAutoISF

/**
 * The day tier B floor (2026-12-24, per explicit request). Between 09:00 and 23:00, glucose over 8.0 mmol/L raises the
 * lowest profile tier to B, either on a short delta of 0.2 mmol/L or more, or on a long delta of 0.1 mmol/L or more while
 * the short delta is not negative. It comes off at 23:00, or sooner once glucose is back under 7.5 mmol/L. The time of
 * day, and the other guards, are checked by the caller.
 */

/** Glucose above which the floor goes on: 8.0 mmol/L. */
internal const val DAY_TIER_B_FLOOR_ON_MGDL = 144.1

/** The short delta the floor needs as well: 0.2 mmol/L. */
internal const val DAY_TIER_B_FLOOR_ON_SHORT_DELTA_MGDL = 3.6

/**
 * The long delta that puts the floor on by itself, with glucose over 8.0: 0.1 mmol/L (2026-12-24, per explicit request).
 * A slow rise that never reaches 0.2 on the short delta still holds glucose up, so it should hold the tier up too.
 */
internal const val DAY_TIER_B_FLOOR_ON_LONG_DELTA_MGDL = 1.8

/** Glucose under which the floor comes off again, before the day window ends: 7.5 mmol/L. */
internal const val DAY_TIER_B_FLOOR_OFF_MGDL = 135.1

/**
 * Whether glucose and its trend call for the floor. Two ways in, over 8.0 mmol/L either way: a short delta of 0.2, or a
 * long delta of 0.1 while the short delta is not negative. The long delta averages over a longer run, so on its own it
 * would also fire on a rise that has just turned over and is coming down; the short delta test holds the floor off then.
 */
internal fun dayTierBFloorBgTrigger(bgMgdl: Double, shortDeltaMgdl: Double, longDeltaMgdl: Double): Boolean =
    bgMgdl > DAY_TIER_B_FLOOR_ON_MGDL &&
        (shortDeltaMgdl >= DAY_TIER_B_FLOOR_ON_SHORT_DELTA_MGDL ||
            (longDeltaMgdl >= DAY_TIER_B_FLOOR_ON_LONG_DELTA_MGDL && shortDeltaMgdl >= 0.0))

/** Whether glucose has come back far enough for a floor that is on to be taken off before 23:00. */
internal fun dayTierBFloorBgRelease(bgMgdl: Double): Boolean = bgMgdl < DAY_TIER_B_FLOOR_OFF_MGDL

/** The tier the floor sets: B, rung 1 of the shared role ladder. */
internal const val DAY_TIER_B_FLOOR_TIER_INDEX = 1

/**
 * Whether a floor that is on has to stand down, given the tier now in force. A tier moved since the floor set it -- by hand,
 * or by a hypo reset that drops every role to Tier A, or raised further to Tier C -- wins, and the floor lets its mark go
 * rather than writing a saved tier over a later decision made on better information.
 *
 * The caller asks this before the glucose and day-window gates, and must keep doing so (2026-12-24). With it behind those
 * gates, a floor whose tier had been taken from it stayed marked on for as long as glucose stayed high, so it could not go
 * on again: 24 Dec Live, the floor went on at 14:14 and Usual2forTH put the profile back 21 seconds later, after which
 * glucose sat above 8.0 for two and a half hours with no floor under it.
 */
internal fun dayTierBFloorStandsDown(liveTierIndex: Int): Boolean = liveTierIndex != DAY_TIER_B_FLOOR_TIER_INDEX
