package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.data.configuration.Constants

// The end time of the LATEST stretch in [series] (oldest first) that stays under [maxMgdl] for
// [sustainedMinutes] with no gap over [maxGapMinutes], and where no step sample in that stretch is over
// [maxSteps60]; null when there is no such stretch.
//
// The latest, not the first (2026-12-27): the caller remembers the episode it has already acted on, so an
// older episode must never hide a newer one behind it.
internal fun sustainedLowEpisode(
    series: List<Pair<Long, Double>>,
    steps60At: List<Pair<Long, Int>>,
    sustainedMinutes: Int,
    maxMgdl: Double,
    maxSteps60: Int,
    maxGapMinutes: Int = 5,
    ignoreAt: (Long) -> Boolean = { false },
): Long? {
    if (series.size < 2) return null
    val needMs = sustainedMinutes * 60_000L
    val maxGapMs = maxGapMinutes * 60_000L
    var streakStart = -1L
    var previous = -1L
    var lastEnd: Long? = null
    fun qualifies(end: Long): Boolean {
        if (streakStart < 0L || end - streakStart < needMs) return false
        return steps60At.none { it.first in streakStart..end && it.second > maxSteps60 }
    }
    for ((ts, mgdl) in series) {
        if (previous >= 0L && ts - previous > maxGapMs) {
            if (qualifies(previous)) lastEnd = previous
            streakStart = -1L
        }
        // A reading at an ignored time counts as not low, so it can neither start nor extend an episode.
        if (mgdl < maxMgdl && !ignoreAt(ts)) {
            if (streakStart < 0L) streakStart = ts
        } else {
            if (qualifies(previous)) lastEnd = previous
            streakStart = -1L
        }
        previous = ts
    }
    if (previous >= 0L && qualifies(previous)) lastEnd = previous
    return lastEnd
}

internal enum class ProfileBatchSlot { LOW_A, LOW_B, LOW_C, STD_A, STD_B, STD_C, OTHER }

// The running profile's place on the Low then Standard ladder. A name that is not on its ladder
// uses the shared letter. Anything else is OTHER.
internal fun profileBatchSlot(
    running: String,
    lowRole: String,
    standardRole: String,
    lowIndex: Int,
    standardIndex: Int,
    sharedIndex: Int,
): ProfileBatchSlot {
    if (running == lowRole) {
        return when (if (lowIndex >= 0) lowIndex else sharedIndex) {
            0 -> ProfileBatchSlot.LOW_A
            1 -> ProfileBatchSlot.LOW_B
            else -> ProfileBatchSlot.LOW_C
        }
    }
    if (running == standardRole) {
        return when (if (standardIndex >= 0) standardIndex else sharedIndex) {
            0 -> ProfileBatchSlot.STD_A
            1 -> ProfileBatchSlot.STD_B
            else -> ProfileBatchSlot.STD_C
        }
    }
    return ProfileBatchSlot.OTHER
}

// One step. [thenLow] means switch the running profile to Low after the rung write.
// [thenStandard] means switch it to Standard, and the rung write itself must not switch.
internal data class BatchStep(val index: Int, val switchRunning: Boolean, val thenLow: Boolean, val thenStandard: Boolean)

internal fun profileBatchStep(slot: ProfileBatchSlot, up: Boolean): BatchStep? = if (up) when (slot) {
    ProfileBatchSlot.LOW_A -> BatchStep(1, switchRunning = true, thenLow = false, thenStandard = false)
    ProfileBatchSlot.LOW_B -> BatchStep(2, switchRunning = true, thenLow = false, thenStandard = false)
    ProfileBatchSlot.LOW_C -> BatchStep(0, switchRunning = false, thenLow = false, thenStandard = true)
    ProfileBatchSlot.STD_A -> BatchStep(1, switchRunning = true, thenLow = false, thenStandard = false)
    ProfileBatchSlot.STD_B -> BatchStep(2, switchRunning = true, thenLow = false, thenStandard = false)
    else -> null
} else when (slot) {
    ProfileBatchSlot.STD_C -> BatchStep(1, switchRunning = true, thenLow = false, thenStandard = false)
    ProfileBatchSlot.STD_B -> BatchStep(0, switchRunning = true, thenLow = false, thenStandard = false)
    ProfileBatchSlot.STD_A -> BatchStep(2, switchRunning = true, thenLow = true, thenStandard = false)
    ProfileBatchSlot.LOW_C -> BatchStep(1, switchRunning = true, thenLow = false, thenStandard = false)
    ProfileBatchSlot.LOW_B -> BatchStep(0, switchRunning = true, thenLow = false, thenStandard = false)
    else -> null
}

internal enum class BatchChoice { NONE, BOTH_HOLDS, HOLD_A, HOLD_C, STEP_DOWN, STEP_UP }

