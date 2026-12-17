package app.aaps.ui.compose.overview.graphs

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/**
 * Regression coverage for the "nice numbers" axis-scaling math (Heckbert's algorithm and its
 * pivot/zero-floor variants), extracted during the Step 4 graph-scale refactor. Expected values
 * verified by direct calculation against the algorithm, not guessed — several were hand-verified
 * during that work and are pinned here so a future change can't silently re-break them.
 */
internal class GraphUtilsTest {

    /**
     * #5418: the "now + 2 h" scroll after a reset waited for a scroll limit above 0. With an axis that fits in the
     * start window that limit stays 0, so the wait never ended and the scroll came later, during a pinch.
     */
    @Nested
    inner class AxisLongerThanTest {

        private val start = 1_700_000_000_000L
        private val minute = 60_000L

        // The fork's window is 180 minutes, not upstream's 360 (DEFAULT_GRAPH_ZOOM_MINUTES in GraphUtils)
        @Test
        fun `an axis longer than the window can scroll`() {
            assertThat(axisLongerThan(start to start + 181 * minute, DEFAULT_GRAPH_ZOOM_MINUTES)).isTrue()
        }

        @Test
        fun `an axis that fits in the window, as with a short history, cannot`() {
            assertThat(axisLongerThan(start to start + 180 * minute, DEFAULT_GRAPH_ZOOM_MINUTES)).isFalse()
            assertThat(axisLongerThan(start to start + 75 * minute, DEFAULT_GRAPH_ZOOM_MINUTES)).isFalse()
        }
    }

    @Nested
    inner class CareNotesTest {

        private val minute = 60_000L

        @Test
        fun onlyTheFirstDelayedBolusNoteOfAStackIsShown() {
            // Each attempt has its own text. Before 2026-10-20 every one got a line on the notes row.
            val notes = listOf(
                0L to "Delayed bolus attempt check",
                10 * minute to "Db10 delayed bolus: 0.4U delivered",
                20 * minute to "Db20 delayed bolus: covered, nothing delivered",
            )
            val shown = visibleCareNotes(notes).map { it.second }
            assertThat(shown.count { it.startsWith("Db") }).isEqualTo(1)
            assertThat(shown.single { it.startsWith("Db") }).startsWith("Db10")
        }

        @Test
        fun aDelayedBolusNoteInTheNextStackIsShownAgain() {
            val notes = listOf(
                0L to "Db10 delayed bolus: 0.4U delivered",
                30 * minute to "Db40 delayed bolus: 0.2U delivered",
            )
            assertThat(visibleCareNotes(notes)).hasSize(2)
        }

        @Test
        fun otherNotesStillCompareByTheirFullText() {
            assertThat(careNoteRepeatKey("TierSetA")).isEqualTo("TierSetA")
            assertThat(careNoteRepeatKey("Db30 delayed bolus: covered")).isEqualTo("Db")
        }
    }

    @Nested
    inner class NiceScaleTest {

        @ParameterizedTest(name = "max just above {0} rounds to a clean ({1}, {2})")
        @CsvSource(
            "195.0, 200.0, 50.0",
            "210.0, 250.0, 50.0", // the 2.5-tier fix: without it this jumps straight to 300/100
            "250.0, 250.0, 50.0",
            "260.0, 300.0, 100.0",
            "310.0, 400.0, 100.0",
        )
        fun bGMaxRoundsToTheExpectedCleanCeilingAndStep(input: Double, expectedMax: Double, expectedStep: Double) {
            val scale = niceScale(0.0, input)
            assertThat(scale.min).isEqualTo(0.0)
            assertThat(scale.max).isEqualTo(expectedMax)
            assertThat(scale.step).isEqualTo(expectedStep)
        }

        @Test
        fun neverClipsTheRealDataRange() {
            val scale = niceScale(12.39, 57.39)
            assertThat(scale.min).isEqualTo(10.0)
            assertThat(scale.max).isEqualTo(60.0)
            assertThat(scale.step).isEqualTo(10.0)
        }

        @Test
        fun degenerateRangeMinEqualsMaxStillProducesAUsableNonEmptyScale() {
            val scale = niceScale(5.0, 5.0)
            assertThat(scale.max).isGreaterThan(scale.min)
            assertThat(scale.step).isGreaterThan(0.0)
        }
    }

