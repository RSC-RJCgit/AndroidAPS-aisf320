package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RescueTest {

    @Test
    fun stuckHighRaisesTheRatioWhenThePredictionIsHigh() {
        assertEquals(
            StuckHighBranch.RATIO,
            stuckHighBranch(ready = true, bg = 160.0, iob = 2.0, maxIob = 9.5, hp = 7.0),
        )
    }

    @Test
    fun stuckHighLowersTheTargetWhenThePredictionIsNearTarget() {
        assertEquals(
            StuckHighBranch.TARGET,
            stuckHighBranch(ready = true, bg = 160.0, iob = 2.0, maxIob = 9.5, hp = 5.5),
        )
        assertEquals(72.1, rescueTargetMgdl(90.0))
    }

    /**
     * 2026-12-25, per explicit request: between "within 1.0 mmol of target" and 6.5 the rescue used to pick no branch at
     * all. The gap only opened under a temp target below 5.5, and the brake targets are 4.2 to 5.0: at 4.2 it ran from
     * 5.2 to 6.5. Anything at or under 6.5 now lowers the target, so the tier C escalation runs either way.
     */
    @Test
    fun aPredictionBetweenTargetAndSixAndAHalfNoLongerFallsThrough() {
        // Was null with a 4.2 target, where 5.2 to 6.5 was the dead band
        assertEquals(StuckHighBranch.TARGET, stuckHighBranch(ready = true, bg = 160.0, iob = 2.0, maxIob = 9.5, hp = 6.2))
        assertEquals(StuckHighBranch.TARGET, stuckHighBranch(ready = true, bg = 160.0, iob = 2.0, maxIob = 9.5, hp = 5.3))
        // The split itself has not moved: 6.5 still lowers the target, just over it still raises the ratio
        assertEquals(StuckHighBranch.TARGET, stuckHighBranch(ready = true, bg = 160.0, iob = 2.0, maxIob = 9.5, hp = 6.5))
        assertEquals(StuckHighBranch.RATIO, stuckHighBranch(ready = true, bg = 160.0, iob = 2.0, maxIob = 9.5, hp = 6.6))
    }

    @Test
    fun stuckHighStaysClosedWhenIobIsAtTheCeiling() {
        assertNull(stuckHighBranch(ready = true, bg = 160.0, iob = 4.0, maxIob = 9.5, hp = 7.0))
    }

    @Test
    fun stuckHighBarStaysAtEightAndAHalfEvenWhileRisingAtNight() {
        // 140 mg/dL is about 7.8 mmol: under the 8.5 bar, so the night rising flag no longer opens it.
        assertNull(stuckHighBranch(ready = true, bg = 140.0, iob = 2.0, maxIob = 9.5, hp = 7.0))
        assertNull(stuckHighBranch(ready = true, bg = 140.0, iob = 2.0, maxIob = 9.5, hp = 7.0, nightRising = true))
        assertEquals(
            StuckHighBranch.RATIO,
            stuckHighBranch(ready = true, bg = 155.0, iob = 2.0, maxIob = 9.5, hp = 7.0, nightRising = true),
        )
    }

    @Test
    fun poorResponseStage1IsTheEarlyWindow() {
        assertEquals(1, poorResponseStage(7.0, 6.0, stillRising = true, noDecel = true, iobRoom = true, stage1Ready = true, stage2Ready = true))
        assertEquals(2, poorResponseStage(15.0, 10.0, stillRising = true, noDecel = true, iobRoom = true, stage1Ready = true, stage2Ready = true))
    }

    @Test
    fun unexplainedHighClearsWhenGlucoseFalls() {
        val started = nextUnexplainedHigh(now = 1_000L, highNow = true, mealNow = false, since = 0L, mealSeen = false)
        assertEquals(1_000L, started.since)
        val cleared = nextUnexplainedHigh(now = 2_000L, highNow = false, mealNow = false, since = started.since, mealSeen = false)
        assertEquals(0L, cleared.since)
    }

    @Test
    fun theMealMarkGoesAgainOnceNothingExplainsTheHigh() {
        // 24 Dec Live: a meal at 14:31 marked a stretch that ran to the end of the day, and glucose sat between 10.5 and
        // 12.6 from 16:23 to 20:35 with no carbs on board, which is the case the backstop exists for.
        val marked = nextUnexplainedHigh(now = 1_000L, highNow = true, mealNow = true, since = 500L, mealSeen = false)
        assertTrue(marked.mealSeen)
        assertEquals(500L, marked.since)
        val freed = nextUnexplainedHigh(now = 9_000L, highNow = true, mealNow = false, since = marked.since, mealSeen = true)
        assertFalse(freed.mealSeen)
        assertEquals(9_000L, freed.since, "the clock restarts, so two more hours of high are needed")
    }

    @Test
    fun aMealStillMarksTheStretchWhileItLasts() {
        val held = nextUnexplainedHigh(now = 9_000L, highNow = true, mealNow = true, since = 500L, mealSeen = true)
        assertTrue(held.mealSeen)
        assertEquals(500L, held.since)
    }

    @Test
    fun offHighBlock1NeedsAFall() {
        assertEquals("1", offHighBlock(
            ready = true,
            minuteOfDay = 2 * 60,
            bg = 120.0,
            delta = -1.0,
            shortDelta = 0.0,
            longDelta = 0.0,
            profilePercent = 100,
            onLowProfile = false,
            ttActive = false,
            steroidsOff = true,
            nightHighTag = false,
        ))
        assertTrue(offHighShouldAct(minuteOfDay = 2 * 60, hp = null))
    }

    @Test
    fun slowRiseNeedsAMealEventOfAtLeast40MinutesAndOnlyTheGentleTestAfterAnHour() {
        val gentle = 0.1 * 18.0
        val wide = 0.2 * 18.0
        fun met(d: Double, age: Int, iob: Double = 2.0) =
            slowRiseCriteriaMet(7.0 * 18.0, d, d, d, 4.0, iob, 100, 200, age)
        assertTrue(met(gentle, 40))
        assertFalse(met(gentle, 39))
        assertTrue(met(gentle, 90))
        assertTrue(met(wide, 45))
        assertFalse(met(wide, 90))
        assertTrue(slowRiseWideBandsApply(59))
        assertFalse(slowRiseWideBandsApply(60))
    }

    @Test
    fun slowRiseIobFloorIsZeroPointFour() {
        val gentle = 0.1 * 18.0
        fun met(iob: Double) = slowRiseCriteriaMet(7.0 * 18.0, gentle, gentle, gentle, 4.0, iob, 100, 200, 90)
        // 2026-12-17: IOB 0.4 to 6.0, the same as 3426 (was 0.8 from 26 Oct). The median morning IOB over the 8 days to
        // 17 December was 0.39 U, so the 0.8 floor passed only 27% of loop runs.
        assertTrue(met(0.4))
        assertFalse(met(0.39))
        assertTrue(met(0.8))
        assertTrue(met(6.0))
        assertFalse(met(6.01))
    }

    // 17 Oct Live 17:05: rising, IOB 3.13, S30 116, S60 443. 17:38: falling 0.58 mmol / 5 min, IOB 3.75, S60 581.
    @Test
    fun stuckHighIsBlockedByIobFallAndSteps() {
        assertEquals("iob", stuckHighBlockReason(iob = 3.13, maxIob = 9.5, delta = 10.0, shortDelta = 9.0, steps5 = 0, steps30 = 116, steps60 = 443))
        assertEquals("fall", stuckHighBlockReason(iob = 2.0, maxIob = 9.5, delta = -10.4, shortDelta = -9.0, steps5 = 0, steps30 = 0, steps60 = 0))
        assertEquals("steps", stuckHighBlockReason(iob = 2.0, maxIob = 9.5, delta = 5.0, shortDelta = 4.0, steps5 = 0, steps30 = 0, steps60 = 581))
        assertNull(stuckHighBlockReason(iob = 2.0, maxIob = 9.5, delta = 5.0, shortDelta = 4.0, steps5 = 10, steps30 = 100, steps60 = 300))
        // A lower max IOB still gives the lower 40% ceiling
        assertEquals("iob", stuckHighBlockReason(iob = 2.5, maxIob = 6.0, delta = 5.0, shortDelta = 4.0, steps5 = 0, steps30 = 0, steps60 = 0))
        assertNull(
            stuckHighBranch(
                ready = true, bg = 160.0, iob = 2.0, maxIob = 9.5, hp = 5.5,
                delta = -10.4, shortDelta = -9.0
            )
        )
    }

    @Test
    fun fallRescueNeedsALowLongTtFastFallHighIobAndWalking() {
        val thirty = 30 * 60_000L
        // 17 Oct Live about 17:30: TT 4.0, falling 0.43 mmol / 5 min, IOB 4.2, S30 484
        assertTrue(fallRescueDue(ttLowMgdl = 72.1, ttDurationMs = thirty, iob = 4.2, delta = -7.7, steps30 = 484))
        assertFalse(fallRescueDue(ttLowMgdl = null, ttDurationMs = 0L, iob = 4.2, delta = -7.7, steps30 = 484))
        assertFalse(fallRescueDue(ttLowMgdl = 90.0, ttDurationMs = thirty, iob = 4.2, delta = -7.7, steps30 = 484))
        assertFalse(fallRescueDue(ttLowMgdl = 75.6, ttDurationMs = 5 * 60_000L, iob = 4.2, delta = -7.7, steps30 = 484))
        assertFalse(fallRescueDue(ttLowMgdl = 72.1, ttDurationMs = thirty, iob = 2.4, delta = -7.7, steps30 = 484))
        assertFalse(fallRescueDue(ttLowMgdl = 72.1, ttDurationMs = thirty, iob = 4.2, delta = -5.0, steps30 = 484))
        assertFalse(fallRescueDue(ttLowMgdl = 72.1, ttDurationMs = thirty, iob = 4.2, delta = -7.7, steps30 = 149))
    }
}
