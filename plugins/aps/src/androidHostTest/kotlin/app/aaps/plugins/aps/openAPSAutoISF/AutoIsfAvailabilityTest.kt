package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.keys.interfaces.AppPlatform
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Where AutoISF may run, and so where it is the default APS (2026-11-01). */
class AutoIsfAvailabilityTest {

    private fun config(engineering: Boolean = false, client: Boolean = false, pumpDrivers: Boolean = true): Config = mock<Config>().also {
        whenever(it.isEngineeringMode()).thenReturn(engineering)
        whenever(it.AAPSCLIENT).thenReturn(client)
        whenever(it.PUMPDRIVERS).thenReturn(pumpDrivers)
    }

    /** The real-pump master keeps upstream's engineering-mode safeguard */
    @Test
    fun aMasterWithPumpDriversNeedsEngineeringMode() {
        assertThat(autoIsfAllowed(config())).isFalse()
        assertThat(autoIsfAllowed(config(engineering = true))).isTrue()
    }

    @Test
    fun aClientMayAlwaysRunIt() {
        assertThat(autoIsfAllowed(config(client = true))).isTrue()
    }

    /** Builds without any hardware drivers. */
    @Test
    fun aVirtualOnlyMasterMayRunItWithoutEngineeringMode() {
        assertThat(autoIsfAllowed(config(pumpDrivers = false))).isTrue()
    }

    private abstract class TestVirtualPump(
        description: app.aaps.core.interfaces.plugin.PluginDescription,
        logger: app.aaps.core.interfaces.logging.AAPSLogger,
        resolver: app.aaps.core.interfaces.resources.TextResolver,
        notifications: app.aaps.core.interfaces.notifications.NotificationManager
    ) : PluginBase(description, logger, resolver, notifications), Pump, VirtualPump

    @Test
    fun iosExemptionRequiresOnlyTheSelectedVirtualPump() {
        val config = config()
        whenever(config.platform).thenReturn(AppPlatform.Ios)
        whenever(config.APS).thenReturn(true)
        val plugins = mock<ActivePlugin>()
        val virtual = mock<TestVirtualPump>()
        val other = mock<PluginBase>()
        val hardware = mock<Pump>()
        val pumps = arrayListOf<PluginBase>()
        whenever(plugins.getSpecificPluginsList(PluginType.PUMP)).thenReturn(pumps)
        assertThat(autoIsfSelectable(config, plugins)).isFalse()
        whenever(virtual.isEnabled(PluginType.PUMP)).thenReturn(true)
        whenever(plugins.activePumpInternal).thenReturn(virtual)
        pumps.add(virtual)
        assertThat(autoIsfSelectable(config, plugins)).isTrue()
        assertThat(autoIsfAllowed(config)).isFalse()
        whenever(plugins.activePumpInternal).thenReturn(hardware)
        assertThat(autoIsfSelectable(config, plugins)).isFalse()
        whenever(plugins.activePumpInternal).thenReturn(virtual)
        whenever(other.isEnabled(PluginType.PUMP)).thenReturn(true)
        pumps.add(other)
        assertThat(autoIsfSelectable(config, plugins)).isFalse()
        pumps.remove(other)
        whenever(config.platform).thenReturn(AppPlatform.Android)
        assertThat(autoIsfSelectable(config, plugins)).isFalse()
    }
}
