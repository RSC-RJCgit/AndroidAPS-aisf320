package app.aaps.ui.compose.overview.chips

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.ProfileRoleSynchronizer
import app.aaps.core.data.model.AIV
import app.aaps.core.data.model.BS
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.aps.slowAbsorptionWarning
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.watchOnlyClient
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.observeChanges
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.maintenance.Maintenance
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.graph.GraphConfig
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.overview.graph.SeriesType
import app.aaps.core.interfaces.overview.graph.TbrDisplayData
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.ui.compose.overview.graphs.GraphConfigRepositoryImpl
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.overview.SensitivityOverview
import app.aaps.core.interfaces.overview.graph.autoIsfListsFor
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventAutoIsfDirectTtCode
import app.aaps.core.interfaces.rx.events.EventCalibrationChanged
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.data.time.AppTimeZone
import app.aaps.core.objects.autoisf.AUTO_ISF_HISTORY_WINDOW_MS
import app.aaps.core.objects.autoisf.AutoIsfHistoryRow
import app.aaps.core.objects.autoisf.AutoIsfListSettings
import app.aaps.core.objects.autoisf.LIST3_FIRST_NUMBER
import app.aaps.core.objects.autoisf.LOCAL_ANYDESK_LOOP_PHONE_SMS
import app.aaps.core.objects.autoisf.LOCAL_ANYDESK_THIS_PHONE
import app.aaps.core.objects.autoisf.LOCAL_GRAPH5_BGL_ONLY_OFF
import app.aaps.core.objects.autoisf.LOCAL_GRAPH5_BGL_ONLY_ON
import app.aaps.core.objects.autoisf.LOCAL_QUICK_LAUNCH_LARGE
import app.aaps.core.objects.autoisf.LOCAL_QUICK_LAUNCH_NORMAL
import app.aaps.core.objects.autoisf.LOCAL_GRAPH5_OFF
import app.aaps.core.objects.autoisf.LOCAL_GRAPH5_ON
import app.aaps.core.objects.autoisf.LOCAL_UKF_CALIBRATION_OFF
import app.aaps.core.objects.autoisf.LOCAL_UKF_CALIBRATION_ON
import app.aaps.core.objects.autoisf.LOCAL_UKF_LINE_OFF
import app.aaps.core.objects.autoisf.LOCAL_UKF_LINE_ON
import app.aaps.core.objects.autoisf.List1Row
import app.aaps.core.objects.autoisf.numberedListRows
import app.aaps.core.objects.autoisf.loadAutoIsfHistoryRows
import app.aaps.core.objects.extensions.round
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.ui.CoreUiStrings
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.quickLaunch.ALARMS_STATE
import app.aaps.ui.compose.quickLaunch.QuickLaunchAction
import app.aaps.ui.compose.quickLaunch.alarmsCodedActions
import app.aaps.core.ui.extensions.toStringShort
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** List 3 rows carried out on this phone's own display on a Client, instead of being relayed to the loop phone as a coded TT. */
const val LOCAL_CLEAN_GRAPH = -42.0
const val LOCAL_GRAPH_RESET = -43.0

data class CodedProfileRole(
    val title: String,
    val key: StringKey,
    val optional: Boolean,
    val blockSteroidName: Boolean,
)

