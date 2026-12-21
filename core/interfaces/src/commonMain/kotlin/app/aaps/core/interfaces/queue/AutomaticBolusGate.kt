package app.aaps.core.interfaces.queue

import app.aaps.core.data.model.BS
import kotlinx.coroutines.flow.MutableStateFlow

/** One automatic pump request per calculation. A new calculation cannot clear an outstanding request. */
class AutomaticBolusGate {
    class Cycle internal constructor(internal val history: Triple<Long, Long, Double>?, internal val started: Long) {
        val lastTime: Long get() = history?.second ?: 0L
    }
    /** A state that holds the gate shut until the pump answers. Both carry an age, so neither can hold it for ever. */
    private interface Held {

        val cycle: Cycle
    }

    private class AwaitingHistory(override val cycle: Cycle) : Held
    private class Sending(override val cycle: Cycle) : Held
    private class Calculating(val cycle: Cycle)
    private val state = MutableStateFlow<Any?>(null)

    private fun key(last: BS?) = last?.let { Triple(it.id, it.timestamp, it.amount) }

    fun begin(last: BS?, now: Long, busy: Boolean, onRelease: (String) -> Unit = {}): Cycle? {
        val previous = state.value
        // Let go of a state that is too old (2026-12-21, per explicit request). Neither shut state could end by itself:
        // Sending waits for a pump callback that may never come, and AwaitingHistory waits for a bolus newer than the
        // cycle, which a pump clock behind the phone's never produces. Since the gate then refuses every calculation,
        // no new bolus could arrive to release it either. On 21 December the master gave no automatic bolus from 17:00
        // until it was restarted, basal going on as normal, and nothing in the log said the gate was the reason.
        val stale = (previous as? Held)?.takeIf { now - it.cycle.started > STATE_MAX_AGE_MS }
        if (stale != null) onRelease(RELEASED)
        else {
            if (previous is Sending) return null
            // A pump callback may precede the history write. Do not reuse the pre-delivery history.
            if (previous is AwaitingHistory) {
                if (busy || last == null || last.amount <= 0.0 || last.timestamp < previous.cycle.started ||
                    key(last) == previous.cycle.history
                ) return null
            }
        }
        val cycle = if (busy) null else Cycle(key(last), now)
        return if (state.compareAndSet(previous, cycle?.let { Calculating(it) })) cycle else null
    }

    fun publish(cycle: Cycle?) {
        val current = state.value
        if (current is Calculating && current.cycle === cycle) state.compareAndSet(current, cycle)
    }

    fun snapshot(): Cycle? = state.value as? Cycle

    fun claim(cycle: Cycle?, last: BS?, now: Long, busy: Boolean = false): Boolean {
        if (cycle == null || busy || now - cycle.started !in 0L..STATE_MAX_AGE_MS || cycle.history != key(last)) return false
        return state.compareAndSet(cycle, Sending(cycle))
    }

    // Called by the pump callback, not on enqueue. A fresh calculation is required even after failure.
    fun finished(cycle: Cycle?, delivered: Boolean) {
        val current = state.value
        if (current is Sending && current.cycle === cycle) {
            state.compareAndSet(current, if (delivered) AwaitingHistory(current.cycle) else null)
        }
    }

    companion object {
        val shared = AutomaticBolusGate()
        const val WAIT = "Waiting for a fresh APS calculation after bolus activity"

        /** How long a shut state may hold the gate. The loop runs every five minutes, so one cycle may still be held. */
        const val STATE_MAX_AGE_MS = 600_000L
        const val RELEASED = "The automatic bolus gate was held too long and has been released; see AutomaticBolusGate"
    }
}
