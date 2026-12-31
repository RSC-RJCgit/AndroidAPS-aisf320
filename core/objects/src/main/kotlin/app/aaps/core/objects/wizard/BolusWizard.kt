package app.aaps.core.objects.wizard

import app.aaps.core.interfaces.queue.AutomaticBolusGate
import app.aaps.core.keys.time.AppTimeZone
import android.annotation.SuppressLint
import android.content.Context
import android.text.Spanned
import android.view.View
import app.aaps.core.data.model.BCR
import app.aaps.core.data.model.CarbsType
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.automation.AutomationStateInterface
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ScheduledDoseSupersession
import app.aaps.core.interfaces.pump.defs.determineCorrectBolusStepSize
import app.aaps.core.interfaces.queue.Callback
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.NoteTimestampAllocator
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.LongKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.objects.utils.StepCountSource
import app.aaps.core.objects.extensions.formatColor
import app.aaps.core.objects.extensions.highValueToUnitsToString
import app.aaps.core.objects.extensions.lowValueToUnitsToString
import app.aaps.core.objects.extensions.round
import app.aaps.core.ui.dialogs.OKDialog
import app.aaps.core.utils.HtmlHelper
import app.aaps.core.utils.MidnightUtils
import app.aaps.core.utils.JsonHelper
import org.json.JSONObject
import android.os.Handler
import android.os.Looper
import java.util.Calendar
import java.util.LinkedList
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

