package app.aaps.core.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey

enum class StringNonKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean = true
) : StringNonPreferenceKey {

    NsClientSimulatorBgReplayRecovery("nsclient_simulator_bg_replay_recovery", "", exportable = false),
    /** This phone's battery discharge start as "time:percent" (UploaderBatteryEstimate.unpluggedSnapshot), kept over restarts (2026-11-25). */
    UploaderBatteryUnplugged("uploader_battery_unplugged", "", exportable = false),
    // The last profile-store identity that was ignored, so its notification is posted once (2026-11-08).
    NsClientProfileOwnerLastIgnored("nsclient_profile_owner_last_ignored", "", exportable = false),
    NsClientSimulatorBgReplayUploadSkips("nsclient_simulator_bg_replay_upload_skips", "{}", exportable = false),
    NsClientSimulatorBgReplayUploads("nsclient_simulator_bg_replay_uploads", "[]", exportable = false),
    QuickWizard(key = "QuickWizard", defaultValue = "[]"),
    /** The build (version and commit) the agreed switches were last set for, see `BuildDefaultsReset`. */
    DefaultsResetBuild(key = "defaults_reset_build", defaultValue = "", exportable = false),
    /** One-time initialization/migration marker for Virtual and Client switches. */
    DefaultsResetVersion(key = "defaults_reset_version", defaultValue = "", exportable = false),
    WearCwfWatchfaceName(key = "wear_cwf_watchface_name", defaultValue = ""),
    WearCwfAuthorVersion(key = "wear_cwf_author_version", defaultValue = ""),
    WearCwfFileName(key = "wear_cwf_filename", defaultValue = ""),
    BolusInfoStorage(key = "key_bolus_storage", defaultValue = ""),
    ActivePumpType(key = "active_pump_type", defaultValue = ""),
    ActivePumpSerialNumber(key = "active_pump_serial_number", defaultValue = ""),
    SmsOtpSecret("smscommunicator_otp_secret", defaultValue = ""),
    TotalBaseBasal("TBB", defaultValue = "10.00"),
    MirroredAutoIsfSettings("mirrored_autoisf_settings", defaultValue = "", exportable = false),
    InstallerArchiveFolders("installer_archive_folders", "", exportable = false),
    ClientGraphMasterTimeZone("client_graph_master_time_zone", "", exportable = false),
    /** The master's last free storage, "timestamp;GB", so it survives a restart (2026-11-15, see MasterGraphTime). */
    ClientMasterFreeStorage("client_master_free_storage", "", exportable = false),
    /** HP1 override SMBs of the last 2 h, "time:units;..." (2026-11-15, see DetermineBasalAutoISF.hp1Override). */
    ApsAutoIsfHp1OverrideLog("autoisf_hp1_override_log", "", exportable = false),
    LiveStepsHistory("live_steps_history", defaultValue = "[]", exportable = false),
    // The Standard tier A role from before MJ active / MJ2 set it to the Low tier C profile (2026-12-04, per explicit request),
    // as "=" + the old value, so an empty role can be put back too. Empty while MJ does not hold it. The loop phone only.
    ApsAutoIsfStandardTierAOwnName("autoisf_standard_tier_a_own_name", "", exportable = false),
    // Full SMS text of AutoISF CarePortal notes, by note time, kept on this phone only (2026-11-09, see NoteSmsTexts)
    CarePortalNoteSmsTexts("careportal_note_sms_texts", defaultValue = "{}", exportable = false),
    // The bolus calculator's meal type (a CarbsType name) from the last confirmed meal calculation, so the next run
    // starts on it like the remembered ticks (2026-11-12, per explicit request). An unknown name reads as BREAD.
    WizardCarbsType("wizard_carbs_type", defaultValue = "BREAD"),
    /** Carb-split and protein/fat parts still waiting, as JSON, so they survive a restart (2026-11-22, see PendingFollowUps). */
    ApsAutoIsfPendingFollowUpDoses("autoisf_pending_follow_up_doses", "", exportable = false),
    /** The phone's 5-minute step bins as "bin:count,...", so S30/S60/S180 survive an app restart (2026-12-12). This phone only. */
    PhoneStepBins("phone_step_bins", "", exportable = false),
}
