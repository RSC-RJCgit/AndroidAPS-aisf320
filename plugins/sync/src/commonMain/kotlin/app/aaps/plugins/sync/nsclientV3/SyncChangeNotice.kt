package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import dev.zacsweers.metro.Inject

/** Clear only the old migration notice. Connection and sync errors remain visible. */
@Inject
class SyncChangeNotice(private val notificationManager: NotificationManager) {

    fun dismissLegacyNotice() {
        notificationManager.dismiss(NotificationId.NSCLIENT_SYNC_CHANGED)
    }
}
