package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.objects.wizard.WarsawFpuPlan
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

    private fun entry(
        smb: Double,
        minUnits: Double = 1.0,
        fatGrams: Int = UAM_TIER3_PLACEHOLDER_FAT_G,
        proteinGrams: Int = UAM_TIER3_PLACEHOLDER_PROTEIN_G,
        plan: WarsawFpuPlan? = null,
    ) = uamTier3PseudoWizardEntry(
        timestamp = 1_700_000_000_000L,
        smbDelivered = smb,
        glucoseMgdl = 180.0,
        targetLowMgdl = 90.0,
        targetHighMgdl = 110.0,
        isfMgdl = 40.0,
        ic = 8.0,
        profileName = "Profile150",
        minUnits = minUnits,
        fatGrams = fatGrams,
        proteinGrams = proteinGrams,
        plan = plan,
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

    /**
     * 2026-12-25, per explicit request: the row says how much insulin the series adds, so an automatic dose can be read back
     * later. Without a plan it reads as before, because the plugin is the only caller that has one.
     */
    @Test
    fun theRowNamesTheSizeOfTheSeries() {
        val plan = warsawFpuPlan(UAM_TIER3_PLACEHOLDER_PROTEIN_G, UAM_TIER3_PLACEHOLDER_FAT_G, ic = 3.33)!!
        val note = entry(1.0, plan = plan)!!.note
        // 15 g protein and 10 g fat at IC 3.33 give 4.50 U over 4 hours, in 8 parts
        assertTrue(note.contains("8 x 0.56U = 4.50U over 240min"), note)
        assertTrue(note.contains("Warsaw FPU=1.50"), note)
        // These grams pick the 4 hour tier, which the duration cap cannot touch
        assertFalse(note.contains("CAPPED"), note)
        // The wording around it is unchanged
        assertTrue(note.contains("fat=10g protein=15g"), note)
        assertTrue(note.contains("scheduled as a Warsaw series"), note)
    }

    /** The grams are the caller's, after the activity factor: a walk halves them, and the row must not claim the full size. */
    @Test
    fun aWalkHalvesTheGramsInTheRow() {
        val plan = warsawFpuPlan(8, 5, ic = 3.33)!!
        val note = entry(1.0, fatGrams = 5, proteinGrams = 8, plan = plan)!!.note
        assertTrue(note.contains("fat=5g protein=8g"), note)
        // FPU 0.77 picks the 3 hour tier, so 6 parts, not 8
        assertTrue(note.contains("6 x "), note)
        assertFalse(note.contains("fat=10g"), note)
    }

    /** The duration cap only takes a share on the 8 hour tier, and then the row says so. */
    @Test
    fun anEightHourTierThatIsCappedSaysSo() {
        val plan = warsawFpuPlan(100, 100, ic = 3.33, durationHoursCap = 5.0)!!
        assertTrue(plan.capped)
        val note = entry(1.0, fatGrams = 100, proteinGrams = 100, plan = plan)!!.note
        assertTrue(note.contains("CAPPED, full tier="), note)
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
