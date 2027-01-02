package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.data.time.AppTimeZone
import app.aaps.core.data.aps.SMBDefaults
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.AIV
import app.aaps.core.data.model.FAST_CARBS_BLOCK_MINUTES
import app.aaps.core.data.model.LiveSteps
import app.aaps.core.data.model.SC
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.GlucoseRange
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.data.model.getPassedDurationToTimeInMinutes
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.APS
import app.aaps.core.interfaces.aps.ProfileRoleSynchronizer
import app.aaps.core.interfaces.aps.configuredProfileRole
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.AutosensResult
import app.aaps.core.interfaces.aps.CodedProfileRoles
import app.aaps.core.interfaces.aps.CurrentTemp
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.aps.GlucoseStatusAutoIsf
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.aps.ROLE_HOLD_ACTIVITY
import app.aaps.core.interfaces.aps.ROLE_HOLD_DAY_FLOOR
import app.aaps.core.interfaces.aps.ROLE_HOLD_NIGHT_FLOOR
import app.aaps.core.interfaces.aps.ROLE_HOLD_REDUCTION
import app.aaps.core.interfaces.aps.ROLE_HOLD_STUCK_HIGH
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.aps.RoleHold
import app.aaps.core.interfaces.aps.roleHoldText
import app.aaps.plugins.aps.openAPS.AccelerationCalculator
import app.aaps.plugins.aps.openAPS.DeltaCalculator
import app.aaps.core.interfaces.aps.OapsProfileAutoIsf
import app.aaps.core.interfaces.bgQualityCheck.BgQualityCheck
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.EnforcedState
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.smoothing.DisplayRawSmoothing
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.stats.TddCalculator
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventAPSCalculationFinished
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.maintenance.allSucceeded
import app.aaps.core.interfaces.maintenance.Maintenance
import app.aaps.core.interfaces.protection.ExportPasswordDataStore
import app.aaps.core.interfaces.smsCommunicator.Sms
import app.aaps.core.interfaces.smsCommunicator.SmsCommunicator
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.DoubleNonKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.autoisf.LOCAL_ANYDESK_THIS_PHONE
import app.aaps.core.keys.interfaces.withNote
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.extensions.asAnnouncement
import app.aaps.core.objects.extensions.asSettingsExport
import app.aaps.core.objects.extensions.convertedToAbsolute
import app.aaps.core.objects.extensions.plannedRemainingMinutes
import app.aaps.core.objects.extensions.target
import app.aaps.core.objects.notes.NoteSmsTexts
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.objects.wizard.BolusWizard
import app.aaps.core.objects.wizard.delayedDoseWalkingFactor
import app.aaps.core.objects.wizard.followUpRequirementMilliU
import app.aaps.core.objects.wizard.WarsawFpuPlan
import app.aaps.core.objects.wizard.warsawFpuPlan
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcPluginOpenAPS
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.plugins.aps.ApsStrings
import app.aaps.plugins.aps.smbOffReason
import app.aaps.plugins.aps.smbSceneNote
import app.aaps.plugins.aps.events.EventOpenAPSUpdateGui
import app.aaps.plugins.aps.events.EventResetOpenAPSGui
import app.aaps.plugins.aps.keys.ApsIntentKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import app.aaps.core.interfaces.rx.events.EventAutoIsfDirectTtCode
import dev.zacsweers.metro.Provider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong


/** For this long after a carb entry, autoISF() keeps acce_ISF and pp_ISF at 1.0 or below and PersistentRiseRelease does
 *  not fire (2026-10-28, per explicit request). */
/**
 * The IOB threshold a reduction's end puts back (2026-12-26, per explicit request). 70% is what every other "back to normal"
 * step writes, UsuIP-3 included. The preference's own default is 100, which no rule here ever sets.
 */
private const val REDUCTION_IOB_TH_RESTORE = 70

/**
 * The glucose at which a suspected compression stops holding the insulin rules back (2026-12-26, per explicit request).
 * Below 4.3 mmol it is better to act on a reading that may be wrong than to ignore a low that may be real.
 */
private const val COMPRESSION_RELEASE_MGDL = 77.5 /* 4.3 mmol */

private const val MEAL_BOOST_CAP_MINUTES = 45

/**
 * How long a profile switch this plugin has just written still counts as the profile in force (2026-12-30, per explicit
 * request).
 *
 * The write reaches the database on another thread, so `profileFunction.getRequestedProfile()` can still answer with the
 * profile that is being replaced for a few milliseconds after it. A percent boost sent in the same cycle then goes on the
 * old profile: Live 30 Dec 21:15:59.937 switched Profile70 to Profile110, and 5 ms later the 130% boost was written on
 * Profile70, which the next cycle had to put right at 21:22. A pairing is written in one cycle, so this window only has
 * to cover milliseconds.
 */
private const val PENDING_PROFILE_WRITE_MS = 5_000L

/** How far back LowBgTierAReset looks for a low of more than 10 min below 3.7 (2026-11-28, per explicit request: 3 h, was 12 h). */
private const val LOW_BG_TIER_A_LOOKBACK_MS = 3 * 3_600_000L

/** How long after Shower12 the slow-rise blocks stay out (2026-12-17, per explicit request), the same 15 minutes the SMB cap uses. */
private const val SHOWER_BLOCK_MINUTES = 15

/** Shower12 stays out of the 30 minutes after a hypo or compression warning (2026-12-23, per explicit request). */
private const val SHOWER_WARNING_BLOCK_MINUTES = 30L

/** StuckRisingSlowly's timed percent switch (2026-12-17, per explicit request), the same pairing RecentPod already uses. */
private const val SLOW_RISE_PERCENT = 130

/** ... and how long it runs for. Kept apart from the StuckHighRescue pair so one can be tuned without the other. */
private const val SLOW_RISE_PERCENT_MINUTES = 5

/** StuckHighRescue's timed percent switch (2026-12-17, per explicit request): the running profile at this percent... */
private const val STUCK_HIGH_PERCENT = 130

/** ... for this many minutes. It ends by itself, so nothing has to revert it. */
private const val STUCK_HIGH_PERCENT_MINUTES = 5

@SingleIn(AppScope::class)
@Inject
open class OpenAPSAutoISFPlugin(
    aapsLogger: AAPSLogger,
    private val rxBus: RxBus,
    private val constraintsChecker: ConstraintsChecker,
    override val rh: TextResolver,
    private val profileFunction: ProfileFunction,
    private val profileRepository: ProfileRepository,
    private val profileUtil: ProfileUtil,
    private val config: Config,
    private val activePlugin: ActivePlugin,
    private val iobCobCalculator: IobCobCalculator,
    private val hardLimits: HardLimits,
    preferences: Preferences,
    protected val dateUtil: DateUtil,
    private val processedTbrEbData: ProcessedTbrEbData,
    private val persistenceLayer: PersistenceLayer,
    private val glucoseStatusProvider: GlucoseStatusProvider,
    private val bgQualityCheck: BgQualityCheck,
    notificationManager: NotificationManager,
    private val determineBasalAutoISF: DetermineBasalAutoISF,
    private val glucoseStatusCalculatorAutoIsf: GlucoseStatusCalculatorAutoIsf,
    private val apsResultProvider: () -> APSResult,
    private val ch: ConcentrationHelper,
    private val tddCalculator: TddCalculator,
    private val displayRawSmoothing: DisplayRawSmoothing,
    private val receiverStatusStore: ReceiverStatusStore,
    private val smsCommunicator: SmsCommunicator,
    private val maintenance: Maintenance,
    private val anyDeskFront: AnyDeskFront,
    private val importExportPrefs: ImportExportPrefs,
    private val exportPasswordDataStore: ExportPasswordDataStore,
    private val apkInstall: ApkInstallFront,
    private val commandQueue: CommandQueue,
    private val bolusWizard: Provider<BolusWizard>,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val alerts: Alerts,
    private val smbSwitch: SmbSwitch
) : PluginBaseWithPreferences(
    PluginDescription()
        .mainType(PluginType.APS)
        .composeContent { plugin ->
            app.aaps.plugins.aps.compose.OpenAPSComposeContent(
                apsPlugin = plugin as APS,
                rxBus = rxBus,
                rh = rh,
                dateUtil = dateUtil,
                // 2026-11-20, per explicit request: a client never loops, so it shows the loop phone's result from NS
                nsResult = (plugin as OpenAPSAutoISFPlugin).nsResultForScreen()
            )
        }
        .icon(IcPluginOpenAPS)
        .pluginName(ApsStrings.openaps_auto_isf)
        .preferencesVisibleInSimpleMode(false)
        .showInList { config.APS || config.AAPSCLIENT }
        // Re-evaluate on pump changes. Unknown and transitional pump selections do not qualify.
        .enforce(EnforcedState.Disabled) { !autoIsfSelectable(config, activePlugin) }
        // The APS picked when none is stored, wherever AutoISF may run (2026-11-01, per explicit request). Once the user
        // picks another one, that choice is stored and kept.
        .setDefault(autoIsfAllowed(config))
        .description(ApsStrings.description_auto_isf),
    ownPreferences = ApsIntentKey.entries,
    aapsLogger, rh, preferences, notificationManager
), APS, PluginConstraints, CodedProfileRoles, ProfileRoleSynchronizer {

    // last values
    override var lastAPSRun: Long = 0
    override val algorithm = APSResult.Algorithm.AUTO_ISF
    override var lastAPSResult: APSResult? = null

    /**
     * For the AutoISF screen on a client (2026-11-20, per explicit request): the loop phone's latest result and AutoISF list
     * values from NS. A client never loops, so it has no result of its own. Gives nothing on a looping phone.
     */
    internal fun nsResultForScreen() = app.aaps.plugins.aps.compose.NsApsResultSource(
        result = { if (config.AAPSCLIENT) processedDeviceStatusData.getAPSResult() else null },
        resultTime = { processedDeviceStatusData.openAPSData.clockSuggested },
        autoIsfValues = { processedDeviceStatusData.openAPSData.autoIsfListSnapshot.value?.values.orEmpty() },
        enacted = { if (config.AAPSCLIENT) processedDeviceStatusData.openAPSData.enacted else null },
        enactedTime = { processedDeviceStatusData.openAPSData.clockEnacted },
        // The loop phone shows its own list values on this screen too (2026-11-21, per explicit request), read as LoopPlugin sends them
        localListInputs = {
            if (config.AAPSCLIENT) null
            else (profileFunction.getRunningOrRequestedICfg()?.peak?.toString() ?: "--") to profileFunction.getOriginalProfileName()
        },
    )
    private var consoleError = mutableListOf<String>()
    private var consoleLog = mutableListOf<String>()
    val autoIsfVersion = "3.0.1"
    val autoIsfWeights; get() = preferences.get(BooleanKey.ApsUseAutoIsfWeights)
    private val autoISF_max; get() = preferences.get(DoubleKey.ApsAutoIsfMax)
    private val autoISF_min; get() = preferences.get(DoubleKey.ApsAutoIsfMin)
    private val bgAccel_ISF_weight; get() = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
    private val bgBrake_ISF_weight; get() = preferences.get(DoubleKey.ApsAutoIsfBgBrakeWeight)
    private val pp_ISF_weight; get() = preferences.get(DoubleKey.ApsAutoIsfPpWeight)
    private val lower_ISFrange_weight; get() = preferences.get(DoubleKey.ApsAutoIsfLowBgWeight)
    private val higher_ISFrange_weight; get() = preferences.get(DoubleKey.ApsAutoIsfHighBgWeight)
    private val dura_ISF_weight; get() = preferences.get(DoubleKey.ApsAutoIsfDuraWeight)
    private val smb_delivery_ratio; get() = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatio)
    private val smb_delivery_ratio_min; get() = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatioMin)
    private val smb_delivery_ratio_max; get() = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatioMax)
    // In mg/dL. The stored number is below 10 for mmol/L, see GlucoseRange.
    private val smb_delivery_ratio_bg_range; get() = GlucoseRange.toMgdl(preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatioBgRange))
    val smbMaxRangeExtension; get() = preferences.get(DoubleKey.ApsAutoIsfSmbMaxRangeExtension)
    private val enableSMB_EvenOn_OddOff_always; get() = preferences.get(BooleanKey.ApsAutoIsfSmbOnEvenTarget) // for profile target
    val iobThresholdPercent; get() = preferences.get(IntKey.ApsAutoIsfIobThPercent)

    /** The minute of the day and the hour's step count of the loop run in progress, for [raiseIobTh] only. Set in invoke(). */
    private var cycleMinuteOfDay: Int = -1
    private var cycleSteps60: Int = 0

    /**
     * Writes iobTH to [level], unless that would raise it while NightIobCeiling owns the window. See [iobThRaiseBlocked] for
     * what this is for and why it changes no insulin.
     *
     * Only for a write that raises iobTH, or may. A write that deliberately lowers it still goes straight to the preference.
     * The window and the step count come from the start of the loop run, which is close enough for a guard that only skips a
     * write that would be undone in the same run.
     */
    private fun raiseIobTh(level: Int) {
        val current = iobThresholdPercent
        if (cycleMinuteOfDay >= 0 && iobThRaiseBlocked(level, current, cycleMinuteOfDay, cycleSteps60)) {
            aapsLogger.debug(LTag.APS, "iobTH raise to $level% skipped: NightIobCeiling owns 00:00-06:00, iobTH stays $current%")
            return
        }
        if (current != level) preferences.put(IntKey.ApsAutoIsfIobThPercent, level)
    }
    private val exerciseMode; get() = SMBDefaults.exercise_mode
    private val highTemptargetRaisesSensitivity; get() = preferences.get(BooleanKey.ApsAutoIsfHighTtRaisesSens)
    val normalTarget = Constants.NORMAL_TARGET_MGDL
    private val runMarks = RunMarks()
    private var processStartedAtMs: Long = 0L

    // DuraCap: since when BG has been flat (delta and short delta both at most +0.1 mmol per 5 min). 0 = not flat now.
    // In memory only: after a restart the cap needs 15 flat minutes again before it acts, which is the safe direction.
    private var duraFlatSince: Long = 0L
    private var duraCapWasActive: Boolean = false
    // Walking cut on a confirmed rise (2026-11-24): set each cycle once HP2 is known, see walkingRiseScale()
    private var walkingRiseScaleNow = 0.5
    /** HpBudget is on this loop: GivBlk and HardStack stand back, see DetermineBasalAutoISF.hpBudgetActive. */
    private var hpBudgetActiveNow = false
    /** RiseRelief is on this loop: HardStack stands back, see DetermineBasalAutoISF.riseReliefActive. */
    private var riseReliefActiveNow = false

    // StepBrakesOff (2026-11-25, per explicit request, same as 3426): set each cycle in invoke(). While HP (HP1) is over 7.0 and
    // BG over 8.0 mmol, no step count brakes insulin: the walking activity ratio, the dura walking cut, the activity factor
    // (walking part), the walking SMB cap, the Tier 3 walking cut, BMild's steps caution and the HIGH STEPS SMB cut. Step rules
    // that protect against a low (FallRescue, Set50, LowBgTierAReset) are not touched. HP missing keeps the brakes on.
    private var stepBrakesOffNow = false

    // HighFastRise (2026-11-26, per explicit request, same as 3426): BG over 8.5 mmol with Delta >= +0.2 and SDelta >= +0.15
    // mmol per 5 min. It also takes the step brakes off whatever HP1 is, and ActivityOff puts back the saved higher tier on it.
    // 26 Nov Live: BG 8.1 -> 9.2 rising 0.25-0.48 per 5 min with the brakes on (HP1 5.9-6.8 after a bolus).
    private var highFastRiseNow = false

    // The Activity TT (its timestamp) that ActivityOff ended on a HighFastRise; ActivityProf50 does not drop the tier again
    // under that same TT, so the tier cannot flip back and forth around 8.5 mmol. In memory only.
    private var acLoaHeldForTtTs = 0L

    // PoorAbs (2026-11-24, see applyPoorAbs): start of the current BG >= 10.0 stretch, whether the boost is on, and when it last was.
    // In memory only: after an app restart the 60 min high stretch is timed again from scratch.
    private var poorAbsActive = false
    private var poorAbsLastActiveTs = 0L

    // ActTtHighPause (2026-11-25, see applyActTtHighPause): the paused Activity TT's target and original end, 0 when nothing
    // is paused. In memory only: after an app restart during a pause the TT stays off.
    private var actTtPausedTargetMgdl = 0.0
    private var actTtPausedEndTs = 0L
    private var actTtLastActionTs = 0L

    /**
     * ActTtHighPause (2026-11-25, per explicit request, same as 3426): an Activity TT (the preset, e.g. 6.8 mmol 150 min)
     * keeps its set duration, but is taken off while BG is over 10.0 mmol so normal dosing can bring BG down. It comes back,
     * at the same target and Activity reason, for whatever is left of its original time once BG is 9.5 mmol or under AND
     * S15 is over 200 again. 9.5 rather than 10.0 so it cannot flip every minute around 10.0. Gives up quietly when the
     * original end passes or another TT is started during the pause (that TT wins).
     */
    private suspend fun applyActTtHighPause(now: Long, bg: Double, tt: TT?) {
        if (actTtPausedEndTs == 0L) {
            if (tt == null || tt.reason != TT.Reason.ACTIVITY || isCodedControlTt(tt)) return
            if (bg <= 180.2 /* 10.0 mmol */ || !runMarks.ready(RunMark.ACT_TT_HIGH_PAUSE, 5, now)) return
            actTtPausedTargetMgdl = tt.lowTarget
            actTtPausedEndTs = tt.timestamp + tt.duration
            val leftMin = ((actTtPausedEndTs - now) / 60_000L).coerceAtLeast(0L)
            persistenceLayer.cancelCurrentTemporaryTargetIfAny(
                timestamp = now,
                action = Action.CANCEL_TT,
                source = Sources.Automation,
                note = "AutoISF: Activity TT paused, BG over 10.0",
                listValues = emptyList(),
            )
            actTtLastActionTs = now
            runMarks.mark(RunMark.ACT_TT_HIGH_PAUSE, now)
            sendAutoSms("ActTtHighPause: BG ${decimals(bg / 18.0182, 1)} > 10.0 -> Activity TT ${decimals(actTtPausedTargetMgdl / 18.0182, 1)} off, ${leftMin}min left", noteTag = true)
            carePortalNote("ActPs", smsText = lastSmsText)
            return
        }
        // Paused: drop the pause once its time is up, or when someone else has started a TT meanwhile.
        val leftMin = ((actTtPausedEndTs - now) / 60_000L).toInt()
        if (leftMin < 1 || (tt != null && tt.timestamp > actTtLastActionTs)) {
            actTtPausedEndTs = 0L
            actTtPausedTargetMgdl = 0.0
            return
        }
        if (tt != null || bg > 171.2 /* 9.5 mmol */) return
        val steps15 = steps15(now)
        if (steps15 <= 200) return
        val target = actTtPausedTargetMgdl
        persistenceLayer.insertAndCancelCurrentTemporaryTarget(
            temporaryTarget = TT(
                timestamp = now,
                duration = leftMin * 60_000L,
                reason = TT.Reason.ACTIVITY,
                lowTarget = target,
                highTarget = target
            ),
            action = Action.TT,
            source = Sources.Automation,
            note = "AutoISF: Activity TT resumed",
            listValues = listOf(
                ValueWithUnit.TETTReason(TT.Reason.ACTIVITY),
                ValueWithUnit.Mgdl(target),
                ValueWithUnit.Minute(leftMin)
            )
        )
        actTtPausedEndTs = 0L
        actTtPausedTargetMgdl = 0.0
        actTtLastActionTs = now
        runMarks.mark(RunMark.ACT_TT_HIGH_PAUSE, now)
        sendAutoSms("ActTtHighPause: BG ${decimals(bg / 18.0182, 1)} S15 $steps15 -> Activity TT ${decimals(target / 18.0182, 1)} back for ${leftMin}min", noteTag = true)
        carePortalNote("ActRs", smsText = lastSmsText)
    }

    // Steps arrow (2026-10-29, per explicit request): set by autoISF() each loop, handed to determine_basal in updateSmbGuards.
    // How much more insulin the loop would have asked for without the step activity ratio and the dura walking half.
    private var stepInsulinMultiplier: Double = 1.0
    private var automationStates: AutomationStateStore? = null

    // The two stored texts the copy above was built from (2026-10-19). A change made elsewhere (the States dialog, a
    // settings import) makes them differ, and the copy is built again. Before, the copy was read once and kept until the
    // app restarted, so such a change had no effect on the loop, and the loop's next write could put the old values back.
    private var statesLoadedFrom: Pair<String, String>? = null

    private fun states(): AutomationStateStore {
        val currentJson = preferences.get(StringNonKey.AutomationCurrentStates)
        val valuesJson = preferences.get(StringNonKey.AutomationStateValues)
        automationStates?.takeIf { statesLoadedFrom == (currentJson to valuesJson) }?.let { return it }
        val store = AutomationStateStore(
            currentJson = currentJson,
            valuesJson = valuesJson,
            saveCurrent = { json ->
                preferences.put(StringNonKey.AutomationCurrentStates, json)
                statesLoadedFrom = statesLoadedFrom?.copy(first = json)
            },
            saveValues = { json ->
                preferences.put(StringNonKey.AutomationStateValues, json)
                statesLoadedFrom = statesLoadedFrom?.copy(second = json)
            },
        )
        automationStates = store
        statesLoadedFrom = currentJson to valuesJson
        return store
    }

    override fun markSteroidsOff() {
        val required = requiredAutomationStates["Steroids"] ?: return
        val store = states()
        store.ensureDeclared("Steroids", required.values, required.defaultValue)
        store.setState("Steroids", "Steroids Off")
    }

    private val profileRoleLock = AapsLock()

    /** The running profile [markSteroidsOnForCourseProfile] last looked at, so it acts once per new profile (memory only). */
    private var steroidOnCheckedProfile = ""

    /**
     * 2026-11-30, per explicit request (same as 3426): a Steroid 110-300 profile that has started running sets Steroids ON (see
     * [steroidCourseProfile]). Checked once for each new running profile, so a later Steroids Off set by hand stays. Only the state;
     * iobTH and acce stay as they are. Never turns Steroids Off. Not on a client, which only mirrors the loop phone.
     */
    private suspend fun markSteroidsOnForCourseProfile() {
        if (config.AAPSCLIENT) return
        val running = profileFunction.getOriginalProfileName().trim()
        if (running == steroidOnCheckedProfile) return
        steroidOnCheckedProfile = running
        if (!steroidCourseProfile(running, steroidLadderNames())) return
        steroidToTierC(running)
        val store = states()
        if (!store.hasStateValues("Steroids") || store.inState("Steroids", "SteroidsON")) return
        setNamedState("Steroids", "SteroidsON")
        carePortalNote("StOnPS")
        aapsLogger.debug(LTag.APS, "Steroid profile $running active - Steroids set ON")
    }

    override fun alignEffectiveProfileRoles(profileName: String, permanent: Boolean) {
        // 2026-12-25, per explicit request: only a permanent switch at 100% moves the roles. A timed switch or a reduction
        // is an overlay, and an overlay must not rewrite the tier the loop goes back to.
        if (!permanent) {
            aapsLogger.debug(LTag.APS, "Effective profile $profileName is an overlay - roles left where they are")
            return
        }
        // 2026-12-14, per explicit request: the night floor switch does not move the roles (see nightFloorRoleName)
        if (roleRunningName(profileName) != profileName.trim()) return
        val standard = standardLadderNames()
        val low = lowLadderNames()
        val role = configuredProfileRole(profileName, standard, low) ?: return
        val newStandard = standard.getOrNull(role.index).orEmpty()
        val newLow = low.getOrNull(role.index).orEmpty()
        val store = profileRepository.profile.value ?: return
        if (newStandard.isBlank() || newLow.isBlank() ||
            store.getSpecificProfile(newStandard) == null || store.getSpecificProfile(newLow) == null ||
            listOf(newStandard, newLow).any { it.contains("steroid", ignoreCase = true) || it.contains("%") }) return
        writeSharedRoleNames(role.index, newLow, newStandard)
        aapsLogger.debug(LTag.APS, "Effective profile $profileName aligned Standard=$newStandard Low=$newLow")
    }

    private var list1Job: Job? = null

    override suspend fun onStart() {
        super.onStart()
        if (processStartedAtMs == 0L) processStartedAtMs = dateUtil.now()
        requiredAutomationStates.forEach { (name, required) ->
            states().ensureDeclared(name, required.values, required.defaultValue)
        }
        if (list1Job == null) {
            list1Job = pluginScope.launch {
                rxBus.toFlow(EventAutoIsfDirectTtCode::class).collect { event ->
                    applyDirectListCode(event.mmol)
                }
            }
            apkInstall.listenForShizukuGrant {
                pluginScope.launch {
                    installNewestApk("shizuku-granted")
                }
            }
            pluginScope.launch {
                receiverStatusStore.networkStatusFlow.drop(1).collect { onNetworkChangeRestartShizuku(it) }
            }
        }
    }

    override fun usingDynamicIsf() = true //: Boolean = preferences.get(BooleanKey.ApsUseAutoIsf)

    /**
     * AutoISF works out its ISF inside its own run, as variable_sens. Every other caller gets the profile ISF,
     * so this must answer null. It used to run autoISF() here as well, only to fill a cache for the old
     * average ISF for carbs. That average is now worked out from the stored results, see `IsfForCarbs`.
     */
    override fun getIsfMgdl(profile: Profile, caller: String): Double? = null

    override fun getSensitivityOverviewString(): String? = null // placeholder for Auto ISF Detailed information for overview

    private val metricDeltaCalculator = DeltaCalculator(aapsLogger)
    private val accelerationCalculator = AccelerationCalculator()


    // Observe completed APS results while the delayed plan is young. No worker, alarm or pump request.
    // Keep the sensor timestamp so re-runs on the same sample can be distinguished in a replay.
    private fun logDelayedCheckInputs(gs: GlucoseStatus, smb: Double) {
        val until = preferences.get(LongNonKey.WizardDelayedBolusPendingUntil)
        if (until <= 0L) return
        val now = dateUtil.now()
        val elapsed = now - (until - app.aaps.core.objects.wizard.DelayedBolus.PENDING_MINUTES * 60_000L)
        if (elapsed !in 0L..1_200_000L) return
        val hpAt = preferences.get(LongNonKey.ApsAutoIsfLastCycleHp1At)
        val hp = preferences.get(LongNonKey.ApsAutoIsfLastCycleHp1MilliMmol)
        val matchingHp = hpAt == gs.date && hpAt > 0L && hpAt == preferences.get(LongNonKey.ApsAutoIsfLastCycleHp1At)
        // This is a glucose screen only. It never authorises delivery or reserves an APS calculation.
        val age = now - gs.date
        val hpOk = matchingHp && app.aaps.core.objects.wizard.splitHpCheck(hp, hpAt, now) ==
            app.aaps.core.objects.wizard.SplitHpCheck.Allow
        val glucoseOk = app.aaps.core.objects.wizard.DelayedBolus.gateOk(
            gs.glucose, gs.delta, gs.shortAvgDelta, gs.longAvgDelta, age
        )
        val screen = when {
            !glucoseOk -> "glucose"
            !hpOk -> "prediction"
            !smb.isFinite() || smb != 0.0 -> "SMB"
            else -> "screenPassed"
        }
        aapsLogger.debug(
            LTag.APS,
            "DelayedCheckObservation screen=$screen elapsedMs=$elapsed sample=${gs.date} ageMs=${now - gs.date} " +
                "bgMgdl=${gs.glucose} deltaMgdl=${gs.delta} shortMgdl=${gs.shortAvgDelta} longMgdl=${gs.longAvgDelta} " +
                "hpMilliMmol=${if (matchingHp) hp.toString() else "unknown"} smbRequested=${smb > 0.0}"
        )
    }

    /**
     * The algorithm's profile object, built from the inputs [invoke] has gathered (2026-12-30, per explicit request).
     *
     * A function of its own only to keep [invoke] under the JVM's limit of 64 KB of bytecode for one method. [invoke]
     * is a suspend function, so the compiler turns its whole body into a single state machine method, and one more
     * field here was enough to fail the desktop build with "Method too large". Nothing about the values, their names
     * or their order changes here.
     */
    private suspend fun buildOapsProfile(
        profile: Profile,
        pump: Pump,
        inputConstraints: ConstraintObject<Double>,
        minBg: Double,
        profileTargetBg: Double,
        maxBg: Double,
        targetBg: Double,
        sens: Double,
        variableSensitivity: Double,
        smbEnabled: Boolean,
        advancedFiltering: Boolean,
        isTempTarget: Boolean,
        profilePercentage: Int
    ): OapsProfileAutoIsf = OapsProfileAutoIsf(
        dia = 0.0, // not used
        min_5m_carbimpact = 0.0, // not used
        max_iob = constraintsChecker.getMaxIOBAllowed().also { inputConstraints.copyReasons(it) }.value(),
        max_daily_basal = profile.getMaxDailyBasal(),
        max_basal = constraintsChecker.getMaxBasalAllowed(profile).also { inputConstraints.copyReasons(it) }.value(),
        min_bg = minBg,
        profile_target_bg = profileTargetBg,
        max_bg = maxBg,
        target_bg = targetBg,
        carb_ratio = profile.getIc(),
        sens = sens,
        autosens_adjust_targets = false, // not used
        max_daily_safety_multiplier = preferences.get(DoubleKey.ApsMaxDailyMultiplier),
        current_basal_safety_multiplier = preferences.get(DoubleKey.ApsMaxCurrentBasalMultiplier),
        lgsThreshold = profileUtil.convertToMgdlDetect(preferences.get(UnitDoubleKey.ApsLgsThreshold)).toInt(),
        high_temptarget_raises_sensitivity = exerciseMode || highTemptargetRaisesSensitivity, //was false,
        low_temptarget_lowers_sensitivity = preferences.get(BooleanKey.ApsAutoIsfLowTtLowersSens), // was false,
        sensitivity_raises_target = preferences.get(BooleanKey.ApsSensitivityRaisesTarget),
        resistance_lowers_target = preferences.get(BooleanKey.ApsResistanceLowersTarget),
        adv_target_adjustments = SMBDefaults.adv_target_adjustments,
        exercise_mode = SMBDefaults.exercise_mode,
        half_basal_exercise_target = preferences.get(IntKey.ApsAutoIsfHalfBasalExerciseTarget),
        maxCOB = SMBDefaults.maxCOB,
        skip_neutral_temps = pump.setNeutralTempAtFullHour(),
        remainingCarbsCap = SMBDefaults.remainingCarbsCap,
        enableUAM = constraintsChecker.isUAMEnabled().also { inputConstraints.copyReasons(it) }.value(),
        A52_risk_enable = SMBDefaults.A52_risk_enable,
        SMBInterval = preferences.get(IntKey.ApsMaxSmbFrequency),
        enableSMB_with_COB = smbEnabled && preferences.get(BooleanKey.ApsUseSmbWithCob),
        enableSMB_with_temptarget = smbEnabled && preferences.get(BooleanKey.ApsUseSmbWithLowTt),
        allowSMB_with_high_temptarget = smbEnabled && preferences.get(BooleanKey.ApsUseSmbWithHighTt),
        enableSMB_always = smbEnabled && preferences.get(BooleanKey.ApsUseSmbAlways) && advancedFiltering,
        enableSMB_after_carbs = smbEnabled && preferences.get(BooleanKey.ApsUseSmbAfterCarbs) && advancedFiltering,
        maxSMBBasalMinutes = preferences.get(IntKey.ApsMaxMinutesOfBasalToLimitSmb),
        maxUAMSMBBasalMinutes = preferences.get(IntKey.ApsUamMaxMinutesOfBasalToLimitSmb),
        bolus_increment = pump.pumpDescription.bolusStep,
        carbsReqThreshold = preferences.get(IntKey.ApsCarbsRequestThreshold),
        current_basal = ch.fromPump(activePlugin.activePump.baseBasalRate),
        temptargetSet = isTempTarget,
        autosens_max = preferences.get(DoubleKey.AutosensMax),
        out_units = if (profileFunction.getUnits() == GlucoseUnit.MMOL) "mmol/L" else "mg/dl",
        variable_sens = variableSensitivity,
        autoISF_version = autoIsfVersion,
        enable_autoISF = autoIsfWeights,
        autoISF_max = autoISF_max,
        autoISF_min = autoISF_min,
        bgAccel_ISF_weight = bgAccel_ISF_weight,
        bgBrake_ISF_weight = bgBrake_ISF_weight,
        pp_ISF_weight = pp_ISF_weight,
        lower_ISFrange_weight = lower_ISFrange_weight,
        higher_ISFrange_weight = higher_ISFrange_weight,
        dura_ISF_weight = dura_ISF_weight,
        smb_delivery_ratio = smb_delivery_ratio,
        smb_delivery_ratio_min = smb_delivery_ratio_min,
        smb_delivery_ratio_max = smb_delivery_ratio_max,
        smb_delivery_ratio_bg_range = smb_delivery_ratio_bg_range,   // in mg/dL, the value determine_varSMBratio uses
        smb_max_range_extension = smbMaxRangeExtension,
        enableSMB_EvenOn_OddOff_always = enableSMB_EvenOn_OddOff_always,
        iob_threshold_percent = iobThresholdPercent,
        profile_percentage = profilePercentage
    )

    override suspend fun invoke(initiator: String, tempBasalFallback: Boolean) = withContext(Dispatchers.Default) {
        cycleNotes.setLength(0)
        aapsLogger.debug(LTag.APS, "invoke from $initiator tempBasalFallback: $tempBasalFallback")
        lastAPSResult = null
        // 2026-11-22, per explicit request: no longer blanked here. A delayed, split or protein/fat check that ran while this
        // cycle was still working read it as missing and was dropped (Live 22 Nov 19:27, fpu1, while a slow cycle took 1.5 min).
        // The last cycle's value stays until this one writes its own; followUpInsulinCap still refuses anything over 5 min old.
        val fetchedGlucose = glucoseStatusProvider.glucoseStatusData
        // Coded automations off (master switch): no UKF1 dosing override either
        val glucoseStatus = (fetchedGlucose as? GlucoseStatusAutoIsf)
            ?.let { if (preferences.get(BooleanKey.ApsAutoIsfCodedAutomationsEnabled)) applyUkf1DosingOverride(it) else it }
            ?: fetchedGlucose
        val profile = profileFunction.getProfile()
        val pump = activePlugin.activePump
        if (profile == null) {
            rxBus.send(EventResetOpenAPSGui(rh.gs(CoreUiStrings.no_profile_set)))
            aapsLogger.debug(LTag.APS, rh.gs(CoreUiStrings.no_profile_set))
            return@withContext
        }
        if (!isEnabled()) {
            rxBus.send(EventResetOpenAPSGui(rh.gs(ApsStrings.openapsma_disabled)))
            aapsLogger.debug(LTag.APS, rh.gs(ApsStrings.openapsma_disabled))
            return@withContext
        }
        if (glucoseStatus == null) {
            rxBus.send(EventResetOpenAPSGui(rh.gs(ApsStrings.openapsma_no_glucose_data)))
            aapsLogger.debug(LTag.APS, rh.gs(ApsStrings.openapsma_no_glucose_data))
            return@withContext
        }
        logUkf1DeltaMetrics(dateUtil.now(), glucoseStatus)

        val inputConstraints = ConstraintObject(0.0, aapsLogger) // fake. only for collecting all results

        if (!hardLimits.checkHardLimits(profile.iCfg.dia, InterfacesStrings.profile_dia, hardLimits.diaRange())) return@withContext
        if (!hardLimits.checkHardLimits(
                profile.getIcTimeFromMidnight(MidnightTime.secondsFromMidnight(AppTimeZone.current())),
                InterfacesStrings.profile_carbs_ratio_value,
                hardLimits.icRange()
            )
        ) return@withContext
        if (!hardLimits.checkHardLimits(profile.getIsfMgdl("OpenAPSAutoISFPlugin"), InterfacesStrings.profile_sensitivity_value, HardLimits.LIMIT_ISF)) return@withContext
        if (!hardLimits.checkHardLimits(profile.getMaxDailyBasal(), CoreUiStrings.profile_max_daily_basal_value, 0.02, hardLimits.maxBasal())) return@withContext
        if (!hardLimits.checkHardLimits(ch.fromPump(pump.baseBasalRate), CoreUiStrings.current_basal_value, 0.01, hardLimits.maxBasal())) return@withContext

        // End of check, start gathering data

        val autoIsfMode = usingDynamicIsf()  // preferences.get(BooleanKey.ApsUseAutoIsf)
        // The switch in force: a running scene can set it, the checkbox otherwise
        val smbEnabled = smbSwitch.inForce().isOn
        val advancedFiltering = constraintsChecker.isAdvancedFilteringEnabled().also { inputConstraints.copyReasons(it) }.value()

        val now = dateUtil.now()
        storePhoneSteps(now)
        if (usesLiveSteps() && freshLiveSteps(now) == null) {
            aapsLogger.debug(LTag.APS, "Live steps missing or older than 20 minutes. Calculation skipped.")
            rxBus.send(EventResetOpenAPSGui(rh.gs(ApsStrings.live_steps_missing)))
            return@withContext
        }
        val tb = processedTbrEbData.getTempBasalIncludingConvertedExtended(now)
        val currentTemp = CurrentTemp(
            duration = tb?.plannedRemainingMinutes ?: 0,
            rate = tb?.convertedToAbsolute(now, profile) ?: 0.0,
            minutesrunning = tb?.getPassedDurationToTimeInMinutes(now)
        )
        var minBg = hardLimits.verifyHardLimits(Round.roundTo(profile.getTargetLowMgdl(), 0.1), InterfacesStrings.profile_low_target, HardLimits.LIMIT_MIN_BG)
        // The profile's own target, kept before a temp target can replace minBg below. The SMB offset band is built on it.
        val profileTargetBg = minBg
        var maxBg = hardLimits.verifyHardLimits(Round.roundTo(profile.getTargetHighMgdl(), 0.1), InterfacesStrings.profile_high_target, HardLimits.LIMIT_MAX_BG)
        var targetBg = hardLimits.verifyHardLimits(profile.getTargetMgdl(), CoreUiStrings.temp_target_value, HardLimits.LIMIT_TARGET_BG)
        var isTempTarget = false
        persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())?.takeIf { !isCodedControlTt(it) }?.let { tempTarget ->
            isTempTarget = true
            minBg = hardLimits.verifyHardLimits(tempTarget.lowTarget, CoreUiStrings.temp_target_low_target, HardLimits.LIMIT_TEMP_MIN_BG)
            maxBg = hardLimits.verifyHardLimits(tempTarget.highTarget, CoreUiStrings.temp_target_high_target, HardLimits.LIMIT_TEMP_MAX_BG)
            targetBg = hardLimits.verifyHardLimits(tempTarget.target(), CoreUiStrings.temp_target_value, HardLimits.LIMIT_TEMP_TARGET_BG)
        }

        var autosensResult = AutosensResult()
        var variableSensitivity = profile.getProfileIsfMgdl()
        val sens = profile.getIsfMgdl("OpenAPSAutoISFPlugin")
        val autoIsfFactors = AutoIsfFactors()

        if (constraintsChecker.isAutosensModeEnabled().value()) {
            val autosensData = iobCobCalculator.getLastAutosensDataWithWaitForCalculationFinish("OpenAPSAutoISFPlugin")
            if (autosensData == null) {
                rxBus.send(EventResetOpenAPSGui(rh.gs(ApsStrings.openaps_no_as_data)))
                return@withContext
            }
            autosensResult = autosensData.autosensResult
        } else autosensResult.sensResult = "autosens disabled"
        val iobArray = iobCobCalculator.calculateIobArrayForSMB(autosensResult, SMBDefaults.exercise_mode, preferences.get(IntKey.ApsAutoIsfHalfBasalExerciseTarget), isTempTarget)
        val mealData = iobCobCalculator.getMealDataWithWaitingForCalculationFinish()
        val iobData = iobArray[0]
        val hp1Now = updateHp1AndStepBrakes(now, glucoseStatus, iobData.iob, mealData.mealCOB)
        val profile_percentage = if (profile is ProfileSealed.EPS) profile.value.originalPercentage else 100
        val microBolusAllowed = constraintsChecker.isSMBModeEnabled(ConstraintObject(tempBasalFallback.not(), aapsLogger)).also { inputConstraints.copyReasons(it) }.value()

        val ukf = ukfRawNow(now)
        val liveHp2 = ukf.delta5?.let {
            hypoPrediction2Mmol(glucoseStatus.glucose, glucoseStatus.shortAvgDelta, it, iobData.iob, mealData.mealCOB)
        }
        if (autoIsfMode) {
            consoleError = mutableListOf()
            consoleLog = mutableListOf()
            walkingRiseScaleNow = if (stepBrakesOffNow) 1.0
            else walkingRiseScale(glucoseStatus.glucose, glucoseStatus.delta, glucoseStatus.shortAvgDelta, liveHp2)
            variableSensitivity = autoISF(profile, autoIsfFactors, iobData.iob, liveHp2)
        }
        updateHpBudgetFlags(now, autoIsfMode, liveHp2, glucoseStatus.glucose, glucoseStatus.delta, glucoseStatus.shortAvgDelta)
        val oapsProfile = buildOapsProfile(
            profile = profile,
            pump = pump,
            inputConstraints = inputConstraints,
            minBg = minBg,
            profileTargetBg = profileTargetBg,
            maxBg = maxBg,
            targetBg = targetBg,
            sens = sens,
            variableSensitivity = variableSensitivity,
            smbEnabled = smbEnabled,
            advancedFiltering = advancedFiltering,
            isTempTarget = isTempTarget,
            profilePercentage = profile_percentage
        )

        // Refuse to run the algorithm with degenerate ISF inputs — division by these would produce NaN/Infinity in
        // the result. carb_ratio feeds csf (sens/carb_ratio) and autosensResult.ratio becomes the non-autoISF
        // sensitivityRatio (sens = profile.sens/sensitivityRatio); a non-finite/≤0 value of any cascades to a NaN
        // carbsReq (round() crash). Mirrors the OpenAPSSMBPlugin guard.
        val invalidInputs = !oapsProfile.sens.isFinite() || oapsProfile.sens <= 0.0 ||
            !oapsProfile.carb_ratio.isFinite() || oapsProfile.carb_ratio <= 0.0 ||
            !autosensResult.ratio.isFinite() || autosensResult.ratio <= 0.0 ||
            (autoIsfMode && (!oapsProfile.variable_sens.isFinite() || oapsProfile.variable_sens <= 0.0))
        if (invalidInputs) {
            val msg = "OpenAPS AutoISF aborting: invalid ISF inputs " +
                "autoIsfMode=$autoIsfMode sens=${oapsProfile.sens} carb_ratio=${oapsProfile.carb_ratio} " +
                "autosensRatio=${autosensResult.ratio} variable_sens=${oapsProfile.variable_sens}"
            aapsLogger.error(LTag.APS, msg)
            rxBus.send(EventResetOpenAPSGui(msg))
            return@withContext
        }
        //done calculate exercise ratio
        var exerciseRatio = 1.0
        // TODO eliminate
        val target_bg = (minBg + maxBg) / 2
        if (highTemptargetRaisesSensitivity && isTempTarget && Constants.isAboveNormalTarget(target_bg)
            || oapsProfile.low_temptarget_lowers_sensitivity && isTempTarget && Constants.isBelowNormalTarget(target_bg)
        ) {
            // w/ target 100, temp target 110 = .89, 120 = 0.8, 140 = 0.67, 160 = .57, and 200 = .44
            // e.g.: Sensitivity ratio set to 0.8 based on temp target of 120; Adjusting basal from 1.65 to 1.35; ISF from 58.9 to 73.6
            //sensitivityRatio = 2/(2+(target_bg-normalTarget)/40);
            val c = (oapsProfile.half_basal_exercise_target - normalTarget).toDouble()
            if (c * (c + target_bg - normalTarget) > 0.0) {
                var sensitivityRatio = c / (c + target_bg - normalTarget)
                // limit sensitivityRatio to profile.autosens_max (1.2x by default)
                sensitivityRatio = min(sensitivityRatio, preferences.get(DoubleKey.AutosensMax))
                sensitivityRatio = round(sensitivityRatio, 2)
                exerciseRatio = sensitivityRatio
            }
        }
        var iobTH_reduction_ratio = 1.0
        var use_iobTH = false
        if (iobThresholdPercent != 100) {
            iobTH_reduction_ratio = profile_percentage / 100.0 * exerciseRatio
            use_iobTH = true
        }
        val iobTHtolerance = 130.0
        val iobTHvirtual = iobThresholdPercent * iobTHtolerance / 10000.0 * oapsProfile.max_iob * iobTH_reduction_ratio
        val loopWantedSmb = loop_smb(microBolusAllowed, oapsProfile, iobData.iob, use_iobTH, iobTHvirtual / iobTHtolerance * 100.0)
        val flatBGsDetected = bgQualityCheck.state == BgQualityCheck.State.FLAT
        val smbRatio = determine_varSMBratio(glucoseStatus.glucose.toInt(), target_bg, loopWantedSmb)

        aapsLogger.debug(LTag.APS, ">>> Invoking determine_basal AutoISF <<<")
        aapsLogger.debug(LTag.APS, "Glucose status:     $glucoseStatus")
        aapsLogger.debug(LTag.APS, "Current temp:       $currentTemp")
        aapsLogger.debug(LTag.APS, "IOB data:           ${iobArray.joinToString()}")
        aapsLogger.debug(LTag.APS, "Profile:            $oapsProfile")
        aapsLogger.debug(LTag.APS, "Autosens data:      $autosensResult")
        aapsLogger.debug(LTag.APS, "Meal data:          $mealData")
        aapsLogger.debug(LTag.APS, "MicroBolusAllowed:  $microBolusAllowed")
        aapsLogger.debug(LTag.APS, "flatBGsDetected:    $flatBGsDetected")
        aapsLogger.debug(LTag.APS, "AutoIsfMode:        $autoIsfMode")
        //aapsLogger.debug(LTag.APS, "AutoISF extras:     ${Json.encodeToString(OapsProfile.serializer(), oapsProfile)}")

        val raw5 = rawDelta5MinMgdl(now)
        val smb10 = smbSum(now, 10 * 60 * 1000L)
        val sub75Note = updateSub75Mark(runMarks, now, glucoseStatus.glucose, glucoseStatus.delta, smb10)
        if (sub75Note == "arm") aapsLogger.debug(LTag.APS, "sc7.5 cooldown armed, 10 min SMB $smb10")
        if (sub75Note == "clear") aapsLogger.debug(LTag.APS, "sc7.5 cooldown cleared")
        val uamRecent = runMarks.recent(RunMark.UAM_BST, 20, now)
        val minuteOfDay = Instant.fromEpochMilliseconds(now).toLocalDateTime(AppTimeZone.current()).let { it.hour * 60 + it.minute }
        val stepSample = if (usesLiveSteps()) freshLiveSteps(now)
        else persistenceLayer.getLastStepsCountFromTimeToTime(now - 30 * 60 * 1000L, now)
        cycleMinuteOfDay = minuteOfDay
        cycleSteps60 = stepSample?.steps60min ?: 0
        val statesOn = preferences.get(BooleanKey.AutomationStatesEnabled)
        // Master switch for the coded automations (2026-10-19, per explicit request). Off: every coded automation below is
        // skipped and the dosing extras passed to determine_basal are neutral. Kept: remote toggles, relay notes, SetRole,
        // the live MJ note, the APK install, and the alerts (hypo alarms without their state writes, UKF avg low, compression).
        val codedOn = preferences.get(BooleanKey.ApsAutoIsfCodedAutomationsEnabled)
        if (codedOn && statesOn) markSteroidsOnForCourseProfile()
        if (codedOn && nightFrSkipShouldFire(
                ready = runMarks.ready(RunMark.NIGHT_FR_SKIP, 60, now),
                profilePercent = profile_percentage,
                tempTargetSet = isTempTarget,
                boostAutomationsOn = preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled),
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                rawDelta5 = ukf.delta5 ?: -9999.0,
                iob = iobData.iob,
                smbSum10 = smb10,
                lowBgRecent = statesOn && states().inState("LowBG", "50recent"),
                mjActive = statesOn && states().inState("MJ", "MJ active"),
                steps5 = stepSample?.steps5min ?: 0,
                steps30 = stepSample?.steps30min ?: 0,
            )
        ) {
            runMarks.mark(RunMark.NIGHT_FR_SKIP, now)
            sendAutoSms("NightFrSkip: g=${decimals(glucoseStatus.glucose / 18.016, 1)} d=${decimals(glucoseStatus.delta / 18.016, 2)} iob=${decimals(iobData.iob, 2)}", noteTag = true)
            carePortalNote("NtFRSk", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "NightFrSkip marked")
        }
        if (codedOn) applyDeliveryRestore(
            now = now,
            tempTargetSet = isTempTarget,
            mealCob = mealData.mealCOB,
            iob = iobData.iob,
            maxIob = oapsProfile.max_iob,
            shortDelta = glucoseStatus.shortAvgDelta,
            glucoseMgdl = glucoseStatus.glucose,
        )
        if (codedOn) applyOldPodBoost(
            now = now,
            bg = glucoseStatus.glucose,
            delta = glucoseStatus.delta,
            maxIob = oapsProfile.max_iob,
            tempTargetSet = isTempTarget,
        )
        if (codedOn) applyPoorAbs(
            now = now,
            bg = glucoseStatus.glucose,
            delta = glucoseStatus.delta,
            shortDelta = glucoseStatus.shortAvgDelta,
            iob = iobData.iob,
            cob = mealData.mealCOB,
            targetBg = targetBg,
            profileIsfMgdl = profile.getIsfMgdlTimeFromMidnight(MidnightTime.secondsFromMidnight(now, AppTimeZone.current())),
        )
        if (applyRemoteToggles(now)) isTempTarget = false
        applyAlarmsOffReversal(now)
        maybeAutoInstallApk(now, isTempTarget)
        if (codedOn) applyVirtualPseudoWizard(
            now = now,
            bg = glucoseStatus.glucose,
            shortDelta = glucoseStatus.shortAvgDelta,
            bgAcceleration = (glucoseStatus as? GlucoseStatusAutoIsf)?.bgAcceleration ?: 0.0,
            ukfMgdl = ukf.glucose ?: 0.0,
            hp = liveHp2,
            mealCob = mealData.mealCOB,
            steps60 = stepSample?.steps60min ?: 0,
            factors = autoIsfFactors,
            profile = profile,
        )
        applyLiveMjNote(now)
        applyRelayNotes(now)
        applySetRoleDuration(now)
        applySetRoleNotes(now)
        smbBoostedThisCycle = false
        if (!codedOn) {
            mildThisCycle = false
            bg3ThisCycle = false
            mildFailsafeThisCycle = false
            riseHoldThisCycle = false
            // The hypo alerts still go out, but they write no AlarmRecent or LowBG state
            checkHypoAlarms(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                rawDelta5 = ukf.delta5 ?: -9999.0,
                iob = iobData.iob,
                cob = mealData.mealCOB,
                steps30 = stepSample?.steps30min ?: 0,
                lastBolusMin = minutesSinceLastMealEvent(now),
                markState = false,
            )
        } else markBolusBoosts(
            now = now,
            profilePercent = profile_percentage,
            tempTargetSet = isTempTarget,
            minuteOfDay = minuteOfDay,
            bg = glucoseStatus.glucose,
            delta = glucoseStatus.delta,
            shortDelta = glucoseStatus.shortAvgDelta,
            longDelta = glucoseStatus.longAvgDelta,
            rawDelta5 = ukf.delta5 ?: -9999.0,
            cob = mealData.mealCOB,
            iob = iobData.iob,
            statesOn = statesOn,
            steps5 = stepSample?.steps5min ?: 0,
            steps30 = stepSample?.steps30min ?: 0,
            ukfDelta1 = ukf.delta1 ?: -9999.0,
        )
        ukfAvg60LowAlarm(now, minuteOfDay, glucoseStatus.glucose, iobData.iob, ukf.glucose)
        compressionNotes(now, iobData.activity * variableSensitivity * 5.0)
        if (codedOn) {
            applyDeferredAlarmHypoState(now)
            oneMinuteLoopTierAReset(now)
            applyOvernightDuraRescue(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                shortDelta = glucoseStatus.shortAvgDelta,
                longDelta = glucoseStatus.longAvgDelta,
                factors = autoIsfFactors,
                smbSum30 = smbSum(now, 30 * 60 * 1000L),
                statesOn = statesOn,
            )
            applyHighNight(
                now = now,
                minuteOfDay = minuteOfDay,
                tempTargetSet = isTempTarget,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                longDelta = glucoseStatus.longAvgDelta,
                statesOn = statesOn,
            )
            applyBasalUp(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                profilePercent = profile_percentage,
                statesOn = statesOn,
                shortDelta = glucoseStatus.shortAvgDelta,
                tempTargetSet = isTempTarget,
                hp1 = hp1Now,
            )
            applyPersistentRise(
                now = now,
                minuteOfDay = minuteOfDay,
                delta = glucoseStatus.delta,
                bg = glucoseStatus.glucose,
                tempTargetSet = isTempTarget,
                statesOn = statesOn,
                steps5 = stepSample?.steps5min ?: 0,
                steps30 = stepSample?.steps30min ?: 0,
            )
            applyHighBrakes(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                longDelta = glucoseStatus.longAvgDelta,
                ukfDelta5 = ukf.delta5,
                ukfDelta15 = ukf.delta15,
                factors = autoIsfFactors,
                iob = iobData.iob,
                cob = mealData.mealCOB,
                rawDelta5 = raw5,
                statesOn = statesOn,
            )
            applyHigh6(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                longDelta = glucoseStatus.longAvgDelta,
                profilePercent = profile_percentage,
                cob = mealData.mealCOB,
                statesOn = statesOn,
            )
            applyPodBoosts(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                profilePercent = profile_percentage,
                cob = mealData.mealCOB,
                iob = iobData.iob,
                statesOn = statesOn,
                livePump = activePlugin.activePump !is VirtualPump,
            )
            exportSettingsAfterNewPod(now, statesOn)
            revertRaisedWeights(
                now = now,
                bg = glucoseStatus.glucose,
                steps5 = stepSample?.steps5min ?: 0,
                steps30 = stepSample?.steps30min ?: 0,
            )
            revertRaisedDose(
                now = now,
                bg = glucoseStatus.glucose,
                profilePercent = profile_percentage,
                steps5 = stepSample?.steps5min ?: 0,
                steps30 = stepSample?.steps30min ?: 0,
            )
            val activityTtNow = persistenceLayer.getTemporaryTargetActiveAt(now)
            applyActivityProf50(
                now = now,
                profilePercent = profile_percentage,
                profileIsBolus = statesOn && states().inState("Profile", "Bolus"),
                tt = activityTtNow,
                bg = glucoseStatus.glucose,
            )
            applyActivityOff(
                now = now,
                profilePercent = profile_percentage,
                tt = activityTtNow,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
            )
            applyHypo50(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                longDelta = glucoseStatus.longAvgDelta,
                profilePercent = profile_percentage,
                cob = mealData.mealCOB,
                iob = iobData.iob,
                statesOn = statesOn,
                steps30 = stepSample?.steps30min ?: 0,
                steps60 = stepSample?.steps60min ?: 0,
                livePump = activePlugin.activePump !is VirtualPump,
            )
            applyMjCycle(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                profilePercent = profile_percentage,
                cob = mealData.mealCOB,
                iob = iobData.iob,
                statesOn = statesOn,
                steps60 = stepSample?.steps60min ?: 0,
                steps180 = stepSample?.steps180min ?: 0,
            )
            applyRescue(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                longDelta = glucoseStatus.longAvgDelta,
                profilePercent = profile_percentage,
                cob = mealData.mealCOB,
                iob = iobData.iob,
                maxIob = oapsProfile.max_iob,
                targetBg = targetBg,
                statesOn = statesOn,
            )
            applyProfileBatch(now = now, bg = glucoseStatus.glucose, delta = glucoseStatus.delta, shortDelta = glucoseStatus.shortAvgDelta)
            applyTtExits(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                longDelta = glucoseStatus.longAvgDelta,
                profilePercent = profile_percentage,
                cob = mealData.mealCOB,
                iob = iobData.iob,
                statesOn = statesOn,
            )
            applyEvening(
                now = now,
                minuteOfDay = minuteOfDay,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
                longDelta = glucoseStatus.longAvgDelta,
                profilePercent = profile_percentage,
                cob = mealData.mealCOB,
                iob = iobData.iob,
                maxIob = oapsProfile.max_iob,
                iobReduction = profile_percentage / 100.0 * exerciseRatio,
                statesOn = statesOn,
                steps60 = stepSample?.steps60min ?: 0,
                steps180 = stepSample?.steps180min ?: 0,
            )
            applyTodOffsetsZero(
                now = now,
                bg = glucoseStatus.glucose,
                shortDelta = glucoseStatus.shortAvgDelta,
                rawDelta5 = ukf.delta5,
                cob = mealData.mealCOB,
                iob = iobData.iob,
                statesOn = statesOn,
                steps60 = stepSample?.steps60min ?: 0,
            )
            applySensorNotes(
                now = now,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                shortDelta = glucoseStatus.shortAvgDelta,
            )
            applyStepsSteroidsOff(
                now = now,
                bg = glucoseStatus.glucose,
                delta = glucoseStatus.delta,
                cob = mealData.mealCOB,
                iob = iobData.iob,
                steps60 = stepSample?.steps60min ?: 0,
                statesOn = statesOn,
            )
        }
        val activeTt = persistenceLayer.getTemporaryTargetActiveAt(now)?.lowTarget
        val hiBrkQuiet = hiBrkQuietUamBlock(
            ttMgdl = activeTt,
            highBrakeRecent = runMarks.recent(RunMark.HIGH_DAYTIME_BRAKE, 6, now) ||
                runMarks.recent(RunMark.HIGH_EVE_NIGHT_BRAKE, 6, now),
            bg = glucoseStatus.glucose,
            shortDelta = glucoseStatus.shortAvgDelta,
            ukfDelta15 = ukf.delta15,
        )
        if (hiBrkQuiet && (mildThisCycle || bg3ThisCycle) && runMarks.ready(RunMark.UAM_BOOST_HI_BRK_BLOCK, 15, now)) {
            carePortalNote("UamBlk")
            runMarks.mark(RunMark.UAM_BOOST_HI_BRK_BLOCK, now)
            aapsLogger.debug(LTag.APS, "UAM boost suppressed under a quiet high brake")
        }
        // 2026-10-18: the activity factor for the Tier 3 UAM boost (scale) and its pseudo-wizard FPU. 0 turns the boost off.
        val tier3Activity = tier3ActivityFactor(now, iobArray[0].iob, oapsProfile.max_iob)
        updateSmbGuards(autoIsfMode, autoIsfFactors, glucoseStatus.glucose, glucoseStatus.delta, glucoseStatus.shortAvgDelta, iobArray[0].iob, mealData.mealCOB, now)
        determineBasalAutoISF.determine_basal(
            glucose_status = glucoseStatus,
            currenttemp = currentTemp,
            iob_data_array = iobArray,
            profile = oapsProfile,
            autosens_data = autosensResult,
            meal_data = mealData,
            microBolusAllowed = microBolusAllowed,
            currentTime = now,
            flatBGsDetected = flatBGsDetected,
            autoIsfMode = autoIsfMode,
            loop_wanted_smb = loopWantedSmb,
            profile_percentage = profile_percentage,
            smb_ratio = smbRatio,
            smb_max_range_extension = smbMaxRangeExtension,
            iob_threshold_percent = iobThresholdPercent,
            auto_isf_consoleError = consoleError,
            auto_isf_consoleLog = consoleLog,
            fastRiseSettingOn = codedOn && preferences.get(BooleanKey.ApsAutoIsfFastRiseEnabled),
            libreActive = libreActive(now),
            rawDelta5Mgdl = ukf.delta5 ?: 0.0,
            aapsDelta1Mgdl = aapsDelta1MinMgdl(now) ?: 0.0,
            hour = Instant.fromEpochMilliseconds(now).toLocalDateTime(AppTimeZone.current()).hour,
            todOffsetMgdl = if (!codedOn) 0.0 else todOffsetHeldAt0(
                todOffsetMmol(
                    hour = Instant.fromEpochMilliseconds(now).toLocalDateTime(AppTimeZone.current()).hour,
                    offset0002 = preferences.get(DoubleKey.ApsAutoIsfTodOffset0002),
                    offset0204 = preferences.get(DoubleKey.ApsAutoIsfTodOffset0204),
                    offset0406 = preferences.get(DoubleKey.ApsAutoIsfTodOffset0406),
                    offset0609 = preferences.get(DoubleKey.ApsAutoIsfTodOffset0609),
                    offset0912 = preferences.get(DoubleKey.ApsAutoIsfTodOffset0912),
                    offset1218 = preferences.get(DoubleKey.ApsAutoIsfTodOffset1218),
                    offset1822 = preferences.get(DoubleKey.ApsAutoIsfTodOffset1822),
                    offset2200 = preferences.get(DoubleKey.ApsAutoIsfTodOffset2200),
                )
            ) * 18.0,
            lastAlarmHypoAt = preferences.get(LongNonKey.ApsAutoIsfLastAlarmHypoAt),
            lowReboundGuardEnabled = codedOn && preferences.get(BooleanKey.ApsAutoIsfLowReboundGuardEnabled),
            steps60 = steps60(now),
            iobThUser = iobThresholdPercent,
            bgAcceleration = (glucoseStatus as? GlucoseStatusAutoIsf)?.bgAcceleration ?: 0.0,
            immediateRawDelta5Mgdl = raw5 ?: 9999.0,
            rawDelta15Mgdl = rawDelta15MinMgdl(now) ?: 9999.0,
            steps30 = steps30(now),
            steps180 = steps180(now),
            smbSum10Min = smb10,
            smbSum30Min = smbSum(now, 30 * 60 * 1000L),
            tddFactor = if (!codedOn) 1.0 else tddFactorValue(
                enabled = preferences.get(BooleanKey.ApsAutoIsfTddFactor),
                fallback = preferences.get(DoubleKey.ApsAutoIsfTddFactorFallback),
                tddRatio = tddRatioForFactor(),
            ),
            steps5 = steps5(now),
            steps15 = steps15(now),
            hypoPrediction2 = raw5?.let {
                hypoPrediction2Mmol(glucoseStatus.glucose, glucoseStatus.shortAvgDelta, it, iobData.iob, mealData.mealCOB)
            },
            smbBoostRecent = codedOn && smbBoostRecentNow(
                bolusGiven = runMarks.recent(RunMark.BOLUS_GIVEN, 30, now),
                bolusGivenMild = runMarks.recent(RunMark.BOLUS_GIVEN_MILD, 30, now),
                bolusGivenBg3 = runMarks.recent(RunMark.BOLUS_GIVEN_BG3, 30, now),
                uamBoost = uamRecent,
                cob = mealData.mealCOB,
                rawDelta5 = ukf.delta5,
                longAvgDelta = glucoseStatus.longAvgDelta,
            ),
            nightFrSkipActive = codedOn && runMarks.recent(RunMark.NIGHT_FR_SKIP, 2, now),
            uamBoostRecent = codedOn && uamRecent,
            uamBstMinutesAgo = if (codedOn) runMarks.minutesAgo(RunMark.UAM_BST, now) ?: Int.MAX_VALUE else Int.MAX_VALUE,
            sub75Cooldown = codedOn && runMarks.recent(RunMark.SUB75, 10, now),
            smbIntervalSec = smbInterval5Sec(now),
            smbStackStart = if (codedOn) preferences.get(LongNonKey.ApsAutoIsfSmbStackStart) else 0L,
            // 2026-10-08, per explicit request: MildOffsetZero is switched off. BMild and Tier 3 respect the SMB offset numbers like every
            // other SMB. The flag is still written and cleared by its timer, but no longer read here.
            mildOffsetZero = false,
            smbOffsetOverrideMmol = if (codedOn && preferences.get(BooleanKey.ApsAutoIsfSmbOffsetOverrideEnabled))
                preferences.get(DoubleKey.ApsAutoIsfSmbOffsetOverride) else null,
            mildThisCycle = mildThisCycle,
            bg3ThisCycle = bg3ThisCycle,
            hiBrkQuietUamBlock = codedOn && hiBrkQuiet,
            riseHold = riseHoldThisCycle,
            mildFailsafeThisCycle = mildFailsafeThisCycle,
            uamBoostEnabled = codedOn && preferences.get(BooleanKey.ApsAutoIsfUamBoostEnabled) && tier3Activity > 0.0,
            uamBoostUnrestricted = preferences.get(BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled),
            uamBoostMaxBolus = preferences.get(DoubleKey.ApsAutoIsfUamBoostMaxBolus),
            uamBoostMaxIobPercent = preferences.get(IntKey.ApsAutoIsfUamBoostMaxIobPercent).toDouble(),
            uamBoostScale = preferences.get(DoubleKey.ApsAutoIsfUamBoostScale) * tier3Activity,
            // 2026-12-17, per explicit request: very fast carbs picked in the calculator hold the UAM boost off for an hour.
            fastCarbsRecent = codedOn && fastCarbsRecent(now),
            daytimeGateBypass = codedOn && (newPodHighBypass(now, glucoseStatus.glucose) || runMarks.recent(RunMark.USUAL2, 90, now)),
            recentLowBg = recentLowBgMgdl(now),
            hp1OverrideEnabled = preferences.get(BooleanKey.ApsAutoIsfHp1OverrideEnabled),
            hp1Mmol = hp1Now?.takeIf { it.isFinite() },
            hp1Override2hU = hp1OverrideUsedU(preferences.get(StringNonKey.ApsAutoIsfHp1OverrideLog), now),
            hp1LowBg50Recent = statesOn && states().inState("LowBG", "50recent"),
        ).also {
            appendStepLines(it.reason, now)
            val iobThEffective = if (autoIsfFactors.recorded && use_iobTH) iobTHvirtual / iobTHtolerance * 100.0
            else if (autoIsfFactors.recorded) oapsProfile.max_iob
            else 0.0
            // 2026-12-06, per explicit request: the running profile and its tier, kept with the loop row and sent to clients
            val profileTier = if (autoIsfFactors.recorded) profileTierText() else ""
            if (autoIsfFactors.recorded) {
                attachAutoIsfForNightscout(
                    rt = it,
                    factors = autoIsfFactors,
                    ukfRawMgdl = ukf.glucose ?: 0.0,
                    iobThEffective = iobThEffective,
                    targetMgdl = oapsProfile.target_bg,
                    uamCarbImpact = determineBasalAutoISF.uamCarbImpactToStore,
                    smbDeliveryRatio = smb_delivery_ratio,
                    acceIsfWeight = bgAccel_ISF_weight,
                    ppIsfWeight = pp_ISF_weight,
                    fslCalSlope = preferences.get(DoubleKey.FslCalSlope),
                    cob = mealData.mealCOB,
                    basal = currentTemp.rate,
                    profile = oapsProfile,
                    profilePercentage = profile_percentage,
                    profileTier = profileTier,
                )
            }
            determineBasalAutoISF.smbStackStartToStore?.let { start ->
                preferences.put(LongNonKey.ApsAutoIsfSmbStackStart, start)
            }
            if (determineBasalAutoISF.uamBoostFiredThisCycle) {
                runMarks.mark(RunMark.UAM_BST, now)
                // 2026-11-19, per explicit request: the same "UamBst" note the 3426 loop phone writes, so the graphs can show the
                // Tier 3 dose's value in the bottom row (BgGraphCompose, tier3Values) on this phone and its clients.
                carePortalNote(RunMark.UAM_BST)
            }
            determineBasalAutoISF.hp1OverrideDoseToStore?.let { dose ->
                preferences.put(
                    StringNonKey.ApsAutoIsfHp1OverrideLog,
                    hp1OverrideLogWith(preferences.get(StringNonKey.ApsAutoIsfHp1OverrideLog), now, dose)
                )
                if (runMarks.ready(RunMark.HP1_OVERRIDE_NOTE, 30, now)) {
                    carePortalNote("HP1ov")
                    runMarks.mark(RunMark.HP1_OVERRIDE_NOTE, now)
                }
            }
            val determineBasalResult = apsResultProvider().with(it)
            // Preserve input data
            determineBasalResult.inputConstraints = inputConstraints
            determineBasalResult.autosensResult = autosensResult
            determineBasalResult.iobData = iobArray
            determineBasalResult.glucoseStatus = glucoseStatus
            determineBasalResult.currentTemp = currentTemp
            determineBasalResult.oapsProfileAutoIsf = oapsProfile
            determineBasalResult.mealData = mealData
            lastAPSResult = determineBasalResult
            logDelayedCheckInputs(fetchedGlucose ?: glucoseStatus, determineBasalResult.smb)
            val followUpReq = it.insulinReq
            if (followUpReq != null && followUpReq.isFinite()) {
                preferences.put(LongNonKey.ApsAutoIsfFollowUpInsulinReqMilliU, followUpRequirementMilliU(followUpReq, determineBasalResult.smb))
                preferences.put(LongNonKey.ApsAutoIsfFollowUpInsulinReqAt, now)
            }
            lastAPSRun = now
            lastCycleSmb = determineBasalResult.smb
            lastCycleSmbAt = now
            lastCycleInsulinReq = it.insulinReq
            // Moved to its own function on 2026-12-07: this loop body went over the JVM's 64 KB method size limit (Android and desktop)
            saveUamTier3PseudoWizard(now, determineBasalResult.smb, glucoseStatus.glucose, profile, tier3Activity, iobArray[0].iob)
            if (autoIsfFactors.recorded) {
                saveLoopRow(now, autoIsfFactors, iobData.iob, determineBasalResult.smb, ukf.glucose ?: 0.0, iobThEffective,
                    oapsProfile.target_bg, mealData.mealCOB, currentTemp.rate, profileTier)
            }
            aapsLogger.debug(LTag.APS, "Result: $it")
            rxBus.send(EventAPSCalculationFinished())
        }

        rxBus.send(EventOpenAPSUpdateGui())
    }

    /** The UAM Tier 3 pseudo-wizard entry and its FPU series (moved out of [invoke] on 2026-12-07, method size limit). */
    private suspend fun saveUamTier3PseudoWizard(now: Long, smbDelivered: Double, glucoseMgdl: Double, profile: Profile, tier3Activity: Double, iob: Double) {
        // 2026-10-16, per explicit request: full AAPS on the Virtual pump only. On 16 Oct the 3426 one ran on Live (a real pump).
        // 2026-12-20, per explicit request: on the real pump as well, and only for a boost of at least
        // UAM_BOOST_FPU_MAX_IOB_SHARE of max IOB, so the size that starts a series follows that setting instead of a fixed
        // number of units. On 20 Dec both boosts (1.4 U at 09:38 and 1.75 U at 14:36, max IOB about 9.3) were over that line.
        val boostFpuFloor = UAM_BOOST_FPU_MAX_IOB_SHARE * constraintsChecker.getMaxIOBAllowed().value()
        if (determineBasalAutoISF.uamBoostFiredThisCycle && boostFpuFloor > 0.0 && smbDelivered >= boostFpuFloor && !config.AAPSCLIENT) {
            // 2026-12-25, per explicit request: the series is sized here, before the calc row, so the row can say how much
            // insulin it adds. The grams are scaled by the activity factor (0.5 while walking), and the row used to print the
            // unscaled 10 and 15 whatever the series really was.
            val fatGrams = (UAM_TIER3_PLACEHOLDER_FAT_G * tier3Activity).roundToInt()
            val proteinGrams = (UAM_TIER3_PLACEHOLDER_PROTEIN_G * tier3Activity).roundToInt()
            val fpuPlan = warsawFpuPlan(proteinGrams, fatGrams, profile.getIc())
            val calc = uamTier3PseudoWizardEntry(
                timestamp = now,
                smbDelivered = smbDelivered,
                glucoseMgdl = glucoseMgdl,
                targetLowMgdl = profile.getTargetLowMgdl(),
                targetHighMgdl = profile.getTargetHighMgdl(),
                isfMgdl = profile.getIsfMgdl("UamTier3PseudoWizard"),
                ic = profile.getIc(),
                profileName = profileFunction.getProfileName(),
                minUnits = boostFpuFloor,
                fatGrams = fatGrams,
                proteinGrams = proteinGrams,
                plan = fpuPlan,
            )
            if (calc != null) {
                try {
                    persistenceLayer.insertOrUpdateBolusCalculatorResult(calc)
                } catch (error: Exception) {
                    aapsLogger.error(LTag.APS, "Failed to save UAM Tier 3 pseudo-wizard calc", error)
                }
                // 2026-10-16, per explicit request: its fat and protein are really scheduled as a Warsaw FPU series, through
                // the same scheduler as a confirmed wizard: it cancels a series still waiting from an earlier wizard, and a
                // later wizard cancels it. Each dose keeps its BG and insulinReq checks. The 10 g carbs stay calc-only.
                // 2026-10-18: scaled by the activity factor (0.5 while walking). At 0 the boost was off, so this is not reached.
                // 2026-12-20, per explicit request: the series starts an hour after the boost, not the usual half. A boost
                // fires on a fast rise, so after 30 minutes the first part would be judged on the rise that caused the boost;
                // after an hour the boost's own effect is in the readings the checks read.
                scheduleTier3Fpu(fpuPlan, iob)
            }
        }
    }

    /** Stores this loop's AutoISF row (moved out of [invoke] on 2026-12-07, method size limit). */
    private suspend fun saveLoopRow(
        now: Long, factors: AutoIsfFactors, iob: Double, smbDelivered: Double, ukfRawBgl: Double, iobThEffective: Double,
        targetMgdl: Double, cob: Double, basal: Double, profileTier: String,
    ) {
        persistenceLayer.insertAutoIsfValue(
            AIV(
                timestamp = now,
                acceIsf = factors.acceIsf,
                bgIsf = factors.bgIsf,
                ppIsf = factors.ppIsf,
                duraIsf = factors.duraIsf,
                finalIsf = factors.finalIsf,
                glucose = factors.glucose,
                delta = factors.delta,
                shortAvgDelta = factors.shortAvgDelta,
                longAvgDelta = factors.longAvgDelta,
                bgAcceleration = factors.bgAcceleration,
                iob = iob,
                smbDelivered = smbDelivered,
                ukfRawBgl = ukfRawBgl,
                iobThEffective = iobThEffective,
                targetMgdl = targetMgdl,
                uamCarbImpact = determineBasalAutoISF.uamCarbImpactToStore,
                smbDeliveryRatio = smb_delivery_ratio,
                acceIsfWeight = bgAccel_ISF_weight,
                ppIsfWeight = pp_ISF_weight,
                fslCalSlope = preferences.get(DoubleKey.FslCalSlope),
                cob = cob,
                basal = basal,
                note = cycleNotes.toString().take(80),
                profileTier = profileTier,
            )
        )
    }

    override fun getGlucoseStatusData(allowOldData: Boolean): GlucoseStatus? = glucoseStatusCalculatorAutoIsf.getGlucoseStatusData(allowOldData)

    override fun isSuperBolusEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        value.set(false)
        return value
    }

    override suspend fun applyMaxIOBConstraints(maxIob: Constraint<Double>): Constraint<Double> {
        if (isEnabled()) {
            val maxIobPref = preferences.get(DoubleKey.ApsSmbMaxIob)
            maxIob.setIfSmaller(maxIobPref, rh.gs(ApsStrings.limiting_iob, maxIobPref, rh.gs(ApsStrings.maxvalueinpreferences)), this)
            maxIob.setIfSmaller(hardLimits.maxIobSMB(), rh.gs(ApsStrings.limiting_iob, hardLimits.maxIobSMB(), rh.gs(ApsStrings.hardlimit)), this)
        }
        return maxIob
    }

    override fun applyBasalConstraints(absoluteRate: Constraint<Double>, profile: Profile): Constraint<Double> {
        if (isEnabled()) {
            var maxBasal = preferences.get(DoubleKey.ApsMaxBasal)
            if (maxBasal < profile.getMaxDailyBasal()) {
                maxBasal = profile.getMaxDailyBasal()
                absoluteRate.addReason(rh.gs(ApsStrings.increasing_max_basal), this)
            }
            absoluteRate.setIfSmaller(maxBasal, rh.gs(CoreUiStrings.limitingbasalratio, maxBasal, rh.gs(ApsStrings.maxvalueinpreferences)), this)

            // Check percentRate but absolute rate too, because we know real current basal in pump
            val maxBasalMultiplier = preferences.get(DoubleKey.ApsMaxCurrentBasalMultiplier)
            val maxFromBasalMultiplier = floor(maxBasalMultiplier * profile.getBasal() * 100) / 100
            absoluteRate.setIfSmaller(
                maxFromBasalMultiplier,
                rh.gs(CoreUiStrings.limitingbasalratio, maxFromBasalMultiplier, rh.gs(ApsStrings.max_basal_multiplier)),
                this
            )
            val maxBasalFromDaily = preferences.get(DoubleKey.ApsMaxDailyMultiplier)
            val maxFromDaily = floor(profile.getMaxDailyBasal() * maxBasalFromDaily * 100) / 100
            absoluteRate.setIfSmaller(maxFromDaily, rh.gs(CoreUiStrings.limitingbasalratio, maxFromDaily, rh.gs(ApsStrings.max_daily_basal_multiplier)), this)
        }
        return absoluteRate
    }

    override suspend fun isSMBModeEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        val smb = smbSwitch.inForce()
        if (!smb.isOn) value.set(false, smbOffReason(smb, rh), this)
        return value
    }

    override fun isUAMEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        val enabled = preferences.get(BooleanKey.ApsUseUam)
        if (!enabled) value.set(false, rh.gs(ApsStrings.uam_disabled_in_preferences), this)
        return value
    }

    override fun isAutosensModeEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        val enabled = preferences.get(BooleanKey.ApsUseAutosens)
        if (!enabled) value.set(false, rh.gs(ApsStrings.autosens_disabled_in_preferences), this)
        return value
    }

    // Rounds value to 'digits' decimal places
    // different for negative numbers fun round(value: Double, digits: Int): Double = BigDecimal(value).setScale(digits, RoundingMode.HALF_EVEN).toDouble()
    fun round(value: Double, digits: Int): Double {
        // Pass NaN AND ±Infinity through untouched - Math.round saturates at Long.MAX_VALUE, which would
        // turn an infinite value into a normal looking number and hide it from the invalidInputs check.
        if (!value.isFinite()) return value
        val scale = 10.0.pow(digits.toDouble())
        return (value * scale).roundToLong() / scale
    }

    fun convert_bg(value: Double): String =
        profileUtil.fromMgdlToStringInUnits(value).replace("-0.0", "0.0")

    fun convert_bg_to_units(value: Double, profile: OapsProfileAutoIsf): Double =
        if (profile.out_units == "mmol/L") value * Constants.MGDL_TO_MMOLL else value

    suspend fun autoISF(profile: Profile, factors: AutoIsfFactors? = null, iob: Double = 0.0, hpMmol: Double? = null): Double {
        stepInsulinMultiplier = 1.0
        val sens = profile.getProfileIsfMgdl()
        val glucose_status = applyUkf1DosingOverride(glucoseStatusCalculatorAutoIsf.getGlucoseStatusData(allowOldData = false))

        val high_temptarget_raises_sensitivity = exerciseMode || highTemptargetRaisesSensitivity
        var target_bg = hardLimits.verifyHardLimits(profile.getTargetMgdl(), CoreUiStrings.temp_target_value, HardLimits.LIMIT_TARGET_BG)
        var isTempTarget = false
        persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())?.takeIf { !isCodedControlTt(it) }?.let { tempTarget ->
            isTempTarget = true
            target_bg = hardLimits.verifyHardLimits(tempTarget.target(), CoreUiStrings.temp_target_value, HardLimits.LIMIT_TEMP_TARGET_BG)
        }
        var sensitivityRatio: Double
        var origin_sens = ""
        val low_temptarget_lowers_sensitivity = preferences.get(BooleanKey.ApsAutoIsfLowTtLowersSens)
        val exerciseModeActive = high_temptarget_raises_sensitivity && isTempTarget && Constants.isAboveNormalTarget(target_bg)
        val resistanceModeActive = low_temptarget_lowers_sensitivity && isTempTarget && Constants.isBelowNormalTarget(target_bg)
        var tempTargetRatio = 1.0
        if (exerciseModeActive || resistanceModeActive) {
            // w/ target 100, temp target 110 = .89, 120 = 0.8, 140 = 0.67, 160 = .57, and 200 = .44
            // e.g.: Sensitivity ratio set to 0.8 based on temp target of 120; Adjusting basal from 1.65 to 1.35; ISF from 58.9 to 73.6
            val halfBasalTarget = preferences.get(IntKey.ApsAutoIsfHalfBasalExerciseTarget)
            val c = (halfBasalTarget - normalTarget).toDouble()
            if (c * (c + target_bg - normalTarget) <= 0.0) {
                tempTargetRatio = preferences.get(DoubleKey.AutosensMax)
            } else {
                tempTargetRatio = c / (c + target_bg - normalTarget)
                tempTargetRatio = min(tempTargetRatio, preferences.get(DoubleKey.AutosensMax))
                tempTargetRatio = round(tempTargetRatio, 2)
                origin_sens = " from low TT modifier"
            }
        }
        val nowMs = dateUtil.now()
        // Activity uses fresh imported steps only; missing data stays neutral.
        val stepSample = freshLiveSteps(nowMs)
        val startedAt = if (processStartedAtMs == 0L) nowMs else processStartedAtMs
        val activityRatioRaw = if (glucose_status == null) 1.0 else activitySensitivityRatio(
            enabled = preferences.get(BooleanKey.ApsActivityDetection),
            tempTargetSet = isTempTarget,
            stepsKnown = stepSample != null,
            steps5 = stepSample?.steps5min ?: 0,
            // Bins from either source (StepBins.kt)
            steps10 = stepSample?.let { steps10Bin(it) } ?: 0,
            steps15 = stepSample?.let { steps15Bin(it) } ?: 0,
            steps30 = stepSample?.steps30min ?: 0,
            steps60 = stepSample?.steps60min ?: 0,
            hour = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(AppTimeZone.current()).hour,
            bg = glucose_status.glucose,
            targetBg = target_bg,
            shortDelta = glucose_status.shortAvgDelta,
            minutesSinceStart = (nowMs - startedAt) / 60_000L,
            sleeping = preferences.get(BooleanKey.AutomationStatesEnabled) &&
                states().inState("Sleeping", "True"),
            sleepStateExists = states().hasStateValues("Sleeping"),
            ignoreInactivityOvernight = preferences.get(BooleanKey.ApsIgnoreInactivityOvernight),
            idleStartHour = preferences.get(IntKey.ApsActivityIdleStart),
            idleEndHour = preferences.get(IntKey.ApsActivityIdleEnd),
            activityScale = preferences.get(DoubleKey.ApsActivityScaleFactor),
            inactivityScale = preferences.get(DoubleKey.ApsInactivityScaleFactor),
        )
        // StepBrakesOff (2026-11-25): a walking ratio (below 1) is a brake; an inactivity ratio (above 1) is not, so it stays.
        val activityRatio = if (stepBrakesOffNow && activityRatioRaw < 1.0) 1.0 else activityRatioRaw
        val autosensOn = constraintsChecker.isAutosensModeEnabled().value()
        var autosensRatio = 1.0
        if (autosensOn) {
            iobCobCalculator.getLastAutosensDataWithWaitForCalculationFinish("OpenAPSAutoISFPlugin")?.also {
                autosensRatio = it.autosensResult.ratio
            }
        }
        val tddRatio = if (autosensOn) null else tddRatioForFactor()
        sensitivityRatio = loopSensitivityRatio(
            tempTargetActive = exerciseModeActive || resistanceModeActive,
            tempTargetRatio = tempTargetRatio,
            activityRatio = activityRatio,
            autosensOn = autosensOn,
            autosensRatio = autosensRatio,
            tddSensitivityOn = preferences.get(BooleanKey.ApsAutoIsfTddSensitivity),
            tddRatio = tddRatio,
        )
        // Steps arrow: the same ratio without a walking activity ratio. Insulin follows the ratio (ISF is divided by it).
        val sensitivityRatioNoSteps = if (activityRatio >= 1.0) sensitivityRatio else loopSensitivityRatio(
            tempTargetActive = exerciseModeActive || resistanceModeActive,
            tempTargetRatio = tempTargetRatio,
            activityRatio = 1.0,
            autosensOn = autosensOn,
            autosensRatio = autosensRatio,
            tddSensitivityOn = preferences.get(BooleanKey.ApsAutoIsfTddSensitivity),
            tddRatio = tddRatio,
        )
        if (sensitivityRatio > 0.0) stepInsulinMultiplier = sensitivityRatioNoSteps / sensitivityRatio
        if (!usingDynamicIsf() || !autoIsfWeights || glucose_status == null) {
            consoleError.add("autoISF weights disabled in Preferences")
            consoleError.add("----------------------------------")
            consoleError.add("end AutoISF")
            consoleError.add("----------------------------------")
            return round(sens / sensitivityRatio, 1)
        }
        val autosensResult = AutosensResult()

        if (constraintsChecker.isAutosensModeEnabled().value()) {
            val autosensData = iobCobCalculator.getLastAutosensDataWithWaitForCalculationFinish("OpenAPSAutoISFPlugin")
            if (autosensData == null) {
                rxBus.send(EventResetOpenAPSGui(rh.gs(ApsStrings.openaps_no_as_data)))
                return sens
            }
            autosensData.autosensResult
        } else autosensResult.sensResult = "autosens disabled"

        val dura05: Double = glucose_status.duraISFminutes
        val avg05: Double = glucose_status.duraISFaverage
        val maxISFReduction: Double = autoISF_max
        var sens_modified = false
        var pp_ISF = 1.0
        var acce_ISF = 1.0
        var acce_weight = 1.0
        val bg_off = target_bg + 10.0 - glucose_status.glucose                      // move from central BG=100 to target+10 as virtual BG'=100

        // calculate acce_ISF from bg acceleration and adapt ISF accordingly
        val fit_corr: Double = glucose_status.corrSqu
        val bg_acce: Double = glucose_status.bgAcceleration
        consoleError.add("Parabola fit results were acceleration:${round(bg_acce, 2)}, correlation:$fit_corr, duration:${glucose_status.parabolaMinutes}m")
        if (glucose_status.a2 != 0.0 && fit_corr >= 0.9) {
            var minmax_delta: Double = -glucose_status.a1 / 2 / glucose_status.a2 * 5      // back from 5min block to 1 min
            val minmax_value: Double = round(glucose_status.a0 - minmax_delta * minmax_delta / 25 * glucose_status.a2, 1)
            minmax_delta = round(minmax_delta, 1)
            if (minmax_delta > 0 && bg_acce < 0) {
                consoleError.add("Parabolic fit extrapolates a maximum of ${convert_bg(minmax_value)} in about $minmax_delta minutes")
            } else if (minmax_delta > 0 && bg_acce > 0.0) {

                consoleError.add("Parabolic fit extrapolates a minimum of ${convert_bg(minmax_value)} in about $minmax_delta minutes")
                if (minmax_delta <= 30 && minmax_value < target_bg) {   // start braking
                    acce_weight = -bgBrake_ISF_weight
                    consoleError.add("extrapolation below target soon: use bgBrake_ISF_weight instead")
                }
            }
        }
        if (fit_corr < 0.9) {
            consoleError.add("acce_ISF adaptation by-passed as correlation ${round(fit_corr, 3)} is too low")
        } else {
            val fit_share = 10 * (fit_corr - 0.9)                            // 0 at correlation 0.9, 1 at 1.00
            var cap_weight = 1.0                                             // full contribution above target
            if (acce_weight == 1.0 && glucose_status.glucose < target_bg) {  // below target acce goes towards target
                if (bg_acce > 0) {
                    if (bg_acce > 1) {
                        cap_weight = 0.5
                    }            // halve the effect below target
                    acce_weight = bgBrake_ISF_weight
                } else if (bg_acce < 0) {
                    acce_weight = bgAccel_ISF_weight
                }
            } else if (acce_weight == 1.0) {                                 // above target acce goes away from target
                if (bg_acce < 0.0) {
                    acce_weight = bgBrake_ISF_weight
                } else if (bg_acce > 0.0) {
                    acce_weight = bgAccel_ISF_weight
                }
            }
            acce_ISF = 1.0 + bg_acce * cap_weight * acce_weight * fit_share
            // 2026-12-12, per explicit request: acce_ISF never goes below ACCE_ISF_MIN. 12 Dec 09:25-09:30 Live: BG dipped
            // from 8.15 to 7.67, the 1-min fit gave bg_acce -6.4 to -8.3 and acce_ISF went to -0.47 / -0.72. Only autoISF_min
            // (0.3) stopped it, the ISF went to 15.7 mmol/U and the forecast crashed to zero temps while BG stayed at 7.7-8.0.
            if (acce_ISF < ACCE_ISF_MIN) {
                consoleError.add("acce_ISF ${round(acce_ISF, 2)} raised to floor $ACCE_ISF_MIN")
                acce_ISF = flooredAcceIsf(acce_ISF)
            }
            consoleError.add("acce_ISF adaptation is ${round(acce_ISF, 2)}")
            if (acce_ISF != 1.0) {
                sens_modified = true
            }
        }
        // 2026-10-28, per explicit request: no acce boost for 45 min after a carb entry. The rise from the meal is expected and
        // the wizard has already paid for it. 28 Oct Live: 20 g at 18:54/18:56 with a full wizard dose, then acce gave Final
        // 2.6-3.1 at 11-23 min and parabola + acce gave about 1.05 U of SMB at 31-35 min. BG fell from 8.9 to 3.7. Braking
        // (acce below 1) stays. The pp boost is capped the same way further down.
        val mealAgeForBoost = minutesSinceLastMealEvent(dateUtil.now())
        val mealBoostCap = mealAgeForBoost < MEAL_BOOST_CAP_MINUTES
        if (mealBoostCap && acce_ISF > 1.0) {
            consoleError.add("acce boost capped: meal $mealAgeForBoost min ago (acce ${round(acce_ISF, 2)} -> 1.0)")
            acce_ISF = 1.0
        }
        // 2026-10-29, per explicit request: in the 6 h after a raw spike, no acce boost while raw rises more than twice as fast
        // as BG. 28 Oct Live (sensor day 4): acce gave Final 3.12 at 21:15 (raw +1.39 against BG +0.74) and acce 4.38 at
        // 22:51 (raw 12.0, then 9.5 at 22:56); with 3.5 U on board BG went from 9.7 to 4.6. Braking (acce below 1) stays.
        val rawSpikeNow = dateUtil.now()
        val rawSpikeReadings = recentRawLibre(rawSpikeNow)
        val rawSpikeRaw = rawSpikeReadings.map { it.first to it.third }
        if (updateRawSpikeWindow(rawSpikeReadings, rawSpikeNow) && acce_ISF > 1.0 && rawRisingTooFast(rawSpikeRaw, glucose_status?.delta ?: 0.0)) {
            consoleError.add("acce boost capped: raw rising too fast after a raw spike (acce ${round(acce_ISF, 2)} -> 1.0)")
            if (runMarks.ready(RunMark.SA_SPIKE_CAP, 30, rawSpikeNow)) {
                carePortalNote("SaSpkCap")
                runMarks.mark(RunMark.SA_SPIKE_CAP, rawSpikeNow)
            }
            acce_ISF = 1.0
        }

        val bg_ISF = 1 + interpolate(100 - bg_off)
        consoleError.add("bg_ISF adaptation is ${round(bg_ISF, 2)}")
        var liftISF: Double
        var final_ISF: Double
        if (bg_ISF < 1.0) {
            liftISF = min(bg_ISF, acce_ISF)
            if (acce_ISF > 1.0) {
                liftISF = bg_ISF * acce_ISF                                 // bg_ISF could become > 1 now
                consoleError.add("bg_ISF adaptation lifted to ${round(liftISF, 2)} as bg accelerates already")
            }
            final_ISF = withinISFlimits(liftISF, autoISF_min, maxISFReduction, sensitivityRatio, origin_sens, isTempTarget, high_temptarget_raises_sensitivity, target_bg)
            stepInsulinMultiplier = finalIsfFactor(
                liftISF, autoISF_min, maxISFReduction, sensitivityRatioNoSteps, isTempTarget, high_temptarget_raises_sensitivity, target_bg
            ) / final_ISF
            factors?.record(acce_ISF, bg_ISF, pp_ISF, 1.0, final_ISF, glucose_status)
            return min(720.0, round(sens / final_ISF, 1))         // observe ISF maximum of 720(?)
        } else if (bg_ISF > 1.0) {
            sens_modified = true
        }

        val bg_delta = glucose_status.delta
        val deltaType = "pp"
        when {
            bg_off > 0.0                     -> {
                consoleError.add(deltaType + "_ISF adaptation by-passed as average glucose < $target_bg+10")
            }

            glucose_status.shortAvgDelta < 0 -> {
                consoleError.add(deltaType + "_ISF adaptation by-passed as no rise or too short lived")
            }

            else                             -> {
                pp_ISF = 1.0 + max(0.0, bg_delta * pp_ISF_weight)
                consoleError.add("pp_ISF adaptation is ${round(pp_ISF, 2)}")
                if (mealBoostCap && pp_ISF > 1.0) {
                    consoleError.add("pp boost capped: meal $mealAgeForBoost min ago (pp ${round(pp_ISF, 2)} -> 1.0)")
                    pp_ISF = 1.0
                }
                if (pp_ISF != 1.0) {
                    sens_modified = true
                }

            }
        }

        var dura_ISF = 1.0
        // The part of the dura boost the walking half took away, for the steps arrow
        var duraWalkCut = 0.0
        val weightISF: Double = dura_ISF_weight
        when {
            dura05 < 10.0      -> {
                consoleError.add("dura_ISF by-passed; bg is only $dura05 m at level $avg05")
            }

            avg05 <= target_bg -> {
                consoleError.add("dura_ISF by-passed; avg. glucose $avg05 below target $target_bg")
            }

            else               -> {
                // fight the resistance at high levels
                val dura05Weight = dura05 / 60
                val avg05Weight = weightISF / target_bg
                var duraBoost = dura05Weight * avg05Weight * (avg05 - target_bg)
                val taper = duraIobTaperFactor(iob, hpMmol)
                if (hpMmol != null && hpMmol > 7.0) {
                    consoleError.add("dura_ISF IOB taper disabled: HP2=${round(hpMmol, 2)} > 7.0")
                }
                if (taper < 1.0) {
                    consoleError.add("dura_ISF IOB taper: IOB ${round(iob, 2)} -> x${round(taper, 2)}")
                    duraBoost *= taper
                }
                val stepsNow = dateUtil.now()
                val walking = if (stepBrakesOffNow) 1.0 else duraWalkingFactor(steps5(stepsNow), steps30(stepsNow), steps60(stepsNow))
                if (walking < 1.0) {
                    consoleError.add("dura_ISF walking: boost ${round(duraBoost, 2)} -> ${round(duraBoost * walking, 2)}")
                    duraWalkCut = duraBoost * (1.0 - walking)
                    duraBoost *= walking
                }
                dura_ISF += duraBoost
                sens_modified = true
                consoleError.add("dura_ISF adaptation is ${round(dura_ISF, 2)} because ISF ${round(sens, 1)} did not do it for ${round(dura05, 1)}m")
            }
        }
        if (sens_modified) {
            liftISF = max(dura_ISF, max(bg_ISF, max(acce_ISF, pp_ISF)))
            if (acce_ISF < 1.0) {
                consoleError.add("strongest autoISF factor ${round(liftISF, 2)} weakened to ${round(liftISF * acce_ISF, 2)} as bg decelerates already")
                liftISF = liftISF * acce_ISF
            }
            final_ISF = withinISFlimits(liftISF, autoISF_min, maxISFReduction, sensitivityRatio, origin_sens, isTempTarget, high_temptarget_raises_sensitivity, target_bg)
            // Steps arrow: the same final factor with the whole dura boost and no walking activity ratio
            var liftNoSteps = max(dura_ISF + duraWalkCut, max(bg_ISF, max(acce_ISF, pp_ISF)))
            if (acce_ISF < 1.0) liftNoSteps *= acce_ISF
            stepInsulinMultiplier = finalIsfFactor(
                liftNoSteps, autoISF_min, maxISFReduction, sensitivityRatioNoSteps, isTempTarget, high_temptarget_raises_sensitivity, target_bg
            ) / final_ISF
            factors?.record(acce_ISF, bg_ISF, pp_ISF, dura_ISF, final_ISF, glucose_status)
            return round(sens / final_ISF, 1)
        }
        consoleError.add("----------------------------------")
        consoleError.add("end AutoISF")
        consoleError.add("----------------------------------")
        factors?.record(acce_ISF, bg_ISF, pp_ISF, dura_ISF, 1.0, glucose_status)
        return round(sens / sensitivityRatio, 1)     // nothing changed
    }

    fun interpolate(xdata: Double): Double {   // interpolate ISF behaviour based on polygons defining nonlinear functions defined by value pairs for ...
        //  ...         <----------------------  glucose  ---------------------->
        val polyX = arrayOf(50.0, 60.0, 80.0, 90.0, 100.0, 110.0, 150.0, 180.0, 200.0)
        val polyY = arrayOf(-0.5, -0.5, -0.3, -0.2, 0.0, 0.0, 0.5, 0.7, 0.7)
        val polymax: Int = polyX.size - 1
        var step = polyX[0]
        var sVal = polyY[0]
        var stepT = polyX[polymax]
        var sValold = polyY[polymax]

        var newVal = 1.0
        var lowVal = 1.0
        val topVal: Double
        val lowX: Double
        val topX: Double
        val myX: Double
        var lowLabl = step

        if (step > xdata) {
            // extrapolate backwards
            stepT = polyX[1]
            sValold = polyY[1]
            lowVal = sVal
            topVal = sValold
            lowX = step
            topX = stepT
            myX = xdata
            newVal = lowVal + (topVal - lowVal) / (topX - lowX) * (myX - lowX)
        } else if (stepT < xdata) {
            // extrapolate forwards
            step = polyX[polymax - 1]
            sVal = polyY[polymax - 1]
            lowVal = sVal
            topVal = sValold
            lowX = step
            topX = stepT
            myX = xdata
            newVal = lowVal + (topVal - lowVal) / (topX - lowX) * (myX - lowX)
        } else {
            // interpolate
            for (i: Int in 0..polymax) {
                step = polyX[i]
                sVal = polyY[i]
                if (step == xdata) {
                    newVal = sVal
                    break
                } else if (step > xdata) {
                    topVal = sVal
                    lowX = lowLabl
                    myX = xdata
                    topX = step
                    newVal = lowVal + (topVal - lowVal) / (topX - lowX) * (myX - lowX)
                    break
                }
                lowVal = sVal
                lowLabl = step
            }
        }
        newVal = if (xdata > 100) {
            newVal * higher_ISFrange_weight
        } else {
            newVal * lower_ISFrange_weight
        }
        return newVal
    }

    /** The factor [withinISFlimits] returns, without its log lines. For the steps arrow's what-if (stepInsulinMultiplier). */
    private fun finalIsfFactor(
        liftISF: Double, minISFReduction: Double, maxISFReduction: Double, sensitivityRatio: Double, temptargetSet: Boolean,
        high_temptarget_raises_sensitivity: Boolean, target_bg: Double
    ): Double {
        val limited = if (liftISF < minISFReduction) minISFReduction else if (liftISF > maxISFReduction) maxISFReduction else liftISF
        return when {
            high_temptarget_raises_sensitivity && temptargetSet && Constants.isAboveNormalTarget(target_bg) -> limited * sensitivityRatio
            limited >= 1                                                                                   -> max(limited, sensitivityRatio)
            else                                                                                           -> min(limited, sensitivityRatio)
        }
    }

    fun withinISFlimits(
        liftISF: Double, minISFReduction: Double, maxISFReduction: Double, sensitivityRatio: Double, origin_sens: String, temptargetSet: Boolean,
        high_temptarget_raises_sensitivity: Boolean, target_bg: Double
    ): Double {
        var liftISFlimited: Double = liftISF
        if (liftISF < minISFReduction) {
            consoleError.add("weakest autoISF factor ${round(liftISF, 2)} limited by autoISF_min $minISFReduction")
            liftISFlimited = minISFReduction
        } else if (liftISF > maxISFReduction) {
            consoleError.add("strongest autoISF factor ${round(liftISF, 2)} limited by autoISF_max $maxISFReduction")
            liftISFlimited = maxISFReduction
        }
        val finalISF: Double
        var originSensFinal = origin_sens
        if (high_temptarget_raises_sensitivity && temptargetSet && Constants.isAboveNormalTarget(target_bg)) {
            finalISF = liftISFlimited * sensitivityRatio
            originSensFinal = " including exercise mode impact"
        } else if (liftISFlimited >= 1) {
            finalISF = max(liftISFlimited, sensitivityRatio)
            originSensFinal = if (liftISFlimited >= sensitivityRatio) "" else "from low TT modifier"
        } else {
            finalISF = min(liftISFlimited, sensitivityRatio)
            if (liftISFlimited <= sensitivityRatio) {
                originSensFinal = ""                                        // low TT lowers sensitivity dominates
            }
        }
        consoleError.add("final ISF factor is ${round(finalISF, 2)} " + originSensFinal)
        consoleError.add("----------------------------------")
        consoleError.add("end AutoISF")
        consoleError.add("----------------------------------")
        return finalISF
    }

    fun loop_smb(microBolusAllowed: Boolean, profile: OapsProfileAutoIsf, iob_data_iob: Double, useIobTh: Boolean, iobThEffective: Double): String {
        val iobThUser = preferences.get(IntKey.ApsAutoIsfIobThPercent)  //iobThresholdPercent
        if (useIobTh) {
            val iobThPercent = round(iobThEffective / profile.max_iob * 100.0, 0)
            if (iobThPercent == iobThUser.toDouble()) {
                consoleLog.add("User setting iobTH=$iobThUser% not modulated")
            } else {
                consoleLog.add("User setting iobTH=$iobThUser% modulated to ${iobThPercent.toInt()}% or ${round(iobThEffective, 2)}U")
                consoleLog.add("  due to profile %, exercise mode or similar")
            }
        } else {
            consoleLog.add("User setting iobTH=100% disables iobTH method")
        }

        if (!microBolusAllowed) {
            return "AAPS"                                                 // see message in enable_smb
        }
        if (enableSMB_EvenOn_OddOff_always) {
            //TODO: cleaner conversion back to original mmol/L if applicable
            var target = convert_bg_to_units(profile.target_bg, profile)
            // val msgType: String
            val evenTarget: Boolean
            val msgUnits: String
            val msgTail: String
            if (profile.out_units == "mmol/L") {
                evenTarget = round(target * 10.0, 0).toInt() % 2 == 0
                target = round(target, 1)
                msgUnits = "has"
                msgTail = "decimal"
            } else {
                evenTarget = round(target, 0).toInt() % 2 == 0
                target = round(target, 0)
                msgUnits = "is"
                msgTail = "number"
            }
            val msgEven: String = if (evenTarget) "even" else "odd"

            if (!evenTarget) {
                consoleLog.add("SMB disabled; current target $target $msgUnits $msgEven $msgTail")
                consoleLog.add("Loop allows minimal power")
                return "blocked"
            } else if (profile.max_iob == 0.0) {
                consoleLog.add("SMB disabled because of max_iob=0")
                return "blocked"
            } else if (useIobTh && iobThEffective < iob_data_iob) {
                consoleLog.add("SMB disabled by Full Loop logic: iob $iob_data_iob is above effective iobTH $iobThEffective")
                consoleLog.add("Loop power level temporarily capped")
                return "iobTH"
            } else {
                consoleLog.add("SMB enabled; current target $target $msgUnits $msgEven $msgTail")
                return if (profile.target_bg < 100) {     // indirect assessment; later set it in GUI
                    consoleLog.add("Loop allows maximum power")
                    "fullLoop"                                      // even number
                } else {
                    consoleLog.add("Loop allows medium power")
                    "enforced"                                      // even number
                }
            }
        }
        consoleLog.add("Loop allows AAPS power level")
        return "AAPS"                                                      // leave it to standard AAPS
    }

    fun determine_varSMBratio(bg: Int, target_bg: Double, loop_wanted_smb: String): Double {   // let SMB delivery ratio increase from min to max depending on how much bg exceeds target
        val fix_SMB: Double = smb_delivery_ratio
        val lower_SMB = min(smb_delivery_ratio_min, smb_delivery_ratio_max)
        val higher_SMB = max(smb_delivery_ratio_min, smb_delivery_ratio_max)
        val higher_bg = target_bg + smb_delivery_ratio_bg_range
        var new_SMB: Double = fix_SMB
        if (smb_delivery_ratio_bg_range > 0) {
            new_SMB = lower_SMB + (higher_SMB - lower_SMB) * (bg - target_bg) / smb_delivery_ratio_bg_range
            new_SMB = max(lower_SMB, min(higher_SMB, new_SMB))   // cap if outside target_bg--higher_bg
        }
        if (loop_wanted_smb == "fullLoop") {                                // go for max impact
            consoleLog.add("SMB delivery ratio set to ${round(max(fix_SMB, new_SMB), 2)} as max of fixed and interpolated values")
            return max(fix_SMB, new_SMB)
        }

        if (smb_delivery_ratio_bg_range == 0.0) {                     // deactivated in SMB extended menu
            consoleLog.add("SMB delivery ratio set to fixed value ${round(fix_SMB, 2)}")
            return fix_SMB
        }
        if (bg <= target_bg) {
            consoleLog.add("SMB delivery ratio limited by minimum value ${round(lower_SMB, 2)}")
            return lower_SMB
        }
        if (bg >= higher_bg) {
            consoleLog.add("SMB delivery ratio limited by maximum value ${round(higher_SMB, 2)}")
            return higher_SMB
        }
        consoleLog.add("SMB delivery ratio set to interpolated value ${round(new_SMB, 2)}")
        return new_SMB
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "openapsautoisf_settings",
        title = ApsStrings.openaps_auto_isf,
        items = listOf(
            DoubleKey.ApsMaxBasal,
            DoubleKey.ApsSmbMaxIob,
            BooleanKey.ApsUseAutosens,
            BooleanKey.AutomationStatesEnabled,
            BooleanKey.ApsAutoIsfStepsFromPhone,
            BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual,
            BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual,
            BooleanKey.ApsAutoIsfCodedAutomationsEnabled,
            BooleanKey.ApsAutoIsfSensorAgeCodeEnabled,
            BooleanKey.ApsAutoIsfBoostAutomationsEnabled,
            BooleanKey.ApsAutoIsfCustomAutomationsEnabled,
            DoubleKey.ApsAutoIsfSmbDeliveryBaseline,
            DoubleKey.ApsAutoIsfMildBoostRatio,
            BooleanKey.ApsAutoIsfSmbOffsetOverrideEnabled,
            DoubleKey.ApsAutoIsfSmbOffsetOverride,
            DoubleKey.ApsAutoIsfTodOffset0002,
            DoubleKey.ApsAutoIsfTodOffset0204,
            DoubleKey.ApsAutoIsfTodOffset0406,
            DoubleKey.ApsAutoIsfTodOffset0609,
            DoubleKey.ApsAutoIsfTodOffset0912,
            DoubleKey.ApsAutoIsfTodOffset1218,
            DoubleKey.ApsAutoIsfTodOffset1822,
            DoubleKey.ApsAutoIsfTodOffset2200,
            BooleanKey.ApsAutoIsfUamBoostEnabled,
            BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled,
            DoubleKey.ApsAutoIsfUamBoostMaxBolus,
            IntKey.ApsAutoIsfUamBoostMaxIobPercent,
            DoubleKey.ApsAutoIsfUamBoostScale,
            BooleanKey.ApsAutoIsfUseUkf1ForDosing,
            DoubleKey.ApsAutoIsfUkf1DeltaCompensationSlope,
            DoubleKey.ApsAutoIsfUkf1DeltaCompensationOffset,
            // 2026-10-08, per explicit request: the Low role name row is removed from Settings, as in 3426. Role and tier names are
            // set from the coded-profiles dialog and the profile switch, which send a client's pick to Live instead of keeping a copy.
            BooleanKey.ApsAutoIsfTddSensitivity,
            BooleanKey.ApsAutoIsfTddFactor,
            DoubleKey.ApsAutoIsfTddFactorFallback,
            BooleanKey.ApsSensitivityRaisesTarget,
            BooleanKey.ApsResistanceLowersTarget,
            BooleanKey.ApsAutoIsfHighTtRaisesSens,
            BooleanKey.ApsAutoIsfLowTtLowersSens,
            IntKey.ApsAutoIsfHalfBasalExerciseTarget,
            BooleanKey.ApsActivityDetection,
            DoubleKey.ApsActivityScaleFactor,
            DoubleKey.ApsInactivityScaleFactor,
            BooleanKey.ApsIgnoreInactivityOvernight,
            IntKey.ApsActivityIdleStart,
            IntKey.ApsActivityIdleEnd,
            // While a scene sets SMB, the setting says so: it applies again when the scene ends
            BooleanKey.ApsUseSmb.withNote { smbSceneNote(smbSwitch.inForce(), rh) },
            BooleanKey.ApsAutoIsfFastRiseEnabled,
            BooleanKey.ApsAutoIsfMealBolusInSmbCap,
            BooleanKey.ApsAutoIsfLowReboundGuardEnabled,
            BooleanKey.ApsAutoIsfHp1OverrideEnabled,
            BooleanKey.ApsAutoIsfShowCarbModelCurve,
            BooleanKey.ApsAutoIsfShowGraph5,
            BooleanKey.ApsAutoIsfGraph5BglOnly,
            BooleanKey.Ukf1ApplyLibreCalibration,
            BooleanKey.ApsAutoIsfMjKotlinButtonsEnabled,
            BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled,
            BooleanKey.ApsAutoIsfSteroidsUseTierC,
            BooleanKey.ApsAutoIsfShowInsulinTotals,
            BooleanKey.ApsAutoIsfStepCutFromOldReasons,
            BooleanKey.ApsAutoIsfLoopEveryMinute,
            BooleanKey.ApsAutoIsfShowGraphText,
            BooleanKey.OverviewBasalOnBgGraph,
            BooleanKey.OverviewBasalOffIobGraph,
            BooleanKey.OverviewInsulinTotalColumns,
            BooleanKey.VirtualShowStepText,
            BooleanKey.ApsAutoIsfAutoCleanGraph,
            BooleanKey.ApsUseSmbWithHighTt,
            BooleanKey.ApsUseSmbAlways,
            BooleanKey.ApsUseSmbWithCob,
            BooleanKey.ApsUseSmbWithLowTt,
            BooleanKey.ApsUseSmbAfterCarbs,
            BooleanKey.ApsUseUam,
            IntKey.ApsMaxSmbFrequency,
            IntKey.ApsMaxMinutesOfBasalToLimitSmb,
            IntKey.ApsUamMaxMinutesOfBasalToLimitSmb,
            IntKey.ApsCarbsRequestThreshold,
            PreferenceSubScreenDef(
                key = "absorption_smb_advanced",
                title = CoreUiStrings.advanced_settings_title,
                items = listOf(
                    ApsIntentKey.LinkToDocs,
                    BooleanKey.ApsAlwaysUseShortDeltas,
                    DoubleKey.ApsMaxDailyMultiplier,
                    DoubleKey.ApsMaxCurrentBasalMultiplier
                )
            ),
            PreferenceSubScreenDef(
                key = "auto_isf_settings",
                title = ApsStrings.autoISF_settings_title,
                items = listOf(
                    BooleanKey.ApsUseAutoIsfWeights,
                    DoubleKey.ApsAutoIsfMin,
                    DoubleKey.ApsAutoIsfMax,
                    DoubleKey.ApsAutoIsfMaxLow,
                    DoubleKey.ApsAutoIsfTodOffset0002,
                    DoubleKey.ApsAutoIsfTodOffset0204,
                    DoubleKey.ApsAutoIsfTodOffset0406,
                    DoubleKey.ApsAutoIsfTodOffset0609,
                    DoubleKey.ApsAutoIsfTodOffset0912,
                    DoubleKey.ApsAutoIsfTodOffset1218,
                    DoubleKey.ApsAutoIsfTodOffset1822,
                    DoubleKey.ApsAutoIsfTodOffset2200,
                    DoubleKey.ApsAutoIsfHp2NoSmbBelow,
                    DoubleKey.ApsAutoIsfBgAccelWeight,
                    DoubleKey.ApsAutoIsfBgAccelWeightNormal,
                    DoubleKey.ApsAutoIsfBgBrakeWeight,
                    DoubleKey.ApsAutoIsfLowBgWeight,
                    DoubleKey.ApsAutoIsfHighBgWeight,
                    DoubleKey.ApsAutoIsfPpWeight,
                    DoubleKey.ApsAutoIsfPpWeightNormal,
                    DoubleKey.ApsAutoIsfPpWeightHigh,
                    DoubleKey.ApsAutoIsfDuraWeight,
                    DoubleKey.ApsAutoIsfDuraWeightNormal,
                    IntKey.ApsAutoIsfIobThPercent,
                    IntKey.ApsAutoIsfIobThPercentNormal,
                    IntKey.ApsAutoIsfProfilePercentNormal
                )
            ),
            PreferenceSubScreenDef(
                key = "smb_delivery_settings",
                title = ApsStrings.smb_delivery_settings_title,
                items = listOf(
                    DoubleKey.ApsAutoIsfSmbDeliveryRatio,
                    DoubleKey.ApsAutoIsfSmbDeliveryRatioMin,
                    DoubleKey.ApsAutoIsfSmbDeliveryRatioMax,
                    DoubleKey.ApsAutoIsfSmbDeliveryRatioBgRange,
                    DoubleKey.ApsAutoIsfSmbMaxRangeExtension,
                    BooleanKey.ApsAutoIsfSmbOnEvenTarget
                )
            )
        ),
        icon = pluginDescription.icon
    )

    private fun usesLiveSteps(): Boolean =
        config.APS && !config.AAPSCLIENT &&
            preferences.get(BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual) &&
            activePlugin.activePump.selectedActivePump() is VirtualPump

    /** Newest live-phone sample from the last 20 minutes. Null when this phone measures its own steps. */
    private suspend fun freshLiveSteps(now: Long): SC? {
        if (!usesLiveSteps()) return null
        val own = "openaps://${config.deviceModelForUpload}"
        return persistenceLayer.getStepsCountFromTimeToTime(now - LiveSteps.MAX_AGE_MS, now)
            .let { LiveSteps.sampleFor(now, it, fromLivePhone = true, ownDevice = own) }
            ?.takeIf { LiveSteps.hasDosingBuckets(it.toBuckets()) }
    }

    // The phone's own steps (PhoneSteps, 2026-10-30, per explicit request), one row per loop, as v3 stores them with
    // "steps from smartphone". Dosing, the steps graph and the step lines then read them like any other step row.
    // Not on a client (it does not loop) and not while this phone uses the live phone's steps.
    private suspend fun storePhoneSteps(now: Long) {
        if (config.AAPSCLIENT || usesLiveSteps() || !preferences.get(BooleanKey.ApsAutoIsfStepsFromPhone)) return
        PhoneSteps.row(now)?.let { persistenceLayer.insertOrUpdateStepsCounts(listOf(it)) }
    }

    /**
     * Morning UAM boost cap (2026-12-15): true from 03:00 to 11:00 when no steps were counted since 03:00 today, from any step
     * row (own or copied from the live phone). With no step rows at all it is also true (the phone was not moved).
     */
    private suspend fun noStepsSinceThreeAm(now: Long): Boolean {
        val tz = AppTimeZone.current()
        val local = Instant.fromEpochMilliseconds(now).toLocalDateTime(tz)
        if (local.hour !in 3 until 11) return false
        val threeAm = LocalDateTime(local.date, LocalTime(3, 0)).toInstant(tz).toEpochMilliseconds()
        return persistenceLayer.getStepsCountFromTimeToTime(threeAm, now).none { it.steps5min > 0 }
    }

    /** No own step record (phone or watch) in the last 20 minutes. Rows copied from another phone do not count. */
    private suspend fun ownStepsMissing(now: Long): Boolean =
        persistenceLayer.getStepsCountFromTimeToTime(now - LiveSteps.MAX_AGE_MS, now)
            .let { LiveSteps.sampleFor(now, it, fromLivePhone = false, ownDevice = "openaps://${config.deviceModelForUpload}") } == null

    private fun SC.toBuckets(): Map<Int, Int> = mapOf(
        5 to steps5min, 10 to steps10min, 15 to steps15min, 30 to steps30min, 60 to steps60min, 180 to steps180min
    )

    private suspend fun liveOrLocal(now: Long, windowMs: Long, read: (SC) -> Int): Int {
        freshLiveSteps(now)?.let { return read(it) }
        if (usesLiveSteps()) return 0
        return persistenceLayer.getLastStepsCountFromTimeToTime(now - windowMs, now)?.let(read) ?: 0
    }

    // Steps a watch stored in the last hour. No sample means 0, so the quiet morning cap can apply.
    private suspend fun steps60(now: Long): Int = liveOrLocal(now, 60 * 60 * 1000L) { it.steps60min }

    private suspend fun steps30(now: Long): Int = liveOrLocal(now, 30 * 60 * 1000L) { it.steps30min }

    // S10 and S15 are read as bins from either source (StepBins.kt, 2026-10-18).
    private suspend fun steps10(now: Long): Int = liveOrLocal(now, 10 * 60 * 1000L) { steps10Bin(it) }

    private suspend fun steps5(now: Long): Int = liveOrLocal(now, 5 * 60 * 1000L) { it.steps5min }

    private suspend fun steps15(now: Long): Int = liveOrLocal(now, 15 * 60 * 1000L) { steps15Bin(it) }

    // The 3-hour count is stored on the sample, so the lookback is the sample age, not a second sum.
    private suspend fun steps180(now: Long): Int = liveOrLocal(now, 180 * 60 * 1000L) { it.steps180min }

    // Autosens on keeps the ratio at 1.0, matching 3.2.1. The live blend is used only when autosens is off.
    private suspend fun tddRatioForFactor(): Double {
        if (constraintsChecker.isAutosensModeEnabled().value()) return 1.0
        if (!preferences.get(BooleanKey.ApsAutoIsfTddSensitivity)) return 1.0
        val tdd7D = tddCalculator.averageTDD(tddCalculator.calculate(7, allowMissingDays = true))?.data?.totalAmount
        val tdd1D = tddCalculator.averageTDD(tddCalculator.calculate(1, allowMissingDays = true))?.data?.totalAmount
        val tddLast4H = tddCalculator.calculateDaily(-4, 0)?.totalAmount
        val tddLast8to4H = tddCalculator.calculateDaily(-8, -4)?.totalAmount
        return blendedTddRatio(tdd7D, tdd1D, tddLast4H, tddLast8to4H)?.ratio ?: 1.0
    }

    // Puts a raised post-meal weight, and an acceleration weight that sits above its baseline, back.
    // The first run copies the live weights into the baselines, so a phone that has never saved
    // those two settings does not change its dose. A raw Libre high in the last 48 hours is not
    // tracked yet, so that trigger stays open.
    private suspend fun revertRaisedWeights(now: Long, bg: Double, steps5: Int, steps30: Int) {
        val livePp = preferences.get(DoubleKey.ApsAutoIsfPpWeight)
        val liveAcce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
        if (preferences.getIfExists(DoubleKey.ApsAutoIsfPpWeightNormal) == null) {
            preferences.put(DoubleKey.ApsAutoIsfPpWeightNormal, livePp)
        }
        if (preferences.getIfExists(DoubleKey.ApsAutoIsfBgAccelWeightNormal) == null) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightNormal, liveAcce)
        }
        val decision = ppAcceWeightRevert(
            currentPp = livePp,
            baselinePp = preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal),
            currentAcce = liveAcce,
            baselineAcce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal),
            glucoseMgdl = bg,
            steps5 = steps5,
            steps30 = steps30,
            steps60 = steps60(now),
            noRecentHigh = true,
            recentBoost = ppWeightBoostMarks.any { runMarks.recent(it, 15, now) },
        )
        if (!decision.restorePp && !decision.restoreAcce) return
        if (decision.restorePp) {
            preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))
        }
        if (decision.restoreAcce) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))
        }
        runMarks.mark(RunMark.PP_WEIGHT_REVERT, now)
        val ppBase = preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal)
        val acceBase = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal)
        val why = when (decision.reason) {
            "bg" -> "BG<8.5mmol"
            "activity" -> "activity"
            else -> "noRecentHigh48h"
        }
        val what = when {
            decision.restorePp && decision.restoreAcce -> "ppISFwt=${decimals(ppBase, 2)} acceISFwt=${decimals(acceBase, 2)}"
            decision.restorePp -> "ppISFwt=${decimals(ppBase, 2)}"
            else -> "acceISFwt=${decimals(acceBase, 2)}"
        }
        sendAutoSms("PpWeightRevert: $what ($why)", noteTag = true)
        carePortalNote(if (decision.restorePp && decision.restoreAcce) "PArv" else if (decision.restorePp) "PPrv" else "ACrv", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Weight revert reason=${decision.reason}")
    }

    // Puts a raised IOB threshold, and a profile percent that sits above its baseline, back.
    // The first run copies the live values into the baselines, so that pass does not change the dose.
    // A value below the baseline is left as it is. A raw Libre high in the last 48 hours is not
    // tracked yet, so that trigger stays open.
    private suspend fun revertRaisedDose(now: Long, bg: Double, profilePercent: Int, steps5: Int, steps30: Int) {
        val liveIobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent)
        if (preferences.getIfExists(IntKey.ApsAutoIsfIobThPercentNormal) == null) {
            preferences.put(IntKey.ApsAutoIsfIobThPercentNormal, liveIobTh)
        }
        if (preferences.getIfExists(IntKey.ApsAutoIsfProfilePercentNormal) == null) {
            preferences.put(IntKey.ApsAutoIsfProfilePercentNormal, profilePercent)
        }
        val decision = iobProfileRevert(
            currentIobTh = liveIobTh,
            baselineIobTh = preferences.get(IntKey.ApsAutoIsfIobThPercentNormal),
            currentProfilePercent = profilePercent,
            baselineProfilePercent = preferences.get(IntKey.ApsAutoIsfProfilePercentNormal),
            glucoseMgdl = bg,
            steps5 = steps5,
            steps30 = steps30,
            steps60 = steps60(now),
            noRecentHigh = true,
            recentBoost = ppWeightBoostMarks.any { runMarks.recent(it, 15, now) },
        )
        if (!decision.restoreIobTh && !decision.restoreProfilePercent) return
        if (!runMarks.ready(RunMark.IOB_PROFILE_REVERT, 5, now)) return
        if (decision.restoreIobTh) {
            preferences.put(IntKey.ApsAutoIsfIobThPercent, preferences.get(IntKey.ApsAutoIsfIobThPercentNormal))
        }
        if (decision.restoreProfilePercent) {
            val baseline = preferences.get(IntKey.ApsAutoIsfProfilePercentNormal)
            val switched = profileFunction.createProfileSwitch(
                durationInMinutes = 0,
                percentage = baseline,
                timeShiftInHours = 0,
                action = Action.PROFILE_SWITCH,
                source = Sources.Automation,
                note = "AutoISF: profile percent back to baseline",
                listValues = listOf(ValueWithUnit.Percent(baseline))
            ) != null
            if (!switched) aapsLogger.debug(LTag.APS, "Profile percent revert did not write a switch")
        }
        runMarks.mark(RunMark.IOB_PROFILE_REVERT, now)
        aapsLogger.debug(LTag.APS, "Dose revert reason=${decision.reason}")
    }

    // Puts the SMB delivery ratio back to its saved baseline when no temp target is on.
    // While four or more SMBs land inside 65 seconds, and the meal is under 9 g, the ratio goes to
    // baseline minus 0.03 instead. A boost mark from the last 3 minutes is left alone.
    // This runs before the boost marks, so a later write in the same loop is not undone here.
    private suspend fun applyDeliveryRestore(now: Long, tempTargetSet: Boolean, mealCob: Double, iob: Double, maxIob: Double, shortDelta: Double, glucoseMgdl: Double) {
        // Time-based boost hold: defer the reset while a StuckHighRescue/StuckRisingSlowly hold runs, even if its temp
        // target was cancelled early. Released if IOB reaches 40% of max or glucose is no longer rising.
        val boostHoldActive = now < smbBoostHoldUntil && iob < 0.40 * maxIob && shortDelta >= 0.0
        if (!boostHoldActive) smbBoostHoldUntil = 0L
        if (!tempTargetSet && preferences.get(BooleanNonKey.ApsAutoIsfMildOffsetZeroActive)) {
            preferences.put(BooleanNonKey.ApsAutoIsfMildOffsetZeroActive, false)
        }
        val baseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
        // 2026-10-08: the resting level is lifted by TIER_LIFT while the Standard role sits on an elevated rung
        // (Standard105/110) and glucose is at least 7.0 mmol (126.1 mg/dL). The hard-stack target keeps the raw baseline.
        val standardRung = ladderIndexOf(preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim(), standardLadderNames())
        val tierLift = if (standardRung >= 1 && glucoseMgdl >= 126.1) 0.08 else 0.0
        val resting = (baseline + tierLift).coerceAtMost(smb_delivery_ratio_max)
        val hardStackTarget = (baseline - 0.03).coerceAtLeast(0.1)
        val stacking = smbIsStacking(smbInterval5Sec(now), smbCount5(now))
        val current = smb_delivery_ratio
        val atHardStack = deliveryNear(current, hardStackTarget)
        if (delOffShouldRestore(
                currentRatio = current,
                restingBaseline = resting,
                tempTargetSet = tempTargetSet,
                atHardStackTarget = atHardStack,
                smbStacking = stacking,
                recentDeliveryBoost = runMarks.recent(RunMark.BOLUS_GIVEN, 2, now) ||
                    runMarks.recent(RunMark.BOLUS_GIVEN_MILD, 2, now) ||
                    runMarks.recent(RunMark.BOLUS_GIVEN_MILD_FAILSAFE, 2, now),
                boostHoldActive = boostHoldActive,
            ) &&
            // 2026-11-14, per explicit request: not while OldPodInsReqBoost is active -- it re-applies baseline x1.3 each
            // loop with no temp target, so this reset undid it every minute (v3 Live 12 Nov). OldPodBstOff restores it.
            !preferences.get(BooleanNonKey.ApsAutoIsfOldPodInsReqBoostActive)
        ) {
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, resting)
            carePortalNote("DelOff")
            aapsLogger.debug(LTag.APS, "SMB delivery ratio back to $resting")
        }
        val recentBoost = runMarks.recent(RunMark.BOLUS_GIVEN, 3, now) ||
            runMarks.recent(RunMark.BOLUS_GIVEN_MILD, 3, now)
        if (hardStackShouldReduce(
                atHardStackTarget = atHardStack || hpBudgetActiveNow || riseReliefActiveNow,
                smbStacking = stacking,
                recentOwnBoost = recentBoost,
                mealCob = mealCob,
            )
        ) {
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, hardStackTarget)
            carePortalNote("HardStackDelOff")
            aapsLogger.debug(LTag.APS, "SMB delivery ratio down to $hardStackTarget while SMBs are stacking")
        }
    }

    // Marks BolusGiven, BolusGivenBg3, or BolusGivenMild when the 3.2.1 rise gates pass.
    private var cobSustainedSince = 0L
    private var todOffsetNegClearSince = 0L
    private var todOffsetPosClearSince = 0L
    private var smbBoostedThisCycle = false
    // In-memory only: time until which a StuckHighRescue (30 min) or night StuckRisingSlowly (6 min) boost is held
    // against the DelOff reset, whatever happens to its temp target.
    private var smbBoostHoldUntil = 0L
    private var lastCycleSmb = 0.0
    private var lastCycleSmbAt = 0L
    private var lastCycleInsulinReq: Double? = null
    private var lastBigDoseAt = 0L
    private var lastBigDoseBg = 0.0
    private var lastBigDoseShort = 0.0
    private var mildThisCycle = false
    private var bg3ThisCycle = false
    private var mildFailsafeThisCycle = false
    private var riseHoldThisCycle = false

    // A strong mark raises the IOB threshold to 71 and, unless caution applies, the profile percent to 110 for 2 minutes.
    // Both marks raise the post-meal weight. A value that is not above its baseline is left alone.
    // The SMB delivery ratio is raised. A mild mark also holds a 5.0 target for 2 minutes, and that
    // hold is skipped when a temp target is already active. The restore then puts the ratio back.
    // The acceleration weight is not written.
    // Libre raw is used. A missing raw value is -9999, so the rise gate stays closed.
    private suspend fun markBolusBoosts(
        now: Long,
        profilePercent: Int,
        tempTargetSet: Boolean,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        rawDelta5: Double,
        cob: Double,
        iob: Double,
        statesOn: Boolean,
        steps5: Int,
        steps30: Int,
        ukfDelta1: Double,
    ) {
        mildThisCycle = false
        bg3ThisCycle = false
        mildFailsafeThisCycle = false
        val lastBolusMinForHold = minutesSinceLastMealEvent(now)
        riseHoldThisCycle = nightRiseHoldsIobLimit(
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
            bg = bg,
            bolusAgeMinutes = lastBolusMinForHold,
            carbAgeMinutes = lastBolusMinForHold,   // same single meal-event age (2026-10-04)
        )
        seedBaselines(profilePercent)
        val boostOn = preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)
        val baseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
        val profileName = profileFunction.getOriginalProfileName()
        val lowName = preferences.get(StringKey.ApsAutoIsfLowProfileName)
        val onLowProfile = profileName == lowName
        // 2026-12-31, per explicit request (same as 3426): the boost gates hold for the whole MJ cycle, MJ2 and MJ3 included,
        // not only "MJ active". The profile ladder already refused to step up for all three states, so the two halves of the
        // code now use one window. The test states are gone, so every value but NOMJremains is a real MJ state.
        val mjCycleOn = statesOn && !states().inState("MJ", "NOMJremains")
        val rawDelta1 = ukfDelta1
        val interval = smbInterval5Sec(now)
        val iobChange5 = iobAt(now) - iobAt(now - 5 * 60_000L)
        // Bolus and SMB part only (total minus the temp basals' contribution), for BMild's "IOB rising" test.
        val bolusIobChange5 = iobChange5 -
            (tempBasalIobAt(now) - tempBasalIobAt(now - 5 * 60_000L))
        val lastBolusMin = lastBolusMinForHold
        val recentAlarm = now - preferences.get(LongNonKey.ApsAutoIsfLastAlarmHypoAt) <= 60 * 60_000L
        val bypass = newPodHighBypass(now, bg) || runMarks.recent(RunMark.USUAL2, 90, now)
        val readyMild = runMarks.ready(RunMark.BOLUS_GIVEN_MILD, 5, now)
        val readyBg3 = runMarks.ready(RunMark.BOLUS_GIVEN_BG3, 5, now)
        val readyGiven = runMarks.ready(RunMark.BOLUS_GIVEN, 5, now)
        val bg3 = bg3BoostShouldFire(
            readyBolusGiven = readyGiven,
            readyBg3 = readyBg3,
            readyMild = readyMild,
            profilePercent = profilePercent,
            boostAutomationsOn = boostOn,
            minuteOfDay = minuteOfDay,
            daytimeBypass = bypass,
            bg = bg,
            delta = delta,
            longDelta = longDelta,
            rawDelta5 = rawDelta5,
            rawDelta1 = rawDelta1,
            iobChange5 = iobChange5,
            smbCount5 = smbCount5(now),
            onLowProfile = onLowProfile,
            mjCycleOn = mjCycleOn,
            steps5 = steps5,
            steps30 = steps30,
            steps60 = steps60(now),
            smbIntervalSec = interval,
            deliveryBaseline = baseline,
            riseHold = riseHoldThisCycle,
            shortDelta = shortDelta,
            iob = iob,
        )
        val mild = mildBoostShouldFire(
            readyMild = readyMild,
            readyBg3 = readyBg3,
            profilePercent = profilePercent,
            tempTargetSet = tempTargetSet,
            boostAutomationsOn = boostOn,
            minuteOfDay = minuteOfDay,
            daytimeBypass = bypass,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            rawDelta5 = rawDelta5,
            rawDelta1 = rawDelta1,
            iobChange5 = iobChange5,
            bolusIobChange5 = bolusIobChange5,
            cob = cob,
            minutesSinceNormalBolus = lastBolusMin,
            recentAlarmHypo = recentAlarm,
            onLowProfile = onLowProfile,
            mjCycleOn = mjCycleOn,
            steps5 = steps5,
            steps30 = steps30,
            smbIntervalSec = interval,
            deliveryBaseline = baseline,
            iob = iob,
            riseHold = riseHoldThisCycle,
        )
        val blocked = bg3 && bg3BoostBlocked(
            recentBolusGiven = runMarks.recent(RunMark.BOLUS_GIVEN, 60, now),
            recentMild = runMarks.recent(RunMark.BOLUS_GIVEN_MILD, 60, now),
            recentMildFailsafe = runMarks.recent(RunMark.BOLUS_GIVEN_MILD_FAILSAFE, 60, now),
            iob = iob,
            riseHold = riseHoldThisCycle || hpBudgetActiveNow,
        )
        val standard110 = preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName)
        val caution = (statesOn && !states().inState("MJ", "NOMJremains")) ||
            (standard110.isNotEmpty() && profileName == standard110) ||
            (!stepBrakesOffNow && steps30 > 200)
        val mildBase = preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio)
        // 2026-10-18: the activity factor for BMild and its failsafe. 0 (IOB high) skips the ratio raise, 0.5 (walking) halves it.
        val activity = activityFactor(iob, constraintsChecker.getMaxIOBAllowed().value(), steps5, steps30, steps60(now), walkingRiseScaleNow)
        if (bg3 && !blocked) {
            runMarks.mark(RunMark.BOLUS_GIVEN, now)
            runMarks.mark(RunMark.BOLUS_GIVEN_BG3, now)
            bg3ThisCycle = true
            val iobThBefore = preferences.get(IntKey.ApsAutoIsfIobThPercent)
            applyBoostRaise(boostRaises(strong = true, caution = caution), boostedDeliveryRatio(mildBase, strong = true, caution = caution))
            sendAutoSms("BolusGiven71 [b3]: g=${decimals(bg / 18.016, 1)} iobTH=$iobThBefore", noteTag = true)
            carePortalNote("Giv-3", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "BolusGiven bg3 marked")
        } else if (mild) {
            runMarks.mark(RunMark.BOLUS_GIVEN_MILD, now)
            mildThisCycle = true
            if (bg < 106.2) preferences.put(BooleanNonKey.ApsAutoIsfMildOffsetZeroActive, true)
            if (activity > 0.0) {
                applyBoostRaise(boostRaises(strong = false, caution = false), boostedDeliveryRatio(mildBase, strong = false, caution = caution, activity = activity))
            }
            activityFactorNote(activity)?.let { carePortalNote(it) }
            startMildHoldTarget()
            val mildStep = (if (caution) 0.075 else 0.15) * activity
            sendAutoSms("BolusGivenMild: g=${decimals(bg / 18.016, 1)} (+$mildStep)", noteTag = true)
            carePortalNote("BMild", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "BolusGivenMild marked")
        } else if (mildFailsafeShouldFire(
                readyFailsafe = runMarks.ready(RunMark.BOLUS_GIVEN_MILD_FAILSAFE, 5, now),
                readyMild = readyMild,
                readyBg3 = readyBg3,
                profilePercent = profilePercent,
                tempTargetSet = tempTargetSet,
                boostAutomationsOn = boostOn,
                minuteOfDay = minuteOfDay,
                daytimeBypass = bypass,
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
                longDelta = longDelta,
                iob = iob,
                smbCount20 = smbCount20(now),
                steps5 = steps5,
                steps30 = steps30,
            )
        ) {
            runMarks.mark(RunMark.BOLUS_GIVEN_MILD_FAILSAFE, now)
            mildFailsafeThisCycle = true
            if (bg < 106.2) preferences.put(BooleanNonKey.ApsAutoIsfMildOffsetZeroActive, true)
            if (activity > 0.0) {
                applyBoostRaise(boostRaises(strong = false, caution = false), boostedDeliveryRatio(mildBase, strong = false, caution = false, activity = activity))
            }
            activityFactorNote(activity)?.let { carePortalNote(it) }
            startMildHoldTarget()
            sendAutoSms("BolusGivenMildFailsafe: g=${decimals(bg / 18.016, 1)} IOB=${decimals(iob, 2)} (no SMB in 20min despite confirmed rise)", noteTag = true)
            carePortalNote("BMildFS", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "BolusGivenMildFailsafe marked")
        } else if (blocked) {
            if (runMarks.ready(RunMark.BOLUS_GIVEN_BG3_BLOCK, 15, now)) {
                carePortalNote("GivBlk")
                runMarks.mark(RunMark.BOLUS_GIVEN_BG3_BLOCK, now)
            }
            aapsLogger.debug(LTag.APS, "BolusGiven bg3 suppressed")
        }
        if (not50RecentlyShouldFire(
                ready = runMarks.ready(RunMark.NOT50_RECENTLY, 5, now),
                profilePercent = profilePercent,
                lowBgRecent = statesOn && states().inState("LowBG", "50recent"),
                delta = delta,
                bg = bg,
            )
        ) {
            applyNot50Clear()
            runMarks.mark(RunMark.NOT50_RECENTLY, now)
            carePortalNote("No50")
            aapsLogger.debug(LTag.APS, "Not50Recently cleared")
        }
        val iobThNow = preferences.get(IntKey.ApsAutoIsfIobThPercent)
        if (iobThDaytimeFloorShouldFire(
                ready = runMarks.ready(RunMark.IOB_TH_DAYTIME_FLOOR, 30, now),
                minuteOfDay = minuteOfDay,
                profilePercent = profilePercent,
                lowBgClear = statesOn && states().inState("LowBG", "NO50rec"),
                steroidsOff = statesOn && (steroidsUseTierC() || states().inState("Steroids", "Steroids Off")),
                tempTargetSet = tempTargetSet,
                iobTh = iobThNow,
                bg = bg,
                delta = delta,
            )
        ) {
            val iobBaseline = preferences.get(IntKey.ApsAutoIsfIobThPercentNormal)
            if (70 <= iobBaseline) {
                raiseIobTh(70)
                runMarks.mark(RunMark.IOB_TH_DAYTIME_FLOOR, now)
                sendAutoSms("iobTHfloor: iobTH ${iobThNow}->70%", noteTag = true)
                carePortalNote("THfloor", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "iobTH daytime floor $iobThNow -> 70")
            } else {
                aapsLogger.debug(LTag.APS, "iobTH daytime floor left $iobThNow, 70 is above the baseline")
            }
        }
        // 2026-11-27, per explicit request (same as 3426): the Steroid-day floor, see steroidIobThFloorTarget
        steroidIobThFloorTarget(
            ready = runMarks.ready(RunMark.STEROID_IOB_TH_FLOOR, 30, now),
            minuteOfDay = minuteOfDay,
            profilePercent = profilePercent,
            lowBgClear = statesOn && states().inState("LowBG", "NO50rec"),
            tempTargetSet = tempTargetSet,
            steroidLevel = steroidTierIobTh(),
            iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
            bg = bg,
            delta = delta,
        )?.let { level ->
            val before = preferences.get(IntKey.ApsAutoIsfIobThPercent)
            preferences.put(IntKey.ApsAutoIsfIobThPercent, level)
            runMarks.mark(RunMark.STEROID_IOB_TH_FLOOR, now)
            sendAutoSms("steroid iobTHfloor: iobTH $before->$level%", noteTag = true)
            carePortalNote("THstr", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Steroid iobTH floor $before -> $level")
        }
        val extraBlock = extra50Block(
            ready = runMarks.ready(RunMark.EXTRA50, 5, now),
            profilePercent = profilePercent,
            lowBgClear = statesOn && states().inState("LowBG", "NO50rec"),
            mjNotRemaining = statesOn && !states().inState("MJ", "NOMJremains"),
            minuteOfDay = minuteOfDay,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
        )
        if (extraBlock != null) {
            val iobBaseline = preferences.get(IntKey.ApsAutoIsfIobThPercentNormal)
            if (50 <= iobBaseline) raiseIobTh(50)
            applyExtra50State()
            runMarks.mark(RunMark.EXTRA50, now)
            sendAutoSms("Extra50% [b$extraBlock]: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)}", noteTag = true)
            carePortalNote("X50-$extraBlock", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Extra50 block $extraBlock")
        }
        applyShowerAndPodAge(
            now = now,
            minuteOfDay = minuteOfDay,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            profilePercent = profilePercent,
            cob = cob,
            statesOn = statesOn,
        )
        val usualBlock = usual2Block(
            ready = runMarks.ready(RunMark.USUAL2, 5, now),
            profilePercent = profilePercent,
            tempTargetSet = tempTargetSet,
            iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            steroidsOff = statesOn && (steroidsUseTierC() || states().inState("Steroids", "Steroids Off")),
            minuteOfDay = minuteOfDay,
            steps60 = steps60(now),
            steps180 = steps180(now),
            cob = cob,
            earlyAfterShower = shower12OpensUsual2(runMarks.minutesAgo(RunMark.SHOWER12, now)),
        )
        if (usualBlock != null) {
            val usualTh = preferences.get(IntKey.ApsAutoIsfIobThPercent)
            runMarks.mark(RunMark.USUAL2, now)
            applyUsual2(now)
            // 2026-11-27, per explicit request: after a Set50 from Standard, Usual2 puts Standard back in the daytime (as on 3426)
            // 2026-11-29, per explicit request: and a pending Steroid two-tier drop puts the saved Steroid tier back instead
            val set50Back = set50StandardName(now, minuteOfDay)
            val steroidBack = steroidDropResumeName(set50Back)
            (steroidBack ?: set50Back)?.let {
                val written = writeNamedPercent(
                    now, it, 100, 0,
                    if (steroidBack != null) "AutoISF: Usual2 back to Steroid tier" else "AutoISF: Usual2 back to Standard",
                    endsReduction = true
                )
                if (written && steroidBack != null) clearSteroidDropResume()
            }
            sendAutoSms("Usual2forTH [b$usualBlock]: g=${decimals(bg / 18.016, 1)} iobTH=$usualTh", noteTag = true)
            carePortalNote("UsuIP-$usualBlock", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Usual2 block $usualBlock")
        } else if (preferences.get(StringNonKey.ApsAutoIsfSteroidDropResumeProfile).isNotBlank() || pendingSet50Steroid(now) != null) {
            // 2026-11-29, per explicit request: Usual2 itself never runs on Steroids (Steroids-Off and iobTH gates), so the same
            // conditions without those two gates put the saved Steroid tier back. Nothing else of Usual2 is applied.
            // 2026-11-30, per explicit request (same as 3426): also the Steroid tier profile a Set50 saved, after a Set50 that
            // ended overnight (see set50SteroidResume).
            val steroidBlock = usual2Block(
                ready = runMarks.ready(RunMark.USUAL2, 5, now),
                profilePercent = profilePercent,
                tempTargetSet = tempTargetSet,
                iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
                steroidsOff = false,
                minuteOfDay = minuteOfDay,
                steps60 = steps60(now),
                steps180 = steps180(now),
                cob = cob,
                earlyAfterShower = shower12OpensUsual2(runMarks.minutesAgo(RunMark.SHOWER12, now)),
                ignoreSteroidGates = true,
            )
            if (steroidBlock != null) {
                val dropBack = steroidDropResumeName(null)
                dropBack?.let { back ->
                    if (writeNamedPercent(now, back, 100, 0, "AutoISF: Usual2 back to Steroid tier", reassertSame = true, endsReduction = true)) {
                        runMarks.mark(RunMark.USUAL2, now)
                        clearSteroidDropResume()
                        sendAutoSms("SteroidBack [b$steroidBlock]: g=${decimals(bg / 18.016, 1)} -> $back", noteTag = true)
                        carePortalNote("StBack-$steroidBlock", smsText = lastSmsText)
                        aapsLogger.debug(LTag.APS, "Steroid two-tier drop restored to $back (Usual2 block $steroidBlock)")
                    }
                }
                if (dropBack == null) pendingSet50Steroid(now)?.let { back ->
                    if (writeNamedPercent(now, back, 100, 0, "AutoISF: Usual2 back to Set50 Steroid tier", reassertSame = true, endsReduction = true)) {
                        preferences.put(LongNonKey.ApsAutoIsfSet50FromStandardAt, 0L)
                        preferences.put(StringNonKey.ApsAutoIsfSet50ResumeProfile, "")
                        runMarks.mark(RunMark.USUAL2, now)
                        sendAutoSms("Set50 SteroidBack [b$steroidBlock]: g=${decimals(bg / 18.016, 1)} -> $back", noteTag = true)
                        carePortalNote("S50Bk-$steroidBlock", smsText = lastSmsText)
                        aapsLogger.debug(LTag.APS, "Set50 Steroid profile restored to $back (Usual2 block $steroidBlock)")
                    }
                }
            }
        }
        checkHypoAlarms(
            now = now,
            minuteOfDay = minuteOfDay,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            rawDelta5 = rawDelta5,
            iob = iob,
            cob = cob,
            steps30 = steps30,
            lastBolusMin = lastBolusMin,
            markState = true,
        )
    }

    /**
     * AlarmHypo1 and AlarmHypo2: the SMS, the phone alerts and the graph marks. [markState] false (coded automations off)
     * still alerts, but writes no AlarmRecent or LowBG state, so nothing that reads the alarm acts on it.
     */
    private suspend fun checkHypoAlarms(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        rawDelta5: Double,
        iob: Double,
        cob: Double,
        steps30: Int,
        lastBolusMin: Int,
        markState: Boolean,
    ) {
        // HP2 uses the UKF 5 minute change. HP1 uses the plain Libre 5 minute change, so the
        // two predictions are not the same number. A bolus or carbs in the last 20 minutes
        // closes only this prediction branch. The acceleration weight is not lowered here.
        val acceNow = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
        val hp = rawDelta5.takeIf { it > -9000.0 }?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) }
        val hp1 = rawDelta5MinMgdl(now)?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) }
        val recentBolusOrCarbs = lastBolusMin < 20
        val hypo1 = alarmHypo1ShouldFire(
            ready = runMarks.ready(RunMark.ALARM_HYPO_1, 15, now) && (runMarks.ready(RunMark.ALARM_HYPO_ANY, 15, now) || bg < 54.0),
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            acceWeight = acceNow,
            minuteOfDay = minuteOfDay,
            steps60 = steps60(now),
            hp = hp,
            hp1 = hp1,
            recentBolusOrCarbs = recentBolusOrCarbs,
        )
        val hypo2 = alarmHypo2ShouldFire(
            ready = runMarks.ready(RunMark.ALARM_HYPO_2, 15, now) && runMarks.ready(RunMark.ALARM_HYPO_ANY, 15, now) && !hypo1,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            acceWeight = acceNow,
            steps30 = steps30,
            hp = hp,
            hp1 = hp1,
            recentBolusOrCarbs = recentBolusOrCarbs,
        )
        if (hypo1 || hypo2) {
            // 2026-10-07, per explicit request: an alarm between 01:00 and 07:00, or with 60 minute steps over 1000, is not
            // marked at all (no saved time, no AlarmRecent or LowBG state), so nothing that reads the alarm can act on it.
            // The 15 minute run marks are still set, so this is evaluated and logged once per 15 minutes, not every loop.
            val blocked = !virtualAlarmPhone() && hypoTierDropBlocked(minuteOfDay, steps60(now))
            if (!blocked && markState) markHypoAlarm(now, bg)
            if (hypo1) sendAlarmHypoSms(now, minuteOfDay, bg, delta, hp, hp1, iob, cob, StringKey.SmsAlarmHypo1Numbers)
            if (hypo2) sendAlarmHypoSms(now, minuteOfDay, bg, delta, hp, hp1, iob, cob, StringKey.SmsAlarmHypo2Numbers)
            // 2026-10-09, per explicit request (the same as 3426): the urgent alert and the graph marks. AlarmHypo1 gives H4 and AlarmHypo2
            // gives A4, both silent between 22:00 and 07:30; AlarmHypo2 then also gives an H4 alert at any hour. The graph marks are
            // always added, so the event is visible in the morning.
            val alarmQuiet = timeWindowContains(minuteOfDay, 22, 0, 7, 30)
            if (hypo1) {
                if (!alarmQuiet) phoneAlert("H4")
                addGraphAnnouncement("_____H4")
            }
            if (hypo2) {
                if (!alarmQuiet) phoneAlert("A4")
                addGraphAnnouncement("__________A4")
                phoneAlert("H4")
                addGraphAnnouncement("H4")
            }
            if (hypo1) runMarks.mark(RunMark.ALARM_HYPO_1, now)
            if (hypo2) runMarks.mark(RunMark.ALARM_HYPO_2, now)
            runMarks.mark(RunMark.ALARM_HYPO_ANY, now)
            aapsLogger.debug(LTag.APS, "AlarmHypo ${if (blocked) "not marked (01:00-07:00 or steps60 over 1000)" else "marked"} 1=$hypo1 2=$hypo2")
        }
    }

    // Between 02:00 and 04:00, a flat high on the Low profile can move to the Standard profile for 60 minutes.
    // The duration factor must be above 2.5 and higher than the other factors. No SMB in the last 30 minutes.
    private suspend fun applyOvernightDuraRescue(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        shortDelta: Double,
        longDelta: Double,
        factors: AutoIsfFactors,
        smbSum30: Double,
        statesOn: Boolean,
    ) {
        if (!factors.recorded) return
        val lowName = preferences.get(StringKey.ApsAutoIsfLowProfileName)
        val standardName = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
        val fire = overnightDuraRescueShouldFire(
            ready = runMarks.ready(RunMark.OVERNIGHT_DURA_RESCUE, 60, now),
            rescueActive = preferences.get(LongNonKey.ApsAutoIsfOvernightRescueUntil) > now,
            minuteOfDay = minuteOfDay,
            onLowProfile = lowName.isNotBlank() && profileFunction.getOriginalProfileName() == lowName,
            bg = bg,
            shortDelta = shortDelta,
            longDelta = longDelta,
            duraIsf = factors.duraIsf,
            finalIsf = factors.finalIsf,
            acceIsf = factors.acceIsf,
            bgIsf = factors.bgIsf,
            ppIsf = factors.ppIsf,
            smbSum30 = smbSum30,
            lowBgRecent = !statesOn || states().inState("LowBG", "50recent"),
        )
        if (!fire) return
        if (standardName.isBlank() || profileFunction.getOriginalProfileName() == standardName) {
            aapsLogger.debug(LTag.APS, "Overnight dura rescue: no standard profile to switch to")
            return
        }
        val iCfg = profileFunction.getRunningOrRequestedICfg()
        val store = profileRepository.profile.value
        if (iCfg == null || store == null || store.getSpecificProfile(standardName) == null) {
            aapsLogger.debug(LTag.APS, "Overnight dura rescue: standard profile is not in the store")
            return
        }
        val switched = profileFunction.createProfileSwitch(
            profileStore = store,
            profileName = standardName,
            durationInMinutes = 60,
            percentage = 100,
            timeShiftInHours = 0,
            timestamp = now,
            action = Action.PROFILE_SWITCH,
            source = Sources.Automation,
            note = "AutoISF: overnight dura rescue",
            listValues = listOf(
                ValueWithUnit.SimpleString(standardName),
                ValueWithUnit.Percent(100),
                ValueWithUnit.Minute(60)
            ),
            iCfg = iCfg,
        ) != null
        if (!switched) {
            aapsLogger.debug(LTag.APS, "Overnight dura rescue did not write a switch")
            return
        }
        preferences.put(LongNonKey.ApsAutoIsfOvernightRescueUntil, now + 60 * 60_000L)
        runMarks.mark(RunMark.OVERNIGHT_DURA_RESCUE, now)
        sendAutoSms("OvernightDuraRescue: g=${decimals(bg / 18.0182, 1)} duraISF=${decimals(factors.duraIsf, 2)} finalISF=${decimals(factors.finalIsf, 2)} -> Standard 60min", noteTag = true)
        carePortalNote("DuraRsc", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Overnight dura rescue -> $standardName for 60 min")
    }

    // A confirmed overnight rise moves to the Standard profile for 65 minutes.
    // 2026-12-29, per explicit request: was 30 minutes, which is less than the 60 minute throttle above, so every hour
    // held a 30 minute gap back on the Low profile. On 29 December Live it switched at 02:21:49, let go at 02:51:49, and
    // glucose went from 7.8 to 10.0 before it could run again at 03:21:49. 65 is five more than the throttle, so the next
    // switch lands before this one ends. A duration is kept rather than dropped, so an expiry still returns the profile
    // if nothing else does.
    // Profile is marked HnAM. The IOB threshold and the acceleration weight stay as they are.
    private suspend fun applyHighNight(
        now: Long,
        minuteOfDay: Int,
        tempTargetSet: Boolean,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        statesOn: Boolean,
    ) {
        if (!highNightShouldFire(
                ready = runMarks.ready(RunMark.HIGH_NIGHT, 60, now),
                tempTargetSet = tempTargetSet,
                steroidsOff = statesOn && (steroidsUseTierC() || states().inState("Steroids", "Steroids Off")),
                minuteOfDay = minuteOfDay,
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
                longDelta = longDelta,
            )
        ) return
        val standardName = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
        val alreadyThere = standardName.isNotBlank() && profileFunction.getOriginalProfileName() == standardName
        val switched = alreadyThere || switchToStandardFor(standardName, 65, now)
        if (!switched) {
            aapsLogger.debug(LTag.APS, "High night: standard profile was not switched")
            return
        }
        val store = states()
        if (statesOn && store.hasStateValues("Profile")) store.setState("Profile", "HnAM")
        runMarks.mark(RunMark.HIGH_NIGHT, now)
        sendAutoSms("HighNight00AM: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)} sd=${decimals(shortDelta / 18.016, 2)} ld=${decimals(longDelta / 18.016, 2)}", noteTag = true)
        carePortalNote("HnAM", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "High night -> $standardName for 65 min")
    }

    // A stable or rising glucose on a Low-family profile moves to Standard at the same A, B, or C letter.
    // The letter comes from the running profile name, so a stale Low Current name cannot block it.
    // The acceleration weight goes back to 0.50. From 07:00 until midnight. Profile stays at 100%.
    private suspend fun applyBasalUp(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        profilePercent: Int,
        statesOn: Boolean,
        shortDelta: Double,
        tempTargetSet: Boolean,
        hp1: Double?,
    ) {
        val store = states()
        val cannula = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)
        val podHours = if (cannula == null) null else (now - cannula.timestamp) / 3_600_000.0
        val ready = runMarks.ready(RunMark.BASAL_UP, 5, now)
        val steps5 = steps5(now)
        val steps15 = steps15(now)
        val steps60 = steps60(now)
        val steps30 = steps30(now)
        val onLowFamily = runningOnLowLadder(
            profileFunction.getOriginalProfileName(),
            preferences.get(StringKey.ApsAutoIsfLowProfileName).trim(),
            lowLadderNames(),
        )
        val mj3 = statesOn && store.inState("MJ", "MJ3")
        val noMjRemains = statesOn && store.inState("MJ", "NOMJremains")
        // Read before the call, not inside its arguments (2026-11-22): a suspend call there made ART reject this class (VerifyError).
        val steps180Now = steps180(now)
        if (!basalUpShouldFire(
                ready = ready, bg = bg, delta = delta, profilePercent = profilePercent, minuteOfDay = minuteOfDay,
                steps5 = steps5, steps15 = steps15, steps60 = steps60, steps30 = steps30, podHours = podHours,
                onLowFamily = onLowFamily, mj3 = mj3, noMjRemains = noMjRemains, steps180 = steps180Now,
            )
        ) {
            // BsUpAM (2026-12-03, per explicit request): the morning path, see basalUpMorningShouldFire. Inputs read first, not
            // inside the call's arguments (the 2026-11-22 VerifyError note above).
            val mjGateOpen = basalUpMjGateOpen(minuteOfDay, podHours, mj3, noMjRemains)
            val stepBrake = basalUpStepBrake(steps5, steps15, steps30, steps60, steps180Now)
            val steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off"))
            val low3hMgdl = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 180 * 60_000L, now, ascending = false).minOfOrNull { it.value }
            val readyAm = runMarks.ready(RunMark.BASAL_UP_AM, 240, now)
            if (basalUpMorningShouldFire(
                    ready = readyAm, bg = bg, delta = delta, shortDelta = shortDelta, profilePercent = profilePercent,
                    minuteOfDay = minuteOfDay, stepBrake = stepBrake, onLowFamily = onLowFamily, mjGateOpen = mjGateOpen,
                    steroidsOff = steroidsOff, tempTargetSet = tempTargetSet, low3hMgdl = low3hMgdl, hp1 = hp1,
                    targetBgOffsetMmol = determineBasalAutoISF.lastTargetBgOffsetMgdl / Constants.MMOLL_TO_MGDL,
                )
            ) {
                // 2026-12-25, per explicit request: only claim this fired when the switch was allowed. The weight, the mark, the
                // SMS and the note used to run even when the switch was refused, so a refused BsUpAM said it had worked and had no
                // second chance that morning. Nothing is marked here, so the next loop run tries again.
                if (!switchToStandardAtSharedTier(now, automation = "BsUpAM")) {
                    aapsLogger.debug(LTag.APS, "BsUpAM: the Standard switch was refused - not marked, will try again")
                    return
                }
                preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
                runMarks.mark(RunMark.BASAL_UP_AM, now)
                sendAutoSms(
                    "BsUpAM: g=${decimals(bg / Constants.MMOLL_TO_MGDL, 1)} d=${decimals(delta / Constants.MMOLL_TO_MGDL, 2)} " +
                        "sd=${decimals(shortDelta / Constants.MMOLL_TO_MGDL, 2)} HP1=${decimals(hp1 ?: 0.0, 1)} " +
                        "low3h=${decimals((low3hMgdl ?: 0.0) / Constants.MMOLL_TO_MGDL, 1)}",
                    noteTag = true
                )
                carePortalNote("BsUpAM", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "BsUpAM -> standard at 100%, acceleration weight 0.50")
                return
            }
            // 2026-10-08, per explicit request: tell the user when ONLY the MJ and pod condition held BasalUp back, at most once
            // every 30 minutes. 8 Oct 11:12-12:25 it stayed closed for over an hour with MJ left on "MJ active". Note only.
            if (basalUpHeldByMjGate(
                    ready = ready, bg = bg, delta = delta, profilePercent = profilePercent, minuteOfDay = minuteOfDay,
                    steps5 = steps5, steps15 = steps15, steps60 = steps60, steps30 = steps30, podHours = podHours,
                    onLowFamily = onLowFamily, mj3 = mj3, noMjRemains = noMjRemains, steps180 = steps180Now,
                ) && !config.AAPSCLIENT && activePlugin.activePump is VirtualPump && // 2026-10-08, per explicit request: Virtual only
                runMarks.ready(RunMark.BASAL_UP_HELD_ALERT, 30, now)
            ) {
                runMarks.mark(RunMark.BASAL_UP_HELD_ALERT, now)
                carePortalNote("BsHeld")   // 2026-10-08, per explicit request: a CarePortal note with the alert
                val mjNow = store.getState("MJ").ifBlank { "unknown" }
                notificationManager.post(
                    id = NotificationId.AUTOISF_NOTE,
                    text = "BsUp held back: MJ is \"$mjNow\" (needs NOMJremains or MJ3, or 12:00-18:00, or pod age 72h+ or 6h-). " +
                        "BG ${decimals(bg / Constants.MMOLL_TO_MGDL, 1)} rising ${decimals(delta / Constants.MMOLL_TO_MGDL, 2)}, " +
                        "pod ${podHours?.let { decimals(it, 0) + "h" } ?: "unknown"}. Note only.",
                    validMinutes = 30
                )
            }
            return
        }
        // 2026-12-25, per explicit request: the same fix as BsUpAM above. The weight, the SMS, the note and the run mark used to
        // run even when switchToStandardAtSharedTier refused, so a refused BsUp said it had worked. Nothing is marked here, so the
        // next loop run tries again.
        if (!switchToStandardAtSharedTier(now, automation = "BasalUp")) {
            aapsLogger.debug(LTag.APS, "BasalUp: the Standard switch was refused - not marked, will try again")
            return
        }
        preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
        runMarks.mark(RunMark.BASAL_UP, now)
        sendAutoSms("BasalUp Acce", noteTag = true)
        carePortalNote("BsUp", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "BasalUp -> standard at 100%, acceleration weight 0.50")
    }

    // A mild rise with no SMB for 10 minutes clears a temp target and forces the target offset to 0.
    // The clock keeps running when the release itself is not allowed. One SMB or a flat delta resets it.
    private suspend fun applyPersistentRise(
        now: Long,
        minuteOfDay: Int,
        delta: Double,
        bg: Double,
        tempTargetSet: Boolean,
        statesOn: Boolean,
        steps5: Int,
        steps30: Int,
    ) {
        val holding = delta >= 1.8 && smbCount5(now) <= 0
        val startedAt = preferences.get(LongNonKey.ApsAutoIsfPersistentRiseStartedAt)
        val clock = persistentRiseClock(holding, startedAt, now)
        if (clock.startedAt != startedAt) {
            preferences.put(LongNonKey.ApsAutoIsfPersistentRiseStartedAt, clock.startedAt)
        }
        // 2026-10-28, per explicit request: not while a carb entry is under 45 min old. Right after a meal that the wizard
        // covered, no SMB is expected, not a stuck loop. 28 Oct Live: PstRs at 30 min, then about 1.05 U of SMB in 4 min,
        // then BG fell from 8.9 to 3.7.
        if (minutesSinceLastMealEvent(now) < MEAL_BOOST_CAP_MINUTES) return
        val lowName = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        if (!persistentRiseShouldFire(
                ready = runMarks.ready(RunMark.PERSISTENT_RISE, 5, now),
                boostOn = preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled),
                minuteOfDay = minuteOfDay,
                daytimeBypass = newPodHighBypass(now, bg) || runMarks.recent(RunMark.USUAL2, 90, now),
                holding = holding,
                persistentMinutes = clock.persistentMinutes,
                onLowCurrent = profileFunction.getOriginalProfileName() == lowName,
                mjCycleOn = statesOn && !states().inState("MJ", "NOMJremains"),
                steps5 = steps5,
                steps30 = steps30,
            )
        ) return
        if (tempTargetSet) {
            persistenceLayer.cancelCurrentTemporaryTargetIfAny(
                timestamp = now,
                action = Action.CANCEL_TT,
                source = Sources.Automation,
                note = "AutoISF: persistent rise",
                listValues = emptyList(),
            )
        }
        preferences.put(BooleanNonKey.ApsAutoIsfMildOffsetZeroActive, true)
        preferences.put(LongNonKey.ApsAutoIsfPersistentRiseStartedAt, 0L)
        runMarks.mark(RunMark.PERSISTENT_RISE, now)
        sendAutoSms("PersistentRiseRelease: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)} (${clock.persistentMinutes.toInt()}min sustained, no SMB)", noteTag = true)
        carePortalNote("PstRs", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Persistent rise release, offset zero, ${clock.persistentMinutes.toInt()} min")
    }

    // Plateau brakes. Night and day set a 4.0 mmol target for 2 minutes and raise the pp weight.
    // Dawn sets a 4.2 mmol target only. Each one waits 30 minutes after the others.
    // A fast IOB rise, or a delta that leaves the plateau, cancels that brake's own target.
    private suspend fun applyHighBrakes(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        ukfDelta5: Double?,
        ukfDelta15: Double?,
        factors: AutoIsfFactors,
        iob: Double,
        cob: Double,
        rawDelta5: Double?,
        statesOn: Boolean,
    ) {
        val store = states()
        val active = persistenceLayer.getTemporaryTargetActiveAt(now)
        val twilightAt = preferences.get(LongNonKey.ApsAutoIsfHiBrkTwilightTtAt)
        val plan = highBrakePlan(
            HighBrakeSnapshot(
                minuteOfDay = minuteOfDay,
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
                longDelta = longDelta,
                ukfDelta5 = ukfDelta5,
                ukfDelta15 = ukfDelta15,
                factorsReady = factors.recorded,
                duraIsf = factors.duraIsf,
                acceIsf = factors.acceIsf,
                bgIsf = factors.bgIsf,
                ppIsf = factors.ppIsf,
                hp1Mmol = rawDelta5?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) },
                iobChange5 = iobAt(now) - iobAt(now - 5 * 60_000L),
                ttLowMgdl = active?.lowTarget,
                steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
                nightReady30 = runMarks.ready(RunMark.HIGH_EVE_NIGHT_BRAKE, 30, now),
                dayReady30 = runMarks.ready(RunMark.HIGH_DAYTIME_BRAKE, 30, now),
                twilightReady30 = runMarks.ready(RunMark.HI_BRK_TWILIGHT, 30, now),
                twilightReady15 = runMarks.ready(RunMark.HI_BRK_TWILIGHT, 15, now),
                nightMarkedWithin6 = runMarks.recent(RunMark.HIGH_EVE_NIGHT_BRAKE, 6, now),
                dayMarkedWithin6 = runMarks.recent(RunMark.HIGH_DAYTIME_BRAKE, 6, now),
                twilightOwn = twilightAt > 0L && active?.timestamp == twilightAt,
                mj3OrNoMj = statesOn && (store.inState("MJ", "MJ3") || store.inState("MJ", "NOMJremains")),
                lowBg50Recent = statesOn && store.inState("LowBG", "50recent"),
                daytimeBypass = newPodHighBypass(now, bg) || runMarks.recent(RunMark.USUAL2, 90, now),
            )
        )
        if (plan.cutNight || plan.cutDay || plan.cutTwilight) {
            persistenceLayer.cancelCurrentTemporaryTargetIfAny(
                timestamp = now,
                action = Action.CANCEL_TT,
                source = Sources.Automation,
                note = "AutoISF: high brake cut",
                listValues = emptyList(),
            )
            if (plan.cutNight) carePortalNote("HiBrkCut")
            if (plan.cutDay) carePortalNote("HiBrkDayCut")
            if (plan.cutTwilight) carePortalNote("HiBrkTwilightCut")
            aapsLogger.debug(LTag.APS, "High brake cut night=${plan.cutNight} day=${plan.cutDay} twilight=${plan.cutTwilight}")
        }
        if (plan.fireNight || plan.fireDayHigh || plan.fireDayMid) {
            preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
            startBrakeTarget(now, 72.1, "AutoISF: high brake 4.0")
            if (plan.fireNight) runMarks.mark(RunMark.HIGH_EVE_NIGHT_BRAKE, now)
            if (plan.fireDayHigh || plan.fireDayMid) runMarks.mark(RunMark.HIGH_DAYTIME_BRAKE, now)
            if (plan.fireNight || plan.fireDayHigh || plan.fireDayMid) {
                sendAutoSms("HighEveNightBrake: TT 4.0mmol@2min + ppWeight high, g=${decimals(bg / 18.016, 1)}", noteTag = true)
                carePortalNote("HiBrk", smsText = lastSmsText)
            }
            aapsLogger.debug(LTag.APS, "High brake fire night=${plan.fireNight} dayHigh=${plan.fireDayHigh} dayMid=${plan.fireDayMid}")
        }
        if (plan.fireTwilight) {
            startBrakeTarget(now, 4.2 * 18.0, "AutoISF: twilight brake 4.2")
            preferences.put(LongNonKey.ApsAutoIsfHiBrkTwilightTtAt, now)
            runMarks.mark(RunMark.HI_BRK_TWILIGHT, now)
            sendAutoSms("HiBrkTwilight: TT 4.2mmol@2min, g=${decimals(bg / 18.016, 1)}", noteTag = true)
            carePortalNote("HiBrkTwilight", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Twilight brake, 4.2 mmol for 2 min")
        }
    }

    // Carbs must stay at 5 g or more for 45 minutes before the evening cap relaxes to 60%.
    // The clock is forgotten when the app process stops.
    private fun cobHasStayedUp(now: Long, cob: Double): Boolean {
        if (cob >= 5.0) {
            if (cobSustainedSince == 0L) cobSustainedSince = now
        } else {
            cobSustainedSince = 0L
        }
        if (cobSustainedSince <= 0L) return false
        return (now - cobSustainedSince) / 60_000.0 >= 45.0
    }

    // Stuck high, poor response, and the unexplained-high backstop run before the night ceiling.
    // The tier C revert is not throttled. OffHighProf runs before NightAcce so a later night write can replace it.
    private suspend fun applyRescue(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        profilePercent: Int,
        cob: Double,
        iob: Double,
        maxIob: Double,
        targetBg: Double,
        statesOn: Boolean,
    ) {
        val steps5 = steps5(now)
        val steps30 = steps30(now)
        val steps60 = steps60(now)
        val store = states()
        val ukf = ukfRawNow(now)
        val hp = ukf.delta5?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) }
        val stuckHighReady = runMarks.ready(RunMark.STUCK_HIGH, 30, now)
        // Only in the home time zone (same as 3426). 2026-12-27, per explicit request: the Monday to Thursday half is gone,
        // because glucose does not know it is a weekend. See the 3426 copy for the live case that showed it.
        val homeRoutine = inHomeZoneNow(now)
        val branch = stuckHighBranch(
            ready = stuckHighReady,
            bg = bg,
            iob = iob,
            maxIob = maxIob,
            hp = hp,
            nightRising = minuteInWindow(minuteOfDay, 20 * 60, 6 * 60) && shortDelta > 0.0 && longDelta > 0.0,
            delta = delta,
            shortDelta = shortDelta,
            steps5 = steps5,
            steps30 = steps30,
            steps60 = steps60,
            homeRoutine = homeRoutine,
        )
        val blockReason = stuckHighBlockReason(iob, maxIob, delta, shortDelta, steps5, steps30, steps60, homeRoutine)
        if (stuckHighReady && hp != null && bg >= 153.1 && blockReason != null && runMarks.ready(RunMark.STUCK_HIGH_BLOCK_NOTE, 30, now)) {
            aapsLogger.debug(LTag.APS, "Stuck high blocked ($blockReason): g=${decimals(bg / 18.0182, 1)} iob=${decimals(iob, 2)} S30=$steps30 S60=$steps60")
            carePortalNote("SHBlk")
            runMarks.mark(RunMark.STUCK_HIGH_BLOCK_NOTE, now)
        }
        val activeTt = persistenceLayer.getTemporaryTargetActiveAt(now)
        if (runMarks.ready(RunMark.FALL_RESCUE, 30, now) &&
            fallRescueDue(activeTt?.lowTarget, activeTt?.duration ?: 0L, iob, delta, steps30)
        ) {
            // Replaces the low TT in one step: startBrakeTarget does nothing while a TT is active.
            persistenceLayer.insertAndCancelCurrentTemporaryTarget(
                temporaryTarget = TT(
                    timestamp = now,
                    duration = T.mins(60).msecs(),
                    reason = TT.Reason.AUTOMATION,
                    lowTarget = 117.1 /* 6.5 mmol */,
                    highTarget = 117.1
                ),
                action = Action.TT,
                source = Sources.Automation,
                note = "AutoISF: fall rescue",
                listValues = listOf(
                    ValueWithUnit.TETTReason(TT.Reason.AUTOMATION),
                    ValueWithUnit.Mgdl(117.1),
                    ValueWithUnit.Minute(60)
                )
            )
            runMarks.mark(RunMark.FALL_RESCUE, now)
            carePortalNote("FalRs")
            val text = "FallRescue: BG ${decimals(bg / 18.0182, 1)} falling ${decimals(delta / 18.0182, 2)}/5min, " +
                "IOB ${decimals(iob, 2)}, S30 $steps30 -> TT 6.5 60min. Eat carbs?"
            sendAutoSms(text)
            phoneAlert(text)
        }
        applyActTtHighPause(now, bg, activeTt)
        if (branch == StuckHighBranch.RATIO) {
            val boosted = stuckHighRatio(smb_delivery_ratio, smb_delivery_ratio_max)
            if (!deliveryNear(smb_delivery_ratio, boosted)) {
                putBoostSmbRatio(boosted)
                smbBoostHoldUntil = now + 30 * 60_000L
                val ttSet = startBrakeTarget(now, targetBg, "AutoISF: stuck high ratio", 30)
                escalateToStuckHighTierC(now)
                runMarks.mark(RunMark.STUCK_HIGH, now)
                carePortalNote(if (ttSet) "SHRto" else "SHRto-noTT")
                startStuckHighPercent()
                sendAutoSms("StuckHighRescue [ratio]: g=${decimals(bg / 18.0182, 1)} HP2=${if (hp == null) "--" else decimals(hp, 2)} SMBdel -> ${decimals(boosted, 2)}")
                aapsLogger.debug(LTag.APS, "Stuck high ratio -> $boosted")
            }
        } else if (branch == StuckHighBranch.TARGET) {
            val ttSet = startBrakeTarget(now, rescueTargetMgdl(targetBg), "AutoISF: stuck high target", 30)
            escalateToStuckHighTierC(now)
            runMarks.mark(RunMark.STUCK_HIGH, now)
            carePortalNote(if (ttSet) "SHTgt" else "SHTgt-noTT")
            startStuckHighPercent()
            sendAutoSms("StuckHighRescue [target]: g=${decimals(bg / 18.0182, 1)} HP2=${if (hp == null) "--" else decimals(hp, 2)}")
            aapsLogger.debug(LTag.APS, "Stuck high target")
        }
        val recentBoost = runMarks.recent(RunMark.BOLUS_GIVEN_MILD, 3, now) ||
            runMarks.recent(RunMark.BOLUS_GIVEN_MILD_FAILSAFE, 3, now) ||
            runMarks.recent(RunMark.BOLUS_GIVEN, 3, now) ||
            runMarks.recent(RunMark.BOLUS_GIVEN_BG3, 3, now) ||
            runMarks.recent(RunMark.UAM_BST, 3, now)
        if (shouldLatchBigDose(lastCycleSmb, recentBoost) && lastCycleSmbAt > 0L) {
            lastBigDoseAt = lastCycleSmbAt
            lastBigDoseBg = bg
            lastBigDoseShort = shortDelta
        }
        if (lastBigDoseAt > 0L) {
            val stage = poorResponseStage(
                minutesSinceDose = (now - lastBigDoseAt) / 60_000.0,
                riseMgdl = bg - lastBigDoseBg,
                stillRising = delta > 0.0,
                noDecel = shortDelta >= lastBigDoseShort * 0.75,
                iobRoom = iob < 0.30 * maxIob,
                stage1Ready = runMarks.ready(RunMark.POOR_RESPONSE_1, 10, now),
                stage2Ready = runMarks.ready(RunMark.POOR_RESPONSE_2, 10, now),
            )
            if (stage == 1) {
                val boosted = poorResponseRatio(smb_delivery_ratio, smb_delivery_ratio_max)
                if (!deliveryNear(smb_delivery_ratio, boosted)) {
                    putBoostSmbRatio(boosted)
                    startBrakeTarget(now, targetBg, "AutoISF: poor response 1", 20)
                    runMarks.mark(RunMark.POOR_RESPONSE_1, now)
                    sendAutoSms("PoorResponseRescue [stage1]: SMBdel -> ${decimals(boosted, 2)}", noteTag = true)
                    carePortalNote("PRR1", smsText = lastSmsText)
                    aapsLogger.debug(LTag.APS, "Poor response stage 1 ratio -> $boosted")
                }
            } else if (stage == 2) {
                val stage2Ratio = stuckHighRatio(smb_delivery_ratio, smb_delivery_ratio_max)
                putBoostSmbRatio(stage2Ratio)
                startBrakeTarget(now, rescueTargetMgdl(targetBg), "AutoISF: poor response 2", 30)
                escalateToStuckHighTierC(now)
                runMarks.mark(RunMark.POOR_RESPONSE_2, now)
                sendAutoSms("PoorResponseRescue [stage2]: SMBdel -> ${decimals(stage2Ratio, 2)}", noteTag = true)
                carePortalNote("PRR2", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "Poor response stage 2")
            }
        }
        val mealNow = cob > 0.0 || runMarks.recent(RunMark.UAM_BST, 120, now)
        val tracked = nextUnexplainedHigh(
            now = now,
            highNow = bg > 144.1,
            mealNow = mealNow,
            since = preferences.get(LongNonKey.ApsAutoIsfUnexplainedHighSince),
            mealSeen = preferences.get(BooleanNonKey.ApsAutoIsfUnexplainedHighMealSeen),
        )
        preferences.put(LongNonKey.ApsAutoIsfUnexplainedHighSince, tracked.since)
        preferences.put(BooleanNonKey.ApsAutoIsfUnexplainedHighMealSeen, tracked.mealSeen)
        if (unexplainedHighIsSustained(now, tracked.since) && !tracked.mealSeen &&
            runMarks.ready(RunMark.UNEXPLAINED_HIGH, 30, now)
        ) {
            // 2026-12-26, per explicit request: the SMS, the note and the mark only when the escalation really happened. 26 Dec
            // on v3, 01:52 and 02:23 wrote UnHTC while reductionHolds refused it, so the trail claimed a tier change that never came.
            if (escalateToStuckHighTierC(now)) {
                runMarks.mark(RunMark.UNEXPLAINED_HIGH, now)
                sendAutoSms("UnexplainedHighTierC: g=${decimals(bg / 18.0182, 1)} high 2h+, no meal/UAM seen -> TierC", noteTag = true)
                carePortalNote("UnHTC", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "Unexplained high tier C")
            } else {
                aapsLogger.debug(LTag.APS, "Unexplained high tier C refused - not marked, will try again")
            }
        }
        // SustainedHighTierC (2026-12-24, per explicit request) -- see SustainedHigh.kt, which holds the rule.
        val sustainedSince = nextSustainedHigh(now, bg, preferences.get(LongNonKey.ApsAutoIsfSustainedHighSince))
        preferences.put(LongNonKey.ApsAutoIsfSustainedHighSince, sustainedSince)
        if (sustainedHighTierCDue(now, sustainedSince, hp) && runMarks.ready(RunMark.SUSTAINED_HIGH, 30, now)) {
            // 2026-12-26, per explicit request: the note and the mark only when the escalation really happened, as for UnHTC.
            if (escalateToStuckHighTierC(now)) {
                runMarks.mark(RunMark.SUSTAINED_HIGH, now)
                sendAutoSms(
                    "SustainedHighTierC: g=${decimals(bg / 18.0182, 1)} over 10.5 for 2h, HP2=${decimals(hp ?: 0.0, 2)} -> TierC",
                    noteTag = true
                )
                carePortalNote("HiTC", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "Sustained high tier C")
            } else {
                aapsLogger.debug(LTag.APS, "Sustained high tier C refused - not marked, will try again")
            }
        }
        revertStuckHighTierC(now, bg)
        // 2027-01-01, per explicit request: the release runs before the arming, not after it. Run the other way round, the
        // release read the roles the arming had just asked to change and stood the floor down in the same cycle. The guard
        // inside revertDayTierBFloor covers a switch written by any other rule; this order keeps the floor from doing it to
        // itself, which is the case that happened on the v3 app.
        revertDayTierBFloor(now, bg, minuteOfDay)
        applyDayTierBFloor(now, bg, shortDelta, longDelta, minuteOfDay)
        val offHigh = offHighBlock(
            ready = runMarks.ready(RunMark.OFF_HIGH, 30, now),
            minuteOfDay = minuteOfDay,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
            profilePercent = profilePercent,
            onLowProfile = profileFunction.getOriginalProfileName() == preferences.get(StringKey.ApsAutoIsfLowProfileName).trim(),
            ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
            steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
            nightHighTag = statesOn && store.inState("Profile", "HnAM"),
        )
        // 2026-11-27, per explicit request (same as 3426): not while a suspected compression low (CompSusp) holds. 27 Nov 02:29
        // Live: a compression drop 8.3 -> 6.0 set OffP-1 at 02:33 and Live stayed on Profile70 (Low Tier A) for the rest of the night.
        val compressionRecent = compressionHoldsAt(now)
        if (offHigh != null && compressionRecent) aapsLogger.debug(LTag.APS, "OffHighProf [b$offHigh] skipped: a suspected compression still holds")
        if (offHigh != null && !compressionRecent && offHighShouldAct(minuteOfDay, hp)) {
            val rescue = preferences.get(LongNonKey.ApsAutoIsfOvernightRescueUntil) > now
            if (!rescue) switchToLowAtSharedTier(now, "AutoISF: off high", 30)
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.18)
            preferences.put(IntKey.ApsAutoIsfIobThPercent, 18)
            if (statesOn && store.inState("Profile", "HnAM") && store.hasStateValues("Profile")) {
                store.setState("Profile", "C100")
            }
            runMarks.mark(RunMark.OFF_HIGH, now)
            sendAutoSms("OffHighProf [b$offHigh]: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)}", noteTag = true)
            carePortalNote("OffP-$offHigh", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "OffHighProf block $offHigh")
        }
    }

    /**
     * 2026-12-24, per explicit request: during the day, a rise above 8.0 mmol/L puts a floor of tier B under the profile
     * roles. On tier A it moves both roles up one rung and switches the running profile with them; on tier B or C it does
     * nothing. The tier it replaces is saved, and [revertDayTierBFloor] puts it back at the end of the day or once glucose
     * is under 7.5 mmol/L.
     *
     * Stuck high tier C needs no change for this: when it fires afterwards it reads the role in force, which is now tier B,
     * so tier B is what it saves and what it goes back to. The floor survives a tier C round trip.
     */
    private suspend fun applyDayTierBFloor(now: Long, bg: Double, shortDelta: Double, longDelta: Double, minuteOfDay: Int) {
        if (preferences.get(BooleanNonKey.ApsAutoIsfDayTierBFloorActive)) return
        if (reductionHolds(false, "day tier B floor")) return
        if (!dayTierBFloorDue(minuteOfDay, bg, shortDelta, longDelta)) return
        if (!runMarks.ready(RunMark.DAY_TIER_B_FLOOR, 30, now)) return
        // The same guards its neighbours use: no low in the last hour, no hypo alarm still unwinding, and no MJ tier limit.
        if (recentLowBgMgdl(now) < 72.1 /* 4.0 mmol */) {
            aapsLogger.debug(LTag.APS, "Day tier B floor skipped: a low in the last 60 min")
            return
        }
        val store = states()
        val statesOn = preferences.get(BooleanKey.AutomationStatesEnabled)
        if (statesOn && store.inState("AlarmHypo", "AlarmRecent") &&
            store.hasStateValues("MJ") && !store.inState("MJ", "NOMJremains")
        ) {
            aapsLogger.debug(LTag.APS, "Day tier B floor skipped: hypo alarm revert is active")
            return
        }
        if (mjTierLimitOn()) {
            aapsLogger.debug(LTag.APS, "Day tier B floor skipped: MJ ${states().getState("MJ")}")
            return
        }
        val lowRungs = lowLadderNames()
        val standardRungs = standardLadderNames()
        val currentLow = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val currentStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        // Only tier A has a floor to raise. Tier B is already at it and tier C is above it.
        if (sharedRoleLadderIndex(currentStandard, currentLow, standardRungs, lowRungs) > 0) return
        val targetLow = lowRungs.getOrNull(1)?.ifBlank { currentLow }.orEmpty()
        val targetStandard = standardRungs.getOrNull(1)?.ifBlank { currentStandard }.orEmpty()
        if (targetLow.isBlank() || targetStandard.isBlank()) return
        val profiles = profileRepository.profile.value ?: return
        if (profiles.getSpecificProfile(targetLow) == null || profiles.getSpecificProfile(targetStandard) == null) return
        val running = profileFunction.getOriginalProfileName()
        val role = configuredProfileRole(roleRunningName(running), standardRungs, lowRungs)
        val switchedTo = when {
            role != null -> if (role.low) targetLow else targetStandard
            running == currentLow && running != currentStandard -> targetLow
            running == currentStandard && running != currentLow -> targetStandard
            else -> ""
        }
        if (switchedTo.isNotBlank() && !switchToStandardFor(switchedTo, 0, now, "AutoISF: day tier B floor", reassertSame = true)) return
        // The rung, not the names (2026-12-24, per explicit request): the revert looks the names up again from the coded
        // profile settings, so re-picking one of them cannot leave it pointing at a profile you have replaced. The floor
        // only ever raises from tier A, so the rung it records is always 0.
        preferences.put(StringNonKey.ApsAutoIsfDayTierBFloorPrevRung, "0")
        preferences.put(StringNonKey.ApsAutoIsfDayTierBFloorPrevLow, "")
        if (switchedTo.isBlank()) writeSharedRoleNames(1, targetLow, targetStandard)
        preferences.put(BooleanNonKey.ApsAutoIsfDayTierBFloorActive, true)
        runMarks.mark(RunMark.DAY_TIER_B_FLOOR, now)
        sendAutoSms(
            "DayTierBFloor: g=${decimals(bg / 18.0182, 1)} sd=${decimals(shortDelta / 18.0182, 2)} -> tier B", noteTag = true
        )
        carePortalNote("TBFOn", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Day tier B floor on: Low=$targetLow Standard=$targetStandard, was $currentLow / $currentStandard")
    }

    /**
     * Takes the floor off and puts the saved tier back, at the end of the day window or once glucose is under 7.5 mmol/L,
     * whichever comes first. It only acts while the tier it set is still the one in force; a tier moved since makes it
     * stand down instead. A role changed by hand since the floor went on keeps its new value, and a saved name that is no
     * longer a stored profile is not written back (the same rules as the tier C revert).
     */
    private suspend fun revertDayTierBFloor(now: Long, bg: Double, minuteOfDay: Int) {
        if (!preferences.get(BooleanNonKey.ApsAutoIsfDayTierBFloorActive)) return
        if (reductionHolds(false, "day tier B floor off")) return
        // 2027-01-01, per explicit request: the switch that raises the tier returns as soon as it is requested, and the role
        // names are written later, by the effective-profile event. This function runs in the same cycle, right after the one
        // that arms the floor, so without this it reads the roles the floor has just left and stands the floor down every
        // time it arms. Live 1 Jan on the v3 app: the floor set at 16:05:59.537 and stood itself down at 16:05:59.906, which
        // left the roles at tier B with nothing able to release them, because the arming path only raises from tier A. Wait
        // a cycle for the write to land instead. See [PENDING_PROFILE_WRITE_MS].
        if (now - lastWrittenProfileAt < PENDING_PROFILE_WRITE_MS) return
        val raisedLow = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val raisedStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        // 2026-12-24, per explicit request: the floor only puts a tier back while the tier it set is still the one in
        // force. A tier moved since -- by hand, or by a hypo reset that drops every role to tier A -- wins, and the
        // floor just stands down. This runs before the glucose and day gates below, and must stay there -- see
        // dayTierBFloorStandsDown, which holds the rule and the run that showed why.
        val liveIndex = sharedRoleLadderIndex(raisedStandard, raisedLow, standardLadderNames(), lowLadderNames())
        if (dayTierBFloorStandsDown(liveIndex)) {
            preferences.put(BooleanNonKey.ApsAutoIsfDayTierBFloorActive, false)
            preferences.put(StringNonKey.ApsAutoIsfDayTierBFloorPrevRung, "")
            preferences.put(StringNonKey.ApsAutoIsfDayTierBFloorPrevLow, "")
            aapsLogger.debug(LTag.APS, "Day tier B floor stood down: role tier is now $liveIndex, not the tier B it set")
            return
        }
        if (!dayTierBFloorOver(minuteOfDay, bg)) return
        val dayOver = !inDayTierBFloorWindow(minuteOfDay)
        // The rung the roles sat on before the floor, and the names that rung holds now. A stored value that is not a
        // number comes from a build that kept names there: tier A is the safe read, and it is where the floor raises from.
        val savedRung = preferences.get(StringNonKey.ApsAutoIsfDayTierBFloorPrevRung).trim().toIntOrNull()?.coerceIn(0, 2) ?: 0
        val savedLow = lowLadderNames().getOrNull(savedRung).orEmpty().trim()
        val savedStandard = standardLadderNames().getOrNull(savedRung).orEmpty().trim()
        val store = profileRepository.profile.value ?: return
        // tierCRoleRestorable is not only about tier C: it asks whether the live role still holds what the automation gave
        // it, so the third argument is the rung this automation wrote, tier B.
        val restoredLow = savedLow.takeIf {
            tierCRoleRestorable(it, raisedLow, lowLadderNames().getOrNull(1).orEmpty(), store.getSpecificProfile(it) != null)
        }.orEmpty()
        val restoredStandard = savedStandard.takeIf {
            tierCRoleRestorable(it, raisedStandard, standardLadderNames().getOrNull(1).orEmpty(), store.getSpecificProfile(it) != null)
        }.orEmpty()
        if (savedLow.isNotBlank() && restoredLow.isBlank()) aapsLogger.debug(LTag.APS, "Day tier B floor off: kept Low=$raisedLow, saved $savedLow not restored")
        if (savedStandard.isNotBlank() && restoredStandard.isBlank()) aapsLogger.debug(LTag.APS, "Day tier B floor off: kept Standard=$raisedStandard, saved $savedStandard not restored")
        val running = profileFunction.getOriginalProfileName()
        val switchedTo = when {
            running == raisedLow && restoredLow.isNotBlank() -> restoredLow
            running == raisedStandard && restoredStandard.isNotBlank() -> restoredStandard
            else -> ""
        }
        if (switchedTo.isNotBlank() && !switchToStandardFor(switchedTo, 0, now, "AutoISF: day tier B floor off", reassertSame = true)) return
        val newLow = restoredLow.ifBlank { raisedLow }
        val newStandard = restoredStandard.ifBlank { raisedStandard }
        if (switchedTo.isBlank()) writeSharedRoleNames(sharedRoleLadderIndex(newStandard, newLow, standardLadderNames(), lowLadderNames()), newLow, newStandard)
        preferences.put(BooleanNonKey.ApsAutoIsfDayTierBFloorActive, false)
        preferences.put(StringNonKey.ApsAutoIsfDayTierBFloorPrevRung, "")
        preferences.put(StringNonKey.ApsAutoIsfDayTierBFloorPrevLow, "")
        sendAutoSms(
            "DayTierBFloor off: ${if (dayOver) "day over" else "BGL ${decimals(bg / 18.0182, 1)}"}", noteTag = true
        )
        carePortalNote("TBFOf", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Day tier B floor off: ${if (dayOver) "day over" else "under 7.5"}")
    }

    // Points Standard and Low at tier C and remembers the names they had. A second fire does not overwrite those names.
    // Skipped while a hypo alarm is recent and an MJ cycle is still on. The ratio and temp target still happen.
    private suspend fun escalateToStuckHighTierC(now: Long): Boolean {
        if (preferences.get(BooleanNonKey.ApsAutoIsfStuckHighTierCActive)) return false
        // 2026-12-26, per explicit request: a reduction no longer holds the rescue back, it ends it. 25 Dec on v3 a Set50 at
        // 23:11 put the running profile on at 50% for 360 min, and this check then refused the rescue at 01:52 and 02:23 while
        // glucose sat over 10 mmol. The 100% switch lands on the next cycle and the escalation follows on the one after, so
        // nothing is marked here.
        if (reductionHolds(false, "stuck high tier C")) {
            if (!profileFunction.isProfileChangePending()) {
                val back = profileFunction.getOriginalProfileName()
                if (writeNamedPercent(now, back, 100, 0, "AutoISF: stuck high tier C reduction end", reassertSame = true, endsReduction = true))
                    carePortalNote("STCRed") // 6 chars -- no Graph4NoteLabel truncation collision, see that file
            }
            return false
        }
        // While MJ is on, no move up to tier C (2026-12-04, per explicit request)
        if (mjTierLimitOn()) {
            aapsLogger.debug(LTag.APS, "Stuck high tier C skipped: MJ ${states().getState("MJ")}")
            return false
        }
        val store = states()
        val statesOn = preferences.get(BooleanKey.AutomationStatesEnabled)
        val hypoRevert = statesOn && store.inState("AlarmHypo", "AlarmRecent") &&
            store.hasStateValues("MJ") && !store.inState("MJ", "NOMJremains")
        if (hypoRevert) {
            aapsLogger.debug(LTag.APS, "Stuck high tier C skipped: hypo alarm revert is active")
            return false
        }
        val lowRungs = lowLadderNames()
        val standardRungs = standardLadderNames()
        val currentLow = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val currentStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val targetLow = lowRungs.getOrNull(2)?.ifBlank { currentLow }.orEmpty()
        val targetStandard = standardRungs.getOrNull(2)?.ifBlank { currentStandard }.orEmpty()
        if (targetLow.isBlank() || targetStandard.isBlank()) return false
        val running = profileFunction.getOriginalProfileName()
        val profiles = profileRepository.profile.value ?: return false
        if (profiles.getSpecificProfile(targetLow) == null || profiles.getSpecificProfile(targetStandard) == null) return false
        val role = configuredProfileRole(roleRunningName(running), standardRungs, lowRungs)
        val switchedTo = when {
            role != null -> if (role.low) targetLow else targetStandard
            running == currentLow && running != currentStandard -> targetLow
            running == currentStandard && running != currentLow -> targetStandard
            else -> ""
        }
        if (switchedTo.isNotBlank() && !switchToStandardFor(switchedTo, 0, now, "AutoISF: stuck high tier C", reassertSame = true)) return false
        // The rung, not the names (2026-12-24, per explicit request). Tier C is reached from tier A or tier B, so the rung
        // is the part that has to be remembered; the revert looks the names up again from the coded profile settings.
        val previousRung = (role?.index ?: sharedRoleLadderIndex(currentStandard, currentLow, standardRungs, lowRungs)).coerceAtLeast(0)
        preferences.put(StringNonKey.ApsAutoIsfStuckHighPrevRung, previousRung.toString())
        preferences.put(StringNonKey.ApsAutoIsfStuckHighPrevLow, "")
        if (switchedTo.isBlank()) writeSharedRoleNames(2, targetLow, targetStandard)
        preferences.put(BooleanNonKey.ApsAutoIsfStuckHighTierCActive, true)
        keepSteroidsOff()
        carePortalNote("STCOn")
        aapsLogger.debug(LTag.APS, "Stuck high tier C on")
        return true
    }

    // Puts the saved role names back once glucose is under 7.5 mmol.
    // A role changed by hand since Tier C switched on keeps its new value, and a saved name that is no longer a stored profile is not written back.
    private suspend fun revertStuckHighTierC(now: Long, bg: Double) {
        if (!preferences.get(BooleanNonKey.ApsAutoIsfStuckHighTierCActive) || bg >= 135.1) return
        if (reductionHolds(false, "stuck high tier C off")) return
        val escalatedLow = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val escalatedStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        // 2026-12-24, per explicit request: only put roles back while the tier this escalation set is still the one in
        // force. A tier moved since -- by hand, or by a hypo reset to tier A -- wins, and this stands down.
        val liveIndex = sharedRoleLadderIndex(escalatedStandard, escalatedLow, standardLadderNames(), lowLadderNames())
        if (liveIndex != 2) {
            preferences.put(BooleanNonKey.ApsAutoIsfStuckHighTierCActive, false)
            preferences.put(StringNonKey.ApsAutoIsfStuckHighPrevRung, "")
            preferences.put(StringNonKey.ApsAutoIsfStuckHighPrevLow, "")
            aapsLogger.debug(LTag.APS, "Stuck high tier C stood down: role tier is now $liveIndex, not the tier C it set")
            return
        }
        // The rung tier C was reached from, and the names it holds now. A value that is not a number comes from a build
        // that kept names there; tier A is the safe read, since it asks for less insulin than tier B.
        val savedRung = preferences.get(StringNonKey.ApsAutoIsfStuckHighPrevRung).trim().toIntOrNull()?.coerceIn(0, 2) ?: 0
        val savedLow = lowLadderNames().getOrNull(savedRung).orEmpty().trim()
        val savedStandard = standardLadderNames().getOrNull(savedRung).orEmpty().trim()
        val store = profileRepository.profile.value ?: return
        val restoredLow = savedLow.takeIf {
            tierCRoleRestorable(it, escalatedLow, lowLadderNames().getOrNull(2).orEmpty(), store.getSpecificProfile(it) != null)
        }.orEmpty()
        val restoredStandard = savedStandard.takeIf {
            tierCRoleRestorable(it, escalatedStandard, standardLadderNames().getOrNull(2).orEmpty(), store.getSpecificProfile(it) != null)
        }.orEmpty()
        if (savedLow.isNotBlank() && restoredLow.isBlank()) aapsLogger.debug(LTag.APS, "Stuck high tier C off: kept Low=$escalatedLow, saved $savedLow not restored")
        if (savedStandard.isNotBlank() && restoredStandard.isBlank()) aapsLogger.debug(LTag.APS, "Stuck high tier C off: kept Standard=$escalatedStandard, saved $savedStandard not restored")
        val running = profileFunction.getOriginalProfileName()
        val switchedTo = when {
            running == escalatedLow && restoredLow.isNotBlank() -> restoredLow
            running == escalatedStandard && restoredStandard.isNotBlank() -> restoredStandard
            else -> ""
        }
        if (switchedTo.isNotBlank() && !switchToStandardFor(switchedTo, 0, now, "AutoISF: stuck high tier C off", reassertSame = true)) return
        val newLow = restoredLow.ifBlank { escalatedLow }
        val newStandard = restoredStandard.ifBlank { escalatedStandard }
        val index = sharedRoleLadderIndex(newStandard, newLow, standardLadderNames(), lowLadderNames())
        if (switchedTo.isBlank()) writeSharedRoleNames(index, newLow, newStandard)
        preferences.put(BooleanNonKey.ApsAutoIsfStuckHighTierCActive, false)
        preferences.put(StringNonKey.ApsAutoIsfStuckHighPrevRung, "")
        preferences.put(StringNonKey.ApsAutoIsfStuckHighPrevLow, "")
        sendAutoSms("StuckHighTierC off: BGL ${decimals(bg / 18.0182, 1)}", noteTag = true)
        carePortalNote("STCOf", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Stuck high tier C off")
    }

    // 2026-12-11, per explicit request: a boost never sets the ratio below the SMB delivery baseline. With MildBst low, a
    // boost built from MildBst could cut delivery below the baseline. The baseline restores and HardStackDelOff (baseline
    // - 0.03, on purpose) write the key directly.
    private fun putBoostSmbRatio(ratio: Double) {
        val baseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
        if (ratio < baseline) aapsLogger.debug(LTag.APS, "SMB ratio $ratio raised to baseline $baseline")
        preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, max(ratio, baseline))
    }

    // One-time resets (2026-12-11, per explicit request, the same as the 3426 app): put the SMB baseline back to 0.14 and
    // MildBst back to 0.20 when an older bug left them lower. Each has its own latch, saved first, so each runs once only.
    // A higher value is left alone. The live ratio follows the baseline when it sits at the old baseline.
    private suspend fun oneTimeDeliveryDefaultsReset(now: Long) {
        if (preferences.get(LongNonKey.ApsAutoIsfSmbBaselineResetAt) == 0L) {
            preferences.put(LongNonKey.ApsAutoIsfSmbBaselineResetAt, now)
            val old = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
            if (old < SMB_BASELINE_DEFAULT) {
                preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryBaseline, SMB_BASELINE_DEFAULT)
                if (deliveryNear(smb_delivery_ratio, old)) preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, SMB_BASELINE_DEFAULT)
                carePortalNote(compactSettingNote("SB", SMB_BASELINE_DEFAULT, 2, omitLeadingZero = true))
            }
        }
        if (preferences.get(LongNonKey.ApsAutoIsfMildBoostResetAt) == 0L) {
            preferences.put(LongNonKey.ApsAutoIsfMildBoostResetAt, now)
            if (preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio) < MILD_BOOST_DEFAULT) {
                preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, MILD_BOOST_DEFAULT)
                carePortalNote(compactSettingNote("SM", MILD_BOOST_DEFAULT, 2, omitLeadingZero = true))
            }
        }
    }

    // A boost earlier in this loop is left alone. NightAcce and SemiTwilight both restore the baseline.
    private fun restoreSmbBaselineUnlessBoosted() {
        if (smbBoostedThisCycle) return
        preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline))
    }

    // Battery and the profile-name check run first. The batch step sees this loop's poor-response mark.
    // The low-glucose tier A reset is last, so it can undo a step from the same loop.
    // True from the low battery SMS until the battery is reported above 1% again, so the SMS goes out once per episode
    private var lowBatteryWarned = false
    // Battery level the Batt10% check saw last loop (null until the phone has reported it), for its "falling" test
    private var batt10LastSeen: Int? = null

    private suspend fun applyProfileBatch(now: Long, bg: Double, delta: Double, shortDelta: Double) {
        // The three hypo-driven drops to a lower tier below (gentle-hypo step down, alarm role revert, low-glucose reset)
        // do not run when the event was between 01:00 and 07:00, or 60 minute steps are over 1000.
        // The alarm uses its own saved time. The other two use this moment.
        val steps60Now = steps60(now)
        fun hypoDropBlocked(eventAt: Long) = hypoTierDropBlocked(
            Instant.fromEpochMilliseconds(eventAt).toLocalDateTime(AppTimeZone.current()).let { it.hour * 60 + it.minute },
            steps60Now,
        )
        val safety = preferences.get(StringNonKey.ApsAutoIsfSafetyProfileName).trim()
        // Null until the phone has reported its battery once; receiverStatusStore.batteryLevel reads that as 0%
        val battery = receiverStatusStore.chargingStatusFlow.value?.batteryLevel
        val livePump = activePlugin.activePump !is VirtualPump
        if (battery != null && battery > 1) lowBatteryWarned = false
        if (battery1ShouldWarn(lowBatteryWarned, livePump, battery)) {
            lowBatteryWarned = true
            phoneAlert("Batt1%")
            sendAutoSms("LowBattery", noteTag = true)
            sendAutoSmsToNumbers("LowBattery", StringKey.SmsBattAlertNumbers)
            carePortalNote("Bt<1%", smsText = lastSmsText)
        }
        // Batt10% (2026-11-16, per explicit request): SMS when the phone battery is under 10%, not charging and lower than the
        // level seen last loop; at most once per 2 h. Real loop phone only, like Battery1%. "Falling" needs a previous reading,
        // so nothing is sent until the first drop after a start. Sends to the normal and the Battery-alert numbers, plus a
        // "Bt<10%" note. Independent of the 1% warning and its safety-profile switch.
        val batt10Charging = receiverStatusStore.chargingStatusFlow.value?.isCharging == true
        val batt10Prev = batt10LastSeen
        batt10LastSeen = battery
        if (battery != null && batt10Prev != null && battery < 10 && battery < batt10Prev && !batt10Charging && livePump
            && runMarks.ready(RunMark.BATTERY_10_SMS, 120, now)) {
            val text = "LowBattery <10% ($battery%)"
            sendAutoSms(text)
            sendAutoSmsToNumbers(text, StringKey.SmsBattAlertNumbers)
            carePortalNote("Bt<10%")
            runMarks.mark(RunMark.BATTERY_10_SMS, now)
        }
        if (battery1ShouldFire(
                ready = runMarks.ready(RunMark.BATTERY_1, 20, now),
                running = profileFunction.getOriginalProfileName(),
                safetyName = safety,
                batteryPercent = battery,
                livePump = livePump,
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
            )
        ) {
            switchToStandardFor(safety, 0, now, "AutoISF: battery 1%")
            runMarks.mark(RunMark.BATTERY_1, now)
        }
        if (batteryOver1ShouldFire(
                ready = runMarks.ready(RunMark.BATTERY_OVER_1, 5, now),
                running = profileFunction.getOriginalProfileName(),
                safetyName = safety,
                batteryPercent = battery,
            )
        ) {
            switchToStandardAtSharedTier(now, 0, automation = "BatteryOver1")
            val store = states()
            if (preferences.get(BooleanKey.AutomationStatesEnabled) && store.hasStateValues("Profile")) store.setState("Profile", "AllOK")
            runMarks.mark(RunMark.BATTERY_OVER_1, now)
            sendAutoSms("AllOK Batt", noteTag = true)
            carePortalNote("bat>1", smsText = lastSmsText)
        }
        if (runMarks.ready(RunMark.PROFILE_ROLE_SANITY, 360, now)) {
            val profiles = profileRepository.profile.value
            val names = profiles?.getProfileList()?.map { it.toString() }.orEmpty()
            val fills = blankRoleFills(
                roleValues = mapOf(
                    StringKey.ApsAutoIsfStandardProfileName.key to preferences.get(StringKey.ApsAutoIsfStandardProfileName),
                    StringKey.ApsAutoIsfLowProfileName.key to preferences.get(StringKey.ApsAutoIsfLowProfileName),
                    StringKey.ApsAutoIsfStandardTierAProfileName.key to preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName),
                    StringKey.ApsAutoIsfStandardTierBProfileName.key to preferences.get(StringKey.ApsAutoIsfStandardTierBProfileName),
                    StringKey.ApsAutoIsfStandardTierCProfileName.key to preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName),
                    StringKey.ApsAutoIsfLowTierAProfileName.key to preferences.get(StringKey.ApsAutoIsfLowTierAProfileName),
                    StringKey.ApsAutoIsfLowTierBProfileName.key to preferences.get(StringKey.ApsAutoIsfLowTierBProfileName),
                    StringKey.ApsAutoIsfLowTierCProfileName.key to preferences.get(StringKey.ApsAutoIsfLowTierCProfileName),
                ),
                profileNames = names,
            )
            fills.forEach { (key, value) ->
                roleKeyForBlankFill(key)?.let { preferences.put(it, value) }
            }
            if (fills.isNotEmpty()) phoneNote("ProfileRole: filled blank role settings from profile names")
            val missing = missingProfileRoles(
                standardFound = profiles?.getSpecificProfile(preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()) != null,
                lowFound = profiles?.getSpecificProfile(preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()) != null,
                safetyFound = profiles?.getSpecificProfile(safety) != null,
            )
            if (missing.isNotEmpty()) {
                phoneNote("ProfileRole: ${missing.joinToString(", ")} profile(s) not found -- check Settings")
                carePortalNote("ProfRoleMissing")
            }
            runMarks.mark(RunMark.PROFILE_ROLE_SANITY, now)
        }
        val bglSince = heldSince(now, bg > 216.2, preferences.get(LongNonKey.ApsAutoIsfBatchBgl12Since))
        preferences.put(LongNonKey.ApsAutoIsfBatchBgl12Since, bglSince)
        val ukfGlucose = ukfRawNow(now).glucose
        val ukfSince = heldSince(now, ukfGlucose != null && ukfGlucose > 252.2, preferences.get(LongNonKey.ApsAutoIsfBatchUkf14Since))
        preferences.put(LongNonKey.ApsAutoIsfBatchUkf14Since, ukfSince)
        val choice = profileBatchChoice(
            holdA = preferences.get(BooleanNonKey.ApsAutoIsfProfileBatchRevertEnabled),
            holdC = preferences.get(BooleanNonKey.ApsAutoIsfProfileBatchRevertCEnabled),
            autoOn = preferences.get(BooleanNonKey.ApsAutoIsfProfileBatchAutoEnabled),
            bgl12For2h = heldForHours(now, bglSince, 2),
            ukf14For2h = heldForHours(now, ukfSince, 2),
            poorResponseRecent = runMarks.recent(RunMark.POOR_RESPONSE_2, 5, now),
            gentleHypoRecent = runMarks.recent(RunMark.GENTLE_HYPO_RISK, 5, now) && !hypoDropBlocked(now),
            morningStreak = preferences.get(IntNonKey.ApsAutoIsfMorningRoleSwapChangeStreak),
        )
        when (choice) {
            BatchChoice.BOTH_HOLDS -> aapsLogger.debug(LTag.APS, "Profile batch holds both on, skipped")
            BatchChoice.HOLD_A -> if (resetToRung(now, 0, runMarks.ready(RunMark.PROFILE_BATCH_REVERT, 5, now), "Profile batch hold A")) {
                runMarks.mark(RunMark.PROFILE_BATCH_REVERT, now)
                aapsLogger.debug(LTag.APS, "Profile batch hold A")
            }
            BatchChoice.HOLD_C -> if (resetToRung(now, 2, runMarks.ready(RunMark.PROFILE_BATCH_REVERT_C, 5, now), "Profile batch hold C")) {
                runMarks.mark(RunMark.PROFILE_BATCH_REVERT_C, now)
                aapsLogger.debug(LTag.APS, "Profile batch hold C")
            }
            BatchChoice.STEP_DOWN, BatchChoice.STEP_UP -> {
                stepBatch(now, up = choice == BatchChoice.STEP_UP)
                if (choice == BatchChoice.STEP_DOWN && preferences.get(IntNonKey.ApsAutoIsfMorningRoleSwapChangeStreak) >= 2) {
                    preferences.put(IntNonKey.ApsAutoIsfMorningRoleSwapChangeStreak, 0)
                }
            }
            BatchChoice.NONE -> Unit
        }
        val hypoStore = states()
        val hypoStatesOn = preferences.get(BooleanKey.AutomationStatesEnabled)
        val alarmAt = preferences.get(LongNonKey.ApsAutoIsfLastAlarmHypoAt)
        val alarmMinuteOfDay = Instant.fromEpochMilliseconds(alarmAt).toLocalDateTime(AppTimeZone.current()).let { it.hour * 60 + it.minute }
        // 2026-10-07: an AlarmRecent flag whose alarm time is missing, over 24 hours old, or inside the ignored overnight window
        // is cleared. Before this, the flag stayed set until Not50Recently happened to clear it, and never did when LowBG was already reset.
        if (hypoStatesOn && hypoStore.inState("AlarmHypo", "AlarmRecent") && hypoStore.hasStateValues("AlarmHypo") &&
            alarmRecentExpired(now, alarmAt, alarmMinuteOfDay, useWindow = !virtualAlarmPhone())
        ) {
            hypoStore.setState("AlarmHypo", "NoAlarmRecent")
            aapsLogger.debug(LTag.APS, "AlarmRecent cleared: alarm time $alarmAt missing, over 24 hours old, or inside 01:00-07:00")
        }
        // Once per alarm: after the revert has acted on an alarm time, later tier choices stay until a newer alarm.
        val handledAt = preferences.get(LongNonKey.ApsAutoIsfAlarmRevertHandledAt)
        if (alarmHypoRoleShouldRevert(
                statesOn = hypoStatesOn,
                alarmRecent = hypoStore.inState("AlarmHypo", "AlarmRecent"),
                mjHasValues = hypoStore.hasStateValues("MJ"),
                noMjRemains = hypoStore.inState("MJ", "NOMJremains"),
            ) && alarmRevertDue(alarmAt, handledAt) && (virtualAlarmPhone() || !hypoDropBlocked(alarmAt))
        ) {
            val moved = resetToRung(now, 0, ready = true, reason = "AlarmHypoRoleRevert")
            preferences.put(LongNonKey.ApsAutoIsfAlarmRevertHandledAt, alarmAt)
            if (moved) {
                runMarks.mark(RunMark.ALARM_HYPO_ROLE_REVERT, now)
                aapsLogger.debug(LTag.APS, "Alarm hypo role revert to tier A")
            }
        }
        if (!runMarks.ready(RunMark.LOW_BG_TIER_A_SCAN, 5, now)) return
        runMarks.mark(RunMark.LOW_BG_TIER_A_SCAN, now)
        // 2026-11-28, per explicit request: a 3 hour lookback (was 12). With 12 hours, one low in the morning kept resetting the
        // roles to Tier A every 30 min into the evening, undoing a Tier B Standard chosen by SetRole 87 s later (Live 28 Nov 16:45).
        val from = now - LOW_BG_TIER_A_LOOKBACK_MS
        val steps = persistenceLayer.getStepsCountFromTimeToTime(from, now).map { it.timestamp to it.steps60min }
        val loopSeries = persistenceLayer.getBgReadingsDataFromTimeToTime(from, now, ascending = true)
            .map { it.timestamp to it.value }
        // 2026-10-07: readings between 01:00 and 07:00 do not count toward an episode, so an overnight compression low
        // cannot trigger this reset later in the lookback. Episodes with 60 minute steps over 500 are already skipped.
        val zone = AppTimeZone.current()
        val overnight = { ts: Long -> Instant.fromEpochMilliseconds(ts).toLocalDateTime(zone).let { inHypoIgnoreWindow(it.hour * 60 + it.minute) } }
        // 2026-12-27, per explicit request: the low must now reach 3.7 mmol (was 4.0), and 60 minute steps over 500
        // (was 1000) during the low keep the reset off. A stretch between 3.7 and 4.0 is a mild low and no longer asks
        // for a tier drop: on 27 Dec one that never went below 3.86 reset the roles twice. The step bar is a TRAILING
        // hour on purpose -- a low that follows a walk is explained by the walk, not by too much insulin, so no profile
        // tier needs to change; 500 counts ordinary moving about as enough to explain it.
        val loopEnd = sustainedLowEpisode(loopSeries, steps, sustainedMinutes = 10, maxMgdl = 66.7, maxSteps60 = 500, ignoreAt = overnight)
        // UKF1 is still smoothed over 12 hours (the filter needs that history to settle); only its last 3 hours count here
        val ukfEnd = sustainedLowEpisode(ukf1Series(now).filter { it.first >= from }, steps, sustainedMinutes = 10, maxMgdl = 66.7, maxSteps60 = 500, ignoreAt = overnight)
        // 2026-12-25, per explicit request: from 09:00 to 22:00 only the loop glucose may act. On 25 December the loop glucose never
        // went under 4.5 all morning, while UKF1 was below 4.0 from 07:15 to 07:27 (12 min, bottom 3.54), and the reset at 09:34:46
        // took a manually chosen tier C off 107 seconds after it was set. UKF1 still counts outside those hours, where a smoothed low
        // is the better guard. The window is tested against the time of the reset, not the time of the low, so an overnight UKF1 dip
        // cannot reach into the day either. A true low later still resets the tier, as it should.
        val minuteNow = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).let { it.hour * 60 + it.minute }
        val ukfCounts = minuteNow < 9 * 60 || minuteNow >= 22 * 60
        val loopHit = loopEnd != null
        val ukfHit = ukfEnd != null
        // 2026-12-27, per explicit request: one reset per low episode. The scan is a lookback, so one low stays visible for
        // the whole three hours, and a reset that changes nothing never spends its 30 minute throttle -- the "roles are
        // already Tier A" test comes before the throttle test. So an old low sat armed and struck down the next tier that
        // appeared. Live 27 Dec: the low ended 09:46, the reset acted at 10:18, DayTierBFloor went on at 11:51, and the scan
        // at 11:57 took it off again on that same 09:46 low. The end of an episode that has been dealt with is saved here,
        // and a later scan skips any episode that ends at or before it. A newer low ends later, so it still acts.
        val episodeEnd = listOfNotNull(loopEnd, ukfEnd?.takeIf { ukfCounts }).maxOrNull()
        if (episodeEnd != null && episodeEnd > preferences.get(LongNonKey.ApsAutoIsfLowEpisodeHandledAt)) {
            // Read before the reset, because the reset spends the throttle. An episode held back by the throttle stays
            // unhandled, so the next scan tries it again; one where the throttle was ready and nothing changed had nothing
            // to change, and counts as handled.
            val throttleWasReady = runMarks.ready(RunMark.LOW_BG_TIER_A, 30, now)
            val acted = resetToRung(now, 0, throttleWasReady, "LowBgTierAReset")
            if (acted) {
                runMarks.mark(RunMark.LOW_BG_TIER_A, now)
                aapsLogger.debug(LTag.APS, "Low BG tier A reset loop=$loopHit ukf=$ukfHit")
            }
            if (acted || throttleWasReady) preferences.put(LongNonKey.ApsAutoIsfLowEpisodeHandledAt, episodeEnd)
        }
    }

    private suspend fun resetToRung(now: Long, index: Int, ready: Boolean, reason: String): Boolean {
        // 2026-11-29, per explicit request: a Tier A reset also drops a running Steroid profile two tiers (see dropSteroidTwoTiers)
        val steroidDropped = index == 0 && ready && dropSteroidTwoTiers(now, reason)
        return resetRolesToRung(now, index, ready, reason) || steroidDropped
    }

    private suspend fun resetRolesToRung(now: Long, index: Int, ready: Boolean, reason: String): Boolean {
        val lowRungs = lowLadderNames()
        val standardRungs = standardLadderNames()
        val lowCurrent = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val standardCurrent = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val names = sharedRungNames(
            index = index,
            lowRungs = lowRungs,
            standardRungs = standardRungs,
            lowCurrent = lowCurrent,
            standardAnchor = preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim(),
            standardCurrent = standardCurrent,
        ) ?: return false
        if (lowCurrent == names.first && standardCurrent == names.second) return false
        if (!ready) return false
        return stepSharedRung(now, index, reason = reason)
    }

    private suspend fun stepBatch(now: Long, up: Boolean): Boolean {
        if (!runMarks.ready(RunMark.PROFILE_BATCH_STEP, 30, now)) return false
        val lowRungs = lowLadderNames()
        val standardRungs = standardLadderNames()
        val lowCurrent = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val standardCurrent = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val slot = profileBatchSlot(
            running = profileFunction.getOriginalProfileName(),
            lowRole = lowCurrent,
            standardRole = standardCurrent,
            lowIndex = ladderIndexOf(lowCurrent, lowRungs),
            standardIndex = ladderIndexOf(standardCurrent, standardRungs),
            sharedIndex = sharedRoleLadderIndex(standardCurrent, lowCurrent, standardRungs, lowRungs),
        )
        val step = profileBatchStep(slot, up) ?: return false
        val wrote = stepSharedRung(now, step.index, step.switchRunning, reason = "Profile batch step")
        if (step.thenStandard && wrote) {
            val standardName = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
            if (standardName.isNotBlank()) switchToStandardFor(standardName, 0, now, "AutoISF: profile batch up", reassertSame = true)
        }
        if (step.thenLow) {
            val lowName = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
            if (lowName.isNotBlank()) switchToStandardFor(lowName, 0, now, "AutoISF: profile batch down", reassertSame = true)
        }
        if (!wrote) return false
        runMarks.mark(RunMark.PROFILE_BATCH_STEP, now)
        carePortalNote(if (up) "BtchUp" else "BtchDn")
        aapsLogger.debug(LTag.APS, "Profile batch step ${if (up) "up" else "down"}")
        return true
    }

    // Virtual pump only, and off unless the switch is on. A real pump and a client keep the live deltas.
    // Turning it off returns to the live numbers on the next loop. It does not undo a bolus already given.
    private suspend fun applyUkf1DosingOverride(base: GlucoseStatusAutoIsf?): GlucoseStatusAutoIsf? {
        val status = base ?: return null
        if (!preferences.get(BooleanKey.ApsAutoIsfUseUkf1ForDosing)) return status
        if (activePlugin.activePump !is VirtualPump || config.AAPSCLIENT) return status
        val history45 = ukf1RecentHistory(45)
        val latest = history45.firstOrNull() ?: return status
        val history47 = ukf1RecentHistory(47)
        val deltas = metricDeltaCalculator.calculateDeltasGeneric(history45)
        val accel = accelerationCalculator.fitBestParabola(history47)
        val slope = preferences.get(DoubleKey.ApsAutoIsfUkf1DeltaCompensationSlope)
        val offset = preferences.get(DoubleKey.ApsAutoIsfUkf1DeltaCompensationOffset)
        return status.copy(
            glucose = latest.second,
            date = latest.first,
            delta = deltas.delta * slope + offset,
            shortAvgDelta = deltas.shortAvgDelta * slope + offset,
            longAvgDelta = deltas.longAvgDelta * slope + offset,
            bgAcceleration = accel.bgAcceleration * slope,
            deltaPl = accel.deltaPl * slope,
            deltaPn = accel.deltaPn * slope,
            corrSqu = accel.corrSqu,
        )
    }

    // Newest first. Raw noise through the display smoother, for the last lookback minutes.
    private suspend fun ukf1RecentHistory(lookbackMinutes: Long): List<Pair<Long, Double>> {
        val now = dateUtil.now()
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - lookbackMinutes * 60_000L, now, ascending = false)
            .filter { (it.noise ?: 0.0) > 10.0 }
            .sortedByDescending { it.timestamp }
        if (readings.isEmpty()) return emptyList()
        val smoothed = displayRawSmoothing.smoothForDisplay(readings.map { it.timestamp to it.noise!! })
        if (smoothed.size != readings.size) return emptyList()
        return readings.mapIndexed { index, reading -> reading.timestamp to smoothed[index] }
    }

    // Compare UKF1 deltas with the loop deltas. Log only, every 5 minutes, and not on a client.
    private suspend fun logUkf1DeltaMetrics(now: Long, loop: GlucoseStatus) {
        if (config.AAPSCLIENT) return
        if (!runMarks.ready(RunMark.UKF1_DELTA_LOG, 5, now)) return
        val deltas = metricDeltaCalculator.calculateDeltasGeneric(ukf1RecentHistory(45))
        val accel = accelerationCalculator.fitBestParabola(ukf1RecentHistory(47))
        val loopIsf = loop as? GlucoseStatusAutoIsf
        aapsLogger.debug(
            LTag.APS,
            "Ukf1DeltaMetrics: delta5=${round(deltas.delta, 2)} delta15=${round(deltas.shortAvgDelta, 2)} delta30=${round(deltas.longAvgDelta, 2)} " +
                "accel=${round(accel.bgAcceleration, 3)} deltaPl=${round(accel.deltaPl, 2)} deltaPn=${round(accel.deltaPn, 2)} " +
                "window=${round(accel.windowMinutes, 1)}min corrSqu=${round(accel.corrSqu, 3)} " +
                "(loop: delta5=${round(loop.delta, 2)} delta15=${round(loop.shortAvgDelta, 2)} delta30=${round(loop.longAvgDelta, 2)} " +
                "accel=${loopIsf?.let { round(it.bgAcceleration, 3) } ?: "--"} deltaPl=${loopIsf?.let { round(it.deltaPl, 2) } ?: "--"} " +
                "deltaPn=${loopIsf?.let { round(it.deltaPn, 2) } ?: "--"})"
        )
        runMarks.mark(RunMark.UKF1_DELTA_LOG, now)
    }

    // Oldest first. Libre raw through the display smoother, same series as the UKF1 line.
    private suspend fun ukf1Series(now: Long): List<Pair<Long, Double>> {
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 12 * 3_600_000L, now, ascending = false)
            .filter { (it.noise ?: 0.0) > 10.0 }
            .sortedByDescending { it.timestamp }
        if (readings.isEmpty()) return emptyList()
        val smoothed = displayRawSmoothing.smoothForDisplay(readings.map { it.timestamp to it.noise!! })
        if (smoothed.size != readings.size) return emptyList()
        return readings.mapIndexed { index, reading -> reading.timestamp to smoothed[index] }.asReversed()
    }

    // Temp-target exits, in the same order as 3.2.1. Each one re-reads the target, so an earlier cancel
    // is visible to the next rule. CarbsTHoff needs no target, so it is last.
    private suspend fun applyTtExits(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        profilePercent: Int,
        cob: Double,
        iob: Double,
        statesOn: Boolean,
    ) {
        val store = states()
        fun noRecent50() {
            if (statesOn && store.hasStateValues("LowBG")) store.setState("LowBG", "NO50rec")
        }
        suspend fun cancel(note: String) {
            persistenceLayer.cancelCurrentTemporaryTargetIfAny(
                timestamp = now,
                action = Action.CANCEL_TT,
                source = Sources.Automation,
                note = note,
                listValues = emptyList(),
            )
        }
        suspend fun ttMgdl(): Double? = persistenceLayer.getTemporaryTargetActiveAt(now)?.lowTarget
        val ukfDelta5 = ukfRawNow(now).delta5 ?: -9999.0
        val ttNow = ttMgdl()
        // 2026-12-27, per explicit request: the 5.7 exit also runs with no temp target, while a reduction below 100% runs (see
        // tt57FullExit). A boost above 100% is not a reduction, and a pending switch counts as none, so the rule waits for it to
        // land instead of acting twice.
        val reducedPercent = profilePercent.takeIf { it < 100 && !profileFunction.isProfileChangePending() }
        // How long that reduction has run, for the grace test in tt57FullExit. A switch still pending reports zero, so the
        // exit waits for it to land rather than judging a reduction it cannot see yet.
        val reductionAgeMinutes = reducedPercent?.let {
            val startedAt = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value?.timestamp ?: now
            ((now - startedAt) / 60_000L).toInt()
        }
        val full = tt57FullExit(
            ready = runMarks.ready(RunMark.TT57_REVERSAL, 5, now),
            ttMgdl = ttNow,
            reducedPercent = reducedPercent,
            reductionAgeMinutes = reductionAgeMinutes,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
            iob = iob,
            cob = cob,
            ukfDelta5 = ukfDelta5,
            steps15 = steps15(now),
            steps30 = steps30(now),
            steps60 = steps60(now),
        )
        if (full != null) {
            // What this cycle ends, for the note and the SMS: the 5.7 target when one runs, else the reduction.
            // 2026-12-29, per explicit request: the test is the 5.7 target, not any target. The exit can now also open on the
            // reduction leg while another target runs (see tt57FullExit), and that target is not this exit's to cancel.
            val ttEligible = ttNow != null && ttNear(ttNow, 5.7, 0.1)
            val endedLabel = if (ttEligible) "TT 5.7" else "${reducedPercent ?: 100}% profile"
            if (ttEligible) cancel("AutoISF: TT 5.7 $full")
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
            // 2026-12-27, per explicit request: the rung comes off with the percentage, the same choice PP50.Off and Usual2forTH
            // make, so set50StandardName decides the profile. It gives the Standard role from 06:00 to 22:00 and null overnight,
            // where restorationProfileName keeps the running role and the mark, so the first daytime restore brings Standard back.
            val liftName = set50StandardName(now, minuteOfDay) ?: restorationProfileName()
            if (!writeNamedPercent(now, liftName, 100, 0, "AutoISF: TToff-$full", endsReduction = true)) {
                aapsLogger.debug(LTag.APS, "TToff did not write the 100% profile switch")
            }
            noRecent50()
            runMarks.mark(RunMark.TT57_REVERSAL, now)
            sendAutoSms("$endedLabel ended [$full]: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)}", noteTag = true)
            carePortalNote("TToff-$full", smsText = lastSmsText)
        } else {
            val lowName = preferences.get(StringKey.ApsAutoIsfLowProfileName)
            val mild = tt57MildConfirmed(
                boostOn = preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled),
                minuteOfDay = minuteOfDay,
                daytimeBypass = newPodHighBypass(now, bg) || runMarks.recent(RunMark.USUAL2, 90, now),
                bg = bg,
                delta = delta,
                rawDelta5 = ukfDelta5,
                rawDelta1 = ukfRawNow(now).delta1 ?: -9999.0,
                iobChange5 = iobAt(now) - iobAt(now - 5 * 60_000L),
                smbCount5 = smbCount5(now),
                onLowProfile = profileFunction.getOriginalProfileName() == lowName,
                mjCycleOn = statesOn && !store.inState("MJ", "NOMJremains"),
                readyBg3 = runMarks.ready(RunMark.BOLUS_GIVEN_BG3, 5, now),
                steps5 = steps5(now),
                steps30 = steps30(now),
                smbIntervalSec = smbInterval5Sec(now),
                deliveryBaseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline),
            )
            val light = tt57LightExit(
                ready = runMarks.ready(RunMark.TT57_REVERSAL, 5, now),
                ttMgdl = ttMgdl(),
                bg = bg,
                iob = iob,
                cob = cob,
                mildConfirmed = mild,
            )
            if (light != null) {
                cancel("AutoISF: TT 5.7 $light")
                runMarks.mark(RunMark.TT57_REVERSAL, now)
                val lightName = when (light) {
                    "N2" -> "TT5.8New2"
                    "N3" -> "TT5.8New3"
                    else -> "TT5.7MildOff"
                }
                sendAutoSms(lightName, noteTag = true)
                carePortalNote("TToff-$light", smsText = lastSmsText)
            }
        }
        val activity = activityTtExit(
            ready = runMarks.ready(RunMark.ACTIVITY_TT_REVERSAL, 5, now),
            ttMgdl = ttMgdl(),
            bg = bg,
            delta = delta,
            iob = iob,
            cob = cob,
        )
        if (activity != null) {
            cancel("AutoISF: activity TT $activity")
            runMarks.mark(RunMark.ACTIVITY_TT_REVERSAL, now)
            sendAutoSms(if (activity == "1") "TT6.0New" else "TT6.0New2", noteTag = true)
            carePortalNote(if (activity == "1") "ActTToff1" else "ActTToff2", smsText = lastSmsText)
        }
        if (t80OffShouldFire(
                ready = runMarks.ready(RunMark.T80_OFF, 5, now),
                ttMgdl = ttMgdl(),
                bg = bg,
                delta = delta,
                steps5 = steps5(now),
                steps15 = steps15(now),
                steps30 = steps30(now),
                steps60 = steps60(now),
            )
        ) {
            cancel("AutoISF: TT 8.0 off")
            runMarks.mark(RunMark.T80_OFF, now)
            sendAutoSms("TT8.0lf", noteTag = true)
            carePortalNote("TT8.0off", smsText = lastSmsText)
        }
        if (carbsStop1ShouldFire(
                ready = runMarks.ready(RunMark.CARBS_STOP_TT1, 5, now),
                ttMgdl = ttMgdl(),
                cob = cob,
                delta = delta,
                iob = iob,
                minuteOfDay = minuteOfDay,
            )
        ) {
            cancel("AutoISF: carbs stop TT 4.4")
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
            writeProfilePercent(100, 0, "AutoISF: carbs stop TT 4.4")
            runMarks.mark(RunMark.CARBS_STOP_TT1, now)
            sendAutoSms("carbsStopTT1: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)} iob=${decimals(iob, 2)}", noteTag = true)
            carePortalNote("Coff4", smsText = lastSmsText)
        }
        val active = persistenceLayer.getTemporaryTargetActiveAt(now)
        val ownMild = active != null && active.timestamp == preferences.get(LongNonKey.ApsAutoIsfLastBmildTtAt)
        val stop57 = carbsStop57Block(
            ready = runMarks.ready(RunMark.CARBS_STOP_TT57, 5, now),
            ttMgdl = active?.lowTarget,
            cob = cob,
            iob = iob,
            bg = bg,
            delta = delta,
            minutesSinceBolus = minutesSinceLastMealEvent(now),
            ownMildTt = ownMild,
        )
        if (stop57 != null) {
            cancel("AutoISF: carbs stop TT 5.7 $stop57")
            writeProfilePercent(100, 0, "AutoISF: carbs stop TT 5.7 $stop57")
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
            noRecent50()
            runMarks.mark(RunMark.CARBS_STOP_TT57, now)
            sendAutoSms("CarbsStopTT [b$stop57]: g=${decimals(bg / 18.016, 1)} tt=${decimals((active?.lowTarget ?: 0.0) / 18.016, 1)}", noteTag = true)
            carePortalNote("Coff2-$stop57", smsText = lastSmsText)
        }
        // 2026-11-22, per explicit request: not while Set50%/Extra50% has just acted (LowBG 50recent). On Live v3 22 Nov 02:16:26 it
        // fired 51 s after Set50% (whose 50% was not effective yet), put Standard at 100% and cleared LowBG - the overnight
        // Set50 <-> reset flip-flop, 4 profile switches in 2.5 min.
        val th = if (statesOn && store.inState("LowBG", "50recent")) null else carbsThOffBlock(
            ready = runMarks.ready(RunMark.CARBS_TH_OFF, 5, now),
            profilePercent = profilePercent,
            ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
            steroidsOff = !statesOn || (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            acce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight),
            iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
            minutesSinceBolus = minutesSinceLastMealEvent(now),
        )
        if (th != null) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
            // Not 22:00-06:00 (2026-11-22, per explicit request): the night stays on the Low profile, which the night rules otherwise
            // switched straight back to. The rest still applies.
            val minuteOfDay = Instant.fromEpochMilliseconds(now).toLocalDateTime(AppTimeZone.current()).let { it.hour * 60 + it.minute }
            if (!minuteInWindow(minuteOfDay, 22 * 60, 6 * 60) && !steroidManaged()) {
                val saved = coff1StandardOrigin(now, minuteOfDay)
                if (saved != null) switchToStandardFor(saved, 30, now, note = "AutoISF: COff1-$th Set50 restore", endsReduction = true)
                else switchToStandardAtSharedTier(now, 30, automation = "CarbsTHoff $th")
            }
            raiseIobTh(70)
            preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))
            restoreSmbBaselineUnlessBoosted()
            noRecent50()
            runMarks.mark(RunMark.CARBS_TH_OFF, now)
            sendAutoSms("CarbsTHoff [b$th]: g=${decimals(bg / 18.016, 1)} iobTH=${preferences.get(IntKey.ApsAutoIsfIobThPercent)}", noteTag = true)
            carePortalNote("COff1-$th", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Carbs TH off $th")
        }
    }

    // Reminders. A missing sensor age counts as 0 hours.
    private suspend fun applySensorNotes(now: Long, bg: Double, delta: Double, shortDelta: Double) {
        val liveUkf = ukfRawNow(now).glucose
        val liveHigh = liveUkf != null && liveUkf > 216.2
        if (liveHigh) {
            preferences.put(LongNonKey.ApsAutoIsfLibreOver12Ts, now)
        } else if (libreOver12ShouldScan(
                liveHigh = false,
                existingTs = preferences.get(LongNonKey.ApsAutoIsfLibreOver12Ts),
                now = now,
                ready = runMarks.ready(RunMark.LIBRE_OVER_12, 30, now),
            )
        ) {
            val hit = libreOver12Hit(now)
            if (hit != null) preferences.put(LongNonKey.ApsAutoIsfLibreOver12Ts, hit)
            runMarks.mark(RunMark.LIBRE_OVER_12, now)
        }
        val livePump = activePlugin.activePump !is VirtualPump
        val sensor = hoursSinceSensor(now) ?: 0.0
        val pod = hoursSincePod(now)
        val soak = preSoakBlock(
            ready = runMarks.ready(RunMark.PRESOAK_SENSOR, 15, now),
            livePump = livePump,
            sensorHours = sensor,
        )
        if (soak != null) {
            runMarks.mark(RunMark.PRESOAK_SENSOR, now)
            sendAutoSms("_____SOAK")
            phoneAlert("PreSoak24hrs")
        }
        if (sensorHourHit(
                ready = runMarks.ready(RunMark.SENSOR_S1, 15, now),
                livePump = livePump,
                sensorHours = sensor,
                low = 359.0,
                high = 359.1,
            )
        ) {
            runMarks.mark(RunMark.SENSOR_S1, now)
            phoneAlert("_____S1hr")
            sendAutoSms("SENSOR at 14.9 days ? overlap")
        }
        if (sensorHourHit(
                ready = runMarks.ready(RunMark.SENSOR_S2, 15, now),
                livePump = livePump,
                sensorHours = sensor,
                low = 357.9,
                high = 358.0,
            )
        ) {
            runMarks.mark(RunMark.SENSOR_S2, now)
            phoneAlert("_____S2hr")
            sendAutoSms("SENSOR at 14 days 22 hours due")
        }
        val sensorDays = hoursSinceSensor(now)?.div(24.0)
        if (sensorAgeShouldTurnOff(
                codeEnabled = preferences.get(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled),
                podHours = pod,
                sensorDays = sensorDays,
            )
        ) {
            preferences.put(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled, false)
            preferences.put(BooleanNonKey.ApsAutoIsfSensorAgeAutoOffLatched, true)
            if (runMarks.ready(RunMark.SENSOR_AGE_AUTO_OFF, 60, now)) {
                runMarks.mark(RunMark.SENSOR_AGE_AUTO_OFF, now)
                sendAutoSms(
                    "SensorAgeCode: OFF " +
                        "(pod=${pod?.let { decimals(it, 1) } ?: "--"}h " +
                        "sensorDays=${sensorDays?.let { decimals(it, 2) } ?: "--"})"
                )
                carePortalNote("SaAutoOff")
            }
        } else if (sensorAgeShouldTurnOn(
                codeEnabled = preferences.get(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled),
                latched = preferences.get(BooleanNonKey.ApsAutoIsfSensorAgeAutoOffLatched),
                podHours = pod,
                sensorDays = sensorDays,
            )
        ) {
            preferences.put(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled, true)
            preferences.put(BooleanNonKey.ApsAutoIsfSensorAgeAutoOffLatched, false)
            if (runMarks.ready(RunMark.SENSOR_AGE_AUTO_ON, 60, now)) {
                runMarks.mark(RunMark.SENSOR_AGE_AUTO_ON, now)
                sendAutoSms(
                    "SensorAgeCode: ON " +
                        "(pod=${pod?.let { decimals(it, 1) } ?: "--"}h " +
                        "sensorDays=${sensorDays?.let { decimals(it, 2) } ?: "--"})"
                )
                carePortalNote("SaAutoOn")
            }
        }
        applyOldSensorSlope(now, bg, delta, shortDelta, sensorDays, pod)
    }

    // Newest smoothed raw over 12.0 mmol in the last 48 hours. Empty when the smoother drops a point.
    private suspend fun libreOver12Hit(now: Long): Long? {
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 48 * 3_600_000L, now, ascending = false)
            .filter { (it.noise ?: 0.0) > 10.0 }
            .sortedByDescending { it.timestamp }
        if (readings.isEmpty()) return null
        val smoothed = displayRawSmoothing.smoothForDisplay(readings.map { it.timestamp to it.noise!! })
        if (smoothed.size != readings.size) return null
        val index = smoothed.indexOfFirst { it > 216.2 }
        return if (index < 0) null else readings[index].timestamp
    }

    /** Readings of the last 35 min (a dip needs the fall before it and 10 min after), oldest first: time, BG and raw, mg/dL */
    private suspend fun recentRawLibre(now: Long): List<Triple<Long, Double, Double>> =
        persistenceLayer.getBgReadingsDataFromTimeToTime(now - 35 * 60_000L, now, ascending = true)
            .filter { (it.noise ?: 0.0) > 10.0 }
            .map { Triple(it.timestamp, it.value, it.noise!!) }

    /** Remembers a new raw spike or dip in [readings] (not one right after a shower) and says whether the 6 h raw-spike window is open. */
    private suspend fun updateRawSpikeWindow(readings: List<Triple<Long, Double, Double>>, now: Long): Boolean {
        findRawSpike(readings.map { it.first to it.third })?.let { spike ->
            if (rawSpikeCounts(spike.peakAt, now, runMarks.minutesAgo(RunMark.SHOWER12, now)) &&
                spike.peakAt > preferences.get(LongNonKey.ApsAutoIsfRawSpikeAt)
            ) {
                preferences.put(LongNonKey.ApsAutoIsfRawSpikeAt, spike.peakAt)
                carePortalNote("SaSpike +${round(spike.jumpMgdl / 18.016, 2)}/${round(spike.fallMgdl / 18.016, 2)}")
            }
        }
        // A dip only opens the sensor-age slope tier, never the acce cap this returns
        findRawDip(readings)?.let { dip ->
            val minuteOfDay = Instant.fromEpochMilliseconds(dip.bottomAt).toLocalDateTime(AppTimeZone.current()).let { it.hour * 60 + it.minute }
            if (rawSpikeCounts(dip.bottomAt, now, runMarks.minutesAgo(RunMark.SHOWER12, now)) && !inCompressionHours(minuteOfDay) &&
                dip.bottomAt > preferences.get(LongNonKey.ApsAutoIsfRawDipAt)
            ) {
                preferences.put(LongNonKey.ApsAutoIsfRawDipAt, dip.bottomAt)
                carePortalNote("SaDip -${round(dip.dropMgdl / 18.016, 2)} (${round(dip.underBgMgdl / 18.016, 2)} under BG)")
            }
        }
        return rawSpikeWindowOpen(preferences.get(LongNonKey.ApsAutoIsfRawSpikeAt), now)
    }

    // Writes the Libre slope and offset. Incoming glucose reads them when Apply Libre slope is on.
    private fun applyOldSensorSlope(
        now: Long,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        sensorDays: Double?,
        podHours: Double?,
    ) {
        val slopeBase = preferences.get(DoubleNonKey.ApsAutoIsfLibreSlopeOrig)
        val offsetBase = preferences.get(DoubleNonKey.ApsAutoIsfLibreOffsetOrig)
        val currentSlope = preferences.get(DoubleKey.FslCalSlope)
        val currentOffset = preferences.get(DoubleKey.FslCalOffset)
        val active = preferences.get(BooleanNonKey.ApsAutoIsfOldSensorAdjActive)
        if (!preferences.get(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled)) {
            if (active || slopesDiffer(currentSlope, slopeBase) || slopesDiffer(currentOffset, offsetBase)) {
                if (slopeRestoreDeferred(bg, delta, shortDelta)) {
                    aapsLogger.debug(LTag.APS, "Sensor age slope restore deferred")
                } else {
                    preferences.put(DoubleKey.FslCalSlope, slopeBase)
                    preferences.put(DoubleKey.FslCalOffset, offsetBase)
                    preferences.put(BooleanNonKey.ApsAutoIsfOldSensorAdjActive, false)
                    aapsLogger.debug(LTag.APS, "Sensor age slope restored")
                }
            }
            return
        }
        // 2026-10-08, per explicit request: the tier needs only the sensor age (or the pod age for NewDay2), no longer a UKF raw
        // Libre value above 12.0 mmol in the last 24 hours. The LibreOver12Ts latch is still written elsewhere.
        val tier = oldSensorTier(sensorDays, podHours, slopeBase, offsetBase)
        if (!preferences.get(BooleanNonKey.ApsAutoIsfOldSensorAdjEnabled)) return
        // 2026-10-29, per explicit request: and a raw spike or a raw dip in the last 6 h (see findRawSpike, findRawDip). Age alone
        // was no good check that the sensor reads wrong, so the code was left off.
        val rawFault = rawSpikeWindowOpen(preferences.get(LongNonKey.ApsAutoIsfRawSpikeAt), now) ||
            rawSpikeWindowOpen(preferences.get(LongNonKey.ApsAutoIsfRawDipAt), now)
        if (tier != null && rawFault) {
            if (!active) {
                preferences.put(DoubleNonKey.ApsAutoIsfFslCalSlopeNormal, currentSlope)
                preferences.put(DoubleNonKey.ApsAutoIsfFslCalOffsetNormal, currentOffset)
                preferences.put(BooleanNonKey.ApsAutoIsfOldSensorAdjActive, true)
            }
            if (slopesDiffer(currentSlope, tier.slope) || slopesDiffer(currentOffset, tier.offset)) {
                preferences.put(DoubleKey.FslCalSlope, tier.slope)
                preferences.put(DoubleKey.FslCalOffset, tier.offset)
                aapsLogger.debug(LTag.APS, "Old sensor tier ${tier.name}")
            }
        } else {
            val mismatch = slopesDiffer(currentSlope, slopeBase) || slopesDiffer(currentOffset, offsetBase)
            // 2026-10-29: the raw-spike window now ends a tier on any day, so the restore waits while BG is low or falling, as
            // the code-off restore above does.
            if (mismatch && slopeRestoreDeferred(bg, delta, shortDelta)) {
                aapsLogger.debug(LTag.APS, "Old sensor tier restore deferred")
                return
            }
            if (mismatch) {
                preferences.put(DoubleKey.FslCalSlope, slopeBase)
                preferences.put(DoubleKey.FslCalOffset, offsetBase)
                aapsLogger.debug(LTag.APS, "Old sensor tier ended")
            }
            preferences.put(BooleanNonKey.ApsAutoIsfOldSensorAdjActive, false)
        }
    }

    // A temp target near 5.00 mmol is a remote switch, not a real target. Cancel it before the
    // bolus boosts so it does not block them this cycle. Returns true when a target was cancelled.
    private suspend fun applyRemoteToggles(now: Long): Boolean {
        val activeTt = persistenceLayer.getTemporaryTargetActiveAt(now) ?: return false
        // 2027-01-01, per explicit request: only a target that arrived as a code counts as one. A client relay is CUSTOM,
        // five minutes or less, with low == high, which [isCodedControlTt] marks. Without this test any target whose value
        // matched a code ran that command -- a target set by hand, by an automation, or copied from the profile target by a
        // rule such as StuckHighRescue. Code 5.200 is 93.6 mg/dL, the same as a 5.2 mmol profile target, so that was a live
        // path to an APK install.
        if (!isCodedControlTt(activeTt)) return false
        val tt = activeTt.lowTarget
        val code = remoteToggleCode(tt) ?: return false
        val mark = when (code) {
            RemoteToggleCode.SENSOR_AGE -> RunMark.SENSOR_AGE_TOGGLE
            RemoteToggleCode.BOOST -> RunMark.BOOST_TOGGLE
            RemoteToggleCode.SMB_DOWN -> RunMark.SMB_DELIVERY_DOWN
            RemoteToggleCode.SMB_UP -> RunMark.SMB_DELIVERY_UP
            RemoteToggleCode.PP_DOWN -> RunMark.PP_WEIGHT_DOWN
            RemoteToggleCode.PP_UP -> RunMark.PP_WEIGHT_UP
            RemoteToggleCode.PP_HIGH_DOWN -> RunMark.PP_WEIGHT_HIGH_DOWN
            RemoteToggleCode.PP_HIGH_UP -> RunMark.PP_WEIGHT_HIGH_UP
            RemoteToggleCode.ACCE_DOWN -> RunMark.ACCE_WEIGHT_DOWN
            RemoteToggleCode.ACCE_UP -> RunMark.ACCE_WEIGHT_UP
            RemoteToggleCode.ACCE_HIGH_DOWN -> RunMark.ACCE_WEIGHT_HIGH_DOWN
            RemoteToggleCode.ACCE_HIGH_UP -> RunMark.ACCE_WEIGHT_HIGH_UP
            RemoteToggleCode.HIGH_ISF_DOWN -> RunMark.HIGH_ISF_DOWN
            RemoteToggleCode.HIGH_ISF_UP -> RunMark.HIGH_ISF_UP
            RemoteToggleCode.MAX_LOW_DOWN -> RunMark.MAX_LOW_DOWN
            RemoteToggleCode.MAX_LOW_UP -> RunMark.MAX_LOW_UP
            RemoteToggleCode.MAX_DOWN -> RunMark.MAX_DOWN
            RemoteToggleCode.MAX_UP -> RunMark.MAX_UP
            RemoteToggleCode.TOD_0002_DOWN -> RunMark.TOD_0002_DOWN
            RemoteToggleCode.TOD_0002_UP -> RunMark.TOD_0002_UP
            RemoteToggleCode.TOD_0204_DOWN -> RunMark.TOD_0204_DOWN
            RemoteToggleCode.TOD_0204_UP -> RunMark.TOD_0204_UP
            RemoteToggleCode.TOD_0406_DOWN -> RunMark.TOD_0406_DOWN
            RemoteToggleCode.TOD_0406_UP -> RunMark.TOD_0406_UP
            RemoteToggleCode.TOD_0609_DOWN -> RunMark.TOD_0609_DOWN
            RemoteToggleCode.TOD_0609_UP -> RunMark.TOD_0609_UP
            RemoteToggleCode.TOD_0912_DOWN -> RunMark.TOD_0912_DOWN
            RemoteToggleCode.TOD_0912_UP -> RunMark.TOD_0912_UP
            RemoteToggleCode.TOD_1218_DOWN -> RunMark.TOD_1218_DOWN
            RemoteToggleCode.TOD_1218_UP -> RunMark.TOD_1218_UP
            RemoteToggleCode.TOD_1822_DOWN -> RunMark.TOD_1822_DOWN
            RemoteToggleCode.TOD_1822_UP -> RunMark.TOD_1822_UP
            RemoteToggleCode.TOD_2200_DOWN -> RunMark.TOD_2200_DOWN
            RemoteToggleCode.TOD_2200_UP -> RunMark.TOD_2200_UP
            RemoteToggleCode.GRAPH2 -> RunMark.GRAPH2
            RemoteToggleCode.GRAPH5 -> RunMark.GRAPH5
            RemoteToggleCode.CLEAN_GRAPH -> RunMark.CLEAN_GRAPH
            RemoteToggleCode.CLEAN_GRAPH_NO_TEXT -> RunMark.CLEAN_GRAPH_NO_TEXT
            RemoteToggleCode.GRAPH_RESET -> RunMark.GRAPH_RESET
            RemoteToggleCode.CLOUD_LOGS -> RunMark.CLOUD_LOGS
            RemoteToggleCode.MJ_NO -> RunMark.MJ_NO
            RemoteToggleCode.MJ3 -> RunMark.MJ3
            RemoteToggleCode.MJ_ACTIVE -> RunMark.MJ_ACTIVE
            RemoteToggleCode.MJ2 -> RunMark.MJ2
            RemoteToggleCode.PROFILE_STANDARD -> RunMark.PROFILE_STANDARD
            RemoteToggleCode.PROFILE_LOW -> RunMark.PROFILE_LOW
            RemoteToggleCode.SENSOR_AGE_CODE -> RunMark.SENSOR_AGE_CODE
            RemoteToggleCode.LIBRE_UKF1 -> RunMark.LIBRE_UKF1
            RemoteToggleCode.MJ_START -> RunMark.MJ_START
            RemoteToggleCode.MJ_RESTORE -> RunMark.MJ_RESTORE
            RemoteToggleCode.STEROID_START -> RunMark.STEROID_START
            RemoteToggleCode.STEROID_130 -> RunMark.STEROID_130
            RemoteToggleCode.STEROID_150 -> RunMark.STEROID_150
            RemoteToggleCode.STEROID_190 -> RunMark.STEROID_190
            RemoteToggleCode.STEROID_250 -> RunMark.STEROID_250
            RemoteToggleCode.STEROID_300 -> RunMark.STEROID_300
            RemoteToggleCode.STEROID_OFF -> RunMark.STEROID_OFF
            RemoteToggleCode.ALARMS_OFF -> RunMark.ALARMS_OFF
            RemoteToggleCode.ALARMS_ON -> RunMark.ALARMS_ON
            RemoteToggleCode.ANYDESK -> RunMark.ANYDESK
            RemoteToggleCode.UKF1_DOSING -> RunMark.UKF1_DOSING
            RemoteToggleCode.TIER3_BOOST -> RunMark.TIER3_BOOST
            RemoteToggleCode.PROFILE_BATCH_AUTO -> RunMark.PROFILE_BATCH_AUTO_TT
            RemoteToggleCode.PROFILE_BATCH_REVERT -> RunMark.PROFILE_BATCH_REVERT_TT
            RemoteToggleCode.PROFILE_BATCH_REVERT_C -> RunMark.PROFILE_BATCH_REVERT_C_TT
            RemoteToggleCode.TIER_SET_A -> RunMark.TIER_SET_A
            RemoteToggleCode.TIER_SET_B -> RunMark.TIER_SET_B
            RemoteToggleCode.TIER_SET_C -> RunMark.TIER_SET_C
            RemoteToggleCode.FAST_RISE -> RunMark.FAST_RISE
            RemoteToggleCode.LOW_REBOUND -> RunMark.LOW_REBOUND
            RemoteToggleCode.HP1_OVERRIDE -> RunMark.HP1_OVERRIDE
            RemoteToggleCode.T3_UNRESTRICTED -> RunMark.T3_UNRESTRICTED
            RemoteToggleCode.BOOST_SCALE_DOWN -> RunMark.BOOST_SCALE_DOWN
            RemoteToggleCode.BOOST_SCALE_UP -> RunMark.BOOST_SCALE_UP
            RemoteToggleCode.BOOST_MAX_DOWN -> RunMark.BOOST_MAX_DOWN
            RemoteToggleCode.BOOST_MAX_UP -> RunMark.BOOST_MAX_UP
            RemoteToggleCode.BOOST_IOB_DOWN -> RunMark.BOOST_IOB_DOWN
            RemoteToggleCode.BOOST_IOB_UP -> RunMark.BOOST_IOB_UP
            RemoteToggleCode.DURA_WEIGHT_DOWN -> RunMark.DURA_WEIGHT_DOWN
            RemoteToggleCode.DURA_WEIGHT_UP -> RunMark.DURA_WEIGHT_UP
            RemoteToggleCode.LIBRE_SLOPE_DOWN -> RunMark.LIBRE_SLOPE_DOWN
            RemoteToggleCode.LIBRE_SLOPE_UP -> RunMark.LIBRE_SLOPE_UP
            RemoteToggleCode.LIBRE_OFFSET_DOWN -> RunMark.LIBRE_OFFSET_DOWN
            RemoteToggleCode.LIBRE_OFFSET_UP -> RunMark.LIBRE_OFFSET_UP
            RemoteToggleCode.WIZARD_PCT_DOWN -> RunMark.WIZARD_PCT_DOWN
            RemoteToggleCode.WIZARD_PCT_UP -> RunMark.WIZARD_PCT_UP
            RemoteToggleCode.MILD_BOOST_DOWN -> RunMark.MILD_BOOST_DOWN
            RemoteToggleCode.MILD_BOOST_UP -> RunMark.MILD_BOOST_UP
            RemoteToggleCode.SMB_OFFSET_DOWN -> RunMark.SMB_OFFSET_DOWN
            RemoteToggleCode.SMB_OFFSET_UP -> RunMark.SMB_OFFSET_UP
            RemoteToggleCode.PEAK_INSULIN_DOWN -> RunMark.PEAK_INSULIN_DOWN
            RemoteToggleCode.PEAK_INSULIN_UP -> RunMark.PEAK_INSULIN_UP
            RemoteToggleCode.MJ_BUTTONS -> RunMark.MJ_BUTTONS
            RemoteToggleCode.STEROID_BUTTON -> RunMark.STEROID_BUTTON
            RemoteToggleCode.LOCATION_SMS -> RunMark.LOCATION_SMS
            RemoteToggleCode.LOCATION_THIS_PHONE -> RunMark.LOCATION_THIS_PHONE
            RemoteToggleCode.LIVE_STEPS -> RunMark.LIVE_STEPS
            RemoteToggleCode.LIVE_MJ_STATE -> RunMark.LIVE_MJ_STATE
            RemoteToggleCode.ALARM_HYPO_SET -> RunMark.ALARM_HYPO_SET
            RemoteToggleCode.ALARM_HYPO_CLEAR -> RunMark.ALARM_HYPO_CLEAR
            RemoteToggleCode.INSULIN_TOTALS -> RunMark.INSULIN_TOTALS
            RemoteToggleCode.LOOP_INTERVAL -> RunMark.LOOP_INTERVAL
            RemoteToggleCode.STAGE_APK -> RunMark.STAGE_APK
            RemoteToggleCode.INSTALL_APK -> RunMark.INSTALL_APK
            RemoteToggleCode.ADB_START -> RunMark.ADB_START
            RemoteToggleCode.CODED_AUTOMATIONS -> RunMark.CODED_AUTOMATIONS_TOGGLE
        }
        val waitMin = when (code) {
            RemoteToggleCode.STAGE_APK, RemoteToggleCode.INSTALL_APK, RemoteToggleCode.ADB_START -> 5
            else -> 2
        }
        if (!runMarks.ready(mark, waitMin, now)) return false
        // 2026-10-08, per explicit request: a client sends each List code twice, as this TT and as a note "LC<code>@<TT time>". The
        // TT time is the shared id, so whichever arrives first applies the change and the other is skipped.
        if (!claimRelayId(activeTt.timestamp, now, fromTt = true)) {
            aapsLogger.info(LTag.APS, "Relay code ${code.name} skipped: already applied from the note (id ${activeTt.timestamp})")
            return false
        }
        applyToggleAction(code)
        // AlarmsOff has already put its own TT 5.0 in place of the code TT, which must stay
        if (code != RemoteToggleCode.ALARMS_OFF) persistenceLayer.cancelCurrentTemporaryTargetIfAny(
            timestamp = now,
            action = Action.CANCEL_TT,
            source = Sources.Automation,
            note = "AutoISF: $mark",
            listValues = emptyList(),
        )
        runMarks.mark(mark, now)
        return true
    }

    // Relay ids already applied, id = the client's TT start time in ms. In memory only: both copies of a code arrive within
    // minutes, and a note older than 15 minutes is never applied. True when this id was free and is now taken.
    private val appliedRelayIds = HashMap<Long, Pair<Char, Long>>()

    // 'T' = the TT applied it, 'N' = the note did. The same TT matched again within a minute is the same application.
    private fun claimRelayId(id: Long, now: Long, fromTt: Boolean): Boolean {
        appliedRelayIds.entries.removeAll { now - it.value.second > 30 * 60_000L }
        val existing = appliedRelayIds[id]
        if (existing == null) {
            appliedRelayIds[id] = (if (fromTt) 'T' else 'N') to now
            return true
        }
        return fromTt && existing.first == 'T' && now - existing.second <= 60_000L
    }

    // The note copy of a client's List code: "LC<mmol>@<id>" (2026-10-08, per explicit request). It is the fallback for a coded TT
    // that never arrives or is not seen in time. A note whose id the TT path already applied is skipped, and so is a TT whose id a
    // note already applied, so one tap changes the setting once.
    private val relayNoteRegex = Regex("^LC(\\d+(?:\\.\\d+)?)@(\\d+)$")
    private var relayNoteCursor = 0L

    private suspend fun applyRelayNotes(now: Long) {
        if (config.AAPSCLIENT) return
        // First scan after a start: take no old note. The applied ids are only in memory, so a code applied just before a restart
        // would otherwise be applied again from its note.
        if (relayNoteCursor == 0L) {
            relayNoteCursor = now
            return
        }
        val from = maxOf(relayNoteCursor, now - 15 * 60_000L)
        val notes = persistenceLayer.getTherapyEventDataFromTime(from, TE.Type.NOTE, true)
            .filter { it.isValid && it.timestamp > relayNoteCursor }
        for (note in notes) {
            val match = relayNoteRegex.find(note.note.orEmpty().trim()) ?: continue
            val mmol = match.groupValues[1].toDoubleOrNull() ?: continue
            val id = match.groupValues[2].toLongOrNull() ?: continue
            if (now - id > 15 * 60_000L) continue
            if (!claimRelayId(id, now, fromTt = false)) continue
            aapsLogger.info(LTag.APS, "Relay code $mmol applied from the note (id $id)")
            applyDirectListCode(mmol)
        }
        notes.lastOrNull()?.let { relayNoteCursor = it.timestamp }
    }

    // A double tap on the IOB chip. Same change as the matching temp target, with no target and no wait.
    private suspend fun applyDirectListCode(mmol: Double) {
        if (mmol == LOCAL_ANYDESK_THIS_PHONE) {
            restartAnyDeskHere()
            return
        }
        if (config.AAPSCLIENT) return
        val code = remoteToggleCode(mmol * Constants.MMOLL_TO_MGDL) ?: return
        applyToggleAction(code)
    }

    private suspend fun applyToggleAction(code: RemoteToggleCode) {
        when (code) {
            RemoteToggleCode.SENSOR_AGE -> {
                val newState = !preferences.get(BooleanNonKey.ApsAutoIsfOldSensorAdjEnabled)
                preferences.put(BooleanNonKey.ApsAutoIsfOldSensorAdjEnabled, newState)
                sendAutoSms("SensorAgeToggle: ${if (newState) "ON" else "OFF"}", noteTag = true)
                carePortalNote("STg${if (newState) "On" else "Off"}", smsText = lastSmsText)
            }
            RemoteToggleCode.CODED_AUTOMATIONS -> {
                val newState = !preferences.get(BooleanKey.ApsAutoIsfCodedAutomationsEnabled)
                preferences.put(BooleanKey.ApsAutoIsfCodedAutomationsEnabled, newState)
                sendAutoSms("CodedAutomationsToggle: ${if (newState) "ON" else "OFF"}", noteTag = true)
                carePortalNote("CATg${if (newState) "On" else "Off"}", smsText = lastSmsText)
            }
            RemoteToggleCode.BOOST -> {
                val newState = !preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)
                preferences.put(BooleanKey.ApsAutoIsfBoostAutomationsEnabled, newState)
                sendAutoSms("BoostToggle: ${if (newState) "ON" else "OFF"}", noteTag = true)
                carePortalNote("BTg${if (newState) "On" else "Off"}", smsText = lastSmsText)
            }
            RemoteToggleCode.SMB_DOWN -> {
                val baseline = nudgeDown(preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline), 0.1)
                val mild = nudgeDown(preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio), 0.1)
                preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryBaseline, baseline)
                preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, mild)
                sendAutoSms("SmbDeliveryDown: baseline=${decimals(baseline, 2)} mildBoost=${decimals(mild, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("SB", baseline, 2, omitLeadingZero = true), smsText = lastSmsText)
                carePortalNote(compactSettingNote("SM", mild, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.SMB_UP -> {
                val baseline = nudgeUp(preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline), 0.5)
                val mild = nudgeUp(preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio), 1.0)
                preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryBaseline, baseline)
                preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, mild)
                sendAutoSms("SmbDeliveryUp: baseline=${decimals(baseline, 2)} mildBoost=${decimals(mild, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("SB", baseline, 2, omitLeadingZero = true), smsText = lastSmsText)
                carePortalNote(compactSettingNote("SM", mild, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.PP_DOWN -> {
                val current = preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal)
                val live = preferences.get(DoubleKey.ApsAutoIsfPpWeight)
                val next = nudgeDown(current, 0.0)
                preferences.put(DoubleKey.ApsAutoIsfPpWeightNormal, next)
                if (liveMatchesBaseline(live, current)) preferences.put(DoubleKey.ApsAutoIsfPpWeight, nudgeDown(live, 0.0))
                sendAutoSms("PpWeightDown: ppISFwt_orig=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("PP", next, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.PP_UP -> {
                val current = preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal)
                val live = preferences.get(DoubleKey.ApsAutoIsfPpWeight)
                val next = nudgeUp(current, 0.15)
                preferences.put(DoubleKey.ApsAutoIsfPpWeightNormal, next)
                if (liveMatchesBaseline(live, current)) preferences.put(DoubleKey.ApsAutoIsfPpWeight, nudgeUp(live, 0.15))
                sendAutoSms("PpWeightUp: ppISFwt_orig=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("PP", next, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.PP_HIGH_DOWN -> {
                val next = nudgeDown(preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh), 0.0)
                preferences.put(DoubleKey.ApsAutoIsfPpWeightHigh, next)
                sendAutoSms("PpWeightHighDown: ppISFwt_high=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("PH", next, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.PP_HIGH_UP -> {
                val next = nudgeUp(preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh), 0.15)
                preferences.put(DoubleKey.ApsAutoIsfPpWeightHigh, next)
                sendAutoSms("PpWeightHighUp: ppISFwt_high=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("PH", next, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.ACCE_DOWN -> {
                val current = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal)
                val live = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
                val next = nudgeDown(current, 0.55, 0.05)
                preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightNormal, next)
                if (liveMatchesBaseline(live, current)) preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, nudgeDown(live, 0.55, 0.05))
                sendAutoSms("AcceWeightDown: acceISFwt_orig=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("AC", next, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.ACCE_UP -> {
                val current = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal)
                val live = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
                val next = nudgeUp(current, 1.0, 0.05)
                preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightNormal, next)
                if (liveMatchesBaseline(live, current)) preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, nudgeUp(live, 1.0, 0.05))
                sendAutoSms("AcceWeightUp: acceISFwt_orig=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("AC", next, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.ACCE_HIGH_DOWN -> {
                val next = nudgeDown(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh), 0.0)
                preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightHigh, next)
                sendAutoSms("AcceWeightHighDown: acceISFwt_high=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("AH", next, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.ACCE_HIGH_UP -> {
                val next = nudgeUp(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh), 1.0)
                preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightHigh, next)
                sendAutoSms("AcceWeightHighUp: acceISFwt_high=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("AH", next, 2, omitLeadingZero = true), smsText = lastSmsText)
            }
            RemoteToggleCode.HIGH_ISF_DOWN -> {
                val next = nudgeDown(preferences.get(DoubleKey.ApsAutoIsfHighBgWeight), 0.0, 0.1)
                preferences.put(DoubleKey.ApsAutoIsfHighBgWeight, next)
                sendAutoSms("HigherIsfRangeWeightDown: higher_ISFrange_weight=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("HI", next, 1), smsText = lastSmsText)
            }
            RemoteToggleCode.HIGH_ISF_UP -> {
                val next = nudgeUp(preferences.get(DoubleKey.ApsAutoIsfHighBgWeight), 2.0, 0.1)
                preferences.put(DoubleKey.ApsAutoIsfHighBgWeight, next)
                sendAutoSms("HigherIsfRangeWeightUp: higher_ISFrange_weight=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("HI", next, 1), smsText = lastSmsText)
            }
            RemoteToggleCode.MAX_LOW_DOWN -> {
                val next = nudgeDown(preferences.get(DoubleKey.ApsAutoIsfMaxLow), 1.0, 0.1)
                preferences.put(DoubleKey.ApsAutoIsfMaxLow, next)
                sendAutoSms("AutoIsfMaxLowDown: autoISF_max_low=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("ML", next, 1), smsText = lastSmsText)
            }
            RemoteToggleCode.MAX_LOW_UP -> {
                val next = nudgeUp(preferences.get(DoubleKey.ApsAutoIsfMaxLow), 3.0, 0.1)
                preferences.put(DoubleKey.ApsAutoIsfMaxLow, next)
                sendAutoSms("AutoIsfMaxLowUp: autoISF_max_low=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("ML", next, 1), smsText = lastSmsText)
            }
            RemoteToggleCode.MAX_DOWN -> {
                val next = nudgeDown(preferences.get(DoubleKey.ApsAutoIsfMax), 1.0, 0.1)
                preferences.put(DoubleKey.ApsAutoIsfMax, next)
                sendAutoSms("AutoIsfMaxNormalDown: autoISF_max=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("MN", next, 1), smsText = lastSmsText)
            }
            RemoteToggleCode.MAX_UP -> {
                val next = nudgeUp(preferences.get(DoubleKey.ApsAutoIsfMax), 3.0, 0.1)
                preferences.put(DoubleKey.ApsAutoIsfMax, next)
                sendAutoSms("AutoIsfMaxNormalUp: autoISF_max=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("MN", next, 1), smsText = lastSmsText)
            }
            RemoteToggleCode.TOD_0002_DOWN -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0002, down = true, "TodOffset0002Down", "tod_offset_0002")
            RemoteToggleCode.TOD_0002_UP -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0002, down = false, "TodOffset0002Up", "tod_offset_0002")
            RemoteToggleCode.TOD_0204_DOWN -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0204, down = true, "TodOffset0204Down", "tod_offset_0204")
            RemoteToggleCode.TOD_0204_UP -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0204, down = false, "TodOffset0204Up", "tod_offset_0204")
            RemoteToggleCode.TOD_0406_DOWN -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0406, down = true, "TodOffset0406Down", "tod_offset_0406")
            RemoteToggleCode.TOD_0406_UP -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0406, down = false, "TodOffset0406Up", "tod_offset_0406")
            RemoteToggleCode.TOD_0609_DOWN -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0609, down = true, "TodOffset0609Down", "tod_offset_0609")
            RemoteToggleCode.TOD_0609_UP -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0609, down = false, "TodOffset0609Up", "tod_offset_0609")
            RemoteToggleCode.TOD_0912_DOWN -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0912, down = true, "TodOffset0912Down", "tod_offset_0912")
            RemoteToggleCode.TOD_0912_UP -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset0912, down = false, "TodOffset0912Up", "tod_offset_0912")
            RemoteToggleCode.TOD_1218_DOWN -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset1218, down = true, "TodOffset1218Down", "tod_offset_1218")
            RemoteToggleCode.TOD_1218_UP -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset1218, down = false, "TodOffset1218Up", "tod_offset_1218")
            RemoteToggleCode.TOD_1822_DOWN -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset1822, down = true, "TodOffset1822Down", "tod_offset_1822")
            RemoteToggleCode.TOD_1822_UP -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset1822, down = false, "TodOffset1822Up", "tod_offset_1822")
            RemoteToggleCode.TOD_2200_DOWN -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset2200, down = true, "TodOffset2200Down", "tod_offset_2200")
            RemoteToggleCode.TOD_2200_UP -> nudgeTodOffset(DoubleKey.ApsAutoIsfTodOffset2200, down = false, "TodOffset2200Up", "tod_offset_2200")
            RemoteToggleCode.GRAPH2 -> {
                val next = !preferences.get(BooleanKey.ApsAutoIsfShowCarbModelCurve)
                preferences.put(BooleanKey.ApsAutoIsfShowCarbModelCurve, next)
                sendAutoSms("Graph2Toggle: ${if (next) "ON" else "OFF"}", noteTag = true)
                carePortalNote(if (next) "G2On" else "G2Off", smsText = lastSmsText)
            }
            RemoteToggleCode.GRAPH5 -> {
                val next = !preferences.get(BooleanKey.ApsAutoIsfShowGraph5)
                preferences.put(BooleanKey.ApsAutoIsfShowGraph5, next)
                sendAutoSms("Graph5Toggle: ${if (next) "ON" else "OFF"}", noteTag = true)
                carePortalNote(if (next) "G5On" else "G5Off", smsText = lastSmsText)
            }
            RemoteToggleCode.CLEAN_GRAPH -> {
                preferences.put(BooleanNonKey.ApsAutoIsfCleanGraphRequested, true)
                sendAutoSms("CleanGraph: no SMBs/arrows, solid green", noteTag = true)
                carePortalNote("CGrph", smsText = lastSmsText)
            }
            // List 3 "Clean graph, no text" (2026-10-10, per explicit request): what CLEAN_GRAPH does, and the graph text lines off
            // (the hypoprediction line stays). Switched back on in Settings.
            RemoteToggleCode.CLEAN_GRAPH_NO_TEXT -> {
                preferences.put(BooleanNonKey.ApsAutoIsfCleanGraphRequested, true)
                preferences.put(BooleanKey.ApsAutoIsfShowGraphText, false)
                sendAutoSms("CleanGraph: no SMBs/arrows, solid green, text lines off", noteTag = true)
                carePortalNote("CGrTx", smsText = lastSmsText)
            }
            // List 3 "Graph back to normal": undoes the two clean-graph codes above (SMB labels on, arrows and line normal, text lines on).
            RemoteToggleCode.GRAPH_RESET -> {
                preferences.put(BooleanNonKey.ApsAutoIsfGraphResetRequested, true)
                preferences.put(BooleanKey.ApsAutoIsfShowGraphText, true)
                sendAutoSms("Graph back to normal: SMB labels/arrows, line colours, text lines on", noteTag = true)
                carePortalNote("CGrOn", smsText = lastSmsText)
            }
            RemoteToggleCode.CLOUD_LOGS -> {
                maintenance.exportCoordinated("REMOTE_TT")
                sendAutoSms("CloudLogsUpload: triggered", noteTag = true)
                carePortalNote("CLup", smsText = lastSmsText)
            }
            RemoteToggleCode.MJ_NO -> setMjState("NOMJremains", "MJstate: NOMJremains", "MJsNO")
            RemoteToggleCode.MJ3 -> setMjState("MJ3", "MJstate: MJ3", "MJs3")
            RemoteToggleCode.MJ_ACTIVE -> setMjState("MJ active", "MJstate: MJ active", "MJsAc")
            RemoteToggleCode.MJ2 -> setMjState("MJ2", "MJstate: MJ2", "MJs2")
            RemoteToggleCode.PROFILE_STANDARD -> {
                switchToStandardAtSharedTier(dateUtil.now(), evenOnSteroid = true, automation = "Profile Standard button")
                val name = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
                sendAutoSms("Profile: Standard ($name)", noteTag = true)
                carePortalNote("PrSt", smsText = lastSmsText)
            }
            RemoteToggleCode.PROFILE_LOW -> {
                switchToLowAtSharedTier(dateUtil.now(), "AutoISF: Low", evenOnSteroid = true)
                val name = preferences.get(StringKey.ApsAutoIsfLowProfileName)
                sendAutoSms("Profile: Low ($name)", noteTag = true)
                carePortalNote("PrLow", smsText = lastSmsText)
            }
            RemoteToggleCode.SENSOR_AGE_CODE -> {
                val newState = !preferences.get(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled)
                preferences.put(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled, newState)
                sendAutoSms("SensorAgeCode: ${if (newState) "ON" else "OFF"}", noteTag = true)
                carePortalNote("SAC${if (newState) "On" else "Off"}", smsText = lastSmsText)
            }
            RemoteToggleCode.LIBRE_UKF1 -> applyLibreUkf1()
            RemoteToggleCode.MJ_START -> relayMj(start = true)
            RemoteToggleCode.MJ_RESTORE -> relayMj(start = false)
            RemoteToggleCode.STEROID_START -> relaySteroid(StringKey.ApsAutoIsfSteroid110ProfileName, 75, "Turn SteroidsON", "SteroidsON", turnOn = true)
            RemoteToggleCode.STEROID_130 -> relaySteroid(StringKey.ApsAutoIsfSteroid130ProfileName, 78, "Steroids 110% are ON.. press to increase? to 130", "Steroids130", turnOn = null)
            RemoteToggleCode.STEROID_150 -> relaySteroid(StringKey.ApsAutoIsfSteroid150ProfileName, 81, "Steroids 130% are ON.. press to increase? to 150", "Steroids150", turnOn = null)
            RemoteToggleCode.STEROID_190 -> relaySteroid(StringKey.ApsAutoIsfSteroid190ProfileName, 84, "Steroids 150% are ON.. press to increase? to 190", "Steroids190", turnOn = null)
            RemoteToggleCode.STEROID_250 -> relaySteroid(StringKey.ApsAutoIsfSteroid250ProfileName, 88, "Steroids 190% are ON.. press to increase? to 250", "Steroids250", turnOn = null)
            RemoteToggleCode.STEROID_300 -> relaySteroid(StringKey.ApsAutoIsfSteroid300ProfileName, null, "Steroid tier G selected", "Steroids300", turnOn = true, weight = null)
            RemoteToggleCode.STEROID_OFF -> relaySteroid(StringKey.ApsAutoIsfSteroid100ProfileName, 71, "Steroids are ON.. press to turn OFF? 71_0.71", "SteroidsOff", turnOn = false, weight = 0.71)
            RemoteToggleCode.ALARMS_OFF -> alarmsOff()
            RemoteToggleCode.ALARMS_ON -> alarmsOn(cancelTt = true, note = "AlrmOn")
            RemoteToggleCode.ANYDESK -> restartAnyDesk()
            RemoteToggleCode.UKF1_DOSING -> toggleBool(
                BooleanKey.ApsAutoIsfUseUkf1ForDosing,
                "AutoISF calcs UKF1",
                "U1D",
            )
            RemoteToggleCode.TIER3_BOOST -> toggleBool(
                BooleanKey.ApsAutoIsfUamBoostEnabled,
                "Tier 3 UAM Boost",
                "T3B",
            )
            RemoteToggleCode.PROFILE_BATCH_AUTO -> toggleNonBool(
                BooleanNonKey.ApsAutoIsfProfileBatchAutoEnabled,
                "Profile batch auto",
                "Bt1",
            )
            RemoteToggleCode.PROFILE_BATCH_REVERT -> toggleNonBool(
                BooleanNonKey.ApsAutoIsfProfileBatchRevertEnabled,
                "Profile batch revert",
                "Bt2",
            )
            RemoteToggleCode.PROFILE_BATCH_REVERT_C -> toggleNonBool(
                BooleanNonKey.ApsAutoIsfProfileBatchRevertCEnabled,
                "Profile batch revert Tier C",
                "Bt3",
            )
            RemoteToggleCode.TIER_SET_A -> setSharedTier(0, "A", "TierSetA")
            RemoteToggleCode.TIER_SET_B -> setSharedTier(1, "B", "TierSetB")
            RemoteToggleCode.TIER_SET_C -> setSharedTier(2, "C", "TierSetC")
            RemoteToggleCode.FAST_RISE -> toggleBool(BooleanKey.ApsAutoIsfFastRiseEnabled, "Fast rise", "FR")
            RemoteToggleCode.LOW_REBOUND -> toggleBool(BooleanKey.ApsAutoIsfLowReboundGuardEnabled, "LoReb", "LR")
            RemoteToggleCode.HP1_OVERRIDE -> toggleBool(BooleanKey.ApsAutoIsfHp1OverrideEnabled, "HP1 insulin help", "HP1h")
            RemoteToggleCode.T3_UNRESTRICTED -> toggleBool(BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled, "T3 unrestricted", "T3U")
            RemoteToggleCode.BOOST_SCALE_DOWN -> nudgeDouble(DoubleKey.ApsAutoIsfUamBoostScale, -0.25, 0.1, 2.9, "BoostScaleDown", "BS", 2)
            RemoteToggleCode.BOOST_SCALE_UP -> nudgeDouble(DoubleKey.ApsAutoIsfUamBoostScale, 0.25, 0.1, 2.9, "BoostScaleUp", "BS", 2)
            RemoteToggleCode.BOOST_MAX_DOWN -> nudgeDouble(DoubleKey.ApsAutoIsfUamBoostMaxBolus, -0.25, 0.1, 10.0, "BoostMaxDown", "BMx", 2)
            RemoteToggleCode.BOOST_MAX_UP -> nudgeDouble(DoubleKey.ApsAutoIsfUamBoostMaxBolus, 0.25, 0.1, 10.0, "BoostMaxUp", "BMx", 2)
            RemoteToggleCode.BOOST_IOB_DOWN -> nudgeBoostIob(-5, "BoostIobMaxDown")
            RemoteToggleCode.BOOST_IOB_UP -> nudgeBoostIob(5, "BoostIobMaxUp")
            // 2026-11-16, per explicit request: as 3426 and the pp/acce rows, the normal (Or) dura weight moves, and the live one with it
            // while the two are equal. No baseline yet (first use on this phone): it starts from the live value.
            RemoteToggleCode.DURA_WEIGHT_DOWN, RemoteToggleCode.DURA_WEIGHT_UP -> {
                if (preferences.getIfExists(DoubleKey.ApsAutoIsfDuraWeightNormal) == null) {
                    preferences.put(DoubleKey.ApsAutoIsfDuraWeightNormal, preferences.get(DoubleKey.ApsAutoIsfDuraWeight))
                }
                val delta = if (code == RemoteToggleCode.DURA_WEIGHT_UP) 0.1 else -0.1
                val current = preferences.get(DoubleKey.ApsAutoIsfDuraWeightNormal)
                val live = preferences.get(DoubleKey.ApsAutoIsfDuraWeight)
                val next = (current + delta).coerceIn(0.0, 3.0)
                preferences.put(DoubleKey.ApsAutoIsfDuraWeightNormal, next)
                if (liveMatchesBaseline(live, current)) preferences.put(DoubleKey.ApsAutoIsfDuraWeight, (live + delta).coerceIn(0.0, 3.0))
                val smsName = if (code == RemoteToggleCode.DURA_WEIGHT_UP) "DuraWeightUp" else "DuraWeightDown"
                sendAutoSms("$smsName: duraISFwt_orig=${decimals(next, 2)}", noteTag = true)
                carePortalNote(compactSettingNote("D", next, 2), smsText = lastSmsText)
            }
            RemoteToggleCode.LIBRE_SLOPE_DOWN -> nudgeLibreSlope(-0.01, "LibreSlopeDown")
            RemoteToggleCode.LIBRE_SLOPE_UP -> nudgeLibreSlope(0.01, "LibreSlopeUp")
            RemoteToggleCode.LIBRE_OFFSET_DOWN -> nudgeLibreOffset(-0.05, "LibreOffsetDown")
            RemoteToggleCode.LIBRE_OFFSET_UP -> nudgeLibreOffset(0.05, "LibreOffsetUp")
            RemoteToggleCode.WIZARD_PCT_DOWN -> nudgeWizardPct(-5, "WizardPctDown")
            RemoteToggleCode.WIZARD_PCT_UP -> nudgeWizardPct(5, "WizardPctUp")
            RemoteToggleCode.MILD_BOOST_DOWN -> nudgeDouble(DoubleKey.ApsAutoIsfMildBoostRatio, -0.25, 0.1, 1.0, "MildBoostDown", "MB", 2, omitLeadingZero = true)
            RemoteToggleCode.MILD_BOOST_UP -> nudgeDouble(DoubleKey.ApsAutoIsfMildBoostRatio, 0.25, 0.1, 1.0, "MildBoostUp", "MB", 2, omitLeadingZero = true)
            RemoteToggleCode.SMB_OFFSET_DOWN -> nudgeDouble(DoubleKey.ApsAutoIsfSmbOffsetOverride, -0.1, 0.50, 1.50, "SmbOffsetDown", "SO", 1)
            RemoteToggleCode.SMB_OFFSET_UP -> nudgeDouble(DoubleKey.ApsAutoIsfSmbOffsetOverride, 0.1, 0.50, 1.50, "SmbOffsetUp", "SO", 1)
            RemoteToggleCode.PEAK_INSULIN_DOWN -> nudgeInsulinPeak(-5, "PeakInsulinTimeDown")
            RemoteToggleCode.PEAK_INSULIN_UP -> nudgeInsulinPeak(5, "PeakInsulinTimeUp")
            RemoteToggleCode.MJ_BUTTONS -> toggleBool(BooleanKey.ApsAutoIsfMjKotlinButtonsEnabled, "MJ buttons", "MJB")
            RemoteToggleCode.STEROID_BUTTON -> toggleBool(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled, "Steroid buttons", "StB")
            RemoteToggleCode.LOCATION_SMS -> toggleBool(BooleanKey.AutomationCodedLocationsEnabled, "Location texts", "Loc")
            RemoteToggleCode.LOCATION_THIS_PHONE -> setLocationSmsPhone()
            RemoteToggleCode.LIVE_STEPS -> toggleBool(BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual, "Stepcount import from remote main AAPS phone", "LSt")
            RemoteToggleCode.ALARM_HYPO_SET -> setAlarmHypoStateByHand(true)
            RemoteToggleCode.ALARM_HYPO_CLEAR -> setAlarmHypoStateByHand(false)
            RemoteToggleCode.LIVE_MJ_STATE -> toggleBool(BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual, "MJ state copy from the loop phone", "LMJ")
            RemoteToggleCode.INSULIN_TOTALS -> toggleBool(BooleanKey.ApsAutoIsfShowInsulinTotals, "Insulin totals row", "ITt")
            RemoteToggleCode.LOOP_INTERVAL -> toggleBool(BooleanKey.ApsAutoIsfLoopEveryMinute, "Loop every minute (off = every 5 min)", "Lp1")
            RemoteToggleCode.STAGE_APK -> stageNewestApk("list", notify = true)
            RemoteToggleCode.INSTALL_APK -> installNewestApk("list")
            RemoteToggleCode.ADB_START -> attemptAdbWirelessStart("list")
        }
    }

    private suspend fun setLocationSmsPhone() {
        val model = thisPhoneModel()
        if (model.isEmpty()) {
            sendAutoSms("Location texts from this phone are not available here")
            return
        }
        val current = preferences.get(StringKey.AutomationLocationSmsDeviceModel).trim()
        val next = if (current.equals(model, ignoreCase = true)) "" else model
        preferences.put(StringKey.AutomationLocationSmsDeviceModel, next)
        sendAutoSms(if (next.isEmpty()) "Location texts from this phone: OFF" else "Location texts from this phone: $next", noteTag = true)
        carePortalNote(if (next.isEmpty()) "LocPOff" else "LocPOn", smsText = lastSmsText)
    }

    // Peak time of the insulin on the running profile, in minutes. 35 to 120, step 5.
    private suspend fun nudgeInsulinPeak(delta: Int, smsName: String) {
        val current = profileFunction.getRunningOrRequestedICfg() ?: return
        val next = (current.peak + delta).coerceIn(35, 120)
        if (next == current.peak) return
        val edited = current.deepClone()
        edited.setPeak(next)
        if (!profileFunction.createProfileSwitchWithNewInsulin(edited, Sources.Automation)) return
        sendAutoSms("$smsName: insulinPeak=$next", noteTag = true)
        carePortalNote("IP" + next.toString().padStart(3, '0'), smsText = lastSmsText)
    }

    private suspend fun nudgeBoostIob(delta: Int, smsName: String) {
        val next = (preferences.get(IntKey.ApsAutoIsfUamBoostMaxIobPercent) + delta).coerceIn(1, 100)
        preferences.put(IntKey.ApsAutoIsfUamBoostMaxIobPercent, next)
        sendAutoSms("$smsName: $next%", noteTag = true)
        carePortalNote(compactSettingNote("BIm", next.toDouble(), 1), smsText = lastSmsText)
    }

    // Move the saved Libre slope, and the live slope when it still matches that saved value.
    private suspend fun nudgeLibreSlope(delta: Double, smsName: String) {
        val orig = preferences.get(DoubleNonKey.ApsAutoIsfLibreSlopeOrig)
        val live = preferences.get(DoubleKey.FslCalSlope)
        val next = (orig + delta).coerceIn(0.60, 1.00)
        preferences.put(DoubleNonKey.ApsAutoIsfLibreSlopeOrig, next)
        if (liveMatchesBaseline(live, orig)) preferences.put(DoubleKey.FslCalSlope, (live + delta).coerceIn(0.60, 1.00))
        sendAutoSms("$smsName: ${fixedDecimals(next, 2)}", noteTag = true)
        carePortalNote(compactSettingNote("LS", next, 2, omitLeadingZero = true), smsText = lastSmsText)
    }

    // Move the saved Libre offset, and the live offset when it still matches that saved value.
    // The remote step stays inside 1.20 to 1.60 even though the stored key allows a wider range.
    private suspend fun nudgeLibreOffset(delta: Double, smsName: String) {
        val orig = preferences.get(DoubleNonKey.ApsAutoIsfLibreOffsetOrig)
        val live = preferences.get(DoubleKey.FslCalOffset)
        val next = (orig + delta).coerceIn(1.20, 1.60)
        preferences.put(DoubleNonKey.ApsAutoIsfLibreOffsetOrig, next)
        if (liveMatchesBaseline(live, orig)) preferences.put(DoubleKey.FslCalOffset, (live + delta).coerceIn(1.20, 1.60))
        sendAutoSms("$smsName: ${fixedDecimals(next, 2)}", noteTag = true)
        carePortalNote(compactSettingNote("L", next, 2), smsText = lastSmsText)
    }

    // Wizard bolus percent. Down stops at 50. Up stops at 100.
    private suspend fun nudgeWizardPct(delta: Int, smsName: String) {
        val current = preferences.get(IntKey.OverviewBolusPercentage)
        val next = if (delta < 0) (current + delta).coerceAtLeast(50) else (current + delta).coerceAtMost(100)
        preferences.put(IntKey.OverviewBolusPercentage, next)
        sendAutoSms("$smsName: $next%", noteTag = true)
        carePortalNote(wizardBolusNote(next), smsText = lastSmsText)
    }

    // Step a stored number and write the same short note the other app uses.
    private suspend fun nudgeDouble(key: DoubleKey, delta: Double, floor: Double, cap: Double, smsName: String, notePrefix: String, places: Int, omitLeadingZero: Boolean = false) {
        val next = (preferences.get(key) + delta).coerceIn(floor, cap)
        preferences.put(key, next)
        sendAutoSms("$smsName: ${fixedDecimals(next, places)}", noteTag = true)
        carePortalNote(compactSettingNote(notePrefix, next, places, omitLeadingZero), smsText = lastSmsText)
    }

    private suspend fun toggleBool(key: BooleanKey, sms: String, note: String) {
        val next = !preferences.get(key)
        preferences.put(key, next)
        sendAutoSms("$sms: ${if (next) "ON" else "OFF"}", noteTag = true)
        carePortalNote("$note${if (next) "On" else "Off"}", smsText = lastSmsText)
    }

    private suspend fun toggleNonBool(key: BooleanNonKey, sms: String, note: String) {
        val next = !preferences.get(key)
        preferences.put(key, next)
        sendAutoSms("$sms: ${if (next) "ON" else "OFF"}", noteTag = true)
        carePortalNote("$note${if (next) "On" else "Off"}", smsText = lastSmsText)
    }

    // Clears both holds, then moves Standard and Low onto that rung.
    private suspend fun setSharedTier(index: Int, letter: String, note: String) {
        preferences.put(BooleanNonKey.ApsAutoIsfProfileBatchRevertEnabled, false)
        preferences.put(BooleanNonKey.ApsAutoIsfProfileBatchRevertCEnabled, false)
        val moved = resetToRung(dateUtil.now(), index, ready = true, reason = "Set shared tier $letter")
        sendAutoSms("Tier set $letter")
        if (moved) carePortalNote(note)
    }

    // Virtual pump only. A live pump forces the smoother off and says why.
    private suspend fun applyLibreUkf1() {
        val virtual = activePlugin.activePump is VirtualPump && !config.AAPSCLIENT
        if (!virtual) {
            preferences.put(BooleanNonKey.ApsAutoIsfFslUseUkfSmoothing, false)
            sendAutoSms("LibreUKFset1 blocked: Virtual Pump only", noteTag = true)
            carePortalNote("UKF1Block", smsText = lastSmsText)
            return
        }
        val next = !preferences.get(BooleanNonKey.ApsAutoIsfFslUseUkfSmoothing)
        preferences.put(BooleanNonKey.ApsAutoIsfFslUseUkfSmoothing, next)
        sendAutoSms("LibreUKFset1 Virtual: ${if (next) "ON" else "OFF"}", noteTag = true)
        carePortalNote(if (next) "UKF1VOn" else "UKF1VOff", smsText = lastSmsText)
    }

    // Same steps as the MJ buttons: low or standard profile, weight, IOB threshold, and the MJ state.
    private suspend fun relayMj(start: Boolean) {
        if (config.AAPSCLIENT || !preferences.get(BooleanKey.AutomationStatesEnabled)) return
        val now = dateUtil.now()
        if (start) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.35)
            raiseIobTh(70)
            switchToLowAtSharedTier(now, "AutoISF: MJ", evenOnSteroid = true)
            setMjState("MJ active", "Injection MJ 0.35_.70", "MJ active")
        } else {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
            raiseIobTh(70)
            switchToStandardAtSharedTier(now, evenOnSteroid = true, automation = "MJ button")
            setMjState("NOMJremains", "MJ dose 4+ days old", "NOMJremains")
        }
    }

    /**
     * AlarmsOff button (2026-12-10, per explicit request, as the v3 automation): a TT of 5.0 for 3 hours and the state
     * Alarms = AlarmsOFF. Until the TT ends the AutoISF phone alerts (H4, A4, sensor, pod, battery and the others) come as a
     * note, and the app's pump unreachable and missed BG readings alerts are paused. A pause only makes a kind that rings
     * silent until its end: a kind the user set to Off stays Off, and nothing has to be switched back on.
     */
    private suspend fun alarmsOff() {
        if (config.AAPSCLIENT) return
        val now = dateUtil.now()
        val targetMgdl = ALARMS_OFF_TT_MMOL * Constants.MMOLL_TO_MGDL
        persistenceLayer.insertAndCancelCurrentTemporaryTarget(
            temporaryTarget = TT(
                timestamp = now,
                duration = ALARMS_OFF_MINUTES * 60_000L,
                reason = TT.Reason.CUSTOM,
                lowTarget = targetMgdl,
                highTarget = targetMgdl
            ),
            action = Action.TT,
            source = Sources.Automation,
            note = "AutoISF: AlarmsOff",
            listValues = listOf(
                ValueWithUnit.TETTReason(TT.Reason.CUSTOM),
                ValueWithUnit.Mgdl(targetMgdl),
                ValueWithUnit.Minute(ALARMS_OFF_MINUTES)
            )
        )
        setNamedState(ALARMS_STATE_NAME, ALARMS_STATE_OFF)
        val until = now + ALARMS_OFF_MINUTES * 60_000L
        val kinds = kindsToPause(alerts.pauses.value, until)
        if (kinds.isNotEmpty()) alerts.pause(kinds, until)
        preferences.put(LongNonKey.ApsAutoIsfAlarmsPauseUntil, until)
        aapsLogger.info(LTag.APS, "AlarmsOff: TT 5.0 for $ALARMS_OFF_MINUTES min, paused ${kinds.joinToString { it.id }}")
        carePortalNote("AlrmOff")
    }

    /**
     * AlarmsOn button, and the reversal when the AlarmsOff TT is gone: the state back to AlarmsON, and only the pauses that
     * AlarmsOff set are ended. [cancelTt] also ends the TT 5.0 (the button). Nothing else is switched on.
     */
    private suspend fun alarmsOn(cancelTt: Boolean, note: String) {
        if (config.AAPSCLIENT) return
        val now = dateUtil.now()
        setNamedState(ALARMS_STATE_NAME, ALARMS_STATE_ON)
        val kinds = kindsToResume(alerts.pauses.value, preferences.get(LongNonKey.ApsAutoIsfAlarmsPauseUntil))
        if (kinds.isNotEmpty()) alerts.resume(kinds)
        preferences.put(LongNonKey.ApsAutoIsfAlarmsPauseUntil, 0L)
        if (cancelTt && isAlarmsOffTt(persistenceLayer.getTemporaryTargetActiveAt(now)?.lowTarget)) {
            persistenceLayer.cancelCurrentTemporaryTargetIfAny(
                timestamp = now,
                action = Action.CANCEL_TT,
                source = Sources.Automation,
                note = "AutoISF: AlarmsOn",
                listValues = emptyList(),
            )
        }
        aapsLogger.info(LTag.APS, "AlarmsOn ($note): resumed ${kinds.joinToString { it.id }}")
        carePortalNote(note)
    }

    /** Alarms back on when their TT 5.0 has ended, was cancelled or was replaced (2026-12-10, as the v3 reversal automation). */
    private suspend fun applyAlarmsOffReversal(now: Long) {
        if (config.AAPSCLIENT) return
        val state = states().getState(ALARMS_STATE_NAME)
        if (!alarmsOffShouldRevert(state, persistenceLayer.getTemporaryTargetActiveAt(now)?.lowTarget)) return
        alarmsOn(cancelTt = false, note = "AlrmRev")
    }

    // Same steps as the steroid buttons. turnOn null leaves the Steroids state as it is.
    private suspend fun relaySteroid(nameKey: StringKey, iobTh: Int?, sms: String, note: String, turnOn: Boolean?, weight: Double? = 0.70) {
        if (config.AAPSCLIENT || !preferences.get(BooleanKey.AutomationStatesEnabled)) return
        val now = dateUtil.now()
        val target = preferences.get(nameKey)
        val isTierG = nameKey == StringKey.ApsAutoIsfSteroid300ProfileName
        // 2026-12-05: Steroids ON turns "Steroids use tier C" on and puts the steroid profile into Standard tier C first. Steroids Off
        // with that setting goes to tier B and puts the old tier C back, instead of switching to Steroid100
        if (turnOn != false) steroidToTierC(target)
        if (isTierG && (target.isBlank() || !writeNamedPercent(now, target, 100, 0, note, reassertSame = true))) return
        if (turnOn == true) setNamedState("Steroids", "SteroidsON")
        if (turnOn == false) {
            cancelPendingSteroidRestore()
            setNamedState("Steroids", "Steroids Off")
        }
        if (turnOn == false && steroidsUseTierC()) restoreTierCAfterSteroids(now, always = true)
        else if (!isTierG) writeNamedPercent(now, target, 100, 0, note, reassertSame = true)
        if (iobTh != null) preferences.put(IntKey.ApsAutoIsfIobThPercent, iobTh)
        if (weight != null) preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, weight)
        sendAutoSms(sms, noteTag = true)
        carePortalNote(note, smsText = lastSmsText)
    }

    private fun setNamedState(group: String, value: String) {
        val store = states()
        if (store.hasStateValues(group) && value in store.getStateValues(group)) store.setState(group, value)
    }

    // The live phone's MJ notes, copied once. Since 2026-10-08 this also takes NOMJremains and the manual List 1 state notes
    // (MJsAc, MJsNO, MJs2, MJs3, see mjStateForRelayNote), not only "MJ active": the live phone set MJ3 by hand at 12:25 and this
    // phone stayed on "MJ active" all evening. The newest such note wins. Switchable with ApsAutoIsfUseLiveMjStateOnVirtual.
    // A note this phone wrote itself is skipped. The press that wrote it already set the state.
    // A note downloaded from the live site still sets the state.
    private suspend fun applyLiveMjNote(now: Long) {
        if (!preferences.get(BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual)) return
        if (!preferences.get(BooleanKey.NsClientSecondaryEnabled)) return
        if (config.AAPSCLIENT || !preferences.get(BooleanKey.AutomationStatesEnabled)) return
        val seen = preferences.get(LongNonKey.ApsAutoIsfMjActiveNoteAt)
        val from = if (seen == 0L) now - 16L * 24 * 60 * 60 * 1000 else seen
        val writtenHere = persistenceLayer.getUserEntryDataFromTime(from)
            .filter { it.source == Sources.Automation && mjStateForRelayNote(it.note) != null }
            .map { it.timestamp }
            .toSet()
        val hit = persistenceLayer.getTherapyEventDataFromTime(from, TE.Type.NOTE, true)
            .filter {
                it.isValid && it.timestamp > seen && mjStateForRelayNote(it.note) != null && it.timestamp !in writtenHere
            }
            .maxByOrNull { it.timestamp } ?: return
        val wanted = mjStateForRelayNote(hit.note) ?: return
        val store = states()
        if (store.hasStateValues("MJ") && wanted in store.getStateValues("MJ") && !store.inState("MJ", wanted)) {
            store.setState("MJ", wanted)
            sendAutoSms("$wanted from Nightscout")
        }
        preferences.put(LongNonKey.ApsAutoIsfMjActiveNoteAt, hit.timestamp.coerceAtMost(now))
    }

    // The Standard and Low roles a "SetRole <prefKey>=<profile>" Note can name.
    private val setRoleNoteKeys = listOf(
        StringKey.ApsAutoIsfStandardProfileName,
        StringKey.ApsAutoIsfStandardTierAProfileName,
        StringKey.ApsAutoIsfStandardTierBProfileName,
        StringKey.ApsAutoIsfStandardTierCProfileName,
        StringKey.ApsAutoIsfLowProfileName,
        StringKey.ApsAutoIsfLowTierAProfileName,
        StringKey.ApsAutoIsfLowTierBProfileName,
        StringKey.ApsAutoIsfLowTierCProfileName,
        StringKey.ApsAutoIsfMjTierAProfileName,
        // 2026-10-08: the six Steroid roles, as in 3426's setRoleNoteKeys. A client's role picker can name them, and this app ignored
        // those notes before.
        StringKey.ApsAutoIsfSteroid100ProfileName,
        StringKey.ApsAutoIsfSteroid110ProfileName,
        StringKey.ApsAutoIsfSteroid130ProfileName,
        StringKey.ApsAutoIsfSteroid150ProfileName,
        StringKey.ApsAutoIsfSteroid190ProfileName,
        StringKey.ApsAutoIsfSteroid250ProfileName,
        StringKey.ApsAutoIsfSteroid300ProfileName,
    )

    /**
     * How old a SetRole Note may be and still be applied. Long enough for the slow secondary Nightscout path, which
     * takes 40 to 70 minutes, short enough that a stale assignment does not fire after a restart.
     */
    private val SET_ROLE_NOTE_MAX_AGE_HOURS = 6L

    /**
     * When a Note reached this phone: its own arrival time, or the time written on it when the row has no arrival
     * time. The SetRole receiver counts by this, not by the written time, because a relayed Note arrives long after
     * it was written. See [applySetRoleNotes] for the incident.
     */
    private fun setRoleNoteArrivedAt(note: TE): Long = maxOf(note.dateCreated, note.timestamp)

    // 2026-10-07: the Note channel of SetRole, which 3426 has and this port lacked. A client's profile switch dialog writes a
    // "SetRole <prefKey>=<profile>" Note as well as the coded 51 to 57 minute switch. Each Note is applied once, in time order,
    // tracked by a saved cursor. On the first run the cursor is set to now and nothing old is replayed.
    //
    // 2026-12-28, per explicit request: the cursor follows when a Note REACHED this phone, not the time written on it.
    // A client's Note comes in 40 to 70 minutes late but keeps the time it was written, while this fork writes its own
    // careportal Notes every cycle, so the old cursor sat at "now" and every late Note was older than it and was
    // dropped without a trace. Five rounds of Standard tier assignments were lost that way on 27 and 28 December.
    private suspend fun applySetRoleNotes(now: Long) {
        if (config.AAPSCLIENT) return
        val handledAt = preferences.get(LongNonKey.ApsAutoIsfSetRoleNoteHandledAt)
        if (handledAt == 0L) {
            preferences.put(LongNonKey.ApsAutoIsfSetRoleNoteHandledAt, now)
            return
        }
        val notes = persistenceLayer.getTherapyEventDataFromTime(now - T.days(2).msecs(), TE.Type.NOTE, true)
            .filter { it.isValid && setRoleNoteArrivedAt(it) > handledAt }
        for (note in notes) {
            val text = note.note.orEmpty()
            if (!text.startsWith("SetRole ")) continue
            // A Note older than this was either already acted on or is too stale to act on now: a role the user asked
            // for yesterday should not land on today's profile set.
            if (now - note.timestamp > T.hours(SET_ROLE_NOTE_MAX_AGE_HOURS).msecs()) {
                aapsLogger.debug(LTag.APS, "SetRole note too old to apply: $text")
                continue
            }
            val body = text.removePrefix("SetRole ").trim()
            val eq = body.indexOf('=')
            if (eq <= 0) continue
            val roleKey = setRoleNoteKeys.firstOrNull { it.key == body.substring(0, eq).trim() } ?: continue
            val profileName = body.substring(eq + 1).trim()
            if (applySetRole(roleKey, profileName)) {
                sendAutoSms("SetRole(note): ${roleKey.key} -> $profileName", noteTag = true)
                carePortalNote("RoleSet", smsText = lastSmsText)
            } else {
                // applySetRole refuses a profile this phone does not have and a Steroid name on a Standard or Low
                // role. Both used to fail in silence, which is how the dropped Notes stayed hidden.
                aapsLogger.debug(LTag.APS, "SetRole note not applied: $text")
            }
        }
        // Advance past every Note in the window, matched or not, so a phone that never receives a SetRole Note does
        // not re-scan the same 2 days every cycle.
        notes.maxOfOrNull { setRoleNoteArrivedAt(it) }?.let {
            preferences.put(LongNonKey.ApsAutoIsfSetRoleNoteHandledAt, it.coerceAtMost(now))
        }
    }

    // A 100% profile switch of 51 to 57 minutes names a Standard or Low role, then the switch is made indefinite.
    private suspend fun applySetRoleDuration(now: Long) {
        val cursor = preferences.get(LongNonKey.ApsAutoIsfSetRoleDurationHandledAt)
        val active = persistenceLayer.getProfileSwitchActiveAt(now) ?: return
        if (!active.isValid || active.timestamp <= cursor) return
        val roleIndex = (active.duration / 60_000L).toInt() - 50
        if (active.percentage == 100 && roleIndex in 1..7) {
            val roleKey = setRoleKeyForIndex(roleIndex)
            if (roleKey != null && applySetRole(roleKey, active.profileName)) {
                writeNamedPercent(now, active.profileName, 100, 0, "SetRole", reassertSame = true)
                sendAutoSms("SetRole(dur): ${roleKey.key} -> ${active.profileName}", noteTag = true)
                carePortalNote("RoleSet", smsText = lastSmsText)
            }
        }
        preferences.put(LongNonKey.ApsAutoIsfSetRoleDurationHandledAt, active.timestamp)
    }

    private fun setRoleKeyForIndex(oneBasedIndex: Int): StringKey? = listOf(
        StringKey.ApsAutoIsfStandardProfileName,
        StringKey.ApsAutoIsfStandardTierBProfileName,
        StringKey.ApsAutoIsfStandardTierCProfileName,
        StringKey.ApsAutoIsfLowProfileName,
        StringKey.ApsAutoIsfLowTierAProfileName,
        StringKey.ApsAutoIsfLowTierBProfileName,
        StringKey.ApsAutoIsfLowTierCProfileName,
    ).getOrNull(oneBasedIndex - 1)

    private fun applySetRole(roleKey: StringKey, profileName: String): Boolean {
        val name = profileName.trim()
        if (name.isBlank()) return false
        if (profileRepository.profile.value?.getSpecificProfile(name) == null) return false
        if (name.contains("steroid", ignoreCase = true) || name.contains("%")) return false
        if (roleKey == StringKey.ApsAutoIsfStandardProfileName || roleKey == StringKey.ApsAutoIsfLowProfileName) {
            alignEffectiveProfileRoles(name)
        }
        preferences.put(roleKey, name)
        keepSteroidsOff()
        return true
    }

    // Manual MJ state. Written only when that value is one of the stored choices, so a short list cannot crash the loop.
    private suspend fun setMjState(value: String, sms: String, note: String) {
        val store = states()
        if (preferences.get(BooleanKey.AutomationStatesEnabled) && store.hasStateValues("MJ") && value in store.getStateValues("MJ")) {
            store.setState("MJ", value)
        }
        sendAutoSms(sms, noteTag = true)
        carePortalNote(note, smsText = lastSmsText)
    }

    private fun roleKeyForBlankFill(key: String): StringKey? = when (key) {
        StringKey.ApsAutoIsfStandardProfileName.key -> StringKey.ApsAutoIsfStandardProfileName
        StringKey.ApsAutoIsfLowProfileName.key -> StringKey.ApsAutoIsfLowProfileName
        StringKey.ApsAutoIsfStandardTierAProfileName.key -> StringKey.ApsAutoIsfStandardTierAProfileName
        StringKey.ApsAutoIsfStandardTierBProfileName.key -> StringKey.ApsAutoIsfStandardTierBProfileName
        StringKey.ApsAutoIsfStandardTierCProfileName.key -> StringKey.ApsAutoIsfStandardTierCProfileName
        StringKey.ApsAutoIsfLowTierAProfileName.key -> StringKey.ApsAutoIsfLowTierAProfileName
        StringKey.ApsAutoIsfLowTierBProfileName.key -> StringKey.ApsAutoIsfLowTierBProfileName
        StringKey.ApsAutoIsfLowTierCProfileName.key -> StringKey.ApsAutoIsfLowTierCProfileName
        else -> null
    }

    private suspend fun nudgeTodOffset(key: DoubleKey, down: Boolean, smsName: String, smsField: String) {
        val current = preferences.get(key)
        val next = if (down) nudgeDown(current, -2.0, 0.1) else nudgeUp(current, 2.0, 0.1)
        preferences.put(key, next)
        sendAutoSms("$smsName: $smsField=${decimals(next, 2)}", noteTag = true)
        carePortalNote(todOffsetNote(next), smsText = lastSmsText)
    }

    private var lastCareNoteAt = 0L
    private val cycleNotes = StringBuilder()

    /**
     * The text is kept for the CarePortal note that follows it (see carePortalNote). [noteTag]: a note follows this SMS.
     * Its time is taken now and added to the SMS as a tag ([NoteSmsTexts.tagged]), so a full AAPS that receives the SMS can
     * save the text for the same note (2026-11-09, per explicit request).
     */
    private fun sendAutoSms(text: String, noteTag: Boolean = false) {
        val now = dateUtil.now()
        lastSmsText = text
        lastSmsAt = now
        lastSmsNoteTimestamp = if (noteTag) nextCareNoteTimestamp(now) else 0L
        smsCommunicator.sendNotificationToAllNumbers(if (noteTag) NoteSmsTexts.tagged(text, lastSmsNoteTimestamp) else text)
        aapsLogger.debug(LTag.APS, text)
    }

    /** A note time after every note time given out before, so two notes never share one */
    private fun nextCareNoteTimestamp(now: Long): Long {
        val ts = if (now <= lastCareNoteAt) lastCareNoteAt + 1 else now
        lastCareNoteAt = ts
        return ts
    }

    private fun sendAutoSmsToNumbers(text: String, key: StringKey) {
        preferences.get(key).split(";")
            .map { it.replace("\\s+".toRegex(), "") }
            .filter { it.isNotEmpty() }
            .forEach { number -> smsCommunicator.sendSMS(Sms(number, text)) }
    }

    // A client never copies or installs. Drive is not fetched here: the APK must already be on the phone.
    private suspend fun stageNewestApk(reason: String, notify: Boolean): StageOutcome {
        if (config.AAPSCLIENT) {
            aapsLogger.info(LTag.APS, "APK stage skipped on a client ($reason)")
            return StageOutcome(ok = false, copiedByApp = false, detail = "client", featureNumber = null)
        }
        val outcome = withContext(Dispatchers.Default) { apkInstall.stageNewest() }
        outcome.featureNumber?.let { preferences.put(LongNonKey.ApsAutoIsfApkNewestNnn, it.toLong()) }
        if (notify) {
            if (outcome.ok) {
                carePortalNote("ApkSt")
                sendAutoSms("APK staged: ${outcome.detail}")
            } else {
                carePortalNote("ApkNf")
                sendAutoSms("APK stage failed: ${outcome.detail}")
            }
        }
        return outcome
    }

    // Stage first, then Shizuku pm install -r. Replacing this app kills the process after ApkGo.
    // The shell starts the app again. A client never installs.
    private suspend fun installNewestApk(reason: String, alreadyStaged: StageOutcome? = null) {
        if (config.AAPSCLIENT) {
            aapsLogger.info(LTag.APS, "Shizuku APK install skipped on a client ($reason)")
            return
        }
        val stage = alreadyStaged ?: stageNewestApk(reason, notify = true)
        if (activePlugin.activePump is VirtualPump) {
            val (started, detail) = withContext(Dispatchers.Default) {
                apkInstall.attemptAdbStart(preferences.get(IntKey.ApsAutoIsfAdbConnectPort))
            }
            aapsLogger.info(LTag.APS, "ADB wireless start before install: started=$started $detail")
        }
        var shizukuUp = apkInstall.shizukuRunning()
        if (!shizukuUp) {
            repeat(4) {
                delay(400L)
                shizukuUp = apkInstall.shizukuRunning()
                if (shizukuUp) return@repeat
            }
        }
        if (!shizukuUp) {
            carePortalNote("ApkSz")
            val newest = apkInstall.newestStaged()
            sendAutoSms(
                "Shizuku APK install: binder not connected " +
                    "(aapsStage=${stage.copiedByApp} newest=${newest?.path ?: "missing"}). " +
                    "Shizuku has to be running."
            )
            return
        }
        if (!apkInstall.shizukuGranted()) {
            carePortalNote("ApkNg")
            sendAutoSms("Shizuku APK install: grant AAPS in the Shizuku prompt, then retry")
            apkInstall.requestShizukuPermission()
            return
        }
        val apk = apkInstall.newestStaged()
        if (apk == null) {
            carePortalNote("ApkNf")
            sendAutoSms("Shizuku APK install: missing aapsNewestAPK.apk under AAPS3/newest or AAPS333/newest")
            return
        }
        preferences.put(LongNonKey.ApsAutoIsfApkAutoLastAt, dateUtil.now())
        apk.featureNumber?.let { preferences.put(LongNonKey.ApsAutoIsfApkNewestNnn, it.toLong()) }
        carePortalNote("ApkGo")
        val incomingN = apk.featureNumber ?: apkFeatureNumber(apk.versionName)
        val currentN = apkFeatureNumber(apkInstall.runningVersionName())
        val nnn = when {
            incomingN != null && currentN != null -> "aisf321UK_$incomingN (running $currentN)"
            incomingN != null -> "aisf321UK_$incomingN"
            else -> apk.path
        }
        sendAutoSms("Shizuku APK install starting: $nnn ($reason)")
        val (ok, detail) = withContext(Dispatchers.Default) { apkInstall.installStaged() }
        aapsLogger.info(LTag.APS, "Shizuku APK install ${apk.path}: $detail")
        if (ok) {
            carePortalNote("ApkOk")
            sendAutoSms("Shizuku APK install Success ($reason)")
        } else {
            carePortalNote("ApkMs")
            sendAutoSms("Shizuku APK install failed: $detail")
        }
    }

    // 2026-10-08, per explicit request: any network change (a connection coming up) also tries to start Shizuku, because it often
    // drops after one. Waits 20 s for the connection to settle, does nothing if Shizuku is already running or no wireless-debugging
    // port is configured, at most once every 5 minutes, never on a client. It may well fail (the port moves when wireless
    // debugging restarts); "ShzNet" = start.sh ran, "ShzNetNg" = the attempt failed. Never installs anything.
    private suspend fun onNetworkChangeRestartShizuku(status: ReceiverStatusStore.NetworkStatus?) {
        if (config.AAPSCLIENT || status == null || !status.isAnyConnection) return
        val now = dateUtil.now()
        if (!runMarks.ready(RunMark.NET_SHIZUKU, 5, now)) return
        runMarks.mark(RunMark.NET_SHIZUKU, now)
        delay(20_000L)
        if (apkInstall.shizukuRunning()) return
        val port = preferences.get(IntKey.ApsAutoIsfAdbConnectPort)
        if (port <= 0) return
        val (ok, detail) = withContext(Dispatchers.Default) { apkInstall.attemptAdbStart(port) }
        aapsLogger.info(LTag.APS, "Network-change Shizuku start: ok=$ok $detail")
        carePortalNote(if (ok) "ShzNet" else "ShzNetNg")
    }

    // List row 5.208. Virtual pump only. A live pump and a client do not try.
    private suspend fun attemptAdbWirelessStart(reason: String) {
        if (activePlugin.activePump !is VirtualPump || config.AAPSCLIENT) {
            aapsLogger.info(LTag.APS, "ADB wireless start skipped: virtual pump only ($reason)")
            return
        }
        val (ok, detail) = withContext(Dispatchers.Default) {
            apkInstall.attemptAdbStart(preferences.get(IntKey.ApsAutoIsfAdbConnectPort))
        }
        aapsLogger.info(LTag.APS, "ADB wireless start ($reason): ok=$ok $detail")
        carePortalNote(if (ok) "AdbStOk" else "AdbStNg")
        sendAutoSms("ADB wireless start attempt: $detail")
    }

    private fun maybeAutoInstallApk(now: Long, tempTargetSet: Boolean) {
        if (config.AAPSCLIENT) return
        // 2026-10-08, per explicit request: no automatic install on the real-pump phone, so Shizuku can run there for the AnyDesk
        // restart without installing new APKs by itself. A virtual pump still auto-installs; the List 2 manual install still
        // works everywhere. To allow it on a real pump later, replace this check with a setting.
        if (activePlugin.activePump !is VirtualPump) return
        if (!runMarks.ready(RunMark.AUTO_APK, 15, now)) return
        runMarks.mark(RunMark.AUTO_APK, now)
        val boostActive = tempTargetSet ||
            runMarks.recent(RunMark.BOLUS_GIVEN_MILD, 5, now) ||
            runMarks.recent(RunMark.BOLUS_GIVEN_BG3, 5, now) ||
            runMarks.recent(RunMark.BOLUS_GIVEN, 5, now) ||
            runMarks.recent(RunMark.UAM_BST, 5, now)
        pluginScope.launch {
            tryAutoInstallNewerApk(boostActive)
        }
    }

    private suspend fun tryAutoInstallNewerApk(boostActive: Boolean) {
        if (config.AAPSCLIENT) return
        val stage = if (boostActive) null else stageNewestApk("auto-15min", notify = false)
        val staged = if (stage?.ok == true) apkInstall.newestStaged() else null
        val incomingN = staged?.featureNumber ?: apkFeatureNumber(staged?.versionName)
        val currentN = apkFeatureNumber(apkInstall.runningVersionName())
        incomingN?.let { preferences.put(LongNonKey.ApsAutoIsfApkNewestNnn, it.toLong()) }
        val choice = autoApkChoice(
            boostActive = boostActive,
            stageOk = stage?.ok == true,
            lastInstallAt = preferences.get(LongNonKey.ApsAutoIsfApkAutoLastAt),
            now = dateUtil.now(),
            incomingN = incomingN,
            currentN = currentN,
            shizukuGranted = apkInstall.shizukuGranted(),
        )
        when (choice) {
            AutoApkChoice.INSTALL -> {
                carePortalNote("ApkAuto")
                sendAutoSms("Auto APK $currentN -> $incomingN; ${stage?.detail ?: ""}")
                installNewestApk("auto-15min", alreadyStaged = stage)
            }
            AutoApkChoice.DEFER_BOOST ->
                aapsLogger.info(LTag.APS, "Auto APK deferred: a boost is active or just fired")
            AutoApkChoice.STAGE_MISS ->
                aapsLogger.info(LTag.APS, "Auto APK stage miss: ${stage?.detail}")
            AutoApkChoice.COOLDOWN ->
                aapsLogger.debug(LTag.APS, "Auto APK cooldown")
            AutoApkChoice.NO_NNN ->
                aapsLogger.info(LTag.APS, "Auto APK skip: no NNN incoming=$incomingN current=$currentN")
            AutoApkChoice.NOT_NEWER ->
                aapsLogger.debug(LTag.APS, "Auto APK not newer $incomingN <= $currentN")
            AutoApkChoice.NO_PERMISSION ->
                aapsLogger.info(LTag.APS, "Auto APK $currentN -> $incomingN; Shizuku not granted")
        }
    }

    // Correction bolus on a virtual pump only. The wizard uses carbs in the sum and records none.
    private suspend fun applyVirtualPseudoWizard(
        now: Long,
        bg: Double,
        shortDelta: Double,
        bgAcceleration: Double,
        ukfMgdl: Double,
        hp: Double?,
        mealCob: Double,
        steps60: Int,
        factors: AutoIsfFactors,
        profile: Profile,
    ) {
        val virtualPump = activePlugin.activePump is VirtualPump && !config.AAPSCLIENT
        val noTempTarget = persistenceLayer.getTemporaryTargetActiveAt(now) == null
        val lastNormalBolusMinutes = minutesSinceLastMealEvent(now)
        val allBgHigh = allRecentBgAbove90Minutes(now, 8.0 * Constants.MMOLL_TO_MGDL)
        val duraActiveMinutes = recentAdaptationMinutes(now, factors) { it.duraIsf }
        val acceActiveMinutes = recentAdaptationMinutes(now, factors) { it.acceIsf }
        val cooldownReady = runMarks.ready(RunMark.VIRTUAL_PSEUDO, 90, now)
        val ready = pseudoWizardReady(
            virtualPump = virtualPump,
            ukfMgdl = ukfMgdl,
            bgAcceleration = bgAcceleration,
            shortAvgDelta = shortDelta,
            allBgHigh = allBgHigh,
            duraActiveMinutes = duraActiveMinutes,
            acceActiveMinutes = acceActiveMinutes,
            mealCob = mealCob,
            noTempTarget = noTempTarget,
            steps60 = steps60,
            bgMgdl = bg,
            hp = hp,
            lastNormalBolusMinutes = lastNormalBolusMinutes,
            cooldownReady = cooldownReady,
            bolusInQueue = commandQueue.bolusInQueue(),
        )
        consoleError.add(
            "VirtualPseudoWizard ${if (ready) "READY" else "blocked"}: " +
                "virtual=$virtualPump ukf=${decimals(ukfMgdl / Constants.MMOLL_TO_MGDL, 1)} " +
                "acce=${decimals(bgAcceleration, 2)} SDelta=${decimals(shortDelta / Constants.MMOLL_TO_MGDL, 2)} " +
                "allBG90>8=$allBgHigh duraMin=${decimals(duraActiveMinutes, 1)} " +
                "acceMin=${decimals(acceActiveMinutes, 1)} COB=${decimals(mealCob, 1)} " +
                "noTT=$noTempTarget steps60=$steps60 HP2=${hp?.let { decimals(it, 1) } ?: "--"} " +
                "noNormalBolus120=${lastNormalBolusMinutes >= 120} cooldown90=$cooldownReady " +
                "queueFree=${!commandQueue.bolusInQueue()}"
        )
        if (!ready) return
        val calculationCarbs = pseudoWizardCalculationCarbs(bg)
        val wizard = bolusWizard().doCalc(
            profile = profile,
            profileName = profileFunction.getProfileName(),
            tempTarget = null,
            carbs = calculationCarbs,
            cob = 0.0,
            bg = bg,
            correction = 0.0,
            useBg = true,
            useCob = false,
            includeBolusIOB = true,
            includeBasalIOB = true,
            useSuperBolus = false,
            useTT = false,
            useTrend = false,
            useAlarm = false,
            notes = "Virtual-only pseudo-wizard; calculationCarbs=${calculationCarbs}g; zero carbs recorded",
            positiveIOBOnly = false,
        )
        val insulin = wizard.insulinAfterConstraints
        if (insulin <= 0.0 || activePlugin.activePump !is VirtualPump) {
            consoleError.add("VirtualPseudoWizard no dose: constrained Wizard result=${decimals(insulin, 2)}")
            return
        }
        val bolusInfo = DetailedBolusInfo().apply {
            this.insulin = insulin
            carbs = 0.0
            eventType = TE.Type.CORRECTION_BOLUS
            mgdlGlucose = bg
            glucoseType = TE.MeterType.SENSOR
            bolusCalculatorResult = wizard.createBolusCalculatorResult()
            notes = "Virtual-only pseudo-wizard; calculationCarbs=${calculationCarbs}g; zero carbs recorded"
            bolusType = BS.Type.NORMAL
        }
        val result = commandQueue.bolus(bolusInfo)
        if (result.success) {
            runMarks.mark(RunMark.VIRTUAL_PSEUDO, now)
            aapsLogger.info(LTag.APS, "VirtualPseudoWizard SUCCESS ${decimals(insulin, 2)}U")
            carePortalNote("VirtualPseudoWizard SUCCESS ${decimals(insulin, 2)}U (calcCarbs=${calculationCarbs}g)")
        } else {
            aapsLogger.error(LTag.APS, "VirtualPseudoWizard FAILED: ${result.comment}")
            carePortalNote("VirtualPseudoWizard FAILED: ${result.comment}")
        }
    }

    private suspend fun allRecentBgAbove90Minutes(now: Long, minimumMgdl: Double): Boolean {
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - T.mins(90).msecs(), now, ascending = true)
        if (readings.size < 10) return false
        if (readings.first().timestamp > now - T.mins(85).msecs()) return false
        if (readings.last().timestamp < now - T.mins(10).msecs()) return false
        if (readings.zipWithNext().any { (older, newer) -> newer.timestamp - older.timestamp > T.mins(10).msecs() }) return false
        return readings.all { it.value > minimumMgdl }
    }

    // Minutes in the last 15 where that factor was above 1. A gap longer than 5 minutes does not count.
    private suspend fun recentAdaptationMinutes(now: Long, factors: AutoIsfFactors, selector: (AIV) -> Double): Double {
        val start = now - T.mins(15).msecs()
        val stored = persistenceLayer.getAutoIsfValuesFromTimeToTime(start, now)
            .filter { it.timestamp in start..now }
            .distinctBy { it.timestamp }
            .sortedBy { it.timestamp }
        val current = if (factors.recorded) {
            AIV(
                timestamp = now,
                acceIsf = factors.acceIsf,
                bgIsf = factors.bgIsf,
                ppIsf = factors.ppIsf,
                duraIsf = factors.duraIsf,
                finalIsf = factors.finalIsf,
                glucose = 0.0,
                delta = 0.0,
                shortAvgDelta = 0.0,
                longAvgDelta = 0.0,
                bgAcceleration = 0.0,
                iob = 0.0,
                smbDelivered = 0.0,
            )
        } else {
            null
        }
        val records = (stored + listOfNotNull(current)).distinctBy { it.timestamp }.sortedBy { it.timestamp }
        if (records.size < 2 || records.first().timestamp > start + T.mins(5).msecs()) return 0.0
        var activeMinutes = 0.0
        records.zipWithNext().forEach { (previous, currentRow) ->
            if (selector(currentRow) > 1.0) {
                activeMinutes += ((currentRow.timestamp - previous.timestamp) / 60_000.0).coerceIn(0.0, 5.0)
            }
        }
        return activeMinutes
    }

    // A virtual pump does not open AnyDesk. A client records the request and leaves the launch to the real pump phone.
    private suspend fun restartAnyDesk() {
        val virtualFull = activePlugin.activePump is VirtualPump && !config.AAPSCLIENT
        if (virtualFull) return
        val role = if (config.AAPSCLIENT) "C" else "R"
        val receipt = "AcTT$role relay-TT receipt"
        carePortalNote(receipt)
        val realLoopPhone = !config.AAPSCLIENT && activePlugin.activePump !is VirtualPump
        if (!realLoopPhone) {
            aapsLogger.info(LTag.APS, "$receipt; not the AnyDesk host, launch skipped")
            return
        }
        // AdOn only means startActivity did not throw. Without "Display over other apps" Android 12+ can ignore a background launch.
        val overlayGranted = anyDeskFront.overlayGranted()
        aapsLogger.info(LTag.APS, "AnyDesk launch: Display over other apps granted=$overlayGranted")
        if (!overlayGranted) carePortalNote("AdNoOv")
        anyDeskFront.bringToFront { shown ->
            pluginScope.launch {
                carePortalNote(if (shown) "AdOn" else "AdMs")
                val detail = if (shown) "AnyDesk brought to front" else "AnyDesk was not opened"
                aapsLogger.info(LTag.APS, "$receipt; $detail")
            }
        }
        // Second try from the Shizuku shell, after the HOME-exit and direct launch above have run. "AdSz" = it ran, "AdSzNo" = it
        // was tried and failed, no note when Shizuku is not available (often down after a reboot or network change).
        pluginScope.launch {
            delay(1_500L)
            val viaShell = withContext(Dispatchers.Default) { anyDeskFront.launchViaShell() }
            if (viaShell != null) carePortalNote(if (viaShell) "AdSz" else "AdSzNo")
        }
    }

    // 2026-11-16, per explicit request: List 2 "Send AnyDesk restart (local test)", as 3426's 5.180. Opens AnyDesk on the phone that was
    // tapped (Client, Virtual or loop phone); nothing is relayed. "AdLT" first, then AdOn/AdMs and AdSz/AdSzNo as in restartAnyDesk().
    // Not "ADesk": that note goes to the loop phone over the secondary channel.
    private suspend fun restartAnyDeskHere() {
        carePortalNote("AdLT")
        anyDeskFront.bringToFront { shown ->
            pluginScope.launch {
                carePortalNote(if (shown) "AdOn" else "AdMs")
                aapsLogger.info(LTag.APS, "AnyDesk local test: ${if (shown) "AnyDesk brought to front" else "AnyDesk was not opened"}")
            }
        }
        pluginScope.launch {
            delay(1_500L)
            val viaShell = withContext(Dispatchers.Default) { anyDeskFront.launchViaShell() }
            if (viaShell != null) carePortalNote(if (viaShell) "AdSz" else "AdSzNo")
        }
    }

    // A mark on the graphs at the current time (an Announcement therapy event). Each gets its own millisecond, because two marks in the
    // same millisecond would count as one.
    private var lastAnnouncementAt = 0L

    private suspend fun addGraphAnnouncement(note: String) {
        var ts = dateUtil.now()
        if (ts <= lastAnnouncementAt) ts = lastAnnouncementAt + 1
        lastAnnouncementAt = ts
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE.asAnnouncement(note).copy(timestamp = ts),
            timestamp = ts,
            action = Action.TREATMENT,
            source = Sources.Automation,
            note = note,
            listValues = listOf(),
        )
    }

    // The step lines in the loop result. Clients read them for their Steps graph, and a client saves no step records.
    // 2026-10-18: also with Live steps (they were left out, so the clients of a virtual master had no steps), but only
    // from a fresh Live sample, so a missing sample is never written as 0 steps. Out of invoke() for the method size.
    private suspend fun appendStepLines(reason: StringBuilder, now: Long) {
        if (usesLiveSteps() && freshLiveSteps(now) == null) return
        // 2026-10-30, per explicit request: this phone's own steps missing (the phone and the watch write a row each loop or
        // every 40 s, still or not, so none in 20 minutes means the sensor, its permission or the watch is gone). No step lines then, so a virtual master and the clients see the steps as
        // missing rather than as 0 steps. The dosing on this phone is not changed.
        if (!usesLiveSteps() && ownStepsMissing(now)) {
            reason.append("Steps missing ;")
            return
        }
        reason.append(LiveSteps.reasonText(steps5(now), steps10(now), steps15(now), steps30(now), steps60(now), steps180(now)))
    }

    // Kept out of invoke(): its coroutine body is close to the JVM's 64 KB method limit (2026-10-18 build failure).
    /**
     * Works out DuraCap for this loop run (see [duraFlatCapRule]) and hands it, and the Rule A limit (2026-10-26, see
     * `hp2BlocksSmb`), to determine_basal. A function of its own (2026-10-24) because `invoke` is at the JVM size limit for
     * one method: the three step reads for the walking test pushed it over ("Method too large").
     */
    private suspend fun updateSmbGuards(
        autoIsfMode: Boolean, factors: AutoIsfFactors, bgMgdl: Double, delta: Double, shortDelta: Double, iob: Double, cob: Double, now: Long
    ) {
        val flatNow = autoIsfMode && delta <= 1.8 && shortDelta <= 1.8
        duraFlatSince = if (!flatNow) 0L else if (duraFlatSince == 0L) now else duraFlatSince
        val walking = !stepBrakesOffNow && isWalking(steps5(now), steps30(now), steps60(now))
        val duraCapActive = autoIsfMode && duraFlatCapRule(factors, bgMgdl, iob, cob, duraFlatSince, now, walking)
        determineBasalAutoISF.duraFlatCapActive = duraCapActive
        // Steps arrow: only a cut counts, so an inactivity ratio above 1 (more insulin) gives 1
        determineBasalAutoISF.stepInsulinMultiplier = if (autoIsfMode) stepInsulinMultiplier.coerceAtLeast(1.0) else 1.0
        if (duraCapActive && !duraCapWasActive) carePortalNote("DuraCap")
        duraCapWasActive = duraCapActive
        determineBasalAutoISF.hp2NoSmbBelowMmol = preferences.get(DoubleKey.ApsAutoIsfHp2NoSmbBelow)
        val mcapOn = preferences.get(BooleanKey.ApsAutoIsfMealBolusInSmbCap)
        determineBasalAutoISF.bolusSum30ForCap = if (mcapOn) normalBolusSum(now, 30 * 60 * 1000L) else 0.0
        determineBasalAutoISF.showerMinutesAgo = runMarks.minutesAgo(RunMark.SHOWER12, now)
        // Morning UAM boost cap (2026-12-15, per explicit request): only read from 03:00 to 11:00, see morningBoostCapU
        determineBasalAutoISF.noStepsSince3Am = noStepsSinceThreeAm(now)
        if (mcapOn) {
            // 2026-11-19, per explicit request: while the stuck-high Tier C rescue runs, its stronger profile is the rescue
            // itself, so it does not shrink the cap (Live 19 Nov 10:02-10:08: 186% gave a 1.13 U cap and every SMB was cut to 0).
            val tierCRescue = preferences.get(BooleanNonKey.ApsAutoIsfStuckHighTierCActive)
            val strength = profileStrengthNow()
            // 2026-11-24: on a confirmed rise walking cuts the cap less (x0.75) or not at all, see walkingRiseScale()
            // PoorAbs (2026-11-24): while it is on, the cap is neither shrunk for profile strength nor cut for walking
            val walkScale = if (poorAbsActive) 1.0 else if (autoIsfMode) walkingRiseScaleNow else 0.5
            val stepsWalking = mcapWalking(steps5(now), steps30(now))
            val walkingForCap = stepsWalking && walkScale < 1.0
            determineBasalAutoISF.smbCap30ForCap = mcapSmbCap30Min(if (tierCRescue || poorAbsActive) 100.0 else strength, walkingForCap, walkScale)
            determineBasalAutoISF.smbCap30Note = ", profile ${strength.roundToInt()}%" + (if (tierCRescue) " Tier C, not cut" else "") +
                (if (walkingForCap) ", walking" + (if (walkScale > 0.5) " x$walkScale rise" else "") else "") +
                (if (stepsWalking && !walkingForCap) ", walking not cut (rise)" else "")
            determineBasalAutoISF.smbCap30Walking = walkingForCap
            determineBasalAutoISF.smbCap30WalkingScale = walkScale
        } else {
            determineBasalAutoISF.smbCap30ForCap = 2.1
            determineBasalAutoISF.smbCap30Note = ""
            determineBasalAutoISF.smbCap30Walking = false
        }
    }

    /**
     * See [profileStrengthPercent]: from the Standard Tier A profile's ISF (Standard 100, else the Standard role) and the
     * current ISF now, the name only when one is missing.
     */
    private suspend fun profileStrengthNow(): Double {
        val current = profileFunction.getProfile()
        val tierA = preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim()
            .ifEmpty { preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim() }
        val reference = tierA.takeIf { it.isNotEmpty() }?.let { profileRepository.profile.value?.getSpecificProfile(it) }
            ?.let { ProfileSealed.Pure(value = it, activePlugin = null) }
        return profileStrengthPercent(
            reference?.getProfileIsfMgdl(), current?.getProfileIsfMgdl(), profileFunction.getOriginalProfileName(), current?.percentage ?: 100
        )
    }

    private suspend fun tier3ActivityFactor(now: Long, iob: Double, maxIob: Double): Double {
        val factor = activityFactor(iob, maxIob, steps5(now), steps30(now), steps60(now), walkingRiseScaleNow)
        // Steps arrow: 0.5 comes only from walking (0 is high IOB, not steps)
        determineBasalAutoISF.tier3WalkingFactor = if (factor > 0.0 && factor < 1.0) factor else 1.0
        // 2026-11-20, per explicit request: a Tier 3 dose over 1 U is cut by the delayed-dose walking levels, from the loop's own
        // steps (S10 and S15 as 5-minute bins, as delayedDoseWalkingFactor wants)
        determineBasalAutoISF.tier3StepDoseFactor = if (stepBrakesOffNow) 1.0
        else delayedDoseWalkingFactor(steps5(now), steps10(now), steps15(now), steps30(now), steps60(now))
        if (preferences.get(BooleanKey.ApsAutoIsfUamBoostEnabled) && runMarks.ready(RunMark.ACTIVITY_FACTOR_TIER3_NOTE, 15, now)) {
            activityFactorNote(factor)?.let {
                carePortalNote(it)
                runMarks.mark(RunMark.ACTIVITY_FACTOR_TIER3_NOTE, now)
            }
        }
        return factor
    }

    // The Tier 3 pseudo-wizard FPU, scaled by the activity factor. Out of invoke() for the same size reason.
    private suspend fun scheduleTier3Fpu(plan: WarsawFpuPlan?, iob: Double) {
        plan?.let {
            bolusWizard().scheduleWarsawDoses(
                it, iobBaseline = iob, source = Sources.Automation, firstDelayMinutes = UAM_BOOST_FPU_FIRST_DELAY_MIN
            )
        }
    }

    /** The last SMS text and its time. A note call written just after its SMS passes it on with `smsText = lastSmsText`. */
    private var lastSmsText: String? = null
    private var lastSmsAt = 0L
    /** The note time already sent in the last SMS's tag, 0 when none is waiting. The next note with [lastSmsText] uses it. */
    private var lastSmsNoteTimestamp = 0L

    /**
     * [smsText]: the full text saved for display under the short code in Treatments > CarePortal ([NoteSmsTexts]).
     * The note stays the short code. A text more than
     * [NOTE_SMS_PAIR_MS] old is not used, so an SMS from an earlier run can never be shown with this note.
     */
    /**
     * True in the 15 minutes after Shower12 (2026-12-17, per explicit request, same as 3426), the same window the SMB cap in
     * DetermineBasalAutoISF uses. That cap only limits the SMB size; it does not stop a target or a temp basal.
     */
    /**
     * 2026-12-17, per explicit request: very fast carbs were confirmed in the calculator inside the last
     * [FAST_CARBS_BLOCK_MINUTES]. The calculator writes the time; see MasterActionExecutorImpl.confirm.
     */
    private fun fastCarbsRecent(now: Long): Boolean {
        val at = preferences.get(LongNonKey.ApsAutoIsfFastCarbsAt)
        return at > 0L && now - at < T.mins(FAST_CARBS_BLOCK_MINUTES.toLong()).msecs()
    }

    private fun afterShower(now: Long): Boolean =
        (runMarks.minutesAgo(RunMark.SHOWER12, now) ?: Int.MAX_VALUE) <= SHOWER_BLOCK_MINUTES

    /**
     * The home UTC offset in milliseconds, the one most of the last [HOME_ZONE_WINDOW_DAYS] days of readings carry, or null when
     * there are none yet. Worked out again every [HOME_ZONE_REFRESH_HOURS] hours and kept in a preference, because reading 6
     * months of readings every loop would be wasteful and the answer moves slowly.
     */
    private suspend fun homeUtcOffsetMs(now: Long): Long? {
        val lastAt = preferences.get(LongNonKey.ApsAutoIsfHomeUtcOffsetAt)
        if (lastAt != 0L && now - lastAt < T.hours(HOME_ZONE_REFRESH_HOURS).msecs()) {
            return preferences.get(LongNonKey.ApsAutoIsfHomeUtcOffset)
        }
        val from = now - T.days(HOME_ZONE_WINDOW_DAYS).msecs()
        val offsets = persistenceLayer.getBgReadingsDataFromTimeToTime(from, now, ascending = false).map { it.utcOffset }
        val home = mostCommonUtcOffset(offsets) ?: return null
        preferences.put(LongNonKey.ApsAutoIsfHomeUtcOffset, home)
        preferences.put(LongNonKey.ApsAutoIsfHomeUtcOffsetAt, now)
        aapsLogger.debug(LTag.APS, "home UTC offset: ${home / 3_600_000.0} h, from ${offsets.size} readings")
        return home
    }

    /** True in the home time zone now (see [homeUtcOffsetMs]). An unknown home offset counts as home. */
    private suspend fun inHomeZoneNow(now: Long): Boolean =
        inHomeZone(
            listOf(now, now + HOME_ZONE_SAMPLE_AHEAD_DAYS * 24 * 3_600_000L).map { utcOffsetMsAt(it) },
            homeUtcOffsetMs(now)
        )

    /**
     * The time zone's UTC offset in milliseconds at [now], the same number a glucose reading stores. Read as the gap between
     * the local wall time and the same wall time read as UTC, which needs no offset API.
     */
    private fun utcOffsetMsAt(now: Long): Long {
        val local = Instant.fromEpochMilliseconds(now).toLocalDateTime(AppTimeZone.current())
        return local.toInstant(TimeZone.UTC).toEpochMilliseconds() - now
    }

    /**
     * StuckHighRescue's timed percent (2026-12-17, per explicit request, same as 3426): the running profile at
     * [STUCK_HIGH_PERCENT]% for [STUCK_HIGH_PERCENT_MINUTES] minutes, on top of whatever the branch itself did. The profile
     * does not change, only the percent, and it ends by itself. This is not the Tier C role ladder, which switches to another
     * profile at 100% and lasts until a revert rule steps it back.
     */
    private suspend fun startStuckHighPercent() {
        if (writeProfilePercent(STUCK_HIGH_PERCENT, STUCK_HIGH_PERCENT_MINUTES, "StuckHighRescue")) {
            carePortalNote("SH130")
        }
    }

    private suspend fun carePortalNote(text: String, smsText: String? = null, detail: String? = null) {
        if (cycleNotes.isNotEmpty()) cycleNotes.append(' ')
        cycleNotes.append(text)
        val now = dateUtil.now()
        val paired = smsText != null && now - lastSmsAt <= NOTE_SMS_PAIR_MS
        // A tagged SMS already told other phones this note's time: use that time, once
        val ts = if (paired && lastSmsNoteTimestamp > 0L) lastSmsNoteTimestamp else nextCareNoteTimestamp(now)
        if (paired) lastSmsNoteTimestamp = 0L
        NoteSmsTexts.save(preferences, ts, text, detail ?: smsText.takeIf { paired }, now)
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
            source = Sources.Automation,
            note = text,
            listValues = listOf(ValueWithUnit.SimpleString(text)),
        )
    }

    private fun phoneAlert(text: String) {
        // While AlarmsOff is on (2026-12-10, per explicit request) the alert comes as a note: it is still shown, nothing rings
        if (states().getState(ALARMS_STATE_NAME) == ALARMS_STATE_OFF) {
            phoneNote(text)
            return
        }
        notificationManager.post(id = NotificationId.AUTOISF_ALERT, text = text)
        aapsLogger.debug(LTag.APS, text)
    }

    private fun phoneNote(text: String) {
        notificationManager.post(id = NotificationId.AUTOISF_NOTE, text = text)
        aapsLogger.debug(LTag.APS, text)
    }

    private fun decimals(value: Double, places: Int): String {
        var scale = 1.0
        repeat(places) { scale *= 10.0 }
        val scaled = round(value * scale).toLong()
        val sign = if (scaled < 0) "-" else ""
        val absScaled = abs(scaled)
        val factor = scale.toLong()
        val whole = absScaled / factor
        val frac = (absScaled % factor).toString().padStart(places, '0')
        return "$sign$whole.$frac"
    }

    // Before the bolus boosts, so a temp target set later in this loop keeps its own ratio.
    private suspend fun applyOldPodBoost(now: Long, bg: Double, delta: Double, maxIob: Double, tempTargetSet: Boolean) {
        val ukfGlucose = ukfRawNow(now).glucose
        val highNow = (ukfGlucose != null && ukfGlucose > 198.2) || bg > 180.2
        val since = oldPodHighSince(now, highNow, preferences.get(LongNonKey.ApsAutoIsfOldPodHighSinceTs))
        preferences.put(LongNonKey.ApsAutoIsfOldPodHighSinceTs, since)
        val podHours = hoursSincePod(now)
        val active = preferences.get(BooleanNonKey.ApsAutoIsfOldPodInsReqBoostActive)
        if (oldPodBoostShouldStart(active, podHours, since, now, lastCycleInsulinReq, maxIob)) {
            preferences.put(BooleanNonKey.ApsAutoIsfOldPodInsReqBoostActive, true)
            sendAutoSms(
                "OldPodInsReqBoost: cannula ${decimals(podHours ?: 0.0, 1)}h " +
                    "insulinReq ${decimals(lastCycleInsulinReq ?: 0.0, 2)} -> SMB x1.3, TierC"
            )
            carePortalNote("OldPodBst")
        } else if (oldPodBoostShouldStop(active, bg, delta, podHours)) {
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline))
            preferences.put(BooleanNonKey.ApsAutoIsfOldPodInsReqBoostActive, false)
            sendAutoSms("OldPodInsReqBoost off: BGL ${decimals(bg / 18.016, 1)}", noteTag = true)
            carePortalNote("OldPodBstOff", smsText = lastSmsText)
        }
        if (preferences.get(BooleanNonKey.ApsAutoIsfOldPodInsReqBoostActive) && !tempTargetSet) {
            val baseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
            putBoostSmbRatio(baseline * 1.3)
            val standard110 = preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName).trim()
            // 2026-11-14, per explicit request (v3 Live 12 Nov: ~170 per-minute switches): switch only when Standard110 is not
            // already running, and not within 35 min of LowBgTierAReset acting (recent-low caution wins over this rescue).
            // 2026-11-28, per explicit request (same as 3426): no switch to Standard110 while a Steroid profile runs (SMB x1.3 still applies)
            if (standard110.isNotBlank() && profileFunction.getOriginalProfileName() != standard110 &&
                !runMarks.recent(RunMark.LOW_BG_TIER_A, 35, now) && !steroidManaged()
            ) switchToStandardFor(standard110, 0, now, "AutoISF: old pod boost")
        }
    }

    /**
     * PoorAbs (2026-11-24, per explicit request): a dead pod / poor absorption check at any pod age over 6 h (the old-pod
     * boost needs over 60 h). 24 Nov Live, cannula 43 h: BG 10.7 -> 13.1 in 40 min with IOB 3.5 -> 6.1 and no carbs, after BG
     * had sat at 10-12 most of the day; nothing stronger fired (StuckHighRescue blocked by its 3.0 U IOB cap).
     *
     * Detection, every cycle: cannula over 6 h; BG >= 10.0 mmol for 60 min (own timer); not falling (BG now >= BG 30 min ago
     * - 0.3 mmol); no rapid post-meal rise (Delta < 0.5 mmol); IOB >= 80% of (BG - target) / profile ISF, i.e. enough insulin on
     * board to reach target already; and HP2 > 6.0 mmol.
     * While detected: SMB delivery ratio mild-boost base + 0.15 (no activity factor; after the delivery restore, so it holds),
     * the Mcap 30 min cap neither shrunk nor walking-cut (next cycle, see updateSmbGuards), and a "PoorAbs" note + SMS every
     * 20 min. Off as soon as any condition fails: ratio back to baseline once.
     * Stacking guard: within 3 h of PoorAbs having been on, HP2 < 4.5 mmol stops the boost at once and sends a "PoorAbsStack"
     * note + SMS every 20 min while it lasts. Same rule as v3's PoorAbs block.
     */
    private suspend fun applyPoorAbs(
        now: Long,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        iob: Double,
        cob: Double,
        targetBg: Double,
        profileIsfMgdl: Double,
    ) {
        val hp = ukfRawNow(now).delta5?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) }
        // 2026-11-26, per explicit request (same as 3426): the 60 min comes from the stored BG readings (every reading in the
        // last 60 min at 10.0 or more, the oldest at least 55 min back), not an in-memory timer a restart or loop gap started again
        val last60 = if (bg >= 180.2 /* 10.0 mmol */)
            persistenceLayer.getBgReadingsDataFromTimeToTime(now - T.mins(60).msecs(), now, ascending = true) else emptyList()
        val highFor60 = last60.isNotEmpty() && last60.first().timestamp <= now - T.mins(55).msecs() &&
            last60.all { it.value >= 180.2 /* 10.0 mmol */ }
        val podH = hoursSincePod(now)
        val bg30Ago = persistenceLayer.getBgReadingsDataFromTimeToTime(now - T.mins(35).msecs(), now - T.mins(25).msecs(), ascending = false)
            .minByOrNull { kotlin.math.abs(it.timestamp - (now - T.mins(30).msecs())) }?.value
        // 2026-11-26, per explicit request: a fall of up to 0.6 mmol in 30 min still counts as not falling (was 0.3)
        val notFalling = bg30Ago != null && bg >= bg30Ago - 10.8 /* 0.6 mmol */
        val noRapidRise = delta < 9.0 /* 0.5 mmol */
        val iobNeeded = if (profileIsfMgdl > 0.0) (bg - targetBg).coerceAtLeast(0.0) / profileIsfMgdl else Double.MAX_VALUE
        val iobEnough = iob >= 0.8 * iobNeeded
        val detected = podH != null && podH > 6.0 && highFor60 && notFalling && noRapidRise && iobEnough && hp != null && hp > 6.0
        val baseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
        if (detected) {
            val ratio = (preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio) + 0.15).coerceAtMost(smb_delivery_ratio_max)
            putBoostSmbRatio(ratio)
            poorAbsActive = true
            poorAbsLastActiveTs = now
            if (runMarks.ready(RunMark.POOR_ABS, 20, now)) {
                sendAutoSms(
                    "Possible dead pod / poor absorption - check site: BG ${decimals(bg / 18.0182, 1)} IOB ${decimals(iob, 2)} " +
                        "(needs ${decimals(iobNeeded, 2)}) HP2 ${decimals(hp ?: 0.0, 1)} cannula ${(podH ?: 0.0).toInt()}h, SMBdel -> ${decimals(ratio, 2)}",
                    noteTag = true
                )
                carePortalNote("PoorAbs", smsText = lastSmsText)
                runMarks.mark(RunMark.POOR_ABS, now)
            }
        } else if (poorAbsActive) {
            poorAbsActive = false
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, baseline)
            sendAutoSms("PoorAbs off: BG ${decimals(bg / 18.0182, 1)} IOB ${decimals(iob, 2)} HP2 ${if (hp == null) "-" else decimals(hp, 1)}", noteTag = true)
            carePortalNote("PoorAbsOff", smsText = lastSmsText)
        }
        val recentPoorAbs = poorAbsLastActiveTs != 0L && now - poorAbsLastActiveTs <= T.hours(3).msecs()
        if (recentPoorAbs && hp != null && hp < 4.5) {
            if (poorAbsActive) {
                poorAbsActive = false
                preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, baseline)
            }
            if (runMarks.ready(RunMark.POOR_ABS_STACK, 20, now)) {
                sendAutoSms(
                    "Possible insulin stacking after poor absorption: HP2 ${decimals(hp, 1)} BG ${decimals(bg / 18.0182, 1)} IOB ${decimals(iob, 2)} - boost stopped",
                    noteTag = true
                )
                carePortalNote("PoorAbsStack", smsText = lastSmsText)
                runMarks.mark(RunMark.POOR_ABS_STACK, now)
            }
        }
    }

    // After the evening rules, so this IOB and profile write is the last one in the loop.
    private suspend fun applyStepsSteroidsOff(
        now: Long,
        bg: Double,
        delta: Double,
        cob: Double,
        iob: Double,
        steps60: Int,
        statesOn: Boolean,
    ) {
        if (!stepsSteroidsOffShouldFire(
                ready = runMarks.ready(RunMark.STEPS_STEROIDS_OFF, 5, now),
                steps60 = steps60,
                iob = iob,
                bg = bg,
                delta = delta,
                cob = cob,
            )
        ) return
        val store = states()
        if (statesOn && store.hasStateValues("Steroids")) store.setState("Steroids", "Steroids Off")
        switchToLowAtSharedTier(now, "AutoISF: steps steroids off", evenOnSteroid = true)
        preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))
        raiseIobTh(50)
        runMarks.mark(RunMark.STEPS_STEROIDS_OFF, now)
        sendAutoSms("Steps Steroids OFF")
        aapsLogger.debug(LTag.APS, "Steps steroids off")
    }

    private suspend fun hoursSinceSensor(now: Long): Double? {
        val last = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE) ?: return null
        return (now - last.timestamp) / 3_600_000.0
    }

    private suspend fun hoursSincePod(now: Long): Double? {
        val last = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE) ?: return null
        return (now - last.timestamp) / 3_600_000.0
    }

    // Clear a time-of-day offset only after its sign has been wrong for 10 minutes, then wait 30 minutes.
    private suspend fun applyTodOffsetsZero(
        now: Long,
        bg: Double,
        shortDelta: Double,
        rawDelta5: Double?,
        cob: Double,
        iob: Double,
        statesOn: Boolean,
        steps60: Int,
    ) {
        val nomj = statesOn && states().inState("MJ", "NOMJremains")
        val hp = rawDelta5?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) }
        val steps180 = steps180(now)
        val want = todOffsetClearSignals(nomj, hp, shortDelta, steps60, steps180)
        if (want.clearNegative) {
            if (todOffsetNegClearSince == 0L) todOffsetNegClearSince = now
        } else {
            todOffsetNegClearSince = 0L
        }
        if (want.clearPositive) {
            if (todOffsetPosClearSince == 0L) todOffsetPosClearSince = now
        } else {
            todOffsetPosClearSince = 0L
        }
        val held = 10 * 60_000L
        val clearNegative = todOffsetNegClearSince != 0L && now - todOffsetNegClearSince >= held
        val clearPositive = todOffsetPosClearSince != 0L && now - todOffsetPosClearSince >= held
        val allKeys = listOf(
            DoubleKey.ApsAutoIsfTodOffset0002,
            DoubleKey.ApsAutoIsfTodOffset0204,
            DoubleKey.ApsAutoIsfTodOffset0406,
            DoubleKey.ApsAutoIsfTodOffset0609,
            DoubleKey.ApsAutoIsfTodOffset0912,
            DoubleKey.ApsAutoIsfTodOffset1218,
            DoubleKey.ApsAutoIsfTodOffset1822,
            DoubleKey.ApsAutoIsfTodOffset2200,
        )
        // The offsets are HELD at 0, not erased (2027-01-02, per explicit request). Writing 0.0 into the settings meant one hypo
        // prediction in the afternoon destroyed the night numbers - and every window at once, not only the one in force - so they
        // had to be typed in again. The user's own numbers now stay where they are, todOffsetMgdl reads a held sign as 0, and they
        // come back by themselves when the rule lets go. The flags are written on every loop, so a release needs no trigger of its
        // own, and both checks below read the settings as well as the flags: a sign with no offset set needs no message either way.
        val negHeldBefore = preferences.get(BooleanNonKey.ApsAutoIsfTodOffsetNegHeld)
        val posHeldBefore = preferences.get(BooleanNonKey.ApsAutoIsfTodOffsetPosHeld)
        preferences.put(BooleanNonKey.ApsAutoIsfTodOffsetNegHeld, clearNegative)
        preferences.put(BooleanNonKey.ApsAutoIsfTodOffsetPosHeld, clearPositive)
        val hasNegative = allKeys.any { preferences.get(it) < 0.0 }
        val hasPositive = allKeys.any { preferences.get(it) > 0.0 }
        val holdStarted = (clearNegative && !negHeldBefore && hasNegative) || (clearPositive && !posHeldBefore && hasPositive)
        val holdReleased = (!clearNegative && negHeldBefore && hasNegative) || (!clearPositive && posHeldBefore && hasPositive)
        if (holdReleased) {
            // Not behind the 30 minute mark: the user has to know their numbers count again, and a release happens once per hold.
            sendAutoSms("TodOffsetsBack: the time of day offsets are in force again", noteTag = true)
            carePortalNote("TODon", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Tod offsets in force again")
        }
        val keys = allKeys.filter { key ->
            val value = preferences.get(key)
            (value < 0.0 && clearNegative) || (value > 0.0 && clearPositive)
        }
        if (keys.isEmpty() || !holdStarted || !runMarks.ready(RunMark.TOD_OFFSETS_ZERO, 30, now)) return
        val holdingPositive = keys.any { preferences.get(it) > 0.0 }
        val holdingNegative = keys.any { preferences.get(it) < 0.0 }
        val heldValues = keys.joinToString(",") { key -> "${key.name}=${decimals(preferences.get(key), 2)}" }
        val shortMmol = decimals(shortDelta / 18.0182, 2)
        val hpText = decimals(hp ?: 0.0, 2)
        val reason = when {
            clearPositive && holdingPositive -> "NOMJremains+StepsLow+HP2=$hpText>6.0+SD=$shortMmol<0.1"
            (steps60 >= 1000 || steps180 >= 1000) && holdingNegative -> "StepsHigh"
            !nomj -> "NOT_NOMJremains"
            else -> "HP2=$hpText<4.0+SD=$shortMmol<0.1"
        }
        sendAutoSms("TodOffsetsHeld: $reason; held, not cleared: $heldValues", noteTag = true)
        carePortalNote("TOD0", smsText = lastSmsText)
        runMarks.mark(RunMark.TOD_OFFSETS_ZERO, now)
        aapsLogger.debug(LTag.APS, "Tod offsets held at 0: $reason")
    }

    /**
     * A time-of-day offset reads as 0 while [applyTodOffsetsZero] holds its sign. The user's own setting is left alone.
     *
     * Only called where the coded automations run, which is also the only place the flags are written, so a hold can never
     * outlive them: with the automations off the offset is 0 anyway.
     */
    private fun todOffsetHeldAt0(offsetMmol: Double): Double = when {
        offsetMmol < 0.0 && preferences.get(BooleanNonKey.ApsAutoIsfTodOffsetNegHeld) -> 0.0
        offsetMmol > 0.0 && preferences.get(BooleanNonKey.ApsAutoIsfTodOffsetPosHeld) -> 0.0
        else                                                                          -> offsetMmol
    }

    // AcceUp and the exercise alert run first. The night ceiling runs before NightAcce, so a 22% write
    // keeps NightAcce closed in the same loop. Twilight runs before NightAcce. SemiTwilight is last.
    private suspend fun applyEvening(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        profilePercent: Int,
        cob: Double,
        iob: Double,
        maxIob: Double,
        iobReduction: Double,
        statesOn: Boolean,
        steps60: Int,
        steps180: Int,
    ) {
        val store = states()
        if (acceUpShouldFire(
                ready = runMarks.ready(RunMark.ACCE_UP, 5, now),
                minuteOfDay = minuteOfDay,
                acce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight),
                bg = bg,
                profilePercent = profilePercent,
                ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
                noMjRemains = statesOn && store.inState("MJ", "NOMJremains"),
                steroidsOn = statesOn && store.inState("Steroids", "SteroidsON"),
            )
        ) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh))
            runMarks.mark(RunMark.ACCE_UP, now)
            sendAutoSms("AcceUp", noteTag = true)
            carePortalNote("Acce", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "AcceUp to high weight")
        }
        // Read before the call, not inside its arguments (2026-11-22): a suspend call there made ART reject this class (VerifyError).
        val steps180Now = steps180(now)
        if (exerciseLimitShouldFire(
                ready = runMarks.ready(RunMark.EXERCISE_LIMIT, 30, now),
                bg = bg,
                delta = delta,
                steps60 = steps60,
                steps180 = steps180Now,
            )
        ) {
            runMarks.mark(RunMark.EXERCISE_LIMIT, now)
            sendAutoSms("Exercise limit Acce")
            phoneAlert("_____ST601k")
        }
        val carbsHeld = cobHasStayedUp(now, cob)
        val cap = eveningIobCap(
            ready = runMarks.ready(RunMark.EVENING_IOB_CEILING, 5, now),
            minuteOfDay = minuteOfDay,
            noMjRemains = statesOn && store.inState("MJ", "NOMJremains"),
            iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
            cobSustained = carbsHeld,
        )
        if (cap != null) {
            val prevEve = preferences.get(IntKey.ApsAutoIsfIobThPercent)
            preferences.put(IntKey.ApsAutoIsfIobThPercent, cap)
            runMarks.mark(RunMark.EVENING_IOB_CEILING, now)
            sendAutoSms("EveningIobCeiling: iobTH $prevEve -> $cap${if (carbsHeld) " (COB-relaxed)" else ""}", noteTag = true)
            carePortalNote(if (carbsHeld) "EvCapR" else "EvCap", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Evening IOB ceiling -> $cap")
        }
        // 2026-12-31, per explicit request: a sustained rise that is already over the SMB offset target also holds the
        // ceiling up, see nightRiseAboveOffsetTarget. Only this ceiling reads it. The other users of
        // nightRiseHoldsIobLimit are left as they were.
        val holdAboveIob = nightRiseHoldsIobLimit(
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
            bg = bg,
            bolusAgeMinutes = minutesSinceLastMealEvent(now),
            carbAgeMinutes = minutesSinceLastMealEvent(now),   // same single meal-event age (2026-10-04)
        ) || nightRiseAboveOffsetTarget(
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
            bg = bg,
            targetBgOffsetMgdl = determineBasalAutoISF.lastTargetBgOffsetMgdl,
        )
        // While the rise holds the limit up, check every loop. Insulin on board moves, and a
        // five minute wait would let it pass the percent again. The ordinary drop to 22% stays
        // on the five minute mark.
        val nightCap = nightIobCeiling(
            ready = holdAboveIob || runMarks.ready(RunMark.NIGHT_IOB_CEILING, 5, now),
            minuteOfDay = minuteOfDay,
            steps60 = steps60,
            iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
            acce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight),
            cobSustained = carbsHeld,
            holdAboveIob = holdAboveIob,
            iob = iob,
            maxIob = maxIob,
            reduction = iobReduction,
            stuckHighOverBar = preferences.get(BooleanNonKey.ApsAutoIsfStuckHighTierCActive) && bg > SUSTAINED_HIGH_MGDL,
        )
        if (nightCap != null) {
            if (nightCap.iob != null) preferences.put(IntKey.ApsAutoIsfIobThPercent, nightCap.iob)
            if (nightCap.acce != null) preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, nightCap.acce)
            runMarks.mark(RunMark.NIGHT_IOB_CEILING, now)
            val stuckHighRelax = preferences.get(BooleanNonKey.ApsAutoIsfStuckHighTierCActive) && bg > SUSTAINED_HIGH_MGDL
            val relaxText = when {
                carbsHeld      -> " (COB-relaxed)"
                stuckHighRelax -> " (stuck-high-relaxed)"
                else           -> ""
            }
            sendAutoSms("NightIobCeiling: iobTH -> ${nightCap.iob ?: "unchanged"} acce -> ${nightCap.acce ?: "unchanged"}$relaxText", noteTag = true)
            carePortalNote(
                when {
                    carbsHeld      -> "NtCapR"
                    stuckHighRelax -> "NtCapH" // 6 chars -- no Graph4NoteLabel truncation collision, see that file
                    else           -> "NtCap"
                },
                smsText = lastSmsText
            )
            aapsLogger.debug(LTag.APS, "Night IOB ceiling iob=${nightCap.iob} acce=${nightCap.acce}")
        }
        // Keep the suspend rules in separate methods to limit register pressure in the Android bytecode.
        applyEveningTargets(now, minuteOfDay, bg, delta, shortDelta, longDelta, cob, iob, statesOn, steps60, steps180, store)
        applyEveningSensitivity(now, minuteOfDay, bg, delta, shortDelta, longDelta, profilePercent, cob, iob, statesOn, steps60, steps180, store)
    }

    /** 2026-11-28, per explicit request (same as 3426): the EarlyDawnSlowRise / StuckRisingSlowly re-arm limit, see [ReArmLimit]. */
    private val reArmLimit = ReArmLimit()

    private fun reArmOk(key: String, now: Long, iob: Double? = null, maxIob: Double? = null): Boolean {
        val why = reArmLimit.heldBack(key, now, iob, maxIob) ?: return true
        aapsLogger.debug(LTag.APS, "$key: held back, $why")
        return false
    }

    private suspend fun applyEveningTargets(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        cob: Double,
        iob: Double,
        statesOn: Boolean,
        steps60: Int,
        steps180: Int,
        store: AutomationStateStore,
    ) {
        if (stuckRisingShouldRequest(
                ready = runMarks.ready(RunMark.STUCK_RISING, 5, now),
                minuteOfDay = minuteOfDay,
                ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
                steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
                longDelta = longDelta,
                cob = cob,
                iob = iob,
                steps60 = steps60,
                steps180 = steps180,
                mealAgeMinutes = minutesSinceLastMealEvent(now),
                afterShower = afterShower(now),
            ) && reArmOk(RunMark.STUCK_RISING, now)   // 2026-11-28: at most 3 TTs per 30 min
        ) {
            startBrakeTarget(now, 4.2 * 18.0, "AutoISF: stuck rising 4.2", 5)
            runMarks.mark(RunMark.STUCK_RISING, now)
            reArmLimit.note(RunMark.STUCK_RISING, now)
            // From 20:00 until 06:00 the ratio also steps up by 0.08 (was 0.15 until 2026-10-08), held for 6 minutes so a
            // cancelled 5-minute target cannot drop it early. The reset puts it back once the hold ends.
            if (minuteInWindow(minuteOfDay, 20 * 60, 6 * 60)) {
                val current = smb_delivery_ratio
                val boosted = (current + 0.08).coerceAtMost(smb_delivery_ratio_max)
                if (!deliveryNear(current, boosted)) {
                    putBoostSmbRatio(boosted)
                    smbBoostHoldUntil = now + 6 * 60_000L
                }
            }
            // 2026-12-17, per explicit request (same as 3426): the running profile also goes to 130% for 5 minutes, the
            // same pairing RecentPod already uses with its own 4.2 target. Only the percent changes, and it ends by itself.
            // 2026-12-21, per explicit request: the 130% is only an overlay, so when its five minutes end the standing
            // profile comes back. On 21 December that was a 50% nothing had taken off, giving 130/50/130/50 all evening
            // while PP50.Off waited on its overnight deltas. This block cannot fire unless HP1 is 6.2 or more with the
            // raw deltas positive, which tests hypo risk harder than that overnight block does, so the reduction is
            // lifted first and the overlay then ends at 100% instead of 50%.
            //
            // Same profile choice as PP50.Off, so the 27 November rule decides it: set50StandardName gives the Standard
            // role from 06:00 to 22:00 and null overnight, where restorationProfileName keeps the running role and the
            // mark, so the first daytime restore brings Standard back. The state goes with it, or Set50 would simply
            // put the 50% back.
            // 2026-12-25, per explicit request: nothing here may write over a profile switch another rule made in this same cycle.
            // Both writes below read the running profile, which still shows the old one while the newest switch waits to take
            // effect: 25 Dec Live v3 08:38:19, where BsUpAM switched to Profile110 (Standard tier A) and this block put Profile70
            // back in the same second. The loop then sat on the Low family until 09:31. The pending switch is the newer intent, and
            // this block re-arms every 5 minutes, so it waits a cycle. The 4.2 target above still stands.
            val switchPending = profileFunction.isProfileChangePending()
            if (switchPending) {
                aapsLogger.debug(LTag.APS, "StuckRisingSlowly: a profile switch is pending - no profile write this cycle")
            } else {
                // 2026-12-28, per explicit request: a Low role profile goes to Standard before the boost, the order
                // PodChangeHighPP130 already uses. The lift above runs only while a 50% is recent, so on 28 December at 09:05 the
                // 3426 app boosted Profile70 itself: Low at 130% had ISF 5.56 and IC 5.31, against Standard's own 5.20 and 4.50 at
                // 100%, so a block that asked for more insulin gave less than a plain switch would have. HighPP130Off moved it at
                // 09:11, six minutes later, and only because its third exit catches any boost that has no temp target. The switch
                // itself refuses while a reduction runs (see reductionHolds in switchToRoleAtSharedTier), so no reduction is cut
                // short here. The boost itself names no profile: writeProfilePercent reads the switch that was asked for, so it
                // lands on whatever the lift or the switch below put there, and not on the profile they replaced.
                if (statesOn && store.inState("LowBG", "50recent")) {
                    val liftName = set50StandardName(now, minuteOfDay) ?: restorationProfileName()
                    if (!writeNamedPercent(now, liftName, 100, 0, "AutoISF: SRSl off 50", endsReduction = true)) {
                        aapsLogger.debug(LTag.APS, "StuckRisingSlowly did not write the 100% profile switch")
                    }
                    if (store.hasStateValues("LowBG")) store.setState("LowBG", "NO50rec")
                } else if (runningOnLowLadder(
                        profileFunction.getOriginalProfileName(),
                        preferences.get(StringKey.ApsAutoIsfLowProfileName).trim(),
                        lowLadderNames(),
                    ) && switchToStandardAtSharedTier(now, automation = "StuckRisingSlowly")
                ) {
                    if (store.hasStateValues("LowBG")) store.setState("LowBG", "NO50rec")
                }
                if (writeProfilePercent(SLOW_RISE_PERCENT, SLOW_RISE_PERCENT_MINUTES, "StuckRisingSlowly")) {
                    carePortalNote("SR130")
                }
            }
            sendAutoSms("StuckRisingSlowly Acce", noteTag = true)
            carePortalNote("SRSl", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Stuck rising 4.2 mmol for 5 min")
        }
        if (earlyDawnShouldFire(
                ready = runMarks.ready(RunMark.EARLY_DAWN, 5, now),
                minuteOfDay = minuteOfDay,
                ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
                longDelta = longDelta,
                afterShower = afterShower(now),
            ) && reArmOk(RunMark.EARLY_DAWN, now, iob, 0.9)   // 2026-11-28: at most 3 TTs per 30 min, none at IOB 0.9 U or more
        ) {
            val ttSet = startBrakeTarget(now, 4.4 * 18.0, "AutoISF: early dawn 4.4", 5)
            runMarks.mark(RunMark.EARLY_DAWN, now)
            reArmLimit.note(RunMark.EARLY_DAWN, now)
            sendAutoSms("EarlyDawnSlowRise: TT 4.4mmol@5min, g=${decimals(bg / 18.016, 1)}", noteTag = true)
            carePortalNote(if (ttSet) "EDSR" else "EDSR-noTT", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Early dawn 4.4 mmol for 5 min")
        }
    }

    private suspend fun applyEveningSensitivity(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        profilePercent: Int,
        cob: Double,
        iob: Double,
        statesOn: Boolean,
        steps60: Int,
        steps180: Int,
        store: AutomationStateStore,
    ) {
        val running = profileFunction.getOriginalProfileName()
        val onRole = running == preferences.get(StringKey.ApsAutoIsfLowProfileName).trim() ||
            running == preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val evening = eveningThBlock(
            ready = runMarks.ready(RunMark.EVENING_TH, 5, now),
            minuteOfDay = minuteOfDay,
            bg = bg,
            delta = delta,
            iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
            cob = cob,
            ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
            minutesSinceBolus = minutesSinceLastMealEvent(now),
            mjActive = statesOn && store.inState("MJ", "MJ active"),
            onRoleProfile = onRole,
            profilePercent = profilePercent,
        )
        val ukf = ukfRawNow(now)
        val hp = ukf.delta5?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) }
        if (evening != null) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.45)
            raiseIobTh(45)
            if (eveningThShouldSwitchLow(minuteOfDay, hp)) {
                switchToLowAtSharedTier(now, "AutoISF: evening low")
            }
            runMarks.mark(RunMark.EVENING_TH, now)
            sendAutoSms("EveningTH CurrProf 50_0.45 Acce HP2=${if (hp == null) "--" else decimals(hp, 1)}")
            aapsLogger.debug(LTag.APS, "EveningTH block $evening")
        }
        if (twilightTh15ShouldFire(
                ready = runMarks.ready(RunMark.TWILIGHT_TH15, 5, now),
                minuteOfDay = minuteOfDay,
                steps60 = steps60,
                bg = bg,
                ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
                iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
                steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
                delta = delta,
            )
        ) {
            preferences.put(IntKey.ApsAutoIsfIobThPercent, 15)
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
            switchToLowAtSharedTier(now, "AutoISF: twilight 15")
            runMarks.mark(RunMark.TWILIGHT_TH15, now)
            sendAutoSms("TwilightTH15Acce0.50")
            aapsLogger.debug(LTag.APS, "TwilightTH15 acce 0.50 iobTH 15")
        }
        if (nightAcceShouldFire(
                ready = runMarks.ready(RunMark.NIGHT_ACCE, 5, now),
                minuteOfDay = minuteOfDay,
                iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
                cob = cob,
                ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
                bg = bg,
                steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
                acce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight),
            )
        ) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.35)
            val rescue = preferences.get(LongNonKey.ApsAutoIsfOvernightRescueUntil) > now
            if (eveningThShouldSwitchLow(minuteOfDay, hp) && !rescue) {
                switchToLowAtSharedTier(now, "AutoISF: night acce low")
            }
            preferences.put(IntKey.ApsAutoIsfIobThPercent, 22)
            restoreSmbBaselineUnlessBoosted()
            preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))
            runMarks.mark(RunMark.NIGHT_ACCE, now)
            sendAutoSms("NightAcce_0.35TH22 HP2=${if (hp == null) "--" else decimals(hp, 1)}")
            aapsLogger.debug(LTag.APS, "NightAcce acce 0.35 iobTH 22 (settings export not written)")
        }
        val semi = semiTwilightBlock(
            ready = runMarks.ready(RunMark.SEMI_TWILIGHT, 5, now),
            minuteOfDay = minuteOfDay,
            steps180 = steps180,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
            ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
            iobTh = preferences.get(IntKey.ApsAutoIsfIobThPercent),
            acce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight),
            steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
        )
        if (semi == null) return
        preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
        preferences.put(IntKey.ApsAutoIsfIobThPercent, 16)
        restoreSmbBaselineUnlessBoosted()
        preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))
        runMarks.mark(RunMark.SEMI_TWILIGHT, now)
        sendAutoSms("SemiTwilightAcce_0.50TH16", noteTag = true)
        carePortalNote("Semi", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "SemiTwilight block $semi")
    }

    // MJoff runs before MoreMJ, so a clear in this loop closes MoreMJ for 65 minutes.
    // MJ2 and MJ3 advance the night cycle before MJ recent reads it. MoreMJ and the morning role step come after.
    // The morning step does not count a second change. That counter belongs to a later profile-batch rule.
    private suspend fun applyMjCycle(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        profilePercent: Int,
        cob: Double,
        iob: Double,
        statesOn: Boolean,
        steps60: Int,
        steps180: Int,
    ) {
        val store = states()
        if (mj2OldShouldFire(
                ready = runMarks.ready(RunMark.MJ2_OLD, 5, now),
                mjActive = statesOn && store.inState("MJ", "MJ active"),
                minuteOfDay = minuteOfDay,
            ) && statesOn && store.hasStateValues("MJ")
        ) {
            store.setState("MJ", "MJ2")
            runMarks.mark(RunMark.MJ2_OLD, now)
            aapsLogger.debug(LTag.APS, "MJ2 old")
        }
        if (mj3OldShouldFire(
                ready = runMarks.ready(RunMark.MJ3_OLD, 5, now),
                mj2 = statesOn && store.inState("MJ", "MJ2"),
                minuteOfDay = minuteOfDay,
            ) && statesOn && store.hasStateValues("MJ")
        ) {
            store.setState("MJ", "MJ3")
            runMarks.mark(RunMark.MJ3_OLD, now)
            aapsLogger.debug(LTag.APS, "MJ3 old")
        }
        // The fourth day of the cycle (2027-01-01, per explicit request, same as 3426). See [mj4OldShouldFire].
        if (mj4OldShouldFire(
                ready = runMarks.ready(RunMark.MJ4_OLD, 5, now),
                mj3 = statesOn && store.inState("MJ", "MJ3"),
                minuteOfDay = minuteOfDay,
            ) && statesOn && store.hasStateValues("MJ")
        ) {
            store.setState("MJ", "MJ4")
            runMarks.mark(RunMark.MJ4_OLD, now)
            aapsLogger.debug(LTag.APS, "MJ4 old")
        }
        val mjOff = mjOffBlock(
            ready = runMarks.ready(RunMark.MJ_OFF, 5, now),
            mj3 = statesOn && store.inState("MJ", "MJ3"),
            minuteOfDay = minuteOfDay,
            bg = bg,
            afterMoreMj = mjOffAfterMoreMjDue(now, preferences.get(LongNonKey.ApsAutoIsfMoreMjMj3At), lowBgMgdlWithin(now, 360), bg),
            mj4 = statesOn && store.inState("MJ", "MJ4"),
        )
        if (mjOff != null && statesOn && store.hasStateValues("MJ")) {
            store.setState("MJ", "NOMJremains")
            runMarks.mark(RunMark.MJ_OFF, now)
            aapsLogger.debug(LTag.APS, "MJoff block $mjOff")
            preferences.put(LongNonKey.ApsAutoIsfMoreMjMj3At, 0L)
            mjEndedSwitchBack(now, minuteOfDay, "MJoff-$mjOff")
        }
        val cannula = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)
        val cannulaHours = if (cannula == null) null else (now - cannula.timestamp) / 3_600_000.0
        val ukf = ukfRawNow(now)
        val hp = ukf.delta5?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) }
        // The list of possible states can exist without a current value.
        val mjForRecent = if (statesOn && store.hasStateValues("MJ")) store.getState("MJ") else ""
        val tune = mjRecentShouldTune(
            ready = runMarks.ready(RunMark.MJ_RECENT, 480, now),
            steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
            mjCycleOn = mjForRecent in setOf("MJ active", "MJ2", "MJ3", "MJ4"),
            ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
            profilePercent = profilePercent,
            minuteOfDay = minuteOfDay,
            bg = bg,
            delta = delta,
            cannulaHours = cannulaHours,
        )
        if (tune) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
            raiseIobTh(70)
            val rescue = preferences.get(LongNonKey.ApsAutoIsfOvernightRescueUntil) > now
            if (mjRecentShouldSwitchLow(tune, minuteOfDay, hp, rescue)) {
                switchToLowAtSharedTier(now, "AutoISF: MJ recent low")
            }
            runMarks.mark(RunMark.MJ_RECENT, now)
            aapsLogger.debug(LTag.APS, "MJ recent acce 0.50 iobTH 70 MJ=$mjForRecent")
        }
        val more = moreMjTarget(
            ready = runMarks.ready(RunMark.MORE_MJ, 5, now),
            mjOffReady = runMarks.ready(RunMark.MJ_OFF, 65, now),
            minuteOfDay = minuteOfDay,
            acceWeight = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight),
            steps180 = steps180,
            steps60 = steps60,
            noMjRemains = statesOn && store.inState("MJ", "NOMJremains"),
            bg = bg,
            profilePercent = profilePercent,
            cob = cob,
            minutesSinceBolus = minutesSinceLastMealEvent(now),
            alarmRecent = statesOn && store.inState("AlarmHypo", "AlarmRecent"),
            iob = iob,
            noRecentHigh = !libreRawOver12Within(now, 48),
            realLowWithin24h = moreMjLowSeen(lowBgMgdlWithin(now, 24 * 60)),
        )
        if (more != null && statesOn && store.hasStateValues("MJ")) {
            store.setState("MJ", more)
            if (more == "MJ3") preferences.put(LongNonKey.ApsAutoIsfMoreMjMj3At, now)
            runMarks.mark(RunMark.MORE_MJ, now)
            aapsLogger.debug(LTag.APS, "MoreMJ -> $more")
        }
        val raw5 = rawDelta5MinMgdl(now)
        val hp1 = raw5?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) }
        val samples = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 8 * 3_600_000L, now, ascending = true)
            .map { it.timestamp to it.value }
        val lowRungs = lowLadderNames()
        val standardRungs = standardLadderNames()
        val lowCurrent = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val standardCurrent = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val running = profileFunction.getOriginalProfileName()
        val morningReady = runMarks.ready(RunMark.MORNING_ROLE_SWAP, 240, now)
        val morningSteroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off"))
        val morningMjKnown = statesOn && store.hasStateValues("MJ")
        val morningNoMj = store.inState("MJ", "NOMJremains")
        val morningRecentHigh = recentBgStaysInRange(now, 8, samples, 90.0, null)
        val morningRecentNormal = recentBgStaysInRange(now, 8, samples, 81.1, 126.1)
        val morningSource = sourceRoleRung(standardCurrent, lowCurrent, roleRunningName(running), standardRungs, lowRungs)
        val nextIndex = morningRoleIndex(
            ready = morningReady,
            steroidsOff = morningSteroidsOff,
            minuteOfDay = minuteOfDay,
            hp = hp1,
            mjKnown = morningMjKnown,
            noMjRemains = morningNoMj,
            recentBgHigh = morningRecentHigh,
            recentBgNormal = morningRecentNormal,
            sourceIndex = morningSource,
            ladderSize = standardRungs.size,
        )
        // Why-not record for 03:00 to 07:00: every input of the morning role step, once per half hour, so a missed
        // step can be explained from the log. (Asked for after the 11 Oct 2026 03:00 miss on the beta-1 master.)
        if (minuteOfDay in 3 * 60 until 7 * 60 && now - lastMorningGateLogMs >= 30 * 60 * 1000L) {
            lastMorningGateLogMs = now
            aapsLogger.info(
                LTag.APS,
                "MorningRoleSwap gates: ready=$morningReady statesOn=$statesOn steroidsOff=$morningSteroidsOff " +
                    "mjKnown=$morningMjKnown noMjRemains=$morningNoMj hp=$hp1 recentBgHigh=$morningRecentHigh " +
                    "recentBgNormal=$morningRecentNormal sourceIndex=$morningSource ladder=${standardRungs.size} " +
                    "running=$running standard=$standardCurrent low=$lowCurrent -> step=$nextIndex"
            )
        }
        if (nextIndex != null && stepSharedRung(now, nextIndex)) {
            val nowLow = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
            val nowStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
            if (lowCurrent != nowLow || standardCurrent != nowStandard) {
                val streak = preferences.get(IntNonKey.ApsAutoIsfMorningRoleSwapChangeStreak) + 1
                preferences.put(IntNonKey.ApsAutoIsfMorningRoleSwapChangeStreak, streak)
            }
            runMarks.mark(RunMark.MORNING_ROLE_SWAP, now)
            aapsLogger.debug(LTag.APS, "Morning role step to letter $nextIndex")
        }
        // NightLowFloor90: 2026-12-13, per explicit request (same as 3426). 00:00-06:00, Dev positive: Low tier A or B is
        // lifted to Low tier C (Profile90). 2026-12-14, per explicit request: one timed switch up to 06:00 (was a new 30-min
        // switch every half hour), ended early by nightFloorShouldEnd. While it runs, the tier rules see the Low profile it
        // replaced (see nightFloorRoleName). MJ (switchToStandardFor), a Steroid profile and the hypo-alarm revert keep it off.
        val lowDev = determineBasalAutoISF.lastDeviationMgdl
        val lowTarget = lowRungs[NIGHT_LOW_FLOOR_RUNG]
        val lowHypoRevert = statesOn && store.inState("AlarmHypo", "AlarmRecent") &&
            store.hasStateValues("MJ") && !store.inState("MJ", "NOMJremains")
        val floorFrom = preferences.get(StringNonKey.ApsAutoIsfNightFloorFrom).trim()
        val floorUntil = preferences.get(LongNonKey.ApsAutoIsfNightFloorUntil)
        if (nightFloorRoleName(running, lowTarget, floorFrom, floorUntil, now) != running) {
            val minutesRunning = runMarks.minutesAgo(RunMark.NIGHT_LOW_FLOOR, now)?.toLong() ?: Long.MAX_VALUE
            if (nightFloorShouldEnd(minutesRunning, lowDev, bg, lowHypoRevert) &&
                switchToStandardFor(floorFrom, 0, now, note = "AutoISF: NightLowFloor90 off")
            ) {
                clearNightFloor()
                aapsLogger.info(LTag.APS, "NightLowFloor90 off: $running -> $floorFrom, Dev $lowDev, BG $bg")
                carePortalNote("NLo90Off")
            }
        } else {
            // Kept while another timed switch (HnAM) runs on top of the floor, see nightFloorRecordExpired
            if (nightFloorRecordExpired(floorFrom, floorUntil, now)) clearNightFloor()
            if (minuteOfDay < NIGHT_LOW_FLOOR_END_MINUTE && lowDev != null && lowDev > 0.0) {
                val lowRung = if (running.isBlank()) -1 else lowRungs.indexOf(running)
                val lowMinutes = nightLowFloorMinutes(
                    minuteOfDay, lowDev, lowRung,
                    plainPermanent100 = lowRung in 0 until NIGHT_LOW_FLOOR_RUNG && runsPermanentlyAt100(running),
                    noRecentLow = recentBgStaysInRange(now, 1, samples, 81.1 /* 4.5 mmol */, null),
                )
                if (lowMinutes != null && lowTarget.isNotBlank() && lowTarget != running &&
                    runMarks.ready(RunMark.NIGHT_LOW_FLOOR, 25, now) && !steroidManaged() && !lowHypoRevert
                ) {
                    // Saved before the switch, so the role update that the new profile triggers already sees it.
                    preferences.put(StringNonKey.ApsAutoIsfNightFloorFrom, running)
                    preferences.put(LongNonKey.ApsAutoIsfNightFloorUntil, now + lowMinutes * 60_000L)
                    if (switchToStandardFor(lowTarget, lowMinutes, now, note = "AutoISF: NightLowFloor90")) {
                        aapsLogger.info(LTag.APS, "NightLowFloor90: $running -> $lowTarget for $lowMinutes min, Dev $lowDev")
                        carePortalNote("NLo90")
                        runMarks.mark(RunMark.NIGHT_LOW_FLOOR, now)
                    } else clearNightFloor()
                }
            }
        }
    }

    private fun clearNightFloor() {
        preferences.put(StringNonKey.ApsAutoIsfNightFloorFrom, "")
        preferences.put(LongNonKey.ApsAutoIsfNightFloorUntil, 0L)
    }

    /** The running profile as the tier rules see it: the replaced Low profile while the night floor runs (see nightFloorRoleName). */
    private suspend fun roleRunningName(): String = roleRunningName(profileFunction.getOriginalProfileName())

    private fun roleRunningName(running: String): String = nightFloorRoleName(
        running.trim(), lowLadderNames()[NIGHT_LOW_FLOOR_RUNG],
        preferences.get(StringNonKey.ApsAutoIsfNightFloorFrom).trim(), preferences.get(LongNonKey.ApsAutoIsfNightFloorUntil), dateUtil.now(),
    )

    private var lastMorningGateLogMs = 0L

    // Writes both role names for one letter. Switches the running profile when it was the old Low or Standard name.
    // Returns true when a name changed or the running profile was one of those roles.
    private suspend fun stepSharedRung(now: Long, index: Int, switchRunning: Boolean = true, reason: String = "MorningRoleSwap"): Boolean {
        if (reductionHolds(false, reason)) return false
        val lowRungs = lowLadderNames()
        val standardRungs = standardLadderNames()
        val lowCurrent = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val standardCurrent = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val names = sharedRungNames(index, lowRungs, standardRungs, lowCurrent,
            preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim(), standardCurrent) ?: return false
        val (newLow, newStandard) = names
        val store = profileRepository.profile.value ?: return false
        if (store.getSpecificProfile(newLow) == null || store.getSpecificProfile(newStandard) == null) return false
        val running = profileFunction.getOriginalProfileName()
        val role = configuredProfileRole(roleRunningName(running), standardRungs, lowRungs)
        val target = when {
            role != null -> if (role.low) newLow else newStandard
            running == lowCurrent && running != standardCurrent -> newLow
            running == standardCurrent && running != lowCurrent -> newStandard
            else -> ""
        }
        if (switchRunning && target.isNotBlank()) {
            // The effective-profile event updates Current roles and their delivery band after activation.
            return switchToStandardFor(target, 0, now, "AutoISF: $reason", reassertSame = true)
        }
        // An explicit role-only action can still repick the roles while another profile is running.
        val before = sharedRoleLadderIndex(standardCurrent, lowCurrent, standardRungs, lowRungs)
        // While MJ is on, the roles do not move up to tier B or C (2026-12-04, per explicit request)
        if (index >= 1 && index > before && mjTierLimitOn()) {
            aapsLogger.info(LTag.APS, "MJ ${states().getState("MJ")}: roles not moved up to tier ${'A' + index} ($reason)")
            return false
        }
        writeSharedRoleNames(index, newLow, newStandard)
        val after = sharedRoleLadderIndex(newStandard, newLow, standardRungs, lowRungs)
        if (before != after) {
            carePortalNote("ToTr${'A' + after}", detail = "$reason | profile=$running | shared tier=${'A' + before} -> ${'A' + after}")
        }
        return newLow != lowCurrent || newStandard != standardCurrent || target.isNotBlank()
    }

    /** The role pointers, written only once [reductionHolds] has let the caller through. */
    private fun writeSharedRoleNames(index: Int, newLow: String, newStandard: String): Unit = profileRoleLock.withLock {
        val oldLow = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val oldStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val previousBand = roleTierBandForIndex(sharedRoleLadderIndex(oldStandard, oldLow, standardLadderNames(), lowLadderNames()))
        preferences.put(StringKey.ApsAutoIsfLowProfileName, newLow)
        preferences.put(StringKey.ApsAutoIsfStandardProfileName, newStandard)
        if (oldLow != newLow || oldStandard != newStandard) {
            val nudge = roleTierDeliveryNudge(previousBand, roleTierBandForIndex(index),
                preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline), preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio))
            if (nudge != null) {
                preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryBaseline, nudge.smbBaseline)
                preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, nudge.mildRatio)
            }
        }
        keepSteroidsOff()
    }

    // PrepareSet50, GentleHypo, PP50Off, then Skittles. PP50Off runs before Skittles so a recovery
    // does not undo a Skittles target started in the same loop. Its mark closes 50SetRecent for 15 minutes.
    // 50SetRecent and 50pcMakes5.7 look at the profile percent from the start of the loop.
    // ConnectPod texts the allowed numbers and any extra ConnectPod numbers.
    private suspend fun applyHypo50(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        profilePercent: Int,
        cob: Double,
        iob: Double,
        statesOn: Boolean,
        steps30: Int,
        steps60: Int,
        livePump: Boolean,
    ) {
        val store = states()
        val cannula = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)
        val cannulaHours = if (cannula == null) null else (now - cannula.timestamp) / 3_600_000.0
        val lastConnection = activePlugin.activePump.lastDataTime.value
        val minutesSinceConnection = if (lastConnection <= 0L) Long.MAX_VALUE else (now - lastConnection) / 60_000L
        if (connectPodShouldFire(
                ready = runMarks.ready(RunMark.CONNECT_POD, 20, now),
                livePump = livePump,
                minutesSinceConnection = minutesSinceConnection,
                minuteOfDay = minuteOfDay,
                cannulaHours = cannulaHours,
            )
        ) {
            runMarks.mark(RunMark.CONNECT_POD, now)
            sendAutoSms("ConnectPod")
            sendAutoSmsToNumbers("ConnectPod", StringKey.SmsConnectPodNumbers)
        }

        // "NoSmb" (2026-12-21, per explicit request): the loop asked for an automatic bolus and none has arrived.
        // On 21 December the automatic bolus gate held itself shut and the master gave no automatic bolus from 17:00
        // until it was restarted. Basal went on as normal, so nothing looked wrong from the glucose alone, and no
        // message said the gate was the reason. The gate now lets go of a state it has held too long, but the next
        // cause will be a different one, so this watches the symptom instead: a bolus asked for and not delivered.
        // lastAPSResult is the previous cycle's result here, which is what we want - it is the request that should
        // already have been delivered by now.
        val smbAsked = lastAPSResult?.smb ?: 0.0
        if (noSmbShouldFire(
                ready = runMarks.ready(RunMark.NO_SMB, NO_SMB_MINUTES, now),
                livePump = livePump,
                smbAsked = smbAsked,
                minutesSinceSmb = minutesSinceLastSmb(now),
            )
        ) {
            runMarks.mark(RunMark.NO_SMB, now)
            aapsLogger.warn(LTag.APS, "NoSmb: the loop asked for $smbAsked U and no automatic bolus has arrived")
            // 2026-12-21, per explicit request: an urgent card above the overview as well. The SMS reaches the
            // ConnectPod numbers, which is not the phone in front of the person it is happening to, and this
            // fault is invisible otherwise: on 21 December the gate held twice and nothing on the screen said so.
            notificationManager.post(id = NotificationId.AUTOISF_ALERT, text = rh.gs(ApsStrings.no_smb_alert, NO_SMB_MINUTES))
            sendAutoSms("NoSmb")
            sendAutoSmsToNumbers("NoSmb", StringKey.SmsConnectPodNumbers)
        }
        val prepare = prepareSet50Block(
            ready = runMarks.ready(RunMark.PREPARE_SET50, 5, now),
            profilePercent = profilePercent,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            iob = iob,
            cob = cob,
            steps30 = steps30,
            minuteOfDay = minuteOfDay,
            compressionSuspected = compressionHoldsAt(now),
        )
        if (prepare != null) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.07)
            raiseIobTh(50)
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline))
            preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))
            // 2026-10-07: the Low rung of the tier being run (see lowNameForRunning), not just Low current, which can lag.
            // 2026-11-27, per explicit request (same as 3426): on a Steroid profile, that profile itself at 50%
            val steroidBefore = steroidManaged()
            val runningBefore = profileFunction.getOriginalProfileName().trim()
            // 2026-11-29, per explicit request: two Steroid tiers lower at 50% (e.g. Steroid190 -> Steroid130); the saved profile
            // below (the one that ran) comes back at 100% when the 50% ends
            val alreadyDropped = runningBefore == preferences.get(StringNonKey.ApsAutoIsfSteroidDropProfile).trim() &&
                preferences.get(StringNonKey.ApsAutoIsfSteroidDropResumeProfile).isNotBlank()
            val priorSteroidSet50 = pendingSet50Steroid(now)
            val lowName = if (steroidBefore) {
                if (alreadyDropped || priorSteroidSet50 != null) runningBefore else steroidTwoTiersDown(runningBefore, steroidLadderNames()) ?: runningBefore
            } else lowNameForRunning(
                running = roleRunningName(),
                standardRungs = standardLadderNames(),
                lowRungs = lowLadderNames(),
                lowCurrent = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim(),
            )
            // 2026-11-27, per explicit request: remember whether Standard ran before this drop (see set50Restore)
            val set50FromStandard = configuredProfileRole(runningBefore, standardLadderNames(), lowLadderNames())?.low == false
            // 2026-11-28, per explicit request: and which profile exactly - a Steroid tier profile, or the Standard profile of
            // whatever tier ran (B included) - so the end of the 50% resumes that one (see set50StandardName)
            val resumeAfter = steroidBefore || set50FromStandard
            if (priorSteroidSet50 == null) {
                preferences.put(LongNonKey.ApsAutoIsfSet50FromStandardAt, if (resumeAfter) now else 0L)
                preferences.put(StringNonKey.ApsAutoIsfSet50ResumeProfile, if (resumeAfter) runningBefore else "")
            }
            if (!writeNamedPercent(now, lowName, 50, 360, "AutoISF: Set50-$prepare")) {
                aapsLogger.debug(LTag.APS, "PrepareSet50 did not write a profile switch")
            }
            if (statesOn && store.hasStateValues("LowBG")) store.setState("LowBG", "50recent")
            runMarks.mark(RunMark.PREPARE_SET50, now)
            sendAutoSms("prepare Set50% [b$prepare]: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)}", noteTag = true)
            carePortalNote("Set50-$prepare", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "PrepareSet50 block $prepare")
        }
        val ukf = ukfRawNow(now)
        val hp = ukf.delta5?.let { hypoPrediction2Mmol(bg, shortDelta, it, iob, cob) }
        val gentle = gentleHypoBlock(
            ready = runMarks.ready(RunMark.GENTLE_HYPO_RISK, 30, now),
            acceWeight = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight),
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            profilePercent = profilePercent,
            ukfGlucose = ukf.glucose,
            ukfDelta1 = ukf.delta1,
            ukfDelta5 = ukf.delta5,
            hp = hp,
            steps60 = steps60,
        )
        if (gentle != null) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.02)
            raiseIobTh(50)
            runMarks.mark(RunMark.GENTLE_HYPO_RISK, now)
            aapsLogger.debug(LTag.APS, "GentleHypoRisk block $gentle")
        }
        val pp50 = pp50OffBlock(
            ready = runMarks.ready(RunMark.PP50_OFF, 5, now),
            lowBgRecent = statesOn && store.inState("LowBG", "50recent"),
            minuteOfDay = minuteOfDay,
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
            iob = iob,
            cob = cob,
            cannulaHours = cannulaHours,
            minutesSinceBolus = minutesSinceLastMealEvent(now),
            acceWeight = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight),
        )
        if (pp50 != null) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
            val currentName = set50StandardName(now, minuteOfDay) ?: restorationProfileName()
            if (!writeNamedPercent(now, currentName, 100, 0, "AutoISF: PP50 off", endsReduction = true)) {
                aapsLogger.debug(LTag.APS, "PP50Off did not write a profile switch")
            }
            if (statesOn && store.hasStateValues("LowBG")) store.setState("LowBG", "NO50rec")
            runMarks.mark(RunMark.PP50_OFF, now)
            sendAutoSms("PP50.Off [b$pp50]: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)}", noteTag = true)
            carePortalNote("50ff-$pp50", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "PP50Off block $pp50")
        }
        val skittles = skittlesBlock(
            ready = runMarks.ready(RunMark.SKITTLES_HYPO_RISK, 5, now),
            bg = bg,
            delta = delta,
            shortDelta = shortDelta,
            longDelta = longDelta,
            iob = iob,
            cob = cob,
            profilePercent = profilePercent,
            minutesSinceBolus = minutesSinceLastMealEvent(now),
            steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
        )
        if (skittles != null && persistenceLayer.getTemporaryTargetActiveAt(now) == null) {
            startBrakeTarget(now, 102.7, "AutoISF: Skittles 5.7", 180)
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.02)
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline))
            preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))
            val currentName = restorationProfileName()
            if (!writeNamedPercent(now, currentName, 100, 0, "AutoISF: Skittles reset to 100%", endsReduction = true)) {
                aapsLogger.debug(LTag.APS, "Skittles did not write a profile switch")
            }
            if (statesOn && store.hasStateValues("LowBG")) store.setState("LowBG", "50recent")
            runMarks.mark(RunMark.SKITTLES_HYPO_RISK, now)
            sendAutoSms("Skittles $skittles: hypo risk — TT 5.7 set")
            aapsLogger.debug(LTag.APS, "Skittles block $skittles")
        }
        if (fiftySetRecentShouldFire(
                ready = runMarks.ready(RunMark.SET50_RECENT, 5, now),
                pp50OffReady = runMarks.ready(RunMark.PP50_OFF, 15, now),
                profilePercent = profilePercent,
                lowBgClear = statesOn && store.inState("LowBG", "NO50rec"),
            )
        ) {
            if (statesOn && store.hasStateValues("LowBG")) store.setState("LowBG", "50recent")
            runMarks.mark(RunMark.SET50_RECENT, now)
            sendAutoSms("50%Recently", noteTag = true)
            carePortalNote("50Rec", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "50SetRecent")
        }
        if (fiftyPcMakes57ShouldFire(
                ready = runMarks.ready(RunMark.FIFTY_PC_MAKES_57, 10, now),
                profilePercent = profilePercent,
                ttActive = persistenceLayer.getTemporaryTargetActiveAt(now) != null,
                bg = bg,
                delta = delta,
            )
        ) {
            startBrakeTarget(now, 102.7, "AutoISF: 50% makes 5.7", 150)
            runMarks.mark(RunMark.FIFTY_PC_MAKES_57, now)
            sendAutoSms("50pc makes5.7: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)}", noteTag = true)
            carePortalNote("50pcTT", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "50pc makes 5.7")
        }
    }

    // Shower12 drops the IOB threshold to 12% before Usual2, so Usual2 can still raise it in the same loop.
    // A new pod that is newer than the last settings export writes a fresh settings file,
    // switches to the Low profile, and sets Profile to PP130. A client and a virtual pump skip this.
    // The first pod on a phone that has never exported settings does not run, matching the old rule.
    private suspend fun exportSettingsAfterNewPod(now: Long, statesOn: Boolean) {
        if (config.AAPSCLIENT) return
        if (activePlugin.activePump is VirtualPump) return
        if (!runMarks.ready(RunMark.EXPORT_SETTINGS_POD, 5, now)) return
        val lastPod = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE) ?: return
        val lastExport = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SETTINGS_EXPORT) ?: return
        if (lastExport.timestamp >= lastPod.timestamp) return
        sendAutoSms("ExportSettingsPodActivation")
        val exported = exportSettingsFile()
        persistenceLayer.cancelCurrentTemporaryTargetIfAny(
            timestamp = now,
            action = Action.CANCEL_TT,
            source = Sources.Automation,
            note = "ExportSettingsPodActivation",
            listValues = emptyList(),
        )
        switchToLowAtSharedTier(now, "AutoISF: NewPod")
        if (statesOn && states().hasStateValues("Profile")) states().setState("Profile", "PP130")
        runMarks.mark(RunMark.EXPORT_SETTINGS_POD, now)
        aapsLogger.info(LTag.APS, "ExportSettingsPodActivation exported=$exported")
    }

    private suspend fun exportSettingsFile(): Boolean {
        var message = "Settings export ignored: unattended settings export is disabled"
        var exported = false
        var passwordWasValid = false
        if (exportPasswordDataStore.exportPasswordStoreEnabled()) {
            val (password, isExpired, _) = exportPasswordDataStore.getPasswordFromDataStore()
            if (password.isNotEmpty() && !isExpired) {
                passwordWasValid = true
                exported = importExportPrefs.exportSharedPreferencesNonInteractive(password).allSucceeded
                message = if (exported) "Settings exported" else "Settings export failed"
            } else {
                // Says which, like the automation export (2026-11-18, per explicit request)
                message = rh.gs(
                    when (exportPasswordDataStore.lastMissReason()) {
                        ExportPasswordDataStore.MissReason.EXPIRED        -> CoreUiStrings.export_result_message_expired
                        ExportPasswordDataStore.MissReason.MASTER_CHANGED -> CoreUiStrings.export_result_message_master_changed
                        else                                              -> CoreUiStrings.export_result_message_no_password
                    }
                )
                exportPasswordDataStore.clearPasswordDataStore()
            }
            if (passwordWasValid && !exported && runMarks.ready(RunMark.SETTINGS_EXPORT_ACCESS, 360, dateUtil.now())) {
                sendAutoSms("Settings export failed: the AAPS folder could not be written")
                runMarks.mark(RunMark.SETTINGS_EXPORT_ACCESS, dateUtil.now())
            }
        }
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE.asSettingsExport(error = message),
            timestamp = dateUtil.now(),
            action = Action.EXPORT_SETTINGS,
            source = Sources.Automation,
            note = message,
            listValues = listOf(),
        )
        return exported
    }

    // Pod2 and Pod1 run before a pod-change 130% switch, so they do not undo that switch.
    // Pod2 sets Profile to PP130, switches to Standard, and sends the 78-hour text.
    // Bolus2 stays off. OldPod2 stays off.
    private suspend fun applyShowerAndPodAge(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        profilePercent: Int,
        cob: Double,
        statesOn: Boolean,
    ) {
        val store = states()
        val tt = persistenceLayer.getTemporaryTargetActiveAt(now)
        val cannula = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)
        val cannulaHours = if (cannula == null) null else (now - cannula.timestamp) / 3_600_000.0
        val livePump = activePlugin.activePump !is VirtualPump
        val steps60 = steps60(now)
        // Only read when steps alone would rule the shower out
        val rawJump = if (steps60 in 10..99) findRawJump(recentRawLibre(now).map { it.first to it.third }, now) else null
        if (shower12ShouldFire(
                ready = runMarks.ready(RunMark.SHOWER12, 5, now),
                profilePercent = profilePercent,
                iobThPercent = preferences.get(IntKey.ApsAutoIsfIobThPercent),
                steroidsOff = statesOn && (steroidsUseTierC() || store.inState("Steroids", "Steroids Off")),
                minuteOfDay = minuteOfDay,
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
                steps60 = steps60,
                cob = cob,
                minutesSinceBolus = minutesSinceLastMealEvent(now),
                ttLowMgdl = tt?.lowTarget,
                rawJumpMgdl = rawJump,
                warningRecent = hypoOrCompressionWarningWithin(now, SHOWER_WARNING_BLOCK_MINUTES),
            )
        ) {
            preferences.put(IntKey.ApsAutoIsfIobThPercent, 12)
            runMarks.mark(RunMark.SHOWER12, now)
            // Only the raw-jump path names the jump, so the two can be told apart
            val rawText = if (steps60 >= 10 && rawJump != null) " raw +${decimals(rawJump / 18.016, 1)}" else ""
            sendAutoSms("Shower12$rawText: g=${decimals(bg / 18.016, 1)} iobTH=${preferences.get(IntKey.ApsAutoIsfIobThPercent)}", noteTag = true)
            carePortalNote("Shwr12$rawText", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "Shower12 iobTH -> 12")
        }
        if (pod2ShouldFire(
                ready = runMarks.ready(RunMark.POD2, 10, now),
                livePump = livePump,
                cannulaHours = cannulaHours,
                minuteOfDay = minuteOfDay,
            )
        ) {
            if (statesOn && store.hasStateValues("Profile")) store.setState("Profile", "PP130")
            switchToStandardAtSharedTier(now, automation = "POD2")
            runMarks.mark(RunMark.POD2, now)
            phoneAlert("_____POD2")
            sendAutoSms("POD 78 hours")
            sendAutoSmsToNumbers("POD 78 hours", StringKey.SmsPod2Numbers)
        }
        if (pod1ShouldFire(
                ready = runMarks.ready(RunMark.POD1, 10, now),
                livePump = livePump,
                cannulaHours = cannulaHours,
                minuteOfDay = minuteOfDay,
            )
        ) {
            runMarks.mark(RunMark.POD1, now)
            phoneAlert("POD 79 h")
            sendAutoSms("_____POD1hr")
        }
    }

    // Pod change raises the profile to 130% for 60 minutes. RecentPod raises it to 130% for 5 minutes
    // and sets 4.2 mmol. HighPP130Off puts a 110% or 130% profile back on Standard at 100%.
    private suspend fun applyPodBoosts(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        profilePercent: Int,
        cob: Double,
        iob: Double,
        statesOn: Boolean,
        livePump: Boolean,
    ) {
        val store = states()
        val tt = persistenceLayer.getTemporaryTargetActiveAt(now)
        val cannula = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)
        val cannulaHours = if (cannula == null) null else (now - cannula.timestamp) / 3_600_000.0
        val libreHigh = libreRawOver12Within(now, 48)
        if (podChangeHighPp130ShouldFire(
                ready = runMarks.ready(RunMark.POD_CHANGE_HIGH_PP130, 5, now),
                livePump = livePump,
                profilePercent = profilePercent,
                libreOver12Recent = libreHigh,
                profilePp130 = statesOn && store.inState("Profile", "PP130"),
                minuteOfDay = minuteOfDay,
                bg = bg,
                delta = delta,
                cannulaHours = cannulaHours,
            )
        ) {
            if (statesOn && store.hasStateValues("Profile")) store.setState("Profile", "C100")
            switchToStandardAtSharedTier(now, automation = "PodChangeHighPP130")
            if (writeProfilePercent(130, 60, "AutoISF: pod change 130%")) {
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
                runMarks.mark(RunMark.POD_CHANGE_HIGH_PP130, now)
                sendAutoSms("PodChangeHighPP130 Acce", noteTag = true)
                carePortalNote("Pod130", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "Pod change 130% for 60 min")
            }
        }
        if (highPp130OffShouldFire(
                ready = runMarks.ready(RunMark.HIGH_PP130_OFF, 2, now),
                profilePercent = profilePercent,
                bg = bg,
                delta = delta,
                ttActive = tt != null,
            )
        ) {
            if (statesOn && store.hasStateValues("Profile")) store.setState("Profile", "C100")
            if (statesOn && store.hasStateValues("LowBG")) store.setState("LowBG", "NO50rec")
            switchToStandardAtSharedTier(now, automation = "HighPP130Off")
            runMarks.mark(RunMark.HIGH_PP130_OFF, now)
            sendAutoSms("HighPP130Off", noteTag = true)
            carePortalNote("130Off", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "PP130 off -> standard at 100%")
        }
        val acceNow = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
        val acceHigh = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh)
        if (recentPodOffShouldFire(
                ready = runMarks.ready(RunMark.RECENT_POD_OFF, 5, now),
                acceWeight = acceNow,
                acceHigh = acceHigh,
                ttActive = tt != null,
                podBoostRecent = runMarks.recent(RunMark.RECENT_POD, 60, now) || runMarks.recent(RunMark.OLD_POD2, 60, now),
            )
        ) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))
            switchToStandardAtSharedTier(now, automation = "RecentPodOff")
            runMarks.mark(RunMark.RECENT_POD_OFF, now)
            sendAutoSms("RecentPodOff Acce")
            aapsLogger.debug(LTag.APS, "RecentPodOff -> accel normal, standard at 100%")
        }
        // Throttle 5 -> 60 min on 2026-11-13 (per explicit request), as in v3: with 5 min, RecentPodOff's switch back to
        // 100% after the 5-min TT re-armed this, so one meal got a 130% boost every ~7 min while COB stayed >= 16 g
        // (12 Nov Live, 4 boosts in 30 min). RecentPodOff's 60-min look-back still sees the boost.
        if (!recentPodShouldFire(
                ready = runMarks.ready(RunMark.RECENT_POD, 60, now),
                livePump = livePump,
                profilePercent = profilePercent,
                ttActive = tt != null,
                libreOver12Recent = libreHigh,
                bg = bg,
                delta = delta,
                cob = cob,
                iob = iob,
                minutesSinceBolus = minutesSinceLastMealEvent(now),
                cannulaHours = cannulaHours,
            )
        ) return
        if (!writeProfilePercent(130, 5, "AutoISF: recent pod 130%")) {
            aapsLogger.debug(LTag.APS, "RecentPod did not write a profile switch")
            return
        }
        startBrakeTarget(now, 75.7, "AutoISF: recent pod 4.2", 5)
        preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh))
        preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
        runMarks.mark(RunMark.RECENT_POD, now)
        sendAutoSms("RecentPod Acce", noteTag = true)
        carePortalNote("RecPod", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "RecentPod 130% and 4.2 mmol for 5 min")
    }

    // COff1 is temporary. Read the Set50 origin without consuming the later permanent restore.
    private suspend fun coff1StandardOrigin(now: Long, minuteOfDay: Int): String? {
        val at = preferences.get(LongNonKey.ApsAutoIsfSet50FromStandardAt)
        if (at == 0L) return null
        val standard = standardLadderNames()
        val low = lowLadderNames()
        val runningLow = configuredProfileRole(profileFunction.getOriginalProfileName().trim(), standard, low)?.low == true
        if (set50Restore(at, now, runningLow, minuteOfDay) != Set50Restore.Standard) return null
        val saved = preferences.get(StringNonKey.ApsAutoIsfSet50ResumeProfile).trim()
        if (configuredProfileRole(saved, standard, low)?.low != false) return null
        return saved.takeIf { profileRepository.profile.value?.getSpecificProfile(it) != null && !mjBlocksTierUp(it) }
    }

    /**
     * The profile to resume after a Set50 from a Steroid tier profile or from Standard (see [set50Restore]), or null to restore as
     * before. Either way it is the exact profile saved at Set50 (2026-11-28, put back 2026-12-25, per explicit request). The mark
     * is cleared when Standard is picked or no longer applies; overnight it is kept for the first daytime restore.
     */
    private suspend fun set50StandardName(now: Long, minuteOfDay: Int): String? {
        val markAt = preferences.get(LongNonKey.ApsAutoIsfSet50FromStandardAt)
        if (markAt == 0L) return null
        val running = profileFunction.getOriginalProfileName().trim()
        // 2026-11-28, per explicit request: the profile saved at Set50. A Steroid drop keeps that same profile (at 50%), so it
        // counts as still dropped like a Low-role profile does.
        val saved = preferences.get(StringNonKey.ApsAutoIsfSet50ResumeProfile).trim()
        val inStore: (String) -> Boolean = { it.isNotBlank() && profileRepository.profile.value?.getSpecificProfile(it) != null }
        val stillDropped = configuredProfileRole(running, standardLadderNames(), lowLadderNames())?.low == true ||
            (saved.isNotBlank() && running == saved && steroidManaged()) ||
            // 2026-11-29, per explicit request: a Steroid Set50 now runs two tiers lower, which also counts as still dropped
            (saved.isNotBlank() && running == steroidTwoTiersDown(saved, steroidLadderNames()))
        val clear = {
            preferences.put(LongNonKey.ApsAutoIsfSet50FromStandardAt, 0L)
            preferences.put(StringNonKey.ApsAutoIsfSet50ResumeProfile, "")
        }
        val decision = set50Restore(markAt, now, stillDropped, minuteOfDay)
        val gate = when {
            markAt < 0L || markAt > now || now - markAt > SET50_RESTORE_MAX_MS -> "saved timestamp outside restore window"
            !stillDropped -> "running profile does not match reduced role"
            decision == Set50Restore.KeepLow -> "overnight Low window"
            inStore(saved) -> "saved profile available"
            else -> "saved profile unavailable, checking current Standard"
        }
        aapsLogger.debug(LTag.APS, "Set50 restore | saved=$saved | decision=$decision | gate=$gate")
        return when (decision) {
            Set50Restore.KeepLow  -> null
            Set50Restore.None     -> null.also { clear() }
            // The exact profile saved when Set50 fired; the live Standard role only when nothing was saved or it is no
            // longer in the store (2026-12-25, per explicit request - see set50ResumeName).
            Set50Restore.Standard -> {
                val liveStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim().takeIf(inStore)
                set50ResumeName(liveStandard, saved.takeIf(inStore)).also { clear() }
            }
        }
    }

    private suspend fun restorationProfileName(): String {
        val running = roleRunningName()
        val role = configuredProfileRole(running, standardLadderNames(), lowLadderNames()) ?: return running
        val name = preferences.get(if (role.low) StringKey.ApsAutoIsfLowProfileName else StringKey.ApsAutoIsfStandardProfileName).trim()
        return name.takeIf { it.isNotBlank() && profileRepository.profile.value?.getSpecificProfile(it) != null } ?: running
    }

    private suspend fun profileSwitchAudit(note: String, target: String, percent: Int): String {
        val previous = profileFunction.getOriginalProfileName()
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value
        val oldPercent = running?.originalPercentage?.let { "$it%" } ?: "unknown"
        val standard = standardLadderNames()
        val low = lowLadderNames()
        val before = sharedRoleLadderIndex(
            preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim(),
            preferences.get(StringKey.ApsAutoIsfLowProfileName).trim(), standard, low,
        )
        val next = target.ifBlank { previous }
        val role = configuredProfileRole(next, standard, low)
        val expected = role?.index?.takeUnless { next.isNotBlank() && next in steroidLadderNames() } ?: before
        return "$note | profile=$previous ($oldPercent) -> $next ($percent%) | shared tier=${'A' + before} -> ${'A' + expected} (requested)"
    }

    private suspend fun writeNamedPercent(
        now: Long, name: String, percent: Int, minutes: Int, note: String, reassertSame: Boolean = false,
        endsReduction: Boolean = false
    ): Boolean {
        val trimmed = name.trim()
        if (percent == 100 && minutes == 0 && !reassertSame && runsPermanentlyAt100(trimmed)) return true
        // Starting a reduction is allowed; changing the profile under one that already runs is not (see reductionHolds)
        if (percent == 100 && reductionHolds(endsReduction, note)) return false
        val values = listOf(ValueWithUnit.Percent(percent), ValueWithUnit.Minute(minutes))
        if (trimmed.isBlank()) {
            val wroteRunning = profileFunction.createProfileSwitch(
                durationInMinutes = minutes,
                percentage = percent,
                timeShiftInHours = 0,
                action = Action.PROFILE_SWITCH,
                source = Sources.Automation,
                note = profileSwitchAudit(note, trimmed, percent),
                listValues = values,
            ) != null
            if (wroteRunning && endsReduction && percent == 100) restoreReductionKnobs(note)
            return wroteRunning
        }
        val iCfg = profileFunction.getRunningOrRequestedICfg() ?: return false
        val profileStore = profileRepository.profile.value ?: return false
        if (profileStore.getSpecificProfile(trimmed) == null) return false
        val wrote = profileFunction.createProfileSwitch(
            profileStore = profileStore,
            profileName = trimmed,
            durationInMinutes = minutes,
            percentage = percent,
            timeShiftInHours = 0,
            timestamp = now,
            action = Action.PROFILE_SWITCH,
            source = Sources.Automation,
            note = profileSwitchAudit(note, trimmed, percent),
            listValues = listOf(ValueWithUnit.SimpleString(trimmed)) + values,
            iCfg = iCfg,
        ) != null
        if (wrote && endsReduction && percent == 100) restoreReductionKnobs(note)
        return wrote
    }

    /**
     * 2026-12-26, per explicit request: the knobs a reduction lowered come back with it. Set50 lowers three things in one go -
     * the profile to 50%, the acceleration weight to 0.07 and iobTH to 50% - and only the profile was ever put back. On 26
     * December on v3 the acceleration weight still read 0.07 at 03:27, four hours after the Set50 at 23:11.
     *
     * Both are only ever raised here, so a guard that owns a tighter value keeps it. Overnight NightIobCeiling lowers iobTH
     * again on the next cycle, which is its job and the reason the night of 6-7 August 2026 is not repeated; this restore is
     * what makes the value right once that ceiling is out of the way.
     */
    private fun restoreReductionKnobs(note: String) {
        val baselineAcce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal)
        if (preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight) < baselineAcce) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, baselineAcce)
            aapsLogger.info(LTag.APS, "$note: acceleration weight back to its baseline ${decimals(baselineAcce, 2)}")
        }
        if (preferences.get(IntKey.ApsAutoIsfIobThPercent) < REDUCTION_IOB_TH_RESTORE) {
            raiseIobTh(REDUCTION_IOB_TH_RESTORE)
            aapsLogger.info(LTag.APS, "$note: iobTH back to $REDUCTION_IOB_TH_RESTORE%")
        }
    }

    /**
     * The profile a timed percent goes on when the caller names none: see [percentProfileName] for why it is the asked-for switch
     * and not the effective one. Reading the asked-for name also keeps a boost from writing over a switch another rule made in the
     * same cycle, which is the 25 December incident.
     *
     * 2026-12-30, per explicit request: a name this plugin wrote itself comes first, while it is fresh. The asked-for name
     * is read from the database, which has not caught up with a switch written microseconds earlier in the same cycle, so
     * it can still name the profile being replaced. See [PENDING_PROFILE_WRITE_MS] for the incident.
     */
    private suspend fun requestedProfileName(): String =
        lastWrittenProfileName?.takeIf { dateUtil.now() - lastWrittenProfileAt < PENDING_PROFILE_WRITE_MS }
            ?: percentProfileName(profileFunction.getRequestedProfile()?.profileName, profileFunction.getOriginalProfileName())

    /**
     * A boost (any percent but 100) goes on the asked-for profile, through [writeNamedPercent]. A write back to 100% keeps the
     * path it always had: writeNamedPercent refuses a 100% write while a reduction runs, and these callers end a target, not a
     * reduction, so routing them through it would stop writes that work today.
     */
    private suspend fun writeProfilePercent(percent: Int, minutes: Int, note: String): Boolean =
        if (percent != 100) writeNamedPercent(dateUtil.now(), requestedProfileName(), percent, minutes, note)
        else if (minutes == 0 && runsPermanentlyAt100("")) true
        else profileFunction.createProfileSwitch(
            durationInMinutes = minutes,
            percentage = percent,
            timeShiftInHours = 0,
            action = Action.PROFILE_SWITCH,
            source = Sources.Automation,
            note = profileSwitchAudit(note, "", percent),
            listValues = listOf(ValueWithUnit.Percent(percent), ValueWithUnit.Minute(minutes)),
        ) != null

    // High6PP raises the profile to 120% for 5 minutes. High6PPoff puts it back on Standard at 100%.
    // HighOldPod, on a fresh or stale pod, sets 5.0 mmol for 5 minutes and 110% for 5 minutes.
    private suspend fun applyHigh6(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        shortDelta: Double,
        longDelta: Double,
        profilePercent: Int,
        cob: Double,
        statesOn: Boolean,
    ) {
        val store = states()
        val tt = persistenceLayer.getTemporaryTargetActiveAt(now)
        val cannula = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)
        val cannulaHours = if (cannula == null) null else (now - cannula.timestamp) / 3_600_000.0
        if (high6ppOffShouldFire(
                ready = runMarks.ready(RunMark.HIGH_6_PP_OFF, 5, now),
                profilePercent = profilePercent,
                minuteOfDay = minuteOfDay,
                bg = bg,
                delta = delta,
                ttActive = tt != null,
            )
        ) {
            switchToStandardAtSharedTier(now, automation = "High6PPoff")
            runMarks.mark(RunMark.HIGH_6_PP_OFF, now)
            sendAutoSms("High6PPoff Acce", noteTag = true)
            carePortalNote("off120", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "High6PPoff -> standard at 100%")
            return
        }
        if (high6ppShouldFire(
                ready = runMarks.ready(RunMark.HIGH_6_PP, 30, now),
                profilePercent = profilePercent,
                minuteOfDay = minuteOfDay,
                libreOver12Recent = libreRawOver12Within(now, 48),
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
                longDelta = longDelta,
                ttLowMgdl = tt?.lowTarget,
                cob = cob,
            )
        ) {
            val switched = profileFunction.createProfileSwitch(
                durationInMinutes = 5,
                percentage = 120,
                timeShiftInHours = 0,
                action = Action.PROFILE_SWITCH,
                source = Sources.Automation,
                note = "AutoISF: High6PP 120%",
                listValues = listOf(ValueWithUnit.Percent(120), ValueWithUnit.Minute(5)),
            ) != null
            if (switched) {
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
                runMarks.mark(RunMark.HIGH_6_PP, now)
                sendAutoSms("High6PP Acce", noteTag = true)
                carePortalNote("P120", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "High6PP 120% for 5 min")
            }
            return
        }
        if (!highOldPodShouldFire(
                ready = runMarks.ready(RunMark.HIGH_OLD_POD, 5, now),
                profilePercent = profilePercent,
                ttActive = tt != null,
                noMjRemains = statesOn && store.inState("MJ", "NOMJremains"),
                bg = bg,
                delta = delta,
                shortDelta = shortDelta,
                longDelta = longDelta,
                minutesSinceBolus = minutesSinceLastMealEvent(now),
                cannulaHours = cannulaHours,
            )
        ) return
        startBrakeTarget(now, 90.1, "AutoISF: HighOldPod 5.0", 5)
        if (steroidManaged()) {
            if (requestHighOldPodSteroidIncrease(now)) {
                preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
            }
            runMarks.mark(RunMark.HIGH_OLD_POD, now)
            return
        }
        val standardName = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val switched = if (standardName.isBlank()) {
            profileFunction.createProfileSwitch(
                durationInMinutes = 5,
                percentage = 110,
                timeShiftInHours = 0,
                action = Action.PROFILE_SWITCH,
                source = Sources.Automation,
                note = "AutoISF: HighOldPod 110%",
                listValues = listOf(ValueWithUnit.Percent(110), ValueWithUnit.Minute(5)),
            ) != null
        } else {
            val iCfg = profileFunction.getRunningOrRequestedICfg()
            val profileStore = profileRepository.profile.value
            if (iCfg == null || profileStore?.getSpecificProfile(standardName) == null) false
            else profileFunction.createProfileSwitch(
                profileStore = profileStore,
                profileName = standardName,
                durationInMinutes = 5,
                percentage = 110,
                timeShiftInHours = 0,
                timestamp = now,
                action = Action.PROFILE_SWITCH,
                source = Sources.Automation,
                note = "AutoISF: HighOldPod 110%",
                listValues = listOf(
                    ValueWithUnit.SimpleString(standardName),
                    ValueWithUnit.Percent(110),
                    ValueWithUnit.Minute(5),
                ),
                iCfg = iCfg,
            ) != null
        }
        if (!switched) {
            aapsLogger.debug(LTag.APS, "HighOldPod did not write a profile switch")
            return
        }
        preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))
        preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
        runMarks.mark(RunMark.HIGH_OLD_POD, now)
        aapsLogger.debug(LTag.APS, "HighOldPod 5.0 mmol and 110% for 5 min")
    }

    private suspend fun libreRawOver12Within(now: Long, hours: Int): Boolean {
        val from = now - hours * 3_600_000L
        val limit = 12.0 * 18.0
        return persistenceLayer.getBgReadingsDataFromTimeToTime(from, now, ascending = false)
            .any { (it.noise ?: 0.0) > limit }
    }

    /**
     * Writes a target, unless another one is already running. Returns true when it really wrote one (2026-12-17, per explicit
     * request, same as 3426): a caller that writes a note has to say whether its target was set, not only that it tried.
     */
    private suspend fun startBrakeTarget(now: Long, targetMgdl: Double, note: String, minutes: Int = 2): Boolean {
        if (persistenceLayer.getTemporaryTargetActiveAt(now) != null) return false
        persistenceLayer.insertAndCancelCurrentTemporaryTarget(
            temporaryTarget = TT(
                timestamp = now,
                duration = T.mins(minutes.toLong()).msecs(),
                reason = TT.Reason.AUTOMATION,
                lowTarget = targetMgdl,
                highTarget = targetMgdl
            ),
            action = Action.TT,
            source = Sources.Automation,
            note = note,
            listValues = listOf(
                ValueWithUnit.TETTReason(TT.Reason.AUTOMATION),
                ValueWithUnit.Mgdl(targetMgdl),
                ValueWithUnit.Minute(minutes)
            )
        )
        return true
    }

    // Align Low Current and Standard Current to the letter already in force, then switch to that Standard name.
    // A band change nudges the SMB baseline by 0.01 and the mild ratio by 0.25. B and C share one band.
    // 2026-11-27, per explicit request (same as 3426): the automatic Low/Standard switches leave an active Steroid profile
    // alone. [evenOnSteroid] is for the deliberate ones: StepsSteroidsOff (it ends steroids), the MJ buttons and the Standard/Low codes.
    // 2026-12-25, per explicit request: it now reports whether the switch was allowed to go ahead, so a caller can tell that it
    // refused. `basalUpMorningShouldFire`'s caller wrote its note and burnt its four hour mark on a morning with no switch at all.
    private suspend fun switchToStandardAtSharedTier(now: Long, minutes: Int = 0, evenOnSteroid: Boolean = false, automation: String): Boolean {
        if (!evenOnSteroid && steroidManaged()) {
            aapsLogger.debug(LTag.APS, "switchToStandardAtSharedTier: Steroid profile ${profileFunction.getOriginalProfileName()} runs - left as it is")
            return false
        }
        return switchToRoleAtSharedTier(now, toLow = false, note = "AutoISF: $automation", minutes = minutes)
    }

    // Same letter alignment, then switch the running profile to the Low name.
    private suspend fun switchToLowAtSharedTier(now: Long, note: String, minutes: Int = 0, evenOnSteroid: Boolean = false) {
        if (!evenOnSteroid && steroidManaged()) {
            aapsLogger.debug(LTag.APS, "switchToLowAtSharedTier ($note): Steroid profile ${profileFunction.getOriginalProfileName()} runs - left as it is")
            return
        }
        switchToRoleAtSharedTier(now, toLow = true, note = note, minutes = minutes)
    }

    /**
     * Steroid100 is the baseline of an active steroid course and also the QuickLaunch turn-off target.
     * The explicit Steroids state distinguishes those two uses of that profile.
     */
    private suspend fun steroidTierProfileRunning(): Boolean = steroidTierProfileCheck().also { steroidProfileRunningNow = it }

    /** The running Steroid tier's IobTH (110 75, 130 78, 150 81, 190 84, 250 88), null when no Steroid profile runs (2026-11-27). */
    private suspend fun steroidTierIobTh(): Int? {
        if (!steroidManaged()) return null
        val running = profileFunction.getOriginalProfileName().trim()
        return listOf(
            StringKey.ApsAutoIsfSteroid110ProfileName to 75, StringKey.ApsAutoIsfSteroid130ProfileName to 78,
            StringKey.ApsAutoIsfSteroid150ProfileName to 81, StringKey.ApsAutoIsfSteroid190ProfileName to 84,
            StringKey.ApsAutoIsfSteroid250ProfileName to 88
        ).firstOrNull { preferences.get(it.first).trim() == running }?.second
    }

    /** The last [steroidTierProfileRunning] answer, for [keepSteroidsOff], which is called where the profile cannot be read. Each loop
     *  refreshes it ([updateHp1AndStepBrakes]). */
    @Volatile private var steroidProfileRunningNow = false

    private suspend fun requestHighOldPodSteroidIncrease(now: Long): Boolean {
        val lastIncrease = preferences.get(LongNonKey.ApsAutoIsfHighOldPodSteroidIncreaseAt)
        if (lastIncrease != 0L && now - lastIncrease < 3 * 3_600_000L) return false
        if (timedSwitchRuns()) return false

        val running = profileFunction.getOriginalProfileName().trim()
        val ladder = steroidLadderNames()
        val tier = ladder.indexOf(running)
        if (running.isBlank() || tier < 0) return false
        val target = ladder.getOrNull(tier + 1)?.takeIf { it.isNotBlank() && it != running } ?: return false
        if (!writeNamedPercent(now, target, 100, 0, "AutoISF: HighOldPod steroid tier increase")) return false

        preferences.put(LongNonKey.ApsAutoIsfHighOldPodSteroidIncreaseAt, now)
        carePortalNote("StUp1")
        aapsLogger.debug(LTag.APS, "HighOldPod steroid tier increase requested: $running -> $target")
        return true
    }

    /** The Steroid tier profiles A-G in order: Steroid 100, 110, 130, 150, 190, 250, 300 (2026-11-29). */
    private fun steroidLadderNames(): List<String> = listOf(
        StringKey.ApsAutoIsfSteroid100ProfileName, StringKey.ApsAutoIsfSteroid110ProfileName, StringKey.ApsAutoIsfSteroid130ProfileName,
        StringKey.ApsAutoIsfSteroid150ProfileName, StringKey.ApsAutoIsfSteroid190ProfileName, StringKey.ApsAutoIsfSteroid250ProfileName,
        StringKey.ApsAutoIsfSteroid300ProfileName
    ).map { preferences.get(it).trim() }

    /**
     * Steroid two-tier drop (2026-11-29, per explicit request): when a Tier A reset fires while a Steroid 110-300 profile runs, switch
     * to the Steroid profile two tiers lower at 100% (e.g. Steroid190 -> Steroid130) and save the one that ran, for the Usual2
     * conditions to put back. Once per pending drop, and not within 3 h of the previous drop. True when the switch was written.
     */
    private suspend fun dropSteroidTwoTiers(now: Long, reason: String): Boolean {
        if (!steroidManaged()) return false
        if (preferences.get(StringNonKey.ApsAutoIsfSteroidDropResumeProfile).isNotBlank()) return false
        if (now - preferences.get(LongNonKey.ApsAutoIsfSteroidDropAt) < STEROID_DROP_REPEAT_MS) return false
        val running = profileFunction.getOriginalProfileName().trim()
        val ladder = steroidLadderNames()
        val set50Resume = set50SteroidResume(
            saved = preferences.get(StringNonKey.ApsAutoIsfSet50ResumeProfile),
            running = running,
            ladder = ladder,
            markAt = preferences.get(LongNonKey.ApsAutoIsfSet50FromStandardAt),
            now = now
        )
        if (set50Resume != null) {
            aapsLogger.debug(LTag.APS, "StDrop2 skipped: Set50 already reduced $set50Resume to $running")
            return false
        }
        val lower = steroidTwoTiersDown(running, ladder) ?: return false
        if (profileRepository.profile.value?.getSpecificProfile(lower) == null) return false
        if (!writeNamedPercent(now, lower, 100, 0, "AutoISF: StDrop2 ($reason)", reassertSame = true, endsReduction = true)) return false
        preferences.put(StringNonKey.ApsAutoIsfSteroidDropResumeProfile, running)
        preferences.put(StringNonKey.ApsAutoIsfSteroidDropProfile, lower)
        preferences.put(LongNonKey.ApsAutoIsfSteroidDropAt, now)
        sendAutoSms("SteroidDrop2 ($reason): $running -> $lower", noteTag = true)
        carePortalNote("StDrop2", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Steroid two-tier drop $running -> $lower ($reason)")
        return true
    }

    /** The Steroid tier profile saved by a Set50 that still waits to come back (see [set50SteroidResume]), or null. */
    private suspend fun pendingSet50Steroid(now: Long): String? {
        val saved = set50SteroidResume(
            saved = preferences.get(StringNonKey.ApsAutoIsfSet50ResumeProfile),
            running = profileFunction.getOriginalProfileName(),
            ladder = steroidLadderNames(),
            markAt = preferences.get(LongNonKey.ApsAutoIsfSet50FromStandardAt),
            now = now
        ) ?: return null
        return saved.takeIf { profileRepository.profile.value?.getSpecificProfile(it) != null }
    }

    /** True while a switch with a length runs, or a switch is still pending (see [steroidDropResumeName]). */
    private suspend fun timedSwitchRuns(): Boolean {
        if (profileFunction.isProfileChangePending()) return true
        // The length is the profile switch's: the running EPS has no duration since the 2026-12-11 merge (upstream 049adc86b5)
        return (persistenceLayer.getProfileSwitchActiveAt(dateUtil.now())?.duration ?: 0L) > 0L
    }

    private suspend fun steroidDropResumeName(next: String?): String? {
        val saved = preferences.get(StringNonKey.ApsAutoIsfSteroidDropResumeProfile).trim()
        if (saved.isBlank()) return null
        val dropped = preferences.get(StringNonKey.ApsAutoIsfSteroidDropProfile).trim()
        val target = next ?: profileFunction.getOriginalProfileName().trim()
        val age = dateUtil.now() - preferences.get(LongNonKey.ApsAutoIsfSteroidDropAt)
        val decision = when {
            age !in 0L..SET50_STEROID_RESUME_MAX_MS -> "expired, outside restore window"
            timedSwitchRuns() -> "deferred, timed switch or profile change pending"
            target != dropped -> "deferred, dropped profile no longer selected"
            profileRepository.profile.value?.getSpecificProfile(saved) == null -> "blocked, saved profile missing"
            else -> "selected, dropped profile matched"
        }
        aapsLogger.debug(LTag.APS, "Steroid restore | saved=$saved | candidate=$target | $decision")
        if (age !in 0L..SET50_STEROID_RESUME_MAX_MS) clearSteroidDropResume()
        return saved.takeIf { decision == "selected, dropped profile matched" }
    }

    private fun cancelPendingSteroidRestore() {
        val dropSaved = preferences.get(StringNonKey.ApsAutoIsfSteroidDropResumeProfile).trim()
        val set50Saved = preferences.get(StringNonKey.ApsAutoIsfSet50ResumeProfile).trim()
        val steroidSet50 = set50Saved.isNotEmpty() && set50Saved in steroidLadderNames()
        if (dropSaved.isNotEmpty()) clearSteroidDropResume()
        if (steroidSet50) {
            preferences.put(LongNonKey.ApsAutoIsfSet50FromStandardAt, 0L)
            preferences.put(StringNonKey.ApsAutoIsfSet50ResumeProfile, "")
        }
        if (dropSaved.isNotEmpty() || steroidSet50) {
            aapsLogger.debug(LTag.APS, "Steroid restore cancelled by Steroids Off")
        }
    }

    private fun clearSteroidDropResume() {
        preferences.put(StringNonKey.ApsAutoIsfSteroidDropResumeProfile, "")
        preferences.put(StringNonKey.ApsAutoIsfSteroidDropProfile, "")
    }

    // 2026-12-05, per explicit request: "Steroids use tier C". While Steroids are ON the steroid profile is Standard tier C (the
    // steroid buttons switch to it at once), and the usual tier rules run instead of the steroid automations. Steroids Off puts the
    // old tier C back.
    private fun steroidsUseTierC(): Boolean = preferences.get(BooleanKey.ApsAutoIsfSteroidsUseTierC)

    /** True when the steroid automations look after a running steroid profile: only without "Steroids use tier C". */
    private suspend fun steroidManaged(): Boolean = !steroidsUseTierC() && steroidTierProfileRunning()

    /** Puts [name] into Standard tier C and saves the old tier C once, for Steroids Off. Steroids ON turns the setting on. */
    private suspend fun steroidToTierC(name: String) {
        if (config.AAPSCLIENT) return
        preferences.put(BooleanKey.ApsAutoIsfSteroidsUseTierC, true)
        val steroid = name.trim()
        if (steroid.isBlank() || profileRepository.profile.value?.getSpecificProfile(steroid) == null) return
        val before = preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName).trim()
        if (before == steroid) return
        if (preferences.get(StringNonKey.ApsAutoIsfSteroidTierCSaved).isBlank()) preferences.put(StringNonKey.ApsAutoIsfSteroidTierCSaved, before)
        preferences.put(StringKey.ApsAutoIsfStandardTierCProfileName, steroid)
        sendAutoSms("Steroids: tier C $before -> $steroid", noteTag = true)
        carePortalNote("StTierC", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Steroids use tier C: tier C $before -> $steroid")
    }

    /**
     * Steroids Off: the profile goes to tier B (2026-12-05, per explicit request), Low tier B when a Low profile runs, else Standard
     * tier B. Then the saved tier C comes back. [always] true: the Steroids Off button, which goes to tier B even with no tier C saved.
     */
    private suspend fun restoreTierCAfterSteroids(now: Long, always: Boolean = false) {
        val saved = preferences.get(StringNonKey.ApsAutoIsfSteroidTierCSaved).trim()
        if (saved.isBlank() && !always) return
        val steroid = preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName).trim()
        val onLow = profileFunction.getOriginalProfileName().trim() in lowLadderNames()
        val tierB = (if (onLow) lowLadderNames() else standardLadderNames())[1]
        if (tierB.isNotBlank()) writeNamedPercent(now, tierB, 100, 0, "StOffTierB", reassertSame = true, endsReduction = true)
        if (saved.isNotBlank()) preferences.put(StringKey.ApsAutoIsfStandardTierCProfileName, saved)
        preferences.put(StringNonKey.ApsAutoIsfSteroidTierCSaved, "")
        sendAutoSms("Steroids Off: tier C $steroid -> $saved, profile $tierB", noteTag = true)
        carePortalNote("StTierCBack", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Steroids use tier C: tier C back $steroid -> $saved")
    }

    /**
     * Every loop: Steroids ON (any path) turns the setting on (2026-12-05, per explicit request). Tier C goes back when Steroids are
     * Off (any path, e.g. StepsSteroidsOff).
     */
    private suspend fun syncSteroidTierC() {
        if (config.AAPSCLIENT) return
        val statesOn = preferences.get(BooleanKey.AutomationStatesEnabled)
        if (statesOn && states().inState("Steroids", "SteroidsON")) {
            if (!steroidsUseTierC()) preferences.put(BooleanKey.ApsAutoIsfSteroidsUseTierC, true)
            return
        }
        if (preferences.get(StringNonKey.ApsAutoIsfSteroidTierCSaved).isNotBlank()) restoreTierCAfterSteroids(dateUtil.now())
    }

    private suspend fun steroidTierProfileCheck(): Boolean {
        val running = profileFunction.getOriginalProfileName().trim()
        if (running.isBlank()) return false
        val ladder = steroidLadderNames()
        if (running in ladder.drop(1)) return true
        return running == ladder.first() && preferences.get(BooleanKey.AutomationStatesEnabled) &&
            states().inState("Steroids", "SteroidsON")
    }

    private suspend fun switchToRoleAtSharedTier(now: Long, toLow: Boolean, note: String, minutes: Int = 0): Boolean {
        if (reductionHolds(false, note)) return false
        val lowRungs = lowLadderNames()
        val standardRungs = standardLadderNames()
        val lowCurrent = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val standardCurrent = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val running = profileFunction.getOriginalProfileName()
        val index = sourceRoleRung(standardCurrent, lowCurrent, roleRunningName(running), standardRungs, lowRungs)
        if (index < 0) return false
        val (newLow, newStandard) = sharedRungNames(index, lowRungs, standardRungs, lowCurrent,
            preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim(), standardCurrent) ?: return false
        val store = profileRepository.profile.value ?: return false
        if (store.getSpecificProfile(newLow) == null || store.getSpecificProfile(newStandard) == null) return false
        val target = if (toLow) newLow else newStandard
        // The same base name may still be at 50/120% or have a pending expiry; those still switch. When it already runs permanently at
        // 100% it switches only if the role names change, since the effective-profile event writes them (2026-11-22).
        val switched = switchToStandardFor(target, minutes, now, note, reassertSame = newLow != lowCurrent || newStandard != standardCurrent)
        // 2026-12-15: a switch to MJ's Standard tier A profile goes back to the usual one when MJ ends in the day (see mjEndedSwitchBack)
        if (switched && !toLow && index == 0 && minutes == 0 && mjTierLimitOn())
            preferences.put(LongNonKey.ApsAutoIsfMjStandardSwitchAt, now)
        return switched
    }

    /**
     * 2026-12-15, per explicit request (same as 3426): MJ ended outside the night ([isMjNight]). If the running profile is still the
     * one a Standard switch put on while MJ was on (MJ's Standard tier A, the Low tier C profile), Standard tier A is put back and the
     * running profile switches to it, with no end time. Call it right after MJ is set to NOMJremains.
     */
    private suspend fun mjEndedSwitchBack(now: Long, minuteOfDay: Int, automation: String) {
        val switchAt = preferences.get(LongNonKey.ApsAutoIsfMjStandardSwitchAt)
        preferences.put(LongNonKey.ApsAutoIsfMjStandardSwitchAt, 0L)
        if (switchAt <= 0L || isMjNight(minuteOfDay)) return
        val mjTierA = preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim()
        val running = persistenceLayer.getProfileSwitchActiveAt(now) ?: return
        if (running.profileName != mjTierA || abs(running.timestamp - switchAt) > 60_000L) return
        applyMjStandardTierA()   // MJ is off now: Standard tier A goes back to the usual profile
        if (preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim() == mjTierA) return
        if (switchToRoleAtSharedTier(now, toLow = false, note = "AutoISF: $automation back to Standard tier A"))
            aapsLogger.info(LTag.APS, "$automation: back to Standard tier A")
    }

    /** The lowest BG of the last [minutes], or null when there are no readings. */
    private suspend fun lowBgMgdlWithin(now: Long, minutes: Int): Double? =
        persistenceLayer.getBgReadingsDataFromTimeToTime(now - minutes * 60_000L, now, ascending = false).minOfOrNull { it.value }

    // Standard and Low role writes stay on Steroids Off. This does not turn steroids on.
    // 2026-11-27, per explicit request (same as 3426): except while a Steroid profile runs - the roles are still written, the state stays ON.
    private fun keepSteroidsOff() {
        // 2026-12-05: with "Steroids use tier C" only the steroid buttons and Steroids Off change the state
        if (steroidProfileRunningNow || steroidsUseTierC()) return
        if (!preferences.get(BooleanKey.AutomationStatesEnabled)) return
        val store = states()
        if (store.hasStateValues("Steroids") && !store.inState("Steroids", "Steroids Off")) {
            store.setState("Steroids", "Steroids Off")
        }
    }

    /**
     * The running profile and its tier for the loop row and the "ProfTier:" reason line (2026-12-06, per explicit request),
     * e.g. "Standard 2 · tAS" or "Standard 2(50%) · tCL". Same tier rules as the overview's tier chip: tAS..tCL for a tier
     * role (both when in two), St100..St300 for a steroid role, S or L for the Standard or Low role, else the tier of the
     * current Standard (or Low) role as tA / tB / tC. Names match without end spaces or capitals.
     */
    private suspend fun profileTierText(): String {
        val original = profileFunction.getOriginalProfileName().trim()
        if (original.isEmpty()) return ""
        val shown = profileFunction.getProfileName().trim().ifEmpty { original }
        fun norm(name: String) = name.trim().lowercase()
        val running = norm(original)
        val tierRoles = listOf(
            "tAS" to StringKey.ApsAutoIsfStandardTierAProfileName, "tBS" to StringKey.ApsAutoIsfStandardTierBProfileName,
            "tCS" to StringKey.ApsAutoIsfStandardTierCProfileName, "tAL" to StringKey.ApsAutoIsfLowTierAProfileName,
            "tBL" to StringKey.ApsAutoIsfLowTierBProfileName, "tCL" to StringKey.ApsAutoIsfLowTierCProfileName,
        )
        val steroidRoles = listOf(
            "St100" to StringKey.ApsAutoIsfSteroid100ProfileName, "St110" to StringKey.ApsAutoIsfSteroid110ProfileName,
            "St130" to StringKey.ApsAutoIsfSteroid130ProfileName, "St150" to StringKey.ApsAutoIsfSteroid150ProfileName,
            "St190" to StringKey.ApsAutoIsfSteroid190ProfileName, "St250" to StringKey.ApsAutoIsfSteroid250ProfileName,
            "St300" to StringKey.ApsAutoIsfSteroid300ProfileName,
        )
        fun matches(key: StringKey) = norm(preferences.get(key)).let { it.isNotEmpty() && it == running }
        fun tierOf(roleKey: StringKey): String? {
            val name = norm(preferences.get(roleKey))
            if (name.isEmpty()) return null
            return tierRoles.firstOrNull { norm(preferences.get(it.second)) == name }?.first?.take(2)
        }
        val tier = tierRoles.filter { matches(it.second) }.map { it.first }.joinToString("·").ifEmpty {
            steroidRoles.firstOrNull { matches(it.second) }?.first
                ?: (if (matches(StringKey.ApsAutoIsfStandardProfileName)) "S" else null)
                ?: (if (matches(StringKey.ApsAutoIsfLowProfileName)) "L" else null)
                ?: tierOf(StringKey.ApsAutoIsfStandardProfileName) ?: tierOf(StringKey.ApsAutoIsfLowProfileName) ?: ""
        }
        // The reason line ends at " ;", so the text itself must not hold one
        val text = (if (tier.isEmpty()) shown else "$shown · $tier").take(60)
        val hold = roleHoldText(standingRoleHolds()) { dateUtil.timeString(it) }
        return (if (hold.isEmpty()) text else "$text $hold").replace(";", ",")
    }

    override suspend fun roleReversionText(): String =
        if (config.AAPSCLIENT) "" else roleHoldText(standingRoleHolds()) { dateUtil.timeString(it) }

    /**
     * The rules holding the role tier away from the rung it was on, for the "ProfTier:" line and so the press-and-hold
     * pill can show it (2026-12-25, per explicit request). Before this there was nowhere at all to see what the loop
     * would give back, or which rule was holding it.
     *
     * The steroid slot is left out, because it saves a steroid profile and not a tier rung, so a tier letter for it
     * would be a guess. A standing reduction is left out too: the overview's tier chip already answers that one, and it
     * is a different question (what 100% of the running profile would be, not where a rule will put the roles back).
     *
     * An active escalation whose saved rung does not read as a number counts as tier A, the same safe read
     * `revertStuckHighTierC` takes: tier A asks for less insulin than tier B.
     */
    private suspend fun standingRoleHolds(): List<RoleHold> {
        val now = dateUtil.now()
        fun rung(text: String, fallback: Int) = text.trim().toIntOrNull()?.takeIf { it in 0..2 } ?: fallback
        val nightUntil = preferences.get(LongNonKey.ApsAutoIsfNightFloorUntil)
        val nightFrom = preferences.get(StringNonKey.ApsAutoIsfNightFloorFrom).trim()
        // A running reduction parks the whole ladder (see reductionHolds), so the rung it holds is the live one and the
        // clock is the reduction's own end. The pill's tier letter describes the profile on top, this the ladder under it.
        val reduction = persistenceLayer.getProfileSwitchActiveAt(now)?.takeIf { it.isValid && it.percentage != 100 }
        return listOf(
            RoleHold(
                ROLE_HOLD_REDUCTION,
                if (reduction == null) -1 else sharedRoleLadderIndex(
                    preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim(),
                    preferences.get(StringKey.ApsAutoIsfLowProfileName).trim(),
                    standardLadderNames(), lowLadderNames()
                ),
                untilMs = reduction?.let { if (it.duration > 0L) it.timestamp + it.duration else 0L } ?: 0L
            ),
            RoleHold(
                ROLE_HOLD_STUCK_HIGH,
                if (preferences.get(BooleanNonKey.ApsAutoIsfStuckHighTierCActive))
                    rung(preferences.get(StringNonKey.ApsAutoIsfStuckHighPrevRung), 0) else -1
            ),
            RoleHold(
                ROLE_HOLD_DAY_FLOOR,
                if (preferences.get(BooleanNonKey.ApsAutoIsfDayTierBFloorActive))
                    rung(preferences.get(StringNonKey.ApsAutoIsfDayTierBFloorPrevRung), 0) else -1
            ),
            // The night low floor saves the name it left, not a rung, and its switch is a timed one: once that has run
            // out it is holding nothing, whatever the saved name still says.
            RoleHold(
                ROLE_HOLD_NIGHT_FLOOR,
                if (nightUntil > now) configuredProfileRole(nightFrom, standardLadderNames(), lowLadderNames())?.index ?: -1 else -1,
                untilMs = nightUntil
            ),
            RoleHold(ROLE_HOLD_ACTIVITY, rung(preferences.get(StringNonKey.ApsAutoIsfActivityPrevRung), -1))
        )
    }

    private fun lowLadderNames(): List<String> = listOf(
        preferences.get(StringKey.ApsAutoIsfLowTierAProfileName).trim(),
        preferences.get(StringKey.ApsAutoIsfLowTierBProfileName).trim(),
        preferences.get(StringKey.ApsAutoIsfLowTierCProfileName).trim(),
    )

    private fun standardLadderNames(): List<String> = listOf(
        preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim(),
        preferences.get(StringKey.ApsAutoIsfStandardTierBProfileName).trim(),
        preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName).trim(),
    )

    // 2026-11-25, per explicit request (same as 3426): any Activity-reason temp target, glucose at or under 8.5 mmol/L,
    // moves to Tier A Low at 100% with no end time (it used to set the current profile to 50% for 180 minutes). The roles
    // in force before are saved and ActivityOff puts them back. Once per activity session. The acceleration weight is left alone.
    private suspend fun applyActivityProf50(
        now: Long,
        profilePercent: Int,
        profileIsBolus: Boolean,
        tt: TT?,
        bg: Double,
    ) {
        if (!activityProf50ShouldFire(
                ready = runMarks.ready(RunMark.ACTIVITY_PROF_50, 5, now),
                profilePercent = profilePercent,
                profileIsBolus = profileIsBolus,
                dropActive = preferences.get(StringNonKey.ApsAutoIsfActivityPrevRung).isNotBlank(),
                activityTt = tt != null && tt.reason == TT.Reason.ACTIVITY && !isCodedControlTt(tt) && tt.timestamp != acLoaHeldForTtTs,
                bg = bg,
            )
        ) return
        // 2026-11-28, per explicit request (same as 3426): no Tier A Low drop while a Steroid profile runs (ActivityOff would end on Standard)
        if (steroidManaged()) return
        val prevStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val prevLow = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        val lowA = preferences.get(StringKey.ApsAutoIsfLowTierAProfileName).trim().ifBlank { prevLow }
        if (prevStandard.isBlank() || lowA.isBlank()) return
        // The effective-profile event moves both roles to Tier A, as for any role switch.
        if (!switchToStandardFor(lowA, 0, now, "AutoISF: activity Tier A Low", reassertSame = true)) {
            aapsLogger.debug(LTag.APS, "Activity Tier A Low did not write a switch")
            return
        }
        // The rung, not the names (2026-12-24, per explicit request): activity off looks the names up again from the coded
        // profile settings, so re-picking one cannot leave it pointing at a profile you have replaced.
        val previousRung = sharedRoleLadderIndex(prevStandard, prevLow, standardLadderNames(), lowLadderNames()).coerceAtLeast(0)
        preferences.put(StringNonKey.ApsAutoIsfActivityPrevRung, previousRung.toString())
        preferences.put(StringNonKey.ApsAutoIsfActivityPrevLowRole, "")
        runMarks.mark(RunMark.ACTIVITY_PROF_50, now)
        sendAutoSms("ActivityLowA: Activity TT ${decimals((tt?.lowTarget ?: 0.0) / 18.0182, 1)}, BG ${decimals(bg / 18.0182, 1)} -> $lowA (Tier A Low) Acce", noteTag = true)
        carePortalNote("AcLoA", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Activity -> Tier A Low $lowA, saved Standard=$prevStandard Low=$prevLow")
    }

    // Ends ActivityProf50's Tier A Low drop (2026-11-25, same as 3426): puts back the saved roles and switches to the saved
    // Standard at 100% with no end time. Waits while a 50% profile runs. No longer cancels the Activity temp target
    // (ActTtHighPause handles BG over 10.0). Puts the IOB threshold back to 70 only when 70 is not above the saved baseline.
    private suspend fun applyActivityOff(
        now: Long,
        profilePercent: Int,
        tt: TT?,
        bg: Double,
        delta: Double,
    ) {
        // Blank still means no drop is running. A stored value that is not a number comes from a build that kept names
        // here, and reads as tier A. An empty rung name falls through to switchToRoleAtSharedTier below, as a missing
        // profile always did, so a drop can never get stuck on with no way back.
        val savedRungText = preferences.get(StringNonKey.ApsAutoIsfActivityPrevRung).trim()
        if (!runMarks.ready(RunMark.ACTIVITY_OFF, 5, now) || savedRungText.isBlank() || profilePercent != 100) return
        val savedRung = savedRungText.toIntOrNull()?.coerceIn(0, 2) ?: 0
        val prevStandard = standardLadderNames().getOrNull(savedRung).orEmpty().trim()
        val cannula = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)
        val cannulaHours = if (cannula == null) 0.0 else (now - cannula.timestamp) / 3_600_000.0
        if (!activityOffShouldFire(
                ready = true,
                dropActive = true,
                profilePercent = profilePercent,
                activityTt = tt != null && tt.reason == TT.Reason.ACTIVITY,
                ttRunning = tt != null,
                bg = bg,
                delta = delta,
                cannulaHours = cannulaHours,
                lastBolusMinutes = minutesSinceLastMealEvent(now),
                // A delayed bolus waiting (DelayedBolus, since 2026-11-14): its bolus is not a sign of recovery
                delayedBolusPending = preferences.get(LongNonKey.WizardDelayedBolusPendingUntil) > now,
                highFastRise = highFastRiseNow,
            )
        ) return
        // A high fast rise ended it: no new drop under this same Activity TT
        if (highFastRiseNow && tt != null && tt.reason == TT.Reason.ACTIVITY) acLoaHeldForTtTs = tt.timestamp
        val prevLow = lowLadderNames().getOrNull(savedRung).orEmpty().trim()
        val store = profileRepository.profile.value
        // 2026-11-28, per explicit request (same as 3426): the roles go back, a running Steroid profile stays
        val steroidRunning = steroidManaged()
        val restored = if (store?.getSpecificProfile(prevStandard) != null) {
            if (prevLow.isNotBlank() && store.getSpecificProfile(prevLow) != null) preferences.put(StringKey.ApsAutoIsfLowProfileName, prevLow)
            preferences.put(StringKey.ApsAutoIsfStandardProfileName, prevStandard)
            steroidRunning || switchToStandardFor(prevStandard, 0, now, "AutoISF: activity off", reassertSame = true)
        } else steroidRunning || switchToRoleAtSharedTier(now, toLow = false, note = "AutoISF: activity off")
        if (!restored) return
        preferences.put(StringNonKey.ApsAutoIsfActivityPrevRung, "")
        preferences.put(StringNonKey.ApsAutoIsfActivityPrevLowRole, "")
        val iobBaseline = preferences.get(IntKey.ApsAutoIsfIobThPercentNormal)
        if (70 <= iobBaseline) raiseIobTh(70)
        else aapsLogger.debug(LTag.APS, "Activity off left the IOB threshold alone, 70 is above the baseline")
        runMarks.mark(RunMark.ACTIVITY_OFF, now)
        sendAutoSms("Activity 70_0.70 0.35 Acce${if (highFastRiseNow) " (fast rise BG ${decimals(bg / 18.0182, 1)})" else ""}", noteTag = true)
        carePortalNote("ActOff", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Activity off -> Standard at 100%")
    }

    // Switches to [profileName] at 100% for [minutes]. A zero duration has no end time. Returns false when the name is missing.
    // [reassertSame] true: switch even when it already runs permanently at 100% (the roles follow the effective-profile event).
    /**
     * True while a profile switch at a percentage other than 100 runs, so no rule may change the profile and no rule may
     * move the role tier (2026-12-25, per explicit request). A reduction holds everything still until it ends.
     *
     * Upstream does not let a profile be set while a percentage is on, and neither should the rules here. Without this a
     * tier rule wrote its own switch at 100% straight over the reduction: on 24 December a Set50 at 23:17 was ended at
     * 23:19, two minutes in, by the batch step down. It also makes the reduction's restore safe, because nothing can have
     * moved the tier while it ran.
     *
     * [endsReduction] is for the switch that lifts the reduction itself (PP50.Off, Usual2, Skittles, the Set50 restore).
     * Everything else defaults to being held, so a rule left unmarked waits rather than cutting a reduction short.
     */
    private suspend fun reductionHolds(endsReduction: Boolean, note: String): Boolean {
        if (endsReduction) return false
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value ?: return false
        if (running.originalPercentage == 100) return false
        aapsLogger.info(LTag.APS, "${running.originalPercentage}% runs: no profile or tier change ($note)")
        return true
    }

    /** The profile name the last switch wrote, and when, see [PENDING_PROFILE_WRITE_MS]. */
    private var lastWrittenProfileName: String? = null
    private var lastWrittenProfileAt: Long = 0L

    private suspend fun switchToStandardFor(
        profileName: String, minutes: Int, now: Long, note: String = "AutoISF: high night", reassertSame: Boolean = false,
        endsReduction: Boolean = false
    ): Boolean {
        if (profileName.isBlank()) return false
        if (reductionHolds(endsReduction, note)) return false
        if (mjBlocksTierUp(profileName)) {
            aapsLogger.info(LTag.APS, "MJ ${states().getState("MJ")}: no switch up to tier B or C profile '$profileName' ($note)")
            return false
        }
        val iCfg = profileFunction.getRunningOrRequestedICfg() ?: return false
        val store = profileRepository.profile.value ?: return false
        if (store.getSpecificProfile(profileName) == null) return false
        if (minutes == 0 && !reassertSame && runsPermanentlyAt100(profileName)) return true
        val units = mutableListOf<ValueWithUnit>(
            ValueWithUnit.SimpleString(profileName),
            ValueWithUnit.Percent(100),
        )
        if (minutes > 0) units.add(ValueWithUnit.Minute(minutes))
        val written = profileFunction.createProfileSwitch(
            profileStore = store,
            profileName = profileName,
            durationInMinutes = minutes,
            percentage = 100,
            timeShiftInHours = 0,
            timestamp = now,
            action = Action.PROFILE_SWITCH,
            source = Sources.Automation,
            note = profileSwitchAudit(note, profileName, 100),
            listValues = units,
            iCfg = iCfg,
        ) != null
        if (written) {
            lastWrittenProfileName = profileName
            lastWrittenProfileAt = now
        }
        return written
    }

    /**
     * True when [name] (blank: the running profile) already runs permanently at 100% with no change pending. 2026-11-22, per explicit
     * request (fixes B and C2 from v3): a permanent 100% switch to it changed nothing, yet wrote a switch, sent the basal program to
     * the pod and started autosens reruns (Live v3 22 Nov: Profile70 at 01:38:51 and again at 01:39:14; Extra50% at 02:17:58).
     * The 100% helpers then return true without a new switch. A timed switch or another percentage still goes through.
     */
    private suspend fun runsPermanentlyAt100(name: String): Boolean {
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value ?: return false
        if (profileFunction.isProfileChangePending()) return false
        val runningName = profileFunction.getOriginalProfileName()
        val target = name.trim().ifBlank { runningName }
        // The length is the profile switch's: the running EPS has no duration since the 2026-12-11 merge
        val timed = (persistenceLayer.getProfileSwitchActiveAt(dateUtil.now())?.duration ?: 0L) > 0L
        val same = runningName == target && running.originalPercentage == 100 &&
            running.originalTimeshift == 0L && !timed
        if (same) aapsLogger.debug(LTag.APS, "$target already runs at 100% - no new switch")
        return same
    }

    // A falling glucose on a 100% profile. The night FastRise skip stays closed until glucose recovers.
    // The acceleration weight is not lowered. A drop to 0.07 would stay, because the restore only raises it.
    private fun applyExtra50State() {
        val store = states()
        if (!preferences.get(BooleanKey.AutomationStatesEnabled)) return
        if (store.hasStateValues("LowBG")) store.setState("LowBG", "50recent")
    }

    // Glucose has risen back through 5.5 mmol/L at a 100% profile. The night FastRise skip can run again.
    // The saved hypo-alarm time is not cleared, so the 60 minute meal floor still applies.
    private fun applyNot50Clear() {
        val store = states()
        if (!preferences.get(BooleanKey.AutomationStatesEnabled)) return
        if (store.hasStateValues("LowBG")) store.setState("LowBG", "NO50rec")
        if (store.hasStateValues("AlarmHypo")) store.setState("AlarmHypo", "NoAlarmRecent")
    }

    // Hypo-alarm marking (2026-10-09, per explicit request).
    //  - Shared throttle: after an AlarmHypo1 (H) or AlarmHypo2 (A) alarm, neither can fire again for 15 minutes, except AlarmHypo1's
    //    emergency branch (glucose under 3.0 mmol).
    //  - Virtual-pump phone only (Live and Client keep the old behaviour): nothing is written at the alarm. 15 minutes later, unless a
    //    compression warning (CompSusp) was raised within the last 60 minutes (then nothing is written at all), LowBG = 50recent,
    //    AlarmHypo = AlarmRecent and the saved alarm time (the original alarm time) are written together. A second alarm in the 15
    //    minutes does not restart the wait, and a wait older than 2 hours (the app was off) is dropped.
    //  - Steps limit (2026-10-09, per explicit request): the AlarmHypo = AlarmRecent state alone (not LowBG, not the alarm time, not the SMS) is
    //    not set when the 60 minute steps at the time of the alarm were over 200.
    //  - On those phones an alarm inside the old blocked window (01:00-07:00, or 60 minute steps over 1000) is marked like any other and
    //    the window no longer clears AlarmRecent or stops the role revert; only the alarm SMS is withheld there.
    private fun virtualAlarmPhone(): Boolean = !config.AAPSCLIENT && activePlugin.activePump is VirtualPump

    // List 1 "Hypo alarm state" rows (2026-10-09, per explicit request): 5.240 sets AlarmHypo = AlarmRecent and writes the saved alarm time
    // (now, or the stale-state clear would remove it next loop); 5.242 sets NoAlarmRecent. A clear also stops a waiting hypo alarm from
    // setting the state 15 minutes later (its LowBG and alarm time still follow).
    private suspend fun setAlarmHypoStateByHand(set: Boolean) {
        val store = states()
        if (!preferences.get(BooleanKey.AutomationStatesEnabled) || !store.hasStateValues("AlarmHypo")) return
        if (set) {
            store.setState("AlarmHypo", "AlarmRecent")
            preferences.put(LongNonKey.ApsAutoIsfLastAlarmHypoAt, dateUtil.now())
        } else {
            store.setState("AlarmHypo", "NoAlarmRecent")
            if (preferences.get(LongNonKey.ApsAutoIsfAlarmStatePendingAt) > 0L) preferences.put(LongNonKey.ApsAutoIsfAlarmStateStepsBlocked, 1L)
        }
        sendAutoSms("AlarmHypo state set by List 1: ${if (set) "AlarmRecent" else "NoAlarmRecent"}", noteTag = true)
        carePortalNote(if (set) "AHSet" else "AHClr", smsText = lastSmsText)
    }

    // A List 1 / List 2 relay code travels as a Custom temp target of 5 minutes or less, with low = high, between 5.0 and 5.3 mmol (either
    // scale: 18.0 from 3426 or 18.01559). It is only a message, so the loop does not treat it as a real temp target (2026-10-09, per
    // explicit request). Otherwise its first decimal would decide SMB for the cycle it is active through the even/odd rule (5.050-5.149
    // reads as 5.1, odd, so SMB switches off), and the sensitivity modes would also react to it. The code handlers still read it from the
    // database as before.
    private fun isCodedControlTt(tt: TT): Boolean =
        tt.reason == TT.Reason.CUSTOM && tt.duration <= 5 * 60_000L && tt.lowTarget == tt.highTarget &&
            tt.lowTarget in 5.0 * 18.0..5.3 * 18.02

    // The alarm SMS (2026-10-09, per explicit request; the same as 3426): the general broadcast plus this alarm's own numbers. Not sent
    // between 22:00 and 07:30, nor above 6.0 mmol, nor with more than 9 g of carbs on board; on the virtual-pump phone also not sent
    // inside the old blocked window (01:00-07:00, or 60 minute steps over 1000).
    private suspend fun sendAlarmHypoSms(
        now: Long,
        minuteOfDay: Int,
        bg: Double,
        delta: Double,
        hp: Double?,
        hp1: Double?,
        iob: Double,
        cob: Double,
        numbersKey: StringKey,
    ) {
        if (timeWindowContains(minuteOfDay, 22, 0, 7, 30)) return
        if (bg > 6.0 * 18.016 || cob > 9.0) return
        if (virtualAlarmPhone() && hypoTierDropBlocked(minuteOfDay, steps60(now))) return
        val ukf = ukfRawNow(now)
        val text = "AlarmHypo: g=${decimals(bg / 18.016, 1)} d=${decimals(delta / 18.016, 2)}" +
            " UKFrawG=${ukf.glucose?.let { decimals(it / 18.016, 1) } ?: "--"}" +
            " UKFrawD1=${ukf.delta1?.let { decimals(it / 18.016, 2) } ?: "--"}" +
            " UKFrawD5=${ukf.delta5?.let { decimals(it / 18.016, 2) } ?: "--"}" +
            " HP=${hp1?.let { decimals(it, 1) } ?: "--"}" +
            " HP2=${hp?.let { decimals(it, 1) } ?: "--"}" +
            " iob=${decimals(iob, 2)}"
        sendAutoSms(text)
        sendAutoSmsToNumbers(text, numbersKey)
    }

    // Records a real hypo alarm. The mild meal-leftover floor then stays at 7.0 mmol/L for 60 minutes.
    // LowBG becomes 50recent, which also keeps the night FastRise skip closed. Written together with the saved alarm time.
    private fun applyAlarmHypoState(alarmAt: Long, setAlarmState: Boolean) {
        preferences.put(LongNonKey.ApsAutoIsfLastAlarmHypoAt, alarmAt)
        val store = states()
        if (!preferences.get(BooleanKey.AutomationStatesEnabled)) return
        if (store.hasStateValues("LowBG")) store.setState("LowBG", "50recent")
        if (setAlarmState && store.hasStateValues("AlarmHypo")) store.setState("AlarmHypo", "AlarmRecent")
    }

    // 2026-10-09, per explicit request: a low that follows walking must not set the AlarmHypo state (on every phone). Steps over 200 in the last
    // hour, or over 400 in the last 3 hours (400 is the 3 hour limit the SMB/rescue checks already use), at the moment of the alarm.
    // Also, 2026-10-09, per explicit request: the state is set only when glucose at the alarm is under 3.5 mmol/L (bg is mg/dL).
    private suspend fun alarmStateBlocked(now: Long, bg: Double): Boolean = steps60(now) > 200 || steps180(now) > 400 || bg >= 3.5 * 18.0182

    // At the alarm: written at once on other phones (AlarmHypo only when the steps allow it); on the virtual phone only the wait is started
    // (it never restarts).
    private suspend fun markHypoAlarm(now: Long, bg: Double) {
        if (!virtualAlarmPhone()) {
            applyAlarmHypoState(now, setAlarmState = !alarmStateBlocked(now, bg))
            return
        }
        if (preferences.get(LongNonKey.ApsAutoIsfAlarmStatePendingAt) == 0L) {
            preferences.put(LongNonKey.ApsAutoIsfAlarmStatePendingAt, now)
            preferences.put(LongNonKey.ApsAutoIsfAlarmStateStepsBlocked, if (alarmStateBlocked(now, bg)) 1L else 0L)
        }
    }

    /** A CompSusp in the last [minutes] minutes (OffHighProf, 2026-11-27). */
    /**
     * Any hypo or compression warning in the last [minutes] minutes.
     *
     * 2026-12-23, per explicit request: Shower12 must not drop iobTH to 12 just after one of these. Covers the
     * suspected compression low (CompSusp), its rebound (CompConf, the recovery), the gentle warning
     * (GentleHypoRisk) and the two hypo alarms.
     */
    private fun hypoOrCompressionWarningWithin(now: Long, minutes: Long): Boolean {
        val window = T.mins(minutes).msecs()
        fun recent(at: Long) = at > 0L && now - at in 0..window
        if (recent(preferences.get(LongNonKey.ApsAutoIsfCompressionSuspectAt))) return true
        if (recent(preferences.get(LongNonKey.ApsAutoIsfCompressionConfirmedAt))) return true
        val marks = listOf(RunMark.GENTLE_HYPO_RISK, RunMark.ALARM_HYPO_1, RunMark.ALARM_HYPO_2)
        return marks.any { (runMarks.minutesAgo(it, now) ?: Int.MAX_VALUE) <= minutes }
    }

    /**
     * Whether a suspected compression low is still waiting for its rebound: CompSusp is set, CompConf has not come, and the
     * rebound could still arrive (CompressionDetector.PENDING_MINUTES, 2 hours).
     */
    private fun compressionReboundPending(now: Long): Boolean {
        val suspectAt = preferences.get(LongNonKey.ApsAutoIsfCompressionSuspectAt)
        val confirmedAt = preferences.get(LongNonKey.ApsAutoIsfCompressionConfirmedAt)
        return suspectAt > 0L && confirmedAt < suspectAt &&
            now - suspectAt <= CompressionDetector.PENDING_MINUTES * 60_000L
    }

    /**
     * Whether glucose really went under COMPRESSION_RELEASE_MGDL since the suspected fall.
     *
     * Answered from a flag that `compressionNotes` sets, not from a reading of its own. A suspend call here would add another
     * state to `invoke`'s coroutine state machine, and that method is already at the JVM's 64 KB limit - adding one broke this
     * build on 26 November and again on 26 December. `compressionNotes` runs in the same cycle, just before every reader of
     * this, and it already holds the raw series, so the flag costs nothing and the two cannot disagree about what the sensor
     * said. After a restart the flag is rebuilt on the next cycle, within five minutes.
     */
    private fun compressionDeepLowSeen(): Boolean {
        val suspectAt = preferences.get(LongNonKey.ApsAutoIsfCompressionSuspectAt)
        return suspectAt > 0L && compressionDeepLowAt >= suspectAt
    }

    /**
     * Whether a suspected compression low should hold back a rule that would cut insulin (Set50 block 4, OffHighProf).
     *
     * 2026-12-26, per explicit request, this replaces a flat 30 minute window from CompSusp. Two things were wrong with that
     * window. It expired while the episode was still open: on 25 December on v3 CompSusp was 23:05, the window shut at 23:35
     * and CompConf only came at 23:42, so the artefact was confirmed with nothing guarded. And it held the rules back even once
     * the sensor was trustworthy again, because it never looked at CompConf at all.
     *
     * So the hold now lasts exactly as long as the question is open, and lifts either way once it is answered: confirmed, where
     * `endReductionStartedByCompression` undoes what was already done, or lapsed, where the fall was real.
     *
     * The glucose test is the release valve. A reading taken while the sensor may be lain on is no proof the low is real, so
     * this is a tolerance and not evidence: under 4.3 mmol it is better to act on a reading that may be wrong than to sit on a
     * low that may be real. Set50 blocks 1 to 3 answer anything at or under 5.5 mmol and are not held back at all, so for that
     * rule the valve changes nothing; OffHighProf fires under 6.5 and 7.5 mmol, where it matters.
     */
    private fun compressionHoldsAt(now: Long): Boolean =
        compressionReboundPending(now) && !compressionDeepLowSeen()

    private fun compressionWarningWithinHour(now: Long): Boolean {
        val raisedAt = preferences.get(LongNonKey.ApsAutoIsfCompressionSuspectAt)
        return raisedAt > 0L && now - raisedAt in 0..60 * 60_000L
    }

    private fun applyDeferredAlarmHypoState(now: Long) {
        val pendingAt = preferences.get(LongNonKey.ApsAutoIsfAlarmStatePendingAt)
        if (pendingAt <= 0L || now - pendingAt < 15 * 60_000L) return
        preferences.put(LongNonKey.ApsAutoIsfAlarmStatePendingAt, 0L)
        when {
            now - pendingAt > 2 * 60 * 60_000L -> aapsLogger.info(LTag.APS, "Hypo alarm wait dropped: older than 2 hours")
            // 2026-12-26, per explicit request: a low deep enough to be worth waking for still sets the states, even while a
            // compression is suspected. A false alarm costs seconds; a missed real hypo costs a great deal more. CompConf keeps
            // suppressing, unlike the insulin rules above: this state is a record of the past low, and a confirmed rebound says
            // that low was the sensor.
            compressionWarningWithinHour(now) && !compressionDeepLowSeen() ->
                aapsLogger.info(LTag.APS, "Hypo alarm states not set: a compression warning was raised within the last 60 minutes")
            else                               -> {
                val stepsBlocked = preferences.get(LongNonKey.ApsAutoIsfAlarmStateStepsBlocked) != 0L
                applyAlarmHypoState(pendingAt, setAlarmState = !stepsBlocked)
                aapsLogger.info(
                    LTag.APS,
                    if (stepsBlocked) "Hypo alarm states (LowBG, alarm time) set 15 minutes after the alarm; AlarmHypo not set: steps over 200 in 1 hour or over 400 in 3 hours, or glucose 3.5 mmol or more, at the alarm"
                    else "Hypo alarm states (LowBG, AlarmHypo, alarm time) set 15 minutes after the alarm"
                )
            }
        }
    }

    // Puts a low IOB threshold back to 70, and an acceleration weight above 0.50 down to 0.50.
    // A target that would sit above its baseline is left alone, so the restore does not undo it next loop.
    // The post-meal weight returns to its baseline unless a boost mark is still inside 15 minutes.
    private fun applyUsual2(now: Long) {
        val iobBaseline = preferences.get(IntKey.ApsAutoIsfIobThPercentNormal)
        if (70 <= iobBaseline) raiseIobTh(70)
        val acceBaseline = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal)
        if (0.50 <= acceBaseline) preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, 0.50)
        val recentBoost = ppWeightBoostMarks.any { runMarks.recent(it, 15, now) }
        if (!recentBoost) {
            preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))
        }
        val store = states()
        if (preferences.get(BooleanKey.AutomationStatesEnabled) && store.hasStateValues("LowBG")) {
            store.setState("LowBG", "NO50rec")
        }
    }

    private suspend fun smbCount20(now: Long): Int =
        persistenceLayer.getBolusesFromTimeToTime(now - 20 * 60_000L, now, ascending = false)
            .count { it.type == BS.Type.SMB }

    // Copies a live value into its baseline the first time that baseline has no saved value.
    // Runs before a boost write, so the baseline is the resting value and not the raised one.
    private fun seedBaselines(profilePercent: Int) {
        if (preferences.getIfExists(DoubleKey.ApsAutoIsfPpWeightNormal) == null) {
            preferences.put(DoubleKey.ApsAutoIsfPpWeightNormal, preferences.get(DoubleKey.ApsAutoIsfPpWeight))
        }
        if (preferences.getIfExists(DoubleKey.ApsAutoIsfBgAccelWeightNormal) == null) {
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightNormal, preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight))
        }
        if (preferences.getIfExists(IntKey.ApsAutoIsfIobThPercentNormal) == null) {
            preferences.put(IntKey.ApsAutoIsfIobThPercentNormal, preferences.get(IntKey.ApsAutoIsfIobThPercent))
        }
        if (preferences.getIfExists(IntKey.ApsAutoIsfProfilePercentNormal) == null) {
            preferences.put(IntKey.ApsAutoIsfProfilePercentNormal, profilePercent)
        }
    }

    // Writes a boost only when the new value sits above the saved baseline.
    // The restore, which runs later in the same loop, sees the fresh mark and waits 15 minutes.
    private suspend fun applyBoostRaise(raise: BoostRaise, deliveryRatio: Double) {
        val iobTarget = raiseAbove(raise.iobTh, preferences.get(IntKey.ApsAutoIsfIobThPercentNormal))
        if (iobTarget != null) preferences.put(IntKey.ApsAutoIsfIobThPercent, iobTarget)
        val percentTarget = raiseAbove(raise.profilePercent, preferences.get(IntKey.ApsAutoIsfProfilePercentNormal))
        if (percentTarget != null) {
            val switched = profileFunction.createProfileSwitch(
                durationInMinutes = raise.profileMinutes,
                percentage = percentTarget,
                timeShiftInHours = 0,
                action = Action.PROFILE_SWITCH,
                source = Sources.Automation,
                note = "AutoISF: profile percent boost",
                listValues = listOf(
                    ValueWithUnit.Percent(percentTarget),
                    ValueWithUnit.Minute(raise.profileMinutes)
                )
            ) != null
            if (!switched) aapsLogger.debug(LTag.APS, "Profile percent boost did not write a switch")
        }
        if (raise.raisePpWeight) {
            preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
        }
        putBoostSmbRatio(deliveryRatio)
        smbBoostedThisCycle = true
    }

    // Holds 5.0 mmol for 2 minutes. Skipped when a temp target is already active.
    // While any temp target is on, the delivery-ratio restore stays off.
    private suspend fun startMildHoldTarget() {
        if (persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) != null) return
        val now = dateUtil.now()
        val targetMgdl = 90.1
        val minutes = 2
        persistenceLayer.insertAndCancelCurrentTemporaryTarget(
            temporaryTarget = TT(
                timestamp = now,
                duration = T.mins(minutes.toLong()).msecs(),
                reason = TT.Reason.AUTOMATION,
                lowTarget = targetMgdl,
                highTarget = targetMgdl
            ),
            action = Action.TT,
            source = Sources.Automation,
            note = "AutoISF mild boost temp target",
            listValues = listOf(
                ValueWithUnit.TETTReason(TT.Reason.AUTOMATION),
                ValueWithUnit.Mgdl(targetMgdl),
                ValueWithUnit.Minute(minutes)
            )
        )
        preferences.put(LongNonKey.ApsAutoIsfLastBmildTtAt, now)
    }

    private suspend fun iobAt(time: Long): Double {
        val profile = profileFunction.getProfile(time) ?: return 0.0
        return iobCobCalculator.calculateFromTreatmentsAndTemps(time, profile).iob
    }

    // The temp basals' share of the total IOB at a timestamp (IobTotal.combine adds their basaliob into iob).
    private suspend fun tempBasalIobAt(time: Long): Double =
        iobCobCalculator.calculateIobToTimeFromTempBasalsIncludingConvertedExtended(time).basaliob

    // Every "minutes since last bolus / carbs" test reads this one value. It is the age of the newest ordinary
    // (non-extended) carb entry. While an extended-carb entry (duration over 0) started in the last 8 hours exists,
    // or when there is no carb entry in the last 24 hours, it is the age of the last manual bolus instead.
    // Manual means a NORMAL bolus over 0 U that is not a delayed, split, or FPU part, and not the Virtual
    // pseudo-wizard bolus. SMBs are a different type and are never counted. Int.MAX_VALUE when there is nothing.
    private fun isAutomatedOrPartialBolusNote(notes: String?): Boolean {
        val n = notes ?: return false
        return n.startsWith("Delayed ") || n.contains("Split bolus attempt") ||
            n.contains("Reduced split bolus part") || n.contains("pseudo-wizard")
    }

    /** Minutes since the last automatic bolus of any size, or Int.MAX_VALUE when none was given in the last 24 hours. */
    private suspend fun minutesSinceLastSmb(now: Long): Int {
        val last = persistenceLayer.getBolusesFromTimeToTime(now - 24 * 60 * 60_000L, now, ascending = false)
            .firstOrNull { it.type == BS.Type.SMB && it.amount > 0.0 }
            ?.timestamp ?: return Int.MAX_VALUE
        return ((now - last).toDouble() / 60_000.0).toInt()
    }

    private suspend fun minutesSinceLastManualBolus(now: Long): Int {
        val last = persistenceLayer.getBolusesFromTimeToTime(now - 24 * 60 * 60_000L, now, ascending = false)
            .firstOrNull { it.type == BS.Type.NORMAL && it.amount > 0.0 && !isAutomatedOrPartialBolusNote(it.notes) }
            ?.timestamp ?: return Int.MAX_VALUE
        return ((now - last).toDouble() / 60_000.0).toInt()
    }

    // Cached for 20 seconds: many blocks ask each cycle, and this reads both the bolus and the carb tables.
    private var mealEventCacheAt = 0L
    private var mealEventCacheValue = Int.MAX_VALUE

    private suspend fun minutesSinceLastMealEvent(now: Long): Int {
        if (mealEventCacheAt > 0L && now >= mealEventCacheAt && now - mealEventCacheAt < 20_000L) return mealEventCacheValue
        val carbs = persistenceLayer.getCarbsFromTime(now - 24 * 60 * 60_000L, ascending = false)
            .filter { it.isValid && it.amount > 0.0 && it.timestamp <= now }
        val extendedRecent = carbs.any { it.duration > 0L && it.timestamp >= now - 8 * 60 * 60_000L }
        val lastCarbTime = carbs.filter { it.duration == 0L }.maxOfOrNull { it.timestamp }
        val age = when {
            extendedRecent -> minutesSinceLastManualBolus(now)
            lastCarbTime != null -> ((now - lastCarbTime).toDouble() / 60_000.0).toInt()
            else -> minutesSinceLastManualBolus(now)
        }
        mealEventCacheAt = now
        mealEventCacheValue = age
        return age
    }

    // A site change under 2 hours with glucose over 9.0 mmol/L may open the day window at any hour.
    // A Usual2 mark in the last 90 minutes opens that same window.
    private suspend fun newPodHighBypass(now: Long, bg: Double): Boolean {
        val last = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE) ?: return false
        val hours = (now - last.timestamp) / 3_600_000.0
        return hours < 2.0 && bg > 162.2
    }

    private suspend fun smbCount5(now: Long): Int =
        persistenceLayer.getBolusesFromTimeToTime(now - 5 * 60_000L, now, ascending = false)
            .count { it.type == BS.Type.SMB }

    // Average seconds between SMB deliveries in the last 5 minutes. Fewer than two means no stack.
    private suspend fun smbInterval5Sec(now: Long): Double {
        val smbs = persistenceLayer.getBolusesFromTimeToTime(now - 5 * 60_000L, now, ascending = false)
            .filter { it.type == BS.Type.SMB }
        if (smbs.size < 2) return 9999.0
        val spanSec = (smbs.first().timestamp - smbs.last().timestamp).toDouble() / 1000.0
        return spanSec / (smbs.size - 1)
    }

    // Meal and correction boluses (not SMB, not priming) in the window. Mcap, 2026-10-26.
    private suspend fun normalBolusSum(now: Long, windowMs: Long): Double =
        persistenceLayer.getBolusesFromTimeToTime(now - windowMs, now, ascending = false)
            .filter { it.type == BS.Type.NORMAL }
            .sumOf { it.amount }

    private suspend fun smbSum(now: Long, windowMs: Long): Double =
        persistenceLayer.getBolusesFromTimeToTime(now - windowMs, now, ascending = false)
            .filter { it.type == BS.Type.SMB }
            .sumOf { it.amount }

    // Libre 2 and Libre 3 only, matching UKF3426's fslReally sensor check.
    private suspend fun libreActive(now: Long): Boolean {
        val newest = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 15 * 60 * 1000L, now, ascending = false)
            .firstOrNull() ?: return false
        return newest.sourceSensor == SourceSensor.LIBRE_2 ||
            newest.sourceSensor == SourceSensor.LIBRE_3
    }

    // Lowest stored glucose in the last hour, mg/dL. 999 when the hour has no reading,
    // so the Tier 3 low brake stays closed.
    /**
     * HpBudget, RuleARise and RiseRelief (2026-12-08, per explicit request, same as 3426), see DetermineBasalAutoISF.hpBudgetActive.
     * Kept out of invoke(), which is near the 64 KB JVM method limit.
     */
    private suspend fun updateHpBudgetFlags(now: Long, autoIsfMode: Boolean, liveHp2: Double?, bgMgdl: Double, delta: Double, shortDelta: Double) {
        val minuteOfDay = Instant.fromEpochMilliseconds(now).toLocalDateTime(AppTimeZone.current()).let { it.hour * 60 + it.minute }
        val dayWindow = minuteOfDay in 360 until 1320
        val noLow60 = recentLowBgMgdl(now) >= 72.1 /* 4.0 mmol */
        hpBudgetActiveNow = autoIsfMode && dayWindow && noLow60 && liveHp2 != null && liveHp2 >= 6.0 &&
            delta >= 5.4 /* 0.3 mmol */ && shortDelta >= 5.4
        determineBasalAutoISF.hpBudgetActive = hpBudgetActiveNow
        determineBasalAutoISF.ruleARiseAllowed = autoIsfMode && dayWindow && noLow60 && minutesSinceLastManualBolus(now) >= 60
        // RiseRelief: BG >= 8 on a rise before HpBudget, see DetermineBasalAutoISF.riseReliefActive
        riseReliefActiveNow = autoIsfMode && dayWindow && noLow60 && !hpBudgetActiveNow && bgMgdl >= 144.1 /* 8.0 mmol */ &&
            delta >= 5.4 /* 0.3 mmol */ && shortDelta >= 5.4 &&
            liveHp2 != null && liveHp2 >= preferences.get(DoubleKey.ApsAutoIsfHp2NoSmbBelow)
        determineBasalAutoISF.riseReliefActive = riseReliefActiveNow
    }

    private suspend fun recentLowBgMgdl(now: Long): Double =
        persistenceLayer.getBgReadingsDataFromTimeToTime(now - 60 * 60_000L, now, ascending = false)
            .minOfOrNull { it.value } ?: 999.0

    // UkfRawAvg60Low (2026-10-08, per explicit request): ALERT ONLY. Between 00:00 and 07:00, when the 60 minute average
    // of ukfRawBgl (the saved AIV rows plus the current UKF raw value) is under 3.0 mmol/L, send the hypo alarm, and repeat
    // it every 30 minutes while the average stays under. Averaging over an hour is what makes this ignore a short
    // compression dip. No state writes (no AlarmRecent / LowBG), no tier or profile change, nothing in dosing reads it.
    // The 22:00-07:30 quiet window of the other hypo alerts does not apply: this one is meant to wake.
    // Needs at least 6 rows spanning 30 minutes, so missing or stale data cannot trigger it.
    private suspend fun ukfAvg60LowAlarm(now: Long, minuteOfDay: Int, glucoseMgdl: Double, iob: Double, ukfRawMgdl: Double?) {
        if (!minuteInWindow(minuteOfDay, 0, 7 * 60) || !runMarks.ready(RunMark.UKF_AVG60_LOW, 30, now)) return
        val rows = persistenceLayer.getAutoIsfValuesFromTimeToTime(now - 60 * 60_000L, now).filter { it.ukfRawBgl > 0.0 }
        val values = rows.map { it.ukfRawBgl } + listOfNotNull(ukfRawMgdl?.takeIf { it > 0.0 })
        val spanMs = if (rows.isEmpty()) 0L else now - rows.minOf { it.timestamp }
        if (values.size < 6 || spanMs < 30 * 60_000L) return
        val avg = values.average()
        if (avg >= 3.0 * Constants.MMOLL_TO_MGDL) return
        val avgMmol = decimals(avg / Constants.MMOLL_TO_MGDL, 1)
        val text = "AlarmHypo60: 60-min avg UKFrawBGL=$avgMmol (<3.0)" +
            " UKFrawG=${decimals((ukfRawMgdl ?: 0.0) / Constants.MMOLL_TO_MGDL, 1)}" +
            " g=${decimals(glucoseMgdl / Constants.MMOLL_TO_MGDL, 1)} iob=${decimals(iob, 2)}"
        sendAutoSms(text, noteTag = true)
        phoneAlert("H60 avg $avgMmol")
        carePortalNote("AvgLow60", smsText = lastSmsText)
        runMarks.mark(RunMark.UKF_AVG60_LOW, now)
    }

    // One-time revert (2026-10-08, per explicit request): the first time the loop is seen running at 1-minute intervals
    // (four loop runs in a row, 30-90 seconds apart, with "Loop every minute" on), put the Standard and Low roles back on
    // Tier A (the same reset as profile batch hold A) and switch the running profile if it was the previous Standard or Low
    // role. The latch is saved first, so it happens once only, ever, even if the roles were already on A.
    private val recentLoopRunAts = ArrayDeque<Long>()

    private suspend fun oneMinuteLoopTierAReset(now: Long) {
        // Called from here, not from invoke(): invoke() is at the JVM method size limit, and one more call there fails the build.
        oneTimeDeliveryDefaultsReset(now)
        recentLoopRunAts.addLast(now)
        while (recentLoopRunAts.size > 4) recentLoopRunAts.removeFirst()
        if (preferences.get(LongNonKey.ApsAutoIsfOneMinuteTierAResetAt) > 0L) return
        if (!preferences.get(BooleanKey.ApsAutoIsfLoopEveryMinute) || recentLoopRunAts.size < 4) return
        val gaps = recentLoopRunAts.zipWithNext { a, b -> b - a }
        if (gaps.any { it !in 30_000L..90_000L }) return
        preferences.put(LongNonKey.ApsAutoIsfOneMinuteTierAResetAt, now)
        val changed = resetToRung(now, 0, true, "OneMinuteLoopTierA")
        if (changed) {
            sendAutoSms("OneMinuteLoopTierA (one-time: loop now every minute): roles back on Tier A", noteTag = true)
            carePortalNote("TierARst1m", smsText = lastSmsText)
        }
        aapsLogger.debug(LTag.APS, "One-time Tier A revert after the loop reached 1-minute intervals: roles changed=$changed")
    }

    // Compression notes, rebuilt 2026-11-19, per explicit request (see CompressionDetector; the same as the 3426 app): on EVERY master
    // (not a client), 22:30 to 08:00 only. The drop itself is the event: "CompSusp" note and alert at once, no 15 minute wait. Only
    // carbs in the last 30 minutes stop it (boluses and SMBs are in the insulin-on-board check); a new drop needs 10 minutes since the
    // last trigger. "CompConf" follows on a sharp rebound within 2 hours, as before. The notes sync, so a client shows them. Dosing: on
    // the virtual-pump phone the deferred hypo alarm states are not set within 60 minutes of a CompSusp (compressionWarningWithinHour),
    // now counted from the drop; other phones keep setting them as before. Where the readings carry no raw value the UKF series is
    // built from the glucose value instead.
    //
    // The rules before 2026-11-19, kept for the record (Virtual only; three stages):
    //  1. TRIGGER (silent, log line only): on the UKF-smoothed series, a SUDDEN drop: >= 1.0 mmol within the last 5 minutes,
    //     out of a flat 30 minutes (swing <= 0.6 mmol) -- or, lane B, >= 1.4 mmol within 5 minutes and at least twice the
    //     steepest 5-minute fall of the half hour before (which fell <= 2.5 mmol in all), for a drop on top of a slow decline --
    //     at least 3 times what the insulin on board explains over those 5 minutes (BGI), with no meal, bolus or SMB in the
    //     last 30 minutes. No level cap. A slow slide never triggers it (2026-10-08, 23:03 and 23:04: a 40-minute slide at
    //     -0.15 mmol per 5 minutes fired the earlier rule).
    //  2. "CompSusp" note and alert, only once the trigger is CONFIRMED: 15 minutes later the value is still down (not back
    //     above the level the drop ended at plus 0.3 mmol) and has reached 6.0 mmol or under within 30 minutes of the trigger.
    //     A climb back, or 30 minutes without both, drops the trigger with no note and no alert.
    //  3. "CompConf": once only for that event, if within 2 hours a sharp rebound follows (>=25 mg/dL in 10 min, from near
    //     the low, with no carbs in the 15 minutes before it).
    // The raw series is the same one the rawBGL column and ukfRawBgl are built from (GlucoseValue.noise, else the value).
    /** When the compression check first flagged the current drop (0 = not flagged last cycle); in memory only (2026-11-20). */
    private var compressionFirstFlagAt = 0L

    /** When a reading since the suspected fall last came in under COMPRESSION_RELEASE_MGDL. See [compressionDeepLowSeen]. */
    private var compressionDeepLowAt = 0L

    /**
     * 2026-12-26, per explicit request: a reduction that began after the suspected fall ends when the rebound confirms the fall
     * was the sensor, not the glucose. 25 December on v3: CompSusp at 23:05, a Set50 at 23:11 putting the running profile on at
     * 50% for 360 minutes, CompConf at 23:42 - and the halved profile still ran at 02:28, while glucose climbed 6.0 to 10.8
     * mmol. The reduction answered a reading that was never real, so the confirmation is the moment to take it back.
     *
     * Only a switch made after the fall is ended, so a reduction that was already running is left as it is.
     */
    private suspend fun endReductionStartedByCompression(now: Long, suspectAt: Long) {
        if (suspectAt <= 0L) return
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value ?: return
        if (running.originalPercentage == 100) return
        val switch = persistenceLayer.getProfileSwitchActiveAt(now) ?: return
        if (switch.timestamp < suspectAt) return
        aapsLogger.info(LTag.APS, "CompConf: the ${running.originalPercentage}% switch began after the suspected fall - back to 100%")
        val back = profileFunction.getOriginalProfileName()
        if (writeNamedPercent(now, back, 100, 0, "AutoISF: CompConf reduction end", reassertSame = true, endsReduction = true))
            carePortalNote("CompOff")
    }

    private suspend fun compressionNotes(now: Long, iobExplainedFall5Mgdl: Double) {
        // 2026-11-19, per explicit request: every master (was the virtual-pump phone only); clients record nothing.
        if (config.AAPSCLIENT) return
        val suspectAt = preferences.get(LongNonKey.ApsAutoIsfCompressionSuspectAt)
        // A trigger left waiting by the old rules is not used any more
        if (preferences.get(LongNonKey.ApsAutoIsfCompressionTriggerAt) > 0L) preferences.put(LongNonKey.ApsAutoIsfCompressionTriggerAt, 0L)
        val reboundPending = compressionReboundPending(now)
        val from = listOfNotNull(
            now - CompressionDetector.LOOKBACK_MINUTES * 60_000L,
            if (reboundPending) suspectAt - 25 * 60_000L else null
        ).min()
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(from, now, ascending = true)
            .mapNotNull { gv -> (gv.noise?.takeIf { it > 10.0 } ?: gv.value).takeIf { it > 10.0 }?.let { gv.timestamp to it } }
            .sortedBy { it.first }
        if (suspectAt > 0L && readings.any { it.first >= suspectAt && it.second < COMPRESSION_RELEASE_MGDL })
            compressionDeepLowAt = now
        if (readings.size < 3) return
        val mealMinutes = minutesSinceLastMealEvent(now)
        if (reboundPending && mealMinutes >= 15 && CompressionDetector.rebounded(readings, suspectAt)) {
            preferences.put(LongNonKey.ApsAutoIsfCompressionConfirmedAt, now)
            carePortalNote("CompConf")
            endReductionStartedByCompression(now, suspectAt)
            notificationManager.post(
                id = NotificationId.AUTOISF_NOTE,
                text = "Compression confirmed: sharp rebound after the fall at ${dateUtil.timeString(suspectAt)}. Note only.",
                validMinutes = 120
            )
        }
        val minuteOfDay = Instant.fromEpochMilliseconds(now).toLocalDateTime(AppTimeZone.current()).let { it.hour * 60 + it.minute }
        if (!CompressionDetector.inHours(minuteOfDay)) return
        if (now - suspectAt < CompressionDetector.MIN_GAP_MINUTES * 60_000L) return
        // Only carbs stop it (2026-11-19): boluses and SMBs are in the insulin-on-board check
        val recentCarbs = persistenceLayer.getCarbsFromTime(now - 30 * 60_000L, ascending = false)
            .any { it.isValid && it.amount > 0.0 && it.timestamp <= now }
        if (recentCarbs) return
        // 2026-11-20, per explicit request: on the raw readings (was the UKF-smoothed series, which lags at the newest reading and
        // spreads a fall back into the minutes before it, so the sudden 01:09-01:13 drop on Live that night never triggered), and only
        // when the check flags on two loop cycles in a row, so one stray raw reading cannot set it off.
        val flagged = CompressionDetector.suspect(readings, iobExplainedFall5Mgdl)
        if (flagged == null) {
            compressionFirstFlagAt = 0L
            return
        }
        if (!CompressionDetector.secondCycle(compressionFirstFlagAt, now)) {
            compressionFirstFlagAt = now
            return
        }
        compressionFirstFlagAt = 0L
        flagged.let { s ->
            preferences.put(LongNonKey.ApsAutoIsfCompressionSuspectAt, now)
            carePortalNote("CompSusp")
            aapsLogger.info(
                LTag.APS,
                "CompSusp: ${decimals(s.fromMgdl / Constants.MMOLL_TO_MGDL, 1)} to ${decimals(s.toMgdl / Constants.MMOLL_TO_MGDL, 1)} mmol in ${s.fallMinutes} min, " +
                    "insulin explains ${decimals(s.explainedMgdl / Constants.MMOLL_TO_MGDL, 2)}, 15 min before: steepest 5 min fall " +
                    "${decimals(s.priorSteepestFallMgdl / Constants.MMOLL_TO_MGDL, 1)}, net ${decimals(s.priorNetChangeMgdl / Constants.MMOLL_TO_MGDL, 1)} mmol"
            )
            notificationManager.post(
                id = NotificationId.AUTOISF_NOTE,
                text = "Compression suspected: sudden fall ${decimals(s.fromMgdl / Constants.MMOLL_TO_MGDL, 1)} to ${decimals(s.toMgdl / Constants.MMOLL_TO_MGDL, 1)} mmol " +
                    "in ${s.fallMinutes} min at ${dateUtil.timeString(now)}, after a flat or rising 15 min. No carbs. Note only.",
                validMinutes = 120
            )
        }
    }

    private data class UkfRaw(val glucose: Double?, val delta1: Double?, val delta5: Double?, val delta15: Double?)

    // Libre raw (noise) through the display UKF. Newest point is glucose. Deltas are mg/dL per 5 minutes.
    private suspend fun ukfRawNow(now: Long): UkfRaw {
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 60 * 60_000L, now, ascending = false)
            .filter { (it.noise ?: 0.0) > 10.0 }
            .sortedByDescending { it.timestamp }
        if (readings.isEmpty()) return UkfRaw(null, null, null, null)
        val smoothed = displayRawSmoothing.smoothForDisplay(readings.map { it.timestamp to it.noise!! })
        if (smoothed.isEmpty()) return UkfRaw(null, null, null, null)
        val glucose = smoothed[0]
        val delta1 = if (smoothed.size >= 2) {
            val minutes = (readings[0].timestamp - readings[1].timestamp) / 60_000.0
            if (minutes > 0.0) (smoothed[0] - smoothed[1]) / minutes * 5.0 else null
        } else null
        val fiveMinAgo = now - 5 * 60_000L
        val ref5 = readings.indices.minByOrNull { abs(readings[it].timestamp - fiveMinAgo) }
        val delta5 = ref5?.takeIf { it != 0 }?.let { glucose - smoothed[it] }
        val fifteenMinAgo = now - 15 * 60_000L
        val ref15 = readings.indices.minByOrNull { abs(readings[it].timestamp - fifteenMinAgo) }
        val delta15 = ref15?.takeIf { it != 0 }?.let { idx ->
            val anchor = readings[idx].timestamp
            if (abs(anchor - fifteenMinAgo) > 3 * 60_000L) return@let null
            val mins = (readings[0].timestamp - anchor) / 60_000.0
            if (mins > 0.0) (glucose - smoothed[idx]) / mins * 5.0 else null
        }
        return UkfRaw(glucose, delta1, delta5, delta15)
    }

    /**
     * 2026-12-04, per explicit request: while MJ runs, Standard tier A uses another profile. When MJ leaves those states (or
     * the automation states are switched off), Standard tier A goes back to the profile it had before. Only the role changes:
     * the tier B and C copies made from Standard tier A are not remade. Runs once a loop.
     *
     * 2026-12-28, per explicit request: the profile is now the MJ tier A role, picked in the coded profiles popup, and the
     * window is "MJ active" and "MJ2" only. MJ3 comes a night after MJ2 and ends the cycle, so the role goes back for it. An
     * MJ role left empty keeps the Low tier C profile this rule used before, so nothing changes until one is picked.
     */
    private fun applyMjStandardTierA() {
        val tierA = preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim()
        val wanted = mjTierAProfileName()
        val saved = preferences.get(StringNonKey.ApsAutoIsfStandardTierAOwnName)
        when (val step = mjTierAStep(mjTierAHoldOn(), wanted, tierA, saved)) {
            is MjTierAStep.None    -> Unit

            is MjTierAStep.Hold    -> {
                preferences.put(StringNonKey.ApsAutoIsfStandardTierAOwnName, MJ_TIER_A_MARK + step.own)
                preferences.put(StringKey.ApsAutoIsfStandardTierAProfileName, step.use)
                aapsLogger.info(LTag.APS, "MJ ${states().getState("MJ")}: Standard tier A set to '${step.use}' (was '${step.own}')")
            }

            is MjTierAStep.Release -> {
                step.own?.let {
                    preferences.put(StringKey.ApsAutoIsfStandardTierAProfileName, it)
                    aapsLogger.info(LTag.APS, "MJ ended: Standard tier A back to '$it'")
                }
                preferences.put(StringNonKey.ApsAutoIsfStandardTierAOwnName, "")
            }
        }
    }

    /**
     * True while MJ holds Standard tier A: the "MJ active" and "MJ2" states. MJ3 is the tail of the cycle, a night after
     * MJ2, so the role goes back for it. Deliberately narrower than [mjTierLimitOn], which still blocks a step up to tier B
     * or C for all three states.
     */
    private fun mjTierAHoldOn(): Boolean {
        if (!preferences.get(BooleanKey.AutomationStatesEnabled)) return false
        val store = states()
        return store.inState("MJ", "MJ active") || store.inState("MJ", "MJ2")
    }

    /**
     * The profile MJ asks for on Standard tier A, or empty while that role is not set.
     *
     * 2026-12-29, per explicit request: an empty MJ role used to borrow the Low tier C profile. That did not mean "MJ
     * does nothing to Standard tier A", it meant Standard tier A quietly became a Low profile, while the note and the log
     * still said Standard. mjTierAStep already answers None on an empty name, so the caller only has to stop filling the
     * blank in.
     *
     * 2026-12-31, per explicit request: MJ now uses the Low tier C profile, so it no longer needs a role of its own picked.
     * The MJ tier A role stays as the override: when it is set it wins, so one cycle can use something else without moving
     * the Low ladder. Both blank still means MJ leaves Standard tier A alone. Note what this brings back on purpose: while
     * MJ runs, the bottom rung of the Standard ladder holds a Low profile, so a later step up to Standard tier A puts a
     * reduction on while the note still says Standard. That was the reason for the 29 December change above. It is wanted
     * here, and it is now an explicit Low rung by name rather than whatever the blank role happened to borrow.
     *
     * Low tier C also reaches this phone faster. The MJ tier A role travels the SetRole Note channel only, which takes 40
     * to 70 minutes; Low tier C travels the coded-duration channel (57), which lands in minutes. See [setRoleKeysInOrder].
     */
    private fun mjTierAProfileName(): String =
        preferences.get(StringKey.ApsAutoIsfMjTierAProfileName).trim()
            .ifEmpty { preferences.get(StringKey.ApsAutoIsfLowTierCProfileName).trim() }

    /** True while MJ is "MJ active", "MJ2", "MJ3" or "MJ4" (automation states on). */
    private fun mjTierLimitOn(): Boolean {
        if (!preferences.get(BooleanKey.AutomationStatesEnabled)) return false
        val store = states()
        return store.inState("MJ", "MJ active") || store.inState("MJ", "MJ2") || store.inState("MJ", "MJ3")
    }

    /** The letter of [name]: 0 = A, 1 = B, 2 = C, on the Standard ladder first, then the Low ladder. -1 when on neither. */
    private fun tierIndexOf(name: String): Int {
        val standard = ladderIndexOf(name.trim(), standardLadderNames())
        return if (standard >= 0) standard else ladderIndexOf(name.trim(), lowLadderNames())
    }

    /**
     * 2026-12-04, per explicit request: while MJ is on (see [mjTierLimitOn]) no switch goes up to a tier B or C profile, Standard or
     * Low. A step down, or a switch at the same letter as the running profile, is still allowed.
     */
    private suspend fun mjBlocksTierUp(name: String): Boolean {
        if (!mjTierLimitOn()) return false
        val target = tierIndexOf(name)
        if (target < 1) return false
        return target > tierIndexOf(profileFunction.getOriginalProfileName())
    }

    // mg/dL over about five minutes, from the Libre raw value stored in GV.noise.
    // FastRise sizing and the night FastRise skip use the smoothed UKF change instead.
    // This unsmoothed value is the early-morning reversal check. Null when the raw value is missing.
    /**
     * HP1 for this cycle, saved for the later-dose HP1 checks, and the StepBrakesOff / HighFastRise flags with their note.
     * Moved out of invoke() on 2026-11-26: invoke() had reached the JVM 64 KB method limit ("Method too large" on Android).
     */
    private suspend fun updateHp1AndStepBrakes(now: Long, glucoseStatus: GlucoseStatus, iob: Double, cob: Double): Double? {
        // MJoff block 3 and the tier A switch back only use these while MJ stays on (2026-12-15)
        if (!preferences.get(BooleanKey.AutomationStatesEnabled) || !states().inState("MJ", "MJ3"))
            preferences.put(LongNonKey.ApsAutoIsfMoreMjMj3At, 0L)
        if (!mjTierLimitOn()) preferences.put(LongNonKey.ApsAutoIsfMjStandardSwitchAt, 0L)
        applyMjStandardTierA()   // before the steroid check, which reads Standard tier A
        syncSteroidTierC()   // 2026-12-05: Steroids use tier C
        steroidTierProfileRunning()   // 2026-11-27: refreshes steroidProfileRunningNow once a loop, outside invoke() (JVM method size)
        val hp1Now = rawDelta5MinMgdl(now)?.let {
            hypoPrediction2Mmol(glucoseStatus.glucose, glucoseStatus.shortAvgDelta, it, iob, cob)
        }
        preferences.put(LongNonKey.ApsAutoIsfLastCycleHp1At, 0L)
        if (hp1Now != null && hp1Now.isFinite()) {
            preferences.put(LongNonKey.ApsAutoIsfLastCycleHp1MilliMmol, (hp1Now * 1000.0).toLong())
            preferences.put(LongNonKey.ApsAutoIsfLastCycleHp1At, glucoseStatus.date)
        }
        highFastRiseNow = glucoseStatus.glucose > 153.1 /* 8.5 mmol */ && glucoseStatus.delta >= 3.6 /* 0.2 mmol */ &&
            glucoseStatus.shortAvgDelta >= 2.7 /* 0.15 mmol */
        val hp1Release = hp1Now != null && hp1Now.isFinite() && hp1Now > 7.0 && glucoseStatus.glucose > 144.1 /* 8.0 mmol */
        stepBrakesOffNow = hp1Release || highFastRiseNow
        determineBasalAutoISF.stepBrakesOff = stepBrakesOffNow
        determineBasalAutoISF.stepBrakesOffNote = when {
            hp1Release      -> "StepBrakesOff (HP ${decimals(hp1Now ?: 0.0, 1)}, BG ${decimals(glucoseStatus.glucose / 18.0182, 1)}). "
            highFastRiseNow -> "StepBrakesOff (fast rise ${decimals(glucoseStatus.delta / 18.0182, 2)}, BG ${decimals(glucoseStatus.glucose / 18.0182, 1)}). "
            else            -> ""
        }
        return hp1Now
    }

    private suspend fun rawDelta5MinMgdl(now: Long): Double? {
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 7 * 60 * 1000L, now, ascending = false)
        if (readings.size < 2) return null
        val newest = readings[0].noise ?: return null
        val fiveMinAgo = now - 5 * 60 * 1000L
        val reference = readings.minByOrNull { abs(it.timestamp - fiveMinAgo) } ?: return null
        if (reference.timestamp == readings[0].timestamp) return null
        val previous = reference.noise ?: return null
        return newest - previous
    }

    // One-minute Libre raw change, mg/dL. Null when the raw value is missing.
    private suspend fun rawDelta1MinMgdl(now: Long): Double? {
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 3 * 60 * 1000L, now, ascending = false)
        if (readings.size < 2) return null
        val newest = readings[0].noise ?: return null
        val oneMinAgo = now - 60_000L
        val reference = readings.minByOrNull { abs(it.timestamp - oneMinAgo) } ?: return null
        if (reference.timestamp == readings[0].timestamp) return null
        val previous = reference.noise ?: return null
        return newest - previous
    }

    // 15-minute Libre raw change, scaled to mg/dL per five minutes. Null when the raw value is missing.
    private suspend fun rawDelta15MinMgdl(now: Long): Double? {
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 17 * 60 * 1000L, now, ascending = false)
        if (readings.size < 2) return null
        val newest = readings[0].noise ?: return null
        val fifteenMinAgo = now - 15 * 60 * 1000L
        val reference = readings.minByOrNull { abs(it.timestamp - fifteenMinAgo) } ?: return null
        if (reference.timestamp == readings[0].timestamp) return null
        val previous = reference.noise ?: return null
        return (newest - previous) / 3.0
    }

    // mg/dL per five minutes, from the two newest calibrated values.
    private suspend fun aapsDelta1MinMgdl(now: Long): Double? {
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 3 * 60 * 1000L, now, ascending = false)
        if (readings.size < 2) return null
        val minutes = (readings[0].timestamp - readings[1].timestamp) / 60_000.0
        if (minutes <= 0.0) return null
        return (readings[0].value - readings[1].value) / minutes * 5.0
    }

    /**
     * Copies this loop's AutoISF numbers onto the result Nightscout stores.
     * A client builds its history row from these fields and from the reason lines.
     * Delta, SDelta and LDelta are in the phone's glucose units. bg_acce and target stay in mg/dL.
     */
    private fun attachAutoIsfForNightscout(
        rt: RT,
        factors: AutoIsfFactors,
        ukfRawMgdl: Double,
        iobThEffective: Double,
        targetMgdl: Double,
        uamCarbImpact: Double,
        smbDeliveryRatio: Double,
        acceIsfWeight: Double,
        ppIsfWeight: Double,
        fslCalSlope: Double,
        cob: Double,
        basal: Double,
        profile: OapsProfileAutoIsf,
        profilePercentage: Int,
        profileTier: String = "",
    ) {
        rt.autoIsfAcce = factors.acceIsf
        rt.autoIsfBg = factors.bgIsf
        rt.autoIsfPp = factors.ppIsf
        rt.autoIsfDura = factors.duraIsf
        rt.autoIsfFinal = factors.finalIsf
        rt.autoIsfUkfRawBgl = ukfRawMgdl
        // The states go out with the result, so a client shows the real current ones (2026-10-21)
        if (preferences.get(BooleanKey.AutomationStatesEnabled)) {
            val current = preferences.get(StringNonKey.AutomationCurrentStates)
            val values = preferences.get(StringNonKey.AutomationStateValues)
            if (values.isNotBlank() && values != "{}") {
                rt.automationStatesCurrent = current
                rt.automationStatesValues = values
            }
        }
        val shown = { mgdl: Double -> round(convert_bg_to_units(mgdl, profile), 2) }
        rt.reason.append("Delta: ${shown(factors.delta)} ;")
        rt.reason.append("SDelta: ${shown(factors.shortAvgDelta)} ;")
        rt.reason.append("LDelta: ${shown(factors.longAvgDelta)} ;")
        rt.reason.append("bg_acce: ${round(factors.bgAcceleration, 2)} ;")
        rt.reason.append("SMB delivery ratio: ${round(smbDeliveryRatio, 2)} ;")
        rt.reason.append("iobThEffectiveU: ${round(iobThEffective, 2)} ;")
        // 2027-01-01, per explicit request: a client cannot work the offset band out for itself, so the master sends it.
        // The v3 app has written this for a while and its clients read it the same way.
        // 2027-01-01, per explicit request: in the user's glucose units, through [convert_bg], not mg/dL. The 3426 master
        // writes this same token in display units, and a client cannot tell which master wrote a reason, so the two have to
        // agree. Written as mg/dL it read 104.5 where 3426 read 5.8, and a reader that divides by 18 to get units turned
        // 3426's 5.8 into 0.3.
        rt.reason.append("targetBgOffset: ${convert_bg(determineBasalAutoISF.lastTargetBgOffsetMgdl)} ;")
        rt.reason.append("FslCalSlope: ${round(fslCalSlope, 2)} ;")
        rt.reason.append("AcceIsfWeight: ${round(acceIsfWeight, 2)} ;")
        rt.reason.append("ppIsfWeight: ${round(ppIsfWeight, 2)} ;")
        rt.reason.append("uamCarbImpact: ${round(uamCarbImpact, 2)} ;")
        rt.reason.append("mealCOB: ${round(cob, 1)} ;")
        rt.reason.append("basalRate: ${round(basal, 2)} ;")
        rt.reason.append("targetMgdl: ${round(targetMgdl, 1)} ;")
        // 2026-12-06, per explicit request: a client reads this into its loop row for the graph pill
        if (profileTier.isNotBlank()) rt.reason.append("ProfTier: $profileTier ;")
        // Display-only text, the same names the 3426 master writes, so a client shows the same detail from either
        // master. Nothing here feeds the dosing.
        val deltaAccl = if (kotlin.math.abs(factors.shortAvgDelta) == 0.0) 0.0
        else 100 * round((factors.delta - factors.shortAvgDelta) / kotlin.math.abs(factors.shortAvgDelta), 2)
        rt.reason.append("delta_accl: ${round(deltaAccl, 1)} ;")
        rt.reason.append("profile_percentage: $profilePercentage ;")
        rt.reason.append("TwilightTimeDec: 8 ;")
        rt.reason.append("applyWeights=${preferences.get(BooleanKey.ApsUseAutoIsfWeights)} ;;")
        rt.reason.append("iobThUser is ${preferences.get(IntKey.ApsAutoIsfIobThPercent)} ;;")
        rt.reason.append("bgAccel_ISF_weight is ${round(acceIsfWeight, 2)} ;;")
        rt.reason.append("dura_ISF_weight is ${round(dura_ISF_weight, 2)} ;;")
        rt.reason.append("higher_ISFrange_weight is ${round(higher_ISFrange_weight, 2)} ;;")
        rt.reason.append("pp_ISF_weight is ${round(ppIsfWeight, 2)} ;;")
    }

}

/** The four AutoISF factors from one call of autoISF, when that call actually worked them out. */
/**
 * DuraCap (2026-10-21, per explicit request), the same rule as the 3426 loop phone. True when dura is the largest factor
 * and above 1.2, BG is under 6.8 mmol, BG has been flat for 15 minutes ([flatSince]), COB is under 5 g and IOB is at
 * least 1.0 U. Then the loop gives no SMB and no temp basal above the profile basal.
 *
 * Checked against 9 Sep - 21 Oct Client data: 55 times, 2.5 U of SMB and 2.1 U of extra temp basal held back in six weeks.
 * Of the 11 times BG went over 9.0 in the next 3 hours, insulin was held back in only 3 (0.3-0.55 U each). On 21 Oct it
 * would have held back 0.4 U of SMB and 0.4 U of temp basal before a 3.5 low. The dura IOB taper starts only at 1.5 U.
 *
 * While [walking] (the walking test of [activityFactor]) the BG limit is 9.0 mmol instead of 6.8 (2026-10-24, per explicit
 * request). 24 Oct Live: at the start of a walk, dura about 1.9 at a flat 7.4-7.7 gave 1.1 U of SMB and a 1 U/h temp in 15
 * minutes, then BG fell to 4.3.
 */
internal fun duraFlatCapRule(
    factors: AutoIsfFactors, bgMgdl: Double, iob: Double, cob: Double, flatSince: Long, now: Long, walking: Boolean = false
): Boolean {
    val dura = factors.duraIsf
    val bgLimit = if (walking) 162.2 /* 9.0 mmol */ else 122.5 /* 6.8 mmol */
    return dura > 1.2 && dura >= maxOf(factors.acceIsf, factors.bgIsf, factors.ppIsf) &&
        bgMgdl < bgLimit &&
        cob < 5.0 &&
        iob >= 1.0 &&
        flatSince > 0L && now - flatSince >= 15 * 60_000L
}

class AutoIsfFactors {
    var recorded: Boolean = false
    var acceIsf: Double = 1.0
    var bgIsf: Double = 1.0
    var ppIsf: Double = 1.0
    var duraIsf: Double = 1.0
    var finalIsf: Double = 1.0
    var glucose: Double = 0.0
    var delta: Double = 0.0
    var shortAvgDelta: Double = 0.0
    var longAvgDelta: Double = 0.0
    var bgAcceleration: Double = 0.0

    fun record(
        acce: Double,
        bg: Double,
        pp: Double,
        dura: Double,
        finalFactor: Double,
        status: GlucoseStatusAutoIsf,
    ) {
        recorded = true
        acceIsf = acce
        bgIsf = bg
        ppIsf = pp
        duraIsf = dura
        finalIsf = finalFactor
        glucose = status.glucose
        delta = status.delta
        shortAvgDelta = status.shortAvgDelta
        longAvgDelta = status.longAvgDelta
        bgAcceleration = status.bgAcceleration
    }
}

/** How long after its SMS a CarePortal note may still take that SMS text (see carePortalNote) */
private const val NOTE_SMS_PAIR_MS = 10_000L

/** acce_ISF never goes below this (2026-12-12, see [flooredAcceIsf]). */
internal const val ACCE_ISF_MIN = 0.6

/** The brake from a short BG dip may raise the ISF at most 1 / [ACCE_ISF_MIN] times; it can no longer go negative. */
internal fun flooredAcceIsf(acceIsf: Double): Double = max(acceIsf, ACCE_ISF_MIN)
