package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** 13 Dec Live: BG sat at 6.4-7.1 overnight and a 0.14-0.23 SMB ratio kept almost every SMB under one pump step. */
class NightSmbRatioFloorTest {

    private val mgdl = 18.0

    @Test fun raisesTheRatioOnTheLive13DecNight() {
        // 13 Dec Live 05:20: BG 6.9, Delta -0.01, IOB 0.27, ratio 0.15
        assertThat(nightSmbRatioFloor(0.15, 5, 6.9 * mgdl, -0.01 * mgdl, 0.0, 0.27)).isEqualTo(0.3)
        assertThat(nightSmbRatioFloor(0.12, 23, 6.5 * mgdl, 0.0, 0.0, 0.5)).isEqualTo(0.3)
    }

    @Test fun neverLowersAHigherRatio() {
        assertThat(nightSmbRatioFloor(0.5, 2, 7.0 * mgdl, 0.0, 0.0, 0.2)).isEqualTo(0.5)
    }

    @Test fun keepsTheRatioOutsideTheRule() {
        assertThat(nightSmbRatioFloor(0.15, 7, 7.0 * mgdl, 0.0, 0.0, 0.2)).isEqualTo(0.15)  // day
        assertThat(nightSmbRatioFloor(0.15, 22, 7.0 * mgdl, 0.0, 0.0, 0.2)).isEqualTo(0.15)
        assertThat(nightSmbRatioFloor(0.15, 3, 6.4 * mgdl, 0.0, 0.0, 0.2)).isEqualTo(0.15)  // BG under 6.5
        assertThat(nightSmbRatioFloor(0.15, 3, 7.6 * mgdl, 0.0, 0.0, 0.2)).isEqualTo(0.15)  // BG over 7.5
        assertThat(nightSmbRatioFloor(0.15, 3, 7.0 * mgdl, -0.05 * mgdl, 0.0, 0.2)).isEqualTo(0.15)  // falling
        assertThat(nightSmbRatioFloor(0.15, 3, 7.0 * mgdl, 0.0, -0.06 * mgdl, 0.2)).isEqualTo(0.15)
        assertThat(nightSmbRatioFloor(0.15, 3, 7.0 * mgdl, 0.0, 0.0, 1.0)).isEqualTo(0.15)  // IOB 1 U
    }
}
