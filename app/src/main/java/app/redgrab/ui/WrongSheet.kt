package app.redgrab.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.Against
import app.redgrab.Clip
import app.redgrab.JudgeKind
import app.redgrab.MainViewModel
import app.redgrab.Saw
import app.redgrab.Told
import app.redgrab.callRight
import app.redgrab.callWrong
import app.redgrab.calledFor
import app.redgrab.counted
import app.redgrab.say
import app.redgrab.showAnyway
import app.redgrab.wantOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// What you say of the picture check's verdicts: "Wrong" and "Right" under a clip it had blurred or hidden, "What is it really?", and where
// that is collected.

/**
 * What is being answered to "What is it really?" about [clip]. Held by the view model, like [DislikeDraft]. [offered]: every kind but the one
 * it was taken for. What was said of the clip [before] is filled in, without the description [by] that is called wrong.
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

/** Opens "What is it really?" for a clip the picture check has, or had, something against. */
fun MainViewModel.askWrong(clip: Clip) {
    val want = calledFor(clip)?.let(::wantOf) ?: return
    val (of, _) = Told.split(listOf(want))
    correcting = WrongDraft(clip, JudgeKind.entries - of, library.judged.flow.value?.told(clip.id), Told.by(want))
}

/** A tap on a blurred clip in the list: it is shown where it is, and can be called wrong from the message. */
fun MainViewModel.showBlurred(clip: Clip) {
    val a = calledFor(clip)
    showAnyway(clip)
    if (a != null) say(a.line(), "Wrong", clip = clip.id) { askWrong(clip) }
}

private fun Against.line() = (if (how == Saw.How.Hidden) "Hidden: " else "Blurred: ") + why.text.replaceFirstChar(Char::lowercase)

/** "What is it really?": the other kinds, and a line for what is none of them. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WrongSheet(vm: MainViewModel, d: WrongDraft) {
    val close = { vm.correcting = null }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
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
                Button(onClick = { if (vm.correcting === d) { close(); vm.callWrong(d.clip, d.kinds, d.words) } }) { Text(if (d.none) "None of these" else "Done") }
            }
        }
    }
}

/** Over the buttons of a clip the picture check had blurred or hidden: what for, and whether that was right. What was said before is marked, and can be changed. */
@Composable
internal fun RightOrWrong(vm: MainViewModel, clip: Clip, modifier: Modifier = Modifier) {
    val a = vm.calledFor(clip) ?: return
    val judged by vm.library.judged.flow.collectAsStateWithLifecycle()
    // (An answer about another description says nothing of this one.)
    val by = vm.wantOf(a)?.let(Told::by)
    val said = judged?.told(clip.id)?.takeIf { it.by == by }?.right
    Row(modifier.clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.5f)).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.VisibilityOff, if (a.how == Saw.How.Hidden) "Hidden" else "Blurred", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(a.why.text, color = Color.White, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Said("Wrong", said == false) { vm.askWrong(clip) }
        Said("Right", said == true) { if (said != true) vm.callRight(clip) }
    }
}

@Composable
private fun Said(label: String, on: Boolean, onClick: () -> Unit) = TextButton(onClick, Modifier.semantics { selected = on }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
    if (on) Icon(Icons.Default.Check, null, Modifier.padding(end = 4.dp).size(16.dp))
    Text(label)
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
