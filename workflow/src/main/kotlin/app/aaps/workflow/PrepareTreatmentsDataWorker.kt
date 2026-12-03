package app.aaps.workflow

import android.content.Context
import android.os.PowerManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.aaps.core.data.model.AIV
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SC
import app.aaps.core.data.model.TE
import app.aaps.core.data.time.T
import app.aaps.core.graph.data.BolusDataPoint
import app.aaps.core.graph.data.CarbsDataPoint
import app.aaps.core.graph.data.DataPointWithLabelInterface
import app.aaps.core.graph.data.EffectiveProfileSwitchDataPoint
import app.aaps.core.graph.data.ExtendedBolusDataPoint
import app.aaps.core.graph.data.HeartRateDataPoint
import app.aaps.core.graph.data.LineGraphSeries
import app.aaps.core.graph.data.PointsWithLabelGraphSeries
import app.aaps.core.graph.data.ScaledDataPoint
import app.aaps.core.interfaces.graph.SeriesData
import app.aaps.core.graph.data.StepsDataPoint
import app.aaps.core.graph.data.TherapyEventDataPoint
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.overview.OverviewData
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventIobCalculationProgress
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.interfaces.workflow.CalculationWorkflow
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.utils.CodedAutomationNames
import app.aaps.core.objects.utils.StepCountSource
import app.aaps.core.objects.workflow.LoggingWorker
import app.aaps.core.utils.receivers.DataWorkerStorage
import kotlinx.coroutines.Dispatchers
import javax.inject.Inject

private val OLD_HIGH_STEPS_REGEX = Regex("""microBolus \* 0\.7 extra; microBolus = (-?[0-9.]+)""")
private val OLD_LOW_STEPS_REGEX = Regex("""microBolus \* 0\.75 low-steps fast-rise extra cut \([^)]*\); microBolus = (-?[0-9.]+)""")
private val OLD_SHOWER_REGEX = Regex("""fast rise 0\.71[46] shower = (-?[0-9.]+)""")
private val OLD_CAPS_TAPERED_REGEX = Regex("""fast-rise caps tapered after UamBst \([^,]*, x([0-9.]+)""")
private val OLD_CAP30_WALKING_REGEX =
    Regex("""30min SMB cap: ([0-9.]+) -> ([0-9.]+) \(last30min ([0-9.]+)U(?: \+ ([0-9.]+)U bolus)? of ([0-9.]+)U cap[^)]*, walking\)""")

