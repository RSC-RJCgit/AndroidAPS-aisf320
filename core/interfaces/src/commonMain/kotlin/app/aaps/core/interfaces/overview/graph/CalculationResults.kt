package app.aaps.core.interfaces.overview.graph

import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.data.model.TrendArrow

/**
 * Domain models for calculated graph data.
 * These are view-agnostic - no GraphView or Vico dependencies.
 * Populated by workers, consumed by ViewModels/UI.
 */

/**
 * BG range classification for coloring
 */
enum class BgRange {

    HIGH,      // Above high mark
    IN_RANGE,  // Within target range
    LOW        // Below low mark
}

/**
 * BG data point type for different rendering styles and colors
 */
enum class BgType {

    REGULAR,         // Regular CGM reading (outlined circle, white)
    BUCKETED,        // 5-min bucketed average (filled circle, colored by range)
    IOB_PREDICTION,  // IOB-based prediction (filled concentric circles, blue)
    COB_PREDICTION,  // COB-based prediction (filled concentric circles, orange)
    A_COB_PREDICTION,// Absorbed COB prediction (filled concentric circles, lighter orange)
    UAM_PREDICTION,  // Unannounced meals prediction (filled concentric circles, yellow)
    ZT_PREDICTION    // Zero-temp prediction (filled concentric circles, cyan)
}

/**
 * Time range for graph display
 */
data class TimeRange(
    val fromTime: Long,
    val toTime: Long,
    val endTime: Long // includes predictions
)

/**
 * Individual BG data point
 */
data class BgDataPoint(
    val timestamp: Long,
    val value: Double,             // Already converted to user's units (mg/dL or mmol/L)
    val range: BgRange,            // Range classification (high/in-range/low)
    val type: BgType,              // Type determines rendering style and color
    val filledGap: Boolean = false, // For bucketed data - if true, an estimate between readings, drawn as a ring
    val dominantIsf: DominantIsf = DominantIsf.NONE, // colour of the dot when an AutoISF factor moved the ISF
    /** Libre raw glucose in the user's units. 0 means this point has none. */
    val rawValue: Double = 0.0,
    /** UKF-smoothed raw glucose in the user's units. 0 means this point has none. */
    val ukfValue: Double = 0.0,
    val utcOffset: Long? = null,   // Stored offset in milliseconds; null for synthetic points.
)

// ============================================================================
// BG Info Display Data (Overview info section)
// ============================================================================

/**
 * Current BG info for the overview info section display.
 * Contains the latest BG value and related status for UI display.
 * Color mapping (BgRange -> theme color) happens in UI layer.
 */
data class BgInfoData(
    val bgValue: Double,           // Value in user's units (mg/dL or mmol/L)
    val bgText: String,            // Formatted BG string (e.g., "120" or "6.7")
    val bgRange: BgRange,          // HIGH/IN_RANGE/LOW - for color mapping in UI
    val isOutdated: Boolean,       // True if timestamp > 9 min ago (for strikethrough)
    val timestamp: Long,           // BG timestamp (for timeAgo calculation)
    val trendArrow: TrendArrow?,   // Trend direction arrow
    val trendDescription: String,  // Accessibility description of trend
    val delta: Double?,            // Delta in user units (signed)
    val deltaText: String?,        // Formatted delta string (e.g., "+5" or "-0.3")
    val shortAvgDelta: Double?,    // Short average delta in user units
    val shortAvgDeltaText: String?,// Formatted short avg delta
    val longAvgDelta: Double?,     // Long average delta in user units
    val longAvgDeltaText: String?, // Formatted long avg delta
)

/**
 * Generic data point for line graphs (IOB, COB, Activity, BGI, Ratio, etc.)
 */
data class GraphDataPoint(
    val timestamp: Long,
    val value: Double
)

/**
 * Deviation type for color classification in deviation bars
 */
enum class DeviationType {

    POSITIVE,    // Green - above expected (pastSensitivity = "+")
    NEGATIVE,    // Red - below expected (pastSensitivity = "-")
    EQUAL,       // Black/gray - as expected (pastSensitivity = "=")
    UAM,         // UAM color (type = "uam")
    CSF          // Gray - carb absorption (type = "csf" or pastSensitivity = "C")
}

/**
 * Deviation bar data point with color classification
 */
data class DeviationDataPoint(
    val timestamp: Long,
    val value: Double,
    val deviationType: DeviationType
)

/**
 * COB failover marker point (when min absorption rate is used)
 */
data class CobFailOverPoint(
    val timestamp: Long,
    val cobValue: Double
)

