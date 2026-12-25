package app.redgrab.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.redgrab.*

/** The three modes, the one in use marked. */
@Composable
private fun Modes(at: Keep, onPick: (Keep) -> Unit) = Keep.entries.forEach { k ->
    Row(Modifier.fillMaxWidth().selectable(k == at, role = Role.RadioButton) { onPick(k) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = k == at, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(k.label)
            Text(k.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What is asked about keeping clips in the cloud: the mode, what to do with the clips that are there, and moving them. */
@Composable
fun CloudOnlyDialogs(vm: MainViewModel) {
    if (vm.keepShown) AlertDialog(
        onDismissRequest = { vm.keepShown = false },
        title = { Text("Mode") },
        text = { Column { Modes(vm.keep, vm::pickKeep) } },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { vm.keepShown = false }) { Text("Cancel") } },
    )
    vm.keepAsk?.let { ask ->
        val cloud = ask.to == Keep.Cloud && !ask.only
        val room = cloud || ask.free > ask.bytes + (200L shl 20)
        AlertDialog(
            onDismissRequest = { vm.keepAsk = null },
            title = { Text(if (cloud) "Move saved clips too?" else "Save clips to the phone?") },
            text = {
                Text(listOfNotNull(counted(ask.clips, "clip") + " · " + Format.size(ask.bytes),
                    if (cloud) "Each leaves the phone once the cloud has it." else "${Format.size(ask.free)} free" + if (room) "" else ": not enough.",
                    if (cloud && vm.cloudEncrypting) "Starts once encrypting is done." else null).joinToString("\n"))
            },
            confirmButton = { TextButton(onClick = { vm.answerKeep(true) }, enabled = room) { Text(if (cloud) "Move all" else "Save all") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.keepAsk = null }) { Text("Cancel") }
                    if (!ask.only) TextButton(onClick = { vm.answerKeep(false) }) { Text(if (cloud) "Only new ones" else "Leave them there") }
                }
            },
        )
    }
    vm.cloudMoveAsk?.let { ask ->
        var mode by remember(ask) { mutableStateOf(vm.keep) }
        AlertDialog(
            onDismissRequest = { vm.cloudMoveAsk = null },
            title = { Text(if (ask.clips == 1) "Keep in the cloud only?" else "Keep %,d in the cloud only?".format(ask.clips)) },
            text = {
                Column {
                    Text(listOfNotNull(if (ask.bytes > 0) "Frees ${Format.size(ask.bytes)}." else null, "Each leaves the phone once the cloud has it.",
                        if (vm.cloudEncrypting) "Starts once encrypting is done." else null, if (vm.autoBackupWifi) "Over Wi-Fi." else null).joinToString(" "))
                    if (ask.all && vm.keep != Keep.Cloud) {
                        Text("New clips", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                        Modes(mode) { mode = it }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.confirmToCloud(mode) }) { Text("Move") } },
            dismissButton = { TextButton(onClick = { vm.cloudMoveAsk = null }) { Text("Cancel") } },
        )
    }
}

/** "Save" held, or asked for, with the cloud as one of the places. */
@Composable
fun SaveToDialog(vm: MainViewModel, c: MainViewModel.SaveChoice) {
    val online = c.clips.any(vm::staysOnline)
    var remember by remember { mutableStateOf(vm.saveWhere != SaveWhere.ASK) }
    AlertDialog(
        onDismissRequest = { vm.saveChoice = null },
        title = { Text(if (c.clips.size == 1) "Save to" else "Save %,d to".format(c.clips.size)) },
        text = {
            Column {
                saveOptions(vm.keep, online).forEach { to ->
                    val usual = to == SaveTo.Usual
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { vm.answerSaveTo(to, remember) },
                        headlineContent = { Text(if (usual) vm.keep.save else to.label) },
                        supportingContent = if (usual || to == SaveTo.Online) null else ({ Text("This time") }),
                    )
                }
                if (online) Row(Modifier.fillMaxWidth().toggleable(value = remember, role = Role.Checkbox) { remember = it }.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = remember, onCheckedChange = null)
                    Text("Remember this choice", modifier = Modifier.padding(start = 12.dp))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { vm.saveChoice = null }) { Text("Cancel") } },
    )
}
