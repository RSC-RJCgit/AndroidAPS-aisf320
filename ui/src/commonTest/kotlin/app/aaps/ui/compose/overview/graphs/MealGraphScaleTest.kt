package app.aaps.ui.compose.overview.graphs

import app.aaps.ui.compose.overview.graphs.upstream.EMPTY_AXIS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MealGraphScaleTest {
    private fun scale(
        primary: List<Pair<Double, Double>>,
        overlay: List<Pair<Double, Double>> = emptyList(),
        iob: Boolean = true,
        basal: Boolean = false,
        extended: List<Triple<Double, Double, Double>> = emptyList()
    ) = mealGraphScale(iob, primary, extended, emptyList(), overlay, 10.0, 20.0, basal)

    @Test
    fun offscreenPeaksDoNotFlattenEitherCurve() {
        val axes = scale(listOf(0.0 to 15.0, 12.0 to 1.2), listOf(4.0 to 110.0, 15.0 to 12.0))
        assertTrue(axes.left.max >= 1.2 && axes.left.max < 15.0)
        val grams = requireNotNull(axes.grams)
        assertTrue(grams.max >= 12.0 && grams.max < 110.0)
        assertEquals(axes.left.max, axes.project(grams.max), 1e-9)
    }

    @Test
    fun negativeInsulinKeepsTheSameZeroAsCarbsBelowBasal() {
        val axes = scale(listOf(10.0 to -1.0, 12.0 to 2.0), listOf(15.0 to 30.0), basal = true)
        assertTrue(axes.left.min <= -1.0)
        assertEquals(0.0, axes.project(0.0), 1e-9)
        assertTrue(axes.project(30.0) <= axes.left.max + 1e-9)
        assertEquals(1.0 - BASAL_HEIGHT_FRACTION, (axes.left.max - axes.left.min) / (axes.plotTop - axes.left.min), 1e-9)
    }

    @Test
    fun standaloneCarbsUseGramsAndFallBackToLoadedHistoryInAGap() {
        val axes = scale(listOf(0.0 to 32.0, 1.0 to 32.0), iob = false)
        assertEquals(0.0, axes.left.min, 1e-9)
        assertTrue(axes.plotTop >= 32.0)
        assertNull(axes.grams)
    }

    @Test
    fun noInsulinDoesNotInventInsulinLabelsOrHideCarbs() {
        val empty = scale(emptyList())
        assertEquals(EMPTY_AXIS, empty.left)
        assertNull(empty.leftLabels)
        val carbs = scale(emptyList(), listOf(12.0 to 20.0))
        assertNull(carbs.leftLabels)
        assertEquals(20.0, carbs.project(20.0), 1e-9)
    }

    @Test
    fun extendedBolusSpanningTheWindowIsIncluded() {
        val axes = scale(listOf(12.0 to 0.4), extended = listOf(Triple(0.0, 30.0, 3.0)))
        assertTrue(axes.left.max >= 3.0)
    }

    @Test
    fun flatAndInvalidSamplesKeepAFiniteRange() {
        val axes = scale(listOf(11.0 to 0.0, 12.0 to Double.NaN), listOf(12.0 to 0.0))
        assertTrue(axes.plotTop.isFinite() && axes.plotTop > axes.left.min)
        assertTrue(axes.project(0.0).isFinite())
    }
}
