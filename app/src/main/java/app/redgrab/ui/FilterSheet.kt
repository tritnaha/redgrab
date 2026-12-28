package app.redgrab.ui

import app.redgrab.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.redgrab.AdvFilters
import app.redgrab.Length
import app.redgrab.LibraryState
import app.redgrab.MainViewModel
import app.redgrab.Sort
import app.redgrab.visibleClips

/** Sort and extra filters, built from metadata RedGifs provides with each clip. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FilterSheet(vm: MainViewModel, s: LibraryState, onClose: () -> Unit) {
    val a = vm.adv
    fun set(f: AdvFilters) { vm.adv = f }
    val unlabelled = remember(s.clips) { s.clips.any { it.sexuality.isEmpty() } }
    val audiences = remember(s.clips) { s.clips.flatMap { it.sexuality }.map { it.lowercase() }.distinct().sorted() }
    val matching = remember(s.clips, s.saved, s.onlineOnly, s.cloudFiles, s.failures, s.sizes, s.cloudWaiting, s.cloudSeen, s.stays, s.online, vm.filter, vm.query, vm.facet, a, vm.origin, vm.collection) { visibleClips(s, vm.filter, vm.query, vm.facet, a, vm.origin, vm.collection).size }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
            Text("Filters", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

            Label("Show")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // With clips kept in the cloud or online only, "All saved" is every kind and each has a chip of its own.
                val online = s.keptOnline.isNotEmpty(); val cloud = s.cloudOnly.isNotEmpty()
                FilterChip(vm.filter == app.redgrab.Filter.Saved, { vm.filter = app.redgrab.Filter.Saved }, { Text(if (online || cloud) "All saved" else "On phone") })
                if (online || cloud) FilterChip(vm.filter == app.redgrab.Filter.Phone, { vm.filter = app.redgrab.Filter.Phone }, { Text("On phone") })
                if (cloud) FilterChip(vm.filter == app.redgrab.Filter.Cloud, { vm.filter = app.redgrab.Filter.Cloud }, { Text("In my cloud only") })
                if (online) FilterChip(vm.filter == app.redgrab.Filter.Online, { vm.filter = app.redgrab.Filter.Online }, { Text(s.onlineLabel) })
                FilterChip(vm.filter == app.redgrab.Filter.New, { vm.filter = app.redgrab.Filter.New }, { Text("Not saved") })
                FilterChip(vm.filter == app.redgrab.Filter.All, { vm.filter = app.redgrab.Filter.All }, { Text("Everything") })
                FilterChip(vm.filter == app.redgrab.Filter.HD, { vm.filter = app.redgrab.Filter.HD }, { Text("Saved in HD") })
                FilterChip(vm.filter == app.redgrab.Filter.SD, { vm.filter = app.redgrab.Filter.SD }, { Text("Saved in SD") })
                FilterChip(vm.filter == app.redgrab.Filter.Edited, { vm.filter = app.redgrab.Filter.Edited }, { Text("Edited") })
            }

            Label("Kind")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(a.video == null, { set(a.copy(video = null)) }, { Text("Any") })
                FilterChip(a.video == true, { set(a.copy(video = true)) }, { Text("Videos") })
                FilterChip(a.video == false, { set(a.copy(video = false)) }, { Text("GIFs and pictures") })
            }

            Label("Length")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Length.entries.forEach { l -> FilterChip(a.length == l, { set(a.copy(length = l)) }, { Text(l.label) }) }
            }

            // What a clip's files take on the phone. Clips that aren't saved have none and are left out by any step.
            Label("File size")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Sizes.STEPS.forEach { step -> FilterChip(a.minBytes == step, { set(a.copy(minBytes = step)) }, { Text(Sizes.label(step)) }) }
            }

            // Whether a saved clip could be had again: asked of the sites from Settings ("Removed online").
            Label("Removed online")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                app.redgrab.Reach.entries.forEach { r -> FilterChip(a.reach == r, { set(a.copy(reach = r)) }, { Text(r.label) }) }
            }

            if (s.cloudWaiting != null) {
                Label("Cloud")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(a.cloud == null, { set(a.copy(cloud = null)) }, { Text("Any") })
                    FilterChip(a.cloud == true, { set(a.copy(cloud = true)) }, { Text("In the cloud") })
                    FilterChip(a.cloud == false, { set(a.copy(cloud = false)) }, { Text("Not in the cloud") })
                }
            }

            Label("Orientation")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(a.vertical == null, { set(a.copy(vertical = null)) }, { Text("Any") })
                FilterChip(a.vertical == true, { set(a.copy(vertical = true)) }, { Text("Vertical") })
                FilterChip(a.vertical == false, { set(a.copy(vertical = false)) }, { Text("Horizontal") })
            }

            Label("Sound")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(a.sound == null, { set(a.copy(sound = null)) }, { Text("Any") })
                FilterChip(a.sound == true, { set(a.copy(sound = true)) }, { Text("With sound") })
                FilterChip(a.sound == false, { set(a.copy(sound = false)) }, { Text("Silent") })
            }

            if (audiences.isNotEmpty()) {
                Label("Audience (RedGifs label)")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(a.sexuality == null, { set(a.copy(sexuality = null)) }, { Text("Any") })
                    audiences.forEach { x ->
                        FilterChip(a.sexuality.equals(x, true), { set(a.copy(sexuality = x)) }, { Text(x.replaceFirstChar { it.uppercase() }) })
                    }
                    // Most clips carry no audience at all: they are a group of their own, so they can be found.
                    if (unlabelled) FilterChip(a.sexuality == AdvFilters.NO_LABEL, { set(a.copy(sexuality = AdvFilters.NO_LABEL)) }, { Text("No label") })
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { set(AdvFilters(sort = a.sort)) }) { Text("Reset") }
                Spacer(Modifier.weight(1f))
                Button(onClick = onClose) { Text("Show %,d clips".format(matching)) }
            }
        }
    }
}

@Composable
private fun Label(t: String) {
    Text(t, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
}
