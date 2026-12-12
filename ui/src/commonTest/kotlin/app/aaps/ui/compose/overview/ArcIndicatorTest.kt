package app.aaps.ui.compose.overview

import app.aaps.core.data.model.TrendArrow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Where the trend sits on the BG ring and how many triangles it gets, see [toArcIndicator].
 * Upstream (5f338c152e) draws double and triple as one "fast" mark; this fork keeps its ring with 1, 2 or 3 triangles,
 * so the test checks that design (2026-12-13).
 */
class ArcIndicatorTest {

    @Test
    fun doubleAndTripleSitAtThePlaceOfSingleWithMoreTriangles() {
        for ((single, faster, triangles) in listOf(
            Triple(TrendArrow.SINGLE_UP, TrendArrow.DOUBLE_UP, 2),
            Triple(TrendArrow.SINGLE_UP, TrendArrow.TRIPLE_UP, 3),
            Triple(TrendArrow.SINGLE_DOWN, TrendArrow.DOUBLE_DOWN, 2),
            Triple(TrendArrow.SINGLE_DOWN, TrendArrow.TRIPLE_DOWN, 3)
        )) {
            assertEquals(single.toArcIndicator()!!.centerAngle, faster.toArcIndicator()!!.centerAngle, "$faster")
            assertEquals(1, single.toArcIndicator()!!.triangleCount, "$single")
            assertEquals(triangles, faster.toArcIndicator()!!.triangleCount, "$faster")
        }
    }

    @Test
    fun theOtherTrendsHaveOneTriangle() {
        for (trend in listOf(TrendArrow.FORTY_FIVE_UP, TrendArrow.FLAT, TrendArrow.FORTY_FIVE_DOWN)) {
            assertEquals(1, trend.toArcIndicator()!!.triangleCount, "$trend")
        }
    }

    @Test
    fun noTrendIsNotDrawn() {
        assertNull(TrendArrow.NONE.toArcIndicator())
    }
}
