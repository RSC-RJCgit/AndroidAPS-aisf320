package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 13 Dec Live: Profile70/80 all night with Dev +0.2 to +3.6 and BG 6.5-7.1. 14 Dec: one switch up to 06:00. */
class NightLowFloorTest {

    @Test fun liftsLowTierAOrBUpTo6() {
        assertEquals(6 * 60 - (2 * 60 + 3), nightLowFloorMinutes(2 * 60 + 3, 4.0, 0, plainPermanent100 = true, noRecentLow = true))
        assertEquals(6 * 60, nightLowFloorMinutes(0, 15.0, 1, plainPermanent100 = true, noRecentLow = true))
    }

    @Test fun endsAt6() {
        assertEquals(10, nightLowFloorMinutes(5 * 60 + 50, 6.0, 1, plainPermanent100 = true, noRecentLow = true))
        assertEquals(5, nightLowFloorMinutes(5 * 60 + 58, 6.0, 1, plainPermanent100 = true, noRecentLow = true))
        assertNull(nightLowFloorMinutes(6 * 60, 6.0, 1, plainPermanent100 = true, noRecentLow = true))
        assertNull(nightLowFloorMinutes(23 * 60 + 30, 6.0, 1, plainPermanent100 = true, noRecentLow = true))
    }

    @Test fun staysOffOutsideTheRule() {
        assertNull(nightLowFloorMinutes(120, 0.0, 0, plainPermanent100 = true, noRecentLow = true))  // Dev not positive
        assertNull(nightLowFloorMinutes(120, null, 0, plainPermanent100 = true, noRecentLow = true))
        assertNull(nightLowFloorMinutes(120, 4.0, 2, plainPermanent100 = true, noRecentLow = true))  // already Profile90
        assertNull(nightLowFloorMinutes(120, 4.0, -1, plainPermanent100 = true, noRecentLow = true)) // Standard or other
        assertNull(nightLowFloorMinutes(120, 4.0, 0, plainPermanent100 = false, noRecentLow = true)) // Set50 or timed
        assertNull(nightLowFloorMinutes(120, 4.0, 0, plainPermanent100 = true, noRecentLow = false)) // low in last hour
    }

    @Test fun endsEarlyOnALowAtOnce() {
        assertTrue(nightFloorShouldEnd(2, 4.0, 80.0, hypoRevert = false))
        assertTrue(nightFloorShouldEnd(2, 4.0, 120.0, hypoRevert = true))
        assertFalse(nightFloorShouldEnd(2, 4.0, 81.1, hypoRevert = false))
    }

    @Test fun endsOnDevAtOrUnder0OnlyAfter30Min() {
        assertFalse(nightFloorShouldEnd(29, -1.0, 120.0, hypoRevert = false))
        assertTrue(nightFloorShouldEnd(30, 0.0, 120.0, hypoRevert = false))
        assertTrue(nightFloorShouldEnd(Long.MAX_VALUE, -2.0, 120.0, hypoRevert = false)) // start time lost on a restart
        assertFalse(nightFloorShouldEnd(90, 0.5, 120.0, hypoRevert = false))
        assertFalse(nightFloorShouldEnd(90, null, 120.0, hypoRevert = false))
    }

    @Test fun tierRulesSeeTheReplacedProfileWhileTheFloorRuns() {
        val until = 1_000_000L
        assertEquals("Profile70", nightFloorRoleName("Profile90", "Profile90", "Profile70", until, until - 1))
        // the switch has ended, another profile runs, or no floor is saved
        assertEquals("Profile90", nightFloorRoleName("Profile90", "Profile90", "Profile70", until, until))
        assertEquals("Profile80", nightFloorRoleName("Profile80", "Profile90", "Profile70", until, until - 1))
        assertEquals("Profile90", nightFloorRoleName("Profile90", "Profile90", "", until, until - 1))
    }

    // 15 Dec Live: HnAM put Profile110 on top of the floor from 03:42 to 04:12. The record must survive that, so the floor
    // can still end early when Profile90 comes back.
    @Test fun recordIsKeptUntilItsEndTime() {
        val until = 1_000_000L
        assertFalse(nightFloorRecordExpired("Profile70", until, until - 1))
        assertTrue(nightFloorRecordExpired("Profile70", until, until))
        assertFalse(nightFloorRecordExpired("", 0L, until)) // nothing saved, nothing to clear
        // While Profile110 runs on top, the tier rules see Profile110; once Profile90 is back, the replaced profile again
        assertEquals("Profile110", nightFloorRoleName("Profile110", "Profile90", "Profile70", until, until - 60_000L))
        assertEquals("Profile70", nightFloorRoleName("Profile90", "Profile90", "Profile70", until, until - 30_000L))
    }
}
