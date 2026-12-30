package app.aaps.database.transactions

import app.aaps.database.entities.ProfileSwitch

class UpdateNsIdProfileSwitchTransaction(val profileSwitches: List<ProfileSwitch>) : Transaction<UpdateNsIdProfileSwitchTransaction.TransactionResult>() {

    /** Only the Nightscout id is written here, so no listener needs to know. */
    override val publishesChanges = false

    val result = TransactionResult()
    override suspend fun run(): TransactionResult {
        for (profileSwitch in profileSwitches) {
            val current = database.profileSwitchDao.findById(profileSwitch.id)
            if (current != null && current.interfaceIDs.nightscoutId != profileSwitch.interfaceIDs.nightscoutId) {
                current.interfaceIDs.nightscoutId = profileSwitch.interfaceIDs.nightscoutId
                database.profileSwitchDao.updateExistingEntry(current)
                result.updatedNsId.add(current)
            }
        }
        return result
    }

    class TransactionResult {

        val updatedNsId = mutableListOf<ProfileSwitch>()
    }
}