// ============================================================================
// Graph-level data classes (one per secondary graph)
// ============================================================================

/**
 * IOB graph data: regular IOB line + prediction points
 */
data class IobGraphData(
    val iob: List<GraphDataPoint>,
    val predictions: List<GraphDataPoint>,
    /** Insulin units in each minute of the loaded window. The graph turns the visible part into 12 labels. */
    val insulinByMinute: List<GraphDataPoint> = emptyList(),
)

/**
 * Absolute IOB graph data: absolute IOB line only
 */
data class AbsIobGraphData(
    val absIob: List<GraphDataPoint>
)

/**
 * COB graph data: COB line + failover marker points
 */
data class CobGraphData(
    val cob: List<GraphDataPoint>,
    val failOverPoints: List<CobFailOverPoint>
)

/**
 * Activity graph data: historical activity + prediction line
 */
data class ActivityGraphData(
    val activity: List<GraphDataPoint>,
    val activityPrediction: List<GraphDataPoint>,
    val maxActivity: Double = 0.0,
    val carbModel: List<GraphDataPoint> = emptyList(),
    val maxCarbModel: Double = 0.0,
)

/**
 * BGI (Blood Glucose Impact) graph data: historical + prediction line
 */
data class BgiGraphData(
    val bgi: List<GraphDataPoint>,
    val bgiPrediction: List<GraphDataPoint>
)

/**
 * Deviations graph data: deviation bars with color types
 */
data class DeviationsGraphData(
    val deviations: List<DeviationDataPoint>
)

/**
 * Autosens ratio graph data: ratio percentage line
 */
data class RatioGraphData(
    val ratio: List<GraphDataPoint>
)

/**
 * Deviation slope graph data: max and min slope lines
 */
data class DevSlopeGraphData(
    val dsMax: List<GraphDataPoint>,
    val dsMin: List<GraphDataPoint>
)

/**
 * Variable sensitivity graph data: sensitivity line from APS results
 */
data class VarSensGraphData(
    val varSens: List<GraphDataPoint>
)

/**
 * The five AutoISF factor lines. Each value is the factor itself (1.0 means no change).
 */
data class AutoIsfGraphData(
    val acce: List<GraphDataPoint> = emptyList(),
    val bg: List<GraphDataPoint> = emptyList(),
    val pp: List<GraphDataPoint> = emptyList(),
    val dura: List<GraphDataPoint> = emptyList(),
    val finalIsf: List<GraphDataPoint> = emptyList(),
    /** Effective IOB threshold in units. Points of 0 are left out. */
    val iobTh: List<GraphDataPoint> = emptyList(),
    /** SMB delivery ratio for this loop. Scale on the graph is 0 to 1. */
    val smbDelivery: List<GraphDataPoint> = emptyList(),
    /** Acceleration ISF weight setting in force for this loop. Stored as 0 to 1, drawn as 0 to 100%. */
    val acceWeight: List<GraphDataPoint> = emptyList(),
    /** Post-meal ISF weight setting in force for this loop. Scale on the graph is 0 to 0.20. */
    val ppWeight: List<GraphDataPoint> = emptyList(),
    /** The loop's insulinReq in U, one point per loop result (2026-12-12). Graph 5 draws it on a fixed 0 to 1 U lane. */
    val insulinReq: List<GraphDataPoint> = emptyList(),
    /** The loop's own IOB at each loop row, in U (on a client: the loop phone's, from its results); see the long-press panel. */
    val loopIob: List<GraphDataPoint> = emptyList(),
    /** The running profile and tier at each loop row ("Standard 2 · tAS"), blank rows left out; see the long-press panel (2026-12-06). */
    val profileTiers: List<Pair<Long, String>> = emptyList(),
    /**
     * HP1 at every loop row, in the user's glucose units, for the glucose graph (2026-12-20, per explicit request).
     *
     * This is the hypo prediction the FPU and HP1-override gates read, the one built with the raw (Libre) 5 minute change:
     * `(BG - IOB) + 0.25 * short delta + 0.25 * raw 5 minute change + COB / 12`. It is the same helper the AutoISF history's
     * own "HP" column uses, so the graph and that column cannot drift apart. Rows whose raw change cannot be worked out are
     * left out rather than guessed. Note [hypoPrediction] below is HP2, built with the UKF change instead.
     */
    val hp1: List<GraphDataPoint> = emptyList(),
    /** Latest hypo prediction in mmol, or null when the UKF 5 minute change is missing. */
    val hypoPrediction: Double? = null,
    /** Time of the loop row [hypoPrediction] came from (2026-11-24), so a late one can be shown with its age. */
    val hypoPredictionAt: Long? = null,
    /** Target, boost, and IOB threshold line for the main graph. Null before the first loop row. */
    val statusTarget: String? = null,
    /** ISF factor line for the main graph. Null before the first loop row. */
    val statusIsf: String? = null,
    /** Delivery ratio and the ISF weights. Null before the first loop row. */
    val statusRatio: String? = null,
    /** Step counts. Null before the first loop row. */
    val statusSteps: String? = null,
    /** Current loop glucose changes, formatted in the user's glucose units. */
    val statusShortDelta: String? = null,
    val statusLongDelta: String? = null,
    val statusAcceleration: String? = null,
    /** Raw sensor change in mg/dL used only to limit the delta shown in the glucose circle. */
    val statusRawDelta5Mgdl: Double? = null,
    /** The UKF five-minute change in the user's units for the delta list. */
    val statusUkfDelta5Text: String? = null,
    /** The UKF 15 minute change written out, for the delta list. */
    val statusUkfDelta15Text: String? = null,
    /**
     * The AutoISF rows of every loop in the window, for the inspect pill (2027-01-02, per explicit request).
     *
     * The four status lines above describe the newest loop only, so in the pill they stood still while the held reading
     * moved. These follow the reading instead, and they carry no value that is the same at every time. So the target line
     * is left out: its offset comes from the newest loop result, and its boost and threshold are the settings in force
     * now, none of which is kept per row. Only TG, the loop target of the row itself, is kept, on the ratio line.
     */
    val pillStatus: List<PillStatusRow> = emptyList(),
) {

    fun pointsFor(type: SeriesType): List<GraphDataPoint> = when (type) {
        SeriesType.ACCE_ISF  -> acce
        SeriesType.BG_ISF    -> bg
        SeriesType.PP_ISF    -> pp
        SeriesType.DURA_ISF  -> dura
        SeriesType.FINAL_ISF -> finalIsf
        SeriesType.IOB_TH    -> iobTh
        else                 -> emptyList()
    }
}

