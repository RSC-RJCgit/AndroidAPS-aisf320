package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SteroidCourseProfileTest {

    private val ladder = listOf("Profile80", "Steroid110", "Steroid130", "Steroid150", "Steroid190", "Steroid250", "Steroid300")

    @Test
    fun steroidTiersBToGCount() {
        // 30 Nov Live 21:31: Steroid190 chosen by hand
        assertTrue(steroidCourseProfile("Steroid190", ladder))
        assertTrue(steroidCourseProfile(" Steroid110 ", ladder))
        assertTrue(steroidCourseProfile("Steroid300", ladder))
    }

    @Test
    fun steroid100AndOtherProfilesDoNot() {
        assertFalse(steroidCourseProfile("Profile80", ladder))
        assertFalse(steroidCourseProfile("Profile110", ladder))
        assertFalse(steroidCourseProfile("", ladder))
        assertFalse(steroidCourseProfile("", listOf("Profile80", "", "Steroid130")))
    }
}
