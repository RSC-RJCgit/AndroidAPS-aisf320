package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals

class AfterFastRiseSmbTest {

    @Test
    fun missingFifteenMinuteRawStillCutsTheEarlyMorningRise() {
        val result = earlyMorningThenTwilight(
            morning(hour = 7, iob = 1.0, immediateRawDelta5 = 0.5 * 18.0, rawDelta15 = 9999.0)
        )
        assertEquals(0.8, result.microBolus, 0.001)
        assertEquals("Early morning raw rise x0.8 SMB 0.8. ", result.reason)
    }

    @Test
    fun aSlowFifteenMinuteRawBlocksTheEarlyMorningCut() {
        val result = earlyMorningThenTwilight(
            morning(
                hour = 7,
                iob = 0.2,
                immediateRawDelta5 = 0.5 * 18.0,
                rawDelta15 = 0.5 * 18.0,
                microBolus = 0.1,
            )
        )
        assertEquals(0.1, result.microBolus, 0.001)
        assertEquals("Twilight hours. ", result.reason)
    }

    @Test
    fun hourNineDoesNotUseTheTwilightCap() {
        val result = earlyMorningThenTwilight(morning(hour = 9, steps60 = 0, immediateRawDelta5 = 0.0))
        assertEquals(1.0, result.microBolus, 0.001)
        assertEquals("", result.reason)
    }

    @Test
    fun twilightCapsThenAppliesTheIobCeiling() {
        val result = earlyMorningThenTwilight(morning(hour = 7, iob = 0.8, immediateRawDelta5 = 0.0, steps60 = 0))
        assertEquals(0.1, result.microBolus, 0.001)
        assertEquals("Twilight SMB cap 0.2. Twilight IOB ceiling 0.1. Twilight hours. ", result.reason)
    }

    @Test
    fun aSizeTierBlocksTheEarlyMorningCut() {
        val result = afterFastRiseSmb(
            quiet(
                tier = FastRiseSizeTier.Size0750,
                earlyMorning = morning(hour = 7, iob = 1.0, immediateRawDelta5 = 0.5 * 18.0, rawDelta15 = 9999.0),
            )
        )
        assertEquals(1.0, result.microBolus, 0.001)
        assertEquals("", result.reason)
    }

    @Test
    fun highStepsFromS180AloneOnlyCutsTenPercent() {
        val result = highStepsSmbCut(microBolus = 1.0, threshold = 0.3, steps30 = 0, steps60 = 786, steps180 = 5065)
        assertEquals(0.9, result.microBolus, 0.001)
        assertEquals("High steps (S180 only) x0.9 SMB 0.9. ", result.reason)
        val recent = highStepsSmbCut(microBolus = 1.0, threshold = 0.3, steps30 = 1501, steps60 = 0, steps180 = 5065)
        assertEquals(0.7, recent.microBolus, 0.001)
    }

    @Test
    fun highStepsCutWhenTheSmbIsAboveTheThreshold() {
        val result = highStepsSmbCut(microBolus = 1.0, threshold = 0.3, steps30 = 0, steps60 = 801, steps180 = 0)
        assertEquals(0.7, result.microBolus, 0.001)
        assertEquals("High steps x0.7 SMB 0.7. ", result.reason)
    }

    @Test
    fun lowReboundHalvesAnSmbAboveAQuarterUnit() {
        val result = loRebSmbTrim(microBolus = 0.40, windowActive = true, guardEnabled = true)
        assertEquals(0.2, result.microBolus, 0.001)
        assertEquals("Low rebound SMB 0.4 -> 0.2. ", result.reason)
    }

    @Test
    fun lowReboundLeavesATenthAlone() {
        val result = loRebSmbTrim(microBolus = 0.10, windowActive = true, guardEnabled = true)
        assertEquals(0.10, result.microBolus, 0.001)
        assertEquals("", result.reason)
    }

    @Test
    fun lateTaperUsesHighIobWithNoCarbs() {
        val result = lateFastRiseTaper(
            microBolus = 1.0,
            fastRiseNow = true,
            iob = 1.8,
            maxIob = 10.0,
            cob = 0.0,
            smbSum30 = 0.0,
            hp1Mmol = 6.0,
        )
        assertEquals(0.7, result.microBolus, 0.001)
        assertEquals("Late FastRise high IOB x0.7 SMB 0.7. ", result.reason)
    }

    @Test
    fun lateTaperKeepsHalfWhenHp1IsBelowSixOrMissing() {
        for (hp1 in listOf(5.999, null)) {
            val result = lateFastRiseTaper(
                microBolus = 1.0,
                fastRiseNow = true,
                iob = 1.8,
                maxIob = 10.0,
                cob = 0.0,
                smbSum30 = 0.0,
                hp1Mmol = hp1,
            )
            assertEquals(0.5, result.microBolus, 0.001)
        }
    }

