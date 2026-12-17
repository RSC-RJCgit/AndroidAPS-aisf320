package app.aaps.core.data.model

/**
 * What kind of meal the carbs of a bolus wizard entry are. The type splits the entered grams into
 * carbs eaten now and extended carbs (eCarbs) that start later and are spread over some hours.
 *
 * Bread is the plain case: all carbs now, no eCarbs. Cake and pizza move part of the carbs to
 * eCarbs, because fat and protein slow the rise. The percentages are fixed, the same as the phone
 * wizard has always used.
 *
 * Very fast (2026-12-17, per explicit request) is juice, glucose tablets, jelly beans and the like:
 * all carbs now, like bread, but it also marks the time, and the UAM boost stays out for the next
 * hour (see FAST_CARBS_BLOCK_MINUTES). The rise is known about and already bolused for, so a boost
 * on top of it is what took BG from 8.7 to 3.8 on 17 Dec.
 */
/**
 * How long the UAM boost stays out after very fast carbs were confirmed (2026-12-17, per explicit request). The calculator
 * marks the time, the loop reads the mark. The next calculator bolus clears the mark, also inside the hour. Only the UAM
 * boost (Tier 3) is held off; every other SMB runs as usual.
 */
const val FAST_CARBS_BLOCK_MINUTES = 60

enum class CarbsType(
    val carbsPercent: Int,
    val eCarbsPercent: Int,
    val eCarbsDelayMinutes: Int,
    val eCarbsDurationHours: Int
) {

    BREAD(carbsPercent = 100, eCarbsPercent = 0, eCarbsDelayMinutes = 0, eCarbsDurationHours = 0),
    CAKE(carbsPercent = 90, eCarbsPercent = 20, eCarbsDelayMinutes = 60, eCarbsDurationHours = 2),
    PIZZA(carbsPercent = 80, eCarbsPercent = 35, eCarbsDelayMinutes = 60, eCarbsDurationHours = 3),
    VERY_FAST(carbsPercent = 100, eCarbsPercent = 0, eCarbsDelayMinutes = 0, eCarbsDurationHours = 0);

    /** The part of [totalCarbs] that is eaten now and goes into the calculation. */
    fun carbsNow(totalCarbs: Int): Int = totalCarbs * carbsPercent / 100

    /** The part of [totalCarbs] that is entered as eCarbs, 0 for bread. */
    fun eCarbs(totalCarbs: Int): Int = totalCarbs * eCarbsPercent / 100

    companion object {

        /**
         * A stored name; anything unknown (or a QuickWizard button saved before meal types) is [BREAD], which changes
         * nothing. Fork, 2026-10-22: a QuickWizard button gives the same split as the wizard.
         */
        fun fromName(name: String?): CarbsType = entries.firstOrNull { it.name == name } ?: BREAD
    }
}
