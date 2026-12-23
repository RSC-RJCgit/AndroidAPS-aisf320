package app.aaps.core.objects.wizard

import app.aaps.core.interfaces.utils.Round

/** Allocate pump steps across the series without rounding every small part up independently. */
fun warsawPartUnits(total: Double, parts: Int, index: Int, step: Double): Double {
    if (!total.isFinite() || total <= 0 || parts <= 0 || index !in 1..parts || !step.isFinite() || step <= 0) return 0.0
    val before = Round.floorTo(total * (index - 1) / parts + step * 1e-9, step)
    val after = Round.floorTo(total * index / parts + step * 1e-9, step)
    return Round.roundTo((after - before).coerceAtLeast(0.0), step)
}

/** How old the newest reading may be before an FPU part counts it as missing (2026-12-24, per explicit request). */
const val WARSAW_BG_MAX_AGE_MINUTES = 15

/**
 * The most a part may be grown by units an earlier part could not give: twice what it was planned to be
 * (2026-12-24, per explicit request). What is over goes on to the part after it rather than being given now, so a
 * backlog spreads down the series instead of landing in one dose. insulinReq still caps what reaches the pump.
 */
fun warsawCarryAllowed(planned: Double, carried: Double): Double = carried.coerceAtMost(planned)

private const val MS_PER_MINUTE = 60_000L

/** True when there is no usable reading: none at all, or one older than [WARSAW_BG_MAX_AGE_MINUTES]. */
fun warsawSensorGap(glucoseMgdl: Double?, ageMs: Long?): Boolean =
    glucoseMgdl == null || glucoseMgdl <= 0.0 || ageMs == null || ageMs < 0L || ageMs > WARSAW_BG_MAX_AGE_MINUTES * MS_PER_MINUTE

/**
 * When a part stops waiting. An earlier part stops 10 minutes before the next one is due, because its units go on to that
 * part rather than being lost. The last part has its own 30 minutes. Both times move with the series when it slides for a
 * missing sensor: pass the slid due times.
 */
fun warsawDoseDeadlineMs(firstDueAt: Long, nextDueAt: Long?): Long =
    nextDueAt?.let { it - 10 * MS_PER_MINUTE } ?: (firstDueAt + 30 * MS_PER_MINUTE)
