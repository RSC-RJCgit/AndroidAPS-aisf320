package app.aaps.plugins.sync.nsclientV3.workers

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.TE
import app.aaps.core.keys.sameNightscoutSite

/**
 * What the secondary Nightscout download keeps.
 *
 * Clients and the Virtual Pump master take manual boluses and carbs whenever this connection is enabled;
 * a master with a real pump takes none (upstream removed the receive switches, 2026-12-11 merge). SMBs and priming never come in:
 * those were delivered on the other phone and must not be copied onto this one. Device events come in
 * only when that option is on, and a Note only when it is one of the messages the other phone sends on purpose.
 */
internal fun secondaryBolusAccepted(type: BS.Type): Boolean = type == BS.Type.NORMAL

/**
 * Whether the secondary treatment read asks for another page (2026-11-01). Not "a full page came back": the site sends
 * 498 or 499 of a 500 limit, and stopping on a short page read about half a day per sync, so the 16 day recovery that
 * every full sync starts again never caught up. It goes on while a page has anything in it and moves the place on.
 */
internal fun secondaryTreatmentsNextPage(code: Int, pageSize: Int, nextCursor: Long?, queryFrom: Long): Boolean =
    code != 304 && pageSize > 0 && nextCursor != null && nextCursor > queryFrom

/** An enabled secondary connection supplies meals automatically to clients and the Virtual Pump master. */
internal fun secondaryMealTreatmentsAccepted(isClient: Boolean, isVirtualMaster: Boolean): Boolean =
    isClient || isVirtualMaster

internal fun secondaryTherapyEventAccepted(type: TE.Type, note: String?, isClient: Boolean = false): Boolean {
    if (type !in secondaryDeviceEventTypes) return false
    // A client mirrors the other phone, so it takes every note that phone wrote, as the 3426 client does.
    if (isClient) return true
    // A master takes only the other phone's pod and sensor changes (2026-11-01, per explicit request), as the 3.4 master
    // does: not its insulin or pump battery changes, which belong to that phone's pump.
    if (type != TE.Type.NOTE) return type in masterDeviceEventTypes
    // A master takes only "MJ active" (2026-11-01, per explicit request, deliberately). It runs its own roles, profiles and
    // relays: a "SetRole" on the other phone's site was meant for that phone, and this master takes a role change only
    // when its own client sends one, which comes through its main site and never through here. Nothing on a master read
    // the other notes this list used to let in (StLow, StorageLow, ADesk, AckDesk, AcNS, AcTT, AcLT).
    return note?.trim() == "MJ active"
}

/** Once the secondary site is on, step counts come from it. The two addresses are not compared. */
internal fun stepsFromPrimarySite(secondaryEnabled: Boolean): Boolean = !secondaryEnabled

/**
 * Glucose comes from the second Nightscout when "Get BG from this connection" is on.
 * This is the full app and a client. The second site can stay on for treatments and the
 * profile without also supplying glucose. The main site stays the one used for pairing.
 * One glucose source: the main site and xDrip do not write at the same time.
 * While the second site only supplies raw ([rawFromSecondarySite], iOS) the switch is hidden and counts as off.
 */
internal fun glucoseFromSecondarySite(secondaryEnabled: Boolean, bgFromThisConnection: Boolean, rawFromSecondary: Boolean = false): Boolean =
    secondaryEnabled && bgFromThisConnection && !rawFromSecondary

/** The second site fills raw where this phone's own reading has none (iOS only, see SecondaryRawStore). */
internal fun rawFromSecondarySite(secondaryEnabled: Boolean, rawFromSecondary: Boolean): Boolean =
    secondaryEnabled && rawFromSecondary

/**
 * Whether BG may be uploaded to the main site (2026-10-18).
 *
 * Normally not with the NSClient BG source: that BG came from the main site, so it is already there. The exception is
 * a full phone that takes BG from the second (Live) site: those readings are stored without a Nightscout id, so they are
 * new to the main site, and without this the main site (aapsfour) never got any BG. Never on a client, and never when
 * both addresses are the same site, which would send each reading back to where it came from.
 * Readings that came from the main site keep their Nightscout id and are skipped by the uploader anyway.
 */
internal fun bgUploadAllowed(
    uploadOn: Boolean,
    nsClientBgSource: Boolean,
    bgFromLiveSite: Boolean,
    isClient: Boolean,
    primaryUrl: String,
    secondaryUrl: String
): Boolean = when {
    !uploadOn         -> false
    !nsClientBgSource -> true
    else              -> bgFromLiveSite && !isClient && !sameNsSite(primaryUrl, secondaryUrl)
}

/** Same Nightscout site, ignoring http/https, letter case, a trailing slash and anything after `?`. */
internal fun sameNsSite(a: String, b: String): Boolean = sameNightscoutSite(a, b)

/**
 * True when a Virtual-pump master (iOS "AAPS", Android "virtual", desktop client 0) would upload to the site it reads
 * BG from (2026-10-30, per explicit request). It must never: that site belongs to a real looping phone.
 *
 * - BG read from the main site: the NSClient BG source with glucose not taken from the second site (second site off,
 *   its "BG from this connection" off, or it only fills raw).
 * - The second site switched on and the same site as the main one, whatever it supplies.
 *
 * A BG source on the phone itself (xDrip, a Dexcom app) is not a Nightscout site, so only the second case applies.
 * Never on a real master or a client: [virtualOnlyMaster] is `APS && !PUMPDRIVERS`.
 */
internal fun uploadSiteIsBgSite(
    virtualOnlyMaster: Boolean,
    nsClientBgSource: Boolean,
    secondaryEnabled: Boolean,
    bgFromSecondarySwitch: Boolean,
    rawFromSecondary: Boolean,
    primaryUrl: String,
    secondaryUrl: String
): Boolean = virtualOnlyMaster && (
    (nsClientBgSource && !glucoseFromSecondarySite(secondaryEnabled, bgFromSecondarySwitch, rawFromSecondary)) ||
        (secondaryEnabled && sameNsSite(primaryUrl, secondaryUrl))
    )

private val masterDeviceEventTypes = setOf(TE.Type.CANNULA_CHANGE, TE.Type.SENSOR_CHANGE, TE.Type.SENSOR_STARTED)

private val secondaryDeviceEventTypes = setOf(
    TE.Type.SENSOR_CHANGE,
    TE.Type.SENSOR_STARTED,
    TE.Type.CANNULA_CHANGE,
    TE.Type.INSULIN_CHANGE,
    TE.Type.PUMP_BATTERY_CHANGE,
    TE.Type.NOTE
)
