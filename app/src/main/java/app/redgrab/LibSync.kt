package app.redgrab

import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

// Reading likes and collections from RedGifs, and the save folder's contents. Part of Library, kept in a file of its own.

/** Runs several writes as one all-or-nothing step. */
internal fun Library.tx(f: () -> Unit) = db.runInTransaction(Runnable { f() })

/** Applies info edits and inserts each original's copies right after it. */
internal fun Library.compose(): List<Clip> {
    val byOrig = copies.groupBy { it.originalId }
    val out = ArrayList<Clip>(raw.size + copies.size)
    val ids = HashSet<String>()
    val rawIds = raw.mapTo(HashSet()) { it.id }
    val link = localCols.filter { it.rgId != null }.associate { it.rgId!! to it.id }
    val names = localCols.associate { it.id to it.name }
    for (c in raw + extras.filter { it.id !in rawIds } + imports) {
        val o = overrides[c.id]
        val cols = Shelf.of(members[c.id] ?: emptySet(), c.colIds, link)
        val base = if (c.nicheIds.isEmpty() && cols.isEmpty()) c else c.copy(niches = if (c.nicheIds.isEmpty()) c.niches else c.nicheIds.mapNotNull { nicheNames[it] },
            cols = cols, colNames = cols.mapNotNull { names[it] })
        // A category alone is no edit any more: categories became collections.
        val eff = if (o == null || (o.user == null && o.tags == null && o.niches == null)) base else base.copy(
            user = o.user ?: c.user, tags = o.tags ?: c.tags,
            niches = o.niches ?: base.niches, metaEdited = true)
        if (c.id !in hidden) out += eff
        ids += c.id
        byOrig[c.id]?.forEach { if (it.id !in hidden) out += copyClip(it, eff) }
    }
    // Copies whose original is no longer liked are kept too (they're your files).
    copies.filter { it.originalId !in ids && it.id !in hidden }.forEach { e ->
        val cols = members[e.originalId] ?: emptySet()
        out += copyClip(e, null).let { if (cols.isEmpty()) it else it.copy(cols = cols, colNames = cols.mapNotNull { id -> names[id] }) }
    }
    return out
}

/** Every niche name known to the app (RedGifs' plus ones you created), for the niche picker. */
fun Library.allNiches(): List<String> = synchronized(lock) {
    (nicheNames.values + overrides.values.flatMap { it.niches ?: emptyList() }).distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
}

internal fun Library.copyClip(e: EditCopy, orig: Clip?) = Clip(
    id = e.id, hd = null, sd = null, thumb = orig?.thumb, duration = e.duration,
    width = e.width.takeIf { it > 0 && e.height > 0 } ?: orig?.width ?: 0, height = e.height.takeIf { it > 0 && e.width > 0 } ?: orig?.height ?: 0, hasAudio = e.hasAudio,
    user = orig?.user ?: "", created = e.created, sources = setOf("Edited"),
    tags = orig?.tags ?: emptyList(), cols = orig?.cols ?: emptySet(), colNames = orig?.colNames ?: emptyList(), niches = orig?.niches ?: emptyList(),
    copyOf = e.originalId, copyFile = e.file, copyNote = e.note,
)

/** Re-reads likes and collections from RedGifs and re-checks the folder. */
/** Syncs with RedGifs. Quick unless [full] is asked for or due (see [SyncPlan]). */
suspend fun Library.refresh(full: Boolean = false, asked: Boolean = false): Result<Unit> = turn { BatteryUse.during(BatteryUse.Kind.Sync) {
    // A session that has run out, or is about to, is renewed out of sight first. [asked]: you started this sync yourself.
    if (Session.due(prefs)) SessionRenewer.renew(ctx, asked)
    // What the sync downloads, for the log (anything else the app fetched meanwhile is in it too).
    val bytes = Traffic.bytes(); val calls = Traffic.calls()
    val first = sync(full)
    // RedGifs turned the session down mid-way (it also does when the network changed): renew once and start over.
    (if (first.exceptionOrNull() is AuthException && SessionRenewer.renew(ctx, asked)) sync(full) else first)
        .also { AppLog.i("Sync downloaded ${Traffic.since(bytes, calls)}") }
} }

