package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals

class MjTierATest {

    @Test
    fun mjPutsItsOwnProfileOnTierAAndRemembersTheOldOne() {
        assertEquals(
            MjTierAStep.Hold(use = "Profile110", own = "Profile130"),
            mjTierAStep(mjOn = true, mjProfileName = "Profile110", currentTierA = "Profile130", saved = "")
        )
    }

    @Test
    fun aProfileAlreadyOnTierAIsNotWrittenAgain() {
        // Every loop run calls this, so the second run must do nothing or it would save MJ's own profile as the old one
        assertEquals(
            MjTierAStep.None,
            mjTierAStep(mjOn = true, mjProfileName = "Profile110", currentTierA = "Profile110", saved = "=Profile130")
        )
    }

    @Test
    fun noProfileToUseMeansNoChange() {
        assertEquals(
            MjTierAStep.None,
            mjTierAStep(mjOn = true, mjProfileName = "", currentTierA = "Profile130", saved = "")
        )
    }

    @Test
    fun theOldProfileComesBackWhenMjEnds() {
        // MJ3 is the first state outside the window: the role goes back for the tail of the cycle
        assertEquals(
            MjTierAStep.Release("Profile130"),
            mjTierAStep(mjOn = false, mjProfileName = "Profile110", currentTierA = "Profile110", saved = "=Profile130")
        )
    }

    @Test
    fun aProfilePickedByHandWhileMjRanIsLeftAlone() {
        // Only the mark is cleared: the user's own choice must not be written over
        assertEquals(
            MjTierAStep.Release(null),
            mjTierAStep(mjOn = false, mjProfileName = "Profile110", currentTierA = "Profile150", saved = "=Profile130")
        )
    }

    @Test
    fun aMarkWrittenByTheOlderBuildIsStillGivenBack() {
        // This app used to save a bare name, the 3426 app an "=" in front of it. An MJ cycle that was running over the
        // update must not leave its profile stuck on tier A.
        assertEquals(
            MjTierAStep.Release("Profile130"),
            mjTierAStep(mjOn = false, mjProfileName = "Profile110", currentTierA = "Profile110", saved = "Profile130")
        )
    }

    @Test
    fun anEmptyOldProfileIsGivenBackAsEmpty() {
        // An empty tier A falls back to the Standard role, so it has to be restorable
        assertEquals(
            MjTierAStep.Release(""),
            mjTierAStep(mjOn = false, mjProfileName = "Profile110", currentTierA = "Profile110", saved = "=")
        )
    }

    @Test
    fun nothingHappensWhenMjNeverTouchedTheRole() {
        assertEquals(
            MjTierAStep.None,
            mjTierAStep(mjOn = false, mjProfileName = "Profile110", currentTierA = "Profile130", saved = "")
        )
    }

    @Test
    fun namesAreComparedWithoutEndSpaces() {
        assertEquals(
            MjTierAStep.None,
            mjTierAStep(mjOn = true, mjProfileName = " Profile110 ", currentTierA = "Profile110", saved = "")
        )
        assertEquals(
            MjTierAStep.Hold(use = "Profile110", own = "Profile130"),
            mjTierAStep(mjOn = true, mjProfileName = "Profile110", currentTierA = " Profile130 ", saved = "")
        )
    }

    @Test
    fun aRoleChangedWhileMjRunsStillGivesTheFirstProfileBack() {
        // 2026-12-31: the role may be set to something else while MJ holds tier A. Then currentTierA is MJ's own profile,
        // so the mark has to stay as it was or Profile130 would never come back.
        val step = mjTierAStep(mjOn = true, mjProfileName = "Profile120", currentTierA = "Profile110", saved = "=Profile130")
        assertEquals(MjTierAStep.Hold(use = "Profile120", own = "Profile130"), step)
    }

    @Test
    fun aMarkWithoutTheSignIsKeptTheSameWay() {
        // The 3426 app wrote "=<name>" and this port wrote a bare name; both are a mark
        val step = mjTierAStep(mjOn = true, mjProfileName = "Profile120", currentTierA = "Profile110", saved = "Profile130")
        assertEquals(MjTierAStep.Hold(use = "Profile120", own = "Profile130"), step)
    }
}
