package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MjOffAfterMoreMjTest {

    private val hour = 3_600_000L
    private val start = 1_000_000_000_000L
    private fun mgdl(mmol: Double) = mmol * 18.0182

    @Test
    fun endsBetweenSixAndTwelveHours() {
        assertFalse(mjOffAfterMoreMjDue(start + 6 * hour, start, mgdl(4.3), mgdl(7.0)))
        assertTrue(mjOffAfterMoreMjDue(start + 6 * hour + 60_000L, start, mgdl(4.3), mgdl(7.0)))
        assertTrue(mjOffAfterMoreMjDue(start + 12 * hour, start, mgdl(4.3), mgdl(7.0)))
        assertFalse(mjOffAfterMoreMjDue(start + 12 * hour + 60_000L, start, mgdl(4.3), mgdl(7.0)))
        // Not MJ3 from MoreMJ
        assertFalse(mjOffAfterMoreMjDue(start + 7 * hour, 0L, mgdl(4.3), mgdl(7.0)))
    }

    @Test
    fun needsNoLowAndBgOverSixPointFive() {
        val now = start + 7 * hour
        assertTrue(mjOffAfterMoreMjDue(now, start, mgdl(4.0), mgdl(6.6)))
        assertFalse(mjOffAfterMoreMjDue(now, start, mgdl(3.9), mgdl(7.0)))
        assertFalse(mjOffAfterMoreMjDue(now, start, null, mgdl(7.0)))
        assertFalse(mjOffAfterMoreMjDue(now, start, mgdl(4.3), mgdl(6.5)))
    }

    @Test
    fun blockThreeComesAfterTheOtherTwo() {
        assertEquals("3", mjOffBlock(ready = true, mj3 = true, minuteOfDay = 12 * 60, bg = mgdl(7.0), afterMoreMj = true))
        assertEquals("1", mjOffBlock(ready = true, mj3 = true, minuteOfDay = 13 * 60, bg = mgdl(11.0), afterMoreMj = true))
        assertNull(mjOffBlock(ready = true, mj3 = false, minuteOfDay = 12 * 60, bg = mgdl(7.0), afterMoreMj = true))
    }

    @Test
    fun nightIsTenPmToSixAm() {
        assertTrue(isMjNight(22 * 60))
        assertTrue(isMjNight(30))
        assertTrue(isMjNight(5 * 60 + 59))
        assertFalse(isMjNight(6 * 60))
        assertFalse(isMjNight(21 * 60 + 59))
    }
}
