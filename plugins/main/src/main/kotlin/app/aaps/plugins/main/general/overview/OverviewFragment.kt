package app.aaps.plugins.main.general.overview

import app.aaps.core.keys.time.AppTimeZone
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.AnimationDrawable
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View.OnLongClickListener
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.core.text.toSpanned
import androidx.recyclerview.widget.LinearLayoutManager
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.graph.data.GraphViewWithCleanup
import app.aaps.core.graph.data.PointsWithLabelGraphSeries
import app.aaps.core.graph.data.SIMPLE_BG_GRAPH_HEIGHT_DP
import app.aaps.core.graph.data.SIMPLE_IOB_GRAPH_HEIGHT_DP
import app.aaps.core.graph.data.SIMPLE_SECONDARY_GRAPH_HEIGHT_DP
import app.aaps.core.interfaces.aps.ProfileRoleSynchronizer
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.aps.GlucoseStatusAutoIsf
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.automation.AutomationStateInterface
import app.aaps.core.interfaces.bgQualityCheck.BgQualityCheck
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.nsclient.NSSettingsStatus
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.nsclient.UploaderBatteryEstimate
import app.aaps.core.interfaces.overview.LastBgData
import app.aaps.core.interfaces.overview.Overview
import app.aaps.core.interfaces.overview.OverviewData
import app.aaps.core.interfaces.overview.OverviewMenus
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpStatusProvider
import app.aaps.core.interfaces.pump.defs.determineCorrectBolusStepSize
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventAcceptOpenLoopChange
import app.aaps.core.interfaces.rx.events.EventAutoIsfDirectTtCode
import app.aaps.core.interfaces.rx.events.EventBucketedDataCreated
import app.aaps.core.interfaces.rx.events.EventEffectiveProfileSwitchChanged
import app.aaps.core.interfaces.rx.events.EventExtendedBolusChange
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventMjUserAction
import app.aaps.core.interfaces.rx.events.EventMobileToWear
import app.aaps.core.interfaces.rx.events.EventNewOpenLoopNotification
import app.aaps.core.interfaces.rx.events.EventPreferenceChange
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.rx.events.EventRunningModeChange
import app.aaps.core.interfaces.rx.events.EventScale
import app.aaps.core.interfaces.rx.events.EventSteroidUserAction
import app.aaps.core.interfaces.rx.events.EventTempBasalChange
import app.aaps.core.interfaces.rx.events.EventTempTargetChange
import app.aaps.core.interfaces.rx.events.EventUpdateOverviewCalcProgress
import app.aaps.core.interfaces.rx.events.EventUpdateOverviewGraph
import app.aaps.core.interfaces.rx.events.EventUpdateOverviewIobCob
import app.aaps.core.interfaces.rx.events.EventUpdateOverviewSensitivity
import app.aaps.core.interfaces.rx.events.EventWearUpdateTiles
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.source.DexcomBoyda
import app.aaps.core.interfaces.source.XDripSource
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.interfaces.utils.NoteTimestampAllocator
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.interfaces.workflow.CalculationWorkflow
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.LongKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.readTier
import app.aaps.core.keys.tierSummary
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.extensions.directionToIcon
import app.aaps.core.objects.extensions.displayText
import app.aaps.core.objects.extensions.round
import app.aaps.core.objects.graph.MasterGraphTime
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.objects.wizard.BolusWizard
import app.aaps.core.objects.wizard.QuickWizard
import app.aaps.core.objects.wizard.QuickWizardEntry
import app.aaps.core.objects.wizard.WizardDropTrendCaution
import app.aaps.core.objects.wizard.WizardRecentEntry
import app.aaps.core.ui.dialogs.OKDialog
import app.aaps.core.ui.elements.SingleClickButton
import app.aaps.core.ui.extensions.runOnUiThread
import app.aaps.core.ui.extensions.toVisibility
import app.aaps.core.ui.extensions.toVisibilityKeepSpace
import app.aaps.core.ui.toast.ToastUtils
import app.aaps.core.ui.UIRunnable
import app.aaps.plugins.main.databinding.DialogQuickWizardMaxBolusBinding
import app.aaps.plugins.main.databinding.OverviewFragmentBinding
import app.aaps.plugins.main.general.overview.graphData.DayNavStripView
import app.aaps.plugins.main.general.overview.graphData.GraphData
import app.aaps.plugins.main.general.overview.graphData.stepsLinesLabel
import app.aaps.plugins.main.general.overview.keys.OverviewStringKey
import app.aaps.plugins.main.general.overview.notifications.events.EventUpdateOverviewNotification
import app.aaps.plugins.main.general.overview.notifications.NotificationStore
import app.aaps.plugins.main.general.overview.ui.StatusLightHandler
import app.aaps.plugins.main.R
import app.aaps.plugins.main.skins.SkinProvider
import com.jjoe64.graphview.GraphView
import com.google.android.material.datepicker.MaterialDatePicker
import dagger.android.support.DaggerFragment
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.kotlin.plusAssign
import java.util.Calendar
import java.util.concurrent.TimeUnit
import java.util.Locale
import javax.inject.Inject
import javax.inject.Provider
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.json.JSONObject

/** Set once the overview has put the graphs on Simple after this app start (2026-11-27, per explicit request). Process-wide. */
private var simpleGraphsChosenAtAppStart = false

// 2026-12-26, per explicit request: the three lists are numbered through, so List 2 goes on where List 1 stops and
// List 3 goes on where List 2 stops. The same numbers as v4 (AutoIsfListSettings), so a row reads the same in both.
private const val LIST2_FIRST_NUMBER = 39
private const val LIST3_FIRST_NUMBER = 75

class OverviewFragment : DaggerFragment(), View.OnClickListener, OnLongClickListener {

    @Inject lateinit var aapsLogger: AAPSLogger
    @Inject lateinit var aapsSchedulers: AapsSchedulers
    @Inject lateinit var preferences: Preferences
    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var rh: ResourceHelper
    @Inject lateinit var profileFunction: ProfileFunction
    @Inject lateinit var profileUtil: ProfileUtil
    @Inject lateinit var constraintChecker: ConstraintsChecker
    @Inject lateinit var statusLightHandler: StatusLightHandler
    @Inject lateinit var processedDeviceStatusData: ProcessedDeviceStatusData
    @Inject lateinit var nsSettingsStatus: NSSettingsStatus
    @Inject lateinit var loop: Loop
    @Inject lateinit var activePlugin: ActivePlugin
    @Inject lateinit var iobCobCalculator: IobCobCalculator
    @Inject lateinit var calculationWorkflow: CalculationWorkflow
    @Inject lateinit var dexcomBoyda: DexcomBoyda
    @Inject lateinit var xDripSource: XDripSource
    @Inject lateinit var notificationStore: NotificationStore
    @Inject lateinit var quickWizard: QuickWizard
    @Inject lateinit var config: Config
    @Inject lateinit var protectionCheck: ProtectionCheck
    @Inject lateinit var fabricPrivacy: FabricPrivacy
    @Inject lateinit var overviewMenus: OverviewMenus
    @Inject lateinit var skinProvider: SkinProvider
    @Inject lateinit var trendCalculator: TrendCalculator
    @Inject lateinit var dateUtil: DateUtil
    @Inject lateinit var uel: UserEntryLogger
    @Inject lateinit var persistenceLayer: PersistenceLayer
    @Inject lateinit var glucoseStatusProvider: GlucoseStatusProvider
    @Inject lateinit var overviewData: OverviewData
    @Inject lateinit var overviewHistoryData: OverviewHistoryData
    @Inject lateinit var overview: Overview
    @Inject lateinit var lastBgData: LastBgData
    @Inject lateinit var automation: Automation
    @Inject lateinit var automationStateService: AutomationStateInterface
    @Inject lateinit var bgQualityCheck: BgQualityCheck
    @Inject lateinit var uiInteraction: UiInteraction
    @Inject lateinit var decimalFormatter: DecimalFormatter
    @Inject lateinit var graphDataProvider: Provider<GraphData>
    @Inject lateinit var commandQueue: CommandQueue
    @Inject lateinit var importExportPrefs: ImportExportPrefs
    @Inject lateinit var pumpStatusProvider: PumpStatusProvider
    @Inject lateinit var receiverStatusStore: ReceiverStatusStore

    private val disposable = CompositeDisposable()

    private var smallWidth = false
    private var smallHeight = false
    private var axisWidth: Int = 0
    private var graphZoomWidth: Double? = null
    private var graphZoomEndTime: Double? = null
    private var graphZoomDefaultHours: Int? = null
    private var historicalStartTime: Long? = null
    // The day navigator strip's own 24 hours of glucose (2027-01-02, per explicit request). The strip spans a whole day,
    // while the graphs only load rangeToDisplay hours, so it has to read its own. The read is off the UI thread and at most
    // once a minute, which is the rate new readings arrive at and also the rate updateGraph() runs at.
    private var dayNavReadings: List<DayNavStripView.Reading> = emptyList()
    private var dayNavReadingsAt = 0L
    private var dayNavPickSet = false
    private var dayNavReadingsStart = 0L
    private var dayNavReadingsEnd = 0L
    private var dayNavWindowFrom = 0L
    private var dayNavWindowTo = 0L
    private lateinit var refreshLoop: Runnable
    private var handler = Handler(HandlerThread(this::class.simpleName + "Handler").also { it.start() }.looper)

    private val secondaryGraphs = ArrayList<GraphView>()
    private val secondaryGraphsLabel = ArrayList<TextView>()

    private var carbAnimation: AnimationDrawable? = null
    private var lastUserAction = ""

    private var _binding: OverviewFragmentBinding? = null
    private var quickWizardMaxBolusDialog: androidx.appcompat.app.AlertDialog? = null
    private var quickWizardOriginalSafetyMaxBolus: Double? = null

    // This property is only valid between onCreateView and
    // onDestroyView.
    private val binding get() = _binding!!

    //@SuppressLint("NewApi")
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        OverviewFragmentBinding.inflate(inflater, container, false).also {
            _binding = it
        }.root

    @SuppressLint("SetTextI18n")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // 2026-11-27, per explicit request: every app start opens the graphs in Simple; D/S still switch until the next start
        if (!simpleGraphsChosenAtAppStart) {
            simpleGraphsChosenAtAppStart = true
            if (!preferences.get(BooleanKey.ApsAutoIsfSimpleGraphs)) preferences.put(BooleanKey.ApsAutoIsfSimpleGraphs, true)
        }

        // pre-process landscape mode
        //check screen width
        val wm = requireActivity().windowManager.currentWindowMetrics
        val screenWidth = wm.bounds.width()
        val screenHeight = wm.bounds.height()
        smallWidth = screenWidth <= Constants.SMALL_WIDTH
        smallHeight = screenHeight <= Constants.SMALL_HEIGHT
        val landscape = screenHeight < screenWidth

        if (config.AAPSCLIENT1)
            binding.nsclientCard.setBackgroundColor(Color.argb(80, 0xE8, 0xC5, 0x0C))
        if (config.AAPSCLIENT2)
            binding.nsclientCard.setBackgroundColor(Color.argb(80, 0x0F, 0xBB, 0xE0))

        if (config.APS)
            binding.nsclientCard.setBackgroundColor(Color.argb(80, 0x8B, 0x60, 0xC8))

        overview.setVersionView(binding.infoLayout.version)
        val appName = rh.gs(when {
            config.AAPSCLIENT2 -> R.string.overview_app_client2
            config.AAPSCLIENT1 -> R.string.overview_app_client
            config.PUMPCONTROL -> R.string.overview_app_pump_control
            else -> R.string.overview_app_master
        })
        // Only the major version: "3426+ai321_1039" has no dot, so cutting at the first dot kept the whole name.
        // Then the first 5 letters of this phone's main Nightscout site, e.g. "Master-v3 spicy".
        val siteTag = preferences.get(StringKey.NsClientUrl).trim().removePrefix("https://").removePrefix("http://").take(5)
        binding.infoLayout.appVersionLabel.text = rh.gs(
            R.string.overview_app_version, appName, config.VERSION_NAME.firstOrNull { it.isDigit() }?.toString().orEmpty(), siteTag
        ).trim()

        skinProvider.activeSkin().preProcessLandscapeOverviewLayout(binding, landscape, rh.gb(app.aaps.core.ui.R.bool.isTablet), smallHeight)
        binding.nsclientCard.visibility = (config.AAPSCLIENT || config.APS).toVisibility()

        binding.notifications.setHasFixedSize(false)
        binding.notifications.layoutManager = LinearLayoutManager(view.context)
        axisWidth = when {
            resources.displayMetrics.densityDpi <= 120 -> 3
            resources.displayMetrics.densityDpi <= 160 -> 10
            resources.displayMetrics.densityDpi <= 320 -> 35
            resources.displayMetrics.densityDpi <= 420 -> 50
            resources.displayMetrics.densityDpi <= 560 -> 70
            else                                       -> 80
        }
        binding.graphsLayout.bgGraph.gridLabelRenderer?.gridColor = rh.gac(context, app.aaps.core.ui.R.attr.graphGrid)
        binding.graphsLayout.bgGraph.gridLabelRenderer?.reloadStyles()
        binding.graphsLayout.bgGraph.gridLabelRenderer?.labelVerticalWidth = axisWidth
        binding.graphsLayout.bgGraph.layoutParams?.height = overviewGraphHeightPx(skinProvider.activeSkin().mainGraphHeight)

        // Graph5 sized the same as the main graph (skin's mainGraphHeight, not secondaryGraphHeight) —
        // it's a main-graph-like panel, not one of the small secondary graphs.
        binding.graphsLayout.graph5.gridLabelRenderer?.gridColor = rh.gac(context, app.aaps.core.ui.R.attr.graphGrid)
        binding.graphsLayout.graph5.gridLabelRenderer?.reloadStyles()
        binding.graphsLayout.graph5.gridLabelRenderer?.labelVerticalWidth = axisWidth
        binding.graphsLayout.graph5.layoutParams?.height = overviewGraphHeightPx(skinProvider.activeSkin().mainGraphHeight)

        carbAnimation = binding.infoLayout.carbsIcon.background as AnimationDrawable?
        carbAnimation?.setEnterFadeDuration(1200)
        carbAnimation?.setExitFadeDuration(1200)

        binding.graphsLayout.bgGraph.setOnLongClickListener {
            overviewData.rangeToDisplay += 6
            overviewData.rangeToDisplay = if (overviewData.rangeToDisplay > 24) 6 else overviewData.rangeToDisplay
            preferences.put(IntNonKey.RangeToDisplay, overviewData.rangeToDisplay)
            rxBus.send(EventPreferenceChange(IntNonKey.RangeToDisplay.key))
            preferences.put(BooleanNonKey.ObjectivesScaleUsed, true)
            false
        }
        prepareGraphsIfNeeded(overviewMenus.setting.size)
        overviewMenus.setupChartMenu(binding.graphsLayout.chartMenuButton, binding.graphsLayout.scaleButton)
        binding.graphsLayout.scaleButton.text = overviewMenus.scaleString(overviewData.rangeToDisplay)

        binding.graphsLayout.historyPrevious.setOnClickListener { shiftOverviewDate(-1) }
        binding.graphsLayout.historyNext.setOnClickListener { shiftOverviewDate(1) }
        binding.graphsLayout.historyPrevious.setOnLongClickListener {
            showOverviewDatePicker()
            true
        }
        binding.graphsLayout.historyNext.setOnLongClickListener {
            showOverviewDatePicker()
            true
        }

        binding.graphsLayout.chartMenuButton.visibility = preferences.simpleMode.not().toVisibility()

        binding.activeProfile.setOnClickListener(this)
        binding.activeProfile.setOnLongClickListener(this)
        // Fork (2026-11-25): the tier chip opens the coded profile roles list
        binding.tierChip.setOnClickListener { activity?.let { act -> showProfileNamesPopup(act) { updateProfile() } } }
        binding.tempTarget.setOnClickListener(this)
        binding.tempTarget.setOnLongClickListener(this)
        binding.pumpStatusLayout.setOnClickListener(this)
        binding.buttonsLayout.acceptTempButton.setOnClickListener(this)
        binding.buttonsLayout.treatmentButton.setOnClickListener(this)
        binding.buttonsLayout.wizardButton.setOnClickListener(this)
        binding.buttonsLayout.calibrationButton.setOnClickListener(this)
        binding.buttonsLayout.cgmButton.setOnClickListener(this)
        binding.buttonsLayout.insulinButton.setOnClickListener(this)
        binding.buttonsLayout.carbsButton.setOnClickListener(this)
        binding.buttonsLayout.quickWizardButton.setOnClickListener(this)
        binding.buttonsLayout.quickWizardButton.setOnLongClickListener(this)
        binding.infoLayout.apsMode.setOnClickListener(this)
        binding.infoLayout.apsMode.setOnLongClickListener(this)
        // Simple / Detailed graphs (2026-11-21, per explicit request): a tap switches, and the graphs are drawn again at once
        updateSimpleGraphsToggle()
        binding.infoLayout.simpleGraphsToggle.setOnClickListener {
            preferences.put(BooleanKey.ApsAutoIsfSimpleGraphs, !preferences.get(BooleanKey.ApsAutoIsfSimpleGraphs))
            updateSimpleGraphsToggle()
            updateGraph()
            refreshMasterInsulinTotals()
        }

