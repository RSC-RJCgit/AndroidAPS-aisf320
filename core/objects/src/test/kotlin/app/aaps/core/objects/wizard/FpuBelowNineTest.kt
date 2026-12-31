package app.aaps.core.objects.wizard

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * 31 Dec Live 10:23-11:15: 3.45 U of SMB went in between 5.5 and 11.4 mmol and glucose then fell to 3.25. Only half a
 * protein/fat part goes in while BG is still under 9.0, see [fpuBelowNineFactor].
 */
class FpuBelowNineTest {

    private val mmol = 18.016

    @Test fun halfThePartWhileStillUnderNine() {
        assertThat(fpuBelowNineFactor(8.0 * mmol)).isEqualTo(0.5)
        assertThat(fpuBelowNineFactor(5.5 * mmol)).isEqualTo(0.5)
    }

    @Test fun theWholePartAtNineAndAbove() {
        assertThat(fpuBelowNineFactor(9.0 * mmol)).isEqualTo(1.0)
        assertThat(fpuBelowNineFactor(12.0 * mmol)).isEqualTo(1.0)
    }

    @Test fun aMissingReadingLeavesThePartWhole() {
        // The caller stops on a missing or stale reading of its own, so this only guards the contract
        assertThat(fpuBelowNineFactor(null)).isEqualTo(1.0)
    }

    @Test fun theShareIsTheOneTheHelperPublishes() {
        assertThat(fpuBelowNineFactor(7.0 * mmol)).isEqualTo(FPU_BELOW_NINE_SHARE)
    }
}