/** The AutoISF lines of one loop row, for the inspect pill. Each is blank when that row has nothing to say. */
data class PillStatusRow(
    val timestamp: Long,
    /** The ISF factors: f, ac, bg, pp, du and the SMB ratio. */
    val isf: String,
    /** MJ state and the hypo prediction. The step counts are left out: the pill draws st5 to st60 as its own tiles. */
    val steps: String,
    /**
     * TG, then the delivery ratio, the acceleration weight, the Libre slope, acceleration and the IOB change over 5
     * minutes. TG is the loop target of that row in the user's units: the target the loop ran on at that time, which a
     * temp target moves, not the SMB offset band that the targetOffset of the status lines names.
     */
    val ratio: String
)

/**
 * Heart rate graph data: BPM readings from smartwatch or similar device, as stretches of a line.
 * A new stretch starts where the device sent nothing for a while, so the line is not drawn across
 * that time. A point is the start of a reading; the last point of a stretch is the end of its last reading.
 */
data class HeartRateGraphData(
    val segments: List<List<GraphDataPoint>>
)

/**
 * Steps count graph data: 5-minute step counts from smartwatch or similar device, plus the 15, 30 and 60 minute counts
 * (2026-10-18) drawn as more lines in the same graph.
 */
data class StepsGraphData(
    val steps: List<GraphDataPoint>,
    val steps15: List<GraphDataPoint> = emptyList(),
    val steps30: List<GraphDataPoint> = emptyList(),
    val steps60: List<GraphDataPoint> = emptyList()
)

/**
 * Basal graph data for BG graph overlay (dual Y-axis).
 * Profile basal: dashed step line (scheduled profile rate).
 * Actual basal: solid step line with area fill (profile rate when no temp, temp absolute when temp active).
 * maxBasal used for Y-axis scaling: maxY = maxBasal * 4.0 so basal occupies ~25% of chart height.
 */
data class BasalGraphData(
    val profileBasal: List<GraphDataPoint>,
    val actualBasal: List<GraphDataPoint>,
    val maxBasal: Double,
    val acceTemp: List<GraphDataPoint> = emptyList(),
    val bgTemp: List<GraphDataPoint> = emptyList(),
    val ppTemp: List<GraphDataPoint> = emptyList(),
    val duraTemp: List<GraphDataPoint> = emptyList(),
    /** The rate drawn at full column height: the max basal setting (U/h), 0 when unknown (2026-11-19) */
    val scaleTop: Double = 0.0
)

