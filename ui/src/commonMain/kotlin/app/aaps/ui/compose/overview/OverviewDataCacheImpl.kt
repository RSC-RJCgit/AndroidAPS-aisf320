package app.aaps.ui.compose.overview

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.iob.InMemoryGlucoseValue
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.CA
import app.aaps.core.data.model.CAL
import app.aaps.core.data.model.EB
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.PS
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.LiveSteps
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.HR
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.SC
import app.aaps.core.data.model.TB
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.model.endOf
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.configuration.BackgroundWorkPause
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.db.compensateForClockSkew
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.graph.AapsClientLevel
import app.aaps.core.interfaces.overview.graph.AapsClientStatusData
import app.aaps.core.interfaces.overview.graph.AapsClientStatusItem
import app.aaps.core.interfaces.overview.graph.AbsIobGraphData
import app.aaps.core.interfaces.overview.graph.ActivityGraphData
import app.aaps.core.interfaces.overview.graph.AutoIsfGraphData
import app.aaps.core.interfaces.overview.graph.BasalGraphData
import app.aaps.core.interfaces.overview.graph.DominantIsf
import app.aaps.core.interfaces.overview.graph.dominantIsf
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BgInfoData
import app.aaps.core.interfaces.overview.graph.BgRange
import app.aaps.core.interfaces.overview.graph.BgiGraphData
import app.aaps.core.interfaces.overview.graph.BolusGraphPoint
import app.aaps.core.interfaces.overview.graph.BolusType
import app.aaps.core.interfaces.overview.graph.CalibrationGraphPoint
import app.aaps.core.interfaces.overview.graph.CarbsGraphPoint
import app.aaps.core.interfaces.overview.graph.CobGraphData
import app.aaps.core.interfaces.overview.graph.DevSlopeGraphData
import app.aaps.core.interfaces.overview.graph.DeviationsGraphData
import app.aaps.core.interfaces.overview.graph.EpsGraphPoint
import app.aaps.core.interfaces.overview.graph.ExtendedBolusGraphPoint
import app.aaps.core.interfaces.overview.graph.GraphConfigRepository
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.interfaces.overview.graph.HeartRateGraphData
import app.aaps.core.interfaces.overview.graph.IobGraphData
import app.aaps.core.interfaces.overview.graph.BgParabolaGraphData
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.overview.graph.ProfileDisplayData
import app.aaps.core.interfaces.overview.graph.RatioGraphData
import app.aaps.core.interfaces.overview.graph.RunningModeDisplayData
import app.aaps.core.interfaces.overview.graph.RunningModeGraphData
import app.aaps.core.interfaces.overview.graph.RunningModeSegment
import app.aaps.core.interfaces.overview.graph.SeriesType
import app.aaps.core.interfaces.overview.graph.StepsGraphData
import app.aaps.core.interfaces.overview.graph.TargetLineData
import app.aaps.core.interfaces.overview.graph.buildTargetLine
import app.aaps.core.interfaces.overview.graph.targetMiddleMgdl
import app.aaps.core.interfaces.overview.graph.TbrDisplayData
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.overview.graph.TempTargetDisplayData
import app.aaps.core.interfaces.overview.graph.TempTargetState
import app.aaps.core.interfaces.overview.graph.TherapyEventGraphPoint
import app.aaps.core.interfaces.overview.graph.TherapyEventType
import app.aaps.core.interfaces.overview.graph.TimeRange
import app.aaps.core.interfaces.overview.graph.TreatmentGraphData
import app.aaps.core.interfaces.overview.graph.VarSensGraphData
import app.aaps.core.interfaces.overview.graph.autoIsfListsFor
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.PumpStatusProvider
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventBucketedDataCreated
import app.aaps.core.interfaces.rx.events.EventLoopUpdateGui
import app.aaps.core.interfaces.rx.events.EventNewOpenLoopNotification
import app.aaps.core.interfaces.rx.events.EventNsClientStatusUpdated
import app.aaps.core.interfaces.ui.UiRestart
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.interfaces.workflow.CalculationSignals
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.apsAdjustedTargetMgdl
import app.aaps.core.objects.extensions.convertedToAbsolute
import app.aaps.core.objects.extensions.fromGv
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.ui.CoreUiStrings
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.overview.graphs.deviceChangeOf
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.time.TimeSource

/**
 * Implementation of OverviewDataCache using MutableStateFlow.
 * Singleton cache that observes database changes and updates UI state reactively.
 *
 * Architecture: Reactive Data Observation
 * - Observes GlucoseValue, TempTarget, EffectiveProfileSwitch changes via Flow
 * - Updates state flows immediately when data changes
 * - No dependency on calculation workflow for basic display data
 * - Each data type has its own StateFlow for granular recomposition
 *
 * MIGRATION NOTE: This coexists with OverviewDataImpl during migration.
 * Workers populate graph data. After migration complete, OverviewDataImpl will be deleted.
 */

// Thresholds for the pump pill shown on an AAPSClient. These are the Nightscout defaults. They used to
// be read from the server's "extendedSettings" through NSSettingsStatus, but the NSClient V3 API does
// not return that section, so the defaults were the only value ever used. They are stated here now.
private const val WARN_CLOCK_MINUTES = 30L
private const val URGENT_CLOCK_MINUTES = 60L
private const val WARN_RESERVOIR = 10.0
private const val URGENT_RESERVOIR = 5.0
private const val WARN_BATTERY_PERCENT = 30.0
private const val URGENT_BATTERY_PERCENT = 20.0
private const val WARN_BATTERY_VOLTAGE = 1.35
private const val URGENT_BATTERY_VOLTAGE = 1.3

// A protein/fat dose, from the note its bolus row carries: this app's "Protein and fat", a v3 master's "Delayed fpu2 of 4 dose" or
// "Protein/fat fpu4 (last of 4) of ...: cancelled". A client gets these through Nightscout (2026-11-18, per explicit request).
private val FPU_NOTE = Regex("""\bfpu\d+|Protein/fat|Protein and fat""", RegexOption.IGNORE_CASE)

internal fun isFpuNote(notes: String?): Boolean = notes != null && FPU_NOTE.containsMatchIn(notes)

// A delayed bolus check note: "Db10 wait", "Db20 covered", "Db80 end: ...". Db0 is the start, not a check.
private val DELAYED_CHECK_NOTE = Regex("""^Db[1-9][0-9]*\b""")
// ...that gave a dose: "Db15 0.80 U", or a v3 master's "Db15 delayed bolus (held back by ...): 0.8U delivered"
private val DELAYED_CHECK_GAVE = Regex("""^Db[0-9]+\s+[0-9]+(?:\.[0-9]+)?\s?U\b|[0-9]+(?:\.[0-9]+)?\s?U delivered""")
// A carb split part that waited: "D1.30 Carb split of ...: ... still to come, waiting: ..." (this app and v3)
private val SPLIT_WAIT_NOTE = Regex("""^D[0-9]+[.,][0-9]{2} Carb split\b""")

/**
 * A carb split or delayed bolus check that gave nothing (2026-11-18, per explicit request), marked by a dot at the top of the BG
 * graph. Protein/fat waits ("D0.62 Protein/fat ...") are not included. The same rule as the 3426 app's PrepareTreatmentsDataWorker.
 */
internal fun isEmptyDoseCheck(note: String?): Boolean {
    val text = note?.trim() ?: return false
    if (SPLIT_WAIT_NOTE.containsMatchIn(text)) return true
    return DELAYED_CHECK_NOTE.containsMatchIn(text) && !DELAYED_CHECK_GAVE.containsMatchIn(text)
}

/** How far before an SMB its own loop result can be: the loop runs, then the pump delivers. */
private const val STEP_CUT_MATCH_MS = 3 * 60_000L
private val STEP_CUT_REGEX = Regex("""\bStepCut=([0-9]+(?:\.[0-9]+)?)""")
private val STEP_CUT_ONLY_REGEX = Regex("""\bStepCutOnly=([0-9]+(?:\.[0-9]+)?)""")

/** How far from an SMB its fast-rise factor may be read: wider than [STEP_CUT_MATCH_MS], as in v3. */
private const val FAST_RISE_MATCH_MS = 15 * 60_000L
private val FAST_RISE_FACTOR_REGEX = Regex("""=\s*microBolus\s*\*\s*([0-9.]+)\s*;""")

/**
 * The fast-rise SMB factor times ten, as the digit v3 draws under the SMB arrow ("7" for 0.7), or "".
 *
 * The reason still carries "microBolus * 0.75" when the caps were skipped or tapered afterwards, so those two cases give
 * "" instead: nothing capped the SMB. Same rule as v3's PrepareTreatmentsDataWorker.
 */
internal fun fastRiseDigitFrom(reason: String): String {
    if (reason.contains("fast-rise caps skipped", ignoreCase = true)) return ""
    if (reason.contains("fast-rise caps tapered", ignoreCase = true)) return ""
    val factor = FAST_RISE_FACTOR_REGEX.find(reason)?.groupValues?.get(1)?.toDoubleOrNull() ?: return ""
    return (factor * 10).roundToInt().toString()
}

/**
 * Loops whose SMB step counts cut to 0 (2026-11-24, per explicit request): one per 5 minutes, the largest cut, so a run of
 * 1-minute loops does not draw a solid red block. A client has the master's results, so it shows the same.
 */
internal fun stepCutOnlyPoints(reasons: List<Pair<Long, String>>): List<Pair<Long, Double>> =
    reasons.mapNotNull { (t, r) -> STEP_CUT_ONLY_REGEX.find(r)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it >= 0.01 }?.let { t to it } }
        .groupBy { it.first / (5 * 60_000L) }
        .values
        .mapNotNull { slot -> slot.maxByOrNull { it.second } }

/**
 * The insulin the loop wrote as taken off its SMB by step counts ("StepCut=0.12", see DetermineBasalAutoISF.stepCutUnits), or 0.
 * With [oldReasons], a reason without that token is read by [oldStepCutFrom] instead.
 */
internal fun stepCutFrom(reason: String, oldReasons: Boolean = false): Double =
    STEP_CUT_REGEX.find(reason)?.groupValues?.get(1)?.toDoubleOrNull() ?: if (oldReasons) oldStepCutFrom(reason) else 0.0

private val OLD_HIGH_STEPS_REGEX = Regex("""microBolus \* 0\.7 extra; microBolus = (-?[0-9.]+)""")
private val OLD_LOW_STEPS_REGEX = Regex("""microBolus \* 0\.75 low-steps fast-rise extra cut \([^)]*\); microBolus = (-?[0-9.]+)""")
private val OLD_SHOWER_REGEX = Regex("""fast rise 0\.71[46] shower = (-?[0-9.]+)""")
private val OLD_CAPS_TAPERED_REGEX = Regex("""fast-rise caps tapered after UamBst \([^,]*, x([0-9.]+)""")
private val OLD_CAP30_WALKING_REGEX =
    Regex("""30min SMB cap: ([0-9.]+) -> ([0-9.]+) \(last30min ([0-9.]+)U(?: \+ ([0-9.]+)U bolus)? of ([0-9.]+)U cap[^)]*, walking\)""")

/**
 * Steps arrow fallback (2026-10-30, per explicit request) for reasons from before "StepCut=" (v3 masters before aisf321UK_1216):
 * the direct step cuts that the reason text already names. High steps x0.7 and little walking x0.75 print the SMB after the cut;
 * the shower caps print the change only when their IOB cap also applied; the walking 30 min cap prints its numbers. The Twilight
 * cap and the indirect effects (activity ratio, dura walking half, Tier 3 walking half) were never written, so they are missing.
 * A recent boost that skipped the fast-rise caps gave the first three back (all of it, or the taper's share).
 */
