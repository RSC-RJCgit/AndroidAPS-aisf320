package app.aaps.core.interfaces.queue

import app.aaps.core.data.model.BS
import kotlinx.coroutines.flow.MutableStateFlow

/** One automatic pump request per calculation. A new calculation cannot clear an outstanding request. */
class AutomaticBolusGate {
    class Cycle internal constructor(internal val history: Triple<Long, Long, Double>?, internal val started: Long) {
        val lastTime: Long get() = history?.second ?: 0L
    }
    private class AwaitingHistory(val cycle: Cycle)
    private class Sending(val cycle: Cycle)
    private class Calculating(val cycle: Cycle)
    private val state = MutableStateFlow<Any?>(null)

    private fun key(last: BS?) = last?.let { Triple(it.id, it.timestamp, it.amount) }

    fun begin(last: BS?, now: Long, busy: Boolean): Cycle? {
        val previous = state.value
        if (previous is Sending) return null
        // A pump callback may precede the history write. Do not reuse the pre-delivery history.
        if (previous is AwaitingHistory) {
            if (busy || last == null || last.amount <= 0.0 || last.timestamp < previous.cycle.started ||
                key(last) == previous.cycle.history
            ) return null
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
        if (cycle == null || busy || now - cycle.started !in 0L..600_000L || cycle.history != key(last)) return false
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
    }
}
