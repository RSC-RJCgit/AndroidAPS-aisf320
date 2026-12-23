package app.aaps.core.objects.wizard

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * A missing BGL or a dead sensor says nothing about whether an FPU part should be given, so it must not cancel the part
 * (2026-12-24, per explicit request). An earlier part keeps its units for the next one, and the last part waits up to
 * [WARSAW_NO_BG_MAX_WAIT_MINUTES] on top of its own 30 minutes.
 */
class WarsawNoBgTest {

    private val minute = 60_000L

    @Test
    fun aReadingIsMissingWhenAbsentOrOverFifteenMinutesOld() {
        assertThat(WARSAW_BG_MAX_AGE_MINUTES).isEqualTo(15)
        assertThat(warsawSensorGap(7.0 * 18.0182, 0L)).isFalse()
        assertThat(warsawSensorGap(7.0 * 18.0182, 15 * minute)).isFalse()
        assertThat(warsawSensorGap(7.0 * 18.0182, 15 * minute + 1)).isTrue()
        // No reading at all, a zero or negative value, or no age to go on.
        assertThat(warsawSensorGap(null, 0L)).isTrue()
        assertThat(warsawSensorGap(0.0, 0L)).isTrue()
        assertThat(warsawSensorGap(-1.0, 0L)).isTrue()
        assertThat(warsawSensorGap(7.0 * 18.0182, null)).isTrue()
        // A reading stamped in the future is not trusted either.
        assertThat(warsawSensorGap(7.0 * 18.0182, -1L)).isTrue()
    }

    /**
     * An earlier part still stops 10 minutes before the next one is due, because its units go to that part rather than
     * being lost. Only the last part, which has nowhere to hand them on to, waits longer.
     */
    @Test
    fun anEarlierPartKeepsItsOwnWindow() {
        val firstDueAt = 60 * minute
        val nextDueAt = 90 * minute
        assertThat(warsawDoseDeadlineMs(firstDueAt, nextDueAt)).isEqualTo(nextDueAt - 10 * minute)
        // The minutes already spent waiting do not stretch an earlier part's window.
        assertThat(warsawDoseDeadlineMs(firstDueAt, nextDueAt, noBgMinutesWaited = 90)).isEqualTo(nextDueAt - 10 * minute)
    }

    @Test
    fun theLastPartGrowsItsWindowWhileItWaitsAndStopsAtTwoHours() {
        val firstDueAt = 60 * minute
        assertThat(warsawDoseDeadlineMs(firstDueAt, nextDueAt = null)).isEqualTo(firstDueAt + 30 * minute)
        assertThat(warsawDoseDeadlineMs(firstDueAt, nextDueAt = null, noBgMinutesWaited = 10)).isEqualTo(firstDueAt + 40 * minute)
        assertThat(WARSAW_NO_BG_MAX_WAIT_MINUTES).isEqualTo(120)
        assertThat(warsawDoseDeadlineMs(firstDueAt, nextDueAt = null, noBgMinutesWaited = 120)).isEqualTo(firstDueAt + 150 * minute)
        // Past the cap the window stops growing.
        assertThat(warsawDoseDeadlineMs(firstDueAt, nextDueAt = null, noBgMinutesWaited = 300)).isEqualTo(firstDueAt + 150 * minute)
    }

    /** The re-check is 10 minutes out, so each wait adds 10 and the last one that still fits starts at +120. */
    @Test
    fun theLastPartRetriesUntilTheCapIsReached() {
        val firstDueAt = 60 * minute
        for (waited in 0..120 step 10) {
            val retryAt = firstDueAt + (waited + 10) * minute
            assertThat(retryAt <= warsawDoseDeadlineMs(firstDueAt, null, waited + 10)).isTrue()
        }
        // One wait past the cap, and the re-check falls outside the window that no longer grows.
        val past = firstDueAt + 170 * minute
        assertThat(past > warsawDoseDeadlineMs(firstDueAt, null, 130)).isTrue()
    }
}
