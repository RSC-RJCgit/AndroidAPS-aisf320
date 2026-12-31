package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.data.time.AppTimeZone
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.format.NumberFormat
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.AutosensResult
import app.aaps.core.interfaces.aps.CurrentTemp
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.aps.MealData
import app.aaps.core.interfaces.aps.OapsProfileAutoIsf
import app.aaps.core.interfaces.aps.Predictions
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.aps.SmbIntervalGate
import app.aaps.core.interfaces.profile.ProfileUtil
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Instant

// Inputs are mg/dL and mg/dL per five minutes, matching determine_basal's native units.
internal fun loRebLookbackMinutes(bg: Double, delta: Double, shortDelta: Double): Int =
    if (bg.isFinite() && delta.isFinite() && shortDelta.isFinite() &&
        bg > 6.0 * 18.0 && delta > 0.10 * 18.0 && shortDelta > 0.10 * 18.0
    ) 30 else 60

internal data class LoRebWindow(
    val lookbackMinutes: Int,
    val recentAlarm: Boolean,
    val carbRebound: Boolean,
    val artifactRebound: Boolean,
    val active: Boolean,
)

// Same rule as UKF3426. A real AlarmHypo must sit inside the 30 or 60 minute lookback.
// Carbs, or a sharp rise with no COB, then mark the rebound. Active is the flag that
// later turns FastRise off. Times are epoch milliseconds. uci and csf use the same units
// as determine_basal, and uci / csf is grams.
internal fun loRebWindow(
    bg: Double,
    delta: Double,
    shortDelta: Double,
    systemTimeMs: Long,
    lastAlarmHypoAtMs: Long,
    cob: Double,
    uci: Double,
    csf: Double,
    recentLowReboundGuardEnabled: Boolean,
): LoRebWindow {
    val lookbackMinutes = loRebLookbackMinutes(bg, delta, shortDelta)
    val alarmAgeMs = systemTimeMs - lastAlarmHypoAtMs
    val recentAlarm = lastAlarmHypoAtMs > 0L &&
        alarmAgeMs >= 0L &&
        alarmAgeMs <= lookbackMinutes * 60_000L
    val uciGrams = if (csf > 0.0) uci / csf else 0.0
    val carbRebound = recentAlarm && (cob > 0.0 || uciGrams >= 0.3)
    val artifactRebound = recentAlarm &&
        cob == 0.0 &&
        delta > 0.40 * 18.0 &&
        shortDelta > 0.30 * 18.0 &&
        bg < 9.4 * 18.0
    return LoRebWindow(
        lookbackMinutes = lookbackMinutes,
        recentAlarm = recentAlarm,
        carbRebound = carbRebound,
        artifactRebound = artifactRebound,
        active = recentLowReboundGuardEnabled && (carbRebound || artifactRebound),
    )
}

internal enum class FastRiseSizeTier {
    OffTest,
    OffLoReb,
    OffNotLibre,
    OffTempTarget,
    Size0201,
    Size0602,
    Size0653,
    Size0504,
    Uncapped0564,
    Size0900,
    Size0850,
    Size0750,
    Uncapped0707,
    Size0700,
    Uncapped0608,
    Size0759,
    None,
}

internal data class FastRiseSizeDecision(
    val factor: Double,
    val tier: FastRiseSizeTier,
)

internal data class FastRiseSizeInput(
    val bg: Double,
    val delta: Double,
    val shortDelta: Double,
    val longDelta: Double,
    val rawDelta5: Double,
    val aapsDelta1: Double,
    val cob: Double,
    val iob: Double,
    val maxIob: Double,
    val microBolus: Double,
    val threshold: Double,
    val hour: Int,
    val slopeRatio: Double = 1.0,
    val libreActive: Boolean = true,
    val tempTargetSet: Boolean = false,
    val fastRiseSettingOn: Boolean = true,
    val loRebWindowActive: Boolean = false,
)

// The three Libre FastRise size tiers from UKF3426. Deltas are mg/dL per five minutes.
// slopeRatio matches determine_basal: compensated delta = delta / slopeRatio, and 1.0 leaves
// the delta unchanged. An active LoReb window, or the test setting off, leaves the SMB at 1.0.
// Sensor-glitch cuts and the late taper are not part of this decision.
internal fun fastRiseSizeDecision(input: FastRiseSizeInput): FastRiseSizeDecision {
    val tier = when {
        !input.fastRiseSettingOn -> FastRiseSizeTier.OffTest
        input.loRebWindowActive -> FastRiseSizeTier.OffLoReb
        !input.libreActive -> FastRiseSizeTier.OffNotLibre
        input.tempTargetSet -> FastRiseSizeTier.OffTempTarget
        else -> fastRiseSizeTier(input)
    }
    val factor = when (tier) {
        FastRiseSizeTier.Size0201 -> 0.2
        FastRiseSizeTier.Size0602 -> 0.6
        FastRiseSizeTier.Size0653 -> 0.65
        FastRiseSizeTier.Size0504 -> 0.5
        FastRiseSizeTier.Size0900 -> 0.9
        FastRiseSizeTier.Size0850 -> 0.85
        FastRiseSizeTier.Size0750 -> 0.75
        FastRiseSizeTier.Size0700 -> 0.7
        FastRiseSizeTier.Size0759 -> 0.75
        else -> 1.0
    }
    return FastRiseSizeDecision(factor, tier)
}

private fun fastRiseSizeTier(input: FastRiseSizeInput): FastRiseSizeTier {
    val delta = input.delta / input.slopeRatio
    val shortDelta = input.shortDelta / input.slopeRatio
    val longDelta = input.longDelta / input.slopeRatio
    val mainGate = input.bg > 6.0 * 18.0 &&
        input.bg < 12.0 * 18.0 &&
        input.cob <= 25.0 &&
        delta >= 0.25 * 18.0 &&
        shortDelta >= 0.10 * 18.0 &&
        (input.iob > 0.12 * input.maxIob || input.hour >= 22 || input.hour <= 5) &&
        input.rawDelta5 >= 0.25 * 18.0 &&
        input.aapsDelta1 >= 0.25 * 18.0
    if (mainGate) {
        return when {
            delta >= 1.0 * 18.0 && shortDelta >= 1.0 * 18.0 && longDelta >= 1.0 * 18.0 ->
                FastRiseSizeTier.Size0201
            delta >= 0.55 * 18.0 && shortDelta >= 0.30 * 18.0 && delta < 1.0 * 18.0 && shortDelta < 1.0 * 18.0 ->
                when {
                    input.bg > 8.8 * 18.0 -> FastRiseSizeTier.Size0602
                    input.bg > 8.0 * 18.0 -> FastRiseSizeTier.Size0653
                    input.bg <= 8.0 * 18.0 && input.microBolus > input.threshold -> FastRiseSizeTier.Size0504
                    input.bg <= 8.0 * 18.0 && input.microBolus <= input.threshold -> FastRiseSizeTier.Uncapped0564
                    else -> FastRiseSizeTier.None
                }
            delta >= 0.25 * 18.0 && shortDelta >= 0.15 * 18.0 && delta < 0.55 * 18.0 && shortDelta < 0.55 * 18.0 ->
                when {
                    input.bg > 8.8 * 18.0 -> FastRiseSizeTier.Size0900
                    input.bg > 8.0 * 18.0 -> FastRiseSizeTier.Size0850
                    input.bg <= 8.0 * 18.0 &&
                        (input.microBolus > input.threshold || (input.hour <= 8 && input.hour >= 3)) ->
                        FastRiseSizeTier.Size0750
                    else -> FastRiseSizeTier.Uncapped0707
                }
            else -> FastRiseSizeTier.None
        }
    } else if (
        delta >= 0.25 * 18.0 &&
        shortDelta >= 0.10 * 18.0 &&
        delta < 0.35 * 18.0 &&
        input.rawDelta5 >= 0.25 * 18.0 &&
        input.aapsDelta1 >= 0.25 * 18.0
    ) {
        return if (input.microBolus > input.threshold || input.hour <= 8) {
            FastRiseSizeTier.Size0700
        } else {
            FastRiseSizeTier.Uncapped0608
        }
    } else if (
        delta >= 0.9 * 18.0 &&
        shortDelta >= 0.7 * 18.0 &&
        input.bg > 11.5 * 18.0 &&
        input.bg < 13.5 * 18.0 &&
        input.iob > input.threshold &&
        input.cob <= 25.0 &&
        input.rawDelta5 >= 0.9 * 18.0 &&
        input.aapsDelta1 >= 0.9 * 18.0
    ) {
        return FastRiseSizeTier.Size0759
    }
    return FastRiseSizeTier.None
}

internal data class FastRiseSmbResult(
    val microBolus: Double,
    val reason: String,
    val tier: FastRiseSizeTier,
)

// Applies one FastRise size decision to an SMB that is already rounded to the pump step.
// roundSmbTo is 1 / bolus increment. A factor of 1 leaves the SMB as it is.
internal fun fastRiseAdjustedMicroBolus(
    microBolus: Double,
    roundSmbTo: Double,
    loReb: LoRebWindow,
    input: FastRiseSizeInput,
): FastRiseSmbResult {
    val decision = fastRiseSizeDecision(
        input.copy(microBolus = microBolus, loRebWindowActive = loReb.active)
    )
    val adjusted = if (decision.factor < 1.0 && microBolus > 0.0 && roundSmbTo > 0.0) {
        floor(microBolus * decision.factor * roundSmbTo) / roundSmbTo
    } else {
        microBolus
    }
    val reason = when {
        !input.fastRiseSettingOn -> "FastRise tiers OFF (test). "
        loReb.active -> "FastRise tiers OFF (LoReb ${loReb.lookbackMinutes}min). "
        !input.libreActive -> "FastRise tiers OFF (not Libre). "
        input.tempTargetSet -> "FastRise tiers OFF (temp target). "
        adjusted != microBolus -> "FastRise x${decision.factor} SMB $microBolus -> $adjusted. "
        else -> ""
    }
    return FastRiseSmbResult(adjusted, reason, decision.tier)
}

internal data class ShowerTwilightInput(
    val hour: Int,
    val bg: Double,
    val steps60: Int,
    val cob: Double,
    val tempTargetSet: Boolean,
    val delta: Double,
    val shortDelta: Double,
    val iobThUser: Int,
    val rawDelta5: Double,
    val aapsDelta1: Double,
    val microBolus: Double,
    val iob: Double,
    val maxIob: Double,
    /** Minutes since the Shower12 automation fired (its Shwr12 note), null when it has not fired since the app started. */
    val showerMinutesAgo: Int? = null,
)

/** The shower cap only runs this long after a Shwr12 note (2026-11-19, per explicit request). */
internal const val SHOWER_CAP_MINUTES = 15

internal data class ShowerTwilightResult(
    val microBolus: Double,
    val reason: String,
    // True when a morning gate matched, even if the SMB did not change.
    val matched: Boolean,
    /** Insulin the step-gated cap took off, for the steps arrow (see [stepCutUnits]). */
    val stepCut: Double = 0.0,
)

// Morning SMB cap from 3.2.1, hours 5 to 9. The quieter step gate is checked first.
// determine_basal applies this before the FastRise size tiers.
// 2026-11-19, per explicit request: only in the 15 minutes after a Shwr12 note. Before this it ran on every fast morning
// rise under 8.0 with no shower at all (Live 19 Nov 09:34-09:40: SMBs cut to 0.05 U and then 0 while BG rose 6.9 -> 8.0).
internal fun showerTwilightSmb(input: ShowerTwilightInput): ShowerTwilightResult {
    val afterShower = input.showerMinutesAgo != null && input.showerMinutesAgo <= SHOWER_CAP_MINUTES
    val morning = afterShower &&
        input.hour in 5..9 &&
        input.bg <= 8.0 * 18.0 &&
        input.cob <= 0.0 &&
        !input.tempTargetSet &&
        input.iobThUser < 71
    val quietSteps = morning &&
        input.steps60 < 10 &&
        input.delta >= 0.25 * 18.0 &&
        input.shortDelta >= 0.1 * 18.0 &&
        input.rawDelta5 >= 0.25 * 18.0 &&
        input.aapsDelta1 >= 0.25 * 18.0
    val busierSteps = morning &&
        input.steps60 < 100 &&
        input.delta >= 0.35 * 18.0 &&
        input.shortDelta >= 0.15 * 18.0 &&
        input.rawDelta5 >= 0.35 * 18.0 &&
        input.aapsDelta1 >= 0.35 * 18.0
    if (!quietSteps && !busierSteps) return ShowerTwilightResult(input.microBolus, "", matched = false)

    val perSmbCap = 0.04 * input.maxIob
    val iobCeiling = 0.09 * input.maxIob
    var smb = input.microBolus
    val reason = StringBuilder()
    if (smb > perSmbCap) {
        smb = perSmbCap
        reason.append("Shower SMB cap ${twoDecimals(smb)}. ")
    }
    if (smb + input.iob > iobCeiling) {
        smb = iobCeiling - input.iob
        reason.append("Shower IOB ceiling ${twoDecimals(smb)}. ")
    }
    if (!quietSteps) reason.append("Shower time. ")
    return ShowerTwilightResult(smb, reason.toString(), matched = true, stepCut = (input.microBolus - smb.coerceAtLeast(0.0)).coerceAtLeast(0.0))
}

internal data class MorningThenGlitchResult(
    val microBolus: Double,
    val reason: String,
    /** See [ShowerTwilightResult.stepCut]. */
    val stepCut: Double = 0.0,
)

// Morning cap first. A match, even one that leaves the SMB unchanged, skips the glitch cuts.
internal fun morningThenGlitch(
    showerInput: ShowerTwilightInput,
    glitchInput: SensorGlitchInput,
): MorningThenGlitchResult {
    val shower = showerTwilightSmb(showerInput)
    if (shower.matched) return MorningThenGlitchResult(shower.microBolus, shower.reason, shower.stepCut)
    val glitch = sensorGlitchSmb(glitchInput.copy(microBolus = shower.microBolus))
    return MorningThenGlitchResult(glitch.microBolus, shower.reason + glitch.reason)
}

private fun twoDecimals(value: Double): Double =
    (value * 100.0).roundToInt() / 100.0

internal data class SensorGlitchInput(
    val bgAcceleration: Double,
    val delta: Double,
    val shortDelta: Double,
    val longDelta: Double,
    val iob: Double,
    val cob: Double,
    val bg: Double,
    val hour: Int,
    val tempTargetSet: Boolean,
    val targetBg: Double,
    val rawDelta5: Double,
    val aapsDelta1: Double,
    val microBolus: Double,
)

internal data class SensorGlitchResult(
    val microBolus: Double,
    val reason: String,
)

// Sensor-glitch SMB cuts from 3.2.1. The first matching gate wins.
// determine_basal applies these after the morning cap, and only when that cap did not match.
// The FastRise switch does not turn these cuts off.
internal fun sensorGlitchSmb(input: SensorGlitchInput): SensorGlitchResult {
    val smb = input.microBolus
    val delta = input.delta
    val shortDelta = input.shortDelta
    val longDelta = input.longDelta
    val bg = input.bg

    if (input.bgAcceleration > 0.30 * 18.0 && delta >= 0.50 * 18.0 && input.iob < 0.70) {
        val cut = smb * 0.7
        return SensorGlitchResult(cut, "Low IOB accel glitch 0.712 SMB ${twoDecimals(cut)}. ")
    }
    if (delta >= 0.40 * 18.0 &&
        shortDelta <= 0.5 * delta &&
        longDelta <= 0.10 * delta &&
        input.cob <= 20.0 &&
        bg < 10.0 * 18.0
    ) {
        val cut = smb * 0.5
        return SensorGlitchResult(cut, "Sensor swing 0.511 SMB ${twoDecimals(cut)}. ")
    }
    if (delta >= 0.50 * 18.0 &&
        shortDelta >= 0.40 * 18.0 &&
        longDelta <= 0.15 * 18.0 &&
        bg < 10.0 * 18.0
    ) {
        val cut = smb * 0.5
        return SensorGlitchResult(cut, "Sensor swing 0.512 SMB ${twoDecimals(cut)}. ")
    }
    if (delta >= 0.50 * 18.0 &&
        input.hour >= 18 &&
        input.cob > 10.0 &&
        delta <= 0.95 * 18.0 &&
        bg < 10.0 * 18.0
    ) {
        val cut = smb * 0.7
        return SensorGlitchResult(cut, "Post carb swing 0.713 SMB ${twoDecimals(cut)}. ")
    }
    if (delta >= 0.25 * 18.0 &&
        shortDelta >= 0.20 * 18.0 &&
        bg < 10.0 * 18.0 &&
        input.tempTargetSet &&
        input.targetBg <= 4.1 * 18.0 &&
        input.rawDelta5 >= 0.25 * 18.0 &&
        input.aapsDelta1 >= 0.25 * 18.0
    ) {
        val cut = smb * 0.5
        return SensorGlitchResult(cut, "Low temp target SMB ${twoDecimals(cut)}. ")
    }
    if (delta > 1.0 * 18.0 && longDelta < -0.05 * 18.0 && bg < 162.0) {
        return SensorGlitchResult(0.0, "Glitch zero SMB. ")
    }
    if (shortDelta >= 0.25 * 18.0 &&
        longDelta <= 0.08 * 18.0 &&
        shortDelta >= 3.0 * (longDelta + 0.01)
    ) {
        val cut = smb * 0.7
        return SensorGlitchResult(cut, "Short spike 0.713 SMB ${twoDecimals(cut)}. ")
    }
    return SensorGlitchResult(smb, "")
}

internal data class SmbStepResult(
    val microBolus: Double,
    val reason: String,
    /** Extra lines for the script debug, one per line. Empty when the step had nothing to add. */
    val console: String = "",
    /** Insulin a step-count rule took off the SMB, for the steps arrow (see [stepCutUnits]). 0 for every other rule. */
    val stepCut: Double = 0.0,
)

/**
 * The insulin steps took off a delivered SMB, for the red steps arrow on the main graph (2026-10-29, per explicit request):
 * the direct step cuts plus the SMB scaled by [multiplier] (the step activity ratio and the dura boost halved while walking,
 * see `stepInsulinMultiplier`). The second part is an estimate: once caps apply, the SMB does not follow insulinReq exactly.
 * Null below 0.01 U, so the reason gets no StepCut token.
 */
internal fun stepCutUnits(microBolus: Double, direct: Double, multiplier: Double): Double? {
    val cut = direct + microBolus * (multiplier - 1.0).coerceAtLeast(0.0)
    return if (cut >= 0.01) twoDecimals(cut) else null
}

// Early-morning and twilight run only when the FastRise size cascade did not take a branch,
// and only for Libre with no temp target. The test switch and an active LoReb window skip the
// size tiers, and these two cuts still run.
internal fun earlyMorningFollowOnAllowed(
    tier: FastRiseSizeTier,
    libreActive: Boolean,
    tempTargetSet: Boolean,
): Boolean = libreActive && !tempTargetSet &&
    (tier == FastRiseSizeTier.None ||
        tier == FastRiseSizeTier.OffTest ||
        tier == FastRiseSizeTier.OffLoReb)

internal data class EarlyMorningTwilightInput(
    val hour: Int,
    val iob: Double,
    val maxIob: Double,
    val cob: Double,
    val immediateRawDelta5: Double,
    val rawDelta15: Double,
    val bg: Double,
    val delta: Double,
    val shortDelta: Double,
    val steps60: Int,
    val microBolus: Double,
)

// Hours 6 to 9 use the raw 5-minute rise. A missing 15-minute raw (9999) does not block the cut.
// Hours 6 to 8 with very few steps use the smaller twilight cap instead, and only if the raw cut did not match.
internal fun earlyMorningThenTwilight(input: EarlyMorningTwilightInput): SmbStepResult {
    val raw15Ok = input.rawDelta15 >= 9999.0 ||
        (input.rawDelta15 >= 0.2 * 18.0 && input.immediateRawDelta5 > input.rawDelta15 * 1.5)
    if (input.hour in 6..9 &&
        input.iob > 0.075 * input.maxIob &&
        input.cob <= 25.0 &&
        input.immediateRawDelta5 >= 0.5 * 18.0 &&
        raw15Ok
    ) {
        val cut = input.microBolus * 0.8
        return SmbStepResult(cut, "Early morning raw rise x0.8 SMB ${twoDecimals(cut)}. ")
    }
    if (input.hour in 6..8 &&
        input.bg < 9.0 * 18.0 &&
        input.delta < 1.0 * 18.0 &&
        input.shortDelta < 1.0 * 18.0 &&
        input.steps60 < 10 &&
        input.cob <= 25.0
    ) {
        var smb = input.microBolus
        val reason = StringBuilder()
        val perSmb = 0.02 * input.maxIob
        if (smb > perSmb) {
            smb = perSmb
            reason.append("Twilight SMB cap ${twoDecimals(smb)}. ")
        }
        val ceiling = 0.09 * input.maxIob
        if (smb + input.iob > ceiling) {
            smb = ceiling - input.iob
            reason.append("Twilight IOB ceiling ${twoDecimals(smb)}. ")
        }
        reason.append("Twilight hours. ")
        return SmbStepResult(smb, reason.toString(), stepCut = (input.microBolus - smb.coerceAtLeast(0.0)).coerceAtLeast(0.0))
    }
    return SmbStepResult(input.microBolus, "")
}

