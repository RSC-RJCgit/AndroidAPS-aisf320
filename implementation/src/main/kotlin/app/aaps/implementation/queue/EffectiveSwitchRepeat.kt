package app.aaps.implementation.queue

import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.PS

/** How recent the applied switch must be for a repeat of the same switch to be skipped (see [repeatsActiveEffectiveSwitch]). */
internal const val EFFECTIVE_SWITCH_REPEAT_MS = 60_000L

/**
 * 2026-12-02, per explicit request: true when [active], the applied switch now in force, was written under a minute ago for
 * the same profile, percentage, time shift and length as [requested]. Then no second applied switch is written.
 *
 * Every switch on Live wrote two identical applied switches 1-3 s apart (Nightscout, 30 Nov): saving the switch fires the
 * change event, and saving it again with its Nightscout id fires it once more. The second pump call answers "already set"
 * with success, and that success wrote a second row. A real new switch differs in one of these, or comes later.
 */
internal fun repeatsActiveEffectiveSwitch(active: EPS?, requested: PS, now: Long): Boolean =
    active != null &&
        now - active.timestamp in 0..EFFECTIVE_SWITCH_REPEAT_MS &&
        active.originalProfileName == requested.profileName &&
        active.originalPercentage == requested.percentage &&
        active.originalTimeshift == requested.timeshift &&
        active.originalDuration == requested.duration
