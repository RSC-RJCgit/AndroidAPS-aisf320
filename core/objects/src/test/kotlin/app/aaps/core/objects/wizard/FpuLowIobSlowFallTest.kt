package app.aaps.core.objects.wizard

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** 13 Dec Live 01:52-02:12: the last protein/fat part was cancelled at BG 6.4-6.7 while only slowly falling, IOB 0.2-0.4 U. */
class FpuLowIobSlowFallTest {

    private val mmol = 18.0

    @Test fun passesTheLive13DecFpu6Case() {
        // 13 Dec Live 01:52: BG 6.67, Delta -0.05, SDelta -0.04, IOB 0.44; 02:12: BG 6.39, Delta -0.06, SDelta -0.05, IOB 0.23
        assertThat(fpuLowIobSlowFallAllows(6.67 * mmol, -0.05 * mmol, -0.04 * mmol, 0.44)).isTrue()
        assertThat(fpuLowIobSlowFallAllows(6.39 * mmol, -0.06 * mmol, -0.05 * mmol, 0.23)).isTrue()
    }

    @Test fun blocksBelow6OrFasterFallOrIob1() {
        assertThat(fpuLowIobSlowFallAllows(5.9 * mmol, 0.0, 0.0, 0.2)).isFalse()
        assertThat(fpuLowIobSlowFallAllows(6.5 * mmol, -0.13 * mmol, -0.05 * mmol, 0.2)).isFalse()
        assertThat(fpuLowIobSlowFallAllows(6.5 * mmol, -0.05 * mmol, -0.11 * mmol, 0.2)).isFalse()
        assertThat(fpuLowIobSlowFallAllows(6.5 * mmol, 0.0, 0.0, 1.0)).isFalse()
        assertThat(fpuLowIobSlowFallAllows(null, 0.0, 0.0, 0.2)).isFalse()
        assertThat(fpuLowIobSlowFallAllows(6.5 * mmol, 0.0, 0.0, null)).isFalse()
    }
}
