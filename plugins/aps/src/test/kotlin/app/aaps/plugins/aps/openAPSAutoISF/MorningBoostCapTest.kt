package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** 15 Dec Live 09:11: a 1.5 U first-rise boost at BG 7.0, no steps since 03:00. In the morning a boost is at most 15% of max IOB. */
class MorningBoostCapTest {

    private val mmol = 18.0182

    @Test fun capIsFifteenPercentOfMaxIob() {
        val cap = morningBoostCapU(9 * 60 + 11, noStepsSince3Am = true, bgMgdl = 7.0 * mmol, maxIob = 9.5)
        assertThat(cap!!).isWithin(0.001).of(1.425)
    }

    @Test fun onlyFrom3To11() {
        assertThat(morningBoostCapU(3 * 60, true, 7.0 * mmol, 9.5)).isNotNull()
        assertThat(morningBoostCapU(10 * 60 + 59, true, 7.0 * mmol, 9.5)).isNotNull()
        assertThat(morningBoostCapU(11 * 60, true, 7.0 * mmol, 9.5)).isNull()
        assertThat(morningBoostCapU(2 * 60 + 59, true, 7.0 * mmol, 9.5)).isNull()
    }

    @Test fun stepsOrBgOver7point5EndIt() {
        assertThat(morningBoostCapU(9 * 60, noStepsSince3Am = false, bgMgdl = 7.0 * mmol, maxIob = 9.5)).isNull()
        assertThat(morningBoostCapU(9 * 60, true, 7.5 * mmol, 9.5)).isNotNull() // shown as 7.5
        assertThat(morningBoostCapU(9 * 60, true, 7.6 * mmol, 9.5)).isNull()
    }
}