class BolusWizard @Inject constructor(
    private val aapsLogger: AAPSLogger,
    private val rh: ResourceHelper,
    private val rxBus: RxBus,
    private val preferences: Preferences,
    private val profileFunction: ProfileFunction,
    private val profileUtil: ProfileUtil,
    private val constraintChecker: ConstraintsChecker,
    private val activePlugin: ActivePlugin,
    private val commandQueue: CommandQueue,
    private val loop: Loop,
    private val iobCobCalculator: IobCobCalculator,
    private val dateUtil: DateUtil,
    private val config: Config,
    private val uel: UserEntryLogger,
    private val automation: Automation,
    private val automationStateService: AutomationStateInterface,
    private val glucoseStatusProvider: GlucoseStatusProvider,
    private val uiInteraction: UiInteraction,
    private val persistenceLayer: PersistenceLayer,
    private val decimalFormatter: DecimalFormatter,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val stepCountSource: StepCountSource
) {

    var timeStamp = dateUtil.now()

    // Intermediate
    var sens = 0.0
        private set
    var ic = 0.0
        private set
    // Set in doCalc() alongside ic -- see the "QuickWizard/wizard correction" comment there. >1.0 means
    // the active profile is boosted above 100% and ic/sens above have already been recovered back to
    // their base-100 values, NOT what the profile itself is actually running at. Exposed so the calc-info
    // note can report it -- previously the boosted/recovered distinction was invisible from the outside.
    var profileBaseScale = 1.0
        private set
    // Set in doCalc() -- true when the Recent50 mechanism silently halved insulinFromCarbsOnly (see that
    // block's own doc comment). Does NOT show up in ic itself, so without this flag the calc-info note
    // would report a carb ratio that doesn't match the insulin actually calculated from it.
    var carbsHalvedByRecent50 = false
        private set
    // Set in doCalc() -- BG < 6.0 mmol, a normal bolus / carb entry within the last 60 min, and BG below 6.0
    // since that first entry (see WizardRecentEntry). Callers use it to start the COB box unticked and to apply
    // the x0.8 max-bolus cut (dialog and QuickWizard); the calc-info note reports it. doCalc() itself does not
    // remove COB: the caller passes useCob/cob, already unticked by default under this rule.
    var lowBgRecentEntryRule = false
        private set
    var glucoseStatus: GlucoseStatus? = null
        private set
    // Snapshot of constraintChecker.getMaxBolusAllowed(), taken once at the top of confirmAndExecute()
    // (see there) -- every split/calc-info decision after that point must read THIS, not query the
    // constraint fresh. Real bug found 2026-08-30: WizardDialog's own max-bolus-override stepper writes
    // DoubleKey.SafetyMaxBolus live so the OPEN dialog's own split preview reflects it, but that override
    // is reverted in WizardDialog.onDestroy() -- which runs synchronously, immediately after
    // confirmAndExecute() is called, well before the async command-queue callback that actually runs
    // scheduleSplitProteinFatDoses()/builds the calc-info note. Any fresh re-query of the constraint from
    // that callback therefore silently saw the REVERTED (pre-override) limit, so a raised-in-dialog max
    // bolus had no effect on the real split decision or the saved calc info -- only on the previewed/
    // delivered dose amount itself (insulinAfterConstraints, computed earlier via doCalc() while the
    // override was still live). Defaults to Double.MAX_VALUE so an early exit path (e.g. protein/fat-only,
    // never reaching confirmAndExecute()'s main branch) can't leave this at a stale small value.
    private var maxBolusAllowedAtConfirm = Double.MAX_VALUE
    private var targetBGLow = 0.0
    private var targetBGHigh = 0.0
    private var bgDiff = 0.0
    var insulinFromBG = 0.0
        private set
    var insulinFromCarbs = 0.0
        private set
    // insulinFromCarbsOnly: carbs' own contribution (exposed so callers — the reducedMode split-bolus
    // check below, and WizardDialog's live max-bolus-override default — can compare it against
    // protein's/fat's own, without each needing to recompute carbs/ic separately).
    var insulinFromCarbsOnly = 0.0
        private set
    // insulinFromProteinOnly/insulinFromFatOnly: each component's own Warsaw-FPU carb-equivalent
    // (protein×0.4, fat×0.9) divided by IC, from whatever grams are in the protein/fat fields --
    // WizardDialog auto-fills those from carbs (see its own doc comment) unless manually overridden, but
    // this class doesn't need to know or care which; it just converts whatever grams it's given, plain
    // and unconditional, same as before any of this session's checkbox experiments. NOT folded into
    // insulinFromCarbs/calculatedTotalInsulin -- always delivered separately as a combined extended
    // series, see warsawFpuPlan().
    var insulinFromProteinOnly = 0.0
        private set
    var insulinFromFatOnly = 0.0
        private set
    var insulinFromBolusIOB = 0.0
        private set
    var insulinFromBasalIOB = 0.0
        private set
    var insulinFromCorrection = 0.0
        private set
    var insulinFromSuperBolus = 0.0
        private set
    var insulinFromCOB = 0.0
        private set
    var insulinFromTrend = 0.0
    /** True when a rising trend was left out because the carbs were eaten earlier (see doCalc). */
    var trendLeftOut = false
        private set
    var trend = 0.0
        private set

    private var accepted = false
    private val followUpSchedulingStarted = AtomicBoolean(false)

    // Per-bolus split bolus settings (set by WizardDialog before confirmAndExecute)
    var manualSplitBolusEnabled: Boolean = false
    var manualSplitBolusIntervalMins: Int = 7
    // Per-bolus/per-QuickWizard-button HARD CAP on the top Warsaw-FPU tier (FPU>3, real duration 8h)
    // only -- see warsawFpuPlan()'s own doc comment for the full fixed-table design and why this is a
    // cap on fixed-size hourly doses (reducing total delivered insulin when set below 8h), not a
    // redistribution of a fixed total. Has no effect on the FPU<=3 tiers, which are always their own
    // fixed 3h/4h/5h duration. Set here, not a doCalc() parameter, because warsawFpuPlan() only runs
    // later, on demand, same as manualSplitBolusEnabled above. Defaults to 5h.
    var warsawDurationHours: Double = 5.0
    var fpuIntervalMinutes: Int = 30

    // Set by WizardDialog's "Delay protein/fat doses instead of cancelling" checkbox (on by default, 2026-10-05): ticked, a
    // protein/fat (FPU) part that fails a due-time check is re-checked every 10 min instead of cancelled; unticked, it is
    // cancelled as before. Read when the series is scheduled. Quick-wizard buttons never touch it, so they keep the default.
    var delayFpuInsteadOfCancel: Boolean = true

    // Give rest later (2026-11-12, per explicit request, ported from v4): the insulin the falling-BG caution cut from this
    // dose, given later in the protein/fat series (see warsawFpuPlan). 0 when the box is off or the caution did not apply.
    var heldBackUnits: Double = 0.0
        private set

    /**
     * The insulin the falling-BG caution removed from this dose: the total before the percent, times the difference between
     * the percent this calculation used and the one it would have used without the caution ([standingPercentWithoutCaution],
     * walking soon applied the same way). 0 when the caution did not lower the percent actually used.
     */
    fun percentCutHeldBack(standingPercentWithoutCaution: Double): Double {
        val without = WizardActivitySteps.walkingSoonImmediatePercent(walkingSoonUsed, standingPercentWithoutCaution)
        return WizardDropTrendCaution.percentCut(totalBeforePercentageAdjustment, without, appliedPercentage)
    }

    /** Add insulin the wizard held back, to be given later as hourly doses. */
    fun addLaterUnits(units: Double) {
        if (units > 0.0) heldBackUnits += units
    }

    // 2026-11-14, per explicit request (A15 tandem 14 Nov 12:43: caution 80% -> 40%, 1.2 U given, follow-up only to 40%):
    // the follow-up after the falling-BG caution reaches the normal wizard percent, as the delayed fix does for 50%.
    // The caution's held part when it goes with the carb split instead of the protein/fat series (see routeCautionHeldBack).
    var splitHeldUnits: Double = 0.0
        private set

    // "Give it with the carb split" (2026-11-14, per explicit request; on by default): off keeps the held part in the
    // protein/fat doses only, and the falling-BG caution then does not start the delayed bolus. Set by WizardDialog and
    // QuickWizardEntry after doCalc().
    var giveRestWithSplit: Boolean = true
    private val cautionDelays: Boolean get() = dropTrendCautionApplied && giveRestWithSplit

    /**
     * Where the falling-BG caution's held part ([heldBackUnits], "Give rest later") goes, decided at confirm:
     *  - delayed bolus on: the delayed bolus gives it (its fullRequired is the total at the normal wizard percent), so it is
     *    not also planned in the protein/fat series;
     *  - else, when the carb split runs (split ticked, profile at 100% or more, no superbolus): with the split parts;
     *  - else: the protein/fat series, as before.
     */
    private fun routeCautionHeldBack() {
        val held = heldBackUnits
        if (held <= 0.0 || !giveRestWithSplit) return
        // A cut by the BG band only (2026-12-17) does not start the delayed bolus, so it goes to the split or the series.
        if (dropTrendCautionApplied && preferences.get(BooleanKey.WizardDelayedBolusEnabled)) {
            heldBackUnits = 0.0
            return
        }
        if (manualSplitBolusEnabled && activeProfileSwitchPct() >= 100 && loop.runningMode != RM.Mode.SUPER_BOLUS) {
            splitHeldUnits = held
            heldBackUnits = 0.0
        }
    }

    // Meal type eCarbs (2026-11-05, per explicit request: v4's Bread / Cake / Pizza). Set by WizardDialog or a QuickWizard
    // button after doCalc(), like the FPU settings above: the cake/pizza share of the carbs, entered as extended carbs
    // from [mealECarbsDelayMinutes] over [mealECarbsDurationHours]. 0 when split FPU doses replace eCarbs, or for bread.
    var mealECarbs: Int = 0
    var mealECarbsDelayMinutes: Int = 0
    var mealECarbsDurationHours: Int = 0
    var mealTypeName: String = ""
    private var splitBolusScheduled = false  // guard against double-callback
    // Guard against double-callback for the combined protein+fat Warsaw-FPU extended dose series (see
    // warsawFpuPlan()/scheduleSplitProteinFatDoses()). Replaced 2026-09-12's separate
    // proteinDoseScheduled/fatDoseScheduled pair -- protein and fat are no longer scheduled
    // independently at their own fixed +120min/+180min delays, but as one combined series spread over
    // a duration set by their COMBINED FPU, so one shared guard is now correct (there is only ever one
    // series to double-schedule against, not two).
    private var fpuDoseScheduled = false

    // Result
    var calculatedTotalInsulin: Double = 0.0
        private set
    var totalBeforePercentageAdjustment: Double = 0.0
        private set
    var carbsEquivalent: Double = 0.0
        private set
    var insulinAfterConstraints: Double = 0.0
        private set
    var calculatedPercentage: Int = 100
    var hpSafetyApplied: Boolean = false
    var hpSafetyOriginalDose: Double = 0.0
    var hpSafetyAdjustedDose: Double = 0.0
    var hpSafetyProjectedMmol: Double? = null
    var hpSafetyCobDoseRemoved: Double = 0.0
        private set
    var calculatedCorrection: Double = 0.0
        private set
    // The calculator's own dose when useFixedInsulin() replaced it, else null (2026-11-01)
    var suggestedInsulin: Double? = null
        private set

    // Input
    lateinit var profile: Profile
    lateinit var profileName: String
    var tempTarget: TT? = null
    var carbs: Int = 0
    // Protein input (grams). Converted to a Warsaw-FPU carb-equivalent (protein×0.4) and delivered as
    // its own combined extended series with fat, entirely separate from insulinFromCarbs — see
    // warsawFpuPlan(). The raw carbs field itself (what actually gets recorded on the delivered
    // treatment) is untouched, so treatment history still reflects the real carbs eaten.
    var protein: Int = 0
    // Fat input (grams). Converted to a Warsaw-FPU carb-equivalent (fat×0.9) — same treatment as
    // protein above, different factor. See warsawFpuPlan().
    var fat: Int = 0
    var cob: Double = 0.0
    var bg: Double = 0.0
    private var correction: Double = 0.0
    var percentageCorrection: Int = 100
    private var totalPercentage: Double = 100.0
    private var useBg: Boolean = false
    private var useCob: Boolean = false
    private var includeBolusIOB: Boolean = false
    private var includeBasalIOB: Boolean = false
    private var useSuperBolus: Boolean = false
    private var useTT: Boolean = false
    private var useTrend: Boolean = false
    private var useAlarm = false
    var notes: String = ""

    /** 2026-12-17, per explicit request (same as v4): the meal type the carbs were entered as, saved with the calculation. */
    var carbsType: CarbsType = CarbsType.BREAD
        private set
    private var carbTime: Int = 0
    private var quickWizard: Boolean = true
    var usePercentage: Boolean = false
    var positiveIOBOnly: Boolean = false
    // "Walking soon" checkbox: cuts the immediate dose to MOVING_PERCENT (80 since 2026-12-11, was 70), independent of and
    // without touching usePercentage/totalPercentage/percentageCorrection, so delayed fullRequired
    // still aims at standing wiz%. QuickWizard "always on" is gated on live S30 (S5 OR watch only)
    // in QuickWizardEntry (seated = no cut). Dialog auto-tick is WizardActivitySteps.walkingSoonDefault (hard walking up to
    // BG 10, light walking below BG 8), not leftover S60. Manual dialog tick still covers "about to walk" while quiet, at 80%.
    var walkingSoon: Boolean = false
    // True only when walkingSoon actually reduced the immediate % below standing wiz%.
    // Delayed follows this, not the checkbox: a seated QuickWizard "always on"
    // press must not SMB-block 85 min for a cut that never happened.
    var walkingSoonCutApplied: Boolean = false
    // The percent this calculation really used (after walking soon), and the walking soon flag, for give rest later
    // (2026-11-12): percentCutHeldBack() compares it with the percent the falling-BG caution would have left alone.
    var appliedPercentage: Double = 100.0
        private set
    private var walkingSoonUsed: Boolean = false
    // True when WizardDropTrendCaution scaled this calc's wiz%/max bolus (2026-10-02, per explicit
    // request) -- a fourth reason for DelayedBolusWorker to catch up the withheld amount later,
    // alongside profile=50%/recent50Triggered/walkingSoonCutApplied. See WizardDropTrendCaution's own
    // doc comment for why this now feeds that existing mechanism instead of staying untouched by it.
    // 2026-12-14: the caution's scale (1.0 = not applied, 0.5 = the full cut); path 2 is now scaled, not always 50%.
    var dropTrendCautionScale: Double = 1.0
    val dropTrendCautionApplied: Boolean get() = dropTrendCautionScale < 1.0
    // 2026-12-14, per explicit request: the wizard percent this calculation would have used without the caution. Set by
    // WizardDialog and QuickWizardEntry with dropTrendCautionScale. null: nothing is added (see cautionFullRequired).
    var cautionStandingPercent: Double? = null

    /**
     * The real need without the falling-BG caution (2026-12-14, per explicit request): this dose plus what the caution
     * really cut from the percent. Before, it was this dose divided by the caution's factor, which doubled the need when
     * the percent was not cut (the % box ticked) and only the max bolus was: 14 Dec 18:24 counted 7.30 U for a 3.65 U
     * dose, so the delayed part gave 2.5 U on top of the carb split's 2.40 U for the same insulin.
     */
    private fun cautionFullRequired(): Double =
        calculatedTotalInsulin + (cautionStandingPercent?.let { percentCutHeldBack(it) } ?: 0.0)
    fun doCalc(
        profile: Profile,
        profileName: String,
        tempTarget: TT?,
        carbs: Int,
        cob: Double,
        bg: Double,
        correction: Double,
        percentageCorrection: Int = 100,
        useBg: Boolean,
        useCob: Boolean,
        includeBolusIOB: Boolean,
        includeBasalIOB: Boolean,
        useSuperBolus: Boolean,
        useTT: Boolean,
        useTrend: Boolean,
        useAlarm: Boolean,
        notes: String = "",
        carbTime: Int = 0,
        usePercentage: Boolean = false,
        totalPercentage: Double = 100.0,
        quickWizard: Boolean = false,
        positiveIOBOnly: Boolean = false,
        protein: Int = 0,
        fat: Int = 0,
        walkingSoon: Boolean = false,
        carbsType: CarbsType = CarbsType.BREAD
    ): BolusWizard {

        this.profile = profile
        this.profileName = profileName
        this.tempTarget = tempTarget
        this.carbs = carbs
        this.protein = protein
        this.fat = fat
        this.cob = cob
        this.bg = bg
        this.correction = correction
        this.percentageCorrection = percentageCorrection
        this.useBg = useBg
        this.useCob = useCob
        this.includeBolusIOB = includeBolusIOB
        this.includeBasalIOB = includeBasalIOB
        this.useSuperBolus = useSuperBolus
        this.useTT = useTT
        this.useTrend = useTrend
        this.useAlarm = useAlarm
        this.notes = notes
        this.carbsType = carbsType
        this.carbTime = carbTime
        this.quickWizard = quickWizard
        this.usePercentage = usePercentage
        this.totalPercentage = totalPercentage
        this.positiveIOBOnly = positiveIOBOnly
        this.walkingSoon = walkingSoon
        this.walkingSoonCutApplied = false

        // QuickWizard/wizard correction: when the ACTIVE profile percentage is above 100%, calculate
        // the bolus on the 100% (base) profile instead of the boosted rates. The profile scales IC and
        // ISF by 100/percentage, so multiplying both back by percentage/100 recovers the base values.
        // Below 100% the profile is left as-is (only the boost case is capped, per request). This does
        // NOT touch the user's manual percentageCorrection from the wizard dialog.
        val activePct = if (profile is ProfileSealed.EPS) profile.value.originalPercentage else profile.percentage
        val baseScale = if (activePct > 100) activePct / 100.0 else 1.0
        profileBaseScale = baseScale

        // Insulin from BG
        // 2026-11-24, per explicit request: last 3 h of loop ISF, only values not above the profile ISF,
        // else the profile ISF (was getIsfMgdlForCarbs, a 24 h average that also counted lows: 7.9 vs a
        // working 2.3 mmol/U during a high on 24 Nov). COB still uses the ISF for carbs.
        sens = profileUtil.fromMgdlToUnits(wizardIsfMgdl(profile, dateUtil.now())) * baseScale
        targetBGLow = profileUtil.fromMgdlToUnits(profile.getTargetLowMgdl())
        targetBGHigh = profileUtil.fromMgdlToUnits(profile.getTargetHighMgdl())
        if (useTT && tempTarget != null) {
            targetBGLow = profileUtil.fromMgdlToUnits(tempTarget.lowTarget)
            targetBGHigh = profileUtil.fromMgdlToUnits(tempTarget.highTarget)
        }
        if (useBg && bg > 0) {
            bgDiff = when {
                bg in targetBGLow..targetBGHigh -> 0.0
                bg <= targetBGLow               -> bg - targetBGLow
                else                            -> bg - targetBGHigh
            }
            insulinFromBG = bgDiff / sens
        }

        // Insulin from 15 min trend
        glucoseStatus = glucoseStatusProvider.glucoseStatusData
        glucoseStatus?.let {
            if (useTrend) {
                trend = it.shortAvgDelta
                insulinFromTrend = profileUtil.fromMgdlToUnits(trend) * 3 / sens
                // 2026-10-30, per explicit request: carbs eaten earlier (a minus carb time) already make part of a rising
                // trend, while the carbs part still counts all of them. A rising trend is left out then; a falling one stays.
                if (carbs > 0 && carbTime < 0 && insulinFromTrend > 0.0) {
                    trendLeftOut = true
                    insulinFromTrend = 0.0
                }
            }
        }

        // Insulin from carbs — base-100 IC when the active profile is boosted (see baseScale above).
        // Protein and fat are each computed as their own carb-equivalent divided by IC, but are NO
        // LONGER folded into insulinFromCarbs/calculatedTotalInsulin — they're delivered entirely
        // separately, as a combined extended series (see warsawFpuPlan()/scheduleSplitProteinFatDoses()
        // in commonProcessing()'s success callback), independent of the immediate bolus and of the
        // carb-split schedule below.
        //
        // Divisors switched 2026-09-12 to the real Warsaw/Pankiewicz FPU carb-equivalent factors
        // (protein×0.4, fat×0.9 — equivalently protein/2.5, fat/1.111) from this fork's original
        // protein/25, fat/11 (protein×0.04, fat×0.091) — roughly 10x weaker than Warsaw. Only safe to
        // strengthen this far because delivery is now ALSO spread over a Warsaw-FPU tier duration
        // (see warsawFpuPlan()) instead of one fixed-time dose per component — the two
        // changes are a pair, not independent: stronger divisors alone, still on a single fixed-time
        // dose, would front-load ~10x the insulin at one moment instead of matching the slow multi-hour
        // fat/protein-driven rise it's meant to cover.
        ic = profile.getIc() * baseScale
        // BG in mg/dL for the rules that need it, the wizard's own BG when its box is used, else the latest CGM value.
        val ruleBgMgdl = if (bg > 0.0) profileUtil.convertToMgdl(bg, profile.units) else glucoseStatus?.glucose
        // 2026-12-21, per explicit request: on a 50% profile whose running profile is already a Low role, and with BG over
        // 5 mmol, the carbs are sized at the Standard role's 100% IC instead of the running profile's halved one. The Low
        // role already holds insulin back for hypo risk, so the 50% on top of it doses a meal at about half of what it
        // needs; above 5 mmol there is no low to protect against. This is the SAME profile's own ratio with the 50% taken
        // off, not the Standard role's, so the meal is dosed as the Low role itself would at 100%.
        val carbsAtFullIc = activeProfileSwitchPct() == 50 && runningProfileIsLowTier() &&
            (ruleBgMgdl ?: 0.0) > CARBS_FULL_IC_MIN_MMOL * Constants.MMOLL_TO_MGDL
        val carbIc = if (carbsAtFullIc) ic / 2.0 else ic
        if (carbsAtFullIc) aapsLogger.info(
            LTag.CORE, "Wizard carbs: 50% on a Low role above $CARBS_FULL_IC_MIN_MMOL mmol, IC $carbIc instead of $ic"
        )
        insulinFromCarbsOnly = carbs / carbIc
        // Recent50 mechanism: see recent50ShouldReduceWizard(). Halves ONLY the carbs-driven portion
        // (not protein/fat, correction, BG, trend, or COB). Same boolean later arms the delayed-bolus
        // check; if it is false the wizard keeps full percent and IC.
        // 2026-12-21, per explicit request: the Low-role rule above wins. Recent50 would halve exactly what that rule
        // just un-halved, leaving the 50% figure again, so it is skipped while that rule holds. This does not change
        // the delayed-bolus check: that calls recent50ShouldReduceWizard() itself and never reads this flag.
        carbsHalvedByRecent50 = !carbsAtFullIc && recent50ShouldReduceWizard()
        if (carbsHalvedByRecent50) {
            insulinFromCarbsOnly /= 2.0
        }
        // 2026-11-17, per explicit request: on a 50% profile the protein/fat series is given too (see warsawAllowedAt), sized
        // at the Standard role's 100% IC as the delayed bolus sizes its full need (delayedNormalIc). 17 Nov 14:30: IC 12.6 on
        // Profile70 (50%) gave 1.20U for 13 g protein / 11 g fat, against about 2.9U at Profile100's IC 5.1.
        val fpuIc = if (activeProfileSwitchPct() == 50) delayedNormalIc(ic / 2.0) else ic
        // 2026-11-28, per explicit request: the IC and profile the FPU parts are sized at, for their resize when due (see ProfileIcResize)
        fpuSizingIc = fpuIc
        fpuSizingProfile = if (activeProfileSwitchPct() == 50 && delayedIcProfile.isNotBlank()) delayedIcProfile else profileFunction.getOriginalProfileName()
        insulinFromProteinOnly = (protein * 0.4) / fpuIc
        insulinFromFatOnly = (fat * 0.9) / fpuIc
        insulinFromCarbs = insulinFromCarbsOnly
        // Low-BG recent-entry rule (2026-09-24, per explicit request): see WizardRecentEntry. Only detected here;
        // the Bolus Wizard dialog and QuickWizard start their COB box unticked under it (the user can re-tick),
        // so COB is whatever the caller passed in. BG is the wizard BG when the BG box is used, else the latest
        // CGM value.
        lowBgRecentEntryRule = WizardRecentEntry.lowBgRecentEntry(persistenceLayer, dateUtil.now(), ruleBgMgdl)
        insulinFromCOB = if (useCob) (cob / ic) else 0.0

        // Insulin from IOB
        // IOB calculation
        val bolusIob = iobCobCalculator.calculateIobFromBolus().round()
        val basalIob = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()

        insulinFromBolusIOB = if (includeBolusIOB) bolusIob.iob else 0.0
        insulinFromBasalIOB = if (includeBasalIOB) basalIob.basaliob else 0.0

        var calculatedTotalIOB = insulinFromBolusIOB + insulinFromBasalIOB
        calculatedTotalIOB = if (positiveIOBOnly && calculatedTotalIOB < 0.0) 0.0 else -calculatedTotalIOB

        // Insulin from correction
        insulinFromCorrection = if (usePercentage) 0.0 else correction

        // Insulin from superbolus for 2h. Get basal rate now and after 1h
        if (useSuperBolus) {
            insulinFromSuperBolus = profile.getBasal()
            var timeAfter1h = System.currentTimeMillis()
            timeAfter1h += T.hours(1).msecs()
            insulinFromSuperBolus += profile.getBasal(timeAfter1h)
        }

        // Total
        calculatedTotalInsulin = insulinFromBG + insulinFromTrend + insulinFromCarbs + calculatedTotalIOB + insulinFromCorrection + insulinFromSuperBolus + insulinFromCOB

        // Walking soon: 80% now (or standing % if that is already lower). Does not touch
        // usePercentage/totalPercentage/percentageCorrection — delayed fullRequired still uses those.
        val standingPct = if (usePercentage) totalPercentage else percentageCorrection.toDouble()
        val percentage = WizardActivitySteps.walkingSoonImmediatePercent(walkingSoon, standingPct)
        walkingSoonCutApplied = walkingSoon && percentage < standingPct - 0.5
        appliedPercentage = percentage
        walkingSoonUsed = walkingSoon

        // Percentage adjustment
        totalBeforePercentageAdjustment = calculatedTotalInsulin
        if (calculatedTotalInsulin >= 0) {
            calculatedTotalInsulin = calculatedTotalInsulin * percentage / 100.0
            if (usePercentage)
                calcCorrectionWithConstraints()
            else
                calcPercentageWithConstraints()
            if (usePercentage)  //Should be updated after calcCorrectionWithConstraints and calcPercentageWithConstraints to have correct synthesis in WizardInfo
                this.percentageCorrection = Round.roundTo(totalPercentage, 1.0).toInt()
        } else {
            carbsEquivalent = (-calculatedTotalInsulin) * ic
            calculatedTotalInsulin = 0.0
            calculatedPercentage = percentageCorrection
            calculatedCorrection = 0.0
        }

        // Retrospective fast-rise bolus protection. Five days of AIV history (15-20 Aug 2026) contained
        // 14 substantial IOB jumps; the only one matching all five gates below was the 20 Aug 08:49
        // episode (BG 9.4, rise ~0.7 mmol/5m, IOB 2.30U, dose ~1.21U, projected HP ~5.9),
        // followed by 3.6 mmol/L. The <10 mmol BG ceiling prevents this narrow rebound guard from
        // reducing genuinely high-BG corrections; in the replay it excludes a non-hypo 11.0 mmol event.
        // A 5.5 HP cutoff would have missed it. Keep the rule deliberately narrow: it is not a general
        // meal-bolus reduction and never removes insulin for newly entered carbs. Existing COB-derived
        // insulin is removed first, then the already percentage-adjusted proposal receives a further
        // 25% reduction. The normal pump-step rounding and bolus constraints still run below.
        val currentPositiveIob = (bolusIob.iob + basalIob.basaliob).coerceAtLeast(0.0)
        val bgMgdl = if (bg > 0.0) profileUtil.convertToMgdl(bg, profile.units) else 0.0
        val deltaMmol = (glucoseStatus?.delta ?: 0.0) * Constants.MGDL_TO_MMOLL
        val shortDeltaMmol = (glucoseStatus?.shortAvgDelta ?: 0.0) * Constants.MGDL_TO_MMOLL
        val projectedHp = if (bgMgdl > 0.0) {
            bgMgdl * Constants.MGDL_TO_MMOLL - currentPositiveIob - calculatedTotalInsulin +
                0.25 * min(deltaMmol, 0.0) + 0.25 * min(shortDeltaMmol, 0.0)
        } else null
        hpSafetyProjectedMmol = projectedHp
        val strongRise = deltaMmol >= 0.6 && shortDeltaMmol >= 0.6
        if (projectedHp != null && projectedHp <= 6.5 &&
            bgMgdl * Constants.MGDL_TO_MMOLL < 10.0 && strongRise &&
            currentPositiveIob >= 2.0 && calculatedTotalInsulin >= 0.75
        ) {
            hpSafetyOriginalDose = calculatedTotalInsulin
            hpSafetyCobDoseRemoved = (insulinFromCOB * percentage / 100.0).coerceAtLeast(0.0)
            calculatedTotalInsulin = ((calculatedTotalInsulin - hpSafetyCobDoseRemoved).coerceAtLeast(0.0) * 0.75)
            hpSafetyAdjustedDose = calculatedTotalInsulin
            hpSafetyApplied = true
            aapsLogger.info(
                LTag.CORE,
                "Wizard HP safety: ${hpSafetyOriginalDose}U -> ${hpSafetyAdjustedDose}U, " +
                    "projectedHP=$projectedHp, IOB=$currentPositiveIob, delta=$deltaMmol, " +
                    "shortDelta=$shortDeltaMmol, removedCOB=${hpSafetyCobDoseRemoved}U"
            )
        }

        // The Wz133 rise boost (x1.33 when BG > 8.0 and rising) was removed on 2026-10-16, per explicit request.

        val bolusStep = activePlugin.activePump.pumpDescription.bolusStep
        calculatedTotalInsulin = Round.roundTo(calculatedTotalInsulin, bolusStep)
        if (hpSafetyApplied) hpSafetyAdjustedDose = calculatedTotalInsulin

        insulinAfterConstraints = constraintChecker.applyBolusConstraints(ConstraintObject(calculatedTotalInsulin, aapsLogger)).value()

        aapsLogger.debug(this.toString())
        return this
    }

    // Bolus wizard ISF (2026-11-24, per explicit request): the average loop variable sensitivity of the
    // last 3 hours, one value per 5-minute slot (the last in it), counting only slots whose value is not
    // above the profile ISF at that slot's time. Values weaker than the profile (around lows, or with an
    // activity factor) are left out. No qualifying slot -> the profile ISF. Reads the stored APS results,
    // which on a client are the master's results mirrored in by NSDeviceStatusHandler. Same rule as v4's
    // IsfForCarbs.wizardIsfMgdl.
    private fun wizardIsfMgdl(profile: Profile, now: Long): Double {
        val profileIsfNow = profile.getIsfMgdlTimeFromMidnight(MidnightUtils.secondsFromMidnight(now))
        val results = try {
            persistenceLayer.getApsResults(now - T.hours(3).msecs(), now)
        } catch (e: Exception) {
            aapsLogger.error(LTag.APS, "BolusWizard ISF: APS results unavailable", e)
            return profileIsfNow
        }
        val lastPerSlot = results.filter { it.date <= now }
            .sortedBy { it.date }
            .associateBy { it.date / T.mins(5).msecs() }
            .values
        val kept = lastPerSlot.mapNotNull { r ->
            val v = r.variableSens?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
            v.takeIf { it <= profile.getIsfMgdlTimeFromMidnight(MidnightUtils.secondsFromMidnight(r.date)) }
        }
        return if (kept.isNotEmpty()) kept.average() else profileIsfNow
    }

    // Manual carb-split's/protein's/fat's projected future-split info (see WizardDialog's own live
    // protein_fat_delay_info line — this is the same text, persisted into the calc-details snapshot below
    // so it's still visible later from the Treatments list, not just while the wizard dialog itself is
    // open). Deliberately built as a SEPARATE string appended only to the BolusCalculatorResult.note
    // snapshot — this is a distinct, already-historical DB field shown read-only in WizardInfoDialog, not
    // the live editable Notes box in WizardDialog (this@BolusWizard.notes itself is never touched).
    // Carb-split's own entry mirrors scheduleSplitProteinFatDoses()'s exact gating condition — evaluated
    // here BEFORE that function runs (createBolusCalculatorResult() is always called first, see call
    // sites), purely as a projection: it doesn't schedule anything itself, just reports whether the
    // manual "Split bolus every" setting will actually fire for this dose and at what interval, which was
    // previously missing from the calc note entirely (only the combined protein+fat Warsaw-FPU series
    // was shown — see warsawFpuPlan()).
    private fun splitProjectionNote(): String {
        val parts = mutableListOf<String>()
        val schedulingPct = activeProfileSwitchPct()
        val superBolusActive = loop.runningMode == RM.Mode.SUPER_BOLUS
        // maxBolusAllowedAtConfirm, not a fresh query -- see its own doc comment for why a fresh call here
        // would silently miss a live in-dialog max-bolus override.
        val maxBolusAllowed = maxBolusAllowedAtConfirm
        aapsLogger.info(
            LTag.CORE,
            "splitProjectionNote check: splitBolusScheduled=$splitBolusScheduled superBolusActive=$superBolusActive " +
                "manualSplitBolusEnabled=$manualSplitBolusEnabled schedulingPct=$schedulingPct " +
                "calculatedTotalInsulin=$calculatedTotalInsulin maxBolusAllowed=$maxBolusAllowed"
        )
        if (!splitBolusScheduled && !superBolusActive && manualSplitBolusEnabled &&
            schedulingPct >= 100 && (calculatedTotalInsulin > maxBolusAllowed || splitHeldUnits > 0.0)
        ) {
            // Same as the scheduling (2026-11-14): the caution's held part follows in the split parts
            if (splitHeldUnits > 0.0 || ceil(calculatedTotalInsulin / maxBolusAllowed).toInt() > 1) {
                val residual = calculatedTotalInsulin + splitHeldUnits -
                    (if (splitHeldUnits > 0.0) insulinAfterConstraints else maxBolusAllowed)
                parts.add(
                    "Carb split: ${decimalFormatter.to2Decimal(residual)}U left, in parts every ${manualSplitBolusIntervalMins} min " +
                        "for up to $SPLIT_RETRY_WINDOW_MIN min " +
                        // 2026-11-15: the gate as it is (see scheduleReducedPartsSplitBolus), not the old 7.0 rule
                        "while BG is 6.0 or more (and not falling below 8.0) and HP1 is 4.0 or more"
                )
            }
        }
        warsawFpuPlan()?.let { plan ->
            val cappedNote = if (plan.capped) " [CAPPED, full tier=${decimalFormatter.to2Decimal(plan.fullTierInsulin)}U/8h]" else ""
            val gap = plan.durationMinutes / plan.numDoses.coerceAtLeast(1)
            // 2026-11-17: say so when the series will not be scheduled, instead of describing parts that never come
            val notScheduled = when {
                superBolusActive                  -> "superbolus active"
                !warsawAllowedAt(schedulingPct)   -> "profile at $schedulingPct%"
                else                              -> null
            }
            parts.add(
                "Protein+Fat: ${plan.numDoses} x ${decimalFormatter.to2Decimal(plan.perDoseInsulin)}U " +
                    "(${decimalFormatter.to2Decimal(plan.totalInsulin)}U, Warsaw FPU=${decimalFormatter.to2Decimal(plan.fpu)}), " +
                    (if (notScheduled != null) "NOT scheduled ($notScheduled)"
                    else "first in $gap min, then every $gap min, each only if BG and IOB allow") +
                    (if (schedulingPct == 50 && notScheduled == null) ", sized at the Standard (100%) IC, not the 50% profile's" else "") + cappedNote
            )
            fpuLeftover()?.let { left ->
                parts.add("Includes ${decimalFormatter.to2Decimal(left.units)}U of protein/fat parts of the ${dateUtil.timeString(left.bolusTime)} bolus not given yet")
            }
            // Give rest later (2026-11-12): say how much of this series the falling-BG caution held back
            if (heldBackUnits > 0.0) parts.add("Includes ${decimalFormatter.to2Decimal(heldBackUnits)}U held back by the wizard % cut (BG band or falling BG)")
        }
        if (parts.isEmpty()) return ""
        return parts.joinToString("\n") + "\nEach later part is capped by the loop's insulinReq"
    }

    // Added 2026-08-29, per explicit request: an UNCONDITIONAL calc-info line, appended to every note
    // regardless of whether anything unusual is happening -- matches the calculator GUI's own
    // always-visible checkboxes/limits, rather than only speaking up when a limit/feature actually
    // engages (see splitProjectionNote() above for the richer, still-conditional detail on an ACTUAL
    // split/protein/fat schedule -- this line's own "Split" field is a plain yes/no summary, not a
    // replacement for that richer detail, and both can appear together).
    //
    // Delayed-bolus status here is a PREVIEW, using the identical trigger logic re-derived in
    // commonProcessing()'s own success callback (delayedProfilePct/recent50Triggered there) -- computed
    // independently because the real determination only happens after an async pump-delivery success
    // callback, well after this note is already built and saved. The two can only diverge if
    // profile%/automation state/BG changes in the brief gap between record creation and pump
    // confirmation; the later, real determination is what actually governs behaviour regardless of what
    // this preview says.
    private fun alwaysShownCalcInfoNote(): String {
        // maxBolusAllowedAtConfirm, not a fresh query -- see its own doc comment for why a fresh call here
        // would silently miss a live in-dialog max-bolus override.
        val maxBolusAllowed = maxBolusAllowedAtConfirm
        val superBolusActive = loop.runningMode == RM.Mode.SUPER_BOLUS
        val splitPending = !splitBolusScheduled && !superBolusActive && manualSplitBolusEnabled &&
            activeProfileSwitchPct() >= 100 && calculatedTotalInsulin > maxBolusAllowed &&
            ceil(calculatedTotalInsulin / maxBolusAllowed).toInt() > 1
        val delayedProfilePctPreview = activeProfileSwitchPct()
        val recent50TriggeredPreview = recent50ShouldReduceWizard()
        val delayedWillFire = (insulinAfterConstraints > 0 || carbs > 0) &&
            preferences.get(BooleanKey.WizardDelayedBolusEnabled) &&
            (delayedProfilePctPreview == 50 || recent50TriggeredPreview || walkingSoonCutApplied || cautionDelays)
        val delayedLabel = if (!delayedWillFire) {
            "none"
        } else {
            // fullRequired mirrors DelayedBolusWorker's own formula exactly (see the real
            // determination in commonProcessing()'s success callback) -- on the profile-50% path IC
            // itself is already halved by the profile switch, so normal IC = 2x ic; on the other two
            // paths ic was never touched. dropTrendCautionApplied's own fullRequired is computed
            // separately (cautionFullRequired -- adds back what THAT rule really cut from the
            // wiz%, not IC), and the larger of the two wins so either trigger's real
            // shortfall gets caught (see the real determination's own comment for why max(), not a
            // branch, handles the rare case of both firing together). Schedule (5min x 16 attempts, up
            // to 80min) is DelayedBolusWorker's own fixed poll -- see its companion object.
            val triggerLabel = if (delayedProfilePctPreview == 50) "profile=50%" else if (recent50TriggeredPreview) "recent50Triggered" else if (walkingSoonCutApplied) "walkingSoon" else "dropTrendCaution"
            val normalIc = delayedNormalIc(if (delayedProfilePctPreview == 50) ic / 2.0 else ic)
            val profileFullRequired = delayedProfileFullRequired(normalIc)
            val cautionFullRequired = if (cautionDelays) cautionFullRequired() else 0.0
            val fullRequired = max(profileFullRequired, cautionFullRequired)
            // 2026-10-23, per explicit request: say what was held back and why, and that the part over MaxBolus is the carb split's
            val overMax = max(0.0, calculatedTotalInsulin - insulinAfterConstraints)
            val splitPart = if (splitPending && overMax >= 0.01) ", ${decimalFormatter.to2Decimal(overMax)}U of it over MaxBolus is left to the carb split" else ""
            "pending (held back by ${DelayedBolusWorker.heldBackText(triggerLabel)}: needs ${decimalFormatter.to2Decimal(fullRequired)}U without it " +
                "at IC ${decimalFormatter.to2Decimal(normalIc)} ($delayedIcSource), " +
                "${decimalFormatter.to2Decimal(insulinAfterConstraints)}U given now$splitPart; checks every 5min up to 80min)"
        }
        // IC/Profile% reporting -- added 2026-08-30 per explicit request: ic itself (set in doCalc()) is
        // already "recovered" back to its base-100 value whenever the active profile is boosted above
        // 100% (see profileBaseScale's own doc comment), and the separate Recent50 mechanism can halve
        // the carbs-driven insulin WITHOUT touching ic at all -- so the plain ic number alone couldn't
        // answer "was this actually a 130% profile, or a recent50 halving?" without these annotations.
        val icAnnotations = mutableListOf<String>()
        if (profileBaseScale != 1.0) icAnnotations.add("profile@${(profileBaseScale * 100).toInt()}%, recovered to base")
        if (carbsHalvedByRecent50) icAnnotations.add("carbs halved: recent50")
        val icText = "IC=${decimalFormatter.to2Decimal(ic)}" + if (icAnnotations.isNotEmpty()) " (${icAnnotations.joinToString("; ")})" else ""
        val recentEntryText = if (lowBgRecentEntryRule) {
            ", RecentEntry<60min@BG<6 (COB ${if (useCob) "ON" else "off"}, MaxBolus x0.8)"
        } else ""
        // Plain reflection of whatever's in the protein/fat fields -- no checkbox gates this any more
        // (see insulinFromProteinOnly/insulinFromFatOnly's own doc comment); WizardDialog may have
        // auto-filled these from carbs, or the user may have typed/overridden them directly.
        val fpuText = if (protein <= 0 && fat <= 0) "off" else "on (fat=${fat}g/protein=${protein}g)"
        // 2026-10-21, per explicit request: the calculated dose and the dose given now, first, so the MaxBolus cap shows.
        val givenNow = min(calculatedTotalInsulin, maxBolusAllowed)
        val capText = if (calculatedTotalInsulin > maxBolusAllowed + 0.005)
            "Calculated ${decimalFormatter.to2Decimal(calculatedTotalInsulin)}U, given now ${decimalFormatter.to2Decimal(givenNow)}U (MaxBolus), " +
                "over MaxBolus ${decimalFormatter.to2Decimal(calculatedTotalInsulin - givenNow)}U\n"
        else ""
        return capText + "MaxBolus ${decimalFormatter.to2Decimal(maxBolusAllowed)}U$recentEntryText, $icText, Profile=${delayedProfilePctPreview}%, " +
            "Exercise ${if (walkingSoon) "ON" else "off"}, Split ${if (splitPending) "pending" else "none"}, Delayed $delayedLabel, FPU $fpuText"
    }

    // Insulin-only mode of the calculator (2026-11-01, per explicit request), opened from the Insulin dialog: the dose the
    // user typed is given, not the suggestion. Call after doCalc(), with max bolus set as for the calculation. Max bolus and
    // the "Split bolus every" box apply to the typed dose; the calculation saved with it keeps the calculator's own total.
    fun useFixedInsulin(units: Double) {
        suggestedInsulin = calculatedTotalInsulin
        calculatedTotalInsulin = Round.roundTo(units.coerceAtLeast(0.0), activePlugin.activePump.pumpDescription.bolusStep)
        carbsEquivalent = 0.0
        insulinAfterConstraints = constraintChecker.applyBolusConstraints(ConstraintObject(calculatedTotalInsulin, aapsLogger)).value()
    }

    // "Direct 2.00U, calculator suggested 1.40U", or "" for the usual calculator
    private fun directInsulinNote(): String =
        suggestedInsulin?.let { "Direct ${decimalFormatter.to2Decimal(calculatedTotalInsulin)}U, calculator suggested ${decimalFormatter.to2Decimal(it)}U" } ?: ""

    fun createBolusCalculatorResult(): BCR {
        val unit = profileFunction.getUnits()
        val splitNote = splitProjectionNote()
        val alwaysNote = alwaysShownCalcInfoNote()
        val hpSafetyNote = if (hpSafetyApplied) {
            "HP safety ${decimalFormatter.to2Decimal(hpSafetyOriginalDose)}U -> " +
                "${decimalFormatter.to2Decimal(hpSafetyAdjustedDose)}U " +
                "(projected HP ${hpSafetyProjectedMmol?.let { String.format("%.1f", it) } ?: "--"}, " +
                "COB insulin removed ${decimalFormatter.to2Decimal(hpSafetyCobDoseRemoved)}U)"
        } else ""
        // 2026-10-30, per explicit request: the carbs' time offset, so Live and the clients see carbs entered for another time
        val carbTimeNote = if (carbs > 0 && carbTime != 0) {
            val clock = dateUtil.timeString(timeStamp + carbTime * 60_000L)
            (if (carbTime < 0) "Carbs $carbTime min (eaten $clock)" else "Carbs +$carbTime min (for $clock)") +
                if (trendLeftOut) "\nTrend left out: carbs $carbTime min" else ""
        } else ""
        // 2026-12-17, per explicit request (same as v4): the saved calculation says which meal type was picked, so a dose can
        // be read back later against the kind of carbs it was given for. Bread is named too, so the note never leaves it open.
        val mealTypeNote = "Meal type: " + when (carbsType) {
            CarbsType.BREAD -> "Bread"
            CarbsType.CAKE  -> "Cake"
            CarbsType.PIZZA -> "Pizza"
            CarbsType.VERY_FAST -> "Very fast"
        }
        val combinedNote = listOf(directInsulinNote(), notes, mealTypeNote, alwaysNote, carbTimeNote, splitNote, hpSafetyNote).filter { it.isNotEmpty() }.joinToString("\n")
        return BCR(
            timestamp = dateUtil.now(),
            targetBGLow = profileUtil.convertToMgdl(targetBGLow, unit),
            targetBGHigh = profileUtil.convertToMgdl(targetBGHigh, unit),
            isf = profileUtil.convertToMgdl(sens, unit),
            ic = ic,
            bolusIOB = insulinFromBolusIOB,
            wasBolusIOBUsed = includeBolusIOB,
            basalIOB = insulinFromBasalIOB,
            wasBasalIOBUsed = includeBasalIOB,
            glucoseValue = profileUtil.convertToMgdl(bg, unit),
            wasGlucoseUsed = useBg && bg > 0,
            glucoseDifference = bgDiff,
            glucoseInsulin = insulinFromBG,
            glucoseTrend = profileUtil.fromMgdlToUnits(trend, unit),
            wasTrendUsed = useTrend,
            trendInsulin = insulinFromTrend,
            cob = cob,
            wasCOBUsed = useCob,
            cobInsulin = insulinFromCOB,
            carbs = carbs.toDouble(),
            // carbs > 0, not cob > 0 (2026-10-21, per explicit request): new carbs are not in COB yet, so the calc dialog in
            // Treatments never showed the carbs line or the IC. Upstream v4 made the same fix.
            wereCarbsUsed = carbs > 0,
            carbsInsulin = insulinFromCarbs,
            otherCorrection = correction,
            wasSuperbolusUsed = useSuperBolus,
            superbolusInsulin = insulinFromSuperBolus,
            wasTempTargetUsed = useTT,
            // What the calculator suggested, also when a typed dose was given (see useFixedInsulin)
            totalInsulin = suggestedInsulin ?: calculatedTotalInsulin,
            percentageCorrection = percentageCorrection,
            profileName = profileName,
            note = combinedNote
        )
    }

    private fun confirmMessageAfterConstraints(context: Context, advisor: Boolean, quickWizardEntry: QuickWizardEntry? = null): Spanned {

        val actions: LinkedList<String> = LinkedList()
        if (insulinAfterConstraints > 0) {
            val pct = if (percentageCorrection != 100) " ($percentageCorrection%)" else ""
            actions.add(
                rh.gs(app.aaps.core.ui.R.string.bolus) + ": " + rh.gs(app.aaps.core.ui.R.string.format_insulin_units, insulinAfterConstraints).formatColor
                    (context, rh, app.aaps.core.ui.R.attr.bolusColor) + pct
            )
        } else {
            // Added 2026-08-22: the "Bolus:" line used to be omitted entirely when the calculated dose
            // is exactly 0 -- silence, not an explicit statement, was the only signal. Other zero-dose
            // paths in this file (insertZeroDoseTreatment, used by the delayed-bolus/split/protein-fat
            // mechanisms) always leave an explanatory record; this makes the confirmation popup match
            // that same "say it plainly" convention rather than just omitting the line.
            actions.add(
                rh.gs(app.aaps.core.ui.R.string.bolus) + ": " + rh.gs(app.aaps.core.ui.R.string.format_insulin_units, 0.0)
                    .formatColor(context, rh, app.aaps.core.ui.R.attr.bolusColor)
            )
        }
        directInsulinNote().takeIf { it.isNotEmpty() }?.let { actions.add(it) }
        if (carbs > 0 && !advisor) {
            var timeShift = ""
            if (carbTime > 0) {
                timeShift += " (+" + rh.gs(app.aaps.core.ui.R.string.mins, carbTime) + ")"
            } else if (carbTime < 0) {
                timeShift += " (" + rh.gs(app.aaps.core.ui.R.string.mins, carbTime) + ")"
            }
            actions.add(
                rh.gs(app.aaps.core.ui.R.string.carbs) + ": " + rh.gs(app.aaps.core.ui.R.string.format_carbs, carbs)
                    .formatColor(context, rh, app.aaps.core.ui.R.attr.carbsColor) + timeShift
            )
        }
        if (insulinFromCOB > 0) {
            actions.add(
                rh.gs(app.aaps.core.ui.R.string.cobvsiob) + ": " + rh.gs(
                    app.aaps.core.ui.R.string.formatsignedinsulinunits,
                    -insulinFromBolusIOB - insulinFromBasalIOB + insulinFromCOB + insulinFromBG
                ).formatColor(
                    context, rh, app.aaps.core.ui.R.attr
                        .cobAlertColor
                )
            )
            val absorptionRate = iobCobCalculator.ads.slowAbsorptionPercentage(60)
            if (absorptionRate > .25)
                actions.add(rh.gs(app.aaps.core.ui.R.string.slowabsorptiondetected, rh.gac(context, app.aaps.core.ui.R.attr.cobAlertColor), (absorptionRate * 100).toInt()))
        }
        if (abs(insulinAfterConstraints - calculatedTotalInsulin) > activePlugin.activePump.pumpDescription.pumpType.determineCorrectBolusStepSize(insulinAfterConstraints))
            actions.add(
                rh.gs(app.aaps.core.ui.R.string.bolus_constraint_applied_warn, calculatedTotalInsulin, insulinAfterConstraints)
                    .formatColor(context, rh, app.aaps.core.ui.R.attr.warningColor)
            )
        if (hpSafetyApplied) {
            actions.add(
                ("HP safety: ${decimalFormatter.to2Decimal(hpSafetyOriginalDose)}U reduced to " +
                    "${decimalFormatter.to2Decimal(hpSafetyAdjustedDose)}U; projected HP " +
                    "${hpSafetyProjectedMmol?.let { String.format("%.1f", it) } ?: "--"}; " +
                    "COB insulin removed ${decimalFormatter.to2Decimal(hpSafetyCobDoseRemoved)}U")
                    .formatColor(context, rh, app.aaps.core.ui.R.attr.warningColor)
            )
        }
        // Added 2026-10-01, per explicit request: this confirm dialog had NO mention of the FPU
        // (protein+fat) extended series at all, unlike the dialog's own live proteinFatDelayInfo preview
        // and the persisted Calc note's splitProjectionNote() -- someone confirming a bolus with real
        // protein/fat entered had no way to see it was about to schedule an extended series. Reuses
        // warsawFpuPlan() as the single source of truth, same as those other two.
        warsawFpuPlan()?.let { plan ->
            val cappedNote = if (plan.capped) " [CAPPED, full tier=${decimalFormatter.to2Decimal(plan.fullTierInsulin)}U/8h]" else ""
            actions.add(
                ("Protein+Fat: ${decimalFormatter.to2Decimal(plan.totalInsulin)}U over ${plan.durationMinutes}min " +
                    "(${plan.numDoses}x, Warsaw FPU=${decimalFormatter.to2Decimal(plan.fpu)})$cappedNote")
                    .formatColor(context, rh, app.aaps.core.ui.R.attr.infoColor)
            )
            if (heldBackUnits > 0.0)
                actions.add("Given later: ${decimalFormatter.to2Decimal(heldBackUnits)}U held back by the wizard % cut (BG band or falling BG)"
                    .formatColor(context, rh, app.aaps.core.ui.R.attr.infoColor))
            fpuLeftover()?.let { left ->
                actions.add(("Includes ${decimalFormatter.to2Decimal(left.units)}U of protein/fat parts of the " +
                    "${dateUtil.timeString(left.bolusTime)} bolus not given yet (added, not cancelled)")
                    .formatColor(context, rh, app.aaps.core.ui.R.attr.infoColor))
            }
        }
        if (config.AAPSCLIENT && insulinAfterConstraints > 0)
            actions.add(rh.gs(app.aaps.core.ui.R.string.bolus_recorded_only).formatColor(context, rh, app.aaps.core.ui.R.attr.warningColor))
        if (useAlarm && !advisor && carbs > 0 && carbTime > 0)
            actions.add(rh.gs(app.aaps.core.ui.R.string.alarminxmin, carbTime).formatColor(context, rh, app.aaps.core.ui.R.attr.infoColor))
        if (advisor)
            actions.add(rh.gs(app.aaps.core.ui.R.string.advisoralarm).formatColor(context, rh, app.aaps.core.ui.R.attr.infoColor))

        if (mealECarbs > 0)
            actions.add(
                rh.gs(app.aaps.core.ui.R.string.uel_extended_carbs) + ": " +
                    (rh.gs(app.aaps.core.ui.R.string.format_carbs, mealECarbs) + "/" + mealECarbsDurationHours + "h (+" + mealECarbsDelayMinutes + "min) " + mealTypeName)
                        .formatColor(context, rh, app.aaps.core.ui.R.attr.infoColor)
            )
        if (quickWizardEntry != null) {
            val eCarbsYesNo = quickWizardEntry.useEcarbs()
            if (eCarbsYesNo == QuickWizardEntry.YES) {
                val timeOffset = JsonHelper.safeGetInt(quickWizardEntry.storage, "time", 0)
                val duration = JsonHelper.safeGetInt(quickWizardEntry.storage, "duration", 0)
                val carbs2 = JsonHelper.safeGetInt(quickWizardEntry.storage, "carbs2", 0)

                if (carbs2 > 0) {
                    val ecarbsMessage = rh.gs(app.aaps.core.ui.R.string.format_carbs, carbs2) + "/" + duration + "h (+" + timeOffset + "min)"

                    actions.add(
                        rh.gs(app.aaps.core.ui.R.string.uel_extended_carbs) + ": " + ecarbsMessage.formatColor(context, rh, app.aaps.core.ui.R.attr.infoColor)
                    )
                }
            }
        }

        return HtmlHelper.fromHtml(actions.joinToString("<br/>"))
    }

    // QuickWizard limit box inside the confirmation dialog (2026-09-24, low-BG recent-entry rule, see
    // WizardRecentEntry): the caller supplies the box view and a cleanup that restores the real SafetyMaxBolus.
    // The box's own change listener (caller side) writes the temporary limit and calls refreshConfirmation().
    // confirmLimitBoxShown tells the caller whether the dialog really opened (a zero-dose entry never shows it),
    // so it can restore the limit itself when it did not.
    var confirmExtraView: View? = null
    var confirmExtraFinish: (() -> Unit)? = null
    var confirmLimitBoxShown = false
        private set
    private var confirmDialog: androidx.appcompat.app.AlertDialog? = null
    private var confirmMessageBuilder: (() -> Spanned)? = null

    /** Recalculates with the limit now in force (same inputs) and refreshes the open confirmation's text. */
    fun refreshConfirmation() {
        doCalc(
            profile, profileName, tempTarget, carbs, cob, bg, correction, percentageCorrection, useBg, useCob,
            includeBolusIOB, includeBasalIOB, useSuperBolus, useTT, useTrend, useAlarm, notes, carbTime,
            usePercentage, totalPercentage, quickWizard, positiveIOBOnly, protein, fat, walkingSoon
        )
        maxBolusAllowedAtConfirm = constraintChecker.getMaxBolusAllowed().value()
        confirmMessageBuilder?.let { confirmDialog?.setMessage(it()) }
    }

    private fun showWizardConfirmation(ctx: Context, title: String, message: Spanned, rebuildMessage: () -> Spanned, ok: Runnable) {
        val extra = confirmExtraView
        if (extra == null) {
            OKDialog.showConfirmation(ctx, title, message, ok)
            return
        }
        var finished = false
        val finish = {
            if (!finished) {
                finished = true
                confirmExtraFinish?.invoke()
            }
        }
        confirmMessageBuilder = rebuildMessage
        confirmLimitBoxShown = true
        confirmDialog = OKDialog.showConfirmationWithView(
            ctx, title, message, extra,
            ok = Runnable {
                // Snapshot the (possibly edited) limit BEFORE the temporary preference is restored -- see
                // maxBolusAllowedAtConfirm's own doc comment.
                maxBolusAllowedAtConfirm = constraintChecker.getMaxBolusAllowed().value()
                finish()
                ok.run()
            },
            cancel = Runnable { finish() },
            onAbort = Runnable { finish() }
        )
    }

    fun confirmAndExecute(ctx: Context, quickWizardEntry: QuickWizardEntry? = null) {
        // Snapshot HERE, synchronously, before returning to the caller (WizardDialog's OK handler calls
        // dismiss() immediately after this returns, which reverts any live max-bolus-override) -- see
        // maxBolusAllowedAtConfirm's own doc comment for the real bug this fixes.
        maxBolusAllowedAtConfirm = constraintChecker.getMaxBolusAllowed().value()
        // Before the confirmation text is built: it shows where the held part goes (2026-11-14)
        routeCautionHeldBack()
        // insulinFromProteinOnly/insulinFromFatOnly are deliberately excluded from calculatedTotalInsulin
        // (see their own doc comments) — but a protein-only or fat-only entry (no carbs, no other
        // component) still needs to reach commonProcessing() below to schedule its delayed dose, or it
        // silently falls into the "no action selected" branch and the previewed dose never gets scheduled.
        if (calculatedTotalInsulin > 0.0 || carbs > 0.0 || insulinFromProteinOnly > 0.0 || insulinFromFatOnly > 0.0 || heldBackUnits > 0.0) {
            if (accepted) {
                aapsLogger.debug(LTag.UI, "guarding: already accepted")
                return
            }
            accepted = true
            if (calculatedTotalInsulin > 0.0)
                automation.removeAutomationEventBolusReminder()
            if (carbs > 0.0)
                automation.removeAutomationEventEatReminder()
            // A typed dose is given as it is: no "correct now, eat later" choice
            if (suggestedInsulin == null && preferences.get(BooleanKey.OverviewUseBolusAdvisor) && profileUtil.convertToMgdl(bg, profile.units) > 180 && carbs > 0 && carbTime >= 0)
                OKDialog.showYesNoCancel(
                    ctx, rh.gs(app.aaps.core.ui.R.string.bolus_advisor), rh.gs(app.aaps.core.ui.R.string.bolus_advisor_message),
                    { bolusAdvisorProcessing(ctx) },
                    { commonProcessing(ctx, quickWizardEntry) }
                )
            else
                commonProcessing(ctx, quickWizardEntry)
        } else {
            // Record zero bolus + wizard result — shows on graph and syncs to NS (e.g. IOB covered BG).
            // 2026-11-15, per explicit request: with pump-style ids like the part markers, or the NS upload (which only
            // takes boluses with a pumpId) skipped it and clients never saw this 0 marker.
            val zeroTime = dateUtil.now()
            val zeroBolus = BS(
                timestamp = zeroTime,
                amount = 0.0,
                type = BS.Type.NORMAL,
                notes = notes?.ifEmpty { "Wizard: 0U (IOB/COB covered)" } ?: "Wizard: 0U (IOB/COB covered)",
                ids = zeroBolusIds(zeroTime)
            )
            persistenceLayer.insertOrUpdateBolus(zeroBolus, Action.BOLUS, Sources.WizardDialog, zeroBolus.notes).blockingGet()
            persistenceLayer.insertOrUpdateBolusCalculatorResult(createBolusCalculatorResult()).blockingGet()
            OKDialog.show(ctx, rh.gs(app.aaps.core.ui.R.string.boluswizard), rh.gs(app.aaps.core.ui.R.string.no_action_selected))
        }
    }

    private fun bolusAdvisorProcessing(ctx: Context) {
        val confirmMessage = confirmMessageAfterConstraints(ctx, advisor = true)
        OKDialog.showConfirmation(ctx, rh.gs(app.aaps.core.ui.R.string.boluswizard), confirmMessage, {
            DetailedBolusInfo().apply {
                eventType = TE.Type.CORRECTION_BOLUS
                insulin = insulinAfterConstraints
                carbs = 0.0
                context = ctx
                mgdlGlucose = profileUtil.convertToMgdl(bg, profile.units)
                glucoseType = TE.MeterType.MANUAL
                carbTime = 0
                bolusCalculatorResult = createBolusCalculatorResult()
                notes = this@BolusWizard.notes
                uel.log(
                    action = Action.BOLUS_ADVISOR,
                    source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
                    note = notes,
                    listValues = listOf(
                        ValueWithUnit.TEType(eventType),
                        ValueWithUnit.Insulin(insulinAfterConstraints)
                    )
                )
                if (insulin > 0) {
                    commandQueue.bolus(this, object : Callback() {
                        override fun run() {
                            if (!result.success) {
                                uiInteraction.runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.treatmentdeliveryerror), app.aaps.core.ui.R.raw.boluserror)
                            } else
                                automation.scheduleAutomationEventEatReminder()
                        }
                    })
                }
            }
        })
    }

    fun explainShort(): String {
        var message = rh.gs(app.aaps.core.ui.R.string.wizard_explain_calc, ic, sens)
        message += "\n" + rh.gs(app.aaps.core.ui.R.string.wizard_explain_carbs, insulinFromCarbs)
        if (useTT && tempTarget != null) {
            val tt = if (tempTarget?.lowTarget == tempTarget?.highTarget) tempTarget?.lowValueToUnitsToString(profile.units, decimalFormatter)
            else rh.gs(
                app.aaps.core.ui.R.string.wizard_explain_tt_to,
                tempTarget?.lowValueToUnitsToString(profile.units, decimalFormatter),
                tempTarget?.highValueToUnitsToString(profile.units, decimalFormatter)
            )
            message += "\n" + rh.gs(app.aaps.core.ui.R.string.wizard_explain_tt, tt)
        }
        if (useCob) message += "\n" + rh.gs(app.aaps.core.ui.R.string.wizard_explain_cob, cob, insulinFromCOB)
        if (useBg) message += "\n" + rh.gs(app.aaps.core.ui.R.string.wizard_explain_bg, insulinFromBG)
        if (includeBolusIOB) message += "\n" + rh.gs(app.aaps.core.ui.R.string.wizard_explain_iob, -insulinFromBolusIOB - insulinFromBasalIOB)
        if (useTrend) message += "\n" + rh.gs(app.aaps.core.ui.R.string.wizard_explain_trend, insulinFromTrend) +
            if (trendLeftOut) " (carbs earlier)" else ""
        if (useSuperBolus) message += "\n" + rh.gs(app.aaps.core.ui.R.string.wizard_explain_superbolus, insulinFromSuperBolus)
        if (percentageCorrection != 100) {
            message += "\n" + rh.gs(app.aaps.core.ui.R.string.wizard_explain_percent, totalBeforePercentageAdjustment, percentageCorrection, calculatedTotalInsulin)
        }
        if (hpSafetyApplied) {
            message += "\nHP safety: ${decimalFormatter.to2Decimal(hpSafetyOriginalDose)}U -> " +
                "${decimalFormatter.to2Decimal(hpSafetyAdjustedDose)}U, projected HP " +
                "${hpSafetyProjectedMmol?.let { String.format("%.1f", it) } ?: "--"}, " +
                "COB insulin removed ${decimalFormatter.to2Decimal(hpSafetyCobDoseRemoved)}U"
        }
        return message
    }

    @SuppressLint("CheckResult")
    private fun commonProcessing(ctx: Context, quickWizardEntry: QuickWizardEntry? = null) {
        val profile = profileFunction.getProfile() ?: return
        val pump = activePlugin.activePump
        val now = dateUtil.now()

        val confirmMessage = confirmMessageAfterConstraints(ctx, advisor = false, quickWizardEntry)
        showWizardConfirmation(ctx, rh.gs(app.aaps.core.ui.R.string.boluswizard), confirmMessage, { confirmMessageAfterConstraints(ctx, advisor = false, quickWizardEntry) }, {
            // 2026-12-17, per explicit request (same as v4): very fast carbs hold the UAM boost off for the next hour (see
            // FAST_CARBS_BLOCK_MINUTES). Marked when the user confirms, not when the pump reports back: the carbs are eaten
            // either way, so a delivery that fails needs the block more, not less.
            // The next calculator bolus clears it again, also inside the hour: that dose was worked out with the fast carbs
            // already in the picture, so whatever happens after it is a new rise. Only a dose from the calculator clears it;
            // an SMB does not, or the loop would lift its own block.
            if (carbsType == CarbsType.VERY_FAST) preferences.put(LongNonKey.ApsAutoIsfFastCarbsAt, dateUtil.now())
            else if (insulinAfterConstraints > 0.0) preferences.put(LongNonKey.ApsAutoIsfFastCarbsAt, 0L)
            // Same protein/fat-only fix as confirmAndExecute()'s own guard above.
            if (insulinAfterConstraints > 0 || carbs > 0 || insulinFromProteinOnly > 0.0 || insulinFromFatOnly > 0.0 || heldBackUnits > 0.0) {
                if (useSuperBolus) {
                    if (loop.allowedNextModes().contains(RM.Mode.SUPER_BOLUS)) {
                        loop.handleRunningModeChange(
                            durationInMinutes = 2 * 60,
                            profile = profile,
                            newRM = RM.Mode.SUPER_BOLUS,
                            action = Action.SUPERBOLUS_TBR,
                            source = Sources.WizardDialog
                        )
                        rxBus.send(EventRefreshOverview("WizardDialog"))
                    }

                    if (pump.pumpDescription.tempBasalStyle == PumpDescription.ABSOLUTE) {
                        commandQueue.tempBasalAbsolute(0.0, 120, true, profile, PumpSync.TemporaryBasalType.NORMAL, object : Callback() {
                            override fun run() {
                                if (!result.success) {
                                    uiInteraction.runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.temp_basal_delivery_error), app.aaps.core.ui.R.raw.boluserror)
                                }
                            }
                        })
                    } else {
                        commandQueue.tempBasalPercent(0, 120, true, profile, PumpSync.TemporaryBasalType.NORMAL, object : Callback() {
                            override fun run() {
                                if (!result.success) {
                                    uiInteraction.runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.temp_basal_delivery_error), app.aaps.core.ui.R.raw.boluserror)
                                }
                            }
                        })
                    }
                }
                DetailedBolusInfo().apply {
                    eventType = TE.Type.BOLUS_WIZARD
                    insulin = insulinAfterConstraints
                    carbs = this@BolusWizard.carbs.toDouble()
                    context = ctx
                    mgdlGlucose = profileUtil.convertToMgdl(bg, profile.units)
                    glucoseType = TE.MeterType.MANUAL
                    carbsTimestamp = now + T.mins(this@BolusWizard.carbTime.toLong()).msecs()
                    bolusCalculatorResult = createBolusCalculatorResult()
                    // Added 2026-08-22: auto-append an explanatory note when the calculated dose is
                    // exactly 0 (carbs-only outcome), matching insertZeroDoseTreatment's convention
                    // elsewhere in this file (e.g. "Db30: 0U (IOB rose 0.45U)") -- previously this path's
                    // notes field was left as whatever the user typed (usually nothing), so a carbs-only
                    // record left no trail explaining that a Wizard calculation ran and concluded zero.
                    notes = this@BolusWizard.notes +
                        if (insulinAfterConstraints == 0.0) " Wizard: 0U calculated" else ""
                    // Real delivery path (insulin and/or carbs to actually record/deliver). Protein/fat-only
                    // entries (insulin==0 && carbs==0) deliberately do NOT take this branch — see the
                    // else-if below for why.
                    if (insulin > 0 || carbs > 0) {
                        val action = when {
                            insulinAfterConstraints == 0.0 -> Action.CARBS
                            carbs == 0.0                   -> Action.BOLUS
                            else                           -> Action.TREATMENT
                        }
                        uel.log(
                            action = action,
                            source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
                            note = notes,
                            listValues = listOfNotNull(
                                ValueWithUnit.TEType(eventType),
                                ValueWithUnit.Insulin(insulinAfterConstraints).takeIf { insulinAfterConstraints != 0.0 },
                                ValueWithUnit.Gram(this@BolusWizard.carbs).takeIf { this@BolusWizard.carbs != 0 },
                                ValueWithUnit.Minute(carbTime).takeIf { carbTime != 0 }
                            )
                        )
                        commandQueue.bolus(this, object : Callback() {
                            override fun run() {
                                if (!result.success) {
                                    uiInteraction.runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.treatmentdeliveryerror), app.aaps.core.ui.R.raw.boluserror)
                                } else {
                                    if (useAlarm && carbs > 0 && carbTime > 0) {
                                        automation.scheduleTimeToEatReminder(T.mins(carbTime.toLong()).secs().toInt())
                                    }
                                    // Schedule the DELAYED BOLUS (not the equal-parts split bolus) when enabled and
                                    // EITHER profile is 50%, OR recent50ShouldReduceWizard() (LowBG=50recent /
                                    // BG<5.0mmol, AND still falling — see that helper). Re-checked live here rather
                                    // than carried via a stored flag, same as delayedProfilePct itself is re-derived
                                    // live rather than remembered from the calc step above. The SMB preference is
                                    // deliberately NOT a gate (that was the original spec's error): instead SMBs
                                    // are actively blocked below for the delayed-check window, so the delayed
                                    // dose and SMBs can never double-dose. Also scheduled when the immediate dose
                                    // is 0 but carbs were entered (e.g. IOB swallowed the 50% dose).
                                    // Must use activeProfileSwitchPct(), not profile?.percentage directly:
                                    // when the active profile is a ProfileSealed.EPS, .percentage is always
                                    // 100 (baked into the rates) — see activeProfileSwitchPct()'s own comment
                                    // below. Using the raw property here silently missed every EPS-backed 50%
                                    // switch (confirmed via log: a 2026-07-25 delayed bolus never scheduled
                                    // because of exactly this — the adjacent EqualSplitBolus log line in the
                                    // same callback correctly read profilePct=50/type=EPS at the same instant).
                                    val delayedProfilePct = activeProfileSwitchPct()
                                    val recent50Triggered = recent50ShouldReduceWizard()
                                    // walkingSoonCutApplied: delayed only if the immediate % was actually
                                    // reduced. Seated QuickWizard always-on must not arm this path.
                                    // dropTrendCautionApplied (2026-10-02, per explicit request): a fourth
                                    // reason -- see WizardDropTrendCaution's own doc comment for why this
                                    // rule now feeds this existing mechanism instead of staying untouched by
                                    // it, and dropTrendCautionApplied's own doc comment for where it's set.
                                    if ((insulinAfterConstraints > 0 || carbs > 0) &&
                                        preferences.get(BooleanKey.WizardDelayedBolusEnabled) &&
                                        (delayedProfilePct == 50 || recent50Triggered || walkingSoonCutApplied || cautionDelays)
                                    ) {
                                        // FullRequired uses normal IC. On the profile-50% path, ic itself is
                                        // already halved by the profile switch, so normal IC = 2x ic. On the
                                        // recent50Triggered path, ic was never touched (only insulinFromCarbsOnly
                                        // was manually halved above), so ic is already the normal one.
                                        // Since 2026-11-14: the Standard profile's IC at 100%, see delayedNormalIc()
                                        val normalIc = delayedNormalIc(if (delayedProfilePct == 50) ic / 2.0 else ic)
                                        val profileFullRequired = delayedProfileFullRequired(normalIc)
                                        // dropTrendCautionApplied's own fullRequired adds back what THAT rule
                                        // cut from the wiz% (cautionFullRequired, since 2026-12-14), unrelated
                                        // to IC -- when it's the ONLY trigger, profileFullRequired above still
                                        // comes out close to insulinAfterConstraints itself (percentageCorrection
                                        // already carries this rule's own reduction, so undoing IC alone doesn't
                                        // recover it), so max() correctly picks this one instead. When BOTH fire
                                        // together (rare), max() is a simple, conservative combination rather
                                        // than modelling the exact compounding.
                                        // 2026-11-14, per explicit request: from the uncapped total, not the dose given. The caution
                                        // cuts the max bolus too, so the given dose (e.g. 1.2 U) undercounted the full need: the
                                        // follow-up then stopped short of the normal wizard percent. The part over max bolus that
                                        // the carb split gives is taken off by DelayedBolusWorker (splitShare), as before.
                                        val cautionFullRequired = if (cautionDelays) cautionFullRequired() else 0.0
                                        val fullRequired = max(profileFullRequired, cautionFullRequired)
                                        // Block SMBs for the whole delayed-check window (16 × 5 min + margin).
                                        // DelayedBolusWorker releases the block early on delivery/give-up/cancel.
                                        // Must stay in lock-step with DelayedBolusWorker's own max-attempts (MAX_ATTEMPTS = 16 x POLL_MINUTES = 5):
                                        // if this were shorter, SMBs would resume mid-window while the delayed
                                        // dose could still land later, risking a double-dose neither side accounts for.
                                        preferences.put(LongKey.DelayedBolusBlockSmbUntil, dateUtil.now() + T.mins(85).msecs())
                                        val triggerLabel = if (delayedProfilePct == 50) "profile=50%" else if (recent50Triggered) "recent50Triggered" else if (walkingSoonCutApplied) "walkingSoon" else "dropTrendCaution"
                                        // originalCarbs (added 2026-08-26): captured HERE so DelayedBolusWorker can scale the
                                        // remainder by leftover COB. originalIob is still passed for in-flight jobs and is
                                        // not subtracted from the remainder (2026-09-15; see DelayedBolusWorker).
                                        val originalIob = iobCobCalculator.calculateIobFromBolus().iob +
                                            iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().basaliob
                                        aapsLogger.info(LTag.CORE, "Delayed bolus: scheduling WorkManager — $triggerLabel dose=${insulinAfterConstraints}U fullRequired=${fullRequired}U (normalIC=$normalIc IOB=${insulinFromBolusIOB}U pct=${percentageCorrection}%), SMBs blocked 85 min")
                                        DelayedBolusWorker.enqueue(
                                            ctx, insulinAfterConstraints, fullRequired, attempt = 1, originalCarbs = carbs, originalIob = originalIob,
                                            heldBackBy = triggerLabel, overMaxBolus = max(0.0, calculatedTotalInsulin - insulinAfterConstraints),
                                            // 2026-11-28, per explicit request: sized at the Standard IC grows on a stronger profile only
                                            // (2026-11-14 rule); on the running profile's own IC it follows the profile both ways
                                            sizingIc = normalIc,
                                            sizingProfile = delayedIcProfile.ifBlank { profileFunction.getOriginalProfileName() },
                                            sizingUpOnly = delayedIcProfile.isNotBlank()
                                        )
                                        // Careportal marker: delayed-bolus onset (checks follow as Db5/Db10/.../Db80)
                                        // NoteTimestampAllocator.next() — see its own doc comment: guards against
                                        // this note silently losing a same-millisecond dedup race to some other
                                        // note created in the same cycle (insertPumpTherapyEventIfNewByTimestamp
                                        // dedupes purely on (type, timestamp), not note text).
                                        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
                                            therapyEvent = TE(
                                                timestamp = NoteTimestampAllocator.next(dateUtil.now()),
                                                type = TE.Type.NOTE,
                                                glucoseUnit = profileFunction.getUnits()
                                            ).also {
                                                it.note = "Db0"
                                                it.duration = T.mins(5).msecs()
                                            },
                                            action = Action.CAREPORTAL,
                                            source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
                                            note = "Delayed bolus scheduled",
                                            listValues = listOf()
                                        ).blockingGet()
                                    }
                                    scheduleSplitProteinFatDoses()
                                }
                            }
                        })
                    } else if (insulinFromProteinOnly > 0.0 || insulinFromFatOnly > 0.0 || heldBackUnits > 0.0) {
                        // Protein/fat only — nothing to actually deliver right now (0U insulin, 0 carbs), so
                        // deliberately skip commandQueue.bolus() entirely: calling it with an empty
                        // DetailedBolusInfo drives the real pump-delivery UI (BolusProgressDialog), which has
                        // no defined behavior for "deliver 0 units" and hangs, requiring a force-stop to
                        // recover. Go straight to scheduling instead — there's no immediate treatment to log.
                        scheduleSplitProteinFatDoses()
                    }
                    bolusCalculatorResult?.let { persistenceLayer.insertOrUpdateBolusCalculatorResult(it).blockingGet() }
                    // Record zero bolus on graph/NS when insulin is 0 (e.g. IOB covers BG, only carbs logged)
                    if (insulinAfterConstraints == 0.0) {
                        // 2026-11-15: pump-style ids so the NS upload takes it (it skips boluses without a pumpId)
                        val zeroBolus = BS(
                            timestamp = now,
                            amount = 0.0,
                            type = BS.Type.NORMAL,
                            notes = notes?.ifEmpty { "Wizard: 0U (IOB covered)" } ?: "Wizard: 0U (IOB covered)",
                            ids = zeroBolusIds(now)
                        )
                        persistenceLayer.insertOrUpdateBolus(zeroBolus, Action.BOLUS, Sources.WizardDialog, zeroBolus.notes).blockingGet()
                    }
                }
            }
            if (quickWizardEntry != null) {
                scheduleECarbsFromQuickWizard(ctx, quickWizardEntry)
            }
            scheduleMealECarbs(ctx, quickWizardEntry)
        })
    }

    // Combined protein+fat Warsaw-FPU delivery plan: fat/protein-units (FPU = (9×fat_g + 4×protein_g)/100)
    // set ONE shared extended-delivery duration for BOTH components together (real Warsaw treats
    // fat and protein as one combined load, not two independently-timed contributions), which is then
    // split into roughly-hourly sub-doses, each delivered through the existing
    // scheduleSingleDelayedDose() gate (BG safety and insulinReq cap, independently, at
    // ITS OWN delivery time — nothing new to build there, just calling it more than twice).
    // insulinFromProteinOnly/insulinFromFatOnly (see doCalc()) already carry the real Warsaw per-gram
    // strength; this only decides duration/split, not amount. Returns null when there's nothing to
    // schedule (no protein or fat entered). Shared by scheduleSplitProteinFatDoses() (the real schedule),
    // splitProjectionNote() (the calc-note PREVIEW of the same plan), and WizardDialog's own live
    // proteinFatDelayInfo preview — public rather than private specifically so the UI-layer preview
    // calls this SAME function instead of re-deriving the FPU/duration formula itself, which would
    // otherwise risk drifting out of sync with the real schedule exactly like splitProjectionNote()'s
    // own doc comment already warns about for the carb-split preview.
    // totalInsulin: the ACTUAL amount that will be delivered by this plan (perDoseInsulin * numDoses) --
    // less than fullTierInsulin whenever capped is true. fullTierInsulin: what the real, uncapped
    // Warsaw tier would deliver (perDoseInsulin * tierHours) -- shown alongside totalInsulin so a
    // capped plan's shortfall is visible, not just its own (already-reduced) total.
    data class WarsawFpuPlan(
        val fpu: Double, val durationMinutes: Int, val numDoses: Int, val perDoseInsulin: Double,
        val totalInsulin: Double, val fullTierInsulin: Double, val capped: Boolean, val intervalMinutes: Int = 30
    )

    // FPU picks 3, 4, 5 or 8 hours. Only the 8-hour tier can be capped by the duration input.
    // The cap removes its share of the total; changing spacing between 30 and 60 minutes does not.
    // The last part stays at the duration cap when it falls between full-hour boundaries.
    // Give rest later (2026-11-12, per explicit request, as in v4): the held-back insulin rides on the protein/fat series,
    // or, with no protein or fat, becomes its own 3 hour series of 6 parts every 30 min. Each part keeps the usual checks.
    /**
     * 2026-12-15, per explicit request: protein/fat (FPU) parts of the last entry that are still waiting when this entry has its
     * own protein/fat. They are added to this entry's parts instead of being cancelled (15 Dec 16:58: 6 g with protein/fat
     * cancelled 1.20 U of the 15:40 meal's parts). [token] is that entry's schedule, [bolusTime] its time, [labels] the parts.
     */
    data class FpuLeftover(val token: Long, val units: Double, val bolusTime: Long, val labels: List<String>)

    // Fixed when this entry schedules its parts: after that the waiting parts are this entry's own
    private var fpuLeftoverFixed: FpuLeftover? = null
    private var fpuLeftoverIsFixed = false

    /** The leftover this entry takes on, see [FpuLeftover]. Null when this entry has no protein/fat or nothing waits. */
    fun fpuLeftover(): FpuLeftover? {
        if (fpuLeftoverIsFixed) return fpuLeftoverFixed
        if (proteinFatPlan() == null) return null
        val token = ScheduledDoseSupersession.current()
        if (token <= 0L) return null
        val parts = PendingFollowUps.waitingFpuParts(preferences, token)
        val units = parts.sumOf { it.optDouble("dose", 0.0) } + FpuCarryOver.peek(token)
        if (units <= 0.0) return null
        return FpuLeftover(token, units, parts.firstOrNull()?.optLong("bolusTime") ?: 0L, parts.map { it.optString("label") })
    }

    fun warsawFpuPlan(): WarsawFpuPlan? {
        val plan = proteinFatPlan()
        val held = heldBackUnits + (fpuLeftover()?.units ?: 0.0)
        if (held <= 0.0) return plan
        if (plan == null) return WarsawFpuPlan(0.0, 3 * 60, 6, held / 6, held, held, capped = false, intervalMinutes = 30)
        val total = plan.totalInsulin + held
        return plan.copy(perDoseInsulin = total / plan.numDoses, totalInsulin = total, fullTierInsulin = plan.fullTierInsulin + held)
    }

    private fun proteinFatPlan(): WarsawFpuPlan? {
        val totalRequiredInsulin = insulinFromProteinOnly + insulinFromFatOnly
        if (totalRequiredInsulin <= 0.0) return null
        val fpu = (9 * fat + 4 * protein) / 100.0
        val tierHours = when {
            fpu <= 1.0 -> 3
            fpu <= 2.0 -> 4
            fpu <= 3.0 -> 5
            else       -> 8
        }
        val interval = fpuIntervalMinutes.coerceIn(30, 60)
        // The cap and total do not change with the selected spacing.
        val duration = if (tierHours == 8) floor(warsawDurationHours.coerceIn(0.0, 8.0) * 2).toInt() * 30 else tierHours * 60
        if (duration <= 0) return null
        val numDoses = (duration + interval - 1) / interval
        val deliveredTotal = totalRequiredInsulin * duration / (tierHours * 60)
        return WarsawFpuPlan(fpu, duration, numDoses, deliveredTotal / numDoses, deliveredTotal,
            totalRequiredInsulin, capped = duration < tierHours * 60, intervalMinutes = interval)
    }

    // Carb-split bolus: profile% at or above 100 (a boosted profile still needs its correctly-scaled,
    // larger recalculated dose split if it exceeds maxBolus — excluding >100 was a bug, not intentional;
    // only a REDUCED profile, where the assumptions this recalculation relies on don't hold, should be
    // excluded), total > maxBolus, enabled per-bolus. SMBs are never blocked here — the old
    // equal-parts/SplitBolusBlockSmbUntil mode is gone entirely; every split is BG-gated and
    // IOB-delta-sized instead (see scheduleReducedPartsSplitBolus). Also schedules the combined
    // protein+fat Warsaw-FPU extended dose series (see warsawFpuPlan() above). Extracted into its own
    // function so it can be called either from commandQueue.bolus()'s success callback (a real
    // immediate delivery/carbs-record happened), or directly, synchronously, for a protein/fat-only
    // entry that never goes through commandQueue.bolus() at all (see the call sites in
    // commonProcessing()).
    /**
     * 2026-10-16, per explicit request: the UAM Tier3 pseudo-wizard (full AAPS on the Virtual pump only) schedules ONLY the
     * Warsaw protein+fat series of this calculation, through the same scheduler as a confirmed wizard. So, as usual, it
     * cancels doses still pending from an earlier wizard and is cancelled by a later one, and each part keeps its BG and
     * insulinReq checks. No immediate dose and no carbs record. Call it after doCalc() with carbs = 0 and only protein and fat.
     */
    fun scheduleFpuSeriesOnly(firstDelayMinutes: Int = 0) {
        if (insulinFromProteinOnly + insulinFromFatOnly <= 0.0) return
        fpuFirstDelayMinutes = firstDelayMinutes
        scheduleSplitProteinFatDoses()
    }

    /**
     * When the first part of a [scheduleFpuSeriesOnly] series is due, in minutes, or 0 for the usual one interval.
     *
     * 2026-12-20, per explicit request: a Tier 3 UAM boost's series starts at 60 minutes, not 30. The boost fires on a fast
     * rise, so 30 minutes later the rise is often already turning and the first part would be judged on the rise that caused
     * the boost rather than on what the boost did. An hour later the boost's own effect is in the readings the gates read.
     * Every later part keeps the plan's own spacing.
     */
    private var fpuFirstDelayMinutes: Int = 0

    private fun scheduleSplitProteinFatDoses() {
        // A combined insulin/carbs entry can report success from both pump delivery and
        // asynchronous carb persistence. Claim this confirmation once, before bumping the
        // supersession token, so its second callback cannot cancel its own pending doses.
        if (!followUpSchedulingStarted.compareAndSet(false, true)) {
            aapsLogger.debug(LTag.CORE, "SplitBolus: duplicate scheduling callback ignored")
            return
        }
        val schedulingPct = activeProfileSwitchPct()
        // 2026-11-28, per explicit request: the carb split is sized at this calculation's IC (100%: it only runs at 100% or more)
        splitSizingIc = ic
        splitSizingProfile = profileFunction.getOriginalProfileName()
        // Superbolus (this wizard's own useSuperBolus above, OR any other still-active one) blocks
        // carb-split/protein/fat scheduling entirely — a superbolus already bakes in its own specific 2h
        // TBR-suspension tradeoff; layering split/delayed doses on top of that window risks over-delivery
        // neither side accounts for.
        val superBolusActive = loop.runningMode == RM.Mode.SUPER_BOLUS
        // Claims this confirmation's own supersession token — see ScheduledDoseSupersession's own doc
        // comment. Bumping here (rather than only reading it) means THIS confirmation also retires any
        // earlier still-pending schedule (from a previous wizard confirm, a manual bolus via InsulinDialog,
        // or carbs entered via CarbsDialog), not just the reverse.
        // 2026-12-15: the last entry's waiting protein/fat parts join this entry's parts (see FpuLeftover), read before the bump
        val leftover = if (!superBolusActive && warsawAllowedAt(schedulingPct)) fpuLeftover() else null
        fpuLeftoverFixed = leftover
        fpuLeftoverIsFixed = true
        if (leftover != null) {
            FpuMovedTokens.add(leftover.token)
            FpuCarryOver.take(leftover.token)
            FpuSeriesSlide.clear(leftover.token)
            PendingFollowUps.removeFpuParts(preferences, leftover.token)
        }
        val myScheduleToken = ScheduledDoseSupersession.bump()
        if (leftover != null) movedFpuNote(leftover)
        // A new meal: nothing of its carb split is dealt with yet (see LongKey.ApsAutoIsfSplitHandledMilliU)
        preferences.put(LongKey.ApsAutoIsfSplitHandledMilliU, 0L)
        // IOB right before THIS (the first/immediate) dose, from doCalc()'s own fields.
        val iobBeforeFirstDose = insulinFromBolusIOB + insulinFromBasalIOB
        // Sum of everything actually scheduled below (carb-split residual, protein, fat) — used for the
        // single combined CarePortal note after all three checks, so it only counts what really got
        // scheduled, not just what was calculated.
        var totalProjectedFutureSplitDoses = 0.0
        // Human-readable detail per component actually scheduled below — joined into the combined note's
        // full audit text (User Entry log) so it says WHAT/WHEN, not just that something was scheduled.
        val noteDetails = mutableListOf<String>()
        // maxBolusAllowedAtConfirm, not a fresh query -- this callback runs asynchronously, after
        // WizardDialog has already been dismissed and reverted any live max-bolus-override the user set
        // via its own stepper; a fresh query here would silently use the pre-override limit instead,
        // triggering (or missing) a split against a number the user never actually confirmed against.
        if (!splitBolusScheduled &&
            !superBolusActive &&
            manualSplitBolusEnabled &&
            schedulingPct >= 100 &&
            (calculatedTotalInsulin > maxBolusAllowedAtConfirm || splitHeldUnits > 0.0)
        ) {
            splitBolusScheduled = true
            val maxPart = maxBolusAllowedAtConfirm
            val intervalMins = manualSplitBolusIntervalMins
            // 2026-11-14: the falling-BG caution's held part (splitHeldUnits) follows in the same parts, so the follow-up
            // reaches the normal wizard percent. Then what was given now is the real first part, which may be under maxPart.
            val followUpTotal = calculatedTotalInsulin + splitHeldUnits
            val givenNow = if (splitHeldUnits > 0.0) insulinAfterConstraints else maxPart
            val numParts = if (splitHeldUnits > 0.0) 2 else ceil(calculatedTotalInsulin / maxPart).toInt()
            if (numParts > 1) {
                val residual = followUpTotal - givenNow // part 1 (100% of maxPart, or the dose given now) already delivered synchronously above
                // Becomes the baseline the first scheduled split's IOB-delta is measured against once
                // maxPart (this dose) is added to it, matching "gap start = IOB before a dose + that dose's
                // own amount" throughout.
                aapsLogger.info(
                    LTag.CORE,
                    "ReducedSplitBolus: residual ${residual}U, first scheduled part starts from ${maxPart}U every ${intervalMins}min, SMBs allowed, BG- and IOBdelta-gated"
                )
                scheduleReducedPartsSplitBolus(residual, maxPart, iobBeforeFirstDose + givenNow, intervalMins, schedulingPct, myScheduleToken)
                totalProjectedFutureSplitDoses += residual
                noteDetails.add("carb split ${decimalFormatter.to2Decimal(residual)}U left, in parts every $intervalMins min for up to $SPLIT_RETRY_WINDOW_MIN min while BG allows")
            }
        }
        // Shared baseline for the Warsaw-FPU series' OWN IOB-delta reduction: IOB right after the actual
        // delivered immediate dose (insulinAfterConstraints — carbs/BG/etc only, since protein/fat are
        // excluded from it) joined the pool. A lot of SMBs firing between now and any one of the series'
        // own delivery points can already cover much of the anticipated protein/fat-driven rise — see
        // scheduleSingleDelayedDose. Shared across every sub-dose (not recomputed per-dose) since it's
        // meant to capture the state right after the immediate bolus, once, not drift as the series runs.
        val iobBaselineForDelayedDoses = iobBeforeFirstDose + insulinAfterConstraints
        // Combined protein+fat Warsaw-FPU series: see warsawFpuPlan()'s own doc comment for why this is
        // ONE combined plan (shared duration from combined FPU) rather than protein and fat each on
        // their own fixed +120min/+180min timer as before 2026-09-12. Decoupled from
        // manualSplitBolusEnabled (the "Split bolus every" checkbox) entirely — fires whenever protein
        // or fat was entered, regardless of whether carb-splitting is enabled/needed for this bolus —
        // its own amount, its own timing, its own gate. Still requires schedulingPct >= 100, same
        // reasoning as carb-splits: at any other percentage the carb-equivalent this amount was computed
        // from no longer reflects reality. Each sub-dose is independently BG- and IOBdelta-gated, AT ITS
        // OWN delivery time, by scheduleSingleDelayedDose() — same mechanism as before, just called
        // numDoses times instead of once each for protein/fat.
        // 2026-11-17, per explicit request: a 50% profile also schedules it, at the Standard IC (see warsawAllowedAt).
        warsawFpuPlan()?.let { plan ->
            if (!fpuDoseScheduled && !superBolusActive && warsawAllowedAt(schedulingPct)) {
                fpuDoseScheduled = true
                aapsLogger.info(
                    LTag.CORE,
                    "DelayedDose(fpu): FPU=${plan.fpu} duration=${plan.durationMinutes}min split into " +
                        "${plan.numDoses} dose(s) of ${plan.perDoseInsulin}U each, BG- and IOBdelta-gated per dose" +
                        if (plan.capped) " [CAPPED at ${plan.durationMinutes / 60.0}h, full tier=${plan.fullTierInsulin}U/8h]" else ""
                )
                val step = activePlugin.activePump.pumpDescription.bolusStep
                val parts = (1..plan.numDoses).map { warsawPartUnits(plan.totalInsulin, plan.numDoses, it, step) }
                val lastPart = parts.indexOfLast { it > 0.0 } + 1
                val scheduledTotal = parts.sum()
                preferences.put(LongKey.ApsAutoIsfPendingWarsawRemainingMilliU, Math.round(scheduledTotal * 1000))
                val scheduledAt = dateUtil.now()
                for (i in 1..plan.numDoses) {
                    val part = parts[i - 1]
                    if (part <= 0.0) continue
                    // The whole series slides by this much when the caller asked for a later start; see fpuFirstDelayMinutes.
                    val startOffset = (fpuFirstDelayMinutes - plan.intervalMinutes).coerceAtLeast(0)
                    val delayMins = if (plan.numDoses == 1) plan.durationMinutes.coerceAtLeast(1) + startOffset
                    else minOf(i * plan.intervalMinutes, plan.durationMinutes) + startOffset
                    // When the NEXT part is due: a failed check on this part is re-checked every 10 min until 10 min before it.
                    val nextIndex = (i + 1..plan.numDoses).firstOrNull { parts[it - 1] > 0.0 }
                    val nextDueAt = nextIndex?.let { scheduledAt + T.mins((minOf(it * plan.intervalMinutes, plan.durationMinutes) + startOffset).toLong()).msecs() }
                    // 2026-10-14, per explicit request: the label is only shown text (notes, Treatments row, calculation
                    // record, log), so it says which part this is and marks the last one, e.g. "fpu2 of 4", "fpu4 (last of 4)".
                    val partLabel = if (i == lastPart) "fpu$i (last of ${plan.numDoses})" else "fpu$i of ${plan.numDoses}"
                    scheduleSingleDelayedDose(
                        part, delayMins, partLabel, schedulingPct, iobBaselineForDelayedDoses, myScheduleToken,
                        deliverAt = scheduledAt + T.mins(delayMins.toLong()).msecs(), isLast = i == lastPart, nextDueAt = nextDueAt,
                        retryLater = delayFpuInsteadOfCancel
                    )
                }
                totalProjectedFutureSplitDoses += scheduledTotal
                noteDetails.add(
                    "protein+fat ${decimalFormatter.to2Decimal(plan.totalInsulin)}U over ${plan.durationMinutes}min " +
                        (if (fpuFirstDelayMinutes > 0) "starting in ${fpuFirstDelayMinutes}min " else "") +
                        "(${plan.numDoses}x, Warsaw FPU=${decimalFormatter.to2Decimal(plan.fpu)})" +
                        (leftover?.let { ", incl. ${decimalFormatter.to2Decimal(it.units)}U left from the ${dateUtil.timeString(it.bolusTime)} bolus" } ?: "")
                )
            }
        }
        // Single combined CarePortal note marking that split/protein/fat dosing was just scheduled, with
        // the total amount still to come (e.g. "S1.30") — separate from each individual part's own
        // delivered-treatment note, so there's one visible marker at the moment of scheduling itself, not
        // just after each part lands.
        if (totalProjectedFutureSplitDoses > 0.0) {
            persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
                therapyEvent = TE(
                    // NoteTimestampAllocator.next() — see cancelDoseNote's own comment on why a bare
                    // dateUtil.now() risks silently losing this note to a same-millisecond dedup collision.
                    timestamp = NoteTimestampAllocator.next(dateUtil.now()),
                    type = TE.Type.NOTE,
                    glucoseUnit = profileFunction.getUnits()
                ).also {
                    it.note = "S${decimalFormatter.to2Decimal(totalProjectedFutureSplitDoses)}"
                    it.duration = T.mins(1).msecs()
                },
                action = Action.CAREPORTAL,
                source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
                note = "Split/protein/fat dosing scheduled: " + noteDetails.joinToString(", "),
                listValues = listOf()
            ).blockingGet()
        }
    }

    // Recent50 delayed-bolus / carb-halving gate. Already associated (kept):
    //   - not used when the running profile is already 50% (that path halves via doubled IC;
    //     stacking both would quarter the meal)
    //   - LowBG=50recent, OR wizard BG < 5.0 mmol with delta <= 0
    //   - delayed-bolus master switch and (insulin or carbs) are applied by the callers
    // Added 2026-09-04: also BGL < 6.5 mmol and Delta, SDelta, LDelta all < -0.1 mmol.
    // Otherwise leftover 50recent after BG has recovered still delayed the meal and halved
    // carbs; callers then keep full percent and IC.
    private fun recent50ShouldReduceWizard(): Boolean {
        if (activeProfileSwitchPct() == 50) return false
        val gs = glucoseStatus
        val recent50OrLowFlat = automationStateService.inState("LowBG", "50recent") ||
            (bg > 0 && profileUtil.convertToMgdl(bg, profile.units) < 90.0 /* 5.0 mmol */ && (gs?.delta ?: 0.0) <= 0.0)
        if (!recent50OrLowFlat) return false
        if (gs == null) return false
        val bgMgdl = if (bg > 0) profileUtil.convertToMgdl(bg, profile.units) else gs.glucose
        val fallingMgdl = -0.1 * Constants.MMOLL_TO_MGDL
        return bgMgdl < 6.5 * Constants.MMOLL_TO_MGDL &&
            gs.delta < fallingMgdl &&
            gs.shortAvgDelta < fallingMgdl &&
            gs.longAvgDelta < fallingMgdl
    }

    // Returns the active profile switch percentage. EPS bakes percentage into rates (pct=100),
    // so we must read originalPercentage from the raw EPS value — same approach as OpenAPSAutoISFPlugin.
    private fun activeProfileSwitchPct(): Int {
        val profile = profileFunction.getProfile()
        val pct = if (profile is ProfileSealed.EPS) profile.value.originalPercentage else profile?.percentage ?: 100
        aapsLogger.info(LTag.CORE, "SplitBolus: profilePct=$pct (type=${profile?.javaClass?.simpleName})")
        return pct
    }

    // Protein/fat (Warsaw) parts: at 100% or more, and since 2026-11-17 (per explicit request) also on a 50% profile, where
    // they are sized at the Standard IC (see insulinFromProteinOnly). Other reduced profiles still hold and then cancel them.
    private fun warsawAllowedAt(pct: Int): Boolean = pct >= 100 || pct == 50

    /**
     * True when the running profile is one of the Low roles: the plain Low name, or Low tier A, B or C. The names come
     * from the same preferences as the loop's "ProfTier" line and are compared without end spaces or capitals.
     */
    private fun runningProfileIsLowTier(): Boolean {
        val running = profileFunction.getOriginalProfileName().trim().lowercase()
        if (running.isEmpty()) return false
        val lowRoles = listOf(
            StringKey.ApsAutoIsfLowProfileName, StringKey.ApsAutoIsfLowTierAProfileName,
            StringKey.ApsAutoIsfLowTierBProfileName, StringKey.ApsAutoIsfLowTierCProfileName,
        )
        return lowRoles.any { key ->
            // String? on purpose: an unstubbed test mock returns null here
            val name: String? = preferences.get(key)
            name?.trim()?.lowercase()?.takeIf { it.isNotBlank() } == running
        }
    }

    /**
     * IC for the delayed bolus's "full need" (2026-11-14, per explicit request): the Standard role's profile at 100%,
     * at this time of day. The Low profile is for hypo risk with no carbs; once the delayed checks say it is safe to
     * give the rest of a meal, the meal is dosed as on Standard. Live, 1 Oct - 13 Nov: all six profile=50% delayed
     * boluses sat on Profile70, so "IC / 2" gave Profile70's IC (5.7-6.8, about 1.43x Standard's) and about 30% less
     * carb insulin. Falls back to [fallbackIc] (the old rule) when the Standard name is unset or not in the profile store.
     */
    private fun delayedNormalIc(fallbackIc: Double): Double {
        // 2026-11-17, per explicit request: then Standard tier A, before the old rule. 17 Nov 14:30 on Live gave IC 6.3
        // (Profile70 at 50%, halved) instead of Profile100's 5.1. Which name gave the IC goes into the calculation note.
        for (key in listOf(StringKey.ApsAutoIsfStandardProfileName, StringKey.ApsAutoIsfStandardTierAProfileName)) {
            // String? on purpose: an unstubbed test mock returns null here
            val name: String? = preferences.get(key)
            val standardIc = name?.trim()?.takeIf { it.isNotBlank() }
                ?.let { activePlugin.activeProfileSource.profile?.getSpecificProfile(it) }
                // The profile's own IC at this time of day. Not getIc(): with no APS given it throws "APS not defined", which
                // crashed Virtual on 19 Nov 18:55 and 18:56 (QuickWizard button and Wizard dialog), 2026-11-19 fix.
                ?.let { ProfileSealed.Pure(value = it, activePlugin = null).getIcTimeFromMidnight(MidnightUtils.secondsFromMidnight(dateUtil.now())) }
                ?.takeIf { it > 0.0 }
            if (standardIc != null) {
                delayedIcSource = "Standard ${name?.trim()}"
                delayedIcProfile = name?.trim().orEmpty()
                return standardIc
            }
            aapsLogger.info(LTag.CORE, "Delayed bolus: ${key.key} '$name' not found in the profile store")
        }
        aapsLogger.info(LTag.CORE, "Delayed bolus: no Standard profile found, IC=$fallbackIc kept")
        delayedIcSource = "no Standard profile found, running profile's IC"
        delayedIcProfile = ""
        return fallbackIc
    }

    /** Where the last [delayedNormalIc] came from, for the calculation note. */
    private var delayedIcSource = ""

    /** The Standard profile name the last [delayedNormalIc] came from, "" for the running profile's IC (2026-11-28). */
    private var delayedIcProfile = ""

    // 2026-11-28, per explicit request: what the carb split and FPU parts were sized at (IC at 100% and its profile), for
    // their resize when the profile changed by the time they are due (see ProfileIcResize). Saved with each pending part.
    private var splitSizingIc = 0.0
    private var splitSizingProfile = ""
    private var fpuSizingIc = 0.0
    private var fpuSizingProfile = ""

    /** The running profile's name and its IC at 100% at the bolus's time of day, or null without a profile (2026-11-28). */
    private fun runningProfileIc100(): Pair<String, Double>? {
        val profile = profileFunction.getProfile() ?: return null
        val pct = if (profile is ProfileSealed.EPS) profile.value.originalPercentage else profile.percentage
        val ic = profile.getIcTimeFromMidnight(MidnightUtils.secondsFromMidnight(timeStamp)) * pct / 100.0
        return profileFunction.getOriginalProfileName() to ic
    }

    /**
     * [profileIcResizeFactor] for a part sized at [sizingIc] on [sizingProfile], with its note text. With [upOnly] a weaker
     * running profile leaves the part alone (2026-12-18, per explicit request, for the protein/fat parts): those units are
     * owed for food already eaten, so a basal change later in the meal should not take them away.
     */
    private fun partIcResize(sizingProfile: String, sizingIc: Double, upOnly: Boolean = false): Pair<Double, String> {
        val (running, runningIc) = runningProfileIc100() ?: return 1.0 to ""
        val factor = profileIcResizeFactor(sizingProfile, sizingIc, running, runningIc, upOnly)
        if (factor != 1.0) aapsLogger.info(LTag.CORE, "Follow-up resize x$factor: sized at IC $sizingIc on $sizingProfile, running $running IC $runningIc")
        return factor to profileIcResizeNote(factor, sizingProfile, running)
    }

    /**
     * The delayed bolus's "full need" on the Standard path (2026-11-17, per explicit request, as v4): the whole calculated
     * dose plus the carb insulin that was held back, i.e. the carbs at [normalIc] less the carb insulin of this calculation,
     * at the calculator's percent. Before, (carbs / normalIc + bolus IOB) x percent ADDED the bolus IOB (held as a positive
     * number) on top: 17 Nov 14:30 "needs 3.01U" = (16 / 6.3 + 1.00) x 85%. The bolus IOB, BG, trend and COB are already in
     * the dose given now. DelayedBolusWorker takes the dose given and any carb split share off this again.
     */
    private fun delayedProfileFullRequired(normalIc: Double): Double {
        val heldCarbInsulin = max(0.0, carbs / normalIc - insulinFromCarbs) * percentageCorrection / 100.0
        return calculatedTotalInsulin + heldCarbInsulin
    }

    // Live total active insulin (bolus + basal IOB), matching the same calculation doCalc() itself uses
    // for insulinFromBolusIOB/insulinFromBasalIOB, but re-fetched fresh at scheduling-check time rather
    // than the wizard's own calc-time snapshot — needed for the IOB-delta split-sizing check below.
    /**
     * 2026-10-19, per explicit request: the factor a delayed dose (FPU or carb split part) is multiplied by while walking,
     * see delayedDoseWalkingFactor. The cut part is dropped. No step data in the last 20 minutes gives 1 (not walking).
     * [StepCountSource] gives cumulative counts, so the bins are S10 - S5 and S15 - S10.
     * Insulin that walking soon held back goes through DelayedBolusWorker, so it is never cut here.
     */
    private fun walkingFactorNow(): Double =
        if (highFastRiseNow()) 1.0 else walkingStepsNow()?.let { delayedDoseWalkingFactor(it[0], it[1], it[2], it[3], it[4]) } ?: 1.0

    /** The factor for a carb split part: [splitPartWalkingFactor], which uses S60 only while BG is below 7.0 (2026-12-12). */
    private fun splitWalkingFactorNow(): Double =
        if (highFastRiseNow()) 1.0 else walkingStepsNow()?.let {
            splitPartWalkingFactor(it[0], it[1], it[2], it[3], it[4], glucoseStatusProvider.glucoseStatusData?.glucose)
        } ?: 1.0

    /** Super heavy activity now (see delayedDoseSuperHeavy); false with no step data in the last 20 minutes. */
    private fun superHeavyNow(): Boolean =
        !highFastRiseNow() && (walkingStepsNow()?.let { delayedDoseSuperHeavy(it[0], it[1], it[2], it[3], it[4]) } ?: false)

    /** See [followUpHighFastRise]: no steps cut on a carb-split or protein/fat part during a high fast rise (2026-11-27). */
    private fun highFastRiseNow(): Boolean = glucoseStatusProvider.glucoseStatusData.let {
        followUpHighFastRise(it?.glucose, it?.delta, it?.shortAvgDelta)
    }

    /** S5, the S10 and S15 bins, S30, S60; null with no step data in the last 20 minutes. */
    private fun walkingStepsNow(): List<Int>? {
        val steps = stepCountSource.latest(dateUtil.now(), T.mins(20).msecs()) ?: return null
        val s5 = steps[5] ?: 0
        val s10Bin = max(0, (steps[10] ?: 0) - s5)
        val s15Bin = max(0, (steps[15] ?: 0) - (steps[10] ?: 0))
        return listOf(s5, s10Bin, s15Bin, steps[30] ?: 0, steps[60] ?: 0)
    }

    private fun currentTotalIob(): Double {
        val bolusIob = iobCobCalculator.calculateIobFromBolus().round()
        val basalIob = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()
        return bolusIob.iob + basalIob.basaliob
    }

    // True if the pump itself reports being suspended (not delivering insulin) — checked fresh at
    // delivery time, same pattern as the other gates. Deliberately does NOT also check
    // loop.runningMode.isSuspended() — that also covers RM.Mode.SUPER_BOLUS, which this same wizard can
    // itself set as a normal, non-alarming part of a superbolus-enabled delivery (see useSuperBolus
    // above), so using it here would false-positive and cancel every split/delayed dose whenever a
    // legitimate superbolus is in progress.
    private fun pumpUnavailable(): Boolean = activePlugin.activePump.isSuspended()

    // Creates a CarePortal note marking that a pending split/protein/fat dose was cancelled — the
    // counterpart to the "S<amount>" note created when the schedule was first set (see commonProcessing()),
    // so both the start and any early end of a split/delayed-dose sequence are visible on the graph/
    // history. `amount` is whatever's being dropped (the carb-split's remaining residual, or the
    // protein/fat dose itself); `reason` is a short human-readable description, kept out of the compact
    // on-graph label but included in the audit-log note visible in NS/UE history.
    // NoteTimestampAllocator.next() (not a bare dateUtil.now()) — insertPumpTherapyEventIfNewByTimestamp's
    // dedup check keys purely on (type, timestamp), not note text, so this note could otherwise silently
    // lose a same-millisecond collision to any other note created elsewhere in the same processing cycle,
    // with no error anywhere to indicate it happened.
    // 2026-09-27, per explicit request: a cancelled residual/dose used to leave only the coded graph note below --
    // no Treatments-tab row, no tappable calc description, unlike a calculated-zero part (insertZeroDoseTreatment).
    // The optional label/iobBaseline pair, when supplied, also inserts a real 0U bolus (Treatments row) plus a full
    // calc-description record built the same way as every other follow-up dose (followUpCalculation), so a
    // cancellation is visible and inspectable exactly like a delivered or calculated-zero dose. Left out (null) at the
    // one call site that already gets its own calc description from insertZeroDoseTreatment moments earlier
    // (the isLast IOB-rose branch), so that event is not recorded twice.
    // One CarePortal note when an FPU part's due-time check fails and it is being re-checked every 10 min instead of cancelled
    // ("D1.30", 5 chars like the cancel note). Not repeated on each re-check, and no zero-dose bolus marker.
    // 2026-10-22, per explicit request: a cancel or wait note says what it belongs to - which bolus (its calculation time),
    // and whether it is all the rest of a carb split or one protein/fat dose. A carb split cancel always drops all the rest.
    private fun ofBolus(): String = "the ${dateUtil.timeString(timeStamp)} bolus"

    private fun splitCancelWhat(amount: Double): String =
        "Carb split of ${ofBolus()}: all ${decimalFormatter.to2Decimal(amount)} U still to come"

    private fun recordSplitCheck(amount: Double, reason: String, retryMinutes: Int) {
        runCatching { deferDoseNote(splitCancelWhat(amount), amount, reason, retryMinutes) }
            .onFailure { aapsLogger.error(LTag.CORE, "ReducedSplitBolus: could not record check", it) }
    }

    private fun fpuWhat(label: String, dose: Double): String =
        "Protein/fat $label of ${ofBolus()}: ${decimalFormatter.to2Decimal(dose)} U"

    // One note for the parts moved to this entry (2026-12-15, see FpuLeftover), in place of a "cancelled" note per part
    private fun movedFpuNote(leftover: FpuLeftover) {
        val parts = if (leftover.labels.size == 1) leftover.labels.first() else "${leftover.labels.first()} to ${leftover.labels.last()}"
        val what = "Protein/fat $parts of the ${dateUtil.timeString(leftover.bolusTime)} bolus: ${decimalFormatter.to2Decimal(leftover.units)} U"
        runCatching {
            persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
                therapyEvent = TE(
                    timestamp = NoteTimestampAllocator.next(dateUtil.now()),
                    type = TE.Type.NOTE,
                    glucoseUnit = profileFunction.getUnits()
                ).also {
                    it.note = "M${decimalFormatter.to2Decimal(leftover.units)} $what, added to the parts of ${ofBolus()}"
                    it.duration = T.mins(1).msecs()
                },
                action = Action.CAREPORTAL,
                source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
                note = "$what. Not given yet, so added to the protein/fat parts of ${ofBolus()}",
                listValues = listOf()
            ).blockingGet()
        }.onFailure { aapsLogger.error(LTag.CORE, "DelayedDose: could not record the moved protein/fat parts", it) }
    }

    private fun deferDoseNote(what: String, amount: Double, reason: String, retryMinutes: Int = 10) {
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE(
                timestamp = NoteTimestampAllocator.next(dateUtil.now()),
                type = TE.Type.NOTE,
                glucoseUnit = profileFunction.getUnits()
            ).also {
                // The graph shows only the first 5 characters ("D0.62"); Treatments shows what it belongs to
                it.note = "D${decimalFormatter.to2Decimal(amount)} $what, waiting: $reason"
                it.duration = T.mins(1).msecs()
            },
            action = Action.CAREPORTAL,
            source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
            note = "$what. Waiting, checked again every $retryMinutes min: $reason",
            listValues = listOf()
        ).blockingGet()
    }

    // 2026-10-10, per explicit request: a zero-dose row carries a pump id (its own timestamp, with the active pump's type and serial).
    // The Nightscout sync only picks boluses that have a pump id (BolusDao.getNextModifiedOrNewAfterExclude), so without one the
    // row stayed on this phone and the Client never showed it.
    private fun zeroBolusIds(timestamp: Long): IDs {
        val pump = activePlugin.activePump
        return IDs(pumpId = timestamp, pumpType = pump.model(), pumpSerial = pump.serialNumber())
    }

    private fun cancelDoseNote(what: String, amount: Double, reason: String, label: String? = null, iobBaseline: Double? = null, useIobRise: Boolean = true) {
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE(
                timestamp = NoteTimestampAllocator.next(dateUtil.now()),
                type = TE.Type.NOTE,
                glucoseUnit = profileFunction.getUnits()
            ).also {
                // The graph shows only the first 5 characters ("C1.30"); Treatments shows what was cancelled (2026-10-22)
                it.note = "C${decimalFormatter.to2Decimal(amount)} $what, cancelled: $reason"
                it.duration = T.mins(1).msecs()
            },
            action = Action.CAREPORTAL,
            source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
            note = "$what. Cancelled: $reason",
            listValues = listOf()
        ).blockingGet()
        if (label != null && iobBaseline != null) {
            val liveIob = if (useIobRise) currentTotalIob() else 0.0
            val calculation = followUpCalculation(dateUtil.now(), label, amount, iobBaseline, liveIob, 0.0, "Cancelled: $what ($reason)", useIobRise)
            val cancelledBolus = BS(timestamp = calculation.timestamp, amount = 0.0, type = BS.Type.NORMAL, notes = "$what: cancelled ($reason)", ids = zeroBolusIds(calculation.timestamp))
            persistenceLayer.insertOrUpdateBolus(
                cancelledBolus, Action.BOLUS,
                if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
                cancelledBolus.notes
            ).blockingGet()
            persistenceLayer.insertOrUpdateBolusCalculatorResult(calculation).blockingGet()
        }
    }

    // Live "still pending" trackers for the two BolusWizard-scheduled series -- see
    // LongKey.ApsAutoIsfPendingSplitRemainingMilliU/PendingWarsawRemainingMilliU's own doc comment.
    // Split: called with the TRUE current remainder on every entry to scheduleReducedPartsSplitBolus
    // (0.0 on any terminal branch, since cancellation there always drops the WHOLE remaining chain).
    private fun setSplitPendingRemaining(amountU: Double) {
        preferences.put(LongKey.ApsAutoIsfPendingSplitRemainingMilliU, Math.round(amountU.coerceAtLeast(0.0) * 1000))
    }

    private fun addSplitHandled(amountU: Double) {
        val current = preferences.get(LongKey.ApsAutoIsfSplitHandledMilliU)
        preferences.put(LongKey.ApsAutoIsfSplitHandledMilliU, current + Math.round(amountU.coerceAtLeast(0.0) * 1000))
    }

    // Warsaw: each fpu-N sub-dose is independent (not a shared decrementing total like split above), so
    // this DECREMENTS by one sub-dose's own fixed amount as scheduleSingleDelayedDose resolves it --
    // called at every one of its terminal branches, cancelled or delivered alike.
    private fun decrementWarsawPendingRemaining(amountU: Double) {
        val current = preferences.get(LongKey.ApsAutoIsfPendingWarsawRemainingMilliU) / 1000.0
        preferences.put(LongKey.ApsAutoIsfPendingWarsawRemainingMilliU, Math.round((current - amountU).coerceAtLeast(0.0) * 1000))
    }

    // A carb-split part that calculated to 0U because IOB rose; written (by writeLastSkippedZero) only if it turns out to be
    // the last thing the split did.
    private class SkippedZero(val iobIncrease: Double, val calculation: BCR)

    private fun writeLastSkippedZero(skipped: SkippedZero?) {
        skipped?.let { insertZeroDoseTreatment("Carb split", it.iobIncrease, it.calculation) }
    }

    // Explicit 0U bolus treatment for a split/delayed dose that calculated out to <=0 (IOB rose enough
    // to fully absorb it) — same "record a visible 0U entry" pattern confirmAndExecute()'s own overall
    // zero-total branch already uses above, so a calculated-zero part is visually consistent with a
    // calculated-zero whole wizard result: both show as a real 0U treatment, not just a cancel note.
    // Deliberately a plain DB insert (persistenceLayer.insertOrUpdateBolus), not commandQueue.bolus() —
    // there's nothing to actually command the pump to deliver for 0U. Called ALONGSIDE cancelDoseNote()
    // at the call site, not instead of it — the cancel note (with its own reason) still marks that the
    // REMAINING residual/dose was dropped; this only additionally marks that THIS part's own calculated
    // amount was zero.
    private fun insertZeroDoseTreatment(label: String, iobIncrease: Double, calculation: BCR) {
        val zeroNote = "$label: 0U (IOB rose ${decimalFormatter.to2Decimal(iobIncrease)}U)"
        val zeroBolus = BS(timestamp = calculation.timestamp, amount = 0.0, type = BS.Type.NORMAL, notes = zeroNote, ids = zeroBolusIds(calculation.timestamp))
        val source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog
        persistenceLayer.insertOrUpdateBolus(zeroBolus, Action.BOLUS, source, zeroNote).blockingGet()
        persistenceLayer.insertOrUpdateBolusCalculatorResult(calculation).blockingGet()
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE(
                timestamp = NoteTimestampAllocator.next(dateUtil.now()),
                type = TE.Type.NOTE,
                glucoseUnit = profileFunction.getUnits()
            ).also {
                it.note = "S0.00"
                it.duration = T.mins(1).msecs()
            },
            action = Action.CAREPORTAL,
            source = source,
            note = calculation.note,
            listValues = listOf()
        ).blockingGet()
    }

    // Record the inputs used by this follow-up. FPU doses do not use an IOB-rise correction.
    private fun followUpCalculation(
        timestamp: Long, label: String, baseDose: Double, iobBaseline: Double,
        liveIob: Double, dose: Double, detail: String, useIobRise: Boolean = true
    ): BCR {
        val gs = glucoseStatusProvider.glucoseStatusData
        val iobIncrease = if (useIobRise) max(0.0, liveIob - iobBaseline) else 0.0
        val iobNote = if (useIobRise)
            "total IOB baseline ${decimalFormatter.to2Decimal(iobBaseline)}U, " +
                "now ${decimalFormatter.to2Decimal(liveIob)}U, rise ${decimalFormatter.to2Decimal(iobIncrease)}U; " +
                "IOB row represents the rise in total IOB. "
        else "FPU: no IOB-rise correction. "
        return BCR(
            timestamp = timestamp,
            targetBGLow = 0.0, targetBGHigh = 0.0,
            isf = 0.0, ic = ic,
            bolusIOB = iobIncrease, wasBolusIOBUsed = useIobRise,
            basalIOB = 0.0, wasBasalIOBUsed = false,
            glucoseValue = gs?.glucose ?: 0.0, wasGlucoseUsed = false,
            glucoseDifference = 0.0, glucoseInsulin = 0.0,
            glucoseTrend = 0.0, wasTrendUsed = false, trendInsulin = 0.0,
            cob = 0.0, wasCOBUsed = false, cobInsulin = 0.0,
            carbs = 0.0, wereCarbsUsed = false, carbsInsulin = 0.0,
            otherCorrection = baseDose,
            wasSuperbolusUsed = false, superbolusInsulin = 0.0,
            wasTempTargetUsed = false, totalInsulin = dose,
            percentageCorrection = 100, profileName = profileFunction.getProfileName(),
            note = "$label (${if (quickWizard) "QuickWizard" else "WizardDialog"}): " +
                "base ${decimalFormatter.to2Decimal(baseDose)}U, " +
                iobNote +
                "calculated ${decimalFormatter.to2Decimal(dose)}U after residual cap/pump-step rounding. " +
                "BG is a safety gate, not a correction. " +
                "Gate ${gateGlucoseText(gs?.glucose, gs?.delta, gs?.shortAvgDelta, profileFunction.getUnits())}. " + detail
        )
    }

    // Reduced/gated carb-split delivery. Every part is gated before delivery on: not cancelled (either by
    // an explicit stop press, OR by a newer bolus/carbs entry superseding this schedule — see
    // ScheduledDoseSupersession), profile% still >=100, pump not suspended, AND a live BG safety check
    // (>=7.0mmol, not falling on either delta). SMBs are never blocked (the old equal-parts/
    // SplitBolusBlockSmbUntil mode is gone entirely).
    //
    // Dose sizing is IOB-delta driven: iobBaselineForNextGap is "IOB right before the previous dose was
    // given, plus that dose's own amount" (i.e. IOB right AFTER the previous dose joined the pool). At
    // delivery time, iobIncrease = max(0, liveIob - iobBaselineForNextGap) — only a genuine rise counts;
    // if IOB net fell during the gap (decay outpacing anything new), the dose stays at previousPartDose,
    // never gets boosted. The rise also permanently reduces remainingResidual. Credited insulin
    // is not owed again after IOB decays. thisDose is capped by that reduced remainder. A skipped
    // interval carries the reduced budget and advances the baseline so a rise is credited once.
    //
    // Changed 2026-10-01, per explicit request, after real data showed a fixed "3 consecutive unsafe
    // checks" cancel (~14-21min into an unsafe run at the default 7min interval) was too short to
    // distinguish a genuine hypo-trending drop (correctly cancelled, e.g. the 14 Sep episode where BG
    // kept falling to 3.5mmol) from a fat/protein-slowed rise that just took longer to clear the safety
    // band (e.g. the 15 Sep episode: BG stayed under 6.0mmol for ~107min, then overshot to 8.3mmol,
    // suggesting the cancelled residual really was still needed). A SMALL bump (e.g. 3->6 consecutive
    // checks, only ~35-42min) doesn't bridge that gap either. So there is no more consecutive-unsafe-
    // check counter at all: an unsafe BG reading now ALWAYS just retries next interval (delivery itself
    // stays exactly as gated as before -- nothing unsafe is ever delivered), and retryDeadline alone
    // (bounding every soft-retry path -- missing data, IOB-rose skip, AND now BG-unsafe -- from the
    // FIRST call, computed once and threaded unchanged through every recursive call) decides when to
    // finally give up. Raised from 60min to 150min (2.5h) to actually cover a slow fat/protein-driven
    // rise like 15 Sep's, instead of writing off the residual ~20min into it.
    // Explicit cancel and a newer entry still end the schedule immediately. Temporary profile, pump,
    // superbolus and low-HP1 restrictions hold delivery and retry within the same deadline.
    private fun cappedFollowUpDose(candidate: Double, step: Double, halfReduction: Boolean = true): Double? {
        val at = preferences.get(LongKey.ApsAutoIsfFollowUpInsulinReqAt)
        val requirement = preferences.get(LongKey.ApsAutoIsfFollowUpInsulinReqMilliU)
        if (at != preferences.get(LongKey.ApsAutoIsfFollowUpInsulinReqAt)) return null
        return followUpInsulinCap(candidate, requirement, at, dateUtil.now(), step, halfReduction)
    }

    /** See [insReqCapWaived]: BG 6.5 mmol or more and a fresh HP1 of 6.0 or more give a follow-up part without the insulinReq cap. */
    private fun followUpCapWaived(): Boolean {
        val at = preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)
        val hp = preferences.get(LongKey.ApsAutoIsfLastCycleHp1MilliMmol)
        if (at != preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)) return false
        return insReqCapWaived(glucoseStatusProvider.glucoseStatusData?.glucose, hp, at, dateUtil.now())
    }

    /** Total IOB now and 15 minutes ago, from the same calculation; null without a profile. */
    private fun iobNowAnd15MinAgo(): Pair<Double, Double>? {
        val profile = profileFunction.getProfile() ?: return null
        val now = dateUtil.now()
        return iobCobCalculator.calculateFromTreatmentsAndTemps(now, profile).iob to
            iobCobCalculator.calculateFromTreatmentsAndTemps(now - T.mins(15).msecs(), profile).iob
    }

    private fun scheduleReducedPartsSplitBolus(
        remainingResidual: Double, previousPartDose: Double, iobBaselineForNextGap: Double, intervalMins: Int, schedulingPct: Int, myScheduleToken: Long,
        deliverAt: Long = dateUtil.now() + T.mins(intervalMins.toLong()).msecs(),
        retryDeadline: Long = dateUtil.now() + T.mins(SPLIT_RETRY_WINDOW_MIN.toLong()).msecs(),
        // Most recent skipped part (IOB rose enough that it calculated to 0U) that has NOT been written yet. Carb-split zeros
        // are deferred (2026-09-20, explicit request): only the LAST one is written, and only if the split then ends without
        // delivering anything more. Dropped when a later part is delivered.
        lastSkippedZero: SkippedZero? = null
    ) {
        // Rounding fix (2026-09-20): 5.2 - 5.0 is 0.20000000000000018 in floating point, so after the 0.2 part was delivered
        // a ~1.7e-16 U "remainder" still passed `> 0`, kept scheduling checks every interval, and each one wrote a 0.00U
        // treatment + calc + note until the 60-min deadline. Anything under half a pump step is finished, not pending.
        val pumpStepForResidual = activePlugin.activePump.pumpDescription.bolusStep
        if (remainingResidual < pumpStepForResidual / 2.0) {
            if (remainingResidual > 0.0) aapsLogger.info(LTag.CORE, "ReducedSplitBolus: remainder ${remainingResidual}U is under half a pump step -- treating the split as finished")
            setSplitPendingRemaining(0.0)
            return
        }
        setSplitPendingRemaining(remainingResidual)
        PendingFollowUps.save(preferences, "$myScheduleToken|split", pendingEntry("split", myScheduleToken).apply {
            put("remaining", remainingResidual); put("previousPartDose", previousPartDose); put("iobBaseline", iobBaselineForNextGap)
            put("intervalMins", intervalMins); put("schedulingPct", schedulingPct); put("deliverAt", deliverAt); put("retryDeadline", retryDeadline)
        })
        val pollMs = T.mins(2).msecs()
        val delayMs = min(pollMs, max(1000L, deliverAt - dateUtil.now()))
        aapsLogger.debug(LTag.CORE, "ReducedSplitBolus: scheduling next part in ${delayMs / 1000}s, remaining residual ${remainingResidual}U, deliverAt=${dateUtil.timeString(deliverAt)}")
        Handler(Looper.getMainLooper()).postDelayed({
            // Saved again by whatever this check schedules next; a finished or cancelled split stays removed.
            PendingFollowUps.remove(preferences, "$myScheduleToken|split")
            if (BolusProgressData.followUpBolusCancelled) {
                aapsLogger.info(LTag.CORE, "ReducedSplitBolus: bolus was stopped — cancelling remaining ${remainingResidual}U")
                writeLastSkippedZero(lastSkippedZero)
                cancelDoseNote(splitCancelWhat(remainingResidual), remainingResidual, "bolus stopped", "Carb split", iobBaselineForNextGap)
                setSplitPendingRemaining(0.0)
                return@postDelayed
            }
            if (!ScheduledDoseSupersession.isCurrent(myScheduleToken)) {
                aapsLogger.info(LTag.CORE, "ReducedSplitBolus: superseded by a newer bolus/carbs entry — cancelling remaining ${remainingResidual}U")
                writeLastSkippedZero(lastSkippedZero)
                // Replaced by a newer entry: the note only, with no 0 U bolus row and no calculator record.
                cancelDoseNote(splitCancelWhat(remainingResidual), remainingResidual, "superseded by newer entry")
                setSplitPendingRemaining(0.0)
                return@postDelayed
            }
            if (dateUtil.now() < deliverAt) {
                scheduleReducedPartsSplitBolus(
                    remainingResidual, previousPartDose, iobBaselineForNextGap, intervalMins, schedulingPct, myScheduleToken,
                    deliverAt, retryDeadline, lastSkippedZero
                )
                return@postDelayed
            }
            if (dateUtil.now() > retryDeadline) {
                aapsLogger.info(LTag.CORE, "ReducedSplitBolus: retry window (${SPLIT_RETRY_WINDOW_MIN}min) exhausted — cancelling remaining ${remainingResidual}U")
                writeLastSkippedZero(lastSkippedZero)
                cancelDoseNote(splitCancelWhat(remainingResidual), remainingResidual, "retry timeout exceeded", "Carb split", iobBaselineForNextGap)
                setSplitPendingRemaining(0.0)
                return@postDelayed
            }
            val gate = AutomaticBolusGate.shared
            val cycle = gate.snapshot()
            fun holdThisCheck(reason: String) {
                aapsLogger.info(LTag.CORE, "ReducedSplitBolus: $reason — waiting ${intervalMins}min, remaining ${remainingResidual}U")
                scheduleReducedPartsSplitBolus(
                    remainingResidual, previousPartDose, iobBaselineForNextGap, intervalMins, schedulingPct, myScheduleToken,
                    dateUtil.now() + T.mins(intervalMins.toLong()).msecs(), retryDeadline, lastSkippedZero
                )
                recordSplitCheck(remainingResidual, reason, intervalMins)
            }
            val pct = activeProfileSwitchPct()
            if (pct < 100) {
                holdThisCheck("profile switch to $pct%")
                return@postDelayed
            }
            if (pumpUnavailable()) {
                holdThisCheck("pump unavailable")
                return@postDelayed
            }
            if (loop.runningMode == RM.Mode.SUPER_BOLUS) {
                holdThisCheck("superbolus active")
                return@postDelayed
            }
            val hpNow = dateUtil.now()
            val hpCheck = run {
                val hpAt = preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)
                val hpValue = preferences.get(LongKey.ApsAutoIsfLastCycleHp1MilliMmol)
                val cached = if (hpAt == preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)) {
                    splitHpCheck(hpValue, hpAt, hpNow)
                } else SplitHpCheck.Wait
                if (cached != SplitHpCheck.Wait) cached
                else localSplitHpCheck(glucoseStatusProvider, iobCobCalculator, profileFunction.getProfile(), hpNow)
            }
            when (hpCheck) {
                SplitHpCheck.Hold -> {
                    val status = glucoseStatusProvider.glucoseStatusData
                    if (!splitHpRisingFloor(status?.glucose, status?.delta, status?.shortAvgDelta)) {
                        holdThisCheck("HP1 below 4.0 mmol/L")
                        return@postDelayed
                    }
                    aapsLogger.info(LTag.CORE, "Carb split: HP1 below 4.0, but BG is at least 7.0 and rising")
                }
                SplitHpCheck.Wait -> {
                    aapsLogger.info(LTag.CORE, "ReducedSplitBolus: HP1 missing or stale — retrying in 2min, remaining ${remainingResidual}U")
                    scheduleReducedPartsSplitBolus(
                        remainingResidual, previousPartDose, iobBaselineForNextGap, intervalMins, schedulingPct, myScheduleToken,
                        dateUtil.now() + T.mins(2).msecs(), retryDeadline, lastSkippedZero
                    )
                    return@postDelayed
                }
                SplitHpCheck.Allow -> Unit
            }
            // Live BG safety gate — checked fresh at delivery time via glucoseStatusProvider, not the
            // wizard's own glucoseStatus field (that was only ever captured once, at calc time). Split
            // into two cases: missing/stale data (gs == null, e.g. a sensor gap >7min — see
            // GlucoseStatusCalculatorAutoIsf's allowOldData cutoff) and an actual unsafe reading (BG low
            // or falling) are both just soft retries now (see the 2026-10-01 change in this function's
            // own doc comment) — bounded only by the shared retryDeadline above, not by any separate
            // consecutive-check count.
            val gs = glucoseStatusProvider.glucoseStatusData
            if (gs == null) {
                aapsLogger.info(LTag.CORE, "ReducedSplitBolus: no fresh glucose data — retrying in 2min, remaining ${remainingResidual}U")
                scheduleReducedPartsSplitBolus(
                    remainingResidual, previousPartDose, iobBaselineForNextGap, intervalMins, schedulingPct, myScheduleToken,
                    dateUtil.now() + T.mins(2).msecs(), retryDeadline, lastSkippedZero
                )
                return@postDelayed
            }
            // BG<6.0mmol is unsafe outright, regardless of trend. Between 6.0-8.0mmol a declining trend
            // is also unsafe (caution zone). At/above 8.0mmol a declining trend alone is NOT unsafe --
            // added 2026-08-15 after noticing the previous flat OR meant a tiny, noise-level negative
            // delta (e.g. -0.06mmol) at a comfortably high BG (8.5mmol+) could trip this on its own.
            // Floor lowered 7.0 -> 6.0mmol same day, per explicit request.
            // 2026-12-13, per explicit request: floor lowered 6.0 -> 5.5 mmol. Between 5.5 and 8.0 mmol a fall is still unsafe.
            val bgUnsafe = gs.glucose < 99.1 /* 5.5 mmol */ ||
                (gs.glucose < 144.1 /* 8.0 mmol */ && (gs.delta <= -0.90 /* -0.05 mmol */ || gs.shortAvgDelta <= -0.90 /* -0.05 mmol */))
            if (bgUnsafe) {
                holdThisCheck("BG unsafe (${gateGlucoseText(gs.glucose, gs.delta, gs.shortAvgDelta, profileFunction.getUnits())})")
                return@postDelayed
            }
            val liveIob = currentTotalIob()
            val iobIncrease = max(0.0, liveIob - iobBaselineForNextGap)
            // 2026-10-18, per explicit request: no IOB credit (see splitBolusBudget). The insulinReq cap already counts all
            // insulin on board, less the same-cycle SMB. The IOB values stay in the notes only.
            // 2026-11-28, per explicit request: remainingResidual stays in the units it was sized at; on another profile it is
            // resized for this part (see ProfileIcResize), and what is left goes back in the sized units below
            val (icFactor, icNote) = partIcResize(splitSizingProfile, splitSizingIc)
            val budget = splitBolusBudget(remainingResidual * icFactor, previousPartDose, pumpStepForResidual)
            val reducedResidual = budget.remaining
            val walkFactor = splitWalkingFactorNow()
            val partDose = if (walkFactor < 1.0) Round.roundTo(budget.dose * walkFactor, pumpStepForResidual) else budget.dose
            // 2026-11-28, per explicit request: held, not dropped - it stays in what is left for the next part (was dropped since 2026-10-18)
            val walkingCut = Round.roundTo(max(0.0, budget.dose - partDose), 0.001)
            val walkingNote = if (walkFactor < 1.0) " ${delayedDoseWalkingLevel(walkFactor)} (steps): part x$walkFactor, ${decimalFormatter.to2Decimal(walkingCut)}U held for the next part." else ""
            val capWaived = followUpCapWaived()
            val cappedDose = if (capWaived) partDose else cappedFollowUpDose(partDose, pumpStepForResidual)
            val thisDose = cappedDose ?: 0.0
            setSplitPendingRemaining(reducedResidual)
            if (reducedResidual < pumpStepForResidual / 2.0) {
                writeLastSkippedZero(lastSkippedZero)
                setSplitPendingRemaining(0.0)
                return@postDelayed
            }
            if (thisDose <= 0) {
                val reason = if (cappedDose == null) "insulinReq missing or stale" else "insulinReq cap is below one pump step"
                val retryMins = if (budget.dose > 0.0) 2 else intervalMins
                aapsLogger.info(LTag.CORE, "ReducedSplitBolus: $reason — retrying in ${retryMins}min, remaining ${reducedResidual}U")
                // Keep the final zero-dose calculation deferred. The CarePortal note marks this check on the graph.
                val skippedCalc = followUpCalculation(
                    dateUtil.now(), "Carb split", previousPartDose, iobBaselineForNextGap, liveIob, 0.0,
                    "No insulin delivered: $reason. Remaining ${decimalFormatter.to2Decimal(reducedResidual)}U; retry in ${retryMins}min."
                )
                scheduleReducedPartsSplitBolus(
                    reducedResidual / icFactor, previousPartDose, max(iobBaselineForNextGap, liveIob), intervalMins, schedulingPct, myScheduleToken,
                    dateUtil.now() + T.mins(retryMins.toLong()).msecs(), retryDeadline,
                    lastSkippedZero = SkippedZero(iobIncrease, skippedCalc)
                )
                recordSplitCheck(reducedResidual, reason, retryMins)
                return@postDelayed
            }
            if (!gate.claim(cycle, persistenceLayer.getNewestBolus(), dateUtil.now(), commandQueue.bolusInQueue())) {
                holdThisCheck(AutomaticBolusGate.WAIT)
                return@postDelayed
            }
            DetailedBolusInfo().apply {
                eventType = TE.Type.CORRECTION_BOLUS
                insulin = thisDose
                notes = "Reduced split bolus part"
                val calculation = followUpCalculation(
                    timestamp, "Carb split", previousPartDose, iobBaselineForNextGap, liveIob, thisDose,
                    "Remaining ${decimalFormatter.to2Decimal(reducedResidual)}U; dose ${if (capWaived) "without insulinReq cap (BG >= 6.5, HP1 >= 6.0)" else "after insulinReq cap"} ${decimalFormatter.to2Decimal(thisDose)}U.$walkingNote$icNote"
                )
                uel.log(
                    action = Action.BOLUS,
                    source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
                    note = notes,
                    listValues = listOf(ValueWithUnit.Insulin(thisDose))
                )
                commandQueue.bolus(this, object : Callback() {
                    override fun run() {
                        gate.finished(cycle, result.bolusDelivered > 0.0 || result.success && result.enacted)
                        calculation.note += " Pump result: success=${result.success}, delivered=${decimalFormatter.to2Decimal(result.bolusDelivered)}U. ${result.comment}"
                        persistenceLayer.insertOrUpdateBolusCalculatorResult(calculation).blockingGet()
                        if (!result.success)
                            uiInteraction.runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.treatmentdeliveryerror), app.aaps.core.ui.R.raw.boluserror)
                        else {
                            // Rounded to 0.001 so floating-point dust (5.2 - 5.0 - 0.2 = 1.7e-16) is not mistaken for a remainder;
                            // the guard at the top of this function then finishes anything under half a pump step.
                            // 2026-11-28, per explicit request: the walking cut stays in what is left (it was dropped). The next part keeps
                            // the size it had before the cut.
                            val newResidual = Round.roundTo(reducedResidual - thisDose, 0.001)
                            // What the split dealt with, for the delayed bolus (2026-10-23, per explicit request): what was given
                            addSplitHandled(result.bolusDelivered)
                            if (newResidual > 0.0)
                                scheduleReducedPartsSplitBolus(newResidual / icFactor, thisDose + walkingCut, liveIob + thisDose, intervalMins, schedulingPct, myScheduleToken, retryDeadline = retryDeadline)
                            else
                                setSplitPendingRemaining(0.0)
                        }
                    }
                })
            }
        }, delayMs)
    }

    // One single fixed-time delayed dose. Called once per carb-split residual part, and once per
    // sub-dose of the combined protein+fat Warsaw-FPU series (see scheduleSplitProteinFatDoses()/
    // warsawFpuPlan() — a meal with real fat/protein calls this several times, spread across the
    // FPU-scaled duration, each an entirely independent call with its own delayMins/label). Gated at
    // delivery time on the SAME combined criteria as carb splits: not cancelled (stop press or
    // superseded by a newer entry), profile% still >=100, pump not suspended, superbolus not active, and
    // the live BG safety check — any failure skips THIS ONE call's dose only (no retry; a sibling
    // sub-dose later in the same series still gets its own independent check).
    //
    // FPU dose sizing uses the walking adjustment and the current insulinReq cap. An IOB rise since
    // an earlier dose is not deducted or recorded as a correction. A failed due-time check
    // (BG safety, profile, pump, superbolus) is re-checked every 10 min instead of being
    // dropped, until 10 min before the next part is due (see the nextDueAt parameter below).
    private fun scheduleSingleDelayedDose(
        dose: Double, delayMins: Int, label: String, schedulingPct: Int, iobBaseline: Double, myScheduleToken: Long,
        deliverAt: Long = dateUtil.now() + T.mins(delayMins.toLong()).msecs(),
        // Only the LAST sub-dose of the FPU series writes a 0U bolus marker when it calculates to <=0
        // (2026-09-19, explicit request); earlier ones just log and write their cancel note.
        isLast: Boolean = true,
        // 2026-10-05, per explicit request: a due-time check that fails (BG safety, profile switch, pump
        // suspended, superbolus) no longer cancels the part for good. It is re-checked every 10 min and delivered the
        // first time everything passes, and is only dropped (cancelled with an "expired" note) once the next re-check
        // would fall inside the 10 min before the NEXT FPU part is due. nextDueAt = when that next part is due (null for
        // the last part, which gets a 30 min window from its own first due time). "Bolus stopped" / "superseded" still
        // cancel at once. firstDueAt/deferNoted just carry state along the re-checks.
        nextDueAt: Long? = null,
        firstDueAt: Long = deliverAt,
        deferNoted: Boolean = false,
        retryLater: Boolean = true
    ) {
        val pendingKey = "$myScheduleToken|fpu|$label"
        PendingFollowUps.save(preferences, pendingKey, pendingEntry("fpu", myScheduleToken).apply {
            put("dose", dose); put("delayMins", delayMins); put("label", label); put("schedulingPct", schedulingPct)
            put("iobBaseline", iobBaseline); put("deliverAt", deliverAt); put("isLast", isLast); nextDueAt?.let { put("nextDueAt", it) }
            put("firstDueAt", firstDueAt); put("deferNoted", deferNoted); put("retryLater", retryLater)
        })
        val pollMs = T.mins(2).msecs()
        val delayMs = min(pollMs, max(1000L, deliverAt - dateUtil.now()))
        aapsLogger.debug(LTag.CORE, "DelayedDose($label): scheduling ${dose}U in ${delayMs / 1000}s, deliverAt=${dateUtil.timeString(deliverAt)}")
        Handler(Looper.getMainLooper()).postDelayed({
            // Saved again by whatever this check schedules next; a delivered or cancelled part stays removed.
            PendingFollowUps.remove(preferences, pendingKey)
            if (BolusProgressData.followUpBolusCancelled) {
                aapsLogger.info(LTag.CORE, "DelayedDose($label): bolus was stopped — cancelling ${dose}U")
                cancelDoseNote(fpuWhat(label, dose), dose, "bolus stopped", label, iobBaseline, useIobRise = false)
                decrementWarsawPendingRemaining(dose)
                return@postDelayed
            }
            if (!ScheduledDoseSupersession.isCurrent(myScheduleToken) && FpuMovedTokens.contains(myScheduleToken)) {
                // Its units went to the newer entry's parts (see FpuLeftover), which wrote the note
                aapsLogger.info(LTag.CORE, "DelayedDose($label): ${dose}U moved to the newer entry's protein/fat parts")
                return@postDelayed
            }
            if (!ScheduledDoseSupersession.isCurrent(myScheduleToken)) {
                aapsLogger.info(LTag.CORE, "DelayedDose($label): superseded by a newer bolus/carbs entry — cancelling ${dose}U")
                // Replaced by a newer entry: the note only, with no 0 U bolus row and no calculator record.
                cancelDoseNote(fpuWhat(label, dose), dose, "superseded by newer entry")
                decrementWarsawPendingRemaining(dose)
                return@postDelayed
            }
            // Honor a meal cancellation already recorded by an older build.
            if (SuperHeavyFpuCancel.isCancelled(myScheduleToken)) {
                aapsLogger.info(LTag.CORE, "DelayedDose($label): super heavy activity cancelled this meal's FPU parts — cancelling ${dose}U")
                cancelDoseNote(fpuWhat(label, dose), dose, "super heavy activity (steps) earlier", label, iobBaseline, useIobRise = false)
                decrementWarsawPendingRemaining(dose)
                return@postDelayed
            }
            // Not due yet: keep polling. Only "bolus stopped"/"superseded" (above) cancel early; the profile/
            // pump/superbolus checks below run only when this dose is actually due, so a transient condition
            // (e.g. a short 50% profile switch) can't cancel doses that aren't due for hours -- previously
            // fpu1..fpu4 (due 1h apart) were all cancelled together by one switch minutes after scheduling.
            // 2026-12-24, per explicit request: an earlier part of this meal may be waiting on the sensor. While it is, the
            // whole series moves out together, so this part keeps its own units and its 30 minute spacing.
            val slide = FpuSeriesSlide.get(myScheduleToken)
            val slidDeliverAt = max(deliverAt, firstDueAt + slide)
            if (dateUtil.now() < slidDeliverAt) {
                scheduleSingleDelayedDose(dose, delayMins, label, schedulingPct, iobBaseline, myScheduleToken, slidDeliverAt, isLast, nextDueAt, firstDueAt, deferNoted, retryLater)
                return@postDelayed
            }
            // A check failed at/after the due time: re-check in 10 min unless that would be inside the last 10 min before the
            // next FPU part is due (30 min after its own due time for the last part), in which case drop it as expired.
            // The dose stays counted in the Warsaw pending total while it waits. onExpired runs only on that final drop.
            val doseDeadline = warsawDoseDeadlineMs(firstDueAt + slide, nextDueAt?.plus(slide))
            if (dateUtil.now() > doseDeadline) {
                cancelDoseNote(fpuWhat(label, dose), dose, "retry window expired", label, iobBaseline, useIobRise = false)
                decrementWarsawPendingRemaining(dose)
                return@postDelayed
            }
            // Cancel the part due now. Later parts keep their own timers and check activity when due.
            if (superHeavyNow()) {
                aapsLogger.info(LTag.CORE, "DelayedDose($label): super heavy activity (steps) — cancelling only this ${dose}U part")
                cancelDoseNote(fpuWhat(label, dose), dose, "super heavy activity (steps)", label, iobBaseline, useIobRise = false)
                decrementWarsawPendingRemaining(dose)
                return@postDelayed
            }
            val gate = AutomaticBolusGate.shared
            val cycle = gate.snapshot()
            fun deferOrCancel(
                logReason: String, noteReason: String, withLabel: Boolean = true, forceRetry: Boolean = false,
                noBg: Boolean = false, onExpired: (() -> Unit)? = null
            ) {
                val retryAt = dateUtil.now() + T.mins(10).msecs()
                // A missing sensor never ends a part. It moves this part on by one re-check and takes the rest of the
                // series with it, so no dose is dropped and none is made bigger (2026-12-24, per explicit request).
                if (noBg) FpuSeriesSlide.raiseTo(myScheduleToken, retryAt - firstDueAt)
                val deadline = warsawDoseDeadlineMs(firstDueAt + FpuSeriesSlide.get(myScheduleToken), nextDueAt?.plus(FpuSeriesSlide.get(myScheduleToken)))
                if ((retryLater || forceRetry || noBg) && (noBg || retryAt <= deadline)) {
                    aapsLogger.info(LTag.CORE, "DelayedDose($label): $logReason — deferring ${dose}U, re-check at ${dateUtil.timeString(retryAt)} (window ends ${dateUtil.timeString(deadline)})")
                    if (!deferNoted) deferDoseNote(fpuWhat(label, dose), dose, noteReason)
                    scheduleSingleDelayedDose(dose, delayMins, label, schedulingPct, iobBaseline, myScheduleToken, retryAt, isLast, nextDueAt, firstDueAt, true, retryLater)
                } else {
                    aapsLogger.info(LTag.CORE, "DelayedDose($label): $logReason — ${if (retryLater) "retry window over, " else ""}cancelling ${dose}U")
                    onExpired?.invoke()
                    val expired = if (retryLater || forceRetry) "$noteReason (not delivered within the retry window)" else noteReason
                    if (withLabel) cancelDoseNote(fpuWhat(label, dose), dose, expired, label, iobBaseline, useIobRise = false) else cancelDoseNote(fpuWhat(label, dose), dose, expired)
                    decrementWarsawPendingRemaining(dose)
                }
            }
            val pct = activeProfileSwitchPct()
            if (!warsawAllowedAt(pct)) {
                deferOrCancel("profile switch at $pct% (scheduled at $schedulingPct%)", "profile switch to $pct%")
                return@postDelayed
            }
            if (pumpUnavailable()) {
                deferOrCancel("pump suspended", "pump suspended")
                return@postDelayed
            }
            if (loop.runningMode == RM.Mode.SUPER_BOLUS) {
                deferOrCancel("superbolus active", "superbolus active")
                return@postDelayed
            }
            val gs = glucoseStatusProvider.glucoseStatusData
            // 2026-10-18, per explicit request: the same rule as v4 - BG above 5.5 mmol and both deltas at least +0.05 mmol
            // (was BG >= 7.0 and not falling, which cancelled most doses on 17 Oct Live while BG was 5.5-7.0).
            // 2026-11-15, per explicit request (15 Nov: parts 8 and 9 cancelled while BG sat flat at 7.5-8): also BG 7.0 or more and
            // not falling (neither delta -0.05 mmol or lower), as v4. The insulinReq cap below still decides how much, if any.
            val rising = gs != null && gs.glucose > 99.1 /* 5.5 mmol */ && gs.delta >= 0.90 /* 0.05 mmol */ && gs.shortAvgDelta >= 0.90 /* 0.05 mmol */
            // 2026-12-20, per explicit request: the short delta may reach -0.20 mmol, the same floor the high-and-slowly-falling
            // rule below already uses. On 20 Dec part 7 of the 11:37 bolus was cancelled at BG 8.0 with delta -0.03 and short
            // delta -0.16: flat at that moment, having drifted down a little over the quarter hour, which is what the short delta
            // measures. Only the short delta moves; the 5 minute delta stays at -0.05, so "not falling now" still has to hold.
            val highNotFalling = gs != null && gs.glucose >= 126.0 /* 7.0 mmol */ && gs.delta > -0.90 /* -0.05 mmol */ &&
                gs.shortAvgDelta > -3.60 /* -0.20 mmol */
            // 2026-11-29, per explicit request: or BG over 8.0 mmol, both deltas above -0.2 mmol and a fresh HP1 of 6.0 or more
            val hp1At = preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)
            val hp1 = preferences.get(LongKey.ApsAutoIsfLastCycleHp1MilliMmol)
            val highSlowFall = !rising && !highNotFalling && hp1At == preferences.get(LongKey.ApsAutoIsfLastCycleHp1At) &&
                fpuHighSlowFallAllows(gs?.glucose, gs?.delta, gs?.shortAvgDelta, hp1, hp1At, dateUtil.now())
            if (highSlowFall)
                aapsLogger.info(LTag.CORE, "DelayedDose($label): BG high and only slowly falling, HP1 ${hp1 / 1000.0} — check passed (${gateGlucoseText(gs?.glucose, gs?.delta, gs?.shortAvgDelta, profileFunction.getUnits())})")
            // 2026-12-13, per explicit request: or BG 6.0 mmol or more, both deltas above -0.10 mmol and IOB under 1.0 U
            val lowIobSlowFall = !rising && !highNotFalling && !highSlowFall &&
                fpuLowIobSlowFallAllows(gs?.glucose, gs?.delta, gs?.shortAvgDelta, iobNowAnd15MinAgo()?.first)
            if (lowIobSlowFall)
                aapsLogger.info(LTag.CORE, "DelayedDose($label): BG 6.0 or more, only slowly falling, IOB under $FPU_LOW_IOB_U U — check passed (${gateGlucoseText(gs?.glucose, gs?.delta, gs?.shortAvgDelta, profileFunction.getUnits())})")
            val bgOk = rising || highNotFalling || highSlowFall || lowIobSlowFall
            // 2026-12-24, per explicit request: no reading at all, or one older than WARSAW_BG_MAX_AGE_MINUTES, is its own
            // reason. A sensor that is down says nothing about whether this part should be given, so it is never cancelled
            // for it. Three readings' worth of age, so two may be lost.
            val sensorGap = warsawSensorGap(gs?.glucose, gs?.let { dateUtil.now() - it.date })
            if (sensorGap) {
                deferOrCancel("no BGL or sensor", "no BGL or sensor", noBg = true)
                return@postDelayed
            }
            if (!bgOk) {
                deferOrCancel("BG safety check failed (${gateGlucoseText(gs?.glucose, gs?.delta, gs?.shortAvgDelta, profileFunction.getUnits())})", "BG safety check failed")
                return@postDelayed
            }
            // 2026-11-20, per explicit request: wait while IOB rose more than FPU_IOB_RISE_HOLD_U in the last 15 minutes
            iobNowAnd15MinAgo()?.let { (iobNow, iobBefore) ->
                if (fpuIobRiseHolds(iobNow, iobBefore)) {
                    val rise = decimalFormatter.to2Decimal(iobNow - iobBefore)
                    deferOrCancel("IOB rose ${rise}U in 15 min", "IOB rose ${rise}U in 15 min", forceRetry = true)
                    return@postDelayed
                }
            }
            val liveIob = currentTotalIob()
            val pumpStep = activePlugin.activePump.pumpDescription.bolusStep
            // 2026-10-18, per explicit request: no IOB-rise cut. The insulinReq cap below already counts all insulin on board
            // (less the same-cycle SMB), so cutting an IOB rise as well counted it twice.
            // 2026-10-19, per explicit request: cut while walking; the cut part is dropped (capResidual below uses the cut dose).
            // 2026-11-28, per explicit request: [dose] stays in the units it was sized at; on another profile it is resized for
            // this part (see ProfileIcResize). What the cap leaves goes back in the sized units below.
            val (icFactor, icNote) = partIcResize(fpuSizingProfile, fpuSizingIc, upOnly = true)
            // 2026-11-28, per explicit request: what an earlier part of this meal could not give in its own window comes on top
            // 2026-12-24, per explicit request: a part takes at most its own size again, so a backlog spreads down the
            // series instead of landing in one dose. What is over goes straight back for the part after this one.
            val offered = FpuCarryOver.take(myScheduleToken)
            val carried = warsawCarryAllowed(dose, offered)
            if (offered - carried > 0.0) {
                FpuCarryOver.add(myScheduleToken, offered - carried)
                aapsLogger.info(LTag.CORE, "DelayedDose($label): ${offered}U offered, capped to ${carried}U, the rest waits for the next part")
            }
            val partDose = dose + carried
            val carriedNote = if (carried >= pumpStep / 2.0) " Includes ${decimalFormatter.to2Decimal(carried * icFactor)}U carried from an earlier part." else ""
            val sizedDose = partDose * icFactor
            val walkFactor = walkingFactorNow()
            val walkedDose = Round.roundTo(sizedDose * walkFactor, pumpStep)
            // 2026-12-31, per explicit request: under 9.0 mmol only half the part goes in now, see fpuBelowNineFactor. The
            // other half is held with the walking cut and the insulinReq remainder below, not dropped.
            val belowNineFactor = fpuBelowNineFactor(gs?.glucose)
            val iobAdjustedDose = Round.roundTo(walkedDose * belowNineFactor, pumpStep)
            // 2026-11-28, per explicit request: the walking cut is held (checked again with what the cap leaves), no longer dropped
            val walkingNote = if (walkFactor < 1.0) " ${delayedDoseWalkingLevel(walkFactor)} (steps): dose x$walkFactor, ${decimalFormatter.to2Decimal(max(0.0, sizedDose - walkedDose))}U held." else ""
            val belowNineNote = if (belowNineFactor < 1.0) " BG under 9.0 mmol: dose x$belowNineFactor, ${decimalFormatter.to2Decimal(max(0.0, walkedDose - iobAdjustedDose))}U held." else ""
            // 2026-11-20, per explicit request: protein/fat parts take the full insulinReq cap, not half the gap; what the cap
            // leaves is checked again in 10 minutes as before (capRemaining below)
            // 2026-11-29, per explicit request: the cap stays while Delta or SDelta is below zero (see fpuCapWaiverAllowed)
            val capWaived = followUpCapWaived() && fpuCapWaiverAllowed(gs?.delta, gs?.shortAvgDelta)
            val thisDose = if (capWaived) iobAdjustedDose else cappedFollowUpDose(iobAdjustedDose, pumpStep, halfReduction = false)
            if (thisDose == null || thisDose <= 0.0) {
                FpuCarryOver.add(myScheduleToken, carried)   // not used now: stays for this part's next check or the next part
                val reason = if (thisDose == null) "insulinReq missing or stale" else "insulinReq cap is below one pump step"
                deferOrCancel(reason, reason, forceRetry = true)
                return@postDelayed
            }
            if (!gate.claim(cycle, persistenceLayer.getNewestBolus(), dateUtil.now(), commandQueue.bolusInQueue())) {
                FpuCarryOver.add(myScheduleToken, carried)
                deferOrCancel(AutomaticBolusGate.WAIT, AutomaticBolusGate.WAIT, forceRetry = true)
                return@postDelayed
            }
            // What the cap leaves and the walking cut, both held (2026-11-28; the walking cut was dropped before)
            val capResidual = Round.roundTo(max(0.0, sizedDose - thisDose), 0.001)
            val capRemaining = if (capResidual >= pumpStep / 2.0) capResidual else 0.0
            DetailedBolusInfo().apply {
                eventType = TE.Type.CORRECTION_BOLUS
                insulin = thisDose
                notes = "Delayed $label dose"
                val calculation = followUpCalculation(timestamp, "Delayed $label dose", dose, iobBaseline, liveIob, thisDose, "${if (capWaived) "Dose without insulinReq cap (BG >= 6.5, HP1 >= 6.0)" else "Dose after insulinReq cap"}; ${decimalFormatter.to2Decimal(capRemaining)}U remains pending from this part.$walkingNote$belowNineNote$icNote$carriedNote", useIobRise = false)
                uel.log(
                    action = Action.BOLUS,
                    source = if (quickWizard) Sources.QuickWizard else Sources.WizardDialog,
                    note = notes,
                    listValues = listOf(ValueWithUnit.Insulin(thisDose))
                )
                // The pending total is in the sized units: the part less what the cap leaves, in those units
                val capRemainingSized = capRemaining / icFactor
                decrementWarsawPendingRemaining(partDose - capRemainingSized)
                commandQueue.bolus(this, object : Callback() {
                    override fun run() {
                        gate.finished(cycle, result.bolusDelivered > 0.0 || result.success && result.enacted)
                        calculation.note += " Pump result: success=${result.success}, delivered=${decimalFormatter.to2Decimal(result.bolusDelivered)}U. ${result.comment}"
                        persistenceLayer.insertOrUpdateBolusCalculatorResult(calculation).blockingGet()
                        if (!result.success) {
                            decrementWarsawPendingRemaining(capRemainingSized)
                            uiInteraction.runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.treatmentdeliveryerror), app.aaps.core.ui.R.raw.boluserror)
                        }
                        else if (capRemaining >= pumpStep / 2.0) {
                            val retryAt = dateUtil.now() + T.mins(10).msecs()
                            val deadline = nextDueAt?.let { it - T.mins(10).msecs() } ?: (firstDueAt + T.mins(30).msecs())
                            if (retryAt <= deadline) {
                                scheduleSingleDelayedDose(capRemainingSized, delayMins, label, schedulingPct, liveIob + thisDose, myScheduleToken,
                                    retryAt, isLast, nextDueAt, firstDueAt, false, retryLater)
                            } else if (nextDueAt != null) {
                                // 2026-11-28, per explicit request: this part's window is over, so what it still holds goes onto the next part
                                FpuCarryOver.add(myScheduleToken, capRemainingSized)
                                aapsLogger.info(LTag.CORE, "DelayedDose($label): ${capRemaining}U held (walking/insulinReq) carried to the next part")
                            } else {
                                cancelDoseNote(fpuWhat(label, capRemaining), capRemaining, "walking/insulinReq-limited remainder of the last part expired", label, liveIob + thisDose, useIobRise = false)
                                decrementWarsawPendingRemaining(capRemainingSized)
                            }
                        }
                    }
                })
            }
        }, delayMs)
    }

    /** What every saved part carries besides its own arguments: its schedule token and the wizard values its notes use. */
    private fun pendingEntry(kind: String, token: Long): JSONObject = JSONObject().apply {
        put("kind", kind); put("token", token); put("bolusTime", timeStamp); put("quickWizard", quickWizard); put("ic", ic)
        put("splitSizingIc", splitSizingIc); put("splitSizingProfile", splitSizingProfile)
        put("fpuSizingIc", fpuSizingIc); put("fpuSizingProfile", fpuSizingProfile)
    }

    /**
     * Takes back one part saved before an app restart (2026-11-22, per explicit request, see PendingFollowUps) and schedules
     * its next check exactly as it was. All the usual checks run when it is due; a part whose retry window ended while the app
     * was down is cancelled with its usual note. The carb split's remembered skipped zero is not kept (only written if the split
     * ends without delivering).
     */
    fun resumePendingPart(entry: JSONObject) {
        timeStamp = entry.optLong("bolusTime", timeStamp)
        quickWizard = entry.optBoolean("quickWizard", quickWizard)
        ic = entry.optDouble("ic", ic)
        // 2026-11-28: a part saved before the resize has none of these, so it is not resized
        splitSizingIc = entry.optDouble("splitSizingIc", 0.0)
        splitSizingProfile = entry.optString("splitSizingProfile", "")
        fpuSizingIc = entry.optDouble("fpuSizingIc", 0.0)
        fpuSizingProfile = entry.optString("fpuSizingProfile", "")
        val token = entry.optLong("token")
        when (entry.optString("kind")) {
            "split" -> {
                aapsLogger.info(LTag.CORE, "ReducedSplitBolus: resumed after an app restart, remaining ${entry.optDouble("remaining")}U")
                scheduleReducedPartsSplitBolus(
                    entry.optDouble("remaining"), entry.optDouble("previousPartDose"), entry.optDouble("iobBaseline"),
                    entry.optInt("intervalMins"), entry.optInt("schedulingPct"), token,
                    deliverAt = entry.optLong("deliverAt"), retryDeadline = entry.optLong("retryDeadline")
                )
            }
            "fpu" -> {
                val label = entry.optString("label")
                aapsLogger.info(LTag.CORE, "DelayedDose($label): resumed after an app restart, ${entry.optDouble("dose")}U")
                scheduleSingleDelayedDose(
                    entry.optDouble("dose"), entry.optInt("delayMins"), label, entry.optInt("schedulingPct"), entry.optDouble("iobBaseline"), token,
                    deliverAt = entry.optLong("deliverAt"), isLast = entry.optBoolean("isLast", true),
                    nextDueAt = if (entry.has("nextDueAt")) entry.optLong("nextDueAt") else null,
                    firstDueAt = entry.optLong("firstDueAt"), deferNoted = entry.optBoolean("deferNoted"), retryLater = entry.optBoolean("retryLater", true)
                )
            }
            else -> aapsLogger.error(LTag.CORE, "Pending follow-up dose of unknown kind dropped: $entry")
        }
    }

    // The meal type's extended carbs (see mealECarbs), after the bolus is confirmed. Same entry as a QuickWizard button's own eCarbs.
    private fun scheduleMealECarbs(ctx: Context, quickWizardEntry: QuickWizardEntry?) {
        val grams = mealECarbs
        if (grams <= 0) return
        val eventTime = dateUtil.now() + T.mins(mealECarbsDelayMinutes.toLong()).msecs()
        val note = listOfNotNull(quickWizardEntry?.buttonText(), mealTypeName.ifEmpty { null }).joinToString(" ")
        val detailedBolusInfo = DetailedBolusInfo()
        detailedBolusInfo.eventType = TE.Type.CORRECTION_BOLUS
        detailedBolusInfo.carbs = grams.toDouble()
        detailedBolusInfo.context = ctx
        detailedBolusInfo.notes = note
        detailedBolusInfo.carbsDuration = T.hours(mealECarbsDurationHours.toLong()).msecs()
        detailedBolusInfo.carbsTimestamp = eventTime
        uel.log(
            action = Action.EXTENDED_CARBS,
            source = if (quickWizardEntry != null) Sources.QuickWizard else Sources.WizardDialog,
            note = note,
            listValues = listOfNotNull(
                ValueWithUnit.Timestamp(eventTime),
                ValueWithUnit.Gram(grams),
                ValueWithUnit.Minute(mealECarbsDelayMinutes).takeIf { mealECarbsDelayMinutes != 0 },
                ValueWithUnit.Hour(mealECarbsDurationHours).takeIf { mealECarbsDurationHours != 0 }
            )
        )
        commandQueue.bolus(detailedBolusInfo, object : Callback() {
            override fun run() {
                if (!result.success)
                    uiInteraction.runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.treatmentdeliveryerror), app.aaps.core.ui.R.raw.boluserror)
            }
        })
    }

    private fun scheduleECarbsFromQuickWizard(ctx: Context, quickWizardEntry: QuickWizardEntry) {
        val eCarbsYesNo = quickWizardEntry.useEcarbs()
        if (eCarbsYesNo == QuickWizardEntry.YES) {
            val timeOffset = JsonHelper.safeGetInt(quickWizardEntry.storage, "time", 0)
            val duration = JsonHelper.safeGetInt(quickWizardEntry.storage, "duration", 0)
            val carbs2 = JsonHelper.safeGetInt(quickWizardEntry.storage, "carbs2", 0)

            val currentTime = AppTimeZone.calendar().timeInMillis
            val eventTime: Long = currentTime + (timeOffset * 60000)

            if (carbs2 > 0) {
                val detailedBolusInfo = DetailedBolusInfo()
                detailedBolusInfo.eventType = TE.Type.CORRECTION_BOLUS
                detailedBolusInfo.carbs = carbs2.toDouble()
                detailedBolusInfo.context = ctx
                detailedBolusInfo.notes = quickWizardEntry.storage.get("buttonText").toString()
                detailedBolusInfo.carbsDuration = T.hours(duration.toLong()).msecs()
                detailedBolusInfo.carbsTimestamp = eventTime
                uel.log(
                    action = Action.EXTENDED_CARBS,
                    source = Sources.QuickWizard,
                    note = quickWizardEntry.storage.get("buttonText").toString(),
                    listValues = listOfNotNull(
                        ValueWithUnit.Timestamp(eventTime),
                        ValueWithUnit.Gram(carbs2),
                        ValueWithUnit.Minute(timeOffset).takeIf { timeOffset != 0 },
                        ValueWithUnit.Hour(duration).takeIf { duration != 0 }
                    )
                )
                commandQueue.bolus(detailedBolusInfo, object : Callback() {
                    override fun run() {
                        if (!result.success) {
                            uiInteraction.runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.treatmentdeliveryerror), app.aaps.core.ui.R.raw.boluserror)
                            /* } else {
                                 val messageECarbs =
                                     rh.gs(app.aaps.core.ui.R.string.uel_extended_carbs) + "\n" + "@" + dateUtil.timeString(eventTime) + " " + carbs2 + "g/" + duration + "h"
                                 ToastUtils.Long.infoToast(result.context, messageECarbs)*/
                        }
                    }
                })
            }

        }
    }

    private fun calcPercentageWithConstraints() {
        calculatedPercentage = 100
        if (totalBeforePercentageAdjustment != insulinFromCorrection)
            calculatedPercentage = (calculatedTotalInsulin / (totalBeforePercentageAdjustment - insulinFromCorrection) * 100).toInt()
        calculatedPercentage = max(calculatedPercentage, 10)
        calculatedPercentage = min(calculatedPercentage, 250)
    }

    private fun calcCorrectionWithConstraints() {
        calculatedCorrection = totalBeforePercentageAdjustment * totalPercentage / percentageCorrection - totalBeforePercentageAdjustment
        //Apply constraints
        calculatedCorrection = min(constraintChecker.getMaxBolusAllowed().value(), calculatedCorrection)
        calculatedCorrection = max(-constraintChecker.getMaxBolusAllowed().value(), calculatedCorrection)
    }

}

