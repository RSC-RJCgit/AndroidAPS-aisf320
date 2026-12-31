package app.aaps.core.objects.wizard

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 31 Dec Live 10:23-11:15: 3.45 U of SMB went in between 5.5 and 11.4 mmol and glucose then fell to 3.25. Only half a
 * protein/fat part goes in while BG is still under 9.0, see [fpuBelowNineFactor].
 */
class FpuBelowNineTest {

    private val mmol = 18.016

    @Test fun halfThePartWhileStillUnderNine() {
        assertEquals(0.5, fpuBelowNineFactor(8.0 * mmol))
        assertEquals(0.5, fpuBelowNineFactor(5.5 * mmol))
    }

    @Test fun theWholePartAtNineAndAbove() {
        assertEquals(1.0, fpuBelowNineFactor(9.0 * mmol))
        assertEquals(1.0, fpuBelowNineFactor(12.0 * mmol))
    }

    @Test fun aMissingReadingLeavesThePartWhole() {
        // The caller stops on a missing or stale reading of its own, so this only guards the contract
        assertEquals(1.0, fpuBelowNineFactor(null))
    }

    @Test fun theShareIsTheOneTheHelperPublishes() {
        assertEquals(FPU_BELOW_NINE_SHARE, fpuBelowNineFactor(7.0 * mmol))
    }
}