// A lot of walking cuts the SMB to 70% when it is already above the FastRise threshold.
// 2026-11-25, per explicit request (same as 3426): S180 > 1500 on its own (S30 <= 1500 and S60 <= 800, so the walk is
// over) only cuts to 90%. 24 Nov 13:12-13:43 Live: S5/S15/S30 0, S60 under 800, S180 5065 kept the 70% cut on.
internal fun highStepsSmbCut(
    microBolus: Double,
    threshold: Double,
    steps30: Int,
    steps60: Int,
    steps180: Int,
): SmbStepResult {
    if (microBolus <= threshold) return SmbStepResult(microBolus, "")
    if (steps30 > 1500 || steps60 > 800) {
        val cut = microBolus * 0.70
        return SmbStepResult(cut, "High steps x0.7 SMB ${twoDecimals(cut)}. ", stepCut = microBolus - cut)
    }
    if (steps180 > 1500) {
        val cut = microBolus * 0.90
        return SmbStepResult(cut, "High steps (S180 only) x0.9 SMB ${twoDecimals(cut)}. ", stepCut = microBolus - cut)
    }
    return SmbStepResult(microBolus, "")
}

// Predicted glucose in mmol/L. The caller chooses the 5 minute change: UKF for HP2, plain
// Libre raw for HP1. Both use this same shape.
/**
 * Rule A (2026-10-26, per explicit request): true when the hypoprediction [hp2Mmol] is below [limitMmol], so no SMB is
 * given (temp basal still works). A limit of 0 or less turns the rule off. 26 Oct: HP2 was 3.9-5.1 while 3.15 U of SMBs
 * followed a 2.2 U meal bolus, and BG later fell from 10.9 to 3.8.
 */
/**
 * Profile strength in % for the Mcap SMB cap (2026-10-26, per explicit request): 100 = the Standard Tier A profile (the
 * Standard 100 setting, else the Standard role). From the real values: its ISF divided by the current ISF (both now, the
 * current one with its percentage). Only when one of them is missing, from the name: the number in it times the
 * percentage ("Profile150" at 100% = 150).
 */
internal fun profileStrengthPercent(referenceIsfMgdl: Double?, currentIsfMgdl: Double?, profileName: String, percentage: Int): Double {
    if (referenceIsfMgdl != null && currentIsfMgdl != null && referenceIsfMgdl > 0.0 && currentIsfMgdl > 0.0)
        return referenceIsfMgdl / currentIsfMgdl * 100.0
    val fromName = Regex("""\d+""").find(profileName)?.value?.toDoubleOrNull() ?: 100.0
    return fromName * percentage / 100.0
}

/**
 * The 30 min SMB cap for Mcap (2026-10-26, per explicit request): 2.1 U at 100% or weaker, smaller for a stronger profile
 * (2.1 x 100 / strength: 1.6 U at 130%, 1.4 U at 150%), and half that while walking. Replayed over 5-26 Oct: 4 U more held
 * back before lows by the profile scaling and 2 U more by the walking half, none before a BG above 12 within 3 hours.
 */
/** Older hourly steps alone must not halve the cap after recent activity has stopped. */
internal fun mcapWalking(steps5: Int, steps30: Int): Boolean = steps5 > 20 || steps30 > 100

internal fun mcapSmbCap30Min(strengthPercent: Double, walking: Boolean, walkingScale: Double = 0.5): Double =
    2.1 * 100.0 / strengthPercent.coerceAtLeast(100.0) * (if (walking) walkingScale else 1.0)

/**
 * Walking cut on a confirmed rise (2026-11-24, per explicit request): what walking multiplies the 30 min SMB cap and the
 * activity factor by. 0.5 as before; 0.75 at BG >= 8.0 mmol and 1.0 (no cut) at BG >= 10.0 mmol, but only while rising
 * (Delta and short average delta both >= 0.15 mmol) and HP2 > 6.0 mmol. 24 Nov Live: BG 6.2 -> 11.4 over 1.5 h of walking
 * (S5 117-541) with the walking-halved cap at 0.65 U / 30 min on Profile150 (162%), Req 2-6 U and almost no SMB.
 * The halving stays below 8.0, when not rising, and when HP2 is 6.0 or less (17 Oct walking low: BG 9.9 -> 3.6).
 */
internal fun walkingRiseScale(bgMgdl: Double, deltaMgdl: Double, shortDeltaMgdl: Double, hp2Mmol: Double?): Double {
    val rising = deltaMgdl >= 2.7 && shortDeltaMgdl >= 2.7
    if (!rising || hp2Mmol == null || hp2Mmol <= 6.0) return 0.5
    return when {
        bgMgdl >= 180.2 -> 1.0   // 10.0 mmol
        bgMgdl >= 144.1 -> 0.75  // 8.0 mmol
        else            -> 0.5
    }
}

internal fun hp2BlocksSmb(hp2Mmol: Double, limitMmol: Double): Boolean = limitMmol > 0.0 && hp2Mmol < limitMmol

/**
 * The limit Rule A compares HP2 against (2026-12-26, per explicit request). The preference is only an on and off
 * switch now: 0 or less keeps Rule A off, as it always did, and any other value arms the rule with the TRUE TARGET
 * as the limit. Rule A blocks the SMB outright, so it asks whether the prediction is under the target itself, not
 * under the SMB target offset, which is only what an SMB has to clear.
 */
internal fun hp2NoSmbLimitMmol(preferenceMmol: Double, trueTargetMmol: Double): Double =
    if (preferenceMmol > 0.0) trueTargetMmol else 0.0

internal fun hypoPrediction2Mmol(bg: Double, shortDelta: Double, rawDelta5: Double, iob: Double, cob: Double): Double {
    val mmol = 18.0182
    return (bg / mmol - iob) +
        0.25 * (shortDelta / mmol) +
        0.25 * (rawDelta5 / mmol) +
        cob / 12.0
}

// Shrinks the dura boost as insulin on board rises. Full boost at 1.5 U and below, 30% of the
// boost at 3.0 U and above. A 2 hour prediction above 7.0 mmol/L keeps the full boost.
internal fun duraIobTaperFactor(iob: Double, hpMmol: Double?): Double {
    val start = 1.5
    val end = 3.0
    val floor = 0.3
    return when {
        hpMmol != null && hpMmol > 7.0 -> 1.0
        iob <= start                    -> 1.0
        iob >= end                      -> floor
        else                            -> 1.0 - (1.0 - floor) * (iob - start) / (end - start)
    }
}

// 2026-10-24, per explicit request: half the dura boost while walking (the walking test of activityFactor), on top of the IOB
// taper. A high prediction does not skip it, as it does the taper: walking makes the insulin on board work harder than the
// prediction shows. 24 Oct Live: dura about 1.9 at the start of a walk gave 1.1 U of SMB and a 1 U/h temp in 15 minutes,
// then BG fell from 7.6 to 4.3.
internal fun duraWalkingFactor(steps5: Int, steps30: Int, steps60: Int): Double =
    if (isWalking(steps5, steps30, steps60)) 0.5 else 1.0

// Extra 25% cut in the day when FastRise already reduced the SMB, the person is walking a little,
// and the predicted glucose is at or below the current SMB target offset. 3.2.1 marks the step counts as a first guess.
// 2026-12-26, per explicit request: the 6.5 mmol it used to compare against is gone. The offset is worked out every run
// and already says what an SMB has to clear, so the cut now moves with it instead of with a fixed number.
internal fun littleWalkingSmbCut(
    microBolus: Double,
    uncappedMicroBolus: Double,
    hour: Int,
    steps5: Int,
    steps15: Int,
    steps30: Int,
    steps60: Int,
    hypoPrediction2: Double?,
    targetBgOffsetMmol: Double,
): SmbStepResult {
    val daytime = hour in 9..20
    val moving = steps60 > 300 || steps30 > 100 || steps15 > 30 || steps5 > 10
    val lowAhead = hypoPrediction2 != null && targetBgOffsetMmol > 0.0 && hypoPrediction2 <= targetBgOffsetMmol
    if (microBolus != uncappedMicroBolus && daytime && moving && lowAhead) {
        val cut = microBolus * 0.75
        return SmbStepResult(cut, "Little walking x0.75 SMB ${twoDecimals(cut)}. ", stepCut = microBolus - cut)
    }
    return SmbStepResult(microBolus, "")
}

// A recent boost, a night skip, or a real meal can put the pre-FastRise SMB back.
// After UamBst, high IOB and no carbs hold that restore back, then let it return over 15 minutes.
internal fun fastRiseBoostRestore(
    microBolus: Double,
    uncappedMicroBolus: Double,
    smbBoostRecent: Boolean,
    nightFrSkipActive: Boolean,
    uamBoostRecent: Boolean,
    uamBstMinutesAgo: Int,
    iob: Double,
    maxIob: Double,
    cob: Double,
    riseHold: Boolean = false,
): SmbStepResult {
    if ((!smbBoostRecent && !nightFrSkipActive) || microBolus == uncappedMicroBolus) {
        return SmbStepResult(microBolus, "")
    }
    val hold = !riseHold && uamBoostRecent && iob >= 0.18 * maxIob && cob <= 0.0
    if (!hold) {
        return SmbStepResult(uncappedMicroBolus, "Boost restore SMB ${twoDecimals(uncappedMicroBolus)}. ")
    }
    val factor = when {
        uamBstMinutesAgo <= 5 -> 1.0
        uamBstMinutesAgo <= 15 -> 0.75
        else -> 0.0
    }
    if (factor <= 0.0) return SmbStepResult(microBolus, "UamBst hold keeps SMB ${twoDecimals(microBolus)}. ")
    val blended = microBolus + (uncappedMicroBolus - microBolus) * factor
    return SmbStepResult(blended, "UamBst taper x${twoDecimals(factor)} SMB ${twoDecimals(blended)}. ")
}

// True when a boost mark is still inside its window, or carbs are at least 9 g, and the rise is real.
// A missing 5 minute raw change stays false so a gap cannot skip the FastRise cuts.
internal fun smbBoostRecentNow(
    bolusGiven: Boolean,
    bolusGivenMild: Boolean,
    bolusGivenBg3: Boolean,
    uamBoost: Boolean,
    cob: Double,
    rawDelta5: Double?,
    longAvgDelta: Double,
): Boolean {
    val markedOrMeal = bolusGiven || bolusGivenMild || bolusGivenBg3 || uamBoost || cob >= 9.0
    return markedOrMeal && (rawDelta5 ?: -9999.0) >= 1.8 && longAvgDelta > -1.8
}

internal data class SmbStackResult(
    val microBolus: Double,
    val reason: String,
    val stackStart: Long,
)

// SMBs closer than 70 seconds over the last 5 minutes start a 10 minute stack.
// The first cycle of a new stack stays full size. Later cycles lose 10%.
// After 4 minutes, and only when IOB is already high, the cut grows. Night uses a lower IOB bar.
// A gap above 70 seconds clears the stack.
internal fun smbStackTrim(
    microBolus: Double,
    smbIntervalSec: Double,
    stackStart: Long,
    nowMs: Long,
    hour: Int,
    iob: Double,
    maxIob: Double,
): SmbStackResult {
    if (smbIntervalSec <= 70.0 && microBolus > 0.0) {
        if (stackStart == 0L || nowMs - stackStart >= 10 * 60 * 1000L) {
            return SmbStackResult(microBolus, "SMB stacking <=70s: new 10min stack window, full size ", nowMs)
        }
        val stackAgeMin = (nowMs - stackStart) / 60000.0
        val overnight = hour >= 22 || hour < 8
        val gate = if (overnight) 0.15 else 0.35
        val highIob = iob >= gate * maxIob
        val trim = if (highIob && stackAgeMin >= 4.0) {
            (0.25 + 0.10 * ((stackAgeMin - 4.0) / 2.0).toInt()).coerceAtMost(0.45)
        } else {
            0.10
        }
        val cut = microBolus * (1.0 - trim)
        return SmbStackResult(
            cut,
            "SMB stacking <=70s: microBolus x${twoDecimals(1.0 - trim)} (age ${twoDecimals(stackAgeMin)}min, IOB ${twoDecimals(iob)}) = ${twoDecimals(cut)} ",
            stackStart,
        )
    }
    return SmbStackResult(microBolus, "", 0L)
}

// While the under-7.5 mark is inside 10 minutes, and glucose is still under 7.5, the SMB is 0.
internal fun sub75CooldownCut(microBolus: Double, cooldown: Boolean, bg: Double): SmbStepResult {
    if (cooldown && bg < 135.1) {
        return SmbStepResult(0.0, "Under 7.5 cooldown SMB ${twoDecimals(microBolus)} -> 0. ")
    }
    return SmbStepResult(microBolus, "")
}

// The LoReb window already turns the size tiers off. This is the extra SMB trim from 3.2.1.
internal fun loRebSmbTrim(microBolus: Double, windowActive: Boolean, guardEnabled: Boolean): SmbStepResult {
    if (!guardEnabled || !windowActive || microBolus <= 0.10) return SmbStepResult(microBolus, "")
    val cut = if (microBolus <= 0.25) microBolus * 0.75 else microBolus * 0.5
    return SmbStepResult(cut, "Low rebound SMB ${twoDecimals(microBolus)} -> ${twoDecimals(cut)}. ")
}

// Later FastRise requests shrink after a lot of SMB, after UamBst, or when IOB is already high and carbs are gone.
internal fun lateFastRiseTaper(
    microBolus: Double,
    fastRiseNow: Boolean,
    iob: Double,
    maxIob: Double,
    cob: Double,
    smbSum30: Double,
    uamBoostRecent: Boolean = false,
    riseHold: Boolean = false,
    hp1Mmol: Double? = null,
): SmbStepResult {
    val iobHighNoCob = iob >= 0.18 * maxIob && cob <= 0.0
    val laterRise = !riseHold && (uamBoostRecent || iobHighNoCob)
    if ((!fastRiseNow && !uamBoostRecent) || microBolus <= 0.0) return SmbStepResult(microBolus, "")
    val factor = when {
        laterRise -> if ((hp1Mmol ?: 0.0) >= 6.0) 0.70 else 0.50
        smbSum30 >= 1.9 -> 0.50
        smbSum30 >= 1.5 -> 0.75
        else -> 1.0
    }
    if (factor >= 1.0) return SmbStepResult(microBolus, "")
    val cut = microBolus * factor
    val why = when {
        uamBoostRecent -> "after UamBst"
        iobHighNoCob -> "high IOB"
        else -> "SMB 30 min ${twoDecimals(smbSum30)}U"
    }
    return SmbStepResult(cut, "Late FastRise $why x${twoDecimals(factor)} SMB ${twoDecimals(cut)}. ")
}

/**
 * The walking brake on a late fast rise (2026-12-31, per explicit request): while a fast rise is running, glucose is over
 * 8.0 mmol/L or the insulin on board is already over a share of max IOB, and more than [FAST_RISE_WALKING_STEPS_60] steps
 * were counted in the last hour, the SMB is cut to [FAST_RISE_WALKING_SHARE] of its full size.
 *
 * [alreadyCutTo] is what [lateFastRiseTaper] already multiplied the SMB by, so the two together land on the share and never
 * below it. A taper that already took the SMB under the share is left alone. The cut is applied after the taper, and also
 * on the HpBudget path, because HpBudget and RiseRelief do not shrink the taper, they skip it: a branch inside it would be
 * jumped over on the cycles that need it most.
 *
 * 31 December Live 10:46-11:15 is the case this is for. 2.0 U of SMB went in between 8.5 and 11.4 mmol/L with 692 to 962
 * steps counted in the hour, glucose peaked at 11.4 and then fell to 3.25. Both of the older steps cuts were off for every
 * one of those cycles, because `stepBrakesOff` was on from 10:46: it turns the steps cuts off on a fast rise over 8.0
 * mmol/L, which is this exact shape. So this cut is deliberately not gated on `stepBrakesOff`. It is the first rule here
 * that uses a high step count to cut the loop's own SMB on a high, rather than to hold back a boost.
 *
 * The first burst of a rise is left alone on purpose. On 31 December 1.05 U went in at 10:23-10:27 with only 183 to 459
 * steps in the hour, under the gate, and that burst was wanted.
 *
 * The hour window is coarse. At 10:43-10:50 the 5-minute count was already 0 while the hour still read 774, so the cut
 * stays on for up to an hour after the walk stops. That is wanted here, because the sensitivity from a walk outlasts it.
 */
internal fun fastRiseWalkingCut(
    microBolus: Double,
    fastRise: Boolean,
    bgMgdl: Double,
    iob: Double,
    maxIob: Double,
    steps60: Int,
    alreadyCutTo: Double = 1.0,
): SmbStepResult {
    if (!fastRise || microBolus <= 0.0) return SmbStepResult(microBolus, "")
    if (bgMgdl <= 144.1 /* 8.0 mmol */ && iob <= FAST_RISE_WALKING_IOB_SHARE * maxIob) return SmbStepResult(microBolus, "")
    if (steps60 <= FAST_RISE_WALKING_STEPS_60) return SmbStepResult(microBolus, "")
    if (alreadyCutTo <= FAST_RISE_WALKING_SHARE) return SmbStepResult(microBolus, "")
    val cut = microBolus * (FAST_RISE_WALKING_SHARE / alreadyCutTo)
    return SmbStepResult(
        cut,
        " FastRise walking (Steps60M $steps60): x${twoDecimals(FAST_RISE_WALKING_SHARE)} of the full SMB, " +
            "${twoDecimals(microBolus)} -> ${twoDecimals(cut)} ",
        stepCut = microBolus - cut
    )
}

/** The share of the full SMB that is left on a late fast rise while walking (see [fastRiseWalkingCut]). */
internal const val FAST_RISE_WALKING_SHARE = 0.30

/** Steps in the last hour above which the walking brake holds (see [fastRiseWalkingCut]). */
internal const val FAST_RISE_WALKING_STEPS_60 = 500

/** The share of max IOB above which the walking brake holds even under 8.0 mmol/L, as in the fast-rise tiers. */
internal const val FAST_RISE_WALKING_IOB_SHARE = 0.12

/**
 * The 2.1 U per 30 min SMB cap. Since 2026-10-26 (per explicit request, "Mcap") the normal boluses of the last 30 minutes
 * ([bolusSum30]) count in it too, so SMBs pause after a large meal bolus; [smbSum30] itself stays SMB only, because other
 * rules read it. Replayed over 5-26 Oct: 0.87 U a day held back, incl. 2.05 U after the 26 Oct, 1.95 U after the 12 Oct and 1.95 U after the 22 Oct meal boluses that were followed by a low, and none before a BG above 12 within 4 hours.
 */
internal fun smbCap30Min(microBolus: Double, smbSum30: Double, bolusSum30: Double = 0.0, cap: Double = 2.1, capNote: String = ""): SmbStepResult {
    val allowance = (cap - smbSum30 - bolusSum30).coerceAtLeast(0.0)
    if (microBolus <= allowance) return SmbStepResult(microBolus, "")
    // Same wording as the 3426 master, so a client reads the same text from either.
    val bolusText = if (bolusSum30 > 0.0) " + ${twoDecimals(bolusSum30)}U bolus" else ""
    return SmbStepResult(
        allowance,
        " 30min SMB cap: ${twoDecimals(microBolus)} -> ${twoDecimals(allowance)} (last30min ${twoDecimals(smbSum30)}U$bolusText of ${twoDecimals(cap)}U cap$capNote) ",
        "Cumulative SMB cap: ${twoDecimals(smbSum30)}U$bolusText already delivered in last 30min vs ${twoDecimals(cap)}U cap -> microBolus ${twoDecimals(microBolus)} trimmed to ${twoDecimals(allowance)} "
    )
}

// Overnight delivery brake, as in the 3426 master: from 00:00 up to 08:00 the SMB delivery ratio is 0.03 lower, never below zero.
internal fun overnightSmbDeliveryRatio(smbRatio: Double, hour: Int): Double =
    if (hour in 0 until 8) (smbRatio - 0.03).coerceAtLeast(0.0) else smbRatio

/**
 * 2026-12-13, per explicit request: from 23:00 up to 07:00, while BG is 6.5-7.5 mmol, neither delta is -0.05 mmol or lower
 * and IOB is under 1.0 U, the SMB delivery ratio is at least NIGHT_SMB_RATIO_FLOOR. 13 Dec Live 01:00-03:20 and 05:00-07:40:
 * BG sat at 6.4-7.1, the loop asked for 0.1-0.5 U, but a ratio of 0.14-0.23 made almost every SMB smaller than one pump step.
 * Every cap after this (iobTH, stacking, steps, 30-min cap) still applies.
 */
internal fun nightSmbRatioFloor(ratio: Double, hour: Int, bgMgdl: Double, deltaMgdl: Double, shortDeltaMgdl: Double, iob: Double): Double {
    val night = hour >= 23 || hour < 7
    val inBand = bgMgdl >= 117.0 /* 6.5 mmol */ && bgMgdl <= 135.0 /* 7.5 mmol */
    val notFalling = deltaMgdl > -0.9 /* -0.05 mmol */ && shortDeltaMgdl > -0.9 /* -0.05 mmol */
    return if (night && inBand && notFalling && iob < NIGHT_SMB_LOW_IOB_U) ratio.coerceAtLeast(NIGHT_SMB_RATIO_FLOOR) else ratio
}

internal const val NIGHT_SMB_RATIO_FLOOR = 0.3
internal const val NIGHT_SMB_LOW_IOB_U = 1.0

// Overnight cadence floor, as in the 3426 master (added there after the 8 to 9 Sep 2026 hypo): from 22:00 to 04:00, while BG is
// under 8.0 mmol/L, at least 3 minutes between SMBs. It never shortens an interval that is already longer.
internal fun overnightSmbIntervalSec(intervalSec: Double, minuteOfDay: Int, bgMgdl: Double): Double =
    if ((minuteOfDay >= 1320 || minuteOfDay < 240) && bgMgdl < 144.0 && intervalSec < 180.0) 180.0 else intervalSec

