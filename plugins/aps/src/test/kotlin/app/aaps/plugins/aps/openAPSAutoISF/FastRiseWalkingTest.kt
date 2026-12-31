package app.aaps.plugins.aps.openAPSAutoISF

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The walking brake on a late fast rise, see [fastRiseWalkingFactor]. The numbers are the live phone's 31 December rise:
 * max IOB 9.5 U, 692 to 962 steps in the hour from 10:43, glucose 8.5 to 11.4 mmol/L, and 183 to 459 steps in the hour
 * during the first burst at 10:23-10:27.
 */
class FastRiseWalkingTest {

    private val mmol = 18.0182

    @Test fun theLateBurstIsCutToTheShare() {
        // 11:01, BG 9.9, IOB 3.42, 657 steps in the hour, the taper was skipped by HpBudget
        val factor = fastRiseWalkingFactor(fastRise = true, bgMgdl = 9.9 * mmol, iob = 3.42, maxIob = 9.5, steps60 = 657)
        assertEquals(FAST_RISE_WALKING_SHARE, factor)
    }

    @Test fun theFirstBurstIsLeftAlone() {
        // 10:25, BG 5.9, IOB 0.9, 388 steps in the hour: under the step gate and under 8.0 mmol
        val factor = fastRiseWalkingFactor(fastRise = true, bgMgdl = 5.9 * mmol, iob = 0.9, maxIob = 9.5, steps60 = 388)
        assertEquals(1.0, factor)
    }

    @Test fun walkingWithoutAFastRiseDoesNothing() {
        val factor = fastRiseWalkingFactor(fastRise = false, bgMgdl = 10.0 * mmol, iob = 3.5, maxIob = 9.5, steps60 = 900)
        assertEquals(1.0, factor)
    }

    @Test fun stillUnderEightButWithTheInsulinAlreadyStacked() {
        // Over 0.12 of max IOB, so the brake holds under 8.0 mmol as well
        val factor = fastRiseWalkingFactor(fastRise = true, bgMgdl = 7.5 * mmol, iob = 2.0, maxIob = 9.5, steps60 = 900)
        assertEquals(FAST_RISE_WALKING_SHARE, factor)
    }

    @Test fun aQuietHourKeepsTheWholeSmb() {
        val factor = fastRiseWalkingFactor(fastRise = true, bgMgdl = 10.0 * mmol, iob = 3.5, maxIob = 9.5, steps60 = 500)
        assertEquals(1.0, factor)
    }

    @Test fun missingStepsCountAsNone() {
        val factor = fastRiseWalkingFactor(fastRise = true, bgMgdl = 10.0 * mmol, iob = 3.5, maxIob = 9.5, steps60 = null)
        assertEquals(1.0, factor)
    }

    @Test fun theHalvingAndTheBrakeTogetherLandOnTheShare() {
        // The taper took the SMB to 0.5 of the full size, so only the rest of the way to 0.30 is left
        val factor = fastRiseWalkingFactor(
            fastRise = true, bgMgdl = 10.0 * mmol, iob = 3.5, maxIob = 9.5, steps60 = 900, alreadyCutTo = 0.5
        )
        assertEquals(FAST_RISE_WALKING_SHARE, 0.5 * factor, 1e-9)
    }

    @Test fun aHalvingThatWentFurtherIsLeftAlone() {
        val factor = fastRiseWalkingFactor(
            fastRise = true, bgMgdl = 10.0 * mmol, iob = 3.5, maxIob = 9.5, steps60 = 900, alreadyCutTo = 0.2
        )
        assertEquals(1.0, factor)
    }
}
