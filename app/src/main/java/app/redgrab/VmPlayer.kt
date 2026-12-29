package app.redgrab

import android.app.Application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The clip view, sharing, and editing a clip or its details. Part of MainViewModel, kept in a file of its own.

fun MainViewModel.editInfo(ids: kotlin.collections.Collection<String>) {
    val originals = ids.filter { id -> state.value.clips.any { it.id == id && !it.isCopy } }
    if (originals.isEmpty()) return say("Edited copies share their original's info; edit the original instead.")
    editingInfo = originals
}

fun MainViewModel.closeInfoEditor() { editingInfo = null }

/**
 * Applies info edits to the given clips. Null performer = leave as is. Tags and
 * niches: the "add" lists are added to every clip, the "remove" sets removed from every clip.
 */
fun MainViewModel.saveInfo(ids: List<String>, performer: String?, addTags: List<String>, removeTags: Set<String>,
             addNiches: List<String> = emptyList(), removeNiches: Set<String> = emptySet()) {
    val byId = state.value.clips.associateBy { it.id }
    editingInfo = null
    selection = emptySet()
    viewModelScope.launch(Dispatchers.Default) {
        fun merge(current: List<String>, add: List<String>, remove: Set<String>): List<String> {
            val gone = remove.mapTo(HashSet()) { it.lowercase() }
            return (current.filter { it.lowercase() !in gone } + add).distinctBy { it.lowercase() }
        }
        val changes = ids.associateWith { id ->
            val c = byId[id] ?: return@associateWith null
            val old = library.override(id) ?: MetaOverride()
            MetaOverride(
                user = performer?.trim() ?: old.user,
                category = old.category,
                tags = if (addTags.isEmpty() && removeTags.isEmpty()) old.tags else merge(c.tags, addTags, removeTags),
                niches = if (addNiches.isEmpty() && removeNiches.isEmpty()) old.niches else merge(c.niches, addNiches, removeNiches),
            )
        }
        withContext(Dispatchers.IO) { library.setOverrides(changes) }
        say("Updated ${ids.size} clip(s)")
    }
}

/** Drops the user's edits so the clips show RedGifs' own info again. */
fun MainViewModel.resetInfo(ids: List<String>) {
    editingInfo = null
    selection = emptySet()
    viewModelScope.launch(Dispatchers.IO) {
        library.setOverrides(ids.associateWith { null })
        say("Restored RedGifs info for ${ids.size} clip(s)")
    }
}

fun MainViewModel.openEditor(c: Clip) {
    if (c.id in state.value.cloudOnly) return say("Download it to the phone first, then edit it.", "Download") { fromCloud(listOf(c.id)) }
    if (c.id !in state.value.saved) return say("Save the clip first, then edit it.")
    player = null
    editing = c
}

fun MainViewModel.closeEditor() { editing = null; shareEditing = null }

fun MainViewModel.deleteCopy(c: Clip) {
    if (!c.isCopy) return
    viewModelScope.launch(Dispatchers.IO) {
        runCatching { library.folder()?.findFile(c.copyFile!!)?.delete() }
        library.removeCopy(c.id)
        AppLog.i("Deleted edited copy ${c.copyFile}")
        say("Edited copy deleted")
    }
    // Picked from its original's versions: back to the original. Opened as a clip of its own: the clip view closes.
    player = player?.takeIf { it.version == c.id }?.copy(version = null)
}

/** Shows another version of the clip that is open: its original or one of its edited copies. */
fun MainViewModel.showVersion(id: String) {
    val p = player ?: return
    player = p.copy(version = id.takeIf { it != p.ids[p.index] })
}

/** [batch]: one of several asked for together, so it follows the mobile-data setting as many at once do. */
internal fun MainViewModel.startDownload(ids: List<String>, batch: Boolean = false) {
    if (storageStatus != null) return say("Wait for the move or export to finish.")
    // What is in the cloud comes from there, not from its site.
    val (there, rest) = state.value.cloudOnly.let { c -> ids.partition { it.substringBefore(' ') in c } }
    if (there.isNotEmpty()) { fromCloud(there.map { it.substringBefore(' ') }); if (rest.isNotEmpty()) startDownload(rest, batch); return }
    when {
        ids.isEmpty() -> say("Nothing new to download.")
        !hasFolder || library.folder() == null -> say("Choose a save folder first (Settings → Save folder).")
        // Only RedGifs clips need the RedGifs sign-in.
        !prefs.signedIn && ids.any { OnlineSource.of(it.substringBefore(' ')) == OnlineSource.RedGifs } -> say("Sign in first.")
        // One clip you asked for is fetched on whatever connection there is; many at once follow the mobile-data setting.
        !DownloadWorker.start(getApplication(), ids, wifiOnly = (batch || ids.size > 1) && !mobileData) -> if (!batch) say("Queued behind the running download.")
        else -> {}
    }
}

