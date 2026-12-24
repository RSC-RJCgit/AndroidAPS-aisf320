package app.aaps.core.interfaces.aps

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals

class RoleHoldTest {

    private val clock: (Long) -> String = { "02:47" }

    @Test
    fun nothingHoldingGivesNoText() {
        assertEquals("", roleHoldText(emptyList(), clock))
    }

    @Test
    fun aRungOutsideTheLadderIsNotAHold() {
        assertEquals("", roleHoldText(listOf(RoleHold(ROLE_HOLD_ACTIVITY, -1)), clock))
        assertEquals("", roleHoldText(listOf(RoleHold(ROLE_HOLD_ACTIVITY, 3)), clock))
    }

    @Test
    fun oneHoldWithNoClockNamesOnlyTheRule() {
        assertEquals("\u2192A (activity)", roleHoldText(listOf(RoleHold(ROLE_HOLD_ACTIVITY, 0)), clock))
        assertEquals("\u2192B (stuck high)", roleHoldText(listOf(RoleHold(ROLE_HOLD_STUCK_HIGH, 1)), clock))
        assertEquals("\u2192C (day floor)", roleHoldText(listOf(RoleHold(ROLE_HOLD_DAY_FLOOR, 2)), clock))
    }

    @Test
    fun aTimedHoldSaysWhenItRunsOut() {
        assertEquals(
            "\u2192A (night floor to 02:47)",
            roleHoldText(listOf(RoleHold(ROLE_HOLD_NIGHT_FLOOR, 0, untilMs = 1_000L)), clock)
        )
    }

    @Test
    fun theBiggestMoveIsNamedAndTheRestAreCounted() {
        val holds = listOf(
            RoleHold(ROLE_HOLD_ACTIVITY, 0),
            RoleHold(ROLE_HOLD_STUCK_HIGH, 1),
            RoleHold(ROLE_HOLD_NIGHT_FLOOR, 0, untilMs = 1_000L),
        )
        assertEquals("\u2192B (stuck high, +2)", roleHoldText(holds, clock))
    }

    @Test
    fun aHoldThatIsNotReallyHoldingIsNotCounted() {
        val holds = listOf(RoleHold(ROLE_HOLD_STUCK_HIGH, -1), RoleHold(ROLE_HOLD_ACTIVITY, 0))
        assertEquals("\u2192A (activity)", roleHoldText(holds, clock))
    }

    @Test
    fun standingHoldsAreSortedAndFiltered() {
        val holds = listOf(
            RoleHold(ROLE_HOLD_ACTIVITY, 0),
            RoleHold(ROLE_HOLD_DAY_FLOOR, 1),
            RoleHold(ROLE_HOLD_STUCK_HIGH, 2),
            RoleHold("something else", 0),
            RoleHold(ROLE_HOLD_NIGHT_FLOOR, -1),
        )
        assertEquals(
            listOf(ROLE_HOLD_STUCK_HIGH, ROLE_HOLD_DAY_FLOOR, ROLE_HOLD_ACTIVITY, "something else"),
            standingRoleHolds(holds).map { it.rule }
        )
    }

    /**
     * A running reduction is named before every rule, because it keeps the whole ladder still. Its rung is the live one,
     * so the line reads as the tier waiting under the reduced profile the pill's own tier letter describes.
     */
    @Test
    fun aRunningReductionIsNamedFirst() {
        val holds = listOf(
            RoleHold(ROLE_HOLD_STUCK_HIGH, 2),
            RoleHold(ROLE_HOLD_REDUCTION, 1, untilMs = 1_000L),
        )
        assertEquals("\u2192B (reduction to 02:47, +1)", roleHoldText(holds, clock))
        assertEquals(ROLE_HOLD_REDUCTION, standingRoleHolds(holds).first().rule)
    }
}
