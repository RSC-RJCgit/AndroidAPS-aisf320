package app.aaps.ui.compose.overview

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.pump.BolusProgressState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.keys.StringNonKey
import app.aaps.ui.compose.quickLaunch.QuickLaunchAction
import app.aaps.ui.compose.quickLaunch.QuickLaunchSerializer
import app.aaps.core.ui.compose.TABLET_MIN_SW_DP
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.keys.interfaces.AppPlatform
import androidx.compose.ui.platform.LocalLayoutDirection
import app.aaps.core.ui.compose.isLandscape
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.pump.PumpActivityDialog
import app.aaps.core.ui.compose.pump.PumpActivityFab
import app.aaps.core.ui.compose.smallestScreenWidthDp
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.manageSheet.ManageViewModel
import app.aaps.ui.compose.notificationsSheet.NotificationBottomSheet
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.overview.graphs.GraphViewModel
import app.aaps.ui.compose.overview.statusLights.StatusViewModel
import kotlinx.coroutines.delay

/**
 * Window width, in dp, from which a desktop window gets the full-width overview rather than the split
 * one. About a 1536 dp window (a 1920 px screen at 125 %) is the full-screen case; a half-screen window
 * stays split.
 */
private const val DESKTOP_FULL_WIDTH_MIN_DP = 1400

/** Minimum usable width for two 320 dp columns. */
private const val SPLIT_LAYOUT_MIN_WIDTH_DP = 2f * 320

internal enum class OverviewLayout { WIDE, SPLIT, TABLET }

/**
 * Which main screen layout to use (2026-10-24, per explicit request). Portrait is always wide. In landscape [choice] (the
 * Landscape layout setting) decides: "wide" and "split" force one, and "auto" keeps the old rule, which gives a tablet its
 * split layout and everything else wide. The split layouts need [SPLIT_LAYOUT_MIN_WIDTH_DP] of usable width.
 */
internal fun overviewLayout(choice: String, landscape: Boolean, tabletScreen: Boolean, splitFits: Boolean, wideDesktopWindow: Boolean): OverviewLayout =
    when {
        !landscape        -> OverviewLayout.WIDE
        choice == "wide"  -> OverviewLayout.WIDE
        choice == "split" -> when {
            tabletScreen && splitFits -> OverviewLayout.TABLET
            splitFits                 -> OverviewLayout.SPLIT
            else                      -> OverviewLayout.WIDE
        }

        else              -> if (tabletScreen && splitFits && !wideDesktopWindow) OverviewLayout.TABLET else OverviewLayout.WIDE
    }

