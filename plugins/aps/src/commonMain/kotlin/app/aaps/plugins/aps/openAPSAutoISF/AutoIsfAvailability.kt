package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.keys.interfaces.AppPlatform

/** Stable build default shared with SMB. Never elect a new APS just because the pump changed. */
internal fun autoIsfAllowed(config: Config): Boolean =
    config.isEngineeringMode() || config.AAPSCLIENT || !config.PUMPDRIVERS

/** iOS full now includes pump drivers. Only lift the gate while the effective pump
 * and the sole enabled pump both identify the same Virtual Pump plugin. */
internal fun autoIsfSelectable(config: Config, plugins: ActivePlugin): Boolean {
    if (autoIsfAllowed(config)) return true
    if (!config.APS || config.platform != AppPlatform.Ios) return false
    val selected = plugins.getSpecificPluginsList(PluginType.PUMP).singleOrNull { it.isEnabled(PluginType.PUMP) }
    return selected is VirtualPump && plugins.activePumpInternal === selected
}
