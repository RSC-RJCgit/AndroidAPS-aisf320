package app.aaps.core.interfaces.nsclient

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class ChargingChange(val timestamp: Long, val charging: Boolean)

/** Per Nightscout uploader. The first known state is a baseline, never a plug event. */
class ChargingHistory {
    private data class History(val last: ChargingChange, val changes: List<ChargingChange>)
    private val history = MutableStateFlow<History?>(null)
    val changes: List<ChargingChange> get() = history.value?.changes.orEmpty()

    fun record(timestamp: Long, charging: Boolean?) {
        if (charging == null || timestamp <= 0L) return
        history.update { previous ->
            if (previous != null && timestamp <= previous.last.timestamp) return@update previous
            val next = ChargingChange(timestamp, charging)
            val recent = previous?.changes.orEmpty().dropWhile { it.timestamp < timestamp - 48 * 60 * 60_000L }
            History(next, if (previous != null && previous.last.charging != charging) recent + next else recent)
        }
    }
}
