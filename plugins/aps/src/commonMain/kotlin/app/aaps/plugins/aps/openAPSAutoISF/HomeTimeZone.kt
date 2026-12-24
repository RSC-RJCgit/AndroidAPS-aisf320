package app.aaps.plugins.aps.openAPSAutoISF

/**
 * The home time zone, worked out from the records (2026-12-17, per explicit request, same as 3426). There is no home zone
 * setting, so the home offset is the one most of the glucose readings of the last 6 months carry. StuckHighRescue runs only
 * at home, because a rescue built on home routine should not act on a travel day.
 */

/** How far back the home offset is worked out from. */
internal const val HOME_ZONE_WINDOW_DAYS = 180L

/** How often it is worked out again. The answer moves slowly, and reading 6 months of values is not cheap. */
internal const val HOME_ZONE_REFRESH_HOURS = 24L

/**
 * The most common UTC offset in [offsets], in milliseconds; null when there are none. A tie goes to the offset seen first,
 * which is the newest reading when the caller passes them newest first.
 */
internal fun mostCommonUtcOffset(offsets: List<Long>): Long? {
    if (offsets.isEmpty()) return null
    val counts = LinkedHashMap<Long, Int>()
    for (o in offsets) counts[o] = (counts[o] ?: 0) + 1
    return counts.maxByOrNull { it.value }?.key
}

/** How far ahead the second offset sample is taken, to catch the other side of a daylight saving year. */
internal const val HOME_ZONE_SAMPLE_AHEAD_DAYS = 182L

/**
 * True when [homeOffsetMs] is one of the offsets the time zone in force uses. [zoneOffsetsMs] holds that zone's offsets
 * sampled across the year, so a zone that keeps daylight saving contributes both its winter and its summer offset. An
 * unknown home offset ([homeOffsetMs] null, so too few records yet) counts as home: a missing answer must not switch a
 * rescue off.
 *
 * Both offsets of the zone count, not just today's (2026-12-24). Comparing today's offset alone read daylight saving as a
 * travel day: the home offset is the most common one of the last 180 days, and for the first three months of summer time
 * most of those days are still winter days, so the stored home offset is the winter one while the phone reports the summer
 * one. 24 Dec Live 16:24, with the clocks forward since 4 October: BGL 11.5 rising, IOB 2.63 and 28 steps, so every other
 * test of StuckHighRescue passed, and it was blocked as "away" at home.
 */
internal fun inHomeZone(zoneOffsetsMs: List<Long>, homeOffsetMs: Long?): Boolean =
    homeOffsetMs == null || homeOffsetMs in zoneOffsetsMs

/**
 * True Monday to Thursday. [isoDayOfWeek] is the ISO number, Monday 1 to Sunday 7, as `kotlinx.datetime.DayOfWeek`
 * gives it. The 3426 app counts days the Calendar way instead (Sunday 1), so the two versions of this check differ.
 */
internal fun isMondayToThursday(isoDayOfWeek: Int): Boolean = isoDayOfWeek in 1..4
