package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BasalUpTest {

    @Test
    fun afternoonRiseOnALowProfileFires() {
        assertTrue(
            basalUpShouldFire(
                ready = true,
                bg = 110.0,
                delta = 4.0,
                profilePercent = 100,
                minuteOfDay = 13 * 60,
                steps5 = 0,
                steps15 = 10,
                steps60 = 100,
                steps30 = 40,
                podHours = 20.0,
                onLowFamily = true,
                mj3 = false,
                noMjRemains = false,
            )
        )
    }

    @Test
    fun beforeSevenAndAFlatDeltaStayClosed() {
        assertFalse(
            basalUpShouldFire(
                ready = true,
                bg = 110.0,
                delta = 4.0,
                profilePercent = 100,
                minuteOfDay = 6 * 60 + 59,
                steps5 = 0,
                steps15 = 0,
                steps60 = 0,
                steps30 = 0,
                podHours = 80.0,
                onLowFamily = true,
                mj3 = false,
                noMjRemains = true,
            )
        )
        assertFalse(
            basalUpShouldFire(
                ready = true,
                bg = 110.0,
                delta = 3.5,
                profilePercent = 100,
                minuteOfDay = 8 * 60,
                steps5 = 0,
                steps15 = 0,
                steps60 = 0,
                steps30 = 0,
                podHours = 1.0,
                onLowFamily = true,
                mj3 = false,
                noMjRemains = true,
            )
        )
    }

    @Test
    fun aQuietRecentWindowIgnoresTheHourCount() {
        assertTrue(fire(steps5 = 0, steps15 = 20, steps30 = 150, steps60 = 1500))
        assertFalse(fire(steps5 = 1, steps15 = 20, steps30 = 150, steps60 = 1500))
        assertFalse(fire(steps5 = 0, steps15 = 31, steps30 = 150, steps60 = 1500))
        assertFalse(fire(steps5 = 0, steps15 = 20, steps30 = 201, steps60 = 1500))
        assertFalse(fire(steps5 = 0, steps15 = 0, steps30 = 601, steps60 = 100))
    }

    @Test
    fun onlyTheMjGateHoldingItBackIsReported() {
        // 11:20, MJ left on "MJ active", pod 30 h old, everything else open.
        assertTrue(held(minuteOfDay = 11 * 60 + 20, mj3 = false, noMjRemains = false))
        assertFalse(held(minuteOfDay = 11 * 60 + 20, mj3 = true, noMjRemains = false))
        assertFalse(held(minuteOfDay = 13 * 60, mj3 = false, noMjRemains = false))
        // Any other closed test is not reported: profile not at 100%, steps brake, before 07:00.
        assertFalse(held(minuteOfDay = 11 * 60 + 20, mj3 = false, noMjRemains = false, profilePercent = 50))
        assertFalse(held(minuteOfDay = 11 * 60 + 20, mj3 = false, noMjRemains = false, steps30 = 601))
        assertFalse(held(minuteOfDay = 6 * 60 + 30, mj3 = false, noMjRemains = false))
    }

    private fun held(
        minuteOfDay: Int,
        mj3: Boolean,
        noMjRemains: Boolean,
        profilePercent: Int = 100,
        steps30: Int = 40,
    ): Boolean = basalUpHeldByMjGate(
        ready = true, bg = 110.0, delta = 4.0, profilePercent = profilePercent, minuteOfDay = minuteOfDay,
        steps5 = 0, steps15 = 10, steps60 = 100, steps30 = steps30, podHours = 30.0,
        onLowFamily = true, mj3 = mj3, noMjRemains = noMjRemains,
    )

    private fun fire(steps5: Int, steps15: Int, steps30: Int, steps60: Int): Boolean =
        basalUpShouldFire(
            ready = true,
            bg = 110.0,
            delta = 4.0,
            profilePercent = 100,
            minuteOfDay = 13 * 60,
            steps5 = steps5,
            steps15 = steps15,
            steps60 = steps60,
            steps30 = steps30,
            podHours = 20.0,
            onLowFamily = true,
            mj3 = false,
            noMjRemains = false,
        )

    // BsUpAM (2026-12-03): 3 Dec Live at about 08:40, MJ2, 33 h pod, low 4.2 at 05:33 (over 3 h ago), glucose 7.9 rising slowly.
    private fun morning(
        minuteOfDay: Int = 8 * 60 + 40,
        bg: Double = 142.0,
        delta: Double = 2.2,
        shortDelta: Double = 2.0,
        mjGateOpen: Boolean = false,
        stepBrake: Boolean = false,
        steroidsOff: Boolean = true,
        low3hMgdl: Double? = 112.0,
        hp1: Double? = 7.5,
        targetBgOffsetMmol: Double = 6.0,
    ) = basalUpMorningShouldFire(
        ready = true, bg = bg, delta = delta, shortDelta = shortDelta, profilePercent = 100, minuteOfDay = minuteOfDay,
        stepBrake = stepBrake, onLowFamily = true, mjGateOpen = mjGateOpen, steroidsOff = steroidsOff, tempTargetSet = false,
        low3hMgdl = low3hMgdl, hp1 = hp1, targetBgOffsetMmol = targetBgOffsetMmol,
    )

    @Test
    fun morningSlowRiseOnMj2Fires() {
        assertTrue(morning())
    }

    /**
     * 2026-12-26: the gate needs HP1 at or above the SMB target offset, not the old fixed 6.0 mmol/L, so the
     * same HP1 opens it under one target and not under another. No run yet (0.0) keeps it closed.
     */
    @Test
    fun morningFollowsTheTargetOffset() {
        assertTrue(morning(hp1 = 6.4, targetBgOffsetMmol = 6.0))
        assertFalse(morning(hp1 = 6.4, targetBgOffsetMmol = 6.5))
        assertFalse(morning(hp1 = 6.4, targetBgOffsetMmol = 0.0))
    }

    @Test
    fun morningPathStaysClosedWhenItIsNotNeededOrNotSafe() {
        assertFalse(morning(mjGateOpen = true))             // normal BasalUp decides
        assertFalse(morning(minuteOfDay = 7 * 60 + 59))     // before 08:00
        assertFalse(morning(minuteOfDay = 12 * 60))         // 12:00 opens the normal path
        assertFalse(morning(bg = 133.0))                    // under 7.5
        assertFalse(morning(shortDelta = 1.0))              // not a steady rise
        assertFalse(morning(low3hMgdl = 76.0))              // 4.2 inside the last 3 hours
        assertFalse(morning(low3hMgdl = null))              // no readings
        assertFalse(morning(hp1 = 5.9))
        assertFalse(morning(hp1 = null))
        assertFalse(morning(steroidsOff = false))
        assertFalse(morning(stepBrake = true))
    }
}
