package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import kotlin.math.floor

/** A2: only the first UAM boost of a rise gets 90% of InsReq and skips the stacking trim and the 30/10 min caps. */
class FirstRiseBoostTest {

    @Test fun noBoostInTheLastHourMakesTheNextBoostTheFirstOfARise() {
        assertThat(firstRiseBoostAllowed(Int.MAX_VALUE)).isTrue()
        assertThat(firstRiseBoostAllowed(60)).isTrue()
    }

    @Test fun aBoostInTheLastHourKeepsTheUsualBoost() {
        assertThat(firstRiseBoostAllowed(59)).isFalse()
        assertThat(firstRiseBoostAllowed(20)).isFalse()
    }

    @Test fun theShareIsNinetyPercent() {
        // 14 Dec Live 12:40: InsReq 1.71 U -> 1.54 U, 1.5 U after rounding to the 0.05 U pump step
        assertThat(FIRST_RISE_BOOST_SHARE).isEqualTo(0.9)
        assertThat(floor(1.71 * FIRST_RISE_BOOST_SHARE * 20.0) / 20.0).isWithin(0.001).of(1.5)
    }
}
