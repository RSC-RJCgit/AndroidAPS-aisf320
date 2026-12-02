package app.aaps.core.interfaces.configuration

import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences

/**
 * True on a "Watch only" client (2026-12-02, per explicit request): a client with "v3 style only" and "Watch only" both on.
 * Nothing leaves it - no Nightscout upload or write, no command, no List code, no SetRole note, no Trio send. A master never
 * counts, whatever the stored setting says.
 */
fun Preferences.watchOnlyClient(config: Config): Boolean =
    config.AAPSCLIENT && get(BooleanKey.NsClientReadOnlyClient) && get(BooleanKey.NsClientWatchOnly)
