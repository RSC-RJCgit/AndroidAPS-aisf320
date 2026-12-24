package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The day tier B floor (2026-12-24, per explicit request): between 09:00 and 23:00, glucose over 8.0 mmol/L with a short
 * delta of 0.2 mmol/L or more raises the lowest profile tier to B. It comes off at 23:00, or sooner once glucose is back
 * under 7.5 mmol/L.
 */
class DayTierBFloorTest {

    private val mmol = 18.0182

    @Test
    fun theWindowRunsFromNineToElevenAtNight() {
        assertEquals(9 * 60, DAY_TIER_B_FLOOR_START_MINUTE)
        assertEquals(23 * 60, DAY_TIER_B_FLOOR_END_MINUTE)
        assertTrue(inDayTierBFloorWindow(9 * 60))
        assertTrue(inDayTierBFloorWindow(22 * 60 + 59))
        // 23:00 itself is outside, so the floor comes off on the hour rather than a minute later.
        assertFalse(inDayTierBFloorWindow(23 * 60))
        assertFalse(inDayTierBFloorWindow(8 * 60 + 59))
        assertFalse(inDayTierBFloorWindow(0))
    }

    @Test
    fun glucoseOverEightAndRisingRaisesTheFloor() {
        assertTrue(dayTierBFloorDue(12 * 60, 8.1 * mmol, 0.2 * mmol, 0.0))
        // The threshold is 144.1 mg/dL, a shade under 8.0 mmol/L, so 8.0 itself fires and 7.99 does not.
        assertTrue(dayTierBFloorDue(12 * 60, 8.0 * mmol, 0.2 * mmol, 0.0))
        assertFalse(dayTierBFloorDue(12 * 60, 7.99 * mmol, 0.2 * mmol, 0.0))
        // Both halves are needed: a 0.19 mmol short delta is short of the 0.2 the request named.
        assertFalse(dayTierBFloorDue(12 * 60, 8.1 * mmol, 0.19 * mmol, 0.0))
        assertFalse(dayTierBFloorDue(12 * 60, 8.1 * mmol, -0.5 * mmol, 0.0))
        // A flat high BG is not enough either: this one waits for a rise.
        assertFalse(dayTierBFloorDue(12 * 60, 12.0 * mmol, 0.0, 0.0))
    }

    @Test
    fun nothingHappensOutsideTheDayWindow() {
        assertFalse(dayTierBFloorDue(8 * 60 + 59, 10.0 * mmol, 1.0 * mmol, 0.0))
        assertFalse(dayTierBFloorDue(23 * 60, 10.0 * mmol, 1.0 * mmol, 0.0))
        assertFalse(dayTierBFloorDue(3 * 60, 10.0 * mmol, 1.0 * mmol, 0.0))
        assertTrue(dayTierBFloorDue(9 * 60, 10.0 * mmol, 1.0 * mmol, 0.0))
    }

    @Test
    fun theFloorComesOffAtTwentyThreeHundredOrUnderSevenPointFive() {
        // Inside the window it waits for glucose to come back under 7.5.
        assertFalse(dayTierBFloorOver(12 * 60, 7.5 * mmol))
        assertFalse(dayTierBFloorOver(12 * 60, 9.0 * mmol))
        assertTrue(dayTierBFloorOver(12 * 60, 7.49 * mmol))
        // At 23:00 it comes off whatever glucose is doing.
        assertTrue(dayTierBFloorOver(23 * 60, 15.0 * mmol))
        assertTrue(dayTierBFloorOver(2 * 60, 15.0 * mmol))
    }

    /**
     * The two sides do not overlap: no minute and glucose can both raise the floor and take it off, so a run cannot
     * switch the tier up and straight back down again.
     */
    @Test
    fun raisingAndRevertingNeverBothApply() {
        for (minute in 0 until 24 * 60 step 7) {
            for (tenths in 30..200) {
                val bg = tenths / 10.0 * mmol
                assertFalse(dayTierBFloorDue(minute, bg, 1.0 * mmol, 0.0) && dayTierBFloorOver(minute, bg))
            }
        }
    }

    /** Only tier A has a floor to raise. Tier B is already at it and tier C is above it. */
    @Test
    fun onlyTierARaises() {
        val standardRungs = listOf("Std100", "Std105", "Std110")
        val lowRungs = listOf("Low70", "Low80", "Low90")
        assertEquals(0, sharedRoleLadderIndex("Std100", "Low70", standardRungs, lowRungs))
        assertEquals(1, sharedRoleLadderIndex("Std105", "Low80", standardRungs, lowRungs))
        assertEquals(2, sharedRoleLadderIndex("Std110", "Low90", standardRungs, lowRungs))
        // One role left behind on tier A still counts as the higher letter, so the floor does not fire over tier C.
        assertEquals(2, sharedRoleLadderIndex("Std100", "Low90", standardRungs, lowRungs))
        // Names off both ladders read as tier A, which is what the floor raises from.
        assertEquals(0, sharedRoleLadderIndex("Holiday", "HolidayLow", standardRungs, lowRungs))
    }

    /**
     * The revert writes a saved name back only while the role still holds the tier B name the floor gave it, so a change
     * made by hand in between is kept. The band for tier B is 1, so coming back to tier A steps the delivery nudge down.
     */
    @Test
    fun aRoleChangedByHandKeepsItsNewValue() {
        assertTrue(tierCRoleRestorable("Low70", "Low80", "Low80", savedInStore = true))
        assertFalse(tierCRoleRestorable("Low70", "Low90", "Low80", savedInStore = true))
        assertFalse(tierCRoleRestorable("Low70", "Low80", "Low80", savedInStore = false))
        assertFalse(tierCRoleRestorable("", "Low80", "Low80", savedInStore = true))
        assertEquals(1, roleTierBandForIndex(1))
        assertEquals(0, roleTierBandForIndex(0))
    }
}
