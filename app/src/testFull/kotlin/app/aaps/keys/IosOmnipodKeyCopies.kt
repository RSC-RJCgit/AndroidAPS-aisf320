package app.aaps.keys

import app.aaps.core.keys.interfaces.NonPreferenceKey

private const val IOS_OMNIPOD = "app.aaps.pump.omnipod.dashctl."
private const val ANDROID_OMNIPOD = "app.aaps.pump.omnipod."

/**
 * The iOS Omnipod driver (`:pump:omnipod:dashctl`, see `DashBeepKey`, `DashAlertKey` and `DashSoundKey`) stores its
 * settings under the Android Omnipod keys on purpose, so they move with the phone. Keys that share a stored name are
 * allowed only when they are such a copy and have the same default, so a missing value means the same on both
 * (2026-12-13).
 */
internal fun isIosOmnipodCopy(sharing: List<NonPreferenceKey>): Boolean {
    val names = sharing.map { it::class.java.name }
    return names.all { it.startsWith(ANDROID_OMNIPOD) } &&
        names.any { it.startsWith(IOS_OMNIPOD) } && names.any { !it.startsWith(IOS_OMNIPOD) } &&
        sharing.map { defaultOf(it) }.distinct().size == 1
}

private fun defaultOf(key: NonPreferenceKey): Any? =
    runCatching { key::class.java.getMethod("getDefaultValue").invoke(key) }.getOrElse { it }
