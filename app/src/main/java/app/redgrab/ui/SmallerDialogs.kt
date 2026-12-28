package app.redgrab.ui

import app.redgrab.*
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import coil3.compose.AsyncImage
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * "Make smaller": what each level would free, then the run, each result against its original with the question whether
 * it may replace it, and what was done. A result that waits for an answer is shown even when the run was hidden.
 */
@Composable
fun SmallerDialogs(vm: MainViewModel) {
    val st by Smaller.state.collectAsStateWithLifecycle()
    st.ask?.let { ask -> key(ask.clip.id) { SmallerReview(vm, ask) }; return }
    if (!vm.smallerShown) return
    val ctx = LocalContext.current
    fun close() { vm.smallerShown = false; Smaller.clear() }
    when (st.phase) {
        Smaller.Phase.Idle -> LaunchedEffect(Unit) { vm.smallerShown = false }
        Smaller.Phase.Looking -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Make smaller") },
            text = {
                Column {
                    Text("Looking at %,d of %,d".format(st.looked, st.total))
                    LinearProgressIndicator(progress = { if (st.total > 0) st.looked.toFloat() / st.total else 0f }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                }
            },
            confirmButton = { TextButton(onClick = { Smaller.stop(); vm.smallerShown = false }) { Text("Cancel") } },
        )
        Smaller.Phase.Ready -> {
            var level by rememberSaveable { mutableStateOf(Smaller.Level.Medium) }
            var rank by rememberSaveable { mutableStateOf(Smaller.Rank.Frees) }
            // The clips taken out of the run: none at first.
            var skip by remember(st.items) { mutableStateOf(emptySet<String>()) }
            val chosen = remember(st.items, skip) { st.items.filter { it.clip.id !in skip } }
            val sums = remember(chosen) { Smaller.Level.entries.associateWith { Smaller.sum(chosen, it) } }
            val sum = sums.getValue(level)
            val ranked = remember(st.items, level, rank) { Smaller.ranked(st.items, level, rank) }
            val lib by vm.state.collectAsStateWithLifecycle()
            AlertDialog(
                onDismissRequest = ::close,
                title = { Text("Make smaller") },
                text = {
                    LazyColumn {
                        items(Smaller.Level.entries, key = { it.name }) { l ->
                            val x = sums.getValue(l)
                            Row(Modifier.fillMaxWidth().selectable(selected = l == level, role = Role.RadioButton, onClick = { level = l }).padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = l == level, onClick = null)
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(l.label, fontWeight = FontWeight.Medium)
                                    Text(if (x.convert == 0) "Nothing to gain" else "${Format.size(x.now)} → about ${Format.size(x.after)} · frees about ${Format.size(x.frees)}",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        item(key = "sum") {
                            val lines = listOfNotNull(
                                "%,d of %,d".format(sum.convert, st.items.size) + if (st.items.size == 1) " clip" else " clips",
                                Smaller.reasons(sum.left).takeIf { it.isNotEmpty() }?.let { "Left alone: $it" },
                                "%,d not chosen".format(st.items.size - chosen.size).takeIf { chosen.size < st.items.size },
                                "%,d can't be downloaded again: asked one by one".format(sum.ask).takeIf { sum.ask > 0 },
                            )
                            Text(lines.joinToString(". "), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp))
                        }
                        if (ranked.isNotEmpty()) {
                            item(key = "order") {
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                                    Smaller.Rank.entries.forEachIndexed { i, r ->
                                        SegmentedButton(rank == r, { rank = r }, SegmentedButtonDefaults.itemShape(i, Smaller.Rank.entries.size)) { Text(r.label, maxLines = 1) }
                                    }
                                }
                            }
                            item(key = "picks") {
                                FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(skip.isEmpty(), { skip = emptySet() }, { Text("All") })
                                    listOf(10, 25, 50).filter { it < ranked.size }.forEach { n ->
                                        val beyond = Smaller.beyond(ranked, n)
                                        FilterChip(skip == beyond, { skip = beyond }, { Text("Top $n") })
                                    }
                                }
                            }
                            items(ranked, key = { it.clip.id }) { i ->
                                val on = i.clip.id !in skip
                                val f = i.facts!!
                                val after = Smaller.estimate(level, f)
                                Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { skip = if (it) skip - i.clip.id else skip + i.clip.id }.padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(on, null)
                                    AsyncImage(model = thumbModel(lib, vm.library, i.clip), contentDescription = null, contentScale = ContentScale.Crop,
                                        modifier = Modifier.padding(start = 8.dp).size(36.dp, 48.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh))
                                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                        Text(i.clip.user.ifEmpty { i.clip.tags.firstOrNull() ?: "Clip" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${Format.size(f.bytes)} → about ${Format.size(after)}", style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    Text("−" + Format.size((f.bytes - after).coerceAtLeast(0)), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
                                }
                            }
                        }
                    }
                },
                confirmButton = { Button(onClick = { Smaller.start(ctx, level, skip) }, enabled = sum.convert > 0) { Text("Start") } },
                dismissButton = { TextButton(onClick = ::close) { Text("Cancel") } },
            )
        }
        Smaller.Phase.Working -> {
            // The phone stays awake while this is on screen: a run over many clips takes a while.
            val view = LocalView.current
            DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
            AlertDialog(
                onDismissRequest = { vm.smallerShown = false },
                title = { Text("Making smaller") },
                text = {
                    Column {
                        Text("%,d of %,d".format((st.done + 1).coerceAtMost(st.todo), st.todo) + if (st.freed > 0) " · freed ${Format.size(st.freed)}" else "")
                        LinearProgressIndicator(progress = { if (st.todo > 0) (st.done + st.part / 100f) / st.todo else 0f }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                    }
                },
                confirmButton = { TextButton(onClick = { vm.smallerShown = false }) { Text("Hide") } },
                dismissButton = { TextButton(onClick = { Smaller.stop() }) { Text("Stop") } },
            )
        }
        Smaller.Phase.Done -> AlertDialog(
            onDismissRequest = ::close,
            title = { Text("Made %,d smaller".format(st.replaced) + if (st.freed > 0) " · freed ${Format.size(st.freed)}" else "") },
            text = (listOfNotNull(Smaller.reasons(st.left).takeIf { it.isNotEmpty() }?.let { "Left alone: $it" }, st.message).takeIf { it.isNotEmpty() })?.let { lines -> { Text(lines.joinToString(". ")) } },
            confirmButton = { TextButton(onClick = ::close) { Text("OK") } },
        )
    }
}

/** One result against its original: the same player shows either, from the same moment, so the two can be flicked between. */
@OptIn(UnstableApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SmallerReview(vm: MainViewModel, ask: Smaller.Ask) {
    val ctx = LocalContext.current
    var original by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }
    val exo = remember { ExoPlayer.Builder(ctx).build().apply { repeatMode = Player.REPEAT_MODE_ONE; volume = 0f } }
    // Once answered, the run is on screen again: also one that was hidden before it asked.
    fun answer(reply: Smaller.Reply) { vm.smallerShown = true; Smaller.answer(reply, all && reply != Smaller.Reply.Cancel) }
    DisposableEffect(exo) { onDispose { exo.release() } }
    LaunchedEffect(exo, original) {
        val at = exo.currentPosition.coerceAtLeast(0)
        exo.setMediaItem(MediaItem.fromUri(if (original) ask.original else Uri.fromFile(ask.made)), at)
        exo.prepare()
        exo.play()
    }
    // Never keeps playing once the app is in the background.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(exo, lifecycle) {
        val obs = LifecycleEventObserver { _, ev -> if (ev == Lifecycle.Event.ON_STOP) exo.pause() else if (ev == Lifecycle.Event.ON_START) exo.play() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val shape = if (ask.clip.width > 0 && ask.clip.height > 0) ask.clip.width.toFloat() / ask.clip.height else 9f / 16f
    Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Surface(shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp, modifier = Modifier.padding(16.dp).fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Replace the original?", style = MaterialTheme.typography.titleLarge)
                Box(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.5f).dp).clip(RoundedCornerShape(12.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center) {
                    AndroidView(modifier = Modifier.aspectRatio(shape, matchHeightConstraintsFirst = shape < 1f), factory = { c ->
                        PlayerView(c).apply { useController = false; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; player = exo }
                    })
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(selected = original, onClick = { original = true }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Original") }
                    SegmentedButton(selected = !original, onClick = { original = false }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Smaller") }
                }
                Text("${Format.size(ask.before)} → ${Format.size(ask.after)} · −${((ask.before - ask.after) * 100 / ask.before.coerceAtLeast(1)).toInt()}% · ${ask.db.toInt()} dB")
                if (ask.irreplaceable) Text("Can't be downloaded again", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                else if (ask.more > 0) Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { all = !all }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = all, onCheckedChange = null)
                    Text("For all selected (%,d more)".format(ask.more), modifier = Modifier.padding(start = 12.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { answer(Smaller.Reply.Cancel) }) { Text("Cancel") }
                    TextButton(onClick = { answer(Smaller.Reply.No) }) { Text("No") }
                    Button(onClick = { answer(Smaller.Reply.Yes) }) { Text("Yes") }
                }
            }
        }
    }
}
