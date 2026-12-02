package app.aaps.ui.compose.quickLaunch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.ui.compose.LocalLargeQuickLaunchLandscape
import app.aaps.core.ui.compose.LocalPreferences

internal val LocalLargeQuickLaunchScreen = staticCompositionLocalOf { false }

@Composable
internal fun largeQuickLaunchEnabled(): Boolean {
    if (LocalInspectionMode.current) return false
    val large by LocalPreferences.current.observe(BooleanNonKey.QuickLaunchLargeButtons).collectAsStateWithLifecycle()
    return large
}

@Composable
internal fun QuickLaunchScreenSizing(
    large: Boolean,
    extraFontScale: Float = 1f,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val baseScale = if (LocalLargeQuickLaunchLandscape.current) 1f else 1.5625f
    val screenDensity = if (large) Density(density.density, density.fontScale * baseScale * extraFontScale) else density
    CompositionLocalProvider(
        LocalDensity provides screenDensity,
        LocalLargeQuickLaunchScreen provides large,
        content = content
    )
}
