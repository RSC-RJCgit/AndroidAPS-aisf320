package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.nssdk.localmodel.devicestatus.NSDeviceStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal data class LooperEvidence(val time: Long, val device: String, val pump: String?)

internal fun NSDeviceStatus.looperEvidence(time: Long): LooperEvidence {
    fun label(value: String?) = value?.take(100)?.map { if (it.isISOControl()) ' ' else it }
        ?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() }
    val type = (configuration?.get("pump") as? JsonPrimitive)?.contentOrNull
    return LooperEvidence(time, label(device).orEmpty(), label(type))
}

/** How long a real looper's last device status keeps a Virtual-pump master from uploading to that site (2026-10-30). */
internal const val REAL_LOOPER_HOLD_MS = 24 * 60 * 60 * 1000L

/** Why a Virtual-pump master (`APS && !PUMPDRIVERS`) restricts uploads to its main Nightscout site (2026-10-30, per explicit request). */
enum class MainSiteUploadBlock {

    /** A real looping phone uploads there, see [isRealLooperStatus]. */
    REAL_LOOPER,

    /** Not known yet: the first device-status load after a start or a site change has not finished. */
    NOT_CHECKED
}

/**
 * A device status from another phone that loops a real pump (2026-10-30, per explicit request): another AAPS
 * (`openaps://` and not [ownDevice]), Trio or Loop (`loop://`), with a pump section. A Virtual pump uploads no pump section
 * unless "upload status" is on, and then its configuration names the Virtual pump, so another Virtual master never counts.
 * Clients upload no device status.
 */
internal fun isRealLooperStatus(status: NSDeviceStatus, ownDevice: String): Boolean {
    val device = status.device ?: return false
    val looper = device == "Trio" || device.startsWith("loop://", ignoreCase = true) ||
        (device.startsWith("openaps://", ignoreCase = true) && !device.equals(ownDevice, ignoreCase = true))
    if (!looper || status.pump == null) return false
    val configuredPump = status.configuration?.get("pump")?.toString().orEmpty()
    if (configuredPump.isEmpty() && device.startsWith("openaps://", ignoreCase = true) &&
        status.pump?.extended?.get("aapsVirtualPump") == JsonPrimitive(true)
    ) return false
    return !configuredPump.contains("virtual", ignoreCase = true)
}

/** Only a successful history check can unlock writes. A live pump event or site reset
 * racing a history read invalidates the snapshot that read was going to replace. */
internal class RealLooperWatch {
    private class Snapshot(val checked: Boolean = false, val evidence: LooperEvidence? = null, val checkedAt: Long = 0L)
    private val state = MutableStateFlow(Snapshot())
    val evidence: LooperEvidence? get() = state.value.evidence
    val block: MainSiteUploadBlock?
        get() = state.value.let {
            when {
                it.evidence != null -> MainSiteUploadBlock.REAL_LOOPER
                !it.checked -> MainSiteUploadBlock.NOT_CHECKED
                else -> null
            }
        }

    fun observe(hit: LooperEvidence) {
        state.update { Snapshot(true, if ((it.evidence?.time ?: 0L) > hit.time) it.evidence else hit) }
    }

    suspend fun refresh(
        now: Long,
        limit: Int,
        read: suspend (Long) -> List<NSDeviceStatus>,
        detect: (List<NSDeviceStatus>) -> LooperEvidence?
    ): List<NSDeviceStatus> {
        val before = state.value
        val cutoff = now - REAL_LOOPER_HOLD_MS
        try {
            val recent = read(now - 7 * 60_000L)
            var hit = detect(recent)?.takeIf { it.time > cutoff }
            if (hit == null && (!before.checked || before.evidence != null || now - before.checkedAt !in 0L..420_000L)) {
                // Empty recent data alone is insufficient. Check the full day, including later pages.
                var cursor = cutoff
                while (true) {
                    val page = read(cursor)
                    hit = detect(page)?.takeIf { it.time > cutoff }
                    if (hit != null || page.size < limit) break
                    val next = page.mapNotNull { it.srvModified }.maxOrNull()
                    check(next != null && next > cursor) { "Incomplete Nightscout device history" }
                    cursor = next
                }
            }
            if (hit != null) observe(hit)
            else state.compareAndSet(before, Snapshot(true, null, now))
            return recent
        } catch (error: Exception) {
            if (before.evidence == null) state.compareAndSet(before, Snapshot())
            throw error
        }
    }
}
