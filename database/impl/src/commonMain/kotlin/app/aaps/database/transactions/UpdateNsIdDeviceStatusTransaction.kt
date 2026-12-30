package app.aaps.database.transactions

import app.aaps.database.entities.DeviceStatus

class UpdateNsIdDeviceStatusTransaction(private val deviceStatuses: List<DeviceStatus>) : Transaction<UpdateNsIdDeviceStatusTransaction.TransactionResult>() {

    /** Only the Nightscout id is written here, so no listener needs to know. */
    override val publishesChanges = false

    val result = TransactionResult()
    override suspend fun run(): TransactionResult {
        for (deviceStatus in deviceStatuses) {
            val current = database.deviceStatusDao.findById(deviceStatus.id)
            if (current != null && current.interfaceIDs.nightscoutId != deviceStatus.interfaceIDs.nightscoutId) {
                current.interfaceIDs.nightscoutId = deviceStatus.interfaceIDs.nightscoutId
                database.deviceStatusDao.update(current)
                result.updatedNsId.add(current)
            }
        }
        return result
    }

    class TransactionResult {

        val updatedNsId = mutableListOf<DeviceStatus>()
    }
}