@Stable
@AssistedInject
class ChipsViewModel(
    @Assisted private val cache: OverviewDataCache,
    private val iobCobCalculator: IobCobCalculator,
    private val loop: Loop,
    private val config: Config,
    private val persistenceLayer: PersistenceLayer,
    private val constraintChecker: ConstraintsChecker,
    private val profileFunction: ProfileFunction,
    private val profileRepository: ProfileRepository,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val profileUtil: ProfileUtil,
    private val activePlugin: ActivePlugin,
    private val rh: TextResolver,
    private val decimalFormatter: DecimalFormatter,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val rxBus: RxBus,
    private val maintenance: Maintenance,
    private val sensitivityOverview: SensitivityOverview,
) : ViewModel() {

    @AssistedFactory
    interface Factory {

        fun create(cache: OverviewDataCache): ChipsViewModel
    }

    private val iobCobTicker = flow {
        while (true) {
            emit(Unit)
            delay(150_000L) // 2.5 minutes
        }
    }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    /**
     * On a client, the master's own IOB from its newest loop result (2026-11-08, per explicit request). A client does not
     * loop: its own sum from the synced doses uses its own insulin and profile, and can differ from what the master
     * doses with. Null on a master, or when the master's result is missing or older than [MASTER_IOB_MAX_AGE_MS], so the
     * client's own sum is shown instead of a stale number.
     */
    private fun masterIob(): Double? {
        if (!config.AAPSCLIENT) return null
        val data = processedDeviceStatusData.openAPSData
        val iob = data.suggested?.IOB?.takeIf { it.isFinite() } ?: return null
        if (dateUtil.now() - data.clockSuggested > MASTER_IOB_MAX_AGE_MS) return null
        return iob
    }

    val iobUiState: StateFlow<IobUiState> = combine(iobCobTicker, cache.iobGraphFlow, cache.tbrFlow) { _, _, tbr ->
        val bolusIob = iobCobCalculator.calculateIobFromBolus().round()
        val basalIob = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()
        val total = masterIob() ?: (bolusIob.iob + basalIob.basaliob)
        IobUiState(
            // No "U" after the number (2026-12-05, per explicit request)
            text = decimalFormatter.to2Decimal(total),
            iobTotal = total,
            direction = iobDirection(tbr)
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = IobUiState()
    )

    /**
     * The direction for the IOB chip (2026-12-14, per explicit request, as upstream's insulin-now chip): the last loop run
     * (this phone's on a master, the master's from Nightscout on a client), its SMB, and the temp basal running now.
     */
    private suspend fun iobDirection(tbr: TbrDisplayData?): InsulinDirection {
        val now = dateUtil.now()
        val run = lastLoopRun(now)
        val smbGiven = run != null && persistenceLayer.getNewestBolusOfType(BS.Type.SMB)
            ?.let { it.amount > 0.0 && it.timestamp >= run.at - SMB_CLOCK_SLACK_MS } == true
        val tbrRunning = tbr != null && tbr.state != TbrState.NONE && (tbr.duration <= 0L || now < tbr.timestamp + tbr.duration)
        return insulinDirection(insulinReq = run?.insulinReq, smbGiven = smbGiven, tbr = if (tbrRunning) tbr.state else TbrState.NONE)
    }

    private fun lastLoopRun(now: Long): LoopRunInfo? {
        val run = when {
            config.APS        -> loop.lastRun?.let { LoopRunInfo(at = it.lastAPSRun, insulinReq = (it.request?.rawData() as? RT)?.insulinReq) }
            config.AAPSCLIENT -> processedDeviceStatusData.openAPSData.let { data -> data.suggested?.let { LoopRunInfo(at = data.clockSuggested, insulinReq = it.insulinReq) } }
            else              -> null
        }
        return run?.takeIf { now - it.at <= LOOP_RESULT_VALID_MS }
    }

    val cobUiState: StateFlow<CobUiState> = iobCobTicker.combine(cache.cobGraphFlow) { _, _ ->
        val cobInfo = iobCobCalculator.getCobInfo("ChipsViewModel COB")
        // No "g" after the number (2026-12-05, per explicit request); future carbs still in brackets
        var cobText = cobInfo.displayCob?.let { cob ->
            decimalFormatter.to0Decimal(cob) + if (cobInfo.futureCarbs > 0) "(" + decimalFormatter.to0Decimal(cobInfo.futureCarbs) + ")" else ""
        } ?: rh.gs(CoreUiStrings.value_unavailable_short)
        var carbsReq = 0

        val constraintsProcessed = loop.lastRun?.constraintsProcessed
        val lastRun = loop.lastRun
        if (config.APS && constraintsProcessed != null && lastRun != null) {
            if (constraintsProcessed.carbsReq > 0) {
                val lastCarbsTime = persistenceLayer.getNewestCarbs()?.timestamp ?: 0L
                if (lastCarbsTime < lastRun.lastAPSRun) {
                    cobText = rh.gs(CoreUiStrings.value_with_unit, cobText, rh.gs(CoreUiStrings.value_with_unit, constraintsProcessed.carbsReq.toString(), rh.gs(CoreUiStrings.required)))
                }
                carbsReq = constraintsProcessed.carbsReq
            }
        }

        // The rule of the bolus wizard's warning, so the two agree. Not at 0 g: then there is nothing to be too high.
        val slowAbsorption = (cobInfo.displayCob ?: 0.0) > 0.0 && iobCobCalculator.ads.slowAbsorptionWarning() != null

        CobUiState(text = cobText, carbsReq = carbsReq, cobValue = cobInfo.displayCob ?: 0.0, slowAbsorption = slowAbsorption)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CobUiState()
    )

    val availableCodedActions: StateFlow<List<QuickLaunchAction.CodedAction>> = combine(
        iobCobTicker.combine(cache.iobGraphFlow) { _, _ -> Unit },
        preferences.observe(StringNonKey.AutomationCurrentStates),
        preferences.observe(BooleanKey.AutomationStatesEnabled),
        persistenceLayer.observeChanges<TT>().map { Unit }.onStart { emit(Unit) },
    ) { _, _, _, _ ->
        buildCodedActions()
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // The IOB graph is published before the loop runs in the same calculation chain, so on its
    // own it would show the previous loop's ratio and variable ISF. Predictions are published
    // right after the loop ran on the master, and right after a device status came in on a
    // client, so they carry the fresh values on both sides.
    val sensitivityUiState: StateFlow<SensitivityUiState> = combine(iobCobTicker, cache.iobGraphFlow, cache.predictionsFlow) { _, _, _ ->
        buildSensitivityUiState()
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SensitivityUiState()
    )

    private suspend fun buildSensitivityUiState(): SensitivityUiState {
        // Worked out in one place for the chip, its dialog and the watch - see SensitivityOverview
        val data = sensitivityOverview.build()
        return SensitivityUiState(
            asText = data.asText,
            isfFrom = data.isfFrom,
            isfTo = data.isfTo,
            isfStep = data.isfStep,
            dialogText = data.lines.joinToString("\n"),
            ratio = data.ratio,
            isEnabled = data.isEnabled,
            hasData = data.hasData,
            autoIsfHistory = activePlugin.activeAPS?.algorithm == APSResult.Algorithm.AUTO_ISF
                || config.AAPSCLIENT
                || persistenceLayer.getAutoIsfValuesFromTimeToTime(
                    dateUtil.now() - AUTO_ISF_HISTORY_WINDOW_MS,
                    dateUtil.now()
                ).isNotEmpty()
        )
    }

    /**
     * The AutoISF split of the newest loop run (2026-11-15, per explicit request): a tap on AIV in the oAPS row shows
     * it, a long press opens the table. Read from the newest AIV row, so a client shows the master's mirrored values.
     */
    var autoIsfSplitOpen by mutableStateOf(false)
        private set
    var autoIsfSplit by mutableStateOf<AIV?>(null)
        private set

    fun openAutoIsfSplit() {
        viewModelScope.launch {
            val now = dateUtil.now()
            autoIsfSplit = persistenceLayer.getAutoIsfValuesFromTimeToTime(now - 30 * 60_000L, now).maxByOrNull { it.timestamp }
            autoIsfSplitOpen = true
        }
    }

    fun closeAutoIsfSplit() {
        autoIsfSplitOpen = false
    }

    var autoIsfHistoryOpen by mutableStateOf(false)
        private set
    var autoIsfHistoryRows by mutableStateOf<List<AutoIsfHistoryRow>>(emptyList())
        private set

    /** Opens the history table. Kept here so turning the phone does not close it. */
    var autoIsfHistoryEndTime by mutableStateOf(0L)
        private set
    private var autoIsfHistoryJob: Job? = null

    @OptIn(FlowPreview::class)
    fun openAutoIsfHistory(endTime: Long? = null) {
        autoIsfHistoryJob?.cancel()
        val selectedEnd = endTime?.coerceAtMost(dateUtil.now())
        autoIsfHistoryJob = viewModelScope.launch {
            var firstLoad = true
            merge(
                persistenceLayer.observeAutoIsfHistoryChanges(),
                persistenceLayer.observeChanges<TE>().map { Unit },
                preferences.observe(StringNonKey.CarePortalNoteSmsTexts).map { Unit }
            ).onStart { emit(Unit) }.debounce(200L).collect {
                val end = selectedEnd ?: dateUtil.now()
                autoIsfHistoryRows = loadAutoIsfHistory(end)
                autoIsfHistoryEndTime = end
                autoIsfHistoryOpen = true
                // Export once on opening the live table, without holding up later updates.
                if (firstLoad && selectedEnd == null) launch { runCatching { maintenance.exportCoordinated("ISF_LONG_PRESS") } }
                firstLoad = false
            }
        }
    }

    fun closeAutoIsfHistory() {
        autoIsfHistoryJob?.cancel()
        autoIsfHistoryOpen = false
    }

    /** Rows for the history table, newest first. Glucose and deltas are in the user's units. */
    suspend fun loadAutoIsfHistory(endTime: Long = dateUtil.now()): List<AutoIsfHistoryRow> =
        loadAutoIsfHistoryRows(
            endTime, persistenceLayer, profileFunction, profileUtil, dateUtil, decimalFormatter, config, preferences, activePlugin,
            includeFullNotes = true, includeScreenColumns = true, iobCobCalculator = iobCobCalculator
        )

    var list1Open by mutableStateOf(false)
        private set
    var list1Generation by mutableIntStateOf(0)
        private set

    var insulinPeakText by mutableStateOf("--")
        private set

    fun openList1() {
        list1Open = true
        viewModelScope.launch { refreshInsulinPeak() }
    }

    // Name of the running profile without modifiers, read when List 1 opens for the "Tier now" row.
    private var runningProfileForTier = ""

    private suspend fun refreshInsulinPeak() {
        insulinPeakText = profileFunction.getRunningOrRequestedICfg()?.peak?.toString() ?: "--"
        runningProfileForTier = profileFunction.getOriginalProfileName()
        list1Generation++
    }

    fun closeList1() {
        list1Open = false
    }

    // Fork (2026-11-25): the tier chip beside the profile chip (TierChip.kt), and the coded roles list its tap opens.
    var tierChipText by mutableStateOf("")
        private set
    var codedRolesOpen by mutableStateOf(false)
        private set

    // 2026-12-06, per explicit request: while the profile is still loading (no name yet) the last label stays, so the chip
    // does not blink out
    fun refreshTierChip() {
        viewModelScope.launch {
            val running = profileFunction.getOriginalProfileName()
            if (running.isBlank()) return@launch
            // Anything but a plain 100% means a reduction is standing. EPS carries no originalDuration here (a timed
            // switch is a separate PS), and a timed 100% is not a reduction anyway, so these two say it.
            val reductionRuns = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value?.let {
                it.originalPercentage != 100 || it.originalTimeshift != 0L
            } == true
            // The suffix hangs off a tier, never alone: with no tier the chip stays hidden, as it was before, rather
            // than appearing as a bare "-B" on a setup whose roles name no tier profile.
            val baseTier = tierChipLabel(running) { preferences.get(it) }
            tierChipText = if (baseTier.isEmpty()) "" else
                baseTier + restoreTierSuffix(running, reductionRuns) { preferences.get(it) }
        }
    }

    // 2026-12-06, per explicit request: a role change (by hand, an automation or a client taking the loop phone's roles)
    // updates the chip at once
    init {
        viewModelScope.launch {
            @OptIn(FlowPreview::class)
            merge(*tierChipRoleKeys.map { preferences.observe(it) }.toTypedArray()).debounce(300L).collect { refreshTierChip() }
        }
    }

    /**
     * The reversion tier, for List 3 and the coded profile list to show (2026-12-25, per explicit request): where the
     * roles go back to when the rules holding them let go. Not the current tier, which the profile line already shows.
     *
     * Read from the loop, not from preferences, so the UI does not repeat the rules. A client has none of the saved
     * state, so it stays empty there and the row is left out; a client reads the loop phone's answer off the pill.
     */
    var reversionTierText by mutableStateOf("")
        private set

    fun refreshReversionTier() {
        viewModelScope.launch {
            reversionTierText = (activePlugin.activeAPS as? ProfileRoleSynchronizer)?.roleReversionText().orEmpty()
        }
    }

    fun openCodedRoles() {
        refreshReversionTier()
        codedRolesOpen = true
    }

    fun closeCodedRoles() {
        codedRolesOpen = false
        refreshTierChip()
    }

    var list2Open by mutableStateOf(false)
        private set
    var list2Generation by mutableIntStateOf(0)
        private set

    fun openList2() {
        if (!autoIsfLists()) return
        list2Open = true
    }

    // The AutoISF lists fit the loop: this phone's own loop, or the master's last loop result on a client (2026-10-19,
    // per explicit request). On AMA or SMB the codes would change AutoISF settings that loop does not use.
    private fun autoIsfLists(): Boolean =
        autoIsfListsFor(if (config.AAPSCLIENT) processedDeviceStatusData.getAPSResult()?.algorithm else activePlugin.activeAPS?.algorithm)

    fun closeList2() {
        list2Open = false
    }

    // List 3 (2026-10-10, per explicit request): opened by a double-tap on the ISF chip. One row so far, Clean graph, no text. Like Lists 1
    // and 2: a client relays the coded TT (and note) to the loop phone, the loop phone and the virtual phone apply it on this phone.
    var list3Open by mutableStateOf(false)
        private set

    fun openList3() {
        refreshReversionTier()
        // On a loop phone that runs AMA or SMB nothing is left in List 3
        if (list3Rows().isEmpty()) return
        list3Open = true
    }

    fun closeList3() {
        list3Open = false
    }

    // Loop phone and virtual phone: two rows, applied on this phone. Client (2026-10-10, per explicit request: it is only a display matter):
    // the same two rows for THIS phone's own display, then the same two relayed to the loop phone.
    fun list3Rows(): List<List1Row> {
        val clean = "no SMB labels or arrows, plain green line, graph text lines off (hypoprediction stays)"
        val normal = "SMB labels and arrows, line colours and the text lines on again"
        // The loop phone rows are AutoISF codes: only when the loop runs AutoISF (or is not known). The "this phone" rows
        // change only this phone's own display and stay.
        val autoIsf = autoIsfLists()
        // The reversion tier, to read only (2026-12-25, per explicit request): where the roles go back to, which can be a
        // different rung from the one in force. No row is ever left out (2026-12-26, per explicit request), so List 3 always
        // has its rows and the dialog always opens; a row that does not apply here is there to read and says why.
        val notAutoIsf = "only when the loop runs AutoISF"
        val tier = List1Row(
            "Reversion tier (view only)",
            if (config.AAPSCLIENT) "not kept on a client"
            else reversionTierText.ifEmpty { "none now - the tier in force is the one that stands" },
            0.0, null, readOnly = true
        )
        return numberedListRows(
            if (config.AAPSCLIENT) listOf(
                tier,
                List1Row("Clean graph, no text (this phone)", clean, LOCAL_CLEAN_GRAPH, null),
                List1Row("Graph back to normal (this phone)", normal, LOCAL_GRAPH_RESET, null),
                if (autoIsf) List1Row("Clean graph, no text (loop phone)", clean, 5.244, null)
                else List1Row("Clean graph, no text (loop phone)", notAutoIsf, 0.0, null, readOnly = true),
                if (autoIsf) List1Row("Graph back to normal (loop phone)", normal, 5.246, null)
                else List1Row("Graph back to normal (loop phone)", notAutoIsf, 0.0, null, readOnly = true),
            ) else listOf(
                tier,
                if (autoIsf) List1Row("Clean graph, no text", clean, 5.244, null)
                else List1Row("Clean graph, no text", notAutoIsf, 0.0, null, readOnly = true),
                if (autoIsf) List1Row("Graph back to normal", normal, 5.246, null)
                else List1Row("Graph back to normal", notAutoIsf, 0.0, null, readOnly = true),
            ),
            startAt = LIST3_FIRST_NUMBER
        )
    }

    fun applyList3(code: Double) {
        when (code) {
            LOCAL_CLEAN_GRAPH -> {
                preferences.put(BooleanNonKey.ApsAutoIsfCleanGraphRequested, true)
                preferences.put(BooleanKey.ApsAutoIsfShowGraphText, false)
            }
            LOCAL_GRAPH_RESET -> {
                preferences.put(BooleanNonKey.ApsAutoIsfGraphResetRequested, true)
                preferences.put(BooleanKey.ApsAutoIsfShowGraphText, true)
            }
            else              -> applyList1(code)
        }
    }

    // KMP client relay (2026-10-08, per explicit request): a client has no AutoISF loop of its own, so a List 1 or List 2 tap
    // used to do nothing at all (the plugin's handler returns for a client). Now it sends the coded 5-minute TT to the master,
    // as the 3426 client does: the master reads it, applies the change and cancels the TT. A real TT that is already on is never
    // cancelled: the code is queued and retried every 5 minutes. The queue is shown at the top of both lists.
    /** A code waiting for a free slot, with the time it was asked for, so [dropExpiredRelayCodes] can let it go. */
    private data class PendingRelayCode(val mmol: Double, val queuedAt: Long)

    private val relayQueue = ArrayDeque<PendingRelayCode>()
    private var relayJob: Job? = null
    var queuedRelayCodes by mutableStateOf<List<Double>>(emptyList())
        private set

    private fun relayToMaster(mmol: Double) {
        relayQueue.addLast(PendingRelayCode(mmol, dateUtil.now()))
        queuedRelayCodes = relayQueue.map { it.mmol }
        if (relayJob?.isActive == true) return
        relayJob = viewModelScope.launch {
            while (relayQueue.isNotEmpty()) {
                dropExpiredRelayCodes()
                if (relayQueue.isEmpty()) break
                if (persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) != null) {
                    aapsLogger.info(LTag.CORE, "Client relay TT ${relayQueue.first().mmol} deferred 5 min; existing TT preserved")
                    delay(5 * 60_000L)
                    continue
                }
                val next = relayQueue.removeFirst()
                queuedRelayCodes = relayQueue.map { it.mmol }
                insertRelayTt(next.mmol)
                if (relayQueue.isNotEmpty()) delay(5 * 60_000L)
            }
        }
    }

    // 2027-01-01, per explicit request: a code that has waited longer than RELAY_CODE_MAX_WAIT_MS is let go, not sent late.
    // The queue used to wait for ever, so a code could reach the loop phone hours after the button was pressed, when the
    // setting it changes no longer suited the time of day. The list stops showing a code once it is dropped.
    private fun dropExpiredRelayCodes() {
        val now = dateUtil.now()
        val expired = relayQueue.filter { now - it.queuedAt > RELAY_CODE_MAX_WAIT_MS }
        if (expired.isEmpty()) return
        relayQueue.removeAll(expired.toSet())
        queuedRelayCodes = relayQueue.map { it.mmol }
        for (item in expired)
            aapsLogger.info(LTag.CORE, "Client relay TT ${item.mmol} dropped: waited over 30 min for a free slot")
    }

    private suspend fun insertRelayTt(mmol: Double) {
        // 18.0, the 3426 app's scale, not this app's Constants.MMOLL_TO_MGDL (18.01559): a 3426 master matches a code to within
        // 0.0018 mg/dL on its own scale, so a TT at 18.01559 would never be recognised there. The KMP master accepts both scales.
        val mgdl = mmol * 18.0
        val sentAt = dateUtil.now()
        persistenceLayer.insertAndCancelCurrentTemporaryTarget(
            temporaryTarget = TT(
                timestamp = sentAt,
                duration = 5 * 60_000L,
                reason = TT.Reason.CUSTOM,
                lowTarget = mgdl,
                highTarget = mgdl
            ),
            action = Action.TT,
            source = Sources.TTDialog,
            note = "TT code $mmol (KMP client list)",
            listValues = listOf(
                ValueWithUnit.TETTReason(TT.Reason.CUSTOM),
                ValueWithUnit.Mgdl(mgdl),
                ValueWithUnit.Minute(5)
            )
        )
        // The note copy (2026-10-08, per explicit request): "LC<code>@<TT start time>". The master applies whichever of the TT and this
        // note it sees first and skips the other, matching them by that time.
        val copy = "LC$mmol@$sentAt"
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE(
                timestamp = sentAt + 1,
                type = TE.Type.NOTE,
                note = copy,
                duration = 60_000L,
                glucoseUnit = profileFunction.getUnits(),
            ),
            timestamp = sentAt + 1,
            action = Action.CAREPORTAL,
            source = Sources.TTDialog,
            note = copy,
            listValues = listOf(ValueWithUnit.SimpleString(copy)),
        )
        aapsLogger.info(LTag.CORE, "Client relay TT $mmol sent to the master, with the note copy $copy")
    }

    /** "Watch only": the code was not sent. Shown once per tap. */
    private fun showWatchOnlyNotice() {
        rxBus.send(EventShowDialog.Ok(title = rh.gs(CoreUiStrings.clientcontrol_watch_only_title), message = rh.gs(CoreUiStrings.clientcontrol_watch_only_not_sent)))
    }

    /** Text for the top of the lists while codes wait for a running TT to end, or null when nothing waits. */
    fun queuedRelayText(): String? =
        if (queuedRelayCodes.isEmpty()) null
        else "Waiting for the running TT to end (retry every 5 min): " + queuedRelayCodes.joinToString(", ")

    // A read-only ("v3 style only") client sends the codes like a 3426 client does (2026-10-23, per explicit request): the coded
    // 5-minute TT and its note go to the master through Nightscout. Only when the master's last loop result is AutoISF, because
    // the coded TT is a real TT there: a master on another loop would not read the code and would loop to its odd target for
    // 5 minutes (why Apply sent nothing from 19 Oct). Unknown counts as not AutoISF here.
    private val readOnlyClient: Boolean
        get() = config.AAPSCLIENT && preferences.get(BooleanKey.NsClientReadOnlyClient)

    private fun masterRunsAutoIsf(): Boolean = processedDeviceStatusData.getAPSResult()?.algorithm == APSResult.Algorithm.AUTO_ISF

    /** True after a read-only client pressed Apply while the master's last loop result is not AutoISF: nothing was sent. */
    var notAutoIsfNotice by mutableStateOf(false)
        private set

    fun closeNotAutoIsfNotice() {
        notAutoIsfNotice = false
    }

    // List 1 / List 2 "This phone" on a Client (List 1 2026-11-05, List 2 2026-11-06, per explicit request): only the settings
    // rows in ClientLocalListCodes, which change this phone's own preference (no SMS, note or TT; no automatic settings sync
    // either way, so it stays). Every other row is relayed to the loop phone only.
    fun canApplyOnThisPhone(row: List1Row): Boolean =
        config.AAPSCLIENT && !row.readOnly && !row.pickProfiles && ClientLocalListCodes.supports(*listOfNotNull(row.downMmol, row.upMmol).toDoubleArray())

    fun applyList1OnThisPhone(mmol: Double) {
        val changed = ClientLocalListCodes.apply(preferences, mmol) ?: return
        aapsLogger.info(LTag.CORE, "List code $mmol applied on this phone only: $changed")
        list1Generation++
        list2Generation++
    }

    fun applyList1(mmol: Double) {
        // 2026-11-16, per explicit request: List 2's graph switches change this phone's display only. No relay, SMS or note.
        when (mmol) {
            LOCAL_UKF_CALIBRATION_ON, LOCAL_UKF_CALIBRATION_OFF -> {
                preferences.put(BooleanKey.Ukf1ApplyLibreCalibration, mmol == LOCAL_UKF_CALIBRATION_ON)
                rxBus.send(EventCalibrationChanged())
                list2Generation++
                return
            }
            // 2026-11-26, per explicit request: the quick-launch bar's button size, this phone only
            LOCAL_QUICK_LAUNCH_NORMAL, LOCAL_QUICK_LAUNCH_LARGE -> {
                preferences.put(BooleanNonKey.QuickLaunchLargeButtons, mmol == LOCAL_QUICK_LAUNCH_LARGE)
                list2Generation++
                return
            }
            LOCAL_GRAPH5_BGL_ONLY_ON, LOCAL_GRAPH5_BGL_ONLY_OFF -> {
                preferences.put(BooleanKey.ApsAutoIsfGraph5BglOnly, mmol == LOCAL_GRAPH5_BGL_ONLY_ON)
                list2Generation++
                return
            }
            // 2026-11-16, per explicit request: List 2 row 34 also turns Graph5 itself on or off here, as v3's Graph5 dialog
            LOCAL_GRAPH5_ON, LOCAL_GRAPH5_OFF -> {
                preferences.put(BooleanKey.ApsAutoIsfShowGraph5, mmol == LOCAL_GRAPH5_ON)
                list1Generation++
                list2Generation++
                return
            }
            // 2026-11-16, per explicit request: List 2 row 33's UKF1 line is the UKF tick of the BG graph's overlay menu. Written to
            // the graph layout setting, which the graph repository watches, so the graph and its menu follow.
            LOCAL_UKF_LINE_ON, LOCAL_UKF_LINE_OFF -> {
                val graphConfig = graphConfigNow()
                val overlays = graphConfig.bgOverlays - SeriesType.UKF_BG
                val updated = graphConfig.copy(bgOverlays = if (mmol == LOCAL_UKF_LINE_ON) overlays + SeriesType.UKF_BG else overlays)
                preferences.put(StringNonKey.ComposeGraphConfig, GraphConfigRepositoryImpl.toJson(updated))
                list2Generation++
                return
            }
            // 2026-11-16, per explicit request: AnyDesk local test. The plugin opens AnyDesk on this phone, even on a Client; no relay.
            // 2026-11-17, per explicit request: "Loop phone by SMS" is sent from this phone by the SMS plugin; no relay.
            LOCAL_ANYDESK_THIS_PHONE, LOCAL_ANYDESK_LOOP_PHONE_SMS -> {
                // 2026-12-02, per explicit request: a "Watch only" client texts nothing to the loop phone either
                if (mmol == LOCAL_ANYDESK_LOOP_PHONE_SMS && preferences.watchOnlyClient(config)) {
                    showWatchOnlyNotice()
                    return
                }
                rxBus.send(EventAutoIsfDirectTtCode(mmol))
                return
            }
        }
        // 2026-12-02, per explicit request: a "Watch only" client sends no List code (only the this-phone rows above work)
        if (preferences.watchOnlyClient(config)) {
            showWatchOnlyNotice()
            return
        }
        if (readOnlyClient && !masterRunsAutoIsf()) {
            notAutoIsfNotice = true
            return
        }
        if (config.AAPSCLIENT) relayToMaster(mmol) else rxBus.send(EventAutoIsfDirectTtCode(mmol))
        viewModelScope.launch {
            delay(400)
            refreshInsulinPeak()
            list1Generation++
            list2Generation++
        }
    }

    fun confirmCodedAction(action: QuickLaunchAction.CodedAction) {
        viewModelScope.launch {
            if (action in buildCodedActions()) applyList1(action.mmol)
        }
    }

    private suspend fun buildCodedActions(): List<QuickLaunchAction.CodedAction> {
        if (config.AAPSCLIENT) return emptyList()
        if (activePlugin.activeAPS?.algorithm != APSResult.Algorithm.AUTO_ISF) return emptyList()
        if (!preferences.get(BooleanKey.AutomationStatesEnabled)) return emptyList()
        val states = runCatching {
            Json.decodeFromString<Map<String, String>>(preferences.get(StringNonKey.AutomationCurrentStates))
        }.getOrElse { emptyMap() }
        val mj = states["MJ"].orEmpty()
        val steroids = states["Steroids"].orEmpty()
        val actions = mutableListOf<QuickLaunchAction.CodedAction>()
        val ttMgdl = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())?.lowTarget
        actions += alarmsCodedActions(states[ALARMS_STATE].orEmpty(), ttMgdl)
        when (mj) {
            "NOMJremains" -> actions += QuickLaunchAction.MjStart
            "" -> Unit
            else -> actions += QuickLaunchAction.MjRestore
        }
        if (steroids == "Steroids Off" && mj == "NOMJremains" &&
            MidnightTime.secondsFromMidnight(dateUtil.now(), AppTimeZone.current()) >= 6 * 3600
        ) actions += QuickLaunchAction.SteroidOn
        if (steroids != "SteroidsON") return actions

        // 2026-12-05, per explicit request: with "Steroids use tier C" the steroid step is the profile in Standard tier C, whichever
        // tier runs now; without it, the running profile at 100%
        val tierC = preferences.get(BooleanKey.ApsAutoIsfSteroidsUseTierC)
        val profile = profileFunction.getProfile()
        val originalPercent = (profile as? ProfileSealed.EPS)?.value?.originalPercentage ?: profile?.percentage
        if (!tierC && originalPercent != 100) return actions
        val profileName = if (tierC) preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName).trim() else profileFunction.getOriginalProfileName()
        if (profileName == preferences.get(StringKey.ApsAutoIsfSteroid110ProfileName)) {
            actions += QuickLaunchAction.Steroid130
        }
        if (mj == "NOMJremains") {
            if (profileName == preferences.get(StringKey.ApsAutoIsfSteroid130ProfileName)) {
                actions += QuickLaunchAction.Steroid150
            }
            if (profileName == preferences.get(StringKey.ApsAutoIsfSteroid150ProfileName)) {
                actions += QuickLaunchAction.Steroid190
            }
            if (profileName == preferences.get(StringKey.ApsAutoIsfSteroid190ProfileName)) {
                actions += QuickLaunchAction.Steroid250
            }
            if (profileName == preferences.get(StringKey.ApsAutoIsfSteroid250ProfileName)) {
                actions += QuickLaunchAction.Steroid300
            }
            actions += QuickLaunchAction.SteroidOff
        }
        return actions
    }

    private val listSettings = AutoIsfListSettings(preferences, decimalFormatter)

    val loopListSnapshot get() = processedDeviceStatusData.openAPSData.autoIsfListSnapshot

    val isClient get() = config.AAPSCLIENT

    fun loopListTime(timestamp: Long): String = dateUtil.dateAndTimeString(timestamp)

    fun list1Rows(): List<List1Row> =
        if (autoIsfLists()) listSettings.list1Rows(insulinPeakText, runningProfileForTier, showUkfComparison = ukfComparisonRowShown())
        else listSettings.profilePickerRows()

    // List 1 row 38 (UKFset1) on a Virtual loop phone only, as v3 (2026-11-16, per explicit request)
    private fun ukfComparisonRowShown(): Boolean =
        !config.AAPSCLIENT && activePlugin.activePump.selectedActivePump() is VirtualPump

    fun list2Rows(): List<List1Row> = listSettings.list2Rows(isClient = config.AAPSCLIENT, ukfLineOn = ukfLineOn())

    private fun ukfLineOn(): Boolean =
        SeriesType.UKF_BG in graphConfigNow().bgOverlays

    // The graph layout as the graph repository reads it; a blank or unreadable one counts as the default layout
    private fun graphConfigNow(): GraphConfig =
        preferences.get(StringNonKey.ComposeGraphConfig).takeIf { it.isNotBlank() }
            ?.let { runCatching { GraphConfigRepositoryImpl.fromJson(it) }.getOrNull() } ?: GraphConfig()

    fun profileNames(): List<String> =
        profileRepository.profile.value?.getProfileList()?.map { it.toString() } ?: emptyList()

    fun codedProfileRoles(): List<CodedProfileRole> = listOf(
        CodedProfileRole("Standard current", StringKey.ApsAutoIsfStandardProfileName, optional = false, blockSteroidName = true),
        CodedProfileRole("Low current", StringKey.ApsAutoIsfLowProfileName, optional = false, blockSteroidName = true),
        CodedProfileRole("Standard tier A", StringKey.ApsAutoIsfStandardTierAProfileName, optional = true, blockSteroidName = true),
        CodedProfileRole("Standard tier B", StringKey.ApsAutoIsfStandardTierBProfileName, optional = true, blockSteroidName = true),
        CodedProfileRole("Standard tier C", StringKey.ApsAutoIsfStandardTierCProfileName, optional = true, blockSteroidName = true),
        CodedProfileRole("Low tier A", StringKey.ApsAutoIsfLowTierAProfileName, optional = true, blockSteroidName = true),
        CodedProfileRole("Low tier B", StringKey.ApsAutoIsfLowTierBProfileName, optional = true, blockSteroidName = true),
        CodedProfileRole("Low tier C", StringKey.ApsAutoIsfLowTierCProfileName, optional = true, blockSteroidName = true),
        CodedProfileRole("Steroid 100", StringKey.ApsAutoIsfSteroid100ProfileName, optional = false, blockSteroidName = false),
        CodedProfileRole("Steroid 110", StringKey.ApsAutoIsfSteroid110ProfileName, optional = false, blockSteroidName = false),
        CodedProfileRole("Steroid 130", StringKey.ApsAutoIsfSteroid130ProfileName, optional = false, blockSteroidName = false),
        CodedProfileRole("Steroid 150", StringKey.ApsAutoIsfSteroid150ProfileName, optional = false, blockSteroidName = false),
        CodedProfileRole("Steroid 190", StringKey.ApsAutoIsfSteroid190ProfileName, optional = false, blockSteroidName = false),
        CodedProfileRole("Steroid 250", StringKey.ApsAutoIsfSteroid250ProfileName, optional = false, blockSteroidName = false),
        CodedProfileRole("Steroid 300", StringKey.ApsAutoIsfSteroid300ProfileName, optional = true, blockSteroidName = false),
    )

    fun codedRoleValue(role: CodedProfileRole): String = preferences.get(role.key)

    // Returns a short reason when the name is refused. Empty means it was saved.
    fun setCodedRole(role: CodedProfileRole, name: String): String {
        if (role.blockSteroidName && (name.contains("steroid", ignoreCase = true) || name.contains("%"))) {
            return "That name belongs on a steroid role."
        }
        // 2026-10-08, per explicit request: a client never changes a setting on its own phone, only on Live. It sends the same
        // "SetRole <key>=<profile>" CarePortal note the 3426 client sends; the master applies it and writes RoleSet. Nothing is
        // written here until Live's value comes back through the settings it publishes.
        if (config.AAPSCLIENT) {
            // 2026-12-02, per explicit request: a "Watch only" client sends no SetRole note
            if (preferences.watchOnlyClient(config)) return rh.gs(CoreUiStrings.clientcontrol_watch_only_not_sent)
            // The SetRole note is a command to the master as well: a read-only client sends it only to an AutoISF master
            if (readOnlyClient && !masterRunsAutoIsf()) {
                notAutoIsfNotice = true
                return ""
            }
            viewModelScope.launch { sendSetRoleNote(role.key, name) }
            return ""
        }
        if (role.key == StringKey.ApsAutoIsfStandardProfileName || role.key == StringKey.ApsAutoIsfLowProfileName) {
            (activePlugin.activeAPS as? ProfileRoleSynchronizer)?.alignEffectiveProfileRoles(name)
        }
        preferences.put(role.key, name)
        list1Generation++
        return ""
    }

    private suspend fun sendSetRoleNote(key: StringKey, name: String) {
        val ts = dateUtil.now()
        val text = "SetRole ${key.key}=$name"
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE(
                timestamp = ts,
                type = TE.Type.NOTE,
                note = text,
                duration = 60_000L,
                glucoseUnit = profileFunction.getUnits(),
            ),
            timestamp = ts,
            action = Action.CAREPORTAL,
            source = Sources.ProfileSwitchDialog,
            note = null,
            listValues = listOf(ValueWithUnit.SimpleString("SetRole ${key.key}")),
        )
        aapsLogger.info(LTag.CORE, "Client sent $text to the master")
    }

    private val secondTicker = flow {
        while (true) {
            emit(dateUtil.now())
            delay(1_000L)
        }
    }

    private val loopStatusDataTicker = flow {
        while (true) {
            emit(Unit)
            delay(10_000L)
        }
    }

    /**
     * Last loop run, last SMB and the running temporary basal, for the status line under the BG.
     * The database is read every 10 s and on every new IOB graph (that is after each calculation);
     * only the clock for the "ago" texts moves every second.
     */
    private val loopStatusData = combine(loopStatusDataTicker, cache.iobGraphFlow) { _, _ ->
        val now = dateUtil.now()
        val smb = persistenceLayer.getNewestBolusOfType(BS.Type.SMB)
        val tbr = persistenceLayer.getTemporaryBasalActiveAt(now)
        LoopStatusUiState(
            visible = config.APS,
            lastRun = loop.lastRun?.lastAPSRun,
            smbAmount = smb?.amount,
            smbTime = smb?.timestamp,
            tbrText = tbr?.toStringShort(rh),
            tbrStart = tbr?.timestamp
        )
    }

    val loopStatusUiState: StateFlow<LoopStatusUiState> = combine(loopStatusData, secondTicker) { data, now ->
        data.copy(now = now)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LoopStatusUiState()
    )

    /**
     * Every glucose change the overview knows, as "label: value" lines (2026-12-17, per explicit request): the 5 minute
     * delta, the short and long averages, the UKF 5 and 15 minute changes, and the BG acceleration. The labels are the
     * AutoISF history's own column names, so the dialog and the history read the same. Lines with no value are left out.
     */
    private fun deltaInfoLines(): List<String> {
        val bg = cache.bgInfoFlow.value
        val autoIsf = cache.autoIsfGraphFlow.value
        val pairs = listOf(
            UiStrings.autoisf_history_delta to bg?.deltaText,
            UiStrings.autoisf_history_short_delta to (autoIsf.statusShortDelta ?: bg?.shortAvgDeltaText),
            UiStrings.autoisf_history_long_delta to (autoIsf.statusLongDelta ?: bg?.longAvgDeltaText),
            UiStrings.autoisf_history_ukf_delta_5 to autoIsf.statusUkfDelta5Text,
            UiStrings.autoisf_history_ukf_delta_15 to autoIsf.statusUkfDelta15Text,
            UiStrings.autoisf_history_accel to autoIsf.statusAcceleration,
        )
        return pairs.mapNotNull { (label, value) ->
            value?.takeIf { it.isNotBlank() }?.let { rh.gs(InterfacesStrings.confirmation_line, rh.gs(label), it) }
        }
    }

    /** The delta list on its own, for a tap on the long delta chip beside the glucose circle (2026-12-17). */
    fun showDeltaInfo() {
        val message = deltaInfoLines().joinToString("\n")
        if (message.isEmpty()) return
        rxBus.send(
            EventShowDialog.Ok(
                title = rh.gs(UiStrings.overview_delta_list_title),
                message = message,
                largeText = preferences.get(BooleanNonKey.QuickLaunchLargeButtons)
            )
        )
    }

    fun showIobInfo() {
        viewModelScope.launch {
            val bolusIob = iobCobCalculator.calculateIobFromBolus().round()
            val basalIob = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()
            val master = masterIob()
            // The master reports only its total, so a client showing it does not show a bolus/basal split of its own
            val lines = if (master != null) listOf(CoreUiStrings.iob to master)
            else listOf(
                CoreUiStrings.bolus_iob_label to bolusIob.iob,
                CoreUiStrings.treatments_wizard_basaliob_label to basalIob.basaliob,
                CoreUiStrings.iob to bolusIob.iob + basalIob.basaliob
            )
            // 2026-12-17, per explicit request: the delta list comes with the IOB, so one tap gives both.
            val message = (lines.map { (label, insulin) ->
                rh.gs(InterfacesStrings.confirmation_line, rh.gs(label), rh.gs(InterfacesStrings.format_insulin_units, insulin))
            } + "" + deltaInfoLines()).joinToString("\n")
            rxBus.send(
                EventShowDialog.Ok(
                    title = rh.gs(CoreUiStrings.iob),
                    message = message,
                    largeText = preferences.get(BooleanNonKey.QuickLaunchLargeButtons)
                )
            )
        }
    }
}

/** How old the master's loop result may be before a client shows its own IOB sum again: three missed 5-minute cycles */
/**
 * How long a List code may wait for a running temp target to end before the client lets it go (2027-01-01, per explicit
 * request). A code is a command, so sending it very late is worse than not sending it at all.
 */
private const val RELAY_CODE_MAX_WAIT_MS = 30 * 60 * 1000L

private const val MASTER_IOB_MAX_AGE_MS = 15 * 60 * 1000L

/** The last loop run that the IOB chip's direction uses. */
private data class LoopRunInfo(val at: Long, val insulinReq: Double?)

/** A loop run older than this does not count for the IOB chip's direction (as upstream). */
private const val LOOP_RESULT_VALID_MS = 10 * 60 * 1000L

/** An SMB counts for the last loop run when it is not older than the run, with a little room for the clocks (as upstream). */
private const val SMB_CLOCK_SLACK_MS = 60_000L
