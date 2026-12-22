package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.authorization.NSAuthRole
import app.aaps.core.nssdk.localmodel.authorization.NSAuthSubject
import app.aaps.core.nssdk.localmodel.devicestatus.NSDeviceStatus
import app.aaps.core.nssdk.localmodel.entry.NSMbgV3
import app.aaps.core.nssdk.localmodel.entry.NSSgvV3
import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.localmodel.treatment.CreateUpdateResponse
import app.aaps.core.nssdk.localmodel.treatment.NSTreatment
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject

/** Reads pass through. Only glucose writes may receive an explicit exception to a pump block. */
internal class BgSiteWriteGuard(
    private val inner: NSAndroidClient,
    private val allowGlucose: () -> Boolean = { false },
    private val blocked: () -> Boolean
) : NSAndroidClient by inner {

    private fun refuseIfBlocked(glucose: Boolean = false) {
        if (blocked() && !(glucose && allowGlucose())) throw IOException("Upload to the main Nightscout site stopped")
    }

    override suspend fun createSgv(nsSgvV3: NSSgvV3): CreateUpdateResponse = refuseIfBlocked(glucose = true).let { inner.createSgv(nsSgvV3) }
    override suspend fun updateSvg(nsSgvV3: NSSgvV3): CreateUpdateResponse = refuseIfBlocked(glucose = true).let { inner.updateSvg(nsSgvV3) }
    override suspend fun createCalibration(nsMbgV3: NSMbgV3): CreateUpdateResponse = refuseIfBlocked().let { inner.createCalibration(nsMbgV3) }
    override suspend fun updateCalibration(nsMbgV3: NSMbgV3): CreateUpdateResponse = refuseIfBlocked().let { inner.updateCalibration(nsMbgV3) }
    override suspend fun createDeviceStatus(nsDeviceStatus: NSDeviceStatus): CreateUpdateResponse = refuseIfBlocked().let { inner.createDeviceStatus(nsDeviceStatus) }
    override suspend fun createProfileStore(remoteProfileStore: JsonObject): CreateUpdateResponse = refuseIfBlocked().let { inner.createProfileStore(remoteProfileStore) }
    override suspend fun createTreatment(nsTreatment: NSTreatment): CreateUpdateResponse = refuseIfBlocked().let { inner.createTreatment(nsTreatment) }
    override suspend fun updateTreatment(nsTreatment: NSTreatment): CreateUpdateResponse = refuseIfBlocked().let { inner.updateTreatment(nsTreatment) }
    override suspend fun createFood(nsFood: NSFood): CreateUpdateResponse = refuseIfBlocked().let { inner.createFood(nsFood) }
    override suspend fun updateFood(nsFood: NSFood): CreateUpdateResponse = refuseIfBlocked().let { inner.updateFood(nsFood) }
    override suspend fun createSettings(settings: JsonObject): CreateUpdateResponse = refuseIfBlocked().let { inner.createSettings(settings) }
    override suspend fun patchSettings(identifier: String, settings: JsonObject): CreateUpdateResponse = refuseIfBlocked().let { inner.patchSettings(identifier, settings) }
    override suspend fun updateSettings(identifier: String, settings: JsonObject): CreateUpdateResponse = refuseIfBlocked().let { inner.updateSettings(identifier, settings) }
    override suspend fun deleteSettings(identifier: String): CreateUpdateResponse = refuseIfBlocked().let { inner.deleteSettings(identifier) }
    override suspend fun deleteSettingsPermanent(identifier: String): CreateUpdateResponse = refuseIfBlocked().let { inner.deleteSettingsPermanent(identifier) }
    override suspend fun createAuthRole(role: NSAuthRole): NSAuthRole = refuseIfBlocked().let { inner.createAuthRole(role) }
    override suspend fun updateAuthRole(role: NSAuthRole) = refuseIfBlocked().let { inner.updateAuthRole(role) }
    override suspend fun createAuthSubject(subject: NSAuthSubject): NSAuthSubject = refuseIfBlocked().let { inner.createAuthSubject(subject) }
    override suspend fun deleteAuthSubject(id: String) = refuseIfBlocked().let { inner.deleteAuthSubject(id) }
}