        // Mod exercise mode toggle icon
        binding.exerciseModeCheckboxIcon.setOnClickListener {
            if (preferences.get(BooleanKey.ApsAutoIsfHighTtRaisesSens)) {
                binding.exerciseModeCheckboxIcon.setImageResource(app.aaps.core.objects.R.drawable.ic_cp_activity_inactive)
                //binding.exerciseModeCheckboxIcon.setBackgroundResource(app.aaps.core.ui.R.color.ribbonDefault)
                binding.exerciseModeCheckboxIcon.setBackgroundColor(rh.gac(context, app.aaps.core.ui.R.attr.ribbonDefaultColor))
                preferences.put(BooleanKey.ApsAutoIsfHighTtRaisesSens, false)
            } else {
                binding.exerciseModeCheckboxIcon.setImageResource(app.aaps.core.objects.R.drawable.ic_cp_activity_active)
                //binding.exerciseModeCheckboxIcon.setBackgroundResource(app.aaps.core.ui.R.color.ribbonWarning)
                binding.exerciseModeCheckboxIcon.setBackgroundColor(rh.gac(context, app.aaps.core.ui.R.attr.ribbonWarningColor))
                preferences.put(BooleanKey.ApsAutoIsfHighTtRaisesSens, true)
            }
        }
        // End mod

    }

    private fun shiftOverviewDate(direction: Int) {
        val rangeHours = overviewData.rangeToDisplay
        val rangeMillis = TimeUnit.HOURS.toMillis(rangeHours.toLong())
        val liveStart = currentLiveWindowStart(rangeMillis)
        val currentStart = historicalStartTime ?: liveStart
        val targetStart = currentStart + direction.toLong() * rangeMillis
        if (direction > 0 && targetStart >= liveStart) {
            historicalStartTime = null
            overviewHistoryData.overviewData.reset()
            graphZoomWidth = null
            graphZoomEndTime = null
            binding.graphsLayout.historyDate.text = ""
            updateGraph()
            return
        }
        loadOverviewDate(targetStart, "overview date navigation")
    }

    private fun showOverviewDatePicker() {
        val rangeMillis = TimeUnit.HOURS.toMillis(overviewData.rangeToDisplay.toLong())
        val currentStart = historicalStartTime ?: currentLiveWindowStart(rangeMillis)
        MaterialDatePicker.Builder.datePicker()
            .setSelection(dateUtil.getTimestampWithCurrentTimeOfDay(currentStart))
            .setTheme(app.aaps.core.ui.R.style.DatePicker)
            .build()
            .apply {
                addOnPositiveButtonClickListener { selection ->
                    loadOverviewDate(dateUtil.mergeUtcDateToTimestamp(currentStart, selection), "overview date picker")
                }
            }
            .show(childFragmentManager, "overview_date_picker")
    }

    private fun currentLiveWindowStart(rangeMillis: Long): Long {
        val minuteMillis = TimeUnit.MINUTES.toMillis(1)
        val now = System.currentTimeMillis()
        val roundedUpNow = ((now / minuteMillis) + 1) * minuteMillis
        return roundedUpNow + 100000 - rangeMillis
    }

    private fun loadOverviewDate(start: Long, reason: String) {
        val rangeHours = overviewData.rangeToDisplay
        val history = overviewHistoryData.overviewData
        history.reset()
        historicalStartTime = start
        history.rangeToDisplay = rangeHours
        history.fromTime = start + 100000
        history.toTime = history.fromTime + TimeUnit.HOURS.toMillis(rangeHours.toLong())
        history.endTime = history.toTime
        graphZoomWidth = null
        graphZoomEndTime = null
        requireActivity().runOnUiThread {
            _binding?.graphsLayout?.historyDate?.let {
                it.text = MasterGraphTime.dateAndTimeString(it.context, dateUtil, history.fromTime, MasterGraphTime.forClient(config, preferences))
            }
        }
        calculationWorkflow.runCalculation(
            job = CalculationWorkflow.HISTORY_CALCULATION,
            iobCobCalculator = overviewHistoryData.iobCobCalculator,
            overviewData = history,
            reason = reason,
            end = history.toTime,
            bgDataReload = true,
            cause = app.aaps.core.interfaces.rx.events.EventCustomCalculationFinished()
        )
    }

    private fun refreshMasterInsulinTotals() {
        if (config.APS && !preferences.get(BooleanKey.ApsAutoIsfSimpleGraphs) &&
            preferences.get(BooleanKey.ApsAutoIsfShowInsulinTotals)
        ) calculationWorkflow.runOnEventTherapyEventChange(iobCobCalculator, overviewData)
    }

    override fun onPause() {
        overviewData.overviewResumed = false
        if (config.APS && !preferences.get(BooleanKey.ApsAutoIsfSimpleGraphs))
            preferences.put(BooleanKey.ApsAutoIsfSimpleGraphs, true)
        super.onPause()
        disposable.clear()
        handler.removeCallbacksAndMessages(null)
    }

    override fun onResume() {
        super.onResume()
        overviewData.overviewResumed = true
        refreshMasterInsulinTotals()
        checkOnUpdatePopups()
        disposable += activePlugin.activeOverview.overviewBus
            .toObservable(EventUpdateOverviewCalcProgress::class.java)
            .observeOn(aapsSchedulers.main)
            .subscribe({ updateCalcProgress() }, fabricPrivacy::logException)
        disposable += activePlugin.activeOverview.overviewBus
            .toObservable(EventUpdateOverviewIobCob::class.java)
            .debounce(1L, TimeUnit.SECONDS)
            .observeOn(aapsSchedulers.io)
            .subscribe({ updateIobCob() }, fabricPrivacy::logException)
        disposable += activePlugin.activeOverview.overviewBus
            .toObservable(EventUpdateOverviewSensitivity::class.java)
            .debounce(1L, TimeUnit.SECONDS)
            .observeOn(aapsSchedulers.main)
            .subscribe({ updateSensitivity() }, fabricPrivacy::logException)
        disposable += activePlugin.activeOverview.overviewBus
            .toObservable(EventUpdateOverviewGraph::class.java)
            .debounce(1L, TimeUnit.SECONDS)
            .observeOn(aapsSchedulers.main)
            .subscribe({ updateGraph() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventUpdateOverviewGraph::class.java)
            .debounce(1L, TimeUnit.SECONDS)
            .observeOn(aapsSchedulers.main)
            .subscribe({ if (historicalStartTime != null) updateGraph() }, fabricPrivacy::logException)
        disposable += activePlugin.activeOverview.overviewBus
            .toObservable(EventUpdateOverviewNotification::class.java)
            .observeOn(aapsSchedulers.main)
            .subscribe({ updateNotification() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventScale::class.java)
            .observeOn(aapsSchedulers.main)
            .subscribe({
                           overviewData.rangeToDisplay = it.hours
                           preferences.put(IntNonKey.RangeToDisplay, it.hours)
                           rxBus.send(EventPreferenceChange(IntNonKey.RangeToDisplay.key))
                           preferences.put(BooleanNonKey.ObjectivesScaleUsed, true)
                       }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventBucketedDataCreated::class.java)
            .debounce(1L, TimeUnit.SECONDS)
            .observeOn(aapsSchedulers.io)
            .subscribe({ updateBg() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventRefreshOverview::class.java)
            .observeOn(aapsSchedulers.io)
            .subscribe({
                           if (it.now) refreshAll()
                           else scheduleUpdateGUI()
                       }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventAcceptOpenLoopChange::class.java)
            .observeOn(aapsSchedulers.io)
            .subscribe({ scheduleUpdateGUI() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventPreferenceChange::class.java)
            .observeOn(aapsSchedulers.io)
            .subscribe({ event ->
                if (event.isChanged(IntNonKey.RangeToDisplay.key)) {
                    historicalStartTime?.let { loadOverviewDate(it, "overview historical range changed") }
                }
                scheduleUpdateGUI()
            }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventNewOpenLoopNotification::class.java)
            .observeOn(aapsSchedulers.io)
            .subscribe({ scheduleUpdateGUI() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventPumpStatusChanged::class.java)
            .observeOn(aapsSchedulers.main)
            .delay(30, TimeUnit.MILLISECONDS, aapsSchedulers.main)
            .subscribe({
                           overviewData.pumpStatus = it.getStatus(requireContext())
                           updatePumpStatus()
                       }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventInitializationChanged::class.java)
            .observeOn(aapsSchedulers.main)
            .subscribe({ processButtonsVisibility() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventEffectiveProfileSwitchChanged::class.java)
            .observeOn(aapsSchedulers.io)
            .subscribe({ scheduleUpdateGUI() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventTempTargetChange::class.java)
            .observeOn(aapsSchedulers.io)
            .subscribe({ updateTemporaryTarget() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventExtendedBolusChange::class.java)
            .observeOn(aapsSchedulers.io)
            .subscribe({ updateExtendedBolus() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventTempBasalChange::class.java)
            .observeOn(aapsSchedulers.io)
            .subscribe({ updateTemporaryBasal() }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventRunningModeChange::class.java)
            .observeOn(aapsSchedulers.io)
            .subscribe({ processAps() }, fabricPrivacy::logException)

        refreshLoop = Runnable {
            refreshAll()
            handler.postDelayed(refreshLoop, 60_000L - dateUtil.now() % 60_000L)
        }
        handler.postDelayed(refreshLoop, 60_000L - dateUtil.now() % 60_000L)

        handler.post { refreshAll() }
        // Force a genuine fresh BG-data + graph recompute on resume (2026-10-01, per explicit request),
        // not just a redraw of whatever overviewData.bgReadingGraphSeries was last set to. Without this,
        // refreshAll() above only redraws the LAST result PrepareBgDataWorker produced -- that worker
        // itself only re-runs on its own background-triggered cadence (new BG arriving), never in
        // response to the screen turning on, so a phone that was asleep/backgrounded a while (e.g. a
        // folded flip phone) could show stale data right after opening until the next natural cycle.
        // Mirrors what the KMP repo's MainViewModel.uiState gets for free via
        // stateIn(SharingStarted.WhileSubscribed(5_000)) + collectAsStateWithLifecycle() -- its data
        // pipeline actually restarts fresh every time the screen becomes visible again, not just redraws.
        // Reuses the range-dropdown path (PrepareBucketedData -> PrepareBgData -> graph redraw) rather than
        // the full MAIN_CALCULATION chain -- deliberately does NOT re-invoke the loop/dosing algorithm
        // just because the screen turned on.
        // 2026-10-04, per explicit request: send the very event a 3-hour/dropdown click sends
        // (EventPreferenceChange(RangeToDisplay), no setting actually changed). Two listeners then run exactly as for a
        // click: IobCobCalculatorPlugin (initRange + runOnScaleChanged + EventNewHistoryData) and this fragment's own
        // EventPreferenceChange -> scheduleUpdateGUI(), whose refreshAll() 500 ms later redraws from the freshly built data.
        // The earlier version called the workers directly and never got that delayed redraw, so fresh data only reached
        // the screen after the 1-second EventUpdateOverviewGraph debounce.
        aapsLogger.debug(LTag.CORE, "OverviewFragment.onResume: sending RangeToDisplay change event for fresh graph data")
        rxBus.send(EventPreferenceChange(IntNonKey.RangeToDisplay.key))
        updatePumpStatus()
        updateCalcProgress()
        if (config.AAPSCLIENT) tryFlushPendingRelayTts()

        // Mod check color of exercise mode toggle icon
        if (preferences.get(BooleanKey.ApsAutoIsfHighTtRaisesSens)) {
            binding.exerciseModeCheckboxIcon.setImageResource(app.aaps.core.objects.R.drawable.ic_cp_activity_active)
            //binding.exerciseModeCheckboxIcon.setBackgroundResource(app.aaps.core.ui.R.color.ribbonWarning)
            binding.exerciseModeCheckboxIcon.setBackgroundColor(rh.gac(context, app.aaps.core.ui.R.attr.ribbonWarningColor))
        } else {
            binding.exerciseModeCheckboxIcon.setImageResource(app.aaps.core.objects.R.drawable.ic_cp_activity_inactive)
            //binding.exerciseModeCheckboxIcon.setBackgroundResource(app.aaps.core.ui.R.color.ribbonDefault)
            binding.exerciseModeCheckboxIcon.setBackgroundColor(rh.gac(context, app.aaps.core.ui.R.attr.ribbonDefaultColor))
        }
        // End mod

        popupBolusDialogIfRunning(onClick = false)
    }

    fun refreshAll() {
        if (!config.appInitialized) return
        runOnUiThread {
            _binding ?: return@runOnUiThread
            updateTime()
            updateSensitivity()
            updateGraph()
            updateNotification()
        }
        updateBg()
        updateTemporaryBasal()
        updateExtendedBolus()
        updateIobCob()
        processButtonsVisibility()
        processAps()
        updateProfile()
        updateTemporaryTarget()
    }

    @Synchronized
    override fun onDestroyView() {
        PointsWithLabelGraphSeries.automaticCleanGraph = false
        // A configuration change/back navigation must never leave the one-attempt Quick Wizard
        // MaxBolus override in Preferences after its dialog disappears.
        quickWizardMaxBolusDialog?.dismiss()
        quickWizardMaxBolusDialog = null
        restoreQuickWizardSafetyMaxBolus()
        super.onDestroyView()
        // Remove listeners and detach series to prevent memory leaks
        _binding?.graphsLayout?.bgGraph?.let { graph ->
            graph.setOnLongClickListener(null)
            graph.removeAllSeries()
        }
        for (graph in secondaryGraphs) {
            graph.setOnLongClickListener(null)
            graph.removeAllSeries()
        }
        _binding = null
        carbAnimation?.stop()
        carbAnimation = null
        secondaryGraphs.clear()
        secondaryGraphsLabel.clear()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        handler.looper.quitSafely()
    }

    override fun onClick(v: View) {
        // try to fix  https://fabric.io/nightscout3/android/apps/info.nightscout.androidaps/issues/5aca7a1536c7b23527eb4be7?time=last-seven-days
        // https://stackoverflow.com/questions/14860239/checking-if-state-is-saved-before-committing-a-fragmenttransaction
        if (childFragmentManager.isStateSaved) return
        activity?.let { activity ->
            when (v.id) {
                R.id.treatment_button    -> protectionCheck.queryProtection(
                    activity,
                    ProtectionCheck.Protection.BOLUS,
                    UIRunnable { if (isAdded) uiInteraction.runTreatmentDialog(childFragmentManager) })

                R.id.wizard_button       -> protectionCheck.queryProtection(
                    activity,
                    ProtectionCheck.Protection.BOLUS,
                    UIRunnable { if (isAdded) uiInteraction.runWizardDialog(childFragmentManager) })

                R.id.insulin_button      -> protectionCheck.queryProtection(
                    activity,
                    ProtectionCheck.Protection.BOLUS,
                    UIRunnable { if (isAdded) uiInteraction.runInsulinDialog(childFragmentManager) })

                R.id.quick_wizard_button -> protectionCheck.queryProtection(activity, ProtectionCheck.Protection.BOLUS, UIRunnable { if (isAdded) onClickQuickWizard() })
                R.id.carbs_button        -> protectionCheck.queryProtection(
                    activity,
                    ProtectionCheck.Protection.BOLUS,
                    UIRunnable { if (isAdded) uiInteraction.runCarbsDialog(childFragmentManager) })

                R.id.temp_target         -> protectionCheck.queryProtection(
                    activity,
                    ProtectionCheck.Protection.BOLUS,
                    UIRunnable { if (isAdded) uiInteraction.runTempTargetDialog(childFragmentManager) })

                R.id.active_profile      -> {
                    uiInteraction.runProfileViewerDialog(
                        childFragmentManager,
                        dateUtil.now(),
                        UiInteraction.Mode.RUNNING_PROFILE
                    )
                }

                R.id.cgm_button          -> {
                    if (xDripSource.isEnabled()) openCgmApp("com.eveningoutpost.dexdrip")
                    else if (dexcomBoyda.isEnabled()) dexcomBoyda.dexcomPackages().forEach { openCgmApp(it) }
                }

                R.id.calibration_button  -> {
                    if (xDripSource.isEnabled()) {
                        uiInteraction.runCalibrationDialog(childFragmentManager)
                    }
                }

                R.id.accept_temp_button  -> {
                    profileFunction.getProfile() ?: return
                    if ((loop as PluginBase).isEnabled()) {
                        handler.post {
                            val lastRun = loop.lastRun
                            loop.invoke("Accept temp button", false)
                            if (lastRun?.lastAPSRun != null && lastRun.constraintsProcessed?.isChangeRequested == true) {
                                runOnUiThread {
                                    protectionCheck.queryProtection(activity, ProtectionCheck.Protection.BOLUS, UIRunnable {
                                        if (isAdded)
                                            OKDialog.showConfirmation(
                                                activity, rh.gs(app.aaps.core.ui.R.string.tempbasal_label), lastRun.constraintsProcessed?.resultAsSpanned()
                                                    ?: "".toSpanned(), {
                                                    uel.log(Action.ACCEPTS_TEMP_BASAL, Sources.Overview)
                                                    (context?.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager?)?.cancel(Constants.notificationID)
                                                    rxBus.send(EventMobileToWear(EventData.CancelNotification(dateUtil.now())))
                                                    handler.post { loop.acceptChangeRequest() }
                                                    binding.buttonsLayout.acceptTempButton.visibility = View.GONE
                                                })
                                    })
                                }
                            }
                        }
                    }
                }

                R.id.aps_mode            -> {
                    protectionCheck.queryProtection(activity, ProtectionCheck.Protection.BOLUS, UIRunnable {
                        if (isAdded) uiInteraction.runLoopDialog(childFragmentManager, 1)
                    })
                }

                R.id.pump_status_layout  -> {
                    // Check if there is a bolus in progress
                    popupBolusDialogIfRunning(onClick = true)
                }
            }
        }
    }

    private fun openCgmApp(packageName: String) {
        context?.let {
            val packageManager = it.packageManager
            try {
                val intent = packageManager.getLaunchIntentForPackage(packageName) ?: throw ActivityNotFoundException()
                intent.addCategory(Intent.CATEGORY_LAUNCHER)
                it.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                aapsLogger.debug(LTag.CORE, "Error opening CGM app")
            }
        }
    }

    override fun onLongClick(v: View): Boolean {
        when (v.id) {
            R.id.quick_wizard_button -> {
                startActivity(Intent(v.context, uiInteraction.quickWizardListActivity))
                return true
            }

            R.id.aps_mode            -> {
                activity?.let { activity ->
                    protectionCheck.queryProtection(activity, ProtectionCheck.Protection.BOLUS, UIRunnable {
                        uiInteraction.runLoopDialog(childFragmentManager, 0)
                    })
                }
            }

            R.id.temp_target         -> v.performClick()
            R.id.active_profile      -> activity?.let { activity ->
                if (loop.runningMode == RM.Mode.DISCONNECTED_PUMP) OKDialog.show(activity, rh.gs(R.string.not_available_full), rh.gs(R.string.smscommunicator_pump_disconnected))
                else
                    protectionCheck.queryProtection(
                        activity,
                        ProtectionCheck.Protection.BOLUS,
                        UIRunnable { uiInteraction.runProfileSwitchDialog(childFragmentManager) })
            }

        }
        return false
    }

    private fun onClickQuickWizard() {
        val actualBg = iobCobCalculator.ads.actualBg()
        val profile = profileFunction.getProfile()
        val profileName = profileFunction.getProfileName()
        val quickWizardEntry = quickWizard.getActive()
        // No recent BG: open the bolus calculator with the button's carbs and name, where a BG can be typed in, like the
        // calculator itself (2026-11-12, per explicit request). Before, the tap did nothing.
        if (quickWizardEntry != null && actualBg == null && profile != null) {
            uiInteraction.runWizardDialog(childFragmentManager, quickWizardEntry.carbs(), quickWizardEntry.buttonText())
            return
        }
        if (quickWizardEntry != null && actualBg != null && profile != null) {
            binding.buttonsLayout.quickWizardButton.visibility = View.VISIBLE
            // The button's own max bolus (2026-11-12, per explicit request, from v4; 0 = the saved max bolus): set for this
            // press only and put back like the temporary limits below, which (falling-BG caution) still cut it.
            quickWizardEntry.maxBolus().takeIf { it >= 0.1 }?.let { ownMax ->
                restoreQuickWizardSafetyMaxBolus()
                quickWizardOriginalSafetyMaxBolus = preferences.get(DoubleKey.SafetyMaxBolus)
                preferences.put(DoubleKey.SafetyMaxBolus, ownMax)
            }
            var wizard = quickWizardEntry.doCalc(profile, profileName, actualBg)
            // Low-BG recent-entry rule (2026-09-24, see WizardRecentEntry): BG < 6.0, a normal bolus / carb entry
            // in the last 60 min, and BG below 6.0 since. For this press only, the max bolus is cut to x0.8 of what
            // applies (SafetyMaxBolus is lowered temporarily and restored afterwards) and the confirmation dialog
            // carries a limit box so it can be seen and changed without an extra dialog. COB is left to the button's
            // own COB setting.
            // 2026-10-22, per explicit request: the falling-BG caution (WizardDropTrendCaution) cuts the max bolus for this
            // press the same way, taking whichever limit is lower. Since 2026-12-14 the cut is scaled, not always half.
            var recentEntryMaxBolus: Double? = null
            if (wizard.lowBgRecentEntryRule || wizard.dropTrendCautionApplied) {
                val baseMax = constraintChecker.getMaxBolusAllowed().value()
                val bolusStepForCap = activePlugin.activePump.pumpDescription.bolusStep
                var reducedMax = baseMax
                if (wizard.lowBgRecentEntryRule) reducedMax = WizardRecentEntry.scaledMaxBolus(baseMax, bolusStepForCap)
                if (wizard.dropTrendCautionApplied) reducedMax = min(reducedMax, WizardDropTrendCaution.scaledMaxBolus(baseMax, bolusStepForCap, wizard.dropTrendCautionScale))
                if (baseMax > 0.0 && reducedMax < baseMax) {
                    restoreQuickWizardSafetyMaxBolus()
                    quickWizardOriginalSafetyMaxBolus = preferences.get(DoubleKey.SafetyMaxBolus)
                    preferences.put(DoubleKey.SafetyMaxBolus, min(quickWizardOriginalSafetyMaxBolus ?: reducedMax, reducedMax))
                    recentEntryMaxBolus = preferences.get(DoubleKey.SafetyMaxBolus)
                }
                if (recentEntryMaxBolus != null) wizard = quickWizardEntry.doCalc(profile, profileName, actualBg)
            }
            if (wizard.calculatedTotalInsulin > 0.0 || quickWizardEntry.carbs() > 0.0) {
                val carbsAfterConstraints = constraintChecker.applyCarbsConstraints(ConstraintObject(quickWizardEntry.carbs(), aapsLogger)).value()
                activity?.let {
                    // A changed carb amount is still a hard input error because BolusWizard would
                    // otherwise record the original, unconstrained QuickWizard carbs. An insulin
                    // constraint is different: the shared BolusWizard confirmation deliberately
                    // shows the clamp, delivers insulinAfterConstraints (the allowed first part),
                    // and, when this QuickWizard entry has Split bolus enabled, schedules the
                    // calculatedTotalInsulin remainder. Blocking here on the normal MaxBolus clamp
                    // used to prevent both the bolus confirmation/delivery and the split scheduler.
                    if (carbsAfterConstraints != quickWizardEntry.carbs()) {
                        restoreQuickWizardSafetyMaxBolus()
                        OKDialog.show(it, rh.gs(app.aaps.core.ui.R.string.treatmentdeliveryerror), rh.gs(R.string.constraints_violation) + "\n" + rh.gs(R.string.change_your_input))
                        return
                    }
                    val maxBolusAllowed = constraintChecker.getMaxBolusAllowed().value()
                    if (wizard.calculatedTotalInsulin > maxBolusAllowed && maxBolusAllowed > 0.0) {
                        showQuickWizardMaxBolusDialog(it, quickWizardEntry, recentEntryMaxBolus)
                    } else {
                        recentEntryMaxBolus?.let { startMax -> attachRecentEntryLimitBox(wizard, startMax) }
                        try {
                            wizard.confirmAndExecute(it, quickWizardEntry)
                        } finally {
                            // With the limit box embedded, the confirmation dialog restores the real limit
                            // itself (after snapshotting it); otherwise restore right away.
                            if (!wizard.confirmLimitBoxShown) restoreQuickWizardSafetyMaxBolus()
                        }
                    }
                    return
                }
            }
            restoreQuickWizardSafetyMaxBolus()
        } else restoreQuickWizardSafetyMaxBolus()
    }

    /**
     * Gives Quick Wizard the same live, one-session MaxBolus adjustment as the full Bolus Wizard.
     *
     * BolusWizard.doCalc() reads SafetyMaxBolus through the normal constraint pipeline, so the
     * temporary value must be live while this dialog is open. confirmAndExecute() snapshots the
     * resulting allowed maximum synchronously; the dismiss listener can therefore restore the real
     * preference immediately after handing the freshly calculated wizard to the shared confirmation.
     */
    private fun showQuickWizardMaxBolusDialog(
        activity: androidx.fragment.app.FragmentActivity,
        quickWizardEntry: QuickWizardEntry,
        // Starting limit for the stepper when the low-BG recent-entry rule already cut it to x0.8
        // (see onClickQuickWizard). Null = start at the real preference value, as before. The real value
        // is still what gets restored on dismiss.
        startMax: Double? = null
    ) {
        quickWizardMaxBolusDialog?.dismiss()
        restoreQuickWizardSafetyMaxBolus()

        val originalMaxBolus = preferences.get(DoubleKey.SafetyMaxBolus)
        quickWizardOriginalSafetyMaxBolus = originalMaxBolus
        val dialogBinding = DialogQuickWizardMaxBolusBinding.inflate(layoutInflater)
        val bolusStep = activePlugin.activePump.pumpDescription.bolusStep.takeIf { it > 0.0 } ?: 0.05

        fun recalculateAndShowSummary(): BolusWizard? {
            val currentProfile = profileFunction.getProfile() ?: return null
            val currentBg = iobCobCalculator.ads.actualBg() ?: return null
            val recalculated = quickWizardEntry.doCalc(currentProfile, profileFunction.getProfileName(), currentBg)
            dialogBinding.summary.text = rh.gs(
                R.string.quick_wizard_max_bolus_summary,
                recalculated.calculatedTotalInsulin,
                recalculated.insulinAfterConstraints
            )
            return recalculated
        }

        val startValue = startMax ?: originalMaxBolus
        dialogBinding.maxBolusInput.setParams(
            startValue,
            0.1,
            60.0,
            bolusStep,
            decimalFormatter.pumpSupportedBolusFormat(activePlugin.activePump.pumpDescription.bolusStep),
            false,
            null
        )
        dialogBinding.maxBolusInput.setOnValueChangedListener {
            preferences.put(DoubleKey.SafetyMaxBolus, dialogBinding.maxBolusInput.value)
            recalculateAndShowSummary()
        }
        if (startMax != null) preferences.put(DoubleKey.SafetyMaxBolus, startValue)
        recalculateAndShowSummary()

        quickWizardMaxBolusDialog = androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(rh.gs(R.string.quick_wizard_max_bolus_title))
            .setView(dialogBinding.root)
            .setNegativeButton(app.aaps.core.ui.R.string.cancel, null)
            .setPositiveButton(app.aaps.core.ui.R.string.ok) { _, _ ->
                // Re-read BG/profile and recalculate at the final temporary limit. The shared
                // confirmation remains the authoritative dose/constraint confirmation.
                recalculateAndShowSummary()?.confirmAndExecute(activity, quickWizardEntry)
            }
            .create()
            .also { dialog ->
                dialog.setOnDismissListener {
                    restoreQuickWizardSafetyMaxBolus()
                    quickWizardMaxBolusDialog = null
                }
                dialog.show()
            }
    }

    /**
     * Puts the max-bolus box (same NumberPicker layout as the over-limit dialog, summary hidden) into the wizard's
     * confirmation dialog for a press under the low-BG recent-entry rule. Editing it writes the temporary limit and
     * refreshes the confirmation; the real limit is restored when that dialog is finished (OK, cancel or abort).
     */
    private fun attachRecentEntryLimitBox(wizard: BolusWizard, startMax: Double) {
        val box = DialogQuickWizardMaxBolusBinding.inflate(layoutInflater)
        box.summary.visibility = View.GONE
        val step = activePlugin.activePump.pumpDescription.bolusStep.takeIf { it > 0.0 } ?: 0.05
        box.maxBolusInput.setParams(
            startMax, 0.1, 60.0, step,
            decimalFormatter.pumpSupportedBolusFormat(activePlugin.activePump.pumpDescription.bolusStep),
            false, null
        )
        box.maxBolusInput.setOnValueChangedListener {
            preferences.put(DoubleKey.SafetyMaxBolus, box.maxBolusInput.value)
            wizard.refreshConfirmation()
        }
        wizard.confirmExtraView = box.root
        wizard.confirmExtraFinish = { restoreQuickWizardSafetyMaxBolus() }
    }

    private fun restoreQuickWizardSafetyMaxBolus() {
        quickWizardOriginalSafetyMaxBolus?.let { preferences.put(DoubleKey.SafetyMaxBolus, it) }
        quickWizardOriginalSafetyMaxBolus = null
    }

    @SuppressLint("SetTextI18n")
    private fun processButtonsVisibility() {
        // Landscape: hide the whole buttons row (quick-wizard, treatment/wizard/carbs/insulin/etc.,
        // and the automation "user action" buttons in userButtonsLayout) rather than evaluating each
        // one's own visibility rule — screen space is tight sideways and none of them are needed to
        // just view the graph/status. Portrait falls through to the normal per-button logic below,
        // which restores each button to whatever its own condition dictates.
        // 2026-11-17, per explicit request: this runs on OverviewFragmentHandler, which can still fire after the screen
        // was closed. `resources` then threw "not attached to a context" and took the whole app down (Live 1500, 17 Nov
        // 08:59-09:00, three restarts in a row). A closed screen has nothing to update, so stop quietly.
        val attachedContext = context ?: return
        if (attachedContext.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            runOnUiThread {
                _binding ?: return@runOnUiThread
                binding.buttonsLayout.root.visibility = View.GONE
            }
            return
        } else {
            runOnUiThread {
                _binding ?: return@runOnUiThread
                binding.buttonsLayout.root.visibility = View.VISIBLE
            }
        }

        val lastBG = iobCobCalculator.ads.lastBg()
        val pump = activePlugin.activePump
        val profile = profileFunction.getProfile()
        val profileName = profileFunction.getProfileName()
        // 2026-12-05, per explicit request: with "Steroids use tier C" the steroid step is the profile in Standard tier C, whichever
        // tier runs now; without it, the running profile at 100%
        val steroidTierC = preferences.get(BooleanKey.ApsAutoIsfSteroidsUseTierC)
        val steroidAt100 = steroidTierC || (profile as? ProfileSealed.EPS)?.value?.originalPercentage == 100
        val steroidStep = if (steroidTierC) preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName).trim() else profileName
        val actualBG = iobCobCalculator.ads.actualBg()
        var list = ""

        // QuickWizard button
        val quickWizardEntry = quickWizard.getActive()
        runOnUiThread {
            _binding ?: return@runOnUiThread
            val quickWizardUsable = quickWizardEntry != null && profile != null && pump.isInitialized() && loop.runningMode != RM.Mode.DISCONNECTED_PUMP && !pump.isSuspended()
            // No recent BG: the button stays and opens the bolus calculator to type one in (2026-11-12, per explicit request)
            if (quickWizardUsable && quickWizardEntry != null && actualBG == null) {
                binding.buttonsLayout.quickWizardButton.visibility = View.VISIBLE
                binding.buttonsLayout.quickWizardButton.text = quickWizardEntry.buttonText() + "\n" + rh.gs(app.aaps.core.objects.R.string.format_carbs, quickWizardEntry.carbs()) +
                    " " + rh.gs(R.string.quickwizard_no_bg_opens_calculator)
            } else if (quickWizardUsable && quickWizardEntry != null && profile != null && lastBG != null) {
                binding.buttonsLayout.quickWizardButton.visibility = View.VISIBLE
                val wizard = quickWizardEntry.doCalc(profile, profileName, lastBG)
                binding.buttonsLayout.quickWizardButton.text = quickWizardEntry.buttonText() + "\n" + rh.gs(app.aaps.core.objects.R.string.format_carbs, quickWizardEntry.carbs()) +
                    " " + rh.gs(app.aaps.core.ui.R.string.format_insulin_units, wizard.calculatedTotalInsulin)
                if (wizard.calculatedTotalInsulin <= 0 && quickWizardEntry.carbs() <= 0) binding.buttonsLayout.quickWizardButton.visibility = View.GONE
            } else binding.buttonsLayout.quickWizardButton.visibility = View.GONE
        }

        // **** Temp button ****
        val lastRun = loop.lastRun
        val resultAvailable =
            lastRun != null &&
            (lastRun.lastOpenModeAccept == 0L || lastRun.lastOpenModeAccept < lastRun.lastAPSRun) &&// never accepted or before last result
            lastRun.constraintsProcessed?.isChangeRequested == true // change is requested

        // 2026-11-17, per explicit request: which user-automation buttons can run is worked out here, on the
        // background thread, not inside runOnUiThread. canRun() reads the database (e.g. TriggerProfilePercent ->
        // getProfile), and on Live 1500 (17 Nov 08:58) that read waited behind busy graph workers for over 10 s on the
        // screen thread, so Android declared AAPS not responding. The screen thread now only builds the buttons.
        val runnableUserEvents =
            if (!loop.runningMode.isSuspended() && pump.isInitialized() && profile != null && !config.showUserActionsOnWatchOnly())
                automation.userEvents().filter { event ->
                    event.isEnabled && event.canRun() && !(
                        preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled) &&
                            event.title.lowercase(Locale.ROOT).replace(" ", "").let { title ->
                                (title.contains("steroidsareoff") && title.contains("turnsteroidson")) ||
                                    (title.contains("steroids110") && title.contains("increase") && title.contains("130")) ||
                                    (title.contains("steroids130") && title.contains("increase") && title.contains("150")) ||
                                    (title.contains("steroids150") && title.contains("increase") && title.contains("190")) ||
                                    (title.contains("steroids190") && title.contains("increase") && title.contains("250")) ||
                                    (title.contains("steroidsareon") && title.contains("turnoff"))
                            }
                        )
                }
            else emptyList()
        runnableUserEvents.forEach { list += it.hashCode() }

        runOnUiThread {
            _binding ?: return@runOnUiThread
            if (resultAvailable && pump.isInitialized() && loop.runningMode == RM.Mode.OPEN_LOOP && (loop as PluginBase).isEnabled()) {
                binding.buttonsLayout.acceptTempButton.visibility = View.VISIBLE
                binding.buttonsLayout.acceptTempButton.text = "${rh.gs(R.string.set_basal_question)}\n${lastRun.constraintsProcessed?.resultAsString()}"
            } else {
                binding.buttonsLayout.acceptTempButton.visibility = View.GONE
            }

            // **** Various treatment buttons ****
            binding.buttonsLayout.carbsButton.visibility =
                (profile != null && preferences.get(BooleanKey.OverviewShowCarbsButton)).toVisibility()
            binding.buttonsLayout.treatmentButton.visibility = (loop.runningMode != RM.Mode.DISCONNECTED_PUMP && !pump.isSuspended() && pump.isInitialized() && profile != null
                && preferences.get(BooleanKey.OverviewShowTreatmentButton)).toVisibility()
            // A client opens the calculator for the master; its local pump state must not hide the button.
            binding.buttonsLayout.wizardButton.visibility = ((config.AAPSCLIENT ||
                (loop.runningMode != RM.Mode.DISCONNECTED_PUMP && !pump.isSuspended() && pump.isInitialized())) && profile != null
                && preferences.get(BooleanKey.OverviewShowWizardButton)).toVisibility()
            binding.buttonsLayout.insulinButton.visibility = (profile != null && preferences.get(BooleanKey.OverviewShowInsulinButton)).toVisibility()
            if (loop.runningMode == RM.Mode.DISCONNECTED_PUMP || pump.isSuspended() || !pump.isInitialized()) {
                setRibbon(
                    binding.buttonsLayout.insulinButton,
                    app.aaps.core.ui.R.attr.ribbonTextWarningColor,
                    app.aaps.core.ui.R.attr.ribbonWarningColor,
                    rh.gs(app.aaps.core.ui.R.string.overview_insulin_label)
                )
            } else {
                setRibbon(
                    binding.buttonsLayout.insulinButton,
                    app.aaps.core.ui.R.attr.icBolusColor,
                    app.aaps.core.ui.R.attr.ribbonDefaultColor,
                    rh.gs(app.aaps.core.ui.R.string.overview_insulin_label)
                )
            }

            // **** Calibration & CGM buttons ****
            val xDripIsBgSource = xDripSource.isEnabled()
            val dexcomIsSource = dexcomBoyda.isEnabled()
            binding.buttonsLayout.calibrationButton.visibility = (xDripIsBgSource && actualBG != null && preferences.get(BooleanKey.OverviewShowCalibrationButton)).toVisibility()
            if (dexcomIsSource) {
                binding.buttonsLayout.cgmButton.setCompoundDrawablesWithIntrinsicBounds(null, rh.gd(R.drawable.ic_byoda), null, null)
                for (drawable in binding.buttonsLayout.cgmButton.compoundDrawables) {
                    drawable?.mutate()
                    drawable?.colorFilter = PorterDuffColorFilter(rh.gac(context, app.aaps.core.ui.R.attr.cgmDexColor), PorterDuff.Mode.SRC_IN)
                }
                binding.buttonsLayout.cgmButton.setTextColor(rh.gac(context, app.aaps.core.ui.R.attr.cgmDexColor))
            } else if (xDripIsBgSource) {
                binding.buttonsLayout.cgmButton.setCompoundDrawablesWithIntrinsicBounds(null, rh.gd(app.aaps.core.objects.R.drawable.ic_xdrip), null, null)
                for (drawable in binding.buttonsLayout.cgmButton.compoundDrawables) {
                    drawable?.mutate()
                    drawable?.colorFilter = PorterDuffColorFilter(rh.gac(context, app.aaps.core.ui.R.attr.cgmXdripColor), PorterDuff.Mode.SRC_IN)
                }
                binding.buttonsLayout.cgmButton.setTextColor(rh.gac(context, app.aaps.core.ui.R.attr.cgmXdripColor))
            }
            binding.buttonsLayout.cgmButton.visibility = (preferences.get(BooleanKey.OverviewShowCgmButton) && (xDripIsBgSource || dexcomIsSource)).toVisibility()

            // Automation buttons
            binding.buttonsLayout.userButtonsLayout.removeAllViews()

            // Direct Kotlin MJ button: no AutomationEvent is created or executed. The state controls
            // which of the mutually-exclusive buttons is visible; AutoISF checks it again on execution.
            val mjButtonBaseAllowed =
                preferences.get(BooleanKey.ApsAutoIsfMjKotlinButtonsEnabled) &&
                    preferences.get(BooleanKey.AutomationStatesEnabled) &&
                    !config.AAPSCLIENT &&
                    try {
                        activePlugin.activeAPS.algorithm.name == "AUTO_ISF"
                    } catch (_: Exception) {
                        false
                    }
            val mjState = if (mjButtonBaseAllowed) {
                try {
                    automationStateService.getState("MJ")
                } catch (_: IllegalStateException) {
                    null
                }
            } else null
            val mjAction = when (mjState) {
                "NOMJremains" -> EventMjUserAction.Action.START
                null -> null
                else -> EventMjUserAction.Action.RESTORE
            }
            if (mjAction != null) {
                val title = if (mjAction == EventMjUserAction.Action.START)
                    "Press if MJ or WANT 3 days of 80% as hypo concern"
                else
                    "Press if MJ dose 4+ days old (Or want to restore 100% Profile)"
                context?.let { buttonContext ->
                    SingleClickButton(buttonContext, null, app.aaps.core.ui.R.attr.customBtnStyle).also { button ->
                        button.setTextColor(rh.gac(buttonContext, app.aaps.core.ui.R.attr.userOptionColor))
                        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f).also { params ->
                            params.setMargins(rh.dpToPx(1), 0, rh.dpToPx(1), 0)
                        }
                        button.setPadding(rh.dpToPx(1), button.paddingTop, rh.dpToPx(1), button.paddingBottom)
                        button.text = title
                        button.setOnClickListener {
                            OKDialog.showConfirmation(
                                buttonContext,
                                rh.gs(R.string.run_question, title),
                                Runnable { rxBus.send(EventMjUserAction(mjAction)) }
                            )
                        }
                        binding.buttonsLayout.userButtonsLayout.addView(button)
                    }
                }
            }
            // Direct Kotlin port of the native "Steroids are Off? Turn Steroids ON" user action.
            // This deliberately has no live/virtual-pump restriction, so it is also available on
            // aapsVirtual. The exact native conditions are reproduced here and checked again by AutoISF.
            val steroidButtonAllowed =
                preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled) &&
                    preferences.get(BooleanKey.AutomationStatesEnabled) &&
                    !config.AAPSCLIENT &&
                    AppTimeZone.calendar().get(Calendar.HOUR_OF_DAY) >= 6 &&
                    try {
                        activePlugin.activeAPS.algorithm.name == "AUTO_ISF" &&
                            automationStateService.getState("MJ") == "NOMJremains" &&
                            automationStateService.getState("Steroids") == "Steroids Off"
                    } catch (_: Exception) {
                        false
                    }
            if (steroidButtonAllowed) {
                val title = "Steroids are Off? Turn Steroids ON"
                context?.let { buttonContext ->
                    SingleClickButton(buttonContext, null, app.aaps.core.ui.R.attr.customBtnStyle).also { button ->
                        button.setTextColor(rh.gac(buttonContext, app.aaps.core.ui.R.attr.userOptionColor))
                        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f).also { params ->
                            params.setMargins(rh.dpToPx(1), 0, rh.dpToPx(1), 0)
                        }
                        button.setPadding(rh.dpToPx(1), button.paddingTop, rh.dpToPx(1), button.paddingBottom)
                        button.text = title
                        button.setOnClickListener {
                            OKDialog.showConfirmation(
                                buttonContext,
                                rh.gs(R.string.run_question, title),
                                Runnable { rxBus.send(EventSteroidUserAction()) }
                            )
                        }
                        binding.buttonsLayout.userButtonsLayout.addView(button)
                    }
                }
            }
            val steroid130ButtonAllowed =
                preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled) &&
                    preferences.get(BooleanKey.AutomationStatesEnabled) &&
                    !config.AAPSCLIENT &&
                    steroidAt100 &&
                    steroidStep == preferences.get(StringKey.ApsAutoIsfSteroid110ProfileName) &&
                    try {
                        activePlugin.activeAPS.algorithm.name == "AUTO_ISF" &&
                            automationStateService.getState("Steroids") == "SteroidsON"
                    } catch (_: Exception) {
                        false
                    }
            if (steroid130ButtonAllowed) {
                val title = "Steroids 110% are ON.. press to increase? to 130"
                context?.let { buttonContext ->
                    SingleClickButton(buttonContext, null, app.aaps.core.ui.R.attr.customBtnStyle).also { button ->
                        button.setTextColor(rh.gac(buttonContext, app.aaps.core.ui.R.attr.userOptionColor))
                        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f).also { params ->
                            params.setMargins(rh.dpToPx(1), 0, rh.dpToPx(1), 0)
                        }
                        button.setPadding(rh.dpToPx(1), button.paddingTop, rh.dpToPx(1), button.paddingBottom)
                        button.text = title
                        button.setOnClickListener {
                            OKDialog.showConfirmation(
                                buttonContext,
                                rh.gs(R.string.run_question, title),
                                Runnable {
                                    rxBus.send(
                                        EventSteroidUserAction(
                                            action = EventSteroidUserAction.Action.INCREASE_130
                                        )
                                    )
                                }
                            )
                        }
                        binding.buttonsLayout.userButtonsLayout.addView(button)
                    }
                }
            }
            val steroid150ButtonAllowed =
                preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled) &&
                    preferences.get(BooleanKey.AutomationStatesEnabled) &&
                    !config.AAPSCLIENT &&
                    steroidAt100 &&
                    steroidStep == preferences.get(StringKey.ApsAutoIsfSteroid130ProfileName) &&
                    try {
                        activePlugin.activeAPS.algorithm.name == "AUTO_ISF" &&
                            automationStateService.getState("Steroids") == "SteroidsON" &&
                            automationStateService.getState("MJ") == "NOMJremains"
                    } catch (_: Exception) {
                        false
                    }
            if (steroid150ButtonAllowed) {
                val title = "Steroids 130% are ON.. press to increase? to 150"
                context?.let { buttonContext ->
                    SingleClickButton(buttonContext, null, app.aaps.core.ui.R.attr.customBtnStyle).also { button ->
                        button.setTextColor(rh.gac(buttonContext, app.aaps.core.ui.R.attr.userOptionColor))
                        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f).also { params ->
                            params.setMargins(rh.dpToPx(1), 0, rh.dpToPx(1), 0)
                        }
                        button.setPadding(rh.dpToPx(1), button.paddingTop, rh.dpToPx(1), button.paddingBottom)
                        button.text = title
                        button.setOnClickListener {
                            OKDialog.showConfirmation(
                                buttonContext,
                                rh.gs(R.string.run_question, title),
                                Runnable {
                                    rxBus.send(
                                        EventSteroidUserAction(
                                            action = EventSteroidUserAction.Action.INCREASE_150
                                        )
                                    )
                                }
                            )
                        }
                        binding.buttonsLayout.userButtonsLayout.addView(button)
                    }
                }
            }
            val steroid190ButtonAllowed =
                preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled) &&
                    preferences.get(BooleanKey.AutomationStatesEnabled) &&
                    !config.AAPSCLIENT &&
                    steroidAt100 &&
                    steroidStep == preferences.get(StringKey.ApsAutoIsfSteroid150ProfileName) &&
                    try {
                        activePlugin.activeAPS.algorithm.name == "AUTO_ISF" &&
                            automationStateService.getState("Steroids") == "SteroidsON" &&
                            automationStateService.getState("MJ") == "NOMJremains"
                    } catch (_: Exception) {
                        false
                    }
            if (steroid190ButtonAllowed) {
                val title = "Steroids 150% are ON.. press to increase? to 190"
                context?.let { buttonContext ->
                    SingleClickButton(buttonContext, null, app.aaps.core.ui.R.attr.customBtnStyle).also { button ->
                        button.setTextColor(rh.gac(buttonContext, app.aaps.core.ui.R.attr.userOptionColor))
                        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f).also { params ->
                            params.setMargins(rh.dpToPx(1), 0, rh.dpToPx(1), 0)
                        }
                        button.setPadding(rh.dpToPx(1), button.paddingTop, rh.dpToPx(1), button.paddingBottom)
                        button.text = title
                        button.setOnClickListener {
                            OKDialog.showConfirmation(
                                buttonContext,
                                rh.gs(R.string.run_question, title),
                                Runnable {
                                    rxBus.send(
                                        EventSteroidUserAction(
                                            action = EventSteroidUserAction.Action.INCREASE_190
                                        )
                                    )
                                }
                            )
                        }
                        binding.buttonsLayout.userButtonsLayout.addView(button)
                    }
                }
            }
            val steroid250ButtonAllowed =
                preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled) &&
                    preferences.get(BooleanKey.AutomationStatesEnabled) &&
                    !config.AAPSCLIENT &&
                    steroidAt100 &&
                    steroidStep == preferences.get(StringKey.ApsAutoIsfSteroid190ProfileName) &&
                    try {
                        activePlugin.activeAPS.algorithm.name == "AUTO_ISF" &&
                            automationStateService.getState("Steroids") == "SteroidsON" &&
                            automationStateService.getState("MJ") == "NOMJremains"
                    } catch (_: Exception) {
                        false
                    }
            if (steroid250ButtonAllowed) {
                val title = "Steroids 190% are ON.. press to increase? to 250"
                context?.let { buttonContext ->
                    SingleClickButton(buttonContext, null, app.aaps.core.ui.R.attr.customBtnStyle).also { button ->
                        button.setTextColor(rh.gac(buttonContext, app.aaps.core.ui.R.attr.userOptionColor))
                        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f).also { params ->
                            params.setMargins(rh.dpToPx(1), 0, rh.dpToPx(1), 0)
                        }
                        button.setPadding(rh.dpToPx(1), button.paddingTop, rh.dpToPx(1), button.paddingBottom)
                        button.text = title
                        button.setOnClickListener {
                            OKDialog.showConfirmation(
                                buttonContext,
                                rh.gs(R.string.run_question, title),
                                Runnable {
                                    rxBus.send(
                                        EventSteroidUserAction(
                                            action = EventSteroidUserAction.Action.INCREASE_250
                                        )
                                    )
                                }
                            )
                        }
                        binding.buttonsLayout.userButtonsLayout.addView(button)
                    }
                }
            }
            val steroid300ButtonAllowed =
                preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled) &&
                    preferences.get(BooleanKey.AutomationStatesEnabled) &&
                    !config.AAPSCLIENT &&
                    steroidAt100 &&
                    steroidStep == preferences.get(StringKey.ApsAutoIsfSteroid250ProfileName) &&
                    try {
                        activePlugin.activeAPS.algorithm.name == "AUTO_ISF" &&
                            automationStateService.getState("Steroids") == "SteroidsON" &&
                            automationStateService.getState("MJ") == "NOMJremains"
                    } catch (_: Exception) {
                        false
                    }
            if (steroid300ButtonAllowed) {
                val title = "Steroid250 is active. Increase to Steroid300?"
                context?.let { buttonContext ->
                    SingleClickButton(buttonContext, null, app.aaps.core.ui.R.attr.customBtnStyle).also { button ->
                        button.setTextColor(rh.gac(buttonContext, app.aaps.core.ui.R.attr.userOptionColor))
                        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f).also { params ->
                            params.setMargins(rh.dpToPx(1), 0, rh.dpToPx(1), 0)
                        }
                        button.setPadding(rh.dpToPx(1), button.paddingTop, rh.dpToPx(1), button.paddingBottom)
                        button.text = title
                        button.setOnClickListener {
                            OKDialog.showConfirmation(
                                buttonContext,
                                rh.gs(R.string.run_question, title),
                                Runnable {
                                    rxBus.send(
                                        EventSteroidUserAction(
                                            action = EventSteroidUserAction.Action.INCREASE_300
                                        )
                                    )
                                }
                            )
                        }
                        binding.buttonsLayout.userButtonsLayout.addView(button)
                    }
                }
            }
            val steroidOffButtonAllowed =
                preferences.get(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled) &&
                    preferences.get(BooleanKey.AutomationStatesEnabled) &&
                    !config.AAPSCLIENT &&
                    steroidAt100 &&
                    try {
                        activePlugin.activeAPS.algorithm.name == "AUTO_ISF" &&
                            automationStateService.getState("Steroids") == "SteroidsON" &&
                            automationStateService.getState("MJ") == "NOMJremains"
                    } catch (_: Exception) {
                        false
                    }
            if (steroidOffButtonAllowed) {
                val title = "Steroids are ON..or restart over 8.0 .turn OFF?"
                context?.let { buttonContext ->
                    SingleClickButton(buttonContext, null, app.aaps.core.ui.R.attr.customBtnStyle).also { button ->
                        button.setTextColor(rh.gac(buttonContext, app.aaps.core.ui.R.attr.userOptionColor))
                        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f).also { params ->
                            params.setMargins(rh.dpToPx(1), 0, rh.dpToPx(1), 0)
                        }
                        button.setPadding(rh.dpToPx(1), button.paddingTop, rh.dpToPx(1), button.paddingBottom)
                        button.text = title
                        button.setOnClickListener {
                            OKDialog.showConfirmation(
                                buttonContext,
                                rh.gs(R.string.run_question, title),
                                Runnable {
                                    rxBus.send(
                                        EventSteroidUserAction(
                                            action = EventSteroidUserAction.Action.TURN_OFF
                                        )
                                    )
                                }
                            )
                        }
                        binding.buttonsLayout.userButtonsLayout.addView(button)
                    }
                }
            }
            for (event in runnableUserEvents) {
                        context?.let { context ->
                            SingleClickButton(context, null, app.aaps.core.ui.R.attr.customBtnStyle).also {
                                it.setTextColor(rh.gac(context, app.aaps.core.ui.R.attr.userOptionColor))
                                it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                                it.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f).also { l ->
                                    l.setMargins(rh.dpToPx(1), 0, rh.dpToPx(1), 0)
                                }
                                it.setPadding(rh.dpToPx(1), it.paddingTop, rh.dpToPx(1), it.paddingBottom)
                                it.compoundDrawablePadding = rh.dpToPx(-4)
                                it.setCompoundDrawablesWithIntrinsicBounds(
                                    null,
                                    rh.gd(event.firstActionIcon() ?: app.aaps.core.ui.R.drawable.ic_user_options_24dp).also { icon ->
                                        icon?.setBounds(rh.dpToPx(20), rh.dpToPx(20), rh.dpToPx(20), rh.dpToPx(20))
                                    }, null, null
                                )
                                it.text = event.title
                                it.setOnClickListener {
                                    OKDialog.showConfirmation(context, rh.gs(R.string.run_question, event.title), { handler.post { automation.processEvent(event) } })
                                }
                                binding.buttonsLayout.userButtonsLayout.addView(it)
                                for (drawable in it.compoundDrawables) {
                                    drawable?.mutate()
                                    drawable?.colorFilter = PorterDuffColorFilter(rh.gac(context, app.aaps.core.ui.R.attr.userOptionColor), PorterDuff.Mode.SRC_IN)
                                }
                            }
                        }
                    }
            binding.buttonsLayout.userButtonsLayout.visibility = (binding.buttonsLayout.userButtonsLayout.childCount > 0).toVisibility()
        }
        if (list != lastUserAction) {
            // Synchronize Watch Tiles with overview
            lastUserAction = list
            rxBus.send(EventWearUpdateTiles())
        }
    }

    private fun processAps() {
        val pump = activePlugin.activePump

        // aps mode
        fun apsModeSetA11yLabel(stringRes: Int) {
            binding.infoLayout.apsMode.stateDescription = rh.gs(stringRes)
        }

        runOnUiThread {
            _binding ?: return@runOnUiThread
            if (pump.pumpDescription.isTempBasalCapable) {
                binding.infoLayout.apsMode.visibility = View.VISIBLE
                binding.infoLayout.apsModeText.visibility = View.VISIBLE
                when (loop.runningMode) {
                    RM.Mode.SUPER_BOLUS       -> {
                        binding.infoLayout.apsMode.setImageResource(R.drawable.ic_loop_superbolus)
                        apsModeSetA11yLabel(app.aaps.core.ui.R.string.superbolus)
                        binding.infoLayout.apsModeText.text = dateUtil.age(loop.minutesToEndOfSuspend() * 60000L, true, rh)
                        binding.infoLayout.apsModeText.visibility = View.VISIBLE
                    }

                    RM.Mode.DISCONNECTED_PUMP -> {
                        binding.infoLayout.apsMode.setImageResource(app.aaps.core.ui.R.drawable.ic_loop_disconnected)
                        apsModeSetA11yLabel(app.aaps.core.ui.R.string.disconnected)
                        binding.infoLayout.apsModeText.text = dateUtil.age(loop.minutesToEndOfSuspend() * 60000L, true, rh)
                        binding.infoLayout.apsModeText.visibility = View.VISIBLE
                    }

                    RM.Mode.SUSPENDED_BY_PUMP -> {
                        binding.infoLayout.apsMode.setImageResource(app.aaps.core.ui.R.drawable.ic_loop_paused)
                        apsModeSetA11yLabel(app.aaps.core.ui.R.string.pumpsuspended)
                        binding.infoLayout.apsModeText.text = rh.gs(app.aaps.core.ui.R.string.pumpsuspended)
                        binding.infoLayout.apsModeText.visibility = View.GONE
                    }

                    RM.Mode.SUSPENDED_BY_USER -> {
                        binding.infoLayout.apsMode.setImageResource(app.aaps.core.ui.R.drawable.ic_loop_paused)
                        apsModeSetA11yLabel(app.aaps.core.ui.R.string.loopsuspended)
                        binding.infoLayout.apsModeText.text = dateUtil.age(loop.minutesToEndOfSuspend() * 60000L, true, rh)
                        binding.infoLayout.apsModeText.visibility = View.VISIBLE
                    }

                    RM.Mode.SUSPENDED_BY_DST  -> {
                        binding.infoLayout.apsMode.setImageResource(app.aaps.core.ui.R.drawable.ic_loop_paused)
                        apsModeSetA11yLabel(app.aaps.core.ui.R.string.loop_suspended_by_dst)
                        binding.infoLayout.apsModeText.text = dateUtil.age(loop.minutesToEndOfSuspend() * 60000L, true, rh)
                        binding.infoLayout.apsModeText.visibility = View.VISIBLE
                    }

                    RM.Mode.CLOSED_LOOP_LGS   -> {
                        binding.infoLayout.apsMode.setImageResource(app.aaps.core.ui.R.drawable.ic_loop_lgs)
                        apsModeSetA11yLabel(app.aaps.core.ui.R.string.uel_lgs_loop_mode)
                        binding.infoLayout.apsModeText.visibility = View.GONE
                    }

                    RM.Mode.CLOSED_LOOP       -> {
                        binding.infoLayout.apsMode.setImageResource(app.aaps.core.objects.R.drawable.ic_loop_closed)
                        apsModeSetA11yLabel(app.aaps.core.ui.R.string.closedloop)
                        binding.infoLayout.apsModeText.visibility = View.GONE
                    }

                    RM.Mode.OPEN_LOOP         -> {
                        binding.infoLayout.apsMode.setImageResource(app.aaps.core.ui.R.drawable.ic_loop_open)
                        apsModeSetA11yLabel(app.aaps.core.ui.R.string.openloop)
                        binding.infoLayout.apsModeText.visibility = View.GONE
                    }

                    RM.Mode.DISABLED_LOOP     -> {
                        binding.infoLayout.apsMode.setImageResource(app.aaps.core.ui.R.drawable.ic_loop_disabled)
                        apsModeSetA11yLabel(R.string.disabled_loop)
                        binding.infoLayout.apsModeText.visibility = View.GONE
                    }

                    RM.Mode.RESUME            -> error("Invalid mode")
                }
            } else {
                // loop not supported by pump, hide aps mode
                binding.infoLayout.apsMode.visibility = View.GONE
                binding.infoLayout.apsModeText.visibility = View.GONE
            }

            binding.pump.text = rh.gs(R.string.client_settings1_chip)
            binding.pump.setOnClickListener { showTtCodesListDialog() }
            binding.aiv.setOnClickListener { openAutoIsfHistory() }
            binding.statsDot.setOnClickListener { uiInteraction.runOverviewStatsDialog(childFragmentManager) }
            binding.openaps.text = if (config.AAPSCLIENT) processedDeviceStatusData.openApsStatus else {
                val age = loop.lastRun?.lastAPSRun?.takeIf { it > 0L }?.let { dateUtil.minAgo(rh, it) }.orEmpty()
                listOf(rh.gs(R.string.client_oaps_chip), age).filter { it.isNotBlank() }.joinToString(" ")
            }
            binding.openaps.setOnClickListener {
                if (config.AAPSCLIENT) showClientStatusDetails()
                else showMasterStatusDetails()
            }
            binding.uploader.text = rh.gs(R.string.client_settings2_chip)
            binding.uploader.setOnClickListener { showBasalDirectActionListDialog() }
            binding.aisfdebug.text = rh.gs(R.string.client_settings3_chip)
            binding.aisfdebug.setOnClickListener { showList3Dialog() }
        }
    }

    private fun showClientStatusDetails() {
        val details = SpannableStringBuilder()
        fun section(title: String, status: CharSequence, description: Spanned) {
            if (details.isNotEmpty()) details.append("\n\n")
            val start = details.length
            details.append(title)
            details.setSpan(StyleSpan(Typeface.BOLD), start, details.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (status.isNotEmpty()) details.append("\n").append(status)
            if (description.isNotEmpty()) details.append("\n").append(description)
        }
        section(rh.gs(app.aaps.core.ui.R.string.pump), processedDeviceStatusData.pumpStatus(nsSettingsStatus), processedDeviceStatusData.extendedPumpStatus)
        section(rh.gs(R.string.openaps), processedDeviceStatusData.openApsStatus, processedDeviceStatusData.extendedOpenApsStatus)
        section(rh.gs(R.string.client_autoisf_detail), processedDeviceStatusData.aisfStatus, processedDeviceStatusData.extendedAisfStatus)
        section(rh.gs(R.string.uploader), processedDeviceStatusData.uploaderStatusSpanned, processedDeviceStatusData.extendedUploaderStatus)
        activity?.let { OKDialog.show(it, rh.gs(R.string.client_status_details), details) }
    }

    /**
     * The same four sections as [showClientStatusDetails], but from this phone's own data.
     * A master sends its device status to Nightscout and never reads it back, so
     * [processedDeviceStatusData] stays empty here.
     */
    private fun showMasterStatusDetails() {
        val details = SpannableStringBuilder()
        fun section(title: String, text: CharSequence) {
            if (details.isNotEmpty()) details.append("\n\n")
            val start = details.length
            details.append(title)
            details.setSpan(StyleSpan(Typeface.BOLD), start, details.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (text.isNotEmpty()) details.append("\n").append(text)
        }
        section(rh.gs(app.aaps.core.ui.R.string.pump), pumpStatusProvider.shortStatus(false))
        val lastRun = loop.lastRun
        val openAps = buildString {
            lastRun?.let { run ->
                val enacted = listOfNotNull(run.tbrSetByPump, run.smbSetByPump).filter { it.success && it.enacted }
                if (enacted.isNotEmpty()) {
                    append("Enacted: ").append(dateUtil.minAgo(rh, max(run.lastTBREnact, run.lastSMBEnact))).append(" ")
                    append(enacted.joinToString(" ") { it.comment })
                }
                run.request?.let {
                    if (isNotEmpty()) append("\n\n")
                    append("Suggested: ").append(dateUtil.minAgo(rh, run.lastAPSRun)).append(" ").append(it.reason)
                }
            }
        }
        section(rh.gs(R.string.openaps), openAps.ifEmpty { rh.gs(R.string.not_available_full) })
        val apsResult = activePlugin.activeAPS.lastAPSResult
        val autoIsf = buildString {
            apsResult?.let { append(it.algorithm.name) }
            apsResult?.scriptDebug?.takeIf { it.isNotEmpty() }?.let { append("\n").append(it.joinToString("\n")) }
        }
        section(rh.gs(R.string.client_autoisf_detail), autoIsf)
        val battery = (if (receiverStatusStore.isCharging) "ᴪ " else "") + "${receiverStatusStore.batteryLevel}%"
        section(rh.gs(R.string.uploader), battery)
        activity?.let { OKDialog.show(it, rh.gs(R.string.openaps), details) }
    }

    /** The Simple / Detailed word above the acce label (2026-11-21, per explicit request): the mode a tap switches to. */
    private fun updateSimpleGraphsToggle() {
        _binding?.infoLayout?.simpleGraphsToggle?.text =
            rh.gs(if (preferences.get(BooleanKey.ApsAutoIsfSimpleGraphs)) R.string.graph_mode_detailed else R.string.graph_mode_simple)
    }

    /** Sets [view]'s displayed height to [portraitHeightDp] (scaled in landscape), only when it changes. */
    private fun setGraphHeight(view: View, portraitHeightDp: Int) {
        val params = view.layoutParams ?: return
        val px = overviewGraphHeightPx(portraitHeightDp)
        if (params.height != px) {
            params.height = px
            view.layoutParams = params
        }
    }

    private fun overviewGraphHeightPx(portraitHeightDp: Int): Int {
        val portraitHeightPx = rh.dpToPx(portraitHeightDp)
        // Change only the displayed height, leaving the skin's portrait sizes unchanged.
        return if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            portraitHeightPx * 2 / 3
        else portraitHeightPx
    }

    private fun prepareGraphsIfNeeded(numOfGraphs: Int) {
        if (numOfGraphs != secondaryGraphs.size - 1) {
            //aapsLogger.debug("New secondary graph count ${numOfGraphs-1}")
            // rebuild needed
            secondaryGraphs.clear()
            secondaryGraphsLabel.clear()
            binding.graphsLayout.secondaryGraphs.removeAllViews()
            (1 until numOfGraphs).forEach { _ ->
                val relativeLayout = RelativeLayout(context)
                relativeLayout.layoutParams = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

                val graph = GraphViewWithCleanup(requireContext())
                graph.layoutParams =
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, overviewGraphHeightPx(skinProvider.activeSkin().secondaryGraphHeight)).also { it.setMargins(0, rh.dpToPx(0), 0, rh.dpToPx(0)) }
                    //LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rh.dpToPx(skinProvider.activeSkin().secondaryGraphHeight)).also { it.setMargins(0, rh.dpToPx(15), 0, rh.dpToPx(10)) }
                graph.gridLabelRenderer?.gridColor = rh.gac(context, app.aaps.core.ui.R.attr.graphGrid)
                graph.gridLabelRenderer?.reloadStyles()
                graph.gridLabelRenderer?.isHorizontalLabelsVisible = true
                graph.gridLabelRenderer?.labelVerticalWidth = axisWidth
                graph.gridLabelRenderer?.numVerticalLabels = 3
                graph.viewport.backgroundColor = rh.gac(context, app.aaps.core.ui.R.attr.viewPortBackgroundColor)
                relativeLayout.addView(graph)

                val label = TextView(context)
                //val layoutParams = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(rh.dpToPx(30), rh.dpToPx(25), 0, 0) }
                val layoutParams = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(rh.dpToPx(35), rh.dpToPx(5), 0, 0) }
                layoutParams.addRule(RelativeLayout.ALIGN_PARENT_TOP)
                layoutParams.addRule(RelativeLayout.ALIGN_PARENT_LEFT)
                label.layoutParams = layoutParams
                // White (the theme's text colour) since 2026-10-24, per explicit request
                label.setTextColor(rh.gac(context, app.aaps.core.ui.R.attr.defaultTextColor))
                relativeLayout.addView(label)
                secondaryGraphsLabel.add(label)

                binding.graphsLayout.secondaryGraphs.addView(relativeLayout)
                secondaryGraphs.add(graph)
            }
        }
    }

    var task: Runnable? = null

    private fun scheduleUpdateGUI() {
        class UpdateRunnable : Runnable {

            override fun run() {
                refreshAll()
                task = null
            }
        }
        task?.let { handler.removeCallbacks(it) }
        task = UpdateRunnable()
        task?.let { handler.postDelayed(it, 500) }
    }

    // Throttle for the green-line/steps-row position auto-refresh below — independent of the IOB
    // long-press, which still refreshes it immediately/unthrottled on demand.
    private var lastAnnotationPositionAutoRefresh = 0L

    // Latest IOB dialog text, refreshed every updateIobCob() cycle — read by iobGestureDetector below
    // at tap time, so the detector itself doesn't need to be rebuilt each refresh just to close over a
    // fresh value.
    private var iobDialogTextCached = ""
    private var basalDialogTextCached = ""

    private enum class BasalDirectAction(val label: String, val clientRelayMmol: Double) {
        MJ_START("MJ start", 5.158),
        MJ_RESTORE("MJ restore", 5.160),
        STEROID_START("Steroid start", 5.162),
        MJ_BUTTONS_TOGGLE("MJ Kotlin buttons on/off", 5.164),
        STEROID_BUTTON_TOGGLE("Steroid Kotlin button on/off", 5.166),
        STEROID_INCREASE_130("Steroid increase 110 to 130", 5.168),
        STEROID_INCREASE_150("Steroid increase 130 to 150", 5.170),
        STEROID_INCREASE_190("Steroid increase 150 to 190", 5.172),
        STEROID_INCREASE_250("Steroid increase 190 to 250", 5.174),
        STEROID_INCREASE_300("Steroid increase 250 to 300", 5.268),
        STEROID_TURN_OFF("Steroids OFF", 5.176),
        // Added 2026-08-23: on/off for Tier 3 "UAM Boost" (ApsAutoIsfUamBoostEnabled) -- same toggle the
        // Settings-screen AdaptiveSwitchPreference already exposes, just reachable from List 2 too
        // without navigating there. Dispatches the same local-toggle way as MJ_BUTTONS_TOGGLE/
        // STEROID_BUTTON_TOGGLE below (EventAutoIsfDirectTtCode, no real TT created).
        TIER3_BOOST_TOGGLE("Tier 3 UAM Boost on/off", 5.194),
        PROFILE_BATCH_AUTO_TOGGLE("Profile batch auto on/off (Toggle1)", 5.210),
        PROFILE_BATCH_REVERT_TOGGLE("Revert profile batch to basic (Toggle2)", 5.212),
        PROFILE_BATCH_REVERT_C_TOGGLE("Revert profile batch to TierC (Toggle3)", 5.214),
        // Added 2026-08-23: on/off for ApsAutoIsfUseUkf1ForDosing -- see
        // OpenAPSAutoISFPlugin.kt's applyUkf1DosingOverride() doc comment. Same
        // EventAutoIsfDirectTtCode dispatch as the two toggles above.
        UKF1_DOSING_TOGGLE("AutoISF calcs: UKF1 vs LibreSpecial EMA", 5.196),
        // Same preference as Settings -> Automation -> Coded location arrival/exit messages.
        // Local pump builds toggle immediately; AAPSClient relays 5.198 to the pump phone.
        LOCATION_SMS_TOGGLE("Location SMS + CarePortal notes on/off", 5.198),
        // Added 2026-09-17: on/off for ApsAutoIsfUseLiveStepsOnVirtual -- same toggle the
        // Settings-screen AdaptiveSwitchPreference exposes, just reachable from List 2 too.
        // Same EventAutoIsfDirectTtCode dispatch as UKF1_DOSING_TOGGLE/LOCATION_SMS_TOGGLE above.
        LIVE_STEPS_ON_VIRTUAL_TOGGLE("Stepcount import from remote main AAPS phone on/off", 5.206),
        // Added 2026-09-20 (test toggles, also Settings switches): FastRise size tiers and the post-low rebound guard
        // (LoReb). Same EventAutoIsfDirectTtCode dispatch as the toggles above; Client relays 5.226 / 5.228.
        FAST_RISE_TOGGLE("FastRise SMB tiers on/off (test)", 5.226),
        LOW_REBOUND_GUARD_TOGGLE("Post-low rebound guard LoReb on/off (test)", 5.228),
        T3_UNRESTRICTED_TOGGLE("T3 unrestricted compare on/off", 5.230),
        // 2026-09-26: the row of 12 insulin totals on the IOB graph (Settings -> Overview switch, default off). Same dispatch.
        INSULIN_TOTALS_ROW_TOGGLE("Insulin totals row on/off", 5.232),
        // 2026-11-15: HP1 helps insulin when the hypo guard is absurd at BG >= 8.0 (Settings switch, default off). Same dispatch.
        HP1_OVERRIDE_TOGGLE("HP1 help insulin at BG over 8.0 on/off", 5.254),
        // 2026-10-08: loop every 1 minute / every 5 minutes (BooleanKey.ApsAutoIsfLoopEveryMinute, also a Settings switch).
        // Same EventAutoIsfDirectTtCode dispatch as the toggles above; Client relays 5.234 to the loop phone.
        LOOP_INTERVAL_TOGGLE("Loop interval: every 1 min / every 5 min", 5.234),
        // 5.204: loop phone stores its Build.MODEL as the only location-SMS sender. Pump/Virtual
        // apply immediately; Client relays the TT to Live (Client does not send location SMS).
        LOCATION_SMS_THIS_PHONE("Location SMS from the loop phone (model)", 5.204),
        ANYDESK_RESTART("Send AnyDesk restart", 5.178),
        // 2026-11-16, per explicit request: MJ state copy from the loop phone (ApsAutoIsfUseLiveMjStateOnVirtual, also a Settings
        // switch), as in v4. Same EventAutoIsfDirectTtCode dispatch as the toggles above; Client relays 5.236 to the loop phone.
        LIVE_MJ_STATE_TOGGLE("MJ state copy from the loop phone on/off", 5.236),
        // Local-test-only companion: records the same local "ADesk" click Note, then queues a fresh
        // command revision without depending on an NS round-trip or TT. The receiving handler writes
        // a route/device-specific AcLTx Note when it accepts that queued trigger.
        ANYDESK_LOCAL_TEST("Send AnyDesk restart (local test)", 5.180),
        // 2026-12-30: the two APK rows ("Stage newest APK (keep 20)", 5.202, and "Install newest AAPS333
        // APK (Shizuku)", 5.200) are gone, per explicit request ("never use"). 5.200 is 93.6 mg/dL, the
        // same value as a profile target of 5.2 mmol, so a rule that set a target at the profile target
        // read as this command. The 15-minute AutoApkInstall in OpenAPSAutoISFPlugin.kt still updates the
        // virtual phone by itself. The loop phone keeps its direct EventAutoIsfDirectTtCode 5.200/5.202
        // handlers, which only a press on its own screen can reach.
        // 2026-09-12, Virtual-only best-effort "attempt to start Shizuku" (see AdbWirelessStarter.kt in
        // plugins:aps). Only meaningful pressed directly on Virtual's own screen (the immediate
        // EventAutoIsfDirectTtCode listener there is Virtual-gated). If pressed from Client this still
        // goes through the normal setRelayTt() path above like any other row, relaying a TT to Live —
        // but nothing on Live consumes 5.208 (no invoke()-loop handler was added for this code), so a
        // Client press simply does nothing anywhere, which is the intended "Virtual only" behavior
        // without needing a special-case block here. No pairing action exists (or ever will, via this
        // library — see AdbWirelessStarter's own doc comment): whether the key this attempts to use is
        // actually authorized is entirely outside AAPS's control.
        ADB_START_ATTEMPT("ADB wireless: attempt Shizuku start (Virtual only)", 5.208)
    }

    // Local display-only graph settings. UKF2/UKF3 graph toggles removed 2026-09-02 -- those
    // comparison lines were stopped 2026-08-27 (too smooth / lag risk); List2 only offers UKF1
    // plus Graph5. Never relayed via TT -- reads/writes BooleanKey preferences on whichever
    // device the double-tap happens on.
    private data class GraphToggleEntry(
        val label: String, val showKey: BooleanKey, val calibKey: BooleanKey?, val calibLabel: String
    )

    // Order matters: appended after every BasalDirectAction entry (including ANYDESK_RESTART when
    // present), so Graph5 is always the last row in the combined list regardless of build type.
    private val graphToggleEntries = listOf(
        GraphToggleEntry("Graph: UKF1 raw-smoothed", BooleanKey.ShowUkf1Graph, BooleanKey.Ukf1ApplyLibreCalibration, "Use libre slope & offset"),
        // Second checkbox here is repurposed (not calibration): ON = hide insulin activity + all 3
        // carb-related series, BGL/basal/annotation rows stay. Independent of the other entries above.
        GraphToggleEntry("Graph: Graph5 panel", BooleanKey.ApsAutoIsfShowGraph5, BooleanKey.ApsAutoIsfGraph5BglOnly, "BGL only (hide IA/carbs x3)")
    )

    // Added 2026-08-23: Tier 3 UAM Boost's three tuning parameters, on list2 rather than list1 per
    // explicit request. Reuses TtCode.Stepped (list1's own numeric-nudge shape, see its doc comment) --
    // the *DownTT/*UpTT pair each maps to matches BoostScaleDownTT/UpTT etc. in
    // OpenAPSAutoISFPlugin.kt's directTtCodeForRunKey. Placed between the direct actions and the graph
    // entries below (which must stay last, see graphToggleEntries' own comment).
    private val list2SteppedEntries = listOf(
        TtCode.Stepped(
            "Boost scale (boost_scale)", 5.182, 5.184, "-0.25", "+0.25",
            currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfUamBoostScale))}" }
        ),
        TtCode.Stepped(
            "Boost max (boost_max, U)", 5.186, 5.188, "-0.25", "+0.25",
            currentValue = {
                val cap = DoubleKey.ApsAutoIsfUamBoostMaxBolus
                "Current: ${"%.2f".format(preferences.get(cap).coerceIn(cap.min, cap.max))}U"
            }
        ),
        TtCode.Stepped(
            "Boost max IOB (% of max_iob)", 5.190, 5.192, "-5%", "+5%",
            currentValue = { "Current: ${"%.1f".format(preferences.get(DoubleKey.ApsAutoIsfUamBoostMaxIobPercent))}%" }
        )
    )

    // Every List2 AnyDesk click records the same "ADesk" command Note on the device where it was
    // pressed. Client clicks can upload it to NS; local-test execution does not depend on that sync.
    // Has no repeat-interval guard of its own. Client also queues relay TT 5.178; while a real
    // temporary target is active it waits (setRelayTt's 5-min retry) rather than replacing it, so the
    // Note is the only transport until then.
    private fun saveAnyDeskRestartCommandNote(
        allowLocalTest: Boolean = false,
        onSaved: () -> Unit
    ) {
        if (!allowLocalTest && !config.AAPSCLIENT) return
        val note = "ADesk"
        val therapyEvent = TE(
            timestamp = NoteTimestampAllocator.next(dateUtil.now()),
            type = TE.Type.NOTE,
            glucoseUnit = profileFunction.getUnits()
        ).apply {
            this.note = note
            duration = TimeUnit.MINUTES.toMillis(1)
        }
        disposable += persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = therapyEvent,
            action = Action.CAREPORTAL,
            source = Sources.Automation,
            note = if (allowLocalTest) "AnyDesk restart command (local test)" else "AnyDesk restart command",
            listValues = listOf(ValueWithUnit.SimpleString(note))
        ).subscribe(
            {
                rxBus.send(EventRefreshOverview("AnyDesk restart Note", true))
                onSaved()
            },
            { error -> aapsLogger.error(LTag.CORE, "Failed to save ADesk command Note", error) }
        )
    }

    // Queue the local test through the real receiving-side handler instead of bypassing it with a
    // direct broadcast. AcLTx means the trigger was accepted/dispatched, not that Tasker or AnyDesk
    // completed. Making the revision newer than both stored cursors also survives restarts.
    private fun queueAnyDeskRestartLocalTest() {
        val commandRevision = preferences.get(LongKey.ApsAutoIsfAnyDeskSecondaryCommandAt)
        val handledRevision = preferences.get(LongKey.ApsAutoIsfAnyDeskTaskerHandledAt)
        val nextRevision = maxOf(dateUtil.now(), commandRevision + 1L, handledRevision + 1L)
        preferences.put(LongKey.ApsAutoIsfAnyDeskSecondaryCommandAt, nextRevision)
        preferences.put(LongKey.ApsAutoIsfAnyDeskLocalCommandAt, nextRevision)
        aapsLogger.info(LTag.CORE, "ADesk local-test command queued for AAPS AnyDesk launch")
        rxBus.send(EventRefreshOverview("AnyDesk local trigger queued", true))
    }

    private fun runBasalDirectAction(action: BasalDirectAction) {
        // 2026-11-16, per explicit request: "Send AnyDesk restart" is shown on every phone, so the row numbers match v4. On the loop
        // phone itself it records the ADesk note and starts AnyDesk here, as the local test does: a relay TT would be a real target.
        if (action == BasalDirectAction.ANYDESK_LOCAL_TEST || (action == BasalDirectAction.ANYDESK_RESTART && !config.AAPSCLIENT)) {
            saveAnyDeskRestartCommandNote(allowLocalTest = true) {
                queueAnyDeskRestartLocalTest()
            }
            return
        }
        if (action == BasalDirectAction.ANYDESK_RESTART) {
            // The ADesk Note goes out immediately, always. The relay TT is always handed to
            // setRelayTt(), which never cancels/replaces a real temporary target: if one is active it
            // queues the relay and retries every 5 min until the slot is free (changed 2026-09-19 at
            // explicit request -- previously an active TT meant Note-only and the relay TT was dropped).
            saveAnyDeskRestartCommandNote {
                setRelayTt(action.clientRelayMmol, "AnyDesk restart double-tap action")
            }
            return
        }
        if (config.AAPSCLIENT) {
            setRelayTt(action.clientRelayMmol, "basal double-tap action")
        } else {
            when (action) {
                BasalDirectAction.MJ_START ->
                    rxBus.send(EventMjUserAction(EventMjUserAction.Action.START, directMenu = true))

                BasalDirectAction.MJ_RESTORE ->
                    rxBus.send(EventMjUserAction(EventMjUserAction.Action.RESTORE, directMenu = true))

                BasalDirectAction.STEROID_START ->
                    rxBus.send(EventSteroidUserAction(directMenu = true))

                BasalDirectAction.STEROID_INCREASE_130 ->
                    rxBus.send(
                        EventSteroidUserAction(
                            action = EventSteroidUserAction.Action.INCREASE_130,
                            directMenu = true
                        )
                    )

                BasalDirectAction.STEROID_INCREASE_150 ->
                    rxBus.send(
                        EventSteroidUserAction(
                            action = EventSteroidUserAction.Action.INCREASE_150,
                            directMenu = true
                        )
                    )

                BasalDirectAction.STEROID_INCREASE_190 ->
                    rxBus.send(
                        EventSteroidUserAction(
                            action = EventSteroidUserAction.Action.INCREASE_190,
                            directMenu = true
                        )
                    )

                BasalDirectAction.STEROID_INCREASE_250 ->
                    rxBus.send(
                        EventSteroidUserAction(
                            action = EventSteroidUserAction.Action.INCREASE_250,
                            directMenu = true
                        )
                    )

                BasalDirectAction.STEROID_INCREASE_300 ->
                    rxBus.send(
                        EventSteroidUserAction(
                            action = EventSteroidUserAction.Action.INCREASE_300,
                            directMenu = true
                        )
                    )

                BasalDirectAction.STEROID_TURN_OFF ->
                    rxBus.send(
                        EventSteroidUserAction(
                            action = EventSteroidUserAction.Action.TURN_OFF,
                            directMenu = true
                        )
                    )

                BasalDirectAction.MJ_BUTTONS_TOGGLE,
                BasalDirectAction.STEROID_BUTTON_TOGGLE,
                BasalDirectAction.TIER3_BOOST_TOGGLE,
                BasalDirectAction.PROFILE_BATCH_AUTO_TOGGLE,
                BasalDirectAction.PROFILE_BATCH_REVERT_TOGGLE,
                BasalDirectAction.PROFILE_BATCH_REVERT_C_TOGGLE,
                BasalDirectAction.UKF1_DOSING_TOGGLE,
                BasalDirectAction.LOCATION_SMS_TOGGLE,
                BasalDirectAction.LOCATION_SMS_THIS_PHONE,
                BasalDirectAction.ADB_START_ATTEMPT,
                BasalDirectAction.FAST_RISE_TOGGLE,
                BasalDirectAction.LOW_REBOUND_GUARD_TOGGLE,
                BasalDirectAction.T3_UNRESTRICTED_TOGGLE,
                BasalDirectAction.INSULIN_TOTALS_ROW_TOGGLE,
                BasalDirectAction.HP1_OVERRIDE_TOGGLE,
                BasalDirectAction.LIVE_MJ_STATE_TOGGLE,
                BasalDirectAction.LOOP_INTERVAL_TOGGLE,
                BasalDirectAction.LIVE_STEPS_ON_VIRTUAL_TOGGLE ->
                    rxBus.send(EventAutoIsfDirectTtCode(action.clientRelayMmol))

                // Unreachable here -- the early-return guards above (action == ANYDESK_RESTART /
                // ANYDESK_LOCAL_TEST) always exit before this when is reached for either case. Listed
                // explicitly (not folded into an else) so a genuinely new BasalDirectAction value still
                // fails to compile until handled.
                BasalDirectAction.ANYDESK_RESTART -> Unit
                BasalDirectAction.ANYDESK_LOCAL_TEST -> Unit
            }
        }
    }

    // Entry point for double-tap list2 (basal rate icon area): BasalDirectAction's real actions,
    // followed by GraphToggleEntry rows appended at the end (Graph5 last -- see graphToggleEntries).
    // Extracted out of basalGestureDetector.onDoubleTap so that cancelling an INNER confirmation/popup
    // can re-show this same list instead of dismissing out to the plain Overview screen behind it --
    // same pattern/rationale as showTtCodesListDialog() on list1 (IOB icon area).
    // OKDialog.showConfirmation's 5-arg (title, message, ok, cancel) overload is used instead of the
    // simpler 3-arg one specifically so a cancel callback can be supplied.
    // Added 2026-08-23: BasalDirectAction never had a "current value" shown before confirming, unlike
    // TtCode.Single/Stepped's own currentValue reader on list 1 -- real gap, most noticeable on the
    // toggle-shaped rows (MJ/steroid Kotlin button, Tier 3 Boost, UKF1-dosing) where "current" is exactly
    // what you need to see before deciding whether to flip it. null for the plain one-shot triggers
    // (MJ_START/RESTORE, ANYDESK_*) where there's no boolean state to show.
    // Same AAPSCLIENT-mirror gap as displayedTtCurrentValue()'s when(code) table, found 2026-08-28 while
    // fixing that one: these 4 toggle rows read the raw local preference unconditionally, but on Client
    // that value is never touched (the *TogTT handlers that actually flip it only run inside invoke(),
    // which never executes on Client) -- so it showed Client's own stale value instead of Live's real
    // one. mirroredOrLocalBoolean() below mirrors mirroredListSetting's own AAPSCLIENT branching.
    private fun basalDirectActionCurrentValue(action: BasalDirectAction): String? {
        if (config.AAPSCLIENT && ClientLocalListCodes.supports(action.clientRelayMmol)) {
            loopListLine(action.clientRelayMmol.toString())?.let { return it }
        }
        return when (action) {
            BasalDirectAction.MJ_BUTTONS_TOGGLE      -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfMjKotlinButtonsEnabled)
            BasalDirectAction.STEROID_BUTTON_TOGGLE  -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfSteroidKotlinButtonEnabled)
            BasalDirectAction.TIER3_BOOST_TOGGLE     -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfUamBoostEnabled)
            BasalDirectAction.PROFILE_BATCH_AUTO_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfProfileBatchAutoEnabled)
            BasalDirectAction.PROFILE_BATCH_REVERT_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfProfileBatchRevertEnabled)
            BasalDirectAction.PROFILE_BATCH_REVERT_C_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfProfileBatchRevertCEnabled)
            BasalDirectAction.UKF1_DOSING_TOGGLE     -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfUseUkf1ForDosing)
            BasalDirectAction.LOCATION_SMS_TOGGLE    -> mirroredOrLocalBoolean(BooleanKey.AutomationCodedLocationsEnabled)
            BasalDirectAction.LIVE_STEPS_ON_VIRTUAL_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfUseLiveStepsOnVirtual)
            BasalDirectAction.FAST_RISE_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfFastRiseEnabled)
            BasalDirectAction.LOW_REBOUND_GUARD_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfLowReboundGuardEnabled)
            BasalDirectAction.T3_UNRESTRICTED_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled)
            BasalDirectAction.INSULIN_TOTALS_ROW_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfShowInsulinTotals)
            BasalDirectAction.HP1_OVERRIDE_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfHp1OverrideEnabled)
            BasalDirectAction.LIVE_MJ_STATE_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfUseLiveMjStateOnVirtual)
            BasalDirectAction.LOOP_INTERVAL_TOGGLE -> mirroredOrLocalBoolean(BooleanKey.ApsAutoIsfLoopEveryMinute)
                .replace("OFF", "every 5 min").replace("ON", "every 1 min")
            BasalDirectAction.LOCATION_SMS_THIS_PHONE -> {
                if (config.AAPSCLIENT) {
                    val designated = mirroredAutoIsfSettings()[StringKey.AutomationLocationSmsDeviceModel.key]
                        ?: return loopListLine(action.clientRelayMmol.toString()) ?: loopValueUnavailable()
                    val state = if (designated.isBlank()) "OFF (no phone sends)" else "ON ($designated)"
                    loopValueLine(state)
                } else {
                    val designated = preferences.get(StringKey.AutomationLocationSmsDeviceModel).trim()
                    val model = Build.MODEL.orEmpty().trim().ifBlank { "(unknown model)" }
                    if (designated.isEmpty()) "Current: OFF (no phone sends). This loop phone model: $model"
                    else "Current: ON ($designated). This loop phone model: $model"
                }
            }
            // profileFunction.getProfileName() is unaffected by the above -- it reflects real NS-synced
            // ProfileSwitch treatments (normal sync), not a bespoke preference, so it's already correct on Client.
            BasalDirectAction.STEROID_START, BasalDirectAction.STEROID_INCREASE_130, BasalDirectAction.STEROID_INCREASE_150,
            BasalDirectAction.STEROID_INCREASE_190, BasalDirectAction.STEROID_INCREASE_250, BasalDirectAction.STEROID_INCREASE_300, BasalDirectAction.STEROID_TURN_OFF -> {
                val current = "Current profile: ${profileFunction.getProfileName()}"
                val target = if (config.AAPSCLIENT) loopListValue(action.clientRelayMmol.toString()) else null
                if (target == null) current else "$current\n" + rh.gs(R.string.direct_list_loop_target_profile, target)
            }
            else -> null
        }
    }

    private fun mirroredOrLocalBoolean(key: BooleanKey): String =
        if (config.AAPSCLIENT) mirroredListSetting(key.key) { mirroredBoolean(it) }
        else "Current: ${if (preferences.get(key)) "ON" else "OFF"}"

    // 2026-12-30: list2NewestNnn(), newestApkSummaryForList2() and list2ActionLabel() went with the two
    // APK rows above. They only read the newest archive number so those rows could show it. The number
    // itself is still kept on the phone that has it: OpenAPSAutoISFPlugin.rememberNewestApkNnnFromDisk()
    // writes LongKey.ApsAutoIsfApkNewestNnn. It is no longer sent to the Client, because only those two
    // rows read it there.

    private fun basalDirectActionConfirmation(action: BasalDirectAction): String {
        if (action == BasalDirectAction.LOCATION_SMS_THIS_PHONE) {
            val current = basalDirectActionCurrentValue(action) ?: ""
            return if (config.AAPSCLIENT)
                "$current\n\nThis tap does reach Live (TT 5.204). Live turns sending ON or OFF and stores its own Android model — you do not type a model number. Client only relays the tap. The HmEnt/HmLve SMS, CarePortal notes and AnyDesk still come from Live, not from this Client phone."
            else
                "$current\n\nTurn ON or OFF whether THIS loop phone may send location SMS, CarePortal notes and AnyDesk. ON stores this phone's Android model; OFF clears it so nobody sends."
        }
        if (action != BasalDirectAction.ANYDESK_RESTART || !config.AAPSCLIENT) {
            val question = rh.gs(R.string.run_question, action.label)
            return basalDirectActionCurrentValue(action)?.let { "$it\n\n$question" } ?: question
        }
        return if (persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) != null) {
            "An active temporary target exists and will be preserved.\n\n" +
                "Send the AnyDesk restart by ADesk NS Note now? The 5-minute relay TT will wait (retrying every 5 minutes) until the active target has ended."
        } else {
            "No active temporary target exists.\n\n" +
                "Send the AnyDesk restart by ADesk NS Note and a 5-minute relay TT?\n\n" +
                "Warning: the relay TT will temporarily become the active target."
        }
    }

    private fun showBasalDirectActionListDialog() {
        activity?.let { act ->
            // 2026-11-16, per explicit request: every row on every phone (AnyDesk restart was Client only), so the numbers match v4.
            // 2026-11-16, per explicit request: no separate AnyDesk local-test row any more. Row 25 "Send AnyDesk restart" restarts it on
            // a loop phone, and on a Client asks this phone or the loop phone, as v4.
            val actionEntries = BasalDirectAction.values().filter { it != BasalDirectAction.ANYDESK_LOCAL_TEST }
            // 2026-11-16, per explicit request: MJ state copy goes after the Boost rows, so the rows shared with v4 have the same numbers
            // in both: actions, Boost rows, MJ state copy, then the two graph rows.
            val tail = setOf(BasalDirectAction.LIVE_MJ_STATE_TOGGLE)
            val mainEntries = actionEntries.filter { it !in tail }
            val tailEntries = actionEntries.filter { it in tail }
            // Numbered by place on screen (2026-10-07), as in the KMP lists.
            val labels = (mainEntries.map { it.label } + list2SteppedEntries.map { it.label } +
                tailEntries.map { it.label } + graphToggleEntries.map { it.label })
                .mapIndexed { index, label -> "${index + LIST2_FIRST_NUMBER}. $label" }
            val adapter = object : ArrayAdapter<String>(act, 0, labels) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val tv = convertView as? TextView ?: TextView(act).apply {
                        setPadding(24, 8, 24, 8)
                        textSize = 15f
                    }
                    tv.text = getItem(position)
                    return tv
                }
            }
            androidx.appcompat.app.AlertDialog.Builder(act)
                .setTitle("Direct actions" + if (config.AAPSCLIENT) queuedRelayTitleSuffix() else "")
                .setAdapter(adapter) { _, which ->
                    val steppedEnd = mainEntries.size + list2SteppedEntries.size
                    val action = when {
                        which < mainEntries.size -> mainEntries[which]
                        which >= steppedEnd && which < steppedEnd + tailEntries.size -> tailEntries[which - steppedEnd]
                        else -> null
                    }
                    if (action == BasalDirectAction.ANYDESK_RESTART && config.AAPSCLIENT) {
                        // 2026-11-16, per explicit request: which phone. This phone = the old local test (ADesk note, AnyDesk here);
                        // loop phone = the ADesk note and the relay TT, with the usual confirmation.
                        androidx.appcompat.app.AlertDialog.Builder(act)
                            .setTitle(action.label)
                            .setMessage("Restart AnyDesk on this phone or on the loop phone?")
                            .setPositiveButton(R.string.direct_list_loop_phone) { _, _ ->
                                OKDialog.showConfirmation(
                                    act,
                                    act.getString(app.aaps.core.ui.R.string.confirmation),
                                    appliesToPhoneLine(bothOffered = false) + "\n\n" + basalDirectActionConfirmation(action),
                                    Runnable { runBasalDirectAction(action); showBasalDirectActionListDialog() },
                                    Runnable { showBasalDirectActionListDialog() }
                                )
                            }
                            .setNeutralButton(R.string.direct_list_this_phone) { _, _ ->
                                runBasalDirectAction(BasalDirectAction.ANYDESK_LOCAL_TEST)
                                showBasalDirectActionListDialog()
                            }
                            .setNegativeButton(app.aaps.core.ui.R.string.cancel) { _, _ -> showBasalDirectActionListDialog() }
                            .setOnCancelListener { showBasalDirectActionListDialog() }
                            .show()
                    } else if (action != null) {
                        val code = action.clientRelayMmol
                        val localValue = if (config.AAPSCLIENT) ClientLocalListCodes.toggleValue(preferences, code) else null
                        if (localValue == null) {
                            OKDialog.showConfirmation(
                                act,
                                act.getString(app.aaps.core.ui.R.string.confirmation),
                                appliesToPhoneLine(bothOffered = false) + "\n\n" + basalDirectActionConfirmation(action),
                                Runnable { runBasalDirectAction(action); showBasalDirectActionListDialog() },
                                Runnable { showBasalDirectActionListDialog() }
                            )
                        } else {
                            val value = if (action == BasalDirectAction.LOOP_INTERVAL_TOGGLE) {
                                if (localValue) "every 1 min" else "every 5 min"
                            } else if (localValue) "ON" else "OFF"
                            val localLine = rh.gs(R.string.direct_list_this_phone_value, value)
                            val remoteLine = basalDirectActionCurrentValue(action) ?: loopValueUnavailable()
                            androidx.appcompat.app.AlertDialog.Builder(act)
                                .setTitle(action.label)
                                .setMessage(appliesToPhoneLine(bothOffered = true) + "\n\n$remoteLine\n$localLine")
                                .setPositiveButton(R.string.direct_list_loop_phone) { _, _ ->
                                    runBasalDirectAction(action)
                                    showBasalDirectActionListDialog()
                                }
                                .setNeutralButton(R.string.direct_list_this_phone) { _, _ ->
                                    applyListCodeOnThisPhone(code)
                                    showBasalDirectActionListDialog()
                                }
                                .setNegativeButton(app.aaps.core.ui.R.string.cancel) { _, _ -> showBasalDirectActionListDialog() }
                                .setOnCancelListener { showBasalDirectActionListDialog() }
                                .show()
                        }
                    } else if (which < steppedEnd) {
                        val entry = list2SteppedEntries[which - mainEntries.size]
                        showSteppedDialog(
                            act, entry,
                            onApply = { applyTtControl(it, origin = "basal double-tap action") },
                            onReturn = { showBasalDirectActionListDialog() },
                            onApplyHere = if (localListCodeAllowed(entry.down, entry.up)) ::applyListCodeOnThisPhone else null
                        )
                    } else {
                        val entry = graphToggleEntries[which - actionEntries.size - list2SteppedEntries.size]
                        val calibBox = CheckBox(act).apply {
                            text = entry.calibLabel
                            isChecked = entry.calibKey?.let { preferences.get(it) } ?: true
                            isEnabled = entry.calibKey != null
                        }
                        val showBox = CheckBox(act).apply {
                            text = if (config.AAPSCLIENT) rh.gs(R.string.direct_list_local_graph_on) else "Graph on"
                            isChecked = preferences.get(entry.showKey)
                        }
                        val container = LinearLayout(act).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(48, 24, 48, 0)
                            addView(calibBox)
                            addView(showBox)
                        }
                        androidx.appcompat.app.AlertDialog.Builder(act)
                            .setTitle(entry.label)
                            .setView(container)
                            .setPositiveButton(rh.gs(app.aaps.core.ui.R.string.ok)) { _, _ ->
                                preferences.put(entry.showKey, showBox.isChecked)
                                entry.calibKey?.let { preferences.put(it, calibBox.isChecked) }
                                rxBus.send(EventRefreshOverview("UKF graph setting changed", true))
                            }
                            .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ -> showBasalDirectActionListDialog() }
                            .setOnCancelListener { showBasalDirectActionListDialog() }
                            .show()
                    }
                }
                .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel), null)
                .show()
        }
    }

    // Text of the sensitivity dialog, refreshed with the sensitivity line; a single tap on the ISF icon shows it.
    private var isfDialogTextCached: String? = null

    // 2026-10-10, per explicit request: a double-tap on the ISF icon opens List 3 (one row so far: Clean graph).
    // A single tap or long press shows sensitivity details. The dedicated AIV chip opens the history table.
    private val isfGestureDetector by lazy {
        android.view.GestureDetector(requireContext(), object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                showSensitivityDialog()
                return true
            }

            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                showList3Dialog()
                return true
            }

            override fun onLongPress(e: android.view.MotionEvent) {
                showSensitivityDialog()
            }
        })
    }

    private fun showSensitivityDialog() {
        isfDialogTextCached?.let { text -> activity?.let { OKDialog.show(it, rh.gs(app.aaps.core.ui.R.string.sensitivity), text) } }
    }

    private fun openAutoIsfHistory() {
        aapsLogger.info(LTag.CORE, "EXPORT_STATUS trigger=ISF_LONG_PRESS component=REQUEST result=STARTED")
        // The dialog writes and uploads AIV first, then starts logs from its cloud-completion
        // callback. This guarantees AVLs/AVLf -> AVCs/AVCf -> LGsP ordering.
        uiInteraction.runAutoISFHistoryDialog(childFragmentManager)
    }

    // List 3 (a display list). Loop phone and virtual phone: items 1 and 2 are applied right here (applyTtControl, which also writes the
    // note). Client: items 1 and 2 change THIS phone's own display only (2026-10-10, per explicit request: it is only a display matter),
    // items 3 and 4 are the same two actions relayed to the loop phone as a TT plus a note.
    /**
     * The reversion tier, to read only, e.g. "-> B (day floor)" (2026-12-25, per explicit request): where the roles go
     * back to when the rules holding them let go. Empty when nothing is holding, which means the tier in force is also
     * the one that stands.
     *
     * Not the current tier, which the profile line already shows and which can be a different rung. Read from the loop
     * plugin so the rules are not repeated here; a client has none of the saved state and gets an empty answer.
     */
    private fun reversionTierText(): String =
        (activePlugin.activeAPS as? ProfileRoleSynchronizer)?.roleReversionText().orEmpty()

    private fun showList3Dialog() {
        val act = activity ?: return
        val client = config.AAPSCLIENT
        // No row is ever left out and the numbering runs on from List 2 (2026-12-26, per explicit request): the reversion
        // tier is row 75 here as it is in v4, so the graph rows keep the same numbers in both. It is there to read only.
        val tierLine = reversionTierText()
        val tierText = "$LIST3_FIRST_NUMBER. Reversion tier (view only): " +
            tierLine.ifEmpty { "none now - the tier in force is the one that stands" }
        val graph = if (client) arrayOf(
            "Clean graph, no text (this phone)", "Graph back to normal (this phone)",
            "Clean graph, no text (loop phone)", "Graph back to normal (loop phone)"
        ) else arrayOf("Clean graph, no text", "Graph back to normal")
        val items = arrayOf(tierText) + graph.mapIndexed { i, label -> "${i + LIST3_FIRST_NUMBER + 1}. $label" }
        androidx.appcompat.app.AlertDialog.Builder(act)
            .setTitle("List 3")
            .setItems(items) { _, index ->
                // Row 75 is the reversion tier, there to read only: a tap on it does nothing.
                if (index == 0) return@setItems
                val which = index - 1
                val reset = which % 2 == 1
                val remote = client && which >= 2
                // 2026-12-30, per explicit request: a master said nothing at all here, so the title names the
                // phone on every phone, as Lists 1 and 2 now do in their message.
                val whereText = if (!client) " (on this phone)" else if (remote) " (on the loop phone)" else " (on this phone only)"
                androidx.appcompat.app.AlertDialog.Builder(act)
                    .setTitle((if (reset) "Graph back to normal" else "Clean graph, no text") + whereText)
                    .setMessage(
                        if (reset) "Shows the SMB dose labels and BGL arrowheads again, the normal line colours, and the text lines on the graphs."
                        else "Hides SMB dose labels and BGL arrowheads, shows a plain solid green line, and hides the text lines on the graphs " +
                            "(only the hypoprediction line stays). The 'back to normal' item or Settings > AutoISF brings them back."
                    )
                    .setPositiveButton(rh.gs(app.aaps.core.ui.R.string.ok)) { _, _ ->
                        if (client && !remote) {
                            // This phone's display only: no TT, no note.
                            PointsWithLabelGraphSeries.showSmbLabels = reset
                            PointsWithLabelGraphSeries.basalToggleIndex = if (reset) 0 else 2
                            preferences.put(BooleanKey.ApsAutoIsfShowGraphText, reset)
                            rxBus.send(EventRefreshOverview("list3Local", now = true))
                        } else if (reset) applyTtControl(5.246, "List 3: graph back to normal")
                        else applyTtControl(5.244, "List 3: clean graph, no text")
                    }
                    .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ -> showList3Dialog() }
                    .setOnCancelListener { showList3Dialog() }
                    .show()
            }
            .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel), null)
            .show()
    }

    private val basalGestureDetector by lazy {
        android.view.GestureDetector(requireContext(), object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                activity?.let { OKDialog.show(it, rh.gs(app.aaps.core.ui.R.string.basal), basalDialogTextCached) }
                return true
            }

            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                showBasalDirectActionListDialog()
                return true
            }

            override fun onLongPress(e: android.view.MotionEvent) {
                PointsWithLabelGraphSeries.basalToggleIndex += 1
                PointsWithLabelGraphSeries.carbLine1QuickShow = PointsWithLabelGraphSeries.basalToggleIndex != 0
                rxBus.send(EventRefreshOverview("toggleBglArrowheads", now = true))
            }
        })
    }

    // Created ONCE (not per-refresh) — double-tap detection needs the same detector instance to see
    // both taps of a pair. Rebuilding it inside updateIobCob()'s periodic refresh meant a refresh
    // landing between the two taps of a double-tap swapped in a brand-new detector that never saw the
    // first tap, so every double-tap attempt was silently evaluated as two isolated single-taps
    // instead (each firing immediately once ITS OWN detector's timeout passed).
    private val iobGestureDetector by lazy {
        android.view.GestureDetector(requireContext(), object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                activity?.let { OKDialog.show(it, rh.gs(app.aaps.core.ui.R.string.iob), iobDialogTextCached) }
                return true
            }

            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                showTtCodesListDialog()
                return true
            }

            override fun onLongPress(e: android.view.MotionEvent) {
                PointsWithLabelGraphSeries.showSmbLabels = !PointsWithLabelGraphSeries.showSmbLabels
                // Always reset the basal-toggle preset back to 0 (normal ISF colors, transparent noisy
                // line) regardless of which direction showSmbLabels just went — a "reset to normal" for
                // the other display settings, independent of the SMB-label state.
                PointsWithLabelGraphSeries.basalToggleIndex = 0
                // A direct IOB-icon long-press forces line1 (Carbs Absorption) ON, grouped with
                // push1/push2's behavior on the basal icon -- this is deliberate despite this same press
                // ALSO resetting basalToggleIndex to 0 above: that reset is this action's own unrelated
                // side effect, not a push0 press, so it must not turn line1 off (see carbLine1QuickShow's
                // doc comment).
                PointsWithLabelGraphSeries.carbLine1QuickShow = true
                // Re-decide the green-line annotation's top/under-target position from the current BGL,
                // right now — this is the only place that decision gets refreshed (see
                // refreshAnnotationPosition() doc comment); draw() no longer recomputes it every redraw.
                PointsWithLabelGraphSeries.refreshAnnotationPosition()
                rxBus.send(EventRefreshOverview("toggleSmbLabels", now = true))
            }
        })
    }

    @SuppressLint("SetTextI18n")
    fun updateBg() {
        val lastBg = lastBgData.lastBg()
        val lastBgColor = lastBgData.lastBgColor(context)
        val isActualBg = lastBgData.isActualBg()
        val glucoseStatus = glucoseStatusProvider.glucoseStatusData
        val acceleration = (glucoseStatus as? GlucoseStatusAutoIsf)?.bgAcceleration?.takeIf { it.isFinite() }
        val trendDescription = trendCalculator.getTrendDescription(iobCobCalculator.ads)
        val trendArrow = trendCalculator.getTrendArrow(iobCobCalculator.ads)
        val lastBgDescription = lastBgData.lastBgDescription()
        // Feed the graph's live-position green-line annotation (see PointsWithLabelGraphSeries):
        // current BGL (raw mg/dL — only ever compared against mg/dL literal thresholds there) and the
        // active profile's target (low==high target, per user's own profile setup). The target MUST be
        // converted to the user's display units here, via the same profileUtil.fromMgdlToUnits() the
        // graph's own data points use for their Y value — the target is compared against the graph's
        // Y-axis/viewport, which is scaled in display units, not mg/dL. (A prior version stored raw
        // mg/dL there and the label rendered off-canvas as a result — this fixes that.)
        lastBg?.recalculated?.let { PointsWithLabelGraphSeries.currentBgMgdl = it }
        profileFunction.getProfile()?.getTargetLowMgdl()?.let {
            PointsWithLabelGraphSeries.currentTargetInDisplayUnits = profileUtil.fromMgdlToUnits(it)
        }
        // Also re-check the green-line/steps-row HIGH/LOW position every 15 min on its own, not just on
        // the IOB long-press — same refreshAnnotationPosition() the long-press calls.
        if (dateUtil.now() - lastAnnotationPositionAutoRefresh >= 15 * 60_000L) {
            PointsWithLabelGraphSeries.refreshAnnotationPosition()
            lastAnnotationPositionAutoRefresh = dateUtil.now()
        }
        runOnUiThread {
            _binding ?: return@runOnUiThread
            binding.infoLayout.bg.text = profileUtil.fromMgdlToStringInUnits(lastBg?.recalculated)
            binding.infoLayout.bgAcceleration.text = acceleration?.let { decimalFormatter.to2Decimal(profileUtil.fromMgdlToUnits(it)) }
                ?: rh.gs(app.aaps.core.ui.R.string.value_unavailable_short)
            binding.infoLayout.bg.setTextColor(lastBgColor)
            trendArrow?.let { binding.infoLayout.arrow.setImageResource(it.directionToIcon()) }
            binding.infoLayout.arrow.visibility = (trendArrow != null).toVisibilityKeepSpace()
            binding.infoLayout.arrow.setColorFilter(lastBgColor)
            binding.infoLayout.arrow.contentDescription = lastBgDescription + " " + rh.gs(app.aaps.core.ui.R.string.and) + " " + trendDescription

            if (glucoseStatus != null) {
                binding.infoLayout.deltaLarge.text = profileUtil.fromMgdlToSignedStringInUnits(glucoseStatus.delta)
                binding.infoLayout.deltaLarge.setTextColor(lastBgColor)
                binding.infoLayout.delta.text = profileUtil.fromMgdlToSignedStringInUnits(glucoseStatus.delta)
                binding.infoLayout.avgDelta.text = profileUtil.fromMgdlToSignedStringInUnits(glucoseStatus.shortAvgDelta)
                binding.infoLayout.longAvgDelta.text = profileUtil.fromMgdlToSignedStringInUnits(glucoseStatus.longAvgDelta)
            } else {
                binding.infoLayout.deltaLarge.text = ""
                binding.infoLayout.delta.text = "Δ " + rh.gs(app.aaps.core.ui.R.string.value_unavailable_short)
                binding.infoLayout.avgDelta.text = ""
                binding.infoLayout.longAvgDelta.text = ""
            }

            // strike through if BG is old
            binding.infoLayout.bg.paintFlags =
                if (!isActualBg) binding.infoLayout.bg.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                else binding.infoLayout.bg.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()

            // The same value under the hours drop-down on the graph, so it never scrolls away (2026-10-27, per explicit
            // request). Same colour and strike-through as the big BG; not shown while an older window is on screen.
            binding.graphsLayout.graphBgValue.text = binding.infoLayout.bg.text
            binding.graphsLayout.graphBgValue.setTextColor(lastBgColor)
            binding.graphsLayout.graphBgValue.paintFlags =
                if (!isActualBg) binding.graphsLayout.graphBgValue.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                else binding.graphsLayout.graphBgValue.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            binding.graphsLayout.graphBgValue.visibility = if (lastBg != null && historicalStartTime == null) View.VISIBLE else View.GONE
            binding.graphsLayout.graphCurrentTime.text = MasterGraphTime.withFreeStorage(
                MasterGraphTime.timeString(binding.root.context, dateUtil, dateUtil.now(), MasterGraphTime.forClient(config, preferences)),
                config, dateUtil.now(), preferences
            )
            binding.graphsLayout.graphCurrentTime.visibility = binding.graphsLayout.graphBgValue.visibility

            val outDate = (if (!isActualBg) rh.gs(R.string.a11y_bg_outdated) else "")
            binding.infoLayout.bg.contentDescription = rh.gs(R.string.a11y_blood_glucose) + " " + binding.infoLayout.bg.text.toString() + " " + lastBgDescription + " " + outDate

            binding.infoLayout.timeAgo.text = dateUtil.minOrSecAgo(rh, lastBg?.timestamp)
            binding.infoLayout.timeAgo.contentDescription = dateUtil.minAgoLong(rh, lastBg?.timestamp)
            binding.infoLayout.timeAgoShort.text = dateUtil.minAgoShort(lastBg?.timestamp)

            val qualityIcon = bgQualityCheck.icon()
            if (qualityIcon != 0) {
                binding.infoLayout.bgQuality.visibility = View.VISIBLE
                binding.infoLayout.bgQuality.setImageResource(qualityIcon)
                binding.infoLayout.bgQuality.contentDescription = rh.gs(R.string.a11y_bg_quality) + " " + bgQualityCheck.stateDescription()
                binding.infoLayout.bgQuality.setOnClickListener {
                    context?.let { context -> OKDialog.show(context, rh.gs(R.string.data_status), bgQualityCheck.message) }
                }
            } else {
                binding.infoLayout.bgQuality.visibility = View.GONE
            }
            binding.infoLayout.simpleMode.visibility = preferences.simpleMode.toVisibility()
        }
    }

    private fun updateProfile() {
        val profile = profileFunction.getProfile()
        // 2026-12-06, per explicit request: while the profile is still loading the last label stays, so the chip does not blink out
        val runningName = if (profile == null) "" else profileFunction.getOriginalProfileName()
        // Same test the ribbon colour uses below: anything but a plain permanent 100% means a reduction is standing
        val reductionRuns = (profile as? ProfileSealed.EPS)?.value?.let {
            it.originalPercentage != 100 || it.originalTimeshift != 0L || it.originalDuration != 0L
        } == true
        // The suffix hangs off a tier, never alone: with no tier the chip stays hidden, as it was before, rather
        // than appearing as a bare "-B" on a setup whose roles name no tier profile.
        val baseTier = if (runningName.isBlank()) "" else tierChipLabel(runningName)
        val tierLabel = if (runningName.isBlank()) lastTierLabel
        else (if (baseTier.isEmpty()) "" else baseTier + storedTierSuffix(reductionRuns)).also { lastTierLabel = it }
        runOnUiThread {
            _binding ?: return@runOnUiThread
            val profileBackgroundColor = profile?.let {
                if (it is ProfileSealed.EPS) {
                    if (it.value.originalPercentage != 100 || it.value.originalTimeshift != 0L || it.value.originalDuration != 0L)
                        app.aaps.core.ui.R.attr.ribbonWarningColor
                    else app.aaps.core.ui.R.attr.ribbonDefaultColor
                } else app.aaps.core.ui.R.attr.ribbonDefaultColor
            } ?: app.aaps.core.ui.R.attr.ribbonCriticalColor

            val profileTextColor = profile?.let {
                if (it is ProfileSealed.EPS) {
                    if (it.value.originalPercentage != 100 || it.value.originalTimeshift != 0L || it.value.originalDuration != 0L)
                        app.aaps.core.ui.R.attr.ribbonTextWarningColor
                    else app.aaps.core.ui.R.attr.ribbonTextDefaultColor
                } else app.aaps.core.ui.R.attr.ribbonTextDefaultColor
            } ?: app.aaps.core.ui.R.attr.ribbonTextDefaultColor
            setRibbon(binding.activeProfile, profileTextColor, profileBackgroundColor, profileFunction.getProfileNameWithRemainingTime())
            binding.tierChipCard.visibility = if (tierLabel.isEmpty()) View.GONE else View.VISIBLE
            if (tierLabel.isNotEmpty())
                setRibbon(binding.tierChip, app.aaps.core.ui.R.attr.ribbonTextDefaultColor, app.aaps.core.ui.R.attr.ribbonDefaultColor, tierLabel)
        }
    }

    // Fork (2026-11-25, per explicit request): the coded tier of the running profile, right of the profile ribbon.
    // tAS / tBS / tCS = Standard tier A / B / C, tAL / tBL / tCL = Low tier A / B / C; a profile in two tier roles shows
    // both (tAS·tCL). With no tier match: St100..St250 for a steroid role, S or L for the current Standard or Low role,
    // and otherwise the tier of the current Standard (or Low) role as tA / tB / tC. Same rules as the v4 TierChip.
    // 2026-12-06, per explicit request: names match without spaces at the ends and without capitals.
    private var lastTierLabel = ""

    private val tierRoles = listOf(
        "tAS" to StringKey.ApsAutoIsfStandardTierAProfileName,
        "tBS" to StringKey.ApsAutoIsfStandardTierBProfileName,
        "tCS" to StringKey.ApsAutoIsfStandardTierCProfileName,
        "tAL" to StringKey.ApsAutoIsfLowTierAProfileName,
        "tBL" to StringKey.ApsAutoIsfLowTierBProfileName,
        "tCL" to StringKey.ApsAutoIsfLowTierCProfileName,
    )

    /**
     * The tier a standing reduction would go back to, as "-A", "-B" or "-C", so the chip reads "tAL-B".
     *
     * 2026-12-23, per explicit request. Only while a reduction is actually running, because that is the only time
     * `applyCurrentProfileAt100` reads `ApsAutoIsfLastReductionRoleKey`: outside that the stored value is the leftover
     * of the last one and would be read as a promise the loop has not made. The stored value is the role's preference
     * key, not a profile name, so it is matched against the keys themselves.
     */
    private fun storedTierSuffix(reductionRuns: Boolean): String {
        if (!reductionRuns) return ""
        val stored = preferences.get(StringKey.ApsAutoIsfLastReductionRoleKey).trim()
        if (stored.isEmpty()) return ""
        val tier = tierRoles.firstOrNull { it.second.key == stored }?.first ?: return ""
        return "-${tier[1]}"
    }

    private fun tierChipLabel(runningName: String): String {
        fun norm(name: String) = name.trim().lowercase()
        val running = norm(runningName)
        if (running.isEmpty()) return ""
        fun matches(key: StringKey) = norm(preferences.get(key)).let { it.isNotEmpty() && it == running }
        val tiers = tierRoles.filter { matches(it.second) }.map { it.first }
        if (tiers.isNotEmpty()) return tiers.joinToString("·")
        listOf(
            "St100" to StringKey.ApsAutoIsfSteroid100ProfileName,
            "St110" to StringKey.ApsAutoIsfSteroid110ProfileName,
            "St130" to StringKey.ApsAutoIsfSteroid130ProfileName,
            "St150" to StringKey.ApsAutoIsfSteroid150ProfileName,
            "St190" to StringKey.ApsAutoIsfSteroid190ProfileName,
            "St250" to StringKey.ApsAutoIsfSteroid250ProfileName,
            "St300" to StringKey.ApsAutoIsfSteroid300ProfileName,
        ).firstOrNull { matches(it.second) }?.let { return it.first }
        if (matches(StringKey.ApsAutoIsfStandardProfileName)) return "S"
        if (matches(StringKey.ApsAutoIsfLowProfileName)) return "L"
        // In no role: the tier of the current Standard role, else of the current Low role
        fun tierOf(roleKey: StringKey): String? {
            val name = norm(preferences.get(roleKey))
            if (name.isEmpty()) return null
            return tierRoles.firstOrNull { norm(preferences.get(it.second)) == name }?.first?.take(2)
        }
        return tierOf(StringKey.ApsAutoIsfStandardProfileName) ?: tierOf(StringKey.ApsAutoIsfLowProfileName) ?: ""
    }

    private fun updateTemporaryBasal() {
        val temporaryBasalText = overviewData.temporaryBasalText()
        val temporaryBasalColor = overviewData.temporaryBasalColor(context)
        val temporaryBasalIcon = overviewData.temporaryBasalIcon()
        val temporaryBasalDialogText = overviewData.temporaryBasalDialogText()
        runOnUiThread {
            _binding ?: return@runOnUiThread
            binding.infoLayout.baseBasal.text = temporaryBasalText
            binding.infoLayout.baseBasal.setTextColor(temporaryBasalColor)
            binding.infoLayout.baseBasalIcon.setImageResource(temporaryBasalIcon)
            basalDialogTextCached = temporaryBasalDialogText
            binding.infoLayout.basalLayout.setOnTouchListener { _, event ->
                basalGestureDetector.onTouchEvent(event)
                true
            }
        }
    }

    private fun updateExtendedBolus() {
        val pump = activePlugin.activePump
        val extendedBolus = persistenceLayer.getExtendedBolusActiveAt(dateUtil.now())
        val extendedBolusText = overviewData.extendedBolusText()
        val extendedBolusDialogText = overviewData.extendedBolusDialogText()
        runOnUiThread {
            _binding ?: return@runOnUiThread
            binding.infoLayout.extendedBolus.text = extendedBolusText
            binding.infoLayout.extendedLayout.setOnClickListener { activity?.let { OKDialog.show(it, rh.gs(app.aaps.core.ui.R.string.extended_bolus), extendedBolusDialogText) } }
            binding.infoLayout.extendedLayout.visibility = (extendedBolus != null && !pump.isFakingTempsByExtendedBoluses).toVisibility()
        }
    }

    private fun updateTime() {
        _binding ?: return
        binding.graphsLayout.scaleButton.text = overviewMenus.scaleString(overviewData.rangeToDisplay)
        binding.infoLayout.time.text = dateUtil.timeString(dateUtil.now())
        // Status lights
        val pump = activePlugin.activePump
        val isPatchPump = pump.pumpDescription.isPatchPump
        binding.statusLightsLayout.apply {
            cannulaOrPatch.setImageResource(if (isPatchPump) app.aaps.core.objects.R.drawable.ic_patch_pump_outline else R.drawable.ic_cp_age_cannula)
            cannulaOrPatch.contentDescription = rh.gs(if (isPatchPump) R.string.statuslights_patch_pump_age else R.string.statuslights_cannula_age)
            insulinAge.visibility = isPatchPump.not().toVisibility()
            batteryLayout.visibility = (!isPatchPump || pump.pumpDescription.useHardwareLink).toVisibility()
            pbAge.visibility = (pump.pumpDescription.isBatteryReplaceable || pump.isBatteryChangeLoggingEnabled()).toVisibility()
            val useBatteryLevel = (pump.model() == PumpType.OMNIPOD_EROS)
                || (pump.model() != PumpType.ACCU_CHEK_COMBO && pump.model() != PumpType.OMNIPOD_DASH)
            pbLevel.visibility = useBatteryLevel.toVisibility()
            statusLightsLayout.visibility = (preferences.get(BooleanKey.OverviewShowStatusLights) || config.AAPSCLIENT).toVisibility()
        }
        statusLightHandler.updateStatusLights(
            binding.statusLightsLayout.cannulaAge,
            null,
            binding.statusLightsLayout.insulinAge,
            binding.statusLightsLayout.reservoirLevel,
            binding.statusLightsLayout.sensorAge,
            null,
            binding.statusLightsLayout.pbAge,
            binding.statusLightsLayout.pbLevel
        )
    }

    private fun bolusIob(): IobTotal = iobCobCalculator.calculateIobFromBolus().round()
    private fun basalIob(): IobTotal = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()
    private fun iobText(): String =
        rh.gs(app.aaps.core.ui.R.string.format_insulin_units, bolusIob().iob + basalIob().basaliob)

    private fun iobDialogText(): String =
        rh.gs(app.aaps.core.ui.R.string.format_insulin_units, bolusIob().iob + basalIob().basaliob) + "\n" +
            rh.gs(app.aaps.core.ui.R.string.bolus) + ": " + rh.gs(app.aaps.core.ui.R.string.format_insulin_units, bolusIob().iob) + "\n" +
            rh.gs(app.aaps.core.ui.R.string.basal) + ": " + rh.gs(app.aaps.core.ui.R.string.format_insulin_units, basalIob().basaliob)

    // Entry point for double-tap list1 (IOB graph area / TT-nudge settings, ttCodesList() below).
    // Extracted out of iobGestureDetector.onDoubleTap so that cancelling an INNER confirmation dialog
    // (a TtCode.Single "Set <name>?" popup, or a TtCode.Stepped -/+ picker) can re-show this same list
    // instead of just dismissing out to the plain Overview screen behind it -- see the two inner
    // .setNegativeButton(cancel) callbacks below, which call this function again instead of passing
    // null (plain no-op dismiss). The OUTER list's own Cancel stays a no-op dismiss on purpose --
    // cancelling the list itself is meant to close out to the main screen, only cancelling a
    // confirmation popup should return to the list. See showBasalDirectActionListDialog() for list2
    // (basal rate icon area).
    private fun showTtCodesListDialog() {
        activity?.let { act ->
            val ukf1LiveComparisonAllowed = activePlugin.activePump is VirtualPump && !config.AAPSCLIENT
            val entries = ttCodesList(act).filter { entry ->
                entry !is TtCode.Single || entry.value != 5.152 || ukf1LiveComparisonAllowed
            }
            // Compact adapter (small text, minimal padding) instead of the default select_dialog_item
            // row — that one reserves ~48dp min height per row plus its own vertical padding, which
            // wastes a lot of space on a narrow phone with this many entries. No functional difference,
            // just tighter rows with no gap between them.
            // Numbered by place on screen (2026-10-07), as in the KMP lists.
            val adapter = object : ArrayAdapter<String>(act, 0, entries.mapIndexed { index, entry -> "${index + 1}. ${entry.label}" }) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val tv = convertView as? TextView ?: TextView(act).apply {
                        setPadding(24, 2, 24, 2)
                        textSize = 13f
                    }
                    tv.text = getItem(position)
                    return tv
                }
            }
            androidx.appcompat.app.AlertDialog.Builder(act)
                .setTitle("Direct AutoISF settings" + if (config.AAPSCLIENT) queuedRelayTitleSuffix() else "")
                .setAdapter(adapter) { _, which ->
                    // The mmol number (and, for Stepped, which direction) only ever surface here, never
                    // in the outer list -- picking a button both chooses and confirms.
                    when (val entry = entries[which]) {
                        is TtCode.Single  ->
                            androidx.appcompat.app.AlertDialog.Builder(act)
                                .setTitle(entry.label)
                                // The which-phone line is always there; the value lines only when there is a value to show.
                                .setMessage(
                                    appliesToPhoneLine(localListCodeAllowed(entry.value)) +
                                        (entry.currentValue?.let { reader -> "\n\n" + displayedTtCurrentValue(entry, reader) + thisPhoneValueLine(reader, entry.value) } ?: "")
                                )
                                // Added 2026-08-23: OK used to just apply and drop back to the plain
                                // Overview screen -- only Cancel returned to this list. Now both do.
                                // Client (2026-11-05, per explicit request): OK becomes "Loop phone" (the relay) and settings rows add "This phone".
                                .setPositiveButton(if (config.AAPSCLIENT) rh.gs(R.string.direct_list_loop_phone) else rh.gs(app.aaps.core.ui.R.string.ok)) { _, _ -> applyTtControl(entry.value); showTtCodesListDialog() }
                                .also { builder ->
                                    if (localListCodeAllowed(entry.value))
                                        builder.setNeutralButton(R.string.direct_list_this_phone) { _, _ -> applyListCodeOnThisPhone(entry.value); showTtCodesListDialog() }
                                }
                                .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ -> showTtCodesListDialog() }
                                // setNegativeButton alone only catches an explicit tap on the Cancel
                                // button -- back-press or tapping outside the dialog goes through
                                // onCancel() instead, a separate callback that bypasses it entirely.
                                // Without this, those two dismiss paths fell straight through to the
                                // main screen exactly as before this feature existed.
                                .setOnCancelListener { showTtCodesListDialog() }
                                .show()

                        // Selection (checkbox) is decoupled from confirmation (OK/Cancel) here, unlike
                        // Single above -- picking a direction no longer immediately applies it, so a
                        // stray tap on the wrong direction can be corrected before confirming.
                        // Checkboxes behave as a mutually-exclusive pair (same idiom as
                        // OverviewMenusImpl.createCustomMenuItemView's per-row checkboxes) — ticking one
                        // clears the other. Labeled with the real magnitude each direction applies
                        // (entry.downLabel/upLabel, e.g. "-0.1"/"+0.1"), pulled from the matching
                        // *DownTT/*UpTT block in OpenAPSAutoISFPlugin.kt — see the comment on
                        // TtCode.Stepped below.
                        is TtCode.Stepped -> showSteppedDialog(
                            act, entry, onApply = { applyTtControl(it) }, onReturn = { showTtCodesListDialog() },
                            onApplyHere = if (localListCodeAllowed(entry.down, entry.up)) { code -> applyListCodeOnThisPhone(code) } else null
                        )

                        // No confirm/cancel wrapper -- showProfileNamesPopup() (the only current use) is
                        // already its own confirm dialog with OK/Cancel, so wrapping it in another one
                        // would just be a pointless extra tap. onDone re-opens this same list, matching
                        // every other row's cancel/confirm-then-return behaviour above.
                        is TtCode.Action  -> entry.onSelect()
                    }
                }
                .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel), null)
                .show()
        }
    }

    // One row per SETTING (not per TT code) — the outer double-tap list now shows only the setting
    // name, never the raw mmol number or which direction it nudges. Single: one-shot/toggle action,
    // tapping opens a plain "Set <name>?" confirm. Stepped: a -/+ pair, tapping opens a confirm with
    // both directions offered as buttons (pick one = confirm), so the mmol number/direction only ever
    // surface at that final step, never in the scannable list itself.
    private sealed class TtCode(val label: String) {
        // currentValue: same "what is it right now" mechanism as Stepped's below, for the boolean-toggle
        // rows (shown as the popup's plain message text, since Single has no checkbox container to add
        // a line above). For the two genuinely stateless one-shot triggers (clean grph view, Cloud logs
        // upload), there's nothing live to read, so this instead holds a fixed "Effect: ..." description
        // of what OK actually does -- same field, same display spot, just a constant string instead of a
        // preference reader, since the mechanism (show one line of context before confirming) is the
        // same need either way.
        class Single(label: String, val value: Double, val currentValue: (() -> String)? = null) : TtCode(label)
        // downLabel/upLabel: the actual magnitude each direction applies, pulled from the matching
        // *DownTT/*UpTT block in OpenAPSAutoISFPlugin.kt (not derivable from down/up themselves — those
        // are just this TT-signal's own mmol trigger values, unrelated in magnitude to the real setting
        // delta). Shown on the checkboxes in the confirm dialog below instead of a generic "down"/"up".
        // currentValue: optional "what is it right now" reader, shown as a plain text line above the
        // checkboxes in the confirm popup (see showTtCodesListDialog()) -- null for rows that don't map
        // to one single readable preference (a dual-key nudge like SMBdel base + mild-Bst, or a named
        // automation/profile state like MJ state or Profile override), so those popups look exactly as
        // before rather than show something misleading or half-right.
        class Stepped(label: String, val down: Double, val up: Double, val downLabel: String, val upLabel: String, val currentValue: (() -> String)? = null) : TtCode(label)
        // Added 2026-08-23: a purely-local row with no TT value at all -- unlike Single/Stepped, this
        // can never be usefully remote-relayed (there's no "set a TT of X" equivalent for popping up a
        // two-spinner picker on the far end), so it's a distinct third case rather than shoehorned into
        // Single. onSelect runs directly, in place of the normal "confirm -> applyTtControl(value)" path.
        // First (only) use: re-opening showProfileNamesPopup() on demand -- see that function's own
        // doc comment for why one existed already but only ever showed once automatically.
        class Action(label: String, val onSelect: () -> Unit) : TtCode(label)
    }

    private fun mirroredAutoIsfSettings(
        snapshot: String? = processedDeviceStatusData.openAPSData.suggested?.autoIsfSettingsSnapshot
    ): Map<String, String> =
        snapshot.orEmpty().lineSequence()
            .mapNotNull { line ->
                val separator = line.indexOf(" = ")
                if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 3)
            }
            .toMap()

    private fun mirroredSettingsAge(timestamp: Long? = processedDeviceStatusData.openAPSData.suggested?.timestamp): String =
        if (timestamp == null) "" else " (${dateUtil.minOrSecAgo(rh, timestamp)})"

    private fun loopListValue(key: String): String? =
        processedDeviceStatusData.openAPSData.suggested?.autoIsfListValue(key)

    private fun loopListLine(key: String): String? {
        val suggestion = processedDeviceStatusData.openAPSData.suggested ?: return null
        val value = suggestion.autoIsfListValue(key) ?: return null
        return loopValueLine(value.ifBlank { rh.gs(R.string.direct_list_value_not_set) }, suggestion.timestamp)
    }

    private fun loopLibreCalibration(): String? {
        loopListLine("libreLive")?.let { return it }
        val legacy = mirroredAutoIsfSettings()
        val slope = legacy[DoubleKey.FslCalSlope.key] ?: return null
        val offset = legacy[DoubleKey.FslCalOffset.key] ?: return null
        val baseSlope = legacy[DoubleKey.ApsAutoIsfLibreSlopeOrig.key] ?: return null
        val baseOffset = legacy[DoubleKey.ApsAutoIsfLibreOffsetOrig.key] ?: return null
        val active = legacy[BooleanKey.ApsAutoIsfOldSensorAdjActive.key] ?: return null
        return loopValueLine("Live slope $slope, offset $offset. Baseline slope $baseSlope, offset $baseOffset. Sensor age tier ${mirroredBoolean(active)}.")
    }

    private fun loopTier(): String? {
        loopListLine("tierNow")?.let { return it }
        val legacy = mirroredAutoIsfSettings()
        val running = legacy["configuration_profile"] ?: return null
        val standard = legacy[StringKey.ApsAutoIsfStandardProfileName.key] ?: return null
        val low = legacy[StringKey.ApsAutoIsfLowProfileName.key] ?: return null
        val standardRungs = listOf(
            legacy[StringKey.ApsAutoIsfStandardTierAProfileName.key] ?: return null,
            legacy[StringKey.ApsAutoIsfStandardTierBProfileName.key] ?: return null,
            legacy[StringKey.ApsAutoIsfStandardTierCProfileName.key] ?: return null,
        )
        val lowRungs = listOf(
            legacy[StringKey.ApsAutoIsfLowTierAProfileName.key] ?: return null,
            legacy[StringKey.ApsAutoIsfLowTierBProfileName.key] ?: return null,
            legacy[StringKey.ApsAutoIsfLowTierCProfileName.key] ?: return null,
        )
        return loopValueLine(tierSummary(readTier(standard, low, running, standardRungs, lowRungs), standard, low, running))
    }

    private fun loopValueLine(value: String, timestamp: Long? = processedDeviceStatusData.openAPSData.suggested?.timestamp): String =
        rh.gs(R.string.direct_list_loop_phone_value, value + mirroredSettingsAge(timestamp))

    private fun loopValueUnavailable(): String = rh.gs(R.string.direct_list_loop_phone_unavailable)

    private fun loopAutomationState(name: String): String {
        val states = processedDeviceStatusData.openAPSData.suggested?.automationStatesCurrent
        val state = states?.let { raw ->
            runCatching { JSONObject(raw).takeIf { it.has(name) }?.optString(name) }.getOrNull()
        }
        return state?.let { loopValueLine(it.ifBlank { rh.gs(R.string.direct_list_value_not_set) }) }
            ?: mirroredListSetting("automation_state_$name")
    }

    /**
     * Client reads only the latest pump snapshot received with NS device status. Pump/Virtual still
     * uses each row's existing local reader and never comes through these mirror helpers.
     */
    private fun mirroredListSetting(
        key: String,
        remoteValue: (String) -> String = { it }
    ): String {
        val suggestion = processedDeviceStatusData.openAPSData.suggested ?: return loopValueUnavailable()
        val value = mirroredAutoIsfSettings(suggestion.autoIsfSettingsSnapshot)[key] ?: return loopValueUnavailable()
        return loopValueLine(remoteValue(value).ifBlank { rh.gs(R.string.direct_list_value_not_set) }, suggestion.timestamp)
    }

    private fun mirroredListSettingPair(
        firstLabel: String,
        firstKey: String,
        secondLabel: String,
        secondKey: String
    ): String {
        val suggestion = processedDeviceStatusData.openAPSData.suggested ?: return loopValueUnavailable()
        val mirrored = mirroredAutoIsfSettings(suggestion.autoIsfSettingsSnapshot)
        val first = mirrored[firstKey]
        val second = mirrored[secondKey]
        if (first == null && second == null) return loopValueUnavailable()
        return loopValueLine("$firstLabel=${first ?: "?"}, $secondLabel=${second ?: "?"}", suggestion.timestamp)
    }

    private fun mirroredBoolean(value: String): String = when (value.lowercase(Locale.ROOT)) {
        "true"  -> "ON"
        "false" -> "OFF"
        else    -> value
    }

    private fun mirroredProfileSetting(): String {
        val mirrored = mirroredAutoIsfSettings()
        val name = mirrored["configuration_profile"] ?: return loopValueUnavailable()
        val roleLabel = when (name) {
            mirrored[StringKey.ApsAutoIsfStandardProfileName.key] -> "Standard"
            mirrored[StringKey.ApsAutoIsfLowProfileName.key]      -> "Low"
            else                                                   -> "neither"
        }
        return loopValueLine("$roleLabel ($name)")
    }

    private fun displayedTtCurrentValue(entry: TtCode, localValue: () -> String): String {
        if (!config.AAPSCLIENT) return localValue()
        // Action has no TT number to mirror at all (it's never remote-relayable -- see its own doc
        // comment on the sealed class above) and none of its call sites ever route through here (the
        // dispatch `when` in showTtCodesListDialog() calls entry.onSelect() directly instead), but the
        // compiler still needs every TtCode subtype covered here since entry's static type is the sealed
        // base. Local value is the only sensible fallback if this ever were reached.
        val code = when (entry) {
            is TtCode.Single  -> entry.value
            is TtCode.Stepped -> entry.down
            is TtCode.Action  -> return localValue()
        }
        loopListLine(code.toString())?.let { return it }
        return when (code) {
            5.002 -> mirroredListSettingPair(
                "base", DoubleKey.ApsAutoIsfSmbDeliveryBaseline.key,
                "mildBst", DoubleKey.ApsAutoIsfMildBoostRatio.key
            )
            5.006 -> mirroredListSetting(BooleanKey.ApsAutoIsfOldSensorAdjEnabled.key) { mirroredBoolean(it) }
            5.008 -> mirroredListSetting(BooleanKey.ApsAutoIsfBoostAutomationsEnabled.key) { mirroredBoolean(it) }
            5.012 -> mirroredListSetting(DoubleKey.ApsAutoIsfPpWeightNormal.key)
            5.016 -> mirroredListSetting(DoubleKey.ApsAutoIsfBgAccelWeightNormal.key)
            5.022 -> mirroredListSetting(DoubleKey.ApsAutoIsfDuraWeightNormal.key)
            5.026 -> mirroredListSetting(DoubleKey.ApsAutoIsfLibreSlopeOrig.key)
            5.032 -> mirroredListSetting(DoubleKey.ApsAutoIsfLibreOffsetOrig.key)
            5.036 -> mirroredListSetting(DoubleKey.ApsAutoIsfSmbOffsetOverride.key)
            5.046 -> mirroredListSetting(IntKey.OverviewBolusPercentage.key) { "$it%" }
            5.052 -> mirroredListSetting(DoubleKey.ApsAutoIsfMildBoostRatio.key)
            5.056 -> mirroredListSetting(DoubleKey.ApsAutoIsfPpWeightHigh.key)
            5.062 -> mirroredListSetting(DoubleKey.ApsAutoIsfBgAccelWeightHigh.key)
            5.068 -> mirroredListSetting(DoubleKey.ApsAutoIsfHighBgWeight.key)
            5.074 -> mirroredListSetting(IntKey.InsulinOrefPeak.key) { "$it min" }
            5.080 -> mirroredListSetting(DoubleKey.ApsAutoIsfMaxLow.key)
            5.086 -> mirroredListSetting(DoubleKey.ApsAutoIsfMax.key)
            5.092 -> mirroredListSetting(DoubleKey.ApsAutoIsfTodOffset0002.key)
            5.098 -> mirroredListSetting(DoubleKey.ApsAutoIsfTodOffset0204.key)
            5.104 -> mirroredListSetting(DoubleKey.ApsAutoIsfTodOffset0406.key)
            5.110 -> mirroredListSetting(DoubleKey.ApsAutoIsfTodOffset0609.key)
            5.116 -> mirroredListSetting(DoubleKey.ApsAutoIsfTodOffset0912.key)
            5.122 -> mirroredListSetting(DoubleKey.ApsAutoIsfTodOffset1218.key)
            5.128 -> mirroredListSetting(DoubleKey.ApsAutoIsfTodOffset1822.key)
            5.134 -> mirroredListSetting(DoubleKey.ApsAutoIsfTodOffset2200.key)
            5.138 -> mirroredListSetting(BooleanKey.ApsAutoIsfShowCarbModelCurve.key) { mirroredBoolean(it) }
            5.142 -> mirroredListSetting(BooleanKey.ApsAutoIsfShowGraph5.key) { mirroredBoolean(it) }
            5.144 -> mirroredListSetting("automation_state_MJ")
            5.148 -> mirroredProfileSetting()
            5.152 -> mirroredListSetting(BooleanKey.FslUseUkfSmoothing.key) { mirroredBoolean(it) }
            5.156 -> mirroredListSetting(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled.key) { mirroredBoolean(it) }
            5.248 -> mirroredListSetting(BooleanKey.ApsAutoIsfCustomAutomationsEnabled.key) { mirroredBoolean(it) }
            // List 2's three Tier 3 UAM Boost tuning rows (added 2026-08-23, see list2SteppedEntries)
            // were missing from this table entirely -- real gap found 2026-08-28: Client showed its own
            // never-updated local value instead of what's actually driving Live's dosing, since
            // BoostScaleDownTT/UpTT etc. only ever execute inside invoke(), which never runs on Client.
            5.182 -> mirroredListSetting(DoubleKey.ApsAutoIsfUamBoostScale.key)
            5.186 -> mirroredListSetting(DoubleKey.ApsAutoIsfUamBoostMaxBolus.key) { "${it}U" }
            5.190 -> mirroredListSetting(DoubleKey.ApsAutoIsfUamBoostMaxIobPercent.key) { "$it%" }
            else  -> localValue().let { if (it.startsWith("Current: ")) loopValueUnavailable() else it }
        }
    }

    // Matches the *TT blocks in OpenAPSAutoISFPlugin.kt exactly. On a pump or Virtual build the chosen
    // handler runs locally without a TT and without its two-minute repeat guard. AAPSClient alone
    // creates the matching TT because preferences do not sync; the pump receives that relay, applies
    // the setting, cancels the TT, and retains the two-minute relay guard.
    // Abbreviated for narrow-phone display: weight->Wt, SMB delivery->SMBdel, boost->Bst, normal->N,
    // (orig)->(Or), baseline->base, override->HARD, (high/boosted)->(High).
    private fun ttCodesList(act: androidx.fragment.app.FragmentActivity): List<TtCode> = listOf(
        // SmbDeliveryDownTT/UpTT nudges BOTH ApsAutoIsfSmbDeliveryBaseline and ApsAutoIsfMildBoostRatio, both by the same ±0.01.
        // Dual-key: SmbDeliveryDownTT/UpTT nudges BOTH keys by the same amount, so unlike the
        // single-key rows above, both current values are shown rather than picking just one.
        TtCode.Stepped(
            "SMBdel base + mild-Bst", 5.002, 5.004, "-0.01", "+0.01",
            currentValue = {
                "Current: base=${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfSmbDeliveryBaseline))}" +
                    ", mildBst=${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio))}"
            }
        ),
        TtCode.Single("Tog Libre sens on/off", 5.006, currentValue = { "Current: ${if (preferences.get(BooleanKey.ApsAutoIsfOldSensorAdjEnabled)) "ON" else "OFF"}" }),
        TtCode.Single("Tog Bst autos(all) on/off", 5.008, currentValue = { "Current: ${if (preferences.get(BooleanKey.ApsAutoIsfBoostAutomationsEnabled)) "ON" else "OFF"}" }),
        TtCode.Stepped("pp ISF Wt (Or)", 5.012, 5.014, "-0.01", "+0.01", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfPpWeightNormal))}" }),
        TtCode.Stepped("acce ISF Wt (Or)", 5.016, 5.018, "-0.05", "+0.05", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightNormal))}" }),
        TtCode.Stepped("dura ISF Wt (Or)", 5.022, 5.024, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfDuraWeightNormal))}" }),
        TtCode.Stepped("Libre slope (Or)", 5.026, 5.028, "-0.01", "+0.01", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfLibreSlopeOrig))}" }),
        TtCode.Stepped("Libre Offset (Or)", 5.032, 5.034, "-0.05", "+0.05", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfLibreOffsetOrig))}" }),
        // Added 2026-08-23: the two "(Or)" rows above show/nudge the configured BASELINE
        // (ApsAutoIsfLibreSlopeOrig/LibreOffsetOrig) only -- by design, that's what "(Or)" = "orig"
        // means. Neither ever showed what's actually LIVE right now, which can silently drift away from
        // that baseline whenever a SensorAge tier (or a temporary LowRaw24 override) is active -- real
        // gap surfaced 23 Aug when Virtual's live slope was found stuck at baseline (0.72) while
        // Client/Live had already stepped down to 0.70, with no List 1 row able to show that difference
        // at a glance. View-only (TtCode.Action, no TT/relay) -- reads FslCalSlope/FslCalOffset and
        // ApsAutoIsfOldSensorAdjActive directly, which works identically on Virtual/pump AND Client since
        // Client computes its own copy of this same SensorAge logic locally (not a mirrored/NS value).
        TtCode.Action("Live Libre slope/offset (view only)") {
            val liveSlope = preferences.get(DoubleKey.FslCalSlope)
            val liveOffset = preferences.get(DoubleKey.FslCalOffset)
            val baseSlope = preferences.get(DoubleKey.ApsAutoIsfLibreSlopeOrig)
            val baseOffset = preferences.get(DoubleKey.ApsAutoIsfLibreOffsetOrig)
            val tierActive = preferences.get(BooleanKey.ApsAutoIsfOldSensorAdjActive)
            val drifted = kotlin.math.abs(liveSlope - baseSlope) > 0.001 || kotlin.math.abs(liveOffset - baseOffset) > 0.001
            val msg = "Live (actually applied): slope=${"%.2f".format(liveSlope)}, offset=${"%.2f".format(liveOffset)}\n" +
                "Baseline (configured, \"(Or)\" rows above): slope=${"%.2f".format(baseSlope)}, offset=${"%.2f".format(baseOffset)}\n" +
                "SensorAge tier currently active: ${if (tierActive) "YES" else "no"}\n" +
                if (drifted && !tierActive)
                    "\nLive differs from baseline but no tier is marked active -- worth a look."
                else ""
            val message = if (config.AAPSCLIENT) {
                val remote = loopLibreCalibration() ?: loopValueUnavailable()
                "$remote\n\n" + rh.gs(R.string.direct_list_this_phone_value, msg)
            } else msg
            OKDialog.show(act, "Live Libre calibration", message, runOnDismiss = true, runnable = Runnable { showTtCodesListDialog() })
        },
        TtCode.Stepped("SMB offset", 5.036, 5.038, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfSmbOffsetOverride))}" }),
        TtCode.Single(
            "clean grph view", 5.042,
            // Matches CleanGraphTT's own sendSms text in OpenAPSAutoISFPlugin.kt.
            currentValue = { "Effect: hides SMB dose labels/arrows, shows a plain solid green line only" }
        ),
        TtCode.Stepped("Wizard bolus %", 5.046, 5.048, "-5%", "+5%", currentValue = { "Current: ${preferences.get(IntKey.OverviewBolusPercentage)}%" }),
        // MildBoostDownTT/UpTT nudges ApsAutoIsfMildBoostRatio ALONE (unlike SMBdel base + mild-Bst above, which nudges it together with the baseline).
        TtCode.Stepped("MildBst ratio", 5.052, 5.054, "-0.25", "+0.25", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfMildBoostRatio))}" }),
        TtCode.Stepped("pp ISF Wt (High)", 5.056, 5.058, "-0.01", "+0.01", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfPpWeightHigh))}" }),
        TtCode.Stepped("acce ISF Wt (High)", 5.062, 5.064, "-0.01", "+0.01", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfBgAccelWeightHigh))}" }),
        TtCode.Stepped("higher ISF range Wt", 5.068, 5.070, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfHighBgWeight))}" }),
        TtCode.Stepped("peak insulin time", 5.074, 5.076, "-5 min", "+5 min", currentValue = { "Current: ${preferences.get(IntKey.InsulinOrefPeak)} min" }),
        TtCode.Stepped("autoISF max (lowBG)", 5.080, 5.082, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfMaxLow))}" }),
        TtCode.Stepped("autoISF max (N)", 5.086, 5.088, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfMax))}" }),
        TtCode.Stepped("T1 tod offset 00-02h", 5.092, 5.094, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfTodOffset0002))}" }),
        TtCode.Stepped("T2 tod offset 02-04h", 5.098, 5.102, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfTodOffset0204))}" }),
        TtCode.Stepped("T3 tod offset 04-06h", 5.104, 5.106, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfTodOffset0406))}" }),
        TtCode.Stepped("T4 tod offset 06-09h", 5.110, 5.112, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfTodOffset0609))}" }),
        TtCode.Stepped("T5 tod offset 09-12h", 5.116, 5.118, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfTodOffset0912))}" }),
        TtCode.Stepped("T6 tod offset 12-18h", 5.122, 5.124, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfTodOffset1218))}" }),
        TtCode.Stepped("T7 tod offset 18-22h", 5.128, 5.130, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfTodOffset1822))}" }),
        TtCode.Stepped("T8 tod offset 22-00h", 5.134, 5.136, "-0.1", "+0.1", currentValue = { "Current: ${"%.2f".format(preferences.get(DoubleKey.ApsAutoIsfTodOffset2200))}" }),
        TtCode.Single("Tog Graph2 (carb model curve) on/off", 5.138, currentValue = { "Current: ${if (preferences.get(BooleanKey.ApsAutoIsfShowCarbModelCurve)) "ON" else "OFF"}" }),
        TtCode.Single(
            "Cloud logs upload", 5.140,
            // Matches CloudLogsUploadTT's own doc comment in OpenAPSAutoISFPlugin.kt, which calls
            // sendLogs(trigger = "REMOTE_TT") -- alsoExportAiv defaults to true there, so this also
            // exports+uploads AIV (CSV/TXT) and a settings-snapshot backup BEFORE the log zip/upload,
            // same as the Maintenance screen's own "Send logs" button. Fixed 2026-08-22 to mention that
            // AIV/settings export at all (previously silently omitted).
            //
            // UserEntries 30h TXT is the fourth AIV file (written synchronously in writeExport,
            // uploaded with the AIV csv/txt/settings trio). Not a separate WorkManager upload.
            currentValue = { "Effect: exports+uploads AIV data (csv/txt/settings + UserEntries 30h), then zips logs and sends everything to cloud storage if configured, else email (same as Maintenance screen's Send logs button)" }
        ),
        TtCode.Single("Tog Graph5 (main clone) on/off", 5.142, currentValue = { "Current: ${if (preferences.get(BooleanKey.ApsAutoIsfShowGraph5)) "ON" else "OFF"}" }),
        // Was a Stepped 2-way checkbox pair (NOMJremains/MJ3 only, 5.144/5.146) until 2026-09-17 --
        // widened to all four real MJ states via a 4-item setItems() list, since AlertDialog's
        // Positive/Negative/Neutral buttons only stretch to three choices. New codes 5.222 (MJ active)
        // and 5.224 (MJ2) match MjStateActiveTT/MjStateMj2TT in OpenAPSAutoISFPlugin.kt; the original
        // two codes are unchanged so nothing that already relays 5.144/5.146 needs to change.
        TtCode.Action("MJ state (manual override)") {
            val current = if (config.AAPSCLIENT) loopAutomationState("MJ")
            else "Current: ${automationStateService.getState("MJ").ifEmpty { "unset" }}"
            val options = arrayOf("MJ active", "MJ2", "MJ3", "NOMJremains")
            val codes = doubleArrayOf(5.222, 5.224, 5.146, 5.144)
            // 2026-10-07: the current state is in the TITLE, not setMessage(). AlertDialog hides the item list whenever a
            // message is set, which left this popup showing the state with nothing to pick (read only).
            androidx.appcompat.app.AlertDialog.Builder(act)
                .setTitle("MJ state (manual override)\n$current")
                .setItems(options) { _, which -> applyTtControl(codes[which], origin = "List 1 MJ state") }
                .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ -> showTtCodesListDialog() }
                .setOnCancelListener { showTtCodesListDialog() }
                .show()
        },
        // "Profile (manual override)" -- removed 2026-08-23 as redundant with switching profiles
        // directly, then reinstated the same day once that removal turned out to have thrown away a
        // real, separate need (immediately switching the ACTIVE profile to whichever one fills a role
        // right now) rather than just the "Re-pick" need below it (changing which profile fills a role).
        // Rebuilt 2026-08-23 as a single current-state toggle rather than an always-both-options choice
        // dialog -- one tap flips to whichever role ISN'T currently active, same "show current, offer
        // the other" shape as every TtCode.Single row's own "Current: ON/OFF" pattern elsewhere in this
        // list, just for a two-way role instead of a boolean. Still relays ProfileStandardTT/
        // ProfileLowTT (5.148/5.150, see OpenAPSAutoISFPlugin.kt) -- neither side of this is hardcoded:
        // "current" is read live via profileFunction.getProfileName() compared against
        // StringKey.ApsAutoIsfStandardProfileName/LowProfileName (never a literal profile name), and the
        // actual switch target is whichever of those two preferences currently holds that role, so a
        // re-pick via the row below takes effect here automatically with no code change. TtCode.Action
        // (not Single/Stepped) since which of the two TT codes to relay is only known at tap-time, from
        // the live comparison below -- a Single's fixed relay value or a Stepped's fixed pair can't
        // express "whichever one it currently isn't."
        TtCode.Action("Switch to Standard/Low profile now") {
            val remote = if (config.AAPSCLIENT) mirroredAutoIsfSettings() else emptyMap()
            val standardName = if (config.AAPSCLIENT)
                loopListValue("5.148") ?: remote[StringKey.ApsAutoIsfStandardProfileName.key].orEmpty()
            else preferences.get(StringKey.ApsAutoIsfStandardProfileName)
            val lowName = if (config.AAPSCLIENT)
                loopListValue("5.15") ?: remote[StringKey.ApsAutoIsfLowProfileName.key].orEmpty()
            else preferences.get(StringKey.ApsAutoIsfLowProfileName)
            val currentName = if (config.AAPSCLIENT)
                loopListValue("runningProfile") ?: remote["configuration_profile"] ?: profileFunction.getProfileName()
            else profileFunction.getProfileName()
            val onStandard = standardName.isNotBlank() && currentName == standardName
            val onLow = lowName.isNotBlank() && currentName == lowName
            when {
                onStandard -> androidx.appcompat.app.AlertDialog.Builder(act)
                    .setTitle("Switch active profile")
                    .setMessage("Currently: Standard ($standardName).\nSwitch to Low ($lowName)?")
                    .setPositiveButton(rh.gs(app.aaps.core.ui.R.string.ok)) { _, _ -> applyTtControl(5.150, origin = "List 1 profile switch") }
                    .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ -> showTtCodesListDialog() }
                    .setOnCancelListener { showTtCodesListDialog() }
                    .show()
                onLow -> androidx.appcompat.app.AlertDialog.Builder(act)
                    .setTitle("Switch active profile")
                    .setMessage("Currently: Low ($lowName).\nSwitch to Standard ($standardName)?")
                    .setPositiveButton(rh.gs(app.aaps.core.ui.R.string.ok)) { _, _ -> applyTtControl(5.148, origin = "List 1 profile switch") }
                    .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ -> showTtCodesListDialog() }
                    .setOnCancelListener { showTtCodesListDialog() }
                    .show()
                // Neither role currently active (some other profile, e.g. a steroid/MJ profile) --
                // "the other one" is ambiguous, so fall back to offering both explicitly rather than
                // guessing which one the user means.
                else -> androidx.appcompat.app.AlertDialog.Builder(act)
                    .setTitle("Switch active profile")
                    .setMessage(if (config.AAPSCLIENT) loopValueLine(currentName) else "Currently on neither role ($currentName). Pick one:")
                    .setPositiveButton(if (standardName.isBlank()) "Standard" else "Standard ($standardName)") { _, _ -> applyTtControl(5.148, origin = "List 1 profile switch") }
                    .setNegativeButton(if (lowName.isBlank()) "Low" else "Low ($lowName)") { _, _ -> applyTtControl(5.150, origin = "List 1 profile switch") }
                    .setNeutralButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ -> showTtCodesListDialog() }
                    .setOnCancelListener { showTtCodesListDialog() }
                    .show()
            }
        },
        // Added 2026-09-15, per explicit request: jump Standard+Low to a named tier rung directly, in
        // one tap, rather than only stepping one rung at a time (list2's Toggle1/ProfileBatchStep) or
        // holding at the two extremes (list2's Toggle2/Toggle3, TierA/TierC only -- TierB was otherwise
        // only reachable by passing through it mid-step). Relays whichever of the three new TT codes
        // (5.216/5.218/5.220, see directTtCodeForRunKey in OpenAPSAutoISFPlugin.kt) since which rung to
        // jump to is only known at tap-time -- same TtCode.Action shape as "Switch to Standard/Low
        // profile now" above. "Currently" is approximated locally from the same ladder-membership
        // preferences the plugin's own sharedRoleLadderIndex() reads (max of whichever role is
        // furthest along its own ladder) -- display-only; the plugin's own copy of this logic is what
        // actually decides which profile each tier resolves to.
        TtCode.Action("Set Standard+Low tier (A/B/C)") {
            val standardName = preferences.get(StringKey.ApsAutoIsfStandardProfileName)
            val lowName = preferences.get(StringKey.ApsAutoIsfLowProfileName)
            // 2026-10-07: read with the shared readTier()/tierSummary() (core:keys) instead of the old "either role on B or C" guess,
            // so this shows the Standard letter, the Low letter and the running profile, and says "Mixed" when they differ.
            val runningName = profileFunction.getOriginalProfileName()
            val reading = readTier(
                standardName = standardName,
                lowName = lowName,
                runningName = runningName,
                standardRungs = listOf(
                    preferences.get(StringKey.ApsAutoIsfStandardTierAProfileName),
                    preferences.get(StringKey.ApsAutoIsfStandardTierBProfileName),
                    preferences.get(StringKey.ApsAutoIsfStandardTierCProfileName),
                ),
                lowRungs = listOf(
                    preferences.get(StringKey.ApsAutoIsfLowTierAProfileName),
                    preferences.get(StringKey.ApsAutoIsfLowTierBProfileName),
                    preferences.get(StringKey.ApsAutoIsfLowTierCProfileName),
                ),
            )
            val currentTier = if (config.AAPSCLIENT)
                loopTier() ?: loopValueUnavailable()
            else "Currently: ${tierSummary(reading, standardName, lowName, runningName)}"
            androidx.appcompat.app.AlertDialog.Builder(act)
                .setTitle("Set Standard+Low tier")
                .setMessage("$currentTier\nPick a tier for both roles:")
                .setPositiveButton("Tier A") { _, _ -> applyTtControl(5.216, origin = "List 1 tier set A") }
                .setNegativeButton("Tier B") { _, _ -> applyTtControl(5.218, origin = "List 1 tier set B") }
                .setNeutralButton("Tier C") { _, _ -> applyTtControl(5.220, origin = "List 1 tier set C") }
                .setOnCancelListener { showTtCodesListDialog() }
                .show()
        },
        // Reuses showProfileNamesPopup() unchanged (the one-time onboarding popup, this file) -- that
        // was previously shown only once ever, gated on OverviewStringKey.ApsAutoIsfProfileNamesReviewed,
        // with no way back in short of an export/import edit to clear the flag. onDone re-opens this
        // same list, matching every other row here.
        // Label updated 2026-08-23 (was "...Standard/Low") when showProfileNamesPopup() grew from 2 to 8
        // roles -- see that function's own doc comment.
        TtCode.Action("Re-pick coded profiles (Standard/Low/SteroidTier)") {
            showProfileNamesPopup(act) { showTtCodesListDialog() }
        },
        // UKFset2 removed from here 2026-08-15: it no longer has any live dosing effect on the graph
        // history itself (its function call in XdripSourcePlugin.kt/NsIncomingDataProcessor.kt discards
        // its own return value) -- it only feeds a persisted graph history now. Toggling it moved to
        // list2's "Graph: UKF2" entry (GraphToggleEntry.syncedLiveKey) at the time, freeing up 5.154
        // (LibreUkf2ToggleTT). UKFset1 stays here since it's still a real, live dosing-BGL setting.
        //
        // 2026-08-16 (UKF3426 branch): syncedLiveKey itself was removed -- it was writing
        // FslUseUkfLibreSpecialSmoothing (a real dosing-engine-selection preference, not just a display
        // flag) as a side effect of checking a graph checkbox, which is no longer needed now that the
        // graph history's own staleness bug is fixed at the root (see XdripSourcePlugin.kt/
        // NsIncomingDataProcessor.kt). That means FslUseUkfLibreSpecialSmoothing currently has NO
        // toggle path left anywhere in this custom TT-code/graph-checkbox system -- 5.154 was freed up,
        // not reused. If it ever needs to be toggled again, either restore a TT code at 5.154 or a
        // plain (non-syncing) preference toggle.
        TtCode.Single("Sensor age code", 5.156, currentValue = { "Current: ${if (preferences.get(BooleanKey.ApsAutoIsfSensorAgeCodeEnabled)) "ON" else "OFF"}" }),
        // 2026-10-09, per explicit request: sets or clears the AlarmHypo state by hand. Setting also writes the saved alarm time (now),
        // because the stale-state clear removes AlarmRecent whose alarm time is missing or old. Relays 5.240 (set) and 5.242 (clear).
        TtCode.Action("Hypo alarm state (manual)") {
            val current = if (config.AAPSCLIENT) loopAutomationState("AlarmHypo")
            else "Current: ${automationStateService.getState("AlarmHypo").ifEmpty { "unset" }}"
            val options = arrayOf("AlarmRecent (set)", "NoAlarmRecent (clear)")
            val codes = doubleArrayOf(5.240, 5.242)
            androidx.appcompat.app.AlertDialog.Builder(act)
                .setTitle("Hypo alarm state (manual)\n$current")
                .setItems(options) { _, which -> applyTtControl(codes[which], origin = "List 1 hypo alarm state") }
                .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ -> showTtCodesListDialog() }
                .setOnCancelListener { showTtCodesListDialog() }
                .show()
        },
        // 2026-11-16, per explicit request: the master switch for the coded automations (Settings > Overview), as v4's 5.248.
        TtCode.Single(
            "Tog coded automations (all) on/off", 5.248,
            currentValue = { "Current: ${if (preferences.get(BooleanKey.ApsAutoIsfCustomAutomationsEnabled)) "ON" else "OFF"}" }
        ),
        // 2026-11-16, per explicit request: last, as it shows on Virtual only, so the rows above have the same numbers as v4.
        TtCode.Single(
            "Tog UKFset1 (Virtual live comparison) on/off", 5.152,
            currentValue = { "Current: ${if (preferences.get(BooleanKey.FslUseUkfSmoothing)) "ON" else "OFF"}" }
        )
        // Graph toggle entries (UKF1 + Graph5 only; UKF2/UKF3 removed 2026-09-02) live in list2
        // (basal rate icon), not list1 (this one, IOB icon).
    )

    // List 1 and List 2 "This phone" on a Client (2026-11-05, per explicit request): only the settings rows in ClientLocalListCodes, which
    // change this phone's own preference (no SMS, note or TT). Everything else is relayed to the loop phone only.
    private fun localListCodeAllowed(vararg mmol: Double): Boolean = config.AAPSCLIENT && ClientLocalListCodes.supports(*mmol)

    /**
     * One line saying which phone a List 1 or List 2 row is about to change, shown in every
     * confirmation (2026-12-30, per explicit request).
     *
     * List 3 already said this, both on its own rows and in the confirmation title. Lists 1 and 2
     * said it only where a value happened to be there to show, so a row with no value asked
     * "Run this?" without saying where it would land.
     *
     * [bothOffered] is true when the popup carries a "Loop phone" and a "This phone" button, which
     * only happens on a Client ([localListCodeAllowed] needs `config.AAPSCLIENT`). A master has one
     * phone, so it always reads "this phone".
     */
    private fun appliesToPhoneLine(bothOffered: Boolean): String = rh.gs(
        when {
            !config.AAPSCLIENT -> R.string.direct_list_applies_this_phone
            bothOffered       -> R.string.direct_list_applies_pick_phone
            else              -> R.string.direct_list_applies_loop_phone
        }
    )

    private fun thisPhoneValueLine(reader: () -> String, vararg mmol: Double): String =
        if (localListCodeAllowed(*mmol)) "\n" + rh.gs(R.string.direct_list_this_phone_value, reader().removePrefix("Current: ")) else ""

    private fun applyListCodeOnThisPhone(mmol: Double) {
        val changed = ClientLocalListCodes.apply(preferences, mmol) ?: return
        aapsLogger.info(LTag.CORE, "List code $mmol applied on this phone only: $changed")
        context?.let { ToastUtils.infoToast(it, "This phone: $changed") }
        rxBus.send(EventRefreshOverview("List code applied on this phone", true))
    }

    // Pump/Virtual selection: enqueue the matching local handler without making a TT. Client selection:
    // create the relay TT; Client does not alter its own local setting.
    private fun applyTtControl(mmol: Double, origin: String = "IOB double-tap settings") {
        if (config.AAPSCLIENT) {
            setRelayTt(mmol, origin)
        } else {
            rxBus.send(EventAutoIsfDirectTtCode(mmol))
        }
    }

    // Shared by both list1 (showTtCodesListDialog) and list2 (showBasalDirectActionListDialog) --
    // extracted 2026-08-23 when list2 first grew its own TtCode.Stepped rows (the boost-tuning trio),
    // rather than duplicating this ~25-line block a second time. onApply receives whichever of
    // entry.down/entry.up was checked; onReturn re-opens whichever OUTER list this dialog was opened
    // from, matching every row's existing cancel/confirm-then-return behaviour (see TtCode.Single's own
    // comment on this in showTtCodesListDialog() for why setOnCancelListener is also needed, not just
    // setNegativeButton).
    // onApplyHere (List 1 on a Client, 2026-11-05): when set, OK becomes "Loop phone" (onApply, the relay) and a "This phone" button
    // applies the checked direction to this phone's own setting.
    private fun showSteppedDialog(
        act: androidx.fragment.app.FragmentActivity, entry: TtCode.Stepped, onApply: (Double) -> Unit, onReturn: () -> Unit,
        onApplyHere: ((Double) -> Unit)? = null
    ) {
        val downBox = CheckBox(act).apply { text = entry.downLabel }
        val upBox = CheckBox(act).apply { text = entry.upLabel }
        downBox.setOnCheckedChangeListener { _, checked -> if (checked) upBox.isChecked = false }
        upBox.setOnCheckedChangeListener { _, checked -> if (checked) downBox.isChecked = false }
        val container = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(TextView(act).apply {
                text = appliesToPhoneLine(onApplyHere != null)
                setPadding(0, 0, 0, 16)
            })
            entry.currentValue?.let { reader ->
                addView(TextView(act).apply {
                    text = displayedTtCurrentValue(entry, reader) + if (onApplyHere != null) thisPhoneValueLine(reader, entry.down, entry.up) else ""
                    setPadding(0, 0, 0, 16)
                })
            }
            addView(downBox)
            addView(upBox)
        }
        androidx.appcompat.app.AlertDialog.Builder(act)
            .setTitle(entry.label)
            .setView(container)
            // Added 2026-08-23: OK used to just apply and drop back to the plain Overview screen -- only
            // Cancel returned to the outer list. Now both do (onReturn() after onApply()), matching
            // TtCode.Single's own OK behaviour.
            .setPositiveButton(if (onApplyHere != null) rh.gs(R.string.direct_list_loop_phone) else rh.gs(app.aaps.core.ui.R.string.ok)) { _, _ ->
                when {
                    downBox.isChecked -> { onApply(entry.down); onReturn() }
                    upBox.isChecked   -> { onApply(entry.up); onReturn() }
                    // Neither checked: OK with no selection is a no-op, not an error -- still returns.
                    else              -> onReturn()
                }
            }
            .also { builder ->
                if (onApplyHere != null) builder.setNeutralButton(R.string.direct_list_this_phone) { _, _ ->
                    when {
                        downBox.isChecked -> onApplyHere(entry.down)
                        upBox.isChecked   -> onApplyHere(entry.up)
                    }
                    onReturn()
                }
            }
            .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ -> onReturn() }
            .setOnCancelListener { onReturn() }
            .show()
    }

    // Client List1/List2 relay: if a real TT is already on, do not send the command TT now and do
    // not cancel the existing one. Queue it and retry every 5 minutes until the current TT is gone.
    // onPause clears this fragment's Handler, so onResume also flushes the same queue.
    private data class PendingRelayTt(val mmol: Double, val origin: String, val queuedAt: Long)

    companion object {
        private val pendingRelayTts = ArrayDeque<PendingRelayTt>()

        // 2027-01-01, per explicit request: how long a queued code may wait for the running TT to end. The queue used to
        // wait for ever, so a code could leave hours after the button was pressed, when the setting it changes no longer
        // suited the time of day. A code that waits longer than this is dropped and said so, not sent late.
        private const val RELAY_TT_MAX_WAIT_MS = 30 * 60 * 1000L

        // A graph that shows more hours than this is drawn clean (no text rows), see updateGraph(). Portrait uses
        // CLEAN_GRAPH_PORTRAIT_ABOVE_HOURS (2026-11-09, per explicit request: more than 3 hours there, the screen is narrower).
        private const val CLEAN_GRAPH_ABOVE_HOURS = 6L
        private const val CLEAN_GRAPH_PORTRAIT_ABOVE_HOURS = 3L

        // How much of the day the navigator strip shows (2027-01-02, per explicit request). The graphs load only
        // rangeToDisplay hours, so the strip reads its own glucose over this span -- see updateDayNavStrip().
        private const val DAY_NAV_SPAN_HOURS = 24L
    }

    private val relayTtRetryRunnable = Runnable { tryFlushPendingRelayTts() }

    // 2026-10-08, per explicit request: show what is queued. Codes waiting for a running TT to end are named in the title of both
    // relay lists, so a deferred code is not invisible after the toast has gone.
    private fun queuedRelayTitleSuffix(): String =
        if (pendingRelayTts.isEmpty()) "" else " (waiting for the TT to end: " + pendingRelayTts.joinToString(", ") { it.mmol.toString() } + ")"

    private fun setRelayTt(mmol: Double, origin: String) {
        pendingRelayTts.addLast(PendingRelayTt(mmol, origin, dateUtil.now()))
        if (persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) != null) {
            aapsLogger.info(LTag.CORE, "Client relay TT $mmol deferred 5 min; existing TT preserved ($origin)")
            context?.let { ToastUtils.infoToast(it, "TT already on — will retry $mmol in 5 min (not cancelling)") }
        }
        tryFlushPendingRelayTts()
    }

    // Takes out every code that has waited longer than RELAY_TT_MAX_WAIT_MS. A code is a command, so sending it very late is
    // worse than not sending it: the user is told, because a code that vanished without a word was how a setting could look
    // applied when the loop phone never got it.
    private fun dropExpiredRelayTts() {
        val now = dateUtil.now()
        val expired = pendingRelayTts.filter { now - it.queuedAt > RELAY_TT_MAX_WAIT_MS }
        if (expired.isEmpty()) return
        pendingRelayTts.removeAll(expired.toSet())
        for (item in expired) {
            aapsLogger.info(LTag.CORE, "Client relay TT ${item.mmol} dropped: waited over 30 min for a free slot (${item.origin})")
            context?.let { ToastUtils.warnToast(it, "Code ${item.mmol} was not sent: a TT blocked it for over 30 min") }
        }
    }

    private fun tryFlushPendingRelayTts() {
        handler.removeCallbacks(relayTtRetryRunnable)
        dropExpiredRelayTts()
        if (pendingRelayTts.isEmpty()) return
        if (persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now()) != null) {
            handler.postDelayed(relayTtRetryRunnable, TimeUnit.MINUTES.toMillis(5))
            return
        }
        val next = pendingRelayTts.removeFirst()
        insertRelayTtNow(next.mmol, next.origin)
        if (pendingRelayTts.isNotEmpty()) {
            handler.postDelayed(relayTtRetryRunnable, TimeUnit.MINUTES.toMillis(5))
        }
    }

    private fun insertRelayTtNow(mmol: Double, origin: String) {
        val mgdl = mmol * app.aaps.core.data.configuration.Constants.MMOLL_TO_MGDL
        val sentAt = dateUtil.now()
        val tt = TT(
            timestamp = sentAt,
            duration = TimeUnit.MINUTES.toMillis(5),
            reason = TT.Reason.CUSTOM,
            lowTarget = mgdl,
            highTarget = mgdl
        )
        disposable += persistenceLayer.insertAndCancelCurrentTemporaryTarget(
            temporaryTarget = tt,
            action = Action.TT,
            source = Sources.TTDialog,
            note = "TT code $mmol ($origin)",
            listValues = listOf(
                ValueWithUnit.TETTReason(TT.Reason.CUSTOM),
                ValueWithUnit.Mgdl(mgdl),
                ValueWithUnit.Minute(5)
            )
        ).subscribe()
        // The note copy (2026-10-08, per explicit request): "LC<code>@<TT start time>". The master applies whichever of the TT and this
        // note it sees first and skips the other, matching them by that time.
        val copy = "LC$mmol@$sentAt"
        val te = TE(timestamp = sentAt + 1, type = TE.Type.NOTE, glucoseUnit = profileFunction.getUnits()).apply {
            this.note = copy
            this.duration = TimeUnit.MINUTES.toMillis(1)
        }
        disposable += persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = te,
            timestamp = sentAt + 1,
            action = Action.CAREPORTAL,
            source = Sources.TTDialog,
            note = copy,
            listValues = listOf(ValueWithUnit.SimpleString(copy))
        ).subscribe()
    }

    private fun updateIobCob() {
        val iobText = iobText()
        val iobDialogText = iobDialogText()
        val displayText = iobCobCalculator.getCobInfo("Overview COB").displayText(rh, decimalFormatter)
        val lastCarbsTime = persistenceLayer.getNewestCarbs()?.timestamp ?: 0L
        runOnUiThread {
            _binding ?: return@runOnUiThread
            binding.infoLayout.iob.text = iobText
            iobDialogTextCached = iobDialogText
            // Single tap / long-press / double-tap all live on one persistent GestureDetector (see
            // iobGestureDetector field) — re-attaching the listener here each refresh is fine/cheap, but
            // the detector instance itself must stay the same one across refreshes for double-tap
            // detection to work (see that field's own comment).
            binding.infoLayout.iobLayout.setOnTouchListener { _, event -> iobGestureDetector.onTouchEvent(event); true }
            // cob
            var cobText = displayText ?: rh.gs(app.aaps.core.ui.R.string.value_unavailable_short)

            val constraintsProcessed = loop.lastRun?.constraintsProcessed
            val lastRun = loop.lastRun
            if (config.APS && constraintsProcessed != null && lastRun != null) {
                if (constraintsProcessed.carbsReq > 0) {
                    //only display carbsreq when carbs have not been entered recently
                    if (lastCarbsTime < lastRun.lastAPSRun) {
                        cobText += "\n" + constraintsProcessed.carbsReq + " " + rh.gs(app.aaps.core.ui.R.string.required)
                    }
                    if (carbAnimation?.isRunning == false)
                        carbAnimation?.start()
                } else {
                    carbAnimation?.stop()
                    carbAnimation?.selectDrawable(0)
                }
            }
            binding.infoLayout.cob.text = cobText
        }
    }

    @SuppressLint("SetTextI18n")
    fun updateTemporaryTarget() {
        val units = profileFunction.getUnits()
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())
        runOnUiThread {
            _binding ?: return@runOnUiThread
            if (tempTarget != null) {
                setRibbon(
                    binding.tempTarget,
                    app.aaps.core.ui.R.attr.ribbonTextWarningColor,
                    app.aaps.core.ui.R.attr.ribbonWarningColor,
                    profileUtil.toTargetRangeString(tempTarget.lowTarget, tempTarget.highTarget, GlucoseUnit.MGDL, units) + " " + dateUtil.untilString(tempTarget.end, rh)
                )
            } else {
                profileFunction.getProfile()?.let { profile ->
                    // If the target is not the same as set in the profile then oref has overridden it
                    val targetUsed =
                        if (config.APS) loop.lastRun?.constraintsProcessed?.targetBG ?: 0.0
                        else if (config.AAPSCLIENT) processedDeviceStatusData.getAPSResult()?.targetBG ?: 0.0
                        else 0.0

                    if (targetUsed != 0.0 && abs(profile.getTargetMgdl() - targetUsed) > 0.01) {
                        aapsLogger.debug("Adjusted target. Profile: ${profile.getTargetMgdl()} APS: $targetUsed")
                        setRibbon(
                            binding.tempTarget,
                            app.aaps.core.ui.R.attr.ribbonTextWarningColor,
                            app.aaps.core.ui.R.attr.tempTargetBackgroundColor,
                            profileUtil.toTargetRangeString(targetUsed, targetUsed, GlucoseUnit.MGDL, units)
                        )
                    } else {
                        setRibbon(
                            binding.tempTarget,
                            app.aaps.core.ui.R.attr.ribbonTextDefaultColor,
                            app.aaps.core.ui.R.attr.ribbonDefaultColor,
                            profileUtil.toTargetRangeString(profile.getTargetLowMgdl(), profile.getTargetHighMgdl(), GlucoseUnit.MGDL, units)
                        )
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // On-update popups: coded-profile-name selection + native-automation close-match review. Neither
    // is gated on an actual app-version comparison -- both just check "is there pending work" on each
    // Overview resume, which naturally covers "on update" (new coded automations/keys introduced by an
    // update show up as new pending reviews) without needing separate version-tracking plumbing.
    // popupsShownThisSession avoids re-prompting every single fragment resume within one process
    // lifetime (e.g. switching tabs and back); a fresh app launch re-checks, so a dismissed-without-
    // deciding popup naturally reappears next full start.
    // ---------------------------------------------------------------------------------------------

    private var popupsShownThisSession = false

    private fun checkOnUpdatePopups() {
        if (popupsShownThisSession) return
        popupsShownThisSession = true
        val act = activity ?: return
        if (config.AAPSCLIENT) {
            checkCodedAutomationReviewPopup(act)
        } else if (preferences.get(OverviewStringKey.ApsAutoIsfProfileNamesReviewed).isEmpty())
            showProfileNamesPopup(act) { checkCodedAutomationReviewPopup(act) }
        else
            checkCodedAutomationReviewPopup(act)
    }

    private fun checkCodedAutomationReviewPopup(act: androidx.fragment.app.FragmentActivity) {
        val pending = automation.pendingCodedAutomationReviews()
        if (pending.isNotEmpty()) showCodedAutomationReviewPopup(act, pending)
    }

    // Lets the user pick which of their actual configured profiles fills each of the eight coded roles
    // (Standard/Low, plus the six Steroid tiers added 2026-08-23) that OpenAPSAutoISFPlugin.kt's
    // switchProfileIfNeeded() call sites read via StringKey.ApsAutoIsf*ProfileName, instead of hardcoded
    // literals. Not cancelable (no tap-outside-to-dismiss) since Cancel/OK are both handled explicitly
    // below and either one marks the flag reviewed.
    //
    // Client (AAPSCLIENT): does not write role prefs locally. Spinners show Live's snapshot value
    // (same rows as Virtual/Live, including StandardTierA and SteroidTier A–F). OK emits SetRole
    // Notes; Live's invoke() applies them. Fast coded-duration 51-57 still only carries one role.
    private data class ProfileRoleSpec(val label: String, val key: StringKey, val optional: Boolean = false)

    private val setRoleRelayKeys = listOf(
        StringKey.ApsAutoIsfStandardProfileName,
        StringKey.ApsAutoIsfStandardTierAProfileName,
        StringKey.ApsAutoIsfStandardTierBProfileName,
        StringKey.ApsAutoIsfStandardTierCProfileName,
        StringKey.ApsAutoIsfLowProfileName,
        StringKey.ApsAutoIsfLowTierAProfileName,
        StringKey.ApsAutoIsfLowTierBProfileName,
        StringKey.ApsAutoIsfLowTierCProfileName,
        StringKey.ApsAutoIsfMjTierAProfileName,
        StringKey.ApsAutoIsfSteroid100ProfileName,
        StringKey.ApsAutoIsfSteroid110ProfileName,
        StringKey.ApsAutoIsfSteroid130ProfileName,
        StringKey.ApsAutoIsfSteroid150ProfileName,
        StringKey.ApsAutoIsfSteroid190ProfileName,
        StringKey.ApsAutoIsfSteroid250ProfileName,
        StringKey.ApsAutoIsfSteroid300ProfileName,
    )

    // 2026-09-14: mirrors ProfileSwitchDialog.kt's steroidRoleKeyForProfileName() hasMarker gate --
    // this dialog assigns/relays all 14 roles (Standard/Low Current+tiers AND the six Steroid tiers)
    // from one shared, unfiltered profile list per spinner, with no cross-check between which spinner
    // a name was picked for and what the name itself says it is. Real incident traced via careportal
    // SetRole notes: "Steroid100" got written into autoisf_low_profile_name (LowCurrent) and later
    // autoisf_low90_profile_name (LowTierC) this way, and downstream automations then faithfully
    // treated LowCurrent as pointing at a Steroid profile for the rest of the day. Unlike
    // ProfileSwitchDialog, this dialog has no single "the role wasn't picked, a name was" moment to
    // auto-redirect from -- it is a bulk multi-role editor, so the safer fix here is to simply refuse
    // a Steroid-marked name for a Standard/Low role slot rather than silently guessing which Steroid
    // tier was actually meant.
    private fun isSteroidMarkedProfileName(name: String): Boolean =
        name.contains("steroid", ignoreCase = true) || name.contains("%")

    private fun emitSetRoleRelayNote(roleKey: StringKey, profileName: String) {
        val te = TE(
            timestamp = NoteTimestampAllocator.next(dateUtil.now()),
            type = TE.Type.NOTE,
            glucoseUnit = profileFunction.getUnits()
        ).apply {
            note = "SetRole ${roleKey.key}=$profileName"
        }
        disposable += persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = te,
            action = Action.CAREPORTAL,
            source = Sources.ProfileSwitchDialog,
            note = null,
            listValues = listOf(ValueWithUnit.SimpleString("SetRole ${roleKey.key}"))
        ).subscribe({}, { e -> aapsLogger.error(LTag.APS, "SetRole note insert failed", e) })
    }

    private fun showProfileNamesPopup(act: androidx.fragment.app.FragmentActivity, onDone: () -> Unit) {
        val profileNames = activePlugin.activeProfileSource.profile?.getProfileList()?.map { it.toString() } ?: emptyList()
        if (profileNames.isEmpty()) {
            // No profiles configured yet (e.g. very first run) -- nothing to pick from; skip silently
            // and let it re-check next resume rather than marking reviewed on incomplete data.
            onDone()
            return
        }
        val steroidsOffRoleKeys = setOf(
            StringKey.ApsAutoIsfStandardProfileName,
            StringKey.ApsAutoIsfStandardTierAProfileName,
            StringKey.ApsAutoIsfStandardTierBProfileName,
            StringKey.ApsAutoIsfStandardTierCProfileName,
            StringKey.ApsAutoIsfLowProfileName,
            StringKey.ApsAutoIsfLowTierAProfileName,
            StringKey.ApsAutoIsfLowTierBProfileName,
            StringKey.ApsAutoIsfLowTierCProfileName
        )
        val roleSpecs = listOf(
            ProfileRoleSpec("StandardCurrent (live role — automations reassign this):", StringKey.ApsAutoIsfStandardProfileName),
            ProfileRoleSpec("LowCurrent (live role — automations reassign this):", StringKey.ApsAutoIsfLowProfileName),
            ProfileRoleSpec("StandardTierA (stable floor, optional):", StringKey.ApsAutoIsfStandardTierAProfileName, optional = true),
            ProfileRoleSpec("StandardTierB (optional):", StringKey.ApsAutoIsfStandardTierBProfileName, optional = true),
            ProfileRoleSpec("StandardTierC (optional):", StringKey.ApsAutoIsfStandardTierCProfileName, optional = true),
            ProfileRoleSpec("LowTierA (optional floor):", StringKey.ApsAutoIsfLowTierAProfileName, optional = true),
            ProfileRoleSpec("LowTierB (optional):", StringKey.ApsAutoIsfLowTierBProfileName, optional = true),
            ProfileRoleSpec("LowTierC (optional):", StringKey.ApsAutoIsfLowTierCProfileName, optional = true),
            ProfileRoleSpec("MJ tier A (Standard tier A while MJ runs, optional):", StringKey.ApsAutoIsfMjTierAProfileName, optional = true),
            ProfileRoleSpec("SteroidTierA (ON, 100 baseline):", StringKey.ApsAutoIsfSteroid100ProfileName),
            ProfileRoleSpec("SteroidTierB (ON, 110):", StringKey.ApsAutoIsfSteroid110ProfileName),
            ProfileRoleSpec("SteroidTierC (ON, 130):", StringKey.ApsAutoIsfSteroid130ProfileName),
            ProfileRoleSpec("SteroidTierD (ON, 150):", StringKey.ApsAutoIsfSteroid150ProfileName),
            ProfileRoleSpec("SteroidTierE (ON, 190):", StringKey.ApsAutoIsfSteroid190ProfileName),
            ProfileRoleSpec("SteroidTierF (ON, 250):", StringKey.ApsAutoIsfSteroid250ProfileName),
            ProfileRoleSpec("SteroidTierG (ON, 300):", StringKey.ApsAutoIsfSteroid300ProfileName)
        )
        val relayOnly = config.AAPSCLIENT
        val liveRoles = if (relayOnly) mirroredAutoIsfSettings() else emptyMap()
        val notSetSentinel = if (relayOnly) "(leave unchanged — not sent to Live)" else "(not set -- falls back to Standard/Low)"
        val sharedHelp =
            "Steroids Off: StandardCurrent/LowCurrent are live pointers automations rewrite. StandardTierA is the stable floor — keep it separate so Current can be reassigned. Low/Standard Tiers A/B/C pair A+A, B+B, C+C. SteroidTierA–F are SteroidsON only."

        fun spinnerFor(current: String, optional: Boolean): Spinner {
            val spinner = Spinner(act)
            val names = if (current.isNotBlank() && current !in profileNames) listOf(current) + profileNames else profileNames
            val choices = if (optional) listOf(notSetSentinel) + names else names
            val adapter = ArrayAdapter(act, android.R.layout.simple_spinner_item, choices)
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spinner.adapter = adapter
            val selectedIndex = if (optional && current.isBlank()) 0 else choices.indexOf(current).let { if (it >= 0) it else 0 }
            spinner.setSelection(selectedIndex)
            return spinner
        }

        val reports = if (relayOnly) roleSpecs.map { spec ->
            loopListValue("role:${spec.key.key}") ?: liveRoles[spec.key.key]
        } else emptyList()
        val currents = roleSpecs.mapIndexed { index, spec ->
            if (relayOnly) reports[index].orEmpty() else preferences.get(spec.key)
        }
        val spinners = roleSpecs.mapIndexed { i, spec ->
            val current = currents[i]
            val optional = spec.optional || (relayOnly && current.isBlank())
            spinnerFor(current, optional)
        }
        val container = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(TextView(act).apply {
                text = if (relayOnly)
                    "$sharedHelp Client OK sends SetRole Notes to Live (slow NS). Fast coded Profile Switch still one role at a time. Spinners show Live snapshot${mirroredSettingsAge()}."
                else
                    sharedHelp
                setPadding(0, 0, 0, 24)
            })
            // The reversion tier, to read only (2026-12-25, per explicit request): where the roles go back to, which can
            // be a different rung from the one in force
            reversionTierText().takeIf { it.isNotEmpty() }?.let { tier ->
                addView(TextView(act).apply {
                    text = "Reversion tier $tier"
                    setPadding(0, 0, 0, 24)
                })
            }
            roleSpecs.forEachIndexed { i, spec ->
                val label = if (relayOnly) {
                    val reported = reports[i]
                    val state = reported?.let { rh.gs(R.string.direct_list_loop_phone_value, it.ifBlank { rh.gs(R.string.direct_list_value_not_set) }) }
                        ?: loopValueUnavailable()
                    "${spec.label}  [$state]"
                } else spec.label
                addView(TextView(act).apply { text = label; if (i > 0) setPadding(0, 32, 0, 0) })
                addView(spinners[i])
            }
        }
        val scrollView = ScrollView(act).apply {
            addView(container)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        androidx.appcompat.app.AlertDialog.Builder(act)
            .setTitle(if (relayOnly) "Relay coded profiles to Live" else "Select coded profiles")
            .setView(scrollView)
            .setCancelable(false)
            .setPositiveButton(rh.gs(app.aaps.core.ui.R.string.ok)) { _, _ ->
                if (relayOnly) {
                    var sent = 0
                    var blocked = 0
                    roleSpecs.forEachIndexed { i, spec ->
                        if (spec.key !in setRoleRelayKeys) return@forEachIndexed
                        val selected = spinners[i].selectedItem?.toString().orEmpty()
                        if (selected.isBlank() || selected == notSetSentinel || selected == currents[i]) return@forEachIndexed
                        if (spec.key in steroidsOffRoleKeys && isSteroidMarkedProfileName(selected)) {
                            blocked++
                            return@forEachIndexed
                        }
                        emitSetRoleRelayNote(spec.key, selected)
                        sent++
                    }
                    ToastUtils.infoToast(
                        act,
                        when {
                            blocked > 0 -> "Sent $sent SetRole Note(s); refused $blocked Steroid-named profile(s) for a Standard/Low role -- pick the matching SteroidTier slot instead."
                            sent == 0   -> "Nothing sent (all left unchanged). Use Profile Switch for a fast one-role relay."
                            else        -> "Sent $sent SetRole Note(s) to Live. Wait for RoleSet on the pump phone."
                        }
                    )
                } else {
                    var touchedSteroidsOffRoles = false
                    var blocked = 0
                    roleSpecs.forEachIndexed { i, spec ->
                        // 2026-11-17, per explicit request: the name shown, not a position looked up in profileNames.
                        // spinnerFor() puts a role's saved name that is missing from this phone's list first, which shifted
                        // every position by one: OK saved the profile above the one picked, and the last one crashed
                        // (IndexOutOfBoundsException, Virtual 1515, 17 Nov 12:06).
                        val shown = spinners[i].selectedItem?.toString().orEmpty()
                        val value = if (shown == notSetSentinel) "" else shown
                        if (spec.key in steroidsOffRoleKeys && isSteroidMarkedProfileName(value)) {
                            blocked++
                            return@forEachIndexed
                        }
                        val previous = preferences.get(spec.key)
                        preferences.put(spec.key, value)
                        if (spec.key in steroidsOffRoleKeys && previous != value) touchedSteroidsOffRoles = true
                    }
                    if (blocked > 0) {
                        ToastUtils.warnToast(
                            act,
                            "Refused $blocked Steroid-named profile(s) for a Standard/Low role -- left unchanged. Pick the matching SteroidTier slot instead."
                        )
                    }
                    if (touchedSteroidsOffRoles) {
                        try {
                            automationStateService.setState("Steroids", "Steroids Off")
                        } catch (e: IllegalStateException) {
                            aapsLogger.error(LTag.APS, "List1 cannot write Steroids Off", e)
                        }
                    }
                    preferences.put(OverviewStringKey.ApsAutoIsfProfileNamesReviewed, dateUtil.now().toString())
                }
                onDone()
            }
            .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel)) { _, _ ->
                if (!relayOnly)
                    preferences.put(OverviewStringKey.ApsAutoIsfProfileNamesReviewed, dateUtil.now().toString())
                onDone()
            }
            .show()
    }

    // Checklist of native Automation-tab events whose titles are CLOSE (but not EXACT) matches against
    // the coded automation registry (see CodedAutomationNames.kt) and have no stored decision yet.
    // Unchecked by default (matches the prior blanket-suppress behaviour until explicitly opted in).
    // EXACT matches never appear here — those stay auto-denied unconditionally, no prompt at all.
    private fun showCodedAutomationReviewPopup(act: androidx.fragment.app.FragmentActivity, pending: List<String>) {
        val checkBoxes = pending.map { title -> CheckBox(act).apply { text = title; isChecked = false } }
        val container = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            // Explanatory text lives INSIDE the scrolling content rather than in setMessage() -- see
            // the layout note below; setMessage() adds a second, separately-measured block competing
            // with the list for vertical space, which is part of what pushed the buttons off-screen.
            addView(TextView(act).apply {
                text = "Names close to a coded automation, currently suppressed. Check any to allow."
                setPadding(0, 0, 0, 24)
            })
            checkBoxes.forEach { addView(it) }
        }
        // WRAP_CONTENT, deliberately NOT a fixed pixel height. Earlier attempts capped this at a
        // fraction of screen height (50%, then 30%) via ViewGroup.LayoutParams(_, maxHeightPx) -- but
        // that sets an EXACT height, not a maximum, so the ScrollView claimed that slab unconditionally
        // and "title + message + slab + button row" could still exceed the window, pushing the OK/Cancel
        // row off-screen with no way to reach it (a real lockout, not a scroll inconvenience). Tuning
        // the fraction only moves the item count at which it breaks; it never removes the failure mode,
        // which is why 30% still reproduced it. With WRAP_CONTENT the AlertDialog measures this view
        // against the space remaining AFTER reserving title and buttons, and a ScrollView shrinks to
        // whatever it is given -- so the buttons are structurally guaranteed to stay visible at any item
        // count, on any screen size, and the list simply scrolls internally when it doesn't all fit.
        val scrollView = ScrollView(act).apply {
            addView(container)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        androidx.appcompat.app.AlertDialog.Builder(act)
            .setTitle("Review native automations")
            .setView(scrollView)
            .setPositiveButton(rh.gs(app.aaps.core.ui.R.string.ok)) { _, _ ->
                automation.saveCodedAutomationDecisions(pending.indices.associate { pending[it] to checkBoxes[it].isChecked })
            }
            // Cancel: no decisions saved at all -- these stay pending and the checklist reappears next launch.
            .setNegativeButton(rh.gs(app.aaps.core.ui.R.string.cancel), null)
            .show()
    }

    private fun setRibbon(view: TextView, attrResText: Int, attrResBack: Int, text: String) {
        with(view) {
            setText(text)
            setBackgroundColor(rh.gac(context, attrResBack))
            setTextColor(rh.gac(context, attrResText))
            compoundDrawables[0]?.setTint(rh.gac(context, attrResText))
        }
    }

    // Rolling history stays full-scale (initRange). PRE on only grows endTime by up to 1h so
    // prediction dots sit to the right of now. Never subtract that hour from fromTime — that is
    // what emptied the 1h graph.
    private fun extendEndTimeForPredictions() {
        val menuChartSettings = overviewMenus.setting
        if (menuChartSettings.isEmpty()) return
        if (!menuChartSettings[0][OverviewMenus.CharType.PRE.ordinal]) return
        val predictionsAvailable = if (config.APS) loop.lastRun?.request?.hasPredictions == true else config.AAPSCLIENT
        if (!predictionsAvailable) return
        val apsResult = if (config.APS) loop.lastRun?.constraintsProcessed else processedDeviceStatusData.getAPSResult()
        val latest = apsResult?.latestPredictionsTime ?: 0L
        val maxEnd = overviewData.toTime + TimeUnit.HOURS.toMillis(1)
        overviewData.endTime = if (latest > overviewData.toTime) min(latest, maxEnd) else maxEnd
    }

    /**
     * The day navigator strip above the IOB graph (2027-01-02, per explicit request), gated by
     * [app.aaps.core.keys.BooleanKey.ApsAutoIsfShowDayNavStrip].
     *
     * [windowFrom] and [windowTo] are the part of the day the main graph is showing, which the strip marks with a band.
     * The strip spans DAY_NAV_SPAN_HOURS ending at that window, so an older window brought up by the date picker or the
     * arrows keeps its band in view instead of leaving the strip empty.
     */
    private fun updateDayNavStrip(windowFrom: Long, windowTo: Long) {
        val strip = _binding?.graphsLayout?.dayNavStrip ?: return
        if (!preferences.get(BooleanKey.ApsAutoIsfShowDayNavStrip)) {
            strip.visibility = View.GONE
            return
        }
        strip.visibility = View.VISIBLE
        if (!dayNavPickSet) {
            // White for in range is the view's own default, because the strip's background is black in both themes.
            strip.setColors(
                low = rh.gac(strip.context, app.aaps.core.ui.R.attr.lowColor),
                high = rh.gac(strip.context, app.aaps.core.ui.R.attr.highColor),
                mark = rh.gac(strip.context, app.aaps.core.ui.R.attr.graphGrid)
            )
            strip.onPick = { pickDayNavTime(it) }
            dayNavPickSet = true
        }
        dayNavWindowFrom = windowFrom
        dayNavWindowTo = windowTo
        val now = dateUtil.now()
        val spanMs = TimeUnit.HOURS.toMillis(DAY_NAV_SPAN_HOURS)
        // A live window ends at now, even when predictions push its right edge an hour into the future, so the whole band
        // stays on the strip. An older window ends where it ends.
        val end = if (historicalStartTime == null) max(now, windowTo) else windowTo
        val start = end - spanMs
        val stale = now - dayNavReadingsAt > TimeUnit.MINUTES.toMillis(1)
        if (stale || start != dayNavReadingsStart || end != dayNavReadingsEnd) {
            dayNavReadingsAt = now
            dayNavReadingsStart = start
            dayNavReadingsEnd = end
            // Off the UI thread: this is the strip's own database read, the one thing the graphs have not already loaded.
            disposable += Single.fromCallable { persistenceLayer.getBgReadingsDataFromTimeToTime(start, end, true) }
                .subscribeOn(aapsSchedulers.io)
                .observeOn(aapsSchedulers.main)
                .subscribe({ values ->
                               dayNavReadings = values.map { DayNavStripView.Reading(it.timestamp, profileUtil.fromMgdlToUnits(it.value)) }
                               drawDayNavStrip()
                           }, fabricPrivacy::logException)
        }
        drawDayNavStrip()
    }

    /** Hands the strip everything it draws. Called once per overview update and again when its own glucose read comes back. */
    private fun drawDayNavStrip() {
        val strip = _binding?.graphsLayout?.dayNavStrip ?: return
        strip.update(
            rangeStart = dayNavReadingsStart,
            rangeEnd = dayNavReadingsEnd,
            values = dayNavReadings,
            lowMark = preferences.get(UnitDoubleKey.OverviewLowMark),
            highMark = preferences.get(UnitDoubleKey.OverviewHighMark),
            windowFrom = dayNavWindowFrom,
            windowTo = dayNavWindowTo,
            now = dateUtil.now()
        )
    }

    /**
     * A tap or a released drag on the strip: the main graph moves to that time, keeping the hours it shows.
     *
     * The picked time becomes the middle of the window where it can, so what was tapped is in view rather than at an edge.
     * A window that would reach past the live edge goes back to live instead, the same branch the forward arrow uses, so
     * the graphs follow the current time again rather than freezing at a window that happens to end now.
     */
    private fun pickDayNavTime(picked: Long) {
        val rangeMillis = TimeUnit.HOURS.toMillis(overviewData.rangeToDisplay.toLong())
        val liveStart = currentLiveWindowStart(rangeMillis)
        val targetStart = picked - rangeMillis / 2
        if (targetStart >= liveStart) {
            if (historicalStartTime == null) return
            historicalStartTime = null
            overviewHistoryData.overviewData.reset()
            graphZoomWidth = null
            graphZoomEndTime = null
            binding.graphsLayout.historyDate.text = ""
            updateGraph()
            return
        }
        loadOverviewDate(targetStart, "overview day nav strip")
    }

    private fun enableGraphWheelZoom(graph: GraphView) {
        graph.setOnGenericMotionListener { _, event ->
            if (event.action != MotionEvent.ACTION_SCROLL || (event.metaState and KeyEvent.META_CTRL_ON) == 0) return@setOnGenericMotionListener false
            val delta = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (delta == 0f) return@setOnGenericMotionListener false
            val end = graph.viewport.getMaxX(false)
            val width = end - graph.viewport.getMinX(false)
            if (!width.isFinite() || width <= 0.0) return@setOnGenericMotionListener false
            graphZoomWidth = (if (delta > 0f) width / 1.08 else width * 1.08)
                .coerceIn(TimeUnit.MINUTES.toMillis(30).toDouble(), TimeUnit.HOURS.toMillis(24).toDouble())
            // A live right edge continues to move with time; a selected historical edge stays fixed.
            val displayedEndTime = if (historicalStartTime != null) overviewHistoryData.overviewData.endTime else overviewData.endTime
            graphZoomEndTime = if (abs(end - displayedEndTime) < 1000.0) null else end
            updateGraph()
            true
        }
    }

    private fun updateGraph() {
        _binding ?: return
        // Refresh the rolling time window on every actual redraw, not just at plugin startup or when
        // the scale preference itself changes (the only two places initRange() was otherwise called --
        // see OverviewPlugin.onStart() and IobCobCalculatorPlugin's RangeToDisplay preference listener).
        // Without this, initRange()'s own "always end near now" fix (2026-09-12) only ever re-anchored
        // at those two rare moments -- for the rest of a session, updateGraph() below kept reading the
        // SAME stale overviewData.fromTime/endTime every time new data triggered a redraw (roughly every
        // 5 min via UpdateGraphWorker), so the window still went stale between app-opens/scale-changes
        // exactly like before that fix, just with a smaller worst-case gap. Confirmed 2026-09-13 per
        // user report that the 1h view still wasn't rolling. initRange() itself is cheap (three field
        // assignments, no I/O), so calling it on every redraw has no real cost.
        val overviewData = if (historicalStartTime != null) overviewHistoryData.overviewData else this.overviewData
        if (historicalStartTime == null) overviewData.initRange()
        // One-shot cross-module signal from CleanGraphTT (OpenAPSAutoISFPlugin.kt, TT=5.042): applies the
        // same "no SMB labels, no BGL arrowheads, solid uniform-green line" combo as long-pressing IOB
        // then Basal, then clears itself so it doesn't keep re-applying and block manual long-presses
        // afterward.
        if (preferences.get(BooleanKey.ApsAutoIsfCleanGraphRequested)) {
            PointsWithLabelGraphSeries.showSmbLabels = false
            PointsWithLabelGraphSeries.basalToggleIndex = 2
            preferences.put(BooleanKey.ApsAutoIsfCleanGraphRequested, false)
        }
        // One-shot from List 3 "Graph back to normal" (TT 5.246): undoes the clean-graph combo above (SMB labels on, arrows and line normal).
        if (preferences.get(BooleanKey.ApsAutoIsfGraphResetRequested)) {
            PointsWithLabelGraphSeries.showSmbLabels = true
            PointsWithLabelGraphSeries.basalToggleIndex = 0
            preferences.put(BooleanKey.ApsAutoIsfGraphResetRequested, false)
        }
        // 2026-10-10: the graph text lines (every one but the hypoprediction line) follow Settings > AutoISF "Show the text lines".
        PointsWithLabelGraphSeries.showTextRows = preferences.get(BooleanKey.ApsAutoIsfShowGraphText)
        // Simple graphs (2026-11-21, per explicit request; the word above the acce label): the main graph superclean at
        // SIMPLE_BG_GRAPH_HEIGHT_DP, G1 at SIMPLE_IOB_GRAPH_HEIGHT_DP, G2 onwards curves only at SIMPLE_SECONDARY_GRAPH_HEIGHT_DP,
        // none with a time row, G2 onwards without their label. Graph 5 is unchanged. The skin heights stay for Detailed.
        // Keep in sync with HistoryBrowseActivity.kt.
        val simpleGraphs = preferences.get(BooleanKey.ApsAutoIsfSimpleGraphs)
        val graphAlgorithm = if (config.AAPSCLIENT) processedDeviceStatusData.getAPSResult()?.algorithm?.name
        else runCatching { activePlugin.activeAPS.algorithm.name }.getOrNull()
        val hideG2ThroughG4 = (graphAlgorithm != null && graphAlgorithm != "AUTO_ISF") ||
            (simpleGraphs && preferences.get(BooleanKey.HideG2G3InSimpleGraphs))
        PointsWithLabelGraphSeries.simpleGraphs = simpleGraphs
        updateSimpleGraphsToggle()
        setGraphHeight(binding.graphsLayout.bgGraph, if (simpleGraphs) SIMPLE_BG_GRAPH_HEIGHT_DP else skinProvider.activeSkin().mainGraphHeight)
        // The main graph's box shares the leftover height with Graph 5's (layout_weight 1 each). Simple graphs: it wraps the
        // graph instead, so G1 follows right under it rather than after a gap (2026-11-21, per explicit request).
        (binding.graphsLayout.bgGraph.parent as? View)?.let { box ->
            (box.layoutParams as? LinearLayout.LayoutParams)?.let { params ->
                val height = if (simpleGraphs) ViewGroup.LayoutParams.WRAP_CONTENT else 0
                val weight = if (simpleGraphs) 0f else 1f
                if (params.height != height || params.weight != weight) {
                    params.height = height
                    params.weight = weight
                    box.layoutParams = params
                }
            }
        }
        val pump = activePlugin.activePump
        val displayTimeZone = MasterGraphTime.forClient(config, preferences)
        val graphCurrentTime = MasterGraphTime.timeString(binding.root.context, dateUtil, dateUtil.now(), displayTimeZone)
        binding.graphsLayout.graphCurrentTime.text = MasterGraphTime.withFreeStorage(graphCurrentTime, config, dateUtil.now(), preferences)
        binding.graphsLayout.historyDate.text = historicalStartTime?.let {
            MasterGraphTime.dateAndTimeString(binding.root.context, dateUtil, it, displayTimeZone)
        }.orEmpty()
        binding.graphsLayout.historyDate.visibility = if (historicalStartTime != null) View.VISIBLE else View.GONE
        // An older window shows no current BG under the hours drop-down (2026-10-27); back on now it shows again
        binding.graphsLayout.graphBgValue.visibility =
            if (historicalStartTime == null && binding.graphsLayout.graphBgValue.text.isNotEmpty()) View.VISIBLE else View.GONE
        binding.graphsLayout.graphCurrentTime.visibility = binding.graphsLayout.graphBgValue.visibility
        val graphData = graphDataProvider.get().with(binding.graphsLayout.bgGraph, overviewData, displayTimeZone)
        val menuChartSettings = overviewMenus.setting
        if (menuChartSettings.isEmpty()) return
        if (historicalStartTime == null) extendEndTimeForPredictions()
        if (graphZoomDefaultHours != overviewData.rangeToDisplay) {
            graphZoomWidth = null
            graphZoomEndTime = null
            graphZoomDefaultHours = overviewData.rangeToDisplay
        }
        val graphEndTime = graphZoomEndTime?.toLong() ?: overviewData.endTime
        val graphFromTime = graphZoomWidth?.let { graphEndTime - it.toLong() } ?: overviewData.fromTime
        updateDayNavStrip(graphFromTime, graphEndTime)
        // 2026-10-15, per explicit request: a clean graph whenever more than 6 hours are shown. Before, only a Ctrl + mouse
        // wheel zoom past the chosen range switched it on, so on a phone (no mouse wheel) a 12 or 24 h graph was never clean.
        // The chosen range counts, not the drawn width, which also holds up to 1 h of predictions.
        val shownMs = graphZoomWidth ?: TimeUnit.HOURS.toMillis(overviewData.rangeToDisplay.toLong()).toDouble()
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val cleanAboveHours = if (portrait) CLEAN_GRAPH_PORTRAIT_ABOVE_HOURS else CLEAN_GRAPH_ABOVE_HOURS
        PointsWithLabelGraphSeries.automaticCleanGraph = shownMs > TimeUnit.HOURS.toMillis(cleanAboveHours).toDouble()
        graphData.addInRangeArea(
            graphFromTime, graphEndTime,
            preferences.get(UnitDoubleKey.OverviewLowMark),
            preferences.get(UnitDoubleKey.OverviewHighMark)
        )
        graphData.addBgReadings(menuChartSettings[0][OverviewMenus.CharType.PRE.ordinal], context)
        graphData.addBucketedData()
        graphData.addTreatments(context) { bolus ->
            uiInteraction.runBolusCalculationDialog(childFragmentManager, bolus.data.timestamp, bolus.data.amount, bolus.label)
        }
        if (!simpleGraphs) graphData.addEps(context, 0.95)
        // Simple graphs: the renderer keeps only the Tier 3 boost "B" of these
        if (menuChartSettings[0][OverviewMenus.CharType.TREAT.ordinal] || simpleGraphs)
            graphData.addTherapyEvents()
        // 2026-10-23, per explicit request: the automatic clean graph (more than CLEAN_GRAPH_ABOVE_HOURS, or CLEAN_GRAPH_PORTRAIT_ABOVE_HOURS in portrait, shown) also leaves out
        // the insulin activity and carbs model curves. 2026-11-15, per explicit request: Raw and smoothed raw (UKF) BG are no
        // longer left out; they follow their own graph menu switches, as set (as in v4).
        val cleanGraph = PointsWithLabelGraphSeries.automaticCleanGraph || simpleGraphs
        // 2026-12-04, per explicit request: the insulin activity line stays in the clean graph and in Simple graphs when ticked
        if (menuChartSettings[0][OverviewMenus.CharType.ACT.ordinal])
            graphData.addActivity(0.8)
        // Line1 (empirical Carbs Absorption): checkbox is a master gate (off => always off, regardless
        // of push state). carbLine1QuickShow is set directly by the relevant long-press ACTIONS (basal
        // icon push0/push1/push2, IOB icon press) -- not derived by passively reading basalToggleIndex,
        // since that would wrongly react to the IOB icon's own incidental reset of that counter.
        if (menuChartSettings[0][OverviewMenus.CharType.CARB_ABS.ordinal] && PointsWithLabelGraphSeries.carbLine1QuickShow && !simpleGraphs)
            graphData.addCarbAbsorption(0.8)
        // Line2 (carb model curve) is intentionally independent of line1's own checkbox/toggle state --
        // controlled purely by its own settings switch, never affected by the CARB_ABS checkbox above or
        // any basal-icon/IOB-icon long-press effect on line1.
        if (preferences.get(BooleanKey.ApsAutoIsfShowCarbModelCurve) && !cleanGraph)
            graphData.addCarbModelCurve(0.8)
        if (overviewMenus.isActiveCharTypeData(0, OverviewMenus.CharType.UAM_CARB_IMPACT.ordinal) && !simpleGraphs)
            graphData.addUamCarbImpact(0.8)
        if (overviewMenus.isActiveCharTypeData(0, OverviewMenus.CharType.COMBINED_CARBS.ordinal) && !simpleGraphs)
            graphData.addCombinedCarbs(0.8)
        if (overviewMenus.isActiveCharTypeData(0,OverviewMenus.CharType.BG_PARAB.ordinal) && !simpleGraphs)
            graphData.addBgParabola(menuChartSettings[0][OverviewMenus.CharType.PRE.ordinal],1.0)
        // Raw and smoothed raw (UKF) BG stay in Simple graphs too, as their switches say (2026-11-21, per explicit request)
        if (overviewMenus.isActiveCharTypeData(0, OverviewMenus.CharType.RAW_BG.ordinal))
            graphData.addRawBg(false)
        if (overviewMenus.isActiveCharTypeData(0, OverviewMenus.CharType.RAW_BG_SMOOTHED.ordinal))
            graphData.addRawBgSmoothed(false)
        val showBasal = (pump.pumpDescription.isTempBasalCapable || config.AAPSCLIENT) &&
            menuChartSettings[0][OverviewMenus.CharType.BAS.ordinal]
        val insulinColumnsShown = (!config.APS || !simpleGraphs) && showBasal && overviewData.insulinColumnSeries.isNotEmpty()
        if (insulinColumnsShown) graphData.addInsulinTotalColumns()
        else if (showBasal) graphData.addBasals()
        graphData.addTargetLine()
        graphData.addRunningModes()
        graphData.addNowLine(dateUtil.now())
        // Libre 1-min / AAPS (smoothed) 1-min delta labels attached to the actual current graph points —
        // must be on THIS graph (the real BG graph, same y-scale as the plotted points), not a secondary
        // graph panel. The hypo-prediction row is fixed-position (ignores y-scale entirely), but stays
        // here too since it wants the main graph's own basal-column area at the bottom, not graph1's.
        // Replaces the old raw-Libre 15-min delta label (Shape.L1_DELTA_POINT, removed) -- that one could
        // briefly show the "old" direction near an inflection since it was a raw two-point slope; this
        // tracks the same UKF-smoothed curve drawn as the blue dashed line instead.
        if (!simpleGraphs) {
            graphData.addA1DeltaAnnotation()
            graphData.addUkfDeltaAnnotation()
        }
        // The hypoprediction row stays in Simple graphs too (2026-11-21, per explicit request)
        graphData.addHpAnnotation()
        if (!simpleGraphs) graphData.addIobPeakMainAnnotation()

        // set manual x bounds to have nice steps
        graphData.setNumVerticalLabels()
        graphData.formatAxis(graphFromTime, graphEndTime)
        enableGraphWheelZoom(binding.graphsLayout.bgGraph)
        graphData.applyFontScale(skinProvider.activeSkin().graphFontScale)

        graphData.performUpdate()

        // ScaledDataPoints share these Scale instances across every graph. Preserve the main graph's
        // values because graph5/secondary graph setup below may otherwise overwrite them; client and
        // full AAPS often have different secondary selections, which made ComboCarbs peak at different
        // heights (about 65% on the client) despite both main-graph calls requesting scale 0.8.
        val mainActivityScaleMultiplier = overviewData.actScale.multiplier.takeIf {
            menuChartSettings[0][OverviewMenus.CharType.ACT.ordinal]
        }
        val mainCombinedCarbsScaleMultiplier = overviewData.combinedCarbsScale.multiplier.takeIf {
            overviewMenus.isActiveCharTypeData(0, OverviewMenus.CharType.COMBINED_CARBS.ordinal)
        }
        val mainBasalScaleMultiplier = overviewData.basalScale.multiplier.takeIf {
            (pump.pumpDescription.isTempBasalCapable || config.AAPSCLIENT) &&
                menuChartSettings[0][OverviewMenus.CharType.BAS.ordinal]
        }

        // 5th graph: always-on BGL/carb/insulin-activity/basal picture. Deliberately NOT gated by
        // the main graph's own checkboxes/quick-toggles (menuChartSettings[0][...], isActiveCharTypeData,
        // carbLine1QuickShow) -- graph5 shows all of these regardless of what's switched off on graph 0.
        // Not part of the CharTypeData/secondary-graphs menu system (that only lets primary types target
        // graph 0) -- one on/off switch for the whole panel (BooleanKey.ApsAutoIsfShowGraph5), plus an
        // independent BGL-only sub-toggle (BooleanKey.ApsAutoIsfGraph5BglOnly) that hides insulin activity
        // and the 3 carb-related lines while leaving BGL/basal/annotation rows alone. Both reachable from
        // list2's "Graph: Graph5 panel" GraphToggleEntry; the panel on/off is also mirrored in list1 as a
        // quick single-tap toggle (5.142) for convenience -- same underlying key, no divergence risk.
        // No treatments/therapy-events/notes/delta-annotations/hypo-prediction row -- those are
        // label/marker-bearing (bolus doses, carb grams, note text); this panel is plain data lines only.
        // Fork (2026-11-26, per explicit request): worked out here, not only with Graph5 on, so the main graph shows it too,
        // right of the hours drop-down (graph_battery), on the current window only. Graph5's legend keeps it as well.
        val batteryLabel = dateUtil.now().let { now ->
            if (config.AAPSCLIENT || pump is VirtualPump) {
                val uploaders = processedDeviceStatusData.uploaderMap
                val reported = processedDeviceStatusData.device?.device?.let { uploaders["openaps://$it"] }
                val uploader = reported ?: uploaders.values.maxByOrNull { it.clock }
                uploader?.batteryEstimate?.label(now, dateUtil)
            } else {
                UploaderBatteryEstimate.local.record(now, receiverStatusStore.batteryLevel, receiverStatusStore.isCharging)
                UploaderBatteryEstimate.local.label(now, dateUtil)
            }
        }
        binding.graphsLayout.graphBattery.text = batteryLabel.orEmpty()
        binding.graphsLayout.graphBattery.visibility =
            if (historicalStartTime == null && !batteryLabel.isNullOrEmpty()) View.VISIBLE else View.GONE
        if (preferences.get(BooleanKey.ApsAutoIsfShowGraph5)) {
            binding.graphsLayout.graph5Container.visibility = View.VISIBLE
            val graph5Data = graphDataProvider.get().with(binding.graphsLayout.graph5, overviewData, displayTimeZone)
            graph5Data.addInRangeArea(
                overviewData.fromTime, overviewData.endTime,
                preferences.get(UnitDoubleKey.OverviewLowMark),
                preferences.get(UnitDoubleKey.OverviewHighMark)
            )
            // hideGraph5BglAndUam (basalToggleIndex==2 / uniformGreenBg) used to suppress graph5's own
            // BGL traces + UAM line whenever that basal-icon short-press state was active on the MAIN
            // graph -- removed 2026-08-15: graph5 is meant to be independent of anything switched off/on
            // via graph 0's own toggles (see the panel's top comment), and this was the one place graph5
            // still inherited a graph-0-scoped state. addBasals() below still applies its own internal
            // uniformGreenBg suppression to the ISF-weighted temp-basal overlay lines specifically (see
            // GraphData.addBasals()) -- that one's left alone, it's about the basal lines themselves, not
            // the BGL lines this block draws.
            // BooleanKey.ApsAutoIsfGraph5BglOnly, reachable from list2's "Graph: Graph5 panel" entry
            // (second checkbox, normally calibration -- repurposed here). false (default) = unchanged
            // prior behaviour, every series below stays on; true = skip insulin activity and all 3
            // carb-related lines, BGL/basal/annotation rows untouched.
            val graph5BglOnly = preferences.get(BooleanKey.ApsAutoIsfGraph5BglOnly)
            graph5Data.addBgReadings(true, context, drawSeries = true)
            graph5Data.addBucketedData()
            if (!graph5BglOnly) {
                graph5Data.addActivity(0.8)             // insulin activity
                graph5Data.addCarbModelCurve(0.8)        // theoretical carb model curve (still needs ApsAutoIsfShowCarbModelCurve
                                                          // globally on for there to be any data -- that's a data-availability
                                                          // flag, not a "switched off on graph 0" toggle, so it's left alone)
                graph5Data.addUamCarbImpact(0.8) // UAM assumed carbs
                graph5Data.addCombinedCarbs(0.8)         // absorption + UAM combined
            }
            graph5Data.addBgParabola(true, 1.0)
            graph5Data.addRawBg(false)
            // Graph5-only UKF1 (UKF2/UKF3 graph lines stopped 2026-09-02).
            graph5Data.addRawBgSmoothedGraph5(false)
            if (pump.pumpDescription.isTempBasalCapable || config.AAPSCLIENT) graph5Data.addBasals()
            // SMB delivered / acce weight / pp weight / profile basal: always on graph5 (even in BGL-only mode), top band.
            // After every scale-setting series above so maxY is final. Keep in sync with HistoryBrowseActivity.kt.
            graph5Data.addTopBandLines()
            binding.graphsLayout.graph5Legend.text = graph5Data.topBandLegend(batteryLabel)
            // Live target offset / last dura-taper time, fixed at the top of graph5's basal-column
            // area, one line below the pp/acc/du row.
            graph5Data.addTargetOffsetDuTAnnotation()
            // "pp= acc= du=" row: moved off graph3 (which now hosts the SMB-stack-total labels) onto
            // graph5 specifically -- this is THIS graph, not bg_graph (see graph5_container in
            // overview_graphs_layout.xml). Positioned via a real value near 4.0 mmol, not a pixel
            // fraction of graph height and not the live current BG either -- see Shape.PP_ACC_DU_ROW's
            // own comment (graph5's basal bars occupy negative Y, same as bg_graph).
            graph5Data.addIsfWeightsRow()
            graph5Data.addTargetLine()
            graph5Data.addRunningModes()
            graph5Data.addNowLine(dateUtil.now())
            graph5Data.setNumVerticalLabels()
            graph5Data.formatAxis(graphFromTime, graphEndTime)
            enableGraphWheelZoom(binding.graphsLayout.graph5)
            graph5Data.applyFontScale(skinProvider.activeSkin().graphFontScale)
            graph5Data.performUpdate()
        } else {
            binding.graphsLayout.graph5Container.visibility = View.GONE
        }

        // 2nd graphs
        prepareGraphsIfNeeded(menuChartSettings.size)
        val secondaryGraphsData = mutableMapOf<Int, GraphData>()

        val now = System.currentTimeMillis()
        val labelBg = lastBgData.lastBg()?.takeIf { historicalStartTime == null }
        val labelBgText = labelBg?.let { profileUtil.fromMgdlToStringInUnits(it.recalculated) }
        val labelBgColor = lastBgData.lastBgColor(context)
        val labelBgIsActual = lastBgData.isActualBg()
        for (g in 0 until min(secondaryGraphs.size, menuChartSettings.size - 1)) {
            if (hideG2ThroughG4 && g in 1..3) continue
            val secondGraphData = graphDataProvider.get().with(secondaryGraphs[g], overviewData, displayTimeZone)
            var useABSForScale = false
            var useIobForScale = false
            var useCobForScale = false
            var useIobThForScale = false
            var useDevForScale = false
            var useRatioForScale = false
            var useVarSensForScale = false
            var useDSForScale = false
            var useBGIForScale = false
            var useHRForScale = false
            var useSTEPSForScale = false
            var useStepsLinesForScale = false
            var useFINAL_ISFForScale = false
            var useACCE_ISFForScale = false
            var useBG_ISFForScale = false
            var usePP_ISFForScale = false
            var useDURA_ISFForScale = false
            var useRAWBGForScale = false
            var useUAMForScale = false
            var useCombinedCarbsForScale = false
            when {
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.ABS.ordinal)        -> useABSForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.IOB.ordinal)        -> useIobForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.COB.ordinal)        -> useCobForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.IOB_TH.ordinal)     -> useIobThForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DEV.ordinal)        -> useDevForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.BGI.ordinal)        -> useBGIForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.SEN.ordinal)        -> useRatioForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.VAR_SEN.ordinal)    -> useVarSensForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DEVSLOPE.ordinal)   -> useDSForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.HR.ordinal)         -> useHRForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.STEPS.ordinal)      -> useSTEPSForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.STEPS_LINES.ordinal) -> useStepsLinesForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.FIN_ISF.ordinal)    -> useFINAL_ISFForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.ACC_ISF.ordinal)    -> useACCE_ISFForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.BG_ISF.ordinal)     -> useBG_ISFForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.PP_ISF.ordinal)     -> usePP_ISFForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DUR_ISF.ordinal)    -> useDURA_ISFForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.RAW_BG.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.RAW_BG_SMOOTHED.ordinal) -> useRAWBGForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.UAM_CARB_IMPACT.ordinal) -> useUAMForScale = true
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.COMBINED_CARBS.ordinal) -> useCombinedCarbsForScale = true
            }

            val alignDevBgiScale = menuChartSettings[g + 1][OverviewMenus.CharType.DEV.ordinal] && menuChartSettings[g + 1][OverviewMenus.CharType.BGI.ordinal]
            val alignAbsScale = menuChartSettings[g + 1][OverviewMenus.CharType.ABS.ordinal] && overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.IOB_TH.ordinal)
            val alignIobScale = menuChartSettings[g + 1][OverviewMenus.CharType.IOB.ordinal] && overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.IOB_TH.ordinal)
            val maxCommonIob = when {
                alignAbsScale -> max(overviewData.maxIobValueFound, overviewData.maxIobThValueFound)
                alignIobScale -> max(overviewData.maxIobValueFound, overviewData.maxIobThValueFound)
                else          -> 0.0
            }
            var maxAutoIsfFactor = 1.0
            var minAutoIsfFactor = 1.0
            var commonIsfCount = 0
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.FIN_ISF.ordinal)) {
                maxAutoIsfFactor = max(maxAutoIsfFactor, overviewData.maxFinalIsfValueFound)
                //minAutoIsfFactor = min(minAutoIsfFactor, overviewData.minFinalIsfValueFound)
                commonIsfCount++
            }
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.ACC_ISF.ordinal)) {
                maxAutoIsfFactor = max(maxAutoIsfFactor, overviewData.maxAcceIsfValueFound)
                //minAutoIsfFactor = min(minAutoIsfFactor, overviewData.minAcceIsfValueFound)
                commonIsfCount++
            }
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.BG_ISF.ordinal)) {
                maxAutoIsfFactor = max(maxAutoIsfFactor, overviewData.maxBgIsfValueFound)
                //minAutoIsfFactor = min(minAutoIsfFactor, overviewData.minBgIsfValueFound)
                commonIsfCount++
            }
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.PP_ISF.ordinal)) {
                maxAutoIsfFactor = max(maxAutoIsfFactor, overviewData.maxPpIsfValueFound)
                //minAutoIsfFactor = min(minAutoIsfFactor, overviewData.minPpIsfValueFound)
                commonIsfCount++
            }
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DUR_ISF.ordinal)) {
                maxAutoIsfFactor = max(maxAutoIsfFactor, overviewData.maxDuraIsfValueFound)
                //minAutoIsfFactor = min(minAutoIsfFactor, overviewData.minDuraIsfValueFound)
                commonIsfCount++
            }
            val useCommonISFForScale = commonIsfCount>1
            //val maxYValueForScale = maxAutoIsfFactor    //max(maxAutoIsfFactor, 2.0 - minAutoIsfFactor)       // ensure Y=1 is in the center of the graph
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.ABS.ordinal)) secondGraphData.addAbsIob(useABSForScale, 1.0, maxCommonIob)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.IOB.ordinal)) secondGraphData.addIob(   useIobForScale,  1.0, maxCommonIob)
            // The basal columns hang from the top of the IOB graph while the main graph shows insulin totals (2026-11-20, per explicit request)
            if (insulinColumnsShown && overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.IOB.ordinal)) secondGraphData.addBasalsHangingFromTop()
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.COB.ordinal)) secondGraphData.addCob(useCobForScale, if (useCobForScale) 1.0 else 0.5)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.IOB_TH.ordinal)) secondGraphData.addIobTh( useIobThForScale,   if (maxCommonIob>0.0) 1.0 else 0.8, maxCommonIob)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DEV.ordinal)) secondGraphData.addDeviations(useDevForScale, 1.0)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.BGI.ordinal)) secondGraphData.addMinusBGI(useBGIForScale, if (alignDevBgiScale) 1.0 else 0.8)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.SEN.ordinal)) secondGraphData.addRatio(useRatioForScale, if (useRatioForScale) 1.0 else 0.8)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.VAR_SEN.ordinal)) secondGraphData.addVarSens(useVarSensForScale, if (useVarSensForScale) 1.0 else 0.8)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.FIN_ISF.ordinal)) secondGraphData.addFinalIsf(useFINAL_ISFForScale,  1.0, useCommonISFForScale, maxAutoIsfFactor)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.ACC_ISF.ordinal)) secondGraphData.addAcceIsf(useACCE_ISFForScale, 1.0, useCommonISFForScale,maxAutoIsfFactor)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.BG_ISF.ordinal)) secondGraphData.addBgIsf(useBG_ISFForScale, 1.0, useCommonISFForScale, maxAutoIsfFactor)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.PP_ISF.ordinal)) secondGraphData.addPpIsf(usePP_ISFForScale, 1.0, useCommonISFForScale, maxAutoIsfFactor)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DUR_ISF.ordinal)) secondGraphData.addDuraIsf(useDURA_ISFForScale, 1.0, useCommonISFForScale, maxAutoIsfFactor)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DEVSLOPE.ordinal)) secondGraphData.addDeviationSlope(useDSForScale,if (useDSForScale) 1.0 else 0.8, useRatioForScale)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.HR.ordinal)) secondGraphData.addHeartRate(useHRForScale, if (useHRForScale) 1.0 else 0.8)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.STEPS.ordinal)) secondGraphData.addSteps(useSTEPSForScale, if (useSTEPSForScale) 1.0 else 0.8)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.STEPS_LINES.ordinal)) secondGraphData.addStepsLines(useStepsLinesForScale, if (useStepsLinesForScale) 1.0 else 0.8)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.RAW_BG.ordinal)) secondGraphData.addRawBg(useRAWBGForScale)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.RAW_BG_SMOOTHED.ordinal)) secondGraphData.addRawBgSmoothed(useRAWBGForScale)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.UAM_CARB_IMPACT.ordinal)) secondGraphData.addUamCarbImpact(if (useUAMForScale) 1.0 else 0.8)
            if (overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.COMBINED_CARBS.ordinal)) secondGraphData.addCombinedCarbs(if (useCombinedCarbsForScale) 1.0 else 0.8)
            // (SMB / acce weight / pp weight / profile basal lines used to be drawn here in the bottom half; since 2026-10-04
            // they are always drawn in graph5's top band instead -- see graph5Data.addTopBandLines() below.)
            // CarePortal notes: swapped from graph2 to graph4 (g==3) — was on graph2, swapped positions
            // with the SMB stacked labels below. Same TREAT toggle source as before.
            if (g == 3 && menuChartSettings[0][OverviewMenus.CharType.TREAT.ordinal] && !simpleGraphs) secondGraphData.addNoteEvents()
            // Steps row + DR/AW/LS row above it + yellow/white line + ISF adaptation indices/SMB row
            // ("f= ac= bg= pp= du= smb=") above all three of those: graph1 (g==0), fixed near the bottom.
            if (g == 0) {
                secondGraphData.addTargetOffsetDuTGraph1Annotation()
                secondGraphData.addStepsStackedAnnotation()
                secondGraphData.addStepsExtra()
                secondGraphData.addNoisyBgDeltaAnnotation()
                secondGraphData.addIsfIndices()
            }
            // Note arrowheads: moved from graph3 to graph4 (g==3), top half — see noteArrowheadPy in
            // PointsWithLabelGraphSeries.kt. Same TREAT toggle source.
            if (g == 3 && menuChartSettings[0][OverviewMenus.CharType.TREAT.ordinal] && !simpleGraphs) secondGraphData.addNoteArrowheads()
            // SMB stacked labels: swapped from graph4 to graph2 (g==1) — was on graph4, swapped
            // positions with the CarePortal notes above.
            // Not while the insulin-total columns show: their values sit on top of them (2026-11-20, per explicit request)
            if (g == 0 && !insulinColumnsShown && !simpleGraphs) secondGraphData.addInsulinIntervalTotals()
            if (g == 1 && !simpleGraphs) secondGraphData.addSmbLabels()
            // graph3 (g==2): was the "pp= acc= du=" row (now on graph5, see graph5Data.addIsfWeightsRow()
            // above) -- replaced with the SMB-stack-total labels (was g==0/IOB-COB panel, moved here).
            if (g == 2 && !simpleGraphs) secondGraphData.addSmbStackTotalLabels()
            // Simple graphs: no time row, and their own heights (G1 SIMPLE_IOB_GRAPH_HEIGHT_DP, the others SIMPLE_SECONDARY_GRAPH_HEIGHT_DP)
            secondaryGraphs[g].gridLabelRenderer?.isHorizontalLabelsVisible = !simpleGraphs
            setGraphHeight(
                secondaryGraphs[g],
                when {
                    !simpleGraphs -> skinProvider.activeSkin().secondaryGraphHeight
                    g == 0        -> SIMPLE_IOB_GRAPH_HEIGHT_DP
                    else          -> SIMPLE_SECONDARY_GRAPH_HEIGHT_DP
                }
            )

            //if (menuChartSettings[g + 1][OverviewMenus.CharType.ABS.ordinal]) secondGraphData.addAbsIob(useABSForScale, 1.0, maxCommonIob)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.IOB.ordinal]) secondGraphData.addIob(   useIobForScale,  1.0, maxCommonIob)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.COB.ordinal]) secondGraphData.addCob(useCobForScale, if (useCobForScale) 1.0 else 0.5)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.IOB_TH.ordinal] && masterAutoIsf) secondGraphData.addIobTh( useIobThForScale,   if (maxCommonIob>0.0) 1.0 else 0.8, maxCommonIob)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.DEV.ordinal]) secondGraphData.addDeviations(useDevForScale, 1.0)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.BGI.ordinal]) secondGraphData.addMinusBGI(useBGIForScale, if (alignDevBgiScale) 1.0 else 0.8)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.SEN.ordinal]) secondGraphData.addRatio(useRatioForScale, if (useRatioForScale) 1.0 else 0.8)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.VAR_SEN.ordinal]) secondGraphData.addVarSens(useVarSensForScale, if (useVarSensForScale) 1.0 else 0.8)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.FIN_ISF.ordinal] && masterAutoIsf) secondGraphData.addFinalIsf(useFINAL_ISFForScale,  1.0, useCommonISFForScale, maxAutoIsfFactor)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.ACC_ISF.ordinal] && masterAutoIsf) secondGraphData.addAcceIsf(useACCE_ISFForScale, 1.0, useCommonISFForScale,maxAutoIsfFactor)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.BG_ISF.ordinal] && masterAutoIsf) secondGraphData.addBgIsf(useBG_ISFForScale, 1.0, useCommonISFForScale, maxAutoIsfFactor)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.PP_ISF.ordinal] && masterAutoIsf) secondGraphData.addPpIsf(usePP_ISFForScale, 1.0, useCommonISFForScale, maxAutoIsfFactor)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.DUR_ISF.ordinal] && masterAutoIsf) secondGraphData.addDuraIsf(useDURA_ISFForScale, 1.0, useCommonISFForScale, maxAutoIsfFactor)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.DEVSLOPE.ordinal] && config.isDev()) secondGraphData.addDeviationSlope(useDSForScale,if (useDSForScale) 1.0 else 0.8, useRatioForScale)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.HR.ordinal]) secondGraphData.addHeartRate(useHRForScale, if (useHRForScale) 1.0 else 0.8)
            //if (menuChartSettings[g + 1][OverviewMenus.CharType.STEPS.ordinal]) secondGraphData.addSteps(useSTEPSForScale, if (useSTEPSForScale) 1.0 else 0.8)

            // set manual x bounds to have nice steps
            secondGraphData.formatAxis(graphFromTime, graphEndTime)
            enableGraphWheelZoom(secondaryGraphs[g])
            secondGraphData.addNowLine(now)
            secondaryGraphsData[g] = secondGraphData
        }
        for (g in 0 until min(secondaryGraphs.size, menuChartSettings.size - 1)) {
            if (hideG2ThroughG4 && g in 1..3) {
                secondaryGraphs[g].visibility = View.GONE
                secondaryGraphsLabel[g].visibility = View.GONE
                continue
            }
            // 2026-10-24, per explicit request: "G2 ACCE PP SMB" - the graph number, the curves, then what the graph draws
            // besides them (the same graphs as addInsulinIntervalTotals, addSmbLabels, addSmbStackTotalLabels and the notes above)
            val extras = when (g) {
                0    -> listOf(rh.gs(R.string.graph_label_basal), rh.gs(R.string.graph_label_max_rates))
                1    -> listOf(rh.gs(R.string.graph_label_smb))
                2    -> listOf(rh.gs(R.string.graph_label_stack_totals))
                3    -> if (menuChartSettings[0][OverviewMenus.CharType.TREAT.ordinal]) listOf(rh.gs(R.string.graph_label_notes)) else emptyList()
                else -> emptyList()
            }
            val graphLabel = SpannableStringBuilder(rh.gs(R.string.graph_short_number, g + 1)).append(" ")
                .append(stepsLinesLabel(overviewMenus.enabledTypes(g + 1), rh, context))
                .append(extras.joinToString(" "))
            if (g < 4 && labelBgText != null) {
                graphLabel.append("  ")
                val valueStart = graphLabel.length
                graphLabel.append(labelBgText)
                graphLabel.setSpan(ForegroundColorSpan(labelBgColor), valueStart, graphLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (!labelBgIsActual)
                    graphLabel.setSpan(StrikethroughSpan(), valueStart, graphLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            graphLabel.append("  ")
            val timeStart = graphLabel.length
            graphLabel.append(graphCurrentTime)
            graphLabel.setSpan(RelativeSizeSpan(0.8f), timeStart, graphLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            secondaryGraphsLabel[g].text = graphLabel
            // Simple graphs: G2 onwards without their label (G1 keeps its own). A steps graph keeps its label, with the
            // S5/S15/S30/S60 names (2026-11-26, per explicit request).
            val stepsGraph = overviewMenus.isActiveCharTypeData(g + 1, OverviewMenus.CharType.STEPS.ordinal) ||
                overviewMenus.isActiveCharTypeData(g + 1, OverviewMenus.CharType.STEPS_LINES.ordinal)
            secondaryGraphsLabel[g].visibility = if (simpleGraphs && g > 0 && !stepsGraph) View.GONE else View.VISIBLE
            secondaryGraphs[g].visibility = (
                overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.ABS.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.IOB.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.COB.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.IOB_TH.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DEV.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.BGI.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.SEN.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.VAR_SEN.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DEVSLOPE.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.HR.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.STEPS.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.FIN_ISF.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.ACC_ISF.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.BG_ISF.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.PP_ISF.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.DUR_ISF.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.RAW_BG.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.RAW_BG_SMOOTHED.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.UAM_CARB_IMPACT.ordinal) ||
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.COMBINED_CARBS.ordinal) ||
                    // 2026-10-18: without this a graph with only "Steps 5/15/30/60" was hidden and only its label showed
                    overviewMenus.isActiveCharTypeData(g+1,OverviewMenus.CharType.STEPS_LINES.ordinal)
                    //menuChartSettings[g + 1][OverviewMenus.CharType.ABS.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.IOB.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.COB.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.IOB_TH.ordinal] && masterAutoIsf ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.DEV.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.BGI.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.SEN.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.VAR_SEN.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.DEVSLOPE.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.HR.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.STEPS.ordinal] ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.FIN_ISF.ordinal] && masterAutoIsf ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.ACC_ISF.ordinal] && masterAutoIsf ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.BG_ISF.ordinal] && masterAutoIsf ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.PP_ISF.ordinal] && masterAutoIsf ||
                    //menuChartSettings[g + 1][OverviewMenus.CharType.DUR_ISF.ordinal] && masterAutoIsf
                ).toVisibility()
            secondaryGraphsData.getValue(g).apply {
                applyFontScale(skinProvider.activeSkin().graphFontScale)
                performUpdate()
            }
        }
        // Restore the main-graph normalization after all shared scale mutations above. Rendering reads
        // Scale dynamically, so this final value is what keeps IA and ComboCarbs aligned on graph 0.
        mainActivityScaleMultiplier?.let { overviewData.actScale.multiplier = it }
        mainCombinedCarbsScaleMultiplier?.let { overviewData.combinedCarbsScale.multiplier = it }
        mainBasalScaleMultiplier?.let { overviewData.basalScale.multiplier = it }
    }

    private fun updateCalcProgress() {
        _binding ?: return
        binding.progressBar.visibility = (overviewData.calcProgressPct != 100).toVisibility()
        binding.progressBar.progress = overviewData.calcProgressPct
    }

    private fun updateSensitivity() {
        _binding ?: return
        val lastAutosensData = iobCobCalculator.ads.getLastAutosensData("Overview", aapsLogger, dateUtil)
        val lastAutosensRatio = lastAutosensData?.let { it.autosensResult.ratio * 100 }
        if (config.AAPSCLIENT && preferences.get(BooleanNonKey.AutosensUsedOnMainPhone) ||
            !config.AAPSCLIENT && constraintChecker.isAutosensModeEnabled().value()
        ) {
            binding.infoLayout.sensitivityIcon.setImageResource(
                lastAutosensRatio?.let {
                    when {
                        it > 100.0 -> app.aaps.core.objects.R.drawable.ic_as_above
                        it < 100.0 -> app.aaps.core.objects.R.drawable.ic_as_below
                        else       -> app.aaps.core.objects.R.drawable.ic_swap_vert_black_48dp_green
                    }
                }
                    ?: app.aaps.core.objects.R.drawable.ic_swap_vert_black_48dp_green
            )
        } else {
            binding.infoLayout.sensitivityIcon.setImageResource(
                lastAutosensRatio?.let {
                    when {
                        it > 100.0 -> app.aaps.core.objects.R.drawable.ic_x_as_above
                        it < 100.0 -> app.aaps.core.objects.R.drawable.ic_x_as_below
                        else       -> app.aaps.core.objects.R.drawable.ic_x_swap_vert
                    }
                }
                    ?: app.aaps.core.objects.R.drawable.ic_x_swap_vert
            )
        }

        // Show variable sensitivity
        val profile = profileFunction.getProfile()
        val request = loop.lastRun?.request
        val isfMgdl = profile?.getProfileIsfMgdl()
        val isfForCarbs = profile?.getIsfMgdlForCarbs(dateUtil.now(), "Overview", config, processedDeviceStatusData)
        val variableSens =
            if (config.APS) request?.variableSens ?: 0.0
            else if (config.AAPSCLIENT) processedDeviceStatusData.getAPSResult()?.variableSens ?: 0.0
            else 0.0
        val ratioUsed = request?.autosensResult?.ratio ?: 1.0

        if (variableSens != isfMgdl && variableSens != 0.0 && isfMgdl != null) {
            val okDialogText: ArrayList<String> = ArrayList()
            val overViewText: ArrayList<String> = ArrayList()
            val autoSensHiddenRange = 0.0             //Hide Autosens value if equals 100%
            val autoSensMax = 100.0 + (preferences.get(DoubleKey.AutosensMax) - 1.0) * autoSensHiddenRange * 100.0
            val autoSensMin = 100.0 + (preferences.get(DoubleKey.AutosensMin) - 1.0) * autoSensHiddenRange * 100.0
            lastAutosensRatio?.let {
                if (it < autoSensMin || it > autoSensMax)
                    overViewText.add(rh.gs(app.aaps.core.ui.R.string.autosens_short, it))
                okDialogText.add(rh.gs(app.aaps.core.ui.R.string.autosens_long, it))
            }
            if (activePlugin.activeAPS.algorithm.name == "AUTO_ISF") {
                val aiRatio = 100.0  * profileUtil.fromMgdlToUnits(isfMgdl, profileFunction.getUnits()) / profileUtil.fromMgdlToUnits(variableSens, profileFunction.getUnits())
                overViewText.add(
                    String.format(
                        Locale.getDefault(), rh.gs(app.aaps.core.ui.R.string.autoisf_short), aiRatio
                    )
                )
                okDialogText.add(rh.gs(app.aaps.core.ui.R.string.autoisf_long, aiRatio))
            } else {
                overViewText.add(
                    String.format(
                        Locale.getDefault(), "%1$.1f→%2$.1f",
                        profileUtil.fromMgdlToUnits(isfMgdl, profileFunction.getUnits()),
                        profileUtil.fromMgdlToUnits(variableSens, profileFunction.getUnits())
                    )
                )
            }
            binding.infoLayout.sensitivity.text = overViewText.joinToString("\n")
            binding.infoLayout.sensitivity.visibility = View.VISIBLE
            binding.infoLayout.variableSensitivity.visibility = View.GONE
            if (ratioUsed != 1.0 && ratioUsed != lastAutosensData?.autosensResult?.ratio)
                okDialogText.add(rh.gs(app.aaps.core.ui.R.string.algorithm_long, ratioUsed * 100))
            okDialogText.add(rh.gs(app.aaps.core.ui.R.string.isf_for_carbs, profileUtil.fromMgdlToUnits(isfForCarbs ?: 0.0, profileFunction.getUnits())))
            if (config.APS) {
                val aps = activePlugin.activeAPS
                aps.getSensitivityOverviewString()?.let {
                    okDialogText.add(it)
                }
            }
            isfDialogTextCached = okDialogText.joinToString("\n")

        } else {
            binding.infoLayout.sensitivity.text =
                lastAutosensData?.let {
                    rh.gs(app.aaps.core.ui.R.string.autosens_short, it.autosensResult.ratio * 100)
                } ?: ""
            binding.infoLayout.variableSensitivity.visibility = View.GONE
            binding.infoLayout.sensitivity.visibility = View.VISIBLE
        }
        // Tap/long-press (sensitivity details) and double-tap (List 3) share one detector, created once.
        binding.infoLayout.asLayout.setOnTouchListener { _, event ->
            isfGestureDetector.onTouchEvent(event)
            true
        }
    }

    private fun updatePumpStatus() {
        _binding ?: return
        val status = overviewData.pumpStatus
        binding.pumpStatus.text = status
        binding.pumpStatusLayout.visibility = (status != "").toVisibility()
    }

    private fun updateNotification() {
        _binding ?: return
        binding.notifications.let { notificationStore.updateNotifications(it) }
    }

    fun popupBolusDialogIfRunning(onClick: Boolean) {
        // Check if bolus is in progress and show dialog if needed
        // Only show for manual bolus (not SMB) with progress > 0
        if (commandQueue.bolusInQueue()) {

            // Show bolus progress dialog automatically only for manual bolus with progress
            if (!BolusProgressData.bolusEnded && (!BolusProgressData.isSMB || onClick)) {
                activity?.let { activity ->
                    protectionCheck.queryProtection(activity, ProtectionCheck.Protection.BOLUS, UIRunnable {
                        if (isAdded)
                            uiInteraction.runBolusProgressDialog(childFragmentManager)
                    })
                }
            }
        }
    }
}
