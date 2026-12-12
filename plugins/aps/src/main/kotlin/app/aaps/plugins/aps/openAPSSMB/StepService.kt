package app.aaps.plugins.aps.openAPSSMB

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.util.Log
import kotlin.math.roundToLong

object StepService : SensorEventListener {

    private const val TAG = "StepService"
    private var previousStepCount = -1
    private val stepsMap = LinkedHashMap<Long, Int>()
    private const val fiveMinutesInMs = 300000
    private const val numOf5MinBlocksToKeep = 20

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        Log.i(TAG, "onAccuracyChanged: Sensor: $sensor; accuracy: $accuracy")
    }

    private fun currentTimeIn5Min(): Long {
        return (System.currentTimeMillis() / fiveMinutesInMs.toDouble()).roundToLong()
    }

    override fun onSensorChanged(sensorEvent: SensorEvent?) {
        sensorEvent ?: return

        val now = currentTimeIn5Min()
        val stepCount = sensorEvent.values[0].toInt()
        synchronized(stepsMap) {
        if(previousStepCount >= 0) {
            var recentStepCount = stepCount - previousStepCount
            if(stepsMap.contains(now)) {
                recentStepCount += stepsMap.getValue(now)
            }
            stepsMap[now] = recentStepCount
        }
        previousStepCount = stepCount

        if(stepsMap.size > numOf5MinBlocksToKeep) {
            val removeBefore = now - numOf5MinBlocksToKeep
            stepsMap.entries.removeIf { it.key < removeBefore}
        }
        }
    }

    /** The bins as "bin:count,...". Saved once a minute, so the step counts survive an app restart (2026-12-12). */
    fun savedBins(): String = synchronized(stepsMap) { encodeStepBins(stepsMap) }

    /** Puts back the bins saved before the restart. Old bins are dropped; a bin the sensor has already filled is kept. */
    fun restoreBins(saved: String) {
        val restored = decodeStepBins(saved, currentTimeIn5Min(), numOf5MinBlocksToKeep)
        synchronized(stepsMap) {
            for ((bin, count) in restored) if (!stepsMap.contains(bin)) stepsMap[bin] = count
        }
    }

    fun getRecentStepCount5Min(): Int {
        val now = currentTimeIn5Min() - 1
        return if(stepsMap.contains(now)) stepsMap.getValue(now) else 0
    }

    fun getRecentStepCount10Min(): Int {
        val tenMinAgo = currentTimeIn5Min() - 2
        return if(stepsMap.contains(tenMinAgo)) stepsMap.getValue(tenMinAgo) else 0
    }

    fun getRecentStepCount15Min(): Int {
        val fifteenMinAgo = currentTimeIn5Min() - 3
        return if(stepsMap.contains(fifteenMinAgo)) stepsMap.getValue(fifteenMinAgo) else 0
    }

    fun getRecentStepCount30Min(): Int {
        return getStepsInLastXMin(6)
    }

    fun getRecentStepCount60Min(): Int {
        return getStepsInLastXMin(12)
    }

    fun getRecentStepCount180Min(): Int {
        return getStepsInLastXMin(36)
    }

    private fun getStepsInLastXMin(numberOf5MinIncrements: Int): Int {
        var stepCount = 0
        val thirtyMinAgo = currentTimeIn5Min() - numberOf5MinIncrements
        synchronized(stepsMap) {
            for (entry in stepsMap.entries) {
                if (entry.key > thirtyMinAgo) {
                    stepCount += entry.value
                }
            }
        }
        return stepCount
    }

}

/** Step bins as "bin:count,bin:count" (2026-12-12, see [StepService.savedBins]). */
internal fun encodeStepBins(bins: Map<Long, Int>): String = bins.entries.joinToString(",") { "${it.key}:${it.value}" }

/** Reads [encodeStepBins] text back. Bins older than [binsKept] bins before [nowBin], in the future, or broken are left out. */
internal fun decodeStepBins(saved: String, nowBin: Long, binsKept: Int): Map<Long, Int> =
    saved.split(",").mapNotNull { part ->
        val bin = part.substringBefore(":").toLongOrNull()
        val count = part.substringAfter(":", "").toIntOrNull()
        if (bin == null || count == null || count < 0 || bin < nowBin - binsKept || bin > nowBin) null else bin to count
    }.toMap()