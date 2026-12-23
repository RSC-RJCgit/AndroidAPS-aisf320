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

    // The shape the app really produces: saveCarePortalNote gives every note a one minute duration, so the cache
    // maps it to GENERAL_WITH_DURATION. The test above used GENERAL with no duration, which the loop never writes,
    // so it passed while no mark was drawn on any real graph (2026-12-23).
    @Test
    fun compressionNotesAreMarkedWhenTheyCarryADuration() {
        val minute = 60_000L
        fun realNote(time: Long, label: String) =
            TherapyEventGraphPoint(time, TherapyEventType.GENERAL_WITH_DURATION, label, minute)
        val events = listOf(realNote(2, "CompSusp"), realNote(4, "CompConf"), realNote(3, "Set50"))
        assertEquals(
            listOf(GraphTopMark(2, "X"), GraphTopMark(4, "x")),
            graphTopMarks(emptyList(), events)
        )
    }
}
