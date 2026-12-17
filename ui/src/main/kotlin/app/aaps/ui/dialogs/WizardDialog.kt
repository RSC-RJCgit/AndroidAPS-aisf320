package app.aaps.ui.dialogs

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CompoundButton
import androidx.fragment.app.FragmentManager
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.CarbsType
import app.aaps.core.data.model.FAST_CARBS_BLOCK_MINUTES
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventAutosensCalculationFinished
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.interfaces.utils.SafeParse
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.extensions.formatColor
import app.aaps.core.objects.extensions.round
import app.aaps.core.objects.extensions.valueToUnits
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.objects.wizard.BolusWizard
import app.aaps.core.objects.wizard.WizardActivitySteps
import app.aaps.core.objects.wizard.CarbTimeFromRise
import app.aaps.core.objects.wizard.WizardRecentEntry
import app.aaps.core.objects.wizard.MealFpuFromCarbs
import app.aaps.core.objects.wizard.WizardBgBand
import app.aaps.core.objects.wizard.WizardDropTrendCaution
import app.aaps.core.objects.utils.StepCountSource
import app.aaps.core.ui.extensions.runOnUiThread
import app.aaps.core.ui.extensions.toVisibility
import app.aaps.core.ui.toast.ToastUtils
import app.aaps.core.utils.HtmlHelper
import app.aaps.ui.R
import app.aaps.ui.databinding.DialogWizardBinding
import dagger.android.support.DaggerDialogFragment
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.kotlin.plusAssign
import java.text.DecimalFormat
import javax.inject.Inject
import javax.inject.Provider
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** The wizard calculates this long after the last change (see WizardDialog.calculateInsulin). */
private const val CALC_DELAY_MS = 150L

class WizardDialog : DaggerDialogFragment() {

    @Inject lateinit var stepCountSource: StepCountSource
    @Inject lateinit var aapsLogger: AAPSLogger
    @Inject lateinit var aapsSchedulers: AapsSchedulers
    @Inject lateinit var constraintChecker: ConstraintsChecker
    @Inject lateinit var ctx: Context
    @Inject lateinit var preferences: Preferences
    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var fabricPrivacy: FabricPrivacy
    @Inject lateinit var rh: ResourceHelper
    @Inject lateinit var profileFunction: ProfileFunction
    @Inject lateinit var profileUtil: ProfileUtil
    @Inject lateinit var activePlugin: ActivePlugin
    @Inject lateinit var iobCobCalculator: IobCobCalculator
    @Inject lateinit var persistenceLayer: PersistenceLayer
    @Inject lateinit var glucoseStatusProvider: GlucoseStatusProvider
    @Inject lateinit var dateUtil: DateUtil
    @Inject lateinit var protectionCheck: ProtectionCheck
    @Inject lateinit var decimalFormatter: DecimalFormatter
    @Inject lateinit var bolusWizardProvider: Provider<BolusWizard>
    private val handler = Handler(HandlerThread(this::class.simpleName + "Handler").also { it.start() }.looper)

    private var queryingProtection = false
    private var wizard: BolusWizard? = null
    private var calculatedPercentage = 100
    private var splitBolusIntervalLocal = 3
    private var splitBolusInitialized = false
    private var calculatedCorrection = 0.0
    private var usePercentage = false
    private var carbsPassedIntoWizard = 0.0
    private var notesPassedIntoWizard = ""
    // Insulin-only mode: the typed dose is given; zero opens the input without selecting a dose. The
    // calculation only shows what the calculator suggests. Null is the usual calculator.
    private var fixedInsulinPassedIntoWizard: Double? = null
    private val insulinOnlyControlStates = mutableMapOf<View, Pair<Boolean, Float>>()
    private var insulinOnlyControlsReady = false
    private var switchingToMealCalculator = false
    private var okClicked: Boolean = false // one shot guards
    private var disposable: CompositeDisposable = CompositeDisposable()
    private var bolusStep = 0.0
    private var _binding: DialogWizardBinding? = null

    // Snapshot of the user's real DoubleKey.SafetyMaxBolus, taken once in onViewCreated before the
    // max-bolus-override stepper can touch it. Restored unconditionally in onDestroy() (the one
    // lifecycle hook guaranteed to run on every exit path — OK, Cancel, back, swipe-dismiss, or the
    // onResume() protection-check auto-cancel), so a temporary raise for this one bolus can never
    // accidentally stick around for the next one. BolusWizard.doCalc() re-applies the bolus constraint
    // pipeline (which reads this same key) on every keystroke while the dialog is open, so the override
    // has to be live in the preference itself — not just checked at confirm time — for the wizard's own
    // running total/split-bolus display to reflect it.
    private var originalSafetyMaxBolus = 0.0
    // Walking Soon pre-tick: leave the box alone once the user has touched it this session.
    private var walkingSoonUserOverride = false
    private var applyingWalkingSoonDefault = false
    // 2026-10-18, per explicit request: the max-bolus stepper always starts at the SafetyMaxBolus setting. The low-BG
    // default (BGL<6.0 -> 2.0U, x0.8 after a recent entry, x0.5 on a drop trend) is removed.
    // BGL<6.0, a normal bolus / carb entry in the last 60 min and BGL<6.0 since it (WizardRecentEntry): COB box unticked
    // by default. Ticking COB by hand wins for the rest of the session
    // (same pattern as Walking Soon). The programmatic untick is never saved to WizardIncludeCob.
    private var cobRecentUserOverride = false
    private var applyingCobRecentDefault = false
    // Carb time pre-filled from an ongoing rise (CarbTimeFromRise, 2026-09-26). The checkbox means "use the estimate"; typing a
    // different carb time by hand unticks it (without touching the typed value), ticking it again re-applies the estimate,
    // unticking it puts the carb time back to 0.
    private var carbTimeRiseEstimate: CarbTimeFromRise.Estimate? = null
    private var applyingCarbTimeRise = false
    // Fat/Protein auto-fill from carbs (2026-10-02, per explicit request, matching KMP's fpuInstead/
    // unreliableSmb): whenever carbs changes, Fat/Protein auto-populate from it (since 2026-10-05 fat=carbs×0.35,
    // protein=carbs×0.4; doubled for Unreliable SMBs, halved for Small meal) -- same pattern as the other pre-fill defaults
    // above. A manual edit to either box wins and sticks until carbs itself changes again, at which
    // point a fresh suggestion overwrites it (see autoFillProteinFatFromCarbs()). The autoFpuCheckbox
    // (added same day) is the sticky alternative -- unticking it stops auto-fill outright, surviving
    // carbs edits, so you don't have to keep re-editing the boxes by hand.
    // Meal type (2026-11-05, per explicit request: v4's Bread / Cake / Pizza). Not remembered: every run starts at Bread.
    private var carbsType = CarbsType.BREAD
    private var proteinFatManuallyOverridden = false
    private var fatManuallyOverridden = false
    private var proteinManuallyOverridden = false
    private var applyingAutoFpu = false

    // This property is only valid between onCreateView and onDestroyView.
    private val binding get() = _binding!!

    // See calculateInsulin()
    private val calcHandler = Handler(Looper.getMainLooper())
    private val calcRunnable = Runnable { if (_binding != null) calculateInsulinNow() }

