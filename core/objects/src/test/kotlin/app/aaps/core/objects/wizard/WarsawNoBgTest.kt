package app.aaps.core.objects.wizard

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * A missing BGL or a dead sensor says nothing about whether an FPU part should be given, so it must not cancel the part
 * (2026-12-24, per explicit request). The whole series slides out together instead: every part keeps its own units and
 * the 30 minute spacing survives the gap. What a part is handed for other reasons is capped at its own size again.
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
     * An 8 part series with the sensor down when part 5 is due at 150, back 60 minutes later. Every part moves by the
     * same hour, so part 5 goes at 210, part 6 at 240, part 7 at 270 and part 8 at 300, with its last check at 330.
     */
    @Test
    fun theWholeSeriesMovesByTheLengthOfTheGap() {
        val slide = 60 * minute
        val slidDue = (1..8).map { it * 30 * minute + slide }
        assertThat(slidDue.drop(4).map { it / minute }).containsExactly(210L, 240L, 270L, 300L).inOrder()
        for (i in 1 until slidDue.size) assertThat(slidDue[i] - slidDue[i - 1]).isEqualTo(30 * minute)
        // Each part's window moves with it: part 5 still stops 10 minutes before part 6, and part 8 keeps its own 30.
        assertThat(warsawDoseDeadlineMs(slidDue[4], slidDue[5])).isEqualTo(230 * minute)
        assertThat(warsawDoseDeadlineMs(slidDue[7], null)).isEqualTo(330 * minute)
    }

    @Test
    fun theWindowsAreUnchangedWhenNothingHasSlid() {
        val firstDueAt = 150 * minute
        assertThat(warsawDoseDeadlineMs(firstDueAt, 180 * minute)).isEqualTo(170 * minute)
        assertThat(warsawDoseDeadlineMs(firstDueAt, null)).isEqualTo(180 * minute)
    }

    /**
     * A part takes at most its own size again from what an earlier part could not give. The rest goes to the part after
     * it, so a backlog spreads down the series instead of arriving in one dose.
     */
    @Test
    fun aPartTakesAtMostItsOwnSizeAgain() {
        assertThat(warsawCarryAllowed(0.3, 0.9)).isEqualTo(0.3)
        assertThat(warsawCarryAllowed(0.3, 0.2)).isEqualTo(0.2)
        assertThat(warsawCarryAllowed(0.3, 0.3)).isEqualTo(0.3)
        assertThat(warsawCarryAllowed(0.3, 0.0)).isEqualTo(0.0)
        for (carried in listOf(0.0, 0.05, 0.3, 1.0, 5.0)) {
            assertThat(0.3 + warsawCarryAllowed(0.3, carried)).isAtMost(2 * 0.3 + 0.000001)
        }
    }

    /** Three parts' worth offered to a 0.2 U part is paid out 0.2 at a time, not all at once. */
    @Test
    fun aBacklogSpreadsOverTheFollowingParts() {
        var pot = 0.6
        val taken = mutableListOf<Double>()
        repeat(4) {
            val carried = warsawCarryAllowed(0.2, pot)
            taken.add(Math.round(carried * 100) / 100.0)
            pot -= carried
        }
        assertThat(taken).containsExactly(0.2, 0.2, 0.2, 0.0).inOrder()
    }
}
