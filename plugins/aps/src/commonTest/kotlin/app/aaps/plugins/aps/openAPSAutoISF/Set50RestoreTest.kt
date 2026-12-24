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
     * 24 Dec Live 14:14: the day tier B floor raised Standard to Profile130, and the restore put the saved Profile110 back
     * 21 seconds later, because the saved name was frozen at the moment Set50 fired. A Standard-role save now resumes the
     * live Standard role, so a tier moved since stands.
     */
    @Test
    fun aStandardSaveResumesTheLiveStandardRole() {
        assertEquals("Profile130", set50ResumeName(savedIsStandardRole = true, liveStandard = "Profile130", savedProfile = "Profile110"))
        // A tier dropped since, by a hypo reset, stands in the same way: the floor is not the only thing that moves a tier.
        assertEquals("Profile110", set50ResumeName(savedIsStandardRole = true, liveStandard = "Profile110", savedProfile = "Profile130"))
        // Nothing moved, so both agree and the answer is the same either way.
        assertEquals("Profile110", set50ResumeName(savedIsStandardRole = true, liveStandard = "Profile110", savedProfile = "Profile110"))
    }

    /** A Steroid tier profile sits in neither ladder, and there the exact saved profile is still the one to resume. */
    @Test
    fun aSteroidSaveResumesTheSavedProfile() {
        assertEquals("Steroid190", set50ResumeName(savedIsStandardRole = false, liveStandard = "Profile110", savedProfile = "Steroid190"))
    }

    /** Either side falls back to the other, so a blank or missing choice still resumes something. */
    @Test
    fun eachSideFallsBackToTheOther() {
        assertEquals("Profile110", set50ResumeName(savedIsStandardRole = true, liveStandard = null, savedProfile = "Profile110"))
        assertEquals("Profile110", set50ResumeName(savedIsStandardRole = false, liveStandard = "Profile110", savedProfile = null))
        assertNull(set50ResumeName(savedIsStandardRole = true, liveStandard = null, savedProfile = null))
        assertNull(set50ResumeName(savedIsStandardRole = false, liveStandard = null, savedProfile = null))
    }

    @Test
    fun noMarkOldMarkOrNotOnLowWorksAsBefore() {
        assertEquals(Set50Restore.None, set50Restore(0L, now, runningLowRole = true, minuteOfDay = 12 * 60))
        assertEquals(Set50Restore.None, set50Restore(now - SET50_RESTORE_MAX_MS - 1L, now, runningLowRole = true, minuteOfDay = 12 * 60))
        assertEquals(Set50Restore.None, set50Restore(now + 1L, now, runningLowRole = true, minuteOfDay = 12 * 60))
        assertEquals(Set50Restore.None, set50Restore(now - 60_000L, now, runningLowRole = false, minuteOfDay = 12 * 60))
    }
}
