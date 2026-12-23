package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PodFollowTest {

    @Test
    fun recentPodOffFiresAfterTheBoostTargetEnds() {
        assertTrue(
            recentPodOffShouldFire(
                ready = true,
                acceWeight = 0.95,
                acceHigh = 0.95,
                ttActive = false,
                podBoostRecent = true,
            )
        )
    }

    @Test
    fun recentPodOffStaysClosedWithoutARecentPodBoost() {
        assertFalse(
            recentPodOffShouldFire(
                ready = true,
                acceWeight = 0.95,
                acceHigh = 0.95,
                ttActive = false,
                podBoostRecent = false,
            )
        )
    }

    @Test
    fun oldPod2NeverFires() {
        assertFalse(oldPod2ShouldFire())
    }

    @Test
    fun pod2FiresInTheNarrowEveningWindow() {
        assertTrue(
            pod2ShouldFire(
                ready = true,
                livePump = true,
                cannulaHours = 78.05,
                minuteOfDay = 20 * 60,
            )
        )
    }

    @Test
    fun pod1StaysClosedOutsideItsHour() {
        assertFalse(
            pod1ShouldFire(
                ready = true,
                livePump = true,
                cannulaHours = 78.5,
                minuteOfDay = 12 * 60,
            )
        )
    }

    @Test
    fun shower12FiresOnAQuietMorningRise() {
        assertTrue(shower12(steps60 = 0))
    }

    @Test
    fun shower12StaysClosedWhenStepsAreUp() {
        assertFalse(shower12(steps60 = 10))
    }

    // 2026-10-30: a raw jump (shower steam) decides when 10-99 steps rule the quiet-morning test out
    @Test
    fun shower12FiresOnARawJumpDespiteSomeSteps() {
        assertTrue(shower12(steps60 = 39, rawJumpMgdl = 1.7 * 18.016))
        assertFalse(shower12(steps60 = 100, rawJumpMgdl = 1.7 * 18.016))
    }

    @Test
    fun shower12OpensUsual2OnlyForARecentMark() {
        assertTrue(shower12OpensUsual2(20))
        assertFalse(shower12OpensUsual2(5))
        assertFalse(shower12OpensUsual2(300))
        assertFalse(shower12OpensUsual2(null))
    }

    @Test
    fun bolus2StaysClosedWhileDisabled() {
        assertFalse(
            bolus2ShouldFire(
                enabled = false,
                ready = true,
                ttActive = false,
                bg = 110.0,
                delta = -6.0,
                shortDelta = -4.0,
                iob = 1.0,
                cob = 12.0,
                minutesSinceBolus = 3,
                mjActive = false,
            )
        )
    }

    @Test
    fun bolus2WouldFireOnAFastFallIfItWereEnabled() {
        assertTrue(
            bolus2ShouldFire(
                enabled = true,
                ready = true,
                ttActive = false,
                bg = 110.0,
                delta = -6.0,
                shortDelta = -4.0,
                iob = 1.0,
                cob = 12.0,
                minutesSinceBolus = 3,
                mjActive = false,
            )
        )
    }

    @Test
    fun `shower12 stays out of the 30 minutes after a hypo or compression warning`() {
        // The quiet-morning case it would otherwise take, with no steps at all
        assertTrue(shower12(steps60 = 0))
        assertFalse(shower12(steps60 = 0, warningRecent = true))
        // The raw-jump path is blocked just the same
        assertTrue(shower12(steps60 = 50, rawJumpMgdl = 20.0))
        assertFalse(shower12(steps60 = 50, rawJumpMgdl = 20.0, warningRecent = true))
    }

    private fun shower12(steps60: Int, rawJumpMgdl: Double? = null, warningRecent: Boolean = false): Boolean =
        shower12ShouldFire(
            ready = true,
            profilePercent = 100,
            iobThPercent = 70,
            steroidsOff = true,
            minuteOfDay = 6 * 60,
            bg = 130.0,
            delta = 7.0,
            shortDelta = 5.0,
            steps60 = steps60,
            cob = 0.0,
            minutesSinceBolus = 200,
            ttLowMgdl = null,
            rawJumpMgdl = rawJumpMgdl,
            warningRecent = warningRecent,
        )
}