/**
 * Target line data for BG graph overlay.
 * Step-function showing target midpoint: TT midpoint when active, profile target midpoint otherwise.
 * Rendered as a step line on the BG (start) Y-axis.
 */
data class TargetLineData(
    val targets: List<GraphDataPoint>  // step-function transition points (timestamp, value in user units)
)

// ============================================================================
// Treatment / Therapy Graph Data (main graph overlays)
// ============================================================================

/**
 * Bolus type for rendering (different shapes/colors)
 */
enum class BolusType {

    NORMAL,   // Regular bolus (triangle shape)
    SMB       // Super micro bolus (small diamond)
}

/**
 * Individual bolus data point for the main graph
 */
data class BolusGraphPoint(
    val timestamp: Long,
    val amount: Double,        // Insulin amount in units
    val bolusType: BolusType,  // NORMAL or SMB
    val isValid: Boolean,
    val label: String,         // Pre-formatted amount with unit (e.g. "0.30 U")
    val number: String = "",   // The same amount without the unit (e.g. "0.30"), for the number on the BG graph (2026-10-23)
    val stepCut: Double = 0.0, // SMB only: insulin step counts took off it, from the loop's "StepCut=" (2026-10-29), for the red arrow
    /** SMB only: the fast-rise SMB factor times ten ("7" for 0.7), drawn under the arrow, or "" (2026-12-24). v3 calls it fastRiseLabel. */
    val fastRise: String = "",
    /** A protein/fat (FPU) dose, given or 0 U, from its note: drawn yellow, every other bolus in the insulin colour (2026-11-18) */
    val isFpu: Boolean = false
)

/**
 * Individual carbs data point for the main graph
 */
data class CarbsGraphPoint(
    val timestamp: Long,
    val amount: Double,        // Carbs amount in grams
    val isValid: Boolean,
    val label: String          // Pre-formatted carbs string (e.g., "45 g")
)

/**
 * Extended bolus data point for the main graph
 */
data class ExtendedBolusGraphPoint(
    val timestamp: Long,
    val amount: Double,        // Total insulin amount
    val rate: Double,          // Rate per hour
    val duration: Long,        // Duration in ms
    val label: String          // Pre-formatted string (e.g., "1.5U/h 2.0U")
)

/**
 * Therapy event type for rendering (different shapes/colors)
 */
enum class TherapyEventType {

    MBG,                   // Manual blood glucose
    FINGER_STICK,          // Finger stick BG check
    ANNOUNCEMENT,          // Announcement
    SETTINGS_EXPORT,       // Settings export
    EXERCISE,              // Exercise
    GENERAL,               // General event (no duration)
    GENERAL_WITH_DURATION  // General event with duration
}

/**
 * Therapy event data point for the main graph
 */
data class TherapyEventGraphPoint(
    val timestamp: Long,
    val eventType: TherapyEventType,
    val label: String,            // Note or translated type name
    val duration: Long,           // Duration in ms (0 if no duration)
    /**
     * Measured glucose in the user's units, for the events that carry one (MBG, finger stick).
     * Null for every other event. Events with a value are drawn inside the BG graph at that
     * value, not on the treatment belt.
     */
    val glucoseUserUnits: Double? = null,
    /** Set for a pod (site) or sensor change, which the BG graph marks with a line (2026-11-01, per explicit request) */
    val deviceChange: DeviceChange? = null
)

/** The device changes the BG graph marks with a line and a short label (2026-11-01, per explicit request). */
enum class DeviceChange(val label: String) {

    POD("POD"),
    SENSOR("SEN")
}

/**
 * Calibration pair for the BG graph: the finger value is drawn at its own glucose value, so the
 * reader can compare it with the sensor curve at that time.
 */
data class CalibrationGraphPoint(
    val timestamp: Long,
    val fingerstickUserUnits: Double,  // Finger value in the user's units
    val isValid: Boolean,
    val label: String                  // Pre-formatted value with units (e.g. "6.7 mmol/L")
)

/**
 * Effective profile switch data point for the main graph
 */
data class EpsGraphPoint(
    val timestamp: Long,
    val originalPercentage: Int,   // Profile percentage (100 = normal)
    val originalTimeshift: Long,   // Timeshift in ms
    val profileName: String,       // originalCustomizedName for tap display
    val label: String              // Short label (e.g., "110%" or "110%,-2h")
)

/**
 * Container for all treatment graph data (overlaid on main BG graph).
 * Populated reactively by OverviewDataCacheImpl observing DB changes.
 */