// 00:00-04:00 is 0.6 U under 8.0 mmol/L. 22:00-00:00 is 1.0 U under 8.0. Otherwise 1.5 U, or 2.5 U on a HighRiseCapRelease.
internal fun smbCap10Min(microBolus: Double, smbSum10: Double, minuteOfDay: Int, bg: Double, highRiseCapRelease: Boolean = false): SmbStepResult {
    val bgUnder8 = bg < 144.0
    val cap = when {
        minuteOfDay < 240 && bgUnder8 -> 0.6
        minuteOfDay >= 1320 && bgUnder8 -> 1.0
        highRiseCapRelease -> 2.5
        else -> 1.5
    }
    val allowance = cap - smbSum10
    if (microBolus <= allowance) return SmbStepResult(microBolus, "")
    val cut = if (allowance > 0.0) allowance else 0.0
    return SmbStepResult(
        cut,
        " 10min SMB cap: ${twoDecimals(microBolus)} -> ${twoDecimals(cut)} (last10min ${twoDecimals(smbSum10)}U of ${twoDecimals(cap)}U cap) ",
        "Cumulative SMB cap: ${twoDecimals(smbSum10)}U already delivered in last 10min vs ${twoDecimals(cap)}U cap -> microBolus ${twoDecimals(microBolus)} trimmed to ${twoDecimals(cut)} "
    )
}

internal data class AfterFastRiseInput(
    val tier: FastRiseSizeTier,
    val libreActive: Boolean,
    val tempTargetSet: Boolean,
    val microBolus: Double,
    val roundSmbTo: Double,
    val earlyMorning: EarlyMorningTwilightInput,
    val threshold: Double,
    val steps30: Int,
    val steps60: Int,
    val steps180: Int,
    /** StepBrakesOff (2026-11-25): HP over 7.0 and BG over 8.0 mmol, so [highStepsSmbCut] does not cut. */
    val stepBrakesOff: Boolean = false,
    /** The SMB target offset in mmol/L, the limit the little walking cut compares the prediction against. 0.0 keeps it off. */
    val targetBgOffsetMmol: Double = 0.0,
    val loRebActive: Boolean,
    val loRebGuardEnabled: Boolean,
    val fastRiseNow: Boolean,
    val iob: Double,
    val maxIob: Double,
    val cob: Double,
    val smbSum30: Double,
    /** Normal boluses of the last 30 minutes, counted in the 30 min cap only (Mcap, 2026-10-26). */
    val bolusSum30: Double = 0.0,
    /** The 30 min cap in U (Mcap: smaller for a strong profile and while walking) and a note for the reason. */
    val cap30: Double = 2.1,
    val cap30Note: String = "",
    /** True when [cap30] is the halved walking cap, so the steps arrow counts what the half held back. */
    val cap30Walking: Boolean = false,
    /** What walking multiplied [cap30] by (0.5, or 0.75 on a confirmed rise, 2026-11-24). */
    val cap30WalkingScale: Double = 0.5,
    val smbSum10: Double,
    val minuteOfDay: Int,
    val bg: Double,
    val uncappedMicroBolus: Double,
    /** Step cut already taken off since [uncappedMicroBolus] (the shower tiers), so a boost restore gives it back too. */
    val stepCutSinceUncapped: Double = 0.0,
    val steps5: Int,
    val steps15: Int,
    val hypoPrediction2: Double?,
    val hp1Mmol: Double? = null,
    val smbBoostRecent: Boolean,
    val nightFrSkipActive: Boolean,
    val uamBoostRecent: Boolean,
    val uamBstMinutesAgo: Int,
    val sub75Cooldown: Boolean,
    val riseHold: Boolean = false,
    /** See [highRiseCapRelease]: the 30 min cap at least 3.2 U and the 10 min cap 2.5 U. */
    val highRiseCapRelease: Boolean = false,
    /** HpBudget (2026-12-08, same as 3426): no late taper and no 30/10 min caps; SMB may take HP2 down to 5.5 only. */
    val hpBudgetActive: Boolean = false,
    /** ISF in mg/dL per U, for the HpBudget limit. */
    val sensMgdl: Double = 0.0,
    /** RiseRelief (2026-12-08, same as 3426): no late taper; the caps stay. */
    val riseReliefActive: Boolean = false,
    /** A Tier 3 UAM boost won this cycle. HpBudget then never makes the SMB smaller than without HpBudget. */
    val uamBoostThisCycle: Boolean = false,
    /** This cycle's boost is the first UAM boost of a rise: the FastRise cuts go back and the 30/10 min caps are off. */
    val firstRiseBoost: Boolean = false,
)

/** HpBudget limit in U: what takes HP2 down to 5.5 mmol. 0 when HP2 or ISF is missing. */
internal fun hpBudgetUnits(hp2Mmol: Double?, sensMgdl: Double): Double =
    if (hp2Mmol == null || sensMgdl <= 0.0) 0.0 else ((hp2Mmol - 5.5) * 18.0182 / sensMgdl).coerceAtLeast(0.0)

/**
 * HighRiseCapRelease (2026-11-26, per explicit request, same as 3426): BG >= 10.0 mmol rising fast (Delta >= +0.3, SDelta >= +0.2
 * mmol / 5 min), minPredBG >= 8.0, IOB under 60% of max IOB, 06:00-24:00. 26 Nov Live 11:14-11:22: InsReq 3.6-7.1 U but SMBs
 * held to 0.05-0.15 U by the 2.1 / 1.5 U caps. Live 18-26 Nov: all 9 cap-cut episodes meeting these conditions stayed at 6.8
 * or more over the next 3 h (most 8+); the cap cuts at BG 8.5-9.0 that ended at 3.8-4.4 are outside it.
 */
internal fun highRiseCapRelease(bg: Double, delta: Double, shortDelta: Double, minPredBg: Double, iob: Double, maxIob: Double, minuteOfDay: Int): Boolean =
    bg >= 180.2 && delta >= 5.4 && shortDelta >= 3.6 && minPredBg >= 144.1 && iob < 0.6 * maxIob && minuteOfDay >= 360

// Order matches 3.2.1 after the size tiers: early morning, high steps, little walking,
// boost restore, LoReb trim, late taper, the two caps, then the under-7.5 pause.
internal fun afterFastRiseSmb(input: AfterFastRiseInput): SmbStepResult {
    // 2026-12-11, per explicit request (same as 3426): HpBudget never cuts a Tier 3 UAM boost. It was added to lift the caps,
    // but HP2 near 5.5 made it a much lower ceiling (10 Dec: 1.13 U boosts given as 0.25-0.5 U). The larger of the two wins.
    if (input.hpBudgetActive && input.uamBoostThisCycle) {
        val withBudget = afterFastRiseSmb(input.copy(uamBoostThisCycle = false))
        val withoutBudget = afterFastRiseSmb(input.copy(hpBudgetActive = false, uamBoostThisCycle = false))
        if (withoutBudget.microBolus <= withBudget.microBolus) return withBudget
        return withoutBudget.copy(
            reason = " HpBudget not used for UAM boost: ${twoDecimals(withBudget.microBolus)}U with it, " +
                "${twoDecimals(withoutBudget.microBolus)}U with the usual caps. " + withoutBudget.reason
        )
    }
    val reason = StringBuilder()
    val console = StringBuilder()
    var smb = input.microBolus
    var stepCut = input.stepCutSinceUncapped
    if (earlyMorningFollowOnAllowed(input.tier, input.libreActive, input.tempTargetSet)) {
        val early = earlyMorningThenTwilight(input.earlyMorning.copy(microBolus = smb))
        smb = early.microBolus
        reason.append(early.reason)
        stepCut += early.stepCut
    }
    val steps = if (input.stepBrakesOff) SmbStepResult(smb, "")
    else highStepsSmbCut(smb, input.threshold, input.steps30, input.steps60, input.steps180)
    smb = steps.microBolus
    reason.append(steps.reason)
    stepCut += steps.stepCut
    // 2026-12-26, per explicit request: the brakes take off this cut too. It was keyed to HP2 while the brakes are
    // keyed to HP1, and HP2 runs well below HP1, so a high with the brakes off could still lose 25% of its SMB.
    val walking = if (input.stepBrakesOff) SmbStepResult(smb, "")
    else littleWalkingSmbCut(
        targetBgOffsetMmol = input.targetBgOffsetMmol,
        microBolus = smb,
        uncappedMicroBolus = input.uncappedMicroBolus,
        hour = input.earlyMorning.hour,
        steps5 = input.steps5,
        steps15 = input.steps15,
        steps30 = input.steps30,
        steps60 = input.steps60,
        hypoPrediction2 = input.hypoPrediction2,
    )
    smb = walking.microBolus
    reason.append(walking.reason)
    stepCut += walking.stepCut
    val restored = fastRiseBoostRestore(
        microBolus = smb,
        uncappedMicroBolus = input.uncappedMicroBolus,
        smbBoostRecent = input.smbBoostRecent || input.firstRiseBoost,
        nightFrSkipActive = input.nightFrSkipActive,
        uamBoostRecent = input.uamBoostRecent,
        uamBstMinutesAgo = input.uamBstMinutesAgo,
        iob = input.iob,
        maxIob = input.maxIob,
        cob = input.cob,
        riseHold = input.riseHold,
    )
    if (restored.microBolus != smb && input.uncappedMicroBolus != smb) {
        // The restore gave back this share of the cuts since the uncapped SMB, step cuts included
        val givenBack = ((restored.microBolus - smb) / (input.uncappedMicroBolus - smb)).coerceIn(0.0, 1.0)
        stepCut *= 1.0 - givenBack
    }
    smb = restored.microBolus
    reason.append(restored.reason)
    val loReb = loRebSmbTrim(smb, input.loRebActive, input.loRebGuardEnabled)
    smb = loReb.microBolus
    reason.append(loReb.reason)
    if (input.hpBudgetActive) {
        // HpBudget replaces the late taper and both caps
        val budget = hpBudgetUnits(input.hypoPrediction2, input.sensMgdl)
        val before = smb
        if (smb > budget) smb = budget
        reason.append(" HpBudget: HP2 ${twoDecimals(input.hypoPrediction2 ?: 0.0)} allows ${twoDecimals(budget)}U, SMB ${twoDecimals(before)} -> ${twoDecimals(smb)} (30/10min caps off) ")
        // HpBudget skips the late taper, so the walking brake has to run here too, see fastRiseWalkingCut
        val walkingBrake = fastRiseWalkingCut(
            smb, input.fastRiseNow || input.uamBoostRecent, input.bg, input.iob, input.maxIob, input.steps60
        )
        smb = walkingBrake.microBolus
        reason.append(walkingBrake.reason)
        stepCut += walkingBrake.stepCut
        val sub75 = sub75CooldownCut(smb, input.sub75Cooldown, input.bg)
        smb = sub75.microBolus
        reason.append(sub75.reason)
        if (input.roundSmbTo > 0.0 && smb.isFinite()) smb = floor(smb * input.roundSmbTo) / input.roundSmbTo
        if (!smb.isFinite() || smb <= 0.0) smb = 0.0
        return SmbStepResult(smb, reason.toString(), console.toString(), stepCut)
    }
    // What the late taper below multiplied the SMB by, so the walking cut after it knows what is left to take
    var taperedTo = 1.0
    val beforeTaper = smb
    // 2026-12-31, per explicit request: RiseRelief only waives this halving while the insulin on board is still
    // low, see riseReliefWaivesLateFastRise.
    if (input.riseReliefActive && riseReliefWaivesLateFastRise(input.iob, input.maxIob)) {
        reason.append(" late FastRise skipped (RiseRelief, HP2 ${twoDecimals(input.hypoPrediction2 ?: 0.0)}) ")
    } else {
        if (input.riseReliefActive) {
            reason.append(" RiseRelief held back, IOB ${twoDecimals(input.iob)} of ${twoDecimals(input.maxIob)} U ")
        }
        val taper = lateFastRiseTaper(
            smb, input.fastRiseNow, input.iob, input.maxIob, input.cob, input.smbSum30, input.uamBoostRecent, input.riseHold, input.hp1Mmol
        )
        smb = taper.microBolus
        reason.append(taper.reason)
        taperedTo = if (beforeTaper > 0.0) smb / beforeTaper else 1.0
    }
    // The walking brake on a late fast rise, after the taper on purpose, see fastRiseWalkingCut
    val walkingBrake = fastRiseWalkingCut(
        smb, input.fastRiseNow || input.uamBoostRecent, input.bg, input.iob, input.maxIob, input.steps60, taperedTo
    )
    smb = walkingBrake.microBolus
    reason.append(walkingBrake.reason)
    stepCut += walkingBrake.stepCut
    if (input.firstRiseBoost) {
        // A2: the first UAM boost of a rise skips both caps; it still counts in them for the SMBs after it
        reason.append(" UamBst1st: 30/10min caps not applied ")
        val sub75 = sub75CooldownCut(smb, input.sub75Cooldown, input.bg)
        smb = sub75.microBolus
        reason.append(sub75.reason)
        if (input.roundSmbTo > 0.0 && smb.isFinite()) smb = floor(smb * input.roundSmbTo) / input.roundSmbTo
        if (!smb.isFinite() || smb <= 0.0) smb = 0.0
        return SmbStepResult(smb, reason.toString(), console.toString(), stepCut)
    }
    if (input.highRiseCapRelease) reason.append(" HighRiseCapRelease (BG ${twoDecimals(input.bg / 18.0182)}, IOB ${twoDecimals(input.iob)}) ")
    val cap30Used = if (input.highRiseCapRelease) max(input.cap30, 3.2) else input.cap30
    val cap30 = smbCap30Min(smb, input.smbSum30, input.bolusSum30, cap30Used, input.cap30Note)
    if (input.cap30Walking && !input.highRiseCapRelease) {
        // The same cap without the walking half: the difference is what walking alone held back
        val unhalved = smbCap30Min(smb, input.smbSum30, input.bolusSum30, input.cap30 / input.cap30WalkingScale.coerceIn(0.1, 1.0), input.cap30Note)
        stepCut += (unhalved.microBolus - cap30.microBolus).coerceAtLeast(0.0)
    }
    smb = cap30.microBolus
    reason.append(cap30.reason)
    if (cap30.console.isNotEmpty()) console.append(cap30.console).append('\n')
    val cap10 = smbCap10Min(smb, input.smbSum10, input.minuteOfDay, input.bg, input.highRiseCapRelease)
    smb = cap10.microBolus
    reason.append(cap10.reason)
    if (cap10.console.isNotEmpty()) console.append(cap10.console).append('\n')
    val sub75 = sub75CooldownCut(smb, input.sub75Cooldown, input.bg)
    smb = sub75.microBolus
    reason.append(sub75.reason)
    if (input.roundSmbTo > 0.0 && smb.isFinite()) smb = floor(smb * input.roundSmbTo) / input.roundSmbTo
    if (!smb.isFinite() || smb <= 0.0) smb = 0.0
    return SmbStepResult(smb, reason.toString(), console.toString(), stepCut)
}

internal data class BlendedTdd(
    val ratio: Double,
    val tdd7D: Double,
)

// 8-hour weighted blend against the 7 day average, from 3.2.1. Null when a part is missing.
// The ratio is limited to 0.70..1.50 before the tighter TDD-factor clamp.
internal fun blendedTddRatio(
    tdd7D: Double?,
    tdd1D: Double?,
    tddLast4H: Double?,
    tddLast8to4H: Double?,
): BlendedTdd? {
    if (tdd7D == null || tdd7D <= 0.0 || tdd1D == null || tddLast4H == null || tddLast8to4H == null) return null
    val weighted8h = ((1.4 * tddLast4H) + (0.6 * tddLast8to4H)) * 3.0
    val blended = if (weighted8h < 0.75 * tdd7D) {
        val adjusted7d = weighted8h + ((weighted8h / tdd7D) * (tdd7D - weighted8h))
        (adjusted7d * 0.34) + (tdd1D * 0.33) + (weighted8h * 0.33)
    } else {
        (weighted8h * 0.33) + (tdd7D * 0.34) + (tdd1D * 0.33)
    }
    return BlendedTdd(ratio = (blended / tdd7D).coerceIn(0.70, 1.50), tdd7D = tdd7D)
}

// The switch uses the live ratio, clamped to 0.80..1.20. Off uses the fallback setting.
internal fun tddFactorValue(enabled: Boolean, fallback: Double, tddRatio: Double): Double {
    val raw = if (enabled) tddRatio.coerceIn(0.80, 1.20) else fallback
    return twoDecimals(raw)
}

