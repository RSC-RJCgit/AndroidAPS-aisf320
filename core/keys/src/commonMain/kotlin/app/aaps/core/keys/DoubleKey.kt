package app.aaps.core.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.DoublePreferenceKey
import app.aaps.core.keys.interfaces.ElementVisibility
import app.aaps.core.keys.interfaces.SyncChannel
import app.aaps.core.keys.interfaces.SyncDirection
import app.aaps.core.keys.interfaces.SyncSpec
import app.aaps.core.keys.interfaces.TextRef

enum class DoubleKey(
    override val key: String,
    override val defaultValue: Double,
    override val min: Double,
    override val max: Double,
    override val title: TextRef,
    override val summary: TextRef? = null,
    override val preferenceType: PreferenceType = PreferenceType.TEXT_FIELD,
    override val defaultedBySM: Boolean = false,
    override val calculatedBySM: Boolean = false,
    override val dependency: BooleanPreferenceKey? = null,
    override val hideParentScreenIfHidden: Boolean = false,
    override val unitType: UnitType = UnitType.NONE,
    override val sync: SyncSpec? = null,
    override val visibility: ElementVisibility = ElementVisibility.ALWAYS
) : DoublePreferenceKey {

    OverviewInsulinButtonIncrement1(
        key = "insulin_button_increment_1",
        defaultValue = 0.5,
        min = -5.0,
        max = 5.0,
        title = KeysStrings.pref_title_insulin_button_increment_1,
        summary = KeysStrings.insulin_increment_button_message,
        defaultedBySM = true,
        dependency = BooleanKey.OverviewShowInsulinButton,
        unitType = UnitType.INSULIN,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    OverviewInsulinButtonIncrement2(
        key = "insulin_button_increment_2",
        defaultValue = 1.0,
        min = -5.0,
        max = 5.0,
        title = KeysStrings.pref_title_insulin_button_increment_2,
        summary = KeysStrings.insulin_increment_button_message,
        defaultedBySM = true,
        dependency = BooleanKey.OverviewShowInsulinButton,
        unitType = UnitType.INSULIN,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    OverviewInsulinButtonIncrement3(
        key = "insulin_button_increment_3",
        defaultValue = 2.0,
        min = -5.0,
        max = 5.0,
        title = KeysStrings.pref_title_insulin_button_increment_3,
        summary = KeysStrings.insulin_increment_button_message,
        defaultedBySM = true,
        dependency = BooleanKey.OverviewShowInsulinButton,
        unitType = UnitType.INSULIN,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // Hidden where the pump cannot be primed from AAPS (patch pumps): the Fill dialog has no prime there.
    ActionsFillButton1(
        key = "fill_button1", defaultValue = 0.3, min = 0.05, max = 20.0, title = KeysStrings.pref_title_fill_button_1, defaultedBySM = true, hideParentScreenIfHidden = true,
        unitType = UnitType.INSULIN, visibility = ElementVisibility.REFILLING_CAPABLE
    ),
    ActionsFillButton2(
        key = "fill_button2", defaultValue = 0.0, min = 0.0, max = 20.0, title = KeysStrings.pref_title_fill_button_2, defaultedBySM = true,
        unitType = UnitType.INSULIN, visibility = ElementVisibility.REFILLING_CAPABLE
    ),
    ActionsFillButton3(
        key = "fill_button3", defaultValue = 0.0, min = 0.0, max = 20.0, title = KeysStrings.pref_title_fill_button_3, defaultedBySM = true,
        unitType = UnitType.INSULIN, visibility = ElementVisibility.REFILLING_CAPABLE
    ),
    SafetyMaxBolus(
        key = "treatmentssafety_maxbolus",
        defaultValue = 3.0,
        min = 0.1,
        max = 60.0,
        title = KeysStrings.pref_title_max_bolus,
        summary = KeysStrings.treatmentssafety_maxbolus_summary,
        unitType = UnitType.INSULIN,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsMaxBasal(
        key = "openapsma_max_basal",
        defaultValue = 1.0,
        min = 0.1,
        max = 25.0,
        title = KeysStrings.pref_title_max_basal,
        summary = KeysStrings.openapsma_max_basal_summary,
        defaultedBySM = true,
        calculatedBySM = true,
        unitType = UnitType.INSULIN_RATE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsSmbMaxIob(
        key = "openapsmb_max_iob",
        defaultValue = 3.0,
        min = 0.0,
        max = 70.0,
        title = KeysStrings.pref_title_smb_max_iob,
        summary = KeysStrings.openapssmb_max_iob_summary,
        defaultedBySM = true,
        calculatedBySM = true,
        unitType = UnitType.INSULIN,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAmaMaxIob(
        key = "openapsma_max_iob",
        defaultValue = 1.5,
        min = 0.0,
        max = 25.0,
        title = KeysStrings.pref_title_ama_max_iob,
        summary = KeysStrings.openapsma_max_iob_summary,
        defaultedBySM = true,
        calculatedBySM = true,
        unitType = UnitType.INSULIN,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsMaxDailyMultiplier(
        key = "openapsama_max_daily_safety_multiplier",
        defaultValue = 3.0,
        min = 1.0,
        max = 10.0,
        title = KeysStrings.pref_title_max_daily_multiplier,
        summary = KeysStrings.openapsama_max_daily_safety_multiplier_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsMaxCurrentBasalMultiplier(
        key = "openapsama_current_basal_safety_multiplier",
        defaultValue = 4.0,
        min = 1.0,
        max = 10.0,
        title = KeysStrings.pref_title_current_basal_multiplier,
        summary = KeysStrings.openapsama_current_basal_safety_multiplier_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAmaBolusSnoozeDivisor(
        key = "bolussnooze_dia_divisor",
        defaultValue = 2.0,
        min = 1.0,
        max = 10.0,
        title = KeysStrings.pref_title_bolus_snooze_divisor,
        summary = KeysStrings.openapsama_bolus_snooze_dia_divisor_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAmaMin5MinCarbsImpact(
        key = "openapsama_min_5m_carbimpact",
        defaultValue = 3.0,
        min = 1.0,
        max = 12.0,
        title = KeysStrings.pref_title_ama_min_5m_carbs_impact,
        summary = KeysStrings.openapsama_min_5m_carb_impact_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsSmbMin5MinCarbsImpact(
        key = "openaps_smb_min_5m_carbimpact",
        defaultValue = 8.0,
        min = 1.0,
        max = 12.0,
        title = KeysStrings.pref_title_smb_min_5m_carbs_impact,
        summary = KeysStrings.openapsama_min_5m_carb_impact_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    AbsorptionCutOff(
        key = "absorption_cutoff",
        defaultValue = 6.0,
        min = 4.0,
        max = 10.0,
        title = KeysStrings.pref_title_absorption_cutoff,
        summary = KeysStrings.absorption_cutoff_summary,
        unitType = UnitType.HOURS_DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    AbsorptionMaxTime(
        key = "absorption_maxtime",
        defaultValue = 6.0,
        min = 4.0,
        max = 10.0,
        title = KeysStrings.pref_title_absorption_maxtime,
        summary = KeysStrings.absorption_max_time_summary,
        unitType = UnitType.HOURS_DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    AutosensMin(
        key = "autosens_min",
        defaultValue = 0.7,
        min = 0.1,
        max = 1.0,
        title = KeysStrings.pref_title_autosens_min,
        summary = KeysStrings.openapsama_autosens_min_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    AutosensMax(
        key = "autosens_max",
        defaultValue = 1.2,
        min = 0.5,
        max = 3.0,
        title = KeysStrings.pref_title_autosens_max,
        summary = KeysStrings.openapsama_autosens_max_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfMin(
        key = "autoISF_min",
        defaultValue = 1.0,
        min = 0.3,
        max = 1.0,
        title = KeysStrings.pref_title_autoisf_min,
        summary = KeysStrings.openapsama_autoISF_min_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfMax(
        key = "autoISF_max",
        defaultValue = 1.0,
        min = 1.0,
        max = 3.0,
        title = KeysStrings.pref_title_autoisf_max,
        summary = KeysStrings.openapsama_autoISF_max_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfMaxLow(
        key = "autoISF_max_low",
        defaultValue = 1.0,
        min = 1.0,
        max = 3.0,
        title = KeysStrings.pref_title_autoisf_max_low,
        summary = KeysStrings.openapsama_autoISF_max_low_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTodOffset0002(
        key = "autoisf_tod_offset_0002",
        defaultValue = 0.0,
        min = -2.0,
        max = 2.0,
        title = KeysStrings.pref_title_aps_tod_offset_0002,
        summary = KeysStrings.pref_summary_aps_tod_offset,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTodOffset0204(
        key = "autoisf_tod_offset_0204",
        defaultValue = 0.0,
        min = -2.0,
        max = 2.0,
        title = KeysStrings.pref_title_aps_tod_offset_0204,
        summary = KeysStrings.pref_summary_aps_tod_offset,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTodOffset0609(
        key = "autoisf_tod_offset_0609",
        defaultValue = 0.0,
        min = -2.0,
        max = 2.0,
        title = KeysStrings.pref_title_aps_tod_offset_0609,
        summary = KeysStrings.pref_summary_aps_tod_offset,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTodOffset0912(
        key = "autoisf_tod_offset_0912",
        defaultValue = 0.0,
        min = -2.0,
        max = 2.0,
        title = KeysStrings.pref_title_aps_tod_offset_0912,
        summary = KeysStrings.pref_summary_aps_tod_offset,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTodOffset1218(
        key = "autoisf_tod_offset_1218",
        defaultValue = 0.0,
        min = -2.0,
        max = 2.0,
        title = KeysStrings.pref_title_aps_tod_offset_1218,
        summary = KeysStrings.pref_summary_aps_tod_offset,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTodOffset1822(
        key = "autoisf_tod_offset_1822",
        defaultValue = 0.0,
        min = -2.0,
        max = 2.0,
        title = KeysStrings.pref_title_aps_tod_offset_1822,
        summary = KeysStrings.pref_summary_aps_tod_offset,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTodOffset2200(
        key = "autoisf_tod_offset_2200",
        defaultValue = 0.0,
        min = -2.0,
        max = 2.0,
        title = KeysStrings.pref_title_aps_tod_offset_2200,
        summary = KeysStrings.pref_summary_aps_tod_offset,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTodOffset0406(
        key = "autoisf_tod_offset_0406",
        defaultValue = 0.0,
        min = -2.0,
        max = 2.0,
        title = KeysStrings.pref_title_aps_tod_offset_0406,
        summary = KeysStrings.pref_summary_aps_tod_offset,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    /**
     * Rule A (2026-10-26, per explicit request): no SMB while the hypoprediction HP2 (`hypoPrediction2Mmol`) is below this,
     * in mmol/L. 0 turns it off. Replayed over 5-26 Oct Client data: 1.3 U a day held back, including all SMBs before the
     * 12 Oct low and most of those before the 26 Oct low, none before a BG above 12.
     */
    ApsAutoIsfHp2NoSmbBelow(
        key = "hp2_no_smb_below",
        defaultValue = 5.0,
        min = 0.0,
        max = 8.0,
        title = KeysStrings.pref_title_hp2_no_smb_below,
        summary = KeysStrings.pref_summary_hp2_no_smb_below,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfBgAccelWeight(
        key = "bgAccel_ISF_weight",
        defaultValue = 0.0,
        min = 0.0,
        max = 1.0,
        title = KeysStrings.pref_title_bg_accel_weight,
        summary = KeysStrings.openapsama_bgAccel_ISF_weight_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfBgBrakeWeight(
        key = "bgBrake_ISF_weight",
        defaultValue = 0.0,
        min = 0.0,
        max = 1.0,
        title = KeysStrings.pref_title_bg_brake_weight,
        summary = KeysStrings.openapsama_bgBrake_ISF_weight_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfLowBgWeight(
        key = "lower_ISFrange_weight",
        defaultValue = 0.0,
        min = 0.0,
        max = 2.0,
        title = KeysStrings.pref_title_low_bg_weight,
        summary = KeysStrings.openapsama_lower_ISFrange_weight_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfHighBgWeight(
        key = "higher_ISFrange_weight",
        defaultValue = 0.0,
        min = 0.0,
        max = 2.0,
        title = KeysStrings.pref_title_high_bg_weight,
        summary = KeysStrings.openapsama_higher_ISFrange_weight_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfSmbDeliveryRatioBgRange(
        key = "openapsama_smb_delivery_ratio_bg_range",
        defaultValue = 0.0,
        min = 0.0,
        max = 180.0,
        title = KeysStrings.pref_title_smb_delivery_ratio_bg_range,
        summary = KeysStrings.openapsama_smb_delivery_ratio_bg_range_summary,
        defaultedBySM = true,
        // min and max are mg/dL; the stored number is below 10 for mmol/L (see UnitType.GLUCOSE_RANGE)
        unitType = UnitType.GLUCOSE_RANGE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfPpWeight(
        key = "pp_ISF_weight",
        defaultValue = 0.0,
        min = 0.0,
        max = 0.15,
        title = KeysStrings.pref_title_pp_weight,
        summary = KeysStrings.openapsama_pp_ISF_weight_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_3,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfBgAccelWeightHigh(
        key = "autoisf_bgaccel_isf_weight_high",
        defaultValue = 0.95,
        min = 0.0,
        max = 1.0,
        title = KeysStrings.pref_title_aps_bg_accel_weight_high,
        summary = KeysStrings.pref_summary_aps_bg_accel_weight_high,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfBgAccelWeightNormal(
        key = "autoisf_bgaccel_isf_weight_normal",
        defaultValue = 0.70,
        min = 0.0,
        max = 1.0,
        title = KeysStrings.pref_title_aps_bg_accel_weight_normal,
        summary = KeysStrings.pref_summary_aps_bg_accel_weight_normal,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfPpWeightNormal(
        key = "autoisf_pp_isf_weight_normal",
        defaultValue = 0.08,
        min = 0.0,
        max = 0.15,
        title = KeysStrings.pref_title_aps_pp_weight_normal,
        summary = KeysStrings.pref_summary_aps_pp_weight_normal,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_3,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfPpWeightHigh(
        key = "autoisf_pp_isf_weight_high",
        defaultValue = 0.15,
        min = 0.0,
        max = 0.15,
        title = KeysStrings.pref_title_aps_pp_weight_high,
        summary = KeysStrings.pref_summary_aps_pp_weight_high,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_3,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfDuraWeight(
        key = "dura_ISF_weight",
        defaultValue = 0.0,
        min = 0.0,
        max = 3.0,
        title = KeysStrings.pref_title_dura_weight,
        summary = KeysStrings.openapsama_dura_ISF_weight_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // 2026-11-16, per explicit request: the normal ("Or") dura weight, as 3426's autoisf_dura_isf_weight_normal and the pp/acce
    // baselines. List 1 row 6 changes this, and the live dura_ISF_weight with it while the two are equal.
    ApsAutoIsfDuraWeightNormal(
        key = "autoisf_dura_isf_weight_normal",
        defaultValue = 1.2,
        min = 0.0,
        max = 3.0,
        title = KeysStrings.pref_title_aps_dura_weight_normal,
        summary = KeysStrings.pref_summary_aps_dura_weight_normal,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTddFactorFallback(
        key = "autoisf_tdd_factor_fallback",
        defaultValue = 1.0,
        min = 0.8,
        max = 1.2,
        title = KeysStrings.pref_title_aps_tdd_factor_fallback,
        summary = KeysStrings.pref_summary_aps_tdd_factor_fallback,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfSmbDeliveryBaseline(
        key = "autoisf_smb_delivery_baseline",
        defaultValue = 0.14,
        min = 0.1,
        max = 0.5,
        title = KeysStrings.pref_title_aps_smb_delivery_baseline,
        summary = KeysStrings.pref_summary_aps_smb_delivery_baseline,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfSmbOffsetOverride(
        key = "autoisf_smb_offset_override",
        defaultValue = 0.5,
        min = 0.0,
        max = 2.0,
        title = KeysStrings.pref_title_aps_smb_offset_override,
        summary = KeysStrings.pref_summary_aps_smb_offset_override,
        defaultedBySM = true,
        dependency = BooleanKey.ApsAutoIsfSmbOffsetOverrideEnabled,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfMildBoostRatio(
        key = "autoisf_mild_boost_ratio",
        defaultValue = 0.20,
        min = 0.1,
        max = 1.0,
        title = KeysStrings.pref_title_aps_mild_boost_ratio,
        summary = KeysStrings.pref_summary_aps_mild_boost_ratio,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfUamBoostMaxBolus(
        key = "boost_bolus_cap",
        defaultValue = 2.5,
        min = 0.1,
        max = 10.0,
        title = KeysStrings.pref_title_aps_uam_boost_max_bolus,
        summary = KeysStrings.pref_summary_aps_uam_boost_max_bolus,
        defaultedBySM = true,
        dependency = BooleanKey.ApsAutoIsfUamBoostEnabled,
        unitType = UnitType.INSULIN,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfUkf1DeltaCompensationSlope(
        key = "autoisf_ukf1_delta_compensation_slope",
        defaultValue = 1.0,
        min = 0.3,
        max = 3.0,
        title = KeysStrings.pref_title_aps_ukf1_delta_compensation_slope,
        summary = KeysStrings.pref_summary_aps_ukf1_delta_compensation_slope,
        defaultedBySM = true,
        dependency = BooleanKey.ApsAutoIsfUseUkf1ForDosing,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfUkf1DeltaCompensationOffset(
        key = "autoisf_ukf1_delta_compensation_offset",
        defaultValue = 0.0,
        min = -5.0,
        max = 5.0,
        title = KeysStrings.pref_title_aps_ukf1_delta_compensation_offset,
        summary = KeysStrings.pref_summary_aps_ukf1_delta_compensation_offset,
        defaultedBySM = true,
        dependency = BooleanKey.ApsAutoIsfUseUkf1ForDosing,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfUamBoostScale(
        key = "boost_scale_value",
        defaultValue = 1.0,
        min = 0.1,
        max = 3.0,
        title = KeysStrings.pref_title_aps_uam_boost_scale,
        summary = KeysStrings.pref_summary_aps_uam_boost_scale,
        defaultedBySM = true,
        dependency = BooleanKey.ApsAutoIsfUamBoostEnabled,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsActivityScaleFactor(
        key = "activity_scale_factor",
        defaultValue = 1.0,
        min = 0.0,
        max = 1.5,
        title = KeysStrings.pref_title_aps_activity_scale,
        summary = KeysStrings.pref_summary_aps_activity_scale,
        defaultedBySM = true,
        dependency = BooleanKey.ApsActivityDetection,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsInactivityScaleFactor(
        key = "inactivity_scale_factor",
        defaultValue = 1.0,
        min = 0.0,
        max = 1.5,
        title = KeysStrings.pref_title_aps_inactivity_scale,
        summary = KeysStrings.pref_summary_aps_inactivity_scale,
        defaultedBySM = true,
        dependency = BooleanKey.ApsActivityDetection,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfSmbDeliveryRatio(
        key = "openapsama_smb_delivery_ratio",
        defaultValue = 0.5,
        min = 0.1,
        max = 1.0,
        title = KeysStrings.pref_title_smb_delivery_ratio,
        summary = KeysStrings.openapsama_smb_delivery_ratio_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfSmbDeliveryRatioMin(
        key = "openapsama_smb_delivery_ratio_min",
        defaultValue = 0.5,
        min = 0.1,
        max = 1.0,
        title = KeysStrings.pref_title_smb_delivery_ratio_min,
        summary = KeysStrings.openapsama_smb_delivery_ratio_min_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfSmbDeliveryRatioMax(
        key = "openapsama_smb_delivery_ratio_max",
        defaultValue = 0.5,
        min = 0.5,
        max = 1.0,
        title = KeysStrings.pref_title_smb_delivery_ratio_max,
        summary = KeysStrings.openapsama_smb_delivery_ratio_max_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE_2,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfSmbMaxRangeExtension(
        key = "openapsama_smb_max_range_extension",
        defaultValue = 1.0,
        min = 1.0,
        max = 5.0,
        title = KeysStrings.pref_title_smb_max_range_extension,
        summary = KeysStrings.openapsama_smb_max_range_extension_summary,
        defaultedBySM = true,
        unitType = UnitType.DOUBLE,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),

    // Same stored names the hidden keys used. Not tied to simple mode, so a saved slope stays in use.
    FslCalOffset(
        key = "fslCal_Offset",
        defaultValue = 0.0,
        min = -50.0,
        max = 50.0,
        title = KeysStrings.fslCal_Offset_title,
        summary = KeysStrings.fslCal_Offset_summary,
        unitType = UnitType.DOUBLE_2
    ),
    FslCalSlope(
        key = "fslCal_Slope",
        defaultValue = 1.0,
        min = 0.5,
        max = 1.5,
        title = KeysStrings.fslCal_Slope_title,
        summary = KeysStrings.fslCal_Slope_summary,
        unitType = UnitType.DOUBLE_2
    ),
    FslSmoothAlpha(
        key = "fsl_exp1_factor",
        defaultValue = 0.3,
        min = 0.1,
        max = 1.0,
        title = KeysStrings.fsl_exp1_factor_title,
        summary = KeysStrings.fsl_exp1_factor_summary,
        unitType = UnitType.DOUBLE_2
    ),

    ;

}