fun MainViewModel.stopDownload() = DownloadWorker.stop(getApplication())

fun MainViewModel.dismissDownloadMessage() = library.updateDownload { DownloadProgress() }

fun MainViewModel.openPlayer(list: List<Clip>, index: Int) {
    if (list.isEmpty()) return
    if (sfw) return say("SFW mode is on. Turn it off (eye icon) to play clips.")
    player = PlayerSession(list.map { it.id }, index.coerceIn(0, list.lastIndex))
}

/** Plays clips from online browsing; ones already in the library use their library entry. */
fun MainViewModel.openOnlinePlayer(list: List<Clip>, index: Int) {
    if (list.isEmpty()) return
    if (sfw) return say("SFW mode is on. Turn it off (eye icon) to play clips.")
    val known = state.value.clips.mapTo(HashSet()) { it.id }
    player = PlayerSession(list.map { it.id }, index.coerceIn(0, list.lastIndex), list.filter { it.id !in known }.associateBy { it.id }, browsed = true)
}

fun MainViewModel.changeSaveMode(v: String) { prefs.saveMode = v; saveMode = v }
fun MainViewModel.changeSaveWhere(v: String) { prefs.saveWhere = v; saveWhere = v }

/** Opens "which collections" for a clip that is saved or being saved. */
fun MainViewModel.organise(clip: Clip) = collect(listOf(clip))

/**
 * Where the saving of a clip stands, for its Save button: null = not being saved, -1 = being
 * saved or waiting its turn with no known size, else 0..1.
 */
fun MainViewModel.saveProgress(id: String, dl: DownloadProgress, s: LibraryState, queued: Set<String> = emptySet()): Float? = when {
    id in savingImages -> savingFraction[id] ?: -1f
    id in s.saved -> null
    s.moving[id] == false -> -1f
    dl.running && dl.currentId == id -> if (dl.currentTotal > 0) (dl.currentBytes.toFloat() / dl.currentTotal).coerceIn(0f, 1f) else -1f
    saveWaits(id, dl, s, queued) -> null
    (id in saveRequested && !dl.paused || id in queued && dl.running) && id !in s.failures -> -1f
    else -> null
}

/**
 * A clip that was asked for and is in the queue while no run is working: it waits for Wi-Fi or a connection, or for
 * "Resume" after a stop. Its Save button says "Queued". This comes from the stored queue, so it is the same after
 * the app was left, closed or restarted. (Just asked for, with the run about to begin, is "Saving".)
 */
fun MainViewModel.saveWaits(id: String, dl: DownloadProgress, s: LibraryState, queued: Set<String>): Boolean =
    id in queued && id !in s.saved && id !in s.failures && id !in savingImages && !dl.running &&
        (id !in saveRequested || dl.waiting || dl.paused || dl.left > 0)

/** A tap on "Queued": what the clip waits for, with the way on. */
fun MainViewModel.queuedTapped(id: String) {
    val dl = library.download.value
    when {
        dl.waiting && prefs.downloadWifiOnly -> say("Waiting for Wi-Fi", "Save now") { startDownload(listOf(id)) }
        dl.waiting -> say("Waiting for a connection")
        checkWaiting -> say("RedGifs wants a quick human check", "Verify") { openCheck() }
        else -> say("Queued", "Resume") { resumeDownload() }
    }
}

/**
 * Saves an online clip. With no collections given ([to] null) it does what Settings says: just saves
 * (and offers to sort the clip afterwards), saves to where the last one went, or asks first. [ask]
 * asks whatever the setting. Then the clip is added to the library and saved (HD first). Pictures
 * and 4chan's files go straight into the save folder. [place]: where it is to be kept, when that was picked.
 */
