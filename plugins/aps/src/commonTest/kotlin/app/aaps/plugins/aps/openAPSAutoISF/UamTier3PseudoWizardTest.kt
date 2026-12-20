package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.objects.wizard.warsawFpuPlan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UamTier3PseudoWizardTest {

    @Test
    fun belowOneUnitHasNoCalcRow() {
        assertNull(entry(0.99))
    }

    @Test
    fun oneUnitKeepsTheFixedPlaceholderOutOfTheSum() {
        val row = entry(1.0)!!
        assertEquals(10.0, row.carbs)
        assertFalse(row.wereCarbsUsed)
        assertEquals(0.0, row.carbsInsulin)
        assertEquals(1.0, row.totalInsulin)
        assertTrue(row.note.contains("10g carbs"))
        assertTrue(row.note.contains("fat=10g"))
        assertTrue(row.note.contains("protein=15g"))
        assertTrue(row.note.contains("Carbs not entered"))
        assertTrue(row.note.contains("scheduled as a Warsaw series"))
        assertTrue(row.note.contains("1.00U"))
    }

    @Test
    fun aLargerSmbStillUsesTenGrams() {
        val row = entry(1.25)!!
        assertEquals(10.0, row.carbs)
        assertEquals(1.25, row.totalInsulin)
        assertTrue(row.note.contains("1.25U"))
    }

    private fun entry(smb: Double, minUnits: Double = 1.0) = uamTier3PseudoWizardEntry(
        timestamp = 1_700_000_000_000L,
        smbDelivered = smb,
        glucoseMgdl = 180.0,
        targetLowMgdl = 90.0,
        targetHighMgdl = 110.0,
        isfMgdl = 40.0,
        ic = 8.0,
        profileName = "Profile150",
        minUnits = minUnits,
    )

    /** 2026-12-20: the floor is given by the caller, 10% of max IOB, instead of being a fixed 1 U in here. */
    @Test
    fun theFloorComesFromTheCaller() {
        // 0.93 U is 10% of a max IOB of 9.3, the floor on 20 December
        assertEquals(0.95, entry(0.95, minUnits = 0.93)?.totalInsulin)
        assertNull(entry(0.90, minUnits = 0.93))
        // A larger max IOB raises the floor, and the old flat 1 U no longer decides
        assertNull(entry(1.20, minUnits = 1.50))
    }

    /** The fixed 10 g fat and 15 g protein make the series the plugin schedules (2026-10-16): FPU 1.5, so 4 hourly doses. */
    @Test
    fun theFixedFatAndProteinMakeAFourHourSeries() {
        val plan = warsawFpuPlan(UAM_TIER3_PLACEHOLDER_PROTEIN_G, UAM_TIER3_PLACEHOLDER_FAT_G, ic = 3.33)!!
        // 2026-12-03: parts every 30 minutes since chk282 (4 Nov), the same total over the same 4 hours
        assertEquals(8, plan.numDoses)
        assertEquals(30, plan.intervalMinutes)
        assertEquals(15.0 / 3.33, plan.totalInsulin, 0.001)
    }
}
