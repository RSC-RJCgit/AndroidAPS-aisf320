package app.aaps.ui.compose.overview.graphs

import app.aaps.core.interfaces.overview.graph.BasalGraphData
import app.aaps.core.interfaces.overview.graph.DominantIsf
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VisibleColumnScaleTest {
    @Test
    fun partialSlicesCountButOffscreenTotalsDoNot() {
        val columns = listOf(10.0, 1.0, 2.0, 12.0).mapIndexed { i, units ->
            InsulinColumn(i * 10L, (i + 1) * 10L, units, DominantIsf.NONE)
        }
        val top = visibleInsulinTop(columns, 15L to 22L)
        assertTrue(top >= 2.0 && top < 10.0)
        assertEquals(top, visibleInsulinTop(columns, 10L to 30L))
        assertTrue(visibleInsulinTop(columns, 40L to 50L) >= 12.0)
    }

    @Test
    fun basalUsesTheRateAlreadyRunningAndAllVisibleColours() {
        val data = BasalGraphData(
            profileBasal = listOf(GraphDataPoint(0L, 0.5), GraphDataPoint(60L, 0.5)),
            actualBasal = listOf(GraphDataPoint(0L, 9.0), GraphDataPoint(10L, 1.0), GraphDataPoint(60L, 1.0)),
            maxBasal = 9.0,
            ppTemp = listOf(GraphDataPoint(20L, 3.0), GraphDataPoint(30L, 0.0))
        )
        val early = visibleBasalTop(data, 10L to 20L)
        assertTrue(early >= 1.0 && early < 3.0)
        val later = visibleBasalTop(data, 25L to 27L)
        assertTrue(later >= 3.0 && later < 9.0)
        assertEquals(0.5, linearColumnHeight(later / 2, later), 1e-9)
    }

    @Test
    fun emptyWindowsAndInvalidAmountsStayFinite() {
        assertEquals(1.0, visibleInsulinTop(emptyList(), 0L to 10L))
        assertEquals(1.0, visibleBasalTop(BasalGraphData(emptyList(), emptyList(), 0.0), 0L to 10L))
        assertEquals(0.0, linearColumnHeight(Double.NaN, 1.0))
    }
}