/** Runs [what] while nothing else changes the lists; what can wait makes way ([Library.syncWaits]). */
private suspend fun <T> Library.turn(what: suspend () -> T): T {
    syncWaits.incrementAndGet(); var in_ = false
    try { return refreshLock.withLock { in_ = true; syncWaits.decrementAndGet(); what() } } finally { if (!in_) syncWaits.decrementAndGet() }
}

internal suspend fun Library.sync(asked: Boolean): Result<Unit> =
    withContext(Dispatchers.IO) {
        val token = prefs.token
        val ua = prefs.userAgent
        if (token == null || ua == null) return@withContext Result.failure(IllegalStateException("Sign in first."))
        _state.update { it.copy(refreshing = true, refreshMessage = "Reading likes…") }
        try {
            val api = RedGifsApi(token, ua, redGifsClientForTests)
            val merged = LinkedHashMap<String, Clip>()
            fun add(c: Clip) {
                val old = merged[c.id]
                merged[c.id] = if (old == null) c else old.copy(sources = old.sources + c.sources, colIds = old.colIds + c.colIds)
            }
            var likedTotal = 0
            val extras = FeedExtras()
            val (before0, knownLikes, countsBefore) = synchronized(lock) { touched.clear(); Triple(raw, (raw + this@sync.extras).filter { it.liked }.mapTo(HashSet()) { it.id }, prefs.collectionCounts) }
            val cols0 = _state.value.collections.mapTo(HashSet()) { it.id }
            val started = System.currentTimeMillis()
            // Everything, or only what is new? (See SyncPlan.)
            val full = SyncPlan.needsFull(asked, prefs.lastFullSync, started, before0.size)
            // As RedGifs lists them, newest first: what stands on top tells what is new.
            var listed = emptyList<String>()
            suspend fun allLikes() = api.likedClips(extras) { p, pages, total ->
                likedTotal = total
                status("Reading likes… page $p${if (pages > 0) " of $pages" else ""}")
            }.also { l -> listed = l.map { it.id } }
            var likesReadInFull = full
            val likes = if (full) allLikes() else {
                val known = before0.filter { it.liked }.map { it.copy(sources = setOf("Liked"), colIds = emptySet()) }
                val top = api.likedClips(extras, known.mapTo(HashSet()) { it.id }) { _, _, total -> likedTotal = total; status("Checking for new likes…") }.also { l -> listed = l.map { it.id } }
                // The site's count has to agree with what was found; if not (something was unliked), read them all.
                SyncPlan.mergeLikes(known, top, likedTotal, prefs.likedSiteTotal) ?: run { likesReadInFull = true; allLikes() }
            }
            likes.forEach(::add)
            val likedSiteTotal = likedTotal
            if (likedTotal == 0) likedTotal = merged.size

            // Kept with the clip list (below), so a sync that is cut short doesn't leave counts that say "nothing changed".
            var countsToStore: Map<String, Int>? = null
            var collectionsRead = 0
            var collectionsTotal = 0
            if (prefs.includeCollections) {
                val cols = api.myCollections()
                collectionsTotal = cols.size
                val counted = ArrayList<RgCollection>()
                val countsNow = HashMap<String, Int>()
                for ((i, c) in cols.withIndex()) {
                    val members = before0.filter { c.id in it.colIds }
                    // A collection with the same number of clips as when it was last read is taken as it is.
                    val inIt = if (!full && SyncPlan.collectionUnchanged(c.count, countsBefore[c.id], members.size))
                        members.map { it.copy(sources = setOf(c.name), colIds = setOf(c.id)) }
                    else {
                        status("Reading collection ${i + 1} of ${cols.size}: ${c.name}")
                        collectionsRead++
                        api.collectionClips(c, extras)
                    }
                    countsNow[c.id] = c.count
                    inIt.forEach(::add)
                    counted += c.copy(count = inIt.size, thumb = c.thumb ?: inIt.firstOrNull()?.thumb)
                }
                countsToStore = countsNow
                // (One made here meanwhile is on RedGifs, but wasn't when its list was read.)
                synchronized(lock) {
                    val all = counted + _state.value.collections.filter { c -> c.id !in cols0 && counted.none { it.id == c.id } }
                    saveCollections(all); _state.update { it.copy(collections = all) }
                }
            }
            AppLog.i((if (full) "Full sync" else "Quick sync") + ": likes " + (if (likesReadInFull) "read in full" else "checked from the top") +
                ", $collectionsRead of $collectionsTotal collection(s) read")

            // Niche names: from the responses, then look up the rest (once; they're kept).
            val names = HashMap(nicheNames).apply { putAll(extras.niches) }
            val unknown = merged.values.flatMap { it.nicheIds }.distinct().filter { it !in names }.take(300)
            for ((i, id) in unknown.withIndex()) {
                status("Reading niche names… ${i + 1} of ${unknown.size}")
                api.nicheName(id)?.let { names[id] = it }
                kotlinx.coroutines.delay(150)
            }
            // Merge into whatever is current (online browsing may have learned more meanwhile).
            val performers = synchronized(lock) {
                names.putAll(nicheNames.filterKeys { it !in names })
                store.putNiches(names.map { NicheRow(it.key, it.value) })
                savePerformers(extras.performers)
                _state.value.performers + extras.performers
            }

            // Online-only clips that are no longer listed: one the site removed keeps what the play cache has of it.
            runCatching { rescueLeaving(merged.keys.toSet(), api.http) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            // The folder is listed in a full pass; in between, the record of what the app saved is used.
            val looked = if (full) { status("Checking folder…"); scanFolderChecked().also { prefs.lastFolderScan = System.currentTimeMillis() } } else null
            val scan = looked?.let { it.qualities to it.partial } ?: _state.value.let { it.qualities to it.partial }
            val now = System.currentTimeMillis()
            if (full) prefs.lastFullSync = now
            if (likedSiteTotal > 0) prefs.likedSiteTotal = likedSiteTotal
            var savedCount = 0
            // Swap in the new list and read the download history in one step, so clips saved
            // by a download running during this sync aren't lost.
            synchronized(lock) {
                nicheNames = names
                // What was done here while this went on: RedGifs' lists were read before that. Deleted for good:
                val known0 = before0.mapTo(HashSet()) { it.id }; raw.mapTo(HashSet()) { it.id }.let { here -> merged.keys.removeAll { it in known0 && it !in here } }
                // put into a collection of yours, or taken out of it:
                if (touched.isNotEmpty()) {
                    val name = _state.value.collections.associate { it.id to it.name }
                    for (now in raw) {
                        val c = merged[now.id] ?: continue; val cols = c.colIds - touched.keys + now.colIds.filter { it in touched }
                        if (cols == c.colIds) continue
                        val as_ = c.copy(sources = c.sources - (c.colIds - cols).mapNotNull(name::get).toSet() + cols.mapNotNull(name::get), colIds = cols)
                        if (as_.liked || cols.isNotEmpty()) merged[now.id] = as_ else merged.remove(now.id)
                    }
                }
                // and one that was only saved here until then.
                val (late, was) = raw.partition { it.id !in merged && it.id !in known0 && it.colIds.isNotEmpty() }
                val before = was.mapTo(HashSet()) { it.id }
                // (Those that were only kept here aren't new when a collection of yours lists them.)
                val had = before + this@sync.extras.map { it.id }
                val qualities = if (looked != null) savedNow(looked) else mergeQ(readHistory(), scan.first)
                // A clip that left your likes and collections (unliked, or removed from the site) stays in the library
                // while its file is on the phone or it is in a collection of yours: keeping it is what saving is for.
                // (One saved from online keeps that mark, also while it is only in a collection of yours, not in your likes.)
                val from = HashMap<String, Set<String>>(); for (c in raw + this@sync.extras) savedLabels(c).let { if (it.isNotEmpty()) from[c.id] = it }
                // (So does one saved from online that was taken out of its collection here before it was downloaded.)
                val kept = was.filter { it.id !in merged && it.id !in hidden && (!qualities[it.id].isNullOrEmpty() || !members[it.id].isNullOrEmpty() || it.id in _state.value.cloudOnly || (it.colIds.isEmpty() && savedLabels(it).isNotEmpty())) }
                    .map { it.copy(sources = from[it.id] ?: setOf(Clip.UNLIKED), colIds = emptySet()) }
                raw = merged.values.map { c -> from[c.id]?.takeIf { !c.liked }?.let { c.copy(sources = c.sources + it) } ?: c } + late
                saveLibrary()
                // (One that was changed meanwhile is read again by the next sync, whatever its number.)
                prefs.collectionCounts = countsToStore?.let { read -> read.mapValues { (id, n) -> if (id in touched) -1 else n } + prefs.collectionCounts.filterKeys { it !in read && it !in countsBefore } }.orEmpty()
                if (touched.isNotEmpty()) {
                    val cols = _state.value.collections.map { col -> if (col.id in touched) col.copy(count = raw.count { col.id in it.colIds }) else col }
                    saveCollections(cols); _state.update { it.copy(collections = cols) }
                }
                // A clip saved from online, or kept after an unlike, that is in your likes (again) is a normal library clip.
                if (kept.isNotEmpty() || this@sync.extras.any { it.id in merged }) {
                    val keptIds = kept.mapTo(HashSet()) { it.id }
                    this@sync.extras = this@sync.extras.filter { it.id !in merged && it.id !in keptIds } + kept
                    saveExtras()
                    if (kept.isNotEmpty()) AppLog.i("Sync: ${kept.size} clip(s) no longer liked or collected on RedGifs are kept, since they are saved here")
                }
                prefs.lastSynced = now
                val after = merged.keys
                savedCount = after.count { !qualities[it].isNullOrEmpty() }
                // "New" = arrived in this sync. The very first sync doesn't count: everything would be new.
                val arrived = if (before.isEmpty()) emptySet() else after - had
                val unseen = (_state.value.unseen + arrived).filterTo(HashSet()) { it in after }
                tx { store.clearUnseen(); store.putUnseen(unseen.map(::UnseenRow)) }
                val record = SyncRecord(now, raw.size, (after - had).size, (before - after).size, savedCount)
                val history = (listOf(record) + _state.value.history).take(100)
                store.putSyncs(listOf(SyncRow(record.time, record.total, record.added, record.removed, record.saved)))
                store.trimSyncs()
                val clips = compose()
                _state.update {
                    it.copy(clips = clips, qualities = qualities, savedAt = readSavedAt(), refreshing = false, refreshMessage = "",
                        lastSynced = now, likedTotal = likedTotal, history = history, performers = performers, partial = scan.second,
                        unseen = unseen)
                }
                // Kept in the cloud only: what you liked since goes there by itself ([CloudFill]). (Pictures can't be on RedGifs only; they are there to save.)
                val came = if (prefs.cloudMode && prefs.cloudAdd) prefs.likesWaiting + SyncPlan.newLikes(listed, knownLikes) else emptyList()
                // (Signed out of the cloud, they wait until it can be reached again.)
                if (prefs.keep == Keep.Cloud) _state.value.let { s ->
                    val new = came.distinct().filter { id -> merged[id]?.let { it.liked && canKeepOnline(it) } == true && id !in hidden && !s.has(id) && id !in s.dead }
                    prefs.likesWaiting = emptyList()
                    if (new.isNotEmpty()) { keepOnline(new); AppLog.i("${counted(new.size, "new like")} to save to the cloud") }
                } else prefs.likesWaiting = came.distinct()
            }
            AppLog.i("Refresh done: ${raw.size} clips in likes and collections ($likedTotal liked), $savedCount of them saved, ${raw.size - savedCount} not")
            Result.success(Unit)
        } catch (e: Exception) {
            AppLog.e("Refresh failed: ${e.message}", e.takeUnless { it is AuthException })
            _state.update { it.copy(refreshing = false, refreshMessage = "") }
            Result.failure(e)
        }
    }

internal fun Library.status(msg: String) = _state.update { it.copy(refreshMessage = msg) }

/** What a look at the save folder found. [listedAt] is when the look began; null = the folder couldn't be read, and nothing follows from that. */
class FolderScan(val qualities: Map<String, Set<Quality>>, val partial: Set<String>, val listedAt: Long?, val moves: Int = 0)

/**
 * Saved qualities found in the save folder (`<id>-hd.mp4`, `<id>-sd.mp4`, or legacy `<id>.mp4`), the IDs that have a `.part`
 * file (an interrupted download to resume), and whether the folder was really read. Edited copies are tracked separately.
 */
fun Library.scanFolderChecked(): FolderScan {
    val began = System.currentTimeMillis()
    val moves = folderMoves
    val names = listNamesChecked()
    val (q, parts) = Library.readNames(names ?: emptyList())
    return FolderScan(q, parts, began.takeIf { names != null }, moves)
}

/** The qualities and unfinished downloads that a folder's file [names] stand for. */
internal fun Library.Companion.readNames(names: List<String>): Pair<Map<String, Set<Quality>>, Set<String>> {
    val out = HashMap<String, MutableSet<Quality>>()
    val parts = HashSet<String>()
    for (listed in names) {
        if (listed.endsWith(".part")) {
            parts += listed.removeSuffix(".part").removeSuffix("-hd").removeSuffix("-sd").lowercase()
            continue
        }
        // "<name>.old" is a file in the middle of being replaced: it is there (see cleanPartials).
        val name = listed.removeSuffix(".old")
        if (!name.endsWith(".mp4", ignoreCase = true)) continue
        val base = name.dropLast(4).lowercase()
        if (Library.EDIT_RE.matches(base)) continue
        val (id, q) = when {
            base.endsWith("-hd") -> base.dropLast(3) to Quality.HD
            base.endsWith("-sd") -> base.dropLast(3) to Quality.SD
            else -> base to Quality.LEGACY
        }
        out.getOrPut(id) { mutableSetOf() } += q
    }
    return out to parts
}

/** File names in the save folder, read with one provider query (fast even with thousands of files). */
fun Library.listNames(): List<String> = listNamesChecked() ?: emptyList()

/** As [listNames], or null when the folder couldn't be read: an unreachable folder is not an empty one. */
fun Library.listNamesChecked(): List<String>? {
    val folder = prefs.folderUri ?: return null
    return runCatching {
        val parentId = if (DocumentsContract.isDocumentUri(ctx, folder)) DocumentsContract.getDocumentId(folder)
        else DocumentsContract.getTreeDocumentId(folder)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, parentId)
        val names = ArrayList<String>()
        val c = ctx.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null) ?: error("no answer")
        c.use { while (it.moveToNext()) it.getString(0)?.let(names::add) }
        names
    }.onFailure { AppLog.w("Could not list the save folder: ${it.message}") }.getOrNull()
}

