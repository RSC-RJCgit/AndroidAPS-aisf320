package app.aaps.ui.compose.overview.graphs

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The "use scroll or zoom on BG chart" objective must be completed only by a real gesture. These tests check
 * that a tap does not count, that a scroll and a pinch do, and that a child which consumes the drag (as the
 * Vico chart does) does not hide the gesture.
 *
 * The last tests here guard the page scroll flag. The graphs block themselves from sharing a move while a page
 * scroll runs, and before 2026-12-19 nothing told them it had ended: the flag stayed set until the next sideways
 * drag, and in between a graph the user dragged was pushed straight back.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ScrollOrZoomGestureTest {

    @get:Rule
    val compose = createComposeRule()

    private var calls = 0
    private var verticalCalls = 0
    private var endCalls = 0

    /** The flag the graphs keep, wired exactly as GraphsSection wires it. */
    private var pageScrolling = false

    private fun setContent() {
        compose.setContent {
            Box(
                modifier = Modifier
                    .size(300.dp)
                    .testTag("chart")
                    .onScrollOrZoomGesture(
                        onVerticalScroll = {
                            verticalCalls++
                            pageScrolling = true
                        },
                        onGestureEnd = {
                            endCalls++
                            pageScrolling = false
                        }
                    ) {
                        calls++
                        pageScrolling = false
                    }
            ) {
                // Consumes the drag, like the chart's own scroll handling.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .draggable(rememberDraggableState { }, Orientation.Horizontal)
                )
            }
        }
    }

    @Test
    fun tap_isNotReported() {
        setContent()
        compose.onNodeWithTag("chart").performTouchInput { click() }
        compose.waitForIdle()
        assertThat(calls).isEqualTo(0)
    }

    // The fork reports on every move of the finger, not only at the start and the end, so the graph
    // follows the finger. The exact count is the number of touch events, which is not worth asserting.
    @Test
    fun scroll_isReportedWhileTheFingerMoves() {
        setContent()
        compose.onNodeWithTag("chart").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertThat(calls).isAtLeast(2)
    }

    @Test
    fun pinch_isReported() {
        setContent()
        compose.onNodeWithTag("chart").performTouchInput {
            pinch(
                start0 = center - Offset(20f, 0f), end0 = center - Offset(200f, 0f),
                start1 = center + Offset(20f, 0f), end1 = center + Offset(200f, 0f)
            )
        }
        compose.waitForIdle()
        assertThat(calls).isAtLeast(2)
    }

    @Test
    fun verticalScroll_isNotReportedAsAGesture() {
        setContent()
        compose.onNodeWithTag("chart").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertThat(verticalCalls).isAtLeast(1)
        assertThat(calls).isEqualTo(0)
    }

    /** The regression test for the stuck flag: a page scroll must let go once the finger leaves. */
    @Test
    fun verticalScroll_clearsThePageScrollFlagOnLift() {
        setContent()
        compose.onNodeWithTag("chart").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertThat(endCalls).isAtLeast(1)
        assertThat(pageScrolling).isFalse()
    }

    @Test
    fun horizontalScroll_leavesThePageScrollFlagClear() {
        setContent()
        compose.onNodeWithTag("chart").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertThat(endCalls).isAtLeast(1)
        assertThat(pageScrolling).isFalse()
    }

    /** A page scroll and then a sideways drag: the drag must be reported, not swallowed by the flag. */
    @Test
    fun scrollAfterAPageScroll_isStillReported() {
        setContent()
        compose.onNodeWithTag("chart").performTouchInput { swipeUp() }
        compose.waitForIdle()
        calls = 0
        compose.onNodeWithTag("chart").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertThat(calls).isAtLeast(2)
        assertThat(pageScrolling).isFalse()
    }
}
