package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.keys.time.AppTimeZone
import android.content.Context
import android.content.Intent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.content.pm.PackageManager
import android.icu.util.Calendar
import android.util.Base64
import android.view.Display
import androidx.collection.LongSparseArray
import androidx.collection.forEach
import androidx.core.net.toUri
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreference
import app.aaps.core.data.aps.SMBDefaults
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.AIV
import app.aaps.core.data.model.BCR
import app.aaps.core.data.model.FAST_CARBS_BLOCK_MINUTES
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SC
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.aps.APS
import app.aaps.core.interfaces.aps.ProfileRoleSynchronizer
import app.aaps.core.interfaces.aps.configuredRoleRung
import app.aaps.core.interfaces.aps.configuredProfileRole
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.AutosensResult
import app.aaps.core.interfaces.aps.CurrentTemp
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.aps.GlucoseStatusAutoIsf
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.OapsProfileAutoIsf
import app.aaps.core.interfaces.aps.ROLE_HOLD_ACTIVITY
import app.aaps.core.interfaces.aps.ROLE_HOLD_DAY_FLOOR
import app.aaps.core.interfaces.aps.ROLE_HOLD_NIGHT_FLOOR
import app.aaps.core.interfaces.aps.ROLE_HOLD_REDUCTION
import app.aaps.core.interfaces.aps.ROLE_HOLD_STUCK_HIGH
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.aps.RoleHold
import app.aaps.core.interfaces.aps.roleHoldText
import app.aaps.core.utils.LiveStepsMirror
import app.aaps.core.interfaces.automation.AutomationStateInterface
import app.aaps.core.interfaces.bgQualityCheck.BgQualityCheck
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.notifications.Notification
import app.aaps.core.interfaces.notifications.NotificationUserMessage
import app.aaps.core.interfaces.protection.ExportPasswordDataStore
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.profiling.Profiler
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.queue.Callback
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventAPSCalculationFinished
import app.aaps.core.interfaces.rx.events.EventAnyDeskLaunchRequested
import app.aaps.core.interfaces.rx.events.EventAutoIsfDirectTtCode
import app.aaps.core.interfaces.rx.events.EventMjUserAction
import app.aaps.core.interfaces.rx.events.EventNetworkChange
import app.aaps.core.interfaces.rx.events.EventSteroidUserAction
import app.aaps.core.interfaces.rx.events.EventNewNotification
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.smsCommunicator.Sms
import app.aaps.core.interfaces.smsCommunicator.SmsCommunicator
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.interfaces.stats.TddCalculator
import app.aaps.core.interfaces.utils.NoteTimestampAllocator
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.IntentKey
import app.aaps.core.keys.LongKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.extensions.asAnnouncement
import app.aaps.core.objects.extensions.asSettingsExport
import app.aaps.core.objects.notes.NoteSmsTexts
import app.aaps.core.objects.extensions.convertedToAbsolute
import app.aaps.core.objects.extensions.getPassedDurationToTimeInMinutes
import app.aaps.core.objects.extensions.plannedRemainingMinutes
import app.aaps.core.objects.extensions.put
import app.aaps.core.objects.extensions.store
import app.aaps.core.objects.extensions.target
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.objects.wizard.followUpRequirementMilliU
import app.aaps.core.objects.wizard.BolusWizard
import app.aaps.core.objects.wizard.delayedDoseWalkingFactor
import app.aaps.core.utils.Aaps333NewestApk
import app.aaps.core.utils.MidnightUtils
import app.aaps.core.validators.preferences.AdaptiveDoublePreference
import app.aaps.core.validators.preferences.AdaptiveIntPreference
import app.aaps.core.validators.preferences.AdaptiveIntentPreference
import app.aaps.core.validators.preferences.AdaptiveSwitchPreference
import app.aaps.core.validators.preferences.AdaptiveUnitPreference
import app.aaps.plugins.aps.OpenAPSFragment
import app.aaps.plugins.smoothing.UnscentedKalmanFilterPlugin
import app.aaps.plugins.aps.R
import app.aaps.plugins.aps.events.EventOpenAPSUpdateGui
import app.aaps.plugins.aps.events.EventResetOpenAPSGui
import app.aaps.plugins.aps.openAPS.AccelerationCalculator
import app.aaps.plugins.aps.openAPS.DeltaCalculator
import app.aaps.plugins.aps.openAPSSMB.PhoneMovementDetector
import app.aaps.plugins.aps.openAPSSMB.StepService
import com.google.gson.Gson
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.kotlin.plusAssign
import io.reactivex.rxjava3.schedulers.Schedulers
import rikka.shizuku.Shizuku
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import org.json.JSONArray


/** For this long after a carb entry, autoISF() keeps acce_ISF and pp_ISF at 1.0 or below and PersistentRiseRelease does
 *  not fire (2026-10-28, per explicit request). */
private const val MEAL_BOOST_CAP_MINUTES = 45

/**
 * How big a Tier 3 UAM boost has to be, as a share of max IOB, before its protein/fat series is scheduled as well
 * (2026-12-20, per explicit request; was a flat 1 U and Virtual pump only). A share, not a fixed number of units, so it keeps
 * step with the max IOB setting instead of drifting away from it. See insertUamTier3PseudoWizardEntry.
 *
 * 2026-12-24, per explicit request: 7.5% instead of 10%, so smaller boosts start a series as well. At a max IOB of about
 * 9.3 U the line moves from 0.93 U to 0.70 U.
 */
private const val UAM_BOOST_FPU_MAX_IOB_SHARE = 0.075

/**
 * How long the loop may ask for an automatic bolus and get none before "NoSmb" speaks, and the shortest gap between
 * two of its messages. The loop runs every five minutes, so twenty minutes is four cycles with nothing delivered.
 */
private const val NO_SMB_MINUTES = 20

/**
 * When the first part of that series is due, in minutes (2026-12-20, per explicit request). An hour, not the usual half, so
 * the first check reads what the boost itself did rather than the rise that caused it.
 */
private const val UAM_BOOST_FPU_FIRST_DELAY_MIN = 60

/** EarlyDawnSlowRise / StuckRisingSlowly: most TTs per block in any rolling 30 minutes (2026-11-28, per explicit request). */
private const val REARM_MAX = 3

/** How long after Shower12 the slow-rise blocks stay out (2026-12-17, per explicit request), the same 15 minutes the SMB cap uses. */
private const val SHOWER_BLOCK_MINUTES = 15L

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

/** With BG replay on, Live steps missing this long: Virtual loops with 0 steps instead of skipping (2026-11-07, per explicit request) */
private const val LIVE_STEPS_REPLAY_FALLBACK_MS = 2 * 60_000L

/**
 * The raw-spike check (2026-10-29, per explicit request). A raw Libre reading that jumps 0.9 mmol or more in 5 min and falls
 * back 1.5 mmol or more within the next 10 min is a sensor fault: real glucose does not do that. 28 Oct Live (sensor day 4)
 * had three: 07:39 (a shower), 16:45 and 22:51 (raw 11.1 -> 12.0 -> 9.5). In the 7 weeks before there were about 20.
 *
 * A spike opens a window of [RAW_SPIKE_WINDOW_HOURS]. In it, an acce boost is capped at 1.0 while raw rises more than twice
 * as fast as BG ([rawRisingTooFast]; calibration alone explains 1.33x), and the sensor-age Libre slope tier may apply.
 */
private const val RAW_SPIKE_WINDOW_HOURS = 6L
private const val RAW_SPIKE_JUMP_MGDL = 16.2 /* 0.9 mmol */

/** Defaults of ApsAutoIsfSmbDeliveryBaseline and ApsAutoIsfMildBoostRatio. The automatic tier step does not go below them. */
private const val SMB_BASELINE_DEFAULT = 0.14
private const val MILD_BOOST_DEFAULT = 0.20

/**
 * The IOB threshold a reduction's end puts back (2026-12-26, per explicit request). 70% is what every other "back to normal"
 * step in this file writes, UsuIP-3 included. The preference's own default is 100, which no rule here ever sets.
 */
private const val REDUCTION_IOB_TH_RESTORE = 70
private const val RAW_SPIKE_FALL_MGDL = 27.0 /* 1.5 mmol */

/** A raw spike: when it peaked, how much it jumped in 5 min and how far it fell after (negative), in mg/dL */
internal data class RawSpike(val peakAt: Long, val jumpMgdl: Double, val fallMgdl: Double)

/**
 * The newest raw spike in [raw] (time to raw mg/dL, oldest first), or null. The jump is measured from the reading 4-7 min
 * before the peak; the fall to the lowest reading in the 10 min after it.
 */
internal fun findRawSpike(raw: List<Pair<Long, Double>>): RawSpike? {
    for (i in raw.indices.reversed()) {
        val (peakAt, peak) = raw[i]
        val base = raw.subList(0, i).lastOrNull { peakAt - it.first in 4 * 60_000L..7 * 60_000L } ?: continue
        val jump = peak - base.second
        if (jump < RAW_SPIKE_JUMP_MGDL) continue
        val after = raw.subList(i + 1, raw.size).filter { it.first - peakAt <= 10 * 60_000L }
        val fall = (after.minOfOrNull { it.second } ?: continue) - peak
        if (fall <= -RAW_SPIKE_FALL_MGDL) return RawSpike(peakAt, jump, fall)
    }
    return null
}

/**
 * The shower fallback for Shower12 (2026-10-30, per explicit request): the jump half of [findRawSpike], without the fall after it,
 * which comes 10 min too late to decide on. The newest raw reading of the last 5 min that is 0.9 mmol or more above the reading
 * 4-7 min before it; the jump in mg/dL, or null. On 52 mornings of Client uploads (9 Sep - 30 Oct) Shower12 came with a raw jump
 * of 1.0-2.5 almost every time, and 13-74 steps kept it from firing on 9, 18, 21 and 25 Sep while raw jumped 1.0-1.8.
 */
internal fun findRawJump(raw: List<Pair<Long, Double>>, now: Long): Double? {
    for (i in raw.indices.reversed()) {
        val (at, value) = raw[i]
        if (now - at > 5 * 60_000L) break
        val base = raw.subList(0, i).lastOrNull { at - it.first in 4 * 60_000L..7 * 60_000L } ?: continue
        val jump = value - base.second
        if (jump >= RAW_SPIKE_JUMP_MGDL) return jump
    }
    return null
}

/**
 * Raw rising more than twice as fast as BG: the newest raw minus the raw 4-7 min before is 0.9 mmol or more, BG is rising,
 * and the raw rise is more than twice the BG [bgDeltaMgdl]. Calibration alone (slope 0.75) makes raw rise 1.33x as fast.
 */
/**
 * The raw-dip check (2026-10-29, per explicit request), for the sensor-age Libre slope tier only. It changes no automation and
 * no insulin delivery. While BG is already falling, raw drops 1.5 mmol or more in 5 min, ends 0.8 mmol or more below BG, and
 * stays down for the next 10 min (no more than 0.5 mmol back up): it goes too low too quickly and stays there. Calibration alone
 * puts BG only about 0.2 above raw at raw 4.7. In the 7 weeks of Client uploads to 29 Oct this was 11 times on 7 days, among
 * them 28 Oct 19:58 (day 4: BG 7.0, raw 4.9, -2.0 in 5 min). A drop of 0.9 without the other two was 193 times on 45 days.
 * Dips between 22:30 and 07:30 are taken as compression lows (lying on the sensor), which say nothing about its calibration, so
 * they do not count ([inCompressionHours]).
 */
internal data class RawDip(val bottomAt: Long, val dropMgdl: Double, val underBgMgdl: Double)

private const val RAW_DIP_DROP_MGDL = 27.0 /* 1.5 mmol */
private const val RAW_DIP_UNDER_BG_MGDL = 14.4 /* 0.8 mmol */
private const val RAW_DIP_STAYS_MGDL = 9.0 /* 0.5 mmol */

/** The newest raw dip in [readings] (time, BG mg/dL, raw mg/dL; oldest first), or null */
internal fun findRawDip(readings: List<Triple<Long, Double, Double>>): RawDip? {
    for (i in readings.indices.reversed()) {
        val (bottomAt, bottomBg, bottom) = readings[i]
        // The 10 min after must be there in full, and none of it more than 0.5 mmol back up
        val after = readings.subList(i + 1, readings.size).filter { it.first - bottomAt <= 10 * 60_000L }
        if (after.isEmpty() || after.last().first - bottomAt < 9 * 60_000L) continue
        if (after.maxOf { it.third } > bottom + RAW_DIP_STAYS_MGDL) continue
        val startIndex = readings.subList(0, i).indexOfLast { bottomAt - it.first in 4 * 60_000L..7 * 60_000L }
        if (startIndex < 0) continue
        val (startAt, startBg, start) = readings[startIndex]
        val drop = start - bottom
        if (drop < RAW_DIP_DROP_MGDL || bottomBg - bottom < RAW_DIP_UNDER_BG_MGDL) continue
        // BG already falling before the drop
        val earlier = readings.subList(0, startIndex).lastOrNull { startAt - it.first in 4 * 60_000L..12 * 60_000L } ?: continue
        if (earlier.second <= startBg) continue
        return RawDip(bottomAt, drop, bottomBg - bottom)
    }
    return null
}

/** 22:30 to 07:30, when a dip that bounces back is most likely a compression low. [minuteOfDay] is local time. */
internal fun inCompressionHours(minuteOfDay: Int): Boolean = minuteOfDay >= 22 * 60 + 30 || minuteOfDay < 7 * 60 + 30

internal fun rawRisingTooFast(raw: List<Pair<Long, Double>>, bgDeltaMgdl: Double): Boolean {
    val (now, latest) = raw.lastOrNull() ?: return false
    val before = raw.lastOrNull { now - it.first in 4 * 60_000L..7 * 60_000L } ?: return false
    val rawDelta = latest - before.second
    return bgDeltaMgdl > 0.0 && rawDelta >= RAW_SPIKE_JUMP_MGDL && rawDelta > 2.0 * bgDeltaMgdl
}

// Which delta test StuckRisingSlowly uses (2026-10-06, per explicit request): it used to ask "was a delayed bolus delivered
// in the last hour", which is not a meal event at all. It now reads the same meal-event age as every other "bolus ago"
// test (minutesSinceLastMealEvent(): carb age, or the last manual bolus age while extended carbs are active; delayed, split
// and FPU doses never count). While that meal is 40-59 min old (the rule already needs >= 40) the wider 0.15-0.35 mmol
// delta bands are allowed as well as the gentle test; from 60 min on only the gentle test applies.
internal fun slowRiseWideBandsApply(mealAgeMinutes: Int?): Boolean = mealAgeMinutes != null && mealAgeMinutes < 60

/** Native slow-rise numeric conditions with strict step limits; glucose inputs are mg/dL.
 *  The gentle test (all three deltas positive but under 0.15mmol -- EarlyDawnSlowRise's "just starting to climb") is always
 *  accepted. Unless [gentleDeltasOnly] is set, the wider test (all three deltas in one common band of 0.15-0.25, 0.20-0.30
 *  or 0.25-0.35mmol) is accepted too. The caller sets [gentleDeltasOnly] from slowRiseWideBandsApply(meal age).
 *  IOB floor 0.4 U since 2026-12-17, per explicit request (was 0.8): over the 8 mornings to 17 Dec the median morning IOB was
 *  0.39 U, so the 0.8 floor passed only 27% of loop runs; 0.4 passes 48%. */
internal fun slowRiseCriteriaMet(
    bg: Double, delta: Double, shortDelta: Double, longDelta: Double,
    cob: Double, iob: Double, steps60: Int?, steps180: Int?,
    bolusAgeMinutes: Int?, carbAgeMinutes: Int?,
    gentleDeltasOnly: Boolean = false
): Boolean {
    if (listOf(bg, delta, shortDelta, longDelta, cob, iob).any { !it.isFinite() }) return false
    if (bg !in (6.0 * 18.0)..(9.0 * 18.0) || cob !in 0.0..8.0 || iob !in 0.4..6.0) return false
    if (steps60 == null || steps60 !in 0 until 600 || steps180 == null || steps180 !in 0 until 1000) return false
    if (bolusAgeMinutes?.let { it >= 40 } != true && carbAgeMinutes?.let { it >= 40 } != true) return false
    val gentle = delta > 0.0 && shortDelta >= 0.0 && longDelta >= -0.5 && delta < 2.7 && shortDelta < 2.7 && longDelta < 2.7
    if (gentle || gentleDeltasOnly) return gentle
    // All deltas must fit one common band, not independently fit the full 0.15–0.35 range.
    return listOf(0.15 to 0.25, 0.20 to 0.30, 0.25 to 0.35).any { (low, high) ->
        listOf(delta, shortDelta, longDelta).all { it >= low * 18.0 && it <= high * 18.0 }
    }
}

@Singleton
open class OpenAPSAutoISFPlugin @Inject constructor(
    aapsLogger: AAPSLogger,
    private val rxBus: RxBus,
    private val constraintsChecker: ConstraintsChecker,
    rh: ResourceHelper,
    private val profileFunction: ProfileFunction,
    private val profileUtil: ProfileUtil,
    private val config: Config,
    private val activePlugin: ActivePlugin,
    private val iobCobCalculator: IobCobCalculator,
    private val hardLimits: HardLimits,
    private val preferences: Preferences,
    protected val dateUtil: DateUtil,
    private val processedTbrEbData: ProcessedTbrEbData,
    private val persistenceLayer: PersistenceLayer,
    private val glucoseStatusProvider: GlucoseStatusProvider,
    private val bgQualityCheck: BgQualityCheck,
    private val uiInteraction: UiInteraction,
    private val determineBasalAutoISF: DetermineBasalAutoISF,
    private val profiler: Profiler,
    private val glucoseStatusCalculatorAutoIsf: GlucoseStatusCalculatorAutoIsf,
    private val apsResultProvider: Provider<APSResult>,
    private val tddCalculator: TddCalculator,
    private val context: Context,
    private val importExportPrefs: ImportExportPrefs,
    private val exportPasswordDataStore: ExportPasswordDataStore,
    private val ukfSmoothing: UnscentedKalmanFilterPlugin,
    private val deltaCalculator: DeltaCalculator,
    private val accelerationCalculator: AccelerationCalculator,
    private val loop: Loop,
    private val liveStepsMirror: LiveStepsMirror
) : PluginBase(
    PluginDescription()
        .mainType(PluginType.APS)
        .fragmentClass(OpenAPSFragment::class.java.name)
        .pluginIcon(app.aaps.core.ui.R.drawable.ic_generic_icon)
        .pluginName(R.string.openaps_auto_isf)
        .shortName(R.string.autoisf_shortname)
        .preferencesId(PluginDescription.PREFERENCE_SCREEN)
        .preferencesVisibleInSimpleMode(false)
        .showInList { config.APS && config.isEngineeringMode() && config.isDev() }
        .description(R.string.description_auto_isf),
    aapsLogger, rh
), APS, PluginConstraints, ProfileRoleSynchronizer {

    private var bgAcce: Double = 0.0  // <-- here
    // True from the low battery SMS until the battery is reported above 1% again, so the SMS goes out once per episode
    private var lowBatteryWarned = false
    // Battery level the Batt10% check saw last loop (null until the phone has reported it), for its "falling" test
    private var batt10LastSeen: Int? = null
    // Added 2026-08-24: same one-cycle-stale carry pattern as bgAcce just above -- acce_ISF (autoIsfValues.acceIsf)
    // is only computed AFTER determine_basal() runs each cycle (it depends on this cycle's own fit_corr/
    // bgAccel_ISF_weight, computed later in invoke()), so the determine_basal() call site reads last
    // cycle's value here, and it's overwritten with this cycle's real value right after it's computed.
    // Feeds tier3AcceIsfObservedThisCycle only (observation-only, no dosing) -- see that flag's own doc
    // comment in DetermineBasalAutoISF.kt.
    private var lastAcceIsf: Double = 1.0
    // Comparison-only UKF1 parabola / hypothetical acce_ISF from the last invoke() cycle. Written
    // into RT.reason so Live AIV/UKFcheck can see it; does not feed dosing. See the Live+Virtual
    // Ukf1DeltaMetrics block in invoke().
    private var lastUkf1BgAcceleration: Double = 0.0
    private var lastUkf1AcceIsf: Double = 1.0
    // Added 2026-08-28: timestamp latch for EveningIobCeiling/NightIobCeiling's COB-sustained
    // relaxation (see those blocks' own doc comments). 0L = "not currently sustained". Set once
    // when mealCOB first crosses the sustained-COB threshold, left alone while it stays above
    // that threshold, reset to 0L the moment it drops back below -- same latch-timestamp shape as
    // lastRunTimestamps/lastTier3AcceIsfObservationTimestamp elsewhere in this file, just for a
    // condition rather than a throttle.
    private var cobSustainedSinceTimestamp: Long = 0L
    @Inject lateinit var automationStateService: AutomationStateInterface
    @Inject lateinit var smsCommunicator: SmsCommunicator
    @Inject lateinit var receiverStatusStore: app.aaps.core.interfaces.receivers.ReceiverStatusStore
    @Inject lateinit var bolusWizardProvider: Provider<BolusWizard>
    @Inject lateinit var commandQueue: CommandQueue

    // last values
    override var lastAPSRun: Long = 0
    override val algorithm = APSResult.Algorithm.AUTO_ISF
    override var lastAPSResult: APSResult? = null
    // Captured at the end of each cycle (see determine_basal()'s result handling below), for coded
    // automations that run BEFORE determine_basal() this same cycle (everything above roughly line
    // 7600) and so can only ever see LAST cycle's insulinReq, never the current one -- lastAPSResult
    // itself is unusable for this because it gets nulled at the top of invoke() before those
    // automations run. One cycle (~1 min) old is fine for anything gated on a sustained condition,
    // e.g. OldPodInsReqBoost below. Null until the first successful determine_basal() call.
    private var lastCycleInsulinReq: Double? = null
    private var consoleError = mutableListOf<String>()
    private var consoleLog = mutableListOf<String>()
    // Persists across loop cycles (plugin is a singleton) so the "dura_ISF IOB taper" Script Debug
    // line always shows *something* -- last engagement time/IOB/factor if it's ever fired, "never" if
    // not -- rather than only appearing on the cycle it actually engages and being silent/absent the
    // rest of the time.
    // PoorResponseRescue's dose anchor: timestamp + BG + SDelta of the most recent >=0.6U
    // BolusGiven/BMild/UamBst delivery (not any 0.6U SMB). Latched every cycle from last cycle's
    // autoIsfValues.smbDelivered/.timestamp (same one-cycle-stale carry-forward as bgAcce/
    // lastAcceIsf/lastCycleInsulinReq -- smbDelivered for THIS cycle isn't known until after
    // determine_basal() returns). 0L = no qualifying dose latched yet. lastBigDoseSDeltaMgdl is
    // the shortAvgDelta at latch time, for the Stage 1/2 "no deceleration" check.
    private var lastBigDoseTimestamp: Long = 0L
    private var lastBigDoseBgMgdl: Double = 0.0
    private var lastBigDoseSDeltaMgdl: Double = 0.0
    private var lastDuraTaperTimestamp: Long = 0L
    private var lastDuraTaperInfo: String = ""

    // DuraCap: since when BG has been flat (delta and short delta both at most +0.1 mmol per 5 min). 0 = not flat now.
    // In memory only: after a restart the cap needs 15 flat minutes again before it acts, which is the safe direction.
    private var duraFlatSince: Long = 0L
    private var duraCapWasActive: Boolean = false

    // Steps arrow (2026-10-29, per explicit request): set by autoISF() each cycle, handed to determine_basal by invoke().
    // How much more insulin the loop would have asked for without the step activity ratio and the dura walking half.
    private var stepInsulinMultiplier: Double = 1.0
    // TodOffsetsZero's own sustained-duration tracking -- see that block's doc comment. 0L means "not
    // currently in a continuously-true streak"; set once when the streak starts, cleared the moment the
    // condition goes false again, so a flickering condition never accumulates partial credit.
    private var todOffsetNegClearSince: Long = 0L
    private var todOffsetPosClearSince: Long = 0L
    private var virtualPseudoWizardLastStatus: String = "never fired"
    // Set in applyBMildOutcomeFactors / Giv3; Usual2/CarbsTHoff/NightAcce/SemiTwilight skip their
    // same-cycle live-SMBdel restore so they do not undo a boost that just applied (TT not visible
    // until the next loop). Hypo restores (Set50/Skittles) still force baseline.
    private var smbDeliveryBoostedThisCycle: Boolean = false
    val autoIsfVersion = "3.2.1"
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
    // 2026-10-03: time-based hold on a boosted SMB delivery ratio, set by StuckHighRescue [ratio] (30 min) and the night
    // StuckRisingSlowly boost (6 min). DelOff normally resets the ratio the moment no TT is active, but 3 Oct 23:20 Live a
    // StuckHighRescue 30-min TT was cancelled ~13 s after creation by an unidentified automation, so its boost lasted ~1 min.
    // While this is in the future DelOff defers regardless of TT state (see DelOff). In-memory only: a restart drops the hold
    // and DelOff resets to baseline as before.
    private var smbBoostHoldUntilMs = 0L
    private val smb_delivery_ratio_min; get() = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatioMin)
    private val smb_delivery_ratio_max; get() = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatioMax)
    private val smb_delivery_ratio_bg_range
        get() = if (preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatioBgRange) < 10.0) preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatioBgRange) * GlucoseUnit.MMOLL_TO_MGDL else preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatioBgRange)
    val smbMaxRangeExtension; get() = preferences.get(DoubleKey.ApsAutoIsfSmbMaxRangeExtension)
    // Tier 3 "UAM Boost" -- see DoubleKey/BooleanKey's own doc comments for the Boost-in-AAPS_3.4
    // porting notes. boost_scale is intentionally the raw, unscaled preference value here;
    // DetermineBasalAutoISF.kt applies the live profile-percentage scaling itself.
    // VirtualPump-only restriction REMOVED 2026-08-27 per explicit instruction, after a full day of
    // real Virtual data validated the combined gate (bmildFiredThisCycle-triggered, IOB-ceiling and
    // boost_scale-bounded, passing through every shared downstream SMB safety modifier -- stacking
    // trim, cumulative 10/30-min caps, sub-7.5mmol cooldown, recent-low rebound) behaving as intended:
    // two real same-cycle BMild+UamBst coincidences the same evening the throttle-reuse fix (see that
    // fix's own commit) made the gate reachable at all. Originally VirtualPump-only per explicit
    // request (matching the original reference code's own commented-out intent -- "and VirtualPump
    // tru[e]" -- before this preference existed): untested Tier 3 dosing logic must not be able to
    // fire on a real pump. That precondition -- "untested" -- no longer holds.
    private val uamBoostActive; get() = preferences.get(BooleanKey.ApsAutoIsfUamBoostEnabled)
    private val uamBoostMaxBolus
        get() = preferences.get(DoubleKey.ApsAutoIsfUamBoostMaxBolus)
            .coerceIn(DoubleKey.ApsAutoIsfUamBoostMaxBolus.min, DoubleKey.ApsAutoIsfUamBoostMaxBolus.max)
    private val uamBoostMaxIobPercent; get() = preferences.get(DoubleKey.ApsAutoIsfUamBoostMaxIobPercent)
    private val uamBoostScale; get() = preferences.get(DoubleKey.ApsAutoIsfUamBoostScale)
    // Calculated, not a separate setting, 2026-08-18 per explicit request: the reference project's
    // Boost_InsulinReq is a 0-100% GUI value, while this codebase's own smb_delivery_ratio is the
    // equivalent concept on a 0-1.0 scale (e.g. 0.6 == 60%) -- deriving one from the other keeps them
    // always in lockstep instead of needing separate tuning. smb_delivery_ratio is the BASE ratio
    // (ApsAutoIsfSmbDeliveryRatio, default 0.2), not smb_delivery_ratio_min/_max.
    private val uamBoostInsulinReqPct; get() = smb_delivery_ratio * 100
    private val enableSMB_EvenOn_OddOff_always; get() = preferences.get(BooleanKey.ApsAutoIsfSmbOnEvenTarget) // for profile target
    val iobThresholdPercent; get() = preferences.get(IntKey.ApsAutoIsfIobThPercent)
    private val exerciseMode; get() = SMBDefaults.exercise_mode
    private val highTemptargetRaisesSensitivity; get() = preferences.get(BooleanKey.ApsAutoIsfHighTtRaisesSens)
    val mgdlHalfBasalExerciseTarget; get() = preferences.get(UnitDoubleKey.ApsAutoIsfHalfBasalExerciseTarget) * if (profileFunction.getUnits() == GlucoseUnit.MMOL) GlucoseUnit.MMOLL_TO_MGDL else 1.0
    val normalTarget = 100
    val calibrationDuration = preferences.get(IntKey.FslCalibrationDuration)
    private val minutesClass; get() = if (preferences.get(IntKey.ApsMaxSmbFrequency) == 1) 6L else 30L  // ga-zelle: later get correct 1 min CGM flag from glucoseStatus ? ... or from apsResults?
    private val disposable = CompositeDisposable()
    private val mjUserActionDisposable = CompositeDisposable()
    @Volatile private var pendingDirectTtCode: Double? = null
    @Volatile private var directTtCodeMatchActive = false
    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode != ShizukuAaps333Installer.REQUEST_CODE) return@OnRequestPermissionResultListener
        if (grantResult == PackageManager.PERMISSION_GRANTED) installNewestAaps333Apk("shizuku-granted")
        else {
            addCarePortalNote("ApkNg")
            sendSms("Shizuku APK install: permission denied")
        }
    }

    // create array for key AutoISF results with defaults
    var autoIsfValues = AIV(
        timestamp = 0L,
        acceIsf = 1.0,
        bgIsf = 1.0,
        ppIsf = 1.0,
        driftIsf = 1.0,
        duraIsf = 1.0,
        finalIsf = 1.0,
        iobThEffective = 0.0
    )

    // Use one timestamped NS sample for the whole invocation. Never use local steps or an
    // unlabelled APSResult as a substitute while mirroring. Missing buckets stay null in the
    // sample and diagnostics; legacy numeric dosing inputs receive 0 when unavailable.
    private var liveStepsForCycle: LiveStepsMirror.Sample? = null
    /** When this phone first found Live steps missing or stale (0 = they are fresh); see the BG-replay fallback in invoke() */
    private var liveStepsMissingSince = 0L
    private var liveStepsFallbackNotified = false

    // Published text belongs to an invocation, never to a later NS update or UI refresh.
    @Volatile var stepsCalculationSummary: String = ""
        private set
    /**
     * Morning UAM boost cap (2026-12-15): true when no steps were counted since 03:00 today. With no step rows at all it is
     * also true (the phone was not moved). On the Virtual pump with live steps the local step rows are not real, so false.
     */
    private fun noStepsSinceThreeAm(): Boolean {
        if (useLiveStepsOnVirtual()) return false
        val now = dateUtil.now()
        val threeAm = AppTimeZone.calendar().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 3)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        if (threeAm > now) return false
        return persistenceLayer.getStepsCountFromTimeToTime(threeAm, now).none { it.steps5min > 0 }
    }

    private fun useLiveStepsOnVirtual() =
        preferences.get(BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual) && activePlugin.activePump is VirtualPump

    private val recentSteps5Minutes; get() = if (useLiveStepsOnVirtual()) liveStepsForCycle?.steps(5) ?: 0 else StepService.getRecentStepCount5Min()
    private val recentSteps10Minutes; get() = if (useLiveStepsOnVirtual()) liveStepsForCycle?.steps(10) ?: 0 else StepService.getRecentStepCount10Min()
    private val recentSteps15Minutes; get() = if (useLiveStepsOnVirtual()) liveStepsForCycle?.steps(15) ?: 0 else StepService.getRecentStepCount15Min()
    private val recentSteps30Minutes; get() = if (useLiveStepsOnVirtual()) liveStepsForCycle?.steps(30) ?: 0 else StepService.getRecentStepCount30Min()
    private val recentSteps60Minutes; get() = if (useLiveStepsOnVirtual()) liveStepsForCycle?.steps(60) ?: 0 else StepService.getRecentStepCount60Min()
    private val recentSteps180Minutes; get() = if (useLiveStepsOnVirtual()) liveStepsForCycle?.steps(180) ?: 0 else StepService.getRecentStepCount180Min()
    private val phone_moved; get() = if (useLiveStepsOnVirtual()) liveStepsForCycle?.hasDosingBuckets() == true else PhoneMovementDetector.phoneMoved()

    override fun onStart() {
        super.onStart()
        Aaps333NewestApk.flavor = config.FLAVOR
        ensureRequiredAutomationStatesDeclared()
        var count = 0
        val apsResults = persistenceLayer.getApsResults(dateUtil.now() - T.days(1).msecs(), dateUtil.now())
        apsResults.forEach {
            val glucose = it.glucoseStatus?.glucose ?: return@forEach
            val variableSens = it.variableSens ?: return@forEach
            val timestamp = it.date
            val key = timestamp - timestamp % T.mins(minutesClass).msecs() + glucose.toLong()
            if (variableSens > 0) autoIsfCache.put(key, variableSens)
            count++
        }
        aapsLogger.debug(LTag.APS, "Loaded $count variable sensitivity values from database")
        mjUserActionDisposable.clear()
        mjUserActionDisposable += rxBus
            .toObservable(EventMjUserAction::class.java)
            .observeOn(Schedulers.io())
            .subscribe({ handleDirectMjUserAction(it.action, it.directMenu) }) {
                aapsLogger.error(LTag.APS, "Direct MJ Kotlin button failed", it)
            }
        mjUserActionDisposable += rxBus
            .toObservable(EventNetworkChange::class.java)
            .observeOn(Schedulers.io())
            .subscribe({ onNetworkChangeRestartShizuku(it) }) {
                aapsLogger.error(LTag.APS, "Network-change Shizuku restart failed", it)
            }
        mjUserActionDisposable += rxBus
            .toObservable(EventSteroidUserAction::class.java)
            .observeOn(Schedulers.io())
            .subscribe({ handleDirectSteroidUserAction(it.action, it.directMenu) }) {
                aapsLogger.error(LTag.APS, "Direct Steroid Kotlin button failed", it)
            }
        mjUserActionDisposable += rxBus
            .toObservable(EventAutoIsfDirectTtCode::class.java)
            .subscribe({ event ->
                if (!config.AAPSCLIENT) {
                    if (kotlin.math.abs(event.mmol - 5.196) <= 0.0000001) {
                        // This List 2 row is a local preference toggle, so apply it immediately instead
                        // of waiting for the next APS invoke() to consume pendingDirectTtCode. Waiting
                        // made the confirmation appear to do nothing whenever AutoISF did not run (or
                        // returned early) soon afterwards. AAPSClient still uses the TT relay path and
                        // is handled by the existing 5.196 block on the pump phone.
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfUseUkf1ForDosing)
                        preferences.put(BooleanKey.ApsAutoIsfUseUkf1ForDosing, newState)
                        sendSms("AutoISF calcs UKF1: ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("U1D${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local AutoISF UKF1-dosing toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("AutoISF UKF1-dosing toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.198) <= 0.0000001) {
                        // Like 5.196 above, this is a local preference toggle and must take effect even
                        // when no AutoISF invoke follows the List 2 click. Client builds still relay the
                        // TT to the pump, where the invoke-time 5.198 block below consumes it.
                        val newState = !preferences.get(BooleanKey.AutomationCodedLocationsEnabled)
                        preferences.put(BooleanKey.AutomationCodedLocationsEnabled, newState)
                        sendSms("Location SMS + CarePortal notes: ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("Loc${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local coded-location toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("Coded locations toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.206) <= 0.0000001) {
                        // Like 5.196/5.198 above, this is a local preference toggle and must take effect
                        // immediately from List 2 -- VirtualPump-only, no effect on any other pump type.
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual)
                        preferences.put(BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual, newState)
                        sendSms("Stepcount import from remote main AAPS phone: ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("LSt${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local live-steps-on-Virtual toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("Live steps on VirtualPump toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.226) <= 0.0000001) {
                        // Test toggle (2026-09-20): FastRise size tiers on/off. Local preference, applied immediately
                        // like 5.196/5.198; Client relays the TT to the loop phone (FastRiseToggleTT below).
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfFastRiseEnabled)
                        preferences.put(BooleanKey.ApsAutoIsfFastRiseEnabled, newState)
                        sendSms("FastRise tiers: ${if (newState) "ON" else "OFF"} (test toggle)", noteTag = true)
                        addCarePortalNote("FRt${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local FastRise toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("FastRise tiers toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.228) <= 0.0000001) {
                        // Test toggle (2026-09-20): post-low rebound guard (LoReb) on/off. Same shape as 5.226 above.
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfLowReboundGuardEnabled)
                        preferences.put(BooleanKey.ApsAutoIsfLowReboundGuardEnabled, newState)
                        sendSms("LoReb guard: ${if (newState) "ON" else "OFF"} (test toggle)", noteTag = true)
                        addCarePortalNote("LRb${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local LoReb toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("LoReb guard toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.254) <= 0.0000001) {
                        // 2026-11-15: HP1 helps insulin when the hypo guard is absurd at BG >= 8.0. Same shape as 5.228 above.
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfHp1OverrideEnabled)
                        preferences.put(BooleanKey.ApsAutoIsfHp1OverrideEnabled, newState)
                        sendSms("HP1 insulin help: ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("HP1h${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local HP1 override toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("HP1 override toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.236) <= 0.0000001) {
                        // 2026-11-16: MJ state copy from the loop phone, from List 2 as in v4. Same shape as 5.254 above.
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual)
                        preferences.put(BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual, newState)
                        sendSms("MJ state copy from the loop phone: ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("LMJ${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local MJ state copy toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("MJ state copy toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.248) <= 0.0000001) {
                        // 2026-11-16: the coded automations master switch from List 1, as v4's 5.248. Applied here at once: the
                        // loop's own handlers for list codes run inside that switch's block and would never see it while it is off.
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfCustomAutomationsEnabled)
                        preferences.put(BooleanKey.ApsAutoIsfCustomAutomationsEnabled, newState)
                        sendSms("CodedAutomationsToggle: ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("CATg${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local coded automations toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("Coded automations toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.230) <= 0.0000001) {
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled)
                        preferences.put(BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled, newState)
                        sendSms("T3 unrestricted compare: ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("T3u${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local T3 unrestricted toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("T3 unrestricted compare toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.232) <= 0.0000001) {
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfShowInsulinTotals)
                        preferences.put(BooleanKey.ApsAutoIsfShowInsulinTotals, newState)
                        sendSms("Insulin totals row: ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("ITt${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local insulin totals row toggle immediately: $newState")
                        rxBus.send(EventRefreshOverview("Insulin totals row toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.234) <= 0.0000001) {
                        // Loop interval 1 min / 5 min (see BooleanKey.ApsAutoIsfLoopEveryMinute): IobCobCalculatorPlugin
                        // reacts to the preference change and restarts the calculation.
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfLoopEveryMinute)
                        preferences.put(BooleanKey.ApsAutoIsfLoopEveryMinute, newState)
                        sendSms("Loop interval: ${if (newState) "every 1 min" else "every 5 min"}", noteTag = true)
                        addCarePortalNote(if (newState) "Loop1m" else "Loop5m", smsText = lastSmsText)
                        aapsLogger.info(LTag.APS, "Applied local loop interval toggle immediately: every ${if (newState) 1 else 5} min")
                        rxBus.send(EventRefreshOverview("Loop interval toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.204) <= 0.0000001) {
                        // Client List2 relays 5.204 here. This runs on the loop phone and writes that
                        // phone's Build.MODEL. Location SMS still originate on this loop phone.
                        applyLocationSmsThisPhoneToggle()
                    } else if (kotlin.math.abs(event.mmol - 5.200) <= 0.0000001) {
                        // Shizuku / Tasker install must not run on the List2 UI thread.
                        // Client still uses the 5.200 relay TT consumed in ShizukuApkInstallTT below.
                        Schedulers.io().scheduleDirect { installNewestAaps333Apk("list2-direct") }
                    } else if (kotlin.math.abs(event.mmol - 5.202) <= 0.0000001) {
                        // Stage+prune only — Virtual can test copy/keep-20 without replacing AAPS.
                        Schedulers.io().scheduleDirect { stageNewestAaps333Apk("list2-direct") }
                    } else if (kotlin.math.abs(event.mmol - 5.208) <= 0.0000001) {
                        // Manual "attempt to start Shizuku now" — see AdbWirelessStarter.attemptStart().
                        Schedulers.io().scheduleDirect { attemptAdbWirelessStart("list2-direct") }
                    } else if (kotlin.math.abs(event.mmol - 5.210) <= 0.0000001) {
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfProfileBatchAutoEnabled)
                        preferences.put(BooleanKey.ApsAutoIsfProfileBatchAutoEnabled, newState)
                        sendSms("Profile batch auto (Toggle1): ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("Bt1${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        rxBus.send(EventRefreshOverview("Profile batch auto toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.212) <= 0.0000001) {
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled)
                        setProfileBatchRevertA(newState, "List2 Toggle2")
                        sendSms("Profile batch revert (Toggle2): ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("Bt2${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        rxBus.send(EventRefreshOverview("Profile batch revert toggled", true))
                    } else if (kotlin.math.abs(event.mmol - 5.214) <= 0.0000001) {
                        val newState = !preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled)
                        setProfileBatchRevertC(newState, "List2 Toggle3")
                        sendSms("Profile batch revert TierC (Toggle3): ${if (newState) "ON" else "OFF"}", noteTag = true)
                        addCarePortalNote("Bt3${if (newState) "On" else "Off"}", smsText = lastSmsText)
                        rxBus.send(EventRefreshOverview("Profile batch revert TierC toggled", true))
                    } else {
                        pendingDirectTtCode = event.mmol
                        aapsLogger.info(LTag.APS, "Queued local AutoISF settings control ${event.mmol}")
                    }
                }
            }) {
                aapsLogger.error(LTag.APS, "Direct AutoISF settings control failed", it)
            }
        mjUserActionDisposable += rxBus
            .toObservable(EventAnyDeskLaunchRequested::class.java)
            .observeOn(Schedulers.io())
            .subscribe({
                if (!isRealLoopPhone()) {
                    aapsLogger.info(LTag.APS, "AnyDesk launch skipped: not the AnyDesk host device (${it.reason})")
                } else {
                    aapsLogger.info(LTag.APS, "AnyDesk launch requested (${it.reason})")
                    launchAnyDeskDirect()
                }
            }) {
                aapsLogger.error(LTag.APS, "AnyDesk launch from event failed", it)
            }
        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        } catch (e: Throwable) {
            aapsLogger.warn(LTag.APS, "Shizuku permission listener not attached: ${e.message}")
        }
    }

    override fun onStop() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        } catch (_: Throwable) {
        }
        mjUserActionDisposable.clear()
        super.onStop()
    }

    /**
     * Executes the direct Overview MJ buttons without AutomationEvent/Action objects. The state is
     * checked again here after confirmation so a stale visible button cannot run the wrong branch.
     */
    private fun handleDirectMjUserAction(action: EventMjUserAction.Action, directMenu: Boolean = false) {
        if ((!directMenu && !preferences.get(BooleanKey.ApsAutoIsfMjKotlinButtonsEnabled)) ||
            (directMenu && config.AAPSCLIENT) ||
            !preferences.get(BooleanKey.AutomationStatesEnabled)
        ) return

        val nomjRemains = try {
            automationStateService.inState("MJ", "NOMJremains")
        } catch (e: IllegalStateException) {
            aapsLogger.error(LTag.APS, "Direct MJ button cannot read State MJ", e)
            return
        }
        val conditionStillMatches = directMenu ||
            (action == EventMjUserAction.Action.START && nomjRemains) ||
            (action == EventMjUserAction.Action.RESTORE && !nomjRemains)
        if (!conditionStillMatches) {
            aapsLogger.info(LTag.APS, "Direct MJ button ignored because State MJ changed before execution")
            rxBus.send(EventRefreshOverview("MJ Kotlin state changed", true))
            return
        }

        when (action) {
            EventMjUserAction.Action.START -> {
                sendSms("Injection MJ 0.35_.70")
                rxBus.send(EventNewNotification(NotificationUserMessage("MJ", Notification.URGENT)))
                addGraphAnnouncement("MJ")
                setBgAccelIsfWeight(0.35)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 70)
                switchToLowAtSharedTier(evenOnSteroid = true)
                setAutomationState("MJ", "MJ active")
                addCarePortalNote("MJ active")
            }

            EventMjUserAction.Action.RESTORE -> {
                sendSms("MJ dose 4+ days old")
                switchToStandardAtSharedTier(evenOnSteroid = true)
                setBgAccelIsfWeight(0.50)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 70)
                setAutomationState("MJ", "NOMJremains")
                addCarePortalNote("NOMJremains")
            }
        }
        rxBus.send(EventRefreshOverview("MJ Kotlin button", true))
    }

    /** Kotlin-only ports of the native Steroid 110% start and 110% -> 130% user actions. */
    private fun handleDirectSteroidUserAction(
        action: EventSteroidUserAction.Action = EventSteroidUserAction.Action.START_110,
        directMenu: Boolean = false
    ) {
        if ((!directMenu && !preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled)) ||
            (directMenu && config.AAPSCLIENT) ||
            !preferences.get(BooleanKey.AutomationStatesEnabled)
        ) return

        val steroidKotlinButtonsEnabled = preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled)
        val conditionStillMatches = try {
            when (action) {
                EventSteroidUserAction.Action.START_110 ->
                    directMenu ||
                        (isTimeBetween(6, 0, 0, 0) &&
                            automationStateService.inState("MJ", "NOMJremains") &&
                            automationStateService.inState("Steroids", "Steroids Off"))

                // directMenu || bypass added 2026-09-12 to INCREASE_130/150/190/250 and TURN_OFF,
                // matching START_110's own existing bypass above. The MJ/percentage re-checks below
                // exist to guard against a STALE notification tap (conditions may have drifted in the
                // time between the notification being generated and the user tapping it) -- that
                // staleness window doesn't exist for a direct menu press, which is a live, immediate
                // user action. Without this, TURN_OFF in particular could silently no-op (debug log
                // only, no SMS, no revert) whenever MJ wasn't exactly "NOMJremains" or the profile
                // wasn't exactly 100% at that instant -- confirmed real case: "Steroids ON" not
                // reverting after a direct TURN_OFF press.
                EventSteroidUserAction.Action.INCREASE_130 ->
                    directMenu ||
                        (automationStateService.inState("Steroids", "SteroidsON") &&
                            (steroidsUseTierC() || (profileFunction.getProfile() as? ProfileSealed.EPS)?.value?.originalPercentage == 100) &&
                            (!steroidKotlinButtonsEnabled || steroidNow() == preferences.get(StringKey.ApsAutoIsfSteroid110ProfileName)))

                EventSteroidUserAction.Action.INCREASE_150 ->
                    directMenu ||
                        (automationStateService.inState("Steroids", "SteroidsON") &&
                            automationStateService.inState("MJ", "NOMJremains") &&
                            (steroidsUseTierC() || (profileFunction.getProfile() as? ProfileSealed.EPS)?.value?.originalPercentage == 100) &&
                            (!steroidKotlinButtonsEnabled || steroidNow() == preferences.get(StringKey.ApsAutoIsfSteroid130ProfileName)))

                EventSteroidUserAction.Action.INCREASE_190 ->
                    directMenu ||
                        (automationStateService.inState("Steroids", "SteroidsON") &&
                            automationStateService.inState("MJ", "NOMJremains") &&
                            (steroidsUseTierC() || (profileFunction.getProfile() as? ProfileSealed.EPS)?.value?.originalPercentage == 100) &&
                            (!steroidKotlinButtonsEnabled || steroidNow() == preferences.get(StringKey.ApsAutoIsfSteroid150ProfileName)))

                EventSteroidUserAction.Action.INCREASE_250 ->
                    directMenu ||
                        (automationStateService.inState("Steroids", "SteroidsON") &&
                            automationStateService.inState("MJ", "NOMJremains") &&
                            (steroidsUseTierC() || (profileFunction.getProfile() as? ProfileSealed.EPS)?.value?.originalPercentage == 100) &&
                            (!steroidKotlinButtonsEnabled || steroidNow() == preferences.get(StringKey.ApsAutoIsfSteroid190ProfileName)))

                EventSteroidUserAction.Action.INCREASE_300 ->
                    directMenu ||
                        (automationStateService.inState("Steroids", "SteroidsON") &&
                            automationStateService.inState("MJ", "NOMJremains") &&
                            (steroidsUseTierC() || (profileFunction.getProfile() as? ProfileSealed.EPS)?.value?.originalPercentage == 100) &&
                            (!steroidKotlinButtonsEnabled || steroidNow() == preferences.get(StringKey.ApsAutoIsfSteroid250ProfileName)))

                EventSteroidUserAction.Action.TURN_OFF ->
                    directMenu ||
                        (automationStateService.inState("Steroids", "SteroidsON") &&
                            automationStateService.inState("MJ", "NOMJremains") &&
                            (steroidsUseTierC() || (profileFunction.getProfile() as? ProfileSealed.EPS)?.value?.originalPercentage == 100))
            }
        } catch (e: IllegalStateException) {
            aapsLogger.error(LTag.APS, "Direct Steroid button cannot read automation states", e)
            false
        }
        if (!conditionStillMatches) {
            aapsLogger.info(LTag.APS, "Direct Steroid button ignored because its conditions changed before execution")
            rxBus.send(EventRefreshOverview("Steroid Kotlin state changed", true))
            return
        }

        when (action) {
            EventSteroidUserAction.Action.START_110 -> {
                sendSms("Turn SteroidsON")
                setAutomationState("Steroids", "SteroidsON")
                steroidToTierC(preferences.get(StringKey.ApsAutoIsfSteroid110ProfileName))
                switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid110ProfileName))
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 75)   // retuned 2026-08-27, was 71
                setBgAccelIsfWeight(0.70)
                addCarePortalNote("SteroidsON")
            }

            EventSteroidUserAction.Action.INCREASE_130 -> {
                sendSms("Steroids 110% are ON.. press to increase? to 130", noteTag = true)
                steroidToTierC(preferences.get(StringKey.ApsAutoIsfSteroid130ProfileName))
                switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid130ProfileName))
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 78)   // retuned 2026-08-27, was 73
                setBgAccelIsfWeight(0.70)
                addCarePortalNote("Steroids130", smsText = lastSmsText)
            }

            EventSteroidUserAction.Action.INCREASE_150 -> {
                sendSms("Steroids 130% are ON.. press to increase? to 150", noteTag = true)
                steroidToTierC(preferences.get(StringKey.ApsAutoIsfSteroid150ProfileName))
                switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid150ProfileName))
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 81)   // retuned 2026-08-27, was 74
                setBgAccelIsfWeight(0.70)
                addCarePortalNote("Steroids150", smsText = lastSmsText)
            }

            EventSteroidUserAction.Action.INCREASE_190 -> {
                sendSms("Steroids 150% are ON.. press to increase? to 190", noteTag = true)
                steroidToTierC(preferences.get(StringKey.ApsAutoIsfSteroid190ProfileName))
                switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid190ProfileName))
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 84)   // retuned 2026-08-27, was 75
                setBgAccelIsfWeight(0.70)
                addCarePortalNote("Steroids190", smsText = lastSmsText)
            }

            EventSteroidUserAction.Action.INCREASE_250 -> {
                sendSms("Steroids 190% are ON.. press to increase? to 250", noteTag = true)
                steroidToTierC(preferences.get(StringKey.ApsAutoIsfSteroid250ProfileName))
                switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid250ProfileName))
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 88)   // retuned 2026-08-27, was 76
                setBgAccelIsfWeight(0.70)
                addCarePortalNote("Steroids250", smsText = lastSmsText)
            }

            EventSteroidUserAction.Action.INCREASE_300 -> {
                val target = preferences.get(StringKey.ApsAutoIsfSteroid300ProfileName).trim()
                steroidToTierC(target)
                if (!switchProfileIfNeeded(target, automation = "Steroid300 QuickLaunch")) return
                setAutomationState("Steroids", "SteroidsON")
                sendSms("Steroid tier G: $target", noteTag = true)
                addCarePortalNote("Steroids300", smsText = lastSmsText)
            }

            EventSteroidUserAction.Action.TURN_OFF -> {
                cancelPendingSteroidRestore()
                // With "Steroids use tier C": tier B and the old tier C instead of the Steroid100 switch
                if (steroidsUseTierC()) restoreTierCAfterSteroids(always = true)
                else switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid100ProfileName))
                sendSms("Steroids are ON.. press to turn OFF? 71_0.71", noteTag = true)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 71)
                setBgAccelIsfWeight(0.71)
                setAutomationState("Steroids", "Steroids Off")
                addCarePortalNote("SteroidsOff", smsText = lastSmsText)
            }
        }
        rxBus.send(EventRefreshOverview("Steroid Kotlin button", true))
    }

    // irrelevant here but gets called by other profile functions and must be TRUE; otherwise averageISF falls back to profile sens
    override fun supportsDynamicIsf() = true    //false //: Boolean = preferences.get(BooleanKey.ApsUseAutoIsf)

    override fun getIsfMgdl(profile: Profile, caller: String): Double? {
        val start = dateUtil.now()
        val multiplier = (profile as ProfileSealed.EPS).value.originalPercentage / 100.0
        val sensitivity = calculateVariableIsf(start)
        if (sensitivity.second == null && caller == "OpenAPSSMBPlugin")
            uiInteraction.addNotificationValidTo(
                Notification.DYN_ISF_FALLBACK, start,
                rh.gs(R.string.fallback_to_isf_no_tdd, sensitivity.first), Notification.INFO, dateUtil.now() + T.mins(1).msecs()
            )
        else
            uiInteraction.dismissNotification(Notification.DYN_ISF_FALLBACK)
        profiler.log(LTag.APS, String.format(Locale.getDefault(), "getIsfMgdl() %s %f %s %s", sensitivity.first, sensitivity.second, dateUtil.dateAndTimeAndSecondsString(start), caller), start)
        return sensitivity.second?.let { it * multiplier }
    }

    override fun getAverageIsfMgdl(timestamp: Long, caller: String): Double? {
        var count = 0
        var sum = 0.0
        val start = timestamp - T.hours(24).msecs()
        autoIsfCache.forEach { key, value ->
            if (key in start..timestamp) {
                count++
                sum += value
            }
        }
        val sensitivity = if (count == 0) null else sum / count
        // Not for the IOB/COB worker (2026-10-21, per explicit request): it asks once per 5-minute step, 20,000-30,000 lines an
        // hour during a full recalculation, and writing them slowed the very calculation that had to finish before the next BG.
        if (caller != "iobCobOref1Worker")
            aapsLogger.debug(LTag.APS, "getAverageIsfMgdl() $sensitivity from $count values ${dateUtil.dateAndTimeAndSecondsString(timestamp)} $caller")
        return sensitivity
    }

    override fun getSensitivityOverviewString(): String? = null // placeholder for Auto ISF Detailed information for overview

    override fun specialEnableCondition(): Boolean {
        return config.isEngineeringMode() && config.isDev() &&
            try {
                activePlugin.activePump.pumpDescription.isTempBasalCapable
            } catch (_: Exception) {
                // may fail during initialization
                true
            }
    }
    /*fun isEven(value: Double): Boolean {
        return value % 1 == 0.0 && value.toInt() % 2 == 0
    }*/

    override fun specialShowInListCondition(): Boolean {
        try {
            val pump = activePlugin.activePump
            return pump.pumpDescription.isTempBasalCapable
        } catch (_: Exception) {
            return true
        }
    }

    override fun preprocessPreferences(preferenceFragment: PreferenceFragmentCompat) {
        super.preprocessPreferences(preferenceFragment)
        val smbAlwaysEnabled = preferences.get(BooleanKey.ApsUseSmbAlways)
        val advancedFiltering = activePlugin.activeBgSource.advancedFilteringSupported()
        preferenceFragment.findPreference<SwitchPreference>(BooleanKey.ApsUseSmbWithCob.key)?.isVisible = !smbAlwaysEnabled || !advancedFiltering
        preferenceFragment.findPreference<SwitchPreference>(BooleanKey.ApsUseSmbWithLowTt.key)?.isVisible = !smbAlwaysEnabled || !advancedFiltering
        preferenceFragment.findPreference<SwitchPreference>(BooleanKey.ApsUseSmbAfterCarbs.key)?.isVisible = !smbAlwaysEnabled || !advancedFiltering
    }

    private val autoIsfCache = LongSparseArray<Double>()

    @Synchronized
    // 2026-11-22, per explicit request: no longer runs autoISF(). getIsfMgdl() comes here twice in every invoke() (the hard
    // limit check and `sens`) and from the wizard and delayed bolus worker, and each call ran the whole autoISF() only to
    // return null below - on Live (22 Nov) 3-9 s a call, 10-18 min of CPU an hour, so the phone drained and Android killed
    // the app. invoke() runs autoISF() itself and caches its result for getAverageIsfMgdl() (cacheVariableIsf). The extra
    // runs also wrote default-argument values into autoIsfValues (the hazard noted in the OvernightDuraRescue comment).
    private fun calculateVariableIsf(@Suppress("UNUSED_PARAMETER") timestamp: Long): Pair<String, Double?> {
        // this return is mandatory, otherwise it messed up the AutoISF algo.
        return Pair("OFF", null)
    }

    /** The ISF invoke()'s own autoISF() worked out, for getAverageIsfMgdl(); the same key and cache calculateVariableIsf used. */
    private fun cacheVariableIsf(timestamp: Long, glucose: Double, sensitivity: Double) {
        if (sensitivity <= 0) return
        val key = timestamp - timestamp % T.mins(minutesClass).msecs() + glucose.toLong()
        autoIsfCache.put(key, sensitivity)
        if (autoIsfCache.size() > 1000) autoIsfCache.clear()
    }

    // Reasserts 100% and the requested duration even when the base name already matches - except (2026-11-22, per explicit
    // request) a permanent switch to the profile that already runs permanently at 100%: that one changed nothing but still
    // wrote a switch, sent the basal program to the pod and set off two autosens recalculations (Live 22 Nov: Profile70 at
    // 01:38:51 and again at 01:39:14). A timed switch, a different %, or a pending change still goes through.
    // [reassertSame] true: always switch (the role changes, whose effective-profile event writes the Low/Standard roles).
    private fun profileSwitchAudit(automation: String, target: String, percentage: Int): String {
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value
        val oldName = profileFunction.getOriginalProfileName().ifBlank { "unknown" }
        val oldPercent = running?.originalPercentage?.let { "$it%" } ?: "unknown"
        val before = sharedRoleLadderIndex()
        val role = configuredProfileRole(
            target, standardRoleLadder.map { preferences.get(it).trim() }, lowRoleLadder.map { preferences.get(it).trim() }
        )
        val expected = role?.index?.takeUnless { isSteroidMarkedProfileName(target) } ?: before
        return "$automation | profile=$oldName ($oldPercent) -> $target ($percentage%) | shared tier=${'A' + before} -> ${'A' + expected} (requested)"
    }

    /**
     * True while a profile switch at a percentage other than 100 runs, so no rule may change the profile and no rule may
     * move the role tier (2026-12-25, per explicit request). A reduction holds everything still until it ends.
     *
     * Upstream does not let a profile be set while a percentage is on, and neither should the rules here. Without this a
     * tier rule wrote its own switch at 100% straight over the reduction: on 24 December a Set50 at 23:17 was ended at
     * 23:19, two minutes in, by the batch step down. It also makes the reduction's restore safe, because nothing can have
     * moved the tier while it ran.
     *
     * [endsReduction] is for the switch that lifts the reduction itself (applyCurrentProfileAt100 and the steroid
     * restores). Everything else defaults to being held, so a rule left unmarked waits rather than cutting a reduction
     * short.
     */
    private fun reductionHolds(endsReduction: Boolean, automation: String): Boolean {
        if (endsReduction) return false
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value ?: return false
        if (running.originalPercentage == 100) return false
        aapsLogger.info(LTag.APS, "${running.originalPercentage}% runs: no profile or tier change ($automation)")
        return true
    }

    private fun switchProfileIfNeeded(
        targetProfileName: String,
        durationInMinutes: Int = 0,
        reassertSame: Boolean = false,
        automation: String = "AutoISF profile switch",
        endsReduction: Boolean = false
    ): Boolean {
        val profileStore = activePlugin.activeProfileSource.profile ?: return false
        if (reductionHolds(endsReduction, automation)) return false
        if (profileStore.getSpecificProfile(targetProfileName) == null) return false
        if (mjBlocksTierUp(targetProfileName)) {
            aapsLogger.info(LTag.APS, "MJ: no switch up to tier B or C profile '$targetProfileName' ($automation)")
            return false
        }
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value
        if (!reassertSame && durationInMinutes == 0 && running != null && !profileFunction.isProfileChangePending() &&
            profileFunction.getOriginalProfileName() == targetProfileName && running.originalPercentage == 100 &&
            running.originalTimeshift == 0L && running.originalDuration == 0L
        ) {
            aapsLogger.debug(LTag.APS, "switchProfileIfNeeded: $targetProfileName already runs at 100% - no new switch")
            return false
        }
        return profileFunction.createProfileSwitch(
            profileStore = profileStore,
            profileName = targetProfileName,
            durationInMinutes = durationInMinutes,
            percentage = 100,
            timeShiftInHours = 0,
            timestamp = dateUtil.now(),
            action = Action.PROFILE_SWITCH,
            source = Sources.Automation,
            note = profileSwitchAudit(automation, targetProfileName, 100),
            listValues = listOf(
                ValueWithUnit.SimpleString(targetProfileName),
                ValueWithUnit.Percent(100)
            )
        )
    }

    // Added 2026-08-31 for the SetRole coded-duration receiver: re-issue an INDEFINITE switch to a
    // profile even when it is already the active one -- switchProfileIfNeeded() bails out in that case,
    // which is wrong here because the coded 51..57 min switch has already made this profile active and
    // would otherwise expire and revert. A fresh duration-0 ProfileSwitch supersedes the short one.
    private fun reassertProfileIndefinite(targetProfileName: String): Boolean {
        val profileStore = activePlugin.activeProfileSource.profile ?: return false
        if (profileStore.getSpecificProfile(targetProfileName) == null) return false
        return profileFunction.createProfileSwitch(
            profileStore = profileStore,
            profileName = targetProfileName,
            durationInMinutes = 0,
            percentage = 100,
            timeShiftInHours = 0,
            timestamp = dateUtil.now(),
            action = Action.PROFILE_SWITCH,
            source = Sources.Automation,
            note = profileSwitchAudit("SetRole (held indefinite)", targetProfileName, 100),
            listValues = listOf(
                ValueWithUnit.SimpleString(targetProfileName),
                ValueWithUnit.Percent(100)
            )
        )
    }

    // Added 2026-09-13, per explicit request: escalate BOTH the Standard and Low ROLE ASSIGNMENTS to
    // their own TierC rung (Standard110 / Low90) when StuckHighRescue (either branch) or
    // PoorResponseRescueStage2 fires -- on top of whatever ratio/TT change that automation already
    // makes -- for a genuinely unusual, hard-to-correct high. Deliberately escalates the ROLE ASSIGNMENT
    // itself (ApsAutoIsfStandardProfileName / ApsAutoIsfLowProfileName), not just a one-off switch of
    // the currently running profile: every other automation in this file that resolves "the current
    // Standard/Low profile" reads those same two prefs, so once they point at Standard110/Low90 every
    // one of those call sites -- including a day/night role-swap (MorningRoleSwapHigh/Normal) that fires
    // WHILE this is active -- naturally lands on the escalated rung of whichever role becomes current,
    // with no need for this automation to fight them every cycle the way a raw switchProfileIfNeeded()
    // override would. Structured like resetStandardAndLowTiersToA (same currentProfileName/currentLow/
    // currentStandard matching to decide which target to switch to immediately), but escalating to rung
    // 2 instead of resetting to rung 0, and remembering the PRIOR role assignments (whatever rung they
    // actually were, not assumed to be TierA) so the revert (StuckHighTierC run{} block, BG<7.5mmol)
    // restores exactly that. A re-fire while already active is a no-op -- the captured prior roles must
    // stay the ORIGINAL pre-escalation ones across repeated fires, not get overwritten by an intermediate
    // (already-escalated) state.
    // True while a hypo alarm is recent AND an MJ cycle is still active -- exactly AlarmHypoRoleRevert's own trigger.
    // Shared so the escalation below and that revert can never disagree about it.
    // 24h staleness bound added 2026-09-30, per explicit request: the AlarmHypo state has no other expiry of its own
    // (only Not50Recently clears it, and only when profile is back at 100%, BGL>=5.5mmol, delta>=0.1mmol all line up
    // at once -- real case found on Virtual where none of those ever coincided, so a stale "AlarmRecent" from days
    // earlier sat dormant and fired a TierA revert the next time an unrelated MJ cycle started). 24h rather than a
    // short window: reverting to TierA is never a dosing-safety risk on its own (only more conservative dosing
    // persists a bit longer if this fires a bit late), so there's no benefit to cutting the window tight -- a longer
    // bound still closes off multi-day-stale artifacts while not blocking a same-day, still-relevant combination.
    private fun hypoRoleRevertConditionActive(): Boolean =
        checkAutomationState("AlarmHypo", "AlarmRecent") && !checkAutomationState("MJ", "NOMJremains")
            && (dateUtil.now() - preferences.get(LongKey.ApsAutoIsfLastAlarmHypoAt)) <= T.hours(24).msecs()
            && (deferAlarmHypoState() || !hypoDropBlockedAt(preferences.get(LongKey.ApsAutoIsfLastAlarmHypoAt)))

    // 2026-10-07, per explicit request: overnight lows are often sensor compression, so a hypo event between 01:00 and 07:00,
    // or with 60 minute steps over 1000, is ignored by the AlarmHypo marking and by the hypo-driven drops to a lower tier.
    private fun minuteOfDayAt(ts: Long): Int {
        val cal = AppTimeZone.calendar().apply { timeInMillis = ts }
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    private fun inHypoIgnoreWindowAt(ts: Long): Boolean = minuteOfDayAt(ts) in 60 until 7 * 60

    private fun hypoDropBlockedAt(ts: Long): Boolean = recentSteps60Minutes > 1000 || inHypoIgnoreWindowAt(ts)

    // Whether the name saved when Tier C switched on may be written back to a role. The live role must still hold the
    // name Tier C gave it, so a later change by hand is kept. A blank tierCName means Tier C left that role alone.
    // The saved name must also still be a stored profile (2026-10-07: a stale saved "Profile110" was restored although
    // no such profile existed, and it overwrote Tier A edits made in the coded-profiles dialog).
    private fun tierCRoleRestorable(saved: String, live: String, tierCName: String): Boolean {
        if (saved.isBlank()) return false
        if (live != tierCName.ifBlank { saved }) return false
        val store = activePlugin.activeProfileSource.profile ?: return false
        return store.getSpecificProfile(saved) != null
    }

    private fun escalateToStuckHighTierC(): Boolean {
        if (preferences.get(BooleanKey.ApsAutoIsfStuckHighTierCActive)) return false
        // 2026-12-26, per explicit request: a reduction no longer holds the rescue back, it ends it. 25 Dec 23:11 a Set50 put the
        // running profile on at 50% for 360 min, and this check then refused the rescue at 01:52 and 02:23 while BG sat over 10
        // mmol. The 100% switch lands on the next cycle and the escalation follows on the one after, so nothing is marked here.
        if (reductionHolds(false, "stuck high tier C")) {
            if (!profileFunction.isProfileChangePending()) {
                applyCurrentProfileAt100("StuckHighTierC reduction end")
                addCarePortalNote("STCRed") // 6 chars -- no Graph4NoteLabel truncation collision, see that file
            }
            return false
        }
        // 2026-09-25, per explicit request: no role escalation while the hypo-alarm revert condition holds. 25 Sep 16:02 (Live)
        // StuckHighRescue escalated to Tier C (Profile150) and AlarmHypoRoleRevert reset the roles to Tier A in the SAME
        // cycle; the revert only switches the running profile when it matches the role it replaces, and the escalation's
        // switch had not landed yet on the real pump, so Live stayed on Profile150 (Virtual, 16:20, switched back within
        // 0.6 s). The ratio/TT part of the rescue is unaffected; only the Tier C role/profile escalation is skipped,
        // consistent with recent-hypo caution outweighing finishing a high-BG rescue (see LowBgTierAReset).
        if (hypoRoleRevertConditionActive()) {
            aapsLogger.debug(LTag.APS, "escalateToStuckHighTierC skipped: hypo-alarm revert condition active")
            return false
        }
        val currentLow = preferences.get(StringKey.ApsAutoIsfLowProfileName)
        val currentStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
        val targetLow = resolveTieredProfileName(StringKey.ApsAutoIsfLowTierCProfileName, StringKey.ApsAutoIsfLowProfileName)
        val targetStandard = resolveTieredProfileName(StringKey.ApsAutoIsfStandardTierCProfileName, StringKey.ApsAutoIsfStandardProfileName)
        if (targetLow.isBlank() || targetStandard.isBlank()) return false
        activePlugin.activeProfileSource.profile ?: return false
        val role = configuredProfileRole(roleRunningName(),
            standardRoleLadder.map { preferences.get(it).trim() }, lowRoleLadder.map { preferences.get(it).trim() })
        // The rung, not the names (2026-12-24, per explicit request): Tier C is reached from Tier A or Tier B, so the rung
        // is the part worth keeping, and the revert looks the names up again from the coded profile settings.
        val previousRung = (role?.index ?: sharedRoleLadderIndex(currentStandard, currentLow)).coerceAtLeast(0)
        if (!applySharedRoleRung(2, "StuckHighTierC", announce = false)) return false
        preferences.put(StringKey.ApsAutoIsfStuckHighTierCPrevRung, previousRung.toString())
        preferences.put(StringKey.ApsAutoIsfStuckHighTierCPrevLowRole, "")
        preferences.put(BooleanKey.ApsAutoIsfStuckHighTierCActive, true)
        keepSteroidsOff()
        addCarePortalNote("STCOn") // 5 chars -- no Graph4NoteLabel truncation collision, see that file
        return true
    }

    // 2026-10-14, per explicit request: HighDaytimeBrake firing a second time within an hour (the first fire did not settle
    // the plateau) moves both roles from Tier A to Tier B. Standing change with the usual tier nudge; MorningRoleSwap,
    // AlarmHypoRoleRevert and LowBgTierAReset step it back as for any other escalation. Only from Tier A, 07:00-22:00,
    // at most once a day, no BG under 4.5 mmol in the last hour, and not while a ProfileBatch hold or the hypo-alarm
    // revert condition is in force.
    private fun escalateHiBrkToTierB() {
        if (sharedRoleLadderIndex() != 0) return
        if (reductionHolds(false, "HiBrk tier B")) return
        if (!isTimeBetween(7, 0, 22, 0) || !readyToRun("HiBrkTierB", 20 * 60)) return
        if (preferences.get(BooleanKey.ApsAutoIsfStuckHighTierCActive)) return
        if (preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled) || preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled)) return
        if (hypoRoleRevertConditionActive()) return
        if (!allRecentBgInRange(1, minMgdl = 81.1 /* 4.5 mmol */, maxMgdl = null)) return
        if (applySharedRoleRung(1, "HiBrkTierB")) {
            addCarePortalNote("HiBrkB")
            markRun("HiBrkTierB")
        }
    }

    // 2026-12-24, per explicit request: during the day, a rise above 8.0 mmol/L puts a floor of tier B under the roles.
    // From Tier A only, 09:00-23:00, with SDelta at or above 0.2 mmol. Tier B is already at the floor and Tier C is above
    // it, so neither moves. The roles it replaces are saved and dayTierBFloorOff() writes them back.
    //
    // StuckHighTierC needs no change for this: when it escalates afterwards it reads the roles in force, which are now
    // Tier B, so Tier B is what it saves and what it reverts to. The floor survives a Tier C round trip.
    private fun applyDayTierBFloor(bgMgdl: Double, shortDeltaMgdl: Double, longDeltaMgdl: Double) {
        if (preferences.get(BooleanKey.ApsAutoIsfDayTierBFloorActive)) return
        if (reductionHolds(false, "day tier B floor")) return
        if (sharedRoleLadderIndex() != 0) return
        if (!isTimeBetween(9, 0, 23, 0) || !readyToRun("DayTierBFloor", 30)) return
        if (!dayTierBFloorBgTrigger(bgMgdl, shortDeltaMgdl, longDeltaMgdl)) return
        if (preferences.get(BooleanKey.ApsAutoIsfStuckHighTierCActive)) return
        if (preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled) || preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled)) return
        if (hypoRoleRevertConditionActive()) {
            aapsLogger.debug(LTag.APS, "DayTierBFloor skipped: hypo-alarm revert condition active")
            return
        }
        if (!allRecentBgInRange(1, minMgdl = 72.1 /* 4.0 mmol */, maxMgdl = null)) {
            aapsLogger.debug(LTag.APS, "DayTierBFloor skipped: a low in the last hour")
            return
        }
        val currentLow = preferences.get(StringKey.ApsAutoIsfLowProfileName)
        val currentStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
        if (!applySharedRoleRung(1, "DayTierBFloor")) return
        // The rung, not the names (2026-12-24, per explicit request): the revert looks the names up again, so re-picking
        // a coded profile cannot strand it on one you replaced. The floor only raises from Tier A, so the rung is always 0.
        preferences.put(StringKey.ApsAutoIsfDayTierBFloorPrevRung, "0")
        preferences.put(StringKey.ApsAutoIsfDayTierBFloorPrevLowRole, "")
        preferences.put(BooleanKey.ApsAutoIsfDayTierBFloorActive, true)
        markRun("DayTierBFloor")
        sendSms(
            "DayTierBFloor: BGL ${round(bgMgdl / 18.0182, 1)} SDelta ${round(shortDeltaMgdl / 18.0182, 2)} -> tier B", noteTag = true
        )
        addCarePortalNote("TBFOn", smsText = lastSmsText) // 5 chars -- no Graph4NoteLabel truncation collision, see that file
    }

    // Takes the day tier B floor off and writes the saved roles back, at 23:00 or once glucose is under 7.5 mmol/L,
    // whichever comes first (2026-12-24, per explicit request). It only acts while the tier it set is still the one in
    // force; a tier moved since makes it stand down instead. A role changed by hand since the floor went on keeps its new
    // value, and a saved name that is no longer a stored profile is not written back, as for the StuckHighTierC revert.
    private fun dayTierBFloorOff(bgMgdl: Double) {
        if (!preferences.get(BooleanKey.ApsAutoIsfDayTierBFloorActive)) return
        if (reductionHolds(false, "day tier B floor off")) return
        val raisedLow = preferences.get(StringKey.ApsAutoIsfLowProfileName)
        val raisedStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
        // 2026-12-24, per explicit request: the floor only puts roles back while the tier it set is still the one in
        // force. A tier moved since -- by hand, or by a hypo reset that drops every role to Tier A -- wins, and the floor
        // just stands down. Writing a saved tier over it would undo a later decision made on better information.
        //
        // This runs before the glucose and day gates below, and must stay there -- see dayTierBFloorStandsDown, which holds
        // the rule and the run that showed why.
        val liveIndex = sharedRoleLadderIndex(raisedStandard, raisedLow)
        if (dayTierBFloorStandsDown(liveIndex)) {
            preferences.put(BooleanKey.ApsAutoIsfDayTierBFloorActive, false)
            preferences.put(StringKey.ApsAutoIsfDayTierBFloorPrevRung, "")
            preferences.put(StringKey.ApsAutoIsfDayTierBFloorPrevLowRole, "")
            aapsLogger.debug(LTag.APS, "DayTierBFloor stood down: role tier is now $liveIndex, not the Tier B it set")
            return
        }
        val dayOver = !isTimeBetween(9, 0, 23, 0)
        if (!dayOver && !dayTierBFloorBgRelease(bgMgdl)) return
        // The rung the roles sat on before the floor, and the names that rung holds now. A stored value that is not a
        // number comes from a build that kept names here: Tier A is the safe read, and the floor only raises from Tier A.
        val savedRung = preferences.get(StringKey.ApsAutoIsfDayTierBFloorPrevRung).trim().toIntOrNull()?.coerceIn(0, 2) ?: 0
        val savedLow = rungRoleName(savedRung, low = true)
        val savedStandard = rungRoleName(savedRung, low = false)
        // tierCRoleRestorable is not only about Tier C: it asks whether the live role still holds what the automation gave
        // it, so the third argument is the rung this one wrote, Tier B.
        val restoredLow = if (tierCRoleRestorable(savedLow, raisedLow.trim(), preferences.get(StringKey.ApsAutoIsfLowTierBProfileName).trim())) savedLow else ""
        val restoredStandard =
            if (tierCRoleRestorable(savedStandard, raisedStandard.trim(), preferences.get(StringKey.ApsAutoIsfStandardTierBProfileName).trim())) savedStandard else ""
        if (savedLow.isNotBlank() && restoredLow.isBlank()) aapsLogger.debug(LTag.APS, "DayTierBFloor off: kept Low=$raisedLow, saved $savedLow not restored")
        if (savedStandard.isNotBlank() && restoredStandard.isBlank()) aapsLogger.debug(LTag.APS, "DayTierBFloor off: kept Standard=$raisedStandard, saved $savedStandard not restored")
        val currentProfileName = profileFunction.getOriginalProfileName()
        val restoredTarget = when {
            currentProfileName == raisedLow && restoredLow.isNotBlank() -> restoredLow
            currentProfileName == raisedStandard && restoredStandard.isNotBlank() -> restoredStandard
            else -> ""
        }
        if (restoredTarget.isNotBlank()) {
            if (!switchProfileIfNeeded(restoredTarget, reassertSame = true, automation = "DayTierBFloor restore")) return
            // Current roles and delivery band follow the effective-profile event, not this request.
        } else {
            if (restoredLow.isNotBlank()) preferences.put(StringKey.ApsAutoIsfLowProfileName, restoredLow)
            if (restoredStandard.isNotBlank()) preferences.put(StringKey.ApsAutoIsfStandardProfileName, restoredStandard)
            applyRoleTierDeliveryNudge(
                roleTierBandForIndex(sharedRoleLadderIndex(raisedStandard, raisedLow)),
                roleTierBandForIndex(sharedRoleLadderIndex(restoredStandard.ifBlank { raisedStandard }, restoredLow.ifBlank { raisedLow }))
            )
        }
        preferences.put(BooleanKey.ApsAutoIsfDayTierBFloorActive, false)
        preferences.put(StringKey.ApsAutoIsfDayTierBFloorPrevRung, "")
        preferences.put(StringKey.ApsAutoIsfDayTierBFloorPrevLowRole, "")
        sendSms(
            "DayTierBFloor off: ${if (dayOver) "day over" else "BGL ${round(bgMgdl / 18.0182, 1)}"} -> " +
                "Standard=${restoredStandard.ifBlank { raisedStandard }} Low=${restoredLow.ifBlank { raisedLow }}", noteTag = true
        )
        addCarePortalNote("TBFOf", smsText = lastSmsText) // 5 chars -- no Graph4NoteLabel truncation collision, see that file
    }

    // Added 2026-08-30: resolves a fine-grained tier (e.g. Standard110, Low80) down to a real profile
    // name, falling back to its base role (baseRoleKey -- ApsAutoIsfStandardProfileName or
    // ApsAutoIsfLowProfileName) whenever the tier itself hasn't been explicitly re-picked yet (blank by
    // default -- see each tier StringKey's own doc comment). This is what lets MorningRoleSwapHigh/Normal
    // stay a safe no-op (reassigning a role to whatever it already points to) until you actually go and
    // assign a distinct profile to a tier.
    private fun resolveTieredProfileName(tierKey: StringKey, baseRoleKey: StringKey): String {
        val tiered = preferences.get(tierKey).trim()
        return tiered.ifEmpty { preferences.get(baseRoleKey) }
    }

    // Added 2026-08-30 for MorningRoleSwapHigh/Normal's stepped ladder -- see that block's own doc
    // comment for the full spec. Returns the 0-based rung index (0 = mildest) whose CONFIGURED (non-blank)
    // preference value equals currentProfileName, or -1 if it matches none of them. Deliberately checks
    // each rung's raw configured value, not its resolved-with-fallback value -- several rungs can share
    // the same fallback (their base role's current profile) while unconfigured, which would make them
    // spuriously all "match" if compared post-fallback.
    private fun ladderIndexOf(currentProfileName: String, rungsAscending: List<StringKey>): Int {
        rungsAscending.forEachIndexed { index, key ->
            val configured = preferences.get(key).trim()
            if (configured.isNotEmpty() && configured == currentProfileName) return index
        }
        return -1
    }

    // Running profile is in the Low family: Low Current, or any Low A/B/C ladder name.
    // Bare original name -- see sourceRoleRung()'s 2026-09-14 getProfileName() vs (NNN%) note.
    // 15 Sep 08:48 Live: running Profile100 (Low C) while Low Current was still Profile80, so
    // `name == Low Current` made BasalUp think it was not on Low and it never reverted.
    private fun runningOnLowLadder(): Boolean {
        val name = profileFunction.getOriginalProfileName()
        if (name.isBlank()) return false
        if (name == preferences.get(StringKey.ApsAutoIsfLowProfileName)) return true
        return ladderIndexOf(name, lowRoleLadder) >= 0
    }

    // Added 2026-08-30 for MorningRoleSwapHigh/Normal. currentIndex is ladderIndexOf()'s result (-1 if
    // off-ladder). stepUp=true steps toward the ceiling (High), false toward the floor (Normal). Per
    // explicit spec: off-ladder + stepUp enters at the floor (rung 0); off-ladder + !stepUp returns -1
    // (caller treats this as "leave that role untouched" -- nothing to de-escalate from an unrecognized
    // position). On-ladder movement is clamped to [0, size-1], so already-at-the-floor + !stepUp or
    // already-at-the-ceiling + stepUp is a no-op (returns the same index).
    private fun ladderStepIndex(currentIndex: Int, ladderSize: Int, stepUp: Boolean): Int {
        if (currentIndex == -1) return if (stepUp) 0 else -1
        return (currentIndex + if (stepUp) 1 else -1).coerceIn(0, ladderSize - 1)
    }

    // Added 2026-08-31. The seven Standard/Low base+tier role keys a "SetRole" assignment can target,
    // in the exact order the ProfileSwitchDialog's role selector lists them -- so the coded ProfileSwitch
    // duration (51..57 min) maps as (durationMinutes - 50). StandardTierA and SteroidTier A–F travel
    // the Note channel only (not 51-57).
    private val setRoleKeysInOrder = listOf(
        StringKey.ApsAutoIsfStandardProfileName,
        StringKey.ApsAutoIsfStandardTierBProfileName,
        StringKey.ApsAutoIsfStandardTierCProfileName,
        StringKey.ApsAutoIsfLowProfileName,
        StringKey.ApsAutoIsfLowTierAProfileName,
        StringKey.ApsAutoIsfLowTierBProfileName,
        StringKey.ApsAutoIsfLowTierCProfileName
    )

    private val setRoleNoteKeys = setRoleKeysInOrder + listOf(
        StringKey.ApsAutoIsfStandardTierAProfileName,
        StringKey.ApsAutoIsfSteroid100ProfileName,
        StringKey.ApsAutoIsfSteroid110ProfileName,
        StringKey.ApsAutoIsfSteroid130ProfileName,
        StringKey.ApsAutoIsfSteroid150ProfileName,
        StringKey.ApsAutoIsfSteroid190ProfileName,
        StringKey.ApsAutoIsfSteroid250ProfileName,
        StringKey.ApsAutoIsfSteroid300ProfileName,
    )

    private val steroidsOffRoleKeys = setOf(
        StringKey.ApsAutoIsfStandardProfileName,
        StringKey.ApsAutoIsfStandardTierAProfileName,
        StringKey.ApsAutoIsfStandardTierBProfileName,
        StringKey.ApsAutoIsfStandardTierCProfileName,
        StringKey.ApsAutoIsfLowProfileName,
        StringKey.ApsAutoIsfLowTierAProfileName,
        StringKey.ApsAutoIsfLowTierBProfileName,
        StringKey.ApsAutoIsfLowTierCProfileName
    )

    private fun setRoleKeyForIndex(oneBasedIndex: Int): StringKey? = setRoleKeysInOrder.getOrNull(oneBasedIndex - 1)
    private fun setRoleKeyForToken(prefKeyToken: String): StringKey? = setRoleNoteKeys.firstOrNull { it.key == prefKeyToken }

    // 2026-09-14: same marker check as ProfileSwitchDialog.kt's steroidRoleKeyForProfileName() and
    // OverviewFragment.kt's isSteroidMarkedProfileName() -- kept as a separate local copy since this
    // function lives in a different module from both of those. This is the single receiving-side
    // choke point for EVERY relay channel that can assign a Standard/Low role (SetRole Note AND the
    // fast 51-57min coded-duration path below) -- guarding here, not just each sender, means a bad
    // assignment is refused regardless of which UI (or a future one, or an un-patched device still
    // relaying from an older build) originated it. Real incident: a Steroid-marked name reached
    // ApsAutoIsfLowProfileName/ApsAutoIsfLowTierCProfileName this way with the sending UI having no
    // check of its own at the time.
    private fun isSteroidMarkedProfileName(name: String): Boolean =
        name.contains("steroid", ignoreCase = true) || name.contains("%")

    // Applies a resolved role assignment locally: writes the role pref only if <profileName> exists
    // in the active store. Does not mirror StandardCurrent into StandardTierA -- that floor is
    // List1-only so Current can be reassigned without losing the A rung. Returns true if applied.
    private fun applySetRole(roleKey: StringKey, profileName: String): Boolean {
        if (profileName.isBlank()) return false
        if (activePlugin.activeProfileSource.profile?.getSpecificProfile(profileName) == null) return false
        if (roleKey in steroidsOffRoleKeys && isSteroidMarkedProfileName(profileName)) return false
        if (roleKey == StringKey.ApsAutoIsfStandardProfileName || roleKey == StringKey.ApsAutoIsfLowProfileName) {
            alignEffectiveProfileRoles(profileName)
        }
        preferences.put(roleKey, profileName)
        if (roleKey in steroidsOffRoleKeys) {
            lockstepPartnerCurrent(roleKey, profileName)
            keepSteroidsOff()
        }
        return true
    }

    // Writing StandardCurrent or LowCurrent also points the partner Current at the same A/B/C
    // letter. A name that is not on that role's ladder (e.g. last night's LowCurrent=Steroid100)
    // is left unpaired so MorningRoleSwap can take the other role's letter instead.
    private fun lockstepPartnerCurrent(roleKey: StringKey, profileName: String) {
        when (roleKey) {
            StringKey.ApsAutoIsfStandardProfileName -> {
                val idx = ladderIndexOf(profileName, standardRoleLadder)
                if (idx < 0) return
                val low = resolveTieredProfileName(lowRoleLadder[idx], StringKey.ApsAutoIsfLowProfileName)
                if (low.isNotBlank()) preferences.put(StringKey.ApsAutoIsfLowProfileName, low)
            }
            StringKey.ApsAutoIsfLowProfileName -> {
                val idx = ladderIndexOf(profileName, lowRoleLadder)
                if (idx < 0) return
                val std = resolveTieredProfileName(standardRoleLadder[idx], StringKey.ApsAutoIsfStandardTierAProfileName)
                    .ifBlank { preferences.get(StringKey.ApsAutoIsfStandardProfileName) }
                if (std.isNotBlank()) preferences.put(StringKey.ApsAutoIsfStandardProfileName, std)
            }
            else -> Unit
        }
    }

    // MorningRoleSwap ladder keys (Standard100/105/110 and Low70/80/90). Shared by band helpers
    // and the MorningRoleSwap block so "which rung am I on" stays consistent.
    private val profileRoleLock = Any()

    // 2026-11-30, per explicit request: a Steroid 110-300 profile that becomes active sets Steroids ON (see steroidCourseProfile).
    // Only the state; iobTH and acce stay as they are. Never turns Steroids Off. Not on a client, which only mirrors the loop phone.
    private fun markSteroidsOnForCourseProfile(profileName: String) {
        if (config.AAPSCLIENT) return
        if (!steroidCourseProfile(profileName, steroidLadderNames())) return
        steroidToTierC(profileName)
        try {
            if (checkAutomationState("Steroids", "SteroidsON")) return
            setAutomationState("Steroids", "SteroidsON")
        } catch (e: IllegalStateException) {
            aapsLogger.error(LTag.APS, "markSteroidsOnForCourseProfile cannot write SteroidsON", e)
            return
        }
        addCarePortalNote("StOnPS")
        aapsLogger.debug(LTag.APS, "Steroid profile $profileName active - Steroids set ON")
    }

    override fun alignEffectiveProfileRoles(profileName: String, permanent: Boolean): Unit = synchronized(profileRoleLock) {
        markSteroidsOnForCourseProfile(profileName)
        // 2026-12-25, per explicit request: only a permanent switch at 100% moves the roles. A timed switch or a reduction
        // is an overlay, and an overlay must not rewrite the tier the loop goes back to.
        if (!permanent) {
            aapsLogger.debug(LTag.APS, "Effective profile $profileName is an overlay - roles left where they are")
            return
        }
        // 2026-12-14, per explicit request: the night floor switch does not move the roles (see nightFloorRoleName)
        if (roleRunningName(profileName) != profileName.trim()) return
        val standard = standardRoleLadder.map { preferences.get(it).trim() }
        val low = lowRoleLadder.map { preferences.get(it).trim() }
        val role = configuredProfileRole(profileName, standard, low) ?: return
        val newStandard = standard.getOrNull(role.index).orEmpty()
        val newLow = low.getOrNull(role.index).orEmpty()
        val store = activePlugin.activeProfileSource.profile ?: return
        if (newStandard.isBlank() || newLow.isBlank() ||
            store.getSpecificProfile(newStandard) == null || store.getSpecificProfile(newLow) == null ||
            isSteroidMarkedProfileName(newStandard) || isSteroidMarkedProfileName(newLow)) return
        val oldStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
        val oldLow = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
        if (oldStandard == newStandard && oldLow == newLow) return
        val previousTier = sharedRoleLadderIndex(oldStandard, oldLow)
        val previousBand = roleTierBandForIndex(previousTier)
        preferences.put(StringKey.ApsAutoIsfStandardProfileName, newStandard)
        preferences.put(StringKey.ApsAutoIsfLowProfileName, newLow)
        applyRoleTierDeliveryNudge(previousBand, roleTierBandForIndex(role.index))
        keepSteroidsOff()
        aapsLogger.debug(LTag.APS, "Effective profile $profileName aligned Standard=$newStandard Low=$newLow | shared tier=${'A' + previousTier} -> ${'A' + sharedRoleLadderIndex()}")
    }

    private val standardRoleLadder = listOf(
        StringKey.ApsAutoIsfStandardTierAProfileName,
        StringKey.ApsAutoIsfStandardTierBProfileName,
        StringKey.ApsAutoIsfStandardTierCProfileName
    )
    private val lowRoleLadder = listOf(
        StringKey.ApsAutoIsfLowTierAProfileName,
        StringKey.ApsAutoIsfLowTierBProfileName,
        StringKey.ApsAutoIsfLowTierCProfileName
    )

    /**
     * The profile name the coded profile settings hold for [rung] right now, tier A first; blank when that tier is unset.
     *
     * The automations that move a tier remember the rung they came from, not the names, and look the names up again here
     * when they put it back (2026-12-24, per explicit request). Remembering a name let a re-pick of a coded profile strand
     * the revert on the profile you had just replaced.
     */
    private fun rungRoleName(rung: Int, low: Boolean): String =
        (if (low) lowRoleLadder else standardRoleLadder).getOrNull(rung.coerceIn(0, 2))?.let { preferences.get(it).trim() }.orEmpty()

    // Capture the mutable role family from a uniquely configured base name, even if Current is stale.
    private fun roleKeyForProfileName(name: String): StringKey? {
        val role = configuredProfileRole(name, standardRoleLadder.map { preferences.get(it).trim() }, lowRoleLadder.map { preferences.get(it).trim() })
        if (role != null) return if (role.low) StringKey.ApsAutoIsfLowProfileName else StringKey.ApsAutoIsfStandardProfileName
        val current = listOf(StringKey.ApsAutoIsfStandardProfileName, StringKey.ApsAutoIsfLowProfileName)
            .filter { name.isNotBlank() && preferences.get(it) == name }
        return current.singleOrNull()
    }

    // Tier band for SMB/MildBoost coupling (2026-09-03): 0 = TierA (rung 0), 1 = TierB or TierC
    // (rung >= 1). B and C share one band so A→B and A→C nudge once; B↔C does not stack.
    private fun roleTierBandForIndex(index: Int): Int = if (index <= 0) 0 else 1

    // Shared A/B/C letter. Off-ladder is ignored when the other Current is on-ladder
    // (do not treat Steroid100-as-LowCurrent as TierA). Both off → 0.
    private fun sharedRoleLadderIndex(
        standardName: String = preferences.get(StringKey.ApsAutoIsfStandardProfileName),
        lowName: String = preferences.get(StringKey.ApsAutoIsfLowProfileName)
    ): Int {
        val stdIdx = ladderIndexOf(standardName, standardRoleLadder)
        val lowIdx = ladderIndexOf(lowName, lowRoleLadder)
        if (stdIdx < 0 && lowIdx < 0) return 0
        if (stdIdx < 0) return lowIdx
        if (lowIdx < 0) return stdIdx
        return maxOf(stdIdx, lowIdx)
    }

    // Letter in force for MorningRoleSwap / overnight Standard↔Low. Running role wins when it
    // is on its ladder (or its name matches a ladder slot even if Current is stale). Else the
    // on-ladder partner. -1 only when neither Current nor the running name is on a ladder.
    //
    // 2026-09-14: runningName MUST be the bare (original) profile name, not getProfileName()'s
    // customized one -- getCustomizedName() appends " (NNN%)" whenever percentage != 100
    // (ProfileSwitchExtension.kt), while every role pref/ladder entry is stored bare. Real incident:
    // High6PPoff/HighPP130Off/PodChangeHighPP130 all call switchToStandardAtSharedTier() specifically
    // WHILE a temporary percentage boost is still active (that IS what they're exiting), so the old
    // getProfileName() default handed this function "Profile150 (120%)" as runningName -- which could
    // never equal the bare "Profile150" standardName/ladder entries, knocking it off its own top-
    // priority "trust what's actually running" branch and onto a lower-priority fallback instead.
    // Confirmed against real careportal data: two same-day StandardCurrent drops (150->130) both
    // landed in the same minute as an "off120" (High6PPoff) note.
    private fun sourceRoleRung(
        standardName: String = preferences.get(StringKey.ApsAutoIsfStandardProfileName),
        lowName: String = preferences.get(StringKey.ApsAutoIsfLowProfileName),
        runningName: String = roleRunningName()
    ): Int = configuredRoleRung(runningName, standardName, lowName,
        standardRoleLadder.map { preferences.get(it).trim() }, lowRoleLadder.map { preferences.get(it).trim() })

    // Couple ApsAutoIsfSmbDeliveryBaseline (±0.01) and ApsAutoIsfMildBoostRatio (±0.25) to role-tier
    // band changes. Called from every auto that restores to TierA or escalates to TierB/C. No-op when
    // the band does not change (same pair rewrite, or B↔C).
    private fun applyRoleTierDeliveryNudge(previousBand: Int, newBand: Int) {
        if (previousBand == newBand) return
        val smb = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
        val mild = preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio)
        if (previousBand == 0 && newBand == 1) {
            val newSmb = (smb + 0.01).coerceAtMost(0.5)
            val newMild = (mild + 0.25).coerceAtMost(1.0)
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryBaseline, newSmb)
            preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, newMild)
            aapsLogger.info(LTag.APS, "RoleTierDelivery: elevate A→B/C smb ${round(smb, 2)}→${round(newSmb, 2)} mild ${round(mild, 2)}→${round(newMild, 2)}")
            addCarePortalNote(compactSettingNote("SM", newMild, 2, omitLeadingZero = true))
        } else if (previousBand == 1 && newBand == 0) {
            // 2026-12-11, per explicit request: this automatic step does not take either value below its default
            // (0.14 / 0.20). A value already lower, set by hand, is not raised and not lowered further.
            val newSmb = (smb - 0.01).coerceAtLeast(minOf(smb, SMB_BASELINE_DEFAULT))
            val newMild = (mild - 0.25).coerceAtLeast(minOf(mild, MILD_BOOST_DEFAULT))
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryBaseline, newSmb)
            preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, newMild)
            aapsLogger.info(LTag.APS, "RoleTierDelivery: restore B/C→A smb ${round(smb, 2)}→${round(newSmb, 2)} mild ${round(mild, 2)}→${round(newMild, 2)}")
            addCarePortalNote(compactSettingNote("SM", newMild, 2, omitLeadingZero = true))
        }
    }

    // Hard reset both MorningRoleSwap ladders to rung 0 (StandardTierA / LowTierA) and switch the
    // running profile if it was the previous live Standard or Low. Shared by AlarmHypoRoleRevert
    // and LowBgTierAReset. Also reverses the TierB/C SMB/MildBoost nudge when leaving an elevated
    // band. Returns true if a role actually changed.
    private fun resetStandardAndLowTiersToA(reason: String, note: String, throttleKey: String, throttleMinutes: Int): Boolean {
        // 2026-11-29, per explicit request: a Tier A reset also drops a running Steroid profile two tiers (see dropSteroidTwoTiers)
        val steroidDropped = dropSteroidTwoTiers(reason)
        return resetRolesToTierA(reason, note, throttleKey, throttleMinutes) || steroidDropped
    }

    private fun resetRolesToTierA(reason: String, note: String, throttleKey: String, throttleMinutes: Int): Boolean {
        val targetLow = resolveTieredProfileName(StringKey.ApsAutoIsfLowTierAProfileName, StringKey.ApsAutoIsfLowProfileName)
        val targetStandard = resolveTieredProfileName(StringKey.ApsAutoIsfStandardTierAProfileName, StringKey.ApsAutoIsfStandardProfileName)
            .ifBlank { preferences.get(StringKey.ApsAutoIsfStandardProfileName) }
        val currentLow = preferences.get(StringKey.ApsAutoIsfLowProfileName)
        val currentStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
        if (targetLow.isBlank() || targetStandard.isBlank()) return false
        if (currentLow == targetLow && currentStandard == targetStandard) return false
        if (!readyToRun(throttleKey, throttleMinutes)) return false
        if (!applySharedRoleRung(0, reason, announce = false)) return false
        sendSms("$reason: Low=$targetLow Standard=$targetStandard", noteTag = true)
        addCarePortalNote(note, smsText = lastSmsText)
        markRun(throttleKey)
        return true
    }

    // 2026-09-14 ProfileBatchAuto: one shared Standard/Low rung write, same lock-step pair
    // MorningRoleSwap uses (100+70 / 105+80 / 110+90). Switches the running profile when it
    // currently matches the previous live Standard or Low role.
    private fun applySharedRoleRung(
        newIndex: Int,
        reason: String,
        switchRunning: Boolean = true,
        announce: Boolean = true
    ): Boolean {
        if (newIndex !in standardRoleLadder.indices) return false
        // While MJ is on, the roles do not move up to tier B or C (2026-12-04, per explicit request)
        if (newIndex >= 1 && newIndex > sharedRoleLadderIndex() && mjTierLimitOn()) {
            aapsLogger.info(LTag.APS, "MJ: roles not moved up to tier ${'A' + newIndex} ($reason)")
            return false
        }
        val previousLow = preferences.get(StringKey.ApsAutoIsfLowProfileName)
        val previousStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
        val newLow = resolveTieredProfileName(lowRoleLadder[newIndex], StringKey.ApsAutoIsfLowProfileName).takeIf { it.isNotBlank() }
            ?: return false
        val newStandard = resolveTieredProfileName(standardRoleLadder[newIndex], StringKey.ApsAutoIsfStandardTierAProfileName)
            .ifBlank { preferences.get(StringKey.ApsAutoIsfStandardProfileName) }
            .takeIf { it.isNotBlank() } ?: return false
        // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
        val currentProfileName = profileFunction.getOriginalProfileName()
        val store = activePlugin.activeProfileSource.profile ?: return false
        if (store.getSpecificProfile(newLow) == null || store.getSpecificProfile(newStandard) == null) return false
        val role = configuredProfileRole(roleRunningName(currentProfileName), standardRoleLadder.map { preferences.get(it).trim() }, lowRoleLadder.map { preferences.get(it).trim() })
        val target = when {
            role != null -> if (role.low) newLow else newStandard
            currentProfileName == previousLow && currentProfileName != previousStandard -> newLow
            currentProfileName == previousStandard && currentProfileName != previousLow -> newStandard
            else -> ""
        }
        if (switchRunning && target.isNotBlank()) {
            // v3 persistence is asynchronous. The effective-profile event writes roles after activation.
            val requested = switchProfileIfNeeded(target, reassertSame = true, automation = reason)
            if (requested && announce) sendSms("$reason: Low=$newLow Standard=$newStandard")
            return requested
        }
        synchronized(profileRoleLock) {
            val previousTier = sharedRoleLadderIndex()
            val previousBand = roleTierBandForIndex(previousTier)
            preferences.put(StringKey.ApsAutoIsfLowProfileName, newLow)
            preferences.put(StringKey.ApsAutoIsfStandardProfileName, newStandard)
            applyRoleTierDeliveryNudge(previousBand, roleTierBandForIndex(newIndex))
            keepSteroidsOff()
            val currentTier = sharedRoleLadderIndex()
            if (currentTier != previousTier) {
                val shortNote = "ToTr${'A' + currentTier}"
                val fullNote = "$reason | profile=$currentProfileName | shared tier=${'A' + previousTier} -> ${'A' + currentTier}"
                val now = dateUtil.now()
                val noteTimestamp = NoteTimestampAllocator.next(now)
                NoteSmsTexts.save(preferences, noteTimestamp, shortNote, fullNote, now)
                saveCarePortalNote(shortNote, noteTimestamp)
            }
        }
        if (announce) sendSms("$reason: Low=$newLow Standard=$newStandard")
        return previousLow != newLow || previousStandard != newStandard || currentProfileName == previousLow || currentProfileName == previousStandard
    }

    // Overnight / MJ / hypo Standard↔Low: align both Currents to the letter already in force,
    // then switch to that role. No new StandardCurrentTier key — the letter is sourceRoleRung().
    // 2026-11-27, per explicit request: the automatic Low/Standard switches leave an active Steroid profile alone.
    // [evenOnSteroid] is for the deliberate ones: StepsSteroidsOff (it ends steroids), the MJ buttons and List 1's Standard/Low codes.
    private fun switchToLowAtSharedTier(durationInMinutes: Int = 0, evenOnSteroid: Boolean = false) {
        if (reductionHolds(false, "switchToLowAtSharedTier")) return
        if (!evenOnSteroid && steroidManaged()) {
            aapsLogger.debug(LTag.APS, "switchToLowAtSharedTier: Steroid profile ${profileFunction.getOriginalProfileName()} runs - left as it is")
            return
        }
        val idx = sourceRoleRung()
        if (idx < 0) return
        val target = preferences.get(lowRoleLadder[idx]).trim()
        if (target.isNotBlank()) switchProfileIfNeeded(target, durationInMinutes)
    }

    // 2026-12-03, per explicit request: "BsUpAM", a morning path of BasalUp for when only the MJ state or the pod age holds
    // BasalUp back. 3 Dec Live: Low tier A (Profile70) from 07:11, BG rising slowly 6.6 -> 8.0 after 08:00, MJ2 and pod 33 h,
    // so BasalUp could not open before 12:00. MJ2 follows a low (4.2 at 05:33 that day), so this path needs no BG under 4.5 in
    // the last 3 hours, BG 7.5+, a steady rise (Delta and SDelta 0.1+) and HP1 6.0+. Once per morning. Returns true when it fired.
    // Kept out of invoke() (JVM method size).
    private fun basalUpMorning(g: Double, d: Double, sd: Double, stepsOk: Boolean, onLowFamily: Boolean, profilePercentage: Int, iob: Double, cob: Double): Boolean {
        if (!isTimeBetween(8, 0, 12, 0)) return false
        if (g < 135.1 /* 7.5 mmol */ || d < 1.8 /* 0.1 mmol */ || sd < 1.8 /* 0.1 mmol */) return false
        if (!stepsOk || !onLowFamily || profilePercentage != 100) return false
        if (!steroidsOffGate() || activeTtMgdl() != null) return false
        // No readings in the window counts as not safe.
        val low3h = recentLowBgMgdl(180) ?: return false
        if (low3h < 81.1 /* 4.5 mmol */) return false
        val hp1 = hypoPrediction1Mmol(g, iob, sd, cob) ?: return false
        if (hp1 < 6.0) return false
        if (!readyToRun("BasalUpAM", 240)) return false
        // 2026-12-25, per explicit request: only claim this fired when the switch was allowed. The weight, the SMS, the note and the
        // four hour mark used to run even when switchToStandardAtSharedTier refused, so a refused BsUpAM said it had worked and then
        // had no second chance that morning. Nothing is marked here, so the next loop run tries again.
        if (!switchToStandardAtSharedTier(automation = "BsUpAM")) {
            aapsLogger.debug(LTag.APS, "BsUpAM: the Standard switch was refused - not marked, will try again")
            return false
        }
        setBgAccelIsfWeight(0.50)
        sendSms("BsUpAM: g=${round(g / 18.0182, 1)} d=${round(d / 18.0182, 2)} sd=${round(sd / 18.0182, 2)} HP1=${round(hp1, 1)} low3h=${round(low3h / 18.0182, 1)}", noteTag = true)
        addCarePortalNote("BsUpAM", smsText = lastSmsText)
        markRun("BasalUpAM")
        return true
    }

    /**
     * Switches to the Standard role at the rung in force. Returns true when the switch was allowed to go ahead, which is not the
     * same as the profile having changed: it is already true when the target role is the profile that runs.
     *
     * 2026-12-25, per explicit request: it used to report nothing, so a caller could not tell that it had refused. `basalUpMorning`
     * then wrote its note and burnt its four hour mark on a morning where no switch happened at all.
     */
    private fun switchToStandardAtSharedTier(durationInMinutes: Int = 0, evenOnSteroid: Boolean = false, automation: String = "AutoISF Standard switch"): Boolean {
        if (reductionHolds(false, automation)) return false
        if (!evenOnSteroid && steroidManaged()) {
            aapsLogger.debug(LTag.APS, "switchToStandardAtSharedTier: Steroid profile ${profileFunction.getOriginalProfileName()} runs - left as it is")
            return false
        }
        val idx = sourceRoleRung()
        if (idx < 0) return false
        val target = preferences.get(standardRoleLadder[idx]).trim()
        if (target.isBlank()) return false
        val switched = switchProfileIfNeeded(target, durationInMinutes, automation = automation)
        // 2026-12-15: a switch to MJ's Standard tier A profile goes back to the usual one when MJ ends in the day (see mjEndedSwitchBack)
        if (switched && idx == 0 && durationInMinutes == 0 && mjTierLimitOn())
            preferences.put(LongNonKey.ApsAutoIsfMjStandardSwitchAt, dateUtil.now())
        return true
    }

    /**
     * 2026-12-15, per explicit request: MJ ended outside the night (see [isMjNight]). If the running profile is still the one a
     * Standard switch put on while MJ was on (MJ's Standard tier A, the Low tier C profile), switch to the usual Standard tier A
     * profile, with no end time. Call it after MJ is set to NOMJremains and before the next loop run puts the slot back.
     */
    private fun mjEndedSwitchBack(automation: String) {
        val switchAt = preferences.get(LongNonKey.ApsAutoIsfMjStandardSwitchAt)
        preferences.put(LongNonKey.ApsAutoIsfMjStandardSwitchAt, 0L)
        val local = Instant.ofEpochMilli(dateUtil.now()).atZone(AppTimeZone.current())
        if (switchAt <= 0L || isMjNight(local.hour * 60 + local.minute)) return
        val saved = preferences.get(StringNonKey.ApsAutoIsfStandardTierAOwnName)
        if (!saved.startsWith("=")) return
        val own = saved.removePrefix("=").trim()
        val running = persistenceLayer.getProfileSwitchActiveAt(dateUtil.now()) ?: return
        val mjTierA = preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim()
        if (own.isEmpty() || running.profileName != mjTierA || abs(running.timestamp - switchAt) > 60_000L) return
        if (switchProfileIfNeeded(own, automation = automation)) {
            sendSms("$automation: back to Standard tier A $own", noteTag = true)
            addCarePortalNote("MJtA", smsText = lastSmsText)
        }
    }

    /**
     * Steroid100 is the baseline of an active steroid course and also the QuickLaunch turn-off target.
     * The explicit Steroids state distinguishes those two uses of that profile.
     */
    private fun steroidTierProfileRunning(): Boolean {
        val running = profileFunction.getOriginalProfileName().trim()
        if (running.isBlank()) return false
        val ladder = steroidLadderNames()
        if (running in ladder.drop(1)) return true
        return running == ladder.first() && checkAutomationState("Steroids", "SteroidsON")
    }

    // 2026-12-05, per explicit request: "Steroids use tier C". While Steroids are ON the steroid profile is Standard tier C (the
    // steroid buttons switch to it at once), and the usual tier rules run instead of the steroid automations. Steroids Off puts the
    // old tier C back.
    private fun steroidsUseTierC(): Boolean = preferences.get(BooleanKey.ApsAutoIsfSteroidsUseTierC)

    /** True when the steroid automations look after a running steroid profile: only without "Steroids use tier C". */
    private fun steroidManaged(): Boolean = !steroidsUseTierC() && steroidTierProfileRunning()

    /** The "Steroids Off" condition of the usual automations. Always true with "Steroids use tier C". */
    private fun steroidsOffGate(): Boolean = steroidsUseTierC() || checkAutomationState("Steroids", "Steroids Off")

    /** The steroid step now: Standard tier C with "Steroids use tier C", else the running profile. */
    private fun steroidNow(): String =
        if (steroidsUseTierC()) preferences.get(standardRoleLadder[2]).trim() else profileFunction.getProfileName()

    /** Puts [name] into Standard tier C and saves the old tier C once, for Steroids Off. Steroids ON turns the setting on. */
    private fun steroidToTierC(name: String) {
        if (config.AAPSCLIENT) return
        preferences.put(BooleanKey.ApsAutoIsfSteroidsUseTierC, true)
        val steroid = name.trim()
        if (steroid.isBlank() || activePlugin.activeProfileSource.profile?.getSpecificProfile(steroid) == null) return
        val before = preferences.get(standardRoleLadder[2]).trim()
        if (before == steroid) return
        if (preferences.get(StringKey.ApsAutoIsfSteroidTierCSaved).isBlank()) preferences.put(StringKey.ApsAutoIsfSteroidTierCSaved, before)
        preferences.put(standardRoleLadder[2], steroid)
        sendSms("Steroids: tier C $before -> $steroid", noteTag = true)
        aapsLogger.debug(LTag.APS, "Steroids use tier C: tier C $before -> $steroid")
    }

    /**
     * Steroids Off: the profile goes to tier B (2026-12-05, per explicit request), Low tier B when a Low profile runs, else Standard
     * tier B. Then the saved tier C comes back. The switch comes first, while the steroid profile still counts as tier C, so the MJ
     * rule does not see it as a step up.
     */
    // [always] true: the Steroids Off button, which goes to tier B even with no tier C saved
    private fun restoreTierCAfterSteroids(always: Boolean = false) {
        val saved = preferences.get(StringKey.ApsAutoIsfSteroidTierCSaved).trim()
        if (saved.isBlank() && !always) return
        val steroid = preferences.get(standardRoleLadder[2]).trim()
        val onLow = ladderIndexOf(profileFunction.getOriginalProfileName().trim(), lowRoleLadder) >= 0
        val tierB = preferences.get(if (onLow) lowRoleLadder[1] else standardRoleLadder[1]).trim()
        if (tierB.isNotBlank()) switchProfileIfNeeded(tierB, reassertSame = true, automation = "Steroids Off: tier B")
        if (saved.isNotBlank()) preferences.put(standardRoleLadder[2], saved)
        preferences.put(StringKey.ApsAutoIsfSteroidTierCSaved, "")
        sendSms("Steroids Off: tier C $steroid -> $saved, profile $tierB", noteTag = true)
        aapsLogger.debug(LTag.APS, "Steroids use tier C: tier C back $steroid -> $saved")
    }

    /**
     * Every loop: Steroids ON (any path) turns the setting on (2026-12-05, per explicit request). Tier C goes back when Steroids are
     * Off (any path, e.g. StepsSteroidsOff).
     */
    private fun syncSteroidTierC() {
        if (config.AAPSCLIENT) return
        if (checkAutomationState("Steroids", "SteroidsON")) {
            if (!steroidsUseTierC()) preferences.put(BooleanKey.ApsAutoIsfSteroidsUseTierC, true)
            return
        }
        if (preferences.get(StringKey.ApsAutoIsfSteroidTierCSaved).isNotBlank()) restoreTierCAfterSteroids()
    }

    /**
     * Re-arm limit for the 5-minute TT nudges (2026-11-28, per explicit request): EarlyDawnSlowRise and StuckRisingSlowly re-arm
     * every ~6 minutes while their slow-rise test holds. Live 28 Oct-28 Nov: no run of 3 or fewer TTs went to 4.5 mmol or below
     * within 3 h; the runs of 4+ did (EDSR 26 Nov x9 and 28 Nov x4 both 4.0, StuckRisingSlowly 16 Nov 3.7 and 11 Nov 4.4).
     * So at most [REARM_MAX] TTs per block in any rolling 30 minutes, plus an optional IOB limit ([maxIob], EDSR 0.9 U: the
     * first-fire 90th percentile was 0.83 U, 28 Nov's 4th re-arm 0.93 U). In memory only: a restart clears it.
     */
    private val reArmTimes = HashMap<String, ArrayDeque<Long>>()

    private fun reArmAllowed(key: String, iob: Double? = null, maxIob: Double? = null): Boolean {
        val now = dateUtil.now()
        val times = reArmTimes.getOrPut(key) { ArrayDeque() }
        while (times.isNotEmpty() && now - times.first() >= 30 * 60_000L) times.removeFirst()
        if (times.size >= REARM_MAX) {
            aapsLogger.debug(LTag.APS, "$key: held back, ${times.size} TTs in the last 30 min")
            return false
        }
        if (maxIob != null && iob != null && iob >= maxIob) {
            aapsLogger.debug(LTag.APS, "$key: held back, IOB ${String.format("%.2f", iob)} >= $maxIob U")
            return false
        }
        return true
    }

    private fun noteReArm(key: String) {
        reArmTimes.getOrPut(key) { ArrayDeque() }.addLast(dateUtil.now())
    }

    /**
     * Steroid-day IobTH floor (2026-11-27, per explicit request), the companion of iobTHDaytimeFloor (which needs Steroids Off).
     * 08:00-22:00, a Steroid profile at 100%, LowBG NO50rec, no TT, BG 6.5 mmol or more and not falling: an IobTH below the running
     * tier's own level goes back to it (Steroid 110 75, 130 78, 150 81, 190 84, 250 88 - what the steroid buttons set). On steroid
     * days Set50/Extra50/GentleHypoRisk/EveningTH and the evening/night ceilings lowered it and every other daytime restore needs
     * Steroids Off. At most every 30 minutes. Outside invoke() (JVM method size).
     */
    private fun applySteroidIobThFloor(g: Double, delta: Double, profilePercent: Int, iobTh: Int) {
        if (!readyToRun("SteroidIobThFloor", 30) || !isTimeBetween(8, 0, 22, 0) || profilePercent != 100) return
        if (!checkAutomationState("LowBG", "NO50rec") || activeTtMgdl() != null) return
        if (g < 117.1 /* 6.5 mmol */ || delta < 0.0 || !steroidManaged()) return
        val running = profileFunction.getOriginalProfileName().trim()
        val level = listOf(
            StringKey.ApsAutoIsfSteroid110ProfileName to 75, StringKey.ApsAutoIsfSteroid130ProfileName to 78,
            StringKey.ApsAutoIsfSteroid150ProfileName to 81, StringKey.ApsAutoIsfSteroid190ProfileName to 84,
            StringKey.ApsAutoIsfSteroid250ProfileName to 88
        ).firstOrNull { preferences.get(it.first).trim() == running }?.second ?: return
        if (iobTh >= level) return
        preferences.put(IntKey.ApsAutoIsfIobThPercent, level)
        sendSms("steroid iobTHfloor: iobTH $iobTh->$level% ($running)", noteTag = true)
        addCarePortalNote("THstr", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "SteroidIobThFloor: $running iobTH $iobTh -> $level (g=${String.format("%.1f", g / 18.016)}mmol)")
        markRun("SteroidIobThFloor")
    }

    /** Set50's profile (2026-11-27, per explicit request): on a Steroid profile that profile itself at 50%, else the Low rung. */
    // 2026-11-29, per explicit request: a Steroid profile drops two tiers for the 50% (e.g. Steroid190 -> Steroid130); the profile
    // that ran (saved by markSet50FromStandard) comes back at 100% when the 50% ends
    private fun set50ProfileName(): String =
        if (steroidManaged()) {
            val running = profileFunction.getOriginalProfileName().trim()
            val dropPending = running == preferences.get(StringKey.ApsAutoIsfSteroidDropProfile).trim() &&
                preferences.get(StringKey.ApsAutoIsfSteroidDropResumeProfile).isNotBlank()
            if (dropPending || pendingSet50Steroid() != null) running
            else steroidTwoTiersDown(running, steroidLadderNames()) ?: running
        } else lowNameForRunningTier()

    private fun requestHighOldPodSteroidIncrease(now: Long): Boolean {
        val lastIncrease = preferences.get(LongKey.ApsAutoIsfHighOldPodSteroidIncreaseAt)
        if (lastIncrease != 0L && now - lastIncrease < T.hours(3).msecs()) return false
        if (timedSwitchRuns()) return false

        val running = profileFunction.getOriginalProfileName().trim()
        val ladder = steroidLadderNames()
        val tier = ladder.indexOf(running)
        if (running.isBlank() || tier < 0) return false
        val target = ladder.getOrNull(tier + 1)?.takeIf { it.isNotBlank() && it != running } ?: return false
        if (!switchProfileIfNeeded(target, automation = "HighOldPod steroid tier increase")) return false

        preferences.put(LongKey.ApsAutoIsfHighOldPodSteroidIncreaseAt, now)
        addCarePortalNote("StUp1")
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
     * to the Steroid profile two tiers lower at 100% (e.g. Steroid190 -> Steroid130) and save the one that ran, for the Usual2forTH
     * conditions to put back. Once per pending drop, and not within 3 h of the previous drop. True when the switch was requested.
     */
    private fun dropSteroidTwoTiers(reason: String): Boolean {
        if (!steroidManaged()) return false
        if (preferences.get(StringKey.ApsAutoIsfSteroidDropResumeProfile).isNotBlank()) return false
        val now = dateUtil.now()
        if (now - preferences.get(LongKey.ApsAutoIsfSteroidDropAt) < STEROID_DROP_REPEAT_MS) return false
        val running = profileFunction.getOriginalProfileName().trim()
        val ladder = steroidLadderNames()
        val set50Resume = set50SteroidResume(
            saved = preferences.get(StringKey.ApsAutoIsfSet50ResumeProfile),
            running = running,
            ladder = ladder,
            markAt = preferences.get(LongKey.ApsAutoIsfSet50FromStandardAt),
            now = now
        )
        if (set50Resume != null) {
            aapsLogger.debug(LTag.APS, "StDrop2 skipped: Set50 already reduced $set50Resume to $running")
            return false
        }
        val lower = steroidTwoTiersDown(running, ladder) ?: return false
        if (!switchProfileIfNeeded(lower, reassertSame = true, automation = "StDrop2 ($reason)", endsReduction = true)) return false
        preferences.put(StringKey.ApsAutoIsfSteroidDropResumeProfile, running)
        preferences.put(StringKey.ApsAutoIsfSteroidDropProfile, lower)
        preferences.put(LongKey.ApsAutoIsfSteroidDropAt, now)
        sendSms("SteroidDrop2 ($reason): $running -> $lower", noteTag = true)
        addCarePortalNote("StDrop2", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Steroid two-tier drop $running -> $lower ($reason)")
        return true
    }

    private fun steroidDropResumeName(next: String): String? {
        val saved = preferences.get(StringKey.ApsAutoIsfSteroidDropResumeProfile).trim()
        if (saved.isBlank()) return null
        val dropped = preferences.get(StringKey.ApsAutoIsfSteroidDropProfile).trim()
        val target = next.trim()
        val age = dateUtil.now() - preferences.get(LongKey.ApsAutoIsfSteroidDropAt)
        val decision = when {
            age !in 0L..SET50_STEROID_RESUME_MAX_MS -> "expired, outside restore window"
            timedSwitchRuns() -> "deferred, timed switch or profile change pending"
            target != dropped -> "deferred, dropped profile no longer selected"
            activePlugin.activeProfileSource.profile?.getSpecificProfile(saved) == null -> "blocked, saved profile missing"
            else -> "selected, dropped profile matched"
        }
        aapsLogger.debug(LTag.APS, "Steroid restore | saved=$saved | candidate=$target | $decision")
        if (age !in 0L..SET50_STEROID_RESUME_MAX_MS) clearSteroidDropResume()
        return saved.takeIf { decision == "selected, dropped profile matched" }
    }

    private fun cancelPendingSteroidRestore() {
        val dropSaved = preferences.get(StringKey.ApsAutoIsfSteroidDropResumeProfile).trim()
        val set50Saved = preferences.get(StringKey.ApsAutoIsfSet50ResumeProfile).trim()
        val steroidSet50 = set50Saved.isNotEmpty() && set50Saved in steroidLadderNames()
        if (dropSaved.isNotEmpty()) clearSteroidDropResume()
        if (steroidSet50) {
            preferences.put(LongKey.ApsAutoIsfSet50FromStandardAt, 0L)
            preferences.put(StringKey.ApsAutoIsfSet50ResumeProfile, "")
        }
        if (dropSaved.isNotEmpty() || steroidSet50) {
            aapsLogger.debug(LTag.APS, "Steroid restore cancelled by Steroids Off")
        }
    }

    private fun clearSteroidDropResume() {
        preferences.put(StringKey.ApsAutoIsfSteroidDropResumeProfile, "")
        preferences.put(StringKey.ApsAutoIsfSteroidDropProfile, "")
    }

    // 2026-11-29, per explicit request: Usual2forTH itself never runs on Steroids (Steroids Off and iobTH < 70 gates; the Steroid iobTH
    // floor keeps iobTH at 75-88), so its block conditions without those two gates put the saved Steroid tier back. Nothing else of
    // Usual2forTH is applied. Kept out of invoke() (JVM method size).
    private fun restoreSteroidDropAtUsual2(u2block: String, g: Double): Boolean {
        val back = steroidDropResumeName(profileFunction.getOriginalProfileName()) ?: return false
        if (!switchProfileIfNeeded(back, reassertSame = true, automation = "SteroidBack (Usual2forTH $u2block)", endsReduction = true)) return false
        clearSteroidDropResume()
        sendSms("SteroidBack [b$u2block]: g=${String.format("%.1f", g / 18.016)} -> $back", noteTag = true)
        addCarePortalNote("StBack-$u2block", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Steroid two-tier drop restored to $back (Usual2forTH block $u2block)")
        markRun("Usual2forTH")
        return true
    }

    /** The Steroid tier profile saved by a Set50 that still waits to come back (see [set50SteroidResume]), or null. */
    private fun pendingSet50Steroid(): String? {
        val saved = set50SteroidResume(
            saved = preferences.get(StringKey.ApsAutoIsfSet50ResumeProfile),
            running = profileFunction.getOriginalProfileName(),
            ladder = steroidLadderNames(),
            markAt = preferences.get(LongKey.ApsAutoIsfSet50FromStandardAt),
            now = dateUtil.now()
        ) ?: return null
        return saved.takeIf { activePlugin.activeProfileSource.profile?.getSpecificProfile(it) != null }
    }

    // 2026-11-30, per explicit request: after a Set50 from a Steroid tier profile that ended overnight, the Usual2forTH blocks put the
    // saved Steroid profile back at 100% (only the profile; iobTH, acce and the rest of Usual2forTH are not applied). True when the
    // switch was requested.
    private fun restoreSet50SteroidAtUsual2(u2block: String, g: Double): Boolean {
        val back = pendingSet50Steroid() ?: return false
        if (!switchProfileIfNeeded(back, reassertSame = true, automation = "Set50 SteroidBack (Usual2forTH $u2block)", endsReduction = true)) return false
        preferences.put(LongKey.ApsAutoIsfSet50FromStandardAt, 0L)
        preferences.put(StringKey.ApsAutoIsfSet50ResumeProfile, "")
        sendSms("Set50 SteroidBack [b$u2block]: g=${String.format("%.1f", g / 18.016)} -> $back", noteTag = true)
        addCarePortalNote("S50Bk-$u2block", smsText = lastSmsText)
        aapsLogger.debug(LTag.APS, "Set50 Steroid profile restored to $back (Usual2forTH block $u2block)")
        markRun("Usual2forTH")
        return true
    }

    // Standard/Low role writes stay on the Steroids Off protocol. Never invent SteroidsON from these.
    // 2026-11-27, per explicit request: except while a Steroid profile runs - the roles are still written, the state stays ON.
    private fun keepSteroidsOff() {
        // 2026-12-05: with "Steroids use tier C" only the steroid buttons and Steroids Off change the state
        if (steroidsUseTierC() || steroidTierProfileRunning()) return
        try {
            if (!checkAutomationState("Steroids", "Steroids Off")) {
                setAutomationState("Steroids", "Steroids Off")
            }
        } catch (e: IllegalStateException) {
            aapsLogger.error(LTag.APS, "keepSteroidsOff cannot write Steroids Off", e)
        }
    }

    private enum class ProfileBatchSlot { LOW_A, LOW_B, LOW_C, STD_A, STD_B, STD_C, OTHER }

    private fun currentProfileBatchSlot(): ProfileBatchSlot {
        // getOriginalProfileName(), not getProfileName() -- see sourceRoleRung()'s own 2026-09-14
        // doc comment. A %-boosted running profile must still be recognized as its bare role.
        val running = profileFunction.getOriginalProfileName()
        val lowRole = preferences.get(StringKey.ApsAutoIsfLowProfileName)
        val stdRole = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
        val lowIdx = ladderIndexOf(lowRole, lowRoleLadder)
        val stdIdx = ladderIndexOf(stdRole, standardRoleLadder)
        if (running == lowRole) return when (if (lowIdx >= 0) lowIdx else sharedRoleLadderIndex(stdRole, lowRole)) {
            0 -> ProfileBatchSlot.LOW_A
            1 -> ProfileBatchSlot.LOW_B
            else -> ProfileBatchSlot.LOW_C
        }
        if (running == stdRole) return when (if (stdIdx >= 0) stdIdx else sharedRoleLadderIndex(stdRole, lowRole)) {
            0 -> ProfileBatchSlot.STD_A
            1 -> ProfileBatchSlot.STD_B
            else -> ProfileBatchSlot.STD_C
        }
        return ProfileBatchSlot.OTHER
    }

    // Toggle2 / hold-basic: StandardCurrent+LowCurrent back to StandardTierA/LowTierA.
    // Leaves SteroidTier A–F and any running SteroidsON profile alone.
    private fun revertProfileBatchToBasic(reason: String): Boolean {
        return resetStandardAndLowTiersToA(
            reason = "ProfileBatchRevert ($reason)",
            note = "BtchRst",
            throttleKey = "ProfileBatchRevert",
            throttleMinutes = 5
        )
    }

    // Toggle3 / hold-TierC: StandardCurrent+LowCurrent to StandardTierC/LowTierC.
    // Same SteroidsON leave-alone as Toggle2. No-op (no SMS) when already on C.
    private fun revertProfileBatchToTierC(reason: String): Boolean {
        val targetLow = resolveTieredProfileName(StringKey.ApsAutoIsfLowTierCProfileName, StringKey.ApsAutoIsfLowProfileName)
        val targetStandard = resolveTieredProfileName(StringKey.ApsAutoIsfStandardTierCProfileName, StringKey.ApsAutoIsfStandardProfileName)
            .ifBlank { preferences.get(StringKey.ApsAutoIsfStandardProfileName) }
        val currentLow = preferences.get(StringKey.ApsAutoIsfLowProfileName)
        val currentStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
        if (targetLow.isBlank() || targetStandard.isBlank()) return false
        if (currentLow == targetLow && currentStandard == targetStandard) return false
        if (!readyToRun("ProfileBatchRevertC", 5)) return false
        val ok = applySharedRoleRung(2, "ProfileBatchRevertC ($reason)")
        if (ok) {
            addCarePortalNote("BtchRstC")
            markRun("ProfileBatchRevertC")
        }
        return ok
    }

    // Toggle2 and Toggle3 are holds at opposite ends of the Off ladder — they cannot both be on.
    private fun setProfileBatchRevertA(enabled: Boolean, reason: String) {
        preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled, enabled)
        if (enabled) {
            preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled, false)
            revertProfileBatchToBasic(reason)
        }
    }

    private fun setProfileBatchRevertC(enabled: Boolean, reason: String) {
        preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled, enabled)
        if (enabled) {
            preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled, false)
            revertProfileBatchToTierC(reason)
        }
    }

    // One step on the Steroids Off map only: LowA→B→C→StdA→B→C. No SteroidTier rungs.
    // Down is the reverse (StdA→LowC; lock-step B/C rungs step down together).
    private fun stepProfileBatch(up: Boolean, why: String): Boolean {
        if (!readyToRun("ProfileBatchStep", 30)) return false
        val slot = currentProfileBatchSlot()
        val ok = if (up) when (slot) {
            ProfileBatchSlot.LOW_A -> applySharedRoleRung(1, "ProfileBatchUp $why")
            ProfileBatchSlot.LOW_B -> applySharedRoleRung(2, "ProfileBatchUp $why")
            ProfileBatchSlot.LOW_C -> {
                // 2026-09-14 drift fix: this used to write ONLY StandardProfileName (to TierA),
                // leaving LowProfileName stale at TierC -- the same asymmetric-write bug as the
                // ProfileSwitchDialog one (see its own 2026-09-14 comment). switchRunning=false
                // because applySharedRoleRung would otherwise switch the RUNNING profile back onto
                // the now-updated Low (since we're still ON Low at this instant) instead of crossing
                // over onto Standard, which is the whole point of stepping "up" past Low's ceiling.
                if (applySharedRoleRung(0, "ProfileBatchUp $why", switchRunning = false, announce = false)) {
                    val std = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
                    switchProfileIfNeeded(std)
                    sendSms("ProfileBatchUp $why: LowC -> Standard $std")
                    true
                } else false
            }
            ProfileBatchSlot.STD_A -> applySharedRoleRung(1, "ProfileBatchUp $why")
            ProfileBatchSlot.STD_B -> applySharedRoleRung(2, "ProfileBatchUp $why")
            else -> false
        } else when (slot) {
            ProfileBatchSlot.STD_C -> applySharedRoleRung(1, "ProfileBatchDn $why")
            ProfileBatchSlot.STD_B -> applySharedRoleRung(0, "ProfileBatchDn $why")
            ProfileBatchSlot.STD_A -> applySharedRoleRung(2, "ProfileBatchDn $why").also {
                val low = preferences.get(StringKey.ApsAutoIsfLowProfileName)
                if (low.isNotBlank()) switchProfileIfNeeded(low)
            }
            ProfileBatchSlot.LOW_C -> applySharedRoleRung(1, "ProfileBatchDn $why")
            ProfileBatchSlot.LOW_B -> applySharedRoleRung(0, "ProfileBatchDn $why")
            else -> false
        }
        if (ok) {
            addCarePortalNote(if (up) "BtchUp" else "BtchDn")
            markRun("ProfileBatchStep")
        }
        return ok
    }

    // LowBgTierAReset lookback: true if [series] (oldest-first timestamp→mg/dL) contains a continuous
    // stretch of at least [sustainedMinutes] entirely below [maxMgdl], with no StepsCount sample in
    // that same wall-clock window having steps60min > [maxSteps60]. Gaps wider than [maxGapMinutes]
    // break a streak (missing data is never "sustained low").
    private fun sustainedLowEpisodeWithoutHighSteps(
        series: List<Pair<Long, Double>>,
        steps: List<SC>,
        sustainedMinutes: Int,
        maxMgdl: Double,
        maxSteps60: Int,
        maxGapMinutes: Int = 5,
        ignoreAt: (Long) -> Boolean = { false }
    ): Boolean {
        if (series.size < 2) return false
        val needMs = T.mins(sustainedMinutes.toLong()).msecs()
        val maxGapMs = T.mins(maxGapMinutes.toLong()).msecs()
        var streakStart = -1L
        var prevTs = -1L
        fun streakQualifies(endTs: Long): Boolean {
            if (streakStart < 0L || endTs - streakStart < needMs) return false
            if (useLiveStepsOnVirtual()) {
                return liveStepsMirror.noHighStepsDuring(
                    series.filter { it.first in streakStart..endTs }.map { it.first }, maxSteps60
                )
            }
            return steps.none { it.timestamp in streakStart..endTs && it.steps60min > maxSteps60 }
        }
        for ((ts, mgdl) in series) {
            if (prevTs >= 0L && ts - prevTs > maxGapMs) {
                if (streakQualifies(prevTs)) return true
                streakStart = -1L
            }
            // 2026-10-07: a reading at an ignored time (01:00-07:00) counts as not low, so it can neither start nor extend an episode.
            if (mgdl < maxMgdl && !ignoreAt(ts)) {
                if (streakStart < 0L) streakStart = ts
            } else {
                if (streakQualifies(prevTs)) return true
                streakStart = -1L
            }
            prevTs = ts
        }
        return prevTs >= 0L && streakQualifies(prevTs)
    }

    // Added 2026-08-23. Classifies the CURRENTLY RUNNING profile against all eight coded roles (Standard/
    // Low plus the six Steroid tiers) in one place, with explicit defaults for a profile that matches
    // none of them -- e.g. a profile picked manually that was never assigned to any role, or one of these
    // roles re-pointed at a profile another role also still points to. Per-request defaults: strength
    // defaults to "Low", steroidTier defaults to "100" (steroids off/baseline) when unrecognized.
    //
    // Deliberately NOT wired into any existing gate here -- BolusGivenMild/BolusGivenBg3's own
    // profileName!=lowProfileName checks, onNormalProfile, onCurrentProfileEither, etc. all still do
    // their own direct, narrower comparisons exactly as before. This is new, additive, read-only
    // infrastructure: a single place future code (or a future retrofit of the existing scattered checks,
    // if wanted) can ask "what role is the running profile in" and get a defined answer instead of
    // silently falling through every individual equality check.
    data class ProfileRoleClassification(val strength: String, val steroidTier: String)

    fun classifyCurrentProfileRole(): ProfileRoleClassification {
        // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
        val name = profileFunction.getOriginalProfileName()
        val strength = when (name) {
            preferences.get(StringKey.ApsAutoIsfStandardProfileName) -> "Standard"
            preferences.get(StringKey.ApsAutoIsfLowProfileName)      -> "Low"
            else                                                     -> "Low"
        }
        val steroidTier = when (name) {
            preferences.get(StringKey.ApsAutoIsfSteroid100ProfileName) -> "100"
            preferences.get(StringKey.ApsAutoIsfSteroid110ProfileName) -> "110"
            preferences.get(StringKey.ApsAutoIsfSteroid130ProfileName) -> "130"
            preferences.get(StringKey.ApsAutoIsfSteroid150ProfileName) -> "150"
            preferences.get(StringKey.ApsAutoIsfSteroid190ProfileName) -> "190"
            preferences.get(StringKey.ApsAutoIsfSteroid250ProfileName) -> "250"
            preferences.get(StringKey.ApsAutoIsfSteroid300ProfileName) -> "300"
            else                                                       -> "100"
        }
        return ProfileRoleClassification(strength, steroidTier)
    }

    // 2026-10-07: the Low profile for a 50% reduction. When the running profile sits on a Standard or Low rung it is the Low
    // rung of that same letter, so the reduction follows the tier being run even if the saved roles lag behind (switching to
    // a Standard B profile by hand left Low current on Tier A, and the 50% profile came out as Low A). Otherwise Low current.
    private fun lowNameForRunningTier(): String {
        val running = roleRunningName()
        val index = ladderIndexOf(running, standardRoleLadder).takeIf { it >= 0 } ?: ladderIndexOf(running, lowRoleLadder)
        val rung = if (index >= 0) preferences.get(lowRoleLadder[index]).trim() else ""
        return rung.ifBlank { preferences.get(StringKey.ApsAutoIsfLowProfileName) }
    }

    private fun clearNightFloor() {
        preferences.put(StringKey.ApsAutoIsfNightFloorFrom, "")
        preferences.put(LongKey.ApsAutoIsfNightFloorUntil, 0L)
    }

    /** The running profile as the tier rules see it: the replaced Low profile while the night floor runs (see nightFloorRoleName). */
    private fun roleRunningName(running: String = profileFunction.getOriginalProfileName()): String = nightFloorRoleName(
        running.trim(), preferences.get(lowRoleLadder[NIGHT_LOW_FLOOR_RUNG]).trim(),
        preferences.get(StringKey.ApsAutoIsfNightFloorFrom).trim(), preferences.get(LongKey.ApsAutoIsfNightFloorUntil), dateUtil.now(),
    )

    // True while a switch with a length runs, or a switch is still pending (see steroidDropResumeName).
    private fun timedSwitchRuns(): Boolean {
        if (profileFunction.isProfileChangePending()) return true
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value ?: return false
        return running.originalDuration != 0L
    }

    // True when the running profile is not a plain permanent 100% switch, or a switch is still pending (see applyCurrentProfileAt100).
    private fun reductionStillRuns(): Boolean {
        if (profileFunction.isProfileChangePending()) return true
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value ?: return true
        return !plainPermanent100(running.originalPercentage, running.originalTimeshift, running.originalDuration)
    }

    // End a temporary percentage switch at 100%, using a role explicitly identified at onset or by the actual base name.
    // [set50Standard] (2026-11-27): only PP50.Off and Usual2forTH pass true; the hypo-risk callers (Skittles, Extra50 ...) never
    // go back to Standard here and leave the Set50 mark as it is.
    private fun applyCurrentProfileAt100(automation: String, set50Standard: Boolean = false, steroidDropRestore: Boolean = false) {
        val profileStore = activePlugin.activeProfileSource.profile ?: return
        val originalName = roleRunningName()
        // 2026-11-30, per explicit request: the role saved by a reduction is used only while a reduction still runs (a percentage,
        // time shift or length, or a switch still pending). 30 Nov Live 01:55: Extra50% on Steroid190 at 100% read the Standard
        // role saved by a 2 min 110% boost at 20:35 and switched to Profile110, so the Steroid profile was lost.
        val savedRole = if (reductionStillRuns()) preferences.get(StringKey.ApsAutoIsfLastReductionRoleKey) else ""
        val savedName = listOf(StringKey.ApsAutoIsfStandardProfileName, StringKey.ApsAutoIsfLowProfileName)
            .singleOrNull { it.key == savedRole }?.let { preferences.get(it).trim() }
            ?.takeIf { it.isNotBlank() && profileStore.getSpecificProfile(it) != null }
        val role = configuredProfileRole(originalName, standardRoleLadder.map { preferences.get(it).trim() }, lowRoleLadder.map { preferences.get(it).trim() })
        val currentName = role?.let {
            preferences.get(if (it.low) StringKey.ApsAutoIsfLowProfileName else StringKey.ApsAutoIsfStandardProfileName).trim()
        }?.takeIf { it.isNotBlank() && profileStore.getSpecificProfile(it) != null }
        var profileName = savedName ?: currentName ?: originalName
        // 2026-11-27, per explicit request: Set50 fired on a Standard-role profile (under 12 h ago) and a Low-role profile runs now.
        // 06:00-22:00 go back to the current Standard role at 100%; 22:00-06:00 stay on Low (overnight rule) and keep the mark, so
        // the first daytime restore (PP50.Off, Usual2forTH ...) brings Standard back. 27 Nov Live: Low Tier A 07:18-08:42 at BG 7-9.8.
        val now = dateUtil.now()
        val set50At = preferences.get(LongKey.ApsAutoIsfSet50FromStandardAt)
        val set50Live = set50At > 0L && set50At <= now && now - set50At <= T.hours(12).msecs()
        // 2026-11-28, per explicit request: the profile saved at Set50 (a Steroid tier profile, or the Standard of the tier that ran,
        // B included). A Steroid drop keeps that same profile at 50%, so it counts as still dropped like a Low-role profile does.
        val set50Saved = preferences.get(StringKey.ApsAutoIsfSet50ResumeProfile).trim()
        val set50Dropped = role?.low == true || (set50Saved.isNotBlank() && originalName.trim() == set50Saved && steroidManaged()) ||
            // 2026-11-29, per explicit request: a Steroid Set50 now runs two tiers lower, which also counts as still dropped
            (set50Saved.isNotBlank() && originalName.trim() == steroidTwoTiersDown(set50Saved, steroidLadderNames()))
        var keepSet50Mark = !set50Standard
        if (set50Standard && set50Live && set50Dropped) {
            if (isTimeBetween(22, 0, 6, 0)) keepSet50Mark = true
            else {
                val savedProfile = set50Saved.takeIf { it.isNotBlank() && profileStore.getSpecificProfile(it) != null }
                val liveStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
                    .takeIf { it.isNotBlank() && profileStore.getSpecificProfile(it) != null }
                // The exact profile saved when Set50 fired; the live Standard role only when nothing was saved or it is
                // no longer in the store (2026-12-25, per explicit request - see set50ResumeName).
                set50ResumeName(liveStandard, savedProfile)?.let { profileName = it }
            }
        }
        // 2026-11-29, per explicit request: Usual2forTH also puts a pending Steroid two-tier drop back to the saved Steroid tier
        if (set50At != 0L) {
            val decision = when {
                !set50Standard -> "blocked, caller does not restore saved tier"
                !set50Live -> "blocked, saved timestamp outside restore window"
                !set50Dropped -> "blocked, current profile does not match reduced role"
                keepSet50Mark -> "deferred, overnight Low window"
                profileName == set50Saved -> "selected saved profile"
                else -> "saved profile unavailable, selected $profileName"
            }
            aapsLogger.debug(LTag.APS, "$automation | Set50 restore | saved=$set50Saved | $decision")
        }
        val steroidBack = if (steroidDropRestore) steroidDropResumeName(profileName) else null
        if (steroidBack != null) profileName = steroidBack
        if (set50Standard && set50At != 0L && !keepSet50Mark && (!set50Live || !set50Dropped)) {
            preferences.put(LongKey.ApsAutoIsfSet50FromStandardAt, 0L)
            preferences.put(StringKey.ApsAutoIsfSet50ResumeProfile, "")
        }
        // 2026-11-22, per explicit request: no new switch when this profile already runs permanently at 100% (Extra50% at 02:17:58
        // on Live 22 Nov re-issued one) - it wrote a switch, sent the basal program to the pod and set off autosens reruns.
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value
        if (running != null && !profileFunction.isProfileChangePending() && originalName == profileName &&
            running.originalPercentage == 100 && running.originalTimeshift == 0L && running.originalDuration == 0L
        ) {
            preferences.put(StringKey.ApsAutoIsfLastReductionRoleKey, "")
            return
        }
        val requested = profileFunction.createProfileSwitch(
            profileStore = profileStore, profileName = profileName, durationInMinutes = 0,
            percentage = 100, timeShiftInHours = 0, timestamp = dateUtil.now(),
            action = Action.PROFILE_SWITCH, source = Sources.Automation,
            note = profileSwitchAudit(automation, profileName, 100),
            listValues = listOf(ValueWithUnit.SimpleString(profileName), ValueWithUnit.Percent(100))
        )
        if (requested) preferences.put(StringKey.ApsAutoIsfLastReductionRoleKey, "")
        if (requested) restoreReductionKnobs(automation)
        if (requested && steroidBack != null) clearSteroidDropResume()
        if (requested && !keepSet50Mark) {
            preferences.put(LongKey.ApsAutoIsfSet50FromStandardAt, 0L)
            preferences.put(StringKey.ApsAutoIsfSet50ResumeProfile, "")
        }
    }

    /**
     * 2026-12-26, per explicit request: the knobs a reduction lowered come back with it. Set50 lowers three things in one go -
     * the profile to 50%, the acceleration weight to 0.07 and iobTH to 50% - and only the profile was ever put back. On 26
     * December the acceleration weight still read 0.07 at 03:27, four hours after the Set50 at 23:11.
     *
     * Both are only ever raised here, so a guard that owns a tighter value keeps it. Overnight NightIobCeiling lowers iobTH
     * again on the next cycle, which is its job and the reason the night of 6-7 August 2026 is not repeated; this restore is
     * what makes the value right once that ceiling is out of the way.
     */
    private fun restoreReductionKnobs(automation: String) {
        val baselineAcce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal)
        if (preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight) < baselineAcce) {
            setBgAccelIsfWeight(baselineAcce)
            aapsLogger.info(LTag.APS, "$automation: acceleration weight back to its baseline ${round(baselineAcce, 2)}")
        }
        if (preferences.get(IntKey.ApsAutoIsfIobThPercent) < REDUCTION_IOB_TH_RESTORE) {
            preferences.put(IntKey.ApsAutoIsfIobThPercent, REDUCTION_IOB_TH_RESTORE)
            aapsLogger.info(LTag.APS, "$automation: iobTH back to $REDUCTION_IOB_TH_RESTORE%")
        }
    }

    // COff1 is temporary. Read the Set50 origin without consuming the later permanent restore.
    private fun coff1StandardOrigin(): String? {
        val at = preferences.get(LongKey.ApsAutoIsfSet50FromStandardAt)
        val now = dateUtil.now()
        if (at <= 0L || at > now || now - at > T.hours(12).msecs()) return null
        val standard = standardRoleLadder.map { preferences.get(it).trim() }
        val low = lowRoleLadder.map { preferences.get(it).trim() }
        if (configuredProfileRole(profileFunction.getOriginalProfileName().trim(), standard, low)?.low != true) return null
        val saved = preferences.get(StringKey.ApsAutoIsfSet50ResumeProfile).trim()
        if (configuredProfileRole(saved, standard, low)?.low != false) return null
        return saved.takeIf { activePlugin.activeProfileSource.profile?.getSpecificProfile(it) != null && !mjBlocksTierUp(it) }
    }

    private fun switchCoff1ToStandard(block: String) {
        if (isTimeBetween(22, 0, 6, 0) || steroidManaged()) return
        val saved = coff1StandardOrigin()
        if (saved != null) switchProfileIfNeeded(saved, 30, automation = "COff1-$block Set50 restore", endsReduction = true)
        else switchToStandardAtSharedTier(30)
    }

    // 2026-11-27, per explicit request: remember whether a Standard-role profile ran when Set50 fired (0 when not), so the daytime
    // end of the 50% (PP50.Off, Usual2forTH) goes back to Standard. Kept out of invoke() (JVM method size).
    private fun markSet50FromStandard() {
        if (pendingSet50Steroid() != null) return
        val running = profileFunction.getOriginalProfileName().trim()
        val fromStandard = roleKeyForProfileName(running) == StringKey.ApsAutoIsfStandardProfileName
        // 2026-11-28, per explicit request: a Steroid tier profile is remembered too, and the exact profile is saved (any tier,
        // B included), so the end of the 50% resumes it - see applyCurrentProfileAt100
        val resumeAfter = fromStandard || steroidManaged()
        preferences.put(LongKey.ApsAutoIsfSet50FromStandardAt, if (resumeAfter) dateUtil.now() else 0L)
        preferences.put(StringKey.ApsAutoIsfSet50ResumeProfile, if (resumeAfter) running else "")
    }

    // Temporary percentage-only profile boost for a fixed duration, at profileName (defaults to
    // whatever profile is currently active — pass an explicit name only when the original action
    // targeted a specific named profile, e.g. HighOldPod/BolusGiven71's Standard profile).
    // Replaces the former startProfile50For360/180, startProfile110For5/10, startProfile120For5,
    // startProfile130For60 — all identical apart from percentage/duration/profileName.
    // Default to the ORIGINAL (base) profile name, not getProfileName() — see applyCurrentProfileAt100:
    // the customized/decorated name (e.g. "... (50%)") can't be resolved by createProfileSwitch.
    private fun startProfilePercentFor(percentage: Int, durationMinutes: Int, profileName: String = profileFunction.getOriginalProfileName(), automation: String) {
        val profileStore = activePlugin.activeProfileSource.profile ?: return
        // Stash which role (if any) [profileName] currently belongs to, so applyCurrentProfileAt100()
        // can re-resolve that role's CURRENT target when this reduction is later cancelled, rather
        // than replaying this frozen name if the role gets re-picked in the meantime. Overwrites any
        // previous value -- matches this function/applyCurrentProfileAt100's existing single-shot,
        // non-stacking semantics (only ever one reduction considered "current" at a time).
        val requested = profileFunction.createProfileSwitch(
            profileStore = profileStore,
            profileName = profileName,
            durationInMinutes = durationMinutes,
            percentage = percentage,
            timeShiftInHours = 0,
            timestamp = dateUtil.now(),
            action = Action.PROFILE_SWITCH,
            source = Sources.Automation,
            note = profileSwitchAudit("$automation (${durationMinutes} min)", profileName, percentage),
            listValues = listOf(ValueWithUnit.Percent(percentage), ValueWithUnit.Minute(durationMinutes))
        )
        if (requested) preferences.put(StringKey.ApsAutoIsfLastReductionRoleKey, roleKeyForProfileName(profileName)?.key ?: "")
    }

    /**
     * StuckHighRescue's timed percent (2026-12-17, per explicit request): the running profile at
     * [STUCK_HIGH_PERCENT]% for [STUCK_HIGH_PERCENT_MINUTES] minutes, on top of whatever the branch itself did. The profile
     * does not change, only the percent, and it ends by itself. This is not the Tier C role ladder, which switches to
     * another profile at 100% and lasts until a revert rule steps it back.
     */
    private fun startStuckHighPercent() {
        startProfilePercentFor(STUCK_HIGH_PERCENT, STUCK_HIGH_PERCENT_MINUTES, automation = "StuckHighRescue")
        addCarePortalNote("SH130")
    }

    // Raw CGM helpers — use gv.noise (Libre native signal), same source as graph "L=" annotation.
    // rawGlucoseMgdl() removed 2026-09-17: its last two callers (ApsAutoIsfLibreOver12Ts latch, OldPod
    // sustained-high check) switched to ukfRawMetrics().glucose instead, so a single noise spike/dip
    // can't wrongly flip either detection. rawDelta1MinMgdl/rawDelta5MinMgdl are kept -- HP1
    // (hypoPrediction1Mmol) and the FslUseUkfLibreSpecialSmoothing-gated SMB fallback still
    // deliberately need the plain raw channel, for reasons documented at their own call sites.
    private fun rawDelta1MinMgdl(): Double? {
        val now = dateUtil.now()
        val r = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 3 * 60 * 1000L, now, ascending = false)
        if (r.size < 2) return null
        val n = r[0].noise ?: return null
        val p = r[1].noise ?: return null
        val mins = (r[0].timestamp - r[1].timestamp) / 60_000.0
        if (mins <= 0) return null
        return (n - p) / mins * 5.0
    }

    private fun rawDelta5MinMgdl(): Double? {
        val now = dateUtil.now()
        val r = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 7 * 60 * 1000L, now, ascending = false)
        if (r.size < 2) return null
        val newest = r[0].noise ?: return null
        val fiveMinAgo = now - 5 * 60 * 1000L
        val ref = r.minByOrNull { kotlin.math.abs(it.timestamp - fiveMinAgo) } ?: return null
        if (ref.timestamp == r[0].timestamp) return null
        return newest - (ref.noise ?: return null)
    }

    // One UKF-smoothed view of the raw/noise signal for hypo checks and SMB confirmations. Computing all
    // values from the same smoothing pass keeps UKFraw glucose/delta1/delta5 internally consistent and matches the
    // ukfRaw graph line rather than mixing that line with unsmoothed raw trigger values.
    private data class UkfRawMetrics(
        val glucose: Double?,
        val delta1: Double?,
        val delta5: Double?,
        // 15-min UKF-raw change, rate-normalised to mg/dL per 5 min -- same construction as AIV
        // RawUKF15 (the SDelta analog on the UKF-raw channel). Null when the 15-min anchor is missing.
        val delta15: Double? = null
    )

    private fun ukfRawMetrics(): UkfRawMetrics {
        val now = dateUtil.now()
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - T.mins(60).msecs(), now, ascending = false)
            .filter { it.noise != null && it.noise!! > 10.0 }
            .sortedByDescending { it.timestamp }
        if (readings.isEmpty()) return UkfRawMetrics(null, null, null)

        // Always independent raw/noise UKF, regardless of whether live AAPS BGL is EMA, UKF1 or UKF2.
        val smoothed = ukfSmoothing.smoothForDisplay(readings.map { it.timestamp to it.noise!! })
        if (smoothed.isEmpty()) return UkfRawMetrics(null, null, null)
        val ukfG = smoothed[0]
        val ukfD1 = if (smoothed.size >= 2) {
            val minutes = (readings[0].timestamp - readings[1].timestamp) / 60_000.0
            if (minutes > 0.0) (smoothed[0] - smoothed[1]) / minutes * 5.0 else null
        } else null
        val fiveMinAgo = now - T.mins(5).msecs()
        val refIndex = readings.indices.minByOrNull { kotlin.math.abs(readings[it].timestamp - fiveMinAgo) }
        val ukfD5 = refIndex?.takeIf { it != 0 }?.let { ukfG - smoothed[it] }
        // Same 15-min / 3-min-anchor / per-5-min-rate convention as AutoIsfHistoryExporter.ukfDeltaMmol(..., 15).
        val fifteenMinAgo = now - T.mins(15).msecs()
        val ref15Index = readings.indices.minByOrNull { kotlin.math.abs(readings[it].timestamp - fifteenMinAgo) }
        val ukfD15 = ref15Index?.takeIf { it != 0 }?.let { idx ->
            val anchorTs = readings[idx].timestamp
            if (kotlin.math.abs(anchorTs - fifteenMinAgo) > T.mins(3).msecs()) return@let null
            val mins = (readings[0].timestamp - anchorTs) / 60_000.0
            if (mins > 0.0) (ukfG - smoothed[idx]) / mins * 5.0 else null
        }
        return UkfRawMetrics(ukfG, ukfD1, ukfD5, ukfD15)
    }

    // UKF2's own always-current persisted history (ukf_librespecial_refined_history via
    // libreSpecialPostUkfHistory() -- see that function's own call sites in
    // XdripSourcePlugin.kt/NsIncomingDataProcessor.kt for the 2026-08-15 change that made it update
    // unconditionally), newest-first as both calculateDeltasGeneric() and fitBestParabola() expect
    // (libreSpecialPostUkfHistory returns oldest-first). Shared by ukf2DeltaMetrics() and
    // ukf2AccelerationMetrics() below so the lookback/fetch isn't duplicated. lookbackMinutes should
    // cover whichever consumer's widest window -- 45min for deltas (17.5-42.5min longAvgDelta), 47min
    // for the parabola fit's own maxLookbackMinutes default.
    private fun ukf2RecentHistory(lookbackMinutes: Long): List<Pair<Long, Double>> {
        val now = dateUtil.now()
        return ukfSmoothing.libreSpecialPostUkfHistory(now - T.mins(lookbackMinutes).msecs(), now)
            .sortedByDescending { it.first }
    }

    // UKF2's own delta5/delta15, computed from its own history rather than whatever's actually
    // live/dosing. First proof-of-concept for the per-type delta/acceleration comparison work on the
    // UKF3426 branch -- see DeltaCalculator.calculateDeltasGeneric()'s own doc comment for the shared
    // math this reuses.
    private fun ukf2DeltaMetrics(): DeltaCalculator.DeltaResult =
        deltaCalculator.calculateDeltasGeneric(ukf2RecentHistory(45))

    // UKF2's own bgAcceleration/deltaPl/deltaPn, same idea as ukf2DeltaMetrics() above but via
    // AccelerationCalculator.fitBestParabola() -- see its own doc comment for the shared math (a
    // generalized port of GlucoseStatusCalculatorAutoIsf's parabola-fit section) this reuses. 47-min
    // lookback matches fitBestParabola's own maxLookbackMinutes default with no extra headroom needed
    // (the function itself stops scanning once it exceeds that window).
    private fun ukf2AccelerationMetrics(): AccelerationCalculator.ParabolaFitResult =
        accelerationCalculator.fitBestParabola(ukf2RecentHistory(47))

    // UKFset1's own shadow-persisted history (ukf_rawrt_output_history via rawRealtimeHistory() --
    // see that function's own doc comment in UnscentedKalmanFilterPlugin.kt, and the shadow-call sites
    // in XdripSourcePlugin.kt/NsIncomingDataProcessor.kt that keep it current even while LibreSpecial
    // is the actual live source). Same newest-first reversal as ukf2RecentHistory() above --
    // rawRealtimeHistory() also returns oldest-first.
    private fun ukfSet1RecentHistory(lookbackMinutes: Long): List<Pair<Long, Double>> {
        val now = dateUtil.now()
        return ukfSmoothing.rawRealtimeHistory(now - T.mins(lookbackMinutes).msecs(), now)
            .sortedByDescending { it.first }
    }

    // UKFset1's own delta5/delta15/delta30 and bgAcceleration/deltaPl/deltaPn, same idea as the UKF2
    // pair above but from its own shadow history. Second type in the per-type delta/acceleration
    // comparison work on the UKF3426 branch, after UKF2.
    private fun ukfSet1DeltaMetrics(): DeltaCalculator.DeltaResult =
        deltaCalculator.calculateDeltasGeneric(ukfSet1RecentHistory(45))

    private fun ukfSet1AccelerationMetrics(): AccelerationCalculator.ParabolaFitResult =
        accelerationCalculator.fitBestParabola(ukfSet1RecentHistory(47))

    // LibreSpecial's own shadow-persisted history (fsl_shadow_history via libreSpecialShadowHistory()
    // -- see that function's own doc comment in UnscentedKalmanFilterPlugin.kt, and the shadow-call
    // sites in XdripSourcePlugin.kt/NsIncomingDataProcessor.kt that keep it current even while UKFset1
    // is the actual live source). Completes the live pair, after UKFset1. Same newest-first reversal
    // as the other two RecentHistory functions above.
    private fun libreSpecialShadowRecentHistory(lookbackMinutes: Long): List<Pair<Long, Double>> {
        val now = dateUtil.now()
        return ukfSmoothing.libreSpecialShadowHistory(now - T.mins(lookbackMinutes).msecs(), now)
            .sortedByDescending { it.first }
    }

    private fun libreSpecialShadowDeltaMetrics(): DeltaCalculator.DeltaResult =
        deltaCalculator.calculateDeltasGeneric(libreSpecialShadowRecentHistory(45))

    private fun libreSpecialShadowAccelerationMetrics(): AccelerationCalculator.ParabolaFitResult =
        accelerationCalculator.fitBestParabola(libreSpecialShadowRecentHistory(47))

    // UKF1's own recent history: raw/noise readings run through smoothForDisplay() -- same math as the
    // UKF1 graph line and ukfRawMetrics() above, but the FULL series rather than just glucose/delta1/
    // delta5. Fully stateless -- smoothForDisplay() needs no persisted history of its own (unlike the
    // live-pair types above), just a window of raw readings fed fresh each call, so unlike UKF2/
    // UKFset1/LibreSpecial this needed no new persistence to build. Fourth type in the per-type
    // delta/acceleration comparison work on the UKF3426 branch, first of the two batch/stateless types.
    private fun ukf1RecentHistory(lookbackMinutes: Long): List<Pair<Long, Double>> {
        val now = dateUtil.now()
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - T.mins(lookbackMinutes).msecs(), now, ascending = false)
            .filter { it.noise != null && it.noise!! > 10.0 }
            .sortedByDescending { it.timestamp }
        if (readings.isEmpty()) return emptyList()
        val smoothed = ukfSmoothing.smoothForDisplay(readings.map { it.timestamp to it.noise!! })
        return readings.mapIndexed { i, reading -> reading.timestamp to smoothed[i] }
    }

    private fun ukf1DeltaMetrics(): DeltaCalculator.DeltaResult =
        deltaCalculator.calculateDeltasGeneric(ukf1RecentHistory(45))

    private fun ukf1AccelerationMetrics(): AccelerationCalculator.ParabolaFitResult =
        accelerationCalculator.fitBestParabola(ukf1RecentHistory(47))

    // UKF3's own recent history: UKF1's own smoothed output (from ukf1RecentHistory() above) run
    // through UnscentedKalmanFilterPlugin.computeUkf3Series()'s EMA pass -- see that function's own
    // doc comment. Also fully stateless. Fifth and final type in the per-type comparison work.
    private fun ukf3RecentHistory(lookbackMinutes: Long): List<Pair<Long, Double>> {
        val ukf1OldestFirst = ukf1RecentHistory(lookbackMinutes).asReversed()
        if (ukf1OldestFirst.isEmpty()) return emptyList()
        val unitFactor = if (profileFunction.getUnits() == GlucoseUnit.MMOL) Constants.MMOLL_TO_MGDL else 1.0
        return ukfSmoothing.computeUkf3Series(
            ukf1OldestFirst,
            preferences.get(BooleanKey.Ukf3ApplyLibreCalibration),
            preferences.get(DoubleKey.FslCalSlope),
            preferences.get(DoubleKey.FslCalOffset),
            unitFactor,
            preferences.get(DoubleKey.FslSmoothAlpha),
            preferences.get(IntKey.FslMaxSmoothGap).toDouble()
        ).sortedByDescending { it.first }
    }

    private fun ukf3DeltaMetrics(): DeltaCalculator.DeltaResult =
        deltaCalculator.calculateDeltasGeneric(ukf3RecentHistory(45))

    private fun ukf3AccelerationMetrics(): AccelerationCalculator.ParabolaFitResult =
        accelerationCalculator.fitBestParabola(ukf3RecentHistory(47))

    // Sign-disagreement detector for the per-type acceleration comparison work above: flags when a
    // type's own bgAcceleration disagrees in SIGN with the loop's real value, rather than requiring
    // eyeballing every Metrics log line by hand. Anchored on real UKF2 data from this branch's own
    // testing (2026-08-16): a clean sign flip (+3.632 vs -0.103) and a borderline near-zero one
    // (+0.025 vs -0.786) were both observed within 5 samples -- the 0.3 mg/dL/5min^2 floor on BOTH
    // sides is specifically there to exclude that near-zero case (neither value is a real trend
    // signal at that magnitude) while still catching genuine disagreements. WARN level (not debug, like
    // the routine Metrics lines) so it's easy to filter for and stands out on its own.
    private fun logAccelSignDisagreement(typeName: String, typeAccel: Double, loopAccel: Double?) {
        if (loopAccel == null) return
        val meaningfulThreshold = 0.3
        if (kotlin.math.abs(typeAccel) < meaningfulThreshold || kotlin.math.abs(loopAccel) < meaningfulThreshold) return
        if ((typeAccel > 0) != (loopAccel > 0)) {
            aapsLogger.warn(
                LTag.APS,
                "AccelSignDisagreement[$typeName]: type=${round(typeAccel, 3)} loop=${round(loopAccel, 3)} " +
                    "ratio=${round(kotlin.math.abs(typeAccel) / kotlin.math.abs(loopAccel), 1)}x"
            )
        }
    }

    // "Who detected the drop first" tracker: prompted by a real visual observation (2026-08-16) that
    // UKF1's graph line reacted to a drop before LibreSpecial's did -- logs the first time each type's
    // own delta5 crosses below a "genuine decline" threshold, and how far ahead/behind that is relative
    // to whichever type crossed first in the current episode. In-memory only (like lastRunTimestamps
    // elsewhere in this file) -- resets on app restart, fine for a diagnostic-only feature. Threshold
    // (-0.2mmol/5min) is a round, investigative choice, not anchored on specific real episode data like
    // the dosing-safety guards elsewhere in this file. Per-type crossing state resets the moment that
    // type's own delta5 recovers above threshold, so a sustained decline only logs once per type per
    // episode, and a later, separate decline logs again as a fresh episode.
    private val dropCrossedAt = mutableMapOf<String, Long>()

    private fun logDropDetection(typeName: String, delta5: Double) {
        val threshold = -3.6 /* -0.2 mmol/5min */
        val now = dateUtil.now()
        if (delta5 <= threshold) {
            if (!dropCrossedAt.containsKey(typeName)) {
                val earliestSoFar = dropCrossedAt.values.minOrNull()
                val leadLagText = if (earliestSoFar == null) "first"
                    else "${if (now >= earliestSoFar) "+" else ""}${round((now - earliestSoFar) / 1000.0, 1)}s vs first"
                dropCrossedAt[typeName] = now
                aapsLogger.warn(LTag.APS, "DropDetected[$typeName]: delta5=${round(delta5, 2)} ($leadLagText)")
            }
        } else {
            dropCrossedAt.remove(typeName)
        }
    }

    // Dedicated LibreSpecial-vs-UKFset1 head-to-head, added 2026-08-17 -- narrower than
    // DropDetected[]'s 5-way "earliest of all types" comparison above, whose "first"/"vs first" text
    // depends on which OTHER types are also mid-decline in a given episode, not specifically on these
    // two. These two are the only pair that's actually operationally relevant: FslUseUkfLibreSpecialSmoothing
    // is the real live-engine toggle between them, so "does the currently-inactive one give any earlier
    // warning than whichever's live right now" is a real early-detection question, not just comparison
    // curiosity. Own crossing-state map (separate from dropCrossedAt above, so this pairwise race
    // doesn't interfere with or get diluted by UKF1/UKF2/UKF3's entries there) -- same -3.6
    // (-0.2mmol/5min) threshold and per-type reset-on-recovery behavior as logDropDetection. Called
    // once each from the UkfSet1DeltaMetricsLog and LibreSpecialShadowMetricsLog blocks below, each
    // passing its own already-computed delta5 -- no extra computation here.
    private val libreVsSet1CrossedAt = mutableMapOf<String, Long>()

    private fun logLibreSpecialVsUkfSet1Race(typeName: String, delta5: Double) {
        val threshold = -3.6 /* -0.2 mmol/5min */
        val now = dateUtil.now()
        if (delta5 <= threshold) {
            if (!libreVsSet1CrossedAt.containsKey(typeName)) {
                val otherName = if (typeName == "LibreSpecial") "UKFset1" else "LibreSpecial"
                val otherAt = libreVsSet1CrossedAt[otherName]
                val leadLagText = if (otherAt == null) "first"
                    else "${if (now >= otherAt) "+" else ""}${round((now - otherAt) / 1000.0, 1)}s vs $otherName"
                libreVsSet1CrossedAt[typeName] = now
                aapsLogger.warn(LTag.APS, "LibreVsSet1Race[$typeName]: delta5=${round(delta5, 2)} ($leadLagText)")
                // Careportal note, added 2026-08-17 so this race is visible on the graph/Treatments tab
                // too, not log-only -- only fired for the LEADER (otherAt == null, i.e. this type is
                // genuinely first to cross in the current episode), not for the type that follows, so
                // the note history reads as "which type detected the drop earlier" once per episode
                // rather than firing twice. Distinct first-5-char prefixes ("Libre" vs "Set1L") so the
                // graph's 5-char note-label truncation doesn't make the two indistinguishable -- see
                // the route-specific AnyDesk receipt Notes for why that matters
                // (PointsWithLabelGraphSeries.kt).
                if (otherAt == null) {
                    addCarePortalNote(if (typeName == "LibreSpecial") "LibreLd" else "Set1Ld")
                }
            }
        } else {
            libreVsSet1CrossedAt.remove(typeName)
        }
    }

    // TEMP diagnostic 2026-08-27 (UKF3426 branch): recomputes what acce_ISF WOULD be if this UKF
    // variant's own delta/acceleration output had driven the real formula (the acce_ISF block in
    // autoISF(), ~6812-6838 below), instead of just comparing raw delta/accel numbers the way the
    // blocks calling this already do. Faithfully reproduces that formula's main branch (fit_share,
    // cap_weight, and the above-/below-target acce_weight selection). Known simplification:
    // intentionally omits the separate "extrapolation below target soon" pre-adjustment
    // (glucose_status.a0/a1/a2, ~6797-6811) that can override acce_weight to -bgBrake_ISF_weight
    // BEFORE this formula runs -- AccelerationCalculator.ParabolaFitResult doesn't expose the raw
    // parabola coefficients this UKF variant would have produced, only the derived
    // bgAcceleration/corrSqu already used above, and that branch only fires in the narrow
    // minmax_delta<=30min-and-extrapolating-below-target case. Same honest, clamp-aware framing as
    // the earlier offline analysis this shares its formula with -- comparison-only, feeds no
    // dosing decision.
    private fun hypotheticalAcceIsf(bgAcceleration: Double, corrSqu: Double, glucoseMgdl: Double, targetBgMgdl: Double): Double {
        if (corrSqu < 0.9) return 1.0
        val fitShare = 10 * (corrSqu - 0.9)
        var capWeight = 1.0
        var acceWeight = 1.0
        if (glucoseMgdl < targetBgMgdl) {           // below target acce goes towards target
            if (bgAcceleration > 0) {
                if (bgAcceleration > 1) capWeight = 0.5
                acceWeight = bgBrake_ISF_weight
            } else if (bgAcceleration < 0) {
                acceWeight = bgAccel_ISF_weight
            }
        } else {                                    // above target acce goes away from target
            if (bgAcceleration < 0.0) acceWeight = bgBrake_ISF_weight
            else if (bgAcceleration > 0.0) acceWeight = bgAccel_ISF_weight
        }
        return flooredAcceIsf(1.0 + bgAcceleration * capWeight * acceWeight * fitShare)
    }

    // AnyDesk restart owned by AAPS itself (2026-09-01). The List2 TT / ADesk-NS path already
    // reached this phone (AcTT/AcNS receipt notes prove that). What used to fail next was Tasker:
    // app.aaps.action.RESTART_ANYDESK is an implicit broadcast to a user-created Intent Received
    // profile, which dies when Android reclaims Tasker, and Tasker's own Termux kill/relaunch is a
    // second process the OS can also skip. Receipt notes never claimed Tasker ran.
    //
    // Bring AnyDesk to the front from AAPS's own loop context. Before launch, HOME-exit the
    // current UI (AnyDesk leaves the foreground; its Unattended Access *service* stays).
    // Do NOT kill or force-stop: 1 Sep 23:42 AdOn after killBackgroundProcesses + CLEAR_TASK
    // matched "AAPS launched the UI" while the remote listener stayed down. Hung-foreground
    // recovery (su force-stop) is dropped for the same reason. NEW_TASK only so an already-
    // running task/service is brought forward, not reset. Tasker backup removed 2026-09-02
    // (those tasks were also applying a kill). AdOn/AdMs = startActivity result only.
    private val anyDeskLaunchHandler = Handler(Looper.getMainLooper())

    // True only on the real-pump loop phone (deviceRole "R") -- not Client (AAPSCLIENT) and not
    // Virtual (VirtualPump). Originally added for AnyDesk: its Unattended Access session lives on
    // ONE phone, but Client and Virtual received the ADesk Note / 5.178 relay TT over NS the same as
    // everyone else and used to each bounce their own AnyDesk (AcNSV/AcTTV + AdOn landing on the
    // wrong devices, 2026-09-09) before this gate was added. Both AnyDesk receiver channels still
    // write their receipt Note on every device so the relay stays visible; only the host actually
    // launches. Reused (2026-09-11) by the SetRole handlers below, which had the identical gap: both
    // apply a role/profile assignment relayed over NS with no device check at all, despite each of
    // their own doc comments saying "applies it on the loop phone" -- same class of bug as AnyDesk's,
    // just never given the same fix when it was added on 2026-08-31.
    private fun isRealLoopPhone(): Boolean =
        !config.AAPSCLIENT && activePlugin.activePump !is VirtualPump

    private fun launchAnyDeskDirect() {
        val pkg = resolveAnyDeskPackage()
        if (pkg == null) {
            aapsLogger.warn(LTag.APS, "AnyDesk direct restart failed: no installed AnyDesk package")
            addCarePortalNote("AdMs")
            return
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent == null) {
            aapsLogger.warn(LTag.APS, "AnyDesk launch intent missing for $pkg")
            addCarePortalNote("AdMs")
            return
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val displayWasOn = anyDeskDisplayOn()
        val requestedAt = System.currentTimeMillis()
        // 2026-10-08: on Android 12+ a background startActivity can do nothing, silently and without an exception, unless AAPS has
        // "Display over other apps" (the A36 host logged AcTTR + AdOn at 11:21 and 11:25 with AnyDesk not restarting). AdOn only
        // means startActivity did not throw, so record whether the permission is there: "AdNoOv" = not granted. The launch is still tried.
        val overlayGranted = android.provider.Settings.canDrawOverlays(context)
        aapsLogger.info(LTag.APS, "AnyDesk launch: Display over other apps granted=$overlayGranted")
        if (!overlayGranted) addCarePortalNote("AdNoOv")
        try {
            val home = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(home)
            aapsLogger.info(LTag.APS, "AnyDesk HOME-exit before relaunch ($pkg)")
        } catch (e: Exception) {
            aapsLogger.warn(LTag.APS, "AnyDesk HOME-exit skipped: ${e.message}")
        }
        anyDeskLaunchHandler.removeCallbacksAndMessages(null)
        anyDeskLaunchHandler.postDelayed({
            try {
                context.startActivity(launchIntent)
                aapsLogger.info(LTag.APS, "AnyDesk launch call returned after HOME-exit ($pkg)")
                addCarePortalNote("AdOn")
            } catch (e: Exception) {
                aapsLogger.warn(LTag.APS, "AnyDesk startActivity failed for $pkg: ${e.message}")
                addCarePortalNote("AdMs")
            }
            // 2026-10-08, per explicit request: also launch it from the Shizuku shell when Shizuku is running and granted, because a
            // background startActivity can silently do nothing. Off the main thread. "AdSz" = the shell launch ran, "AdSzNo" = it
            // was tried and failed; no note when Shizuku is not available (it is often down after a reboot or network change).
            Schedulers.io().scheduleDirect {
                try {
                    if (!ShizukuAaps333Installer.hasPermission()) {
                        aapsLogger.info(LTag.APS, "AnyDesk Shizuku launch skipped: Shizuku not running or not granted")
                        return@scheduleDirect
                    }
                    val (ok, detail) = ShizukuAaps333Installer.launchPackage(pkg)
                    aapsLogger.info(LTag.APS, "AnyDesk Shizuku launch ($pkg): ok=$ok $detail")
                    addCarePortalNote(if (ok) "AdSz" else "AdSzNo")
                } catch (e: Throwable) {
                    aapsLogger.warn(LTag.APS, "AnyDesk Shizuku launch failed: ${e.message}")
                }
            }
        }, 400)
        anyDeskLaunchHandler.postDelayed({
            val displayIsOn = anyDeskDisplayOn()
            Schedulers.io().scheduleDirect {
                val screenResult = when {
                    displayWasOn == null || displayIsOn == null -> "screen unverified"
                    !displayWasOn && displayIsOn -> "screen off → on"
                    displayWasOn && displayIsOn -> "screen already on"
                    else -> "screen off at check"
                }
                val foregroundResult = if (anyDeskResumedSince(pkg, requestedAt))
                    "AnyDesk foreground observed"
                else "AnyDesk foreground unverified"
                addCarePortalNote("AnyDesk launch: $screenResult, $foregroundResult")
            }
        }, 4_000)
    }

    private fun anyDeskDisplayOn(): Boolean? =
        context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.let { it.state == Display.STATE_ON }

    private fun anyDeskResumedSince(pkg: String, start: Long): Boolean = runCatching {
        val events = context.getSystemService(UsageStatsManager::class.java)
            ?.queryEvents(start, System.currentTimeMillis()) ?: return@runCatching false
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) {
            if (event.packageName == pkg && event.eventType == UsageEvents.Event.ACTIVITY_RESUMED)
                return@runCatching true
        }
        false
    }.getOrDefault(false)

    // Exact Tasker task name on Virtual (and expected on Live): no spaces. Case-sensitive.
    // That task only stages (shell copy to AAPS333/AAPS3 newest/) — it does not pm-install.
    // Install still needs Shizuku (or a Tasker action you add yourself).
    // Tasker → prefs → Allow External Access must be on or ACTION_TASK is ignored.
    private val TASKER_INSTALL_NEWEST_TASK = "StageAapsNewestApk"

    // Matches TaskerIntent.java: version_number is the string "1.1", plus a random id: data URI.
    // Official send does not setPackage; we also send package-targeted copies for Android 11+ delivery.
    private fun taskerExternalStatus(): String {
        val perm = context.checkSelfPermission("net.dinglisch.android.tasker.PERMISSION_RUN_TASKS") ==
            PackageManager.PERMISSION_GRANTED
        if (!perm) return "NoPermission"
        return try {
            val uri = android.net.Uri.parse("content://net.dinglisch.android.tasker/prefs")
            context.contentResolver.query(uri, arrayOf("enabled", "ext_access"), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use "NoPrefs"
                val enabled = c.getString(0).equals("true", ignoreCase = true)
                val ext = c.getString(1).equals("true", ignoreCase = true)
                when {
                    !enabled -> "NotEnabled"
                    !ext -> "AccessBlocked"
                    else -> "OK"
                }
            } ?: "NoPrefs"
        } catch (e: Exception) {
            "PrefsErr:${e.message}"
        }
    }

    private fun sendTaskerRunTask(taskName: String): String {
        val status = taskerExternalStatus()
        val intent = Intent("net.dinglisch.android.tasker.ACTION_TASK").apply {
            data = android.net.Uri.parse("id:${System.nanoTime()}")
            putExtra("version_number", "1.1")
            putExtra("task_name", taskName)
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        // Implicit (official TaskerIntent path), then market + direct-purchase packages.
        val targets = listOf(null, "net.dinglisch.android.taskerm", "net.dinglisch.android.tasker")
        for (pkg in targets) {
            try {
                val copy = Intent(intent)
                if (pkg != null) copy.setPackage(pkg)
                context.sendBroadcast(copy)
                aapsLogger.info(LTag.APS, "Tasker ACTION_TASK sent pkg=${pkg ?: "implicit"} task='$taskName' status=$status")
            } catch (e: Exception) {
                aapsLogger.warn(LTag.APS, "Tasker ACTION_TASK pkg=$pkg failed: ${e.message}")
            }
        }
        return status
    }

    private fun resolveAnyDeskPackage(): String? {
        val pm = context.packageManager
        return listOf("com.anydesk.anydeskandroid", "com.anydesk.adcontrol.ad1")
            .firstOrNull { pm.getLaunchIntentForPackage(it) != null }
    }

    // List2 / 5.202: copy newest pump APK to <AAPS3 or AAPS333>/newest/aapsNewestAPK.apk and keep
    // only the newest 20 archive APKs in that same folder. No Shizuku. Client never stages.
    // AAPS Java File I/O often cannot see /sdcard/AAPS3(33)/ApkDownload without All-files access;
    // Tasker's Run Shell can. Install (5.200) already fired Tasker after an AAPS miss — Stage
    // used not to, so List2 "Stage newest" wrote ApkNf while "Install newest" still succeeded.
    private data class StageApkOutcome(
        val ok: Boolean,
        val aapsCopy: Boolean,
        val detail: String,
        val taskerStatus: String
    )

    private fun stageNewestAaps333Apk(reason: String, notify: Boolean = true): StageApkOutcome {
        if (config.AAPSCLIENT) {
            aapsLogger.info(LTag.APS, "AAPS333 APK stage skipped on AAPSCLIENT ($reason)")
            return StageApkOutcome(ok = false, aapsCopy = false, detail = "client", taskerStatus = "skipped")
        }
        var ok = false
        var aapsCopy = false
        var detail = ""
        var taskerStatus = "skipped"
        var driveOk = false
        var driveDetail = "Drive not attempted"
        try {
            val driveDest = ShizukuAaps333Installer.driveFetchDest()
            val fetched = importExportPrefs.downloadNewestDriveAapsApk(driveDest)
            driveOk = fetched.first
            driveDetail = fetched.second
            aapsLogger.info(LTag.APS, "Drive/AAPS apk fetch ($reason): ok=$driveOk $driveDetail")
        } catch (e: Exception) {
            driveDetail = "Drive exception ${e.message}"
            aapsLogger.warn(LTag.APS, "Drive/AAPS apk fetch failed ($reason)", e)
        }
        try {
            // Always run local copy even if Drive threw — 5 Sep 08:13 skipped this and Tasker
            // then staged a 1.8MB leftover. The complete APK was already under APKdownload.
            val result = ShizukuAaps333Installer.stageNewestAndPrune()
            ok = result.first
            aapsCopy = ok
            detail = if (driveOk) "$driveDetail; ${result.second}" else "${result.second}; Drive $driveDetail"
            aapsLogger.info(LTag.APS, "AAPS333 APK stage ($reason): $detail")
        } catch (e: Exception) {
            detail = "${e.message ?: "exception"}; Drive $driveDetail"
            aapsLogger.warn(LTag.APS, "AAPS333 APK stage failed", e)
        }
        // Tasker only if AAPS did not already put a plausible APK in newest/. Install used to
        // fire Tasker unconditionally and could overwrite that file (5 Sep 08:13, 1.8MB).
        if (!ok) {
            taskerStatus = sendTaskerRunTask(TASKER_INSTALL_NEWEST_TASK)
            try {
                Thread.sleep(2500L)
            } catch (_: InterruptedException) {
            }
            val newest = ShizukuAaps333Installer.newestPumpApk()
            if (newest != null) {
                ok = true
                detail = "Tasker '$TASKER_INSTALL_NEWEST_TASK' status=$taskerStatus dest=${newest.absolutePath} bytes=${newest.length()}; $detail"
                aapsLogger.info(LTag.APS, "AAPS333 APK stage via Tasker ($reason): $detail")
            } else {
                detail = "$detail; Tasker '$TASKER_INSTALL_NEWEST_TASK' status=$taskerStatus newest=missing"
            }
        }
        if (ok) rememberNewestApkNnnFromDisk()
        if (notify) {
            if (ok) {
                addCarePortalNote("ApkSt")
                sendSms("AAPS333 APK staged: $detail")
            } else {
                addCarePortalNote("ApkNf")
                sendSms("AAPS333 APK stage failed: $detail")
            }
        }
        return StageApkOutcome(ok = ok, aapsCopy = aapsCopy, detail = detail, taskerStatus = taskerStatus)
    }

    // List2 / 5.200: stage first, then Shizuku pm install -r of that staged file.
    // No system Install sheet while Shizuku is running and AAPS is granted. Replacing this
    // running APK kills the process after ApkGo is written. ApkOk only lands if the
    // process survives (failed install, or a different package). Relaunch is the Shizuku
    // sh -c after pm install (sleep 3; am start MainActivity), not Kotlin after install().
    // Client never installs.
    private fun installNewestAaps333Apk(reason: String, alreadyStaged: StageApkOutcome? = null) {
        if (config.AAPSCLIENT) {
            aapsLogger.info(LTag.APS, "Shizuku APK install skipped on AAPSCLIENT ($reason)")
            return
        }
        // Stage already ran Tasker if AAPS copy missed. Do not fire Tasker again here —
        // that second call could overwrite a good newest/ APK (5 Sep 08:13).
        val stage = alreadyStaged ?: stageNewestAaps333Apk(reason)
        val stagedByAaps = stage.aapsCopy
        val taskerStatus = stage.taskerStatus
        // Virtual-only, best-effort ADB-wireless attempt to start Shizuku ourselves before polling —
        // see AdbWirelessStarter's own doc comment. Deliberately silent either way (no SMS/note on its
        // own outcome): success just means the shizukuRunning() poll below is more likely to find it
        // already up; failure (stale port, never paired) falls through to the existing manual-Start
        // fallback exactly as before this existed. Never attempted on Live/Client.
        if (activePlugin.activePump is VirtualPump && !config.AAPSCLIENT) {
            val (started, detail) = AdbWirelessStarter.attemptStart(context, preferences.get(IntKey.ApsAutoIsfAdbConnectPort))
            aapsLogger.info(LTag.APS, "AdbWirelessStarter.attemptStart: started=$started $detail")
        }
        // Brief retries: binder can arrive a beat after Shizuku UI shows "running".
        var shizukuUp = ShizukuAaps333Installer.shizukuRunning()
        if (!shizukuUp) {
            repeat(4) {
                try {
                    Thread.sleep(400L)
                } catch (_: InterruptedException) {
                }
                shizukuUp = ShizukuAaps333Installer.shizukuRunning()
                if (shizukuUp) return@repeat
            }
        }
        if (!shizukuUp) {
            addCarePortalNote("ApkSz")
            val newest = ShizukuAaps333Installer.newestPumpApk()
            sendSms(
                "Shizuku APK install: binder not connected " +
                    "(aapsStage=$stagedByAaps newest=${newest?.absolutePath ?: "missing"}; " +
                    "Tasker '$TASKER_INSTALL_NEWEST_TASK' sent status=$taskerStatus). " +
                    "Needs ShizukuProvider in APK + server running; Settings allow alone is not enough."
            )
            return
        }
        if (!ShizukuAaps333Installer.hasPermission()) {
            addCarePortalNote("ApkNg")
            sendSms("Shizuku APK install: grant AAPS in the Shizuku prompt, then retry List2")
            try {
                ShizukuAaps333Installer.requestPermission()
            } catch (e: Exception) {
                aapsLogger.warn(LTag.APS, "Shizuku.requestPermission failed: ${e.message}")
            }
            return
        }
        val apk = ShizukuAaps333Installer.newestPumpApk()
        if (apk == null) {
            addCarePortalNote("ApkNf")
            sendSms(
                "Shizuku APK install: missing aapsNewestAPK.apk under AAPS3/newest or AAPS333/newest " +
                    "(aapsStage=$stagedByAaps Tasker status=$taskerStatus; " +
                    "AAPS may lack All files access to ApkDownload)"
            )
            return
        }
        preferences.put(LongKey.ApsAutoIsfApkAutoLastAt, dateUtil.now())
        addCarePortalNote("ApkGo")
        val incomingN = apkFeatureNumber(archiveApkVersionName(apk))
            ?: Aaps333NewestApk.featureNumber(apk.name)
        rememberNewestApkNnn(incomingN)
        val currentN = apkFeatureNumber(installedApkVersionName())
        val nnn = when {
            incomingN != null && currentN != null -> "aisf321UK_$incomingN (running $currentN)"
            incomingN != null -> "aisf321UK_$incomingN"
            else -> apk.name
        }
        sendSms("Shizuku APK install starting: $nnn ($reason)")
        try {
            val (ok, detail) = ShizukuAaps333Installer.install(apk, context.packageName)
            aapsLogger.info(LTag.APS, "Shizuku APK install ${apk.absolutePath}: $detail")
            if (ok) {
                addCarePortalNote("ApkOk")
                sendSms("Shizuku APK install Success: ${apk.name} (aapsStage=$stagedByAaps Tasker status=$taskerStatus)")
            } else {
                addCarePortalNote("ApkMs")
                sendSms("Shizuku APK install failed: $detail")
            }
        } catch (e: Exception) {
            addCarePortalNote("ApkMs")
            sendSms("Shizuku APK install exception: ${e.message}")
            aapsLogger.warn(LTag.APS, "Shizuku APK install failed", e)
        }
    }

    // 2026-10-08, per explicit request: any network change (a connection coming up) also tries to start Shizuku, because it often
    // drops after one. Waits 20 s for the connection to settle, does nothing if Shizuku is already running or no wireless-debugging
    // port is configured, at most once every 5 minutes, never on Client. It may well fail (the port moves when wireless debugging
    // restarts); "ShzNet" = start.sh ran, "ShzNetNg" = the attempt failed. Never installs anything.
    private fun onNetworkChangeRestartShizuku(ev: EventNetworkChange) {
        if (config.AAPSCLIENT || !ev.isAnyConnection) return
        if (!readyToRun("NetShizukuStart", 5)) return
        markRun("NetShizukuStart")
        try {
            Thread.sleep(20_000L)
            if (ShizukuAaps333Installer.shizukuRunning()) return
            val port = preferences.get(IntKey.ApsAutoIsfAdbConnectPort)
            if (port <= 0) return
            val (ok, detail) = AdbWirelessStarter.attemptStart(context, port)
            aapsLogger.info(LTag.APS, "Network-change Shizuku start: ok=$ok $detail")
            addCarePortalNote(if (ok) "ShzNet" else "ShzNetNg")
        } catch (e: Throwable) {
            aapsLogger.warn(LTag.APS, "Network-change Shizuku start failed: ${e.message}")
        }
    }

    // Manual "attempt to start Shizuku now" — List2 5.208. Virtual-only. Same underlying call as
    // installNewestAaps333Apk()'s own silent best-effort attempt, but this one always reports its
    // outcome by SMS/note since it's a deliberate user action, not a background pre-step.
    private fun attemptAdbWirelessStart(reason: String) {
        if (activePlugin.activePump !is VirtualPump || config.AAPSCLIENT) {
            aapsLogger.info(LTag.APS, "ADB wireless start skipped: Virtual-only ($reason)")
            return
        }
        val (ok, detail) = AdbWirelessStarter.attemptStart(context, preferences.get(IntKey.ApsAutoIsfAdbConnectPort))
        aapsLogger.info(LTag.APS, "AdbWirelessStarter.attemptStart ($reason): ok=$ok $detail")
        addCarePortalNote(if (ok) "AdbStOk" else "AdbStNg")
        sendSms("ADB wireless start attempt: $detail")
    }

    // WiFi-drop recovery (2026-10-05, per explicit request): A15 is WiFi-only (no cellular
    // fallback) and has shown a failure mode where the WiFi radio stays associated to the AP but
    // Android's own network-connected state gets stuck false for 60-90+ minutes, silently blocking
    // all BG reception until the user manually toggles WiFi off/on -- see this session's own
    // investigation (A15 logcat, 2026-10-01 ~18:21-19:20: GDH's alarms kept firing and AAPS stayed
    // alive and Doze-whitelisted the whole time, but mIsWifiConnected stayed false throughout).
    // This automates that exact manual fix via Shizuku's elevated shell access (see
    // ShizukuAaps333Installer.toggleWifiOffOn() -- WifiManager.setWifiEnabled() has been blocked
    // for ordinary apps since Android 10).
    //
    // VirtualPump-only (A15 runs VirtualPump) -- same restriction attemptAdbWirelessStart()/
    // AdbWirelessStarter already use elsewhere in this file: no ADB/Shizuku-driven automation on
    // the real dosing device (Live/Client).
    //
    // Trigger: last BG reading >=5 min old. At this setup's real GDH/BGSOURCE cadence (~1 min per
    // reading, confirmed from live A15 logcat -- not the generic 5-min-CGM-cycle case), 5 min is 5
    // consecutive missed cycles, not routine single-blip noise. Throttled to one attempt per 5 min
    // via readyToRun while still stale.
    //
    // Up to 3 attempts per episode (IntNonKey.WifiRecoverAttemptCount), then stops entirely -- no
    // more toggling, no more SMS -- until a fresh BG reading arrives and resets the counter. A
    // problem a WiFi toggle can't fix by the 3rd try (e.g. a genuine router/ISP outage) won't be
    // fixed by a 10th, and indefinite silent flapping would be its own nuisance. SMS fires on the
    // 1st and 3rd attempt only (not the 2nd), per explicit request, so the user knows when it
    // started and when it's giving up without being spammed every 5 min in between.
    private fun checkAndAttemptWifiRecovery(now: Long) {
        if (activePlugin.activePump !is VirtualPump || config.AAPSCLIENT) return
        val lastBgAt = iobCobCalculator.ads.lastBg()?.timestamp ?: return
        val staleMinutes = (now - lastBgAt) / 60_000.0
        if (staleMinutes < 5.0) {
            if (preferences.get(IntNonKey.WifiRecoverAttemptCount) != 0) preferences.put(IntNonKey.WifiRecoverAttemptCount, 0)
            return
        }
        val attempt = preferences.get(IntNonKey.WifiRecoverAttemptCount)
        if (attempt >= 3) return
        if (!readyToRun("WifiRecover", 5)) return
        markRun("WifiRecover")
        val nextAttempt = attempt + 1
        preferences.put(IntNonKey.WifiRecoverAttemptCount, nextAttempt)

        var shizukuUp = ShizukuAaps333Installer.shizukuRunning() && ShizukuAaps333Installer.hasPermission()
        var restarted = false
        if (!shizukuUp) {
            AdbWirelessStarter.attemptStart(context, preferences.get(IntKey.ApsAutoIsfAdbConnectPort))
            repeat(4) {
                Thread.sleep(400L)
                shizukuUp = ShizukuAaps333Installer.shizukuRunning() && ShizukuAaps333Installer.hasPermission()
                if (shizukuUp) return@repeat
            }
            restarted = shizukuUp
        }

        val message: String
        if (!shizukuUp) {
            message = "WiFi recovery attempt $nextAttempt/3: BG stale ${round(staleMinutes, 0)}min, Shizuku not reachable " +
                "(tried restart) -- check Shizuku/wireless debugging manually"
            addCarePortalNote("WifiRxSz")
        } else {
            val (ok, detail) = ShizukuAaps333Installer.toggleWifiOffOn()
            aapsLogger.info(LTag.APS, "WiFi recovery toggle: $detail")
            message = "WiFi recovery attempt $nextAttempt/3: BG stale ${round(staleMinutes, 0)}min, " +
                "${if (restarted) "restarted Shizuku then " else ""}toggled WiFi off/on (ok=$ok)"
            addCarePortalNote(if (ok) "WifiRxOk" else "WifiRxFl")
        }
        aapsLogger.info(LTag.APS, message)
        if (nextAttempt == 1 || nextAttempt == 3) sendSms(message)
    }

    // 15-min auto stage+install on Live and Virtual (not Client). Quiet stage so a matching
    // versionName does not SMS every quarter-hour. versionCode in this tree is stuck at 1500,
    // so the "is this new?" test is archive versionName vs the running APK. Same name = skip
    // even if Drive refreshed mtime. Shizuku down = leave newest/ updated, try next interval.
    private fun installedApkVersionName(): String? = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    } catch (_: Exception) {
        null
    }

    @Suppress("DEPRECATION")
    private fun archiveApkVersionName(apk: java.io.File): String? =
        context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)?.versionName

    // aisf321UK_797 → 797. Null if the name is not this tree's NNN form.
    private fun apkFeatureNumber(versionName: String?): Int? =
        Aaps333NewestApk.featureNumber(versionName)

    private fun rememberNewestApkNnn(n: Int?) {
        if (n != null && n > 0) preferences.put(LongKey.ApsAutoIsfApkNewestNnn, n.toLong())
    }

    private fun rememberNewestApkNnnFromDisk() {
        val apk = ShizukuAaps333Installer.newestPumpApk() ?: Aaps333NewestApk.newestSourceApk() ?: return
        rememberNewestApkNnn(
            Aaps333NewestApk.featureNumberFromFile(apk)
                ?: apkFeatureNumber(archiveApkVersionName(apk))
        )
    }

    private fun tryAutoInstallNewerApk() {
        if (config.AAPSCLIENT) return
        // 2026-10-08, per explicit request: no automatic install on the real-pump phone (Live) so Shizuku can run there for the
        // AnyDesk restart without it installing new APKs by itself. Virtual still auto-installs; the List2 manual install still
        // works on Live. To enable it on Live later, replace this check with a setting.
        if (isRealLoopPhone()) return
        // Defer (not consume the 45-min cooldown -- just skip THIS 15-min check, try again next time)
        // while a boost/rise is actively in progress. Added 2026-09-13 after a real collision: a
        // Shizuku auto-install kill+relaunch on Virtual landed right as HiBrkDayMid/P120 was about to
        // fire, and the app was down through that whole ~0.96U dosing window -- Virtual's IOB then ran
        // ~0.7-1.0U behind Client's for the rest of the evening, not from any dosing-logic difference,
        // just from missing that one window entirely. This can't fully eliminate the risk (a rise can
        // still start moments after an install already begins), but it stops the install from
        // deliberately landing ON TOP of a boost that's already firing or just fired. activeTtMgdl()
        // covers BMild/bg3/HiBrk/Giv (all TT-owning while active); the throttle checks catch a boost
        // that already fired and released its TT within the last 5 min.
        if (activeTtMgdl() != null ||
            !readyToRun("BolusGivenMild", 5) || !readyToRun("BolusGivenBg3", 5) ||
            !readyToRun("BolusGiven", 5) || !readyToRun("UamBst", 5)
        ) {
            aapsLogger.info(LTag.APS, "Auto APK deferred: boost/rise active or just fired, retrying next 15-min check")
            return
        }
        val stage = stageNewestAaps333Apk("auto-15min", notify = false)
        if (!stage.ok) {
            aapsLogger.info(LTag.APS, "Auto APK stage miss: ${stage.detail}")
            return
        }
        val lastAt = preferences.get(LongKey.ApsAutoIsfApkAutoLastAt)
        if (lastAt > 0L && dateUtil.now() - lastAt < 45L * 60_000L) {
            aapsLogger.debug(LTag.APS, "Auto APK cooldown; last install ${dateUtil.now() - lastAt}ms ago")
            return
        }
        val apk = ShizukuAaps333Installer.newestPumpApk() ?: return
        val incoming = archiveApkVersionName(apk)
        val current = installedApkVersionName()
        val incomingN = apkFeatureNumber(incoming)
        val currentN = apkFeatureNumber(current)
        rememberNewestApkNnn(incomingN)
        if (incomingN == null || currentN == null) {
            aapsLogger.info(LTag.APS, "Auto APK skip: no NNN incoming=$incoming current=$current")
            return
        }
        if (incomingN <= currentN) {
            aapsLogger.debug(LTag.APS, "Auto APK not newer $incomingN <= $currentN")
            return
        }
        if (!ShizukuAaps333Installer.hasPermission()) {
            aapsLogger.info(LTag.APS, "Auto APK $currentN -> $incomingN; Shizuku not granted")
            return
        }
        addCarePortalNote("ApkAuto")
        sendSms("Auto APK $current -> $incoming; ${stage.detail}")
        installNewestAaps333Apk("auto-15min", alreadyStaged = stage)
    }

    // Live HP2, matching AutoIsfHistoryExporter.hp2Str(): (BGL - IOB) + 0.25*SDelta + 0.25*UKF raw
    // delta5 + COB/12. Changed 2026-08-17 to match HP1's own formula shape exactly (0.25 weights, COB
    // always protective/additive, no gated -COBt/12 risk penalty) -- real-world feedback that HP2/HP3's
    // old 0.5-weight + gated-COBt formula was estimating meaningfully lower nadir values than HP1, too
    // aggressive. Keeps its one remaining point of difference from HP1: UKF-domain delta5 instead of
    // raw-Libre delta5, so AlarmHypo1/AlarmHypo2's "hp<=X && hp1<=Y" AND requirement still checks two
    // genuinely different underlying signals, not the same number twice. longAvgDeltaMgdl/
    // bgAcceleration params kept (now unused internally) so every call site above is untouched -- they
    // only fed the removed COBt-gating logic. Null when UKF delta is unavailable.
    private fun hypoPrediction2Mmol(
        glucoseMgdl: Double,
        shortAvgDeltaMgdl: Double,
        longAvgDeltaMgdl: Double,
        iob: Double,
        cob: Double,
        bgAcceleration: Double,
        ukfRaw: UkfRawMetrics? = null
    ): Double? {
        val ukfDelta5Mgdl = (ukfRaw ?: ukfRawMetrics()).delta5 ?: return null
        val sdeltaMmol = shortAvgDeltaMgdl / 18.0182
        return (glucoseMgdl / 18.0182 - iob) +
            0.25 * sdeltaMmol +
            0.25 * (ukfDelta5Mgdl / 18.0182) +
            cob / 12.0
    }

    // Live HP1, matching AutoIsfHistoryExporter.hpStr(): (BGL - IOB) + 0.25*SDelta + 0.25*raw-Libre-delta5
    // + COB/12 (ungated, always additive -- unlike HP2's gated -COBt/12, COB here is treated as
    // straightforwardly protective, never a risk flag). rawDelta5MinMgdl() is the same raw/noise window
    // hpStr's rawDelta5Mmol reads, just "now"-anchored instead of an arbitrary export-row timestamp. Null
    // when that raw-delta window doesn't have enough data (same condition hpStr falls back to "--" for).
    private fun hypoPrediction1Mmol(glucoseMgdl: Double, iob: Double, shortAvgDeltaMgdl: Double, cob: Double): Double? {
        val libreDelta5Mgdl = rawDelta5MinMgdl() ?: return null
        val sdeltaMmol = shortAvgDeltaMgdl / 18.0182
        return (glucoseMgdl / 18.0182 - iob) +
            0.25 * sdeltaMmol +
            0.25 * (libreDelta5Mgdl / 18.0182) +
            cob / 12.0
    }

    /** Strict 90-minute BG coverage check for the Virtual-Pump pseudo-wizard experiment. */
    private fun allRecentBgAbove90Minutes(minimumMgdl: Double): Boolean {
        val now = dateUtil.now()
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(now - T.mins(90).msecs(), now, ascending = true)
        if (readings.size < 10) return false
        if (readings.first().timestamp > now - T.mins(85).msecs()) return false
        if (readings.last().timestamp < now - T.mins(10).msecs()) return false
        if (readings.zipWithNext().any { (a, b) -> b.timestamp - a.timestamp > T.mins(10).msecs() }) return false
        return readings.all { it.value > minimumMgdl }
    }

    // General sustained-BGL-in-range check over an arbitrary window, used by MorningRoleSwapHigh/Normal.
    // A 10-minute maximum gap made an otherwise well-covered eight-hour window fail after one temporary
    // sensor interruption (7 Sep 2026: about 86 minutes missing, but >80% of the window present). Accept
    // at least 60% distinct one-minute sensor coverage instead, while still failing closed if the newest
    // BG is stale, any single internal/leading gap exceeds two hours, or any observed value is outside
    // the requested range. Minute buckets prevent duplicate/source-overlap rows inflating the percentage.
    // Pass null for either bound to skip that side (e.g. minMgdl=null checks "all below maxMgdl" only).
    private fun allRecentBgInRange(hours: Int, minMgdl: Double?, maxMgdl: Double?): Boolean {
        val now = dateUtil.now()
        val windowMs = T.hours(hours.toLong()).msecs()
        val windowStart = now - windowMs
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(windowStart, now, ascending = true)
        if (readings.isEmpty()) return false
        val coveredMinuteBuckets = readings.asSequence().map { it.timestamp / T.mins(1).msecs() }.distinct().count()
        val requiredCoveredMinutes = (hours * 60 * 0.60).roundToInt()
        if (coveredMinuteBuckets < requiredCoveredMinutes) return false
        if (readings.last().timestamp < now - T.mins(10).msecs()) return false
        if (readings.first().timestamp - windowStart > T.mins(120).msecs()) return false
        if (readings.zipWithNext().any { (a, b) -> b.timestamp - a.timestamp > T.mins(120).msecs() }) return false
        return readings.all { (minMgdl == null || it.value > minMgdl) && (maxMgdl == null || it.value < maxMgdl) }
    }

    /**
     * Minutes during the last 15 where the stored/current AutoISF factor was actively raising insulin.
     * Factors themselves are normally near 1, so the requested >7 and >4 thresholds are interpreted as
     * active minutes, not factor magnitudes. Each sample owns the interval since the preceding sample,
     * capped at five minutes; missing history therefore fails closed.
     */
    private fun recentAdaptationMinutes(selector: (AIV) -> Double): Double {
        val now = dateUtil.now()
        val start = now - T.mins(15).msecs()
        val records = (persistenceLayer.getAutoIsfValuesFromTimeToTime(start, now) + autoIsfValues)
            .filter { it.timestamp in start..now }
            .distinctBy { it.timestamp }
            .sortedBy { it.timestamp }
        if (records.size < 2 || records.first().timestamp > start + T.mins(5).msecs()) return 0.0
        var activeMinutes = 0.0
        records.zipWithNext().forEach { (previous, current) ->
            if (selector(current) > 1.0) {
                activeMinutes += ((current.timestamp - previous.timestamp) / 60_000.0).coerceIn(0.0, 5.0)
            }
        }
        return activeMinutes
    }

    // liveCobT() (live counterpart of the export-only retrospective COBt value) removed 2026-08-17 --
    // its only caller was hypoPrediction2Mmol's now-removed gated -COBt/12 penalty term (see that
    // function's own doc comment). Still in git history if a future re-tune wants it back.

    // Raw 15-min delta (.noise), normalised down to a per-5-min rate (÷3) so it stays on the same
    // mmol/5min scale as rawDelta5MinMgdl/rawDelta1MinMgdl — matches AutoIsfHistoryExporter's rΔ15
    // table column convention exactly, so a live gate reading this lines up with what's shown in the
    // AIV history table. Feeds the early-AM raw-rise guard's corroboration/divergence check.
    private fun rawDelta15MinMgdl(): Double? {
        val now = dateUtil.now()
        val r = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 17 * 60 * 1000L, now, ascending = false)
        if (r.size < 2) return null
        val newest = r[0].noise ?: return null
        val fifteenMinAgo = now - 15 * 60 * 1000L
        val ref = r.minByOrNull { kotlin.math.abs(it.timestamp - fifteenMinAgo) } ?: return null
        if (ref.timestamp == r[0].timestamp) return null
        val diff = newest - (ref.noise ?: return null)
        return diff / 3.0
    }

    // AAPS-processed (gv.value, NOT raw noise) 1-min delta — mirrors PrepareBgDataWorker's
    // aapsOneMinuteDelta() (feeds the graph's "A1=" label). Distinct from rawDelta1MinMgdl(): .value
    // already has per-reading sensor-level processing applied (calibration/filtering), unlike .noise
    // (the raw native signal) — the two can genuinely disagree even at this short a window, not just
    // at the longer 5/15/40-min AAPS-average level. .value is non-nullable, unlike .noise.
    private fun aapsDelta1MinMgdl(): Double? {
        val now = dateUtil.now()
        val r = persistenceLayer.getBgReadingsDataFromTimeToTime(now - 3 * 60 * 1000L, now, ascending = false)
        if (r.size < 2) return null
        val mins = (r[0].timestamp - r[1].timestamp) / 60_000.0
        if (mins <= 0) return null
        return (r[0].value - r[1].value) / mins * 5.0
    }

    // True when the local clock is inside [startH:startM, endH:endM). Handles overnight ranges
    // (e.g. 22:00–01:00) by checking the complement and inverting.
    private fun isTimeBetween(startH: Int, startM: Int, endH: Int, endM: Int): Boolean {
        val cal = AppTimeZone.calendar()
        val nowMins = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val startMins = startH * 60 + startM
        val endMins   = endH * 60 + endM
        return if (startMins <= endMins) nowMins in startMins until endMins
        else nowMins >= startMins || nowMins < endMins   // overnight: wraps midnight
    }

    // Hours since the last recorded cannula/site change, or null if none found.
    private fun hoursSinceLastCannulaChange(): Double? {
        val last = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE) ?: return null
        return (dateUtil.now() - last.timestamp) / 3_600_000.0
    }

    // Patch-pump-only restriction REMOVED 2026-08-27 per explicit instruction: infusion-site age was
    // judged to matter the same way regardless of delivery mechanism (tubed or patch), so this now
    // reuses hoursSinceLastCannulaChange() unconditionally for every pump type. This repurposes tubed-
    // pump/MDI site-change timestamps as "pod age" for every automation that calls this function --
    // Pod1/Pod2 profile switches, PreSoakSensor24hrs/SensorS1hr/SensorS2hr reminders,
    // PodChangeHighPP130, RecentPod, ConnectPod, HighOldPod, and several steroid/MJ branches -- whose
    // exact hour thresholds (78h, 79h, 60h, 80h...) were originally tuned against Omnipod's ~80h wear
    // cycle specifically, not a generic infusion set's own change cycle. Accepted tradeoff per that
    // instruction, not independently re-tuned here.
    private fun hoursSinceCurrentPodChange(): Double? {
        return hoursSinceLastCannulaChange()
    }

    // Added 2026-09-02: BMild (08:30-02:00) and Tier 3 / bg3 day windows stay in force unless a
    // brand-new pod (<2h) is already over 9.0 mmol. Post-change highs happen at any hour; the
    // daytime gates were blocking both BMild's delivery factors and determine_basal's 09:00-21:00
    // Tier 3 factor gate. Null pod age does not bypass (unknown != new).
    // Extended 2026-09-13, per explicit request, with a second bypass: Usual2forTH block 3
    // ("waking/rising BGL" -- see that block's own doc comment) already confirms a genuine rise is
    // under way any time from 05:01, well before BMild's 08:30 window or Tier 3/High6PP's 09:00
    // windows open -- 13 Sep 06:41-07:41 example: UsuIP-3 fired at BG 8.5mmol/06:41, but nothing else
    // was eligible to help until BG reached HiBrkDay's own 9.0mmol bar at 07:41, a full hour later,
    // purely because BMild/Tier3/High6PP's day windows hadn't opened yet and this was a slow
    // basal-only climb that never crossed BMild's IOB-rise gate. Deliberately NOT an unconditional
    // window-widening (that would fire on ordinary non-rising mornings too) -- gated on Usual2forTH
    // having actually fired recently, i.e. a real confirmed rise, using the same lastRunTimestamps
    // map/pattern as the other same-cycle cross-checks in this file (e.g. recentOwnBoostFire above).
    // 90 min comfortably covers that observed 60-min gap while still lapsing well within the same
    // rise episode, not staying open for the rest of the day.
    private fun daytimeGateBypassOk(glucoseMgdl: Double): Boolean {
        val podH = hoursSinceCurrentPodChange()
        val newPodHigh = podH != null && podH < 2.0 && glucoseMgdl > 162.2 /* 9.0 mmol */
        val recentUsual2forTH = (lastRunTimestamps["Usual2forTH"] ?: 0L) > dateUtil.now() - T.mins(90).msecs()
        return newPodHigh || recentUsual2forTH
    }

    // Hours since the last recorded sensor change, or null if none found. Matches TriggerSensorAge's
    // use of TE.Type.SENSOR_CHANGE.
    private fun hoursSinceLastSensorChange(): Double? {
        val last = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE) ?: return null
        return (dateUtil.now() - last.timestamp) / 3_600_000.0
    }

    // Whether raw Libre BGL has been observed over 12.0mmol within the last [hours]. false if never
    // observed (ApsAutoIsfLibreOver12Ts == 0). Shared by OldSensorAdj (24h) and the pod-boost/MJ/PPrevert
    // gates below (48h) -- same underlying tracked timestamp, just compared against different windows
    // depending on which automation is asking.
    private fun recentLibreOver12(hours: Int): Boolean {
        val ts = preferences.get(LongKey.ApsAutoIsfLibreOver12Ts)
        return ts != 0L && (dateUtil.now() - ts) <= T.hours(hours.toLong()).msecs()
    }
    // A strict rolling-window check over Libre's native raw signal (.noise). Missing raw values or a
    // gap over ten minutes make the condition false: "below for 24 hours" must mean actual continuous
    // coverage, not merely that every reading which happened to be present was below the threshold.
    private fun rawLibreBelowForHours(thresholdMmol: Double, hours: Int): Boolean {
        val now = dateUtil.now()
        val from = now - T.hours(hours.toLong()).msecs()
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(from, now, ascending = true)
        val tolerance = T.mins(10).msecs()
        if (readings.isEmpty()) return false
        if (readings.first().timestamp > from + tolerance) return false
        if (readings.last().timestamp < now - tolerance) return false
        if (readings.zipWithNext().any { (a, b) -> b.timestamp - a.timestamp > tolerance }) return false
        if (readings.any { it.noise == null }) return false
        val thresholdMgdl = thresholdMmol * Constants.MMOLL_TO_MGDL
        return readings.all { it.noise!! < thresholdMgdl }
    }
    // Bolus-age consumers must ignore the 0 U NORMAL records that Omnipod Dash writes when a
    // basal-compensation bolus command is denied or cannot be confirmed. The longest live gate is
    // 210 minutes, so no positive NORMAL bolus in one day is equivalent to one older than the gate.
    // 2026-10-04, per explicit request: every "minutes since last bolus / carbs" test in this file now reads ONE value,
    // minutesSinceLastMealEvent(): the age of the newest ordinary (non-extended) carb entry; but while an extended-carb entry
    // (duration > 0) started in the last 8 h exists, carb timestamps no longer mark the meal, so it uses the age of the last
    // MANUAL bolus instead. With no carb entry in the last 24 h it also falls back to the last manual bolus age.
    // "Manual" = NORMAL, amount > 0, and not one of the app's own partial doses: delayed bolus attempts, FPU "Delayed <label>
    // dose", split/reduced-split parts, or the Virtual-only pseudo-wizard bolus (all recorded as NORMAL boluses by BolusWizard /
    // DelayedBolusWorker / applyVirtualPseudoWizard, with those note texts). SMBs are a different type and never counted.
    private fun isAutomatedOrPartialBolusNote(notes: String?): Boolean {
        val n = notes ?: return false
        return n.startsWith("Delayed ") || n.contains("Split bolus attempt") ||
            n.contains("Reduced split bolus part") || n.contains("pseudo-wizard")
    }

    /** Minutes since the last automatic bolus of any size, or null when none was given in the last 24 hours. */
    private fun minutesSinceLastSmb(): Int? {
        val now = dateUtil.now()
        val lastSmbTime = persistenceLayer
            .getBolusesFromTimeToTime(now - T.hours(24).msecs(), now, ascending = false)
            .firstOrNull { it.type == BS.Type.SMB && it.amount > 0.0 }
            ?.timestamp
            ?: return null
        return ((now - lastSmbTime).toDouble() / (60 * 1000)).toInt()
    }

    private fun minutesSinceLastManualBolus(): Int? {
        val now = dateUtil.now()
        val lastBolusTime = persistenceLayer
            .getBolusesFromTimeToTime(now - T.hours(24).msecs(), now, ascending = false)
            .firstOrNull { it.type == BS.Type.NORMAL && it.amount > 0.0 && !isAutomatedOrPartialBolusNote(it.notes) }
            ?.timestamp
            ?: return null
        return ((now - lastBolusTime).toDouble() / (60 * 1000)).toInt()
    }

    // Cached for 20 s: many blocks ask each cycle, and this reads both the bolus and carb tables.
    private var mealEventCacheAt = 0L
    private var mealEventCacheValue: Int? = null

    private fun minutesSinceLastMealEvent(): Int? {
        val now = dateUtil.now()
        if (mealEventCacheAt > 0L && now >= mealEventCacheAt && now - mealEventCacheAt < 20_000L) return mealEventCacheValue
        val carbs = persistenceLayer.getCarbsFromTime(now - T.hours(24).msecs(), ascending = false).blockingGet()
            .filter { it.isValid && it.amount > 0.0 && it.timestamp <= now }
        val extendedRecent = carbs.any { it.duration > 0L && it.timestamp >= now - T.hours(8).msecs() }
        val lastCarbTime = carbs.filter { it.duration == 0L }.maxOfOrNull { it.timestamp }
        val age = when {
            extendedRecent -> minutesSinceLastManualBolus()
            lastCarbTime != null -> ((now - lastCarbTime).toDouble() / (60 * 1000)).toInt()
            else -> minutesSinceLastManualBolus()
        }
        mealEventCacheAt = now
        mealEventCacheValue = age
        return age
    }

    // Fast rise: delta and short delta above 0.2 mmol/L, long delta above 0.1 mmol/L,
    // and either glucose above 9.5 mmol/L or a bolus or carb entry under 150 minutes old.
    // Used so the night IOB ceiling, BMild, and tier 3 stay available on that rise.
    private fun nightRiseHoldsIobLimit(delta: Double, shortDelta: Double, longDelta: Double, bg: Double): Boolean {
        if (delta <= 0.2 * 18.0182) return false
        if (shortDelta <= 0.2 * 18.0182) return false
        if (longDelta <= 0.1 * 18.0182) return false
        val mealAge = minutesSinceLastMealEvent()
        val overNineFive = bg > 9.5 * 18.0182
        val recentMeal = mealAge != null && mealAge < 150
        return overNineFive || recentMeal
    }

    // Smallest whole percent whose unit value is strictly above the insulin already on board.
    // Null when that percent would have to be 100 or more.
    private fun iobPercentStrictlyAbove(iob: Double, maxIob: Double, reduction: Double): Int? {
        if (iob <= 0.0 || maxIob <= 0.0 || reduction <= 0.0) return null
        val raw = iob * 100.0 / (maxIob * reduction)
        if (raw >= 100.0) return null
        return (Math.floor(raw).toInt() + 1).coerceIn(1, 100)
    }

    // Lowest stored BG in the requested window. The shared rebound input remains 60 minutes;
    // LoReb additionally receives 30 minutes. Null preserves the distinction from a known minimum.
    private fun recentLowBgMgdl(minutes: Long = 60, at: Long = dateUtil.now()): Double? {
        return persistenceLayer.getBgReadingsDataFromTimeToTime(at - T.mins(minutes).msecs(), at, ascending = false)
            .minOfOrNull { it.value }
    }

    // Average gap in seconds between SMBs delivered in the last 5 minutes. Returns a large sentinel
    // (so any "<= 70s" stacking guard is false) when fewer than 2 SMBs fell in the window — nothing
    // to measure. Used to block the delivery-ratio boosts while SMBs stack, and (in DetermineBasal)
    // to trim a rapidly-stacking SMB to 90%.
    private fun smbInterval5Sec(): Double {
        val now = dateUtil.now()
        val smbs = persistenceLayer.getBolusesFromTimeToTime(now - 5 * 60_000L, now, ascending = false)
            .filter { it.type == BS.Type.SMB }
        if (smbs.size < 2) return 9999.0
        val spanSec = (smbs.first().timestamp - smbs.last().timestamp).toDouble() / 1000.0
        return spanSec / (smbs.size - 1)
    }

    // Count of SMBs delivered in the last 5 minutes — same query as smbInterval5Sec(), just the raw
    // count instead of the derived average gap. Used alongside it for the hard-stacking delivery-ratio
    // reversion below (gap alone can be misleadingly low with only 2-3 SMBs; requiring a minimum count
    // too confirms genuinely sustained rapid delivery, not a coincidental close pair).
    private fun smbCount5Min(): Int {
        val now = dateUtil.now()
        return persistenceLayer.getBolusesFromTimeToTime(now - 5 * 60_000L, now, ascending = false)
            .count { it.type == BS.Type.SMB }
    }

    // Total UNITS of SMB delivered in the last 10 minutes -- deliberately a sum, not a count or an
    // interval, unlike the two helpers either side of it. The 6->7 Aug 2026 bursts showed why: both were
    // ~60s apart (so indistinguishable from normal 1-min-cadence operation by interval) and delivered
    // 1.50U and 1.10U respectively. Only the cumulative amount separates them from routine dosing --
    // measured across recent exports, the median 10-min total is 0.20U and the 90th percentile 0.60U, so
    // those bursts sit far out in the tail. Feeds the cumulative SMB cap in DetermineBasalAutoISF.kt.
    private fun smbSum10Min(): Double {
        val now = dateUtil.now()
        return persistenceLayer.getBolusesFromTimeToTime(now - 10 * 60_000L, now, ascending = false)
            .filter { it.type == BS.Type.SMB }
            .sumOf { it.amount }
    }

    // Total UNITS of SMB delivered in the last 30 minutes -- same shape as smbSum10Min(), wider window.
    // Used as OvernightDuraRescue's "no active stacking" gate: a rescue is meant for a plateaued high
    // with nothing currently being delivered for it, not for topping up a burst already in progress.
    // Also feeds determine_basal()'s own late-FastRise trim and 30-min cumulative SMB cap (see
    // DetermineBasalAutoISF.kt) -- reverted to SMB-only (was briefly changed to include normal boluses
    // too, which turned out to affect that always-on dosing math, not what was actually being asked for
    // -- see the SMB_STACK_TOTAL yellow-label reconstruction in PrepareTreatmentsDataWorker.kt instead).
    /**
     * Mcap: strength from the Standard Tier A profile's ISF (Standard 100, else the Standard role, the same as
     * resetStandardAndLowTiersToA reads it) and the current ISF now, the name only when one is missing.
     */
    private fun profileStrengthNow(): Double {
        val current = profileFunction.getProfile()
        val tierA = resolveTieredProfileName(StringKey.ApsAutoIsfStandardTierAProfileName, StringKey.ApsAutoIsfStandardProfileName).trim()
        val reference = tierA.takeIf { it.isNotEmpty() }?.let { activePlugin.activeProfileSource.profile?.getSpecificProfile(it) }
            ?.let { ProfileSealed.Pure(it, null) }
        return profileStrengthPercent(
            reference?.getProfileIsfMgdl(), current?.getProfileIsfMgdl(), profileFunction.getOriginalProfileName(), current?.percentage ?: 100
        )
    }

    // Meal and correction boluses (not SMB) of the last 30 minutes, for the 30 min SMB cap only (Mcap, 2026-10-26).
    private fun normalBolusSum30Min(): Double {
        val now = dateUtil.now()
        return persistenceLayer.getBolusesFromTimeToTime(now - 30 * 60_000L, now, ascending = false)
            .filter { it.type == BS.Type.NORMAL }
            .sumOf { it.amount }
    }

    private fun smbSum30Min(): Double {
        val now = dateUtil.now()
        return persistenceLayer.getBolusesFromTimeToTime(now - 30 * 60_000L, now, ascending = false)
            .filter { it.type == BS.Type.SMB }
            .sumOf { it.amount }
    }

    // Reference FslCalSlope the FAST RISE HANDLING cascade's mmol thresholds were actually tuned against
    // -- confirmed via a real full-preferences pull off the live phone on 12 Jul 2026 (fslCal_Slope=0.75).
    // Feeds determine_basal()'s fastRiseSlopeCompensationRatio param -- see its own doc comment there for
    // the full algebra (why a slope drop shrinks calibrated Delta/SDelta for the same real raw rise, and
    // why dividing by liveSlope/tunedSlope restores the original reading before comparing against the
    // tuned thresholds).
    private val fastRiseTunedLibreSlope = 0.75

    private fun fastRiseSlopeCompensationRatio(): Double {
        // True Virtual (not Client, which mirrors a real device's already-calibrated data) never ran a
        // real Libre calibration at all -- FslCalSlope sits at its neutral 1.0 passthrough there, which
        // isn't comparable to fastRiseTunedLibreSlope (a real-device calibration figure), so compensating
        // it would just introduce an artificial Virtual-vs-real behaviour difference. No-op there.
        if (activePlugin.activePump is VirtualPump && !config.AAPSCLIENT) return 1.0
        val liveSlope = preferences.get(DoubleKey.FslCalSlope).coerceAtLeast(0.30)
        return fastRiseTunedLibreSlope / liveSlope
    }

    // Count of SMBs delivered in the last 20 minutes. Deliberately a much longer window than
    // smbCount5Min() -- used by BolusGivenMildFailsafe to detect genuine delivery silence (sensor
    // dropout, pod disconnect, etc.), not just the normal gap between doses that a 5-min window
    // could mistake for suppression.
    private fun smbCount20Min(): Int {
        val now = dateUtil.now()
        return persistenceLayer.getBolusesFromTimeToTime(now - 20 * 60_000L, now, ascending = false)
            .count { it.type == BS.Type.SMB }
    }

    // Total IOB (bolus + temp-basal) at a timestamp — matches the loop's IOB and the "IOB change"
    // trigger. Basal contribution is included deliberately.
    private fun totalIobAt(time: Long): Double {
        val profile = profileFunction.getProfile(time) ?: return 0.0
        return iobCobCalculator.calculateFromTreatmentsAndTemps(time, profile).iob
    }

    // Activity factor, added 2026-10-18 per explicit request: 0 when IOB is at or above 40% of max IOB, 0.5 while walking
    // (the same movement test as the PP weight revert and StuckHighRescue: S5 > 20, S30 > 100 or S60 > 300), 1 otherwise.
    // It scales the Tier 3 UAM boost scale, the UAM Tier3 pseudo-wizard FPU and BMild's ratio boost. 17 Oct Live: about 3 U
    // went in between 17:00 and 17:15 while walking (S60 to 949 later), and BG fell from 9.9 to 3.6.
    // 2026-11-24: the walking value is walkingRiseScaleNow (0.5, or 0.75 / 1.0 on a confirmed rise, see walkingRiseScale()).
    private fun activityFactor(iob: Double = totalIobAt(dateUtil.now())): Double = when {
        iob >= 0.40 * constraintsChecker.getMaxIOBAllowed().value() -> 0.0
        walkingNow() -> walkingRiseScaleNow
        else -> 1.0
    }

    // Set each cycle once HP2 is known (see walkingRiseScale() in Mcap.kt); callers earlier in a cycle see the last cycle's.
    private var walkingRiseScaleNow = 0.5

    // HpBudget (2026-12-08): set each cycle next to hp2NowMmol, read by the GivBlk and HardStackDelOff checks
    private var hpBudgetActiveNow = false

    // RiseRelief (2026-12-08): set each cycle next to hpBudgetActiveNow, read by the HardStackDelOff check
    private var riseReliefActiveNow = false

    // StepBrakesOff (2026-11-25, per explicit request): set each cycle in invoke(). While HP (HP1) is over 7.0 and BG over
    // 8.0 mmol, no step count brakes insulin: the walking activity ratio, the dura walking half, the activity factor, the
    // walking SMB cap, the Tier 3 walking cuts and the HIGH STEPS SMB cut all stand aside. Step rules that protect against a
    // low (FallRescue, Set50, LowBgTierAReset) are not touched. HP missing keeps the brakes on.
    private var stepBrakesOffNow = false

    // HighFastRise (2026-11-26, per explicit request): BG over 8.5 mmol with Delta >= +0.2 and SDelta >= +0.15 mmol per 5 min, set
    // each cycle with stepBrakesOffNow. It also takes the step brakes off whatever HP1 is, and ActivityOff puts back the saved
    // higher tier on it. 26 Nov Live: BG 8.1 -> 9.2 rising 0.25-0.48 per 5 min at 10:41-10:59 with the brakes on (HP1 5.9-6.8
    // after a bolus), and Profile110 came back only at 11:03 (BG 9.6).
    private var highFastRiseNow = false

    // The Activity TT (its timestamp) that ActivityOff ended on a HighFastRise; AcLoA does not drop the tier again under that same
    // TT, so the tier cannot flip back and forth around 8.5 mmol. In memory only.
    private var acLoaHeldForTtTs = 0L

    // PoorAbs (2026-11-24, see its block): whether the boost is on, and when it last was. In memory only. The 60 min high stretch
    // is read from the stored BG readings since 2026-11-26, so a restart no longer times it again from scratch.
    private var poorAbsActive = false
    private var poorAbsLastActiveTs = 0L

    // ActTtHighPause (2026-11-25, see its block): the paused Activity TT's target and original end, 0 when nothing is paused.
    // In memory only: after an app restart during a pause the TT stays off.
    private var actTtPausedTargetMgdl = 0.0
    private var actTtPausedEndTs = 0L

    // The walking test of activityFactor, also used to halve the dura boost (2026-10-24).
    // Every caller uses this to brake insulin, so it reads false while StepBrakesOff holds (2026-11-25).
    private fun walkingNow(): Boolean = !stepBrakesOffNow && (recentSteps5Minutes > 20 || recentSteps30Minutes > 100 || recentSteps60Minutes > 300)

    // Careportal note for a factor below 1, at most once in 15 min per caller key.
    private fun noteActivityFactor(factor: Double, key: String) {
        if (factor >= 1.0 || !readyToRun(key, 15)) return
        addCarePortalNote(if (factor <= 0.0) "ActF0" else "ActF.5")
        // Not markRun(): that would also use up a pending direct TT command.
        lastRunTimestamps[key] = dateUtil.now()
    }

    // Bolus and SMB part of the total IOB at a timestamp: the total minus the temp-basal contribution (IobTotal.combine adds the
    // temp basals' basaliob into iob). Added 2026-10-08 for BMild's "IOB rising" test.
    private fun bolusIobAt(time: Long): Double {
        val total = totalIobAt(time)
        val basal = iobCobCalculator.calculateIobToTimeFromTempBasalsIncludingConvertedExtended(time).basaliob
        return total - basal
    }

    // Not yet called anywhere; ready for later conditions. Mirrors ActionSetAcceWeight: same underlying
    // preference key ("bgAccel_ISF_weight") the DoubleKey.ApsAutoIsfBgAccelWeight getter already reads.
    private fun setBgAccelIsfWeight(weight: Double) {
        preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, weight)
    }

    // Mirrors ActionSetSmbDeliveryRatio: same underlying preference key the smb_delivery_ratio getter
    // above already reads. Called from several boost/recovery automations throughout this file (search
    // "setSmbDeliveryRatio(" for the full list) -- each boost relies on the shared "no active TT" reset
    // (search "DelOff") to revert back to baseline once its own TT ends.
    // 2026-12-11, per explicit request: a boost never sets the ratio below the SMB delivery baseline. With MildBst low, a
    // "boost" from MildBst (BolusGiven bg3 = MildBst + 0.03) used to cut delivery below the baseline. Only HardStackDelOff
    // passes allowBelowBaseline, as its baseline - 0.03 cut is on purpose.
    private fun setSmbDeliveryRatio(ratio: Double, allowBelowBaseline: Boolean = false) {
        val baseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
        val guarded = if (allowBelowBaseline) ratio else max(ratio, baseline)
        if (guarded != ratio) aapsLogger.info(LTag.APS, "SMB ratio ${round(ratio, 3)} raised to baseline ${round(baseline, 3)}")
        preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, guarded)
    }

    private fun restoreSmbDeliveryBaselineUnlessBoostThisCycle() {
        if (smbDeliveryBoostedThisCycle) return
        setSmbDeliveryRatio(preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline))
    }

    // BMild *outcome* set only — not its entry criteria. SMBdel = mildBase+deliveryBoostIncrement
    // (0.15 default) and ppWeight high. setTt=true (BMild/Failsafe): 2-min 5.0 TT is the DelOff
    // timer. HiBrk passes setTt=false and keeps its own 4.0@5min so HiBrkCut still sees the
    // original TT. Offset-zero only binds below 5.9; a HiBrk fire at BGL > 7.0 never hits it.
    // Callers keep their own note / markRun.
    // deliveryBoostIncrement added 2026-09-18 at explicit request: real device data showed
    // HighDaytimeBrake's mid-band (BGL>7.0 sub-branch, this function's own MJ3-widened caller)
    // re-firing repeatedly during MJ3 (12:37-01:22 PM, IOB climbing 2.1U->3.19U) followed by a
    // steep BG fall (8.8->5.0mmol within the hour, sustained -0.5 to -0.65mmol/5min delta) --
    // consistent with the full 0.15 increment being too strong when this keeps re-arming under
    // MJ3. Default 0.15 preserves every other caller (BMild's own entry, HighEveNightBrake)
    // unchanged; only HighDaytimeBrake's own call site passes a smaller value for MJ3.
    private fun applyBMildOutcomeFactors(gMgdl: Double, setTt: Boolean = true, deliveryBoostIncrement: Double = 0.15) {
        // 2026-10-18: the activity factor. 0 (IOB high) skips the boost entirely; 0.5 (walking) halves the increment.
        val activity = activityFactor()
        noteActivityFactor(activity, "ActivityFactorBMildNote")
        if (activity <= 0.0) return
        val mildBase = preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio)
        setSmbDeliveryRatio(mildBase + deliveryBoostIncrement * activity)
        smbDeliveryBoostedThisCycle = true
        // Stash the exact creation timestamp of the TT just started (if it actually was -- this no-ops
        // like any other startTempTargetIfNeeded call if a TT was already active) so
        // bmildOwnFiveTtActive() can later prove ownership of THIS SPECIFIC TT by exact timestamp
        // match, not just by value+recency. See that function's own doc comment.
        if (setTt) startTempTargetIfNeededAt(90.1 /* 5.0 mmol */, 2)?.let {
            preferences.put(LongKey.ApsAutoIsfLastBmildTtCreatedAt, it)
        }
        if (gMgdl < 106.2 /* 5.9 mmol */) {
            preferences.put(BooleanKey.ApsAutoIsfMildOffsetZeroActive, true)
        }
        preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
    }

    // Returns the active TT's lowTarget in mg/dL, or null if no TT is active.
    private fun activeTtMgdl(): Double? = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())?.lowTarget

    // A List 1 / List 2 relay code travels as a Custom temp target of 5 minutes or less, with low = high, between 5.0 and 5.3 mmol. It is
    // only a message, so the loop does not treat it as a real temp target (2026-10-09, per explicit request). Otherwise its first decimal
    // would decide SMB for the cycle it is active through the even/odd rule (5.050-5.149 reads as 5.1, odd, so SMB switches off), and the
    // sensitivity modes and the activity monitor would also react to it. The code handlers still read it from the database as before.
    private fun isCodedControlTt(tt: TT): Boolean =
        tt.reason == TT.Reason.CUSTOM && tt.duration <= T.mins(5).msecs() && tt.lowTarget == tt.highTarget &&
            tt.lowTarget in mmolToMgdl(5.0)..mmolToMgdl(5.3)

    // Returns the active TT's own creation timestamp (TT.timestamp, ms), or null if no TT is active.
    // Used for exact-identity checks (e.g. bmildOwnFiveTtActive()) where matching on value alone would
    // also match an unrelated TT that happens to share the same target.
    private fun activeTtTimestamp(): Long? = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())?.timestamp

    // Converts mmol/L to mg/dL using the app's actual conversion constant (Constants.MMOLL_TO_MGDL
    // = 18.0), NOT the 18.016 this file's comments otherwise use for display rounding. Use this
    // (not a hand-computed literal) wherever a value is being compared for near-equality against a
    // specific manually-set constant, e.g. identifying which of several closely-spaced TT presets is
    // active — that's where the 18.016-vs-18.0 gap can actually flip a match, unlike ordinary
    // glucose/delta thresholds where a ~0.1 mg/dL drift is inconsequential.
    private fun mmolToMgdl(mmol: Double): Double = mmol * Constants.MMOLL_TO_MGDL

    // True while THIS fork's HiBrk 4.0 mmol TT is live: own markRun within 6 min (5-min TT plus one
    // cycle of slop) and the active TT is 4.0, not RecPod/Giv 4.2. Shared by both HiBrk cut-shorts
    // and the UamBst-on-HiBrk quiet-rise suppress so those three cannot drift apart.
    // Kill switches for the two plateau brakes. Were turned OFF 2026-09-20 ("for now") and RESTORED (true) the same day at
    // explicit request. Set false to disable again: neither would fire (no TT, no HiBrk/HiBrkDay/HiBrkDayMid notes); their
    // cut-short branches only act on their own TT, so they would simply stay idle.
    private val highEveNightBrakeEnabled = true
    private val highDaytimeBrakeEnabled = true

    // True only when the independent raw/noise UKF's 15-min delta is above 0. Entry gate for HighDaytimeBrake /
    // HighEveNightBrake / HiBrkTwilight (2026-09-19). False when UKF data is unavailable, so the brakes do
    // not fire blind.
    // 5-min channel dropped 2026-09-28: the incident that originally justified requiring both channels (19 Sep
    // 19:57/20:10 fires that ended in a low) cited raw UKF15 at -0.19/-0.15 -- delta15, not delta5. Real Client
    // data 28 Sep 13:57-14:01 showed the cost of keeping delta5 too: BGL plateaued 9.2-9.3mmol, HP1 6.7-6.9,
    // duraISF dominant, every other gate satisfied, but RawUKF5 flickered slightly negative (-0.02..-0.25) from
    // plateau noise while RawUKF15 stayed positive (0.12-0.24) the whole stretch -- HighDaytimeBrake never fired.
    // delta15 alone still carries the actual protective signal the gate was built from.
    private fun ukfRawDeltasPositive(): Boolean {
        val m = ukfRawMetrics()
        val d15 = m.delta15 ?: return false
        return d15 > 0.0
    }

    private fun hiBrkOwnFourTtActive(): Boolean {
        val ttIsFour = activeTtMgdl()?.let { kotlin.math.abs(it - mmolToMgdl(4.0)) <= mmolToMgdl(0.08) } == true
        if (!ttIsFour) return false
        return !readyToRun("HighDaytimeBrake", 6) || !readyToRun("HighEveNightBrake", 6)
    }

    // True only while the CURRENTLY ACTIVE TT is literally the one BolusGivenMild/
    // BolusGivenMildFailsafe last created via applyBMildOutcomeFactors -- proven by an exact match on
    // TT.timestamp (stashed at creation into ApsAutoIsfLastBmildTtCreatedAt), not by inferring
    // ownership from value+recency. Added 2026-09-12 after confirming CarbsStopTT57's cb1 sub-block
    // (range 4.6-5.9 mmol, same COB/IOB/BGL/Delta profile that makes BMild fire in the first place)
    // was cancelling BMild's own 2-min hold timer within a cycle or two of it being set -- defeating
    // the delivery-ratio boost before DelOff's own "no active TT" check would otherwise have let it
    // hold for its full 2 minutes.
    //
    // Deliberately exact rather than a "TT is ~5.0mmol AND BMild fired recently" coincidence check:
    // that weaker form would also protect an unrelated TT (e.g. a manually-set 5.0mmol Activity
    // target) that happened to appear within the same few minutes, exempting it from CarbsStopTT57
    // for no good reason -- the opposite failure this function exists to avoid. An exact timestamp
    // match can only be true for the literal DB row BMild itself inserted: once that TT is replaced by
    // any other TT (BMild's own next fire included), the new one gets a new timestamp and this
    // correctly stops protecting it.
    private fun bmildOwnFiveTtActive(): Boolean {
        val lastBmildTtCreatedAt = preferences.get(LongKey.ApsAutoIsfLastBmildTtCreatedAt)
        if (lastBmildTtCreatedAt == 0L) return false
        return activeTtTimestamp() == lastBmildTtCreatedAt
    }

    // True when the currently active TT is within toleranceMmol of targetMmol. Centralizes the
    // "identify which manually-set TT is active" pattern (5.7/5.8mmol reversal, 6.8mmol Activity,
    // 8.0mmol hyp) so the conversion constant and tolerance are correct and consistent everywhere.
    private fun activeTtNear(targetMmol: Double, toleranceMmol: Double): Boolean {
        directTtCodeMatchActive = pendingDirectTtCode?.let {
            kotlin.math.abs(it - targetMmol) <= toleranceMmol
        } == true
        if (directTtCodeMatchActive) return true
        val tt = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) ?: return false
        if (kotlin.math.abs(tt.lowTarget - mmolToMgdl(targetMmol)) > mmolToMgdl(toleranceMmol)) return false
        // 2026-10-08, per explicit request: a client sends each List code twice, as this TT and as a note "LC<code>@<TT time>". The TT
        // time is the shared id, so whichever arrives first applies the change and the other is skipped. A TT already applied from
        // its note is left to expire (5 minutes) and matches nothing.
        if (!claimRelayId(tt.timestamp, dateUtil.now(), fromTt = true)) {
            aapsLogger.info(LTag.APS, "Relay code $targetMmol skipped: already applied from the note (id ${tt.timestamp})")
            return false
        }
        return true
    }

    // Relay ids already applied (id = the client's TT start time in ms), in memory only: the way it was applied ('T' = the TT,
    // 'N' = the note) and when. True when the id was free and is now taken. The same TT matched again within a minute is the same
    // application (a code can be read by more than one block), so it still counts; a note never re-uses a TT's or a note's id.
    private val appliedRelayIds = java.util.concurrent.ConcurrentHashMap<Long, Pair<Char, Long>>()
    private val relayNoteRegex = Regex("^LC(\\d+(?:\\.\\d+)?)@(\\d+)$")
    @Volatile private var relayNoteCursor = 0L

    // Extracted from invoke() (JVM method size limit).
    private fun applyRelayNotes() {
        if (config.AAPSCLIENT) return
        val nowMs = dateUtil.now()
        // First scan after a start: take no old note. The applied ids are only in memory, so a code applied just before a restart
        // would otherwise be applied again from its note.
        if (relayNoteCursor == 0L) {
            relayNoteCursor = nowMs
            return
        }
        val from = maxOf(relayNoteCursor, nowMs - T.mins(15).msecs())
        val notes = persistenceLayer.getTherapyEventDataFromTime(from, TE.Type.NOTE, true)
            .filter { it.isValid && it.timestamp > relayNoteCursor }
        for (te in notes) {
            val m = relayNoteRegex.find(te.note.orEmpty().trim()) ?: continue
            val mmol = m.groupValues[1].toDoubleOrNull() ?: continue
            val id = m.groupValues[2].toLongOrNull() ?: continue
            if (nowMs - id > T.mins(15).msecs()) continue
            if (!claimRelayId(id, nowMs, fromTt = false)) continue
            aapsLogger.info(LTag.APS, "Relay code $mmol applied from the note (id $id)")
            rxBus.send(EventAutoIsfDirectTtCode(mmol))
        }
        notes.lastOrNull()?.let { relayNoteCursor = it.timestamp }
    }

    private fun claimRelayId(id: Long, now: Long, fromTt: Boolean): Boolean {
        appliedRelayIds.entries.removeIf { now - it.value.second > 30 * 60_000L }
        val existing = appliedRelayIds.putIfAbsent(id, (if (fromTt) 'T' else 'N') to now) ?: return true
        return fromTt && existing.first == 'T' && now - existing.second <= 60_000L
    }

    // Mirrors the real automation engine's Comparator.Compare.check(obj1, obj2, tolerance) —
    // see plugins/automation/.../elements/Comparator.kt: every native trigger comparison (not just
    // equality) is fuzzed by a fixed 0.001 mg/dL tolerance, documented there as already validated
    // ("a prior half-step-based tolerance was reverted for not working reliably; flat 0.001 replaced
    // it"). Use this for any future near-equality check against a fixed mg/dL value that isn't the
    // TT-matching case activeTtNear() already covers.
    private fun fuzzyEquals(a: Double, b: Double, toleranceMgdl: Double = 0.001): Boolean =
        kotlin.math.abs(a - b) <= toleranceMgdl

    // Cancels the current TT unconditionally. Mirrors ActionStopTempTarget.
    private fun cancelCurrentTempTarget() {
        // A pump/Virtual popup command uses the same handler without creating a TT. In that path an
        // unrelated therapeutic TT must be left untouched.
        if (directTtCodeMatchActive) return
        disposable += persistenceLayer.cancelCurrentTemporaryTargetIfAny(
            timestamp = dateUtil.now(),
            action = Action.CANCEL_TT,
            source = Sources.Automation,
            note = "AutoISF code-based TT cancel",
            listValues = listOf()
        ).subscribe()
    }

    // Replaces the running TT with a new one in one step. startTempTargetIfNeeded() does nothing while a TT is active, and
    // cancelCurrentTempTarget() runs in the background, so the two cannot be chained in the same cycle.
    private fun replaceTempTarget(targetMgdl: Double, durationInMinutes: Int) {
        if (directTtCodeMatchActive) return
        val tt = TT(
            timestamp = dateUtil.now(),
            duration = TimeUnit.MINUTES.toMillis(durationInMinutes.toLong()),
            reason = TT.Reason.AUTOMATION,
            lowTarget = targetMgdl,
            highTarget = targetMgdl
        )
        disposable += persistenceLayer.insertAndCancelCurrentTemporaryTarget(
            temporaryTarget = tt,
            action = Action.TT,
            source = Sources.Automation,
            note = "AutoISF code-based temp target",
            listValues = listOf(
                ValueWithUnit.TETTReason(TT.Reason.AUTOMATION),
                ValueWithUnit.Mgdl(targetMgdl),
                ValueWithUnit.Minute(durationInMinutes)
            )
        ).subscribe()
    }

    // Mirrors ActionStartTempTarget, including its own built-in guard: no-ops if a temp target is
    // already active rather than stacking/replacing it. Returns the exact timestamp (ms) used for the
    // new TT's own TT.timestamp field on success, null on no-op -- lets a caller that needs to prove
    // ownership of ITS OWN TT later (e.g. applyBMildOutcomeFactors, see bmildOwnFiveTtActive()) stash
    // that exact value rather than re-deriving it from a second, possibly-differing dateUtil.now()
    // call. startTempTargetIfNeeded() below is a thin boolean-returning wrapper for every other,
    // unchanged call site.
    private fun startTempTargetIfNeededAt(targetMgdl: Double, durationInMinutes: Int): Long? {
        if (persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) != null) return null
        val now = dateUtil.now()
        val tt = TT(
            timestamp = now,
            duration = TimeUnit.MINUTES.toMillis(durationInMinutes.toLong()),
            reason = TT.Reason.AUTOMATION,
            lowTarget = targetMgdl,
            highTarget = targetMgdl
        )
        disposable += persistenceLayer.insertAndCancelCurrentTemporaryTarget(
            temporaryTarget = tt,
            action = Action.TT,
            source = Sources.Automation,
            note = "AutoISF code-based temp target",
            listValues = listOf(
                ValueWithUnit.TETTReason(TT.Reason.AUTOMATION),
                ValueWithUnit.Mgdl(targetMgdl),
                ValueWithUnit.Minute(durationInMinutes)
            )
        ).subscribe()
        return now
    }

    // Thin boolean-returning wrapper over startTempTargetIfNeededAt() above for every call site that
    // only cares whether a TT was actually started, not its exact timestamp.
    private fun startTempTargetIfNeeded(targetMgdl: Double, durationInMinutes: Int): Boolean =
        startTempTargetIfNeededAt(targetMgdl, durationInMinutes) != null

    /**
     * Mirrors ActionSendSMS. Also keeps the text for the CarePortal note that follows it (see addCarePortalNote).
     * [noteTag]: a note follows this SMS. Its time is taken now and added to the SMS as a tag ([NoteSmsTexts.tagged]), so a
     * full AAPS that receives the SMS can save the text for the same note (2026-11-09, per explicit request).
     */
    private fun sendSms(text: String, noteTag: Boolean = false): Boolean {
        val now = dateUtil.now()
        lastSmsText = text
        lastSmsAt = now
        lastSmsNoteTimestamp = if (noteTag) NoteTimestampAllocator.next(now) else 0L
        return smsCommunicator.sendNotificationToAllNumbers(if (noteTag) NoteSmsTexts.tagged(text, lastSmsNoteTimestamp) else text)
    }

    /** The last SMS text and its time. A note call written just after its SMS passes it on with `smsText = lastSmsText`. */
    private var lastSmsText: String? = null
    private var lastSmsAt = 0L
    /** The note time already sent in the last SMS's tag, 0 when none is waiting. The next note with [lastSmsText] uses it. */
    private var lastSmsNoteTimestamp = 0L

    // List 2 / 5.204: store this loop phone's Build.MODEL so only that device sends location SMS.
    // Client relays the TT here and never writes its own model. Blank = nobody sends.
    private fun applyLocationSmsThisPhoneToggle() {
        val model = Build.MODEL.orEmpty().trim()
        val designated = preferences.get(StringKey.AutomationLocationSmsDeviceModel).trim()
        val nowOn = designated.isEmpty() || !designated.equals(model, ignoreCase = true)
        preferences.put(StringKey.AutomationLocationSmsDeviceModel, if (nowOn) model else "")
        sendSms("Location SMS this phone ($model): ${if (nowOn) "ON" else "OFF"}", noteTag = true)
        addCarePortalNote(if (nowOn) "LocPhOn" else "LocPhOff", smsText = lastSmsText)
        aapsLogger.info(LTag.APS, "Location SMS this-phone toggle: ${if (nowOn) "ON" else "OFF"} model=$model")
        rxBus.send(EventRefreshOverview("Location SMS this-phone toggled", true))
    }

    // Sends directly to the numbers configured in the given per-automation StringKey (semicolon-separated,
    // same format as SmsAllowedNumbers), IN ADDITION TO the general broadcast sendSms() already sent —
    // e.g. so a caregiver who is excluded from routine automation SMS (SmsBroadcastExcludeNumbers)
    // still gets this specific targeted alert. No-op if the setting is empty. One StringKey per
    // automation that wants its own list (SmsBattAlertNumbers, SmsGentleHypoAlertNumbers, etc.).
    private fun sendSmsToNumbers(text: String, key: StringKey) {
        preferences.get(key).split(";")
            .map { it.replace("\\s+".toRegex(), "") }
            .filter { it.isNotEmpty() }
            .forEach { number -> smsCommunicator.sendSMS(Sms(number, text)) }
    }

    // Mirrors ActionCarePortalEvent for a plain note. Default duration is 5 min (not the 30 min the
    // original ported automations used) per explicit preference.
    // NoteTimestampAllocator.next() (not a bare dateUtil.now()) — insertPumpTherapyEventIfNewByTimestamp's
    // dedup check keys purely on (type, timestamp), not note text, so two different notes landing on the
    // same millisecond (very possible with ~20+ automations checked sequentially, synchronously, in the
    // same cycle) would otherwise silently drop whichever one loses the race, with no error anywhere.
    /**
     * DuraCap (2026-10-21, per explicit request). True when dura is the largest factor and above 1.2, BG is under 6.8 mmol,
     * BG has been flat for 15 minutes, COB is under 5 g and IOB is at least 1.0 U. Then the loop gives no SMB and no temp
     * basal above the profile basal (see `DetermineBasalAutoISF.duraFlatCapActive`).
     *
     * Checked against 9 Sep - 21 Oct Client data: 55 times, 2.5 U of SMB and 2.1 U of extra temp basal held back in six
     * weeks. Of the 11 times BG went over 9.0 in the next 3 hours, insulin was held back in only 3 (0.3-0.55 U each). On
     * 21 Oct it would have held back 0.4 U of SMB and 0.4 U of temp basal before the 3.5 low.
     * The dura IOB taper (from 1.5 U) did not act on 21 Oct because IOB peaked at 1.46 U.
     *
     * While walking (walkingNow, the walking test of activityFactor) the BG limit is 9.0 mmol instead of 6.8 (2026-10-24, per
     * explicit request). 24 Oct Live: at the start of a walk, dura about 1.9 at a flat 7.4-7.7 gave 1.1 U of SMB and a 1 U/h
     * temp in 15 minutes, then BG fell to 4.3.
     */
    private fun duraFlatCapApplies(bgMgdl: Double, iob: Double, cob: Double, now: Long): Boolean {
        val dura = autoIsfValues.duraIsf
        val others = maxOf(autoIsfValues.acceIsf, autoIsfValues.bgIsf, autoIsfValues.ppIsf)
        val bgLimit = if (walkingNow()) 162.2 /* 9.0 mmol */ else 122.5 /* 6.8 mmol */
        return dura > 1.2 && dura >= others &&
            bgMgdl < bgLimit &&
            cob < 5.0 &&
            iob >= 1.0 &&
            duraFlatSince > 0L && now - duraFlatSince >= T.mins(15).msecs()
    }

    /**
     * [smsText]: the full SMS text sent with this note (2026-11-09, per explicit request). It is kept on this phone only
     * ([NoteSmsTexts]) and shown under the code in Treatments > CarePortal. The note stays the short code. A text more than
     * [NOTE_SMS_PAIR_MS] old is not used, so an SMS from an earlier run can never be shown with this note.
     */
    private fun addCarePortalNote(note: String, durationInMinutes: Int = 1, smsText: String? = null) {
        val now = dateUtil.now()
        val paired = smsText != null && now - lastSmsAt <= NOTE_SMS_PAIR_MS
        // A tagged SMS already told other phones this note's time: use that time, once
        val noteTimestamp = if (paired && lastSmsNoteTimestamp > 0L) lastSmsNoteTimestamp else NoteTimestampAllocator.next(now)
        if (paired) lastSmsNoteTimestamp = 0L
        if (paired) NoteSmsTexts.save(preferences, noteTimestamp, note, smsText, now)
        saveCarePortalNote(note, noteTimestamp, durationInMinutes)
    }

    private fun saveCarePortalNote(note: String, noteTimestamp: Long, durationInMinutes: Int = 1) {
        val therapyEvent = TE(
            timestamp = noteTimestamp,
            type = TE.Type.NOTE,
            glucoseUnit = profileFunction.getUnits()
        ).apply {
            this.note = note
            this.duration = TimeUnit.MINUTES.toMillis(durationInMinutes.toLong())
        }
        disposable += persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = therapyEvent,
            action = Action.CAREPORTAL,
            source = Sources.Automation, // matches ActionCarePortalEvent, which your working automations use
            note = "AutoISF code-based note",
            listValues = listOf(ValueWithUnit.SimpleString(note))
        ).subscribe(
            { rxBus.send(EventRefreshOverview("AutoISF CarePortal note", true)) },
            { error -> aapsLogger.error(LTag.APS, "Failed to save AutoISF CarePortal note: $note", error) }
        )
    }

    // Documentary-only "calc" entry for a real Tier 3 UAM Boost SMB >= 1.0U (2026-10-04, per explicit
    // request). A BCR is just a plain DB row -- unlike a real Bolus/Carbs entry, nothing elsewhere
    // reads it back into dosing/IOB/COB math (confirmed: BolusWizard.kt itself already inserts
    // standalone BCR rows for 0U/cancelled/split-leftover doses with no matching new Bolus each time).
    // So this only ever inserts a BCR -- never a second Bolus or Carbs record -- the real Tier 3 SMB
    // already went through the normal loop delivery path moments earlier; a second dose/carb entry
    // here would double-count both IOB and COB.
    // "10g carbs" is a FIXED placeholder every time, regardless of the real SMB size -- per explicit
    // instruction, not a reverse-calculated equivalent. Same 1.0x/1.5x fat/protein ratios
    // WizardDialog.autoFillProteinFatFromCarbs() uses for its own non-"unreliable" default path.
    // 2026-10-16, per explicit request: full AAPS on the Virtual pump only (the call site checks it), and the fat/protein are
    // now really scheduled as a Warsaw FPU series (BolusWizard.scheduleFpuSeriesOnly), like a confirmed wizard: it cancels
    // doses still pending from an earlier wizard and a later wizard cancels it. The 10g carbs stay calculation-only.
    private fun insertUamTier3PseudoWizardEntry(smbDelivered: Double) {
        val profile = profileFunction.getProfile() ?: return
        val ic = profile.getIc()
        val pseudoCarbs = 10.0
        // 2026-10-18: the activity factor scales the FPU (0.5 while walking). With IOB high (0) no FPU series is scheduled.
        val activity = activityFactor()
        noteActivityFactor(activity, "ActivityFactorFpuNote")
        val pseudoFatG = (10 * activity).roundToInt()
        val pseudoProteinG = (15 * activity).roundToInt()
        // 2026-12-25, per explicit request: the calculation is made before the row, so the row can say how much insulin the
        // series adds instead of only naming the grams. doCalc() schedules nothing by itself - only scheduleFpuSeriesOnly()
        // below does - so moving it above the row changes no dose. The plan is read off this same wizard, the single source
        // of truth the confirm dialog and the saved wizard note already use.
        val fpuWizard = if (pseudoFatG > 0 || pseudoProteinG > 0) bolusWizardProvider.get().doCalc(
            profile = profile,
            profileName = profileFunction.getProfileName(),
            tempTarget = null,
            carbs = 0,
            cob = 0.0,
            bg = glucoseStatusProvider.glucoseStatusData?.glucose ?: 0.0,
            correction = 0.0,
            useBg = false,
            useCob = false,
            includeBolusIOB = false,
            includeBasalIOB = false,
            useSuperBolus = false,
            useTT = false,
            useTrend = false,
            useAlarm = false,
            notes = "UAM Tier3 pseudo-wizard FPU",
            protein = pseudoProteinG,
            fat = pseudoFatG
        ) else null
        val fpuPlanNote = fpuWizard?.warsawFpuPlan()?.let { plan ->
            val capped = if (plan.capped) " [CAPPED, full tier=${round(plan.fullTierInsulin, 2)}U/8h]" else ""
            " -> ${plan.numDoses} x ${round(plan.perDoseInsulin, 2)}U = ${round(plan.totalInsulin, 2)}U " +
                "over ${plan.durationMinutes}min (Warsaw FPU=${round(plan.fpu, 2)})$capped"
        } ?: ""
        val bcr = BCR(
            timestamp = dateUtil.now(),
            targetBGLow = profile.getTargetLowMgdl(),
            targetBGHigh = profile.getTargetHighMgdl(),
            isf = profile.getIsfMgdl("UamTier3PseudoWizard"),
            ic = ic,
            bolusIOB = 0.0,
            wasBolusIOBUsed = false,
            basalIOB = 0.0,
            wasBasalIOBUsed = false,
            glucoseValue = glucoseStatusProvider.glucoseStatusData?.glucose ?: 0.0,
            wasGlucoseUsed = true,
            glucoseDifference = 0.0,
            glucoseInsulin = 0.0,
            glucoseTrend = 0.0,
            wasTrendUsed = false,
            trendInsulin = 0.0,
            cob = 0.0,
            wasCOBUsed = false,
            cobInsulin = 0.0,
            carbs = pseudoCarbs,
            wereCarbsUsed = true,
            carbsInsulin = if (ic > 0.0) pseudoCarbs / ic else 0.0,
            otherCorrection = 0.0,
            wasSuperbolusUsed = false,
            superbolusInsulin = 0.0,
            wasTempTargetUsed = false,
            totalInsulin = smbDelivered,
            percentageCorrection = 100,
            profileName = profileFunction.getProfileName(),
            note = "UAM Tier3 pseudo-wizard: equiv ${pseudoCarbs.toInt()}g carbs (not entered), FPU fat=${pseudoFatG}g/protein=${pseudoProteinG}g$fpuPlanNote " +
                "scheduled as a Warsaw series -- real Tier3 SMB ${round(smbDelivered, 2)}U delivered via loop"
        )
        disposable += persistenceLayer.insertOrUpdateBolusCalculatorResult(bcr).subscribe(
            { },
            { error -> aapsLogger.error(LTag.APS, "Failed to save UamTier3 pseudo-wizard BCR", error) }
        )
        // The FPU series only: carbs 0, no BG, IOB, trend or COB, so there is no immediate dose. The calculation itself was
        // made above, for the row's own note; this is the step that actually schedules it.
        fpuWizard?.scheduleFpuSeriesOnly(firstDelayMinutes = UAM_BOOST_FPU_FIRST_DELAY_MIN)
    }

    private fun todOffsetCarePortalNote(value: Double): String {
        val roundedValue = round(value, 1).let { if (it == 0.0) 0.0 else it }
        val sign = if (roundedValue >= 0.0) "+" else ""
        return "T$sign$roundedValue"
    }

    private fun compactSettingNote(prefix: String, value: Double, decimals: Int, omitLeadingZero: Boolean = false): String {
        val formattedValue = String.format(Locale.US, "%.${decimals}f", value)
        var note = prefix + if (omitLeadingZero) formattedValue.removePrefix("0") else formattedValue
        while (note.length > 5 && note.endsWith("0") && note.contains(".")) note = note.dropLast(1)
        return note
    }



    // Mirrors ActionNotification's TherapyEvent handling exactly (confirmed on-device working:
    // shows on the BGL graph and in Treatments/Notes) — unlike addCarePortalNote()'s TE.Type.NOTE,
    // which does not render on the graph. TE.asAnnouncement() + Action.TREATMENT + the explicit
    // EventRefreshOverview send are all load-bearing; this isn't just insertPumpTherapyEventIfNewByTimestamp
    // with a different Type.
    private fun addGraphAnnouncement(note: String) {
        disposable += persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE.asAnnouncement(note),
            timestamp = dateUtil.now(),
            action = Action.TREATMENT,
            source = Sources.Automation,
            note = note,
            listValues = listOf()
        ).subscribe()
        rxBus.send(EventRefreshOverview("AutoISF"))
    }

    // Faithful port of ActionSettingsExport.doAction() — reuses the exact same password/encryption
    // infrastructure (ImportExportPrefs, ExportPasswordDataStore) rather than reimplementing any of
    // it, so the exported settings backup stays encrypted exactly as it would via the real action.
    // `label` matches what the original action's "text" field would have been, e.g. "NewPod".
    private fun exportSettingsFor(label: String) {
        var exportResultMessage: String
        var announceAlert = false
        val notification: NotificationUserMessage

        if (exportPasswordDataStore.exportPasswordStoreEnabled()) {
            if (!importExportPrefs.hasValidAapsDirectoryAccess()) {
                exportResultMessage = rh.gs(app.aaps.core.ui.R.string.export_result_message_local_access_lost)
                notification = NotificationUserMessage(exportResultMessage, Notification.URGENT)
                if (readyToRun("SettingsExportLocalAccessSms", 360)) {
                    sendSms(exportResultMessage)
                    markRun("SettingsExportLocalAccessSms")
                }
                announceAlert = true
            } else {
                val (password, isExpired, isAboutToExpire) = exportPasswordDataStore.getPasswordFromDataStore(context)
                if (password.isNotEmpty() && !isExpired) {
                    exportResultMessage = if (isAboutToExpire) {
                        rh.gs(app.aaps.core.ui.R.string.export_result_message_about_to_expire)
                    } else {
                        rh.gs(app.aaps.core.ui.R.string.export_result_message_exported)
                    }
                    var localNotification = NotificationUserMessage(exportResultMessage, if (isAboutToExpire) Notification.LOW else Notification.INFO)
                    if (!importExportPrefs.exportSharedPreferencesNonInteractive(context, password)) {
                        val localAccessLost = !importExportPrefs.hasValidAapsDirectoryAccess()
                        exportResultMessage = rh.gs(
                            if (localAccessLost) app.aaps.core.ui.R.string.export_result_message_local_access_lost
                            else app.aaps.core.ui.R.string.export_result_message_failed
                        )
                        localNotification = NotificationUserMessage(exportResultMessage, Notification.URGENT)
                        if (localAccessLost && readyToRun("SettingsExportLocalAccessSms", 360)) {
                            sendSms(exportResultMessage)
                            markRun("SettingsExportLocalAccessSms")
                        }
                        announceAlert = true
                    }
                    notification = localNotification
                } else {
                    // "No stored password" unless a stored one had really expired (2026-11-18, per explicit request: Virtual said
                    // "password expired" on 18 Nov with the 10-year window, when nothing was stored at all)
                    exportResultMessage = rh.gs(
                        if (exportPasswordDataStore.lastReadFoundExpired()) app.aaps.core.ui.R.string.export_result_message_expired
                        else app.aaps.core.ui.R.string.export_result_message_no_password
                    )
                    notification = NotificationUserMessage(exportResultMessage, Notification.URGENT)
                    exportPasswordDataStore.clearPasswordDataStore(context)
                    announceAlert = true
                }
            }
        } else {
            exportResultMessage = rh.gs(app.aaps.core.ui.R.string.export_result_message_disabled)
            notification = NotificationUserMessage(exportResultMessage, Notification.URGENT)
        }
        rxBus.send(EventNewNotification(notification))

        val error = "$label: $exportResultMessage"
        disposable += persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE.asSettingsExport(error = error),
            timestamp = dateUtil.now(),
            action = Action.EXPORT_SETTINGS,
            source = Sources.Automation,
            note = exportResultMessage,
            listValues = listOf()
        ).subscribe()

        if (announceAlert && preferences.get(BooleanKey.NsClientCreateAnnouncementsFromErrors) && config.APS) {
            val alert = "${rh.gs(app.aaps.core.ui.R.string.export_alert)}($label): $exportResultMessage"
            disposable += persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
                therapyEvent = TE.asAnnouncement(error = alert),
                timestamp = dateUtil.now(),
                action = Action.EXPORT_SETTINGS,
                source = Sources.Automation,
                note = exportResultMessage,
                listValues = listOf()
            ).subscribe()
        }

        rxBus.send(EventRefreshOverview("ExportSettingsPodActivation"))
    }

    // Mirrors TriggerAutomationState: exact string equality (state values are names, not numbers),
    // gated the same way -- false when states are disabled. Not affected by the fuzzy-equals tolerance
    // noted below, since that only applies to Double comparisons.
    private fun checkAutomationState(stateName: String, stateValue: String): Boolean {
        if (!preferences.get(BooleanKey.AutomationStatesEnabled)) return false
        return automationStateService.inState(stateName, stateValue)
    }

    private fun useLiveMjStateOnVirtual() =
        preferences.get(BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual) && activePlugin.activePump is VirtualPump

    private fun useLiveBatteryOnVirtual() =
        preferences.get(BooleanKey.ApsAutoIsfUseLiveBatteryOnVirtual) && activePlugin.activePump is VirtualPump && !config.AAPSCLIENT

    private fun useLiveSteroidEventsOnVirtual() =
        preferences.get(BooleanKey.ApsAutoIsfUseLiveSteroidEventsOnVirtual) && activePlugin.activePump is VirtualPump

    /**
     * 2026-12-04, per explicit request: while MJ is "MJ active", "MJ2" or "MJ3", Standard tier A uses the Low tier C profile. When MJ
     * leaves those states (or the automation states are switched off), Standard tier A goes back to what it was before, also
     * when it was empty (then it falls back to the Standard role again). Only the role changes: the tier B and C profiles are
     * not remade. Runs at the start of each loop run, before anything reads Standard tier A.
     */
    /** True while MJ is "MJ active", "MJ2" or "MJ3". */
    private fun mjTierLimitOn(): Boolean =
        checkAutomationState("MJ", "MJ active") || checkAutomationState("MJ", "MJ2") || checkAutomationState("MJ", "MJ3")

    /** The letter of [name]: 0 = A, 1 = B, 2 = C, on the Standard ladder first, then the Low ladder. -1 when on neither. */
    private fun tierIndexOf(name: String): Int {
        val standard = ladderIndexOf(name.trim(), standardRoleLadder)
        return if (standard >= 0) standard else ladderIndexOf(name.trim(), lowRoleLadder)
    }

    /**
     * 2026-12-04, per explicit request: while MJ is on (see [mjTierLimitOn]) no switch goes up to a tier B or C profile, Standard or
     * Low. A step down, or a switch at the same letter as the running profile, is still allowed.
     */
    private fun mjBlocksTierUp(name: String): Boolean {
        if (!mjTierLimitOn()) return false
        val target = tierIndexOf(name)
        if (target < 1) return false
        return target > tierIndexOf(profileFunction.getOriginalProfileName())
    }

    private fun applyMjStandardTierA() {
        val mjOn = mjTierLimitOn()
        val tierA = preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName).trim()
        val lowC = resolveTieredProfileName(StringKey.ApsAutoIsfLowTierCProfileName, StringKey.ApsAutoIsfLowProfileName).trim()
        val saved = preferences.get(StringNonKey.ApsAutoIsfStandardTierAOwnName)
        if (mjOn) {
            if (lowC.isEmpty() || tierA == lowC) return
            preferences.put(StringNonKey.ApsAutoIsfStandardTierAOwnName, "=$tierA")
            preferences.put(StringKey.ApsAutoIsfStandardTierAProfileName, lowC)
            aapsLogger.info(LTag.APS, "MJ: Standard tier A set to the Low tier C profile '$lowC' (was '$tierA')")
        } else if (saved.startsWith("=")) {
            // Only if MJ's choice is still there: a profile picked meanwhile stays
            if (tierA == lowC) {
                val own = saved.removePrefix("=")
                preferences.put(StringKey.ApsAutoIsfStandardTierAProfileName, own)
                aapsLogger.info(LTag.APS, "MJ ended: Standard tier A back to '$own'")
            }
            preferences.put(StringNonKey.ApsAutoIsfStandardTierAOwnName, "")
        }
    }

    // True only when MJ is literally the "MJ active" state — the state right after the native button
    // press, before the timed native automations advance it to MJ2/MJ3. Deliberately narrower than
    // "any non-NOMJremains value": MJ2/MJ3 do NOT block here, only "MJ active" does.
    private fun mjActive(): Boolean = checkAutomationState("MJ", "MJ active")

    // Not yet called anywhere; ready for later conditions. Mirrors ActionSetAutomationState: no-ops (rather
    // than throwing) when states are disabled or stateValue isn't a valid value for stateName — setState()
    // itself throws IllegalStateException for an unknown stateName/stateValue, same as the automation action.
    private fun setAutomationState(stateName: String, stateValue: String): Boolean {
        if (!preferences.get(BooleanKey.AutomationStatesEnabled)) return false
        // 2026-09-14: this function's own doc comment above has always claimed it "no-ops (rather
        // than throwing)" when stateValue isn't a valid value for stateName -- it never actually did
        // that. Also corrected the same day: AutomationStateService.setState() actually validates via
        // Kotlin require(...), which throws IllegalArgumentException, NOT IllegalStateException --
        // every doc comment and the first pass of this very fix assumed the wrong type, which would
        // have caught nothing. Real consequence of an uncaught throw: handleDirectMjUserAction's START
        // branch and handleDirectSteroidUserAction's START_110 branch both call this MID-sequence, with
        // SMS/notification/profile-switch effects on either side of it -- a throw here silently aborts
        // everything after it (the exception is only caught far up, at the rxBus subscription's
        // onError, which just logs "... button failed" with no user-visible sign anything went wrong).
        // Catching both exception types here, at the one shared choke point, protects every
        // setAutomationState() call in this file at once rather than needing each of the ~15+ call
        // sites individually wrapped.
        return try {
            automationStateService.setState(stateName, stateValue)
            true
        } catch (e: IllegalArgumentException) {
            aapsLogger.error(LTag.APS, "setAutomationState(\"$stateName\", \"$stateValue\") failed -- value not declared for this state?", e)
            false
        } catch (e: IllegalStateException) {
            aapsLogger.error(LTag.APS, "setAutomationState(\"$stateName\", \"$stateValue\") failed -- value not declared for this state?", e)
            false
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Self-healing Automation State registration (added 2026-08-19). AutomationStateService.setState()
    // throws IllegalStateException for a stateName/stateValue that hasn't been pre-declared on the
    // in-app "States" tab (AutomationStateValuesDialog -> setStateValues()) -- previously the ONLY way
    // to declare one. On a fresh install/device, or after a settings import (which force-disables
    // AutomationStatesEnabled and leaves state VALUE declarations exactly as imported -- see
    // AutoISF-Idiosyncrasies-Manual.docx §3), any coded automation that calls setAutomationState()
    // for a state/value nobody has manually typed into that tab yet will throw. "query_got_up"/"query_it"
    // (below) already does this unconditionally with no hasStateValues() guard, so this was a real,
    // live crash risk, not a hypothetical.
    //
    // ensureStateDeclared() is purely additive and idempotent, in two layers: for a totally undeclared
    // state it registers the full required value list; for an ALREADY-declared state (2026-09-16) it
    // tops up any individual values this file now needs but that state's list doesn't have yet, leaving
    // every existing value in its existing order untouched. Neither layer can clobber a value list a
    // user has customized on the States tab: setStateValues() itself would silently clear the current
    // active value if it isn't in the new list being set (see AutomationStateService.kt) -- the
    // undeclared-state case can't trigger that (nothing is active yet), and the top-up case can't either,
    // since it only ever appends, so anything already active stays present in the combined list.
    // Deliberately NOT gated on BooleanKey.AutomationStatesEnabled: declaring values is harmless (and
    // arguably desirable) even while the feature is toggled off, so everything a user needs is already
    // in place the moment they re-enable it after an import.
    //
    // REQUIRED_AUTOMATION_STATES is every {stateName -> value} pair this file's own coded automations
    // are seen reading (checkAutomationState/inState) or writing (setAutomationState/setState) as of
    // this commit -- extracted the same way CodedAutomationNames.KEYS documents its own extraction:
    //   grep -oE '(check|set)AutomationState\("[^"]+", *"[^"]+"\)' OpenAPSAutoISFPlugin.kt
    // Must be kept in sync by hand the same way that registry is, whenever a new state/value pair is
    // introduced.
    //
    // defaultValue (added 2026-08-19, closing a real gap found the same day): declaring a state's
    // VALUE LIST is not enough on its own for checkAutomationState()/inState() gates to ever read true
    // for it -- AutomationStateService only assigns a CURRENT value the first time something calls
    // setState() for that name, whether via the in-app dialog's OK button (which sets the first list
    // entry as current for a brand-new state) or a coded action. Left null wherever this file never
    // observed a coded writer/an unambiguous "neutral" reading for that state -- guessing wrong here
    // would assert a specific real-world condition (e.g. "a low just happened") that may not be true,
    // which is worse than just leaving it undeclared until something legitimately sets it:
    //   - "Sleeping" has no coded setState() call anywhere in this file -- something else (native
    //     automation, external integration) owns writing it; not this bootstrap's place to guess.
    //
    // 2026-08-22 cleanup: four entries removed from this map entirely, not just left declare-only,
    // after an audit found they had no live readers (or, for MJstate, no live writers either) anywhere
    // in this file or the rest of the codebase:
    //   - "MJstate" (values MJon/MJoff) -- every setState call for it was already commented out; "MJ"
    //     (NOMJremains/MJ active/MJ2/MJ3/...) is the real, actually-used state. Looks like an earlier,
    //     abandoned naming attempt that was never fully removed.
    //   - "BGLstate" (value BGLlastLOW) -- write-only one-way latch (set in GentleHypoRisk/AlarmHypo1/
    //     AlarmHypo2, cleared nowhere), and its one remaining reader was already swapped to the properly
    //     maintained LowBG=50recent flag (see that call site's own comment). Removing the writes too
    //     makes this now genuinely inert rather than just functionally dead.
    //   - "query_got_up" (value query_it) -- a one-shot signal written when Sleeping=True and no recent
    //     steps, but never read back by anything, here or elsewhere. Sleeping itself is still live (it
    //     gates the Activity Monitor's inactivity detection) and remains declared below.
    //   - "Steps" (values StepsLow/StepsHigh) -- unlike the other three, this one wasn't dead: it was the
    //     TOD-offset auto-clear block's only external dependency. Removed because its supposed writer (a
    //     native Automation-tab action) turned out to always be suppressed by the coded-automation
    //     title-matching mechanism in AutomationPlugin.kt (every native automation on the device in
    //     question duplicated a coded one), so nothing was ever actually keeping it live -- reading it
    //     could only ever see a frozen, stale value. The read site now computes StepsLow/StepsHigh
    //     directly from step counts instead of depending on any external state; see that call site's own
    //     comment for the exact thresholds and reasoning.
    private data class RequiredAutomationState(val values: List<String>, val defaultValue: String? = null)

    private val REQUIRED_AUTOMATION_STATES: Map<String, RequiredAutomationState> = mapOf(
        "MJ" to RequiredAutomationState(listOf("NOMJremains", "MJ active", "MJ2", "MJ3", "MJ4", "MJ5", "MJ6"), defaultValue = "NOMJremains"),
        "Steroids" to RequiredAutomationState(listOf("Steroids Off", "SteroidsON"), defaultValue = "Steroids Off"),
        "LowBG" to RequiredAutomationState(listOf("50recent", "NO50rec"), defaultValue = "NO50rec"),
        // Added 2026-08-28: LowBG=50recent is written by six different places (both Alarm hypo tiers,
        // GentleHypoRisk's own prepare50 predecessor, SkittlesHypoRisk, 50SetRecent -- which fires on
        // plain profile_percentage==50 with no hypo signal at all -- and one fall-detection block), so
        // it cannot distinguish "a genuine Alarm-tier hypo warning fired" from "some other 50%-adjacent
        // protective mechanism ran." MoreMJ needs specifically the former (explicit request: only
        // AlarmHypo1/AlarmHypo2 should be able to trigger MJ3 reinstatement, not GentleHypoRisk or any
        // other 50%-profile path). This is a SEPARATE state, not a new LowBG value -- LowBG=50recent
        // keeps its existing meaning and every existing reader unchanged; AlarmHypo1/2 now additionally
        // write this alongside their existing LowBG write, and only this one is exclusive to them.
        "AlarmHypo" to RequiredAutomationState(listOf("AlarmRecent", "NoAlarmRecent"), defaultValue = "NoAlarmRecent"),
        // "HnAM" added 2026-09-16 for the re-enabled HighNight00AM/OffHighProf tightened-exit pair (see
        // those blocks' own doc comments). Named after HighNight00AM's own careportal/SMS code, not
        // "TierB" or similar -- this automation only toggles Standard-vs-Low at the CURRENT shared tier
        // (switchToStandardAtSharedTier), it does not step the tier ladder itself.
        // "Batt1%" removed 2026-09-16 in the same cleanup pattern as the 2026-08-22 audit above: the
        // battery-safety-profile guard now keys on the profile name itself (see its own comment, "This
        // replaced the old guard which required checkAutomationState(\"Profile\",\"Batt1%\") -- a flag
        // Battery1pc never set, so recovery never fired"), so nothing reads or writes this value anymore.
        "Profile" to RequiredAutomationState(listOf("PP130", "C100", "AllOK", "Bolus", "HnAM"), defaultValue = "AllOK"),
        "Sleeping" to RequiredAutomationState(listOf("True"))
    )

    private fun ensureStateDeclared(stateName: String, required: RequiredAutomationState) {
        if (!automationStateService.hasStateValues(stateName)) {
            automationStateService.setStateValues(stateName, required.values)
            aapsLogger.info(LTag.APS, "Automation state \"$stateName\" was undeclared -- auto-registered with values ${required.values}")
        } else {
            // 2026-09-16: top up an ALREADY-declared state with any values this file now needs that
            // aren't in its list yet (e.g. adding "HnAM" to "Profile" for the re-enabled HighNight00AM/
            // OffHighProf pair) -- previously this only handled the totally-undeclared case, so any
            // addition to an existing state's value list needed a manual edit on the in-app States tab.
            // Safe to do unconditionally: AutomationStateService.setStateValues() only clears the
            // CURRENT active value if it's missing from the new list being set (see its own
            // implementation) -- appending onto the existing list can never do that, since anything
            // already active stays present in the combined list. Existing values are kept in their
            // existing order; new ones are appended, never reordered or removed.
            val existing = automationStateService.getStateValues(stateName)
            val missing = required.values.filter { it !in existing }
            if (missing.isNotEmpty()) {
                automationStateService.setStateValues(stateName, existing + missing)
                aapsLogger.info(LTag.APS, "Automation state \"$stateName\" was missing values $missing -- added, existing list otherwise unchanged")
            }
        }
        val default = required.defaultValue
        // getStateValues() re-check (not just required.values) on purpose: if this state already existed
        // with a user-customized list that doesn't happen to contain our hardcoded default, setState()
        // would throw -- skip rather than guess at a substitute.
        if (default != null &&
            automationStateService.getState(stateName).isEmpty() &&
            automationStateService.getStateValues(stateName).contains(default)
        ) {
            automationStateService.setState(stateName, default)
            aapsLogger.info(LTag.APS, "Automation state \"$stateName\" had no current value -- defaulted to \"$default\"")
        }
    }

    private fun ensureRequiredAutomationStatesDeclared() {
        REQUIRED_AUTOMATION_STATES.forEach { (stateName, required) -> ensureStateDeclared(stateName, required) }
    }

    // Ready for later conditions that could otherwise re-fire every loop cycle (down to 1-minute cycles)
    // instead of a minimum interval. Mirrors AutomationEventObject's own repeatInterval/lastRun throttle.
    // `key` should be unique per ported condition (e.g. its old automation title).
    private val lastRunTimestamps = mutableMapOf<String, Long>()

    private fun directTtCodeForRunKey(key: String): Double? = when (key) {
        "SmbDeliveryDownTT" -> 5.002
        "SmbDeliveryUpTT" -> 5.004
        "SensorAgeToggleTT" -> 5.006
        "BoostToggleTT" -> 5.008
        "PpWeightDownTT" -> 5.012
        "PpWeightUpTT" -> 5.014
        "AcceWeightDownTT" -> 5.016
        "AcceWeightUpTT" -> 5.018
        "DuraWeightDownTT" -> 5.022
        "DuraWeightUpTT" -> 5.024
        "LibreSlopeDownTT" -> 5.026
        "LibreSlopeUpTT" -> 5.028
        "LibreOffsetDownTT" -> 5.032
        "LibreOffsetUpTT" -> 5.034
        "SmbOffsetDownTT" -> 5.036
        "SmbOffsetUpTT" -> 5.038
        "CleanGraphTT" -> 5.042
        "CleanGraphNoTextTT" -> 5.244
        "GraphResetTT" -> 5.246
        "WizardPctDownTT" -> 5.046
        "WizardPctUpTT" -> 5.048
        "MildBoostDownTT" -> 5.052
        "MildBoostUpTT" -> 5.054
        "PpWeightHighDownTT" -> 5.056
        "PpWeightHighUpTT" -> 5.058
        "AcceWeightHighDownTT" -> 5.062
        "AcceWeightHighUpTT" -> 5.064
        "HigherIsfRangeWeightDownTT" -> 5.068
        "HigherIsfRangeWeightUpTT" -> 5.070
        "PeakInsulinTimeDownTT" -> 5.074
        "PeakInsulinTimeUpTT" -> 5.076
        "AutoIsfMaxLowDownTT" -> 5.080
        "AutoIsfMaxLowUpTT" -> 5.082
        "AutoIsfMaxNormalDownTT" -> 5.086
        "AutoIsfMaxNormalUpTT" -> 5.088
        "TodOffset0002DownTT" -> 5.092
        "TodOffset0002UpTT" -> 5.094
        "TodOffset0204DownTT" -> 5.098
        "TodOffset0204UpTT" -> 5.100
        "TodOffset0406DownTT" -> 5.104
        "TodOffset0406UpTT" -> 5.106
        "TodOffset0609DownTT" -> 5.110
        "TodOffset0609UpTT" -> 5.112
        "TodOffset0912DownTT" -> 5.116
        "TodOffset0912UpTT" -> 5.118
        "TodOffset1218DownTT" -> 5.122
        "TodOffset1218UpTT" -> 5.124
        "TodOffset1822DownTT" -> 5.128
        "TodOffset1822UpTT" -> 5.130
        "TodOffset2200DownTT" -> 5.134
        "TodOffset2200UpTT" -> 5.136
        "Graph2ToggleTT" -> 5.138
        "CloudLogsUploadTT" -> 5.140
        "Graph5ToggleTT" -> 5.142
        "MjStateNoMjTT" -> 5.144
        "MjStateMj3TT" -> 5.146
        "LibreUkf1ToggleTT" -> 5.152
        // 5.154 (LibreUkf2ToggleTT) freed up 2026-08-15 -- UKFset2 toggling moved to list2's
        // "Graph: UKF2" entry (GraphToggleEntry.syncedLiveKey in OverviewFragment.kt), which wrote
        // FslUseUkfLibreSpecialSmoothing directly rather than via a TT code. That syncedLiveKey write
        // was itself removed 2026-08-16 (UKF3426 branch, see OverviewFragment.kt's own updated doc
        // comment) -- FslUseUkfLibreSpecialSmoothing currently has no toggle path anywhere in this file
        // or OverviewFragment.kt; 5.154 remains free if a plain toggle needs restoring.
        "ProfileStandardTT" -> 5.148
        "ProfileLowTT" -> 5.150
        "SensorAgeCodeToggleTT" -> 5.156
        "AnyDeskRestartActionTT" -> 5.178
        "MjKotlinButtonsToggleTT" -> 5.164
        "SteroidKotlinButtonToggleTT" -> 5.166
        "BoostScaleDownTT" -> 5.182
        "BoostScaleUpTT" -> 5.184
        "BoostMaxDownTT" -> 5.186
        "BoostMaxUpTT" -> 5.188
        "BoostIobMaxDownTT" -> 5.190
        "BoostIobMaxUpTT" -> 5.192
        "Tier3BoostToggleTT" -> 5.194
        "ProfileBatchAutoToggleTT" -> 5.210
        "ProfileBatchRevertToggleTT" -> 5.212
        "ProfileBatchRevertCToggleTT" -> 5.214
        "ProfileBatchSetATT" -> 5.216
        "ProfileBatchSetBTT" -> 5.218
        "ProfileBatchSetCTT" -> 5.220
        "Ukf1DosingToggleTT" -> 5.196
        "LocationSmsToggleTT" -> 5.198
        "LocationSmsThisPhoneTT" -> 5.204
        "ShizukuApkInstallTT" -> 5.200
        "StageAaps333NewestTT" -> 5.202
        "FastRiseToggleTT" -> 5.226
        "LowReboundGuardToggleTT" -> 5.228
        "T3UnrestrictedToggleTT" -> 5.230
        "InsulinTotalsToggleTT" -> 5.232
        "Hp1OverrideToggleTT" -> 5.254
        "LiveMjStateToggleTT" -> 5.236
        "CodedAutomationsToggleTT" -> 5.248
        else -> null
    }

    private fun readyToRun(key: String, minIntervalMinutes: Int): Boolean =
        directTtCodeForRunKey(key)?.let { expected ->
            pendingDirectTtCode?.let { kotlin.math.abs(it - expected) <= 0.0000001 }
        } == true ||
            (lastRunTimestamps[key] ?: 0L) <= dateUtil.now() - T.mins(minIntervalMinutes.toLong()).msecs()

    /** Readings of the last 35 min (a dip needs the fall before it and 10 min after), oldest first: time, BG and raw, mg/dL */
    private fun recentRawLibre(): List<Triple<Long, Double, Double>> {
        val now = dateUtil.now()
        return persistenceLayer.getBgReadingsDataFromTimeToTime(now - T.mins(35).msecs(), now, ascending = true)
            .filter { it.noise != null && it.noise!! > 10.0 }
            .map { Triple(it.timestamp, it.value, it.noise!!) }
    }

    /**
     * True in the [minutes] after the Shower12 automation fired (2026-12-17, per explicit request). Shower steam and warm skin
     * make the sensor read a rise that is not real, so a rule that lowers the target on a rise must not act on it. The SMB cap
     * in DetermineBasalAutoISF uses 15 minutes and the raw-spike window 2 hours; the callers here pass their own.
     * Shower12's time is kept only while the app runs, so after a restart this is false and the rules behave as before.
     */
    /**
     * The home UTC offset (2026-12-17, per explicit request): the one most glucose readings of the last
     * [HOME_ZONE_WINDOW_DAYS] days carry. Worked out again at most every [HOME_ZONE_REFRESH_HOURS] hours, because reading
     * 6 months of values is not cheap, and kept in a preference so a restart does not lose it. Null until there are records.
     */
    private fun homeUtcOffsetMs(): Long? {
        val now = dateUtil.now()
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
    private fun inHomeZoneNow(): Boolean {
        val zone = AppTimeZone.timeZone()
        val now = dateUtil.now()
        val ahead = now + T.days(HOME_ZONE_SAMPLE_AHEAD_DAYS).msecs()
        return inHomeZone(listOf(now, ahead).map { zone.getOffset(it).toLong() }, homeUtcOffsetMs())
    }

    private fun afterShower(minutes: Long): Boolean {
        val showerAt = lastRunTimestamps["Shower12"] ?: 0L
        return showerAt != 0L && dateUtil.now() - showerAt in 0L..T.mins(minutes).msecs()
    }

    /**
     * Remembers a new raw spike or dip in [readings] and says whether the 6 h raw-spike window is open. A spike in the 2 h after Shower12
     * (shower steam on the sensor, 05:30-08:30) does not count. Shower12's time is kept only while the app runs.
     */
    private fun updateRawSpikeWindow(readings: List<Triple<Long, Double, Double>>): Boolean {
        findRawSpike(readings.map { it.first to it.third })?.let { spike ->
            val showerAt = lastRunTimestamps["Shower12"] ?: 0L
            val afterShower = showerAt != 0L && spike.peakAt - showerAt in 0L..T.hours(2).msecs()
            if (!afterShower && spike.peakAt > preferences.get(LongNonKey.ApsAutoIsfRawSpikeAt)) {
                preferences.put(LongNonKey.ApsAutoIsfRawSpikeAt, spike.peakAt)
                addCarePortalNote("SaSpike +${round(spike.jumpMgdl / 18.016, 2)}/${round(spike.fallMgdl / 18.016, 2)}")
            }
        }
        // A dip only opens the sensor-age slope tier (rawDipWindowOpen), never the acce cap this returns
        findRawDip(readings)?.let { dip ->
            val showerAt = lastRunTimestamps["Shower12"] ?: 0L
            val afterShower = showerAt != 0L && dip.bottomAt - showerAt in 0L..T.hours(2).msecs()
            val minuteOfDay = AppTimeZone.calendar().apply { timeInMillis = dip.bottomAt }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
            if (!afterShower && !inCompressionHours(minuteOfDay) && dip.bottomAt > preferences.get(LongNonKey.ApsAutoIsfRawDipAt)) {
                preferences.put(LongNonKey.ApsAutoIsfRawDipAt, dip.bottomAt)
                addCarePortalNote("SaDip -${round(dip.dropMgdl / 18.016, 2)} (${round(dip.underBgMgdl / 18.016, 2)} under BG)")
            }
        }
        return rawSpikeWindowOpen()
    }

    private fun rawDipWindowOpen(): Boolean {
        val lastDip = preferences.get(LongNonKey.ApsAutoIsfRawDipAt)
        return lastDip != 0L && dateUtil.now() - lastDip < T.hours(RAW_SPIKE_WINDOW_HOURS).msecs()
    }

    private fun rawSpikeWindowOpen(): Boolean {
        val lastSpike = preferences.get(LongNonKey.ApsAutoIsfRawSpikeAt)
        return lastSpike != 0L && dateUtil.now() - lastSpike < T.hours(RAW_SPIKE_WINDOW_HOURS).msecs()
    }

    private fun markRun(key: String) {
        if (directTtCodeMatchActive) {
            pendingDirectTtCode = null
            directTtCodeMatchActive = false
            rxBus.send(EventRefreshOverview("AutoISF direct settings control", true))
            return
        }
        lastRunTimestamps[key] = dateUtil.now()
    }

    // Keep these non-inline: the JVM limits each method to 65535 bytes of bytecode.
    private fun applyRemoteWeightAndOffsetActions(glucoseStatus: GlucoseStatus) {
        // --- SmbDeliveryDownTT: manually setting a TT of 5.02 mmol is used as a remote -0.01 nudge on
        // both SMB delivery settings (ApsAutoIsfSmbDeliveryBaseline, ApsAutoIsfMildBoostRatio) — not a
        // real target. Clamped to each key's own min (0.1 for both). Same activeTtNear()/cancel/notify
        // pattern as SensorAgeToggleTT/BoostToggleTT above. Tight 0.001mmol tolerance (not the usual
        // 0.02) — 5.02 and 5.04 (SmbDeliveryUpTT) are only 0.02mmol apart, so 0.02 tolerance would make
        // their windows overlap each other (and creep into 5.0's own "own boost TT" territory).
        if (readyToRun("SmbDeliveryDownTT", 2) && activeTtNear(5.002, 0.0001)) {
            val newBaseline = (preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline) - 0.01).coerceAtLeast(0.1)
            val newMildBoost = (preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio) - 0.01).coerceAtLeast(0.1)
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryBaseline, newBaseline)
            preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, newMildBoost)
            cancelCurrentTempTarget()
            sendSms("SmbDeliveryDown: baseline=${round(newBaseline, 2)} mildBoost=${round(newMildBoost, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("SB", newBaseline, 2, omitLeadingZero = true), smsText = lastSmsText)
            addCarePortalNote(compactSettingNote("SM", newMildBoost, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("SmbDeliveryDownTT")
        }

        // --- SmbDeliveryUpTT: manually setting a TT of 5.04 mmol is used as a remote +0.01 nudge on
        // both SMB delivery settings, clamped to each key's own max -- 0.5 for ApsAutoIsfSmbDeliveryBaseline,
        // 1.0 for ApsAutoIsfMildBoostRatio (widened 2026-08-29, see DoubleKey.kt; this combined block's own
        // ±0.01 step is untouched, unlike the dedicated MildBoostDownTT/UpTT pair below which now steps by
        // 0.25). Same pattern and same tight 0.001mmol tolerance as SmbDeliveryDownTT above.
        if (readyToRun("SmbDeliveryUpTT", 2) && activeTtNear(5.004, 0.0001)) {
            val newBaseline = (preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline) + 0.01).coerceAtMost(0.5)
            val newMildBoost = (preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio) + 0.01).coerceAtMost(1.0)
            preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryBaseline, newBaseline)
            preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, newMildBoost)
            cancelCurrentTempTarget()
            sendSms("SmbDeliveryUp: baseline=${round(newBaseline, 2)} mildBoost=${round(newMildBoost, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("SB", newBaseline, 2, omitLeadingZero = true), smsText = lastSmsText)
            addCarePortalNote(compactSettingNote("SM", newMildBoost, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("SmbDeliveryUpTT")
        }

        // --- PpWeightDownTT: manually setting a TT of 5.12 mmol is used as a remote -0.01 nudge on
        // ApsAutoIsfPpWeightNormal (ppISFwt_orig), clamped to its own min (0.0) — not a real target.
        // Same pattern/tight 0.001mmol tolerance as the SmbDelivery*/SensorAge/Boost toggle TTs above.
        if (readyToRun("PpWeightDownTT", 2) && activeTtNear(5.012, 0.0001)) {
            val currentPp = preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal)
            val currentLive = preferences.get(DoubleKey.ApsAutoIsfPpWeight)
            val newPp = (currentPp - 0.01).coerceAtLeast(0.0)
            preferences.put(DoubleKey.ApsAutoIsfPpWeightNormal, newPp)
            // If the live weight currently equals its own baseline (nothing has it diverged away right
            // now), nudge both together so the change is felt immediately — otherwise only the baseline
            // moves, leaving whatever's currently overriding it undisturbed until it next restores.
            if (fuzzyEquals(currentLive, currentPp)) preferences.put(DoubleKey.ApsAutoIsfPpWeight, (currentLive - 0.01).coerceAtLeast(0.0))
            cancelCurrentTempTarget()
            sendSms("PpWeightDown: ppISFwt_orig=${round(newPp, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("PP", newPp, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("PpWeightDownTT")
        }

        // --- PpWeightUpTT: manually setting a TT of 5.14 mmol is used as a remote +0.01 nudge on
        // ApsAutoIsfPpWeightNormal, clamped to its own max (0.15). Same pattern as PpWeightDownTT above.
        if (readyToRun("PpWeightUpTT", 2) && activeTtNear(5.014, 0.0001)) {
            val currentPp = preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal)
            val currentLive = preferences.get(DoubleKey.ApsAutoIsfPpWeight)
            val newPp = (currentPp + 0.01).coerceAtMost(0.15)
            preferences.put(DoubleKey.ApsAutoIsfPpWeightNormal, newPp)
            if (fuzzyEquals(currentLive, currentPp)) preferences.put(DoubleKey.ApsAutoIsfPpWeight, (currentLive + 0.01).coerceAtMost(0.15))
            cancelCurrentTempTarget()
            sendSms("PpWeightUp: ppISFwt_orig=${round(newPp, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("PP", newPp, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("PpWeightUpTT")
        }

        // --- PpWeightHighDownTT: manually setting a TT of 5.056 mmol is used as a remote -0.01 nudge on
        // ApsAutoIsfPpWeightHigh (ppISFwt_high — the boosted value the 7 fast-rise automations set,
        // previously a hardcoded 0.15 literal in each), clamped to its own min (0.0) — not a real target.
        // Same pattern/tight 0.0001mmol tolerance as the other settings-nudge TTs above. No dual-update:
        // unlike PpWeightNormal/PpWeight, this only ever gets written into the live weight transiently
        // when a boost automation actually fires, not continuously.
        if (readyToRun("PpWeightHighDownTT", 2) && activeTtNear(5.056, 0.0001)) {
            val currentPpHigh = preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh)
            val newPpHigh = (currentPpHigh - 0.01).coerceAtLeast(0.0)
            preferences.put(DoubleKey.ApsAutoIsfPpWeightHigh, newPpHigh)
            cancelCurrentTempTarget()
            sendSms("PpWeightHighDown: ppISFwt_high=${round(newPpHigh, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("PH", newPpHigh, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("PpWeightHighDownTT")
        }

        // --- PpWeightHighUpTT: manually setting a TT of 5.058 mmol is used as a remote +0.01 nudge on
        // ApsAutoIsfPpWeightHigh, clamped to its own max (0.15). Same pattern as PpWeightHighDownTT above.
        if (readyToRun("PpWeightHighUpTT", 2) && activeTtNear(5.058, 0.0001)) {
            val currentPpHigh = preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh)
            val newPpHigh = (currentPpHigh + 0.01).coerceAtMost(0.15)
            preferences.put(DoubleKey.ApsAutoIsfPpWeightHigh, newPpHigh)
            cancelCurrentTempTarget()
            sendSms("PpWeightHighUp: ppISFwt_high=${round(newPpHigh, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("PH", newPpHigh, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("PpWeightHighUpTT")
        }

        // --- PpWeightRevertUnder8_5: genuine automatic (not TT-triggered) counterpart to the boost
        // automations that set ApsAutoIsfPpWeight to 0.15 (BolusGiven, BolusGivenMild, High6PP,
        // HighOldPod, PodChangeHighPP130, OldPod2, RecentPod) — always-on, fires whenever the live PP
        // weight currently differs from its own baseline (ApsAutoIsfPpWeightNormal) AND either BG is
        // back under 8.5mmol OR recent activity is high enough — same recentSteps5Minutes/
        // recentSteps30Minutes thresholds (100/200) already used as the movement-guard BLOCKER in
        // BolusGiven/BolusGivenMild/bg3's own fire conditions, plus bg3's own extra recentSteps60Minutes
        // (300) gate, all reused here as POSITIVE triggers instead: active movement is independent
        // evidence the elevated PP weight is no longer needed. No profile%/TT preconditions: unlike the
        // 6 existing restore automations (Usual2forTH/CarbsTHoff/etc.), this is a direct rule — it can
        // revert PP even while a boost's own profile% duration is still running. 5-min throttle is a
        // defensive backstop only; the fuzzyEquals check already makes this a no-op once reverted.
        // Nested acce check: under the same trigger (BG<8.5mmol or high activity), also revert
        // ApsAutoIsfBgAccelWeight to its own baseline (ApsAutoIsfBgAccelWeightNormal) if it's currently
        // ABOVE baseline — deliberately one-directional (only reverts an elevated/boosted acce, never
        // touches a legitimately-reduced protective acce like NightAcce's 0.35 or GentleHypoRisk's
        // 0.07/0.02, which sit below baseline and are unrelated to this rule).
        //
        // Fixed 2026-09-13: this had NO grace period at all -- the 5-min readyToRun above only throttles
        // REPEAT fires, it does not delay the FIRST one, so this could (and, confirmed against real
        // 2026-09-12 data, routinely did) revert a boost within 1 cycle of it being set, sometimes on
        // the very same minute. All three trigger conditions are individually easy to satisfy at almost
        // any moment in a normal day (BG<8.5mmol is exactly the range these boosts are meant to act in
        // -- they exist to catch a RISE starting low, not one already high; genuine movement is common;
        // "no raw Libre >12mmol in 48h" can span a whole quiet day) -- so in practice the elevated PP/
        // acce weight almost never got to persist long enough to do the job the boost automations set it
        // for, regardless of whether the rise that justified it was still ongoing. Real evidence: BMild
        // fired at 08:41 PM 12 Sep 2026 (Virtual), reverted at 08:42 PM -- one minute later, BG still
        // only 7.9mmol, nowhere near resolved. Fix: require that NONE of the 7 boost automations this
        // revert exists to counter (named in this block's own comment above) has fired within the last
        // 15 minutes, before allowing a revert -- gives the boost an actual window to act, still reverts
        // reasonably promptly once genuinely stale. 15 min is a first estimate, not yet verified against
        // real data -- retune if boosts still get cut short, or if stale weights now linger too long.
        if (readyToRun("PpWeightRevertUnder8_5", 5)) {
            val currentPp = preferences.get(DoubleKey.ApsAutoIsfPpWeight)
            val baselinePp = preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal)
            val currentAcce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            val baselineAcce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal)
            val lowBg = glucoseStatus.glucose < 153.1 /* 8.5 mmol */
            val activeMovement = recentSteps5Minutes > 20 || recentSteps30Minutes > 100 || recentSteps60Minutes > 300
            // No genuine recent high (raw Libre >12.0mmol within 48h) is also grounds to revert -- the
            // elevated PP/acce weights are calibrated against a genuinely-occurring high, not a stale one.
            val noRecentHigh = !recentLibreOver12(48)
            val trigger = lowBg || activeMovement || noRecentHigh
            // Added 2026-09-13: HighDaytimeBrake/HighEveNightBrake (HiBrkDay/HiBrkDayMid) were missing
            // from this list despite calling the SAME applyBMildOutcomeFactors() that elevates PP weight
            // (see its own ApsAutoIsfPpWeight=PpWeightHigh line) -- confirmed against real same-day data
            // (13 Sep 01:27-01:38 PM): PPrv reverted HiBrkDayMid's PP weight within 1 minute of it firing,
            // over and over (same 6-14min fire/revert/cut cycle repeating all afternoon), exactly the
            // failure mode this whole grace-period mechanism exists to prevent -- just missed for this
            // one automation pair when the list above was built.
            val recentPpBoostFire = !readyToRun("BolusGiven", 15) || !readyToRun("BolusGivenMild", 15) ||
                !readyToRun("High6PP", 15) || !readyToRun("HighOldPod", 15) ||
                !readyToRun("PodChangeHighPP130", 15) || !readyToRun("OldPod2", 15) || !readyToRun("RecentPod", 15) ||
                // HighDaytimeBrake left out since 2026-10-14: it no longer raises the pp weight.
                !readyToRun("HighEveNightBrake", 15)
            val ppNeedsRevert = !fuzzyEquals(currentPp, baselinePp) && trigger && !recentPpBoostFire
            val acceNeedsRevert = currentAcce > baselineAcce && trigger && !recentPpBoostFire
            if (ppNeedsRevert || acceNeedsRevert) {
                if (ppNeedsRevert) preferences.put(DoubleKey.ApsAutoIsfPpWeight, baselinePp)
                if (acceNeedsRevert) preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, baselineAcce)
                val reason = if (lowBg) "BG<8.5mmol" else if (activeMovement) "activity" else "noRecentHigh48h"
                val what = when {
                    ppNeedsRevert && acceNeedsRevert -> "ppISFwt=${round(baselinePp, 2)} acceISFwt=${round(baselineAcce, 2)}"
                    ppNeedsRevert                    -> "ppISFwt=${round(baselinePp, 2)}"
                    else                              -> "acceISFwt=${round(baselineAcce, 2)}"
                }
                sendSms("PpWeightRevert: $what ($reason)", noteTag = true)
                val note = if (ppNeedsRevert && acceNeedsRevert) "PArv" else if (ppNeedsRevert) "PPrv" else "ACrv"
                addCarePortalNote(note, smsText = lastSmsText)
                markRun("PpWeightRevertUnder8_5")
            }
        }

        // --- AcceWeightDownTT: manually setting a TT of 5.16 mmol is used as a remote -0.05 nudge on
        // ApsAutoIsfBgAccelWeightNormal (acceISFwt_orig), clamped to a min of 0.55 — not a real target.
        // Same pattern/tight 0.001mmol tolerance as the other settings-nudge TTs above.
        if (readyToRun("AcceWeightDownTT", 2) && activeTtNear(5.016, 0.0001)) {
            val currentAcce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal)
            val currentLive = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            val newAcce = (currentAcce - 0.05).coerceAtLeast(0.55)
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightNormal, newAcce)
            if (fuzzyEquals(currentLive, currentAcce)) preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, (currentLive - 0.05).coerceAtLeast(0.55))
            cancelCurrentTempTarget()
            sendSms("AcceWeightDown: acceISFwt_orig=${round(newAcce, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("AC", newAcce, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("AcceWeightDownTT")
        }

        // --- AcceWeightUpTT: manually setting a TT of 5.18 mmol is used as a remote +0.05 nudge on
        // ApsAutoIsfBgAccelWeightNormal, clamped to a max of 1.00. Same pattern as AcceWeightDownTT above.
        if (readyToRun("AcceWeightUpTT", 2) && activeTtNear(5.018, 0.0001)) {
            val currentAcce = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal)
            val currentLive = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            val newAcce = (currentAcce + 0.05).coerceAtMost(1.00)
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightNormal, newAcce)
            if (fuzzyEquals(currentLive, currentAcce)) preferences.put(DoubleKey.ApsAutoIsfBgAccelWeight, (currentLive + 0.05).coerceAtMost(1.00))
            cancelCurrentTempTarget()
            sendSms("AcceWeightUp: acceISFwt_orig=${round(newAcce, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("AC", newAcce, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("AcceWeightUpTT")
        }

        // --- AcceWeightHighDownTT: manually setting a TT of 5.062 mmol is used as a remote -0.01 nudge
        // on ApsAutoIsfBgAccelWeightHigh (acceISFwt_high — the boosted value OldPod2/RecentPod/AcceUp0.5
        // set, previously a hardcoded 0.95 literal in each), clamped to its own min (0.0) — not a real
        // target. Same pattern/tight 0.0001mmol tolerance as the other settings-nudge TTs above. No
        // dual-update: unlike AcceWeightNormal/AcceWeight, this only ever gets written into the live
        // weight transiently when a boost automation actually fires, not continuously.
        if (readyToRun("AcceWeightHighDownTT", 2) && activeTtNear(5.062, 0.0001)) {
            val currentAcceHigh = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh)
            val newAcceHigh = (currentAcceHigh - 0.01).coerceAtLeast(0.0)
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightHigh, newAcceHigh)
            cancelCurrentTempTarget()
            sendSms("AcceWeightHighDown: acceISFwt_high=${round(newAcceHigh, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("AH", newAcceHigh, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("AcceWeightHighDownTT")
        }

        // --- AcceWeightHighUpTT: manually setting a TT of 5.064 mmol is used as a remote +0.01 nudge on
        // ApsAutoIsfBgAccelWeightHigh, clamped to its own max (1.00). Same pattern as
        // AcceWeightHighDownTT above.
        if (readyToRun("AcceWeightHighUpTT", 2) && activeTtNear(5.064, 0.0001)) {
            val currentAcceHigh = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh)
            val newAcceHigh = (currentAcceHigh + 0.01).coerceAtMost(1.00)
            preferences.put(DoubleKey.ApsAutoIsfBgAccelWeightHigh, newAcceHigh)
            cancelCurrentTempTarget()
            sendSms("AcceWeightHighUp: acceISFwt_high=${round(newAcceHigh, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("AH", newAcceHigh, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("AcceWeightHighUpTT")
        }

        // --- HigherIsfRangeWeightDownTT: manually setting a TT of 5.068 mmol is used as a remote -0.1 nudge on
        // ApsAutoIsfHighBgWeight (higher_ISFrange_weight), clamped to a min of 0.0 — not a real target. Same
        // pattern/tight 0.0001mmol tolerance as the other settings-nudge TTs above.
        if (readyToRun("HigherIsfRangeWeightDownTT", 2) && activeTtNear(5.068, 0.0001)) {
            val currentHigh = preferences.get(DoubleKey.ApsAutoIsfHighBgWeight)
            val newHigh = (currentHigh - 0.1).coerceAtLeast(0.0)
            preferences.put(DoubleKey.ApsAutoIsfHighBgWeight, newHigh)
            cancelCurrentTempTarget()
            sendSms("HigherIsfRangeWeightDown: higher_ISFrange_weight=${round(newHigh, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("HI", newHigh, 1), smsText = lastSmsText)
            markRun("HigherIsfRangeWeightDownTT")
        }

        // --- HigherIsfRangeWeightUpTT: manually setting a TT of 5.070 mmol is used as a remote +0.1 nudge on
        // ApsAutoIsfHighBgWeight, clamped to a max of 2.0. Same pattern as HigherIsfRangeWeightDownTT above.
        if (readyToRun("HigherIsfRangeWeightUpTT", 2) && activeTtNear(5.070, 0.0001)) {
            val currentHigh = preferences.get(DoubleKey.ApsAutoIsfHighBgWeight)
            val newHigh = (currentHigh + 0.1).coerceAtMost(2.0)
            preferences.put(DoubleKey.ApsAutoIsfHighBgWeight, newHigh)
            cancelCurrentTempTarget()
            sendSms("HigherIsfRangeWeightUp: higher_ISFrange_weight=${round(newHigh, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("HI", newHigh, 1), smsText = lastSmsText)
            markRun("HigherIsfRangeWeightUpTT")
        }

        // --- PeakInsulinTimeDownTT: manually setting a TT of 5.074 mmol is used as a remote -5 nudge on
        // InsulinOrefPeak (peak insulin activity time, minutes), clamped to its own min (35) — not a real
        // target. Same pattern/tight 0.0001mmol tolerance as the other settings-nudge TTs above.
        if (readyToRun("PeakInsulinTimeDownTT", 2) && activeTtNear(5.074, 0.0001)) {
            val newPeak = (preferences.get(IntKey.InsulinOrefPeak) - 5).coerceAtLeast(35)
            preferences.put(IntKey.InsulinOrefPeak, newPeak)
            cancelCurrentTempTarget()
            sendSms("PeakInsulinTimeDown: insulinPeak=$newPeak", noteTag = true)
            addCarePortalNote(String.format(Locale.US, "IP%03d", newPeak), smsText = lastSmsText)
            markRun("PeakInsulinTimeDownTT")
        }

        // --- PeakInsulinTimeUpTT: manually setting a TT of 5.076 mmol is used as a remote +5 nudge on
        // InsulinOrefPeak, clamped to its own max (120). Same pattern as PeakInsulinTimeDownTT above.
        if (readyToRun("PeakInsulinTimeUpTT", 2) && activeTtNear(5.076, 0.0001)) {
            val newPeak = (preferences.get(IntKey.InsulinOrefPeak) + 5).coerceAtMost(120)
            preferences.put(IntKey.InsulinOrefPeak, newPeak)
            cancelCurrentTempTarget()
            sendSms("PeakInsulinTimeUp: insulinPeak=$newPeak", noteTag = true)
            addCarePortalNote(String.format(Locale.US, "IP%03d", newPeak), smsText = lastSmsText)
            markRun("PeakInsulinTimeUpTT")
        }

        // --- AutoIsfMaxLowDownTT: manually setting a TT of 5.080 mmol is used as a remote -0.1 nudge on
        // ApsAutoIsfMaxLow (autoISF_max_low — not yet wired into any calculation, see DoubleKey.kt),
        // clamped to a min of 1.0 — not a real target. Same pattern/tight 0.0001mmol tolerance as the
        // other settings-nudge TTs above.
        if (readyToRun("AutoIsfMaxLowDownTT", 2) && activeTtNear(5.080, 0.0001)) {
            val newMaxLow = (preferences.get(DoubleKey.ApsAutoIsfMaxLow) - 0.1).coerceAtLeast(1.0)
            preferences.put(DoubleKey.ApsAutoIsfMaxLow, newMaxLow)
            cancelCurrentTempTarget()
            sendSms("AutoIsfMaxLowDown: autoISF_max_low=${round(newMaxLow, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("ML", newMaxLow, 1), smsText = lastSmsText)
            markRun("AutoIsfMaxLowDownTT")
        }

        // --- AutoIsfMaxLowUpTT: manually setting a TT of 5.082 mmol is used as a remote +0.1 nudge on
        // ApsAutoIsfMaxLow, clamped to a max of 3.0. Same pattern as AutoIsfMaxLowDownTT above.
        if (readyToRun("AutoIsfMaxLowUpTT", 2) && activeTtNear(5.082, 0.0001)) {
            val newMaxLow = (preferences.get(DoubleKey.ApsAutoIsfMaxLow) + 0.1).coerceAtMost(3.0)
            preferences.put(DoubleKey.ApsAutoIsfMaxLow, newMaxLow)
            cancelCurrentTempTarget()
            sendSms("AutoIsfMaxLowUp: autoISF_max_low=${round(newMaxLow, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("ML", newMaxLow, 1), smsText = lastSmsText)
            markRun("AutoIsfMaxLowUpTT")
        }

        // --- AutoIsfMaxNormalDownTT: manually setting a TT of 5.086 mmol is used as a remote -0.1 nudge
        // on ApsAutoIsfMax (autoISF_max — the existing, already-live setting; "Normal" here just
        // distinguishes it from AutoIsfMaxLow above), clamped to a min of 1.0 — not a real target. Same
        // pattern/tight 0.0001mmol tolerance as the other settings-nudge TTs above.
        if (readyToRun("AutoIsfMaxNormalDownTT", 2) && activeTtNear(5.086, 0.0001)) {
            val newMax = (preferences.get(DoubleKey.ApsAutoIsfMax) - 0.1).coerceAtLeast(1.0)
            preferences.put(DoubleKey.ApsAutoIsfMax, newMax)
            cancelCurrentTempTarget()
            sendSms("AutoIsfMaxNormalDown: autoISF_max=${round(newMax, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("MN", newMax, 1), smsText = lastSmsText)
            markRun("AutoIsfMaxNormalDownTT")
        }

        // --- AutoIsfMaxNormalUpTT: manually setting a TT of 5.088 mmol is used as a remote +0.1 nudge on
        // ApsAutoIsfMax, clamped to a max of 3.0. Same pattern as AutoIsfMaxNormalDownTT above.
        if (readyToRun("AutoIsfMaxNormalUpTT", 2) && activeTtNear(5.088, 0.0001)) {
            val newMax = (preferences.get(DoubleKey.ApsAutoIsfMax) + 0.1).coerceAtMost(3.0)
            preferences.put(DoubleKey.ApsAutoIsfMax, newMax)
            cancelCurrentTempTarget()
            sendSms("AutoIsfMaxNormalUp: autoISF_max=${round(newMax, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("MN", newMax, 1), smsText = lastSmsText)
            markRun("AutoIsfMaxNormalUpTT")
        }

        // --- TodOffset*TT (8 pairs, T1-T8): manually setting a TT of 5.092-5.136 mmol is used as a
        // remote +/-0.1 nudge on one of the 8 fixed time-of-day varOffset windows (ApsAutoIsfTodOffset*,
        // see DetermineBasalAutoISF.kt), clamped to +/-2.0 — not a real target. T1=00-02h, T2=02-04h,
        // T3=04-06h, T4=06-09h, T5=09-12h, T6=12-18h, T7=18-22h, T8=22-00h. Same pattern/tight 0.0001mmol
        // tolerance as the other settings-nudge TTs above.
        if (readyToRun("TodOffset0002DownTT", 2) && activeTtNear(5.092, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0002) - 0.1).coerceAtLeast(-2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0002, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0002Down: tod_offset_0002=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0002DownTT")
        }
        if (readyToRun("TodOffset0002UpTT", 2) && activeTtNear(5.094, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0002) + 0.1).coerceAtMost(2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0002, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0002Up: tod_offset_0002=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0002UpTT")
        }
        if (readyToRun("TodOffset0204DownTT", 2) && activeTtNear(5.098, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0204) - 0.1).coerceAtLeast(-2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0204, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0204Down: tod_offset_0204=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0204DownTT")
        }
        if (readyToRun("TodOffset0204UpTT", 2) && activeTtNear(5.100, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0204) + 0.1).coerceAtMost(2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0204, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0204Up: tod_offset_0204=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0204UpTT")
        }
        if (readyToRun("TodOffset0406DownTT", 2) && activeTtNear(5.104, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0406) - 0.1).coerceAtLeast(-2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0406, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0406Down: tod_offset_0406=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0406DownTT")
        }
        if (readyToRun("TodOffset0406UpTT", 2) && activeTtNear(5.106, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0406) + 0.1).coerceAtMost(2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0406, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0406Up: tod_offset_0406=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0406UpTT")
        }
        if (readyToRun("TodOffset0609DownTT", 2) && activeTtNear(5.110, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0609) - 0.1).coerceAtLeast(-2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0609, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0609Down: tod_offset_0609=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0609DownTT")
        }
        if (readyToRun("TodOffset0609UpTT", 2) && activeTtNear(5.112, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0609) + 0.1).coerceAtMost(2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0609, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0609Up: tod_offset_0609=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0609UpTT")
        }
        if (readyToRun("TodOffset0912DownTT", 2) && activeTtNear(5.116, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0912) - 0.1).coerceAtLeast(-2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0912, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0912Down: tod_offset_0912=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0912DownTT")
        }
        if (readyToRun("TodOffset0912UpTT", 2) && activeTtNear(5.118, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset0912) + 0.1).coerceAtMost(2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset0912, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset0912Up: tod_offset_0912=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset0912UpTT")
        }
        if (readyToRun("TodOffset1218DownTT", 2) && activeTtNear(5.122, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset1218) - 0.1).coerceAtLeast(-2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset1218, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset1218Down: tod_offset_1218=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset1218DownTT")
        }
        if (readyToRun("TodOffset1218UpTT", 2) && activeTtNear(5.124, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset1218) + 0.1).coerceAtMost(2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset1218, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset1218Up: tod_offset_1218=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset1218UpTT")
        }
        if (readyToRun("TodOffset1822DownTT", 2) && activeTtNear(5.128, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset1822) - 0.1).coerceAtLeast(-2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset1822, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset1822Down: tod_offset_1822=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset1822DownTT")
        }
        if (readyToRun("TodOffset1822UpTT", 2) && activeTtNear(5.130, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset1822) + 0.1).coerceAtMost(2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset1822, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset1822Up: tod_offset_1822=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset1822UpTT")
        }
        if (readyToRun("TodOffset2200DownTT", 2) && activeTtNear(5.134, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset2200) - 0.1).coerceAtLeast(-2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset2200, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset2200Down: tod_offset_2200=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset2200DownTT")
        }
        if (readyToRun("TodOffset2200UpTT", 2) && activeTtNear(5.136, 0.0001)) {
            val newVal = (preferences.get(DoubleKey.ApsAutoIsfTodOffset2200) + 0.1).coerceAtMost(2.0)
            preferences.put(DoubleKey.ApsAutoIsfTodOffset2200, newVal)
            cancelCurrentTempTarget()
            sendSms("TodOffset2200Up: tod_offset_2200=${round(newVal, 2)}", noteTag = true)
            addCarePortalNote(todOffsetCarePortalNote(newVal), smsText = lastSmsText)
            markRun("TodOffset2200UpTT")
        }
    }

    private fun applyRemoteDisplayAndRoleActions() {
        // --- Graph2ToggleTT: manually setting a TT of 5.138 mmol is used as a remote toggle for
        // ApsAutoIsfShowCarbModelCurve (the "graph2" carb model curve display) — not a real target.
        // Next value after TodOffset2200UpTT's 5.136 in the settings-nudge TT cluster. Same
        // activeTtNear()/cancel/notify/toggle pattern as SensorAgeToggleTT/BoostToggleTT above.
        if (readyToRun("Graph2ToggleTT", 2) && activeTtNear(5.138, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfShowCarbModelCurve)
            preferences.put(BooleanKey.ApsAutoIsfShowCarbModelCurve, newState)
            cancelCurrentTempTarget()
            sendSms("Graph2Toggle: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("G2${if (newState) "On" else "Off"}", smsText = lastSmsText)
            markRun("Graph2ToggleTT")
        }

        // --- Graph5ToggleTT: manually setting a TT of 5.142 mmol is used as a remote toggle for
        // ApsAutoIsfShowGraph5 (the 5th graph — a fixed clone of the main graph, minus basal) — not a
        // real target. Next value after Graph2ToggleTT's 5.138 / CloudLogsUploadTT's 5.140. Same
        // activeTtNear()/cancel/notify/toggle pattern as Graph2ToggleTT above. Independent switch —
        // deliberately does not touch graphs 2/3/4's own settings.
        if (readyToRun("Graph5ToggleTT", 2) && activeTtNear(5.142, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfShowGraph5)
            preferences.put(BooleanKey.ApsAutoIsfShowGraph5, newState)
            cancelCurrentTempTarget()
            sendSms("Graph5Toggle: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("G5${if (newState) "On" else "Off"}", smsText = lastSmsText)
            markRun("Graph5ToggleTT")
        }

        // --- MjStateNoMjTT / MjStateMj3TT: manually setting a TT of 5.144 / 5.146 mmol sets the MJ
        // automation state directly to NOMJremains / MJ3 — not real targets. Next values after
        // Graph5ToggleTT's 5.142. Paired in ttCodesList() as a single TtCode.Stepped row ("MJ state"),
        // so the two land as the pair of mutually-exclusive checkboxes in that row's confirm dialog
        // rather than as two separate scannable entries.
        //
        // A manual override, deliberately unconditional: every other writer of this state is gated on
        // time and/or BGL (MJ2old 02:10-03:10, MJ3old 01:05-02:05, MoreMJ 06:00-23:59 plus its own
        // condition tree), which is exactly why a stuck state can't always be corrected from within the
        // automations. Same activeTtNear()/cancel/notify pattern as the other remote-signal TTs above;
        // no toggle state, each fires once per TT-set. Kept as two one-way setters rather than one
        // toggling TT so the resulting state is always known from which code was sent, never dependent
        // on what the state happened to be beforehand.
        if (readyToRun("MjStateNoMjTT", 2) && activeTtNear(5.144, 0.0001)) {
            setAutomationState("MJ", "NOMJremains")
            cancelCurrentTempTarget()
            sendSms("MJstate: NOMJremains", noteTag = true)
            addCarePortalNote("MJsNO", smsText = lastSmsText)
            markRun("MjStateNoMjTT")
        }

        if (readyToRun("MjStateMj3TT", 2) && activeTtNear(5.146, 0.0001)) {
            setAutomationState("MJ", "MJ3")
            cancelCurrentTempTarget()
            sendSms("MJstate: MJ3", noteTag = true)
            addCarePortalNote("MJs3", smsText = lastSmsText)
            markRun("MjStateMj3TT")
        }

        // MjStateActiveTT / MjStateMj2TT (5.222/5.224) -- added 2026-09-17, same unconditional
        // manual-override shape as MjStateNoMjTT/MjStateMj3TT above, completing the MJ-state row on
        // List1 to all four real states (MJ active/MJ2/MJ3/NOMJremains) instead of just two.
        if (readyToRun("MjStateActiveTT", 2) && activeTtNear(5.222, 0.0001)) {
            setAutomationState("MJ", "MJ active")
            cancelCurrentTempTarget()
            sendSms("MJstate: MJ active", noteTag = true)
            addCarePortalNote("MJsAc", smsText = lastSmsText)
            markRun("MjStateActiveTT")
        }

        if (readyToRun("MjStateMj2TT", 2) && activeTtNear(5.224, 0.0001)) {
            setAutomationState("MJ", "MJ2")
            cancelCurrentTempTarget()
            sendSms("MJstate: MJ2", noteTag = true)
            addCarePortalNote("MJs2", smsText = lastSmsText)
            markRun("MjStateMj2TT")
        }

        // ProfileStandardTT/ProfileLowTT (5.148/5.150) -- re-added 2026-08-23. Removed earlier the same
        // day as redundant with switching profiles directly, then reinstated: switching profiles
        // directly in AAPS's own picker requires knowing/finding the actual profile NAME currently
        // filling each role, whereas these two read StringKey.ApsAutoIsfStandardProfileName/
        // LowProfileName live -- same never-hardcode-the-name principle as every switchProfileIfNeeded()
        // call in this file -- so a re-pick via "Re-pick coded profiles" (List 1) takes effect here too
        // without editing anything. List 1's own row presents both as one Strong/Low choice dialog (see
        // OverviewFragment.kt's ttCodesList()), each button relaying whichever of these two TT codes.
        if (readyToRun("ProfileStandardTT", 2) && activeTtNear(5.148, 0.0001)) {
            switchToStandardAtSharedTier(evenOnSteroid = true)
            cancelCurrentTempTarget()
            sendSms("Profile: Standard (${preferences.get(StringKey.ApsAutoIsfStandardProfileName)})", noteTag = true)
            addCarePortalNote("PrSt", smsText = lastSmsText)
            markRun("ProfileStandardTT")
        }

        if (readyToRun("ProfileLowTT", 2) && activeTtNear(5.150, 0.0001)) {
            switchToLowAtSharedTier(evenOnSteroid = true)
            cancelCurrentTempTarget()
            sendSms("Profile: Low (${preferences.get(StringKey.ApsAutoIsfLowProfileName)})", noteTag = true)
            addCarePortalNote("PrLow", smsText = lastSmsText)
            markRun("ProfileLowTT")
        }

        // --- SetRole (coded-duration channel): the fast counterpart to the SetRole Note block above
        // (added 2026-08-31). ProfileSwitchDialog on another device, when a Standard/Low base or tier is
        // picked on an otherwise indefinite 100% switch, sends the switch with a coded duration of
        // 51..57 min (role index = durationMinutes - 50). This rides the normal profile-switch sync
        // (minutes, not the ~40-70 min secondary-NS lag), applies the role, then immediately re-issues
        // the switch as indefinite so the coded duration never actually expires in normal use. 100% +
        // the odd (non-10-multiple) minute value keep a genuine short switch from being misread.
        // Cursor-tracked by PS timestamp; idempotent with the Note channel.
        run {
            val cursor = preferences.get(LongKey.ApsAutoIsfSetRoleDurationHandledAt)
            val activePs = persistenceLayer.getProfileSwitchActiveAt(dateUtil.now())
            if (activePs != null && activePs.isValid && activePs.timestamp > cursor) {
                val roleIndex = (activePs.duration / 60_000L).toInt() - 50
                if (activePs.percentage == 100 && roleIndex in 1..7) {
                    val roleKey = setRoleKeyForIndex(roleIndex)
                    if (roleKey != null && applySetRole(roleKey, activePs.profileName)) {
                        reassertProfileIndefinite(activePs.profileName)   // supersede the coded short switch so it can't expire/revert
                        sendSms("SetRole(dur): ${roleKey.key} -> ${activePs.profileName}", noteTag = true)
                        addCarePortalNote("RoleSet", smsText = lastSmsText)
                    }
                }
                preferences.put(LongKey.ApsAutoIsfSetRoleDurationHandledAt, activePs.timestamp)
            }
        }

        // --- LibreUkf1ToggleTT: 5.152 is the "Tog UKFset1" row in the IOB double-tap popup. Its old
        // sibling LibreUkf2ToggleTT (5.154) is removed -- UKFset2 toggling moved to list2's "Graph:
        // UKF2" entry (see GraphToggleEntry.syncedLiveKey in OverviewFragment.kt). The mutual-exclusion
        // write here (turning UKFset1 on used to also force FslUseUkfLibreSpecialSmoothing off) was
        // removed 2026-08-15 for the same reason it was dropped from list2's popup: that flag no longer
        // has any dosing effect (XdripSourcePlugin.kt/NsIncomingDataProcessor.kt call
        // smoothLibreSpecialRealtime() only for its graph-history side effect and discard the return
        // value) -- it now only gates whether UKF2's graph history accumulates. Silently clearing it here
        // every time UKFset1 got toggled on was the actual cause of UKF2's graph never accumulating
        // points: the two settings are independent now, so toggling one must not touch the other.
        if (readyToRun("LibreUkf1ToggleTT", 2) && activeTtNear(5.152, 0.0001)) {
            val virtualComparisonAllowed = activePlugin.activePump is VirtualPump && !config.AAPSCLIENT
            if (virtualComparisonAllowed) {
                val newState = !preferences.get(BooleanKey.FslUseUkfSmoothing)
                preferences.put(BooleanKey.FslUseUkfSmoothing, newState)
                sendSms("LibreUKFset1 Virtual: ${if (newState) "ON" else "OFF"}", noteTag = true)
                addCarePortalNote("UKF1V${if (newState) "On" else "Off"}", smsText = lastSmsText)
            } else {
                preferences.put(BooleanKey.FslUseUkfSmoothing, false)
                sendSms("LibreUKFset1 blocked: Virtual Pump only", noteTag = true)
                addCarePortalNote("UKF1Block", smsText = lastSmsText)
            }
            cancelCurrentTempTarget()
            markRun("LibreUkf1ToggleTT")
        }

        // --- SensorAgeCodeToggleTT: master execution toggle for the complete SensorAge calibration
        // routine, separate from the existing 5.006 aging-sensor adjustment preference toggle.
        if (readyToRun("SensorAgeCodeToggleTT", 2) && activeTtNear(5.156, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled)
            preferences.put(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("SensorAgeCode: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("SAC${if (newState) "On" else "Off"}", smsText = lastSmsText)
            markRun("SensorAgeCodeToggleTT")
        }
        applyAlarmHypoStateTT()
        applyCleanGraphNoTextTT()

        // Client-only relay codes for the basal-icon direct action menu. On the pump phone these run
        // the full Kotlin actions; pump/Virtual selections do not create these TTs at all.
        if (readyToRun("MjStartActionTT", 2) && activeTtNear(5.158, 0.0001)) {
            cancelCurrentTempTarget()
            handleDirectMjUserAction(EventMjUserAction.Action.START, directMenu = true)
            markRun("MjStartActionTT")
        }

        if (readyToRun("MjRestoreActionTT", 2) && activeTtNear(5.160, 0.0001)) {
            cancelCurrentTempTarget()
            handleDirectMjUserAction(EventMjUserAction.Action.RESTORE, directMenu = true)
            markRun("MjRestoreActionTT")
        }

        if (readyToRun("SteroidStartActionTT", 2) && activeTtNear(5.162, 0.0001)) {
            cancelCurrentTempTarget()
            handleDirectSteroidUserAction(directMenu = true)
            markRun("SteroidStartActionTT")
        }

        if (readyToRun("SteroidIncrease130ActionTT", 2) && activeTtNear(5.168, 0.0001)) {
            cancelCurrentTempTarget()
            handleDirectSteroidUserAction(
                action = EventSteroidUserAction.Action.INCREASE_130,
                directMenu = true
            )
            markRun("SteroidIncrease130ActionTT")
        }

        if (readyToRun("SteroidIncrease150ActionTT", 2) && activeTtNear(5.170, 0.0001)) {
            cancelCurrentTempTarget()
            handleDirectSteroidUserAction(
                action = EventSteroidUserAction.Action.INCREASE_150,
                directMenu = true
            )
            markRun("SteroidIncrease150ActionTT")
        }

        if (readyToRun("SteroidIncrease190ActionTT", 2) && activeTtNear(5.172, 0.0001)) {
            cancelCurrentTempTarget()
            handleDirectSteroidUserAction(
                action = EventSteroidUserAction.Action.INCREASE_190,
                directMenu = true
            )
            markRun("SteroidIncrease190ActionTT")
        }

        if (readyToRun("SteroidIncrease250ActionTT", 2) && activeTtNear(5.174, 0.0001)) {
            cancelCurrentTempTarget()
            handleDirectSteroidUserAction(
                action = EventSteroidUserAction.Action.INCREASE_250,
                directMenu = true
            )
            markRun("SteroidIncrease250ActionTT")
        }

        if (readyToRun("SteroidIncrease300ActionTT", 2) && activeTtNear(5.268, 0.0001)) {
            cancelCurrentTempTarget()
            handleDirectSteroidUserAction(
                action = EventSteroidUserAction.Action.INCREASE_300,
                directMenu = true
            )
            markRun("SteroidIncrease300ActionTT")
        }

        if (readyToRun("SteroidTurnOffActionTT", 2) && activeTtNear(5.176, 0.0001)) {
            cancelCurrentTempTarget()
            handleDirectSteroidUserAction(
                action = EventSteroidUserAction.Action.TURN_OFF,
                directMenu = true
            )
            markRun("SteroidTurnOffActionTT")
        }

        // --- AnyDeskRestartActionTT: second, redundant channel for the "Send AnyDesk restart" list2
        // button (see runBasalDirectAction()'s ANYDESK_RESTART branch in OverviewFragment.kt), which
        // fires this TT alongside the existing "ADesk" secondary-NS Note above rather than instead of
        // it -- this one rides Client's primary NS sync so it can land before the secondary-NS
        // worker's next poll picks up the Note's revision. launchAnyDeskDirect() only (no Tasker,
        // no RESTART_ANYDESK broadcast). AdOn/AdMs are startActivity only, not that Unattended
        // Access is accepting connections.
        if (readyToRun("AnyDeskRestartActionTT", 2) && activeTtNear(5.178, 0.0001)) {
            cancelCurrentTempTarget()
            // Virtual skip added 2026-09-18 at explicit request: same reasoning as the secondary-NS
            // receiver above -- Virtual never launches AnyDesk (isRealLoopPhone() already excludes
            // it), so its own "AcTTV relay-TT receipt" note was pure noise. cancelCurrentTempTarget()
            // and markRun() still run unconditionally so the relayed TT gets consumed properly.
            if (activePlugin.activePump !is VirtualPump || config.AAPSCLIENT) {
                val deviceRole = when {
                    config.AAPSCLIENT -> "C"
                    activePlugin.activePump is VirtualPump -> "V"
                    else -> "R"
                }
                val receiptNote = "AcTT$deviceRole relay-TT receipt"
                addCarePortalNote(receiptNote)
                if (isRealLoopPhone()) {
                    launchAnyDeskDirect()
                    aapsLogger.info(LTag.APS, "$receiptNote; AAPS AnyDesk restart dispatched")
                } else {
                    aapsLogger.info(LTag.APS, "$receiptNote; not the AnyDesk host, launch skipped")
                }
            }
            markRun("AnyDeskRestartActionTT")
        }

        // --- ShizukuApkInstallTT: List2 "Install newest AAPS333 APK (Shizuku)". Live List2 fires
        // immediately via EventAutoIsfDirectTtCode 5.200; Client relays this 5.200 TT. 5-min
        // throttle so a double-tap cannot start two pm installs.
        if (readyToRun("ShizukuApkInstallTT", 5) && activeTtNear(5.200, 0.0001)) {
            cancelCurrentTempTarget()
            installNewestAaps333Apk("list2-tt")
            markRun("ShizukuApkInstallTT")
        }

        // --- StageAaps333NewestTT: List2 "Stage newest APK (keep 20)". Copy + prune only.
        if (readyToRun("StageAaps333NewestTT", 5) && activeTtNear(5.202, 0.0001)) {
            cancelCurrentTempTarget()
            stageNewestAaps333Apk("list2-tt")
            markRun("StageAaps333NewestTT")
        }

        // Every 15 min on Live and Virtual: stage newest/, then Shizuku-install only if the
        // archive NNN is strictly higher than the running APK and no install started in the
        // last 45 min (persisted — survives the pm-install kill). sh -c still relaunches.
        if (readyToRun("AutoApkInstall", 15) && !config.AAPSCLIENT) {
            markRun("AutoApkInstall")
            Schedulers.io().scheduleDirect { tryAutoInstallNewerApk() }
        }

        if (readyToRun("MjKotlinButtonsToggleTT", 2) && activeTtNear(5.164, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfMjKotlinButtonsEnabled)
            preferences.put(BooleanKey.ApsAutoIsfMjKotlinButtonsEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("MJ Kotlin buttons: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("MJB${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("MJ Kotlin buttons toggled", true))
            markRun("MjKotlinButtonsToggleTT")
        }

        if (readyToRun("SteroidKotlinButtonToggleTT", 2) && activeTtNear(5.166, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled)
            preferences.put(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("Steroid Kotlin button: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("StB${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("Steroid Kotlin button toggled", true))
            markRun("SteroidKotlinButtonToggleTT")
        }

        // Added 2026-08-23: List 2 on/off for Tier 3 "UAM Boost" (ApsAutoIsfUamBoostEnabled), same flag
        // uamBoostActive already reads (see its own getter's doc comment) and the same one the
        // Settings-screen AdaptiveSwitchPreference exposes -- this is just a quicker toggle path, not a
        // second independent flag. Same activeTtNear()/cancel/notify shape as the two toggles above.
        if (readyToRun("Tier3BoostToggleTT", 2) && activeTtNear(5.194, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfUamBoostEnabled)
            preferences.put(BooleanKey.ApsAutoIsfUamBoostEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("Tier 3 UAM Boost: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("T3B${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("Tier 3 UAM Boost toggled", true))
            markRun("Tier3BoostToggleTT")
        }

        if (readyToRun("ProfileBatchAutoToggleTT", 2) && activeTtNear(5.210, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfProfileBatchAutoEnabled)
            preferences.put(BooleanKey.ApsAutoIsfProfileBatchAutoEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("Profile batch auto (Toggle1): ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("Bt1${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("Profile batch auto toggled", true))
            markRun("ProfileBatchAutoToggleTT")
        }
        if (readyToRun("ProfileBatchRevertToggleTT", 2) && activeTtNear(5.212, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled)
            setProfileBatchRevertA(newState, "List2 Toggle2")
            cancelCurrentTempTarget()
            sendSms("Profile batch revert (Toggle2): ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("Bt2${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("Profile batch revert toggled", true))
            markRun("ProfileBatchRevertToggleTT")
        }
        if (readyToRun("ProfileBatchRevertCToggleTT", 2) && activeTtNear(5.214, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled)
            setProfileBatchRevertC(newState, "List2 Toggle3")
            cancelCurrentTempTarget()
            sendSms("Profile batch revert TierC (Toggle3): ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("Bt3${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("Profile batch revert TierC toggled", true))
            markRun("ProfileBatchRevertCToggleTT")
        }

        // --- List 1 direct tier set (added 2026-09-15, per explicit request): jump Standard+Low to a
        // named rung in one tap, rather than only stepping one rung at a time (ProfileBatchStep, via
        // List2 Toggle1/BtchUp/BtchDn) or holding at the two extremes (List2 Toggle2/Toggle3, TierA/
        // TierC only -- TierB was previously unreachable except by passing through it during a step).
        // Both roles always move together -- applySharedRoleRung() already writes Standard+Low as one
        // shared rung; this just exposes picking the destination rung directly from List 1.
        // Turns off both hold toggles first: leaving one active would have it revert this pick straight
        // back to A or C on the very next cycle, the same class of fight-every-cycle regression the
        // Toggle2/Toggle3 doc comment above already warns about.
        if (readyToRun("ProfileBatchSetATT", 2) && activeTtNear(5.216, 0.0001)) {
            cancelCurrentTempTarget()
            if (preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled)) preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled, false)
            if (preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled)) preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled, false)
            if (applySharedRoleRung(0, "List1 TierSetA", switchRunning = true, announce = true)) addCarePortalNote("TierSetA")
            rxBus.send(EventRefreshOverview("List1 tier set A", true))
            markRun("ProfileBatchSetATT")
        }
        if (readyToRun("ProfileBatchSetBTT", 2) && activeTtNear(5.218, 0.0001)) {
            cancelCurrentTempTarget()
            if (preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled)) preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled, false)
            if (preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled)) preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled, false)
            if (applySharedRoleRung(1, "List1 TierSetB", switchRunning = true, announce = true)) addCarePortalNote("TierSetB")
            rxBus.send(EventRefreshOverview("List1 tier set B", true))
            markRun("ProfileBatchSetBTT")
        }
        if (readyToRun("ProfileBatchSetCTT", 2) && activeTtNear(5.220, 0.0001)) {
            cancelCurrentTempTarget()
            if (preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled)) preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled, false)
            if (preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled)) preferences.put(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled, false)
            if (applySharedRoleRung(2, "List1 TierSetC", switchRunning = true, announce = true)) addCarePortalNote("TierSetC")
            rxBus.send(EventRefreshOverview("List1 tier set C", true))
            markRun("ProfileBatchSetCTT")
        }

        // Added 2026-08-23: List 2 on/off for ApsAutoIsfUseUkf1ForDosing -- see
        // applyUkf1DosingOverride()'s own doc comment for scope. Same activeTtNear()/cancel/notify shape
        // as the two toggles above.
        if (readyToRun("Ukf1DosingToggleTT", 2) && activeTtNear(5.196, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfUseUkf1ForDosing)
            preferences.put(BooleanKey.ApsAutoIsfUseUkf1ForDosing, newState)
            cancelCurrentTempTarget()
            sendSms("AutoISF calcs UKF1: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("U1D${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("AutoISF UKF1-dosing toggled", true))
            markRun("Ukf1DosingToggleTT")
        }

        // Test toggles (2026-09-20): FastRise size tiers / LoReb guard, List 2 on/off. Same activeTtNear()/cancel/notify
        // shape as Ukf1DosingToggleTT above -- this is the path a Client relay (TT 5.226 / 5.228) takes on the loop phone.
        if (readyToRun("FastRiseToggleTT", 2) && activeTtNear(5.226, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfFastRiseEnabled)
            preferences.put(BooleanKey.ApsAutoIsfFastRiseEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("FastRise tiers: ${if (newState) "ON" else "OFF"} (test toggle)", noteTag = true)
            addCarePortalNote("FRt${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("FastRise tiers toggled", true))
            markRun("FastRiseToggleTT")
        }
        if (readyToRun("LowReboundGuardToggleTT", 2) && activeTtNear(5.228, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfLowReboundGuardEnabled)
            preferences.put(BooleanKey.ApsAutoIsfLowReboundGuardEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("LoReb guard: ${if (newState) "ON" else "OFF"} (test toggle)", noteTag = true)
            addCarePortalNote("LRb${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("LoReb guard toggled", true))
            markRun("LowReboundGuardToggleTT")
        }
        if (readyToRun("Hp1OverrideToggleTT", 2) && activeTtNear(5.254, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfHp1OverrideEnabled)
            preferences.put(BooleanKey.ApsAutoIsfHp1OverrideEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("HP1 insulin help: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("HP1h${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("HP1 override toggled", true))
            markRun("Hp1OverrideToggleTT")
        }
        if (readyToRun("LiveMjStateToggleTT", 2) && activeTtNear(5.236, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual)
            preferences.put(BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual, newState)
            cancelCurrentTempTarget()
            sendSms("MJ state copy from the loop phone: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("LMJ${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("MJ state copy toggled", true))
            markRun("LiveMjStateToggleTT")
        }
        if (readyToRun("T3UnrestrictedToggleTT", 2) && activeTtNear(5.230, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled)
            preferences.put(BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("T3 unrestricted compare: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("T3u${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("T3 unrestricted compare toggled", true))
            markRun("T3UnrestrictedToggleTT")
        }
        if (readyToRun("InsulinTotalsToggleTT", 2) && activeTtNear(5.232, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfShowInsulinTotals)
            preferences.put(BooleanKey.ApsAutoIsfShowInsulinTotals, newState)
            cancelCurrentTempTarget()
            sendSms("Insulin totals row: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("ITt${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("Insulin totals row toggled", true))
            markRun("InsulinTotalsToggleTT")
        }
        applyLoopIntervalToggleTT()

        // List 2 coded-location master switch. This changes only the enable preference; the five
        // airport/five address definitions remain editable local preferences under Automation.
        if (readyToRun("LocationSmsToggleTT", 2) && activeTtNear(5.198, 0.0001)) {
            val newState = !preferences.get(BooleanKey.AutomationCodedLocationsEnabled)
            preferences.put(BooleanKey.AutomationCodedLocationsEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("Location SMS + CarePortal notes: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("Loc${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("Coded locations toggled", true))
            markRun("LocationSmsToggleTT")
        }

        // Client-relayed 5.204: allow/deny location SMS from this loop phone by storing its model.
        if (readyToRun("LocationSmsThisPhoneTT", 2) && activeTtNear(5.204, 0.0001)) {
            applyLocationSmsThisPhoneToggle()
            cancelCurrentTempTarget()
            markRun("LocationSmsThisPhoneTT")
        }
    }

    private fun applyRemoteWizardAndBoostActions() {
        // --- CloudLogsUploadTT: manually setting a TT of 5.140 mmol remotely triggers the same log
        // upload as the "Send logs" button on the Maintenance screen (zips logs, sends to cloud
        // storage if configured, else email) — for AAPSClient users who have no settings access to
        // trigger it directly. Next value after Graph2ToggleTT's 5.138. Same
        // activeTtNear()/cancel/notify pattern as the other remote-signal TTs above; no toggle state,
        // just fires once per TT-set.
        if (readyToRun("CloudLogsUploadTT", 2) && activeTtNear(5.140, 0.0001)) {
            importExportPrefs.sendLogs(trigger = "REMOTE_TT")
            cancelCurrentTempTarget()
            sendSms("CloudLogsUpload: triggered", noteTag = true)
            addCarePortalNote("CLup", smsText = lastSmsText)
            markRun("CloudLogsUploadTT")
        }

        // --- DuraWeightDownTT: manually setting a TT of 5.22 mmol is used as a remote -0.1 nudge on
        // ApsAutoIsfDuraWeightNormal (duraISFwt_orig), clamped to a min of 0.00 — not a real target.
        // Same pattern/tight 0.001mmol tolerance as the other settings-nudge TTs above.
        if (readyToRun("DuraWeightDownTT", 2) && activeTtNear(5.022, 0.0001)) {
            val currentDura = preferences.get(DoubleKey.ApsAutoIsfDuraWeightNormal)
            val currentLive = preferences.get(DoubleKey.ApsAutoIsfDuraWeight)
            val newDura = (currentDura - 0.1).coerceAtLeast(0.00)
            preferences.put(DoubleKey.ApsAutoIsfDuraWeightNormal, newDura)
            if (fuzzyEquals(currentLive, currentDura)) preferences.put(DoubleKey.ApsAutoIsfDuraWeight, (currentLive - 0.1).coerceAtLeast(0.00))
            cancelCurrentTempTarget()
            sendSms("DuraWeightDown: duraISFwt_orig=${round(newDura, 2)}", noteTag = true)
            // 3 trailing chars (not 2) — Dura's 0-3.00 range needs the whole-number digit too, e.g. "Dd2.4"
            addCarePortalNote(compactSettingNote("D", newDura, 2), smsText = lastSmsText)
            markRun("DuraWeightDownTT")
        }

        // --- DuraWeightUpTT: manually setting a TT of 5.24 mmol is used as a remote +0.1 nudge on
        // ApsAutoIsfDuraWeightNormal, clamped to a max of 3.00. Same pattern as DuraWeightDownTT above.
        if (readyToRun("DuraWeightUpTT", 2) && activeTtNear(5.024, 0.0001)) {
            val currentDura = preferences.get(DoubleKey.ApsAutoIsfDuraWeightNormal)
            val currentLive = preferences.get(DoubleKey.ApsAutoIsfDuraWeight)
            val newDura = (currentDura + 0.1).coerceAtMost(3.00)
            preferences.put(DoubleKey.ApsAutoIsfDuraWeightNormal, newDura)
            if (fuzzyEquals(currentLive, currentDura)) preferences.put(DoubleKey.ApsAutoIsfDuraWeight, (currentLive + 0.1).coerceAtMost(3.00))
            cancelCurrentTempTarget()
            sendSms("DuraWeightUp: duraISFwt_orig=${round(newDura, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("D", newDura, 2), smsText = lastSmsText)
            markRun("DuraWeightUpTT")
        }

        // --- SmbOffsetDownTT: manually setting a TT of 5.36 mmol is used as a remote -0.1 nudge on
        // ApsAutoIsfSmbOffsetOverride (SMBoffset), clamped to a min of 0.50 — not a real target. Same
        // pattern/tight 0.001mmol tolerance as the other settings-nudge TTs above.
        if (readyToRun("SmbOffsetDownTT", 2) && activeTtNear(5.036, 0.0001)) {
            val newOffset = (preferences.get(DoubleKey.ApsAutoIsfSmbOffsetOverride) - 0.1).coerceAtLeast(0.50)
            preferences.put(DoubleKey.ApsAutoIsfSmbOffsetOverride, newOffset)
            cancelCurrentTempTarget()
            sendSms("SmbOffsetDown: SMBoffset=${round(newOffset, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("SO", newOffset, 1), smsText = lastSmsText)
            markRun("SmbOffsetDownTT")
        }

        // --- SmbOffsetUpTT: manually setting a TT of 5.38 mmol is used as a remote +0.1 nudge on
        // ApsAutoIsfSmbOffsetOverride, clamped to a max of 1.50. Same pattern as SmbOffsetDownTT above.
        if (readyToRun("SmbOffsetUpTT", 2) && activeTtNear(5.038, 0.0001)) {
            val newOffset = (preferences.get(DoubleKey.ApsAutoIsfSmbOffsetOverride) + 0.1).coerceAtMost(1.50)
            preferences.put(DoubleKey.ApsAutoIsfSmbOffsetOverride, newOffset)
            cancelCurrentTempTarget()
            sendSms("SmbOffsetUp: SMBoffset=${round(newOffset, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("SO", newOffset, 1), smsText = lastSmsText)
            markRun("SmbOffsetUpTT")
        }

        // --- LibreSlopeDownTT: manually setting a TT of 5.026 mmol is used as a remote -0.01 nudge on
        // ApsAutoIsfLibreSlopeOrig (LibreSlope_orig), clamped to a min of 0.60 — not a real target.
        // Same pattern/tight 0.0001mmol tolerance as the other settings-nudge TTs above. If FslCalSlope
        // (the live setting) currently equals its own baseline, nudge both together.
        if (readyToRun("LibreSlopeDownTT", 2) && activeTtNear(5.026, 0.0001)) {
            val currentSlopeOrig = preferences.get(DoubleKey.ApsAutoIsfLibreSlopeOrig)
            val currentLive = preferences.get(DoubleKey.FslCalSlope)
            val newSlope = (currentSlopeOrig - 0.01).coerceAtLeast(0.60)
            preferences.put(DoubleKey.ApsAutoIsfLibreSlopeOrig, newSlope)
            if (fuzzyEquals(currentLive, currentSlopeOrig)) preferences.put(DoubleKey.FslCalSlope, (currentLive - 0.01).coerceAtLeast(0.60))
            cancelCurrentTempTarget()
            sendSms("LibreSlopeDown: LibreSlope_orig=${round(newSlope, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("LS", newSlope, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("LibreSlopeDownTT")
        }

        // --- LibreSlopeUpTT: manually setting a TT of 5.028 mmol is used as a remote +0.01 nudge on
        // ApsAutoIsfLibreSlopeOrig, clamped to a max of 1.00. Same pattern as LibreSlopeDownTT above.
        if (readyToRun("LibreSlopeUpTT", 2) && activeTtNear(5.028, 0.0001)) {
            val currentSlopeOrig = preferences.get(DoubleKey.ApsAutoIsfLibreSlopeOrig)
            val currentLive = preferences.get(DoubleKey.FslCalSlope)
            val newSlope = (currentSlopeOrig + 0.01).coerceAtMost(1.00)
            preferences.put(DoubleKey.ApsAutoIsfLibreSlopeOrig, newSlope)
            if (fuzzyEquals(currentLive, currentSlopeOrig)) preferences.put(DoubleKey.FslCalSlope, (currentLive + 0.01).coerceAtMost(1.00))
            cancelCurrentTempTarget()
            sendSms("LibreSlopeUp: LibreSlope_orig=${round(newSlope, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("LS", newSlope, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("LibreSlopeUpTT")
        }

        // --- LibreOffsetDownTT: manually setting a TT of 5.032 mmol is used as a remote -0.05 nudge on
        // ApsAutoIsfLibreOffsetOrig (LibreOffset_orig), clamped to a min of 1.20 — not a real target.
        // Same pattern/tight 0.0001mmol tolerance as the other settings-nudge TTs above. If FslCalOffset
        // currently equals its own baseline, nudge both together. Note suffix uses takeLast(4) (not the
        // usual 2) since this setting is >=1.0 — the one outlier allowed to run to 6 total chars
        // ("Ld1.25") rather than dropping the leading digit, so the note stays unambiguous on its own.
        if (readyToRun("LibreOffsetDownTT", 2) && activeTtNear(5.032, 0.0001)) {
            val currentOffsetOrig = preferences.get(DoubleKey.ApsAutoIsfLibreOffsetOrig)
            val currentLive = preferences.get(DoubleKey.FslCalOffset)
            val newOffsetOrig = (currentOffsetOrig - 0.05).coerceAtLeast(1.20)
            preferences.put(DoubleKey.ApsAutoIsfLibreOffsetOrig, newOffsetOrig)
            if (fuzzyEquals(currentLive, currentOffsetOrig)) preferences.put(DoubleKey.FslCalOffset, (currentLive - 0.05).coerceAtLeast(1.20))
            cancelCurrentTempTarget()
            sendSms("LibreOffsetDown: LibreOffset_orig=${round(newOffsetOrig, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("L", newOffsetOrig, 2), smsText = lastSmsText)
            markRun("LibreOffsetDownTT")
        }

        // --- LibreOffsetUpTT: manually setting a TT of 5.034 mmol is used as a remote +0.05 nudge on
        // ApsAutoIsfLibreOffsetOrig, clamped to a max of 1.60. Same pattern as LibreOffsetDownTT above.
        if (readyToRun("LibreOffsetUpTT", 2) && activeTtNear(5.034, 0.0001)) {
            val currentOffsetOrig = preferences.get(DoubleKey.ApsAutoIsfLibreOffsetOrig)
            val currentLive = preferences.get(DoubleKey.FslCalOffset)
            val newOffsetOrig = (currentOffsetOrig + 0.05).coerceAtMost(1.60)
            preferences.put(DoubleKey.ApsAutoIsfLibreOffsetOrig, newOffsetOrig)
            if (fuzzyEquals(currentLive, currentOffsetOrig)) preferences.put(DoubleKey.FslCalOffset, (currentLive + 0.05).coerceAtMost(1.60))
            cancelCurrentTempTarget()
            sendSms("LibreOffsetUp: LibreOffset_orig=${round(newOffsetOrig, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("L", newOffsetOrig, 2), smsText = lastSmsText)
            markRun("LibreOffsetUpTT")
        }

        // --- CleanGraphTT: manually setting a TT of 5.042 mmol is used as a remote trigger for the
        // "clean main graph" display combo (no SMB labels, no BGL arrowheads, solid uniform-green line)
        // — the same combo as long-pressing the IOB icon then the Basal icon. Not a real target. Since
        // this plugin has no dependency on core:graph (where the actual display state — showSmbLabels/
        // basalToggleIndex — lives), it can't set those companion fields directly; it just raises a
        // one-shot flag that OverviewFragment's updateGraph() picks up and clears on its next run. Same
        // tight 0.0001mmol tolerance/cancel/notify pattern as the other settings-nudge TTs above.
        if (readyToRun("CleanGraphTT", 2) && activeTtNear(5.042, 0.0001)) {
            preferences.put(BooleanKey.ApsAutoIsfCleanGraphRequested, true)
            cancelCurrentTempTarget()
            sendSms("CleanGraph: no SMBs/arrows, solid green", noteTag = true)
            addCarePortalNote("CGrph", smsText = lastSmsText)
            markRun("CleanGraphTT")
        }

        // --- WizardPctDownTT: manually setting a TT of 5.046 mmol is used as a remote -5 nudge on
        // OverviewBolusPercentage (Wizard bolus %), clamped to a min of 50 — not a real target. Same
        // pattern/tight 0.0001mmol tolerance as the other settings-nudge TTs above.
        if (readyToRun("WizardPctDownTT", 2) && activeTtNear(5.046, 0.0001)) {
            val newPct = (preferences.get(IntKey.OverviewBolusPercentage) - 5).coerceAtLeast(50)
            preferences.put(IntKey.OverviewBolusPercentage, newPct)
            cancelCurrentTempTarget()
            sendSms("WizardPctDown: BolusPct=$newPct", noteTag = true)
            addCarePortalNote(String.format(Locale.US, "W%03d%%", newPct), smsText = lastSmsText)
            markRun("WizardPctDownTT")
        }

        // --- WizardPctUpTT: manually setting a TT of 5.048 mmol is used as a remote +5 nudge on
        // OverviewBolusPercentage, clamped to a max of 100. Same pattern as WizardPctDownTT above.
        if (readyToRun("WizardPctUpTT", 2) && activeTtNear(5.048, 0.0001)) {
            val newPct = (preferences.get(IntKey.OverviewBolusPercentage) + 5).coerceAtMost(100)
            preferences.put(IntKey.OverviewBolusPercentage, newPct)
            cancelCurrentTempTarget()
            sendSms("WizardPctUp: BolusPct=$newPct", noteTag = true)
            addCarePortalNote(String.format(Locale.US, "W%03d%%", newPct), smsText = lastSmsText)
            markRun("WizardPctUpTT")
        }

        // --- MildBoostDownTT: manually setting a TT of 5.052 mmol is used as a remote -0.25 nudge on
        // ApsAutoIsfMildBoostRatio alone (unlike SmbDeliveryDownTT/5.002, which nudges it together with
        // ApsAutoIsfSmbDeliveryBaseline, and stays at its own separate ±0.01 step), clamped to its own
        // min of 0.1 — not a real target. Step widened 0.01 -> 0.05 -> 0.25 on 2026-08-29, alongside the
        // key's own max widening 0.5->1.0 (see ApsAutoIsfMildBoostRatio in DoubleKey.kt). Same
        // pattern/tight 0.0001mmol tolerance as the other settings-nudge TTs above.
        if (readyToRun("MildBoostDownTT", 2) && activeTtNear(5.052, 0.0001)) {
            val newMildBoost = (preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio) - 0.25).coerceAtLeast(0.1)
            preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, newMildBoost)
            cancelCurrentTempTarget()
            sendSms("MildBoostDown: mildBoost=${round(newMildBoost, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("MB", newMildBoost, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("MildBoostDownTT")
        }

        // --- MildBoostUpTT: manually setting a TT of 5.054 mmol is used as a remote +0.25 nudge on
        // ApsAutoIsfMildBoostRatio alone, clamped to its own max of 1.0 (widened from 0.5 on 2026-08-29).
        // Same pattern as MildBoostDownTT above.
        if (readyToRun("MildBoostUpTT", 2) && activeTtNear(5.054, 0.0001)) {
            val newMildBoost = (preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio) + 0.25).coerceAtMost(1.0)
            preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, newMildBoost)
            cancelCurrentTempTarget()
            sendSms("MildBoostUp: mildBoost=${round(newMildBoost, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("MB", newMildBoost, 2, omitLeadingZero = true), smsText = lastSmsText)
            markRun("MildBoostUpTT")
        }

        // --- BoostScaleDownTT / BoostScaleUpTT: remote ±0.25 nudge (widened from ±0.1 -> ±0.05 -> ±0.25,
        // 2026-08-29, per explicit request) on ApsAutoIsfUamBoostScale (Tier 3 UAM Boost's boost_scale
        // multiplier) -- not real targets. Same pattern as MildBoostDownTT/UpTT above. Up is clamped to
        // 2.9, NOT the preference's own nominal max of 3.0: DetermineBasalAutoISF.kt's entry gate
        // requires "boost_scale < 3" -- at exactly 3.0 Tier 3 stops firing entirely, a silent cliff
        // rather than a graceful cap, so 2.9 keeps this control from ever landing on that trap.
        if (readyToRun("BoostScaleDownTT", 2) && activeTtNear(5.182, 0.0001)) {
            val newScale = (preferences.get(DoubleKey.ApsAutoIsfUamBoostScale) - 0.25).coerceAtLeast(0.1)
            preferences.put(DoubleKey.ApsAutoIsfUamBoostScale, newScale)
            cancelCurrentTempTarget()
            sendSms("BoostScaleDown: boost_scale=${round(newScale, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("BS", newScale, 2), smsText = lastSmsText)
            markRun("BoostScaleDownTT")
        }

        if (readyToRun("BoostScaleUpTT", 2) && activeTtNear(5.184, 0.0001)) {
            val newScale = (preferences.get(DoubleKey.ApsAutoIsfUamBoostScale) + 0.25).coerceAtMost(2.9)
            preferences.put(DoubleKey.ApsAutoIsfUamBoostScale, newScale)
            cancelCurrentTempTarget()
            sendSms("BoostScaleUp: boost_scale=${round(newScale, 2)}", noteTag = true)
            addCarePortalNote(compactSettingNote("BS", newScale, 2), smsText = lastSmsText)
            markRun("BoostScaleUpTT")
        }

        // --- BoostMaxDownTT / BoostMaxUpTT: remote ±0.25U nudge on ApsAutoIsfUamBoostMaxBolus (Tier 3's
        // per-SMB boost_bolus_cap setting). Dosing also min's with max_iob/9.5 (1.0U at max_iob 9.5).
        // Not real targets. Same pattern as above.
        if (readyToRun("BoostMaxDownTT", 2) && activeTtNear(5.186, 0.0001)) {
            val newBoostMax = (preferences.get(DoubleKey.ApsAutoIsfUamBoostMaxBolus) - 0.25)
                .coerceIn(DoubleKey.ApsAutoIsfUamBoostMaxBolus.min, DoubleKey.ApsAutoIsfUamBoostMaxBolus.max)
            preferences.put(DoubleKey.ApsAutoIsfUamBoostMaxBolus, newBoostMax)
            cancelCurrentTempTarget()
            sendSms("BoostMaxDown: boost_max=${round(newBoostMax, 2)}U", noteTag = true)
            addCarePortalNote(compactSettingNote("BMx", newBoostMax, 2), smsText = lastSmsText)
            markRun("BoostMaxDownTT")
        }

        if (readyToRun("BoostMaxUpTT", 2) && activeTtNear(5.188, 0.0001)) {
            val newBoostMax = (preferences.get(DoubleKey.ApsAutoIsfUamBoostMaxBolus) + 0.25)
                .coerceIn(DoubleKey.ApsAutoIsfUamBoostMaxBolus.min, DoubleKey.ApsAutoIsfUamBoostMaxBolus.max)
            preferences.put(DoubleKey.ApsAutoIsfUamBoostMaxBolus, newBoostMax)
            cancelCurrentTempTarget()
            sendSms("BoostMaxUp: boost_max=${round(newBoostMax, 2)}U", noteTag = true)
            addCarePortalNote(compactSettingNote("BMx", newBoostMax, 2), smsText = lastSmsText)
            markRun("BoostMaxUpTT")
        }

        // --- BoostIobMaxDownTT / BoostIobMaxUpTT: remote ±5% nudge on ApsAutoIsfUamBoostMaxIobPercent
        // (Tier 3's IOB ceiling, live default 10.0% of max_iob -- e.g. 0.95U at max_iob 9.5) -- not real
        // targets. Same pattern as above. This is the ceiling that was actually binding the 22 Aug 2026
        // real UamBst firing (see the AIV review checklist's item 06), not boost_max, so this is the more
        // relevant of the two boost-strength controls to reach for first.
        if (readyToRun("BoostIobMaxDownTT", 2) && activeTtNear(5.190, 0.0001)) {
            val newIobMaxPct = (preferences.get(DoubleKey.ApsAutoIsfUamBoostMaxIobPercent) - 5.0).coerceAtLeast(1.0)
            preferences.put(DoubleKey.ApsAutoIsfUamBoostMaxIobPercent, newIobMaxPct)
            cancelCurrentTempTarget()
            sendSms("BoostIobMaxDown: boostMaxIOBPercent=${round(newIobMaxPct, 1)}%", noteTag = true)
            addCarePortalNote(compactSettingNote("BIm", newIobMaxPct, 1), smsText = lastSmsText)
            markRun("BoostIobMaxDownTT")
        }

        if (readyToRun("BoostIobMaxUpTT", 2) && activeTtNear(5.192, 0.0001)) {
            val newIobMaxPct = (preferences.get(DoubleKey.ApsAutoIsfUamBoostMaxIobPercent) + 5.0).coerceAtMost(100.0)
            preferences.put(DoubleKey.ApsAutoIsfUamBoostMaxIobPercent, newIobMaxPct)
            cancelCurrentTempTarget()
            sendSms("BoostIobMaxUp: boostMaxIOBPercent=${round(newIobMaxPct, 1)}%", noteTag = true)
            addCarePortalNote(compactSettingNote("BIm", newIobMaxPct, 1), smsText = lastSmsText)
            markRun("BoostIobMaxUpTT")
        }
    }

    private fun batteryAlertSmsTargets(): List<String> =
        preferences.get(StringKey.SmsBattAlertNumbers).split(";")
            .map { it.filterNot(Char::isWhitespace) }
            .filter { it.isNotEmpty() }
            .distinct()

    private fun sendLowStorageSms(note: String, targets: List<String>, noteTimestamp: Long? = null): Boolean {
        val message = if (noteTimestamp == null) note else NoteSmsTexts.tagged(note, noteTimestamp)
        val accepted = targets.count { number ->
            try {
                smsCommunicator.sendSMS(Sms(number, message))
            } catch (error: Exception) {
                aapsLogger.error(LTag.APS, "Could not send low storage SMS", error)
                false
            }
        }
        val result = "Low storage SMS accepted for $accepted of ${targets.size} Battery-alert numbers"
        if (accepted == targets.size) aapsLogger.info(LTag.APS, result) else aapsLogger.warn(LTag.APS, result)
        return accepted > 0
    }

    private var lastLowStorageSmsAttemptAt = 0L

    // KeepAlive also calls this when the loop is disabled or waiting for data.
    @Synchronized
    fun checkLiveLowStorage() {
        if (!isEnabled() || !isRealLoopPhone()) return
        val filesDir = context.filesDir
        if (!filesDir.isDirectory) return
        val freeGiB = filesDir.usableSpace / (1024.0 * 1024.0 * 1024.0)
        val notified = preferences.get(BooleanKey.ApsAutoIsfLowStorageNotified)
        val sent = preferences.get(BooleanKey.ApsAutoIsfLowStorageTargetedSmsSent)
        // Warning under 12 GiB, cleared again from 12.5 GiB (2026-11-21, per explicit request; was 10 and 10.5)
        if (freeGiB >= 12.5) {
            if (notified) {
                preferences.put(BooleanKey.ApsAutoIsfLowStorageNotified, false)
                uiInteraction.dismissNotification(9012)
            }
            if (sent) preferences.put(BooleanKey.ApsAutoIsfLowStorageTargetedSmsSent, false)
            lastLowStorageSmsAttemptAt = 0L
            return
        }
        if (freeGiB >= 12.0 || (notified && sent)) return

        val note = String.format(Locale.US, "StLow %.1fGB free", freeGiB)
        val now = dateUtil.now()
        val noteTimestamp = if (notified) null else NoteTimestampAllocator.next(now)
        val targets = batteryAlertSmsTargets()
        val smsDue = now - lastLowStorageSmsAttemptAt !in 0 until T.mins(15).msecs()
        if (!sent && targets.isNotEmpty() && smsDue) {
            lastLowStorageSmsAttemptAt = now
            if (sendLowStorageSms(note, targets, noteTimestamp)) {
                preferences.put(BooleanKey.ApsAutoIsfLowStorageTargetedSmsSent, true)
            }
        }
        if (noteTimestamp != null) {
            preferences.put(BooleanKey.ApsAutoIsfLowStorageNotified, true)
            uiInteraction.addNotification(id = 9012, text = note, level = Notification.URGENT)
            if (targets.isEmpty()) aapsLogger.warn(LTag.APS, "Low storage SMS skipped: Battery-alert numbers is empty")
            saveCarePortalNote(note, noteTimestamp)
        }
    }

    // Observe completed APS results while the delayed plan is young. No worker, alarm or pump request.
    // Keep the sensor timestamp so re-runs on the same sample can be distinguished in a replay.
    private fun logDelayedCheckInputs(gs: GlucoseStatus, smb: Double) {
        val until = preferences.get(LongKey.DelayedBolusBlockSmbUntil)
        if (until <= 0L) return
        val now = dateUtil.now()
        val elapsed = now - (until - 85L * 60_000L)
        if (elapsed !in 0L..1_200_000L) return
        val hpAt = preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)
        val hp = preferences.get(LongKey.ApsAutoIsfLastCycleHp1MilliMmol)
        val matchingHp = hpAt == gs.date && hpAt > 0L && hpAt == preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)
        // This is a glucose screen only. It never authorises delivery or reserves an APS calculation.
        val age = now - gs.date
        val hpOk = matchingHp && app.aaps.core.objects.wizard.splitHpCheck(hp, hpAt, now) ==
            app.aaps.core.objects.wizard.SplitHpCheck.Allow
        val glucoseOk = age in 0L..300_000L && gs.glucose > 5.0 * 18.0182 &&
            gs.delta > 0.1 * 18.0182 && gs.shortAvgDelta > 0.1 * 18.0182 && gs.longAvgDelta > 0.0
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

    override fun invoke(initiator: String, tempBasalFallback: Boolean) {
        checkLiveLowStorage()
        // MJoff-3 and the tier A switch back only use these while MJ stays on
        if (!checkAutomationState("MJ", "MJ3")) preferences.put(LongNonKey.ApsAutoIsfMoreMjMj3At, 0L)
        else if (preferences.get(LongNonKey.ApsAutoIsfMoreMjMj3At) == 0L) {
            // Not saved (MJ3 from before the update): the "MoreMJ" note of the last 12 hours, if no other MJ note came after it
            val notes = persistenceLayer.getTherapyEventDataFromTime(dateUtil.now() - T.hours(12).msecs(), TE.Type.NOTE, true)
                .filter { it.isValid }.map { it.timestamp to it.note.orEmpty() }
            moreMjMj3AtFromNotes(notes)?.let { preferences.put(LongNonKey.ApsAutoIsfMoreMjMj3At, it) }
        }
        if (!mjTierLimitOn()) preferences.put(LongNonKey.ApsAutoIsfMjStandardSwitchAt, 0L)
        applyMjStandardTierA()
        val stepsCapturedAt = dateUtil.now()
        liveStepsForCycle = if (useLiveStepsOnVirtual()) liveStepsMirror.at(stepsCapturedAt) else null
        val stepsSourceForDisplay = if (useLiveStepsOnVirtual())
            liveStepsForCycle?.source ?: "Live (no fresh sample)" else "Local step sensor"
        val stepsAgeForDisplay = liveStepsForCycle?.let { (stepsCapturedAt - it.timestamp) / 1000 }
        val missingStepsForDisplay = if (useLiveStepsOnVirtual())
            listOf(5, 10, 15, 30, 60, 180).filter { liveStepsForCycle?.steps(it) == null } else emptyList()
        stepsCalculationSummary = "Attempt: ${dateUtil.dateAndTimeString(stepsCapturedAt)}\nSource: $stepsSourceForDisplay\nNo completed calculation yet."
        if (useLiveStepsOnVirtual()) {
            val sample = liveStepsForCycle
            aapsLogger.debug(LTag.APS, "LiveStepsMirror dosing source=${sample?.source ?: "missing"} " +
                "timestamp=${sample?.timestamp} ageMs=${sample?.let { dateUtil.now() - it.timestamp }} " +
                "buckets=${sample?.buckets} missing=${listOf(5, 10, 15, 30, 60, 180).filter { sample?.steps(it) == null }}")
        }
        aapsLogger.debug(LTag.APS, "invoke from $initiator tempBasalFallback: $tempBasalFallback")
        smbDeliveryBoostedThisCycle = false
        lastAPSResult = null
        // 2026-11-22, per explicit request: no longer blanked here. A delayed, split or protein/fat check that ran while this
        // cycle was still working read it as missing and was dropped (Live 22 Nov 19:27, fpu1, while a slow cycle took 1.5 min).
        // The last cycle's value stays until this one writes its own; followUpInsulinCap still refuses anything over 5 min old.
        if (useLiveStepsOnVirtual() && liveStepsForCycle?.hasDosingBuckets() != true) {
            if (liveStepsMissingSince == 0L) liveStepsMissingSince = stepsCapturedAt
            preferences.put(BooleanKey.ActivityMonitorStepsActive, false)
            preferences.put(BooleanKey.ActivityMonitorStepsInactive, false)
            preferences.put(DoubleKey.ActivityMonitorRatio, 1.0)
            // With BG replay on (2026-11-07, per explicit request): the loop phone can be offline for days, so after
            // LIVE_STEPS_REPLAY_FALLBACK_MS without Live steps this loops with 0 steps instead of never looping. No sample
            // means every step bucket reads 0 and the activity monitor stays neutral (ratio 1.0). Step import stays on, and
            // Live's steps are used again as soon as they arrive. With replay off, the skip below stays as it was.
            val replayFallback = preferences.get(BooleanKey.NsClientSimulatorBgReplay) &&
                stepsCapturedAt - liveStepsMissingSince >= LIVE_STEPS_REPLAY_FALLBACK_MS
            if (!replayFallback) {
                aapsLogger.debug(LTag.APS, "LiveStepsMirror: skipping Virtual loop; core step buckets missing or stale")
                stepsCalculationSummary += "\nCalculation skipped: Live steps missing or older than 20 minutes.\nMissing buckets: ${missingStepsForDisplay.joinToString()} min"
                rxBus.send(EventResetOpenAPSGui("Live steps missing or stale; calculation skipped"))
                return
            }
            liveStepsForCycle = null
            val since = dateUtil.timeString(liveStepsMissingSince)
            aapsLogger.debug(LTag.APS, "LiveStepsMirror: Live steps missing since $since; BG replay on, looping with 0 steps")
            stepsCalculationSummary += "\nLive steps missing since $since: looping with 0 steps (BG replay on)."
            if (!liveStepsFallbackNotified) {
                uiInteraction.addNotification(id = 9016, text = "Live steps missing since $since: looping with 0 steps (BG replay on)", level = Notification.NORMAL)
                liveStepsFallbackNotified = true
            }
        } else if (liveStepsMissingSince != 0L) {
            liveStepsMissingSince = 0L
            if (liveStepsFallbackNotified) uiInteraction.dismissNotification(9016)
            liveStepsFallbackNotified = false
        }
        val glucoseStatus = glucoseStatusProvider.glucoseStatusData
        val profile = profileFunction.getProfile()
        val pump = activePlugin.activePump
        if (profile == null) {
            rxBus.send(EventResetOpenAPSGui(rh.gs(app.aaps.core.ui.R.string.no_profile_set)))
            aapsLogger.debug(LTag.APS, rh.gs(app.aaps.core.ui.R.string.no_profile_set))
            return
        }
        if (!isEnabled()) {
            rxBus.send(EventResetOpenAPSGui(rh.gs(R.string.openapsma_disabled)))
            aapsLogger.debug(LTag.APS, rh.gs(R.string.openapsma_disabled))
            return
        }
        if (glucoseStatus == null) {
            rxBus.send(EventResetOpenAPSGui(rh.gs(R.string.openapsma_no_glucose_data)))
            aapsLogger.debug(LTag.APS, rh.gs(R.string.openapsma_no_glucose_data))
            return
        }

        // True while an OvernightDuraRescue temporary Standard-profile switch is still within its 60-min
        // window. OffHighProf/MJrecentCurrProfAcce/NightAcce's switch-to-Low actions check this and yield
        // rather than fight the rescue back down to Low mid-window. Computed once per cycle here since all
        // four sites need the same read.
        val rescueActive = preferences.get(LongKey.ApsAutoIsfOvernightRescueUntil) > dateUtil.now()

        val inputConstraints = ConstraintObject(0.0, aapsLogger) // fake. only for collecting all results

        if (!hardLimits.checkHardLimits(profile.dia, app.aaps.core.ui.R.string.profile_dia, hardLimits.minDia(), hardLimits.maxDia())) return
        if (!hardLimits.checkHardLimits(
                profile.getIcTimeFromMidnight(MidnightUtils.secondsFromMidnight()),
                app.aaps.core.ui.R.string.profile_carbs_ratio_value,
                hardLimits.minIC(),
                hardLimits.maxIC()
            )
        ) return
        if (!hardLimits.checkHardLimits(profile.getIsfMgdl("OpenAPSAutoISFPlugin"), app.aaps.core.ui.R.string.profile_sensitivity_value, HardLimits.MIN_ISF, HardLimits.MAX_ISF)) return
        if (!hardLimits.checkHardLimits(profile.getMaxDailyBasal(), app.aaps.core.ui.R.string.profile_max_daily_basal_value, 0.02, hardLimits.maxBasal())) return
        if (!hardLimits.checkHardLimits(pump.baseBasalRate, app.aaps.core.ui.R.string.current_basal_value, 0.01, hardLimits.maxBasal())) return

        // End of check, start gathering data

        val autoIsfMode = true  //supportsDynamicIsf()  // preferences.get(BooleanKey.ApsUseAutoIsf)
        val smbEnabled = preferences.get(BooleanKey.ApsUseSmb)
        val advancedFiltering = constraintsChecker.isAdvancedFilteringEnabled().also { inputConstraints.copyReasons(it) }.value()

        val now = dateUtil.now()
        val tb = processedTbrEbData.getTempBasalIncludingConvertedExtended(now)
        val currentTemp = CurrentTemp(
            duration = tb?.plannedRemainingMinutes ?: 0,
            rate = tb?.convertedToAbsolute(now, profile) ?: 0.0,
            minutesrunning = tb?.getPassedDurationToTimeInMinutes(now)
        )
        var minBg = hardLimits.verifyHardLimits(Round.roundTo(profile.getTargetLowMgdl(), 0.1), app.aaps.core.ui.R.string.profile_low_target, HardLimits.LIMIT_MIN_BG[0], HardLimits.LIMIT_MIN_BG[1])
        var maxBg = hardLimits.verifyHardLimits(Round.roundTo(profile.getTargetHighMgdl(), 0.1), app.aaps.core.ui.R.string.profile_high_target, HardLimits.LIMIT_MAX_BG[0], HardLimits.LIMIT_MAX_BG[1])
        var targetBg = hardLimits.verifyHardLimits(profile.getTargetMgdl(), app.aaps.core.ui.R.string.temp_target_value, HardLimits.LIMIT_TARGET_BG[0], HardLimits.LIMIT_TARGET_BG[1])
        var isTempTarget = false
        persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())?.takeIf { !isCodedControlTt(it) }?.let { tempTarget ->
            isTempTarget = true
            minBg = hardLimits.verifyHardLimits(tempTarget.lowTarget, app.aaps.core.ui.R.string.temp_target_low_target, HardLimits.LIMIT_TEMP_MIN_BG[0], HardLimits.LIMIT_TEMP_MIN_BG[1])
            maxBg = hardLimits.verifyHardLimits(tempTarget.highTarget, app.aaps.core.ui.R.string.temp_target_high_target, HardLimits.LIMIT_TEMP_MAX_BG[0], HardLimits.LIMIT_TEMP_MAX_BG[1])
            targetBg = hardLimits.verifyHardLimits(tempTarget.target(), app.aaps.core.ui.R.string.temp_target_value, HardLimits.LIMIT_TEMP_TARGET_BG[0], HardLimits.LIMIT_TEMP_TARGET_BG[1])
        }
        // for key AutoISF results assign defaults
        autoIsfValues = AIV(
            timestamp = now,
            acceIsf = 1.0,
            bgIsf = 1.0,
            ppIsf = 1.0,
            driftIsf = 1.0,
            duraIsf = 1.0,
            finalIsf = 1.0,
            iobThEffective = 0.0
        )

        var autosensResult = AutosensResult()
        var variableSensitivity = profile.getProfileIsfMgdl()
        val sens = profile.getIsfMgdl("OpenAPSAutoISFPlugin")

        if (constraintsChecker.isAutosensModeEnabled().value()) {
            val autosensData = iobCobCalculator.getLastAutosensDataWithWaitForCalculationFinish("OpenAPSAutoISFPlugin")
            if (autosensData == null) {
                rxBus.send(EventResetOpenAPSGui(rh.gs(R.string.openaps_no_as_data)))
                return
            }
            autosensResult = autosensData.autosensResult
        } else autosensResult.sensResult = "autosens disabled"
        val iobArray = iobCobCalculator.calculateIobArrayForSMB(autosensResult, preferences.get(BooleanKey.ApsAutoIsfHighTtRaisesSens), preferences.get(UnitDoubleKey.ApsAutoIsfHalfBasalExerciseTarget), isTempTarget)
        val mealData = iobCobCalculator.getMealDataWithWaitingForCalculationFinish()
        val iobData = iobArray[0]
        val profile_percentage = if (profile is ProfileSealed.EPS) profile.value.originalPercentage else 100
        // SMB-block window for the delayed-bolus mechanism REMOVED 2026-09-13 per explicit request:
        // the "Delayed ..." field shown in the Wizard calc note (BolusWizard.kt's alwaysShownCalcInfoNote())
        // is only a PREVIEW computed once at record-creation time, while the REAL delayedProfilePct /
        // recent50Triggered / walkingSoonCutApplied determination is re-derived independently later, inside
        // BolusWizard's own commandQueue.bolus() success callback -- confirmed the two can diverge (profile%
        // /automation state/BG can change in the gap between them), so the note could read "Delayed none"
        // while the real check still silently armed an 85-minute SMB block anyway, with nothing to show it
        // had happened. Given that, the block is no longer applied at all -- microBolusAllowed now depends
        // only on constraintsChecker.isSMBModeEnabled(), same as OpenAPSSMBPlugin. DelayedBolusBlockSmbUntil
        // ITSELF is untouched: BolusWizard.kt still sets it, DelayedBolusWorker.kt still clears it and still
        // delivers/declines the follow-up dose on its own merits, and the ActivityOff automation further
        // down this file still reads it as a plain "is a delayed dose still pending" signal -- only this
        // SMB-blocking consequence of it is gone.
        val microBolusAllowed = constraintsChecker.isSMBModeEnabled(ConstraintObject(tempBasalFallback.not(), aapsLogger)).also { inputConstraints.copyReasons(it) }.value()

        aapsLogger.debug(LTag.APS, "invoke found step counts 5m:$recentSteps5Minutes, 10m:$recentSteps10Minutes, 15m:$recentSteps15Minutes, 30m:$recentSteps30Minutes, 60m:$recentSteps60Minutes")
        consoleError.clear()
        consoleLog.clear()
        val calendar = AppTimeZone.calendar()
        val hour = max(1, calendar.get(Calendar.HOUR_OF_DAY))
        // StepBrakesOff (2026-11-25): HP (HP1) over 7.0 and BG over 8.0 mmol. Set before anything below reads steps.
        val hp1ForStepBrakes = hypoPrediction1Mmol(glucoseStatus.glucose, iobData.iob, glucoseStatus.shortAvgDelta, mealData.mealCOB)
        highFastRiseNow = glucoseStatus.glucose > 153.1 /* 8.5 mmol */ && glucoseStatus.delta >= 3.6 /* 0.2 mmol */ &&
            glucoseStatus.shortAvgDelta >= 2.7 /* 0.15 mmol */
        val hp1Release = hp1ForStepBrakes != null && hp1ForStepBrakes > 7.0 && glucoseStatus.glucose > 144.1 /* 8.0 mmol */
        stepBrakesOffNow = hp1Release || highFastRiseNow
        determineBasalAutoISF.stepBrakesOffNote = when {
            hp1Release      -> "StepBrakesOff (HP ${round(hp1ForStepBrakes ?: 0.0, 1)}, BG ${round(glucoseStatus.glucose / 18.0182, 1)}) "
            highFastRiseNow -> "StepBrakesOff (fast rise ${round(glucoseStatus.delta / 18.0182, 2)}, BG ${round(glucoseStatus.glucose / 18.0182, 1)}) "
            else            -> ""
        }
        val activityRatioRaw = activityMonitor(isTempTarget, glucoseStatus.glucose, targetBg, hour, glucoseStatus.shortAvgDelta)
        // A walking ratio (below 1) is a brake; an inactivity ratio (above 1) is not, so it stays.
        val activityRatio = if (stepBrakesOffNow && activityRatioRaw < 1.0) 1.0 else activityRatioRaw
        if (activityRatio != activityRatioRaw) preferences.put(DoubleKey.ActivityMonitorRatio, activityRatio)
        val activityOutcomeForDisplay = consoleLog.lastOrNull { it.startsWith("Activity monitor") }
        var steps180ForDisplay = 0
        var steps15ForDisplay = 0
        var steps5ForDisplay = 0
        val activityLog = if (consoleLog.size == 0) "Activity Monitor skipped" else consoleLog[0]
        consoleLog.clear()
        var stepActivityDetected = false
        var stepInactivityDetected = false
        if (activityRatio < 1) {
            stepActivityDetected = true
        } else if (activityRatio > 1) {
            stepInactivityDetected = true
        }
        preferences.put(BooleanKey.ActivityMonitorStepsActive, stepActivityDetected)
        preferences.put(BooleanKey.ActivityMonitorStepsInactive, stepInactivityDetected)
        var liveHp2: Double? = null
        if (autoIsfMode) {
            val graphActivity = 100 * iobCobCalculator.calculateFromTreatmentsAndTemps(dateUtil.now(), profile).activity
            liveHp2 = hypoPrediction2Mmol(
                glucoseStatus.glucose,
                glucoseStatus.shortAvgDelta,
                glucoseStatus.longAvgDelta,
                iobData.iob,
                mealData.mealCOB,
                bgAcce
            )
            walkingRiseScaleNow = if (stepBrakesOffNow) 1.0
            else walkingRiseScale(glucoseStatus.glucose, glucoseStatus.delta, glucoseStatus.shortAvgDelta, liveHp2)
            variableSensitivity = autoISF(profile, graphActivity, iobData.activity * 100, iobData.iob, liveHp2, liveStepsForCycle)
            cacheVariableIsf(dateUtil.now(), glucoseStatus.glucose, variableSensitivity)
            val flatNow = glucoseStatus.delta <= 1.8 && glucoseStatus.shortAvgDelta <= 1.8
            duraFlatSince = if (!flatNow) 0L else if (duraFlatSince == 0L) dateUtil.now() else duraFlatSince
        } else duraFlatSince = 0L
        val duraCapActive = autoIsfMode && duraFlatCapApplies(glucoseStatus.glucose, iobData.iob, mealData.mealCOB, dateUtil.now())
        determineBasalAutoISF.duraFlatCapActive = duraCapActive
        // Steps arrow: only a cut counts, so an inactivity ratio above 1 (more insulin) gives 1
        determineBasalAutoISF.stepInsulinMultiplier = if (autoIsfMode) stepInsulinMultiplier.coerceAtLeast(1.0) else 1.0
        // Rule A (2026-10-26): no SMB while HP2 is below the setting, see DetermineBasalAutoISF.hp2NoSmbBelowMmol
        determineBasalAutoISF.hp2NowMmol = liveHp2
        determineBasalAutoISF.hp2NoSmbBelowMmol = preferences.get(DoubleKey.ApsAutoIsfHp2NoSmbBelow)
        // HpBudget and RuleARise (2026-12-08): see DetermineBasalAutoISF.hpBudgetActive / ruleARiseAllowed
        val dayWindow = isTimeBetween(6, 0, 22, 0)
        val noLow60 = (recentLowBgMgdl(60) ?: 999.0) >= 72.1 /* 4.0 mmol */
        val hp2ForBudget = liveHp2
        hpBudgetActiveNow = autoIsfMode && dayWindow && noLow60 && hp2ForBudget != null && hp2ForBudget >= 6.0 &&
            glucoseStatus.delta >= 5.4 /* 0.3 mmol */ && glucoseStatus.shortAvgDelta >= 5.4
        determineBasalAutoISF.hpBudgetActive = hpBudgetActiveNow
        determineBasalAutoISF.ruleARiseAllowed = autoIsfMode && dayWindow && noLow60 &&
            (minutesSinceLastManualBolus() ?: Int.MAX_VALUE) >= 60
        // RiseRelief (2026-12-08): BG >= 8 on a rise before HpBudget, see DetermineBasalAutoISF.riseReliefActive
        riseReliefActiveNow = autoIsfMode && dayWindow && noLow60 && !hpBudgetActiveNow &&
            glucoseStatus.glucose >= 144.1 /* 8.0 mmol */ &&
            glucoseStatus.delta >= 5.4 /* 0.3 mmol */ && glucoseStatus.shortAvgDelta >= 5.4 &&
            hp2ForBudget != null && hp2ForBudget >= determineBasalAutoISF.hp2NoSmbBelowMmol
        determineBasalAutoISF.riseReliefActive = riseReliefActiveNow
        // Mcap (2026-10-26): boluses count in the 30 min SMB cap, see DetermineBasalAutoISF.bolusSum30ForCap
        val mcapOn = preferences.get(BooleanKey.ApsAutoIsfMealBolusInSmbCap)
        determineBasalAutoISF.bolusSum30ForCap = if (mcapOn) normalBolusSum30Min() else 0.0
        // Mcap (2026-10-26): smaller cap for a stronger profile (real ISF values, name only as fallback) and while walking
        // Shower cap (2026-11-19, per explicit request): only in the 15 minutes after Shower12 fired, see DetermineBasalAutoISF
        determineBasalAutoISF.showerMinutesAgo = lastRunTimestamps["Shower12"]?.takeIf { it > 0L }
            ?.let { ((dateUtil.now() - it) / 60_000L).toInt().coerceAtLeast(0) }
        // Morning UAM boost cap (2026-12-15, per explicit request): only read from 03:00 to 11:00, see morningBoostCapU
        determineBasalAutoISF.noStepsSince3Am = isTimeBetween(3, 0, 11, 0) && noStepsSinceThreeAm()
        // Very fast carbs (2026-12-17, per explicit request): the calculator marks the time, the UAM boost stays out for an hour
        determineBasalAutoISF.fastCarbsRecent = preferences.get(LongNonKey.ApsAutoIsfFastCarbsAt)
            .let { it > 0L && dateUtil.now() - it < T.mins(FAST_CARBS_BLOCK_MINUTES.toLong()).msecs() }
        if (mcapOn) {
            // 2026-11-19, per explicit request: while the stuck-high Tier C rescue runs, its stronger profile is the rescue
            // itself, so it does not shrink the cap (Live 19 Nov 10:02-10:08: 186% gave a 1.13 U cap and every SMB was cut to 0).
            val tierCRescue = preferences.get(BooleanKey.ApsAutoIsfStuckHighTierCActive)
            val strength = profileStrengthNow()
            // 2026-11-24: on a confirmed rise walking cuts the cap less (x0.75) or not at all, see walkingRiseScale()
            // PoorAbs (2026-11-24): while it is on, the cap is neither shrunk for profile strength nor cut for walking
            val walkScale = if (poorAbsActive) 1.0 else if (autoIsfMode) walkingRiseScaleNow else 0.5
            val walkingForCap = mcapWalking(recentSteps5Minutes, recentSteps30Minutes) && walkScale < 1.0
            determineBasalAutoISF.smbCap30ForCap = mcapSmbCap30Min(if (tierCRescue || poorAbsActive) 100.0 else strength, walkingForCap, walkScale)
            determineBasalAutoISF.smbCap30Note = ", profile ${strength.roundToInt()}%" + (if (tierCRescue) " Tier C, not cut" else "") +
                (if (walkingForCap) ", walking" + (if (walkScale > 0.5) " x$walkScale rise" else "") else "") +
                (if (walkScale >= 1.0 && mcapWalking(recentSteps5Minutes, recentSteps30Minutes)) ", walking not cut (rise)" else "")
            determineBasalAutoISF.smbCap30Walking = walkingForCap
            determineBasalAutoISF.smbCap30WalkingScale = walkScale
        } else {
            determineBasalAutoISF.smbCap30ForCap = 2.1
            determineBasalAutoISF.smbCap30Note = ""
            determineBasalAutoISF.smbCap30Walking = false
        }
        if (duraCapActive && !duraCapWasActive) addCarePortalNote("DuraCap")
        duraCapWasActive = duraCapActive
        val lastAppStart = preferences.get(LongKey.AppStart)
        val elapsedTimeSinceLastStart = (dateUtil.now() - lastAppStart).milliseconds.inWholeMinutes
        // Tier 3 UAM Boost caution reduction added 2026-09-18 at explicit request, same
        // MJ3/TierC/activity factor as HighDaytimeBrake/BMild/Giv3 -- applied here at the profile
        // construction site (halving boost_scale itself) rather than inside DetermineBasalAutoISF.kt,
        // since boost_scale already arrives there as a plain parameter with no other caution logic to
        // hook into.
        val tier3CautionNotSteps = !checkAutomationState("MJ", "NOMJremains") ||
            profileFunction.getOriginalProfileName() == preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName)
        val tier3CautionFactor = tier3CautionNotSteps || (!stepBrakesOffNow && recentSteps30Minutes > 200)
        // 2026-10-18: the activity factor. The smaller of the two wins, so walking does not halve twice; 0 turns the boost off.
        val tier3Activity = activityFactor(iobData.iob)
        noteActivityFactor(tier3Activity, "ActivityFactorTier3Note")
        val tier3Factor = minOf(if (tier3CautionFactor) 0.5 else 1.0, tier3Activity)
        // Steps arrow: the part of tier3Factor that steps alone caused (steps30 > 200, walking; 0 is high IOB, not steps)
        val tier3FactorNotSteps = minOf(if (tier3CautionNotSteps) 0.5 else 1.0, if (tier3Activity > 0.0) 1.0 else 0.0)
        determineBasalAutoISF.tier3WalkingFactor = if (tier3FactorNotSteps > 0.0 && tier3Factor < tier3FactorNotSteps) tier3Factor / tier3FactorNotSteps else 1.0
        // 2026-11-20, per explicit request: a Tier 3 dose over 1 U is cut by the delayed-dose walking levels, from the loop's own
        // steps (S10 and S15 are 5-minute bins here, as delayedDoseWalkingFactor wants)
        determineBasalAutoISF.tier3StepDoseFactor = if (stepBrakesOffNow) 1.0 else delayedDoseWalkingFactor(
            recentSteps5Minutes, recentSteps10Minutes, recentSteps15Minutes, recentSteps30Minutes, recentSteps60Minutes
        )
        determineBasalAutoISF.stepBrakesOff = stepBrakesOffNow
        val oapsProfile = OapsProfileAutoIsf(
            dia = 0.0, // not used
            min_5m_carbimpact = 0.0, // not used
            max_iob = constraintsChecker.getMaxIOBAllowed().also { inputConstraints.copyReasons(it) }.value(),
            max_daily_basal = profile.getMaxDailyBasal(),
            max_basal = constraintsChecker.getMaxBasalAllowed(profile).also { inputConstraints.copyReasons(it) }.value(),
            min_bg = minBg,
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
            half_basal_exercise_target = preferences.get(UnitDoubleKey.ApsAutoIsfHalfBasalExerciseTarget),
            // mod activity mode
            activity_detection = preferences.get(BooleanKey.ApsActivityDetection),
            recent_steps_5_minutes = recentSteps5Minutes,
            recent_steps_10_minutes = recentSteps10Minutes,
            recent_steps_15_minutes = recentSteps15Minutes,
            recent_steps_30_minutes = recentSteps30Minutes,
            recent_steps_60_minutes = recentSteps60Minutes,
            phone_moved = phone_moved,
            time_since_start = elapsedTimeSinceLastStart,
            now = calendar.get(Calendar.HOUR_OF_DAY),
            // end mod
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
            current_basal = activePlugin.activePump.baseBasalRate,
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
            smb_delivery_ratio_bg_range = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryRatioBgRange),   //smb_delivery_ratio_bg_range was always in mg/dL
            smb_max_range_extension = smbMaxRangeExtension,
            enableSMB_EvenOn_OddOff_always = enableSMB_EvenOn_OddOff_always,
            iob_threshold_percent = iobThresholdPercent,
            profile_percentage = profile_percentage,
            hypo_prediction_2 = liveHp2,
            boostActive = uamBoostActive && tier3Factor > 0.0,
            boost_max = uamBoostMaxBolus,
            boostMaxIOBPercent = uamBoostMaxIobPercent,
            boost_scale = uamBoostScale * tier3Factor,
            Boost_InsulinReq = uamBoostInsulinReqPct
        )
        var sensitivityRatio = 1.0
        // TODO eliminate
        val target_bg = (minBg + maxBg) / 2
        val exerciseModeActive = highTemptargetRaisesSensitivity && isTempTarget && target_bg > normalTarget
        val resistanceModeActive = oapsProfile.low_temptarget_lowers_sensitivity && isTempTarget && target_bg < normalTarget
        if (exerciseModeActive || resistanceModeActive || stepActivityDetected || stepInactivityDetected) {
            if (exerciseModeActive || resistanceModeActive) {
                // w/ target 100, temp target 110 = .89, 120 = 0.8, 140 = 0.67, 160 = .57, and 200 = .44
                // e.g.: Sensitivity ratio set to 0.8 based on temp target of 120; Adjusting basal from 1.65 to 1.35; ISF from 58.9 to 73.6
                //sensitivityRatio = 2/(2+(target_bg-normalTarget)/40);
                val resistanceMax = min(1.5, preferences.get(DoubleKey.AutosensMax))  // additional safety limit
                val c = (mgdlHalfBasalExerciseTarget - normalTarget)
                if (c * (c + target_bg - normalTarget) <= 0.0) {
                    sensitivityRatio = resistanceMax
                } else {
                    sensitivityRatio = c / (c + target_bg - normalTarget)
                    // limit sensitivityRatio to profile.autosens_max (1.2x by default)
                    sensitivityRatio = min(sensitivityRatio, resistanceMax)
                    sensitivityRatio = round(sensitivityRatio, 2)
                    //exerciseRatio = sensitivityRatio
                }
            } else {
                sensitivityRatio = activityRatio
            }
        }
        var iobTH_reduction_ratio = 1.0
        var use_iobTH = false
        if (iobThresholdPercent != 100) {
            iobTH_reduction_ratio = profile_percentage / 100.0 * sensitivityRatio
            use_iobTH = true
        }
        val iobTHtolerance = 130.0
        val iobTHvirtual = iobThresholdPercent * iobTHtolerance / 10000.0 * oapsProfile.max_iob * iobTH_reduction_ratio
        val loopWantedSmb = loop_smb(microBolusAllowed, oapsProfile, iobData.iob, use_iobTH, iobTHvirtual / iobTHtolerance * 100.0)
        (glucoseStatus as? GlucoseStatusAutoIsf)?.let {
            autoIsfValues.glucose = it.glucose
            autoIsfValues.delta = it.delta
            autoIsfValues.shortAvgDelta = it.shortAvgDelta
            autoIsfValues.longAvgDelta = it.longAvgDelta
            autoIsfValues.bgAcceleration = it.bgAcceleration
        }
        val flatBGsDetected = bgQualityCheck.state == BgQualityCheck.State.FLAT
        val smbRatio = determine_varSMBratio(glucoseStatus.glucose.toInt(), target_bg, loopWantedSmb)

        // Extracted 2026-08-24 from BolusGivenMild's own inline `val fire = ...` computation, unchanged
        // in substance -- a pure query (readyToRun()/minutesSinceLast*()/totalIobAt() are all read-only,
        // no markRun() or preference writes happen in here), so it's safe to call this more than once per
        // cycle without consuming BolusGivenMild's own throttle or side effects. Two callers: the
        // BolusGivenMild block below (unchanged behavior) and DetermineBasalAutoISF.kt's determine_basal()
        // call site (as the bmildBasicCriteriaMet parameter, one of two Tier 3 UAM Boost entry triggers
        // alongside bg3BasicCriteriaMet -- see those params' own doc comments for why). Declared here
        // (invoke()'s own top level, before any automation's own if-block) rather than immediately above
        // the BolusGivenMild block itself, so it's also in scope down at the determine_basal() call site
        // much further below -- a local function declared inside another automation's nested if-block
        // would go out of scope the moment that block closes.
        fun bmildBasicCriteriaMet(): Boolean {
            if (!(profile_percentage == 100 && activeTtMgdl() == null
                    && preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)
                    && readyToRun("BolusGivenMild", 5))
            ) return false
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val riseHold = nightRiseHoldsIobLimit(d, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, g)
            val iobNow = totalIobAt(dateUtil.now())
            val iobChange5 = iobNow - totalIobAt(dateUtil.now() - 5 * 60_000L)
            // Switched 2026-08-30 at explicit request from the pure raw/noise channel (rawDelta5MinMgdl/
            // rawDelta1MinMgdl -- Giv-3/bg3 now uses ukfRawMetrics too) to ukfRawMetrics(),
            // the same Kalman-filtered raw-channel helper HP2 (hypoPrediction2Mmol) already relies on
            // throughout this file's real, non-Virtual-gated automations. One call, both values, rather
            // than two independent raw queries. Note: this closes nothing against a SUSTAINED multi-minute
            // sensor artifact -- no smoothing algorithm can tell a held artifact from a held real trend,
            // whether raw, EMA, or Kalman -- it only helps against brief single-sample noise, same
            // category of protection the two-point raw delta already gave, just filtered first.
            val ukfRawForMild = ukfRawMetrics()
            val rawDelta5 = ukfRawForMild.delta5 ?: -9999.0
            val rawDelta1 = ukfRawForMild.delta1 ?: -9999.0
            // While SMBs are stacking (avg gap <=70s), shift the whole band up 10% (x1.10) rather than
            // blocking. The upper cap scales too, so mild and bg3 stay complementary at 14.4*stackK.
            val stackK = if (smbInterval5Sec() <= 70) 1.10 else 1.0
            // See bg3's identical thresholdScale comment above — same reasoning (0.17 reference point),
            // applied to mild's own 0.40 iobChange5 threshold below. Reads the preference directly
            // (rather than the local deliveryBaseline val further down in invoke()) since this function
            // is now declared earlier, before that val exists -- same underlying value either way.
            val thresholdScale = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline) / 0.17
            // rawDelta1's FLOOR is the noisiest single gate here — a single-minute raw sample can dip
            // negative even mid-genuine-rise (observed: rΔ1 -0.28 while Δ/SΔ/rΔ5/IOBΔ5 all confirmed a
            // rise), vetoing an otherwise well-confirmed fire. Below 9.0 mmol that floor is dropped
            // entirely; the UPPER cap (< 14.4*stackK, keeping mild out of bg3's territory) still always
            // applies, so mutual exclusivity with bg3 is preserved either way.
            val rawDelta1FloorOk = g < 162.1 /* 9.0 mmol */ || rawDelta1 >= 4.5 * stackK
            val lastBolusMinMild = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            // 4 Sep 2026 15:30-15:59: BGL 5.5→7.3 after the 13:34 meal, IOBd5 −0.11..+0.10 (leftover
            // IOB decaying), RawUKF5 often 0.73-0.97 (bg3 band). BMild's IOB-rising + raw<0.80 split
            // left nobody to fire; bg3 was GivBlk'd from a 15:11 delivery-suppressed Giv-3 at BGL 5.0.
            // Meal-leftover path: COB>=4 or normal bolus <3h, BGL>=6.0 (was 6.5; 6 Sep 14:00 FastRise
            // sat in the bg3 raw band from 5.0 with IOB not yet rising, and leftover could not unlock
            // until 6.5). Skip IOBΔ5 and the bg3 raw upper cap. 2 Sep 13:07 BMild|UamBst at BGL 5.9 /
            // COB 0 / IOB 0.22 stays blocked.
            // Raised from the usual 6.0mmol floor to 7.0mmol for 60 min after a genuine Alarm-tier hypo
            // (AlarmHypo1/AlarmHypo2, not just any dip -- see ApsAutoIsfLastAlarmHypoAt's own doc comment).
            // iobRising is untouched: a strong IOB-rise this soon after a real alarm-tier hypo without
            // BMild/Boost already being the cause is unlikely, per explicit reasoning. Only mealLeftoverRise
            // gets the raised floor. Added 2026-09-16, per explicit request.
            val recentAlarmHypo = (dateUtil.now() - preferences.get(LongKey.ApsAutoIsfLastAlarmHypoAt)) <= T.mins(60).msecs()
            // 2026-10-08: raised to 6.5 mmol and put back to 6.0 the same day, per explicit request (BMild and Tier 3 respect the SMB
            // offset numbers instead; see DetermineBasalAutoISF.kt).
            val mealLeftoverRiseFloor = if (recentAlarmHypo) 126.1 /* 7.0 mmol */ else 108.1 /* 6.0 mmol */
            val mealLeftoverRise = g >= mealLeftoverRiseFloor
                // 2026-09-26, per explicit request: last-normal-bolus window 180 -> 240 min. A scan of 17 Client-mirrored meals since
                // 14 Sep found 9 late rises (>= 1.0 mmol after the post-meal dip) starting 100-210 min after the entry, mostly with COB
                // already 0; 15 Sep (209 min), 18 Sep (200), 25 Sep (176) and 26 Sep 15:57 (206) fell just past the old 3 h window.
                && (mealData.mealCOB >= 4.0 || lastBolusMinMild < 240)
                && glucoseStatus.shortAvgDelta >= 2.7 /* 0.15 mmol */
            // 2026-10-08, per explicit request: "IOB rising" now counts only the IOB change from boluses and SMBs, not from temp
            // basal, and needs BG >= 6.0 mmol. 8 Oct 16:08 Live: the loop's temp basal climbed 0.6 -> 3.35 U/h with no SMB,
            // total IOB rose 0.015 -> 0.263 in 5 min, that passed the 0.235 U bar (0.40 x 0.10/0.17), and BMild then Tier 3
            // delivered 0.65 U at BG 5.5. iobChange5 (total) still feeds the sub-7.5 delivery ceiling below.
            val bolusIobChange5 = bolusIobAt(dateUtil.now()) - bolusIobAt(dateUtil.now() - 5 * 60_000L)
            // Bar scaled x0.6 (2026-10-08, per explicit request) because it now measures SMB/bolus IOB only: across 190 past BMild
            // firings the SMB part was a median 58% of the total 5-min IOB rise, so 0.40 x 0.6 = 0.24 x baseline/0.17 keeps the
            // sensitivity the path had for SMB-driven rises (about 0.14 U at baseline 0.10).
            val iobRising = bolusIobChange5 > 0.24 * stackK * thresholdScale   // the 6.0 mmol floor that stood here was withdrawn (2026-10-08)
            // Delivery-suppressed OR (smbCount5Min() <= 1 + raw rise, no iobChange5) removed 2026-09-02
            // after Client 13:07 BMild|UamBst 1.20U at BGL 5.9 with IOBd5 only 0.12: that path treated
            // a 5-min SMB gap (normal, and here the near-target zero-SMB hold) as "already need a
            // boosted SMB", then handed it to Tier 3. BMild is IOB-already-rising only, except the
            // meal-leftover path above. True silence (20 min, BG > 6.5, all three deltas) stays
            // BolusGivenMildFailsafe, which does not fire Tier 3.
            // Post-bolus/carb quiet window (was 120 min, or 30 min above 11.0 mmol) REMOVED 2026-09-01
            // at explicit request: BMild / Tier 3 / BolusGiven bg3 must still be able to fire on a
            // confirmed rise even when a recent manual bolus or carb entry would previously have
            // locked them out for up to two hours.
            // Window extended to 02:00 (was end of day/midnight) at explicit request 2026-08-29.
            // isTimeBetween handles the overnight wraparound itself (startMins > endMins), so this
            // correctly covers 08:30 through 23:59 AND 00:00 through 01:59 the same night.
            // 2026-09-02: new pod (<2h) and BG > 9.0 mmol may fire at any hour -- the day window
            // otherwise blocks a post-change high before 08:30 or after 02:00.
            return (isTimeBetween(8, 30, 2, 0) || daytimeGateBypassOk(g) || riseHold)
                && (riseHold || iobRising || mealLeftoverRise) && d >= 5.4 * stackK /* 0.30 mmol; AAPS smoothed-delta confirmation — lowered from 0.35mmol for earlier detection */
                && rawDelta5 >= 5.4 * stackK /* 0.30 mmol — lowered from 0.35mmol for earlier detection */
                && (mealLeftoverRise || rawDelta5 < 14.4 * stackK) /* bg3 owns >= 0.80 unless leftover-meal rise and bg3 did not fire */
                && rawDelta1FloorOk && (mealLeftoverRise || rawDelta1 < 14.4 * stackK) /* same upper band as rawDelta5 */
                && profileFunction.getOriginalProfileName() != preferences.get(StringKey.ApsAutoIsfLowProfileName)   // not on the MJ/night profile (bare name -- see sourceRoleRung()'s 2026-09-14 doc comment)
                && !mjActive()               // and MJ must not be in an active cycle (was: == NOMJremains)
                // Cross-cooldown with bg3: same reasoning as bg3's mirror check above — lastBolusMin/
                // lastCarbMin don't see either automation's own SMB delivery, so without this a bg3 fire's
                // IOB bump could sit inside mild's iobChange5 window and look like a fresh rise. 5 min
                // matches bg3's own self-throttle.
                && readyToRun("BolusGivenBg3", 5)
                // Movement guard: same reasoning as bg3's mirror check above.
                // 2026-11-24, per explicit request: at 10.0 mmol and above, S30 may be up to 500 once walking has
                // stopped (S5 <= 20). 24 Nov 14:07-14:19 Client2: BG 10.5-11.6 rising (Delta ~0.44, meal-leftover
                // path open) with S5 0 but S30 435-474 from an earlier walk, so BMild stayed closed.
                && recentSteps5Minutes <= 20 && recentSteps30Minutes <= (if (g >= 180.2 /* 10.0 mmol */) 500 else 100)
                // Sub-7.5mmol delivery-rate ceiling, added 2026-08-14 after two real hypos (4.4mmol and
                // a sustained 4.5mmol) both traced to this exact mechanism: BG still under 7.5mmol (not
                // genuinely high), a strong rise confirmed, mild fires and keeps re-arming every couple
                // minutes, and iobChange5 climbs well past what the eventual (modest) peak BG actually
                // needed by the time delivery caught up. The existing 10-min/30-min cumulative caps in
                // DetermineBasalAutoISF.kt only trim AFTER the fact; this stops mild from re-arming in
                // the first place once delivery is already running hot while BG hasn't earned it yet.
                // 0.8U/5min is anchored on both real events: episode 1 peaked ~0.91U/5min (this would
                // have trimmed its last few minutes), episode 2 spiked to ~1.7-1.8U/5min in a single
                // cycle (this would have caught it almost immediately). Only applies below 7.5mmol —
                // above that, bg3's own territory takes over and this guard doesn't apply at all. First
                // cut, not yet device-verified against a case that needed the full-strength tier and
                // would have been wrongly capped by this -- watch for that before trusting the number.
                && !(g < 135.1 /* 7.5 mmol */ && iobChange5 > 0.8)
                && (riseHold || iobNow < 2.5)
                // IOB ceiling, added 2026-09-28: mild had no ceiling at all. Real case: Client 28 Sep fired BMild
                // three times in 34 min (08:34/08:58/09:08) -- the third fire went out at IOB ~2.9-3.4U, and BG
                // round-tripped down to a gentle-hypo 4.6mmol ~75-100 min later. 2.5U (not bg3's own flat 2.0U)
                // deliberately leaves headroom: the same Client upload later showed a genuine continued-rise case
                // (11:49-12:00, BGL 6.4->7.5) sitting on ~2.0-2.06U IOB with no automation re-arming at all --
                // a flat 2.0U ceiling here would foreclose a legitimate re-arm in that kind of case too. 2.5 still
                // blocks the 09:08 overstack (IOB was already 2.91U) while leaving BMild able to fire through the
                // ~2.0-2.5U band a genuine ongoing rise can sit in. A fast rise (see nightRiseHoldsIobLimit)
                // keeps this open past 2.5 U and past 02:00.
        }

        // Extracted 2026-09-01 from BolusGiven's inline `val bg3 = ...`, same pure-query pattern as
        // bmildBasicCriteriaMet() above -- readyToRun()/minutesSinceLast*()/totalIobAt() are all
        // read-only, no markRun() or preference writes happen in here. Two callers: the BolusGiven
        // block below (its bg3 branch, still wrapped in that automation's own no-TT outer guard) and
        // determine_basal()'s bg3BasicCriteriaMet param (Tier 3's second entry trigger).
        //
        // Deliberately does NOT require activeTtMgdl() == null. BolusGiven's own action-set still does
        // (it cancels/replaces the TT, switches profile, writes iobTH, etc.), but Tier 3 only needs the
        // rise confirmation -- a TT may already be active (BolusGiven's own 2-min 4.2mmol TT from this
        // same cycle, leftover BMild 5.0mmol TT, eating-soon, etc.) and that shouldn't block the dosing
        // boost. readyToRun("BolusGivenBg3", 5) is included so the TT-independent path still has a
        // 5-min cadence of its own: without it, a TT that blocks BolusGiven from markRun("BolusGiven")
        // would leave this returning true every cycle. The no-TT BolusGiven path already markRuns both
        // "BolusGiven" and "BolusGivenBg3" on a bg3 fire, so this extra check is a no-op there
        // (first fire: never-run = ready; subsequent: both keys consumed together).
        fun bg3BasicCriteriaMet(): Boolean {
            if (!(profile_percentage == 100
                    && preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)
                    && readyToRun("BolusGiven", 5)
                    && readyToRun("BolusGivenBg3", 5))
            ) return false
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val riseHold = nightRiseHoldsIobLimit(d, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, g)
            val iobChange5 = totalIobAt(dateUtil.now()) - totalIobAt(dateUtil.now() - 5 * 60_000L)
            // Same UKF-smoothed raw channel as BMild / HP2 (ukfRawMetrics), not unsmoothed Libre .noise.
            val ukfRawForBg3 = ukfRawMetrics()
            val rawDelta5 = ukfRawForBg3.delta5 ?: -9999.0
            val rawDelta1 = ukfRawForBg3.delta1 ?: -9999.0
            // While SMBs are stacking (avg gap <=70s over the last 5 min), raise the rise bar 10%
            // (x1.10) rather than blocking outright -- the boost can still fire on a strong enough rise.
            val stackK = if (smbInterval5Sec() <= 70) 1.10 else 1.0
            // Keeps the iobChange5 U-thresholds calibrated in real terms as ApsAutoIsfSmbDeliveryBaseline
            // moves. 0.17 is the reference point: the device was actually delivering at 0.17 on
            // 2026-07-22, the data the 0.85/0.40 thresholds were tuned from (commit 347smbcriteriaFixed)
            // -- baseline has since dropped to 0.14 via the DelOff/baseline-preference work, so the same
            // real-world rise now delivers proportionally less insulin per SMB (~x0.82 at 0.14) and
            // would produce a smaller iobChange5 than the tuning assumed. Only applied to the
            // IOB-quantity thresholds; the rawDelta/d mmol thresholds measure glucose movement, not
            // insulin delivered. Reads the preference directly (same reason as bmildBasicCriteriaMet).
            val thresholdScale = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline) / 0.17
            // d/iobChange5 loosened from 0.7mmol/1.00 to 0.60mmol/0.85 (2026-07-24): an incident showed
            // rawDelta5 already unambiguously in bg3's territory (1.17-1.89mmol, well above the 0.8mmol
            // floor) for several straight minutes while d (peaked 0.69mmol) and iobChange5 (peaked 0.93)
            // sat just under the old bar. rawDelta5's own >=0.8mmol floor is unchanged.
            // Same incident also showed rawDelta1 declining through the window even while
            // d/iobChange5/rawDelta5 all confirmed a genuine rise, so bg3's own unconditional >=0.8mmol
            // rawDelta1 floor would STILL have blocked it. Mirrors mild's exact exception: fully dropped
            // below 9.0mmol, reduced to >=0.25mmol (4.5*stackK) at/above it.
            val rawDelta1FloorOkBg3 = g < 162.1 /* 9.0 mmol */ || rawDelta1 >= 4.5 * stackK
            // Delivery-suppressed bypass: if a fast-rise cap has throttled SMB to ~zero (0-1 delivered
            // in the last 5 min) while raw signals are unambiguously still confirming a rise, don't let
            // the resulting stalled/negative iobChange5 -- an artifact of the suppression itself --
            // block the boost. Direct numbers, not stackK-scaled: stackK is provably always 1.0
            // whenever smbCount5Min() <= 1.
            // 4 Sep 15:11 Giv-3: BGL 5.0, Δ −0.08, rawD5 0.83, SMB 0, then 60-min GivBlk ate the
            // real 15:30 rise. This path is for a FastRise-chopped climb (1 Sep 15:32 BGL 6.6+),
            // not a raw bounce at target while the loop line is still falling.
            val deliverySuppressedBg3 = smbCount5Min() <= 1 && rawDelta5 >= 14.4 && rawDelta1 >= 14.4
                && g >= 117.1 /* 6.5 mmol */ && d >= 0.0
            // Fast onset (2026-11-19, per explicit request): a sharp rise from flat, while IOB is still low, stands in for
            // both the IOB-rise test and the long-delta test, which lag such a rise. Live 19 Nov 09:37: Delta 0.65, SDelta
            // 0.50, IOB 0.81, LDelta only 0.25, Tier 3 waited to 09:41. Replay of Live 27 Oct-19 Nov (08:30-24:00): 14
            // episodes, opened 2-6 min earlier in 8, a new Tier 3 in 6 (peaks 9.2-14.5), no BG under 4.0 within 3 h that
            // the current gate would not have had too. IOB < 1.0 dropped 31 Oct 17:38 and 18 Nov 17:58 (both to 3.6).
            // The raw rise (rawDelta5 >= 0.8) below still applies. Not scaled by stackK, as replayed.
            val fastOnsetBg3 = d >= 10.8 /* 0.60 mmol */ && glucoseStatus.shortAvgDelta >= 8.1 /* 0.45 mmol */
                && totalIobAt(dateUtil.now()) < 1.0
            // Window extended 22:00 -> end of day (2026-08-14). Deliberately NOT extended into the
            // 00:00-06:00 overnight guard territory -- see isTimeBetween()'s own doc comment for why
            // endH=0/endM=0 here means "runs to end of day," not "wraps past midnight."
            // Post-bolus/carb quiet window (was 120 min, or 30 min above 11.0 mmol) REMOVED 2026-09-01
            // at explicit request -- same as bmildBasicCriteriaMet. Rise-confirmation gates below are
            // unchanged; this only drops the timing veto after a manual bolus/carb entry.
            // 2026-09-02: new pod (<2h) and BG > 9.0 mmol may fire at any hour, same bypass as BMild.
            // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
            val profileName = profileFunction.getOriginalProfileName()
            return (isTimeBetween(8, 30, 0, 0) || daytimeGateBypassOk(g) || riseHold)
                && ((iobChange5 > 0.85 * stackK * thresholdScale && d >= 10.8 * stackK /* 0.60 mmol */) || deliverySuppressedBg3 || fastOnsetBg3)
                && rawDelta5 >= 14.4 * stackK /* 0.8 mmol */ && rawDelta1FloorOkBg3
                // Upper BG ceiling (was g <= 171.2 / 9.5mmol) REMOVED 2026-08-30: real data showed a
                // sustained 12+mmol plateau where bg3 was the only mechanism strict enough to have
                // helped. bg1/bg2 above have no analogous ceiling (bg2 only has a FLOOR, g >= 180.2).
                && profileName != preferences.get(StringKey.ApsAutoIsfLowProfileName)
                && !mjActive()
                // Cross-cooldown with mild: lastBolusMin/lastCarbMin only track manual boluses
                // (BS.Type.NORMAL), never SMB -- without this, bg3's own IOB bump from a mild fire
                // ~minutes ago could sit inside bg3's next 5-min iobChange5 window.
                && readyToRun("BolusGivenMild", 5)
                && recentSteps5Minutes <= 20 && recentSteps30Minutes <= 100
                // 2026-09-26, per explicit request: the 60-min steps bar is dropped when the last 30 min were quiet
                // (steps30 <= 100). 26 Sep Live 13:08-13:28: steps60 sat at 311 (a few minutes of walking, all of
                // it before 13:08) with steps30 0-73, and this bar alone kept bg3 off for the whole 5.3->9 rise.
                && (recentSteps60Minutes < 300 || recentSteps30Minutes <= 100)
                // longAvgDelta > 0.4 mmol is the smoothed-trend confirmation for the normal
                // iobChange5/d path. The delivery-suppressed/raw path must NOT wait on it: 1 Sep 2026
                // 15:31 meal had rawD5 1.22-2.28 and rawD1 2.5+ from 15:32 with zero SMBs, but LDelta
                // did not clear 0.4 until 15:48 -- the whole steep part of the rise. deliverySuppressed
                // already requires rawD5 AND rawD1 >= 0.8 mmol and smbCount5Min <= 1, which is stricter
                // raw confirmation than LDelta and does not lag it.
                && (deliverySuppressedBg3 || fastOnsetBg3 || glucoseStatus.longAvgDelta > 7.2 /* 0.4 mmol */)
        }

        // Live HP1 cache (2026-09-30, per explicit request): lets BolusWizard's new WizardDropTrendCaution
        // read a recent HP1 value without duplicating hypoPrediction1Mmol()'s own formula outside this
        // plugin -- same cross-module "cache into a preference" pattern already used for
        // ApsAutoIsfLastCycleInsulinReqMilliU (DelayedBolusWorker's own InsReq cap). Unconditional, every
        // cycle, regardless of what any automation below decides.
        run {
            val hp1Now = hypoPrediction1Mmol(glucoseStatus.glucose, iobData.iob, glucoseStatus.shortAvgDelta, mealData.mealCOB)
            preferences.put(LongKey.ApsAutoIsfLastCycleHp1At, 0L)
            if (hp1Now != null && hp1Now.isFinite()) {
                preferences.put(LongKey.ApsAutoIsfLastCycleHp1MilliMmol, (hp1Now * 1000).toLong())
                preferences.put(LongKey.ApsAutoIsfLastCycleHp1At, glucoseStatus.date)
            }
        }

        // The Virtual Pump reacts to recent storage notes from the real-pump phone.
        if (activePlugin.activePump is VirtualPump) {
            val lastHandled = preferences.get(LongKey.ApsAutoIsfLowStorageNsNoteHandledAt)
            val now = dateUtil.now()
            val searchFrom = if (lastHandled > 0L) lastHandled + 1L else now - T.days(7).msecs()
            val receivedNote = persistenceLayer.getTherapyEventDataFromTime(searchFrom, TE.Type.NOTE, false)
                .filter {
                    val note = it.note.orEmpty()
                    it.isValid && it.timestamp > lastHandled && (note.startsWith("StLow ") || note.startsWith("StorageLow "))
                }
                .maxByOrNull { it.timestamp }
            receivedNote?.let {
                val note = it.note ?: return@let
                // The initial recovery scan deliberately reaches back seven days so its cursor can
                // catch up after an install/settings reset. Do not turn an old, already-resolved
                // low-storage Note into a fresh urgent alert on the Virtual Pump phone. Mark it handled
                // either way; only warnings created recently enough to still be actionable are relayed.
                if (it.timestamp >= now - T.hours(1).msecs()) {
                    uiInteraction.addNotification(id = 9012, text = note, level = Notification.URGENT)
                    val targets = batteryAlertSmsTargets()
                    if (targets.isNotEmpty()) sendLowStorageSms(note, targets)
                    addGraphAnnouncement(note)
                }
                preferences.put(LongKey.ApsAutoIsfLowStorageNsNoteHandledAt, it.timestamp)
            }
        }

        // --- SetRole (Note channel): coded-profile-role assignment made in ProfileSwitchDialog on
        // another device (added 2026-08-31). The dialog writes a "SetRole <prefKey>=<profile>" Note; the
        // secondary-NS allowlist (LoadSecondaryBolusCarbsWorker) stores it locally here; this applies it
        // on the loop phone. Slow (~40-70 min) but independent of the fast coded-duration path below --
        // both are idempotent (preferences.put of the same value is a no-op). Cursor-tracked by Note
        // timestamp; each Note applied once, across restarts. Standard/Low base+tier, StandardTierA,
        // and SteroidTier A–F Notes are honoured when <profile> exists in the active store.
        // isRealLoopPhone() gate added 2026-09-11: this is meant to apply ONLY on the loop phone (per
        // the comment above), but had no device check at all -- Client/Virtual would each apply the
        // same relayed role assignment to themselves, the same gap AnyDesk's relay had before its own
        // fix (see isRealLoopPhone()'s doc comment). The cursor still advances on non-loop-phone
        // devices so they don't needlessly re-scan the same window every cycle; they just never apply.
        run {
            if (!isRealLoopPhone()) return@run
            val handledAt = preferences.get(LongKey.ApsAutoIsfSetRoleNoteHandledAt)
            val searchFrom = if (handledAt > 0L) handledAt + 1L else dateUtil.now() - T.days(2).msecs()
            val notes = persistenceLayer.getTherapyEventDataFromTime(searchFrom, TE.Type.NOTE, true)
                .filter { it.isValid && it.timestamp > handledAt }
            for (te in notes) {
                val n = te.note.orEmpty()
                if (!n.startsWith("SetRole ")) continue
                val body = n.removePrefix("SetRole ").trim()
                val eq = body.indexOf('=')
                if (eq <= 0) continue
                val roleKey = setRoleKeyForToken(body.substring(0, eq).trim())
                val profileName = body.substring(eq + 1).trim()
                if (roleKey != null && applySetRole(roleKey, profileName)) {
                    sendSms("SetRole(note): ${roleKey.key} -> $profileName", noteTag = true)
                    addCarePortalNote("RoleSet", smsText = lastSmsText)
                }
            }
            // Advance the cursor to the newest Note in the window regardless of match, so a phone that
            // never receives a SetRole Note doesn't re-scan the same 2-day window every cycle. This fork
            // writes careportal Notes continuously, so the cursor tracks forward from the first invoke.
            notes.lastOrNull()?.let { preferences.put(LongKey.ApsAutoIsfSetRoleNoteHandledAt, it.timestamp) }
        }

        // --- List-code note copy (Note channel), 2026-10-08, per explicit request: a client sends each List 1 / List 2 code twice, as the
        // coded 5-minute TT and as a note "LC<code>@<TT start time>". This is the fallback for a TT that never arrives or is not seen
        // in time. Whichever copy is seen first applies the change (the note by feeding the same direct-code path a pump popup uses),
        // the other is skipped: see claimRelayId().
        applyRelayNotes()

        // --- MJ button-press event relay (Note channel): same shape as SetRole (Note channel) above,
        // gated by ApsAutoIsfUseLiveMjStateOnVirtual instead of isRealLoopPhone() -- VirtualPump only.
        // handleDirectMjUserAction's START/RESTORE branches already write a plain "MJ active"/
        // "NOMJremains" Note on whichever device the real button was pressed on (see that function
        // above); this just watches for those same Notes arriving via normal NS sync and applies the
        // identical local setAutomationState() call once per Note, exactly as if that button had been
        // pressed on THIS device. Deliberately a one-time seed, not a continuous mirror: after this call,
        // Virtual's own existing automations (MJ2old/MJ3old/MJ4/MJ5/MJ6/MoreMJ etc.) evolve the state
        // independently from there, same as always. Does not touch the AIV "MJ" column's own recording
        // path at all -- that is unrelated to this block.
        run {
            if (!useLiveMjStateOnVirtual()) return@run
            val handledAt = preferences.get(LongKey.ApsAutoIsfMjButtonNoteHandledAt)
            val searchFrom = if (handledAt > 0L) handledAt + 1L else dateUtil.now() - T.days(2).msecs()
            val notes = persistenceLayer.getTherapyEventDataFromTime(searchFrom, TE.Type.NOTE, true)
                .filter { it.isValid && it.timestamp > handledAt }
            for (te in notes) {
                val newState = when (te.note.orEmpty()) {
                    "MJ active"   -> "MJ active"
                    "NOMJremains" -> "NOMJremains"
                    // 2026-10-08, per explicit request: the manual List 1 "MJ state" row writes these notes (see MjStateNoMjTT/
                    // MjStateActiveTT/MjStateMj2TT/MjStateMj3TT). 8 Oct Live set MJ3 at 12:25 ("MJs3") but Virtual kept "MJ active"
                    // from the 04:40 button press all evening, so BasalUp stayed closed there.
                    "MJsNO"       -> "NOMJremains"
                    "MJsAc"       -> "MJ active"
                    "MJs2"        -> "MJ2"
                    "MJs3"        -> "MJ3"
                    else          -> null
                } ?: continue
                setAutomationState("MJ", newState)
                sendSms("MJ event relay: $newState")
            }
            notes.lastOrNull()?.let { preferences.put(LongKey.ApsAutoIsfMjButtonNoteHandledAt, it.timestamp) }
        }

        // --- Live battery relay (Note channel), added 2026-09-26 at explicit request: Live's Battery1% block (real loop phone only)
        // writes the CarePortal note "Bt<1%" when its battery reaches 1% and "bat>1" on recovery. Virtual receives both through NS
        // (they are on the keep-list, CodedAutomationNames.isLiveEchoKeptOnVirtual) and mirrors the response: safety profile on
        // Bt<1% plus an urgent notification, back to the Standard role on bat>1 -- only if Virtual is currently on the safety
        // profile, like Live's own BatteryOver1pc guard. Notes older than 30 min are ignored (a stale note must not switch the
        // profile after an install or a first scan). Cursor-tracked like the MJ relay; gated by ApsAutoIsfUseLiveBatteryOnVirtual.
        run {
            if (!useLiveBatteryOnVirtual()) return@run
            val handledAt = preferences.get(LongKey.ApsAutoIsfBatteryNoteHandledAt)
            val searchFrom = if (handledAt > 0L) handledAt + 1L else dateUtil.now() - T.days(2).msecs()
            val notes = persistenceLayer.getTherapyEventDataFromTime(searchFrom, TE.Type.NOTE, true)
                .filter { it.isValid && it.timestamp > handledAt }
            for (te in notes) {
                val fresh = dateUtil.now() - te.timestamp <= T.mins(30).msecs()
                when (te.note.orEmpty().trim()) {
                    "Bt<1%" -> if (fresh) {
                        val safety = preferences.get(StringKey.ApsAutoIsfSafetyProfileName)
                        if (profileFunction.getOriginalProfileName() != safety) switchProfileIfNeeded(safety, 0)
                        uiInteraction.addNotification(id = 9013, text = "Loop phone battery <=1%: Virtual on $safety", level = Notification.URGENT)
                        aapsLogger.info(LTag.APS, "Live battery relay: Bt<1% -> $safety")
                    }
                    "bat>1" -> if (fresh &&
                        profileFunction.getOriginalProfileName() == preferences.get(StringKey.ApsAutoIsfSafetyProfileName)
                    ) {
                        switchToStandardAtSharedTier(0)
                        aapsLogger.info(LTag.APS, "Live battery relay: bat>1 -> Standard")
                    }
                }
            }
            notes.lastOrNull()?.let { preferences.put(LongKey.ApsAutoIsfBatteryNoteHandledAt, it.timestamp) }
        }

        // --- Steroid button-press event relay (Note channel): same shape as the MJ button-press relay
        // above, gated by ApsAutoIsfUseLiveSteroidEventsOnVirtual -- VirtualPump only.
        // handleDirectSteroidUserAction's branches already write a plain Note on whichever device the
        // real button was pressed on: "SteroidsON"/"SteroidsOff" for START_110/TURN_OFF (these two also
        // change the "Steroids" automation state), and "Steroids130"/"Steroids150"/"Steroids190"/
        // "Steroids250" for the INCREASE_x escalation steps -- those four do NOT touch automation state
        // at all (Steroids stays "SteroidsON" the whole ladder); which tier is active is encoded purely
        // by which profile is running. So the on/off pair seeds automation state, same as MJ, while the
        // escalation notes seed a profile switch instead -- the "state" each event actually carries.
        // Deliberately one-time seeds, not a continuous mirror: Virtual's own logic (its own
        // conditionStillMatches rechecks, profile-based tier reads, etc.) continues independently after
        // each seed, same as the MJ relay.
        run {
            if (!useLiveSteroidEventsOnVirtual()) return@run
            val handledAt = preferences.get(LongKey.ApsAutoIsfSteroidButtonNoteHandledAt)
            val searchFrom = if (handledAt > 0L) handledAt + 1L else dateUtil.now() - T.days(2).msecs()
            val notes = persistenceLayer.getTherapyEventDataFromTime(searchFrom, TE.Type.NOTE, true)
                .filter { it.isValid && it.timestamp > handledAt }
            for (te in notes) {
                when (te.note.orEmpty()) {
                    "SteroidsON" -> {
                        setAutomationState("Steroids", "SteroidsON")
                        sendSms("Steroid event relay: SteroidsON")
                    }

                    "SteroidsOff" -> {
                        setAutomationState("Steroids", "Steroids Off")
                        sendSms("Steroid event relay: Steroids Off")
                    }

                    "Steroids130" -> {
                        switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid130ProfileName))
                        sendSms("Steroid event relay: profile -> 130")
                    }

                    "Steroids150" -> {
                        switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid150ProfileName))
                        sendSms("Steroid event relay: profile -> 150")
                    }

                    "Steroids190" -> {
                        switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid190ProfileName))
                        sendSms("Steroid event relay: profile -> 190")
                    }

                    "Steroids300" -> {
                        if (switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid300ProfileName), automation = "Steroid300 relay")) {
                            setAutomationState("Steroids", "SteroidsON")
                            sendSms("Steroid event relay: profile -> 300")
                        }
                    }

                    "Steroids250" -> {
                        switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSteroid250ProfileName))
                        sendSms("Steroid event relay: profile -> 250")
                    }
                }
            }
            notes.lastOrNull()?.let { preferences.put(LongKey.ApsAutoIsfSteroidButtonNoteHandledAt, it.timestamp) }
        }

        // Reverse-direction remote command: the sending device writes the exact Note "ADesk" to its NS;
        // this device's secondary-NS worker records that server revision, and this launches AnyDesk
        // once per revision via launchAnyDeskDirect() (bring to front, no kill, no Tasker).
        // Receipt notes do not claim a remote session is up.
        // Virtual skip added 2026-09-18 at explicit request: Virtual never launches AnyDesk anyway
        // (isRealLoopPhone() already excludes it), so its own receipt note ("AcNS.../AcLT...") was
        // pure noise -- nothing was ever going to happen on this device as a result. Cursor (
        // ApsAutoIsfAnyDeskTaskerHandledAt) still advances unconditionally so Virtual doesn't
        // needlessly re-scan the same command every cycle; it just never writes anything about it.
        run {
            val commandRevision = preferences.get(LongKey.ApsAutoIsfAnyDeskSecondaryCommandAt)
            val handledRevision = preferences.get(LongKey.ApsAutoIsfAnyDeskTaskerHandledAt)
            if (commandRevision > handledRevision) {
                preferences.put(LongKey.ApsAutoIsfAnyDeskTaskerHandledAt, commandRevision)
                val localCommandRevision = preferences.get(LongKey.ApsAutoIsfAnyDeskLocalCommandAt)
                val localTest = localCommandRevision == commandRevision
                if (localCommandRevision != 0L && localCommandRevision <= commandRevision)
                    preferences.put(LongKey.ApsAutoIsfAnyDeskLocalCommandAt, 0L)
                if (activePlugin.activePump !is VirtualPump || config.AAPSCLIENT) {
                    val deviceRole = when {
                        config.AAPSCLIENT -> "C"
                        activePlugin.activePump is VirtualPump -> "V"
                        else -> "R"
                    }
                    // Receipt/dispatch Note only: this handler accepted the command. AdOn/AdMs report
                    // whether AAPS itself resolved and launched AnyDesk. The first five graph characters
                    // preserve both route and receiving device role.
                    val receiptNote = if (localTest)
                        "AcLT$deviceRole local-test receipt"
                    else
                        "AcNS$deviceRole secondary-NS receipt"
                    addCarePortalNote(receiptNote)
                    if (isRealLoopPhone()) {
                        launchAnyDeskDirect()
                        aapsLogger.info(LTag.APS, "$receiptNote; AAPS AnyDesk restart dispatched")
                    } else {
                        aapsLogger.info(LTag.APS, "$receiptNote; not the AnyDesk host, launch skipped")
                    }
                }
            }
        }

        // Declared here, outside the big ApsAutoIsfCustomAutomationsEnabled block below, so it survives
        // past that block's own closing brace -- see its assignment at the BolusGivenMild block's own
        // doc comment (2026-08-27 throttle-reuse fix) for why it must be captured once and reused rather
        // than calling bmildBasicCriteriaMet() again at the determine_basal() call site further down.
        // Stays false (matching bmildBasicCriteriaMet()'s own false-if-disabled behavior) whenever the
        // automations block below doesn't run at all.
        var bmildFiredThisCycle = false
        // Same snapshot pattern for BolusGiven bg3 -> Tier 3. Captured once before BolusGiven's own
        // markRun("BolusGiven") / markRun("BolusGivenBg3"), then reused at determine_basal() -- a
        // second bg3BasicCriteriaMet() call after those markRuns would always return false (the 2026-08-27
        // BMild throttle-reuse bug). Stays false when the automations block doesn't run.
        var bg3FiredThisCycle = false

        // 2026-11-16, per explicit request: List 1 code 5.248 from a Client turns the coded automations on or off (as v4). It is
        // checked here, before the block below, so it can also switch them back on while they are off.
        if (readyToRun("CodedAutomationsToggleTT", 2) && activeTtNear(5.248, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfCustomAutomationsEnabled)
            preferences.put(BooleanKey.ApsAutoIsfCustomAutomationsEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("CodedAutomationsToggle: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("CATg${if (newState) "On" else "Off"}", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("Coded automations toggled", true))
            markRun("CodedAutomationsToggleTT")
        }

        if (preferences.get(BooleanKey.ApsAutoIsfCustomAutomationsEnabled)) {

        // Code port of the "Test" automation (MJ=MJ4). Self-guarding: state change prevents re-fire.
        // 5-min floor throttle (see readyToRun() usage note near its declaration).
        if (readyToRun("MJ4", 5) && checkAutomationState("MJ", "MJ4")) {
            addCarePortalNote("A1")
            setAutomationState("MJ", "NOMJremains")
            markRun("MJ4")
        }

        // Code port of the "Test2" automation (MJ=MJ5): also switches to Current ProfileReal for 30 min.
        if (readyToRun("MJ5", 5) && checkAutomationState("MJ", "MJ5")) {
            addCarePortalNote("A1")
            switchToStandardAtSharedTier(30)
            setAutomationState("MJ", "NOMJremains")
            markRun("MJ5")
        }

        // Code port of the "Test3" automation (MJ=MJ6): validates the state-check -> notification ->
        // state-set mechanics, including the graph-announcement fix (addGraphAnnouncement). Original
        // screenshot's "Min interval (min): 1" is below the 5-min floor now applied across all ported
        // automations that lack their own interval, so this uses 5 rather than 1.
        // Self-guarding: the state-set action moves MJ away from MJ6, so it fires once per cycle
        // that reaches MJ6.
        if (readyToRun("Test3", 5) && checkAutomationState("MJ", "MJ6")) {
            uiInteraction.addNotification(id = 9002, text = "_____Test3", level = Notification.URGENT)
            addGraphAnnouncement("_____Test3")
            // Test3 has no general-broadcast SMS of its own — this call exists purely to test the
            // targeted-numbers mechanism (SmsTest3Numbers) in isolation.
            sendSmsToNumbers("Test3", StringKey.SmsTest3Numbers)
            setAutomationState("MJ", "NOMJremains")
            markRun("Test3")
        }

        // --- MJ2 old: advances MJ state from "MJ active" → MJ2 at 02:10–03:10 AM ---
        if (readyToRun("MJ2old", 5) && checkAutomationState("MJ", "MJ active") && isTimeBetween(2, 10, 3, 10)) {
            sendSms("MJ2", noteTag = true)
            setAutomationState("MJ", "MJ2")
            addCarePortalNote("MJ2", smsText = lastSmsText)
            markRun("MJ2old")
        }

        // --- MJ3 old: advances MJ state from MJ2 → MJ3 at 01:05–02:05 AM ---
        if (readyToRun("MJ3old", 5) && checkAutomationState("MJ", "MJ2") && isTimeBetween(1, 5, 2, 5)) {
            sendSms("MJ3", noteTag = true)
            setAutomationState("MJ", "MJ3")
            addCarePortalNote("MJ3", smsText = lastSmsText)
            markRun("MJ3old")
        }

        // --- MJoff old: exits MJ cycle when MJ3 active ---
        // Block 1: 12:00–21:04 with BGL >= 10.5 mmol. Block 2: midnight 00:00–01:00.
        if (readyToRun("MJoff", 5) && checkAutomationState("MJ", "MJ3")) {
            val g = glucoseStatus.glucose
            val mjB1 = isTimeBetween(12, 0, 21, 4) && g >= 189.2   // 10.5 mmol
            val mjB2 = isTimeBetween(0, 0, 1, 0)
            // Block 3 (2026-12-15, per explicit request): MJ3 from MoreMJ 6 to 12 hours ago, no BG below 4.0 in 6 hours, BG over 6.5
            val mjB3 = mjOffAfterMoreMjDue(dateUtil.now(), preferences.get(LongNonKey.ApsAutoIsfMoreMjMj3At), recentLowBgMgdl(360), g)
            val mjBlock = when { mjB1 -> "1"; mjB2 -> "2"; mjB3 -> "3"; else -> null }
            if (mjBlock != null) {
                sendSms("MJoff [b$mjBlock]: g=${String.format("%.1f", g / 18.016)}", noteTag = true)
                setAutomationState("MJ", "NOMJremains")
                addCarePortalNote("MJoff-$mjBlock", smsText = lastSmsText)
                markRun("MJoff")
                preferences.put(LongNonKey.ApsAutoIsfMoreMjMj3At, 0L)
                mjEndedSwitchBack("MJoff-$mjBlock")
            }
        }

        // --- prepare Set50%: replaces "prepare Set50%0.07 50%" automation ---
        // Precondition guard: profile_percentage == 100. Once the 50% profile switch fires,
        // profile_percentage becomes 50 on the next loop cycle and the block stops running.
        // All 4 blocks also check Profile pct = 100 in the original; the outer guard handles that.
        // 5-min floor throttle added on top of the precondition (see readyToRun() usage note).
        if (profile_percentage == 100 && readyToRun("PrepareSet50", 5)) {
            val g   = glucoseStatus.glucose
            val d   = glucoseStatus.delta
            val sd  = glucoseStatus.shortAvgDelta
            val iob = iobData.iob
            val cob = mealData.mealCOB

            // Block 1 — dual delta confirmation, no carbs
            val p50b1 = g <= 99.1 /* 5.5 */ && d <= -4.50 /* -0.25 */ && sd <= -4.50 && cob == 0.0

            // Block 2 — exercise + IOB risk: moving with significant IOB and falling
            val p50b2 = g <= 99.1 /* 5.5 */ && recentSteps30Minutes >= 300 &&
                cob == 0.0 && iob >= 1.2 && d <= -1.80 /* -0.10 */

            // Block 3 — native fallback: below 5.0 with delta ≤ -0.05 mmol/5 min.
            val p50b3 = g < 90.1 /* 5.0 */ && d <= -0.90 /* -0.05 */

            // Block 4 — pre-sleep: falling into sleep window at higher glucose
            // 2026-12-26, per explicit request: not while the loop's own check suspects compression. 25 Dec 23:05 CompSusp (8.5
            // to 6.9 mmol in 5 min), 23:11 this block at 50% for 360 min, and the halved profile still ran at 02:28 while BG
            // climbed to 10.8. Only this block is guarded: blocks 1 to 3 answer a reading at or under 5.5 mmol, where a real hypo
            // must still be protected even when the sensor may be lain on. This one fires at 7.0 mmol, which is no hypo at all.
            val p50b4 = g <= 126.1 /* 7.0 */ && isTimeBetween(21, 0, 0, 0) &&
                sd <= -1.80 /* -0.10 */ && d <= -3.60 /* -0.20 */ &&
                !compressionSuspectedWithin(dateUtil.now(), 30)

            val p50block = when { p50b1->"1"; p50b2->"2"; p50b3->"3"; p50b4->"4"; else->null }
            if (p50block != null) {
                setBgAccelIsfWeight(0.07)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 50)
                setSmbDeliveryRatio(preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline))   // restore delivery baseline: hypo protection must not
                                            // keep BolusGiven's strengthened SMB delivery
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))   // restore ppWeight baseline
                markSet50FromStandard()   // 2026-11-27: before the drop, see applyCurrentProfileAt100
                startProfilePercentFor(50, 360, set50ProfileName(), "Set50")   // the Low rung (a Steroid profile: two Steroid tiers lower), then 50% for 360 min as usual
                setAutomationState("LowBG", "50recent")
                sendSms("prepare Set50% [b$p50block]: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)}", noteTag = true)
                addCarePortalNote("Set50-$p50block", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "prepare50 block $p50block: g=${String.format("%.1f", g / 18.016)}mmol d=${String.format("%.2f", d / 18.016)} iob=${String.format("%.2f", iob)} cob=${cob.toInt()} steps30=$recentSteps30Minutes")
                markRun("PrepareSet50")
            }
        }

        // --- LowRaw24Cal: after 24 continuous hours with every raw Libre BGL below 10.0mmol,
        // temporarily use slope=0.75 and offset=1.3. The rolling 24-hour condition remains a live
        // requirement throughout the override: loss of coverage or any raw reading >=10.0 reverts it
        // immediately. No hard expiry -- changed 2026-08-19: previously force-reverted after six hours
        // even if the 24h-below-10 condition was still true (an "L10End" note, distinct from "L10Off"
        // for a genuine condition change); that turned out not to be the intended design. Now the
        // override simply stays active/reasserted for as long as the condition keeps holding, extending
        // indefinitely through one continuous low-raw episode, and only ever reverts ("L10Off") when the
        // condition genuinely breaks. The old six-hour-cap/re-arm-latch machinery
        // (ApsAutoIsfLowRaw24OverrideUntil/ApsAutoIsfLowRaw24OverrideArmed) is removed as dead weight --
        // it existed only to stop one continuous episode re-triggering itself every six hours, a concern
        // that no longer applies once there's no expiry to re-trigger from.
        run {
            val below10For24Hours = rawLibreBelowForHours(10.0, 24)
            val overrideActive = preferences.get(BooleanKey.ApsAutoIsfLowRaw24OverrideActive)
            if (overrideActive) {
                if (!below10For24Hours) {
                    preferences.put(BooleanKey.ApsAutoIsfLowRaw24OverrideActive, false)
                    preferences.put(DoubleKey.FslCalSlope, preferences.get(DoubleKey.ApsAutoIsfLibreSlopeOrig))
                    preferences.put(DoubleKey.FslCalOffset, preferences.get(DoubleKey.ApsAutoIsfLibreOffsetOrig))
                    addCarePortalNote("L10Off")
                } else {
                    // Reassert the temporary pair if another settings path changed either live value.
                    if (!fuzzyEquals(preferences.get(DoubleKey.FslCalSlope), 0.75)) preferences.put(DoubleKey.FslCalSlope, 0.75)
                    if (!fuzzyEquals(preferences.get(DoubleKey.FslCalOffset), 1.3)) preferences.put(DoubleKey.FslCalOffset, 1.3)
                }
            } else {
                if (below10For24Hours) {
                    preferences.put(BooleanKey.ApsAutoIsfLowRaw24OverrideActive, true)
                    preferences.put(DoubleKey.FslCalSlope, 0.75)
                    preferences.put(DoubleKey.FslCalOffset, 1.3)
                    addCarePortalNote("L10On")
                }
            }
        }

        // --- OldSensorAdj: Libre special settings for an aging sensor (12-15 days) — swings high/low
        // too easily and isn't compensated by the usual slope/offset calibration. Mirrored at the other
        // end of the sensor's life too (0-3 days): a brand-new sensor has its own settling/compression-
        // artifact inaccuracy, easing back toward normal as it moves away from insertion, same as it
        // eases away from the 12-15 day window as it ages — day 0 (<1 day, the WHOLE first day, no
        // separate <6h sub-tier) mirrors the MOST extreme 14-15 day tier (0.65/1.6), day 1 mirrors 13-14
        // (0.68/1.5), day 2 mirrors 12-13 (0.70/1.45). Tiered FslCalSlope/FslCalOffset override applies
        // by sensor age (no MJ/hypo-state or cannula-age gating).
        // The configured LibreSlope_orig/LibreOffset_orig pair is the explicit baseline. Once outside
        // the 0-3/12-15 day tiers, the live slope/offset are restored to that baseline even if the
        // oldSensorActive latch was lost during restart/import -- but ONLY while ApsAutoIsfOldSensorAdjEnabled
        // is on; with it off this whole mechanism (tier engagement AND baseline restore) is skipped
        // entirely, see that branch's own comment below. No readyToRun throttle — deliberately
        // checked every cycle like DelOff, so day
        // transitions revert promptly; both branches are idempotent so re-checking is harmless.
        //
        // Last UKF-smoothed raw Libre >12.0 mmol — live write every cycle it is seen, BEFORE
        // OldSensorAdj's SensorAge-off / LowRaw24 returns (those used to skip the write). If the live
        // value is not high, a 48h retrospective scan can still set the latch (Virtual after 782 with
        // NS copies that include raw). MoreMJ's 48h OR-path needs this latch.
        // Switched 2026-09-17 from plain raw .noise to ukfRawMetrics() (same smoothed channel BMild/
        // Giv/bg3/HP2 already use) so a single noisy spike or dip can't wrongly flip a genuine-high
        // detection either way -- this call's own doc comment above already promised this would happen.
        run {
            val liveUkfG = ukfRawMetrics().glucose
            if (liveUkfG != null && liveUkfG > 216.2 /* 12.0 mmol raw */) {
                preferences.put(LongKey.ApsAutoIsfLibreOver12Ts, dateUtil.now())
            } else {
                // Retrospective: if the live latch never wrote (SensorAge-off skip before 782,
                // or NS copy with .noise but no current high), scan the last 48h of raw Libre,
                // UKF-smooth the whole window in one pass, and adopt the newest smoothed point
                // >12.0. Throttled to 30 min while still empty.
                val existing = preferences.get(LongKey.ApsAutoIsfLibreOver12Ts)
                val nowMs = dateUtil.now()
                if ((existing == 0L || nowMs - existing > T.hours(48).msecs()) && readyToRun("LibreOver12Backfill", 30)) {
                    val threshold = 12.0 * Constants.MMOLL_TO_MGDL
                    val readings = persistenceLayer
                        .getBgReadingsDataFromTimeToTime(nowMs - T.hours(48).msecs(), nowMs, ascending = false)
                        .filter { it.noise != null && it.noise!! > 10.0 }
                    val smoothed = ukfSmoothing.smoothForDisplay(readings.map { it.timestamp to it.noise!! })
                    val hitIndex = smoothed.indices.firstOrNull { smoothed[it] > threshold }
                    if (hitIndex != null) preferences.put(LongKey.ApsAutoIsfLibreOver12Ts, readings[hitIndex].timestamp)
                    markRun("LibreOver12Backfill")
                }
            }
            // LowRaw24Cal has priority while its temporary six-hour override is active.
            if (preferences.get(BooleanKey.ApsAutoIsfLowRaw24OverrideActive)) return@run
            // Pod >80h or sensor >15 days: turn SensorAge auto off (same List2 5.156 switch).
            // Rearm only after an auto-off, and only when BOTH have recovered (pod<80 AND
            // sensor<=15). OR-rearm would flip-flop: off because pod>80, immediately on because
            // sensor is still <=15. Manual List2 off does not set the latch, so it stays off.
            val podHForAuto = hoursSinceCurrentPodChange()
            val sensorDaysForAuto = hoursSinceLastSensorChange()?.div(24.0)
            val podTooOld = podHForAuto != null && podHForAuto > 80.0
            val sensorTooOld = sensorDaysForAuto != null && sensorDaysForAuto > 15.0
            val podRecovered = podHForAuto != null && podHForAuto < 80.0
            val sensorRecovered = sensorDaysForAuto != null && sensorDaysForAuto <= 15.0
            if (preferences.get(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled)) {
                if (podTooOld || sensorTooOld) {
                    preferences.put(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled, false)
                    preferences.put(BooleanKey.ApsAutoIsfSensorAgeAutoOffLatched, true)
                    if (readyToRun("SensorAgeAutoOff", 60)) {
                        sendSms(
                            "SensorAgeCode: OFF " +
                                "(pod=${podHForAuto?.let { round(it, 1) } ?: "--"}h " +
                                "sensorDays=${sensorDaysForAuto?.let { round(it, 2) } ?: "--"})"
                        )
                        addCarePortalNote("SaAutoOff")
                        markRun("SensorAgeAutoOff")
                    }
                }
            } else if (preferences.get(BooleanKey.ApsAutoIsfSensorAgeAutoOffLatched) && podRecovered && sensorRecovered) {
                preferences.put(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled, true)
                preferences.put(BooleanKey.ApsAutoIsfSensorAgeAutoOffLatched, false)
                if (readyToRun("SensorAgeAutoOn", 60)) {
                    sendSms(
                        "SensorAgeCode: ON " +
                            "(pod=${round(podHForAuto!!, 1)}h sensorDays=${round(sensorDaysForAuto!!, 2)})"
                    )
                    addCarePortalNote("SaAutoOn")
                    markRun("SensorAgeAutoOn")
                }
            }
            val sensorAgeCodeEnabled = preferences.get(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled)
            val oldSensorActive = preferences.get(BooleanKey.ApsAutoIsfOldSensorAdjActive)
            if (!sensorAgeCodeEnabled) {
                // Restore the explicit Libre baseline even if the active latch was lost on restart.
                // 2026-09-03: defer that LS restore while BG is low (<6.0) or falling (delta or
                // SDelta < 0). On 2 Sep Virtual restored baseline at 19:33 mid-descent into the
                // evening hypo — jerking Libre slope/offset during a fall changes the dosing picture
                // at the worst time. SaAutoOff / code-disable can still latch immediately; only the
                // slope/offset write waits until BG is >=6 and not falling.
                val baselineSlope = preferences.get(DoubleKey.ApsAutoIsfLibreSlopeOrig)
                val baselineOffset = preferences.get(DoubleKey.ApsAutoIsfLibreOffsetOrig)
                if (oldSensorActive ||
                    !fuzzyEquals(preferences.get(DoubleKey.FslCalSlope), baselineSlope) ||
                    !fuzzyEquals(preferences.get(DoubleKey.FslCalOffset), baselineOffset)
                ) {
                    val gNow = glucoseStatus.glucose
                    val fallingOrLow = gNow < 108.1 /* 6.0 mmol */ ||
                        glucoseStatus.delta < 0.0 ||
                        glucoseStatus.shortAvgDelta < 0.0
                    if (fallingOrLow) {
                        aapsLogger.info(
                            LTag.APS,
                            "SensorAgeCodeOff LS restore deferred: g=${round(gNow / 18.016, 2)} " +
                                "d=${round(glucoseStatus.delta / 18.016, 2)} " +
                                "sd=${round(glucoseStatus.shortAvgDelta / 18.016, 2)}"
                        )
                    } else {
                        preferences.put(DoubleKey.FslCalSlope, baselineSlope)
                        preferences.put(DoubleKey.FslCalOffset, baselineOffset)
                        preferences.put(BooleanKey.ApsAutoIsfOldSensorAdjActive, false)
                        addCarePortalNote("SensorAgeCodeOff")
                    }
                }
                return@run
            }

            // The LibreOver12Ts latch is still written at the top of this run (MoreMJ's 48h path reads it). Since 2026-10-08 the
            // tier compensation below no longer needs it.

            // Missing sensor age is unknown, never day 0. A null age produces no tier below (other than
            // the NewDay2-by-pod-age fallback just below); if an override was active, the normal
            // restore branch runs rather than keeping/creating Day1.
            val sensorAgeDays = hoursSinceLastSensorChange()?.div(24.0)
            val oldSensorEnabled = preferences.get(BooleanKey.ApsAutoIsfOldSensorAdjEnabled)
            // Tier slopes/offsets are derived from the user's own base Libre slope/offset
            // (ApsAutoIsfLibreSlopeOrig currently 0.72, ApsAutoIsfLibreOffsetOrig currently 1.4) rather
            // than independent hardcoded literals: slope base-0.02/-0.04/-0.07 and offset base+0.05/
            // +0.10/+0.15 for the mild/medium/extreme tiers — so retuning the base shifts all tiers
            // together.
            val libreSlopeOrig = preferences.get(DoubleKey.ApsAutoIsfLibreSlopeOrig)
            val libreOffsetOrig = preferences.get(DoubleKey.ApsAutoIsfLibreOffsetOrig)
            // NewDay2 also fires on pod age alone (cannula age >60h, same threshold OldPod below uses
            // for "pod is old"), OR'd with the normal 1-2 day sensor-age window — same entry criteria as
            // every other tier here (oldSensorEnabled + recentHighBglSeen, checked below) otherwise. A
            // fresh sensor on an aging pod reads the same as an aging sensor for this purpose. Sensor-age
            // wins where it applies (NewDay1/NewDay3/the 11-15 day tiers are untouched by pod age); this
            // OR only widens the NewDay2 window, it never narrows the sensor-age-only tiers.
            val cannulaHoursForTier = hoursSinceCurrentPodChange()
            val newDay2ByPodAge = cannulaHoursForTier != null && cannulaHoursForTier > 60.0
            val oldSensorTier = when {
                sensorAgeDays != null && sensorAgeDays < 1.0                           -> Triple("NewDay1", libreSlopeOrig - 0.07, libreOffsetOrig + 0.15)
                (sensorAgeDays != null && sensorAgeDays >= 1.0 && sensorAgeDays < 2.0)
                    || newDay2ByPodAge                                                 -> Triple("NewDay2", libreSlopeOrig - 0.04, libreOffsetOrig + 0.10)
                // 2026-10-29, per explicit request: NewDay3 runs to the end of day 4 (was < 3.0). 28 Oct was day 4.
                sensorAgeDays != null && sensorAgeDays >= 2.0 && sensorAgeDays < 4.0    -> Triple("NewDay3", libreSlopeOrig - 0.02, libreOffsetOrig + 0.05)
                // Start calendar day 10 after 9 full days (was day 12 / 11.0); same mild adjustment as day 13.
                sensorAgeDays != null && sensorAgeDays >= 9.0 && sensorAgeDays < 13.0   -> Triple("1", libreSlopeOrig - 0.02, libreOffsetOrig + 0.05)
                sensorAgeDays != null && sensorAgeDays >= 13.0 && sensorAgeDays < 14.0  -> Triple("2", libreSlopeOrig - 0.04, libreOffsetOrig + 0.10)
                sensorAgeDays != null && sensorAgeDays >= 14.0 && sensorAgeDays < 15.0  -> Triple("3", libreSlopeOrig - 0.07, libreOffsetOrig + 0.15)
                else -> null
            }
            val oldSensorActiveNow = preferences.get(BooleanKey.ApsAutoIsfOldSensorAdjActive)
            // Diagnostic logging added 2026-08-23 -- this whole block previously had NO visibility into
            // its own decision (unlike almost everything else in this file), which made a real "why is
            // it still 0.72" case on 23 Aug undiagnosable from exported logs alone: every individually
            // checkable precondition (toggle, sensor-age record, recentHighBglSeen) looked satisfied from
            // outside, with nothing to show what the block itself actually computed. Logged every cycle
            // this far in (sensorAgeCodeEnabled true, LowRaw24 not overriding), not just on a tier match,
            // so a "should have engaged but didn't" cycle is visible too, not just successful ones.
            consoleError.add(
                "SensorAge check: sensorAgeDays=${sensorAgeDays?.let { round(it, 3) } ?: "null"} " +
                    "oldSensorTier=${oldSensorTier?.first ?: "none"} oldSensorEnabled=$oldSensorEnabled " +
                    "(liveUkfG=${liveUkfG?.let { round(it / 18.0182, 2) } ?: "null"}mmol, not a tier condition) " +
                    "oldSensorActiveNow=$oldSensorActiveNow currentFslCalSlope=${round(preferences.get(DoubleKey.FslCalSlope), 2)}"
            )
            // Sensor-age calibration is otherwise independent of cannula/pod age (see NewDay2's pod-age
            // OR above for the one exception). It still requires recentHighBglSeen (see above); cannula
            // protections remain in their own pod automations.
            // 2026-10-08, per explicit request: the tier now needs only the sensor age (or the pod age for NewDay2), no longer a
            // UKF raw Libre value above 12.0 mmol in the last 24 hours.
            // 2026-10-29, per explicit request: and a raw spike or a raw dip in the last 6 h (see findRawSpike, findRawDip). Age
            // alone was no good check that the sensor reads wrong, so the code was left off.
            val rawSpikeWindow = rawSpikeWindowOpen() || rawDipWindowOpen()
            if (oldSensorEnabled && oldSensorTier != null && rawSpikeWindow) {
                if (!oldSensorActiveNow) {
                    preferences.put(DoubleKey.ApsAutoIsfFslCalSlopeNormal, preferences.get(DoubleKey.FslCalSlope))
                    preferences.put(DoubleKey.ApsAutoIsfFslCalOffsetNormal, preferences.get(DoubleKey.FslCalOffset))
                    preferences.put(BooleanKey.ApsAutoIsfOldSensorAdjActive, true)
                }
                val (tierLabel, slope, offset) = oldSensorTier
                if (!fuzzyEquals(preferences.get(DoubleKey.FslCalSlope), slope) || !fuzzyEquals(preferences.get(DoubleKey.FslCalOffset), offset)) {
                    preferences.put(DoubleKey.FslCalSlope, slope)
                    preferences.put(DoubleKey.FslCalOffset, offset)
                    addCarePortalNote("OldSensor$tierLabel")
                }
            } else if (oldSensorEnabled) {
                // Toggle is on but no tier currently applies (age outside every tier window, or no
                // recent high-BGL divergence to justify one) -- restore the configured Libre
                // baseline. The old latch alone is insufficient because it can be lost while the
                // live day-3 value (for example 0.70) remains behind.
                val baselineMismatch =
                    !fuzzyEquals(preferences.get(DoubleKey.FslCalSlope), libreSlopeOrig) ||
                        !fuzzyEquals(preferences.get(DoubleKey.FslCalOffset), libreOffsetOrig)
                // 2026-10-29: the raw-spike window now ends a tier on any day, so the restore waits while BG is low (< 6.0) or
                // falling, as the code-off restore above does. A slope change during a fall changes the dosing picture.
                val restoreWaits = baselineMismatch && (glucoseStatus.glucose < 108.1 /* 6.0 mmol */ ||
                    glucoseStatus.delta < 0.0 || glucoseStatus.shortAvgDelta < 0.0)
                if (!restoreWaits) {
                    if (baselineMismatch) {
                        preferences.put(DoubleKey.FslCalSlope, libreSlopeOrig)
                        preferences.put(DoubleKey.FslCalOffset, libreOffsetOrig)
                    }
                    preferences.put(BooleanKey.ApsAutoIsfOldSensorAdjActive, false)
                    if (oldSensorActiveNow || baselineMismatch) addCarePortalNote(if (rawSpikeWindow) "OldSensorOff" else "OldSensorOff spike end")
                }
            }
            // else (oldSensorEnabled == false): fully hands-off by design, reworked 2026-08-25 after
            // a real case where Virtual's live slope kept reverting to the configured 0.68 baseline
            // moments after being set to 0.72 -- this toggle used to gate ONLY tier engagement while
            // the baseline-restore above still ran regardless, so turning it off could never actually
            // stop the revert. Now the toggle covers the whole mechanism: off means neither engaging
            // a tier NOR restoring baseline -- FslCalSlope/FslCalOffset and the OldSensorAdjActive
            // latch are all left exactly as they are, so a live-calibrated or manually-set value
            // persists across cycles instead of being silently reverted. A deliberate consequence: if a
            // tier was left active when this got switched off, its adjusted value now simply stays
            // (no separate cleanup) until something else changes it -- accepted tradeoff, see this
            // toggle's own Settings summary and the design discussion that led here.
        }

        // --- OldPod: notify (graph announcement + SMS) once a pod is over 60h old AND BGL has been
        // continuously over threshold for 2h+ — a sustained-high stretch this far into a pod's life
        // reads as the pod itself failing, not a dosing problem, so this only ever notifies, never
        // touches dosing. "High" is rBGL (raw Libre) > 11.0 mmol OR the AAPS-filtered BGL > 10.0 mmol —
        // an OR so either signal alone can start/hold the sustained-high episode; missing raw data just
        // falls back to the AAPS BGL leg rather than blocking the check. Because "high" is an OR, the
        // episode only RESETS once BOTH legs are simultaneously back at/below their own threshold
        // (De Morgan's law: !(A || B) == !A && !B) — one leg dropping alone isn't enough to clear it.
        // Uses addGraphAnnouncement()
        // (TE.asAnnouncement), not addCarePortalNote() — that's the same "notifications" mechanism used
        // elsewhere (settings-export alerts etc.), which renders on the MAIN graph rather than graph2
        // (where plain TE.Type.NOTE notes went). Fires once per pod (ApsAutoIsfOldPodNotified latch),
        // re-arming only once cannula age drops back under 60h (i.e. a new pod was actually inserted).
        // No readyToRun throttle — checked every cycle like DelOff/OldSensorAdj above, so the "since"
        // timestamp and the latch both react/reset promptly.
        run {
            val cannulaH = hoursSinceCurrentPodChange()
            val podOld = cannulaH != null && cannulaH > 60.0
            val g = glucoseStatus.glucose
            // Switched 2026-09-17 from plain raw .noise to ukfRawMetrics() -- same UKF-smoothed
            // channel as the ApsAutoIsfLibreOver12Ts latch above, so a single noise spike/dip can't
            // wrongly start or reset the 2h "sustained high" clock either.
            val rawG = ukfRawMetrics().glucose
            val highNow = (rawG != null && rawG > 198.2 /* 11.0 mmol raw */) || g > 180.2 /* 10.0 mmol */
            var highSinceTs = preferences.get(LongKey.ApsAutoIsfOldPodHighSinceTs)
            if (highNow) {
                if (highSinceTs == 0L) {
                    highSinceTs = dateUtil.now()
                    preferences.put(LongKey.ApsAutoIsfOldPodHighSinceTs, highSinceTs)
                }
            } else if (highSinceTs != 0L) {
                highSinceTs = 0L
                preferences.put(LongKey.ApsAutoIsfOldPodHighSinceTs, 0L)
            }
            val highSustained = highSinceTs != 0L && (dateUtil.now() - highSinceTs) >= T.hours(2).msecs()
            val notified = preferences.get(BooleanKey.ApsAutoIsfOldPodNotified)
            if (podOld && highSustained && !notified) {
                addGraphAnnouncement("______deadpod2hrs?")
                val deadPodSmsText = "OldPod: pod >60h, BGL >10.0 for 2h+ - change pod"
                sendSms(deadPodSmsText)
                sendSmsToNumbers(deadPodSmsText, StringKey.SmsDeadPodNumbers)
                preferences.put(BooleanKey.ApsAutoIsfOldPodNotified, true)
            } else if (!podOld && notified) {
                preferences.put(BooleanKey.ApsAutoIsfOldPodNotified, false)
            }
        }

        // --- OldPodInsReqBoost (2026-09-12): modestly strengthens SMB delivery when a pod is old
        // (>60h), BGL has been high for 2h+ (the SAME sustained-high episode as OldPod above --
        // reads its ApsAutoIsfOldPodHighSinceTs rather than tracking a second, redundant timer), AND
        // -- the discriminator OldPod2 lacked -- last cycle's insulinReq came back small despite that.
        // Small insulinReq alongside a real, sustained high is the signature of a pod that has
        // physically stopped delivering what it's being told to, rather than an ordinary high that
        // just needs more insulin for an unrelated reason. OldPod2 (disabled, see its own comment
        // further below) applied a flat 130% profile boost on age+BGL alone with no such
        // discriminator and had to be pulled as "too strong" -- almost certainly because it fired on
        // every old-pod high, not just genuine under-delivery. This starts deliberately conservative
        // (1.3x SMB delivery ratio, not the 2x originally floated) pending real data on how often it
        // actually fires and whether it is in fact catching genuine under-delivery. The insulinReq
        // threshold (0.10 * max_iob) is a first estimate, not yet checked against real data -- revisit
        // once this has fired for real. Reads lastCycleInsulinReq (see its own doc comment) since
        // determine_basal() has not run yet this cycle.
        //
        // Reverts on BGL<8mmol AND (falling OR a fresh pod, cannula<6h) -- your original spec --
        // independently of OldPod's own notify latch above: this needs to actually stop boosting, not
        // just stop re-notifying, so it cannot share ApsAutoIsfOldPodNotified (which only clears on a
        // genuinely new pod, not on recovery).
        run {
            val cannulaHBoost = hoursSinceCurrentPodChange()
            val podOldBoost = cannulaHBoost != null && cannulaHBoost > 60.0
            val podFreshBoost = cannulaHBoost != null && cannulaHBoost < 6.0
            val gBoost = glucoseStatus.glucose
            val dBoost = glucoseStatus.delta
            val highSinceTsBoost = preferences.get(LongKey.ApsAutoIsfOldPodHighSinceTs)   // maintained by OldPod above, same episode
            val highSustainedBoost = highSinceTsBoost != 0L && (dateUtil.now() - highSinceTsBoost) >= T.hours(2).msecs()
            val insReqNow = lastCycleInsulinReq
            val lowInsulinReqDespiteHigh = insReqNow != null && insReqNow < 0.10 * oapsProfile.max_iob
            val boostActive = preferences.get(BooleanKey.ApsAutoIsfOldPodInsReqBoostActive)
            if (!boostActive && podOldBoost && highSustainedBoost && lowInsulinReqDespiteHigh) {
                sendSms("OldPodInsReqBoost: cannula ${String.format("%.1f", cannulaHBoost ?: 0.0)}h insulinReq ${String.format("%.2f", insReqNow ?: 0.0)} -> SMB x1.3, TierC", noteTag = true)
                addCarePortalNote("OldPodBst", smsText = lastSmsText)
                preferences.put(BooleanKey.ApsAutoIsfOldPodInsReqBoostActive, true)
            } else if (boostActive && gBoost < 144.1 /* 8.0 mmol */ && (dBoost < 0 || podFreshBoost)) {
                setSmbDeliveryRatio(preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline))
                sendSms("OldPodInsReqBoost off: BGL ${String.format("%.1f", gBoost / 18.016)}", noteTag = true)
                addCarePortalNote("OldPodBstOff", smsText = lastSmsText)
                preferences.put(BooleanKey.ApsAutoIsfOldPodInsReqBoostActive, false)
            }
            // Re-assert every cycle while active, regardless of which branch above fired this cycle --
            // several OTHER automations (Usual2forTH70, CarbsTHoff, various "restore baseline" recovery
            // blocks) write the same ApsAutoIsfSmbDeliveryRatio/profile unconditionally on their own
            // routine triggers, with no awareness of this latch, and would otherwise silently undo the
            // boost without ever going through the revert check above -- the latch would still read
            // true while the actual ratio quietly reverted underneath it. Re-reads the preference fresh
            // (not the `boostActive` val captured above, which predates the branches) so a same-cycle
            // activation is applied immediately rather than waiting a full extra cycle.
            //
            // Fixed 2026-09-12: this reassert ran unconditionally every cycle, INCLUDING cycles where
            // BMild/BolusGiven bg3/HiBrk had just set their own boosted ratio and started their own TT
            // later in this same invoke() (this block sits earlier in file order, ~line 3437 vs BMild's
            // ~5518). Their boost would win for exactly the one cycle it fired, then get silently
            // stomped back to baseline*1.3 the very next cycle by this block running first -- BMild's
            // note/SMS would fire every time (its own logic never saw this latch) but the ratio (and by
            // extension any visible dosing effect) never actually held. Confirmed 12 Sep 2026: BMild
            // fired repeatedly per careportal notes with zero visible change to smb_delivery_ratio or
            // TT-driven behavior. Every one of those TT-owning boosts marks its territory with an active
            // TT (this automation never sets one of its own), so skipping the reassert whenever a TT is
            // active lets them win for their own duration without weakening OldPodInsReqBoost's own
            // purpose -- it resumes reasserting the instant their TT clears.
            // 2026-11-14, per explicit request (12 Nov Dubai, 14:17-17:14: ~170 Profile150 switches, one per cycle):
            // switchProfileIfNeeded() always writes a switch, so only switch when Standard110 is not already running; and
            // yield the profile part for 35 min after LowBgTierAReset acted (recent-low caution wins over this rescue,
            // as for LowBgTierAReset itself). The SMB x1.3 part still applies; DelOff now leaves it alone while active.
            if (preferences.get(BooleanKey.ApsAutoIsfOldPodInsReqBoostActive) && activeTtMgdl() == null) {
                setSmbDeliveryRatio(preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline) * 1.3)
                val oldPodProfile = preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName)
                val lowBgResetRecent = !readyToRun("LowBgTierAReset", 35)
                // 2026-11-28, per explicit request: no switch to Standard110 while a Steroid profile runs (the SMB x1.3 still applies)
                if (!lowBgResetRecent && oldPodProfile.isNotBlank() && profileFunction.getOriginalProfileName() != oldPodProfile &&
                    !steroidManaged())
                    switchProfileIfNeeded(oldPodProfile)
            }
        }

        // --- SensorAgeToggleTT: manually setting a TT of 5.06 mmol is used as a remote toggle for the
        // OldSensorAdj enable switch (ApsAutoIsfOldSensorAdjEnabled) — not a real target. Flips the
        // switch, then immediately cancels the TT so it never actually affects dosing. activeTtNear()
        // (not a hand-rolled mg/dL literal) is deliberate here — see its own doc comment on why the
        // exact mmol->mg/dL conversion constant matters for matching a manually-set TT. Tight 0.001mmol
        // tolerance (not the old 0.02) — this now sits in a cluster with SmbDeliveryDownTT (5.02),
        // SmbDeliveryUpTT (5.04), and BoostToggleTT (5.08), all only 0.02mmol apart from their
        // neighbors, so a loose tolerance would make adjacent windows overlap. Small throttle purely as
        // a defense against double-toggling if the cancel hasn't fully propagated by the next cycle —
        // the cancel itself is what actually prevents re-firing in normal operation.
        if (readyToRun("SensorAgeToggleTT", 2) && activeTtNear(5.006, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfOldSensorAdjEnabled)
            preferences.put(BooleanKey.ApsAutoIsfOldSensorAdjEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("SensorAgeToggle: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("STg${if (newState) "On" else "Off"}", smsText = lastSmsText)
            markRun("SensorAgeToggleTT")
        }

        // --- BoostToggleTT: manually setting a TT of 5.08 mmol is used as a remote toggle for
        // ApsAutoIsfBoostAutomationsEnabled (the combined master switch for BolusGiven bg1/2/3 and
        // BolusGivenMild) — not a real target. Same pattern and same tight 0.001mmol tolerance as
        // SensorAgeToggleTT above (see its comment for why).
        if (readyToRun("BoostToggleTT", 2) && activeTtNear(5.008, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)
            preferences.put(BooleanKey.ApsAutoIsfBoostAutomationsEnabled, newState)
            cancelCurrentTempTarget()
            sendSms("BoostToggle: ${if (newState) "ON" else "OFF"}", noteTag = true)
            addCarePortalNote("BTg${if (newState) "On" else "Off"}", smsText = lastSmsText)
            markRun("BoostToggleTT")
        }

        applyRemoteWeightAndOffsetActions(glucoseStatus)

        // Automatically clear TOD offsets when their sign no longer suits the current MJ/HP2 state.
        // The NOMJ condition is the exact automation state MJ=NOMJremains. A missing HP2 does not
        // satisfy HP2 < 4.0; the MJ-state part of either rule can still clear the applicable offsets.
        //
        // Sustained-duration requirement (todOffsetNegClearSince/PosClearSince, >=10 consecutive
        // minutes) and a cooldown (readyToRun, 30min) added after 2026-08-13/14 real Client data showed
        // HP2 crosses 5.0 in ~20% of ordinary cycles, and this block previously had neither -- a single
        // momentary HP2 dip was enough to instantly wipe every hand-tuned TOD offset (confirmed via a
        // real logged "TOD0 HP2=4.98<5.0" event, no repeat evidence of the other two branches firing).
        // Also lowered the HP2 threshold 5.0 -> 4.0 as a smaller ask on its own -- both changes are
        // deliberately independent fixes (duration/cooldown protects against all three OR'd triggers;
        // the threshold change only narrows the HP2 one), neither is a substitute for the other. Both
        // thresholds (10min sustain, 30min cooldown) are a first cut, not yet validated against a real
        // case that actually needed a genuine reset -- watch for whether a real hypo-relevant reset gets
        // meaningfully delayed by the 10min wait before trusting these numbers.
        //
        // Both HP2 threshold checks (not the NOMJ/StepsHigh/StepsLow branches) also now require
        // todResetSdeltaMmol < 0.1 -- an HP2 crossing while BG is still actively rising is a self-
        // correcting blip, not a genuine sustained low/high; requiring delta to have flattened first
        // keeps the sustained-duration timer from starting on those blips.
        //
        // StepsLow/StepsHigh used to read an external "Steps" automation state (declared by this
        // file's own bootstrap, but never written by anything here -- confirmed genuinely owned by a
        // native Automation-tab action). 2026-08-22: found that action was itself always suppressed by
        // the coded-automation title-matching mechanism in AutomationPlugin.kt (every native title on
        // this device duplicates a coded one), so "Steps" was never actually being kept live by
        // anything -- reading it here would only ever see a frozen, stale value. Replaced with a direct
        // step-count threshold instead, removing the external dependency entirely. Thresholds chosen to
        // match this file's own established low/high-activity conventions used elsewhere (not a new
        // guess): <=200 steps/60min is the repeated "quiet/inactive" cutoff throughout activityMonitor()
        // and MoreMJ; >=1000 steps/60min is the repeated "sustained activity/exercise" cutoff used by
        // AlarmHypo2, StepsSteroidsOff, and the high-BG-rising block above. Not verified against
        // whatever the original native automation's own exact numbers were (no longer recoverable, since
        // that automation no longer runs) -- revisit if real data suggests these don't match intent.
        val nomjRemains = checkAutomationState("MJ", "NOMJremains")
        val todResetHp = hypoPrediction2Mmol(
            glucoseStatus.glucose,
            glucoseStatus.shortAvgDelta,
            glucoseStatus.longAvgDelta,
            iobData.iob,
            mealData.mealCOB,
            bgAcce
        )
        // Same mmol conversion hypoPrediction2Mmol() uses internally for its own sdeltaMmol -- required
        // alongside both HP2 threshold checks below so a momentary HP2 crossing while BG is still
        // actively rising doesn't clear offsets on its own; BG needs to actually be flat/falling
        // (negative branch) or have stopped rising (positive branch) too.
        val todResetSdeltaMmol = glucoseStatus.shortAvgDelta / 18.0182
        val todOffsetKeys = listOf(
            DoubleKey.ApsAutoIsfTodOffset0002,
            DoubleKey.ApsAutoIsfTodOffset0204,
            DoubleKey.ApsAutoIsfTodOffset0406,
            DoubleKey.ApsAutoIsfTodOffset0609,
            DoubleKey.ApsAutoIsfTodOffset0912,
            DoubleKey.ApsAutoIsfTodOffset1218,
            DoubleKey.ApsAutoIsfTodOffset1822,
            DoubleKey.ApsAutoIsfTodOffset2200
        )
        val stepsLow = recentSteps60Minutes <= 200
        val stepsHigh = recentSteps60Minutes >= 1000 || recentSteps180Minutes >= 1000  // or S180 >= 1000 (2026-11-22, per explicit request)
        val clearNegativeTodOffsetsNow = !nomjRemains || (todResetHp != null && todResetHp < 4.0 && todResetSdeltaMmol < 0.1) || stepsHigh
        // A positive TOD offset delays/limits SMB, so remove that protection only when every
        // permissive signal agrees. Missing HP2 deliberately fails closed and preserves the offset.
        val clearPositiveTodOffsetsNow = nomjRemains && stepsLow && todResetHp != null && todResetHp > 6.0 && todResetSdeltaMmol < 0.1

        if (clearNegativeTodOffsetsNow) {
            if (todOffsetNegClearSince == 0L) todOffsetNegClearSince = dateUtil.now()
        } else {
            todOffsetNegClearSince = 0L
        }
        if (clearPositiveTodOffsetsNow) {
            if (todOffsetPosClearSince == 0L) todOffsetPosClearSince = dateUtil.now()
        } else {
            todOffsetPosClearSince = 0L
        }
        val todOffsetSustainMs = T.mins(10).msecs()
        val clearNegativeTodOffsets = todOffsetNegClearSince != 0L && dateUtil.now() - todOffsetNegClearSince >= todOffsetSustainMs
        val clearPositiveTodOffsets = todOffsetPosClearSince != 0L && dateUtil.now() - todOffsetPosClearSince >= todOffsetSustainMs

        val resetTodOffsets = todOffsetKeys.filter { key ->
            val value = preferences.get(key)
            (value < 0.0 && clearNegativeTodOffsets) || (value > 0.0 && clearPositiveTodOffsets)
        }
        if (resetTodOffsets.isNotEmpty() && readyToRun("TodOffsetsZero", 30)) {
            val resettingPositive = resetTodOffsets.any { preferences.get(it) > 0.0 }
            val resettingNegative = resetTodOffsets.any { preferences.get(it) < 0.0 }
            val resetValues = resetTodOffsets.joinToString(",") { key ->
                "${key.name}=${round(preferences.get(key), 2)}"
            }
            resetTodOffsets.forEach { key -> preferences.put(key, 0.0) }
            val reason = when {
                clearPositiveTodOffsets && resettingPositive ->
                    "NOMJremains+StepsLow+HP2=${round(todResetHp ?: 0.0, 2)}>6.0+SD=${round(todResetSdeltaMmol, 2)}<0.1"
                stepsHigh && resettingNegative -> "StepsHigh"
                !nomjRemains -> "NOT_NOMJremains"
                else -> "HP2=${round(todResetHp ?: 0.0, 2)}<4.0+SD=${round(todResetSdeltaMmol, 2)}<0.1"
            }
            sendSms("TodOffsetsZero: $reason; $resetValues", noteTag = true)
            addCarePortalNote("TOD0 $reason", smsText = lastSmsText)
            markRun("TodOffsetsZero")
        }

        applyRemoteDisplayAndRoleActions()

        applyRemoteWizardAndBoostActions()

        // --- GentleHypoRiskOver4.5: escalates from prepare50 state (weight 0.07) to Skittles state (0.02) ---
        // Guard: acce weight 0.03–0.08 (only fires when prepare50 is active; Skittles weight 0.02 falls below).
        // 30-min throttle via readyToRun/markRun. Uses UKF-smoothed raw/noise CGM for additional safety checks.
        if (readyToRun("GentleHypoRisk", 30)) {
            val acceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            // 07:30-22:00 gate REMOVED so this also runs overnight -- same reasoning as AlarmHypo1 below:
            // the value of running it at 03:00 is the acce/iobTH protective drop below, not the alert,
            // and the alert is silenced in quiet hours instead (see gentleHypoQuiet). The acceW 0.03-0.08
            // band is deliberately left alone: it is what makes this a staged alarm, firing only once
            // something else has already dropped acce, and is intended behaviour rather than an oversight.
            val gentleHypoQuiet = isTimeBetween(22, 0, 7, 30)
            if (acceW > 0.03 && acceW <= 0.08) {
                val g    = glucoseStatus.glucose
                val d    = glucoseStatus.delta
                val sd   = glucoseStatus.shortAvgDelta
                val ukfRaw = ukfRawMetrics()
                val (ukfG, ukfD1, ukfD5) = ukfRaw
                val hp = hypoPrediction2Mmol(g, sd, glucoseStatus.longAvgDelta, iobData.iob, mealData.mealCOB, bgAcce, ukfRaw)

                // Block 1: AAPS BGL ≤ 5.3 + raw BGL ≤ 4.0 + OR(raw ≤ 3.5, raw-1min < 0, raw-5min < 0)
                val ukfLow = ukfG != null && ukfG <= 72.1 /* 4.0 mmol */
                val ukfOr1 = (ukfG != null && ukfG <= 63.1 /* 3.5 */) ||
                    (ukfD1 != null && ukfD1 < 0.0) ||
                    (ukfD5 != null && ukfD5 < 0.0)
                val ghB1 = g <= 95.5 /* 5.3 */ && ukfLow && ukfOr1

                // Block 2: AAPS BGL ≤ 5.5 + profile=50% + delta ≤ -0.3 + sdelta ≤ -0.2 + raw fallback OR
                // Note: d ≤ -0.3 already implies d ≤ 0.0, so the OR's AAPS-delta arm is always satisfied.
                val ukfOr2 = (ukfG != null && ukfG <= 63.1 /* 3.5 */) ||
                    d <= 0.0 ||
                    (ukfD5 != null && ukfD5 <= 0.0)
                val ghB2 = g <= 99.1 /* 5.5 */ && profile_percentage == 50 &&
                    d <= -5.40 /* -0.30 */ && sd <= -3.60 /* -0.20 */ && ukfOr2

                // Block 3: the same hypo-prediction shown as HP2, using GentleHypo's UKF raw 5-minute
                // delta so every raw-derived input in this automation comes from one consistent source.
                val ghB3 = hp != null && hp <= 4.1

                val ghBlock = when { ghB1 -> "1"; ghB2 -> "2"; ghB3 -> "HP2"; else -> null }

                // Extra gate on top of the above (does not replace it): only actually fire if
                // UKF raw glucose < 4.0 mmol OR HP2 <= 4.1 OR step60 > 200, AND UKF raw delta-1min <= 0,
                // AND UKF raw delta-5min <= 0.
                val ghExtraLow = (ukfG != null && ukfG < 72.1 /* 4.0 mmol */) ||
                    (hp != null && hp <= 4.1) || recentSteps60Minutes > 200
                val ghExtraD1  = ukfD1 != null && ukfD1 <= 0.0
                val ghExtraD5  = ukfD5 != null && ukfD5 <= 0.0
                val ghExtraOk  = ghExtraLow && ghExtraD1 && ghExtraD5

                if (ghBlock != null && ghExtraOk) {
                    setBgAccelIsfWeight(0.02)
                    preferences.put(IntKey.ApsAutoIsfIobThPercent, 50)
                    val ghSmsText = "GentleHypoRisk [b$ghBlock]: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)}" +
                        " UKFrawG=${ukfG?.let { String.format("%.1f", it / 18.016) } ?: "--"}" +
                        " UKFrawD1=${ukfD1?.let { String.format("%.2f", it / 18.016) } ?: "--"}" +
                        " UKFrawD5=${ukfD5?.let { String.format("%.2f", it / 18.016) } ?: "--"}" +
                        " HP2=${hp?.let { String.format("%.1f", it) } ?: "--"}" +
                        " iob=${String.format("%.2f", iobData.iob)}"
                    // Silenced in quiet hours (see gentleHypoQuiet above) -- enacted either way, so the
                    // acce/iobTH changes below still happen overnight.
                    if (!gentleHypoQuiet) {
                        if (g <= 6.0 * GlucoseUnit.MMOLL_TO_MGDL && mealData.mealCOB <= 9.0) {
                            sendSms(ghSmsText)
                            sendSmsToNumbers(ghSmsText, StringKey.SmsGentleHypoAlertNumbers)
                        }
                        uiInteraction.addNotification(id = 9001, text = "GentleHypoRisk G5 [b$ghBlock]: g=${String.format("%.1f", g / 18.016)}mmol", level = Notification.URGENT)
                    }
                    addGraphAnnouncement("G")
                    addCarePortalNote("Gntl5")
                    markRun("GentleHypoRisk")
                    aapsLogger.debug(LTag.APS, "GentleHypoRisk block $ghBlock: g=${String.format("%.1f", g / 18.016)}mmol d=${String.format("%.2f", d / 18.016)} acceW=$acceW UKFrawG=${ukfG?.let { String.format("%.1f", it / 18.016) }} UKFrawD1=${ukfD1?.let { String.format("%.2f", it / 18.016) }} UKFrawD5=${ukfD5?.let { String.format("%.2f", it / 18.016) }} HP2=${hp?.let { String.format("%.1f", it) }}")
                }
            }
        }

        // --- PP50.Off: replaces "PP50.Off CurrProfReal 70_0.70 0.35" automation ---
        // Exits the 50% prepare state: restores full profile, resets acce weight, clears LowBG=50recent.
        // Guard: LowBG=50recent state must be set; firing sets LowBG=NO50rec so it won't re-trigger.
        // 5-min floor throttle added on top of the state guard (see readyToRun() usage note).
        if (readyToRun("PP50Off", 5) && checkAutomationState("LowBG", "50recent")) {
            val g   = glucoseStatus.glucose
            val d   = glucoseStatus.delta
            val sd  = glucoseStatus.shortAvgDelta
            val ld  = glucoseStatus.longAvgDelta
            val iob = iobData.iob
            val cob = mealData.mealCOB
            val cannulaH = hoursSinceLastCannulaChange() ?: 0.0
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            val acceWeight = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)

            // Daytime window: 01:01 – 22:00. Overnight window: 22:00 – 01:00.
            val isDaytime  = isTimeBetween(1, 1, 22, 0)
            val isOvernight = isTimeBetween(22, 0, 1, 0)

            // Block 1 — core recovery: any stabilisation above 6.0 during daytime
            val p50b1 = isDaytime && g >= 108.1 /* 6.0 */ && d > -1.80 /* -0.10 */ &&
                sd > -3.60 /* -0.20 */ && ld > -7.21 /* -0.40 */

            // Block 2 — fast active rise, cannula verified, daytime
            val p50b2 = isDaytime && g >= 108.1 && d > 5.40 /* 0.30 */ &&
                sd > 5.40 && cannulaH >= 3.0

            // Block 3 — treated hypo: carbs active + recent bolus + positive trend, cannula verified, daytime
            val p50b3 = isDaytime && g >= 108.1 && cob > 0.0 && lastBolusMin <= 30 &&
                d > 0.90 /* 0.05 */ && sd > 0.90 && ld > 0.90 && cannulaH >= 3.0

            // Block 4 — IOB threat resolved: minimal IOB + positive trend + cannula verified, daytime
            val p50b4 = isDaytime && g >= 108.1 && iob <= 0.5 &&
                d > 0.90 && sd > 0.90 && ld > 0.90 && cannulaH >= 3.0

            // Block 5 — overnight: tighter glucose floor (6.5), positive trend
            val p50b5 = isOvernight && g >= 117.1 /* 6.5 */ && d > 0.90 && sd > 0.90 && ld > 0.90

            // Block 6 — acce weight gate: weight <= 0.1 means prepare50/alarm has fired; catch via weight flag
            val p50b6 = acceWeight <= 0.1 && g >= 99.1 /* 5.5 */ && d > 1.80 /* 0.10 */ && sd > 1.80

            // Block 7 — 2026-12-19, per explicit request: deep night, lower glucose floor (5.5) with every delta positive.
            // Blocks 1 to 4 need 6.0 and block 5 needs 6.5, so after 01:00 the 50% is held until the glucose has climbed
            // to 6.0. That makes the release late by exactly the time the climb takes, and the tier rules queue behind it:
            // nightLowFloorMinutes() needs a plain permanent 100% profile, so NightLowFloor90 and the standard switch
            // cannot run while the 50% is on. 19 Dec Live: Set50 started 23:45, the glucose left 5.5 at about 02:10, and
            // PP50.Off only fired at 02:44 on the 6.0 floor - NightLowFloor90 followed at 02:45 and the standard switch at
            // 03:03. With this block the release comes at 02:00, about 45 minutes earlier, and the tiers move up with it.
            // The window opens at 02:00 because the overnight basal shortfall sits after 02:00; before that the halved
            // basal held the glucose flat. All three deltas must be above zero, so a glucose that is drifting down at 5.5
            // keeps the 50% - the state is there for hypo risk and this is the window it matters most in.
            val p50b7 = isTimeBetween(2, 0, 5, 0) && g >= 99.1 /* 5.5 */ && d > 0.0 && sd > 0.0 && ld > 0.0

            val p50block = when { p50b1->"1"; p50b2->"2"; p50b3->"3"; p50b4->"4"; p50b5->"5"; p50b6->"6"; p50b7->"7"; else->null }
            if (p50block != null) {
                applyCurrentProfileAt100("PP50.Off", set50Standard = true)
                setBgAccelIsfWeight(0.50)
                setAutomationState("LowBG", "NO50rec")
                sendSms("PP50.Off [b$p50block]: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)}", noteTag = true)
                addCarePortalNote("50ff-$p50block", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "PP50.Off block $p50block: g=${String.format("%.1f", g / 18.016)}mmol d=${String.format("%.2f", d / 18.016)} iob=${String.format("%.2f", iob)} cob=${cob.toInt()} cannula=${String.format("%.1f", cannulaH)}h acce=$acceWeight")
                markRun("PP50Off")
            }
        }

        // --- Skittles hypo-risk: replaces SkittlesTT3CurrP02, SkittlesA3ok8.0,5.0,6.0, Skittles3ok2BG9.0 ---
        // Primary guard: startTempTargetIfNeeded() no-ops when a TT is already active, so the
        // 7 condition blocks are evaluated every loop cycle but actions only fire once per TT period.
        // All glucose/delta thresholds in mg/dL; originals in mmol/L noted in comments.
        // 5-min floor throttle added on top of the TT-existence self-guard (see readyToRun() usage note).
        run {
            if (!readyToRun("SkittlesHypoRisk", 5)) return@run
            val g   = glucoseStatus.glucose      // mg/dL
            val d   = glucoseStatus.delta        // mg/dL, 5-min
            val sd  = glucoseStatus.shortAvgDelta // mg/dL, 15-min avg
            val ld  = glucoseStatus.longAvgDelta  // mg/dL, 40-min avg
            val iob = iobData.iob
            val cob = mealData.mealCOB
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            val gate = profile_percentage >= 65 && lastBolusMin >= 5

            // Block A — SkittlesTT3 #1: fallback at very low glucose (BGL/data issues tolerated)
            val blkA = g <= 81.1 /* 4.5 */ && d <= -0.9 /* -0.05 */ && iob >= -0.2 &&
                sd <= -0.9 && ld <= -0.9 && cob <= 15.0 && gate

            // Block B — SkittlesTT3 #2: moderate fall with active insulin; COB or 60-min bolus fallback
            val blkB = g <= 90.1 /* 5.0 */ && d <= -5.13 /* -0.285 */ && iob >= 0.3 &&
                sd <= -3.60 /* -0.20 */ && ld <= -3.60 && gate && (cob <= 15.0 || lastBolusMin >= 60)

            // Block C — SkittlesTT3 #3 (FIXED from OR(<=2.5,<=3.0)): emergency floor
            val blkC = g <= 63.1 /* 3.5 */ && d <= 0.0

            // Block D — SkittlesA3ok #1: rapid sustained fall at target glucose, high IOB
            val blkD = g <= 108.1 /* 6.0 */ && d <= -16.21 /* -0.90 */ && sd <= -16.21 && iob > 2.8 && gate

            // Block E — SkittlesA3ok #2: moderate multi-timeframe fall
            val blkE = g <= 117.1 /* 6.5 */ && d <= -9.01 /* -0.50 */ && sd <= -7.21 /* -0.40 */ &&
                ld <= -3.60 /* -0.20 */ && iob >= 1.5 && cob <= 15.0 && gate

            // Block F — SkittlesA3ok #3: very high IOB at higher glucose, steroids off
            val blkF = g <= 162.1 /* 9.0 */ && d <= -9.01 && sd <= -7.21 && ld <= -7.21 &&
                iob >= 2.9 && cob <= 15.0 && gate && steroidsOffGate()

            // Block G — Skittles3ok2BG9.0: tight multi-delta confirmation at higher glucose
            val blkG = g <= 171.2 /* 9.5 */ && d <= -19.82 /* -1.10 */ && sd <= -14.41 /* -0.80 */ &&
                ld <= -14.41 && iob >= 1.4 && cob <= 15.0 && gate

            val block = when { blkA -> "A"; blkB -> "B"; blkC -> "C"; blkD -> "D"; blkE -> "E"; blkF -> "F"; blkG -> "G"; else -> null }
            if (block != null && startTempTargetIfNeeded(102.7 /* 5.7 mmol */, 180)) {
                setBgAccelIsfWeight(0.02)
                setSmbDeliveryRatio(preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline))   // restore delivery baseline on hypo-risk protection
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))   // restore ppWeight baseline
                applyCurrentProfileAt100("Skittles")
                setAutomationState("LowBG", "50recent")
                sendSms("Skittles $block: hypo risk — TT 5.7 set", noteTag = true)
                addCarePortalNote("TT3-$block", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "Skittles block $block: g=${String.format("%.1f", g / 18.016)}mmol d=${String.format("%.2f", d / 18.016)} iob=${String.format("%.2f", iob)} cob=${cob.toInt()} pct=$profile_percentage")
                markRun("SkittlesHypoRisk")
            }
        }

        // --- 50SetRecent: flags LowBG=50recent whenever profile drops to 50% while in NO50rec state ---
        // 5-min floor throttle added on top of the state guard (see readyToRun() usage note).
        // Hysteresis: also locked out for 15 min after a PP50.Off recovery (readyToRun on the "PP50Off"
        // timestamp), so it cannot immediately re-flag 50recent for PP50.Off to exit again — this breaks
        // the observed ~5-min 50Rec<->50ff flap where the two automations toggled the state each cycle.
        if (readyToRun("50SetRecent", 5) && readyToRun("PP50Off", 15)
            && profile_percentage == 50 && checkAutomationState("LowBG", "NO50rec")) {
            setAutomationState("LowBG", "50recent")
            sendSms("50%Recently", noteTag = true)
            addCarePortalNote("50Rec", smsText = lastSmsText)
            markRun("50SetRecent")
        }

        // --- Not50%Recently: clears 50recent flag once profile is back at 100% and BGL rising ---
        // BG floor added 2026-08-23. Real 4-day pattern (Client, 20-23 Aug): this clears on the very
        // first uptick off a low (delta >=0.1mmol was the only bar), often while BG is still clearly in
        // low/low-normal range (4.2-5.0mmol seen repeatedly) -- not once the low has actually resolved.
        // 5-7 times a day the guard then sits off through an autonomous, often carbless rebound that
        // keeps climbing for another 30-90+ min, so by the time real correction lands (recentLowActive's
        // own 50% SMB halving in DetermineBasalAutoISF.kt), it lands at full strength. Worst confirmed
        // case: 23 Aug, cleared at 4.9mmol/11:07am, rebound climbed unprotected to 7.6mmol by 12:41pm
        // (COB=0.0 throughout -- no carbs, a genuine autonomous rebound), ~1.2U delivered, that IOB then
        // decayed BG back down to 5.6mmol and still falling by 2:18pm -- uncomfortably close to a second
        // low a few hours after the first. 5.5mmol chosen as the floor: checked against all 20+ LowBG
        // clear events across 20-23 Aug, and every clear that later showed a large (>=0.8U) correction
        // into a continuing rise had cleared below 5.5mmol; the ones that cleared at or above 6.0mmol
        // generally didn't show the same pattern. Not independently re-verified beyond that 4-day sample.
        if (readyToRun("Not50Recently", 5) && profile_percentage == 100 && checkAutomationState("LowBG", "50recent")
            && glucoseStatus.delta >= 1.8 /* 0.1 mmol */
            && glucoseStatus.glucose >= 99.1 /* 5.5 mmol -- don't clear while still in low-normal range */) {
            setAutomationState("LowBG", "NO50rec")
            // Cleared alongside LowBG on the same real-recovery signal -- same lifecycle, added 2026-08-28
            // together with AlarmHypo's own introduction (see MoreMJ's doc comment). No-op if it was
            // already NoAlarmRecent (this clear fires on every genuine 50%-recovery regardless of which
            // mechanism set 50recent in the first place).
            setAutomationState("AlarmHypo", "NoAlarmRecent")
            addCarePortalNote("No50")
            markRun("Not50Recently")
        }

        // --- iobTHDaytimeFloor: enforces a daytime iobTH% floor so it can't stay stranded at a
        // back-off level (as seen: stuck at 18% → SMBs throttled, low IOB). During the day, in a
        // clearly-normal state, restore iobTH to the usual 70% whenever it has dropped to 50% or below.
        //  - rescues from <= 50% (bumps 12/15/16/18/…/50 up to 70; leaves intentional 51+ alone)
        //  - requires profile 100%, LowBG=NO50rec (not in a back-off), no active TT, Steroids Off,
        //  - runs 08:00-22:00 only; EvCap owns 22:00-midnight, so the two cannot raise/lower iobTH
        //    against each other. BGL >= 6.5 mmol and not falling. 30-min throttle.
        if (readyToRun("iobTHDaytimeFloor", 30)
            && isTimeBetween(8, 0, 22, 0)
            && profile_percentage == 100
            && checkAutomationState("LowBG", "NO50rec")
            && steroidsOffGate()
            && activeTtMgdl() == null
            && iobThresholdPercent <= 50
            && glucoseStatus.glucose >= 117.1 /* 6.5 mmol */
            && glucoseStatus.delta >= 0.0
        ) {
            val prevTh = iobThresholdPercent
            preferences.put(IntKey.ApsAutoIsfIobThPercent, 70)
            sendSms("iobTHfloor: iobTH ${prevTh}->70%", noteTag = true)
            addCarePortalNote("THfloor", smsText = lastSmsText)
            aapsLogger.debug(LTag.APS, "iobTHDaytimeFloor: restored iobTH $prevTh -> 70 (g=${String.format("%.1f", glucoseStatus.glucose / 18.016)}mmol)")
            markRun("iobTHDaytimeFloor")
        }
        syncSteroidTierC()
        applySteroidIobThFloor(glucoseStatus.glucose, glucoseStatus.delta, profile_percentage, iobThresholdPercent)

        // --- Extra50%: deepens hypo protection (acce→0.07, iobTH→50%) when BGL falling on 100% profile ---
        // 5-min floor throttle added on top of the state guard (see readyToRun() usage note).
        if (readyToRun("Extra50", 5) && profile_percentage == 100 && checkAutomationState("LowBG", "NO50rec")) {
            val g  = glucoseStatus.glucose
            val d  = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val ld = glucoseStatus.longAvgDelta
            val noMJ = !checkAutomationState("MJ", "NOMJremains")
            // Block 1: steep multi-delta fall, <=8.5 mmol
            val xb1 = d <= -6.3 && sd <= -4.5 && ld <= -3.6 && g <= 153.1 && noMJ
            // Block 2: moderate fall at <=6.5 mmol
            val xb2 = g <= 117.1 && ld <= -2.7 && d <= -3.6 && sd <= -1.8 && noMJ
            // Block 3: overnight (01:00–05:00), <=7.5 mmol, falling
            val xb3 = isTimeBetween(1, 0, 5, 0) && g <= 135.1 && sd < -3.6 && d < -3.6
            val xBlock = when { xb1 -> "1"; xb2 -> "2"; xb3 -> "3"; else -> null }
            if (xBlock != null) {
                setBgAccelIsfWeight(0.07)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 50)
                applyCurrentProfileAt100("Extra50")
                setAutomationState("LowBG", "50recent")
                sendSms("Extra50% [b$xBlock]: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)}", noteTag = true)
                addCarePortalNote("X50-$xBlock", smsText = lastSmsText)
                markRun("Extra50")
            }
        }

        // --- OvernightDuraRescue: deep-night duraISF-led correction when Low profile is under-treating a
        // genuine plateaued high. Narrower, one-shot counterpart to what BasalUp used to do before it was
        // blocked 22:00-06:00 this session -- NOT a re-opening of that gap: time-boxed to 60 minutes via
        // switchProfileIfNeeded's own duration (auto-reverts, no extra revert logic needed), gated on
        // duraISF genuinely dominating the other AutoISF adaptation factors, no live stacking, no recent
        // low (excludes rebound-highs), and BOTH short- and long-avg delta sitting flat rather than still
        // moving either way. NightIobCeiling (00:00-06:00) and the cumulative 10-min SMB cap (00:30-04:00,
        // 0.6U) both key on time/IOB value, not profile name, so they stay fully in force through the
        // rescue window by design -- this only shifts the profile-derived sens anchor and basal, it does
        // not touch the AutoISF acce/bg/pp/dura adaptation factors themselves, which are computed purely
        // from BG shape and are identical regardless of which profile is active.
        //
        // VERIFIED: autoISF(profile, graphActivity, iobData.activity*100) runs at line ~953, well before
        // this block, so autoIsfValues.duraIsf/.finalIsf/.acceIsf/.bgIsf/.ppIsf are THIS cycle's numbers,
        // not stale from the previous loop. (Residual, unconfirmed: getIsfMgdl() -> calculateVariableIsf()
        // -> autoISF(profile) is a second write path into the same autoIsfValues object, callable by other
        // code outside invoke()'s own timing with default currentActivity=0/smbActivity=0 -- see the
        // existing tddRatio comment a few hundred lines down in autoISF() acknowledging this same class of
        // hazard for one field. Not ruled out here for duraIsf/finalIsf specifically; would need AAPS's
        // threading model traced further to close.)
        //
        // 2.5 thresholds checked against real data, not assumed: actual device settings put
        // autoISF_max=2.6, autoISF_min=0.3 (AutoISF_settings_20260725_102523.txt), and 695 overnight rows
        // across 6 recent AIV exports give Final/dura medians of 1.36/1.42, p90 of 2.6/2.84, p95 of
        // 2.81/3.17 (dura is unclamped pre-liftISF and finalISF can exceed autoISF_max via the
        // sensitivityRatio multiplier in withinISFlimits' exercise/resistance/step branches, which is why
        // Final's observed max of 3.12 exceeds the raw 2.6 config ceiling). So 2.5 sits at the overnight
        // p90-p95 mark for both -- reachable, not dead code, and roughly the same rarity band the 10-min
        // SMB cap was deliberately tuned to. Landed there by coincidence of a round number, not by design,
        // but confirmed sane rather than left as a guess.
        run {
            if (!readyToRun("OvernightDuraRescue", 60)) return@run
            if (rescueActive) return@run   // don't stack a second rescue on an active one

            val g   = glucoseStatus.glucose
            val sd  = glucoseStatus.shortAvgDelta   // mg/dL
            val ld  = glucoseStatus.longAvgDelta    // mg/dL
            // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
            val onLowProfile = profileFunction.getOriginalProfileName() == preferences.get(StringKey.ApsAutoIsfLowProfileName)

            val duraIsf  = autoIsfValues.duraIsf
            val finalIsf = autoIsfValues.finalIsf
            val duraDominant = duraIsf > 2.5 && finalIsf > 2.5 && duraIsf > finalIsf
                && duraIsf >= autoIsfValues.acceIsf && duraIsf >= autoIsfValues.bgIsf && duraIsf >= autoIsfValues.ppIsf

            val noRecentLow = !checkAutomationState("LowBG", "50recent")
            val noStacking  = smbSum30Min() <= 0.0

            val rescueOk = isTimeBetween(2, 0, 4, 0) && onLowProfile && g > 108.1 /* 6.0 mmol */
                && duraDominant && noStacking && noRecentLow
                && ld > -1.8 && ld <= 1.8   /* -0.1 < LDelta <= 0.1 mmol */
                && sd > -1.8 && sd <= 1.8   /* -0.1 < SDelta <= 0.1 mmol */

            if (rescueOk) {
                switchToStandardAtSharedTier(60)
                preferences.put(LongKey.ApsAutoIsfOvernightRescueUntil, dateUtil.now() + T.mins(60).msecs())
                sendSms("OvernightDuraRescue: g=${round(g / 18.0182, 1)} duraISF=${round(duraIsf, 2)} finalISF=${round(finalIsf, 2)} -> Standard 60min", noteTag = true)
                addCarePortalNote("DuraRsc", smsText = lastSmsText)
                markRun("OvernightDuraRescue")
            }
        }

        // --- StuckHighRescue: added 2026-09-13, per explicit request, after a real 13 Sep BG=13.0mmol
        // plateau (Client, ~17:50-18:01) where insulinReq had collapsed toward zero despite BG staying
        // high, because the model's own prediction (minPredBG/eventualBG in DetermineBasalAutoISF.kt --
        // insulinReq = (min(minPredBG, eventualBG) - target_bg) / sens) was already close to target.
        // HP2 (hypoPrediction2Mmol) is used here as an EARLIER, plugin-side proxy for that same
        // "predicted landing point" concept -- same shape of formula, computed before determine_basal()
        // runs -- NOT the literal minPredBG/eventualBG values, which only exist inside that function.
        //
        // Two branches, using HP2 in OPPOSITE directions for two different real failure modes seen in
        // that same episode:
        //   - HP2 HIGH (>6.5mmol) while BG is high: the model's own prediction agrees BG is headed
        //     high, so insulinReq is likely ALREADY substantial -- the observed problem there was the
        //     delivery-ratio CEILING capping how much of that Req reached an actual SMB (13 Sep 17:51:
        //     Req=3.56U, SMB=0.25U delivered). Remedy: temporarily raise the live SMB delivery ratio.
        //     Revert is automatic and free -- the existing "SMB delivery ratio reset... once no TT is
        //     active" block a few hundred lines up already restores baseline the moment the paired TT
        //     below ends; no new revert logic needed.
        //   - HP2 LOW/near target (<= target+1.0mmol) while BG is still high: the model is being
        //     falsely reassured (13 Sep 12:00 PM: minPredBG 5.2 vs target 5.0 -- a 0.2mmol gap -- while
        //     actual BG sat at 7.2, a 2.2mmol real gap), so insulinReq collapses toward zero regardless
        //     of ratio. Remedy: temporarily lower the effective target via a normal TT -- target_bg is
        //     TT-aware by design in the original AutoISF/oref0 formula above, so this widens the gap
        //     that formula sees without touching that formula, or any other core algorithm code, at
        //     all -- exactly the same mechanism every other TT-setting automation in this file already
        //     uses (HighDaytimeBrake, BMild, etc.).
        //
        // Shared IOB ceiling (0.30 * max_iob until 2026-09-26, now 0.40 * max_iob -- see iobRoomLeft below) on both branches: this automation only ever pushes toward
        // MORE delivery (higher ratio, or a lower target widening insulinReq's gap), so it must not
        // fire once IOB is already substantial -- same caution as iobHighNoCob/the dura_ISF IOB taper
        // elsewhere in this file. By the time IOB reached ~4U in the 13 Sep episode, the original
        // formula's own caution was almost certainly correct to hold back; this automation is for the
        // EARLIER window, not for piling on once IOB is already high.
        //
        // FIRST PASS -- every threshold below (BG bar, HP2 cutoffs, ratio bump, TT target/duration, IOB
        // ceiling, re-arm throttle) is a defensible starting estimate, not yet validated against real
        // device data. Watch real fires and retune, same as OvernightDuraRescue's own thresholds were.
        run {
            if (!readyToRun("StuckHighRescue", 30)) return@run
            val g = glucoseStatus.glucose
            val cob = mealData.mealCOB
            val iob = iobData.iob
            val maxIob = constraintsChecker.getMaxIOBAllowed().value()
            val targetMmol = targetBg / 18.0182
            val hp = hypoPrediction2Mmol(g, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, iob, cob, bgAcce)

            // Lowered 9.0->8.5mmol (2026-09-13, per explicit request) after checking prior real
            // episodes: at least two separate stretches (a different day's 07:27-07:28 AM, and a
            // different day's 08:58 PM-09:00 PM) showed FastRise already actively capping and HP2
            // already >6.5 with IOB well under the ceiling, but BG sat at 8.7-8.8mmol -- just under
            // the old 9.0 bar -- so this automation stayed silent through exactly the window it exists
            // for, only engaging once BG happened to cross 9.0 a bit later in each episode.
            // 2026-10-03, per explicit request ("too gentle"): between 20:00 and 06:00 the bar drops to 7.5mmol, but only
            // while BG is genuinely rising (shortAvgDelta and longAvgDelta both > 0). 3 Oct 22:30-23:20 Live: BG 7.2 -> 8.5
            // with deltas all positive, HP2 6.8-7.3 (> 6.5, ratio branch qualifies) and IOB only 0.5-1.0 (far under the
            // ceiling below), yet nothing stronger than 0.05U SMBs at ratio 0.10 until the 8.5 bar was reached at 23:20.
            // 2026-10-08, per explicit request: the night 7.5 bar is withdrawn (8 Oct 02:29 Live: a StuckHighRescue ratio boost at
            // BG 7.7 produced a large SMB followed by a hypo), so night now uses the same 8.5 mmol bar as the day.
            val highEnough = g >= 153.1 /* 8.5 mmol */
            // 2026-09-26, per explicit request: ceiling 0.30 -> 0.40 * max_iob (StuckHighRescue only; PoorResponseRescue below
            // keeps 0.30). 26 Sep Live: BG >= 8.5 from 13:34 and plateaued 10.0-10.1 from 13:55, but total IOB sat at 3.3-3.9
            // (about 1.8 of it basal IOB from 5 U/h temp basals) against the old 2.85 ceiling, so this only fired at 14:19 when
            // IOB fell to 2.81. At 9.5 max_iob the new ceiling is 3.8.
            // 2026-10-18, per explicit request: also capped at 3.0 U, whichever is lower. 17 Oct Live: it fired at 17:05 with
            // IOB 3.13 (ceiling 3.8 at max_iob 9.5), IOB then reached 4.8 and BG fell to 3.6 at 18:54 while walking.
            val iobRoomLeft = iob < minOf(0.40 * maxIob, 3.0)
            // 2026-10-18, per explicit request: never while BG is falling, or while walking (the same movement test as the PP
            // weight revert). 17 Oct Live 17:38: the target branch fired again (TT 4.0) at BG 8.5 falling 0.58 mmol / 5 min,
            // IOB 3.75, S60 581 -- a low HP2 there is the fall itself, not a "falsely reassured" model.
            val notFalling = glucoseStatus.delta > 0.0 && glucoseStatus.shortAvgDelta >= 0.0
            val walking = recentSteps5Minutes > 20 || recentSteps30Minutes > 100 || recentSteps60Minutes > 300
            // 2026-12-17, per explicit request: Monday to Thursday only, and only in the home time zone (HomeTimeZone.kt).
            // This rescue is built on home routine, so a travel day or a weekend should not get it. The steps test above is
            // unchanged. An unknown home offset counts as home, so a fresh install still gets the rescue.
            val homeRoutine = isMondayToThursday(AppTimeZone.calendar().get(Calendar.DAY_OF_WEEK)) && inHomeZoneNow()
            val eligible = highEnough && iobRoomLeft && hp != null && notFalling && !walking && homeRoutine
            if (highEnough && hp != null && !eligible && readyToRun("StuckHighRescueBlockNote", 30)) {
                val why = when {
                    !iobRoomLeft -> "iob"
                    !notFalling  -> "fall"
                    !homeRoutine -> "away"
                    else         -> "steps"
                }
                aapsLogger.debug(LTag.APS, "StuckHighRescue blocked ($why): g=${round(g / 18.0182, 1)} iob=${round(iob, 2)} d=${round(glucoseStatus.delta / 18.0182, 2)} S30=$recentSteps30Minutes S60=$recentSteps60Minutes")
                addCarePortalNote("SHBlk")
                // Not markRun(): that would also use up a pending direct TT command.
                lastRunTimestamps["StuckHighRescueBlockNote"] = dateUtil.now()
            }

            if (eligible && hp != null) {
                if (hp > 6.5) {
                    // Ratio-capped branch: boost delivery ratio, hold it open with a TT at the SAME
                    // target (just needs any TT active for the existing DelOff-exemption to not reset
                    // the boost next cycle) so it reverts to baseline automatically once this TT ends.
                    // +0.10 (2026-09-13 first pass) raised to +0.20, per explicit request, after
                    // retrospective-checking the 13 Sep 17:12-17:38 episode this was built from: +0.10
                    // (baseline 0.15 -> 0.25) was still a modest step against Req values that reached
                    // 2.4-3.9U in that window, and well under BMild's own boost (mildBase+0.15, ~0.50)
                    // -- +0.20 (-> 0.35) halves that gap to BMild while still leaving BMild as the
                    // stronger tier. Still coerced to smb_delivery_ratio_max, so a device with a lower
                    // configured ceiling is unaffected.
                    val boosted = (smb_delivery_ratio + 0.20).coerceAtMost(smb_delivery_ratio_max)
                    if (!fuzzyEquals(smb_delivery_ratio, boosted)) {
                        setSmbDeliveryRatio(boosted)
                        smbBoostHoldUntilMs = dateUtil.now() + 30 * 60_000L
                        // 2026-12-17, per explicit request: startTempTargetIfNeeded does nothing while another target is
                        // already running, even a 2 minute one, so the note must say whether the target was really set.
                        val ttSet = startTempTargetIfNeeded(targetBg, 30)
                        escalateToStuckHighTierC()
                        sendSms("StuckHighRescue [ratio]: g=${round(g / 18.0182, 1)} HP2=${round(hp, 2)} SMBdel -> ${round(boosted, 2)}", noteTag = true)
                        addCarePortalNote(if (ttSet) "SHRto" else "SHRto-noTT", smsText = lastSmsText)
                        startStuckHighPercent()
                        markRun("StuckHighRescue")
                    }
                } else {
                    // 2026-12-25, per explicit request: this was "else if (hp <= targetMmol + 1.0)", and anything
                    // between that and 6.5 picked no branch at all. With a 5.5 mmol target the two tests met at 6.5
                    // and there was no gap, but targetBg is whatever an active temp target says, and the brake
                    // targets are 4.2 to 5.0. At 4.2 the gap ran from 5.2 to 6.5, wider than this branch, so on a low
                    // brake target the rescue was mostly switched off - and a low brake target means another rule is
                    // already correcting a high. The target test only ever subtracted cases, so it is gone.
                    // Target-gap-too-small branch: fixed -2.0mmol TT, floored at 4.0mmol (the same
                    // aggressive-correction TT floor HighDaytimeBrake/HighEveNightBrake already use
                    // elsewhere in this file), for 30 min.
                    val rescueTargetMgdl = (targetBg - 36.0 /* 2.0 mmol */).coerceAtLeast(72.1 /* 4.0 mmol */)
                    val ttSet = startTempTargetIfNeeded(rescueTargetMgdl, 30)
                    escalateToStuckHighTierC()
                    sendSms("StuckHighRescue [target]: g=${round(g / 18.0182, 1)} HP2=${round(hp, 2)} target=${round(targetMmol, 1)} -> ${round(rescueTargetMgdl / 18.0182, 1)}mmol 30min", noteTag = true)
                    addCarePortalNote(if (ttSet) "SHTgt" else "SHTgt-noTT", smsText = lastSmsText)
                    startStuckHighPercent()
                    markRun("StuckHighRescue")
                }
            }
        }

        // --- FallRescue: added 2026-10-18, per explicit request. A low TT (below 5.0 mmol, longer than 10 min, so not one
        // of the short command TTs) is still running while BG falls fast, IOB is high and the user is walking: replace it
        // with TT 6.5 for 60 min and send an SMS to eat carbs. 17 Oct Live: StuckHighRescue's TT 4.0 ran until 18:08 while
        // BG fell from 9.9 (17:21) with IOB 4.2-4.8 and S30 300-480; the protective TT 5.7 only came at 18:12 (BG 5.0) and
        // BG reached 3.6 at 18:54. This would have fired at about 17:30 (BG 9.4, -0.43/5 min, IOB 4.2, S30 484).
        // The SMB ratio boost that StuckHighRescue made goes back to normal by itself once no low TT is active.
        run {
            if (!readyToRun("FallRescue", 30)) return@run
            val tt = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) ?: return@run
            if (tt.lowTarget >= mmolToMgdl(5.0) || tt.duration <= T.mins(10).msecs()) return@run
            val iob = iobData.iob
            val falling = glucoseStatus.delta <= -mmolToMgdl(0.3)
            if (iob >= 2.5 && falling && recentSteps30Minutes >= 150) {
                replaceTempTarget(mmolToMgdl(6.5), 60)
                sendSms(
                    "FallRescue: BG ${round(glucoseStatus.glucose / 18.0182, 1)} falling ${round(glucoseStatus.delta / 18.0182, 2)}/5min, " +
                        "IOB ${round(iob, 2)}, S30 $recentSteps30Minutes -> TT 6.5 60min. Eat carbs?"
                )
                addCarePortalNote("FalRs")
                // Not markRun(): that would also use up a pending direct TT command.
                lastRunTimestamps["FallRescue"] = dateUtil.now()
            }
        }

        // --- ActTtHighPause: added 2026-11-25, per explicit request. An Activity TT (the preset, e.g. 6.8 mmol 150 min)
        // keeps its set duration, but is taken off while BG is over 10.0 mmol so normal dosing can bring BG down. It comes
        // back, at the same target and Activity reason, for whatever is left of its original time once BG is 9.5 mmol or
        // under AND S15 is over 200 again (walking again). 9.5 rather than 10.0 so it cannot flip every minute around 10.0.
        // Gives up quietly when the original end passes or another TT is started during the pause (that TT wins).
        run {
            // A direct command cycle must not cancel or start a real TT (same guard as cancelCurrentTempTarget()).
            if (directTtCodeMatchActive) return@run
            val now = dateUtil.now()
            val g = glucoseStatus.glucose
            val tt = persistenceLayer.getTemporaryTargetActiveAt(now)
            if (actTtPausedEndTs == 0L) {
                if (tt == null || tt.reason != TT.Reason.ACTIVITY || isCodedControlTt(tt)) return@run
                if (g <= mmolToMgdl(10.0) || !readyToRun("ActTtHighPause", 5)) return@run
                actTtPausedTargetMgdl = tt.lowTarget
                actTtPausedEndTs = tt.timestamp + tt.duration
                val leftMin = ((actTtPausedEndTs - now) / 60_000L).coerceAtLeast(0L)
                cancelCurrentTempTarget()
                sendSms("ActTtHighPause: BG ${round(g / 18.0182, 1)} > 10.0 -> Activity TT ${round(actTtPausedTargetMgdl / 18.0182, 1)} off, ${leftMin}min left", noteTag = true)
                addCarePortalNote("ActPs", smsText = lastSmsText)
                lastRunTimestamps["ActTtHighPause"] = now
                return@run
            }
            // Paused: drop the pause once its time is up, or when someone else has started a TT meanwhile.
            val leftMin = ((actTtPausedEndTs - now) / 60_000L).toInt()
            if (leftMin < 1 || (tt != null && tt.timestamp > (lastRunTimestamps["ActTtHighPause"] ?: 0L))) {
                actTtPausedEndTs = 0L
                actTtPausedTargetMgdl = 0.0
                return@run
            }
            if (tt == null && g <= mmolToMgdl(9.5) && recentSteps15Minutes > 200) {
                val target = actTtPausedTargetMgdl
                disposable += persistenceLayer.insertAndCancelCurrentTemporaryTarget(
                    temporaryTarget = TT(
                        timestamp = now,
                        duration = TimeUnit.MINUTES.toMillis(leftMin.toLong()),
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
                ).subscribe()
                actTtPausedEndTs = 0L
                actTtPausedTargetMgdl = 0.0
                sendSms("ActTtHighPause: BG ${round(g / 18.0182, 1)} S15 $recentSteps15Minutes -> Activity TT ${round(target / 18.0182, 1)} back for ${leftMin}min", noteTag = true)
                addCarePortalNote("ActRs", smsText = lastSmsText)
                lastRunTimestamps["ActTtHighPause"] = now
            }
        }

        // --- PoorResponseRescue: added 2026-09-13, per explicit request, catching the SAME "insulin
        // isn't producing an effect" failure mode as StuckHighRescue above, but anchored to a SPECIFIC
        // recent dose and its actual observed response, rather than a BG-level/HP2 threshold -- built
        // to fire MUCH earlier in a rise (retrospectively, before BG even reached 9.0mmol in the 13 Sep
        // 16:57-18:01 episode this was built from, where BG had already reached 13.0mmol before
        // anything else caught it). A >=0.6U BolusGiven/BMild/UamBst dose should show SOME visible
        // effect within a handful of minutes; if it doesn't, that is a real, event-anchored "this isn't
        // working" signal, available much sooner than watching for a sustained high BG or a long
        // accumulation window.
        //
        // Two stages sharing the same dose anchor, each with its OWN readyToRun key so one firing does
        // not block the other's later window (a real bug caught while designing this -- a single shared
        // key with a 20-min throttle would have suppressed Stage 2 until ~20 min after Stage 1's own
        // mark, missing Stage 2's intended 14-16 min window entirely):
        //   - Stage 1 (6-8 min after the dose, low certainty): a SMALL nudge only (+0.05 ratio) -- 6-8
        //     minutes is genuinely very early for ANY correction, even a normal one, to show visible
        //     effect, so this fires on real uncertainty, not confirmed failure.
        //   - Stage 2 (14-16 min after the SAME dose, higher certainty): if BG is STILL rising by more
        //     than Stage 1's own bar this much later, that confirms the early read rather than being
        //     noise -- escalate to StuckHighRescue's own combined remedy (+0.20 ratio AND the -2.0mmol/
        //     4.0mmol-floor target TT), reusing that automation's already-agreed numbers rather than
        //     inventing a third set.
        //
        // Retrospective check against the 13 Sep episode (04:57 PM BMild|UamBst, 0.65U, BG 7.4mmol):
        // Stage 1's window (05:03-05:05) saw BG at 7.8-8.1 (+0.4 to +0.7mmol, still rising every single
        // minute) -- would have fired ~9 minutes before BG crossed StuckHighRescue's own 9.0mmol bar.
        // Stage 2's window (~05:11-05:13) saw BG at 8.9-9.1 (+1.5 to +1.7mmol) -- would also have fired,
        // independently of Stage 1, confirming the early read.
        //
        // Shared IOB ceiling (0.30 * max_iob, same as StuckHighRescue) -- this automation only ever
        // pushes toward MORE delivery, so it must stay out of the way once IOB is already substantial.
        //
        // FIRST PASS, retrospective-only (one 13 Sep episode) -- every threshold here (dose bar, both
        // check windows, both rise bars, both remedy sizes) is a defensible starting estimate, not yet
        // validated against real device data. Watch real fires and retune.
        //
        // Latch is BMild / Giv / UamBst only (2026-09-13): smbDelivered >= 0.6 AND one of those keys
        // marked in the last 3 min. Latch sees last cycle's SMB (this block runs before determine_basal),
        // so 3 min is this cycle plus one skipped loop -- tight enough that a later non-boost 0.6U drip
        // cannot reset Stage 1/2 off the boosted shot. BMildFS included (same applyBMildOutcomeFactors
        // path, own key).
        // "No deceleration" is current SDelta still >= 75% of the latched dose SDelta, plus delta > 0
        // and rise-since-dose. 13 Sep 16:57 BMild|UamBst: dose SDelta 0.36, Stage 1 0.41-0.48, Stage 2
        // 0.59-0.61 -- all pass. A strict current-Delta >= dose-Delta would have failed 17:03 (0.41 vs
        // 0.48) on noise.
        run {
            // Latch the most recent qualifying boost dose every cycle, independent of the eligibility
            // checks below, so the anchor always reflects the LATEST >=0.6U BMild/Giv/UamBst shot even
            // while Stage 1/2 are still watching an earlier one.
            val recentBoostMark = !readyToRun("BolusGivenMild", 3)
                || !readyToRun("BolusGivenMildFailsafe", 3)
                || !readyToRun("BolusGiven", 3)
                || !readyToRun("BolusGivenBg3", 3)
                || !readyToRun("UamBst", 3)
            if (autoIsfValues.smbDelivered >= 0.6 && recentBoostMark) {
                lastBigDoseTimestamp = autoIsfValues.timestamp
                lastBigDoseBgMgdl = glucoseStatus.glucose
                lastBigDoseSDeltaMgdl = glucoseStatus.shortAvgDelta
            }
            if (lastBigDoseTimestamp <= 0L) return@run

            val minutesSinceDose = (dateUtil.now() - lastBigDoseTimestamp) / 60_000.0
            val riseSinceMgdl = glucoseStatus.glucose - lastBigDoseBgMgdl
            val stillRising = glucoseStatus.delta > 0.0
            val noDecel = glucoseStatus.shortAvgDelta >= lastBigDoseSDeltaMgdl * 0.75
            val iob = iobData.iob
            val maxIob = constraintsChecker.getMaxIOBAllowed().value()
            val iobRoomLeft = iob < 0.30 * maxIob
            if (!(iobRoomLeft && stillRising && noDecel)) return@run

            if (minutesSinceDose in 6.0..8.0 && riseSinceMgdl >= 5.4 /* 0.3 mmol */ && readyToRun("PoorResponseRescueStage1", 10)) {
                val boosted = (smb_delivery_ratio + 0.05).coerceAtMost(smb_delivery_ratio_max)
                if (!fuzzyEquals(smb_delivery_ratio, boosted)) {
                    setSmbDeliveryRatio(boosted)
                    startTempTargetIfNeeded(targetBg, 20)
                    sendSms("PoorResponseRescue [stage1]: ${round(minutesSinceDose, 1)}min post-dose, rise ${round(riseSinceMgdl / 18.0182, 2)}mmol, SMBdel -> ${round(boosted, 2)}", noteTag = true)
                    addCarePortalNote("PRR1", smsText = lastSmsText)
                    markRun("PoorResponseRescueStage1")
                }
            } else if (minutesSinceDose in 14.0..16.0 && riseSinceMgdl >= 9.0 /* 0.5 mmol */ && readyToRun("PoorResponseRescueStage2", 10)) {
                val boosted = (smb_delivery_ratio + 0.20).coerceAtMost(smb_delivery_ratio_max)
                val rescueTargetMgdl = (targetBg - 36.0 /* 2.0 mmol */).coerceAtLeast(72.1 /* 4.0 mmol */)
                setSmbDeliveryRatio(boosted)
                startTempTargetIfNeeded(rescueTargetMgdl, 30)
                escalateToStuckHighTierC()
                sendSms("PoorResponseRescue [stage2]: ${round(minutesSinceDose, 1)}min post-dose, rise ${round(riseSinceMgdl / 18.0182, 2)}mmol, SMBdel -> ${round(boosted, 2)}, target -> ${round(rescueTargetMgdl / 18.0182, 1)}mmol", noteTag = true)
                addCarePortalNote("PRR2", smsText = lastSmsText)
                markRun("PoorResponseRescueStage2")
            }
        }

        // --- PoorAbs: added 2026-11-24, per explicit request -- a dead pod / poor absorption check at any pod age over 6 h
        // (OldPod above needs over 60 h). 24 Nov Live, cannula 43 h: BG 10.7 -> 13.1 in 40 min with IOB 3.5 -> 6.1 and no
        // carbs, after BG had sat at 10-12 most of the day; nothing stronger fired (StuckHighRescue blocked by its 3.0 U IOB cap).
        //
        // Detection, every cycle: cannula over 6 h; BG >= 10.0 mmol for 60 min (own timer); not falling (BG now >= BG 30 min ago
        // - 0.3 mmol);
        // 2026-11-26, per explicit request: the 60 min comes from the stored BG readings (every reading in the last 60 min at
        // 10.0 or more, the oldest at least 55 min back), not an in-memory timer an app restart or loop gap started again; and
        // "not falling" allows 0.6 mmol per 30 min (was 0.3), so a slow drift down with little insulin arriving still counts.
        // It had not fired on Live from 24 Nov evening to 26 Nov; 25 Nov 12:02-13:01 still does not (BG fell 2.4 in 30 min
        // after a meal bolus).
        // no rapid post-meal rise (Delta < 0.5 mmol); IOB >= 80% of (BG - target) / profile ISF, i.e. enough insulin
        // on board to reach target already; and HP2 > 6.0 mmol.
        // While detected: SMB delivery ratio mild-boost base + 0.15 (no activity factor; re-asserted every cycle so the DelOff
        // reset does not undo it), the Mcap 30 min cap neither shrunk nor walking-cut (next cycle, see the Mcap block), and a
        // "PoorAbs" note + SMS (also to the dead-pod numbers) every 20 min. Off as soon as any condition fails: ratio back to
        // baseline once.
        // Stacking guard: within 3 h of PoorAbs having been on, HP2 < 4.5 mmol stops the boost at once and sends a
        // "PoorAbsStack" note + SMS every 20 min while it lasts.
        run {
            val now = dateUtil.now()
            val g = glucoseStatus.glucose
            val iob = iobData.iob
            val hp = hypoPrediction2Mmol(g, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, iob, mealData.mealCOB, bgAcce)
            val last60 = if (g >= 180.2 /* 10.0 mmol */)
                persistenceLayer.getBgReadingsDataFromTimeToTime(now - T.mins(60).msecs(), now, ascending = true) else emptyList()
            val highFor60 = last60.isNotEmpty() && last60.first().timestamp <= now - T.mins(55).msecs() &&
                last60.all { it.value >= 180.2 /* 10.0 mmol */ }
            val podH = hoursSinceCurrentPodChange()
            val bg30Ago = persistenceLayer.getBgReadingsDataFromTimeToTime(now - T.mins(35).msecs(), now - T.mins(25).msecs(), ascending = false)
                .minByOrNull { kotlin.math.abs(it.timestamp - (now - T.mins(30).msecs())) }?.value
            val notFalling = bg30Ago != null && g >= bg30Ago - 10.8 /* 0.6 mmol */
            val noRapidRise = glucoseStatus.delta < 9.0 /* 0.5 mmol */
            val profileIsf = profile.getIsfMgdlTimeFromMidnight(MidnightUtils.secondsFromMidnight(now))
            val iobNeeded = if (profileIsf > 0.0) (g - targetBg).coerceAtLeast(0.0) / profileIsf else Double.MAX_VALUE
            val iobEnough = iob >= 0.8 * iobNeeded
            val detected = podH != null && podH > 6.0 && highFor60 && notFalling && noRapidRise && iobEnough && hp != null && hp > 6.0
            val baseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
            if (detected) {
                val ratio = (preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio) + 0.15).coerceAtMost(smb_delivery_ratio_max)
                setSmbDeliveryRatio(ratio)
                smbDeliveryBoostedThisCycle = true
                poorAbsActive = true
                poorAbsLastActiveTs = now
                if (readyToRun("PoorAbs", 20)) {
                    val text = "Possible dead pod / poor absorption - check site: BG ${round(g / 18.0182, 1)} IOB ${round(iob, 2)} " +
                        "(needs ${round(iobNeeded, 2)}) HP2 ${round(hp ?: 0.0, 1)} cannula ${round(podH ?: 0.0, 0).toInt()}h, SMBdel -> ${round(ratio, 2)}"
                    sendSms(text, noteTag = true)
                    sendSmsToNumbers(text, StringKey.SmsDeadPodNumbers)
                    addCarePortalNote("PoorAbs", smsText = lastSmsText)
                    lastRunTimestamps["PoorAbs"] = now
                }
            } else if (poorAbsActive) {
                poorAbsActive = false
                setSmbDeliveryRatio(baseline)
                sendSms("PoorAbs off: BG ${round(g / 18.0182, 1)} IOB ${round(iob, 2)} HP2 ${hp?.let { round(it, 1) } ?: "-"}", noteTag = true)
                addCarePortalNote("PoorAbsOff", smsText = lastSmsText)
            }
            val recentPoorAbs = poorAbsLastActiveTs != 0L && now - poorAbsLastActiveTs <= T.hours(3).msecs()
            if (recentPoorAbs && hp != null && hp < 4.5) {
                if (poorAbsActive) {
                    poorAbsActive = false
                    setSmbDeliveryRatio(baseline)
                }
                if (readyToRun("PoorAbsStack", 20)) {
                    val text = "Possible insulin stacking after poor absorption: HP2 ${round(hp, 1)} BG ${round(g / 18.0182, 1)} IOB ${round(iob, 2)} - boost stopped"
                    sendSms(text, noteTag = true)
                    sendSmsToNumbers(text, StringKey.SmsDeadPodNumbers)
                    addCarePortalNote("PoorAbsStack", smsText = lastSmsText)
                    lastRunTimestamps["PoorAbsStack"] = now
                }
            }
        }

        // --- UnexplainedHighTierC: added 2026-09-13, per explicit request. A THIRD trigger into the
        // SAME escalateToStuckHighTierC()/revert mechanism as StuckHighRescue and
        // PoorResponseRescueStage2 above -- reusing the identical escalation and the identical shared
        // BG<7.5mmol revert (StuckHighTierC run{} block right below) -- but with its own, much simpler
        // condition: BG>8.0mmol continuously for 2h+ WITH NO meal/UAM seen anywhere in that stretch.
        // Where StuckHighRescue/PoorResponseRescue key off HP2/dose-response signals (fast, early, but
        // food-agnostic), this one is a slower backstop aimed specifically at the "no identifiable
        // cause" case (poor pod site, unexpected absorption failure, etc.) -- unlike OldPod's own
        // sustained-high tracker (ApsAutoIsfOldPodHighSinceTs, >10.0mmol), this is pod-age-independent
        // and uses its own 8.0mmol threshold and its own timestamp (ApsAutoIsfUnexplainedHighSinceTs).
        //
        // "No meal/UAM seen in that time" is a LATCHED condition over the whole episode
        // (ApsAutoIsfUnexplainedHighMealSeen), not just "currently no COB/no recent UAM" -- a meal that
        // started and fully absorbed 90 minutes into an otherwise-2h-high stretch still disqualifies it,
        // since that WOULD explain the high. mealData.mealCOB>0 covers announced/detected carbs;
        // readyToRun("UamBst", 120)==false (i.e. a UAM boost delivery marked within the last 2h) covers
        // the UAM path -- same UamBst key StuckHighRescue's own replay/PoorResponseRescue's latch read
        // elsewhere in this file.
        //
        // FIRST PASS, not yet validated against real data -- watch real fires and retune.
        run {
            val g = glucoseStatus.glucose
            val highNow = g > 144.1 /* 8.0 mmol */
            var highSinceTs = preferences.get(LongKey.ApsAutoIsfUnexplainedHighSinceTs)
            var mealSeen = preferences.get(BooleanKey.ApsAutoIsfUnexplainedHighMealSeen)
            if (highNow) {
                if (highSinceTs == 0L) {
                    highSinceTs = dateUtil.now()
                    preferences.put(LongKey.ApsAutoIsfUnexplainedHighSinceTs, highSinceTs)
                    mealSeen = false
                    preferences.put(BooleanKey.ApsAutoIsfUnexplainedHighMealSeen, false)
                }
                val mealNow = mealData.mealCOB > 0.0 || !readyToRun("UamBst", 120)
                if (mealNow && !mealSeen) {
                    mealSeen = true
                    preferences.put(BooleanKey.ApsAutoIsfUnexplainedHighMealSeen, true)
                }
                // 2026-12-24, per explicit request: the mark goes again once nothing explains the high any more, and the
                // clock restarts from that moment, so the rule reads "2 hours of high with nothing explaining it". It used
                // to hold for the whole stretch, which left this backstop shut for as long as glucose stayed over 8.0,
                // however long ago the meal was. 24 Dec Live: a meal at 14:31 marked a stretch that ran to the end of the
                // day, and glucose sat between 10.5 and 12.6 from 16:23 to 20:35 with no carbs on board at all, which is
                // the case this rule exists for.
                if (!mealNow && mealSeen) {
                    mealSeen = false
                    preferences.put(BooleanKey.ApsAutoIsfUnexplainedHighMealSeen, false)
                    highSinceTs = dateUtil.now()
                    preferences.put(LongKey.ApsAutoIsfUnexplainedHighSinceTs, highSinceTs)
                }
            } else if (highSinceTs != 0L) {
                highSinceTs = 0L
                preferences.put(LongKey.ApsAutoIsfUnexplainedHighSinceTs, 0L)
                preferences.put(BooleanKey.ApsAutoIsfUnexplainedHighMealSeen, false)
            }
            val highSustained = highSinceTs != 0L && (dateUtil.now() - highSinceTs) >= T.hours(2).msecs()
            // 2026-12-26, per explicit request: the SMS, the note and the mark only when the escalation really happened. 26 Dec
            // 01:52 and 02:23 wrote UnHTC while reductionHolds refused it, so the trail claimed a tier change that never came.
            if (highSustained && !mealSeen && readyToRun("UnexplainedHighTierC", 30)) {
                if (escalateToStuckHighTierC()) {
                    sendSms("UnexplainedHighTierC: g=${round(g / 18.0182, 1)} high 2h+, no meal/UAM seen -> TierC", noteTag = true)
                    addCarePortalNote("UnHTC", smsText = lastSmsText) // 5 chars -- no Graph4NoteLabel truncation collision, see that file
                    markRun("UnexplainedHighTierC")
                } else {
                    aapsLogger.debug(LTag.APS, "UnexplainedHighTierC: the Tier C escalation was refused - not marked, will try again")
                }
            }
        }

        // --- SustainedHighTierC (2026-12-24, per explicit request): the rule itself is in SustainedHigh.kt. A fourth way
        // into the same escalateToStuckHighTierC()/revert mechanism as the three above, and the only one that does not ask
        // why the high is there. Over 10.5 mmol for two hours is long enough on its own, unless HP2 says the fall has
        // already started.
        run {
            val now = dateUtil.now()
            val since = nextSustainedHigh(now, glucoseStatus.glucose, preferences.get(LongNonKey.ApsAutoIsfSustainedHighSince))
            preferences.put(LongNonKey.ApsAutoIsfSustainedHighSince, since)
            val hp = hypoPrediction2Mmol(
                glucoseStatus.glucose, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, iobData.iob, mealData.mealCOB, bgAcce
            )
            // 2026-12-26, per explicit request: the note and the mark only when the escalation really happened, as for UnHTC.
            if (sustainedHighTierCDue(now, since, hp) && readyToRun("SustainedHighTierC", 30)) {
                if (escalateToStuckHighTierC()) {
                    sendSms(
                        "SustainedHighTierC: g=${round(glucoseStatus.glucose / 18.0182, 1)} over 10.5 for 2h, HP2=${round(hp ?: 0.0, 2)} -> TierC",
                        noteTag = true
                    )
                    addCarePortalNote("HiTC", smsText = lastSmsText) // 4 chars -- no Graph4NoteLabel truncation collision, see that file
                    markRun("SustainedHighTierC")
                } else {
                    aapsLogger.debug(LTag.APS, "SustainedHighTierC: the Tier C escalation was refused - not marked, will try again")
                }
            }
        }

        // --- StuckHighTierC: added 2026-09-13, per explicit request. Owns the revert side of
        // escalateToStuckHighTierC() (see that function's own doc comment for the activation side,
        // called from both StuckHighRescue branches, PoorResponseRescueStage2, and UnexplainedHighTierC
        // above -- one shared latch/revert regardless of which of the three triggered it). Runs
        // every cycle, unthrottled -- the revert check must never wait behind a readyToRun() throttle,
        // since it is this automation's only defence against outliving the high it was escalated for.
        // No ongoing per-cycle reassert is needed here (unlike OldPodInsReqBoost's own reassert): once
        // escalateToStuckHighTierC() has pointed ApsAutoIsfStandardProfileName/ApsAutoIsfLowProfileName
        // themselves at Standard110/Low90, every OTHER automation that resolves "the current Standard/
        // Low profile" already reads those same, now-escalated prefs -- there is nothing left in this
        // file that would silently revert the escalation out from under this latch the way OldPod's
        // reassert has to guard against.
        //
        // Revert condition is BG<7.5mmol alone (no falling/delta requirement, unlike OldPodInsReqBoost's
        // own revert) -- 7.5mmol is comfortably above any hypo range, so this reverts well before a
        // genuine fast fall could ever reach a level where fighting a real hypo-protection automation's
        // own role choice would matter (and if one of those DOES reassign a role pref first, that is a
        // more urgent, deliberate override this automation should not fight -- see escalateToStuckHigh-
        // TierC's own early-return-if-already-active guard, which makes a stale re-fire here harmless).
        // Restores whichever rung Standard/Low were ACTUALLY on before escalation (not assumed TierA),
        // and reverses the same TierB/C delivery-nudge coupling MorningRoleSwap/resetStandardAndLowTiersToA
        // use, computed against the RESTORED rung so reverting from TierC back to an already-elevated
        // TierB (rather than all the way to TierA) correctly stays a no-op nudge.
        run {
            if (!preferences.get(BooleanKey.ApsAutoIsfStuckHighTierCActive)) return@run
            if (reductionHolds(false, "stuck high tier C off")) return@run
            val g = glucoseStatus.glucose
            if (g >= 135.1 /* 7.5 mmol */) return@run
            val escalatedLow = preferences.get(StringKey.ApsAutoIsfLowProfileName)
            val escalatedStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
            // 2026-12-24, per explicit request: only put roles back while the tier this escalation set is still the one
            // in force. A tier moved since -- by hand, or by a hypo reset to Tier A -- wins, and this stands down.
            val liveIndex = sharedRoleLadderIndex(escalatedStandard, escalatedLow)
            if (liveIndex != 2) {
                preferences.put(BooleanKey.ApsAutoIsfStuckHighTierCActive, false)
                preferences.put(StringKey.ApsAutoIsfStuckHighTierCPrevRung, "")
                preferences.put(StringKey.ApsAutoIsfStuckHighTierCPrevLowRole, "")
                aapsLogger.debug(LTag.APS, "StuckHighTierC stood down: role tier is now $liveIndex, not the Tier C it set")
                return@run
            }
            // The rung Tier C was reached from, and the names it holds now. A value that is not a number comes from a
            // build that kept names here; Tier A is the safe read, since it asks for less insulin than Tier B.
            val savedRung = preferences.get(StringKey.ApsAutoIsfStuckHighTierCPrevRung).trim().toIntOrNull()?.coerceIn(0, 2) ?: 0
            val savedLow = rungRoleName(savedRung, low = true)
            val savedStandard = rungRoleName(savedRung, low = false)
            // 2026-10-07: a role changed by hand since escalation (e.g. the coded-profiles dialog) keeps its new value, and a
            // saved name that is no longer a stored profile is not written back.
            val restoredLow = if (tierCRoleRestorable(savedLow, escalatedLow.trim(), preferences.get(StringKey.ApsAutoIsfLowTierCProfileName).trim())) savedLow else ""
            val restoredStandard = if (tierCRoleRestorable(savedStandard, escalatedStandard.trim(), preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName).trim())) savedStandard else ""
            if (savedLow.isNotBlank() && restoredLow.isBlank()) aapsLogger.debug(LTag.APS, "StuckHighTierC off: kept Low=$escalatedLow, saved $savedLow not restored")
            if (savedStandard.isNotBlank() && restoredStandard.isBlank()) aapsLogger.debug(LTag.APS, "StuckHighTierC off: kept Standard=$escalatedStandard, saved $savedStandard not restored")
            // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
            val currentProfileName = profileFunction.getOriginalProfileName()
            val restoredTarget = when {
                currentProfileName == escalatedLow && restoredLow.isNotBlank() -> restoredLow
                currentProfileName == escalatedStandard && restoredStandard.isNotBlank() -> restoredStandard
                else -> ""
            }
            if (restoredTarget.isNotBlank()) {
                if (!switchProfileIfNeeded(restoredTarget, reassertSame = true, automation = "StuckHighTierC restore")) return@run
                // Current roles and delivery band follow the effective-profile event, not this request.
            } else {
                if (restoredLow.isNotBlank()) preferences.put(StringKey.ApsAutoIsfLowProfileName, restoredLow)
                if (restoredStandard.isNotBlank()) preferences.put(StringKey.ApsAutoIsfStandardProfileName, restoredStandard)
                // 2026-12-10, per explicit request: the previous band comes from the roles as they are now, not a fixed B/C.
                // When TierARst had already put the roles back on A, the old fixed value took a second -0.01 off the SMB
                // baseline (and -0.25 off MildBst) for one tier change, so the baseline drained to its 0.10 floor.
                applyRoleTierDeliveryNudge(
                    roleTierBandForIndex(sharedRoleLadderIndex(escalatedStandard, escalatedLow)),
                    roleTierBandForIndex(sharedRoleLadderIndex(restoredStandard.ifBlank { escalatedStandard }, restoredLow.ifBlank { escalatedLow }))
                )
            }
            preferences.put(BooleanKey.ApsAutoIsfStuckHighTierCActive, false)
            preferences.put(StringKey.ApsAutoIsfStuckHighTierCPrevRung, "")
            preferences.put(StringKey.ApsAutoIsfStuckHighTierCPrevLowRole, "")
            sendSms("StuckHighTierC off: BGL ${round(g / 18.0182, 1)} -> Standard=${restoredStandard.ifBlank { escalatedStandard }} Low=${restoredLow.ifBlank { escalatedLow }}", noteTag = true)
            addCarePortalNote("STCOf", smsText = lastSmsText) // 5 chars -- no Graph4NoteLabel truncation collision, see that file
        }

        applyDayTierBFloor(glucoseStatus.glucose, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta)
        dayTierBFloorOff(glucoseStatus.glucose)

        // --- NightFrSkip: one-shot 1–2 cycle FastRise skip inside the 00:30-04:00 0.6U/10min cap ---
        // 4 Sep 2026 03:40-04:02: BG 6.4→8.0 while FastRise 750 chopped Req 0.77-1.11 to 0.05 SMB every
        // ~60s (~0.70U over 18 min). First SMBs at 03:40-03:42 were already ratio×Req (FastRise still
        // "--"); the lag was the later chop, not a stuck Low profile (OffP-1 at 03:02 had expired ~03:32,
        // basal 0.40→0.50). Daytime BMild would skip FastRise for 30 min AND raise the delivery ratio AND
        // trigger Tier 3 -- more insulin, not the same total earlier. This block only restores the
        // already-computed microBolus for this cycle plus the next (~2 min), then FastRise 750 resumes.
        // The 00:30-04:00 0.6U/10min cap in determine_basal() still binds (placed AFTER the skip restore).
        //
        // Named Low profile is NOT a veto and this does NOT switch to Standard. FastRise skip is
        // profile-independent; OvernightDuraRescue already owns a 60-min Standard lift for a plateaued
        // high. Switching Standard here would re-arm OffP-1's !onLow gate (the 01:00/01:31/02:31/03:02
        // re-apply pattern the same night) and change basal/ISF for 30-60 min -- a different, larger
        // action than "give the InsReq FastRise just chopped". profile_percentage==100 still required
        // so a genuine 50% hypo overlay stays protected.
        //
        // Gates are FastRise-750's own band (not BMild's IOBΔ5>0.40): while 0.05 SMBs are landing, IOBΔ5
        // stays under BMild's floor by construction. Own key, no bmildFiredThisCycle, no Tier 3, no
        // ratio/TT/ppWeight write. 60-min readyToRun is the one-shot; the 2-min skip window is the same
        // key with readyToRun("NightFrSkip", 2) at the determine_basal() call site.
        run {
            if (!readyToRun("NightFrSkip", 60)) return@run
            if (!(profile_percentage == 100 && activeTtMgdl() == null
                    && preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)
                    && isTimeBetween(0, 30, 4, 0))) return@run
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val rawDelta5 = ukfRawMetrics().delta5 ?: -9999.0
            val iobNow = iobData.iob
            val fire = g > 117.0 /* 6.5 mmol */ && g <= 144.1 /* 8.0 mmol */
                && d >= 4.5 /* 0.25 mmol -- FastRise mild-tier floor */
                && sd >= 2.7 /* 0.15 mmol */
                && rawDelta5 >= 4.5 /* 0.25 mmol */
                && iobNow <= 1.0
                && smbSum10Min() < 0.6
                && !checkAutomationState("LowBG", "50recent")
                && !mjActive()
                && recentSteps5Minutes <= 20 && recentSteps30Minutes <= 100
            if (fire) {
                markRun("NightFrSkip")
                sendSms("NightFrSkip: g=${String.format(Locale.getDefault(), "%.1f", g / 18.016)} d=${String.format(Locale.getDefault(), "%.2f", d / 18.016)} iob=${round(iobNow, 2)}", noteTag = true)
                addCarePortalNote("NtFRSk", smsText = lastSmsText)
            }
        }

        // --- OffHighProf: overnight BGL falling on non-standard profile → drop to acce 0.18 / iobTH 18% ---
        // Fires when NOT on the Low profile (i.e. on a named high/steroid profile), Steroids Off, no TT.
        // 30-min floor throttle matches the temporary low-profile duration and prevents another
        // profile-changing block from re-arming OffP-1/OffP-2 within that protection window.
        run {
            if (!readyToRun("OffHighProf", 30)) return@run
            val g  = glucoseStatus.glucose
            val d  = glucoseStatus.delta
            // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
            val onCurrentProfile = profileFunction.getOriginalProfileName() == preferences.get(StringKey.ApsAutoIsfLowProfileName)
            val noTT = activeTtMgdl() == null
            val steroidOff = steroidsOffGate()
            // Hypo-prediction gate: only back off (drop to the low profile + acce 0.18 / iobTH 18) when a
            // low is actually predicted, not merely because BGL happens to be under 7.5 and drifting down
            // overnight. Without this the two blocks below fire on most quiet nights, and since the profile
            // switch re-arms every time its own 30-min duration expires (the "!onCurrentProfile" gate goes
            // true again on revert), that kept the low profile in place for much of 01:00-06:00 in 30-min
            // chunks -- while acce/iobTH, which are NOT reverted with it, stayed suppressed throughout.
            // Fails OPEN (allows the block to fire) when HP2 can't be evaluated -- see hypoPrediction2Mmol().
            // This is a hypo-protective action, so the safe default on missing data is the pre-existing
            // behaviour rather than silently withholding a back-off that might be warranted.
            val hpNow = hypoPrediction2Mmol(g, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, iobData.iob, mealData.mealCOB, bgAcce)
            val hypoPredicted = hpNow == null || hpNow < 5.0
            // Tightened exit for HighNight00AM's own escalation only (see that block's own doc comment):
            // its entry now requires BGL>6.5mmol with ALL THREE deltas each >=0.1mmol rising, so reverting
            // on this block's normal shared 7.5mmol/single-delta gate would overlap almost the entire entry
            // range and flip-flop on ordinary CGM noise -- the exact pattern the EveningTH/NightIobCeiling
            // regression note elsewhere in this file warns against repeating. Scoped to the "HnAM"
            // automation-state tag so every OTHER caller of this block (NightAcce, MJrecentCurrProfAcce)
            // keeps the original, untouched 7.5mmol/single-delta gate below.
            val nightHighAmTag = checkAutomationState("Profile", "HnAM")
            // Block 1: 01:00–06:00, not on Current Profile, pct >= 100 -- BG/delta gate depends on tag above
            val ohb1 = if (nightHighAmTag) {
                isTimeBetween(1, 0, 6, 0) && g < 117.1 /* 6.5 mmol */
                    && d <= 0.0 && glucoseStatus.shortAvgDelta <= 0.0 && glucoseStatus.longAvgDelta <= 0.0
                    && profile_percentage >= 100 && !onCurrentProfile && noTT && steroidOff
            } else {
                isTimeBetween(1, 0, 6, 0) && g < 135.1 && d <= -0.9 /* 0.05 mmol falling */
                    && profile_percentage >= 100 && !onCurrentProfile && noTT && steroidOff
            }
            // Block 2: 05:00–05:30, g <= 7.5 mmol, pct = 100, not on Current Profile
            val ohb2 = isTimeBetween(5, 0, 5, 30) && g <= 135.1
                && profile_percentage == 100 && !onCurrentProfile && noTT && steroidOff
            val ohBlock = when { ohb1 -> "1"; ohb2 -> "2"; else -> null }
            // 2026-11-27, per explicit request: not within 30 min of a suspected compression low (CompSusp). 27 Nov 02:29 Live: a
            // compression drop 8.3 -> 6.0 set OffP-1 at 02:33, and Live then stayed on Profile70 (Low Tier A) for the rest of the night.
            // (No log line here: invoke() is near the JVM method size limit that broke the v4 build on 26 Nov.)
            if (ohBlock != null && !compressionSuspectedWithin(dateUtil.now(), 30) && (isTimeBetween(22, 0, 6, 0) || hypoPredicted)) {
                // !rescueActive gates ONLY the profile switch, same as MJrecentCurrProfAcce/NightAcce
                // below -- acce/iobTH still apply regardless of an active rescue (previously the whole
                // block, including these two, was wrongly gated on !rescueActive as well).
                if (!rescueActive) switchToLowAtSharedTier(30)
                setBgAccelIsfWeight(0.18)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 18)
                if (nightHighAmTag) setAutomationState("Profile", "C100")
                sendSms("OffHighProf [b$ohBlock]: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)} HP2=${hpNow?.let { String.format("%.1f", it) } ?: "--"}", noteTag = true)
                addCarePortalNote("OffP-$ohBlock", smsText = lastSmsText)
                markRun("OffHighProf")
            }
        }

        // --- Battery1%: when phone battery drops to <=1%, switch to the configured safety profile and alert ---
        // Do not restrict this to particular Profile automation states or a 100% profile: a bolus,
        // temporary low/exercise profile, or future state must not suppress the critical 1% warning.
        // Self-guarding: once the configured safety profile is active, this block no longer matches.
        // Live-pump-only: skip entirely on Virtual Pump (model() == GENERIC_AAPS is how this codebase
        // identifies it elsewhere, e.g. TriggerPumpBatteryLevelTest).
        // No cannula-age gate — that threshold (80h) was pod-specific and doesn't generalize to tubed
        // pumps with independent infusion-set lifespans; critical phone battery should react regardless.
        // 20-min floor throttle added on top of the state guard (see readyToRun() usage note).
        // Fixed 2026-08-27: the target profile name was a hardcoded literal ("Current Profile50") with
        // no configurability -- the one coded profile role that wasn't a preference like Standard/Low,
        // and wasn't covered by ProfileRoleSanityCheck below until now. Now ApsAutoIsfSafetyProfileName,
        // defaulting to that same literal so existing installs see no behavior change.
        // 2026-10-28, per explicit request:
        // - The battery level is null until the phone has reported it once. receiverStatusStore.batteryLevel reads that
        //   as 0%, so the safety profile could start right after an app start or an install.
        // - The warning (notification, note, SMS) goes out once per low battery episode, whatever the glucose.
        // - The switch itself needs BG < 7.0 mmol/L and delta and short delta at most +0.1 mmol/L: half basal for the
        //   hours after the phone dies is wrong for a high or rising BG. Otherwise it is tried again every loop.
        val knownBattery = receiverStatusStore.lastChargingEvent?.batteryLevel
        val batteryAt1 = knownBattery != null && knownBattery <= 1
        val livePump = activePlugin.activePump !is VirtualPump
        if (knownBattery != null && knownBattery > 1) lowBatteryWarned = false
        if (batteryAt1 && livePump && !lowBatteryWarned) {
            lowBatteryWarned = true
            uiInteraction.addNotification(Notification.PERMISSION_BATTERY, "Batt1%", Notification.URGENT)
            addGraphAnnouncement("Batt1%")
            addCarePortalNote("Bt<1%")
            sendSms("LowBattery")
            sendSmsToNumbers("LowBattery", StringKey.SmsBattAlertNumbers)   // additionally targets SmsBattAlertNumbers
        }
        // --- Batt10% (2026-11-16, per explicit request): SMS when the phone battery is under 10%, not charging and lower than
        // the level seen last loop; at most once per 2 h. Real loop phone only, like Battery1%. "Falling" needs a previous
        // reading, so nothing is sent until the first drop after a start. Sends to the normal and the Battery-alert numbers,
        // plus a "Bt<10%" note. Independent of the 1% warning and its safety-profile switch above.
        val batt10Charging = receiverStatusStore.lastChargingEvent?.isCharging == true
        val batt10Prev = batt10LastSeen
        batt10LastSeen = knownBattery
        if (knownBattery != null && batt10Prev != null && knownBattery < 10 && knownBattery < batt10Prev && !batt10Charging
            && livePump && readyToRun("Batt10pcSms", 120)) {
            val text = "LowBattery <10% ($knownBattery%)"
            sendSms(text)
            sendSmsToNumbers(text, StringKey.SmsBattAlertNumbers)
            addCarePortalNote("Bt<10%")
            markRun("Batt10pcSms")
        }
        if (readyToRun("Battery1pc", 20)
            // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
            && profileFunction.getOriginalProfileName() != preferences.get(StringKey.ApsAutoIsfSafetyProfileName)
            && batteryAt1
            && livePump
            && glucoseStatus.glucose < 7.0 * 18.0
            && glucoseStatus.delta <= 0.1 * 18.0
            && glucoseStatus.shortAvgDelta <= 0.1 * 18.0) {
            switchProfileIfNeeded(preferences.get(StringKey.ApsAutoIsfSafetyProfileName), 0)
            markRun("Battery1pc")
        }

        // --- BatteryOver1%: when battery recovers above 1%, restore Current ProfileReal ---
        // Keys on being on the configured safety-profile name (the battery-drop profile) rather than a
        // state flag: that name uniquely marks the battery state, since a hypo 50% is a *percentage* on
        // ProfileReal (different name, profile_percentage==50). This replaced the old guard which
        // required checkAutomationState("Profile","Batt1%") — a flag Battery1pc never set, so recovery
        // never fired — and a "profile_percentage == 50" branch that would have wrongly matched (and
        // cancelled) a hypo 50%.
        // 5-min floor throttle added on top of the profile guard (see readyToRun() usage note).
        if (readyToRun("BatteryOver1pc", 5)
            // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
            && profileFunction.getOriginalProfileName() == preferences.get(StringKey.ApsAutoIsfSafetyProfileName)
            && receiverStatusStore.batteryLevel > 1) {
            switchToStandardAtSharedTier(0)
            sendSms("AllOK Batt", noteTag = true)
            setAutomationState("Profile", "AllOK")
            addCarePortalNote("bat>1", smsText = lastSmsText)
            markRun("BatteryOver1pc")
        }

        // --- ProfileRoleSanityCheck: non-blocking warning if a coded profile role doesn't resolve to a
        // real profile in the current profile store. Added 2026-08-27 per explicit request. Deliberately
        // ignorable -- a NORMAL-level notification only, never blocks dosing or forces a fix -- since the
        // underlying switchProfileIfNeeded()/getProfileName() comparisons this guards are already
        // null-safe (they no-op rather than throw); this exists purely so a name mismatch is surfaced
        // instead of silently doing nothing across the ~30 automations that read these three roles.
        // 6-hour throttle: this is a slow-changing configuration concern, not something worth checking
        // every cycle.
        if (readyToRun("ProfileRoleSanityCheck", 360)) {
            val profileStoreForCheck = activePlugin.activeProfileSource.profile
            val roleChecks = listOf(
                "Standard" to preferences.get(StringKey.ApsAutoIsfStandardProfileName),
                "Low" to preferences.get(StringKey.ApsAutoIsfLowProfileName),
                "Safety" to preferences.get(StringKey.ApsAutoIsfSafetyProfileName)
            )
            val missingRoles = roleChecks.filter { (_, name) -> profileStoreForCheck?.getSpecificProfile(name) == null }
            if (missingRoles.isNotEmpty()) {
                val missingNames = missingRoles.joinToString(", ") { it.first }
                uiInteraction.addNotification(id = 9020, text = "ProfileRole: $missingNames profile(s) not found -- check Settings", level = Notification.NORMAL)
                addCarePortalNote("ProfRoleMissing")
            }
            markRun("ProfileRoleSanityCheck")
        }

        // --- HighOldPod: sets a brief TT 5.0 + 110% profile when cannula is stale (>=60h) or fresh (<=6h) ---
        // Preconditions: no TT, profile=100%. Guards: MJ=NOMJremains state + bolus >=90 min ago.
        // 5-min floor throttle added on top of the preconditions (see readyToRun() usage note).
        if (readyToRun("HighOldPod", 5) && profile_percentage == 100 && activeTtMgdl() == null
            && checkAutomationState("MJ", "NOMJremains")) {
            val g  = glucoseStatus.glucose
            val d  = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val ld = glucoseStatus.longAvgDelta
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            val cannulaH = hoursSinceCurrentPodChange()
            val oldOrNew = cannulaH != null && (cannulaH >= 60.0 || cannulaH <= 6.0)
            if (g >= 180.2 /* 10.0 mmol */ && d in 1.8..5.4 /* 0.1–0.3 mmol */
                && sd >= 1.8 /* 0.1 mmol */ && ld >= 0.0
                && lastBolusMin >= 90 && oldOrNew) {
                startTempTargetIfNeeded(90.1 /* 5.0 mmol */, 5)
                if (steroidManaged()) {
                    requestHighOldPodSteroidIncrease(dateUtil.now())
                } else {
                    val targetProfile = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
                    switchProfileIfNeeded(targetProfile, 30, automation = "HighOldPod")
                    startProfilePercentFor(110, 5, targetProfile, "HighOldPod")
                }
                setBgAccelIsfWeight(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
                addCarePortalNote("Old")
                sendSms("HighOldPod: g=${String.format("%.1f", g / 18.016)} cannula=${String.format("%.1f", cannulaH)}h")
                markRun("HighOldPod")
            }
        }

        // --- Shower12: drops iobTH to 12% during quiet morning rise (no steps, no COB, long post-bolus) ---
        // 5-min floor throttle added on top of the preconditions (see readyToRun() usage note).
        if (readyToRun("Shower12", 5) && profile_percentage > 50 && iobThresholdPercent > 12
            && steroidsOffGate() && !hypoOrCompressionWarningWithin(dateUtil.now(), SHOWER_WARNING_BLOCK_MINUTES)) {
            val g  = glucoseStatus.glucose
            val d  = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val tt = activeTtMgdl()
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            // 2026-10-30, per explicit request: when 10-99 steps rule out the quiet-morning test, a raw jump of 0.9 mmol or more
            // in 5 min (shower steam, findRawJump) decides instead. 100 or more steps is walking, which also makes raw jump.
            val steps60 = recentSteps60Minutes
            val rawJump = if (steps60 in 10..99) findRawJump(recentRawLibre().map { it.first to it.third }, dateUtil.now()) else null
            if (isTimeBetween(5, 30, 8, 30)
                && g <= 144.1 /* 8.0 mmol */ && d >= 6.3 /* 0.35 mmol */ && sd >= 4.5 /* 0.25 mmol */
                && (steps60 < 10 || rawJump != null) && mealData.mealCOB == 0.0 && lastBolusMin >= 180
                && (tt == null || tt <= 127.9 /* 7.1 mmol */)) {
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 12)
                val rawText = rawJump?.let { " raw +${String.format(Locale.getDefault(), "%.1f", it / 18.016)}" } ?: ""
                sendSms("Shower12$rawText: g=${String.format(Locale.getDefault(), "%.1f", g / 18.016)} iobTH=${iobThresholdPercent}", noteTag = true)
                addCarePortalNote("Shwr12$rawText", smsText = lastSmsText)   // careportal note (SMS-only before, so no careportal trail): logs the iobTH 12 drop
                markRun("Shower12")
            }
        }

        // --- HighNight00AM: overnight rising BGL (>6.5 mmol) -- switch to Standard at current tier ---
        // Re-enabled 2026-09-16 in a NARROWER form than the original 2026-08/09 design. The original also
        // raised iobTH to 51 and acce to 0.50 to let the higher Standard profile actually correct -- but
        // that directly fought NightIobCeiling (added after the 6->7 Aug 2026 hypo, which LOWERS the same
        // two knobs across the same hours), so it was disabled outright rather than left to lose that race
        // every ~5 min (see git history for the original disabled block). This version drops the iobTH/acce
        // override entirely -- it ONLY does the Standard-vs-Low profile toggle at the current shared tier
        // (switchToStandardAtSharedTier, the same lever OffHighProf already reverts), so it no longer
        // touches anything NightIobCeiling owns. Real evidence motivating the return: Client's overnight
        // AIV log for 15/16 Sep showed BGL climb 6.7->7.9mmol over 02:40-03:21 with Req 0.2-0.5U every
        // cycle and zero SMBs the whole time (iobTH pinned at its NightIobCeiling-capped 2.51U, all of the
        // modest correction going out via TBR alone) -- a real instance of the "largely uncorrected"
        // consequence the original disable comment accepted.
        // Window narrowed to 02:00-04:00 (from 01:00-05:45) and entry raised to >6.5mmol with ALL THREE
        // deltas (Delta/SDelta/LDelta) each >=0.1mmol confirming a genuine sustained rise, not the
        // original's single-delta gate -- both changes explicitly chosen to keep real separation from
        // OffHighProf's own revert condition and avoid the every-5-min flip-flop pattern documented in the
        // EveningTH/NightIobCeiling regression note elsewhere in this file. Dropped from the original:
        // the iobTH<=50/old-cannula branch2 alternate trigger, and the 4.2mmol temp-target-based dosing
        // nudge (a separate escalation technique used elsewhere, e.g. HighOver6.0ok1) -- neither was part
        // of this redesign; add back if wanted.
        // 2026-09-23, per explicit request: end of window extended 04:00->07:00 (start unchanged at
        // 02:00), so it now covers the same dawn stretch HiBrkTwilight owns (04:00-07:00) up to
        // HiBrkDayMid's own 07:00 start. Real evidence: 23 Sep, all three deltas cleared 0.1mmol
        // together only briefly, 04:45-04:48, right as BGL first passed 6.5mmol during a plateau
        // HiBrkTwilight's TT-only nudge wasn't enough for -- the old 04:00 cutoff meant this block
        // could never have reached that moment at all. Firing order vs HiBrkTwilight left unchanged:
        // this still requires activeTtMgdl() == null, so an active HiBrkTwilight TT still blocks it
        // until that TT clears (2min, per its own duration).
        // Sets automation state Profile=HnAM while active so OffHighProf can apply a matching
        // tightened exit (see that block's own doc comment) instead of its normal shared 7.5mmol/
        // single-delta gate; OffHighProf clears the tag back to C100 when it reverts.
        // 60-min floor throttle added on top of the preconditions (see readyToRun() usage note).
        if (readyToRun("HighNight00AM", 60) && activeTtMgdl() == null && steroidsOffGate()) {
            val g  = glucoseStatus.glucose
            val d  = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val ld = glucoseStatus.longAvgDelta
            val baseOk = isTimeBetween(2, 0, 7, 0) && g > 117.1 /* 6.5 mmol */
                && d >= 1.8 /* 0.1 mmol */ && sd >= 1.8 /* 0.1 mmol */ && ld >= 1.8 /* 0.1 mmol */
            if (baseOk) {
                switchToStandardAtSharedTier(30)
                setAutomationState("Profile", "HnAM")
                sendSms("HighNight00AM: g=${String.format(Locale.getDefault(), "%.1f", g / 18.016)} d=${String.format(Locale.getDefault(), "%.2f", d / 18.016)} sd=${String.format(Locale.getDefault(), "%.2f", sd / 18.016)} ld=${String.format(Locale.getDefault(), "%.2f", ld / 18.016)}", noteTag = true)
                addCarePortalNote("HnAM", smsText = lastSmsText)
                markRun("HighNight00AM")
            }
        }

        // --- ActivityProf50%: sets 50% profile for 180 min during the 6.8mmol Activity TT, BGL
        // stable/falling. Corrected per user: the TT check is an exact match on 6.8mmol (not the
        // 7.3-7.9mmol range this previously guarded on, which never matched the real Activity TT
        // at all), using fuzzyEquals/mmolToMgdl. Also guards against Bolus2/BolusGiven71's own
        // brief 6.8mmol post-bolus TT (same numeric value) via the shared Profile=Bolus state, so a
        // 5-minute post-bolus TT can't be misread as an Activity session and trigger a 180-minute
        // 50% profile drop. Note/SMS text corrected to match the screenshot exactly ("Ac50" /
        // "ActivityProf50% Acce", not the old dynamic g=-value SMS text).
        // 5-min floor throttle added on top of the precondition (see readyToRun() usage note).
        // 2026-11-25, per explicit request: any TT with the Activity reason (any target, not only 6.8), BG <= 8.5 only (the
        // delta check is gone), and the action is Tier A Low at 100% with no time limit instead of the running profile at
        // 50% for 180 min. The rung in force before is saved (ApsAutoIsfActivityPrevRung) and ActivityOff puts the roles
        // back from it. Once per activity session: that saved rung doubles as the "drop active" latch. BG <= 8.5 is kept on
        // purpose: ActivityOff ends the drop at >= 9.5, and the gap stops a start/stop flip-flop around one value.
        // 2026-11-28, per explicit request: no Tier A Low drop while a Steroid profile runs (ActivityOff would then end on Standard)
        if (readyToRun("ActivityProf50", 5) && profile_percentage == 100 && !checkAutomationState("Profile", "Bolus") &&
            preferences.get(StringKey.ApsAutoIsfActivityPrevRung).isBlank() && !steroidManaged()
        ) {
            val tt = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())
            if (tt != null && tt.reason == TT.Reason.ACTIVITY && !isCodedControlTt(tt) && glucoseStatus.glucose <= 153.1 /* 8.5 mmol */ &&
                tt.timestamp != acLoaHeldForTtTs
            ) {
                val prevStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName).trim()
                val prevLow = preferences.get(StringKey.ApsAutoIsfLowProfileName).trim()
                val lowA = resolveTieredProfileName(StringKey.ApsAutoIsfLowTierAProfileName, StringKey.ApsAutoIsfLowProfileName).trim()
                // The effective-profile event moves both roles to Tier A (alignEffectiveProfileRoles), as for any role switch.
                if (prevStandard.isNotBlank() && lowA.isNotBlank() && switchProfileIfNeeded(lowA, reassertSame = true)) {
                    // The rung, not the names (2026-12-24, per explicit request): ActivityOff looks the names up again, so
                    // re-picking a coded profile cannot strand it on one you replaced.
                    preferences.put(StringKey.ApsAutoIsfActivityPrevRung, sharedRoleLadderIndex(prevStandard, prevLow).coerceAtLeast(0).toString())
                    preferences.put(StringKey.ApsAutoIsfActivityPrevLowRole, "")
                    setBgAccelIsfWeight(0.02)
                    sendSms("ActivityLowA: Activity TT ${round(tt.lowTarget / 18.0182, 1)}, BG ${round(glucoseStatus.glucose / 18.0182, 1)} -> $lowA (Tier A Low) Acce", noteTag = true)
                    addCarePortalNote("AcLoA", smsText = lastSmsText)
                    markRun("ActivityProf50")
                }
            }
        }

        // Code port of "ActivityOff 70_0.70 0.35": exit criteria for ActivityProf50%'s 50% profile
        // drop — 3 branches (still on the 6.8mmol Activity TT but BGL climbed too high; TT already
        // ended with BGL stabilising/rising and cannula not brand-new; or a bolus was just given).
        // Restores ProfileReal, acce to 0.35, iobTH to 70%. Original action list had no CarePortal
        // note, kept minimal to match exactly.
        // 2026-11-25, per explicit request: ends ActivityProf50's Tier A Low drop (the saved-rung latch), not any 50% profile;
        // waits while a 50% (e.g. Set50 hypo protection) runs so it cannot cut that short; branch 1 is any Activity-reason TT;
        // and it no longer cancels the Activity TT (ActTtHighPause handles BG over 10.0). It puts back the saved roles and
        // switches to the saved Standard profile.
        // Blank still means no drop is running; the rung is read into names below.
        val activityPrevRung = preferences.get(StringKey.ApsAutoIsfActivityPrevRung).trim()
        if (readyToRun("ActivityOff", 5) && activityPrevRung.isNotBlank() && profile_percentage == 100) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val ttEntry = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())
            val tt = ttEntry?.lowTarget
            val cannulaH = hoursSinceLastCannulaChange() ?: 0.0
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            val delayedBolusPending = preferences.get(LongKey.DelayedBolusBlockSmbUntil) > dateUtil.now()
            val aoB1 = ttEntry != null && ttEntry.reason == TT.Reason.ACTIVITY && g >= 171.2 /* 9.5 mmol */
            val aoB2 = tt == null && g <= 153.1 /* 8.5 mmol */ && d >= 1.8 /* 0.1 mmol */
                && g >= 108.1 /* 6.0 mmol */ && cannulaH >= 3.0
            // Suppressed while a delayed-bolus window is pending: a bolus alone (the original, or a
            // later correction/meal bolus during the wait) isn't evidence of recovery here — it's
            // specifically what started the wait. aoB1/aoB2 (real BG-based recovery) stay active; only
            // the "a bolus was just given" heuristic is disabled for these 85 min, otherwise almost any
            // bolus during the window reverts the profile and the delayed-bolus wait becomes pointless.
            val aoB3 = lastBolusMin <= 10 && !delayedBolusPending
            // 2026-11-26, per explicit request: a high fast rise (see highFastRiseNow) puts the higher tier back at once, with or
            // without the Activity TT; AcLoA then stays off for the rest of that TT.
            val aoB4 = highFastRiseNow
            if (aoB1 || aoB2 || aoB3 || aoB4) {
                if (aoB4 && ttEntry != null && ttEntry.reason == TT.Reason.ACTIVITY) acLoaHeldForTtTs = ttEntry.timestamp
                // A stored value that is not a number comes from a build that kept names here, and reads as Tier A. A rung
                // whose profile is missing falls through to switchToStandardAtSharedTier below, as a missing name always did.
                val savedRung = activityPrevRung.toIntOrNull()?.coerceIn(0, 2) ?: 0
                val activityPrevStandard = rungRoleName(savedRung, low = false)
                val prevLow = rungRoleName(savedRung, low = true)
                val store = activePlugin.activeProfileSource.profile
                if (prevLow.isNotBlank() && store?.getSpecificProfile(prevLow) != null) preferences.put(StringKey.ApsAutoIsfLowProfileName, prevLow)
                if (store?.getSpecificProfile(activityPrevStandard) != null) {
                    preferences.put(StringKey.ApsAutoIsfStandardProfileName, activityPrevStandard)
                    // 2026-11-28, per explicit request: the roles go back, the running Steroid profile stays
                    if (!steroidManaged()) switchProfileIfNeeded(activityPrevStandard, reassertSame = true)
                } else switchToStandardAtSharedTier()
                preferences.put(StringKey.ApsAutoIsfActivityPrevRung, "")
                preferences.put(StringKey.ApsAutoIsfActivityPrevLowRole, "")
                setBgAccelIsfWeight(0.35)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 70)
                sendSms("Activity 70_0.70 0.35 Acce${if (aoB4 && !(aoB1 || aoB2 || aoB3)) " (fast rise BG ${round(g / 18.0182, 1)})" else ""}", noteTag = true)
                addCarePortalNote("ActOff", smsText = lastSmsText)   // careportal note (SMS-only before, so no careportal trail): logs the Activity 50% exit (TT cancel, profile 100, acce 0.35, iobTH 70)
                markRun("ActivityOff")
            }
        }

        // --- SMB delivery ratio reset: restore the resting baseline (ApsAutoIsfSmbDeliveryBaseline,
        // default 0.14) once no TT is active. The strengthening autos (BolusGiven bg3, BolusGivenMild)
        // each set a boosted delivery alongside a 2-min TT, so "no TT" means the boost window has ended
        // → restore baseline. Runs BEFORE the boost blocks below on purpose: startTempTargetIfNeeded()
        // inserts the TT asynchronously (not visible until the next loop), so a reset placed after a
        // boost would see "no TT" and cancel the boost the same loop. Here it only ever sees a TT that
        // was set on a PREVIOUS loop, so it correctly holds the boosted ratio for the TT's 2 minutes.
        // While a Skittles 5.7 / manual TT is active the reset defers, and those paths already set baseline.
        // The recovery/protective autos' own setSmbDeliveryRatio(baseline) calls remain as a backup.
        // Guard is "NOT (fuzzily) at baseline" — i.e. boosted — rather than ">baseline": the pref reads
        // back a hair above the literal (float rounding), so a ">" guard would be true even AT baseline
        // and re-fire DelOff every loop. fuzzyEquals (±0.001) treats baseline as baseline and only an
        // actual boost as different. Baseline is now a live preference (no more manual retune needed
        // here) — just keep it more than 0.001 apart from whatever boost ratios are in use.
        // smbStacking/hardStackTarget computed here (not down in HardStackDelOff's own block below) so
        // this check can also exempt "currently sitting at HardStackDelOff's own reduced target while
        // stacking is still genuinely happening" — without that exemption, DelOff couldn't tell that
        // state apart from "elevated above baseline, needs restoring", and would fight HardStackDelOff
        // every single cycle: DelOff resets to baseline, HardStackDelOff immediately re-reduces it,
        // repeating for as long as stacking continued (alternating DelOff/HardStackDelOff CarePortal
        // notes every cycle instead of settling).
        val deliveryBaseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
        // 2026-12-10, per explicit request: not below 0.10, the lowest SMB delivery ratio the settings allow.
        val hardStackTarget = (deliveryBaseline - 0.03).coerceAtLeast(0.1)
        val smbStacking = smbInterval5Sec() < 65.0 && smbCount5Min() >= 4
        val atHardStackTarget = fuzzyEquals(smb_delivery_ratio, hardStackTarget)
        // restingDeliveryBaseline is tier-aware (2026-08-31, items 9/10): +0.15 (matching
        // BolusGivenMild's own flat boost) while the Standard role sits on an ELEVATED ladder rung
        // (Standard105/110, put there by MorningRoleSwapHigh), plain ApsAutoIsfSmbDeliveryBaseline at the
        // floor (Standard100). Computed live from the current Standard role -- no stored flag -- so
        // stepping back down (MorningRoleSwapNormal, AlarmHypoRoleRevert, or a manual re-pick to the
        // floor) un-elevates it automatically and a restart can't lose it. Used ONLY as the DelOff
        // resting-reset target below -- deliveryBaseline itself stays raw, so hardStackTarget, the
        // thresholdScale entry-gate calibration, and the hypo/overnight resets elsewhere are all
        // unaffected. This only lifts what SMBdel settles back to between boosts while the higher tier
        // is in effect.
        val standardRoleRung = ladderIndexOf(
            preferences.get(StringKey.ApsAutoIsfStandardProfileName),
            listOf(StringKey.ApsAutoIsfStandardTierAProfileName, StringKey.ApsAutoIsfStandardTierBProfileName, StringKey.ApsAutoIsfStandardTierCProfileName)
        )
        // 2026-10-08, per explicit request: the tier lift is now +0.08 (was +0.15, the figure in the comment above) and only
        // applies while BG is at least 7.0 mmol (126.1 mg/dL);
        // below that SMBdel settles to the plain baseline, so low-range SMBs are not enlarged by the elevated rung.
        val tierLiftActive = standardRoleRung >= 1 && glucoseStatus.glucose >= 126.1
        val restingDeliveryBaseline = (deliveryBaseline + (if (tierLiftActive) 0.08 else 0.0)).coerceAtMost(smb_delivery_ratio_max)
        // Time-based boost hold (2026-10-03): defer the reset while a StuckHighRescue/StuckRisingSlowly boost's hold is
        // running, even if its TT was cancelled. Released early if IOB reached the StuckHighRescue ceiling (0.40*maxIob)
        // or BG is no longer rising; HardStackDelOff and the hypo/overnight resets still override it directly.
        val boostHoldActive = dateUtil.now() < smbBoostHoldUntilMs
            && iobData.iob < 0.40 * constraintsChecker.getMaxIOBAllowed().value()
            && glucoseStatus.shortAvgDelta >= 0.0
        if (!boostHoldActive) smbBoostHoldUntilMs = 0L
        // 2026-11-14, per explicit request: no reset while OldPodInsReqBoost is active -- it re-applies baseline x1.3 every
        // cycle with no TT, so DelOff undid it each minute (12 Nov: a DelOff note every minute, the boost never held).
        // OldPodBstOff restores the baseline itself.
        val oldPodBoostActive = preferences.get(BooleanKey.ApsAutoIsfOldPodInsReqBoostActive)
        if (!fuzzyEquals(smb_delivery_ratio, restingDeliveryBaseline) && activeTtMgdl() == null && !boostHoldActive && !(atHardStackTarget && smbStacking) && !oldPodBoostActive) {
            setSmbDeliveryRatio(restingDeliveryBaseline)
            addCarePortalNote("DelOff")   // delivery ratio settled back to the (tier-aware) resting baseline
        }

        // MildOffsetZero restore: same "no active TT" timer as the delivery-ratio boost above — clears
        // the BolusGivenMild-under-5.9mmol offset-zero flag the moment its own 2-min TT expires.
        if (activeTtMgdl() == null && preferences.get(BooleanKey.ApsAutoIsfMildOffsetZeroActive)) {
            preferences.put(BooleanKey.ApsAutoIsfMildOffsetZeroActive, false)
        }

        // --- HardStackDelOff: forced delivery-ratio REDUCTION (not a full revert) on genuine SMB
        // stacking, independent of TT state. DelOff above only reverts when NO TT is active — it
        // correctly defers while bg3/mild's own short 2-min TT is running, but ALSO defers for any other
        // reason a TT happens to be active (e.g. the 5.7mmol hypo-protection TT can run 180 min), which
        // could leave an elevated ratio stuck well beyond its intended window. This checks the actual
        // stacking pattern instead: gap AND count both required (gap alone can look artificially low off
        // just 2-3 close SMBs; count alone doesn't confirm they're rapid) so both must agree stacking is
        // genuinely happening. No overnight/time-of-night trigger — an earlier unconditional 2300-0100
        // OR-branch was tried and reverted (2026-07-26): the -0.03 nudge it produced (0.11 from a 0.14
        // baseline) was judged too weak to be worth keeping as a separate, stacking-independent trigger.
        // Target is baseline MINUS 0.03 (was: reset straight to baseline) — a smaller nudge down rather
        // than a full snap-back. Computed from the constant baseline, not by re-reading the current
        // (possibly already-reduced) ratio, so repeated cycles while the condition holds can't compound
        // into a runaway decrease. Reversion once neither condition holds isn't handled here at all — it
        // falls out of DelOff above for free: DelOff always tries to restore the constant baseline
        // whenever the ratio isn't there and no TT is active (and it's not still-genuinely-stacking at
        // the hard-stack target — see DelOff's own exemption above), so the next cycle where this
        // condition is false, DelOff's own check (which runs first) puts it straight back.
        // Excludes only the boost's OWN brief window (bg3/mild successfully delivering back-to-back
        // during their own intended 2-min window looks identical to "stacking" by this same measure,
        // and this must not cut that window short). Any OTHER active TT (or none) is fair game.
        // Fixed 2026-08-26: this used to check activeTtMgdl() fuzzy-matching 75.7/90.1 (bg3's/mild's
        // own TT value) as a proxy for "still inside our own boost window" -- but that ties correctness
        // to the TT subsystem's own independent lifecycle timing, not to when the boost was actually
        // set. Real capture (26 Aug, 10:05-10:06 cycles): BolusGivenMild fired and boosted the ratio,
        // then HardStackDelOff fired on the VERY NEXT cycle (60s later, comfortably inside the intended
        // 2-min window) anyway -- the TT had apparently already read as inactive by then, silently
        // defeating the exemption and erasing BMild's boost before it ever influenced a real dose.
        // Checking directly against BolusGiven/BolusGivenMild's own lastRunTimestamps entry (the same
        // markRun() records used for their own 5-min readyToRun throttle) ties the exemption to the
        // actual event this guard is meant to protect, not a second subsystem's own timing. 3 minutes
        // (not the literal 2-min TT length) gives a small buffer against cycle-to-cycle timing slop --
        // deliberately still far short of the 5-min readyToRun throttle those keys are otherwise used
        // for, so this can't accidentally exempt a stale, long-past firing.
        // Meal COB >= 9 (same floor as BolusGiven bg1/bg2's postBolusGate): 1 Sep 2026 15:39
        // HardStackDelOff cut the ratio 0.32 -> 0.14 four minutes after Giv-1, with COB 18.8 and
        // delta 0.80 still rising. Rapid SMBs during an announced meal are absorption, not the
        // zero-COB stacking bursts this guard was built for (27 Jul / 6-7 Aug).
        // No readyToRun throttle on this whole check — deliberately checked every iteration, same as
        // DelOff itself; the action is idempotent so re-checking every cycle is harmless.
        val recentOwnBoostFire = (lastRunTimestamps["BolusGiven"] ?: 0L) > dateUtil.now() - T.mins(3).msecs() ||
            (lastRunTimestamps["BolusGivenMild"] ?: 0L) > dateUtil.now() - T.mins(3).msecs()
        val mealCobExempt = mealData.mealCOB >= 9.0
        // HpBudget and RiseRelief (2026-12-08): on a rise with HP2 >= 6.0, or BG >= 8 with HP2 >= 5.0, no ratio cut
        if (!atHardStackTarget
            && !hpBudgetActiveNow
            && !riseReliefActiveNow
            && smbStacking
            && !recentOwnBoostFire
            && !mealCobExempt) {
            setSmbDeliveryRatio(hardStackTarget, allowBelowBaseline = true)
            addCarePortalNote("HardStackDelOff")
        }

        // --- BolusGiven71_0.70: post-bolus response — boosts iobTH to 71%, acce 0.70, 110% for 10 min ---
        // 5-min throttle. Three trigger blocks; only outer precondition is profile=100% + no TT.
        // COB>=9 / acce>=0.20 / dura<acce are per-block (postBolusGate) for the manual-bolus branches
        // (bg1/bg2); the SMB-driven branch (bg3) does NOT require them.
        // ApsAutoIsfBoostAutomationsEnabled is the combined master switch for this WHOLE block (bg1/2/3)
        // and BolusGivenMild below — one toggle disables both, per user request.
        //
        // Snapshot bg3 BEFORE this block's markRun: bg3BasicCriteriaMet() includes
        // readyToRun("BolusGiven"/"BolusGivenBg3"), so a second call after markRun would always be
        // false (same 2026-08-27 BMild bug). Also markRun("BolusGivenBg3") here so the TT-independent
        // Tier 3 path still has a 5-min cadence when BolusGiven's own no-TT outer guard blocks the
        // action-set. BolusGiven's actions still require no TT; Tier 3 does not.
        bg3FiredThisCycle = bg3BasicCriteriaMet()
        // 2026-09-03 after 2 Sep evening hypo (Live/Client nadir ~3.7 ~20:50): Giv-3 fired at 18:18
        // with IOB already 2.29 U, then again at 19:08 (IOB 1.74) after BMild+UamBst at 17:37 — residual
        // IOB then carried the fall. Suppress bg3 (Giv-3 action-set AND Tier 3 entry) when any of:
        //   - another BolusGiven action within 60 min (5-min readyToRun alone was too short)
        //   - IOB already >= 2.0 U (first Giv that day was already over-stacked)
        //   - BMild/BMildFS within 60 min AND IOB >= 1.5 U (mild boost must not hand off into full Giv)
        // bg1/bg2 (post-manual-bolus) keep the existing 5-min path; only the delivery-driven bg3 path
        // is gated here. GivBlk note at most every 15 min so AIV shows the suppress without spam.
        if (bg3FiredThisCycle) {
            val iobNow = iobData.iob
            val nowMs = dateUtil.now()
            val recentGiv = (lastRunTimestamps["BolusGiven"] ?: 0L) > nowMs - T.mins(60).msecs()
            val recentBMild = (lastRunTimestamps["BolusGivenMild"] ?: 0L) > nowMs - T.mins(60).msecs() ||
                (lastRunTimestamps["BolusGivenMildFailsafe"] ?: 0L) > nowMs - T.mins(60).msecs()
            val riseHold = nightRiseHoldsIobLimit(
                glucoseStatus.delta,
                glucoseStatus.shortAvgDelta,
                glucoseStatus.longAvgDelta,
                glucoseStatus.glucose,
            )
            val blockReason = when {
                recentGiv -> "rearm60"
                // HpBudget (2026-12-08): HP2 >= 6.0 on a rise means the IOB is not enough, so IOB alone does not block
                !riseHold && !hpBudgetActiveNow && iobNow >= 2.0 -> "iob>=2"
                !riseHold && !hpBudgetActiveNow && recentBMild && iobNow >= 1.5 -> "bmild+iob"
                else -> null
            }
            if (blockReason != null) {
                aapsLogger.info(LTag.APS, "BolusGiven bg3 suppressed ($blockReason): iob=${round(iobNow, 2)}")
                if (readyToRun("BolusGivenBg3BlockNote", 15)) {
                    addCarePortalNote("GivBlk")
                    markRun("BolusGivenBg3BlockNote")
                }
                bg3FiredThisCycle = false
            } else {
                markRun("BolusGivenBg3")
            }
        }
        if (profile_percentage == 100 && activeTtMgdl() == null
            && preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)
            && readyToRun("BolusGiven", 5)) {
            val g  = glucoseStatus.glucose
            val d  = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val iobTH = iobThresholdPercent
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            val cob = mealData.mealCOB
            // Safety cap: within the first 30 min post-bolus, don't let bg1/bg2 fire if delta is
            // already >=0.5 mmol — an early, already-large delta this soon after a bolus reads as a
            // stacking risk, not clearer evidence of need. No effect past 30 min (bg1/bg2's own windows
            // extend well beyond it). Not applied to bg3 (or BolusGivenMild below) — those are
            // rise-driven, not post-bolus, and as of 2026-09-01 no longer have a lastBolusMin quiet
            // window of their own either.
            val recentBolusDeltaCapOk = !(lastBolusMin < 30 && d >= 9.0 /* 0.5 mmol */)
            // per-block gate for the manual-bolus branches (was the global guard)
            val postBolusGate = cob >= 9
                && preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight) >= 0.20
                && autoIsfValues.duraIsf < autoIsfValues.acceIsf
            // UKF-smoothed raw D1/D5 (same ukfRawMetrics as Giv-3 / BMild), so a single-sample
            // Libre bounce cannot confirm Giv-1/2. Same magnitudes as each branch's AAPS delta.
            val ukfRawForGiv = ukfRawMetrics()
            val rawDelta5 = ukfRawForGiv.delta5 ?: -9999.0
            val rawDelta1 = ukfRawForGiv.delta1 ?: -9999.0
            // Block 1: recent bolus (5–35 min), rising BGL, low steps, iobTH<71, steroids off.
            val bgRise1 = g >= 108.1 && sd >= 3.6 && d >= 3.6   // >=6.0 mmol rising
                && rawDelta5 >= 3.6 && rawDelta1 >= 3.6 /* 0.2 mmol UKFraw confirmation */
            val bgRise2 = g >= 90.1  && sd >= 7.2 && d >= 7.2   // >=5.0 mmol fast rise
                && rawDelta5 >= 7.2 && rawDelta1 >= 7.2 /* 0.4 mmol UKFraw confirmation */
            // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
            val profileName = profileFunction.getOriginalProfileName()
            val onNormalProfile = profileName == preferences.get(StringKey.ApsAutoIsfStandardProfileName) || profileName == preferences.get(StringKey.ApsAutoIsfLowProfileName)
            val bg1 = postBolusGate && (bgRise1 || bgRise2) && recentSteps60Minutes <= 1600
                && iobTH < 71 && g <= 198.2 && steroidsOffGate()
                && (lastBolusMin <= 120 || cob >= 10)
                && lastBolusMin >= 5 && lastBolusMin <= 35 && onNormalProfile && recentBolusDeltaCapOk
            // Block 2: high BGL (>=10 mmol), COB>=9, rising, bolus within 90 min, not MJ state.
            // Same-magnitude UKFraw confirmation as its AAPS delta (>0.2 mmol).
            val bg2 = postBolusGate && g >= 180.2 && lastBolusMin <= 90 && d > 3.6 && cob >= 9
                && rawDelta5 > 3.6 && rawDelta1 > 3.6 /* 0.2 mmol UKFraw confirmation */ && recentBolusDeltaCapOk
                && !checkAutomationState("MJ", "NOMJremains")
            // Block 3: delivery-driven rise with NO recent manual bolus/carbs. Inner rise criteria live
            // in bg3BasicCriteriaMet() (snapshotted above, before this block's markRun). Reuse that
            // snapshot rather than recomputing -- the extracted function skips the no-TT guard that
            // this outer if already enforced, so the two agree whenever we reach here.
            val bg3 = bg3FiredThisCycle
            if (bg1 || bg2 || bg3) {
                val bBlock = if (bg1) "1" else if (bg2) "2" else "3"
                markRun("BolusGiven")
                // Extra bg3-only marker (bg1/bg2 share the "BolusGiven" key). The fast-rise-caps bypass
                // now also keys on "BolusGiven" itself so Giv-1/Giv-2 skip FastRise the same way bg3
                // and BMild already did (1 Sep 2026 15:35: Giv-1 fired, FastRise 750 still applied).
                // BolusGivenBg3 remains the dedicated key for the TT-independent Tier 3 cadence.
                if (bBlock == "3") markRun("BolusGivenBg3")
                sendSms("BolusGiven71 [b$bBlock]: g=${String.format(Locale.getDefault(), "%.1f", g / 18.016)} iobTH=$iobTH")
                cancelCurrentTempTarget()
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 71)
                switchToStandardAtSharedTier(30)
                setBgAccelIsfWeight(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))
                addCarePortalNote("Giv-$bBlock")
                setAutomationState("Profile", "Bolus")
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
                // Bg3-only caution reduction added 2026-09-18 at explicit request, same
                // MJ3/TierC/activity factor as HighDaytimeBrake/BMild -- bg1/bg2 (post-manual-bolus,
                // a different trigger shape) are deliberately left at their normal strength.
                val bg3CautionFactor = bBlock == "3" && (
                    !checkAutomationState("MJ", "NOMJremains") ||
                        profileFunction.getOriginalProfileName() == preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName) ||
                        recentSteps30Minutes > 200
                    )
                // "Strong" boost ratio is derived from the mild-boost base, not set independently —
                // see ApsAutoIsfMildBoostRatio's doc comment. Halved (0.015 vs 0.03) for bg3 under the
                // caution factor.
                val giv3Increment = if (bg3CautionFactor) 0.015 else 0.03
                setSmbDeliveryRatio(preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio) + giv3Increment)
                smbDeliveryBoostedThisCycle = true
                                            // strengthen SMB delivery during the post-bolus boost;
                                            // recovery/protective autos restore it to baseline (see below)
                // +10% profile boost skipped under the same bg3 caution factor -- a second, independent
                // strengthening layer on top of the delivery-ratio bump above.
                // 2026-11-28, per explicit request: on a running Steroid profile the 110% goes on that profile, not Standard
                if (!bg3CautionFactor) startProfilePercentFor(110, 2,
                    if (steroidManaged()) profileFunction.getOriginalProfileName() else preferences.get(StringKey.ApsAutoIsfStandardProfileName),
                    "BolusGiven71")//WAS duration = 10,
                startTempTargetIfNeeded(75.7 /* 4.2 mmol */, 2)//WAS duration = 5,
            }
        }

        // --- BolusGivenMild: gentle sibling of BolusGiven bg3. Strengthens SMB delivery on a *mild*
        // delivery-driven rise (much lower gates), WITHOUT boosting the profile — it holds the daytime
        // 5.0 target with a 2-min TT (which doubles as the timer for the delivery-ratio reset above) and
        // raises the SMB delivery ratio to the configurable mild-boost base. Leaves iobTH / acce / ppWeight / profile untouched.
        // Own 5-min throttle, independent of bg1/2/3. rawDelta5 capped BELOW bg3's 0.8mmol threshold so
        // the two are mutually exclusive (one delta value can't satisfy both), preventing a same-loop
        // double-fire (the no-TT precondition can't catch bg3's async-inserted TT within the same loop).
        // ApsAutoIsfBoostAutomationsEnabled: same combined master switch as BolusGiven bg1/2/3 above.
        //
        // Own entry condition extracted 2026-08-24 into bmildBasicCriteriaMet() (declared earlier in this
        // function, see its own doc comment for why), unchanged in substance -- now ALSO passed into
        // DetermineBasalAutoISF.kt's determine_basal() call (bmildBasicCriteriaMet param) as one of two
        // Tier 3 UAM Boost entry triggers (alongside bg3BasicCriteriaMet), replacing Tier 3's own former
        // delta/ratio/acceleration gate entirely. See those params' own doc comments for why.
        //
        // Fixed 2026-08-27: snapshotted into bmildFiredThisCycle below and reused at the determine_basal()
        // call site, rather than calling bmildBasicCriteriaMet() a second time there as originally
        // written. The original comment here claimed calling it twice in the same cycle was safe because
        // the function itself is "a pure query" -- true of the function, but not of this block: markRun
        // ("BolusGivenMild") a few lines down consumes the exact throttle bmildBasicCriteriaMet()'s own
        // first line (readyToRun("BolusGivenMild", 5)) checks. So the second call, later in this same
        // invoke() cycle feeding determine_basal(), saw the throttle as just-used and returned false --
        // every single cycle, unconditionally, regardless of BG. Confirmed via real 27 Aug device data:
        // zero "Tier3-vs-Bmild:" diagnostic lines logged all day despite BMild itself firing 6 times --
        // that diagnostic only prints once inside determine_basal()'s bmildBasicCriteriaMet-gated branch,
        // so its total absence meant the branch was never once entered. Tier 3's real dosing block had
        // been structurally unreachable since the 26 Aug fix that switched its trigger to
        // bmildBasicCriteriaMet in the first place -- this makes that fix actually take effect.
        bmildFiredThisCycle = bmildBasicCriteriaMet()
        if (bmildFiredThisCycle) {
            val g = glucoseStatus.glucose
            // Flat delivery boost (2026-08-31, was a 3-way BGL-tiered when: +0.05/+0.02/+0 at 7.5/9.0mmol).
            // The tiers meant a BGL wobbling across 7.5 or 9.0 flipped the boost by 0.03 cycle-to-cycle,
            // right when a rise was passing those marks -- a poorly-defined SMB-ratio change exactly when
            // it mattered. Now one value on every fire; retune the single number (or ApsAutoIsfMildBoostRatio
            // itself) later. A relative bump on the configurable base, not an absolute.
            // Same three-factor reduction as HighDaytimeBrake added 2026-09-18 (MJ3 / Standard TierC /
            // recentSteps30Minutes > 200 -> 0.075 instead of 0.15) -- see that call site's own doc
            // comment for the full reasoning; extended here at explicit request since this is the
            // exact same applyBMildOutcomeFactors() call with the same risk factors.
            val onStandardTierC = profileFunction.getOriginalProfileName() ==
                preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName)
            val anyCautionFactor = !checkAutomationState("MJ", "NOMJremains") || onStandardTierC || recentSteps30Minutes > 200
            val boostIncrement = if (anyCautionFactor) 0.075 else 0.15
            applyBMildOutcomeFactors(g, deliveryBoostIncrement = boostIncrement)
            sendSms("BolusGivenMild: g=${String.format(Locale.getDefault(), "%.1f", g / 18.016)} (+$boostIncrement)", noteTag = true)
            addCarePortalNote("BMild", smsText = lastSmsText)
            markRun("BolusGivenMild")
        }

        // --- BolusGivenMildFailsafe: safety-net sibling of BolusGivenMild for when SMBs simply haven't
        // been delivering during a clearly-confirmed rise (sensor dropout, pod disconnect, etc.) -- not
        // a delivery-ratio tuning scenario, a "the loop isn't acting at all" one. Requires ALL of Delta,
        // SDelta, and AAPS's own longAvgDelta to independently confirm the rise (stricter than BMild,
        // which now requires iobChange5 + Delta only), near-zero IOB (nothing already in the pipe), and
        // genuine SMB silence over 20 min (smbCount20Min() == 0). A 5-min gap is a normal loop hole and
        // is not treated as silence (that used to be BMild's deliverySuppressed OR; removed 2026-09-02).
        // Restricted to 09:00-21:00 (narrower than BolusGivenMild's own 8:30-22:00) unless a new
        // pod (<2h) is already over 9.0 mmol -- same any-hour bypass as BMild/Tier 3, 2026-09-02.
        // Like BMild, no separate enable toggle -- shares ApsAutoIsfBoostAutomationsEnabled with its
        // siblings, since this should fire rarely and a dedicated switch would be one more thing to
        // remember to turn on.
        // Post-bolus/carb quiet window removed 2026-09-01 along with regular BolusGivenMild's.
        if (profile_percentage == 100 && activeTtMgdl() == null
            && preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)
            && (isTimeBetween(9, 0, 21, 0) || daytimeGateBypassOk(glucoseStatus.glucose))
            && readyToRun("BolusGivenMildFailsafe", 5)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val ld = glucoseStatus.longAvgDelta
            val iobNow = totalIobAt(dateUtil.now())
            val fire = g > 117.0 /* 6.5 mmol */
                && d >= 5.4 /* 0.3 mmol Delta */
                && sd >= 5.4 /* 0.3 mmol SDelta */
                && ld >= 3.6 /* 0.2 mmol longAvgDelta */
                && iobNow <= 0.20
                && smbCount20Min() == 0                  // genuine silence, not just a normal gap
                && readyToRun("BolusGivenBg3", 5)        // cross-cooldown, same as BolusGivenMild
                && readyToRun("BolusGivenMild", 5)       // and with BolusGivenMild itself
                && recentSteps5Minutes <= 20 && recentSteps30Minutes <= 100
            if (fire) {
                // Flat delivery boost, matching BolusGivenMild above (2026-08-31, was the same 3-way
                // BGL-tiered when). One value on every fire.
                applyBMildOutcomeFactors(g)
                sendSms("BolusGivenMildFailsafe: g=${String.format(Locale.getDefault(), "%.1f", g / 18.016)} IOB=${round(iobNow, 2)} (no SMB in 20min despite confirmed rise)", noteTag = true)
                addCarePortalNote("BMildFS", smsText = lastSmsText)
                markRun("BolusGivenMildFailsafe")
            }
        }

        // --- Boost-trigger debug telemetry: read-only mirror of the bg3/mild fire conditions above,
        // logged every cycle regardless of whether their own guards/throttles would actually let them
        // run — so a near-miss (and which specific sub-condition blocked it) is visible in AutoISF script
        // debug, not just an actual fire. Recomputes everything itself from scratch; shares no state with
        // the real guarded blocks and cannot affect dosing.
        run {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val ukfRawDbg = ukfRawMetrics()
            val rawDelta5 = ukfRawDbg.delta5 ?: -9999.0
            val rawDelta1 = ukfRawDbg.delta1 ?: -9999.0
            val iobChange5 = totalIobAt(dateUtil.now()) - totalIobAt(dateUtil.now() - 5 * 60_000L)
            val stackK = if (smbInterval5Sec() <= 70) 1.10 else 1.0
            val thresholdScale = deliveryBaseline / 0.17
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            val profileName = profileFunction.getProfileName()
            val outerGuardOk = profile_percentage == 100 && activeTtMgdl() == null
                && preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)
            val movementOk = recentSteps5Minutes <= 20 && recentSteps30Minutes <= 100
            val rawDelta1FloorOkBg3 = g < 162.1 /* 9.0 mmol */ || rawDelta1 >= 4.5 * stackK
            val deliverySuppressedBg3 = smbCount5Min() <= 1 && rawDelta5 >= 14.4 && rawDelta1 >= 14.4
                && g >= 117.1 && d >= 0.0
            val bg3Would = outerGuardOk && readyToRun("BolusGiven", 5) && (isTimeBetween(8, 30, 0, 0) || daytimeGateBypassOk(g))
                && ((iobChange5 > 0.85 * stackK * thresholdScale && d >= 10.8 * stackK) || deliverySuppressedBg3)
                && rawDelta5 >= 14.4 * stackK && rawDelta1FloorOkBg3
                // g <= 171.2 ceiling removed 2026-08-30, mirroring the real bg3 gate above.
                && profileName != preferences.get(StringKey.ApsAutoIsfLowProfileName) && !mjActive()
                && readyToRun("BolusGivenMild", 5) && movementOk
                && (recentSteps60Minutes < 300 || recentSteps30Minutes <= 100)   // mirrors bg3BasicCriteriaMet (2026-09-26)
                && (deliverySuppressedBg3 || glucoseStatus.longAvgDelta > 7.2 /* 0.4 mmol */)
            val rawDelta1FloorOkMild = g < 162.1 /* 9.0 mmol */ || rawDelta1 >= 4.5 * stackK
            val mealLeftoverRise = g >= 108.1 && (mealData.mealCOB >= 4.0 || lastBolusMin < 240)   // mirrors bmildBasicCriteriaMet (2026-09-26)
                && glucoseStatus.shortAvgDelta >= 2.7
            val mildWould = outerGuardOk && readyToRun("BolusGivenMild", 5) && (isTimeBetween(8, 30, 0, 0) || daytimeGateBypassOk(g))
                && (iobChange5 > 0.40 * stackK * thresholdScale || mealLeftoverRise) && d >= 5.4 * stackK
                && rawDelta5 >= 5.4 * stackK && (mealLeftoverRise || rawDelta5 < 14.4 * stackK)
                && rawDelta1FloorOkMild && (mealLeftoverRise || rawDelta1 < 14.4 * stackK)
                && profileName != preferences.get(StringKey.ApsAutoIsfLowProfileName) && !mjActive()
                && readyToRun("BolusGivenBg3", 5)
                && recentSteps5Minutes <= 20 && recentSteps30Minutes <= (if (g >= 180.2) 500 else 100) // mirrors BMild's guard (2026-11-24)
                && !(g < 135.1 && iobChange5 > 0.8) // mirrors mild's own new sub-7.5mmol rate ceiling above
            val mildBase = preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio)
            val mildDeliveryRatioWould = mildBase + 0.15   // flat, matches BolusGivenMild/Failsafe (2026-08-31)
            consoleError.add("BoostDebug settings: deliveryBaseline=${round(deliveryBaseline, 2)} mildBase=${round(mildBase, 2)} hardStackTarget=${round(hardStackTarget, 2)} currentRatio=${round(smb_delivery_ratio, 2)} thresholdScale=${round(thresholdScale, 2)} ;;")
            consoleError.add("BoostDebug stacking: smbStacking=$smbStacking smbInterval5Sec=${round(smbInterval5Sec(), 1)} smbCount5Min=${smbCount5Min()} stackK=${round(stackK, 2)} ;;")
            consoleError.add("BoostDebug signals: g=${convert_bg(g)} d=${deltaForDisplay(d)} rawDelta5=${deltaForDisplay(rawDelta5)} rawDelta1=${deltaForDisplay(rawDelta1)} iobChange5=${round(iobChange5, 2)} lastMealMin=$lastBolusMin longAvgDelta=${deltaForDisplay(glucoseStatus.longAvgDelta)} recentSteps60Minutes=$recentSteps60Minutes ;;")
            consoleError.add("BoostDebug bg3: rawDelta1FloorOk=$rawDelta1FloorOkBg3 deliverySuppressed=$deliverySuppressedBg3 wouldFire=$bg3Would ;;")
            consoleError.add("BoostDebug mild: rawDelta1FloorOk=$rawDelta1FloorOkMild deliveryRatioWould=${round(mildDeliveryRatioWould, 2)} wouldFire=$mildWould ;;")
        }

        // --- TT 5.7 reversal block: replaces TToff2/3/4/5 and HypoTTOff1 automations, plus
        // TT5.8New1/2/3 — screenshotted as "TT=5.8mmol" but ported here against the same 5.7 mmol
        // guard per user confirmation (nothing in this file ever sets a 5.8 mmol TT; CarbsStopTT5.7's
        // own cb3 branch already treats 102.7-104.5 mg/dL, i.e. 5.7-5.8 mmol, as the same TT). ---
        // Primary guard: activeTtMgdl() must be ~5.7 mmol/L. Once TT is cancelled the guard fails,
        // so these conditions self-prevent re-firing without needing readyToRun() throttle.
        // All glucose/delta thresholds in mg/dL; originals in mmol/L in comments.
        // 5-min floor throttle added on top of the TT-existence self-guard (see readyToRun() usage note).
        run {
            if (!readyToRun("TT57Reversal", 5)) return@run
            val ttMgdl = activeTtMgdl() ?: return@run
            // Guard: only act on the 5.7 mmol TT. Tolerance is 0.1mmol, which intentionally reaches
            // exactly to 5.8mmol (5.7 and 5.8 are 0.1mmol apart) — CarbsStopTT5.7's own cb3 branch
            // already treats them as the same TT, so TT5.8New1/2/3 below fold into this same guard.
            if (kotlin.math.abs(ttMgdl - mmolToMgdl(5.7)) > mmolToMgdl(0.1)) return@run

            val g   = glucoseStatus.glucose
            val d   = glucoseStatus.delta
            val sd  = glucoseStatus.shortAvgDelta
            val ld  = glucoseStatus.longAvgDelta
            val iob = iobData.iob
            val cob = mealData.mealCOB

            // TToff2 — loosest: any stabilisation ≥ 6.0 (earliest exit)
            val off2 = g >= 108.1 /* 6.0 */ && d >= -4.50 /* -0.25 */ && sd >= -4.50

            // TToff3 — plateau-into-rise: same BGL/IOB/COB floor, but now requires an actual
            // rise (was a flat ±0.10 band). Both UKFraw D5 and the AAPS delta must be ≥ +0.10
            // mmol, so a flat/falling low no longer reverses the TT — this is what breaks the
            // Set50↔TToff flap at ~4.5–4.7.
            // 2026-11-22, per explicit request: floor 5.0 (was 4.5). Live's 183 off3 resets since Aug: 136 at BG 4.5-5.0, after
            // which BG fell below 4.5 within an hour 12.5% of the time (8% from 5.0-5.5) and Set50/X50 fired again within 30 min
            // 27 times (the overnight 50% <-> 100% flip-flop, e.g. 22 Nov 02:39/03:01, 03:29/03:44). The TT and 50% now hold
            // until BG reaches 5.0.
            val off3 = cob <= 4.0 && g >= 90.1 /* 5.0 */ && iob <= 0.8 &&
                (ukfRawMetrics().delta5 ?: -9999.0) >= 1.8 /* UKFraw D5 ≥ +0.10 */ &&
                d >= 1.8 /* Delta ≥ +0.10 */

            // TToff4 — confident recovery: fast active rise, not exercising
            val off4 = g >= 108.1 /* 6.0 */ && d >= 5.40 /* 0.30 */ && sd >= 3.60 /* 0.20 */ &&
                recentSteps30Minutes <= 300

            // TToff5 — gentle capped rise: rising but not overshooting
            val off5 = g > 108.1 /* 6.0 */ && d in 1.80 /* 0.10 */ .. 14.41 /* 0.80 */ && sd >= 1.80

            // HypoTTOff1 — early catch: rising fast while still ≤ 5.5, not exercising
            val off1 = g <= 99.1 /* 5.5 */ &&
                d  in 9.01 /* 0.50 */ .. 14.41 /* 0.80 */ &&
                sd in 0.90 /* 0.05 */ .. 14.41 &&
                ld in 0.90 .. 9.01 /* 0.50 */ &&
                recentSteps60Minutes <= 500 && recentSteps15Minutes <= 100 && recentSteps30Minutes <= 200

            // TT5.8New1 — DISABLED. Was a "falling catch" (g <= 9.0 && d <= -0.1) that cancelled the
            // 5.7 TT whenever BGL was dropping below 9.0 — but Skittles *sets* that TT precisely when
            // BGL is low and falling, so new1 cancelled the protective TT the same cycle Skittles set
            // it, driving the TT3<->COff1 loop and the 50%<->100% profile flap. Removed for now.

            // TT5.8New2 — high-G, low-IOB/COB catch: no delta requirement, covers falls steeper than
            // off2's -0.25 floor once insulin/carbs are no longer driving anything.
            val new2 = g >= 147.7 /* 8.2 */ && iob <= 1.6 && cob <= 4.0

            // TT5.8New3 — mid-G, very-low-IOB/COB catch: like off3 but without requiring flatness.
            val new3 = g >= 117.1 /* 6.5 */ && iob <= 0.8 && cob <= 4.0

            // MildConfirmed — BolusGivenMild's own full fire condition, recomputed here since Mild can't
            // run while this TT is active (its outer gate requires activeTtMgdl()==null). Reuses every
            // guard from Mild's own block (not just the delta threshold) — raw delta bounds, iobChange5,
            // MJ state, cross-cooldown with bg3, movement guard — on the reasoning
            // that Mild's own strict multi-signal rise confirmation is itself adequate evidence the hypo
            // risk this TT was protecting against has passed. Cancelling here lets Mild actually fire
            // (delivery ratio + offset-zero) on the next loop cycle once activeTtMgdl() is clear.
            // Post-bolus/carb quiet window omitted 2026-09-01 to match bmildBasicCriteriaMet.
            // Fixed 2026-09-17: this recheck had drifted from Mild's own block above, which switched to
            // ukfRawMetrics() 2026-08-30 -- this copy was still reading the old raw/noise channel
            // (rawDelta5MinMgdl/rawDelta1MinMgdl), meaning "reuses every guard from Mild's own block"
            // wasn't actually true for the delta source. Now genuinely the same call.
            val mildIobChange5 = totalIobAt(dateUtil.now()) - totalIobAt(dateUtil.now() - 5 * 60_000L)
            val ukfRawForMildRecheck = ukfRawMetrics()
            val mildRawDelta5 = ukfRawForMildRecheck.delta5 ?: -9999.0
            val mildRawDelta1 = ukfRawForMildRecheck.delta1 ?: -9999.0
            val mildStackK = if (smbInterval5Sec() <= 70) 1.10 else 1.0
            val mildThresholdScale = deliveryBaseline / 0.17
            val mildRawDelta1FloorOk = g < 162.1 /* 9.0 mmol */ || mildRawDelta1 >= 4.5 * mildStackK
            val mildDeliverySuppressed = smbCount5Min() <= 1 && mildRawDelta5 >= 5.4 && mildRawDelta5 < 14.4 && mildRawDelta1 < 14.4
            val mildConfirmed = preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled) &&
                (isTimeBetween(8, 30, 0, 0) || daytimeGateBypassOk(g)) &&
                ((mildIobChange5 > 0.40 * mildStackK * mildThresholdScale && d >= 5.4 * mildStackK) || mildDeliverySuppressed) &&
                mildRawDelta5 >= 5.4 * mildStackK && mildRawDelta5 < 14.4 * mildStackK &&
                mildRawDelta1FloorOk && mildRawDelta1 < 14.4 * mildStackK &&
                // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
                profileFunction.getOriginalProfileName() != preferences.get(StringKey.ApsAutoIsfLowProfileName) &&
                !mjActive() &&
                readyToRun("BolusGivenBg3", 5) &&
                recentSteps5Minutes <= 20 && recentSteps30Minutes <= 100 &&
                !(g < 135.1 && mildIobChange5 > 0.8) // mirrors mild's own new sub-7.5mmol rate ceiling above

            val which = when { off2 -> "off2"; off3 -> "off3"; off4 -> "off4"; off5 -> "off5"; off1 -> "off1"; else -> null }
            if (which != null) {
                cancelCurrentTempTarget()
                setBgAccelIsfWeight(0.50)
                applyCurrentProfileAt100("TToff")
                setAutomationState("LowBG", "NO50rec")
                sendSms("TT 5.7 ended [$which]: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)}", noteTag = true)
                addCarePortalNote("TToff-$which", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "TT reversal [$which]: g=${String.format("%.1f", g / 18.016)}mmol d=${String.format("%.2f", d / 18.016)} sd=${String.format("%.2f", sd / 18.016)} iob=${String.format("%.2f", iob)} cob=${cob.toInt()}")
                markRun("TT57Reversal")
            } else {
                // TT5.8New1/2/3's original action lists were just "Send SMS" + "Stop temp target" —
                // no acce/profile/state reset, no CarePortal note. Kept minimal to match exactly.
                // MildConfirmed reuses this same minimal style — it isn't a "hypo recovered" event like
                // off1-off5, just clearing the way for Mild's own (separately gated) boost to run.
                val whichNew = when { new2 -> "TT5.8New2"; new3 -> "TT5.8New3"; mildConfirmed -> "TT5.7MildOff"; else -> null }
                if (whichNew != null) {
                    cancelCurrentTempTarget()
                    sendSms(whichNew, noteTag = true)
                    addCarePortalNote("TToff-${if (new2) "N2" else if (new3) "N3" else "Mld"}", smsText = lastSmsText)   // careportal note (SMS-only before, so no careportal trail): logs the 5.7 TT reversal
                    markRun("TT57Reversal")
                }
            }
        }

        // --- PersistentRiseRelease: new tier (2026-08-17), addresses a real gap found investigating a
        // live episode -- off1-off5/new2/new3/mildConfirmed above all fire on a SINGLE CYCLE's own
        // snapshot condition (delta/G/IOB crossing a threshold that cycle). A genuinely sustained but
        // individually-mild rise (delta staying just above +0.10mmol for many consecutive minutes,
        // never spiking hard enough to trip any single-cycle bar) can sit in the gap between all of
        // them. Confirmed from real data: 4 separate 10-20 minute zero-SMB-during-sustained-rise
        // episodes in one 6-hour window (2026-08-17).
        //
        // Deliberately standalone, NOT nested inside TT57Reversal's own TT-required guard above: one
        // of those 4 episodes had NO TT active at all (acce weight already back at neutral 0.50) and
        // still saw zero SMB for 12 minutes -- offsetSoZeroSMB/targetBgOffset alone was blocking,
        // independent of any TT. Cancelling a TT that isn't even active wouldn't help that case; only
        // forcing ApsAutoIsfMildOffsetZeroActive does (see below).
        //
        // Tracks how long "delta >= +0.10mmol && zero SMB delivered" has held CONTINUOUSLY via
        // ApsAutoIsfPersistentRiseStartedAt (reset to 0 the moment either condition breaks -- a single
        // delivered SMB or a delta drop ends the tracked run), separately from whether the eventual
        // release action itself is allowed to fire. Fires once that's held >=10 min, the shortest of
        // the 4 observed episodes -- long enough to be confident this isn't ordinary noise, since a
        // false-noise dip/flatten breaks `holding` and resets the timer before 10 min accumulates.
        //
        // Action is deliberately minimal, same shape as mildConfirmed above (this isn't a "hypo
        // recovered" event, just clearing the way for normal dosing to resume): cancels the TT only if
        // one is actually active (may not be, per the episode above), and unconditionally sets
        // ApsAutoIsfMildOffsetZeroActive -- the same flag BolusGivenMild/BasalUp already use to force
        // varOffset=0 in DetermineBasalAutoISF.kt. That's necessary even after a TT cancel:
        // targetBgOffset has other contributors (time-of-day offset, the smb_delivery_ratio_max
        // derivation) that can keep it elevated with no TT active at all, so cancelling the TT alone
        // doesn't guarantee offsetSoZeroSMB actually clears.
        //
        // Same daytime window and movement/MJ/Low-profile guards as mildConfirmed (08:30-24:00,
        // reusing its exact gate shapes rather than inventing new ones) -- deliberately not touching
        // overnight hours, where the existing guard architecture is meant to stay conservative
        // regardless of how long a mild rise has persisted. No live-pump gate, matching this file's
        // other automations' Note-field-empty convention.
        run {
            val d = glucoseStatus.delta
            val holding = d >= 1.8 /* 0.10 mmol */ && smbCount5Min() <= 0
            val startedAt = preferences.get(LongNonKey.ApsAutoIsfPersistentRiseStartedAt)
            if (holding) {
                if (startedAt == 0L) preferences.put(LongNonKey.ApsAutoIsfPersistentRiseStartedAt, dateUtil.now())
            } else if (startedAt != 0L) {
                preferences.put(LongNonKey.ApsAutoIsfPersistentRiseStartedAt, 0L)
            }
            val persistentMinutes = if (startedAt > 0L) (dateUtil.now() - startedAt) / 60_000.0 else 0.0
            if (readyToRun("PersistentRiseRelease", 5) &&
                preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled) &&
                (isTimeBetween(8, 30, 0, 0) || daytimeGateBypassOk(glucoseStatus.glucose)) &&
                holding && persistentMinutes >= 10.0 &&
                // 2026-10-28, per explicit request: not while a carb entry is under 45 min old. Right after a meal that the
                // wizard covered, no SMB is expected, not a stuck loop. 28 Oct Live: PstRs at 30 min, then about 1.05 U of
                // SMB in 4 min, then BG fell from 8.9 to 3.7.
                (minutesSinceLastMealEvent() ?: Int.MAX_VALUE) >= MEAL_BOOST_CAP_MINUTES &&
                // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
                profileFunction.getOriginalProfileName() != preferences.get(StringKey.ApsAutoIsfLowProfileName) &&
                !mjActive() &&
                recentSteps5Minutes <= 20 && recentSteps30Minutes <= 100
            ) {
                if (activeTtMgdl() != null) cancelCurrentTempTarget()
                preferences.put(BooleanKey.ApsAutoIsfMildOffsetZeroActive, true)
                preferences.put(LongNonKey.ApsAutoIsfPersistentRiseStartedAt, 0L)
                sendSms(
                    "PersistentRiseRelease: g=${String.format("%.1f", glucoseStatus.glucose / 18.016)}" +
                        " d=${String.format("%.2f", d / 18.016)} (${persistentMinutes.toInt()}min sustained, no SMB)"
                )
                addCarePortalNote("PstRs")
                markRun("PersistentRiseRelease")
            }
        }

        // --- Activity TT reversal block: TT6.0New1/TT6.0New2 — exit criteria for the manually-set
        // "Activity" temp target (GUI default ~6.8 mmol, sits inside this 6.5-7.6 mmol band). Nothing
        // in this file creates a TT in this range; it's set by hand via the GUI. Self-guarding like
        // the 5.7 TT block above: cancelling the TT fails the range guard next cycle. Original action
        // lists were just "Send SMS" + "Stop temp target" — kept minimal to match exactly.
        // 5-min floor throttle added on top of the TT-existence self-guard (see readyToRun() usage note).
        run {
            if (!readyToRun("ActivityTTReversal", 5)) return@run
            val ttMgdl = activeTtMgdl() ?: return@run
            if (ttMgdl < mmolToMgdl(6.5) || ttMgdl > mmolToMgdl(7.6)) return@run

            val g   = glucoseStatus.glucose
            val d   = glucoseStatus.delta
            val iob = iobData.iob
            val cob = mealData.mealCOB

            // TT6.0New1 — active meal recovery: high/rising BGL with carbs still onboard and IOB headroom
            val new1 = d >= 1.8 /* 0.1 */ && g >= 162.1 /* 9.0 */ && cob >= 4.0 && iob <= 2.0

            // TT6.0New2 — quiet/settled: moderate BGL, very low IOB, flat-or-rising, no COB requirement
            val new2 = g >= 144.1 /* 8.0 */ && iob <= 0.8 && d >= 0.0

            if (new1) {
                cancelCurrentTempTarget()
                sendSms("TT6.0New", noteTag = true)
                addCarePortalNote("ActTToff1", smsText = lastSmsText)   // careportal note (SMS-only before, so no careportal trail): logs the Activity (6.5-7.6) TT reversal
                markRun("ActivityTTReversal")
            } else if (new2) {
                cancelCurrentTempTarget()
                sendSms("TT6.0New2", noteTag = true)
                addCarePortalNote("ActTToff2", smsText = lastSmsText)   // careportal note (SMS-only before, so no careportal trail): logs the Activity (6.5-7.6) TT reversal
                markRun("ActivityTTReversal")
            }
        }

        // --- T8.0Off3ok: exit criteria for the manually-set "hyp" temp target (8.0mmol for 20 min
        // via GUI, per user confirmation — a separate TT from the 6.5-7.6mmol Activity band above).
        // The screenshot's "Temp Target" bound checks were a misread per user correction: the real
        // check is glucose reaching the TT's own 8.0mmol value, so this guards on the TT itself
        // (~8.0mmol, same ±1.8mg/dL tolerance style as the 5.7mmol block). The inner OR keeps its
        // original two-branch tradeoff — a lower glucose floor (6.5mmol) needs a steeper rise
        // (0.3mmol) to compensate, vs a higher floor (7.0mmol) only needing a gentler rise (0.2mmol)
        // — with no extra top-level glucose gate stacked on top of it. Original action list was just
        // "Send SMS" + "Stop temp target".
        // 5-min floor throttle added on top of the TT-existence self-guard (see readyToRun() usage note).
        run {
            if (!readyToRun("T80Off3ok", 5)) return@run
            val ttMgdl = activeTtMgdl() ?: return@run
            // Guard: only act on the 8.0 mmol "hyp" TT. Tolerance is the native engine's own
            // validated 0.001 mg/dL constant (Comparator.check's default), not 0.001 mmol.
            if (!fuzzyEquals(ttMgdl, mmolToMgdl(8.0))) return@run

            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val stepsOk = recentSteps60Minutes <= 1500 && recentSteps30Minutes <= 300 &&
                recentSteps5Minutes <= 50 && recentSteps15Minutes <= 500
            val riseOk = (g >= 126.1 /* 7.0 mmol */ && d >= 3.6 /* 0.2 mmol */) ||
                (g >= 117.1 /* 6.5 mmol */ && d >= 5.4 /* 0.3 mmol */)

            if (stepsOk && riseOk) {
                cancelCurrentTempTarget()
                sendSms("TT8.0lf", noteTag = true)
                addCarePortalNote("TT8.0off", smsText = lastSmsText)   // careportal note (SMS-only before, so no careportal trail): logs the 8.0 "hyp" TT reversal
                markRun("T80Off3ok")
            }
        }

        // --- 50pc makes5.7: safety TT when on 50% profile and BGL dropping below 5.0 mmol ---
        // Precondition: no TT active. Was purely self-guarding (relying on activeTtMgdl() != null
        // next cycle), but the TT write can lag behind the next loop cycle's read, letting this
        // re-fire within the same 5-min cycle before the guard takes effect. Added an explicit
        // 10-min readyToRun() throttle on top of the self-guard to cover that race.
        if (profile_percentage == 50 && activeTtMgdl() == null && readyToRun("50pcMakes5.7", 10)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            if (g < 90.1 && d <= -0.9) {   // < 5.0 mmol, delta <= -0.05 mmol
                startTempTargetIfNeeded(102.7, 150)   // 5.7 mmol for 150 min
                sendSms("50pc makes5.7: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)}", noteTag = true)
                addCarePortalNote("50pcTT", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "50pc makes5.7: g=${String.format("%.1f", g / 18.016)}mmol d=${String.format("%.2f", d / 18.016)}")
                markRun("50pcMakes5.7")
            }
        }

        // --- carbsStopTT1ok4.4: cancel very-low TT (<=4.4 mmol) when carbs active and rising ---
        // Self-guarding: cancels TT so tt<=79.3 is false next cycle.
        // 5-min floor throttle added on top of the self-guard (see readyToRun() usage note).
        run {
            if (!readyToRun("CarbsStopTT1", 5)) return@run
            val tt = activeTtMgdl()
            val g  = glucoseStatus.glucose
            val d  = glucoseStatus.delta
            val iob = iobData.iob
            if (tt != null && tt <= 79.3          // TT <= 4.4 mmol
                && mealData.mealCOB >= 10.0
                && d >= 3.6                        // Delta >= 0.2 mmol
                && iob <= 0.3
                && isTimeBetween(10, 0, 22, 0)
            ) {
                cancelCurrentTempTarget()
                setBgAccelIsfWeight(0.50)
                applyCurrentProfileAt100("CarbsStopTT1")
                sendSms("carbsStopTT1: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)} iob=${String.format("%.2f", iob)}", noteTag = true)
                addCarePortalNote("Coff4", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "carbsStopTT1: g=${String.format("%.1f", g / 18.016)}mmol tt=${String.format("%.1f", tt / 18.016)} d=${String.format("%.2f", d / 18.016)} iob=${String.format("%.2f", iob)}")
                markRun("CarbsStopTT1")
            }
        }

        // --- CarbsStopTT5.7: cancel 5.7 mmol TT when carbs up or recent bolus and BGL stable/rising ---
        // Self-guarding: cancels TT so TT range checks fail next cycle.
        // 5-min floor throttle added on top of the self-guard (see readyToRun() usage note).
        run {
            if (!readyToRun("CarbsStopTT57", 5)) return@run
            val tt = activeTtMgdl()
            if (tt != null) {
                val g  = glucoseStatus.glucose
                val d  = glucoseStatus.delta
                val cob = mealData.mealCOB
                val iob = iobData.iob
                val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
                // Block 1: TT 4.6–5.9 mmol, COB>10, IOB>=2.2, BGL>=5.0, Delta>=0
                // bmildOwnFiveTtActive() guard added 2026-09-12 -- this range fully contains BMild's
                // own 5.0mmol 2-min hold TT, and BMild's own firing conditions are nearly the same
                // COB/IOB/BGL/Delta profile, so without this guard CarbsStopTT57 would cancel BMild's
                // timer almost immediately after BMild set it. See bmildOwnFiveTtActive()'s own doc
                // comment for the confirmed real-device evidence.
                val cb1 = cob > 10.0 && tt <= 106.3 && tt >= 82.9 && iob >= 2.2 && g >= 90.1 && d >= 0.0 && !bmildOwnFiveTtActive()
                // Block 2: TT 6.2–6.4 mmol, COB>10, BGL>=5.0, Delta>=0.05 mmol, IOB<=2.2
                val cb2 = cob > 10.0 && g >= 90.1 && d >= 0.9 && tt >= 111.7 && tt < 115.3 && iob <= 2.2
                // Block 3: bolus <=10 min ago, TT 5.7–5.8 mmol, BGL>=5.0, Delta>=0
                val cb3 = lastBolusMin <= 10 && tt >= 102.7 && tt <= 104.5 && g >= 90.1 && d >= 0.0
                val cBlock = when { cb1 -> "1"; cb2 -> "2"; cb3 -> "3"; else -> null }
                if (cBlock != null) {
                    cancelCurrentTempTarget()
                    applyCurrentProfileAt100("CarbsStopTT")
                    setBgAccelIsfWeight(0.50)
                    setAutomationState("LowBG", "NO50rec")
                    sendSms("CarbsStopTT [b$cBlock]: g=${String.format("%.1f", g / 18.016)} tt=${String.format("%.1f", tt / 18.016)}", noteTag = true)
                    addCarePortalNote("Coff2-$cBlock", smsText = lastSmsText)
                    aapsLogger.debug(LTag.APS, "CarbsStopTT block $cBlock: g=${String.format("%.1f", g / 18.016)}mmol tt=${String.format("%.1f", tt / 18.016)} cob=${cob.toInt()} iob=${String.format("%.2f", iob)} d=${String.format("%.2f", d / 18.016)}")
                    markRun("CarbsStopTT57")
                }
            }
        }

        // --- Usual2forTH70: restores iobTH=70 and acce weight=0.50 when BGL has recovered ---
        // Replaces "Usual2forTH70 CurrProfReal0.35" automation.
        // Guard: profile at 100% (not in 50% state), iobTH still reduced (<70), no TT, BGL >= 5.5mmol.
        // Self-guarding: sets iobTH=70 so condition iobThresholdPercent<70 fails next cycle.
        // 5-min floor throttle added on top of the self-guard (see readyToRun() usage note).
        // 2026-11-29, per explicit request: a pending Steroid two-tier drop is checked against the same blocks without the iobTH and
        // Steroids Off gates (see restoreSteroidDropAtUsual2)
        val usual2Gates = iobThresholdPercent < 70 && steroidsOffGate()
        if (readyToRun("Usual2forTH", 5)
            && profile_percentage == 100
            && activeTtMgdl() == null
            && glucoseStatus.glucose >= 99.1     // 5.5 mmol
            && (usual2Gates || preferences.get(StringKey.ApsAutoIsfSteroidDropResumeProfile).isNotBlank() || pendingSet50Steroid() != null)
        ) {
            val g   = glucoseStatus.glucose
            val d   = glucoseStatus.delta
            val sd  = glucoseStatus.shortAvgDelta
            val cob = mealData.mealCOB
            val steps60  = recentSteps60Minutes
            val steps180 = recentSteps180Minutes
            val iobTH = iobThresholdPercent
            // "iobTH==50" alone isn't proof the fall that caused it has actually stopped — Extra50%
            // (X50-N) can fire at any point up to 6.5mmol while still falling, which overlaps this
            // block's own >=5.5mmol floor. Requiring d/sd both >=0 confirms the fall has genuinely
            // stabilized (not just crossed the recovery BG floor mid-fall) before treating iobTH==50 as
            // recovery evidence — without this, Extra50%/Usual2forTH could ping-pong every ~5-10 min in
            // that overlap zone (Extra50% drops iobTH to 50, Usual2forTH immediately sees iobTH==50 +
            // BG>=5.5 and restores it, re-arming Extra50%, repeat). Only gates the iobTH==50 disjunct —
            // iobTH<=19 is a separate, more severe reduction from other automations, not what was
            // flip-flopping, so it's left alone.
            val stabilized = d >= 0.0 && sd >= 0.0
            // block 1: daytime 08:00–20:00, or earlier once Shower12 is ≥15 min old AND BGL>7.0
            // with SDelta>0.10 (2026-09-14). Shower12 itself is 05:30–08:30; require it in the
            // last 4h so yesterday's latch cannot open Usual2forTH at 05:00.
            val shower12At = lastRunTimestamps["Shower12"] ?: 0L
            val nowMs = dateUtil.now()
            val shower12Over15 = shower12At != 0L &&
                nowMs - shower12At >= T.mins(15).msecs() &&
                nowMs - shower12At <= T.hours(4).msecs()
            val earlyUsualAfterShower = shower12Over15 &&
                g > 126.1 /* 7.0 mmol */ &&
                sd > 1.8 /* 0.10 mmol */
            val u2b1Time = isTimeBetween(8, 0, 20, 0) ||
                (earlyUsualAfterShower && isTimeBetween(5, 30, 20, 0))
            // steps60>=50 confirms genuine daytime activity has resumed -- but the whole point of the
            // shower-early path is to fire during a still-quiet stretch right after a shower (the same
            // no-steps premise Shower12 itself requires), so gating it on recent movement defeated it:
            // confirmed 2026-09-15 on real Client data, BG/SDelta both cleared their thresholds at
            // 06:59 with Shower12 56 min old, yet UsuIP never fired because steps60 hadn't reached 50.
            // The shower path substitutes its own BG/SDelta/Shower12-recency evidence for the steps
            // check instead of adding to it; the plain 08:00-20:00 daytime path is unchanged.
            val u2b1 = u2b1Time &&
                (steps180 >= 10 || iobTH <= 19 || (iobTH == 50 && stabilized)) &&
                (earlyUsualAfterShower || steps60 >= 50)
            // block 2: day 09:01–20:00, iobTH at night/twilight level
            val u2b2 = isTimeBetween(9, 1, 20, 0) &&
                (iobTH <= 19 || (iobTH == 50 && stabilized))
            // block 3: 05:01–20:00, waking/rising BGL
            val u2b3 = isTimeBetween(5, 1, 20, 0) &&
                (cob >= 10.0 || steps60 >= 100 || g >= 153.1 || sd >= 18.0)  // 8.5mmol / 1.0mmol
            val u2block = when { u2b1->"1"; u2b2->"2"; u2b3->"3"; else->null }
            if (u2block != null && !usual2Gates) {
                // 2026-11-30, per explicit request: a pending two-tier drop first, else a Set50 from a Steroid tier profile
                if (!restoreSteroidDropAtUsual2(u2block, g)) restoreSet50SteroidAtUsual2(u2block, g)
            } else if (u2block != null) {
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 70)
                setBgAccelIsfWeight(0.50)
                restoreSmbDeliveryBaselineUnlessBoostThisCycle()   // daytime "back to usual" recovery restores delivery baseline
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))   // restore ppWeight baseline
                setAutomationState("LowBG", "NO50rec")
                applyCurrentProfileAt100("Usual2forTH", set50Standard = true, steroidDropRestore = true)
                sendSms("Usual2forTH [b$u2block]: g=${String.format("%.1f", g / 18.016)} iobTH=$iobTH", noteTag = true)
                addCarePortalNote("UsuIP-$u2block", smsText = lastSmsText)
                aapsLogger.debug(LTag.APS, "Usual2forTH block $u2block: g=${String.format("%.1f", g / 18.016)}mmol iobTH=$iobTH steps60=$steps60 steps180=$steps180 cob=${cob.toInt()} sd=${String.format("%.2f", sd / 18.016)}")
                markRun("Usual2forTH")
            }
        }

        // --- CarbsTHoff: sets iobTH to 70% when post-carb BGL is falling or mid-range anomaly ---
        // (was 50%; raised to 70 to match the daytime floor so it isn't just bumped up again).
        // 5-min floor throttle added on top of the preconditions (see readyToRun() usage note).
        // 2026-11-22, per explicit request: not while Set50%/Extra50% has just acted (LowBG 50recent). On Live 22 Nov 02:16:26
        // it fired 51 s after Set50% (whose 50% was not effective yet, so profile_percentage still read 100), put Standard at
        // 100% and cleared LowBG - the overnight Set50 <-> reset flip-flop and 4 profile switches in 2.5 min.
        if (readyToRun("CarbsTHoff", 5) && profile_percentage == 100 && activeTtMgdl() == null
            && steroidsOffGate() && !checkAutomationState("LowBG", "50recent")) {
            val g   = glucoseStatus.glucose
            val d   = glucoseStatus.delta
            val sd  = glucoseStatus.shortAvgDelta
            val acceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            val iobTH = iobThresholdPercent
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            // Block 1: BGL falling (SDelta<=-0.1mmol, Delta<=-0.1mmol), 5.0–8.5mmol,
            //          bolus>=80min ago, either iobTH at normal (>=71) or deep-hypo acce (<=0.03)
            val ctB1 = sd <= -1.8 && d <= -1.8 && g > 90.1 && g <= 153.1
                && lastBolusMin >= 80
                && (iobTH >= 71 || acceW <= 0.03)
            // Block 2: BGL 9.5–11.0mmol, acce NOT exactly 0.50 (<=0.49 OR >=0.51),
            //          iobTH 71–96 (normal-ish but not over-boosted)
            val ctB2 = g <= 198.2 && (acceW <= 0.49 || acceW >= 0.51)
                && iobTH >= 71 && iobTH <= 96 && g >= 171.2
            val ctBlock = when { ctB1 -> "1"; ctB2 -> "2"; else -> null }
            if (ctBlock != null) {
                setBgAccelIsfWeight(0.50)
                // Not 22:00-06:00 (2026-11-22, per explicit request): the night stays on the Low profile (OffHighProf,
                // MJrecentCurrProfAcce, NightAcce, EveningTH), which otherwise switched straight back. The rest still applies.
                switchCoff1ToStandard(ctBlock)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 70)
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))
                restoreSmbDeliveryBaselineUnlessBoostThisCycle()   // daytime recovery restores delivery baseline
                setAutomationState("LowBG", "NO50rec")
                sendSms("CarbsTHoff [b$ctBlock]: g=${String.format("%.1f", g / 18.016)} iobTH=$iobTH", noteTag = true)
                addCarePortalNote("COff1-$ctBlock", smsText = lastSmsText)
                markRun("CarbsTHoff")
            }
        }

        // Code port of "PreSoakSENSOR24hrs": reminds to pre-soak a new sensor ~14.0 or ~14.5 days into
        // the current sensor's life. Two narrow ~0.1h match windows. Live-pump-only, matching the
        // original's note. The pod age does not block a sensor reminder (2026-12-09, per explicit
        // request): with a pod over 80 hours old, a sensor that ended gave no warning at all.
        if (readyToRun("PreSoakSensor24hrs", 15) && activePlugin.activePump !is VirtualPump) {
            val sensorH = hoursSinceLastSensorChange() ?: 0.0
            val soakB1 = sensorH >= 336.0 && sensorH <= 336.1
            val soakB2 = sensorH >= 348.0 && sensorH <= 348.1
            if (soakB1 || soakB2) {
                sendSms("_____SOAK")
                uiInteraction.addNotification(id = 9003, text = "PreSoak24hrs", level = Notification.URGENT)
                addGraphAnnouncement("PreSoak24hrs")
                markRun("PreSoakSensor24hrs")
            }
        }

        // Code port of "SENSOR at 14.9 days": narrow ~0.1h match window. Live-pump-only, matching the
        // original's note. Any pod age (see the pre-soak reminder above).
        if (readyToRun("SensorS1hr", 15) && activePlugin.activePump !is VirtualPump) {
            val sensorH = hoursSinceLastSensorChange() ?: 0.0
            if (sensorH >= 359.0 && sensorH <= 359.1) {
                uiInteraction.addNotification(id = 9004, text = "_____S1hr", level = Notification.URGENT)
                addGraphAnnouncement("_____S1hr")
                sendSms("SENSOR at 14.9 days ? overlap")
                markRun("SensorS1hr")
            }
        }

        // Code port of "SENSOR at 14 days 22 hours due": narrow ~0.1h match window. Live-pump-only,
        // matching the original's note. Any pod age (see the pre-soak reminder above).
        if (readyToRun("SensorS2hr", 15) && activePlugin.activePump !is VirtualPump) {
            val sensorH = hoursSinceLastSensorChange() ?: 0.0
            if (sensorH >= 357.9 && sensorH <= 358.0) {
                uiInteraction.addNotification(id = 9005, text = "_____S2hr", level = Notification.URGENT)
                addGraphAnnouncement("_____S2hr")
                sendSms("SENSOR at 14 days 22 hours due")
                markRun("SensorS2hr")
            }
        }

        // Code port of "POD 78 hours": narrow ~0.1h match window during 08:00 AM-11:59 PM, permanently
        // switches to Current ProfileReal and flags Profile state PP130. Live-pump-only, matching the
        // original's note.
        if (readyToRun("Pod2", 10) && activePlugin.activePump !is VirtualPump) {
            val podH = hoursSinceCurrentPodChange()
            if (podH != null && podH >= 78.0 && podH <= 78.1 && isTimeBetween(8, 0, 23, 59)) {
                uiInteraction.addNotification(id = 9006, text = "_____POD2", level = Notification.URGENT)
                addGraphAnnouncement("_____POD2")
                setAutomationState("Profile", "PP130")
                switchToStandardAtSharedTier()
                sendSms("POD 78 hours")
                sendSmsToNumbers("POD 78 hours", StringKey.SmsPod2Numbers)
                markRun("Pod2")
            }
        }

        // Code port of "POD 79 hours": narrow ~0.1h match window during 07:00 AM-11:59 PM. Live-pump-only,
        // matching the original's note. (Original had a 2nd OR-branch, "Time BTW 12:03 AM & 12:03 AM",
        // which is a zero-width/dead window under isTimeBetween's semantics — dropped per instruction,
        // this now matches Pod2's single-AND-group structure.)
        if (readyToRun("Pod1", 10) && activePlugin.activePump !is VirtualPump) {
            val podH = hoursSinceCurrentPodChange()
            if (podH != null && podH >= 79.0 && podH <= 79.05 && isTimeBetween(7, 0, 23, 59)) {
                uiInteraction.addNotification(id = 9007, text = "POD 79 h", level = Notification.URGENT)
                addGraphAnnouncement("POD 79 h")
                sendSms("_____POD1hr")
                markRun("Pod1")
            }
        }

        // Code port of "MJ recent or Steps CurrProf Acce" (title kept the stale "Steps" reference,
        // dropped here since the actual condition tree has no steps-count check at all — confirmed
        // against the current automation dialog). No live-pump gate: the original's Note field was
        // empty (no "not virtual pump" restriction specified for this one).
        // Throttle raised 5 -> 480 min (8h) to serve as this block's SELF-LATCH, replacing the removed
        // "!onCurrentProfile" gate. That gate was doing double duty: the switchProfileIfNeeded call below
        // used to satisfy it, which is what stopped the block re-firing every 5 min for the rest of the
        // 00:00-08:00 window. Dropping the profile switch (see below) removes that latch with it.
        // A settings-based latch (acce == 0.50 && iobTH == 70) was tried instead and is WRONG here: it
        // overlaps NightAcce (01:00-06:00), which deliberately writes acce 0.35 / iobTH 22 -- each block
        // would then falsify the other's latch and they would ping-pong those settings every 5 minutes
        // all night. 480 min means this can fire at most once per 00:00-08:00 window regardless of what
        // else rewrites those settings afterwards, which reproduces the old outcome exactly: MJrec applies
        // early, NightAcce overwrites later, and neither fights back.
        if (readyToRun("MJrecentCurrProfAcce", 480)) {
            // MJrec requires an explicit active state. A missing or disabled state is inconclusive.
            val mjForRecent = if (preferences.get(BooleanKey.AutomationStatesEnabled)) automationStateService.getState("MJ") else ""
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val podH = hoursSinceCurrentPodChange()
            if ((g <= 144.1 /* 8.0 mmol */ || d <= 1.8 /* 0.1 mmol */)
                && steroidsOffGate()
                && podH != null && podH < 72.0
                && mjForRecent in setOf("MJ active", "MJ2", "MJ3")
                && activeTtMgdl() == null
                && profile_percentage == 100
                && isTimeBetween(0, 0, 8, 0)) {
                // Profile switch now HP2-GATED rather than unconditional -- same rationale and same
                // fail-closed choice as EveningTH above (permanent switch, no revert before BasalUp's
                // 07:00 window, so skipping is far cheaper than switching unnecessarily). The acce-weight
                // and iobTH actions below still run unconditionally, so the MJ-night tuning this block
                // exists for is preserved whether or not a low is predicted.
                val hpMj = hypoPrediction2Mmol(g, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, iobData.iob, mealData.mealCOB, bgAcce)
                if ((isTimeBetween(22, 0, 6, 0) || (hpMj != null && hpMj < 5.0)) && !rescueActive) switchToLowAtSharedTier()
                sendSms("MJ recent CurrProf Acce HP2=${hpMj?.let { String.format("%.1f", it) } ?: "--"}", noteTag = true)
                setBgAccelIsfWeight(0.50)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 70)
                aapsLogger.debug(LTag.APS, "MJrec ran with MJ=$mjForRecent")
                addCarePortalNote("MJrec", smsText = lastSmsText)
                markRun("MJrecentCurrProfAcce")
            }
        }

        // Code port of "BasalUp": raises acce weight back to neutral (0.50) and switches to
        // Standard at the shared A/B/C letter when glucose is stable/rising outside a pod/MJ/
        // afternoon guard window, low activity, and currently on ANY Low-family profile (Current
        // or ladder A/B/C -- not only Low Current's name). No live-pump gate: the original's Note
        // field was empty.
        if (readyToRun("BasalUp", 5)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val podH = hoursSinceCurrentPodChange()
            val onLowFamily = runningOnLowLadder()
            // Widened 2026-09-17 (same MJ3 gap as HighDaytimeBrake's mid band, same day): MJ3 no
            // longer blocks BasalUp outright. Didn't change the outcome for the slow-rise episode
            // that prompted the HighDaytimeBrake fix -- that rise's delta (~0.1-0.15mmol/5min) sat
            // below BasalUp's own d>=0.2mmol floor below, so BasalUp still wouldn't have fired there
            // regardless of MJ state. Kept anyway for a future case where delta does clear 0.2mmol
            // during MJ3.
            val cannulaOrStateOk = (podH != null && (podH >= 72.0 || podH <= 6.0)) ||
                checkAutomationState("MJ", "NOMJremains") || checkAutomationState("MJ", "MJ3") || isTimeBetween(12, 0, 18, 0)
            // 2026-10-01: S60 alone used to block this for a while after a walk ended, even once
            // steps had genuinely dropped off (confirmed from real Client data: S60 was still 1914
            // at 01:17 PM off an 11:43 AM-12:30 PM walk, while S5/S30 had already returned to near
            // zero and BG/delta both cleared the rise bar). S60 is now ignored once the same
            // "activity stopped" idiom used elsewhere in this file (recentSteps5Minutes<=100 &&
            // recentSteps30Minutes<=200 -- see e.g. the movementOk/activeMovement checks above) is
            // true. recentSteps30Minutes<=600 stays as the outer floor either way.
            val stepsOk = recentSteps30Minutes <= 600 &&
                ((recentSteps60Minutes <= 1000 && recentSteps180Minutes < 1000) || (recentSteps5Minutes <= 20 && recentSteps30Minutes <= 100))  // or S180 >= 1000 (2026-11-22, per explicit request)
            if (g >= 81.1 /* 4.5 mmol */
                && cannulaOrStateOk
                && stepsOk
                && profile_percentage == 100
                && d >= 3.6 /* 0.2 mmol */
                && isTimeBetween(7, 0, 0, 0)
                && onLowFamily) {
                // 2026-12-25, per explicit request: the same fix as BsUpAM below. The weight, the SMS, the note and the run mark used
                // to run even when switchToStandardAtSharedTier refused, so a refused BsUp said it had worked. Nothing is marked
                // here, so the next loop run tries again.
                if (switchToStandardAtSharedTier(automation = "BasalUp")) {
                    setBgAccelIsfWeight(0.50)
                    sendSms("BasalUp Acce", noteTag = true)
                    addCarePortalNote("BsUp", smsText = lastSmsText)
                    markRun("BasalUp")
                } else {
                    aapsLogger.debug(LTag.APS, "BasalUp: the Standard switch was refused - not marked, will try again")
                }
            } else if (!cannulaOrStateOk && basalUpMorning(g, d, glucoseStatus.shortAvgDelta, stepsOk, onLowFamily, profile_percentage, iobData.iob, mealData.mealCOB)) {
                // BsUpAM fired (2026-12-03): see basalUpMorning()
            } else if (g >= 81.1 && !cannulaOrStateOk
                && stepsOk
                && profile_percentage == 100
                && d >= 3.6
                && isTimeBetween(7, 0, 0, 0)
                && onLowFamily
                && !config.AAPSCLIENT && activePlugin.activePump is VirtualPump   // 2026-10-08, per explicit request: Virtual only, like compression
                && readyToRun("BasalUpHeldAlert", 30)
            ) {
                // 2026-10-08, per explicit request: tell the user when ONLY the MJ/pod condition held BasalUp back (every other test
                // is open), at most once every 30 minutes. 8 Oct 11:12-12:25 it stayed closed for over an hour with MJ left on
                // "MJ active". Not raised for profile%, the steps brake or the 07:00-00:00 window. Note only.
                markRun("BasalUpHeldAlert")
                addCarePortalNote("BsHeld")   // 2026-10-08, per explicit request: a CarePortal note with the alert
                val mjNow = automationStateService.getState("MJ").ifBlank { "unknown" }
                uiInteraction.addNotificationValidFor(
                    id = 9015,
                    text = "BsUp held back: MJ is \"$mjNow\" (needs NOMJremains or MJ3, or 12:00-18:00, or pod age 72h+ or 6h-). " +
                        "BG ${String.format("%.1f", g / 18.016)} rising ${String.format("%.2f", d / 18.016)}, " +
                        "pod ${podH?.let { String.format("%.0f", it) + "h" } ?: "unknown"}. Note only.",
                    level = Notification.NORMAL, validMinutes = 30
                )
            }
        }

        // Code port of "MoreMJ": advances MJ state to MJ3 when acce weight is very low, activity is
        // low, glucose is falling low on the 50% profile with no carbs and IOB still present. No
        // live-pump gate: the original's Note field was empty.
        // Outer window 06:00-00:00 (isTimeBetween(6,0,0,0) = 6am through end of day): MoreMJ should not
        // apply overnight 00:00-06:00 at all -- this is the structural fix for the flip against MJoff's
        // midnight block (00:00-01:00), since MoreMJ now simply cannot fire in that window regardless of
        // the noRecentHighTrigger OR-path below (which has no time-of-day/BG gate of its own).
        // Hysteresis: also locked out for 65 min after MJoff last fired (readyToRun on the "MJoff"
        // timestamp) -- kept as a second line of defense for MJoff's OTHER block (12:00-21:04, high BG),
        // which is inside this 06:00-00:00 window and so isn't covered by the gate above. Same pattern as
        // the 50SetRecent/PP50Off flap fix elsewhere in this file.
        if (readyToRun("MoreMJ", 5) && readyToRun("MJoff", 65) && isTimeBetween(6, 0, 0, 0)) {
            val acceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            val existingConditionsMet = acceW <= 0.11
                && recentSteps180Minutes <= 400
                && recentSteps60Minutes <= 200
                && checkAutomationState("MJ", "NOMJremains")
                && isTimeBetween(10, 30, 22, 0)
                && glucoseStatus.glucose < 99.1 /* 5.5 mmol */
                && profile_percentage == 50
                && mealData.mealCOB <= 0.0
                && lastBolusMin > 210
                // Was checkAutomationState("BGLstate", "BGLlastLOW"). BGLstate used to be set to
                // BGLlastLOW in three places (GentleHypoRisk, AlarmHypo1, AlarmHypo2) and cleared in
                // NONE -- it was a one-way latch, so after the first hypo alert the device ever fired it
                // read BGLlastLOW permanently. As a "recent low" signal it was therefore a constant:
                // always true once any alert had fired, always false if none ever had. Either way it
                // carried no information here. BGLstate's own writes were removed entirely 2026-08-22
                // (it had no remaining readers anywhere), along with its bootstrap declaration.
                //
                // Swapped 2026-08-22 to LowBG=50recent, then swapped AGAIN 2026-08-28 to a new,
                // dedicated AlarmHypo=AlarmRecent state, per explicit request: MJ3 reinstatement should
                // only be reachable via the further Alarm-tier hypo warnings, not GentleHypoRisk or any
                // other 50%-profile-adjacent mechanism. LowBG=50recent turned out to be exactly as
                // overloaded as BGLstate was, just for a different reason -- not a one-way latch, but
                // written by SIX different places (both Alarm tiers, GentleHypoRisk's own prepare50
                // predecessor, SkittlesHypoRisk, 50SetRecent -- which fires on plain
                // profile_percentage==50 with no hypo signal at all -- and one fall-detection block), so
                // it could not distinguish "a genuine Alarm-tier hypo fired" from "some other 50%-
                // adjacent protective mechanism ran," which is exactly the ambiguity that let Gentle
                // qualify this gate indirectly (acce weight <=0.11 from Gentle itself, 50recent from
                // whatever separately dropped the profile to 50% beforehand). AlarmHypo=AlarmRecent is
                // written ONLY by AlarmHypo1/AlarmHypo2 (see those blocks' own state writes), cleared
                // alongside LowBG by the same Not50Recently recovery signal.
                && checkAutomationState("AlarmHypo", "AlarmRecent")
                && iobData.iob >= 0.2
            // Independent OR-path: no recent genuine high (raw Libre >12.0mmol within 48h) plus MJ
            // state still allowing it, a real low in the last 24 h and few steps -- ignores the other
            // existingConditionsMet checks above.
            // 2026-12-16, per explicit request: a real low (BG under 3.5, see moreMjLowSeen) instead of any hypo alarm. 15 Dec: a
            // silent night AlarmHypo1 at 23:52 (BG 4.5, raw 3.3, a fall prediction) set MJ3 at 23:53 and again at 06:00.
            // 2026-10-21, per explicit request: this path also needs a hypo alarm (AlarmHypo1 or AlarmHypo2) in the last 24
            // hours and very few steps (under 50 in 60 min, under 500 in 180 min). Without them it set MJ3 at 06:00 every
            // day: MJoff puts MJ back to NOMJremains at 00:00-01:00, and "no high in 48 h" alone was nearly always true.
            val noRecentHighTrigger = !recentLibreOver12(48) && checkAutomationState("MJ", "NOMJremains")
                && moreMjLowSeen(recentLowBgMgdl(24 * 60))
                && recentSteps60Minutes < 50
                && recentSteps180Minutes < 500
            // Split 2026-09-17, per explicit request: existingConditionsMet is specifically the
            // hypoalarm-triggered path (requires AlarmHypo=AlarmRecent) -- MJ3 unlocks fuller dosing
            // eligibility (e.g. HighDaytimeBrake's mid-band SMB boost, widened to MJ3 the same day),
            // which is the wrong direction to escalate to right after a genuine hypo. Lands at MJ2
            // instead -- more cautious than MJ3, still past plain NOMJremains. noRecentHighTrigger
            // (unrelated to any hypo -- just "no evidence a real high still justifies staying off")
            // keeps landing at MJ3 exactly as before. If both happen to be true at once, the
            // hypoalarm path's more cautious MJ2 takes priority.
            if (existingConditionsMet) {
                sendSms("MoreMJ2 (hypoalarm)", noteTag = true)
                setAutomationState("MJ", "MJ2")
                addCarePortalNote("MoreMJ2", smsText = lastSmsText)
                markRun("MoreMJ")
            } else if (noRecentHighTrigger) {
                sendSms("MoreMJ", noteTag = true)
                if (setAutomationState("MJ", "MJ3")) preferences.put(LongNonKey.ApsAutoIsfMoreMjMj3At, dateUtil.now())
                addCarePortalNote("MoreMJ", smsText = lastSmsText)
                markRun("MoreMJ")
            }
        }

        // Code port of "High6PP": brief 120% profile boost across 3 condition blocks when BGL is high
        // with controlled delta and a low/no temp target tolerance. Note: "TT now <=4.2 tolerant".
        // Precondition: profile=100%. Daytime-only outer gate (09:00-21:00) — each branch below still
        // has its own (narrower or equal) window, so this just bounds all three to the same daytime
        // range without changing their individual per-branch windows. 30-min floor throttle. Also
        // requires recentLibreOver12(48): this boost increases insulin delivery in response to a
        // perceived high, so it's gated on genuine confirmation (raw Libre >12.0mmol) within the last
        // 48h -- without that, a borderline/moderate reading isn't enough on its own to warrant it.
        // 2026-10-14: wait 10 min after a HighDaytimeBrake fire. Its 4.0 TT (<= 4.2) would otherwise also open h6b2 and
        // stack a 120% profile on the same plateau.
        if (readyToRun("High6PP", 30) && readyToRun("HighDaytimeBrake", 10) && profile_percentage == 100 && isTimeBetween(9, 0, 21, 0) && recentLibreOver12(48)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val ld = glucoseStatus.longAvgDelta
            val tt = activeTtMgdl() ?: Double.MAX_VALUE
            val h6b1 = g >= 144.1 /* 8.0 mmol */ && tt <= 77.5 /* 4.3 mmol */ && isTimeBetween(0, 0, 21, 0)
                && d >= 1.8 /* 0.1 mmol */ && d <= 5.4 /* 0.3 mmol */
            val h6b2 = g >= 126.1 /* 7.0 mmol */ && tt <= 75.7 /* 4.2 mmol */ && isTimeBetween(10, 0, 22, 0)
                && ld >= 0.0 && sd >= 0.0 && d >= 0.0 && d <= 5.4 /* 0.3 mmol */ && sd <= 5.4
            val h6b3 = g >= 108.1 /* 6.0 mmol */ && mealData.mealCOB >= 10.0 && tt <= 75.7 /* 4.2 mmol */
                && d <= 5.4 /* 0.3 mmol */ && d >= 1.8 /* 0.1 mmol */
            if (h6b1 || h6b2 || h6b3) {
                startProfilePercentFor(120, 5, automation = "High6PP")
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
                sendSms("High6PP Acce", noteTag = true)
                addCarePortalNote("P120", smsText = lastSmsText)
                markRun("High6PP")
            }
        }

        // Code port of "High6PPoff": exits the 120% boost when either no TT exists at 120%, or
        // BGL/delta have stabilised in the evening window at 120%. No live-pump gate: the original's
        // Note field was empty.
        if (readyToRun("High6PPoff", 5)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val off1 = profile_percentage == 120 && activeTtMgdl() == null
            val off2 = isTimeBetween(21, 0, 0, 0) && g <= 144.1 /* 8.0 mmol */
                && profile_percentage == 120 && d <= 3.6 /* 0.2 mmol */
            if (off1 || off2) {
                switchToStandardAtSharedTier()
                sendSms("High6PPoff Acce", noteTag = true)
                addCarePortalNote("off120", smsText = lastSmsText)
                markRun("High6PPoff")
            }
        }

        // Code port of "PodChangeHighPP130": brief 130% profile boost around a pod change (fresh
        // <=2h or stale >=78h) when BGL is high and rising, 10am-6pm. Live-pump-only, matching the
        // original's note. Precondition: profile=100%. Also requires a genuine recent high (raw Libre
        // >12.0mmol within 48h) -- without that recent confirmation the boost isn't warranted.
        if (readyToRun("PodChangeHighPP130", 5) && activePlugin.activePump !is VirtualPump
            && profile_percentage == 100 && recentLibreOver12(48)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val podH = hoursSinceCurrentPodChange()
            if (checkAutomationState("Profile", "PP130")
                && podH != null && (podH >= 78.0 || podH <= 2.0)
                && g >= 144.1 /* 8.0 mmol */
                && d >= 3.6 /* 0.2 mmol */
                && podH <= 80.0
                && isTimeBetween(10, 0, 18, 0)) {
                switchToStandardAtSharedTier()
                setAutomationState("Profile", "C100")
                startProfilePercentFor(130, 60, automation = "PodChangeHighPP130")
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
                sendSms("PodChangeHighPP130 Acce", noteTag = true)
                addCarePortalNote("Pod130", smsText = lastSmsText)
                markRun("PodChangeHighPP130")
            }
        }

        // Code port of "HighPP130Off": exits the 130%/110% boost across 3 exit conditions
        // (stabilised no-TT, falling with TT, or simply no-TT at all while boosted). Note: "or 110%".
        if (readyToRun("HighPP130Off", 2)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val podH = hoursSinceCurrentPodChange()
            val boosted = profile_percentage == 130 || profile_percentage == 110
            val off1 = podH != null && podH <= 78.0 && podH >= 2.0 && g <= 180.2 /* 10.0 mmol */
                && boosted && activeTtMgdl() == null
            // off2: native TT-active branch requires both glucose <=10 and delta <=-0.3 mmol/5 min.
            val off2 = g <= 180.2 /* 10.0 mmol */ && d <= -5.4 /* -0.3 mmol */
                && boosted && activeTtMgdl() != null
            val off3 = activeTtMgdl() == null && boosted
            if (off1 || off2 || off3) {
                sendSms("HighPP130Off", noteTag = true)
                setAutomationState("Profile", "C100")
                switchToStandardAtSharedTier()
                addCarePortalNote("130Off", smsText = lastSmsText)
                setAutomationState("LowBG", "NO50rec")
                markRun("HighPP130Off")
            }
        }

        // Code port of "AcceUp0.5": raises acce weight to its boosted level (ApsAutoIsfBgAccelWeightHigh,
        // not the resting baseline) when currently very low, BGL is stable/rising, no TT, and either MJ
        // is clear or steroids are on. No live-pump gate: the original's Note field was empty.
        if (readyToRun("AcceUp0.5", 5)) {
            val acceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            // Daytime gate (8:00-22:00) ADDED -- the source automation had none. Overnight this block was
            // fighting every acce-lowering block in this file: OffHighProf (0.18), NightAcce (0.35),
            // EveningTH (0.45), MJrec and TwilightTH15Acce (0.50) all land at or under this block's
            // "acceW <= 0.5" trigger, so each deliberate overnight back-off immediately re-armed it. It
            // then raised acce to High, which armed RecentPodOff (acce == acceHigh && no TT), which reset
            // acce AND switched the profile to Standard -- which in turn re-armed OffHighProf's
            // "!onCurrentProfile" gate, producing the observed Acce -> OffP-1 -> Acce -> pTTOff cycle
            // repeating all night. Confining this to daytime leaves the overnight blocks' acce values
            // standing, which is what they were chosen for. Note it was already dormant on MJ-active
            // nights via the MJ/Steroids condition below; this extends that to non-MJ nights too.
            if (acceW <= 0.5
                && isTimeBetween(8, 0, 22, 0)
                && glucoseStatus.glucose >= 108.1 /* 6.0 mmol */
                && profile_percentage == 100
                && activeTtMgdl() == null
                && (checkAutomationState("MJ", "NOMJremains") || checkAutomationState("Steroids", "SteroidsON"))) {
                setBgAccelIsfWeight(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh))
                sendSms("AcceUp", noteTag = true)
                addCarePortalNote("Acce", smsText = lastSmsText)
                markRun("AcceUp0.5")
            }
        }

        // OldPod2 disabled: its 130% profile boost was too strong. Keep its run-history name intact
        // elsewhere so RecentPodOff can still unwind a boost made by an older build after an upgrade.

        // Code port of "RecentPodOff": relaxes acce weight back to baseline once the RecentPod/OldPod2
        // safety TT has ended and acce weight is still at its boosted (ApsAutoIsfBgAccelWeightHigh)
        // level. No live-pump gate: the original's Note field was empty.
        if (readyToRun("RecentPodOff", 5)) {
            val acceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            val acceHigh = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh)
            // fuzzyEquals, not ==: acceHigh has no exact float representation at values like 0.95, so
            // "acceW == acceHigh" could read false after the round-trip and this recovery would never
            // fire (acce stuck at its boosted level). Same float trap as the DelOff reset.
            // Requires that a pod boost ACTUALLY happened, which this block never checked despite its
            // name and the comment above both describing it as undoing RecentPod/OldPod2. Its only real
            // condition was "acce is at High and no TT is running" -- a state AcceUp0.5 produces exactly
            // (it sets acce to High and starts no TT), so this fired immediately after every AcceUp0.5
            // and undid it. AcceUp0.5's effect could therefore never survive at all, and because this
            // block ALSO switches the profile to Standard, each spurious fire re-armed OffHighProf's
            // "!onCurrentProfile" gate -- the profile half of the overnight flip-flop. !readyToRun(k, 60)
            // reads as "k fired within the last 60 min" (same idiom as smbBoostRecent's bypass gate);
            // 60 min comfortably covers the short safety TT those two start plus its aftermath, while
            // still being far too short to catch an unrelated AcceUp0.5 hours later.
            val podBoostRecent = !readyToRun("RecentPod", 60) || !readyToRun("OldPod2", 60)
            if (fuzzyEquals(acceW, acceHigh) && activeTtMgdl() == null && podBoostRecent) {
                setBgAccelIsfWeight(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))
                switchToStandardAtSharedTier()
                sendSms("RecentPodOff Acce", noteTag = true)
                addCarePortalNote("pTTOff", smsText = lastSmsText)
                markRun("RecentPodOff")
            }
        }

        // Code port of "Exercise limit Acce": alerts when a fast rise coincides with high recent step
        // activity. No live-pump gate: the original's Note field was empty.
        if (readyToRun("ExerciseLimitAcce", 30)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            if (g >= 126.1 /* 7.0 mmol */ && d >= 7.2 /* 0.4 mmol */ && (recentSteps60Minutes >= 1000 || recentSteps180Minutes >= 1000)) {  // or S180 >= 1000 (2026-11-22, per explicit request)
                uiInteraction.addNotification(id = 9008, text = "_____ST601k", level = Notification.URGENT)
                addGraphAnnouncement("_____ST601k")
                sendSms("Exercise limit Acce")
                markRun("ExerciseLimitAcce")
            }
        }

        // Code port of "RecentPod": brief 130% profile boost + 4.2mmol TT when cannula is very
        // fresh/stale, carbs are up, and BGL is rising with headroom on IOB. Live-pump-only, matching
        // the original's note. Preconditions: profile=100%, no TT. Also requires a genuine recent high
        // (raw Libre >12.0mmol within 48h) -- without that recent confirmation the boost isn't warranted.
        // Throttle 5 -> 60 min on 2026-11-13 (per explicit request): with 5 min, the boost's own undo (RecentPodOff,
        // back to 100% once the 5-min TT ends) re-armed this block, so one meal got a 130% boost every ~7 min while
        // COB stayed >= 16 g (12 Nov Live, 19:54/20:01/20:14/20:24 Dubai, each followed by pTTOff). RecentPodOff's own
        // !readyToRun("RecentPod", 60) look-back still sees the boost, so its undo is unchanged.
        if (readyToRun("RecentPod", 60) && activePlugin.activePump !is VirtualPump
            && profile_percentage == 100 && activeTtMgdl() == null && recentLibreOver12(48)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val podH = hoursSinceCurrentPodChange()
            // 4 Sep 2026 13:41: RecPod fired 8 min after a meal bolus (IOB 0.94→3.43, COB 25)
            // on a Δ 0.21 / IOB 3.57 knife-edge, then stacked 130% + 4.2 TT + high acce. A late
            // pod-rise after food is still visible at 30+ min; this quiet window is SMB-excluded
            // (NORMAL bolus only, same helper as Giv).
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            if (podH != null && (podH <= 6.0 || podH >= 48.0)
                && d >= 3.6 /* 0.2 mmol */
                && mealData.mealCOB >= 16.0
                && iobData.iob <= 4.0
                && g >= 108.0 /* 6.0 mmol */
                && lastBolusMin >= 30) {
                startProfilePercentFor(130, 5, automation = "RecentPod")
                startTempTargetIfNeeded(75.7 /* 4.2 mmol */, 5)
                setBgAccelIsfWeight(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh))
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
                sendSms("RecentPod Acce", noteTag = true)
                addCarePortalNote("RecPod", smsText = lastSmsText)   // careportal note (SMS-only before, so no careportal trail): logs the 130% + 4.2 TT + boosted-acce fresh/stale-pod boost
                markRun("RecentPod")
            }
        }

        // Code port of "ExportSettingsPodActivation": triggers a real encrypted settings backup
        // (exportSettingsFor, faithfully mirroring ActionSettingsExport) when a new pod has been
        // activated since the last export — mirrors TriggerPodChange's own "Pod activated" check
        // (last CANNULA_CHANGE more recent than last SETTINGS_EXPORT). Live-pump-only, matching the
        // original's note.
        if (readyToRun("ExportSettingsPodActivation", 5) && activePlugin.activePump !is VirtualPump) {
            val lastPodChange = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)
            val lastSettingsExport = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SETTINGS_EXPORT)
            val podActivatedSinceExport = lastPodChange != null && lastSettingsExport != null
                && lastSettingsExport.timestamp < lastPodChange.timestamp
            if (podActivatedSinceExport) {
                sendSms("ExportSettingsPodActivation")
                exportSettingsFor("NewPod")
                switchToLowAtSharedTier()
                cancelCurrentTempTarget()
                setAutomationState("Profile", "PP130")
                markRun("ExportSettingsPodActivation")
            }
        }

        // Code port of "EveningTH CurrProf 50_0.45": lowers acce weight/iobTH ceiling in the evening
        // while MJ is still clear, then flips to a higher iobTH floor once MJ goes active overnight.
        // No live-pump gate: the original's Note field described a recent MJ-state change, not a
        // virtual-pump restriction.
        // --- COB-sustained tracker for the two ceilings just below (added 2026-08-28) ---
        // Both EveningIobCeiling and NightIobCeiling were deliberately built with NO carb/COB
        // awareness at all -- see their own doc comments -- because the two incidents that
        // motivated them were both zero-COB SMB-stacking events. Real evidence 27-28 Aug (25g
        // entered 21:48, backdated; BG stayed 7.4-7.8mmol for hours into the ceiling window) is a
        // different, lower-risk kind of event: a genuine, sustained meal. This tracker exists so
        // the two ceilings below can tell the two situations apart, rather than treating every
        // overnight high identically regardless of cause.
        // Threshold is intentionally on the low side (5g) and the SUSTAINED requirement (45 min
        // continuously above it, not just "COB nonzero this instant") is what actually filters out
        // noise -- a brief/trace COB blip resets this immediately, same as it should.
        val cobSustainedMinNow = mealData.mealCOB
        if (cobSustainedMinNow >= 5.0) {
            if (cobSustainedSinceTimestamp == 0L) cobSustainedSinceTimestamp = dateUtil.now()
        } else {
            cobSustainedSinceTimestamp = 0L
        }
        val cobSustainedMinutes = if (cobSustainedSinceTimestamp > 0L) (dateUtil.now() - cobSustainedSinceTimestamp) / 60_000.0 else 0.0
        val cobSustainedRelax = cobSustainedMinutes >= 45.0

        // --- EveningIobCeiling: caps iobTH at 45% (60% if a real meal's been sustaining COB for
        // 45+ min) from 22:00 to midnight, independent of BGL direction ---
        // Motivated by 27 Jul 2026 21:48-21:59: nine SMBs ~60s apart took IOB 3.02 -> 4.56 at BG 10.7-11.3,
        // and BG then fell to 3.8 by 04:38. Nothing stopped it -- the iobTH actually in force was 6.65-7.32U
        // (~70-77% of max_iob), roughly 2U above where the harm occurred, and EveningTH could not fire
        // because all its branches gate on a LOW BGL (<=7.5mmol) or on 22:00+.
        //
        // Deliberately separate from EveningTH rather than raising that block's BGL guard: EveningTH also
        // sets acce 0.45 and (HP2-gated) switches to the low profile, and both of those are back-off actions
        // that would be wrong applied to a genuine high -- blunting the acceleration response and weakening
        // basal/ISF while BG is climbing risks trading an overnight low for an overnight high. This block
        // therefore touches iobTH and nothing else.
        //
        // A true CEILING, not a setter: gated on iobThresholdPercent > the applicable cap so it only ever
        // lowers. That means it cannot fight the overnight blocks that set iobTH far lower (NightAcce 22,
        // TwilightTH15 15) by raising it back up. Window ends at midnight rather than running into the
        // small hours, specifically to avoid overlapping MJrec (00:00-08:00), which sets iobTH to 70 -- the
        // two would otherwise contradict each other every cycle in the 00:00-01:00 overlap.
        //
        // Relaxed cap added 2026-08-28: 45 -> 60 only while cobSustainedRelax is true (see tracker above).
        // Still well below the ~70-77% level that actually caused the 27 Jul incident -- this is a partial
        // relaxation, not a removal, and the zero-COB case is completely unchanged.
        run {
            val eveCap = if (cobSustainedRelax) 60 else 45
            if (readyToRun("EveningIobCeiling", 5)
                && isTimeBetween(22, 0, 0, 0)
                && checkAutomationState("MJ", "NOMJremains")
                && iobThresholdPercent > eveCap
            ) {
                preferences.put(IntKey.ApsAutoIsfIobThPercent, eveCap)
                sendSms("EveningIobCeiling: iobTH ${iobThresholdPercent} -> $eveCap${if (cobSustainedRelax) " (COB-relaxed)" else ""}", noteTag = true)
                addCarePortalNote(if (cobSustainedRelax) "EvCapR" else "EvCap", smsText = lastSmsText)
                markRun("EveningIobCeiling")
            }
        }

        // --- NightIobCeiling: caps iobTH at 22% (35% if a real meal's been sustaining COB for 45+
        // min) from midnight to 06:00, independent of BGL ---
        // Companion to EveningIobCeiling above, same ceiling-not-setter shape (only ever lowers), but a
        // far tighter value because overnight there are no carbs to cover -- IOB that would be routine
        // after a meal is dangerous at 03:00. Zero-COB cap raised 18→22 on 6 Sep 2026 (explicit
        // request). Latch is iobTH > nightCap, so writing 22 still self-latches (22 > 22 is false).
        // NightAcce writes the same 22 when BGL <= 6.0 / COB=0 / 01:00-06:00 (latch >=23 || <=21).
        // Same value, so they cannot ping-pong; this ceiling will not raise a tighter value (e.g.
        // TwilightTH15's 15) back to 22.
        //
        // Motivated by the night of 6->7 Aug 2026, where BGL reached 3.5 and stayed there 04:00-05:30.
        // Two SMB bursts caused it: 23:10-23:18 (~1.50U, IOB 0.36 -> 2.00) and 01:08-01:15 (~1.30U, IOB
        // 1.43 -> 2.71), both at ~60s intervals with COB already decayed to 0 and BGL only 7.2-8.6.
        // NightAcce covers 01:00-06:00 and sets iobTH (now 22) already, but could not fire for either burst
        // because it requires BGL <= 6.0mmol -- and BGL was 8.5. That BGL gate is the reason the overnight
        // protection was unreachable, which is why this block deliberately has NO BGL condition at all.
        // Starting at 00:00 rather than 01:00 also closes the midnight-to-01:00 gap.
        //
        // HighNight00AM (currently 02:00-07:00, 60-min throttle) no longer touches iobTH/acce at all as
        // of its 2026-09-16 redesign -- it only does a Standard-vs-Low profile switch -- so it does NOT
        // conflict with this block's iobTH/acce cap the way the pre-16-Sep design once did. Kept for
        // history: the OLD HnAM raised iobTH to 51 and would have been pulled straight back to 22 (or 35)
        // here within ~5 min, which is why it was disabled outright before being re-enabled in this
        // narrower, non-conflicting form.
        //
        // Relaxed cap added 2026-08-28, per the "revisit if overnight highs start persisting" note this
        // comment used to end on: 22 -> 35 only while cobSustainedRelax is true (see tracker above, shared
        // with EveningIobCeiling). Still well under EveningIobCeiling's own relaxed 60 -- overnight
        // stays more conservative than evening even with a genuine meal in progress -- and the zero-COB
        // case (the actual 6-7 Aug failure mode) is only the modest 18→22 lift, not a removal.
        // Caps BOTH iobTH and acce weight (0.35) -- the two settings NightAcce would have lowered
        // had it been able to fire. Checked against the 6->7 Aug data: SmbRatio sat at 0.14 and ppWt at
        // 0.08 all night, already their configured baselines (ApsAutoIsfSmbDeliveryBaseline /
        // ApsAutoIsfPpWeightNormal), so resetting those two would be a no-op and they are deliberately
        // not touched here. acce weight was the one genuinely carried in elevated: 0.50 from 23:00 through
        // 02:20 -- i.e. across BOTH SMB bursts -- only falling to 0.07 after 02:40, once BGL was already
        // collapsing. At 0.50 the acceleration term amplifies the ISF response to a rise, and both bursts
        // occurred during rises (7.2->7.9 and 8.3->8.6), so it was actively compounding them. The acce
        // weight cap is NOT relaxed by cobSustainedRelax -- only iobTH is -- since acce amplification was
        // the actual compounding factor in the incident this guard exists for, independent of COB.
        // Each cap is independent and only ever lowers, so neither can raise a value some other overnight
        // block has already set tighter (e.g. TwilightTH15Acce's iobTH 15).
        run {
            // 2026-12-26, per explicit request: a confirmed stuck high relaxes the iobTH cap to the same 35 the sustained-COB
            // case uses, and no further. 26 Dec 01:00-02:25 Live: glucose 10.3-10.8 mmol with insulinReq 0.5-1.1 U every cycle
            // and IOB 2.17-2.30 U against a 2.09 U ceiling, so every SMB was refused by a tenth of a unit while the glucose sat
            // over 10. The 6-7 August 2026 night this guard exists for was 7.2-8.6 mmol with no stuck-high latch at all, so the
            // two cases do not overlap. The glucose must still be over the bar now, not only the latch set, so the relaxation
            // ends as the high does instead of waiting for StuckHighTierC's own revert. The acce cap is NOT relaxed, for the
            // same reason cobSustainedRelax does not relax it: acce amplification was the compounding factor in that incident.
            val stuckHighRelax = preferences.get(BooleanKey.ApsAutoIsfStuckHighTierCActive) &&
                glucoseStatus.glucose > SUSTAINED_HIGH_MGDL
            val nightCap = if (cobSustainedRelax || stuckHighRelax) 35 else 22
            // Stand down while genuinely active. Usual2forTH70 block 3 (UsuIP-3) restores iobTH to 70 /
            // acce 0.50 from 05:01 whenever recentSteps60Minutes >= 100, and this block -- which has no
            // step awareness of its own -- was capping it straight back to 18 / 0.35 on the very same
            // pass, flip-flopping UsuIP-3 <-> NtCap for the whole 05:01-06:00 overlap (observed on
            // Virtual, night of 30->31 Aug 2026: ~11 NtCap fires in one hour while S60 sat at 350-530).
            // Yielding on the SAME steps60 >= 100 threshold UsuIP-3 fires on guarantees the two can't
            // both act on one cycle. The 6->7 Aug incident this guard exists for was a sleeping,
            // zero-step event, so an activity carve-out does not reopen it. A genuine no-step morning
            // rise (UsuIP-3's g>=8.5 / sd>=1.0 disjuncts) can still flip-flop and is deliberately left
            // for a follow-up -- this covers only the movement case the flip-flop was traced to.
            val nightActive = recentSteps60Minutes >= 100
            // A fast rise keeps the percent strictly above the insulin already on board.
            // Check every loop while that hold is on. The ordinary drop to 22% stays on the 5 minute mark.
            val riseHold = nightRiseHoldsIobLimit(
                glucoseStatus.delta,
                glucoseStatus.shortAvgDelta,
                glucoseStatus.longAvgDelta,
                glucoseStatus.glucose,
            )
            if ((riseHold || readyToRun("NightIobCeiling", 5)) && isTimeBetween(0, 0, 6, 0) && !nightActive) {
                val nightAcceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
                val maxIob = oapsProfile.max_iob
                val reduction = profile_percentage / 100.0 * sensitivityRatio
                val capUnits = if (maxIob > 0.0 && reduction > 0.0) nightCap / 100.0 * maxIob * reduction else Double.POSITIVE_INFINITY
                val raised = if (riseHold && capUnits <= iobData.iob) iobPercentStrictlyAbove(iobData.iob, maxIob, reduction) else null
                val iobWrite = when {
                    raised != null -> if (iobThresholdPercent != raised) raised else null
                    iobThresholdPercent > nightCap -> nightCap
                    else -> null
                }
                val capAcce = nightAcceW > 0.35
                if (iobWrite != null || capAcce) {
                    val prevIob = iobThresholdPercent
                    if (iobWrite != null) preferences.put(IntKey.ApsAutoIsfIobThPercent, iobWrite)
                    if (capAcce) setBgAccelIsfWeight(0.35)
                    val relaxText = when {
                        cobSustainedRelax -> " (COB-relaxed)"
                        stuckHighRelax    -> " (stuck-high-relaxed)"
                        else              -> ""
                    }
                    sendSms("NightIobCeiling: iobTH $prevIob->${iobWrite ?: "unchanged"}$relaxText acce ${round(nightAcceW, 2)}->${if (capAcce) "0.35" else "unchanged"}", noteTag = true)
                    addCarePortalNote(
                        when {
                            cobSustainedRelax -> "NtCapR"
                            stuckHighRelax    -> "NtCapH" // 6 chars -- no Graph4NoteLabel truncation collision, see that file
                            else              -> "NtCap"
                        },
                        smsText = lastSmsText
                    )
                    markRun("NightIobCeiling")
                }
            }
        }

        // --- HighEveNightBrake: coded port of the "5-min IOB change too high" brake idea from the
        // 27-28 Aug investigation, added 2026-08-28, revised same day after a real gap was found:
        // dropping the native trigger's flat-BG requirement meant this could fire an aggressive low
        // TT DURING an active rise, and the one-time pre-fire brake had no say over the following 5
        // minutes -- everything downstream (core SMB math against the lower target, plus any of
        // BolusGiven/BolusGivenMild's own Delta/SDelta-gated branches) could compound past the brake
        // entirely. Two changes fix that: the flat-BG gate is back (native's own values, not an
        // approximation -- see below), and the IOB brake now also runs CONTINUOUSLY while the TT it
        // set is active, cutting it short rather than only ever gating the initial decision.
        //
        // NOT a replacement for the native "HighOver6.0ok1" Automation-tab trigger (confirmed via this
        // file's own reconciliation registry: no coded automation here has a title matching it, so it
        // is untouched and keeps running exactly as configured -- this is a second, independent
        // mechanism, not a takeover). Still deliberately narrower than that trigger in other respects
        // (no COB<=0 exclusion, no IOB-level or cannula-age/activity gating, different time window --
        // 22:00-06:00 here vs. its 01:00-22:00 sub-branch) -- ported the flat-BG gate specifically
        // because that is what was doing the actual safety work; the rest was left out on purpose.
        //
        // Flat-BG gate, native's own thresholds converted to mg/dL (0.1mmol=1.8, 0.3mmol=5.4,
        // -0.2mmol=-3.6), except SDelta's floor was loosened 2026-09-02 from >=0.0 to > -1.8
        // (> -0.1 mmol): a 2 Sep 08:10-08:30 dura-dominant plateau sat at SDelta -0.01 to -0.10 and
        // could not fire until SDelta returned to 0. Delta now >= 0.0 and still < 1.8 -- last 5-min
        // tick must not be falling even if the 15-min average is slightly negative. LDelta still
        // [-3.6, 5.4). Still not an active rise -- that remains BMild / Tier 3 / the ordinary SMB cascade.
        //
        // Deliberately routes through a temp target rather than raising iobTH% -- EveningIobCeiling and
        // NightIobCeiling above only ever touch iobTH%/acce weight, so a TT is the one lever that reaches
        // a genuine overnight high without reopening the stacking risk those two ceilings exist to
        // prevent. Same 4.0mmol target HighOver6.0ok1 already uses. When BGL is over 7.0 at fire
        // (5 Sep 2026), SMBdel/ppWeight come from BMild outcomes (not BMild criteria or its 5.0 TT);
        // the 4.0@5min TT and HiBrkCut brakes stay. Night's own bar is >=9.0, so every night fire
        // takes that SMBdel path. Does not markRun BMild or latch Tier 3. Mid-band 6.5-7.0
        // (daytime only) still uses 4.0/x1.5/5min.
        //
        // The brake: unlike every SMB-stacking guard elsewhere in this file (smbSum10Min()/
        // smbSum30Min(), HardStackDelOff), which look at insulin already DELIVERED, this looks at how
        // fast IOB is currently CHANGING -- a direct proxy for "a burst is in progress right now", the
        // same signal DelayedBolusWorker's iobDelta check uses. Threshold (0.5U/5min) is set with real
        // margin under the two incidents that motivated the ceilings above: 27 Jul's burst measured
        // ~0.7U/5min, 6-7 Aug's two bursts ~0.9-1.0U/5min. Below 0.5U/5min is ordinary single-SMB
        // cycling, not a burst.
        // Fire throttle is 2 min (not 30): long enough that the async 2-min 5.0 TT is visible next
        // loop so this cannot double-fire the same window; short enough that a still-plateaued
        // dura climb can re-arm as soon as that TT/DelOff window ends. A braked (iobChange5) cycle
        // is rechecked every following minute -- markRun only sits in the fire branch.
        run {
            // Identifies OUR 4.0mmol brake TT only. Was `TT < 4.3mmol`, which also matched RecPod /
            // BolusGiven's 4.2mmol TT (75.7). 1 Sep 2026 15:34-15:35: RecPod then Giv-1 started 4.2 TTs
            // and this cut-short cancelled both the same minute (resumedRise is exactly the meal-rise
            // those boosts exist to treat), then DelOff restored the ratio. Also requires THIS brake
            // to have markRun within 6 min (the 5-min TT plus one cycle of slop) so a leftover 4.0
            // from anything else is not treated as ours. Direct mg/dL compare, not activeTtNear --
            // that helper also matches pending List2 TT-codes.
            val myTtActive = hiBrkOwnFourTtActive() && !readyToRun("HighEveNightBrake", 6)

            if (myTtActive) {
                // Continuous monitoring while the TT is live: cut it short the moment either signal
                // says the situation has stopped looking like the plateaued high this was meant for.
                //
                // iobChange5's cut-short bar is DOUBLED to 1.0U (from the pre-fire 0.5U gate below)
                // while our own TT/boost is active. Fixed 2026-08-30 after real data showed this brake
                // cancelling itself within the same or next cycle it fired (HiBrkDay immediately
                // followed by HiBrkDayCut on the daytime sibling): the 0.5U bar was calibrated against
                // ORDINARY, un-boosted delivery -- once this block doubles smb_delivery_ratio for the
                // window, the resulting IOB rise is the intended effect, not evidence of a runaway
                // burst layered on top of it. Comparing the boosted period against the un-boosted
                // threshold meant every successful boost tripped its own abort almost immediately.
                // Continuously enforce the same delta ranges used to enter this brake. Unlike IOB,
                // these signals are not directly inflated by our own delivery, so leaving any of the
                // plateau ranges means the reason for the TT no longer holds.
                val iobChange5 = totalIobAt(now) - totalIobAt(now - 5 * 60_000L)
                // 2026-09-19: lower bounds are now the same "all three deltas above 0" as the entry gate
                // (was -0.1/0.0/-0.2 mmol), so the TT is cut as soon as any delta stops rising. UKF deltas
                // are entry-only here -- they flip sign too often to be a useful cancel trigger.
                val deltasStillPlateaued = glucoseStatus.shortAvgDelta > 0.0
                    && glucoseStatus.shortAvgDelta < 1.8 /* < 0.1 mmol */
                    && glucoseStatus.delta > 0.0 && glucoseStatus.delta < 1.8 /* 0.0..<0.1 mmol */
                    && glucoseStatus.longAvgDelta > 0.0
                    && glucoseStatus.longAvgDelta < 5.4 /* < 0.3 mmol */
                if (iobChange5 >= 1.0 || !deltasStillPlateaued) {
                    cancelCurrentTempTarget()
                    sendSms("HighEveNightBrake: TT cut short (iobChange5=${round(iobChange5, 2)} deltasInRange=$deltasStillPlateaued)", noteTag = true)
                    addCarePortalNote("HiBrkCut", smsText = lastSmsText)
                }
            } else if (highEveNightBrakeEnabled && readyToRun("HighEveNightBrake", 30)   // was 2 min; never more than one fire per 30 min (2026-09-19)
                && readyToRun("HighDaytimeBrake", 30)        // shared lockout: neither brake fires within 30 min of the other
                && readyToRun("HiBrkTwilight", 30)
                && isTimeBetween(22, 0, 6, 0)
                // Raised 2026-08-29 from 135.1 (7.5mmol) to 162.2 (9.0mmol) at explicit request -- 7.5mmol
                // was firing on real data at ~8.0-8.1mmol readings that felt too low a bar for this brake.
                && glucoseStatus.glucose >= 162.2 /* 9.0 mmol */
                && steroidsOffGate()
                // 2026-09-19: all three deltas must be above 0 (was a plateau band reaching slightly below 0:
                // SD > -0.1, D >= 0, LD >= -0.2 mmol); upper bounds unchanged. Raw UKF delta5 AND delta15 must
                // also be above 0 (checked last -- it reads the BG history). Real 19 Sep 19:57/20:10 fires had
                // SDelta -0.02/-0.05 and raw UKF15 -0.19/-0.15 and ended in a low.
                && glucoseStatus.shortAvgDelta > 0.0 && glucoseStatus.shortAvgDelta < 1.8 /* 0.1 mmol */
                && glucoseStatus.delta > 0.0 && glucoseStatus.delta < 1.8 /* 0.0-0.1 mmol */
                && glucoseStatus.longAvgDelta > 0.0 && glucoseStatus.longAvgDelta < 5.4 /* 0.3 mmol */
                && activeTtMgdl() == null
                // Added 2026-08-29 at explicit request: only fire when duraISF is genuinely the dominant
                // adaptation factor behind finalISF, not acce/bg/pp -- same "duraIsf is the largest
                // component" concept OvernightDuraRescue already uses (see that block's own duraDominant
                // comment), reused here without its extra >2.5 absolute-value floor since that threshold
                // was calibrated specifically for OvernightDuraRescue's own (much bigger) profile-switch
                // intervention, not asked for here.
                && autoIsfValues.duraIsf >= autoIsfValues.acceIsf
                && autoIsfValues.duraIsf >= autoIsfValues.bgIsf
                && ukfRawDeltasPositive()
                // 2026-09-19, explicit request: no fire when live HP1 (same formula as the AIV "HP" column) is
                // under the bar. Missing HP (no raw delta window) also blocks -- same "don't fire blind" as UKF.
                // Real data: 22 of 29 post-fire lows had HP under 6.0.
                // 2026-10-16, per explicit request: bar 6.5 -> 6.2, as the twilight brake since 24 Sep. 16 Oct 21:42-21:47:
                // BG 7.4 with IOB about 1.0 kept HP at 6.40-6.45, the only gate that failed. Still above the 6.0 of those lows.
                && (hypoPrediction1Mmol(glucoseStatus.glucose, iobData.iob, glucoseStatus.shortAvgDelta, mealData.mealCOB) ?: 0.0) >= 6.2
                && autoIsfValues.duraIsf >= autoIsfValues.ppIsf
            ) {
                val iobChange5 = totalIobAt(now) - totalIobAt(now - 5 * 60_000L)
                if (iobChange5 < 0.5) {
                    // 2026-09-19, explicit request: TT + pp-weight raise only. The SMB-delivery-ratio boost (BMild
                    // +0.15/+0.075, and the old x2 branch below 7.0, unreachable at the >=9.0 night bar) is removed;
                    // the pp weight is still raised to its "high" value, as applyBMildOutcomeFactors() always did.
                    // The 4.0 mmol TT is 2 min, and HiBrkCut can still cancel it early.
                    preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))
                    startTempTargetIfNeeded(72.1 /* 4.0 mmol */, 2)
                    sendSms("HighEveNightBrake: TT 4.0mmol@2min + ppWeight high, g=${convert_bg(glucoseStatus.glucose)} iobChange5=${round(iobChange5, 2)}", noteTag = true)
                    addCarePortalNote("HiBrk", smsText = lastSmsText)
                    markRun("HighEveNightBrake")
                } else {
                    consoleError.add("HighEveNightBrake blocked: 5-min IOB change ${round(iobChange5, 2)}U >= 0.5U brake threshold")
                }
            }
        }

        // --- HighDaytimeBrake: daytime counterpart to HighEveNightBrake above, added 2026-08-29 at
        // explicit request. High band (>=9.0, x2, HiBrkDay) stays the exact complement of the night
        // brake (06:00-22:00 vs 22:00-06:00) so the two 9.0/x2 paths never overlap. Mid band (>6.5,
        // x1.5, HiBrkDayMid) was extended 2026-09-01 from 22:00 to 02:00: after 22:00, night HiBrk
        // only covers >=9.0 (bar raised from 7.5 on 2026-08-29 because ~8.0-8.1 felt too low for the
        // x2 path), which left 6.5-9.0 plateaus untreated until morning. Mid is the gentler x1.5
        // lever for that gap, not a reopening of the night x2 bar. End pulled back 02:00→01:30 on
        // 6 Sep 2026 (explicit request); mid-band START pulled 06:00→08:30 on 7 Sep 2026 (explicit
        // request) after a 06:14 HiBrkDayMid fire on flat BG ~7.0 stacked IOB 0.3→1.1 and drove a
        // 4.7 an hour later. Mid start moved 08:30→07:00 on 21 Sep 2026 to abut HiBrkTwilight
        // (04:00-07:00, 6.5-9.0, TT 4.4 only). Night HiBrk (>=9.0) still 22:00-06:00; day high
        // (>=9.0) still 06:00-22:00. Same cut-short / duraISF / flat-BG
        // gates; mid still also requires NOMJremains and LowBG != 50recent. The 60-min no-bolus gate and the 30-min
        // re-arm floor were removed 5 Sep 2026: a meal bolus was locking the whole 16:00-16:34
        // dura climb, then the 30-min latch ate 16:42-17:12 while dura ran 3.4→4.7. UPDATE 2026-09-19:
        // fire throttle is now a flat 30 min (never more than one fire per 30 min), and entry needs all
        // three deltas plus raw UKF delta5/delta15 above 0 -- see the gate and highDaytimeBrakeRearmMinutes
        // below. (Earlier history: 10 min 02:00-07:00 otherwise 2, later 5, min re-arm.)
        // SDelta floor loosened 2026-09-02 with night HiBrk: > -0.1 mmol (was >= 0).
        run {
            // Daytime floor raised 2->5 min on 2026-09-18 at explicit request, alongside the MJ3
            // delivery-increment halving above -- same real incident (12:37-01:22 PM repeated
            // re-fires stacking IOB to 3.19U before a steep fall) argued for slowing the max
            // re-fire rate too, not just softening each individual fire.
            // 2026-09-19: now a flat 30 minutes (was 10 min 02:00-07:00, else 5) -- never more than one fire
            // per 30 min, same as HighEveNightBrake. An early cut-short still starts that 30-minute wait.
            val highDaytimeBrakeRearmMinutes = 30
            // Same 4.0-only + own-markRun identity as HighEveNightBrake's cut-short above -- RecPod /
            // Giv-1 4.2mmol TTs are not ours. The 15:34 meal note was HiBrkCut (night block, no
            // time-of-day on the old cut-short) not HiBrkDayCut, but this daytime sibling had the
            // same <4.3mmol match and would have done the same on a later cycle.
            val myTtActive = hiBrkOwnFourTtActive() && !readyToRun("HighDaytimeBrake", 6)

            if (myTtActive) {
                // Cut-short bar doubled to 1.0U while our own boost is active -- see
                // HighEveNightBrake's own doc comment above (fixed 2026-08-30) for the full reasoning;
                // this is where the actual self-cancelling pattern was first spotted in real data.
                val iobChange5 = totalIobAt(now) - totalIobAt(now - 5 * 60_000L)
                // 2026-09-19: lower bounds are now the same "all three deltas above 0" as the entry gate
                // (was -0.1/0.0/-0.2 mmol), so the TT is cut as soon as any delta stops rising. UKF deltas
                // are entry-only here -- they flip sign too often to be a useful cancel trigger.
                val deltasStillPlateaued = glucoseStatus.shortAvgDelta > 0.0
                    && glucoseStatus.shortAvgDelta < 1.8 /* < 0.1 mmol */
                    && glucoseStatus.delta > 0.0 && glucoseStatus.delta < 1.8 /* 0.0..<0.1 mmol */
                    && glucoseStatus.longAvgDelta > 0.0
                    && glucoseStatus.longAvgDelta < 5.4 /* < 0.3 mmol */
                if (iobChange5 >= 1.0 || !deltasStillPlateaued) {
                    cancelCurrentTempTarget()
                    sendSms("HighDaytimeBrake: TT cut short (iobChange5=${round(iobChange5, 2)} deltasInRange=$deltasStillPlateaued)", noteTag = true)
                    addCarePortalNote("HiBrkDayCut", smsText = lastSmsText)
                }
            } else if (highDaytimeBrakeEnabled && readyToRun("HighDaytimeBrake", highDaytimeBrakeRearmMinutes)
                && readyToRun("HighEveNightBrake", 30)   // shared lockout with the night brake (2026-09-19)
                && readyToRun("HiBrkTwilight", 30)
                && isTimeBetween(6, 0, 1, 30)
                && steroidsOffGate()
                // 2026-09-19: all three deltas must be above 0 (was SD > -0.1, D >= 0, LD >= -0.2 mmol); upper
                // bounds unchanged. Same gate as HighEveNightBrake. (Missed on the first pass -- only the day
                // block's cut-short and throttle had been changed; fixed at review.)
                && glucoseStatus.shortAvgDelta > 0.0 && glucoseStatus.shortAvgDelta < 1.8 /* 0.1 mmol */
                && glucoseStatus.delta > 0.0 && glucoseStatus.delta < 1.8 /* 0.0-0.1 mmol */
                && glucoseStatus.longAvgDelta > 0.0 && glucoseStatus.longAvgDelta < 5.4 /* 0.3 mmol */
                && activeTtMgdl() == null
                && autoIsfValues.duraIsf >= autoIsfValues.acceIsf
                && autoIsfValues.duraIsf >= autoIsfValues.bgIsf
                && autoIsfValues.duraIsf >= autoIsfValues.ppIsf
                && ukfRawDeltasPositive()
                // 2026-09-19, explicit request: no fire when live HP1 is under the bar (same gate as
                // HighEveNightBrake; missing HP also blocks). 2026-10-16: bar 6.5 -> 6.2, see HighEveNightBrake.
                && (hypoPrediction1Mmol(glucoseStatus.glucose, iobData.iob, glucoseStatus.shortAvgDelta, mealData.mealCOB) ?: 0.0) >= 6.2
            ) {
                // Two entry BGL bands, both with every gate above (flat-BG bands, duraISF-dominant,
                // Steroids Off, iobChange5 < 0.5):
                //  - high (>= 9.0 mmol, 06:00-22:00 only): original plateaued-high brake -- TT 4.0,
                //    SMBdel x2. After 22:00 this is night HiBrk's job, not ours.
                //  - mid  (>  7.5 mmol, 07:00-01:30): stubborn plateau brake, when MJ is clear
                //    (NOMJremains) OR MJ3 (widened 2026-09-17, per explicit request -- a genuine
                //    slow-but-sustained rise during MJ3 cleared every other gate here but was
                //    excluded by the ordinary NOMJremains-only requirement; BMild/bg3's own delta
                //    floors are 0.30/0.60mmol, well above the ~0.1-0.15mmol rate actually observed,
                //    so neither of those would fire either -- this is deliberately the small,
                //    self-limiting lever, not a substitute for a real BMild-strength boost during
                //    MJ3, which was judged likely too strong unless separately tuned for it) and no
                //    recent hypo (LowBG != 50recent). Same 4.0mmol TT but gentler SMBdel x1.5 --
                //    less headroom from 6.5 to 4.0 than from 9.0, and the 22:00-01:30 stretch is the
                //    same clock window as the Jul/Aug stacking incidents, so this stays the milder
                //    lever. Explicit mid-band clock is set independently of the outer window and is
                //    narrower on BOTH ends (07:00 start, 01:30 end) so an outer-window change cannot
                //    quietly reopen 01:30-02:00. 04:00-07:00 6.5-9.0 is HiBrkTwilight (TT 4.2 only, since 23 Sep).
                //    2026-09-18: considered widening this start to 04:30 to cover a real 04:30-08:00
                //    high plateau, but the 08:30 start exists specifically because a 06:14 fire once
                //    stacked IOB into a later low (see 7 Sep history two lines above) -- reverted, and
                //    a separate EarlyDawnSlowRise automation was built instead (narrower entry: a
                //    genuinely sustained slow rise, not just flat/high) so this block's own guard
                //    against repeating that incident stays intact.
                // Both bands share the time-dependent 10-min early-morning / 2-min otherwise throttle;
                // active TT still blocks overlap.
                // When BGL > 7.0 at fire (high band always; mid band above 7.0), BMild SMBdel/ppWeight
                // replace x2/x1.5; TT stays 4.0 (now 2 min) so HiBrkDayCut still binds. Mid 6.5-7.0 keeps x1.5.
                // 2026-09-13, per explicit request: the 06:00-08:30 dawn slot above IS now reopened,
                // but only via daytimeGateBypassOk() -- i.e. only once Usual2forTH has already
                // confirmed a genuine rise (or the existing new-pod+BG>9 case) -- never unconditionally,
                // so an ordinary flat/falling morning still gets no mid-band coverage in that slot. See
                // that function's own doc comment for the 13 Sep 06:41-07:41 example this closes: BG
                // sat at 8.5-9.0mmol for an hour with nothing eligible to help because this slot was
                // closed and HiBrkDay's own high band doesn't open until 9.0mmol.
                val highBand = isTimeBetween(6, 0, 22, 0) && glucoseStatus.glucose >= 162.2 /* 9.0 mmol */
                // 2026-09-19: floor raised 6.5 -> 7.5 mmol at explicit request (real data: 14 of 31 mid fires at
                // 6.5-7.0 and 9 of 35 at 7.0-7.5 ended below 5.0mmol, vs 1 of 33 above 7.5), and a 9.0 cap added
                // so this band never overlaps HighEveNightBrake's >=9.0 after 22:00 (the night brake owns >=9.0
                // from 22:00; the day high band owns it before that).
                // 2026-10-14, per explicit request: floor back down to 7.0 mmol. A recheck of every HiBrk fire 9 Sep-14 Oct
                // found the "ended below 5.0" cases were mostly 4.8-5.0 (in range), and they came in clusters of 5-9 fires
                // 6-15 min apart -- the old 2-5 min re-arm stacking insulin. The flat 30-min wait (2026-09-19) now stops
                // that, and the new IOB ceiling below covers the real lows, which all started at high IOB.
                val midBand = !highBand && (isTimeBetween(7, 0, 1, 30) || daytimeGateBypassOk(glucoseStatus.glucose))
                    && glucoseStatus.glucose > 126.1 /* 7.0 mmol */ && glucoseStatus.glucose < 162.2 /* 9.0 mmol */
                    && (checkAutomationState("MJ", "NOMJremains") || checkAutomationState("MJ", "MJ3"))
                    && !checkAutomationState("LowBG", "50recent")
                if (highBand || midBand) {
                    val iobChange5 = totalIobAt(now) - totalIobAt(now - 5 * 60_000L)
                    // 2026-10-14: IOB ceiling 2.5 U, same as BMild. The three real lows after a fire (9 Sep 3.9, 19 Sep 3.6 x2)
                    // and the clusters that ended at 4.8 all started at high IOB.
                    if (iobChange5 < 0.5 && iobData.iob < 2.5) {
                        // 2026-10-14, per explicit request: back to the strength before 2026-09-19 -- TT 4.0 for 5 min (was 2)
                        // plus the SMB-delivery-ratio boost, which is what makes a fire actually deliver (14 Oct 16:39 fired
                        // with only the TT: Req 0.97 but 0.05 U SMBs). +0.15, halved to +0.075 by any caution factor, as on
                        // 2026-09-18. The boost lasts while the TT runs: DelOff resets the ratio once no TT is active.
                        // No pp-weight raise any more: the gate needs duraISF on top, so a higher pp weight changed nothing,
                        // and it stayed raised after the fire.
                        val previousFireWithinHour = !readyToRun("HighDaytimeBrake", 60)
                        if (previousFireWithinHour) escalateHiBrkToTierB()
                        val onStandardTierC = profileFunction.getOriginalProfileName() ==
                            preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName)
                        val anyCautionFactor = !checkAutomationState("MJ", "NOMJremains") || onStandardTierC || recentSteps30Minutes > 200
                        val boostIncrement = if (anyCautionFactor) 0.075 else 0.15
                        // No second boost from the tier: on Tier B/C the mild ratio carries the +0.25 tier nudge
                        // (applyRoleTierDeliveryNudge). Take it back off so a fire boosts from the Tier A base.
                        val mildBase = preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio)
                        val tierBand = roleTierBandForIndex(sharedRoleLadderIndex())
                        val mildTierA = if (tierBand == 1) (mildBase - 0.25).coerceAtLeast(0.1) else mildBase
                        val preBoostDeliveryRatio = smb_delivery_ratio
                        setSmbDeliveryRatio(mildTierA + boostIncrement)
                        smbDeliveryBoostedThisCycle = true
                        startTempTargetIfNeeded(72.1 /* 4.0 mmol */, 5)
                        sendSms(
                            "HighDaytimeBrake [${if (highBand) "9.0" else "7.0"}]: TT 4.0mmol@5min, SMBdel ${round(preBoostDeliveryRatio, 2)}->" +
                                "${round(smb_delivery_ratio, 2)} (+$boostIncrement), g=${convert_bg(glucoseStatus.glucose)} iobChange5=${round(iobChange5, 2)}"
                        )
                        addCarePortalNote(if (highBand) "HiBrkDay" else "HiBrkDayMid")
                        markRun("HighDaytimeBrake")
                    } else {
                        consoleError.add("HighDaytimeBrake blocked: 5-min IOB change ${round(iobChange5, 2)}U (limit 0.5) or IOB ${round(iobData.iob, 2)}U (limit 2.5)")
                    }
                }
            }
        }

        // HiBrkTwilight: a TT-only dawn variant. Keep the HP gate (6.2) and the existing HiBrk
        // plateau/raw/IOB guards; no SMB-ratio, pp-weight or profile action.
        // 2026-09-21: uncommented. 04:00-07:00, BG 6.5-9.0, TT 4.4@2min only. Night/day
        // HiBrk still own >=9.0 (22:00-06:00 / 06:00-22:00). Day mid starts 07:00.
        // 2026-09-23, per explicit request: real data (23 Sep 04:00-06:47) showed BG climbing
        // 4.9->6.9 then plateauing 6.5-6.9 for ~2h with SMB=0.00 throughout (TBR-only). The TT
        // fired once at 05:01 but only lasted its own 2-minute duration before reverting, and the
        // 30-min readyToRun throttle meant it couldn't refire until 05:31 -- effectively live only
        // ~2 of every 30 minutes. Tightened TT 4.4->4.2mmol and throttle 30->15min; duration stays
        // 2min and no SMBdel/ppWeight action added (deliberately still milder than HiBrkDayMid's
        // TT4.0+ppWeight-high combo). Still TT-only.
        run {
            val twilightNow = dateUtil.now()
            val activeTarget = persistenceLayer.getTemporaryTargetActiveAt(twilightNow)
            val ownTimestamp = preferences.get(LongNonKey.LastHiBrkTwilightTtAt)
            val ownTarget = ownTimestamp > 0L && activeTarget?.timestamp == ownTimestamp
            val deltasInRange = glucoseStatus.delta > 0.0 && glucoseStatus.delta < 1.8 &&
                glucoseStatus.shortAvgDelta > 0.0 && glucoseStatus.shortAvgDelta < 1.8 &&
                glucoseStatus.longAvgDelta > 0.0 && glucoseStatus.longAvgDelta < 5.4
            val iobChange5 = totalIobAt(twilightNow) - totalIobAt(twilightNow - 5 * 60_000L)
            if (ownTarget) {
                // Exact TT ownership prevents cancelling an unrelated manual target.
                // Match the existing HiBrk early-exit conditions; raw deltas are entry-only.
                if (!deltasInRange || iobChange5 >= 1.0) {
                    cancelCurrentTempTarget()
                    sendSms("HiBrkTwilight: TT cut short (iobChange5=${round(iobChange5, 2)}, deltasInRange=$deltasInRange)", noteTag = true)
                    addCarePortalNote("HiBrkTwilightCut", smsText = lastSmsText)
                }
            } else if (isTimeBetween(4, 0, 7, 0) && activeTarget == null
                && readyToRun("HiBrkTwilight", 15)
                && readyToRun("HighEveNightBrake", 30) && readyToRun("HighDaytimeBrake", 30)
                && steroidsOffGate()
                && glucoseStatus.glucose > 6.5 * 18.0 && glucoseStatus.glucose < 9.0 * 18.0
                && deltasInRange && iobChange5 < 0.5
                && autoIsfValues.duraIsf >= autoIsfValues.acceIsf
                && autoIsfValues.duraIsf >= autoIsfValues.bgIsf
                && autoIsfValues.duraIsf >= autoIsfValues.ppIsf
                && ukfRawDeltasPositive()
                // 2026-09-24, per explicit request: HP1 gate lowered 6.5 -> 6.2 (twilight block first; the night and
                // day brakes followed on 2026-10-16). 24 Sep 04:00-06:47: BG plateaued 6.4-6.6 with IOB ~0.3 so HP1 (BG - IOB + ...)
                // sat at 6.2-6.3 and never reached 6.5 -- the only gate failing on the minutes with BG > 6.5.
                && (hypoPrediction1Mmol(glucoseStatus.glucose, iobData.iob, glucoseStatus.shortAvgDelta, mealData.mealCOB) ?: 0.0) >= 6.2
            ) {
                startTempTargetIfNeededAt(4.2 * 18.0, 2)?.let { createdAt ->
                    preferences.put(LongNonKey.LastHiBrkTwilightTtAt, createdAt)
                    markRun("HiBrkTwilight")
                    sendSms("HiBrkTwilight: TT 4.2mmol@2min, g=${convert_bg(glucoseStatus.glucose)} iobChange5=${round(iobChange5, 2)}", noteTag = true)
                    addCarePortalNote("HiBrkTwilight", smsText = lastSmsText)
                    aapsLogger.debug(LTag.APS, "HiBrkTwilight: TT 4.2mmol@2min requested; ratio and ppWeight unchanged")
                }
            }
        }

        // Code replacement for the native StuckRisingSlowly screenshot. Own five-minute throttle;
        // preserves the shared delta bands and bolus-age OR carb-age condition. No boost/profile action.
        // 2026-09-21: window 08:00-01:00 (wraps midnight), BG floor 6.5-9.0. LoReb last-30-min
        // stamp dropped — LoReb off never refreshes it, so that gate could not be left in place.
        // 2026-10-01, per explicit request (after a real near-miss on 30 Sep/1 Oct): the "recent activity" signal no longer
        // GATES this block, it only picks which delta test applies. 2026-10-06, per explicit request: that signal is now the
        // meal-event age (slowRiseWideBandsApply), not a delayed-bolus lookup. 40-59 min after a meal event the wider
        // 0.15-0.35mmol bands are accepted as well as the gentle test (all three deltas positive but under 0.15mmol);
        // from 60 min on only the gentle test applies. IOB floor 1.0U (was 1.2U, 2026-10-06).
        // 2026-12-17, per explicit request: not in the 15 minutes after a shower (afterShower). The shower cap in
        // DetermineBasalAutoISF only limits the SMB size; it does not stop this block lowering the target on a false rise.
        if (readyToRun("StuckRisingSlowly", 5) && isTimeBetween(8, 0, 1, 0)
            && activeTtMgdl() == null && steroidsOffGate() && !afterShower(SHOWER_BLOCK_MINUTES)
        ) {
            val mirroredSteps = if (useLiveStepsOnVirtual()) liveStepsMirror.at(dateUtil.now()) else null
            val steps60 = if (useLiveStepsOnVirtual()) mirroredSteps?.steps(60) else recentSteps60Minutes
            val steps180 = if (useLiveStepsOnVirtual()) mirroredSteps?.steps(180) else recentSteps180Minutes
            val mealAge = minutesSinceLastMealEvent()
            val wideBands = slowRiseWideBandsApply(mealAge)
            if (slowRiseCriteriaMet(
                    glucoseStatus.glucose, glucoseStatus.delta, glucoseStatus.shortAvgDelta,
                    glucoseStatus.longAvgDelta, mealData.mealCOB, totalIobAt(dateUtil.now()),
                    steps60, steps180, mealAge, mealAge,   // same meal-event age for both arguments (2026-10-04)
                    gentleDeltasOnly = !wideBands
                ) && reArmAllowed("StuckRisingSlowly")   // 2026-11-28: at most 3 TTs per 30 min
                && startTempTargetIfNeeded(4.2 * 18.0, 5)
            ) {
                markRun("StuckRisingSlowly")
                noteReArm("StuckRisingSlowly")
                // 2026-10-03, per explicit request ("too gentle"): from 20:00 this also steps the SMB delivery ratio up
                // by 0.15 (0.10 -> 0.25) instead of only lowering the target. 3 Oct 22:36-23:16 Live: Req 0.6-1.2U but
                // ratio 0.10 gave 0.05U SMBs. The 5-min 4.2mmol TT just created holds the boost; the DelOff block
                // restores the baseline the moment that TT ends, and this re-arms every 5 min while the slow-rise
                // criteria still hold (same pattern as StuckHighRescue's ratio branch).
                if (isTimeBetween(20, 0, 6, 0)) {
                    // 2026-10-08, per explicit request: step reduced 0.15 -> 0.08.
                    val boosted = (smb_delivery_ratio + 0.08).coerceAtMost(smb_delivery_ratio_max)
                    if (!fuzzyEquals(smb_delivery_ratio, boosted)) {
                        setSmbDeliveryRatio(boosted)
                        smbBoostHoldUntilMs = dateUtil.now() + 6 * 60_000L
                    }
                }
                // 2026-12-17, per explicit request: this block made a TT but wrote no care portal note, so the 4.2 TTs
                // had nothing against them on the graph. Now tagged "SRSl", like the other blocks.
                // 2026-12-17, per explicit request: the running profile also goes to 130% for 5 minutes, the same pairing
                // RecentPod already uses with its own 4.2 target. The profile does not change, only the percent, and the
                // switch ends by itself.
                // 2026-12-21, per explicit request: the 130% is only an overlay, so when its five minutes end the standing
                // profile comes back. On 21 December that was a 50% nothing had taken off, giving 130/50/130/50 all evening
                // while PP50.Off waited on its overnight deltas. This block cannot fire unless HP1 is 6.2 or more with the
                // raw deltas positive, which tests hypo risk harder than that overnight block does, so the reduction is
                // lifted first and the overlay then ends at 100% instead of 50%.
                //
                // Before startProfilePercentFor, which overwrites the role key applyCurrentProfileAt100 reads. The state
                // goes with it, or Set50 would simply put the 50% back. set50Standard = true hands the Standard-or-Low
                // choice to the 27 November rule: Standard from 06:00 to 22:00, the Low role overnight with the mark kept
                // so the first daytime restore brings Standard back.
                // 2026-12-25, per explicit request: nothing here may write over a profile switch another rule made in this same
                // cycle. isProfileChangePending() is true while the effective profile has not caught up with the newest switch,
                // and reductionStillRuns() counts that as a reduction, so the lift ran and put the stashed reduction role back:
                // 25 Dec Live 08:38:19, where BsUpAM switched to Profile110 (Standard tier A) and this block wrote Profile70 over
                // it in the same second, from a 130% that had already ended at 08:37:33. The loop then sat on the Low family until
                // 09:31. The pending switch is the newer intent, and this block re-arms every 5 minutes, so it waits a cycle. The
                // 4.2 target above still stands; only the profile write waits.
                val switchPending = profileFunction.isProfileChangePending()
                if (switchPending) {
                    aapsLogger.debug(LTag.APS, "StuckRisingSlowly: a profile switch is pending - no profile write this cycle")
                } else {
                    if (reductionStillRuns()) {
                        applyCurrentProfileAt100("SRSl", set50Standard = true)
                        setAutomationState("LowBG", "NO50rec")
                    }
                    startProfilePercentFor(SLOW_RISE_PERCENT, SLOW_RISE_PERCENT_MINUTES, automation = "StuckRisingSlowly")
                }
                sendSms("StuckRisingSlowly Acce${if (!wideBands) " (gentle)" else ""}", noteTag = true)
                addCarePortalNote("SRSl", smsText = lastSmsText)
                if (!switchPending) addCarePortalNote("SR130")
                aapsLogger.debug(LTag.APS, "StuckRisingSlowly: requested TT 4.2mmol@5min, S60=$steps60 S180=$steps180 wideBands=$wideBands")
            }
        }

        // --- EarlyDawnSlowRise: added 2026-09-18 at explicit request. Real 04:30-08:00 device data
        // showed a genuine early climb (~04:15-05:20, 5.3->7.4mmol) followed by an oscillating 6-8mmol
        // plateau (06:00-08:00) getting almost no correction (Req/SMB near 0 the whole window) because
        // HighDaytimeBrake's own mid band doesn't open until 08:30 -- that start was deliberately
        // pulled there on 7 Sep 2026 after a 06:14 fire once stacked IOB into a later low (see
        // HighDaytimeBrake's own doc comment above), so widening it back was rejected in favor of this
        // separate, narrower trigger instead.
        //
        // Entry requires delta/shortAvgDelta/longAvgDelta ALL positive and small (0-0.15mmol)
        // simultaneously -- deliberately narrower than "just high and flat": longAvgDelta's own
        // ~40-45min lookback (standard OpenAPS convention) is what actually enforces "sustained", not
        // a literal 30-min scan, and the later oscillating plateau flips delta's sign too often to
        // hold all three positive at once for long, so this should only catch the genuine early climb,
        // not the later back-and-forth.
        //
        // 2026-09-21: weakened. TT 4.4mmol@30min only -- no SMBdel change, no TierC/profile switch.
        // Still no dura/HP/UKF/IOB-change gates. Yields if a TT is already active (so HiBrkTwilight's
        // 4.4@2min in 04:00-07:00 is not stacked in the same cycle).
        //
        // 2026-12-17, per explicit request: BG floor 6.5 -> 6.0 mmol. On 5 of the 8 mornings to 17 Dec the gates opened
        // almost never (0, 0, 0, 1, 2 runs): BG sat in the 6.0-6.5 band, exactly where the old floor shut it out.
        //
        // 2026-09-24, per explicit request: (1) BG floor 7.0 -> 6.5 mmol -- 24 Sep 04:30-06:47 BG plateaued 6.4-6.6
        // (max 6.6) so the 7.0 floor could never open although the three-delta test was met on slow-rise minutes;
        // at 6.5 it first qualifies at 06:35 that morning. (2) TT 30 min -> 5 min and throttle 30 -> 5 min: the TT is
        // re-armed only while the slow-rise test still holds and ends within ~5 min of the rise stopping (a 30-min TT
        // also blocked HiBrkTwilight's 4.2 for the whole 30 min, since that needs no active TT).
        run {
            // 2026-12-17, per explicit request: not in the 15 minutes after a shower (afterShower). Shower12's own window
            // (05:00-10:00) sits inside this one, and the 6.0 floor of the same day made this block reach the 6.0-6.5 band
            // where a steam-driven false rise sits.
            if (readyToRun("EarlyDawnSlowRise", 5) && isTimeBetween(4, 30, 8, 0)
                && activeTtMgdl() == null && !afterShower(SHOWER_BLOCK_MINUTES)
            ) {
                val g = glucoseStatus.glucose
                val d = glucoseStatus.delta
                val sd = glucoseStatus.shortAvgDelta
                val ld = glucoseStatus.longAvgDelta
                val slowSustainedRise = d > 0.0 && d < 2.7 /* < 0.15 mmol */ &&
                    sd > 0.0 && sd < 2.7 &&
                    ld > 0.0 && ld < 2.7
                // 2026-11-28: at most 3 TTs per 30 min and none at IOB 0.9 U or more (see reArmAllowed)
                if (g > 108.1 /* 6.0 mmol */ && slowSustainedRise &&
                    reArmAllowed("EarlyDawnSlowRise", totalIobAt(dateUtil.now()), 0.9)
                ) {
                    val ttSet = startTempTargetIfNeeded(4.4 * 18.0, 5)
                    noteReArm("EarlyDawnSlowRise")
                    sendSms("EarlyDawnSlowRise: TT 4.4mmol@5min, g=${convert_bg(g)}", noteTag = true)
                    addCarePortalNote(if (ttSet) "EDSR" else "EDSR-noTT", smsText = lastSmsText)
                    markRun("EarlyDawnSlowRise")
                }
            }
        }

        // --- MorningRoleSwapHigh / MorningRoleSwapNormal: added 2026-08-30 at explicit request, converted
        // to a STEPPED ladder the same day per explicit follow-up spec. Both re-pick which real profile
        // fills the Standard/Low roles (StringKey.ApsAutoIsfStandardProfileName/ApsAutoIsfLowProfileName --
        // the same preferences List1's own "Re-pick coded profiles" action writes), restricted to
        // 03:00-07:00. Per explicit request: switches the ACTIVE running profile immediately too if it
        // currently matches whichever role just got repointed (matching how the manual re-pick action
        // behaves); the new role assignment itself is a standing change, NOT reverted at 07:00 -- stays in
        // effect until something else re-picks it. Own readyToRun/markRun throttle (240 min) -- combined
        // with the 4-hour 03:00-07:00 window, this means at most ONE step per morning, not a same-morning
        // multi-step escalation.
        //
        // Ladders (mildest -> most escalated), spec'd 2026-08-30, lock-step 2026-09-02:
        //   Standard: [Standard100, Standard105, Standard110] -- Standard100 IS the floor rung.
        //   Low:      [Low70, Low80, Low90] -- Low70 is the matching floor. Base "Low" (the live role
        //             preference) is not a rung; it is what this block WRITES after resolving a rung
        //             to a true local profile name.
        // High/Normal still fire both roles in the same cycle. They share one letter: the running
        // role's A/B/C (sourceRoleRung) then High +1 / Normal -1, so both Currents always land on
        // the same pair -- A+A, B+B, or C+C. An off-ladder partner (e.g. LowCurrent=Steroid100)
        // is ignored instead of being treated as TierA, which used to pull Standard C down to B.
        // Both off + High enters the floor; both off + Normal is a no-op. Ceiling + High / floor
        // + Normal re-writes the same pair.
        // 2026-09-03: when the live roles actually change band, also nudge
        // ApsAutoIsfSmbDeliveryBaseline (±0.01) and ApsAutoIsfMildBoostRatio (±0.25) via
        // applyRoleTierDeliveryNudge — TierA ↔ (TierB|TierC) once, never stacked on B↔C.
        // Same nudge is applied inside resetStandardAndLowTiersToA (HypoRevert / TierARst).
        //
        // Each rung is resolved via resolveTieredProfileName() (added 2026-08-30 alongside the
        // Standard105/110, Low70/80/90 tier preferences) -- a rung silently falls back to its own base
        // role's CURRENT profile until you explicitly re-pick a distinct one for it via the extended
        // "Select coded profiles" popup, so stepping through unconfigured rungs stays a safe no-op.
        run {
            if (isTimeBetween(3, 0, 7, 0) && steroidsOffGate() && readyToRun("MorningRoleSwap", 240)) {
                // Morning role review uses HP (not HP2); retain the existing prediction thresholds.
                val hp = hypoPrediction1Mmol(glucoseStatus.glucose, iobData.iob, glucoseStatus.shortAvgDelta, mealData.mealCOB)
                val highMatch = hp != null && hp > 6.0 &&
                    checkAutomationState("MJ", "NOMJremains") &&
                    allRecentBgInRange(8, minMgdl = 90.0 /* 5.0 mmol */, maxMgdl = null)
                val normalMatch = hp != null && hp < 5.0 &&
                    !checkAutomationState("MJ", "NOMJremains") &&
                    allRecentBgInRange(8, minMgdl = 81.1 /* 4.5 mmol */, maxMgdl = 126.1 /* 7.0 mmol */)
                // Standard100 (the stable canonical anchor -- see its own doc comment in StringKey.kt),
                // not the mutable ApsAutoIsfStandardProfileName, is the ladder's floor rung: the ladder
                // itself needs a fixed identity for "rung 0" that doesn't move just because the active
                // role has been escalated. Ladders live in standardRoleLadder / lowRoleLadder.
                val stepUp = highMatch // false for normalMatch (stepping down); meaningless if neither matched
                val previousLow = preferences.get(StringKey.ApsAutoIsfLowProfileName)
                val previousStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
                val source = sourceRoleRung(previousStandard, previousLow)
                val newIndex = when {
                    !(highMatch || normalMatch) -> -1
                    source < 0 -> if (stepUp) 0 else -1
                    else -> ladderStepIndex(source, standardRoleLadder.size, stepUp)
                }
                val tag = if (highMatch) "RolesHi" else "RolesNorm"
                if (newIndex >= 0 && applySharedRoleRung(newIndex, "MorningRoleSwap $tag HP=${round(hp!!, 1)}")) {
                    val nowLow = preferences.get(StringKey.ApsAutoIsfLowProfileName)
                    val nowStandard = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
                    if (previousLow != nowLow || previousStandard != nowStandard) {
                        val streak = preferences.get(IntKey.ApsAutoIsfMorningRoleSwapChangeStreak) + 1
                        preferences.put(IntKey.ApsAutoIsfMorningRoleSwapChangeStreak, streak)
                    }
                    addCarePortalNote(tag)
                    markRun("MorningRoleSwap")
                }
            }
        }

        // --- NightLowFloor90: 2026-12-13, per explicit request. 00:00-06:00, Dev positive: Low tier A or B is lifted to
        // Low tier C (Profile90). 2026-12-14, per explicit request: one timed switch up to 06:00 (was a new 30-min switch every
        // half hour), ended early by nightFloorShouldEnd. While it runs, the tier rules see the Low profile it replaced (see
        // nightFloorRoleName). See nightLowFloorMinutes for every gate. MJ (switchProfileIfNeeded), a Steroid profile and the
        // hypo-alarm revert condition keep it off.
        run {
            val cal = AppTimeZone.calendar()
            val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            val now = dateUtil.now()
            val running = profileFunction.getOriginalProfileName().trim()
            val dev = determineBasalAutoISF.lastDeviationMgdl
            val target = preferences.get(lowRoleLadder[NIGHT_LOW_FLOOR_RUNG]).trim()
            val floorFrom = preferences.get(StringKey.ApsAutoIsfNightFloorFrom).trim()
            val floorUntil = preferences.get(LongKey.ApsAutoIsfNightFloorUntil)
            if (nightFloorRoleName(running, target, floorFrom, floorUntil, now) != running) {
                val minutesRunning = lastRunTimestamps["NightLowFloor90"]?.let { (now - it) / 60_000L } ?: Long.MAX_VALUE
                if (nightFloorShouldEnd(minutesRunning, dev, glucoseStatus.glucose, hypoRoleRevertConditionActive()) &&
                    switchProfileIfNeeded(floorFrom, 0, automation = "AutoISF NightLowFloor90 off")
                ) {
                    clearNightFloor()
                    aapsLogger.info(LTag.APS, "NightLowFloor90 off: $running -> $floorFrom, Dev $dev, BG ${glucoseStatus.glucose}")
                    addCarePortalNote("NLo90Off")
                }
            } else {
                // Kept while another timed switch (HnAM) runs on top of the floor, see nightFloorRecordExpired
                if (nightFloorRecordExpired(floorFrom, floorUntil, now)) clearNightFloor()
                val minutes = nightLowFloorMinutes(
                    minuteOfDay, dev, ladderIndexOf(running, lowRoleLadder),
                    plainPermanent100 = !reductionStillRuns(),
                    noRecentLow = allRecentBgInRange(1, minMgdl = 81.1 /* 4.5 mmol */, maxMgdl = null),
                )
                if (minutes != null && target.isNotBlank() && target != running && readyToRun("NightLowFloor90", 25) &&
                    !steroidManaged() && !hypoRoleRevertConditionActive()
                ) {
                    // Saved before the switch, so the role update that the new profile triggers already sees it.
                    preferences.put(StringKey.ApsAutoIsfNightFloorFrom, running)
                    preferences.put(LongKey.ApsAutoIsfNightFloorUntil, now + minutes * 60_000L)
                    if (switchProfileIfNeeded(target, minutes, automation = "AutoISF NightLowFloor90")) {
                        aapsLogger.info(LTag.APS, "NightLowFloor90: $running -> $target for $minutes min, Dev $dev")
                        addCarePortalNote("NLo90")
                        markRun("NightLowFloor90")
                    } else clearNightFloor()
                }
            }
        }

        // --- ProfileBatchAuto: 2026-09-14. Toggle1 enables one-step Low/StandardTier A/B/C moves
        // while keeping Steroids Off. Toggle2 holds/reverts to StandardTierA+LowTierA and blocks
        // steps. Toggle3 holds/reverts to StandardTierC+LowTierC and blocks steps. Toggle2 and
        // Toggle3 are mutually exclusive. Never walks SteroidTier A–F.
        run {
            val g = glucoseStatus.glucose
            if (g > 216.2 /* 12.0 mmol */) {
                if (preferences.get(LongKey.ApsAutoIsfBatchBgl12SinceTs) == 0L)
                    preferences.put(LongKey.ApsAutoIsfBatchBgl12SinceTs, dateUtil.now())
            } else {
                preferences.put(LongKey.ApsAutoIsfBatchBgl12SinceTs, 0L)
            }
            val ukfG = ukfRawMetrics().glucose
            if (ukfG != null && ukfG > 252.2 /* 14.0 mmol */) {
                if (preferences.get(LongKey.ApsAutoIsfBatchUkf14SinceTs) == 0L)
                    preferences.put(LongKey.ApsAutoIsfBatchUkf14SinceTs, dateUtil.now())
            } else {
                preferences.put(LongKey.ApsAutoIsfBatchUkf14SinceTs, 0L)
            }

            val holdA = preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled)
            val holdC = preferences.get(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled)
            if (holdA && holdC) {
                aapsLogger.warn(LTag.APS, "ProfileBatch Toggle2 and Toggle3 both on — holding neither until one is off")
                return@run
            }
            if (holdA) {
                revertProfileBatchToBasic("Toggle2 hold")
                return@run
            }
            if (holdC) {
                revertProfileBatchToTierC("Toggle3 hold")
                return@run
            }
            if (!preferences.get(BooleanKey.ApsAutoIsfProfileBatchAutoEnabled)) return@run

            val bgl12For2h = preferences.get(LongKey.ApsAutoIsfBatchBgl12SinceTs).let {
                it != 0L && dateUtil.now() - it >= T.hours(2).msecs()
            }
            val ukf14For2h = preferences.get(LongKey.ApsAutoIsfBatchUkf14SinceTs).let {
                it != 0L && dateUtil.now() - it >= T.hours(2).msecs()
            }
            val exceptionalRise = !readyToRun("PoorResponseRescueStage2", 5)
            val wantUp = exceptionalRise || bgl12For2h || ukf14For2h
            val gentleHypo = !readyToRun("GentleHypoRisk", 5) && !hypoDropBlockedAt(dateUtil.now())
            val secondMorningSwap = preferences.get(IntKey.ApsAutoIsfMorningRoleSwapChangeStreak) >= 2
            val wantDown = gentleHypo || secondMorningSwap
            when {
                wantDown -> {
                    stepProfileBatch(up = false, why = if (gentleHypo) "GentleHypoRisk" else "MorningRoleSwap x2")
                    if (secondMorningSwap) preferences.put(IntKey.ApsAutoIsfMorningRoleSwapChangeStreak, 0)
                }
                wantUp -> stepProfileBatch(
                    up = true,
                    why = when {
                        exceptionalRise -> "PRR2 no-decel"
                        bgl12For2h -> "BGL>12 2h"
                        else -> "ukfRaw>14 2h"
                    }
                )
            }
        }

        // --- AlarmHypoRoleRevert: added 2026-08-30 at explicit request. A hypo alarm (AlarmHypo1/2, shared
        // "AlarmHypo"="AlarmRecent" state) happening WHILE the MJ cycle is still active (state != NOMJremains)
        // is a worse combination than either alone -- any Standard/Low escalation MorningRoleSwapHigh put in
        // place should be undone immediately, not wait for the next 03:00-07:00/240min cycle. Unlike
        // MorningRoleSwapNormal's one-rung-at-a-time step, this is a hard reset straight to the mildest
        // known tier on each ladder (Low70, Standard100) -- a hypo alarm during an active MJ cycle warrants
        // full de-escalation, not a gradual one. No time-of-day restriction and no Steroids gate, unlike
        // MorningRoleSwap -- a hypo is a hypo regardless of time or steroid state. Only acts (and only
        // throttles/notifies) when a role is actually not already at its target, so this doesn't spam a
        // note every cycle while the alarm state persists.
        //
        // 2026-10-07, per explicit request: (1) an AlarmRecent flag whose alarm time is missing, over 24 hours old, or inside
        // 01:00-07:00 is cleared here (it used to stay set until Not50Recently cleared it, which never happens once LowBG is
        // already reset); (2) the revert acts once per alarm time, so tier choices made afterwards stay until a newer alarm.
        run {
            val alarmAt = preferences.get(LongKey.ApsAutoIsfLastAlarmHypoAt)
            if (checkAutomationState("AlarmHypo", "AlarmRecent") &&
                (alarmAt <= 0L || dateUtil.now() - alarmAt > T.hours(24).msecs() || (!deferAlarmHypoState() && inHypoIgnoreWindowAt(alarmAt)))
            ) {
                setAutomationState("AlarmHypo", "NoAlarmRecent")
                aapsLogger.debug(LTag.APS, "AlarmRecent cleared: alarm time $alarmAt missing, over 24 hours old, or inside 01:00-07:00")
            }
            if (hypoRoleRevertConditionActive() && alarmAt > preferences.get(LongKey.ApsAutoIsfAlarmRevertHandledAt)) {
                resetStandardAndLowTiersToA(
                    reason = "AlarmHypoRoleRevert (hypo alarm during active MJ)",
                    note = "HypoRevert",
                    throttleKey = "AlarmHypoRoleRevert",
                    throttleMinutes = 1
                )
                preferences.put(LongKey.ApsAutoIsfAlarmRevertHandledAt, alarmAt)
            }
        }

        // --- LowBgTierAReset: 2026-09-02. Lookback (not live latch): if in the last 12 hours there
        // was a continuous stretch of >10 min with loop BGL < 4.0 OR UKF1 BGL < 4.0, and during that
        // stretch no StepsCount sample had steps60 > 1000, hard-reset both ladders to TierA.
        // Fires even after BG has recovered; no-op if already on A. Scan throttled to 5 min (episode
        // stays visible for up to 12h); action throttle stays 30 min inside resetStandardAndLowTiersToA.
        run {
            if (!readyToRun("LowBgTierAResetScan", 5)) return@run
            markRun("LowBgTierAResetScan")
            val now = dateUtil.now()
            // 2026-11-28, per explicit request: a 3 hour lookback (was 12). With 12 hours one morning low kept resetting the roles to
            // Tier A every 30 min into the evening, undoing a Tier B Standard from SetRole 87 s later (Live 28 Nov 16:44 -> 16:45).
            val from = now - T.hours(3).msecs()
            val below4 = 72.1 /* 4.0 mmol */
            val steps = if (useLiveStepsOnVirtual()) emptyList() else persistenceLayer.getStepsCountFromTimeToTime(from, now)
            val loopSeries = persistenceLayer.getBgReadingsDataFromTimeToTime(from, now, ascending = true)
                .map { it.timestamp to it.value }
            // UKF1 is still smoothed over 12 hours (the filter needs that history to settle); only its last 3 hours count
            val ukf1Series = ukf1RecentHistory(12 * 60L).asReversed().filter { it.first >= from }
            val loopHit = sustainedLowEpisodeWithoutHighSteps(loopSeries, steps, sustainedMinutes = 10, maxMgdl = below4, maxSteps60 = 1000, ignoreAt = { inHypoIgnoreWindowAt(it) })
            val ukf1Hit = sustainedLowEpisodeWithoutHighSteps(ukf1Series, steps, sustainedMinutes = 10, maxMgdl = below4, maxSteps60 = 1000, ignoreAt = { inHypoIgnoreWindowAt(it) })
            // 2026-12-25, per explicit request: from 09:00 to 22:00 only the loop glucose may act. On 25 December the loop glucose
            // never went under 4.5 all morning, while UKF1 was below 4.0 from 07:15 to 07:27 (12 min, bottom 3.54), and the reset at
            // 09:34:46 took a manually chosen tier C off 107 seconds after it was set. UKF1 still counts outside those hours, where a
            // smoothed low is the better guard. The window is tested against the time of the reset, not the time of the low, so an
            // overnight UKF1 dip cannot reach into the day either. A true low later still resets the tier, as it should.
            val ukf1Counts = !isTimeBetween(9, 0, 22, 0)
            if (loopHit || (ukf1Hit && ukf1Counts)) {
                val via = when {
                    loopHit && ukf1Hit && ukf1Counts -> "loop+UKF1"
                    loopHit -> "loop"
                    else -> "UKF1"
                }
                resetStandardAndLowTiersToA(
                    reason = "LowBgTierAReset (<4.0mmol >10min in 3h, steps60<=1000 during low, via $via)",
                    note = "TierARst",
                    throttleKey = "LowBgTierAReset",
                    throttleMinutes = 30
                )
            }
        }

        if (readyToRun("EveningTH", 5)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            // getOriginalProfileName() -- see sourceRoleRung()'s 2026-09-14 doc comment.
            val onCurrentProfileEither = profileFunction.getOriginalProfileName() == preferences.get(StringKey.ApsAutoIsfLowProfileName) || profileFunction.getOriginalProfileName() == preferences.get(StringKey.ApsAutoIsfStandardProfileName)
            // TWO FIXES, both from the careportal trail on the night of 7->8 Aug 2026, which showed "Eve"
            // firing every 5-6 min from 23:08 to 00:18 and alternating with "NtCap" from midnight:
            //
            // 1) SELF-LATCH RESTORED. evB1 latched on "iobThresholdPercent < 50" back when this block set
            //    iobTH to 50 -- after firing, 50 < 50 was false and it stopped. Changing the action to 45
            //    (as a backstop) silently broke that: 45 < 45 is false but 45 < 50 is TRUE, so the block
            //    re-armed itself on its own output and re-fired every cycle for the rest of its window.
            //    The latch value must track whatever this block actually writes -- they are now both 45.
            //
            // 2) WINDOWS END AT MIDNIGHT (were 20:00-01:00 / 22:00-05:00). Even with the latch fixed, this
            //    overlapped NightIobCeiling (00:00-06:00, sets iobTH 18): NtCap would write 18, evB1 would
            //    then see 18 < 45 and write 45 straight back, NtCap would write 18 again, and so on every
            //    ~6 min. That was the observed Eve/NtCap alternation, and it is why iobTH still read 5.13
            //    at 00:20 instead of the intended 1.71. It resolved by itself at 01:00 only because evB1's
            //    old window happened to end there. Confining the evening blocks to before midnight gives
            //    NightIobCeiling sole ownership of 00:00-06:00.
            val evB1 = isTimeBetween(20, 0, 0, 0) && g <= 135.1 /* 7.5 mmol */ && iobThresholdPercent < 45
                && mealData.mealCOB <= 0.0 && d <= 3.6 /* 0.2 mmol */ && activeTtMgdl() == null
                && lastBolusMin >= 90 && !checkAutomationState("MJ", "MJ active")
            val evB2 = iobThresholdPercent >= 51 && g <= 135.1 /* 7.5 mmol */ && mealData.mealCOB <= 0.0
                && isTimeBetween(20, 0, 0, 0) && activeTtMgdl() == null && d <= -1.8 /* -0.1 mmol */
                && onCurrentProfileEither && lastBolusMin >= 90 && profile_percentage == 100
                && !checkAutomationState("MJ", "MJ active")
            val evB3 = isTimeBetween(22, 0, 0, 0) && g >= 122.5 /* 6.8 mmol */ && d >= 1.8 /* 0.1 mmol */
                && onCurrentProfileEither && lastBolusMin >= 90 && profile_percentage == 100
                && iobThresholdPercent >= 51 && checkAutomationState("MJ", "MJ active")
            if (evB1 || evB2 || evB3) {
                setBgAccelIsfWeight(0.45)
                // 50 -> 45 as a secondary backstop only (~4.28U at max_iob 9.5, vs 4.75 at 50). NOT the
                // primary fix for the 27 Jul 2026 evening stacking episode: this block's own BG gates
                // (evB1/evB2 need <=7.5mmol, evB3 needs 22:00+) meant it could not fire during that burst
                // at BG 10.7-11.3 anyway, so the lower value only takes effect in the low-side evening
                // cases where this automation already ran. The stacking itself is addressed by the
                // escalating anti-stack trim in DetermineBasalAutoISF.kt.
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 45)
                // Profile switch now HP2-GATED rather than unconditional. Parking on the low/MJ-night
                // profile from 20:00 was suppressing overnight corrections: the low profile's weaker
                // basal/ISF persists all night once switched, and BasalUp (the only switch back to
                // Standard) is gated from 07:00, so there was no automated route off it before morning.
                // Gating on a genuinely predicted low keeps the hypo protection this switch exists for
                // while stopping it parking there on quiet nights. Fails CLOSED (no switch) when HP2 is
                // unavailable -- opposite of OffHighProf's fail-open, and deliberately so: this switch is
                // permanent (duration 0) with no automatic revert before 07:00, so the cost of switching
                // when it wasn't warranted is much higher than skipping one evening adjustment.
                val hpEve = hypoPrediction2Mmol(g, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, iobData.iob, mealData.mealCOB, bgAcce)
                // 22:00-06:00 makes this switch UNCONDITIONAL; outside those hours the HP2 < 5.0 gate still
                // applies. Same added condition on MJrec, NightAcce and OffHighProf. Reason: HP2 contains
                // IOB ((BGL - IOB) + ...), so it only falls below a threshold once insulin is already on
                // board -- it confirms an overdose rather than anticipating one. Verified against the
                // 6->7 Aug 2026 night: HP2 was 7.1 at 23:09 and 6.9 at 01:06, crossing 6.5 only ~4 minutes
                // into each SMB burst, by which point most of the dose had gone. Gating a PREVENTIVE
                // action on a REACTIVE measure cannot work, so overnight it is dropped entirely.
                // The Logs1 export confirmed the profile in force at 23:08 and 02:33 was ProfileReal (the
                // stronger one) through both bursts -- the weak profile has to be in place BEFORE a burst
                // starts, which is what an unconditional overnight switch achieves. Window starts at 22:00
                // rather than midnight because the first burst began at 23:10.
                if (isTimeBetween(22, 0, 6, 0) || (hpEve != null && hpEve < 5.0)) switchToLowAtSharedTier()
                sendSms("EveningTH CurrProf 50_0.45 Acce HP2=${hpEve?.let { String.format("%.1f", it) } ?: "--"}", noteTag = true)
                addCarePortalNote("Eve", smsText = lastSmsText)
                markRun("EveningTH")
            }
        }

        // Code port of "TwilightTH15Acce0.50": drops iobTH to 15% and acce weight to 0.50 during a
        // quiet early morning (low steps, flat/falling BGL) while iobTH sits in the 17-39% band. No
        // live-pump gate: the original's Note field was empty.
        if (readyToRun("TwilightTH15Acce", 5)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val iobTH = iobThresholdPercent
            if (isTimeBetween(6, 0, 8, 0)
                && recentSteps60Minutes <= 10
                && g <= 117.1 /* 6.5 mmol */
                && activeTtMgdl() == null
                && iobTH > 16 && iobTH <= 39
                && steroidsOffGate()
                && d <= 0.0) {
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 15)
                setBgAccelIsfWeight(0.50)
                switchToLowAtSharedTier()
                sendSms("TwilightTH15Acce0.50", noteTag = true)
                addCarePortalNote("TWi", smsText = lastSmsText)
                markRun("TwilightTH15Acce")
            }
        }

        // Code port of "NightAcce_0.35TH22": overnight iobTH/acce reset to 22%/0.35 (plus a
        // settings-export backup, reusing exportSettingsFor) when iobTH sits outside the 22% band,
        // no carbs are active, and BGL is low. Write + latch raised 18→22 on 6 Sep 2026 to match
        // NightIobCeiling (NtCap). Latch MUST stay a ±1 band around whatever this writes -- leaving
        // (>=19 || <=17) after writing 22 would re-arm every 5 min (22 >= 19). No live-pump gate:
        // the original's Note field was empty.
        if (readyToRun("NightAcce", 5)) {
            val iobTH = iobThresholdPercent
            val acceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            if (isTimeBetween(1, 0, 6, 0)
                && (iobTH >= 23 || iobTH <= 21)
                && mealData.mealCOB <= 0.0
                && activeTtMgdl() == null
                && glucoseStatus.glucose <= 108.1 /* 6.0 mmol */
                && steroidsOffGate()
                && acceW >= 0.08) {
                setBgAccelIsfWeight(0.35)
                // Profile switch now HP2-GATED rather than unconditional -- same rationale and same
                // fail-closed choice as EveningTH/MJrec above. No self-latch concern here, unlike MJrec:
                // this block's own "(iobTH >= 23 || iobTH <= 21)" trigger already latches it (setting
                // iobTH to 22 below falsifies that condition), so it applies once and stops regardless of
                // whether the profile switch happened.
                val hpNight = hypoPrediction2Mmol(glucoseStatus.glucose, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, iobData.iob, mealData.mealCOB, bgAcce)
                if ((isTimeBetween(22, 0, 6, 0) || (hpNight != null && hpNight < 5.0)) && !rescueActive) switchToLowAtSharedTier()
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 22)
                restoreSmbDeliveryBaselineUnlessBoostThisCycle()   // overnight reset restores delivery baseline
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))   // restore ppWeight baseline
                exportSettingsFor("AutoExport")
                sendSms("NightAcce_0.35TH22 HP2=${hpNight?.let { String.format("%.1f", it) } ?: "--"}", noteTag = true)
                addCarePortalNote("Night", smsText = lastSmsText)
                markRun("NightAcce")
            }
        }

        // Code port of "SemiTwilightAcce_0.50TH16": drops acce weight to 0.50 and iobTH to 16% across
        // 3 morning branches. Branch 3's iobTH check was screenshotted as AND(>17, <=15) — impossible
        // as an AND (self-contradictory, always false). Per user confirmation the actual condition was
        // a single "iobTH percent = 16" equality check, misread off the screenshot as two separate
        // threshold rows. No live-pump gate: the original's Note field was empty.
        if (readyToRun("SemiTwilightAcce", 5)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val ld = glucoseStatus.longAvgDelta
            val iobTH = iobThresholdPercent
            val acceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            val stB1 = isTimeBetween(6, 0, 9, 0) && recentSteps180Minutes >= 10
                && activeTtMgdl() == null && iobTH <= 15 && steroidsOffGate()
            val stB2 = isTimeBetween(2, 0, 9, 0) && g >= 180.2 /* 10.0 mmol */ && acceW <= 0.025
                && activeTtMgdl() == null && steroidsOffGate()
            val stB3 = isTimeBetween(6, 0, 10, 30) && g >= 126.1 /* 7.0 mmol */
                && ld >= 0.0 && d >= 1.8 /* 0.1 mmol */ && sd >= 0.0
                && iobTH == 16 && iobTH < 40
                && steroidsOffGate()
            if (stB1 || stB2 || stB3) {
                setBgAccelIsfWeight(0.50)
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 16)
                restoreSmbDeliveryBaselineUnlessBoostThisCycle()   // morning recovery restores delivery baseline
                preferences.put(DoubleKey.ApsAutoIsfPpWeight, preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))   // restore ppWeight baseline
                sendSms("SemiTwilightAcce_0.50TH16", noteTag = true)
                addCarePortalNote("Semi", smsText = lastSmsText)
                markRun("SemiTwilightAcce")
            }
        }

        // Code port of "ConnectPod": alerts when the pump hasn't reported in >=20 min during the
        // day while the pod is still within its normal wear window. Mirrors TriggerPumpLastConnection
        // (activePump.lastDataTime). Live-pump-only: "last connection to pump" is meaningless on the
        // Virtual Pump.
        if (readyToRun("ConnectPod", 20) && activePlugin.activePump !is VirtualPump) {
            val lastConnectionMinAgo = (dateUtil.now() - activePlugin.activePump.lastDataTime) / 60_000
            val podH = hoursSinceCurrentPodChange()
            if (lastConnectionMinAgo >= 20
                && isTimeBetween(8, 0, 23, 0)
                && podH != null && podH <= 80.0) {
                sendSms("ConnectPod")
                sendSmsToNumbers("ConnectPod", StringKey.SmsConnectPodNumbers)
                markRun("ConnectPod")
            }
        }

        // "NoSmb" (2026-12-21, per explicit request): the loop asked for an automatic bolus and none has arrived.
        // On 21 December the automatic bolus gate held itself shut and the master gave no automatic bolus from 17:00
        // until it was restarted. Basal went on as normal, so nothing looked wrong from the glucose alone, and no
        // message said the gate was the reason. The gate now lets go of a state it has held too long, but the next
        // cause will be a different one, so this watches the symptom instead: a bolus asked for and not delivered.
        // lastAPSResult is the previous cycle's result here, which is what we want - it is the request that should
        // already have been delivered by now. Live-pump-only, as for ConnectPod: the Virtual Pump always takes it.
        // The text goes to the ConnectPod numbers as well (2026-12-21, per explicit request): the same people want to
        // know that the pump is not being reached and that a bolus the loop asked for never arrived.
        if (readyToRun("NoSmb", NO_SMB_MINUTES) && activePlugin.activePump !is VirtualPump) {
            val smbAsked = lastAPSResult?.smb ?: 0.0
            val smbMinAgo = minutesSinceLastSmb()
            if (smbAsked > 0.0 && (smbMinAgo == null || smbMinAgo >= NO_SMB_MINUTES)) {
                aapsLogger.warn(
                    LTag.APS,
                    "NoSmb: the loop asked for ${round(smbAsked, 2)}U and the last automatic bolus was " +
                        (smbMinAgo?.let { "$it min ago" } ?: "over 24 h ago")
                )
                // 2026-12-21, per explicit request: an urgent card above the overview as well. The SMS reaches the
                // ConnectPod numbers, which is not the phone in front of the person it is happening to, and this
                // fault is invisible otherwise: on 21 December the gate held twice and nothing on the screen said so.
                rxBus.send(EventNewNotification(NotificationUserMessage(rh.gs(R.string.no_smb_alert, NO_SMB_MINUTES), Notification.URGENT)))
                sendSms("NoSmb")
                sendSmsToNumbers("NoSmb", StringKey.SmsConnectPodNumbers)
                markRun("NoSmb")
            }
        }

        // Code port of "Bolus2": starts a brief 6.8mmol temp target after a bolus when BGL is
        // falling fast post-bolus (branch 1), or when carbs are up and MJ is active shortly after a
        // bolus (branch 2). Precondition: no TT active. No live-pump gate: the original's Note field
        // was the user's own uncertainty comment ("not sure if auto needed"), not a virtual-pump
        // restriction. SMS text kept literal ("BolusTTfor10mins") despite the action's actual 5 min
        // duration — that mismatch is in the source automation, not introduced here.
        // setAutomationState("Profile","Bolus") is an addition beyond the original screenshot's
        // action list, per user instruction: this TT shares the exact same 6.8mmol value as the
        // manually-set Activity TT, so without this marker ActivityProf50% could misread a brief
        // 5-minute post-bolus TT as an Activity session and trigger its 180-minute 50% profile drop.
        // Reuses the same Profile=Bolus state BolusGiven71_0.70 already sets for the same reason.
        // DISABLED 2026-09-06 at explicit request. BolusGiven71 still sets Profile=Bolus for the
        // Activity TT disambiguation; the clearer below still expires that marker after 15 min.
        val bolus2Enabled = false
        if (bolus2Enabled && readyToRun("Bolus2", 20) && activeTtMgdl() == null) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val iob = iobData.iob
            val cob = mealData.mealCOB
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            val b1 = lastBolusMin <= 5 && sd <= -3.6 /* -0.2 mmol */ && d <= -5.4 /* -0.3 mmol */
                && g <= 126.1 /* 7.0 mmol */ && iob >= 0.5 && cob >= 9.0
            val b2 = lastBolusMin <= 15 && checkAutomationState("MJ", "MJ active")
                && cob >= 4.0 && g <= 126.1 /* 7.0 mmol */
            if (b1 || b2) {
                startTempTargetIfNeeded(122.5 /* 6.8 mmol */, 5)
                sendSms("BolusTTfor10mins Acce", noteTag = true)
                addCarePortalNote("Bol2", smsText = lastSmsText)
                setAutomationState("Profile", "Bolus")
                markRun("Bolus2")
            }
        }

        // Standalone: clears Profile=Bolus (set by Bolus2/BolusGiven71 to disambiguate their own
        // brief post-bolus 6.8mmol TT from the manually-set Activity TT) once enough time has
        // passed since the last bolus. Without this, the marker would stick indefinitely and could
        // block a genuine future Activity TT from ever triggering ActivityProf50%. 15 min chosen to
        // safely exceed Bolus2's own duration under either reading of it (SMS text says "10mins",
        // coded action is 5 min — see the mismatch noted on Bolus2 above).
        if (checkAutomationState("Profile", "Bolus")) {
            val lastBolusMin = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            if (lastBolusMin > 15) {
                setAutomationState("Profile", "C100")
            }
        }

        // Code port of "AlarmHypo1 0.700.35": hypo alarm — 3 OR-branches (time-gated slow decline,
        // an unconditional emergency floor at 3.0mmol with no time gate, and a steps-driven
        // variant), drops acce weight to 0.10 and sets LowBG=50recent. (Used to also set
        // BGLstate=BGLlastLOW; removed 2026-08-22 as a dead write -- BGLstate was a one-way latch
        // never cleared anywhere, so it carried no information, and nothing read it any more.)
        if (readyToRun("AlarmHypo1", 15)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val acceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            val ukfRaw = ukfRawMetrics()
            val (ukfG, ukfD1, ukfD5) = ukfRaw
            val hp = hypoPrediction2Mmol(g, sd, glucoseStatus.longAvgDelta, iobData.iob, mealData.mealCOB, bgAcce, ukfRaw)
            val hp1 = hypoPrediction1Mmol(g, iobData.iob, sd, mealData.mealCOB)
            // ah1b1's 07:30-23:30 gate REMOVED so this branch also covers the small hours. It exists to
            // catch a slow decline into hypo, and that is no less real at 04:00 -- on 6->7 Aug 2026 BGL sat
            // at 3.5 from 04:00-05:30 and this block could not fire at all, because ah1b1 was outside its
            // window and ah1b2's emergency floor is 3.0. The point of running it overnight is less the
            // alert than the LowBG=50recent write below, which arms the recent-low rebound guard in
            // DetermineBasalAutoISF.kt -- without it that guard is unreachable after any overnight low.
            // acce is also dropped to 0.10, which is protective in its own right.
            //
            // Alerting is suppressed during quiet hours instead (see alarmHypoQuiet below) -- the block is
            // enacted, but silently, so it cannot wake you. The graph annotation still lands so the event
            // is visible in the morning.
            val alarmHypoQuiet = isTimeBetween(22, 0, 7, 30)
            val ah1b1 = d < -0.36 /* -0.02 mmol */ && sd < -0.36
                && g < 77.5 /* 4.3 mmol */ && acceW <= 0.08
            val ah1b2 = g < 54.0 /* 3.0 mmol */
            val ah1b3 = isTimeBetween(7, 0, 23, 0) && d <= -0.9 /* -0.05 mmol */
                && recentSteps60Minutes >= 102 && g < 77.5 /* 4.3 mmol */ && acceW <= 0.08
            // 3.8 -> 3.4 (tightened), AND'd with HP1 <= 3.8 as a second, differently-weighted predictor
            // that must also agree -- HP1 uses raw Libre delta5 (not UKF) and treats COB as always
            // protective (no gating), so requiring both narrows this branch to cases where the two
            // formulas' disagreements (COB handling, delta source, delta weight) don't matter.
            //
            // Added 2026-08-29: gated on no bolus/carb entry in the last 20 minutes. hp/hp1 both read
            // current delta/IOB/COB -- a just-given bolus or carb entry dominates those signals for a
            // few minutes afterward, which can make the predictors read as a steep incoming low even
            // while raw g is still comfortably high (e.g. g~6.5mmol at trigger, per a real report).
            // ah1b1/b2/b3 are untouched -- they already gate on g itself, so a fresh dose/meal can't
            // spoof them the same way.
            val ah1b4RecentBolusOrCarbs = (minutesSinceLastMealEvent() ?: Int.MAX_VALUE) < 20
            val ah1b4 = hp != null && hp <= 3.4 && hp1 != null && hp1 <= 3.8 && acceW <= 0.08 && !ah1b4RecentBolusOrCarbs
            if ((ah1b1 || ah1b2 || ah1b3 || ah1b4) && (ah1b2 || readyToRun("AlarmHypoAny", 15))) {
                setBgAccelIsfWeight(0.10)
                val ah1SmsText = "AlarmHypo: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)}" +
                    " UKFrawG=${ukfG?.let { String.format("%.1f", it / 18.016) } ?: "--"}" +
                    " UKFrawD1=${ukfD1?.let { String.format("%.2f", it / 18.016) } ?: "--"}" +
                    " UKFrawD5=${ukfD5?.let { String.format("%.2f", it / 18.016) } ?: "--"}" +
                    " HP=${hp1?.let { String.format("%.1f", it) } ?: "--"}" +
                    " HP2=${hp?.let { String.format("%.1f", it) } ?: "--"}" +
                    " iob=${String.format("%.2f", iobData.iob)}"
                // Alerting only outside quiet hours. The URGENT notification is what actually wakes you,
                // and the SMS likewise, so both are gated -- but the state writes and acce drop below are
                // NOT, since those are the parts that need to happen overnight. ah1b2 (the <3.0mmol
                // emergency floor) is deliberately NOT exempted from the quiet window: if you would rather
                // be woken for a genuine severe low regardless of the hour, change this to
                // (!alarmHypoQuiet || ah1b2).
                if (!alarmHypoQuiet) {
                    if (g <= 6.0 * GlucoseUnit.MMOLL_TO_MGDL && mealData.mealCOB <= 9.0 && !alarmSmsWithheld(dateUtil.now())) {
                        sendSms(ah1SmsText)
                        sendSmsToNumbers(ah1SmsText, StringKey.SmsAlarmHypo1Numbers)
                    }
                    uiInteraction.addNotification(id = 9009, text = "H4", level = Notification.URGENT)
                }
                addGraphAnnouncement("_____H4")
                // 2026-10-07: not marked between 01:00 and 07:00 or with 60 minute steps over 1000 (often compression lows).
                if (hypoAlarmMarkAllowed(dateUtil.now())) {
                    markHypoAlarm(dateUtil.now(), g)   // LowBG, AlarmHypo (exclusive to AlarmHypo1/2 -- see MoreMJ's own doc comment) and the time
                }
                markRun("AlarmHypo1")
                markRun("AlarmHypoAny")
            }
        }

        // Code port of "AlarmHypo2 0.700.35": hypo alarm — single AND group, catches either
        // G<=4.3mmol outright or G<=5.5mmol with recent exercise (Steps30>=1000) likely
        // accelerating the drop. Sets LowBG=50recent, feeding the existing 50%-profile state
        // machine (50SetRecent/Not50%Recently/Extra50%/PP50.Off). (Used to also set
        // BGLstate=BGLlastLOW; removed 2026-08-22, see AlarmHypo1's comment above.)
        if (readyToRun("AlarmHypo2", 15) && readyToRun("AlarmHypoAny", 15)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val sd = glucoseStatus.shortAvgDelta
            val acceW = preferences.get(DoubleKey.ApsAutoIsfBgAccelWeight)
            val ukfRaw = ukfRawMetrics()
            val (ukfG, ukfD1, ukfD5) = ukfRaw
            val hp = hypoPrediction2Mmol(g, sd, glucoseStatus.longAvgDelta, iobData.iob, mealData.mealCOB, bgAcce, ukfRaw)
            val hp1 = hypoPrediction1Mmol(g, iobData.iob, sd, mealData.mealCOB)
            // 3.8 -> 3.4 (tightened), AND'd with HP1 <= 3.8 -- same reasoning as AlarmHypo1's ah1b4.
            // Same recent-bolus/carb gate added 2026-08-29 on this branch too -- see ah1b4's own comment
            // for why. Only applies to the HP-predictive branch; the two raw-g branches above are untouched.
            val ah2HpRecentBolusOrCarbs = (minutesSinceLastMealEvent() ?: Int.MAX_VALUE) < 20
            val lowOk = g <= 77.5 /* 4.3 mmol */ ||
                (g <= 99.1 /* 5.5 mmol */ && recentSteps30Minutes >= 1000) ||
                (hp != null && hp <= 3.4 && hp1 != null && hp1 <= 3.8 && !ah2HpRecentBolusOrCarbs)
            // 07:30-23:30 gate REMOVED, alerting silenced in quiet hours instead -- same treatment and
            // reasoning as AlarmHypo1 above and GentleHypoRisk. This one matters most of the three for
            // the LowBG=50recent write, since that is what arms the recent-low rebound guard in
            // DetermineBasalAutoISF.kt, and overnight was exactly when it could never fire.
            val alarmHypo2Quiet = isTimeBetween(22, 0, 7, 30)
            if (d <= 0.0 && sd <= 0.0 && lowOk && acceW <= 0.08) {
                setBgAccelIsfWeight(0.10)
                val ah2SmsText = "AlarmHypo: g=${String.format("%.1f", g / 18.016)} d=${String.format("%.2f", d / 18.016)}" +
                    " UKFrawG=${ukfG?.let { String.format("%.1f", it / 18.016) } ?: "--"}" +
                    " UKFrawD1=${ukfD1?.let { String.format("%.2f", it / 18.016) } ?: "--"}" +
                    " UKFrawD5=${ukfD5?.let { String.format("%.2f", it / 18.016) } ?: "--"}" +
                    " HP=${hp1?.let { String.format("%.1f", it) } ?: "--"}" +
                    " HP2=${hp?.let { String.format("%.1f", it) } ?: "--"}" +
                    " iob=${String.format("%.2f", iobData.iob)}"
                if (!alarmHypo2Quiet) {
                    if (g <= 6.0 * GlucoseUnit.MMOLL_TO_MGDL && mealData.mealCOB <= 9.0 && !alarmSmsWithheld(dateUtil.now())) {
                        sendSms(ah2SmsText)
                        sendSmsToNumbers(ah2SmsText, StringKey.SmsAlarmHypo2Numbers)
                    }
                    uiInteraction.addNotification(id = 9010, text = "A4", level = Notification.URGENT)
                }
                addGraphAnnouncement("__________A4")
                // 2026-10-07: not marked between 01:00 and 07:00 or with 60 minute steps over 1000 (often compression lows).
                if (hypoAlarmMarkAllowed(dateUtil.now())) {
                    markHypoAlarm(dateUtil.now(), g)   // LowBG, AlarmHypo (exclusive to AlarmHypo1/2 -- see MoreMJ's own doc comment) and the time
                }
                uiInteraction.addNotification(id = 9011, text = "H4", level = Notification.URGENT)
                addGraphAnnouncement("H4")
                markRun("AlarmHypo2")
                markRun("AlarmHypoAny")
            }
        }

        // 2026-10-08: the overnight low alarm, the compression notes and the one-time Tier A revert live in their own functions
        // (see overnightLowAndCompressionChecks), because invoke() is close to the JVM's 64KB method limit and an inline
        // block here made the CI build fail with "Method too large".
        overnightLowAndCompressionChecks(glucoseStatus.glucose, iobData.iob, iobData.activity * variableSensitivity * 5.0)

        // Code port of "Steps Steroids OFF": asserts Steroids=Steroids Off based on sustained
        // activity with moderate IOB, controlled glucose, and no carbs. Per user confirmation, this
        // is the automation that actually sets the Steroids state (previously only ever read as a
        // precondition elsewhere in this file, never set) — Steroids ON is a manual user action, no
        // automated counterpart needed.
        if (readyToRun("StepsSteroidsOff", 5)) {
            val g = glucoseStatus.glucose
            val d = glucoseStatus.delta
            val iob = iobData.iob
            // 2026-11-27, per explicit request: S60 only again. S180 >= 1000 on its own (added 2026-11-22) dropped to Low and
            // IobTH 50% for up to 3 h after a walk had ended, holding back insulin on a later rise.
            if (recentSteps60Minutes >= 1000 && iob <= 4.0 && iob >= 2.0
                && g <= 144.1 /* 8.0 mmol */ && d >= 9.0 /* 0.5 mmol */ && mealData.mealCOB == 0.0) {
                sendSms("Steps Steroids OFF")
                setAutomationState("Steroids", "Steroids Off")
                switchToLowAtSharedTier(evenOnSteroid = true)
                setBgAccelIsfWeight(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))
                preferences.put(IntKey.ApsAutoIsfIobThPercent, 50)
                addCarePortalNote("Steps Steroids OFF")
                markRun("StepsSteroidsOff")
            }
        }

        // Experimental correction bolus, Virtual Pump only. Corrected 2026-08-27: this genuinely
        // delivers dosing -- commandQueue.bolus() below is the same real delivery path any other
        // bolus goes through, not a simulation or a passive log-only check -- it was mislabeled
        // "retrospective testing... not a production dosing feature" here and in the manuals until
        // that was caught and fixed. It is intentionally hard-gated twice (eligibility and
        // immediately before queueing) so installing this branch on a real-pump build cannot
        // deliver it -- that restriction to Virtual Pump only was always the intent, not a sign
        // this doesn't really dose. It runs the normal constrained Wizard in the background with a
        // pseudo-COB input, but records carbs=0: no fake carb treatment is made.
        run {
            val actionKey = "VirtualPseudoWizard"
            val virtualPump = activePlugin.activePump is VirtualPump
            val ukfBgl = computeUkfRawBgl()
            val hp = hypoPrediction2Mmol(glucoseStatus.glucose, glucoseStatus.shortAvgDelta, glucoseStatus.longAvgDelta, iobData.iob, mealData.mealCOB, bgAcce)
            val noTempTarget = persistenceLayer.getTemporaryTargetActiveAt(now) == null
            // Match the other coded automations' "no bolus within" meaning: NORMAL/user boluses only.
            // SMBs are deliberately ignored here; otherwise an active loop would make this gate nearly
            // permanently false.
            val lastNormalBolusMinutes = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
            val noNormalBolus120 = lastNormalBolusMinutes >= 120
            val allBgHigh = allRecentBgAbove90Minutes(8.0 * GlucoseUnit.MMOLL_TO_MGDL)
            val duraActiveMinutes = recentAdaptationMinutes { it.duraIsf }
            val acceActiveMinutes = recentAdaptationMinutes { it.acceIsf }
            val stepsOk = recentSteps60Minutes < 800 ||
                (glucoseStatus.glucose > 11.0 * GlucoseUnit.MMOLL_TO_MGDL && recentSteps60Minutes < 1500)
            val adaptationDurationOk = duraActiveMinutes > 5.0 && acceActiveMinutes > 4.0
            val hp2HighBgBypass = hp != null && hp > 7.5 &&
                glucoseStatus.glucose > 10.0 * GlucoseUnit.MMOLL_TO_MGDL
            val cooldownReady = readyToRun(actionKey, 90)
            val conditionsMet = virtualPump &&
                ukfBgl > 12.0 * GlucoseUnit.MMOLL_TO_MGDL &&
                bgAcce > 3.0 &&
                glucoseStatus.shortAvgDelta > 0.5 * GlucoseUnit.MMOLL_TO_MGDL &&
                allBgHigh &&
                (adaptationDurationOk || hp2HighBgBypass) &&
                mealData.mealCOB == 0.0 &&
                noTempTarget &&
                stepsOk &&
                hp != null && hp > 7.5 &&
                noNormalBolus120 &&
                cooldownReady &&
                !commandQueue.bolusInQueue()

            consoleError.add(
                "VirtualPseudoWizard ${if (conditionsMet) "READY" else "blocked"}: " +
                    "virtual=$virtualPump ukf=${String.format(Locale.US, "%.1f", ukfBgl / GlucoseUnit.MMOLL_TO_MGDL)} " +
                    "acce=${String.format(Locale.US, "%.2f", bgAcce)} SDelta=${String.format(Locale.US, "%.2f", glucoseStatus.shortAvgDelta / GlucoseUnit.MMOLL_TO_MGDL)} " +
                    "allBG90>8=$allBgHigh duraMin=${String.format(Locale.US, "%.1f", duraActiveMinutes)} " +
                    "acceMin=${String.format(Locale.US, "%.1f", acceActiveMinutes)} adaptationOk=$adaptationDurationOk HP2+BGL10bypass=$hp2HighBgBypass " +
                    "COB=${String.format(Locale.US, "%.1f", mealData.mealCOB)} " +
                    "noTT=$noTempTarget steps60=$recentSteps60Minutes stepsOk=$stepsOk HP2=${hp?.let { String.format(Locale.US, "%.1f", it) } ?: "--"} " +
                    "noNormalBolus120=$noNormalBolus120 lastNormalBolusMin=$lastNormalBolusMinutes " +
                    "cooldown90=$cooldownReady queueFree=${!commandQueue.bolusInQueue()} ;;"
            )
            consoleError.add("VirtualPseudoWizard last result: $virtualPseudoWizardLastStatus ;; ")

            if (conditionsMet) {
                // Calculation-only carb entry; do not also add COB because Wizard sums both.
                // The delivered correction treatment below continues to record zero carbs.
                val calculationCarbs = when {
                    glucoseStatus.glucose > 13.0 * GlucoseUnit.MMOLL_TO_MGDL -> 20
                    glucoseStatus.glucose > 11.0 * GlucoseUnit.MMOLL_TO_MGDL -> 15
                    else -> 10
                }
                val wizard = bolusWizardProvider.get().doCalc(
                    profile = profile,
                    profileName = profileFunction.getProfileName(),
                    tempTarget = null,
                    carbs = calculationCarbs,
                    cob = 0.0,
                    bg = glucoseStatus.glucose,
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
                    quickWizard = false,
                    positiveIOBOnly = false
                )
                val insulin = wizard.insulinAfterConstraints
                if (insulin > 0.0 && activePlugin.activePump is VirtualPump) {
                    val bolusInfo = DetailedBolusInfo().apply {
                        this.insulin = insulin
                        carbs = 0.0
                        eventType = TE.Type.CORRECTION_BOLUS
                        mgdlGlucose = glucoseStatus.glucose
                        glucoseType = TE.MeterType.SENSOR
                        bolusCalculatorResult = wizard.createBolusCalculatorResult()
                        notes = "Virtual-only pseudo-wizard; calculationCarbs=${calculationCarbs}g; zero carbs recorded"
                        bolusType = BS.Type.NORMAL
                    }
                    val accepted = commandQueue.bolus(bolusInfo, object : Callback() {
                        override fun run() {
                            if (result.success) {
                                markRun(actionKey)
                                virtualPseudoWizardLastStatus = "SUCCESS ${String.format(Locale.US, "%.2f", insulin)}U at ${dateUtil.timeString(dateUtil.now())}"
                                aapsLogger.info(LTag.APS, "VirtualPseudoWizard SUCCESS ${String.format(Locale.US, "%.2f", insulin)}U")
                                addCarePortalNote("VirtualPseudoWizard SUCCESS ${String.format(Locale.US, "%.2f", insulin)}U (calcCarbs=${calculationCarbs}g)")
                            } else {
                                virtualPseudoWizardLastStatus = "FAILED at ${dateUtil.timeString(dateUtil.now())}: ${result.comment}"
                                aapsLogger.error(LTag.APS, "VirtualPseudoWizard FAILED: ${result.comment}")
                                addCarePortalNote("VirtualPseudoWizard FAILED: ${result.comment}")
                            }
                        }
                    })
                    if (!accepted) {
                        virtualPseudoWizardLastStatus = "FAILED at ${dateUtil.timeString(dateUtil.now())}: bolus queue rejected request"
                        aapsLogger.error(LTag.APS, "VirtualPseudoWizard FAILED: bolus queue rejected request")
                        addCarePortalNote("VirtualPseudoWizard FAILED: bolus queue rejected request")
                    }
                    else consoleError.add("VirtualPseudoWizard queued ${String.format(Locale.US, "%.2f", insulin)}U with calculationCarbs=${calculationCarbs}g and recordedCarbs=0 ;; ")
                } else {
                    consoleError.add("VirtualPseudoWizard no dose: constrained Wizard result=${String.format(Locale.US, "%.2f", insulin)}U ;; ")
                }
            }
        }

        } // end ApsAutoIsfCustomAutomationsEnabled

        val gson = Gson()
        aapsLogger.debug(LTag.APS, ">>> Invoking determine_basal AutoISF <<<")
        aapsLogger.debug(LTag.APS, "Glucose status:     $glucoseStatus")
        aapsLogger.debug(LTag.APS, "Current temp:       $currentTemp")
        aapsLogger.debug(LTag.APS, "IOB data:           ${gson.toJson(iobArray)}")
        aapsLogger.debug(LTag.APS, "Profile:            $oapsProfile")
        aapsLogger.debug(LTag.APS, "Autosens data:      $autosensResult")
        aapsLogger.debug(LTag.APS, "Meal data:          $mealData")
        aapsLogger.debug(LTag.APS, "MicroBolusAllowed:  $microBolusAllowed")
        aapsLogger.debug(LTag.APS, "flatBGsDetected:    $flatBGsDetected")
        aapsLogger.debug(LTag.APS, "AutoIsfMode:        $autoIsfMode")
        //aapsLogger.debug(LTag.APS, "AutoISF extras:     ${Json.encodeToString(OapsProfile.serializer(), oapsProfile)}")
        // Computed once (nullable) and reused below for BOTH smbBoostRecent and the fast-rise-capping
        // confirmation params, to avoid querying the raw BG readings table twice per loop. The two uses
        // apply OPPOSITE fallbacks on purpose: smbBoostRecent's UKF-raw D5 check must FAIL-safe when
        // data is missing (-9999 -> don't bypass/relax capping), whereas the capping-confirmation
        // params must PASS-safe when missing (+9999 -> don't let absent confirmation block a cap the
        // original Delta/SDelta logic would already have applied).
        val rawDelta1Raw = rawDelta1MinMgdl()
        val rawDelta5Raw = rawDelta5MinMgdl()
        val aapsDelta1Raw = aapsDelta1MinMgdl()
        val rawDelta15Raw = rawDelta15MinMgdl()
        // SMB adjustment confirmations follow the LibreUKF toggle. When enabled, use the UKF-smoothed
        // raw signal; when disabled, preserve the existing immediate Libre .noise deltas. The recent-
        // boost skip below now uses ukfRaw D5 (same channel as BMild/Giv/bg3). DetermineBasal's
        // early-morning fresh-reversal guard still uses immediate raw, to see a turn before smoothing.
        val useUkfLibreSpecial = preferences.get(BooleanKey.FslUseUkfLibreSpecialSmoothing)
        val useUkf1LiveComparison = preferences.get(BooleanKey.FslUseUkfSmoothing) && activePlugin.activePump is VirtualPump && !config.AAPSCLIENT
        val useUkfRawForSmb = useUkf1LiveComparison || useUkfLibreSpecial
        val smbUkfRaw = if (useUkfRawForSmb) ukfRawMetrics() else null
        val smbDelta1Raw = if (useUkfRawForSmb) smbUkfRaw?.delta1 else rawDelta1Raw
        val smbDelta5Raw = if (useUkfRawForSmb) smbUkfRaw?.delta5 else rawDelta5Raw
        consoleLog.add(
            "SMB raw source=${if (useUkfRawForSmb) "UKFRAW" else "RAW"}: " +
                "D1=${smbDelta1Raw?.let { String.format("%.2f", it) } ?: "--"} " +
                "D5=${smbDelta5Raw?.let { String.format("%.2f", it) } ?: "--"}"
        )

        // --- Sub75HeavyDelivery: arms a hard 10-min cooldown once smbSum10Min() exceeds 1.5U (raised
        // from 1.0U 2026-08-31) while glucose is still under 7.5mmol -- see determine_basal()'s
        // sub75HeavyDeliveryCooldown param (DetermineBasalAutoISF.kt) for the two real events (4.4mmol,
        // sustained 4.5mmol) this is anchored on. Deliberately a plain markRun/readyToRun cooldown, not
        // another rolling-window amount cap like smbSum10Min/30Min below it -- this forces a genuine
        // pause instead of re-permitting delivery the instant the oldest minute ages out of its own
        // window, giving already-delivered insulin time to actually show up in BG before more goes in.
        // Careportal note is "sc7.5" (renamed from "Sub75Cap" 2026-08-31); the internal throttle key
        // stays "Sub75HeavyDelivery" (not user-visible, referenced in several places).
        // readyToRun() gates the trigger itself (not just markRun's own effect) so the note/SMS fires
        // once per 10-min window, not every single cycle the condition happens to stay true.
        if (glucoseStatus.glucose < 135.1 /* 7.5 mmol */ && smbSum10Min() > 1.5 && readyToRun("Sub75HeavyDelivery", 10)) {
            sendSms("sc7.5: SMB cooldown armed (10min=${round(smbSum10Min(), 2)}U, g=${String.format(Locale.getDefault(), "%.1f", glucoseStatus.glucose / 18.016)})", noteTag = true)
            addCarePortalNote("sc7.5", smsText = lastSmsText)
            markRun("Sub75HeavyDelivery")
        }
        // Early release: if the cooldown is currently active but bg has already recovered above 7.5mmol
        // AND is still rising (delta > 0.3mmol, lowered from 0.7mmol 2026-08-31 -- a real event on the
        // night of 30->31 Aug had SMB blocked the full 10 min through a 7.4->8.3mmol rise because the
        // ~0.5mmol/5min rise never met the old 0.7mmol bar), clear it rather than waiting out the
        // remaining minutes. A continued rise past the trigger threshold is itself evidence the earlier
        // heavy delivery is being outpaced, not still stacking. Clearing (not just letting it lapse)
        // resets lastRunTimestamps directly so the very next cycle can dose again. Separate note
        // ("sbClr", renamed from "Sub75Clr" 2026-08-31) so an early release is distinguishable from a
        // fresh arm/re-arm in the careportal history.
        if (!readyToRun("Sub75HeavyDelivery", 10) && glucoseStatus.glucose > 135.1 /* 7.5 mmol */ && glucoseStatus.delta > 5.4 /* 0.3 mmol */) {
            lastRunTimestamps.remove("Sub75HeavyDelivery")
            addCarePortalNote("sbClr")
        }

        // UKFset1/LibreSpecial shadow comparison stays Virtual-only (2026-08-18): those types read
        // persisted shadow histories every cycle, real CPU/battery cost, nothing on a pump phone
        // consumes the result. `!config.AAPSCLIENT` is required because Client also selects
        // VirtualPump as its inert mirror driver.
        //
        // UKF2 and UKF3 metrics removed 2026-08-27 (real observation, this branch): both variants'
        // graphs ran way smoother/flatter than the loop's own main line, way too smoothed-out to
        // plausibly beat it at early detection, and being doubly-calculated (each is itself a
        // smoothing pass over already-smoothed UKF output -- see their own ukf2RecentHistory/
        // ukf3RecentHistory source data) made them a likely LAG risk on top of that, not just a
        // wash. Helper functions left in place rather than deleted -- unused-but-harmless.
        //
        // UKF1 comparison lifted onto Live 2026-09-02: same helpers (ukf1RecentHistory /
        // ukf1AccelerationMetrics / hypotheticalAcceIsf) Virtual already used. UKF1 is stateless
        // (smoothForDisplay over this phone's raw/noise window) and is the one remaining comparison
        // type. Still Client-excluded. Does NOT enable ApsAutoIsfUseUkf1ForDosing -- that toggle
        // stays Virtual-only and off-by-default.
        if (activePlugin.activePump is VirtualPump && !config.AAPSCLIENT) {

            // TEMP diagnostic 2026-08-15 (UKF3426 branch): sanity-check UKFset1's own delta5/delta15/
            // delta30 and bgAcceleration/deltaPl/deltaPn against the loop's actual values -- proof-of-
            // concept for the per-type delta/acceleration comparison work, log-only for now (see this
            // branch's scope notes). 5-min throttle, just to avoid spamming every 1-min cycle during this
            // investigation phase. glucoseStatus itself doesn't expose bgAcceleration/deltaPl/deltaPn
            // (those are AutoISF-specific, not on the base GlucoseStatus type -- same cast the existing
            // determine_basal() call site already does), so cast once here for the comparison.
            //
            // acceIsf= added 2026-08-27: what the real acce_ISF adaptation (autoISF()) would compute if
            // this variant's own accel/corrSqu had driven it, via hypotheticalAcceIsf() -- see that
            // function's own doc comment for the formula and its one known simplification.
            if (readyToRun("UkfSet1DeltaMetricsLog", 5)) {
                val ukfSet1Deltas = ukfSet1DeltaMetrics()
                val ukfSet1Accel = ukfSet1AccelerationMetrics()
                val loopStatus = glucoseStatus as? GlucoseStatusAutoIsf
                val ukfSet1AcceIsf = hypotheticalAcceIsf(ukfSet1Accel.bgAcceleration, ukfSet1Accel.corrSqu, glucoseStatus.glucose, target_bg)
                aapsLogger.debug(
                    LTag.APS,
                    "UkfSet1DeltaMetrics: delta5=${round(ukfSet1Deltas.delta, 2)} delta15=${round(ukfSet1Deltas.shortAvgDelta, 2)} delta30=${round(ukfSet1Deltas.longAvgDelta, 2)} " +
                        "accel=${round(ukfSet1Accel.bgAcceleration, 3)} deltaPl=${round(ukfSet1Accel.deltaPl, 2)} deltaPn=${round(ukfSet1Accel.deltaPn, 2)} window=${round(ukfSet1Accel.windowMinutes, 1)}min corrSqu=${round(ukfSet1Accel.corrSqu, 3)} " +
                        "acceIsf=${round(ukfSet1AcceIsf, 3)} " +
                        "(loop: delta5=${round(glucoseStatus.delta, 2)} delta15=${round(glucoseStatus.shortAvgDelta, 2)} delta30=${round(glucoseStatus.longAvgDelta, 2)} " +
                        "accel=${loopStatus?.let { round(it.bgAcceleration, 3) } ?: "--"} deltaPl=${loopStatus?.let { round(it.deltaPl, 2) } ?: "--"} deltaPn=${loopStatus?.let { round(it.deltaPn, 2) } ?: "--"} acceIsf=${round(lastAcceIsf, 3)})"
                )
                logAccelSignDisagreement("UKFset1", ukfSet1Accel.bgAcceleration, loopStatus?.bgAcceleration)
                logDropDetection("UKFset1", ukfSet1Deltas.delta)
                logLibreSpecialVsUkfSet1Race("UKFset1", ukfSet1Deltas.delta)
                markRun("UkfSet1DeltaMetricsLog")
            }

            // TEMP diagnostic 2026-08-16 (UKF3426 branch): completes the live pair (LibreSpecial's own
            // shadow computation) -- same shape as the log above, own separate line/throttle key.
            // acceIsf= added 2026-08-27, see UkfSet1DeltaMetricsLog's own comment above.
            if (readyToRun("LibreSpecialShadowMetricsLog", 5)) {
                val libreSpecialDeltas = libreSpecialShadowDeltaMetrics()
                val libreSpecialAccel = libreSpecialShadowAccelerationMetrics()
                val loopStatus = glucoseStatus as? GlucoseStatusAutoIsf
                val libreSpecialAcceIsf = hypotheticalAcceIsf(libreSpecialAccel.bgAcceleration, libreSpecialAccel.corrSqu, glucoseStatus.glucose, target_bg)
                aapsLogger.debug(
                    LTag.APS,
                    "LibreSpecialShadowMetrics: delta5=${round(libreSpecialDeltas.delta, 2)} delta15=${round(libreSpecialDeltas.shortAvgDelta, 2)} delta30=${round(libreSpecialDeltas.longAvgDelta, 2)} " +
                        "accel=${round(libreSpecialAccel.bgAcceleration, 3)} deltaPl=${round(libreSpecialAccel.deltaPl, 2)} deltaPn=${round(libreSpecialAccel.deltaPn, 2)} window=${round(libreSpecialAccel.windowMinutes, 1)}min corrSqu=${round(libreSpecialAccel.corrSqu, 3)} " +
                        "acceIsf=${round(libreSpecialAcceIsf, 3)} " +
                        "(loop: delta5=${round(glucoseStatus.delta, 2)} delta15=${round(glucoseStatus.shortAvgDelta, 2)} delta30=${round(glucoseStatus.longAvgDelta, 2)} " +
                        "accel=${loopStatus?.let { round(it.bgAcceleration, 3) } ?: "--"} deltaPl=${loopStatus?.let { round(it.deltaPl, 2) } ?: "--"} deltaPn=${loopStatus?.let { round(it.deltaPn, 2) } ?: "--"} acceIsf=${round(lastAcceIsf, 3)})"
                )
                logAccelSignDisagreement("LibreSpecial", libreSpecialAccel.bgAcceleration, loopStatus?.bgAcceleration)
                logDropDetection("LibreSpecial", libreSpecialDeltas.delta)
                logLibreSpecialVsUkfSet1Race("LibreSpecial", libreSpecialDeltas.delta)
                markRun("LibreSpecialShadowMetricsLog")
            }
        }

        if (!config.AAPSCLIENT) {
            // Loop drop-crossing every cycle so UKF1's DropDetected lead/lag has a same-phone
            // reference on Live as well as Virtual (was inside the Virtual-only gate above).
            logDropDetection("Loop", glucoseStatus.delta)
            val ukf1Deltas = ukf1DeltaMetrics()
            val ukf1Accel = ukf1AccelerationMetrics()
            val loopStatus = glucoseStatus as? GlucoseStatusAutoIsf
            lastUkf1BgAcceleration = ukf1Accel.bgAcceleration
            lastUkf1AcceIsf = hypotheticalAcceIsf(ukf1Accel.bgAcceleration, ukf1Accel.corrSqu, glucoseStatus.glucose, target_bg)
            logDropDetection("UKF1", ukf1Deltas.delta)
            if (readyToRun("Ukf1DeltaMetricsLog", 5)) {
                aapsLogger.debug(
                    LTag.APS,
                    "Ukf1DeltaMetrics: delta5=${round(ukf1Deltas.delta, 2)} delta15=${round(ukf1Deltas.shortAvgDelta, 2)} delta30=${round(ukf1Deltas.longAvgDelta, 2)} " +
                        "accel=${round(ukf1Accel.bgAcceleration, 3)} deltaPl=${round(ukf1Accel.deltaPl, 2)} deltaPn=${round(ukf1Accel.deltaPn, 2)} window=${round(ukf1Accel.windowMinutes, 1)}min corrSqu=${round(ukf1Accel.corrSqu, 3)} " +
                        "acceIsf=${round(lastUkf1AcceIsf, 3)} " +
                        "(loop: delta5=${round(glucoseStatus.delta, 2)} delta15=${round(glucoseStatus.shortAvgDelta, 2)} delta30=${round(glucoseStatus.longAvgDelta, 2)} " +
                        "accel=${loopStatus?.let { round(it.bgAcceleration, 3) } ?: "--"} deltaPl=${loopStatus?.let { round(it.deltaPl, 2) } ?: "--"} deltaPn=${loopStatus?.let { round(it.deltaPn, 2) } ?: "--"} acceIsf=${round(lastAcceIsf, 3)})"
                )
                logAccelSignDisagreement("UKF1", ukf1Accel.bgAcceleration, loopStatus?.bgAcceleration)
                markRun("Ukf1DeltaMetricsLog")
            }
        }

        // Freeze every state/query-derived argument once. The same values are passed to dosing and,
        // when explicitly enabled, copied into the read-only replay trace below. This avoids a trace
        // query a few milliseconds later seeing a different database/automation state.
        val replaySmbInt5Sec = smbInterval5Sec()
        // UamBst mark is written after determine_basal, so the firing cycle still sees false.
        // 20 min covers the 6 Sep 12:16→12:30 tail without lasting into the next meal. Computed before
        // replaySmbBoostRecent (2026-09-13) so Tier 3 firing recently can also feed into it below --
        // see that val's own doc comment for why.
        // 2026-09-21: this same 20-min flag now also skips the T3 candidate itself (DetermineBasal
        // UAM Boost block). BMild/bg3 5-min cadence is unchanged.
        val replayUamBoostRecent = !readyToRun("UamBst", 20)
        // Added 2026-09-13, per explicit request: whole minutes since UamBst last marked, feeding
        // DetermineBasalAutoISF.kt's graduated post-UamBst fast-rise taper (see that param's own doc
        // comment). Int.MAX_VALUE when UamBst has never fired (lastRunTimestamps has no entry) so the
        // taper reads as "ages ago" and falls through to the unchanged hard-hold behavior.
        val replayUamBstMinutesAgo = (lastRunTimestamps["UamBst"])
            ?.let { ((dateUtil.now() - it) / 60_000L).toInt() } ?: Int.MAX_VALUE
        // 2026-09-13: BMild / Giv / Tier 3 (or COB>=9) skip FastRise caps for 30 min. Tier 3 is in
        // this first OR-group exactly parallel to BMild. holdFastRiseAfterUamBst downstream still
        // blocks a full skip when IOB is already high with no COB after UamBst (6 Sep 12:16-12:30
        // BMild|UamBst hypo -- IOB 1.91-2.49U, COB 0, BG crashed 8.9->4.1), then tapers 5 min full
        // / 10 min partial.
        // 2026-09-13 evening Live 835 ~16:57-17:39 UAM climb (COB 0): skip never went true, so
        // FastRise 750/602 stayed on the BMild|UamBst SMBs and that taper never ran. Two ANDs
        // were the cause and are removed here:
        //   1. immediate raw D1 >= 1.8 mg/dL -- 16:57 AIV rawD1 was 0.00 mmol (same noisy 1-min
        //      raw the FastRise *caps* already stopped using in August). The remaining D5 check
        //      is ukfRaw D5, same channel BMild/Giv/bg3 already use (16:57 RawUKF5 was 1.20 mmol),
        //      not unsmoothed Libre .noise. Missing UKF D5 fails safe.
        //   2. IOB < 0.33*max_iob unless BolusGiven or COB>=9 -- 17:39 IOB 3.29 > ~3.14, and
        //      BMild/UamBst did not count. That ceiling made the taper unreachable. High-IOB /
        //      no-COB after UamBst is the taper's job, not a second gate in front of it.
        val replaySmbBoostRecent = (!readyToRun("BolusGivenBg3", 30) || !readyToRun("BolusGivenMild", 30)
            || !readyToRun("BolusGiven", 30) || replayUamBoostRecent || mealData.mealCOB >= 9.0)
            && ((smbUkfRaw ?: ukfRawMetrics()).delta5 ?: -9999.0) >= 1.8
            && glucoseStatus.longAvgDelta > -1.8
        // Same key as the fire throttle: markRun("NightFrSkip") makes readyToRun(2) false for ~2 min
        // (this cycle + next) and readyToRun(60) false for the one-shot hour. Must NOT be folded into
        // replaySmbBoostRecent -- that is a 30-min FastRise waiver.
        val replayNightFrSkipActive = !readyToRun("NightFrSkip", 2)
        val replayRawDelta5Mgdl = smbDelta5Raw ?: 9999.0
        val replayImmediateRawDelta5Mgdl = rawDelta5Raw ?: 9999.0
        val replayRawDelta1Mgdl = smbDelta1Raw ?: 9999.0
        val replayAapsDelta1Mgdl = aapsDelta1Raw ?: 9999.0
        val replayRawDelta15Mgdl = rawDelta15Raw ?: 9999.0
        val replayRecentLowActive = checkAutomationState("LowBG", "50recent")
        val replaySmbSum10Min = smbSum10Min()
        val replaySmbSum30Min = smbSum30Min()
        val replaySub75HeavyDeliveryCooldown = !readyToRun("Sub75HeavyDelivery", 10)
        val replayFastRiseSlopeCompensationRatio = fastRiseSlopeCompensationRatio()
        val replayLastBolusMinutes = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
        val replayLastCarbMinutes = replayLastBolusMinutes   // both now the single meal-event age (2026-10-04)
        val replayIobChange5Min = totalIobAt(now) - totalIobAt(now - 5 * 60_000L)
        val lowBgSnapshotAt = dateUtil.now()
        val replayRecentLowBG = recentLowBgMgdl(at = lowBgSnapshotAt) ?: 999.0
        val replayRecentLowBG30 = recentLowBgMgdl(minutes = 30, at = lowBgSnapshotAt)
        val replayLastAlarmHypoAt = preferences.get(LongKey.ApsAutoIsfLastAlarmHypoAt)
        // Fixed 2026-08-27: reuse bmildFiredThisCycle (captured once, above the BolusGivenMild block)
        // instead of calling bmildBasicCriteriaMet() fresh here -- see that val's own doc comment for
        // why a second call in the same cycle always returned false.
        // 2026-09-03 after Client 09:08 UamBst 1.10U under HiBrkDayMid's own 4.0 TT + SMBdel 0.24
        // (BG 6.8, SDelta 0.06, RawUKF15 0.18); restored the same day after a later hypo. Block
        // Tier 3 only while the rise is still modest -- BMild/bg3 action-sets are untouched.
        // Missing UKF-raw 15-min (null) fails open so a sensor gap cannot itself suppress.
        val hiBrkOwnTt = hiBrkOwnFourTtActive()
        val hiBrkQuietBg = glucoseStatus.glucose < 135.1 /* 7.5 mmol */
            && glucoseStatus.shortAvgDelta < 1.8 /* 0.1 mmol SDelta */
        val ukfRawForUamBlock = if (hiBrkOwnTt && hiBrkQuietBg) ukfRawMetrics() else null
        val hiBrkQuietUamBlock = hiBrkOwnTt && hiBrkQuietBg
            && (ukfRawForUamBlock?.delta15?.let { it < 3.6 /* 0.2 mmol RawUKF15 */ } == true)
        if (hiBrkQuietUamBlock && (bmildFiredThisCycle || bg3FiredThisCycle)) {
            aapsLogger.info(
                LTag.APS,
                "UamBst suppressed (HiBrk 4.0 TT + quiet): g=${round(glucoseStatus.glucose / 18.016, 2)} " +
                    "sd=${round(glucoseStatus.shortAvgDelta / 18.016, 2)} ukf15=${ukfRawForUamBlock.delta15?.let { round(it / 18.016, 2) }}"
            )
            if (readyToRun("UamBoostHiBrkBlockNote", 15)) {
                addCarePortalNote("UamBlk")
                markRun("UamBoostHiBrkBlockNote")
            }
        }
        val replayBmildBasicCriteriaMet = bmildFiredThisCycle && !hiBrkQuietUamBlock
        val replayBg3BasicCriteriaMet = bg3FiredThisCycle && !hiBrkQuietUamBlock
        val replayAcceIsfValue = lastAcceIsf
        val replayTraceInputs: Map<String, Any?> = if (preferences.get(BooleanKey.ApsAutoIsfReplayTraceEnabled)) mapOf(
            "glucose_status" to glucoseStatus,
            "currenttemp" to currentTemp,
            "iob_data_array" to iobArray,
            "profile" to oapsProfile,
            "autosens_data" to autosensResult,
            "meal_data" to mealData,
            "parameters" to mapOf(
                "microBolusAllowed" to microBolusAllowed,
                "currentTime" to now,
                "flatBGsDetected" to flatBGsDetected,
                "autoIsfMode" to autoIsfMode,
                "loop_wanted_smb" to loopWantedSmb,
                "profile_percentage" to profile_percentage,
                "smb_ratio" to smbRatio,
                "smb_max_range_extension" to smbMaxRangeExtension,
                "iob_threshold_percent" to iobThresholdPercent,
                "activity_consoleLog" to activityLog,
                "auto_isf_consoleError" to consoleError.toList(),
                "auto_isf_consoleLog" to consoleLog.toList(),
                "bg_acce" to bgAcce,
                "steps180M" to recentSteps180Minutes,
                "steps15M" to recentSteps15Minutes,
                "steps5M" to recentSteps5Minutes,
                "smbInt5Sec" to replaySmbInt5Sec,
                "smbBoostRecent" to replaySmbBoostRecent,
                "uamBoostRecent" to replayUamBoostRecent,
                "uamBstMinutesAgo" to replayUamBstMinutesAgo,
                "nightFrSkipActive" to replayNightFrSkipActive,
                "rawDelta5Mgdl" to replayRawDelta5Mgdl,
                "immediateRawDelta5Mgdl" to replayImmediateRawDelta5Mgdl,
                "rawDelta1Mgdl" to replayRawDelta1Mgdl,
                "aapsDelta1Mgdl" to replayAapsDelta1Mgdl,
                "rawDelta15Mgdl" to replayRawDelta15Mgdl,
                "recentLowActive" to replayRecentLowActive,
                "smbSum10Min" to replaySmbSum10Min,
                "smbSum30Min" to replaySmbSum30Min,
                "sub75HeavyDeliveryCooldown" to replaySub75HeavyDeliveryCooldown,
                "fastRiseSlopeCompensationRatio" to replayFastRiseSlopeCompensationRatio,
                "lastBolusMinutes" to replayLastBolusMinutes,
                "lastCarbMinutes" to replayLastCarbMinutes,
                "iobChange5Min" to replayIobChange5Min,
                "recentLowBG" to replayRecentLowBG,
                "recentLowBG30" to replayRecentLowBG30,
                "lastAlarmHypoAt" to replayLastAlarmHypoAt,
                "bmildBasicCriteriaMet" to replayBmildBasicCriteriaMet,
                "bg3BasicCriteriaMet" to replayBg3BasicCriteriaMet,
                "daytimeGateBypassOk" to daytimeGateBypassOk(glucoseStatus.glucose),
                "acceIsfValue" to replayAcceIsfValue
            ),
            "determine_state" to mapOf(
                "tddRatio" to determineBasalAutoISF.tddRatio,
                "tdd7D" to determineBasalAutoISF.tdd7D
            )
        ) else emptyMap()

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
            activity_consoleLog = activityLog,
            auto_isf_consoleError = consoleError,
            auto_isf_consoleLog = consoleLog,
            bg_acce = bgAcce,
            steps180M = recentSteps180Minutes.also { steps180ForDisplay = it },
            steps15M = recentSteps15Minutes.also { steps15ForDisplay = it },
            steps5M = recentSteps5Minutes.also { steps5ForDisplay = it },
            // 2026-10-18: a Virtual master writes the step lines from a fresh, complete Live sample too, so its clients get
            // steps for their graph and text rows. Still left out when the sample is missing, older than 20 min or partial,
            // so a stale mirror is never reported as a real count (the reason this switch exists).
            suppressStepsReasonText = useLiveStepsOnVirtual() && liveStepsForCycle?.hasDosingBuckets() != true,
            smbInt5Sec = replaySmbInt5Sec,  // rapid-stacking guard: <=70s trims the SMB to 90% (before fast-rise caps)
            // Bypass the fast-rise SMB caps when a delivery boost (BolusGiven bg1/2/3, BMild, or
            // Tier 3) fired within the last 30 min, or while meal COB is still >= 9 g.
            // readyToRun() is a pure timestamp check (no mutation); true-when-never-run, so !ready =
            // "fired within the last 30 min".
            // Self-gating on ukfRaw D5 (>= 1.8 mg/dL) and longAvgDelta (> -1.8): same raw channel
            // BMild/Giv/bg3 already use. Bypass only holds while that 5-min UKF-raw rise is still
            // on and the longer trend isn't already reversing. Immediate raw D1 was dropped
            // 2026-09-13 (Live 835 16:57 rawD1=0.00 mmol blocked BMild|UamBst). Missing UKF D5
            // (-9999 fallback) fails safe: caps apply. High-IOB / no-COB after UamBst is
            // holdFastRiseAfterUamBst's 5-then-10 taper, not a 0.33*max_iob gate here (that
            // ceiling blocked the 17:39 BMild|UamBst at IOB 3.29).
            smbBoostRecent = replaySmbBoostRecent,
            uamBoostRecent = replayUamBoostRecent,
            uamBstMinutesAgo = replayUamBstMinutesAgo,
            nightFrSkipActive = replayNightFrSkipActive,
            // Extra AND confirmations on the fast-rise capping blocks' own Delta gate (see
            // DetermineBasalAutoISF.kt). Pass-safe fallback (9999.0) when data is missing.
            rawDelta5Mgdl = replayRawDelta5Mgdl,
            immediateRawDelta5Mgdl = replayImmediateRawDelta5Mgdl,
            rawDelta1Mgdl = replayRawDelta1Mgdl,
            aapsDelta1Mgdl = replayAapsDelta1Mgdl,
            rawDelta15Mgdl = replayRawDelta15Mgdl,
            // Same LowBG state BolusWizard reads to halve carb insulin -- see the recent-low rebound
            // guard in DetermineBasalAutoISF.kt. Reusing the existing, already-maintained flag (set on
            // lows, cleared on recovery, with its own anti-flap throttle) rather than adding a second
            // recent-low detector that could disagree with it.
            recentLowActive = replayRecentLowActive,
            smbSum10Min = replaySmbSum10Min,
            smbSum30Min = replaySmbSum30Min,
            sub75HeavyDeliveryCooldown = replaySub75HeavyDeliveryCooldown,
            fastRiseSlopeCompensationRatio = replayFastRiseSlopeCompensationRatio,
            // Tier 3's own stacking-type criteria, added 2026-08-23 -- same source calls BMild/Bg3 already
            // use (see DetermineBasalAutoISF.kt's own param doc comments for why each matters there).
            lastBolusMinutes = replayLastBolusMinutes,
            lastCarbMinutes = replayLastCarbMinutes,
            iobChange5Min = replayIobChange5Min,
            // UKFboost branch only -- feeds tier3BoostReferenceComparison()'s fast-carb-rebound
            // detection, see recentLowBgMgdl()'s own doc comment.
            recentLowBG = replayRecentLowBG,
            recentLowBG30 = replayRecentLowBG30,
            lastAlarmHypoAt = replayLastAlarmHypoAt,
            // Two Tier 3 UAM Boost entry triggers (BMild and BolusGiven bg3), replacing its own former
            // delta/ratio/acceleration gate entirely -- see determine_basal()'s own bmildBasicCriteriaMet
            // / bg3BasicCriteriaMet param doc comments. Snapshots captured once above, before each
            // automation's markRun, so a second query here would not see a just-consumed throttle as false.
            bmildBasicCriteriaMet = replayBmildBasicCriteriaMet,
            bg3BasicCriteriaMet = replayBg3BasicCriteriaMet,
            daytimeGateBypassOk = daytimeGateBypassOk(glucoseStatus.glucose),
            // One-cycle-stale, same convention as bgAcce (this class's own equivalent carry-forward) --
            // see lastAcceIsf's own doc comment for why. Feeds the observation-only acce_ISF shadow check
            // alone, never real dosing.
            acceIsfValue = replayAcceIsfValue,
            riseHold = nightRiseHoldsIobLimit(
                glucoseStatus.delta,
                glucoseStatus.shortAvgDelta,
                glucoseStatus.longAvgDelta,
                glucoseStatus.glucose,
            ),
        ).also {
            logAutoIsfReplayTrace(now, replayTraceInputs, it)
            val determineBasalResult = apsResultProvider.get().with(it)
            determineBasalResult.inputConstraints = inputConstraints
            determineBasalResult.autosensResult = autosensResult
            determineBasalResult.iobData = iobArray
            determineBasalResult.glucoseStatus = glucoseStatus
            determineBasalResult.currentTemp = currentTemp
            determineBasalResult.oapsProfileAutoIsf = oapsProfile
            determineBasalResult.mealData = mealData
            lastAPSResult = determineBasalResult
            logDelayedCheckInputs(glucoseStatus, determineBasalResult.smb)
            val followUpReq = it.insulinReq
            if (followUpReq != null && followUpReq.isFinite()) {
                // 2026-10-18: less the SMB of this same cycle, see followUpRequirementMilliU
                preferences.put(LongKey.ApsAutoIsfFollowUpInsulinReqMilliU, followUpRequirementMilliU(followUpReq, determineBasalResult.smb))
                preferences.put(LongKey.ApsAutoIsfFollowUpInsulinReqAt, now)
            }
            stepsCalculationSummary = buildString {
                append("Calculation: ${dateUtil.dateAndTimeString(now)}\nSource: $stepsSourceForDisplay")
                stepsAgeForDisplay?.let { age -> append("\nSample age at capture: ${age}s") }
                append("\nSteps 5 / 10 / 15 / 30 / 60 / 180 min:\n")
                append(listOf(steps5ForDisplay, oapsProfile.recent_steps_10_minutes,
                    steps15ForDisplay, oapsProfile.recent_steps_30_minutes,
                    oapsProfile.recent_steps_60_minutes, steps180ForDisplay).joinToString(" / "))
                if (missingStepsForDisplay.isNotEmpty())
                    append("\nWarning: ${missingStepsForDisplay.joinToString()} min missing; calculation substituted 0.")
                append("\n${activityOutcomeForDisplay ?: "Activity outcome unavailable"}")
                append("\nActivity sensitivity ratio: $activityRatio (1.0 = no activity adjustment)")
                append("\nCalculation completed; this does not confirm insulin delivery.")
            }
            lastCycleInsulinReq = it.insulinReq   // raw RT, not the APSResult wrapper -- that doesn't expose insulinReq
            // Mirrored into a preference (see LongKey.ApsAutoIsfLastCycleInsulinReqMilliU's own doc
            // comment) so DelayedBolusWorker, in a lower module that can't see this private field, can
            // still read the loop's current insulin requirement to cap its delayed dose.
            preferences.put(LongKey.ApsAutoIsfLastCycleInsulinReqMilliU, Math.round((it.insulinReq ?: 0.0) * 1000))
            lastAPSRun = now
            // HP1 override (2026-11-15): one HP1ov note for the first override of an episode (none in the last 30 min)
            if (it.reason.contains("HP1override:") && (it.units ?: 0.0) > 0.0 && readyToRun("Hp1OverrideNote", 30)) {
                addCarePortalNote("HP1ov")
                markRun("Hp1OverrideNote")
            }
            aapsLogger.debug(LTag.APS, "Result: $it")
            rxBus.send(EventAPSCalculationFinished())
        }

        // Tier 3 "UAM Boost" fired this cycle -- notify. DetermineBasalAutoISF.kt has no
        // addCarePortalNote()/sendSms() capability of its own (pure calculation class, no I/O), so it
        // just sets this flag; this is the one place that reads it back and fires the actual
        // notification, matching this file's own established pattern of owning all side effects.
        if (determineBasalAutoISF.uamBoostFiredThisCycle) {
            sendSms("UamBoost: SMB boosted, IOB ${round(iobData.iob, 2)}U", noteTag = true)
            addCarePortalNote("UamBst", smsText = lastSmsText)
            addGraphAnnouncement("B")   // graph-only marker alongside the note above; no extra SMS/alert
            markRun("UamBst")
            // Pseudo-wizard "calc" entry (2026-10-04, per explicit request): a documentary-only BCR
            // row for a real Tier 3 SMB big enough to matter, so it shows up in Treatments/history
            // with the same kind of carb+FPU annotation a real wizard entry would carry. BCR-only --
            // see insertUamTier3PseudoWizardEntry()'s own doc comment for why no Bolus/Carbs record
            // is inserted alongside it.
            // 2026-10-16, per explicit request: full AAPS on the Virtual pump only. On 16 Oct it ran on Live (a real pump).
            // 2026-12-20, per explicit request: on the real pump as well, and the size that starts it is 10% of max IOB
            // instead of a flat 1 U, so it follows the setting rather than a number that drifts away from it. On 20 Dec both
            // Tier 3 boosts (1.4 U at 09:38, 1.75 U at 14:36) were over that line with max IOB around 9.3. The parts
            // themselves are unchanged: the pseudo fat and protein below size them, each one is checked on its own, and the
            // series starts an hour after the boost rather than half an hour.
            (lastAPSResult?.smb ?: 0.0).let { smbDelivered ->
                val maxIob = constraintsChecker.getMaxIOBAllowed().value()
                val boostFpuFloor = UAM_BOOST_FPU_MAX_IOB_SHARE * maxIob
                if (boostFpuFloor > 0.0 && smbDelivered >= boostFpuFloor && !config.AAPSCLIENT) {
                    aapsLogger.info(
                        LTag.APS,
                        "UamBoost FPU: SMB ${round(smbDelivered, 2)}U is at or over ${round(boostFpuFloor, 2)}U " +
                            "(${round(UAM_BOOST_FPU_MAX_IOB_SHARE * 100, 1)}% of max IOB ${round(maxIob, 2)}U) - scheduling the series"
                    )
                    insertUamTier3PseudoWizardEntry(smbDelivered)
                }
            }
        }
        // T3AcceISF CarePortal note removed 2026-08-27 (block itself removed in DetermineBasalAutoISF.kt,
        // per explicit instruction -- no longer wanted).
        // Added 2026-08-24: observation-only, same no-I/O split as uamBoostFiredThisCycle above --
        // CarePortal note only, deliberately no sendSms/graph announcement (explicit instruction: note-only
        // initially), and has never touched dosing.
        if (determineBasalAutoISF.tier3FastCarbReboundObservedThisCycle) {
            addCarePortalNote("T3FastCarb")
        }

        // Same no-I/O split as T3FastCarb above -- CarePortal note only for the "recent-low rebound
        // guard" (DetermineBasalAutoISF.kt, halves microBolus after a recent low + carb/artifact
        // rebound), which previously only appended to rT.reason with no visible note at all.
        if (determineBasalAutoISF.recentLowReboundGuardFiredThisCycle) {
            preferences.put(LongNonKey.LastLoRebAppliedAt, dateUtil.now())
            addCarePortalNote("LoReb")
        }

        checkAndAttemptWifiRecovery(now)

        autoIsfValues.timestamp = now
        autoIsfValues.smbDeliveryRatio = smb_delivery_ratio
        autoIsfValues.iob = iobData.iob
        // Read directly from local prefs here — this whole function only ever runs on the device
        // actually executing AutoISF (the master), never on an AAPSClient follower, so there's no
        // sync concern on this side. NSDeviceStatusHandler.kt reconstructs these two fields from the
        // AcceIsfWeight:/FslCalSlope: reason-text lines above when building the client's own AIV row.
        autoIsfValues.acceIsfWeight = bgAccel_ISF_weight
        autoIsfValues.fslCalSlope = preferences.get(DoubleKey.FslCalSlope)
        lastAPSResult?.let { result ->
            autoIsfValues.insulinReq = result.json()?.optDouble("insulinReq", 0.0) ?: 0.0
            autoIsfValues.tbrRate    = if (currentTemp.rate > 0.0 && currentTemp.duration > 0) currentTemp.rate else result.rate
            autoIsfValues.smbDelivered = result.smb
            (result.rawData() as? RT)?.let { rt ->
                rt.autoIsfAcce  = autoIsfValues.acceIsf
                rt.autoIsfBg    = autoIsfValues.bgIsf
                rt.autoIsfPp    = autoIsfValues.ppIsf
                rt.autoIsfDura  = autoIsfValues.duraIsf
                rt.autoIsfFinal = autoIsfValues.finalIsf
                // Opposite direction from the four fields above: uci has no independent computation in
                // this plugin, so it flows FROM rt (set in DetermineBasalAutoISF.kt) INTO autoIsfValues
                // here, for local persistence below.
                autoIsfValues.uamCarbImpact = rt.autoIsfUamCarbImpact ?: 0.0
                // Same direction as autoIsfAcce/Bg/Pp/Dura/Final above -- computed here, copied into rt
                // for outbound sync. See computeUkfRawBgl() below.
                autoIsfValues.ukfRawBgl = computeUkfRawBgl()
                rt.autoIsfUkfRawBgl = autoIsfValues.ukfRawBgl
                // The states go out with the result, so a client shows the real current ones (2026-10-21)
                if (preferences.get(BooleanKey.AutomationStatesEnabled)) {
                    val states = automationStateService.getAllStates()
                    if (states.isNotEmpty()) {
                        rt.automationStatesCurrent = JSONObject().apply { states.forEach { (name, value) -> put(name, value) } }.toString()
                        rt.automationStatesValues = JSONObject().apply {
                            states.forEach { (name, _) -> put(name, JSONArray(automationStateService.getStateValues(name))) }
                        }.toString()
                    }
                }
                rt.autoIsfSettingsSnapshot = autoIsfSettingsSnapshot()
                rt.autoIsfListValues = autoIsfListValues(preferences, profileFunction.getOriginalProfileName())
                // Dedicated, unconditional reason lines for the client-sync fallback (see
                // NSDeviceStatusHandler.kt). Unlike the existing consoleLog.add() text for these
                // same values (which is conditional on which branch fired, and consoleLog doesn't
                // reliably survive the NS round-trip anyway), these always append exactly one line
                // with a fixed format — same reliable pattern already used for bg_acce/Delta/SDelta.
                rt.reason.append("SMB delivery ratio: ${round(autoIsfValues.smbDeliveryRatio, 2)} ;")
                rt.reason.append("MildBst: ${round(preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio), 2)} ;")
                rt.reason.append("iobThEffectiveU: ${round(autoIsfValues.iobThEffective, 2)} ;")
                rt.reason.append("FslCalSlope: ${round(preferences.get(DoubleKey.FslCalSlope), 2)} ;")
                rt.reason.append("AcceIsfWeight: ${round(bgAccel_ISF_weight, 2)} ;")
                // For the ppwt column of a KMP client's AutoISF table (2026-10-21, per explicit request)
                rt.reason.append("ppIsfWeight: ${round(pp_ISF_weight, 2)} ;")
                // 2026-12-06, per explicit request: the running profile and its tier, for the graph pill of a v4 client
                profileTierText().takeIf { it.isNotBlank() }?.let { rt.reason.append("ProfTier: $it ;") }
                // LowBG state, logged EVERY cycle (not only when the recent-low rebound guard in
                // DetermineBasalAutoISF.kt actually fires) so the exporter's LowBG column shows whether
                // the guard was armed at any given row, not merely where it bit. That distinction is the
                // whole point of the column: it lets a low be reviewed afterwards to see whether the
                // guard WOULD have applied, which is what validates the threshold. Written into reason
                // rather than persisted as a new AIV field, following the same precedent as the ppWeight
                // and AcceIsfWeight lines above -- reason text survives the NS round-trip and is already
                // regex-parsed on client builds, so no DB column or migration is needed for it.
                rt.reason.append("LowBGrecent: ${if (checkAutomationState("LowBG", "50recent")) "Y" else "N"} ;")
                // Comparison-only UKF1 parabola / hypothetical acce_ISF (Live+Virtual, not Client).
                // Same no-DB-migration pattern as LowBGrecent / AcceIsfWeight. Does not feed dosing.
                if (!config.AAPSCLIENT) {
                    rt.reason.append("ukf1Acce: ${round(lastUkf1BgAcceleration, 3)} ;")
                    rt.reason.append("ukf1AcceISF: ${round(lastUkf1AcceIsf, 3)} ;")
                }
            }
        }
        disposable += persistenceLayer.insertOrUpdateAutoIsfValues(autoIsfValues).subscribe()
        rxBus.send(EventOpenAPSUpdateGui())
    }

    /**
     * The running profile and its tier for the "ProfTier:" reason line (2026-12-06, per explicit request), e.g.
     * "Standard 2 · tAS". Same tier rules as the overview's tier chip and the v4 loop row; names match without end
     * spaces or capitals.
     */
    private fun profileTierText(): String {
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
        val text = if (tier.isEmpty()) shown else "$shown · $tier"
        val capped = text.take(60)
        val hold = roleHoldText(standingRoleHolds()) { dateUtil.timeString(it) }
        return (if (hold.isEmpty()) capped else "$capped $hold").replace(";", ",")
    }

    /**
     * The rules holding the role tier away from the rung it was on, for the "ProfTier:" line and so the v4 client's
     * press-and-hold pill can show it (2026-12-25, per explicit request). Before this there was nowhere at all to see
     * what the loop would give back, or which rule was holding it.
     *
     * The steroid slot is left out, because it saves a steroid profile and not a tier rung, so a tier letter for it
     * would be a guess. A standing reduction is left out too: the overview's tier chip already answers that one, and it
     * is a different question (what 100% of the running profile would be, not where a rule will put the roles back).
     *
     * An active escalation whose saved rung does not read as a number counts as tier A, the same safe read the revert
     * takes: tier A asks for less insulin than tier B.
     */
    override fun roleReversionText(): String =
        if (config.AAPSCLIENT) "" else roleHoldText(standingRoleHolds()) { dateUtil.timeString(it) }

    private fun standingRoleHolds(): List<RoleHold> {
        val now = dateUtil.now()
        fun rung(key: StringKey, fallback: Int) = preferences.get(key).trim().toIntOrNull()?.takeIf { it in 0..2 } ?: fallback
        val nightUntil = preferences.get(LongKey.ApsAutoIsfNightFloorUntil)
        val nightFrom = preferences.get(StringKey.ApsAutoIsfNightFloorFrom).trim()
        // A running reduction parks the whole ladder (see reductionHolds), so the rung it holds is the live one and the
        // clock is the reduction's own end. The pill's tier letter describes the profile on top, this the ladder under it.
        val reduction = persistenceLayer.getProfileSwitchActiveAt(now)?.takeIf { it.isValid && it.percentage != 100 }
        return listOf(
            RoleHold(
                ROLE_HOLD_REDUCTION,
                if (reduction == null) -1 else sharedRoleLadderIndex(),
                untilMs = reduction?.let { if (it.duration > 0L) it.timestamp + it.duration else 0L } ?: 0L
            ),
            RoleHold(
                ROLE_HOLD_STUCK_HIGH,
                if (preferences.get(BooleanKey.ApsAutoIsfStuckHighTierCActive)) rung(StringKey.ApsAutoIsfStuckHighTierCPrevRung, 0) else -1
            ),
            RoleHold(
                ROLE_HOLD_DAY_FLOOR,
                if (preferences.get(BooleanKey.ApsAutoIsfDayTierBFloorActive)) rung(StringKey.ApsAutoIsfDayTierBFloorPrevRung, 0) else -1
            ),
            // The night low floor saves the name it left, not a rung, and its switch is a timed one: once that has run
            // out it is holding nothing, whatever the saved name still says.
            RoleHold(
                ROLE_HOLD_NIGHT_FLOOR,
                if (nightUntil > now) configuredProfileRole(
                    nightFrom, standardRoleLadder.map { preferences.get(it).trim() }, lowRoleLadder.map { preferences.get(it).trim() }
                )?.index ?: -1 else -1,
                untilMs = nightUntil
            ),
            RoleHold(ROLE_HOLD_ACTIVITY, rung(StringKey.ApsAutoIsfActivityPrevRung, -1))
        )
    }

    /** Stable, sorted snapshot mirrored to AAPSClient with each AutoISF device-status result. */
    private fun autoIsfSettingsSnapshot(): String {
        val lines = mutableListOf<String>()
        lines.add("configuration_flavor = ${config.FLAVOR}")
        lines.add("configuration_version = ${config.VERSION_NAME} (${config.HEAD.substringAfterLast("-g").take(4)})") // 2026-12-06: with the commit
        lines.add("configuration_application_id = ${config.APPLICATION_ID}")
        lines.add("configuration_profile = ${profileFunction.getProfileName()}")
        BooleanKey.entries.filter { it.name.contains("AutoIsf") }.forEach { lines.add("${it.key} = ${preferences.get(it)}") }
        IntKey.entries.filter { it.name.contains("AutoIsf") }.forEach { lines.add("${it.key} = ${preferences.get(it)}") }
        DoubleKey.entries.filter { it.name.contains("AutoIsf") }.forEach {
            lines.add("${it.key} = ${String.format(Locale.US, "%.2f", preferences.get(it))}")
        }
        UnitDoubleKey.entries.filter { it.name.contains("AutoIsf") }.forEach {
            lines.add("${it.key} = ${String.format(Locale.US, "%.2f", preferences.get(it))}")
        }
        StringKey.entries.filter { it.name.contains("AutoIsf") }.forEach { lines.add("${it.key} = ${preferences.get(it)}") }
        LongKey.entries.filter { it.name.contains("AutoIsf") }.forEach { lines.add("${it.key} = ${preferences.get(it)}") }
        // These are live calibration values but their enum names do not contain "AutoIsf", so the
        // generic filters above would otherwise omit the day-0/day-1 sensor-age override actually in use.
        lines.add("${DoubleKey.FslCalSlope.key} = ${String.format(Locale.US, "%.2f", preferences.get(DoubleKey.FslCalSlope))}")
        lines.add("${DoubleKey.FslCalOffset.key} = ${String.format(Locale.US, "%.2f", preferences.get(DoubleKey.FslCalOffset))}")
        // List1 also exposes these settings, whose enum names do not contain "AutoIsf".
        lines.add("${BooleanKey.FslUseUkfSmoothing.key} = ${preferences.get(BooleanKey.FslUseUkfSmoothing)}")
        lines.add("${IntKey.OverviewBolusPercentage.key} = ${preferences.get(IntKey.OverviewBolusPercentage)}")
        lines.add("${IntKey.InsulinOrefPeak.key} = ${preferences.get(IntKey.InsulinOrefPeak)}")
        // DetermineBasalAutoISF reads these activity settings directly although their enum names do
        // not contain "AutoIsf". Include them so a replay never silently substitutes defaults.
        lines.add("${BooleanKey.ActivityMonitorStepsActive.key} = ${preferences.get(BooleanKey.ActivityMonitorStepsActive)}")
        lines.add("${BooleanKey.ActivityMonitorStepsInactive.key} = ${preferences.get(BooleanKey.ActivityMonitorStepsInactive)}")
        lines.add("${DoubleKey.ActivityMonitorRatio.key} = ${String.format(Locale.US, "%.4f", preferences.get(DoubleKey.ActivityMonitorRatio))}")
        lines.add("${BooleanKey.AutomationStatesEnabled.key} = ${preferences.get(BooleanKey.AutomationStatesEnabled)}")
        // List 2 exposes this non-AutoIsf preference too; mirror it so AAPSClient shows the pump's
        // real ON/OFF state before sending the 5.198 relay rather than its unrelated local value.
        lines.add("${BooleanKey.AutomationCodedLocationsEnabled.key} = ${preferences.get(BooleanKey.AutomationCodedLocationsEnabled)}")
        lines.add("${StringKey.AutomationLocationSmsDeviceModel.key} = ${preferences.get(StringKey.AutomationLocationSmsDeviceModel)}")
        // Names / sidecar / running floor only — never parse the 90MB APK or walk Download here.
        val cache = preferences.get(LongKey.ApsAutoIsfApkNewestNnn).takeIf { it > 0L }?.toInt()
        val cheap = Aaps333NewestApk.cheapNewestNnn(context.packageManager, context.packageName, cache)
        if (cheap != null && (cache == null || cheap > cache)) rememberNewestApkNnn(cheap)
        REQUIRED_AUTOMATION_STATES.keys.sorted().forEach { stateName ->
            lines.add("automation_state_$stateName = ${automationStateService.getState(stateName)}")
        }
        return lines.sorted().joinToString("\n")
    }

    /**
     * Emit one complete, versioned replay record after determine_basal() has returned.
     *
     * The payload is base64/chunked because Android/logcat has a per-line size limit. The ordinary
     * AAPS file logger keeps the marker lines, and tools/oref-digital-twin reassembles them. Recording
     * is deliberately off by default and this function has no path back into the dosing result.
     */
    private fun logAutoIsfReplayTrace(now: Long, inputs: Map<String, Any?>, result: RT) {
        if (!preferences.get(BooleanKey.ApsAutoIsfReplayTraceEnabled)) return
        runCatching {
            val payload = JSONObject()
                .put("schema_version", 1)
                .put("controller", "aaps-autoisf-ukf3426")
                .put("captured_at", now)
                .put(
                    "build",
                    JSONObject()
                        .put("flavor", config.FLAVOR)
                        .put("version", config.VERSION_NAME)
                        .put("application_id", config.APPLICATION_ID)
                )
                .put(
                    "source_sha256",
                    JSONObject()
                        .put(
                            "plugins/aps/src/main/kotlin/app/aaps/plugins/aps/openAPSAutoISF/DetermineBasalAutoISF.kt",
                            AutoIsfReplaySourceIdentity.DETERMINE_BASAL_SHA256
                        )
                        .put(
                            "plugins/aps/src/main/kotlin/app/aaps/plugins/aps/openAPSAutoISF/OpenAPSAutoISFPlugin.kt",
                            AutoIsfReplaySourceIdentity.OPENAPS_PLUGIN_SHA256
                        )
                )
                .put("profile_name", profileFunction.getProfileName())
                .put("preference_snapshot", autoIsfSettingsSnapshot())
                .put("inputs", JSONObject(Gson().toJson(inputs)))
                .put("result", JSONObject(result.serialize()))
                .toString()
            val encoded = Base64.encodeToString(payload.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val traceId = "$now-${System.nanoTime()}"
            val chunks = encoded.chunked(2800)
            aapsLogger.debug(LTag.APS, "AUTOISF_REPLAY_BEGIN $traceId ${chunks.size}")
            chunks.forEachIndexed { index, chunk ->
                aapsLogger.debug(LTag.APS, "AUTOISF_REPLAY_DATA $traceId ${index + 1}/${chunks.size} $chunk")
            }
            aapsLogger.debug(LTag.APS, "AUTOISF_REPLAY_END $traceId")
        }.onFailure { error ->
            aapsLogger.error(LTag.APS, "AutoISF replay trace capture failed", error)
        }
    }

    // List 2 "Loop interval" 5.234 relayed by a Client as a coded temp target: same toggle as the local handler, kept out of
    // invoke() (64KB method limit).
    private fun applyLoopIntervalToggleTT() {
        if (readyToRun("LoopIntervalToggleTT", 2) && activeTtNear(5.234, 0.0001)) {
            val newState = !preferences.get(BooleanKey.ApsAutoIsfLoopEveryMinute)
            preferences.put(BooleanKey.ApsAutoIsfLoopEveryMinute, newState)
            cancelCurrentTempTarget()
            sendSms("Loop interval: ${if (newState) "every 1 min" else "every 5 min"}", noteTag = true)
            addCarePortalNote(if (newState) "Loop1m" else "Loop5m", smsText = lastSmsText)
            rxBus.send(EventRefreshOverview("Loop interval toggled", true))
            markRun("LoopIntervalToggleTT")
        }
    }

    // Called once per loop from invoke(): the three additions of 2026-10-08, kept out of invoke() itself (64KB method limit).
    private fun overnightLowAndCompressionChecks(glucoseMgdl: Double, iob: Double, iobExplainedFall5Mgdl: Double) {
        ukfAvg60LowAlarm(glucoseMgdl, iob)
        compressionNotes(dateUtil.now(), iobExplainedFall5Mgdl)
        applyDeferredAlarmHypoState(dateUtil.now())
        oneMinuteLoopTierAReset(dateUtil.now())
        oneTimeSmbBaselineReset(dateUtil.now())
        oneTimeMildBoostReset(dateUtil.now())
    }

    // UkfRawAvg60Low (2026-10-08, per explicit request): ALERT ONLY. Between 00:00 and 07:00, when the 60-minute average
    // of ukfRawBgl (the saved AIV rows plus the current UKF raw value) is under 3.0 mmol/L, send the hypo alarm, and repeat
    // it every 30 minutes while the average stays under. Averaging over an hour is what makes this ignore a short
    // compression dip. No state writes (no AlarmRecent / LowBG), no tier or profile change, nothing in dosing reads it.
    // The 22:00-07:30 quiet window of AlarmHypo1/2 does not apply: this one is meant to wake. Needs at least 6 rows
    // spanning 30 minutes, so missing or stale data cannot trigger it.
    private fun ukfAvg60LowAlarm(glucoseMgdl: Double, iob: Double) {
        if (!isTimeBetween(0, 0, 7, 0) || !readyToRun("UkfRawAvg60Low", 30)) return
        val nowMs = dateUtil.now()
        val rows = persistenceLayer.getAutoIsfValuesFromTimeToTime(nowMs - T.mins(60).msecs(), nowMs).filter { it.ukfRawBgl > 0.0 }
        val currentUkfRaw = computeUkfRawBgl()
        val values = rows.map { it.ukfRawBgl } + listOfNotNull(currentUkfRaw.takeIf { it > 0.0 })
        val spanMs = if (rows.isEmpty()) 0L else nowMs - rows.minOf { it.timestamp }
        if (values.size < 6 || spanMs < T.mins(30).msecs()) return
        val avg = values.average()
        if (avg >= 3.0 * GlucoseUnit.MMOLL_TO_MGDL) return
        val avgText = "AlarmHypo60: 60-min avg UKFrawBGL=${String.format("%.1f", avg / 18.016)} (<3.0)" +
            " UKFrawG=${String.format("%.1f", currentUkfRaw / 18.016)} g=${String.format("%.1f", glucoseMgdl / 18.016)}" +
            " iob=${String.format("%.2f", iob)}"
        sendSms(avgText)
        sendSmsToNumbers(avgText, StringKey.SmsAlarmHypo1Numbers)
        uiInteraction.addNotification(id = 9012, text = "H60 avg ${String.format("%.1f", avg / 18.016)}", level = Notification.URGENT)
        addGraphAnnouncement("____H60")
        addCarePortalNote("AvgLow60")
        markRun("UkfRawAvg60Low")
    }

    // One-time revert (2026-10-08, per explicit request): the first time the loop is seen running at 1-minute intervals
    // (four loop runs in a row, 30-90 seconds apart, with "Loop every minute" on), put the Standard and Low roles back on
    // Tier A (Standard100 / Low70) and switch the running profile if it was the previous Standard or Low role -- the same
    // reset LowBgTierAReset uses. The latch is saved first, so it happens once only, ever, even if the roles were already on A.
    private val recentLoopRunAts = ArrayDeque<Long>()

    private fun oneMinuteLoopTierAReset(now: Long) {
        recentLoopRunAts.addLast(now)
        while (recentLoopRunAts.size > 4) recentLoopRunAts.removeFirst()
        if (preferences.get(LongKey.ApsAutoIsfOneMinuteTierAResetAt) > 0L) return
        if (!preferences.get(BooleanKey.ApsAutoIsfLoopEveryMinute) || recentLoopRunAts.size < 4) return
        val gaps = recentLoopRunAts.zipWithNext { a, b -> b - a }
        if (gaps.any { it !in 30_000L..90_000L }) return
        preferences.put(LongKey.ApsAutoIsfOneMinuteTierAResetAt, now)
        val changed = resetStandardAndLowTiersToA(
            reason = "OneMinuteLoopTierA (one-time: loop now every minute)",
            note = "TierARst1m",
            throttleKey = "OneMinuteTierAReset",
            throttleMinutes = 1
        )
        aapsLogger.info(LTag.APS, "One-time Tier A revert after the loop reached 1-minute intervals: roles changed=$changed")
    }

    // One-time reset (2026-12-10, per explicit request): the StuckHighTierC-off bug above drained the SMB delivery baseline
    // to 0.10. Put it back to its 0.14 default once. A higher baseline is left alone. The live ratio follows when it sits at
    // the old baseline, so the next DelOff does not wait for a boost. The latch is saved first, so this runs once only.
    private fun oneTimeSmbBaselineReset(now: Long) {
        if (preferences.get(LongKey.ApsAutoIsfSmbBaselineResetAt) > 0L) return
        preferences.put(LongKey.ApsAutoIsfSmbBaselineResetAt, now)
        val oldBaseline = preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline)
        if (oldBaseline >= SMB_BASELINE_DEFAULT) return
        preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryBaseline, SMB_BASELINE_DEFAULT)
        if (abs(smb_delivery_ratio - oldBaseline) <= 0.001) preferences.put(DoubleKey.ApsAutoIsfSmbDeliveryRatio, SMB_BASELINE_DEFAULT)
        aapsLogger.info(LTag.APS, "One-time SMB baseline reset ${round(oldBaseline, 2)} -> $SMB_BASELINE_DEFAULT")
        addCarePortalNote(compactSettingNote("SB", SMB_BASELINE_DEFAULT, 2, omitLeadingZero = true))
    }

    // One-time reset (2026-12-11, per explicit request): the same bug drained MildBst to 0.10. Put it back to its 0.20
    // default once, with its own latch. A higher value is left alone.
    private fun oneTimeMildBoostReset(now: Long) {
        if (preferences.get(LongKey.ApsAutoIsfMildBoostResetAt) > 0L) return
        preferences.put(LongKey.ApsAutoIsfMildBoostResetAt, now)
        val oldMild = preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio)
        if (oldMild >= MILD_BOOST_DEFAULT) return
        preferences.put(DoubleKey.ApsAutoIsfMildBoostRatio, MILD_BOOST_DEFAULT)
        aapsLogger.info(LTag.APS, "One-time MildBst reset ${round(oldMild, 2)} -> $MILD_BOOST_DEFAULT")
        addCarePortalNote(compactSettingNote("SM", MILD_BOOST_DEFAULT, 2, omitLeadingZero = true))
    }

    // Compression notes, rebuilt 2026-11-19, per explicit request (see CompressionDetector): on EVERY master (not a client), 22:30 to
    // 08:00 only. The drop itself is the event: "CompSusp" note and alert at once, no 15 minute wait. Only carbs in the last 30 minutes
    // stop it (boluses and SMBs are in the insulin-on-board check); a new drop needs 10 minutes since the last trigger. "CompConf"
    // follows on a sharp rebound within 2 hours, as before. The notes sync, so a client shows them. Dosing: on the virtual-pump phone
    // the deferred hypo alarm states are not set within 60 minutes of a CompSusp (compressionWarningWithinHour), now counted from the
    // drop; Live and other phones keep setting them as before. Where the readings carry no raw value (a master fed from Nightscout
    // without it) the glucose value is used instead. Since 2026-11-20 the drop is checked on the raw readings themselves (not the
    // UKF-smoothed series) and must be flagged on two loop cycles in a row (compressionFirstFlagAt).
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
    /** When the compression check first flagged the current drop (0 = not flagged last cycle); in memory only. */
    private var compressionFirstFlagAt = 0L

    /**
     * 2026-12-26, per explicit request: a reduction that began after the suspected fall ends when the rebound confirms the fall
     * was the sensor, not the glucose. 25 December: CompSusp at 23:05, a Set50 at 23:11 putting the running profile on at 50% for
     * 360 minutes, CompConf at 23:42 - and the halved profile still ran at 02:28, while BG climbed 6.0 to 10.8 mmol. The
     * reduction answered a reading that was never real, so the confirmation is the moment to take it back.
     *
     * Only a switch made after the fall is ended, so a reduction that was already running is left as it is.
     */
    private fun endReductionStartedByCompression(now: Long, suspectAt: Long) {
        if (suspectAt <= 0L) return
        val running = (profileFunction.getProfile() as? ProfileSealed.EPS)?.value ?: return
        if (running.originalPercentage == 100) return
        val switch = persistenceLayer.getProfileSwitchActiveAt(now) ?: return
        if (switch.timestamp < suspectAt) return
        aapsLogger.info(LTag.APS, "CompConf: the ${running.originalPercentage}% switch began after the suspected fall - back to 100%")
        applyCurrentProfileAt100("CompConf reduction end")
        addCarePortalNote("CompOff")
    }

    private fun compressionNotes(now: Long, iobExplainedFall5Mgdl: Double) {
        // 2026-11-19, per explicit request: every master (was the virtual-pump phone only); clients record nothing.
        if (config.AAPSCLIENT) return
        val suspectAt = preferences.get(LongKey.ApsAutoIsfCompressionSuspectAt)
        val confirmedAt = preferences.get(LongKey.ApsAutoIsfCompressionConfirmedAt)
        // A trigger left waiting by the old rules is not used any more
        if (preferences.get(LongKey.ApsAutoIsfCompressionTriggerAt) > 0L) preferences.put(LongKey.ApsAutoIsfCompressionTriggerAt, 0L)
        val reboundPending = suspectAt > 0L && confirmedAt < suspectAt && now - suspectAt <= T.mins(CompressionDetector.PENDING_MINUTES).msecs()
        val from = listOfNotNull(
            now - T.mins(CompressionDetector.LOOKBACK_MINUTES).msecs(),
            if (reboundPending) suspectAt - T.mins(25).msecs() else null
        ).min()
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(from, now, ascending = true)
            .mapNotNull { gv -> (gv.noise?.takeIf { it > 10.0 } ?: gv.value).takeIf { it > 10.0 }?.let { gv.timestamp to it } }
            .sortedBy { it.first }
        if (readings.size < 3) return
        val mealMinutes = minutesSinceLastMealEvent() ?: Int.MAX_VALUE
        if (reboundPending && mealMinutes >= 15 && CompressionDetector.rebounded(readings, suspectAt)) {
            preferences.put(LongKey.ApsAutoIsfCompressionConfirmedAt, now)
            addCarePortalNote("CompConf")
            endReductionStartedByCompression(now, suspectAt)
            uiInteraction.addNotificationValidFor(
                id = 9014, text = "Compression confirmed: sharp rebound after the fall at ${dateUtil.timeString(suspectAt)}. Note only.",
                level = Notification.NORMAL, validMinutes = 120
            )
        }
        if (!CompressionDetector.inHours(minuteOfDayAt(now))) return
        if (now - suspectAt < T.mins(CompressionDetector.MIN_GAP_MINUTES).msecs()) return
        // Only carbs stop it (2026-11-19): boluses and SMBs are in the insulin-on-board check
        val recentCarbs = persistenceLayer.getCarbsFromTime(now - T.mins(30).msecs(), ascending = false).blockingGet()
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
            preferences.put(LongKey.ApsAutoIsfCompressionSuspectAt, now)
            addCarePortalNote("CompSusp")
            aapsLogger.info(
                LTag.APS,
                "CompSusp: ${String.format("%.1f", s.fromMgdl / 18.016)} to ${String.format("%.1f", s.toMgdl / 18.016)} mmol in ${s.fallMinutes} min, " +
                    "insulin explains ${String.format("%.2f", s.explainedMgdl / 18.016)}, 15 min before: steepest 5 min fall " +
                    "${String.format("%.1f", s.priorSteepestFallMgdl / 18.016)}, net ${String.format("%+.1f", s.priorNetChangeMgdl / 18.016)} mmol"
            )
            uiInteraction.addNotificationValidFor(
                id = 9013,
                text = "Compression suspected: sudden fall ${String.format("%.1f", s.fromMgdl / 18.016)} to ${String.format("%.1f", s.toMgdl / 18.016)} mmol " +
                    "in ${s.fallMinutes} min at ${dateUtil.timeString(now)}, after a flat or rising 15 min. No carbs. Note only.",
                level = Notification.NORMAL, validMinutes = 120
            )
        }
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
    // List 1 "Hypo alarm state (manual)" (2026-10-09, per explicit request): 5.240 sets AlarmHypo = AlarmRecent and writes the saved alarm time
    // (now, or the stale-state clear would remove it next loop); 5.242 sets NoAlarmRecent. Kept out of invoke() (64KB method limit). A clear also
    // stops a waiting hypo alarm from setting the state 15 minutes later (its LowBG and alarm time still follow).
    private fun applyAlarmHypoStateTT() {
        if (readyToRun("AlarmHypoStateSetTT", 2) && activeTtNear(5.240, 0.0001)) {
            cancelCurrentTempTarget()
            setAutomationState("AlarmHypo", "AlarmRecent")
            preferences.put(LongKey.ApsAutoIsfLastAlarmHypoAt, dateUtil.now())
            sendSms("AlarmHypo state set by List 1: AlarmRecent", noteTag = true)
            addCarePortalNote("AHSet", smsText = lastSmsText)
            markRun("AlarmHypoStateSetTT")
        }
        if (readyToRun("AlarmHypoStateClearTT", 2) && activeTtNear(5.242, 0.0001)) {
            cancelCurrentTempTarget()
            setAutomationState("AlarmHypo", "NoAlarmRecent")
            if (preferences.get(LongKey.ApsAutoIsfAlarmStatePendingAt) > 0L) preferences.put(LongKey.ApsAutoIsfAlarmStateStepsBlocked, 1L)
            sendSms("AlarmHypo state cleared by List 1: NoAlarmRecent", noteTag = true)
            addCarePortalNote("AHClr", smsText = lastSmsText)
            markRun("AlarmHypoStateClearTT")
        }
    }

    // List 3 "Clean graph, no text" (2026-10-10, per explicit request): 5.244 does what CleanGraphTT (5.042) does and also turns the graph
    // text lines off (BooleanKey.ApsAutoIsfShowGraphText = false; hypoprediction stays). A Client relays this code like any other list
    // code; on the loop phone and the virtual phone the list applies it directly. Switched back on in Settings. Kept out of invoke()
    // (64KB method limit).
    private fun applyCleanGraphNoTextTT() {
        if (readyToRun("CleanGraphNoTextTT", 2) && activeTtNear(5.244, 0.0001)) {
            preferences.put(BooleanKey.ApsAutoIsfCleanGraphRequested, true)
            preferences.put(BooleanKey.ApsAutoIsfShowGraphText, false)
            cancelCurrentTempTarget()
            sendSms("CleanGraph: no SMBs/arrows, solid green, text lines off", noteTag = true)
            addCarePortalNote("CGrTx", smsText = lastSmsText)
            markRun("CleanGraphNoTextTT")
        }
        // List 3 "Graph back to normal" (2026-10-10, per explicit request): 5.246 undoes the above: SMB labels on, arrows and line normal
        // (a one-shot flag OverviewFragment applies) and the graph text lines on.
        if (readyToRun("GraphResetTT", 2) && activeTtNear(5.246, 0.0001)) {
            preferences.put(BooleanKey.ApsAutoIsfGraphResetRequested, true)
            preferences.put(BooleanKey.ApsAutoIsfShowGraphText, true)
            cancelCurrentTempTarget()
            sendSms("Graph back to normal: SMB labels/arrows, line colours, text lines on", noteTag = true)
            addCarePortalNote("CGrOn", smsText = lastSmsText)
            markRun("GraphResetTT")
        }
    }

    private fun deferAlarmHypoState(): Boolean = !config.AAPSCLIENT && activePlugin.activePump is VirtualPump

    /** A CompSusp in the last [minutes] minutes (OffHighProf, 2026-11-27). */
    private fun compressionSuspectedWithin(now: Long, minutes: Long): Boolean {
        val raisedAt = preferences.get(LongKey.ApsAutoIsfCompressionSuspectAt)
        return raisedAt > 0L && now - raisedAt in 0..T.mins(minutes).msecs()
    }

    /**
     * Any hypo or compression warning in the last [minutes] minutes.
     *
     * 2026-12-23, per explicit request: Shower12 must not drop iobTH to 12 just after one of these. Covers the
     * suspected compression low (CompSusp), its rebound (CompConf, the recovery), the gentle warning
     * (GentleHypoRisk) and the two hypo alarms. A fall that was really the sensor being lain on, or a hypo the
     * loop has just warned about, is not a shower, and 12% is the least protective iobTH there is.
     */
    private fun hypoOrCompressionWarningWithin(now: Long, minutes: Long): Boolean {
        val window = T.mins(minutes).msecs()
        fun recent(at: Long) = at > 0L && now - at in 0..window
        if (recent(preferences.get(LongKey.ApsAutoIsfCompressionSuspectAt))) return true
        if (recent(preferences.get(LongKey.ApsAutoIsfCompressionConfirmedAt))) return true
        return listOf("GentleHypoRisk", "AlarmHypo1", "AlarmHypo2").any { recent(lastRunTimestamps[it] ?: 0L) }
    }

    private fun compressionWarningWithinHour(now: Long): Boolean {
        val raisedAt = preferences.get(LongKey.ApsAutoIsfCompressionSuspectAt)
        return raisedAt > 0L && now - raisedAt in 0..T.mins(60).msecs()
    }

    // Whether the alarm may be marked at all: the old 01:00-07:00 / steps-over-1000 block still applies except on the virtual phone.
    private fun hypoAlarmMarkAllowed(now: Long): Boolean = deferAlarmHypoState() || !hypoDropBlockedAt(now)

    private fun alarmSmsWithheld(now: Long): Boolean = deferAlarmHypoState() && hypoDropBlockedAt(now)

    // 2026-10-09, per explicit request: a low that follows walking must not set the AlarmHypo state (on every phone). Steps over 200 in the last
    // hour, or over 400 in the last 3 hours (400 is the 3 hour limit the SMB/rescue checks already use), at the moment of the alarm.
    // Also, 2026-10-09, per explicit request: the state is set only when glucose at the alarm is under 3.5 mmol/L (g is mg/dL).
    private fun alarmStateBlocked(g: Double): Boolean = recentSteps60Minutes > 200 || recentSteps180Minutes > 400 || g >= 3.5 * 18.0182

    // At the alarm: written at once on other phones (AlarmHypo only when the steps allow it); on the virtual phone only the wait is started
    // (it never restarts).
    private fun markHypoAlarm(now: Long, g: Double) {
        if (!deferAlarmHypoState()) {
            setAutomationState("LowBG", "50recent")
            if (!alarmStateBlocked(g)) setAutomationState("AlarmHypo", "AlarmRecent")
            preferences.put(LongKey.ApsAutoIsfLastAlarmHypoAt, now)
            return
        }
        if (preferences.get(LongKey.ApsAutoIsfAlarmStatePendingAt) == 0L) {
            preferences.put(LongKey.ApsAutoIsfAlarmStatePendingAt, now)
            preferences.put(LongKey.ApsAutoIsfAlarmStateStepsBlocked, if (alarmStateBlocked(g)) 1L else 0L)
        }
    }

    private fun applyDeferredAlarmHypoState(now: Long) {
        val pendingAt = preferences.get(LongKey.ApsAutoIsfAlarmStatePendingAt)
        if (pendingAt <= 0L || now - pendingAt < T.mins(15).msecs()) return
        preferences.put(LongKey.ApsAutoIsfAlarmStatePendingAt, 0L)
        when {
            now - pendingAt > T.hours(2).msecs() -> aapsLogger.info(LTag.APS, "Hypo alarm wait dropped: older than 2 hours")
            compressionWarningWithinHour(now)    -> aapsLogger.info(LTag.APS, "Hypo alarm states not set: a compression warning was raised within the last 60 minutes")
            else                                 -> {
                setAutomationState("LowBG", "50recent")
                if (preferences.get(LongKey.ApsAutoIsfAlarmStateStepsBlocked) == 0L) {
                    setAutomationState("AlarmHypo", "AlarmRecent")
                    aapsLogger.info(LTag.APS, "Hypo alarm states (LowBG, AlarmHypo, alarm time) set 15 minutes after the alarm")
                } else {
                    aapsLogger.info(LTag.APS, "Hypo alarm states (LowBG, alarm time) set 15 minutes after the alarm; AlarmHypo not set: steps over 200 in 1 hour or over 400 in 3 hours, or glucose 3.5 mmol or more, at the alarm")
                }
                preferences.put(LongKey.ApsAutoIsfLastAlarmHypoAt, pendingAt)
            }
        }
    }

    // UKF-smoothed Raw BG (mg/dL), computed once per cycle and persisted into autoIsfValues.ukfRawBgl /
    // rt.autoIsfUkfRawBgl -- so PrepareBgDataWorker.kt (the graph) and AutoIsfHistoryExporter.kt (the
    // delta columns) can both just READ this value instead of each independently recomputing the UKF
    // smoothing pass over the raw signal, same reuse-not-recalculate intent as everything else that
    // already reads off autoIsfValues rather than redoing its own work.
    //
    // No calibration (slope=1.0, offset=0.0) -- was previously calibrated with a +0.10/-0.5 offset from
    // the live FslCalSlope/FslCalOffset settings, matching PrepareBgDataWorker.kt's graph line; both
    // reverted together to smoothing the raw noise value completely as-is. 60-min lookback: enough
    // context for the UKF's forward pass to settle and its RTS backward pass to have something to smooth
    // against, without querying more history than a single "what's the current smoothed raw value" call
    // actually needs. Uses smoothForDisplay() -- the same stateless, non-adaptive entry point the graph
    // uses -- so this never touches the live BG smoothing pipeline's own persisted/adaptive state either.
    private fun computeUkfRawBgl(): Double {
        val lookbackMs = T.mins(60).msecs()
        val rawReadings = persistenceLayer.getBgReadingsDataFromTimeToTime(dateUtil.now() - lookbackMs, dateUtil.now(), false)
            .filter { it.noise != null && it.noise!! > 10.0 }
            .sortedByDescending { it.timestamp }
        if (rawReadings.isEmpty()) return 0.0
        // Newest-first in, newest-first out (see smoothForDisplay()'s own contract) -- index 0 is the
        // smoothed raw/noise value for "right now", independent of the live AAPS BGL mode.
        return ukfSmoothing.smoothForDisplay(rawReadings.map { it.timestamp to it.noise!! }).firstOrNull() ?: 0.0
    }

    // This IS the single choke point behind glucoseStatusProvider.glucoseStatusData app-wide whenever
    // this plugin is the active APS (GlucoseStatusProviderImpl.getGlucoseStatusData() just calls
    // activePlugin.activeAPS.getGlucoseStatusData()) -- so overriding here, rather than patching
    // invoke()'s/autoISF()'s own local reads separately, is what makes the ApsAutoIsfUseUkf1ForDosing
    // toggle below apply consistently everywhere within this plugin's own dosing math (invoke(),
    // autoISF()'s ISF-weight calc) without a second, easy-to-miss patch site. It also means the Wizard/
    // QuickWizard calculator, TriggerBg/TriggerDelta automation triggers, the Overview widget, wear/
    // Tizen, and SMS "bg" replies would all agree with the same UKF1-based number while the toggle is
    // on -- a deliberate consequence, not scope creep: those all read the SAME "what's AutoISF's current
    // glucose status" answer this plugin is the authority for while active, so silently disagreeing with
    // AutoISF's own dosing math would be worse than being consistent with it.
    override fun getGlucoseStatusData(allowOldData: Boolean): GlucoseStatus? {
        val base = glucoseStatusCalculatorAutoIsf.getGlucoseStatusData(allowOldData) as? GlucoseStatusAutoIsf
            ?: return glucoseStatusCalculatorAutoIsf.getGlucoseStatusData(allowOldData)
        return applyUkf1DosingOverride(base)
    }

    // Added 2026-08-23. Substitutes the literal "UKF1" comparison series (smoothForDisplay() over raw/
    // noise readings, via the already-existing ukf1RecentHistory()/ukf1DeltaMetrics()/
    // ukf1AccelerationMetrics() helpers built for the UKFcheck comparison work) for whichever smoothing
    // algorithm is actually live -- LibreSpecial EMA by default, or UKFset1/LibreSpecial-EMA-of-UKF1 if
    // those toggles are set elsewhere. UKF1 was the one UKFcheck's real-data comparison found
    // consistently fastest to react (always +0.0s, i.e. first, across every sample) -- see the AIV
    // review checklist's card 07/07b.
    //
    // Scope, deliberately partial: only glucose/date/delta/shortAvgDelta/longAvgDelta/bgAcceleration/
    // deltaPl/deltaPn/corrSqu are replaced. duraISFminutes/duraISFaverage (the separate 5%-band average-
    // duration calculation) and a0/a1/a2 (the parabola's own raw coefficients, only read by autoISF()'s
    // peak-BG prediction) are left as the base calculator computed them -- still LibreSpecial-EMA-based
    // even with this toggle on. Rebuilding those from the UKF1 series too was judged out of scope for a
    // first pass; if a future check finds autoISF()'s peak-BG prediction disagreeing with the now-UKF1
    // delta/acceleration it sits alongside, that's the gap to close.
    //
    // No EMA smoothing step exists in UKF1's own pipeline at all (a Kalman filter, not an exponential
    // moving average) -- see the toggle's own settings description for what that changes about how to
    // read the resulting Delta numbers. Added 2026-08-23: ApsAutoIsfUkf1DeltaCompensationSlope/Offset
    // (DoubleKey.kt) rescale delta/shortAvgDelta/longAvgDelta/bgAcceleration/deltaPl/deltaPn AFTER the
    // substitution above but before every consumer reads them -- default 1.0/0.0 (no-op) until real
    // UKF1-mode data justifies a value, meant to keep today's fixed thresholds meaning what they were
    // calibrated to mean once the input signal changes, rather than re-tuning every individual gate.
    //
    // Reversion: turning ApsAutoIsfUseUkf1ForDosing back off is a full, immediate, stateless reversion --
    // this function (and ukf1RecentHistory()/ukf1DeltaMetrics()/ukf1AccelerationMetrics()) never persist
    // anything and never touch the live smoothing pipeline's own state, so the very next cycle's
    // getGlucoseStatusData() call returns the ordinary LibreSpecial-EMA base object exactly as if this
    // function had never run. Does not, and cannot, undo any SMB already delivered while it was on.
    //
    // Virtual-only and off by default, matching every other UKF/boost-type toggle in this file. Falls
    // back to the unmodified base (never a null/zero-filled result) if there's no raw/noise history to
    // build UKF1's series from, so a transient data gap degrades to "toggle had no effect this cycle",
    // not a bad dosing input.
    private fun applyUkf1DosingOverride(base: GlucoseStatusAutoIsf): GlucoseStatusAutoIsf {
        if (!preferences.get(BooleanKey.ApsAutoIsfUseUkf1ForDosing)) return base
        if (activePlugin.activePump !is VirtualPump || config.AAPSCLIENT) return base
        val latest = ukf1RecentHistory(45).firstOrNull() ?: return base
        val deltaResult = ukf1DeltaMetrics()
        val accelResult = ukf1AccelerationMetrics()
        // Compensation applied here, not left to each individual gate -- see
        // ApsAutoIsfUkf1DeltaCompensationSlope/Offset's own doc comment (DoubleKey.kt) for why this is
        // the one place it needs to happen for every consumer (Tier 3, Mild/BG3 Boost, autoISF()'s ISF
        // weights, Fast-Rise) to see it consistently. Slope+offset on the three delta fields (all mg/dL
        // per 5min, same scale as the offset); slope only on the acceleration/parabola fields (a
        // different physical quantity -- mg/dL per 5min^2 -- an additive mg/dL-per-5min offset has no
        // dimensionally sound meaning there).
        val compSlope = preferences.get(DoubleKey.ApsAutoIsfUkf1DeltaCompensationSlope)
        val compOffset = preferences.get(DoubleKey.ApsAutoIsfUkf1DeltaCompensationOffset)
        return base.copy(
            glucose = latest.second,
            date = latest.first,
            delta = deltaResult.delta * compSlope + compOffset,
            shortAvgDelta = deltaResult.shortAvgDelta * compSlope + compOffset,
            longAvgDelta = deltaResult.longAvgDelta * compSlope + compOffset,
            bgAcceleration = accelResult.bgAcceleration * compSlope,
            deltaPl = accelResult.deltaPl * compSlope,
            deltaPn = accelResult.deltaPn * compSlope,
            corrSqu = accelResult.corrSqu
        )
    }

    override fun isSuperBolusEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        value.set(false)
        return value
    }

    override fun applyMaxIOBConstraints(maxIob: Constraint<Double>): Constraint<Double> {
        if (isEnabled()) {
            val maxIobPref = preferences.get(DoubleKey.ApsSmbMaxIob)
            maxIob.setIfSmaller(maxIobPref, rh.gs(R.string.limiting_iob, maxIobPref, rh.gs(R.string.maxvalueinpreferences)), this)
            maxIob.setIfSmaller(hardLimits.maxIobSMB(), rh.gs(R.string.limiting_iob, hardLimits.maxIobSMB(), rh.gs(R.string.hardlimit)), this)
        }
        return maxIob
    }

    override fun applyBasalConstraints(absoluteRate: Constraint<Double>, profile: Profile): Constraint<Double> {
        if (isEnabled()) {
            var maxBasal = preferences.get(DoubleKey.ApsMaxBasal)
            if (maxBasal < profile.getMaxDailyBasal()) {
                maxBasal = profile.getMaxDailyBasal()
                absoluteRate.addReason(rh.gs(R.string.increasing_max_basal), this)
            }
            absoluteRate.setIfSmaller(maxBasal, rh.gs(app.aaps.core.ui.R.string.limitingbasalratio, maxBasal, rh.gs(R.string.maxvalueinpreferences)), this)

            // Check percentRate but absolute rate too, because we know real current basal in pump
            val maxBasalMultiplier = preferences.get(DoubleKey.ApsMaxCurrentBasalMultiplier)
            val maxFromBasalMultiplier = floor(maxBasalMultiplier * profile.getBasal() * 100) / 100
            absoluteRate.setIfSmaller(
                maxFromBasalMultiplier,
                rh.gs(app.aaps.core.ui.R.string.limitingbasalratio, maxFromBasalMultiplier, rh.gs(R.string.max_basal_multiplier)),
                this
            )
            val maxBasalFromDaily = preferences.get(DoubleKey.ApsMaxDailyMultiplier)
            val maxFromDaily = floor(profile.getMaxDailyBasal() * maxBasalFromDaily * 100) / 100
            absoluteRate.setIfSmaller(maxFromDaily, rh.gs(app.aaps.core.ui.R.string.limitingbasalratio, maxFromDaily, rh.gs(R.string.max_daily_basal_multiplier)), this)
        }
        return absoluteRate
    }

    override fun isSMBModeEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        val enabled = preferences.get(BooleanKey.ApsUseSmb)
        if (!enabled) value.set(false, rh.gs(R.string.smb_disabled_in_preferences), this)
        return value
    }

    override fun isUAMEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        val enabled = preferences.get(BooleanKey.ApsUseUam)
        if (!enabled) value.set(false, rh.gs(R.string.uam_disabled_in_preferences), this)
        return value
    }

    override fun isAutosensModeEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        val enabled = preferences.get(BooleanKey.ApsUseAutosens)
        if (!enabled) value.set(false, rh.gs(R.string.autosens_disabled_in_preferences), this)
        return value
    }

    override fun configuration(): JSONObject =
        JSONObject()
            .put(BooleanKey.ApsUseDynamicSensitivity, preferences)
            .put(IntKey.ApsDynIsfAdjustmentFactor, preferences)

    override fun applyConfiguration(configuration: JSONObject) {
        configuration
            .store(BooleanKey.ApsUseDynamicSensitivity, preferences)
            .store(IntKey.ApsDynIsfAdjustmentFactor, preferences)
    }

    // Rounds value to 'digits' decimal places
    // different for negative numbers fun round(value: Double, digits: Int): Double = BigDecimal(value).setScale(digits, RoundingMode.HALF_EVEN).toDouble()
    fun round(value: Double, digits: Int): Double {
        if (value.isNaN()) return Double.NaN
        val scale = 10.0.pow(digits.toDouble())
        return (value * scale).roundToInt() / scale
    }

    fun convert_bg(value: Double): String =
        String.format(Locale.US, "%.1f", profileUtil.fromMgdlToUnits(value)).replace("-0.0", "0.0")

    private fun deltaForDisplay(valueMgdl: Double): String =
        String.format(Locale.US, "%.2f", profileUtil.fromMgdlToUnits(valueMgdl)).replace("-0.00", "0.00")

    fun convert_isf(value: Double): String =
        String.format("%.1f", profileUtil.fromMgdlToUnits(value))

    fun convert_bg_to_units(value: Double, profile: OapsProfileAutoIsf): Double =
        if (profile.out_units == "mmol/L") value * Constants.MGDL_TO_MMOLL else value

    fun activityMonitor(
        isTempTarget: Boolean, bg: Double, target_bg: Double, now: Int, sDelta: Double,
        stepsSample: LiveStepsMirror.Sample? = liveStepsForCycle, persist: Boolean = true
    ): Double {
        // Imported samples are the only activity input. Local steps and motion are not a fallback.
        val recentSteps5Minutes = stepsSample?.steps(5) ?: 0
        val recentSteps10Minutes = stepsSample?.steps(10) ?: 0
        val recentSteps15Minutes = stepsSample?.steps(15) ?: 0
        val recentSteps30Minutes = stepsSample?.steps(30) ?: 0
        val recentSteps60Minutes = stepsSample?.steps(60) ?: 0
        val phoneMoved = stepsSample?.hasDosingBuckets() == true
        val lastAppStart = preferences.get(LongKey.AppStart)
        //val elapsedTimeSinceLastStart = (dateUtil.now() - lastAppStart) / 60000
        val time_since_start = (dateUtil.now() - lastAppStart).milliseconds.inWholeMinutes
        val activityDetection = preferences.get(BooleanKey.ApsActivityDetection)
        val activity_scale_factor = preferences.get(DoubleKey.ActivityScaleFactor)              // profile.activity_scale_factor;
        val inactivity_scale_factor = preferences.get(DoubleKey.InactivityScaleFactor)          // profile.inactivity_scale_factor;
        var activityRatio = 1.0
        val ignore_inactivity_overnight = preferences.get(BooleanKey.ActivityMonitorOvernight)  // profile.ignore_inactivity_overnight;
        val inactivity_idle_start = preferences.get(IntKey.ActivityMonitorIdleStart)           // profile.inactivity_idle_start;
        val inactivity_idle_end = preferences.get(IntKey.ActivityMonitorIdleEnd)                // profile.inactivity_idle_end;

        val existSleepState = automationStateService.hasStateValues("Sleeping")
        val useSleepState = automationStateService.inState("Sleeping", "True")
        aapsLogger.debug(LTag.APS, "State json for Sleep mode: {\"Sleeping\":\"${automationStateService.getState("Sleeping")}\"}")
        // query_got_up removed 2026-08-22: it was written here (Sleeping=True + no steps between 15m
        // and 30m) but never read anywhere in this file or elsewhere in the codebase -- a one-shot
        // signal with no consumer. Sleeping itself stays live (existSleepState/useSleepState above are
        // still load-bearing for the inactivity-detection gates below).

        if (!useLiveStepsOnVirtual() || stepsSample?.hasDosingBuckets() != true) {
            consoleLog.add("Activity monitor unavailable: missing or stale Live steps")
        } else if (!activityDetection) {
            consoleLog.add("Activity monitor disabled in settings")
        } else if (isTempTarget) {
            consoleLog.add("Activity monitor disabled: tempTarget")
        } else {
            if (time_since_start < 60 && recentSteps60Minutes <= 200) {
                consoleLog.add("Activity monitor initialising for ${60 - time_since_start} more minutes: inactivity detection disabled")
            } else if (useSleepState && recentSteps60Minutes <= 200) {
                consoleLog.add("Activity monitor disabled inactivity detection: sleeping state")
            } else if (((inactivity_idle_start > inactivity_idle_end && (now >= inactivity_idle_start || now < inactivity_idle_end))  // includes midnight
                    || (now >= inactivity_idle_start && now < inactivity_idle_end))                                                       // excludes midnight
                && recentSteps60Minutes <= 200 && ignore_inactivity_overnight && !existSleepState
            ) {
                consoleLog.add("Activity monitor disabled inactivity detection: sleeping hours")
            // A fresh imported sample is sufficient; this phone need not move.
            } else if (phoneMoved && (recentSteps5Minutes > 300 || recentSteps10Minutes > 300 || recentSteps15Minutes > 300 || recentSteps30Minutes > 1500 || recentSteps60Minutes > 2500)) {
                activityRatio = 1 - 0.3 * activity_scale_factor
                consoleLog.add("Activity monitor detected activity, sensitivity ratio: $activityRatio")
            } else if (phoneMoved && (recentSteps5Minutes > 200 || recentSteps10Minutes > 200 || recentSteps15Minutes > 200
                || recentSteps30Minutes > 500 || recentSteps60Minutes > 800)
            ) {
                activityRatio = 1 - 0.15 * activity_scale_factor
                consoleLog.add("Activity monitor detected partial activity, sensitivity ratio: $activityRatio")
            } else if (bg < target_bg && recentSteps60Minutes <= 200) {
                consoleLog.add("Activity monitor disabled inactivity detection: bg < target")
            // Inactivity boost only applies while BG isn't already falling on its own (SDelta not
            // negative) -- avoids stacking extra insulin on top of an already-adequate downward trend;
            // it still engages once BG stalls or starts climbing, which is when it's actually needed.
            } else if (recentSteps60Minutes < 50 && sDelta >= -0.02 * 18) {
                activityRatio = 1 + 0.2 * inactivity_scale_factor
                consoleLog.add("Activity monitor detected inactivity, sensitivity ratio: $activityRatio")
            } else if (recentSteps60Minutes <= 200 && sDelta >= -0.02 * 18) {
                activityRatio = 1 + 0.1 * inactivity_scale_factor
                consoleLog.add("Activity monitor detected partial inactivity, sensitivity ratio: $activityRatio")
            } else {
                consoleLog.add("Activity monitor detected neutral state")  //, sensitivity ratio unchanged: $activityRatio")
            }
        }
        if (persist) preferences.put(DoubleKey.ActivityMonitorRatio, activityRatio)
        var activityMsg = "Activity Monitor json: {\"activity_scale_factor\":$activity_scale_factor,\"inactivity_scale_factor\":$inactivity_scale_factor"
        activityMsg += ",\"recentSteps5Minutes\":$recentSteps5Minutes,\"recentSteps10Minutes\":$recentSteps10Minutes,\"recentSteps15Minutes\":$recentSteps15Minutes"
        activityMsg += ",\"recentSteps30Minutes\":$recentSteps30Minutes,\"recentSteps60Minutes\":$recentSteps60Minutes"
        activityMsg += ",\"phone_moved\":$phoneMoved,\"time_since_start\":$time_since_start,\"activity_detection\":$activityDetection"
        activityMsg += ",\"ignore_inactivity_overnight\":$ignore_inactivity_overnight,\"inactivity_idle_start\":$inactivity_idle_start,\"inactivity_idle_end\":$inactivity_idle_end}"
        aapsLogger.debug(LTag.APS, activityMsg)
        return activityRatio
    }

    // iob default 0.0 (== untapered, full dura_ISF effect) matches currentActivity/smbActivity's own
    // default -- calculateVariableIsf()'s cached/arbitrary-timestamp call site below doesn't have a live
    // IOB any more than it has live activity, same pre-existing limitation (see that call site's comment).
    fun autoISF(
        profile: Profile,
        currentActivity: Double = 0.0,
        smbActivity: Double = 0.0,
        iob: Double = 0.0,
        hpMmol: Double? = null,
        stepsSample: LiveStepsMirror.Sample? = if (useLiveStepsOnVirtual()) liveStepsMirror.at(dateUtil.now()) else null
    ): Double {
        stepInsulinMultiplier = 1.0

        // Non-loop callers take a fresh snapshot without changing the loop's captured sample.
        val mirrored = useLiveStepsOnVirtual()
        if (mirrored && stepsSample?.hasDosingBuckets() != true) {
            aapsLogger.debug(LTag.APS, "LiveStepsMirror: variable ISF has no fresh steps; using profile ISF without activity adjustment")
            return profile.getProfileIsfMgdl()
        }
        val recentSteps5Minutes = if (mirrored) stepsSample?.steps(5) ?: 0 else this.recentSteps5Minutes
        val recentSteps15Minutes = if (mirrored) stepsSample?.steps(15) ?: 0 else this.recentSteps15Minutes
        val recentSteps30Minutes = if (mirrored) stepsSample?.steps(30) ?: 0 else this.recentSteps30Minutes
        val recentSteps60Minutes = if (mirrored) stepsSample?.steps(60) ?: 0 else this.recentSteps60Minutes
        val recentSteps180Minutes = if (mirrored) stepsSample?.steps(180) ?: 0 else this.recentSteps180Minutes

        var steps180min = recentSteps180Minutes
        var steps15min = recentSteps15Minutes
        var steps5min = recentSteps5Minutes

        //var steps180 = steps180min  // add this
        //var steps15 = steps15min  // add this
        val nowHour = LocalDateTime.now(AppTimeZone.current()).hour
        consoleError.add("steps5min is ${recentSteps5Minutes} ;;")
        consoleError.add("steps15min is ${recentSteps15Minutes} ;;")
        consoleError.add("steps30min is ${recentSteps30Minutes} ;;")
        consoleError.add("steps60min is ${recentSteps60Minutes} ;;")
        consoleError.add("steps180min is ${steps180min} ;;")

        val sens = profile.getProfileIsfMgdl()
        val glucose_status = glucoseStatusProvider.glucoseStatusData as GlucoseStatusAutoIsf?

        val high_temptarget_raises_sensitivity = exerciseMode || highTemptargetRaisesSensitivity
        var target_bg = hardLimits.verifyHardLimits(profile.getTargetMgdl(), app.aaps.core.ui.R.string.temp_target_value, HardLimits.LIMIT_TARGET_BG[0], HardLimits.LIMIT_TARGET_BG[1])
        var isTempTarget = false
        persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())?.takeIf { !isCodedControlTt(it) }?.let { tempTarget ->
            isTempTarget = true
            target_bg = hardLimits.verifyHardLimits(tempTarget.target(), app.aaps.core.ui.R.string.temp_target_value, HardLimits.LIMIT_TEMP_TARGET_BG[0], HardLimits.LIMIT_TEMP_TARGET_BG[1])
        }
        val activityRatio = (if (mirrored && glucose_status != null) {
            activityMonitor(isTempTarget, glucose_status.glucose, target_bg, nowHour, glucose_status.shortAvgDelta, stepsSample, persist = false)
        } else preferences.get(DoubleKey.ActivityMonitorRatio))
            .let { if (mirrored && stepBrakesOffNow && it < 1.0) 1.0 else it } // StepBrakesOff, as in invoke() (2026-11-25)
        val stepActivityDetected = if (mirrored) activityRatio < 1.0 else preferences.get(BooleanKey.ActivityMonitorStepsActive)
        val stepInactivityDetected = if (mirrored) activityRatio > 1.0 else preferences.get(BooleanKey.ActivityMonitorStepsInactive)
        var sensitivityRatio = 1.0
        val exerciseModeActive = high_temptarget_raises_sensitivity && isTempTarget && target_bg > normalTarget
        val resistanceModeActive = preferences.get(BooleanKey.ApsAutoIsfLowTtLowersSens) && isTempTarget && target_bg < normalTarget

        if (exerciseModeActive || resistanceModeActive || stepActivityDetected || stepInactivityDetected) {
            //======================================

            val tdd7D = tddCalculator.averageTDD(tddCalculator.calculate(7, allowMissingDays = true))?.data?.totalAmount
            val tdd1D = tddCalculator.averageTDD(tddCalculator.calculate(1, allowMissingDays = true))?.data?.totalAmount
            val tddLast4H = tddCalculator.calculateDaily(-4, 0)?.totalAmount
            val tddLast8to4H = tddCalculator.calculateDaily(-8, -4)?.totalAmount
            if (tdd7D != null && tdd7D > 0.0 && tdd1D != null &&
                tddLast4H != null && tddLast8to4H != null
            ) {
                val w8H = ((1.4 * tddLast4H) + (0.6 * tddLast8to4H)) * 3
                val blendedTDD = if (w8H < 0.75 * tdd7D) {
                    // Recent usage well below average — pull 7D toward recent reality before blending
                    val adj7D = w8H + ((w8H / tdd7D) * (tdd7D - w8H))
                    (adj7D * 0.34) + (tdd1D * 0.33) + (w8H * 0.33)
                } else {
                    (w8H * 0.33) + (tdd7D * 0.34) + (tdd1D * 0.33)
                }
                val tddRatio = blendedTDD / tdd7D
                consoleError.add(
                    "TDD ratio NOT USED ${Round.roundTo(tddRatio, 0.01)}" +
                        " (blended ${Round.roundTo(blendedTDD, 0.1)}U / 7D avg ${Round.roundTo(tdd7D, 0.1)}U," +
                        " W8H ${Round.roundTo(w8H, 0.1)}U)"
                )
            }
            //==========================================
            if (exerciseModeActive || resistanceModeActive) {

                // w/ target 100, temp target 110 = .89, 120 = 0.8, 140 = 0.67, 160 = .57, and 200 = .44
                // e.g.: Sensitivity ratio set to 0.8 based on temp target of 120; Adjusting basal from 1.65 to 1.35; ISF from 58.9 to 73.6
                //sensitivityRatio = 2/(2+(target_bg-normalTarget)/40);
                val resistanceMax = min(1.5, preferences.get(DoubleKey.AutosensMax))  // additional safety limit
                val c = (mgdlHalfBasalExerciseTarget - normalTarget)
                if (c * (c + target_bg - normalTarget) <= 0.0) {
                    sensitivityRatio = resistanceMax
                    // consoleError.add("Sensitivity decrease for temp target of $target_bg limited by Autosens_max; ")

                } else {
                    sensitivityRatio = c / (c + target_bg - normalTarget)
                    // limit sensitivityRatio to profile.autosens_max (1.2x by default)
                }
                sensitivityRatio = min(sensitivityRatio, resistanceMax)
                sensitivityRatio = round(sensitivityRatio, 2)
                consoleError.add("exerciseModeActive or resistanceModeActive sensitivityRatio: ${round(sensitivityRatio, 2)}")
            } else if (stepActivityDetected) {
                sensitivityRatio = activityRatio
                consoleError.add("stepActivityDetected : sensitivityRatio: ${round(activityRatio, 2)}")
            } else if (stepInactivityDetected) {
                sensitivityRatio = activityRatio
                consoleError.add("stepInactivityDetected : sensitivityRatio: ${round(activityRatio, 2)}")
            }
        } else {
            var autosensResult = AutosensResult()

            if (constraintsChecker.isAutosensModeEnabled().value()) {
                iobCobCalculator.getLastAutosensDataWithWaitForCalculationFinish("OpenAPSAutoISFPlugin")?.also {
                    autosensResult = it.autosensResult
                }
                // Do NOT reset tddRatio here — autoISF() is called from both invoke() and
                // calculateVariableIsf(). Resetting here would overwrite the value stored
                // by the invoke() path before determine_basal() runs.
            } else {
                // When autosens is off, derive sensitivity ratio from blended TDD (Boost method).
                // Blends 8H-weighted, 7D, and 1D TDD; ratio = blendedTDD / tdd7D.
                // ratio > 1 = more insulin needed recently (resistance); < 1 = more sensitive.
                if (!preferences.get(BooleanKey.ApsAutoIsfTddSensitivity)) {
                    autosensResult.sensResult = "autosens disabled, TDD sensitivity off"
                    consoleError.add("TDD sensitivity: off")
                    determineBasalAutoISF.tddRatio = 1.0
                    determineBasalAutoISF.tdd7D = 0.0
                } else {
                    val tdd7D = tddCalculator.averageTDD(tddCalculator.calculate(7, allowMissingDays = true))?.data?.totalAmount
                    val tdd1D = tddCalculator.averageTDD(tddCalculator.calculate(1, allowMissingDays = true))?.data?.totalAmount
                    val tddLast4H = tddCalculator.calculateDaily(-4, 0)?.totalAmount
                    val tddLast8to4H = tddCalculator.calculateDaily(-8, -4)?.totalAmount
                    if (tdd7D != null && tdd7D > 0.0 && tdd1D != null &&
                        tddLast4H != null && tddLast8to4H != null
                    ) {
                        val w8H = ((1.4 * tddLast4H) + (0.6 * tddLast8to4H)) * 3
                        val blendedTDD = if (w8H < 0.75 * tdd7D) {
                            // Recent usage well below average — pull 7D toward recent reality before blending
                            val adj7D = w8H + ((w8H / tdd7D) * (tdd7D - w8H))
                            (adj7D * 0.34) + (tdd1D * 0.33) + (w8H * 0.33)
                        } else {
                            (w8H * 0.33) + (tdd7D * 0.34) + (tdd1D * 0.33)
                        }
                        val tddRatio = blendedTDD / tdd7D
                        // Store tddRatio and tdd7D to DetermineBasalAutoISF via class-level properties (Option 3)
                        // sensitivityRatio is intentionally NOT used for TDDfactor
                        determineBasalAutoISF.tddRatio = tddRatio.coerceIn(0.70, 1.50)
                        determineBasalAutoISF.tdd7D = tdd7D
                        autosensResult.ratio = tddRatio.coerceIn(0.70, 1.50)
                        autosensResult.sensResult = "TDD ratio ${Round.roundTo(tddRatio, 0.01)}" +
                            " (blended ${Round.roundTo(blendedTDD, 0.1)}U / 7D avg ${Round.roundTo(tdd7D, 0.1)}U," +
                            " W8H ${Round.roundTo(w8H, 0.1)}U)"
                        aapsLogger.debug(LTag.APS, autosensResult.sensResult)
                        /*consoleError.add("TDD sensitivity: ${autosensResult.sensResult}  TDD ratio ${Round.roundTo(tddRatio, 0.01)}" +
                            " (blended ${Round.roundTo(blendedTDD, 0.1)}U / 7D avg ${Round.roundTo(tdd7D, 0.1)}U," +
                            " W8H ${Round.roundTo(w8H, 0.1)}U)")*/
                    } else {
                        val missing = listOfNotNull(
                            if (tdd7D == null || tdd7D <= 0.0) "7D" else null,
                            if (tdd1D == null) "1D" else null,
                            if (tddLast4H == null) "4H" else null,
                            if (tddLast8to4H == null) "8-4H" else null
                        ).joinToString()
                        autosensResult.sensResult = "autosens disabled, TDD unavailable (missing: $missing)"
                        aapsLogger.debug(LTag.APS, autosensResult.sensResult)
                        consoleError.add("TDD sensitivity: ${autosensResult.sensResult}")
                        // Reset tddRatio to neutral when TDD data unavailable
                        determineBasalAutoISF.tddRatio = 1.0
                        determineBasalAutoISF.tdd7D = 0.0
                    }
                } // end ApsAutoIsfTddSensitivity
            }
            sensitivityRatio = autosensResult.ratio
        }
        // Steps arrow: the ratio without a walking activity ratio. The autosens branch would run then; taken as 1.0 here.
        // Insulin follows the ratio (ISF is divided by it).
        val sensitivityRatioNoSteps = if (stepActivityDetected && !exerciseModeActive && !resistanceModeActive) 1.0 else sensitivityRatio
        if (sensitivityRatio > 0.0) stepInsulinMultiplier = sensitivityRatioNoSteps / sensitivityRatio
        val calibrationMinutes = calibrationDuration - (dateUtil.now() - preferences.get(LongKey.FslCalibrationStart)) / 60000
        val calibrationStopsSMB = calibrationMinutes > 0 && !preferences.get(BooleanKey.FslCalibrationEnd)
        val maxIob = constraintsChecker.getMaxIOBAllowed().value()
        fun isEven(value: Double): Boolean =
            if (value % 1 == 0.0) value.toInt() % 2 == 0          // whole number: check integer
            else (value * 10).roundToInt() % 2 == 0                // decimal: check first decimal digit

        val maxIobIsEven = isEven(maxIob)
        var skipWeights = false
        var applyWeights = false
        if (calibrationStopsSMB) {
            consoleError.add("AutoISF weights calculated for display but not applied: calibrating")
        } else if (!autoIsfWeights || glucose_status == null) {
            /*    consoleError.add("AutoISF weights disabled in Preferences")
                skipWeights = true
            } else if (maxIobIsEven) {*/
            consoleError.add("AutoISF weights DISPLAY only: AutoISF weights disabled in Preferences")
            applyWeights = false
        } else {
            consoleError.add("AutoISF weights ACTIVE AutoISF weights enabled in Preferences")
            applyWeights = true
        }
        if (skipWeights) {
            consoleError.add("----------------------------------")
            consoleError.add("end AutoISF")
            consoleError.add("----------------------------------")
            return round(sens / sensitivityRatio, 1)
        }
        val autosensResult = AutosensResult()

        if (constraintsChecker.isAutosensModeEnabled().value()) {
            val autosensData = iobCobCalculator.getLastAutosensDataWithWaitForCalculationFinish("OpenAPSAutoISFPlugin")
            if (autosensData == null) {
                rxBus.send(EventResetOpenAPSGui(rh.gs(R.string.openaps_no_as_data)))
                return sens
            }
            autosensData.autosensResult
        } else autosensResult.sensResult = "autosens disabled"

        val dura05: Double = glucose_status!!.duraISFminutes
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
        bgAcce = bg_acce  // store for use in determine_basal
        //val nowHour = LocalDateTime.now(AppTimeZone.current()).hour
        //consoleError.add("steps60min is ${recentSteps60Minutes} ;;")
        //consoleError.add("steps180min is ${steps180min} ;;")
        consoleError.add("nowHour is ${nowHour} ;;")
        //consoleError.add("nowDate is ${nowDate} ;;")
        consoleError.add("bg_acce: ${round(bg_acce, 2)} ;")
        //consoleError.add("steps30min is ${recentSteps30Minutes} ;;")
        consoleError.add("bgAccel_ISF_weight is ${round(bgAccel_ISF_weight, 2)} ;;")
        consoleError.add("pp_ISF_weight is ${round(pp_ISF_weight, 2)} ;;")
        consoleError.add("iobThresholdPercent is ${iobThresholdPercent} ;;")
        consoleError.add("insulin activity graph: ${round(currentActivity, 2)} ;;")
        //consoleError.add("steps30min is ${recentSteps30Minutes} ;;")
        //consoleError.add("bg_acce  is $bg_acce ;;")
        //consoleError.add("Parabola fit results were acceleration:${round(bg_acce, 2)}, correlation:$fit_corr, duration:${glucose_status.parabolaMinutes}m")

        //consoleError.add("Parabola fit results were acceleration:${round(bg_acce, 2)}, correlation:$fit_corr, duration:${glucose_status.parabolaMinutes}m")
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
            consoleError.add("acce_ISF adaptation by-passed as correlation ${round(fit_corr, 2)} is too low")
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
        val mealAgeForBoost = minutesSinceLastMealEvent()
        val mealBoostCap = mealAgeForBoost != null && mealAgeForBoost < MEAL_BOOST_CAP_MINUTES
        if (mealBoostCap && acce_ISF > 1.0) {
            consoleError.add("acce boost capped: meal $mealAgeForBoost min ago (acce ${round(acce_ISF, 2)} -> 1.0)")
            acce_ISF = 1.0
        }
        // 2026-10-29, per explicit request: in the 6 h after a raw spike, no acce boost while raw rises more than twice as fast
        // as BG. 28 Oct Live (sensor day 4): acce gave Final 3.12 at 21:15 (raw +1.39 against BG +0.74) and acce 4.38 at
        // 22:51 (raw 12.0, then 9.5 at 22:56); with 3.5 U on board BG went from 9.7 to 4.6. Braking (acce below 1) stays.
        val rawSpikeReadings = recentRawLibre()
        val rawSpikeRaw = rawSpikeReadings.map { it.first to it.third }
        if (updateRawSpikeWindow(rawSpikeReadings) && acce_ISF > 1.0 && rawRisingTooFast(rawSpikeRaw, glucose_status?.delta ?: 0.0)) {
            consoleError.add("acce boost capped: raw rising too fast after a raw spike (acce ${round(acce_ISF, 2)} -> 1.0)")
            if (readyToRun("SaSpikeCap", 30)) {
                addCarePortalNote("SaSpkCap")
                markRun("SaSpikeCap")
            }
            acce_ISF = 1.0
        }
        autoIsfValues.acceIsf = acce_ISF
        lastAcceIsf = acce_ISF  // carried forward for next cycle's determine_basal() call -- see its own doc comment

        val bg_ISF = 1 + interpolate(100 - bg_off)
        consoleError.add("bg_ISF adaptation is ${round(bg_ISF, 2)}")
        autoIsfValues.bgIsf = bg_ISF
        var liftISF: Double
        var final_ISF: Double = 1.0
        if (bg_ISF < 1.0) {
            liftISF = min(bg_ISF, acce_ISF)
            if (acce_ISF > 1.0) {
                liftISF = bg_ISF * acce_ISF                                 // bg_ISF could become > 1 now
                consoleError.add("bg_ISF adaptation lifted to ${round(liftISF, 2)} as bg accelerates already")
            }
            final_ISF = withinISFlimits(liftISF, autoISF_min, maxISFReduction, sensitivityRatio, exerciseModeActive, resistanceModeActive, stepActivityDetected, stepInactivityDetected)
            if (applyWeights) stepInsulinMultiplier = finalIsfFactor(
                liftISF, autoISF_min, maxISFReduction, sensitivityRatioNoSteps, exerciseModeActive, resistanceModeActive, stepInactivityDetected
            ) / final_ISF
            if (applyWeights) {
                consoleError.add(
                    "AutoISF weights ACTIVE AutoISF weights enabled in Preferences " +
                        "ISF " + convert_isf(min(720.0, sens / final_ISF))
                )
            } else {
                consoleError.add(
                    "AutoISF weights DISPLAY only: AutoISF weights disabled in Preferences " +
                        "ISF " + convert_isf(min(720.0, sens / final_ISF))
                )
            }
            //if (applyWeights) consoleError.add("AutoISF weights ACTIVE: max_iob ${round(maxIob, 1)} is odd, " +
            //                                       "ISF " + convert_isf(min(720.0, sens / final_ISF)))
            if (applyWeights) return min(720.0, round(sens / final_ISF, 1))         // observe ISF maximum of 720(?)
        } else if (bg_ISF > 1.0) {
            sens_modified = true
        }

        val bg_delta = glucose_status.delta
        val deltaType = "pp"
        when {
            bg_off > 0.0                     -> {
                consoleError.add("${deltaType}_ISF adaptation by-passed as average glucose < ${convert_bg(target_bg)}+10")
            }

            glucose_status.shortAvgDelta < 0 -> {
                consoleError.add("${deltaType}_ISF adaptation by-passed as no rise or too short lived")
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
        autoIsfValues.ppIsf = pp_ISF

        var dura_ISF = 1.0
        // The part of the dura boost the walking half took away, for the steps arrow
        var duraWalkCut = 0.0
        val weightISF: Double = dura_ISF_weight
        when {
            dura05 < 10.0      -> {
                consoleError.add("dura_ISF by-passed; bg is only $dura05 m at level ${convert_bg(avg05)}")
            }

            avg05 <= target_bg -> {
                consoleError.add("dura_ISF by-passed; avg. glucose ${convert_bg(avg05)} below target ${convert_bg(target_bg)}")
            }

            else               -> {
                // fight the resistance at high levels
                val dura05Weight = dura05 / 60
                val avg05Weight = weightISF / target_bg
                var duraBoost = dura05Weight * avg05Weight * (avg05 - target_bg)
                // IOB-gated taper: dura_ISF's "fight the resistance" boost pushes MORE insulin out (a
                // higher dura_ISF makes sens/final_ISF smaller, i.e. more aggressive, not less), so left
                // unchecked it keeps adding insulin regardless of how much is already on board. Measured
                // against 142 real dura-engagement episodes on real device data (2026-07-25 to 08-09):
                // episodes ending with IOB >= ~2.3U precede a later low (<4.0mmol within 3h) far more often
                // than episodes ending with IOB ~1.0U or less (median IOB-at-episode-end 2.34U for the
                // later-low group vs 1.04U for episodes that resolved cleanly) -- duration and time-of-day
                // were NOT distinguishing between the two groups, only IOB was. So taper the boost itself
                // by current IOB rather than lowering dura_ISF_weight globally, which would blunt the ~73%
                // of engagements that resolve cleanly (those mostly have low IOB already, so the taper
                // leaves them untouched). Never fully zeroed (iobTaperFloor), same "scaled trim, not a
                // hard block" philosophy as the SMB anti-stack escalating trim elsewhere in this file.
                val iobTaperStart = 1.5   // full boost below this -- above the resolved-cleanly median (~1.04U), some margin
                val iobTaperEnd = 3.0     // floor reached at/above this -- around/above the later-low median (~2.34U)
                val iobTaperFloor = 0.3
                val iobTaperFactor = when {
                    hpMmol != null && hpMmol > 7.0 -> 1.0
                    iob <= iobTaperStart           -> 1.0
                    iob >= iobTaperEnd             -> iobTaperFloor
                    else                           -> 1.0 - (1.0 - iobTaperFloor) * (iob - iobTaperStart) / (iobTaperEnd - iobTaperStart)
                }
                if (hpMmol != null && hpMmol > 7.0) {
                    consoleError.add("dura_ISF IOB taper disabled: HP2=${round(hpMmol, 2)} > 7.0")
                }
                if (iobTaperFactor < 1.0) {
                    val beforeTaper = duraBoost
                    duraBoost *= iobTaperFactor
                    lastDuraTaperTimestamp = dateUtil.now()
                    lastDuraTaperInfo = "IOB ${round(iob, 2)}U -> x${round(iobTaperFactor, 2)} (boost ${round(beforeTaper, 2)} -> ${round(duraBoost, 2)})"
                    consoleError.add("dura_ISF IOB taper: $lastDuraTaperInfo")
                }
                // 2026-10-24, per explicit request: half the boost while walking (the walking test of activityFactor), on top of
                // the IOB taper. A high prediction does not skip it, as it does the taper: walking makes the insulin on board
                // work harder than the prediction shows. 24 Oct Live: dura about 1.9 at the start of a walk gave 1.1 U of SMB
                // and a 1 U/h temp in 15 minutes, then BG fell from 7.6 to 4.3.
                if (walkingNow()) {
                    consoleError.add("dura_ISF walking: boost ${round(duraBoost, 2)} -> ${round(duraBoost * 0.5, 2)}")
                    duraWalkCut = duraBoost * 0.5
                    duraBoost *= 0.5
                }
                dura_ISF += duraBoost
                sens_modified = true
                consoleError.add("dura_ISF adaptation is ${round(dura_ISF, 2)} because ISF ${convert_isf(sens)} did not do it for ${round(dura05, 1)}m")
            }
        }
        autoIsfValues.duraIsf = dura_ISF
        // Unconditional (every cycle, not just cycles where the taper fires) so Script Debug always has
        // *something* for the taper rather than only ever showing it live on the exact cycle it engaged --
        // see lastDuraTaperTimestamp/-Info's own declaration comment for why.
        consoleError.add(
            if (lastDuraTaperTimestamp > 0L) "dura_ISF taper last engaged: ${dateUtil.timeString(lastDuraTaperTimestamp)} (${dateUtil.minAgoShort(lastDuraTaperTimestamp)}) -- $lastDuraTaperInfo"
            else "dura_ISF taper: not engaged since app start"
        )

        if (sens_modified) {
            liftISF = max(dura_ISF, max(bg_ISF, max(acce_ISF, pp_ISF)))
            if (acce_ISF < 1.0) {
                consoleError.add("strongest autoISF factor ${round(liftISF, 2)} weakened to ${round(liftISF * acce_ISF, 2)} as bg decelerates already")
                liftISF = liftISF * acce_ISF
            }
            final_ISF = withinISFlimits(liftISF, autoISF_min, maxISFReduction, sensitivityRatio, exerciseModeActive, resistanceModeActive, stepActivityDetected, stepInactivityDetected)
            if (applyWeights) {
                // Steps arrow: the same final factor with the whole dura boost and no walking activity ratio
                var liftNoSteps = max(dura_ISF + duraWalkCut, max(bg_ISF, max(acce_ISF, pp_ISF)))
                if (acce_ISF < 1.0) liftNoSteps *= acce_ISF
                stepInsulinMultiplier = finalIsfFactor(
                    liftNoSteps, autoISF_min, maxISFReduction, sensitivityRatioNoSteps, exerciseModeActive, resistanceModeActive, stepInactivityDetected
                ) / final_ISF
            }
            if (applyWeights) {
                consoleError.add(
                    "AutoISF weights ACTIVE AutoISF weights enabled in Preferences " +
                        "ISF " + convert_isf(min(720.0, sens / final_ISF))
                )
            } else {
                consoleError.add(
                    "AutoISF weights DISPLAY only: AutoISF weights disabled in Preferences" +
                        "ISF " + convert_isf(min(720.0, sens / final_ISF))
                )
            }
            //if (applyWeights) consoleError.add("AutoISF weights ACTIVE: max_iob ${round(maxIob, 1)} is odd, " +
            //                                       "ISF " + convert_isf(sens / final_ISF))
            if (applyWeights) return round(sens / final_ISF, 1)
            return round(sens / sensitivityRatio, 1) // display only: weights calculated but not applied
        }
        if (applyWeights) {
            consoleError.add(
                "AutoISF weights ACTIVE AutoISF weights enabled in Preferences " +
                    "ISF (unchanged) " + convert_isf(sens / sensitivityRatio)
            )
        } else {
            consoleError.add(
                "AutoISF weights DISPLAY only: AutoISF weights disabled in Preferences" +
                    "ISF (unchanged) " + convert_isf(sens / sensitivityRatio)
            )
        }
        //if (applyWeights) consoleError.add("AutoISF weights ACTIVE: max_iob ${round(maxIob, 1)} is odd, " +
        //                                       "ISF (unchanged) " + convert_isf(sens / sensitivityRatio))
        consoleError.add("----------------------------------")
        consoleError.add("end AutoISF")
        consoleError.add("----------------------------------")
        return round(sens / sensitivityRatio, 1)     // nothing changed
    }

    fun interpolate(xdata: Double): Double {   // interpolate ISF behaviour based on polygons defining nonlinear functions defined by value pairs for ...
        //  ...             <----------------------  glucose  ---------------------->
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

    /**
     * The factor [withinISFlimits] returns with no walking activity detected, without its log lines and without writing
     * autoIsfValues. For the steps arrow's what-if (stepInsulinMultiplier).
     */
    private fun finalIsfFactor(
        liftISF: Double, minISFReduction: Double, maxISFReduction: Double, sensitivityRatio: Double,
        exerciseModeActive: Boolean, resistanceModeActive: Boolean, stepInactivityDetected: Boolean
    ): Double {
        val limited = if (liftISF < minISFReduction) minISFReduction else if (liftISF > maxISFReduction) maxISFReduction else liftISF
        return when {
            exerciseModeActive || resistanceModeActive || stepInactivityDetected -> limited * sensitivityRatio
            limited >= 1                                                         -> max(limited, sensitivityRatio)
            else                                                                 -> min(limited, sensitivityRatio)
        }
    }

    fun withinISFlimits(
        liftISF: Double, minISFReduction: Double, maxISFReduction: Double, sensitivityRatio: Double,
        exerciseModeActive: Boolean, resistanceModeActive: Boolean, stepActivityDetected: Boolean, stepInactivityDetected: Boolean
    ): Double {
        var liftISFlimited: Double = liftISF
        if (liftISF < minISFReduction) {
            consoleError.add("weakest autoISF factor ${round(liftISF, 2)} limited by autoISF_min ${round(minISFReduction, 2)}")
            liftISFlimited = minISFReduction
        } else if (liftISF > maxISFReduction) {
            consoleError.add("strongest autoISF factor ${round(liftISF, 2)} limited by autoISF_max ${round(maxISFReduction, 2)}")
            liftISFlimited = maxISFReduction
        }
        val finalISF: Double
        var originSens = ""
        when {
            exerciseModeActive     -> {
                finalISF = liftISFlimited * sensitivityRatio                //# on top of TT modification
                originSens = "including exercise mode impact"
            }

            resistanceModeActive   -> {
                finalISF = liftISFlimited * sensitivityRatio                //# on top of TT modification
                originSens = "including resistance mode impact"
            }

            stepActivityDetected   -> {
                finalISF = liftISFlimited * sensitivityRatio                //# on top of activity detection
                originSens = "including activity detection impact"
            }

            stepInactivityDetected -> {
                finalISF = liftISFlimited * sensitivityRatio                //# on top of inactivity detection
                originSens = "including inactivity detection impact"
            }

            liftISFlimited >= 1    -> {                                // can we evr get here?
                finalISF = max(liftISFlimited, sensitivityRatio)
                if (liftISFlimited < sensitivityRatio) {
                    originSens = "from low TT modifier"
                }
            }

            else                   -> {
                finalISF = min(liftISFlimited, sensitivityRatio)            // low TT lowers sensitivity dominates
            }
        }
        consoleError.add("final ISF factor is ${round(finalISF, 2)} " + originSens)
        consoleError.add("----------------------------------")
        consoleError.add("end AutoISF")
        consoleError.add("----------------------------------")
        autoIsfValues.finalIsf = finalISF
        return finalISF
    }

    fun loop_smb(microBolusAllowed: Boolean, profile: OapsProfileAutoIsf, iob_data_iob: Double, useIobTh: Boolean, iobThEffective: Double): String {
        val iobThUser = preferences.get(IntKey.ApsAutoIsfIobThPercent)
        if (useIobTh) {
            val iobThPercent: Double
            if (profile.max_iob < 0.001) {
                iobThPercent = 0.0
                consoleLog.add("User setting iobTH disabled in LGS mode")
            } else {
                iobThPercent = round(iobThEffective / profile.max_iob * 100.0, 0)
            }
            if (iobThPercent == iobThUser.toDouble()) {
                consoleLog.add("User setting iobTH=$iobThUser% not modulated")
            } else if (iobThPercent > 0.0) {
                consoleLog.add("User setting iobTH=$iobThUser% modulated to ${iobThPercent.toInt()}% or ${round(iobThEffective, 2)}U")
                consoleLog.add("  due to profile %, exercise mode or similar")
            }
        } else {
            consoleLog.add("User setting iobTH=100% disables iobTH method")
        }
        autoIsfValues.iobThEffective = if (useIobTh) iobThEffective else profile.max_iob

        if (!microBolusAllowed) {
            return "AAPS"                                                 // see message in enable_smb
        }

        if (preferences.get(BooleanKey.FslCalibrationTrigger)) {
            preferences.put(LongKey.FslCalibrationStart, dateUtil.now())
            preferences.put(BooleanKey.FslCalibrationTrigger, false)
            preferences.put(BooleanKey.FslCalibrationEnd, false)
        }
        val calibrationMinutes = calibrationDuration - (dateUtil.now() - preferences.get(LongKey.FslCalibrationStart)) / 60000
        val calibrationStopsSMB = calibrationMinutes > 0 && !preferences.get(BooleanKey.FslCalibrationEnd)
        var CalibrationMsg = "Calibration json: {\"calibrationStart\":${preferences.get(LongKey.FslCalibrationStart)},\"calibrationIgnore\":${preferences.get(BooleanKey.FslCalibrationEnd)}"
        CalibrationMsg += "}"
        aapsLogger.debug(LTag.APS, CalibrationMsg)
        if (calibrationStopsSMB) {
            consoleLog.add("SMB disabled while calibrating for another ${calibrationMinutes}m")
            return "blocked"
        } else if (enableSMB_EvenOn_OddOff_always) {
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
        if (smb_delivery_ratio_bg_range == 0.0) {                     // deactivated in SMB extended menu
            // Checked before fullLoop: with the BG range at 0 there is no interpolation (new_SMB stays
            // == fix_SMB), so fullLoop's max(fix, new) would equal fix_SMB anyway — returning the fixed
            // value here is identical, and logs the accurate "fixed value" message instead of the
            // misleading "max of fixed and interpolated".
            consoleLog.add("SMB delivery ratio set to fixed value ${round(fix_SMB, 2)}")
            return fix_SMB
        }
        if (loop_wanted_smb == "fullLoop") {                                // go for max impact
            consoleLog.add("SMB delivery ratio set to ${round(max(fix_SMB, new_SMB), 2)} as max of fixed and interpolated values")
            return max(fix_SMB, new_SMB)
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

    override fun addPreferenceScreen(preferenceManager: PreferenceManager, parent: PreferenceScreen, context: Context, requiredKey: String?) {
        if (requiredKey != null &&
            requiredKey != "absorption_smb_advanced" &&
            requiredKey != "activity_monitor" &&
            requiredKey != "auto_isf_settings" &&
            requiredKey != "smb_delivery_settings" &&
            requiredKey != "Libre_special_settings"
        ) return
        val category = PreferenceCategory(context)
        parent.addPreference(category)
        category.apply {
            key = "openapsautoisf_settings"
            title = rh.gs(R.string.openaps_auto_isf)
            initialExpandedChildrenCount = 0
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfMjKotlinButtonsEnabled, summary = R.string.mj_kotlin_buttons_enabled_summary, title = R.string.mj_kotlin_buttons_enabled_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual, summary = R.string.use_live_steps_on_virtual_summary, title = R.string.use_live_steps_on_virtual_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfFastRiseEnabled, summary = R.string.fast_rise_enabled_summary, title = R.string.fast_rise_enabled_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfLowReboundGuardEnabled, summary = R.string.low_rebound_guard_enabled_summary, title = R.string.low_rebound_guard_enabled_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfHp1OverrideEnabled, summary = R.string.hp1_override_enabled_summary, title = R.string.hp1_override_enabled_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled, summary = R.string.autoisf_uam_boost_unrestricted_summary, title = R.string.autoisf_uam_boost_unrestricted_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfUseLiveBatteryOnVirtual, summary = R.string.use_live_battery_on_virtual_summary, title = R.string.use_live_battery_on_virtual_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual, summary = R.string.use_live_mj_state_on_virtual_summary, title = R.string.use_live_mj_state_on_virtual_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfUseLiveSteroidEventsOnVirtual, summary = R.string.use_live_steroid_events_on_virtual_summary, title = R.string.use_live_steroid_events_on_virtual_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled, summary = R.string.steroid_kotlin_button_enabled_summary, title = R.string.steroid_kotlin_button_enabled_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfSteroidsUseTierC, summary = R.string.steroids_use_tier_c_summary, title = R.string.steroids_use_tier_c_title))
            addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsMaxBasal, dialogMessage = R.string.openapsma_max_basal_summary, title = R.string.openapsma_max_basal_title))
            addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsSmbMaxIob, dialogMessage = R.string.openapssmb_max_iob_summary, title = R.string.openapssmb_max_iob_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsUseAutosens, title = R.string.openapsama_use_autosens))
            //addPreference(AdaptiveUnitPreference(ctx = context, unitKey = UnitDoubleKey.ApsLgsThreshold, dialogMessage = R.string.lgs_threshold_summary, title = R.string.lgs_threshold_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsSensitivityRaisesTarget, summary = R.string.sensitivity_raises_target_summary, title = R.string.sensitivity_raises_target_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsResistanceLowersTarget, summary = R.string.resistance_lowers_target_summary, title = R.string.resistance_lowers_target_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfHighTtRaisesSens, summary = R.string.high_temptarget_raises_sensitivity_summary, title = R.string.high_temptarget_raises_sensitivity_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfLowTtLowersSens, summary = R.string.low_temptarget_lowers_sensitivity_summary, title = R.string.low_temptarget_lowers_sensitivity_title))
            addPreference(AdaptiveUnitPreference(ctx = context, unitKey = UnitDoubleKey.ApsAutoIsfHalfBasalExerciseTarget, dialogMessage = R.string.half_basal_exercise_target_summary, title = R.string.half_basal_exercise_target_title))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsUseSmb, summary = R.string.enable_smb_summary, title = R.string.enable_smb))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsUseSmbWithHighTt, summary = R.string.enable_smb_with_high_temp_target_summary, title = R.string.enable_smb_with_high_temp_target))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsUseSmbAlways, summary = R.string.enable_smb_always_summary, title = R.string.enable_smb_always))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsUseSmbWithCob, summary = R.string.enable_smb_with_cob_summary, title = R.string.enable_smb_with_cob))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsUseSmbWithLowTt, summary = R.string.enable_smb_with_temp_target_summary, title = R.string.enable_smb_with_temp_target))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsUseSmbAfterCarbs, summary = R.string.enable_smb_after_carbs_summary, title = R.string.enable_smb_after_carbs))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsUseUam, summary = R.string.enable_uam_summary, title = R.string.enable_uam))
            addPreference(AdaptiveIntPreference(ctx = context, intKey = IntKey.ApsMaxSmbFrequency, title = R.string.smb_interval_summary))
            addPreference(AdaptiveIntPreference(ctx = context, intKey = IntKey.ApsMaxMinutesOfBasalToLimitSmb, title = R.string.smb_max_minutes_summary))
            addPreference(AdaptiveIntPreference(ctx = context, intKey = IntKey.ApsUamMaxMinutesOfBasalToLimitSmb, dialogMessage = R.string.uam_smb_max_minutes, title = R.string.uam_smb_max_minutes_summary))
            addPreference(AdaptiveIntPreference(ctx = context, intKey = IntKey.ApsCarbsRequestThreshold, dialogMessage = R.string.carbs_req_threshold_summary, title = R.string.carbs_req_threshold))
            addPreference(preferenceManager.createPreferenceScreen(context).apply {
                key = "absorption_smb_advanced"
                title = rh.gs(app.aaps.core.ui.R.string.advanced_settings_title)
                addPreference(
                    AdaptiveIntentPreference(
                        ctx = context,
                        intentKey = IntentKey.ApsLinkToDocs,
                        intent = Intent().apply { action = Intent.ACTION_VIEW; data = rh.gs(R.string.openapsama_link_to_preference_json_doc).toUri() },
                        summary = R.string.openapsama_link_to_preference_json_doc_txt
                    )
                )
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAlwaysUseShortDeltas, summary = R.string.always_use_short_avg_summary, title = R.string.always_use_short_avg))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsMaxDailyMultiplier, dialogMessage = R.string.openapsama_max_daily_safety_multiplier_summary, title = R.string.openapsama_max_daily_safety_multiplier))
                addPreference(
                    AdaptiveDoublePreference(
                        ctx = context,
                        doubleKey = DoubleKey.ApsMaxCurrentBasalMultiplier,
                        dialogMessage = R.string.openapsama_current_basal_safety_multiplier_summary,
                        title = R.string.openapsama_current_basal_safety_multiplier
                    )
                )
            })
            addPreference(preferenceManager.createPreferenceScreen(context).apply {
                key = "activity_monitor"
                title = rh.gs(R.string.activity_monitor_title)
                summary = rh.gs(R.string.activity_monitor_summary)
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ActivityMonitorDetection, summary = R.string.activity_monitor_summary, title = R.string.activity_monitor_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ActivityScaleFactor, dialogMessage = R.string.activity_scale_factor_summary, title = R.string.activity_scale_factor_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.InactivityScaleFactor, dialogMessage = R.string.inactivity_scale_factor_summary, title = R.string.inactivity_scale_factor_title))
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ActivityMonitorOvernight, summary = R.string.ignore_inactivity_overnight_summary, title = R.string.ignore_inactivity_overnight_title))
                addPreference(AdaptiveIntPreference(ctx = context, intKey = IntKey.ActivityMonitorIdleStart, summary = R.string.inactivity_idle_start_summary, title = R.string.inactivity_idle_start_title))
                addPreference(AdaptiveIntPreference(ctx = context, intKey = IntKey.ActivityMonitorIdleEnd, summary = R.string.inactivity_idle_end_summary, title = R.string.inactivity_idle_end_title))
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ActivityMonitorShowStepsFromSmartphone, summary = R.string.steps_graph_from_smartphone_summary, title = R.string.steps_graph_from_smartphone_title))
            })
            addPreference(preferenceManager.createPreferenceScreen(context).apply {
                key = "auto_isf_settings"
                title = rh.gs(R.string.autoISF_settings_title)
                summary = rh.gs(R.string.autoISF_settings_summary)
                addPreference(preferenceManager.createPreferenceScreen(context).apply {
                    key = "Libre_special_settings"
                    title = "Libre special settings"  //rh.gs(R.string.smb_delivery_settings_title)
                    summary = "Calibrate and smooth Juggluco raw data"  //rh.gs(R.string.smb_delivery_settings_summary)
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.FslCalibrationTrigger, summary = R.string.calibration_stops_smb_summary, title = R.string.calibration_stops_smb_title))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.FslCalibrationEnd, summary = R.string.calibration_enable_smb_summary, title = R.string.calibration_enable_smb_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.FslCalOffset, dialogMessage = R.string.fslCal_Offset_summary, title = R.string.fslCal_Offset_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.FslCalSlope, dialogMessage = R.string.fslCal_Slope_summary, title = R.string.fslCal_Slope_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.FslSmoothAlpha, dialogMessage = R.string.fsl_exp1_factor_summary, title = R.string.fsl_exp1_factor_title))
                    // Added 2026-08-23: was List 1-only before this (toggle via "SensorAgeCodeToggleTT",
                    // TT 5.156) with no Settings-screen equivalent. This is the master switch for the
                    // whole SensorAge block (new-sensor days 0-3 AND aging-sensor days 11-15 below);
                    // ApsAutoIsfOldSensorAdjEnabled just underneath is a second, narrower gate checked
                    // only once inside that same block -- both must be on for any tier to apply.
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfSensorAgeCodeEnabled, summary = R.string.autoisf_sensor_age_code_enabled_summary, title = R.string.autoisf_sensor_age_code_enabled_title))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfOldSensorAdjEnabled, summary = R.string.old_sensor_adj_enabled_summary, title = R.string.old_sensor_adj_enabled_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfLibreSlopeOrig, dialogMessage = R.string.autoisf_libre_slope_orig_summary, title = R.string.autoisf_libre_slope_orig_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfLibreOffsetOrig, dialogMessage = R.string.autoisf_libre_offset_orig_summary, title = R.string.autoisf_libre_offset_orig_title))
                    addPreference(AdaptiveIntPreference(ctx = context, intKey = IntKey.MaintenanceCleanupDays, dialogMessage = R.string.MaintenanceCleanupDays_summary, title = R.string.MaintenanceCleanupDays_title))
                })
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsUseAutoIsfWeights, summary = R.string.openapsama_enable_autoISF, title = R.string.openapsama_enable_autoISF))
                // Added 2026-08-23 -- see applyUkf1DosingOverride()'s own doc comment (this file) for
                // exactly which glucose_status fields this replaces and which it deliberately leaves
                // alone.
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfUseUkf1ForDosing, summary = R.string.autoisf_use_ukf1_for_dosing_summary, title = R.string.autoisf_use_ukf1_for_dosing_title))
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfLoopEveryMinute, summary = R.string.autoisf_loop_every_minute_summary, title = R.string.autoisf_loop_every_minute_title))
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfShowGraphText, summary = R.string.autoisf_show_graph_text_summary, title = R.string.autoisf_show_graph_text_title))
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.IphoneHeartbeatSender, summary = R.string.iphone_heartbeat_sender_summary, title = R.string.iphone_heartbeat_sender_title))
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfReplayTraceEnabled, summary = R.string.autoisf_replay_trace_summary, title = R.string.autoisf_replay_trace_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfUkf1DeltaCompensationSlope, dialogMessage = R.string.autoisf_ukf1_delta_compensation_slope_summary, title = R.string.autoisf_ukf1_delta_compensation_slope_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfUkf1DeltaCompensationOffset, dialogMessage = R.string.autoisf_ukf1_delta_compensation_offset_summary, title = R.string.autoisf_ukf1_delta_compensation_offset_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfMin, dialogMessage = R.string.openapsama_autoISF_min_summary, title = R.string.openapsama_autoISF_min))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfMax, dialogMessage = R.string.openapsama_autoISF_max_summary, title = R.string.openapsama_autoISF_max))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfMaxLow, dialogMessage = R.string.openapsama_autoISF_max_low_summary, title = R.string.openapsama_autoISF_max_low))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfHp2NoSmbBelow, dialogMessage = R.string.hp2_no_smb_below_summary, title = R.string.hp2_no_smb_below_title))
                addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfMealBolusInSmbCap, summary = R.string.meal_bolus_in_smb_cap_summary, title = R.string.meal_bolus_in_smb_cap_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfBgAccelWeight, dialogMessage = R.string.openapsama_bgAccel_ISF_weight_summary, title = R.string.openapsama_bgAccel_ISF_weight))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfBgAccelWeightNormal, dialogMessage = R.string.autoisf_bgaccel_isf_weight_normal_summary, title = R.string.autoisf_bgaccel_isf_weight_normal_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfBgAccelWeightHigh, dialogMessage = R.string.autoisf_bgaccel_isf_weight_high_summary, title = R.string.autoisf_bgaccel_isf_weight_high_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfBgBrakeWeight, dialogMessage = R.string.openapsama_bgBrake_ISF_weight_summary, title = R.string.openapsama_bgBrake_ISF_weight))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfLowBgWeight, dialogMessage = R.string.openapsama_lower_ISFrange_weight_summary, title = R.string.openapsama_lower_ISFrange_weight))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfHighBgWeight, dialogMessage = R.string.openapsama_higher_ISFrange_weight_summary, title = R.string.openapsama_higher_ISFrange_weight))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfPpWeight, dialogMessage = R.string.openapsama_pp_ISF_weight_summary, title = R.string.openapsama_pp_ISF_weight))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfPpWeightNormal, dialogMessage = R.string.autoisf_pp_isf_weight_normal_summary, title = R.string.autoisf_pp_isf_weight_normal_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfPpWeightHigh, dialogMessage = R.string.autoisf_pp_isf_weight_high_summary, title = R.string.autoisf_pp_isf_weight_high_title))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfDuraWeight, dialogMessage = R.string.openapsama_dura_ISF_weight_summary, title = R.string.openapsama_dura_ISF_weight))
                addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfDuraWeightNormal, dialogMessage = R.string.autoisf_dura_isf_weight_normal_summary, title = R.string.autoisf_dura_isf_weight_normal_title))
                addPreference(AdaptiveIntPreference(ctx = context, intKey = IntKey.ApsAutoIsfIobThPercent, dialogMessage = R.string.openapsama_iob_threshold_percent_summary, title = R.string.openapsama_iob_threshold_percent))
                addPreference(preferenceManager.createPreferenceScreen(context).apply {
                    key = "smb_delivery_settings"
                    title = rh.gs(R.string.smb_delivery_settings_title)
                    summary = rh.gs(R.string.smb_delivery_settings_summary)
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfSmbDeliveryRatio, dialogMessage = R.string.openapsama_smb_delivery_ratio_summary, title = R.string.openapsama_smb_delivery_ratio))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfSmbDeliveryRatioMin, dialogMessage = R.string.openapsama_smb_delivery_ratio_min_summary, title = R.string.openapsama_smb_delivery_ratio_min))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfSmbDeliveryRatioMax, dialogMessage = R.string.openapsama_smb_delivery_ratio_max_summary, title = R.string.openapsama_smb_delivery_ratio_max))
                    addPreference(
                        AdaptiveDoublePreference(
                            ctx = context,
                            doubleKey = DoubleKey.ApsAutoIsfSmbDeliveryRatioBgRange,
                            dialogMessage = R.string.openapsama_smb_delivery_ratio_bg_range_summary,
                            title = R.string.openapsama_smb_delivery_ratio_bg_range
                        )
                    )
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfSmbMaxRangeExtension, dialogMessage = R.string.openapsama_smb_max_range_extension_summary, title = R.string.openapsama_smb_max_range_extension))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfSmbOffsetOverrideEnabled, summary = R.string.autoisf_smb_offset_override_enabled_summary, title = R.string.autoisf_smb_offset_override_enabled_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfSmbOffsetOverride, dialogMessage = R.string.autoisf_smb_offset_override_summary, title = R.string.autoisf_smb_offset_override_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfTodOffset0002, dialogMessage = R.string.autoisf_tod_offset_0002_summary, title = R.string.autoisf_tod_offset_0002_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfTodOffset0204, dialogMessage = R.string.autoisf_tod_offset_0204_summary, title = R.string.autoisf_tod_offset_0204_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfTodOffset0406, dialogMessage = R.string.autoisf_tod_offset_0406_summary, title = R.string.autoisf_tod_offset_0406_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfTodOffset0609, dialogMessage = R.string.autoisf_tod_offset_0609_summary, title = R.string.autoisf_tod_offset_0609_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfTodOffset0912, dialogMessage = R.string.autoisf_tod_offset_0912_summary, title = R.string.autoisf_tod_offset_0912_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfTodOffset1218, dialogMessage = R.string.autoisf_tod_offset_1218_summary, title = R.string.autoisf_tod_offset_1218_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfTodOffset1822, dialogMessage = R.string.autoisf_tod_offset_1822_summary, title = R.string.autoisf_tod_offset_1822_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfTodOffset2200, dialogMessage = R.string.autoisf_tod_offset_2200_summary, title = R.string.autoisf_tod_offset_2200_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfSmbDeliveryBaseline, dialogMessage = R.string.autoisf_smb_delivery_baseline_summary, title = R.string.autoisf_smb_delivery_baseline_title))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfBoostAutomationsEnabled, summary = R.string.autoisf_boost_automations_enabled_summary, title = R.string.autoisf_boost_automations_enabled_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfMildBoostRatio, dialogMessage = R.string.autoisf_mild_boost_ratio_summary, title = R.string.autoisf_mild_boost_ratio_title))
                    // Tier 3 "UAM Boost" (DetermineBasalAutoISF.kt) -- distinct from the
                    // ApsAutoIsfBoostAutomationsEnabled/ApsAutoIsfMildBoostRatio pair just above, which
                    // is BolusGiven/BolusGivenMild's own unrelated "boost".
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfUamBoostEnabled, summary = R.string.autoisf_uam_boost_enabled_summary, title = R.string.autoisf_uam_boost_enabled_title))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfProfileBatchAutoEnabled, summary = R.string.autoisf_profile_batch_auto_enabled_summary, title = R.string.autoisf_profile_batch_auto_enabled_title))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfProfileBatchRevertEnabled, summary = R.string.autoisf_profile_batch_revert_enabled_summary, title = R.string.autoisf_profile_batch_revert_enabled_title))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled, summary = R.string.autoisf_profile_batch_revert_c_enabled_summary, title = R.string.autoisf_profile_batch_revert_c_enabled_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfUamBoostMaxBolus, dialogMessage = R.string.autoisf_uam_boost_max_bolus_summary, title = R.string.autoisf_uam_boost_max_bolus_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfUamBoostMaxIobPercent, dialogMessage = R.string.autoisf_uam_boost_max_iob_summary, title = R.string.autoisf_uam_boost_max_iob_title))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfUamBoostScale, dialogMessage = R.string.autoisf_uam_boost_scale_summary, title = R.string.autoisf_uam_boost_scale_title))
                    // No GUI entry for InsulinReqPct -- see uamBoostInsulinReqPct's own doc comment
                    // below: calculated from ApsAutoIsfSmbDeliveryRatio * 100 instead of a separate
                    // setting, per explicit request 2026-08-18.
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfSmbOnEvenTarget, summary = R.string.enableSMB_EvenOn_OddOff_always_summary, title = R.string.enableSMB_EvenOn_OddOff_always))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfSplitBolusEnabled, summary = R.string.split_bolus_enabled_summary, title = R.string.split_bolus_enabled_title))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfShowCarbModelCurve, summary = R.string.show_carb_model_curve_summary, title = R.string.show_carb_model_curve_title))
                    addPreference(AdaptiveIntPreference(ctx = context, intKey = IntKey.ApsAutoIsfSplitBolusInterval, dialogMessage = R.string.split_bolus_interval_summary, title = R.string.split_bolus_interval_title))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfTddSensitivity, summary = R.string.autoisf_tdd_sensitivity_summary, title = R.string.autoisf_tdd_sensitivity))
                    addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = BooleanKey.ApsAutoIsfTddFactor, summary = R.string.autoisf_tdd_factor_summary, title = R.string.autoisf_tdd_factor))
                    addPreference(AdaptiveDoublePreference(ctx = context, doubleKey = DoubleKey.ApsAutoIsfTddFactorFallback, dialogMessage = R.string.autoisf_tdd_factor_fallback_summary, title = R.string.autoisf_tdd_factor_fallback_title))
                })
            })
        }
    }
}

/*
OpenAPSAutoISFPlugin.ktaisf321UK_654
*/

/** How long after its SMS a CarePortal note may still take that SMS text (see addCarePortalNote) */
private const val NOTE_SMS_PAIR_MS = 10_000L

/** acce_ISF never goes below this (2026-12-12, see [flooredAcceIsf]). */
internal const val ACCE_ISF_MIN = 0.6

/** The brake from a short BG dip may raise the ISF at most 1 / [ACCE_ISF_MIN] times; it can no longer go negative. */
internal fun flooredAcceIsf(acceIsf: Double): Double = max(acceIsf, ACCE_ISF_MIN)