@SingleIn(AppScope::class)
@Inject
class DetermineBasalAutoISF(
    private val profileUtil: ProfileUtil
) {

    private var consoleError = mutableListOf<String>()
    private var consoleLog = mutableListOf<String>()

    /** Replay experiment only; the app never sets this. See [IobCreditMode]. */
    var iobCreditMode: IobCreditMode = IobCreditMode.Off

    // The end of the fast-rise latch, in epoch milliseconds. 0 means no latch is running. Replay experiment only.
    // This holds between loops only because the plugin keeps one instance. If the latch ever goes live, it belongs in
    // the plugin's RunMarks with the other marks and should come in as a parameter, like uamBstMinutesAgo does.
    private var iobCreditLatchedUntil: Long = 0L

    // Null means this loop did not reach the SMB stack check, so the saved start must stay as it is.
    var smbStackStartToStore: Long? = null
        private set

    // Unannounced meal for this loop, in grams. 0 when carb sensitivity is 0.
    var uamCarbImpactToStore: Double = 0.0
        private set

    // Set only when a Tier 3 raise is still the SMB that gets delivered.
    var uamBoostFiredThisCycle: Boolean = false
        private set

    // The HP1 override SMB given this loop, for the plugin's 2 h log. Null when the override did not give one.
    var hp1OverrideDoseToStore: Double? = null
        private set

    // DuraCap (2026-10-21, per explicit request), the same rule as the 3426 loop phone: set by the plugin each cycle.
    // True while dura is the main factor, BG is flat and under 6.8 mmol, there are no carbs and IOB is already 1 U or
    // more. Then no SMB is given and a temp basal is never above the profile basal. See `duraFlatCapRule` in the plugin.
    var duraFlatCapActive: Boolean = false

    /** The deviation (Dev) of the last cycle, in mg/dL per 30 min. Read by the night floor (see nightLowFloorMinutes). */
    var lastDeviationMgdl: Double? = null

    // Shower cap (2026-11-19, per explicit request): minutes since the Shower12 automation fired, set by the plugin each
    // cycle; null when it has not fired since the app started. See showerTwilightSmb.
    var showerMinutesAgo: Int? = null

    // Morning UAM boost cap (2026-12-15, per explicit request): true when no steps were counted since 03:00 today, set by the
    // plugin each cycle from 03:00 to 11:00 (false otherwise). See morningBoostCapU.
    var noStepsSince3Am: Boolean = false

    // Rule A (2026-10-26, per explicit request): no SMB while HP2 is below this, in mmol. 0 = off. Set by the plugin each
    // loop from DoubleKey.ApsAutoIsfHp2NoSmbBelow; see hp2BlocksSmb.
    var hp2NoSmbBelowMmol: Double = 5.0
    /** The SMB target offset of the last run, in mg/dL. 0.0 means no run yet, which keeps the gates that read it closed. */
    var lastTargetBgOffsetMgdl: Double = 0.0

    // HpBudget (2026-12-08, per explicit request, same as 3426): set by the plugin each loop. HP2 >= 6.0 mmol, Delta and
    // SDelta >= 0.3 mmol, 06:00-22:00, no BG under 4.0 in 60 min. HP2 is about "BG after all IOB has worked", so more insulin
    // is still safe. Then the late taper and the 30/10 min caps are off and an SMB may take HP2 down to 5.5 only
    // (see hpBudgetUnits). 8 Dec Live 14:46-14:50: HP 6.0-6.8, BG 8.8-9.5 rising, SMBs held at 0-0.05 by the caps.
    var hpBudgetActive: Boolean = false

    // RuleARise (2026-12-08, per explicit request, same as 3426): set by the plugin each loop. No manual bolus and no BG
    // under 4.0 in 60 min, 06:00-22:00. Rule A then lets SMBs through on a steady rise (Delta and SDelta >= 0.3, LDelta
    // >= 0.2 mmol, BG >= 6.0, minGuardBG >= 5.0). The 26 Oct low that Rule A was built for followed a meal bolus.
    var ruleARiseAllowed: Boolean = false

    // RiseRelief (2026-12-08, per explicit request, same as 3426): set by the plugin each loop. BG >= 8.0 mmol, Delta and
    // SDelta >= 0.3 mmol, HP2 at or above the Rule A setting but HpBudget not yet on, 06:00-22:00, no BG under 4.0 in 60 min.
    // Then the late-FastRise halving is skipped and the plugin does not cut the delivery ratio (HardStackDelOff).
    // 8 Dec Live 14:35-14:45: BG 8+ rising, HP2 5-6, SMBs halved and the ratio cut to 0.07.
    var riseReliefActive: Boolean = false

    // Mcap (2026-10-26, per explicit request): the normal boluses of the last 30 minutes, counted in the 30 min SMB cap
    // (see smbCap30Min). Set by the plugin each loop; 0 when its setting is off.
    var bolusSum30ForCap: Double = 0.0

    // Mcap (2026-10-26): the 30 min SMB cap in U (see mcapSmbCap30Min; 2.1 when its setting is off) and a note for the reason
    var smbCap30ForCap: Double = 2.1
    var smbCap30Note: String = ""
    // True when smbCap30ForCap is the halved walking cap (for the steps arrow)
    var smbCap30Walking: Boolean = false
    // What walking multiplied that cap by (0.5, or 0.75 on a confirmed rise, 2026-11-24), for the steps arrow
    var smbCap30WalkingScale: Double = 0.5

    // Steps arrow (2026-10-29, per explicit request): how much more insulin the loop would have asked for without steps, from
    // the step activity ratio and the dura boost halved while walking (1.0 = no step effect), and 0.5 when walking halved the
    // Tier 3 UAM boost scale (else 1.0). Set by the plugin each loop; see stepCutUnits.
    var stepInsulinMultiplier: Double = 1.0
    var tier3WalkingFactor: Double = 1.0

    // 2026-11-20, per explicit request: a Tier 3 UAM boost dose over TIER3_STEP_CUT_ABOVE_U is cut by the same walking levels as
    // delayed FPU and carb split parts (delayedDoseWalkingFactor), never below the ordinary SMB. Set by the plugin each loop.
    var tier3StepDoseFactor: Double = 1.0
    // StepBrakesOff (2026-11-25, set by OpenAPSAutoISFPlugin each cycle): HP over 7.0 and BG over 8.0 mmol, so the HIGH STEPS
    // SMB cut stands aside. The note goes into the reason text so the AIV and logs show when it held.
    var stepBrakesOff: Boolean = false
    var stepBrakesOffNote: String = ""

    private fun Double.toFixed2(): String = NumberFormat.DECIMAL_2_UP_TO_3.format(round(this, 2))

    fun round_basal(value: Double): Double = value

    // Rounds value to 'digits' decimal places
    // different for negative numbers fun round(value: Double, digits: Int): Double = BigDecimal(value).setScale(digits, RoundingMode.HALF_EVEN).toDouble()
    fun round(value: Double, digits: Int): Double {
        // Pass NaN AND ±Infinity through untouched. Math.round saturates at Long.MAX_VALUE, so without
        // this an infinite value would come back as a normal looking ~9.2e18/scale and every isFinite()
        // guard downstream would be blind to it - the guards all read values that went through here.
        if (!value.isFinite()) return value
        val scale = 10.0.pow(digits.toDouble())
        return (value * scale).roundToLong() / scale
    }

    // A profile can have a basal of 0 for some hours. There is then no basal to make up for with a zero temp:
    // dividing by 0 here gave Infinity and a false non-finite report. The result was 0 before too.
    private fun zeroTempMinutes(worstCaseInsulinReq: Double, currentBasal: Double, label: String): Int =
        if (currentBasal <= 0.0) 0 else round(60 * worstCaseInsulinReq / currentBasal, label)

    // kotlin.math.max and Double.coerceAtLeast both propagate NaN. This variant pins
    // NaN/±Infinity to `minimum` and otherwise behaves like coerceAtLeast.
    private fun Double.coerceAtLeastFinite(minimum: Double): Double =
        if (isFinite()) maxOf(this, minimum) else minimum

    fun Double.withoutZeros(): String = NumberFormat.UP_TO_2_DECIMALS.format(this)
    fun round(value: Double, label: String): Int =
        // Crash backstop: roundToInt() throws on NaN and saturates at Int.MAX_VALUE on ±Infinity.
        // Substitute 0, but record a token that the reportNonFiniteRtFields tripwire
        // (PersistenceLayerImpl) surfaces to Crashlytics, so laundering here does not hide the real bug.
        if (!value.isFinite()) {
            consoleError.add("round(): non-finite value substituted with 0 (roundNonFinite_$label=$value)")
            0
        } else value.roundToInt()

    // we expect BG to rise or fall at the rate of BGI,
    // adjusted by the rate at which BG would need to rise /
    // fall to get eventualBG to target over 2 hours
    fun calculate_expected_delta(targetBg: Double, eventualBg: Double, bgi: Double): Double {
        // (hours * mins_per_hour) / 5 = how many 5 minute periods in 2h = 24
        val fiveMinBlocks = (2 * 60) / 5
        val targetDelta = targetBg - eventualBg
        return /* expectedDelta */ round(bgi + (targetDelta / fiveMinBlocks), 1)
    }

    fun convert_bg(value: Double): String =
        profileUtil.fromMgdlToStringInUnits(value).replace("-0.0", "0.0")
    //DecimalFormat("0.#").format(profileUtil.fromMgdlToUnits(value))
    //if (profile.out_units === "mmol/L") round(value / 18, 1).toFixed(1);
    //else Math.round(value);

    fun enable_smb(profile: OapsProfileAutoIsf, microBolusAllowed: Boolean, meal_data: MealData, target_bg: Double): Boolean {
        // disable SMB when a high temptarget is set
        if (!microBolusAllowed) {
            consoleError.add("SMB disabled (!microBolusAllowed)")
            return false
        } else if (!profile.allowSMB_with_high_temptarget && profile.temptargetSet && Constants.isAboveNormalTarget(target_bg)) {
            consoleError.add("SMB disabled due to high temptarget of $target_bg")
            return false
        }

        // enable SMB/UAM if always-on (unless previously disabled for high temptarget)
        if (profile.enableSMB_always) {
            consoleError.add("SMB enabled due to enableSMB_always")
            return true
        }

        // enable SMB/UAM (if enabled in preferences) while we have COB
        if (profile.enableSMB_with_COB && meal_data.mealCOB != 0.0) {
            consoleError.add("SMB enabled for COB of ${meal_data.mealCOB}")
            return true
        }

        // enable SMB/UAM (if enabled in preferences) for a full 6 hours after any carb entry
        // (6 hours is defined in carbWindow in lib/meal/total.js)
        if (profile.enableSMB_after_carbs && meal_data.carbs != 0.0) {
            consoleError.add("SMB enabled for 6h after carb entry")
            return true
        }

        // enable SMB/UAM (if enabled in preferences) if a low temptarget is set
        if (profile.enableSMB_with_temptarget && (profile.temptargetSet && target_bg < 100)) {
            consoleError.add("SMB enabled for temptarget of ${convert_bg(target_bg)}")
            return true
        }

        consoleError.add("SMB disabled (no enableSMB preferences active or no condition satisfied)")
        return false
    }

    fun reason(rT: RT, msg: String) {
        if (rT.reason.toString().isNotEmpty()) rT.reason.append(". ")
        rT.reason.append(msg)
        consoleError.add(msg)
    }

    private fun getMaxSafeBasal(profile: OapsProfileAutoIsf): Double =
        min(profile.max_basal, min(profile.max_daily_safety_multiplier * profile.max_daily_basal, profile.current_basal_safety_multiplier * profile.current_basal))

    fun setTempBasal(_rate: Double, duration: Int, profile: OapsProfileAutoIsf, rT: RT, currenttemp: CurrentTemp): RT {
        //var maxSafeBasal = kotlin.math.min(profile.max_basal, 3 * profile.max_daily_basal, 4 * profile.current_basal);

        val maxSafeBasal = getMaxSafeBasal(profile)
        var rate = _rate
        // A non-finite rate passes both clamps below untouched, because every comparison with NaN is
        // false, and then lands in rT.rate - which DetermineBasalResult turns into a real pump command.
        // Do not invent a dose out of a broken value: fall back to the profile basal, which the
        // `suggestedRate == profile.current_basal` branch below turns into a neutral temp or cancels
        // the running temp. Zero would be worse, because that actively withholds basal for 30 minutes.
        // The interpolated value leaves a literal `setTempBasalRate=NaN` token in consoleError, which is
        // what the reportNonFiniteRtFields tripwire (PersistenceLayerImpl) scans for.
        if (!rate.isFinite()) {
            consoleError.add("setTempBasal: setTempBasalRate=$_rate is not finite, using profile basal instead")
            rate = profile.current_basal
        }
        if (rate < 0) rate = 0.0
        else if (rate > maxSafeBasal) rate = maxSafeBasal
        if (duraFlatCapActive && rate > profile.current_basal) {
            rT.reason.append("DuraCap: temp basal ${round(rate, 2)} limited to profile basal ${round(profile.current_basal, 2)}; ")
            rate = profile.current_basal
        }

        val suggestedRate = round_basal(rate)
        if (currenttemp.duration > (duration - 10) && currenttemp.duration <= 120 && suggestedRate <= currenttemp.rate * 1.2 && suggestedRate >= currenttemp.rate * 0.8 && duration > 0) {
            rT.reason.append(" ${currenttemp.duration}m left and ${currenttemp.rate.withoutZeros()} ~ req ${suggestedRate.withoutZeros()}U/hr: no temp required")
            return rT
        }

        if (suggestedRate == profile.current_basal) {
            if (profile.skip_neutral_temps) {
                if (currenttemp.duration > 0) {
                    reason(rT, "Suggested rate is same as profile rate, a temp basal is active, canceling current temp")
                    rT.duration = 0
                    rT.rate = 0.0
                    return rT
                } else {
                    reason(rT, "Suggested rate is same as profile rate, no temp basal is active, doing nothing")
                    return rT
                }
            } else {
                reason(rT, "Setting neutral temp basal of ${profile.current_basal}U/hr")
                rT.duration = duration
                rT.rate = suggestedRate
                return rT
            }
        } else {
            rT.duration = duration
            rT.rate = suggestedRate
            return rT
        }
    }

    /**
     * Give up on this run instead of turning a broken internal value into a dose.
     *
     * Same policy the invalid input check in [determine_basal] uses for bad CGM data: put a running
     * high temp back to neutral, shorten a long zero temp, otherwise leave the pump alone. Never
     * suspend, and never guess a rate.
     *
     * [token] must be written as `name=value` so the interpolated NaN / Infinity keeps the literal
     * `name=NaN` form that the `PersistenceLayerImpl.reportNonFiniteRtFields` tripwire scans for -
     * that is how the event reaches Crashlytics even though the returned result is finite.
     */
    private fun abortNonFinite(token: String, rT: RT, currenttemp: CurrentTemp, basal: Double, deliverAt: Long): RT {
        consoleError.add("Aborting run: $token")
        rT.reason.append("Aborting run: $token. ")
        if (currenttemp.rate > basal) {
            rT.reason.append("Replacing high temp basal of ${currenttemp.rate} with neutral temp of $basal. ")
            rT.deliverAt = deliverAt
            rT.duration = 30
            rT.rate = basal
        } else if (currenttemp.rate == 0.0 && currenttemp.duration > 30) {
            rT.reason.append("Shortening ${currenttemp.duration}m long zero temp to 30m. ")
            rT.deliverAt = deliverAt
            rT.duration = 30
            rT.rate = 0.0
        } else {
            rT.reason.append("Temp ${currenttemp.rate} <= current basal ${round(basal, 2)}U/hr; doing nothing. ")
        }
        return rT
    }

    fun determine_basal(
        glucose_status: GlucoseStatus, currenttemp: CurrentTemp, iob_data_array: Array<IobTotal>, profile: OapsProfileAutoIsf, autosens_data: AutosensResult, meal_data: MealData,
        microBolusAllowed: Boolean, currentTime: Long, flatBGsDetected: Boolean, autoIsfMode: Boolean, loop_wanted_smb: String, profile_percentage: Int, smb_ratio: Double,
        smb_max_range_extension: Double, iob_threshold_percent: Int, auto_isf_consoleError: MutableList<String>, auto_isf_consoleLog: MutableList<String>,
        // Null means this caller does not use the FastRise size tiers. Existing tests stay on that path.
        fastRiseSettingOn: Boolean? = null,
        libreActive: Boolean = false,
        rawDelta5Mgdl: Double = 0.0,
        aapsDelta1Mgdl: Double = 0.0,
        hour: Int = -1,
        lastAlarmHypoAt: Long = 0L,
        lowReboundGuardEnabled: Boolean = false,
        fastRiseSlopeRatio: Double = 1.0,
        // Walking steps in the last hour. 0 means none were stored. The morning cap uses this.
        steps60: Int = 0,
        // The IOB-threshold percent from settings, before any profile scaling.
        iobThUser: Int = 100,
        // BG acceleration from the parabola fit. 0 leaves the low-IOB accel cut closed.
        bgAcceleration: Double = 0.0,
        // Missing raw uses 9999 so the early-morning guard still caps. FastRise keeps its own 0.
        immediateRawDelta5Mgdl: Double = 9999.0,
        rawDelta15Mgdl: Double = 9999.0,
        steps30: Int = 0,
        steps180: Int = 0,
        smbSum10Min: Double = 0.0,
        smbSum30Min: Double = 0.0,
        // 1.0 leaves insulinReq and max IOB unchanged. Live ratio is clamped to 0.80..1.20.
        tddFactor: Double = 1.0,
        steps5: Int = 0,
        steps15: Int = 0,
        hypoPrediction2: Double? = null,
        smbBoostRecent: Boolean = false,
        nightFrSkipActive: Boolean = false,
        uamBoostRecent: Boolean = false,
        uamBstMinutesAgo: Int = Int.MAX_VALUE,
        sub75Cooldown: Boolean = false,
        smbIntervalSec: Double = 9999.0,
        smbStackStart: Long = 0L,
        mildOffsetZero: Boolean = false,
        mildThisCycle: Boolean = false,
        bg3ThisCycle: Boolean = false,
        mildFailsafeThisCycle: Boolean = false,
        uamBoostEnabled: Boolean = false,
        uamBoostUnrestricted: Boolean = false,
        uamBoostMaxBolus: Double = 2.5,
        uamBoostMaxIobPercent: Double = 10.0,
        uamBoostScale: Double = 1.0,
        fastCarbsRecent: Boolean = false,
        daytimeGateBypass: Boolean = false,
        recentLowBg: Double = 999.0,
        todOffsetMgdl: Double = 0.0,
        smbOffsetOverrideMmol: Double? = null,
        hiBrkQuietUamBlock: Boolean = false,
        riseHold: Boolean = false,
        // HP1 override (2026-11-15, per explicit request): the setting, this loop's HP1 in mmol and the override SMBs of the last 2 h.
        hp1OverrideEnabled: Boolean = false,
        hp1Mmol: Double? = null,
        hp1Override2hU: Double = 0.0,
        // HP1 override BG 10+ tier (2026-11-16): LowBG state "50recent" blocks the higher tier. See hp1OverrideHiTier.
        hp1LowBg50Recent: Boolean = false,
    ): RT {
        consoleError = mutableListOf()
        consoleLog = mutableListOf()
        smbStackStartToStore = null
        hp1OverrideDoseToStore = null
        uamCarbImpactToStore = 0.0
        uamBoostFiredThisCycle = false
        var rT = RT(
            algorithm = APSResult.Algorithm.AUTO_ISF,
            runningDynamicIsf = autoIsfMode,
            timestamp = currentTime,
            consoleLog = consoleLog,
            consoleError = consoleError
        )

        // TODO eliminate
        val deliverAt = currentTime

        // TODO eliminate
        val profile_current_basal = round_basal(profile.current_basal)
        var basal = profile_current_basal

        // TODO eliminate
        val systemTime = currentTime

        // TODO eliminate
        val bgTime = glucose_status.date
        val minAgo = round((systemTime - bgTime) / 60.0 / 1000.0, 1)
        // TODO eliminate
        val bg = glucose_status.glucose
        // TODO eliminate
        val noise = glucose_status.noise
        // 38 is an xDrip error state that usually indicates sensor failure
        // all other BG values between 11 and 37 mg/dL reflect non-error-code BG values, so we should zero temp for those
        if (bg <= 10 || bg == 38.0 || noise >= 3) {  //Dexcom is in ??? mode or calibrating, or xDrip reports high noise
            rT.reason.append("CGM is calibrating, in ??? state, or noise is high")
        }
        if (minAgo > 12 || minAgo < -5) { // Dexcom data is too old, or way in the future
            rT.reason.append("If current system time $systemTime is correct, then BG data is too old. The last BG data was read ${minAgo}m ago at $bgTime")
            // if BG is too old/noisy, or is changing less than 1 mg/dL/5m for 45m, cancel any high temps and shorten any long zero temps
        } else if (bg > 60 && flatBGsDetected) {
            rT.reason.append("Error: CGM data is unchanged for the past ~45m")
        }
        if (bg <= 10 || bg == 38.0 || noise >= 3 || minAgo > 12 || minAgo < -5 || (bg > 60 && flatBGsDetected)) {
            if (currenttemp.rate > basal) { // high temp is running
                rT.reason.append(". Replacing high temp basal of ${currenttemp.rate} with neutral temp of $basal")
                rT.deliverAt = deliverAt
                rT.duration = 30
                rT.rate = basal
                return rT
            } else if (currenttemp.rate == 0.0 && currenttemp.duration > 30) { //shorten long zero temps to 30m
                rT.reason.append(". Shortening " + currenttemp.duration + "m long zero temp to 30m. ")
                rT.deliverAt = deliverAt
                rT.duration = 30
                rT.rate = 0.0
                return rT
            } else { //do nothing.
                rT.reason.append(". Temp ${currenttemp.rate} <= current basal ${round(basal, 2)}U/hr; doing nothing. ")
                return rT
            }
        }

        // TODO eliminate
        var max_iob = profile.max_iob // maximum amount of non-bolus IOB OpenAPS will ever deliver

        // if min and max are set, then set target to their average
        var target_bg = (profile.min_bg + profile.max_bg) / 2
        var min_bg = profile.min_bg
        var max_bg = profile.max_bg

        var sensitivityRatio = 1.0
        // var origin_sens = ""
        var exercise_ratio = 1.0
        val high_temptarget_raises_sensitivity = profile.exercise_mode || profile.high_temptarget_raises_sensitivity
        val normalTarget = Constants.NORMAL_TARGET_MGDL // evaluate high/low temptarget against normal target, not scheduled target (which might change)
        // when temptarget is 160 mg/dL, run 50% basal (120 = 75%; 140 = 60%),  80 mg/dL with low_temptarget_lowers_sensitivity would give 1.5x basal, but is limited to autosens_max (1.2x by default)
        val halfBasalTarget = profile.half_basal_exercise_target

        if (high_temptarget_raises_sensitivity && profile.temptargetSet && Constants.isAboveNormalTarget(target_bg)
            || profile.low_temptarget_lowers_sensitivity && profile.temptargetSet && Constants.isBelowNormalTarget(target_bg)
        ) {
            // w/ target 100, temp target 110 = .89, 120 = 0.8, 140 = 0.67, 160 = .57, and 200 = .44
            // e.g.: Sensitivity ratio set to 0.8 based on temp target of 120; Adjusting basal from 1.65 to 1.35; ISF from 58.9 to 73.6
            //sensitivityRatio = 2/(2+(target_bg-normalTarget)/40);
            val c = (halfBasalTarget - normalTarget).toDouble()
            if (c * (c + target_bg - normalTarget) <= 0.0) {
                sensitivityRatio = profile.autosens_max
            } else {
                sensitivityRatio = c / (c + target_bg - normalTarget)
                // limit sensitivityRatio to profile.autosens_max (1.2x by default)
                sensitivityRatio = min(sensitivityRatio, profile.autosens_max)
                sensitivityRatio = round(sensitivityRatio, 2)
                exercise_ratio = sensitivityRatio
                // origin_sens = "from TT modifier"
                consoleError.add("Sensitivity ratio set to $sensitivityRatio based on temp target of $target_bg; ")
            }
        } else {
            sensitivityRatio = autosens_data.ratio
            consoleError.add("Autosens ratio: $sensitivityRatio; ")
        }
        var iobTH_reduction_ratio = 1.0
        if (iob_threshold_percent != 100) {
            iobTH_reduction_ratio = profile_percentage / 100.0 * exercise_ratio     // later: * activityRatio;
        }
        basal = profile.current_basal * sensitivityRatio
        basal = round_basal(basal)
        if (basal != profile_current_basal)
            consoleError.add("Adjusting basal from $profile_current_basal to $basal;")
        else
            consoleError.add("Basal unchanged: $basal;")

        // adjust min, max, and target BG for sensitivity, such that 50% increase in ISF raises target from 100 to 120
        if (profile.temptargetSet) {
            //console.log("Temp Target set, not adjusting with autosens; ");
        } else {
            if (profile.sensitivity_raises_target && autosens_data.ratio < 1 || profile.resistance_lowers_target && autosens_data.ratio > 1) {
                // with a target of 100, default 0.7-1.2 autosens min/max range would allow a 93-117 target range
                min_bg = round((min_bg - 60) / autosens_data.ratio, 0) + 60
                max_bg = round((max_bg - 60) / autosens_data.ratio, 0) + 60
                var new_target_bg = round((target_bg - 60) / autosens_data.ratio, 0) + 60
                // don't allow target_bg below 80
                new_target_bg = max(80.0, new_target_bg)
                if (target_bg == new_target_bg)
                    consoleError.add("target_bg unchanged: $new_target_bg; ")
                else
                    consoleError.add("target_bg from $target_bg to $new_target_bg; ")

                target_bg = new_target_bg
            }
        }

        val iobArray = iob_data_array
        val iob_data = iobArray[0]

        val tick: String
        tick = if (glucose_status.delta > -0.5) {
            "+" + round(glucose_status.delta, "delta")
        } else {
            round(glucose_status.delta, "delta").toString()
        }
        val minDelta = min(glucose_status.delta, glucose_status.shortAvgDelta)
        val minAvgDelta = min(glucose_status.shortAvgDelta, glucose_status.longAvgDelta)
        val maxDelta = max(glucose_status.delta, max(glucose_status.shortAvgDelta, glucose_status.longAvgDelta))

        val profile_sens = round(profile.sens, 1)
        val adjusted_sens = round(profile.sens / sensitivityRatio, 1)
        if (adjusted_sens != profile_sens) {
            consoleError.add("ISF from $profile_sens to $adjusted_sens")
        } else {
            consoleError.add("ISF unchanged: $adjusted_sens")
        }
        val sens =
            if (autoIsfMode) {
                profile.variable_sens
            } else {
                adjusted_sens
                //console.log(" (autosens ratio "+sensitivityRatio+")");
            }
        // 2026-11-15, per explicit request (as v3): the BG forecast and the hypo guard use the AutoISF ISF capped at
        // PRED_SENS_CAP x the profile ISF. On 15 Nov evening (v3 Live) a curving-down BG fit pushed the AutoISF ISF to 21.7 mmol/U
        // (profile 4.0), the forecast crashed (minPredBG -16) and minGuardBG < threshold blocked SMBs while BG sat at 9-10.
        // Dosing (insulinReq and the worst-case checks) still uses sens.
        val cappedSens = if (autoIsfMode) cappedPredSens(sens, profile.sens) else sens
        val iobCreditFastRise = fastRiseNowDetected(
            libreActive = libreActive,
            bg = bg,
            cob = meal_data.mealCOB,
            delta = glucose_status.delta,
            shortAvgDelta = glucose_status.shortAvgDelta,
            rawDelta5Mgdl = rawDelta5Mgdl,
            aapsDelta1Mgdl = aapsDelta1Mgdl,
        )
        iobCreditLatchedUntil = iobCreditLatchEnd(currentTime, iobCreditFastRise, iobCreditLatchedUntil)
        val iobCreditLatched = currentTime < iobCreditLatchedUntil
        val iobCreditOn = autoIsfMode && when (iobCreditMode) {
            IobCreditMode.Off             -> false
            IobCreditMode.FastRiseOnly    -> iobCreditFastRise
            IobCreditMode.FastRiseLatched -> iobCreditLatched
            IobCreditMode.Always          -> true
        }
        val predSens = if (iobCreditOn) max(cappedSens, profile.sens) else cappedSens
        if (iobCreditOn && predSens != cappedSens)
            consoleError.add(
                "IobCredit: forecast ISF $cappedSens -> $predSens (profile), fastRise $iobCreditFastRise," +
                    " latch ends in ${(iobCreditLatchedUntil - currentTime) / 60_000} min"
            )
        val predSensCapped = predSens < sens
        if (predSensCapped) consoleError.add("predSens $predSens (AutoISF ISF $sens capped at ${PRED_SENS_CAP}x profile)")
        consoleError.add("CR: ${profile.carb_ratio}")

        if (autoIsfMode) {
            consoleError.add("----------------------------------")
            consoleError.add("start AutoISF ${profile.autoISF_version}")
            consoleError.add("----------------------------------")
            consoleError.addAll(auto_isf_consoleLog)
            consoleError.addAll(auto_isf_consoleError)
        }
        // mod autoISF3.0-dev: if that would put us over iobTH, then reduce accordingly; allow 30% overrun
        val iobTHtolerance = 130.0
        val iobTHvirtual = iob_threshold_percent * iobTHtolerance / 10000.0 * profile.max_iob * iobTH_reduction_ratio
        var enableSMB = false
        if (microBolusAllowed && loop_wanted_smb != "AAPS") {
            if (loop_wanted_smb == "enforced" || loop_wanted_smb == "fullLoop") {              // otherwise FL switched SMB off
                enableSMB = true
            }
        } else {
            enableSMB = enable_smb(
                profile,
                microBolusAllowed,
                meal_data,
                target_bg
            )
        }

        //calculate BG impact: the amount BG "should" be rising or falling based on insulin activity alone
        val bgi = round((-iob_data.activity * predSens * 5), 2)
        // project deviations for 30 minutes
        var deviation = round(30 / 5 * (minDelta - bgi), "deviation")
        // don't overreact to a big negative delta: use minAvgDelta if deviation is negative
        if (deviation < 0) {
            deviation = round((30 / 5) * (minAvgDelta - bgi), "deviationAvg")
            // and if deviation is still negative, use long_avgdelta
            if (deviation < 0) {
                deviation = round((30 / 5) * (glucose_status.longAvgDelta - bgi), "deviationLongAvg")
            }
        }
        lastDeviationMgdl = deviation.toDouble()

        // calculate the naive (bolus calculator math) eventual BG based on net IOB and sensitivity
        val naive_eventualBG =
            if (autoIsfMode)
                round(bg - (iob_data.iob * predSens), 0)
            else {
                if (iob_data.iob > 0) round(bg - (iob_data.iob * sens), 0)
                else  // if IOB is negative, be more conservative and use the lower of sens, profile.sens
                    round(bg - (iob_data.iob * min(sens, profile.sens)), 0)
            }
        // and adjust it for the deviation above
        var eventualBG = naive_eventualBG + deviation

        // raise target for noisy / raw CGM data
        if (bg > max_bg && profile.adv_target_adjustments && !profile.temptargetSet) {
            // with target=100, as BG rises from 100 to 160, adjustedTarget drops from 100 to 80
            val adjustedMinBG = round(max(80.0, min_bg - (bg - min_bg) / 3.0), 0)
            val adjustedTargetBG = round(max(80.0, target_bg - (bg - target_bg) / 3.0), 0)
            val adjustedMaxBG = round(max(80.0, max_bg - (bg - max_bg) / 3.0), 0)
            // if eventualBG, naive_eventualBG, and target_bg aren't all above adjustedMinBG, don’t use it
            //console.error("naive_eventualBG:",naive_eventualBG+", eventualBG:",eventualBG);
            if (eventualBG > adjustedMinBG && naive_eventualBG > adjustedMinBG && min_bg > adjustedMinBG) {
                consoleError.add("Adjusting targets for high BG: min_bg from $min_bg to $adjustedMinBG; ")
                min_bg = adjustedMinBG
            } else {
                consoleError.add("min_bg unchanged: $min_bg; ")
            }
            // if eventualBG, naive_eventualBG, and target_bg aren't all above adjustedTargetBG, don’t use it
            if (eventualBG > adjustedTargetBG && naive_eventualBG > adjustedTargetBG && target_bg > adjustedTargetBG) {
                consoleError.add("target_bg from $target_bg to $adjustedTargetBG; ")
                target_bg = adjustedTargetBG
            } else {
                consoleError.add("target_bg unchanged: $target_bg; ")
            }
            // if eventualBG, naive_eventualBG, and max_bg aren't all above adjustedMaxBG, don’t use it
            if (eventualBG > adjustedMaxBG && naive_eventualBG > adjustedMaxBG && max_bg > adjustedMaxBG) {
                consoleError.add("max_bg from $max_bg to $adjustedMaxBG")
                max_bg = adjustedMaxBG
            } else {
                consoleError.add("max_bg unchanged: $max_bg")
            }
        }

        val expectedDelta = calculate_expected_delta(target_bg, eventualBG, bgi)

        // min_bg of 90 -> threshold of 65, 100 -> 70 110 -> 75, and 130 -> 85
        val threshold = min_bg - 0.5 * (min_bg - 40)
        // if (profile.lgsThreshold != null) {
        //     val lgsThreshold = profile.lgsThreshold ?: error("lgsThreshold missing")
        //     if (lgsThreshold > threshold) {
        //         consoleError.add("Threshold set from ${convert_bg(threshold)} to ${convert_bg(lgsThreshold.toDouble())}; ")
        //         threshold = lgsThreshold.toDouble()
        //     }
        // }

        //console.error(reservoir_data);

        rT = RT(
            algorithm = APSResult.Algorithm.AUTO_ISF,
            runningDynamicIsf = autoIsfMode,
            timestamp = currentTime,
            bg = bg,
            tick = tick,
            eventualBG = eventualBG,
            targetBG = target_bg,
            insulinReq = 0.0,
            deliverAt = deliverAt, // The time at which the microbolus should be delivered
            sensitivityRatio = sensitivityRatio, // autosens ratio (fraction of normal basal)
            consoleLog = consoleLog,
            consoleError = consoleError,
            variable_sens = profile.variable_sens
        )
        if (predSensCapped) rT.reason.append("predSens: ${convert_bg(predSens)} (AutoISF ISF ${convert_bg(sens)} capped) ;")
        if (stepBrakesOffNote.isNotBlank()) rT.reason.append(stepBrakesOffNote)

        // generate predicted future BGs based on IOB, COB, and current absorption rate

        var COBpredBGs = mutableListOf<Double>()
        var aCOBpredBGs = mutableListOf<Double>()
        var IOBpredBGs = mutableListOf<Double>()
        var UAMpredBGs = mutableListOf<Double>()
        var ZTpredBGs = mutableListOf<Double>()
        COBpredBGs.add(bg)
        aCOBpredBGs.add(bg)
        IOBpredBGs.add(bg)
        ZTpredBGs.add(bg)
        UAMpredBGs.add(bg)

        //var enableSMB = if (autoIsfMode) microBolusAllowed else enable_smb(profile, microBolusAllowed, meal_data, target_bg) // pulled ahead for autoISF

        // enable UAM (if enabled in preferences)
        val enableUAM = profile.enableUAM

        //console.error(meal_data);
        // carb impact and duration are 0 unless changed below
        var ci: Double
        val cid: Double
        // calculate current carb absorption rate, and how long to absorb all carbs
        // CI = current carb impact on BG in mg/dL/5m
        ci = round((minDelta - bgi), 1)
        val uci = round((minDelta - bgi), 1)
        // ISF (mg/dL/U) / CR (g/U) = CSF (mg/dL/g)

        // TODO: remove commented-out code for old behavior
        //if (profile.temptargetSet) {
        // if temptargetSet, use unadjusted profile.sens to allow activity mode sensitivityRatio to adjust CR
        //var csf = profile.sens / profile.carb_ratio;
        //} else {
        // otherwise, use autosens-adjusted sens to counteract autosens meal insulin dosing adjustments
        // so that autotuned CR is still in effect even when basals and ISF are being adjusted by autosens
        //var csf = sens / profile.carb_ratio;
        //}
        // use autosens-adjusted sens to counteract autosens meal insulin dosing adjustments so that
        // autotuned CR is still in effect even when basals and ISF are being adjusted by TT or autosens
        // this avoids overdosing insulin for large meals when low temp targets are active
        val csf = sens / profile.carb_ratio
        uamCarbImpactToStore = if (csf > 0.0) uci / csf else 0.0
        consoleError.add("profile.sens: ${profile.sens}, sens: $sens, CSF: $csf")

        val maxCarbAbsorptionRate = 30 // g/h; maximum rate to assume carbs will absorb if no CI observed
        // limit Carb Impact to maxCarbAbsorptionRate * csf in mg/dL per 5m
        val maxCI = round(maxCarbAbsorptionRate * csf * 5 / 60, 1)
        if (ci > maxCI) {
            consoleError.add("Limiting carb impact from $ci to $maxCI mg/dL/5m ( $maxCarbAbsorptionRate g/h )")
            ci = maxCI
        }
        var remainingCATimeMin = 3.0 // h; duration of expected not-yet-observed carb absorption
        // adjust remainingCATime (instead of CR) for autosens if sensitivityRatio defined
        remainingCATimeMin /= sensitivityRatio
        // 20 g/h means that anything <= 60g will get a remainingCATimeMin, 80g will get 4h, and 120g 6h
        // when actual absorption ramps up it will take over from remainingCATime
        val assumedCarbAbsorptionRate = 20 // g/h; maximum rate to assume carbs will absorb if no CI observed
        var remainingCATime = remainingCATimeMin
        if (meal_data.carbs != 0.0) {
            // if carbs * assumedCarbAbsorptionRate > remainingCATimeMin, raise it
            // so <= 90g is assumed to take 3h, and 120g=4h
            remainingCATimeMin = kotlin.math.max(remainingCATimeMin, meal_data.mealCOB / assumedCarbAbsorptionRate)
            val lastCarbAge = round((systemTime - meal_data.lastCarbTime) / 60000.0, "lastCarbAge")
            //console.error(meal_data.lastCarbTime, lastCarbAge);

            val fractionCOBAbsorbed = (meal_data.carbs - meal_data.mealCOB) / meal_data.carbs
            remainingCATime = remainingCATimeMin + 1.5 * lastCarbAge / 60
            remainingCATime = round(remainingCATime, 1)
            //console.error(fractionCOBAbsorbed, remainingCATimeAdjustment, remainingCATime)
            consoleError.add("Last carbs " + lastCarbAge + "minutes ago; remainingCATime:" + remainingCATime + "hours;" + round(fractionCOBAbsorbed * 100, "fractionCOBAbsorbed") + "% carbs absorbed")
        }

        // calculate the number of carbs absorbed over remainingCATime hours at current CI
        // CI (mg/dL/5m) * (5m)/5 (m) * 60 (min/hr) * 4 (h) / 2 (linear decay factor) = total carb impact (mg/dL)
        val totalCI = kotlin.math.max(0.0, ci / 5 * 60 * remainingCATime / 2)
        // totalCI (mg/dL) / CSF (mg/dL/g) = total carbs absorbed (g)
        val totalCA = totalCI / csf
        val remainingCarbsCap: Int = min(90, profile.remainingCarbsCap) // default to 90
        var remainingCarbs = max(0.0, meal_data.mealCOB - totalCA)
        remainingCarbs = kotlin.math.min(remainingCarbsCap.toDouble(), remainingCarbs)
        // assume remainingCarbs will absorb in a /\ shaped bilinear curve
        // peaking at remainingCATime / 2 and ending at remainingCATime hours
        // area of the /\ triangle is the same as a remainingCIpeak-height rectangle out to remainingCATime/2
        // remainingCIpeak (mg/dL/5m) = remainingCarbs (g) * CSF (mg/dL/g) * 5 (m/5m) * 1h/60m / (remainingCATime/2) (h)
        val remainingCIpeak = remainingCarbs * csf * 5 / 60 / (remainingCATime / 2)
        //console.error(profile.min_5m_carbimpact,ci,totalCI,totalCA,remainingCarbs,remainingCI,remainingCATime);

        // calculate peak deviation in last hour, and slope from that to current deviation
        val slopeFromMaxDeviation = round(meal_data.slopeFromMaxDeviation, 2)
        // calculate lowest deviation in last hour, and slope from that to current deviation
        val slopeFromMinDeviation = round(meal_data.slopeFromMinDeviation, 2)
        // assume deviations will drop back down at least at 1/3 the rate they ramped up
        val slopeFromDeviations = kotlin.math.min(slopeFromMaxDeviation, -slopeFromMinDeviation / 3)
        //console.error(slopeFromMaxDeviation);

        val aci = 10
        //5m data points = g * (1U/10g) * (40mg/dL/1U) / (mg/dL/5m)
        // duration (in 5m data points) = COB (g) * CSF (mg/dL/g) / ci (mg/dL/5m)
        // limit cid to remainingCATime hours: the reset goes to remainingCI
        if (ci == 0.0) {
            // avoid divide by zero
            cid = 0.0
        } else {
            cid = min(remainingCATime * 60 / 5 / 2, kotlin.math.max(0.0, meal_data.mealCOB * csf / ci))
        }
        val acid = max(0.0, meal_data.mealCOB * csf / aci)
        // duration (hours) = duration (5m) * 5 / 60 * 2 (to account for linear decay)
        consoleError.add(element = "Carb Impact: ${ci} mg/dL per 5m; CI Duration: ${round(cid * 5 / 60 * 2, 1)} hours; remaining CI (~2h peak): ${round(remainingCIpeak, 1)} mg/dL per 5m")
        //console.error("Accel. Carb Impact:",aci,"mg/dL per 5m; ACI Duration:",round(acid*5/60*2,1),"hours");
        var minIOBPredBG = 999.0
        var minCOBPredBG = 999.0
        var minUAMPredBG = 999.0
        var minGuardBG: Double
        var minCOBGuardBG = 999.0
        var minUAMGuardBG = 999.0
        var minIOBGuardBG = 999.0
        var minZTGuardBG = 999.0
        var minPredBG: Double
        var avgPredBG: Double
        var IOBpredBG: Double = eventualBG
        var maxIOBPredBG = bg
        var maxCOBPredBG = bg
        //var maxUAMPredBG = bg
        //var maxPredBG = bg;
        //var eventualPredBG = bg
        val lastIOBpredBG: Double
        var lastCOBpredBG: Double? = null
        var lastUAMpredBG: Double? = null
        //var lastZTpredBG: Int
        var UAMduration = 0.0
        var remainingCItotal = 0.0
        val remainingCIs = mutableListOf<Int>()
        val predCIs = mutableListOf<Int>()
        var UAMpredBG: Double? = null
        var COBpredBG: Double? = null
        var aCOBpredBG: Double?
        iobArray.forEach { iobTick ->
            //console.error(iobTick);
            val predBGI: Double = round((-iobTick.activity * predSens * 5), 2)
            val IOBpredBGI: Double = predBGI
            iobTick.iobWithZeroTemp ?: error("iobTick.iobWithZeroTemp missing")
            val predZTBGI = round((-iobTick.iobWithZeroTemp!!.activity * predSens * 5), 2)
            val predUAMBGI = predBGI
            // for IOBpredBGs, predicted deviation impact drops linearly from current deviation down to zero
            // over 60 minutes (data points every 5m)
            val predDev: Double = ci * (1 - min(1.0, IOBpredBGs.size / (60.0 / 5.0)))
            IOBpredBG = IOBpredBGs[IOBpredBGs.size - 1] + IOBpredBGI + predDev
            // calculate predBGs with long zero temp without deviations
            val ZTpredBG = ZTpredBGs[ZTpredBGs.size - 1] + predZTBGI
            // for COBpredBGs, predicted carb impact drops linearly from current carb impact down to zero
            // eventually accounting for all carbs (if they can be absorbed over DIA)
            val predCI: Double = max(0.0, max(0.0, ci) * (1 - COBpredBGs.size / max(cid * 2, 1.0)))
            val predACI = max(0.0, max(0, aci) * (1 - COBpredBGs.size / max(acid * 2, 1.0)))
            // if any carbs aren't absorbed after remainingCATime hours, assume they'll absorb in a /\ shaped
            // bilinear curve peaking at remainingCIpeak at remainingCATime/2 hours (remainingCATime/2*12 * 5m)
            // and ending at remainingCATime h (remainingCATime*12 * 5m intervals)
            val intervals = kotlin.math.min(COBpredBGs.size.toDouble(), ((remainingCATime * 12) - COBpredBGs.size))
            val remainingCI = kotlin.math.max(0.0, intervals / (remainingCATime / 2 * 12) * remainingCIpeak)
            remainingCItotal += predCI + remainingCI
            remainingCIs.add(round(remainingCI, "remainingCI"))
            predCIs.add(round(predCI, "predCI"))
            //console.log(round(predCI,1)+"+"+round(remainingCI,1)+" ");
            COBpredBG = COBpredBGs[COBpredBGs.size - 1] + predBGI + min(0.0, predDev) + predCI + remainingCI
            aCOBpredBG = aCOBpredBGs[aCOBpredBGs.size - 1] + predBGI + min(0.0, predDev) + predACI
            // for UAMpredBGs, predicted carb impact drops at slopeFromDeviations
            // calculate predicted CI from UAM based on slopeFromDeviations
            val predUCIslope = max(0.0, uci + (UAMpredBGs.size * slopeFromDeviations))
            // if slopeFromDeviations is too flat, predicted deviation impact drops linearly from
            // current deviation down to zero over 3h (data points every 5m)
            val predUCImax = max(0.0, uci * (1 - UAMpredBGs.size / max(3.0 * 60 / 5, 1.0)))
            //console.error(predUCIslope, predUCImax);
            // predicted CI from UAM is the lesser of CI based on deviationSlope or DIA
            val predUCI = min(predUCIslope, predUCImax)
            if (predUCI > 0) {
                //console.error(UAMpredBGs.length,slopeFromDeviations, predUCI);
                UAMduration = round((UAMpredBGs.size + 1) * 5 / 60.0, 1)
            }
            UAMpredBG = UAMpredBGs[UAMpredBGs.size - 1] + predUAMBGI + min(0.0, predDev) + predUCI
            //console.error(predBGI, predCI, predUCI);
            // truncate all BG predictions at 4 hours
            if (IOBpredBGs.size < 48) IOBpredBGs.add(IOBpredBG)
            if (COBpredBGs.size < 48) COBpredBGs.add(COBpredBG)
            if (aCOBpredBGs.size < 48) aCOBpredBGs.add(aCOBpredBG)
            if (UAMpredBGs.size < 48) UAMpredBGs.add(UAMpredBG)
            if (ZTpredBGs.size < 48) ZTpredBGs.add(ZTpredBG)
            // calculate minGuardBGs without a wait from COB, UAM, IOB predBGs
            if (COBpredBG < minCOBGuardBG) minCOBGuardBG = round(COBpredBG, "COBpredBG").toDouble()
            if (UAMpredBG < minUAMGuardBG) minUAMGuardBG = round(UAMpredBG, "UAMpredBG").toDouble()
            if (IOBpredBG < minIOBGuardBG) minIOBGuardBG = IOBpredBG
            if (ZTpredBG < minZTGuardBG) minZTGuardBG = round(ZTpredBG, 0)

            // set minPredBGs starting when currently-dosed insulin activity will peak
            // look ahead 60m (regardless of insulin type) so as to be less aggressive on slower insulins
            // add 30m to allow for insulin delivery (SMBs or temps)
            val insulinPeakTime = 90
            val insulinPeak5m = (insulinPeakTime / 60.0) * 12.0
            //console.error(insulinPeakTime, insulinPeak5m, profile.insulinPeakTime, profile.curve);

            // wait 90m before setting minIOBPredBG
            if (IOBpredBGs.size > insulinPeak5m && (IOBpredBG < minIOBPredBG)) minIOBPredBG = round(IOBpredBG, 0)
            if (IOBpredBG > maxIOBPredBG) maxIOBPredBG = IOBpredBG
            // wait 85-105m before setting COB and 60m for UAM minPredBGs
            if ((cid != 0.0 || remainingCIpeak > 0) && COBpredBGs.size > insulinPeak5m && (COBpredBG < minCOBPredBG)) minCOBPredBG = round(COBpredBG, 0)
            if ((cid != 0.0 || remainingCIpeak > 0) && COBpredBG > maxIOBPredBG) maxCOBPredBG = COBpredBG
            if (enableUAM && UAMpredBGs.size > 12 && (UAMpredBG < minUAMPredBG)) minUAMPredBG = round(UAMpredBG, 0)
            //if (enableUAM && UAMpredBG!! > maxIOBPredBG) maxUAMPredBG = UAMpredBG!!
        }
        // set eventualBG to include effect of carbs
        //console.error("PredBGs:",JSON.stringify(predBGs));
        if (meal_data.mealCOB > 0) {
            consoleError.add("predCIs (mg/dL/5m):" + predCIs.joinToString(separator = " "))
            consoleError.add("remainingCIs:      " + remainingCIs.joinToString(separator = " "))
        }
        rT.predBGs = Predictions()
        IOBpredBGs = IOBpredBGs.map { round(min(401.0, it.coerceAtLeastFinite(39.0)), 0) }.toMutableList()
        for (i in IOBpredBGs.size - 1 downTo 13) {
            if (IOBpredBGs[i - 1] != IOBpredBGs[i]) break
            else IOBpredBGs.removeAt(IOBpredBGs.lastIndex)
        }
        rT.predBGs?.IOB = IOBpredBGs.map { it.toInt() }
        lastIOBpredBG = round(IOBpredBGs[IOBpredBGs.size - 1], "lastIOBpredBG").toDouble()
        ZTpredBGs = ZTpredBGs.map { round(min(401.0, it.coerceAtLeastFinite(39.0)), 0) }.toMutableList()
        for (i in ZTpredBGs.size - 1 downTo 7) {
            // stop displaying ZTpredBGs once they're rising and above target
            if (ZTpredBGs[i - 1] >= ZTpredBGs[i] || ZTpredBGs[i] <= target_bg) break
            else ZTpredBGs.removeAt(ZTpredBGs.lastIndex)
        }
        rT.predBGs?.ZT = ZTpredBGs.map { it.toInt() }
        if (meal_data.mealCOB > 0) {
            aCOBpredBGs = aCOBpredBGs.map { round(min(401.0, it.coerceAtLeastFinite(39.0)), 0) }.toMutableList()
            for (i in aCOBpredBGs.size - 1 downTo 13) {
                if (aCOBpredBGs[i - 1] != aCOBpredBGs[i]) break
                else aCOBpredBGs.removeAt(aCOBpredBGs.lastIndex)
            }
        }
        if (meal_data.mealCOB > 0 && (ci > 0 || remainingCIpeak > 0)) {
            COBpredBGs = COBpredBGs.map { round(min(401.0, it.coerceAtLeastFinite(39.0)), 0) }.toMutableList()
            for (i in COBpredBGs.size - 1 downTo 13) {
                if (COBpredBGs[i - 1] != COBpredBGs[i]) break
                else COBpredBGs.removeAt(COBpredBGs.lastIndex)
            }
            rT.predBGs?.COB = COBpredBGs.map { it.toInt() }
            lastCOBpredBG = COBpredBGs[COBpredBGs.size - 1]
            eventualBG = max(eventualBG, round(COBpredBGs[COBpredBGs.size - 1], 0))
        }
        if (ci > 0 || remainingCIpeak > 0) {
            if (enableUAM) {
                UAMpredBGs = UAMpredBGs.map { round(min(401.0, it.coerceAtLeastFinite(39.0)), 0) }.toMutableList()
                for (i in UAMpredBGs.size - 1 downTo 13) {
                    if (UAMpredBGs[i - 1] != UAMpredBGs[i]) break
                    else UAMpredBGs.removeAt(UAMpredBGs.lastIndex)
                }
                rT.predBGs?.UAM = UAMpredBGs.map { it.toInt() }
                lastUAMpredBG = UAMpredBGs[UAMpredBGs.size - 1]
                eventualBG = max(eventualBG, round(UAMpredBGs[UAMpredBGs.size - 1], 0))
            }

            // set eventualBG based on COB or UAM predBGs
            rT.eventualBG = eventualBG
        }

        consoleError.add("UAM Impact: $uci mg/dL per 5m; UAM Duration: $UAMduration hours")
        consoleError.add("EventualBG is $eventualBG ;")

        // The predictions above are clamped to [39, 401], but a non-finite tick escapes that clamp and
        // ends up here. It must not go further: rT.eventualBG is stored and uploaded, and predBGs are
        // written with toInt(), where NaN becomes 0 - a 0 mg/dL predicted BG in the graph and in NS.
        if (!eventualBG.isFinite()) return abortNonFinite("eventualBG=$eventualBG", rT, currenttemp, basal, deliverAt)

        // coerceAtLeastFinite, not max(39.0, x): max propagates NaN, so it would not be a floor at all.
        minIOBPredBG = minIOBPredBG.coerceAtLeastFinite(39.0)
        minCOBPredBG = minCOBPredBG.coerceAtLeastFinite(39.0)
        minUAMPredBG = minUAMPredBG.coerceAtLeastFinite(39.0)
        minPredBG = round(minIOBPredBG, 0)

        // meal_data.carbs counts only carb entries inside the absorption window, while mealCOB comes
        // from autosens. So carbs can drop to 0 while mealCOB is still > 0 (slow or stalled absorption),
        // and mealCOB / 0 is Infinity. That made avgPredBG below Infinity - Infinity = NaN, and the NaN
        // spread to minPredBG -> insulinReq -> rate. Falling back to 0.0 keeps avgPredBG on the UAM
        // prediction, the same choice the no-carb branch of minGuardBG makes below.
        val fractionCarbsLeft = if (meal_data.carbs > 0.0) meal_data.mealCOB / meal_data.carbs else 0.0
        // if we have COB and UAM is enabled, average both
        if (minUAMPredBG < 999 && minCOBPredBG < 999) {
            // weight COBpredBG vs. UAMpredBG based on how many carbs remain as COB
            avgPredBG = round((1 - fractionCarbsLeft) * UAMpredBG!! + fractionCarbsLeft * COBpredBG!!, 0)
            // if UAM is disabled, average IOB and COB
        } else if (minCOBPredBG < 999) {
            avgPredBG = round((IOBpredBG + COBpredBG!!) / 2.0, 0)
            // if we have UAM but no COB, average IOB and UAM
        } else if (minUAMPredBG < 999) {
            avgPredBG = round((IOBpredBG + UAMpredBG!!) / 2.0, 0)
        } else {
            avgPredBG = round(IOBpredBG, 0)
        }
        // if avgPredBG is below minZTGuardBG, bring it up to that level
        if (minZTGuardBG > avgPredBG) {
            avgPredBG = minZTGuardBG
        }

        // if we have both minCOBGuardBG and minUAMGuardBG, blend according to fractionCarbsLeft
        if ((cid > 0.0 || remainingCIpeak > 0)) {
            if (enableUAM) {
                minGuardBG = fractionCarbsLeft * minCOBGuardBG + (1 - fractionCarbsLeft) * minUAMGuardBG
            } else {
                minGuardBG = minCOBGuardBG
            }
        } else if (enableUAM) {
            minGuardBG = minUAMGuardBG
        } else {
            minGuardBG = minIOBGuardBG
        }
        minGuardBG = round(minGuardBG, 0)
        // A non-finite minGuardBG is far worse than a wrong number. Every guard that reads it is a "<"
        // comparison, and those are false for NaN, so it would silently switch off both the SMB
        // suppression and the predictive low glucose suspend below - and the result would still look
        // finite afterwards, so nothing would ever report it. Stop the run instead of dosing on it.
        if (!minGuardBG.isFinite()) return abortNonFinite("minGuardBG=$minGuardBG", rT, currenttemp, basal, deliverAt)
        //console.error(minCOBGuardBG, minUAMGuardBG, minIOBGuardBG, minGuardBG);

        var minZTUAMPredBG = minUAMPredBG
        // if minZTGuardBG is below threshold, bring down any super-high minUAMPredBG by averaging
        // this helps prevent UAM from giving too much insulin in case absorption falls off suddenly
        if (minZTGuardBG < threshold) {
            minZTUAMPredBG = (minUAMPredBG + minZTGuardBG) / 2.0
            // if minZTGuardBG is between threshold and target, blend in the averaging
        } else if (minZTGuardBG < target_bg) {
            // target 100, threshold 70, minZTGuardBG 85 gives 50%: (85-70) / (100-70)
            val blendPct = (minZTGuardBG - threshold) / (target_bg - threshold)
            val blendedMinZTGuardBG = minUAMPredBG * blendPct + minZTGuardBG * (1 - blendPct)
            minZTUAMPredBG = (minUAMPredBG + blendedMinZTGuardBG) / 2.0
            //minZTUAMPredBG = minUAMPredBG - target_bg + minZTGuardBG;
            // if minUAMPredBG is below minZTGuardBG, bring minUAMPredBG up by averaging
            // this allows more insulin if lastUAMPredBG is below target, but minZTGuardBG is still high
        } else if (minZTGuardBG > minUAMPredBG) {
            minZTUAMPredBG = (minUAMPredBG + minZTGuardBG) / 2.0
        }
        minZTUAMPredBG = round(minZTUAMPredBG, 0)
        //console.error("minUAMPredBG:",minUAMPredBG,"minZTGuardBG:",minZTGuardBG,"minZTUAMPredBG:",minZTUAMPredBG);
        // if any carbs have been entered recently
        if (meal_data.carbs != 0.0) {

            // if UAM is disabled, use max of minIOBPredBG, minCOBPredBG
            if (!enableUAM && minCOBPredBG < 999) {
                minPredBG = round(max(minIOBPredBG, minCOBPredBG), 0)
                // if we have COB, use minCOBPredBG, or blendedMinPredBG if it's higher
            } else if (minCOBPredBG < 999) {
                // calculate blendedMinPredBG based on how many carbs remain as COB
                val blendedMinPredBG = fractionCarbsLeft * minCOBPredBG + (1 - fractionCarbsLeft) * minZTUAMPredBG
                // if blendedMinPredBG > minCOBPredBG, use that instead
                minPredBG = round(max(minIOBPredBG, max(minCOBPredBG, blendedMinPredBG)), 0)
                // if carbs have been entered, but have expired, use minUAMPredBG
            } else if (enableUAM) {
                minPredBG = minZTUAMPredBG
            } else {
                minPredBG = minGuardBG
            }
            // in pure UAM mode, use the higher of minIOBPredBG,minUAMPredBG
        } else if (enableUAM) {
            minPredBG = round(max(minIOBPredBG, minZTUAMPredBG), 0)
        }
        // make sure minPredBG isn't higher than avgPredBG
        minPredBG = min(minPredBG, avgPredBG)
        // Last resort backstop, same as DetermineBasalSMB. min() propagates NaN, and an unpinned
        // minPredBG would flow straight into insulinReq and rate.
        if (!minPredBG.isFinite()) minPredBG = 39.0

        consoleError.add("minPredBG: $minPredBG minIOBPredBG: $minIOBPredBG minZTGuardBG: $minZTGuardBG")
        if (minCOBPredBG < 999) {
            consoleError.add(" minCOBPredBG: $minCOBPredBG")
        }
        if (minUAMPredBG < 999) {
            consoleError.add(" minUAMPredBG: $minUAMPredBG")
        }
        consoleError.add(" avgPredBG: $avgPredBG COB: ${meal_data.mealCOB} / ${meal_data.carbs}")
        // But if the COB line falls off a cliff, don't trust UAM too much:
        // use maxCOBPredBG if it's been set and lower than minPredBG
        if (maxCOBPredBG > bg) {
            minPredBG = min(minPredBG, maxCOBPredBG)
        }

        rT.COB = meal_data.mealCOB
        rT.IOB = iob_data.iob
        rT.reason.append(
            "COB: ${round(meal_data.mealCOB, 1).withoutZeros()}, Dev: ${convert_bg(deviation.toDouble())}, BGI: ${convert_bg(bgi)}, ISF: ${convert_bg(sens)}, CR: ${
                round(profile.carb_ratio, 2)
                    .withoutZeros()
            }, Target: ${convert_bg(target_bg)}, minPredBG ${convert_bg(minPredBG)}, minGuardBG ${convert_bg(minGuardBG)}, IOBpredBG ${convert_bg(lastIOBpredBG)}"
        )
        if (lastCOBpredBG != null) {
            rT.reason.append(", COBpredBG " + convert_bg(lastCOBpredBG))
        }
        if (lastUAMpredBG != null) {
            rT.reason.append(", UAMpredBG " + convert_bg(lastUAMpredBG))
        }
        rT.reason.append("; ")
        // use naive_eventualBG if above 40, but switch to minGuardBG if both eventualBGs hit floor of 39
        var carbsReqBG = naive_eventualBG
        if (carbsReqBG < 40) {
            carbsReqBG = min(minGuardBG, carbsReqBG)
        }
        var bgUndershoot: Double = threshold - carbsReqBG
        // calculate how long until COB (or IOB) predBGs drop below min_bg
        var minutesAboveMinBG = 240
        var minutesAboveThreshold = 240
        if (meal_data.mealCOB > 0 && (ci > 0 || remainingCIpeak > 0)) {
            for (i in COBpredBGs.indices) {
                //console.error(COBpredBGs[i], min_bg);
                if (COBpredBGs[i] < min_bg) {
                    minutesAboveMinBG = 5 * i
                    break
                }
            }
            for (i in COBpredBGs.indices) {
                //console.error(COBpredBGs[i], threshold);
                if (COBpredBGs[i] < threshold) {
                    minutesAboveThreshold = 5 * i
                    break
                }
            }
        } else {
            for (i in IOBpredBGs.indices) {
                //console.error(IOBpredBGs[i], min_bg);
                if (IOBpredBGs[i] < min_bg) {
                    minutesAboveMinBG = 5 * i
                    break
                }
            }
            for (i in IOBpredBGs.indices) {
                //console.error(IOBpredBGs[i], threshold);
                if (IOBpredBGs[i] < threshold) {
                    minutesAboveThreshold = 5 * i
                    break
                }
            }
        }

        if (enableSMB && minGuardBG < threshold) {
            consoleError.add("minGuardBG ${convert_bg(minGuardBG)} projected below ${convert_bg(threshold)} - disabling SMB")
            //rT.reason += "minGuardBG "+minGuardBG+"<"+threshold+": SMB disabled; ";
            enableSMB = false
        }
        var maxDeltaPercentage = 0.2           // the AAPS default
        if (loop_wanted_smb == "fullLoop") {   // only if SMB specifically requested, e.g. for full loop
            maxDeltaPercentage = 0.3
        }
        if (maxDelta > maxDeltaPercentage * bg) {
            consoleError.add("maxDelta ${convert_bg(maxDelta)} > ${100 * maxDeltaPercentage}% of BG ${convert_bg(bg)} - disabling SMB")
            rT.reason.append("maxDelta " + convert_bg(maxDelta) + " > " + 100 * maxDeltaPercentage + "% of BG " + convert_bg(bg) + ": SMB disabled; ")
            enableSMB = false
        }
        if (enableSMB && duraFlatCapActive) {
            consoleError.add("DuraCap: dura is the main factor at a flat BG with IOB ${round(iob_data.iob, 2)} U - disabling SMB")
            rT.reason.append("DuraCap: SMB disabled; ")
            enableSMB = false
        }
        if (riseReliefActive) rT.reason.append("RiseRelief: BG >= 8 rising, HardStack and late FastRise halving off; ")
        // 2026-10-08: the SMB offset is worked out before Tier 3, because Tier 3 needs the current offset as its BG floor.
        // 2026-12-26, per explicit request: it is worked out here instead, before Rule A, because the HP gates now read it
        // too, in place of fixed mmol numbers that knew nothing about where the loop is aiming. Two different values come out
        // of it, and the gates do not share one: Rule A asks whether the prediction is under the TRUE TARGET (targetBgOrig,
        // the profile's own target, which a temp target does not move), because Rule A blocks the SMB outright.
        // The little walking cut and BsUpAM ask about the SMB TARGET OFFSET, which is what an SMB has to clear.
        val carbAgeMin = if (meal_data.carbs > 0.0) round((systemTime - meal_data.lastCarbTime) / 60000.0, 2) else 363.0
        val offset = targetOffset(
            smbDeliveryRatioMax = profile.smb_delivery_ratio_max,
            todOffsetMgdl = todOffsetMgdl,
            mildOffsetZero = mildOffsetZero,
            smbOffsetOverrideMmol = smbOffsetOverrideMmol,
            profileTargetBg = profile.profile_target_bg,
            bg = bg,
            cob = meal_data.mealCOB,
            carbAgeMin = carbAgeMin,
        )
        val trueTargetMmol = offset.targetBgOrig / 18.0182
        val targetBgOffsetMmol = offset.targetBgOffset / 18.0182
        // Read back by the plugin for the BsUpAM gate, which runs outside this function.
        lastTargetBgOffsetMgdl = offset.targetBgOffset
        val hp2LimitMmol = hp2NoSmbLimitMmol(hp2NoSmbBelowMmol, trueTargetMmol)
        val ruleARiseExempt = ruleARiseAllowed && bg >= 108.1 /* 6.0 mmol */ &&
            glucose_status.delta >= 5.4 /* 0.3 mmol */ && glucose_status.shortAvgDelta >= 5.4 &&
            glucose_status.longAvgDelta >= 3.6 /* 0.2 mmol */ && minGuardBG >= 90.1 /* 5.0 mmol */
        if (enableSMB && hypoPrediction2 != null && hp2BlocksSmb(hypoPrediction2, hp2LimitMmol) && ruleARiseExempt) {
            rT.reason.append("HP2 ${round(hypoPrediction2, 1)} < ${round(hp2LimitMmol, 1)} but steady rise, no bolus: SMB kept (RuleARise); ")
        }
        if (enableSMB && hypoPrediction2 != null && hp2BlocksSmb(hypoPrediction2, hp2LimitMmol) && !ruleARiseExempt) {
            consoleError.add("Rule A: HP2 ${round(hypoPrediction2, 1)} < ${round(hp2LimitMmol, 1)} - disabling SMB")
            rT.reason.append("HP2 ${round(hypoPrediction2, 1)} < ${round(hp2LimitMmol, 1)}: SMB disabled; ")
            enableSMB = false
        }

        consoleError.add("BG projected to remain above ${convert_bg(min_bg)} for $minutesAboveMinBG minutes")
        if (minutesAboveThreshold < 240 || minutesAboveMinBG < 60) {
            consoleError.add("BG projected to remain above ${convert_bg(threshold)} for $minutesAboveThreshold minutes")
        }
        // include at least minutesAboveThreshold worth of zero temps in calculating carbsReq
        // always include at least 30m worth of zero temp (carbs to 80, low temp up to target)
        val zeroTempDuration = minutesAboveThreshold
        // BG undershoot, minus effect of zero temps until hitting min_bg, converted to grams, minus COB
        val zeroTempEffectDouble = profile.current_basal * sens * zeroTempDuration / 60
        // don't count the last 25% of COB against carbsReq
        val COBforCarbsReq = max(0.0, meal_data.mealCOB - 0.25 * meal_data.carbs)
        val carbsReq = round(((bgUndershoot - zeroTempEffectDouble) / csf - COBforCarbsReq), "carbsReq")
        val zeroTempEffect = round(zeroTempEffectDouble, "zeroTempEffect")
        consoleError.add("naive_eventualBG: $naive_eventualBG bgUndershoot: $bgUndershoot zeroTempDuration $zeroTempDuration zeroTempEffect: $zeroTempEffect carbsReq: $carbsReq")
        if (carbsReq >= profile.carbsReqThreshold && minutesAboveThreshold <= 45) {
            rT.carbsReq = carbsReq
            rT.carbsReqWithin = minutesAboveThreshold
            rT.reason.append("$carbsReq add\'l carbs req w/in ${minutesAboveThreshold}m; ")
        }

        // don't low glucose suspend if IOB is already super negative and BG is rising faster than predicted
        if (bg < threshold && iob_data.iob < -profile.current_basal * 20 / 60 && minDelta > 0 && minDelta > expectedDelta) {
            rT.reason.append("IOB ${iob_data.iob} < ${round(-profile.current_basal * 20 / 60, 2)}")
            rT.reason.append(" and minDelta ${convert_bg(minDelta)} > expectedDelta ${convert_bg(expectedDelta)}; ")
            // predictive low glucose suspend mode: BG is / is projected to be < threshold
        } else if (bg < threshold || minGuardBG < threshold) {
            // 2026-11-15, per explicit request (setting, off by default): with an absurd forecast and a high, steady BG, keep the
            // profile basal and allow a small SMB instead of the zero temp. See hp1OverrideDose.
            val hp1HiTier = hp1OverrideHiTier(bg, glucose_status.delta, glucose_status.shortAvgDelta, iob_data.iob, iobTHvirtual, hp1LowBg50Recent)
            hp1OverrideDose(
                enabled = hp1OverrideEnabled, bg = bg, minGuardBG = minGuardBG, minPredBG = minPredBG, shortAvgDelta = glucose_status.shortAvgDelta,
                iob = iob_data.iob, iobTH = iobTHvirtual, microBolusAllowed = microBolusAllowed, hp1Mmol = hp1Mmol, used2hU = hp1Override2hU,
                bolusIncrement = profile.bolus_increment, now = currentTime, lastBolusTime = iob_data.lastBolusTime, hiTier = hp1HiTier,
            )?.let { dose ->
                rT.units = dose
                hp1OverrideDoseToStore = dose
                rT.reason.append(
                    "HP1override: SMB ${round(dose, 2)} U (tier ≥${if (hp1HiTier) 10 else 8}, forecast <${hp1OverrideAbsurdBelowMmol(bg)}), basal kept (HP1 ${round(hp1Mmol ?: 0.0, 1)}, minGuard ${convert_bg(minGuardBG)}, " +
                        "minPredBG ${convert_bg(minPredBG)}) ; "
                )
                consoleError.add("HP1 override: minGuardBG ${convert_bg(minGuardBG)} < ${convert_bg(threshold)} but HP1 ${round(hp1Mmol ?: 0.0, 1)}; SMB ${round(dose, 2)} U")
                return setTempBasal(profile.current_basal, 30, profile, rT, currenttemp)
            }
            rT.reason.append("minGuardBG ${convert_bg(minGuardBG)} < ${convert_bg(threshold)}")
            bgUndershoot = target_bg - minGuardBG
            val worstCaseInsulinReq = bgUndershoot / sens
            var durationReq = zeroTempMinutes(worstCaseInsulinReq, profile.current_basal, "durationReqLowGlucose")
            durationReq = round(durationReq / 30.0, "durationReqSteps") * 30
            // always set a 30-120m zero temp (oref0-pump-loop will let any longer SMB zero temp run)
            durationReq = min(120, max(30, durationReq))
            return setTempBasal(0.0, durationReq, profile, rT, currenttemp)
        }

        // if not in LGS mode, cancel temps before the top of the hour to reduce beeping/vibration
        // console.error(profile.skip_neutral_temps, rT.deliverAt.getMinutes());
        val minutes = Instant.fromEpochMilliseconds(rT.deliverAt!!).toLocalDateTime(AppTimeZone.current()).minute
        if (profile.skip_neutral_temps && minutes >= 55) {
            rT.reason.append("; Canceling temp at " + minutes + "m past the hour. ")
            return setTempBasal(0.0, 0, profile, rT, currenttemp)
        }

        if (eventualBG < min_bg) { // if eventual BG is below target:
            rT.reason.append("Eventual BG ${convert_bg(eventualBG)} < ${convert_bg(min_bg)}")
            // if 5m or 30m avg BG is rising faster than expected delta
            if (minDelta > expectedDelta && minDelta > 0 && carbsReq == 0) {
                // if naive_eventualBG < 40, set a 30m zero temp (oref0-pump-loop will let any longer SMB zero temp run)
                if (naive_eventualBG < 40) {
                    rT.reason.append(", naive_eventualBG < 40. ")
                    return setTempBasal(0.0, 30, profile, rT, currenttemp)
                }
                if (glucose_status.delta > minDelta) {
                    rT.reason.append(", but Delta ${convert_bg(tick.toDouble())} > expectedDelta ${convert_bg(expectedDelta)}")
                } else {
                    rT.reason.append(", but Min. Delta ${minDelta.toFixed2()} > Exp. Delta ${convert_bg(expectedDelta)}")
                }
                if (currenttemp.duration > 15 && (round_basal(basal) == round_basal(currenttemp.rate))) {
                    rT.reason.append(", temp " + currenttemp.rate + " ~ req " + round(basal, 2).withoutZeros() + "U/hr. ")
                    return rT
                } else {
                    rT.reason.append("; setting current basal of ${round(basal, 2)} as temp. ")
                    return setTempBasal(basal, 30, profile, rT, currenttemp)
                }
            }

            // calculate 30m low-temp required to get projected BG up to target
            // multiply by 2 to low-temp faster for increased hypo safety
            var insulinReq = 2 * min(0.0, (eventualBG - target_bg) / sens)
            insulinReq = round(insulinReq, 2)
            // calculate naiveInsulinReq based on naive_eventualBG
            var naiveInsulinReq = min(0.0, (naive_eventualBG - target_bg) / sens)
            naiveInsulinReq = round(naiveInsulinReq, 2)
            if (minDelta < 0 && minDelta > expectedDelta) {
                // if we're barely falling, newinsulinReq should be barely negative
                val newinsulinReq = round((insulinReq * (minDelta / expectedDelta)), 2)
                //console.error("Increasing insulinReq from " + insulinReq + " to " + newinsulinReq);
                insulinReq = newinsulinReq
            }
            // rate required to deliver insulinReq less insulin over 30m:
            var rate = basal + (2 * insulinReq)
            rate = round_basal(rate)

            // if required temp < existing temp basal
            val insulinScheduled = currenttemp.duration * (currenttemp.rate - basal) / 60
            // if current temp would deliver a lot (30% of basal) less than the required insulin,
            // by both normal and naive calculations, then raise the rate
            val minInsulinReq = kotlin.math.min(insulinReq, naiveInsulinReq)
            if (insulinScheduled < minInsulinReq - basal * 0.3) {
                rT.reason.append(", ${currenttemp.duration}m@${(currenttemp.rate).toFixed2()} is a lot less than needed. ")
                return setTempBasal(rate, 30, profile, rT, currenttemp)
            }
            if (currenttemp.duration > 5 && rate >= currenttemp.rate * 0.8) {
                rT.reason.append(", temp ${currenttemp.rate} ~< req ${round(rate, 2)}U/hr. ")
                return rT
            } else {
                // calculate a long enough zero temp to eventually correct back up to target
                if (rate <= 0) {
                    bgUndershoot = (target_bg - naive_eventualBG)
                    val worstCaseInsulinReq = bgUndershoot / sens
                    var durationReq = zeroTempMinutes(worstCaseInsulinReq, profile.current_basal, "durationReqLowTemp")
                    if (durationReq < 0) {
                        durationReq = 0
                        // don't set a temp longer than 120 minutes
                    } else {
                        durationReq = round(durationReq / 30.0, "durationReqSteps") * 30
                        durationReq = min(120, max(0, durationReq))
                    }
                    //console.error(durationReq);
                    if (durationReq > 0) {
                        rT.reason.append(", setting ${durationReq}m zero temp. ")
                        return setTempBasal(rate, durationReq, profile, rT, currenttemp)
                    }
                } else {
                    rT.reason.append(", setting ${round(rate, 2)}U/hr. ")
                }
                return setTempBasal(rate, 30, profile, rT, currenttemp)
            }
        }

        // if eventual BG is above min but BG is falling faster than expected Delta
        if (minDelta < expectedDelta) {
            // if in SMB mode, don't cancel SMB zero temp
            if (!(microBolusAllowed && enableSMB)) {
                if (glucose_status.delta < minDelta) {
                    rT.reason.append(
                        "Eventual BG ${convert_bg(eventualBG)} > ${convert_bg(min_bg)} but Delta ${convert_bg(tick.toDouble())} < Exp. Delta ${
                            convert_bg(expectedDelta)
                        }"
                    )
                } else {
                    rT.reason.append("Eventual BG ${convert_bg(eventualBG)} > ${convert_bg(min_bg)} but Min. Delta ${minDelta.toFixed2()} < Exp. Delta ${convert_bg(expectedDelta)}")
                }
                if (currenttemp.duration > 15 && (round_basal(basal) == round_basal(currenttemp.rate))) {
                    rT.reason.append(", temp " + currenttemp.rate + " ~ req " + round(basal, 2).withoutZeros() + "U/hr. ")
                    return rT
                } else {
                    rT.reason.append("; setting current basal of ${round(basal, 2)} as temp. ")
                    return setTempBasal(basal, 30, profile, rT, currenttemp)
                }
            }
        }
        // eventualBG or minPredBG is below max_bg
        if (min(eventualBG, minPredBG) < max_bg) {
            // if in SMB mode, don't cancel SMB zero temp
            if (!(microBolusAllowed && enableSMB)) {
                rT.reason.append("${convert_bg(eventualBG)}-${convert_bg(minPredBG)} in range: no temp required")
                if (currenttemp.duration > 15 && (round_basal(basal) == round_basal(currenttemp.rate))) {
                    rT.reason.append(", temp ${currenttemp.rate} ~ req ${round(basal, 2).withoutZeros()}U/hr. ")
                    return rT
                } else {
                    rT.reason.append("; setting current basal of ${round(basal, 2)} as temp. ")
                    return setTempBasal(basal, 30, profile, rT, currenttemp)
                }
            }
        }

        // eventual BG is at/above target
        // if iob is over max, just cancel any temps
        if (eventualBG >= max_bg) {
            rT.reason.append("Eventual BG " + convert_bg(eventualBG) + " >= " + convert_bg(max_bg) + ", ")
        }
        if (iob_data.iob > max_iob) {
            rT.reason.append("IOB ${round(iob_data.iob, 2)} > max_iob $max_iob")
            if (currenttemp.duration > 15 && (round_basal(basal) == round_basal(currenttemp.rate))) {
                rT.reason.append(", temp ${currenttemp.rate} ~ req ${round(basal, 2).withoutZeros()}U/hr. ")
                return rT
            } else {
                rT.reason.append("; setting current basal of ${round(basal, 2)} as temp. ")
                return setTempBasal(basal, 30, profile, rT, currenttemp)
            }
        } else { // otherwise, calculate 30m high-temp required to get projected BG down to target
            // insulinReq is the additional insulin required to get minPredBG down to target_bg
            //console.error(minPredBG,eventualBG);
            var insulinReq =
                // if (dynIsfMode) round((min(minPredBG, eventualBG) - target_bg) / future_sens, 2)
                round((min(minPredBG, eventualBG) - target_bg) / sens, 2)
            insulinReq = round(insulinReq * tddFactor, 2)
            max_iob = round(max_iob * tddFactor, 2)
            rT.reason.append("TDDfactor ${twoDecimals(tddFactor)} max_iob ${twoDecimals(max_iob)} insulinReq ${twoDecimals(insulinReq)}. ")
            // if that would put us over max_iob, then reduce accordingly
            if (insulinReq > max_iob - iob_data.iob) {
                rT.reason.append("max_iob $max_iob, ")
                insulinReq = max_iob - iob_data.iob
            }

            // rate required to deliver insulinReq more insulin over 30m:
            var rate = basal + (2 * insulinReq)
            rate = round_basal(rate)
            insulinReq = round(insulinReq, 3)
            rT.insulinReq = insulinReq
            //console.error(iob_data.lastBolusTime);
            //console.error(profile.temptargetSet, target_bg, rT.COB);
            // only allow microboluses with COB or low temp targets, or within DIA hours of a bolus
            val maxBolus: Double
            if (microBolusAllowed && enableSMB && bg > threshold) {
                // never bolus more than maxSMBBasalMinutes worth of basal
                val mealInsulinReq = round(meal_data.mealCOB / profile.carb_ratio, 3)
                val smb_max_range = smb_max_range_extension
                if (iob_data.iob > mealInsulinReq && iob_data.iob > 0) {
                    consoleError.add("IOB ${iob_data.iob} > COB ${meal_data.mealCOB}; mealInsulinReq = $mealInsulinReq")
                    consoleError.add("profile.maxUAMSMBBasalMinutes: ${profile.maxUAMSMBBasalMinutes} profile.current_basal: ${profile.current_basal}")
                    maxBolus = round(smb_max_range * profile.current_basal * profile.maxUAMSMBBasalMinutes / 60, 1)
                } else {
                    consoleError.add("profile.maxSMBBasalMinutes: ${profile.maxSMBBasalMinutes} profile.current_basal: ${profile.current_basal}")
                    maxBolus = round(smb_max_range * profile.current_basal * profile.maxSMBBasalMinutes / 60, 1)
                }
                // bolus 1/2 the insulinReq, up to maxBolus, rounding down to nearest bolus increment
                val roundSMBTo = 1 / profile.bolus_increment
                //var microBolus: Double
                var microBolus = kotlin.math.floor(kotlin.math.min(insulinReq / 2, maxBolus) * roundSMBTo) / roundSMBTo
                // Insulin step-count rules took off this SMB, for the steps arrow (see stepCutUnits)
                var stepCutDirect = 0.0
                if (autoIsfMode) {
                    val ratioHour = if (hour in 0..23) hour
                    else Instant.fromEpochMilliseconds(currentTime).toLocalDateTime(AppTimeZone.current()).hour
                    val effectiveSmbRatio = overnightSmbDeliveryRatio(smb_ratio, ratioHour)
                    if (effectiveSmbRatio != smb_ratio) {
                        consoleError.add("Overnight SMB delivery ratio: ${round(smb_ratio, 2)} -> ${round(effectiveSmbRatio, 2)} (00:00-08:00)")
                        rT.reason.append("overnight SMB ratio ${round(smb_ratio, 2)} -> ${round(effectiveSmbRatio, 2)}; ")
                    }
                    val nightSmbRatio = nightSmbRatioFloor(effectiveSmbRatio, ratioHour, glucose_status.glucose, glucose_status.delta, glucose_status.shortAvgDelta, iob_data.iob)
                    if (nightSmbRatio != effectiveSmbRatio) {
                        consoleError.add("Night SMB ratio floor: ${round(effectiveSmbRatio, 2)} -> ${round(nightSmbRatio, 2)} (23:00-07:00, BG 6.5-7.5, IOB under $NIGHT_SMB_LOW_IOB_U U)")
                        rT.reason.append("night SMB ratio ${round(effectiveSmbRatio, 2)} -> ${round(nightSmbRatio, 2)}; ")
                    }
                    microBolus = kotlin.math.min(insulinReq * nightSmbRatio, maxBolus)
                    if (microBolus > iobTHvirtual - iob_data.iob && (loop_wanted_smb == "fullLoop" || loop_wanted_smb == "enforced")) {
                        microBolus = iobTHvirtual - iob_data.iob
                        consoleError.add("Full loop capped SMB at ${round(microBolus, 2)} to not exceed $iobTHtolerance% of effective iobTH ${round(iobTHvirtual / iobTHtolerance * 100, 2)}U")
                    }
                    microBolus = kotlin.math.floor(microBolus * roundSMBTo) / roundSMBTo
                }
                val stackHour = if (hour in 0..23) hour
                else Instant.fromEpochMilliseconds(currentTime).toLocalDateTime(AppTimeZone.current()).hour
                val stacked = smbStackTrim(
                    microBolus = microBolus,
                    smbIntervalSec = smbIntervalSec,
                    stackStart = smbStackStart,
                    nowMs = currentTime,
                    hour = stackHour,
                    iob = iob_data.iob,
                    maxIob = profile.max_iob,
                )
                microBolus = stacked.microBolus
                if (stacked.reason.isNotEmpty()) rT.reason.append(stacked.reason)
                smbStackStartToStore = stacked.stackStart
                val tier3Hour = if (hour in 0..23) hour
                else Instant.fromEpochMilliseconds(currentTime).toLocalDateTime(AppTimeZone.current()).hour
                // Minute of the day for the morning cap; a test that fixes the hour gets minute 0 of that hour
                val tier3MinuteOfDay = if (hour in 0..23) tier3Hour * 60
                else Instant.fromEpochMilliseconds(currentTime).toLocalDateTime(AppTimeZone.current()).let { it.hour * 60 + it.minute }
                val morningCapU = morningBoostCapU(tier3MinuteOfDay, noStepsSince3Am, bg, profile.max_iob)
                fun tier3At(scale: Double) = tier3BoostMicroBolus(
                    enabled = uamBoostEnabled,
                    hour = tier3Hour,
                    daytimeBypass = daytimeGateBypass,
                    unrestricted = uamBoostUnrestricted,
                    mildThisCycle = mildThisCycle && !hiBrkQuietUamBlock,
                    bg3ThisCycle = bg3ThisCycle && !hiBrkQuietUamBlock,
                    uamBoostRecent = uamBoostRecent,
                    smbDeliveryRatio = profile.smb_delivery_ratio,
                    microBolus = microBolus,
                    insulinReq = insulinReq,
                    basal = basal,
                    maxBolusSetting = uamBoostMaxBolus,
                    maxIob = profile.max_iob,
                    maxIobPercent = uamBoostMaxIobPercent,
                    scaleSetting = scale,
                    profilePercent = profile_percentage,
                    bg = bg,
                    targetBg = target_bg,
                    targetBgOffsetMgdl = offset.targetBgOffset,
                    iob = iob_data.iob,
                    cob = meal_data.mealCOB,
                    delta = glucose_status.delta,
                    longAvgDelta = glucose_status.longAvgDelta,
                    bgAcceleration = bgAcceleration,
                    recentLowBg = recentLowBg,
                    roundSmbTo = roundSMBTo,
                    riseHold = riseHold,
                    firstRiseBoost = firstRiseBoostAllowed(uamBstMinutesAgo),
                    morningCapU = morningCapU,
                    fastCarbsRecent = fastCarbsRecent,
                )
                val tier3 = tier3At(uamBoostScale)
                if (tier3WalkingFactor > 0.0 && tier3WalkingFactor < 1.0) {
                    // The same boost at the scale before walking halved it
                    val unwalked = tier3At(uamBoostScale / tier3WalkingFactor)
                    if (unwalked.enhanced) stepCutDirect += (unwalked.microBolus - tier3.microBolus).coerceAtLeast(0.0)
                }
                val ordinarySmb = microBolus
                microBolus = tier3.microBolus
                if (tier3.enhanced && microBolus > TIER3_STEP_CUT_ABOVE_U && tier3StepDoseFactor < 1.0) {
                    val preStepCut = microBolus
                    microBolus = max(ordinarySmb, floor(microBolus * tier3StepDoseFactor * roundSMBTo) / roundSMBTo)
                    stepCutDirect += (preStepCut - microBolus).coerceAtLeast(0.0)
                    consoleError.add("Tier 3 over ${TIER3_STEP_CUT_ABOVE_U}U while walking: ${preStepCut.toFixed2()} x $tier3StepDoseFactor -> ${microBolus.toFixed2()}U")
                    rT.reason.append("Tier3 walking x$tier3StepDoseFactor: ${preStepCut.toFixed2()} -> ${microBolus.toFixed2()}U; ")
                }
                val tier3Enhanced = tier3.enhanced
                val tier3Allowance = tier3.finalIobAllowance
                if (tier3.reason.isNotEmpty()) rT.reason.append(tier3.reason)
                tier3.console.lines().filter { it.isNotBlank() }.forEach { consoleError.add(it) }
                if (fastRiseSettingOn != null) {
                    val nowHour = if (hour in 0..23) hour
                    else Instant.fromEpochMilliseconds(currentTime).toLocalDateTime(AppTimeZone.current()).hour
                    val loReb = loRebWindow(
                        bg = bg,
                        delta = glucose_status.delta,
                        shortDelta = glucose_status.shortAvgDelta,
                        systemTimeMs = systemTime,
                        lastAlarmHypoAtMs = lastAlarmHypoAt,
                        cob = meal_data.mealCOB,
                        uci = 0.0,
                        csf = 1.0,
                        recentLowReboundGuardEnabled = lowReboundGuardEnabled,
                    )
                    if (!lowReboundGuardEnabled) rT.reason.append("LoReb OFF (test) ")
                    val slope = if (fastRiseSlopeRatio > 0.0) fastRiseSlopeRatio else 1.0
                    val uncappedMicroBolus = microBolus
                    // The delta threshold the fast-rise tiers use, written out as the 3426 master does.
                    val thresholdForFastRise = tddFactor * 0.030 * profile.max_iob
                    val thresholdText = "Delta threshold TDDfactor * 0.030 * profile.max_iob = (${round(tddFactor, 2)} * 0.030 * ${round(profile.max_iob, 2)})= ${round(thresholdForFastRise, 2)} "
                    rT.reason.append(thresholdText)
                    consoleError.add(thresholdText)
                    val morningAndGlitch = morningThenGlitch(
                        showerInput = ShowerTwilightInput(
                            hour = nowHour,
                            bg = bg,
                            steps60 = steps60,
                            cob = meal_data.mealCOB,
                            tempTargetSet = profile.temptargetSet,
                            delta = glucose_status.delta / slope,
                            shortDelta = glucose_status.shortAvgDelta / slope,
                            iobThUser = iobThUser,
                            rawDelta5 = rawDelta5Mgdl,
                            aapsDelta1 = aapsDelta1Mgdl,
                            microBolus = microBolus,
                            iob = iob_data.iob,
                            maxIob = profile.max_iob,
                            showerMinutesAgo = showerMinutesAgo,
                        ),
                        glitchInput = SensorGlitchInput(
                            bgAcceleration = bgAcceleration,
                            delta = glucose_status.delta / slope,
                            shortDelta = glucose_status.shortAvgDelta / slope,
                            longDelta = glucose_status.longAvgDelta / slope,
                            iob = iob_data.iob,
                            cob = meal_data.mealCOB,
                            bg = bg,
                            hour = nowHour,
                            tempTargetSet = profile.temptargetSet,
                            targetBg = target_bg,
                            rawDelta5 = rawDelta5Mgdl,
                            aapsDelta1 = aapsDelta1Mgdl,
                            microBolus = microBolus,
                        ),
                    )
                    microBolus = morningAndGlitch.microBolus
                    if (morningAndGlitch.reason.isNotEmpty()) rT.reason.append(morningAndGlitch.reason)
                    val adjusted = fastRiseAdjustedMicroBolus(
                        microBolus = microBolus,
                        roundSmbTo = roundSMBTo,
                        loReb = loReb,
                        input = FastRiseSizeInput(
                            bg = bg,
                            delta = glucose_status.delta,
                            shortDelta = glucose_status.shortAvgDelta,
                            longDelta = glucose_status.longAvgDelta,
                            rawDelta5 = rawDelta5Mgdl,
                            aapsDelta1 = aapsDelta1Mgdl,
                            cob = meal_data.mealCOB,
                            iob = iob_data.iob,
                            maxIob = profile.max_iob,
                            microBolus = microBolus,
                            threshold = tddFactor * 0.030 * profile.max_iob,
                            hour = nowHour,
                            slopeRatio = fastRiseSlopeRatio,
                            libreActive = libreActive,
                            tempTargetSet = profile.temptargetSet,
                            fastRiseSettingOn = fastRiseSettingOn,
                        ),
                    )
                    microBolus = adjusted.microBolus
                    if (adjusted.reason.isNotEmpty()) rT.reason.append(adjusted.reason)
                    val minuteOfDay = Instant.fromEpochMilliseconds(currentTime)
                        .toLocalDateTime(AppTimeZone.current())
                        .let { it.hour * 60 + it.minute }
                    val fastRiseNow = iobCreditFastRise
                    val after = afterFastRiseSmb(
                        AfterFastRiseInput(
                            stepBrakesOff = stepBrakesOff,
                            targetBgOffsetMmol = targetBgOffsetMmol,
                            tier = adjusted.tier,
                            libreActive = libreActive,
                            tempTargetSet = profile.temptargetSet,
                            microBolus = microBolus,
                            roundSmbTo = roundSMBTo,
                            earlyMorning = EarlyMorningTwilightInput(
                                hour = nowHour,
                                iob = iob_data.iob,
                                maxIob = profile.max_iob,
                                cob = meal_data.mealCOB,
                                immediateRawDelta5 = immediateRawDelta5Mgdl,
                                rawDelta15 = rawDelta15Mgdl,
                                bg = bg,
                                delta = glucose_status.delta / slope,
                                shortDelta = glucose_status.shortAvgDelta / slope,
                                steps60 = steps60,
                                microBolus = microBolus,
                            ),
                            threshold = tddFactor * 0.030 * profile.max_iob,
                            steps30 = steps30,
                            steps60 = steps60,
                            steps180 = steps180,
                            loRebActive = loReb.active,
                            loRebGuardEnabled = lowReboundGuardEnabled,
                            fastRiseNow = fastRiseNow,
                            iob = iob_data.iob,
                            maxIob = profile.max_iob,
                            cob = meal_data.mealCOB,
                            smbSum30 = smbSum30Min,
                            bolusSum30 = bolusSum30ForCap,
                            cap30 = smbCap30ForCap,
                            cap30Note = smbCap30Note,
                            cap30Walking = smbCap30Walking,
                            cap30WalkingScale = smbCap30WalkingScale,
                            smbSum10 = smbSum10Min,
                            minuteOfDay = minuteOfDay,
                            bg = bg,
                            uncappedMicroBolus = uncappedMicroBolus,
                            stepCutSinceUncapped = morningAndGlitch.stepCut,
                            steps5 = steps5,
                            steps15 = steps15,
                            hypoPrediction2 = hypoPrediction2,
                            hp1Mmol = hp1Mmol,
                            hpBudgetActive = hpBudgetActive,
                            sensMgdl = sens,
                            riseReliefActive = riseReliefActive,
                            uamBoostThisCycle = tier3Enhanced,
                            firstRiseBoost = tier3.firstRise,
                            smbBoostRecent = smbBoostRecent,
                            nightFrSkipActive = nightFrSkipActive,
                            uamBoostRecent = uamBoostRecent,
                            uamBstMinutesAgo = uamBstMinutesAgo,
                            sub75Cooldown = sub75Cooldown,
                            highRiseCapRelease = highRiseCapRelease(
                                bg, glucose_status.delta, glucose_status.shortAvgDelta, minPredBG, iob_data.iob, profile.max_iob, minuteOfDay
                            ),
                            riseHold = riseHold,
                        )
                    )
                    microBolus = after.microBolus
                    stepCutDirect += after.stepCut
                    if (after.reason.isNotEmpty()) rT.reason.append(after.reason)
                    after.console.lines().filter { it.isNotBlank() }.forEach { consoleError.add(it) }
                }

                // calculate a long enough zero temp to eventually correct back up to target
                val smbTarget = target_bg
                val worstCaseInsulinReq = (smbTarget - (naive_eventualBG + minIOBPredBG) / 2.0) / sens
                var durationReq = zeroTempMinutes(worstCaseInsulinReq, profile.current_basal, "durationReqSmb")

                // if insulinReq > 0 but not enough for a microBolus, don't set an SMB zero temp
                if (insulinReq > 0 && microBolus < profile.bolus_increment) {
                    durationReq = 0
                }

                var smbLowTempReq = 0.0
                if (durationReq <= 0) {
                    durationReq = 0
                    // don't set an SMB zero temp longer than 60 minutes
                } else if (durationReq >= 30) {
                    durationReq = round(durationReq / 30.0, "durationReqSteps") * 30
                    durationReq = min(60, max(0, durationReq))
                } else {
                    // if SMB durationReq is less than 30m, set a nonzero low temp
                    //
                    // durationReq is how many minutes of basal we want to hold back. The pump gets a
                    // 30 minute temp instead of a shorter zero temp, so the rate must deliver what is
                    // left over: full basal for the other 30 - durationReq minutes, spread across the
                    // whole 30.
                    //
                    // oref has this the other way round (basal * durationReq / 30). That gets it
                    // backwards: asking to hold back 29 of 30 minutes produced 29/30 of the basal
                    // rate, so almost nothing was held back, and asking to hold back 1 minute cut the
                    // rate to 1/30. We deliberately differ from oref here. See issue #5082.
                    smbLowTempReq = round(basal * (30 - durationReq) / 30.0, 2)
                    durationReq = 30
                }
                rT.reason.append(" insulinReq $insulinReq")
                if (microBolus >= maxBolus) {
                    rT.reason.append("; maxBolus $maxBolus")
                }
                if (durationReq > 0) {
                    rT.reason.append("; setting ${durationReq}m low temp of ${smbLowTempReq}U/h")
                }
                rT.reason.append(". ")

                // seconds since last bolus
                val lastBolusAge = (systemTime - iob_data.lastBolusTime) / 1000.0
                //console.error(lastBolusAge);
                // allow SMBIntervals between 1 and 10 minutes
                var SMBInterval = min(10, max(1, profile.SMBInterval)) * 60.0   // in seconds
                val cadenceMinuteOfDay = Instant.fromEpochMilliseconds(currentTime)
                    .toLocalDateTime(AppTimeZone.current())
                    .let { it.hour * 60 + it.minute }
                val flooredInterval = overnightSmbIntervalSec(SMBInterval, cadenceMinuteOfDay, bg)
                if (flooredInterval != SMBInterval) {
                    consoleError.add("Overnight SMB cadence floor: interval ${round(SMBInterval / 60.0, 1)}m -> 3.0m (22:00-04:00, BG ${round(bg, 0)} < 8.0mmol)")
                    SMBInterval = flooredInterval
                }
                //console.error(naive_eventualBG, insulinReq, worstCaseInsulinReq, durationReq);
                consoleError.add("naive_eventualBG $naive_eventualBG,${durationReq}m ${smbLowTempReq}U/h temp needed; last bolus ${round(lastBolusAge / 60.0, 1)}m ago; maxBolus: $maxBolus")
                consoleError.add("offsetSoZeroSMB ${offset.offsetSoZeroSmb}")
                tier3Allowance?.let { allowance ->
                    if (microBolus > allowance) {
                        val beforeTier3FinalCap = microBolus
                        microBolus = allowance
                        rT.reason.append(" Tier 3 final IOB allowance: ${round(beforeTier3FinalCap, 2)} -> ${round(microBolus, 2)}U ")
                    }
                }
                val gated = applyTargetOffsetToSmb(
                    microBolus = microBolus,
                    bg = bg,
                    offset = offset,
                    roundSmbTo = roundSMBTo,
                    // 2026-10-08, per explicit request: no exemption for BMild, bg3, the failsafe or Tier 3 fire cycles any more.
                    skipCarbBand = false,
                    mildOffsetZero = mildOffsetZero,
                )
                microBolus = gated.first
                if (gated.second.isNotEmpty()) rT.reason.append(gated.second)
                // The shared rule (15 s tolerance since 2026-12-14) the loop and the queue use too, with our overnight floor in SMBInterval
                if (!SmbIntervalGate.tooSoon(iob_data.lastBolusTime, (SMBInterval / 60.0).toInt(), systemTime)) {
                    if (microBolus > 0) {
                        rT.units = microBolus
                        if (tier3Enhanced) {
                            uamBoostFiredThisCycle = true
                            rT.reason.append("Tier 3 UAM Boost survived final safety modifiers and reached delivery output. ")
                        }
                        rT.reason.append("Microbolusing ${microBolus}U. ")
                        // Steps arrow (2026-10-29): read back from the loop result by the main graph
                        stepCutUnits(microBolus, stepCutDirect, stepInsulinMultiplier)?.let { rT.reason.append("StepCut=$it ") }
                    } else if (stepCutDirect >= 0.01) {
                        // 2026-11-24, per explicit request: step counts cut this SMB to 0, so there is no SMB to hang the red
                        // arrow on. Its own token; the main graph draws the red arrow alone at this loop (TreatmentGraphData.stepCutOnly).
                        rT.reason.append("StepCutOnly=${twoDecimals(stepCutDirect)} ")
                    }
                } else {
                    val nextBolusMins = (SMBInterval - lastBolusAge) / 60.0
                    val nextBolusSeconds = (SMBInterval - lastBolusAge) % 60
                    val waitingSeconds = round(nextBolusSeconds, 0) % 60
                    val waitingMins = round(nextBolusMins - waitingSeconds / 60.0, 0)
                    rT.reason.append("Waiting ${waitingMins.withoutZeros()}m ${waitingSeconds.withoutZeros()}s to microbolus again.")
                }
                //rT.reason += ". ";

                // SmbCapNoLowTemp (2026-12-08, per explicit request; same as v3): the SMB low temp was sized from
                // the first microBolus, before the late-FastRise, 30/10-min caps and the rest cut it. When those
                // caps take the SMB below one pump step while insulin is still needed, no SMB goes out, so keeping
                // the low temp loses both. 8 Dec Live 14:46-14:48: BG 8.8-9.1 rising, insulinReq 1.4-2.3 U,
                // 30-min cap left 0.05 -> 0, loop set 0.2 then 0.0 U/h. Fall through to the normal temp logic.
                if (durationReq > 0 && insulinReq > 0 && microBolus < profile.bolus_increment) {
                    rT.reason.append("SMB capped below ${round(profile.bolus_increment, 2)}U: low temp dropped. ")
                    durationReq = 0
                }
                // if no zero temp is required, don't return yet; allow later code to set a high temp
                if (durationReq > 0) {
                    rT.rate = smbLowTempReq
                    rT.duration = durationReq
                    return rT
                }

            }

            val maxSafeBasal = getMaxSafeBasal(profile)

            if (rate > maxSafeBasal) {
                rT.reason.append("adj. req. rate: ${round(rate, 2)} to maxSafeBasal: ${maxSafeBasal.withoutZeros()}, ")
                rate = round_basal(maxSafeBasal)
            }

            val insulinScheduled = currenttemp.duration * (currenttemp.rate - basal) / 60
            if (insulinScheduled >= insulinReq * 2) { // if current temp would deliver >2x more than the required insulin, lower the rate
                rT.reason.append("${currenttemp.duration}m@${(currenttemp.rate).toFixed2()} > 2 * insulinReq. Setting temp basal of ${round(rate, 2)}U/hr. ")
                return setTempBasal(rate, 30, profile, rT, currenttemp)
            }

            if (currenttemp.duration == 0) { // no temp is set
                rT.reason.append("no temp, setting " + round(rate, 2).withoutZeros() + "U/hr. ")
                return setTempBasal(rate, 30, profile, rT, currenttemp)
            }

            if (currenttemp.duration > 5 && (round_basal(rate) <= round_basal(currenttemp.rate))) { // if required temp <~ existing temp basal
                rT.reason.append("temp ${(currenttemp.rate).toFixed2()} >~ req ${round(rate, 2).withoutZeros()}U/hr. ")
                return rT
            }

            // required temp > existing temp basal
            rT.reason.append("temp ${currenttemp.rate.toFixed2()} < ${round(rate, 2).withoutZeros()}U/hr. ")
            return setTempBasal(rate, 30, profile, rT, currenttemp)
        }
    }
}

