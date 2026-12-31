package app.aaps.plugins.aps.openAPSAutoISF

/**
 * What to do with the Standard tier A role while MJ runs (2026-12-28, per explicit request).
 *
 * MJ puts its own profile on Standard tier A and gives the old one back when it ends. The decision is kept here, apart
 * from the plugin, so the save and the restore can be tested. The writes stay with the caller.
 */
internal sealed interface MjTierAStep {

    /** Leave Standard tier A as it is. */
    data object None : MjTierAStep

    /** Put [use] on Standard tier A and remember [own] so it can be given back. */
    data class Hold(val use: String, val own: String) : MjTierAStep

    /** MJ is over. Put [own] back, or only clear the mark when [own] is null. */
    data class Release(val own: String?) : MjTierAStep
}

/**
 * Written in front of the remembered profile, so that an empty one is still a mark. An empty string means MJ changed
 * nothing.
 */
internal const val MJ_TIER_A_MARK = "="

/**
 * Decides the step.
 *
 * [mjOn] is true while MJ holds the role: the "MJ active" and "MJ2" states (2026-12-28, per explicit request; before
 * this it was "MJ active", "MJ2" and "MJ3", and the profile came from the Low tier C role). MJ3 comes a night after
 * MJ2, at the end of the cycle, and the role goes back for it.
 *
 * [mjProfileName] is the profile MJ asks for, already resolved by the caller. [currentTierA] is the role as it stands
 * now. [saved] is the mark from the last run.
 *
 * The role is given back only when MJ's own profile is still on it: a profile picked by hand while MJ ran is left
 * alone, and only the mark is cleared.
 */
internal fun mjTierAStep(
    mjOn: Boolean,
    mjProfileName: String,
    currentTierA: String,
    saved: String,
): MjTierAStep {
    val wanted = mjProfileName.trim()
    val tierA = currentTierA.trim()
    if (mjOn) {
        if (wanted.isEmpty() || tierA == wanted) return MjTierAStep.None
        // 2026-12-31, per explicit request: a mark that is already there is kept. The role may be changed while MJ holds tier
        // A, and then [currentTierA] is MJ's own profile, not the one to give back. Saving it again would lose the first one.
        return MjTierAStep.Hold(use = wanted, own = if (saved.isEmpty()) tierA else saved.removePrefix(MJ_TIER_A_MARK))
    }
    // Any mark counts, with or without the leading sign: the 3426 app wrote "=<name>" and this port wrote a bare name, so
    // an MJ cycle that was already running when the app was updated is still given its profile back.
    if (saved.isEmpty()) return MjTierAStep.None
    val own = saved.removePrefix(MJ_TIER_A_MARK)
    return MjTierAStep.Release(own.takeIf { wanted.isNotEmpty() && tierA == wanted })
}
