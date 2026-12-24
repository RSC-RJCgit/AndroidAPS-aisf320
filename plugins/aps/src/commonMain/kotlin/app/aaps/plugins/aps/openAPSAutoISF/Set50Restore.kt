package app.aaps.plugins.aps.openAPSAutoISF

/**
 * 2026-11-27, per explicit request: where the end of a Set50 hypo 50% goes (PP50.Off, Usual2). Set50 drops to the Low role at 50%;
 * when it fired while a Standard-role profile ran ([markAt], under 12 hours ago) and a Low-role profile still runs:
 * - 06:00-22:00: back to the current Standard role at 100% ([Standard]);
 * - 22:00-06:00: stay on Low as before, the overnight rule, and keep the mark for the first daytime restore ([KeepLow]).
 * Otherwise [None]: the restore works as before. 27 Nov Live: Low Tier A 07:18-08:42 at BG 7-9.8 until a manual switch.
 * 2026-11-28, per explicit request: a Set50 from a Steroid tier profile is marked too (that profile at 50% counts as still dropped,
 * runningLowRole = true), and [Standard] resumes the exact profile saved at Set50 - the Steroid profile, or the Standard of the
 * tier that ran (B included) - rather than the current Standard role.
 */
internal enum class Set50Restore { None, Standard, KeepLow }

internal fun set50Restore(markAt: Long, now: Long, runningLowRole: Boolean, minuteOfDay: Int): Set50Restore = when {
    markAt <= 0L || markAt > now || now - markAt > SET50_RESTORE_MAX_MS || !runningLowRole -> Set50Restore.None
    minuteOfDay >= 22 * 60 || minuteOfDay < 6 * 60                                        -> Set50Restore.KeepLow
    else                                                                                   -> Set50Restore.Standard
}

internal const val SET50_RESTORE_MAX_MS = 12 * 3_600_000L

/**
 * The profile a Set50 resumes when its daytime restore runs (2026-12-24, per explicit request).
 *
 * Where Set50 saved a Standard-role name, the live Standard role is what comes back, so a tier moved since stands: raised by
 * the day tier B floor, or dropped to tier A by a hypo reset. The saved name is frozen at the moment Set50 fired, and
 * putting it back wrote over the later decision -- 24 Dec Live 14:14, where the floor raised Standard to Profile130 and the
 * restore put the saved Profile110 back 21 seconds later. Reading the live role also makes the floor a floor here with
 * nothing added, because the floor raises that very role.
 *
 * A Steroid tier profile sits in neither role ladder, and there the exact saved profile is still the one to resume. Either
 * side falls back to the other, so a blank choice or one that is no longer a stored profile still resumes something.
 */
internal fun set50ResumeName(savedIsStandardRole: Boolean, liveStandard: String?, savedProfile: String?): String? =
    if (savedIsStandardRole) liveStandard ?: savedProfile else savedProfile ?: liveStandard
