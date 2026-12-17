package app.aaps.core.data.model

/**
 * What kind of meal the carbs of a bolus calculator entry are (2026-11-05, per explicit request: copied from v4's
 * upstream Bread / Cake / Pizza meal type). The type splits the entered grams into carbs eaten now and extended
 * carbs (eCarbs) that start later and are spread over some hours.
 *
 * Bread is the plain case: all carbs now, no eCarbs. Cake and pizza move part of the carbs to eCarbs, because fat
 * and protein slow the rise. With split FPU doses ticked there are no eCarbs: with auto fat/protein ticked, the slow
 * share comes back as bigger fat and protein doses instead (see MealFpuFromCarbs.fatProtein).
 */
/**
 * How long the UAM boost stays out after very fast carbs were confirmed (2026-12-17, per explicit request, same as v4). The
 * calculator marks the time, the loop reads the mark. The next calculator bolus clears the mark, also inside the hour. Only
 * the UAM boost (Tier 3) is held off; every other SMB runs as usual.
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

    /**
     * Juice, glucose tablets, jelly beans and the like (2026-12-17, per explicit request): all carbs now, like bread, but it
     * also marks the time and the UAM boost stays out for [FAST_CARBS_BLOCK_MINUTES]. The rise is known about and already
     * bolused for, so a boost on top of it is what took BG from 8.7 to 3.8 on 17 Dec.
     */
    VERY_FAST(carbsPercent = 100, eCarbsPercent = 0, eCarbsDelayMinutes = 0, eCarbsDurationHours = 0);

    /** The part of [totalCarbs] that is eaten now and goes into the calculation. */
    fun carbsNow(totalCarbs: Int): Int = totalCarbs * carbsPercent / 100

    /** The part of [totalCarbs] that is entered as eCarbs, 0 for bread. */
    fun eCarbs(totalCarbs: Int): Int = totalCarbs * eCarbsPercent / 100

    companion object {

        /** A stored name; anything unknown (or a QuickWizard button saved before meal types) is [BREAD], which changes nothing. */
        fun fromName(name: String?): CarbsType = entries.firstOrNull { it.name == name } ?: BREAD
    }
}
