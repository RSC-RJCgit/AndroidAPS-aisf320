package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.CoreAlert

// AlarmsOff / AlarmsOn buttons (2026-12-10, per explicit request), as the v3 automations of the same names.

/** The values of the automation state "Alarms". */
internal const val ALARMS_STATE_NAME = "Alarms"
internal const val ALARMS_STATE_ON = "AlarmsON"
internal const val ALARMS_STATE_OFF = "AlarmsOFF"

/** AlarmsOff sets a temp target of 5.0 mmol/L for 3 hours. The alarms stay quiet while it runs. */
internal const val ALARMS_OFF_TT_MMOL = 5.0
internal const val ALARMS_OFF_MINUTES = 180

/** The app's own alert kinds AlarmsOff pauses: pump unreachable and missed BG readings. */
internal val alarmsOffPausedKinds: List<AlertKind> = listOf(CoreAlert.PUMP_UNREACHABLE, BgAlert.STALE)

/** True when the temp target [ttMgdl] is the AlarmsOff target, 5.0 mmol/L. Null is no temp target. */
internal fun isAlarmsOffTt(ttMgdl: Double?): Boolean = ttMgdl != null && ttNear(ttMgdl, ALARMS_OFF_TT_MMOL, 0.0001)

/**
 * True when the alarms are off but their temp target is gone: it ended after 3 hours, it was cancelled, or another
 * temp target replaced it. The alarms then come back on, as the v3 reversal automation did.
 */
internal fun alarmsOffShouldRevert(state: String, ttMgdl: Double?): Boolean = state == ALARMS_STATE_OFF && !isAlarmsOffTt(ttMgdl)

/**
 * The kinds AlarmsOff pauses now: each kind whose own pause, if any, ends before [until]. A longer pause the user
 * set is not shortened.
 */
internal fun kindsToPause(pauses: Map<String, Long>, until: Long): List<AlertKind> =
    alarmsOffPausedKinds.filter { (pauses[it.id] ?: 0L) < until }

/**
 * The kinds AlarmsOn resumes: only those still paused until the end that AlarmsOff set ([ourUntil]). A pause the user
 * set or moved since then is left alone. Nothing when AlarmsOff set no pause.
 */
internal fun kindsToResume(pauses: Map<String, Long>, ourUntil: Long): List<AlertKind> =
    if (ourUntil <= 0L) emptyList() else alarmsOffPausedKinds.filter { pauses[it.id] == ourUntil }
