package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.data.model.FAST_CARBS_BLOCK_MINUTES
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

internal data class Tier3Result(
    val microBolus: Double,
    val enhanced: Boolean,
    val finalIobAllowance: Double?,
    val fastCarbObserved: Boolean,
    val reason: String,
    /** Extra lines for the script debug, one per line. Empty when there is nothing to add. */
    val console: String = "",
    /** True when this raise is the first UAM boost of a rise (see [FIRST_RISE_BOOST_GAP_MIN]). */
    val firstRise: Boolean = false,
)

/**
 * First UAM boost of a rise (2026-12-14, per explicit request, "A2", same as 3426): when no UAM boost was given in the last
 * [FIRST_RISE_BOOST_GAP_MIN] minutes, the boost may be [FIRST_RISE_BOOST_SHARE] of InsReq. That boost is not cut by the
 * stacking trim or the 30 and 10 min SMB caps; the IOB ceiling and the max bolus still apply, and it counts in the caps for
 * the SMBs after it. 14 Dec Live 12:40: InsReq 1.71 U at BG 6.6 rising, the boost was cut to 0.85 U by the 30 min cap, and BG
 * went on to 9.4. InsReq later in a rise ran about twice the real need, so only the first boost gets the larger share.
 */
internal const val FIRST_RISE_BOOST_SHARE = 0.9
internal const val FIRST_RISE_BOOST_GAP_MIN = 60

/**
 * Insulin need ceiling for a UAM boost (2026-12-17, per explicit request, "C", same as 3426): the boost may be at most
 * [TIER3_INSULIN_REQ_MULTIPLE] times insulinReq. The boost size itself comes from scale x basal, which knows nothing about how
 * much insulin is needed. 17 Dec Live 14:25: insulinReq 0.31 U gave a 1.25 U boost 32 minutes after a 1.15 U meal bolus, and BG
 * ran from 8.7 down to 3.8. Over 8 to 17 Dec none of the eleven boosts with no carbs on board was above 1.2 x insulinReq, so the
 * ceiling takes nothing away from a real unannounced rise. Where insulinReq is 0 or less the boost cannot raise the SMB at all,
 * and the ordinary SMB stands.
 */
internal const val TIER3_INSULIN_REQ_MULTIPLE = 2.0

internal fun firstRiseBoostAllowed(uamBstMinutesAgo: Int): Boolean = uamBstMinutesAgo >= FIRST_RISE_BOOST_GAP_MIN

/**
 * Morning UAM boost cap (2026-12-15, per explicit request, same as 3426): from 03:00 up to 11:00, with no steps since 03:00 and
 * BG 7.5 or lower, a UAM boost is at most [MORNING_BOOST_MAX_IOB_SHARE] of max IOB. The boost max and the boost IOB ceiling do
 * not apply then, also when they are lower. The rise may be a shower spike. 15 Dec Live 09:11: a 1.5 U first-rise boost at BG
 * 7.0 with no steps since 03:00. Returns the cap in U, or null when the rule does not hold.
 */
internal const val MORNING_BOOST_MAX_IOB_SHARE = 0.15

internal fun morningBoostCapU(localMinuteOfDay: Int, noStepsSince3Am: Boolean, bgMgdl: Double, maxIob: Double): Double? {
    if (localMinuteOfDay !in 3 * 60 until 11 * 60 || !noStepsSince3Am) return null
    // BG as shown, to 0.1 mmol, so a displayed 7.5 counts
    if (round(bgMgdl / 18.0182 * 10.0) / 10.0 > 7.5) return null
    return MORNING_BOOST_MAX_IOB_SHARE * maxIob
}