    private val textWatcher = object : TextWatcher {
        override fun afterTextChanged(s: Editable) {}
        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            calculateInsulin()
        }
    }

    private val timeTextWatcher = object : TextWatcher {
        override fun afterTextChanged(s: Editable) {
            _binding?.let { binding ->
                binding.alarm.isChecked = binding.carbTimeInput.value > 0
                val estimate = carbTimeRiseEstimate
                if (!applyingCarbTimeRise && estimate != null && binding.carbTimeRiseCheckbox.isChecked &&
                    binding.carbTimeInput.value.toInt() != estimate.offsetMinutes
                ) {
                    applyingCarbTimeRise = true
                    binding.carbTimeRiseCheckbox.isChecked = false
                    applyingCarbTimeRise = false
                }
            }
        }

        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            calculateInsulin()
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        aapsLogger.debug(LTag.APS, "Dialog opened: ${this.javaClass.simpleName}")
    }

    override fun onSaveInstanceState(savedInstanceState: Bundle) {
        super.onSaveInstanceState(savedInstanceState)
        savedInstanceState.putDouble("bg_input", binding.bgInput.value)
        savedInstanceState.putDouble("carbs_input", binding.carbsInput.value)
        savedInstanceState.putDouble("protein_input", binding.proteinInput.value)
        savedInstanceState.putDouble("fat_input", binding.fatInput.value)
        savedInstanceState.putDouble("warsaw_duration_input", binding.warsawDurationInput.value)
        savedInstanceState.putBoolean("split_fpu_bolus", binding.splitFpuBolusCheckbox.isChecked)
        savedInstanceState.putDouble("fpu_interval_minutes", binding.fpuIntervalInput.value)
        savedInstanceState.putDouble("correction_input", binding.correctionInput.value)
        savedInstanceState.putDouble("carb_time_input", binding.carbTimeInput.value)
        savedInstanceState.putBoolean("meal_calculator_mode", fixedInsulinPassedIntoWizard == null)
        savedInstanceState.putBoolean("detailed_settings", binding.detailedSettingsCheckbox.isChecked)
        savedInstanceState.putString("carbs_type", carbsType.name)
        if (fixedInsulinPassedIntoWizard != null) savedInstanceState.putDouble("fixed_insulin_input", binding.fixedInsulinInput.value)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        this.arguments?.let { bundle ->
            carbsPassedIntoWizard = bundle.getDouble("carbs_input")
            notesPassedIntoWizard = bundle.getString("notes_input") ?: ""
            fixedInsulinPassedIntoWizard = if (bundle.containsKey("fixed_insulin")) {
                bundle.getDouble("fixed_insulin").takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            } else null
        }
        if (savedInstanceState?.getBoolean("meal_calculator_mode") == true) fixedInsulinPassedIntoWizard = null

        dialog?.window?.requestFeature(Window.FEATURE_NO_TITLE)
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        isCancelable = true
        dialog?.setCanceledOnTouchOutside(false)

        _binding = DialogWizardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        loadCheckedStates()
        processCobCheckBox()
        // 2026-12-17, per explicit request: superbolus is no longer an option (as in v4). The box shows greyed out and unticked.
        binding.sbCheckbox.visibility = View.VISIBLE
        binding.sbCheckbox.isEnabled = false
        binding.sbCheckbox.isChecked = false
        binding.superBolusRow.visibility = View.GONE
        binding.notesLayout.root.visibility = preferences.get(BooleanKey.OverviewShowNotesInDialogs).toVisibility()

        val maxCarbs = constraintChecker.getMaxCarbsAllowed().value()
        val maxCorrection = constraintChecker.getMaxBolusAllowed().value()
        bolusStep = activePlugin.activePump.pumpDescription.bolusStep

        // Temporary max-bolus override for this one wizard session only — see originalSafetyMaxBolus's
        // own doc comment for why the revert lives in onDestroy() rather than here.
        originalSafetyMaxBolus = preferences.get(DoubleKey.SafetyMaxBolus)
        binding.maxBolusOverrideInput.setParams(
            originalSafetyMaxBolus, 0.1, 60.0, bolusStep.takeIf { it > 0.0 } ?: 0.05,
            decimalFormatter.pumpSupportedBolusFormat(activePlugin.activePump.pumpDescription.bolusStep), false, binding.okcancel.ok
        )
        binding.maxBolusOverrideInput.setOnValueChangedListener {
            preferences.put(DoubleKey.SafetyMaxBolus, binding.maxBolusOverrideInput.value)
            calculateInsulin()
        }

        if (profileFunction.getUnits() == GlucoseUnit.MGDL) {
            binding.bgInput.setParams(
                savedInstanceState?.getDouble("bg_input")
                    ?: 0.0, 0.0, 500.0, 1.0, DecimalFormat("0"), false, binding.okcancel.ok, timeTextWatcher
            )
        } else {
            binding.bgInput.setParams(
                savedInstanceState?.getDouble("bg_input")
                    ?: 0.0, 0.0, 30.0, 0.1, DecimalFormat("0.0"), false, binding.okcancel.ok, textWatcher
            )
        }
        binding.carbsInput.setParams(
            savedInstanceState?.getDouble("carbs_input")
                ?: 0.0, 0.0, maxCarbs.toDouble(), 1.0, DecimalFormat("0"), false, binding.okcancel.ok, textWatcher
        )
        // Protein: Warsaw-FPU carb-equivalent (protein×0.4), delivered separately from insulinFromCarbs
        // as a combined extended series with fat (see BolusWizard.warsawFpuPlan()) — own fixed 200g
        // upper bound, not tied to the carbs constraint.
        binding.proteinInput.setParams(
            savedInstanceState?.getDouble("protein_input")
                ?: 0.0, 0.0, 200.0, 1.0, DecimalFormat("0"), false, binding.okcancel.ok, textWatcher
        )
        // Fat: Warsaw-FPU carb-equivalent (fat×0.9), same treatment as protein above — same fixed
        // 200g upper bound as protein.
        binding.fatInput.setParams(
            savedInstanceState?.getDouble("fat_input")
                ?: 0.0, 0.0, 200.0, 1.0, DecimalFormat("0"), false, binding.okcancel.ok, textWatcher
        )
        // Protein+fat extended-series duration (2026-09-16): a direct per-bolus setting (see
        // BolusWizard.warsawDurationHours's own doc comment), not derived from FPU any more. Default
        // 5h; only meaningful when protein or fat is entered (warsawFpuPlan() returns null otherwise).
        binding.warsawDurationInput.setParams(
            savedInstanceState?.getDouble("warsaw_duration_input")
                ?: 5.0, 0.0, 24.0, 0.5, DecimalFormat("0.0"), false, binding.okcancel.ok, textWatcher
        )
        // Fat/Protein auto-fill from carbs (see proteinFatManuallyOverridden's own doc comment above):
        // carbsInput changing resets the override and re-runs the suggestion; proteinInput/fatInput
        // changing (while NOT applyingAutoFpu, i.e. a real user edit) marks it overridden so a later
        // carbs-driven recompute doesn't clobber it. unreliableSmbsCheckbox re-runs the suggestion with
        // its boosted ratio (only takes effect if not already manually overridden) and also auto-sets
        // wiz% to 90 (see calculateInsulin()'s own wizPercentForThisCalc).
        binding.carbsInput.setOnValueChangedListener {
            switchToMealCalculatorIfNeeded()
            proteinFatManuallyOverridden = false
            fatManuallyOverridden = false
            proteinManuallyOverridden = false
            autoFillProteinFatFromCarbs()
            calculateInsulin()
        }
        // Carb buttons (2026-12-15, per explicit request): the same steps as the Carbs dialog. Setting the value runs the carbs
        // listener above, so protein, fat and the dose follow.
        listOf(
            binding.carbsPlus1 to IntKey.OverviewCarbsButtonIncrement1,
            binding.carbsPlus2 to IntKey.OverviewCarbsButtonIncrement2,
            binding.carbsPlus3 to IntKey.OverviewCarbsButtonIncrement3
        ).forEach { (button, key) ->
            val step = preferences.get(key)
            val label = if (step > 0) "+$step" else step.toString()
            button.text = label
            button.contentDescription = rh.gs(R.string.wizard_carbs_button_description, label)
            button.setOnClickListener {
                binding.carbsInput.value = max(0.0, binding.carbsInput.value + step)
                binding.carbsInput.announceValue()
            }
        }
        binding.proteinInput.setOnValueChangedListener {
            if (!applyingAutoFpu) {
                proteinFatManuallyOverridden = true
                proteinManuallyOverridden = true
            }
        }
        binding.fatInput.setOnValueChangedListener {
            if (!applyingAutoFpu) {
                proteinFatManuallyOverridden = true
                fatManuallyOverridden = true
            }
        }
        // Starting state of the three FPU boxes comes from Overview > Bolus calculator defaults (2026-10-06, per explicit
        // request). Set BEFORE the listeners below attach, so opening the dialog does not trigger a recompute. Not remembered
        // between uses: every open starts from these defaults.
        binding.unreliableSmbsCheckbox.isChecked = preferences.get(BooleanKey.WizardDefaultUnreliableSmbs)
        binding.smallMealCheckbox.isChecked = preferences.get(BooleanKey.WizardDefaultSmallMeal)
        // 2026-11-05: the last OK's choice, not always ticked.
        binding.splitFpuBolusCheckbox.isChecked =
            savedInstanceState?.getBoolean("split_fpu_bolus", true) ?: preferences.get(BooleanKey.WizardSplitFpuBolus)
        binding.fpuIntervalInput.setParams(
            savedInstanceState?.getDouble("fpu_interval_minutes") ?: 30.0,
            30.0, 60.0, 1.0, DecimalFormat("0"), false, binding.okcancel.ok, textWatcher
        )
        binding.fpuIntervalRow.visibility = if (binding.splitFpuBolusCheckbox.isChecked) View.VISIBLE else View.GONE
        binding.splitFpuBolusCheckbox.setOnCheckedChangeListener { _, checked ->
            binding.fpuIntervalRow.visibility = if (checked && binding.detailedSettingsCheckbox.isChecked) View.VISIBLE else View.GONE
            calculateInsulin()
        }
        // Meal type: Bread / Cake / Pizza (see CarbsType). A new type re-runs the fat/protein suggestion (cake/pizza scale it).
        // A new run starts on the meal type of the last confirmed meal calculation (2026-11-12, per explicit request).
        carbsType = CarbsType.fromName(savedInstanceState?.getString("carbs_type") ?: preferences.get(StringNonKey.WizardCarbsType))
        binding.carbsTypeGroup.check(
            when (carbsType) {
                CarbsType.BREAD -> binding.carbsTypeBread.id
                CarbsType.CAKE  -> binding.carbsTypeCake.id
                CarbsType.PIZZA -> binding.carbsTypePizza.id
                CarbsType.VERY_FAST -> binding.carbsTypeVeryFast.id
            }
        )
        binding.carbsTypeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            carbsType = when (checkedId) {
                binding.carbsTypeCake.id  -> CarbsType.CAKE
                binding.carbsTypePizza.id -> CarbsType.PIZZA
                binding.carbsTypeVeryFast.id -> CarbsType.VERY_FAST
                else                      -> CarbsType.BREAD
            }
            autoFillProteinFatFromCarbs()
            calculateInsulin()
        }
        // Simple screen first, every time (2026-11-05, per explicit request); a rotation keeps the open screen.
        binding.detailedSettingsCheckbox.isChecked = savedInstanceState?.getBoolean("detailed_settings", false) ?: false
        binding.detailedSettingsCheckbox.setOnCheckedChangeListener { _, _ -> applySimpleMode() }
        binding.fpuIntervalInput.setOnValueChangedListener { calculateInsulin() }
        binding.autoFpuCheckbox.isChecked = preferences.get(BooleanKey.WizardDefaultAutoFpu)
        binding.unreliableSmbsCheckbox.setOnCheckedChangeListener { _, _ -> autoFillProteinFatFromCarbs(); calculateInsulin() }
        // Small meal (2026-10-05): halves the Fat/Protein auto-fill. Same behaviour as the unreliable box: re-runs the
        // suggestion (only takes effect while the boxes are not manually overridden) and recalculates.
        binding.smallMealCheckbox.setOnCheckedChangeListener { _, _ -> autoFillProteinFatFromCarbs(); calculateInsulin() }
        binding.giveRestLaterCheckbox.setOnCheckedChangeListener { _, _ -> calculateInsulin() }
        binding.giveRestWithSplitCheckbox.setOnCheckedChangeListener { _, _ -> calculateInsulin() }
        // Turning auto FPU off clears suggested grams but keeps fields edited by the user.
        // Turning it on fills both fields again.
        binding.autoFpuCheckbox.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                proteinFatManuallyOverridden = false
                fatManuallyOverridden = false
                proteinManuallyOverridden = false
                autoFillProteinFatFromCarbs()
            } else {
                applyingAutoFpu = true
                try {
                    if (!fatManuallyOverridden) binding.fatInput.value = 0.0
                    if (!proteinManuallyOverridden) binding.proteinInput.value = 0.0
                } finally {
                    applyingAutoFpu = false
                }
            }
            calculateInsulin()
        }

        // If there is no BG using % lower that 100% leads to high BGs
        // because loop doesn't add missing insulin
        var percentage = preferences.get(IntKey.OverviewBolusPercentage)
        val time = preferences.get(IntKey.OverviewResetBolusPercentageTime).toLong()
        persistenceLayer.getLastGlucoseValue().let {
            // if last value is older or there is no bg
            if (it != null) {
                if (it.timestamp < dateUtil.now() - T.mins(time).msecs())
                    percentage = 100
            } else percentage = 100
        }

        if (usePercentage) {
            calculatedPercentage = percentage
            binding.correctionInput.setParams(calculatedPercentage.toDouble(), 10.0, 200.0, 5.0, DecimalFormat("0"), false, binding.okcancel.ok, textWatcher)
            binding.correctionInput.value = calculatedPercentage.toDouble()
            binding.correctionUnit.text = "%"
        } else {
            binding.correctionInput.setParams(
                savedInstanceState?.getDouble("correction_input")
                    ?: 0.0,
                -maxCorrection,
                maxCorrection,
                bolusStep,
                decimalFormatter.pumpSupportedBolusFormat(activePlugin.activePump.pumpDescription.bolusStep),
                false,
                binding.okcancel.ok,
                textWatcher
            )
            binding.correctionUnit.text = rh.gs(app.aaps.core.ui.R.string.insulin_unit_shortname)
        }
        binding.carbTimeInput.setParams(
            savedInstanceState?.getDouble("carb_time_input")
                ?: 0.0, -60.0, 60.0, 5.0, DecimalFormat("0"), false, binding.okcancel.ok, timeTextWatcher
        )
        setupCarbTimeFromRise(savedInstanceState)
        handler.post { initDialog() }
        calculatedPercentage = preferences.get(IntKey.OverviewBolusPercentage)
        binding.percentUsed.text = rh.gs(app.aaps.core.ui.R.string.format_percent, calculatedPercentage)
        binding.percentUsed.visibility = (calculatedPercentage != 100 || usePercentage).toVisibility()

        // Walking Soon default: S30 moving (S5 OR watch only) AND BGL<6.0, not rising fast.
        // Leftover S60 does not pre-tick (10 Sep plane meal). Manual tick still covers
        // "about to walk" while quiet. Re-applied from calculateInsulin unless the user touched the box.
        applyWalkingSoonDefault(
            carbs = (savedInstanceState?.getDouble("carbs_input") ?: carbsPassedIntoWizard).toInt(),
            protein = savedInstanceState?.getDouble("protein_input")?.toInt() ?: 0,
            fat = savedInstanceState?.getDouble("fat_input")?.toInt() ?: 0,
            bgInput = savedInstanceState?.getDouble("bg_input") ?: 0.0
        )
        // ok button
        binding.okcancel.ok.setOnClickListener {
            if (okClicked) {
                aapsLogger.debug(LTag.UI, "guarding: ok already clicked")
            } else {
                okClicked = true
                // Always a fresh calculation here, as before the speed-up
                calcHandler.removeCallbacks(calcRunnable)
                calculateInsulinNow()
                saveRememberedTicks()
                wizard?.manualSplitBolusEnabled = binding.splitBolusCheckbox.isChecked
                wizard?.manualSplitBolusIntervalMins = binding.splitBolusIntervalInput.value.toInt().coerceIn(1, 60)
                // Insulin-only mode: the typed dose replaces the suggestion (max bolus and the split still apply)
                fixedInsulin()?.let { wizard?.useFixedInsulin(it) }
                // walkingSoon itself is NOT set here (unlike manualSplitBolusEnabled above): it has to be
                // known at calculateInsulin()'s doCalc() call (below/live via onCheckedChanged) since it
                // changes the CALCULATED total, not just how an already-calculated dose gets delivered.
                context?.let { context ->
                    wizard?.confirmAndExecute(context)
                }
                aapsLogger.debug(LTag.APS, "Dialog ok pressed: ${this.javaClass.simpleName}")
            }
            dismiss()
        }
        binding.bgCheckboxIcon.setOnClickListener { binding.bgCheckbox.isChecked = !binding.bgCheckbox.isChecked }
        binding.ttCheckboxIcon.setOnClickListener { binding.ttCheckbox.isChecked = !binding.ttCheckbox.isChecked }
        binding.trendCheckboxIcon.setOnClickListener { binding.bgTrendCheckbox.isChecked = !binding.bgTrendCheckbox.isChecked }
        binding.cobCheckboxIcon.setOnClickListener { binding.cobCheckbox.isChecked = !binding.cobCheckbox.isChecked; processCobCheckBox(); }
        binding.iobCheckboxIcon.setOnClickListener { binding.iobCheckbox.isChecked = !binding.iobCheckbox.isChecked; processIobCheckBox(); }
        // cancel button
        binding.okcancel.cancel.setOnClickListener {
            aapsLogger.debug(LTag.APS, "Dialog canceled: ${this.javaClass.simpleName}")
            dismiss()
        }
        // checkboxes
        binding.bgCheckbox.setOnCheckedChangeListener(::onCheckedChanged)
        binding.ttCheckbox.setOnCheckedChangeListener(::onCheckedChanged)
        binding.cobCheckbox.setOnCheckedChangeListener(::onCheckedChanged)
        binding.iobCheckbox.setOnCheckedChangeListener(::onCheckedChanged)
        binding.bgTrendCheckbox.setOnCheckedChangeListener(::onCheckedChanged)
        binding.sbCheckbox.setOnCheckedChangeListener(::onCheckedChanged)
        binding.walkingSoonCheckbox.setOnCheckedChangeListener { _, _ ->
            if (!applyingWalkingSoonDefault) walkingSoonUserOverride = true
            calculateInsulin()
        }

        val showCalc = preferences.get(BooleanKey.WizardCalculationVisible)
        binding.delimiter.visibility = showCalc.toVisibility()
        binding.result.visibility = showCalc.toVisibility()
        binding.calculationCheckbox.isChecked = showCalc
        binding.calculationCheckbox.setOnCheckedChangeListener { _, isChecked ->
            run {
                preferences.put(BooleanKey.WizardCalculationVisible, isChecked)
                binding.delimiter.visibility = (isChecked && binding.detailedSettingsCheckbox.isChecked).toVisibility()
                binding.result.visibility = (isChecked && binding.detailedSettingsCheckbox.isChecked).toVisibility()
                processEnabledIcons()
            }
        }

        processEnabledIcons()

        binding.correctionPercent.setOnCheckedChangeListener { _, isChecked ->
            run {
                preferences.put(BooleanKey.WizardCorrectionPercent, isChecked)
                binding.correctionUnit.text = if (isChecked) "%" else rh.gs(app.aaps.core.ui.R.string.insulin_unit_shortname)
                usePercentage = binding.correctionPercent.isChecked
                if (usePercentage) {
                    binding.correctionInput.setParams(calculatedPercentage.toDouble(), 10.0, 200.0, 5.0, DecimalFormat("0"), false, binding.okcancel.ok, textWatcher)
                    binding.correctionInput.customContentDescription = rh.gs(R.string.a11_correction_percentage)
                } else {
                    binding.correctionInput.setParams(
                        savedInstanceState?.getDouble("correction_input")
                            ?: 0.0, -maxCorrection, maxCorrection, bolusStep, decimalFormatter.pumpSupportedBolusFormat(activePlugin.activePump.pumpDescription.bolusStep), false, binding.okcancel.ok,
                        textWatcher
                    )
                    binding.correctionInput.customContentDescription = rh.gs(R.string.a11_correction_units)
                }
                binding.correctionInput.updateA11yDescription()
                binding.correctionInput.value = if (usePercentage) calculatedPercentage.toDouble() else Round.roundTo(calculatedCorrection, bolusStep)
            }
        }
        // profile
        binding.profileList.onItemClickListener = AdapterView.OnItemClickListener { _, _, _, _ -> calculateInsulin() }
        // bus
        disposable += rxBus
            .toObservable(EventAutosensCalculationFinished::class.java)
            .observeOn(aapsSchedulers.main)
            .subscribe({ calculateInsulin() }, fabricPrivacy::logException)
        setA11yLabels()
        setupInsulinOnlyMode(savedInstanceState)
        applySimpleMode()
    }

    // Simple screen (2026-11-05, per explicit request): carbs (or the insulin to give), the meal type, Walking soon, Split FPU,
    // Auto fat/protein and Detailed settings. Everything hidden still counts, from the last OK's ticks and the automatic
    // rules. Ticking Detailed settings shows the full screen; unticking it returns here.
    private fun applySimpleMode() {
        _binding ?: return
        val detailed = binding.detailedSettingsCheckbox.isChecked
        val insulinOnly = fixedInsulinPassedIntoWizard != null
        val showIf = { show: Boolean -> if (show) View.VISIBLE else View.GONE }
        listOf(
            binding.maxBolusOverrideRow, binding.spacer, binding.bgRow, binding.proteinRow, binding.fatRow, binding.mealExtrasRow,
            binding.warsawDurationRow, binding.warsawWarningRow, binding.pendingWarningRow, binding.correctionRow, binding.carbTimeRow,
            binding.calculationCheckbox
        ).forEach { it.visibility = showIf(detailed) }
        binding.carbTimeRiseRow.visibility = showIf(detailed && carbTimeRiseEstimate != null)
        binding.fpuIntervalRow.visibility = showIf(detailed && binding.splitFpuBolusCheckbox.isChecked)
        binding.notesLayout.root.visibility = showIf(detailed && preferences.get(BooleanKey.OverviewShowNotesInDialogs))
        binding.delimiter.visibility = showIf(detailed && binding.calculationCheckbox.isChecked)
        binding.result.visibility = showIf(detailed && binding.calculationCheckbox.isChecked)
        // Insulin only: the dose and the carbs (entering carbs switches to the meal calculator); the meal boxes come back then.
        val mealInputs = detailed || !insulinOnly
        binding.carbsRow.visibility = View.VISIBLE
        binding.carbsTypeRow.visibility = showIf(!insulinOnly)
        listOf(binding.splitFpuBolusCheckbox, binding.autoFpuCheckbox, binding.walkingSoonCheckbox)
            .forEach { it.visibility = showIf(mealInputs) }
        processEnabledIcons()
    }

    // The ticks the next run starts from (2026-11-05, per explicit request), saved on OK of a meal calculation. A typed
    // insulin-only dose turns the meal boxes off, so it saves nothing. Trend and COB are already saved when changed.
    private fun saveRememberedTicks() {
        if (fixedInsulin() != null) return
        preferences.put(BooleanKey.WizardIncludeBg, binding.bgCheckbox.isChecked)
        preferences.put(BooleanKey.WizardIncludeIob, binding.iobCheckbox.isChecked)
        preferences.put(BooleanKey.WizardSplitFpuBolus, binding.splitFpuBolusCheckbox.isChecked)
        preferences.put(BooleanKey.WizardDelayFpuInsteadOfCancel, binding.delayFpuCheckbox.isChecked)
        preferences.put(BooleanKey.WizardGiveRestLater, binding.giveRestLaterCheckbox.isChecked)
        preferences.put(BooleanKey.WizardGiveRestWithSplit, binding.giveRestWithSplitCheckbox.isChecked)
        preferences.put(BooleanKey.WizardDefaultUnreliableSmbs, binding.unreliableSmbsCheckbox.isChecked)
        preferences.put(BooleanKey.WizardDefaultSmallMeal, binding.smallMealCheckbox.isChecked)
        preferences.put(BooleanKey.WizardDefaultAutoFpu, binding.autoFpuCheckbox.isChecked)
        preferences.put(StringNonKey.WizardCarbsType, carbsType.name)
    }

    // The typed dose in insulin-only mode, else null
    private fun fixedInsulin(): Double? =
        if (fixedInsulinPassedIntoWizard == null || _binding == null) null else binding.fixedInsulinInput.value

    // Start with a manual dose. Entering carbs switches this session to the full meal calculator.
    private fun setupInsulinOnlyMode(savedInstanceState: Bundle?) {
        val fixed = fixedInsulinPassedIntoWizard ?: return
        binding.fixedInsulinRow.visibility = View.VISIBLE
        binding.fixedInsulinInfo.visibility = View.VISIBLE
        binding.fixedInsulinInput.setParams(
            savedInstanceState?.getDouble("fixed_insulin_input") ?: fixed, 0.0, 60.0, bolusStep.takeIf { it > 0.0 } ?: 0.05,
            decimalFormatter.pumpSupportedBolusFormat(activePlugin.activePump.pumpDescription.bolusStep), false, binding.okcancel.ok
        )
        binding.fixedInsulinInput.setOnValueChangedListener { calculateInsulin() }
        // Meal extras and Walking soon off: they change how a calculated dose is given, not a typed one
        walkingSoonUserOverride = true
        binding.walkingSoonCheckbox.isChecked = false
        binding.unreliableSmbsCheckbox.isChecked = false
        binding.smallMealCheckbox.isChecked = false
        binding.autoFpuCheckbox.isChecked = false
        listOf(
            binding.bgCheckbox, binding.ttCheckbox, binding.bgTrendCheckbox, binding.iobCheckbox, binding.cobCheckbox, binding.sbCheckbox,
            binding.bgCheckboxIcon, binding.ttCheckboxIcon, binding.trendCheckboxIcon, binding.iobCheckboxIcon, binding.cobCheckboxIcon,
            binding.walkingSoonCheckbox, binding.unreliableSmbsCheckbox, binding.smallMealCheckbox, binding.autoFpuCheckbox, binding.splitFpuBolusCheckbox,
            binding.delayFpuCheckbox, binding.giveRestLaterCheckbox, binding.giveRestWithSplitCheckbox, binding.fpuIntervalInput, binding.proteinInput, binding.fatInput, binding.warsawDurationInput, binding.correctionInput,
            binding.correctionPercent
        ).forEach { it.lockForInsulinOnly() }
        insulinOnlyControlsReady = true
        calculateInsulin()
    }

    private fun View.lockForInsulinOnly() {
        insulinOnlyControlStates.putIfAbsent(this, isEnabled to alpha)
        isEnabled = false
        alpha = 0.5f
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).lockForInsulinOnly()
    }

    private fun switchToMealCalculatorIfNeeded() {
        if (!insulinOnlyControlsReady || fixedInsulinPassedIntoWizard == null || binding.carbsInput.value <= 0.0) return
        switchingToMealCalculator = true
        try {
            // Clear the manual override before restoring controls: OK must now use the meal calculation.
            fixedInsulinPassedIntoWizard = null
            arguments?.remove("fixed_insulin")
            binding.fixedInsulinRow.visibility = View.GONE
            binding.fixedInsulinInfo.visibility = View.GONE
            insulinOnlyControlStates.forEach { (view, state) ->
                view.isEnabled = state.first
                view.alpha = state.second
            }
            insulinOnlyControlStates.clear()
            insulinOnlyControlsReady = false
            walkingSoonUserOverride = false
            binding.unreliableSmbsCheckbox.isChecked = preferences.get(BooleanKey.WizardDefaultUnreliableSmbs)
            binding.smallMealCheckbox.isChecked = preferences.get(BooleanKey.WizardDefaultSmallMeal)
            binding.autoFpuCheckbox.isChecked = preferences.get(BooleanKey.WizardDefaultAutoFpu)
            binding.ttCheckbox.isEnabled = binding.bgCheckbox.isChecked && persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) != null
            processEnabledIcons()
            proteinFatManuallyOverridden = false
            autoFillProteinFatFromCarbs()
        } finally {
            switchingToMealCalculator = false
        }
        applySimpleMode()
    }

    private fun setA11yLabels() {
        binding.bgInputLabel.labelFor = binding.bgInput.editTextId
        binding.carbsInputLabel.labelFor = binding.carbsInput.editTextId
        binding.proteinInputLabel.labelFor = binding.proteinInput.editTextId
        binding.fatInputLabel.labelFor = binding.fatInput.editTextId
        binding.correctionInputLabel.labelFor = binding.correctionInput.editTextId
        binding.carbTimeInputLabel.labelFor = binding.carbTimeInput.editTextId
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Unconditional revert of the max-bolus override — runs on every exit path (OK, Cancel, back,
        // swipe-dismiss, or the onResume() protection-check auto-cancel), so a temporary raise for this
        // one bolus can never accidentally stick around for the next one.
        preferences.put(DoubleKey.SafetyMaxBolus, originalSafetyMaxBolus)
        disposable.clear()
        handler.removeCallbacksAndMessages(null)
        handler.looper.quitSafely()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        calcHandler.removeCallbacks(calcRunnable)
        _binding = null
        insulinOnlyControlStates.clear()
        insulinOnlyControlsReady = false
    }

    private fun onCheckedChanged(buttonView: CompoundButton, @Suppress("unused") state: Boolean) {
        if (buttonView.id == binding.cobCheckbox.id && !applyingCobRecentDefault) cobRecentUserOverride = true
        saveCheckedStates()
        binding.ttCheckbox.isEnabled = binding.bgCheckbox.isChecked && persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) != null
        binding.ttCheckboxIcon.visibility = binding.ttCheckbox.isEnabled.toVisibility()
        if (buttonView.id == binding.cobCheckbox.id)
            processCobCheckBox()
        if (buttonView.id == binding.iobCheckbox.id)
            processIobCheckBox()
        processEnabledIcons()
        calculateInsulin()
    }

    private fun processCobCheckBox() {
        if (binding.cobCheckbox.isChecked) {
            binding.iobCheckbox.isChecked = true
        }
    }

    private fun processIobCheckBox() {
        if (!binding.iobCheckbox.isChecked) {
            binding.cobCheckbox.isChecked = false
        }
    }

    private fun processEnabledIcons() {
        binding.bgCheckboxIcon.isChecked = binding.bgCheckbox.isChecked
        binding.ttCheckboxIcon.isChecked = binding.ttCheckbox.isChecked
        binding.trendCheckboxIcon.isChecked = binding.bgTrendCheckbox.isChecked
        binding.iobCheckboxIcon.isChecked = binding.iobCheckbox.isChecked
        binding.cobCheckboxIcon.isChecked = binding.cobCheckbox.isChecked

        binding.bgCheckboxIcon.alpha = if (binding.bgCheckbox.isChecked) 1.0f else 0.2f
        binding.ttCheckboxIcon.alpha = if (binding.ttCheckbox.isChecked) 1.0f else 0.2f
        binding.trendCheckboxIcon.alpha = if (binding.bgTrendCheckbox.isChecked) 1.0f else 0.2f
        binding.iobCheckboxIcon.alpha = if (binding.iobCheckbox.isChecked) 1.0f else 0.2f
        binding.cobCheckboxIcon.alpha = if (binding.cobCheckbox.isChecked) 1.0f else 0.2f

        binding.bgCheckboxIcon.visibility = binding.calculationCheckbox.isChecked.not().toVisibility()
        binding.ttCheckboxIcon.visibility = (binding.calculationCheckbox.isChecked.not() && binding.ttCheckbox.isEnabled).toVisibility()
        binding.trendCheckboxIcon.visibility = binding.calculationCheckbox.isChecked.not().toVisibility()
        binding.iobCheckboxIcon.visibility = binding.calculationCheckbox.isChecked.not().toVisibility()
        binding.cobCheckboxIcon.visibility = binding.calculationCheckbox.isChecked.not().toVisibility()
        binding.checkboxRow.visibility = (binding.calculationCheckbox.isChecked.not() && binding.detailedSettingsCheckbox.isChecked).toVisibility()
    }

    private fun saveCheckedStates() {
        if (!applyingCobRecentDefault) preferences.put(BooleanKey.WizardIncludeCob, binding.cobCheckbox.isChecked)
        preferences.put(BooleanKey.WizardIncludeTrend, binding.bgTrendCheckbox.isChecked)
        preferences.put(BooleanKey.WizardCorrectionPercent, binding.correctionPercent.isChecked)
    }

    private fun loadCheckedStates() {
        // 2026-11-05: BG, IOB, superbolus and the FPU retry box start from the last OK, like trend and COB.
        binding.bgCheckbox.isChecked = preferences.get(BooleanKey.WizardIncludeBg)
        binding.iobCheckbox.isChecked = preferences.get(BooleanKey.WizardIncludeIob)
        binding.sbCheckbox.isChecked = false
        binding.delayFpuCheckbox.isChecked = preferences.get(BooleanKey.WizardDelayFpuInsteadOfCancel)
        binding.giveRestLaterCheckbox.isChecked = preferences.get(BooleanKey.WizardGiveRestLater)
        binding.giveRestWithSplitCheckbox.isChecked = preferences.get(BooleanKey.WizardGiveRestWithSplit)
        binding.bgTrendCheckbox.isChecked = preferences.get(BooleanKey.WizardIncludeTrend)
        binding.cobCheckbox.isChecked = preferences.get(BooleanKey.WizardIncludeCob)
        // Opens with the % tick on every time (the Corr box then shows the wizard percentage), as requested 8 Oct 2026;
        // it is no longer restored from the last use. Unticking it during use still switches the box to units.
        usePercentage = true
        binding.correctionPercent.isChecked = usePercentage
    }

    private fun valueToUnitsToString(value: Double, units: String): String =
        if (units == GlucoseUnit.MGDL.asText) decimalFormatter.to0Decimal(value)
        else decimalFormatter.to1Decimal(value * Constants.MGDL_TO_MMOLL)

    private fun initDialog() {
        val profile = profileFunction.getProfile()
        val profileStore = activePlugin.activeProfileSource.profile
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())

        if (profile == null || profileStore == null) {
            ToastUtils.errorToast(ctx, app.aaps.core.ui.R.string.noprofile)
            dismiss()
            return
        }

        // IOB calculation
        val bolusIob = iobCobCalculator.calculateIobFromBolus().round()
        val basalIob = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()

        runOnUiThread {
            _binding ?: return@runOnUiThread
            if (carbsPassedIntoWizard != 0.0) {
                binding.carbsInput.value = carbsPassedIntoWizard
            }
            if (notesPassedIntoWizard.isNotBlank()) {
                binding.notesLayout.notes.setText(notesPassedIntoWizard)
            }

            val profileList: ArrayList<CharSequence> = profileStore.getProfileList()
            profileList.add(0, rh.gs(app.aaps.core.ui.R.string.active))
            context?.let { context ->
                binding.profileList.setAdapter(ArrayAdapter(context, app.aaps.core.ui.R.layout.spinner_centered, profileList))
                binding.profileList.setText(profileList[0], false)
            }

            val units = profileFunction.getUnits()
            binding.bgUnits.text = units.asText
            binding.bgInput.step = if (units == GlucoseUnit.MGDL) 1.0 else 0.1

            // Set BG if not old
            binding.bgInput.value = iobCobCalculator.ads.actualBg()?.valueToUnits(units) ?: 0.0

            binding.ttCheckbox.isEnabled = tempTarget != null
            binding.ttCheckboxIcon.visibility = binding.ttCheckbox.isEnabled.toVisibility()
            binding.iobInsulin.text = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, -bolusIob.iob - basalIob.basaliob)

            calculateInsulin()
        }
    }

    // 2026-10-24, per explicit request: hard walking (S30 >= 1000) up to BG 10.0, light walking (S15 >= 200) below BG 8.0,
    // never while rising fast; see WizardActivitySteps.walkingSoonDefault. Leftover S60 never counts. Quiet / seated meals
    // stay off. carbs/protein/fat unused here; kept so calculateInsulin can re-apply when those fields change. Manual
    // tick/untick wins for the rest of the dialog.
    @Suppress("UNUSED_PARAMETER")
    private fun computeWalkingSoonDefault(carbs: Int, protein: Int, fat: Int, bgInput: Double): Boolean? {
        val gs = glucoseStatusProvider.getGlucoseStatusData()
        val bgMgdl = if (bgInput > 0.0) profileUtil.convertToMgdl(bgInput, profileFunction.getUnits())
        else gs?.glucose ?: 999.0
        return WizardActivitySteps.walkingSoonDefault(stepCountSource, dateUtil.now(), bgMgdl, gs?.delta ?: 0.0)
    }

    // Carb time pre-filled from the rise the wizard is opened in (CarbTimeFromRise). Computed once when the dialog opens (not on
    // rotation restore, which keeps whatever was typed); the row is hidden when there is no estimate.
    private fun setupCarbTimeFromRise(savedInstanceState: Bundle?) {
        val estimate = if (savedInstanceState == null) CarbTimeFromRise.estimate(persistenceLayer, dateUtil.now()) else null
        carbTimeRiseEstimate = estimate
        if (estimate == null) {
            binding.carbTimeRiseRow.visibility = View.GONE
            return
        }
        binding.carbTimeRiseRow.visibility = View.VISIBLE
        binding.carbTimeRiseCheckbox.text =
            "Carb time from rise (began ~${estimate.minutesSinceOnset} min ago, +${CarbTimeFromRise.LAG_MINUTES} min lag: ${estimate.offsetMinutes} min)"
        binding.carbTimeRiseCheckbox.setOnCheckedChangeListener { _, checked ->
            if (applyingCarbTimeRise) return@setOnCheckedChangeListener
            applyingCarbTimeRise = true
            binding.carbTimeInput.value = if (checked) estimate.offsetMinutes.toDouble() else 0.0
            applyingCarbTimeRise = false
            calculateInsulin()
        }
        applyingCarbTimeRise = true
        binding.carbTimeRiseCheckbox.isChecked = true
        binding.carbTimeInput.value = estimate.offsetMinutes.toDouble()
        applyingCarbTimeRise = false
    }

    private fun applyWalkingSoonDefault(carbs: Int, protein: Int, fat: Int, bgInput: Double) {
        if (walkingSoonUserOverride || applyingWalkingSoonDefault) return
        val want = computeWalkingSoonDefault(carbs, protein, fat, bgInput) ?: return
        if (binding.walkingSoonCheckbox.isChecked == want) return
        applyingWalkingSoonDefault = true
        binding.walkingSoonCheckbox.isChecked = want
        applyingWalkingSoonDefault = false
    }

    // BG for the low-BG defaults below: the wizard BG box when it has a value, else the latest CGM value.
    private fun lowBgRuleMgdl(bgInput: Double): Double {
        val gs = glucoseStatusProvider.getGlucoseStatusData()
        return if (bgInput > 0.0) profileUtil.convertToMgdl(bgInput, profileFunction.getUnits())
        else gs?.glucose ?: 999.0
    }

    // COB box default (2026-09-24): BGL<6.0, a normal bolus / carb entry within 60 min and BGL<6.0 since -> unticked
    // (COB would re-count carbs that entry's bolus already covered). When the rule stops applying the box
    // returns to the user's saved WizardIncludeCob. Manual tick/untick wins for the rest of the session.
    private fun applyCobRecentDefault(bgInput: Double) {
        if (cobRecentUserOverride || applyingCobRecentDefault) return
        val rule = WizardRecentEntry.lowBgRecentEntry(persistenceLayer, dateUtil.now(), lowBgRuleMgdl(bgInput))
        val want = if (rule) false else preferences.get(BooleanKey.WizardIncludeCob)
        if (binding.cobCheckbox.isChecked == want) return
        applyingCobRecentDefault = true
        binding.cobCheckbox.isChecked = want
        applyingCobRecentDefault = false
    }

    // Fat/Protein auto-fill from carbs (2026-10-02, per explicit request, matching KMP's fpuInstead/
    // unreliableSmb ratios applied directly against the FULL entered carbs -- no meal-type/extended-
    // carb-percentage concept ported, parked for later per that same discussion). No-op once the user
    // has directly edited either box (proteinFatManuallyOverridden) -- see that field's own doc comment.
    private fun autoFillProteinFatFromCarbs() {
        if (proteinFatManuallyOverridden || !binding.autoFpuCheckbox.isChecked) return
        // Ratios in MealFpuFromCarbs, shared with QuickWizard buttons.
        val (newFat, newProtein) = MealFpuFromCarbs.fatProtein(
            binding.carbsInput.value, binding.unreliableSmbsCheckbox.isChecked, binding.smallMealCheckbox.isChecked, carbsType.eCarbsPercent
        )
        applyingAutoFpu = true
        binding.fatInput.value = newFat.toDouble()
        binding.proteinInput.value = newProtein.toDouble()
        applyingAutoFpu = false
    }

    // WizardDropTrendCaution's live check -- see that object's own doc comment for the full rule and the real
    // episode that motivated it. Shared with QuickWizard buttons. 1.0 = no caution, 0.5 = the full cut.
    private fun dropTrendCautionScale(bgMgdl: Double): Double =
        WizardDropTrendCaution.scaleNow(bgMgdl, glucoseStatusProvider, preferences, iobCobCalculator, persistenceLayer, dateUtil)

    /**
     * Speed-up (2026-12-15, per explicit request): one carb +/- tap changed the text, the value and the auto-filled protein
     * and fat, and each change ran the whole calculation on the screen's thread, about 4 times per tap. Slow on an A15. Now a
     * change asks for one calculation [CALC_DELAY_MS] after the last change. OK calculates at once.
     */
    private fun calculateInsulin() {
        calcHandler.removeCallbacks(calcRunnable)
        calcHandler.postDelayed(calcRunnable, CALC_DELAY_MS)
    }

    @SuppressLint("SetTextI18n")
    private fun calculateInsulinNow() {
        if (switchingToMealCalculator) return
        switchToMealCalculatorIfNeeded()
        val profileStore = activePlugin.activeProfileSource.profile ?: return // not initialized yet
        var profileName = binding.profileList.text.toString()
        val specificProfile: Profile?
        if (profileName == rh.gs(app.aaps.core.ui.R.string.active)) {
            specificProfile = profileFunction.getProfile()
            profileName = profileFunction.getProfileName()
        } else
            specificProfile = profileStore.getSpecificProfile(profileName)?.let { ProfileSealed.Pure(it, activePlugin) }

        if (specificProfile == null) return

        // Entered values
        val usePercentage = binding.correctionPercent.isChecked
        var bg = SafeParse.stringToDouble(binding.bgInput.text)
        val carbs = SafeParse.stringToInt(binding.carbsInput.text)
        val protein = SafeParse.stringToInt(binding.proteinInput.text)
        val fat = SafeParse.stringToInt(binding.fatInput.text)
        applyWalkingSoonDefault(carbs, protein, fat, bg)
        applyCobRecentDefault(bg)
        val correction = if (!usePercentage) {
            if (Round.roundTo(calculatedCorrection, bolusStep) == SafeParse.stringToDouble(binding.correctionInput.text))
                calculatedCorrection
            else
                SafeParse.stringToDouble(binding.correctionInput.text)
        } else
            0.0
        val percentageCorrection = if (usePercentage) {
            if (calculatedPercentage == SafeParse.stringToInt(binding.correctionInput.text))
                calculatedPercentage
            else
                SafeParse.stringToInt(binding.correctionInput.text)
        } else
            preferences.get(IntKey.OverviewBolusPercentage).toDouble()
        val carbsAfterConstraint = constraintChecker.applyCarbsConstraints(ConstraintObject(carbs, aapsLogger)).value()
        if (abs(carbs - carbsAfterConstraint) > 0.01) {
            binding.carbsInput.value = 0.0
            ToastUtils.warnToast(ctx, R.string.carbs_constraint_applied)
            return
        }

        val carbTime = SafeParse.stringToInt(binding.carbTimeInput.text)
        // Meal type (see CarbsType): the carbs given and bolused now, and with eCarbs (split FPU unticked) the cake/pizza
        // share entered as extended carbs on OK. Unreliable SMBs with split FPU keep all carbs now, as v4.
        val splitFpu = binding.splitFpuBolusCheckbox.isChecked
        val carbsNow = if (splitFpu && binding.unreliableSmbsCheckbox.isChecked) carbsAfterConstraint else carbsType.carbsNow(carbsAfterConstraint)
        val mealECarbs = if (splitFpu) 0 else carbsType.eCarbs(carbsAfterConstraint)
        binding.carbsTypeInfo.text = when {
            carbsType == CarbsType.BREAD -> rh.gs(R.string.wizard_carbs_type_bread_desc)
            // Says what the choice does to the loop, because that is the whole point of this one (2026-12-17).
            carbsType == CarbsType.VERY_FAST -> rh.gs(R.string.wizard_carbs_type_very_fast_desc, FAST_CARBS_BLOCK_MINUTES)
            else                         -> rh.gs(if (carbsType == CarbsType.CAKE) R.string.wizard_carbs_type_cake_desc else R.string.wizard_carbs_type_pizza_desc) + " " +
                when {
                    !splitFpu                          -> rh.gs(R.string.wizard_carbs_type_split_ecarbs, carbsNow, mealECarbs, carbsType.eCarbsDelayMinutes + carbTime, carbsType.eCarbsDurationHours)
                    binding.autoFpuCheckbox.isChecked -> rh.gs(R.string.wizard_carbs_type_split_fpu, carbsNow)
                    else                               -> rh.gs(R.string.wizard_carbs_type_split_fpu_no_auto, carbsNow)
                }
        }

        bg = if (binding.bgCheckbox.isChecked) bg else 0.0
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())

        // COB
        var cob = 0.0
        if (binding.cobCheckbox.isChecked) {
            val cobInfo = iobCobCalculator.getCobInfo("Wizard COB")
            cobInfo.displayCob?.let { cob = it }
        }

        // unreliableSmbsCheckbox auto-sets wiz% to 90 for THIS calculation only (per explicit request) --
        // does not touch the standing IntKey.OverviewBolusPercentage preference, so every other dose is
        // unaffected.
        val unreliableSmbs = binding.unreliableSmbsCheckbox.isChecked
        val standingPercent = if (unreliableSmbs) MealFpuFromCarbs.UNRELIABLE_WIZ_PERCENT else preferences.get(IntKey.OverviewBolusPercentage)
        // BG band percent (2026-12-17, per explicit request, see WizardBgBand): replaces the standing percent; with Unreliable
        // SMBs it can only lower it.
        val ruleBgMgdl = lowBgRuleMgdl(bg)
        val bgBandPercent = WizardBgBand.percentNow(ruleBgMgdl, glucoseStatusProvider, iobCobCalculator)
        var wizPercentForThisCalc = WizardBgBand.startPercent(standingPercent, bgBandPercent, onlyLower = unreliableSmbs)
        // WizardDropTrendCaution (2026-09-30): same calc-scoped-only override, takes whichever of the two
        // is MORE conservative (lower) rather than replacing the checkbox's own value.
        // 2026-12-17: worked out from the standing percent, not the band's, so the two cuts do not stack (the lower one wins).
        val dropTrendCautionScale = dropTrendCautionScale(ruleBgMgdl)
        val dropTrendCautionActive = dropTrendCautionScale < 1.0
        // The percent without any cut: the band's when it raised it, else the standing one. What the band or the caution cut
        // below it is given later ("Give rest later").
        val percentBeforeCaution = max(wizPercentForThisCalc, standingPercent)
        if (dropTrendCautionActive)
            wizPercentForThisCalc = min(wizPercentForThisCalc, WizardDropTrendCaution.scaledWizPercent(standingPercent, dropTrendCautionScale))
        val percentCutActive = dropTrendCautionActive || wizPercentForThisCalc < percentBeforeCaution
        // 2026-10-22, per explicit request: the caution cuts the max bolus too, for this calculation (by the same scale). The stepper keeps
        // its own value; the confirmation reads this one, and onDestroy puts the real setting back.
        val stepperMax = binding.maxBolusOverrideInput.value
        // Written only when it changes (2026-12-15): every write told the preference listeners, on every calculation
        val maxBolusForCalc =
            if (dropTrendCautionActive) WizardDropTrendCaution.scaledMaxBolus(stepperMax, bolusStep, dropTrendCautionScale) else stepperMax
        if (preferences.get(DoubleKey.SafetyMaxBolus) != maxBolusForCalc) preferences.put(DoubleKey.SafetyMaxBolus, maxBolusForCalc)
        wizard = bolusWizardProvider.get().doCalc(
            specificProfile, profileName, tempTarget, carbsNow, cob, bg, correction, wizPercentForThisCalc,
            binding.bgCheckbox.isChecked,
            binding.cobCheckbox.isChecked,
            binding.iobCheckbox.isChecked,
            binding.iobCheckbox.isChecked,
            false, // superbolus: no longer an option (2026-12-17)
            binding.ttCheckbox.isChecked,
            binding.bgTrendCheckbox.isChecked,
            binding.alarm.isChecked,
            binding.notesLayout.notes.text.toString(),
            carbTime,
            usePercentage = usePercentage,
            totalPercentage = percentageCorrection.toDouble(),
            // Original eCarbs mode has no extra insulin plan for fat/protein.
            protein = if (binding.splitFpuBolusCheckbox.isChecked) protein else 0,
            fat = if (binding.splitFpuBolusCheckbox.isChecked) fat else 0,
            walkingSoon = binding.walkingSoonCheckbox.isChecked,
            carbsType = carbsType
        )
        // Give rest later (2026-11-12, per explicit request, from v4): the part the falling-BG caution cut from this dose is
        // given later in the protein/fat series. Not in insulin-only mode, where the typed dose is what is given.
        // Only what the caution really removed: with the % box ticked the box's own % is used, so nothing is held back there.
        if (percentCutActive && binding.giveRestLaterCheckbox.isChecked && fixedInsulin() == null) {
            val standingWithoutCaution = if (usePercentage) percentageCorrection.toDouble() else percentBeforeCaution.toDouble()
            wizard?.let { w -> w.addLaterUnits(w.percentCutHeldBack(standingWithoutCaution)) }
        }

        wizard?.let { wizard ->
            // Set before anything below reads warsawFpuPlan() (the live preview does, further down) --
            // see BolusWizard.warsawDurationHours's own doc comment.
            wizard.warsawDurationHours = binding.warsawDurationInput.value
            wizard.fpuIntervalMinutes = binding.fpuIntervalInput.value.toInt().coerceIn(30, 60)
            // Ticked (default): a protein/fat part that fails a due-time check is re-checked every 10 min, not cancelled.
            wizard.delayFpuInsteadOfCancel = binding.delayFpuCheckbox.isChecked
            // See dropTrendCautionApplied's own doc comment -- a fourth DelayedBolusWorker trigger reason.
            wizard.dropTrendCautionScale = dropTrendCautionScale
            // The percent without the caution: the % box's own percent when ticked (the caution does not cut it then).
            wizard.cautionStandingPercent = if (usePercentage) percentageCorrection.toDouble() else percentBeforeCaution.toDouble()
            wizard.giveRestWithSplit = binding.giveRestWithSplitCheckbox.isChecked
            wizard.mealECarbs = mealECarbs
            wizard.mealECarbsDelayMinutes = carbsType.eCarbsDelayMinutes + carbTime
            wizard.mealECarbsDurationHours = carbsType.eCarbsDurationHours
            wizard.mealTypeName = if (carbsType == CarbsType.BREAD) "" else rh.gs(
                if (carbsType == CarbsType.CAKE) R.string.wizard_carbs_type_cake else R.string.wizard_carbs_type_pizza
            )
            binding.bg.text = rh.gs(R.string.format_bg_isf, valueToUnitsToString(profileUtil.convertToMgdl(bg, profileFunction.getUnits()), profileFunction.getUnits().asText), wizard.sens)
            binding.bgInsulin.text = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, wizard.insulinFromBG)

            binding.carbs.text = rh.gs(R.string.format_carbs_ic, carbsNow.toDouble(), wizard.ic)
            binding.carbsInsulin.text = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, wizard.insulinFromCarbs)

            binding.iobInsulin.text = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, -wizard.insulinFromBolusIOB - wizard.insulinFromBasalIOB)

            binding.correctionInsulin.text = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, wizard.insulinFromCorrection)

            // Superbolus
            binding.sb.text = ""
            binding.sbInsulin.text = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, wizard.insulinFromSuperBolus)

            // Trend
            if (binding.bgTrendCheckbox.isChecked && wizard.glucoseStatus != null) {
                binding.bgTrend.text = ((if (wizard.trend > 0) "+" else "")
                    + profileUtil.fromMgdlToStringInUnits(wizard.trend * 3)
                    + " " + profileFunction.getUnits())
            } else {
                binding.bgTrend.text = ""
            }
            binding.bgTrendInsulin.text = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, wizard.insulinFromTrend)

            // COB
            if (binding.cobCheckbox.isChecked) {
                binding.cob.text = rh.gs(R.string.format_cob_ic, cob, wizard.ic)
                binding.cobInsulin.text = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, wizard.insulinFromCOB)
            } else {
                binding.cob.text = ""
                binding.cobInsulin.text = ""
            }

            if (wizard.calculatedTotalInsulin > 0.0 || carbsNow > 0.0) {
                val insulinText =
                    if (wizard.calculatedTotalInsulin > 0.0) {
                        val units = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, wizard.calculatedTotalInsulin)
                            .formatColor(context, rh, app.aaps.core.ui.R.attr.bolusColor)
                        units
                    } else ""
                val carbsText = if (carbsNow > 0.0) rh.gs(app.aaps.core.objects.R.string.format_carbs, carbsNow).formatColor(
                    context, rh, app.aaps.core.ui.R.attr
                        .carbsColor
                ) else ""
                binding.total.text = HtmlHelper.fromHtml(rh.gs(R.string.result_insulin_carbs, insulinText, carbsText))
                binding.okcancel.ok.visibility = View.VISIBLE
            } else {
                // IOB covers everything — show 0 U and keep OK visible so the result is recorded
                val zeroText = rh.gs(app.aaps.core.ui.R.string.format_insulin_units, 0.0)
                    .formatColor(context, rh, app.aaps.core.ui.R.attr.bolusColor)
                binding.total.text = HtmlHelper.fromHtml(rh.gs(R.string.result_insulin_carbs, zeroText, ""))
                binding.okcancel.ok.visibility = View.VISIBLE
            }
            binding.percentUsed.text = rh.gs(app.aaps.core.ui.R.string.format_percent, wizard.percentageCorrection)
            // Insulin-only mode: the total above is the calculator's suggestion, the typed dose is what OK gives
            val fixed = fixedInsulin()
            if (fixed != null)
                binding.fixedInsulinInfo.text = "Direct ${decimalFormatter.to2Decimal(fixed)}U, calculator suggested ${decimalFormatter.to2Decimal(wizard.calculatedTotalInsulin)}U"
            val doseGiven = fixed ?: wizard.calculatedTotalInsulin
            calculatedPercentage = wizard.calculatedPercentage
            calculatedCorrection = wizard.calculatedCorrection

            // Split bolus controls: show when profile% >= 100 (feature may apply). Was "== 100" until 2026-11-13
            // (per explicit request): a 130% switch hid the box, so a dose over MaxBolus got no split at all,
            // although BolusWizard's own scheduling already accepts any profile% >= 100.
            val maxBolus = constraintChecker.getMaxBolusAllowed().value()
            val p = profileFunction.getProfile()
            val activeProfileSwitchPct = if (p is ProfileSealed.EPS) p.value.originalPercentage else p?.percentage ?: 100
            val splitFeatureAvailable = preferences.get(BooleanKey.ApsAutoIsfSplitBolusEnabled) && activeProfileSwitchPct >= 100 && doseGiven > maxBolus && maxBolus > 0
            if (splitFeatureAvailable) {
                if (!splitBolusInitialized) {
                    splitBolusInitialized = true
                    splitBolusIntervalLocal = preferences.get(IntKey.ApsAutoIsfSplitBolusInterval)
                    binding.splitBolusCheckbox.isChecked = true
                    binding.splitBolusIntervalInput.setParams(
                        splitBolusIntervalLocal.toDouble(), 1.0, 60.0, 1.0, java.text.DecimalFormat("0"), false, binding.okcancel.ok, null
                    )
                    binding.splitBolusIntervalInput.value = splitBolusIntervalLocal.toDouble()
                    binding.splitBolusCheckbox.setOnCheckedChangeListener { _, _ -> calculateInsulin() }
                    binding.splitBolusIntervalInput.setOnValueChangedListener { calculateInsulin() }
                }
                binding.splitBolusRow.visibility = android.view.View.VISIBLE
                if (binding.splitBolusCheckbox.isChecked) {
                    val intervalMins = binding.splitBolusIntervalInput.value.toInt().coerceIn(1, 60)
                    val numParts = ceil(doseGiven / maxBolus).toInt()
                    val fullParts = numParts - 1
                    val lastPartDose = Round.roundTo(doseGiven - fullParts * maxBolus, bolusStep)
                    val partSize = Round.roundTo(maxBolus, bolusStep)
                    val infoText = if (lastPartDose < partSize)
                        "Split: ${fullParts}× ${decimalFormatter.to2Decimal(partSize)}U + ${decimalFormatter.to2Decimal(lastPartDose)}U every ${intervalMins}min — SMBs allowed, IOB rise deducted"
                    else
                        "Split: ${numParts}× ${decimalFormatter.to2Decimal(partSize)}U every ${intervalMins}min — SMBs allowed, IOB rise deducted"
                    binding.splitBolusInfo.text = infoText
                    binding.splitBolusInfo.visibility = android.view.View.VISIBLE
                } else {
                    binding.splitBolusInfo.visibility = android.view.View.GONE
                }
            } else {
                binding.splitBolusRow.visibility = android.view.View.GONE
                binding.splitBolusInfo.visibility = android.view.View.GONE
                splitBolusInitialized = false
            }

            // Combined protein+fat Warsaw-FPU series preview (see BolusWizard.warsawFpuPlan() — this
            // calls that SAME function rather than re-deriving the fixed-table logic here, so this
            // preview can't drift out of sync with the real schedule). Projected amounts are the FULL
            // pre-IOB-delta figures; the actual delivered total across the series may end up lower (or
            // individual sub-doses skipped entirely) depending on how much IOB has risen by each one's
            // own delivery time -- separate from, and on top of, the fixed-table capping below.
            val fpuPlan = wizard.warsawFpuPlan()
            if (fpuPlan != null) {
                val hours = fpuPlan.durationMinutes / 60.0
                val cappedNote = if (fpuPlan.capped)
                    " -- CAPPED, full Warsaw tier is ${decimalFormatter.to2Decimal(fpuPlan.fullTierInsulin)}U/8h"
                else ""
                // "unless setting changed above" added 2026-09-17: this duration reflects
                // binding.warsawDurationInput's CURRENT value at calc time, not necessarily the
                // QuickWizard button's own stored warsawDurationHours (WizardDialog has no knowledge of
                // that entry) -- so a value that looks surprising (e.g. an uncapped 8h top-tier default)
                // is still just what the input above is currently set to, and changing it recalculates.
                binding.proteinFatDelayInfo.text =
                    "Protein+Fat ${decimalFormatter.to2Decimal(fpuPlan.totalInsulin)}U over ${decimalFormatter.to2Decimal(hours)}h " +
                        "unless setting changed above (${fpuPlan.numDoses}x, Warsaw FPU=${decimalFormatter.to2Decimal(fpuPlan.fpu)})$cappedNote, capped by insulinReq" +
                        // 2026-12-15: the last meal's protein/fat parts not given yet are added, not cancelled
                        (wizard.fpuLeftover()?.let { ". Includes ${decimalFormatter.to2Decimal(it.units)}U not given yet of the ${dateUtil.timeString(it.bolusTime)} bolus" } ?: "")
                binding.proteinFatDelayInfo.visibility = android.view.View.VISIBLE
            } else {
                binding.proteinFatDelayInfo.visibility = android.view.View.GONE
            }
        }

    }

    override fun show(manager: FragmentManager, tag: String?) {
        try {
            manager.beginTransaction().let {
                it.add(this, tag)
                it.commitAllowingStateLoss()
            }
        } catch (e: IllegalStateException) {
            aapsLogger.debug(e.localizedMessage ?: "")
        }
    }

    override fun onResume() {
        super.onResume()
        if (!queryingProtection) {
            queryingProtection = true
            activity?.let { activity ->
                val cancelFail = {
                    queryingProtection = false
                    aapsLogger.debug(LTag.APS, "Dialog canceled on resume protection: ${this.javaClass.simpleName}")
                    ToastUtils.warnToast(ctx, R.string.dialog_canceled)
                    dismiss()
                }
                protectionCheck.queryProtection(activity, ProtectionCheck.Protection.BOLUS, { queryingProtection = false }, cancelFail, cancelFail)
            }
        }
    }
}
