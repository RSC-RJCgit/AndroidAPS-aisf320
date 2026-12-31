package app.aaps.plugins.aps.openAPSAutoISF

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue

class RiseReliefTest {

    // The numbers below are the live phone's 31 December rise, read from the mirrored loop results: max IOB 7.6 U,
    // so the share is 3.42 U. RiseRelief opened at 10:46 with 2.97 U on board and was still open at 11:15 with 5.13.

    @Test
    fun reliefStillWaivesTheHalvingEarlyInTheRise() {
        // 10:46, glucose 8.51 mmol/L, the point the relief was built for.
        assertTrue(riseReliefWaivesLateFastRise(iob = 2.97, maxIob = 7.6))
    }

    @Test
    fun reliefStopsWaivingTheHalvingOnceTheInsulinIsStacked() {
        // 10:49 is the first cycle over the share, and 11:08 is the end of the burst that took glucose to the peak.
        assertFalse(riseReliefWaivesLateFastRise(iob = 3.47, maxIob = 7.6))
        assertFalse(riseReliefWaivesLateFastRise(iob = 5.09, maxIob = 7.6))
    }

    @Test
    fun theShareIsReadFromMaxIobAndNotAFixedNumberOfUnits() {
        // 3.47 U holds the relief open on a larger max IOB, where it is a smaller share.
        assertTrue(riseReliefWaivesLateFastRise(iob = 3.47, maxIob = 12.0))
        assertFalse(riseReliefWaivesLateFastRise(iob = 3.47, maxIob = 7.0))
    }

    @Test
    fun anUnknownMaxIobLeavesTheReliefAsItWas() {
        assertTrue(riseReliefWaivesLateFastRise(iob = 5.09, maxIob = 0.0))
    }
}
