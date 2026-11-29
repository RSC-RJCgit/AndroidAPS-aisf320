package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Set50SteroidResumeTest {

    private val ladder = listOf("Profile80", "Steroid110", "Steroid130", "Steroid150", "Steroid190", "Steroid250", "Steroid300")
    private val now = 100_000_000L
    private val hour = 3_600_000L

    @Test
    fun givesSavedSteroidWhileTwoTiersLowerRuns() {
        // Set50 at 23:00 on Steroid190 ran Steroid130 at 50%; PP50.Off overnight left Steroid130 at 100%
        assertThat(set50SteroidResume("Steroid190", "Steroid130", ladder, now - 7 * hour, now)).isEqualTo("Steroid190")
        // B and C both drop to A
        assertThat(set50SteroidResume("Steroid130", "Profile80", ladder, now - hour, now)).isEqualTo("Steroid130")
        assertThat(set50SteroidResume(" Steroid110 ", "Profile80 ", ladder, now - hour, now)).isEqualTo("Steroid110")
    }

    @Test
    fun nothingWhenAnotherProfileRuns() {
        assertThat(set50SteroidResume("Steroid190", "Steroid190", ladder, now - hour, now)).isEqualTo(null)
        assertThat(set50SteroidResume("Steroid190", "Profile110", ladder, now - hour, now)).isEqualTo(null)
    }

    @Test
    fun nothingWhenSavedIsNotASteroidTierAboveA() {
        assertThat(set50SteroidResume("Profile110", "Profile70", ladder, now - hour, now)).isEqualTo(null)
        assertThat(set50SteroidResume("Profile80", "Profile80", ladder, now - hour, now)).isEqualTo(null)
        assertThat(set50SteroidResume("", "Profile80", ladder, now - hour, now)).isEqualTo(null)
    }

    @Test
    fun nothingWhenTheMarkIsMissingOrOld() {
        assertThat(set50SteroidResume("Steroid190", "Steroid130", ladder, 0L, now)).isEqualTo(null)
        assertThat(set50SteroidResume("Steroid190", "Steroid130", ladder, now + 1L, now)).isEqualTo(null)
        assertThat(set50SteroidResume("Steroid190", "Steroid130", ladder, now - 12 * hour - 1L, now)).isEqualTo(null)
        assertThat(set50SteroidResume("Steroid190", "Steroid130", ladder, now - 12 * hour, now)).isEqualTo("Steroid190")
    }
}
