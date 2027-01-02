package app.redgrab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.Clip
import app.redgrab.ContentPrefs
import app.redgrab.Creators
import app.redgrab.DislikeWords
import app.redgrab.Dislikes
import app.redgrab.HiddenTags
import app.redgrab.LookHalf
import app.redgrab.LookModel
import app.redgrab.MainViewModel
import app.redgrab.PictureCheck
import app.redgrab.Want
import app.redgrab.calledFor
import app.redgrab.dislike
import app.redgrab.isHiddenTag
import app.redgrab.stillShown
import app.redgrab.undoDislike
import app.redgrab.wantOf
import app.redgrab.why
import kotlin.math.roundToInt

/**
 * What is being answered to "What don't you want to see?" about [clip]. Held by the view model, so that turning the phone or
 * the app lock coming on in between loses nothing. [because]: what the clip was blurred for, which is ticked from the start.
 */
class DislikeDraft(val clip: Clip, because: Want? = null) {
    /** Of the ones that are offered. */
    var kinds by mutableStateOf(setOfNotNull(because?.takeIf { it in DislikeWords.MAIN }))
        private set
    var text by mutableStateOf(because?.takeIf { it !in DislikeWords.MAIN }?.text.orEmpty())
        private set
    /** Read in the text and taken off again. */
    private var off by mutableStateOf(emptySet<Want>())
    /** What the content filter goes on showing all the same. */
    private var kept by mutableStateOf(emptySet<String>())
    var tags by mutableStateOf(emptySet<String>())
        private set
    var creator by mutableStateOf(false)
        private set
    var onlyThis by mutableStateOf(false)
        private set
    /** Hidden, and the picture check is on its way: its progress stands in the sheet's place. */
    var sent by mutableStateOf(false)
    /** The picture check was wrong about the clip: what it is really is asked in the sheet's place. */
    var wrong by mutableStateOf<WrongDraft?>(null)

    private val said by derivedStateOf { DislikeWords.read(text) }
    /** What was understood of the text: chips that can be taken off. */
    val read: List<Want> get() = said.filter { it !in off && !Dislikes.tooWide(it) }
    /** Something was typed that nothing can be hidden by, or that would match nearly everything. */
    val vague: Boolean get() = text.isNotBlank() && (said.isEmpty() || said.any(Dislikes::tooWide))
    val wants: List<Want> get() = (DislikeWords.MAIN.filter { it in kinds } + read).distinct()
    /** The labels of the content filter that stand for just what was said: "trans", "gay" for men only, and "animated". */
    val labels: List<String> get() = wants.mapNotNull { DislikeWords.LABELS[it.concept] }
    /** Those of them that "Hide" switches off. */
    val labelsOff: List<String> get() = labels.filter { it !in kept }
    /** The words half of the model is needed for these. */
    val ownWords: Boolean get() = wants.any { it.concept == null }
    /** The tags that can be hidden with it: the clip's own, and RedGifs' tags for what was picked, which its picture often doesn't show. */
    val offered: List<String> by derivedStateOf { HiddenTags.tidy(clip.tags + wants.flatMap { DislikeWords.TAGS[it.concept].orEmpty() }) }
    /** Those picked. (What was picked with a kind goes with it.) */
    val tagsOn: List<String> get() = offered.filter { it in tags }
    val any: Boolean get() = onlyThis || creator || tagsOn.isNotEmpty() || wants.isNotEmpty()

    fun toggle(w: Want) { kinds = if (w in kinds) kinds - w else kinds + w; if (w in kinds) onlyThis = false }
    /** What was taken off stays off as long as it stands there: typed anew it is meant after all. */
    fun type(t: String) { text = t.take(MOST); off = off.intersect(said.toSet()); if (t.isNotBlank()) onlyThis = false }
    fun takeOff(w: Want) { off = off + w }
    fun toggleLabel(l: String) { kept = if (l in kept) kept - l else kept + l }
    fun toggleTag(t: String) { tags = if (t in tags) tags - t else tags + t; if (t in tags) onlyThis = false }
    fun byCreator(on: Boolean) { creator = on; if (on) onlyThis = false }
    /** This clip and nothing else: whatever else was picked goes. */
    fun only(on: Boolean) { onlyThis = on; if (on) { kinds = emptySet(); type(""); tags = emptySet(); creator = false } }

    private companion object { const val MOST = 300 }
}

/** Opens the question about [clip]. For one the picture check had blurred or hidden, with what for ticked; unless you said that was wrong, or have switched that kind off since, which "Hide" would switch on again. */
fun MainViewModel.askDislike(clip: Clip) {
    if (sfw) return
    disliking = DislikeDraft(clip, calledFor(clip)?.takeIf { dislikes[it.why.rule.orEmpty()]?.on == true && !saidWrong(clip) }?.let(::wantOf))
}

/** "123 MB": how large a file is, without decimals. */
internal fun megabytes(b: Long): String = "%,d MB".format((b / 1e6).roundToInt())

