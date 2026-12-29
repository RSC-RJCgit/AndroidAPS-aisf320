package app.aaps.ui.compose.maintenance

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.configuration.BuiltInSettingsApplier
import app.aaps.core.interfaces.configuration.BUILT_IN_SETTINGS_ON
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.builtInSettingsPromptPending
import app.aaps.core.interfaces.configuration.recordBuiltInSettingsAnswer
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.L
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.LogElement
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.maintenance.CloudDirectoryInfo
import app.aaps.core.interfaces.maintenance.CloudDirectoryManager
import app.aaps.core.interfaces.maintenance.ExportConfig
import app.aaps.core.interfaces.maintenance.ExportDestination
import app.aaps.core.interfaces.maintenance.ExportResult
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.maintenance.Maintenance
import app.aaps.core.interfaces.maintenance.PrefsFileInfo
import app.aaps.core.interfaces.overview.OverviewData
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.protection.PasswordHasher
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.OwnDatabasePlugin
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.sync.DataSyncSelectorXdrip
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface MaintenanceEvent {
    data object RecreateActivity : MaintenanceEvent
    data class CleanupResult(val result: String) : MaintenanceEvent
    data class Snackbar(val message: String) : MaintenanceEvent
    data class Error(val message: String) : MaintenanceEvent
    data class LaunchBrowser(val url: String) : MaintenanceEvent
    data object BringToForeground : MaintenanceEvent
}

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class MaintenanceViewModel(
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val l: L,
    private val maintenance: Maintenance,
    private val importExportPrefs: ImportExportPrefs,
    private val fileListProvider: PrefsFileInfo,
    private val cloudDirectoryManager: CloudDirectoryManager,
    private val activePlugin: ActivePlugin,
    private val persistenceLayer: PersistenceLayer,
    private val fabricPrivacy: FabricPrivacy,
    private val uel: UserEntryLogger,
    private val dataSyncSelectorXdrip: DataSyncSelectorXdrip,
    private val pumpSync: PumpSync,
    private val iobCobCalculator: IobCobCalculator,
    private val overviewData: OverviewData,
    private val overviewDataCache: OverviewDataCache,
    private val nsClient: NsClient,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val config: Config,
    private val passwordHasher: PasswordHasher,
    private val builtInSettingsApplier: BuiltInSettingsApplier
) : ViewModel() {

    /**
     * The dispatcher for the work this view model moves off the main thread.
     *
     * 2026-12-29: the tests drive a `StandardTestDispatcher` by hand, so work sent to the global
     * `aapsIoDispatcher` ran on a real thread and came back after `Dispatchers.resetMain()`. The
     * late return then failed in whichever test ran next. A test sets this to its own dispatcher so
     * that all the work stays on the test scheduler.
     */
    internal var ioDispatcher: CoroutineDispatcher = aapsIoDispatcher

    private val _events = MutableSharedFlow<MaintenanceEvent>()
    val events: SharedFlow<MaintenanceEvent> = _events

    // Export configuration (cloud awareness)
    private val _exportConfig = MutableStateFlow<ExportConfig?>(null)
    val exportConfig: StateFlow<ExportConfig?> = _exportConfig.asStateFlow()

    private val _isDirectoryAccessGranted = MutableStateFlow(false)
    val isDirectoryAccessGranted: StateFlow<Boolean> = _isDirectoryAccessGranted.asStateFlow()

    private val _directoryPath = MutableStateFlow<String?>(null)
    val directoryPath: StateFlow<String?> = _directoryPath.asStateFlow()

    // ----- Built-in settings (2026-11-01, per explicit request) -----

    /** One step of the "use built-in settings?" flow. Null when nothing is shown. */
    sealed interface BuiltInStep {

        data object Ask : BuiltInStep

        /** A master password is set: it is asked for before anything is overwritten */
        data class EnterPassword(val wrong: Boolean = false) : BuiltInStep

        /** No master password yet: set one now, or later */
        data class SetPassword(val mismatch: Boolean = false) : BuiltInStep

        data class Done(val written: Int) : BuiltInStep
    }

    private val _builtInStep = MutableStateFlow<BuiltInStep?>(null)
    val builtInStep: StateFlow<BuiltInStep?> = _builtInStep.asStateFlow()
    private var builtInStartupJob: Job? = null
    private val _builtInStartupOffer = MutableStateFlow(false)
    val builtInStartupOffer: StateFlow<Boolean> = _builtInStartupOffer.asStateFlow()

    init {
        refreshExportConfig()
        // Preserve evidence from installations that applied defaults before this flag existed.
        val appliedBefore = preferences.get(BooleanNonKey.BuiltInSettingsAppliedBefore) ||
            preferences.get(StringNonKey.BuiltInSettingsChoice) == BUILT_IN_SETTINGS_ON
        if (appliedBefore && !preferences.get(BooleanNonKey.BuiltInSettingsAppliedBefore)) {
            preferences.put(BooleanNonKey.BuiltInSettingsAppliedBefore, true)
        }
        if (builtInSettingsPromptPending(preferences, config)) {
            if (!importExportPrefs.isMasterPasswordSet() || appliedBefore) {
                // No password, or the built-in settings were agreed to on an earlier install (2026-11-04, per explicit
                // request): apply the preset without asking, once for this build. An earlier yes covers later builds.
                applyBuiltIn(showDone = false)
            } else {
                // Existing password and never agreed: ask, and wait for the answer. No installation-type wizard.
                preferences.put(BooleanNonKey.GeneralSetupWizardProcessed, true)
                _builtInStep.value = BuiltInStep.Ask
            }
        }
    }

    /** From Maintenance: apply the built-in settings again, or answer a question put off */
    fun openBuiltInSettings() {
        builtInStartupJob?.cancel()
        _builtInStartupOffer.value = false
        _builtInStep.value = BuiltInStep.Ask
    }

    fun answerBuiltIn(useThem: Boolean) {
        val step = _builtInStep.value
        if (useThem && step != BuiltInStep.Ask) return
        if (!useThem && step != BuiltInStep.Ask && step !is BuiltInStep.EnterPassword && step !is BuiltInStep.SetPassword) return
        builtInStartupJob?.cancel()
        _builtInStartupOffer.value = false
        if (!useThem) {
            // No: nothing changes, and the setup wizard starts as before when it never ran
            recordBuiltInSettingsAnswer(preferences, config, useBuiltIn = false)
            _builtInStep.value = null
            return
        }
        _builtInStep.value = if (importExportPrefs.isMasterPasswordSet()) BuiltInStep.EnterPassword() else BuiltInStep.SetPassword()
    }

    fun enterBuiltInPassword(password: String) {
        if (_builtInStep.value !is BuiltInStep.EnterPassword) return
        if (importExportPrefs.isMasterPasswordCorrect(password)) applyBuiltIn()
        else _builtInStep.value = BuiltInStep.EnterPassword(wrong = true)
    }

    /** Both fields must match before either the password or settings are changed. */
    fun setBuiltInPassword(password: String, again: String) {
        if (_builtInStep.value !is BuiltInStep.SetPassword) return
        if (password.isEmpty() || password != again) {
            _builtInStep.value = BuiltInStep.SetPassword(mismatch = true)
            return
        }
        preferences.put(StringKey.ProtectionMasterPassword, passwordHasher.hashPassword(password))
        applyBuiltIn()
    }

    fun dismissBuiltIn() {
        builtInStartupJob?.cancel()
        _builtInStartupOffer.value = false
        _builtInStep.value = null
    }

    private fun applyBuiltIn(showDone: Boolean = true) {
        val written = builtInSettingsApplier.apply(rh.gs(config.appName))
        aapsLogger.info(LTag.CORE, "Built-in settings applied: $written settings")
        _builtInStep.value = if (showDone) BuiltInStep.Done(written) else null
    }

    fun refreshExportConfig() {
        viewModelScope.launch {
            val (config, accessGranted, path) = withContext(ioDispatcher) {
                Triple(importExportPrefs.getExportConfig(), fileListProvider.isDirectoryAccessGranted(), fileListProvider.directoryPath())
            }
            _exportConfig.value = config
            _isDirectoryAccessGranted.value = accessGranted
            _directoryPath.value = path
        }
    }

    fun toggleSettingsLocal(enabled: Boolean) {
        importExportPrefs.setSettingsLocalEnabled(enabled)
        refreshExportConfig()
    }

    fun toggleSettingsCloud(enabled: Boolean) {
        importExportPrefs.setSettingsCloudEnabled(enabled)
        refreshExportConfig()
    }

    fun toggleLogEmail(enabled: Boolean) {
        importExportPrefs.setLogEmailEnabled(enabled)
        refreshExportConfig()
    }

    fun toggleLogCloud(enabled: Boolean) {
        importExportPrefs.setLogCloudEnabled(enabled)
        refreshExportConfig()
    }

    fun toggleCsvLocal(enabled: Boolean) {
        importExportPrefs.setCsvLocalEnabled(enabled)
        refreshExportConfig()
    }

    fun toggleCsvCloud(enabled: Boolean) {
        importExportPrefs.setCsvCloudEnabled(enabled)
        refreshExportConfig()
    }

    // Log elements for LogSettingBottomSheet
    val logElements: List<LogElement> get() = l.logElements()

    fun toggleLogElement(element: LogElement, enabled: Boolean) {
        element.enable(enabled)
    }

    fun resetLogDefaults() {
        l.resetToDefaults()
    }

    /**
     * Runs one maintenance action and makes sure the user hears about it when it does not work.
     *
     * Every button on this sheet used to swallow its own failure into the log, so a tap that did
     * nothing looked exactly like a tap that worked. Two failures are worth telling apart:
     *
     * - The platform has no answer for the action at all. iOS has no mail composer to send logs
     *   with, so [Maintenance.executeSendLogs] throws rather than pretend. That is not a fault the
     *   user can do anything about, and it deserves a plain "not ready here" instead of "error".
     * - Anything else really went wrong, and gets the generic error message.
     *
     * [NotImplementedError] is an `Error`, not an `Exception`, so the usual `catch (e: Exception)`
     * let it straight past and took the app down - which is what the send logs button did on iOS.
     * [CancellationException] is rethrown, or a screen closed mid action would report a failure.
     *
     * [onError] is for the extra reporting one action does on top of the message.
     */
    private fun maintenanceAction(
        what: String,
        onError: (Exception) -> Unit = {},
        action: suspend () -> Unit
    ) {
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotImplementedError) {
                reportFailure(what, e, CoreUiStrings.not_implemented_yet)
            } catch (e: UnsupportedOperationException) {
                reportFailure(what, e, CoreUiStrings.not_implemented_yet)
            } catch (e: Exception) {
                onError(e)
                reportFailure(what, e, CoreUiStrings.error)
            }
        }
    }

    private suspend fun reportFailure(what: String, e: Throwable, message: TextRef) {
        aapsLogger.error("Error while $what", e)
        _events.emit(MaintenanceEvent.Error(rh.gs(message)))
    }

    // Log actions

    fun sendLogs() {
        maintenanceAction("sending logs") {
            val result = withContext(ioDispatcher) {
                // The logs go once, with executeSendLogs below
                val logResult = maintenance.executeSendLogs()
                try {
                    maintenance.exportCoordinated("MANUAL", withLogs = false)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    aapsLogger.error("Additional export failed after preparing log email", error)
                }
                logResult
            }
            val message = buildResultMessage(
                result,
                localSuccess = CoreUiStrings.logs_sent,
                localFailed = CoreUiStrings.logs_send_failed
            )
            _events.emit(MaintenanceEvent.Snackbar(message))
        }
    }

    fun deleteLogs() {
        maintenanceAction("deleting logs", onError = { e -> fabricPrivacy.logException(e) }) {
            withContext(ioDispatcher) { maintenance.deleteLogs(5) }
            uel.log(Action.DELETE_LOGS, Sources.Maintenance)
            _events.emit(MaintenanceEvent.Snackbar(rh.gs(CoreUiStrings.logs_deleted)))
        }
    }

    // Database actions

    fun resetApsResults() {
        maintenanceAction("clearing aps results") {
            withContext(ioDispatcher) { persistenceLayer.clearApsResults() }
            aapsLogger.debug("Aps results cleared")
        }
        uel.log(Action.RESET_APS_RESULTS, Sources.Maintenance)
    }

    fun cleanupDatabases() {
        maintenanceAction("cleaning up databases") {
            val result = withContext(ioDispatcher) {
                persistenceLayer.cleanupDatabase(dateUtil.now() - T.days(93).msecs(), deleteTrackedChanges = true)
            }
            if (result.isNotEmpty()) {
                _events.emit(MaintenanceEvent.CleanupResult(result))
            }
            aapsLogger.info(LTag.CORE, "Cleaned up databases with result: $result")
        }
        uel.log(Action.CLEANUP_DATABASES, Sources.Maintenance)
    }

    fun resetDatabases() {
        maintenanceAction("clearing databases") {
            withContext(ioDispatcher) {
                persistenceLayer.clearDatabases()
                for (plugin in activePlugin.getSpecificPluginsListByInterface(OwnDatabasePlugin::class)) {
                    (plugin as OwnDatabasePlugin).clearAllTables()
                }
                nsClient.dataSyncSelector.resetToNextFullSync()
                dataSyncSelectorXdrip.resetToNextFullSync()
                pumpSync.connectNewPump()
                overviewDataCache.reset()
                iobCobCalculator.ads.reset()
                iobCobCalculator.clearCache()
            }
            _events.emit(MaintenanceEvent.RecreateActivity)
        }
        uel.log(Action.RESET_DATABASES, Sources.Maintenance)
    }

    // Export/Import

    fun logSelectDirectory() {
        uel.log(Action.SELECT_DIRECTORY, Sources.Maintenance)
    }

    fun emitError(message: String) {
        viewModelScope.launch {
            _events.emit(MaintenanceEvent.Error(message))
        }
    }

    fun exportCsv() {
        uel.log(Action.EXPORT_CSV, Sources.Maintenance)
        maintenanceAction("exporting csv") {
            val result = withContext(ioDispatcher) {
                maintenance.exportCoordinated("USER_ENTRIES")
                importExportPrefs.executeCsvExport()
            }
            val message = buildResultMessage(
                result,
                localSuccess = CoreUiStrings.csv_exported,
                localFailed = CoreUiStrings.csv_export_failed
            )
            _events.emit(MaintenanceEvent.Snackbar(message))
        }
    }

    // Cloud directory flow

    sealed interface CloudDirectoryState {
        data object Hidden : CloudDirectoryState
        data class Shown(val info: CloudDirectoryInfo) : CloudDirectoryState
        data object ConfirmClear : CloudDirectoryState
        data object Reauthorize : CloudDirectoryState
    }

    private val _cloudDirectoryState = MutableStateFlow<CloudDirectoryState>(CloudDirectoryState.Hidden)
    val cloudDirectoryState: StateFlow<CloudDirectoryState> = _cloudDirectoryState.asStateFlow()

    fun showCloudDirectory() {
        val info = cloudDirectoryManager.getCloudDirectoryInfo()
        _cloudDirectoryState.value = CloudDirectoryState.Shown(info)
    }

    fun dismissCloudDirectory() {
        _cloudDirectoryState.value = CloudDirectoryState.Hidden
    }

    fun connectGoogleDrive() {
        val info = cloudDirectoryManager.getCloudDirectoryInfo()
        viewModelScope.launch(ioDispatcher) {
            try {
                if (info.hasCredentials) {
                    if (cloudDirectoryManager.testConnection()) {
                        cloudDirectoryManager.setupCloudStorage()
                        refreshExportConfig()
                        _cloudDirectoryState.value = CloudDirectoryState.Hidden
                    } else {
                        _cloudDirectoryState.value = CloudDirectoryState.Reauthorize
                    }
                } else {
                    startAuthAndComplete()
                }
            } catch (e: Exception) {
                aapsLogger.error("Cloud directory connection error", e)
                _events.emit(MaintenanceEvent.Error(e.message ?: rh.gs(CoreUiStrings.error)))
                _cloudDirectoryState.value = CloudDirectoryState.Hidden
            }
        }
    }

    // Guards against re-entrant clears: the confirm dialog stays visible during the async
    // revoke network call, so a second tap must not launch another deauthorize coroutine.
    private var clearingCloud = false

    fun requestClearCloud() {
        val info = cloudDirectoryManager.getCloudDirectoryInfo()
        if (info.isCloudActive) {
            _cloudDirectoryState.value = CloudDirectoryState.ConfirmClear
        } else {
            performClearCloud()
        }
    }

    fun confirmClearCloud() {
        performClearCloud()
    }

    private fun performClearCloud() {
        if (clearingCloud) return
        clearingCloud = true
        viewModelScope.launch {
            var revoked = true
            try {
                revoked = cloudDirectoryManager.deauthorizeAndClearCloudSettings()
            } catch (e: Exception) {
                aapsLogger.error(LTag.CORE, "Failed to clear cloud settings", e)
            } finally {
                // Always dismiss the dialog and refresh, even if the revoke/clear threw.
                refreshExportConfig()
                _cloudDirectoryState.value = CloudDirectoryState.Hidden
                clearingCloud = false
            }
            if (!revoked) {
                _events.emit(MaintenanceEvent.Snackbar(rh.gs(CoreUiStrings.cloud_revoke_incomplete)))
            }
        }
    }

    fun cancelClearCloud() {
        showCloudDirectory()
    }

    fun reauthorize() {
        cloudDirectoryManager.clearCloudSettings()
        viewModelScope.launch(ioDispatcher) {
            startAuthAndComplete()
        }
    }

    private suspend fun startAuthAndComplete() {
        try {
            val authUrl = cloudDirectoryManager.startAuth()
            if (authUrl != null) {
                _cloudDirectoryState.value = CloudDirectoryState.Hidden
                _events.emit(MaintenanceEvent.LaunchBrowser(authUrl))
                val authCode = cloudDirectoryManager.waitForAuthCode()
                if (authCode != null && cloudDirectoryManager.completeAuth(authCode)) {
                    cloudDirectoryManager.setupCloudStorage()
                    cloudDirectoryManager.enableAllCloudExport()
                    refreshExportConfig()
                    _events.emit(MaintenanceEvent.BringToForeground)
                    _events.emit(MaintenanceEvent.Snackbar(rh.gs(CoreUiStrings.cloud_auth_success)))
                    _cloudDirectoryState.value = CloudDirectoryState.Hidden
                } else {
                    _events.emit(MaintenanceEvent.BringToForeground)
                    _events.emit(MaintenanceEvent.Error(rh.gs(CoreUiStrings.error)))
                    _cloudDirectoryState.value = CloudDirectoryState.Hidden
                }
            } else {
                _events.emit(MaintenanceEvent.Error(rh.gs(CoreUiStrings.error)))
            }
        } catch (e: Exception) {
            aapsLogger.error("Auth flow error", e)
            _events.emit(MaintenanceEvent.BringToForeground)
            _events.emit(MaintenanceEvent.Error(e.message ?: rh.gs(CoreUiStrings.error)))
            _cloudDirectoryState.value = CloudDirectoryState.Hidden
        }
    }

    // Compose export flow

    sealed interface ExportState {
        data object Idle : ExportState
        data object MasterPasswordMissing : ExportState
        data class ConfirmExport(
            val fileName: String,
            val destination: ExportDestination = ExportDestination.LOCAL,
            val cloudDisplayName: String? = null
        ) : ExportState

        data class AskPassword(val wrongPassword: Boolean = false) : ExportState
    }

    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

    fun startExport() {
        uel.log(Action.EXPORT_SETTINGS, Sources.Maintenance)

        if (!importExportPrefs.isMasterPasswordSet()) {
            _exportState.value = ExportState.MasterPasswordMissing
            return
        }

        val preparation = importExportPrefs.prepareExport()
        if (preparation == null) {
            viewModelScope.launch { _events.emit(MaintenanceEvent.Error(rh.gs(CoreUiStrings.error))) }
            return
        }

        val cached = preparation.cachedPassword
        if (cached != null) {
            // Cached password available — export directly
            doExport(cached)
        } else {
            // Need to show confirm + password dialogs
            _exportState.value = ExportState.ConfirmExport(
                fileName = preparation.fileName,
                destination = preparation.destination,
                cloudDisplayName = preparation.cloudDisplayName
            )
        }
    }

    fun onExportConfirmed() {
        _exportState.value = ExportState.AskPassword()
    }

    fun onExportPasswordEntered(password: String) {
        // Settings are encrypted with the master password: reject anything that doesn't match it, otherwise
        // the export (and any cached unattended-export password) would be encrypted with an arbitrary secret.
        if (!importExportPrefs.isMasterPasswordCorrect(password)) {
            // Re-show the dialog with an inline "wrong password" error — a snackbar would sit behind the dialog.
            _exportState.value = ExportState.AskPassword(wrongPassword = true)
            return
        }
        _exportState.value = ExportState.Idle
        val cached = importExportPrefs.cacheExportPassword(password)
        doExport(cached)
    }

    fun cancelExport() {
        _exportState.value = ExportState.Idle
    }

    private fun doExport(password: String) {
        viewModelScope.launch {
            val result = withContext(ioDispatcher) {
                importExportPrefs.executeExport(password)
            }
            val message = buildExportResultMessage(result)
            _events.emit(MaintenanceEvent.Snackbar(message))
        }
    }

    private fun buildExportResultMessage(result: ExportResult): String =
        buildResultMessage(result, CoreUiStrings.export_result_message_exported, CoreUiStrings.export_result_message_failed)

    private fun buildResultMessage(result: ExportResult, localSuccess: TextRef, localFailed: TextRef): String {
        val parts = mutableListOf<String>()
        result.localSuccess?.let { ok ->
            parts += if (ok) rh.gs(localSuccess) else rh.gs(localFailed)
        }
        result.cloudSuccess?.let { ok ->
            parts += if (ok) rh.gs(CoreUiStrings.export_cloud_success)
            else rh.gs(CoreUiStrings.export_cloud_failed)
        }
        return parts.joinToString("\n").ifEmpty { rh.gs(localFailed) }
    }
}
