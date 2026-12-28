package app.aaps.core.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.StringPreferenceKey

enum class StringKey(
    override val key: String,
    override val defaultValue: String,
    override val defaultedBySM: Boolean = false,
    override val showInApsMode: Boolean = true,
    override val showInNsClientMode: Boolean = true,
    override val showInPumpControlMode: Boolean = true,
    override val dependency: BooleanPreferenceKey? = null,
    override val negativeDependency: BooleanPreferenceKey? = null,
    override val hideParentScreenIfHidden: Boolean = false,
    override val isPassword: Boolean = false,
    override val isPin: Boolean = false,
    override val exportable: Boolean = true
) : StringPreferenceKey {

    GeneralUnits("units", "mg/dl"),
    GeneralLanguage("language", "default", defaultedBySM = true),
    GeneralPatientName("patient_name", ""),
    GeneralSkin("skin", ""),
    GeneralDarkMode("use_dark_mode", "dark", defaultedBySM = true),

    AapsDirectoryUri("aaps_directory", "", exportable = false),

    ProtectionMasterPassword("master_password", "", isPassword = true),
    ProtectionSettingsPassword("settings_password", "", isPassword = true),
    ProtectionSettingsPin("settings_pin", "", isPin = true),
    ProtectionApplicationPassword("application_password", "", isPassword = true),
    ProtectionApplicationPin("application_pin", "", isPin = true),
    ProtectionBolusPassword("bolus_password", "", isPassword = true),
    ProtectionBolusPin("bolus_pin", "", isPin = true),

    OverviewCopySettingsFromNs(key = "statuslights_copy_ns", "", dependency = BooleanKey.OverviewShowStatusLights),

    SafetyAge("age", "adult"),
    MaintenanceEmail("maintenance_logs_email", "logs@aaps.app", defaultedBySM = true),
    MaintenanceIdentification("email_for_crash_report", ""),
    AutomationLocation("location", "PASSIVE", hideParentScreenIfHidden = true),
    // Format: label|@latitude,longitude OR postal address|radius metres|arrival note|exit note|cooldown minutes.
    // A dash disables an unused slot. Street-address slots are resolved by Android's geocoder and cached.
    AutomationLocationSmsNumbers("automation_location_sms_numbers", "+61411600285", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    // Build.MODEL of the one phone allowed to send coded-location SMS / CarePortal notes / AnyDesk.
    // Blank = nobody sends. A phone whose model does not match does not notify. List2 / Settings write this.
    AutomationLocationSmsDeviceModel("automation_location_sms_device_model", "", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAirport1("automation_airport_1", "Adelaide Airport|@-34.945000,138.530556|1500|AptAd||90", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAirport2("automation_airport_2", "Sydney Airport|@-33.946111,151.177222|1500|AptSy||90", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAirport3("automation_airport_3", "Dubai International Airport|@25.252778,55.364444|2000|AptDb||90", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAirport4("automation_airport_4", "Melbourne Airport|@-37.673333,144.843333|1500|AptMb||90", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAirport5("automation_airport_5", "Brisbane Airport|@-27.384167,153.117500|1500|AptBn||90", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAddress1("automation_address_1", "Home|5 Rockness Court, Woodforde SA 5072, Australia|150|HmEnt|HmLve|30", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAddress2("automation_address_2", "Netball|155 Railway Terrace, Keswick Terminal SA 5035, Australia|200|NblAr|NblLv|30", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAddress3("automation_address_3", "Cheer|5 McInnes Street, Ridleyton SA 5008, Australia|150|ChrAr|ChrLv|30", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAddress4("automation_address_4", "-", dependency = BooleanKey.AutomationCodedLocationsEnabled),
    AutomationAddress5("automation_address_5", "-", dependency = BooleanKey.AutomationCodedLocationsEnabled),

    SmsAllowedNumbers("smscommunicator_allowednumbers", ""),
    SmsBattAlertNumbers("smscommunicator_battalertnumbers", ""),
    SmsBroadcastExcludeNumbers("smscommunicator_broadcastexcludenumbers", ""),
    SmsGentleHypoAlertNumbers("smscommunicator_gentlehypoalertnumbers", ""),
    SmsAlarmHypo1Numbers("smscommunicator_alarmhypo1numbers", ""),
    SmsAlarmHypo2Numbers("smscommunicator_alarmhypo2numbers", ""),
    SmsTest3Numbers("smscommunicator_test3numbers", ""),
    SmsPod2Numbers("smscommunicator_pod2numbers", ""),
    SmsDeadPodNumbers("smscommunicator_deadpodnumbers", ""),
    SmsConnectPodNumbers("smscommunicator_connectpodnumbers", ""),
    SmsOtpPassword("smscommunicator_otp_password", "", dependency = BooleanKey.SmsAllowRemoteCommands, isPassword = true),

    VirtualPumpType("virtualpump_type", "Generic AAPS"),

    ClientGraphManualUtcOffset("client_graph_manual_utc_offset", "", showInPumpControlMode = false),
    NsClientUrl("nsclientinternal_url", ""),
    NsClientApiSecret("nsclientinternal_api_secret", "", isPassword = true),
    NsClientWifiSsids("ns_wifi_ssids", "", dependency = BooleanKey.NsClientUseWifi),
    NsClientAccessToken("nsclient_token", "", isPassword = true),
    // Profile-store owner (2026-11-08, per explicit request): this master tags its profile uploads with the ID (made on the
    // first upload when empty); a receiver takes a store only from "accept from" (empty learns the first, "*" takes any).
    NsClientProfileOwnerId("ns_profile_owner_id", ""),
    NsClientProfileAcceptFrom("ns_profile_accept_from", ""),
    NsClientSecondaryUrl("nsclient_secondary_url", ""),
    /** Time zone of the replay source readings when they carry none themselves (2026-11-07, per explicit request) */
    NsClientSimulatorBgReplaySourceTimeZone("nsclient_simulator_bg_replay_source_tz", "Australia/Adelaide"),
    NsClientSecondaryAccessToken("nsclient_secondary_token", "", isPassword = true),
    // Tertiary ("3y") NS site (2026-09-30, per explicit request): a genuinely separate third connection,
    // used only to carry raw BG (from an xDrip/GDH broadcast) out as its own SGV entry -- unrelated to the
    // primary/secondary sync paths and to whatever value AAPS's own smoothing produces.
    NsClientTertiaryUrl("nsclient_tertiary_url", ""),
    NsClientTertiaryAccessToken("nsclient_tertiary_token", "", isPassword = true),

    // Google Drive settings
    GoogleDriveStorageType("google_drive_storage_type", "local"),
    GoogleDriveFolderId("google_drive_folder_id", ""),
    GoogleDriveRefreshToken("google_drive_refresh_token", "", isPassword = true),

    PumpCommonBolusStorage("pump_sync_storage_bolus", ""),
    PumpCommonTbrStorage("pump_sync_storage_tbr", ""),

    // Coded-profile indirection: OpenAPSAutoISFPlugin.kt's ~36 switchProfileIfNeeded() call sites read
    // these instead of any literal profile name, so any locally-named profile can fill either role.
    // Defaults blanked 2026-08-30 at explicit request (removing the old "Current Profile"/"Current
    // ProfileReal" literal defaults, since real installs have long since actively re-picked real names
    // via the profile-selection popup and the literal default text was stale/misleading) -- an unpicked
    // install now shows the popup's normal "nothing selected yet" fallback rather than a name that may
    // not even exist as a real profile.
    ApsAutoIsfStandardProfileName("autoisf_standard_profile_name", ""),
    ApsAutoIsfLowProfileName("autoisf_low_profile_name", ""),
    // Added 2026-08-30 at explicit request: finer-grained tiers WITHIN the Standard/Low roles above, for
    // automations (e.g. MorningRoleSwapHigh/Normal) that want a specific percentage variant rather than
    // just "the" Standard or Low profile. Empty by default -- per explicit request, an unconfigured tier
    // silently falls back to its own base role's profile (see resolveTieredProfileName()) until you
    // actually re-pick a distinct profile for it (extended "Re-pick coded profiles" popup).
    //
    // ApsAutoIsfStandardTierAProfileName (added same day, second pass): a STABLE anchor for the true 100%
    // baseline, deliberately SEPARATE from the mutable ApsAutoIsfStandardProfileName above.
    // ApsAutoIsfStandardProfileName is the live "currently active role" preference -- MorningRoleSwapHigh
    // overwrites it directly when it escalates to Standard110, which means it can no longer answer "what
    // was the real 100% profile" once that's happened. This anchor is written ONLY by
    // showProfileNamesPopup() (mirrored alongside the Standard row there), never by any automation, so it
    // always still holds the user's actual chosen 100% profile regardless of what the active role has
    // since been escalated to. Standard105/110's own fallback, and the Standard ladder's floor rung, both
    // read this instead of the mutable role.
    ApsAutoIsfStandardTierAProfileName("autoisf_standard100_profile_name", ""),
    ApsAutoIsfStandardTierBProfileName("autoisf_standard105_profile_name", ""),
    ApsAutoIsfStandardTierCProfileName("autoisf_standard110_profile_name", ""),
    ApsAutoIsfLowTierAProfileName("autoisf_low70_profile_name", ""),
    ApsAutoIsfLowTierBProfileName("autoisf_low80_profile_name", ""),
    ApsAutoIsfLowTierCProfileName("autoisf_low90_profile_name", ""),
    // Added 2026-12-28 at explicit request: the profile Standard tier A uses while MJ runs ("MJ active" and "MJ2"). Picked
    // in the coded profiles popup like every other role. Empty keeps the Low tier C profile this rule used before, so
    // nothing changes until a profile is picked. See applyMjStandardTierA() in OpenAPSAutoISFPlugin.kt.
    ApsAutoIsfMjTierAProfileName("autoisf_mj_tier_a_profile_name", ""),
    // Added 2026-09-13 for StuckHighTierC (OpenAPSAutoISFPlugin.kt): the Standard/Low ROLE ASSIGNMENTS
    // (ApsAutoIsfStandardProfileName / ApsAutoIsfLowProfileName themselves, not just the one profile
    // that happened to be running) as they stood the moment StuckHighRescue/PoorResponseRescueStage2
    // first escalated BOTH ladders to their TierC rung (Standard110/Low90) -- captured once so the later
    // revert (BG<7.5mmol) restores exactly those role assignments, whichever rung they were actually on,
    // rather than hard-resetting to TierA like resetStandardAndLowTiersToA does. Escalating the role
    // assignment itself (not just switching the running profile) means a day/night role-swap that fires
    // WHILE this is active still lands on the escalated rung of whichever role becomes current, instead
    // of this automation having to fight that swap every cycle. Both blank whenever no escalation is in
    // flight. Not shown in any preference screen.
    ApsAutoIsfStuckHighTierCPrevRung("autoisf_stuckhigh_tierc_prev_standard_role", "", defaultedBySM = true, exportable = false),
    ApsAutoIsfStuckHighTierCPrevLowRole("autoisf_stuckhigh_tierc_prev_low_role", "", defaultedBySM = true, exportable = false),

    // The Standard and Low roles the day tier B floor replaced, written back when it comes off at 23:00 or under
    // 7.5 mmol (2026-12-24, per explicit request). Both blank whenever the floor is off. Not shown in any
    // preference screen.
    ApsAutoIsfDayTierBFloorPrevRung("autoisf_day_tier_b_floor_prev_standard_role", "", defaultedBySM = true, exportable = false),
    ApsAutoIsfDayTierBFloorPrevLowRole("autoisf_day_tier_b_floor_prev_low_role", "", defaultedBySM = true, exportable = false),
    // 2026-12-14, per explicit request: the Low profile the night floor switch replaced. The tier rules use it while that
    // switch runs. Internal bookkeeping.
    ApsAutoIsfNightFloorFrom("autoisf_night_floor_from", "", defaultedBySM = true, exportable = false),
    // 2026-11-25: the Standard/Low roles in force when ActivityProf50 moved to Tier A Low, put back by ActivityOff.
    // Non-blank Standard = the Activity drop is active. Saved, so an app restart does not leave the roles on Tier A.
    ApsAutoIsfActivityPrevRung("autoisf_activity_prev_standard_role", "", defaultedBySM = true, exportable = false),
    ApsAutoIsfActivityPrevLowRole("autoisf_activity_prev_low_role", "", defaultedBySM = true, exportable = false),
    // Added 2026-09-11: holds the StringKey.key of whichever Standard/Low role (base or tier) matched
    // the profile a temporary percentage reduction (startProfilePercentFor) was just started against --
    // blank if none matched. Consumed (read then cleared) by applyCurrentProfileAt100() when the
    // reduction is cancelled, so the restore can re-resolve that role's CURRENT target instead of
    // replaying the frozen name a reduction started with, which goes stale the moment the role is
    // re-picked to a different profile mid-reduction. Purely internal bookkeeping; never user-visible.
    ApsAutoIsfLastReductionRoleKey("autoisf_last_reduction_role_key", ""),
    // 2026-11-28, per explicit request: the exact profile that ran when Set50 fired - a Steroid tier profile, or the Standard-role
    // profile of any tier (B included) - so the daytime end of the 50% resumes that one, not whatever the Standard role is by then.
    // Blank when neither ran. Goes with LongKey.ApsAutoIsfSet50FromStandardAt. Internal bookkeeping.
    ApsAutoIsfSet50ResumeProfile("autoisf_set50_resume_profile", ""),
    // 2026-11-29, per explicit request: Steroid two-tier drop - the Steroid profile that ran when a Tier A reset dropped it two tiers
    // (e.g. Steroid190 -> Steroid130), and the profile it dropped to. The Usual2forTH conditions put the saved one back. Blank when
    // no drop is pending. Internal bookkeeping.
    ApsAutoIsfSteroidDropResumeProfile("autoisf_steroid_drop_resume_profile", ""),
    ApsAutoIsfSteroidDropProfile("autoisf_steroid_drop_profile", ""),
    // 2026-12-05: the Standard tier C name from before Steroids ON, put back at Steroids Off (see ApsAutoIsfSteroidsUseTierC).
    ApsAutoIsfSteroidTierCSaved("autoisf_steroid_tier_c_saved", ""),
    // Added 2026-08-27: Battery1pc/BatteryOver1pc (OpenAPSAutoISFPlugin.kt) previously hardcoded the
    // literal string "Current Profile50" for the low-battery safety-profile switch -- the one coded
    // profile role with no configurability or setup validation at all, unlike Standard/Low above.
    // Default preserves that literal so existing installs are unaffected.
    ApsAutoIsfSafetyProfileName("autoisf_safety_profile_name", "Current Profile50"),
    // Added 2026-08-23: same live-role indirection as the Standard/Low pair above, but for the six
    // steroid escalation tiers -- every switchProfileIfNeeded("Steroid Profile130")-style hardcoded
    // literal in the steroid escalation block (OpenAPSAutoISFPlugin.kt) now reads one of these instead.
    // Defaults originally matched the original hardcoded literals exactly, so nothing changed until
    // actively re-picked via showProfileNamesPopup().
    // "100" = steroids off/baseline, same role STEROID_TURN_OFF already targeted. Default blanked
    // 2026-08-30 alongside Standard/Low above (was "Current ProfileReal").
    ApsAutoIsfSteroid100ProfileName("autoisf_steroid_100_profile_name", ""),
    ApsAutoIsfSteroid110ProfileName("autoisf_steroid_110_profile_name", "Steroid Profile110"),
    ApsAutoIsfSteroid130ProfileName("autoisf_steroid_130_profile_name", "Steroid Profile130"),
    ApsAutoIsfSteroid150ProfileName("autoisf_steroid_150_profile_name", "Steroid Profile150"),
    // Renamed 2026-08-24 (default text only): these two used to be "Current Profile190Real" /
    // "Current ProfileReal250", the odd one out vs. the "Steroid ProfileNNN" pattern 110/130/150 already
    // used. ProfileSwitchDialog's steroidRoleKeyForProfileName() now requires the word "Steroid" (or a
    // "%") somewhere in the name before it will auto-detect a manual profile switch as a steroid-tier
    // pick -- these two didn't qualify, so a switch to either one was silently falling through to
    // Standard/Low instead. Changing the CODE DEFAULT alone does not rename anything on a device that
    // already has a value stored here, and does not rename the actual profile in the profile store --
    // both of those are real, separate, device-side steps still needed (see chat).
    ApsAutoIsfSteroid190ProfileName("autoisf_steroid_190_profile_name", "Steroid190"),
    ApsAutoIsfSteroid250ProfileName("autoisf_steroid_250_profile_name", "Steroid250"),
    ApsAutoIsfSteroid300ProfileName("autoisf_steroid_300_profile_name", "Steroid300"),
}
