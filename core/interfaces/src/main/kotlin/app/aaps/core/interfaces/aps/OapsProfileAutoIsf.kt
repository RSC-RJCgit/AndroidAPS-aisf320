package app.aaps.core.interfaces.aps

import kotlinx.serialization.Serializable
import kotlinx.serialization.InternalSerializationApi

@OptIn(InternalSerializationApi::class)
@Serializable
data class OapsProfileAutoIsf(
    var dia: Double, // AMA only
    var min_5m_carbimpact: Double, // AMA only
    var max_iob: Double,
    var max_daily_basal: Double,
    var max_basal: Double,
    var min_bg: Double,
    var max_bg: Double,
    var target_bg: Double,
    var carb_ratio: Double,
    var sens: Double,
    var autosens_adjust_targets: Boolean, // AMA only
    var max_daily_safety_multiplier: Double,
    var current_basal_safety_multiplier: Double,
    var high_temptarget_raises_sensitivity: Boolean,
    var low_temptarget_lowers_sensitivity: Boolean,
    var sensitivity_raises_target: Boolean,
    var resistance_lowers_target: Boolean,
    var adv_target_adjustments: Boolean,
    var exercise_mode: Boolean,
    var half_basal_exercise_target: Double = 160.0,
    // Activity monitor
    val activity_detection: Boolean? = false,
    val recent_steps_5_minutes: Int? = 0,
    val recent_steps_10_minutes: Int? = 0,
    val recent_steps_15_minutes: Int? = 0,
    val recent_steps_30_minutes: Int? = 0,
    val recent_steps_60_minutes: Int? = 0,
    val phone_moved: Boolean? = false,
    val time_since_start: Long? = 0,
    val now: Int? = 0,
    // Activity Monitor end
    var maxCOB: Int,
    var skip_neutral_temps: Boolean,
    var remainingCarbsCap: Int,
    var enableUAM: Boolean,
    var A52_risk_enable: Boolean,
    var SMBInterval: Int,
    var enableSMB_with_COB: Boolean,
    var enableSMB_with_temptarget: Boolean,
    var allowSMB_with_high_temptarget: Boolean,
    var enableSMB_always: Boolean,
    var enableSMB_after_carbs: Boolean,
    var maxSMBBasalMinutes: Int,
    var maxUAMSMBBasalMinutes: Int,
    var bolus_increment: Double,
    var carbsReqThreshold: Int,
    var current_basal: Double,
    var temptargetSet: Boolean,
    var autosens_max: Double,
    var out_units: String,
    var lgsThreshold: Int?,
    //AutoISF only
    var variable_sens: Double,
    var autoISF_version: String,
    var enable_autoISF: Boolean,
    var autoISF_max: Double,
    var autoISF_min: Double,
    var bgAccel_ISF_weight: Double,
    var bgBrake_ISF_weight: Double,
    var pp_ISF_weight: Double,
    var lower_ISFrange_weight: Double,
    var higher_ISFrange_weight: Double,
    var dura_ISF_weight: Double,
    var smb_delivery_ratio: Double,
    var smb_delivery_ratio_min: Double,
    var smb_delivery_ratio_max: Double,
    var smb_delivery_ratio_bg_range: Double,
    var smb_max_range_extension: Double,
    var enableSMB_EvenOn_OddOff_always: Boolean,
    var iob_threshold_percent: Int,
    var profile_percentage: Int,
    /**
     * The target of the profile itself, in mg/dL, with no temp target applied (2026-12-30, per explicit request).
     *
     * [min_bg] holds the target in force, so a temp target replaces it. The SMB offset band is built on the profile's
     * own target instead, which this keeps reachable. It used to be a table of hard-coded hours that copied the
     * profile's schedule and then went out of step with it.
     */
    /**
     * The profile's own target, before any temp target or offset.
     *
     * The default is only for rows stored before this field existed (added 2026-12-30). The class is @Serializable and
     * APSResultExtension decodes a stored profile with strict Json, so without a default every APS result written before
     * that date fails to load with MissingFieldException, and the app cannot finish starting. Every caller passes this
     * value, so the default is never used by new code.
     */
    var profile_target_bg: Double = 0.0,
    var hypo_prediction_2: Double? = null,
    // Tier 3 "UAM Boost" (DetermineBasalAutoISF.kt), ported from Boost-in-AAPS_3.4's OapsProfileBoost
    // field names as closely as sensible (boostActive/boost_max/boostMaxIOBPercent/boost_scale/
    // Boost_InsulinReq) -- boost_max here corresponds to that project's boost_bolus (renamed to avoid
    // implying "bolus" when this codebase's own SMB terminology is used everywhere else). All
    // default-valued so this stays backward compatible with the single existing constructor call site
    // if it's ever not updated in some future edit.
    var boostActive: Boolean = false,
    var boost_max: Double = 2.5,
    var boostMaxIOBPercent: Double = 10.0,
    var boost_scale: Double = 1.0,
    var Boost_InsulinReq: Double = 50.0
)
