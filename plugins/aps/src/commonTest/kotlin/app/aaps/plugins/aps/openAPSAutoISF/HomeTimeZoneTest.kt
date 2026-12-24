package app.aaps.plugins.aps.openAPSAutoISF

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.isoDayNumber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeTimeZoneTest {

    private companion object {
        const val ADELAIDE_SUMMER = 37_800_000L  // +10:30
        const val ADELAIDE_WINTER = 34_200_000L  // +9:30
        const val PERTH = 28_800_000L  // +8:00, no summer time
    }

    @Test
    fun mostCommonOffsetWins() {
        val home = 37_800_000L   // +10:30
        val away = 32_400_000L   // +09:00
        assertEquals(home, mostCommonUtcOffset(List(100) { home } + List(10) { away }))
    }

    @Test
    fun noReadingsGiveNoAnswer() {
        assertNull(mostCommonUtcOffset(emptyList()))
    }

    @Test
    fun aTieGoesToTheOffsetSeenFirst() {
        // The caller passes the readings newest first, so a tie keeps the offset in use now.
        assertEquals(1L, mostCommonUtcOffset(listOf(1L, 2L, 1L, 2L)))
    }

    @Test
    fun anUnknownHomeOffsetCountsAsHome() {
        assertTrue(inHomeZone(zoneOffsetsMs = listOf(0L), homeOffsetMs = null))
    }

    @Test
    fun awayIsAnOffsetTheZoneNeverUses() {
        assertTrue(inHomeZone(listOf(ADELAIDE_SUMMER, ADELAIDE_WINTER), ADELAIDE_SUMMER))
        assertFalse(inHomeZone(listOf(PERTH, PERTH), ADELAIDE_SUMMER))
    }

    @Test
    fun summerTimeIsNotATravelDay() {
        // 24 Dec Live: the stored home offset was the winter one, the phone reported the summer one, and StuckHighRescue
        // was blocked as "away" at home. Both offsets of the zone count, so either one is home.
        assertTrue(inHomeZone(listOf(ADELAIDE_SUMMER, ADELAIDE_WINTER), ADELAIDE_WINTER))
        assertTrue(inHomeZone(listOf(ADELAIDE_WINTER, ADELAIDE_SUMMER), ADELAIDE_SUMMER))
    }

    @Test
    fun aTripToAnotherZoneIsStillAway() {
        // Perth keeps one offset all year, so neither Adelaide offset is among them
        assertFalse(inHomeZone(listOf(PERTH, PERTH), ADELAIDE_WINTER))
    }

    @Test
    fun mondayToThursdayOnly() {
        assertTrue(isMondayToThursday(DayOfWeek.MONDAY.isoDayNumber))
        assertTrue(isMondayToThursday(DayOfWeek.THURSDAY.isoDayNumber))
        assertFalse(isMondayToThursday(DayOfWeek.FRIDAY.isoDayNumber))
        assertFalse(isMondayToThursday(DayOfWeek.SATURDAY.isoDayNumber))
        assertFalse(isMondayToThursday(DayOfWeek.SUNDAY.isoDayNumber))
    }

    @Test
    fun awayBlocksStuckHighRescue() {
        // Everything else fine: IOB low, glucose rising, no walking.
        assertNull(stuckHighBlockReason(0.5, 8.0, 1.0, 0.5, 0, 0, 0, homeRoutine = true))
        assertEquals("away", stuckHighBlockReason(0.5, 8.0, 1.0, 0.5, 0, 0, 0, homeRoutine = false))
    }
}