    @Test
    fun aHighRiseDoesNotHalveTheLaterSmb() {
        val result = lateFastRiseTaper(
            microBolus = 1.0,
            fastRiseNow = true,
            iob = 1.8,
            maxIob = 10.0,
            cob = 0.0,
            smbSum30 = 0.0,
            riseHold = true,
        )
        assertEquals(1.0, result.microBolus, 0.001)
    }

    @Test
    fun lateTaperUsesTheThirtyMinuteSumWhenIobIsLow() {
        val result = lateFastRiseTaper(
            microBolus = 1.0,
            fastRiseNow = true,
            iob = 0.2,
            maxIob = 10.0,
            cob = 0.0,
            smbSum30 = 1.5,
        )
        assertEquals(0.75, result.microBolus, 0.001)
        assertEquals("Late FastRise SMB 30 min 1.5U x0.75 SMB 0.75. ", result.reason)
    }

    @Test
    fun aRecentBolusCountsInTheThirtyMinuteCap() {
        // 26 Oct 16:29: 2.2 U meal bolus 2 minutes earlier, SMBs 0.45 U before it in the window
        val result = smbCap30Min(microBolus = 0.45, smbSum30 = 0.45, bolusSum30 = 2.2)
        assertEquals(0.0, result.microBolus, 0.001)
        assertEquals(" 30min SMB cap: 0.45 -> 0.0 (last30min 0.45U + 2.2U bolus of 2.1U cap) ", result.reason)
        // A small bolus leaves room
        assertEquals(0.4, smbCap30Min(microBolus = 0.4, smbSum30 = 0.2, bolusSum30 = 1.0).microBolus, 0.001)
    }

    @Test
    fun thirtyMinuteCapTrimsEvenWhenTheRiseHasStopped() {
        val result = smbCap30Min(microBolus = 1.0, smbSum30 = 1.8)
        assertEquals(0.3, result.microBolus, 0.001)
        assertEquals(" 30min SMB cap: 1.0 -> 0.3 (last30min 1.8U of 2.1U cap) ", result.reason)
    }

    @Test
    fun deepNightTenMinuteCapIsPointSixUnderEightMmol() {
        val result = smbCap10Min(microBolus = 0.4, smbSum10 = 0.3, minuteOfDay = 30, bg = 140.0)
        assertEquals(0.3, result.microBolus, 0.001)
        assertEquals(" 10min SMB cap: 0.4 -> 0.3 (last10min 0.3U of 0.6U cap) ", result.reason)
    }

    @Test
    fun fourAmUsesTheDaytimeTenMinuteCap() {
        val result = smbCap10Min(microBolus = 0.4, smbSum10 = 0.3, minuteOfDay = 240, bg = 140.0)
        assertEquals(0.4, result.microBolus, 0.001)
        assertEquals("", result.reason)
    }

    @Test
    fun eveningShoulderCapIsOneUnitUnderEightMmol() {
        val result = smbCap10Min(microBolus = 0.4, smbSum10 = 0.8, minuteOfDay = 1320, bg = 140.0)
        assertEquals(0.2, result.microBolus, 0.001)
        assertEquals(" 10min SMB cap: 0.4 -> 0.2 (last10min 0.8U of 1.0U cap) ", result.reason)
    }

    @Test
    fun theChainZerosANegativeTwilightCeiling() {
        val result = afterFastRiseSmb(
            quiet(
                tier = FastRiseSizeTier.None,
                microBolus = 1.0,
                iob = 2.0,
                earlyMorning = morning(hour = 7, iob = 2.0, immediateRawDelta5 = 0.0, steps60 = 0),
            )
        )
        assertEquals(0.0, result.microBolus, 0.001)
    }

    @Test
    fun aBoostRestoreGivesTheStepCutBack() {
        val result = afterFastRiseSmb(
            quiet(microBolus = 0.7).copy(uncappedMicroBolus = 1.0, stepCutSinceUncapped = 0.3, smbBoostRecent = true)
        )
        assertEquals(1.0, result.microBolus, 0.001)
        assertEquals(0.0, result.stepCut, 0.001)
    }

    @Test
    fun aUamBstTaperKeepsItsShareOfTheStepCut() {
        val result = afterFastRiseSmb(
            quiet(microBolus = 0.7, iob = 2.0).copy(
                uncappedMicroBolus = 1.0, stepCutSinceUncapped = 0.3, smbBoostRecent = true, uamBoostRecent = true, uamBstMinutesAgo = 10,
            )
        )
        // UamBst taper x0.75 gives 0.925, then the late FastRise taper after UamBst (x0.50 with no HP1) and the 0.05 rounding
        assertEquals(0.45, result.microBolus, 0.001)
        assertEquals(0.075, result.stepCut, 0.001)
    }

