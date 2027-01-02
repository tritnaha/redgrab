package app.redgrab.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.Clip
import app.redgrab.Figures
import app.redgrab.JudgeKind
import app.redgrab.Judgements
import app.redgrab.Judging
import app.redgrab.LookModel
import app.redgrab.MainViewModel
import app.redgrab.NO_SIGN_IN
import app.redgrab.Saw
import app.redgrab.Share
import app.redgrab.closeJudging
import app.redgrab.counted
import app.redgrab.openJudging
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The way to [JudgeScreen], under the picture check: there while clips can be looked at, and with nothing of it in SFW mode. */
@Composable
internal fun JudgeRow(vm: MainViewModel) {
    val ctx = LocalContext.current
    val picture by remember { LookModel.state(ctx) }.collectAsStateWithLifecycle()
    if (!picture.there() || vm.sfw) return
    val judged by vm.library.judged.flow.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { vm.library.judged.now() } }
    val j = judged ?: return
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Default.Checklist, null) },
        headlineContent = { Text("Judge clips") },
        supportingContent = { Text(j.line()) },
        trailingContent = { TextButton(onClick = vm::openJudging) { Text(if (j.done == 0 && j.checked == 0) "Start" else if (j.finished && j.open.isEmpty()) "Open" else "Go on") } },
    )
}

/**
 * One clip after the other, moving and without sound, and what you say it is. Whatever is hidden or blurred elsewhere is shown here as it
 * is. Of the clips your lists had hidden or blurred, which come first, it is said what for; of the others what the picture check makes of
 * them is said nowhere, it would steer the answer.
 */
@Composable
fun JudgeScreen(vm: MainViewModel, j: Judging, onSignIn: () -> Unit) {
    val ctx = LocalContext.current
    val judged by j.judged.collectAsStateWithLifecycle()
    val all = judged ?: Judgements()
    val figures = remember(all) { all.figures() }
    var results by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf(false) }
    val copy = { copyText(ctx, "Judged clips", all.text()) }
    BackHandler { vm.closeJudging() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { j.fresh() }
    LaunchedEffect(vm.needsSignIn) { if (!vm.needsSignIn && j.error != null) { if (j.error == NO_SIGN_IN) j.signedIn() else j.again() } }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = vm::closeJudging) { Icon(Icons.Default.Close, "Close") }
                Text(if (j.hidden) "%,d of %,d".format(all.checked, all.checked + j.ahead + if (j.skipped(all)) 1 else 0) else "${minOf(all.done, Judgements.ALL)} of ${Judgements.ALL}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if ((all.done > 0 || all.told.isNotEmpty()) && !j.finished) Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        if (figures != null) DropdownMenuItem({ Text("Results") }, { menu = false; results = true }, leadingIcon = { Icon(Icons.Default.Percent, null) })
                        DropdownMenuItem({ Text("Copy for training") }, { menu = false; copy() }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) })
                        if (all.done > 0) DropdownMenuItem({ Text("Delete answers") }, { menu = false; asked = true }, leadingIcon = { Icon(Icons.Default.DeleteOutline, null) })
                    }
                }
            }
            if (j.finished) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                figures?.let { Results(it) }
                Button(onClick = copy, Modifier.fillMaxWidth().padding(top = 20.dp)) { Text("Copy for training") }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = j::back) { Text("Back") }
                    TextButton(onClick = { asked = true }) { Text("Delete answers") }
                }
            } else if (j.error != null && !j.asks) {
                // (Nothing to answer: what went wrong has the whole page.)
                Wrong(vm, j, onSignIn, Modifier.weight(1f))
                if (j.canGoBack(all)) TextButton(onClick = j::back, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { Text("Back") }
            } else {
                Quiet(if (j.hidden) "What your lists hid or blurred." else "Shows everything, also what is hidden.", Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp))
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    // The clip keeps most of the room, whichever way the phone is held and however large the letters are.
                    if (maxWidth > maxHeight) Row(Modifier.fillMaxSize()) {
                        Showing(vm, j, onSignIn, Modifier.weight(1f).fillMaxHeight())
                        Answers(j, all, Modifier.weight(1.2f).fillMaxHeight())
                    } else Column(Modifier.fillMaxSize()) {
                        Showing(vm, j, onSignIn, Modifier.weight(1f).fillMaxWidth())
                        Answers(j, all, Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * .6f))
                    }
                }
            }
        }
    }
    if (results && figures != null) AlertDialog(onDismissRequest = { results = false }, title = { Text("Results") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { Results(figures) } },
        confirmButton = { TextButton(onClick = { results = false }) { Text("Close") } })
    if (asked) AlertDialog(onDismissRequest = { asked = false }, title = { Text("Delete ${counted(all.done, "answer")}?") },
        confirmButton = { TextButton(onClick = { asked = false; j.forget() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { asked = false }) { Text("Cancel") } })
}