    @Nested
    inner class NiceUpTest {

        @Test
        fun nonPositiveValuesReturnZero() {
            assertThat(niceUp(0.0)).isEqualTo(0.0)
            assertThat(niceUp(-5.0)).isEqualTo(0.0)
        }

        @Test
        fun roundsUpNeverDownAndNeverBelowTheInput() {
            assertThat(niceUp(82.0)).isEqualTo(100.0)
            assertThat(niceUp(82.0)).isAtLeast(82.0)
        }
    }

    @Nested
    inner class NiceNegativeSliverTest {

        @Test
        fun nonNegativeValuesReturnZero() {
            assertThat(niceNegativeSliver(0.0)).isEqualTo(0.0)
            assertThat(niceNegativeSliver(5.0)).isEqualTo(0.0)
        }

        @Test
        fun roundsFurtherNegativeNeverTowardZero() {
            assertThat(niceNegativeSliver(-0.3)).isEqualTo(-0.5)
            assertThat(niceNegativeSliver(-0.07)).isEqualTo(-0.1)
        }

        @Test
        fun aValueAlreadyNiceIsLeftUnchanged() {
            // 0.05 is itself on the 1/2/2.5/5/10 ladder, so it must not get bumped to 0.1
            assertThat(niceNegativeSliver(-0.05)).isEqualTo(-0.05)
        }
    }

    @Nested
    inner class NiceScaleAroundPivotTest {

        @Test
        fun pivotAlwaysSitsExactlyAtTheMidpointRegardlessOfInputAsymmetry() {
            val scale = niceScaleAroundPivot(min = 60.0, max = 108.0, pivot = 100.0)
            assertThat(scale.min).isEqualTo(40.0)
            assertThat(scale.max).isEqualTo(160.0)
            assertThat((scale.min + scale.max) / 2.0).isEqualTo(100.0)
        }

        @Test
        fun neverClipsTheRealDataRange2() {
            val scale = niceScaleAroundPivot(min = 60.0, max = 108.0, pivot = 100.0)
            assertThat(scale.min).isAtMost(60.0)
            assertThat(scale.max).isAtLeast(108.0)
        }

        @Test
        fun dEVSLOPEStylePivotAtZeroCentersCorrectly() {
            val scale = niceScaleAroundPivot(min = -3.0, max = 1.0, pivot = 0.0)
            assertThat(scale.min).isEqualTo(-6.0)
            assertThat(scale.max).isEqualTo(6.0)
        }

        @Test
        fun sENSSittingFlatOnItsPivotSnapsToAFixed95100105ScaleNotATightNearZeroOne() {
            // Regression for the reported bug: a constant SENS at 100% used to produce something
            // like 99/99.5/100/100.5/101 instead of a clean 95%/100%/105%.
            val scale = niceScaleAroundPivot(min = 100.0, max = 100.0, pivot = 100.0, minDeviation = 5.0)
            assertThat(scale.min).isEqualTo(95.0)
            assertThat(scale.max).isEqualTo(105.0)
            assertThat(scale.step).isEqualTo(5.0)
        }

        @Test
        fun deviationAboveTheMinDeviationFloorIgnoresTheFloorAndNiceIfiesNormally() {
            val scale = niceScaleAroundPivot(min = 40.0, max = 160.0, pivot = 100.0, minDeviation = 5.0)
            assertThat(scale.min).isEqualTo(0.0)
            assertThat(scale.max).isEqualTo(200.0)
        }

        @Test
        fun requesting3TicksAlwaysProducesExactly3PivotGuaranteedToBeOneOfThem() {
            // The SENS_PIVOT_TICK_COUNT fix: side-steps Vico's step-thinning entirely by never
            // requesting more ticks than always fit.
            val scale = niceScaleAroundPivot(min = 40.0, max = 160.0, pivot = 100.0, maxTickCount = 3)
            val tickCount = Math.round((scale.max - scale.min) / scale.step) + 1
            assertThat(tickCount).isEqualTo(3L)
            assertThat(scale.min + (scale.max - scale.min) / 2.0).isEqualTo(100.0)
        }
    }

