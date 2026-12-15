package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MjOffAfterMoreMjTest {

    private val hour = 3_600_000L
    private val start = 1_000_000_000_000L
    private fun mgdl(mmol: Double) = mmol * 18.0182

    @Test
    fun endsBetweenSixAndTwelveHours() {
        assertThat(mjOffAfterMoreMjDue(start + 6 * hour, start, mgdl(4.3), mgdl(7.0))).isFalse()
        assertThat(mjOffAfterMoreMjDue(start + 6 * hour + 60_000L, start, mgdl(4.3), mgdl(7.0))).isTrue()
        assertThat(mjOffAfterMoreMjDue(start + 12 * hour, start, mgdl(4.3), mgdl(7.0))).isTrue()
        assertThat(mjOffAfterMoreMjDue(start + 12 * hour + 60_000L, start, mgdl(4.3), mgdl(7.0))).isFalse()
        // Not MJ3 from MoreMJ
        assertThat(mjOffAfterMoreMjDue(start + 7 * hour, 0L, mgdl(4.3), mgdl(7.0))).isFalse()
    }

    @Test
    fun needsNoLowAndBgOverSixPointFive() {
        val now = start + 7 * hour
        assertThat(mjOffAfterMoreMjDue(now, start, mgdl(4.0), mgdl(6.6))).isTrue()
        assertThat(mjOffAfterMoreMjDue(now, start, mgdl(3.9), mgdl(7.0))).isFalse()
        assertThat(mjOffAfterMoreMjDue(now, start, null, mgdl(7.0))).isFalse()
        assertThat(mjOffAfterMoreMjDue(now, start, mgdl(4.3), mgdl(6.5))).isFalse()
    }

    @Test
    fun nightIsTenPmToSixAm() {
        assertThat(isMjNight(22 * 60)).isTrue()
        assertThat(isMjNight(30)).isTrue()
        assertThat(isMjNight(5 * 60 + 59)).isTrue()
        assertThat(isMjNight(6 * 60)).isFalse()
        assertThat(isMjNight(12 * 60)).isFalse()
        assertThat(isMjNight(21 * 60 + 59)).isFalse()
    }

    @Test
    fun mj3StartFromTheMoreMjNote() {
        // 15 Dec: MoreMJ at 06:00 on the old build, then only other notes
        val moreMj = start
        assertThat(moreMjMj3AtFromNotes(listOf(moreMj to "MoreMJ", moreMj + hour to "MJrec", moreMj + 2 * hour to "BsUp"))).isEqualTo(moreMj)
        // A later MJ change: not MoreMJ's MJ3
        assertThat(moreMjMj3AtFromNotes(listOf(moreMj to "MoreMJ", moreMj + hour to "MJsNO", moreMj + 2 * hour to "MJs3"))).isNull()
        assertThat(moreMjMj3AtFromNotes(listOf(moreMj to "MoreMJ", moreMj + hour to "MJoff-1"))).isNull()
        assertThat(moreMjMj3AtFromNotes(listOf(moreMj to "MoreMJ2"))).isNull()
        assertThat(moreMjMj3AtFromNotes(listOf(moreMj to "BsUp"))).isNull()
    }

    @Test
    fun moreMjNeedsARealLow() {
        // 15 Dec: lowest BG 4.3 (the 23:52 alarm was a fall prediction): no MJ3 now
        assertThat(moreMjLowSeen(mgdl(4.3))).isFalse()
        assertThat(moreMjLowSeen(mgdl(3.5))).isFalse()
        assertThat(moreMjLowSeen(mgdl(3.4))).isTrue()
        assertThat(moreMjLowSeen(null)).isFalse()
    }
}
