package app.redgrab

import android.net.Uri
import kotlinx.coroutines.flow.update

// What is saved, the download queue, synced collections and what is new. Part of Library, kept in a file of its own.

/** Notes a file as saved, now or as of [since] (a clip that came by itself: its place among the saved ones is where you kept it). */
fun Library.markSaved(id: String, q: Quality, since: Long? = null) = synchronized(lock) {
    val at = since ?: System.currentTimeMillis()
    // (A look at the folder that is under way may have missed the file, and tells what is new by the date: see [savedNow].)
    if (since != null) folderMoves++
    tx {
        store.putSaved(listOf(SavedRow(id, q.name, at)))
        store.deleteFailures(listOf(id))
        // On the phone now: no longer online only.
        store.deleteOnlineOnly(listOf(id))
    }
    _state.update { s ->
        s.copy(qualities = s.qualities + (id to ((s.qualities[id] ?: emptySet()) + q)), failures = s.failures - id, onlineOnly = s.onlineOnly - id,
            savedAt = s.savedAt + (id to at))
    }
}

/** Whether a clip that was in the library as its download was asked for has been deleted since. */
internal fun Library.deleted(id: String): Boolean = id in erased && _state.value.clips.none { it.id == id }

/**
 * Notes a file that was just fetched for [clip] as saved, as [markSaved] does. The clip may have left the library meanwhile: one that was taken out
 * of your last list on RedGifs stays, as a saved one does, and one whose deleting can still be undone is dealt with when that is over. One that is
 * deleted doesn't come back: its file goes, and the answer is false.
 */
