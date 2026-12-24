package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The over-10.5 mmol stretch and the tier C rule it feeds (SustainedHigh.kt). */
class SustainedHighTest {

    private val twoHours = 2 * 3_600_000L
    private val over = 200.0   // 11.1 mmol
    private val under = 180.0  // 10.0 mmol

    @Test
    fun `the stretch opens on the first reading over the bar`() {
        assertThat(nextSustainedHigh(now = 1_000L, bgMgdl = over, since = 0L)).isEqualTo(1_000L)
    }

    @Test
    fun `the stretch keeps its start while it lasts`() {
        assertThat(nextSustainedHigh(now = 9_000L, bgMgdl = over, since = 1_000L)).isEqualTo(1_000L)
    }

    @Test
    fun `one reading back under the bar ends the stretch`() {
        assertThat(nextSustainedHigh(now = 9_000L, bgMgdl = under, since = 1_000L)).isEqualTo(0L)
        // The bar itself does not count as over it
        assertThat(nextSustainedHigh(now = 9_000L, bgMgdl = SUSTAINED_HIGH_MGDL, since = 1_000L)).isEqualTo(0L)
    }

    @Test
    fun `two hours over the bar raises the tier`() {
        assertThat(sustainedHighTierCDue(now = twoHours + 1_000L, since = 1_000L, hp = 6.0)).isTrue()
        assertThat(sustainedHighTierCDue(now = twoHours + 1_000L, since = 1_000L, hp = 5.5)).isTrue()
    }

    @Test
    fun `under two hours is too soon`() {
        assertThat(sustainedHighTierCDue(now = twoHours - 1_000L, since = 1_000L, hp = 6.0)).isFalse()
    }

    @Test
    fun `no stretch never fires`() {
        assertThat(sustainedHighTierCDue(now = twoHours, since = 0L, hp = 6.0)).isFalse()
    }

    @Test
    fun `a predicted fall holds it back`() {
        // HP2 under 5.5 means the fall is already on its way, so raising the tier would pile on at the wrong moment
        assertThat(sustainedHighTierCDue(now = twoHours + 1_000L, since = 1_000L, hp = 5.4)).isFalse()
        // An unknown prediction holds it back too, the same caution StuckHighRescue takes
        assertThat(sustainedHighTierCDue(now = twoHours + 1_000L, since = 1_000L, hp = null)).isFalse()
    }

    @Test
    fun `the bar is ten point five mmol`() {
        assertThat((SUSTAINED_HIGH_MGDL / 18.0182 * 10).toInt() / 10.0).isEqualTo(10.5)
    }
}
