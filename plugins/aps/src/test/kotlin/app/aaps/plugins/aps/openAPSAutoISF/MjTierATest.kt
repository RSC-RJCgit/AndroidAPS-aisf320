package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MjTierATest {

    @Test
    fun mjPutsItsOwnProfileOnTierAAndRemembersTheOldOne() {
        val step = mjTierAStep(mjOn = true, mjProfileName = "Profile110", currentTierA = "Profile130", saved = "")
        assertThat(step).isEqualTo(MjTierAStep.Hold(use = "Profile110", own = "Profile130"))
    }

    @Test
    fun aProfileAlreadyOnTierAIsNotWrittenAgain() {
        // Every loop run calls this, so the second run must do nothing or it would save MJ's own profile as the old one
        val step = mjTierAStep(mjOn = true, mjProfileName = "Profile110", currentTierA = "Profile110", saved = "=Profile130")
        assertThat(step).isEqualTo(MjTierAStep.None)
    }

    @Test
    fun noProfileToUseMeansNoChange() {
        val step = mjTierAStep(mjOn = true, mjProfileName = "", currentTierA = "Profile130", saved = "")
        assertThat(step).isEqualTo(MjTierAStep.None)
    }

    @Test
    fun theOldProfileComesBackWhenMjEnds() {
        // MJ3 is the first state outside the window: the role goes back for the tail of the cycle
        val step = mjTierAStep(mjOn = false, mjProfileName = "Profile110", currentTierA = "Profile110", saved = "=Profile130")
        assertThat(step).isEqualTo(MjTierAStep.Release("Profile130"))
    }

    @Test
    fun aProfilePickedByHandWhileMjRanIsLeftAlone() {
        // Only the mark is cleared: the user's own choice must not be written over
        val step = mjTierAStep(mjOn = false, mjProfileName = "Profile110", currentTierA = "Profile150", saved = "=Profile130")
        assertThat(step).isEqualTo(MjTierAStep.Release(null))
    }

    @Test
    fun anEmptyOldProfileIsGivenBackAsEmpty() {
        // An empty tier A falls back to the Standard role, so it has to be restorable
        val step = mjTierAStep(mjOn = false, mjProfileName = "Profile110", currentTierA = "Profile110", saved = "=")
        assertThat(step).isEqualTo(MjTierAStep.Release(""))
    }

    @Test
    fun nothingHappensWhenMjNeverTouchedTheRole() {
        assertThat(mjTierAStep(mjOn = false, mjProfileName = "Profile110", currentTierA = "Profile130", saved = ""))
            .isEqualTo(MjTierAStep.None)
    }

    @Test
    fun namesAreComparedWithoutEndSpaces() {
        assertThat(mjTierAStep(mjOn = true, mjProfileName = " Profile110 ", currentTierA = "Profile110", saved = ""))
            .isEqualTo(MjTierAStep.None)
        assertThat(mjTierAStep(mjOn = true, mjProfileName = "Profile110", currentTierA = " Profile130 ", saved = ""))
            .isEqualTo(MjTierAStep.Hold(use = "Profile110", own = "Profile130"))
    }

    @Test
    fun aRoleChangedWhileMjRunsStillGivesTheFirstProfileBack() {
        // 2026-12-31: the role may be set to something else while MJ holds tier A. Then currentTierA is MJ's own profile,
        // so the mark has to stay as it was or Profile130 would never come back.
        val step = mjTierAStep(mjOn = true, mjProfileName = "Profile120", currentTierA = "Profile110", saved = "=Profile130")
        assertThat(step).isEqualTo(MjTierAStep.Hold(use = "Profile120", own = "Profile130"))
    }

    @Test
    fun aMarkWithoutTheSignIsKeptTheSameWay() {
        // The 3426 app wrote "=<name>" and this port wrote a bare name; both are a mark
        val step = mjTierAStep(mjOn = true, mjProfileName = "Profile120", currentTierA = "Profile110", saved = "Profile130")
        assertThat(step).isEqualTo(MjTierAStep.Hold(use = "Profile120", own = "Profile130"))
    }
}
