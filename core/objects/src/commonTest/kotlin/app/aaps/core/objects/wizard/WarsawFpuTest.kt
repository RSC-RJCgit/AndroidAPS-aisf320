package app.aaps.core.objects.wizard

import app.aaps.core.data.configuration.Constants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WarsawFpuTest {

    @Test
    fun anEarlierDoseIsRetriedUntilTenMinutesBeforeTheNextOne() {
        val hour = 60 * 60_000L
        val deadline = warsawRetryDeadlineMs(firstDueAt = hour, nextDueAt = 2 * hour)
        assertEquals(2 * hour - 10 * 60_000L, deadline)
        // Re-checks at +10, +20, +30, +40 and +50 minutes are allowed. The one at +60 is not.
        assertTrue(warsawCanRetry(now = hour + 40 * 60_000L, firstDueAt = hour, nextDueAt = 2 * hour))
        assertFalse(warsawCanRetry(now = hour + 41 * 60_000L, firstDueAt = hour, nextDueAt = 2 * hour))
    }

    @Test
    fun theLastDoseGetsThirtyMinutesFromItsOwnHour() {
        val hour = 60 * 60_000L
        assertEquals(hour + 30 * 60_000L, warsawRetryDeadlineMs(firstDueAt = hour, nextDueAt = null))
        assertTrue(warsawCanRetry(now = hour + 20 * 60_000L, firstDueAt = hour, nextDueAt = null))
        assertFalse(warsawCanRetry(now = hour + 21 * 60_000L, firstDueAt = hour, nextDueAt = null))
    }

    @Test
    fun noteAmountsKeepTwoDecimals() {
        assertEquals("1.30", warsawNoteAmount(1.3))
        assertEquals("0.05", warsawNoteAmount(0.05))
        assertEquals("2.00", warsawNoteAmount(2.0))
    }

    @Test
    fun midTierSplitsTheTotalAcrossItsOwnHours() {
        val plan = warsawFpuPlan(proteinGrams = 10, fatGrams = 10, ic = 10.0)
        requireNotNull(plan)
        assertEquals(1.3, plan.fpu, 0.0001)
        assertEquals(8, plan.numDoses)
        assertEquals(240, plan.durationMinutes)
        assertEquals(0.1625, plan.perDoseInsulin, 0.0001)
        assertEquals(1.3, plan.totalInsulin, 0.0001)
        assertFalse(plan.capped)
    }

    @Test
    fun topTierCapDropsLaterHoursAndKeepsTheDoseSize() {
        val plan = warsawFpuPlan(proteinGrams = 0, fatGrams = 50, ic = 10.0, durationHoursCap = 5.0)
        requireNotNull(plan)
        assertEquals(4.5, plan.fpu, 0.0001)
        assertEquals(16, (plan.fullTierInsulin / plan.perDoseInsulin).toInt())
        assertEquals(10, plan.numDoses)
        assertEquals(0.28125, plan.perDoseInsulin, 0.0001)
        assertEquals(2.8125, plan.totalInsulin, 0.0001)
        assertTrue(plan.capped)
    }

    @Test
    fun emptyMealHasNoPlan() {
        assertNull(warsawFpuPlan(0, 0, 10.0))
        assertNull(warsawFpuPlan(10, 10, 0.0))
    }

    @Test
    fun delaysAreThirtyMinutesApart() {
        assertEquals(30, warsawDoseDelayMinutes(1, 8, 240))
        assertEquals(60, warsawDoseDelayMinutes(2, 8, 240))
        assertEquals(240, warsawDoseDelayMinutes(8, 8, 240))
        assertEquals(180, warsawDoseDelayMinutes(1, 1, 180))
    }

    /**
     * 2026-12-20: a Tier 3 boost's series starts an hour out. The whole series slides by the same half hour, so the parts stay
     * 30 minutes apart and the last one lands at 270 instead of 240.
     */
    @Test
    fun aLaterStartSlidesTheWholeSeries() {
        assertEquals(60, warsawDoseDelayMinutes(1, 8, 240, 30, firstDelayMinutes = 60))
        assertEquals(90, warsawDoseDelayMinutes(2, 8, 240, 30, firstDelayMinutes = 60))
        assertEquals(270, warsawDoseDelayMinutes(8, 8, 240, 30, firstDelayMinutes = 60))
        // Without the interval the spacing comes from duration/numDoses, and the slide still puts part 1 on the hour
        assertEquals(60, warsawDoseDelayMinutes(1, 8, 240, firstDelayMinutes = 60))
        assertEquals(270, warsawDoseDelayMinutes(8, 8, 240, firstDelayMinutes = 60))
        // A start no later than the natural one changes nothing
        assertEquals(30, warsawDoseDelayMinutes(1, 8, 240, 30, firstDelayMinutes = 20))
        assertEquals(30, warsawDoseDelayMinutes(1, 8, 240, 30))
    }

    @Test
    fun halfHourCapAndExtraInsulinKeepThirtyMinuteParts() {
        val capped = requireNotNull(warsawFpuPlan(0, 50, 10.0, durationHoursCap = 5.5))
        assertEquals(11, capped.numDoses)
        assertEquals(330, capped.durationMinutes)
        assertEquals(0.28125, capped.perDoseInsulin, 0.0001)
        val extra = requireNotNull(warsawPlanPlusUnits(null, 1.2))
        assertEquals(6, extra.numDoses)
        assertEquals(180, extra.durationMinutes)
        assertEquals(0.2, extra.perDoseInsulin, 0.0001)
        assertEquals(30, warsawDoseDelayMinutes(1, extra.numDoses, extra.durationMinutes))
    }

    @Test
    fun retryWindowFitsBetweenHalfHourParts() {
        val first = 30 * 60_000L
        val next = 60 * 60_000L
        assertTrue(warsawCanRetry(first, first, next))
        assertTrue(warsawCanRetry(first + 10 * 60_000L, first, next))
        assertFalse(warsawCanRetry(first + 11 * 60_000L, first, next))
    }

    @Test
    fun smallerPartsNeverRoundTheSeriesAboveItsTotal() {
        val small = (1..6).map { warsawPartUnits(0.15, 6, it, 0.05) }
        assertEquals(0.15, small.sum(), 0.000001)
        val capped = (1..10).map { warsawPartUnits(2.8125, 10, it, 0.05) }
        assertEquals(2.8, capped.sum(), 0.000001)
        for (parts in listOf(6, 8, 10, 16)) {
            for (total in listOf(0.01, 0.15, 1.3, 2.8125, 4.5)) {
                val doses = (1..parts).map { warsawPartUnits(total, parts, it, 0.05) }
                assertTrue(doses.all { it >= 0.0 })
                assertTrue(doses.sum() <= total + 0.000001)
                assertTrue(total - doses.sum() < 0.05 + 0.000001)
            }
        }
    }

    @Test
    fun bgGateAndIobRise() {
        val mmol = Constants.MMOLL_TO_MGDL
        assertTrue(warsawDoseBgAllows(5.6 * mmol, 0.3 * mmol, 0.3 * mmol))
        assertFalse(warsawDoseBgAllows(5.5 * mmol, 0.3 * mmol, 0.3 * mmol))
        // 2026-10-18: at least 0.05 mmol on both deltas (was above 0.2)
        assertTrue(warsawDoseBgAllows(6.0 * mmol, 0.06 * mmol, 0.06 * mmol))
        assertFalse(warsawDoseBgAllows(6.0 * mmol, 0.04 * mmol, 0.3 * mmol))
        assertFalse(warsawDoseBgAllows(6.0 * mmol, 0.3 * mmol, 0.04 * mmol))
        assertFalse(warsawDoseBgAllows(null, 0.3 * mmol, 0.3 * mmol))
    }

    @Test
    fun bgGateLetsFlatHighBgThrough() {
        val mmol = Constants.MMOLL_TO_MGDL
        // 2026-11-15: 7.0 mmol or more and not falling goes too (15 Nov fpu9: BG 7.5, deltas -0.01 / +0.02)
        assertTrue(warsawDoseBgAllows(7.5 * mmol, -0.01 * mmol, 0.02 * mmol))
        assertTrue(warsawDoseBgAllows(7.01 * mmol, 0.0, 0.0))
        // Falling by 0.05 mmol or more on the 5 minute delta still stops it (15 Nov fpu8: BG 8.1, delta -0.07)
        assertFalse(warsawDoseBgAllows(8.1 * mmol, -0.07 * mmol, 0.01 * mmol))
        // 2026-12-20: the short delta reaches to -0.20, so a BG flat now but drifted down over the quarter hour goes
        // (20 Dec fpu7: BG 8.0, delta -0.03, short delta -0.16)
        assertTrue(warsawDoseBgAllows(8.0 * mmol, -0.03 * mmol, -0.16 * mmol))
        assertTrue(warsawDoseBgAllows(8.1 * mmol, 0.01 * mmol, -0.06 * mmol))
        assertTrue(warsawDoseBgAllows(7.5 * mmol, 0.0, -0.19 * mmol))
        // Past -0.20 the short delta stops it again, and the 5 minute delta keeps its own tighter floor
        assertFalse(warsawDoseBgAllows(8.1 * mmol, 0.01 * mmol, -0.21 * mmol))
        assertFalse(warsawDoseBgAllows(8.1 * mmol, -0.06 * mmol, -0.10 * mmol))
        // Below 7.0 a flat BG is still not enough
        assertFalse(warsawDoseBgAllows(6.9 * mmol, 0.0, 0.0))
    }
}