// Raises the ordinary SMB when a mild or bg3 rise fired this cycle and the size checks pass.
// A recent UamBst, or a live delivery ratio above 0.50, skips the raise unless the unrestricted switch is on.
// The mark is written later, only if this raised amount is still delivered.
internal fun tier3BoostMicroBolus(
    enabled: Boolean,
    hour: Int,
    daytimeBypass: Boolean,
    unrestricted: Boolean,
    mildThisCycle: Boolean,
    bg3ThisCycle: Boolean,
    uamBoostRecent: Boolean,
    smbDeliveryRatio: Double,
    microBolus: Double,
    insulinReq: Double,
    basal: Double,
    maxBolusSetting: Double,
    maxIob: Double,
    maxIobPercent: Double,
    scaleSetting: Double,
    profilePercent: Int,
    bg: Double,
    targetBg: Double,
    targetBgOffsetMgdl: Double,
    iob: Double,
    cob: Double,
    delta: Double,
    longAvgDelta: Double,
    bgAcceleration: Double,
    recentLowBg: Double,
    roundSmbTo: Double,
    riseHold: Boolean = false,
    firstRiseBoost: Boolean = false,
    /** The morning cap in U (see [morningBoostCapU]), or null. */
    morningCapU: Double? = null,
    /** Very fast carbs were confirmed in the calculator inside the last [FAST_CARBS_BLOCK_MINUTES]. */
    fastCarbsRecent: Boolean = false,
): Tier3Result {
    val unchanged = Tier3Result(microBolus, false, null, false, "")
    if (!enabled) return unchanged
    val inWindow = hour in 9 until 21
    val timeAllowed = inWindow || daytimeBypass || riseHold
    if (!timeAllowed) {
        return Tier3Result(
            microBolus, false, null, false, "Tier 3 blocked outside 09:00-21:00; ",
            "Tier 3 UAM Boost blocked outside 09:00-21:00 (local hour $hour)"
        )
    }
    if (!mildThisCycle && !bg3ThisCycle) return unchanged
    // 2026-12-17, per explicit request: the person said in the calculator that these were very fast carbs, so the rise is
    // known about and already bolused for. No boost goes on top of it. Only the boost is held off; the ordinary SMB, BMild
    // and bg3 all run as usual. Unrestricted and riseHold do not open this one.
    if (fastCarbsRecent) {
        return Tier3Result(
            microBolus, false, null, false, "T3skip fast carbs <${FAST_CARBS_BLOCK_MINUTES}min; ",
            "Tier 3 UAM Boost skipped: very fast carbs less than $FAST_CARBS_BLOCK_MINUTES min ago"
        )
    }

    // The wording is the 3426 master's, so a client reads the same text from either master.
    val notes = StringBuilder()
    val console = StringBuilder()
    if (!inWindow && daytimeBypass) {
        notes.append("T3anyTime new-pod>9 or Usual2forTH; ")
        console.append("Tier 3 UAM Boost day window bypassed (pod <2h and BG > 9.0, or recent Usual2forTH rise)\n")
    }
    if (unrestricted) notes.append("T3 unrestricted (compare); ")
    if (morningCapU != null) notes.append("AMcap ${(MORNING_BOOST_MAX_IOB_SHARE * 100).toInt()}% max IOB ${twoDec(morningCapU)}U (no steps since 03:00, BG <= 7.5); ")
    // While the morning cap holds, it replaces the boost max and the IOB ceiling
    val ceilingsOff = unrestricted || morningCapU != null

    val boostMax = morningCapU ?: if (unrestricted) maxBolusSetting else min(maxBolusSetting, maxIob / 9.5)
    val boostMaxIob = maxIob * maxIobPercent / 100.0
    val allowance = (boostMaxIob - iob).coerceAtLeast(0.0)
    val scale = scaleSetting * (profilePercent / 100.0)
    // 2026-10-08, per explicit request: the BG floor is the CURRENT SMB offset (targetBgOffset), not a fixed number. A 6.5 mmol floor
    // was added and withdrawn the same day. BMild and Tier 3 respect the offset like every other SMB, and the rise tests no longer
    // count temp-basal IOB.
    if (scale >= 3.0 || bg < targetBgOffsetMgdl) return unchanged
    if (!riseHold && !ceilingsOff && (iob >= boostMaxIob || allowance <= 0.0)) return unchanged
    if (!riseHold && !unrestricted && uamBoostRecent) {
        console.append("Tier 3 UAM Boost skipped: last UamBst <20 min")
        return Tier3Result(microBolus, false, null, false, notes.toString() + "T3skip<20min; ", console.toString())
    }
    if (!riseHold && !unrestricted && smbDeliveryRatio > 0.50) {
        console.append("Tier 3 UAM Boost skipped: SMBdel ${twoDec(smbDeliveryRatio)} > 0.50")
        return Tier3Result(
            microBolus, false, null, false, notes.toString() + "T3skip SMBdel>${twoDec(smbDeliveryRatio)}; ", console.toString()
        )
    }

    val ratio = smbDeliveryRatio.coerceAtLeast(0.05)
    val insulinDivisor = 1.0 / ratio
    val boostInsulinReq = min(scale * basal, boostMax)
    val includeMultipliedUsual = mildThisCycle && !bg3ThisCycle
    val basalScaleCandidate = if (includeMultipliedUsual) min(1.2 * boostInsulinReq, boostMax) else boostInsulinReq
    val baselineRatioCandidate = min(insulinReq / insulinDivisor, boostMax)
    val boostedUsual = min(microBolus * scale, boostMax)
    val firstRiseCandidate = if (firstRiseBoost) min(insulinReq * FIRST_RISE_BOOST_SHARE, boostMax) else 0.0
    val uncapped = if (includeMultipliedUsual) {
        max(firstRiseCandidate, max(basalScaleCandidate, max(boostedUsual, baselineRatioCandidate)))
    } else {
        max(firstRiseCandidate, max(basalScaleCandidate, baselineRatioCandidate))
    }
    // The need ceiling applies always, also while the other ceilings are off, because it is the one check that reads the
    // actual need. See TIER3_INSULIN_REQ_MULTIPLE.
    val needCap = TIER3_INSULIN_REQ_MULTIPLE * insulinReq
    val needCapped = min(uncapped, needCap)
    val capped = if (ceilingsOff || riseHold) needCapped else min(needCapped, allowance)
    val rounded = if (roundSmbTo > 0.0) floor(capped * roundSmbTo) / roundSmbTo else capped
    var smb = microBolus
    var enhanced = false
    var finalAllowance: Double? = null
    if (rounded > microBolus) {
        smb = rounded
        enhanced = true
        finalAllowance = if (ceilingsOff) null else allowance
        notes.append("UAM Boost candidate ${twoDec(microBolus)} -> ${twoDec(smb)}U; IOB ceiling ${oneDec(maxIobPercent)}%=${twoDec(boostMaxIob)}U; ")
        if (needCap < uncapped) {
            notes.append("T3 need cap ${TIER3_INSULIN_REQ_MULTIPLE.toInt()}x InsReq ${twoDec(needCap)}U; ")
            console.append("Tier 3 need cap: ${twoDec(uncapped)}U -> ${twoDec(needCap)}U (${TIER3_INSULIN_REQ_MULTIPLE.toInt()}x insulinReq ${twoDec(insulinReq)}U)\n")
        }
        if (firstRiseBoost) notes.append("UamBst1st ${(FIRST_RISE_BOOST_SHARE * 100).toInt()}% InsReq ${twoDec(firstRiseCandidate)}U, stack trim and 30/10min caps off; ")
        console.append(">>> TIER 3: UAM Boost candidate <<<\n")
        console.append("Tier 3 usual SMB ${twoDec(microBolus)}U x scale ${twoDec(scale)} = ${twoDec(boostedUsual)}U before Tier 3 ceilings\n")
        console.append(
            "Tier 3 SMB candidate ${twoDec(smb)}U vs ordinary ${twoDec(microBolus)}U; IOB ${twoDec(iob)}U + allowance ${twoDec(allowance)}U " +
                "under ${oneDec(maxIobPercent)}% max_iob ceiling ${twoDec(boostMaxIob)}U\n"
        )
    }

    var fastCarb = false
    val reversalScore = if (longAvgDelta < 0.0 && delta > 0.0) delta * abs(longAvgDelta) else 0.0
    val lowTriggered = recentLowBg < 100.0
    val reversalTriggered = reversalScore > 30.0
    if (!riseHold && (lowTriggered || reversalTriggered) && cob == 0.0 && bgAcceleration > 0.90 * 18.0 && bg < 170.0) {
        val genuineSpike = delta > 15.0 && bg > targetBg + 20.0
        val trigger = if (lowTriggered) "recentLow" else "reversal"
        if (genuineSpike) {
            console.append("[Tier3FastCarb] conditions met but velocity override: delta ${oneDec(delta)} > 15, BG ${oneDec(bg)} > target+20 -- treating as genuine spike, no rebound\n")
        } else {
            fastCarb = true
            if (enhanced && smb > 0.0) {
                val scaleDown = if (bg < 120.0) 0.3 else 0.3 + 0.7 * (bg - 120.0) / 50.0
                val before = smb
                smb = if (roundSmbTo > 0.0) floor(smb * scaleDown * roundSmbTo) / roundSmbTo else smb * scaleDown
                val pct = (scaleDown * 100.0).toInt()
                notes.append("[Tier3FastCarb] rebound ($trigger): Tier 3 SMB ${twoDec(before)} -> ${twoDec(smb)} ($pct%); ")
                console.append("[Tier3FastCarb] rebound ($trigger, bg_acce ${oneDec(bgAcceleration)}): Tier 3 SMB ${twoDec(before)} -> ${twoDec(smb)} ($pct%)\n")
            } else {
                notes.append("[Tier3FastCarb] rebound observed (Tier 3 not active this cycle); ")
                console.append("[Tier3FastCarb] rebound detected ($trigger, bg_acce ${oneDec(bgAcceleration)}) -- Tier 3 did not raise SMB this cycle, nothing to scale\n")
            }
        }
    }
    return Tier3Result(smb, enhanced, finalAllowance, fastCarb, notes.toString(), console.toString(), firstRise = enhanced && firstRiseBoost)
}

private fun twoDec(value: Double): Double = kotlin.math.round(value * 100.0) / 100.0

private fun oneDec(value: Double): Double = kotlin.math.round(value * 10.0) / 10.0

// True when this cycle's mild or bg3 rise must not start a UAM boost.
// The temp target has to be the 4.0 high brake, the rise has to be quiet, and a missing 15 minute raw fails open.
internal fun hiBrkQuietUamBlock(
    ttMgdl: Double?,
    highBrakeRecent: Boolean,
    bg: Double,
    shortDelta: Double,
    ukfDelta15: Double?,
): Boolean {
    val fourMgdl = 4.0 * 18.0182
    val tolerance = 0.08 * 18.0182
    val ttIsFour = ttMgdl != null && abs(ttMgdl - fourMgdl) <= tolerance
    if (!ttIsFour || !highBrakeRecent) return false
    if (bg >= 135.1 || shortDelta >= 1.8) return false
    return ukfDelta15 != null && ukfDelta15 < 3.6
}
