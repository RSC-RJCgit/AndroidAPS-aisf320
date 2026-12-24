package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.Calendar

class HomeTimeZoneTest {

    private val adelaide = 37_800_000L  // +10:30, summer time
    private val adelaideWinter = 34_200_000L  // +9:30
    private val perth = 28_800_000L  // +8:00, no summer time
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
        assertThat(inHomeZone(listOf(adelaide, adelaideWinter), adelaide)).isTrue()
        assertThat(inHomeZone(listOf(london), adelaide)).isFalse()
    }

    @Test
    fun `summer time is not a travel day`() {
        // 24 Dec Live: the stored home offset was the winter one, the phone reported the summer one, and StuckHighRescue
        // was blocked as "away" at home. Both offsets of the zone count, so either one is home.
        assertThat(inHomeZone(listOf(adelaide, adelaideWinter), adelaideWinter)).isTrue()
        assertThat(inHomeZone(listOf(adelaideWinter, adelaide), adelaide)).isTrue()
    }

    @Test
    fun `a trip to another zone is still away`() {
        // Perth keeps one offset all year, so a home offset from Adelaide is not among them
        assertThat(inHomeZone(listOf(perth, perth), adelaide)).isFalse()
        assertThat(inHomeZone(listOf(perth, perth), adelaideWinter)).isFalse()
    }

    @Test
    fun `an unknown home offset counts as home`() {
        // Too few records yet: a missing answer must not switch the rescue off
        assertThat(inHomeZone(listOf(london), null)).isTrue()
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
