package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.data.configuration.Constants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExitsTest {

    @Test
    fun batteryRecoveryNeedsTheSafetyProfile() {
        assertTrue(batteryOver1ShouldFire(ready = true, running = "Current Profile50", safetyName = "Current Profile50", batteryPercent = 20))
        assertFalse(batteryOver1ShouldFire(ready = true, running = "Profile100", safetyName = "Current Profile50", batteryPercent = 20))
    }

    @Test
    fun anUnreportedBatteryIsNotARecovery() {
        assertFalse(batteryOver1ShouldFire(ready = true, running = "Current Profile50", safetyName = "Current Profile50", batteryPercent = null))
    }

    @Test
    fun tt57Off2IsTheFirstFullExit() {
        assertEquals("off2", tt57FullExit(
            ready = true,
            ttMgdl = 5.7 * 18.0182,
            reducedPercent = null,
            reductionAgeMinutes = null,
            bg = 110.0,
            delta = 0.0,
            shortDelta = 0.0,
            longDelta = 0.0,
            iob = 1.0,
            cob = 0.0,
            ukfDelta5 = -9999.0,
            steps15 = 0,
            steps30 = 0,
            steps60 = 0,
        ))
    }

    @Test
    fun tt57Off3NeedsBg5() {
        fun off3At(bg: Double) = tt57FullExit(
            ready = true, ttMgdl = 5.7 * 18.0182, reducedPercent = null, reductionAgeMinutes = null, bg = bg, delta = 2.0, shortDelta = 0.0,
            longDelta = 0.0, iob = 0.5, cob = 0.0, ukfDelta5 = 2.0, steps15 = 0, steps30 = 0, steps60 = 0,
        )
        assertNull(off3At(4.8 * 18.0182))
        assertEquals("off3", off3At(5.1 * 18.0182))
    }

    @Test
    fun tt57LightExitWhenTheFullOnesMiss() {
        assertNull(tt57FullExit(
            ready = true, ttMgdl = 5.7 * 18.0182, reducedPercent = null, reductionAgeMinutes = null, bg = 150.0, delta = -20.0, shortDelta = -20.0,
            longDelta = 0.0, iob = 1.0, cob = 0.0, ukfDelta5 = -9999.0, steps15 = 0, steps30 = 0, steps60 = 0,
        ))
        assertEquals("N2", tt57LightExit(ready = true, ttMgdl = 5.7 * 18.0182, bg = 150.0, iob = 1.0, cob = 0.0, mildConfirmed = false))
    }

    @Test
    fun theFullExitAlsoRunsOnAReductionWithNoTarget() {
        fun exitAt(ttMgdl: Double?, reducedPercent: Int?) = tt57FullExit(
            ready = true, ttMgdl = ttMgdl, reducedPercent = reducedPercent, reductionAgeMinutes = reducedPercent?.let { 60 },
            bg = 110.0, delta = 0.0, shortDelta = 0.0,
            longDelta = 0.0, iob = 1.0, cob = 0.0, ukfDelta5 = -9999.0, steps15 = 0, steps30 = 0, steps60 = 0,
        )
        // A 50% running with no temp target is what Set50 leaves behind, and off2 must be read
        assertEquals("off2", exitAt(ttMgdl = null, reducedPercent = 50))
        // No target and no reduction: nothing to end
        assertNull(exitAt(ttMgdl = null, reducedPercent = null))
        // A boost is never a reduction, so the caller passes null and the exit stays shut
        assertNull(exitAt(ttMgdl = null, reducedPercent = null))
    }

    @Test
    fun aTargetAtAnotherValueLeavesTheReductionLegFree() {
        // 2026-12-29: on the night of 28-29 December a 6.8 mmol target set at 00:41 for 150 minutes held a 50% reduction
        // until 03:11, because any target that was not 5.7 closed the whole exit. The two legs are now asked apart.
        fun exitAt(ttMgdl: Double?, reducedPercent: Int?, ageMinutes: Int?) = tt57FullExit(
            ready = true, ttMgdl = ttMgdl, reducedPercent = reducedPercent, reductionAgeMinutes = ageMinutes,
            bg = 110.0, delta = 0.0, shortDelta = 0.0,
            longDelta = 0.0, iob = 1.0, cob = 0.0, ukfDelta5 = -9999.0, steps15 = 0, steps30 = 0, steps60 = 0,
        )
        // A 6.8 target with an older reduction: the reduction leg opens the exit
        assertEquals("off2", exitAt(ttMgdl = 6.8 * 18.0182, reducedPercent = 50, ageMinutes = 60))
        // The same target with no reduction: the target leg is shut, so nothing fires
        assertNull(exitAt(ttMgdl = 6.8 * 18.0182, reducedPercent = null, ageMinutes = null))
        // The same target with a young reduction: the grace holds the reduction leg
        assertNull(exitAt(ttMgdl = 6.8 * 18.0182, reducedPercent = 50, ageMinutes = 1))
        // A 5.7 target opens the target leg with no reduction at all
        assertEquals("off2", exitAt(ttMgdl = 5.7 * 18.0182, reducedPercent = null, ageMinutes = null))
    }

    @Test
    fun eachFullExitLegHasItsOwnConditions() {
        fun exitAt(
            bg: Double, delta: Double, shortDelta: Double, longDelta: Double = 0.0, iob: Double = 1.0, cob: Double = 0.0,
            ukfDelta5: Double = -9999.0, steps15: Int = 0, steps30: Int = 0, steps60: Int = 0,
        ) = tt57FullExit(
            ready = true, ttMgdl = 5.7 * 18.0182, reducedPercent = null, reductionAgeMinutes = null,
            bg = bg, delta = delta, shortDelta = shortDelta, longDelta = longDelta, iob = iob, cob = cob,
            ukfDelta5 = ukfDelta5, steps15 = steps15, steps30 = steps30, steps60 = steps60,
        )
        // off2: 6.0 mmol or more and neither delta falling faster than -0.25 mmol
        assertEquals("off2", exitAt(bg = 110.0, delta = -4.0, shortDelta = -4.0))
        // off3: 5.0 mmol or more, low IOB and COB, and both the UKF and the AAPS delta rising
        assertEquals("off3", exitAt(bg = 95.0, delta = 2.0, shortDelta = 0.0, iob = 0.5, ukfDelta5 = 2.0))
        // off4 (a fast rise above 6.0 mmol while not walking) and off5 (a capped rise above 6.0 mmol) are both narrower than
        // off2, and off2 is checked first, so a reading that answers either is named off2. This is how the 3426 app reads it
        // too, and the name only goes in the note and the SMS. Kept as a test so a change to the order is noticed.
        assertEquals("off2", exitAt(bg = 110.0, delta = 6.0, shortDelta = 4.0, steps30 = 100))
        assertEquals("off2", exitAt(bg = 110.0, delta = 2.0, shortDelta = 2.0))
        // off1: an early catch at 5.5 mmol or less, rising fast, not walking
        assertEquals("off1", exitAt(bg = 95.0, delta = 10.0, shortDelta = 5.0, longDelta = 5.0))
        // The same early catch while walking stays shut
        assertNull(exitAt(bg = 95.0, delta = 10.0, shortDelta = 5.0, longDelta = 5.0, steps15 = 150))
        // Nothing at all: a flat low with no rise
        assertNull(exitAt(bg = 85.0, delta = 0.0, shortDelta = 0.0))
    }

    @Test
    fun theLightExitNamesNew2AndNew3() {
        val tt = 5.7 * 18.0182
        // new2: 8.2 mmol or more with IOB under 1.6
        assertEquals("N2", tt57LightExit(ready = true, ttMgdl = tt, bg = 150.0, iob = 1.5, cob = 0.0, mildConfirmed = false))
        // new3: 6.5 mmol or more with IOB under 0.8. new2 is shut because glucose is below 8.2 mmol.
        assertEquals("N3", tt57LightExit(ready = true, ttMgdl = tt, bg = 120.0, iob = 0.5, cob = 0.0, mildConfirmed = false))
        // A target at another value never opens the light exit: it only ever cancels the 5.7 target
        assertNull(tt57LightExit(ready = true, ttMgdl = 6.8 * 18.0182, bg = 150.0, iob = 1.0, cob = 0.0, mildConfirmed = false))
        // No target at all: there is nothing for it to end
        assertNull(tt57LightExit(ready = true, ttMgdl = null, bg = 150.0, iob = 1.0, cob = 0.0, mildConfirmed = false))
    }

    @Test
    fun aFreshReductionIsNotEndedOnTheReadingThatStartedIt() {
        // 27 Dec live: Set50 block 4 fired at 6.8 mmol with delta -0.23, and off2 ended it one minute later on the same
        // reading. Both are true from 6.0 to 7.0 mmol with a delta of -0.20 to -0.25, so the young reduction is held.
        fun exitAt(ageMinutes: Int?) = tt57FullExit(
            ready = true, ttMgdl = null, reducedPercent = 50, reductionAgeMinutes = ageMinutes,
            bg = 6.8 * 18.0182, delta = -0.23 * 18.0182, shortDelta = -0.15 * 18.0182,
            longDelta = 0.0, iob = 1.0, cob = 0.0, ukfDelta5 = -9999.0, steps15 = 0, steps30 = 0, steps60 = 0,
        )
        assertNull(exitAt(1))
        assertNull(exitAt(REDUCTION_END_GRACE_MINUTES - 1))
        assertEquals("off2", exitAt(REDUCTION_END_GRACE_MINUTES))
        // A temp target keeps the behaviour it always had, so the grace never reads an age it was not given
        assertEquals("off2", tt57FullExit(
            ready = true, ttMgdl = 5.7 * 18.0182, reducedPercent = 50, reductionAgeMinutes = 1,
            bg = 6.8 * 18.0182, delta = -0.23 * 18.0182, shortDelta = -0.15 * 18.0182,
            longDelta = 0.0, iob = 1.0, cob = 0.0, ukfDelta5 = -9999.0, steps15 = 0, steps30 = 0, steps60 = 0,
        ))
    }

    @Test
    fun t80NeedsTheExactTargetAndARise() {
        val tt = 8.0 * Constants.MMOLL_TO_MGDL
        assertTrue(t80OffShouldFire(ready = true, ttMgdl = tt, bg = 130.0, delta = 4.0, steps5 = 0, steps15 = 0, steps30 = 0, steps60 = 0))
        assertFalse(t80OffShouldFire(ready = true, ttMgdl = 144.0, bg = 130.0, delta = 4.0, steps5 = 0, steps15 = 0, steps30 = 0, steps60 = 0))
    }

    @Test
    fun activityTargetExitsOnARiseWithCarbs() {
        val tt = 6.8 * 18.0182
        assertEquals("1", activityTtExit(ready = true, ttMgdl = tt, bg = 170.0, delta = 2.0, iob = 1.0, cob = 8.0))
    }

    @Test
    fun carbsStop1NeedsAVeryLowTarget() {
        assertTrue(carbsStop1ShouldFire(ready = true, ttMgdl = 75.0, cob = 12.0, delta = 4.0, iob = 0.2, minuteOfDay = 12 * 60))
        assertFalse(carbsStop1ShouldFire(ready = true, ttMgdl = 90.0, cob = 12.0, delta = 4.0, iob = 0.2, minuteOfDay = 12 * 60))
    }

    @Test
    fun carbsStop57SkipsTheMildHold() {
        assertNull(carbsStop57Block(
            ready = true, ttMgdl = 90.1, cob = 20.0, iob = 3.0, bg = 100.0, delta = 1.0,
            minutesSinceBolus = 30, ownMildTt = true,
        ))
        assertEquals("3", carbsStop57Block(
            ready = true, ttMgdl = 103.0, cob = 0.0, iob = 1.0, bg = 100.0, delta = 0.0,
            minutesSinceBolus = 5, ownMildTt = false,
        ))
    }

    @Test
    fun carbsThOffBlock1OnAFall() {
        assertEquals("1", carbsThOffBlock(
            ready = true, profilePercent = 100, ttActive = false, steroidsOff = true,
            bg = 120.0, delta = -2.0, shortDelta = -2.0, acce = 0.50, iobTh = 80, minutesSinceBolus = 90,
        ))
    }
}
