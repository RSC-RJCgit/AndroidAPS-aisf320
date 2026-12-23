package app.aaps.ui.compose.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.semantics.Role
import app.aaps.core.interfaces.overview.graph.BgInfoData
import app.aaps.core.interfaces.overview.graph.BgRange
import app.aaps.core.keys.StringNonKey
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.LocalPreferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalLargeQuickLaunchLandscape
import app.aaps.core.ui.compose.icons.IcSettingsOff
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.overview.GraphModeChips
import app.aaps.ui.compose.quickLaunch.QuickLaunchAnchor
import app.aaps.ui.search.M3SearchBar
import app.aaps.ui.search.SearchUiState

/**
 * Main top bar with M3-style search bar.
 * Layout: Menu, Search, Settings, and current BG.
 *
 * @param searchUiState Current search UI state
 * @param onMenuClick Called when menu button is clicked
 * @param onPreferencesClick Called when preferences button is clicked
 * @param onSearchQueryChange Called when search query changes
 * @param onSearchClear Called when search query is cleared
 * @param onSearchActiveChange Called when search active state changes
 * @param isSimpleMode When true, shows the crossed Settings icon
 * @param compact Shorter bar for landscape so the graphs keep their height
 * @param graphModeChips Shows the S/U/D graph mode chips beside the search field (wide landscape overview, 2026-12-09)
 * @param bgInfo The current BG, shown small beside the search field so it never scrolls away (null shows nothing)
 * @param modifier Modifier for the component
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainTopBar(
    searchUiState: SearchUiState,
    onMenuClick: () -> Unit,
    onPreferencesClick: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchClear: () -> Unit,
    onSearchActiveChange: (Boolean) -> Unit,
    isSimpleMode: Boolean = false,
    compact: Boolean = false,
    graphModeChips: Boolean = false,
    bgInfo: BgInfoData? = null,
    modifier: Modifier = Modifier,
    quickLaunchAnchor: QuickLaunchAnchor? = null,
    largeBg: Boolean = false,
    /** A tap on the BG value (2026-12-10, per explicit request: switches large and normal mode). */
    onBgClick: (() -> Unit)? = null
) {
    val menuAnchor = if (quickLaunchAnchor == null) Modifier else Modifier.onGloballyPositioned { coordinates ->
        quickLaunchAnchor.menuBounds = Rect(coordinates.positionInRoot(), coordinates.size.toSize())
    }
    val searchBarAnchor = if (quickLaunchAnchor == null) Modifier else Modifier.onGloballyPositioned { coordinates ->
        quickLaunchAnchor.searchBounds = Rect(coordinates.positionInRoot(), coordinates.size.toSize())
    }
    val settingsAnchor = if (quickLaunchAnchor == null) Modifier else Modifier.onGloballyPositioned { coordinates ->
        quickLaunchAnchor.settingsBounds = Rect(coordinates.positionInRoot(), coordinates.size.toSize())
    }
    val settings: @Composable () -> Unit = {
        IconButton(onClick = onPreferencesClick, modifier = settingsAnchor) {
            Icon(
                imageVector = if (isSimpleMode) IcSettingsOff else Icons.Default.Settings,
                contentDescription = stringResource(CoreUiStrings.settings)
            )
        }
    }
    if (compact) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .fillMaxWidth()
                .height(AapsSpacing.compactTopBarHeight)
                .padding(horizontal = 4.dp)
        ) {
            IconButton(onClick = onMenuClick, modifier = menuAnchor) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = stringResource(CoreUiStrings.open_navigation)
                )
            }
            M3SearchBar(
                query = searchUiState.query,
                isActive = searchUiState.isSearchActive,
                onQueryChange = onSearchQueryChange,
                onClearClick = onSearchClear,
                onActiveChange = onSearchActiveChange,
                compact = true,
                modifier = Modifier.weight(1f).then(searchBarAnchor)
            )
            if (graphModeChips) GraphModeChips()
            settings()
            if (bgInfo != null) TopBarBgValue(bgInfo, compact = true, large = largeBg, onClick = onBgClick)
        }
        return
    }
    TopAppBar(
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 8.dp)
            ) {
                M3SearchBar(
                    query = searchUiState.query,
                    isActive = searchUiState.isSearchActive,
                    onQueryChange = onSearchQueryChange,
                    onClearClick = onSearchClear,
                    onActiveChange = onSearchActiveChange,
                    modifier = Modifier.weight(1f).then(searchBarAnchor)
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onMenuClick, modifier = menuAnchor) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = stringResource(CoreUiStrings.open_navigation)
                )
            }
        },
        actions = {
            if (graphModeChips) GraphModeChips()
            settings()
            if (bgInfo != null) TopBarBgValue(bgInfo, compact = false, large = largeBg, onClick = onBgClick)
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent
        ),
        windowInsets = WindowInsets(0),
        modifier = modifier
    )
}

/**
 * The current BG beside the search field (2026-10-27, per explicit request): the top bar never scrolls, so the BG is
 * always in view. Same rules as the big BG: coloured by range, struck through when the reading is old. It sits after
 * the search field, so a tap on it is never meant for search: a single tap switches large and normal mode
 * (2026-12-10, per explicit request), like a double tap on the BG circle.
 * Large mode makes it [TOP_BAR_BG_LARGE_SCALE] times bigger (2026-12-14, per explicit request; was 1.25, then 1.6): 42 sp in the
 * normal bar, 30 sp in the compact one. In wide landscape the theme already makes all text 1.5625 times bigger, so there
 * it keeps 1.25 (about 43 sp), under the 50 sp main BG.
 */
@Composable
private fun TopBarBgValue(info: BgInfoData, compact: Boolean, large: Boolean, onClick: (() -> Unit)? = null) {
    val style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge
    val largeScale = if (LocalLargeQuickLaunchLandscape.current) 1.25f else TOP_BAR_BG_LARGE_SCALE
    val config = LocalConfig.current
    val pump = LocalPreferences.current.observe(StringNonKey.ActivePluginPump).collectAsStateWithLifecycle().value
    // 2026-12-23, per explicit request: one colour per build, which an alert never changes, so this number says at a
    // glance which app is on screen. Client 1 is orange (was yellow). The range colours were only ever applied here,
    // and the big BG circle still colours itself by range, so nothing is lost: the low and high signal stays where
    // it is read. isOutdated still strikes the number through, which is not a colour.
    val color = when {
        config.AAPSCLIENT2 -> Color(0xFF009CFF)
        config.AAPSCLIENT1 -> TOP_BAR_BG_CLIENT1_COLOR
        config.APS && (!config.PUMPDRIVERS || pump == "VirtualPumpPlugin") -> Color.Magenta
        else -> AapsTheme.generalColors.bgInRange
    }
    Text(
        text = info.bgText,
        modifier = Modifier
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 4.dp),
        color = color,
        style = if (large) style.copy(fontSize = style.fontSize * largeScale) else style,
        fontWeight = FontWeight.Bold,
        textDecoration = if (info.isOutdated) TextDecoration.LineThrough else TextDecoration.None,
        maxLines = 1
    )
}

private const val TOP_BAR_BG_LARGE_SCALE = 1.9f

/** Client 1's top bar BG colour (2026-12-23, per explicit request): orange, so the build is clear at a glance. */
private val TOP_BAR_BG_CLIENT1_COLOR = Color(0xFFFF9800)