/** The forecast and the hypo guard use at most this many times the profile ISF (2026-11-15, see predSens). */
// 2026-12-12, per explicit request: lowered from 2.0 to 1.0. 12 Dec 09:26 Live: AutoISF ISF 15.7, capped to 9.4 (2x), still
// crashed the forecast to 2.2 with 1.6 U on board while BG stayed at 7.7-8.0. The forecast now never uses a weaker ISF than
// the profile. Dosing still uses the full AutoISF ISF, so the brake still makes SMBs smaller.
internal const val PRED_SENS_CAP = 1.0

/** The ISF the forecast and the hypo guard use: the AutoISF ISF, at most [PRED_SENS_CAP] times the profile ISF. */
internal fun cappedPredSens(sens: Double, profileSens: Double): Double = min(sens, PRED_SENS_CAP * profileSens)

/**
 * A fast rise right now. The same test the SMB block used as a local `fastRiseNow`, lifted here so the forecast can
 * use it too. All of it comes from this loop's inputs, so it can run before the forecast. Replay experiment only.
 */
internal fun fastRiseNowDetected(
    libreActive: Boolean,
    bg: Double,
    cob: Double,
    delta: Double,
    shortAvgDelta: Double,
    rawDelta5Mgdl: Double,
    aapsDelta1Mgdl: Double,
): Boolean = libreActive &&
    bg > 6.0 * 18.0 &&
    bg < 12.0 * 18.0 &&
    cob <= 25.0 &&
    delta >= 0.25 * 18.0 &&
    shortAvgDelta >= 0.10 * 18.0 &&
    rawDelta5Mgdl >= 0.25 * 18.0 &&
    aapsDelta1Mgdl >= 0.25 * 18.0

