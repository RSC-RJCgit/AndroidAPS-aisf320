package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class Set50RestoreTest {

    private val now = 100_000_000L

    @Test
    fun daytimeGoesBackToStandard() {
        // 27 Nov 07:57 Live: Usual2 on Low Tier A after an overnight Set50 from Standard
        assertEquals(Set50Restore.Standard, set50Restore(now - 9 * 3_600_000L, now, runningLowRole = true, minuteOfDay = 7 * 60 + 57))
        assertEquals(Set50Restore.Standard, set50Restore(now - 60_000L, now, runningLowRole = true, minuteOfDay = 6 * 60))
    }

    @Test
    fun overnightStaysLowAndKeepsTheMark() {
        assertEquals(Set50Restore.KeepLow, set50Restore(now - 60_000L, now, runningLowRole = true, minuteOfDay = 23 * 60 + 10))
        assertEquals(Set50Restore.KeepLow, set50Restore(now - 60_000L, now, runningLowRole = true, minuteOfDay = 5 * 60 + 59))
    }

    /**
     * The exact profile saved when Set50 fired comes back, whichever ladder it sits in (2026-12-25, putting back the
     * 2026-11-28 rule). Between 24 and 25 December a Standard-role save resumed the live Standard role instead, to stop
     * the restore writing over a tier moved during the reduction. A reduction now holds the tier rules still, so no tier
     * can move while it runs and the saved name is right again.
     */
    @Test
    fun theSavedProfileComesBack() {
        assertEquals("Profile110", set50ResumeName(liveStandard = "Profile130", savedProfile = "Profile110"))
        assertEquals("Profile130", set50ResumeName(liveStandard = "Profile110", savedProfile = "Profile130"))
        assertEquals("Steroid190", set50ResumeName(liveStandard = "Profile110", savedProfile = "Steroid190"))
    }

    /** The live Standard role is the fallback, so a blank or missing save still resumes something. */
    @Test
    fun theLiveStandardRoleIsTheFallback() {
        assertEquals("Profile110", set50ResumeName(liveStandard = "Profile110", savedProfile = null))
        assertEquals("Profile110", set50ResumeName(liveStandard = null, savedProfile = "Profile110"))
        assertNull(set50ResumeName(liveStandard = null, savedProfile = null))
    }

    @Test
    fun noMarkOldMarkOrNotOnLowWorksAsBefore() {
        assertEquals(Set50Restore.None, set50Restore(0L, now, runningLowRole = true, minuteOfDay = 12 * 60))
        assertEquals(Set50Restore.None, set50Restore(now - SET50_RESTORE_MAX_MS - 1L, now, runningLowRole = true, minuteOfDay = 12 * 60))
        assertEquals(Set50Restore.None, set50Restore(now + 1L, now, runningLowRole = true, minuteOfDay = 12 * 60))
        assertEquals(Set50Restore.None, set50Restore(now - 60_000L, now, runningLowRole = false, minuteOfDay = 12 * 60))
    }
}
