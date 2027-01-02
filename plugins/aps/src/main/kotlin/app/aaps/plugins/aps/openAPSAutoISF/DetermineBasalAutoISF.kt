package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.keys.time.AppTimeZone
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.FAST_CARBS_BLOCK_MINUTES
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.AutosensResult
import app.aaps.core.interfaces.aps.CurrentTemp
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.aps.GlucoseStatusAutoIsf
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.aps.MealData
import app.aaps.core.interfaces.aps.OapsProfileAutoIsf
import app.aaps.core.interfaces.aps.Predictions
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.LongKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import java.text.DecimalFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

// Inputs are mg/dL (deltas per five minutes), matching determine_basal's native units.
internal fun loRebLookbackMinutes(bg: Double, delta: Double, shortDelta: Double): Int =
    if (bg.isFinite() && delta.isFinite() && shortDelta.isFinite() &&
        bg > 6.0 * 18.0 && delta > 0.10 * 18.0 && shortDelta > 0.10 * 18.0
    ) 30 else 60

@Singleton
class DetermineBasalAutoISF @Inject constructor(
    private val profileUtil: ProfileUtil
) {

    @Inject lateinit var preferences: Preferences
    @Inject lateinit var profileFunction: ProfileFunction
    @Inject lateinit var config: Config

    // 2026-12-06, per explicit request: the first 4 characters of the commit after the version label ("ai321_1658 (55a8)"),
    // so the OpenAPS tab shows which build the loop runs. HEAD is "git describe --always": a hash, or "tag-N-g<hash>".
    private val commitShort: String get() = config.HEAD.substringAfterLast("-g").take(4)

    // TDD-based ratio passed from OpenAPSAutoISFPlugin via class-level properties (Option 3)
    var tddRatio: Double = 1.0
    var tdd7D: Double = 0.0

    // Tier 3 notification signal. It is set only at the final delivery gate when a positive SMB whose
    // candidate was genuinely increased by Tier 3 is written to rT.units. OpenAPSAutoISFPlugin owns the
    // resulting CarePortal/SMS side effects; this calculation class performs no I/O.
    var uamBoostFiredThisCycle: Boolean = false

    // lastUamBoostFireTimestamp (Tier 3's own 10-min self-throttle, added 2026-08-23) removed 2026-08-24:
    // entry triggers are still bmildBasicCriteriaMet / bg3BasicCriteriaMet (BMild/bg3 stay on their own
    // 5-min readyToRun). 2026-09-21: T3 itself is also skipped while uamBoostRecent (UamBst marked in
    // the last 20 min) or live smb_delivery_ratio > 0.50. T3 never writes SMBdel.

    // T3AcceISF observation-only shadow check (added 2026-08-24, removed 2026-08-27 per explicit
    // instruction -- no longer wanted: "I don't need 'how often would the old approach have fired'").
    // Was: Tier 3's ORIGINAL gate shape (delta/ratio thresholds, throttle, quiet window, sub-7.5mmol
    // guard, including eventualBG/insulinReq) with acce_ISF swapped in for bg_acce, kept purely to log
    // how often it WOULD have fired, independent of bmildBasicCriteriaMet. Never had any dosing effect.
    // acceIsfValue (the determine_basal() parameter this fed) is left in place -- also used by the
    // replay/digital-twin trace schema (OpenAPSAutoISFPlugin.kt's replayAcceIsfValue) -- just unused
    // inside this function now.

    // Added 2026-08-24 as an observation-only shadow of the reference's fastCarbRebound/fastCarbScale
    // logic (see tier3BoostReferenceComparison()'s own doc comment), recomputed in the real
    // (BMild/bg3-triggered) dosing block from the SAME inputs already in scope. Level 1 activated
    // 2026-09-08: the scale now actually reduces the Tier 3 SMB when Tier 3 raised it that cycle.
    // This flag still also drives OpenAPSAutoISFPlugin.kt's CarePortal note. Same no-I/O split as
    // the flags above.
    var tier3FastCarbReboundObservedThisCycle: Boolean = false

    // Observation-only, same no-I/O split as the flag above -- drives OpenAPSAutoISFPlugin.kt's
    // CarePortal note for the "recent-low rebound guard" (search that name in this file), which
    // previously only ever appended to rT.reason with no visible note, so it couldn't be checked from
    // the AIV export without pulling raw device logs. Added 2026-09-16, per explicit request.
    var recentLowReboundGuardFiredThisCycle: Boolean = false

    // DuraCap (2026-10-21, per explicit request): set by the plugin each cycle. True while dura is the main factor, BG is
    // flat and under 6.8 mmol, there are no carbs and IOB is already 1 U or more. Then no SMB is given and a temp basal
    // is never above the profile basal. On 21 Oct 07:55-08:22 about 20 small SMBs and a temp basal up to 2.7 U/h at a
    // flat 6.4 built IOB to 1.46 U, and BG fell to 3.5 by 09:46. See duraFlatCapApplies in the plugin.
    var duraFlatCapActive: Boolean = false

    /** The deviation (Dev) of the last cycle, in mg/dL per 30 min. Read by the night floor (see nightLowFloorMinutes). */
    var lastDeviationMgdl: Double? = null

    // Rule A (2026-10-26, per explicit request): set by the plugin each cycle. No SMB while the live hypoprediction HP2
    // ([hp2NowMmol], (BG - IOB) + 0.25 SDelta + 0.25 UKF delta5 + COB/12) is below [hp2NoSmbBelowMmol]; temp basal still
    // works. A limit of 0 turns it off, and an HP2 that cannot be worked out (no UKF delta) never blocks. 26 Oct: HP2 was
    // 3.9-5.1 while 3.15 U of SMBs followed a 2.2 U meal bolus, and BG fell from 10.9 to 3.8.
    var hp2NowMmol: Double? = null
    var hp2NoSmbBelowMmol: Double = 5.0

    // The SMB target offset of the last run, in mg/dL, read back by the plugin for the BsUpAM gate, which runs outside
    // determine_basal. 0.0 means no run yet and keeps the gates that read it closed.
    var lastTargetBgOffsetMgdl: Double = 0.0

    // HpBudget (2026-12-08, per explicit request): set by the plugin each cycle. True when HP2 >= 6.0 mmol, Delta and
    // SDelta >= 0.3 mmol, 06:00-22:00 and no BG under 4.0 in the last 60 min. HP2 is roughly "BG after all insulin on
    // board has worked", so at 6.0 or more more insulin is still safe. While true, the late-FastRise cut and the 30/10-min
    // SMB caps are replaced by one budget: an SMB may take HP2 down to 5.5 and no further ((HP2 - 5.5) / ISF). Each SMB
    // raises IOB, which lowers HP2 at once, so the budget cannot stack. 8 Dec Live 14:46-14:50: HP 6.0-6.8, BG 8.8-9.5
    // rising 0.8/5 min, IOB 3.2, every SMB held at 0-0.05 by the caps. 26 Oct (Rule A's low): HP2 3.9-5.1, so not active.
    var hpBudgetActive: Boolean = false

    // RuleARise (2026-12-08, per explicit request): set by the plugin each cycle. True when there was no manual bolus and
    // no BG under 4.0 in the last 60 min, 06:00-22:00. Rule A then does not block SMBs on a steady rise (Delta and SDelta
    // >= 0.3, LDelta >= 0.2 mmol, BG >= 6.0, minGuardBG >= 5.0). Rule A was built for 26 Oct, where the SMBs followed a
    // 2.2 U meal bolus; that case keeps the block. 8 Dec Live 14:28-14:34: no bolus, BG 6.0 -> 6.8 rising 0.4-0.6/5 min,
    // Rule A held every SMB while HP2 sat at 4.3-5.0 just after a 1.1 U boost.
    var ruleARiseAllowed: Boolean = false

    // RiseRelief (2026-12-08, per explicit request): set by the plugin each cycle. True when BG >= 8.0 mmol, Delta and
    // SDelta >= 0.3 mmol, HP2 at or above the Rule A setting (5.0) but HpBudget not yet on, 06:00-22:00 and no BG under 4.0
    // in the last 60 min. Then the late-FastRise halving is skipped, and the plugin does not cut the delivery ratio
    // (HardStackDelOff). 8 Dec Live 14:35-14:45: BG 8+ rising, HP2 5-6, SMBs halved and the ratio cut to 0.07.
    var riseReliefActive: Boolean = false

    // Mcap (2026-10-26, per explicit request): set by the plugin each cycle. The normal (meal and correction) boluses of the
    // last 30 minutes, counted in the 30 min SMB cap below only -- smbSum30Min stays SMB only, because the late-FastRise trim
    // and other rules read it (including normal boluses in it was tried once and reverted for that reason). 0 when the
    // setting is off. Replayed over 5-26 Oct: 0.87 U a day held back, incl. 2.05 U after the 26 Oct, 1.95 U after the 12 Oct and 1.95 U after the 22 Oct meal boluses that were followed by a low, and none before a BG above 12 within 4 hours.
    var bolusSum30ForCap: Double = 0.0

    // Mcap (2026-10-26): the 30 min SMB cap in U (see mcapSmbCap30Min in the plugin; 2.1 when its setting is off) and a
    // note for the reason, set by the plugin each cycle
    var smbCap30ForCap: Double = 2.1
    var smbCap30Note: String = ""

    // Shower cap (2026-11-19, per explicit request): minutes since the Shower12 automation fired (its Shwr12 note), set by
    // the plugin each cycle; null when it has not fired since the app started. See SHOWER / TWILIGHT AM PROTECTION.
    var showerMinutesAgo: Int? = null

    // Morning UAM boost cap (2026-12-15, per explicit request): true when no steps were counted since 03:00 today, set by the
    // plugin each cycle from 03:00 to 11:00 (false otherwise). See morningBoostCapU.
    var noStepsSince3Am: Boolean = false

    // Very fast carbs (2026-12-17, per explicit request, same as v4): true when the calculator confirmed very fast carbs inside
    // the last FAST_CARBS_BLOCK_MINUTES. Set by the plugin each cycle. The UAM boost stays out while it holds; every other SMB
    // runs as usual. See CarbsType.VERY_FAST.
    var fastCarbsRecent: Boolean = false
    // True when smbCap30ForCap is the halved walking cap (for the steps arrow)
    var smbCap30Walking: Boolean = false
    // What walking multiplied that cap by (0.5, or 0.75 on a confirmed rise, 2026-11-24), for the steps arrow
    var smbCap30WalkingScale: Double = 0.5
    // StepBrakesOff (2026-11-25, set by OpenAPSAutoISFPlugin each cycle): HP over 7.0 and BG over 8.0 mmol, so the HIGH STEPS
    // SMB cut stands aside. The note goes into the reason text so the AIV and logs show when it held.
    var stepBrakesOff: Boolean = false
    var stepBrakesOffNote: String = ""

    // Steps arrow (2026-10-29, per explicit request): how much more insulin the loop would have asked for without steps, from
    // the step activity ratio and the dura boost halved while walking (1.0 = no step effect), and 0.5 when steps halved the
    // Tier 3 UAM boost scale (else 1.0). Set by the plugin each cycle. determine_basal adds the direct step cuts and writes
    // the total as "StepCut=0.12" after "Microbolusing"; the main graph draws it as a red arrow under the SMB.
    var stepInsulinMultiplier: Double = 1.0
    var tier3WalkingFactor: Double = 1.0

    // 2026-11-20, per explicit request: a Tier 3 UAM boost dose over TIER3_STEP_CUT_ABOVE_U is cut by the same walking levels as
    // delayed FPU and carb split parts (delayedDoseWalkingFactor), never below the ordinary SMB. Set by the plugin each cycle
    // from the loop's own steps.
    var tier3StepDoseFactor: Double = 1.0

    // Switch for the recent-low rebound guard ("LoReb": trims SMB after a recent low), from the setting
    // ApsAutoIsfLowReboundGuardEnabled (Settings + List 2 5.228; default OFF -- it was hard-coded off on
    // 2026-09-20 "for now" and became this toggle the same day). While off it never fires, so no LoReb note
    // and LastLoRebAppliedAt is no longer refreshed. StuckRisingSlowly no longer reads that stamp.
    private val recentLowReboundGuardEnabled: Boolean
        get() = preferences.get(BooleanKey.ApsAutoIsfLowReboundGuardEnabled)

    private val consoleError = mutableListOf<String>()

    /** HP1 read by the last [hp1OverrideDose] call, for the reason text. */
    private var lastHp1Mmol = 0.0

    /**
     * HP1 override (2026-11-15, per explicit request; Settings + List 2 5.254, default off). When the hypo guard would set a
     * zero temp, returns a small SMB instead if ALL hold: the switch is on, SMBs are allowed, BG >= 8.0 mmol and not falling
     * (short delta >= 0), the forecast is absurd (minGuardBG or minPredBG < 2.0 mmol), IOB < iobTH, HP1 (from this cycle,
     * at most 5 min old) >= 6.0 mmol, the last bolus is at least 1 min old, and the override's own SMBs of the last 2 h
     * leave room. The dose is at most HP1_OVERRIDE_DOSE_U, and at most HP1_OVERRIDE_2H_U in 2 h; each one is logged in
     * StringNonKey.ApsAutoIsfHp1OverrideLog when decided. Null = no override, the guard acts as before.
     *
     * Evidence (Live 27 Oct-15 Nov, 5,547 five-minute cycles): this rule fired in 55 cycles with no BG under 3.9 in the next 2 h;
     * the extra insulin those cycles had room for was 0.12 U at the least, 0.25 U at the 10th percentile (2026-11-15: minPredBG < 2.0, was < 0: 51 cycles, 0.33 U).
     */
    /** HP1 override tier used by the last [hp1OverrideDose] call, for the reason text: "8" or "10". */
    private var lastHp1Tier = "8"

    /** Forecast threshold (mmol) used by the last [hp1OverrideDose] call, for the reason text: "2.0", or "3.0" at BG 11+. */
    private var lastHp1AbsurdMmol = "2.0"

    private fun recentHp1Mmol(now: Long): Double? {
        val hpAt = preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)
        if (hpAt <= 0L || hpAt > now + 60_000L || now - hpAt > 5 * 60_000L) return null
        return preferences.get(LongKey.ApsAutoIsfLastCycleHp1MilliMmol) / 1000.0
    }

    /*
     * BG 10+ tier (2026-11-16, per explicit request): at BG >= 10.0 mmol with delta >= 0 as well as short delta >= 0,
     * IOB under half of iobTH and no recent low (LowBG state "50recent"), the override gives up to HP1_OVERRIDE_HI_DOSE_U
     * per SMB and HP1_OVERRIDE_HI_2H_U in 2 h. One shared 2 h log: below 10 only the 0.3 U limit applies, counting
     * everything already given. Why: on 16 Nov 19:41-19:53 the 0.3 U was used up at BG 8.4-9.3, so from 20:09 to 20:27 the
     * guard zero-temped at BG 11.2, SDelta 0.36, IOB 2.9 (iobTH 6.65). Both real falls the guard caught (31 Oct, 6 Nov)
     * began below 10, after SMB/temp bursts or a manual bolus, so this tier would not have fired at their start.
     */
    private fun hp1OverrideDose(
        bg: Double, minGuardBG: Double, minPredBG: Double, shortAvgDelta: Double, iob: Double, iobTH: Double, microBolusAllowed: Boolean,
        bolusIncrement: Double, now: Long, lastBolusTime: Long, delta: Double, recentLowActive: Boolean
    ): Double? {
        if (!preferences.get(BooleanKey.ApsAutoIsfHp1OverrideEnabled) || !microBolusAllowed) return null
        if (bg < 144.1 /* 8.0 mmol */ || shortAvgDelta < 0.0) return null
        // 2026-11-16, per explicit request: at BG >= 11.0 mmol a forecast under 3.0 (not 2.0) counts as absurd.
        val absurdBelow = if (bg >= 198.2 /* 11.0 mmol */) 54.0 /* 3.0 mmol */ else 36.0 /* 2.0 mmol */
        if (!(minGuardBG < absurdBelow || minPredBG < absurdBelow)) return null
        lastHp1AbsurdMmol = if (absurdBelow > 40.0) "3.0" else "2.0"
        if (iob >= iobTH) return null
        val hp1 = recentHp1Mmol(now) ?: return null
        if (hp1 < 6.0) return null
        if (now - lastBolusTime < 60_000L) return null
        val recent = preferences.get(StringNonKey.ApsAutoIsfHp1OverrideLog).split(';').mapNotNull { entry ->
            val parts = entry.split(':')
            val time = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            val units = parts.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
            if (now - time in 0L until 2 * 60 * 60_000L) time to units else null
        }
        val hiTier = bg >= 180.2 /* 10.0 mmol */ && delta >= 0.0 && iob < iobTH * 0.5 && !recentLowActive
        val room = (if (hiTier) HP1_OVERRIDE_HI_2H_U else HP1_OVERRIDE_2H_U) - recent.sumOf { it.second }
        val step = if (bolusIncrement > 0.0) bolusIncrement else 0.05
        val dose = Math.floor(min(if (hiTier) HP1_OVERRIDE_HI_DOSE_U else HP1_OVERRIDE_DOSE_U, room) / step + 1e-9) * step
        lastHp1Tier = if (hiTier) "10" else "8"
        if (dose < step - 1e-9) return null
        preferences.put(StringNonKey.ApsAutoIsfHp1OverrideLog, (recent + (now to dose)).joinToString(";") { "${it.first}:${it.second}" })
        lastHp1Mmol = hp1
        return dose
    }
    private val consoleLog = mutableListOf<String>()

    private fun Double.toFixed2(): String = DecimalFormat("0.00#").format(round(this, 2))

    fun round_basal(value: Double): Double = value

    // Rounds value to 'digits' decimal places
    // different for negative numbers fun round(value: Double, digits: Int): Double = BigDecimal(value).setScale(digits, RoundingMode.HALF_EVEN).toDouble()
    fun round(value: Double, digits: Int): Double {
        if (value.isNaN()) return Double.NaN
        val scale = 10.0.pow(digits.toDouble())
        return Math.round(value * scale) / scale
    }

    fun Double.withoutZeros(): String = DecimalFormat("0.##").format(this)
    fun round(value: Double): Int = value.roundToInt()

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
        String.format(Locale.US, "%.1f", profileUtil.fromMgdlToUnits(value)).replace("-0.0", "0.0")

    fun convert_bg2(value: Double): String =
        String.format(Locale.US, "%.2f", profileUtil.fromMgdlToUnits(value)).replace("-0.00", "0.00")

    private fun basalForDisplay(value: Double): String = String.format(Locale.US, "%.1f", value)

    fun convert_isf(value: Double): String =
        String.format("%.1f", profileUtil.fromMgdlToUnits(value))

    // Not yet called anywhere; ready for later conditions that need to branch on the active profile.
    private fun currentProfileName(): String = profileFunction.getProfileName()

    fun enable_smb(profile: OapsProfileAutoIsf, microBolusAllowed: Boolean, meal_data: MealData, target_bg: Double): Boolean {
        // disable SMB when a high temptarget is set
        if (!microBolusAllowed) {
            consoleError.add("SMB disabled (!microBolusAllowed)")
            return false
        } else if (!profile.allowSMB_with_high_temptarget && profile.temptargetSet && target_bg > 100) {
            consoleError.add("SMB disabled due to high temptarget of ${convert_bg(target_bg)}")
            return false
        }

        // enable SMB/UAM if always-on (unless previously disabled for high temptarget)
        if (profile.enableSMB_always) {
            consoleError.add("SMB enabled due to enableSMB_always")
            return true
        }

        // enable SMB/UAM (if enabled in preferences) while we have COB
        if (profile.enableSMB_with_COB && meal_data.mealCOB != 0.0) {
            consoleError.add("SMB enabled for COB of ${round(meal_data.mealCOB, 1)}")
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
        val maxSafeBasal = getMaxSafeBasal(profile)
        var rate = _rate
        if (rate < 0) rate = 0.0
        else if (rate > maxSafeBasal) rate = maxSafeBasal
        if (duraFlatCapActive && rate > profile.current_basal) {
            rT.reason.append("DuraCap: temp basal ${round(rate, 2)} limited to profile basal ${round(profile.current_basal, 2)}; ")
            rate = profile.current_basal
        }

        val suggestedRate = round_basal(rate)
        if (currenttemp.duration > (duration - 10) && currenttemp.duration <= 120 && suggestedRate <= currenttemp.rate * 1.2 && suggestedRate >= currenttemp.rate * 0.8 && duration > 0) {
            rT.reason.append(" ${currenttemp.duration}m left and ${basalForDisplay(currenttemp.rate)} ~ req ${basalForDisplay(suggestedRate)}U/hr: no temp required")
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
                reason(rT, "Setting neutral temp basal of ${basalForDisplay(profile.current_basal)}U/hr")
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

    fun isEven(value: Double): Boolean =

        if (value % 1 == 0.0) value.toInt() % 2 == 0          // whole number: check integer

        else (value * 10).roundToInt() % 2 == 0                // decimal: check first decimal digit

    // ============================================================================================
    // TIER 3 REFERENCE COMPARISON -- UKFboost branch only, testing/comparison, NEVER wired into real
    // dosing (its result is only ever appended to consoleError/rT.reason for side-by-side reading
    // against our own adapted Tier 3, never assigned to microBolus/rT.units on the real delivery path).
    // ============================================================================================
    // Faithful, minimally-adapted port of Tier 3 "UAM Boost" -- including the fast-carb-rebound
    // detection its own body depends on (fastCarbRebound/fastCarbScale) -- from the original
    // Boost-in-AAPS_3.4 reference project. Identical in both openAPSBoost/DetermineBasalBoost.kt and
    // openAPSBoostV3/DetermineBasalBoostV3.kt (line-for-line the same block, confirmed by direct
    // comparison), so this is the one true reference version, not one variant among several.
    //
    // Deliberately self-contained: recomputes uamBoost1/uamBoost2/delta_accl/lastCarbAge locally from
    // its own parameters rather than reading this class's own already-computed copies, so this function
    // has zero dependency on anything our adapted Tier 3 does elsewhere in this file -- a genuine
    // independent read of what the UNMODIFIED reference logic would decide this cycle.
    //
    // Two substitutions from the literal reference, both because they'd otherwise require touching
    // shared, cross-algorithm code on a branch meant to stay isolated:
    //  - rT.boostTier (a new RT field in the reference, not present on our shared core RT type) becomes
    //    a returned string instead of a field write.
    //  - iTimeActive (a var scoped to the reference's own broader function, used by a later,
    //    boost-specific tier this port doesn't include) is dropped entirely -- nothing in Tier 3's own
    //    body reads it back, it's pure write-only bookkeeping for tiers outside this port's scope.
    //
    // insulinReqPCT: the reference's own mutable working variable, distinct from insulinDivisor (see
    // determine_basal()'s own insulinDivisor for our adapted Tier 3's equivalent) -- defaults to the same
    // 100/Boost_InsulinReq formula, then Tier 3's own body may reassign it to insulinDivisor when
    // bg_acce clears its bar. Passed in already-initialized rather than recomputed here, since the
    // reference computes it once at function-top, upstream of where Tier 3 itself lives.
    //
    // bg_acce substituted for delta_accl throughout this function (both the fast-carb-rebound gate and
    // Tier 3's own insulinReqPCT switch), per explicit instruction -- same substitution already made in
    // our own adapted Tier 3's entry gate, same reasoning (delta_accl is a ratio, unstable near a small
    // SDelta denominator; bg_acce is a regression-fitted second derivative, not a ratio -- see that
    // gate's own doc comment). Two thresholds needed re-deriving in bg_acce's own units, since
    // delta_accl's percentage scale doesn't translate directly: reuses the SAME 0.30mmol/5.4-raw bar
    // already established for bg_acce elsewhere in this file for the weaker "> 1" bar, and 3x that
    // (0.90mmol/16.2-raw) for the stronger "> 25" fast-carb-rebound bar. NOT mathematically proportional
    // to delta_accl's own 25:1 ratio (that would be 25x, i.e. 7.5mmol/135-raw -- checked against real
    // acceBG data from this session and that figure would be 15-30x anything actually observed, making
    // the gate essentially unreachable) and NOT independently calibrated against real bg_acce data the
    // way the base 0.30mmol figure was either -- 3x is a plain judgment call, picked as "meaningfully
    // stronger than the base bar" with nothing more rigorous behind it. Revisit once this branch has
    // logged a few real fast-carb-rebound episodes to check against.
    private fun tier3BoostReferenceComparison(
        rT: RT,
        glucose_status: GlucoseStatus,
        iob_data: IobTotal,
        meal_data: MealData,
        boostActive: Boolean,
        boost_scale: Double,
        boostMaxIOB: Double,
        boost_max: Double,
        eventualBG: Double,
        target_bg: Double,
        bg: Double,
        insulinReq: Double,
        basal: Double,
        insulinDivisor: Double,
        insulinReqPCTInitial: Double,
        recentLowBG: Double,
        bg_acce: Double,
        systemTime: Long,
        roundSMBTo: Double
    ): String {
        val uamBoost1 = if (abs(glucose_status.shortAvgDelta) > 0.001) glucose_status.delta / glucose_status.shortAvgDelta else 0.0
        val uamBoost2 = if (abs(glucose_status.longAvgDelta) > 0.001) abs(glucose_status.delta / glucose_status.longAvgDelta) else 0.0
        val lastCarbAge = round((systemTime - meal_data.lastCarbTime) / 60000.0)
        val COB = meal_data.mealCOB

        // ----- Fast-carb rebound detection (verbatim from the reference, bg_acce substituted for delta_accl) -----
        val lowTriggered = recentLowBG < 100.0
        val reversalScore = if (glucose_status.longAvgDelta < 0 && glucose_status.delta > 0)
            glucose_status.delta * abs(glucose_status.longAvgDelta) else 0.0
        val reversalTriggered = reversalScore > 30.0
        val fastCarbConditions = (lowTriggered || reversalTriggered) && COB == 0.0 && bg_acce > 0.90 * 18
        var fastCarbScale = 1.0
        val fastCarbRebound: Boolean
        if (fastCarbConditions && bg < 170.0) {
            if (glucose_status.delta > 15 && bg > target_bg + 20) {
                fastCarbScale = 1.0
                fastCarbRebound = false
                consoleError.add("[Tier3Ref] Fast-carb conditions met but velocity override: delta ${round(glucose_status.delta, 1)} > 15, BG $bg > target+20 -- treating as genuine spike")
            } else {
                fastCarbScale = if (bg < 120.0) 0.3 else 0.3 + 0.7 * (bg - 120.0) / 50.0
                fastCarbRebound = true
            }
        } else {
            fastCarbRebound = false
        }
        if (fastCarbRebound) {
            val trigger = when {
                lowTriggered && reversalTriggered -> "low ${round(recentLowBG, 0)} rev ${round(reversalScore, 0)}"
                lowTriggered -> "low ${round(recentLowBG, 0)}"
                else -> "rev ${round(reversalScore, 0)}"
            }
            consoleError.add("[Tier3Ref] Fast-carb rebound ($trigger, bg_acce ${round(bg_acce, 1)}): BG=$bg -- scale ${round(fastCarbScale * 100, 0)}%")
        }

        var insulinReqPCT = insulinReqPCTInitial
        var boostInsulinReq = basal

        // ----- Tier 3: UAM Boost (verbatim from the reference) -----
        return if (glucose_status.delta >= 5 && glucose_status.shortAvgDelta >= 3 && uamBoost1 > 1.2 && uamBoost2 > 2 && boostActive
            && iob_data.iob < boostMaxIOB && boost_scale < 3 && eventualBG > target_bg && bg > 80 && insulinReq > 0
        ) {
            consoleError.add("[Tier3Ref] >>> TIER 3: UAM Boost <<<")
            consoleError.add("[Tier3Ref] Insulin required pre-boost is $insulinReq")
            boostInsulinReq = min(boost_scale * boostInsulinReq, boost_max)
            if (boostInsulinReq > boostMaxIOB - iob_data.iob) {
                boostInsulinReq = boostMaxIOB - iob_data.iob
            }
            if (bg_acce > 0.30 * 18) {
                insulinReqPCT = insulinDivisor
            }
            var microBolus: Double
            if (boostInsulinReq < (insulinReq / insulinReqPCT)) {
                microBolus = Math.floor(min(insulinReq / insulinReqPCT, boost_max) * roundSMBTo) / roundSMBTo
            } else {
                microBolus = Math.floor(min(boostInsulinReq, boost_max) * roundSMBTo) / roundSMBTo
            }
            if (fastCarbRebound) {
                val preFcSmb = microBolus
                microBolus = Math.floor(microBolus * fastCarbScale * roundSMBTo) / roundSMBTo
                consoleError.add("[Tier3Ref] Fast-carb scale applied: $preFcSmb -> $microBolus (${round(fastCarbScale * 100, 0)}%)")
            }
            consoleError.add("[Tier3Ref] UAM Boost enacted; SMB equals $microBolus (unadjusted boostInsulinReq $boostInsulinReq); Original insulin requirement was $insulinReq")
            rT.reason.append("[Tier3Ref] UAM Boost would enact; SMB equals $microBolus; ")
            "UAM_BOOST(SMB=$microBolus)"
        } else {
            "NONE"
        }
    }

    fun
        determine_basal(
        glucose_status: GlucoseStatus, currenttemp: CurrentTemp, iob_data_array: Array<IobTotal>, profile: OapsProfileAutoIsf, autosens_data: AutosensResult, meal_data: MealData,
        microBolusAllowed: Boolean, currentTime: Long, flatBGsDetected: Boolean, autoIsfMode: Boolean, loop_wanted_smb: String, profile_percentage: Int, smb_ratio: Double,
        smb_max_range_extension: Double, iob_threshold_percent: Int, activity_consoleLog: String, auto_isf_consoleError: MutableList<String>, auto_isf_consoleLog: MutableList<String>,
        bg_acce: Double,
        steps180M: Int,
        steps15M: Int,
        steps5M: Int,
        // Added 2026-09-17: true when steps180M/15M/5M (and profile.recent_steps_30/60_minutes) came
        // from Virtual's live-steps-on-Virtual mirror, not a real local sensor. Suppresses the
        // Steps5M/15M/30M/60M/180M reason.append lines below only -- the actual dosing math (the
        // microBolus scaling gates further down) still reads the same Steps5M/etc. local vals
        // unconditionally, so this changes NOTHING about what gets dosed. Purpose is purely to stop
        // Virtual's own APSResult row from carrying a Steps60M-style token at all: any DB-based
        // "nearest APSResult with a steps token" lookup (AutoIsfHistoryExporter.stepsFromReason(),
        // or a future live-dosing fallback) can otherwise match Virtual's own row -- which may itself
        // be a stale/broken mirrored read -- and confidently return the wrong number instead of
        // correctly finding nothing and falling through. Default false preserves callers/tests.
        suppressStepsReasonText: Boolean = false,
        smbInt5Sec: Double = 9999.0,  // avg secs between SMBs over last 5 min; <=70 = rapid stacking. Default 9999 = no stacking
        // BolusGiven bg1/2/3 / BMild / Tier 3 UAM Boost within 30 min, or COB>=9 -> skip fast-rise caps.
        // Tier 3 folded in 2026-09-13 (via the caller's own uamBoostRecent, same value passed below) --
        // per explicit request, exactly parallel to BMild's own existing treatment, not a separate or
        // weaker exemption. Still gated by the SAME holdFastRiseAfterUamBst no-COB/high-IOB carve-out
        // below regardless of which OR-branch made this true, so the 6 Sep 12:16-12:30 BMild|UamBst
        // hypo (IOB 1.91-2.49U, COB 0, BG crashed 8.9->4.1) this file's own history already guards
        // against stays guarded against either way.
        smbBoostRecent: Boolean = false,
        // True when UamBst marked within the last 20 min. The firing cycle itself still sees false
        // (markRun is after determine_basal), so the first boosted SMB is unchanged. Default false
        // preserves callers/tests. Also now one of smbBoostRecent's own OR-branches (see caller) --
        // this param's OWN uses below (holdFastRiseAfterUamBst, postUamBstLate) are unchanged.
        // 2026-09-21: the same flag also skips the Tier 3 candidate block after a fire, so T3 cannot
        // re-arm every BMild/bg3 5-min tick. BMild/bg3 themselves are not throttled by this.
        uamBoostRecent: Boolean = false,
        // Added 2026-09-13, per explicit request: whole minutes since UamBst last marked (1-min loop
        // cadence, so this doubles as a cycle count). Int.MAX_VALUE default preserves callers/tests that
        // don't pass it (reads as "ages ago", i.e. no taper). Used ONLY inside holdFastRiseAfterUamBst's
        // own branch below to turn that hard hold into a graduated taper instead of a binary switch --
        // does not change anything about WHEN the hold engages (still uamBoostRecent && iobHighNoCob,
        // the same no-COB/high-IOB carve-out from the real 6 Sep 12:16-12:30 BMild|UamBst hypo).
        uamBstMinutesAgo: Int = Int.MAX_VALUE,
        // NightFrSkip: same FastRise restore as smbBoostRecent, but only 1–2 loop cycles (00:30-04:00).
        // The 0.6U/10min cap below still binds -- this must NOT be wired into smbBoostRecent's 30-min
        // window. Default false = unchanged callers/tests.
        nightFrSkipActive: Boolean = false,
        // Raw/AAPS-processed 1-min and raw 5-min deltas (mg/dL, already per-5-min-rate normalised), used
        // as extra AND confirmations on the fast-rise capping blocks' own Delta gate (entry point only —
        // not the nested severity tiers). Default 9999.0 = "no data supplied" -> the AND-term is trivially
        // satisfied, so a caller that doesn't pass these (tests, replay) sees unchanged behaviour, and a
        // momentary sensor gap can't itself block a cap the original Delta/SDelta logic would have applied.
        rawDelta5Mgdl: Double = 9999.0,
        // Always-unsmoothed companion used only by checks whose purpose is to see a turn before UKF.
        // All other SMB confirmations use rawDelta5Mgdl, selected by the LibreUKF toggle upstream.
        immediateRawDelta5Mgdl: Double = 9999.0,
        rawDelta1Mgdl: Double = 9999.0,
        aapsDelta1Mgdl: Double = 9999.0,
        // Raw 15-min delta (mg/dL, normalised to a per-5-min rate to match rawDelta5Mgdl's scale — same
        // /3 convention AutoIsfHistoryExporter's rΔ15 table column uses). Default 9999.0 = "no data" —
        // only consumed by the early-AM raw-rise guard below, whose own check treats this sentinel as
        // "skip the rΔ15 corroboration, fall back to rΔ5 alone" rather than "fail the whole condition".
        rawDelta15Mgdl: Double = 9999.0,
        // True when the LowBG automation state is "50recent" -- i.e. a low happened recently and hasn't
        // been cleared yet. Read from the SAME state BolusWizard already uses to halve carb insulin, so
        // both dosing paths now respond to one shared, already-maintained signal rather than each having
        // its own notion of "recent low". Default false = unchanged behaviour for callers that don't
        // pass it (tests, replay), consistent with the other optional params above.
        recentLowActive: Boolean = false,
        // Total units of SMB delivered in the last 10 min (see smbSum10Min() in OpenAPSAutoISFPlugin.kt).
        // Default 0.0 = "no data supplied" -> the cumulative cap below is trivially satisfied and
        // behaviour is unchanged for callers that don't pass it (tests, replay), same convention as the
        // other optional params above.
        smbSum10Min: Double = 0.0,
        // Total units of SMB delivered in the last 30 min. Used by the late FastRise taper and the
        // final 30-min cumulative cap below. Default 0.0 preserves existing callers/tests.
        smbSum30Min: Double = 0.0,
        // True for a fixed 10-min window once smbSum10Min() has exceeded 1.0U while glucose was under
        // 7.5mmol -- see Sub75HeavyDelivery in OpenAPSAutoISFPlugin.kt. A hard cooldown, not another
        // rolling-window amount cap: added 2026-08-14 after two real hypos (4.4mmol, sustained 4.5mmol)
        // where ordinary-ratio SMB kept flowing on a still-high acce-ISF term for 10+ minutes despite
        // substantial insulin already delivered -- the existing smbSum10Min/30Min caps below eventually
        // stopped both, but only after enough had already gone in to overshoot the eventual (modest)
        // peak BG's real need. A rolling amount cap alone doesn't fix that: as soon as the oldest minute
        // ages out of its own window, headroom reopens even though nothing has actually caught up with
        // the insulin already in flight. This forces a genuine pause instead, giving already-delivered
        // insulin time to actually show up in BG before more goes in. Default false preserves existing
        // callers/tests, same convention as the other optional params above.
        sub75HeavyDeliveryCooldown: Boolean = false,
        // Compensates the FAST RISE HANDLING cascade's calibrated-delta gates (Delta/SDelta, mmol) for
        // live Libre-calibration slope drift away from 0.75 -- the real fslCal_Slope value confirmed on
        // the actual device on 12 Jul 2026, the era the cascade's mmol thresholds were tuned against.
        // Since BG_calibrated = raw * FslCalSlope + FslCalOffset, a constant offset cancels in any delta,
        // so Delta_calibrated == FslCalSlope * Delta_raw: the SAME real rate of rise reads smaller once
        // FslCalSlope drops (confirmed 0.75 -> 0.72 baseline by 22 Aug 2026, and as low as orig-0.07 during
        // OldSensorAdj's Day-0/Day-1 tiers -- 0.65 at a 0.72 baseline), silently under-powering these gates
        // versus how they were tuned. Pass (0.75 / currentFslCalSlope) here; dividing Delta/SDelta by it
        // below restores the reading to what it would have been at the tuned slope, before comparing
        // against the tuned thresholds. Deliberately scoped to ONLY this cascade via a local shadowed
        // Delta/SDelta/LDelta (see just below, right before the cascade begins) -- the real, unshadowed
        // Delta/SDelta/LDelta are left untouched everywhere else in this file (ISF weights, TT handling,
        // etc.), which were never part of what was actually re-assessed here and would ripple unrelated
        // behaviour changes if compensated too. Default 1.0 (no
        // compensation) preserves existing callers/tests; the real call site should pass 1.0 outright on
        // a true Virtual pump (no real Libre calibration in play at all, so 0.75 isn't a meaningful
        // reference there), and the live ratio otherwise -- including on Client, which mirrors a real
        // device's already-calibrated data.
        fastRiseSlopeCompensationRatio: Double = 1.0,
        // Three additions to Tier 3 UAM Boost's own entry gate, 2026-08-23 -- borrowed from BMild/Bg3's
        // own stacking-type criteria (OpenAPSAutoISFPlugin.kt), which Tier 3 never had despite living
        // right alongside them conceptually. All three default to values that leave existing
        // callers/tests unaffected (Int.MAX_VALUE = "no recent manual bolus/carb seen", 0.0 = "no IOB
        // change data supplied").
        //
        // lastBolusMinutes/lastCarbMinutes: minutes since the last positive MANUAL bolus/carb entry
        // (mirrors BMild's own minutesSinceLastPositiveNormalBolus()/minutesSinceLastCarbs() exactly,
        // excluding 0 U Dash failure records and SMBs -- a meal-timing quiet window, not an
        // SMB-stacking check on its own).
        lastBolusMinutes: Int = Int.MAX_VALUE,
        lastCarbMinutes: Int = Int.MAX_VALUE,
        // iobChange5Min: IOB delta over the last 5 minutes (mirrors BMild's own totalIobAt(now) -
        // totalIobAt(now-5min) exactly). Feeds the same sub-7.5mmol delivery-rate ceiling BMild already
        // uses -- blocks Tier 3 from re-arming when recent delivery is already running hot relative to a
        // still-modest BG, the exact pattern behind the two real hypos that guard was originally added
        // for on BMild's side.
        iobChange5Min: Double = 0.0,
        // Minimum BG over 60 minutes, used by Tier 3 rebound checks.
        // Default 999.0 preserves legacy callers without history.
        recentLowBG: Double = 999.0,
        // Retained in replay records for compatibility; LoReb no longer uses a minimum-BG test.
        recentLowBG30: Double? = null,
        // Exact persisted timestamp of the newest AlarmHypo1/AlarmHypo2 firing. LoReb compares its
        // age with its selected 30/60-minute window instead of reading AlarmRecent (whose lifecycle is
        // tied to LowBG recovery) or treating any low stored BGL as an alarm.
        lastAlarmHypoAt: Long = 0L,
        // Added 2026-08-24: one of two Tier 3 UAM Boost entry triggers, replacing its own former
        // delta/ratio/throttle/quiet-window gate entirely (see that gate's own doc comment for why).
        // Pass the live result of OpenAPSAutoISFPlugin's bmildBasicCriteriaMet() -- the exact same
        // condition that decides whether BolusGivenMild itself fires this cycle, snapshotted once per
        // invoke() (no markRun()/side effects in the query itself). Default false = "no Bmild signal
        // supplied" (tests, replay), same convention as lastBolusMinutes/lastCarbMinutes above.
        bmildBasicCriteriaMet: Boolean = false,
        // Added 2026-09-01: BolusGiven bg3's own rise-confirmation gate as a second Tier 3 trigger,
        // alongside BMild. Pass OpenAPSAutoISFPlugin's bg3BasicCriteriaMet() snapshot -- same inner
        // rise criteria as BolusGiven's bg3 branch, but deliberately WITHOUT that automation's
        // activeTtMgdl()==null outer guard: BolusGiven itself starts a 2-min TT when it fires, and a
        // TT may already be active from something else, neither of which should block the dosing
        // boost. When this is the trigger (and BMild is not), Tier 3 uses the independent candidate
        // (no preBoostMicroBolus * boost_scale multiply) -- BMild's original compounded multiply is
        // restored only for the BMild-only path. Default false = "no bg3 signal supplied".
        bg3BasicCriteriaMet: Boolean = false,
        // Added 2026-09-02, extended 2026-09-13: same new-pod+BG>9.0 / recent-Usual2forTH bypass the
        // plugin applies to BMild/bg3/High6PP's day windows (see daytimeGateBypassOk()'s own doc
        // comment there for the 2026-09-13 rationale). When true, skip the 09:00-21:00 Tier 3 factor
        // gate so a post-change high, or a rise Usual2forTH already confirmed, can still boost at any
        // hour. Default false for tests/replay that don't pass it.
        daytimeGateBypassOk: Boolean = false,
        // Added 2026-08-24: autoIsfValues.acceIsf from the PREVIOUS cycle (OpenAPSAutoISFPlugin.kt
        // computes it after this function returns, using this same cycle's data -- see that call site's
        // own comment for why a one-cycle-stale value is an acceptable tradeoff here). No longer used
        // inside this function (fed the now-removed T3AcceISF observation block) -- left in the
        // signature since the replay/digital-twin trace schema still round-trips it by name. Default
        // 1.0 = neutral/no-adaptation, same convention as the other optional params.
        acceIsfValue: Double = 1.0,
        // Fast rise (delta and short delta above 0.2 mmol/L, long delta above 0.1 mmol/L,
        // and glucose above 9.5 or a recent bolus or carb entry). Opens tier 3 at night and
        // skips the cuts that would shrink that boost. Default false keeps older callers unchanged.
        riseHold: Boolean = false,
    ): RT {
        // Reset at function entry so an early-return/non-SMB cycle can never reuse the previous result.
        uamBoostFiredThisCycle = false
        var uamBoostEnhancedCandidateThisCycle = false
        // A2: this cycle's boost is the first UAM boost of a rise (see FIRST_RISE_BOOST_SHARE)
        var t3FirstRiseThisCycle = false
        val firstRiseBoost = firstRiseBoostAllowed(uamBstMinutesAgo)
        var uamBoostFinalIobAllowanceThisCycle: Double? = null
        tier3FastCarbReboundObservedThisCycle = false
        recentLowReboundGuardFiredThisCycle = false
        consoleError.clear()
        consoleError.add(activity_consoleLog)
        consoleLog.clear()
        var rT = RT(
            algorithm = APSResult.Algorithm.AUTO_ISF,
            runningAutoIsf = true,
            timestamp = currentTime,
            consoleLog = consoleLog,
            consoleError = consoleError
        )

        val deliverAt = currentTime
        val profile_current_basal = round_basal(profile.current_basal)
        var basal = profile_current_basal
        val systemTime = currentTime
        val bgTime = glucose_status.date
        val minAgo = round((systemTime - bgTime) / 60.0 / 1000.0, 1)
        val bg = glucose_status.glucose
        val noise = glucose_status.noise
        if (bg <= 10 || bg == 38.0 || noise >= 3) {
            rT.reason.append("CGM is calibrating, in ??? state, or noise is high")
        }
        if (minAgo > 12 || minAgo < -5) {
            rT.reason.append("If current system time $systemTime is correct, then BG data is too old. The last BG data was read ${minAgo}m ago at $bgTime")
        } else if (bg > 60 && flatBGsDetected) {
            rT.reason.append("Error: CGM data is unchanged for the past ~45m")
        }
        if (bg <= 10 || bg == 38.0 || noise >= 3 || minAgo > 12 || minAgo < -5 || (bg > 60 && flatBGsDetected)) {
            if (currenttemp.rate > basal) {
                rT.reason.append(". Replacing high temp basal of ${basalForDisplay(currenttemp.rate)} with neutral temp of ${basalForDisplay(basal)}")
                rT.deliverAt = deliverAt
                rT.duration = 30
                rT.rate = basal
                return rT
            } else if (currenttemp.rate == 0.0 && currenttemp.duration > 30) {
                rT.reason.append(". Shortening " + currenttemp.duration + "m long zero temp to 30m. ")
                rT.deliverAt = deliverAt
                rT.duration = 30
                rT.rate = 0.0
                return rT
            } else {
                rT.reason.append(". Temp ${basalForDisplay(currenttemp.rate)} <= current basal ${basalForDisplay(basal)}U/hr; doing nothing. ")
                return rT
            }
        }

        var max_iob = profile.max_iob
        val iobThUser = profile.iob_threshold_percent
        if (iobThUser == 95) {
            max_iob = max_iob * 1.2
        } else if (iobThUser == 96) {
            max_iob = max_iob * 1.5
        } else if (iobThUser == 97) {
            max_iob = max_iob * 2.0
        }

        var target_bg = (profile.min_bg + profile.max_bg) / 2
        var min_bg = profile.min_bg
        var max_bg = profile.max_bg
        val target_bgOrigmm: Double = convert_bg(target_bg).toDouble()
        val activityRatio = preferences.get(DoubleKey.ActivityMonitorRatio)
        val stepActivityDetected = preferences.get(BooleanKey.ActivityMonitorStepsActive)
        val stepInactivityDetected = preferences.get(BooleanKey.ActivityMonitorStepsInactive)
        var sensitivityRatio = 1.0
        val normalTarget = 100
        val exerciseModeActive = (profile.exercise_mode || profile.high_temptarget_raises_sensitivity) && profile.temptargetSet && target_bg > normalTarget
        val resistanceModeActive = profile.low_temptarget_lowers_sensitivity && profile.temptargetSet && target_bg < normalTarget
        val mgdlHalfBasalTarget = profile.half_basal_exercise_target * if (profile.out_units == "mmol/L") GlucoseUnit.MMOLL_TO_MGDL else 1.0
        if (exerciseModeActive || resistanceModeActive || stepActivityDetected || stepInactivityDetected) {
            if (exerciseModeActive || resistanceModeActive) {
                val resistanceMax = min(1.5, profile.autosens_max)
                val c = (mgdlHalfBasalTarget - normalTarget).toDouble()
                if (c * (c + target_bg - normalTarget) <= 0.0) {
                    sensitivityRatio = resistanceMax
                } else {
                    sensitivityRatio = c / (c + target_bg - normalTarget)
                    sensitivityRatio = min(sensitivityRatio, resistanceMax)
                    sensitivityRatio = round(sensitivityRatio, 2)
                }
                consoleError.add("Sensitivity ratio set to ${round(sensitivityRatio, 2)} based on temp target of ${convert_bg(target_bg)}; ")
            } else if (stepActivityDetected) {
                sensitivityRatio = activityRatio
            } else if (stepInactivityDetected) {
                sensitivityRatio = activityRatio
            }
        } else {
            consoleError.add("Sensitivity ratio unchanged: 1.0")
            sensitivityRatio = autosens_data.ratio
            consoleError.add("Autosens ratio: ${round(sensitivityRatio, 2)}; ")
        }
        var iobTH_reduction_ratio = 1.0
        if (iob_threshold_percent != 100) {
            iobTH_reduction_ratio = profile_percentage / 100.0 * sensitivityRatio
        }
        basal = profile.current_basal * sensitivityRatio
        basal = round_basal(basal)
        if (basal != profile_current_basal)
            consoleError.add("adjusting basal from ${basalForDisplay(profile_current_basal)} to ${basalForDisplay(basal)};")
        else
            consoleError.add("Basal unchanged: ${basalForDisplay(basal)};")

        if (profile.temptargetSet) {
            // temp target set, not adjusting with autosens
        } else {
            if (profile.sensitivity_raises_target && autosens_data.ratio < 1 || profile.resistance_lowers_target && autosens_data.ratio > 1) {
                min_bg = round((min_bg - 60) / autosens_data.ratio, 0) + 60
                max_bg = round((max_bg - 60) / autosens_data.ratio, 0) + 60
                var new_target_bg = round((target_bg - 60) / autosens_data.ratio, 0) + 60
                new_target_bg = max(80.0, new_target_bg)
                if (target_bg == new_target_bg)
                    consoleError.add("target_bg unchanged: ${convert_bg(new_target_bg)}; ")
                else
                    consoleError.add("target_bg from ${convert_bg(target_bg)} to ${convert_bg(new_target_bg)}; ")
                target_bg = new_target_bg
            }
        }

        val iobArray = iob_data_array
        val iob_data = iobArray[0]

        val tick: String
        tick = if (glucose_status.delta > -0.5) {
            "+" + round(glucose_status.delta)
        } else {
            round(glucose_status.delta).toString()
        }
        val minDelta = min(glucose_status.delta, glucose_status.shortAvgDelta)
        val minAvgDelta = min(glucose_status.shortAvgDelta, glucose_status.longAvgDelta)
        val maxDelta = max(glucose_status.delta, max(glucose_status.shortAvgDelta, glucose_status.longAvgDelta))

        val profile_sens = round(profile.sens, 1)
        val adjusted_sens = round(profile.sens / sensitivityRatio, 1)
        if (adjusted_sens != profile_sens) {
            consoleError.add("ISF from ${convert_isf(profile_sens)} to ${convert_isf(adjusted_sens)}")
        } else {
            consoleError.add("ISF unchanged: ${convert_isf(adjusted_sens)}")
        }
        val sens =
            if (autoIsfMode) {
                profile.variable_sens
            } else {
                adjusted_sens
            }
        // 2026-11-15, per explicit request: the BG forecast and the hypo guard use the AutoISF ISF capped at
        // PRED_SENS_CAP x the profile ISF. On 15 Nov evening a curving-down BG fit pushed the AutoISF ISF to 21.7 mmol/U
        // (profile 4.0), the forecast crashed (minPredBG -16) and minGuardBG < threshold blocked SMBs while BG sat at 9-10.
        // Dosing (insulinReq and the worst-case checks) still uses sens.
        val predSens = if (autoIsfMode) cappedPredSens(sens, profile.sens) else sens
        val predSensCapped = predSens < sens
        if (predSensCapped) consoleError.add("predSens ${convert_isf(predSens)} (AutoISF ISF ${convert_isf(sens)} capped at ${PRED_SENS_CAP}x profile)")
        consoleError.add("CR: ${round(profile.carb_ratio, 2)}")

        if (autoIsfMode) {
            consoleError.add("----------------------------------")
            consoleError.add("start AutoISF ${profile.autoISF_version} __ ${config.VERSION_NAME.takeLast(13)} ($commitShort)")
            consoleError.add("----------------------------------")
            consoleError.add("Sensitivity: ${autosens_data.sensResult}")
            consoleError.addAll(auto_isf_consoleLog)
            consoleError.addAll(auto_isf_consoleError)
        }
        var TDDfactor = preferences.get(DoubleKey.ApsAutoIsfTddFactorFallback)
        if (preferences.get(BooleanKey.ApsAutoIsfTddFactor)) {
            TDDfactor = min(1.2, max(0.80, tddRatio))
            consoleError.add("TDDfactor ${round(TDDfactor, 2)} from tddRatio ${round(tddRatio, 2)} (tdd7D ${round(tdd7D, 1)}U)")
            rT.reason.append("TDDfactor ${round(TDDfactor, 2)} from tddRatio ${round(tddRatio, 2)} (tdd7D ${round(tdd7D, 1)}U)")
        }
        TDDfactor = round(TDDfactor, 2)
        val iobTHtolerance = 130.0
        val iobTHvirtual = iob_threshold_percent * iobTHtolerance / 10000.0 * profile.max_iob * iobTH_reduction_ratio
        var enableSMB = false
        if (microBolusAllowed && loop_wanted_smb != "AAPS") {
            if (loop_wanted_smb == "enforced" || loop_wanted_smb == "fullLoop") {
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

        val bgi = round((-iob_data.activity * predSens * 5), 2)
        var deviation = round(30 / 5 * (minDelta - bgi))
        if (deviation < 0) {
            deviation = round((30 / 5) * (minAvgDelta - bgi))
            if (deviation < 0) {
                deviation = round((30 / 5) * (glucose_status.longAvgDelta - bgi))
            }
        }
        lastDeviationMgdl = deviation.toDouble()

        val naive_eventualBG =
            if (autoIsfMode)
                round(bg - (iob_data.iob * predSens), 0)
            else {
                if (iob_data.iob > 0) round(bg - (iob_data.iob * sens), 0)
                else round(bg - (iob_data.iob * min(sens, profile.sens)), 0)
            }
        var eventualBG = naive_eventualBG + deviation

        if (bg > max_bg && profile.adv_target_adjustments && !profile.temptargetSet) {
            val adjustedMinBG = round(max(80.0, min_bg - (bg - min_bg) / 3.0), 0)
            val adjustedTargetBG = round(max(80.0, target_bg - (bg - target_bg) / 3.0), 0)
            val adjustedMaxBG = round(max(80.0, max_bg - (bg - max_bg) / 3.0), 0)
            if (eventualBG > adjustedMinBG && naive_eventualBG > adjustedMinBG && min_bg > adjustedMinBG) {
                consoleError.add("Adjusting targets for high BG: min_bg from ${convert_bg(min_bg)} to ${convert_bg(adjustedMinBG)}; ")
                min_bg = adjustedMinBG
            } else {
                consoleError.add("min_bg unchanged: ${convert_bg(min_bg)}; ")
            }
            if (eventualBG > adjustedTargetBG && naive_eventualBG > adjustedTargetBG && target_bg > adjustedTargetBG) {
                consoleError.add("target_bg from ${convert_bg(target_bg)} to ${convert_bg(adjustedTargetBG)}; ")
                target_bg = adjustedTargetBG
            } else {
                consoleError.add("target_bg unchanged: ${convert_bg(target_bg)}; ")
            }
            if (eventualBG > adjustedMaxBG && naive_eventualBG > adjustedMaxBG && max_bg > adjustedMaxBG) {
                consoleError.add("max_bg from ${convert_bg(max_bg)} to ${convert_bg(adjustedMaxBG)}")
                max_bg = adjustedMaxBG
            } else {
                consoleError.add("max_bg unchanged: ${convert_bg(max_bg)}")
            }
        }

        val expectedDelta = calculate_expected_delta(target_bg, eventualBG, bgi)
        val threshold = min_bg - 0.5 * (min_bg - 40)

        rT = RT(
            algorithm = APSResult.Algorithm.AUTO_ISF,
            runningAutoIsf = true,
            timestamp = currentTime,
            bg = bg,
            tick = tick,
            eventualBG = eventualBG,
            targetBG = target_bg,
            insulinReq = 0.0,
            deliverAt = deliverAt,
            sensitivityRatio = sensitivityRatio,
            consoleLog = consoleLog,
            consoleError = consoleError,
            variable_sens = profile.variable_sens
        )
        if (predSensCapped) rT.reason.append("predSens: ${convert_isf(predSens)} (AutoISF ISF ${convert_isf(sens)} capped) ;")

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

        val enableUAM = profile.enableUAM

        var ci: Double = round((minDelta - bgi), 1)
        var cid: Double = 0.0
        val uci = round((minDelta - bgi), 1)

        val csf = sens / profile.carb_ratio
        consoleError.add("profile.sens: ${convert_isf(profile.sens)}, sens: ${convert_isf(sens)}, CSF: ${round(csf, 2)}")

        val maxCarbAbsorptionRate = 30
        val maxCI = round(maxCarbAbsorptionRate * csf * 5 / 60, 1)
        if (ci > maxCI) {
            consoleError.add("Limiting carb impact from $ci to $maxCI mg/dL/5m ( $maxCarbAbsorptionRate g/h )")
            ci = maxCI
        }
        var remainingCATimeMin = 3.0
        remainingCATimeMin = remainingCATimeMin / sensitivityRatio
        val assumedCarbAbsorptionRate = 20
        var remainingCATime = remainingCATimeMin
        if (meal_data.carbs != 0.0) {
            remainingCATimeMin = Math.max(remainingCATimeMin, meal_data.mealCOB / assumedCarbAbsorptionRate)
            val lastCarbAge = round((systemTime - meal_data.lastCarbTime) / 60000.0)
            val fractionCOBAbsorbed = (meal_data.carbs - meal_data.mealCOB) / meal_data.carbs
            remainingCATime = remainingCATimeMin + 1.5 * lastCarbAge / 60
            remainingCATime = round(remainingCATime, 1)
            consoleError.add("Last carbs " + lastCarbAge + "minutes ago; remainingCATime:" + remainingCATime + "hours;" + round(fractionCOBAbsorbed * 100) + "% carbs absorbed")
        }

        val totalCI = Math.max(0.0, ci / 5 * 60 * remainingCATime / 2)
        val totalCA = totalCI / csf
        val remainingCarbsCap: Int
        remainingCarbsCap = min(90, profile.remainingCarbsCap)
        var remainingCarbs = max(0.0, meal_data.mealCOB - totalCA)
        remainingCarbs = Math.min(remainingCarbsCap.toDouble(), remainingCarbs)
        val remainingCIpeak = remainingCarbs * csf * 5 / 60 / (remainingCATime / 2)

        val slopeFromMaxDeviation = round(meal_data.slopeFromMaxDeviation, 2)
        val slopeFromMinDeviation = round(meal_data.slopeFromMinDeviation, 2)
        val slopeFromDeviations = Math.min(slopeFromMaxDeviation, -slopeFromMinDeviation / 3)

        val aci = 10
        if (ci == 0.0) {
            cid = 0.0
        } else {
            cid = min(remainingCATime * 60 / 5 / 2, Math.max(0.0, meal_data.mealCOB * csf / ci))
        }
        val acid = max(0.0, meal_data.mealCOB * csf / aci)
        consoleError.add(element = "Carb Impact: ${ci} mg/dL per 5m; CI Duration: ${round(cid * 5 / 60 * 2, 1)} hours; remaining CI (~2h peak): ${round(remainingCIpeak, 1)} mg/dL per 5m")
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
        val lastIOBpredBG: Double
        var lastCOBpredBG: Double? = null
        var lastUAMpredBG: Double? = null
        var UAMduration = 0.0
        var remainingCItotal = 0.0
        val remainingCIs = mutableListOf<Int>()
        val predCIs = mutableListOf<Int>()
        var UAMpredBG: Double? = null
        var COBpredBG: Double? = null
        var aCOBpredBG: Double?
        iobArray.forEach { iobTick ->
            val predBGI: Double = round((-iobTick.activity * predSens * 5), 2)
            val IOBpredBGI: Double = predBGI
            iobTick.iobWithZeroTemp ?: error("iobTick.iobWithZeroTemp missing")
            val predZTBGI = round((-iobTick.iobWithZeroTemp!!.activity * predSens * 5), 2)
            val predUAMBGI = predBGI
            val predDev: Double = ci * (1 - min(1.0, IOBpredBGs.size / (60.0 / 5.0)))
            IOBpredBG = IOBpredBGs[IOBpredBGs.size - 1] + IOBpredBGI + predDev
            val ZTpredBG = ZTpredBGs[ZTpredBGs.size - 1] + predZTBGI
            val predCI: Double = max(0.0, max(0.0, ci) * (1 - COBpredBGs.size / max(cid * 2, 1.0)))
            val predACI = max(0.0, max(0, aci) * (1 - COBpredBGs.size / max(acid * 2, 1.0)))
            val intervals = Math.min(COBpredBGs.size.toDouble(), ((remainingCATime * 12) - COBpredBGs.size))
            val remainingCI = Math.max(0.0, intervals / (remainingCATime / 2 * 12) * remainingCIpeak)
            remainingCItotal += predCI + remainingCI
            remainingCIs.add(round(remainingCI))
            predCIs.add(round(predCI))
            COBpredBG = COBpredBGs[COBpredBGs.size - 1] + predBGI + min(0.0, predDev) + predCI + remainingCI
            aCOBpredBG = aCOBpredBGs[aCOBpredBGs.size - 1] + predBGI + min(0.0, predDev) + predACI
            val predUCIslope = max(0.0, uci + (UAMpredBGs.size * slopeFromDeviations))
            val predUCImax = max(0.0, uci * (1 - UAMpredBGs.size / max(3.0 * 60 / 5, 1.0)))
            val predUCI = min(predUCIslope, predUCImax)
            if (predUCI > 0) {
                UAMduration = round((UAMpredBGs.size + 1) * 5 / 60.0, 1)
            }
            UAMpredBG = UAMpredBGs[UAMpredBGs.size - 1] + predUAMBGI + min(0.0, predDev) + predUCI
            if (IOBpredBGs.size < 48) IOBpredBGs.add(IOBpredBG)
            if (COBpredBGs.size < 48) COBpredBGs.add(COBpredBG)
            if (aCOBpredBGs.size < 48) aCOBpredBGs.add(aCOBpredBG)
            if (UAMpredBGs.size < 48) UAMpredBGs.add(UAMpredBG)
            if (ZTpredBGs.size < 48) ZTpredBGs.add(ZTpredBG)
            if (COBpredBG < minCOBGuardBG) minCOBGuardBG = round(COBpredBG).toDouble()
            if (UAMpredBG < minUAMGuardBG) minUAMGuardBG = round(UAMpredBG).toDouble()
            if (IOBpredBG < minIOBGuardBG) minIOBGuardBG = IOBpredBG
            if (ZTpredBG < minZTGuardBG) minZTGuardBG = round(ZTpredBG, 0)

            val insulinPeakTime = 90
            val insulinPeak5m = (insulinPeakTime / 60.0) * 12.0
            if (IOBpredBGs.size > insulinPeak5m && (IOBpredBG < minIOBPredBG)) minIOBPredBG = round(IOBpredBG, 0)
            if (IOBpredBG > maxIOBPredBG) maxIOBPredBG = IOBpredBG
            if ((cid != 0.0 || remainingCIpeak > 0) && COBpredBGs.size > insulinPeak5m && (COBpredBG < minCOBPredBG)) minCOBPredBG = round(COBpredBG, 0)
            if ((cid != 0.0 || remainingCIpeak > 0) && COBpredBG > maxIOBPredBG) maxCOBPredBG = COBpredBG
            if (enableUAM && UAMpredBGs.size > 12 && (UAMpredBG < minUAMPredBG)) minUAMPredBG = round(UAMpredBG, 0)
        }
        if (meal_data.mealCOB > 0) {
            consoleError.add("predCIs (mg/dL/5m):" + predCIs.joinToString(separator = " "))
            consoleError.add("remainingCIs:      " + remainingCIs.joinToString(separator = " "))
        }
        rT.predBGs = Predictions()
        IOBpredBGs = IOBpredBGs.map { round(min(401.0, max(39.0, it)), 0) }.toMutableList()
        for (i in IOBpredBGs.size - 1 downTo 13) {
            if (IOBpredBGs[i - 1] != IOBpredBGs[i]) break
            else IOBpredBGs.removeAt(IOBpredBGs.lastIndex)
        }
        rT.predBGs?.IOB = IOBpredBGs.map { it.toInt() }
        lastIOBpredBG = round(IOBpredBGs[IOBpredBGs.size - 1]).toDouble()
        ZTpredBGs = ZTpredBGs.map { round(min(401.0, max(39.0, it)), 0) }.toMutableList()
        for (i in ZTpredBGs.size - 1 downTo 7) {
            if (ZTpredBGs[i - 1] >= ZTpredBGs[i] || ZTpredBGs[i] <= target_bg) break
            else ZTpredBGs.removeAt(ZTpredBGs.lastIndex)
        }
        rT.predBGs?.ZT = ZTpredBGs.map { it.toInt() }
        if (meal_data.mealCOB > 0) {
            aCOBpredBGs = aCOBpredBGs.map { round(min(401.0, max(39.0, it)), 0) }.toMutableList()
            for (i in aCOBpredBGs.size - 1 downTo 13) {
                if (aCOBpredBGs[i - 1] != aCOBpredBGs[i]) break
                else aCOBpredBGs.removeAt(aCOBpredBGs.lastIndex)
            }
        }
        if (meal_data.mealCOB > 0 && (ci > 0 || remainingCIpeak > 0)) {
            COBpredBGs = COBpredBGs.map { round(min(401.0, max(39.0, it)), 0) }.toMutableList()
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
                UAMpredBGs = UAMpredBGs.map { round(min(401.0, max(39.0, it)), 0) }.toMutableList()
                for (i in UAMpredBGs.size - 1 downTo 13) {
                    if (UAMpredBGs[i - 1] != UAMpredBGs[i]) break
                    else UAMpredBGs.removeAt(UAMpredBGs.lastIndex)
                }
                rT.predBGs?.UAM = UAMpredBGs.map { it.toInt() }
                lastUAMpredBG = UAMpredBGs[UAMpredBGs.size - 1]
                eventualBG = max(eventualBG, round(UAMpredBGs[UAMpredBGs.size - 1], 0))
            }
            rT.eventualBG = eventualBG
        }

        // Always set (uci is computed unconditionally above, not gated by enableUAM) -- read back into
        // autoIsfValues.uamCarbImpact for persistence in OpenAPSAutoISFPlugin.kt, for the Raw/UAM-carbs
        // graph line. Converted from uci's native mg/dL/5min BG-impact into a grams/5min carbs-
        // equivalent via csf (mg/dL per gram, already computed above and used the same way for maxCI's
        // own grams-based clamp a few lines up) -- same live per-cycle csf, not a separate/staler
        // approximation, so this is exactly as fresh as the real ci/maxCI dosing math right next to it.
        // Graphed on its own separate scale (uamCarbImpactScale), not shared with carbAbsorptionScale --
        // still its own line, just now in comparable grams/5min units instead of raw mg/dL.
        val uciGramsEquivalent = if (csf > 0.0) round(uci / csf, 2) else 0.0
        rT.autoIsfUamCarbImpact = uciGramsEquivalent
        consoleError.add("UAM Impact: $uci mg/dL per 5m ($uciGramsEquivalent g/5m); UAM Duration: $UAMduration hours")
        consoleError.add("EventualBG is ${convert_bg(eventualBG)} ;")

        minIOBPredBG = max(39.0, minIOBPredBG)
        minCOBPredBG = max(39.0, minCOBPredBG)
        minUAMPredBG = max(39.0, minUAMPredBG)
        minPredBG = round(minIOBPredBG, 0)

        val fractionCarbsLeft = meal_data.mealCOB / meal_data.carbs
        if (minUAMPredBG < 999 && minCOBPredBG < 999) {
            avgPredBG = round((1 - fractionCarbsLeft) * UAMpredBG!! + fractionCarbsLeft * COBpredBG!!, 0)
        } else if (minCOBPredBG < 999) {
            avgPredBG = round((IOBpredBG + COBpredBG!!) / 2.0, 0)
        } else if (minUAMPredBG < 999) {
            avgPredBG = round((IOBpredBG + UAMpredBG!!) / 2.0, 0)
        } else {
            avgPredBG = round(IOBpredBG, 0)
        }
        if (minZTGuardBG > avgPredBG) {
            avgPredBG = minZTGuardBG
        }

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

        var minZTUAMPredBG = minUAMPredBG
        if (minZTGuardBG < threshold) {
            minZTUAMPredBG = (minUAMPredBG + minZTGuardBG) / 2.0
        } else if (minZTGuardBG < target_bg) {
            val blendPct = (minZTGuardBG - threshold) / (target_bg - threshold)
            val blendedMinZTGuardBG = minUAMPredBG * blendPct + minZTGuardBG * (1 - blendPct)
            minZTUAMPredBG = (minUAMPredBG + blendedMinZTGuardBG) / 2.0
        } else if (minZTGuardBG > minUAMPredBG) {
            minZTUAMPredBG = (minUAMPredBG + minZTGuardBG) / 2.0
        }
        minZTUAMPredBG = round(minZTUAMPredBG, 0)

        if (meal_data.carbs != 0.0) {
            if (!enableUAM && minCOBPredBG < 999) {
                minPredBG = round(max(minIOBPredBG, minCOBPredBG), 0)
            } else if (minCOBPredBG < 999) {
                val blendedMinPredBG = fractionCarbsLeft * minCOBPredBG + (1 - fractionCarbsLeft) * minZTUAMPredBG
                minPredBG = round(max(minIOBPredBG, max(minCOBPredBG, blendedMinPredBG)), 0)
            } else if (enableUAM) {
                minPredBG = minZTUAMPredBG
            } else {
                minPredBG = minGuardBG
            }
        } else if (enableUAM) {
            minPredBG = round(max(minIOBPredBG, minZTUAMPredBG), 0)
        }
        minPredBG = min(minPredBG, avgPredBG)

        consoleError.add("minPredBG: ${convert_bg(minPredBG)} minIOBPredBG: ${convert_bg(minIOBPredBG)} minZTGuardBG: ${convert_bg(minZTGuardBG)}")
        if (minCOBPredBG < 999) {
            consoleError.add(" minCOBPredBG: ${convert_bg(minCOBPredBG)}")
        }
        if (minUAMPredBG < 999) {
            consoleError.add(" minUAMPredBG: ${convert_bg(minUAMPredBG)}")
        }
        consoleError.add(" avgPredBG: ${convert_bg(avgPredBG)} COB: ${round(meal_data.mealCOB, 1)} / ${round(meal_data.carbs, 1)}")
        if (maxCOBPredBG > bg) {
            minPredBG = min(minPredBG, maxCOBPredBG)
        }

        rT.COB = meal_data.mealCOB
        rT.IOB = iob_data.iob
        //==========================================================================================================
        val Delta = glucose_status.delta
        val IOB = iob_data.iob
        val COB = meal_data.mealCOB
        val SDelta = glucose_status.shortAvgDelta
        val LDelta = glucose_status.longAvgDelta
        val Steps10M = profile.recent_steps_10_minutes
        val Steps30M = profile.recent_steps_30_minutes
        val Steps60M = profile.recent_steps_60_minutes
        val Steps180M = steps180M
        val Steps15M = steps15M
        val Steps5M = steps5M

        val delta_accl: Double = if (abs(SDelta) == 0.0) {
            0.0
        } else {
            100 * round((Delta - SDelta) / abs(SDelta), 2)
        }

        var CR = round(profile.carb_ratio, 2)

        val TwilightTimeAM = 8
        val TwilightTimeMins = 0
        val TwilightTimeDec = TwilightTimeAM + TwilightTimeMins / 100
        rT.reason.append(
            " ${config.VERSION_NAME.takeLast(13)} ($commitShort) COB: ${round(meal_data.mealCOB, 1).withoutZeros()}, Dev: ${convert_bg2(deviation.toDouble())}, BGI: ${convert_bg2(bgi)}, ISF: ${convert_isf(sens)}, CR: ${
                round(profile.carb_ratio, 2)
                    .withoutZeros()
            }, Target: ${convert_bg(target_bg)}, minPredBG ${convert_bg(minPredBG)}, minGuardBG ${convert_bg(minGuardBG)}, IOBpredBG ${convert_bg(lastIOBpredBG)}"
        )

        rT.reason.append (" ================================== Delta: ${convert_bg2(Delta)}")
        val applyWeights = preferences.get(BooleanKey.ApsUseAutoIsfWeights)
        rT.reason.append("applyWeights=$applyWeights ;; ")
        if (applyWeights) {
            rT.reason.append("AutoISF weights ACTIVE AutoISF weights enabled in Preferences ")
        } else {
            rT.reason.append("AutoISF weights DISPLAY only: AutoISF weights disabled in Preferences ")
        }
        rT.reason.append("IOB: ${round(IOB, 2)} ;")
        rT.reason.append("iobThUser is ${iobThUser} ;;")
        var TOD = "not set TOD"
        if (iobThUser == 12) {
            TOD = "Night"
        } else if (iobThUser == 15) {
            TOD = "Twilight"
        } else if (iobThUser == 20) {
            TOD = "SemiTwilight"
        } else if (iobThUser == 15) {
            TOD = "Evening"
        } else if (iobThUser == 30) {
            TOD = "PP90%"
        } else if (iobThUser == 50) {
            TOD = "Day PP100%"
        } else if (iobThUser == 40) {
            TOD = "Day PP100%"
        } else if (iobThUser == 55) {
            TOD = "Day PP110%"
        } else if (iobThUser == 60) {
            TOD = "Day PP130%"
        }
        consoleError.add("bgAccel_ISF_weight is ${round(profile.bgAccel_ISF_weight, 2)} ;;")
        consoleError.add("delta_accl: " + round(delta_accl, 1).withoutZeros() + " ; ")
        rT.reason.append("bgAccel_ISF_weight is ${round(profile.bgAccel_ISF_weight, 2)} ;;")
        rT.reason.append("delta_accl: ${round(delta_accl, 1).withoutZeros()} ;")
        rT.reason.append("Delta: ${convert_bg2(Delta)} ;")
        rT.reason.append("SDelta: ${convert_bg2(SDelta)} ;")
        rT.reason.append("LDelta: ${convert_bg2(LDelta)} ;")
        consoleError.add("IOB: " + round(IOB, 2) + " ; ")
        consoleError.add("Delta: " + convert_bg2(Delta) + " ; ")
        consoleError.add("SDelta: " + convert_bg2(SDelta) + " ; ")
        consoleError.add("LDelta: " + convert_bg2(LDelta) + " ; ")
        consoleError.add("pp_ISF_weight is ${round(profile.pp_ISF_weight, 2)} ;;")
        consoleError.add("delta_accl: " + round(delta_accl, 1).withoutZeros() + " ; ")
        consoleError.add("bg_acce: ${round(bg_acce, 2)} ;")
        consoleError.add("profile_percentage: ${profile_percentage} ;")
        if (!suppressStepsReasonText) {
            rT.reason.append("Steps5M: ${Steps5M} ;")
            rT.reason.append("Steps10M: ${Steps10M} ;")
            rT.reason.append("Steps15M: ${Steps15M} ;")
            rT.reason.append("Steps30M: ${Steps30M} ;")
            rT.reason.append("Steps60M: ${Steps60M} ;")
            rT.reason.append("Steps180M: ${Steps180M} ;")
        }
        if (stepBrakesOffNote.isNotBlank()) rT.reason.append(stepBrakesOffNote)
        rT.reason.append("TwilightTimeDec: ${TwilightTimeDec} ;")
        rT.reason.append("profile_percentage: ${profile_percentage} ;")
        rT.reason.append("bg_acce: ${round(bg_acce, 2)} ;")
        rT.reason.append("delta_accl: ${round(delta_accl, 1).withoutZeros()} ;")
        rT.reason.append("bgAccel_ISF_weight is ${round(profile.bgAccel_ISF_weight, 2)} ;;")
        rT.reason.append("dura_ISF_weight is ${round(profile.dura_ISF_weight, 2)} ;;")
        rT.reason.append("higher_ISFrange_weight is ${round(profile.higher_ISFrange_weight, 2)} ;;")
        consoleError.add("pp_ISF_weight is ${round(profile.pp_ISF_weight, 2)} ;;")
        rT.reason.append("pp_ISF_weight is ${round(profile.pp_ISF_weight, 2)} ;;")
        consoleError.add("Steps60M: " + Steps60M + " ; ")
        consoleError.add("Steps30M: " + Steps30M + " ; ")
        consoleError.add("TwilightTimeDec: " + TwilightTimeDec + " ; ")

        //================================================================================/
        var lastCarbAge = 363.0
        if (meal_data.carbs != null && meal_data.carbs > 0) {
            lastCarbAge = round(((systemTime - meal_data.lastCarbTime) / 60000.0), 2)
        }

        var CarbAge = lastCarbAge

        val high_SMB = profile.smb_delivery_ratio_max
        // Simple override: a single fixed mmol value (GUI setting) replaces smb_delivery_ratio_max as
        // varOffset's base when this is on. Either way, the time-of-day nudge below always applies on
        // top (see ApsAutoIsfTodOffset* below) — it's independent of this toggle.
        val useSimpleOffsetOverride = preferences.get(BooleanKey.ApsAutoIsfSmbOffsetOverrideEnabled)
        var varOffset: Double = if (useSimpleOffsetOverride) preferences.get(DoubleKey.ApsAutoIsfSmbOffsetOverride) * 18.0
                                 else high_SMB * 18.0  // 0.5→9, 0.6→10.8, 1.0→18


        // The base of the SMB offset band: the target of the profile itself (2026-12-30, per explicit request).
        //
        // This was a table of hard-coded hours, used whenever a temp target was set, with min_bg used only when none
        // was. The table's hours were a copy of the profile's own target schedule, taken at some point and never
        // updated, so it had drifted: it agreed with the profile in four of its eight windows and sat 0.2 mmol high all
        // day against a profile targeting 4.8. profile_target_bg follows the schedule and cannot go out of step again.
        //
        // A temp target still does not move this band: profile_target_bg is captured in the plugin before a temp target
        // replaces min_bg.
        var targetBgOrig: Double = profile.profile_target_bg

        var eatSoon = false
        var stuckH = false
        var high = false
        var rising = false
        var straightRise = false
        var night4Ov = false
        var day3Ov = false
        var over6Ov = false

        if (profile.temptargetSet && target_bg < 4.45 * 18 && target_bg > 4.35 * 18 && bg > 4.5 * 18 && Delta > 0.02 * 18) {
            eatSoon = true
        }

        var highProfile = false
        var boostOrig = false

        var profileSwitch = 100

        var targetBgOffset = min(targetBgOrig + varOffset, 126.0)

        val nowLocalDateTime = LocalDateTime.now(AppTimeZone.current())
        val nowHour = nowLocalDateTime.hour
        // Minute-of-day, needed because the cumulative SMB cap's window starts at 00:30 -- hour
        // granularity alone cannot express that.
        val nowMinsOfDay = nowHour * 60 + nowLocalDateTime.minute
        // Omnipod Dash requires durationInMinutes divisible by 30; 15-min temps are rejected.
        val standardTempDuration = 30

        rT.reason.append(
            if (useSimpleOffsetOverride) "useSimpleOffsetOverride: varOffset fixed at ${convert_bg(varOffset)} ;"
            else "varOffset from smb_delivery_ratio_max: ${convert_bg(varOffset)} ;"
        )

        // Time-of-day varOffset nudge — one signed mmol value per fixed window (TT-adjustable, see the
        // *TT blocks in OpenAPSAutoISFPlugin.kt), applied ADDITIVELY on top of whatever varOffset already
        // is above, regardless of which mode (HARD override or the normal derivation) produced it.
        // Replaces the old carbsReqThreshold-encoded offset1/2/3 + hardcoded nowHour mechanism.
        val todOffsetSetting = when (nowHour) {
            in 0 until 2   -> preferences.get(DoubleKey.ApsAutoIsfTodOffset0002)
            in 2 until 4   -> preferences.get(DoubleKey.ApsAutoIsfTodOffset0204)
            in 4 until 6   -> preferences.get(DoubleKey.ApsAutoIsfTodOffset0406)
            in 6 until 9   -> preferences.get(DoubleKey.ApsAutoIsfTodOffset0609)
            in 9 until 12  -> preferences.get(DoubleKey.ApsAutoIsfTodOffset0912)
            in 12 until 18 -> preferences.get(DoubleKey.ApsAutoIsfTodOffset1218)
            in 18 until 22 -> preferences.get(DoubleKey.ApsAutoIsfTodOffset1822)
            else           -> preferences.get(DoubleKey.ApsAutoIsfTodOffset2200)   // 22-24
        }
        // TodOffsetsZero in OpenAPSAutoISFPlugin.kt HOLDS an offset at 0 instead of erasing the setting (2027-01-02, per explicit
        // request). A held sign reads as 0 here while the hold lasts, and the user's own number counts again as soon as the plugin
        // clears the flag. The two signs are held apart, because the rules that hold them are not the same.
        // The flags are only written while the custom automations run, so the hold is read only then as well. Otherwise turning
        // the automations off in the middle of a hold would leave the offsets at 0 with nothing left to release them.
        val todOffsetHoldsApply = preferences.get(BooleanKey.ApsAutoIsfCustomAutomationsEnabled)
        val todOffsetHeld = todOffsetHoldsApply &&
            ((todOffsetSetting < 0.0 && preferences.get(BooleanNonKey.ApsAutoIsfTodOffsetNegHeld)) ||
                (todOffsetSetting > 0.0 && preferences.get(BooleanNonKey.ApsAutoIsfTodOffsetPosHeld)))
        val todOffsetMmol = if (todOffsetHeld) 0.0 else todOffsetSetting
        if (todOffsetHeld) {
            rT.reason.append("todOffset[${nowHour}h] ${round(todOffsetSetting, 2)}mmol held at 0 ;")
        }
        if (todOffsetMmol != 0.0) {
            varOffset += todOffsetMmol * 18.0
            rT.reason.append("todOffset[${nowHour}h] ${round(todOffsetMmol, 2)}mmol: varOffset now ${convert_bg(varOffset)} ;")
        }

        // MildOffsetZero: OpenAPSAutoISFPlugin's BolusGivenMild sets this flag when it fires while BG <
        // 5.9mmol, so its stronger SMB delivery ratio isn't wasted behind this offset gate below — forces
        // varOffset to 0 (bg only needs to clear targetBgOrig itself, not target+offset) for the same
        // 2-min window as the delivery-ratio boost. Self-clears when that TT expires.
        // 2026-10-08, per explicit request: DISABLED. BMild and Tier 3 now respect the offset numbers like every other SMB (no forced
        // varOffset 0 while BolusGivenMild fires under 5.9 mmol). The flag is still written by the plugin and cleared by its timer, but
        // nothing reads it here. 8 Oct 16:08 this bypass let BMild and Tier 3 deliver 0.65 U at BG 5.5, below the offset.
        // if (preferences.get(BooleanKey.ApsAutoIsfMildOffsetZeroActive)) { varOffset = 0.0 }

        // BasalUpOffsetZero removed 2026-09-18 at explicit request: real device data showed BasalUp
        // firing right after a severe low's recovery (3.7mmol -> 4.6mmol, delta +0.90) forced
        // targetBgOffset down hard and triggered aggressive re-dosing (Req up to 3.39U/hr) straight
        // into a rebound-overtreatment / stacking situation (caught after the fact by
        // HardStackDelOff). BasalUp's own gate has no recent-hypo exclusion, and the decision was to
        // remove this offset-forcing effect from BasalUp entirely rather than add one -- BasalUp
        // should not touch targetBgOffset at all.

        var offsetSoZeroSMB = false
        if (bg < targetBgOffset && (COB == 0.0 || (COB < 5.0 && CarbAge > 120))) {
            offsetSoZeroSMB = true
            rT.reason.append("bg un targetBgOffset && low COB offsetSoZeroSMB=($offsetSoZeroSMB) ;")
        }
        if (!(bg < targetBgOffset && (COB == 0.0 || (COB < 5.0 && CarbAge > 120)))) {
            offsetSoZeroSMB = false
            rT.reason.append("NOT (bg un targetBgOffset && low COB offsetSoZeroSMB=($offsetSoZeroSMB) ;")
        }
        rT.reason.append("varOffset ${convert_bg(varOffset)} ;")
        rT.reason.append("varOffset raw ${round(varOffset, 1)} ;")
        consoleError.add("varOffset ${convert_bg(varOffset)} ;")
        consoleError.add("varOffset raw ${round(varOffset, 1)} ;")
        varOffset = min(36.0, varOffset)

        rT.reason.append("varOffset (${round(varOffset, 1)})")
        targetBgOffset = min(targetBgOrig + varOffset, 126.0)
        rT.reason.append("targetBgOffset = min(targetBgOrig + varOffset, 7.0): ${convert_bg(targetBgOffset)} ;")
        // 2026-12-26, per explicit request: the HP gates read these instead of fixed mmol numbers, so they move with where
        // the loop is aiming. They do not share one value. Rule A asks whether the prediction is under the TRUE TARGET
        // (targetBgOrig, the profile's own target, which a temp target does not move, BEFORE varOffset is
        // added), because Rule A blocks the SMB outright. The low-steps cut below and BsUpAM in the plugin ask about the SMB
        // TARGET OFFSET, which is what an SMB has to clear; BsUpAM reads it through lastTargetBgOffsetMgdl.
        val trueTargetMmol = targetBgOrig / 18.0182
        val targetBgOffsetMmol = targetBgOffset / 18.0182
        lastTargetBgOffsetMgdl = targetBgOffset
        // Rule A keeps its preference as an on and off switch only: any value above 0 arms the rule, and the limit itself
        // is the true target. A preference of 0 still turns Rule A off, as it always did.
        val hp2LimitMmol = if (hp2NoSmbBelowMmol > 0.0) trueTargetMmol else 0.0
        if (bg < targetBgOffset && (COB == 0.0 || (COB < 5 && CarbAge > 120))) {
            offsetSoZeroSMB = true
            rT.reason.append("bg un targetBgOffset && no/low COB: ")
        }

        consoleError.add("target_bgOrigmm: " + round(target_bgOrigmm, 1) + " ; ")
        consoleError.add("targetBgOrig: " + convert_bg(targetBgOrig) + " ; ")
        consoleError.add("targetBgOffset: " + convert_bg(targetBgOffset) + " ; ")
        consoleError.add("offsetSoZeroSMB: " + offsetSoZeroSMB + " ; ")
        rT.reason.append("offsetSoZeroSMB: ${offsetSoZeroSMB} ;")
        rT.reason.append("targetBgOffset: ${convert_bg(targetBgOffset)} ;")
        rT.reason.append("targetBgOrig: ${convert_bg(targetBgOrig)} ;")
        rT.reason.append("target_bgOrigmm: ${round(target_bgOrigmm, 1)} ;")

        if (!(bg < targetBgOffset && (COB == 0.0 || (COB < 5 && CarbAge > 120)))) {
            offsetSoZeroSMB = false
            rT.reason.append("offsetSoZeroSMBcleared: BG ov targetBgOffset, SMB restored; ")
            if (bg > targetBgOffset) {
                // boostActive restored
            }
        }

        rT.reason.append(
            "COB: ${round(meal_data.mealCOB, 1).withoutZeros()}, Dev: ${convert_bg2(deviation.toDouble())}, BGI: ${convert_bg2(bgi)}, ISF: ${convert_isf(sens)}, CR: ${
                round(profile.carb_ratio, 2)
                    .withoutZeros()
            }, Target: ${convert_bg(target_bg)}, minPredBG ${convert_bg(minPredBG)}, minGuardBG ${convert_bg(minGuardBG)}, IOBpredBG ${convert_bg(lastIOBpredBG)}"
        )
        if (lastCOBpredBG != null) {
            rT.reason.append(", COBpredBG " + convert_bg(lastCOBpredBG.toDouble()))
        }
        if (lastUAMpredBG != null) {
            rT.reason.append(", UAMpredBG " + convert_bg(lastUAMpredBG.toDouble()))
        }
        rT.reason.append("; ")
        var carbsReqBG = naive_eventualBG
        if (carbsReqBG < 40) {
            carbsReqBG = min(minGuardBG, carbsReqBG)
        }
        var bgUndershoot: Double = threshold - carbsReqBG
        var minutesAboveMinBG = 240
        var minutesAboveThreshold = 240
        if (meal_data.mealCOB > 0 && (ci > 0 || remainingCIpeak > 0)) {
            for (i in COBpredBGs.indices) {
                if (COBpredBGs[i] < min_bg) {
                    minutesAboveMinBG = 5 * i
                    break
                }
            }
            for (i in COBpredBGs.indices) {
                if (COBpredBGs[i] < threshold) {
                    minutesAboveThreshold = 5 * i
                    break
                }
            }
        } else {
            for (i in IOBpredBGs.indices) {
                if (IOBpredBGs[i] < min_bg) {
                    minutesAboveMinBG = 5 * i
                    break
                }
            }
            for (i in IOBpredBGs.indices) {
                if (IOBpredBGs[i] < threshold) {
                    minutesAboveThreshold = 5 * i
                    break
                }
            }
        }

        if (enableSMB && minGuardBG < threshold) {
            consoleError.add("minGuardBG ${convert_bg(minGuardBG)} projected below ${convert_bg(threshold)} - disabling SMB")
            enableSMB = false
        }
        var maxDeltaPercentage = 0.2
        if (loop_wanted_smb == "fullLoop") {
            maxDeltaPercentage = 0.3
        }
        if (maxDelta > maxDeltaPercentage * bg) {
            consoleError.add("maxDelta ${convert_bg2(maxDelta)} > ${100 * maxDeltaPercentage}% of BG ${convert_bg(bg)} - disabling SMB")
            rT.reason.append("maxDelta " + convert_bg2(maxDelta) + " > " + 100 * maxDeltaPercentage + "% of BG " + convert_bg(bg) + ": SMB disabled; ")
            enableSMB = false
        }
        if (enableSMB && duraFlatCapActive) {
            consoleError.add("DuraCap: dura is the main factor at a flat BG with IOB ${round(iob_data.iob, 2)} U - disabling SMB")
            rT.reason.append("DuraCap: SMB disabled; ")
            enableSMB = false
        }
        val hp2 = hp2NowMmol
        val ruleARiseExempt = ruleARiseAllowed && bg >= 108.1 /* 6.0 mmol */ &&
            glucose_status.delta >= 5.4 /* 0.3 mmol */ && glucose_status.shortAvgDelta >= 5.4 &&
            glucose_status.longAvgDelta >= 3.6 /* 0.2 mmol */ && minGuardBG >= 90.1 /* 5.0 mmol */
        if (riseReliefActive) rT.reason.append("RiseRelief: BG >= 8 rising, HardStack and late FastRise halving off; ")
        if (enableSMB && hp2 != null && hp2LimitMmol > 0.0 && hp2 < hp2LimitMmol && ruleARiseExempt) {
            rT.reason.append("HP2 ${round(hp2, 1)} < ${round(hp2LimitMmol, 1)} but steady rise, no bolus: SMB kept (RuleARise); ")
        }
        if (enableSMB && hp2 != null && hp2LimitMmol > 0.0 && hp2 < hp2LimitMmol && !ruleARiseExempt) {
            consoleError.add("Rule A: HP2 ${round(hp2, 1)} < ${round(hp2LimitMmol, 1)} - disabling SMB")
            rT.reason.append("HP2 ${round(hp2, 1)} < ${round(hp2LimitMmol, 1)}: SMB disabled; ")
            enableSMB = false
        }

        consoleError.add("BG projected to remain above ${convert_bg(min_bg)} for $minutesAboveMinBG minutes")
        if (minutesAboveThreshold < 240 || minutesAboveMinBG < 60) {
            consoleError.add("BG projected to remain above ${convert_bg(threshold)} for $minutesAboveThreshold minutes")
        }
        val zeroTempDuration = minutesAboveThreshold
        val zeroTempEffectDouble = profile.current_basal * sens * zeroTempDuration / 60
        val COBforCarbsReq = max(0.0, meal_data.mealCOB - 0.25 * meal_data.carbs)
        val carbsReq = round(((bgUndershoot - zeroTempEffectDouble) / csf - COBforCarbsReq))
        val zeroTempEffect = round(zeroTempEffectDouble)
        consoleError.add("naive_eventualBG: ${convert_bg(naive_eventualBG)} bgUndershoot: ${convert_bg(bgUndershoot)} zeroTempDuration $zeroTempDuration zeroTempEffect: ${convert_bg(zeroTempEffect.toDouble())} carbsReq: $carbsReq")
        if (carbsReq >= profile.carbsReqThreshold && minutesAboveThreshold <= 45) {
            rT.carbsReq = carbsReq
            rT.carbsReqWithin = minutesAboveThreshold
            rT.reason.append("$carbsReq add\'l carbs req w/in ${minutesAboveThreshold}m; ")
        }

        if (bg < threshold && iob_data.iob < -profile.current_basal * 20 / 60 && minDelta > 0 && minDelta > expectedDelta) {
            rT.reason.append("IOB ${round(iob_data.iob, 2)} un ${round(-profile.current_basal * 20 / 60, 2)}")
            rT.reason.append(" and minDelta ${convert_bg2(minDelta)} > expectedDelta ${convert_bg2(expectedDelta)}; ")
        } else if (bg < threshold || minGuardBG < threshold) {
            // HP1 override (2026-11-15, per explicit request, toggle default off): an absurd forecast at BG >= 8.0 keeps the
            // profile basal and allows a small SMB instead of the zero temp. See hp1OverrideDose.
            hp1OverrideDose(bg, minGuardBG, minPredBG, glucose_status.shortAvgDelta, iob_data.iob, iobTHvirtual, microBolusAllowed,
                profile.bolus_increment, currentTime, iob_data.lastBolusTime, glucose_status.delta, recentLowActive)?.let { dose ->
                rT.units = dose
                rT.reason.append("HP1override: SMB ${round(dose, 2)} U (tier ≥$lastHp1Tier, forecast <$lastHp1AbsurdMmol), basal kept (HP1 ${round(lastHp1Mmol, 1)}, minGuard ${convert_bg(minGuardBG)}, minPredBG ${convert_bg(minPredBG)}) ; ")
                consoleError.add("HP1 override: minGuardBG ${convert_bg(minGuardBG)} < ${convert_bg(threshold)} ignored, SMB ${round(dose, 2)} U, basal ${round(basal, 2)}")
                return setTempBasal(basal, 30, profile, rT, currenttemp)
            }
            rT.reason.append("minGuardBG ${convert_bg(minGuardBG)} < ${convert_bg(threshold)}")
            bgUndershoot = target_bg - minGuardBG
            val worstCaseInsulinReq = bgUndershoot / sens
            var durationReq = round(60 * worstCaseInsulinReq / profile.current_basal)
            durationReq = round(durationReq / 30.0) * 30
            durationReq = min(120, max(30, durationReq))
            return setTempBasal(0.0, durationReq, profile, rT, currenttemp)
        }

        val minutes = Instant.ofEpochMilli(rT.deliverAt!!).atZone(AppTimeZone.current()).toLocalDateTime().minute
        if (profile.skip_neutral_temps && minutes >= 55) {
            rT.reason.append("; Canceling temp at " + minutes + "m past the hour. ")
            return setTempBasal(0.0, 0, profile, rT, currenttemp)
        }

        if (eventualBG < min_bg) {
            rT.reason.append("Eventual BG ${convert_bg(eventualBG)} < ${convert_bg(min_bg)}")
            if (minDelta > expectedDelta && minDelta > 0 && carbsReq == 0) {
                if (naive_eventualBG < 40) {
                    rT.reason.append(", naive_eventualBG < 40. ")
                    return setTempBasal(0.0, 30, profile, rT, currenttemp)
                }
                if (glucose_status.delta > minDelta) {
                    rT.reason.append(", but Delta ${convert_bg2(tick.toDouble())} > expectedDelta ${convert_bg2(expectedDelta)}")
                } else {
                    rT.reason.append(", but Min. Delta ${convert_bg2(minDelta)} > Exp. Delta ${convert_bg2(expectedDelta)}")
                }
                if (currenttemp.duration > 15 && (round_basal(basal) == round_basal(currenttemp.rate))) {
                    rT.reason.append(", temp " + basalForDisplay(currenttemp.rate) + " ~ req " + basalForDisplay(basal) + "U/hr. ")
                    return rT
                } else {
                    rT.reason.append("; setting current basal of ${basalForDisplay(basal)} as temp. ")
                    return setTempBasal(basal, standardTempDuration, profile, rT, currenttemp)
                }
            }

            var insulinReq = 2 * min(0.0, (eventualBG - target_bg) / sens)
            insulinReq = round(insulinReq, 2)
            var naiveInsulinReq = min(0.0, (naive_eventualBG - target_bg) / sens)
            naiveInsulinReq = round(naiveInsulinReq, 2)
            if (minDelta < 0 && minDelta > expectedDelta) {
                val newinsulinReq = round((insulinReq * (minDelta / expectedDelta)), 2)
                insulinReq = newinsulinReq
            }
            var rate = basal + (2 * insulinReq)
            rate = round_basal(rate)

            val insulinScheduled = currenttemp.duration * (currenttemp.rate - basal) / 60
            val minInsulinReq = Math.min(insulinReq, naiveInsulinReq)
            if (insulinScheduled < minInsulinReq - basal * 0.3) {
                rT.reason.append(", ${currenttemp.duration}m@${basalForDisplay(currenttemp.rate)} is a lot less than needed. ")
                return setTempBasal(rate, standardTempDuration, profile, rT, currenttemp)
            }
            if (currenttemp.duration > 5 && rate >= currenttemp.rate * 0.8) {
                rT.reason.append(", temp ${basalForDisplay(currenttemp.rate)} ~< req ${basalForDisplay(rate)}U/hr. ")
                return rT
            } else {
                if (rate <= 0) {
                    bgUndershoot = (target_bg - naive_eventualBG)
                    val worstCaseInsulinReq = bgUndershoot / sens
                    var durationReq = round(60 * worstCaseInsulinReq / profile.current_basal)
                    if (durationReq < 0) {
                        durationReq = 0
                    } else {
                        durationReq = round(durationReq / 30.0) * 30
                        durationReq = min(120, max(0, durationReq))
                    }
                    if (durationReq > 0) {
                        rT.reason.append(", setting ${durationReq}m zero temp. ")
                        return setTempBasal(rate, durationReq, profile, rT, currenttemp)
                    }
                } else {
                    rT.reason.append(", setting ${basalForDisplay(rate)}U/hr. ")
                }
                return setTempBasal(rate, standardTempDuration, profile, rT, currenttemp)
            }
        }

        if (minDelta < expectedDelta) {
            if (!(microBolusAllowed && enableSMB)) {
                if (glucose_status.delta < minDelta) {
                    rT.reason.append(
                        "Eventual BG ${convert_bg(eventualBG)} > ${convert_bg(min_bg)} but Delta ${convert_bg2(tick.toDouble())} < Exp. Delta ${
                            convert_bg2(expectedDelta)
                        }"
                    )
                } else {
                    rT.reason.append("Eventual BG ${convert_bg(eventualBG)} > ${convert_bg(min_bg)} but Min. Delta ${convert_bg2(minDelta)} < Exp. Delta ${convert_bg2(expectedDelta)}")
                }
                if (currenttemp.duration > 15 && (round_basal(basal) == round_basal(currenttemp.rate))) {
                    rT.reason.append(", temp " + basalForDisplay(currenttemp.rate) + " ~ req " + basalForDisplay(basal) + "U/hr. ")
                    return rT
                } else {
                    rT.reason.append("; setting current basal of ${basalForDisplay(basal)} as temp. ")
                    return setTempBasal(basal, standardTempDuration, profile, rT, currenttemp)
                }
            }
        }
        if (min(eventualBG, minPredBG) < max_bg) {
            if (!(microBolusAllowed && enableSMB)) {
                rT.reason.append("${convert_bg(eventualBG)}-${convert_bg(minPredBG)} in range: no temp required")
                if (currenttemp.duration > 15 && (round_basal(basal) == round_basal(currenttemp.rate))) {
                    rT.reason.append(", temp ${basalForDisplay(currenttemp.rate)} ~ req ${basalForDisplay(basal)}U/hr. ")
                    return rT
                } else {
                    rT.reason.append("; setting current basal of ${basalForDisplay(basal)} as temp. ")
                    return setTempBasal(basal, standardTempDuration, profile, rT, currenttemp)
                }
            }
        }

        if (eventualBG >= max_bg) {
            rT.reason.append("Eventual BG " + convert_bg(eventualBG) + " >= " + convert_bg(max_bg) + ", ")
        }
        if (iob_data.iob > max_iob) {
            rT.reason.append("IOB ${round(iob_data.iob, 2)} ov max_iob $max_iob")
            if (currenttemp.duration > 15 && (round_basal(basal) == round_basal(currenttemp.rate))) {
                rT.reason.append(", temp ${basalForDisplay(currenttemp.rate)} ~ req ${basalForDisplay(basal)}U/hr. ")
                return rT
            } else {
                rT.reason.append("; setting current basal of ${basalForDisplay(basal)} as temp. ")
                return setTempBasal(basal, standardTempDuration, profile, rT, currenttemp)
            }
        } else {
            // =====================================================
            // TDDfactor: scale max_iob and insulinReq by blended TDD ratio when high_SMB is active.
            // tddRatio is set from OpenAPSAutoISFPlugin via class-level property before each invoke().
            // sensitivityRatio is intentionally NOT used here.
            // =====================================================

            var insulinReq =
                round((min(minPredBG, eventualBG) - target_bg) / sens, 2)
            insulinReq *= TDDfactor
            insulinReq = round(insulinReq, 2)
            max_iob *= TDDfactor
            max_iob = round(max_iob, 2)
            consoleError.add("TDDfactor ${round(TDDfactor, 2)} max_iob ${round(max_iob, 2)} insulinReq = ${round(insulinReq, 2)}")
            rT.reason.append("TDDfactor ${round(TDDfactor, 2)} max_iob ${round(max_iob, 2)} insulinReq = ${round(insulinReq, 2)}")
            if (insulinReq > max_iob - iob_data.iob) {
                rT.reason.append("max_iob $max_iob, ")
                insulinReq = max_iob - iob_data.iob
            }

            var rate = basal + (2 * insulinReq)
            rate = round_basal(rate)
            insulinReq = round(insulinReq, 3)
            rT.insulinReq = insulinReq
            val maxBolus: Double
            if (microBolusAllowed && enableSMB && bg > threshold) {
                val mealInsulinReq = round(meal_data.mealCOB / profile.carb_ratio, 3)
                val smb_max_range = smb_max_range_extension
                if (iob_data.iob > mealInsulinReq && iob_data.iob > 0) {
                    consoleError.add("IOB ${round(iob_data.iob, 2)} ov mealInsulinReq = ${round(mealInsulinReq, 2)}")
                    consoleError.add("profile.maxUAMSMBBasalMinutes: ${profile.maxUAMSMBBasalMinutes} profile.current_basal: ${basalForDisplay(profile.current_basal)}")
                    maxBolus = round(smb_max_range * profile.current_basal * profile.maxUAMSMBBasalMinutes / 60, 1)
                } else {
                    consoleError.add("profile.maxSMBBasalMinutes: ${profile.maxSMBBasalMinutes} profile.current_basal: ${basalForDisplay(profile.current_basal)}")
                    maxBolus = round(smb_max_range * profile.current_basal * profile.maxSMBBasalMinutes / 60, 1)
                }
                val roundSMBTo = 1 / profile.bolus_increment
                var microBolus = Math.floor(Math.min(insulinReq / 2, maxBolus) * roundSMBTo) / roundSMBTo
                // Insulin step-count rules took off this SMB, for the steps arrow (see stepInsulinMultiplier)
                var stepCutDirect = 0.0
                if (autoIsfMode) {
                    // Overnight delivery brake: from 00:00 inclusive until 08:00 exclusive, reduce
                    // the effective SMB delivery ratio by 0.03. This is a ratio adjustment, not a
                    // flat 0.03 U subtraction, so it scales with the calculated insulin requirement.
                    // Clamp at zero in case a deliberately tiny configured ratio is used.
                    val overnightSmbRatioWindow = nowHour in 0 until 8
                    val effectiveSmbRatio = if (overnightSmbRatioWindow)
                        (smb_ratio - 0.03).coerceAtLeast(0.0)
                    else smb_ratio
                    if (overnightSmbRatioWindow) {
                        consoleError.add("Overnight SMB delivery ratio: ${round(smb_ratio, 2)} -> ${round(effectiveSmbRatio, 2)} (00:00-08:00)")
                        rT.reason.append("overnight SMB ratio ${round(smb_ratio, 2)} -> ${round(effectiveSmbRatio, 2)}; ")
                    }
                    val nightSmbRatio = nightSmbRatioFloor(effectiveSmbRatio, nowHour, glucose_status.glucose, glucose_status.delta, glucose_status.shortAvgDelta, iob_data.iob)
                    if (nightSmbRatio != effectiveSmbRatio) {
                        consoleError.add("Night SMB ratio floor: ${round(effectiveSmbRatio, 2)} -> ${round(nightSmbRatio, 2)} (23:00-07:00, BG 6.5-7.5, IOB under $NIGHT_SMB_LOW_IOB_U U)")
                        rT.reason.append("night SMB ratio ${round(effectiveSmbRatio, 2)} -> ${round(nightSmbRatio, 2)}; ")
                    }
                    microBolus = Math.min(insulinReq * nightSmbRatio, maxBolus)
                    if (microBolus > iobTHvirtual - iob_data.iob && (loop_wanted_smb == "fullLoop" || loop_wanted_smb == "enforced")) {
                        microBolus = iobTHvirtual - iob_data.iob
                        consoleError.add("Full loop capped SMB at ${round(microBolus, 2)} to not exceed $iobTHtolerance% of effective iobTH ${round(iobTHvirtual / iobTHtolerance * 100, 2)}U")
                    }
                    microBolus = Math.floor(microBolus * roundSMBTo) / roundSMBTo
                }

                val smbTarget = target_bg
                val worstCaseInsulinReq = (smbTarget - (naive_eventualBG + minIOBPredBG) / 2.0) / sens
                var durationReq = round(60 * worstCaseInsulinReq / profile.current_basal)

                if (insulinReq > 0 && microBolus < profile.bolus_increment) {
                    durationReq = 0
                }

                var smbLowTempReq = 0.0
                if (durationReq <= 0) {
                    durationReq = 0
                } else if (durationReq >= 30) {
                    durationReq = round(durationReq / 30.0) * 30
                    durationReq = min(60, max(0, durationReq))
                } else {
                    smbLowTempReq = round(basal * durationReq / 30.0, 2)
                    durationReq = 30
                }
                rT.reason.append(" insulinReq ${round(insulinReq, 2)}")
                if (microBolus >= maxBolus) {
                    rT.reason.append("; maxBolus ${round(maxBolus, 2)}")
                }
                if (durationReq > 0) {
                    rT.reason.append("; setting ${durationReq}m low temp of ${basalForDisplay(smbLowTempReq)}U/h")
                }
                rT.reason.append(". ")

                val lastBolusAge = (systemTime - iob_data.lastBolusTime) / 1000.0
                var SMBInterval = min(10, max(1, profile.SMBInterval)) * 60.0
                // Overnight SMB-cadence floor (#3, added 2026-09-09 after the 8->9 Sep hypo, nadir 3.4
                // at 01:43). The harmful burst fired ~9 SMBs in 10 min (~1/min) on a carb-free
                // 6.3->7.3 wobble; profile.SMBInterval is 1, which at 1-min sensor cadence lets UAM
                // stack every cycle. Between 22:00-04:00, while BG is under 8.0mmol, force at least a
                // 3-min gap -- a rate limit that pairs with the cumulative 10-min amount cap below.
                // Released at/above 8.0mmol because an overnight correction is then legitimate (cf.
                // the 6->7 Aug 23:10 burst, which pushed BG to 8.9 and held 8.5-8.9 -- appropriate).
                // Never SHORTENS an already-longer profile interval.
                val nightSmbCadenceFloorWindow = nowMinsOfDay >= 1320 || nowMinsOfDay < 240   // 22:00 - 04:00
                if (nightSmbCadenceFloorWindow && bg < 144.0 /* 8.0 mmol */ && SMBInterval < 180.0) {
                    consoleError.add("Overnight SMB cadence floor: interval ${round(SMBInterval / 60.0, 1)}m -> 3.0m (22:00-04:00, BG ${round(bg, 0)} < 8.0mmol)")
                    SMBInterval = 180.0
                }
                consoleError.add("naive_eventualBG ${convert_bg(naive_eventualBG)},${durationReq}m ${basalForDisplay(smbLowTempReq)}U/h temp needed; last bolus ${round(lastBolusAge / 60.0, 1)}m ago; maxBolus: ${round(maxBolus, 2)}")
                consoleError.add("offsetSoZeroSMB $offsetSoZeroSMB")
                // Tier 3 "UAM Boost" -- all five parameters are now real profile-configurable settings
                // (see BooleanKey.ApsAutoIsfUamBoostEnabled / DoubleKey.ApsAutoIsfUamBoost* and their
                // own doc comments) instead of hardcoded local literals. boost_scale is additionally
                // live-scaled by the current profile percentage, matching Boost-in-AAPS_3.4's own
                // "profile.boost_scale * (profileSwitch / 100.0)".
                val boostActive = profile.boostActive
                // Tier 3 is intentionally daytime/evening only, except a brand-new pod (<2h) already
                // over 9.0 mmol -- that bypass is computed in OpenAPSAutoISFPlugin (same helper as
                // BMild/bg3 day windows) and passed in so replayed cycles keep the live decision.
                // Use the calculation's systemTime so replayed/historical calculations are evaluated
                // in their own local-time window too, rather than against the wall clock at the moment
                // the code happens to run. 09:00 is inclusive; 21:00 is exclusive (last eligible
                // minute is 20:59).
                val tier3LocalHour = Instant.ofEpochMilli(systemTime).atZone(AppTimeZone.current()).hour
                val tier3TimeAllowed = (tier3LocalHour in 9 until 21) || daytimeGateBypassOk || riseHold
                if (boostActive && !tier3TimeAllowed) {
                    consoleError.add("Tier 3 UAM Boost blocked outside 09:00-21:00 (local hour $tier3LocalHour)")
                    rT.reason.append("Tier 3 blocked outside 09:00-21:00; ")
                }
                if (boostActive && daytimeGateBypassOk && tier3LocalHour !in 9 until 21) {
                    consoleError.add("Tier 3 UAM Boost day window bypassed (pod <2h and BG > 9.0, or recent Usual2forTH rise)")
                    rT.reason.append("T3anyTime new-pod>9 or Usual2forTH; ")
                }
                if (boostActive && tier3TimeAllowed) {
                    // Per-SMB size cap: min(boost_bolus_cap setting, 1.0U at max_iob 9.5).
                    // 1/9.5 = 10.526...% (not 10.4%: that is 0.988U and floors to 0.95 at 0.05U steps).
                    // ApsAutoIsfUamBoostUnrestrictedEnabled (List 2 5.230, default off) skips that
                    // 9.5 cap, the 20-min/SMBdel>0.50 cuts, and the percent IOB gate -- compare only.
                    val t3Unrestricted = preferences.get(BooleanKey.ApsAutoIsfUamBoostUnrestrictedEnabled)
                    if (t3Unrestricted) rT.reason.append("T3 unrestricted (compare); ")
                    // Morning cap (2026-12-15, per explicit request): see morningBoostCapU. While it holds, the boost is at most that
                    // share of max IOB, and boost_max and the boost IOB ceiling do not apply, also when they are lower.
                    val tier3Local = Instant.ofEpochMilli(systemTime).atZone(AppTimeZone.current())
                    val morningCap = morningBoostCapU(tier3Local.hour * 60 + tier3Local.minute, noStepsSince3Am, bg, profile.max_iob)
                    if (morningCap != null) rT.reason.append("AMcap ${(MORNING_BOOST_MAX_IOB_SHARE * 100).toInt()}% max IOB ${round(morningCap, 2)}U (no steps since 03:00, BG <= 7.5); ")
                    val boostCeilingsOff = t3Unrestricted || morningCap != null
                    val boost_max = morningCap ?: if (t3Unrestricted) profile.boost_max else min(profile.boost_max, profile.max_iob / 9.5)
                    val boostMaxIOBPercent = profile.boostMaxIOBPercent
                    val boostMaxIOB = profile.max_iob * boostMaxIOBPercent / 100.0
                    val boostIobAllowance = (boostMaxIOB - iob_data.iob).coerceAtLeast(0.0)
                    val boost_scale = profile.boost_scale * (profile_percentage / 100.0)
                    var boostInsulinReq = basal
                    val insulinDivisor = 100.0 / profile.Boost_InsulinReq
                    // UKFboost branch: run the literal, unmodified reference Tier 3 alongside our own
                    // adapted version every cycle boost is active and in its time window -- independent
                    // of whether OUR (narrower, bg_acce/stacking-gated) entry condition below also
                    // passes, for a genuine side-by-side read. See tier3BoostReferenceComparison()'s own
                    // doc comment for what it does and does not carry over from the reference.
                    val tier3ReferenceResult = tier3BoostReferenceComparison(
                        rT = rT,
                        glucose_status = glucose_status,
                        iob_data = iob_data,
                        meal_data = meal_data,
                        boostActive = boostActive,
                        boost_scale = boost_scale,
                        boostMaxIOB = boostMaxIOB,
                        boost_max = boost_max,
                        eventualBG = eventualBG,
                        target_bg = target_bg,
                        bg = bg,
                        insulinReq = insulinReq,
                        basal = basal,
                        insulinDivisor = insulinDivisor,
                        insulinReqPCTInitial = insulinDivisor,
                        recentLowBG = recentLowBG,
                        bg_acce = bg_acce,
                        systemTime = systemTime,
                        roundSMBTo = roundSMBTo
                    )
                    consoleError.add("[Tier3Ref] result this cycle: $tier3ReferenceResult")

                    // T3AcceISF observation block removed 2026-08-27 per explicit instruction (no longer
                    // wanted) -- see acceIsfValue's own doc comment above for what it used to feed.

                    // ----- Tier 3: UAM Boost -----
                    // Own entry gate (delta>=5, shortAvgDelta>=3, uamBoost1/uamBoost2 ratios, then
                    // bg_acce added 2026-08-23) removed entirely 2026-08-24 and replaced with
                    // bmildBasicCriteriaMet, for two compounding reasons found against real 24 Aug data:
                    //
                    // 1. The uamBoost1/uamBoost2 ratios are unstable near a small SDelta/LDelta
                    //    denominator (the failure mode of a 23 Aug real firing: 09:32-34am, IOB already
                    //    2.0-2.6U, delivered 0.30+0.25+0.10U on a secondary 8.3->8.5mmol wobble after the
                    //    real peak had already passed).
                    // 2. bg_acce (added to try to fix #1) never once cleared its own 5.4-raw bar across
                    //    45 genuine reference-confirmed firing opportunities on 24 Aug (max observed
                    //    4.68), while the unmodified reference implementation (no acceleration requirement
                    //    at all) fired repeatedly on the same data. This is structural, not a mistuned
                    //    number: bg_acce (a second derivative) provably peaks BEFORE Delta (a first
                    //    derivative) reaches its own bar, for any smoothly accelerating rise -- confirmed
                    //    minute-by-minute (bg_acce peaked at 7.79 one cycle before Delta cleared 5mg/dL,
                    //    already back under 5.4 by the time it did). Requiring both simultaneously asks
                    //    for peak velocity and peak acceleration on the same cycle, which the rise's own
                    //    shape makes close to impossible.
                    //
                    // Rather than retune yet another number (e.g. against acce_ISF/autoIsfValues.acceIsf,
                    // which does track better but is still one more parameter to calibrate), Tier 3's
                    // trigger is now BolusGivenMild's OWN entry gate -- delta/ratio thresholds, IOB
                    // ceiling, 10-min throttle, sub-7.5mmol guard, movement guard,
                    // cross-cooldown with bg3 -- a gate already relied on successfully, on real pumps,
                    // with no acceleration term of its own (see bmildBasicCriteriaMet()'s own doc
                    // comment, OpenAPSAutoISFPlugin.kt) -- PLUS, as of 2026-09-01, BolusGiven bg3's own
                    // rise gate (bg3BasicCriteriaMet) as a second trigger for the stronger delivery-driven
                    // rise that bg3 already owns. Tier 3 runs wherever ApsAutoIsfUamBoostEnabled is
                    // set (no pump-type gate any more -- boostActive is just that preference), and can only
                    // ever RAISE the ordinary SMB, never lower it -- see the max() comparison just below
                    // this gate. 2026-09-21: also skipped while last UamBst was <20 min or live SMBdel
                    // > 0.50; T3 does not write SMBdel. Candidate compounding is path-specific: BMild-only restores the original
                    // preBoostMicroBolus * boost_scale multiply; the bg3 path keeps the 2026-09-01
                    // independent candidate (no multiply) so BolusGiven's own delivery-ratio boost is not
                    // then scaled again.
                    //
                    // The IOB/boost_scale/bg/boostIobAllowance checks remain: these guard the SIZE of the
                    // boost itself (don't oversize even when triggered), not whether a rise is genuine --
                    // that question is now bmildBasicCriteriaMet / bg3BasicCriteriaMet's.
                    //
                    // Fixed 2026-08-26: eventualBG > target_bg and insulinReq > 0 REMOVED. Real 26 Aug data
                    // showed these two were never redundant-but-harmless the way the sizing checks are --
                    // they check a fundamentally different, IOB-discounted forward-looking prediction, and
                    // that prediction systematically disagrees with bmildBasicCriteriaMet's own immediate
                    // rise-detection at exactly the moments that matter. Confirmed at two real, independent
                    // BMild firings the same day: 09:55 (bg=145 rising, insulinReq=0.0, eventualBG=86 <
                    // target=90) and 10:50 (bg=173 rising sharply, insulinReq=0.0, eventualBG=39 -- an
                    // existing 3.12U IOB made the forward projection predict a LOW, not a continued rise).
                    // With meaningful IOB already on board -- routine during a real rise -- the forward
                    // projection routinely says "no more insulin needed" the instant BMild's own immediate
                    // signal says the opposite, so the combined gate below never once fired across a full
                    // day of real data despite BMild itself firing 20+ times. These two conditions were
                    // load-bearing safety back when Tier 3 had no rise-confirmation of its own; now that
                    // bmildBasicCriteriaMet supplies that (on real pumps, already relied on for its own
                    // dosing), keeping them just made the combined path unreachable rather than adding
                    // real protection.
                    // 2026-10-08, per explicit request: the BG floor is the CURRENT SMB offset (targetBgOffset), not a fixed number. A 6.5
                    // mmol floor was added and withdrawn the same day. BMild and Tier 3 respect the offset like every other SMB
                    // (MildOffsetZero off, no offset-band exemption), and their rise tests no longer count temp-basal IOB.
                    if (boostActive && (bmildBasicCriteriaMet || bg3BasicCriteriaMet) &&
                        boost_scale < 3 && bg >= targetBgOffset &&
                        (riseHold || boostCeilingsOff || (iob_data.iob < boostMaxIOB && boostIobAllowance > 0.0))) {
                        // 2026-09-21: T3-only skips. BMild/bg3 still run this cycle (SMBdel/TT unchanged).
                        // uamBoostRecent is false on the firing cycle (markRun is after determine_basal).
                        val liveSmbDel = profile.smb_delivery_ratio
                        if (fastCarbsRecent) {
                            // The person said in the calculator that these were very fast carbs, so the rise is known about and
                            // already bolused for. No boost goes on top of it; unrestricted and riseHold do not open this one.
                            consoleError.add("Tier 3 UAM Boost skipped: very fast carbs less than $FAST_CARBS_BLOCK_MINUTES min ago")
                            rT.reason.append("T3skip fast carbs <${FAST_CARBS_BLOCK_MINUTES}min; ")
                        } else if (!riseHold && !t3Unrestricted && uamBoostRecent) {
                            consoleError.add("Tier 3 UAM Boost skipped: last UamBst <20 min")
                            rT.reason.append("T3skip<20min; ")
                        } else if (!riseHold && !t3Unrestricted && liveSmbDel > 0.50) {
                            consoleError.add("Tier 3 UAM Boost skipped: SMBdel ${round(liveSmbDel, 2)} > 0.50")
                            rT.reason.append("T3skip SMBdel>${round(liveSmbDel, 2)}; ")
                        } else {

                        val preBoostMicroBolus = microBolus
                        boostInsulinReq = min(boost_scale * boostInsulinReq, boost_max)
                        // Investigated 2026-08-23 whether the reference Boost-in-AAPS_3.4 project's
                        // "delta_accl > 1 -> insulinReqPCT = insulinDivisor" (Tier 3, DetermineBasalBoost.kt)
                        // had anything worth porting here. It doesn't, on its own: in that project
                        // insulinReqPCT defaults to 100/Boost_InsulinReq -- exactly what insulinDivisor
                        // already is here -- and that line only ever does anything when paired with a
                        // separate BG-distance-from-180 sliding-scale divisor feature
                        // (enableBoostPercentScale/boost_percent_scale) that this fork doesn't have; with
                        // that feature absent (as here), the reference's own insulinDivisor already equals
                        // insulinReqPCT unconditionally, making the delta_accl check a no-op. Percent-scale
                        // deemed not relevant to Tier 3 here, so left back at its original always-on form
                        // rather than porting that whole separate feature just to make the check meaningful.
                        val baselineRatioCandidate = min(insulinReq / insulinDivisor, boost_max)
                        val boostedUsualSmbCandidate = min(preBoostMicroBolus * boost_scale, boost_max)
                        val firstRiseCandidate = if (firstRiseBoost) min(insulinReq * FIRST_RISE_BOOST_SHARE, boost_max) else 0.0
                        // BMild-only: restore the original multiplied candidate (preBoostMicroBolus *
                        // boost_scale) to the max() set -- that was the live strength until 2026-09-01
                        // dropped it to stop compounding BMild's +0.15 delivery-ratio boost with boost_scale.
                        // bg3 path (and any same-cycle overlap, which the cross-cooldown should prevent):
                        // keep the independent candidate, no multiply -- BolusGiven bg3 already writes its
                        // own milder delivery-ratio boost (mildBase+0.03), and compounding that with
                        // boost_scale is the combination this split exists to avoid.
                        val includeMultipliedUsual = bmildBasicCriteriaMet && !bg3BasicCriteriaMet
                        // BMild-only: 1.2 × basal × scale (the usual ~1.15 floor at 0.40 U/h basal).
                        // Does not change BMild's own SMBdel or ordinary SMB. bg3 keeps unscaled C.
                        val basalScaleCandidate = if (includeMultipliedUsual)
                            min(1.2 * boostInsulinReq, boost_max)
                        else
                            boostInsulinReq
                        val tier3Uncapped = if (includeMultipliedUsual)
                            max(firstRiseCandidate, max(basalScaleCandidate, max(boostedUsualSmbCandidate, baselineRatioCandidate)))
                        else
                            max(firstRiseCandidate, max(basalScaleCandidate, baselineRatioCandidate))
                        // The insulin need ceiling (see TIER3_INSULIN_REQ_MULTIPLE) applies always, also while the other
                        // ceilings are off, because it is the one check that reads the actual need.
                        val tier3NeedCap = TIER3_INSULIN_REQ_MULTIPLE * insulinReq
                        val tier3NeedCapped = min(tier3Uncapped, tier3NeedCap)
                        val tier3Candidate = if (boostCeilingsOff) tier3NeedCapped else min(tier3NeedCapped, boostIobAllowance)
                        val roundedTier3Candidate = Math.floor(tier3Candidate * roundSMBTo) / roundSMBTo
                        // Added 2026-08-25: unconditional diagnostic, logged every cycle this block runs
                        // (i.e. every BMild or bg3 firing whose safety numerics also passed) regardless of
                        // win/lose -- same reasoning as the SensorAge block's own "SensorAge check" line.
                        // Before this, the candidate-vs-Bmild comparison was only ever logged inside the
                        // win branch just below, so a losing cycle left no record of HOW close it came --
                        // confirmed 25 Aug real data: Tier 3 lost all 8 of that day's Bmild firings, 5 of
                        // which the unmodified reference implementation would have fired on, with no
                        // margin visible in the export either way.
                        consoleError.add(
                            "Tier3-vs-Bmild: candidate=${round(roundedTier3Candidate, 2)}U vs ordinary(preBoost)=${round(preBoostMicroBolus, 2)}U " +
                                "(margin=${round(roundedTier3Candidate - preBoostMicroBolus, 2)}U, ${if (roundedTier3Candidate > preBoostMicroBolus) "WON" else "lost"}) " +
                                "BMild=$bmildBasicCriteriaMet bg3=$bg3BasicCriteriaMet multipliedUsual=$includeMultipliedUsual " +
                                "boostInsulinReq=${round(basalScaleCandidate, 2)} baselineRatio=${round(baselineRatioCandidate, 2)} boostedUsualSmb=${round(boostedUsualSmbCandidate, 2)} " +
                                "boostIobAllowance=${round(boostIobAllowance, 2)} boost_scale=${round(boost_scale, 2)} " +
                                "needCap=${round(tier3NeedCap, 2)} (${TIER3_INSULIN_REQ_MULTIPLE.toInt()}x InsReq ${round(insulinReq, 2)})"
                        )
                        if (roundedTier3Candidate > preBoostMicroBolus) {
                            microBolus = roundedTier3Candidate
                            uamBoostEnhancedCandidateThisCycle = true
                            uamBoostFinalIobAllowanceThisCycle = if (boostCeilingsOff) null else boostIobAllowance
                            consoleError.add(">>> TIER 3: UAM Boost candidate <<<")
                            consoleError.add("Tier 3 usual SMB ${round(preBoostMicroBolus, 2)}U x scale ${round(boost_scale, 2)} = ${round(boostedUsualSmbCandidate, 2)}U before Tier 3 ceilings")
                            consoleError.add("Tier 3 SMB candidate ${round(microBolus, 2)}U vs ordinary ${round(preBoostMicroBolus, 2)}U; IOB ${round(iob_data.iob, 2)}U + allowance ${round(boostIobAllowance, 2)}U under ${round(boostMaxIOBPercent, 1)}% max_iob ceiling ${round(boostMaxIOB, 2)}U")
                            rT.reason.append("UAM Boost candidate ${round(preBoostMicroBolus, 2)} -> ${round(microBolus, 2)}U; IOB ceiling ${round(boostMaxIOBPercent, 1)}%=${round(boostMaxIOB, 2)}U; ")
                            if (tier3NeedCap < tier3Uncapped) {
                                rT.reason.append("T3 need cap ${TIER3_INSULIN_REQ_MULTIPLE.toInt()}x InsReq ${round(tier3NeedCap, 2)}U; ")
                                consoleError.add("Tier 3 need cap: ${round(tier3Uncapped, 2)}U -> ${round(tier3NeedCap, 2)}U (${TIER3_INSULIN_REQ_MULTIPLE.toInt()}x insulinReq ${round(insulinReq, 2)}U)")
                            }
                            if (firstRiseBoost) {
                                t3FirstRiseThisCycle = true
                                rT.reason.append("UamBst1st ${(FIRST_RISE_BOOST_SHARE * 100).toInt()}% InsReq ${round(firstRiseCandidate, 2)}U, stack trim and 30/10min caps off; ")
                            }
                            if (microBolus > TIER3_STEP_CUT_ABOVE_U && tier3StepDoseFactor < 1.0) {
                                val preStepCut = microBolus
                                microBolus = max(preBoostMicroBolus, Math.floor(microBolus * tier3StepDoseFactor * roundSMBTo) / roundSMBTo)
                                stepCutDirect += (preStepCut - microBolus).coerceAtLeast(0.0)
                                consoleError.add("Tier 3 over ${TIER3_STEP_CUT_ABOVE_U}U while walking: ${round(preStepCut, 2)} x ${tier3StepDoseFactor} -> ${round(microBolus, 2)}U")
                                rT.reason.append("Tier3 walking x$tier3StepDoseFactor: ${round(preStepCut, 2)} -> ${round(microBolus, 2)}U; ")
                            }
                        }
                        if (tier3WalkingFactor > 0.0 && tier3WalkingFactor < 1.0) {
                            // Steps arrow: the same candidate at the scale before steps halved it
                            val stepFreeScale = boost_scale / tier3WalkingFactor
                            val altBoostReq = min(stepFreeScale * basal, boost_max)
                            val altBoostedUsual = min(preBoostMicroBolus * stepFreeScale, boost_max)
                            val altBasalScale = if (includeMultipliedUsual) min(1.2 * altBoostReq, boost_max) else altBoostReq
                            val altUncapped = if (includeMultipliedUsual) max(firstRiseCandidate, max(altBasalScale, max(altBoostedUsual, baselineRatioCandidate)))
                            else max(firstRiseCandidate, max(altBasalScale, baselineRatioCandidate))
                            val altNeedCapped = min(altUncapped, tier3NeedCap)
                            val altCandidate = Math.floor((if (boostCeilingsOff) altNeedCapped else min(altNeedCapped, boostIobAllowance)) * roundSMBTo) / roundSMBTo
                            stepCutDirect += (altCandidate - max(roundedTier3Candidate, preBoostMicroBolus)).coerceAtLeast(0.0)
                        }
                        // Fast-carb rebound protection (ported 2026-08-24 from tier3BoostReferenceComparison(),
                        // recomputed here since fastCarbRebound/fastCarbScale are locals of that function).
                        // Was observation-only until Level 1 was activated 2026-09-08 at explicit request:
                        // the scale now actually reduces the Tier 3 SMB. Applied ONLY when Tier 3 raised the
                        // SMB this cycle (uamBoostEnhancedCandidateThisCycle) -- scaling an unchanged ordinary
                        // SMB here would be a silent extra cut on a path Tier 3 never touched; the base/
                        // FastRise SMB path is instead covered by the recent-low rebound guard further down
                        // (search "recent-low rebound guard"). Still also sets the flag so OpenAPSAutoISFPlugin.kt
                        // writes its CarePortal note.
                        val obsLowTriggered = recentLowBG < 100.0
                        val obsReversalScore = if (glucose_status.longAvgDelta < 0 && glucose_status.delta > 0)
                            glucose_status.delta * abs(glucose_status.longAvgDelta) else 0.0
                        val obsReversalTriggered = obsReversalScore > 30.0
                        val obsFastCarbConditions = (obsLowTriggered || obsReversalTriggered) && meal_data.mealCOB == 0.0 && bg_acce > 0.90 * 18
                        if (!riseHold && obsFastCarbConditions && bg < 170.0) {
                            if (glucose_status.delta > 15 && bg > target_bg + 20) {
                                consoleError.add("[Tier3FastCarb] conditions met but velocity override: delta ${round(glucose_status.delta, 1)} > 15, BG $bg > target+20 -- treating as genuine spike, no rebound")
                            } else {
                                val obsFastCarbScale = if (bg < 120.0) 0.3 else 0.3 + 0.7 * (bg - 120.0) / 50.0
                                tier3FastCarbReboundObservedThisCycle = true
                                val obsTrigger = when {
                                    obsLowTriggered && obsReversalTriggered -> "low ${round(recentLowBG, 0)} rev ${round(obsReversalScore, 0)}"
                                    obsLowTriggered -> "low ${round(recentLowBG, 0)}"
                                    else -> "rev ${round(obsReversalScore, 0)}"
                                }
                                if (uamBoostEnhancedCandidateThisCycle && microBolus > 0.0) {
                                    val preFastCarbSmb = microBolus
                                    microBolus = Math.floor(microBolus * obsFastCarbScale * roundSMBTo) / roundSMBTo
                                    consoleError.add("[Tier3FastCarb] rebound ($obsTrigger, bg_acce ${round(bg_acce, 1)}): Tier 3 SMB ${round(preFastCarbSmb, 2)} -> ${round(microBolus, 2)} (${round(obsFastCarbScale * 100, 0)}%)")
                                    rT.reason.append("[Tier3FastCarb] rebound ($obsTrigger): Tier 3 SMB ${round(preFastCarbSmb, 2)} -> ${round(microBolus, 2)} (${round(obsFastCarbScale * 100, 0)}%); ")
                                } else {
                                    consoleError.add("[Tier3FastCarb] rebound detected ($obsTrigger, bg_acce ${round(bg_acce, 1)}): scale ${round(obsFastCarbScale * 100, 0)}% -- Tier 3 did not raise SMB this cycle, nothing to scale")
                                    rT.reason.append("[Tier3FastCarb] rebound observed (Tier 3 not active this cycle); ")
                                }
                            }
                        }
                        }
                    }
                }

                val libreActive = (glucose_status as? GlucoseStatusAutoIsf)?.libreActive == true
                // LoReb's own lookback: 30 min during a confirmed rising recovery (BG>6.0 and
                // Delta/SDelta>0.10), otherwise 60. A genuine AlarmHypo1/2 must have fired inside that
                // exact window. This uses its dedicated persisted timestamp, not AlarmRecent or a
                // minimum stored BGL. FastRise brake tiers stay off only while the same LoReb
                // predicates are active.
                val loRebMinutes = loRebLookbackMinutes(bg, glucose_status.delta, glucose_status.shortAvgDelta)
                val loRebAlarmAgeMs = systemTime - lastAlarmHypoAt
                val loRebRecentAlarm = lastAlarmHypoAt > 0L &&
                    loRebAlarmAgeMs >= 0L &&
                    loRebAlarmAgeMs <= loRebMinutes * 60_000L
                val loRebUciGrams = if (csf > 0.0) uci / csf else 0.0
                val loRebCarbRebound = loRebRecentAlarm && (COB > 0.0 || loRebUciGrams >= 0.3)
                // Evidence-derived from 21 Sep's post-AlarmHypo rise: first simultaneous crossing was
                // Delta 0.42 / SDelta 0.31 mmol at 08:19, 28 min after AlarmHypo1. The initially
                // proposed 0.6 Delta bar would have missed the entire real rise (peak Delta 0.55).
                val loRebArtifactRebound = loRebRecentAlarm
                    && COB == 0.0
                    && glucose_status.delta > 0.40 * 18.0
                    && glucose_status.shortAvgDelta > 0.30 * 18.0
                    && bg < 9.4 * 18.0
                val loRebWindowActive = recentLowReboundGuardEnabled && (loRebCarbRebound || loRebArtifactRebound)
                // Test toggle (2026-09-20, ApsAutoIsfFastRiseEnabled; Settings + List 2 5.226): gates the three Libre
                // FAST RISE size-tier conditions below (main tier cascade, early-rise tier, higher-BG tier). Off skips
                // just those; sensor-glitch guards, the early-AM/twilight limits, the late FastRise taper and the
                // cumulative SMB cap are untouched.
                val fastRiseTiersEnabled = preferences.get(BooleanKey.ApsAutoIsfFastRiseEnabled) && !loRebWindowActive
                if (!preferences.get(BooleanKey.ApsAutoIsfFastRiseEnabled)) rT.reason.append("FastRise tiers OFF (test) ")
                else if (loRebWindowActive) rT.reason.append("FastRise tiers OFF (LoReb ${loRebMinutes}min) ")
                val LibreTrue = if (libreActive) 1.0 else 1.0

                val high_SMB2 = profile.smb_delivery_ratio_max
                val bg_range_SMB = profile.smb_delivery_ratio_bg_range
                val delivery_ratio = profile.smb_delivery_ratio
                rT.reason.append("TDDfactor = ${round(TDDfactor, 2)} high_SMB= ${round(high_SMB2, 2)} ")
                rT.reason.append("TDDfactor= ${round(TDDfactor, 2)} high_SMB= ${round(high_SMB2, 2)} ")
                var ThresholForFastRise = TDDfactor * 0.030 * profile.max_iob
                ThresholForFastRise = round(ThresholForFastRise, 2)
                consoleError.add("Delta threshold TDDfactor * 0.030 * profile.max_iob = (${round(TDDfactor, 2)} * 0.030 * ${round(profile.max_iob, 2)})= ${round(ThresholForFastRise, 2)} ")
                rT.reason.append("Delta threshold TDDfactor * 0.030 * profile.max_iob = (${round(TDDfactor, 2)} * 0.030 * ${round(profile.max_iob, 2)})= ${round(ThresholForFastRise, 2)} ")

                // Anti-stacking: if SMBs have averaged <=70s apart over the last 5 min, trim the SMB to
                // 90% BEFORE the fast-rise caps below. Deliberately before the caps: the x0.9 may drop
                // microBolus under ThresholForFastRise so only the 0.9 bites; but if it's still above the
                // threshold ("still high") the fast-rise multiplier also fires — so the extra shrink only
                // compounds when still high. Default smbInt5Sec (9999) = no stacking → no-op.
                //
                // The trim itself resets every 10 minutes, tracked from the CURRENT stack's own start
                // (ApsAutoIsfSmbStackStart), not fixed clock times -- same elapsed-time-since-started
                // pattern as the rest of this file's readyToRun()-style throttles. Previously this was a
                // continuously-sliding 5-min lookback with no concept of "stack age" at all: it just kept
                // re-applying x0.9 every cycle for as long as recent SMBs stayed <=70s apart, with no
                // reset point, so a sustained rapid-fire sequence stayed trimmed indefinitely.
                if (smbInt5Sec <= 70.0 && microBolus > 0.0) {
                    val stackStart = preferences.get(LongKey.ApsAutoIsfSmbStackStart)
                    val nowMs = System.currentTimeMillis()
                    if (stackStart == 0L || nowMs - stackStart >= 10 * 60 * 1000L) {
                        // No active stack, or the previous stack's 10min window has elapsed -- start a
                        // fresh one and let this SMB through at full size; the trim resumes on the next
                        // stacking cycle within this new window.
                        preferences.put(LongKey.ApsAutoIsfSmbStackStart, nowMs)
                        consoleError.add("SMB stacking: avg gap ${round(smbInt5Sec, 0)}s <=70 -> new 10min stack window started, full size this cycle ")
                        rT.reason.append("SMB stacking <=70s: new 10min stack window, full size ")
                    } else {
                        // Two tiers. Below 0.35*max_iob the original flat x0.9 is kept unchanged -- brief
                        // stacking at modest IOB was never the problem, and weakening nothing keeps this
                        // change purely additive. At or above 0.35*max_iob (~3.3U at max_iob 9.5) the trim
                        // escalates with stack age instead.
                        //
                        // Measured against a real failure (27 Jul 2026, 21:50-21:59): nine SMBs ~60s apart
                        // delivered ~1.55U and took IOB 3.02 -> 4.55 while this guard was active the whole
                        // time. x0.9 cannot bite against a sustained sequence -- it just shaves each of
                        // nine deliveries by a tenth. Escalation targets exactly that shape: a brief burst
                        // is barely touched, a run that keeps going gets progressively choked, and the IOB
                        // gate means it only engages once there is already enough on board to matter.
                        // 25% base, +10% per completed 3-min block, capped at 55% so this always remains a
                        // trim rather than a silent block (a hard zero would be indistinguishable in the
                        // logs from "no SMB was wanted"). Over the 10-min window: x0.75 (0-3min) -> x0.65
                        // (3-6) -> x0.55 (6-9) -> x0.45 (9-10); then the window resets and the next stack
                        // starts at full size again, unchanged from before.
                        // 4-MINUTE GRACE before any escalation. Measured justification: across recent
                        // exports 73% of all SMBi5 readings are <=70s (median 61s, min 50s), because at
                        // 1-minute sensor readings ~60s between SMBs IS the normal maximum rate -- one per
                        // reading. The <=70s entry test was calibrated when readings arrived every ~2min,
                        // where a 60s gap really did mean rapid-fire; it now fires during ordinary
                        // operation. Escalating straight from window start would therefore have run
                        // 25->55% almost continuously above the IOB gate, suppressing normal post-meal
                        // dosing -- the same failure inverted. At 1-min cadence interval can no longer
                        // distinguish "9 SMBs in 9 min" from "2 SMBs in 2 min" (both average ~60s), so
                        // DURATION is the only usable discriminator, which is what the grace encodes.
                        //
                        // Within the grace the pre-existing flat 10% still applies, so this change is
                        // purely additive -- it is never weaker than the previous behaviour at any stack
                        // age, it only adds bite to runs that genuinely persist. After the grace: 25%,
                        // +10% per completed 2-min block, capped at 45% by the 10-min window itself.
                        // Against 27 Jul 2026 that engages from ~21:54, covering the worst five minutes
                        // (~1.10U of the 1.55U burst) while leaving ordinary 2-3 SMB sequences untouched.
                        // IOB gate is TIME-OF-DAY dependent. 0.35 was calibrated against 27 Jul 2026, an
                        // evening episode where IOB reached 4.5U with carbs on board -- the wrong context
                        // for overnight. On 6->7 Aug two overnight bursts (23:10-23:18: IOB 0.36 -> 2.00;
                        // 01:08-01:15: 1.43 -> 2.71) drove BGL from 8.6 to a sustained 3.5, and NEITHER
                        // reached 0.35*max_iob (3.33U at max_iob 9.5), so the escalation never engaged and
                        // only the flat 10% applied. With COB at 0 overnight there is nothing for that IOB
                        // to cover, so the level that warrants a brake is far lower: 0.15*max_iob (~1.43U)
                        // engages part-way through the first of those bursts and from the outset of the
                        // second. Window 22:00-08:00 -- starts at 22:00 rather than midnight because the
                        // 23:10 burst would otherwise be missed.
                        val stackAgeMin = (nowMs - stackStart) / 60000.0
                        val stackGraceMin = 4.0
                        val overnightStackWindow = nowHour >= 22 || nowHour < 8
                        val stackIobGateFraction = if (overnightStackWindow) 0.15 else 0.35
                        val highIobStack = IOB >= stackIobGateFraction * profile.max_iob
                        val trimFraction = if (highIobStack && stackAgeMin >= stackGraceMin)
                            (0.25 + 0.10 * ((stackAgeMin - stackGraceMin) / 2.0).toInt()).coerceAtMost(0.45)
                        else 0.10
                        if (t3FirstRiseThisCycle) {
                            rT.reason.append("SMB stacking <=70s: UamBst1st, not trimmed ")
                        } else {
                            microBolus *= (1.0 - trimFraction)
                            consoleError.add("SMB stacking: avg gap ${round(smbInt5Sec, 0)}s <=70 -> microBolus x${round(1.0 - trimFraction, 2)} = ${round(microBolus, 2)} (stack age ${round(stackAgeMin, 1)}min, trim ${round(trimFraction * 100, 0)}%, IOB ${round(IOB, 2)} vs gate ${round(stackIobGateFraction * profile.max_iob, 2)} @${if (overnightStackWindow) "night" else "day"}) ")
                            rT.reason.append("SMB stacking <=70s: microBolus x${round(1.0 - trimFraction, 2)} (age ${round(stackAgeMin, 1)}min, IOB ${round(IOB, 2)}) = ${round(microBolus, 2)} ")
                        }
                    }
                } else if (preferences.get(LongKey.ApsAutoIsfSmbStackStart) != 0L) {
                    // Stacking has genuinely stopped (avg gap back above 70s) -- clear the marker so a
                    // later rapid-fire sequence starts a brand new stack instead of inheriting whatever
                    // was left of the old window.
                    preferences.put(LongKey.ApsAutoIsfSmbStackStart, 0L)
                }

                // Snapshot the full (uncapped) SMB. When the profile is boosted (>100%) all the fast-rise
                // size-reduction/cap blocks below are undone at the end so a boost delivers full SMBs.
                val microBolusFullUncapped = microBolus
                // Step cuts taken before this snapshot stay; the ones after it go back with a boost restore below
                val stepCutBeforeFastRise = stepCutDirect

                // Slope-compensated shadows of Delta/SDelta/LDelta, scoped by Kotlin variable shadowing to
                // ONLY this if/else-if cascade (SHOWER/TWILIGHT through the "DEFAULT: NO SMB SIZE CHANGE"
                // branch below, ending where the cascade's own enclosing brace closes, just before "HIGH
                // STEPS: SMB SIZE CHANGE" resumes using the real, uncompensated Delta/SDelta) -- see
                // fastRiseSlopeCompensationRatio's doc comment on the function signature for the full
                // rationale. Every bare Delta/SDelta/LDelta reference inside this cascade already
                // transparently picks these up; nothing else in the cascade's own gates needed to change.
                @Suppress("NAME_SHADOWING") val Delta = Delta / fastRiseSlopeCompensationRatio
                @Suppress("NAME_SHADOWING") val SDelta = SDelta / fastRiseSlopeCompensationRatio
                @Suppress("NAME_SHADOWING") val LDelta = LDelta / fastRiseSlopeCompensationRatio

// =====================================================
// SHOWER / TWILIGHT AM PROTECTION
// =====================================================
                // IOB ceiling was 0.075*max_iob (~0.71U at 9.5). 6 Sep 2026 08:26 Shwr12: 0.40U
                // SMB in 3 min, then this hard-zeroed at IOB 0.68-0.79 while Req stayed 1.6-2.1
                // and BGL 6.3→8.7. Same 0.71 wall on 30 Aug (IOB 0.89, SMB 0). Lift to 0.09
                // (~0.86U, +0.14U) — still well under Shower12's 12% iobTH (~1.14U). Per-SMB
                // 0.04 and the early-AM 0.8x gate at IOB>0.075 stay; those were not the bind.
                val iobTHvirtualHARDshower = 0.09 * profile.max_iob
                // 2026-11-19, per explicit request: both shower branches only in the 15 minutes after a Shwr12 note. Before
                // this they ran on every fast morning rise under 8.0 with no shower at all (Live 19 Nov 09:34-09:40: SMBs cut
                // to 0.05 U and then 0 while BG rose 6.9 -> 8.0). Without a shower the chain goes on to the glitch throttle.
                val afterShower = showerMinutesAgo?.let { it <= 15 } == true
                if (afterShower && ((nowHour >= 5) && (nowHour < 10)) &&
                    bg <= 8.0 * 18 &&
                    (Steps60M ?: 0) < 10 &&
                    COB <= 0 &&
                    !profile.temptargetSet &&
                    Delta >= 0.25 * 18 &&
                    SDelta >= 0.1 * 18 &&
                    iobThUser < 71 &&
                    rawDelta5Mgdl >= 0.25 * 18 && aapsDelta1Mgdl >= 0.25 * 18
                ) {
                    val microBolus1 = microBolus
                    if (microBolus > 0.04 * profile.max_iob) {
                        microBolus = 0.04* profile.max_iob
                        rT.reason.append("microBolus fast rise 0.413 capped 0.02 * profile.max_iob = ${round(microBolus, 2)} ")
                    }
                    if (microBolus + IOB > iobTHvirtualHARDshower) {
                        microBolus = iobTHvirtualHARDshower - IOB
                        rT.reason.append("microBolus = iobTHvirtualHARDshower - IOB ; iobThUser ${iobThUser} IOB ${round(IOB, 2)} ")
                        rT.reason.append("microBolus + IOB ov iobTHvirtualHARD fast rise 0.714 shower = ${round(microBolus - microBolus1, 2)} diff = ")
                    }
                    stepCutDirect += (microBolus1 - microBolus.coerceAtLeast(0.0)).coerceAtLeast(0.0)
                } else if (afterShower && ((nowHour >= 5) && (nowHour < 10)) &&
                    bg <= 8.0 * 18 &&
                    (Steps60M ?: 0) < 100 &&
                    COB <= 0 &&
                    !profile.temptargetSet &&
                    Delta >= 0.35 * 18 &&
                    SDelta >= 0.15 * 18 &&
                    iobThUser < 71 &&
                    rawDelta5Mgdl >= 0.35 * 18 && aapsDelta1Mgdl >= 0.35 * 18
                ) {
                    val microBolus1 = microBolus
                    if (microBolus > 0.04 * profile.max_iob) {
                        microBolus = 0.04 * profile.max_iob
                        rT.reason.append("microBolus capped fast rise 0.415 0.02 * profile.max_iob = ${round(microBolus, 2)} ")
                    }
                    if (microBolus + IOB > iobTHvirtualHARDshower) {
                        microBolus = iobTHvirtualHARDshower - IOB
                        rT.reason.append("microBolus = iobTHvirtualHARDshower - IOB ; iobThUser ${iobThUser} IOB ${round(IOB, 2)} ")
                        rT.reason.append("microBolus + IOB ov iobTHvirtualHARD fast rise 0.716 shower = ${round(microBolus - microBolus1, 2)} diff  ")
                    }
                    stepCutDirect += (microBolus1 - microBolus.coerceAtLeast(0.0)).coerceAtLeast(0.0)
                    rT.reason.append(" CHANGED SIZE for shower time ")
// =====================================================
// LOW IOB ACCELERATION GLITCH THROTTLE
// =====================================================
                } else if (
                    bg_acce > 0.30 * 18 &&
                    Delta >= 0.50 * 18 &&
                    IOB < 0.70
                ) {
                    microBolus = microBolus * 0.7
                    rT.reason.append("microBolus = microBolus * 0.7 ; microBolus = ${round(microBolus, 2)} ")
                    rT.reason.append(" CHANGED SIZE 0.712 fast rise 0.712 for low IOB accel glitch ")
// =====================================================
// SENSOR GLITCH / SWING DAMPING
// =====================================================
                } else if (Delta >= 0.40 * 18 &&
                    SDelta <= 0.5 * Delta &&
                    LDelta <= 0.10 * Delta &&
                    COB <= 20 &&
                    bg < 10.0 * 18
                ) {
                    microBolus = microBolus * 0.5
                    rT.reason.append("microBolus = microBolus * 0.5 ; microBolus = ${round(microBolus, 2)} ")
                    rT.reason.append(" CHANGED SIZE fast rise 0.511 for sudden glitchy 0.5 rises after gentle fall ; sensor swings 0.5 smb ")
// =====================================================
// SENSOR GLITCH2 / SWING DAMPING
// =====================================================
                } else if (Delta >= 0.50 * 18 &&
                    SDelta >= 0.40 * 18 &&
                    LDelta <= 0.15 * 18 &&
                    bg < 10.0 * 18
                ) {
                    microBolus = microBolus * 0.5
                    rT.reason.append("microBolus = microBolus * 0.5 ; microBolus = ${round(microBolus, 2)} ")
                    rT.reason.append(" CHANGED SIZE fast rise 0.512 for sudden glitchy 0.5 rises after  fall ; sensor swings 0.5 smb ")
// =====================================================
// POST CARBS / SWING DAMPING
// =====================================================
                } else if (Delta >= 0.50 * 18 &&
                    nowHour >= 18 &&
                    COB > 10 &&
                    Delta <= 0.95 * 18 &&
                    bg < 10.0 * 18
                ) {
                    microBolus = microBolus * 0.7
                    rT.reason.append("microBolus = microBolus * 0.7 ; microBolus = ${round(microBolus, 2)} ")
                    rT.reason.append(" CHANGED SIZE fast rise 0.713 for sudden glitchy 0.5 rises after  fall ; sensor swings 0.5 smb ")
// =====================================================
// HIGH TT PROTECTION [low TT 4.0 but delta High]
// =====================================================
                } else if (Delta >= 0.25 * 18 &&
                    SDelta >= 0.20 * 18 &&
                    bg < 10.0 * 18 &&
                    profile.temptargetSet &&
                    target_bg <= 4.1 * 18 &&
                    rawDelta5Mgdl >= 0.25 * 18 && aapsDelta1Mgdl >= 0.25 * 18
                ) {
                    microBolus = microBolus * 0.5
                    rT.reason.append("Delta ov0.25 && SDelta ov0.20 && profile.temptargetSet && target_bg <= 4.1 microBolus = ${round(microBolus, 2)} ")
                    rT.reason.append(" CHANGED SIZE for [high delta during low TT for low delta only] highTT 0.5 smb? ")
// =====================================================
// GLITCH ZERO SMB
// =====================================================
                } else if (Delta > 1.0 * 18 &&
                    LDelta < -0.05 * 18 &&
                    bg < 162
                ) {
                    microBolus = 0.0
                    rT.reason.append("glitch 0.0 ")
// =====================================================
// SENSOR GLITCH3 / SHORT SPIKE WITHOUT TREND
// =====================================================
                } else if (
                    SDelta >= 0.25 * 18 &&
                    LDelta <= 0.08 * 18 &&
                    SDelta >= 3.0 * (LDelta + 0.01)
                ) {
                    // Softened 2026-08-29 from 0.5 to 0.7 at explicit request, per real data (Aug 28
                    // hours 18/20) showing this was the dominant actually-applied fast-rise cut (the
                    // 0.750 branch fires more often in the trace but is mostly exempted via the
                    // BolusGiven/Mild 30-min skip) -- still a real cut for a genuine short-spike/no-trend
                    // read, just less aggressive than the previous 50%.
                    microBolus = microBolus * 0.7
                    rT.reason.append(" CHANGED SIZE fast rise 0.513->0.713 short spike no trend ")
                } else if (
                    libreActive &&
                    !profile.temptargetSet
                ) {
// =====================================================
// FAST RISE HANDLING
// =====================================================
                    // rawDelta1Mgdl (single-minute raw delta, no smoothing) dropped from every gate in this
                    // cascade 2026-08-22: real AIV data from two separate same-day rises (01:50-01:58 and
                    // 02:50-02:55) showed rawD1 reading negative or flat (as low as -0.56mmol) at literally
                    // every sampled minute throughout both events, while Delta/SDelta and rawD5 all clearly
                    // showed a genuine, sustained rise the whole time. A single unsmoothed 1-minute raw
                    // reading is too noise-prone to reliably confirm what the smoothed signals already
                    // establish -- requiring it was silently blocking this entire cascade during exactly
                    // the kind of gradual sustained rise it exists to catch. rawDelta5Mgdl (5-minute raw
                    // delta) is kept -- it passed at both real events and still gives a raw-signal check
                    // independent of the smoothed AAPS delta.
                    if (
                        fastRiseTiersEnabled &&
                        bg > 6.0 * 18 &&
                        bg < 12.0 * 18 &&
                        COB <= 25 &&
                        Delta >= 0.25 * 18 &&
                        SDelta >= 0.10 * 18 &&
                        ((IOB > 0.12 * profile.max_iob) // was 0.10 — gently widens the fully-uncapped (no fast-rise
                            // caps at all) zone to slightly more accumulated daytime IOB before this whole
                            // capping cascade starts applying
                            || (nowHour >= 22 || nowHour <= 5)) &&
                        rawDelta5Mgdl >= 0.25 * 18 && aapsDelta1Mgdl >= 0.25 * 18
                    ) {
                        if (Delta >= 1.0 * 18 &&
                            SDelta >= 1.0 * 18 &&
                            LDelta >= 1.0 * 18
                        ) {
                            microBolus = microBolus * 0.2
                            rT.reason.append("microBolus = microBolus * 0.2 ; microBolus = ${round(microBolus, 2)} ")
                            rT.reason.append(" CHANGED SIZE 0.201 for fast rise 0.201 smb ")
                        } else if (Delta >= 0.55 * 18 &&
                            SDelta >= 0.30 * 18 &&
                            Delta < 1.0 * 18 &&
                            SDelta < 1.0 * 18
                        ) {
                            if (bg > 8.8 * 18) {
                                microBolus = microBolus * 0.6
                                rT.reason.append("microBolus = microBolus * 0.6 ; microBolus = ${round(microBolus, 2)} ")
                                rT.reason.append(" CHANGED SIZE 0.602 for moderate fast rise 0.602 ")
                            } else if (bg > 7.5 * 18) {
                                // 2026-09-23: boundary lowered 8.0->7.5, per explicit request. Real data
                                // (22 Sep 17:56-17:59, both Live and Virtual): a genuine sustained rise sat
                                // at BG 7.0-7.7 and hit the harsher 0.504 branch below the whole time, while
                                // BG kept climbing rather than leveling -- this band was getting the
                                // strictest cut exactly where less caution was warranted, not more.
                                microBolus = microBolus * 0.65
                                rT.reason.append("microBolus = microBolus * 0.65 ; microBolus = ${round(microBolus, 2)} ")
                                rT.reason.append(" CHANGED SIZE 0.653 for moderate fast rise 0.653 ")
                            } else if (bg <= 7.5 * 18 &&
                                microBolus > ThresholForFastRise
                            ) {
                                // 2026-09-15: dropped the overnight-always `|| nowHour <= 8` half. That
                                // forced *0.5 on every moderate rise before 08:00 even when the SMB was
                                // already small. 15 Sep 03:02-05: FastRise 504 chopped Req 1.7-2.5U to
                                // 0.10 SMB while the 00:00-04:00 0.6U/10min cap already binds cumulative
                                // amount (the 6-7 Aug guard). Small overnight SMBs now take the 0.564
                                // uncapped branch below, same as daytime.
                                microBolus = microBolus * 0.5
                                rT.reason.append("microBolus ov ${round(ThresholForFastRise, 2)} = microBolus * 0.5 ; microBolus = ${round(microBolus, 2)} ")
                                rT.reason.append(" CHANGED SIZE 0.504 for moderate fast rise 0.504 ")
                            } else if (bg <= 7.5 * 18 && microBolus <= ThresholForFastRise) {
                                rT.reason.append("smbUn  0.564 for microBolus  = ${round(microBolus, 2)} ")
                            }
                        } else if (Delta >= 0.25 * 18 &&
                            SDelta >= 0.15 * 18 &&
                            Delta < 0.55 * 18 &&
                            SDelta < 0.55 * 18
                        ) {
                            if (bg > 8.8 * 18) {
                                microBolus = microBolus * 0.9 // was 0.85 — slight loosening, mild-tier daytime rise
                                rT.reason.append("microBolus = microBolus * 0.9 ; microBolus = ${round(microBolus, 2)} ")
                                rT.reason.append(" CHANGED SIZE 0.900 for mild fast rise 0.900 ")
                            } else if (bg > 7.5 * 18) {
                                // 2026-09-23: boundary lowered 8.0->7.5, same real-data rationale as the
                                // moderate branch above.
                                microBolus = microBolus * 0.85 // was 0.8 — slight loosening
                                rT.reason.append("microBolus = microBolus * 0.85 ; microBolus = ${round(microBolus, 2)} ")
                                rT.reason.append(" CHANGED SIZE 0.850 for mild fast rise 0.850 ")
                            } else if (bg <= 7.5 * 18 &&
                                (microBolus > ThresholForFastRise ||
                                    (nowHour <= 8 && nowHour >= 3))
                            ) {
                                microBolus = microBolus * 0.75 // was 0.7 — slight loosening
                                rT.reason.append("microBolus ov ${round(ThresholForFastRise, 2)} = microBolus * 0.75 ; microBolus = ${round(microBolus, 2)} ")
                                rT.reason.append(" CHANGED SIZE 0.750 for mild fast rise 0.750 ")
                            } else {
                                rT.reason.append("smbUn 0.707 for 0.025 * profile.max_iob microBolus = ${round(microBolus, 2)} ")
                            }
                        }
                    } else if (fastRiseTiersEnabled && Delta >= 0.25 * 18 &&
                        SDelta >= 0.10 * 18 &&
                        Delta < 0.35 * 18 &&
                        rawDelta5Mgdl >= 0.25 * 18 && aapsDelta1Mgdl >= 0.25 * 18
                    ) {
                        if (microBolus > ThresholForFastRise ||
                            nowHour <= 8
                        ) {
                            microBolus = microBolus * 0.7 // was 0.6 — slight loosening, narrowest/earliest-stage rise tier
                            rT.reason.append("microBolus ov ${round(ThresholForFastRise, 2)} = microBolus * 0.7 ; microBolus = ${round(microBolus, 2)} ")
                            rT.reason.append(" CHANGED SIZE 0.700 for early fast rise 0.700 ")
                        } else {
                            rT.reason.append("smbUn 0.608 for 0.030 * profile.max_iob microBolus = ${round(microBolus, 2)} ")
                        }
// =====================================================
// HIGHER BG FAST RISE
// =====================================================
                    } else if (fastRiseTiersEnabled && Delta >= 0.9 * 18 &&
                        SDelta >= 0.7 * 18 &&
                        bg > 11.5 * 18 &&
                        bg < 13.5 * 18 &&
                        // Fixed 2026-08-22: was "ThresholForFastRise * profile.max_iob". Git history
                        // (commit 320.010) shows this line used to read "lower_SMB * 0.30 * max_iob" --
                        // a plain fraction times max_iob -- and ThresholForFastRise was substituted in
                        // for "lower_SMB * 0.30" without dropping the trailing "* max_iob". But
                        // ThresholForFastRise (= TDDfactor * 0.030 * profile.max_iob) already has one
                        // factor of max_iob baked in, so the old line squared max_iob into the gate --
                        // ~2.7U at typical settings instead of the ~0.29U ThresholForFastRise represents
                        // everywhere else it's used directly (e.g. "microBolus > ThresholForFastRise").
                        // Removing the accidental extra factor restores that consistent meaning.
                        IOB > ThresholForFastRise &&
                        COB <= 25 &&
                        rawDelta5Mgdl >= 0.9 * 18 && aapsDelta1Mgdl >= 0.9 * 18
                    ) {
                        microBolus = microBolus * 0.75
                        rT.reason.append("microBolus = microBolus * 0.75 ; microBolus = ${round(microBolus, 2)} ")
                        rT.reason.append(" CHANGED SIZE 0.759 for fast rise 0.759 smb ")
// =====================================================
// EARLY MORNING EXTRA FAST RISE GUARD (rev 2 — raw-delta based)
// =====================================================
                    // Original (smoothed-Delta-based, plus an unconditional nowHour<4 IOB-only branch)
                    // was disabled: the nowHour<4 branch capped SMB overnight on IOB alone, no rise
                    // required at all — much blunter than intended, hence the original comment-out.
                    // This revival drops that branch entirely and keeps only the rise-gated one, but
                    // swaps the trigger from smoothed Delta to raw rΔ5: a same-day incident (7/22, ~9:41am)
                    // showed smoothed Delta peaking at just 0.26mmol (never enough to fire the old 0.3
                    // trigger) while raw rΔ5 hit 0.83mmol and rΔ1 hit 1.69mmol in the same window —
                    // smoothed Delta was structurally too damped to catch a brief, real bump.
                    // rawDelta15Mgdl >= 0.2mmol is corroboration (confirms a sustained move, not a single
                    // noisy raw reading); rawDelta5 > rawDelta15*1.5 confirms the short-term rate is
                    // running well ahead of the medium-term one — the signature of a fresh reversal
                    // (e.g. off a preceding fall) rather than an already-established, longer rise.
                    // Window widened to 6-9am (was 8-9am first draft): the Shower/Twilight block covering
                    // 5-9am requires Steps60M < 10/100, and everyday movement around a real shower can
                    // exceed that — this guard has no step gate, so it backstops Shower's own blind spot
                    // across most of its window rather than just the incident's exact hour.
                    // rawDelta15Mgdl's own corroboration/divergence checks are skipped (not failed) at
                    // its 9999.0 sentinel — a comparison against that sentinel would near-never pass,
                    // silently defeating the cap on missing data, the opposite of this file's "still cap
                    // if unsure" convention for these blocks. Missing rΔ15 falls back to rΔ5 alone.
                    } else if (
                        nowHour >= 6 && nowHour < 10 &&
                        IOB > 0.075 * profile.max_iob &&
                        COB <= 25 &&
                        immediateRawDelta5Mgdl >= 0.5 * 18 &&
                        (rawDelta15Mgdl >= 9999.0 ||
                            (rawDelta15Mgdl >= 0.2 * 18 && immediateRawDelta5Mgdl > rawDelta15Mgdl * 1.5))
                    ) {
                        microBolus = microBolus * 0.8
                        rT.reason.append("microBolus = microBolus * 0.8 ; microBolus = ${round(microBolus, 2)} ")
                        rT.reason.append(" CHANGED SIZE 0.810b early-AM immediate-raw-rise guard: rawD5 ${convert_bg2(immediateRawDelta5Mgdl)} rawD15 ${convert_bg2(rawDelta15Mgdl)} ")
//=====================================================
// TWILIGHT / OTHER HOURS SMB LIMITING
// =====================================================
                    } else if (((nowHour >= 6) && (nowHour <= 8)) &&
                        bg < 9.0 * 18 &&
                        Delta < 1.0 * 18 &&
                        SDelta < 1.0 * 18 &&
                        (Steps60M ?: 0) < 10 &&
                        COB <= 25
                    ) {
                        val twilightBefore = microBolus
                        if (microBolus > 0.02 * profile.max_iob) {
                            microBolus = 0.02 * profile.max_iob
                            rT.reason.append("nowHour ${nowHour} ")
                            rT.reason.append("(Steps60M ?: 0) ${(Steps60M ?: 0)} ")
                            rT.reason.append("CHANGED SIZE 0.211 Twilight fast rise 0.211 microBolus = 0.2 * [etc]profile.max_iob ${round(microBolus, 2)} ")
                        }
                        if (microBolus + IOB > iobTHvirtualHARDshower) {
                            microBolus = iobTHvirtualHARDshower - IOB
                            rT.reason.append("microBolus = iobTHvirtualHARDshower - IOB ; ${round(iobTHvirtualHARDshower, 2)} IOB ${round(IOB, 2)} ")
                            rT.reason.append("CHANGED SIZE 0.7512 fast rise 0.7512 microBolus + IOB ov shower hard cap microBolus = ${round(microBolus, 2)} ")
                        }
                        stepCutDirect += (twilightBefore - microBolus.coerceAtLeast(0.0)).coerceAtLeast(0.0)
                        rT.reason.append(" CHANGED SIZE SMB other hours ")
// =====================================================
// DEFAULT: NO SMB SIZE CHANGE
// =====================================================
                    } else {
                        rT.reason.append(" NOT CHANGED SIZE SMB ")
                    }
                }
// =====================================================
// HIGH STEPS: SMB SIZE CHANGE
// =====================================================
                // 2026-11-25, per explicit request: S180 > 1500 on its own (S30 <= 1500 and S60 <= 800, so the walk is over)
                // only cuts 10%, not 30%. 24 Nov 13:12-13:43 Live: S5/S15/S30 0, S60 under 800, S180 5065 kept the 30% cut on.
                val highStepsRecent = (Steps30M ?: 0) > 1500 || (Steps60M ?: 0) > 800
                val highStepsS180Only = !highStepsRecent && (Steps180M ?: 0) > 1500
                if (!stepBrakesOff && microBolus > ThresholForFastRise && (highStepsRecent || highStepsS180Only)) {
                    val keep = if (highStepsRecent) 0.70 else 0.90
                    stepCutDirect += microBolus * (1.0 - keep)
                    microBolus = microBolus * keep
                    rT.reason.append("microBolus = microBolus * $keep extra${if (highStepsRecent) "" else " (S180 only)"}; microBolus = ${round(microBolus, 2)} ")
                }
// =====================================================
// LOW-STEPS-THRESHOLD FAST-RISE EXTRA CUT (daytime, low HP2 only)
// =====================================================
                // User-requested additional trim on top of the fast-rise caps above. Tighter step
                // thresholds than the HIGH STEPS block above (that one's a coarse catch-all at
                // 1500/800/1500 over 30/60/180min) -- these are meant to catch smaller amounts of
                // movement specifically while HP2 (hypo-prediction) says a real hypo risk is present.
                // HP2 is calculated live by OpenAPSAutoISFPlugin with UKF delta and gated COBt,
                // then passed here so this dosing cut uses exactly the checked history formula. "Daytime" deliberately NARROWER than isDaytime elsewhere in
                // this codebase (01:01-22:00) -- per user request this excludes both TWILIGHT/OTHER
                // HOURS (6-8am) and the EARLY MORNING FAST RISE GUARD (6-10am) above by simply not
                // overlapping their hour windows at all, rather than tracking which named branch fired.
                // 09:00-21:00 (nowHour 9..20). Gated on microBolus != microBolusFullUncapped so this
                // only trims an SMB the fast-rise logic above already reduced, not an otherwise-uncapped
                // one. NOT validated against real data yet -- the 300/100/30/10 step thresholds and 6.5
                // HP2 cutoff are first guesses from the user; revisit if too aggressive or too loose.
                val isDaytimeForStepsCut = nowHour in 9..20
                // 2026-12-26, per explicit request: the brakes take off this cut too, as they do the HIGH STEPS one
                // above. It is keyed to HP2 while the brakes are keyed to HP1, and HP2 runs well below HP1, so a
                // high with the brakes off could still lose 25% of its SMB.
                if (!stepBrakesOff &&
                    microBolus != microBolusFullUncapped &&
                    isDaytimeForStepsCut &&
                    ((Steps60M ?: 0) > 300 ||
                        (Steps30M ?: 0) > 100 ||
                        (Steps15M ?: 0) > 30 ||
                        (Steps5M ?: 0) > 10)
                ) {
                    val hp2Now = profile.hypo_prediction_2
                    // 2026-12-26, per explicit request: the 6.5 mmol this used to compare against is gone, see the
                    // targetBgOffsetMmol note above.
                    if (hp2Now != null && targetBgOffsetMmol > 0.0 && hp2Now <= targetBgOffsetMmol) {
                        stepCutDirect += microBolus * 0.25
                        microBolus = microBolus * 0.75
                        rT.reason.append("microBolus = microBolus * 0.75 low-steps fast-rise extra cut (HP2=${round(hp2Now, 2)} <= offset ${round(targetBgOffsetMmol, 2)}); microBolus = ${round(microBolus, 2)} ")
                    }
                }
// =====================================================
// RECENT DELIVERY BOOST: SKIP ALL FAST-RISE CAPS
// =====================================================
                // If BolusGiven (bg1/2/3), BolusGivenMild, or Tier 3 UAM Boost fired within the last 30
                // min, or meal COB is still >= 9 g, or NightFrSkip is in its 1–2 cycle window, restore
                // the full uncapped SMB — an unexpectedly high spike now reverts more readily (the
                // raw-delta-driven reversal logic), so the fast-rise reductions above aren't needed in
                // that window. Tier 3 folded in 2026-09-13, exactly parallel to BMild's own existing
                // treatment here (see smbBoostRecent's own doc comment on the function signature).
                // NightFrSkip is a separate 2-min flag, not the 30-min smbBoostRecent window.
                // NB: microBolusFullUncapped was snapshotted AFTER the anti-stacking x0.9 trim, so that
                // trim survives this restore — only the fast-rise caps are undone.
                // (Earlier profile_percentage>100 variant of this bypass was removed by user choice.)
                // 6 Sep 2026 12:16-12:30: BMild|UamBst 1.25U at IOB 0.71, then this restore left the
                // 12:23-12:30 tail uncapped while IOB was already 1.91-2.49 and COB 0, and BG crashed
                // 8.9→4.1. After a recent UamBst, once IOB is already high with no COB, keep the
                // fast-rise caps — do not give the later SMBs the early-boost waiver.
                val iobHighNoCob = IOB >= 0.18 * profile.max_iob && COB <= 0
                val holdFastRiseAfterUamBst = !riseHold && uamBoostRecent && iobHighNoCob
                if ((smbBoostRecent || nightFrSkipActive || t3FirstRiseThisCycle) && !holdFastRiseAfterUamBst && microBolus != microBolusFullUncapped) {
                    val skipWhy = when {
                        t3FirstRiseThisCycle -> "UamBst1st"
                        smbBoostRecent -> "BolusGiven/Mild/Tier3 boost within 30 min"
                        else -> "NightFrSkip 1-2 cycle"
                    }
                    rT.reason.append(" fast-rise caps skipped ($skipWhy): microBolus ${round(microBolus, 2)} -> ${round(microBolusFullUncapped, 2)} ")
                    microBolus = microBolusFullUncapped
                    stepCutDirect = stepCutBeforeFastRise
                } else if (holdFastRiseAfterUamBst && (smbBoostRecent || nightFrSkipActive) && microBolus != microBolusFullUncapped) {
                    // Added 2026-09-13, per explicit request: graduated taper instead of a hard hold, so
                    // the post-boost high-IOB/no-COB window isn't all-or-nothing. First 5 cycles after
                    // UamBst fired: unchanged (still fully uncapped -- IOB is rarely high enough this
                    // soon for the hold to have engaged anyway, matching the pre-existing early-window
                    // behavior). Cycles 6-15: blend 75% of the way from the fast-rise-capped value toward
                    // the fully uncapped one (nearer uncapped, per explicit request) instead of either
                    // extreme. Cycle 16+ (or once uamBoostRecent's own 20-min window lapses): back to the
                    // original hard hold (0% -- fully capped), same protection the real 6 Sep 12:16-12:30
                    // BMild|UamBst hypo (IOB 1.91-2.49U, COB 0, BG crashed 8.9->4.1) fix was built for.
                    val taperFactor = when {
                        uamBstMinutesAgo <= 5  -> 1.0
                        uamBstMinutesAgo <= 15 -> 0.75
                        else                   -> 0.0
                    }
                    if (taperFactor > 0.0) {
                        val cappedMicroBolus = microBolus
                        microBolus += (microBolusFullUncapped - microBolus) * taperFactor
                        stepCutDirect = stepCutBeforeFastRise + (stepCutDirect - stepCutBeforeFastRise) * (1.0 - taperFactor)
                        rT.reason.append(
                            " fast-rise caps tapered after UamBst (${uamBstMinutesAgo}min, x${round(taperFactor, 2)}, IOB ${round(IOB, 2)} COB ${round(COB, 1)}): " +
                                "microBolus ${round(cappedMicroBolus, 2)} -> ${round(microBolus, 2)} "
                        )
                    } else {
                        rT.reason.append(" fast-rise caps kept after UamBst (${uamBstMinutesAgo}min, IOB ${round(IOB, 2)} COB ${round(COB, 1)}) ")
                    }
                }
// =====================================================
// RECENT-LOW REBOUND GUARD
// =====================================================
                // Trims SMB when AlarmHypo1/2 fired inside LoReb's selected 30/60-min window and the
                // rise looks like a REBOUND rather than a fresh excursion. Two triggers: the carb
                // branch needs logged/deviation-based carb activity; the artifact branch needs no
                // carbs and a measured fast recovery (Delta>0.4, SDelta>0.3 mmol).
                // Motivated by a real overnight episode
                // (28 Jul): BG fell 11.7 -> 5.6 on ~4.9U IOB, rescue carbs were taken, BG rebounded
                // to 9.6, ~2.3U was delivered against that rebound over 40 min, and BG then went to 3.8.
                // At the moment of that dosing every signal looked benign -- BG 9.0-9.6 and rising, HP2 7.2
                // -- so no BGL/HP2 threshold could have caught it. Only the CONTEXT (a low, then carbs, then
                // a rise) distinguishes it, which is what this reads.
                //
                // Placed deliberately AFTER the smbBoostRecent restore above: that restore undoes the
                // fast-rise caps, and a recent low should outrank a recent boost, so this must not be
                // something the boost can bypass. Before the rounding below so the result still lands on a
                // valid pump increment.
                //
                // Carb evidence is COB **or** uci, not COB alone: rescue carbs are frequently under-logged
                // or not logged at all, which is exactly when COB reads zero while the rebound is real.
                // uci is this file's own unclamped deviation-based carb-impact estimate (the same value
                // exported as UAMci and drawn as the UAM line), converted to g/5min via csf so the
                // threshold is readable in grams. 0.3 g/5min sits just above the observed noise floor
                // (UAMci idles at roughly +/-0.2 in the exports) and well below a real absorption rate
                // (~0.6 measured off COB decay), so it distinguishes genuine carb action from baseline
                // drift. Both that threshold and the 0.5 factor are first estimates -- the reason string
                // logs COB, uci and the factor so they can be tuned against real fires.
                // L2 (2026-09-08): a second trigger with NO carb evidence, for the compression-low /
                // sensor-artifact case. Revised 2026-09-22: minimum-BGL and reversalScore tests removed;
                // AlarmHypo1/2 recency is the proof of the preceding alarm, while Delta>0.4 and
                // SDelta>0.3mmol prove the current fast rebound. The thresholds preserve the real
                // 21 Sep post-alarm rise (0.42/0.31 at its first crossing); 0.6/0.3 would have missed it.
                // 2026-09-21: leave SMB <=0.10U untouched. 0.10U < SMB <=0.25U is *0.75; above 0.25U is *0.5.
                if (!recentLowReboundGuardEnabled) rT.reason.append("LoReb OFF (test) ")
                if (recentLowReboundGuardEnabled && microBolus > 0.10) {
                    // Same 30/60-min lookback and carb/artifact predicates computed above for the
                    // FastRise-tier skip. Still re-evaluated each cycle, not a latched timer.
                    if (loRebWindowActive) {
                        val beforeLowGuard = microBolus
                        microBolus = if (microBolus <= 0.25) microBolus * 0.75 else microBolus * 0.5
                        recentLowReboundGuardFiredThisCycle = true
                        val alarmAgeMinutes = loRebAlarmAgeMs / 60_000L
                        val why = if (loRebCarbRebound)
                            "carb: AlarmHypo ${alarmAgeMinutes}min ago, window=${loRebMinutes}min, COB=${round(COB, 1)}, uci=${round(loRebUciGrams, 2)}g/5m"
                        else
                            "artifact: AlarmHypo ${alarmAgeMinutes}min ago, window=${loRebMinutes}min, Delta=${round(glucose_status.delta / 18.0, 2)}, SDelta=${round(glucose_status.shortAvgDelta / 18.0, 2)}, COB=0"
                        rT.reason.append(" recent-low rebound guard: SMB ${round(beforeLowGuard, 2)} -> ${round(microBolus, 2)} ($why) ")
                    }
                }
// =====================================================
// LATE FAST-RISE TAPER + CUMULATIVE SMB CAP (rolling 30 min)
// =====================================================
                // A fast rise can keep requesting SMBs after substantial insulin has already accumulated.
                // Leave the early response unchanged, then progressively trim only the later FastRise
                // requests. This runs after smbBoostRecent restoration so that boost cannot undo it.
                val fastRiseNow =
                    libreActive &&
                        bg > 6.0 * 18 &&
                        bg < 12.0 * 18 &&
                        COB <= 25 &&
                        Delta >= 0.25 * 18 &&
                        SDelta >= 0.10 * 18 &&
                        rawDelta5Mgdl >= 0.25 * 18 &&
                        aapsDelta1Mgdl >= 0.25 * 18

                // Extra later-rise cut after a recent UamBst, or whenever IOB is already high with
                // COB 0. This is the "rise did not decelerate after a high SMB" guard — it must
                // stay able to recut follow-up SMBs even while the first-tier FastRise skip/5+10
                // taper is waiving the 750/602 cascade. 6 Sep 12:16 first shot (IOB 0.71) is left
                // alone: uamBoostRecent is still false that cycle. 12:23+ (IOB 1.91, COB 0) is the
                // bind — 0.18*max_iob ≈ 1.71U at 9.5. Does not stack a second multiplier on top of
                // this same block's 1.5/1.9 amount taper (the when-branch below is either/or).
                val postUamBstLate = uamBoostRecent && !uamBoostEnhancedCandidateThisCycle
                val laterRiseAfterBoost = !riseHold && (postUamBstLate || iobHighNoCob)
                // 2026-12-31, per explicit request: RiseRelief only waives this halving while the insulin on
                // board is still low, see riseReliefWaivesLateFastRise.
                val riseReliefWaivesLate = riseReliefActive && riseReliefWaivesLateFastRise(IOB, profile.max_iob)
                if (hpBudgetActive && (fastRiseNow || postUamBstLate) && microBolus > 0.0) {
                    rT.reason.append(" late FastRise skipped (HpBudget, HP2 ${round(hp2NowMmol ?: 0.0, 1)}) ")
                }
                if (riseReliefWaivesLate && !hpBudgetActive && (fastRiseNow || postUamBstLate) && microBolus > 0.0) {
                    rT.reason.append(" late FastRise skipped (RiseRelief, HP2 ${round(hp2NowMmol ?: 0.0, 1)}) ")
                }
                if (riseReliefActive && !riseReliefWaivesLate && (fastRiseNow || postUamBstLate) && microBolus > 0.0) {
                    rT.reason.append(" RiseRelief held back, IOB ${round(IOB, 2)} of ${round(profile.max_iob, 2)} U ")
                }
                // What the halving below multiplied the SMB by, so the walking cut after it knows what is left to take.
                var lateFastRiseApplied = 1.0
                if ((fastRiseNow || postUamBstLate) && microBolus > 0.0 && !hpBudgetActive && !riseReliefWaivesLate) {
                    val lateFastRiseFactor = when {
                        laterRiseAfterBoost -> if ((recentHp1Mmol(currentTime) ?: 0.0) >= 6.0) 0.70 else 0.50
                        smbSum30Min >= 1.9 -> 0.50
                        smbSum30Min >= 1.5 -> 0.75
                        else -> 1.0
                    }
                    if (lateFastRiseFactor < 1.0) {
                        val beforeLateFastRise = microBolus
                        lateFastRiseApplied = lateFastRiseFactor
                        microBolus *= lateFastRiseFactor
                        val why = if (laterRiseAfterBoost)
                            "after UamBst/high-IOB IOB ${round(IOB, 2)}"
                        else
                            "SMB30 ${round(smbSum30Min, 2)}U"
                        rT.reason.append(" late FastRise $why: x${round(lateFastRiseFactor, 2)} ${round(beforeLateFastRise, 2)} -> ${round(microBolus, 2)} ")
                    }
                }

                // 2026-12-31, per explicit request: the walking brake on a late fast rise, see fastRiseWalkingFactor. It sits
                // after the halving above on purpose. HpBudget and RiseRelief do not shrink that halving, they skip the whole
                // block, so a branch inside it would be jumped over on the cycles that need it most.
                val fastRiseWalkingExtra = fastRiseWalkingFactor(
                    fastRise = fastRiseNow || postUamBstLate,
                    bgMgdl = bg,
                    iob = IOB,
                    maxIob = profile.max_iob,
                    steps60 = Steps60M,
                    alreadyCutTo = lateFastRiseApplied
                )
                if (fastRiseWalkingExtra < 1.0 && microBolus > 0.0) {
                    val beforeWalkingCut = microBolus
                    microBolus *= fastRiseWalkingExtra
                    stepCutDirect += (beforeWalkingCut - microBolus).coerceAtLeast(0.0)
                    rT.reason.append(
                        " FastRise walking (Steps60M ${Steps60M ?: 0}): x${round(FAST_RISE_WALKING_SHARE, 2)} of the full SMB, " +
                            "${round(beforeWalkingCut, 2)} -> ${round(microBolus, 2)} "
                    )
                }

                // Do not gate the final allowance on fastRiseNow: at the end of the Aug 8 event the raw
                // rise flattened for two cycles while SMB continued, precisely when accumulated insulin
                // still needed protection. Trim to the remaining budget rather than always zeroing.
                // HighRiseCapRelease (2026-11-26, per explicit request): BG >= 10.0 mmol rising fast (Delta >= +0.3, SDelta >= +0.2
                // mmol / 5 min), minPredBG >= 8.0, IOB under 60% of max IOB, 06:00-24:00. The 30 min cap is then at least 3.2 U
                // and the 10 min cap 2.5 U. 26 Nov Live 11:14-11:22: InsReq 3.6-7.1 U but SMBs held to 0.05-0.15 U by the 2.1 / 1.5 U
                // caps. Live 18-26 Nov: all 9 cap-cut episodes meeting these conditions stayed at 6.8 or more over the next 3 h
                // (most 8+); the cap cuts at BG 8.5-9.0 that ended at 3.8-4.4 are outside it and keep the caps as before.
                val highRiseCapRelease = bg >= 180.2 /* 10.0 mmol */ &&
                    glucose_status.delta >= 5.4 /* 0.3 mmol */ && glucose_status.shortAvgDelta >= 3.6 /* 0.2 mmol */ &&
                    minPredBG >= 144.1 /* 8.0 mmol */ && IOB < 0.6 * profile.max_iob && nowMinsOfDay >= 360
                if (highRiseCapRelease) rT.reason.append(" HighRiseCapRelease (BG ${round(bg / 18.0182, 1)}, IOB ${round(IOB, 2)}) ")
                val smbCap30Min = if (highRiseCapRelease) max(smbCap30ForCap, 3.2) else smbCap30ForCap
                val smbAllowance30Min = (smbCap30Min - smbSum30Min - bolusSum30ForCap).coerceAtLeast(0.0)
                // 2026-12-11, per explicit request: HpBudget never cuts a Tier 3 UAM boost. On a boost cycle the usual 30/10-min
                // caps apply instead of the HP2 budget, unless the budget allows more (10 Dec: 1.13 U boosts given as 0.25-0.5 U).
                val smbBeforeCaps = microBolus
                if (t3FirstRiseThisCycle) rT.reason.append(" UamBst1st: 30/10min caps not applied ")
                if (microBolus > smbAllowance30Min && !hpBudgetActive && !t3FirstRiseThisCycle) {
                    val before30MinCap = microBolus
                    microBolus = smbAllowance30Min
                    if (smbCap30Walking && !highRiseCapRelease) {
                        // Steps arrow: what the walking half of the cap held back
                        val unhalvedAllowance = (smbCap30Min / smbCap30WalkingScale.coerceIn(0.1, 1.0) - smbSum30Min - bolusSum30ForCap).coerceAtLeast(0.0)
                        stepCutDirect += (min(before30MinCap, unhalvedAllowance) - microBolus).coerceAtLeast(0.0)
                    }
                    val bolusText = if (bolusSum30ForCap > 0.0) " + ${round(bolusSum30ForCap, 2)}U bolus" else ""
                    rT.reason.append(" 30min SMB cap: ${round(before30MinCap, 2)} -> ${round(microBolus, 2)} (last30min ${round(smbSum30Min, 2)}U$bolusText of ${round(smbCap30Min, 2)}U cap$smbCap30Note) ")
                    consoleError.add("Cumulative SMB cap: ${round(smbSum30Min, 2)}U$bolusText already delivered in last 30min vs ${round(smbCap30Min, 2)}U cap -> microBolus ${round(before30MinCap, 2)} trimmed to ${round(microBolus, 2)} ")
                }
// =====================================================
// CUMULATIVE SMB CAP (rolling 10 min)
// =====================================================
                // Limits TOTAL SMB units delivered in any rolling 10-min window. This is the only control
                // here that measures cumulative delivery rather than a level (iobTH, the IOB gate) or a
                // rate (the anti-stack interval test), and the 6->7 Aug 2026 night is why it exists: both
                // damaging bursts ran at ~60s intervals, which at 1-minute sensor cadence is simply normal
                // operation and so invisible to an interval test, and both started from low IOB, which a
                // level ceiling cannot restrain -- it only caps the endpoint. Cumulative amount is the one
                // dimension that separates them from routine dosing.
                //
                // Values are measured, not guessed: across recent exports the 10-min SMB total runs a
                // median of 0.20U with the 90th percentile at 0.60U, while the reference bursts were
                // 1.50U and 1.10U. So the tight cap of 0.6U sits exactly at p90 -- it leaves ~90% of
                // normal operation completely untouched and clips only the top decile.
                //
                // THREE tiers by clock, and the two tight ones apply ONLY while BG < 8.0mmol:
                //   00:00-04:00  deep night      0.6U   (p90; eating is implausible, stack-on-residue
                //                                        is the likely explanation for anything bigger)
                //   22:00-00:00  evening shoulder 1.0U   (pre-midnight legit corrections still happen,
                //                                        so looser than deep night, but eating is
                //                                        winding down and -- since the switch to a
                //                                        faster insulin -- a stack bites harder/sooner,
                //                                        so tighter than the daytime backstop)
                //   else / BG>=8 daytime          1.5U   (pure backstop just under the 1.95U maximum
                //                                        ever observed; meals and genuine overnight
                //                                        highs legitimately need more)
                //
                // Deep-night start moved 00:30 -> 00:00 after the 8->9 Sep 2026 hypo (Client/Virtual,
                // nadir 3.4 at 01:43). That burst ran 00:19-00:29 -- it BEAT the old 00:30 start by
                // 11 minutes, so the only cap in force during it was the 1.5U daytime backstop, which
                // ~0.95U of carb-free SMB (COB had hit 0 at 00:06) never reached. It drove BG 7.6 ->
                // 3.4 straight through target. At 00:00 start the 0.6U tier would have clipped it.
                //
                // Window is still NOT the 22:00-08:00 used by the stack trim's IOB gate. Of the two
                // reference bursts on 6->7 Aug, only the 01:08 one was harmful; the 23:10 burst was
                // appropriate (BGL rose to 8.9 afterwards and held 8.5-8.9). A cumulative limiter
                // cannot tell those apart on size or rate (1.50U vs 1.10U, both ~60s apart) -- they
                // differed only in the residual IOB underneath -- so the 1.0U evening tier is a
                // compromise: it would have trimmed a 1.50U burst to 1.0U without zeroing a genuine
                // pre-midnight correction.
                //
                // Placed LAST, after every other modifier including the smbBoostRecent restore, so nothing
                // can bypass it -- a cumulative safety limit should outrank any single-cycle boost.
                // Trims to the remaining allowance rather than zeroing outright, so a partial dose still
                // goes out when only part of the budget is left.
                val inDeepNightSmbWindow = nowMinsOfDay < 240                          // 00:00 - 04:00
                val inEveningShoulderSmbWindow = nowMinsOfDay >= 1320                   // 22:00 - 00:00
                // Tight tiers apply only while BG < 8.0mmol -- above that an overnight correction is
                // legitimate (the 6->7 Aug 23:10 burst ran BG to 8.9 and held), so fall back to the
                // 1.5U daytime backstop. The 8->9 Sep burst was entirely 6.3->7.6, well under 8.0.
                val bgBelowNightSmbCeiling = bg < 144.0 /* 8.0 mmol */
                val smbCap10Min = when {
                    inDeepNightSmbWindow       && bgBelowNightSmbCeiling -> 0.6
                    inEveningShoulderSmbWindow && bgBelowNightSmbCeiling -> 1.0
                    highRiseCapRelease                                  -> 2.5
                    else                                                -> 1.5
                }
                val smbAllowanceLeft = smbCap10Min - smbSum10Min
                if (hpBudgetActive && uamBoostEnhancedCandidateThisCycle) {
                    val hpBudgetU = (((hp2NowMmol ?: 0.0) - 5.5) * 18.0182 / sens).coerceAtLeast(0.0)
                    var capped = smbBeforeCaps
                    if (!t3FirstRiseThisCycle && capped > smbAllowance30Min) capped = smbAllowance30Min.coerceAtLeast(0.0)
                    if (!t3FirstRiseThisCycle && capped > smbAllowanceLeft) capped = smbAllowanceLeft.coerceAtLeast(0.0)
                    val byBudget = min(smbBeforeCaps, hpBudgetU)
                    microBolus = max(byBudget, capped)
                    rT.reason.append(" HpBudget for UAM boost: ${round(byBudget, 2)}U with it, ${round(capped, 2)}U with the usual caps -> ${round(microBolus, 2)} ")
                } else if (hpBudgetActive) {
                    // HpBudget replaces the 30/10-min caps (see hpBudgetActive): stop at HP2 5.5 mmol
                    val hpBudgetU = (((hp2NowMmol ?: 0.0) - 5.5) * 18.0182 / sens).coerceAtLeast(0.0)
                    val beforeHpBudget = microBolus
                    if (microBolus > hpBudgetU) microBolus = hpBudgetU
                    rT.reason.append(" HpBudget: HP2 ${round(hp2NowMmol ?: 0.0, 1)} allows ${round(hpBudgetU, 2)}U, SMB ${round(beforeHpBudget, 2)} -> ${round(microBolus, 2)} (30/10min caps off) ")
                }
                if (microBolus > smbAllowanceLeft && !hpBudgetActive && !t3FirstRiseThisCycle) {
                    val beforeCumCap = microBolus
                    microBolus = if (smbAllowanceLeft > 0.0) smbAllowanceLeft else 0.0
                    rT.reason.append(" 10min SMB cap: ${round(beforeCumCap, 2)} -> ${round(microBolus, 2)} (last10min ${round(smbSum10Min, 2)}U of ${round(smbCap10Min, 2)}U cap) ")
                    consoleError.add("Cumulative SMB cap: ${round(smbSum10Min, 2)}U already delivered in last 10min vs ${round(smbCap10Min, 2)}U cap -> microBolus ${round(beforeCumCap, 2)} trimmed to ${round(microBolus, 2)} ")
                }
// =====================================================
// SUB-7.5MMOL HEAVY-DELIVERY COOLDOWN (hard pause, not a rolling cap)
// =====================================================
                // BGL-gated 2026-08-31: only zero SMB while BG is STILL under 7.5mmol. Once BG has
                // climbed back over 7.5 the cooldown stops starving delivery even if its 10-min window
                // hasn't elapsed and sc7.5's own explicit sbClr release (which also needs a >0.3mmol
                // rise) hasn't fired -- a real event on 30->31 Aug had SMB zeroed the full 10 min
                // through a 7.4->8.3mmol rise. The cooldown stays armed (re-zeroes if BG dips back
                // under 7.5 within the window); sbClr is what fully clears it so it can re-arm.
                if (sub75HeavyDeliveryCooldown && bg < 135.1 /* 7.5 mmol */) {
                    val beforeSub75Cooldown = microBolus
                    microBolus = 0.0
                    rT.reason.append(" sc7.5 cooldown (BG<7.5): ${round(beforeSub75Cooldown, 2)} -> 0.0 ")
                    consoleError.add("sc7.5 cooldown active, BG ${round(bg, 0)} < 7.5mmol -> microBolus ${round(beforeSub75Cooldown, 2)} zeroed ")
                } else if (sub75HeavyDeliveryCooldown) {
                    consoleError.add("sc7.5 cooldown armed but BG ${round(bg, 0)} >= 7.5mmol -> SMB not blocked ")
                }
// =====================================================
// ROUND / ZERO / APPLY SMB
// =====================================================
                // Reapply Tier 3's remaining IOB allowance at the final output boundary. Most intervening
                // modifiers only reduce the candidate, but this makes the percentage ceiling invariant
                // even if a later modifier is changed to restore/increase an SMB in the future.
                uamBoostFinalIobAllowanceThisCycle?.let { allowance ->
                    if (microBolus > allowance) {
                        val beforeTier3FinalCap = microBolus
                        microBolus = allowance
                        rT.reason.append(" Tier 3 final IOB allowance: ${round(beforeTier3FinalCap, 2)} -> ${round(microBolus, 2)}U ")
                    }
                }
                // 2026-09-24, per explicit request: carb-bypassed offset band. offsetSoZeroSMB zeroes the SMB below
                // targetBgOffset only while COB is low; a recent carb entry (COB >= 5, or COB < 5 with CarbAge <= 120)
                // switches that exclusion off, so SMBs still went out right at target (23 Sep 20:50-21:14: 7 x 0.05U at
                // BG 5.2-5.5, COB 21-24g, BG then fell to 4.1). While the exclusion is off but BG is still inside the
                // offset band: below targetBgOrig + 0.5*varOffset -> zero SMB; from there up to targetBgOffset -> half
                // SMB (floored to the pump step below). Skipped on BMild / bg3 / Tier 3 fire cycles: MildOffsetZero
                // already forces varOffset to 0 for BMild, and Tier 3 has its own IOB allowance.
                // 2026-10-08, per explicit request: the BMild / bg3 / Tier 3 exemption that stood here is removed, so this band applies to
                // their fire cycles too.
                if (!offsetSoZeroSMB && varOffset > 0.0 && bg < targetBgOffset && microBolus > 0.0) {
                    val beforeOffsetBand = microBolus
                    val offsetBandZeroTop = min(targetBgOrig + 0.5 * varOffset, targetBgOffset)
                    if (bg < offsetBandZeroTop) {
                        microBolus = 0.0
                        rT.reason.append(" offsetBand: bg ${convert_bg(bg)} < ${convert_bg(offsetBandZeroTop)} with exclusion off (carbs) -> SMB ${round(beforeOffsetBand, 2)} -> 0 ")
                    } else {
                        microBolus *= 0.5
                        rT.reason.append(" offsetBand: bg ${convert_bg(bg)} < targetBgOffset ${convert_bg(targetBgOffset)} with exclusion off (carbs) -> SMB ${round(beforeOffsetBand, 2)} x0.5 ")
                    }
                }
                microBolus = Math.floor(microBolus * roundSMBTo) / roundSMBTo

                if (offsetSoZeroSMB) {
                    microBolus = 0.0
                    rT.reason.append(" offsetSoZeroSMB($offsetSoZeroSMB) Microbolusing := 0")
                } else if (microBolus <= 0) {
                    microBolus = 0.0
                }

                // IOB-Action patch (2026-07-12): tolerance 6s -> 15s. The bolus RECORD lands ~10s
                // after the decision (queue + enact start), so with a 60s BG cadence the next
                // cycle always saw lastBolusAge ~50s < 54s and waited: SMBInterval=1 effectively
                // delivered every OTHER minute during sustained demand (log-verified 15:44-15:51:
                // deltas 119-121s). 15s tolerance (gate 45s) absorbs the enact offset so the
                // setting means what it says; amounts stay capped by smb ratio and the iobTH bands.
                if (lastBolusAge > SMBInterval - 15.0) {   // 15s tolerance (enact offset, see above)
                    if (microBolus > 0) {
                        rT.units = microBolus
                        rT.reason.append("Microbolusing ${round(microBolus, 2)}U. ")
                        // Steps arrow (2026-10-29): read back from the loop result by the main graph. The multiplier part
                        // is an estimate: once caps apply, the SMB does not follow insulinReq exactly.
                        val stepCut = stepCutDirect + microBolus * (stepInsulinMultiplier - 1.0).coerceAtLeast(0.0)
                        if (stepCut >= 0.01) rT.reason.append("StepCut=${round(stepCut, 2)} ")
                        if (uamBoostEnhancedCandidateThisCycle) {
                            uamBoostFiredThisCycle = true
                            rT.reason.append("Tier 3 UAM Boost survived final safety modifiers and reached delivery output. ")
                        }
                    } else if (stepCutDirect >= 0.01) {
                        // 2026-11-24, per explicit request: step counts cut this SMB to 0, so there is no SMB to hang the red
                        // arrow on. Its own token; the main graph draws the red arrow alone at this loop (Shape.STEP_CUT_ONLY).
                        rT.reason.append("StepCutOnly=${round(stepCutDirect, 2)} ")
                    }
                } else {
                    val nextBolusMins = (SMBInterval - lastBolusAge) / 60.0
                    val nextBolusSeconds = (SMBInterval - lastBolusAge) % 60
                    val waitingSeconds = round(nextBolusSeconds, 0) % 60
                    val waitingMins = round(nextBolusMins - waitingSeconds / 60.0, 0)
                    rT.reason.append("Waiting ${waitingMins.withoutZeros()}m ${waitingSeconds.withoutZeros()}s to microbolus again.")
                }

                // SmbCapNoLowTemp (2026-12-08, per explicit request): the SMB low temp above was sized from the
                // first microBolus, before the late-FastRise, 30/10-min caps and the rest cut it. When those
                // caps take the SMB below one pump step while insulin is still needed, no SMB goes out, so
                // keeping the low temp loses both. 8 Dec Live 14:46-14:48: BG 8.8-9.1 rising, insulinReq
                // 1.4-2.3 U, 30-min cap left 0.05 -> 0, and the loop set 0.2 then 0.0 U/h. Fall through to
                // the normal temp basal logic instead.
                if (durationReq > 0 && insulinReq > 0 && microBolus < profile.bolus_increment) {
                    rT.reason.append("SMB capped below ${round(profile.bolus_increment, 2)}U: low temp dropped. ")
                    durationReq = 0
                }
                if (durationReq > 0) {
                    rT.rate = smbLowTempReq
                    rT.duration = durationReq
                    return rT
                }
            }
            var maxSafeBasal = getMaxSafeBasal(profile)
            if (rate > maxSafeBasal) {
                rT.reason.append("adj. req. rate: ${basalForDisplay(rate)} to maxSafeBasal: ${basalForDisplay(maxSafeBasal)}, ")
                rate = round_basal(maxSafeBasal)
            }

            val insulinScheduled = currenttemp.duration * (currenttemp.rate - basal) / 60


            if (insulinScheduled >= TDDfactor * insulinReq * 2) {
                rT.reason.append("${currenttemp.duration}m@${basalForDisplay(currenttemp.rate)} ov 2 * insulinReq. Setting temp basal of ${basalForDisplay(rate)}U/hr. ")
                return setTempBasal(rate, standardTempDuration, profile, rT, currenttemp)
            }

            if (currenttemp.duration == 0) {
                rT.reason.append("no temp, setting " + basalForDisplay(rate) + "U/hr. ")
                return setTempBasal(rate, standardTempDuration, profile, rT, currenttemp)
            }

            if (currenttemp.duration > 5 &&  (round_basal(rate) <= round_basal(currenttemp.rate))) {
                rT.reason.append("temp ${basalForDisplay(currenttemp.rate)} ov~ req ${basalForDisplay(rate)}U/hr. ")
                return rT
            }

            rT.reason.append("temp ${basalForDisplay(currenttemp.rate)} un ${basalForDisplay(rate)}U/hr. ")
            return setTempBasal(rate, standardTempDuration, profile, rT, currenttemp)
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

/** A Tier 3 dose above this (U) is cut by the delayed-dose walking levels (2026-11-20, per explicit request). */
private const val TIER3_STEP_CUT_ABOVE_U = 1.0

/**
 * First UAM boost of a rise (2026-12-14, per explicit request, "A2", same as v4): when no UAM boost was given in the last
 * [FIRST_RISE_BOOST_GAP_MIN] minutes, the boost may be [FIRST_RISE_BOOST_SHARE] of InsReq. That boost is not cut by the
 * stacking trim or the 30 and 10 min SMB caps, and the FastRise size cuts go back; the IOB ceiling, the max bolus, LoReb and
 * the under-7.5 pause still apply, and it counts in the caps for the SMBs after it. 14 Dec Live 12:40: InsReq 1.71 U at BG
 * 6.6 rising, the boost was cut to 0.85 U by the 30 min cap, and BG went on to 9.4. InsReq later in a rise ran about twice
 * the real need, so only the first boost gets the larger share.
 */
internal const val FIRST_RISE_BOOST_SHARE = 0.9

/**
 * Insulin need ceiling for a UAM boost (2026-12-17, per explicit request, "C", same as v4): the boost may be at most
 * [TIER3_INSULIN_REQ_MULTIPLE] times insulinReq. The boost size itself comes from boost_scale x basal, which knows nothing
 * about how much insulin is needed. 17 Dec Live 14:25: insulinReq 0.31 U gave a 1.25 U boost 32 minutes after a 1.15 U meal
 * bolus, and BG ran from 8.7 down to 3.8. Over 8 to 17 Dec none of the eleven boosts with no carbs on board was above 1.2 x
 * insulinReq, so the ceiling takes nothing away from a real unannounced rise. Where insulinReq is 0 or less the boost cannot
 * raise the SMB at all, and the ordinary SMB stands.
 */
internal const val TIER3_INSULIN_REQ_MULTIPLE = 2.0

/**
 * Morning UAM boost cap (2026-12-15, per explicit request): from 03:00 up to 11:00, with no steps since 03:00 and BG 7.5 or
 * lower, a UAM boost is at most [MORNING_BOOST_MAX_IOB_SHARE] of max IOB. boost_max and the boost IOB ceiling do not apply
 * then, also when they are lower. The rise may be a shower spike. 15 Dec Live 09:11: a 1.5 U first-rise boost at BG 7.0 with
 * no steps since 03:00. Returns the cap in U, or null when the rule does not hold.
 */
internal const val MORNING_BOOST_MAX_IOB_SHARE = 0.15

internal fun morningBoostCapU(localMinuteOfDay: Int, noStepsSince3Am: Boolean, bgMgdl: Double, maxIob: Double): Double? {
    if (localMinuteOfDay !in 3 * 60 until 11 * 60 || !noStepsSince3Am) return null
    // BG as shown, to 0.1 mmol, so a displayed 7.5 counts
    if (Math.round(bgMgdl / 18.0182 * 10.0) / 10.0 > 7.5) return null
    return MORNING_BOOST_MAX_IOB_SHARE * maxIob
}
internal const val FIRST_RISE_BOOST_GAP_MIN = 60

internal fun firstRiseBoostAllowed(uamBstMinutesAgo: Int): Boolean = uamBstMinutesAgo >= FIRST_RISE_BOOST_GAP_MIN

/** HP1 override: at most this much per SMB, and at most HP1_OVERRIDE_2H_U in 2 h (2026-11-15, see hp1OverrideDose). */
private const val HP1_OVERRIDE_DOSE_U = 0.1
private const val HP1_OVERRIDE_2H_U = 0.3

/** HP1 override BG 10+ tier (2026-11-16): per SMB and per 2 h. See hp1OverrideDose. */
private const val HP1_OVERRIDE_HI_DOSE_U = 0.2
private const val HP1_OVERRIDE_HI_2H_U = 0.6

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

/** Above this share of max IOB, RiseRelief stops waiving the late fast-rise halving. */
internal const val RISE_RELIEF_IOB_SHARE = 0.36

/**
 * Is RiseRelief still allowed to waive the late fast-rise halving? (2026-12-31, per explicit request.)
 *
 * RiseRelief turns the halving off for any rise over 8.0 mmol/L, and had no insulin-on-board condition of its own.
 * Measured on the live phone on 31 December, it opened at 10:46 with 2.97 U on board and stayed open to 11:15,
 * by which time 5.13 U was on board and 2.15 U of the day's 3.45 U had been given between 8.5 and 11.4 mmol/L.
 * Glucose peaked at 11.37 and then fell to 3.6.
 *
 * The relief is meant for the start of a rise, where the halving holds back a loop that has not yet given much.
 * Once the insulin is stacked, the same relief keeps the brake off at exactly the point where the doses already
 * given have not shown up yet, so this closes it again. On the live settings max IOB is 9.5 U, so the share is
 * 3.42 U, which is over the 2.97 U the relief opened at and under the 3.47 U of the next cycle. It is a share and
 * not a number of units, so it follows max IOB. [maxIob] of 0 or less means the share is not known, and then the
 * relief is left as it was.
 *
 * Only the late fast-rise halving reads this. The other user of `DetermineBasalAutoISF.riseReliefActive`, the
 * HardStack guard, is left as it was.
 */
internal fun riseReliefWaivesLateFastRise(iob: Double, maxIob: Double): Boolean {
    if (maxIob <= 0.0) return true
    return iob < RISE_RELIEF_IOB_SHARE * maxIob
}

/**
 * The walking brake on a late fast rise (2026-12-31, per explicit request): while a fast rise is running, glucose is over
 * 8.0 mmol/L or the insulin on board is already over a share of max IOB, and more than [FAST_RISE_WALKING_STEPS_60] steps
 * were counted in the last hour, the SMB is cut to [FAST_RISE_WALKING_SHARE] of its full size.
 *
 * This returns the extra factor to multiply by, not the share itself. [alreadyCutTo] is what the late fast-rise halving
 * above already multiplied the SMB by, so the two together land on the share and never below it. A halving that already
 * took the SMB under the share is left alone.
 *
 * 31 December Live 10:46-11:15 is the case this is for. 2.0 U of SMB went in between 8.5 and 11.4 mmol/L with 692 to 962
 * steps counted in the hour, glucose peaked at 11.4 and then fell to 3.25. Both of the older steps cuts (HIGH STEPS and the
 * low-steps fast-rise trim) were off for every one of those cycles, because `stepBrakesOff` was on from 10:46: it turns the
 * steps cuts off on a fast rise over 8.0 mmol/L, which is this exact shape. So this cut is deliberately not gated on
 * `stepBrakesOff`. It is the first rule here that uses a high step count to cut the loop's own SMB on a high, rather than
 * to hold back a boost.
 *
 * The first burst of a rise is left alone on purpose. On 31 December 1.05 U went in at 10:23-10:27 with only 183 to 459
 * steps in the hour, under the gate, and that burst was wanted.
 *
 * The hour window is coarse. At 10:43-10:50 the 5-minute count was already 0 while the hour still read 774, so the cut
 * stays on for up to an hour after the walk stops. That is wanted here, because the sensitivity from a walk outlasts it.
 */
internal fun fastRiseWalkingFactor(
    fastRise: Boolean,
    bgMgdl: Double,
    iob: Double,
    maxIob: Double,
    steps60: Int?,
    alreadyCutTo: Double = 1.0,
): Double {
    if (!fastRise) return 1.0
    if (bgMgdl <= 144.1 /* 8.0 mmol */ && iob <= FAST_RISE_WALKING_IOB_SHARE * maxIob) return 1.0
    if ((steps60 ?: 0) <= FAST_RISE_WALKING_STEPS_60) return 1.0
    if (alreadyCutTo <= FAST_RISE_WALKING_SHARE) return 1.0
    return FAST_RISE_WALKING_SHARE / alreadyCutTo
}

/** The share of the full SMB that is left on a late fast rise while walking (see fastRiseWalkingFactor). */
internal const val FAST_RISE_WALKING_SHARE = 0.30

/** Steps in the last hour above which the walking brake holds (see fastRiseWalkingFactor). */
internal const val FAST_RISE_WALKING_STEPS_60 = 500

/** The share of max IOB above which the walking brake holds even under 8.0 mmol/L, as in the fast-rise tiers. */
internal const val FAST_RISE_WALKING_IOB_SHARE = 0.12
