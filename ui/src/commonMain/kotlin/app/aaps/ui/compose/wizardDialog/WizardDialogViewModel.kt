package app.aaps.ui.compose.wizardDialog

import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.CarbsType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ui.ConfirmationLine
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.trio.TrioRemoteControl
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.bolus.WizardExecutor
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.isNotDeliveryError
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.objects.wizard.CarbTimeFromRise
import app.aaps.core.objects.wizard.WizardRecentEntry
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.SmbPause
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventAutosensCalculationFinished
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.wizard.walkingSoonStepCounts
import app.aaps.core.objects.wizard.dropTrendCautionScaleNow
import app.aaps.core.objects.wizard.WizardBgBand
import app.aaps.core.objects.wizard.bgBandPercentNow
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.extensions.round
import app.aaps.core.objects.extensions.valueToUnits
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.objects.runningMode.PumpCommandGate
import app.aaps.core.objects.runningMode.RunningModeGuard
import app.aaps.core.objects.wizard.BolusWizard
import app.aaps.core.objects.wizard.WizardDropTrendCaution
import app.aaps.core.objects.wizard.mealExtra
import app.aaps.core.objects.wizard.walkingSoonDefault
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.clientcontrol.failText
import app.aaps.core.ui.compose.icons.IcCalculator
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.trioRemote.missingTexts
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/** BG rise window for the drop-trend caution: the lowest BG in the last hour. */

