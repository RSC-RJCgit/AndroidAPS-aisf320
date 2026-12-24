package app.aaps.core.interfaces.aps

/** Aligns current roles after a profile becomes effective or a current role is explicitly assigned. */
interface ProfileRoleSynchronizer {

    /**
     * Moves the Standard and Low role pointers to the rung of [profileName].
     *
     * [permanent] is false when the switch that made this profile effective is timed or runs at a percentage other than
     * 100, which makes it an overlay and not a new tier (2026-12-25, per explicit request). An overlay must leave the role
     * pointers alone, or a six hour Set50 or a thirty minute "off high" would silently rewrite the tier the loop goes back
     * to. Before this only the night floor was treated that way, and every other overlay moved the tier: on the night of
     * 24 December the running profile moved thirteen times and not one of those was a tier decision.
     *
     * A manual re-pick from the user interface is permanent, so it keeps the default.
     */
    fun alignEffectiveProfileRoles(profileName: String, permanent: Boolean = true)

    /**
     * The reversion tier: where the roles go back to when the rules holding them let go, as [roleHoldText] writes it,
     * e.g. "\u2192B (day floor)". Empty when nothing is holding, which means the tier in force is also the one that
     * stands (2026-12-25, per explicit request).
     *
     * This is not the current tier. The current tier is the rung the role pointers sit on now and is already shown on
     * the profile line; this is the rung a rule has promised to give back, which can be a different one.
     */
    suspend fun roleReversionText(): String
}

/** A role comes from a unique configured name, never from a profile's percentage. */
data class ProfileRoleMatch(val index: Int, val low: Boolean)

fun configuredProfileRole(name: String, standard: List<String>, low: List<String>): ProfileRoleMatch? {
    if (name.isBlank()) return null
    val matches = standard.mapIndexedNotNull { index, entry ->
        if (entry.isNotBlank() && entry == name) ProfileRoleMatch(index, false) else null
    } + low.mapIndexedNotNull { index, entry ->
        if (entry.isNotBlank() && entry == name) ProfileRoleMatch(index, true) else null
    }
    return matches.singleOrNull()
}

/** Prefer the actual base profile. Saved Current roles are a fallback only when they name known ladder entries. */
fun configuredRoleRung(running: String, standardCurrent: String, lowCurrent: String, standard: List<String>, low: List<String>): Int {
    configuredProfileRole(running, standard, low)?.let { return it.index }
    // A duplicate configured name is ambiguous, rather than evidence for a fallback tier.
    if (running.isNotBlank() && (standard + low).any { it == running }) return -1
    val standardRole = configuredProfileRole(standardCurrent, standard, low)?.takeIf { !it.low }
    val lowRole = configuredProfileRole(lowCurrent, standard, low)?.takeIf { it.low }
    return listOfNotNull(standardRole?.index, lowRole?.index).maxOrNull() ?: -1
}


