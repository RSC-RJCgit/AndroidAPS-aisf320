package app.aaps.ui.compose.quickLaunch

import app.aaps.core.data.configuration.Constants
import kotlin.math.abs

// AlarmsOff / AlarmsOn buttons (2026-12-10, per explicit request), as the v3 automations. The plugin side is in
// plugins/aps `AlarmsOff.kt`; the state names and the 5.0 target must match it.

/** The automation state the buttons follow, and its value while the alarms are off. */
internal const val ALARMS_STATE = "Alarms"
private const val ALARMS_STATE_OFF = "AlarmsOFF"

private const val ALARMS_TT_MMOL = 5.0
private const val TOLERANCE_MMOL = 0.0001

/** The temp target [ttMgdl] is 5.0 mmol/L, by either conversion factor the app has used. Null is no temp target. */
internal fun isAlarmsTt(ttMgdl: Double?): Boolean =
    ttMgdl != null && listOf(Constants.MMOLL_TO_MGDL, 18.0).any { abs(ttMgdl - ALARMS_TT_MMOL * it) <= TOLERANCE_MMOL * it }

/**
 * The button to show, if any. AlarmsOff while the alarms are on and there is no temp target or one that is not 5.0.
 * AlarmsOn while the alarms are off and the 5.0 target runs. Neither while the alarms are off and the target is gone:
 * the plugin turns them back on at its next run.
 */
internal fun alarmsCodedActions(alarmsState: String, ttMgdl: Double?): List<QuickLaunchAction.CodedAction> {
    val off = alarmsState == ALARMS_STATE_OFF
    val tt5 = isAlarmsTt(ttMgdl)
    return when {
        !off && !tt5 -> listOf(QuickLaunchAction.AlarmsOff)
        off && tt5   -> listOf(QuickLaunchAction.AlarmsOn)
        else         -> emptyList()
    }
}
