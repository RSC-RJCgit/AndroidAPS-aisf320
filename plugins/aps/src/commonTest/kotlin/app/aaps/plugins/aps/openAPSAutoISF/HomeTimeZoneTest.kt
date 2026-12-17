package app.aaps.plugins.aps.openAPSAutoISF

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.isoDayNumber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeTimeZoneTest {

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
        assertTrue(inHomeZone(currentOffsetMs = 0L, homeOffsetMs = null))
    }

    @Test
    fun awayIsADifferentOffset() {
        assertTrue(inHomeZone(37_800_000L, 37_800_000L))
        assertFalse(inHomeZone(32_400_000L, 37_800_000L))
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
