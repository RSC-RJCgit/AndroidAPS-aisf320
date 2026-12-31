package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoostCriteriaTest {

    @Test
    fun mildFiresOnADaytimeIobRiseInsideTheRawBand() {
        assertTrue(mild())
    }

    @Test
    fun mildStaysOffWhenRawIsAlreadyInTheStrongBand() {
        assertFalse(mild(rawDelta5 = 15.0, rawDelta1 = 15.0))
    }

    @Test
    fun mildFiresOnAMealLeftoverEvenInTheStrongRawBand() {
        assertTrue(
            mild(
                iobChange5 = 0.0,
                cob = 5.0,
                rawDelta5 = 20.0,
                rawDelta1 = 20.0,
                shortDelta = 3.0,
            )
        )
    }

    @Test
    fun mildDoesNotCountAnIobRiseThatCameFromTempBasal() {
        // 8 Oct 16:08: total IOB rose 0.25 from a climbing temp basal, no bolus or SMB part.
        assertFalse(mild(iobChange5 = 0.25, bolusIobChange5 = 0.0, bg = 120.0))
        assertTrue(mild(iobChange5 = 0.5, bolusIobChange5 = 0.5, bg = 120.0))
    }

    @Test
    fun mildStaysOffUnder75WhenDeliveryIsAlreadyHot() {
        assertFalse(mild(bg = 130.0, iobChange5 = 0.9))
    }

    @Test
    fun mildWindowWrapsPastMidnightAndClosesAt2() {
        assertTrue(mild(minuteOfDay = 60))
        assertFalse(mild(minuteOfDay = 180))
        assertFalse(mild(minuteOfDay = 8 * 60 + 29))
    }

    @Test
    fun mildStaysOffWhenTheRawValueIsMissing() {
        assertFalse(mild(rawDelta5 = -9999.0))
    }

    @Test
    fun mildStaysOnUnderTwoPointFiveUnitsAndStopsAtTwoPointFive() {
        assertTrue(mild(iob = 1.96))
        assertTrue(mild(iob = 2.0))
        assertFalse(mild(iob = 2.5))
        assertFalse(mild(iob = 2.91))
    }

    @Test
    fun aFastSmbStackRaisesTheMildBar() {
        assertTrue(mild(delta = 5.5, rawDelta5 = 5.5, smbIntervalSec = 9999.0))
        assertFalse(mild(delta = 5.5, rawDelta5 = 5.5, smbIntervalSec = 60.0))
    }

    @Test
    fun strongBoostFiresOnASteepIobRise() {
        assertTrue(strong())
    }

    @Test
    fun strongBoostFiresWhenDeliveryIsSuppressedEvenIfTheLongDeltaLags() {
        assertTrue(
            strong(
                iobChange5 = 0.0,
                delta = 1.0,
                longDelta = 0.0,
                rawDelta5 = 15.0,
                rawDelta1 = 15.0,
                smbCount5 = 0,
                bg = 120.0,
            )
        )
    }

    @Test
    fun strongBoostDoesNotUseTheOvernightHours() {
        assertFalse(strong(minuteOfDay = 60))
        assertTrue(strong(minuteOfDay = 23 * 60))
    }

    @Test
    fun aHighRiseKeepsMildOpenPastTheIobCeilingAndPast0200() {
        assertTrue(
            mild(
                minuteOfDay = 3 * 60,
                iob = 5.0,
                iobChange5 = 0.0,
                cob = 0.0,
                riseHold = true,
            )
        )
        assertFalse(mild(minuteOfDay = 3 * 60, iob = 5.0, iobChange5 = 0.0, cob = 0.0))
    }

    @Test
    fun aHighRiseDoesNotUseTheBg3IobCeiling() {
        assertFalse(
            bg3BoostBlocked(
                recentBolusGiven = false,
                recentMild = false,
                recentMildFailsafe = false,
                iob = 4.5,
                riseHold = true,
            )
        )
        assertTrue(
            bg3BoostBlocked(
                recentBolusGiven = true,
                recentMild = false,
                recentMildFailsafe = false,
                iob = 0.4,
                riseHold = true,
            )
        )
    }

    @Test
    fun strongBoostIsBlockedByARecentMarkOrHighIob() {
        assertTrue(bg3BoostBlocked(recentBolusGiven = true, recentMild = false, recentMildFailsafe = false, iob = 0.4))
        assertTrue(bg3BoostBlocked(recentBolusGiven = false, recentMild = false, recentMildFailsafe = false, iob = 2.0))
        assertTrue(bg3BoostBlocked(recentBolusGiven = false, recentMild = true, recentMildFailsafe = false, iob = 1.5))
        assertFalse(bg3BoostBlocked(recentBolusGiven = false, recentMild = true, recentMildFailsafe = false, iob = 1.0))
    }

    @Test
    fun aNewPodHighOpensTheWindowBefore830() {
        assertTrue(mild(minuteOfDay = 6 * 60, daytimeBypass = true))
        assertTrue(strong(minuteOfDay = 6 * 60, daytimeBypass = true))
    }

    private fun mild(
        minuteOfDay: Int = 10 * 60,
        daytimeBypass: Boolean = false,
        bg: Double = 140.0,
        delta: Double = 6.0,
        shortDelta: Double = 3.0,
        rawDelta5: Double = 6.0,
        rawDelta1: Double = 5.0,
        iobChange5: Double = 0.5,
        bolusIobChange5: Double = iobChange5,
        cob: Double = 0.0,
        smbIntervalSec: Double = 9999.0,
        iob: Double = 1.0,
        riseHold: Boolean = false,
    ) = mildBoostShouldFire(
        readyMild = true,
        readyBg3 = true,
        profilePercent = 100,
        tempTargetSet = false,
        boostAutomationsOn = true,
        minuteOfDay = minuteOfDay,
        daytimeBypass = daytimeBypass,
        bg = bg,
        delta = delta,
        shortDelta = shortDelta,
        rawDelta5 = rawDelta5,
        rawDelta1 = rawDelta1,
        iobChange5 = iobChange5,
        bolusIobChange5 = bolusIobChange5,
        cob = cob,
        minutesSinceNormalBolus = Int.MAX_VALUE,
        recentAlarmHypo = false,
        onLowProfile = false,
        mjCycleOn = false,
        steps5 = 0,
        steps30 = 0,
        smbIntervalSec = smbIntervalSec,
        deliveryBaseline = 0.14,
        iob = iob,
        riseHold = riseHold,
    )

    private fun strong(
        minuteOfDay: Int = 10 * 60,
        daytimeBypass: Boolean = false,
        bg: Double = 150.0,
        delta: Double = 12.0,
        longDelta: Double = 8.0,
        rawDelta5: Double = 16.0,
        rawDelta1: Double = 6.0,
        iobChange5: Double = 0.9,
        smbCount5: Int = 3,
        shortDelta: Double = 0.0,
        iob: Double = Double.MAX_VALUE,
    ) = bg3BoostShouldFire(
        readyBolusGiven = true,
        readyBg3 = true,
        readyMild = true,
        profilePercent = 100,
        boostAutomationsOn = true,
        minuteOfDay = minuteOfDay,
        daytimeBypass = daytimeBypass,
        bg = bg,
        delta = delta,
        longDelta = longDelta,
        rawDelta5 = rawDelta5,
        rawDelta1 = rawDelta1,
        iobChange5 = iobChange5,
        smbCount5 = smbCount5,
        onLowProfile = false,
        mjCycleOn = false,
        steps5 = 0,
        steps30 = 0,
        steps60 = 0,
        smbIntervalSec = 9999.0,
        deliveryBaseline = 0.14,
        shortDelta = shortDelta,
        iob = iob,
    )

    // Fast onset (2026-11-19): Live 19 Nov 09:37, Delta 0.65, SDelta 0.50, LDelta 0.25, IOB 0.81, IOB rise too small.
    @Test
    fun bg3FastOnsetOpensWithoutTheIobRiseAndLongDelta() {
        assertTrue(strong(delta = 11.7, longDelta = 4.5, iobChange5 = 0.3, shortDelta = 9.0, iob = 0.81))
    }

    @Test
    fun bg3FastOnsetNeedsIobUnderOne() {
        assertFalse(strong(delta = 11.7, longDelta = 4.5, iobChange5 = 0.3, shortDelta = 9.0, iob = 1.0))
    }

    @Test
    fun bg3FastOnsetNeedsTheShortDelta() {
        assertFalse(strong(delta = 11.7, longDelta = 4.5, iobChange5 = 0.3, shortDelta = 8.0, iob = 0.81))
    }

    @Test
    fun bg3FastOnsetStillNeedsTheRawRise() {
        assertFalse(strong(delta = 11.7, longDelta = 4.5, iobChange5 = 0.3, rawDelta5 = 14.0, shortDelta = 9.0, iob = 0.81))
    }

    @Test
    fun mildFailsafeFiresOnAQuietConfirmedRise() {
        assertTrue(failsafe())
    }

    @Test
    fun mildFailsafeClosesAt9AndAt21() {
        assertFalse(failsafe(minuteOfDay = 8 * 60 + 59))
        assertFalse(failsafe(minuteOfDay = 21 * 60))
        assertTrue(failsafe(minuteOfDay = 20 * 60 + 59))
    }

    @Test
    fun mildFailsafeOpensAtNightAfterANewPodHigh() {
        assertTrue(failsafe(minuteOfDay = 3 * 60, daytimeBypass = true))
    }

    @Test
    fun mildFailsafeStaysOffWhenAnSmbOrTooMuchIobIsPresent() {
        assertFalse(failsafe(smbCount20 = 1))
        assertFalse(failsafe(iob = 0.21))
    }

    @Test
    fun mildFailsafeStaysOffWhenTheLongDeltaLagsOrASiblingJustFired() {
        assertFalse(failsafe(longDelta = 3.5))
        assertFalse(failsafe(readyBg3 = false))
        assertFalse(failsafe(readyMild = false))
        assertFalse(failsafe(tempTargetSet = true))
    }

    private fun failsafe(
        minuteOfDay: Int = 10 * 60,
        daytimeBypass: Boolean = false,
        bg: Double = 120.0,
        delta: Double = 5.4,
        shortDelta: Double = 5.4,
        longDelta: Double = 3.6,
        iob: Double = 0.1,
        smbCount20: Int = 0,
        steps5: Int = 0,
        steps30: Int = 0,
        readyFailsafe: Boolean = true,
        readyMild: Boolean = true,
        readyBg3: Boolean = true,
        tempTargetSet: Boolean = false,
    ) = mildFailsafeShouldFire(
        readyFailsafe = readyFailsafe,
        readyMild = readyMild,
        readyBg3 = readyBg3,
        profilePercent = 100,
        tempTargetSet = tempTargetSet,
        boostAutomationsOn = true,
        minuteOfDay = minuteOfDay,
        daytimeBypass = daytimeBypass,
        bg = bg,
        delta = delta,
        shortDelta = shortDelta,
        longDelta = longDelta,
        iob = iob,
        smbCount20 = smbCount20,
        steps5 = steps5,
        steps30 = steps30,
    )
}
