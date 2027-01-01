package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.aaps.core.keys.interfaces.Preferences
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.ui.UiStrings
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalDecimalFormatter
import app.aaps.core.ui.compose.LocalProfileUtil
import app.aaps.ui.compose.overview.graphs.GraphViewModel
import app.aaps.core.ui.compose.LocalClientRole
import app.aaps.core.ui.compose.LocalReadOnlyClient
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.overview.chips.CobUiState
import app.aaps.ui.compose.overview.chips.IobCobChipsRow
import app.aaps.ui.compose.overview.chips.IobUiState
import app.aaps.ui.compose.overview.chips.ProfileChip
import app.aaps.ui.compose.overview.chips.RunningModeChip
import app.aaps.ui.compose.overview.chips.SensitivityUiState
import app.aaps.ui.compose.overview.chips.TbrChip
import app.aaps.ui.compose.overview.chips.TempTargetChip
import app.aaps.ui.compose.overview.chips.TierChip

@Composable
fun OverviewChipsColumn(
    tempTargetText: String,
    tempTargetState: TempTargetChipState,
    tempTargetProgress: Float,
    tempTargetReason: TT.Reason?,
    tbrState: TbrState,
    tbrRate: Double? = null,
    tbrText: String = "",
    tbrProgress: Float = 0f,
    iobUiState: IobUiState,
    cobUiState: CobUiState,
    sensitivityUiState: SensitivityUiState,
    onNavigate: (NavigationRequest) -> Unit,
    onTbrChipClick: () -> Unit,
    onTbrChipLongClick: () -> Unit = {},
    onTbrChipDoubleClick: () -> Unit = {},
    onIobChipClick: () -> Unit,
    onIobChipLongClick: () -> Unit = {},
    onIobChipDoubleClick: () -> Unit = {},
    onSensitivityChipDoubleClick: () -> Unit = {},
    /** A scene runs: it owns the temp target, so its chip opens the scenes sheet ([onOpenScenes]) */
    sceneRunning: Boolean = false,
    onOpenScenes: () -> Unit = {},
    // Running mode needs a paired client. Profile and v3-only TT management can also open without pairing.
    commandsAllowed: Boolean = true,
    modifier: Modifier = Modifier
) {
    val largeQuickLaunch = if (LocalInspectionMode.current) false else {
        val large by LocalPreferences.current.observe(BooleanNonKey.QuickLaunchLargeButtons).collectAsStateWithLifecycle()
        large
    }
    // Upstream's "slow absorption" under COB, in the Upstream (U) graph mode only (2026-12-11 merge, per explicit request)
    val upstreamGraphMode = if (LocalInspectionMode.current) false else {
        val upstreamGraphs by LocalPreferences.current.observe(BooleanNonKey.ApsAutoIsfUpstreamGraphs).collectAsStateWithLifecycle()
        val simpleGraphs by LocalPreferences.current.observe(BooleanNonKey.ApsAutoIsfSimpleGraphs).collectAsStateWithLifecycle()
        upstreamGraphs && !simpleGraphs
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // The iOS heartbeat status is shown in the graphs' press-and-hold pill since 2026-10-28, see GraphInspectPillOf
        // The profile row is above the BG circle since 2026-12-04, see OverviewProfileRow
        NarrowChips(
            tempTargetText = tempTargetText,
            tempTargetState = tempTargetState,
            tempTargetProgress = tempTargetProgress,
            tempTargetReason = tempTargetReason,
            tbrState = tbrState,
            tbrRate = tbrRate,
            tbrText = tbrText,
            tbrProgress = tbrProgress,
            onNavigate = onNavigate,
            onTbrChipClick = onTbrChipClick,
            onTbrChipLongClick = onTbrChipLongClick,
            onTbrChipDoubleClick = onTbrChipDoubleClick,
            sceneRunning = sceneRunning,
            onOpenScenes = onOpenScenes,
            commandsAllowed = commandsAllowed
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IobCobChipsRow(
                iobUiState = iobUiState,
                cobUiState = cobUiState,
                largeCarbSuggestion = largeQuickLaunch,
                showSlowAbsorption = upstreamGraphMode,
                onIobChipClick = onIobChipClick,
                onIobChipLongClick = onIobChipLongClick,
                onIobChipDoubleClick = onIobChipDoubleClick,
                modifier = Modifier.weight(1f)
            )
        }
        // The graph mode at the end of the sensitivity row (2026-11-21, per explicit request; it was next to AIV on the client
        // card, where it made that row wrap). The three S/U/D chips since 2026-12-19, per explicit request: the same control
        // the top bar shows in landscape, so the current mode is visible and a tap goes straight to another one. This device
        // only. Left out in landscape, where the top bar has them.
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SensitivityChipBlock(
                state = sensitivityUiState,
                onDoubleClick = onSensitivityChipDoubleClick,
                modifier = Modifier.weight(1f)
            )
            // 2027-01-01, per explicit request: where the S/D/U control sits on the launch bar instead of here, the row
            // still says which mode the graphs are in, as Spl, Ups or Det. The launch bar button shows the mode a tap
            // would pick next, so on its own it does not tell you where you are now.
            if (LocalHideGraphModeChips.current) GraphModeTag() else GraphModeChips()
        }
    }
}

