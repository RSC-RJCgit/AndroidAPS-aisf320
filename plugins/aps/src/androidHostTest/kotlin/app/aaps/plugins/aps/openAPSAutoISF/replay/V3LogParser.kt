package app.aaps.plugins.aps.openAPSAutoISF.replay

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.ZipInputStream
import kotlin.math.roundToLong

/**
 * One v3 (UKF3426) AutoISF loop cycle, as the v3 master writes it to its AAPS log with LTag.APS in
 * `OpenAPSAutoISFPlugin.invoke`. All values are the raw text after the log label.
 *
 * Replay harness only: not production code.
 */
internal class V3Cycle(
    /** RT timestamp of the v3 result. This is the `currentTime` that v3 gave to determine_basal. */
    val timestamp: Long,
    val glucoseStatus: String,
    val currentTemp: String,
    val iobData: String,
    val profile: String,
    val autosens: String,
    val meal: String,
    val microBolusAllowed: Boolean,
    val flatBGsDetected: Boolean,
    val autoIsfMode: Boolean,
    /** The whole `Result: RT(...)` text: v3 output, reason and console lines. */
    val result: String,
)

/**
 * Reads v3 master logs: a plain `.log`, a `.zip` (also a zip with hourly `.log.zip` files inside), or a folder of them.
 * A cycle starts at ">>> Invoking determine_basal AutoISF <<<" and ends at "Result: RT(". Lines are matched per thread.
 * The same cycle found in two files is kept once (keyed by its RT timestamp).
 */
internal object V3LogParser {

    private const val START = ">>> Invoking determine_basal AutoISF <<<"
    private const val GS = "Glucose status:"
    private const val CT = "Current temp:"
    private const val IOB = "IOB data:"
    private const val PROFILE = "Profile:"
    private const val AUTOSENS = "Autosens data:"
    private const val MEAL = "Meal data:"
    private const val SMB = "MicroBolusAllowed:"
    private const val FLAT = "flatBGsDetected:"
    private const val MODE = "AutoIsfMode:"
    private val labels = listOf(GS, CT, IOB, PROFILE, AUTOSENS, MEAL, SMB, FLAT, MODE)
    private val threadRegex = Regex("""^\S+ \[([^\]]+)]""")
    private val timestampRegex = Regex("""timestamp=(\d+)""")

    fun parse(inputs: List<File>): List<V3Cycle> {
        val byTime = HashMap<Long, V3Cycle>()
        inputs.forEach { input -> readAll(input) { lines -> parseLines(lines).forEach { byTime[it.timestamp] = it } } }
        return byTime.values.sortedBy { it.timestamp }
    }

    private fun readAll(file: File, consume: (Sequence<String>) -> Unit) {
        when {
            file.isDirectory              -> file.listFiles()?.sortedBy { it.name }?.forEach { readAll(it, consume) }
            file.name.endsWith(".zip")    -> file.inputStream().use { readZip(it, consume) }
            file.name.contains(".log")    -> file.bufferedReader().use { consume(it.lineSequence()) }
        }
    }

    // The stream of a zip entry must stay open for the next entry, so the reader here is never closed.
    private fun readZip(stream: InputStream, consume: (Sequence<String>) -> Unit) {
        val zip = ZipInputStream(stream)
        while (true) {
            val entry = zip.nextEntry ?: break
            when {
                entry.isDirectory             -> Unit
                entry.name.endsWith(".zip")   -> readZip(zip, consume)
                entry.name.contains(".log")   -> consume(BufferedReader(InputStreamReader(zip, Charsets.UTF_8)).lineSequence())
            }
        }
    }

    fun parseLines(lines: Sequence<String>): List<V3Cycle> {
        val pending = HashMap<String, HashMap<String, String>>()
        val cycles = mutableListOf<V3Cycle>()
        for (line in lines) {
            if (!line.contains("OpenAPSAutoISFPlugin.invoke")) continue
            val thread = threadRegex.find(line)?.groupValues?.get(1) ?: ""
            val msg = line.substringAfter("]: ", "")
            when {
                msg.startsWith(START)         -> pending[thread] = HashMap()
                msg.startsWith("Result: RT(") -> {
                    val fields = pending.remove(thread) ?: continue
                    val ts = timestampRegex.find(msg)?.groupValues?.get(1)?.toLongOrNull() ?: continue
                    if (listOf(GS, CT, IOB, PROFILE, AUTOSENS, MEAL).any { it !in fields }) continue
                    cycles.add(
                        V3Cycle(
                            timestamp = ts,
                            glucoseStatus = fields.getValue(GS),
                            currentTemp = fields.getValue(CT),
                            iobData = fields.getValue(IOB),
                            profile = fields.getValue(PROFILE),
                            autosens = fields.getValue(AUTOSENS),
                            meal = fields.getValue(MEAL),
                            microBolusAllowed = fields[SMB]?.toBooleanStrictOrNull() ?: true,
                            flatBGsDetected = fields[FLAT]?.toBooleanStrictOrNull() ?: false,
                            autoIsfMode = fields[MODE]?.toBooleanStrictOrNull() ?: true,
                            result = msg.removePrefix("Result: "),
                        )
                    )
                }

                else                          -> {
                    val fields = pending[thread] ?: continue
                    labels.firstOrNull { msg.startsWith(it) }?.let { fields[it] = msg.substring(it.length).trim() }
                }
            }
        }
        return cycles
    }
}

