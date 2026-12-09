package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.data.configuration.Constants
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.CoreAlert
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlarmsOffTest {

    private val until = 1_800_000_000_000L

    @Test
    fun theTargetIsFivePointZeroByEitherFactor() {
        assertTrue(isAlarmsOffTt(5.0 * Constants.MMOLL_TO_MGDL))
        assertTrue(isAlarmsOffTt(90.0))
        assertFalse(isAlarmsOffTt(null))
        // A List code near 5.0 is not the AlarmsOff target
        assertFalse(isAlarmsOffTt(5.002 * Constants.MMOLL_TO_MGDL))
        assertFalse(isAlarmsOffTt(5.270 * Constants.MMOLL_TO_MGDL))
        assertFalse(isAlarmsOffTt(6.5 * Constants.MMOLL_TO_MGDL))
    }

    @Test
    fun alarmsComeBackWhenTheTargetIsGone() {
        assertTrue(alarmsOffShouldRevert(ALARMS_STATE_OFF, null))
        assertTrue(alarmsOffShouldRevert(ALARMS_STATE_OFF, 6.5 * Constants.MMOLL_TO_MGDL))
        assertFalse(alarmsOffShouldRevert(ALARMS_STATE_OFF, 5.0 * Constants.MMOLL_TO_MGDL))
        assertFalse(alarmsOffShouldRevert(ALARMS_STATE_ON, null))
        // No Alarms state at all (automation states off): nothing to turn back on
        assertFalse(alarmsOffShouldRevert("", null))
    }

    @Test
    fun pausesPumpUnreachableAndMissedReadings() {
        assertEquals(listOf(CoreAlert.PUMP_UNREACHABLE, BgAlert.STALE), kindsToPause(emptyMap(), until))
    }

    @Test
    fun aLongerPauseOfTheUserIsNotShortened() {
        val pauses = mapOf(BgAlert.STALE.id to until + 60_000L)
        assertEquals(listOf(CoreAlert.PUMP_UNREACHABLE), kindsToPause(pauses, until))
    }

    @Test
    fun resumesOnlyThePausesAlarmsOffSet() {
        val pauses = mapOf(CoreAlert.PUMP_UNREACHABLE.id to until, BgAlert.STALE.id to until + 60_000L)
        // The missed readings pause was moved by the user, so it stays
        assertEquals(listOf(CoreAlert.PUMP_UNREACHABLE), kindsToResume(pauses, until))
    }

    @Test
    fun resumesNothingWhenAlarmsOffSetNoPause() {
        val pauses = mapOf(CoreAlert.PUMP_UNREACHABLE.id to until)
        assertEquals(emptyList(), kindsToResume(pauses, 0L))
    }

    @Test
    fun theAlarmsStateIsDeclaredWithOnAsDefault() {
        val state = requiredAutomationStates.getValue(ALARMS_STATE_NAME)
        assertEquals(listOf(ALARMS_STATE_ON, ALARMS_STATE_OFF), state.values)
        assertEquals(ALARMS_STATE_ON, state.defaultValue)
    }

    @Test
    fun theButtonCodesMapToTheirActions() {
        assertEquals(RemoteToggleCode.ALARMS_OFF, remoteToggleCode(5.270 * Constants.MMOLL_TO_MGDL))
        assertEquals(RemoteToggleCode.ALARMS_ON, remoteToggleCode(5.272 * Constants.MMOLL_TO_MGDL))
    }
}
