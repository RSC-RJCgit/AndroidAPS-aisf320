package app.aaps.plugins.aps.openAPSAutoISF

import app.aaps.core.data.model.BCR
import app.aaps.core.objects.wizard.WarsawFpuPlan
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
 * Returns null below [minUnits]. The row does not insert a bolus or carbs. The 10 g carbs are a fixed label. The fat and
 * protein are scheduled separately by the plugin as a Warsaw FPU series.
 *
 * 2026-12-25, per explicit request: [fatGrams], [proteinGrams] and [plan] say what the series really is, so the row can be
 * read back later against the insulin it added. The grams are the caller's, after the activity factor has scaled them: the
 * note used to print the unscaled 10 and 15 while the series the plugin scheduled was half that size during a walk.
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
    fatGrams: Int = UAM_TIER3_PLACEHOLDER_FAT_G,
    proteinGrams: Int = UAM_TIER3_PLACEHOLDER_PROTEIN_G,
    plan: WarsawFpuPlan? = null,
): BCR? {
    if (smbDelivered < minUnits) return null
    val carbs = UAM_TIER3_PLACEHOLDER_CARBS_G
    val fat = fatGrams
    val protein = proteinGrams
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
            "FPU fat=${fat}g protein=${protein}g${warsawPlanText(plan)} scheduled as a Warsaw series. " +
            "Carbs not entered. Loop SMB ${twoDecimals(smbDelivered)}U."
    )
}

/**
 * The size of the series the grams make, in the same words the wizard's own note uses, or "" when the caller gave no plan.
 * The duration cap can only take a share on the 8 hour tier, so for these grams it never does, but it is said when it does.
 */
private fun warsawPlanText(plan: WarsawFpuPlan?): String {
    if (plan == null) return ""
    val capped = if (plan.capped) " [CAPPED, full tier=${twoDecimals(plan.fullTierInsulin)}U]" else ""
    return " -> ${plan.numDoses} x ${twoDecimals(plan.perDoseInsulin)}U = ${twoDecimals(plan.totalInsulin)}U " +
        "over ${plan.durationMinutes}min (Warsaw FPU=${twoDecimals(plan.fpu)})$capped"
}

private fun twoDecimals(value: Double): String {
    val hundredths = round(value * 100.0).toInt()
    val whole = hundredths / 100
    val fraction = (hundredths % 100).toString().padStart(2, '0')
    return "$whole.$fraction"
}
