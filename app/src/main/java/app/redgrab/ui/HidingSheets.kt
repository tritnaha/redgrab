package app.redgrab.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.Clip
import app.redgrab.Dislike
import app.redgrab.DislikeWords
import app.redgrab.Disliked
import app.redgrab.Dislikes
import app.redgrab.Evidence
import app.redgrab.Format
import app.redgrab.HiddenTags
import app.redgrab.stillShown
import app.redgrab.isHiddenTag
import app.redgrab.filterHere
import app.redgrab.Want
import app.redgrab.ContentPrefs
import app.redgrab.Known
import app.redgrab.LeftOut
import app.redgrab.LookHalf
import app.redgrab.LookModel
import app.redgrab.MainViewModel
import app.redgrab.OnlineSource
import app.redgrab.PictureCheck
import app.redgrab.Suggest
import app.redgrab.counted
import app.redgrab.deleteDislike
import app.redgrab.hideTag
import app.redgrab.openHidden
import app.redgrab.showAnyway
import app.redgrab.switchDislike
import app.redgrab.switchKind
import app.redgrab.syncHiddenTags
import app.redgrab.tagsInStep
import app.redgrab.takeDislikes
import app.redgrab.unhideTag
import app.redgrab.unlearnDislike
import app.redgrab.whenItsYou
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The two lists of what is hidden online: what was disliked, and the tags. */
enum class Hides(val title: String, internal val icon: ImageVector, internal val find: String) {
    Dislikes("Dislikes", Icons.Default.ThumbDown, "dislikes disliked hidden hide hiding kinds of clips creators black men women interracial men only pegging femdom women in charge cuckold drawn animated own words blur blurred not checked picture check model download remove file corrections wrong right missed copy for training judge clips results"),
    Tags("Hidden tags", Icons.Default.Tag, "hidden tags hide tag block blocked tags redgifs"),
}

/** The way to both lists, the same in Settings and under the content filter. With SFW mode on what is in them waits for the phone's unlock. */
@Composable
internal fun HidingRows(vm: MainViewModel) {
    val ctx = LocalContext.current
    val picture by remember { LookModel.state(ctx) }.collectAsStateWithLifecycle()
    val words by remember { LookModel.state(ctx, LookHalf.Words) }.collectAsStateWithLifecycle()
    Hides.entries.forEach { h ->
        val open = { vm.whenItsYou(h.title) { vm.hidingShown = h } }
        Find(h.find) {
            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(onClick = open),
                leadingContent = { Icon(h.icon, null) },
                headlineContent = { Text(h.title) },
                supportingContent = { Text(if (h == Hides.Tags) (if (vm.hiddenTags.isEmpty()) "None" else counted(vm.hiddenTags.size, "tag")) else vm.dislikes.line(picture, words)) },
                trailingContent = { TextButton(onClick = open) { Text("Change") } },
            )
        }
    }
}

/** What is on of each sort; or, while pictures can't be looked at for one of them, how it stands with that. */
private fun Dislikes.line(picture: LookModel.State, words: LookModel.State): String {
    if (kinds.isNotEmpty()) checkMissing(picture, words, false)?.let { return it }
    val n = list.filter { it.on }.groupingBy { it.what::class }.eachCount()
    return listOfNotNull(n[Disliked.Kind::class]?.let { counted(it, "kind") }, n[Disliked.By::class]?.let { counted(it, "creator") }, n[Disliked.One::class]?.let { counted(it, "clip") }).joinToString(", ").ifEmpty { "None" }
}

@Composable
fun HidingSheet(vm: MainViewModel, which: Hides) = when (which) { Hides.Dislikes -> DislikesSheet(vm); Hides.Tags -> HiddenTagsSheet(vm) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(title: String, onClose: () -> Unit, content: @Composable () -> Unit) =
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 12.dp).navigationBarsPadding().imePadding()) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
            content()
        }
    }

