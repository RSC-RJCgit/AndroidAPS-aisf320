package app.aaps.ui.compose.overview.graphs

import app.aaps.core.data.configuration.Constants
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BgRange
import app.aaps.core.interfaces.overview.graph.BgType
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MainGraphScaleTest {

    // The main glucose graph always shows 2.0 to 12.0 mmol/L (2026-10-16). Graph 5 does not use this.
    @Test
    fun mmolGraphIsTwoToTwelve() {
        val scale = mainGraphScale(mgdl = false)
        assertThat(scale.min).isEqualTo(2.0)
        assertThat(scale.max).isEqualTo(12.0)
    }

    @Test
    fun mgdlGraphIsTheSameRangeConverted() {
        val scale = mainGraphScale(mgdl = true)
        assertThat(scale.min).isWithin(1e-9).of(2.0 * Constants.MMOLL_TO_MGDL)
        assertThat(scale.max).isWithin(1e-9).of(12.0 * Constants.MMOLL_TO_MGDL)
    }

    // With basal on the BG graph the axis starts at 0, so the basal columns stand on 0 as on v3 (2026-11-09)
    @Test
    fun basalOnBgGraphStartsAtZero() {
        val mmol = mainGraphScale(mgdl = false, fromZero = true)
        assertThat(mmol.min).isEqualTo(0.0)
        assertThat(mmol.max).isEqualTo(12.0)
        val mgdl = mainGraphScale(mgdl = true, fromZero = true)
        assertThat(mgdl.min).isEqualTo(0.0)
        assertThat(mgdl.max).isWithin(1e-9).of(12.0 * Constants.MMOLL_TO_MGDL)
    }

    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    /** One reading every 5 minutes, the last one at [now] */
    private fun readings(vararg values: Double): List<BgDataPoint> =
        values.mapIndexed { index, value ->
            BgDataPoint(now - (values.size - 1 - index) * 5 * minute, value, BgRange.IN_RANGE, BgType.REGULAR)
        }

    // High BG scaling (2026-12-10): off while no reading has been above 12.0
    @Test
    fun noHighReadingKeepsTheNormalAxis() {
        assertThat(highBgGraphTop(readings(8.0, 10.0, 11.9, 12.0), now, mgdl = false)).isNull()
    }

    @Test
    fun aboveTwelveRaisesTheTopToTheNextGridLine() {
        assertThat(highBgGraphTop(readings(10.0, 11.5, 12.4), now, mgdl = false)).isEqualTo(14.0)
        assertThat(highBgGraphTop(readings(12.5, 15.1, 14.0), now, mgdl = false)).isEqualTo(16.0)
        // A peak on a grid line still gets a gap above it
        assertThat(highBgGraphTop(readings(13.0, 14.0), now, mgdl = false)).isEqualTo(16.0)
    }

    @Test
    fun staysOnWhileFallingBetweenTenAndTwelve() {
        assertThat(highBgGraphTop(readings(13.2, 12.0, 11.0, 10.0), now, mgdl = false)).isEqualTo(14.0)
    }

    @Test
    fun turnsOffBelowTen() {
        assertThat(highBgGraphTop(readings(13.2, 11.0, 9.9, 10.5), now, mgdl = false)).isNull()
    }

    @Test
    fun usesOnlyTheLastHourForTheTop() {
        // 17.0 was 80 minutes ago, still no reading under 10 since: the top follows the last hour (13.0)
        val old = BgDataPoint(now - 80 * minute, 17.0, BgRange.IN_RANGE, BgType.REGULAR)
        assertThat(highBgGraphTop(listOf(old) + readings(12.0, 13.0, 11.0), now, mgdl = false)).isEqualTo(14.0)
    }

    @Test
    fun topIsNeverBelowTwelve() {
        // On (no reading under 10 since 12.5), but the last hour only reached 10.5
        val old = BgDataPoint(now - 90 * minute, 12.5, BgRange.IN_RANGE, BgType.REGULAR)
        assertThat(highBgGraphTop(listOf(old) + readings(10.5, 10.2), now, mgdl = false)).isEqualTo(12.0)
    }

    @Test
    fun mgdlUsesTheSameLimitsConverted() {
        val f = Constants.MMOLL_TO_MGDL
        val top = highBgGraphTop(readings(10.0 * f, 12.4 * f), now, mgdl = true)
        assertThat(top).isWithin(1e-9).of(14.0 * f)
        assertThat(mainGraphScale(mgdl = true, highTop = top).max).isWithin(1e-9).of(14.0 * f)
    }

    @Test
    fun highTopRaisesTheMainGraphScale() {
        val scale = mainGraphScale(mgdl = false, highTop = 16.0)
        assertThat(scale.min).isEqualTo(2.0)
        assertThat(scale.max).isEqualTo(16.0)
        assertThat(scale.step).isEqualTo(2.0)
    }
}