data class TreatmentGraphData(
    val boluses: List<BolusGraphPoint>,
    val carbs: List<CarbsGraphPoint>,
    val extendedBoluses: List<ExtendedBolusGraphPoint>,
    val therapyEvents: List<TherapyEventGraphPoint>,
    val calibrations: List<CalibrationGraphPoint>,
    /** Times of carb split and delayed bolus checks that gave nothing, each a small dot at the top of the BG graph (2026-11-18) */
    val doseCheckTimes: List<Long> = emptyList(),
    /** Loops whose SMB step counts cut to 0 ("StepCutOnly=", 2026-11-24): time and insulin cut, a red steps arrow alone */
    val stepCutOnly: List<Pair<Long, Double>> = emptyList()
)

// ============================================================================
// Overview Display State (TempTarget, Profile chips)
// ============================================================================

/**
 * Temp target chip state classification
 */
enum class TempTargetState {

    /** No temp target, showing profile default */
    NONE,

    /** Temp target is active */
    ACTIVE,

    /** No temp target, but APS adjusted the target */
    ADJUSTED
}

/**
 * Temp target display data for overview chips.
 * Stores raw data - ViewModel computes display text with remaining time.
 */
data class TempTargetDisplayData(
    val targetRangeText: String,         // Formatted target range only (e.g., "100-120")
    val state: TempTargetState,          // NONE/ACTIVE/ADJUSTED for UI styling
    val timestamp: Long,                 // When TT started (for progress calculation)
    val duration: Long,                  // TT duration in ms (0 if not active)
    val reason: TT.Reason? = null        // TT reason for icon coloring (null if no TT)
)

/**
 * Profile display data for overview chips.
 * Stores raw data - ViewModel computes display text with remaining time.
 */
data class ProfileDisplayData(
    val profileName: String,             // Profile name only (no remaining time)
    val isLoaded: Boolean,               // True if profile is loaded
    val isModified: Boolean,             // True if percentage/timeshift/duration modified
    val percentage: Int = 100,           // Profile percentage (100 = no change)
    val timestamp: Long,                 // When profile switch started (for progress)
    val duration: Long                   // Profile switch duration in ms (0 if permanent)
)

/**
 * Running mode display data for overview chips.
 * Stores raw data - ViewModel computes display text with remaining time.
 */
data class RunningModeDisplayData(
    val mode: RM.Mode,                   // Current running mode
    val timestamp: Long,                 // When mode started (for progress calculation)
    val duration: Long,                  // Mode duration in ms (0 if permanent)
    val recordId: Long = 0               // DB record ID (for scene override detection)
)

/**
 * Running temp-basal chip state classification.
 */
enum class TbrState {

    /** No TBR running, or running TBR matches profile basal */
    NONE,

    /** TBR rate above profile basal */
    HIGH,

    /** TBR rate below profile basal */
    LOW
}

/**
 * Temp basal display data for overview chips.
 * Stores raw data; ViewModel derives expiry on ticks.
 * `timestamp`/`duration` describe the active TBR row (if any) so the ViewModel can
 * detect `timestamp + duration` expiry the same way it does for TT/Profile/RM.
 */
data class TbrDisplayData(
    val state: TbrState,
    val timestamp: Long,                 // When TBR started (0 if none)
    val duration: Long,                  // TBR duration in ms (0 if none)
    /** The running rate as a share of the profile basal, in %, or null with no TBR or a profile basal of 0 */
    val percent: Int? = null,
    // Fork: the rate being delivered now, U/h (the temp rate while one runs, else the profile basal). Null = unknown.
    val rate: Double? = null,
    // Fork: when [rate] was worked out, so the chip can follow the profile basal into its next block.
    val computedAt: Long = 0L
)

// ============================================================================
// Treatment Belt Graph Data (running mode segments for belt graph overlay)
// ============================================================================

/**
 * A single running mode time segment for the treatment belt graph.
 */
data class RunningModeSegment(
    val mode: RM.Mode,
    val startTime: Long,
    val endTime: Long
)

/**
 * Running mode graph data: time-ordered segments for belt background coloring.
 * Each segment represents a contiguous period where the loop was in a specific mode.
 * CLOSED_LOOP and RESUME segments are transparent (no colored rectangle drawn).
 */
data class RunningModeGraphData(
    val segments: List<RunningModeSegment>
)

/**
 * AutoISF fork: the BG parabola on the BG graph, in the units of the graph. [fit] is the part AutoISF
 * fitted to the readings, [extrapolation] goes on from the newest reading. Both empty when there is none.
 */
data class BgParabolaGraphData(
    val fit: List<GraphDataPoint>,
    val extrapolation: List<GraphDataPoint>
)
