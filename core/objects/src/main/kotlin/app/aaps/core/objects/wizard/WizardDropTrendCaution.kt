package app.aaps.core.objects.wizard

import app.aaps.core.data.time.T
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.LongKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.round
import kotlin.math.floor
import kotlin.math.min

/**
 * Downtrend caution rule for the Bolus Wizard dialog (added 2026-09-30, per explicit request, after a
 * real episode: BG peaked at a modest 5.8-5.9 mmol with IOB pushed to 4.21U by a manual bolus and ongoing
 * SMBs, then fell continuously for ~75 minutes down to 3.7 mmol -- right at the edge of real Alarm-hypo
 * range. So this rule is a separate, narrower caution layer from WizardRecentEntry (which only looks at
 * "was BG already low"): it looks at the CURRENT trend, a forward-looking signal, AND (see path 2 below)
 * how much IOB is already committed relative to how little BG has actually risen.
 *
 * TWO INDEPENDENT trigger paths (either alone is enough) -- added as two paths, not one AND condition,
 * specifically because at the real episode's actual peak (where the risky IOB buildup happened), live
 * Delta was still +0.22 -- deltas didn't turn negative until ~10 minutes later. A delta-only rule checked
 * at calc time would have missed the actual over-delivery; path 2 exists to catch that case directly.
 *
 * Path 1 (fast fall): ALL of
 *  - Delta <= -0.15 mmol AND SDelta <= -0.10 mmol. 2026-10-22, per explicit request: LDelta is no longer needed.
 *    The 22 Oct hypo: a 2.5U meal bolus at BG 7.2 with 3.0U on board, Delta -0.31, SDelta -0.25, HP1 4.0, but
 *    LDelta only -0.02 because BG had been falling for 15 minutes. The old three-delta rule missed it.
 *  - AND EITHER current BG < 6.0 mmol, OR the live HP1 (hypoPrediction1Mmol, cached by
 *    OpenAPSAutoISFPlugin every cycle into ApsAutoIsfLastCycleHp1MilliMmol -- see that LongKey's own doc
 *    comment) is < 5.0 mmol.
 *
 * Path 2 (IOB disproportionate to the actual rise): current total IOB (U) exceeds [IOB_PER_MMOL_RISE]
 * times however much BG has actually risen (mmol) from its own recent low (see recentBgRiseMgdl-style
 * lookback in WizardDialog). Real episode: BG rose only ~0.5 mmol (5.4->5.9) while IOB reached ~4.2U, a
 * ratio of ~8.4 U/mmol -- IOB_PER_MMOL_RISE=3.0 is a first-cut, deliberately not tightly calibrated
 * threshold (one anecdotal episode), picked to flag well before that ratio while still leaving real
 * headroom for an ordinary correction. Not yet checked against a case that needed full-strength dosing
 * and would have been wrongly capped by this -- watch for that before trusting the number. A rise floored
 * at 0.1 mmol avoids a division-by-tiny-number blowup when BG has barely moved off its recent low.
 *
 * When path 1 applies: both the max bolus in force AND wiz% (percentageCorrection) are scaled to 50%
 * for that one calculation. Path 2 is scaled (2026-12-14, per explicit request, see [path2Scale]): the cut grows with
 * the IOB that the rise does not explain, from none to 50%. Before, any IOB over 0.3 U at a flat BG under 5.5 halved
 * the dose (14 Dec, 18:24: 0.5 U IOB at BG 5.5 halved a meal bolus to 1.25 U). Both are calc-scoped only: the standing SafetyMaxBolus and OverviewBolusPercentage are
 * not changed. The max bolus half was removed on 18 Oct with the low-BG max bolus rules and put back on 22 Oct
 * (per explicit request, [scaledMaxBolus]): the Bolus Wizard dialog writes it for the calculation, QuickWizard
 * lowers it for that one press the same way as the recent-entry rule.
 *
 * Changed 2026-10-02, per explicit request: DOES now feed DelayedBolusWorker (reversing this class's
 * original "deliberately does NOT touch DelayedBolusWorker" design) -- the withheld amount is a real,
 * separate insulin need that was otherwise just being permanently discarded, with nothing else in the
 * pipeline aware it was ever owed. BolusWizard's existing DelayedBolusWorker trigger (profile=50%/
 * recent50/walkingSoon, each computing their own "true fullRequired vs what was actually given") gets
 * this rule's own cut added as a fourth reason (BolusWizard.cautionFullRequired, see [percentCut]), reusing that
 * mechanism's entire existing machinery (5min polling up to 80min, requires a CONFIRMED RISE to release
 * -- BG>5.0 and Delta/SDelta/LDelta all rising, not just "not unsafe") rather than building a parallel
 * system. That rising-BG bar is actually a better fit here than a looser "not unsafe" gate would be,
 * since this rule only ever fires because BG looked risky in the first place -- the withheld amount
 * should only come back once that's genuinely confirmed to have turned around.
 */
