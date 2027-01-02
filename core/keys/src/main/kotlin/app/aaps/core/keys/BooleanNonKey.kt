package app.aaps.core.keys

import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey

@Suppress("SpellCheckingInspection")
enum class BooleanNonKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val exportable: Boolean = true
) : BooleanNonPreferenceKey {

    SetupWizardIUnderstand("I_understand", false),
    /** Profile store owner (2026-11-17): the one-time "Client" defaults of [app.aaps.plugins.sync.nsShared.ProfileStoreOwner] ran on this client. */
    NsClientProfileClientDefaultsApplied("nsclient_profile_client_defaults_applied", false, exportable = false),
    /** Statistics, Sensor tab (2026-11-04, per explicit request): draw the sensor's raw signal (the default) or BG */
    StatsSensorRaw("stats_sensor_raw", true),
    ObjectivesLoopUsed("ObjectivesLoopUsed", false),
    ObjectivesActionsUsed("ObjectivesActionsUsed", false),
    ObjectivesScaleUsed("ObjectivesScaleUsed", false),
    ObjectivesPumpStatusIsAvailableInNS("ObjectivespumpStatusIsAvailableInNS", false),
    ObjectivesBgIsAvailableInNs("ObjectivesbgIsAvailableInNS", false),
    ObjectivesProfileSwitchUsed("ObjectivesProfileSwitchUsed", false),
    ObjectivesDisconnectUsed("ObjectivesDisconnectUsed", false),
    ObjectivesReconnectUsed("ObjectivesReconnectUsed", false),
    ObjectivesTempTargetUsed("ObjectivesTempTargetUsed", false),
    AutosensUsedOnMainPhone("used_autosens_on_main_phone", false),
    // 2026-11-15, per explicit request: the storage breakdown SMS is sent once after the update that added it, see ApkStorageMaintenance
    StorageBreakdownOnceSent("storage_breakdown_once_sent", false, exportable = false),
    // The time-of-day varOffset windows are held at 0 while one of these is set (2027-01-02, per explicit request).
    // TodOffsetsZero in OpenAPSAutoISFPlugin.kt used to write 0.0 into the eight DoubleKey.ApsAutoIsfTodOffset* settings, so a
    // single hypo prediction in the afternoon destroyed the night numbers for good and they had to be typed in again. Now it sets
    // these flags and DetermineBasalAutoISF.kt reads the setting as 0 while the matching sign is held, so the user's own numbers
    // survive and come back by themselves. Negative and positive offsets are held separately because their rules differ.
    // Runtime state, so not exported.
    ApsAutoIsfTodOffsetNegHeld("autoisf_tod_offset_neg_held", false, exportable = false),
    ApsAutoIsfTodOffsetPosHeld("autoisf_tod_offset_pos_held", false, exportable = false),
}