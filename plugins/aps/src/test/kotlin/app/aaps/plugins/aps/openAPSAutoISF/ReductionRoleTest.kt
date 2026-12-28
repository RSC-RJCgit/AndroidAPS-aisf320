package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ReductionRoleTest {

    @Test
    fun permanent100IsPlain() {
        // 30 Nov Live 01:55: Steroid190 at 100%, permanent - the role saved at 20:35 must not be used
        assertThat(plainPermanent100(100, 0L, 0L)).isTrue()
    }

    @Test
    fun anyReductionIsNotPlain() {
        assertThat(plainPermanent100(50, 0L, 0L)).isFalse()
        assertThat(plainPermanent100(110, 0L, 120_000L)).isFalse()
        assertThat(plainPermanent100(100, 0L, 1_800_000L)).isFalse()
        assertThat(plainPermanent100(100, 3_600_000L, 0L)).isFalse()
    }

    /**
     * The exact profile saved when Set50 fired comes back, whichever ladder it sits in (2026-12-25, putting back the
     * 2026-11-28 rule). Between 24 and 25 December a Standard-role save resumed the live Standard role instead, to stop
     * the restore writing over a tier moved during the reduction. A reduction now holds the tier rules still, so no tier
     * can move while it runs and the saved name is right again.
     */
    @Test
    fun theSavedProfileComesBack() {
        assertThat(set50ResumeName(liveStandard = "Profile130", savedProfile = "Profile110")).isEqualTo("Profile110")
        assertThat(set50ResumeName(liveStandard = "Profile110", savedProfile = "Profile130")).isEqualTo("Profile130")
        assertThat(set50ResumeName(liveStandard = "Profile110", savedProfile = "Steroid190")).isEqualTo("Steroid190")
    }

    /** The live Standard role is the fallback, so a blank or missing save still resumes something. */
    @Test
    fun theLiveStandardRoleIsTheFallback() {
        assertThat(set50ResumeName(liveStandard = "Profile110", savedProfile = null)).isEqualTo("Profile110")
        assertThat(set50ResumeName(liveStandard = null, savedProfile = "Profile110")).isEqualTo("Profile110")
        assertThat(set50ResumeName(liveStandard = null, savedProfile = null)).isNull()
    }

    /**
     * Switch then boost: a block switches the profile and writes a percent in the same cycle. The switch is asked for at once,
     * but the effective switch still names the profile it replaced, so the boost must read the asked-for name.
     *
     * 28 Dec Live 09:05: StuckRisingSlowly boosted Profile70, the Low role, instead of the Standard role it should have gone to.
     */
    @Test
    fun aBoostAfterASwitchGoesOnTheProfileTheSwitchAskedFor() {
        // StuckRisingSlowly / PodChangeHighPP130: a switch from the Low role to Standard, then 130%
        assertThat(percentProfileName(requestedName = "Profile110", effectiveName = "Profile70")).isEqualTo("Profile110")
        // StuckHighRescue: the Tier C escalation switched the running profile, then 130% for 30 minutes
        assertThat(percentProfileName(requestedName = "Profile130", effectiveName = "Profile110")).isEqualTo("Profile130")
    }

    /**
     * No switch is waiting, so the asked-for and the effective profile are the same one and the boost stays where it is. This is
     * High6PP, RecentPod and every other block that boosts without switching first.
     */
    @Test
    fun aBoostWithNoSwitchWaitingStaysOnTheRunningProfile() {
        assertThat(percentProfileName(requestedName = "Profile110", effectiveName = "Profile110")).isEqualTo("Profile110")
    }

    /**
     * The effective name is the fallback. A missing or blank asked-for name must never make the boost nameless, which would
     * leave the percent with no profile to go on at all.
     */
    @Test
    fun theEffectiveProfileIsTheFallback() {
        assertThat(percentProfileName(requestedName = null, effectiveName = "Profile70")).isEqualTo("Profile70")
        assertThat(percentProfileName(requestedName = "", effectiveName = "Profile70")).isEqualTo("Profile70")
        assertThat(percentProfileName(requestedName = "   ", effectiveName = "Profile70")).isEqualTo("Profile70")
    }

    /** A stored name is used as it is written, but surrounding space from a preference does not become part of it. */
    @Test
    fun theAskedForNameIsTrimmed() {
        assertThat(percentProfileName(requestedName = " Profile110 ", effectiveName = "Profile70")).isEqualTo("Profile110")
    }
}
