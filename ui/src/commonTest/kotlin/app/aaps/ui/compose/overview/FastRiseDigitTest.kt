package app.aaps.ui.compose.overview

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The digit under the SMB arrow (2026-12-24): the fast-rise factor times ten, as v3's PrepareTreatmentsDataWorker
 * reads it into BolusDataPoint.fastRiseLabel.
 */
class FastRiseDigitTest {

    @Test
    fun theFactorBecomesOneDigit() {
        assertEquals("7", fastRiseDigitFrom("microBolus = microBolus * 0.7 ; Microbolusing 0.15U."))
        assertEquals("8", fastRiseDigitFrom("microBolus = microBolus * 0.75 ; "))
    }

    @Test
    fun capsThatWereSkippedOrTaperedShowNothing() {
        // The reason still names the factor in both cases, but nothing capped the SMB, so v3 draws no digit.
        assertEquals("", fastRiseDigitFrom("microBolus = microBolus * 0.75 ; fast-rise caps skipped (shower)"))
        assertEquals("", fastRiseDigitFrom("microBolus = microBolus * 0.75 ; fast-rise caps tapered 5+10"))
    }

    @Test
    fun aReasonWithoutAFactorShowsNothing() {
        assertEquals("", fastRiseDigitFrom("fast rise 0.653  late FastRise skipped (HpBudget, HP2 6.4) "))
        assertEquals("", fastRiseDigitFrom("nothing here"))
    }
}
