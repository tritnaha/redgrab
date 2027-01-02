package app.redgrab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.RuleFolder
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.Clip
import app.redgrab.JudgeKind
import app.redgrab.MainViewModel
import app.redgrab.Saw
import app.redgrab.Told
import app.redgrab.callWrong
import app.redgrab.calledFor
import app.redgrab.counted
import app.redgrab.wantOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// What you say of the picture check's verdicts, under the thumbs-down of a clip it had blurred or hidden: that it was wrong, and what the clip
// is really. And where that is collected.

/**
 * What is being answered to "What is it really?" about [clip], in the place of [DislikeDraft]. [offered]: every kind but the one it was
 * taken for. What was said of the clip [before] is filled in, without the description [by] that is called wrong.
 */
class WrongDraft(val clip: Clip, val offered: List<JudgeKind>, before: Told?, by: String) {
    var kinds by mutableStateOf(before?.kinds.orEmpty().filterTo(LinkedHashSet()) { it in offered } as Set<JudgeKind>)
        private set
    var words by mutableStateOf(before?.words.orEmpty().split(", ").filter { it != by }.joinToString(", "))
        private set
    val none get() = kinds.isEmpty() && words.isBlank()
    fun toggle(k: JudgeKind) { kinds = if (k in kinds) kinds - k else kinds + k }
    fun type(t: String) { words = t.take(MOST) }

    private companion object { const val MOST = 200 }
}

/** "What is it really?" about a clip the picture check has, or had, something against; null: it has nothing. */
internal fun MainViewModel.wrongDraft(clip: Clip): WrongDraft? {
    val want = calledFor(clip)?.let(::wantOf) ?: return null
    return WrongDraft(clip, JudgeKind.entries - Told.split(listOf(want)).first, library.judged.flow.value?.told(clip.id), Told.by(want))
}

/** You have said it was wrong about [clip]. (An answer about another description says nothing of this one.) */
internal fun MainViewModel.saidWrong(clip: Clip): Boolean = calledFor(clip)?.let(::wantOf)?.let { w -> library.judged.flow.value?.told(clip.id)?.let { it.right == false && it.by == Told.by(w) } } == true

/** At the top of the thumbs-down's sheet, for a clip the picture check had blurred or hidden: what for, and the way to say that it was wrong. */
@Composable
internal fun WrongRow(vm: MainViewModel, d: DislikeDraft) {
    val a = remember(d) { vm.calledFor(d.clip) } ?: return
    val said = remember(d) { vm.saidWrong(d.clip) }
    Surface(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = RoundedCornerShape(look.corner ?: 12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.VisibilityOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Text((if (a.how == Saw.How.Hidden) "Hidden: " else "Blurred: ") + a.why.text.replaceFirstChar(Char::lowercase), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
            TextButton(onClick = { d.wrong = vm.wrongDraft(d.clip) }, Modifier.semantics { selected = said }) {
                if (said) Icon(Icons.Default.Check, null, Modifier.padding(end = 4.dp).size(16.dp))
                Text("Wrong")
            }
        }
    }
}

/** "What is it really?": the other kinds, and a line for what is none of them. In the sheet of the thumbs-down. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WrongAnswer(vm: MainViewModel, d: WrongDraft, close: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.padding(bottom = 12.dp).navigationBarsPadding().imePadding()) {
        Text("What is it really?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 8.dp)) {
            CompactTouch { FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { d.offered.forEach { k -> Pick(k.label, k in d.kinds) { d.toggle(k) } } } }
            OutlinedTextField(d.words, d::type, Modifier.fillMaxWidth().padding(top = 4.dp), label = { Text("Something else") }, maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = close) { Text("Cancel") }
            Spacer(Modifier.width(8.dp))
            // (Pressed twice before the sheet is gone: "Undo" would lead back to the first time.)
            Button(onClick = { if (vm.disliking?.wrong === d) { close(); vm.callWrong(d.clip, d.kinds, d.words) } }) { Text(if (d.none) "None of these" else "Done") }
        }
    }
}

/** What you said of its verdicts so far, to be copied for training together with the answers of "Judge clips". There once there is something. */
@Composable
internal fun CorrectionsRow(vm: MainViewModel, askDelete: (title: String, delete: () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val judged by vm.library.judged.flow.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { vm.library.judged.now() } }
    val j = judged?.takeIf { it.told.isNotEmpty() && !vm.sfw } ?: return
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Default.RuleFolder, null) },
        headlineContent = { Text("Corrections") },
        supportingContent = { Text(j.toldLine()) },
        trailingContent = {
            @Composable fun Both() {
                TextButton(onClick = { copyText(ctx, "Corrections", j.text()) }) { Text("Copy") }
                IconButton(onClick = { askDelete("Delete ${counted(j.told.size, "correction")}?") { vm.library.judged.change { it.copy(told = emptyList()) } } }) { Icon(Icons.Default.DeleteOutline, "Delete corrections") }
            }
            if (LocalDensity.current.fontScale > 1.2f) Column(horizontalAlignment = Alignment.End) { Both() } else Row(verticalAlignment = Alignment.CenterVertically) { Both() }
        },
    )
}
