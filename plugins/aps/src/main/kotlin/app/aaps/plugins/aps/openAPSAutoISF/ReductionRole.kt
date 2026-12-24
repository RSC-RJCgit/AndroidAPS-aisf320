package app.aaps.plugins.aps.openAPSAutoISF

/**
 * 2026-11-30, per explicit request: a profile switch at 100%, no time shift and no length. While such a switch runs there is no
 * reduction left to end, so the role a reduction saved earlier is stale and is not used.
 */
internal fun plainPermanent100(percentage: Int, timeshiftMs: Long, durationMs: Long): Boolean =
    percentage == 100 && timeshiftMs == 0L && durationMs == 0L

/**
 * The profile a Set50 resumes when its daytime restore runs (2026-12-24, per explicit request).
 *
 * Where Set50 saved a Standard-role name, the live Standard role is what comes back, so a tier moved since stands: raised by
 * the day tier B floor, or dropped to Tier A by a hypo reset. The saved name is frozen at the moment Set50 fired, and
 * putting it back wrote over the later decision -- 24 Dec Live 14:14, where the floor raised Standard to Profile130 and the
 * restore put the saved Profile110 back 21 seconds later. Reading the live role also makes the floor a floor here with
 * nothing added, because the floor raises that very role.
 *
 * A Steroid tier profile sits in neither role ladder, and there the exact saved profile is still the one to resume. Either
 * side falls back to the other, so a blank choice or one that is no longer a stored profile still resumes something.
 */
internal fun set50ResumeName(savedIsStandardRole: Boolean, liveStandard: String?, savedProfile: String?): String? =
    if (savedIsStandardRole) liveStandard ?: savedProfile else savedProfile ?: liveStandard