    private fun morning(
        hour: Int = 12,
        iob: Double = 0.2,
        maxIob: Double = 10.0,
        cob: Double = 0.0,
        immediateRawDelta5: Double = 0.0,
        rawDelta15: Double = 0.0,
        bg: Double = 8.0 * 18.0,
        delta: Double = 0.0,
        shortDelta: Double = 0.0,
        steps60: Int = 0,
        microBolus: Double = 1.0,
    ) = EarlyMorningTwilightInput(
        hour = hour,
        iob = iob,
        maxIob = maxIob,
        cob = cob,
        immediateRawDelta5 = immediateRawDelta5,
        rawDelta15 = rawDelta15,
        bg = bg,
        delta = delta,
        shortDelta = shortDelta,
        steps60 = steps60,
        microBolus = microBolus,
    )

    @Test
    fun hpBudgetDoesNotCutAUamBoost() {
        // 10 Dec 15:46: HP2 6.0, ISF 32 mg/dL: the budget allows 0.28 U, the usual 10 min cap 1.5 U
        val boost = quiet(microBolus = 1.1).copy(hypoPrediction2 = 6.0, hpBudgetActive = true, sensMgdl = 32.0, uamBoostThisCycle = true)
        assertEquals(1.1, afterFastRiseSmb(boost).microBolus, 0.001)
        // Not a boost: the budget still applies
        assertEquals(0.25, afterFastRiseSmb(boost.copy(uamBoostThisCycle = false)).microBolus, 0.001)
    }

    @Test
    fun hpBudgetStillLiftsTheCapsForAUamBoost() {
        // The 10 min cap leaves 0.2 U, the budget allows more: the larger one wins
        val boost = quiet(microBolus = 1.0).copy(smbSum10 = 1.3, hypoPrediction2 = 7.0, hpBudgetActive = true, sensMgdl = 36.0, uamBoostThisCycle = true)
        assertEquals(0.75, afterFastRiseSmb(boost).microBolus, 0.001)
    }

    @Test
    fun theFirstUamBoostOfARiseSkipsBothCapsAndGetsTheFastRiseCutsBack() {
        // 14 Dec 12:40: 0.9 U already in the 30 min cap of 1.79 U and 0.5 U in the 10 min cap
        val input = quiet(microBolus = 1.1).copy(
            uncappedMicroBolus = 1.5,
            smbSum30 = 0.9,
            smbSum10 = 0.5,
            cap30 = 1.79,
            uamBoostThisCycle = true,
            firstRiseBoost = true,
        )
        val first = afterFastRiseSmb(input)
        assertEquals(1.5, first.microBolus, 0.001)
        assertEquals("Boost restore SMB 1.5.  UamBst1st: 30/10min caps not applied ", first.reason)
        // Any later boost keeps both caps
        val later = afterFastRiseSmb(input.copy(firstRiseBoost = false))
        assertEquals(0.85, later.microBolus, 0.001)
    }

    @Test
    fun theFirstUamBoostOfARiseStillKeepsTheUnderSevenAndAHalfPause() {
        val result = afterFastRiseSmb(
            quiet(microBolus = 1.5).copy(bg = 7.0 * 18.0, sub75Cooldown = true, uamBoostThisCycle = true, firstRiseBoost = true)
        )
        assertEquals(0.0, result.microBolus, 0.001)
    }

    private fun quiet(
        tier: FastRiseSizeTier = FastRiseSizeTier.None,
        microBolus: Double = 1.0,
        iob: Double = 0.2,
        earlyMorning: EarlyMorningTwilightInput = morning(),
    ) = AfterFastRiseInput(
        tier = tier,
        libreActive = true,
        tempTargetSet = false,
        microBolus = microBolus,
        roundSmbTo = 20.0,
        earlyMorning = earlyMorning,
        threshold = 0.3,
        steps30 = 0,
        steps60 = 0,
        steps180 = 0,
        loRebActive = false,
        loRebGuardEnabled = true,
        fastRiseNow = false,
        iob = iob,
        maxIob = 10.0,
        cob = 0.0,
        smbSum30 = 0.0,
        smbSum10 = 0.0,
        minuteOfDay = 12 * 60,
        bg = 8.0 * 18.0,
        uncappedMicroBolus = microBolus,
        steps5 = 0,
        steps15 = 0,
        hypoPrediction2 = null,
        smbBoostRecent = false,
        nightFrSkipActive = false,
        uamBoostRecent = false,
        uamBstMinutesAgo = Int.MAX_VALUE,
        sub75Cooldown = false,
    )
}
