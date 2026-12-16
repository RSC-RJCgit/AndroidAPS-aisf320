package app.aaps.core.objects.wizard

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class WizardBgBandTest {

    private fun mgdl(mmol: Double) = mmol * 18.0182

    private fun band(bg: Double, sDelta: Double = 0.0, iob: Double = 0.0) = WizardBgBand.percent(mgdl(bg), mgdl(sDelta), iob)

    @Test
    fun lowBg() {
        assertThat(band(4.9)).isEqualTo(50)
        assertThat(band(5.0)).isEqualTo(75)
        assertThat(band(5.4, sDelta = -0.1)).isEqualTo(75)
        assertThat(band(5.4, sDelta = -0.2)).isEqualTo(50)
    }

    @Test
    fun middleBg() {
        assertThat(band(5.5)).isEqualTo(90)
        assertThat(band(7.4, sDelta = 0.3)).isEqualTo(90)
        // 7.45 shows as 7.5
        assertThat(WizardBgBand.percent(7.46 * 18.0182, 0.0, 0.0)).isEqualTo(100)
    }

    @Test
    fun highBg() {
        assertThat(band(7.5)).isEqualTo(100)
        assertThat(band(9.4, sDelta = -0.1)).isEqualTo(100)
        assertThat(band(9.4, sDelta = -0.2)).isEqualTo(90)
        assertThat(band(9.5, sDelta = 0.0, iob = 1.9)).isEqualTo(110)
        assertThat(band(9.5, sDelta = 0.0, iob = 2.0)).isEqualTo(100)
        assertThat(band(12.0, sDelta = -0.05)).isEqualTo(100)
        assertThat(band(12.0, sDelta = -0.2)).isEqualTo(90)
    }

    @Test
    fun noBg() {
        assertThat(WizardBgBand.percent(null, 0.0, 0.0)).isNull()
        assertThat(WizardBgBand.percent(999.0, 0.0, 0.0)).isNull()
    }

    @Test
    fun startPercent() {
        assertThat(WizardBgBand.startPercent(100, 110, onlyLower = false)).isEqualTo(110)
        assertThat(WizardBgBand.startPercent(80, 90, onlyLower = false)).isEqualTo(90)
        assertThat(WizardBgBand.startPercent(90, 110, onlyLower = true)).isEqualTo(90)
        assertThat(WizardBgBand.startPercent(90, 50, onlyLower = true)).isEqualTo(50)
        assertThat(WizardBgBand.startPercent(100, null, onlyLower = false)).isEqualTo(100)
    }
}
