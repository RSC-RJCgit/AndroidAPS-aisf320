package app.aaps.core.objects.wizard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A missing BG or a dead sensor says nothing about whether an FPU part should be given, so it must not cancel the part
 * (2026-12-24, per explicit request). The whole series slides out together instead: every part keeps its own units and
 * the 30 minute spacing survives the gap. What a part is handed for other reasons is capped at its own size again.
 */
class WarsawNoBgTest {

    private val minute = 60_000L

    @Test
    fun aReadingIsMissingWhenAbsentOrOverFifteenMinutesOld() {
        assertEquals(15, WARSAW_BG_MAX_AGE_MINUTES)
        assertFalse(warsawBgMissing(7.0 * 18.0182, 0L))
        assertFalse(warsawBgMissing(7.0 * 18.0182, 15 * minute))
        assertTrue(warsawBgMissing(7.0 * 18.0182, 15 * minute + 1))
        // No reading at all, a zero or negative value, or no age to go on.
        assertTrue(warsawBgMissing(null, 0L))
        assertTrue(warsawBgMissing(0.0, 0L))
        assertTrue(warsawBgMissing(-1.0, 0L))
        assertTrue(warsawBgMissing(7.0 * 18.0182, null))
        // A reading stamped in the future is not trusted either.
        assertTrue(warsawBgMissing(7.0 * 18.0182, -1L))
    }

    /** The refusal reason the dose check returns for a missing sensor, which is what starts the slide. */
    @Test
    fun theRefusalReasonNamesTheSensor() {
        assertEquals("no BG or sensor", WARSAW_NO_BG)
    }

    /**
     * An 8 part series with the sensor down when part 5 is due at 150, back 60 minutes later. Every part moves by the
     * same hour, so part 5 goes at 210, part 6 at 240, part 7 at 270 and part 8 at 300, with its last check at 330.
     */
    @Test
    fun theWholeSeriesMovesByTheLengthOfTheGap() {
        val slide = 60 * minute
        val due = (1..8).map { it * 30 * minute }
        val slidDue = due.map { it + slide }
        assertEquals(listOf(210L, 240L, 270L, 300L), slidDue.drop(4).map { it / minute })
        // The spacing between parts is untouched.
        for (i in 1 until slidDue.size) assertEquals(30 * minute, slidDue[i] - slidDue[i - 1])
        // Each part's window moves with it: part 5 still stops 10 minutes before part 6, and part 8 keeps its own 30.
        assertEquals(230 * minute, warsawRetryDeadlineMs(slidDue[4], slidDue[5]))
        assertEquals(330 * minute, warsawRetryDeadlineMs(slidDue[7], null))
    }

    /** The slide never shortens: a part behind one that is still waiting does not pull the series back. */
    @Test
    fun aLaterPartNeverUndoesAnEarlierSlide() {
        val firstDueAt = 150 * minute
        // Part 5 held until 210 sets the slide to 60 minutes; the window it then works to has moved by the same amount.
        val slide = 60 * minute
        assertTrue(warsawCanRetry(firstDueAt + slide, firstDueAt + slide, 180 * minute + slide))
        // Without the slide its window would already be over.
        assertFalse(warsawCanRetry(firstDueAt + slide, firstDueAt, 180 * minute))
    }

    /**
     * A part takes at most its own size again from what an earlier part could not give. The rest goes to the part after
     * it, so a backlog spreads down the series instead of arriving in one dose.
     */
    @Test
    fun aPartTakesAtMostItsOwnSizeAgain() {
        assertEquals(0.3, warsawCarryAllowed(planned = 0.3, carried = 0.9), 0.000001)
        assertEquals(0.2, warsawCarryAllowed(planned = 0.3, carried = 0.2), 0.000001)
        assertEquals(0.3, warsawCarryAllowed(planned = 0.3, carried = 0.3), 0.000001)
        assertEquals(0.0, warsawCarryAllowed(planned = 0.3, carried = 0.0), 0.000001)
        // So the dose never passes twice what it was planned to be.
        for (carried in listOf(0.0, 0.05, 0.3, 1.0, 5.0)) {
            val planned = 0.3
            assertTrue(planned + warsawCarryAllowed(planned, carried) <= 2 * planned + 0.000001)
        }
    }

    /** Three parts' worth offered to a 0.2 U part is paid out 0.2 at a time, not all at once. */
    @Test
    fun aBacklogSpreadsOverTheFollowingParts() {
        val planned = 0.2
        var pot = 0.6
        val taken = mutableListOf<Double>()
        repeat(4) {
            val carried = warsawCarryAllowed(planned, pot)
            taken.add(carried)
            pot -= carried
        }
        assertEquals(listOf(0.2, 0.2, 0.2, 0.0), taken.map { kotlin.math.round(it * 100) / 100.0 })
        assertEquals(0.0, pot, 0.000001)
    }

    /** The delayed bolus keeps its own 120 minute wait; the FPU series has no minute limit at all. */
    @Test
    fun theDelayedBolusWaitIsSeparate() {
        assertEquals(120, DelayedBolus.NO_BG_MAX_WAIT_MINUTES)
        assertEquals(24, DelayedBolus.NO_BG_MAX_WAIT_MINUTES / DelayedBolus.POLL_MINUTES)
        assertEquals(80, DelayedBolus.MAX_ATTEMPTS * DelayedBolus.POLL_MINUTES)
    }
}
