package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Tier3BoostTest {

    @Test
    fun aMildRiseRaisesTheSmbInsideTheDayWindow() {
        val result = tier3BoostMicroBolus(
            enabled = true,
            hour = 12,
            daytimeBypass = false,
            unrestricted = false,
            mildThisCycle = true,
            bg3ThisCycle = false,
            uamBoostRecent = false,
            smbDeliveryRatio = 0.5,
            microBolus = 0.1,
            insulinReq = 1.0,
            basal = 0.4,
            maxBolusSetting = 2.5,
            maxIob = 9.5,
            maxIobPercent = 50.0,
            scaleSetting = 1.0,
            profilePercent = 100,
            bg = 140.0,
            targetBg = 100.0,
            targetBgOffsetMgdl = 100.0,
            iob = 0.2,
            cob = 0.0,
            delta = 2.0,
            longAvgDelta = 1.0,
            bgAcceleration = 0.0,
            recentLowBg = 999.0,
            roundSmbTo = 20.0,
        )
        assertTrue(result.enhanced)
        assertTrue(result.microBolus > 0.1)
        // The text a client reads is the same as the 3426 master writes.
        assertTrue(result.reason.startsWith("UAM Boost candidate 0.1 -> "), result.reason)
        assertTrue(result.reason.contains("IOB ceiling 50.0%=4.75U;"), result.reason)
        assertTrue(result.console.contains(">>> TIER 3: UAM Boost candidate <<<"), result.console)
    }

    @Test
    fun theFirstBoostOfARiseUsesNinetyPercentOfInsReq() {
        // 14 Dec 12:40 Live: InsReq 1.71 U, SMB delivery ratio 0.6 (unrestricted, so the ratio skip does not apply)
        fun boost(firstRise: Boolean) = tier3BoostMicroBolus(
            enabled = true, hour = 12, daytimeBypass = false, unrestricted = true, mildThisCycle = true, bg3ThisCycle = false,
            uamBoostRecent = false, smbDeliveryRatio = 0.6, microBolus = 0.25, insulinReq = 1.71, basal = 0.4, maxBolusSetting = 2.5,
            maxIob = 9.5, maxIobPercent = 45.0, scaleSetting = 1.0, profilePercent = 100, bg = 119.0, targetBg = 83.0,
            targetBgOffsetMgdl = 97.0, iob = 1.58, cob = 0.0, delta = 6.5, longAvgDelta = 3.0, bgAcceleration = 0.0,
            recentLowBg = 999.0, roundSmbTo = 20.0, firstRiseBoost = firstRise,
        )
        val first = boost(true)
        assertEquals(1.5, first.microBolus, 0.001)
        assertTrue(first.firstRise)
        assertTrue(first.reason.contains("UamBst1st 90% InsReq 1.54U"), first.reason)
        val usual = boost(false)
        assertFalse(usual.firstRise)
        assertTrue(usual.microBolus < 1.5, "${usual.microBolus}")
        assertTrue(firstRiseBoostAllowed(Int.MAX_VALUE))
        assertTrue(firstRiseBoostAllowed(60))
        assertFalse(firstRiseBoostAllowed(59))
    }

    @Test
    fun aMorningBoostWithNoStepsIsAtMostFifteenPercentOfMaxIob() {
        // 15 Dec 09:11 Live: InsReq 1.73 U at BG 7.0, IOB 0.88, no steps since 03:00. The cap is 15% of 9.5 = 1.425 U, and the
        // boost max (1.0 U here) and the 45% IOB ceiling do not apply.
        val cap = morningBoostCapU(9 * 60 + 11, noStepsSince3Am = true, bgMgdl = 126.0, maxIob = 9.5)
        assertEquals(1.425, cap!!, 0.001)
        fun boost(morningCap: Double?) = tier3BoostMicroBolus(
            enabled = true, hour = 9, daytimeBypass = false, unrestricted = false, mildThisCycle = true, bg3ThisCycle = false,
            uamBoostRecent = false, smbDeliveryRatio = 0.3, microBolus = 0.2, insulinReq = 1.73, basal = 0.6, maxBolusSetting = 1.0,
            maxIob = 9.5, maxIobPercent = 10.0, scaleSetting = 1.0, profilePercent = 100, bg = 126.0, targetBg = 97.0,
            targetBgOffsetMgdl = 97.0, iob = 0.88, cob = 0.0, delta = 9.4, longAvgDelta = 3.0, bgAcceleration = 0.0,
            recentLowBg = 999.0, roundSmbTo = 20.0, firstRiseBoost = true, morningCapU = morningCap,
        )
        val capped = boost(cap)
        assertEquals(1.4, capped.microBolus, 0.001)
        // 1.425 shows as 1.42 here (round half to even) and 1.43 in 3426: the cap itself is the same
        assertTrue(capped.reason.contains("AMcap 15% max IOB 1.4"), capped.reason)
        // Without the morning rule the 10% ceiling (0.95 U) minus IOB 0.88 leaves no boost
        assertFalse(boost(null).enhanced)
        // The rule: 03:00 up to 11:00, no steps, BG shown as 7.5 or lower
        assertEquals(null, morningBoostCapU(11 * 60, true, 126.0, 9.5))
        assertEquals(null, morningBoostCapU(2 * 60 + 59, true, 126.0, 9.5))
        assertEquals(null, morningBoostCapU(9 * 60, false, 126.0, 9.5))
        assertTrue(morningBoostCapU(9 * 60, true, 7.5 * 18.0182, 9.5) != null)
        assertEquals(null, morningBoostCapU(9 * 60, true, 7.6 * 18.0182, 9.5))
    }

    @Test
    fun theFirstBoostOfARiseStillStopsAtTheIobCeiling() {
        val result = tier3BoostMicroBolus(
            enabled = true, hour = 12, daytimeBypass = false, unrestricted = false, mildThisCycle = true, bg3ThisCycle = false,
            uamBoostRecent = false, smbDeliveryRatio = 0.5, microBolus = 0.1, insulinReq = 3.0, basal = 0.4, maxBolusSetting = 2.5,
            maxIob = 9.5, maxIobPercent = 45.0, scaleSetting = 1.0, profilePercent = 100, bg = 140.0, targetBg = 100.0,
            targetBgOffsetMgdl = 100.0, iob = 3.5, cob = 0.0, delta = 2.0, longAvgDelta = 1.0, bgAcceleration = 0.0,
            recentLowBg = 999.0, roundSmbTo = 20.0, firstRiseBoost = true,
        )
        // 45% of 9.5 = 4.275 U ceiling, IOB 3.5: 0.775 U left, rounded down to 0.75
        assertEquals(0.75, result.microBolus, 0.001)
        assertEquals(0.775, result.finalIobAllowance!!, 0.001)
    }

    @Test
    fun theBlockedAndSkippedCasesKeepTheirNotesAndAddTheScriptDebugLine() {
        val night = tier3BoostMicroBolus(
            enabled = true, hour = 3, daytimeBypass = false, unrestricted = false, mildThisCycle = true, bg3ThisCycle = false,
            uamBoostRecent = false, smbDeliveryRatio = 0.5, microBolus = 0.1, insulinReq = 1.0, basal = 0.4, maxBolusSetting = 2.5,
            maxIob = 9.5, maxIobPercent = 50.0, scaleSetting = 1.0, profilePercent = 100, bg = 140.0, targetBg = 100.0,
            targetBgOffsetMgdl = 100.0, iob = 0.2, cob = 0.0, delta = 2.0, longAvgDelta = 1.0, bgAcceleration = 0.0,
            recentLowBg = 999.0, roundSmbTo = 20.0,
        )
        assertEquals("Tier 3 blocked outside 09:00-21:00; ", night.reason)
        assertEquals("Tier 3 UAM Boost blocked outside 09:00-21:00 (local hour 3)", night.console)
        val recent = tier3BoostMicroBolus(
            enabled = true, hour = 12, daytimeBypass = false, unrestricted = false, mildThisCycle = true, bg3ThisCycle = false,
            uamBoostRecent = true, smbDeliveryRatio = 0.5, microBolus = 0.1, insulinReq = 1.0, basal = 0.4, maxBolusSetting = 2.5,
            maxIob = 9.5, maxIobPercent = 50.0, scaleSetting = 1.0, profilePercent = 100, bg = 140.0, targetBg = 100.0,
            targetBgOffsetMgdl = 100.0, iob = 0.2, cob = 0.0, delta = 2.0, longAvgDelta = 1.0, bgAcceleration = 0.0,
            recentLowBg = 999.0, roundSmbTo = 20.0,
        )
        assertEquals("T3skip<20min; ", recent.reason)
        assertEquals("Tier 3 UAM Boost skipped: last UamBst <20 min", recent.console)
    }

    @Test
    fun offOrOvernightLeavesTheSmbAlone() {
        val off = tier3BoostMicroBolus(
            enabled = false,
            hour = 12,
            daytimeBypass = false,
            unrestricted = false,
            mildThisCycle = true,
            bg3ThisCycle = false,
            uamBoostRecent = false,
            smbDeliveryRatio = 0.5,
            microBolus = 0.1,
            insulinReq = 1.0,
            basal = 0.4,
            maxBolusSetting = 2.5,
            maxIob = 9.5,
            maxIobPercent = 50.0,
            scaleSetting = 1.0,
            profilePercent = 100,
            bg = 140.0,
            targetBg = 100.0,
            targetBgOffsetMgdl = 100.0,
            iob = 0.2,
            cob = 0.0,
            delta = 2.0,
            longAvgDelta = 1.0,
            bgAcceleration = 0.0,
            recentLowBg = 999.0,
            roundSmbTo = 20.0,
        )
        assertFalse(off.enhanced)
        assertEquals(0.1, off.microBolus)

        val atNight = tier3BoostMicroBolus(
            enabled = true,
            hour = 3,
            daytimeBypass = false,
            unrestricted = false,
            mildThisCycle = true,
            bg3ThisCycle = false,
            uamBoostRecent = false,
            smbDeliveryRatio = 0.5,
            microBolus = 0.1,
            insulinReq = 1.0,
            basal = 0.4,
            maxBolusSetting = 2.5,
            maxIob = 9.5,
            maxIobPercent = 50.0,
            scaleSetting = 1.0,
            profilePercent = 100,
            bg = 140.0,
            targetBg = 100.0,
            targetBgOffsetMgdl = 100.0,
            iob = 0.2,
            cob = 0.0,
            delta = 2.0,
            longAvgDelta = 1.0,
            bgAcceleration = 0.0,
            recentLowBg = 999.0,
            roundSmbTo = 20.0,
        )
        assertFalse(atNight.enhanced)
        assertEquals(0.1, atNight.microBolus)
    }

    @Test
    fun aHighRiseOpensTier3AtNightAboveItsIobCap() {
        val held = tier3BoostMicroBolus(
            enabled = true,
            hour = 3,
            daytimeBypass = false,
            unrestricted = false,
            mildThisCycle = true,
            bg3ThisCycle = false,
            uamBoostRecent = true,
            smbDeliveryRatio = 0.6,
            microBolus = 0.1,
            insulinReq = 1.0,
            basal = 0.4,
            maxBolusSetting = 2.5,
            maxIob = 9.5,
            maxIobPercent = 10.0,
            scaleSetting = 1.0,
            profilePercent = 100,
            bg = 180.0,
            targetBg = 100.0,
            targetBgOffsetMgdl = 100.0,
            iob = 5.0,
            cob = 0.0,
            delta = 12.0,
            longAvgDelta = 8.0,
            bgAcceleration = 20.0,
            recentLowBg = 70.0,
            roundSmbTo = 20.0,
            riseHold = true,
        )
        assertTrue(held.enhanced)
        assertTrue(held.microBolus > 0.1)
    }

    @Test
    fun aQuietHighBrakeBlocksTheUamBoost() {
        assertTrue(
            hiBrkQuietUamBlock(
                ttMgdl = 72.1,
                highBrakeRecent = true,
                bg = 122.0,
                shortDelta = 1.0,
                ukfDelta15 = 3.0,
            )
        )
    }

    @Test
    fun aMissingRawDoesNotBlockTheUamBoost() {
        assertFalse(
            hiBrkQuietUamBlock(
                ttMgdl = 72.1,
                highBrakeRecent = true,
                bg = 122.0,
                shortDelta = 1.0,
                ukfDelta15 = null,
            )
        )
    }

    @Test
    fun aSteepShortDeltaDoesNotBlockTheUamBoost() {
        assertFalse(
            hiBrkQuietUamBlock(
                ttMgdl = 72.1,
                highBrakeRecent = true,
                bg = 122.0,
                shortDelta = 1.8,
                ukfDelta15 = 1.0,
            )
        )
    }
}
