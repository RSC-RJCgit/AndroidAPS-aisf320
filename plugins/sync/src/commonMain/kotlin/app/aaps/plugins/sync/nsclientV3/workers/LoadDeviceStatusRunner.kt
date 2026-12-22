package app.aaps.plugins.sync.nsclientV3.workers

import app.aaps.core.data.time.T
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.devicestatus.NSDeviceStatus

import app.aaps.core.objects.workflow.WorkOutcome

import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import app.aaps.plugins.sync.nsclientV3.data.NSDeviceStatusHandler
import dev.zacsweers.metro.Inject
import kotlin.math.max

@Inject
class LoadDeviceStatusRunner(

    private val aapsLogger: AAPSLogger,

    private val nsClientV3Plugin: NSClientV3Plugin,
    private val dateUtil: DateUtil,
    private val nsDeviceStatusHandler: NSDeviceStatusHandler,
    private val nsClientRepository: NSClientRepository,
    private val config: Config
) {

    suspend fun run(): WorkOutcome {
        val nsAndroidClient = nsClientV3Plugin.nsAndroidClient ?: return WorkOutcome.Failure("AndroidClient is null")

        try {
            // Notify plugin we loaded al missed data
            nsClientV3Plugin.initialLoadFinished = true

            if (config.AAPSCLIENT) loadAllSinceLastLoad(nsAndroidClient)
            else loadNewest(nsAndroidClient)
        } catch (error: Exception) {
            aapsLogger.error("Error: ", error)
            nsClientRepository.addLog("◄ ERROR", error.message)
            nsClientV3Plugin.lastOperationError = error.message
            return WorkOutcome.Failure(error.message ?: "error")
        }

        nsClientV3Plugin.lastOperationError = null
        return WorkOutcome.Success
    }

    /** A master needs only the newest device status. */
    private suspend fun loadNewest(nsAndroidClient: NSAndroidClient) {
        val now = dateUtil.now()
        val from = now - T.mins(7).msecs()
        val limit = NSClientV3Plugin.RECORDS_TO_LOAD
        val watch = nsClientV3Plugin.looperWatch
        val deviceStatuses = if (nsClientV3Plugin.virtualOnlyMaster) {
            check(nsClientV3Plugin.nsAndroidClient === nsAndroidClient) { "Nightscout site changed" }
            val previous = watch.block
            val recent = watch.refresh(now, limit, { nsAndroidClient.getDeviceStatusModifiedSince(it, limit) }, nsClientV3Plugin::newestRealLooper)
            if (previous != watch.block && watch === nsClientV3Plugin.looperWatch) {
                nsClientRepository.addLog("● SITE CHECK", watch.block?.name ?: "No real pump status in 24 h")
                nsClientV3Plugin.reportMainSiteUploadBlock(watch.block)
            }
            recent
        } else nsAndroidClient.getDeviceStatusModifiedSince(from, limit)
        // Only after the main site has been checked. Also runs after a missed socket event.
        nsClientV3Plugin.recoverPendingPairing(nsAndroidClient)
        aapsLogger.debug("DEVICESTATUSES: $deviceStatuses")
        if (deviceStatuses.isNotEmpty()) {
            nsClientRepository.addLog("◄ RCV", "${deviceStatuses.size} DSs from ${dateUtil.dateAndTimeAndSecondsString(from)}")
            nsDeviceStatusHandler.handleNewData(deviceStatuses.toTypedArray())
            nsClientRepository.addLog("● DONE PROCESSING DS", "")
        } else {
            nsClientRepository.addLog("◄ RCV DS END", "No data from ${dateUtil.dateAndTimeAndSecondsString(from)}")
        }
    }

    /**
     * A client works out the ISF for carbs from the master's loop results of the last 48 hours, and those
     * come with the device statuses (`IsfForCarbs`). So it loads all of them, not only the newest: 48 hours
     * on the first load after a start, then everything the server got since the last load - also what came
     * while this phone was offline. A day holds about 300, so they come in pages.
     */
    private suspend fun loadAllSinceLastLoad(nsAndroidClient: NSAndroidClient) {
        val from = max(nsClientV3Plugin.lastLoadedDeviceStatusSrvModified, dateUtil.now() - T.hours(48).msecs())
        // 2026-11-26, per explicit request: the first load after a start gives the loop phone's battery history to the
        // battery forecast as well, oldest first, once all its pages are in (see NSDeviceStatusHandler.seedUploaderBattery)
        val history = if (nsClientV3Plugin.lastLoadedDeviceStatusSrvModified == 0L) mutableListOf<NSDeviceStatus>() else null
        try {
            loadPages(nsAndroidClient, from, history)
        } finally {
            if (!history.isNullOrEmpty()) nsDeviceStatusHandler.seedUploaderBattery(history)
        }
    }

    private suspend fun loadPages(nsAndroidClient: NSAndroidClient, start: Long, history: MutableList<NSDeviceStatus>?) {
        var from = start
        while (true) {
            val deviceStatuses = nsAndroidClient.getDeviceStatusModifiedSince(from, NSClientV3Plugin.RECORDS_TO_LOAD)
            if (deviceStatuses.isEmpty() && nsClientV3Plugin.hasTrioSourceProfile()) {
                // Trio's statuses may be missing from the history. Then only the recent ones, without paging.
                val recent = nsAndroidClient.getRecentTrioDeviceStatus(dateUtil.now() - T.mins(7).msecs())
                if (recent.isNotEmpty()) {
                    nsClientRepository.addLog("◄ RCV", "${recent.size} recent Trio device statuses; history returned none")
                    nsDeviceStatusHandler.handleNewData(recent.toTypedArray())
                    nsClientRepository.addLog("● DONE PROCESSING DS", "")
                    return
                }
            }
            if (deviceStatuses.isEmpty()) {
                nsClientRepository.addLog("◄ RCV DS END", "No data from ${dateUtil.dateAndTimeAndSecondsString(from)}")
                return
            }
            nsClientRepository.addLog("◄ RCV", "${deviceStatuses.size} DSs from ${dateUtil.dateAndTimeAndSecondsString(from)}")
            nsDeviceStatusHandler.handleNewData(deviceStatuses.toTypedArray())
            history?.addAll(deviceStatuses)
            nsClientRepository.addLog("● DONE PROCESSING DS", "")
            // The next page starts after the newest change of this one. Without a newer one the server cannot
            // be asked for more, so the load ends, and the next load starts from the same point.
            val newest = deviceStatuses.mapNotNull { it.srvModified }.maxOrNull() ?: return
            if (newest <= from) return
            from = newest
            nsClientV3Plugin.lastLoadedDeviceStatusSrvModified = newest
            if (deviceStatuses.size < NSClientV3Plugin.RECORDS_TO_LOAD) return
        }
    }
}