/**
 * How long the fast-rise latch holds after the last fast-rise cycle, in minutes.
 *
 * The momentary [fastRiseNowDetected] test is too noisy to gate the forecast ISF with: on 31 December between 10:00 and
 * 11:18 it went on and off four times, and one of those flips (11:01, raw 5 min delta 4.07 mg/dL against a 4.5 bar, with
 * 8.62 either side) moved insulinReq by 1.8 U from one minute to the next. The latch keeps the gate on over such a gap.
 * 30 minutes is about one insulin peak, by which time insulin given during the rise has largely acted.
 */
internal const val IOB_CREDIT_LATCH_MIN = 30

/**
 * The end of the fast-rise latch. A fast-rise cycle starts it again from now; any other cycle keeps what was stored, so
 * the latch runs out [IOB_CREDIT_LATCH_MIN] minutes after the last fast rise. Replay experiment only.
 */
internal fun iobCreditLatchEnd(now: Long, fastRiseNow: Boolean, previous: Long): Long =
    if (fastRiseNow) now + IOB_CREDIT_LATCH_MIN * 60_000L else previous

/**
 * Replay experiment, OFF in the app (nothing sets it but the replay harness), 2026-12-31.
 * Off = the live rule. FastRiseOnly = only while [fastRiseNowDetected]. FastRiseLatched = from the first fast-rise
 * cycle until [IOB_CREDIT_LATCH_MIN] minutes after the last one. Always = every cycle.
 * It credits the insulin already on board at the weaker of the AutoISF ISF and the profile ISF, so stacked insulin is
 * never taken to do less than the profile says. Sizing a new dose keeps the AutoISF ISF.
 */
