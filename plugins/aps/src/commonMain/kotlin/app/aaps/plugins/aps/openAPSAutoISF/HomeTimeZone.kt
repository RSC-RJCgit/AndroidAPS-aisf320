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

/**
 * True when [currentOffsetMs] is the home offset. An unknown home offset ([homeOffsetMs] null, so too few records yet) counts
 * as home: a missing answer must not switch a rescue off.
 */
internal fun inHomeZone(currentOffsetMs: Long, homeOffsetMs: Long?): Boolean =
    homeOffsetMs == null || currentOffsetMs == homeOffsetMs

/**
 * True Monday to Thursday. [isoDayOfWeek] is the ISO number, Monday 1 to Sunday 7, as `kotlinx.datetime.DayOfWeek`
 * gives it. The 3426 app counts days the Calendar way instead (Sunday 1), so the two versions of this check differ.
 */
internal fun isMondayToThursday(isoDayOfWeek: Int): Boolean = isoDayOfWeek in 1..4
