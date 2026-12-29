package app.redgrab.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.AutoCollect
import app.redgrab.LibraryState
import app.redgrab.MainViewModel
import app.redgrab.RgCollection
import app.redgrab.addToAutoCollection
import app.redgrab.collectionRead
import app.redgrab.counted
import app.redgrab.newAutoCollection
import app.redgrab.pickAutoCollection
import app.redgrab.readCollect
import app.redgrab.stopAutoCollection
import app.redgrab.toCollect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings → Downloads: which RedGifs collection saved clips go into, and those that were saved before. */
@Composable
internal fun AutoCollectRows(vm: MainViewModel, s: LibraryState) {
    val (id, was) = vm.autoCollect
    // (Its name may have been changed on RedGifs since.)
    val name = remember(s.collections, id, was) { s.collections.firstOrNull { it.id == id }?.name ?: was }
    val p by AutoCollect.progress.collectAsStateWithLifecycle()
    LaunchedEffect(id) { withContext(Dispatchers.IO) { vm.library.readCollect() } }
    val on = id != null && AutoCollect.on(vm.prefs)
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Default.CollectionsBookmark, null) },
        headlineContent = { Text("Also add to RedGifs") },
        supportingContent = { Text(when { id == null -> "Off."; !on -> "Off: chosen on another account."; p.gone -> "Gone on RedGifs: $name"; else -> name.orEmpty() }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        trailingContent = { TextButton(onClick = { vm.choosingCollect = true }) { Text(if (on) "Change" else "Choose") } },
    )
    if (!on || p.gone || id == null) return
    val could = (remember(s.clips, s.qualities, s.cloudFiles, s.online, s.failures, s.savedAt, id) { s.toCollect(id, vm.prefs.autoCollectAt).size } - p.fresh).coerceAtLeast(0)
    // (Until the collection was read it isn't known which are in it.)
    if (p.left > 0 || could > 0 && remember(s.collections, s.lastSynced, id) { vm.library.collectionRead() }) ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
        headlineContent = { Text("Add the ones I have") },
        supportingContent = {
            Text(listOfNotNull(if (p.left > 0) "%,d of %,d".format((p.total - p.left).coerceAtLeast(0), p.total) else counted(could, "clip"),
                if (p.refused > 0) "%,d not taken".format(p.refused) else null,
                if (p.left > 0 && p.until > System.currentTimeMillis()) "waits until " + waitText(p.until) else null).joinToString(" · "))
        },
        trailingContent = { if (p.left > 0) TextButton(onClick = vm::stopAutoCollection) { Text("Stop") } else TextButton(onClick = vm::addToAutoCollection) { Text("Add") } },
    )
}

/** The time, and the day too when it isn't today. */
private fun waitText(at: Long): String {
    val zone = java.time.ZoneId.systemDefault(); val t = java.time.Instant.ofEpochMilli(at).atZone(zone)
    return java.time.format.DateTimeFormatter.ofPattern(if (t.toLocalDate() == java.time.LocalDate.now(zone)) "HH:mm" else "EEE HH:mm", java.util.Locale.getDefault()).format(t)
}

/** Chooses that collection: one of yours on RedGifs, a new one, or none. */
@Composable
fun AutoCollectDialog(vm: MainViewModel) {
    if (!vm.choosingCollect) return
    val s by vm.state.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf<String?>(null) }
    val now = vm.autoCollect.first
    AlertDialog(
        onDismissRequest = { vm.choosingCollect = false },
        title = { Text("Also add to RedGifs") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Every RedGifs clip you save goes into it. Changes your RedGifs account.")
                @Composable fun Choice(col: RgCollection?) = Row(Modifier.fillMaxWidth().selectable(selected = now == col?.id, role = Role.RadioButton) { vm.pickAutoCollection(col) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = now == col?.id, onClick = null)
                    Text(col?.name ?: "Off", Modifier.weight(1f).padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (col != null) Text("%,d".format(col.count), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.padding(top = 8.dp)) {
                    Choice(null)
                    s.collections.forEach { Choice(it) }
                }
                val typed = name
                if (typed == null) Row(Modifier.fillMaxWidth().clickable { name = "" }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.primary)
                    Text("New collection", Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.primary)
                } else OutlinedTextField(typed, { name = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("New collection") })
            }
        },
        confirmButton = { if (name != null) TextButton(enabled = !name.isNullOrBlank(), onClick = { vm.newAutoCollection(name.orEmpty()) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = { vm.choosingCollect = false }) { Text("Cancel") } },
    )
}