/** The kinds that are always offered and everything else disliked, each with a switch and a way to forget it, and the picture check the descriptions go by. */
@Composable
private fun DislikesSheet(vm: MainViewModel) {
    val all = vm.dislikes.list
    var asked by remember { mutableStateOf<Question?>(null) }
    val once = rememberOnce()
    // Without the library for this phone's processor no kind can be recognised: only what is there already is listed then.
    val can = remember { LookModel.state(vm.getApplication()).value != LookModel.State.Unsupported || PictureCheck.forTests != null }
    Sheet(Hides.Dislikes.title, { vm.hidingShown = null }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            DislikeWords.MAIN.forEach { w ->
                val new = Dislike(Disliked.Kind(w), 0, on = false); val had = vm.dislikes[new.key]
                if (had == null && !can) return@forEach
                val d = had ?: new
                DislikeRow(d, waits = d.key in vm.dislikesWaiting, onSwitch = { vm.switchKind(w, it) }, forget = "Forget the clips of ${d.label}", onForget = if (d.disliked.isEmpty() && d.wrong.isEmpty()) null else ({
                    if (d.every > 1) asked = Question("Forget the clips of \"${d.label}\"?", listOf(d.sorts(), if (d.every > d.clips) "%,d opened before".format(d.every - d.clips) else "").filter { it.isNotEmpty() }.joinToString(", "), "Forget") { vm.unlearnDislike(d.key) }
                    else once { vm.unlearnDislike(d.key) }
                }))
                if (d.on) Besides(vm, w)
            }
            val others = all.filter { it.what !is Disliked.One && (it.what as? Disliked.Kind)?.want !in DislikeWords.MAIN }
            if (others.isEmpty()) Quiet(if (can) "Own words and creators: dislike an online clip." else "Creators: dislike an online clip.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            others.forEach { d ->
                DislikeRow(d, waits = d.key in vm.dislikesWaiting, onSwitch = { vm.switchDislike(d.key, it) }, forget = "Delete ${d.label}") {
                    // Its clips are gone with it: that is asked about. A creator is hidden again with a tap.
                    if (d.every > 1) asked = Question("Delete \"${d.label}\"?", "What you said of ${counted(d.every, "clip")} goes too.", "Delete") { vm.deleteDislike(d.key) }
                    else once { vm.deleteDislike(d.key) }
                }
                if (d.on) (d.what as? Disliked.Kind)?.let { Besides(vm, it.want) }
            }
            // Clips hidden for themselves have no name to list them by.
            val ones = all.count { it.what is Disliked.One }
            if (ones > 0) ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                leadingContent = { Icon(Icons.Default.VisibilityOff, null) },
                headlineContent = { Text("Single clips") },
                supportingContent = { Text(counted(ones, "clip")) },
                trailingContent = { IconButton(onClick = { asked = Question("Show ${counted(ones, "clip")} again?", null, "Show") { vm.forgetSingles() } }) { Icon(Icons.Default.DeleteOutline, "Show single clips again") } },
            )
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            PictureCheckRow(own = all.any { it.on && (it.what as? Disliked.Kind)?.want?.let { w -> w.concept == null } == true }) { asked = it }
            CorrectionsRow(vm) { title, delete -> asked = Question(title, "The clips stay hidden or shown.", "Delete", delete) }
            JudgeRow(vm)
        }
    }
    asked?.let { q ->
        AlertDialog(onDismissRequest = { asked = null }, title = { Text(q.title) }, text = q.text?.let { t -> ({ Text(t) }) },
            confirmButton = { TextButton(onClick = { asked = null; q.then() }) { Text(q.verb) } },
            dismissButton = { TextButton(onClick = { asked = null }) { Text("Cancel") } })
    }
}

private class Question(val title: String, val text: String?, val verb: String, val then: () -> Unit)

/** Lets the clips that were hidden for themselves show again. */
private fun MainViewModel.forgetSingles() { library.dislikes.change { all -> Dislikes(all.list.filter { it.what !is Disliked.One }) }; takeDislikes() }

/** What finds a kind of clip besides its picture, under its switch: RedGifs' own tags for it, and its label in the content filter. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Besides(vm: MainViewModel, w: Want) {
    val tags = DislikeWords.TAGS[w.concept].orEmpty(); val label = DislikeWords.LABELS[w.concept]
    if (tags.isEmpty() && label == null) return
    CompactTouch { FlowRow(Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { t -> val on = vm.isHiddenTag(t); Pick("#$t", on) { if (on) vm.unhideTag(t) else vm.hideTag(t) } }
        // (Not offered where nothing would be left of the filter.)
        label?.let { l -> val on = l !in vm.contentPrefs; if (on || vm.stillShown(listOf(l)).isNotEmpty()) Pick("Filter: ${ContentPrefs.label(l)} off", on) { vm.filterHere(if (on) vm.contentPrefs + l else vm.contentPrefs - l) } }
    } }
}

/** So many clips it has something of: also those that are shown only because you opened them, up to 13.129. */
private val Dislike.every get() = disliked.size + wrong.size

/** What was said of its clips: "3 clips disliked, 2 wrong". */
private fun Dislike.sorts(): String = listOfNotNull("${counted(disliked.size, "clip")} disliked".takeIf { disliked.isNotEmpty() }, "%,d wrong".format(toldWrong).takeIf { toldWrong > 0 }).joinToString(", ")

/** What a description hides as long as nothing was said of a clip for it, in a few words. */
private fun covers(what: Disliked): String = when ((what as? Disliked.Kind)?.want?.concept) {
    DislikeWords.BLACK_MAN -> "Clips with a black man"
    DislikeWords.BLACK_WOMAN -> "Clips with a black woman"
    DislikeWords.INTERRACIAL -> "Black and white together"
    DislikeWords.MEN_ONLY -> "One man or more, no woman"
    DislikeWords.PEGGING -> "A man and a strap-on"
    DislikeWords.FEMDOM -> "A woman dominates a man"
    DislikeWords.CUCKOLD -> "A partner watches"
    DislikeWords.DRAWN -> "Hentai, 3D, cartoons"
    else -> "By the picture"
}

