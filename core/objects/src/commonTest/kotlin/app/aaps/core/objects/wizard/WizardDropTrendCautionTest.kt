package app.aaps.core.objects.wizard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WizardDropTrendCautionTest {

    @Test
    fun aFastFallUnderSixHalvesTheDose() {
        assertTrue(
            WizardDropTrendCaution.applies(
                delta = -2.8,
                shortAvgDelta = -1.9,
                bgMgdl = 90.0,
                hp1Mmol = 6.0,
                iobUnits = 0.0,
                bgRiseMgdl = 40.0,
            )
        )
        // 2026-10-22: path 1 has no 5.5 mmol ceiling any more, so HP1 4.0 is enough at 5.55 mmol
        assertTrue(
            WizardDropTrendCaution.applies(
                delta = -2.8,
                shortAvgDelta = -1.9,
                bgMgdl = 100.0,
                hp1Mmol = 4.0,
                iobUnits = 4.2,
                bgRiseMgdl = 9.0,
            )
        )
    }

    @Test
    fun the22OctMealBolusAt72WithHp14WouldHaveBeenHalved() {
        // 12:57: BG 7.2, delta -0.31, short delta -0.25, long delta only -0.02 (15 minutes of fall), HP1 4.0, IOB 3.0 U
        assertTrue(
            WizardDropTrendCaution.applies(
                delta = -0.31 * 18.0182,
                shortAvgDelta = -0.25 * 18.0182,
                bgMgdl = 7.2 * 18.0182,
                hp1Mmol = 4.0,
                iobUnits = 3.0,
                bgRiseMgdl = 0.0,
            )
        )
        // The same fall with the loop still predicting 5.0 or more above 6.0 mmol: no caution
        assertFalse(
            WizardDropTrendCaution.applies(
                delta = -0.31 * 18.0182,
                shortAvgDelta = -0.25 * 18.0182,
                bgMgdl = 7.2 * 18.0182,
                hp1Mmol = 5.2,
                iobUnits = 3.0,
                bgRiseMgdl = 0.0,
            )
        )
    }

    @Test
    fun halfTheMaxBolusOnThePumpStep() {
        assertEquals(1.25, WizardDropTrendCaution.scaledMaxBolus(2.5, 0.05), 0.0001)
        assertEquals(1.2, WizardDropTrendCaution.scaledMaxBolus(2.5, 0.1), 0.0001)
        assertEquals(0.05, WizardDropTrendCaution.scaledMaxBolus(0.05, 0.05), 0.0001)
    }

    @Test
    fun aThinFallDoesNotCount() {
        // 2026-11-14: was at 3.7 mmol, which path 3 (under 5.0 and falling) now catches; 5.3 mmol is above it
        assertFalse(
            WizardDropTrendCaution.applies(
                delta = -1.4,
                shortAvgDelta = -7.0,
                bgMgdl = 95.0,
                hp1Mmol = 3.0,
                iobUnits = 0.0,
                bgRiseMgdl = 40.0,
            )
        )
    }

    @Test
    fun underFiveAndSlowlyFallingCounts() {
        // Path 3, prepare Set50% block 3: under 5.0 mmol with delta -0.05
        assertTrue(WizardDropTrendCaution.applies(delta = -0.9, shortAvgDelta = 0.0, bgMgdl = 88.0, hp1Mmol = 6.0, iobUnits = 0.0, bgRiseMgdl = 40.0))
        // Flat under 5.0, or falling at exactly 5.0: no
        assertFalse(WizardDropTrendCaution.applies(delta = -0.5, shortAvgDelta = 0.0, bgMgdl = 88.0, hp1Mmol = 6.0, iobUnits = 0.0, bgRiseMgdl = 40.0))
        assertFalse(WizardDropTrendCaution.applies(delta = -0.9, shortAvgDelta = 0.0, bgMgdl = 90.2, hp1Mmol = 6.0, iobUnits = 0.0, bgRiseMgdl = 40.0))
    }

    @Test
    fun anEveningFallUnderSevenCounts() {
        // Path 4, prepare Set50% block 4: 6.5 mmol, delta -0.20, short delta -0.10, HP1 still 5.5 (path 1 would miss it)
        fun at(minute: Int?, bg: Double = 6.5 * 18.0182) = WizardDropTrendCaution.applies(
            delta = -3.6, shortAvgDelta = -1.8, bgMgdl = bg, hp1Mmol = 5.5, iobUnits = 0.0, bgRiseMgdl = 40.0, minuteOfDay = minute,
        )
        assertTrue(at(21 * 60))
        assertTrue(at(23 * 60 + 59))
        assertFalse(at(20 * 60 + 59))
        assertFalse(at(0))
        assertFalse(at(null))
        assertFalse(at(22 * 60, bg = 7.1 * 18.0182))
    }

    @Test
    fun theActivityTempTargetCounts() {
        assertTrue(WizardDropTrendCaution.isActivityTempTarget(6.8 * 18.0, 60 * 60_000L))
        assertTrue(WizardDropTrendCaution.isActivityTempTarget(6.8 * 18.0182, 60 * 60_000L))
        // A 5 minute post-bolus 6.8 target is not activity; nor is another target
        assertFalse(WizardDropTrendCaution.isActivityTempTarget(6.8 * 18.0, 5 * 60_000L))
        assertFalse(WizardDropTrendCaution.isActivityTempTarget(7.0 * 18.0, 60 * 60_000L))
        // Path 5, ActivityProf50%: at or under 8.5 mmol and delta at most +0.1
        fun underActivity(tt: Boolean, bg: Double, delta: Double) = WizardDropTrendCaution.applies(
            delta = delta, shortAvgDelta = 0.0, bgMgdl = bg, hp1Mmol = 6.0, iobUnits = 0.0, bgRiseMgdl = 40.0, activityTempTarget = tt,
        )
        assertTrue(underActivity(tt = true, bg = 8.0 * 18.0182, delta = 1.8))
        assertFalse(underActivity(tt = false, bg = 8.0 * 18.0182, delta = 1.8))
        assertFalse(underActivity(tt = true, bg = 8.6 * 18.0182, delta = 0.0))
        assertFalse(underActivity(tt = true, bg = 8.0 * 18.0182, delta = 2.0))
    }

    @Test
    fun aFastFallWithHp1Under5CountsAboveFivePointFive() {
        assertTrue(
            WizardDropTrendCaution.applies(
                delta = -2.8,
                shortAvgDelta = -1.9,
                bgMgdl = 140.0,
                hp1Mmol = 4.9,
                iobUnits = 0.0,
                bgRiseMgdl = 40.0,
            )
        )
    }

    @Test
    fun tooMuchInsulinForTheRiseCountsWhileDeltasAreStillUp() {
        assertTrue(WizardDropTrendCaution.iobDisproportionateToRise(4.2, 9.0))
        assertFalse(
            WizardDropTrendCaution.applies(
                delta = 4.0,
                shortAvgDelta = 4.0,
                bgMgdl = 106.0,
                hp1Mmol = 7.0,
                iobUnits = 4.2,
                bgRiseMgdl = 9.0,
            )
        )
        assertTrue(
            WizardDropTrendCaution.applies(
                delta = 4.0,
                shortAvgDelta = 4.0,
                bgMgdl = 90.0,
                hp1Mmol = 7.0,
                iobUnits = 4.2,
                bgRiseMgdl = 9.0,
            )
        )
        assertFalse(WizardDropTrendCaution.iobDisproportionateToRise(0.2, 18.0))
    }

    @Test
    fun halfThePercent() {
        assertEquals(50, WizardDropTrendCaution.scaledWizPercent(100))
        assertEquals(45, WizardDropTrendCaution.scaledWizPercent(90))
    }

    @Test
    fun smallIobAtAFlatBgUnderFiveAndAHalfNoLongerCuts() {
        // 14 Dec, 18:24: BG 5.46, flat for an hour, 0.52 U IOB. Before 2026-12-14 this halved the meal bolus and the max bolus.
        assertEquals(1.0, WizardDropTrendCaution.scale(delta = -1.6, shortAvgDelta = -1.3, bgMgdl = 98.3, hp1Mmol = 5.2, iobUnits = 0.52, bgRiseMgdl = 0.0), 0.0001)
    }

    @Test
    fun pathTwoCutGrowsWithTheIobTheRiseDoesNotExplain() {
        // No rise counts as 0.1 mmol, so 0.3 U of IOB is explained. 1 U over that: no cut; 4 U over: half.
        assertEquals(1.0, WizardDropTrendCaution.path2Scale(iobUnits = 1.3, bgRiseMgdl = 0.0), 0.0001)
        assertEquals(0.75, WizardDropTrendCaution.path2Scale(iobUnits = 2.8, bgRiseMgdl = 0.0), 0.0001)
        assertEquals(0.5, WizardDropTrendCaution.path2Scale(iobUnits = 4.3, bgRiseMgdl = 0.0), 0.0001)
        // A 0.5 mmol rise explains 1.5 U: 4.2 U is 2.7 U over, a 0.72 factor, rounded to 0.70.
        assertEquals(0.7, WizardDropTrendCaution.path2Scale(iobUnits = 4.2, bgRiseMgdl = 9.0), 0.0001)
        // Path 2 needs BG under 5.5; another path still halves.
        assertEquals(1.0, WizardDropTrendCaution.scale(delta = 0.0, shortAvgDelta = 0.0, bgMgdl = 100.0, hp1Mmol = 6.0, iobUnits = 8.0, bgRiseMgdl = 0.0), 0.0001)
        assertEquals(0.5, WizardDropTrendCaution.scale(delta = -3.0, shortAvgDelta = -2.0, bgMgdl = 100.0, hp1Mmol = 6.0, iobUnits = 0.0, bgRiseMgdl = 0.0), 0.0001)
    }

    @Test
    fun maxBolusAndPercentFollowTheScale() {
        assertEquals(1.85, WizardDropTrendCaution.scaledMaxBolus(2.5, 0.05, 0.75), 0.0001)
        assertEquals(75, WizardDropTrendCaution.scaledWizPercent(100, 0.75))
        assertEquals(66, WizardDropTrendCaution.scaledWizPercent(95, 0.7))
    }

    @Test
    fun laterUnitsStartAThreeHourPlanAndAddOntoAnExistingOne() {
        // A part every 30 minutes since 2026-11-02, so a 3 hour plan has 6 parts
        val started = warsawPlanPlusUnits(null, 1.5)
        assertEquals(6, started?.numDoses)
        assertEquals(0.25, started?.perDoseInsulin ?: 0.0, 0.0001)
        val added = warsawPlanPlusUnits(started, 1.5)
        assertEquals(3.0, added?.totalInsulin ?: 0.0, 0.0001)
        assertEquals(0.5, added?.perDoseInsulin ?: 0.0, 0.0001)
    }
}
