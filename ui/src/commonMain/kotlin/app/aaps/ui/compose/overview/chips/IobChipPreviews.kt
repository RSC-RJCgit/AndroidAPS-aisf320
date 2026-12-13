package app.aaps.ui.compose.overview.chips

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview(showBackground = true)
@Composable
internal fun IobChipPreview() {
    MaterialTheme {
        IobChip(state = IobUiState(text = "1.25 U", iobTotal = 1.25, direction = InsulinDirection.MORE), onClick = {})
    }
}

@Preview(showBackground = true)
@Composable
internal fun IobChipZeroPreview() {
    MaterialTheme {
        IobChip(state = IobUiState(text = "0.00 U", iobTotal = 0.0), onClick = {})
    }
}

@Preview(showBackground = true)
@Composable
internal fun IobChipLessPreview() {
    MaterialTheme {
        IobChip(state = IobUiState(text = "0.40 U", iobTotal = 0.4, direction = InsulinDirection.LESS), onClick = {})
    }
}