/**
 * 2026-11-28, per explicit request: protein/fat (FPU) units a part held (walking cut and what the insulinReq cap left) and could
 * not give within its own window, by the meal's schedule token, in the units the series was sized at. The meal's next part takes
 * them on top of its own. In memory only: an app restart loses them.
 */
internal object FpuCarryOver {

    private val carry = HashMap<Long, Double>()

    @Synchronized fun add(token: Long, units: Double) {
        if (units > 0.0) carry[token] = (carry[token] ?: 0.0) + units
    }

    @Synchronized fun take(token: Long): Double = carry.remove(token) ?: 0.0

    @Synchronized fun peek(token: Long): Double = carry[token] ?: 0.0
}

/**
 * How far one meal's protein/fat series has slid, in milliseconds, while a part waited on a missing sensor
 * (2026-12-24, per explicit request). The parts behind the one that is waiting read the same slide, so the series moves
 * together and its 30 minute spacing survives the gap. Nothing is carried and no part grows. There is no limit on the
 * slide: it ends when the sensor comes back, or when a newer entry takes the waiting parts over. In memory only; each
 * part also saves its own slid time, so a restart resumes them where they had moved to.
 */
internal object FpuSeriesSlide {

    private val slide = HashMap<Long, Long>()

    /** Moves the series to at least [ms]; an earlier part's larger slide is never undone by a later one. */
    @Synchronized fun raiseTo(token: Long, ms: Long) {
        if (ms > 0L && ms > (slide[token] ?: 0L)) slide[token] = ms
    }

    @Synchronized fun get(token: Long): Long = slide[token] ?: 0L

    @Synchronized fun clear(token: Long) {
        slide.remove(token)
    }
}

/** Schedules whose waiting protein/fat parts went to a newer entry (2026-12-15, see BolusWizard.FpuLeftover). In memory only. */
internal object FpuMovedTokens {

    private val moved = HashSet<Long>()

    @Synchronized fun add(token: Long) { moved.add(token) }

    @Synchronized fun contains(token: Long): Boolean = token in moved
}

/** How long a carb split keeps trying to give its parts, from the first bolus (raised from 60 to 150 min on 15 Sep). */
/**
 * The glucose, in mmol/L, above which a 50% profile on a Low role sizes its carbs at that same profile's 100% ratio
 * (2026-12-21, per explicit request). Below it the halved ratio stands, so a low is still protected.
 */
private const val CARBS_FULL_IC_MIN_MMOL = 5.0

private const val SPLIT_RETRY_WINDOW_MIN = 150