@Composable
internal fun OverviewGlucoseCircle(
    graphViewModel: GraphViewModel,
    showTimeAgo: Boolean = true,
    onClick: (() -> Unit)? = null,
    /** A tap on the long delta chip, which lists every delta (2026-12-17, per explicit request). Null leaves the tooltip alone. */
    onDeltaClick: (() -> Unit)? = null,
) {
    val info by graphViewModel.bgInfoState.collectAsStateWithLifecycle()
    val autoIsf by graphViewModel.autoIsfGraphFlow.collectAsStateWithLifecycle()
    val basal by graphViewModel.basalGraphFlow.collectAsStateWithLifecycle()
    val now by graphViewModel.nowTimestamp.collectAsStateWithLifecycle()
    val basalRate = basal.actualBasal.lastOrNull { it.timestamp <= now }?.value
    val basalText = basalRate?.let { LocalDecimalFormatter.current.to2Decimal(it) }
    val longDelta = autoIsf.statusLongDelta ?: info.bgInfo?.longAvgDeltaText
    val profileUtil = LocalProfileUtil.current
    val circleBgInfo = info.bgInfo?.let { bg ->
        val raw = autoIsf.statusRawDelta5Mgdl
        val delta = bg.delta
        if (raw == null || delta == null) bg
        else {
            val limited = circleDelta(delta, profileUtil.fromMgdlToUnits(raw))
            if (limited == delta) bg
            else bg.copy(deltaText = profileUtil.fromMgdlToSignedStringInUnits(if (limited == 0.0) 0.0 else raw))
        }
    }

    val preferences = LocalPreferences.current
    Box {
        // 2026-12-04, per explicit request: a double tap switches large and normal mode, like a long press on the launch bar grip
        BgInfoSection(
            bgInfo = circleBgInfo, timeAgoText = info.timeAgoText, showTimeAgo = showTimeAgo, onClick = onClick,
            onDoubleClick = {
                val key = BooleanNonKey.QuickLaunchLargeButtons
                preferences.put(key, !preferences.get(key))
            }
        )
        GlucoseMetricChip(basalText, "glucose_chip_basal", Modifier.align(Alignment.TopStart))
        GlucoseMetricChip(longDelta, "glucose_chip_long_delta", Modifier.align(Alignment.TopEnd), onTap = onDeltaClick)
        GlucoseMetricChip(autoIsf.statusAcceleration, "glucose_chip_acceleration", Modifier.align(Alignment.BottomStart))
        GraphScaleLookbackChip(Modifier.align(Alignment.BottomEnd))
    }
}

