package app.aaps.ui.compose.main

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.keys.LongComposedKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.objects.overview.MasterFreeStorage
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.overview.graphs.graphTimestamp
import app.aaps.ui.compose.overview.graphs.rememberMasterGraphTimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow

/**
 * @see VersionOverlayPreview
 */
@Composable
fun VersionOverlay(
    modifier: Modifier = Modifier,
) {
    val config = LocalConfig.current
    val preferences = LocalPreferences.current
    val dateUtil = LocalDateUtil.current
    val displayZone = rememberMasterGraphTimeZone()
    val clock = remember(dateUtil) {
        flow {
            while (true) {
                val now = dateUtil.now()
                emit(now)
                delay(60_000L - now % 60_000L)
            }
        }
    }
    val now by clock.collectAsStateWithLifecycle(initialValue = dateUtil.now())
    // The master's free storage after the clock (2026-11-14, per explicit request); a master shows its own.
    val isMaster = !LocalInspectionMode.current && config.APS && !config.AAPSCLIENT
    // The saved value is read here at once (2026-11-15, per explicit request): the NS handler restored it only when it first
    // ran, which on the Windows client could be minutes after a restart or an update, so no GB was shown until then
    if (!LocalInspectionMode.current) {
        remember(preferences) { MasterFreeStorage.restore(preferences.get(StringNonKey.ClientMasterFreeStorage)) }
    }
    // A mirrored value over 30 min old stays, greyed out, for up to 24 h (2026-11-15, per explicit request)
    val storage = MasterFreeStorage.display(now, isMaster)
    val staleColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val timeText = buildAnnotatedString {
        append(graphTimestamp(dateUtil, now, displayZone))
        // No-break spaces (2026-11-15): with a normal space a short one-line bar wrapped the GB onto a hidden second line
        storage.gb?.let { gb ->
            append("  ")
            if (storage.stale) withStyle(SpanStyle(color = staleColor)) { append("$gb GB") } else append("$gb GB")
        }
    }
    // 2026-10-08, per explicit request: shown on every flavor, clients included (it used to need APS or PUMPCONTROL),
    // with its padding on the left edge where the label is placed.
    val colors = AapsTheme.generalColors
    val versionColor = when {
        config.COMMITTED                                                          -> colors.versionCommitted
        preferences.get(LongComposedKey.AppExpiration, config.VERSION_NAME) != 0L -> colors.versionWarning
        else                                                                      -> colors.versionUncommitted
    }
    val appName = when {
        config.AAPSCLIENT3 -> stringResource(UiStrings.overview_app_client3)
        config.AAPSCLIENT2 -> stringResource(UiStrings.overview_app_client2)
        config.AAPSCLIENT1 -> stringResource(UiStrings.overview_app_client)
        config.PUMPCONTROL -> stringResource(UiStrings.overview_app_pump_control)
        else               -> stringResource(UiStrings.overview_app_master)
    }
    // Only the major version, so "4.0.0-rc1" shows as v4
    val label = stringResource(UiStrings.overview_app_version, appName, config.VERSION_NAME.firstOrNull { it.isDigit() }?.toString().orEmpty())
    // The first part of the Nightscout address, for example "aapsfour" from https://aapsfour.ns.com.hr
    val nsUrl by preferences.observe(StringKey.NsClientUrl).collectAsStateWithLifecycle()
    val site = nsUrl.substringAfter("://").substringBefore('/').substringBefore('.').trim()
    // This is the patient_name setting, renamed GeneralInstanceName in v4. Observe it so edits show immediately.
    val patientName by preferences.observe(StringKey.GeneralInstanceName).collectAsStateWithLifecycle()
    val version = "${config.VERSION_NAME} (${config.HEAD.take(4)})"
    // The version, site, and clock stay visible while the page scrolls.
    Row(modifier = modifier.fillMaxWidth().padding(top = 4.dp, start = 4.dp, end = 4.dp)) {
        Text(
            text = patientName.trim().let { if (it.isEmpty()) version else "$version · $it" },
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            color = versionColor,
            fontSize = 10.sp,
            // Own line height: the inherited one (24 sp) made the box of this one line as tall as a
            // chip, so where it is placed is where its text is.
            lineHeight = 12.sp,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1
        )
        Text(
            text = if (site.isEmpty()) label else stringResource(UiStrings.overview_app_site, label, site),
            modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1
        )
        Text(
            text = timeText,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}
