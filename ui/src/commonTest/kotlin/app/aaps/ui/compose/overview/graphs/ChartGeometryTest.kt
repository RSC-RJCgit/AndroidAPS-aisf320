package app.aaps.ui.compose.overview.graphs

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Scroll and zoom copied between graphs of different layout keep the same time (2026-10-24). */
class ChartGeometryTest {

    // The BG graph: a 48 dp marker, so wider steps and more padding. A lower graph: a small marker.
    private val bg = ChartGeometry(minX = 0.0, xStep = 1.0, baseSpacing = 60f, baseScalableStart = 0f, unscalableStart = 24f)
    private val lower = ChartGeometry(minX = 0.0, xStep = 1.0, baseSpacing = 10f, baseScalableStart = 0f, unscalableStart = 2f)

    @Test
    fun aScrollBecomesTheSameTime() {
        val zoom = 0.5f
        val bgScroll = 3024f // 24 + 60 * 0.5 * 100: minute 100 at the left edge
        val lowerZoom = convertZoom(zoom, bg, lower)
        val lowerScroll = convertScroll(bgScroll, bg, zoom, lower, lowerZoom)
        assertEquals(100.0, bg.xAt(bgScroll, zoom), 1e-6)
        assertEquals(100.0, lower.xAt(lowerScroll, lowerZoom), 1e-3)
    }

    @Test
    fun aZoomBecomesTheSameMinutesPerWidth() {
        val lowerZoom = convertZoom(0.5f, bg, lower)
        // Pixels per minute must be equal: 60 * 0.5 on BG, 10 * lowerZoom below
        assertEquals(60f * 0.5f, 10f * lowerZoom, 1e-4f)
    }

    @Test
    fun withoutALayoutNothingChanges() {
        assertEquals(1234f, convertScroll(1234f, null, 1f, lower, 1f))
        assertEquals(0.7f, convertZoom(0.7f, bg, null))
    }

    @Test
    fun withoutALayoutThereIsNoConvertedScroll() {
        assertNull(convertScrollOrNull(1234f, null, 1f, lower, 1f))
        assertNull(convertScrollOrNull(1234f, bg, 1f, null, 1f))
    }

    /**
     * A graph reports a zoom of 0 until it has been measured once. Vico starts every zoom at 0 and only sets a real
     * one in its first layout pass, so after a rebuild one graph can still be at 0 while the others are not.
     */
    @Test
    fun beforeTheFirstMeasureThereIsNoConvertedScroll() {
        assertNull(convertScrollOrNull(3024f, bg, 0.5f, lower, 0f))
        assertNull(convertScrollOrNull(3024f, bg, 0f, lower, 0.5f))
    }

    /**
     * Why the null matters: the old pass-through handed the main graph's own pixels to a graph of a different width.
     * That graph has its own pixels per minute, so the same number of pixels is a different time, and the sync then
     * read the difference as the graph moving itself and copied over it, every tick (2026-12-19, seen on the desktop
     * as "shareScroll ignored" every two seconds for the steps graph).
     */
    @Test
    fun theMainGraphsOwnPixelsWouldPutALowerGraphAtAnotherTime() {
        val zoom = 0.5f
        val bgScroll = 3024f
        // The lower graph has not been measured yet, so its zoom is still 0 and nothing can be converted.
        val passedThrough = convertScroll(bgScroll, bg, zoom, lower, 0f)
        assertEquals(bgScroll, passedThrough, "the old code gave the main graph's own pixels back unchanged")
        assertNull(convertScrollOrNull(bgScroll, bg, zoom, lower, 0f), "the new code refuses instead")
        // Once that graph is measured it uses its own zoom, and the pixels written to it then mean another time.
        val wrongTime = lower.xAt(passedThrough, zoom)
        val wantedTime = bg.xAt(bgScroll, zoom)
        assertEquals(100.0, wantedTime, 1e-6)
        assertTrue(
            abs(wrongTime - wantedTime) > 60.0,
            "the unconverted scroll should land an hour or more away, but it was $wrongTime against $wantedTime"
        )
    }
}
