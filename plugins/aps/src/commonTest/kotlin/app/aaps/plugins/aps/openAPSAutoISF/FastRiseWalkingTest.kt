package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The walking brake on a late fast rise, see [fastRiseWalkingCut]. The numbers are the live phone's 31 December rise:
 * max IOB 9.5 U, 692 to 962 steps in the hour from 10:43, glucose 8.5 to 11.4 mmol/L, and 183 to 459 steps in the hour
 * during the first burst at 10:23-10:27.
 */
class FastRiseWalkingTest {

    private val mmol = 18.0182

    @Test
    fun theLateBurstIsCutToTheShare() {
        // 11:01, BG 9.9, IOB 3.42, 657 steps in the hour, the taper was skipped by HpBudget
        val result = fastRiseWalkingCut(0.20, fastRise = true, bgMgdl = 9.9 * mmol, iob = 3.42, maxIob = 9.5, steps60 = 657)
        assertEquals(0.06, result.microBolus, 1e-9)
        assertEquals(0.14, result.stepCut, 1e-9)
    }

    @Test
    fun theFirstBurstIsLeftAlone() {
        // 10:25, BG 5.9, IOB 0.9, 388 steps in the hour: under the step gate and under 8.0 mmol
        val result = fastRiseWalkingCut(0.30, fastRise = true, bgMgdl = 5.9 * mmol, iob = 0.9, maxIob = 9.5, steps60 = 388)
        assertEquals(0.30, result.microBolus, 1e-9)
        assertEquals("", result.reason)
    }

    @Test
    fun walkingWithoutAFastRiseDoesNothing() {
        val result = fastRiseWalkingCut(0.20, fastRise = false, bgMgdl = 10.0 * mmol, iob = 3.5, maxIob = 9.5, steps60 = 900)
        assertEquals(0.20, result.microBolus, 1e-9)
    }

    @Test
    fun stillUnderEightButWithTheInsulinAlreadyStacked() {
        // Over 0.12 of max IOB, so the brake holds under 8.0 mmol as well
        val result = fastRiseWalkingCut(0.20, fastRise = true, bgMgdl = 7.5 * mmol, iob = 2.0, maxIob = 9.5, steps60 = 900)
        assertEquals(0.06, result.microBolus, 1e-9)
    }

    @Test
    fun aQuietHourKeepsTheWholeSmb() {
        val result = fastRiseWalkingCut(0.20, fastRise = true, bgMgdl = 10.0 * mmol, iob = 3.5, maxIob = 9.5, steps60 = 500)
        assertEquals(0.20, result.microBolus, 1e-9)
    }

    @Test
    fun theHalvingAndTheBrakeTogetherLandOnTheShare() {
        // The taper took the SMB to 0.5 of the full size, so only the rest of the way to 0.30 is left
        val result = fastRiseWalkingCut(
            0.10, fastRise = true, bgMgdl = 10.0 * mmol, iob = 3.5, maxIob = 9.5, steps60 = 900, alreadyCutTo = 0.5
        )
        assertEquals(0.06, result.microBolus, 1e-9)
    }

    @Test
    fun aHalvingThatWentFurtherIsLeftAlone() {
        val result = fastRiseWalkingCut(
            0.10, fastRise = true, bgMgdl = 10.0 * mmol, iob = 3.5, maxIob = 9.5, steps60 = 900, alreadyCutTo = 0.2
        )
        assertEquals(0.10, result.microBolus, 1e-9)
    }
}
