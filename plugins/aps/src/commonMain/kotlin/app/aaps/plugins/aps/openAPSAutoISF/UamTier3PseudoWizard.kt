package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.data.model.BCR
import kotlin.math.round

/** Fixed carb label on the Tier 3 calc row. It is not a meal and it does not change the dose. */
internal const val UAM_TIER3_PLACEHOLDER_CARBS_G = 10.0

/** Same 1.0 and 1.5 ratios the wizard uses for 10 g. Scheduled as a Warsaw FPU series. */
internal const val UAM_TIER3_PLACEHOLDER_FAT_G = 10
internal const val UAM_TIER3_PLACEHOLDER_PROTEIN_G = 15

/**
 * How big a Tier 3 UAM boost has to be, as a share of max IOB, before it gets a calc row and a protein/fat series
 * (2026-12-20, per explicit request; was a flat 1 U, and the Virtual pump only). A share, not a fixed number of units, so it
 * keeps step with the max IOB setting instead of drifting away from it.
 *
 * 2026-12-24, per explicit request: 7.5% instead of 10%, so smaller boosts start a series as well. At a max IOB of about
 * 9.3 U the line moves from 0.93 U to 0.70 U.
 */
internal const val UAM_BOOST_FPU_MAX_IOB_SHARE = 0.075

/**
 * When the first part of that series is due, in minutes (2026-12-20, per explicit request). An hour, not the usual half, so
 * the first check reads what the boost itself did rather than the rise that caused it.
 */
internal const val UAM_BOOST_FPU_FIRST_DELAY_MIN = 60

/**
 * A calc row for a Tier 3 SMB that is already requested.
 *
 * Returns null below [minUnits]. The row does not insert a bolus or carbs. The 10 g carbs are a fixed label. The 10 g fat
 * and 15 g protein are scheduled separately by the plugin as a Warsaw FPU series.
 */
internal fun uamTier3PseudoWizardEntry(
    timestamp: Long,
    smbDelivered: Double,
    glucoseMgdl: Double,
    targetLowMgdl: Double,
    targetHighMgdl: Double,
    isfMgdl: Double,
    ic: Double,
    profileName: String,
    minUnits: Double,
): BCR? {
    if (smbDelivered < minUnits) return null
    val carbs = UAM_TIER3_PLACEHOLDER_CARBS_G
    val fat = UAM_TIER3_PLACEHOLDER_FAT_G
    val protein = UAM_TIER3_PLACEHOLDER_PROTEIN_G
    return BCR(
        timestamp = timestamp,
        targetBGLow = targetLowMgdl,
        targetBGHigh = targetHighMgdl,
        isf = isfMgdl,
        ic = ic,
        bolusIOB = 0.0,
        wasBolusIOBUsed = false,
        basalIOB = 0.0,
        wasBasalIOBUsed = false,
        glucoseValue = glucoseMgdl,
        wasGlucoseUsed = glucoseMgdl > 0.0,
        glucoseDifference = 0.0,
        glucoseInsulin = 0.0,
        glucoseTrend = 0.0,
        wasTrendUsed = false,
        trendInsulin = 0.0,
        cob = 0.0,
        wasCOBUsed = false,
        cobInsulin = 0.0,
        carbs = carbs,
        wereCarbsUsed = false,
        carbsInsulin = 0.0,
        otherCorrection = 0.0,
        wasSuperbolusUsed = false,
        superbolusInsulin = 0.0,
        wasTempTargetUsed = false,
        totalInsulin = smbDelivered,
        percentageCorrection = 100,
        profileName = profileName,
        note = "UAM Tier 3 pseudo-wizard: placeholder ${carbs.toInt()}g carbs, " +
            "FPU fat=${fat}g protein=${protein}g scheduled as a Warsaw series. Carbs not entered. Loop SMB ${twoDecimals(smbDelivered)}U."
    )
}

private fun twoDecimals(value: Double): String {
    val hundredths = round(value * 100.0).toInt()
    val whole = hundredths / 100
    val fraction = (hundredths % 100).toString().padStart(2, '0')
    return "$whole.$fraction"
}
