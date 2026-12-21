package app.aaps.core.interfaces.nsclient

import kotlin.test.Test
import kotlin.test.assertEquals

class ChargingHistoryTest {
    @Test
    fun onlyConfirmedChangesCreateMarks() {
        val history = ChargingHistory()
        history.record(1, false)
        history.record(2, null)
        history.record(3, false)
        history.record(4, true)
        history.record(4, false)
        history.record(2, false)
        history.record(5, true)
        history.record(6, false)
        assertEquals(listOf(ChargingChange(4, true), ChargingChange(6, false)), history.changes)
        history.record(49 * 60 * 60_000L, false)
        assertEquals(emptyList(), history.changes)
    }
}