// Hold A and hold C together do nothing. A down step wins over an up step.
// A poor-response mark, 2 hours over 12.0 mmol, or 2 hours of UKF raw over 14.0 mmol steps up.
// A gentle-hypo mark, or two morning role changes, steps down.
internal fun profileBatchChoice(
    holdA: Boolean,
    holdC: Boolean,
    autoOn: Boolean,
    bgl12For2h: Boolean,
    ukf14For2h: Boolean,
    poorResponseRecent: Boolean,
    gentleHypoRecent: Boolean,
    morningStreak: Int,
): BatchChoice = when {
    holdA && holdC -> BatchChoice.BOTH_HOLDS
    holdA -> BatchChoice.HOLD_A
    holdC -> BatchChoice.HOLD_C
    !autoOn -> BatchChoice.NONE
    gentleHypoRecent || morningStreak >= 2 -> BatchChoice.STEP_DOWN
    poorResponseRecent || bgl12For2h || ukf14For2h -> BatchChoice.STEP_UP
    else -> BatchChoice.NONE
}

internal fun heldSince(now: Long, high: Boolean, previous: Long): Long =
    if (!high) 0L else if (previous == 0L) now else previous

internal fun heldForHours(now: Long, since: Long, hours: Int): Boolean =
    since != 0L && now - since >= hours * 3_600_000L

// Null is a battery level the phone has not reported yet. It read as 0% before (2026-10-28), so the safety profile could
// start right after an app start or an install.
internal fun batteryAtOnePercent(batteryPercent: Int?): Boolean = batteryPercent != null && batteryPercent <= 1

// The first loop of a low battery episode: the SMS, the note and the notification go out once, whatever the glucose.
internal fun battery1ShouldWarn(warned: Boolean, livePump: Boolean, batteryPercent: Int?): Boolean =
    !warned && livePump && batteryAtOnePercent(batteryPercent)

// 2026-10-28, per explicit request: half basal for the hours after the phone dies is safe only when BG is under 7.0 mmol/L
// and not rising (delta and short delta at most +0.1 mmol/L). Otherwise the switch waits, and is tried again every loop.
internal fun battery1GlucoseAllows(bg: Double, delta: Double, shortDelta: Double): Boolean =
    bg < 7.0 * Constants.MMOLL_TO_MGDL && delta <= 0.1 * Constants.MMOLL_TO_MGDL && shortDelta <= 0.1 * Constants.MMOLL_TO_MGDL

internal fun battery1ShouldFire(
    ready: Boolean,
    running: String,
    safetyName: String,
    batteryPercent: Int?,
    livePump: Boolean,
    bg: Double,
    delta: Double,
    shortDelta: Double,
): Boolean = ready && livePump && safetyName.isNotBlank() && running != safetyName && batteryAtOnePercent(batteryPercent) &&
    battery1GlucoseAllows(bg, delta, shortDelta)

internal fun missingProfileRoles(standardFound: Boolean, lowFound: Boolean, safetyFound: Boolean): List<String> =
    listOfNotNull(
        if (standardFound) null else "Standard",
        if (lowFound) null else "Low",
        if (safetyFound) null else "Safety",
    )

// Same number match the other app uses to mark the running profile: 105 and 110 before 100,
// then 70, 80, 90. A steroid name, or a name with %, is never written into a Standard or Low slot.
internal fun digitRoleKey(profileName: String): String? {
    if (profileName.contains("steroid", ignoreCase = true) || profileName.contains("%")) return null
    fun has(number: Int) = Regex("(?<!\\d)$number(?!\\d)").containsMatchIn(profileName)
    return when {
        has(105) -> "autoisf_standard105_profile_name"
        has(110) -> "autoisf_standard110_profile_name"
        has(70) -> "autoisf_low70_profile_name"
        has(80) -> "autoisf_low80_profile_name"
        has(90) -> "autoisf_low90_profile_name"
        has(100) -> "autoisf_standard100_profile_name"
        else -> null
    }
}

// Fills a blank role when exactly one profile name matches that number.
// Low current and Standard current are filled only when exactly one tier on that ladder is known.
internal fun blankRoleFills(roleValues: Map<String, String>, profileNames: List<String>): Map<String, String> {
    val writes = linkedMapOf<String, String>()
    val grouped = linkedMapOf<String, MutableList<String>>()
    for (name in profileNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
        val key = digitRoleKey(name) ?: continue
        grouped.getOrPut(key) { mutableListOf() }.add(name)
    }
    for ((key, names) in grouped) {
        if (names.size != 1) continue
        if (roleValues[key].orEmpty().trim().isNotEmpty()) continue
        writes[key] = names.single()
    }
    fillCurrentFromSingleTier(
        writes = writes,
        roleValues = roleValues,
        currentKey = "autoisf_low_profile_name",
        tierKeys = listOf("autoisf_low70_profile_name", "autoisf_low80_profile_name", "autoisf_low90_profile_name"),
    )
    fillCurrentFromSingleTier(
        writes = writes,
        roleValues = roleValues,
        currentKey = "autoisf_standard_profile_name",
        tierKeys = listOf(
            "autoisf_standard100_profile_name",
            "autoisf_standard105_profile_name",
            "autoisf_standard110_profile_name",
        ),
    )
    return writes
}

private fun fillCurrentFromSingleTier(
    writes: MutableMap<String, String>,
    roleValues: Map<String, String>,
    currentKey: String,
    tierKeys: List<String>,
) {
    if (roleValues[currentKey].orEmpty().trim().isNotEmpty()) return
    val known = tierKeys.mapNotNull { key ->
        writes[key] ?: roleValues[key].orEmpty().trim().takeIf { it.isNotEmpty() }
    }.distinct()
    if (known.size == 1) writes[currentKey] = known.single()
}
