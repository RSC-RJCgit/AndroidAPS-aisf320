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

/** The longest the last FPU part may wait on a missing sensor, on top of its own 30 minute window. */
const val WARSAW_NO_BG_MAX_WAIT_MINUTES = 120