fun MainViewModel.saveOnline(clip: Clip, q: Quality? = null, to: Set<String>? = null, ask: Boolean = false, asked: Boolean = false, place: SaveTo? = null) {
    if (to != null) return startSave(clip, q, to, place = place)
    // A RedGifs video can stay online only: asked, unless an answer was remembered. (A quality picked by hand is a save to the phone.)
    // With the cloud there are more places: holding Save offers them for every clip.
    if (!asked && q == null && (staysOnline(clip) || ask && canUseCloud && keep != Keep.Phone)) {
        val choice = MainViewModel.SaveChoice(listOf(clip), ask)
        if (SaveWhere.asks(saveWhere, ask)) { saveChoice = choice; return }
        if (staysOnline(clip) && saveWhere == SaveWhere.ONLINE) return sendSave(choice, online = true)
    }
    if (ask || saveMode == SaveMode.ASK) { collecting = MainViewModel.Collecting(listOf(clip), save = true, quality = q, place = place); return }
    val last = if (saveMode == SaveMode.LAST) SaveMode.lastTarget(prefs.lastSaveTo, state.value.shelves, canCollect(clip)) else null
    if (last != null) say("Saving to ${last.name}", "Change") { organise(clip) }
    else say((if (when (place) { null -> goesToCloud(clip.id); SaveTo.Usual -> keep == Keep.Cloud; else -> place == SaveTo.CloudOnly }) "Saving to the cloud" else "Saving").let { it + alsoTo(listOf(clip)) }, "Add to collection") { organise(clip) }
    startSave(clip, q, setOfNotNull(last?.id), place = place)
}

fun MainViewModel.toggleOnlinePick(id: String) { onlinePicked = if (id in onlinePicked) onlinePicked - id else onlinePicked + id }

/** Saves several online clips at once, without a question for each; one message offers to sort them afterwards. */
fun MainViewModel.saveOnlineMany(clips: List<Clip>, asked: Boolean = false, place: SaveTo? = null) {
    val todo = clips.filter { !state.value.has(it.id) && it.id !in saveRequested && it.id !in savingImages }
    onlinePicked = emptySet()
    if (todo.isEmpty()) return say("Already saved")
    if (!asked && todo.any(::staysOnline)) {
        val choice = MainViewModel.SaveChoice(todo)
        if (SaveWhere.asks(saveWhere, ask = false)) { saveChoice = choice; return }
        if (saveWhere == SaveWhere.ONLINE) return sendSave(choice, online = true)
    }
    if (place != null) noteSaveTo(todo, place)
    todo.forEach { startSave(it, null, emptySet(), batch = todo.size > 1) }
    // Several at once follow the mobile-data setting: without Wi-Fi they are queued, and that is said.
    val waits = todo.size > 1 && !mobileData && todo.any { !OnlineSource.keepsOwnFile(it) } && !DownloadWorker.networkOk(getApplication(), wifiOnly = true)
    say((if (waits) "Queued %,d. Waiting for Wi-Fi." else "Saving %,d").format(todo.size) + alsoTo(todo), "Add to collection") { collect(todo) }
}

/**
 * Whether [clip] could be kept online only instead of saved: a RedGifs video, signed in (it goes into a RedGifs collection). Never where
 * clips are kept in the cloud only: it would go there by itself ([CloudFill]), so there is nothing to ask, whatever was remembered.
 */
fun MainViewModel.staysOnline(clip: Clip) = keep != Keep.Cloud && canKeepOnline(clip) && canCollect(clip) && clip.id !in state.value.keptOnline

/** The answer to "phone or on RedGifs only". [remember]: it is not asked again; without it, it is asked every time (Settings shows the same). */
fun MainViewModel.answerSave(online: Boolean, remember: Boolean) {
    val c = saveChoice ?: return
    saveChoice = null
    changeSaveWhere(SaveWhere.after(online, remember))
    sendSave(c, online)
}

/** The answer where the cloud is one of the places. Only the usual one and "On RedGifs only" can be remembered; the others are for this time. */
fun MainViewModel.answerSaveTo(to: SaveTo, remember: Boolean) {
    val c = saveChoice ?: return
    if (to == SaveTo.Online) return answerSave(online = true, remember = remember)
    if (to == SaveTo.Usual && c.clips.any(::staysOnline)) changeSaveWhere(SaveWhere.after(false, remember))
    saveChoice = null
    sendSave(c, online = false, place = to)
}