@Composable
private fun DislikeRow(d: Dislike, waits: Boolean, onSwitch: (Boolean) -> Unit, forget: String, onForget: (() -> Unit)?) = ListItem(
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    leadingContent = { Icon(if (d.what is Disliked.By) Icons.Default.AccountCircle else Icons.Default.ThumbDown, null) },
    headlineContent = { Text(d.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    supportingContent = {
        Text(when (val w = d.what) {
            is Disliked.By -> w.creator.source.label
            else -> if (waits) "Waiting for the picture check" else d.sorts().ifEmpty { covers(w) }
        })
    },
    trailingContent = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(d.on, onSwitch, modifier = Modifier.semantics { contentDescription = "Hide ${d.label}" })
            // (Nothing to forget: the switch stays in line with the others.)
            if (onForget == null) Spacer(Modifier.size(48.dp)) else IconButton(onClick = onForget) { Icon(Icons.Default.DeleteOutline, forget) }
        }
    },
)

/** The picture check's file: how it stands, how large it is, and what can be done about it. [own]: descriptions in own words need its second half too. */
@Composable
private fun PictureCheckRow(own: Boolean, ask: (Question) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val picture by remember { LookModel.state(ctx) }.collectAsStateWithLifecycle()
    val words by remember { LookModel.state(ctx, LookHalf.Words) }.collectAsStateWithLifecycle()
    val newer by remember { LookModel.newer() }.collectAsStateWithLifecycle()
    // (Measured again whenever either half changes; not at every step of a download.)
    val kept by produceState(0L, picture::class, words::class, newer == null) { value = withContext(Dispatchers.IO) { LookModel.bytes(ctx) } }
    val remove: () -> Unit = { scope.launch { LookModel.remove(ctx) } }
    val askRemove = { ask(Question("Remove the picture check?", "Dislikes by picture stop until it is downloaded again.", "Remove", remove)) }
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Default.ImageSearch, null) },
        headlineContent = { Text("Picture check") },
        supportingContent = { Text(checkLine(picture, words, own, kept, newer)) },
        trailingContent = {
            when (picture) {
                LookModel.State.Unsupported -> {}
                LookModel.State.Missing -> TextButton(onClick = { LookModel.start(ctx) }) { Text("Download") }
                is LookModel.State.Failed -> TextButton(onClick = { LookModel.start(ctx) }) { Text("Try again") }
                // (With the picture half there, what is still missing for own words comes first: "Remove file" is for when all is there.)
                LookModel.State.Ready -> if (own && words is LookModel.State.Failed) TextButton(onClick = { LookModel.start(ctx) }) { Text("Try again") }
                    else if (own && words == LookModel.State.Missing) TextButton(onClick = { LookModel.start(ctx, LookHalf.Words) }) { Text("Download") }
                    else if ((!own || words == LookModel.State.Ready) && (newer == LookModel.State.Missing || newer is LookModel.State.Failed)) {
                        @Composable fun Both() {
                            TextButton(onClick = { LookModel.renew(ctx, now = true) }) { Text(if (newer == LookModel.State.Missing) "Download" else "Try again") }
                            IconButton(onClick = askRemove) { Icon(Icons.Default.DeleteOutline, "Remove file") }
                        }
                        // In large letters one under the other: side by side they leave the line no room.
                        if (LocalDensity.current.fontScale > 1.2f) Column(horizontalAlignment = Alignment.End) { Both() } else Row(verticalAlignment = Alignment.CenterVertically) { Both() }
                    }
                    else TextButton(onClick = askRemove) { Text("Remove file") }
                else -> TextButton(onClick = remove) { Text("Stop") }
            }
        },
    )
}

/** For lists whose rows go with a tap: the next one is in its place at once, and the second tap of a double one is not for that. */
@Composable
private fun rememberOnce(): (() -> Unit) -> Unit = remember { var last = -GLANCE_MS; { act -> SystemClock.uptimeMillis().let { if (it - last >= GLANCE_MS) { last = it; act() } } } }

