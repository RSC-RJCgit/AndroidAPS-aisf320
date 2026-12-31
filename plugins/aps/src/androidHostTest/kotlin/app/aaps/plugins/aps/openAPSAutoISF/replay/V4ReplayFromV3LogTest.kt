package app.aaps.plugins.aps.openAPSAutoISF.replay

import app.aaps.core.interfaces.aps.AutosensResult
import app.aaps.core.interfaces.aps.CurrentTemp
import app.aaps.core.interfaces.aps.GlucoseStatusAutoIsf
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.aps.MealData
import app.aaps.core.interfaces.aps.OapsProfileAutoIsf
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.DoubleKey
import app.aaps.plugins.aps.openAPSAutoISF.IobCreditMode
import app.aaps.plugins.aps.openAPSAutoISF.DetermineBasalAutoISF
import app.aaps.plugins.aps.openAPSAutoISF.activityFactor
import app.aaps.plugins.aps.openAPSAutoISF.hypoPrediction2Mmol
import app.aaps.plugins.aps.openAPSAutoISF.smbBoostRecentNow
import app.aaps.plugins.aps.openAPSAutoISF.todOffsetMmol
import app.aaps.shared.tests.TestBaseWithProfile
import kotlinx.serialization.builtins.ListSerializer
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Replay of v3 master loop cycles through the v4 `DetermineBasalAutoISF`. Analysis tool, not a check: it asserts nothing.
 *
 * It is skipped unless `AUTOISF_REPLAY_LOG` (environment or -D system property) names a v3 log file, zip or folder.
 * `AUTOISF_REPLAY_DB` names a folder with boluses.csv, tbr.csv and glucose.csv exported from the client DB (v3 real
 * delivery). `AUTOISF_REPLAY_OUT` is where the results go (default: `replay-out` next to the DB folder).
 *
 * Two runs:
 * - "open": every cycle gets the v3 inputs exactly as logged. v4 never sees its own doses, so a dose that v3 did not
 *   give is asked for again next cycle. Good for single-cycle differences, too high for totals.
 * - "corrected": the IOB array of each cycle gets the difference between v4's insulin and v3's real insulin so far
 *   (oref exponential curve, the pump's own peak and end time). BG is still v3's BG, so this is still approximate.
 *
 * Inputs that the log does not hold come from v3's reason text, or are v4 defaults. See the notes file it writes.
 */
class V4ReplayFromV3LogTest : TestBaseWithProfile() {

    private val zone: ZoneId = ZoneId.of("Australia/Adelaide")
    private val hhmm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(zone)
    private val dayHour: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH").withZone(zone)

    private fun setting(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() } ?: System.getProperty(name)?.takeIf { it.isNotBlank() }

    // ---- v3 real delivery from the client DB --------------------------------------------------------------------------

    private class Dose(val time: Long, val units: Double)
    private class TempSeg(val start: Long, var end: Long, val rate: Double, val absolute: Boolean)

    private fun csv(file: File): List<List<String>> =
        if (!file.exists()) emptyList() else file.readLines().drop(1).filter { it.isNotBlank() }.map { it.split(',') }

    private class Db(dir: File?, read: (File) -> List<List<String>>) {
        val smb: List<Dose>
        val normal: List<Dose>
        val temps: List<TempSeg>
        val glucose: List<Pair<Long, Double>>

        init {
            val boluses = if (dir == null) emptyList() else read(File(dir, "boluses.csv"))
            smb = boluses.filter { it[2].trim('"') == "SMB" }.map { Dose(it[0].toLong(), it[1].toDouble()) }
            normal = boluses.filter { it[2].trim('"') == "NORMAL" }.map { Dose(it[0].toLong(), it[1].toDouble()) }
            // Same start twice: the later row wins. Each temp ends at its own end or at the next start.
            val rows = (if (dir == null) emptyList() else read(File(dir, "tbr.csv")))
                .map { TempSeg(it[0].toLong(), it[0].toLong() + it[2].toLong(), it[1].toDouble(), it[3] == "1") }
                .groupBy { it.start }.map { it.value.last() }.sortedBy { it.start }
            rows.zipWithNext { a, b -> a.end = min(a.end, b.start) }
            temps = rows
            glucose = (if (dir == null) emptyList() else read(File(dir, "glucose.csv"))).map { it[0].toLong() to it[1].toDouble() }
        }

        fun smbSum(from: Long, to: Long) = smb.filter { it.time >= from && it.time < to }.sumOf { it.units }
        fun normalSum(from: Long, to: Long) = normal.filter { it.time >= from && it.time < to }.sumOf { it.units }

        /** Basal insulin in [from, to): temps where they run, the scheduled rate in the gaps. */
        fun basalUnits(from: Long, to: Long, scheduled: Double): Double {
            var covered = 0L
            var units = 0.0
            temps.forEach { t ->
                val s = max(t.start, from)
                val e = min(t.end, to)
                if (e > s) {
                    covered += e - s
                    val rate = if (t.absolute) t.rate else scheduled * t.rate / 100.0
                    units += rate * (e - s) / 3_600_000.0
                }
            }
            return units + scheduled * (to - from - covered).coerceAtLeast(0L) / 3_600_000.0
        }

        fun minGlucose(from: Long, to: Long): Double = glucose.filter { it.first in from..to }.minOfOrNull { it.second } ?: 999.0
    }

    // ---- oref exponential insulin curve -------------------------------------------------------------------------------

    private class Curve(peakMin: Double, endMin: Double) {
        private val td = endMin
        private val tau = peakMin * (1 - peakMin / td) / (1 - 2 * peakMin / td)
        private val a = 2 * tau / td
        private val s = 1 / (1 - a + (1 + a) * exp(-td / tau))
        fun activity(t: Double) = if (t < 0 || t >= td) 0.0 else s / (tau * tau) * t * (1 - t / td) * exp(-t / tau)
        fun iob(t: Double) = when {
            t < 0   -> 0.0
            t >= td -> 0.0
            else    -> 1 - s * (1 - a) * ((t * t / (tau * td * (1 - a)) - t / tau - 1) * exp(-t / tau) + 1)
        }
    }

    // Novorapid on the master: peak 75 min, end 600 min (boluses.insulinPeakTime / insulinEndTime).
    private val curve = Curve(75.0, 600.0)

    private fun IobTotal.shifted(extra: List<Dose>): IobTotal {
        var addIob = 0.0
        var addAct = 0.0
        extra.forEach { d ->
            val m = (time - d.time) / 60_000.0
            if (m >= 0) {
                addIob += d.units * curve.iob(m)
                addAct += d.units * curve.activity(m)
            }
        }
        return copy(
            iob = iob + addIob,
            activity = activity + addAct,
            iobWithZeroTemp = iobWithZeroTemp?.let { it.copy(iob = it.iob + addIob, activity = it.activity + addAct) }
        )
    }

    // ---- one replay run -----------------------------------------------------------------------------------------------

    private class CycleOut(
        val time: Long,
        val bgMgdl: Double,
        val v3Iob: Double,
        val v3Req: Double?,
        val v3Smb: Double,
        val v3SmbDelivered: Double,
        val v3Basal: Double,
        val v3BasalReal: Double,
        val v4Req: Double?,
        val v4Smb: Double,
        val v4Basal: Double,
        val v4Iob: Double,
        val v3Reason: String,
        val v4Reason: String,
        val error: String?,
    )

    private val markers = listOf(
        "UamBst1st", "UamBst", "30min SMB cap", "10min SMB cap", "stack", "FastRise", "fast-rise", "Tier 3", "Overnight",
        "night", "walking", "LoReb", "HP1", "HP2", "offsetSoZeroSMB(true)", "SMB capped", "maxBolus", "IOB ceiling", "max_iob",
        "sc7.5", "under 7.5", "MildBst", "BMild", "RiseHold", "Shower", "TDDfactor", "late", "taper", "Waiting", "Twilight"
    )

    private fun markerDiff(v3: String, v4: String): String {
        val only4 = markers.filter { v4.contains(it) && !v3.contains(it) }
        val only3 = markers.filter { v3.contains(it) && !v4.contains(it) }
        return buildString {
            if (only4.isNotEmpty()) append("v4 only: ").append(only4.joinToString("|"))
            if (only3.isNotEmpty()) append(if (isNotEmpty()) "; " else "").append("v3 only: ").append(only3.joinToString("|"))
        }
    }

    private fun run(cycles: List<V3Cycle>, db: Db, corrected: Boolean, notes: MutableSet<String>): List<CycleOut> {
        val sut = DetermineBasalAutoISF(profileUtil)
        sut.iobCreditMode = when (System.getenv("AUTOISF_REPLAY_IOBCREDIT") ?: System.getProperty("AUTOISF_REPLAY_IOBCREDIT") ?: "off") {
            "fastrise" -> IobCreditMode.FastRiseOnly
            "latched"  -> IobCreditMode.FastRiseLatched
            "always"   -> IobCreditMode.Always
            else       -> IobCreditMode.Off
        }
        notes.add("iobCreditMode = ${sut.iobCreditMode}")
        val out = mutableListOf<CycleOut>()
        val v4Smbs = mutableListOf<Dose>()
        // The master's "T3 unrestricted" switch is not in the log lines, but v3 writes it in the reason when Tier 3 runs.
        val t3Unrestricted = cycles.any { it.result.contains("T3 unrestricted") }
        notes.add("T3 unrestricted taken as $t3Unrestricted (from the v3 reason text).")
        val extra = mutableListOf<Dose>()       // v4 minus v3 real insulin, for the corrected run
        var lastUamBst = 0L
        var smbStackStart = 0L
        var smbCap30 = 2.1
        var v3Temp: Pair<Long, Double>? = null   // end time, rate
        var v4Temp: Pair<Long, Double>? = null
        val iobListSerializer = ListSerializer(IobTotal.serializer())

        cycles.forEachIndexed { index, c ->
            val now = c.timestamp
            val next = cycles.getOrNull(index + 1)?.timestamp?.takeIf { it - now in 1..15 * 60_000L } ?: (now + 60_000L)
            val rt3 = c.result
            // BMild and bg3 are decided in the plugin from state the log does not hold (run marks, alarms, step and IOB history).
            // v3 writes its decision in the Tier 3 debug line, so v4 gets the same decision for the same cycle.
            val v3Rise = Regex("""BMild=(true|false) bg3=(true|false)""").find(rt3)
            val mildV3 = v3Rise?.groupValues?.get(1) == "true"
            val bg3V3 = v3Rise?.groupValues?.get(2) == "true"
            if (mildV3 || bg3V3) notes.add("BMild/bg3 from v3 at ${Instant.ofEpochMilli(c.timestamp)}: mild=$mildV3 bg3=$bg3V3")
            val reason3 = V3Text.reason(rt3)
            try {
                val gsRaw = dataClassFields(c.glucoseStatus)
                val gs = decodeDataClass(GlucoseStatusAutoIsf.serializer(), c.glucoseStatus)
                val profileRaw = dataClassFields(c.profile)
                val profile = decodeDataClass(OapsProfileAutoIsf.serializer(), c.profile)
                val temp = decodeDataClass(CurrentTemp.serializer(), c.currentTemp)
                val autosens = decodeDataClass(AutosensResult.serializer(), c.autosens)
                val meal = decodeDataClass(MealData.serializer(), c.meal)
                var iobArray = replayJson.decodeFromString(iobListSerializer, c.iobData)
                val v3IobNow = iobArray[0].iob
                if (corrected && extra.isNotEmpty()) iobArray = iobArray.map { it.shifted(extra) }

                val hour = Instant.ofEpochMilli(now).atZone(zone).hour
                // v3 text values. A missing one falls back as noted.
                val steps5 = V3Text.int(rt3, """Steps5M: (\d+)""") ?: 0
                val steps15 = V3Text.int(rt3, """Steps15M: (\d+)""") ?: 0
                val steps30 = V3Text.int(rt3, """Steps30M: (\d+)""") ?: 0
                val steps60 = V3Text.int(rt3, """Steps60M: (\d+)""") ?: 0
                val steps180 = V3Text.int(rt3, """Steps180M: (\d+)""") ?: 0
                val rawD1 = V3Text.double(rt3, """SMB raw source=\w+: D1=(-?[\d.]+)""")
                val rawD5 = V3Text.double(rt3, """SMB raw source=\w+: D1=-?[\d.]+ D5=(-?[\d.]+)""")
                val smbInterval = V3Text.double(rt3, """smbInterval5Sec=(-?[\d.]+)""") ?: 9999.0
                val tddFactor = V3Text.double(rt3, """TDDfactor ([\d.]+) from tddRatio""") ?: V3Text.double(rt3, """TDDfactor = ([\d.]+)""") ?: 1.0
                val smbRatio = V3Text.double(rt3, """SMB delivery ratio set to fixed value ([\d.]+)""")
                    ?: V3Text.double(rt3, """SMB delivery ratio: ([\d.]+)""") ?: profile.smb_delivery_ratio
                V3Text.double(rt3, """of ([\d.]+)U cap""")?.let { smbCap30 = it }
                val alarmRecent = rt3.contains("\\\"AlarmHypo\\\":\\\"AlarmRecent\\\"") || rt3.contains("\"AlarmHypo\":\"AlarmRecent\"")
                val lowBg50 = rt3.contains("\\\"LowBG\\\":\\\"50recent\\\"") || rt3.contains("\"LowBG\":\"50recent\"")
                if (rawD5 == null) notes.add("Some cycles had no 'SMB raw source' line: raw deltas used the pass-safe defaults there.")

                val boostOn = profileRaw["boostActive"]?.toBoolean() ?: BooleanKey.ApsAutoIsfUamBoostEnabled.defaultValue
                val tier3Activity = activityFactor(iobArray[0].iob, profile.max_iob, steps5, steps30, steps60)
                val uamMinutesAgo = if (lastUamBst > 0) ((now - lastUamBst) / 60_000L).toInt() else Int.MAX_VALUE
                val uamRecent = uamMinutesAgo <= 20
                val smb10 = if (corrected) v4Smbs.filter { it.time >= now - 600_000L && it.time < now }.sumOf { it.units } else db.smbSum(now - 600_000L, now)
                val smb30 = if (corrected) v4Smbs.filter { it.time >= now - 1_800_000L && it.time < now }.sumOf { it.units } else db.smbSum(now - 1_800_000L, now)

                sut.smbCap30ForCap = smbCap30
                sut.bolusSum30ForCap = if (BooleanKey.ApsAutoIsfMealBolusInSmbCap.defaultValue) db.normalSum(now - 1_800_000L, now) else 0.0
                sut.hp2NoSmbBelowMmol = DoubleKey.ApsAutoIsfHp2NoSmbBelow.defaultValue

                val rt4: RT = sut.determine_basal(
                    glucose_status = gs,
                    currenttemp = temp,
                    iob_data_array = iobArray.toTypedArray(),
                    profile = profile,
                    autosens_data = autosens,
                    meal_data = meal,
                    microBolusAllowed = c.microBolusAllowed,
                    currentTime = now,
                    flatBGsDetected = c.flatBGsDetected,
                    autoIsfMode = c.autoIsfMode,
                    loop_wanted_smb = V3Text.loopWantedSmb(rt3),
                    profile_percentage = profile.profile_percentage,
                    smb_ratio = smbRatio,
                    smb_max_range_extension = profile.smb_max_range_extension,
                    iob_threshold_percent = profile.iob_threshold_percent,
                    auto_isf_consoleError = mutableListOf(),
                    auto_isf_consoleLog = mutableListOf(),
                    fastRiseSettingOn = BooleanKey.ApsAutoIsfFastRiseEnabled.defaultValue,
                    libreActive = gsRaw["libreActive"]?.toBoolean() ?: false,
                    rawDelta5Mgdl = rawD5 ?: 0.0,
                    aapsDelta1Mgdl = rawD1 ?: 0.0,
                    hour = hour,
                    todOffsetMgdl = todOffsetMmol(
                        hour,
                        DoubleKey.ApsAutoIsfTodOffset0002.defaultValue, DoubleKey.ApsAutoIsfTodOffset0204.defaultValue,
                        DoubleKey.ApsAutoIsfTodOffset0406.defaultValue, DoubleKey.ApsAutoIsfTodOffset0609.defaultValue,
                        DoubleKey.ApsAutoIsfTodOffset0912.defaultValue, DoubleKey.ApsAutoIsfTodOffset1218.defaultValue,
                        DoubleKey.ApsAutoIsfTodOffset1822.defaultValue, DoubleKey.ApsAutoIsfTodOffset2200.defaultValue,
                    ) * 18.0,
                    lastAlarmHypoAt = if (alarmRecent) now - 15 * 60_000L else 0L,
                    lowReboundGuardEnabled = BooleanKey.ApsAutoIsfLowReboundGuardEnabled.defaultValue,
                    steps60 = steps60,
                    iobThUser = profile.iob_threshold_percent,
                    bgAcceleration = gs.bgAcceleration,
                    immediateRawDelta5Mgdl = rawD5 ?: 9999.0,
                    rawDelta15Mgdl = 9999.0,
                    steps30 = steps30,
                    steps180 = steps180,
                    smbSum10Min = smb10,
                    smbSum30Min = smb30,
                    tddFactor = tddFactor,
                    steps5 = steps5,
                    steps15 = steps15,
                    hypoPrediction2 = rawD5?.let { hypoPrediction2Mmol(gs.glucose, gs.shortAvgDelta, it, iobArray[0].iob, meal.mealCOB) },
                    smbBoostRecent = smbBoostRecentNow(false, false, false, uamRecent, meal.mealCOB, rawD5, gs.longAvgDelta),
                    nightFrSkipActive = false,
                    uamBoostRecent = uamRecent,
                    uamBstMinutesAgo = uamMinutesAgo,
                    sub75Cooldown = false,
                    smbIntervalSec = smbInterval,
                    smbStackStart = smbStackStart,
                    mildOffsetZero = false,
                    smbOffsetOverrideMmol = if (BooleanKey.ApsAutoIsfSmbOffsetOverrideEnabled.defaultValue) DoubleKey.ApsAutoIsfSmbOffsetOverride.defaultValue else null,
                    mildThisCycle = mildV3,
                    bg3ThisCycle = bg3V3,
                    hiBrkQuietUamBlock = false,
                    riseHold = false,
                    mildFailsafeThisCycle = false,
                    uamBoostEnabled = boostOn && tier3Activity > 0.0,
                    uamBoostUnrestricted = t3Unrestricted,
                    uamBoostMaxBolus = profileRaw["boost_max"]?.toDoubleOrNull() ?: DoubleKey.ApsAutoIsfUamBoostMaxBolus.defaultValue,
                    uamBoostMaxIobPercent = profileRaw["boostMaxIOBPercent"]?.toDoubleOrNull() ?: 10.0,
                    uamBoostScale = (profileRaw["boost_scale"]?.toDoubleOrNull() ?: DoubleKey.ApsAutoIsfUamBoostScale.defaultValue) * tier3Activity,
                    daytimeGateBypass = false,
                    recentLowBg = db.minGlucose(now - 3_600_000L, now),
                    hp1OverrideEnabled = BooleanKey.ApsAutoIsfHp1OverrideEnabled.defaultValue,
                    hp1Mmol = null,
                    hp1Override2hU = 0.0,
                    hp1LowBg50Recent = lowBg50,
                )
                sut.smbStackStartToStore?.let { smbStackStart = it }
                if (sut.uamBoostFiredThisCycle) lastUamBst = now

                // Temp basal: a result with a rate sets a new temp, duration 0 cancels it, no rate keeps the running one.
                val scheduled = profile.current_basal
                fun applyTemp(state: Pair<Long, Double>?, t: Pair<Int, Double>?): Pair<Long, Double>? = when {
                    t == null       -> state
                    t.first <= 0    -> null
                    else            -> (now + t.first * 60_000L) to t.second
                }

                fun basalOver(state: Pair<Long, Double>?): Double {
                    if (state == null) return scheduled * (next - now) / 3_600_000.0
                    val end = min(state.first, next)
                    return state.second * (end - now).coerceAtLeast(0L) / 3_600_000.0 + scheduled * (next - max(end, now)) / 3_600_000.0
                }
                v3Temp = applyTemp(v3Temp, V3Text.temp(rt3))
                v4Temp = applyTemp(v4Temp, rt4.rate?.let { r -> rt4.duration?.let { it to r } })
                val v3Basal = basalOver(v3Temp)
                val v4Basal = basalOver(v4Temp)
                val v3BasalReal = db.basalUnits(now, next, scheduled)
                val v3SmbDelivered = db.smbSum(now, next)
                val v4Smb = rt4.units ?: 0.0
                if (v4Smb > 0) v4Smbs.add(Dose(now, v4Smb))
                val diff = (v4Smb - v3SmbDelivered) + (v4Basal - v3BasalReal)
                if (abs(diff) > 1e-6) extra.add(Dose(now, diff))

                out.add(
                    CycleOut(
                        time = now, bgMgdl = gs.glucose, v3Iob = v3IobNow,
                        v3Req = V3Text.insulinReq(rt3), v3Smb = V3Text.units(rt3) ?: 0.0, v3SmbDelivered = v3SmbDelivered,
                        v3Basal = v3Basal, v3BasalReal = v3BasalReal, v4Req = rt4.insulinReq, v4Smb = v4Smb, v4Basal = v4Basal,
                        v4Iob = iobArray[0].iob, v3Reason = reason3, v4Reason = rt4.reason.toString(), error = null,
                    )
                )
            } catch (e: Exception) {
                out.add(
                    CycleOut(
                        now, V3Text.bg(rt3) ?: 0.0, 0.0, V3Text.insulinReq(rt3), V3Text.units(rt3) ?: 0.0, db.smbSum(now, next), 0.0,
                        0.0, null, 0.0, 0.0, 0.0, reason3, "", "${e::class.simpleName}: ${e.message}"
                    )
                )
            }
        }
        return out
    }

    // ---- report -------------------------------------------------------------------------------------------------------

    private fun f(v: Double?) = if (v == null) "" else "%.2f".format(v)
    private fun q(s: String) = "\"" + s.replace("\"", "'") + "\""

    private fun write(outDir: File, name: String, rows: List<CycleOut>) {
        File(outDir, "$name-cycles.csv").printWriter().use { w ->
            w.println("time,bg_mmol,iob_v3,iob_v4input,insreq_v3,insreq_v4,smb_v3_asked,smb_v3_real,smb_v4,basal_v3_sim,basal_v3_real,basal_v4_sim,markers,error")
            rows.forEach { r ->
                w.println(
                    listOf(
                        hhmm.format(Instant.ofEpochMilli(r.time)), "%.1f".format(r.bgMgdl / 18.0), f(r.v3Iob), f(r.v4Iob), f(r.v3Req), f(r.v4Req),
                        f(r.v3Smb), f(r.v3SmbDelivered), f(r.v4Smb), "%.3f".format(r.v3Basal), "%.3f".format(r.v3BasalReal), "%.3f".format(r.v4Basal),
                        q(markerDiff(r.v3Reason, r.v4Reason)), q(r.error ?: "")
                    ).joinToString(",")
                )
            }
        }
        File(outDir, "$name-hours.csv").printWriter().use { w ->
            w.println("hour,cycles,smb_v3_asked,basal_v3_sim,total_v3_sim,smb_v3_real,basal_v3_real,total_v3_real,smb_v4,basal_v4_sim,total_v4,diff_v4_minus_v3_sim,diff_v4_minus_v3_real,uambst1st_cycles")
            val byHour = rows.groupBy { dayHour.format(Instant.ofEpochMilli(it.time)) }.toSortedMap()
            fun line(label: String, rs: List<CycleOut>) {
                val s3 = rs.sumOf { it.v3SmbDelivered }
                val b3 = rs.sumOf { it.v3BasalReal }
                val a3 = rs.sumOf { it.v3Smb }
                val m3 = rs.sumOf { it.v3Basal }
                val s4 = rs.sumOf { it.v4Smb }
                val b4 = rs.sumOf { it.v4Basal }
                w.println("$label,${rs.size},${f(a3)},${f(m3)},${f(a3 + m3)},${f(s3)},${f(b3)},${f(s3 + b3)},${f(s4)},${f(b4)},${f(s4 + b4)},${f(s4 + b4 - a3 - m3)},${f(s4 + b4 - s3 - b3)},${rs.count { it.v4Reason.contains("UamBst1st") }}")
            }
            byHour.forEach { (h, rs) -> line(h, rs) }
            line("TOTAL", rows)
        }
        File(outDir, "$name-top.txt").printWriter().use { w ->
            rows.filter { it.error == null }.sortedByDescending { abs(it.v4Smb - it.v3SmbDelivered) }.take(25).forEach { r ->
                w.println("== ${hhmm.format(Instant.ofEpochMilli(r.time))} BG ${"%.1f".format(r.bgMgdl / 18.0)} IOB ${f(r.v4Iob)}  v3 SMB ${f(r.v3SmbDelivered)} (asked ${f(r.v3Smb)}, Req ${f(r.v3Req)})  v4 SMB ${f(r.v4Smb)} (Req ${f(r.v4Req)})")
                w.println("   ${markerDiff(r.v3Reason, r.v4Reason)}")
                w.println("   v3: ${r.v3Reason.takeLast(700)}")
                w.println("   v4: ${r.v4Reason.takeLast(700)}")
            }
        }
    }

    @Test
    fun replay() {
        val logPath = setting("AUTOISF_REPLAY_LOG")
        assumeTrue(logPath != null, "AUTOISF_REPLAY_LOG not set: replay skipped")
        val dbDir = setting("AUTOISF_REPLAY_DB")?.let { File(it) }
        val outDir = File(setting("AUTOISF_REPLAY_OUT") ?: File(dbDir ?: File(logPath!!).parentFile, "replay-out").path).apply { mkdirs() }
        val day = setting("AUTOISF_REPLAY_DAY") // yyyy-MM-dd local, optional

        var cycles = V3LogParser.parse(logPath!!.split(File.pathSeparator).map { File(it) })
        if (day != null) cycles = cycles.filter { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate().toString() == day }
        val db = Db(dbDir, ::csv)
        val notes = linkedSetOf<String>()
        val open = run(cycles, db, corrected = false, notes = notes)
        val corrected = run(cycles, db, corrected = true, notes = notes)
        write(outDir, "open", open)
        write(outDir, "corrected", corrected)
        File(outDir, "notes.txt").printWriter().use { w ->
            w.println("cycles: ${cycles.size}, first ${cycles.firstOrNull()?.let { hhmm.format(Instant.ofEpochMilli(it.timestamp)) }}, last ${cycles.lastOrNull()?.let { hhmm.format(Instant.ofEpochMilli(it.timestamp)) }}")
            w.println("errors open: ${open.count { it.error != null }}, corrected: ${corrected.count { it.error != null }}")
            open.mapNotNull { it.error }.distinct().take(5).forEach { w.println("  error: $it") }
            notes.forEach { w.println(it) }
        }
        println("AUTOISF_REPLAY done: ${cycles.size} cycles -> ${outDir.absolutePath}")
    }
}
