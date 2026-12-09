package app.aaps.core.interfaces.alerts

interface LocalAlertUtils {

    /**
     * Check for unreachable pump (there was no connection with pump for some time).
     * Raise alarm if needed.
     * Overview notification with sound, Therapy event, SMS
     */
    fun checkPumpUnreachableAlarm(lastConnection: Long, isStatusOutdated: Boolean, isDisconnected: Boolean)

    /**
     * Preset next alarm at least 5 min after start of app
     * Call only at startup!
     */
    fun preSnoozeAlarms()

    /**
     * Shortens alarm times in case of setting changes or future data
     */
    fun shortenSnoozeInterval()

    /**
     * Report pump status has been read.
     * Shifts threshold for next alarm to now + preset_interval
     */
    suspend fun reportPumpStatusRead()

    // The missed BG readings alarm is a BG alarm now, a booked alert (`BgAlarms`, `_docs/ALARMS.md` step 2b).

    /**
     * SMS for missed BG readings, on the master only. Called by the keep-alive timer, because without readings no
     * BG event comes to run it. Sends when the last reading is older than the missed readings time, then again after
     * the same time while readings are still missing. A new reading makes the next gap send at once.
     *
     * @param lastBgTimestamp time of the last BG reading, null when there is none
     */
    fun checkStaleDataSms(lastBgTimestamp: Long?)
}