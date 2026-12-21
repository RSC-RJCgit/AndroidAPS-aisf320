package app.aaps.ui.compose.overview.graphs

import app.aaps.ui.compose.overview.circleDelta
import kotlin.test.Test
import kotlin.test.assertEquals

class DayNavGestureTest {
    @Test
    fun verticalScrollNeverPicksEvenAfterTurningSideways() {
        val gesture = DayNavGesture(8f)
        assertEquals(DayNavAction.Wait, gesture.action(1f, 3f, true))
        assertEquals(DayNavAction.Cancel, gesture.action(3f, -12f, true))
        assertEquals(DayNavAction.Cancel, gesture.action(40f, -12f, false))
    }

    @Test
    fun tapsPickOnlyOnReleaseAndDragsPickWhileMoving() {
        val tap = DayNavGesture(8f)
        assertEquals(DayNavAction.Wait, tap.action(0f, 0f, true))
        assertEquals(DayNavAction.Pick, tap.action(2f, 1f, false))
        val drag = DayNavGesture(8f)
        assertEquals(DayNavAction.Pick, drag.action(-10f, 2f, true))
        assertEquals(DayNavAction.Pick, drag.action(-20f, 4f, true))
        assertEquals(DayNavAction.Cancel, DayNavGesture(8f).action(6f, 6f, false))
    }

    @Test
    fun rawDeltaLimitsBothDirectionsWithoutReversingTheChip() {
        assertEquals(1.0, circleDelta(2.0, 1.0))
        assertEquals(-1.0, circleDelta(-2.0, -1.0))
        assertEquals(1.0, circleDelta(1.0, 2.0))
        assertEquals(-1.0, circleDelta(-1.0, -2.0))
        assertEquals(0.0, circleDelta(2.0, -1.0))
        assertEquals(0.0, circleDelta(-2.0, 1.0))
        assertEquals(0.0, circleDelta(0.0, 1.0))
    }
}
