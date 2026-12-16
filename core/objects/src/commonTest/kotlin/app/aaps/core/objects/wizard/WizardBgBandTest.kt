package app.aaps.core.objects.wizard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WizardBgBandTest {

    private fun mgdl(mmol: Double) = mmol * 18.0182

    private fun band(bg: Double, sDelta: Double = 0.0, iob: Double = 0.0) = WizardBgBand.percent(mgdl(bg), mgdl(sDelta), iob)

    @Test
    fun lowBg() {
        assertEquals(50, band(4.9))
        assertEquals(75, band(5.0))
        assertEquals(75, band(5.4, sDelta = -0.1))
        assertEquals(50, band(5.4, sDelta = -0.2))
    }

    @Test
    fun middleBg() {
        assertEquals(90, band(5.5))
        assertEquals(90, band(7.4, sDelta = 0.3))
        // 7.45 shows as 7.5
        assertEquals(100, WizardBgBand.percent(7.46 * 18.0182, 0.0, 0.0))
    }

    @Test
    fun highBg() {
        assertEquals(100, band(7.5))
        assertEquals(100, band(9.4, sDelta = -0.1))
        assertEquals(90, band(9.4, sDelta = -0.2))
        assertEquals(110, band(9.5, sDelta = 0.0, iob = 1.9))
        assertEquals(100, band(9.5, sDelta = 0.0, iob = 2.0))
        assertEquals(100, band(12.0, sDelta = -0.05))
        assertEquals(90, band(12.0, sDelta = -0.2))
    }

    @Test
    fun noBg() {
        assertNull(WizardBgBand.percent(null, 0.0, 0.0))
        assertNull(WizardBgBand.percent(999.0, 0.0, 0.0))
    }

    @Test
    fun startPercent() {
        assertEquals(110, WizardBgBand.startPercent(100, 110, onlyLower = false))
        assertEquals(90, WizardBgBand.startPercent(80, 90, onlyLower = false))
        assertEquals(90, WizardBgBand.startPercent(90, 110, onlyLower = true))
        assertEquals(50, WizardBgBand.startPercent(90, 50, onlyLower = true))
        assertEquals(100, WizardBgBand.startPercent(100, null, onlyLower = false))
    }
}