internal fun oldStepCutFrom(reason: String): Double {
    fun Regex.number(group: Int = 1) = find(reason)?.groupValues?.get(group)?.toDoubleOrNull()
    var fastRiseCut = 0.0
    OLD_SHOWER_REGEX.number()?.let { fastRiseCut += kotlin.math.abs(it) }
    OLD_HIGH_STEPS_REGEX.number()?.let { fastRiseCut += it.coerceAtLeast(0.0) * 0.3 / 0.7 }
    OLD_LOW_STEPS_REGEX.number()?.let { fastRiseCut += it.coerceAtLeast(0.0) * 0.25 / 0.75 }
    val givenBack = if (reason.contains("fast-rise caps skipped")) 1.0 else OLD_CAPS_TAPERED_REGEX.number()?.coerceIn(0.0, 1.0) ?: 0.0
    var cut = fastRiseCut * (1.0 - givenBack)
    OLD_CAP30_WALKING_REGEX.find(reason)?.groupValues?.let { g ->
        val before = g[1].toDoubleOrNull() ?: 0.0
        val after = g[2].toDoubleOrNull() ?: 0.0
        val unhalved = ((g[5].toDoubleOrNull() ?: 0.0) * 2.0 - (g[3].toDoubleOrNull() ?: 0.0) - (g[4].toDoubleOrNull() ?: 0.0)).coerceAtLeast(0.0)
        cut += (kotlin.math.min(before, unhalved) - after).coerceAtLeast(0.0)
    }
    return if (cut >= 0.01) cut else 0.0
}

/**
 * What a tap on a therapy event in the graph shows.
 *
 * A BG check is only an icon in the treatment belt, so its position does not show the value the way
 * the old BG graph did. The value goes in the label, before the note, so a long note that is cut at
 * the end of the one-line label cannot hide it.
 */
internal fun therapyEventLabel(te: TE, typeName: String, profileUtil: ProfileUtil, rh: TextResolver): String {
    val note = te.note?.takeIf { it.isNotBlank() }
    val bg = te.glucose?.let { profileUtil.fromMgdlToStringWithUnits(profileUtil.convertToMgdl(it, te.glucoseUnit)) }
    return when {
        bg != null && note != null -> rh.gs(UiStrings.graph_therapy_event_bg_with_note, bg, note)
        bg != null                 -> bg
        note != null               -> note
        else                       -> typeName
    }
}

