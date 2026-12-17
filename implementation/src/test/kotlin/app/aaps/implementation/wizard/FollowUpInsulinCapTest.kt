package app.aaps.implementation.wizard

import app.aaps.core.objects.wizard.followUpInsulinCap
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class FollowUpInsulinCapTest {
    // Since 2026-11-20 only half of the reduction insulinReq asks for is applied, so 1.13 U capped at
    // 0.43 U gives 0.75, not 0.40. A candidate already under the cap is unchanged.
    @Test fun halfOfTheReductionIsApplied() {
        assertThat(followUpInsulinCap(1.13, 430L, 1_000_000L, 1_000_000L, 0.05)).isWithin(0.000001).of(0.75)
        assertThat(followUpInsulinCap(0.43, 2000L, 1_000_000L, 1_000_000L, 0.05)).isWithin(0.000001).of(0.40)
    }

    /** The full cap, with no half reduction, is what a protein or fat part uses. */
    @Test fun theFullCapRoundsDown() {
        assertThat(followUpInsulinCap(1.13, 430L, 1_000_000L, 1_000_000L, 0.05, halfReduction = false)).isWithin(0.000001).of(0.40)
    }

    @Test fun zeroNegativeAndSubStepRequirementsDoNotDeliver() {
        for (requirement in listOf(0L, -1000L, 49L))
            assertThat(followUpInsulinCap(1.13, requirement, 1_000_000L, 1_000_000L, 0.05)).isEqualTo(0.0)
    }

    @Test fun freshnessIncludesFiveMinutesAndRejectsMissingStaleOrFuture() {
        assertThat(followUpInsulinCap(1.0, 500L, 1_000_000L, 1_300_000L, 0.05)).isEqualTo(0.75)
        assertThat(followUpInsulinCap(1.0, 500L, 0L, 1_300_000L, 0.05)).isNull()
        assertThat(followUpInsulinCap(1.0, 500L, 1_000_000L, 1_300_001L, 0.05)).isNull()
        assertThat(followUpInsulinCap(1.0, 500L, 1_300_001L, 1_300_000L, 0.05)).isNull()
    }
}
