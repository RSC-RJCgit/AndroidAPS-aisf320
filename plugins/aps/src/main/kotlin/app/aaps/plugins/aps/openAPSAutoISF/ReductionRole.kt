package app.aaps.plugins.aps.openAPSAutoISF

/**
 * 2026-11-30, per explicit request: a profile switch at 100%, no time shift and no length. While such a switch runs there is no
 * reduction left to end, so the role a reduction saved earlier is stale and is not used.
 */
internal fun plainPermanent100(percentage: Int, timeshiftMs: Long, durationMs: Long): Boolean =
    percentage == 100 && timeshiftMs == 0L && durationMs == 0L

/**
 * The profile a Set50 resumes when its daytime restore runs: the exact profile saved when Set50 fired.
 *
 * 2026-12-25, per explicit request, putting back the rule of 2026-11-28. In between (2026-12-24) a Standard-role save
 * resumed the live Standard role instead, because a tier moved during the reduction was written over -- 24 Dec Live
 * 14:14, where the day tier B floor raised Standard to Profile130 and this restore put the saved Profile110 back 21
 * seconds later. That clash cannot happen any more: a reduction now holds the tier rules still while it runs (see
 * `OpenAPSAutoISFPlugin.reductionHolds`), so nothing can have moved the tier in between and the saved name is the
 * truthful answer again.
 *
 * [liveStandard] is the fallback for a blank save or one that is no longer a stored profile, so the restore always
 * resumes something.
 */
internal fun set50ResumeName(liveStandard: String?, savedProfile: String?): String? = savedProfile ?: liveStandard

/**
 * The profile a timed percent goes on when the caller names none (2026-12-28, per explicit request): the profile switch that
 * was ASKED for, and the effective one only when nothing is waiting.
 *
 * [requestedName] comes from the newest profile switch, which is written at once. [effectiveName] comes from the effective
 * switch, which only catches up when the switch takes effect, so it still names the OLD profile for a moment after a switch.
 * A block that switches and then boosts read the effective name, so it wrote the old profile back at that percent and undid
 * its own switch: StuckHighRescue escalated both roles to Tier C, switched the running profile, then put the pre-escalation
 * profile back at 130% for 30 minutes; PodChangeHighPP130 did the same over 60 minutes with its switch to Standard.
 */
internal fun percentProfileName(requestedName: String?, effectiveName: String): String =
    requestedName?.trim()?.takeIf { it.isNotBlank() } ?: effectiveName