/** The whole clip, nothing of it cut off: who is in it may stand at its edge. */
@Composable
private fun Showing(vm: MainViewModel, j: Judging, onSignIn: () -> Unit, modifier: Modifier) = Box(modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
    val c = j.clip
    when {
        c != null -> key(c.id) {
            Box(Modifier.aspectRatio(c.shape()).clip(RoundedCornerShape(look.corner ?: 8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                AsyncImage(c.thumb, "The clip", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                VideoPreview(vm, c, allowStream = true, Modifier.fillMaxSize(), stepsAside = false)
            }
        }
        j.error != null -> Wrong(vm, j, onSignIn, Modifier)
        else -> CircularProgressIndicator()
    }
}

/** Why there is no clip, and what can be done about it. */
@Composable
private fun Wrong(vm: MainViewModel, j: Judging, onSignIn: () -> Unit, modifier: Modifier) = (vm.needsSignIn && j.error == NO_SIGN_IN).let { signIn ->
    Notice(modifier.verticalScroll(rememberScrollState()), title = j.error.orEmpty(), action = if (signIn) "Sign in" else "Try again", onAction = if (signIn) onSignIn else j::again)
}

private fun Clip.shape() = if (width > 0 && height > 0) width.toFloat() / height else 9f / 16

/** The kinds, and the buttons under them; where there isn't room for both, the kinds scroll. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Answers(j: Judging, all: Judgements, modifier: Modifier) {
    // The second tap of a double one would answer for a clip that has only just come.
    val since = remember(j.clip?.id) { SystemClock.uptimeMillis() }
    val seen = { answer: () -> Unit -> { if (SystemClock.uptimeMillis() - since >= GLANCE_MS) answer() } }
    Column(modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.Bottom) {
        j.saw?.let { s -> Text("${if (s.how == Saw.How.Hidden) "Hidden" else "Blurred"} as: ${s.by?.label}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 4.dp)) }
        FlowRow(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { JudgeKind.entries.forEach { k -> Pick(k.label, k in j.kinds) { if (j.asks) j.toggle(k) } } }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = j::back, enabled = j.canGoBack(all)) { Text("Back") }
            TextButton(onClick = seen(j::skip), enabled = j.asks) { Text(if (j.skipped(all)) "Skipped" else "Skip") }
            Button(onClick = seen(j::answer), enabled = j.asks, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), modifier = Modifier.weight(1f).padding(start = 8.dp)) { Text(if (j.kinds.isEmpty()) "None of these" else "Next", textAlign = TextAlign.Center) }
        }
    }
}
/** A second tap that comes sooner than this was meant for what stood there before. */
internal const val GLANCE_MS = 300L

/** How the check did, kind by kind: how many of the clips it hides, and how many with those it blurs. */
@Composable
private fun Results(f: Figures) {
    Quiet("Of ${f.clips} picked by chance" + if (f.open > 0) ", ${f.open} still to be looked at" else "")
    ResultLine("", "Hidden", "With blurred", head = true)
    ResultLine("Any but Trans", f.any)
    JudgeKind.entries.forEach { ResultLine(it.label, f.each.getValue(it)) }
    ResultLine("None, or a toy", f.none)
}

@Composable
private fun ResultLine(name: String, s: Share) = ResultLine("$name ·\u00A0${s.all}", s.percent?.let { "$it%" } ?: "too few", s.withBlurred?.let { "$it%" })

@Composable
private fun ResultLine(name: String, hidden: String, blurred: String?, head: Boolean = false) = Row(Modifier.fillMaxWidth().padding(top = 10.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = if (head) Alignment.Bottom else Alignment.CenterVertically) {
    val style = if (head) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium
    val color = if (head) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Text(name, Modifier.weight(1.8f), style = style, color = color)
    Text(hidden, Modifier.weight(if (blurred == null) 2f else 1f), style = style, color = color, textAlign = TextAlign.End)
    if (blurred != null) Text(blurred, Modifier.weight(1f), style = style, color = color, textAlign = TextAlign.End)
}