@Composable
private fun GlucoseMetricChip(value: String?, descriptionKey: String, modifier: Modifier, onTap: (() -> Unit)? = null) {
    if (value.isNullOrBlank()) return
    val description = stringResource(TextRef.Named("ui", descriptionKey), value)
    GlucoseChipTooltip(description, modifier) { showTooltip ->
        // 2026-11-25, per explicit request: a tap shows the description too (it took a press and hold before)
        Surface(
            shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
            color = ElementType.SENSITIVITY.color().copy(alpha = 0.2f),
            modifier = Modifier
                // 2026-12-17: a chip with its own screen opens that instead of the tooltip
                .clickable(role = Role.Button, onClick = onTap ?: showTooltip)
                .semantics { contentDescription = description }
        ) {
            Text(value, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
        }
    }
}

@Composable
private fun GraphScaleLookbackChip(modifier: Modifier) {
    if (LocalInspectionMode.current) return
    val preferences = LocalPreferences.current
    val hours by preferences.observe(IntNonKey.GraphScaleLookbackHours).collectAsStateWithLifecycle()
    val description = stringResource(UiStrings.graph_scale_lookback_description)
    GlucoseChipTooltip(description, modifier) { _ ->
        Surface(
            shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
            color = ElementType.SENSITIVITY.color().copy(alpha = 0.2f),
            modifier = Modifier
                .clickable(role = Role.Button) {
                    val next = when (preferences.get(IntNonKey.GraphScaleLookbackHours)) {
                        9 -> 6
                        6 -> 3
                        3 -> 1
                        else -> 9
                    }
                    preferences.put(IntNonKey.GraphScaleLookbackHours, next)
                }
                .semantics { contentDescription = description }
        ) {
            Text(
                text = hours.toString(),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlucoseChipTooltip(description: String, modifier: Modifier, content: @Composable (showTooltip: () -> Unit) -> Unit) {
    val tooltipState = rememberTooltipState()
    val scope = rememberCoroutineScope()
    Box(modifier) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
            tooltip = { PlainTooltip { Text(description) } },
            state = tooltipState,
            content = { content { scope.launch { tooltipState.show() } } }
        )
    }
}

/**
 * The profile row, on its own line above the BG circle and the chips (2026-12-04, per explicit request; it was the top line
 * of the chips, beside the circle). The profile starts at the left edge; the tier chip and the loop icon are at the right,
 * clear of the layout switch button (see [LocalTopEndButtonInset]).
 */
@Composable
fun OverviewProfileRow(
    runningMode: RM.Mode?,
    runningModeText: String,
    runningModeRemaining: String,
    runningModeProgress: Float,
    runningModeSceneManaged: Boolean = false,
    smbEnabled: Boolean = false,
    profileName: String,
    isProfileModified: Boolean,
    profileProgress: Float,
    tierLabel: String = "",
    onTierChipClick: () -> Unit = {},
    /** A scene runs: it owns the profile, so the profile chip opens the scenes sheet ([onOpenScenes]) */
    sceneRunning: Boolean = false,
    onOpenScenes: () -> Unit = {},
    onNavigate: (NavigationRequest) -> Unit,
    // Running mode needs a paired client. Profile management can also open without pairing.
    commandsAllowed: Boolean = true,
    modifier: Modifier = Modifier
) {
    val largeLoopIcon = if (LocalInspectionMode.current) false else {
        val large by LocalPreferences.current.observe(BooleanNonKey.QuickLaunchLargeButtons).collectAsStateWithLifecycle()
        large
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.padding(end = LocalTopEndButtonInset.current)
    ) {
        ProfileChip(
            profileName = profileName.ifEmpty { stringResource(CoreUiStrings.no_profile_set) },
            isModified = isProfileModified,
            progress = profileProgress,
            onClick = { if (sceneRunning) onOpenScenes() else onNavigate(NavigationRequest.Element(ElementType.PROFILE_MANAGEMENT)) },
            isNoProfile = profileName.isEmpty(),
            // Stays clickable even on an unpaired client: profile management opens read-only there,
            // so this is a view affordance, not a command one (unlike the running-mode / TT chips).
            modifier = Modifier.weight(1f)
        )
        if (tierLabel.isNotEmpty()) {
            TierChip(label = tierLabel, onClick = onTierChipClick, modifier = Modifier.padding(start = AapsSpacing.small))
        }
        if (runningModeText.isNotEmpty()) {
            RunningModeChip(
                mode = runningMode,
                text = runningModeText,
                progress = runningModeProgress,
                remaining = runningModeRemaining,
                sceneManaged = runningModeSceneManaged,
                smbEnabled = smbEnabled,
                largeIcon = largeLoopIcon,
                enabled = commandsAllowed && LocalClientRole.current.allows(ElementType.RUNNING_MODE.role),
                onClick = { onNavigate(NavigationRequest.Element(ElementType.RUNNING_MODE)) },
                modifier = Modifier.padding(start = AapsSpacing.small)
            )
        }
    }
}

/**
 * Room kept free at the right of the profile row (2026-11-26, per explicit request): the landscape layout switch button sits
 * in the screen's top right corner and covered the tier chip there. 0 where that button is not shown.
 */
internal val LocalTopEndButtonInset = compositionLocalOf<Dp> { 0.dp }

/**
 * Set by the overview while its wide landscape layout is on (2026-12-09, per explicit request), read by the top bar, which
 * then shows the S/U/D chips beside the search field. Provided by the main screen; null where there is no top bar.
 */
internal val LocalOverviewWideLandscape = compositionLocalOf<MutableState<Boolean>?> { null }

/** Set by the overview in any landscape layout: the top bar then shows the S/U/D chips (2026-12-19). */
internal val LocalOverviewLandscapeChips = compositionLocalOf<MutableState<Boolean>?> { null }

/** True inside the wide landscape overview, where the top bar's S/U/D chips replace the letter in the sensitivity row. */
/** True where the top bar shows the S/U/D chips (any landscape layout), so the sensitivity row leaves them out. */
internal val LocalHideGraphModeChips = compositionLocalOf { false }

/** The graph modes in the order the one button steps through them. */
// 2026-12-31, per explicit request: the quick launch button steps S to D to U, so the two graph modes used most often
// are next to each other.
private val GRAPH_MODES = listOf("S", "D", "U")

/**
 * The letter of the graph mode in force: "S" (simple), "U" (upstream) or "D" (detailed).
 *
 * Read by the S/U/D chips and by the one quick launch button that replaces them (2026-12-30, per explicit request),
 * so the two always agree on which mode is showing.
 */
@Composable
internal fun graphModeLetter(): String {
    val preferences = LocalPreferences.current
    val simpleGraphs by preferences.observe(BooleanNonKey.ApsAutoIsfSimpleGraphs).collectAsStateWithLifecycle()
    val upstreamGraphs by preferences.observe(BooleanNonKey.ApsAutoIsfUpstreamGraphs).collectAsStateWithLifecycle()
    return when {
        simpleGraphs   -> "S"
        upstreamGraphs -> "U"
        else           -> "D"
    }
}

/**
 * The mode the quick launch button would go to next, not the one in use (2026-12-30, per explicit request). The button
 * is a press, not a label: it says what the press will give you. The chips are a choice of three and stay on the mode in
 * use, so they keep [graphModeLetter].
 */
@Composable
internal fun graphModeNextLetter(): String {
    val current = graphModeLetter()
    return GRAPH_MODES[(GRAPH_MODES.indexOf(current) + 1) % GRAPH_MODES.size]
}

/** Steps the graphs to the next mode, S to D to U and round again. This device only. */
internal fun stepGraphMode(preferences: Preferences) {
    val current = when {
        preferences.get(BooleanNonKey.ApsAutoIsfSimpleGraphs)   -> "S"
        preferences.get(BooleanNonKey.ApsAutoIsfUpstreamGraphs) -> "U"
        else                                                    -> "D"
    }
    val next = GRAPH_MODES[(GRAPH_MODES.indexOf(current) + 1) % GRAPH_MODES.size]
    setGraphMode(preferences, next)
}

/**
 * Puts the graphs in mode "S" (simple), "U" (upstream) or "D" (detailed), and keeps it as the mode you picked, so the
 * overview comes back to it (2026-12-31, per explicit request). This device only.
 */
internal fun setGraphMode(preferences: Preferences, mode: String) {
    preferences.put(StringNonKey.ApsAutoIsfGraphModeChosen, if (mode in GRAPH_MODES) mode else "D")
    applyGraphMode(preferences, mode)
}

/** Puts the graphs in [mode] without changing the mode you picked, for the wide landscape layout. This device only. */
internal fun applyGraphMode(preferences: Preferences, mode: String) {
    when (mode) {
        "S"  -> {
            preferences.put(BooleanNonKey.ApsAutoIsfUpstreamGraphs, false)
            preferences.put(BooleanNonKey.ApsAutoIsfSimpleGraphs, true)
        }
        "U"  -> {
            preferences.put(BooleanNonKey.ApsAutoIsfUpstreamGraphs, true)
            preferences.put(BooleanNonKey.ApsAutoIsfSimpleGraphs, false)
        }
        else -> {
            preferences.put(BooleanNonKey.ApsAutoIsfUpstreamGraphs, false)
            preferences.put(BooleanNonKey.ApsAutoIsfSimpleGraphs, false)
        }
    }
}

/**
 * The S/U/D chips: beside the search field in landscape (2026-12-09, per explicit request; every landscape layout since
 * 2026-12-19), and at the end of the sensitivity row in portrait. The current graph mode is selected and a tap goes
 * straight to that mode. This device only.
 */
/** The graph mode the app is in now, as a short word, for the row that has no S/U/D chips (2027-01-01, per explicit request). */
@Composable
private fun GraphModeTag() {
    if (LocalInspectionMode.current) return
    val text = when (graphModeLetter()) {
        "S"  -> stringResource(UiStrings.graph_mode_simple_tag)
        "U"  -> stringResource(UiStrings.graph_mode_upstream_tag)
        else -> stringResource(UiStrings.graph_mode_detailed_tag)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun GraphModeChips() {
    if (LocalInspectionMode.current) return
    val preferences = LocalPreferences.current
    val current = graphModeLetter()
    val modes = listOf(
        Triple("S", stringResource(UiStrings.graph_mode_simple_short), stringResource(UiStrings.graph_mode_simple_name)),
        Triple("U", stringResource(UiStrings.graph_mode_upstream_short), stringResource(UiStrings.graph_mode_upstream_name)),
        Triple("D", stringResource(UiStrings.graph_mode_detailed_short), stringResource(UiStrings.graph_mode_detailed_name))
    )
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((mode, letter, name) in modes) {
            FilterChip(
                selected = mode == current,
                onClick = { setGraphMode(preferences, mode) },
                label = { Text(letter, fontWeight = FontWeight.Bold) },
                modifier = Modifier.semantics { contentDescription = name }
            )
        }
    }
}

@Composable
private fun NarrowChips(
    tempTargetText: String,
    tempTargetState: TempTargetChipState,
    tempTargetProgress: Float,
    tempTargetReason: TT.Reason?,
    tbrState: TbrState,
    tbrRate: Double? = null,
    tbrText: String = "",
    tbrProgress: Float = 0f,
    onNavigate: (NavigationRequest) -> Unit,
    onTbrChipClick: () -> Unit,
    onTbrChipLongClick: () -> Unit = {},
    onTbrChipDoubleClick: () -> Unit = {},
    sceneRunning: Boolean = false,
    onOpenScenes: () -> Unit = {},
    commandsAllowed: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small)
    ) {
        if (tempTargetText.isNotEmpty()) {
            TempTargetChip(
                targetText = tempTargetText,
                state = tempTargetState,
                progress = tempTargetProgress,
                reason = tempTargetReason,
                modifier = Modifier.weight(1f),
                // While a scene runs it owns the temp target: the chip opens the scenes sheet (upstream, 2026-12-11 merge). A hypo
                // temp target is the one change a scene does not lock: it opens the temp targets, where it is ended.
                onClick = {
                    if (sceneRunning && tempTargetReason != TT.Reason.HYPOGLYCEMIA) onOpenScenes()
                    else onNavigate(NavigationRequest.Element(ElementType.TEMP_TARGET_MANAGEMENT))
                },
                enabled = (commandsAllowed || LocalReadOnlyClient.current) &&
                    LocalClientRole.current.allows(ElementType.TEMP_TARGET_MANAGEMENT.role)
            )
        }
        // The "Client2-v4" label moved to the fixed corner line (VersionOverlay) on 2026-10-21, as in 3426.
        TbrChip(
            state = tbrState,
            rate = tbrRate,
            text = tbrText,
            progress = tbrProgress,
            onClick = onTbrChipClick,
            onLongClick = onTbrChipLongClick,
            onDoubleClick = onTbrChipDoubleClick
        )
    }
}


// Both inputs use the display units. A conflicting direction flattens the chip at zero.
internal fun circleDelta(delta: Double, rawDelta5: Double): Double = when {
    delta > 0.0 -> rawDelta5.coerceIn(0.0, delta)
    delta < 0.0 -> rawDelta5.coerceIn(delta, 0.0)
    else        -> delta
}
