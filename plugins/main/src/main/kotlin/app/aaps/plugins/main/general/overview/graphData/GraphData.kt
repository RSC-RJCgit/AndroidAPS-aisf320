package app.aaps.plugins.main.general.overview.graphData

import android.content.Context
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.graph.data.AreaGraphSeries
import app.aaps.core.graph.data.BarGraphSeries
import app.aaps.core.graph.data.BolusDataPoint
import app.aaps.core.graph.data.DataPointWithLabelInterface
import app.aaps.core.graph.data.DeviationDataPoint
import app.aaps.core.graph.data.DoubleDataPoint
import app.aaps.core.graph.data.EffectiveProfileSwitchDataPoint
import app.aaps.core.graph.data.FixedLineGraphSeries
import app.aaps.core.graph.data.GlucoseValueDataPoint
import app.aaps.core.graph.data.GraphViewWithCleanup
import app.aaps.core.graph.data.LineGraphSeries
import app.aaps.core.graph.data.PointsWithLabelGraphSeries
import app.aaps.core.graph.data.ScaledDataPoint
import app.aaps.core.graph.data.Shape
import app.aaps.core.graph.data.TimeAsXAxisLabelFormatter
import app.aaps.core.interfaces.graph.Scale
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.overview.OverviewData
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.graph.MasterGraphTime
import app.aaps.core.ui.R as CoreUiR
import app.aaps.core.ui.toast.ToastUtils
import app.aaps.core.ui.dialogs.OKDialog
import app.aaps.plugins.main.R
import com.jjoe64.graphview.GraphView
import com.jjoe64.graphview.series.DataPoint
import com.jjoe64.graphview.series.DataPointInterface
import com.jjoe64.graphview.series.Series
import java.util.TimeZone
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.max

// Share of graph5's height, from the top, used by the SMB / acce weight / pp weight / profile basal / insulinReq lines. See
// addTopBandLines(). 0.28 with four lanes; 0.35 since the fifth (insReq) lane, 2026-12-12, so each lane keeps its height.
private const val TOP_BAND_FRACTION = 0.35
// Number of lanes in graph5's top band, one per line.
private const val TOP_BAND_LANES = 5

/** The highest basal hangs this share of the IOB graph's height down from its top edge (2026-11-20). */
private const val HANGING_BASAL_SHARE = 0.25
// Graph5 band tap: a line further than this from the tapped time is left out of the popup
private const val TOP_BAND_TAP_MAX_MS = 5 * 60_000L

/**
 * Short average change per 5 min at [at], the way AAPS works out its short average delta: the mean of (now - then) / minutes * 5
 * over the points 2.5 to 17.5 min earlier. Null when there are none. Times are in ms, as on the graph x axis.
 */
internal fun ukfShortDelta(at: DataPointInterface, earlier: List<DataPointInterface>): Double? {
    val changes = earlier.mapNotNull { point ->
        val minutes = (at.x - point.x) / 60_000.0
        if (point.y <= 0.0 || minutes < 2.5 || minutes > 17.5) null else (at.y - point.y) / minutes * 5.0
    }
    return if (changes.isEmpty()) null else changes.average()
}

