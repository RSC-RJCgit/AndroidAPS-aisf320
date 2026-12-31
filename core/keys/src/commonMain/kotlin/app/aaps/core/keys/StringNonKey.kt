package app.aaps.core.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.SyncChannel
import app.aaps.core.keys.interfaces.SyncDirection
import app.aaps.core.keys.interfaces.SyncSpec

enum class StringNonKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean = true,
    override val sync: SyncSpec? = null
) : StringNonPreferenceKey {

    ImportRestoreBaseline("import_restore_baseline", "{}", exportable = false),
    TrioSimulatorReceipts("trio_simulator_receipts", "{}", exportable = false),
    TrioSimulatorOverride("trio_simulator_override", "", exportable = false),
    /** The build (version and commit) the switch defaults were last reset for, see `BuildDefaultsReset`. */
    DefaultsResetBuild("defaults_reset_build", "", exportable = false),
    /**
     * Whether this phone uses the fork's built-in settings (2026-11-01, per explicit request): "" not asked yet, "on" or
     * "off". Each phone answers for itself, so it is never exported. See `BuiltInSettings`.
     */
    BuiltInSettingsChoice("built_in_settings_choice", "", exportable = false),
    /** The build on which this phone last answered the built-in settings question. */
    BuiltInSettingsPromptBuild("built_in_settings_prompt_build", "", exportable = false),
    /** iOS: the RileyLink used for the background heartbeat (its Bluetooth identifier). This phone's own device, so not exported. */
    IosRileyLinkId("ios_rileylink_id", "", exportable = false),
    /** Current heartbeat reception and audio state for this iPhone's overview. */
    IosHeartbeatOverviewStatus("ios_heartbeat_overview_status", "", exportable = false),
    /**
     * iOS (2026-10-24): devices found by the last look for other heartbeat devices, one per line as "identifier<TAB>label",
     * strongest signal first. Filled by `IosRileyLinkHeartbeat`, shown in [StringKey.IosHeartbeatCheckDevice].
     */
    IosHeartbeatSeen("ios_heartbeat_seen", "", exportable = false),
    /** iOS: devices that passed the check, one per line as "identifier<TAB>name", in the order they passed. Tried in that order. */
    IosHeartbeatBackups("ios_heartbeat_backups", "", exportable = false),
    /** iOS: identifiers of devices that failed the check, one per line. They are not shown again. */
    IosHeartbeatRejected("ios_heartbeat_rejected", "", exportable = false),

    QuickWizard(key = "QuickWizard", defaultValue = "[]", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    WearCwfWatchfaceName(key = "wear_cwf_watchface_name", defaultValue = ""),
    WearCwfAuthorVersion(key = "wear_cwf_author_version", defaultValue = ""),
    WearCwfFileName(key = "wear_cwf_filename", defaultValue = ""),
    // Short lived caches of what is in flight to the pump, and deliberately NOT exportable: they
    // belong to this install and this pump, and another phone's pending boluses landing here would be
    // matched against this pump's history. They still survive a restart - that is the preference
    // store, which `exportable` has nothing to do with.
    BolusInfoStorage(key = "key_bolus_storage", defaultValue = "", exportable = false),
    /**
     * Which pump this phone is currently paired with. NOT exportable, and this is the flag that
     * decides whether a pump keeps delivering after an import.
     *
     * `PumpSyncImplementation.verifyPumpIdentification` compares these two against the live pump.
     * They are core-enum keys owned by no plugin, so an owner-based rule classifies them as ordinary
     * settings and would write them even when the user asked to keep their pump configuration. The
     * live pump then fails the comparison and the import calls `connectNewPump()`, which writes a
     * stop for the running temporary basal AND the running extended bolus and clears the identity -
     * on a healthy, unchanged pump.
     *
     * Restoring them from a file can never be right: they describe the hardware in this user's hand,
     * which the file cannot know about.
     */
    ActivePumpType(key = "active_pump_type", defaultValue = "", exportable = false),
    ActivePumpSerialNumber(key = "active_pump_serial_number", defaultValue = "", exportable = false),
    SmsOtpSecret("smscommunicator_otp_secret", defaultValue = ""),
    TotalBaseBasal("TBB", defaultValue = "10.00"),
    // New key names because the format changed from XStream XML to JSON. Renaming rather than
    // detecting the old format means the new code simply finds nothing and starts empty, instead of
    // parsing hostile-shaped input in the path that records delivered insulin. The old
    // `pump_sync_storage_bolus` / `pump_sync_storage_tbr` values are left behind as orphans for the
    // import trash sweep (4.1 decision 4) to remove.
    // Not exportable, for the same reason as BolusInfoStorage above.
    PumpCommonBolusStorage(key = "pump_sync_storage_bolus_json", defaultValue = "", exportable = false),
    PumpCommonTbrStorage(key = "pump_sync_storage_tbr_json", defaultValue = "", exportable = false),
    TempTargetPresets(key = "temp_target_presets", defaultValue = "[]", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    SceneDefinitions(key = "scene_definitions", defaultValue = "[]", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    /**
     * WHICH scene is running right now, as opposed to [SceneDefinitions] above, which is the list the
     * user configured. The definitions are a setting and travel with an export; this is runtime
     * state and does not - it is published on the hot channel (`RunningConfiguration.hotKeys`), and
     * another phone's "currently active" is meaningless here.
     */
    ActiveScene(key = "active_scene", defaultValue = "", exportable = false),
    /**
     * The running "time to eat" timer (`EatReminder`), as JSON, or empty. Runtime state like [ActiveScene]: kept
     * so the timer survives a restart, published on the hot channel so clients show it, never exported.
     */
    EatReminder(key = "eat_reminder", defaultValue = "", exportable = false),

    // Whole local profile list as one JSON document: {"lastChange": <ms>, "profiles": [ … ]}.
    // One key means one atomic apply and one last-writer-wins unit, which is what makes the profile
    // list safe to sync. The older per-profile keys (ProfileComposedStringKey / ProfileComposedBooleanKey /
    // ProfileIntKey.AmountOfProfiles) are still read as a fallback and are deliberately NOT deleted, so a
    // downgrade to an older build still finds its profiles. See ProfileRepositoryImpl.
    LocalProfileData(key = "local_profile_data", defaultValue = "", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),

    // Standalone Automation runtime. In core/keys (not the automation module) so the client→master
    // sync publisher/receiver in :plugins:sync can observe it without an inter-module dependency.
    AutomationEvents(key = "AUTOMATION_EVENTS", defaultValue = "", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    // Current automation state values and their allowed lists. Local to the loop phone.
    AutomationCurrentStates(key = "automation_state_service", defaultValue = "{}"),
    AutomationStateValues(key = "automation_state_values", defaultValue = "{}"),
    CodedLocationStates(key = "coded_location_states", defaultValue = "", exportable = false),
    // Saved review of native automations whose names are close to a coded AutoISF name.
    // The value is a JSON object of title to allowed (true or false). A missing title is not reviewed yet.
    CodedAutomationDecisions(key = "automation_coded_decisions", defaultValue = ""),
    QuickLaunchActions(key = "quick_launch_actions", defaultValue = "[{\"type\":\"bolus_wizard\"},{\"type\":\"plugin\",\"id\":\"NSClientSourcePlugin\"},{\"type\":\"quick_launch_config\"}]"),
    QuickLaunchCatalogOrder("quick_launch_catalog_order", "", exportable = false),
    ManageItemOrder("manage_item_order", "", exportable = false),
    TreatmentItemOrder("treatment_item_order", "", exportable = false),
    InsulinConfiguration("insulin_configuration", "{}", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    // Fork: the insulin a read-only client chose in Insulin settings (one ICfg as JSON, "" = none). This phone only, never
    // synced: it stamps the master's records that arrive with no insulin (a v3 master sends none).
    ReadOnlyClientInsulin(key = "read_only_client_insulin", defaultValue = ""),
    ComposeGraphConfig("compose_graphconfig", ""),
    // The Simple graph heights the pencil set (2026-12-03, per explicit request), JSON {"bg":200,"iob":150,...}. This device only.
    ComposeSimpleGraphHeights("compose_simple_graph_heights", "", exportable = false),
    // The graph heights the pencil set per screen mode (2026-12-04, per explicit request): portrait, wide and split landscape,
    // each normal and large. JSON, see GraphHeightsByMode. This device only.
    ComposeGraphHeightsByMode("compose_graph_heights_by_mode", "", exportable = false),
    // The tab the Statistics screen opens on: the last one used (per-device UI state, not a user-facing preference)
    StatsTab(key = "stats_tab", defaultValue = "", exportable = false),
    // Version and commit objectives were last checked at, so an install or update can say what they limit. Local only.
    ObjectivesLastCheckedVersion(key = "objectives_last_checked_version", defaultValue = "", exportable = false),
    // The last searches made in the overview search bar, newest first, as a JSON array of strings.
    // Per-device UI state like [StatsTab]: not exported and not synced, so a shared backup does not carry it.
    SearchHistory(key = "search_history", defaultValue = "[]", exportable = false),

    // Synthetic mirror of the active plugin per single-select category (value = plugin pluginId, defaults to
    // javaClass.simpleName). Bidirectional for APS/SENSITIVITY/SMOOTHING/CALIBRATION (a client may switch the
    // master's selection, gated on master reachability); generated-only for PUMP/BGSOURCE.
    // exportable=false: regenerated on start from ConfigBuilderEnabled (which carries selection in backups).
    // Reached only via ConfigBuilderImpl.activePluginKey(PluginType) (the exhaustive-when SSOT).
    ActivePluginAps("active_plugin_aps", "", exportable = false, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ActivePluginSensitivity("active_plugin_sensitivity", "", exportable = false, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ActivePluginSmoothing("active_plugin_smoothing", "", exportable = false, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ActivePluginCalibration("active_plugin_calibration", "", exportable = false, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ActivePluginPump("active_plugin_pump", "", exportable = false),
    ActivePluginBgSource("active_plugin_bgsource", "", exportable = false),

    // The CGM app catalog fetched from the versions branch, kept while it is newer than the bundled one. Downloaded
    // data, not a setting, so not exportable: another phone fetches its own.
    CgmAppCatalog(key = "cgm_app_catalog", defaultValue = "", exportable = false),
    NotificationReaderDedupState(key = "notification_reader_dedup_state", defaultValue = ""),

    // Google Drive settings (internal, no preferences UI)
    @Deprecated("fix")
    GoogleDriveStorageType(key = "google_drive_storage_type", defaultValue = "local"),
    GoogleDriveFolderId(key = "google_drive_folder_id", defaultValue = ""),
    GoogleDriveRefreshToken(key = "google_drive_refresh_token", defaultValue = ""),

    // NSCv3 client-control pairing (excluded from export — secrets / monotonic state)
    NsClientControlAuthorizedClients(key = "nsclient_control_authorized_clients", defaultValue = "[]", exportable = false),
    NsClientControlOwnInstallId(key = "nsclient_control_own_install_id", defaultValue = "", exportable = false),
    NsClientControlMasterInstallId(key = "nsclient_control_master_install_id", defaultValue = "", exportable = false),
    NsClientControlClientId(key = "nsclient_control_client_id", defaultValue = "", exportable = false),
    NsClientControlMasterSecretEnc(key = "nsclient_control_master_secret_enc", defaultValue = "", exportable = false),
    // Client: this phone's role on the master (ClientRole name), read from the master's roster. Empty = not known
    // yet (just paired); the client then shows as little as ReadOnly until the roster arrives. Cleared on unpair.
    NsClientControlRole(key = "nsclient_control_role", defaultValue = "", exportable = false),
    // Client: the secret before the key exchange replaced it, wrapped like the current one. Kept only to check answers
    // the master signed before it took the new secret; dropped at the first answer signed with the new one.
    NsClientControlPreviousSecretEnc(key = "nsclient_control_previous_secret_enc", defaultValue = "", exportable = false),
    // Client: the key exchange started by the last hello. The public key (not secret) and the private key, wrapped.
    NsClientControlKeyExchangePublic(key = "nsclient_control_key_exchange_public", defaultValue = "", exportable = false),
    NsClientControlKeyExchangePrivateEnc(key = "nsclient_control_key_exchange_private_enc", defaultValue = "", exportable = false),
    // Master: its key for signing the settings docs (MasterSigningKey). The public key (not secret) and the private key,
    // wrapped. Not exported: a new phone makes its own, and its clients pair again anyway.
    NsClientControlSigningPublic(key = "nsclient_control_signing_public", defaultValue = "", exportable = false),
    NsClientControlSigningPrivateEnc(key = "nsclient_control_signing_private_enc", defaultValue = "", exportable = false),
    // Client: the master's public key for its settings docs (MasterDocVerifier), from a pong or the QR code, and the
    // Nightscout address it belongs to: with another address it is not used.
    NsClientControlMasterSigningKey(key = "nsclient_control_master_signing_key", defaultValue = "", exportable = false),
    NsClientControlMasterSigningKeyUrl(key = "nsclient_control_master_signing_key_url", defaultValue = "", exportable = false),
    // The alerts the user silenced, and until when (Alerts). The key keeps its first name. Kept so a restart does not ring them before
    // the silence ends. Not exportable: the alerts belong to this install and its pump.
    AlertSilences(key = "pump_alert_silences", defaultValue = "[]", exportable = false),
    // What the user chose for each kind of alert on this phone (Alerts): Silent or Off by kind id, Ring is not stored.
    // Exported with this phone's settings; not synced, because each phone decides whether it rings.
    AlertChoices(key = "alert_choices", defaultValue = "{}", exportable = true),
    // The alert kinds paused on this phone (Alerts.pause), kind id to the end of the pause. Not exportable and not
    // synced: a pause belongs to this phone and this moment.
    AlertPauses(key = "alert_pauses", defaultValue = "{}", exportable = false),
    // The sound the user chose for each kind of alert on this phone (Alerts.setSound), by kind id. Exported with this
    // phone's settings; not synced, because each phone decides how it rings.
    AlertSounds(key = "alert_sounds", defaultValue = "{}", exportable = true),
    // The BG alarm silences given for every phone that hold now (SharedSilence, step 2f), a JSON list. The master
    // writes it and sends it in its hot status doc; a client keeps the master's copy. Not exported: it belongs to
    // this moment.
    AlertSharedSilences(key = "alert_shared_silences", defaultValue = "[]", exportable = false),
    // The alerts booked to ring at a time (Alerts.schedule), so one booked before the process ended still rings. Not
    // exportable: a booking belongs to this phone and this moment.
    AlertBookings(key = "alert_bookings", defaultValue = "[]", exportable = false),
    // The user's own BG rules (BgAlarmRules), a JSON list. One list for every phone, so a silence given everywhere is
    // for the same alarm (step 2f): set on the master or by an Admin client (Bidirectional, the master decides last
    // writer wins) and synced to every phone; exported with the master's settings. Empty: never set, so the default
    // rules (`BgAlarmRules.DEFAULT`, decided 2026-11-26); "[]" is a list the user emptied, which stays empty.
    BgAlarmRules(key = "bg_alarm_rules", defaultValue = "", exportable = true, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    // The optional permissions the user declined with "Not now" on this phone (PermissionGroup.optional), the
    // permission names one per line. Such a one no longer opens the permissions sheet by itself. Not exportable and not
    // synced: a permission belongs to this phone.
    PermissionsDeclined(key = "permissions_declined", defaultValue = "", exportable = false),

    // Source profile units for Trio status conversion, scoped to its Nightscout URL and profile start time.
    NsClientTrioProfileUnits(key = "nsclient_trio_profile_units", defaultValue = "", exportable = false),
    NsClientTrioIobHistory(key = "nsclient_trio_iob_history", defaultValue = "", exportable = false),
    /**
     * What Trio uploads so it can be reached by a remote command (2026-10-29): device token, app, team and its override
     * presets, scoped to the Nightscout URL it came from. Read again with each Trio profile, so not exported.
     */
    NsClientTrioPushInfo(key = "nsclient_trio_push_info", defaultValue = "", exportable = false),
    // The last profile-store identity that was ignored, so its notification is posted once (2026-11-08).
    NsClientProfileOwnerLastIgnored(key = "nsclient_profile_owner_last_ignored", defaultValue = "", exportable = false),
    SettingsMasterPasswordSecret(key = "settings_master_password_secret", defaultValue = "", exportable = false),

    // Role names saved before a stuck-high tier C escalation. Local only.
    /**
     * The rung the roles sat on before the day tier B floor raised them, as text ("0" for tier A). The revert reads the
     * rung and puts back the names the coded profile settings hold for it now, so re-picking a coded profile cannot
     * leave the revert pointing at a profile you replaced (2026-12-24, per explicit request). It held a profile name
     * before that; a value that is not a number is read as no rung recorded.
     *
     * The stored key still says "prev_standard" so the preference schema does not change. ApsAutoIsfDayTierBFloorPrevLow
     * and ApsAutoIsfStuckHighPrevLow are no longer written; retiring them means removing their schema lines too.
     */
    ApsAutoIsfDayTierBFloorPrevRung(key = "autoisf_day_tier_b_floor_prev_standard", defaultValue = "", exportable = false),

    /** The rung the roles sat on before the stuck high escalation, as text. See [ApsAutoIsfDayTierBFloorPrevRung]. */
    ApsAutoIsfStuckHighPrevRung(key = "autoisf_stuck_high_prev_standard", defaultValue = "", exportable = false),
    ApsAutoIsfDayTierBFloorPrevLow(key = "autoisf_day_tier_b_floor_prev_low", defaultValue = "", exportable = false),
    ApsAutoIsfStuckHighPrevLow(key = "autoisf_stuck_high_prev_low", defaultValue = "", exportable = false),
    // 2026-12-14, per explicit request: the Low profile the night floor switch replaced. The tier rules use it while that
    // switch runs. Local only.
    ApsAutoIsfNightFloorFrom(key = "autoisf_night_floor_from", defaultValue = "", exportable = false),
    // The Standard tier A profile from before MJ active / MJ2 set it to the Low tier C profile (2026-12-04, per explicit request).
    // Empty while MJ does not hold it. The loop phone only.
    ApsAutoIsfStandardTierAOwnName(key = "autoisf_standard_tier_a_own_name", defaultValue = "", exportable = false),

    // Profile used when the phone battery is at 1% or below. Local only.
    ApsAutoIsfSafetyProfileName(key = "autoisf_safety_profile_name", defaultValue = "Current Profile50", exportable = false),

    // Full SMS text of AutoISF CarePortal notes, by note time, kept on this phone only (2026-11-09, see NoteSmsTexts)
    CarePortalNoteSmsTexts(key = "careportal_note_sms_texts", defaultValue = "{}", exportable = false),
    InstallerArchiveFolders("installer_archive_folders", "", exportable = false),
    ClientGraphMasterTimeZone(key = "client_graph_master_time_zone", defaultValue = "", exportable = false),
    /** The master's last free storage, "timestamp;GB", so it survives a restart (2026-11-15, see MasterFreeStorage). */
    ClientMasterFreeStorage(key = "client_master_free_storage", defaultValue = "", exportable = false),
    /** HP1 override SMBs of the last 2 h, "time:units;..." (2026-11-15, see hp1OverrideDose in DetermineBasalAutoISF). */
    ApsAutoIsfHp1OverrideLog(key = "autoisf_hp1_override_log", defaultValue = "", exportable = false),
    /**
     * The bolus calculator's meal type (a CarbsType name) from the last confirmed meal calculation, so the next run starts
     * on it like the remembered ticks (2026-11-12, per explicit request). An unknown name reads as BREAD.
     */
    WizardCarbsType("wizard_carbs_type", "BREAD"),
    /** Protein/fat, carb split and delayed bolus checks still waiting, as JSON, so they survive a restart (2026-11-22, see PendingFollowUps). */
    WizardPendingFollowUps("wizard_pending_follow_ups", "", exportable = false),
    /**
     * The Standard/Low roles in force when ActivityProf50 moved to Tier A Low (2026-11-25, per explicit request, same as 3426),
     * put back by ActivityOff. A non-blank Standard means the Activity drop is active. Saved, so a restart does not leave Tier A.
     */
    /**
     * The rung the roles sat on before the activity drop to tier A Low, as text; blank means no drop is running, which is
     * still how the drop is detected. See [ApsAutoIsfDayTierBFloorPrevRung] for why a rung and not a name.
     * ApsAutoIsfActivityPrevLowRole is no longer written.
     */
    ApsAutoIsfActivityPrevRung("autoisf_activity_prev_standard_role", "", exportable = false),
    ApsAutoIsfActivityPrevLowRole("autoisf_activity_prev_low_role", "", exportable = false),
    /**
     * The exact profile that ran when Set50 fired (2026-11-28, per explicit request): a Steroid tier profile, or the Standard-role
     * profile of any tier (B included). The end of the 50% resumes this one, not whatever the Standard role is by then. Blank when
     * neither ran. Goes with ApsAutoIsfSet50FromStandardAt. Local only.
     */
    ApsAutoIsfSet50ResumeProfile("autoisf_set50_resume_profile", "", exportable = false),
    /**
     * Steroid two-tier drop (2026-11-29, per explicit request): the Steroid profile that ran when a Tier A reset dropped it two
     * tiers (e.g. Steroid190 -> Steroid130), and the profile it dropped to. The Usual2 conditions put the saved one back. Blank
     * when no drop is pending. Local only.
     */
    ApsAutoIsfSteroidDropResumeProfile("autoisf_steroid_drop_resume_profile", "", exportable = false),
    ApsAutoIsfSteroidDropProfile("autoisf_steroid_drop_profile", "", exportable = false),
    /** The Standard tier C name from before Steroids ON, put back at Steroids Off (see ApsAutoIsfSteroidsUseTierC, 2026-12-05). */
    ApsAutoIsfSteroidTierCSaved("autoisf_steroid_tier_c_saved", "", exportable = false),
    /** This phone's battery discharge start as "time:percent" (UploaderBatteryEstimate.unpluggedSnapshot), kept over restarts (2026-11-25). */
    UploaderBatteryUnplugged("uploader_battery_unplugged", "", exportable = false),
    /** The phone's 5-minute step bins as "bin:count,...", so S30/S60/S180 survive an app restart (2026-12-12). This phone only. */
    PhoneStepBins("phone_step_bins", "", exportable = false),
    /**
     * The graph mode you picked yourself (2026-12-31, per explicit request): "S", "U", "D", or "" before the first pick. The
     * overview comes back to it when it opens, so the mode survives a restart. The wide landscape layout still opens in
     * Detailed (see `rememberGraphDisplayPreferences`), and it does not write over this, so your pick comes back when you
     * leave that layout. This phone only.
     */
    ApsAutoIsfGraphModeChosen("autoisf_graph_mode_chosen", "", exportable = false),

}
