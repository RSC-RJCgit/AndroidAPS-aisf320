package app.aaps.core.objects.wizard

import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.objects.extensions.round
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * The wizard percent from BG (2026-12-17, per explicit request). It replaces the standing wizard percent; with "Unreliable
 * SMBs" or a QuickWizard button's own percent it can only lower that percent. BG is the shown value (one decimal, mmol),
 * SDelta is the short average delta in mmol per 5 minutes:
 *
 *  - BG under 5.0: 50
 *  - BG 5.0 to 5.4: 50 when SDelta is under -0.1, else 75
 *  - BG 5.5 to 7.4: 90
 *  - BG 7.5 or more and SDelta under -0.1 (falling): 90
 *  - BG 9.5 or more, SDelta 0 or more and IOB under 2 U: 110
 *  - other BG 7.5 or more: 100
 *
 * The falling-BG caution ([WizardDropTrendCaution]) still applies; it is worked out from the percent before this band, and
 * the lower of the two is used, so they do not stack. What the band cuts below the standing percent is given later, like the
 * caution's cut, when "Give rest later" is ticked.
 */
object WizardBgBand {

    /** The band percent, or null when there is no BG (then the standing percent is used). */
    fun percent(bgMgdl: Double?, shortAvgDeltaMgdl: Double?, iobUnits: Double): Int? {
        if (bgMgdl == null || bgMgdl <= 0.0 || bgMgdl >= 999.0) return null
        val bg = shownMmol(bgMgdl)
        val sDelta = (shortAvgDeltaMgdl ?: 0.0) / MGDL_PER_MMOL
        val falling = sDelta < -0.1 - EPS
        return when {
            bg < 5.0                                       -> 50
            bg < 5.5                                       -> if (falling) 50 else 75
            bg < 7.5                                       -> 90
            falling                                        -> 90
            bg >= 9.5 && sDelta >= -EPS && iobUnits < 2.0 -> 110
            else                                           -> 100
        }
    }

    /** [percent] with the live short average delta and IOB (bolus plus basal), as [WizardDropTrendCaution.scaleNow]. */
    fun percentNow(bgMgdl: Double, glucoseStatusProvider: GlucoseStatusProvider, iobCobCalculator: IobCobCalculator): Int? {
        val sDelta = glucoseStatusProvider.getGlucoseStatusData()?.shortAvgDelta
        val iobUnits = iobCobCalculator.calculateIobFromBolus().round().iob +
            iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round().basaliob
        return percent(bgMgdl, sDelta, iobUnits)
    }

    /**
     * The percent this calculation starts from, before the falling-BG caution: [band] replaces [standing], except that with
     * [onlyLower] (Unreliable SMBs, or a button's own percent) it can only lower it.
     */
    fun startPercent(standing: Int, band: Int?, onlyLower: Boolean): Int =
        when {
            band == null -> standing
            onlyLower    -> min(standing, band)
            else         -> band
        }

    private fun shownMmol(mgdl: Double): Double = (mgdl / MGDL_PER_MMOL * 10.0).roundToLong() / 10.0

    private const val MGDL_PER_MMOL = 18.0182
    private const val EPS = 1e-6
}
