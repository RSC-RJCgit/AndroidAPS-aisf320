package app.aaps.ui.compose.overview.chips

import androidx.compose.runtime.Immutable
import app.aaps.core.interfaces.overview.IsfStep

/**
 * What the overview chips show.
 *
 * Kept in their own file rather than beside `ChipsViewModel`: these are plain values with no Android
 * in them, and every composable and preview that reads them can then be shared code.
 */
@Immutable
data class IobUiState(
    val text: String = "",
    val iobTotal: Double = 0.0,
    /** Which way the last loop run moves insulin, shown as the chip's icon (2026-12-14, see insulinDirection). */
    val direction: InsulinDirection = InsulinDirection.NONE
)

/**
 * @param slowAbsorption carbs absorbed slower than the minimum rate for a large part of the last hour, so COB
 *   may be too high (`slowAbsorptionWarning`); only while there is COB. Shown in the Upstream (U) graph mode only
 *   (2026-12-11 merge, per explicit request).
 */
@Immutable
data class CobUiState(
    val text: String = "",
    val carbsReq: Int = 0,
    val cobValue: Double = 0.0,
    val slowAbsorption: Boolean = false
)

@Immutable
data class SensitivityUiState(
    val asText: String = "",
    val isfFrom: String = "",
    val isfTo: String = "",
    val isfStep: IsfStep = IsfStep.SAME,
    val dialogText: String = "",
    val ratio: Double = 1.0,
    val isEnabled: Boolean = true,
    val hasData: Boolean = false,
    val autoIsfHistory: Boolean = false
)
