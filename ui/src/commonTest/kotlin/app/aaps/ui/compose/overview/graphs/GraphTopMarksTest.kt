package app.aaps.ui.compose.overview.graphs

import app.aaps.core.interfaces.nsclient.ChargingChange
import app.aaps.core.interfaces.overview.graph.TherapyEventGraphPoint
import app.aaps.core.interfaces.overview.graph.TherapyEventType
import kotlin.test.Test
import kotlin.test.assertEquals

class GraphTopMarksTest {
    @Test
    fun compressionUsesOnlyRecordedEventsAndKeepsChargingMarks() {
        fun note(time: Long, label: String) = TherapyEventGraphPoint(time, TherapyEventType.GENERAL, label, 0L)
        val events = listOf(note(4, "CompConf"), note(2, "CompSusp"), note(2, "CompSusp"), note(3, "other"), note(6, "CompSusp"))
        val charges = listOf(ChargingChange(1, true), ChargingChange(5, false))
        assertEquals(
            listOf(GraphTopMark(1, "C"), GraphTopMark(2, "X"), GraphTopMark(4, "x"), GraphTopMark(5, "c"), GraphTopMark(6, "X")),
            graphTopMarks(charges, events)
        )
    }
}
