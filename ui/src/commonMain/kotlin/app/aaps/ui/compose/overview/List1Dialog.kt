package app.aaps.ui.compose.overview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.aaps.core.ui.compose.dialogs.LargeDialogText
import app.aaps.ui.compose.overview.chips.largeModeOn
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData.AutoIsfListSnapshot
import app.aaps.core.objects.autoisf.List1Row
import app.aaps.core.objects.autoisf.ListTick
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.overview.chips.CodedProfileRole

@Composable
fun List1Dialog(viewModel: ChipsViewModel) {
    val rows = remember(viewModel.list1Generation, viewModel.list1Open) { viewModel.list1Rows() }
    val loopSnapshot = if (viewModel.isClient && viewModel.list1Open) viewModel.loopListSnapshot.collectAsState().value else null
    var pickProfiles by remember { mutableStateOf(false) }
    DirectListDialog(
        open = viewModel.list1Open,
        showLoopValues = viewModel.isClient,
        loopSnapshot = loopSnapshot,
        loopReportedAt = loopSnapshot?.takeIf { it.values.isNotEmpty() }?.let { viewModel.loopListTime(it.timestamp) },
        title = "Direct AutoISF settings",
        rows = rows,
        onDismiss = viewModel::closeList1,
        onApply = viewModel::applyList1,
        queuedText = viewModel.queuedRelayText(),
        onPickProfiles = { viewModel.refreshReversionTier(); pickProfiles = true },
        canApplyHere = viewModel::canApplyOnThisPhone,
        onApplyHere = viewModel::applyList1OnThisPhone,
    )
    if (pickProfiles) {
        CodedProfileDialog(viewModel, onDismiss = { pickProfiles = false; viewModel.refreshTierChip() })
    }
    if (viewModel.codedRolesOpen) {
        // The tier chip's popup: large text in large mode (2026-12-06, per explicit request)
        LargeDialogText(largeModeOn()) { CodedProfileDialog(viewModel, onDismiss = viewModel::closeCodedRoles) }
    }
    NotAutoIsfNotice(viewModel)
}

@Composable
fun List2Dialog(viewModel: ChipsViewModel) {
    val rows = remember(viewModel.list2Generation, viewModel.list2Open) { viewModel.list2Rows() }
    val loopSnapshot = if (viewModel.isClient && viewModel.list2Open) viewModel.loopListSnapshot.collectAsState().value else null
    DirectListDialog(
        open = viewModel.list2Open,
        showLoopValues = viewModel.isClient,
        loopSnapshot = loopSnapshot,
        loopReportedAt = loopSnapshot?.takeIf { it.values.isNotEmpty() }?.let { viewModel.loopListTime(it.timestamp) },
        title = "Direct actions",
        rows = rows,
        onDismiss = viewModel::closeList2,
        onApply = viewModel::applyList1,
        queuedText = viewModel.queuedRelayText(),
        // 2026-11-06, per explicit request: the List 2 rows whose settings are not synced (ClientLocalListCodes) offer "This phone" too.
        canApplyHere = viewModel::canApplyOnThisPhone,
        onApplyHere = viewModel::applyList1OnThisPhone,
    )
    NotAutoIsfNotice(viewModel)
}

@Composable
fun List3Dialog(viewModel: ChipsViewModel) {
    val rows = remember(viewModel.list3Open) { viewModel.list3Rows() }
    DirectListDialog(
        open = viewModel.list3Open,
        title = "List 3",
        rows = rows,
        onDismiss = viewModel::closeList3,
        onApply = viewModel::applyList3,
    )
    NotAutoIsfNotice(viewModel)
}

