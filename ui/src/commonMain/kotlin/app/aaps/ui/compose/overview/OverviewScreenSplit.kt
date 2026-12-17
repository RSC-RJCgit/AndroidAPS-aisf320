package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.SceneLifecycle
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.manageSheet.ManageViewModel
import app.aaps.ui.compose.overview.aapsClient.AapsClientStatusCard
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.overview.chips.LoopStatusLine
import app.aaps.ui.compose.overview.graphs.GraphViewModel
import app.aaps.ui.compose.overview.graphs.GraphsSection
import app.aaps.ui.compose.overview.statusLights.StatusViewModel
import app.aaps.ui.compose.scenes.ActiveSceneBanner

@Composable
fun OverviewScreenSplit(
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
    runningModeSceneManaged: Boolean = false,
    tbrState: TbrState,
    tbrRate: Double? = null,
    tbrText: String = "",
    tbrProgress: Float = 0f,
    smbEnabled: Boolean,
    isSimpleMode: Boolean,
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
    paddingValues: PaddingValues,
    activeSceneState: ActiveSceneState? = null,
    sceneExpired: Boolean = false,
    activeSceneChainTargetName: String? = null,
    onEndScene: () -> Unit = {},
    onDismissScene: () -> Unit = {},
    /** Opens the scenes sheet: a tap on the scene banner, or on the profile and temp target chips while a scene runs */
    onOpenScenes: () -> Unit = {},
    endSceneEnabled: Boolean = true,
    commandsAllowed: Boolean = true,
    formatDuration: (Long) -> String = { ms -> "${(ms / 60000L).toInt()}m" },
    /** The "time to eat" bar, under the scene bar. */
    eatReminderBanner: @Composable () -> Unit = {},
    /** Height of the bars drawn over the content in preview mode; both columns need it as extra space at their end. */
    overlaidBarsHeight: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    val config = LocalConfig.current
    val bgInfoState by graphViewModel.bgInfoState.collectAsStateWithLifecycle()
    val sensitivityUiState by chipsViewModel.sensitivityUiState.collectAsStateWithLifecycle()
    val iobUiState by chipsViewModel.iobUiState.collectAsStateWithLifecycle()
    val cobUiState by chipsViewModel.cobUiState.collectAsStateWithLifecycle()
    val loopStatusUiState by chipsViewModel.loopStatusUiState.collectAsStateWithLifecycle()
    val statusState by statusViewModel.uiState.collectAsStateWithLifecycle()

    var statusExpanded by rememberSaveable { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(paddingValues)
    ) {
        ActiveSceneBanner(
            activeState = activeSceneState,
            expired = sceneExpired,
            chainTargetName = activeSceneChainTargetName,
            onEndClick = onEndScene,
            onDismiss = onDismissScene,
            onClick = onOpenScenes,
            endEnabled = endSceneEnabled,
            formatDuration = formatDuration
        )
        eatReminderBanner()

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp)
        ) {
            // Left column — BG + chips + status + NS card, own scroll
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OverviewProfileRow(
                    runningMode = runningMode,
                    runningModeText = runningModeText,
                    runningModeRemaining = runningModeRemaining,
                    runningModeProgress = runningModeProgress,
                    runningModeSceneManaged = runningModeSceneManaged,
                    smbEnabled = smbEnabled,
                    profileName = profileName,
                    isProfileModified = isProfileModified,
                    profileProgress = profileProgress,
                    tierLabel = chipsViewModel.tierChipText,
                    onTierChipClick = chipsViewModel::openCodedRoles,
                    sceneRunning = activeSceneState?.lifecycle == SceneLifecycle.ACTIVE,
                    onOpenScenes = onOpenScenes,
                    onNavigate = onNavigate,
                    commandsAllowed = commandsAllowed,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        OverviewGlucoseCircle(
                            graphViewModel = graphViewModel,
                            onClick = onBgClick,
                            onDeltaClick = onDeltaChipClick
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp)
                    ) {
                        // Above the chips, as in the tablet layout. Beside them it had only the width the
                        // chips left over and was cut off on a narrow screen ("23:36("). No BG age: the
                        // BG circle here already shows it.
                        LargeClock(
                            bgTimestamp = bgInfoState.bgInfo?.timestamp,
                            showBgAge = false,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OverviewChipsColumn(
                            tempTargetText = tempTargetText,
                            tempTargetState = tempTargetState,
                            tempTargetProgress = tempTargetProgress,
                            tempTargetReason = tempTargetReason,
                            tbrState = tbrState,
                            tbrRate = tbrRate,
                            tbrText = tbrText,
                            tbrProgress = tbrProgress,
                            iobUiState = iobUiState,
                            cobUiState = cobUiState,
                            sensitivityUiState = sensitivityUiState,
                            onNavigate = onNavigate,
                            onTbrChipClick = onTbrChipClick,
                            onTbrChipLongClick = graphViewModel::onBasalIconLongPress,
                            onTbrChipDoubleClick = chipsViewModel::openList2,
                            onIobChipClick = onIobChipClick,
                            onIobChipLongClick = graphViewModel::onIobIconLongPress,
                            onIobChipDoubleClick = chipsViewModel::openList1,
                            onSensitivityChipDoubleClick = chipsViewModel::openList3,
                            sceneRunning = activeSceneState?.lifecycle == SceneLifecycle.ACTIVE,
                            onOpenScenes = onOpenScenes,
                            commandsAllowed = commandsAllowed
                        )
                    }
                }

                LoopStatusLine(state = loopStatusUiState)

                OverviewStatusSection(
                    sensorStatus = statusState.sensorStatus,
                    insulinStatus = statusState.insulinStatus,
                    cannulaStatus = statusState.cannulaStatus,
                    batteryStatus = statusState.batteryStatus,
                    showFill = statusState.showFill,
                    showPumpBatteryChange = statusState.showPumpBatteryChange,
                    commandsAllowed = commandsAllowed,
                    onNavigate = onNavigate,
                    statusLightsDef = statusLightsDef,
                    expanded = statusExpanded,
                    onExpandedChange = { statusExpanded = it }
                )

                // Shown on a master too: the cache fills it from the phone's own data there.
                run {
                    val nsClientStatus by graphViewModel.nsClientStatusFlow.collectAsStateWithLifecycle()
                    val flavorTint = when {
                        !config.AAPSCLIENT -> MaterialTheme.colorScheme.surfaceContainerLow
                        config.AAPSCLIENT3 -> AapsTheme.generalColors.flavorClient3Tint
                        config.AAPSCLIENT2 -> AapsTheme.generalColors.flavorClient2Tint
                        else               -> AapsTheme.generalColors.flavorClient1Tint
                    }
                    AapsClientStatusCard(
                        statusData = nsClientStatus,
                        flavorTint = flavorTint,
                        onOpenList1 = chipsViewModel::openList1,
                        onOpenList2 = chipsViewModel::openList2,
                        onOpenList3 = chipsViewModel::openList3,
                        onOpenAutoIsfHistory = { chipsViewModel.openAutoIsfHistory(graphViewModel.aivHistoryEndTime) },
                        onOpenAutoIsfSplit = chipsViewModel::openAutoIsfSplit,
                        onOpenStats = { graphViewModel.openStatsSummary() },
                        onOpenOpenAps = { onNavigate(NavigationRequest.Plugin("OpenAPSAutoISFPlugin")) }
                    )
                }
                // The QuickLaunch toolbar is centred over both columns, so this one needs space at its end too,
                // like the graphs column has
                Spacer(Modifier.height(AapsSpacing.fabClearance + overlaidBarsHeight))
            }

            // Right column — graphs, own scroll
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 4.dp)
            ) {
                GraphsSection(
                    graphViewModel = graphViewModel, isSimpleMode = isSimpleMode, iobText = iobUiState.text, cobText = cobUiState.text,
                    overlaidBarsHeight = overlaidBarsHeight, splitLayout = true
                )
            }
        }
    }
}
