package app.aaps.core.objects.wizard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A missing BG or a dead sensor says nothing about whether an FPU part should be given, so it must not cancel the part
 * (2026-12-24, per explicit request). An earlier part keeps its units for the next one, and the last part waits up to
 * [WARSAW_NO_BG_MAX_WAIT_MINUTES] instead of its ordinary 30 minutes.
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

    /**
     * An earlier part still stops 10 minutes before the next one is due, because its units go to that part rather than
     * being lost. The minutes already spent waiting do not stretch its window.
     */
    @Test
    fun anEarlierPartKeepsItsOwnWindow() {
        val firstDueAt = 60 * minute
        val nextDueAt = 90 * minute
        assertEquals(warsawRetryDeadlineMs(firstDueAt, nextDueAt), warsawNoBgDeadlineMs(firstDueAt, nextDueAt))
        assertEquals(nextDueAt - 10 * minute, warsawNoBgDeadlineMs(firstDueAt, nextDueAt))
        assertEquals(nextDueAt - 10 * minute, warsawNoBgDeadlineMs(firstDueAt, nextDueAt, noBgMinutesWaited = 90))
    }

    /**
     * The last part has nowhere to carry its units to, so its own 30 minute window grows by the minutes it has already
     * waited, capped at 120 of them. This is the 3426 app's arithmetic (2026-12-24, per explicit request), so the two
     * builds wait the same length.
     */
    @Test
    fun theLastPartGrowsItsWindowWhileItWaitsAndStopsAtTwoHours() {
        val firstDueAt = 60 * minute
        assertEquals(120, WARSAW_NO_BG_MAX_WAIT_MINUTES)
        assertEquals(firstDueAt + 30 * minute, warsawNoBgDeadlineMs(firstDueAt, nextDueAt = null))
        assertEquals(firstDueAt + 40 * minute, warsawNoBgDeadlineMs(firstDueAt, nextDueAt = null, noBgMinutesWaited = 10))
        assertEquals(firstDueAt + 150 * minute, warsawNoBgDeadlineMs(firstDueAt, nextDueAt = null, noBgMinutesWaited = 120))
        // Past the cap the window stops growing.
        assertEquals(firstDueAt + 150 * minute, warsawNoBgDeadlineMs(firstDueAt, nextDueAt = null, noBgMinutesWaited = 300))
        // The ordinary window, with no sensor gap, is the plain 30 minutes.
        assertEquals(firstDueAt + 30 * minute, warsawRetryDeadlineMs(firstDueAt, nextDueAt = null))
    }

    /** Each wait adds 10 minutes to both the clock and the window, so the re-checks run on to about 150 minutes. */
    @Test
    fun theLastPartKeepsRetryingThroughTheCap() {
        val firstDueAt = 60 * minute
        for (waited in 0..120 step 10) {
            assertTrue(warsawCanRetryNoBg(firstDueAt + waited * minute, firstDueAt, null, waited + 10))
        }
        // Once the window has stopped growing, the clock catches up with it and the retries end.
        assertFalse(warsawCanRetryNoBg(firstDueAt + 141 * minute, firstDueAt, null, 130))
        // The ordinary window would already have given up at +20.
        assertFalse(warsawCanRetry(firstDueAt + 21 * minute, firstDueAt, nextDueAt = null))
    }

    @Test
    fun anEarlierPartStopsRetryingWhenTheNextPartIsNearlyDue() {
        val firstDueAt = 60 * minute
        val nextDueAt = 90 * minute
        assertTrue(warsawCanRetryNoBg(firstDueAt + 10 * minute, firstDueAt, nextDueAt, noBgMinutesWaited = 10))
        assertFalse(warsawCanRetryNoBg(firstDueAt + 11 * minute, firstDueAt, nextDueAt, noBgMinutesWaited = 10))
    }

    /** The refusal reason the dose check returns for a missing sensor, which is what keeps the part in the queue. */
    @Test
    fun theRefusalReasonNamesTheSensor() {
        assertEquals("no BG or sensor", WARSAW_NO_BG)
    }

    /**
     * The delayed bolus waits the same two hours, and those waits do not spend one of its 16 ordinary checks, so a sensor
     * gap cannot run the held units out of attempts. At 5 minutes a check that is 24 waits.
     */
    @Test
    fun theDelayedBolusWaitsTheSameTwoHours() {
        assertEquals(120, DelayedBolus.NO_BG_MAX_WAIT_MINUTES)
        assertEquals(24, DelayedBolus.NO_BG_MAX_WAIT_MINUTES / DelayedBolus.POLL_MINUTES)
        // The ordinary run of checks is 80 minutes, so the sensor wait outlasts it.
        assertEquals(80, DelayedBolus.MAX_ATTEMPTS * DelayedBolus.POLL_MINUTES)
        assertTrue(DelayedBolus.NO_BG_MAX_WAIT_MINUTES > DelayedBolus.MAX_ATTEMPTS * DelayedBolus.POLL_MINUTES)
    }
}