/** Shown after Apply on a read-only client when the master's last loop result is not AutoISF: nothing was sent. */
@Composable
private fun NotAutoIsfNotice(viewModel: ChipsViewModel) {
    if (!viewModel.notAutoIsfNotice) return
    AlertDialog(
        onDismissRequest = viewModel::closeNotAutoIsfNotice,
        text = { Text(stringResource(CoreUiStrings.list_code_not_sent_not_autoisf)) },
        confirmButton = {
            TextButton(onClick = viewModel::closeNotAutoIsfNotice) { Text(stringResource(CoreUiStrings.ok)) }
        }
    )
}

@Composable
private fun DirectListDialog(
    open: Boolean,
    title: String,
    rows: List<List1Row>,
    showLoopValues: Boolean = false,
    loopSnapshot: AutoIsfListSnapshot? = null,
    loopReportedAt: String? = null,
    onDismiss: () -> Unit,
    onApply: (Double) -> Unit,
    queuedText: String? = null,
    onPickProfiles: () -> Unit = {},
    // List 1 on a Client (2026-11-05, per explicit request): rows that can also be applied on this phone get "Loop phone" (onApply,
    // the relay) and "This phone" (onApplyHere) instead of OK, or instead of Down/Up after a Down or Up chip is picked.
    canApplyHere: (List1Row) -> Boolean = { false },
    onApplyHere: (Double) -> Unit = {},
) {
    if (!open) return
    var pickedLabel by remember { mutableStateOf<String?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth(0.95f)) {
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.85f),
                shape = MaterialTheme.shapes.extraLarge
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
                    // Codes sent from a client that wait for a running TT to end (2026-10-08).
                    if (queuedText != null) Text(queuedText, modifier = Modifier.padding(bottom = 8.dp))
                    if (showLoopValues && loopReportedAt != null) {
                        Text(stringResource(UiStrings.direct_list_loop_reported_at, loopReportedAt))
                    }
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        items(rows, key = { it.label }) { row ->
                            Column(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                                    .clickable(role = Role.Button) {
                                        if (row.pickProfiles) onPickProfiles() else pickedLabel = row.label
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                val showValues = showLoopValues && row.loopValueKey != null
                                Text(
                                    text = if (showValues || row.current.isBlank()) row.label
                                    else stringResource(UiStrings.direct_list_setting_value, row.label, row.current),
                                    fontSize = 15.sp
                                )
                                if (showValues) ListSettingValues(row, loopSnapshot)
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(CoreUiStrings.cancel))
                        }
                    }
                }
            }
        }
    }
    val row = rows.firstOrNull { it.label == pickedLabel }
    if (row != null && row.ticks.isNotEmpty()) {
        TicksDialog(row, onDismiss = { pickedLabel = null }, onApply = onApply)
    } else if (row != null && row.choices.isNotEmpty()) {
        // A combined row (2026-11-16, per explicit request): one button per code. These go to the loop phone only.
        AlertDialog(
            onDismissRequest = { pickedLabel = null },
            title = { Text(row.label) },
            text = {
                Column {
                    if (showLoopValues && row.loopValueKey != null) ListSettingValues(row, loopSnapshot, loopReportedAt)
                    else Text(row.current)
                    row.choices.forEach { (name, code) ->
                        TextButton(onClick = {
                            onApply(code)
                            pickedLabel = null
                        }) { Text(name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { pickedLabel = null }) { Text("Cancel") }
            }
        )
    } else if (row != null && canApplyHere(row)) {
        ApplyHereDialog(
            row, loopSnapshot, loopReportedAt, onDismiss = { pickedLabel = null }, onApply = onApply, onApplyHere = onApplyHere
        )
    } else if (row != null) {
        val up = row.upMmol
        var stepChoice by remember(row.label) { mutableStateOf<Double?>(null) }
        AlertDialog(
            onDismissRequest = { pickedLabel = null },
            title = { Text(row.label) },
            text = {
                Column {
                    if (showLoopValues && row.loopValueKey != null) ListSettingValues(row, loopSnapshot, loopReportedAt)
                    else Text(row.current)
                    if (showLoopValues && !row.readOnly && row.upMmol != null) {
                        Text(stringResource(UiStrings.direct_list_loop_phone_only))
                    }
                    if (!row.readOnly && up != null) StepTicks(row, stepChoice) { stepChoice = it }
                }
            },
            confirmButton = {
                if (row.readOnly) {
                    TextButton(onClick = { pickedLabel = null }) { Text("Close") }
                } else if (up == null) {
                    TextButton(onClick = {
                        onApply(row.downMmol)
                        pickedLabel = null
                    }) { Text(if (showLoopValues) stringResource(UiStrings.direct_list_loop_phone) else "OK") }
                } else {
                    // 2026-11-16, per explicit request: as v3, tick Down or Up, then OK (OK with neither ticked sends nothing)
                    TextButton(onClick = {
                        stepChoice?.let(onApply)
                        pickedLabel = null
                    }) { Text(if (showLoopValues) stringResource(UiStrings.direct_list_loop_phone) else "OK") }
                }
            },
            dismissButton = {
                TextButton(onClick = { pickedLabel = null }) { Text("Cancel") }
            }
        )
    }
}

/** Down and Up as two tick boxes, only one ticked at a time, as v3's stepped rows (2026-11-16, per explicit request). */
@Composable
private fun StepTicks(row: List1Row, chosen: Double?, onChosen: (Double?) -> Unit) {
    val up = row.upMmol ?: return
    Column(modifier = Modifier.padding(top = 8.dp)) {
        val (downLabel, upLabel) = row.stepLabels ?: ("Down" to "Up")
        TickLine(downLabel, chosen == row.downMmol) { onChosen(if (it) row.downMmol else null) }
        TickLine(upLabel, chosen == up) { onChosen(if (it) up else null) }
    }
}

@Composable
private fun TickLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { onChange(!checked) }
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label)
    }
}