/** Whether nothing has to come (any more) before pictures can be looked at. A stand-in in a test needs no file. */
internal fun LookModel.State.there() = this == LookModel.State.Ready || PictureCheck.forTests != null

/** "What don't you want to see?": a kind of clip in a tap or in words, this clip's tags, its creator, or only this clip. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DislikeSheet(vm: MainViewModel, d: DislikeDraft) {
    val ctx = LocalContext.current
    val picture by remember { LookModel.state(ctx) }.collectAsStateWithLifecycle()
    val words by remember { LookModel.state(ctx, LookHalf.Words) }.collectAsStateWithLifecycle()
    val close = { vm.disliking = null }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        if (d.sent) { CheckOnItsWay(vm, d, picture, words, close); return@ModalBottomSheet }
        d.wrong?.let { WrongAnswer(vm, it, close); return@ModalBottomSheet }
        val keyboard = LocalSoftwareKeyboardController.current
        // No library for this phone's processor: descriptions can't be judged here. Tags, creators and single clips can.
        val can = picture != LookModel.State.Unsupported || PictureCheck.forTests != null
        Column(Modifier.padding(bottom = 12.dp).navigationBarsPadding().imePadding()) {
            Text("What don't you want to see?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
            // (The buttons keep their place under what scrolls, at any size of the font and with the keyboard up.)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 8.dp)) {
                WrongRow(vm, d)
                if (can) {
                    CompactTouch { FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DislikeWords.MAIN.forEach { w -> Pick(DislikeWords.label(w), w in d.kinds) { d.toggle(w) } }
                    } }
                    OutlinedTextField(d.text, d::type, Modifier.fillMaxWidth().padding(top = 4.dp), label = { Text("In your own words") }, maxLines = 3,
                        supportingText = if (d.vague) ({ Text("Say a bit more") }) else null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }))
                    if (d.read.isNotEmpty()) CompactTouch { FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        d.read.forEach { w -> Taken(DislikeWords.label(w)) { d.takeOff(w) } }
                    } }
                    // What RedGifs itself calls so goes by its label, on every site: offered while the content filter still shows it.
                    val still = vm.stillShown(d.labels)
                    if (still.isNotEmpty()) CompactTouch { FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        still.forEach { l -> Pick("Filter: ${ContentPrefs.label(l)} off", l in d.labelsOff) { d.toggleLabel(l) } }
                    } }
                    d.labels.filter { it !in vm.contentPrefs }.forEach { Quiet("RedGifs' label ${ContentPrefs.label(it)} is hidden already.") }
                    val fetch = (if (picture.there()) 0 else LookHalf.Picture.bytes) + (if (words.there() || !d.ownWords) 0 else LookHalf.Words.bytes)
                    if (fetch > 0) Quiet("The picture check downloads ${megabytes(fetch)} once.")
                } else Quiet("The picture check doesn't run on this phone.")
                val tags = d.offered.filter { !vm.isHiddenTag(it) }
                if (tags.isNotEmpty()) {
                    Label("Hide tags")
                    CompactTouch { FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        tags.forEach { t -> Pick("#$t", t in d.tags) { d.toggleTag(t) } }
                    } }
                }
                Spacer(Modifier.padding(top = 6.dp))
                Creators.by(d.clip)?.let { c -> Tick("This creator", c.label, d.creator, d::byCreator) }
                Tick("Only this clip", null, d.onlyThis, d::only)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = close) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(enabled = d.any, onClick = {
                    // (Pressed twice before the sheet is gone: "Undo" would lead back to the first time.)
                    if (vm.disliking !== d || d.sent) return@Button
                    val wants = if (can) d.wants else emptyList()
                    vm.dislike(d.clip, wants, d.creator, d.onlyThis, d.tagsOn, if (can) d.labelsOff else emptyList())
                    val own = wants.any { it.concept == null }
                    if (wants.isEmpty() || picture.there() && (words.there() || !own)) close()
                    else {
                        // (A first description has it fetched already; after a failure, or for words of your own, it is asked for here.)
                        LookModel.start(ctx)
                        if (own) LookModel.start(ctx, LookHalf.Words)
                        d.sent = true
                    }
                }) { Text("Hide") }
            }
        }
    }
}

/** How far the picture check is, in the sheet's place. It closes by itself when all is there, and goes on when it is closed. */
@Composable
private fun CheckOnItsWay(vm: MainViewModel, d: DislikeDraft, picture: LookModel.State, words: LookModel.State, close: () -> Unit) {
    val ctx = LocalContext.current
    val own = remember(d) { d.ownWords }
    val states = listOfNotNull(picture, words.takeIf { own })
    val done = states.all { it.there() }
    LaunchedEffect(done) { if (done) close() }
    val failed = states.any { it is LookModel.State.Failed }
    val line = checkLine(picture, words, own, 0)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp).navigationBarsPadding()) {
        Text("Picture check", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(line, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        val whole = LookHalf.Picture.bytes + if (own) LookHalf.Words.bytes else 0
        val had = held(picture, LookHalf.Picture) + if (own) held(words, LookHalf.Words) else 0
        LinearProgressIndicator(progress = { (had.toFloat() / whole).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics { contentDescription = line })
        if (!failed) Text("Goes on when this is closed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            // The message with "Undo" lies behind this sheet.
            TextButton(onClick = { vm.undoDislike(); close() }) { Text("Undo") }
            Spacer(Modifier.width(8.dp))
            if (failed) { TextButton(onClick = { LookModel.start(ctx) }) { Text("Try again") }; Spacer(Modifier.width(8.dp)) }
            Button(onClick = close) { Text("Close") }
        }
    }
}

/** How much of a half is on the phone, for a bar that shows both as one. */
private fun held(s: LookModel.State, half: LookHalf): Long = when (s) {
    LookModel.State.Ready, LookModel.State.Checking -> half.bytes
    is LookModel.State.Fetching -> s.done
    else -> 0
}

/** How it stands with the picture check, in one line. [own]: there are descriptions in own words, which need the second file too. [kept]: what the files take on the phone. [newer]: see [LookModel.newer]. */
internal fun checkLine(picture: LookModel.State, words: LookModel.State, own: Boolean, kept: Long, newer: LookModel.State? = null): String {
    fun line(s: LookModel.State, half: LookHalf) = when (s) {
        LookModel.State.Unsupported -> "Doesn't run on this phone"
        LookModel.State.Missing -> "Not downloaded · ${megabytes(half.bytes)}"
        LookModel.State.Waiting -> "Waiting for the download"
        is LookModel.State.Fetching -> "Downloading ${s.percent}% of ${megabytes(s.whole)}"
        LookModel.State.Checking -> "Checking the file"
        LookModel.State.Ready -> "${megabytes(kept)} on this phone"
        is LookModel.State.Failed -> s.why
    }
    return when {
        picture != LookModel.State.Ready -> line(picture, LookHalf.Picture)
        own && words != LookModel.State.Ready -> "Own words: " + line(words, LookHalf.Words).replaceFirstChar(Char::lowercase)
        newer == LookModel.State.Missing -> "Faster file over Wi-Fi"
        newer != null -> "Faster file: " + line(newer, LookHalf.Picture).replaceFirstChar(Char::lowercase)
        else -> line(picture, LookHalf.Picture)
    }
}

/** What keeps pictures from being looked at, in one line; null when nothing does. [own]: there are descriptions in own words that the words half hasn't read yet. */
internal fun checkMissing(picture: LookModel.State, words: LookModel.State, own: Boolean): String? = when {
    !picture.there() -> if (picture == LookModel.State.Missing) "Picture check not downloaded" else "Picture check: " + checkLine(picture, words, false, 0).replaceFirstChar(Char::lowercase)
    own && !words.there() -> checkLine(LookModel.State.Ready, words, true, 0)
    else -> null
}

/** Whether anything does. Not asked, nor looked up on the phone, as long as there is no description to judge by. */
@Composable
internal fun isCheckMissing(own: Boolean): Boolean {
    val ctx = LocalContext.current
    val picture = remember { LookModel.state(ctx) }.collectAsStateWithLifecycle()
    val words = remember { LookModel.state(ctx, LookHalf.Words) }.collectAsStateWithLifecycle()
    return remember(own) { derivedStateOf { checkMissing(picture.value, words.value, own) != null } }.value
}

/** Above a list that shows everything because its pictures can't be looked at yet: why, and what can be done about it. */
@Composable
internal fun CheckMissing(own: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    val picture by remember { LookModel.state(ctx) }.collectAsStateWithLifecycle()
    val words by remember { LookModel.state(ctx, LookHalf.Words) }.collectAsStateWithLifecycle()
    val line = checkMissing(picture, words, own) ?: return
    val half = if (picture.there()) LookHalf.Words else LookHalf.Picture
    val verb = when (if (half == LookHalf.Words) words else picture) { LookModel.State.Missing -> "Download"; is LookModel.State.Failed -> "Try again"; else -> null }
    // (As high with the button as without: the clips below stay where they are.)
    Row(modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (verb != null) OutlinedButton(onClick = { LookModel.start(ctx, half) }) { Text(verb) }
    }
}

/** A chip that is on or off, with a tick when it is on. */
@Composable
internal fun Pick(label: String, on: Boolean, onClick: () -> Unit) = FilterChip(on, onClick, { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    leadingIcon = if (on) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null)

/** A chip that a tap takes off. */
@Composable
internal fun Taken(label: String, onOff: () -> Unit) = InputChip(selected = true, onClick = onOff, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    trailingIcon = { Icon(Icons.Default.Close, "Remove $label", Modifier.size(16.dp)) })

/** A line that says something beside the point, small. */
@Composable
internal fun Quiet(text: String, modifier: Modifier = Modifier) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(top = 8.dp))

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))

/** A line with a box to tick, the whole line being the button. */
@Composable
private fun Tick(title: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, onCheckedChange = null)
        Text(title, Modifier.padding(start = 12.dp), maxLines = 1)
        if (detail != null) Text(detail, Modifier.weight(1f).padding(start = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