@Stable
@AssistedInject
class WizardDialogViewModel(
    @Assisted private val savedStateHandle: SavedStateHandle,
    private val bolusWizardProvider: () -> BolusWizard,
    private val constraintChecker: ConstraintsChecker,
    private val profileFunction: ProfileFunction,
    val profileUtil: ProfileUtil,
    private val profileRepository: ProfileRepository,
    private val activePlugin: ActivePlugin,
    private val ch: ConcentrationHelper,
    private val iobCobCalculator: IobCobCalculator,
    private val persistenceLayer: PersistenceLayer,
    private val preferences: Preferences,
    private val config: Config,
    private val rh: TextResolver,
    private val dateUtil: DateUtil,
    val decimalFormatter: DecimalFormatter,
    private val aapsLogger: AAPSLogger,
    private val runningModeGuard: RunningModeGuard,
    private val automation: Automation,
    private val wizardExecutor: WizardExecutor,
    private val rxBus: RxBus,
    private val glucoseStatusProvider: GlucoseStatusProvider,
    // Unqualified: the graph binds the one application scope with and without @ApplicationScope
    // (AppCoroutineBindings), so this is the same instance.
    private val appScope: CoroutineScope,
    private val commandQueue: CommandQueue,
    private val trioRemoteControl: TrioRemoteControl,
    private val processedDeviceStatusData: ProcessedDeviceStatusData
) : ViewModel() {

    private val _uiState = MutableStateFlow(WizardDialogUiState())
    val uiState: StateFlow<WizardDialogUiState> = _uiState.asStateFlow()

    // A failed delivery is not reported here: the master's executor raises the BOLUS_DELIVERY_FAILED alarm itself
    sealed class SideEffect {

        /** Close the wizard after the user confirmed the delivery (like the insulin dialog); Cancel keeps it open. */
        data object NavigateBack : SideEffect()
    }

    private val _sideEffect = MutableSharedFlow<SideEffect>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val sideEffect: SharedFlow<SideEffect> = _sideEffect.asSharedFlow()

    private var wizard: BolusWizard? = null
    private var savedSafetyMaxBolus: Double? = null
    private var maxBolusOverridden = false
    private var maxBolusTouched = false
    private var walkingSoonTouched = false
    /** COB started unticked by the low-BG recent-entry rule, untouched since (WizardRecentEntry, 2026-11-14) */
    private var cobOffForRecentEntry = false
    private var mealBeforeExtra: Triple<Int, Int, Int>? = null
    private var manualExtraFat: Int? = null
    private var manualExtraProtein: Int? = null

    override fun onCleared() {
        if (maxBolusOverridden) savedSafetyMaxBolus?.let { preferences.put(DoubleKey.SafetyMaxBolus, it) }
        super.onCleared()
    }

    /**
     * The stored bolus percentage this dialog has already taken into its own state.
     *
     * The slider is a per bolus value and is never written back, so the only way to tell whether the
     * settings sheet changed the global percentage is to remember what it was when we last read it.
     *
     * Null until it has been read once. Nothing is applied on that first read, because with nothing
     * to compare against there is no evidence the sheet changed anything, and the safe answer is to
     * leave the slider alone.
     */
    private var appliedPercentagePreference: Int? = null

    // The time of the reading in the BG field, so a recalculation that brings no new reading changes nothing.
    private var followedReading: Long? = null

    init {
        viewModelScope.launch {
            initialize()
            // Both after initialize(), which builds a new state and would drop what they set.
            // Not EventBucketedDataCreated: it comes while the calculation still works on its own copy of the data,
            // and iobCobCalculator.ads gives the reading before. The finished copy is published before this one.
            launch { rxBus.toFlow(EventAutosensCalculationFinished::class).collect { followNewReading() } }
            commandQueue.smbBeingDelivered.collect { delivering -> _uiState.update { it.copy(smbBeingDelivered = delivering) } }
        }
    }

    /** A calculation has finished; take its reading if it is new. See [withNewReading]. */
    private fun followNewReading() {
        val state = uiState.value
        if (!state.initialized || state.bgEdited) return
        val reading = iobCobCalculator.ads.actualBg() ?: return
        if (reading.timestamp == followedReading) return
        followedReading = reading.timestamp
        val ageMinutes = ((dateUtil.now() - reading.timestamp) / 60000).toInt()
        _uiState.update { it.withNewReading(reading.valueToUnits(it.units), ageMinutes) }
        recalculate()
    }

    /**
     * The percentage to start a bolus from: [stored], but 100% when the last glucose value is older
     * than [IntKey.OverviewResetBolusPercentageTime], or when there is none at all. A percentage
     * above 100 should not ride on data that may already be stale.
     *
     * Takes the stored value as a parameter so that the caller reads the preference once, and the
     * value that is remembered is the same one that was clamped.
     */
    private suspend fun bolusPercentageFor(stored: Int): Int {
        if (stored == 100) return 100
        val maxAge = T.mins(preferences.get(IntKey.OverviewResetBolusPercentageTime).toLong()).msecs()
        val last = persistenceLayer.getLastGlucoseValue()
        return if (last != null && last.timestamp >= dateUtil.now() - maxAge) stored else 100
    }

    private suspend fun initialize() {
        val initialCarbs = savedStateHandle.get<String>("carbs")?.toIntOrNull()
        val initialNotes = savedStateHandle.get<String>("notes")
        // The insulin button opens this mode directly at zero; the suggestion never selects the manual dose.
        val fixedInsulin = parseFixedInsulin(savedStateHandle.get<String>("insulin"))
        if (fixedInsulin != null) {
            walkingSoonTouched = true
            // Keep manual mode even while the profile is unavailable; a later refresh must not select a calculated dose.
            _uiState.update {
                it.copy(fixedInsulin = fixedInsulin, carbs = initialCarbs ?: 0, notes = initialNotes ?: "", fpuInstead = false, smallMeal = false, giveRestLater = false, walkingSoon = false)
            }
        }

        val profileStore = profileRepository.profile.value ?: return

        val units = profileFunction.getUnits()

        val maxCarbs = constraintChecker.getMaxCarbsAllowed().value()
        val bolusStep = activePlugin.activePump.pumpDescription.bolusStep
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())

        // Build profile names list: "Active" + profile store names
        val profileList = mutableListOf(rh.gs(CoreUiStrings.active))
        profileList.addAll(profileStore.getProfileList().map { it.toString() })

        // Load saved preferences
        val useTrend = preferences.get(BooleanNonKey.WizardIncludeTrend)
        val useCOB = preferences.get(BooleanNonKey.WizardIncludeCob)
        val showNotes = preferences.get(BooleanKey.OverviewShowNotesInDialogs)
        val useBolusAdvisor = preferences.get(BooleanKey.OverviewUseBolusAdvisor)
        // Starting state of the three meal-extra boxes (2026-10-06, per explicit request): every open starts from the
        // Overview settings defaults, nothing is remembered from the last use. Unreliable SMBs and Auto fat/protein are
        // two calculation modes. Automatic FPU off keeps both modes off on opening; Unreliable selects the ratio when on.
        val autoFpuEnabled = preferences.get(BooleanKey.WizardDefaultAutoFpu)
        val defaultUnreliable = autoFpuEnabled && preferences.get(BooleanKey.WizardDefaultUnreliableSmbs)
        val defaultSmallMeal = preferences.get(BooleanKey.WizardDefaultSmallMeal)
        val defaultAutoFpu = autoFpuEnabled && !defaultUnreliable

        val storedPercentage = preferences.get(IntKey.OverviewBolusPercentage)
        val percentage = bolusPercentageFor(storedPercentage)
        appliedPercentagePreference = storedPercentage

        // Current BG
        val actualBg = iobCobCalculator.ads.actualBg()
        followedReading = actualBg?.timestamp
        val hasBgData = actualBg != null
        val currentBg = actualBg?.valueToUnits(units) ?: 0.0
        val bgAgeMinutes = if (actualBg != null) ((dateUtil.now() - actualBg.timestamp) / 60000).toInt() else 0
        val startingMaxBolus = suggestedMaxBolus()
        applyWizardMaxBolus(startingMaxBolus)

        // IOB for display
        val bolusIob = iobCobCalculator.calculateIobFromBolus().round()
        val basalIob = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()
        val totalIOB = bolusIob.iob + basalIob.basaliob

        // From the 3426 app (2026-11-14, per explicit request): BG under 6.0 since a bolus or carbs in the last hour starts COB
        // unticked, as COB still holds carbs that bolus covered. Ticking it counts COB for this bolus. Not saved as the default.
        cobOffForRecentEntry = useCOB && fixedInsulin == null && WizardRecentEntry.applies(persistenceLayer, dateUtil.now(), actualBg?.value)
        val startCob = useCOB && !cobOffForRecentEntry
        // Carbs dated from the rise the calculator opens in (CarbTimeFromRise, from the 3426 app, 2026-11-14)
        val riseCarbTime = if (fixedInsulin == null) CarbTimeFromRise.estimate(persistenceLayer, dateUtil.now())?.offsetMinutes else null
        if (riseCarbTime != null) aapsLogger.info(LTag.UI, "Wizard: carb time $riseCarbTime min from the rise")

        val cantDeliverBolus = runningModeGuard.rejectionMessage(PumpCommandGate.CommandKind.BOLUS) != null
        // An AAPSCLIENT always delivers via the master (deliverManualWizard), so it is NEVER forced record-only;
        // only a master's own can't-deliver conditions force the local record-only log (matches Insulin/Treatment dialog).
        val forcedRecordOnly = if (config.AAPSCLIENT) false else (cantDeliverBolus || !activePlugin.activePump.isInitialized())

        _uiState.update {
            WizardDialogUiState(
                initialized = true,
                // User inputs
                bg = currentBg,
                carbs = initialCarbs ?: 0,
                percentage = percentage,
                directCorrection = 0.0,
                carbTime = riseCarbTime ?: 0,
                notes = initialNotes ?: "",
                selectedProfileIndex = 0,
                // Toggles
                // 2026-11-05: BG, TT, IOB and the FPU boxes start from the last confirmed meal calculation, like trend and COB.
                useBg = preferences.get(BooleanNonKey.WizardIncludeBg),
                useTT = preferences.get(BooleanNonKey.WizardIncludeTt),
                useTrend = useTrend,
                useIOB = preferences.get(BooleanNonKey.WizardIncludeIob) || useCOB,
                useCOB = startCob,
                splitFpuBolus = preferences.get(BooleanNonKey.WizardSplitFpuBolus),
                // The meal type from the last confirmed meal calculation (2026-11-12, per explicit request)
                carbsType = CarbsType.fromName(preferences.get(StringNonKey.WizardCarbsType)),
                delayFpuInsteadOfCancel = preferences.get(BooleanNonKey.WizardDelayFpuInsteadOfCancel),
                // Insulin-only mode: the meal extras and the later parts are off, only max bolus and its split apply
                fpuInstead = defaultAutoFpu && fixedInsulin == null,
                smallMeal = defaultSmallMeal && fixedInsulin == null,
                giveRestLater = fixedInsulin == null && preferences.get(BooleanNonKey.WizardGiveRestLater),
                giveRestWithSplit = preferences.get(BooleanNonKey.WizardGiveRestWithSplit),
                fixedInsulin = fixedInsulin,
                splitOverMax = preferences.get(BooleanKey.WizardSplitOverMaxBolus),
                splitIntervalMinutes = preferences.get(IntKey.WizardSplitIntervalMinutes),
                alarmChecked = false,
                calculationExpanded = false,
                // Config
                maxCarbs = maxCarbs,
                maxBolus = startingMaxBolus,
                bolusStep = bolusStep,
                units = units,
                profileNames = profileList,
                showNotes = showNotes,
                hasTempTarget = tempTarget != null,
                useBolusAdvisor = useBolusAdvisor,
                simpleMode = preferences.simpleMode,
                carbsButtonIncrement1 = preferences.get(IntKey.OverviewCarbsButtonIncrement1),
                carbsButtonIncrement2 = preferences.get(IntKey.OverviewCarbsButtonIncrement2),
                carbsButtonIncrement3 = preferences.get(IntKey.OverviewCarbsButtonIncrement3),
                // BG card
                hasBgData = hasBgData,
                bgAgeMinutes = bgAgeMinutes,
                // Initial IOB display
                totalIOB = -totalIOB,
                forcedRecordOnly = forcedRecordOnly
            )
        }

        // Unreliable SMBs as a starting state goes through the same path as ticking it by hand (it also lifts the max
        // bolus back to the safety limit and sets the unreliable ratios), then recalculates.
        if (defaultUnreliable && fixedInsulin == null) enableMealExtra(unreliable = true) else recalculate()
    }

    // --- Input update methods ---

    fun updateBg(value: Double) {
        val state = uiState.value
        val range = if (state.isMgdl) 0.0..500.0 else 0.0..30.0
        val clamped = value.coerceIn(range)
        // A change only: focusing the field and leaving it is not an edit, and the field keeps following readings.
        _uiState.update { it.copy(bg = clamped, bgEdited = it.bgEdited || clamped != it.bg) }
        recalculate()
    }

    /** The dose to give in insulin-only mode. The calculation does not change with it. */
    fun updateFixedInsulin(value: Double) {
        _uiState.update { it.withFixedInsulin(value) }
    }

    fun updateCarbs(value: Int) {
        val state = uiState.value
        val clamped = value.coerceIn(0, state.maxCarbs)
        if (state.insulinOnly && clamped > 0) {
            val autoFpu = preferences.get(BooleanKey.WizardDefaultAutoFpu)
            val unreliable = autoFpu && preferences.get(BooleanKey.WizardDefaultUnreliableSmbs)
            val small = preferences.get(BooleanKey.WizardDefaultSmallMeal)
            walkingSoonTouched = false
            savedStateHandle.remove<String>("insulin")
            _uiState.update { it.withMealCarbs(clamped, autoFpu, unreliable, small) }
            // Use the same setup as opening the usual calculator, including the unreliable SMB defaults.
            if (unreliable) {
                enableMealExtra(unreliable = true)
                return
            }
        } else {
            _uiState.update { it.copy(carbs = clamped) }
        }
        recalculate()
    }

    fun updateFpuInterval(value: Int) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(fpuIntervalMinutes = value.coerceIn(30, 60)) }
        recalculate()
    }

    fun toggleSplitFpuBolus(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(splitFpuBolus = checked) }
        recalculate()
    }

    fun toggleFpuInstead(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        if (checked) enableMealExtra(unreliable = false) else disableMealExtra()
    }

    fun toggleDelayFpuInsteadOfCancel(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(delayFpuInsteadOfCancel = checked) }
        recalculate()
    }

    fun toggleSplitOverMax(checked: Boolean) {
        _uiState.update { it.copy(splitOverMax = checked) }
    }

    fun updateSplitIntervalMinutes(value: Int) {
        _uiState.update { it.copy(splitIntervalMinutes = value.coerceIn(1, 60)) }
    }

    fun toggleGiveRestLater(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(giveRestLater = checked) }
        recalculate()
    }

    // 2026-11-14, per explicit request: where the held part goes, the carb split (ticked) or the protein/fat doses
    fun toggleGiveRestWithSplit(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(giveRestWithSplit = checked) }
        recalculate()
    }

    fun toggleUnreliableSmb(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        if (checked) enableMealExtra(unreliable = true) else disableMealExtra()
    }

    fun toggleSmallMeal(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(smallMeal = checked) }
        recalculate()
    }

    private fun enableMealExtra(unreliable: Boolean) {
        manualExtraFat = null
        manualExtraProtein = null
        val state = uiState.value
        if (!state.fpuInstead && !state.unreliableSmb) {
            mealBeforeExtra = Triple(state.fat, state.protein, state.percentage)
        }
        var maxBolus = state.maxBolus
        if (unreliable && !maxBolusTouched) {
            val saved = savedSafetyMaxBolus ?: preferences.get(DoubleKey.SafetyMaxBolus).also { savedSafetyMaxBolus = it }
            applyWizardMaxBolus(saved)
            maxBolus = saved
        }
        _uiState.update {
            it.copy(
                fpuInstead = !unreliable,
                unreliableSmb = unreliable,
                maxBolus = maxBolus,
            )
        }
        recalculate()
    }

    private fun disableMealExtra() {
        val saved = mealBeforeExtra
        mealBeforeExtra = null
        _uiState.update {
            it.withoutMealExtra(saved, manualExtraFat, manualExtraProtein)
        }
        manualExtraFat = null
        manualExtraProtein = null
        recalculate()
    }

    fun updateProtein(value: Int) {
        if (uiState.value.insulinOnly) return
        if (uiState.value.fpuInstead || uiState.value.unreliableSmb) manualExtraProtein = value.coerceIn(0, 250)
        _uiState.update { it.copy(protein = value.coerceIn(0, 250)) }
        recalculate()
    }

    fun updateFat(value: Int) {
        if (uiState.value.insulinOnly) return
        if (uiState.value.fpuInstead || uiState.value.unreliableSmb) manualExtraFat = value.coerceIn(0, 250)
        _uiState.update { it.copy(fat = value.coerceIn(0, 250)) }
        recalculate()
    }

    fun updateWarsawDuration(value: Double) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(warsawDurationHours = value.coerceIn(0.0, 24.0)) }
        recalculate()
    }

    fun updateMaxBolus(value: Double) {
        maxBolusTouched = true
        val clamped = value.coerceIn(0.1, 60.0)
        applyWizardMaxBolus(clamped)
        _uiState.update { it.copy(maxBolus = clamped) }
        recalculate()
    }

    // 2026-10-18, per explicit request: the max bolus field always starts at the SafetyMaxBolus setting. The low-BG
    // default (BG < 6.0 mmol -> 2.0 U, x0.8 after a recent entry, x0.5 on a drop trend) is removed.
    private fun suggestedMaxBolus(): Double =
        savedSafetyMaxBolus ?: preferences.get(DoubleKey.SafetyMaxBolus).also { savedSafetyMaxBolus = it }

    // Shared with QuickWizard (2026-10-21), see WizardLiveChecks
    private suspend fun dropTrendCautionScale(bgMgdl: Double): Double =
        dropTrendCautionScaleNow(bgMgdl, glucoseStatusProvider, preferences, iobCobCalculator, persistenceLayer, dateUtil)

    private fun applyWizardMaxBolus(value: Double) {
        val saved = savedSafetyMaxBolus ?: return
        if (!maxBolusOverridden && abs(saved - value) < 0.001) return
        preferences.put(DoubleKey.SafetyMaxBolus, value)
        maxBolusOverridden = true
    }

    fun addCarbs(increment: Int) {
        updateCarbs(uiState.value.carbs + increment)
    }

    fun updatePercentage(value: Int) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(percentage = value) }
        recalculate()
    }

    fun updateDirectCorrection(value: Double) {
        if (uiState.value.insulinOnly) return
        val state = uiState.value
        val clamped = value.coerceIn(-state.maxBolus, state.maxBolus)
        _uiState.update { it.copy(directCorrection = clamped) }
        recalculate()
    }

    fun updateCarbTime(value: Int) {
        val clamped = value.coerceIn(-60, 60)
        // Eating later turns the "time to eat" alarm on, as in 3.x: when the time becomes positive, but only until the
        // user sets the switch. An alarm the user turned off stays off for the rest of the dialog, also when the time
        // goes back to 0 and later again, with "-" or because an emptied field counts as 0 (#5666).
        _uiState.update {
            it.copy(
                carbTime = clamped,
                alarmChecked = if (it.alarmSetByUser) it.alarmChecked else it.alarmChecked || (it.carbTime <= 0 && clamped > 0)
            )
        }
        recalculate()
    }

    fun updateCarbsType(value: CarbsType) {
        _uiState.update { it.copy(carbsType = value) }
        recalculate()
    }

    // The note and the alarm recalculate too: the confirmation and the record-only path read them from the
    // wizard of the last calculation, so a change made last was lost (#5415).
    fun updateNotes(value: String) {
        _uiState.update { it.copy(notes = value) }
        recalculate()
    }

    fun selectProfile(index: Int) {
        _uiState.update { it.copy(selectedProfileIndex = index) }
        recalculate()
    }

    // --- Toggle methods ---

    fun toggleBg(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update {
            it.copy(
                useBg = checked,
                // TT depends on BG being checked
                useTT = if (!checked) false else it.useTT
            )
        }
        recalculate()
    }

    fun toggleTT(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(useTT = checked) }
        recalculate()
    }

    fun toggleTrend(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(useTrend = checked) }
        savePreferences()
        recalculate()
    }

    fun toggleIOB(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update {
            it.copy(
                useIOB = checked,
                // COB requires IOB
                useCOB = if (!checked) false else it.useCOB
            )
        }
        savePreferences()
        recalculate()
    }

    fun toggleWalkingSoon(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        walkingSoonTouched = true
        _uiState.update { it.copy(walkingSoon = checked) }
        recalculate()
    }

    fun toggleCOB(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        cobOffForRecentEntry = false
        _uiState.update {
            it.copy(
                useCOB = checked,
                // COB requires IOB
                useIOB = if (checked) true else it.useIOB
            )
        }
        savePreferences()
        recalculate()
    }

    fun toggleAlarm(checked: Boolean) {
        if (uiState.value.insulinOnly) return
        _uiState.update { it.copy(alarmChecked = checked, alarmSetByUser = true) }
        recalculate()
    }

    fun toggleCalculationExpanded() {
        _uiState.update { it.copy(calculationExpanded = !it.calculationExpanded) }
    }

    fun refreshAfterSettings() {
        viewModelScope.launch { refreshAfterSettingsSuspend() }
    }

    private suspend fun refreshAfterSettingsSuspend() {
        // Re-read preferences that may have changed in settings sheet
        val useTrend = preferences.get(BooleanNonKey.WizardIncludeTrend)
        val useCOB = preferences.get(BooleanNonKey.WizardIncludeCob)
        val useBolusAdvisor = preferences.get(BooleanKey.OverviewUseBolusAdvisor)
        // The slider holds a per bolus percentage that is never stored, so dismissing the sheet must
        // not overwrite it. Take the stored value only when the sheet actually changed it, and put it
        // through the same stale data check the dialog started with.
        val stored = preferences.get(IntKey.OverviewBolusPercentage)
        val previouslyApplied = appliedPercentagePreference
        appliedPercentagePreference = stored
        // Null means "keep what the slider has", resolved inside update() so that nothing read before
        // the database call above can be written back over a newer value.
        val changedInSheet = previouslyApplied != null && stored != previouslyApplied
        val percentage = if (changedInSheet) bolusPercentageFor(stored) else null
        _uiState.update {
            it.copy(
                useTrend = useTrend,
                useCOB = useCOB && !cobOffForRecentEntry,
                useBolusAdvisor = useBolusAdvisor,
                percentage = percentage ?: it.percentage
            )
        }
        recalculateSuspend()
    }

    // --- Calculation ---

    private fun recalculate() {
        viewModelScope.launch { recalculateSuspend() }
    }

    /**
     * Counts the calculations. Each one reads the inputs when it starts, and they can end in another order:
     * typing a note starts one for every letter. Only the newest may keep its result. Else an older one that
     * ends last leaves a wizard with old inputs, and the confirmation and the record-only path use it (#5415).
     */
    private var calculations = 0

    private suspend fun recalculateSuspend() {
        val calculation = ++calculations
        var state = uiState.value
        if (!maxBolusTouched) {
            val suggested = suggestedMaxBolus()
            if (abs(state.maxBolus - suggested) >= 0.001) {
                applyWizardMaxBolus(suggested)
                _uiState.update { it.copy(maxBolus = suggested) }
                state = uiState.value
            }
        }
        state = applyWalkingSoonDefault(state)
        val profileStore = profileRepository.profile.value ?: return

        // Resolve profile
        val profileName: String
        val specificProfile: app.aaps.core.interfaces.profile.Profile?
        if (state.selectedProfileIndex == 0) {
            specificProfile = profileFunction.getProfile()
            profileName = profileFunction.getProfileName()
        } else {
            val name = state.profileNames.getOrNull(state.selectedProfileIndex) ?: return
            profileName = name
            specificProfile = profileStore.getSpecificProfile(name)?.let { ProfileSealed.Pure(it, activePlugin) }
        }

        if (specificProfile == null) return

        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())

        // BG input: only pass if BG toggle is checked
        val bgInput = if (state.useBg) state.bg else 0.0

        // COB
        var cob = 0.0
        if (state.useCOB) {
            val cobInfo = iobCobCalculator.getCobInfo("Wizard COB")
            cobInfo.displayCob?.let { cob = it }
        }

        // Carbs now stay at the meal type's share. Extended carbs are off when a meal extra
        // sends fat and protein as later doses instead.
        val carbsType = state.carbsType
        val extra = mealExtra(
            fpuInstead = state.splitFpuBolus && state.fpuInstead,
            unreliableSmb = state.splitFpuBolus && state.unreliableSmb,
            smallMeal = state.smallMeal,
            carbs = state.carbs,
            typedFat = state.fat,
            typedProtein = state.protein,
            percentage = state.percentage,
            extendedCarbPercent = carbsType.eCarbsPercent,
        ).let { extra ->
            if (state.splitFpuBolus && (state.fpuInstead || state.unreliableSmb)) extra.copy(
                fatGrams = manualExtraFat ?: extra.fatGrams,
                proteinGrams = manualExtraProtein ?: extra.proteinGrams
            ) else extra
        }
        val immediatePercent = extra.immediateCarbPercent ?: carbsType.carbsPercent
        val effectiveCarbs = state.carbs * immediatePercent / 100
        val eCarbs = if (state.splitFpuBolus) 0 else extra.extendedCarbs
        val liveBg = glucoseStatusProvider.getGlucoseStatusData()?.glucose
        val bgMgdlForCaution = if (state.bg > 0.0) profileUtil.convertToMgdl(state.bg, state.units) else liveBg ?: 999.0
        // BG band percent (2026-12-17, per explicit request, same as 3426, see WizardBgBand): replaces the slider's percent when
        // it is the saved one, else it can only lower it. The falling-BG caution is worked out from the slider's percent, so the
        // two cuts do not stack. What either cuts is held for later below.
        val bandStart = WizardBgBand.startPercent(
            extra.percentage, bgBandPercentNow(bgMgdlForCaution, glucoseStatusProvider, iobCobCalculator),
            onlyLower = extra.percentage != preferences.get(IntKey.OverviewBolusPercentage)
        )
        val standingPercent = max(bandStart, extra.percentage)
        val cautionScale = dropTrendCautionScale(bgMgdlForCaution)
        val percentForCalc = if (cautionScale < 1.0) {
            min(bandStart, WizardDropTrendCaution.scaledWizPercent(extra.percentage, cautionScale))
        } else {
            bandStart
        }
        if (state.fat != extra.fatGrams || state.protein != extra.proteinGrams || state.percentage != extra.percentage) {
            _uiState.update {
                it.copy(fat = extra.fatGrams, protein = extra.proteinGrams, percentage = extra.percentage)
            }
        }

        // Carbs constraint check (on effective carbs only)
        val carbsAfterConstraint = constraintChecker.applyCarbsConstraints(ConstraintObject(effectiveCarbs, aapsLogger)).value()

        // Direct correction value
        val correctionValue = state.directCorrection

        val w = bolusWizardProvider().doCalc(
            specificProfile,
            profileName,
            tempTarget,
            carbsAfterConstraint,
            cob,
            bgInput,
            correctionValue,
            percentForCalc,
            state.useBg,
            state.useCOB,
            state.useIOB,
            state.useIOB,
            false, // useSuperBolus - not available in Compose wizard
            state.useTT,
            state.useTrend,
            state.alarmChecked,
            state.notes,
            state.carbTime,
            protein = if (state.splitFpuBolus) extra.proteinGrams else 0,
            fat = if (state.splitFpuBolus) extra.fatGrams else 0,
            warsawDurationHours = state.warsawDurationHours,
            fpuIntervalMinutes = state.fpuIntervalMinutes,
            walkingSoon = state.walkingSoon,
            carbsType = carbsType,
        )

        w.warsawRetryLater = state.delayFpuInsteadOfCancel
        // A newer calculation started meanwhile: its result counts, not this one
        if (calculation != calculations) return
        wizard = w
        // Same as the master's commit (2026-11-14): the held part goes with the split parts when the split runs
        w.splitOverMax = state.splitOverMax
        w.splitIntervalMinutes = state.splitIntervalMinutes.coerceIn(1, 60)
        if (state.giveRestLater && standingPercent > percentForCalc) {
            val scaled = w.insulinFromBG + w.insulinFromTrend + w.insulinFromCarbs + w.insulinFromCOB
            val later = scaled * (standingPercent - percentForCalc) / 100.0
            w.holdForFollowUp(later, state.giveRestWithSplit)
        }

        // Update temp target availability
        val hasTT = tempTarget != null

        // Format trend detail: signed 45-min BG projection
        val trendDetail = if (state.useTrend) {
            val trendValue = profileUtil.fromMgdlToStringInUnits(w.data.trend * 3, state.units)
            val signedTrendValue = if (w.data.trend > 0) rh.gs(CoreUiStrings.value_with_plus_sign, trendValue) else trendValue
            rh.gs(CoreUiStrings.wizard_trend_detail, signedTrendValue, profileUtil.unitLabel)
        } else ""

        val trioSetup = trioRemoteControl.setup()
        _uiState.update {
            it.copy(
                // Calculation results
                insulinFromBG = w.data.insulinFromBG,
                insulinFromTrend = w.data.insulinFromTrend,
                insulinFromCarbs = w.data.insulinFromCarbs,
                insulinFromCOB = w.data.insulinFromCOB,
                insulinFromBolusIOB = w.data.insulinFromBolusIOB,
                insulinFromBasalIOB = w.data.insulinFromBasalIOB,
                insulinFromCorrection = w.data.insulinFromCorrection,
                trendDetail = trendDetail,
                totalInsulin = w.data.calculatedTotalInsulin,
                totalBeforePercentage = w.data.totalBeforePercentageAdjustment,
                insulinAfterConstraints = w.data.insulinAfterConstraints,
                carbsEquivalent = w.data.carbsEquivalent,
                calculatedPercentage = w.data.calculatedPercentage,
                constraintApplied = abs(w.data.insulinAfterConstraints - w.data.calculatedTotalInsulin) >
                    ch.bolusStep(w.data.insulinAfterConstraints),
                isf = w.data.sens,
                ic = w.data.ic,
                currentCOB = cob,
                totalIOB = -(w.data.insulinFromBolusIOB + w.data.insulinFromBasalIOB),
                trend = w.data.trend,
                targetBGLow = 0.0, // not exposed directly
                targetBGHigh = 0.0,
                hasResult = true,
                trioReady = trioSetup.ready,
                trioShown = trioSetup.enabled,
                trioMissing = trioSetup.missingTexts(),
                okVisible = (it.fixedInsulin ?: w.data.calculatedTotalInsulin) > 0.0 || carbsAfterConstraint > 0 || w.warsawPlan != null,
                hasTempTarget = hasTT,
                effectiveCarbs = effectiveCarbs,
                eCarbs = eCarbs,
                eCarbsDelayMinutes = carbsType.eCarbsDelayMinutes,
                eCarbsDurationHours = carbsType.eCarbsDurationHours
            )
        }
    }

    // --- Action methods ---

    fun hasAction(): Boolean =
        wizard?.let { (uiState.value.fixedInsulin ?: it.insulinAfterConstraints) > 0 || it.carbs > 0 || uiState.value.eCarbs > 0 || it.warsawPlan != null } ?: false

    fun getConfirmationSummary(): List<ConfirmationLine> {
        val state = uiState.value
        return wizard?.buildConfirmationLines(
            advisor = false,
            eCarbsGrams = state.eCarbs,
            eCarbsDelayMinutes = state.eCarbsDelayMinutes + state.carbTime,
            eCarbsDurationHours = state.eCarbsDurationHours,
            forcedRecordOnly = state.forcedRecordOnly
        ) ?: emptyList()
    }

    /**
     * Record-only path (MASTER only — a client always delivers via the master). Used when the master can't deliver
     * (pump not initialized / mode forbids a bolus): log the wizard-calculated treatment + its BolusCalculatorResult
     * locally via [BolusWizard.executeRecordOnly]. The DELIVERY path is [deliverManualWizard].
     * appScope: the screen pops on confirm, which would cancel viewModelScope before the write runs.
     */
    fun recordOnly() {
        saveRememberedTicks()
        val state = uiState.value
        appScope.launch {
            wizard?.executeRecordOnly(
                eCarbsGrams = state.eCarbs,
                eCarbsDelayMinutes = state.eCarbsDelayMinutes + state.carbTime,
                eCarbsDurationHours = state.eCarbsDurationHours
            )
        }
    }

    fun savePreferences() {
        val state = uiState.value
        // An untick by the low-BG recent-entry rule is for this bolus only, not the saved default
        if (!cobOffForRecentEntry) preferences.put(BooleanNonKey.WizardIncludeCob, state.useCOB)
        preferences.put(BooleanNonKey.WizardIncludeTrend, state.useTrend)
    }

    /**
     * The ticks the next run starts from (2026-11-05, per explicit request), saved when a meal calculation is confirmed.
     * Insulin-only mode turns the meal boxes off, so it saves nothing.
     */
    private fun saveRememberedTicks() {
        val state = uiState.value
        if (state.insulinOnly) return
        savePreferences()
        preferences.put(BooleanNonKey.WizardIncludeBg, state.useBg)
        preferences.put(BooleanNonKey.WizardIncludeTt, state.useTT)
        preferences.put(BooleanNonKey.WizardIncludeIob, state.useIOB)
        preferences.put(BooleanNonKey.WizardSplitFpuBolus, state.splitFpuBolus)
        preferences.put(BooleanNonKey.WizardDelayFpuInsteadOfCancel, state.delayFpuInsteadOfCancel)
        preferences.put(BooleanNonKey.WizardGiveRestLater, state.giveRestLater)
        preferences.put(BooleanNonKey.WizardGiveRestWithSplit, state.giveRestWithSplit)
        preferences.put(BooleanKey.WizardDefaultAutoFpu, state.fpuInstead || state.unreliableSmb)
        preferences.put(BooleanKey.WizardDefaultUnreliableSmbs, state.unreliableSmb)
        preferences.put(BooleanKey.WizardDefaultSmallMeal, state.smallMeal)
        preferences.put(StringNonKey.WizardCarbsType, state.carbsType.name)
    }

    /**
     * Deliver the manual wizard bolus role-transparently via [WizardExecutor]: the master recomputes the dose on its
     * OWN profile (the dialog's profile selection travels), temp target, COB and IOB, caps it, and authors the
     * confirmation. Both roles render the master's EXACT lines via the shared [showWizardBolusConfirmation]; the user's
     * OK commits (the advisor fork chooses correction-only). No dose is ever computed on a client. This is the DELIVERY
     * path; a master that can't deliver records locally via [recordOnly] (master-only — a client always delivers).
     * appScope, not viewModelScope: the screen pops right after this call.
     */
    /** A client set to read-only: the wizard works as an example only (2026-10-16). */
    private val readOnlyClient: Boolean
        get() = config.AAPSCLIENT && preferences.get(BooleanKey.NsClientReadOnlyClient)

    fun deliverManualWizard() {
        saveRememberedTicks()
        val state = uiState.value
        val effectiveCarbs = state.effectiveCarbs
        // null → recompute on the master's active profile (index 0 = "Active"); else the selected stored profile by name.
        val profileName = if (state.selectedProfileIndex == 0) null else state.profileNames.getOrNull(state.selectedProfileIndex)
        val inputs = MasterActionExecutor.WizardInputs(
            bg = state.bg, carbs = effectiveCarbs, percentage = state.percentage, directCorrection = state.directCorrection,
            carbTime = state.carbTime, useBg = state.useBg, useCob = state.useCOB, useIob = state.useIOB,
            useTt = state.useTT, useTrend = state.useTrend, alarm = state.alarmChecked, notes = state.notes,
            eCarbsGrams = state.eCarbs, eCarbsDelayMinutes = state.eCarbsDelayMinutes + state.carbTime, eCarbsDurationHours = state.eCarbsDurationHours,
            profileName = profileName,
            protein = if (state.splitFpuBolus) state.protein else 0,
            fat = if (state.splitFpuBolus) state.fat else 0,
            warsawDurationHours = state.warsawDurationHours, maxBolus = state.maxBolus,
            fpuIntervalMinutes = state.fpuIntervalMinutes,
            walkingSoon = state.walkingSoon,
            giveRestLater = state.giveRestLater, giveRestWithSplit = state.giveRestWithSplit, retryFpuLater = state.delayFpuInsteadOfCancel,
            splitOverMax = state.splitOverMax, splitIntervalMinutes = state.splitIntervalMinutes,
            fixedInsulin = state.fixedInsulin?.let { Round.floorTo(it, ch.bolusStep(it)) },
            carbsType = state.carbsType,
        )
        val label = rh.gs(CoreUiStrings.clientcontrol_action_deliver_bolus)
        // Counted from before the prepare, so on a client the confirmation closes before the master's pause ends.
        val closeAt = TimeSource.Monotonic.markNow() + SmbPause.MAX_DURATION
        appScope.launch {
            when (val prepared = wizardExecutor.prepare(WizardExecutor.WizardSource.Manual(inputs), label)) {
                // OK never goes to Trio: that is the separate Send to Trio button (2026-11-07, per explicit request)
                is ActionProgress.Prepared ->
                    showWizardBolusConfirmation(
                        rxBus, rh, rh.gs(CoreUiStrings.boluswizard), IcCalculator, prepared.advisorApplies, prepared.lines, prepared.advisorLines,
                        closeAt = closeAt,
                        onCancel = { wizardExecutor.discard(prepared.id) }
                    ) { asAdvisor ->
                        // A read-only client gives no insulin. Since 2026-12-13 (per explicit request) the commit stores the carbs
                        // and says so, as a 3.4 client does; with no carbs it shows the example message. RoleBranch does both. The
                        // wizard closes only when carbs were stored, else it stays open with its inputs.
                        if (readOnlyClient) {
                            appScope.launch {
                                val result = wizardExecutor.commit(prepared.id, asAdvisor, Sources.WizardDialog, label)
                                if (result is ActionProgress.Applied) {
                                    automation.removeAutomationEventEatReminder()
                                    _sideEffect.tryEmit(SideEffect.NavigateBack)
                                }
                            }
                            return@showWizardBolusConfirmation
                        }
                        // Confirmed → close the wizard (Cancel leaves it open with inputs intact, like the insulin dialog).
                        _sideEffect.tryEmit(SideEffect.NavigateBack)
                        appScope.launch {
                            val result = wizardExecutor.commit(prepared.id, asAdvisor, Sources.WizardDialog, label)
                            // Device-local reminder cleanup on the ACTING device, mirroring the Carbs/Insulin dialogs:
                            // these one-shot Automation "remind me to bolus/eat" events live on the phone the user acted
                            // on, so the client must clear its own — confirm() runs on the master and can't reach them.
                            // (The "time to eat" alarm itself is still scheduled by confirm() on the master.) Only on a
                            // confirmed delivery; gated on the master's authoritative computed insulin/carbs.
                            if (result is ActionProgress.Applied) {
                                val detail = prepared.wizardDetail
                                if ((detail?.totalInsulin ?: 0.0) > 0.0) automation.removeAutomationEventBolusReminder()
                                // Advisor = "correct now, eat later" re-schedules an eat reminder, so don't clear it here.
                                if (!asAdvisor && (detail?.carbs ?: 0) > 0) automation.removeAutomationEventEatReminder()
                            }
                        }
                    }
                // Master-local compute failure (no modal) or client offline; a client round-trip failure already showed on the app modal.
                is ActionProgress.Rejected ->
                    if (!config.AAPSCLIENT || prepared.reason.isNotDeliveryError())
                        rxBus.send(EventShowDialog.Ok(title = rh.gs(CoreUiStrings.boluswizard), message = prepared.detail ?: rh.gs(prepared.reason.failText())))

                else                       -> Unit // Unconfirmed → app modal
            }
        }
    }

    /** Trio remote control is on and complete, so the Send to Trio button shows (2026-11-07, per explicit request) */
    private fun trioReady(): Boolean = trioRemoteControl.setup().ready

    /**
     * The Send to Trio button (2026-11-07, per explicit request): sends the result shown on this screen to Trio, the
     * meal and then the bolus, after one confirmation (see [offerWizardTrioSend]). It is worked out on this phone, as the
     * screen shows it, and never goes to an AAPS master.
     */
    fun sendToTrio() {
        val state = uiState.value
        val w = wizard
        if (!state.hasResult || w == null || !trioReady()) return
        // Later parts go to Trio too (2026-11-07, per explicit request), with the usual checks before each: the split
        // leftover (over max bolus, held for walking soon), the fat/protein doses (with "give rest later") and the
        // extended carbs. With Split FPU ticked, fat and protein are given as those doses, so they are not also sent to
        // Trio as grams (Trio would count them twice); unticked, the grams go to Trio, which spreads them itself.
        val fpuDoses = state.splitFpuBolus
        val fixed = state.fixedInsulin
        // Over this phone's max bolus, the part above it follows as split parts, as with the pump
        val bolusNow = fixed ?: w.insulinAfterConstraints
        val send = wizardTrioSend(bolusNow, state.effectiveCarbs, if (fpuDoses) 0 else state.fat, if (fpuDoses) 0 else state.protein, 0, state.carbTime, dateUtil.now())
        w.splitOverMax = state.splitOverMax
        w.splitIntervalMinutes = state.splitIntervalMinutes.coerceIn(1, 60)
        val plan = TrioLaterPlan(
            w, bolusNow, splitLeftover = fixed == null, fpuPlan = if (fpuDoses) w.warsawPlan else null,
            eCarbs = state.eCarbs, eCarbsDelayMinutes = state.eCarbsDelayMinutes + state.carbTime,
            eCarbsDurationHours = state.eCarbsDurationHours, source = Sources.WizardDialog,
        )
        offerWizardTrioSend(
            send, IcCalculator, trioRemoteControl, preferences, rh, rxBus, dateUtil, appScope,
            laterLines = plan.lines(rh, dateUtil, TrioLaterParts.keepAwakeNeeded(config, preferences)),
            onConfirmed = {
                saveRememberedTicks()
                _sideEffect.tryEmit(SideEffect.NavigateBack)
            },
            afterSent = { TrioLaterParts.start(plan, trioRemoteControl, processedDeviceStatusData, preferences, config, rh, rxBus, dateUtil, appScope) }
        )
    }

    private suspend fun applyWalkingSoonDefault(state: WizardDialogUiState): WizardDialogUiState {
        if (walkingSoonTouched) return state
        val (steps5, steps30, steps15) = stepCountsForWalkingSoon()
        val glucose = glucoseStatusProvider.getGlucoseStatusData()
        val bgMgdl = if (state.bg > 0.0) profileUtil.convertToMgdl(state.bg, state.units) else glucose?.glucose ?: 999.0
        val want = walkingSoonDefault(steps5, steps30, bgMgdl, glucose?.delta ?: 0.0, steps15) ?: return state
        if (want == state.walkingSoon) return state
        _uiState.update { it.copy(walkingSoon = want) }
        return uiState.value
    }

    // Shared with QuickWizard (2026-10-21), see WizardLiveChecks
    private suspend fun stepCountsForWalkingSoon(): Triple<Int?, Int?, Int?> =
        walkingSoonStepCounts(config, preferences, activePlugin, persistenceLayer, dateUtil)

    /**
     * The same split assisted injection expresses everywhere: [SavedStateHandle] comes from the
     * caller, everything else from the graph. MetroViewModelFactory tries the assisted map before the
     * plain one, so the screen still calls metroViewModel() and nothing at the call site says this
     * view model is built differently.
     */
    @ContributesIntoMap(AppScope::class, binding = binding<ViewModelAssistedFactory>())
    @ViewModelAssistedFactoryKey(WizardDialogViewModel::class)
    @AssistedFactory
    fun interface Factory : ViewModelAssistedFactory {

        override fun create(extras: CreationExtras): WizardDialogViewModel = create(extras.createSavedStateHandle())

        fun create(@Assisted savedStateHandle: SavedStateHandle): WizardDialogViewModel
    }
}
