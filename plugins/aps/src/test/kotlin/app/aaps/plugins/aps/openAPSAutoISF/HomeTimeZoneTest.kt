package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.Calendar

class HomeTimeZoneTest {

    private val adelaide = 37_800_000L  // +10:30
    private val london = 0L

    @Test
    fun `the home offset is the most common one`() {
        assertThat(mostCommonUtcOffset(listOf(adelaide, adelaide, london))).isEqualTo(adelaide)
        assertThat(mostCommonUtcOffset(listOf(london, adelaide, adelaide))).isEqualTo(adelaide)
        assertThat(mostCommonUtcOffset(emptyList())).isNull()
    }

    @Test
    fun `a tie goes to the one seen first`() {
        assertThat(mostCommonUtcOffset(listOf(london, adelaide))).isEqualTo(london)
    }

    @Test
    fun `away from home is not home`() {
        assertThat(inHomeZone(adelaide, adelaide)).isTrue()
        assertThat(inHomeZone(london, adelaide)).isFalse()
    }

    @Test
    fun `an unknown home offset counts as home`() {
        // Too few records yet: a missing answer must not switch the rescue off
        assertThat(inHomeZone(london, null)).isTrue()
    }

    @Test
    fun `monday to thursday only`() {
        // Both Calendar classes number the days the same way, Sunday 1 to Saturday 7
        assertThat(android.icu.util.Calendar.MONDAY).isEqualTo(Calendar.MONDAY)
        assertThat(isMondayToThursday(Calendar.MONDAY)).isTrue()
        assertThat(isMondayToThursday(Calendar.THURSDAY)).isTrue()
        assertThat(isMondayToThursday(Calendar.FRIDAY)).isFalse()
        assertThat(isMondayToThursday(Calendar.SATURDAY)).isFalse()
        assertThat(isMondayToThursday(Calendar.SUNDAY)).isFalse()
    }
}