/**
 * Turns Kotlin data class text, `Name(a=1.0, b=text, c=null)`, into a flat map of raw values.
 * Keys are identifiers, so a split before ", key=" is safe for the flat classes used here.
 */
internal fun dataClassFields(text: String): Map<String, String> {
    val body = text.trim().substringAfter('(').removeSuffix(")")
    if (body.isBlank()) return emptyMap()
    return body.split(Regex(""", (?=[A-Za-z_][A-Za-z0-9_]*=)""")).associate { part ->
        part.substringBefore('=') to part.substringAfter('=', "")
    }
}

internal val replayJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    isLenient = true
}

/**
 * Decodes data class text into a v4 class, using the v4 class's own field types. A v3 Double where v4 has an Int is
 * rounded (half_basal_exercise_target is printed as 6.9 by v3). v3 fields that v4 does not have are dropped.
 */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> decodeDataClass(serializer: KSerializer<T>, text: String): T {
    val raw = dataClassFields(text)
    val descriptor = serializer.descriptor
    val obj = HashMap<String, JsonElement>()
    for (i in 0 until descriptor.elementsCount) {
        val name = descriptor.getElementName(i)
        val value = raw[name] ?: continue
        val kind = descriptor.getElementDescriptor(i).kind
        obj[name] = when {
            value == "null"            -> JsonNull
            kind == PrimitiveKind.STRING -> JsonPrimitive(value)
            kind == PrimitiveKind.BOOLEAN -> JsonPrimitive(value.toBoolean())
            kind == PrimitiveKind.INT  -> JsonPrimitive(value.toDouble().roundToLong().toInt())
            kind == PrimitiveKind.LONG -> JsonPrimitive(value.toDouble().roundToLong())
            else                       -> value.toDoubleOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(value)
        }
    }
    return replayJson.decodeFromJsonElement(serializer, JsonObject(obj))
}

/** Values that v3 writes in its reason or console text, used for the extra state that the log lines above do not hold. */
internal object V3Text {

    fun double(text: String, pattern: String): Double? = Regex(pattern).find(text)?.groupValues?.get(1)?.toDoubleOrNull()
    fun int(text: String, pattern: String): Int? = Regex(pattern).find(text)?.groupValues?.get(1)?.toIntOrNull()

    /** Part of the RT text before the reason: insulinReq and units live there. */
    fun head(rt: String): String = rt.substringBefore(", reason=")

    fun units(rt: String): Double? = double(head(rt), """, units=(-?[\d.]+)""")
    fun insulinReq(rt: String): Double? = double(head(rt), """, insulinReq=(-?[\d.]+)""")
    fun bg(rt: String): Double? = double(head(rt), """, bg=(-?[\d.]+)""")

    private val tempRegex = Regex(""", duration=(null|\d+), rate=(null|-?[\d.]+), predBGs=""")

    /** The temp basal of the result: duration in minutes and rate in U/h. Null means "no change". */
    fun temp(rt: String): Pair<Int, Double>? {
        val m = tempRegex.findAll(rt).lastOrNull() ?: return null
        val duration = m.groupValues[1].toIntOrNull() ?: return null
        val rate = m.groupValues[2].toDoubleOrNull() ?: return null
        return duration to rate
    }

    fun reason(rt: String): String {
        val start = rt.indexOf(", reason=")
        val end = tempRegex.findAll(rt).lastOrNull()?.range?.first ?: rt.length
        return if (start < 0 || end <= start) "" else rt.substring(start + 9, end)
    }

    /** loop_wanted_smb, from the "Loop allows ..." line that loop_smb() writes. */
    fun loopWantedSmb(rt: String): String = when {
        rt.contains("Loop allows maximum power")       -> "fullLoop"
        rt.contains("Loop allows medium power")        -> "enforced"
        rt.contains("Loop power level temporarily capped") -> "iobTH"
        rt.contains("Loop allows minimal power")       -> "blocked"
        else                                           -> "AAPS"
    }
}
