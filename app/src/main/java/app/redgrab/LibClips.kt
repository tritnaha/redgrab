package app.redgrab

import android.provider.DocumentsContract
import kotlinx.coroutines.flow.update

// Deleting, hiding, editing and copies; clips saved from online; names learned while browsing. Part of Library, kept in a file of its own.

/**
 * Deletes the saved files of [originals] (every quality and any partial download) and the
 * chosen edited [copyIds]. With [hide], the originals are also hidden from the library so
 * "Save all" won't download them again. Returns how many files were removed.
 */
fun Library.delete(originals: kotlin.collections.Collection<String>, copyIds: kotlin.collections.Collection<String>, hide: Boolean): Int {
    var removed = 0
    fun rm(name: String) {
        val uri = fileUri(name) ?: return
        if (exists(uri) && runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }.getOrDefault(false)) removed++
    }
    val origSet = originals.toSet()
    val had = _state.value.qualities
    for (id in origSet) {
        Quality.entries.forEach { q -> rm(q.fileName(id)); rm("$id${q.suffix}.part") }
    }
    val gone: List<EditCopy>
    var goneImports: List<Clip> = emptyList()
    val came: List<String>
    synchronized(lock) {
        erased = erased + origSet
        came = origSet.filter { _state.value.qualities[it].orEmpty() != had[it].orEmpty() }
        gone = copies.filter { it.id in copyIds }
        val hadExtras = !hide && extras.any { it.id in origSet }
        copies = copies - gone.toSet()
        // A copy that stays goes on being kept as its original was ([Stay]).
        val heirs = _state.value.stays.let { stays -> copies.filter { it.originalId in origSet && it.id !in stays }.mapNotNull { c -> stays[c.originalId]?.let { StayRow(c.id, it) } } }
        goneImports = imports.filter { it.id in origSet }
        if (goneImports.isNotEmpty()) imports = imports - goneImports.toSet()
        // Imported files are simply removed; "hide" only means something for RedGifs clips.
        if (hide) hidden = hidden + (origSet - goneImports.mapTo(HashSet()) { it.id })
        // Clips that leave the library altogether (imported files, and online clips deleted without hiding) take their
        // collections and edited details along, so a later clip under the same ID doesn't inherit them. (Not while an
        // edited copy of one stays: it is listed under its original's collections.)
        val leaving = (goneImports.map { it.id } + if (hadExtras) extras.filter { it.id in origSet }.map { it.id } else emptyList())
            .filter { id -> copies.none { it.originalId == id } }
        if (leaving.isNotEmpty()) { members = members - leaving.toSet(); overrides = overrides - leaving.toSet() }
        // A Discover clip that's deleted (not hidden) has no reason to stay listed.
        if (hadExtras) extras = extras.filter { it.id !in origSet }
        val goneIds = gone.map { it.id }
        // The copies in the cloud stay there, unless they are asked to go ([CloudTask.TRASH]); the library no longer names them.
        val cloudNames = (origSet + goneIds).let { all -> _state.value.cloudFiles.values.filter { it.clip in all }.map { it.name } }
        tx {
            AppDb.sliced(leaving) { store.deleteMembersOf(it); store.deleteOverrides(it) }
            store.deleteCopies(goneIds)
            // Forget download history for deleted originals so their status is accurate.
            AppDb.sliced(origSet) { store.deleteSaved(it) }
            if (hide) store.putHidden(hidden.map(::HiddenRow))
            if (hadExtras) saveExtras()
            AppDb.sliced(goneImports.map { it.id }) { store.deleteClips(it) }
            AppDb.sliced(origSet) { store.deleteUnseen(it); store.deleteOnlineChecks(it); store.deleteOnlineOnly(it); store.deleteStays(it); store.deleteCloudTasks(CloudTask.MOVE, it); for (w in AutoCollect.NEW..AutoCollect.AGAIN) store.deleteCloudTasks(w, it); store.deleteCloudTasks(CloudTask.FETCH, it) }
            AppDb.sliced(goneIds) { store.deleteStays(it) }
            AppDb.sliced(heirs) { store.putStays(it) }
            AppDb.sliced(cloudNames) { store.deleteCloudOnly(it) }
        }
        val clips = compose()
        _state.update { s ->
            s.copy(clips = clips, qualities = s.qualities - origSet, partial = s.partial - origSet, hidden = hidden, unseen = s.unseen - origSet, online = s.online - origSet, onlineOnly = s.onlineOnly - origSet,
                cloudFiles = s.cloudFiles - cloudNames.toSet(), stays = s.stays - origSet - goneIds.toSet() + heirs.associate { it.id to it.how }, moving = s.moving - origSet)
        }
    }
    // One whose download ended since its files were looked for.
    for (id in came) Quality.entries.forEach { q -> rm(q.fileName(id)) }
    gone.forEach { rm(it.file) }
    goneImports.forEach { c -> c.copyFile?.let(::rm) }
    dropThumbs(origSet + gone.map { it.id })
    clearFailures(origSet)
    synchronized(lock) {
        forgetFiles(origSet.flatMap { id -> Quality.entries.map { it.fileName(id) } } + gone.map { it.file })
        _state.update { it.copy(duplicates = findDuplicates()) }
    }
    AppLog.i("Deleted ${origSet.size} clip(s) and ${gone.size} edited copy(ies): $removed file(s)${if (hide) "; hidden from library" else ""}")
    return removed
}