internal fun Library.markFetched(clip: Clip, q: Quality, since: Long? = null): Boolean {
    synchronized(lock) {
        if (!deleted(clip.id)) {
            if (clip.id !in hidden && _state.value.clips.none { it.id == clip.id }) {
                extras = extras.filter { it.id != clip.id } + clip.copy(sources = setOf(Clip.UNLIKED), colIds = emptySet())
                saveExtras()
                val clips = compose()
                _state.update { it.copy(clips = clips) }
            }
            val first = !_state.value.has(clip.id)
            markSaved(clip.id, q, since)
            if (first) (_state.value.clips.firstOrNull { it.id == clip.id } ?: clip).let(::noteToCollect)
            return true
        }
        forgetFiles(listOf(q.fileName(clip.id)))
    }
    fileUri(q.fileName(clip.id))?.takeIf(::exists)?.let { runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
    dropPartial(clip.id)
    dropThumbs(listOf(clip.id))
    return false
}

/** Since when [id] is kept online only; null when it isn't. */
internal fun Library.keptSince(id: String): Long? = store.onlineOnlyAt(id)

/** Records a failed download with a plain-language reason. */
fun Library.markFailed(id: String, reason: String, dead: Boolean = false) = synchronized(lock) {
    val now = System.currentTimeMillis()
    val old = _state.value.failures[id]
    val f = Failure(reason, old?.first ?: now, now, (old?.attempts ?: 0) + 1, dead)
    store.putFailures(listOf(FailureRow(id, f.reason, f.first, f.last, f.attempts, f.dead)))
    _state.update { it.copy(failures = it.failures + (id to f)) }
}

/** Forgets failures (e.g. before a manual retry, so the clip gets a fresh set of attempts). */
fun Library.clearFailures(ids: kotlin.collections.Collection<String>) = synchronized(lock) {
    if (ids.none { it in _state.value.failures }) return@synchronized
    AppDb.sliced(ids.toSet()) { store.deleteFailures(it) }
    _state.update { it.copy(failures = it.failures - ids.toSet()) }
}

/**
 * The rows of the download history whose file a look at the save folder didn't find in [found] (deleted or moved away
 * with another app). Rows from [since] on (when the look began) are left alone: their file may have been finished after it.
 */
internal fun Library.Companion.goneRows(rows: List<SavedRow>, found: Map<String, Set<Quality>>, since: Long): List<SavedRow> =
    rows.filter { r -> r.at < since && runCatching { Quality.valueOf(r.quality) }.getOrDefault(Quality.LEGACY) !in found[r.id.lowercase()].orEmpty() }

/**
 * What is saved, after a look at the folder. "Saved" follows the files: a clip whose file is gone counts as not saved and
 * can be fetched again. Only when the folder was really read, and never while clips are being moved between folders
 * (they are in neither place for a moment). Call with the lock held.
 */
internal fun Library.savedNow(scan: FolderScan): Map<String, Set<Quality>> {
    val since = scan.listedAt
    // Clips left for the cloud or came back while it looked: what is noted is right, what it saw may not be.
    if (scan.moves != folderMoves) {
        val away = _state.value.cloudFiles
        return mergeQ(readHistory(), scan.qualities.mapValues { (id, q) -> q.filterTo(HashSet()) { it.fileName(id) !in away } }.filterValues { it.isNotEmpty() })
    }
    if (since != null && prefs.storageJob == null) {
        val gone = Library.goneRows(store.saved(), scan.qualities, since)
        if (gone.isNotEmpty()) {
            tx { gone.forEach { store.deleteSavedFile(it.id, it.quality) } }
            AppLog.i("%,d saved file(s) are no longer in the save folder: not counted as saved".format(gone.size))
        }
    }
    return mergeQ(readHistory(), scan.qualities)
}

/** When each clip was last saved, from the download history. */
internal fun Library.readSavedAt(): Map<String, Long> {
    val out = HashMap<String, Long>()
    store.saved().forEach { r -> if (r.at > (out[r.id] ?: 0L)) out[r.id] = r.at }
    // In the cloud only: when it was saved, not when it left the phone.
    store.cloudOnly().forEach { r -> if (r.at > (out[r.clip] ?: 0L)) out[r.clip] = r.at }
    return out
}

internal fun Library.readHistory(): Map<String, Set<Quality>> {
    val out = HashMap<String, MutableSet<Quality>>()
    store.saved().forEach { r ->
        out.getOrPut(r.id) { mutableSetOf() } += runCatching { Quality.valueOf(r.quality) }.getOrDefault(Quality.LEGACY)
    }
    return out
}

internal fun Library.mergeQ(a: Map<String, Set<Quality>>, b: Map<String, Set<Quality>>): Map<String, Set<Quality>> {
    val out = HashMap<String, Set<Quality>>(a)
    b.forEach { (k, v) -> out[k] = (out[k] ?: emptySet()) + v }
    return out
}

/** Queue entries: "<id>" (preferred quality) or "<id> HD"/"<id> SD". */
fun Library.setQueue(items: List<String>) {
    tx {
        store.clearQueue()
        store.putQueue(items.filter { it.isNotBlank() }.mapIndexed { i, e -> QueueRow(i, e) })
    }
    noteQueued()
}

fun Library.readQueue(): List<String> = store.queue()

fun Library.clearQueue() { store.clearQueue(); noteQueued() }

/** Brings [Library.queued] up to date: called wherever the queue, or what follows the run that is working, changes. */
fun Library.noteQueued() {
    _queued.value = (store.queue() + prefs.downloadNext + prefs.downloadNextWifi).mapTo(HashSet(), QueueLines::id)
}

/** The download queue's lines: a clip's id (HD, else SD), or "<id> HD" / "<id> SD" for one quality. */
object QueueLines {
    fun id(line: String) = line.substringBefore(' ')

    /**
     * [lines] in their order, each clip once: a plain id is left out where the same clip is there with a quality too.
     * (A run that stops writes what is left with its quality; the same clip asked for again comes as a plain id.)
     */
    fun merge(lines: List<String>): List<String> {
        val withQuality = lines.filter { ' ' in it }.mapTo(HashSet(), ::id)
        return lines.filter { it.isNotBlank() && (' ' in it || it !in withQuality) }.distinct()
    }
}

fun Library.updateDownload(f: (DownloadProgress) -> DownloadProgress) = _download.update(f)

/** Stores a fresh copy of a clip (e.g. with new media URLs). */
fun Library.replaceClip(c: Clip) = synchronized(lock) {
    // Keep what only a full sync knows (where the clip came from, which collections hold it).
    raw = raw.map { if (it.id == c.id) c.copy(sources = it.sources, colIds = it.colIds) else it }
    extras = extras.map { if (it.id == c.id) c.copy(sources = it.sources, colIds = it.colIds) else it }
    // Keep the fresh addresses, so the next start doesn't begin with expired ones.
    val at = raw.indexOfFirst { it.id == c.id }
    if (at >= 0) store.putClips(listOf(ClipRow.of(raw[at], ClipRow.LIBRARY, at)))
    else extras.indexOfFirst { it.id == c.id }.takeIf { it >= 0 }?.let { i ->
        store.clips(ClipRow.EXTRA).firstOrNull { it.id == c.id }?.let { old -> store.putClips(listOf(ClipRow.of(extras[i], ClipRow.EXTRA, old.pos))) }
    }
    val clips = compose()
    _state.update { it.copy(clips = clips) }
}

/**
 * Fills in a clip's size, length and whether it has sound from its saved file, for clips
 * whose site didn't say (FikFap gives no size, Reddit no length for GIFs).
 */
fun Library.learnFromFile(id: String, file: Uri) {
    val c = synchronized(lock) { extras.firstOrNull { it.id == id } } ?: return
    if (c.width > 0 && c.height > 0 && c.duration > 0) return
    runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, file)
            fun num(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0L
            var w = num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            var h = num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            // A video stored sideways is shown turned: swap so the tile gets the shape you see.
            if (num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt() % 180 != 0) w = h.also { h = w }
            val sized = c.width > 0 && c.height > 0
            replaceClip(c.copy(
                width = if (sized) c.width else w, height = if (sized) c.height else h,
                duration = if (c.duration > 0) c.duration else num(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION) / 1000.0,
                hasAudio = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
            ))
        } finally { r.release() }
    }.onFailure { AppLog.w("Could not read size and length of $id: ${it.message}") }
}

fun Library.markSeen(ids: kotlin.collections.Collection<String>) = synchronized(lock) {
    val hit = ids.filter { it in _state.value.unseen }
    if (hit.isEmpty()) return@synchronized
    AppDb.sliced(hit) { store.deleteUnseen(it) }
    _state.update { it.copy(unseen = it.unseen - hit.toSet()) }
}

fun Library.markAllSeen() = synchronized(lock) {
    store.clearUnseen()
    _state.update { it.copy(unseen = emptySet()) }
}

fun Library.setWatched(key: String, on: Boolean) = synchronized(lock) {
    val w = if (on) _state.value.watched + key else _state.value.watched - key
    if (on) store.putWatched(listOf(WatchedRow(key))) else store.deleteWatched(key)
    _state.update { it.copy(watched = w) }
}

/** Clips in watched collections (or likes) that aren't on the phone yet. */
fun Library.pendingWatched(): List<String> {
    val s = _state.value
    if (s.watched.isEmpty()) return emptyList()
    return s.originals.filter { c ->
        c.id !in s.saved && c.id !in s.away && s.failures[c.id]?.gaveUp != true &&
            ((Library.WATCH_LIKES in s.watched && c.liked) || c.colIds.any { it in s.watched })
    }.map { it.id }
}
