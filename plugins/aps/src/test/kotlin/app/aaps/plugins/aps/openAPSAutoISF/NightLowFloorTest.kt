package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** 13 Dec Live: Profile70/80 all night with Dev +0.2 to +3.6 and BG 6.5-7.1. */
class NightLowFloorTest {

    @Test fun liftsLowTierAOrBWhileDevIsPositive() {
        assertThat(nightLowFloorMinutes(2 * 60 + 3, 4.0, 0, plainPermanent100 = true, noRecentLow = true)).isEqualTo(30)
        assertThat(nightLowFloorMinutes(0, 15.0, 1, plainPermanent100 = true, noRecentLow = true)).isEqualTo(30)
    }

    @Test fun endsAt6() {
        assertThat(nightLowFloorMinutes(5 * 60 + 50, 6.0, 1, plainPermanent100 = true, noRecentLow = true)).isEqualTo(10)
        assertThat(nightLowFloorMinutes(5 * 60 + 58, 6.0, 1, plainPermanent100 = true, noRecentLow = true)).isEqualTo(5)
        assertThat(nightLowFloorMinutes(6 * 60, 6.0, 1, plainPermanent100 = true, noRecentLow = true)).isNull()
        assertThat(nightLowFloorMinutes(23 * 60 + 30, 6.0, 1, plainPermanent100 = true, noRecentLow = true)).isNull()
    }

    @Test fun staysOffOutsideTheRule() {
        assertThat(nightLowFloorMinutes(120, 0.0, 0, plainPermanent100 = true, noRecentLow = true)).isNull()  // Dev not positive
        assertThat(nightLowFloorMinutes(120, null, 0, plainPermanent100 = true, noRecentLow = true)).isNull()
        assertThat(nightLowFloorMinutes(120, 4.0, 2, plainPermanent100 = true, noRecentLow = true)).isNull()  // already Profile90
        assertThat(nightLowFloorMinutes(120, 4.0, -1, plainPermanent100 = true, noRecentLow = true)).isNull() // Standard or other
        assertThat(nightLowFloorMinutes(120, 4.0, 0, plainPermanent100 = false, noRecentLow = true)).isNull() // Set50 or timed
        assertThat(nightLowFloorMinutes(120, 4.0, 0, plainPermanent100 = true, noRecentLow = false)).isNull() // low in last hour
    }
}