/** Files in the save folder with size and date, read with one provider query. [inside]: a folder in it (its document ID) instead. */
fun Library.listEntries(inside: String? = null): List<Library.Entry> {
    val folder = prefs.folderUri ?: return emptyList()
    return runCatching {
        val parentId = inside ?: if (DocumentsContract.isDocumentUri(ctx, folder)) DocumentsContract.getDocumentId(folder)
        else DocumentsContract.getTreeDocumentId(folder)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, parentId)
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val out = ArrayList<Library.Entry>()
        ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) out += Library.Entry(c.getString(0) ?: continue, c.getString(1), c.getLong(2), c.getLong(3))
        }
        out
    }.getOrDefault(emptyList())
}

/** Partly downloaded files currently in the save folder. */
fun Library.partials(): List<Library.Entry> = listEntries().filter { it.name.endsWith(".part") || it.name.endsWith(".new") }

/**
 * Removes partial downloads that would otherwise sit there forever: ones older than
 * [maxAgeDays] days, and ones whose clip is no longer in the library (so nothing would ever
 * resume them). With [all], removes every partial. Returns the bytes freed.
 */
fun Library.cleanPartials(maxAgeDays: Int = 7, all: Boolean = false): Long = synchronized(swapLock) {
    val folder = prefs.folderUri ?: return@synchronized 0L
    val resolver = ctx.contentResolver
    val known = synchronized(lock) { (raw + extras).mapTo(HashSet()) { it.id } }
    val cutoff = System.currentTimeMillis() - maxAgeDays * 86_400_000L
    // Never touch what a download is writing, or what a queued run is about to resume.
    val busy = DownloadWorker.writing
    val queued = if (DownloadWorker.active) readQueue().mapTo(HashSet()) { it.substringBefore(' ').lowercase() } else emptySet()
    var freed = 0L
    var n = 0
    val entries = listEntries()
    val names = entries.mapTo(HashSet()) { it.name }
    // An overwrite that was interrupted mid-swap leaves "<name>.old": put the original back
    // (or drop the backup if the new file is already in place).
    for (e in entries.filter { it.name.endsWith(".old") }) {
        val uri = DocumentsContract.buildDocumentUriUsingTree(folder, e.docId)
        val target = e.name.removeSuffix(".old")
        if (target in names) runCatching { DocumentsContract.deleteDocument(resolver, uri) }
        else runCatching { DocumentsContract.renameDocument(resolver, uri, target) }
            .onSuccess { AppLog.w("Put $target back after an interrupted overwrite") }
    }
    for (e in entries.filter { it.name.endsWith(".part") || it.name.endsWith(".new") }) {
        if (e.name == busy) continue
        val id = e.name.removeSuffix(".part").removeSuffix(".new").removeSuffix("-hd").removeSuffix("-sd").lowercase()
        val stale = all || ((e.modified in 1 until cutoff) && id !in queued) || (e.name.endsWith(".part") && id !in known)
        if (!stale) continue
        val uri = DocumentsContract.buildDocumentUriUsingTree(folder, e.docId)
        if (runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)) { freed += e.size; n++ }
    }
    if (n > 0) {
        AppLog.i("Removed $n partial download(s), freed ${Format.size(freed)}")
        rescan()
    }
    freed
}

