package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MjCycleTest {

    @Test
    fun pp50OffRecoversInTheDaytime() {
        assertEquals("1", pp50Off())
    }

    @Test
    fun pp50OffStaysClosedBelow6Mmol() {
        assertNull(pp50Off(bg = 100.0))
    }

    // 2026-12-19: block 7. 5.5 mmol is 99.1 mg/dL and a delta of 0.02 mmol per 5 minutes is 0.36 mg/dL.
    @Test
    fun pp50OffReleasesAt55InTheDeepNight() {
        assertEquals("7", pp50Off(bg = 99.1, minuteOfDay = 2 * 60, delta = 0.36, shortDelta = 0.54, longDelta = 0.54))
    }

    @Test
    fun pp50OffKeepsThe50WhenFallingAt55() {
        assertNull(pp50Off(bg = 99.1, minuteOfDay = 2 * 60, delta = -0.36, shortDelta = 0.54, longDelta = 0.54))
    }

    @Test
    fun pp50OffStaysClosedBefore2am() {
        assertNull(pp50Off(bg = 99.1, minuteOfDay = 60 + 30, delta = 0.36, shortDelta = 0.54, longDelta = 0.54))
    }

    @Test
    fun pp50OffStaysClosedAfter5am() {
        assertNull(pp50Off(bg = 99.1, minuteOfDay = 5 * 60, delta = 0.36, shortDelta = 0.54, longDelta = 0.54))
    }

    @Test
    fun moreMjHypoPathSetsMj2() {
        assertEquals("MJ2", moreMj())
    }

    @Test
    fun moreMjNoHighPathSetsMj3() {
        assertEquals("MJ3", moreMj(alarmRecent = false, noRecentHigh = true, bg = 140.0, profilePercent = 100, realLowWithin24h = true))
    }

    @Test
    fun moreMjNoHighPathNeedsARealLowInTheLastDay() {
        // 2026-10-21: before this it set MJ3 at 06:00 every day
        assertNull(moreMj(minuteOfDay = 6 * 60, alarmRecent = false, noRecentHigh = true, bg = 140.0, profilePercent = 100))
    }

    @Test
    fun moreMjNoHighPathNeedsFewSteps() {
        assertNull(moreMj(alarmRecent = false, noRecentHigh = true, bg = 140.0, profilePercent = 100, realLowWithin24h = true, steps60 = 50))
        assertNull(moreMj(alarmRecent = false, noRecentHigh = true, bg = 140.0, profilePercent = 100, realLowWithin24h = true, steps180 = 500))
        assertEquals("MJ3", moreMj(alarmRecent = false, noRecentHigh = true, bg = 140.0, profilePercent = 100, realLowWithin24h = true, steps60 = 49, steps180 = 499))
    }

    @Test
    fun moreMjHypoPathWinsWhenBothMatch() {
        assertEquals("MJ2", moreMj(noRecentHigh = true))
    }

    @Test
    fun moreMjStaysClosedBeforeSix() {
        assertNull(moreMj(minuteOfDay = 5 * 60))
    }

    @Test
    fun morningRoleStepsUpFromA() {
        assertEquals(1, morning(sourceIndex = 0, hp = 6.5, noMjRemains = true, recentBgHigh = true))
    }

    @Test
    fun morningRoleStaysClosedWithoutAPrediction() {
        assertNull(morning(sourceIndex = 0, hp = null, noMjRemains = true, recentBgHigh = true))
    }

    @Test
    fun mjRecentSwitchesLowOvernight() {
        val tune = mjRecentShouldTune(
            ready = true,
            steroidsOff = true,
            mjCycleOn = true,
            ttActive = false,
            profilePercent = 100,
            minuteOfDay = 2 * 60,
            bg = 120.0,
            delta = 0.0,
            cannulaHours = 10.0,
        )
        assertTrue(tune)
        assertTrue(mjRecentShouldSwitchLow(tune, minuteOfDay = 2 * 60, hp = null, rescueActive = false))
        assertFalse(mjRecentShouldSwitchLow(tune, minuteOfDay = 2 * 60, hp = null, rescueActive = true))
    }

    @Test
    fun mj2OldFiresInItsWindow() {
        assertTrue(mj2OldShouldFire(ready = true, mjActive = true, minuteOfDay = 2 * 60 + 30))
        assertFalse(mj3OldShouldFire(ready = true, mj2 = true, minuteOfDay = 2 * 60 + 30))
    }

    private fun pp50Off(
        bg: Double = 120.0,
        minuteOfDay: Int = 10 * 60,
        delta: Double = 0.0,
        shortDelta: Double = 0.0,
        longDelta: Double = 0.0,
    ): String? =
        pp50OffBlock(
            ready = true,
            lowBgRecent = true,
            minuteOfDay = minuteOfDay,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
            iob = 1.0,
            cob = 0.0,
            cannulaHours = 1.0,
            minutesSinceBolus = 100,
            acceWeight = 0.5,
        )

    private fun moreMj(
        minuteOfDay: Int = 12 * 60,
        alarmRecent: Boolean = true,
        noRecentHigh: Boolean = false,
        bg: Double = 90.0,
        profilePercent: Int = 50,
        realLowWithin24h: Boolean = false,
        steps60: Int = 0,
        steps180: Int = 0,
    ): String? =
        moreMjTarget(
            ready = true,
            mjOffReady = true,
            minuteOfDay = minuteOfDay,
            acceWeight = 0.05,
            steps180 = steps180,
            steps60 = steps60,
            noMjRemains = true,
            bg = bg,
            profilePercent = profilePercent,
            cob = 0.0,
            minutesSinceBolus = 300,
            alarmRecent = alarmRecent,
            iob = 0.4,
            noRecentHigh = noRecentHigh,
            realLowWithin24h = realLowWithin24h,
        )

    private fun morning(
        sourceIndex: Int,
        hp: Double?,
        noMjRemains: Boolean,
        recentBgHigh: Boolean,
    ): Int? =
        morningRoleIndex(
            ready = true,
            steroidsOff = true,
            minuteOfDay = 4 * 60,
        hp = hp,
        mjKnown = true,
        noMjRemains = noMjRemains,
            recentBgHigh = recentBgHigh,
            recentBgNormal = false,
            sourceIndex = sourceIndex,
            ladderSize = 3,
        )

    @Test
    fun aRealLowIsBgUnder3point5() {
        // 3426 Live 15 Dec: lowest BG 4.3 (the 23:52 alarm was a fall prediction): no MJ3 now
        assertFalse(moreMjLowSeen(4.3 * 18.0182))
        assertFalse(moreMjLowSeen(3.5 * 18.0182))
        assertTrue(moreMjLowSeen(3.4 * 18.0182))
        assertFalse(moreMjLowSeen(null))
    }
}
