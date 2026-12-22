package app.aaps.implementation.preference

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class FreshInstallDefaultsTest {

    private val preferences: Preferences = mock()
    private val config: Config = mock()

    @BeforeEach
    fun emptyStorage() {
        // Missing settings return null. Mockito otherwise supplies false or zero for boxed numbers and booleans.
        whenever(preferences.getIfExists(any<BooleanKey>())).thenReturn(null)
        whenever(preferences.getIfExists(any<DoubleKey>())).thenReturn(null)
        whenever(preferences.getIfExists(any<IntKey>())).thenReturn(null)
        whenever(preferences.getIfExists(any<StringKey>())).thenReturn(null)
    }

    private fun setUp(client: Boolean, wizardDone: Boolean, stored: Boolean?) {
        whenever(config.AAPSCLIENT).thenReturn(client)
        whenever(preferences.get(BooleanNonKey.GeneralSetupWizardProcessed)).thenReturn(wizardDone)
        whenever(preferences.getIfExists(BooleanKey.NsClientReadOnlyClient)).thenReturn(stored)
    }

    @Test
    fun aNewClientStartsReadOnly() {
        setUp(client = true, wizardDone = false, stored = null)
        FreshInstallDefaults.apply(preferences, config)
        verify(preferences).put(BooleanKey.NsClientReadOnlyClient, true)
    }

    @Test
    fun anExistingClientKeepsItsValue() {
        // Set up before: an update must not change it, even when the setting was never touched
        setUp(client = true, wizardDone = true, stored = null)
        FreshInstallDefaults.apply(preferences, config)
        verify(preferences, never()).put(any<BooleanKey>(), any<Boolean>())
    }

    @Test
    fun aStoredValueIsKept() {
        setUp(client = true, wizardDone = false, stored = false)
        FreshInstallDefaults.apply(preferences, config)
        verify(preferences, never()).put(BooleanKey.NsClientReadOnlyClient, true)
    }

    @Test
    fun aMasterIsNotMadeReadOnly() {
        setUp(client = false, wizardDone = false, stored = null)
        FreshInstallDefaults.apply(preferences, config)
        verify(preferences, never()).put(BooleanKey.NsClientReadOnlyClient, true)
    }

    @Test
    fun everyNewInstallShowsTheGraphTextRows() {
        // Text rows remain visible on the main graph for both master and client.
        setUp(client = false, wizardDone = false, stored = null)
        FreshInstallDefaults.apply(preferences, config)
        verify(preferences).put(BooleanKey.ApsAutoIsfShowGraphText, true)
        verify(preferences).put(BooleanKey.ApsAutoIsfAutoCleanGraph, true)
    }

    @Test
    fun aStoredGraphChoiceIsKept() {
        setUp(client = false, wizardDone = false, stored = null)
        whenever(preferences.getIfExists(BooleanKey.ApsAutoIsfShowGraphText)).thenReturn(false)
        FreshInstallDefaults.apply(preferences, config)
        verify(preferences, never()).put(BooleanKey.ApsAutoIsfShowGraphText, true)
    }

    @Test
    fun everyNewInstallStartsInMmolWithTheScreenKeptOn() {
        setUp(client = true, wizardDone = false, stored = null)
        FreshInstallDefaults.apply(preferences, config)
        verify(preferences).put(StringKey.GeneralUnits, "mmol")
        verify(preferences).put(BooleanKey.OverviewKeepScreenOn, true)
    }

    @Test
    fun storedUnitsAreKept() {
        setUp(client = true, wizardDone = false, stored = null)
        whenever(preferences.getIfExists(StringKey.GeneralUnits)).thenReturn("mg/dl")
        FreshInstallDefaults.apply(preferences, config)
        verify(preferences, never()).put(StringKey.GeneralUnits, "mmol")
    }

    // The fork's AutoISF settings (2026-11-01)

    private fun forkSetUp(client: Boolean, pumpDrivers: Boolean) {
        whenever(config.AAPSCLIENT).thenReturn(client)
        whenever(config.PUMPDRIVERS).thenReturn(pumpDrivers)
    }

    @Test
    fun aVirtualMasterGetsTheForkSettings() {
        forkSetUp(client = false, pumpDrivers = false)
        FreshInstallDefaults.applyForkDefaults(preferences, config)
        verify(preferences).put(DoubleKey.ApsAutoIsfMax, 2.6)
        verify(preferences).put(StringKey.ApsAutoIsfStandardProfileName, "Profile150")
        verify(preferences).put(BooleanKey.ApsAutoIsfStepsFromPhone, false) // off in ForkAutoIsfDefaults and BuildDefaultsReset alike
    }

    private abstract class VirtualFixture(
        description: app.aaps.core.interfaces.plugin.PluginDescription,
        logger: app.aaps.core.interfaces.logging.AAPSLogger,
        resolver: app.aaps.core.interfaces.resources.TextResolver,
        notifications: app.aaps.core.interfaces.notifications.NotificationManager
    ) : PluginBase(description, logger, resolver, notifications), Pump, VirtualPump

    private fun iosSelection(): ActivePlugin {
        forkSetUp(client = false, pumpDrivers = true)
        whenever(config.platform).thenReturn(AppPlatform.Ios)
        whenever(config.APS).thenReturn(true)
        whenever(preferences.get(StringNonKey.ActivePluginPump)).thenReturn("")
        whenever(preferences.get(StringNonKey.DefaultsResetBuild)).thenReturn("")
        val plugins = mock<ActivePlugin>()
        val virtual = mock<VirtualFixture>()
        whenever(virtual.pluginId).thenReturn("VirtualPumpPlugin")
        whenever(virtual.isEnabled(PluginType.PUMP)).thenReturn(true)
        whenever(plugins.getSpecificPluginsList(PluginType.PUMP)).thenReturn(arrayListOf<PluginBase>(virtual))
        whenever(plugins.activePumpInternal).thenReturn(virtual)
        return plugins
    }

    @Test
    fun iosVirtualWaitsForSelectionAndKeepsStoredSettings() {
        val plugins = iosSelection()
        whenever(preferences.getIfExists(BooleanKey.ApsUseSmb)).thenReturn(false)
        FreshInstallDefaults.afterPumpSelection(preferences, config, plugins)
        verify(preferences).put(DoubleKey.ApsAutoIsfMax, 2.6)
        verify(preferences).put(eq(StringNonKey.DefaultsResetBuild), any<String>())
        verify(preferences, never()).put(eq(BooleanKey.ApsUseSmb), any<Boolean>())
    }

    @Test
    fun iosUpdateAndDifferentActivePumpDoNotReceiveVirtualDefaults() {
        val plugins = iosSelection()
        whenever(preferences.get(BooleanNonKey.GeneralSetupWizardProcessed)).thenReturn(true)
        FreshInstallDefaults.afterPumpSelection(preferences, config, plugins)
        whenever(preferences.get(BooleanNonKey.GeneralSetupWizardProcessed)).thenReturn(false)
        whenever(preferences.get(StringNonKey.DefaultsResetBuild)).thenReturn("previous")
        FreshInstallDefaults.afterPumpSelection(preferences, config, plugins)
        whenever(preferences.get(StringNonKey.DefaultsResetBuild)).thenReturn("")
        val hardware = mock<Pump>()
        whenever(plugins.activePumpInternal).thenReturn(hardware)
        FreshInstallDefaults.afterPumpSelection(preferences, config, plugins)
        verify(preferences, never()).put(any<DoubleKey>(), any<Double>())
        verify(preferences, never()).put(any<BooleanKey>(), any<Boolean>())
    }

    /** A real-pump master is set up by hand */
    @Test
    fun aMasterWithPumpDriversGetsNone() {
        forkSetUp(client = false, pumpDrivers = true)
        FreshInstallDefaults.applyForkDefaults(preferences, config)
        verify(preferences, never()).put(any<DoubleKey>(), any<Double>())
        verify(preferences, never()).put(any<BooleanKey>(), any<Boolean>())
    }

    /** A client takes the master-owned ones from its master; it gets only its own */
    @Test
    fun aClientGetsTheWholePresetWithoutSendingItToTheMaster() {
        forkSetUp(client = true, pumpDrivers = false)
        FreshInstallDefaults.applyForkDefaults(preferences, config)
        verify(preferences, never()).put(DoubleKey.ApsAutoIsfMax, 2.6)
        verify(preferences, never()).put(StringKey.ApsAutoIsfStandardProfileName, "Profile150")
        verify(preferences).putRemote(DoubleKey.ApsAutoIsfMax, 2.6, 0L)
        verify(preferences).putRemote(StringKey.ApsAutoIsfStandardProfileName, "Profile150", 0L)
        verify(preferences).putRemote(BooleanKey.ApsAutoIsfCustomAutomationsEnabled, true, 0L)
        verify(preferences).put(BooleanKey.ApsAutoIsfShowInsulinTotals, true)
    }

    @Test
    fun aStoredForkSettingIsKept() {
        forkSetUp(client = false, pumpDrivers = false)
        whenever(preferences.getIfExists(DoubleKey.ApsAutoIsfMax)).thenReturn(1.5)
        FreshInstallDefaults.applyForkDefaults(preferences, config)
        verify(preferences, never()).put(DoubleKey.ApsAutoIsfMax, 2.6)
    }
}
