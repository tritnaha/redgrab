package app.redgrab.ui

import app.redgrab.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Before a RedGifs video is saved from Online: a file on the phone, or kept online only (in a RedGifs collection, played from the site). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SaveChoiceDialog(vm: MainViewModel, c: MainViewModel.SaveChoice) {
    if (vm.canUseCloud) return SaveToDialog(vm, c)
    // Ticked when an answer is remembered (the question then only comes up when Save is held).
    var remember by remember { mutableStateOf(vm.saveWhere != SaveWhere.ASK) }
    AlertDialog(
        onDismissRequest = { vm.saveChoice = null },
        title = { Text(if (c.clips.size == 1) "Save" else "Save %,d".format(c.clips.size)) },
        text = {
            Row(Modifier.fillMaxWidth().toggleable(value = remember, role = Role.Checkbox) { remember = it }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = remember, onCheckedChange = null)
                Text("Remember this choice", modifier = Modifier.padding(start = 12.dp))
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { vm.saveChoice = null }) { Text("Cancel") }
                TextButton(onClick = { vm.answerSave(online = true, remember = remember) }) { Text("On RedGifs only") }
                Button(onClick = { vm.answerSave(online = false, remember = remember) }) { Text("Phone") }
            }
        },
    )
}

/** "Remove from phone, keep on RedGifs": asked first, then its progress, then what was done. */
@Composable
fun OffloadDialogs(vm: MainViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    vm.offloadAsk?.let { clips ->
        val bytes = clips.sumOf { s.sizes[it.id] ?: 0L }
        AlertDialog(
            onDismissRequest = { vm.offloadAsk = null },
            title = { Text(if (clips.size == 1) "Remove from this phone?" else "Remove %,d from this phone?".format(clips.size)) },
            text = { Text((if (bytes > 0) "Frees ${Format.size(bytes)}. " else "") + "Kept on RedGifs. A clip RedGifs no longer has keeps its file.") },
            confirmButton = { TextButton(onClick = vm::confirmOffload) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { vm.offloadAsk = null }) { Text("Cancel") } },
        )
    }
    if (!vm.offloadShown) return
    val p by KeepOnline.progress.collectAsStateWithLifecycle()
    fun close() { vm.offloadShown = false; KeepOnline.clear() }
    if (p.running) AlertDialog(
        onDismissRequest = { vm.offloadShown = false },
        title = { Text("Removing from phone") },
        text = {
            Column {
                Text("%,d of %,d".format(p.done, p.total))
                LinearProgressIndicator(progress = { if (p.total > 0) p.done.toFloat() / p.total else 0f }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        },
        confirmButton = { TextButton(onClick = { vm.offloadShown = false }) { Text("Hide") } },
        dismissButton = { TextButton(onClick = { KeepOnline.stop() }) { Text("Stop") } },
    ) else AlertDialog(
        onDismissRequest = ::close,
        title = { Text("Removed %,d".format(p.removed) + if (p.freed > 0) " · ${Format.size(p.freed)}" else "") },
        text = (listOfNotNull("%,d left on this phone".format(p.kept).takeIf { p.kept > 0 }, p.message).takeIf { it.isNotEmpty() })?.let { lines -> { Text(lines.joinToString(". ")) } },
        confirmButton = { TextButton(onClick = ::close) { Text("OK") } },
    )
}