@Suppress("UNCHECKED_CAST")
class GraphData @Inject constructor(
    private val profileFunction: ProfileFunction,
    private val preferences: Preferences,
    private val rh: ResourceHelper,
    private val decimalFormatter: DecimalFormatter,
    private val dateUtil: DateUtil
) {

    private var maxY = Double.MIN_VALUE
    private var minY = Double.MAX_VALUE
    private val units: GlucoseUnit get() = profileFunction.getUnits()
    private val series: MutableList<Series<*>> = ArrayList()

    private lateinit var graph: GraphView
    private lateinit var overviewData: OverviewData
    private var displayTimeZone: TimeZone? = null

    fun with(graph: GraphView, overviewData: OverviewData, displayTimeZone: TimeZone? = null): GraphData = this.also {
        it.graph = graph
        it.overviewData = overviewData
        it.displayTimeZone = displayTimeZone
    }

    private fun graphTime(timestamp: Long): String =
        MasterGraphTime.timeString(graph.context, dateUtil, timestamp, displayTimeZone)

    fun addBucketedData() {
        addSeries(overviewData.bucketedGraphSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addBgReadings(addPredictions: Boolean, context: Context?, drawSeries: Boolean = true) {
        maxY = if (overviewData.bgReadingsArray.isEmpty()) {
            if (units == GlucoseUnit.MGDL) 180.0 else 10.0
        } else overviewData.maxBgValue
        minY = 0.0
        if (drawSeries) {
            addSeries(overviewData.bgReadingGraphSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
            if (addPredictions) addSeries(overviewData.predictionsGraphSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
            onTap { (overviewData.bgReadingGraphSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>).setOnDataPointTapListener { _, dataPoint ->
                if (dataPoint is GlucoseValueDataPoint) {
                    val label = if (displayTimeZone == null) dataPoint.label else dataPoint.labelAt(graphTime(dataPoint.data.timestamp))
                    ToastUtils.infoToast(context, label)
                }
            } }
        }
    }

    fun addInRangeArea(fromTime: Long, toTime: Long, lowLine: Double, highLine: Double) {
        val inRangeAreaDataPoints = arrayOf(
            DoubleDataPoint(fromTime.toDouble(), lowLine, highLine),
            DoubleDataPoint(toTime.toDouble(), lowLine, highLine)
        )
        addSeries(AreaGraphSeries(inRangeAreaDataPoints).also {
            it.color = 0
            it.isDrawBackground = true
            it.backgroundColor = rh.gac(graph.context, app.aaps.core.ui.R.attr.inRangeBackground)
        })
    }

    fun addBasals() {
        overviewData.basalScale.multiplier = 1.0 // get unscaled Y-values for max calculation
        var maxBasalValue =
            maxOf(0.1, (overviewData.baseBasalGraphSeries as LineGraphSeries<ScaledDataPoint>).highestValueY, (overviewData.tempBasalGraphSeries as LineGraphSeries<ScaledDataPoint>).highestValueY)
        maxBasalValue =
            maxOf(
                maxBasalValue,
                (overviewData.basalLineGraphSeries as LineGraphSeries<ScaledDataPoint>).highestValueY,
                (overviewData.absoluteBasalGraphSeries as LineGraphSeries<ScaledDataPoint>).highestValueY
            )
        addSeries(overviewData.baseBasalGraphSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.tempBasalGraphSeries as LineGraphSeries<ScaledDataPoint>)
        // The ISF colours stay in the clean graph too (2026-11-20, per explicit request); the clean graph only makes the BG line plain
        addSeries(overviewData.tempBasalAcceIsfSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.tempBasalBgIsfSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.tempBasalPpIsfSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.tempBasalDuraIsfSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.basalLineGraphSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.absoluteBasalGraphSeries as LineGraphSeries<ScaledDataPoint>)
        maxY = max(maxY, preferences.get(UnitDoubleKey.OverviewHighMark))
        val scale = preferences.get(UnitDoubleKey.OverviewLowMark) / maxY / 1.2
        overviewData.basalScale.multiplier = maxY * scale / maxBasalValue
        addHourPeak(overviewData.absoluteBasalGraphSeries as LineGraphSeries<ScaledDataPoint>, overviewData.basalScale,
            rh.gac(graph.context, CoreUiR.attr.tempBasalColor), stepped = true)
    }

    /**
     * The basal columns hanging from the top of the IOB graph (2026-11-20, per explicit request), as v4 draws them, now that the
     * main graph shows insulin totals. Same scaling as Graph 5's and the main graph's basal columns were: the highest basal in
     * the loaded data is the full column, here [HANGING_BASAL_SHARE] of the graph's height, measured down from the top edge.
     * The scale is set in [performUpdate], once the graph's range is known.
     */
    fun addBasalsHangingFromTop() {
        // ISF colours in the clean graph too (2026-11-20, per explicit request)
        val sources = listOf(
            overviewData.baseBasalGraphSeries, overviewData.tempBasalGraphSeries,
            overviewData.tempBasalAcceIsfSeries, overviewData.tempBasalBgIsfSeries,
            overviewData.tempBasalPpIsfSeries, overviewData.tempBasalDuraIsfSeries
        )
        @Suppress("UNCHECKED_CAST")
        val columns = sources.map { it as LineGraphSeries<ScaledDataPoint> }
        val maxBasal = maxOf(0.1, columns.maxOf { series ->
            series.getValues(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY).asSequence().maxOfOrNull { it.rawValue } ?: 0.0
        })
        val scale = Scale()
        hangingBasal = scale to maxBasal
        for (series in columns) {
            val points = series.getValues(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY).asSequence()
                .map { ScaledDataPoint(it.x, it.rawValue, scale) }.toList()
            if (points.isEmpty()) continue
            addSeries(FixedLineGraphSeries(points.toTypedArray()).also {
                it.isDrawBackground = true
                it.fillFromTop = true
                it.backgroundColor = series.backgroundColor
                it.thickness = 0
            })
        }
    }

    /** The hanging basal's scale and the highest basal, for [performUpdate]. */
    private var hangingBasal: Pair<Scale, Double>? = null

    /**
     * One label per hour, counted back from now: the highest value in now-1h..now, in now-2h..now-1h, and so on,
     * back to the first data point. Select using raw values; only the label position follows the graph scale.
     * The label is the bare number. Overlapping labels are thinned out when drawn, newest kept.
     */
    private fun addHourPeak(source: Series<ScaledDataPoint>, scale: Scale, colorValue: Int, stepped: Boolean = false) {
        val now = dateUtil.now().toDouble()
        val hour = 60 * 60_000.0
        val samples = source.getValues(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY).asSequence()
            .filter { it.x <= now && it.rawValue.isFinite() }
            .toList().groupBy { it.x }.values.map { it.last() }.sortedBy { it.x }
        val values = if (stepped) samples.filterIndexed { index, point ->
            index == 0 || point.rawValue != samples[index - 1].rawValue
        } else samples
        val first = values.firstOrNull()?.x ?: return
        val points = mutableListOf<DataPointWithLabelInterface>()
        var end = now
        while (end > first) {
            val start = end - hour
            val candidates = values.filter { it.x >= start && it.x <= end }.toMutableList()
            if (stepped) values.lastOrNull { it.x < start }?.let {
                candidates.add(ScaledDataPoint(start, it.rawValue, scale))
            }
            candidates.maxWithOrNull(compareBy<ScaledDataPoint> { it.rawValue }.thenBy { it.x })?.let { peak ->
                // A step label sits within its column, and within its own hour.
                val next = minOf(values.firstOrNull { it.x > peak.x }?.x ?: now, end)
                val labelTime = if (stepped) peak.x + (next - peak.x) / 2 else peak.x
                points += object : ScaledDataPoint(labelTime, peak.rawValue, scale), DataPointWithLabelInterface {
                    override fun setY(y: Double) {}
                    override val label = decimalFormatter.to2Decimal(peak.rawValue)
                    override val duration = 0L
                    override val shape = Shape.HOUR_PEAK
                    override val size = 0f
                    override val paintStyle = Paint.Style.FILL
                    override fun color(context: Context?): Int = colorValue
                }
            }
            end = start
        }
        if (points.isEmpty()) return
        // The series wants its points oldest first.
        addSeries(PointsWithLabelGraphSeries(points.sortedBy { it.x }.toTypedArray()))
    }

    fun addTargetLine() {
        addSeries(overviewData.temporaryTargetSeries as LineGraphSeries<DataPoint>)
    }

    fun addRunningModes() {
        addSeries(overviewData.runningModesSeries as PointsWithLabelGraphSeries<DataPoint>)
    }

    /** [onBolusTap] opens the bolus calculation (overview); without it a tap shows the bolus label as before. */
    fun addTreatments(context: Context?, onBolusTap: ((BolusDataPoint) -> Unit)? = null) {
        maxY = maxOf(maxY, overviewData.maxTreatmentsValue)
        addSeries(overviewData.treatmentsSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
        onTap { (overviewData.treatmentsSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>).setOnDataPointTapListener { _, dataPoint ->
            if (dataPoint is BolusDataPoint) {
                if (onBolusTap != null) onBolusTap(dataPoint) else ToastUtils.infoToast(context, dataPoint.label)
            }
        } }
    }

    fun addEps(context: Context?, scale: Double) {
        addSeries(overviewData.epsSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
        onTap { (overviewData.epsSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>).setOnDataPointTapListener { _, dataPoint ->
            if (dataPoint is EffectiveProfileSwitchDataPoint) ToastUtils.infoToast(context, dataPoint.data.originalCustomizedName)
        } }
        overviewData.epsScale.multiplier = maxY * scale / overviewData.maxEpsValue
    }

    // expandYRange: pulls maxY up to the highest glucose value among therapy events (e.g. a finger-stick
    // or MBG check) — correct on the main (glucose-scaled) graph so those points never get clipped, but
    // wrong on a secondary graph (e.g. an IOB/percentage-scaled one), where a glucose-scale value would
    // badly distort that graph's own intended Y range. Notes' own on-screen position is pixel-based
    // (see PointsWithLabelGraphSeries.GENERAL_WITH_DURATION), not tied to this Y-scale at all, so
    // secondary-graph callers can safely skip the expansion entirely.
    fun addTherapyEvents(expandYRange: Boolean = true) {
        if (expandYRange) maxY = maxOf(maxY, overviewData.maxTherapyEventValue)
        addSeries(overviewData.therapyEventSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    // Plain TE.Type.NOTE events (split out of therapyEventSeries — see OverviewData.kt's noteEventSeries
    // comment). Pixel-positioned like the SMB labels below, not tied to Y-scale, so never expands maxY.
    fun addNoteEvents() {
        addSeries(overviewData.noteEventSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    // Same notes as addNoteEvents(), rendered as plain unscaled arrowheads at graph4's top half.
    fun addNoteArrowheads() {
        addSeries(overviewData.noteArrowheadSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addNoisyBgDeltaAnnotation() {
        addSeries(overviewData.noisyBgDeltaSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    // "pp= acc= du=" row, fixed near the bottom of graph3, same style/mechanism as addNoisyBgDeltaAnnotation()'s row on graph1.
    fun addIsfWeightsRow() {
        addSeries(overviewData.isfWeightsRowSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addA1DeltaAnnotation() {
        addSeries(overviewData.a1DeltaSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addUkfDeltaAnnotation() {
        addSeries(overviewData.ukfDeltaSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addHpAnnotation() {
        addSeries(overviewData.hpSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addIobPeakMainAnnotation() {
        addSeries(overviewData.iobPeakMainSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addTargetOffsetDuTAnnotation() {
        addSeries(overviewData.targetOffsetDuTSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addTargetOffsetDuTGraph1Annotation() {
        addSeries(overviewData.targetOffsetDuTGraph1Series as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addStepsStackedAnnotation() {
        addSeries(overviewData.stepsStackedSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addStepsExtra() {
        addSeries(overviewData.stepsExtraSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addIsfIndices() {
        addSeries(overviewData.isfIndicesSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addActivity(scale: Double) {
        addSeries(overviewData.activitySeries as FixedLineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.activityPredictionSeries as FixedLineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.activityPeakSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
        overviewData.actScale.multiplier = maxY * scale / overviewData.maxIAValue
    }

    fun addCarbAbsorption(scale: Double) {
        addSeries(overviewData.carbAbsorptionSeries as FixedLineGraphSeries<ScaledDataPoint>)
        if (overviewData.maxCarbAbsorptionValue > 0.0)
            overviewData.carbAbsorptionScale.multiplier = maxY * scale / overviewData.maxCarbAbsorptionValue
    }

    fun addUamCarbImpact(scale: Double) {
        addSeries(overviewData.uamCarbImpactSeries as FixedLineGraphSeries<ScaledDataPoint>)
        if (overviewData.maxUamCarbImpactValue > 0.0)
            overviewData.uamCarbImpactScale.multiplier = maxY * scale / overviewData.maxUamCarbImpactValue
    }

    fun addCombinedCarbs(scale: Double) {
        addSeries(overviewData.combinedCarbsSeries as FixedLineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.combinedCarbsPeakSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
        // Self-normalised against its own max, same as every other series here (activity, carb
        // absorption, ...). The point is that EVERY line's peak lands at the same height (maxY*scale),
        // so lines can be read against each other for SHAPE and TIMING -- when each rises, where it
        // peaks, how fast it decays -- without differing magnitudes dominating the picture. That is
        // what makes a g/5min carb line and a U/min activity line legible on one panel at all: they
        // have no common unit, so only their profiles over time are meaningfully comparable.
        //
        // Was briefly normalised against maxCarbAbsorptionValue instead, to make the UAM contribution
        // show up as a vertical gap above the orange carb line. That works, but it is the opposite
        // trade: it fixes this line's height relative to the carb line and so breaks the equal-peaks
        // property against everything else on the panel. Reverted deliberately -- shape/timing
        // comparison across all lines was preferred over magnitude comparison against one of them.
        // Consequence to be aware of: with equal peaks restored, any constant multiplier applied to
        // the value upstream cancels out exactly ((K*v)/(K*max) == v/max), so uamShareOfSumFactor in
        // PrepareIobAutosensGraphDataWorker.kt is now the only knob that changes what is drawn -- it
        // alters the line's SHAPE (the mix of the two components) rather than its height.
        if (overviewData.maxCombinedCarbsValue > 0.0)
            overviewData.combinedCarbsScale.multiplier = maxY * scale / overviewData.maxCombinedCarbsValue
    }

    fun addCarbModelCurve(scale: Double) {
        addSeries(overviewData.carbModelSeries as FixedLineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.carbModelPeakSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
        if (overviewData.maxCarbModelValue > 0.0)
            overviewData.carbModelScale.multiplier = maxY * scale / overviewData.maxCarbModelValue
    }

    fun addRawBg(useForScale: Boolean) {
        if (useForScale) {
            minY = 0.0
            maxY = overviewData.maxBgValue
        }
        // Split into color-banded segments (red / yellow low / yellow high) rather than one series —
        // see PrepareBgDataWorker.kt.
        overviewData.rawBgSeries.forEach { addSeries(it as LineGraphSeries<*>) }
        // 2026-10-21, per explicit request: a tap on the raw line shows its value, like the UKF raw line below. The line is
        // drawn in coloured pieces, so the change is worked out over the points of all the pieces.
        val pieces = overviewData.rawBgSeries.map { it as LineGraphSeries<DataPoint> }
        pieces.forEach { piece ->
            onTap {
                piece.setOnDataPointTapListener { _, dataPoint ->
                    val earlier = pieces.flatMap { it.getValues(dataPoint.x - 17.5 * 60_000, dataPoint.x).asSequence().toList() }
                    showLineTap(rh.gs(R.string.graph_line_raw), dataPoint, earlier)
                }
            }
        }
    }

    // UKF-smoothed trace of the same raw/noise values as addRawBg() — own checkbox (RAW_BG_SMOOTHED),
    // independently selectable from RAW_BG. See PrepareBgDataWorker.kt.
    fun addRawBgSmoothed(useForScale: Boolean) {
        if (useForScale) {
            minY = 0.0
            maxY = overviewData.maxBgValue
        }
        addSeries(overviewData.rawBgSmoothedSeries as LineGraphSeries<*>)
        // 2026-10-18, per explicit request: a tap on the UKF raw line shows its value and short delta.
        ukfLineTap(overviewData.rawBgSmoothedSeries as LineGraphSeries<DataPoint>)
        // With UKF2 this is the original LibreSpecial EMA immediately before UKF; otherwise empty.
        // It shares this graph selection so no saved chart-menu ordinals/configurations are disturbed.
        addSeries(overviewData.libreSpecialPreUkfSeries as LineGraphSeries<*>)
        // UKF3 (display-only, always populated regardless of any toggle): LibreSpecial EMA run against
        // UKF1's own output instead of raw values. Same shared-selection reasoning as libreSpecialPreUkfSeries.
        addSeries(overviewData.libreSpecialFromUkf1Series as LineGraphSeries<*>)
    }

    // Graph5-only counterpart of addRawBgSmoothed() above: UKF1 only (UKF2/UKF3 lines stopped
    // 2026-09-02). Still independent of graph 0's ShowUkf1Graph toggle.
    fun addRawBgSmoothedGraph5(useForScale: Boolean) {
        if (useForScale) {
            minY = 0.0
            maxY = overviewData.maxBgValue
        }
        addSeries(overviewData.rawBgSmoothedSeriesGraph5 as LineGraphSeries<*>)
        ukfLineTap(overviewData.rawBgSmoothedSeriesGraph5 as LineGraphSeries<DataPoint>)
        addSeries(overviewData.libreSpecialPreUkfSeriesGraph5 as LineGraphSeries<*>)
        addSeries(overviewData.libreSpecialFromUkf1SeriesGraph5 as LineGraphSeries<*>)
    }

    fun addBgParabola(addPredictions: Boolean, scale: Double) {
        addSeries(overviewData.bgParabolaSeries as FixedLineGraphSeries<ScaledDataPoint>)
        if (addPredictions) addSeries(overviewData.bgParabolaPredictionSeries as FixedLineGraphSeries<ScaledDataPoint>)
        overviewData.bgParabolaScale.multiplier = maxY * scale / overviewData.maxBgValue
    }

    //Function below show -BGI to be able to compare curves with deviations
    fun addMinusBGI(useForScale: Boolean, scale: Double) {
        if (useForScale) {
            maxY = overviewData.maxBGIValue
            minY = -overviewData.maxBGIValue
        }
        overviewData.bgiScale.multiplier = maxY * scale / overviewData.maxBGIValue
        addSeries(overviewData.minusBgiSeries as FixedLineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.minusBgiHistSeries as FixedLineGraphSeries<ScaledDataPoint>)
    }

    // scale in % of vertical size (like 0.3)
    fun addSmbLabels() {
        addSeries(overviewData.smbLabelSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    // Total-SMB-per-stack labels, fixed at the base of this graph, white. See PrepareTreatmentsDataWorker.kt.
    fun addSmbStackTotalLabels() {
        addSeries(overviewData.smbStackTotalSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    /**
     * The main graph's insulin-total columns (2026-11-19, per explicit request), in place of [addBasals] there; Graph 5 keeps
     * [addBasals]. Full height fills the same bottom band as the basal columns (the low mark / 1.2), see
     * PrepareTreatmentsDataWorker.insulinTotalColumns. One series per ISF colour, then the value labels on top (2026-11-20).
     */
    fun addInsulinTotalColumns() {
        maxY = max(maxY, preferences.get(UnitDoubleKey.OverviewHighMark))
        overviewData.insulinColumnScale.multiplier = preferences.get(UnitDoubleKey.OverviewLowMark) / 1.2
        overviewData.insulinColumnSeries.forEach { addSeries(it as Series<*>) }
    }

    fun addInsulinIntervalTotals() {
        addSeries(overviewData.insulinIntervalTotalSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    fun addIobTh(useForScale: Boolean, scale: Double, maxCommonIob: Double) {
        if (maxCommonIob>0.0) {
            maxY = maxCommonIob
            minY = -maxY
        } else if (useForScale) {
            maxY =max(overviewData.maxIobThValueFound, maxCommonIob)
            minY = -maxY    //overviewData.maxIobThValueFound
        }
        overviewData.iobThScale.multiplier = maxY * scale / max(overviewData.maxIobThValueFound, maxCommonIob)
        addSeries(overviewData.iobThSeries as LineGraphSeries<ScaledDataPoint>)
        //addSeries(overviewData.iobPredictions2Series)
    }

    // SMB / acce ISF weight / pp ISF weight / profile basal lines in the top band of graph5 (moved 2026-10-04 from graph4's
    // bottom half), always drawn on graph5, including in BGL-only mode. The band is the top 28% of the panel's Y range,
    // split into four lanes (one per line, see the scale below). Must be called AFTER graph5's own
    // scale-setting series (addBgReadings/addBasals/...) so maxY is final.
    fun addTopBandLines() {
        if (maxY <= 0.0 || maxY == Double.MIN_VALUE) return
        // Raise the top of the panel so the band's lower edge sits at the high mark (or the highest glucose, when higher):
        // the four lanes then lie above the green range and the curve instead of on top of them.
        maxY = max(maxY, preferences.get(UnitDoubleKey.OverviewHighMark)) / (1.0 - TOP_BAND_FRACTION)
        val bandHeight = TOP_BAND_FRACTION * maxY
        overviewData.bottomHalfScale.shift = maxY - bandHeight
        // The series hold lane + 0..0.9 (lane 0..4: SMBdel, aISFwt, ppISFwt, profBasal, insReq), so one lane = a fifth of the band.
        overviewData.bottomHalfScale.multiplier = bandHeight / TOP_BAND_LANES
        addSeries(overviewData.bottomSmbSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.bottomAcceWtSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.bottomPpWtSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.bottomProfileBasalSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.bottomInsReqSeries as LineGraphSeries<ScaledDataPoint>)
        // 2026-10-30, per explicit request (same popup as v4): a tap on any of the four lines shows each line's real value
        // at the loop nearest the tap, in its colour. Switch: BooleanKey.ApsAutoIsfGraph5BandTap, on by default.
        if (preferences.get(BooleanKey.ApsAutoIsfGraph5BandTap))
            topBandSeries().forEach { (_, series, _) ->
                onTap { (series as LineGraphSeries<ScaledDataPoint>).setOnDataPointTapListener { _, dataPoint -> showTopBandTap(dataPoint.x.toLong()) } }
            }
    }

    private fun topBandSeries() = listOf(
        Triple("SMBdel", overviewData.bottomSmbSeries as Series<*>, app.aaps.core.ui.R.attr.smbDelColor),
        Triple("aISFwt", overviewData.bottomAcceWtSeries as Series<*>, app.aaps.core.ui.R.attr.acceIsfColor),
        Triple("ppISFwt", overviewData.bottomPpWtSeries as Series<*>, app.aaps.core.ui.R.attr.ppIsfColor),
        Triple("profBasal", overviewData.bottomProfileBasalSeries as Series<*>, app.aaps.core.ui.R.attr.profileBasalColor),
        Triple("insReq", overviewData.bottomInsReqSeries as Series<*>, app.aaps.core.ui.R.attr.iobColor)
    )

    // "SMBdel 0.45  09:46" per line; a line with no loop within 5 minutes of the tap is left out.
    private fun showTopBandTap(time: Long) {
        val text = SpannableStringBuilder()
        for ((lane, entry) in topBandSeries().withIndex()) {
            val (name, _, colorAttr) = entry
            val (at, value) = overviewData.topBandRawValues.getOrNull(lane)?.minByOrNull { abs(it.first - time) } ?: continue
            if (abs(at - time) > TOP_BAND_TAP_MAX_MS) continue
            if (text.isNotEmpty()) text.append("\n")
            val start = text.length
            text.append("$name ${decimalFormatter.to2Decimal(value)}  ${graphTime(at)}")
            text.setSpan(ForegroundColorSpan(rh.gac(graph.context, colorAttr)), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (text.isNotEmpty()) OKDialog.show(graph.context, rh.gs(R.string.overview_graph5_title), text)
    }

    // Legend text for those four lines, each name in its own line colour, lowest lane first. Only lines that actually have
    // data are named, so an empty legend also tells which line is missing.
    fun topBandLegend(batteryLabel: String? = null): CharSequence {
        val entries = topBandSeries()
        val text = SpannableStringBuilder()
        var shown = 0
        // Each name is followed by that line's last-24-hour lowest-highest range (lowest on the lane bottom, highest on its top).
        for ((index, entry) in entries.withIndex()) {
            val (name, series, colorAttr) = entry
            if (series.isEmpty) continue
            if (shown > 0) text.append(if (batteryLabel != null && shown == 2) "\n" else "  ")
            shown++
            val start = text.length
            text.append(name)
            overviewData.topBandRangeLabels.getOrNull(index)?.takeIf { it.isNotEmpty() }?.let { text.append(" ").append(it) }
            text.setSpan(ForegroundColorSpan(rh.gac(graph.context, colorAttr)), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (batteryLabel != null) {
            text.append(if (shown > 2) "\n" else "\n\n").append(batteryLabel)
        }
        return text
    }

    // scale in % of vertical size (like 0.3)
    fun addIob(useForScale: Boolean, scale: Double, maxCommonIob: Double) {
        if (maxCommonIob>0.0) {
            maxY = maxCommonIob
            minY = -maxY
        } else if (useForScale) {
            maxY = max(overviewData.maxIobValueFound, maxCommonIob)
            minY = -maxY    //overviewData.maxIobValueFound
        }
        overviewData.iobScale.multiplier = maxY * scale / max(overviewData.maxIobValueFound, maxCommonIob)      //overviewData.maxIobValueFound
        addSeries(overviewData.iobSeries as FixedLineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.iobPredictions1Series as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
        addSeries(overviewData.iobPeakSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
        addHourPeak(overviewData.iobSeries as FixedLineGraphSeries<ScaledDataPoint>, overviewData.iobScale,
            rh.gac(graph.context, CoreUiR.attr.iobColor))
        //addSeries(overviewData.iobPredictions2Series)
    }

    // scale in % of vertical size (like 0.3)
    fun addAbsIob(useForScale: Boolean, scale: Double, maxCommonIob: Double) {
        if (maxCommonIob>0.0) {
            maxY = maxCommonIob
            minY = -maxY
        } else if (useForScale) {
            maxY = max(overviewData.maxIobValueFound, maxCommonIob)
            minY = -maxY    //overviewData.maxIobValueFound
        }
        overviewData.iobScale.multiplier = maxY * scale / max(overviewData.maxIobValueFound, maxCommonIob)
        addSeries(overviewData.absIobSeries as FixedLineGraphSeries<ScaledDataPoint>)
    }

    // scale in % of vertical size (like 0.3)
    fun addCob(useForScale: Boolean, scale: Double) {
        if (useForScale) {
            maxY = overviewData.maxCobValueFound
            minY = -overviewData.maxCobValueFound
        }
        overviewData.cobScale.multiplier = maxY * scale / overviewData.maxCobValueFound
        addSeries(overviewData.cobSeries as FixedLineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.cobMinFailOverSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
    }

    // scale in % of vertical size (like 0.3)
    fun addDeviations(useForScale: Boolean, scale: Double) {
        if (useForScale) {
            maxY = overviewData.maxDevValueFound
            minY = -maxY
        }
        overviewData.devScale.multiplier = maxY * scale / overviewData.maxDevValueFound
        addSeries(overviewData.deviationsSeries as BarGraphSeries<DeviationDataPoint>)
    }

    // scale in % of vertical size (like 0.3)
    fun addRatio(useForScale: Boolean, scale: Double) {
        if (useForScale) {
            maxY = 100.0 + max(overviewData.maxRatioValueFound, abs(overviewData.minRatioValueFound))
            minY = 100.0 - max(overviewData.maxRatioValueFound, abs(overviewData.minRatioValueFound))
            overviewData.ratioScale.multiplier = 1.0
            overviewData.ratioScale.shift = 100.0
        } else {
            overviewData.ratioScale.multiplier = maxY * scale / max(overviewData.maxRatioValueFound, abs(overviewData.minRatioValueFound))
            overviewData.ratioScale.shift = 0.0
        }
        addSeries(overviewData.ratioSeries as LineGraphSeries<ScaledDataPoint>)
    }

    // scale in % of vertical size (like 0.3)
    fun addDeviationSlope(useForScale: Boolean, scale: Double, isRatioScale: Boolean = false) {
        if (useForScale) {
            maxY = max(overviewData.maxFromMaxValueFound, overviewData.maxFromMinValueFound)
            minY = -maxY
        }
        var graphMaxY = maxY
        if (isRatioScale) {
            graphMaxY = maxY - 100.0
            overviewData.dsMinScale.shift = 100.0
            overviewData.dsMaxScale.shift = 100.0
        } else {
            overviewData.dsMinScale.shift = 0.0
            overviewData.dsMaxScale.shift = 0.0
        }
        overviewData.dsMaxScale.multiplier = graphMaxY * scale / overviewData.maxFromMaxValueFound
        overviewData.dsMinScale.multiplier = graphMaxY * scale / overviewData.maxFromMinValueFound
        addSeries(overviewData.dsMaxSeries as LineGraphSeries<ScaledDataPoint>)
        addSeries(overviewData.dsMinSeries as LineGraphSeries<ScaledDataPoint>)
    }

    // scale in % of vertical size (like 0.3)
    fun addNowLine(now: Long) {
        val nowPoints = arrayOf(
            DataPoint(now.toDouble(), 0.0),
            DataPoint(now.toDouble(), maxY)
        )
        addSeries(LineGraphSeries(nowPoints).also {
            it.isDrawDataPoints = false
            // custom paint to make a dotted line
            it.setCustomPaint(Paint().also { paint ->
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                paint.pathEffect = DashPathEffect(floatArrayOf(10f, 20f), 0f)
                paint.color = rh.gac(graph.context, app.aaps.core.ui.R.attr.dotLineColor)
            })
        })
    }

    // scale in % of vertical size (like 0.3)
    fun addVarSens(useForScale: Boolean, scale: Double) {
        if (useForScale) {
            maxY = overviewData.maxVarSensValueFound
            minY = overviewData.minVarSensValueFound
        }
        overviewData.varSensScale.multiplier = maxY * scale / overviewData.maxVarSensValueFound
        addSeries(overviewData.varSensSeries as LineGraphSeries<ScaledDataPoint>)
    }

    fun setNumVerticalLabels() {
        graph.gridLabelRenderer.numVerticalLabels = max(3, if (units == GlucoseUnit.MGDL) (maxY / 40 + 1).toInt() else (maxY / 2 + 1).toInt())
    }

    fun formatAxis(fromTime: Long, endTime: Long) {
        graph.viewport.setMaxX(endTime.toDouble())
        graph.viewport.setMinX(fromTime.toDouble())
        graph.viewport.isXAxisBoundsManual = true
        // HH:mm: GraphView even-spaces these 7 ticks across a rolling window, so they are rarely
        // on the clock hour. "HH" alone printed 09 on a 09:18 tick and made every BGL look ~15-20
        // min early. Minutes on the label match the actual X.
        graph.gridLabelRenderer.labelFormatter = TimeAsXAxisLabelFormatter(
            "HH:mm",
            fromTime = fromTime,
            endTime = endTime,
            numHorizontalLabels = 7,
            // All 7 ticks now show: instead of hiding the 2nd and 6th to avoid collisions, the time labels
            // (only) are drawn smaller via horizontalTextScale below, and whole hours print as "10", not "10:00".
            hideTickIndices = emptySet(),
            displayTimeZone = displayTimeZone
        )
        graph.gridLabelRenderer.horizontalTextScale = 0.75f
        graph.gridLabelRenderer.numHorizontalLabels = 7 // only 7 because of the space
    }

    private fun addSeries(s: Series<*>) = series.add(s)

    // Tap listeners are set after the old series are removed (2026-10-21). `removeAllSeries()` clears the listener of
    // every series still on the graph, and most series are the same objects from one redraw to the next, so a listener
    // set before `performUpdate()` was wiped at once. That is why the UKF raw tap did nothing.
    private val pendingTaps = mutableListOf<() -> Unit>()

    private fun onTap(set: () -> Unit) {
        pendingTaps.add(set)
    }

    private fun ukfLineTap(line: LineGraphSeries<DataPoint>) = onTap {
        line.setOnDataPointTapListener { _, dataPoint ->
            val earlier = line.getValues(dataPoint.x - 17.5 * 60_000, dataPoint.x).asSequence().toList()
            showLineTap(rh.gs(R.string.graph_line_ukf_raw), dataPoint, earlier)
        }
    }

    // "UKF raw = 6.4  Δ-0.05  09:46". Without an earlier point for the change, the value and time only.
    private fun showLineTap(name: String, dataPoint: DataPointInterface, earlier: List<DataPointInterface>) {
        val mgdl = units == GlucoseUnit.MGDL
        val value = if (mgdl) decimalFormatter.to0Decimal(dataPoint.y) else decimalFormatter.to1Decimal(dataPoint.y)
        val time = graphTime(dataPoint.x.toLong())
        val change = ukfShortDelta(dataPoint, earlier)
        val text = if (change == null) rh.gs(R.string.graph_line_tap_no_delta, name, value, time)
        else rh.gs(R.string.graph_line_tap, name, value, if (mgdl) decimalFormatter.to1Decimal(change) else decimalFormatter.to2Decimal(change), time)
        ToastUtils.infoToast(graph.context, text)
    }

    fun applyFontScale(scale: Float) {
        val scaled = (18 * scale).toInt()
        series.filterIsInstance<PointsWithLabelGraphSeries<*>>().forEach { it.setSpSize(scaled) }
    }

    fun performUpdate() {
        // clear old data - use removeAllSeries() to properly detach GraphView from series
        graph.removeAllSeries()
        pendingTaps.forEach { it() }
        pendingTaps.clear()

        // add pre calculated series
        for (s in series) {
            if (!s.isEmpty) {
                s.onGraphViewAttached(graph)
                graph.series.add(s)
            }
        }
        var step = 1.0
        if (maxY < 1) step = 0.1
        val top = Round.ceilTo(maxY, step)
        val bottom = Round.floorTo(minY, step)
        graph.viewport.setMaxY(top)
        graph.viewport.setMinY(bottom)
        // The hanging basal: 0 at the top edge, the highest basal HANGING_BASAL_SHARE of the height down from it
        hangingBasal?.let { (scale, maxBasal) ->
            scale.shift = top
            scale.multiplier = -HANGING_BASAL_SHARE * (top - bottom) / maxBasal
        }
        hangingBasal = null
        graph.viewport.isYAxisBoundsManual = true

        // draw it
        graph.onDataChanged(false, false)
        series.clear()
    }

    fun addHeartRate(useForScale: Boolean, scale: Double) {
        val maxHR = (overviewData.heartRateGraphSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>).highestValueY
        if (useForScale) {
            minY = 30.0
            maxY = maxHR
        }
        addSeries(overviewData.heartRateGraphSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
        overviewData.heartRateScale.multiplier = maxY * scale / maxHR
    }

    fun addSteps(useForScale: Boolean, scale: Double) {
        val maxSteps = (overviewData.stepsCountGraphSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>).highestValueY
        if (useForScale) {
            minY = 0.0
            maxY = maxSteps
        }
        addSeries(overviewData.stepsCountGraphSeries as PointsWithLabelGraphSeries<DataPointWithLabelInterface>)
        overviewData.stepsForScale.multiplier = maxY * scale / maxSteps
    }

    // S5, S15, S30 and S60 as four lines (CharType.STEPS_LINES, 2026-10-18). On its own the axis runs 0 to the highest S60;
    // next to other series the lines are scaled to [scale] of the graph height.
    fun addStepsLines(useForScale: Boolean, scale: Double) {
        val maxSteps = overviewData.maxStepsLinesValue
        if (useForScale) {
            minY = 0.0
            maxY = maxSteps
        }
        val line60 = overviewData.stepsLine60Series as LineGraphSeries<ScaledDataPoint>
        val line30 = overviewData.stepsLine30Series as LineGraphSeries<ScaledDataPoint>
        val line15 = overviewData.stepsLine15Series as LineGraphSeries<ScaledDataPoint>
        val line5 = overviewData.stepsLine5Series as LineGraphSeries<ScaledDataPoint>
        onTap {
            (graph as? GraphViewWithCleanup)?.onPlotTap = { timestamp ->
                val samples = listOf(
                    R.string.steps_lines_s5 to line5,
                    R.string.steps_lines_s15 to line15,
                    R.string.steps_lines_s30 to line30,
                    R.string.steps_lines_s60 to line60
                ).mapNotNull { (label, line) ->
                    val point = line.getValues(graph.viewport.getMinX(false), graph.viewport.getMaxX(false))
                        .asSequence().minByOrNull { abs(it.x - timestamp) }
                    point?.let {
                        rh.gs(R.string.graph_steps_line_tap, rh.gs(label), it.rawValue.toInt(), MasterGraphTime.dateAndTimeString(graph.context, dateUtil, it.x.toLong(), displayTimeZone))
                    }
                }
                if (samples.isNotEmpty()) OKDialog.show(graph.context, rh.gs(R.string.steps_shortname), samples.joinToString("\n"))
            }
        }
        addSeries(line60)
        addSeries(line30)
        addSeries(line15)
        addSeries(line5)
        overviewData.stepsLinesScale.multiplier = maxY * scale / maxSteps
    }

    // AutoISF interim data
    fun addAcceIsf(useForScale: Boolean, scale: Double, useCommonFactor: Boolean,  maxCommonFactor: Double) {
        if (useCommonFactor) {
            maxY = maxCommonFactor
            minY = 2.0 - maxY
        } else if (useForScale) {
            maxY = max(overviewData.maxAcceIsfValueFound, maxCommonFactor)
            minY = 2.0 - maxY
        }
        if (maxY == 1.0) { maxY += 1.0e-6 }
        if (minY == 1.0) { minY -= 1.0e-6 }
        //aapsLogger.debug ( "addAcceIsf -  maxY: $maxY, minY: $minY, useForScale: $useForScale, maxCommonFactor: $maxCommonFactor")
        overviewData.acceIsfScale.multiplier = maxY * scale / max(overviewData.maxAcceIsfValueFound, maxCommonFactor)
        addSeries(overviewData.acceIsfSeries as LineGraphSeries<ScaledDataPoint>)
    }

    fun addBgIsf(useForScale: Boolean, scale: Double,useCommonFactor: Boolean,  maxCommonFactor: Double) {
        if (useCommonFactor) {
            maxY = maxCommonFactor
            minY = 2.0 - maxY
        } else if (useForScale) {
            maxY = max(overviewData.maxBgIsfValueFound,  maxCommonFactor)
            minY = 2.0 - maxY
        }
        if (maxY == 1.0) { maxY += 1.0e-6 }
        if (minY == 1.0) { minY -= 1.0e-6 }
        //aapsLogger.debug ( "addBgIsf - maxY: $maxY, minY: $minY, useForScale: $useForScale, maxCommonFactor: $maxCommonFactor")
        overviewData.bgIsfScale.multiplier = maxY * scale / max(overviewData.maxBgIsfValueFound ,maxCommonFactor)
        addSeries(overviewData.bgIsfSeries as LineGraphSeries<ScaledDataPoint>)
    }

    fun addPpIsf(useForScale: Boolean, scale: Double, useCommonFactor: Boolean,  maxCommonFactor: Double) {
        if (useCommonFactor) {
            maxY = maxCommonFactor
            minY = 2.0 - maxY
        } else if (useForScale) {
            maxY = max(overviewData.maxPpIsfValueFound,  maxCommonFactor)
            minY = 2.0 - maxY
        }
        if (maxY == 1.0) { maxY += 1.0e-6 }
        if (minY == 1.0) { minY -= 1.0e-6 }
        //aapsLogger.debug ( "addPpIsf - maxY: $maxY, minY: $minY, useForScale: $useForScale, maxCommonFactor: $maxCommonFactor")
        overviewData.ppIsfScale.multiplier = maxY * scale / max(overviewData.maxPpIsfValueFound, maxCommonFactor)
        addSeries(overviewData.ppIsfSeries as LineGraphSeries<ScaledDataPoint>)
    }

    fun addDuraIsf(useForScale: Boolean, scale: Double, useCommonFactor: Boolean,  maxCommonFactor: Double) {
        if (useCommonFactor) {
            maxY = maxCommonFactor
            minY = 2.0 - maxY
        } else if (useForScale) {
            maxY = max(overviewData.maxDuraIsfValueFound,  maxCommonFactor)
            minY = 2.0 - maxY
        }
        if (maxY == 1.0) { maxY += 1.0e-6 }
        if (minY == 1.0) { minY -= 1.0e-6 }
        //aapsLogger.debug ( "addDuraIsf - maxY: $maxY, minY: $minY, useForScale: $useForScale, maxCommonFactor: $maxCommonFactor")
        overviewData.duraIsfScale.multiplier = maxY * scale / max(overviewData.maxDuraIsfValueFound, maxCommonFactor)
        addSeries(overviewData.duraIsfSeries as LineGraphSeries<ScaledDataPoint>)
    }

    fun addFinalIsf(useForScale: Boolean, scale: Double, useCommonFactor: Boolean,  maxCommonFactor: Double) {
        if (useCommonFactor) {
            maxY = maxCommonFactor
            minY = 2.0 - maxY
        } else if (useForScale) {
            maxY = max(overviewData.maxFinalIsfValueFound, maxCommonFactor)
            minY = 2.0 - maxY
        }
        if (maxY == 1.0) { maxY += 1.0e-6 }
        if (minY == 1.0) { minY -= 1.0e-6 }
        //aapsLogger.debug ( "addFinalIsf - maxY: $maxY, minY: $minY, useForScale: $useForScale, maxCommonFactor: $maxCommonFactor")
        overviewData.finalIsfScale.multiplier = maxY * scale / max(overviewData.maxFinalIsfValueFound, maxCommonFactor)
        addSeries(overviewData.finalIsfSeries as LineGraphSeries<ScaledDataPoint>)
    }

}