    @Nested
    inner class ZeroFloorNiceRangeTest {

        @Test
        fun allPositiveDataFloorsAtExactlyZero() {
            val scale = zeroFloorNiceRange(dataMin = 5.0, dataMax = 82.0)
            assertThat(scale.min).isEqualTo(0.0)
            assertThat(scale.max).isEqualTo(100.0)
        }

        @Test
        fun tinyNegativeExcursionRelativeToALargePositiveSideGetsItsOwnIndependentSliver() {
            // ratio (8.0 / 0.05 = 160) is far above the default disparityRatio of 10 — the negative
            // sliver must stay tight (its own nice magnitude), not stretched to match the positive step.
            val scale = zeroFloorNiceRange(dataMin = -0.05, dataMax = 8.0)
            assertThat(scale.min).isEqualTo(-0.05)
            assertThat(scale.max).isEqualTo(10.0)
        }

        @Test
        fun comparableMagnitudeNegativeAndPositiveShareOneUnifiedNiceScale() {
            val scale = zeroFloorNiceRange(dataMin = -4.0, dataMax = 6.0)
            assertThat(scale.min).isEqualTo(-4.0)
            assertThat(scale.max).isEqualTo(6.0)
            assertThat(scale.step).isEqualTo(2.0)
        }

        @Test
        fun rightAtTheDisparityRatioBoundaryTakesTheIndependentSliverBranch() {
            // ratio == disparityRatio exactly (10.0 / 1.0 = 10.0) must take the ">=" sliver branch,
            // not silently fall through to the unified one.
            val scale = zeroFloorNiceRange(dataMin = -1.0, dataMax = 10.0)
            assertThat(scale.min).isEqualTo(-1.0)
            assertThat(scale.max).isEqualTo(10.0)
            assertThat(scale.step).isEqualTo(2.0)
        }

        @Test
        fun neverClipsRealDataEvenWhenTheNegativeSideIsLargerThanThePositiveSide() {
            val scale = zeroFloorNiceRange(dataMin = -12.0, dataMax = 3.0)
            assertThat(scale.min).isAtMost(-12.0)
            assertThat(scale.max).isAtLeast(3.0)
        }
    }