object WizardDropTrendCaution {
    const val SCALE = 0.5
    const val BGL_THRESHOLD_MGDL = 108.1 // 6.0 mmol
    const val HP1_THRESHOLD_MMOL = 5.0
    const val DELTA_THRESHOLD_MGDL = -2.7 // -0.15 mmol
    const val SDELTA_THRESHOLD_MGDL = -1.8 // -0.10 mmol
    const val IOB_PER_MMOL_RISE = 3.0
    const val PATH2_BGL_CEILING_MGDL = 99.1 // 5.5 mmol
    // Path 2 is scaled (2026-12-14): no cut while IOB is at most this much over IOB_PER_MMOL_RISE x rise ...
    const val PATH2_NO_CUT_EXCESS_U = 1.0
    // ... and the full SCALE cut from this much over it. Linear in between, in steps of SCALE_STEP.
    const val PATH2_FULL_CUT_EXCESS_U = 4.0
    const val SCALE_STEP = 0.05
    private const val MMOL_TO_MGDL = 18.0182

    /** Path 2 -- see class doc comment. [bgRiseMgdl] may be <= 0 (BG flat or falling, not risen at all);
     *  floored at 0.1 mmol so that reads as "essentially no rise to justify this much IOB," not a divide-by-zero. */
    fun iobDisproportionateToRise(iobUnits: Double, bgRiseMgdl: Double): Boolean {
        val riseMmol = (bgRiseMgdl / MMOL_TO_MGDL).coerceAtLeast(0.1)
        return iobUnits > riseMmol * IOB_PER_MMOL_RISE
    }

    /** Path 2's factor (2026-12-14): 1.0 (no cut) while IOB is at most [PATH2_NO_CUT_EXCESS_U] over what the rise
     *  explains, [SCALE] from [PATH2_FULL_CUT_EXCESS_U] over it, linear in between, rounded to [SCALE_STEP]. */
    fun path2Scale(iobUnits: Double, bgRiseMgdl: Double): Double {
        val riseMmol = (bgRiseMgdl / MMOL_TO_MGDL).coerceAtLeast(0.1)
        val excess = iobUnits - riseMmol * IOB_PER_MMOL_RISE
        val part = ((excess - PATH2_NO_CUT_EXCESS_U) / (PATH2_FULL_CUT_EXCESS_U - PATH2_NO_CUT_EXCESS_U)).coerceIn(0.0, 1.0)
        val raw = 1.0 - (1.0 - SCALE) * part
        return (Math.round(raw / SCALE_STEP) * SCALE_STEP).coerceIn(SCALE, 1.0)
    }