/** Online only: the RedGifs videos get a collection picked; anything else among them is saved. */
private fun MainViewModel.sendSave(c: MainViewModel.SaveChoice, online: Boolean, place: SaveTo? = null) {
    if (!online) return if (c.clips.size == 1) saveOnline(c.clips.first(), ask = c.ask, asked = true, place = place) else saveOnlineMany(c.clips, asked = true, place = place)
    val (stay, rest) = c.clips.partition(::staysOnline)
    if (rest.isNotEmpty()) saveOnlineMany(rest, asked = true)
    collecting = MainViewModel.Collecting(stay, online = true)
}

/**
 * Keeps online clips online only: they join the library and the RedGifs collections [to], and no file is saved. They
 * play from the site, through the play cache.
 */
fun MainViewModel.keepOnline(clips: List<Clip>, to: Set<String>) {
    collecting = null
    if (clips.isEmpty() || to.isEmpty()) return
    saves.launch {
        // A RedGifs clip found on Reddit has no video addresses until RedGifs is asked for them.
        val ready = clips.mapNotNull { c -> if (c.hd == null && c.sd == null) resolveOnline(c, save = true) else c }
        if (ready.isEmpty()) return@launch say("Couldn't get this clip from RedGifs.")
        ready.forEach { library.addExtra(it) }
        library.keepOnline(ready.map { it.id })
        withContext(Dispatchers.Main) { applyCollections(ready, to, emptySet(), remember = false) }
    }
}

/** Where a save from Online is got under way: it outlives the screen it was asked on. */
private val saves = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

private fun MainViewModel.startSave(clip: Clip, q: Quality?, to: Set<String>, batch: Boolean = false, place: SaveTo? = null) {
    collecting = null
    if (OnlineSource.keepsOwnFile(clip)) { place?.let { noteSaveTo(listOf(clip), it) }; applyCollections(listOf(clip), to, emptySet(), quiet = true); return saveOnlineFile(clip) }
    saveRequested = saveRequested + clip.id
    // (Not the screen's own scope: a save asked for in the moment the app is left is still queued.)
    saves.launch {
        // A RedGifs clip found on Reddit has no video addresses until RedGifs is asked for them.
        val c = if (clip.hd == null && clip.sd == null) resolveOnline(clip, save = true) else clip
        if (c == null) {
            withContext(Dispatchers.Main) { saveRequested = saveRequested - clip.id }
            return@launch say("Couldn't get this clip from RedGifs.")
        }
        library.addExtra(c)
        withContext(Dispatchers.Main) {
            applyCollections(listOf(c), to, emptySet(), quiet = true)
            if (q == null) startDownload(listOf(c.id), batch) else downloadQuality(c.id, q)
            // Noted with the save under way: not for a sheet that is closed again, nor for the app to take back as it saves the clip by itself ([DownloadWorker.startOwn]).
            place?.let { noteSaveTo(listOf(c), it) }
        }
        settleSave(c.id)
    }
}

/** Saves a clip of the library from the player, with the progress on its Save button. */
fun MainViewModel.downloadShown(id: String) {
    saveRequested = saveRequested + id
    download(id)
    viewModelScope.launch { settleSave(id) }
}

/** Nothing started (no save folder, say): the button goes back to "Save". */
internal suspend fun MainViewModel.settleSave(id: String) {
    kotlinx.coroutines.delay(4_000)
    val dl = library.download.value
    if (!dl.running && !dl.waiting) withContext(Dispatchers.Main) { saveRequested = saveRequested - id }
}

/** Whether a clip can go into a RedGifs collection: only RedGifs' own clips, and only when signed in. */
fun MainViewModel.canCollect(clip: Clip) = signedIn && !clip.imported && !clip.isCopy && OnlineSource.of(clip.id) == OnlineSource.RedGifs