/**
 * The first half of a delete that can be undone: [ids] leave the library (every list, their likes and collections with
 * them) and nothing else is touched. The files, what is known of them and where the clips belong stay as they are,
 * so [unhide] puts everything back exactly. [finishDelete] is the second half. Edited copies are set aside by their own IDs.
 */
fun Library.setAside(ids: kotlin.collections.Collection<String>) = synchronized(lock) {
    val set = ids.toSet()
    hidden = hidden + set
    store.putHidden(set.map(::HiddenRow))
    val clips = compose()
    _state.update { it.copy(clips = clips, hidden = hidden) }
}

/** The IDs of the edited copies made from any of [originalIds], set aside or not. */
fun Library.copyIdsOf(originalIds: kotlin.collections.Collection<String>): List<String> = synchronized(lock) {
    val set = originalIds.toSet()
    copies.filter { it.originalId in set }.map { it.id }
}

/**
 * The second half: the files of [ids] and of the edited copies [copyIds] are deleted, and the clips leave every collection
 * made in the app (an edited copy that is kept is listed under its original's collections: those stay with it). A clip
 * that is still in your likes or your RedGifs collections stays hidden (a sync would list it, and save it, again
 * otherwise; "Hidden clips" in Settings brings it back). One that isn't, or a file of your own, simply goes.
 * Returns the files deleted.
 */
fun Library.finishDelete(ids: kotlin.collections.Collection<String>, copyIds: kotlin.collections.Collection<String> = copyIdsOf(ids)): Int {
    val set = ids.toSet()
    val copySet = copyIds.toSet()
    val listed: Set<String>
    val copyKept: Set<String>
    synchronized(lock) {
        listed = raw.mapTo(HashSet()) { it.id }
        copyKept = copies.filter { it.id !in copySet }.mapTo(HashSet()) { it.originalId }
    }
    val stay = set.filter { it in listed }
    val go = set - stay.toSet()
    setLocalMembers(set - copyKept, emptySet(), state.value.localCollections.mapTo(HashSet()) { it.id })
    var files = 0
    if (stay.isNotEmpty()) files += delete(stay, copySet, hide = true)
    if (go.isNotEmpty() || (stay.isEmpty() && copySet.isNotEmpty())) files += delete(go, copySet, hide = false)
    // What is gone for good needs no mark to keep it out of the lists.
    val unmark = go + copySet
    synchronized(lock) {
        if (hidden.any { it in unmark }) {
            hidden = hidden - unmark
            AppDb.sliced(unmark) { store.deleteHidden(it) }
            _state.update { it.copy(hidden = hidden) }
        }
    }
    return files
}

