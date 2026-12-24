package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The day tier B floor (2026-12-24, per explicit request): between 09:00 and 23:00, glucose over 8.0 mmol/L raises the
 * lowest profile tier to B. There are two ways in: a short delta of 0.2 mmol/L or more, or a long delta of 0.1 mmol/L
 * while the short delta is not negative. It comes off at 23:00, or sooner once glucose is back under 7.5 mmol/L. The time
 * of day is checked by the plugin, which owns the clock.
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

    /**
     * The second way in: a slow rise that never reaches 0.2 on the short delta still holds glucose up, so a long delta of
     * 0.1 puts the floor on by itself.
     */
    @Test
    fun aSlowRiseFiresOnTheLongDelta() {
        assertThat(dayTierBFloorBgTrigger(8.5 * mmol, 0.05 * mmol, 0.1 * mmol)).isTrue()
        // On the threshold itself, with the short delta flat rather than rising.
        assertThat(dayTierBFloorBgTrigger(8.5 * mmol, 0.0, 0.1 * mmol)).isTrue()
        // Just under the long delta, and the short delta is no help either.
        assertThat(dayTierBFloorBgTrigger(8.5 * mmol, 0.05 * mmol, 0.09 * mmol)).isFalse()
        // Glucose over 8.0 is still needed, however long the rise has been.
        assertThat(dayTierBFloorBgTrigger(7.9 * mmol, 0.1 * mmol, 0.5 * mmol)).isFalse()
    }

    /**
     * The long delta averages over a longer run, so on its own it would still read as rising after a peak has turned over.
     * A negative short delta keeps the floor off while glucose falls, whatever the long delta says.
     */
    @Test
    fun aFallingGlucoseIsNotASlowRise() {
        assertThat(dayTierBFloorBgTrigger(9.0 * mmol, -0.01 * mmol, 0.5 * mmol)).isFalse()
        assertThat(dayTierBFloorBgTrigger(9.0 * mmol, -0.6 * mmol, 1.0 * mmol)).isFalse()
        // 24 Dec Live 15:02-15:20: glucose came down from 10.1 to 8.2, still over 8.0 the whole way.
        assertThat(dayTierBFloorBgTrigger(9.1 * mmol, -0.35 * mmol, 0.2 * mmol)).isFalse()
    }

    /** 24 Dec Live 14:14:08: BGL 8.1 with a short delta of 0.77 went in by the short-delta route. */
    @Test
    fun theLiveRunOfTwentyFourDecemberFires() {
        assertThat(dayTierBFloorBgTrigger(8.1 * mmol, 0.77 * mmol, -0.2 * mmol)).isTrue()
    }

    /**
     * A floor that is on lets its mark go as soon as the tier it set is no longer the one in force, whichever way the tier
     * moved. This is asked before the glucose and day gates, so a floor whose tier was taken from it can go on again while
     * glucose is still high, rather than waiting for 7.5 or for 23:00.
     */
    @Test
    fun theFloorStandsDownWhenItsTierHasMoved() {
        // 24 Dec Live 14:14:29: Usual2forTH put the roles back on Tier A 21 seconds after the floor raised them.
        assertThat(dayTierBFloorStandsDown(0)).isTrue()
        // Raised further, to Tier C, also wins over the floor.
        assertThat(dayTierBFloorStandsDown(2)).isTrue()
        // Still on the Tier B it set, so the floor keeps its mark and goes on to the glucose and day gates.
        assertThat(dayTierBFloorStandsDown(1)).isFalse()
        assertThat(DAY_TIER_B_FLOOR_TIER_INDEX).isEqualTo(1)
    }
}
