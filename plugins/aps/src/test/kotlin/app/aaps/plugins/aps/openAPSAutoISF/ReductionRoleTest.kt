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
     * 24 Dec Live 14:14: the day tier B floor raised Standard to Profile130, and the restore put the saved Profile110 back
     * 21 seconds later, because the saved name was frozen at the moment Set50 fired. A Standard-role save now resumes the
     * live Standard role, so a tier moved since stands.
     */
    @Test
    fun aStandardSaveResumesTheLiveStandardRole() {
        assertThat(set50ResumeName(savedIsStandardRole = true, liveStandard = "Profile130", savedProfile = "Profile110"))
            .isEqualTo("Profile130")
        // A tier dropped since, by a hypo reset, stands in the same way: the floor is not the only thing that moves a tier.
        assertThat(set50ResumeName(savedIsStandardRole = true, liveStandard = "Profile110", savedProfile = "Profile130"))
            .isEqualTo("Profile110")
        // Nothing moved, so both agree and the answer is the same either way.
        assertThat(set50ResumeName(savedIsStandardRole = true, liveStandard = "Profile110", savedProfile = "Profile110"))
            .isEqualTo("Profile110")
    }

    /** A Steroid tier profile sits in neither ladder, and there the exact saved profile is still the one to resume. */
    @Test
    fun aSteroidSaveResumesTheSavedProfile() {
        assertThat(set50ResumeName(savedIsStandardRole = false, liveStandard = "Profile110", savedProfile = "Steroid190"))
            .isEqualTo("Steroid190")
    }

    /** Either side falls back to the other, so a blank or missing choice still resumes something. */
    @Test
    fun eachSideFallsBackToTheOther() {
        assertThat(set50ResumeName(savedIsStandardRole = true, liveStandard = null, savedProfile = "Profile110"))
            .isEqualTo("Profile110")
        assertThat(set50ResumeName(savedIsStandardRole = false, liveStandard = "Profile110", savedProfile = null))
            .isEqualTo("Profile110")
        assertThat(set50ResumeName(savedIsStandardRole = true, liveStandard = null, savedProfile = null)).isNull()
        assertThat(set50ResumeName(savedIsStandardRole = false, liveStandard = null, savedProfile = null)).isNull()
    }
}