/** Looks at the save folder and takes what is saved from it. Returns whether the folder could be read. */
fun Library.rescan(): Boolean {
    val scan = scanFolderChecked()
    prefs.lastFolderScan = System.currentTimeMillis()
    synchronized(lock) { val merged = savedNow(scan); _state.update { it.copy(qualities = merged, partial = scan.partial, savedAt = readSavedAt()) } }
    return scan.listedAt != null
}

fun Library.setPartial(id: String, has: Boolean) = _state.update { it.copy(partial = if (has) it.partial + id else it.partial - id) }

/** Deletes what a download left unfinished for [id] and clears its "incomplete" mark (the clip is deleted on its site, or set aside). */
fun Library.dropPartial(id: String) {
    Quality.entries.forEach { q ->
        fileUri("$id${q.suffix}.part")?.takeIf(::exists)?.let { runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
    }
    setPartial(id, false)
}

fun Library.folder(): DocumentFile? {
    val uri: Uri = prefs.folderUri ?: return null
    // The app's own storage is always there and writable; a chosen folder may have been removed or its permission withdrawn.
    if (PrivateDocs.isPrivate(uri)) { PrivateDocs.dir(ctx); return runCatching { DocumentFile.fromTreeUri(ctx, uri) }.getOrNull() }
    return runCatching { DocumentFile.fromTreeUri(ctx, uri) }.getOrNull()?.takeIf { it.exists() && it.canWrite() }
}

/** Content URI for a file in the save folder, built without listing the folder (fast). */
fun Library.fileUri(name: String): Uri? {
    // Names stay inside the save folder (only "imported", and folders in there, are used).
    if (name.isEmpty() || name.startsWith("/") || '\\' in name || name.split('/').any { it == ".." || it == "." }) return null
    val folder = prefs.folderUri ?: return null
    return runCatching {
        val parentId = if (DocumentsContract.isDocumentUri(ctx, folder)) DocumentsContract.getDocumentId(folder)
        else DocumentsContract.getTreeDocumentId(folder)
        DocumentsContract.buildDocumentUriUsingTree(folder, "$parentId/$name")
    }.getOrNull()
}

fun Library.exists(uri: Uri): Boolean =
    runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")?.close(); true }.getOrDefault(false)

/** Best saved file for a clip: the copy's own file, else HD, SD, legacy. Null if none exists. */
/**
 * What a moving preview should play: a file on the phone if the clip is saved (the SD file
 * when there is one, because several previews decode at once), otherwise the SD stream when
 * [allowStream] is on. Second value: true = local file.
 */
fun Library.previewSource(c: Clip, allowStream: Boolean, verify: Boolean = true): Pair<Uri, Boolean>? {
    // [verify] = false trusts the library's record of what is saved instead of asking the storage provider.
    fun there(u: Uri) = !verify || exists(u)
    c.copyFile?.let { f -> return fileUri(f)?.takeIf(::there)?.let { it to true } }
    val have = _state.value.qualities[c.id] ?: emptySet()
    for (q in listOf(Quality.SD, Quality.HD, Quality.LEGACY)) {
        if (q in have) fileUri(q.fileName(c.id))?.takeIf(::there)?.let { return it to true }
    }
    if (!allowStream) return null
    return (c.sd ?: c.hd)?.let { Uri.parse(it) to false }
}

fun Library.localFile(c: Clip): Pair<Uri, Quality?>? {
    c.copyFile?.let { f -> return fileUri(f)?.takeIf(::exists)?.let { it to null } }
    val have = _state.value.qualities[c.id] ?: return null
    for (q in listOf(Quality.HD, Quality.SD, Quality.LEGACY)) {
        if (q in have) fileUri(q.fileName(c.id))?.takeIf(::exists)?.let { return it to q }
    }
    return null
}
