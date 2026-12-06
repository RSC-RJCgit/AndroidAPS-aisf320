package app.aaps.ui.compose.overview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.dialogs.LargeDialogText
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.overview.chips.SensitivityChip
import app.aaps.ui.compose.overview.chips.SensitivityUiState
import app.aaps.ui.compose.overview.chips.largeModeOn

@Composable
fun SensitivityChipBlock(
    state: SensitivityUiState,
    onDoubleClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (state.asText.isEmpty() && state.isfFrom.isEmpty() && !state.autoIsfHistory) return

    var showSensitivityDialog by remember { mutableStateOf(false) }
    val showSensitivityText = { if (state.dialogText.isNotEmpty()) showSensitivityDialog = true }
    // The AIV action in the oAPS row opens the table. This chip shows the sensitivity details.
    SensitivityChip(
        state = state,
        onClick = showSensitivityText,
        onDoubleClick = onDoubleClick,
        modifier = modifier
    )
    // Large text in large mode, like the chip (2026-12-06, per explicit request)
    if (showSensitivityDialog) LargeDialogText(largeModeOn()) {
        OkCancelDialog(
            title = stringResource(CoreUiStrings.sensitivity),
            message = state.dialogText,
            onConfirm = { showSensitivityDialog = false },
            onDismiss = { showSensitivityDialog = false }
        )
    }
}
