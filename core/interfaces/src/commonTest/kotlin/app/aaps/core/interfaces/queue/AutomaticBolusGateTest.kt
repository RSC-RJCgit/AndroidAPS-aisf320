package app.aaps.core.interfaces.queue

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.ICfg
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutomaticBolusGateTest {
    private val gate = AutomaticBolusGate()
    private val insulin = ICfg("test", 18_000_000L, 4_500_000L)
    private val earlier = BS(id = 1, timestamp = 1797769139181L, amount = 0.10, type = BS.Type.SMB, iCfg = insulin)
    private val smb = BS(id = 2, timestamp = 1797769321155L, amount = 0.60, type = BS.Type.SMB, iCfg = insulin)
    private val start = 1797769313291L

    @Test
    fun delayedCheckCannotReuseThe2251Calculation() {
        val cycle = gate.begin(earlier, start, false)
        gate.publish(cycle)
        assertTrue(gate.claim(cycle, earlier, smb.timestamp))
        assertNull(gate.begin(earlier, start + 9000, false))
        gate.finished(cycle, delivered = true)
        assertNull(gate.begin(earlier, start + 10000, false))
        assertFalse(gate.claim(cycle, smb, 1797769349300L))
        val fresh = gate.begin(smb, 1797769433118L, false)
        gate.publish(fresh)
        assertTrue(gate.claim(fresh, smb, 1797769434000L))
    }

    @Test
    fun anotherDeliveryOrReplacedResultInvalidatesTheRequest() {
        val old = gate.begin(earlier, start, false)
        gate.publish(old)
        assertFalse(gate.claim(old, smb, start + 10000))
        val next = gate.begin(smb, start + 11000, false)
        gate.publish(old)
        assertNull(gate.snapshot())
        gate.publish(next)
        assertFalse(gate.claim(old, earlier, start + 12000))
        assertFalse(gate.claim(next, smb, start + 12000, busy = true))
        assertFalse(gate.claim(next, smb, start + 620000))
    }

    @Test
    fun splitFirstBlocksSmbAndLateCallbackCannotReleaseAnotherRequest() {
        val split = gate.begin(null, start, false)
        gate.publish(split)
        assertTrue(gate.claim(split, null, start))
        assertFalse(gate.claim(split, null, start))
        gate.finished(split, delivered = false)
        assertFalse(gate.claim(split, null, start))
        val next = gate.begin(null, start + 1, false)
        gate.publish(next)
        assertTrue(gate.claim(next, null, start + 2))
        gate.finished(split, delivered = false)
        assertNull(gate.begin(null, start + 3, false))
    }

    @Test
    fun aHeldGateLetsGoOnceItIsTooOld() {
        // The 21 December fault: a delivered bolus whose record never looks newer than the cycle left AwaitingHistory
        // with no way out, so every later calculation was refused and no bolus could arrive to clear it.
        val cycle = gate.begin(earlier, start, false)
        gate.publish(cycle)
        assertTrue(gate.claim(cycle, earlier, start + 1000))
        gate.finished(cycle, delivered = true)
        // Still held while the state is young, with the same bolus as before the delivery
        assertNull(gate.begin(earlier, start + AutomaticBolusGate.STATE_MAX_AGE_MS, false))
        var released: String? = null
        val after = gate.begin(earlier, start + AutomaticBolusGate.STATE_MAX_AGE_MS + 1, false) { released = it }
        assertNotNull(after)
        assertEquals(AutomaticBolusGate.RELEASED, released)
    }

    @Test
    fun aRequestThatNeverGetsItsCallbackLetsGoToo() {
        // Sending is left by the pump callback alone. A callback that never comes used to shut the gate for good.
        val cycle = gate.begin(earlier, start, false)
        gate.publish(cycle)
        assertTrue(gate.claim(cycle, earlier, start + 1000))
        assertNull(gate.begin(smb, start + AutomaticBolusGate.STATE_MAX_AGE_MS, false))
        var released: String? = null
        val after = gate.begin(smb, start + AutomaticBolusGate.STATE_MAX_AGE_MS + 1, false) { released = it }
        assertNotNull(after)
        assertEquals(AutomaticBolusGate.RELEASED, released)
    }

    @Test
    fun aFreshStateStillBlocksAndReportsNothing() {
        val cycle = gate.begin(earlier, start, false)
        gate.publish(cycle)
        assertTrue(gate.claim(cycle, earlier, start + 1000))
        var released: String? = null
        assertNull(gate.begin(smb, start + 1001, false) { released = it })
        assertNull(released)
    }
}
