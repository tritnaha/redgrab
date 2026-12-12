package app.redgrab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BlurOff
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.redgrab.Format
import app.redgrab.MainViewModel
import app.redgrab.ShareItem
import app.redgrab.blurShare
import app.redgrab.cancelShareChoice
import app.redgrab.cancelSharing
import app.redgrab.editForShare
import app.redgrab.muteShare
import app.redgrab.shareTo
import coil3.compose.AsyncImage

/**
 * Asked before every send to WhatsApp. Each send starts with its videos without sound and opening blurred;
 * the two switches change that for all of them, the marks on a clip's row for that clip, and "Edit" opens
 * the editor on it for this send only. Then Send, or which WhatsApp when there are two.
 */
@Composable
fun ShareDialog(vm: MainViewModel, choice: MainViewModel.ShareChoice) {
    val items = choice.items
    val videos = items.filter { !it.clip.isImage }
    AlertDialog(
        onDismissRequest = vm::cancelShareChoice,
        title = { Text(if (items.size == 1) "Send to WhatsApp" else "Send %,d to WhatsApp".format(items.size)) },
        text = {
            Column {
                AllSwitch("Mute", videos.isNotEmpty() && videos.all { it.mute }, videos.isNotEmpty()) { vm.muteShare(it) }
                AllSwitch("Blur preview", videos.isNotEmpty() && videos.all { it.blur }, videos.isNotEmpty()) { vm.blurShare(it) }
                if (videos.size < items.size) Text("Pictures go as they are.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(max = 280.dp)) {
                    items(items, key = { it.clip.id }) { ShareRow(vm, it, alone = items.size == 1) }
                }
            }
        },
        confirmButton = {
            Row {
                choice.apps.forEach { (pkg, label) -> TextButton(onClick = { vm.shareTo(pkg) }) { Text(if (choice.apps.size == 1) "Send" else label) } }
            }
        },
        dismissButton = { TextButton(onClick = vm::cancelShareChoice) { Text("Cancel") } },
    )
}

@Composable
private fun AllSwitch(label: String, on: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(on, onCheckedChange = null, enabled = enabled)
    }
}

/** One clip of the send: what it is, and for a video its sound, its blur (with several clips) and the editor. */
@Composable
private fun ShareRow(vm: MainViewModel, item: ShareItem, alone: Boolean) {
    val c = item.clip
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val loud = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(thumbModel(vm.state.value, vm.library, c), null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                .then(if (vm.sfw) Modifier.blur(12.dp) else Modifier))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(c.user.ifBlank { c.copyFile?.substringAfterLast('/') ?: c.id }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.note ?: if (c.isImage) "Picture" else Format.duration(c.duration),
                style = MaterialTheme.typography.bodySmall, color = if (item.note != null) loud else quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!c.isImage) {
            // A clip that goes with its sound, or unblurred, stands out from the rest.
            if (!alone) {
                IconToggleButton(item.mute, { vm.muteShare(c.id, it) }, Modifier.size(40.dp)) {
                    if (item.mute) Icon(Icons.AutoMirrored.Filled.VolumeOff, "Sound off", tint = quiet) else Icon(Icons.AutoMirrored.Filled.VolumeUp, "Sound on", tint = loud)
                }
                IconToggleButton(item.blur, { vm.blurShare(c.id, it) }, Modifier.size(40.dp)) {
                    if (item.blur) Icon(Icons.Default.BlurOn, "Blurred", tint = quiet) else Icon(Icons.Default.BlurOff, "Not blurred", tint = loud)
                }
            }
            IconButton(onClick = { vm.editForShare(c.id) }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Edit, if (item.edited != null) "Edit again" else "Edit", tint = if (item.edited != null) loud else quiet)
            }
        }
    }
}

/** Shown while several clips are made ready: how far it is, and a way to stop. */
@Composable
fun ShareProgressDialog(vm: MainViewModel, done: Int, all: Int) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Preparing %,d of %,d".format(done + 1, all)) },
        text = { LinearProgressIndicator(progress = { done / all.toFloat() }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = vm::cancelSharing) { Text("Cancel") } },
    )
}