/**
 * Steps arrow fallback (2026-10-30, per explicit request, same as v4's OverviewDataCacheImpl) for reasons from before
 * "StepCut=" (masters before aisf321UK_1216): the direct step cuts that the reason text already names. High steps x0.7 and
 * little walking x0.75 print the SMB after the cut; the shower caps print the change only when their IOB cap also applied;
 * the walking 30 min cap prints its numbers. The Twilight cap and the indirect effects (activity ratio, dura walking half,
 * Tier 3 walking half) were never written, so they are missing. A recent boost that skipped the fast-rise caps gave the
 * first three back (all of it, or the taper's share).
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

class PrepareTreatmentsDataWorker(
    context: Context,
    params: WorkerParameters
) : LoggingWorker(context, params, Dispatchers.Default) {

    @Inject lateinit var dataWorkerStorage: DataWorkerStorage
    @Inject lateinit var profileUtil: ProfileUtil
    @Inject lateinit var rh: ResourceHelper
    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var profileFunction: ProfileFunction
    @Inject lateinit var translator: Translator
    @Inject lateinit var activePlugin: ActivePlugin
    @Inject lateinit var persistenceLayer: PersistenceLayer
    @Inject lateinit var decimalFormatter: DecimalFormatter
    @Inject lateinit var preferences: Preferences
    @Inject lateinit var config: Config
    @Inject lateinit var liveOverviewData: OverviewData
    @Inject lateinit var stepCountSource: StepCountSource

    class PrepareTreatmentsData(
        val iobCobCalculator: IobCobCalculator, // cannot be injected : HistoryBrowser uses different instance
        val overviewData: OverviewData
    )

    companion object {

        /** The largest shown insulin-total column reaches this share of full height (2026-11-20). */
        private const val INSULIN_COLUMN_TOP_SHARE = 0.95

        // Routine periodic export-status "success" note tags, hidden from graph4 -- see this file's own
        // forEach comment above for why. Matches AutoIsfHistoryExporter.addExportCarePortalNote()'s exact
        // literal tag strings (that function's own require() enumerates the full set this is a subset of).
        private val EXPORT_STATUS_NOTES_HIDDEN_ON_GRAPH4 = setOf("ACEs", "AVLs", "AVCs")

        // A delayed bolus check note: "Db10 wait", "Db20 covered", "Db80 end: ...". Db0 is the start, not a check.
        private val DELAYED_CHECK_NOTE = Regex("""^Db[1-9][0-9]*\b""")
        // ...that gave a dose: "Db15 0.8U", or Live's longer "Db15 delayed bolus (held back by ...): 0.8U delivered"
        private val DELAYED_CHECK_GAVE = Regex("""^Db[0-9]+\s+[0-9]+(?:\.[0-9]+)?\s?U\b|[0-9]+(?:\.[0-9]+)?\s?U delivered""")
        // A carb split part that waited: "D1.30 Carb split of ...: ... still to come, waiting: ..." (v3 and v4)
        private val SPLIT_WAIT_NOTE = Regex("""^D[0-9]+[.,][0-9]{2} Carb split\b""")

        /**
         * A carb split or delayed bolus check that gave nothing (2026-11-18, per explicit request): a dot at the top of the main
         * graph marks it. Protein/fat waits ("D0.62 Protein/fat ...") are not included.
         */
        internal fun isEmptyDoseCheck(note: String?): Boolean {
            val text = note?.trim() ?: return false
            if (SPLIT_WAIT_NOTE.containsMatchIn(text)) return true
            return DELAYED_CHECK_NOTE.containsMatchIn(text) && !DELAYED_CHECK_GAVE.containsMatchIn(text)
        }

        // y: the BG at that time (2026-11-21, per explicit request), so the renderer draws the dot just above the BG dot; 0 = top
        private fun doseCheckDot(x: Double, y: Double) = object : DataPointWithLabelInterface {
            override fun getX(): Double = x
            override fun getY(): Double = y
            override fun setY(y: Double) {}
            override val label: String = ""
            override val duration: Long = 0L
            override val shape = app.aaps.core.graph.data.Shape.DOSE_CHECK_DOT
            override val size: Float = 1.0f
            override val paintStyle = android.graphics.Paint.Style.FILL
            // The meal bolus colour; the renderer draws this shape in it
            override fun color(context: android.content.Context?) = android.graphics.Color.MAGENTA
        }
    }

    override suspend fun doWorkAndLog(): Result {

        val data = dataWorkerStorage.pickupObject(inputData.getLong(DataWorkerStorage.STORE_KEY, -1)) as PrepareTreatmentsData?
            ?: return Result.failure(workDataOf("Error" to "missing input data"))

        val endTime = data.overviewData.endTime
        val fromTime = data.overviewData.fromTime
        rxBus.send(EventIobCalculationProgress(CalculationWorkflow.ProgressData.PREPARE_TREATMENTS_DATA, 0, null))
        data.overviewData.maxTreatmentsValue = 0.0
        data.overviewData.maxTherapyEventValue = 0.0
        data.overviewData.maxEpsValue = 0.0
        val filteredTreatments: MutableList<DataPointWithLabelInterface> = ArrayList()
        val filteredTherapyEvents: MutableList<DataPointWithLabelInterface> = ArrayList()
        // Plain TE.Type.NOTE events only (our custom automation notes) — kept separate from
        // filteredTherapyEvents (Announcements/MBG/finger-stick/settings-export/exercise) so the two can
        // render on different graphs: notes on graph2, everything else stays on the main graph, which is
        // where it was before notes got their own dedicated home.
        val filteredNotes: MutableList<DataPointWithLabelInterface> = ArrayList()
        val filteredEps: MutableList<DataPointWithLabelInterface> = ArrayList()

        val aivList = persistenceLayer.getAutoIsfValuesFromTimeToTime(fromTime, endTime)
        // Every "fast rise" branch in DetermineBasalAutoISF.kt appends this exact phrase with the real
        // multiplier as plain text (e.g. "microBolus = microBolus * 0.7 ; ..."); at most one can match
        // per cycle since the branches are if/else-if chained. Matches the same nearest-within-15-min
        // join pattern as aivList above, but against APSResult.reason instead of AIV fields.
        val apsResultsList = persistenceLayer.getApsResults(fromTime, endTime)
        // Actual reason text is "<threshold>  = microBolus  * <factor> ; microBolus = <result>"
        // (the token before "=" is a threshold number, not the word "microBolus" again).
        val fastRiseRegex = Regex("""=\s*microBolus\s*\*\s*([0-9.]+)\s*;""")
        // Steps arrow (2026-10-29): "StepCut=0.12" after "Microbolusing" in the SMB's own loop result
        val stepCutRegex = Regex("""\bStepCut=([0-9]+(?:\.[0-9]+)?)""")
        // Older results without the token are read from their reason text, unless that is switched off
        val stepCutOldReasons = preferences.get(BooleanKey.ApsAutoIsfStepCutFromOldReasons)
        // Tier 3 UAM boost (2026-11-19, per explicit request): the times of its "UamBst" notes. An SMB from 1 min before to 3 min
        // after one is that boost's dose, and also gets its value in the manual bolus row (BolusDataPoint.tier3).
        // Not on a Virtual phone with its own UAM boost off: those notes are Live's echoes (same rule as hideLiveUamBoostEchoes below).
        val uamBoostEchoesOnly = activePlugin.activePump is VirtualPump && !config.AAPSCLIENT &&
            !preferences.get(BooleanKey.ApsAutoIsfUamBoostEnabled)
        val uamBoostNoteTimes = if (uamBoostEchoesOnly) emptyList()
        else persistenceLayer.getTherapyEventDataFromToTime(fromTime - T.mins(5).msecs(), endTime).blockingGet()
            .filter { it.type == TE.Type.NOTE && CodedAutomationNames.isUamBoostNote(it.note) }
            .map { it.timestamp }
        val bolusDataPoints = persistenceLayer.getBolusesFromTimeToTime(fromTime, endTime, true)
            .map { BolusDataPoint(it, rh, activePlugin.activePump.pumpDescription.bolusStep, preferences, decimalFormatter) }
            .filter { it.data.type == BS.Type.NORMAL || it.data.type == BS.Type.SMB }
        bolusDataPoints.forEach { dp ->
            dp.y = getNearestBg(data.overviewData, dp.x.toLong())
            if (dp.data.type == BS.Type.SMB && aivList.isNotEmpty()) {
                val nearest = aivList.minByOrNull { aiv -> kotlin.math.abs(aiv.timestamp - dp.x.toLong()) }
                if (nearest != null && kotlin.math.abs(nearest.timestamp - dp.x.toLong()) < T.mins(15).msecs()) {
                    val acce = kotlin.math.abs(nearest.acceIsf - 1.0)
                    val bg   = kotlin.math.abs(nearest.bgIsf   - 1.0)
                    val pp   = kotlin.math.abs(nearest.ppIsf   - 1.0)
                    val dura = kotlin.math.abs(nearest.duraIsf - 1.0)
                    val maxDev = maxOf(acce, bg, pp, dura)
                    if (maxDev > 0.01) {
                        dp.colorOverride = when {
                            acce >= maxDev -> rh.gac(null, app.aaps.core.ui.R.attr.acceIsfColor)
                            bg   >= maxDev -> rh.gac(null, app.aaps.core.ui.R.attr.bgIsfColor)
                            pp   >= maxDev -> rh.gac(null, app.aaps.core.ui.R.attr.ppIsfColor)
                            else           -> rh.gac(null, app.aaps.core.ui.R.attr.duraIsfColor)
                        }
                    }
                }
            }
            if (dp.data.type == BS.Type.SMB && apsResultsList.isNotEmpty()) {
                val nearestResult = apsResultsList.minByOrNull { r -> kotlin.math.abs(r.date - dp.x.toLong()) }
                if (nearestResult != null && kotlin.math.abs(nearestResult.date - dp.x.toLong()) < T.mins(15).msecs()) {
                    // Same skip as AutoIsfHistoryExporter.exactFastRiseStr: reason still contains
                    // "microBolus * 0.75" even when smbBoostRecent later undid that cap (full skip
                    // or the 5+10 post-UamBst taper).
                    if (!nearestResult.reason.contains("fast-rise caps skipped", ignoreCase = true)
                        && !nearestResult.reason.contains("fast-rise caps tapered", ignoreCase = true)
                    ) {
                        val factor = fastRiseRegex.find(nearestResult.reason)?.groupValues?.get(1)?.toDoubleOrNull()
                        if (factor != null) dp.fastRiseLabel = Math.round(factor * 10).toString()
                    }
                }
                // Its own loop result only: the newest one from 3 min before the SMB to 30 s after it, so a neighbouring
                // loop's StepCut is never borrowed (the 15 min nearest above is too wide for that).
                val ownResult = apsResultsList
                    .filter { r -> r.date in (dp.x.toLong() - T.mins(3).msecs())..(dp.x.toLong() + 30_000L) }
                    .maxByOrNull { r -> r.date }
                dp.stepCut = ownResult?.let { r ->
                    stepCutRegex.find(r.reason)?.groupValues?.get(1)?.toDoubleOrNull() ?: if (stepCutOldReasons) oldStepCutFrom(r.reason) else 0.0
                } ?: 0.0
            }
            if (dp.data.type == BS.Type.SMB && dp.data.amount > 0.0 &&
                uamBoostNoteTimes.any { note -> dp.x.toLong() - note in -T.mins(1).msecs()..T.mins(3).msecs() }
            ) dp.tier3 = true
            filteredTreatments.add(dp)
        }
        // 2026-11-24, per explicit request: the red steps arrow alone where step counts cut a loop's SMB to 0 ("StepCutOnly=").
        // One per 5 minutes (the largest), so a run of 1-minute loops does not draw a solid red block.
        val stepCutOnlyRegex = Regex("""\bStepCutOnly=([0-9]+(?:\.[0-9]+)?)""")
        apsResultsList
            .mapNotNull { r -> stepCutOnlyRegex.find(r.reason)?.groupValues?.get(1)?.toDoubleOrNull()?.let { r.date to it } }
            .groupBy { (date, _) -> date / T.mins(5).msecs() }
            .values
            .mapNotNull { slot -> slot.maxByOrNull { it.second } }
            .forEach { (date, cut) -> filteredTreatments.add(app.aaps.core.graph.data.StepCutOnlyDataPoint(date, cut, preferences)) }
        // 2026-11-18, per explicit request: a delayed bolus dose and the bolus before it are no longer marked yellow. Yellow is now
        // only for protein/fat doses, which BolusDataPoint.isFpuDose reads from each bolus's own note.
        val carbsExpanded = persistenceLayer.getCarbsFromTimeToTimeExpanded(fromTime, endTime, true)
        carbsExpanded
            .map { CarbsDataPoint(it, rh) }
            .forEach {
                it.y = getNearestBg(data.overviewData, it.x.toLong())
                filteredTreatments.add(it)
            }

        // 0U-calculated Wizard events (see BolusWizard.kt commonProcessing()/confirmAndExecute() --
        // carbs != 0 but insulinAfterConstraints == 0.0 takes CommandQueueImplementation's carbs-only
        // early-return path, so no BS bolus entity is ever created for these; only the CA carbs record,
        // tagged with the " Wizard: 0U calculated" note). Requested 2026-08-29: rather than a new/separate
        // marker, reuse the exact same triangle + amount-label rendering as a real bolus by wrapping a
        // synthetic, DB-untouched BS(amount = 0.0) in the same BolusDataPoint class -- so these show up on
        // graph1 exactly where a real 0U bolus would, with "0" where the delivered amount normally prints.
        carbsExpanded
            .filter { it.notes?.contains("Wizard: 0U calculated") == true }
            .map {
                BolusDataPoint(
                    BS(timestamp = it.timestamp, amount = 0.0, type = BS.Type.NORMAL, notes = it.notes, isValid = it.isValid),
                    rh, activePlugin.activePump.pumpDescription.bolusStep, preferences, decimalFormatter
                )
            }
            .forEach { dp ->
                dp.y = getNearestBg(data.overviewData, dp.x.toLong())
                filteredTreatments.add(dp)
            }

        // ProfileSwitch
        persistenceLayer.getEffectiveProfileSwitchesFromTimeToTime(fromTime, endTime, true)
            .map { EffectiveProfileSwitchDataPoint(it, rh, data.overviewData.epsScale) }
            .forEach {
                data.overviewData.maxEpsValue = maxOf(data.overviewData.maxEpsValue, it.data.originalPercentage.toDouble())
                filteredEps.add(it)
            }

        // Extended bolus
        if (!activePlugin.activePump.isFakingTempsByExtendedBoluses) {
            persistenceLayer.getExtendedBolusesStartingFromTimeToTime(fromTime, endTime, true)
                .map { ExtendedBolusDataPoint(it, rh) }
                .filter { it.duration != 0L }
                .forEach {
                    it.y = getNearestBg(data.overviewData, it.x.toLong())
                    filteredTreatments.add(it)
                }
        }

        // Virtual shares Live's NS site. Hide Live's Tier 3 UamBst note (graph4) and "B"
        // announcement (main graph) while this phone's own UAM Boost toggle is off -- same
        // rule as AutoIsfHistoryExporter.carePortalNotesFrom(). Client still shows Live's.
        val hideLiveUamBoostEchoes = activePlugin.activePump is VirtualPump &&
            !config.AAPSCLIENT &&
            !preferences.get(BooleanKey.ApsAutoIsfUamBoostEnabled)
        val hideLiveAnyDeskLaunchEchoes = activePlugin.activePump is VirtualPump && !config.AAPSCLIENT
        // Careportal — split plain notes (graph2) from everything else (main graph, unchanged).
        persistenceLayer.getTherapyEventDataFromToTime(fromTime - T.hours(6).msecs(), endTime).blockingGet()
            .map { TherapyEventDataPoint(it, rh, profileUtil, translator) }
            .filterTimeframe(fromTime, endTime)
            .forEach {
                if (hideLiveUamBoostEchoes &&
                    (CodedAutomationNames.isUamBoostNote(it.data.note) && it.data.type == TE.Type.NOTE ||
                        it.data.type == TE.Type.ANNOUNCEMENT && CodedAutomationNames.isUamBoostGraphAnnouncement(it.data.note))
                ) return@forEach
                if (hideLiveAnyDeskLaunchEchoes &&
                    it.data.type == TE.Type.NOTE && CodedAutomationNames.isAnyDeskLaunchNote(it.data.note)
                ) return@forEach
                if (it.y == 0.0) it.y = getNearestBg(data.overviewData, it.x.toLong())
                // A carb split or delayed bolus check that gave nothing: a small magenta dot at the top of the main graph (2026-11-18)
                if (it.data.type == TE.Type.NOTE && isEmptyDoseCheck(it.data.note)) filteredTreatments.add(doseCheckDot(it.x, it.y))
                if (it.data.type == TE.Type.NOTE) {
                    it.colorOverride = dominantIsfColorAt(aivList, it.x.toLong())
                    // Excludes the routine periodic export-status "success" notes (added 2026-08-30 at
                    // explicit request) -- see AutoIsfHistoryExporter.addExportCarePortalNote()'s own doc
                    // comment for the full tag set. These fire automatically every ~6h regardless of
                    // anything dosing-relevant happening, and would otherwise clutter graph4 with the same
                    // repeating bookkeeping note every cycle. Their failure counterparts (AVLf/AVCf/ACEf)
                    // and the UKFcheck diagnostic tags (UKCs/UKCf/UKCn) are deliberately left visible -- a
                    // failure is worth seeing, unlike routine success.
                    if (it.data.note !in EXPORT_STATUS_NOTES_HIDDEN_ON_GRAPH4) filteredNotes.add(it)
                } else filteredTherapyEvents.add(it)
            }

        // increase maxY if a treatment forces it's own height that's higher than a BG value
        filteredTreatments.maxOfOrNull { it.y }
            ?.let(::addUpperChartMargin)
            ?.let { data.overviewData.maxTreatmentsValue = maxOf(data.overviewData.maxTreatmentsValue, it) }
        filteredTherapyEvents.maxOfOrNull { it.y }
            ?.let(::addUpperChartMargin)
            ?.let { data.overviewData.maxTherapyEventValue = maxOf(data.overviewData.maxTherapyEventValue, it) }

        data.overviewData.treatmentsSeries = PointsWithLabelGraphSeries(filteredTreatments.toTypedArray())

        // SMB labels for graph 2 — fixed at Y=0 so they sit on the IOB baseline
        val smbLabels = bolusDataPoints
            .filter { it.data.type == BS.Type.SMB && it.label.isNotEmpty() }
            .map { dp ->
                object : DataPointWithLabelInterface {
                    override fun getX(): Double = dp.x
                    override fun getY(): Double = 0.0
                    override fun setY(y: Double) {}
                    override val label: String = dp.label
                    override val duration: Long = 0L
                    override val shape = app.aaps.core.graph.data.Shape.SMB_GRAPH2
                    override val size: Float = 1.0f
                    override val paintStyle = android.graphics.Paint.Style.FILL
                    override fun color(context: android.content.Context?) = if (dp.colorOverride != 0) dp.colorOverride else android.graphics.Color.WHITE
                }
            }
        data.overviewData.smbLabelSeries = PointsWithLabelGraphSeries(smbLabels.toTypedArray())

        // Reconstructed 20-min stack windows + the TOTAL units delivered in each one (SMBs plus any
        // contained normal/manual bolus), drawn at the base of graph3 (replacing the old "pp= acc= du="
        // row, now moved to the main graph), stacking upward, small yellow text matching graph4's HHmm
        // time labels (Shape.SMB_STACK_TOTAL).
        //
        // Rewritten to match the original design exactly (was previously mirroring the unrelated LIVE
        // 10-min ApsAutoIsfSmbStackStart gap-based state machine instead -- wrong model for this feature,
        // caused two real bugs: labels only summed a 10-min window instead of the intended one, and a
        // mid-window SMB whose OWN trailing gap broke 70s reset the marker, letting a later event start a
        // spurious NEW window before the current one's period had actually elapsed):
        //   1. A window OPENS on ANY SMB or normal/manual bolus that isn't already covered by an active
        //      window -- no gap/rapid-fire condition on the trigger itself, unlike the live state machine.
        //   2. It stays open, unconditionally absorbing every SMB/bolus that lands inside it, for a fixed
        //      20 minutes -- nothing can open a second window or otherwise interrupt it before that.
        //   3. The label is placed at the window's END (start+20min), documenting the just-completed
        //      total, not at the start where it would visually read as available before the window closed.
        // Was 30min -- trying 20min instead (2026-08-10), narrower window so the total reflects a tighter
        // burst rather than blending in whatever else lands in the following 10 minutes.
        // Historical-only, so "windowEnd" being in the future relative to loop position doesn't matter --
        // allAmountsForStack is the complete already-known bolus history for the whole display range, so
        // the filter below always sees the window's true final total regardless of iteration order.
        val stackWindowMs = 20 * 60_000L
        // bolusDataPoints is already NORMAL-or-SMB only (see its own filter above). Distinct+sorted since
        // an SMB and a normal bolus coinciding at the exact same millisecond would otherwise appear twice.
        val allAmountsForStack = bolusDataPoints.map { it.x.toLong() to it.data.amount }
        val allTimestampsForStack = allAmountsForStack.map { it.first }.distinct().sorted()
        val smbStackTotalLabels: MutableList<DataPointWithLabelInterface> = ArrayList()
        // 2026-10-07, per explicit request: a second line above each total, "b0.35" = basal insulin delivered between the stacks
        // (temp-basal absolute, minute by minute, same method as the insulin-totals row below; no SMB, bolus or extended bolus; see
        // the 2026-10-08 note below for the exact span). The span ends at the present time at most. The first label counts from the
        // last zero temp basal start (2026-10-24). Encoded as "<total>\n<basal line>" and split by the renderer.
        // 2026-10-08, per explicit request: the basal line now counts from the LAST SMB or bolus of the preceding stack to the END of
        // this stack's window (the label's own time). It used to run from the preceding window's end to this window's end.
        // 2026-10-24, per explicit request: also a "b" label where basal drops to zero after a stack (the first such drop at least
        // 10 min after the stack's last dose, with at least 0.05 U since then, before the next stack). The next stack's basal line
        // counts from that drop, so nothing is shown twice. The first stack counts from the last zero temp basal start before it,
        // or from the start of the shown data. Same "\nb" encoding; a drop label has an empty first line.
        val nowForBasal = System.currentTimeMillis()
        data class Stack(val start: Long, val end: Long, val total: Double, val lastTs: Long)
        val stacks = mutableListOf<Stack>()
        allTimestampsForStack.forEach { ts ->
            if (stacks.isEmpty() || ts - stacks.last().start >= stackWindowMs) {
                val inWindow = allAmountsForStack.filter { it.first in ts..ts + stackWindowMs }
                stacks.add(Stack(ts, ts + stackWindowMs, inWindow.sumOf { it.second }, inWindow.maxOf { it.first }))
            }
            // else: falls within an already-active window -- already swept into that window's
            // total via the filter at open time, and (unlike the old code) nothing can end it early.
        }
        // Temp-basal absolute rate for each minute of the shown data, same method as before
        val basalStart = (fromTime / 60_000L) * 60_000L
        val minuteRates = generateSequence(basalStart) { it + 60_000L }.takeWhile { it < nowForBasal }
            .map { t -> t to (profileFunction.getProfile(t)?.let { data.iobCobCalculator.getBasalData(it, t).tempBasalAbsolute } ?: 0.0) }
            .toList()
        fun basalBetween(from: Long, to: Long): Double = minuteRates.filter { it.first in from until to }.sumOf { it.second / 60.0 }
        val zeroStarts = minuteRates.zipWithNext().filter { (a, b) -> a.second > 0.0 && b.second <= 0.0 }.map { it.second.first }
        val dropAfter = stacks.mapIndexed { i, stack ->
            val until = minOf(stacks.getOrNull(i + 1)?.start ?: nowForBasal, nowForBasal)
            zeroStarts.asSequence()
                .filter { it > stack.lastTs && it <= until }
                .map { it to basalBetween(stack.lastTs, it) }
                .firstOrNull { (time, units) -> time - stack.lastTs >= 10 * 60_000L && units >= 0.05 }
        }
        fun stackTotalLabel(x: Long, text: String) = object : DataPointWithLabelInterface {
            override fun getX(): Double = x.toDouble()
            override fun getY(): Double = 0.0
            override fun setY(y: Double) {}
            override val label: String = text
            override val duration: Long = 0L
            override val shape = app.aaps.core.graph.data.Shape.SMB_STACK_TOTAL
            override val size: Float = 1.0f
            override val paintStyle = android.graphics.Paint.Style.FILL
            // Not actually read by the renderer (SMB_STACK_TOTAL's branch hardcodes yellow,
            // matching graph4's time labels) -- kept accurate anyway rather than stale.
            override fun color(context: android.content.Context?) = android.graphics.Color.YELLOW
        }
        stacks.forEachIndexed { i, stack ->
            val previous = stacks.getOrNull(i - 1)
            val from = if (previous != null) maxOf(previous.lastTs, dropAfter[i - 1]?.first ?: previous.lastTs)
            else zeroStarts.lastOrNull { it < stack.start } ?: basalStart
            val basalSince = basalBetween(from, minOf(stack.end, nowForBasal))   // to the label's own time, the end of this stack's window
            smbStackTotalLabels.add(stackTotalLabel(stack.end, String.format("%.2f", stack.total) + "\nb" + String.format("%.2f", basalSince)))
        }
        dropAfter.filterNotNull().forEach { (time, units) -> smbStackTotalLabels.add(stackTotalLabel(time, "\nb" + String.format("%.2f", units))) }
        data.overviewData.smbStackTotalSeries = PointsWithLabelGraphSeries(smbStackTotalLabels.toTypedArray())

        // Exactly 12 equal slices of the visible fromTime..toTime window (rangeToDisplay hours),
        // not endTime (which can extend 1h past toTime when PRE is on). White labels on the IOB
        // graph. Total = basal delivered in the slice + SMB/normal bolus in the slice; add
        // overlapping extended bolus only when the pump is not already converting EB into TBR.
        val insulinIntervalLabels: MutableList<DataPointWithLabelInterface> = ArrayList()
        val windowStart = fromTime
        val windowEnd = data.overviewData.toTime
        val span = windowEnd - windowStart
        // Settings switch (Overview), default off: when off no labels are built, so the row is not drawn.
        // Never in Simple graphs, on a client too (2026-12-03, per explicit request): Simple draws neither the row nor the columns
        val showMasterTotals = !preferences.get(BooleanKey.ApsAutoIsfSimpleGraphs) && (
            !config.APS || data.overviewData !== liveOverviewData || (
                liveOverviewData.overviewResumed &&
                    applicationContext.getSystemService(PowerManager::class.java)?.isInteractive == true
                )
            )
        val showInsulinTotals = span > 0L && showMasterTotals && preferences.get(BooleanKey.ApsAutoIsfShowInsulinTotals)
        if (showInsulinTotals) {
            val insulinTotals = DoubleArray(12)
            var t = windowStart
            while (t < windowEnd) {
                val profile = profileFunction.getProfile(t)
                if (profile != null) {
                    val basalData = data.iobCobCalculator.getBasalData(profile, t)
                    val idx = ((t - windowStart) * 12 / span).toInt().coerceIn(0, 11)
                    insulinTotals[idx] += basalData.tempBasalAbsolute / 60.0
                }
                t += 60_000L
            }
            bolusDataPoints.forEach { dp ->
                val ts = dp.x.toLong()
                if (ts >= windowStart && ts < windowEnd) {
                    val idx = ((ts - windowStart) * 12 / span).toInt().coerceIn(0, 11)
                    insulinTotals[idx] += dp.data.amount
                }
            }
            if (!activePlugin.activePump.isFakingTempsByExtendedBoluses) {
                persistenceLayer.getExtendedBolusesStartingFromTimeToTime(windowStart - T.hours(12).msecs(), windowEnd, true)
                    .filter { it.isValid && it.duration > 0 && !it.isEmulatingTempBasal }
                    .forEach { eb ->
                        val ebStart = eb.timestamp
                        val ebEnd = eb.end
                        for (i in 0 until 12) {
                            val s = windowStart + span * i / 12
                            val e = windowStart + span * (i + 1) / 12
                            val overlap = minOf(e, ebEnd) - maxOf(s, ebStart)
                            if (overlap > 0L) insulinTotals[i] += eb.rate * overlap / 3_600_000.0
                        }
                    }
            }
            for (i in 0 until 12) {
                val s = windowStart + span * i / 12
                val e = windowStart + span * (i + 1) / 12
                val formattedTotal = String.format(java.util.Locale.US, "%.2f", insulinTotals[i])
                insulinIntervalLabels.add(object : DataPointWithLabelInterface {
                    override fun getX(): Double = (s + e) / 2.0
                    override fun getY(): Double = 0.0
                    override fun setY(y: Double) {}
                    override val label: String = when {
                        formattedTotal == "0.00" -> "0"
                        formattedTotal.startsWith("0.") -> formattedTotal.removePrefix("0")
                        else -> formattedTotal
                    }
                    override val duration: Long = 0L
                    override val shape = app.aaps.core.graph.data.Shape.INSULIN_INTERVAL_TOTAL
                    override val size: Float = 1.0f
                    override val paintStyle = android.graphics.Paint.Style.FILL
                    override fun color(context: android.content.Context?) = android.graphics.Color.WHITE
                })
            }
        }
        data.overviewData.insulinIntervalTotalSeries = PointsWithLabelGraphSeries(insulinIntervalLabels.toTypedArray())
        data.overviewData.insulinColumnSeries =
            if (config.APS && showInsulinTotals && !preferences.get(BooleanKey.ApsAutoIsfSimpleGraphs))
                insulinTotalColumns(data, windowStart, windowEnd, aivList)
            else emptyList()

        data.overviewData.therapyEventSeries = PointsWithLabelGraphSeries(filteredTherapyEvents.toTypedArray())
        data.overviewData.noteEventSeries = PointsWithLabelGraphSeries(filteredNotes.toTypedArray())

        // Same notes as noteEventSeries above, rendered as plain unscaled arrowheads (Shape.SMB's own
        // BGL-point arrowhead, no dose-size scaling) fixed at graph3's old ISF-row spot — an additional,
        // simpler view alongside the full note display on graph2.
        // 2026-09-26, per explicit request: the arrowhead and its time label take the colour of the BGL dot at the note's time --
        // same rule as GlucoseValueDataPoint.color(): low outranks everything, then the dominant ISF-weight tint, then high, else
        // the plain BG colour (plain low/high/in-range when the second long-press graph mode is on). No BG reading within 10 min
        // of the note (or none loaded yet) keeps the old yellow. The renderer draws the time label in the arrow's paint colour.
        val arrowLowLine = preferences.get(app.aaps.core.keys.UnitDoubleKey.OverviewLowMark)
        val arrowHighLine = preferences.get(app.aaps.core.keys.UnitDoubleKey.OverviewHighMark)
        val noteArrowheads = filteredNotes
            .map { note ->
                val noteTs = note.x.toLong()
                val bgAtNote: Double? = data.overviewData.bgReadingsArray
                    .firstOrNull { it.timestamp <= noteTs && noteTs - it.timestamp <= T.mins(10).msecs() }
                    ?.let { profileUtil.fromMgdlToUnits(it.value) }
                val isfTint = if (bgAtNote != null) dominantIsfColorAt(aivList, noteTs) else 0
                object : DataPointWithLabelInterface {
                    override fun getX(): Double = note.x
                    override fun getY(): Double = 0.0
                    override fun setY(y: Double) {}
                    override val label: String = ""
                    override val duration: Long = 0L
                    override val shape = app.aaps.core.graph.data.Shape.NOTE_ARROWHEAD_GRAPH3
                    override val size: Float = 1.0f
                    override val paintStyle = android.graphics.Paint.Style.FILL
                    override val hasColorOverride: Boolean = bgAtNote != null
                    override fun color(context: android.content.Context?): Int {
                        val v = bgAtNote ?: return android.graphics.Color.YELLOW
                        if (PointsWithLabelGraphSeries.uniformGreenBg) {
                            return when {
                                v < arrowLowLine -> rh.gac(context, app.aaps.core.ui.R.attr.bgLow)
                                v > arrowHighLine -> rh.gac(context, app.aaps.core.ui.R.attr.highColor)
                                else -> rh.gac(context, app.aaps.core.ui.R.attr.bgInRange)
                            }
                        }
                        return when {
                            v < arrowLowLine -> rh.gac(context, app.aaps.core.ui.R.attr.bgLow)
                            isfTint != 0 -> isfTint
                            v > arrowHighLine -> rh.gac(context, app.aaps.core.ui.R.attr.highColor)
                            else -> rh.gac(context, app.aaps.core.ui.R.attr.originalBgValueColor)
                        }
                    }
                }
            }
        data.overviewData.noteArrowheadSeries = PointsWithLabelGraphSeries(noteArrowheads.toTypedArray())

        data.overviewData.epsSeries = PointsWithLabelGraphSeries(filteredEps.toTypedArray())

        data.overviewData.heartRateGraphSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>(
            persistenceLayer.getHeartRatesFromTimeToTime(fromTime, endTime)
                .map { hr -> HeartRateDataPoint(hr, rh) }
                .toTypedArray()).apply { color = rh.gac(null, app.aaps.core.ui.R.attr.heartRateColor) }

        val realStepsCounts = persistenceLayer.getStepsCountFromTimeToTime(fromTime, endTime)
        // Synthetic current-value fallback added 2026-09-18, reworked to use StepCountSource (the
        // shared "source selection for non-loop consumers" helper, core/objects/utils/StepCountSource.kt)
        // instead of a hand-rolled reason-text regex -- that duplicated logic risked its own bugs
        // independent of whatever was wrong with the mirroring pipeline itself, and this worker is
        // exactly the kind of "non-loop consumer" that class exists for. realStepsCounts only has
        // rows when ActivityMonitorShowStepsFromSmartphone is separately turned on (off tonight), so
        // it's empty while Virtual's live-steps mirroring is on and graph1's steps row goes blank.
        // This row was never a historical trend even on Client -- just a current-value indicator --
        // so one synthetic point (StepCountSource.latest() at "now") is the right fix, not a
        // per-timestamp series. StepCountSource.isMirroring() itself decides whether this device
        // should be reading the mirror at all (Client is Client's own separate, already-working
        // stepsFromReason()-via-APSResult path -- see that class's own doc comment -- not this one).
        val stepsCounts = if (realStepsCounts.isNotEmpty() || !stepCountSource.isMirroring()) {
            realStepsCounts
        } else {
            // Real wall-clock time, NOT endTime -- endTime is the graph's own right-edge padding
            // (rounded up to the next hour, plus up to 1h more for an active prediction line), so it
            // can sit up to ~2h ahead of actual now. LiveStepsMirror.at()/StepCountSource.latest()
            // both enforce a 20-min freshness window against whatever timestamp they're given, so
            // passing endTime made this synthetic point (and its freshness check) fail almost every
            // time regardless of how current the mirrored data actually was.
            val now = System.currentTimeMillis()
            val buckets = stepCountSource.latest(now, T.mins(20).msecs())
            if (buckets == null) emptyList() else listOf(
                SC(
                    duration = 0, timestamp = now,
                    steps5min = buckets[5] ?: 0, steps10min = buckets[10] ?: 0, steps15min = buckets[15] ?: 0,
                    steps30min = buckets[30] ?: 0, steps60min = buckets[60] ?: 0, steps180min = buckets[180] ?: 0,
                    device = "Mirror"
                )
            )
        }
        data.overviewData.stepsCountGraphSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>(
            stepsCounts
                .map { steps -> StepsDataPoint(steps, rh) }
                .toTypedArray()).apply { color = rh.gac(null, app.aaps.core.ui.R.attr.stepsColor) }

        // Steps 5/15/30/60 as lines (CharType.STEPS_LINES, 2026-10-18). Full history from StepCountSource: Live's mirrored
        // samples on Virtual, local SC rows, or on a client the master's loop results. Each line in its own colour
        // (2026-10-19, was lighter shades of one colour): S5 the steps colour, S15 yellow, S30 orange, S60 pink.
        val stepsHistory = stepCountSource.history(fromTime, endTime)
        val stepsLinesScale = data.overviewData.stepsLinesScale
        data.overviewData.maxStepsLinesValue = (stepsHistory.maxOfOrNull { it.second[60] ?: 0 } ?: 0).toDouble().coerceAtLeast(1.0)
        val stepsColor = rh.gac(null, app.aaps.core.ui.R.attr.stepsColor)
        fun stepsLine(minutes: Int, color: Int) = LineGraphSeries(
            stepsHistory.map { (time, buckets) -> ScaledDataPoint(time, (buckets[minutes] ?: 0).toDouble(), stepsLinesScale) }.toTypedArray()
        ).also {
            it.color = color
            it.thickness = if (minutes == 5) 4 else 3
        }
        data.overviewData.stepsLine5Series = stepsLine(5, stepsColor)
        data.overviewData.stepsLine15Series = stepsLine(15, rh.gc(app.aaps.core.ui.R.color.steps_line_15))
        data.overviewData.stepsLine30Series = stepsLine(30, rh.gc(app.aaps.core.ui.R.color.steps_line_30))
        data.overviewData.stepsLine60Series = stepsLine(60, rh.gc(app.aaps.core.ui.R.color.steps_line_60))


        rxBus.send(EventIobCalculationProgress(CalculationWorkflow.ProgressData.PREPARE_TREATMENTS_DATA, 100, null))
        return Result.success()
    }

    /**
     * The main graph's insulin-total columns (2026-11-19, per explicit request), drawn in place of its basal columns (Graph 5
     * keeps basal): the 12 slices of the displayed window, as the totals row, each all insulin delivered in it (basal at the
     * pump's actual rate, boluses, SMBs, extended boluses). The largest of the shown columns reaches 95% of full height
     * (2026-11-20; was the day's largest slice, at most the max bolus setting + 0.3 U). Heights are linear, as fractions
     * of full height (2026-11-19, was the v4 log curve); GraphData.addInsulinTotalColumns sets the band.
     * 2026-11-20, per explicit request: each column takes the ISF colour at its start (the AIV row nearest it, as the SMB
     * arrows; basal colour when no factor moved the ISF), and its value is written on top of it in that colour (they replace
     * the insulin totals row on the IOB graph). Returns one column series per colour, then the labels.
     */
    private fun insulinTotalColumns(data: PrepareTreatmentsData, windowStart: Long, windowEnd: Long, aivList: List<AIV>): List<SeriesData> {
        val span = windowEnd - windowStart
        val sliceMs = span / 12
        if (span <= 0L || sliceMs <= 0L) return emptyList()
        val now = System.currentTimeMillis()
        val dayStart = windowEnd - T.hours(24).msecs()
        // Slices on a grid from the window start, back through the last 24 hours
        val firstIndex = -((windowStart - dayStart).coerceAtLeast(0L) / sliceMs).toInt()
        val sliceStarts = (firstIndex until 12).map { windowStart + it * sliceMs }
        val gridStart = sliceStarts.first()
        val totals = DoubleArray(sliceStarts.size)
        fun indexOf(ts: Long): Int = ((ts - gridStart) / sliceMs).toInt()
        var t = gridStart
        while (t < minOf(windowEnd, now)) {
            profileFunction.getProfile(t)?.let { profile ->
                val i = indexOf(t)
                if (i in totals.indices) totals[i] += data.iobCobCalculator.getBasalData(profile, t).tempBasalAbsolute / 60.0
            }
            t += 60_000L
        }
        persistenceLayer.getBolusesFromTimeToTime(gridStart, windowEnd, true)
            .filter { (it.type == BS.Type.NORMAL || it.type == BS.Type.SMB) && it.isValid && it.timestamp <= now }
            .forEach { bolus -> indexOf(bolus.timestamp).takeIf { it in totals.indices }?.let { totals[it] += bolus.amount } }
        if (!activePlugin.activePump.isFakingTempsByExtendedBoluses) {
            persistenceLayer.getExtendedBolusesStartingFromTimeToTime(gridStart - T.hours(12).msecs(), windowEnd, true)
                .filter { it.isValid && it.duration > 0 && !it.isEmulatingTempBasal }
                .forEach { eb ->
                    for (i in totals.indices) {
                        val s = sliceStarts[i]
                        val overlap = minOf(s + sliceMs, eb.end, now) - maxOf(s, eb.timestamp)
                        if (overlap > 0L) totals[i] += eb.rate * overlap / 3_600_000.0
                    }
                }
        }
        val visibleFrom = sliceStarts.indexOf(windowStart)
        // 2026-11-20, per explicit request: scaled to the shown span, as v3's basal columns always were. The largest of the 12
        // shown columns reaches 95% of full height (was the day's largest slice, capped at the max bolus setting + 0.3 U).
        val largestShown = (visibleFrom until sliceStarts.size).maxOfOrNull { totals[it] }?.takeIf { it > 0.0 }
        val top = (largestShown ?: 1.0) / INSULIN_COLUMN_TOP_SHARE
        // Linear (2026-11-19, per explicit request; was the v4 log curve): a slice's height is its share of full height
        fun height(units: Double): Double = if (units > 0.0) (units / top).coerceAtMost(1.0) else 0.0
        val scale = data.overviewData.insulinColumnScale
        val basalColour = rh.gac(null, app.aaps.core.ui.R.attr.tempBasalColor)
        // Per colour: up at each column's start, down at its end, zero between that colour's columns
        val stepsByColour = LinkedHashMap<Int, ArrayList<ScaledDataPoint>>()
        stepsByColour[basalColour] = ArrayList()
        val labels = ArrayList<DataPointWithLabelInterface>()
        for (i in visibleFrom until sliceStarts.size) {
            if (totals[i] <= 0.0) continue
            val s = sliceStarts[i]
            val h = height(totals[i])
            val colour = dominantIsfColorAt(aivList, s).takeIf { it != 0 } ?: basalColour
            val steps = stepsByColour.getOrPut(colour) { ArrayList() }
            if ((steps.lastOrNull()?.x ?: Double.NEGATIVE_INFINITY) < s.toDouble()) steps.add(ScaledDataPoint(s, 0.0, scale))
            steps.add(ScaledDataPoint(s + 1L, h, scale))
            steps.add(ScaledDataPoint(s + sliceMs - 1L, h, scale))
            steps.add(ScaledDataPoint(s + sliceMs, 0.0, scale))
            val formatted = String.format(java.util.Locale.US, "%.2f", totals[i])
            labels += object : ScaledDataPoint(s + sliceMs / 2, h, scale), DataPointWithLabelInterface {
                override fun setY(y: Double) {}
                override val label: String = if (formatted.startsWith("0.")) formatted.removePrefix("0") else formatted
                override val duration: Long = 0L
                override val shape = app.aaps.core.graph.data.Shape.HOUR_PEAK
                override val size: Float = 0f
                override val paintStyle = android.graphics.Paint.Style.FILL
                override fun color(context: Context?): Int = colour
            }
        }
        val columns = stepsByColour.map { (colour, steps) ->
            val points = ArrayList<ScaledDataPoint>()
            points.add(ScaledDataPoint(windowStart, 0.0, scale))
            points.addAll(steps.filter { it.x > windowStart.toDouble() && it.x < (windowStart + 12 * sliceMs).toDouble() })
            points.add(ScaledDataPoint(windowStart + 12 * sliceMs, 0.0, scale))
            LineGraphSeries(Array(points.size) { points[it] }).also {
                it.isDrawBackground = true
                it.backgroundColor = colour
                it.thickness = 0
            }
        }
        // The row's title, one line above the hypoprediction row (2026-11-20, per explicit request). In the middle of the window,
        // so it is never culled as off screen; Shape.INSULIN_COLUMNS_TITLE draws it at the left.
        val title = object : ScaledDataPoint(windowStart + 6 * sliceMs, 0.0, scale), DataPointWithLabelInterface {
            override fun setY(y: Double) {}
            override val label: String = "total insulin columns, basal in graph 5"
            override val duration: Long = 0L
            override val shape = app.aaps.core.graph.data.Shape.INSULIN_COLUMNS_TITLE
            override val size: Float = 0f
            override val paintStyle = android.graphics.Paint.Style.FILL
            override fun color(context: Context?): Int = android.graphics.Color.WHITE
        }
        // The series wants its points oldest first
        return columns + PointsWithLabelGraphSeries((labels + title).sortedBy { it.x }.toTypedArray())
    }

    private fun addUpperChartMargin(maxBgValue: Double) =
        if (profileUtil.units == GlucoseUnit.MGDL) Round.roundTo(maxBgValue, 40.0) + 80 else Round.roundTo(maxBgValue, 2.0) + 4

    private fun getNearestBg(overviewData: OverviewData, date: Long): Double {
        overviewData.bgReadingsArray.let { bgReadingsArray ->
            for (reading in bgReadingsArray) {
                if (reading.timestamp > date) continue
                return profileUtil.fromMgdlToUnits(reading.value)
            }
            return if (bgReadingsArray.isNotEmpty()) profileUtil.fromMgdlToUnits(bgReadingsArray[0].value)
            else profileUtil.fromMgdlToUnits(100.0)
        }
    }

    private fun <E : DataPointWithLabelInterface> List<E>.filterTimeframe(fromTime: Long, endTime: Long): List<E> =
        filter { it.x + it.duration >= fromTime && it.x <= endTime }

    // Same winner as the BGL dots / SMB arrows: furthest of acce/bg/pp/dura from 1.0.
    private fun dominantIsfColorAt(aivList: List<AIV>, timestamp: Long): Int {
        if (aivList.isEmpty()) return 0
        val nearest = aivList.minByOrNull { kotlin.math.abs(it.timestamp - timestamp) } ?: return 0
        if (kotlin.math.abs(nearest.timestamp - timestamp) >= T.mins(15).msecs()) return 0
        val acce = kotlin.math.abs(nearest.acceIsf - 1.0)
        val bg = kotlin.math.abs(nearest.bgIsf - 1.0)
        val pp = kotlin.math.abs(nearest.ppIsf - 1.0)
        val dura = kotlin.math.abs(nearest.duraIsf - 1.0)
        val maxDev = maxOf(acce, bg, pp, dura)
        if (maxDev <= 0.01) return 0
        return when {
            acce >= maxDev -> rh.gac(null, app.aaps.core.ui.R.attr.acceIsfColor)
            bg >= maxDev -> rh.gac(null, app.aaps.core.ui.R.attr.bgIsfColor)
            pp >= maxDev -> rh.gac(null, app.aaps.core.ui.R.attr.ppIsfColor)
            else -> rh.gac(null, app.aaps.core.ui.R.attr.duraIsfColor)
        }
    }
}
