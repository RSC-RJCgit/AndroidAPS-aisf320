package app.aaps.core.objects.wizard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The falling-BG caution's path 2 is scaled since 2026-12-14: the cut grows with the IOB the rise does not explain. */
class WizardDropTrendCautionScaleTest {

    private val mgdl = 18.0182

    @Test
    fun smallIobAtAFlatBgUnderFiveAndAHalfNoLongerCuts() {
        // 14 Dec, 18:24: BG 5.46, flat for an hour, 0.52 U IOB. Before, this halved the meal bolus and the max bolus.
        val scale = WizardDropTrendCaution.scale(delta = -1.6, shortAvgDelta = -1.3, bgMgdl = 98.3, hp1Mmol = 4.9, iobUnits = 0.52, bgRiseMgdl = 0.0)
        assertEquals(1.0, scale, 0.0001)
        assertFalse(WizardDropTrendCaution.applies(delta = -1.6, shortAvgDelta = -1.3, bgMgdl = 98.3, hp1Mmol = 4.9, iobUnits = 0.52, bgRiseMgdl = 0.0))
    }

    @Test
    fun theCutGrowsWithTheIobTheRiseDoesNotExplain() {
        // No rise counts as 0.1 mmol, so 0.3 U of IOB is explained. 1 U over that: no cut; 4 U over: the full cut.
        assertEquals(1.0, WizardDropTrendCaution.path2Scale(iobUnits = 1.3, bgRiseMgdl = 0.0), 0.0001)
        assertEquals(0.75, WizardDropTrendCaution.path2Scale(iobUnits = 2.8, bgRiseMgdl = 0.0), 0.0001)
        assertEquals(0.5, WizardDropTrendCaution.path2Scale(iobUnits = 4.3, bgRiseMgdl = 0.0), 0.0001)
        assertEquals(0.5, WizardDropTrendCaution.path2Scale(iobUnits = 8.0, bgRiseMgdl = 0.0), 0.0001)
        // A 0.5 mmol rise explains 1.5 U: 4.2 U is 2.7 U over, a 0.72 factor, rounded to 0.70.
        assertEquals(0.7, WizardDropTrendCaution.path2Scale(iobUnits = 4.2, bgRiseMgdl = 0.5 * mgdl), 0.0001)
        assertTrue(WizardDropTrendCaution.applies(delta = 0.0, shortAvgDelta = 0.0, bgMgdl = 95.0, hp1Mmol = 6.0, iobUnits = 2.8, bgRiseMgdl = 0.0))
    }

    @Test
    fun pathTwoStillNeedsBgUnderFiveAndAHalf() {
        assertEquals(1.0, WizardDropTrendCaution.scale(delta = 0.0, shortAvgDelta = 0.0, bgMgdl = 100.0, hp1Mmol = 6.0, iobUnits = 8.0, bgRiseMgdl = 0.0), 0.0001)
    }

    @Test
    fun aFastFallStillHalves() {
        assertEquals(0.5, WizardDropTrendCaution.scale(delta = -3.0, shortAvgDelta = -2.0, bgMgdl = 100.0, hp1Mmol = 6.0, iobUnits = 0.0, bgRiseMgdl = 0.0), 0.0001)
    }

    @Test
    fun maxBolusWizPercentAndTheFullNeedFollowTheScale() {
        assertEquals(1.85, WizardDropTrendCaution.scaledMaxBolus(2.5, 0.05, 0.75), 0.0001)
        assertEquals(1.25, WizardDropTrendCaution.scaledMaxBolus(2.5, 0.05, 0.5), 0.0001)
        assertEquals(2.5, WizardDropTrendCaution.scaledMaxBolus(2.5, 0.05, 1.0), 0.0001)
        assertEquals(75, WizardDropTrendCaution.scaledWizPercent(100, 0.75))
        assertEquals(50, WizardDropTrendCaution.scaledWizPercent(100, 0.5))
    }

    @Test
    fun theRealNeedAddsOnlyWhatThePercentCutRemoved() {
        // 14 Dec 18:24: the % box was ticked, so the percent stayed 95; only the max bolus was cut. Nothing to add: the
        // real need is the 3.65 U dose, not 3.65 / 0.5 = 7.30 U.
        assertEquals(0.0, WizardDropTrendCaution.percentCut(totalBeforePercent = 4.35, percentWithoutCaution = 95.0, percentUsed = 95.0), 0.0001)
        // The same meal with the percent halved by the caution (95 -> 47): 48% of 4.35 U is added back.
        assertEquals(2.088, WizardDropTrendCaution.percentCut(totalBeforePercent = 4.35, percentWithoutCaution = 95.0, percentUsed = 47.0), 0.0001)
        assertEquals(0.0, WizardDropTrendCaution.percentCut(totalBeforePercent = 0.0, percentWithoutCaution = 95.0, percentUsed = 47.0), 0.0001)
    }
}