enum class IobCreditMode { Off, FastRiseOnly, FastRiseLatched, Always }

/** HP1 override: at most this much per SMB, and at most HP1_OVERRIDE_2H_U in 2 h (2026-11-15, see hp1OverrideDose). */
internal const val HP1_OVERRIDE_DOSE_U = 0.1
internal const val HP1_OVERRIDE_2H_U = 0.3
private const val HP1_OVERRIDE_WINDOW_MS = 2 * 60 * 60_000L

/** HP1 override BG 10+ tier (2026-11-16): per SMB and per 2 h. See [hp1OverrideHiTier]. */
internal const val HP1_OVERRIDE_HI_DOSE_U = 0.2
internal const val HP1_OVERRIDE_HI_2H_U = 0.6

/** The forecast (minGuardBG or minPredBG) counts as absurd under this many mmol: 2.0, or 3.0 at BG 11.0 mmol or more (2026-11-16, per explicit request). */
internal fun hp1OverrideAbsurdBelowMmol(bg: Double): Double = if (bg >= 198.0 /* 11.0 mmol */) 3.0 else 2.0

/**
 * BG 10+ tier (2026-11-16, per explicit request): BG >= 10.0 mmol, delta >= 0 as well as short delta >= 0, IOB under half of
 * iobTH and no recent low (LowBG state "50recent"). Then [hp1OverrideDose] gives up to HP1_OVERRIDE_HI_DOSE_U per SMB and
 * HP1_OVERRIDE_HI_2H_U in 2 h. One shared 2 h log: below 10 only the 0.3 U limit applies, counting everything already given.
 * Why: on 16 Nov 19:41-19:53 the 0.3 U was used up at BG 8.4-9.3, so from 20:09 to 20:27 the guard zero-temped at BG 11.2,
 * SDelta 0.36, IOB 2.9 (iobTH 6.65). Both real falls the guard caught (31 Oct, 6 Nov) began below 10, after SMB/temp bursts
 * or a manual bolus, so this tier would not have fired at their start.
 */
