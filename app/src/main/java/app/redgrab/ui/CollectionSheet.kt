package app.redgrab.ui

import app.redgrab.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Which collections the given clips are in. One sheet for a clip being saved, a clip in the clip
 * view and a selection in the grid. A box is ticked when every clip is in the collection, shows a
 * dash when only some are, and is empty when none is; tapping changes it for all of them.
 * Collections that are also on RedGifs say so: changing those changes your RedGifs account, and
 * taking clips out of one is asked first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionSheet(vm: MainViewModel, c: MainViewModel.Collecting) {
    val s by vm.state.collectAsStateWithLifecycle()
    val clips = c.clips
    val n = clips.size
    // How many of the clips are in each collection as the sheet opens, and how many clips each holds in all.
    val before = remember(clips) { clips.flatMap { it.cols }.groupingBy { it }.eachCount() }
    val sizes = remember(s.clips) { s.clips.flatMap { it.cols }.groupingBy { it }.eachCount() }
    val anyRedGifs = remember(clips, vm.signedIn) { clips.any(vm::canCollect) }
    val picked = remember { mutableStateMapOf<String, Boolean>() }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var alsoRedGifs by remember { mutableStateOf(false) }
    // A collection is being made (with "Also on RedGifs" that takes a request): the answer waits for it.
    var creating by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<Set<String>, Set<String>>?>(null) }

    fun stateOf(id: String): ToggleableState = picked[id]?.let { if (it) ToggleableState.On else ToggleableState.Off }
        ?: when (before[id] ?: 0) { 0 -> ToggleableState.Off; n -> ToggleableState.On; else -> ToggleableState.Indeterminate }
    fun toggle(id: String) { picked[id] = stateOf(id) != ToggleableState.On }
    fun finish() {
        val add = picked.filter { (id, on) -> on && (before[id] ?: 0) < n }.keys.toSet()
        val remove = picked.filter { (id, on) -> !on && (before[id] ?: 0) > 0 }.keys.toSet()
        if (c.online) return vm.keepOnline(clips, add)
        if (c.save) return vm.saveOnline(clips.first(), c.quality, to = add, place = c.place)
        val shelves = s.shelves.associateBy { it.id }
        if (remove.any { id -> shelves[id]?.let { vm.removalReachesRedGifs(it, clips) } == true }) confirm = add to remove
        else vm.applyCollections(clips, add, remove)
    }

    ModalBottomSheet(onDismissRequest = vm::closeCollecting, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 12.dp).navigationBarsPadding()) {
            Text(if (c.online) (if (n == 1) "Keep on RedGifs in" else "Keep %,d on RedGifs in".format(n)) else if (c.save) "Save to" else if (n == 1) "Add to collection" else "Add %,d clips to".format(n),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
                if (!naming) Row(Modifier.fillMaxWidth().clickable { naming = true }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(14.dp))
                    Text("New collection", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                } else Column(Modifier.padding(horizontal = 20.dp)) {
                    OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("New collection") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // (Kept online only: the collection is always one on RedGifs.)
                        if (vm.signedIn && !c.online) Row(Modifier.clickable { alsoRedGifs = !alsoRedGifs }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(alsoRedGifs, { alsoRedGifs = it })
                            Text("Also on RedGifs", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(enabled = name.isNotBlank(), onClick = {
                            creating = true
                            vm.newCollection(name, alsoRedGifs || c.online) { id -> picked[id] = true; creating = false }
                            name = ""; naming = false; alsoRedGifs = false
                        }) { Text("Create") }
                    }
                }
                // Kept online only: every collection that is on RedGifs, the app's own that are linked to one among them.
                val own = if (c.online) emptyList() else s.shelves.filter { it.local }
                // RedGifs' own collections take RedGifs clips only.
                val theirs = if (c.online) s.shelves.filter { it.rgId != null } else if (anyRedGifs) s.shelves.filter { !it.local } else emptyList()
                if (own.isNotEmpty()) Label("On this phone")
                val l = look
                val order = remember(s.shelves) { s.shelves.map { it.id } }
                own.forEach { shelf -> ShelfRow(shelf, stateOf(shelf.id), sizes[shelf.id] ?: 0, l.band(setOf(shelf.id), order, false)) { toggle(shelf.id) } }
                if (theirs.isNotEmpty()) Label("On RedGifs · changes your account")
                theirs.forEach { shelf -> ShelfRow(shelf, stateOf(shelf.id), sizes[shelf.id] ?: 0, l.band(setOf(shelf.id), order, false)) { toggle(shelf.id) } }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                // For clips that are on the phone: delete them from here. One tap, with "Undo" on the message that follows.
                if (!c.save && !c.online && clips.all { !it.isCopy && s.has(it.id) }) TextButton(onClick = { vm.deleteWithUndo(clips) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (n == 1) "Delete" else "Delete %,d".format(n))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = vm::closeCollecting) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                // Kept online only: at least one collection on RedGifs, or there would be nowhere the clip is kept.
                val onRedGifs = remember(s.shelves) { s.shelves.filter { it.rgId != null }.mapTo(HashSet()) { it.id } }
                Button(onClick = ::finish, enabled = !creating && (!c.online || picked.any { (id, on) -> on && id in onRedGifs })) {
                    Text(if (creating) "Creating…" else if (c.online) "Keep" else if (c.save) "Save" else "Done")
                }
            }
        }
    }

    confirm?.let { (add, remove) ->
        val names = s.shelves.filter { it.id in remove && vm.removalReachesRedGifs(it, clips) }.joinToString { it.name }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Remove on RedGifs too?") },
            text = { Text("$names is also on RedGifs. This changes your RedGifs account.") },
            confirmButton = { TextButton(onClick = { confirm = null; vm.applyCollections(clips, add, remove) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 2.dp))

@Composable
private fun ShelfRow(shelf: Shelf, state: ToggleableState, size: Int, band: Color?, onToggle: () -> Unit) {
    val l = look
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = shelf.name, onClick = onToggle).padding(start = 8.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        TriStateCheckbox(state, onClick = onToggle)
        // The collection's own sign, where the theme gives it one; Spines sets the name as it is on its label.
        if (l.signsShelves) ShelfSign(shelf.name, band, Modifier.padding(end = 10.dp))
        if (l.mark == ClipMark.Band) Text(l.text(shelf.name), Modifier.weight(1f).semantics { contentDescription = shelf.name }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        else Text(shelf.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        // A collection made in the app that is kept on RedGifs as well.
        if (shelf.local && shelf.rgId != null) Icon(Icons.Default.Cloud, "Also on RedGifs", Modifier.padding(horizontal = 8.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("%,d".format(size), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Rename or delete the collections made in the app. */
@Composable
fun ManageCollections(vm: MainViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<LocalCollection?>(null) }
    var deleting by remember { mutableStateOf<LocalCollection?>(null) }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { vm.managingCollections = false },
        title = { Text("Collections") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (s.localCollections.isEmpty()) Text("None yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.localCollections.forEach { col ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(col.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (col.rgId != null) Icon(Icons.Default.Cloud, "Also on RedGifs", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { name = col.name; renaming = col }) { Icon(Icons.Default.Edit, "Rename ${col.name}") }
                        IconButton(onClick = { deleting = col }) { Icon(Icons.Default.DeleteOutline, "Delete ${col.name}") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.managingCollections = false }) { Text("Done") } },
    )
    renaming?.let { col ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename") },
            text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.renameCollection(col.id, name); renaming = null }) { Text("Rename") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { col ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${col.name}?") },
            text = { Text(if (col.rgId != null) "Its clips stay saved. The collection on RedGifs isn't changed." else "Its clips stay saved.") },
            confirmButton = { TextButton(onClick = { vm.deleteCollection(col.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}
