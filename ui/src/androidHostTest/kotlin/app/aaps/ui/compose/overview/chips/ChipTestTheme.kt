package app.aaps.ui.compose.overview.chips

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.preference.PreviewPreferences

/**
 * MaterialTheme plus the Preferences the chips need. Several chips read LocalPreferences for the large-button mode, and the
 * composition local has no default: without this a chip test fails with "No Preferences provided". PreviewPreferences answers
 * every key with its own default, so no key has to be stubbed here one at a time.
 */
@Composable
internal fun ChipTestTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPreferences provides PreviewPreferences) {
        MaterialTheme(content = content)
    }
}
