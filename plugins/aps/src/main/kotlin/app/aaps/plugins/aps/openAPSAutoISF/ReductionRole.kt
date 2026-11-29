package app.aaps.plugins.aps.openAPSAutoISF

/**
 * 2026-11-30, per explicit request: a profile switch at 100%, no time shift and no length. While such a switch runs there is no
 * reduction left to end, so the role a reduction saved earlier is stale and is not used.
 */
internal fun plainPermanent100(percentage: Int, timeshiftMs: Long, durationMs: Long): Boolean =
    percentage == 100 && timeshiftMs == 0L && durationMs == 0L
