package app.aaps.core.objects.wizard

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FpuHighSlowFallTest {

    private val now = 10_000_000L
    private val mmol = 18.0182

    @Test
    fun passesTheLive29NovCase() {
        // 29 Nov Live 22:35: BG 10.0, Delta -0.07, SDelta -0.02, HP1 6.8; and 22:45: BG 9.9, Delta -0.16, SDelta -0.10
        assertTrue(fpuHighSlowFallAllows(10.0 * mmol, -0.07 * mmol, -0.02 * mmol, 6_800L, now - 60_000L, now))
        assertTrue(fpuHighSlowFallAllows(9.9 * mmol, -0.16 * mmol, -0.10 * mmol, 6_800L, now, now))
    }

    @Test
    fun blocksTheFasterFallEarlierThatNight() {
        // 29 Nov Live 21:50: BG 9.4, Delta -0.41, SDelta -0.34, HP1 5.5
        assertFalse(fpuHighSlowFallAllows(9.4 * mmol, -0.41 * mmol, -0.34 * mmol, 5_500L, now, now))
        assertFalse(fpuHighSlowFallAllows(9.4 * mmol, -0.41 * mmol, -0.10 * mmol, 8_000L, now, now))
        assertFalse(fpuHighSlowFallAllows(9.4 * mmol, -0.10 * mmol, -0.21 * mmol, 8_000L, now, now))
    }

    @Test
    fun needsBgOverEightAndHp1SixOrMore() {
        assertFalse(fpuHighSlowFallAllows(8.0 * mmol - 0.1, -0.1 * mmol, -0.1 * mmol, 8_000L, now, now))
        assertTrue(fpuHighSlowFallAllows(8.01 * mmol, -0.1 * mmol, -0.1 * mmol, 6_000L, now, now))
        assertFalse(fpuHighSlowFallAllows(10.0 * mmol, -0.1 * mmol, -0.1 * mmol, 5_999L, now, now))
    }

    @Test
    fun needsFreshHp1AndAllValues() {
        assertFalse(fpuHighSlowFallAllows(10.0 * mmol, -0.1 * mmol, -0.1 * mmol, 8_000L, 0L, now))
        assertFalse(fpuHighSlowFallAllows(10.0 * mmol, -0.1 * mmol, -0.1 * mmol, 8_000L, now - 300_001L, now))
        assertFalse(fpuHighSlowFallAllows(10.0 * mmol, -0.1 * mmol, -0.1 * mmol, 8_000L, now + 1L, now))
        assertFalse(fpuHighSlowFallAllows(null, -0.1 * mmol, -0.1 * mmol, 8_000L, now, now))
        assertFalse(fpuHighSlowFallAllows(10.0 * mmol, null, -0.1 * mmol, 8_000L, now, now))
        assertFalse(fpuHighSlowFallAllows(10.0 * mmol, -0.1 * mmol, null, 8_000L, now, now))
    }

    @Test
    fun capWaiverOnlyWhenNotFalling() {
        assertTrue(fpuCapWaiverAllowed(0.0, 0.0))
        assertTrue(fpuCapWaiverAllowed(0.5, 0.3))
        assertTrue(fpuCapWaiverAllowed(-0.01, 0.3))  // noise, not a fall (2026-12-18)
        assertTrue(fpuCapWaiverAllowed(0.3, -1.7))
        assertFalse(fpuCapWaiverAllowed(-1.8, 0.3))  // -0.10 mmol per 5 min or lower: the cap stays
        assertFalse(fpuCapWaiverAllowed(0.3, -1.8))
        assertFalse(fpuCapWaiverAllowed(null, 0.3))
    }
}
