package app.aaps.core.data.model

/**
 * One AutoISF loop result. The four factors and the final factor are what the history table
 * and the graph colours read. 1.0 means that factor did not move the ISF.
 */
data class AIV(
    val timestamp: Long,
    val acceIsf: Double,
    val bgIsf: Double,
    val ppIsf: Double,
    val duraIsf: Double,
    val finalIsf: Double,
    val glucose: Double,
    val delta: Double,
    val shortAvgDelta: Double,
    val longAvgDelta: Double,
    val bgAcceleration: Double,
    val iob: Double,
    val smbDelivered: Double,
    /** UKF-smoothed raw glucose, mg/dL. 0 means this row has none. */
    val ukfRawBgl: Double = 0.0,
    /**
     * Effective IOB threshold in units. When the percent is 100 this is max IOB.
     * 0 means this row was stored before the line existed.
     */
    val iobThEffective: Double = 0.0,
    /** Target glucose for this loop, mg/dL. 0 means this row was stored before the column existed. */
    val targetMgdl: Double = 0.0,
    /**
     * The middle of the SMB offset band in mg/dL: the profile target plus the offset, capped at 126 mg/dL. This is not the
     * loop target, which a temp target moves. 0.0 when the row predates this field or came from a master that does not send
     * it (2027-01-01, per explicit request).
     */
    val targetBgOffsetMgdl: Double = 0.0,
    /** Unannounced meal, in grams. 0 means none, or the row is old. */
    val uamCarbImpact: Double = 0.0,
    /** SMB delivery ratio in force for this loop. */
    val smbDeliveryRatio: Double = 0.0,
    /** Acceleration weight in force for this loop. */
    val acceIsfWeight: Double = 0.0,
    /** Post-prandial weight in force for this loop. */
    val ppIsfWeight: Double = 0.0,
    /** Libre calibration slope in force for this loop. */
    val fslCalSlope: Double = 0.0,
    /** Carbs still on board, grams. */
    val cob: Double = 0.0,
    /** Running basal rate, U/h. */
    val basal: Double = 0.0,
    /** Care-portal notes written during this loop. Empty when there were none. */
    val note: String = "",
    /**
     * The running profile and its tier at this loop, e.g. "Standard 2 · tAS" or "Standard 2 50% · tCL" (2026-12-06, per
     * explicit request: the graph pill shows it). Empty for loops before this field existed.
     */
    val profileTier: String = "",
)