    /** The factor for this calculation: 1.0 = no caution, [SCALE] = the full cut. Path 1 always gives [SCALE], path 2
     *  gives [path2Scale]; the lower one wins. [hp1Mmol] null never satisfies path 1's HP1 half of its OR. */
    fun scale(delta: Double, shortAvgDelta: Double, bgMgdl: Double, hp1Mmol: Double?, iobUnits: Double, bgRiseMgdl: Double): Double {
        val fastFall = delta <= DELTA_THRESHOLD_MGDL && shortAvgDelta <= SDELTA_THRESHOLD_MGDL
        val lowOrPredictedLow = bgMgdl < BGL_THRESHOLD_MGDL || (hp1Mmol != null && hp1Mmol < HP1_THRESHOLD_MMOL)
        val path1 = fastFall && lowOrPredictedLow
        // 2026-10-02: path 2 had no BG ceiling at all, so a large FPU-driven correction bolus
        // started from an already-elevated BG (big IOB, only a small recent "rise" to compare
        // against) could trip this and get halved even though BG was high, not low -- gated to the
        // same low-BG territory path 1 already lives in, per explicit request.
        val path1Scale = if (path1) SCALE else 1.0
        val path2Scale = if (bgMgdl < PATH2_BGL_CEILING_MGDL) path2Scale(iobUnits, bgRiseMgdl) else 1.0
        return min(path1Scale, path2Scale)
    }

    fun applies(delta: Double, shortAvgDelta: Double, bgMgdl: Double, hp1Mmol: Double?, iobUnits: Double, bgRiseMgdl: Double): Boolean =
        scale(delta, shortAvgDelta, bgMgdl, hp1Mmol, iobUnits, bgRiseMgdl) < 1.0

    /** The full check with live data: deltas, the HP1 that OpenAPSAutoISFPlugin caches every cycle, total IOB and the
     *  BG rise from its own low in the last [WizardRecentEntry.WINDOW_MINUTES]. Used by the Bolus Wizard dialog and by
     *  QuickWizard buttons, so both give the same dose. No glucose status means no caution. */
    fun scaleNow(
        bgMgdl: Double, glucoseStatusProvider: GlucoseStatusProvider, preferences: Preferences,
        iobCobCalculator: IobCobCalculator, persistenceLayer: PersistenceLayer, dateUtil: DateUtil
    ): Double {
        val gs = glucoseStatusProvider.getGlucoseStatusData() ?: return 1.0
        val hp1Cached = preferences.get(LongKey.ApsAutoIsfLastCycleHp1MilliMmol)
        val hp1Mmol = if (hp1Cached != 0L) hp1Cached / 1000.0 else null
        val iobUnits = iobCobCalculator.calculateIobFromBolus().round().iob +
            iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round().basaliob
        val from = dateUtil.now() - T.mins(WizardRecentEntry.WINDOW_MINUTES).msecs()
        // <= 0 (or no readings at all) means "not risen"; iobDisproportionateToRise() floors that to 0.1 mmol.
        val recentMin = persistenceLayer.getBgReadingsDataFromTimeToTime(from, dateUtil.now(), ascending = true).minOfOrNull { it.value }
        val riseMgdl = if (recentMin == null) 0.0 else bgMgdl - recentMin
        return scale(gs.delta, gs.shortAvgDelta, bgMgdl, hp1Mmol, iobUnits, riseMgdl)
    }

    /** Max bolus scaled by [scale] (from [scaleNow]), rounded down to the pump step, at least one step and never above [base]. */
    fun scaledMaxBolus(base: Double, bolusStep: Double, scale: Double): Double {
        val step = if (bolusStep > 0.0) bolusStep else 0.05
        val scaled = floor(base * scale / step + 1e-6) * step
        val rounded = Math.round(scaled * 1000.0) / 1000.0
        return min(base, rounded.coerceAtLeast(min(base, step)))
    }

    /** The insulin a lower percent removed (2026-12-14): [totalBeforePercent] times ([percentWithoutCaution] minus
     *  [percentUsed]), 0 when the percent was not lowered. The delayed part's real need is the dose plus this. */
    fun percentCut(totalBeforePercent: Double, percentWithoutCaution: Double, percentUsed: Double): Double {
        val cut = percentWithoutCaution - percentUsed
        if (cut <= 0.0 || totalBeforePercent <= 0.0) return 0.0
        return totalBeforePercent * cut / 100.0
    }

    /** Wiz% scaled by [scale] (from [scaleNow]), rounded down to a whole percent, floor 1. */
    fun scaledWizPercent(basePercent: Int, scale: Double): Int = (basePercent * scale + 1e-6).toInt().coerceAtLeast(1)
}