/** The hidden tags: add one, take one off, and whether RedGifs' "Blocked tags" are the same. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HiddenTagsSheet(vm: MainViewModel) {
    var typed by remember { mutableStateOf("") }
    // Names are compared as a whole, so the ones that exist are offered while typing.
    val known by produceState(emptyList<Known>()) { value = withContext(Dispatchers.IO) { vm.searchIndex.load(); vm.searchIndex.tags } }
    val held = remember(vm.hiddenTags) { vm.hiddenTags.mapTo(HashSet(), Evidence::key) }
    val offered = remember(typed, known, held) { if (typed.trim().length < 2) emptyList() else Suggest.rank(known, typed, 12).filter { Evidence.key(it.name) !in held }.take(6) }
    val new = HiddenTags.tidy(listOf(typed)).firstOrNull()?.takeIf { Evidence.key(it) !in held }
    val add = { new?.let { vm.hideTag(it) }; typed = "" }
    val once = rememberOnce()
    Sheet(Hides.Tags.title, { vm.hidingShown = null }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                OutlinedTextField(typed, { typed = it.take(100) }, Modifier.fillMaxWidth().padding(top = 4.dp), singleLine = true, label = { Text("Add a tag") },
                    trailingIcon = { IconButton(onClick = add, enabled = new != null) { Icon(Icons.Default.Add, "Add") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (new != null) add() }))
                if (offered.isNotEmpty()) CompactTouch { FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    offered.forEach { k -> SuggestionChip(onClick = { vm.hideTag(k.name); typed = "" }, label = { Text("#${k.name} · ${Format.count(k.count)}", maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
                } }
                if (vm.hiddenTags.isEmpty()) Quiet("None yet.", Modifier.padding(vertical = 8.dp))
                else CompactTouch { FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    vm.hiddenTags.forEach { t -> Taken("#$t") { once { vm.unhideTag(t) } } }
                } }
            }
            HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 4.dp))
            // (RedGifs is asked in the background: a look now and then while this is open.)
            val state by produceState("", vm.hiddenTags, vm.signedIn) {
                while (true) {
                    value = when {
                        !vm.signedIn -> "Needs the RedGifs sign-in"
                        vm.tagsJob?.isActive == true -> "Asking RedGifs…"
                        vm.tagsInStep() -> "Both the same · ${Format.ago(vm.library.prefs.hiddenTagsAt)}"
                        else -> "Not the same yet"
                    }
                    delay(700)
                }
            }
            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                leadingContent = { Icon(Icons.Default.Sync, null) },
                headlineContent = { Text("Same as RedGifs' blocked tags") },
                supportingContent = { Text(state) },
                trailingContent = { if (vm.signedIn) TextButton(onClick = { vm.syncHiddenTags(now = true) }) { Text("Check") } },
            )
        }
    }
}

/** What was left out of the list on screen, and why: a tap plays one, "Show" puts it back in the list. [onFilter] opens the content filter. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HiddenHereSheet(vm: MainViewModel, onFilter: () -> Unit, onClose: () -> Unit) {
    val all = vm.discover.leftOut
    // The reasons, the most frequent first; one of them can be looked at by itself.
    val reasons = remember(all) { all.groupingBy { it.why.text }.eachCount().entries.sortedByDescending { it.value } }
    var only by remember { mutableStateOf<String?>(null) }
    val shown = remember(all, only) { all.filter { only == null || it.why.text == only }.ifEmpty { all } }
    val once = rememberOnce()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 12.dp).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Hidden · %,d".format(all.size), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { onClose(); onFilter() }) { Text("Filter") }
            }
            if (reasons.size > 1) CompactTouch {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    reasons.forEach { (why, n) -> FilterChip(only == why, { only = if (only == why) null else why }, { Text("$why · %,d".format(n), maxLines = 1) }) }
                }
            }
            if (all.isEmpty()) Text("Nothing hidden.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(shown, key = { it.clip.id }) { o -> HiddenRow(o, onOpen = { onClose(); vm.openHidden(o.clip) }) { once { vm.showAnyway(o.clip) } } }
            }
        }
    }
}

@Composable
private fun HiddenRow(o: LeftOut, onOpen: () -> Unit, onShow: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Play", onClick = onOpen).padding(start = 20.dp, end = 8.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        // Not shown as it is: it is here because you didn't want to see it.
        AsyncImage(o.clip.thumb, null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(look.corner ?: 8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).blur(8.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(o.clip.name(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(o.why.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onShow) { Text("Show") }
    }

/** What to call a clip in a list: who made it, else what it says it is, else its site. */
private fun Clip.name(): String = user.ifBlank { description.lineSequence().firstOrNull { it.isNotBlank() } ?: tags.firstOrNull()?.let { "#$it" } ?: OnlineSource.of(id).label }

/** Over the blurred picture of a clip that may be of a kind you don't want, dark enough to read on a bright one: which kind. [small]: there is no room for words. */
@Composable
internal fun BoxScope.Veil(why: String, small: Boolean) {
    Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.58f)).padding(4.dp).clearAndSetSemantics { contentDescription = "Blurred: $why" },
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.VisibilityOff, null, tint = Color.White, modifier = Modifier.size(if (small) 16.dp else 20.dp))
        if (!small) Text(why, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
    }
}
