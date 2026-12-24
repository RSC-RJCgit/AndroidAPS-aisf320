package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The day tier B floor (2026-12-24, per explicit request): between 09:00 and 23:00, glucose over 8.0 mmol/L with a short
 * delta of 0.2 mmol/L or more raises the lowest profile tier to B. It comes off at 23:00, or sooner once glucose is back
 * under 7.5 mmol/L. The time of day is checked by the plugin, which owns the clock.
 */
class DayTierBFloorTest {

    private val mmol = 18.0182

    @Test
    fun glucoseOverEightAndRisingRaisesTheFloor() {
        assertThat(dayTierBFloorBgTrigger(8.1 * mmol, 0.2 * mmol, 0.0)).isTrue()
        assertThat(dayTierBFloorBgTrigger(12.0 * mmol, 1.0 * mmol, 0.0)).isTrue()
        assertThat(dayTierBFloorBgTrigger(8.0 * mmol, 0.2 * mmol, 0.0)).isTrue()
    }

    @Test
    fun bothHalvesAreNeeded() {
        // The threshold is 144.1 mg/dL, a shade under 8.0 mmol/L, so 8.0 itself fires and 7.99 does not.
        assertThat(dayTierBFloorBgTrigger(7.99 * mmol, 0.2 * mmol, 0.0)).isFalse()
        // A 0.19 mmol short delta is short of the 0.2 the request named.
        assertThat(dayTierBFloorBgTrigger(8.1 * mmol, 0.19 * mmol, 0.0)).isFalse()
        assertThat(dayTierBFloorBgTrigger(8.1 * mmol, -0.5 * mmol, 0.0)).isFalse()
        // A flat high BG is not enough: this one waits for a rise.
        assertThat(dayTierBFloorBgTrigger(12.0 * mmol, 0.0, 0.0)).isFalse()
    }

    @Test
    fun theFloorComesOffUnderSevenPointFive() {
        assertThat(dayTierBFloorBgRelease(7.49 * mmol)).isTrue()
        assertThat(dayTierBFloorBgRelease(5.0 * mmol)).isTrue()
        assertThat(dayTierBFloorBgRelease(7.5 * mmol)).isFalse()
        assertThat(dayTierBFloorBgRelease(9.0 * mmol)).isFalse()
    }

    /**
     * The two sides do not overlap: no glucose can both raise the floor and take it off, so one run cannot switch the tier
     * up and straight back down again.
     */
    @Test
    fun raisingAndRevertingNeverBothApply() {
        for (tenths in 30..200) {
            val bg = tenths / 10.0 * mmol
            assertThat(dayTierBFloorBgTrigger(bg, 1.0 * mmol, 0.0) && dayTierBFloorBgRelease(bg)).isFalse()
        }
    }
}