@OptIn(FlowPreview::class)
@AssistedInject
class OverviewDataCacheImpl(
    private val aapsLogger: AAPSLogger,
    private val persistenceLayer: PersistenceLayer,
    private val processedTbrEbData: ProcessedTbrEbData,
    private val profileUtil: ProfileUtil,
    private val profileFunction: ProfileFunction,
    private val preferences: Preferences,
    private val graphConfigRepository: GraphConfigRepository,
    private val dateUtil: DateUtil,
    private val trendCalculator: TrendCalculator,
    @Assisted val iobCobCalculatorProvider: () -> IobCobCalculator,
    private val glucoseStatusProvider: GlucoseStatusProvider,
    private val loop: Loop,
    private val config: Config,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val rxBus: RxBus,
    private val activePlugin: ActivePlugin,
    private val decimalFormatter: DecimalFormatter,
    private val translator: Translator,
    private val rh: TextResolver,
    private val pumpStatusProvider: PumpStatusProvider,
    private val receiverStatusStore: ReceiverStatusStore,
    private val backgroundWorkPause: BackgroundWorkPause,
    private val uiRestart: UiRestart,
    fabricPrivacy: FabricPrivacy,
    @Assisted val signals: CalculationSignals,
    @Assisted val observeDatabase: Boolean
) : OverviewDataCache {

    // Lazy lookup breaks the cache ↔ iobCobCalculator construction cycle.
    // Only used on DB-observation paths (observeDatabase == true).
    private val iobCobCalculator: IobCobCalculator get() = iobCobCalculatorProvider()

    // Every graph value goes through this before it is stored in a flow, see NonFiniteGraphValues
    private val nonFinite = NonFiniteGraphValues(fabricPrivacy)

    private fun List<GraphDataPoint>.finite(series: String): List<GraphDataPoint> = nonFinite.drop(series, this, { it.timestamp }, { it.value })

    private fun List<BgDataPoint>.finiteBg(series: String): List<BgDataPoint> = nonFinite.drop(series, this, { it.timestamp }, { it.value })

    private val scope = CoroutineScope(SupervisorJob() + aapsIoDispatcher)

    // =========================================================================
    // State flows (must be declared before init block to avoid race conditions)
    // =========================================================================

    private val _calcProgressFlow = MutableStateFlow(100)
    override val calcProgressFlow: StateFlow<Int> = _calcProgressFlow.asStateFlow()

    // Time range
    private val _timeRangeFlow = MutableStateFlow<TimeRange?>(null)
    override val timeRangeFlow: StateFlow<TimeRange?> = _timeRangeFlow.asStateFlow()

    // BG data flows
    private val _bgReadingsFlow = MutableStateFlow<List<BgDataPoint>>(emptyList())
    override val bgReadingsFlow: StateFlow<List<BgDataPoint>> = _bgReadingsFlow.asStateFlow()
    private val _bucketedDataFlow = MutableStateFlow<List<BgDataPoint>>(emptyList())
    override val bucketedDataFlow: StateFlow<List<BgDataPoint>> = _bucketedDataFlow.asStateFlow()
    private val _predictionsFlow = MutableStateFlow<List<BgDataPoint>>(emptyList())
    override val predictionsFlow: StateFlow<List<BgDataPoint>> = _predictionsFlow.asStateFlow()
    private val _bgInfoFlow = MutableStateFlow<BgInfoData?>(null)
    override val bgInfoFlow: StateFlow<BgInfoData?> = _bgInfoFlow.asStateFlow()

    // One-shot deferred recompute that flips isOutdated to true exactly when the last BG
    // crosses 9 min old. Cancelled and re-armed by each updateBgInfoFromDatabase() call,
    // so a fresh BG arriving before staleness simply restarts the timer.
    private var staleBgTransitionJob: Job? = null

    // Overview chip flows
    private val _tempTargetFlow = MutableStateFlow<TempTargetDisplayData?>(null)
    override val tempTargetFlow: StateFlow<TempTargetDisplayData?> = _tempTargetFlow.asStateFlow()
    private val _profileFlow = MutableStateFlow<ProfileDisplayData?>(null)
    override val profileFlow: StateFlow<ProfileDisplayData?> = _profileFlow.asStateFlow()
    private val _runningModeFlow = MutableStateFlow<RunningModeDisplayData?>(null)
    override val runningModeFlow: StateFlow<RunningModeDisplayData?> = _runningModeFlow.asStateFlow()
    private val _tbrFlow = MutableStateFlow<TbrDisplayData?>(null)
    override val tbrFlow: StateFlow<TbrDisplayData?> = _tbrFlow.asStateFlow()

    override fun refreshTempTarget() {
        scope.launch { updateTempTargetFromDatabase() }
    }

    override fun refreshProfile() {
        scope.launch { updateProfileFromDatabase() }
    }

    override fun refreshRunningMode() {
        scope.launch { updateRunningModeFromDatabase() }
    }

    override fun refreshTbr() {
        scope.launch { updateTbrFromDatabase() }
    }

    // Secondary graph flows
    private val _iobGraphFlow = MutableStateFlow(IobGraphData(emptyList(), emptyList()))
    override val iobGraphFlow: StateFlow<IobGraphData> = _iobGraphFlow.asStateFlow()
    private val _absIobGraphFlow = MutableStateFlow(AbsIobGraphData(emptyList()))
    override val absIobGraphFlow: StateFlow<AbsIobGraphData> = _absIobGraphFlow.asStateFlow()
    private val _cobGraphFlow = MutableStateFlow(CobGraphData(emptyList(), emptyList()))
    override val cobGraphFlow: StateFlow<CobGraphData> = _cobGraphFlow.asStateFlow()
    private val _activityGraphFlow = MutableStateFlow(ActivityGraphData(emptyList(), emptyList()))
    override val activityGraphFlow: StateFlow<ActivityGraphData> = _activityGraphFlow.asStateFlow()
    private val _bgiGraphFlow = MutableStateFlow(BgiGraphData(emptyList(), emptyList()))
    override val bgiGraphFlow: StateFlow<BgiGraphData> = _bgiGraphFlow.asStateFlow()
    private val _deviationsGraphFlow = MutableStateFlow(DeviationsGraphData(emptyList()))
    override val deviationsGraphFlow: StateFlow<DeviationsGraphData> = _deviationsGraphFlow.asStateFlow()
    private val _ratioGraphFlow = MutableStateFlow(RatioGraphData(emptyList()))
    override val ratioGraphFlow: StateFlow<RatioGraphData> = _ratioGraphFlow.asStateFlow()
    private val _devSlopeGraphFlow = MutableStateFlow(DevSlopeGraphData(emptyList(), emptyList()))
    override val devSlopeGraphFlow: StateFlow<DevSlopeGraphData> = _devSlopeGraphFlow.asStateFlow()
    private val _varSensGraphFlow = MutableStateFlow(VarSensGraphData(emptyList()))
    override val varSensGraphFlow: StateFlow<VarSensGraphData> = _varSensGraphFlow.asStateFlow()
    private val _autoIsfGraphFlow = MutableStateFlow(AutoIsfGraphData())
    override val autoIsfGraphFlow: StateFlow<AutoIsfGraphData> = _autoIsfGraphFlow.asStateFlow()
    private val _heartRateGraphFlow = MutableStateFlow(HeartRateGraphData(emptyList()))
    override val heartRateGraphFlow: StateFlow<HeartRateGraphData> = _heartRateGraphFlow.asStateFlow()
    private val _stepsGraphFlow = MutableStateFlow(StepsGraphData(emptyList()))
    override val stepsGraphFlow: StateFlow<StepsGraphData> = _stepsGraphFlow.asStateFlow()

    // AutoISF fork: the BG parabola on the BG graph
    private val _bgParabolaGraphFlow = MutableStateFlow(BgParabolaGraphData(emptyList(), emptyList()))
    override val bgParabolaGraphFlow: StateFlow<BgParabolaGraphData> = _bgParabolaGraphFlow.asStateFlow()

    private val _treatmentGraphFlow = MutableStateFlow(TreatmentGraphData(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
    override val treatmentGraphFlow: StateFlow<TreatmentGraphData> = _treatmentGraphFlow.asStateFlow()
    private val _epsGraphFlow = MutableStateFlow<List<EpsGraphPoint>>(emptyList())
    override val epsGraphFlow: StateFlow<List<EpsGraphPoint>> = _epsGraphFlow.asStateFlow()
    private val _basalGraphFlow = MutableStateFlow(BasalGraphData(emptyList(), emptyList(), 0.0))
    override val basalGraphFlow: StateFlow<BasalGraphData> = _basalGraphFlow.asStateFlow()
    private val _targetLineFlow = MutableStateFlow(TargetLineData(emptyList()))
    override val targetLineFlow: StateFlow<TargetLineData> = _targetLineFlow.asStateFlow()
    private val _runningModeGraphFlow = MutableStateFlow(RunningModeGraphData(emptyList()))
    override val runningModeGraphFlow: StateFlow<RunningModeGraphData> = _runningModeGraphFlow.asStateFlow()

    // NSClient status
    private val _nsClientStatusFlow = MutableStateFlow(AapsClientStatusData())
    override val nsClientStatusFlow: StateFlow<AapsClientStatusData> = _nsClientStatusFlow.asStateFlow()

    // Declared HERE, above init, on purpose. Kotlin runs property initialisers and init blocks in
    // declaration order, and the init below starts flow collectors that call the rebuild functions
    // these locks guard. Declared further down the file - which is where they used to be, next to
    // the functions that use them - they were still null when a debounced emission arrived before
    // construction finished, and the collector died with
    // "NullPointerException: ... Mutex.lock(...) on a null object reference".
    private val runningModeRebuildMutex = Mutex()
    private val targetLineRebuildMutex = Mutex()
    private val basalRebuildRequests = Channel<String>(Channel.CONFLATED)

    init {
        // One rebuild at a time, with one follow-up for changes that arrive while it runs.
        scope.launch {
            for (reason in basalRebuildRequests) {
                try {
                    rebuildBasalGraph(reason)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    aapsLogger.error(LTag.UI, "Basal graph rebuild failed: $reason", e)
                }
            }
        }

        // Scope-agnostic: always bridge calculation progress into the flow.
        scope.launch {
            signals.progress.collect { _calcProgressFlow.value = it }
        }

        // Scope-agnostic: rebuild graphs whenever the window shifts. For history this is
        // the only trigger (navigation); for live it complements the DB-change listeners
        // below. The rebuilders themselves read from the DB using the current range.
        scope.launch {
            timeRangeFlow
                .filterNotNull()
                .debounce(300)
                .collect {
                    rebuildTreatmentGraph()
                    rebuildEpsGraph()
                    rebuildRunningModeGraph()
                    rebuildTargetLine()
                    basalRebuildRequests.trySend("visible range")
                    rebuildHeartRateGraph()
                    rebuildStepsGraph()
                }
        }

        // Scope-agnostic: new predictions move the right edge of the axis, and the series that are
        // drawn to that edge have to follow. `timeRangeFlow` alone is not enough: a `StateFlow`
        // drops a value equal to the last one, so a prediction run that leaves `endTime` where it
        // was emits nothing here, and the basal would keep the previous horizon while the axis has
        // already taken the new one.
        scope.launch {
            predictionsFlow
                .debounce(300)
                .collect {
                    rebuildRunningModeGraph()
                    rebuildTargetLine()
                    if (observeDatabase && showPredictions) basalRebuildRequests.trySend("predictions")
                }
        }

        // Scope-agnostic: switching the predictions overlay moves the right edge of the axis by
        // hours in one step (see `graphEndTime`), and nothing else emits when it is toggled. Only
        // changes matter, so the value the repository already holds is dropped - the first rebuild
        // has taken it into account anyway.
        scope.launch {
            graphConfigRepository.graphConfigFlow
                .map { SeriesType.PREDICTIONS in it.bgOverlays }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    rebuildRunningModeGraph()
                    rebuildTargetLine()
                    basalRebuildRequests.trySend("prediction overlay")
                }
        }

        if (observeDatabase) {
            // Load initial data from database.
            // Gated on app init: updateTbrFromDatabase -> iobCobCalculator.getBasalData ->
            // PluginStore.activePumpInternal throws "No pump selected" when the cache is
            // constructed before ConfigBuilder.initialize() has populated the active pump.
            // initProgressFlow is a StateFlow, so if init is already done this returns
            // immediately; otherwise it suspends until it completes.
            scope.launch {
                config.initProgressFlow.first { it.done }
                aapsLogger.debug(LTag.UI, "OverviewDataCache: Loading initial data")
                updateBgInfoFromDatabase()
                updateProfileFromDatabase()
                updateTempTargetFromDatabase()
                updateRunningModeFromDatabase()
                updateTbrFromDatabase()
            }

            // Observe GlucoseValue changes
            scope.launch {
                persistenceLayer.observeChanges(GV::class)
                    .compensateForClockSkew(config, dateUtil)
                    .collect { glucoseValues ->
                        aapsLogger.debug(LTag.UI, "GV change detected, updating BgInfo (${glucoseValues.size} values)")
                        updateBgInfoFromDatabase()
                    }
            }

            // TT and EPS chip observers are handled below in Category B reactive graph observers
            // RM chip observer is also handled below in Category B

            // Refresh trend arrow after bucketed data is created (bucketed data is ready after this event).
            // This event comes with every new BG, so the TBR chip is read again here too. Two changes of
            // the chip write nothing to the database, so no observer below sees them (#5744):
            // - The scheduled basal changes during the day. The percent is a share of that basal.
            // - A TBR starts. A pump clock ahead of the phone gives the row a start in the future, and the
            //   read after the write can come before that start and find no TBR.
            scope.launch {
                rxBus.toFlow(EventBucketedDataCreated::class).collect {
                    aapsLogger.debug(LTag.UI, "Bucketed data created, refreshing BgInfo for trend arrow and TBR")
                    updateBgInfoFromDatabase()
                    updateTbrFromDatabase()
                }
            }

            // Observe unit changes — affects BG value formatting and TT target range text
            scope.launch {
                preferences.observe(StringKey.GeneralUnits).collect {
                    aapsLogger.debug(LTag.UI, "Units changed, refreshing BgInfo and TempTarget")
                    updateBgInfoFromDatabase()
                    updateTempTargetFromDatabase()
                }
            }

            // Observe high/low mark changes — affects BG range classification (circle color)
            scope.launch {
                preferences.observe(UnitDoubleKey.OverviewHighMark).collect {
                    aapsLogger.debug(LTag.UI, "High mark changed, refreshing BgInfo")
                    updateBgInfoFromDatabase()
                }
            }
            scope.launch {
                preferences.observe(UnitDoubleKey.OverviewLowMark).collect {
                    aapsLogger.debug(LTag.UI, "Low mark changed, refreshing BgInfo")
                    updateBgInfoFromDatabase()
                }
            }

            // =========================================================================
            // iOS background (2026-10-18): the graph rebuilds that waited run once when the app comes back.
            scope.launch {
                backgroundWorkPause.paused.collect { paused ->
                    if (!paused && rebuildsPending) {
                        rebuildsPending = false
                        aapsLogger.debug(LTag.UI, "OverviewDataCache: back from background, rebuilding graphs")
                        rebuildTreatmentGraph()
                        rebuildEpsGraph()
                        rebuildRunningModeGraph()
                        rebuildTargetLine()
                        basalRebuildRequests.trySend("foreground")
                        rebuildHeartRateGraph()
                        rebuildStepsGraph()
                    }
                }
            }

            // Category B reactive graph observers (treatments, RM, TT, basal)
            // =========================================================================

            // Observe treatment-related DB changes
            for (type in listOf(
                BS::class, CA::class, EB::class, TE::class, CAL::class
            )) {
                scope.launch {
                    persistenceLayer.observeChanges(type)
                        .compensateForClockSkew(config, dateUtil)
                        .debounce(300)
                        .collect { rebuildUnlessPaused { rebuildTreatmentGraph() } }
                }
            }
            // Observe HR changes for treatment graph + heart rate graph
            scope.launch {
                persistenceLayer.observeChanges(HR::class)
                    .compensateForClockSkew(config, dateUtil)
                    .debounce(300)
                    .collect {
                        rebuildUnlessPaused { rebuildTreatmentGraph() }
                        rebuildUnlessPaused { rebuildHeartRateGraph() }
                    }
            }
            // Observe SC changes for treatment graph + steps graph
            scope.launch {
                persistenceLayer.observeChanges(SC::class)
                    .compensateForClockSkew(config, dateUtil)
                    .debounce(300)
                    .collect {
                        rebuildUnlessPaused { rebuildTreatmentGraph() }
                        rebuildUnlessPaused { rebuildStepsGraph() }
                    }
            }
            // Observe running mode changes for graph + chip
            scope.launch {
                persistenceLayer.observeChanges(RM::class)
                    .compensateForClockSkew(config, dateUtil)
                    .debounce(300)
                    .collect {
                        updateRunningModeFromDatabase()
                        rebuildUnlessPaused { rebuildRunningModeGraph() }
                    }
            }

            // Observe TT changes for target line graph + chip
            scope.launch {
                persistenceLayer.observeChanges(TT::class)
                    .compensateForClockSkew(config, dateUtil)
                    .debounce(300)
                    .collect {
                        updateTempTargetFromDatabase()
                        rebuildUnlessPaused { rebuildTargetLine() }
                    }
            }
            // Refresh TT chip after APS loop runs so the APS-adjusted target (read from
            // loop.lastRun.constraintsProcessed.targetBG) is reflected in the ADJUSTED state.
            scope.launch {
                merge(
                    rxBus.toFlow(EventLoopUpdateGui::class),
                    rxBus.toFlow(EventNewOpenLoopNotification::class)
                ).collect { updateTempTargetFromDatabase() }
            }
            // AAPSCLIENT counterpart: the ADJUSTED text comes from
            // processedDeviceStatusData.getAPSResult()?.targetBG, which NSDeviceStatusHandler
            // mutates in place when a new NS devicestatus arrives — no DB change, no flow.
            // EventNsClientStatusUpdated fires after every devicestatus batch on AAPSCLIENT,
            // so re-read the cache then. Also covers the post-expiry case where the master's
            // APS result no longer matches the just-expired TT.
            if (config.AAPSCLIENT) {
                scope.launch {
                    rxBus.toFlow(EventNsClientStatusUpdated::class)
                        .debounce(300)
                        .collect { updateTempTargetFromDatabase() }
                }
            }
            // EPS changes affect EPS graph, profile chip, TT chip, TBR chip, target line, and basal
            scope.launch {
                persistenceLayer.observeChanges(EPS::class)
                    .compensateForClockSkew(config, dateUtil)
                    .debounce(300)
                    .collect {
                        rebuildUnlessPaused { rebuildEpsGraph() }
                        delay(500) // Allow ProfileFunctionImpl cache invalidation
                        updateProfileFromDatabase()
                        updateTempTargetFromDatabase()
                        // The TBR chip shows a share of the profile basal. A new profile changes that share
                        // while the TBR row stays the same, so the TB observer below does not run. Without
                        // this call a TBR in U/h kept the percent of the old profile until its end (#5744).
                        updateTbrFromDatabase()
                        rebuildUnlessPaused { rebuildTargetLine() }
                        rebuildUnlessPaused { basalRebuildRequests.trySend("effective profile") }
                    }
            }
            // How long a temporary switch lasts is in the PS, not the EPS: a PS made longer or shorter writes no EPS
            scope.launch {
                persistenceLayer.observeChanges(PS::class)
                    .compensateForClockSkew(config, dateUtil)
                    .debounce(300)
                    .collect { updateProfileFromDatabase() }
            }

            // Observe basal-related DB changes
            scope.launch {
                persistenceLayer.observeChanges(TB::class)
                    .compensateForClockSkew(config, dateUtil)
                    .debounce(300)
                    .collect {
                        rebuildUnlessPaused { basalRebuildRequests.trySend("temporary basal") }
                        updateTbrFromDatabase()
                    }
            }
            scope.launch {
                persistenceLayer.observeChanges(EB::class)
                    .compensateForClockSkew(config, dateUtil)
                    .debounce(300)
                    .collect { rebuildUnlessPaused { basalRebuildRequests.trySend("extended bolus") } }
            }

            // observeChanges() does not fire when the DB is wiped via clearAllTables().
            // databaseClearedFlow is the dedicated signal for that case. Re-fetching after
            // reset() restores chips (RM, TT, profile) to their empty-DB defaults so they
            // remain visible and interactive instead of disappearing entirely.
            scope.launch {
                persistenceLayer.databaseClearedFlow.collect {
                    aapsLogger.debug(LTag.UI, "OverviewDataCache: DB cleared, reloading chip data")
                    reset()
                    updateBgInfoFromDatabase()
                    updateProfileFromDatabase()
                    updateTempTargetFromDatabase()
                    updateRunningModeFromDatabase()
                    updateTbrFromDatabase()
                }
            }

            // A language change or an import rebuilds the screens, but the texts held here were built in
            // the old language or from the old settings, and nothing in the database changed to say so.
            // Without this the BG circle still said "stabilní" to a screen reader after a switch to
            // Romanian. Read everything that holds text again, like after a wipe but without the reset.
            scope.launch {
                uiRestart.signal.drop(1).collect {
                    aapsLogger.debug(LTag.UI, "OverviewDataCache: UI restart, reloading texts")
                    updateBgInfoFromDatabase()
                    updateProfileFromDatabase()
                    updateTempTargetFromDatabase()
                    updateRunningModeFromDatabase()
                    updateTbrFromDatabase()
                    rebuildTreatmentGraph()
                    rebuildEpsGraph()
                    if (config.AAPSCLIENT) rebuildNsClientStatus()
                }
            }

            // NSClient status: initial load + rxBus subscription + 60s ticker — but only while
            // the nsClientStatusFlow has observers. The cache is a singleton, so without this
            // gate the 60s rebuild would fire 24/7 even though the flow is only consumed by the
            // overview (AAPSCLIENT-only).
            if (config.AAPSCLIENT) {
                scope.launch {
                    _nsClientStatusFlow.subscriptionCount
                        .map { it > 0 }
                        .distinctUntilChanged()
                        .collectLatest { hasSubscribers ->
                            if (!hasSubscribers) return@collectLatest
                            rebuildNsClientStatus()
                            launch {
                                rxBus.toFlow(EventNsClientStatusUpdated::class).collect {
                                    rebuildNsClientStatus()
                                }
                            }
                            while (true) {
                                delay(60_000)
                                rebuildNsClientStatus()
                            }
                        }
                }
            } else {
                // A master sends its device status and never reads it back, so the same card is
                // filled from this phone's own pump, loop, AutoISF and battery data.
                scope.launch {
                    _nsClientStatusFlow.subscriptionCount
                        .map { it > 0 }
                        .distinctUntilChanged()
                        .collectLatest { hasSubscribers ->
                            if (!hasSubscribers) return@collectLatest
                            rebuildMasterStatus()
                            launch {
                                rxBus.toFlow(EventLoopUpdateGui::class)
                                    .debounce(300)
                                    .collect { rebuildMasterStatus() }
                            }
                            while (true) {
                                delay(60_000)
                                rebuildMasterStatus()
                            }
                        }
                }
            }
        }
    }

    // =========================================================================
    // BgInfo computation
    // =========================================================================

    private suspend fun updateBgInfoFromDatabase() {
        // Cancel any pending stale-transition timer; we'll re-arm at the bottom if needed.
        staleBgTransitionJob?.cancel()
        staleBgTransitionJob = null

        // Use bucketed (smoothed) data like legacy, with raw DB fallback
        val lastBg = iobCobCalculator.ads.bucketedData?.firstOrNull()
        val lastGv = lastBg ?: persistenceLayer.getLastGlucoseValue()?.let { InMemoryGlucoseValue.fromGv(it) }
        if (lastGv == null) {
            _bgInfoFlow.value = null
            return
        }

        val bgMgdl = lastGv.recalculated
        val highMark = preferences.get(UnitDoubleKey.OverviewHighMark)
        val lowMark = preferences.get(UnitDoubleKey.OverviewLowMark)
        val valueInUnits = profileUtil.fromMgdlToUnits(bgMgdl)

        val bgRange = when {
            valueInUnits > highMark -> BgRange.HIGH
            valueInUnits < lowMark  -> BgRange.LOW
            else                    -> BgRange.IN_RANGE
        }

        val isOutdated = lastGv.timestamp < dateUtil.now() - T.mins(Constants.OLD_BG_MINUTES).msecs()
        val trendArrow = trendCalculator.getTrendArrow(iobCobCalculator.ads)
        val trendDescription = trendCalculator.getTrendDescription(iobCobCalculator.ads)
        val glucoseStatus = glucoseStatusProvider.glucoseStatusData

        _bgInfoFlow.value = BgInfoData(
            bgValue = valueInUnits,
            bgText = profileUtil.fromMgdlToStringInUnits(bgMgdl),
            bgRange = bgRange,
            isOutdated = isOutdated,
            timestamp = lastGv.timestamp,
            trendArrow = trendArrow,
            trendDescription = trendDescription,
            delta = glucoseStatus?.let { profileUtil.fromMgdlToUnits(it.delta) },
            deltaText = glucoseStatus?.let { profileUtil.fromMgdlToSignedStringInUnits(it.delta) },
            shortAvgDelta = glucoseStatus?.let { profileUtil.fromMgdlToUnits(it.shortAvgDelta) },
            shortAvgDeltaText = glucoseStatus?.let { profileUtil.fromMgdlToSignedStringInUnits(it.shortAvgDelta) },
            longAvgDelta = glucoseStatus?.let { profileUtil.fromMgdlToUnits(it.longAvgDelta) },
            longAvgDeltaText = glucoseStatus?.let { profileUtil.fromMgdlToSignedStringInUnits(it.longAvgDelta) }
        )

        // Arm the one-shot timer so isOutdated flips to true the moment this BG turns 9 min old.
        // No new DB event fires when time merely passes, so without this the strikethrough would
        // never appear for an actually-stale value.
        if (!isOutdated) {
            val delayMs = lastGv.timestamp + T.mins(Constants.OLD_BG_MINUTES).msecs() - dateUtil.now()
            if (delayMs > 0) {
                staleBgTransitionJob = scope.launch {
                    delay(delayMs)
                    aapsLogger.debug(LTag.UI, "BG crossed staleness threshold, refreshing BgInfo")
                    updateBgInfoFromDatabase()
                }
            }
        }
    }

    // =========================================================================
    // TempTarget computation
    // =========================================================================

    private suspend fun updateTempTargetFromDatabase() {
        val units = profileFunction.getUnits()
        val now = dateUtil.now()
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(now)

        val displayData = if (tempTarget != null) {
            // Active TT - store target range only (ViewModel adds "until HH:MM")
            val targetRange = profileUtil.toTargetRangeString(tempTarget.lowTarget, tempTarget.highTarget, GlucoseUnit.MGDL, units)
            TempTargetDisplayData(
                targetRangeText = targetRange,
                state = TempTargetState.ACTIVE,
                timestamp = tempTarget.timestamp,
                duration = tempTarget.duration,
                reason = tempTarget.reason
            )
        } else {
            // No active TT - check profile
            val profile = profileFunction.getProfile()
            if (profile != null) {
                // Check if APS/AAPSCLIENT has adjusted target
                val adjustedTarget = profile.apsAdjustedTargetMgdl(loop, config, processedDeviceStatusData)
                if (adjustedTarget != null) {
                    // APS adjusted target
                    val apsTarget = profileUtil.toTargetRangeString(adjustedTarget, adjustedTarget, GlucoseUnit.MGDL, units)
                    TempTargetDisplayData(apsTarget, TempTargetState.ADJUSTED, 0L, 0L)
                } else {
                    // Default profile target
                    val profileTarget = profileUtil.toTargetRangeString(profile.getTargetLowMgdl(), profile.getTargetHighMgdl(), GlucoseUnit.MGDL, units)
                    TempTargetDisplayData(profileTarget, TempTargetState.NONE, 0L, 0L)
                }
            } else {
                // No profile loaded yet
                TempTargetDisplayData("", TempTargetState.NONE, 0L, 0L)
            }
        }

        _tempTargetFlow.value = displayData
    }

    // =========================================================================
    // Profile computation
    // =========================================================================

    private suspend fun updateProfileFromDatabase() {
        val profile = profileFunction.getProfile()
        var isModified = false
        var percentage = 100
        var timestamp = 0L
        var duration = 0L

        if (profile is ProfileSealed.EPS) {
            val eps = profile.value
            // The EPS has no duration: a temporary switch is the requested one, with its own start and end
            val temporary = profileFunction.getRequestedProfile()?.takeIf { it.duration > 0 }
            isModified = eps.originalPercentage != 100 || eps.originalTimeshift != 0L || temporary != null
            percentage = eps.originalPercentage
            timestamp = temporary?.timestamp ?: eps.timestamp
            duration = temporary?.duration ?: 0L
        }

        _profileFlow.value = ProfileDisplayData(
            profileName = profileFunction.getProfileName(),  // Raw name, ViewModel adds remaining time
            isLoaded = profile != null,
            isModified = isModified,
            percentage = percentage,
            timestamp = timestamp,
            duration = duration
        )
    }

    // =========================================================================
    // Running mode computation
    // =========================================================================

    private suspend fun updateRunningModeFromDatabase() {
        // Read directly from DB — loop.runningModeRecord routes through runningModePreCheck()
        // which touches activePump and crashes at startup before the pump plugin is selected.
        // Loop will correct mode itself when it next runs; the RM observer will pick it up.
        val now = dateUtil.now()
        // On a client, null when nothing is stored for this moment: a follower that has never synced a
        // permanent record does not know the master's mode, and RM.DEFAULT_MODE would be drawn as a
        // definite "loop disabled" - see PersistenceLayer.getRunningModeActiveAtOrNull.
        // On the master the default is not a guess. With nothing stored the loop really runs in
        // RM.DEFAULT_MODE (Loop.runningMode() reads getRunningModeActiveAt), so show that mode.
        val rmRecord =
            if (config.AAPSCLIENT) persistenceLayer.getRunningModeActiveAtOrNull(now)
            else persistenceLayer.getRunningModeActiveAt(now)

        // Store raw data only - ViewModel computes display text
        _runningModeFlow.value = rmRecord?.let {
            RunningModeDisplayData(
                mode = it.mode,
                timestamp = it.timestamp,
                duration = it.duration,
                recordId = it.id
            )
        }
    }

    // =========================================================================
    // Running TBR chip computation
    // =========================================================================

    private suspend fun updateTbrFromDatabase() {
        val profile = profileFunction.getProfile()
        if (profile == null) {
            _tbrFlow.value = TbrDisplayData(TbrState.NONE, 0L, 0L)
            return
        }
        val now = dateUtil.now()
        val basalData = iobCobCalculator.getBasalData(profile, now)
        val state = when {
            !basalData.isTempBasalRunning                             -> TbrState.NONE
            abs(basalData.tempBasalAbsolute - basalData.basal) < 0.01 -> TbrState.NONE
            basalData.tempBasalAbsolute > basalData.basal             -> TbrState.HIGH
            else                                                      -> TbrState.LOW
        }
        // Pull timing from the active TB row for expiry detection on ticks. Extended boluses
        // converted to TBR (EB-as-TB) won't have a TB row; state is still correct but the
        // ViewModel won't auto-refresh on expiry — the next TB DB event or BG catches it.
        val activeTb = if (state != TbrState.NONE) persistenceLayer.getTemporaryBasalActiveAt(now) else null
        _tbrFlow.value = TbrDisplayData(
            state = state,
            timestamp = activeTb?.timestamp ?: 0L,
            duration = activeTb?.duration ?: 0L,
            // From the actual rate and the profile basal, so it is the same for pumps that set a TBR
            // in % and in U/h
            percent = if (state != TbrState.NONE && basalData.basal > 0.0) (basalData.tempBasalAbsolute / basalData.basal * 100).roundToInt() else null,
            rate = if (basalData.isTempBasalRunning) basalData.tempBasalAbsolute else basalData.basal,
            computedAt = now
        )
    }

    // =========================================================================
    // Update methods
    // =========================================================================

    override fun updateTimeRange(range: TimeRange?) {
        _timeRangeFlow.value = range
    }

    override fun updateBgReadings(data: List<BgDataPoint>) {
        _bgReadingsFlow.value = data.finiteBg("BG readings")
    }

    override fun updateBucketedData(data: List<BgDataPoint>) {
        _bucketedDataFlow.value = data.finiteBg("bucketed BG")
    }

    override fun updatePredictions(data: List<BgDataPoint>) {
        _predictionsFlow.value = data.finiteBg("BG predictions")
    }

    override fun updateBgInfo(data: BgInfoData?) {
        _bgInfoFlow.value = data
    }

    override fun updateIobGraph(data: IobGraphData) {
        // copy(), not a new IobGraphData: the fork's insulinByMinute (the insulin totals row) must come through (2026-11-15)
        _iobGraphFlow.value = data.copy(
            iob = data.iob.finite("IOB"),
            predictions = data.predictions.finite("IOB predictions"),
            insulinByMinute = data.insulinByMinute.finite("insulin by minute")
        )
    }

    override fun updateAbsIobGraph(data: AbsIobGraphData) {
        _absIobGraphFlow.value = AbsIobGraphData(absIob = data.absIob.finite("absolute IOB"))
    }

    override fun updateCobGraph(data: CobGraphData) {
        _cobGraphFlow.value = CobGraphData(
            cob = data.cob.finite("COB"),
            failOverPoints = nonFinite.drop("COB failover", data.failOverPoints, { it.timestamp }, { it.cobValue })
        )
    }

    override fun updateActivityGraph(data: ActivityGraphData) {
        // copy(), not a new ActivityGraphData: maxActivity, carbModel and maxCarbModel scale the activity and carb model
        // curves, which were not drawn while they were dropped here (2026-11-15)
        _activityGraphFlow.value = data.copy(
            activity = data.activity.finite("activity"),
            activityPrediction = data.activityPrediction.finite("activity prediction"),
            maxActivity = data.maxActivity.takeIf { it.isFinite() } ?: 0.0,
            carbModel = data.carbModel.finite("carb model"),
            maxCarbModel = data.maxCarbModel.takeIf { it.isFinite() } ?: 0.0
        )
    }

    override fun updateBgiGraph(data: BgiGraphData) {
        _bgiGraphFlow.value = BgiGraphData(bgi = data.bgi.finite("BGI"), bgiPrediction = data.bgiPrediction.finite("BGI prediction"))
    }

    override fun updateDeviationsGraph(data: DeviationsGraphData) {
        _deviationsGraphFlow.value = DeviationsGraphData(deviations = nonFinite.drop("deviations", data.deviations, { it.timestamp }, { it.value }))
    }

    override fun updateRatioGraph(data: RatioGraphData) {
        _ratioGraphFlow.value = RatioGraphData(ratio = data.ratio.finite("sensitivity ratio"))
    }

    override fun updateDevSlopeGraph(data: DevSlopeGraphData) {
        _devSlopeGraphFlow.value = DevSlopeGraphData(dsMax = data.dsMax.finite("deviation slope max"), dsMin = data.dsMin.finite("deviation slope min"))
    }

    override fun updateVarSensGraph(data: VarSensGraphData) {
        _varSensGraphFlow.value = VarSensGraphData(varSens = data.varSens.finite("variable sensitivity"))
    }

    override fun updateAutoIsfGraph(data: AutoIsfGraphData) {
        _autoIsfGraphFlow.value = data
    }

    override fun updateHeartRateGraph(data: HeartRateGraphData) {
        _heartRateGraphFlow.value = HeartRateGraphData(segments = data.segments.map { it.finite("heart rate") }.filter { it.isNotEmpty() })
    }

    override fun updateStepsGraph(data: StepsGraphData) {
        _stepsGraphFlow.value = StepsGraphData(
            steps = data.steps.finite("steps"),
            steps15 = data.steps15.finite("steps 15 min"),
            steps30 = data.steps30.finite("steps 30 min"),
            steps60 = data.steps60.finite("steps 60 min")
        )
    }

    override fun updateBgParabolaGraph(data: BgParabolaGraphData) {
        _bgParabolaGraphFlow.value = data
    }

    // =========================================================================
    // Category B: Reactive graph builders (treatments, RM, TT, basal)
    // =========================================================================

    /** Compute graph time range from current timeRangeFlow */
    private fun graphTimeRange(): Pair<Long, Long>? {
        val range = timeRangeFlow.value ?: return null
        val toTime = range.endTime // upper bound may include prediction horizon
        // History width is always anchored on toTime so secondary graphs (basal, HR, steps)
        // cover the same 24h of history as the BG graph, not endTime - 24h (which would shift
        // the start forward by the prediction horizon).
        val fromTime = range.toTime - T.hours(Constants.GRAPH_TIME_RANGE_HOURS.toLong()).msecs()
        return fromTime to toTime
    }

    /** Whether the reader has the predictions overlay switched on. */
    private val showPredictions: Boolean
        get() = SeriesType.PREDICTIONS in graphConfigRepository.graphConfigFlow.value.bgOverlays

    /**
     * The right edge of the axis, which is where the series that reach it have to stop.
     *
     * It mirrors `GraphViewModel.derivedTimeRange`, and the predictions overlay is what decides:
     *
     * - **Overlay on**, the axis stretches to the newest prediction point, so [graphEndTime] with
     *   the prediction time from the last loop run gives the same edge.
     * - **Overlay off**, the axis stops at `TimeRange.toTime`. That is *earlier* than the [toTime]
     *   handed in, which is `TimeRange.endTime` - the query window, up to two hours wider. Walking
     *   to the wider one was about four hours of minute steps per rebuild, every one of them
     *   clipped away again before anything was drawn.
     *
     * A history window has no horizon: it draws a fixed past range, and `loop.lastRun` holds a
     * prediction time from *now*. Handing that in would stretch a history graph from its own range
     * all the way to the live horizon - days of minute steps, each one a database read, for a right
     * edge the reader never asked for. `observeDatabase` is what tells the two windows apart.
     */
    private fun graphEndTime(toTime: Long): Long = when {
        !observeDatabase -> toTime
        showPredictions  -> graphEndTime(loop.lastRun?.constraintsProcessed?.latestPredictionsTime, toTime)
        else             -> timeRangeFlow.value?.toTime ?: toTime
    }

    // iOS background (2026-10-18, see BackgroundWorkPause): a graph rebuild waits until the app comes back. The chips
    // (TT, profile, running mode, TBR) still update, they are cheap.
    private var rebuildsPending = false

    private suspend fun rebuildUnlessPaused(rebuild: suspend () -> Unit) {
        if (backgroundWorkPause.paused.value) {
            rebuildsPending = true
            return
        }
        rebuild()
    }

    // StepCut of each loop result already read, by its time (2026-11-18). The reason text of a result does not change,
    // so each one goes through the StepCut patterns once instead of at every rebuild.
    private val stepCutMutex = Mutex()
    private val stepCutCache = HashMap<Long, Double>()
    private var stepCutCacheOldReasons = false

    /**
     * Every loop result's time and StepCut from [from] to [to], oldest first.
     *
     * Reads only the reason texts (2026-11-18). This ran about once a minute and used to decode all 24 hours of loop
     * results in full (about 1,350 rows, 9 MB of JSON, on a client), while the iOS AAPSClient2 held 0.4 to 1 GB and
     * about 10 % CPU (jetsam reports 11-17 Nov 2026).
     */
    private suspend fun stepCutsFor(from: Long, to: Long, oldReasons: Boolean): List<Triple<Long, Double, String>> {
        val reasons = persistenceLayer.getLoopReasons(from, to)
        return stepCutMutex.withLock {
            if (oldReasons != stepCutCacheOldReasons) {
                stepCutCache.clear()
                stepCutCacheOldReasons = oldReasons
            }
            val cuts = reasons.map { row ->
                Triple(row.timestamp, stepCutCache.getOrPut(row.timestamp) { stepCutFrom(row.reason, oldReasons) }, row.reason)
            }
            // Only the range just read is kept, so the cache stays the size of one graph range
            if (stepCutCache.size > reasons.size + 64) {
                val inRange = reasons.mapTo(HashSet()) { it.timestamp }
                stepCutCache.keys.retainAll(inRange)
            }
            cuts
        }
    }

    /** The newest loop result from [STEP_CUT_MATCH_MS] before the SMB to 30 s after it: its StepCut, or 0. */
    private fun stepCutForSmb(results: List<Triple<Long, Double, String>>, smbTime: Long): Double =
        results.lastOrNull { it.first in (smbTime - STEP_CUT_MATCH_MS)..(smbTime + 30_000L) }?.second ?: 0.0

    /** The digit under the SMB arrow: from the nearest result within [FAST_RISE_MATCH_MS], as v3 reads it. */
    private fun fastRiseForSmb(results: List<Triple<Long, Double, String>>, smbTime: Long): String =
        results.minByOrNull { abs(it.first - smbTime) }
            ?.takeIf { abs(it.first - smbTime) < FAST_RISE_MATCH_MS }
            ?.let { fastRiseDigitFrom(it.third) }
            .orEmpty()

    private suspend fun rebuildTreatmentGraph() {
        val (fromTime, toTime) = graphTimeRange() ?: return
        val bolusStep = activePlugin.activePump.pumpDescription.bolusStep

        // Boluses and SMBs
        val boluses = persistenceLayer.getBolusesFromTimeToTime(fromTime, toTime, true)
            .filter { it.type == BS.Type.NORMAL || it.type == BS.Type.SMB }
        // Steps arrow (2026-10-29, per explicit request): each SMB's own loop result, the newest one up to 30 s after it, says
        // in "StepCut=" how much step counts took off it. A client has the master's results, so it shows the same.
        // Older v3 results without the token are read from their reason text, unless that is switched off.
        val oldReasons = preferences.get(BooleanKey.ApsAutoIsfStepCutFromOldReasons)
        val loopResults = if (boluses.none { it.type == BS.Type.SMB }) emptyList()
        else stepCutsFor(fromTime - STEP_CUT_MATCH_MS, toTime, oldReasons)
        val bolusPoints = boluses
            .map { bs ->
                BolusGraphPoint(
                    timestamp = bs.timestamp,
                    amount = bs.amount,
                    bolusType = if (bs.type == BS.Type.SMB) BolusType.SMB else BolusType.NORMAL,
                    isValid = bs.isValid,
                    label = decimalFormatter.toPumpSupportedBolusWithUnits(bs.amount, bolusStep),
                    // A zero bolus is just "0" on the graphs (2026-10-27, per explicit request), not "0.00"
                    number = if (bs.amount == 0.0) "0" else decimalFormatter.toPumpSupportedBolus(bs.amount, bolusStep),
                    stepCut = if (bs.type == BS.Type.SMB) stepCutForSmb(loopResults, bs.timestamp) else 0.0,
                    fastRise = if (bs.type == BS.Type.SMB) fastRiseForSmb(loopResults, bs.timestamp) else "",
                    isFpu = bs.type == BS.Type.NORMAL && isFpuNote(bs.notes)
                )
            }

        // Carbs
        val carbsPoints = persistenceLayer.getCarbsFromTimeToTimeExpanded(fromTime, toTime, true)
            .map { ca ->
                CarbsGraphPoint(
                    timestamp = ca.timestamp,
                    amount = ca.amount,
                    isValid = ca.isValid && ca.amount > 0,
                    label = rh.gs(InterfacesStrings.format_carbs, ca.amount.toInt())
                )
            }

        // Extended boluses
        val extendedBolusPoints = if (!activePlugin.activePump.isFakingTempsByExtendedBoluses) {
            persistenceLayer.getExtendedBolusesStartingFromTimeToTime(fromTime, toTime, true)
                .filter { it.duration != 0L }
                .map { eb ->
                    ExtendedBolusGraphPoint(
                        timestamp = eb.timestamp,
                        amount = eb.amount,
                        rate = eb.rate,
                        duration = eb.duration,
                        label = rh.gs(CoreUiStrings.extended_bolus_data_point_graph, eb.amount, eb.rate)
                    )
                }
        } else emptyList()

        // Therapy events
        val therapyEvents = persistenceLayer.getTherapyEventDataFromToTime(fromTime - T.hours(6).msecs(), toTime)
            .filter { te -> endOf(te.timestamp, te.duration) >= fromTime && te.timestamp <= toTime }
        // Carb split and delayed bolus checks that gave nothing, from their notes (this app's, or a v3 master's on a client)
        val doseCheckTimes = therapyEvents
            .filter { te -> te.type == TE.Type.NOTE && te.timestamp >= fromTime && isEmptyDoseCheck(te.note) }
            .map { it.timestamp }
            .sorted()
        val therapyEventPoints = therapyEvents
            .map { te ->
                val teType = when {
                    te.type == TE.Type.NS_MBG                -> TherapyEventType.MBG
                    te.type == TE.Type.FINGER_STICK_BG_VALUE -> TherapyEventType.FINGER_STICK
                    te.type == TE.Type.ANNOUNCEMENT          -> TherapyEventType.ANNOUNCEMENT
                    te.type == TE.Type.SETTINGS_EXPORT       -> TherapyEventType.SETTINGS_EXPORT
                    te.type == TE.Type.EXERCISE              -> TherapyEventType.EXERCISE
                    te.duration > 0                          -> TherapyEventType.GENERAL_WITH_DURATION
                    else                                     -> TherapyEventType.GENERAL
                }
                TherapyEventGraphPoint(
                    timestamp = te.timestamp,
                    eventType = teType,
                    label = therapyEventLabel(te, translator.translate(te.type), profileUtil, rh),
                    duration = te.duration,
                    glucoseUserUnits = te.glucose?.let { profileUtil.fromMgdlToUnits(profileUtil.convertToMgdl(it, te.glucoseUnit)) },
                    deviceChange = deviceChangeOf(te.type)
                )
            }

        // Calibration pairs — only the finger value is drawn, at its own glucose value
        val calibrationPoints = persistenceLayer.getValidCalibrationEntriesSince(fromTime)
            .filter { it.timestamp <= toTime }
            .map { cal ->
                CalibrationGraphPoint(
                    timestamp = cal.timestamp,
                    fingerstickUserUnits = profileUtil.fromMgdlToUnits(cal.fingerstickMgdl),
                    isValid = cal.isValid,
                    label = profileUtil.fromMgdlToStringWithUnits(cal.fingerstickMgdl)
                )
            }

        // Extended boluses are drawn at their amount, the rate is only in the label
        _treatmentGraphFlow.value = TreatmentGraphData(
            boluses = nonFinite.drop("boluses", bolusPoints, { it.timestamp }, { it.amount }),
            carbs = nonFinite.drop("carbs", carbsPoints, { it.timestamp }, { it.amount }),
            extendedBoluses = nonFinite.drop("extended boluses", extendedBolusPoints, { it.timestamp }, { it.amount }),
            therapyEvents = nonFinite.drop("therapy event glucose", therapyEventPoints, { it.timestamp }, { it.glucoseUserUnits }),
            calibrations = nonFinite.drop("calibrations", calibrationPoints, { it.timestamp }, { it.fingerstickUserUnits }),
            doseCheckTimes = doseCheckTimes,
            stepCutOnly = stepCutOnlyPoints(persistenceLayer.getLoopReasons(fromTime, toTime).map { it.timestamp to it.reason })
        )
    }

    private suspend fun rebuildEpsGraph() {
        val (fromTime, toTime) = graphTimeRange() ?: return
        _epsGraphFlow.value = persistenceLayer.getEffectiveProfileSwitchesFromTimeToTime(fromTime, toTime, true)
            .map { eps ->
                val hours = T.msecs(eps.originalTimeshift).hours()
                val label = when {
                    eps.originalPercentage != 100 && eps.originalTimeshift != 0L ->
                        rh.gs(InterfacesStrings.values_with_comma, rh.gs(CoreUiStrings.units_format_percent, eps.originalPercentage), rh.gs(UiStrings.agp_hours, hours))

                    eps.originalPercentage != 100                                -> rh.gs(CoreUiStrings.units_format_percent, eps.originalPercentage)
                    eps.originalTimeshift != 0L                                  -> rh.gs(UiStrings.agp_hours, hours)
                    else                                                         -> ""
                }
                EpsGraphPoint(
                    timestamp = eps.timestamp,
                    originalPercentage = eps.originalPercentage,
                    originalTimeshift = eps.originalTimeshift,
                    profileName = eps.originalCustomizedName,
                    label = label
                )
            }
    }

    private suspend fun rebuildRunningModeGraph(): Unit = runningModeRebuildMutex.withLock {
        val (fromTime, toTime) = graphTimeRange() ?: return
        val endTime = graphEndTime(toTime)

        val rmRecords = persistenceLayer.getRunningModesFromTimeToTime(fromTime, endTime, true)

        // Every moment the effective mode can change: the start of the window, each record, and the
        // planned end of each temporary record. Nothing is written when a temporary mode runs out - that
        // moment exists only as timestamp + duration - so without those boundaries a finished suspend
        // stayed on the belt until the next record arrived.
        val boundaries = buildList {
            add(fromTime)
            for (rm in rmRecords) {
                if (rm.timestamp in fromTime..endTime) add(rm.timestamp)
                if (rm.isTemporary()) {
                    val expiry = rm.timestamp + rm.duration
                    if (expiry in fromTime..endTime) add(expiry)
                }
            }
        }.distinct().sorted()

        // Ask the resolver the rest of the app uses instead of flattening the records here. A running
        // mode is two layers - a permanent mode with an optional temporary one over it, newest wins -
        // and that rule lives in getRunningModeActiveAt. Sampling it keeps the belt from disagreeing
        // with what the loop thinks it is doing, and brings back the permanent mode by itself once a
        // temporary one has run out.
        val samples = boundaries.map { it to persistenceLayer.getRunningModeActiveAt(it).mode }

        _runningModeGraphFlow.value = RunningModeGraphData(segments = mergeRunningModeSegments(samples, endTime))
    }

    private suspend fun rebuildTargetLine(): Unit = targetLineRebuildMutex.withLock {
        val (fromTime, toTime) = graphTimeRange() ?: return
        val profile = profileFunction.getProfile() ?: return
        val endTime = graphEndTime(toTime)

        // One read of the temporary targets for the whole range instead of one database query every
        // 5 minutes. The rebuild runs on every new range and every loop run, so it showed up as steady
        // database load. All running at the start, not only the last started one, so overlapping targets
        // give the same line as the per-time query.
        val temporaryTargets = (persistenceLayer.getTemporaryTargetsActiveAt(fromTime) +
            persistenceLayer.getTemporaryTargetDataFromTime(fromTime, true)).distinctBy { it.id }

        // The same step line the watch gets (DataHandlerMobile.sendTreatments)
        val targets = buildTargetLine(fromTime, endTime, temporaryTargets, profile::targetMiddleMgdl) { profileUtil.fromMgdlToUnits(it) }

        _targetLineFlow.value = TargetLineData(targets.finite("target line"))
    }

    private suspend fun rebuildBasalGraph(reason: String) {
        val started = TimeSource.Monotonic.markNow()
        val (fromTime, toTime) = graphTimeRange() ?: return
        val endTime = graphEndTime(toTime)
        val profileBasal = mutableListOf<GraphDataPoint>()
        val actualBasal = mutableListOf<GraphDataPoint>()
        var lastProfileBasal = -1.0
        var lastActualBasal = -1.0
        var maxBasal = 0.0

        // One query instead of one per minute. `profileFunction.getProfile(time)` caches on a
        // second-granularity key and clears the whole cache at 30,000 entries, and a miss is a
        // `getEffectiveProfileSwitchActiveAt` database read - so a cold cache used to mean about
        // 1,500 round trips for a single rebuild. The profile can only change where an effective
        // profile switch starts, so it is fetched there and reused in between; the per-minute
        // resolution of the basal values themselves is unchanged.
        val boundaries = profileBoundariesIn(
            persistenceLayer.getEffectiveProfileSwitchesFromTimeToTime(fromTime, endTime, true),
            fromTime
        )
        var nextBoundary = 0
        var profile = profileFunction.getProfile(fromTime)
        // The same for the temporary basals: one read for the whole range instead of one query per
        // minute, about 1,500 for a 24 hour graph. The IOB calculator's basal cache is cleared on every
        // BG reload, so the per-minute calls almost always went to the database, several times per BG.
        val temporaryBasals = processedTbrEbData.getTempBasalsIncludingConvertedExtended(fromTime, roundUpToMinute(endTime))

        var time = fromTime
        while (time < endTime) {
            while (nextBoundary < boundaries.size && boundaries[nextBoundary] <= time) {
                profile = profileFunction.getProfile(time)
                nextBoundary++
            }
            if (profile == null) {
                time += 60 * 1000L
                continue
            }
            // The full minute getBasalData used to look the values up at
            val minute = roundUpToMinute(time)
            val profileBasalValue = profile.getBasal(minute)
            val actualBasalValue = temporaryBasals.at(minute)?.convertedToAbsolute(minute, profile) ?: profileBasalValue

            if (profileBasalValue != lastProfileBasal) {
                profileBasal.add(GraphDataPoint(time, profileBasalValue))
                lastProfileBasal = profileBasalValue
            }
            if (actualBasalValue != lastActualBasal) {
                actualBasal.add(GraphDataPoint(time, actualBasalValue))
                lastActualBasal = actualBasalValue
            }
            maxBasal = max(maxBasal, max(profileBasalValue, actualBasalValue))

            time += 60 * 1000L
        }

        // Final points
        if (lastProfileBasal >= 0.0) profileBasal.add(GraphDataPoint(endTime, lastProfileBasal))
        if (lastActualBasal >= 0.0) actualBasal.add(GraphDataPoint(endTime, lastActualBasal))

        val finiteProfileBasal = profileBasal.finite("profile basal")
        val finiteActualBasal = actualBasal.finite("actual basal")
        // max() passes a NaN on, so a single bad rate would have made maxBasal NaN as well. Every rate
        // is in one of the two lists (a point is added at each change), so this is the same maximum.
        val finiteMaxBasal = if (maxBasal.isFinite()) maxBasal else (finiteProfileBasal + finiteActualBasal).maxOfOrNull { it.value }?.coerceAtLeast(0.0) ?: 0.0
        val factorTemps = factorTempColumns(fromTime, endTime)
        _basalGraphFlow.value = BasalGraphData(
            profileBasal = finiteProfileBasal,
            actualBasal = finiteActualBasal,
            maxBasal = finiteMaxBasal,
            acceTemp = factorTemps.acce,
            bgTemp = factorTemps.bg,
            ppTemp = factorTemps.pp,
            duraTemp = factorTemps.dura,
            // The fixed top of the basal columns on both graphs: the max basal setting (2026-11-19, per explicit request)
            scaleTop = preferences.get(DoubleKey.ApsMaxBasal).takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        )

        // Everything needed to see a short line for what it is, without a second run. The last
        // point of each series is the end the user actually sees, so comparing it against `now`
        // says how far short the line stopped, and comparing `rangeEnd` against `predictions`
        // says which of the two put it there. `GraphViewModel` logs the axis end under the same
        // tag, and the two lines together are the whole story.
        aapsLogger.debug(LTag.UI) {
            "Basal graph rebuilt: reason=$reason duration=${started.elapsedNow()} from=${dateUtil.dateAndTimeAndSecondsString(fromTime)} " +
                "rangeEnd=${dateUtil.dateAndTimeAndSecondsString(toTime)} " +
                "predictions=${loop.lastRun?.constraintsProcessed?.latestPredictionsTime?.let { dateUtil.dateAndTimeAndSecondsString(it) } ?: "none"} " +
                "drawnTo=${dateUtil.dateAndTimeAndSecondsString(endTime)} " +
                "now=${dateUtil.dateAndTimeAndSecondsString(dateUtil.now())} " +
                "profile=${profileBasal.size} points ending ${profileBasal.lastOrNull()?.let { dateUtil.dateAndTimeAndSecondsString(it.timestamp) } ?: "nowhere"}, " +
                "actual=${actualBasal.size} points ending ${actualBasal.lastOrNull()?.let { dateUtil.dateAndTimeAndSecondsString(it.timestamp) } ?: "nowhere"}"
        }
    }

    /**
     * One 5-minute column per AutoISF row, drawn on top of the normal temp basal.
     * A row with no temp, or with no factor more than 0.01 from 1.0, keeps the normal colour.
     */
    private suspend fun factorTempColumns(fromTime: Long, endTime: Long): FactorTemps {
        val acce = mutableListOf<GraphDataPoint>()
        val bg = mutableListOf<GraphDataPoint>()
        val pp = mutableListOf<GraphDataPoint>()
        val dura = mutableListOf<GraphDataPoint>()
        val rows = persistenceLayer.getAutoIsfValuesFromTimeToTime(fromTime, endTime).sortedBy { it.timestamp }
        val columnMs = 5L * 60L * 1000L
        for (row in rows) {
            val profile = profileFunction.getProfile(row.timestamp) ?: continue
            val basalData = iobCobCalculator.getBasalData(profile, row.timestamp)
            if (!basalData.isTempBasalRunning) continue
            val rate = basalData.tempBasalAbsolute
            if (rate <= 0.0) continue
            val target = when (dominantIsf(row.acceIsf, row.bgIsf, row.ppIsf, row.duraIsf)) {
                DominantIsf.ACCE -> acce
                DominantIsf.BG   -> bg
                DominantIsf.PP   -> pp
                DominantIsf.DURA -> dura
                DominantIsf.NONE -> continue
            }
            val end = row.timestamp + columnMs
            val last = target.lastOrNull()
            if (last == null || last.timestamp < row.timestamp) target.add(GraphDataPoint(row.timestamp, 0.0))
            target.add(GraphDataPoint(row.timestamp + 1L, rate))
            target.add(GraphDataPoint(end - 1L, rate))
            target.add(GraphDataPoint(end, 0.0))
        }
        return FactorTemps(acce, bg, pp, dura)
    }

    private data class FactorTemps(
        val acce: List<GraphDataPoint>,
        val bg: List<GraphDataPoint>,
        val pp: List<GraphDataPoint>,
        val dura: List<GraphDataPoint>
    )

    // =========================================================================
    // NSClient status rebuild
    // =========================================================================

    private fun rebuildNsClientStatus() {
        val now = dateUtil.now()
        val pumpItem = processedDeviceStatusData.pumpData?.let { pumpData ->
            val level = when {
                pumpData.clock + URGENT_CLOCK_MINUTES * 60 * 1000L < now                          -> AapsClientLevel.URGENT
                pumpData.reservoir.let { it != null && it < URGENT_RESERVOIR }                  -> AapsClientLevel.URGENT
                pumpData.isPercent && pumpData.percent < URGENT_BATTERY_PERCENT                   -> AapsClientLevel.URGENT
                !pumpData.isPercent && pumpData.voltage > 0 && pumpData.voltage < URGENT_BATTERY_VOLTAGE -> AapsClientLevel.URGENT
                pumpData.clock + WARN_CLOCK_MINUTES * 60 * 1000L < now                            -> AapsClientLevel.WARN
                pumpData.reservoir.let { it != null && it < WARN_RESERVOIR }                    -> AapsClientLevel.WARN
                pumpData.isPercent && pumpData.percent < WARN_BATTERY_PERCENT                     -> AapsClientLevel.WARN
                !pumpData.isPercent && pumpData.voltage > 0 && pumpData.voltage < WARN_BATTERY_VOLTAGE -> AapsClientLevel.WARN
                else                                                                              -> AapsClientLevel.INFO
            }
            // Format: "75% 3 min ago" (running mode excluded — already shown in RunningMode chip)
            val battery = when {
                pumpData.isPercent      -> rh.gs(CoreUiStrings.units_format_percent, pumpData.percent)
                pumpData.voltage > 0    -> Round.roundTo(pumpData.voltage, 0.001).toString()
                else                    -> null
            }
            val age = dateUtil.minAgo(rh, pumpData.clock)
            val value = battery?.let { rh.gs(CoreUiStrings.value_with_unit, it, age) } ?: age
            val dialogText = buildString {
                pumpData.extended?.let {
                    append(it.trim())
                }
            }
            AapsClientStatusItem(
                label = rh.gs(CoreUiStrings.pump),
                value = value,
                level = level,
                dialogTitle = rh.gs(CoreUiStrings.pump),
                dialogText = dialogText
            )
        }

        val openApsItem = if (processedDeviceStatusData.openAPSData.clockSuggested != 0L) {
            val clockSuggested = processedDeviceStatusData.openAPSData.clockSuggested
            val level = when {
                clockSuggested + T.mins(preferences.get(IntKey.NsClientUrgentAlarmStaleData).toLong()).msecs() < now -> AapsClientLevel.URGENT
                clockSuggested + T.mins(preferences.get(IntKey.NsClientAlarmStaleData).toLong()).msecs() < now       -> AapsClientLevel.WARN
                else                                                                                                 -> AapsClientLevel.INFO
            }
            val value = dateUtil.minAgo(rh, clockSuggested)
            val clockEnacted = processedDeviceStatusData.openAPSData.clockEnacted
            val enacted = processedDeviceStatusData.openAPSData.enacted
            // Both the enacted and the suggested run, as the 3426 client shows them, so what was suggested after the
            // last enact is not hidden when the two are a cycle apart.
            // "Suggested" has no translated string yet, so it stays the English word it always was.
            val enactedLine = enacted?.let {
                rh.gs(InterfacesStrings.confirmation_line, rh.gs(CoreUiStrings.enacted), rh.gs(CoreUiStrings.value_with_unit, dateUtil.minAgo(rh, clockEnacted), it.reason))
            }
            val suggestedLine = processedDeviceStatusData.openAPSData.suggested?.let {
                rh.gs(InterfacesStrings.confirmation_line, "Suggested", rh.gs(CoreUiStrings.value_with_unit, dateUtil.minAgo(rh, clockSuggested), it.reason))
            }
            val dialogText = listOfNotNull(enactedLine, suggestedLine).joinToString("\n\n")
            AapsClientStatusItem(
                label = rh.gs(CoreUiStrings.openaps_short),
                value = value,
                level = level,
                dialogTitle = rh.gs(CoreUiStrings.openaps),
                dialogText = dialogText
            )
        } else null

        val autoIsfItem = autoIsfStatusItem(now, processedDeviceStatusData.getAPSResult()?.scriptDebug)

        // Only the phones that still report: a phone switched off kept its last battery level (#5547)
        val uploaders = processedDeviceStatusData.activeUploaders
        val uploaderItem = if (uploaders.isNotEmpty()) {
            var minBattery = 100
            var isCharging = false
            for ((_, uploader) in uploaders) {
                if (uploader.battery <= minBattery) {
                    minBattery = uploader.battery
                    isCharging = uploader.isCharging == true
                }
            }
            // Match original format: "ᴪ 93%" or "93%"
            val minBatteryText = rh.gs(CoreUiStrings.units_format_percent, minBattery)
            val value = if (isCharging) rh.gs(CoreUiStrings.value_with_unit, "⚡", minBatteryText) else minBatteryText
            val dialogText = uploaders.entries.joinToString("\n") { (device, uploader) ->
                val line = rh.gs(InterfacesStrings.confirmation_line, device, rh.gs(CoreUiStrings.units_format_percent, uploader.battery))
                if (uploader.isCharging == true) rh.gs(CoreUiStrings.value_with_unit, line, "⚡") else line
            }
            AapsClientStatusItem(
                label = rh.gs(CoreUiStrings.uploader_short),
                value = value,
                level = AapsClientLevel.INFO,
                dialogTitle = rh.gs(CoreUiStrings.uploader),
                dialogText = dialogText
            )
        } else null

        _nsClientStatusFlow.value = AapsClientStatusData(
            pump = pumpItem, openAps = openApsItem, autoIsf = autoIsfItem, uploader = uploaderItem,
            autoIsfLists = autoIsfListsFor(processedDeviceStatusData.getAPSResult()?.algorithm)
        )
    }

    /**
     * The client card's four items for a master, from this phone's own data rather than from
     * [processedDeviceStatusData], which a master never fills.
     */
    private suspend fun rebuildMasterStatus() {
        val now = dateUtil.now()
        val pump = activePlugin.activePump
        val pumpClock = pump.lastDataTime.value
        val pumpItem = AapsClientStatusItem(
            label = rh.gs(CoreUiStrings.pump),
            value = dateUtil.minAgo(rh, pumpClock),
            level = when {
                pumpClock + URGENT_CLOCK_MINUTES * 60 * 1000L < now -> AapsClientLevel.URGENT
                pumpClock + WARN_CLOCK_MINUTES * 60 * 1000L < now   -> AapsClientLevel.WARN
                else                                                -> AapsClientLevel.INFO
            },
            dialogTitle = rh.gs(CoreUiStrings.pump),
            dialogText = pumpStatusProvider.shortStatus(false)
        )

        val openApsItem = loop.lastRun?.let { run ->
            val level = when {
                run.lastAPSRun + T.mins(preferences.get(IntKey.NsClientUrgentAlarmStaleData).toLong()).msecs() < now -> AapsClientLevel.URGENT
                run.lastAPSRun + T.mins(preferences.get(IntKey.NsClientAlarmStaleData).toLong()).msecs() < now       -> AapsClientLevel.WARN
                else                                                                                                 -> AapsClientLevel.INFO
            }
            val dialogText = buildString {
                val enacted = listOfNotNull(run.tbrSetByPump, run.smbSetByPump).filter { it.success && it.enacted }
                if (enacted.isNotEmpty()) {
                    append("Enacted: ${dateUtil.minAgo(rh, maxOf(run.lastTBREnact, run.lastSMBEnact))} ")
                    append(enacted.joinToString(" ") { it.comment })
                }
                run.request?.let {
                    if (isNotEmpty()) append("\n\n")
                    append("Suggested: ${dateUtil.minAgo(rh, run.lastAPSRun)} ${it.reason}")
                }
            }
            AapsClientStatusItem(
                label = rh.gs(CoreUiStrings.openaps_short),
                value = dateUtil.minAgo(rh, run.lastAPSRun),
                level = level,
                dialogTitle = rh.gs(CoreUiStrings.openaps),
                dialogText = dialogText
            )
        }

        val autoIsfItem = autoIsfStatusItem(now, activePlugin.activeAPS?.lastAPSResult?.scriptDebug)

        val uploaderItem = AapsClientStatusItem(
            label = rh.gs(CoreUiStrings.uploader_short),
            value = buildString {
                if (receiverStatusStore.isCharging) append("⚡")
                append("${receiverStatusStore.batteryLevel}%")
            },
            level = AapsClientLevel.INFO,
            dialogTitle = rh.gs(CoreUiStrings.uploader),
            dialogText = "${receiverStatusStore.batteryLevel}%"
        )

        _nsClientStatusFlow.value = AapsClientStatusData(
            pump = pumpItem, openAps = openApsItem, autoIsf = autoIsfItem, uploader = uploaderItem,
            autoIsfLists = autoIsfListsFor(activePlugin.activeAPS?.algorithm)
        )
    }

    /** AutoISF run of the master, read from the same values the graph's top strip uses. */
    private fun autoIsfStatusItem(now: Long, scriptDebug: List<String>?): AapsClientStatusItem? =
        _autoIsfGraphFlow.value.let { isf ->
            val last = isf.finalIsf.lastOrNull() ?: return@let null
            val age = now - last.timestamp
            val level = when {
                age > T.mins(preferences.get(IntKey.NsClientUrgentAlarmStaleData).toLong()).msecs() -> AapsClientLevel.URGENT
                age > T.mins(preferences.get(IntKey.NsClientAlarmStaleData).toLong()).msecs()       -> AapsClientLevel.WARN
                else                                                                                -> AapsClientLevel.INFO
            }
            val ratio = kotlin.math.round(last.value * 100.0) / 100.0
            val details = listOfNotNull(isf.statusIsf, isf.statusRatio, isf.statusTarget, isf.statusSteps)
            AapsClientStatusItem(
                label = "AISF",
                // The age is in the colour and in the detail. A longer value pushed the chip onto a second row of the bar.
                value = "$ratio",
                level = level,
                dialogTitle = "AutoISF",
                dialogText = buildString {
                    append((listOf(dateUtil.minAgo(rh, last.timestamp)) + details).joinToString("\n"))
                    // The master's script debug, which the 3426 client shows in its own dialog.
                    val debug = scriptDebug
                    if (!debug.isNullOrEmpty()) {
                        append("\n\n")
                        append(debug.joinToString("\n"))
                    }
                }
            )
        }

    private suspend fun rebuildHeartRateGraph() {
        val (fromTime, toTime) = graphTimeRange() ?: return
        val heartRates = persistenceLayer.getHeartRatesFromTimeToTime(fromTime, toTime).filter { it.isValid }
        updateHeartRateGraph(HeartRateGraphData(heartRateSegments(heartRates)))
    }

    private suspend fun rebuildStepsGraph() {
        val (fromTime, toTime) = graphTimeRange() ?: return
        val records = persistenceLayer.getStepsCountFromTimeToTime(fromTime, toTime)
            .filter { it.isValid }
            // A client graphs the master's steps only (2026-10-30): its own watch rows would be mixed in otherwise
            .filter { !config.AAPSCLIENT || it.device.startsWith("openaps://") }
            // The watch stores each sample once per duration (5 to 180 min) with the same timestamp, and only the
            // longer rows carry S15, S30 and S60 (the 5 min row has them as 0): keep the longest row of each sample
            .groupBy { it.timestamp to it.device }.map { (_, samples) -> samples.maxBy { it.duration } }
            // S15 as the last 15 minutes: a row from Live carries S10 and S15 as five-minute bins, a watch row as totals
            .map { sc ->
                val steps15 = if (sc.device.startsWith("openaps://")) sc.steps5min + sc.steps10min + sc.steps15min else sc.steps15min
                StepsRow(sc.timestamp, sc.steps5min, steps15, sc.steps30min, sc.steps60min)
            }
        // Without step rows (a client stores the master's step lines as rows only while it receives them), the graph is
        // built from the master's loop results: each reason carries the step line (2026-10-18).
        val rows = records.ifEmpty {
            // Only the reason texts are read (2026-11-18), not whole results: see stepCutsFor
            persistenceLayer.getLoopReasons(fromTime, toTime).mapNotNull { result ->
                val buckets = LiveSteps.buckets(result.reason)
                if (!LiveSteps.hasDosingBuckets(buckets)) null
                // The reason text carries bins, so S15 = S5 + S10 + S15
                else StepsRow(
                    result.timestamp, buckets.getValue(5), buckets.getValue(5) + (buckets[10] ?: 0) + buckets.getValue(15),
                    buckets.getValue(30), buckets.getValue(60)
                )
            }.sortedBy { it.timestamp }
        }
        updateStepsGraph(StepsGraphData(
            steps = rows.map { GraphDataPoint(timestamp = it.timestamp, value = it.steps5.toDouble()) },
            steps15 = rows.map { GraphDataPoint(timestamp = it.timestamp, value = it.steps15.toDouble()) },
            steps30 = rows.map { GraphDataPoint(timestamp = it.timestamp, value = it.steps30.toDouble()) },
            steps60 = rows.map { GraphDataPoint(timestamp = it.timestamp, value = it.steps60.toDouble()) }
        ))
    }

    override fun reset() {
        _timeRangeFlow.value = null
        _bgReadingsFlow.value = emptyList()
        _bucketedDataFlow.value = emptyList()
        _predictionsFlow.value = emptyList()
        _bgInfoFlow.value = null
        _tempTargetFlow.value = null
        _profileFlow.value = null
        // _runningModeFlow intentionally not nulled here: updateRunningModeFromDatabase() decides it.
        // On the master it is never null (DEFAULT_MODE fallback for an empty table); on a client null
        // means "not known", and only the database read may say that.
        _tbrFlow.value = null
        // Secondary graph flows
        _iobGraphFlow.value = IobGraphData(emptyList(), emptyList())
        _absIobGraphFlow.value = AbsIobGraphData(emptyList())
        _cobGraphFlow.value = CobGraphData(emptyList(), emptyList())
        _activityGraphFlow.value = ActivityGraphData(emptyList(), emptyList())
        _bgiGraphFlow.value = BgiGraphData(emptyList(), emptyList())
        _deviationsGraphFlow.value = DeviationsGraphData(emptyList())
        _ratioGraphFlow.value = RatioGraphData(emptyList())
        _devSlopeGraphFlow.value = DevSlopeGraphData(emptyList(), emptyList())
        _varSensGraphFlow.value = VarSensGraphData(emptyList())
        _autoIsfGraphFlow.value = AutoIsfGraphData()
        _heartRateGraphFlow.value = HeartRateGraphData(emptyList())
        _stepsGraphFlow.value = StepsGraphData(emptyList())
        _bgParabolaGraphFlow.value = BgParabolaGraphData(emptyList(), emptyList())
        _treatmentGraphFlow.value = TreatmentGraphData(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        _epsGraphFlow.value = emptyList()
        _basalGraphFlow.value = BasalGraphData(emptyList(), emptyList(), 0.0)
        _targetLineFlow.value = TargetLineData(emptyList())
        _runningModeGraphFlow.value = RunningModeGraphData(emptyList())
        _nsClientStatusFlow.value = AapsClientStatusData()
        _calcProgressFlow.value = 100
    }
}

/** Rounds [time] up to the next full minute, as `AutosensDataStore.roundUpTime` does for the IOB caches. */
internal fun roundUpToMinute(time: Long): Long = if (time % 60_000L == 0L) time else (time / 60_000L + 1) * 60_000L

/** The longest time without heart rate readings that the line is still drawn across. */
internal val HEART_RATE_MAX_GAP = T.mins(5).msecs()

/**
 * The heart rate [readings] as stretches of a line. Each reading is plotted at its start, because
 * `HR.timestamp` is the end of the time it was measured over (as the legacy `HeartRateDataPoint`).
 * A new stretch starts when a reading starts more than [HEART_RATE_MAX_GAP] after the end of the one
 * before it: the device was off or not worn, and a line across that time would show values nobody
 * measured. A shorter hole, such as a minute the AAPS watch app could not measure, does not break it.
 *
 * The gap is measured with the duration of each reading, because the sources send at different rates:
 * the AAPS watch app once a minute, Garmin as often as its watch face asks.
 *
 * Each stretch ends with the end of its last reading, at the same value. So the line reaches as far as
 * the readings go, and a lone reading is drawn too, as a short flat line.
 */
internal fun heartRateSegments(readings: List<HR>): List<List<GraphDataPoint>> {
    val segments = mutableListOf<List<GraphDataPoint>>()
    var segment = mutableListOf<GraphDataPoint>()
    var previous: HR? = null
    for (hr in readings.sortedBy { it.timestamp }) {
        val start = hr.timestamp - hr.duration
        previous?.let { last ->
            if (start > last.timestamp + HEART_RATE_MAX_GAP) {
                segments += segment + GraphDataPoint(last.timestamp, last.beatsPerMinute)
                segment = mutableListOf()
            }
        }
        segment += GraphDataPoint(start, hr.beatsPerMinute)
        previous = hr
    }
    previous?.let { last -> segments += segment + GraphDataPoint(last.timestamp, last.beatsPerMinute) }
    return segments
}

/**
 * The times inside a graph window where the effective profile can change.
 *
 * Kept apart from `rebuildBasalGraph` because it is the part with a decision in it, and the rebuild
 * itself needs six collaborators before it can be run at all. Two rules, and both matter:
 *
 * - A switch **at or before** [fromTime] is not a boundary. It is the profile the window opens with,
 *   already fetched before the loop starts, so re-fetching at it would be a wasted query - and one
 *   that lands on the wrong minute, because the loop steps in whole minutes and a switch does not.
 * - The result is **sorted ascending**, because the caller walks it with a single moving index. Out
 *   of order, a later boundary would be consumed early and the profile would be read at the wrong
 *   time for the rest of the window. `getEffectiveProfileSwitchesFromTimeToTime` is asked for
 *   ascending order, but sorting here means this does not depend on that.
 */
internal fun profileBoundariesIn(switches: List<EPS>, fromTime: Long): List<Long> =
    switches.map { it.timestamp }.filter { it > fromTime }.sorted()

/**
 * How far right to draw a series that is meant to reach the edge of the axis, **while the
 * predictions overlay is on**. With it off the axis stops at `TimeRange.toTime` and the caller uses
 * that instead - see the member `graphEndTime`, which picks between the two.
 *
 * `graphTimeRange` ends at `TimeRange.endTime`, and that is not always the right edge of the chart.
 * The axis is `max(newest BG / bucketed / prediction point, endTime)` (see
 * `GraphViewModel.derivedTimeRange`), and `endTime` can still be the shorter of the two: it is only
 * as new as the last run of `PostCalculationRunner`, which is the phase that owns it. Until that
 * phase has run once - a fresh start, or a restore that reset the cache - the range holds `toTime`
 * alone while a prediction from an earlier loop run already reaches further.
 *
 * It used to be short in two more ways, both fixed in `:workflow` rather than worked around here:
 * the horizon was clamped to two hours while the predictions were not, and `PrepareGraphDataRunner`
 * collapsed `endTime` back to `toTime` on every pass - which also cut the future IOB and activity
 * short, because those are built in that pass. See `app.aaps.workflow.keptEndTime`.
 *
 * A series that stops at `endTime` then ends before the axis does. On the basal graph that reads as
 * the line simply stopping short of "now", because basal is the one series a reader expects to be
 * continuous all the way to the right. The running mode band and the target line were each already
 * extending to the latest prediction with their own copy of this line; this is the same rule in one
 * place, so the three cannot drift apart again.
 *
 * [latestPredictionsTime] is null when no loop run is on record, which is not the same as zero: it
 * means "no horizon known", and then the range's own end is all there is.
 */
internal fun graphEndTime(latestPredictionsTime: Long?, toTime: Long): Long =
    max(latestPredictionsTime ?: 0L, toTime)

/**
 * Turns running mode samples into bands for the treatment belt.
 *
 * Each sample holds from its own time until the next one, and the last runs to [endTime]; neighbours
 * with the same mode become one band. Kept separate from the database work above so the rule can be
 * tested on its own.
 *
 * @param samples mode at each boundary, in ascending time order
 * @param endTime right edge of the graph - where the last band stops
 */
internal fun mergeRunningModeSegments(samples: List<Pair<Long, RM.Mode>>, endTime: Long): List<RunningModeSegment> {
    val segments = mutableListOf<RunningModeSegment>()
    for ((index, sample) in samples.withIndex()) {
        val (start, mode) = sample
        val end = samples.getOrNull(index + 1)?.first ?: endTime
        if (end <= start) continue
        val last = segments.lastOrNull()
        if (last != null && last.mode == mode) segments[segments.lastIndex] = last.copy(endTime = end)
        else segments.add(RunningModeSegment(mode, start, end))
    }
    return segments
}

/** One step sample for the Steps graph: S5, S15, S30 and S60 at [timestamp]. */
private data class StepsRow(val timestamp: Long, val steps5: Int, val steps15: Int, val steps30: Int, val steps60: Int)
