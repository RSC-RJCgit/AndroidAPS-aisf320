package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals

/** 12 Dec 09:25-09:30 Live (v3): a short BG dip drove acce_ISF below zero and the forecast ISF to 15.7 mmol/U. */
class AcceBrakeFloorTest {

    private val mgdl = 18.0

    @Test fun negativeAcceIsfFromShortDipIsRaisedToFloor() {
        assertEquals(ACCE_ISF_MIN, flooredAcceIsf(-0.72))
        assertEquals(ACCE_ISF_MIN, flooredAcceIsf(-0.47))
        assertEquals(ACCE_ISF_MIN, flooredAcceIsf(0.25))
    }

    @Test fun normalBrakeAndBoostAreNotChanged() {
        assertEquals(0.77, flooredAcceIsf(0.77))
        assertEquals(1.0, flooredAcceIsf(1.0))
        assertEquals(5.59, flooredAcceIsf(5.59))
    }

    @Test fun forecastNeverUsesWeakerIsfThanProfile() {
        assertEquals(4.7 * mgdl, cappedPredSens(15.7 * mgdl, 4.7 * mgdl))
        assertEquals(4.7 * mgdl, cappedPredSens(8.4 * mgdl, 4.7 * mgdl))
    }

    @Test fun forecastKeepsStrongerAutoIsfIsf() {
        assertEquals(2.2 * mgdl, cappedPredSens(2.2 * mgdl, 4.7 * mgdl))
    }
}
