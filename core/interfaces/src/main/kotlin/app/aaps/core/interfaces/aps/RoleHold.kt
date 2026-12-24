package app.aaps.core.interfaces.aps

/**
 * One rule holding the role tier away from the rung it was on, with the rung it would put back (2026-12-25, per explicit
 * request).
 *
 * Several rules move both roles up or down a ladder for a while and remember where to go back to: the stuck high
 * escalation, the day tier B floor, the activity drop and the night low floor. Until now none of that was shown
 * anywhere, so there was no way to tell what the loop would give back, or which rule was holding it. The overview's
 * tier chip was read as that answer and is not: its "-A" is what 100% of the running reduction would be, which is a
 * different question.
 *
 * [ROLE_HOLD_REDUCTION] is not one of those rules but the same question again (2026-12-25, per explicit request). A
 * running reduction keeps every tier rule still, and the profile it puts on top sits on a different rung from the one
 * the roles are parked on, so the pill's own tier letter describes the overlay and this line describes the ladder
 * underneath it.
 *
 * @param rule the short plain name shown to the user, one of the `ROLE_HOLD_` values below.
 * @param rung 0, 1 or 2 for tier A, B or C. Anything else means this rule is not holding anything.
 * @param untilMs when a timed switch runs out, or 0 where the rule has no clock and gives the roles back on a glucose
 *   test instead.
 */
data class RoleHold(val rule: String, val rung: Int, val untilMs: Long = 0L)

const val ROLE_HOLD_REDUCTION = "reduction"
const val ROLE_HOLD_STUCK_HIGH = "stuck high"
const val ROLE_HOLD_DAY_FLOOR = "day floor"
const val ROLE_HOLD_NIGHT_FLOOR = "night floor"
const val ROLE_HOLD_ACTIVITY = "activity"

/**
 * Which rule to name when more than one is holding. A running reduction comes first, because it holds the whole ladder
 * still and no other rule can move while it runs. After that the one that moved the tier furthest: tier C from the
 * stuck high escalation is the biggest move, then the day tier B floor, then the night low floor, then the activity
 * drop. The others are still counted, as "+1", so a second hold is never hidden.
 */
private val ROLE_HOLD_ORDER = listOf(
    ROLE_HOLD_REDUCTION, ROLE_HOLD_STUCK_HIGH, ROLE_HOLD_DAY_FLOOR, ROLE_HOLD_NIGHT_FLOOR, ROLE_HOLD_ACTIVITY
)

/** Only the rules that really hold a rung now, most important first. */
fun standingRoleHolds(holds: List<RoleHold>): List<RoleHold> =
    holds.filter { it.rung in 0..2 }.sortedBy { hold ->
        ROLE_HOLD_ORDER.indexOf(hold.rule).let { if (it < 0) ROLE_HOLD_ORDER.size else it }
    }

/**
 * The text for the pill, e.g. "-> A (night floor to 02:47)" with a real arrow, or "" when nothing is holding. [timeText]
 * turns [RoleHold.untilMs] into the user's own clock format, so this helper stays free of platform date code.
 *
 * Kept short on purpose: it is appended to the "ProfTier:" line, which a client reads back out of the loop phone's
 * reason text, and which the press-and-hold pill shows as one item beside the profile and tier.
 */
fun roleHoldText(holds: List<RoleHold>, timeText: (Long) -> String): String {
    val standing = standingRoleHolds(holds)
    val first = standing.firstOrNull() ?: return ""
    val tier = 'A' + first.rung
    val until = if (first.untilMs > 0L) " to ${timeText(first.untilMs)}" else ""
    val more = if (standing.size > 1) ", +${standing.size - 1}" else ""
    return "\u2192$tier (${first.rule}$until$more)"
}
