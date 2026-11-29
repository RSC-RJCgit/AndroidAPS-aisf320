package app.aaps.ui.compose.quickLaunch

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

/** Search and Settings positions in root coordinates, once the top bar has been laid out. */
class QuickLaunchAnchor {

    var searchBounds by mutableStateOf<Rect?>(null)
    var settingsBounds by mutableStateOf<Rect?>(null)
}