/** The clips among [ids] that your RedGifs account lists (your likes and your collections there), hidden ones included. */
fun Library.listedClips(ids: kotlin.collections.Collection<String>): List<Clip> = synchronized(lock) {
    val set = ids.toSet()
    raw.filter { it.id in set }
}

/** Notes that clips were taken out of your likes on RedGifs, so they are out of them before the next sync confirms it. */
fun Library.noteUnliked(clipIds: kotlin.collections.Collection<String>) = synchronized(lock) {
    val ids = clipIds.toHashSet()
    var gone = 0
    raw = raw.map { c -> if (c.id in ids && c.liked) { gone++; c.copy(sources = c.sources - "Liked") } else c }
    if (gone == 0) return@synchronized
    saveLibrary()
    // The site's count went down by as many: the next quick sync compares against it.
    if (prefs.likedSiteTotal > 0) prefs.likedSiteTotal = (prefs.likedSiteTotal - gone).coerceAtLeast(0)
    val clips = compose()
    _state.update { it.copy(clips = clips, likedTotal = (it.likedTotal - gone).coerceAtLeast(0)) }
}

/** The marks of a clip that was saved from online and isn't in your likes: they stay when it leaves a collection of yours. */
internal fun savedLabels(c: Clip): Set<String> = if (c.liked) emptySet() else c.sources.filterTo(HashSet()) { it in OnlineSource.SAVED_LABELS }

/**
 * Clips among [clipIds] that are in neither your likes nor a RedGifs collection any more are no longer listed from your
 * account. As after a sync: one whose file is on the phone, or that is in a collection made in the app, is kept, marked
 * as no longer liked; the others leave the library.
 */
fun Library.forgetUnlisted(clipIds: kotlin.collections.Collection<String>) = synchronized(lock) {
    val ids = clipIds.toHashSet()
    val out = raw.filter { it.id in ids && !it.liked && it.colIds.isEmpty() }
    if (out.isEmpty()) return@synchronized
    val outIds = out.mapTo(HashSet()) { it.id }
    raw = raw.filter { it.id !in outIds }
    saveLibrary()
    val q = _state.value.qualities
    val kept = out.filter { !q[it.id].isNullOrEmpty() || (!members[it.id].isNullOrEmpty() && it.id !in hidden) || it.id in _state.value.cloudOnly }.map { it.copy(sources = savedLabels(it).ifEmpty { setOf(Clip.UNLIKED) }) }
    if (kept.isNotEmpty()) { extras = extras.filter { it.id !in outIds } + kept; saveExtras() }
    val clips = compose()
    _state.update { it.copy(clips = clips) }
}

fun Library.unhide(ids: kotlin.collections.Collection<String>) = synchronized(lock) {
    hidden = hidden - ids.toSet()
    AppDb.sliced(ids.toSet()) { store.deleteHidden(it) }
    val clips = compose()
    _state.update { it.copy(clips = clips, hidden = hidden) }
}

/** Hidden clips as RedGifs clips (for the "Hidden clips" list in Settings). */
fun Library.hiddenClips(): List<Clip> = synchronized(lock) { (raw + extras).filter { it.id in hidden } }

/** Edited copies made from any of [originalIds]. */
fun Library.copiesOf(originalIds: kotlin.collections.Collection<String>): List<Clip> {
    val set = originalIds.toSet()
    return _state.value.clips.filter { it.copyOf in set }
}

fun Library.learn(extras: FeedExtras) {
    if (extras.niches.isNotEmpty()) learnNiches(extras.niches)
    if (extras.performers.isNotEmpty()) synchronized(lock) {
        val merged = _state.value.performers + extras.performers
        _state.update { it.copy(performers = merged) }
        runCatching { savePerformers(extras.performers) }
    }
}

