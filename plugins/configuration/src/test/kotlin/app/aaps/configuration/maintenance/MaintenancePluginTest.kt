package app.aaps.configuration.maintenance

import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.LoggerUtils
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.maintenance.FileListProvider
import app.aaps.core.interfaces.nsclient.NSSettingsStatus
import app.aaps.plugins.configuration.maintenance.MaintenancePlugin
import app.aaps.plugins.configuration.maintenance.cloud.CloudStorageManager
import app.aaps.plugins.configuration.maintenance.cloud.ExportOptionsDialog
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.ui.dialogs.AutoIsfHistoryExporter
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.whenever

class MaintenancePluginTest : TestBaseWithProfile() {

    @Mock lateinit var nsSettingsStatus: NSSettingsStatus
    @Mock lateinit var loggerUtils: LoggerUtils
    @Mock lateinit var fileListProvider: FileListProvider
    @Mock lateinit var uel: UserEntryLogger
    @Mock lateinit var cloudStorageManager: CloudStorageManager
    @Mock lateinit var exportOptionsDialog: ExportOptionsDialog
    @Mock lateinit var autoIsfHistoryExporter: AutoIsfHistoryExporter
    @Mock lateinit var persistenceLayer: PersistenceLayer

    private lateinit var sut: MaintenancePlugin

    @BeforeEach
    fun mock() {
        sut = MaintenancePlugin(context, rh, preferences, nsSettingsStatus, aapsLogger, config, fileListProvider, loggerUtils, uel, cloudStorageManager, exportOptionsDialog, autoIsfHistoryExporter, persistenceLayer)
        whenever(loggerUtils.suffix).thenReturn(".log.zip")
        whenever(loggerUtils.logDirectory).thenReturn("src/test/assets/logger")
        whenever(loggerUtils.appSpecificLogDirectory).thenReturn("src/test/assets/logger")
        // getLogFiles() reads the list through findSourceLogFiles() now (it searches both log folders),
        // so the fixture directory is handed over here, newest first, as that method returns it
        whenever(loggerUtils.findSourceLogFiles()).thenReturn(
            listOf(
                File("src/test/assets/logger/AndroidAPS.log"),
                File("src/test/assets/logger/AndroidAPS.2018-01-03_01-01-00.1.zip"),
                File("src/test/assets/logger/AndroidAPS.2018-01-02_01-01-00.1.zip"),
                File("src/test/assets/logger/AndroidAPS.2018-01-01_01-01-00.1.zip")
            )
        )
        // Unknown solution after scoped access
        //whenever(fileListProvider.ensureTempDirExists()).thenReturn(File("src/test/assets/logger"))
    }

    @Test fun logFilesTest() {
        var logs = sut.getLogFiles(2)
        assertThat(logs.map { it.name }).containsExactly(
            "AndroidAPS.log",
            "AndroidAPS.2018-01-03_01-01-00.1.zip",
        ).inOrder()
        logs = sut.getLogFiles(10)
        assertThat(logs).hasSize(4)
    }

    // Unknown solution after scoped access
    // @Test
    // fun zipLogsTest() {
    //     val logs = sut.getLogFiles(2)
    //     val name = "AndroidAPS.log.zip"
    //     var zipFile = File("build/$name")
    //     zipFile = sut.zipLogs(zipFile, logs)
    //     assertThat(zipFile.exists()).isTrue()
    //     assertThat(zipFile.isFile).isTrue()
    // }

    @Test
    fun preferenceScreenTest() {
        val screen = preferenceManager.createPreferenceScreen(context)
        sut.addPreferenceScreen(preferenceManager, screen, context, null)
        assertThat(screen.preferenceCount).isGreaterThan(0)
    }
}
