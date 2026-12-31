package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NightTest {

    @Test
    fun acceUpFiresInTheDaytime() {
        assertTrue(acceUp(minuteOfDay = 10 * 60))
        assertFalse(acceUp(minuteOfDay = 3 * 60))
    }

    @Test
    fun exerciseLimitNeedsAFastRiseAndManySteps() {
        assertTrue(exerciseLimitShouldFire(ready = true, bg = 130.0, delta = 8.0, steps60 = 1000))
        assertFalse(exerciseLimitShouldFire(ready = true, bg = 130.0, delta = 8.0, steps60 = 999))
    }

    @Test
    fun nightCeilingLowersBoth() {
        val cap = nightIobCeiling(
            ready = true,
            minuteOfDay = 3 * 60,
            steps60 = 0,
            iobTh = 70,
            acce = 0.50,
            cobSustained = false,
        )
        assertEquals(22, cap?.iob)
        assertEquals(0.35, cap?.acce)
    }

    @Test
    fun nightCeilingRelaxesIobOnly() {
        val cap = nightIobCeiling(
            ready = true,
            minuteOfDay = 3 * 60,
            steps60 = 0,
            iobTh = 70,
            acce = 0.50,
            cobSustained = true,
        )
        assertEquals(35, cap?.iob)
        assertEquals(0.35, cap?.acce)
    }

    /** A confirmed stuck high gets the same relaxed 35 as a meal, and the acceleration cap is still applied. */
    @Test
    fun theCeilingRelaxesTo35ForAConfirmedStuckHigh() {
        val cap = nightIobCeiling(
            ready = true,
            minuteOfDay = 3 * 60,
            steps60 = 0,
            iobTh = 70,
            acce = 0.50,
            cobSustained = false,
            stuckHighOverBar = true,
        )
        assertEquals(35, cap?.iob)
        assertEquals(0.35, cap?.acce)
    }

    /** Without the stuck high the cap is the usual 22, so the relaxation is the only thing that changed. */
    @Test
    fun theCeilingStaysAt22WithoutAStuckHigh() {
        val cap = nightIobCeiling(
            ready = true,
            minuteOfDay = 3 * 60,
            steps60 = 0,
            iobTh = 35,
            acce = 0.30,
            cobSustained = false,
            stuckHighOverBar = false,
        )
        assertEquals(22, cap?.iob)
    }

    @Test
    fun nightCeilingStaysAboveIobOnAHighRise() {
        val cap = nightIobCeiling(
            ready = true,
            minuteOfDay = 30,
            steps60 = 0,
            iobTh = 45,
            acce = 0.50,
            cobSustained = false,
            holdAboveIob = nightRiseHoldsIobLimit(
                delta = 0.66 * 18.0182,
                shortDelta = 0.61 * 18.0182,
                longDelta = 0.42 * 18.0182,
                bg = 10.0 * 18.0182,
                bolusAgeMinutes = 400,
                carbAgeMinutes = 400,
            ),
            iob = 5.05,
            maxIob = 9.49,
            reduction = 1.0,
        )
        assertEquals(54, cap?.iob)
        assertEquals(0.35, cap?.acce)
        val units = 54 / 100.0 * 9.49
        assertTrue(units > 5.05)
    }

    @Test
    fun nightCeilingStillDropsWhenTheRiseHasStopped() {
        val cap = nightIobCeiling(
            ready = true,
            minuteOfDay = 30,
            steps60 = 0,
            iobTh = 45,
            acce = 0.50,
            cobSustained = false,
            holdAboveIob = nightRiseHoldsIobLimit(
                delta = -0.2 * 18.0182,
                shortDelta = 0.3 * 18.0182,
                longDelta = 0.3 * 18.0182,
                bg = 11.0 * 18.0182,
                bolusAgeMinutes = 20,
                carbAgeMinutes = 20,
            ),
            iob = 5.05,
            maxIob = 9.49,
            reduction = 1.0,
        )
        assertEquals(22, cap?.iob)
    }

    @Test
    fun nightRiseHoldOpensForARecentBolusUnderNineFive() {
        assertTrue(
            nightRiseHoldsIobLimit(
                delta = 0.3 * 18.0182,
                shortDelta = 0.3 * 18.0182,
                longDelta = 0.2 * 18.0182,
                bg = 8.0 * 18.0182,
                bolusAgeMinutes = 149,
                carbAgeMinutes = null,
            )
        )
        assertFalse(
            nightRiseHoldsIobLimit(
                delta = 0.3 * 18.0182,
                shortDelta = 0.3 * 18.0182,
                longDelta = 0.2 * 18.0182,
                bg = 8.0 * 18.0182,
                bolusAgeMinutes = 150,
                carbAgeMinutes = 150,
            )
        )
    }

    @Test
    fun nightRiseHoldNeedsAllThreeDeltas() {
        val bg = 10.5 * 18.0182
        assertFalse(
            nightRiseHoldsIobLimit(
                delta = 0.16 * 18.0182,
                shortDelta = 0.23 * 18.0182,
                longDelta = 0.29 * 18.0182,
                bg = bg,
                bolusAgeMinutes = 400,
                carbAgeMinutes = null,
            )
        )
        assertTrue(
            nightRiseHoldsIobLimit(
                delta = 0.24 * 18.0182,
                shortDelta = 0.23 * 18.0182,
                longDelta = 0.30 * 18.0182,
                bg = bg,
                bolusAgeMinutes = 400,
                carbAgeMinutes = null,
            )
        )
        assertFalse(
            nightRiseHoldsIobLimit(
                delta = 0.4 * 18.0182,
                shortDelta = 0.2 * 18.0182,
                longDelta = 0.3 * 18.0182,
                bg = bg,
                bolusAgeMinutes = 400,
                carbAgeMinutes = null,
            )
        )
        assertFalse(
            nightRiseHoldsIobLimit(
                delta = 0.4 * 18.0182,
                shortDelta = 0.4 * 18.0182,
                longDelta = 0.1 * 18.0182,
                bg = bg,
                bolusAgeMinutes = 400,
                carbAgeMinutes = null,
            )
        )
    }

    @Test
    fun nightCeilingYieldsToSteps() {
        assertNull(
            nightIobCeiling(
                ready = true,
                minuteOfDay = 5 * 60,
                steps60 = 100,
                iobTh = 70,
                acce = 0.50,
                cobSustained = false,
            )
        )
    }

    @Test
    fun nightAcceStaysClosedOnceTheBandIs22() {
        assertTrue(nightAcce(iobTh = 30))
        assertFalse(nightAcce(iobTh = 22))
    }

    @Test
    fun twilightNeedsAQuietFall() {
        assertTrue(
            twilightTh15ShouldFire(
                ready = true,
                minuteOfDay = 7 * 60,
                steps60 = 0,
                bg = 110.0,
                ttActive = false,
                iobTh = 22,
                steroidsOff = true,
                delta = 0.0,
            )
        )
    }

    @Test
    fun semiTwilightHighGlucoseBlock() {
        assertEquals("2", semiTwilightBlock(
            ready = true,
            minuteOfDay = 4 * 60,
            steps180 = 0,
            bg = 190.0,
            delta = 0.0,
            shortDelta = 0.0,
            longDelta = 0.0,
            ttActive = false,
            iobTh = 22,
            acce = 0.02,
            steroidsOff = true,
        ))
    }

    private fun acceUp(minuteOfDay: Int): Boolean =
        acceUpShouldFire(
            ready = true,
            minuteOfDay = minuteOfDay,
            acce = 0.45,
            bg = 120.0,
            profilePercent = 100,
            ttActive = false,
            noMjRemains = true,
            steroidsOn = false,
        )

    private fun nightAcce(iobTh: Int): Boolean =
        nightAcceShouldFire(
            ready = true,
            minuteOfDay = 2 * 60,
            iobTh = iobTh,
            cob = 0.0,
            ttActive = false,
            bg = 100.0,
            steroidsOff = true,
            acce = 0.50,
        )

    // The numbers below are the live phone's 31 December rise, read from the log: the ceiling held 22% of a 7.6 U max
    // IOB, which is 1.672 U, and the insulin on board pinned there from 02:41 while glucose went on to 8.64 mmol/L.

    @Test
    fun aRiseOverTheOffsetTargetHoldsTheCeilingUpWhenTheOldBarsCannot() {
        // 02:34 on 31 December: 7.22 mmol/L, offset target 5.8, no meal that night.
        val delta = 0.50 * 18.0182
        val shortDelta = 0.47 * 18.0182
        val longDelta = 0.30 * 18.0182
        val bg = 7.22 * 18.0182
        assertFalse(
            nightRiseHoldsIobLimit(
                delta = delta, shortDelta = shortDelta, longDelta = longDelta, bg = bg,
                bolusAgeMinutes = 400, carbAgeMinutes = 400,
            )
        )
        assertTrue(
            nightRiseAboveOffsetTarget(
                delta = delta, shortDelta = shortDelta, longDelta = longDelta, bg = bg,
                targetBgOffsetMgdl = 5.8 * 18.0182,
            )
        )
    }

    @Test
    fun aRiseStillUnderTheOffsetTargetDoesNotHoldTheCeilingUp() {
        // 02:23 on 31 December: 6.19 mmol/L against an offset target of 6.2, so the band still zeroes the SMB.
        assertFalse(
            nightRiseAboveOffsetTarget(
                delta = 0.31 * 18.0182, shortDelta = 0.26 * 18.0182, longDelta = 0.15 * 18.0182,
                bg = 6.19 * 18.0182, targetBgOffsetMgdl = 6.2 * 18.0182,
            )
        )
    }

    @Test
    fun anUnknownOffsetTargetNeverHoldsTheCeilingUp() {
        assertFalse(
            nightRiseAboveOffsetTarget(
                delta = 0.50 * 18.0182, shortDelta = 0.47 * 18.0182, longDelta = 0.30 * 18.0182,
                bg = 7.22 * 18.0182, targetBgOffsetMgdl = 0.0,
            )
        )
    }

    @Test
    fun theCeilingStepsUpOnceTheRiseHoldsItAndTheIobIsAtTheCap() {
        fun ceiling(hold: Boolean) = nightIobCeiling(
            ready = true,
            minuteOfDay = 2 * 60 + 54,
            steps60 = 0,
            iobTh = 22,
            acce = 0.35,
            cobSustained = false,
            holdAboveIob = hold,
            iob = 1.72,
            maxIob = 7.6,
            reduction = 1.0,
        )
        // Without the hold the ceiling just stays at 22%, which is the pin seen on 31 December.
        assertNull(ceiling(false))
        // With it the percent steps above the insulin already on board, so the next loop has room.
        assertEquals(23, ceiling(true)?.iob)
        assertTrue(23 / 100.0 * 7.6 > 1.72)
    }

    @Test
    fun aRaiseIsSkippedWhileTheNightCeilingOwnsTheWindow() {
        // 29 December 03:10 Live: a boost raised iobTH to 70 and the night cap pulled it back in the same loop run
        assertTrue(iobThRaiseBlocked(level = 70, current = 22, minuteOfDay = 3 * 60 + 10, steps60 = 0))
    }

    @Test
    fun aLoweringWriteIsNeverSkipped() {
        assertFalse(iobThRaiseBlocked(level = 18, current = 22, minuteOfDay = 3 * 60, steps60 = 0))
        assertFalse(iobThRaiseBlocked(level = 22, current = 22, minuteOfDay = 3 * 60, steps60 = 0))
    }

    @Test
    fun outsideTheWindowOrWhileUpAndAboutTheRaiseStands() {
        assertFalse(iobThRaiseBlocked(level = 70, current = 22, minuteOfDay = 8 * 60, steps60 = 0))
        assertFalse(iobThRaiseBlocked(level = 70, current = 22, minuteOfDay = 3 * 60, steps60 = 100))
    }
}
