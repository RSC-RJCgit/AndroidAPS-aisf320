package app.aaps.plugins.main.general.overview

import android.content.Context
import androidx.annotation.AttrRes
import androidx.annotation.DrawableRes
import app.aaps.core.data.model.GV
import app.aaps.core.data.time.T
import app.aaps.core.graph.data.BarGraphSeries
import app.aaps.core.graph.data.DataPointWithLabelInterface
import app.aaps.core.graph.data.DeviationDataPoint
import app.aaps.core.graph.data.FixedLineGraphSeries
import app.aaps.core.graph.data.LineGraphSeries
import app.aaps.core.graph.data.PointsWithLabelGraphSeries
import app.aaps.core.graph.data.RunningModeDataPoint
import app.aaps.core.graph.data.ScaledDataPoint
import app.aaps.core.graph.data.StepsDataPoint
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.graph.Scale
import app.aaps.core.interfaces.graph.SeriesData
import app.aaps.core.interfaces.overview.OverviewData
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.R
import app.aaps.core.objects.extensions.convertedToPercent
import app.aaps.core.objects.extensions.isInProgress
import app.aaps.core.objects.extensions.toStringFull
import app.aaps.core.objects.extensions.toStringShort
import com.jjoe64.graphview.series.DataPoint
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OverviewDataImpl @Inject constructor(
    private val rh: ResourceHelper,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val activePlugin: ActivePlugin,
    private val profileFunction: ProfileFunction,
    private val persistenceLayer: PersistenceLayer,
    private val processedTbrEbData: ProcessedTbrEbData
) : OverviewData {

    override var rangeToDisplay = 6 // for graph
    override var toTime: Long = 0
    override var fromTime: Long = 0
    override var endTime: Long = 0

    override fun reset() {
        pumpStatus = ""
        calcProgressPct = 100
        bgReadingsArray = ArrayList()
        maxBgValue = Double.MIN_VALUE
        bucketedGraphSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        bgReadingGraphSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        predictionsGraphSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        baseBasalGraphSeries = LineGraphSeries<ScaledDataPoint>()
        tempBasalGraphSeries = LineGraphSeries<ScaledDataPoint>()
        tempBasalAcceIsfSeries = LineGraphSeries<ScaledDataPoint>()
        tempBasalBgIsfSeries = LineGraphSeries<ScaledDataPoint>()
        tempBasalPpIsfSeries = LineGraphSeries<ScaledDataPoint>()
        tempBasalDuraIsfSeries = LineGraphSeries<ScaledDataPoint>()
        basalLineGraphSeries = LineGraphSeries<ScaledDataPoint>()
        absoluteBasalGraphSeries = LineGraphSeries<ScaledDataPoint>()
        temporaryTargetSeries = LineGraphSeries<DataPoint>()
        runningModesSeries = PointsWithLabelGraphSeries< RunningModeDataPoint>()
        maxIAValue = 0.0
        activitySeries = FixedLineGraphSeries<ScaledDataPoint>()
        activityPredictionSeries = FixedLineGraphSeries<ScaledDataPoint>()
        activityPeakSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        maxCarbAbsorptionValue = 0.0
        carbAbsorptionSeries = FixedLineGraphSeries<ScaledDataPoint>()
        maxCarbModelValue = 0.0
        carbModelSeries = FixedLineGraphSeries<ScaledDataPoint>()
        carbModelPeakSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        maxUamCarbImpactValue = 0.0
        uamCarbImpactSeries = FixedLineGraphSeries<ScaledDataPoint>()
        maxCombinedCarbsValue = 0.0
        combinedCarbsSeries = FixedLineGraphSeries<ScaledDataPoint>()
        combinedCarbsPeakSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        maxBgParabolaValue = 280.0
        bgParabolaSeries = FixedLineGraphSeries<ScaledDataPoint>()
        bgParabolaPredictionSeries = FixedLineGraphSeries<ScaledDataPoint>()
        maxIobValueFound = Double.MIN_VALUE
        iobSeries = FixedLineGraphSeries<ScaledDataPoint>()
        absIobSeries = FixedLineGraphSeries<ScaledDataPoint>()
        iobPredictions1Series = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        iobPeakSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        iobPeakMainSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        //iobPredictions2Series = PointsWithLabelGraphSeries()
        maxBGIValue = Double.MIN_VALUE
        minusBgiSeries = FixedLineGraphSeries<ScaledDataPoint>()
        minusBgiHistSeries = FixedLineGraphSeries<ScaledDataPoint>()
        maxCobValueFound = Double.MIN_VALUE
        cobSeries = FixedLineGraphSeries<ScaledDataPoint>()
        cobMinFailOverSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        maxDevValueFound = Double.MIN_VALUE
        deviationsSeries = BarGraphSeries<DeviationDataPoint>()
        maxRatioValueFound = 5.0                    //even if sens data equals 0 for all the period, minimum scale is between 95% and 105%
        minRatioValueFound = -maxRatioValueFound
        ratioSeries = LineGraphSeries<ScaledDataPoint>()
        maxFromMaxValueFound = Double.MIN_VALUE
        maxFromMinValueFound = Double.MIN_VALUE
        dsMaxSeries = LineGraphSeries<ScaledDataPoint>()
        dsMinSeries = LineGraphSeries<ScaledDataPoint>()
        maxTreatmentsValue = 0.0
        treatmentsSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        smbLabelSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        smbStackTotalSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        insulinIntervalTotalSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        insulinColumnSeries = emptyList()
        maxEpsValue = 0.0
        epsSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        maxTherapyEventValue = 0.0
        therapyEventSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        noteEventSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        noteArrowheadSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        rawBgSeries = emptyList()
        rawBgSmoothedSeries = LineGraphSeries<DataPoint>()
        libreSpecialPreUkfSeries = LineGraphSeries<DataPoint>()
        libreSpecialFromUkf1Series = LineGraphSeries<DataPoint>()
        rawBgSmoothedSeriesGraph5 = LineGraphSeries<DataPoint>()
        libreSpecialPreUkfSeriesGraph5 = LineGraphSeries<DataPoint>()
        libreSpecialFromUkf1SeriesGraph5 = LineGraphSeries<DataPoint>()
        noisyBgDeltaSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        ukfDeltaSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        a1DeltaSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        hpSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        targetOffsetDuTSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        targetOffsetDuTGraph1Series = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        isfWeightsRowSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        stepsStackedSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        stepsExtraSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        isfIndicesSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        heartRateGraphSeries = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
        stepsCountGraphSeries = PointsWithLabelGraphSeries<StepsDataPoint>()
        maxStepsLinesValue = 0.0
        stepsLine5Series = LineGraphSeries<ScaledDataPoint>()
        stepsLine15Series = LineGraphSeries<ScaledDataPoint>()
        stepsLine30Series = LineGraphSeries<ScaledDataPoint>()
        stepsLine60Series = LineGraphSeries<ScaledDataPoint>()
        maxVarSensValueFound = 200.0
        minVarSensValueFound = 50.0
        varSensSeries = LineGraphSeries<ScaledDataPoint>()
        // AutoISF interim results
        maxAcceIsfValueFound = 1.5
        minAcceIsfValueFound = 0.5
        acceIsfSeries = LineGraphSeries<ScaledDataPoint>()
        maxBgIsfValueFound = 1.5
        minBgIsfValueFound = 0.5
        bgIsfSeries = LineGraphSeries<ScaledDataPoint>()
        maxPpIsfValueFound = 1.5
        minPpIsfValueFound = 0.5
        ppIsfSeries = LineGraphSeries<ScaledDataPoint>()
        maxDuraIsfValueFound = 1.5
        minDuraIsfValueFound = 0.5
        duraIsfSeries = LineGraphSeries<ScaledDataPoint>()
        maxFinalIsfValueFound = 1.5
        minFinalIsfValueFound = 0.5
        finalIsfSeries = LineGraphSeries<ScaledDataPoint>()

        maxIobThValueFound = 0.0
        minIobThValueFound = 0.0
        iobThSeries = LineGraphSeries<ScaledDataPoint>()
        bottomSmbSeries = LineGraphSeries<ScaledDataPoint>()
        bottomAcceWtSeries = LineGraphSeries<ScaledDataPoint>()
        bottomPpWtSeries = LineGraphSeries<ScaledDataPoint>()
        bottomProfileBasalSeries = LineGraphSeries<ScaledDataPoint>()
        bottomInsReqSeries = LineGraphSeries<ScaledDataPoint>()
        topBandRangeLabels = emptyList()
        topBandRawValues = emptyList()
    }

    override fun initRange() {
        rangeToDisplay = preferences.get(IntNonKey.RangeToDisplay)

        // True rolling window ending at "now" (rounded UP to the next 1-minute mark, plus the same
        // small GraphView-rounding pad the previous version used) -- NOT the next full clock hour.
        //
        // Previously toTime was anchored to the next full clock hour (e.g. 15:00 for anything requested
        // just after 14:00), so the visible window stayed FIXED for the entire clock hour rather than
        // rolling with "now": at HH:01 almost the whole window was empty (no data exists yet for the
        // other ~59 minutes), and the instant the clock reached the next hour the window jumped forward
        // a full hour, instantly dropping the ~59 minutes of context that had been visible a moment
        // before. On the 1h scale this meant recent-data visibility could shrink to almost nothing right
        // after an hour boundary — confirmed 2026-09-13 per user report — and the same reset happened,
        // proportionally less severely, on every other scale (3h/6h/12h/18h/24h) too. Rounding to 5
        // minutes instead of a full hour (this file's first fix, same day) kept the original design's
        // intent (round numbers, so the window doesn't visibly jitter left/right by a few seconds on
        // every refresh) while shrinking the worst-case reset gap from up to 59 minutes down to at most
        // 5 -- but OverviewFragment.updateGraph() (called from the 60-second refreshLoop, see that
        // file's own doc comment) re-anchors this window every 60 seconds regardless, so nothing was
        // actually relying on a 5-minute rounding grid to avoid jitter -- a 1-minute grid matches that
        // refresh cadence exactly and still doesn't jitter. On the 1h scale a reserved-for-the-future
        // margin of up to 5 minutes is ~8% of the visible width and reads as the graph going "mostly
        // blank" right after each redraw until real data catches up to it — confirmed 2026-09-13 per a
        // second, same-day user report specifically about the 1h view. Rounding to 1 minute cuts that
        // worst-case blank margin down to at most 1 minute (~1.7% of a 1h window), without reintroducing
        // any of the old full-hour reset behaviour.
        val nowMs = System.currentTimeMillis()
        val roundingGridMs = T.mins(1).msecs()
        val roundedUpToNow = ((nowMs / roundingGridMs) + 1) * roundingGridMs

        toTime = roundedUpToNow + 100000 // a little bit more to avoid wrong rounding - GraphView specific
        fromTime = toTime - T.hours(rangeToDisplay.toLong()).msecs()
        // endTime matches toTime here (PRE off). OverviewFragment.extendEndTimeForPredictions()
        // may push endTime up to 1h past toTime when PRE is on, without moving fromTime.
        endTime = toTime
    }

    /*
     * PUMP STATUS
     */

    override var pumpStatus: String = ""

    /*
     * CALC PROGRESS
     */

    override var calcProgressPct: Int = 100

    /*
    * TEMPORARY BASAL
    */

    override fun temporaryBasalText(): String =
        profileFunction.getProfile()?.let { profile ->
            var temporaryBasal = processedTbrEbData.getTempBasalIncludingConvertedExtended(dateUtil.now())
            if (temporaryBasal?.isInProgress == false) temporaryBasal = null
            temporaryBasal?.let { rh.gs(app.aaps.plugins.main.R.string.temp_basal_overview_short_name) + " " + it.toStringShort(rh) }
                ?: rh.gs(app.aaps.core.ui.R.string.pump_base_basal_rate, profile.getBasal())
        } ?: rh.gs(app.aaps.core.ui.R.string.value_unavailable_short)

    override fun temporaryBasalDialogText(): String =
        profileFunction.getProfile()?.let { profile ->
            processedTbrEbData.getTempBasalIncludingConvertedExtended(dateUtil.now())?.let { temporaryBasal ->
                "${rh.gs(app.aaps.core.ui.R.string.base_basal_rate_label)}: ${rh.gs(app.aaps.core.ui.R.string.pump_base_basal_rate, profile.getBasal())}" +
                    "\n" + rh.gs(app.aaps.core.ui.R.string.tempbasal_label) + ": " + temporaryBasal.toStringFull(profile, dateUtil, rh)
            }
                ?: "${rh.gs(app.aaps.core.ui.R.string.base_basal_rate_label)}: ${rh.gs(app.aaps.core.ui.R.string.pump_base_basal_rate, profile.getBasal())}"
        } ?: rh.gs(app.aaps.core.ui.R.string.value_unavailable_short)

    @DrawableRes override fun temporaryBasalIcon(): Int =
        profileFunction.getProfile()?.let { profile ->
            processedTbrEbData.getTempBasalIncludingConvertedExtended(dateUtil.now())?.let { temporaryBasal ->
                val percentRate = temporaryBasal.convertedToPercent(dateUtil.now(), profile)
                when {
                    percentRate > 100 -> R.drawable.ic_cp_basal_tbr_high
                    percentRate < 100 -> R.drawable.ic_cp_basal_tbr_low
                    else              -> R.drawable.ic_cp_basal_no_tbr
                }
            }
        } ?: R.drawable.ic_cp_basal_no_tbr

    @AttrRes override fun temporaryBasalColor(context: Context?): Int =
        processedTbrEbData.getTempBasalIncludingConvertedExtended(dateUtil.now())?.let {
            rh.gac(context, app.aaps.core.ui.R.attr.basal)
        } ?: rh.gac(context, app.aaps.core.ui.R.attr.defaultTextColor)

    /*
     * EXTENDED BOLUS
    */

    override fun extendedBolusText(): String =
        persistenceLayer.getExtendedBolusActiveAt(dateUtil.now())?.let { extendedBolus ->
            if (!extendedBolus.isInProgress(dateUtil)) ""
            else if (!activePlugin.activePump.isFakingTempsByExtendedBoluses) rh.gs(app.aaps.core.ui.R.string.pump_base_basal_rate, extendedBolus.rate)
            else ""
        } ?: ""

    override fun extendedBolusDialogText(): String =
        persistenceLayer.getExtendedBolusActiveAt(dateUtil.now())?.toStringFull(dateUtil, rh) ?: ""

    /*
     * Graphs
     */

    override var bgReadingsArray: List<GV> = ArrayList()
    override var maxBgValue = Double.MIN_VALUE
    override var bucketedGraphSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var bgReadingGraphSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var predictionsGraphSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()

    override val basalScale = Scale()
    override var baseBasalGraphSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var tempBasalGraphSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var tempBasalAcceIsfSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var tempBasalBgIsfSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var tempBasalPpIsfSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var tempBasalDuraIsfSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var basalLineGraphSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var absoluteBasalGraphSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()

    override var temporaryTargetSeries: SeriesData = LineGraphSeries<DataPoint>()
    override var runningModesSeries: SeriesData = PointsWithLabelGraphSeries< RunningModeDataPoint>()
    override var maxIAValue = 0.0
    override val actScale = Scale()
    override var activitySeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var activityPredictionSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var activityPeakSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var maxCarbAbsorptionValue = 0.0
    override val carbAbsorptionScale = Scale()
    override var carbAbsorptionSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var maxCarbModelValue = 0.0
    override val carbModelScale = Scale()
    override var carbModelSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var carbModelPeakSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var maxUamCarbImpactValue = 0.0
    override val uamCarbImpactScale = Scale()
    override var uamCarbImpactSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var maxCombinedCarbsValue = 0.0
    override val combinedCarbsScale = Scale()
    override var combinedCarbsSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var combinedCarbsPeakSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()

    override var maxBgParabolaValue = 0.0
    override val bgParabolaScale = Scale()
    override var bgParabolaSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var bgParabolaPredictionSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()

    override var maxEpsValue = 0.0
    override val epsScale = Scale()
    override var epsSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var maxTreatmentsValue = 0.0
    override var treatmentsSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var smbLabelSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var smbStackTotalSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    @Volatile override var overviewResumed = false
    override var insulinIntervalTotalSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override val insulinColumnScale = Scale()
    override var insulinColumnSeries: List<SeriesData> = emptyList()
    override var maxTherapyEventValue = 0.0
    override var therapyEventSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var noteEventSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var noteArrowheadSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()

    override var maxIobThValueFound = Double.MIN_VALUE
    override var minIobThValueFound = 0.0
    override val iobThScale = Scale()
    override var iobThSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override val bottomHalfScale = Scale()
    override var bottomSmbSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var bottomAcceWtSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var bottomPpWtSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var bottomProfileBasalSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var bottomInsReqSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var topBandRangeLabels: List<String> = emptyList()
    override var topBandRawValues: List<List<Pair<Long, Double>>> = emptyList()

    override var maxIobValueFound = Double.MIN_VALUE
    override val iobScale = Scale()
    override var iobSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var absIobSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var iobPredictions1Series: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var iobPeakSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var iobPeakMainSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()

    override var maxBGIValue = Double.MIN_VALUE
    override val bgiScale = Scale()
    override var minusBgiSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var minusBgiHistSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()

    override var maxCobValueFound = Double.MIN_VALUE
    override val cobScale = Scale()
    override var cobSeries: SeriesData = FixedLineGraphSeries<ScaledDataPoint>()
    override var cobMinFailOverSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()

    override var maxDevValueFound = Double.MIN_VALUE
    override val devScale = Scale()
    override var deviationsSeries: SeriesData = BarGraphSeries<DeviationDataPoint>()

    override var maxRatioValueFound = 5.0                    //even if sens data equals 0 for all the period, minimum scale is between 95% and 105%
    override var minRatioValueFound = -maxRatioValueFound
    override val ratioScale = Scale()
    override var ratioSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()

    override var maxFromMaxValueFound = Double.MIN_VALUE
    override var maxFromMinValueFound = Double.MIN_VALUE
    override val dsMaxScale = Scale()
    override val dsMinScale = Scale()
    override var dsMaxSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var dsMinSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var rawBgSeries: List<SeriesData> = emptyList()
    override var rawBgSmoothedSeries: SeriesData = LineGraphSeries<DataPoint>()
    override var libreSpecialPreUkfSeries: SeriesData = LineGraphSeries<DataPoint>()
    override var libreSpecialFromUkf1Series: SeriesData = LineGraphSeries<DataPoint>()
    override var rawBgSmoothedSeriesGraph5: SeriesData = LineGraphSeries<DataPoint>()
    override var libreSpecialPreUkfSeriesGraph5: SeriesData = LineGraphSeries<DataPoint>()
    override var libreSpecialFromUkf1SeriesGraph5: SeriesData = LineGraphSeries<DataPoint>()
    override var noisyBgDeltaSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var ukfDeltaSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var a1DeltaSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var hpSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var targetOffsetDuTSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var targetOffsetDuTGraph1Series: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var isfWeightsRowSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var stepsStackedSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var stepsExtraSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var isfIndicesSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var heartRateScale = Scale()
    override var heartRateGraphSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var stepsForScale = Scale()
    override var stepsCountGraphSeries: SeriesData = PointsWithLabelGraphSeries<DataPointWithLabelInterface>()
    override var stepsLinesScale = Scale()
    override var maxStepsLinesValue = 0.0
    override var stepsLine5Series: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var stepsLine15Series: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var stepsLine30Series: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var stepsLine60Series: SeriesData = LineGraphSeries<ScaledDataPoint>()


    override var maxAcceIsfValueFound = 1.5
    override var minAcceIsfValueFound = 0.5
    override val acceIsfScale = Scale()
    override var acceIsfSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var maxBgIsfValueFound = 1.5
    override var minBgIsfValueFound = 0.5
    override val bgIsfScale = Scale()
    override var bgIsfSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var maxPpIsfValueFound = 1.5
    override var minPpIsfValueFound = 0.5
    override val ppIsfScale = Scale()
    override var ppIsfSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var maxDuraIsfValueFound = 1.5
    override var minDuraIsfValueFound = 0.5
    override val duraIsfScale = Scale()
    override var duraIsfSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
    override var maxFinalIsfValueFound = 1.5
    override var minFinalIsfValueFound = 0.5
    override val finalIsfScale = Scale()
    override var finalIsfSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()

    override var maxVarSensValueFound = 200.0
    override var minVarSensValueFound = 50.0
    override val varSensScale = Scale()
    override var varSensSeries: SeriesData = LineGraphSeries<ScaledDataPoint>()
}
