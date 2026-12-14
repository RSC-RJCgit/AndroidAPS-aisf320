package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** 13 Dec Live: Profile70/80 all night with Dev +0.2 to +3.6 and BG 6.5-7.1. 14 Dec: one switch up to 06:00. */
class NightLowFloorTest {

    @Test fun liftsLowTierAOrBUpTo6() {
        assertThat(nightLowFloorMinutes(2 * 60 + 3, 4.0, 0, plainPermanent100 = true, noRecentLow = true)).isEqualTo(6 * 60 - (2 * 60 + 3))
        assertThat(nightLowFloorMinutes(0, 15.0, 1, plainPermanent100 = true, noRecentLow = true)).isEqualTo(6 * 60)
    }

    @Test fun endsAt6() {
        assertThat(nightLowFloorMinutes(5 * 60 + 50, 6.0, 1, plainPermanent100 = true, noRecentLow = true)).isEqualTo(10)
        assertThat(nightLowFloorMinutes(5 * 60 + 58, 6.0, 1, plainPermanent100 = true, noRecentLow = true)).isEqualTo(5)
        assertThat(nightLowFloorMinutes(6 * 60, 6.0, 1, plainPermanent100 = true, noRecentLow = true)).isNull()
        assertThat(nightLowFloorMinutes(23 * 60 + 30, 6.0, 1, plainPermanent100 = true, noRecentLow = true)).isNull()
    }

    @Test fun staysOffOutsideTheRule() {
        assertThat(nightLowFloorMinutes(120, 0.0, 0, plainPermanent100 = true, noRecentLow = true)).isNull()  // Dev not positive
        assertThat(nightLowFloorMinutes(120, null, 0, plainPermanent100 = true, noRecentLow = true)).isNull()
        assertThat(nightLowFloorMinutes(120, 4.0, 2, plainPermanent100 = true, noRecentLow = true)).isNull()  // already Profile90
        assertThat(nightLowFloorMinutes(120, 4.0, -1, plainPermanent100 = true, noRecentLow = true)).isNull() // Standard or other
        assertThat(nightLowFloorMinutes(120, 4.0, 0, plainPermanent100 = false, noRecentLow = true)).isNull() // Set50 or timed
        assertThat(nightLowFloorMinutes(120, 4.0, 0, plainPermanent100 = true, noRecentLow = false)).isNull() // low in last hour
    }

    @Test fun endsEarlyOnALowAtOnce() {
        assertThat(nightFloorShouldEnd(2, 4.0, 80.0, hypoRevert = false)).isTrue()
        assertThat(nightFloorShouldEnd(2, 4.0, 120.0, hypoRevert = true)).isTrue()
        assertThat(nightFloorShouldEnd(2, 4.0, 81.1, hypoRevert = false)).isFalse()
    }

    @Test fun endsOnDevAtOrUnder0OnlyAfter30Min() {
        assertThat(nightFloorShouldEnd(29, -1.0, 120.0, hypoRevert = false)).isFalse()
        assertThat(nightFloorShouldEnd(30, 0.0, 120.0, hypoRevert = false)).isTrue()
        assertThat(nightFloorShouldEnd(Long.MAX_VALUE, -2.0, 120.0, hypoRevert = false)).isTrue() // start time lost on a restart
        assertThat(nightFloorShouldEnd(90, 0.5, 120.0, hypoRevert = false)).isFalse()
        assertThat(nightFloorShouldEnd(90, null, 120.0, hypoRevert = false)).isFalse()
    }

    @Test fun tierRulesSeeTheReplacedProfileWhileTheFloorRuns() {
        val until = 1_000_000L
        assertThat(nightFloorRoleName("Profile90", "Profile90", "Profile70", until, until - 1)).isEqualTo("Profile70")
        // the switch has ended, another profile runs, or no floor is saved
        assertThat(nightFloorRoleName("Profile90", "Profile90", "Profile70", until, until)).isEqualTo("Profile90")
        assertThat(nightFloorRoleName("Profile80", "Profile90", "Profile70", until, until - 1)).isEqualTo("Profile80")
        assertThat(nightFloorRoleName("Profile90", "Profile90", "", until, until - 1)).isEqualTo("Profile90")
    }

    // 15 Dec Live: HnAM put Profile110 on top of the floor from 03:42 to 04:12. The record must survive that, so the floor
    // can still end early when Profile90 comes back.
    @Test fun recordIsKeptUntilItsEndTime() {
        val until = 1_000_000L
        assertThat(nightFloorRecordExpired("Profile70", until, until - 1)).isFalse()
        assertThat(nightFloorRecordExpired("Profile70", until, until)).isTrue()
        assertThat(nightFloorRecordExpired("", 0L, until)).isFalse() // nothing saved, nothing to clear
        // While Profile110 runs on top, the tier rules see Profile110; once Profile90 is back, the replaced profile again
        assertThat(nightFloorRoleName("Profile110", "Profile90", "Profile70", until, until - 60_000L)).isEqualTo("Profile110")
        assertThat(nightFloorRoleName("Profile90", "Profile90", "Profile70", until, until - 30_000L)).isEqualTo("Profile70")
    }
}
