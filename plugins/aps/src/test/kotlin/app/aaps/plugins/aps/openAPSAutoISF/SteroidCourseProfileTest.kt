package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SteroidCourseProfileTest {

    private val ladder = listOf("Profile80", "Steroid110", "Steroid130", "Steroid150", "Steroid190", "Steroid250", "Steroid300")

    @Test
    fun steroidTiersBToGCount() {
        // 30 Nov Live 21:31: Steroid190 chosen by hand
        assertThat(steroidCourseProfile("Steroid190", ladder)).isTrue()
        assertThat(steroidCourseProfile(" Steroid110 ", ladder)).isTrue()
        assertThat(steroidCourseProfile("Steroid300", ladder)).isTrue()
    }

    @Test
    fun steroid100AndOtherProfilesDoNot() {
        assertThat(steroidCourseProfile("Profile80", ladder)).isFalse()
        assertThat(steroidCourseProfile("Profile110", ladder)).isFalse()
        assertThat(steroidCourseProfile("", ladder)).isFalse()
        assertThat(steroidCourseProfile("", listOf("Profile80", "", "Steroid130"))).isFalse()
    }
}
