package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoMoreInteractions

class SyncChangeNoticeTest {

    @Test
    fun startupOnlyClearsTheOldNotice() {
        val notifications = mock<NotificationManager>()
        SyncChangeNotice(notifications).dismissLegacyNotice()
        verify(notifications).dismiss(NotificationId.NSCLIENT_SYNC_CHANGED)
        verifyNoMoreInteractions(notifications)
    }
}
