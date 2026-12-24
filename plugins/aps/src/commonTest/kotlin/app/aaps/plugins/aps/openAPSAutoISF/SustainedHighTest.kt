package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The over-10.5 mmol stretch and the tier C rule it feeds (SustainedHigh.kt). */
class SustainedHighTest {

    private val twoHours = 2 * 3_600_000L
    private val over = 200.0   // 11.1 mmol
    private val under = 180.0  // 10.0 mmol

    @Test
    fun theStretchOpensOnTheFirstReadingOverTheBar() {
        assertEquals(1_000L, nextSustainedHigh(now = 1_000L, bgMgdl = over, since = 0L))
    }

    @Test
    fun theStretchKeepsItsStartWhileItLasts() {
        assertEquals(1_000L, nextSustainedHigh(now = 9_000L, bgMgdl = over, since = 1_000L))
    }

    @Test
    fun oneReadingBackUnderTheBarEndsTheStretch() {
        assertEquals(0L, nextSustainedHigh(now = 9_000L, bgMgdl = under, since = 1_000L))
        // The bar itself does not count as over it
        assertEquals(0L, nextSustainedHigh(now = 9_000L, bgMgdl = SUSTAINED_HIGH_MGDL, since = 1_000L))
    }

    @Test
    fun twoHoursOverTheBarRaisesTheTier() {
        // A stretch that opened 1 ms in needs the full two hours from there, so "now" is two hours past that 1 ms
        assertTrue(sustainedHighTierCDue(now = twoHours + 1, since = 1L, hp = 6.0))
        assertTrue(sustainedHighTierCDue(now = twoHours + 1_000L, since = 1_000L, hp = 5.5))
    }

    @Test
    fun underTwoHoursIsTooSoon() {
        assertFalse(sustainedHighTierCDue(now = twoHours - 1_000L, since = 1_000L, hp = 6.0))
    }

    @Test
    fun noStretchNeverFires() {
        assertFalse(sustainedHighTierCDue(now = twoHours, since = 0L, hp = 6.0))
    }

    @Test
    fun aPredictedFallHoldsItBack() {
        // HP2 under 5.5 means the fall is already on its way, so raising the tier would pile on at the wrong moment
        assertFalse(sustainedHighTierCDue(now = twoHours + 1_000L, since = 1_000L, hp = 5.4))
        // An unknown prediction holds it back too, the same caution StuckHighRescue takes
        assertFalse(sustainedHighTierCDue(now = twoHours + 1_000L, since = 1_000L, hp = null))
    }

    @Test
    fun theBarIsTenPointFiveMmol() {
        assertEquals(10.5, (SUSTAINED_HIGH_MGDL / 18.0182 * 10).toInt() / 10.0)
    }
}