internal fun MainViewModel.saveOnlineFile(clip: Clip) {
    if (!hasFolder || library.folder() == null) return say("Choose a save folder first (Settings → Save folder).")
    if (clip.id in savingImages) return
    savingImages = savingImages + clip.id
    viewModelScope.launch(Dispatchers.IO) {
        val r = runCatching {
            val http = RedGifsApi.clientFor(getApplication<Application>().userAgent)
            // sex.com lists tags only on the picture's own page, and offers the real GIF behind a WebP.
            val sexCom = OnlineSource.of(clip.id) == OnlineSource.SexCom
            val tags = if (!sexCom || clip.tags.isNotEmpty()) clip.tags else
                runCatching { SexComApi(http).tags(clip.id.removePrefix(OnlineSource.SexCom.prefix)) }
                    .onFailure { AppLog.w("No tags for ${clip.id}: ${it.message}") }.getOrDefault(emptyList())
            var shown = -1
            library.addOnlineFile(clip.copy(tags = tags), http, if (sexCom) SexComApi.files(clip, prefs.sexGif) else listOfNotNull(clip.hd)) { done, total ->
                // Whole percents only, so the screen isn't redrawn for every chunk.
                // Once every byte is here the file is still checked and listed: no "100%" that then seems to hang.
                val pct = if (total > 0 && done < total) (done * 100 / total).toInt().coerceIn(0, 99) else -1
                if (pct != shown) { shown = pct; savingFraction = savingFraction + (clip.id to if (pct < 0) -1f else pct / 100f) }
            }
        }
        withContext(Dispatchers.Main) { savingImages = savingImages - clip.id; savingFraction = savingFraction - clip.id }
        r.onSuccess { say("Saved", "Add to collection") { organise(clip) } }.onFailure { e ->
            AppLog.e("Saving ${clip.id} failed: ${e.message}", e.takeUnless { it is HttpException })
            say("Couldn't save: ${DownloadWorker.reasonFor(e, OnlineSource.of(clip.id).label)}")
        }
    }
}

/**
 * Looks up a RedGifs clip that was found on Reddit (only its ID is known there) and puts the
 * full clip in place of the bare one in the player and the feed. Null if RedGifs can't be asked. Its labels and tags
 * come with it: a clip that a filter or what you hide is against after all isn't played but taken out of the list, the
 * next one opens, and the answer is null too. Not when it is wanted to [save] it.
 */
suspend fun MainViewModel.resolveOnline(c: Clip, save: Boolean = false): Clip? = withContext(Dispatchers.IO) {
    if (!prefs.signedIn) return@withContext null
    val fresh = runCatching { withRedGifs(getApplication()) { it.clip(c.id) } }
        .onFailure { AppLog.w("Could not get ${c.id} from RedGifs: ${it.message}") }.getOrNull() ?: return@withContext null
    val full = library.resolveNiches(fresh.copy(sources = c.sources, thumb = fresh.thumb ?: c.thumb,
        description = fresh.description.ifBlank { c.description }))
    withContext(Dispatchers.Main) {
        putOnline(full)
        if (save || player?.browsed != true || whyNot(full, discover.feed.source, exempt(discover.feed)) == null) return@withContext full
        AppLog.i("A clip found on Reddit is left out now that RedGifs' labels are known")
        refilter(asked = true)
        null
    }
}

/** A fresh copy of a clip from its own site, for when its media addresses have expired. */
suspend fun MainViewModel.refreshClip(c: Clip): Clip? = withContext(Dispatchers.IO) {
    runCatching {
        when (OnlineSource.of(c.id)) {
            OnlineSource.RedGifs -> withRedGifs(getApplication()) { it.clip(c.id) }
            OnlineSource.FikFap -> FikFapApi(RedGifsApi.clientFor(getApplication<Application>().userAgent)).post(c.id.removePrefix(OnlineSource.FikFap.prefix))
            else -> null
        }
    }.onFailure { e ->
        // Kept online only and gone from the site: what the play cache has of it is kept as its file.
        if (StillOnline.read(e) == StillOnline.Answer.Gone && library.goneOnline(c.id) != null) say("Removed online. Kept the cached copy.")
    }.getOrNull()?.let { it.copy(sources = c.sources) }?.also { fresh ->
        library.replaceClip(fresh)
        withContext(Dispatchers.Main) { putOnline(fresh) }
    }
}

/** Swaps in a newer copy of an online clip wherever the old one is shown. */
internal fun MainViewModel.putOnline(c: Clip) {
    player?.let { p -> if (c.id in p.online) player = p.copy(online = p.online + (c.id to c)) }
    val d = discover.whole()
    if (d.loaded.any { it.id == c.id }) discover = d.copy(loaded = d.loaded.map { if (it.id == c.id) c else it }).leaving(d.out)
}