    /**
     * The insulin activity overlay is never the primary series of a graph, so it has no axis of its
     * own and is mapped into the host axis' units instead. These pin that mapping: zero always
     * lands exactly on the anchor the host asked for, and the curve always stays inside the room
     * the host has — the host scale is never widened to make it fit.
     */
    @Nested
    inner class ActivityOverlayScaleTest {

        @Test
        fun `all-positive activity fills the configured fraction of the room above zero`() {
            // zeroFloorNiceRange(0, 8) -> 0..8, so the peak lands at exactly 0.8 * 100.
            val scale = activityOverlayScale(
                activityMin = 0.0, activityMax = 8.0,
                zeroLevel = 0.0, roomAbove = 100.0, roomBelow = 0.0
            )
            assertThat(scale.map(0.0)).isWithin(TOLERANCE).of(0.0)
            assertThat(scale.map(8.0)).isWithin(TOLERANCE).of(80.0)
        }

        @Test
        fun `zero is drawn at the anchor, not at the host axis floor`() {
            // BG graph case: anchor is the low mark (72), BG axis 50..200.
            val scale = activityOverlayScale(
                activityMin = 0.0, activityMax = 8.0,
                zeroLevel = 72.0, roomAbove = 128.0, roomBelow = 22.0
            )
            assertThat(scale.map(0.0)).isWithin(TOLERANCE).of(72.0)
            assertThat(scale.map(8.0)).isWithin(TOLERANCE).of(72.0 + 0.8 * 128.0)
        }

        @Test
        fun `a negative excursion that would not fit shrinks the whole curve instead of clipping`() {
            // zeroFloorNiceRange(-4, 6) -> -4..6. The positive side alone would allow 100*0.8/6,
            // but the negative side only allows 10/4 = 2.5, and the smaller limit must win.
            val scale = activityOverlayScale(
                activityMin = -4.0, activityMax = 6.0,
                zeroLevel = 0.0, roomAbove = 100.0, roomBelow = 10.0
            )
            assertThat(scale.scale).isWithin(TOLERANCE).of(2.5)
            assertThat(scale.map(-4.0)).isWithin(TOLERANCE).of(-10.0)
            assertThat(scale.map(6.0)).isWithin(TOLERANCE).of(15.0)
        }

        @Test
        fun `with no room below, the positive side keeps its full scale`() {
            // Reachable on the BG graph whenever the low mark is an exact multiple of the BG axis
            // step and the window holds no BG below it (80/90/100 mg/dL, 4 or 5 mmol/L). The
            // negative tail is clipped there; the positive side must NOT be shrunk to compensate.
            val scale = activityOverlayScale(
                activityMin = -4.0, activityMax = 6.0,
                zeroLevel = 0.0, roomAbove = 100.0, roomBelow = 0.0
            )
            assertThat(scale.scale).isWithin(TOLERANCE).of(100.0 * 0.8 / 6.0)
        }

        @Test
        fun `a window holding only negative activity is scaled by its negative side`() {
            // zeroFloorNiceRange(-0.5, 0) -> -0.5..0: there is no positive side to scale from, so
            // the curve must fall back to the room below instead of collapsing to nothing.
            val scale = activityOverlayScale(
                activityMin = -0.5, activityMax = 0.0,
                zeroLevel = 0.0, roomAbove = 100.0, roomBelow = 20.0
            )
            assertThat(scale.scale).isWithin(TOLERANCE).of(40.0)
            assertThat(scale.map(-0.5)).isWithin(TOLERANCE).of(-20.0)
        }

        @Test
        fun `activity that is zero across the whole window draws nothing`() {
            // Reachable whenever there is no insulin on board at all. zeroFloorNiceRange(0, 0) is
            // 0..1 (niceScale widens a zero-width range), so without an explicit guard this would
            // get a positive scale and draw a flat line on the anchor — on the BG graph, right on
            // the low mark, where it looks like a second target line.
            val scale = activityOverlayScale(
                activityMin = 0.0, activityMax = 0.0,
                zeroLevel = 72.0, roomAbove = 128.0, roomBelow = 22.0
            )
            assertThat(scale.scale).isEqualTo(0.0)
        }

        @Test
        fun `constant non-zero activity still draws, flat at the configured fraction`() {
            // The guard above must not swallow this one: a window where activity is real but does
            // not change is a flat line at a readable height, not an empty series.
            // zeroFloorNiceRange(8, 8) -> 0..8, so the flat curve lands at exactly 0.8 * 100.
            val scale = activityOverlayScale(
                activityMin = 8.0, activityMax = 8.0,
                zeroLevel = 0.0, roomAbove = 100.0, roomBelow = 0.0
            )
            assertThat(scale.scale).isGreaterThan(0.0)
            assertThat(scale.map(8.0)).isWithin(TOLERANCE).of(80.0)
        }

        @Test
        fun `no room on the only side that has data draws nothing`() {
            val scale = activityOverlayScale(
                activityMin = -0.5, activityMax = 0.0,
                zeroLevel = 0.0, roomAbove = 100.0, roomBelow = 0.0
            )
            assertThat(scale.scale).isEqualTo(0.0)
        }

        @Test
        fun `never leaves the room it was given, across a range of data shapes`() {
            val shapes = listOf(
                0.0 to 0.02, -0.001 to 0.02, -0.01 to 0.01, -0.02 to 0.002, 0.0 to 12.0, -5.0 to 5.0
            )
            val rooms = listOf(100.0 to 0.0, 128.0 to 22.0, 128.0 to 5.0, 10.0 to 10.0, 2.5 to 0.0)
            for ((dataMin, dataMax) in shapes) {
                for ((above, below) in rooms) {
                    val scale = activityOverlayScale(dataMin, dataMax, zeroLevel = 72.0, roomAbove = above, roomBelow = below)
                    val label = "data=[$dataMin..$dataMax] room=[-$below..+$above]"
                    assertThat(scale.scale).isAtLeast(0.0)
                    assertWithMessage(label).that(scale.map(dataMax)).isAtMost(72.0 + above + TOLERANCE)
                    // The negative side is only guaranteed in frame when there is room for it —
                    // with roomBelow == 0 the tail is knowingly clipped (see the test above).
                    if (below > 0.0 && dataMin < 0.0) {
                        assertWithMessage(label).that(scale.map(dataMin)).isAtLeast(72.0 - below - TOLERANCE)
                    }
                }
            }
        }
    }

    private companion object {

        /** These results come out of log10/pow, so compare with a tolerance rather than exactly. */
        const val TOLERANCE = 1e-9
    }
}
