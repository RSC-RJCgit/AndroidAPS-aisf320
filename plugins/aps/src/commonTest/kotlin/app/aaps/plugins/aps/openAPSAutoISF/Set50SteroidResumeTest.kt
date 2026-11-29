package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals

class Set50SteroidResumeTest {

    private val ladder = listOf("Profile80", "Steroid110", "Steroid130", "Steroid150", "Steroid190", "Steroid250", "Steroid300")
    private val now = 100_000_000L
    private val hour = 3_600_000L

    @Test
    fun givesSavedSteroidWhileTwoTiersLowerRuns() {
        // Set50 at 23:00 on Steroid190 ran Steroid130 at 50%; PP50.Off overnight left Steroid130 at 100%
        assertEquals("Steroid190", set50SteroidResume("Steroid190", "Steroid130", ladder, now - 7 * hour, now))
        // B and C both drop to A
        assertEquals("Steroid130", set50SteroidResume("Steroid130", "Profile80", ladder, now - hour, now))
        assertEquals("Steroid110", set50SteroidResume(" Steroid110 ", "Profile80 ", ladder, now - hour, now))
    }

    @Test
    fun nothingWhenAnotherProfileRuns() {
        assertEquals(null, set50SteroidResume("Steroid190", "Steroid190", ladder, now - hour, now))
        assertEquals(null, set50SteroidResume("Steroid190", "Profile110", ladder, now - hour, now))
    }

    @Test
    fun nothingWhenSavedIsNotASteroidTierAboveA() {
        assertEquals(null, set50SteroidResume("Profile110", "Profile70", ladder, now - hour, now))
        assertEquals(null, set50SteroidResume("Profile80", "Profile80", ladder, now - hour, now))
        assertEquals(null, set50SteroidResume("", "Profile80", ladder, now - hour, now))
    }

    @Test
    fun nothingWhenTheMarkIsMissingOrOld() {
        assertEquals(null, set50SteroidResume("Steroid190", "Steroid130", ladder, 0L, now))
        assertEquals(null, set50SteroidResume("Steroid190", "Steroid130", ladder, now + 1L, now))
        assertEquals(null, set50SteroidResume("Steroid190", "Steroid130", ladder, now - 12 * hour - 1L, now))
        assertEquals("Steroid190", set50SteroidResume("Steroid190", "Steroid130", ladder, now - 12 * hour, now))
    }
}
