package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TargetOffsetTest {

    /**
     * The band is built on the profile's target and on nothing else (2026-12-30, per explicit request).
     *
     * Until then the base was a table of hard-coded hours whenever a temp target was set, and no test covered that
     * branch, which is how the table could drift away from the profile's schedule without anything going red.
     */
    @Test
    fun theBandSitsOnTheProfileTarget() {
        val low = targetOffset(
            smbDeliveryRatioMax = 0.5,
            todOffsetMgdl = 0.0,
            mildOffsetZero = false,
            profileTargetBg = 86.4, // 4.8 mmol
            bg = 95.0,
            cob = 0.0,
            carbAgeMin = 363.0,
        )
        assertEquals(86.4, low.targetBgOrig)
        assertEquals(95.4, low.targetBgOffset)

        // A different profile target moves the band with it, by the same amount and nothing else.
        val high = targetOffset(
            smbDeliveryRatioMax = 0.5,
            todOffsetMgdl = 0.0,
            mildOffsetZero = false,
            profileTargetBg = 97.2, // 5.4 mmol
            bg = 95.0,
            cob = 0.0,
            carbAgeMin = 363.0,
        )
        assertEquals(97.2, high.targetBgOrig)
        assertEquals(106.2, high.targetBgOffset)
    }

    @Test
    fun mildOffsetZeroClearsTheRatioOffset() {
        val open = targetOffset(
            smbDeliveryRatioMax = 0.5,
            todOffsetMgdl = 0.0,
            mildOffsetZero = false,
            profileTargetBg = 90.0,
            bg = 95.0,
            cob = 0.0,
            carbAgeMin = 363.0,
        )
        assertEquals(9.0, open.varOffset)
        assertEquals(99.0, open.targetBgOffset)
        assertTrue(open.offsetSoZeroSmb)

        val closed = targetOffset(
            smbDeliveryRatioMax = 0.5,
            todOffsetMgdl = 0.0,
            mildOffsetZero = true,
            profileTargetBg = 90.0,
            bg = 95.0,
            cob = 0.0,
            carbAgeMin = 363.0,
        )
        assertEquals(0.0, closed.varOffset)
        assertEquals(90.0, closed.targetBgOffset)
        assertFalse(closed.offsetSoZeroSmb)
        val underTarget = targetOffset(
            smbDeliveryRatioMax = 0.5,
            todOffsetMgdl = 0.0,
            mildOffsetZero = true,
            profileTargetBg = 90.0,
            bg = 85.0,
            cob = 0.0,
            carbAgeMin = 363.0,
        )
        assertTrue(underTarget.offsetSoZeroSmb)
    }

    @Test
    fun carbsInTheBandHalveTheSmbUnlessARiseFired() {
        val offset = targetOffset(
            smbDeliveryRatioMax = 1.0,
            todOffsetMgdl = 0.0,
            mildOffsetZero = false,
            profileTargetBg = 90.0,
            bg = 100.0,
            cob = 20.0,
            carbAgeMin = 10.0,
        )
        val halved = applyTargetOffsetToSmb(0.2, 100.0, offset, 20.0, skipCarbBand = false, mildOffsetZero = false)
        assertEquals(0.1, halved.first)
        val kept = applyTargetOffsetToSmb(0.2, 100.0, offset, 20.0, skipCarbBand = true, mildOffsetZero = false)
        assertEquals(0.2, kept.first)
    }

    @Test
    fun timeOfDayOffsetAddsOnlyInTheStoredWindows() {
        assertEquals(0.4, todOffsetMmol(1, 0.4, 0.2, -0.3, 0.6, -0.2, 0.1, 0.3, -0.4))
        assertEquals(0.2, todOffsetMmol(3, 0.4, 0.2, -0.3, 0.6, -0.2, 0.1, 0.3, -0.4))
        assertEquals(-0.3, todOffsetMmol(5, 0.4, 0.2, -0.3, 0.6, -0.2, 0.1, 0.3, -0.4))
        assertEquals(0.6, todOffsetMmol(7, 0.4, 0.2, -0.3, 0.6, -0.2, 0.1, 0.3, -0.4))
        assertEquals(-0.2, todOffsetMmol(10, 0.4, 0.2, -0.3, 0.6, -0.2, 0.1, 0.3, -0.4))
        assertEquals(0.1, todOffsetMmol(15, 0.4, 0.2, -0.3, 0.6, -0.2, 0.1, 0.3, -0.4))
        assertEquals(0.3, todOffsetMmol(19, 0.4, 0.2, -0.3, 0.6, -0.2, 0.1, 0.3, -0.4))
        assertEquals(-0.4, todOffsetMmol(23, 0.4, 0.2, -0.3, 0.6, -0.2, 0.1, 0.3, -0.4))
        val offset = targetOffset(
            smbDeliveryRatioMax = 0.5,
            todOffsetMgdl = 0.4 * 18.0,
            mildOffsetZero = false,
            profileTargetBg = 90.0,
            bg = 95.0,
            cob = 0.0,
            carbAgeMin = 363.0,
        )
        assertEquals(16.2, offset.varOffset, 0.0001)
    }

    @Test
    fun simpleOffsetUsesThePreferenceInsteadOfTheDeliveryRatio() {
        val offset = targetOffset(
            smbDeliveryRatioMax = 0.5,
            todOffsetMgdl = 0.0,
            mildOffsetZero = false,
            profileTargetBg = 90.0,
            bg = 95.0,
            cob = 0.0,
            carbAgeMin = 363.0,
            smbOffsetOverrideMmol = 0.8,
        )
        assertEquals(14.4, offset.varOffset, 0.0001)
        assertEquals(104.4, offset.targetBgOffset, 0.0001)
    }
}