fun Library.learnNiches(names: Map<String, String>) = synchronized(lock) {
    if (names.all { nicheNames[it.key] == it.value }) return@synchronized
    nicheNames = nicheNames + names
    store.putNiches(names.map { NicheRow(it.key, it.value) })
}

/** RedGifs niche ID for a niche name, or null if it's one you made up yourself. */
fun Library.nicheId(name: String): String? = synchronized(lock) { nicheNames.entries.firstOrNull { it.value.equals(name, true) }?.key }

/** Fills in niche names for a clip from online browsing. */
fun Library.resolveNiches(c: Clip): Clip = synchronized(lock) {
    if (c.nicheIds.isEmpty()) c else c.copy(niches = c.nicheIds.mapNotNull { nicheNames[it] })
}

/** Adds a clip found online (not in your likes) to the library so it can be saved and kept. */
fun Library.addExtra(c: Clip) = synchronized(lock) {
    // Saving a clip you once hidden means you want it back.
    val wasHidden = c.id in hidden
    if (wasHidden) {
        hidden = hidden - c.id
        store.deleteHidden(listOf(c.id))
    }
    val known = raw.any { it.id == c.id } || extras.any { it.id == c.id }
    if (known && !wasHidden) return@synchronized
    if (!known) {
        // Keeps where it was found ("Reddit", "FikFap"); RedGifs clips are "Discover".
        extras = extras + c.copy(sources = c.sources.filterTo(LinkedHashSet()) { it in OnlineSource.SAVED_LABELS }.ifEmpty { setOf("Discover") })
        store.putClips(listOf(ClipRow.of(extras.last(), ClipRow.EXTRA, (store.clips(ClipRow.EXTRA).lastOrNull()?.pos ?: -1) + 1)))
    }
    val clips = compose()
    _state.update { it.copy(clips = clips, hidden = hidden) }
}

fun Library.setOverrides(changes: Map<String, MetaOverride?>) = synchronized(lock) {
    val m = overrides.toMutableMap()
    changes.forEach { (id, o) -> if (o == null) m.remove(id) else m[id] = o }
    overrides = m
    val removed = changes.filterValues { it == null }.keys
    val changed = changes.mapNotNull { (id, o) -> o?.let { OverrideRow.of(id, it) } }
    tx {
        AppDb.sliced(removed) { store.deleteOverrides(it) }
        if (changed.isNotEmpty()) store.putOverrides(changed)
    }
    val clips = compose()
    _state.update { it.copy(clips = clips) }
    AppLog.i("Edited info for ${changes.size} clip(s)")
}

/** Next free `<id>-edit-N.mp4` name for an original. */
fun Library.nextCopyName(originalId: String): Pair<String, String> = synchronized(lock) {
    val used = copies.filter { it.originalId == originalId }.map { it.id }.toSet()
    var n = 1
    while ("$originalId-edit-$n" in used) n++
    val id = "$originalId-edit-$n"
    id to "$id.mp4"
}

fun Library.updateCopy(id: String, f: (EditCopy) -> EditCopy) = synchronized(lock) {
    copies = copies.map { if (it.id == id) f(it) else it }
    copies.firstOrNull { it.id == id }?.let { store.putCopies(listOf(CopyRow.of(it))) }
    val clips = compose()
    _state.update { it.copy(clips = clips) }
}

fun Library.addCopy(c: EditCopy) = synchronized(lock) {
    copies = copies + c
    store.putCopies(listOf(CopyRow.of(c)))
    val clips = compose()
    _state.update { it.copy(clips = clips) }
}

fun Library.removeCopy(id: String) = synchronized(lock) {
    copies = copies.filter { it.id != id }
    val names = _state.value.cloudFiles.values.filter { it.clip == id }.map { it.name }
    tx { store.deleteCopies(listOf(id)); store.deleteCloudOnly(names); store.deleteStays(listOf(id)) }
    val clips = compose()
    _state.update { it.copy(clips = clips, cloudFiles = it.cloudFiles - names.toSet(), stays = it.stays - id, moving = it.moving - id) }
}