internal fun hp1OverrideHiTier(bg: Double, delta: Double, shortAvgDelta: Double, iob: Double, iobTH: Double, lowBg50Recent: Boolean): Boolean =
    bg >= 180.0 /* 10.0 mmol */ && delta >= 0.0 && shortAvgDelta >= 0.0 && iob < iobTH * 0.5 && !lowBg50Recent

/**
 * HP1 override (2026-11-15, per explicit request; the setting is off by default). The hypo guard fired, but BG is 8.0 mmol or
 * more and not falling (short delta >= 0), the forecast is absurd (minGuardBG or minPredBG < 2.0 mmol), IOB < iobTH, this loop's
 * HP1 is 6.0 mmol or more, SMBs are allowed and the last bolus was at least 1 minute ago. The dose is at most
 * HP1_OVERRIDE_DOSE_U, and at most HP1_OVERRIDE_2H_U in 2 h ([used2hU], from the plugin's log). Null means the guard runs as usual.
 *
 * Evidence (Live 27 Oct-15 Nov, 5,547 five-minute cycles): this rule fired in 55 cycles with no BG under 3.9 in the next 2 h;
 * the extra insulin those cycles had room for was 0.12 U at the least, 0.25 U at the 10th percentile.
 */
internal fun hp1OverrideDose(
    enabled: Boolean, bg: Double, minGuardBG: Double, minPredBG: Double, shortAvgDelta: Double, iob: Double, iobTH: Double,
    microBolusAllowed: Boolean, hp1Mmol: Double?, used2hU: Double, bolusIncrement: Double, now: Long, lastBolusTime: Long,
    hiTier: Boolean = false,
): Double? {
    if (!enabled || !microBolusAllowed) return null
    if (bg < 144.0 /* 8.0 mmol */ || shortAvgDelta < 0.0) return null
    val absurdBelow = hp1OverrideAbsurdBelowMmol(bg) * 18.0
    if (!(minGuardBG < absurdBelow || minPredBG < absurdBelow)) return null
    if (iob >= iobTH) return null
    if (hp1Mmol == null || !hp1Mmol.isFinite() || hp1Mmol < 6.0) return null
    if (now - lastBolusTime < 60_000L) return null
    val step = if (bolusIncrement > 0.0) bolusIncrement else 0.05
    val room = (if (hiTier) HP1_OVERRIDE_HI_2H_U else HP1_OVERRIDE_2H_U) - used2hU
    val dose = floor(min(if (hiTier) HP1_OVERRIDE_HI_DOSE_U else HP1_OVERRIDE_DOSE_U, room) / step + 1e-9) * step
    return if (dose >= step - 1e-9) dose else null
}

/** The HP1 override units given in the last 2 h, from the "time:units;..." log. */
internal fun hp1OverrideUsedU(log: String, now: Long): Double = hp1OverrideEntries(log, now).sumOf { it.second }

/** The log with [dose] added at [now], dropping entries older than 2 h. */
internal fun hp1OverrideLogWith(log: String, now: Long, dose: Double): String =
    (hp1OverrideEntries(log, now) + (now to dose)).joinToString("") { "${it.first}:${it.second};" }

private fun hp1OverrideEntries(log: String, now: Long): List<Pair<Long, Double>> =
    log.split(';').mapNotNull { entry ->
        val parts = entry.split(':')
        val time = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        val units = parts.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
        if (now - time in 0..HP1_OVERRIDE_WINDOW_MS) time to units else null
    }

/** A Tier 3 dose above this (U) is cut by the delayed-dose walking levels (2026-11-20, per explicit request). */
private const val TIER3_STEP_CUT_ABOVE_U = 1.0
