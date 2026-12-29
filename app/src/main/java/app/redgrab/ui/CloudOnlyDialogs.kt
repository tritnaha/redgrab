package app.redgrab.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

/** The three modes, the one in use marked. [adds]: whether the last one also takes what you didn't save yourself. */
@Composable
private fun Modes(at: Keep, adds: Boolean, onPick: (Keep) -> Unit) = Keep.entries.forEach { k ->
    Row(Modifier.fillMaxWidth().selectable(k == at, role = Role.RadioButton) { onPick(k) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = k == at, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(k.label)
            Text(k.body + if (k == Keep.Cloud && adds) " New likes and clips on RedGifs only are saved there too." else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What is asked about keeping clips in the cloud: the mode, what to do with the clips that are there, and moving them. */
@Composable
fun CloudOnlyDialogs(vm: MainViewModel) {
    if (vm.keepShown) AlertDialog(
        onDismissRequest = { vm.keepShown = false },
        title = { Text("Mode") },
        text = { Column { Modes(vm.keep, vm.cloudAdd, vm::pickKeep) } },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { vm.keepShown = false }) { Text("Cancel") } },
    )
    vm.keepAsk?.let { ask ->
        val cloud = ask.to == Keep.Cloud && !ask.only
        val room = cloud || ask.free > ask.bytes + (200L shl 20)
        AlertDialog(
            onDismissRequest = { vm.keepAsk = null },
            title = { Text(if (cloud) "Remove saved clips from this phone?" else "Download ${counted(ask.clips, "clip")} to this phone?") },
            text = {
                Text((if (cloud) listOfNotNull(
                    counted(ask.clips, "clip") + (if (ask.bytes > 0) " · " + Format.size(ask.bytes) else ""),
                    when {
                        ask.none -> "No backup in my cloud yet: " + if (ask.clips == 1) "it is uploaded first." else "all are uploaded first."
                        ask.there == null -> "What isn't in my cloud yet is uploaded first."
                        ask.there >= ask.clips -> "In my cloud already. That copy stays."
                        else -> "%,d in my cloud already, %,d uploaded first.".format(ask.there, ask.clips - ask.there)
                    },
                    "Each leaves the phone once the cloud has it, and plays from there.",
                    if (vm.cloudEncrypting) "Starts once encrypting is done." else null)
                else listOf(Format.size(ask.bytes) + ", ${Format.size(ask.free)} free" + if (room) "." else ": not enough.", "They stay in my cloud too.")).joinToString("\n"))
            },
            confirmButton = { TextButton(onClick = { vm.answerKeep(true) }, enabled = room) { Text(if (cloud) "Remove from phone" else if (ask.only) "Download" else "Download all") } },
            // (Not in a row of their own: with large letters each takes a line.)
            dismissButton = {
                TextButton(onClick = { vm.keepAsk = null }) { Text("Cancel") }
                if (!ask.only) TextButton(onClick = { vm.answerKeep(false) }) { Text(if (cloud) "Keep on phone too" else "Leave them there") }
            },
        )
    }
    vm.cloudMoveAsk?.let { ask ->
        val one = ask.clips == 1
        // For all of them: new clips needn't stay on the phone either.
        val asks = ask.all && vm.keep != Keep.Cloud
        AlertDialog(
            onDismissRequest = { vm.cloudMoveAsk = null },
            title = { Text(if (one) "Remove this clip from this phone?" else "Remove %,d clips from this phone?".format(ask.clips)) },
            text = {
                Column {
                    Text(listOfNotNull(if (one) "It stays in my cloud." else "They stay in my cloud.", if (ask.bytes > 0) "Frees ${Format.size(ask.bytes)}." else null,
                        when (ask.up) { 0 -> null; null -> "What isn't there yet is uploaded first."; ask.clips -> if (one) "It is uploaded first." else "They are uploaded first."; else -> if (ask.up == 1) "1 is uploaded first." else "%,d are uploaded first.".format(ask.up) },
                        if (ask.stay > 0) "%,d phone only: not removed.".format(ask.stay) else null,
                        if (vm.cloudEncrypting) "Starts once encrypting is done." else null, if (vm.autoBackupWifi) "Over Wi-Fi." else null).joinToString(" "))
                    if (asks) NewToCloud(vm, ask.new) { vm.cloudMoveAsk = ask.copy(new = it) }
                }
            },
            confirmButton = { TextButton(onClick = vm::confirmToCloud) { Text("Remove from phone") } },
            dismissButton = { TextButton(onClick = { vm.cloudMoveAsk = null }) { Text("Cancel") } },
        )
    }
    // Waits until nothing else is asked, and while a clip is open: it may come up long after "Sync" was pressed.
    if (vm.keepAsk == null && vm.cloudMoveAsk == null && !vm.keepShown && vm.saveChoice == null && vm.deleteRequest == null && vm.restoreAsk == null && vm.cloudLock == null &&
        vm.player == null && vm.editing == null && (!vm.backupRuns || vm.backupAuto)) vm.compared?.let { SyncDialog(vm, it) }
}

/** Ticks [on], with what that means below it, as part of a question. */
@Composable
private fun Tick(on: Boolean, title: String, body: String?, enabled: Boolean = true, inset: Boolean = false, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(value = on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(start = if (inset) 36.dp else 0.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = on, onCheckedChange = null, enabled = enabled)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant)
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

/** Whether new clips are kept in the cloud only as well, which is that mode. */
@Composable
private fun NewToCloud(vm: MainViewModel, on: Boolean, inset: Boolean = false, onChange: (Boolean) -> Unit) {
    val far = if (vm.cloudAdd) vm.state.value.keptOnline.size else 0
    Tick(on, "Keep new clips in my cloud only", if (on && far > 0) (if (far == 1) "1 on RedGifs only goes" else "%,d on RedGifs only go".format(far)) + " there too." else null, inset = inset, onChange = onChange)
}

/** What "Sync" found, and what to do with it. */
@Composable
private fun SyncDialog(vm: MainViewModel, c: CloudCompared) {
    val s by vm.state.collectAsStateWithLifecycle()
    val sides = remember(s, c) { s.sides(c) }
    val pick = vm.syncPick
    val leave = remember(s, sides, pick) { s.leaving(sides, pick) }
    val free = remember(c) { vm.freeRoom() }
    val does = sides.missing.clips + sides.changed.clips > 0 || pick.phone || pick.remove || pick.download || pick.again
    fun set(p: SyncPick) { vm.syncPick = p }
    fun up(n: Whereabouts.Files, what: String) = "Upload ${"%,d".format(n.clips)} $what${if (n.clips == 1) "" else "s"}"
    AlertDialog(
        onDismissRequest = vm::cancelSync,
        title = { Text(if (sides.same) "Phone and cloud match" else "Phone and cloud compared") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(counted(sides.both.clips, "clip") + " on both." + if (sides.away.clips > 0) " %,d in my cloud only.".format(sides.away.clips) else "")
                if (sides.lost > 0) Text("%,d no longer in my cloud.".format(sides.lost), color = MaterialTheme.colorScheme.error)
                if (sides.unread > 0) Text("%,d couldn't be read.".format(sides.unread), color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
                if (sides.missing.clips > 0) Tick(pick.missing, up(sides.missing, "missing clip"), if (pick.missing) sized(sides.missing) else "Phone only from now on.") { set(pick.copy(missing = it)) }
                if (sides.changed.clips > 0) Tick(pick.changed, up(sides.changed, "changed clip"), if (pick.changed) listOfNotNull(sized(sides.changed), "The earlier version stays there too.").joinToString(" · ") else "Phone only from now on.") { set(pick.copy(changed = it)) }
                if (sides.phone.clips > 0) Tick(pick.phone, up(sides.phone, "phone-only clip"), sized(sides.phone)) { set(pick.copy(phone = it)) }
                if (sides.both.clips + sides.missing.clips + sides.changed.clips + sides.phone.clips > 0) {
                    val n = foldCopies(leave).size
                    Tick(pick.remove, "Remove ${counted(n, "clip")} from this phone", if (!vm.cloudEncrypted) "Set a password for the cloud first." else listOfNotNull(leave.sumOf { s.sizes[it.id] ?: 0L }.takeIf { it > 0 }?.let { "Frees ${Format.size(it)}." }, "They stay in my cloud.").joinToString(" "),
                        enabled = vm.cloudEncrypted && n > 0) { set(pick.copy(remove = it, download = pick.download && !it)) }
                    if (pick.remove && vm.keep != Keep.Cloud) NewToCloud(vm, pick.new, inset = true) { set(pick.copy(new = it)) }
                }
                if (sides.away.clips > 0) {
                    val room = free > sides.away.bytes + (200L shl 20)
                    Tick(pick.download, "Download ${counted(sides.away.clips, "clip")} to this phone", Format.size(sides.away.bytes) + ", ${Format.size(free)} free" + if (room) "." else ": not enough.", enabled = room) { set(pick.copy(download = it, remove = pick.remove && !it)) }
                }
                if (sides.both.clips + sides.missing.clips + sides.changed.clips > 0) Tick(pick.again, "Upload everything again", "Reads every file anew. What my cloud already holds isn't sent twice.") { set(pick.copy(again = it)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (does) vm.answerSync() else vm.cancelSync() }) { Text(if (does) "Apply" else "Close") }
        },
        dismissButton = if (does) ({ TextButton(onClick = vm::cancelSync) { Text("Cancel") } }) else null,
    )
}

private fun sized(f: Whereabouts.Files) = if (f.bytes > 0) Format.size(f.bytes) else null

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
