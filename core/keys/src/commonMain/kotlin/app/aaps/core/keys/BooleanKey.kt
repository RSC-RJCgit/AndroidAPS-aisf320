package app.aaps.core.keys

import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.ElementVisibility
import app.aaps.core.keys.interfaces.PreferenceEnabledCondition
import app.aaps.core.keys.interfaces.SyncChannel
import app.aaps.core.keys.interfaces.SyncDirection
import app.aaps.core.keys.interfaces.SyncSpec
import app.aaps.core.keys.interfaces.TextRef

enum class BooleanKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val title: TextRef,
    override val summary: TextRef? = null,
    override val preferenceType: PreferenceType = PreferenceType.SWITCH,
    override val calculatedDefaultValue: Boolean = false,
    override val defaultedBySM: Boolean = false,
    override val platforms: Set<AppPlatform> = AppPlatform.ALL,
    override val showInApsMode: Boolean = true,
    override val showInNsClientMode: Boolean = true,
    override val showInPumpControlMode: Boolean = true,
    override val dependency: BooleanPreferenceKey? = null,
    override val hideParentScreenIfHidden: Boolean = false,
    override val engineeringModeOnly: Boolean = false,
    override val visibility: ElementVisibility = ElementVisibility.ALWAYS,
    override val enabledCondition: PreferenceEnabledCondition = PreferenceEnabledCondition.ALWAYS,
    override val sync: SyncSpec? = null,
    override val defaultedByHardenedMode: Boolean = false,
    override val exportable: Boolean = true
) : BooleanPreferenceKey {

    // Not synced (2026-10-29, per explicit request): it only changes how one screen looks, so each device keeps its own.
    // Synced, the default "on" of a new install or an old Nightscout copy switched it on everywhere and hid the graph pencils.
    GeneralSimpleMode(key = "simple_mode", defaultValue = false, title = KeysStrings.pref_title_simple_mode),
    GeneralInsulinConcentration(
        key = "insulin_concentration_enabled", defaultValue = false, title = KeysStrings.pref_title_insulin_concentration, summary = KeysStrings.pref_summary_insulin_concentration,
        defaultedBySM = true,
        enabledCondition = PreferenceEnabledCondition { it.isConcentrationEnabled },
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // Not on desktop: a desktop screen is the machine's business, not the app's. Android holds the
    // `FLAG_KEEP_SCREEN_ON` window flag in ComposeMainActivity and iOS sets `idleTimerDisabled` in
    // `KeepScreenOnEffect`. Both only reach as far as the app being on screen - the window flag is no
    // more able to light the screen from the background than iOS is, which is what this comment used
    // to claim set them apart.
    OverviewKeepScreenOn(
        key = "keep_screen_on", defaultValue = false, title = KeysStrings.pref_title_keep_screen_on, summary = KeysStrings.pref_summary_keep_screen_on,
        calculatedDefaultValue = true, platforms = setOf(AppPlatform.Android, AppPlatform.Ios)
    ),
    // Off (default, 2026-11-12 per explicit request): portrait hides the Treatments/Scenes/Manage bottom bar, the Quick launch
    // bar takes its place and a tap on the big BG circle opens the bar's buttons in a sheet. The bar still shows while one of
    // its attention buttons is up (loop suggestion, permissions, pump or BG source setup). The landscape rail is unchanged.
    OverviewShowNavigationBar(key = "overview_show_navigation_bar", defaultValue = false, title = KeysStrings.pref_title_show_navigation_bar, summary = KeysStrings.pref_summary_show_navigation_bar),
    OverviewShowTreatmentButton(key = "show_treatment_button", defaultValue = false, title = KeysStrings.pref_title_show_treatment_button, defaultedBySM = true),
    OverviewShowWizardButton(key = "show_wizard_button", defaultValue = true, title = KeysStrings.pref_title_show_wizard_button, defaultedBySM = true),
    OverviewShowInsulinButton(key = "show_insulin_button", defaultValue = true, title = KeysStrings.pref_title_show_insulin_button, defaultedBySM = true),
    OverviewShowCarbsButton(key = "show_carbs_button", defaultValue = true, title = KeysStrings.pref_title_show_carbs_button, defaultedBySM = true),
    OverviewShowCgmButton(key = "show_cgm_button", defaultValue = false, title = KeysStrings.pref_title_show_cgm_button, summary = KeysStrings.pref_summary_show_cgm_button, defaultedBySM = true, showInNsClientMode = false),
    OverviewShowCalibrationButton(
        key = "show_calibration_button",
        defaultValue = false,
        title = KeysStrings.pref_title_show_calibration_button,
        summary = KeysStrings.pref_summary_show_calibration_button,
        defaultedBySM = true,
        showInNsClientMode = false
    ),
    OverviewShowNotesInDialogs(key = "show_notes_entry_dialogs", defaultValue = false, title = KeysStrings.pref_title_show_notes_in_dialogs, defaultedBySM = true),
    // 2026-10-16, per explicit request: off = the main graph's dark area above the green range stays shorter than the range itself.
    // Local to each phone (2026-10-21, per explicit request): how this phone's own wizard works, not the loop.
    OverviewUseBolusAdvisor("use_bolus_advisor", true, KeysStrings.pref_title_use_bolus_advisor, KeysStrings.pref_summary_use_bolus_advisor, defaultedBySM = true),
    OverviewUseBolusReminder("use_bolus_reminder", true, KeysStrings.pref_title_use_bolus_reminder, KeysStrings.pref_summary_use_bolus_reminder, defaultedBySM = true, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),

    @Deprecated("Remove support")
    OverviewUseSuperBolus("key_usersuperbolus", false, KeysStrings.pref_title_use_super_bolus, KeysStrings.pref_summary_use_super_bolus, defaultedBySM = true, hideParentScreenIfHidden = true),

    PumpBtWatchdog(
        "bt_watchdog", false, KeysStrings.pref_title_bt_watchdog, KeysStrings.pref_summary_bt_watchdog,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),

    AlertPumpUnreachable("enable_pump_unreachable_alert", true, KeysStrings.pref_title_alert_pump_unreachable),
    AlertBasalProfileUpdated("alert_basal_profile_updated", false, KeysStrings.pref_title_alert_basal_profile_updated, showInNsClientMode = false),
    AlertCarbsRequired("enable_carbs_required_alert_local", true, KeysStrings.pref_title_alert_carbs_required),
    // Android only: it decides whether AAPS raises an OS notification at all. iOS gives an app no say
    // in that - the user grants or denies notifications in Settings - so there is nothing here for
    // the switch to do, and a switch that does nothing reads as a promise.
    AlertUrgentAsAndroidNotification(
        "raise_urgent_alarms_as_android_notification", true, KeysStrings.pref_title_alert_urgent_as_android_notification,
        platforms = AppPlatform.ANDROID_ONLY
    ),
    AlertIncreaseVolume("gradually_increase_notification_volume", true, KeysStrings.pref_title_alert_increase_volume),
    AlertOverrideDoNotDisturb("alert_override_dnd", true, KeysStrings.pref_title_alert_override_dnd, KeysStrings.pref_summary_alert_override_dnd, defaultedBySM = true),
    /** iOS only: plays silent audio so iOS does not suspend the app in the background. Off by default (2026-10-19, battery). */
    IosKeepRunningInBackground("ios_keep_running_in_background", false, KeysStrings.pref_title_ios_keep_running_in_background, KeysStrings.pref_summary_ios_keep_running_in_background, platforms = setOf(AppPlatform.Ios)),
    /** iOS only: load from Nightscout again when no new BG has come for 2 minutes. */
    IosReloadWhenNoBg("ios_reload_when_no_bg", true, KeysStrings.pref_title_ios_reload_when_no_bg, KeysStrings.pref_summary_ios_reload_when_no_bg, platforms = setOf(AppPlatform.Ios)),
    /** iOS only (2026-10-23): a RileyLink's timer tick wakes the app about once a minute, instead of silent sound. Off by default. */
    IosRileyLinkHeartbeat("ios_rileylink_heartbeat", false, KeysStrings.pref_title_ios_rileylink_heartbeat, KeysStrings.pref_summary_ios_rileylink_heartbeat, platforms = setOf(AppPlatform.Ios)),
    /** iOS only (2026-10-27, per explicit request): the heartbeat and silent audio lines, in the graph pill since 2026-10-28. */
    IosHeartbeatShowOnOverview(
        "ios_heartbeat_show_on_overview", true,
        TextRef.Named("keys", "pref_title_ios_heartbeat_show_on_overview"),
        TextRef.Named("keys", "pref_summary_ios_heartbeat_show_on_overview"),
        platforms = setOf(AppPlatform.Ios), dependency = IosRileyLinkHeartbeat
    ),
    /** iOS only (2026-10-24, per explicit request): while on, look for other devices that can be a backup heartbeat. */
    IosHeartbeatCheckOthers(
        "ios_heartbeat_check_others", false, KeysStrings.pref_title_ios_heartbeat_check_others, KeysStrings.pref_summary_ios_heartbeat_check_others,
        platforms = setOf(AppPlatform.Ios), dependency = IosRileyLinkHeartbeat
    ),

    // Not forced by hardened mode (2026-10-31, per explicit request): BG and data uploads are set independently, client control on or off.
    BgSourceUploadToNs("dexcomg5_nsupload", true, KeysStrings.pref_title_bg_source_upload_to_ns, defaultedBySM = true, hideParentScreenIfHidden = true),
    BgSourceCreateSensorChange("dexcom_lognssensorchange", true, KeysStrings.pref_title_bg_source_create_sensor_change, KeysStrings.pref_summary_bg_source_create_sensor_change, defaultedBySM = true),
    BgSourceRandomBgRandomize("randombg_randomize", true, KeysStrings.pref_title_random_bg_randomize, KeysStrings.pref_summary_random_bg_randomize, defaultedBySM = true),

    ApsUseDynamicSensitivity("use_dynamic_sensitivity", false, KeysStrings.pref_title_aps_use_dynamic_sensitivity, KeysStrings.pref_summary_aps_use_dynamic_sensitivity, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ApsUseAutosens(
        "openapsama_useautosens", true, KeysStrings.pref_title_aps_use_autosens, defaultedBySM = true,
        // Hidden only while the active APS both offers dynamic sensitivity and has it enabled.
        // A plain negativeDependency on ApsUseDynamicSensitivity would also hide it on algorithms
        // whose screens never show that toggle (AMA, AutoISF), with no way to reveal it (issue #4482).
        visibility = ElementVisibility { !(it.apsOffersDynamicSensitivity && it.preferences.get(ApsUseDynamicSensitivity)) },
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsUseSmb("use_smb", true, KeysStrings.pref_title_aps_use_smb, KeysStrings.pref_summary_aps_use_smb, defaultedBySM = true, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ApsUseSmbWithHighTt(
        "enableSMB_with_high_temptarget",
        true,
        KeysStrings.pref_title_aps_use_smb_with_high_tt,
        KeysStrings.pref_summary_aps_use_smb_with_high_tt,
        defaultedBySM = true,
        dependency = ApsUseSmb,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsUseSmbAlways(
        "enableSMB_always", true, KeysStrings.pref_title_aps_use_smb_always, KeysStrings.pref_summary_aps_use_smb_always, defaultedBySM = true, dependency = ApsUseSmb,
        visibility = ElementVisibility.ADVANCED_FILTERING,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsUseSmbWithCob(
        "enableSMB_with_COB", true, KeysStrings.pref_title_aps_use_smb_with_cob, KeysStrings.pref_summary_aps_use_smb_with_cob, defaultedBySM = true, dependency = ApsUseSmb,
        visibility = ElementVisibility { !it.preferences.get(ApsUseSmbAlways) || !it.advancedFilteringSupported },
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsUseSmbWithLowTt(
        "enableSMB_with_temptarget", true, KeysStrings.pref_title_aps_use_smb_with_low_tt, KeysStrings.pref_summary_aps_use_smb_with_low_tt, defaultedBySM = true, dependency = ApsUseSmb,
        visibility = ElementVisibility { !it.preferences.get(ApsUseSmbAlways) || !it.advancedFilteringSupported },
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsUseSmbAfterCarbs(
        "enableSMB_after_carbs", true, KeysStrings.pref_title_aps_use_smb_after_carbs, KeysStrings.pref_summary_aps_use_smb_after_carbs, defaultedBySM = true, dependency = ApsUseSmb,
        visibility = ElementVisibility { !it.preferences.get(ApsUseSmbAlways) && it.advancedFilteringSupported },
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsUseUam("use_uam", true, KeysStrings.pref_title_aps_use_uam, KeysStrings.pref_summary_aps_use_uam, defaultedBySM = true, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ApsSensitivityRaisesTarget(
        "sensitivity_raises_target", true, KeysStrings.pref_title_aps_sensitivity_raises_target, KeysStrings.pref_summary_aps_sensitivity_raises_target, defaultedBySM = true,
        visibility = ElementVisibility {
            if (it.preferences.get(ApsUseDynamicSensitivity)) {
                it.preferences.get(ApsDynIsfAdjustSensitivity)
            } else {
                it.preferences.get(ApsUseAutosens)
            }
        },
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsResistanceLowersTarget(
        "resistance_lowers_target", true, KeysStrings.pref_title_aps_resistance_lowers_target, KeysStrings.pref_summary_aps_resistance_lowers_target, defaultedBySM = true,
        visibility = ElementVisibility {
            if (it.preferences.get(ApsUseDynamicSensitivity)) {
                it.preferences.get(ApsDynIsfAdjustSensitivity)
            } else {
                it.preferences.get(ApsUseAutosens)
            }
        },
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAlwaysUseShortDeltas(
        "always_use_shortavg",
        false,
        KeysStrings.pref_title_aps_always_use_short_deltas,
        KeysStrings.pref_summary_aps_always_use_short_deltas,
        defaultedBySM = true,
        hideParentScreenIfHidden = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsDynIsfAdjustSensitivity(
        "dynisf_adjust_sensitivity",
        false,
        KeysStrings.pref_title_aps_dynisf_adjust_sensitivity,
        KeysStrings.pref_summary_aps_dynisf_adjust_sensitivity,
        defaultedBySM = true,
        dependency = ApsUseDynamicSensitivity,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAmaAutosensAdjustTargets(
        "autosens_adjust_targets",
        true,
        KeysStrings.pref_title_aps_autosens_adjust_targets,
        KeysStrings.pref_summary_aps_autosens_adjust_targets,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfHighTtRaisesSens(
        "high_temptarget_raises_sensitivity",
        true,
        KeysStrings.pref_title_aps_high_tt_raises_sensitivity,
        KeysStrings.pref_summary_aps_high_tt_raises_sensitivity,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfLowTtLowersSens(
        "low_temptarget_lowers_sensitivity",
        true,
        KeysStrings.pref_title_aps_low_tt_lowers_sensitivity,
        KeysStrings.pref_summary_aps_low_tt_lowers_sensitivity,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsUseAutoIsfWeights("openapsama_enable_autoISF", false, KeysStrings.pref_title_aps_use_autoisf_weights, KeysStrings.pref_summary_aps_use_autoisf_weights, defaultedBySM = true, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    // On by default (2026-10-20, per explicit request), as the loop phone (Live) runs: an even target in mg/dL allows SMB,
    // an odd one stops it. The coded temp targets rely on it.
    ApsAutoIsfSmbOnEvenTarget(
        "Enable alternative activation of SMB always",
        true,
        KeysStrings.pref_title_aps_smb_on_even_target,
        KeysStrings.pref_summary_aps_smb_on_even_target,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // Bolus calculator starting state (2026-10-06, per explicit request). Applied every time the wizard opens;
    // a box changed during use is NOT remembered. Shown in the wizard's own settings screen.
    WizardDefaultUnreliableSmbs(
        "wizard_default_unreliable_smbs",
        false,
        KeysStrings.pref_title_wizard_default_unreliable_smbs,
        KeysStrings.pref_summary_wizard_default_unreliable_smbs
    ),
    // Off by default since 2026-11-13 (per explicit request): an average meal gets the full automatic fat/protein.
    WizardDefaultSmallMeal(
        "wizard_default_small_meal",
        false,
        KeysStrings.pref_title_wizard_default_small_meal,
        KeysStrings.pref_summary_wizard_default_small_meal
    ),
    // v3's delayed bolus (ported 2026-11-14, per explicit request; the same key as the 3426 app). On by default here, as it
    // runs on Live: after a calculator or QuickWizard bolus on a 50% profile, or with carb insulin halved for a recent low,
    // the rest of the meal is given later, once BG rises. See DelayedBolus.
    WizardDelayedBolusEnabled(
        "wizard_split_bolus_enabled",
        true,
        KeysStrings.pref_title_wizard_delayed_bolus,
        KeysStrings.pref_summary_wizard_delayed_bolus
    ),
    // v3's QuickWizard carb time from a rise (ported 2026-11-14, per explicit request; the same key as the 3426 app)
    OverviewQuickWizardCarbTimeFromRise(
        "quickwizard_carb_time_from_rise",
        true,
        KeysStrings.pref_title_quickwizard_carb_time_from_rise,
        KeysStrings.pref_summary_quickwizard_carb_time_from_rise
    ),
    // v3's split over max bolus (2026-10-22, per explicit request): how the calculator's and QuickWizard's split box start
    WizardSplitOverMaxBolus(
        "split_bolus_enabled",
        true,
        KeysStrings.pref_title_wizard_split_over_max,
        KeysStrings.pref_summary_wizard_split_over_max
    ),
    // On by default since 2026-11-13 (per explicit request): the calculator starts set for an average mixed meal.
    WizardDefaultAutoFpu(
        "wizard_default_auto_fpu",
        true,
        KeysStrings.pref_title_wizard_default_auto_fpu,
        KeysStrings.pref_summary_wizard_default_auto_fpu
    ),
    ApsAutoIsfFastRiseEnabled(
        "autoisf_fast_rise_enabled",
        true,
        KeysStrings.pref_title_aps_fast_rise_enabled,
        KeysStrings.pref_summary_aps_fast_rise_enabled,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // On by default (2026-10-20, per explicit request): a new install starts as the loop phone (Live) runs.
    // Mcap (2026-10-26, per explicit request): normal boluses of the last 30 minutes count in the 2.1 U per 30 min SMB cap.
    // On by default. The SMB-only sum that other rules read is not changed. See `smbCap30Min`.
    ApsAutoIsfMealBolusInSmbCap(
        "autoisf_meal_bolus_in_smb_cap",
        true,
        KeysStrings.pref_title_meal_bolus_in_smb_cap,
        KeysStrings.pref_summary_meal_bolus_in_smb_cap,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfLowReboundGuardEnabled(
        "autoisf_low_rebound_guard_enabled",
        true,
        KeysStrings.pref_title_aps_low_rebound_guard_enabled,
        KeysStrings.pref_summary_aps_low_rebound_guard_enabled,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // 2026-11-15, per explicit request: off by default. See hp1OverrideDose in DetermineBasalAutoISF.
    ApsAutoIsfHp1OverrideEnabled(
        "autoisf_hp1_override_enabled",
        false,
        KeysStrings.pref_title_aps_hp1_override_enabled,
        KeysStrings.pref_summary_aps_hp1_override_enabled,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // Local to each phone (2026-10-21, per explicit request): a display or phone choice, so a master never changes it.
    ApsAutoIsfShowCarbModelCurve(
        "show_carb_model_curve",
        true,
        KeysStrings.pref_title_aps_show_carb_model_curve,
        KeysStrings.pref_summary_aps_show_carb_model_curve
    ),
    // Local to each device (2026-10-19, per explicit request): a display choice per screen. While it was synced, the master's
    // value came back with its next settings publish and turned a client's Graph 5 off again (always on a read-only client).
    // Off by default, and drawn in Simple graphs only (2026-12-03, per explicit request): a client was slow to refresh and scroll.
    ApsAutoIsfShowGraph5(
        "show_graph5",
        false,
        KeysStrings.pref_title_aps_show_graph5,
        KeysStrings.pref_summary_aps_show_graph5
    ),
    // 2026-11-16, per explicit request: the two graph checkboxes of 3426's List 2, local to each phone (display only).
    Ukf1ApplyLibreCalibration(
        "ukf1_apply_libre_calibration",
        false,
        KeysStrings.pref_title_ukf1_apply_libre_calibration,
        KeysStrings.pref_summary_ukf1_apply_libre_calibration
    ),
    ApsAutoIsfGraph5BglOnly(
        "graph5_bgl_only",
        false,
        KeysStrings.pref_title_aps_graph5_bgl_only,
        KeysStrings.pref_summary_aps_graph5_bgl_only
    ),
    ApsAutoIsfUseUkf1ForDosing(
        "autoisf_use_ukf1_for_dosing",
        false,
        KeysStrings.pref_title_aps_use_ukf1_for_dosing,
        KeysStrings.pref_summary_aps_use_ukf1_for_dosing,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTddSensitivity(
        "autoisf_tdd_sensitivity",
        true,
        KeysStrings.pref_title_aps_tdd_sensitivity,
        KeysStrings.pref_summary_aps_tdd_sensitivity,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // The phone's own step counter (2026-10-30, per explicit request), as v3's "steps from smartphone". Android only: the iOS
    // app is a client and does not loop. Local, each phone its own.
    ApsAutoIsfStepsFromPhone(
        "autoisf_steps_from_phone",
        false,
        KeysStrings.pref_title_steps_from_phone,
        KeysStrings.pref_summary_steps_from_phone,
        platforms = AppPlatform.ANDROID_ONLY
    ),
    ApsAutoIsfUseLiveStepsOnVirtual(
        "autoisf_use_live_steps_on_virtual",
        true,
        KeysStrings.pref_title_aps_use_live_steps,
        KeysStrings.pref_summary_aps_use_live_steps,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // Default on: the existing "MJ active" copy from the live site already ran whenever the secondary site was on.
    ApsAutoIsfUseLiveMjStateOnVirtual(
        "autoisf_use_live_mj_state_on_virtual",
        true,
        KeysStrings.pref_title_aps_use_live_mj_state,
        KeysStrings.pref_summary_aps_use_live_mj_state,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // On by default (2026-10-20, per explicit request): a new install starts as the loop phone (Live) runs.
    ApsAutoIsfSmbOffsetOverrideEnabled(
        "autoisf_smb_offset_override_enabled",
        true,
        KeysStrings.pref_title_aps_smb_offset_override_enabled,
        KeysStrings.pref_summary_aps_smb_offset_override_enabled,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfBoostAutomationsEnabled(
        "autoisf_boost_automations_enabled",
        true,
        KeysStrings.pref_title_aps_boost_automations,
        KeysStrings.pref_summary_aps_boost_automations,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // On by default (2026-10-20, per explicit request): a new install starts as the loop phone (Live) runs.
    ApsAutoIsfUamBoostEnabled(
        "autoisf_uam_boost_enabled",
        true,
        KeysStrings.pref_title_aps_uam_boost,
        KeysStrings.pref_summary_aps_uam_boost,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // On by default (2026-10-20, per explicit request): a new install starts as the loop phone (Live) runs.
    ApsAutoIsfUamBoostUnrestrictedEnabled(
        "autoisf_uam_boost_unrestricted_enabled",
        true,
        KeysStrings.pref_title_aps_uam_boost_unrestricted,
        KeysStrings.pref_summary_aps_uam_boost_unrestricted,
        dependency = ApsAutoIsfUamBoostEnabled,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // 2026-10-19, per explicit request: master switch for the coded AutoISF automations in OpenAPSAutoISFPlugin. Off stops
    // them and puts the fork's dosing extras to neutral. Remote toggles, relay notes, SetRole and the hypo alerts stay.
    ApsAutoIsfCodedAutomationsEnabled(
        "autoisf_coded_automations_enabled",
        true,
        KeysStrings.pref_title_aps_coded_automations,
        KeysStrings.pref_summary_aps_coded_automations,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfSensorAgeCodeEnabled(
        "autoisf_sensor_age_code_enabled",
        true,
        KeysStrings.pref_title_sensor_age_code,
        KeysStrings.pref_summary_sensor_age_code,
        showInPumpControlMode = false,
        exportable = false
    ),
    ApsAutoIsfCustomAutomationsEnabled(
        "autoisf_custom_automations_enabled",
        true,
        KeysStrings.pref_title_aps_custom_automations,
        KeysStrings.pref_summary_aps_custom_automations,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    AutomationStatesEnabled(
        "automation_states_enabled",
        true,
        KeysStrings.pref_title_aps_automation_states,
        KeysStrings.pref_summary_aps_automation_states,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsActivityDetection(
        "activity_detection",
        true,
        KeysStrings.pref_title_aps_activity_detection,
        KeysStrings.pref_summary_aps_activity_detection,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsIgnoreInactivityOvernight(
        "ignore_inactivity_overnight",
        true,
        KeysStrings.pref_title_aps_ignore_inactivity_overnight,
        KeysStrings.pref_summary_aps_ignore_inactivity_overnight,
        defaultedBySM = true,
        dependency = ApsActivityDetection,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    ApsAutoIsfTddFactor(
        "autoisf_tdd_factor",
        true,
        KeysStrings.pref_title_aps_tdd_factor,
        KeysStrings.pref_summary_aps_tdd_factor,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),

    // Simple Mode uploads with no switch, and that is the decision, not an oversight: `defaultedBySM`
    // hides the row and `hideParentScreenIfHidden` takes the whole Data choices screen with it. Two
    // separate reviews have read this as a bug and proposed dropping the flags - please do not.
    // The stored value is still honoured: both FabricPrivacyImpl classes read the raw KeyValueStore,
    // not `Preferences.get`, so an opt-out made in Advanced mode keeps working back in Simple Mode.
    MaintenanceEnableFabric("enable_fabric2", true, KeysStrings.pref_title_maintenance_enable_fabric, defaultedBySM = true, hideParentScreenIfHidden = true),

    // Master-only (not a follower client): unattended settings export backs up the local config, which on a
    // client is derived from the master. showInNsClientMode=false hides it in apsMode + pumpControlMode only;
    // hideParentScreenIfHidden collapses the now-empty "Unattended Settings Export" subscreen on a client.
    MaintenanceEnableExportSettingsAutomation("enable_unattended_export", false, KeysStrings.pref_title_maintenance_enable_export_automation, defaultedBySM = false, showInNsClientMode = false, hideParentScreenIfHidden = true),
    MaintenanceAutoExportLogsToCloud(
        "maintenance_auto_export_logs_to_cloud",
        false,
        KeysStrings.pref_title_auto_export_logs,
        KeysStrings.pref_summary_auto_export_logs,
        defaultedBySM = false
    ),

    AutotuneAutoSwitchProfile("autotune_auto", false, KeysStrings.pref_title_autotune_auto_switch_profile, KeysStrings.pref_summary_autotune_auto_switch_profile),
    AutotuneCategorizeUamAsBasal("categorize_uam_as_basal", false, KeysStrings.pref_title_autotune_categorize_uam_as_basal, KeysStrings.pref_summary_autotune_categorize_uam_as_basal),
    AutotuneTuneInsulinCurve("autotune_tune_insulin_curve", false, KeysStrings.pref_title_autotune_tune_insulin_curve),
    AutotuneCircadianIcIsf("autotune_circadian_ic_isf", false, KeysStrings.pref_title_autotune_circadian_ic_isf, KeysStrings.pref_summary_autotune_circadian_ic_isf),
    AutotuneAdditionalLog("autotune_additional_log", false, KeysStrings.pref_title_autotune_additional_log),

    SmsAllowRemoteCommands("smscommunicator_remotecommandsallowed", false, KeysStrings.pref_title_sms_allow_remote_commands),
    SmsReportPumpUnreachable("smscommunicator_report_pump_unreachable", true, KeysStrings.pref_title_sms_report_pump_unreachable, KeysStrings.pref_summary_sms_report_pump_unreachable),
    // Off by default: a new setting must not start sending SMS on its own (2026-12-09, per explicit request)
    SmsReportStaleData("smscommunicator_report_stale_data", false, KeysStrings.pref_title_sms_report_stale_data, KeysStrings.pref_summary_sms_report_stale_data),

    VirtualPumpStatusUpload("virtualpump_uploadstatus", false, KeysStrings.pref_title_virtual_pump_status_upload, showInNsClientMode = false),
    // Hardened mode forces the accept settings off and hides them. Since 2026-10-31 (per explicit request) it no longer forces
    // the upload switch (see BgSourceUploadToNs), and the accept keys no longer hide the Synchronization screen, so both
    // upload switches can be set with client control on. A client still hides the screen through this key.
    NsClientUploadData("ns_upload", true, KeysStrings.pref_title_ns_upload_data, KeysStrings.pref_summary_ns_upload_data, showInNsClientMode = false, hideParentScreenIfHidden = true),
    NsClientAcceptCgmData("ns_receive_cgm", false, KeysStrings.pref_title_ns_receive_cgm, KeysStrings.pref_summary_ns_receive_cgm, showInNsClientMode = false, defaultedByHardenedMode = true),
    NsClientAcceptProfileStore("ns_receive_profile_store", false, KeysStrings.pref_title_ns_receive_profile_store, KeysStrings.pref_summary_ns_receive_profile_store, showInNsClientMode = false, defaultedByHardenedMode = true),
    NsClientAcceptTempTarget("ns_receive_temp_target", false, KeysStrings.pref_title_ns_receive_temp_target, KeysStrings.pref_summary_ns_receive_temp_target, showInNsClientMode = false, defaultedByHardenedMode = true),
    NsClientAcceptProfileSwitch("ns_receive_profile_switch", false, KeysStrings.pref_title_ns_receive_profile_switch, KeysStrings.pref_summary_ns_receive_profile_switch, showInNsClientMode = false, defaultedByHardenedMode = true),
    NsClientAcceptInsulin("ns_receive_insulin", false, KeysStrings.pref_title_ns_receive_insulin, KeysStrings.pref_summary_ns_receive_insulin, showInNsClientMode = false, defaultedByHardenedMode = true),
    NsClientAcceptCarbs("ns_receive_carbs", false, KeysStrings.pref_title_ns_receive_carbs, KeysStrings.pref_summary_ns_receive_carbs, showInNsClientMode = false, defaultedByHardenedMode = true),
    NsClientAcceptTherapyEvent("ns_receive_therapy_events", false, KeysStrings.pref_title_ns_receive_therapy_event, KeysStrings.pref_summary_ns_receive_therapy_event, showInNsClientMode = false, defaultedByHardenedMode = true),
    NsClientAcceptRunningMode("ns_receive_running_mode", false, KeysStrings.pref_title_ns_receive_running_mode, KeysStrings.pref_summary_ns_receive_running_mode, showInNsClientMode = false, defaultedByHardenedMode = true),
    NsClientAcceptTbrEb("ns_receive_tbr_eb", false, KeysStrings.pref_title_ns_receive_tbr_eb, KeysStrings.pref_summary_ns_receive_tbr_eb, showInNsClientMode = false, engineeringModeOnly = true, defaultedByHardenedMode = true),
    // A second Nightscout site. A virtual pump reads glucose from its own site, and boluses and
    // carbs from the phone that entered them. SMBs are never taken from this site.
    ClientGraphFollowMasterTimeZone(
        "client_graph_follow_master_time_zone", true,
        KeysStrings.client_graph_follow_master_time_zone, KeysStrings.client_graph_follow_master_time_zone_summary,
        showInPumpControlMode = false
    ),
    NsClientSecondaryEnabled("nsclient_secondary_enabled", false, KeysStrings.ns_secondary_enabled, KeysStrings.ns_secondary_enabled_summary),
    // Trio remote control, as in LoopFollow (2026-10-29, per explicit request). The rest of its settings depend on this.
    TrioRemoteEnabled("trio_remote_enabled", false, KeysStrings.trio_remote_enabled, KeysStrings.trio_remote_enabled_summary),
    TrioSimulatorReceiver("trio_simulator_receiver", false, KeysStrings.trio_simulator_receiver, KeysStrings.trio_simulator_receiver_summary, showInNsClientMode = false),
    TrioSimulatorSender("trio_simulator_sender", false, KeysStrings.trio_simulator_sender, KeysStrings.trio_simulator_sender_summary),
    NsClientSecondaryAcceptTherapyEvent(
        "nsclient_secondary_receive_therapy_events",
        true,
        KeysStrings.ns_secondary_receive_therapy_events,
        KeysStrings.ns_secondary_receive_therapy_events_summary,
        dependency = NsClientSecondaryEnabled
    ),
    // iOS only (2026-10-30, per explicit request), on by default there. BG stays from this phone's BG source; the second
    // site only fills raw where a reading has none. Off everywhere else (calculated default, the key is iOS only).
    NsClientRawFromSecondary(
        "ns_raw_from_secondary",
        true,
        KeysStrings.ns_raw_from_secondary,
        KeysStrings.ns_raw_from_secondary_summary,
        calculatedDefaultValue = true,
        platforms = setOf(AppPlatform.Ios),
        dependency = NsClientSecondaryEnabled
    ),
    // On by default. The full app and a client then take glucose from the second site.
    // Turn off to leave glucose on this phone's main site.
    // Hidden, and counted as off, while the second site only supplies raw (NsClientRawFromSecondary).
    NsClientBgFromLiveSite(
        "ns_bg_from_live_site",
        true,
        KeysStrings.ns_bg_from_live_site,
        KeysStrings.ns_bg_from_live_site_summary,
        dependency = NsClientSecondaryEnabled,
        visibility = ElementVisibility { !it.preferences.get(NsClientRawFromSecondary) }
    ),
    NsClientNotificationsFromAlarms("ns_alarms", false, KeysStrings.pref_title_ns_notifications_from_alarms, calculatedDefaultValue = true),
    NsClientNotificationsFromAnnouncements("ns_announcements", false, KeysStrings.pref_title_ns_notifications_from_announcements, calculatedDefaultValue = true),
    NsClientUseCellular("ns_cellular", true, KeysStrings.pref_title_ns_use_cellular),
    // Android only. `ReceiverDelegate` reads this in shared code, but the clause it sits in also
    // needs `ev.roaming`, and neither other shell can ever report that: iOS publishes no roaming
    // state at all, and desktop calls every link wifi on purpose so these preferences stay out of
    // the decision. Both say so in their own KDoc. So the row is a control with nothing behind it.
    NsClientUseRoaming("ns_allow_roaming", true, KeysStrings.pref_title_ns_use_roaming, dependency = NsClientUseCellular, platforms = AppPlatform.ANDROID_ONLY),
    NsClientUseWifi("ns_wifi", true, KeysStrings.pref_title_ns_use_wifi),
    NsClientUseOnBattery("ns_battery", true, KeysStrings.pref_title_ns_use_on_battery),
    NsClientUseOnCharging("ns_charging", true, KeysStrings.pref_title_ns_use_on_charging),
    NsClientLogAppStart("ns_log_app_started_event", false, KeysStrings.pref_title_ns_log_app_start, calculatedDefaultValue = true),
    NsClientCreateAnnouncementsFromErrors("ns_create_announcements_from_errors", false, KeysStrings.pref_title_ns_create_announcements_from_errors, calculatedDefaultValue = true, showInNsClientMode = false),
    NsClientCreateAnnouncementsFromCarbsReq("ns_create_announcements_from_carbs_req", false, KeysStrings.pref_title_ns_create_announcements_from_carbs_req, calculatedDefaultValue = true, showInNsClientMode = false),
    NsClientSlowSync("ns_sync_slow", false, KeysStrings.pref_title_ns_slow_sync),
    // Client control and hardened mode both ride the WebSocket, so simple mode and hardened mode keep it on.
    NsClient3UseWs("ns_use_ws", true, KeysStrings.pref_title_ns_use_ws, KeysStrings.pref_summary_ns_use_ws, defaultedBySM = true, defaultedByHardenedMode = true),
    NsClientSyncFullCareportalNoteText(
        key = "ns_sync_full_careportal_note_text",
        defaultValue = true,
        title = KeysStrings.pref_title_ns_sync_full_careportal_note_text,
        summary = KeysStrings.pref_summary_ns_sync_full_careportal_note_text,
        showInNsClientMode = false,
        showInPumpControlMode = false,
        exportable = false
    ),
    // Shown as "v3 style only" (2026-10-22, per explicit request), so it is not mixed up with upstream's Read-only client
    // role, which is set on the master. The stored name stays ns_read_only_client, so phones keep their setting.
    // Client only. For a master with no remote control (a 3.4-based one): no "master unreachable" warning and
    // no reachability probes. Editing stays off, as on any unpaired client.
    NsClientReadOnlyClient(
        "ns_read_only_client", false,
        KeysStrings.pref_title_ns_read_only_client, KeysStrings.pref_summary_ns_read_only_client,
        showInApsMode = false, showInPumpControlMode = false
    ),
    // "Watch only" (2026-12-02, per explicit request), under "v3 style only". Nothing leaves this client: no Nightscout upload
    // or write, no command, no List code, no SetRole note, no Trio send. It shows what it receives, and a note written by hand
    // is kept on this device only. Read through `watchOnlyClient`, which also needs a client and v3 style only.
    NsClientWatchOnly(
        "ns_watch_only_client", false,
        KeysStrings.pref_title_ns_watch_only_client, KeysStrings.pref_summary_ns_watch_only_client,
        showInApsMode = false, showInPumpControlMode = false, dependency = NsClientReadOnlyClient
    ),
    // The master's "allow client control" switch, and with it hardened mode (see Preferences.hardenedMode).
    // The stored name is still ns_allow_client_control, so stored values, the sync wire and older clients do not change.
    HardenedMode(
        "ns_allow_client_control", false,
        KeysStrings.pref_title_ns_allow_client_control, KeysStrings.pref_summary_ns_allow_client_control,
        // The rich stop/allow-communication switch lives on the Authorized clients screen; it is ALSO exposed in a
        // "Remote control" category on the NSCv3 settings screen (NSClientV3Plugin.getPreferenceScreenContent) so it
        // is reachable from search. Default OFF, but ON in simple mode (resolved in PreferencesImpl.calculatedDefaultValue).
        // Simple mode forces it on (defaultedBySM), so the switch is hidden there. Hidden on a client.
        calculatedDefaultValue = true, defaultedBySM = true, showInNsClientMode = false,
        // Remote control rides the WebSocket — hide the toggle (and its single-item "Remote control" parent category)
        // when WS is off, and on a client where the key is already hidden (so the category never shows empty).
        dependency = NsClient3UseWs, hideParentScreenIfHidden = true,
        // Synced master→client (MasterOnly — the client mirrors, never pushes back) so a paired client knows
        // whether the master is accepting commands and can gate its UI. Published like every other cold key:
        // the stored value, else the computed default. Simple mode is synced too, so the client applies the same
        // simple-mode rule and gets the same answer as the master.
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.MasterOnly)
    ),
    OpenHumansWifiOnly("oh_wifi_only", true, KeysStrings.pref_title_openhumans_wifi_only),
    OpenHumansChargingOnly("oh_charging_only", false, KeysStrings.pref_title_openhumans_charging_only),
    XdripSendStatus("xdrip_send_status", false, KeysStrings.pref_title_xdrip_send_status),
    XdripSendDetailedIob("xdripstatus_detailediob", true, KeysStrings.pref_title_xdrip_send_detailed_iob, KeysStrings.pref_summary_xdrip_send_detailed_iob, defaultedBySM = true, hideParentScreenIfHidden = true),
    XdripSendBgi("xdripstatus_showbgi", true, KeysStrings.pref_title_xdrip_send_bgi, KeysStrings.pref_summary_xdrip_send_bgi, defaultedBySM = true, hideParentScreenIfHidden = true),
    WearControl(key = "wearcontrol", defaultValue = false, title = KeysStrings.pref_title_wear_control, summary = KeysStrings.pref_summary_wear_control),
    WearWizardBg(key = "wearwizard_bg", defaultValue = true, title = KeysStrings.pref_title_wear_wizard_bg, dependency = WearControl, hideParentScreenIfHidden = true),
    WearWizardTt(key = "wearwizard_tt", defaultValue = false, title = KeysStrings.pref_title_wear_wizard_tt, dependency = WearControl, hideParentScreenIfHidden = true),
    WearWizardTrend(key = "wearwizard_trend", defaultValue = false, title = KeysStrings.pref_title_wear_wizard_trend, dependency = WearControl, hideParentScreenIfHidden = true),
    WearWizardCob(key = "wearwizard_cob", defaultValue = true, title = KeysStrings.pref_title_wear_wizard_cob, dependency = WearControl, hideParentScreenIfHidden = true),
    WearWizardIob(key = "wearwizard_iob", defaultValue = true, title = KeysStrings.pref_title_wear_wizard_iob, dependency = WearControl, hideParentScreenIfHidden = true),
    WearCustomWatchfaceAuthorization(key = "wear_custom_watchface_autorization", defaultValue = false, title = KeysStrings.pref_title_wear_custom_watchface_authorization),
    WearNotifyOnSmb(key = "wear_notifySMB", defaultValue = true, title = KeysStrings.pref_title_wear_notify_on_smb, summary = KeysStrings.pref_summary_wear_notify_on_smb),
    WearBroadcastData(key = "wear_broadcast_data", defaultValue = false, title = KeysStrings.pref_title_wear_broadcast_data, summary = KeysStrings.pref_summary_wear_broadcast_data, showInApsMode = false, showInPumpControlMode = false),

    // Same stored name as the old hidden switch. On until the user turns it off.
    FslApplySmoothing("fsl_apply_smoothing", true, KeysStrings.fsl_apply_smoothing_title, KeysStrings.fsl_apply_smoothing_summary),
    // AutoISF fork (2026-11-14, from blaqone's AAPS-autoISF): the 1 minute parabola fit (acce_ISF) on UKF-smoothed readings
    ApsAutoIsfParabolaSmoothed(
        "autoisf_parabola_smoothed",
        false,
        KeysStrings.pref_title_autoisf_parabola_smoothed,
        KeysStrings.pref_summary_autoisf_parabola_smoothed,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),

    SiteRotationManagePump("site_rotation_manage_pump", defaultValue = false, title = KeysStrings.pref_title_site_rotation_manage_pump, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    SiteRotationManageCgm("site_rotation_manage_cgm", defaultValue = false, title = KeysStrings.pref_title_site_rotation_manage_cgm, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),

    // Local to each phone (2026-10-21, per explicit request): a display or phone choice, so a master never changes it.
    ApsAutoIsfMjKotlinButtonsEnabled(
        "autoisf_mj_kotlin_buttons",
        false,
        KeysStrings.pref_title_mj_kotlin_buttons,
        KeysStrings.pref_summary_mj_kotlin_buttons
    ),
    // Local to each phone (2026-10-21, per explicit request): a display or phone choice, so a master never changes it.
    ApsAutoIsfSteroidKotlinButtonEnabled(
        "autoisf_steroid_kotlin_button",
        false,
        KeysStrings.pref_title_steroid_kotlin_button,
        KeysStrings.pref_summary_steroid_kotlin_button
    ),
    // 2026-12-05, per explicit request: while Steroids are ON the steroid profile is Standard tier C, and the usual tier rules run
    // instead of the steroid automations.
    ApsAutoIsfSteroidsUseTierC(
        "autoisf_steroids_use_tier_c",
        true,
        KeysStrings.pref_title_steroids_use_tier_c,
        KeysStrings.pref_summary_steroids_use_tier_c
    ),
    // 2026-10-08: true (default) = loop on every new 1-minute reading (rolling bucket); false = every 5 minutes (grid pinned).
    ApsAutoIsfLoopEveryMinute(
        "autoisf_loop_every_minute",
        true,
        KeysStrings.pref_title_loop_every_minute,
        KeysStrings.pref_summary_loop_every_minute,
        defaultedBySM = true,
        sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)
    ),
    // On by default (2026-10-20, per explicit request): a read-only or unpaired client never gets the master's value, so
    // Windows and iPhone clients never showed the row.
    // Local to each phone (2026-10-21, per explicit request): a display or phone choice, so a master never changes it.
    ApsAutoIsfShowInsulinTotals(
        "autoisf_show_insulin_totals",
        true,
        KeysStrings.pref_title_show_insulin_totals,
        KeysStrings.pref_summary_show_insulin_totals
    ),
    // Steps arrow (2026-10-30, per explicit request): for SMBs whose loop result has no "StepCut=" (v3 masters before
    // aisf321UK_1216), work the direct step cuts out of the reason text instead. On by default. Local to each device.
    ApsAutoIsfStepCutFromOldReasons(
        "autoisf_step_cut_old_reasons",
        true,
        KeysStrings.pref_title_step_cut_old_reasons,
        KeysStrings.pref_summary_step_cut_old_reasons
    ),
    // 2026-10-10: the text lines on the graphs (every one but the hypoprediction line). True (default) = shown. List 3 "Clean graph, no
    // text" (TT 5.244) turns it off; it is switched back on here, in Settings.
    // 2026-10-21, per explicit request: whether the automatic clean graph (a long time span or many SMBs) also hides the
    // text lines. The SMB labels and arrows are hidden in any case. Off by default. Local to each device: a display choice.
    ApsAutoIsfAutoCleanGraph(
        "autoisf_auto_clean_graph",
        false,
        KeysStrings.pref_title_auto_clean_graph,
        KeysStrings.pref_summary_auto_clean_graph
    ),
    ApsAutoIsfShowGraphText(
        "show_graph_text_lines",
        true,
        KeysStrings.pref_title_show_graph_text,
        KeysStrings.pref_summary_show_graph_text,
        defaultedBySM = true
    ),
    // Fork: basal drawn upright at the bottom of the BG graph, as in 3426, instead of hanging from the top of the IOB graph.
    // Off by default (the v4 way). A display choice for this phone only.
    OverviewBasalOnBgGraph(
        "overview_basal_on_bg_graph",
        false,
        KeysStrings.pref_title_basal_on_bg_graph,
        KeysStrings.pref_summary_basal_on_bg_graph
    ),
    // Fork (2026-11-19, per explicit request): with basal on the BG graph, leave it off the IOB graph, so IOB and COB get the
    // whole height. Only available while "Basal on the BG graph" is on, so basal never vanishes from both. This phone only.
    OverviewBasalOffIobGraph(
        "overview_basal_off_iob_graph",
        false,
        KeysStrings.pref_title_basal_off_iob_graph,
        KeysStrings.pref_summary_basal_off_iob_graph,
        dependency = OverviewBasalOnBgGraph
    ),
    // Fork (2026-11-19, per explicit request): the columns at the bottom of the BG graph show the insulin delivered in each of
    // the 12 slices of the shown span (as the totals row) instead of basal. Only with basal on the BG graph. This phone only.
    // 2026-11-27, per explicit request: on by default (a phone where it was changed keeps its own setting)
    HideG2G3InSimpleGraphs(
        "hide_g2_g3_in_simple_graphs",
        true,
        TextRef.Named("keys", "hide_g2_g3_in_simple_graphs_title"),
        TextRef.Named("keys", "hide_g2_g3_in_simple_graphs_summary"),
        exportable = false
    ),
    // 2026-11-27, per explicit request: the same as HideG2G3InSimpleGraphs, for the "U" (upstream) graph mode. This phone only.
    HideG2G4InUpstreamGraphs(
        "hide_g2_g4_in_upstream_graphs",
        true,
        TextRef.Named("keys", "hide_g2_g4_in_upstream_graphs_title"),
        TextRef.Named("keys", "hide_g2_g4_in_upstream_graphs_summary"),
        exportable = false
    ),
    OverviewInsulinTotalColumns(
        "overview_insulin_total_columns",
        false,
        KeysStrings.pref_title_insulin_total_columns,
        KeysStrings.pref_summary_insulin_total_columns,
        dependency = OverviewBasalOnBgGraph
    ),
    VirtualShowStepText(
        "virtual_show_step_text",
        true,
        TextRef.Named("keys", "pref_title_virtual_step_text"),
        TextRef.Named("keys", "pref_summary_virtual_step_text"),
        showInNsClientMode = false,
        showInPumpControlMode = false
    ),
    // Local to each phone (2026-10-21, per explicit request): a display or phone choice, so a master never changes it.
    AutomationCodedLocationsEnabled(
        "automation_coded_locations",
        true,
        KeysStrings.pref_title_coded_locations,
        KeysStrings.pref_summary_coded_locations
    ),

    ;

}