@Composable
fun OverviewScreen(
    profileName: String,
    isProfileModified: Boolean,
    profileProgress: Float,
    tempTargetText: String,
    tempTargetState: TempTargetChipState,
    tempTargetProgress: Float,
    tempTargetReason: TT.Reason?,
    runningMode: RM.Mode?,
    runningModeText: String,
    runningModeRemaining: String,
    runningModeProgress: Float,
    runningModeRecordId: Long = 0,
    tbrState: TbrState,
    tbrRate: Double? = null,
    tbrText: String = "",
    tbrProgress: Float = 0f,
    smbEnabled: Boolean,
    isSimpleMode: Boolean,
    calcProgress: Int,
    graphViewModel: GraphViewModel,
    chipsViewModel: ChipsViewModel,
    manageViewModel: ManageViewModel,
    statusViewModel: StatusViewModel,
    statusLightsDef: PreferenceSubScreenDef,
    onNavigate: (NavigationRequest) -> Unit,
    /** Tap on the big BG circle: opens the navigation buttons of the (possibly hidden) bottom bar. */
    onBgClick: (() -> Unit)? = null,
    onTbrChipClick: () -> Unit,
    onIobChipClick: () -> Unit,
    /** A tap on the long delta chip beside the glucose circle: the delta list (2026-12-17, per explicit request). */
    onDeltaChipClick: () -> Unit = {},
    notifications: List<AapsNotification>,
    onDismissNotification: (AapsNotification) -> Unit,
    onNotificationActionClick: (AapsNotification) -> Unit,
    autoShowNotificationSheet: Boolean,
    onAutoShowConsumed: () -> Unit,
    activeSceneState: ActiveSceneState? = null,
    sceneExpired: Boolean = false,
    activeSceneChainTargetName: String? = null,
    onEndScene: () -> Unit = {},
    onDismissScene: () -> Unit = {},
    /** Opens the scenes sheet (upstream's scene card, 2026-12-11 merge): the scene banner, and the profile and temp target chips while a scene runs */
    onOpenScenes: () -> Unit = {},
    endSceneEnabled: Boolean = true,
    // Disables the command chips' click (running mode / profile / temp target) on an unpaired client — same gate as nav/Manage.
    commandsAllowed: Boolean = true,
    formatDuration: (Long) -> String = { ms -> "${(ms / 60000L).toInt()}m" },
    /** The "time to eat" bar, shown under the scene bar in every layout. */
    eatReminderBanner: @Composable () -> Unit = {},
    paddingValues: PaddingValues,
    fabBottomOffset: Dp = 0.dp,
    /**
     * Height of the bars drawn over the content instead of beside it (preview mode). The columns add it to the
     * space at their end, so their last row can be scrolled clear of the bars and the toolbar while these show.
     */
    overlaidBarsHeight: Dp = 0.dp,
    bolusState: BolusProgressState? = null,
    pumpStatusText: String = "",
    queueStatusText: AnnotatedString? = null,
    isPumpCommunicating: Boolean = false,
    onStopBolus: () -> Unit = {},
    /**
     * Called with true while the one-column layout is shown. It has its own line for the version and the
     * calculation progress in the BG circle, and the main screen can hide the top bar over it.
     */
    onStackedLayout: (Boolean) -> Unit = {},
    /**
     * Opens the menu while the top bar is hidden: over the one-column layout, and in preview mode (a phone
     * in landscape) over the two-column layout too. Null while it shows.
     */
    onCompactMenuClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val preferences = LocalPreferences.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // 2026-12-19, per explicit request: when the whole overview screen comes and goes. The graph section was removed while the
    // app was in the foreground and stayed away for 27 s once and for 2 min 46 s once (19 Dec, 12:52 and 12:56 local), and each
    // of the three layouts below builds its own graph section, so the log could not say whether the section went because the
    // layout changed under the overview or because the overview itself was replaced. A "sectionGone" with no "overviewGone"
    // here means the overview stayed and only the layout changed.
    DisposableEffect(Unit) {
        graphViewModel.graphSyncLog("overviewShown", "overview screen shown")
        onDispose { graphViewModel.graphSyncLog("overviewGone", "overview screen removed") }
    }
    // 2027-01-01, per explicit request: an app start now opens the graphs in the mode you last picked, not always in Simple.
    // The pick is kept in StringNonKey.ApsAutoIsfGraphModeChosen and survives a restart. Blank means you have not picked one
    // yet, and then Simple is still the opening mode, as it was from 2026-11-27. D/S/U keep switching while the app runs.
    if (!simpleGraphsChosenAtAppStart) {
        simpleGraphsChosenAtAppStart = true
        val chosenAtStart = preferences.get(StringNonKey.ApsAutoIsfGraphModeChosen)
        if (chosenAtStart.isNotEmpty()) applyGraphMode(preferences, chosenAtStart)
        else if (!preferences.get(BooleanNonKey.ApsAutoIsfSimpleGraphs)) preferences.put(BooleanNonKey.ApsAutoIsfSimpleGraphs, true)
        // 2026-12-03, per explicit request: every app start turns large mode on; a long press on the launch bar grip still
        // turns it off until the next start
        if (!preferences.get(BooleanNonKey.QuickLaunchLargeButtons)) preferences.put(BooleanNonKey.QuickLaunchLargeButtons, true)
        // 2026-12-03, per explicit request: Graph 5 is now off by default. Switch it off once on a device that had it on.
        if (!preferences.get(BooleanNonKey.Graph5OffDefaultApplied)) {
            preferences.put(BooleanKey.ApsAutoIsfShowGraph5, false)
            preferences.put(BooleanNonKey.Graph5OffDefaultApplied, true)
        }
    }
    // Leaving the overview, or the app going to the background, selects Simple again: the graph data is rebuilt after each
    // loop and each new BG even with the screen off, and Simple keeps that light. Clients too since 2026-12-03 (per explicit
    // request; before, the loop phone only), so a client left in Detailed does not stay in Detailed in the background.
    DisposableEffect(lifecycleOwner, preferences) {
        fun selectSimpleMode() {
            if (!preferences.get(BooleanNonKey.ApsAutoIsfSimpleGraphs))
                preferences.put(BooleanNonKey.ApsAutoIsfSimpleGraphs, true)
        }
        // 2027-01-01, per explicit request: coming back to the overview puts the mode you picked back on. Without this the
        // ON_PAUSE write below was never undone while the screen stayed composed, so the graphs came back in Simple even
        // though the launch bar letter was right. GraphsSection only restores when the layout changes, which a portrait to
        // portrait return never does.
        fun restoreChosenMode() {
            val chosen = preferences.get(StringNonKey.ApsAutoIsfGraphModeChosen)
            if (chosen.isNotEmpty()) applyGraphMode(preferences, chosen)
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE  -> selectSimpleMode()
                Lifecycle.Event.ON_RESUME -> restoreChosenMode()
                else                      -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            selectSimpleMode()
        }
    }

    var showNotificationSheet by remember { mutableStateOf(false) }
    var showPumpActivityDialog by remember { mutableStateOf(false) }
    val showPumpFab = isPumpCommunicating || (bolusState != null && bolusState.isSMB)

    // Three seconds is enough to glance at the card, but not to hear it read out. Ask the platform
    // how long this content needs instead: with a screen reader on it stretches the timeout, and
    // with one off calculateRecommendedTimeoutMillis hands back the original 3 seconds unchanged.
    val accessibilityManager = LocalAccessibilityManager.current
    // Fork (2026-11-25): the tier chip follows the running profile
    // 2026-11-26: and the loop phone's roles, which a client takes from each new loop result
    val loopRolesAt = chipsViewModel.loopListSnapshot.collectAsState().value?.timestamp
    LaunchedEffect(profileName, loopRolesAt) { chipsViewModel.refreshTierChip() }

    LaunchedEffect(showPumpFab) {
        if (!showPumpFab && showPumpActivityDialog) {
            delay(
                accessibilityManager?.calculateRecommendedTimeoutMillis(
                    originalTimeoutMillis = 3_000,
                    containsIcons = true,
                    containsText = true,
                    containsControls = true
                ) ?: 3_000
            )
            showPumpActivityDialog = false
        }
    }

    LaunchedEffect(autoShowNotificationSheet) {
        if (autoShowNotificationSheet) {
            showNotificationSheet = true
            onAutoShowConsumed()
        }
    }

    val runningModeSceneManaged = activeSceneState?.scopedRecords?.rmId
        ?.let { it == runningModeRecordId && it > 0 } == true

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val landscape = isLandscape() || maxWidth > maxHeight
        // A wide desktop window gets the full-width layout (BG header on top, graphs across the whole window, the page
        // scrolls) instead of the split with a fixed left panel. A tablet keeps the split when there is room for it.
        // Use the content's usable width, including split-screen resizing and the reserved navigation rail.
        val layoutDirection = LocalLayoutDirection.current
        val windowWidthDp = (maxWidth - paddingValues.calculateStartPadding(layoutDirection) -
            paddingValues.calculateEndPadding(layoutDirection)).value.coerceAtLeast(0f)
        val desktop = LocalConfig.current.platform == AppPlatform.Desktop
        val wideDesktopWindow = desktop && windowWidthDp >= DESKTOP_FULL_WIDTH_MIN_DP
        val tabletScreen = smallestScreenWidthDp() >= TABLET_MIN_SW_DP
        val splitFits = windowWidthDp >= SPLIT_LAYOUT_MIN_WIDTH_DP
        val preferences = LocalPreferences.current
        val layoutChoice by preferences.observe(StringKey.OverviewLandscapeLayout).collectAsState()
        val layout = overviewLayout(layoutChoice, landscape, tabletScreen, splitFits, wideDesktopWindow)
        // 2026-12-19, per explicit request: which layout is drawn, and what it was chosen from. Each of the three layouts
        // below calls GraphsSection itself, so every change here throws away all the graph positions and zooms and builds
        // them again. Read it with "sectionGone": the two together say whether a rotation caused the rebuild.
        LaunchedEffect(layout, landscape, windowWidthDp) {
            graphViewModel.graphSyncLog(
                "overviewLayout",
                "layout $layout landscape=$landscape widthDp=$windowWidthDp choice=$layoutChoice tablet=$tabletScreen splitFits=$splitFits"
            )
        }

        // 2026-11-26, per explicit request: keep the profile row's tier chip clear of the layout switch button below
        val topEndInset = if (landscape && splitFits && layout != OverviewLayout.SPLIT) 48.dp else 0.dp
        // 2026-12-09, per explicit request: the wide landscape layout moves the S/U/D switch to the top bar
        val wideLandscape = landscape && layout == OverviewLayout.WIDE
        val wideLandscapeFlag = LocalOverviewWideLandscape.current
        SideEffect { wideLandscapeFlag?.value = wideLandscape }
        DisposableEffect(wideLandscapeFlag) { onDispose { wideLandscapeFlag?.value = false } }
        // 2026-12-19, per explicit request: the split landscape layouts get the top bar chips too, so every landscape layout
        // has them. Kept apart from wideLandscape above, which says that the chips column has room to grow its text.
        val landscapeChipsFlag = LocalOverviewLandscapeChips.current
        SideEffect { landscapeChipsFlag?.value = landscape }
        DisposableEffect(landscapeChipsFlag) { onDispose { landscapeChipsFlag?.value = false } }
        // 2026-12-30, per explicit request: one quick launch button replaces the three S/U/D chips. The chips go only
        // when that button is actually on the toolbar, so a phone without it keeps a way to change the mode. Landscape
        // hides them here anyway, because there they sit beside the search field instead.
        val quickLaunchJson by LocalPreferences.current.observe(StringNonKey.QuickLaunchActions).collectAsStateWithLifecycle()
        val graphModeOnToolbar = remember(quickLaunchJson) {
            QuickLaunchSerializer.fromJson(quickLaunchJson).any { it is QuickLaunchAction.GraphModeAction }
        }
        CompositionLocalProvider(
            LocalTopEndButtonInset provides topEndInset,
            LocalHideGraphModeChips provides (landscape || graphModeOnToolbar)
        ) {
        if (layout == OverviewLayout.TABLET) {
            OverviewScreenTablet(
                profileName = profileName,
                isProfileModified = isProfileModified,
                profileProgress = profileProgress,
                tempTargetText = tempTargetText,
                tempTargetState = tempTargetState,
                tempTargetProgress = tempTargetProgress,
                tempTargetReason = tempTargetReason,
                runningMode = runningMode,
                runningModeText = runningModeText,
                runningModeRemaining = runningModeRemaining,
                runningModeProgress = runningModeProgress,
                runningModeSceneManaged = runningModeSceneManaged,
                tbrState = tbrState,
                tbrRate = tbrRate,
                tbrText = tbrText,
                tbrProgress = tbrProgress,
                smbEnabled = smbEnabled,
                isSimpleMode = isSimpleMode,
                graphViewModel = graphViewModel,
                chipsViewModel = chipsViewModel,
                manageViewModel = manageViewModel,
                statusViewModel = statusViewModel,
                statusLightsDef = statusLightsDef,
                onNavigate = onNavigate,
                onBgClick = onBgClick,
                onTbrChipClick = onTbrChipClick,
                onIobChipClick = onIobChipClick,
                onDeltaChipClick = onDeltaChipClick,
                paddingValues = paddingValues,
                activeSceneState = activeSceneState,
                sceneExpired = sceneExpired,
                activeSceneChainTargetName = activeSceneChainTargetName,
                onEndScene = onEndScene,
                onDismissScene = onDismissScene,
                onOpenScenes = onOpenScenes,
                endSceneEnabled = endSceneEnabled,
                commandsAllowed = commandsAllowed,
                formatDuration = formatDuration,
                eatReminderBanner = eatReminderBanner,
                overlaidBarsHeight = overlaidBarsHeight
            )
        } else if (layout == OverviewLayout.SPLIT) {
            OverviewScreenSplit(
                profileName = profileName,
                isProfileModified = isProfileModified,
                profileProgress = profileProgress,
                tempTargetText = tempTargetText,
                tempTargetState = tempTargetState,
                tempTargetProgress = tempTargetProgress,
                tempTargetReason = tempTargetReason,
                runningMode = runningMode,
                runningModeText = runningModeText,
                runningModeRemaining = runningModeRemaining,
                runningModeProgress = runningModeProgress,
                runningModeSceneManaged = runningModeSceneManaged,
                tbrState = tbrState,
                tbrRate = tbrRate,
                tbrText = tbrText,
                tbrProgress = tbrProgress,
                smbEnabled = smbEnabled,
                isSimpleMode = isSimpleMode,
                graphViewModel = graphViewModel,
                chipsViewModel = chipsViewModel,
                manageViewModel = manageViewModel,
                statusViewModel = statusViewModel,
                statusLightsDef = statusLightsDef,
                onNavigate = onNavigate,
                onBgClick = onBgClick,
                onTbrChipClick = onTbrChipClick,
                onIobChipClick = onIobChipClick,
                onDeltaChipClick = onDeltaChipClick,
                paddingValues = paddingValues,
                activeSceneState = activeSceneState,
                sceneExpired = sceneExpired,
                activeSceneChainTargetName = activeSceneChainTargetName,
                onEndScene = onEndScene,
                onDismissScene = onDismissScene,
                onOpenScenes = onOpenScenes,
                endSceneEnabled = endSceneEnabled,
                commandsAllowed = commandsAllowed,
                formatDuration = formatDuration,
                eatReminderBanner = eatReminderBanner,
                overlaidBarsHeight = overlaidBarsHeight
            )
        } else {
            OverviewScreenStacked(
                    profileName = profileName,
                    isProfileModified = isProfileModified,
                    profileProgress = profileProgress,
                    tempTargetText = tempTargetText,
                    tempTargetState = tempTargetState,
                    tempTargetProgress = tempTargetProgress,
                    tempTargetReason = tempTargetReason,
                    runningMode = runningMode,
                    runningModeText = runningModeText,
                    runningModeRemaining = runningModeRemaining,
                    runningModeProgress = runningModeProgress,
                    runningModeSceneManaged = runningModeSceneManaged,
                    tbrState = tbrState,
                    tbrRate = tbrRate,
                    tbrText = tbrText,
                    tbrProgress = tbrProgress,
                    smbEnabled = smbEnabled,
                    isSimpleMode = isSimpleMode,
                    graphViewModel = graphViewModel,
                    chipsViewModel = chipsViewModel,
                    manageViewModel = manageViewModel,
                    statusViewModel = statusViewModel,
                    statusLightsDef = statusLightsDef,
                    onNavigate = onNavigate,
                    onBgClick = onBgClick,
                    onTbrChipClick = onTbrChipClick,
                    onIobChipClick = onIobChipClick,
                    onDeltaChipClick = onDeltaChipClick,
                    paddingValues = paddingValues,
                    activeSceneState = activeSceneState,
                    sceneExpired = sceneExpired,
                    activeSceneChainTargetName = activeSceneChainTargetName,
                    onEndScene = onEndScene,
                    onDismissScene = onDismissScene,
                    onOpenScenes = onOpenScenes,
                    endSceneEnabled = endSceneEnabled,
                    commandsAllowed = commandsAllowed,
                    formatDuration = formatDuration,
                    eatReminderBanner = eatReminderBanner,
                    overlaidBarsHeight = overlaidBarsHeight
            )
        }
        }

        // 2026-10-24, per explicit request: one tap switches between the wide and the split layout and keeps the choice
        // (the Landscape layout setting). Only in landscape, and only where split fits. It sits in the top corner of the
        // content, under the top bar.
        if (landscape && splitFits) {
            val toSplit = layout == OverviewLayout.WIDE
            IconButton(
                onClick = { preferences.put(StringKey.OverviewLandscapeLayout, if (toSplit) "split" else "wide") },
                colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(paddingValues)
            ) {
                Icon(
                    imageVector = if (toSplit) Icons.Filled.VerticalSplit else Icons.Filled.ViewAgenda,
                    contentDescription = stringResource(if (toSplit) UiStrings.overview_switch_to_split_layout else UiStrings.overview_switch_to_wide_layout)
                )
            }
        }

        OverviewStatsPopupHost(graphViewModel, onOpenStats = { days -> onNavigate(NavigationRequest.StatsGlucose(days)) })
        List1Dialog(chipsViewModel)
        List2Dialog(chipsViewModel)
        List3Dialog(chipsViewModel)
        AutoIsfSplitDialog(chipsViewModel, graphViewModel)
        if (chipsViewModel.autoIsfHistoryOpen) {
            AutoIsfHistoryDialog(
                rows = chipsViewModel.autoIsfHistoryRows,
                endTime = chipsViewModel.autoIsfHistoryEndTime,
                onDismiss = chipsViewModel::closeAutoIsfHistory
            )
        }

        // Calculation progress (IOB / graph data). Overlaid on top of content so it never reflows
        // the layout — previously a flow child of the content Column which caused the screen to jump.
        // Just under the version line rather than on the content's top edge, where it covered the top
        // half of that line's text (2026-11-01, per explicit request).
        AnimatedVisibility(
            visible = calcProgress < 100,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(paddingValues)
                .padding(top = 11.dp)
                .fillMaxWidth()
        ) {
            LinearProgressIndicator(
                progress = { calcProgress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
            )
        }

        PumpActivityFab(
            visible = showPumpFab,
            bolusState = bolusState,
            onClick = { showPumpActivityDialog = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(paddingValues)
                .padding(end = 16.dp, bottom = 128.dp + fabBottomOffset)
        )

        // No bell button for the alerts (2026-11-09, per explicit request). The sheet below still opens by itself when an
        // important alert arrives (autoShowNotificationSheet).
    }

    if (showPumpActivityDialog) {
        PumpActivityDialog(
            bolusState = bolusState,
            pumpStatus = pumpStatusText,
            queueStatus = queueStatusText,
            isModal = false,
            onStop = onStopBolus,
            onDismiss = { showPumpActivityDialog = false }
        )
    }

    if (showNotificationSheet && notifications.isNotEmpty()) {
        NotificationBottomSheet(
            notifications = notifications,
            onDismissSheet = { showNotificationSheet = false },
            onDismissNotification = onDismissNotification,
            onNotificationActionClick = onNotificationActionClick,
        )
    }
}

/** Set once the overview has put the graphs on Simple after this app start (2026-11-27, per explicit request). Process-wide. */
private var simpleGraphsChosenAtAppStart = false