/** A row of tick boxes and OK, as v3's graph dialogs: OK sends the on or off code of each tick that was changed. */
@Composable
private fun TicksDialog(row: List1Row, onDismiss: () -> Unit, onApply: (Double) -> Unit) {
    var states by remember(row.label) { mutableStateOf(row.ticks.map { it.checked }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(row.label) },
        text = {
            Column {
                row.ticks.forEachIndexed { index, tick: ListTick ->
                    TickLine(tick.label, states[index]) { checked -> states = states.toMutableList().also { it[index] = checked } }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                row.ticks.forEachIndexed { index, tick -> if (states[index] != tick.checked) onApply(if (states[index]) tick.onCode else tick.offCode) }
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ListSettingValues(row: List1Row, snapshot: AutoIsfListSnapshot?, reportedAt: String? = null) {
    val notSet = stringResource(UiStrings.direct_list_value_not_set)
    val value = loopSettingValue(snapshot, row.loopValueKey)
    Column {
        Text(stringResource(UiStrings.direct_list_this_phone_value, row.current.ifBlank { notSet }))
        Text(stringResource(UiStrings.direct_list_loop_phone_value, value))
        if (reportedAt != null) Text(stringResource(UiStrings.direct_list_loop_reported_at, reportedAt))
    }
}

@Composable
private fun loopSettingValue(snapshot: AutoIsfListSnapshot?, key: String?): String {
    val reported = key?.let { snapshot?.values?.get(it) }
    return when {
        reported != null -> if (reported.isBlank()) stringResource(UiStrings.direct_list_value_not_set) else reported
        !loopCommandSupported(snapshot, key) -> stringResource(UiStrings.direct_list_value_unsupported)
        else -> stringResource(UiStrings.direct_list_value_unavailable)
    }
}

private fun loopCommandSupported(snapshot: AutoIsfListSnapshot?, key: String?): Boolean =
    key == null || snapshot?.values?.get("unsupported:$key") != "true"

/** Client confirm with a choice of where to apply: the loop phone (relay) or this phone's own setting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApplyHereDialog(
    row: List1Row,
    snapshot: AutoIsfListSnapshot?,
    reportedAt: String?,
    onDismiss: () -> Unit,
    onApply: (Double) -> Unit,
    onApplyHere: (Double) -> Unit
) {
    val up = row.upMmol
    // Single rows have one code; stepped rows need Down or Up picked first.
    var chosen by remember(row.label) { mutableStateOf(if (up == null) row.downMmol else null) }
    val canApplyOnLoop = loopCommandSupported(snapshot, row.loopValueKey)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(row.label) },
        text = {
            Column {
                ListSettingValues(row, snapshot, reportedAt)
                if (!canApplyOnLoop && row.loopValueKey?.let { snapshot?.values?.containsKey(it) } == true) {
                    Text(stringResource(UiStrings.direct_list_loop_command_unsupported))
                }
                if (up != null) StepTicks(row, chosen) { chosen = it }
            }
        },
        confirmButton = {
            Row {
                TextButton(enabled = chosen != null && canApplyOnLoop, onClick = {
                    chosen?.let(onApply)
                    onDismiss()
                }) { Text(stringResource(UiStrings.direct_list_loop_phone)) }
                TextButton(enabled = chosen != null, onClick = {
                    chosen?.let(onApplyHere)
                    onDismiss()
                }) { Text("This phone") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun CodedProfileDialog(viewModel: ChipsViewModel, onDismiss: () -> Unit) {
    var role by remember { mutableStateOf<CodedProfileRole?>(null) }
    var refuse by remember { mutableStateOf("") }
    val snapshot = if (viewModel.isClient) viewModel.loopListSnapshot.collectAsState().value else null
    val chosen = role
    if (chosen == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Re-pick coded profiles") },
            text = {
                // The reversion tier above the roles, to read only (2026-12-25, per explicit request): where the roles go
                // back to, which can be a different rung from the one in force. It says "none now" when nothing holds
                // (2026-12-26, per explicit request), as the List 3 row does. Left out on a client, which has no saved state.
                Column {
                    val tierLine = viewModel.reversionTierText
                    if (!viewModel.isClient) {
                        Text(
                            if (tierLine.isEmpty()) "Reversion tier: none now" else "Reversion tier $tierLine",
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                        items(viewModel.codedProfileRoles(), key = { it.title }) { item ->
                            val value = viewModel.codedRoleValue(item)
                            TextButton(onClick = {
                                role = item
                                refuse = ""
                            }) {
                                Column {
                                    Text(item.title)
                                    if (viewModel.isClient) {
                                        Text(stringResource(UiStrings.direct_list_loop_phone_value, loopSettingValue(snapshot, "role:${item.key.key}")))
                                        Text(stringResource(UiStrings.direct_list_this_phone_value, value.ifBlank { stringResource(UiStrings.direct_list_value_not_set) }))
                                    } else {
                                        Text(value.ifBlank { stringResource(UiStrings.direct_list_value_not_set) })
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        )
        return
    }
    val names = viewModel.profileNames()
    AlertDialog(
        onDismissRequest = { role = null },
        title = { Text(chosen.title) },
        text = {
            Column {
                if (refuse.isNotEmpty()) Text(refuse)
                if (viewModel.isClient) {
                    Text(stringResource(UiStrings.direct_list_loop_phone_value, loopSettingValue(snapshot, "role:${chosen.key.key}")))
                }
                if (names.isEmpty()) {
                    Text("No profiles to pick.")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                        if (chosen.optional) {
                            item(key = "unset") {
                                TextButton(onClick = {
                                    viewModel.setCodedRole(chosen, "")
                                    role = null
                                }) { Text("(not set)") }
                            }
                        }
                        items(names, key = { it }) { name ->
                            TextButton(onClick = {
                                val reason = viewModel.setCodedRole(chosen, name)
                                if (reason.isEmpty()) role = null else refuse = reason
                            }) { Text(name) }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = { role = null }) { Text("Back") }
        }
    )
}
