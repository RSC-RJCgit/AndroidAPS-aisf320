package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 13 Dec Live: Profile70/80 all night with Dev +0.2 to +3.6 and BG 6.5-7.1. */
class NightLowFloorTest {

    @Test fun liftsLowTierAOrBWhileDevIsPositive() {
        assertEquals(30, nightLowFloorMinutes(2 * 60 + 3, 4.0, 0, plainPermanent100 = true, noRecentLow = true))
        assertEquals(30, nightLowFloorMinutes(0, 15.0, 1, plainPermanent100 = true, noRecentLow = true))
    }

    @Test fun endsAt6() {
        assertEquals(10, nightLowFloorMinutes(5 * 60 + 50, 6.0, 1, plainPermanent100 = true, noRecentLow = true))
        assertEquals(5, nightLowFloorMinutes(5 * 60 + 58, 6.0, 1, plainPermanent100 = true, noRecentLow = true))
        assertNull(nightLowFloorMinutes(6 * 60, 6.0, 1, plainPermanent100 = true, noRecentLow = true))
        assertNull(nightLowFloorMinutes(23 * 60 + 30, 6.0, 1, plainPermanent100 = true, noRecentLow = true))
    }

    @Test fun staysOffOutsideTheRule() {
        assertNull(nightLowFloorMinutes(120, 0.0, 0, plainPermanent100 = true, noRecentLow = true))  // Dev not positive
        assertNull(nightLowFloorMinutes(120, null, 0, plainPermanent100 = true, noRecentLow = true))
        assertNull(nightLowFloorMinutes(120, 4.0, 2, plainPermanent100 = true, noRecentLow = true))  // already Profile90
        assertNull(nightLowFloorMinutes(120, 4.0, -1, plainPermanent100 = true, noRecentLow = true)) // Standard or other
        assertNull(nightLowFloorMinutes(120, 4.0, 0, plainPermanent100 = false, noRecentLow = true)) // Set50 or timed
        assertNull(nightLowFloorMinutes(120, 4.0, 0, plainPermanent100 = true, noRecentLow = false)) // low in last hour
    }
}
