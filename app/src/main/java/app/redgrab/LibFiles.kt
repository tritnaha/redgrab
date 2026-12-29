package app.redgrab

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.flow.update
import java.io.File

// Thumbnails, preview copies, imported files, the file index and storage helpers. Part of Library, kept in a file of its own.

fun Library.thumbFile(id: String) = File(thumbDir, id.replace(Library.UNSAFE_NAME, "_") + ".jpg")

/** Saves a still frame of a saved video as its thumbnail. Returns true on success. */
fun Library.makeThumb(id: String, video: Uri): Boolean = runCatching {
    thumbDir.mkdirs()
    val r = android.media.MediaMetadataRetriever()
    try {
        r.setDataSource(ctx, video)
        val durMs = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        val at = (durMs * 1000 / 4).coerceAtMost(2_000_000) // a quarter in, at most 2 s
        val bmp = r.getScaledFrameAtTime(at, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 480) ?: return@runCatching false
        val tmp = File(thumbFile(id).path + ".tmp")
        tmp.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
        bmp.recycle()
        tmp.renameTo(thumbFile(id))
    } finally { r.release() }
    _state.update { it.copy(localThumbs = it.localThumbs + id) }
    true
}.getOrDefault(false)

/** Creates missing thumbnails for clips already on the phone (older saves, files added by hand). */
fun Library.backfillThumbs() {
    val s = _state.value
    val todo = s.clips.filter { it.id in s.saved && it.id !in s.localThumbs }
    if (todo.isEmpty()) return
    var made = 0
    for (c in todo) {
        val file = localFile(c)?.first ?: continue
        if (if (c.isImage) makeImageThumb(c.id, file) != null else makeThumb(c.id, file)) made++
    }
    if (made > 0) AppLog.i("Created $made offline thumbnail(s)")
}

internal fun Library.dropThumbs(ids: kotlin.collections.Collection<String>) {
    ids.forEach { thumbFile(it).delete(); previewFile(it).delete() }
    _state.update { it.copy(localThumbs = it.localThumbs - ids.toSet(), localPreviews = it.localPreviews - ids.toSet()) }
}

fun Library.previewFile(id: String) = File(previewDir, id.replace(Library.UNSAFE_NAME, "_") + ".mp4")

/** The small preview copy of a clip, if the setting is on and one has been made. */
fun Library.previewCopy(c: Clip): Uri? =
    if (prefs.previewCopies && c.id in _state.value.localPreviews) Uri.fromFile(previewFile(c.id)) else null

fun Library.notePreview(id: String) = _state.update { it.copy(localPreviews = it.localPreviews + id) }

/** Forgets a copy that wouldn't play; the clip plays from its own file again. */
fun Library.dropPreview(id: String) {
    previewFile(id).delete()
    _state.update { it.copy(localPreviews = it.localPreviews - id) }
}

/** Bytes used by the preview copies. */
fun Library.previewBytes(): Long = previewDir.listFiles()?.sumOf { it.length() } ?: 0L

fun Library.clearPreviews() {
    previewDir.listFiles()?.forEach { it.delete() }
    _state.update { it.copy(localPreviews = emptySet()) }
}

/** Still picture for a GIF/WebP/photo: first frame, scaled down. Returns the picture's size. */
fun Library.makeImageThumb(id: String, image: Uri): Pair<Int, Int>? = runCatching {
    thumbDir.mkdirs()
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(image)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 480) sample *= 2
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = ctx.contentResolver.openInputStream(image)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
        ?: return@runCatching null
    val tmp = File(thumbFile(id).path + ".tmp")
    tmp.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
    bmp.recycle()
    tmp.renameTo(thumbFile(id))
    _state.update { it.copy(localThumbs = it.localThumbs + id) }
    bounds.outWidth to bounds.outHeight
}.getOrNull()

/** The folder of imported files, or [sub] ("Holiday/Beach") in it. */
internal fun Library.importedDir(create: Boolean, sub: String = ""): DocumentFile? {
    var dir = folder() ?: return null
    for (name in listOf(Library.IMPORT_DIR) + sub.split('/').filter { it.isNotEmpty() })
        dir = dir.findFile(name)?.takeIf { it.isDirectory } ?: (if (create) dir.createDirectory(name) else null) ?: return null
    return dir
}

/** The clips and pictures in the folder of imported files and the folders in it, each with its path below the save folder. */
internal fun Library.importedFiles(strict: Boolean = false): List<Pair<Library.Doc, String>> {
    val tree = prefs.folderUri ?: return emptyList()
    val root = folder() ?: return emptyList()
    val top = children(tree, DocumentsContract.getDocumentId(root.uri), strict).firstOrNull { it.isDir && it.name == Library.IMPORT_DIR } ?: return emptyList()
    val out = ArrayList<Pair<Library.Doc, String>>()
    val todo = ArrayDeque(listOf(top to "${Library.IMPORT_DIR}/"))
    while (todo.isNotEmpty()) {
        val (dir, path) = todo.removeFirst()
        for (d in children(tree, DocumentsContract.getDocumentId(dir.uri), strict)) {
            if (d.isDir) { if (path.count { it == '/' } <= ImportFolders.DEPTH) todo += d to "$path${d.name}/" }
            else if (Backup.target(Backup.FILES + path + d.name) != null) out += d to path + d.name
        }
    }
    return out
}

internal fun Library.children(tree: Uri, parentDocId: String, strict: Boolean = false): List<Library.Doc> {
    val out = ArrayList<Library.Doc>()
    val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE)
    val cursor = ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocId), cols, null, null, null)
    // No answer is not "empty": a move or export must not take a folder it couldn't read for one with nothing in it.
    if (cursor == null && strict) throw java.io.IOException("The folder couldn't be read")
    cursor?.use { c ->
        while (c.moveToNext()) {
            val name = c.getString(1) ?: continue
            // A name is one path element; anything else is not taken along.
            if (strict && (name.isEmpty() || name == "." || name == ".." || '/' in name || '\\' in name || '\u0000' in name)) continue
            out += Library.Doc(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), name, c.getLong(2),
                c.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR, if (c.isNull(4)) -1 else c.getLong(4))
        }
    }
    return out
}

/**
 * The document a folder address stands for. A folder made with "New subfolder" is addressed as a
 * document inside the folder that was picked; taking the picked folder for it would reach far too much.
 */
internal fun folderDocId(uri: Uri): String = uri.pathSegments.let { p ->
    if (p.size >= 4 && p[0] == "tree" && p[2] == "document") p[3] else DocumentsContract.getTreeDocumentId(uri)
}

/**
 * Moves every GIF, WebP and video in [source] (a folder you picked, subfolders included) into
 * a folder of the same name in the save folder's "imported" (its subfolders in there too), then
 * lists them in the library, in a collection for each folder. Returns how many
 * files were moved and how many couldn't be. Safe to run again: it carries on with what's left.
 */
fun Library.importFolder(source: Uri, progress: (String) -> Unit): Pair<Int, Int> {
    val dest = importedDir(create = true) ?: error("Choose a save folder first")
    val resolver = ctx.contentResolver
    val wanted = setOf("gif", "webp") + Clip.VIDEO_EXT
    // Collect the files first (so the count is known), folder by folder.
    class Found(val doc: Library.Doc, val parent: Uri, val folder: String)
    val found = ArrayList<Found>()
    val top = DocumentFile.fromTreeUri(ctx, source)?.name.orEmpty().ifBlank { "Folder" }
    val todo = ArrayDeque(listOf(DocumentsContract.buildDocumentUriUsingTree(source, DocumentsContract.getTreeDocumentId(source)) to listOf(top)))
    val destId = DocumentsContract.getDocumentId(dest.uri)
    // The save folder is not something to import: its files are the library's clips already.
    val saveId = prefs.folderUri?.takeIf { it.authority == source.authority }?.let { runCatching { folderDocId(it) }.getOrNull() }
    if (saveId != null && DocumentsContract.getTreeDocumentId(source) == saveId) error("That is the save folder itself")
    while (todo.isNotEmpty() && found.size < 50_000) {
        val (dir, names) = todo.removeFirst()
        if (DocumentsContract.getDocumentId(dir).let { it == destId || it == saveId }) continue // never import from our own folder
        for (d in children(source, DocumentsContract.getDocumentId(dir))) {
            if (d.isDir) todo += d.uri to names + d.name
            else if (d.name.substringAfterLast('.', "").lowercase() in wanted) found += Found(d, dir, ImportFolders.place(names))
        }
    }
    var moved = 0
    var failed = 0
    val dirs = HashMap<String, DocumentFile>()
    for ((i, f) in found.withIndex()) {
        val doc = f.doc
        if (i % 10 == 0) progress("Moving files: %,d of %,d".format(i, found.size))
        val ok = runCatching {
            val into = dirs.getOrPut(f.folder) { importedDir(create = true, f.folder) ?: error("The folder could not be created") }
            // Same storage: a quick move. Otherwise copy, then remove the original.
            runCatching { DocumentsContract.moveDocument(resolver, doc.uri, f.parent, into.uri) }.getOrNull() != null || run {
                val mime = if (doc.name.endsWith(".gif", true)) "image/gif" else "application/octet-stream"
                val copy = into.createFile(mime, doc.name) ?: error("Could not create ${doc.name}")
                // A copy that was cut short is not left behind: it would be listed as a clip.
                try { resolver.openInputStream(doc.uri)!!.use { input -> resolver.openOutputStream(copy.uri, "wt")!!.use { input.copyTo(it) } } }
                catch (e: Exception) { runCatching { copy.delete() }; throw e }
                DocumentsContract.deleteDocument(resolver, doc.uri)
                true
            }
        }.onFailure { AppLog.w("Could not import ${AppLog.name(doc.name)}: ${it.message}") }.getOrDefault(false)
        if (ok) moved++ else failed++
    }
    AppLog.i("Import: moved $moved file(s) into ${Library.IMPORT_DIR}" + if (failed > 0) ", $failed failed" else "")
    adoptImported(progress)
    return moved to failed
}

/**
 * Lists every file in the "imported" subfolder that the library doesn't know yet (after an
 * import, or files you put there yourself). Those in a folder of their own in there go into a
 * collection with its name. Returns how many were added.
 */
fun Library.adoptImported(progress: (String) -> Unit = {}): Int = synchronized(importLock) { settleFiles(); adoptNewFiles(progress) }

internal fun Library.adoptNewFiles(progress: (String) -> Unit): Int {
    val known = synchronized(lock) { imports.mapNotNullTo(HashSet()) { it.copyFile } }
    val fresh = importedFiles().filter { (_, path) -> path !in known }.sortedBy { (_, path) -> path.lowercase() }
    if (fresh.isEmpty()) return 0
    val taken = synchronized(lock) { (raw + extras + imports).mapTo(HashSet()) { it.id } }
    var added = 0
    for (batch in fresh.chunked(40)) {
        progress("Adding to the library: %,d of %,d".format(added, fresh.size))
        val clips = batch.map { (d, file) ->
            val stem = d.name.substringBeforeLast('.').lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "file" }
            var id = "imp-$stem"
            var n = 2
            while (!taken.add(id)) id = "imp-$stem-${n++}"
            val isImage = d.name.substringAfterLast('.', "").lowercase() in Clip.IMAGE_EXT
            var w = 0; var h = 0; var dur = 0.0; var audio = false
            if (isImage) makeImageThumb(id, d.uri)?.let { w = it.first; h = it.second }
            else runCatching {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(ctx, d.uri)
                    w = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    h = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    dur = (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) / 1000.0
                    audio = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                } finally { r.release() }
                makeThumb(id, d.uri)
            }
            Clip(id = id, hd = null, sd = null, thumb = null, duration = dur, width = w, height = h, hasAudio = audio,
                user = "", created = d.modified / 1000, sources = setOf("Imported"), copyFile = file)
        }
        synchronized(lock) {
            val start = imports.size
            imports = imports + clips
            store.putClips(clips.mapIndexed { i, c -> ClipRow.of(c, ClipRow.IMPORTED, start + i) })
            val all = compose()
            _state.update { it.copy(clips = all) }
        }
        clips.groupBy { ImportFolders.of(it.copyFile!!) }.forEach { (folder, of) ->
            if (folder != null) setLocalMembers(of.map { it.id }, add = setOf(localCollection(ImportFolders.collection(folder)).id), remove = emptySet())
        }
        added += clips.size
    }
    AppLog.i("Added $added imported file(s) to the library")
    return added
}

/**
 * Saves a file found online that keeps its own type (a sex.com GIF, a 4chan WebM) into the
 * "imported" subfolder as `<id>.<type>` and lists it in the library with its title and
 * tags. [urls] are tried in order; the first that turns out to be a real picture or video
 * is kept.
 */
fun Library.addOnlineFile(c: Clip, http: okhttp3.OkHttpClient, urls: List<String>, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
    if (prefs.storageJob != null) throw java.io.IOException("Clips are being moved. Try again when that is done.")
    require(Clip.validId(c.id)) { "Bad clip ID" }
    if (synchronized(lock) { imports.any { it.id == c.id } }) return
    val dir = importedDir(create = true) ?: error("Choose a save folder first")
    val resolver = ctx.contentResolver
    var failure: Exception? = null
    for (url in urls) {
        val ext = url.substringBefore('?').substringAfterLast('.', "").lowercase().takeIf { it in Clip.IMAGE_EXT || it in Clip.VIDEO_EXT } ?: continue
        val name = "${c.id}.$ext"
        dir.findFile("$name.part")?.delete()
        val part = dir.createFile("application/octet-stream", "$name.part") ?: error("Could not create file in folder")
        try {
            RedGifsApi.download(http, url).use { r ->
                if (r.header("Content-Length") == "0" || r.body?.contentType()?.type == "text") throw java.io.IOException("Not a media file")
                val total = r.body!!.contentLength()
                resolver.openOutputStream(part.uri, "wt")!!.use { out ->
                    val input = r.body!!.byteStream()
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        // A picture or small file: one that goes on and on is not written out to the end.
                        if (done > 1L shl 30) throw java.io.IOException("The file is larger than 1 GB")
                        onProgress(done, total)
                    }
                }
            }
            // Reading its size doubles as the check that the file is what it says; also makes the offline thumbnail.
            var duration = 0.0
            var audio = false
            val size = if (ext in Clip.IMAGE_EXT) makeImageThumb(c.id, part.uri) ?: throw java.io.IOException("Not a picture")
            else {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(ctx, part.uri)
                    fun num(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0L
                    duration = num(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION) / 1000.0
                    audio = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                    if (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes" || duration <= 0) throw java.io.IOException("Not a playable video")
                    var w = num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
                    var h = num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
                    if (num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt() % 180 != 0) w = h.also { h = w }
                    w to h
                } catch (e: RuntimeException) {
                    throw java.io.IOException("Not a playable video")
                } finally { r.release() }.also { makeThumb(c.id, part.uri) }
            }
            synchronized(importLock) {
                val done = DocumentsContract.renameDocument(resolver, part.uri, name) ?: error("Could not rename the finished file")
                val finalName = DocumentFile.fromSingleUri(ctx, done)?.name ?: name
                val clip = c.copy(sd = null, width = size.first, height = size.second, hasAudio = audio, duration = duration,
                    created = c.created.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000),
                    sources = c.sources.ifEmpty { setOf(OnlineSource.of(c.id).label) }, copyFile = "${Library.IMPORT_DIR}/$finalName")
                synchronized(lock) {
                    imports = imports + clip
                    store.putClips(listOf(ClipRow.of(clip, ClipRow.IMPORTED, (store.clips(ClipRow.IMPORTED).lastOrNull()?.pos ?: -1) + 1)))
                    val all = compose()
                    _state.update { it.copy(clips = all) }
                }
            }
            AppLog.i("Saved ${c.id} as ${Library.IMPORT_DIR}/${AppLog.name(name)} (${c.tags.size} tag(s))")
            return
        } catch (e: Exception) {
            failure = e
            runCatching { part.delete() }
            dropThumbs(listOf(c.id))
            AppLog.w("Could not save ${c.id} as .$ext: ${e.message}")
        }
    }
    throw failure ?: java.io.IOException("No file address")
}

/**
 * Puts [out] in the place of [clip]'s saved file. The new version is written next to the old one first and then swapped
 * in, so a failure midway never leaves a half-written original. Returns the file's name in the save folder.
 * Reads and writes storage: not for the main thread.
 */
fun Library.replaceFile(clip: Clip, out: File): String {
    val folder = folder() ?: error("Save folder not available")
    if (prefs.storageJob != null) error("Clips are being moved. Try again when that is done.")
    val found = localFile(clip) ?: error("Original file not found")
    val targetName = clip.copyFile ?: found.second?.fileName(clip.id) ?: error("Original file not found")
    // The file may sit in a sub-folder ("imported/x.mp4"): the new version is made and renamed there, by its own name.
    val leaf = targetName.substringAfterLast('/')
    val dir = targetName.substringBeforeLast('/', "").let { sub -> if (sub.isEmpty()) folder else sub.split('/').fold(folder) { d, n -> d.findFile(n)?.takeIf { it.isDirectory } ?: error("Original file not found") } }
    dir.findFile("$leaf.new")?.delete()
    val tmp = dir.createFile("application/octet-stream", "$leaf.new") ?: error("Could not create a temporary file")
    try {
        ctx.contentResolver.openOutputStream(tmp.uri, "wt")!!.use { o -> out.inputStream().use { it.copyTo(o) } }
    } catch (e: Exception) {
        tmp.delete(); throw e
    }
    // Swap: set the original aside, move the new file in, and only then drop the original.
    val resolver = ctx.contentResolver
    synchronized(swapLock) {
        val aside = runCatching { DocumentsContract.renameDocument(resolver, found.first, "$leaf.old") }.getOrNull()
        if (aside == null) { tmp.delete(); error("Couldn't set the original aside, so nothing was changed") }
        val placed = runCatching { DocumentsContract.renameDocument(resolver, tmp.uri, leaf) }.getOrNull()
        if (placed == null) {
            runCatching { DocumentsContract.renameDocument(resolver, aside, leaf) }
            tmp.delete()
            error("Couldn't put the new file in place; the original is unchanged")
        }
        runCatching { DocumentsContract.deleteDocument(resolver, aside) }
    }
    // The file changed: new checksum.
    runCatching {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        out.inputStream().use { i -> val buf = ByteArray(64 * 1024); while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        recordFile(targetName, out.length(), md.digest().joinToString("") { "%02x".format(it) })
    }
    return targetName
}

/** The files that were made smaller, by their name in the save folder. */
fun Library.smallerRows(): Map<String, SmallerRow> = store.smaller().associateBy { it.name }

fun Library.noteSmaller(row: SmallerRow) = store.putSmaller(listOf(row))

/**
 * Records a finished file. If another saved file has exactly the same content (same SHA-256),
 * it's noted as a duplicate; clips are normally told apart by their RedGifs ID, so this only
 * happens when the very same video exists under two IDs.
 */
fun Library.recordFile(name: String, size: Long, sha: String) = synchronized(lock) {
    fileIndex = fileIndex + (name to (size to sha))
    store.putFiles(listOf(FileRow(name, size, sha)))
    val dups = findDuplicates()
    dups[name]?.let { AppLog.w("${AppLog.name(name)} has exactly the same content as ${AppLog.name(it)}") }
    _state.update { it.copy(duplicates = dups) }
}

internal fun Library.forgetFiles(names: kotlin.collections.Collection<String>) {
    if (names.none { it in fileIndex }) return
    fileIndex = fileIndex - names.toSet()
    AppDb.sliced(names.toSet()) { store.deleteFiles(it) }
}

internal fun Library.findDuplicates(): Map<String, String> {
    val first = HashMap<String, String>()
    val out = HashMap<String, String>()
    fileIndex.entries.sortedBy { it.key }.forEach { (name, v) ->
        val seen = first.putIfAbsent(v.second, name)
        if (seen != null) out[name] = seen
    }
    return out
}

/** Replaces the stored likes/collections list with [raw] (one transaction). */
internal fun Library.saveLibrary() = tx {
    store.clearClips(ClipRow.LIBRARY)
    store.putClips(raw.mapIndexed { i, c -> ClipRow.of(c, ClipRow.LIBRARY, i) })
}

internal fun Library.saveExtras() = tx {
    val inLibrary = raw.mapTo(HashSet()) { it.id }
    store.clearClips(ClipRow.EXTRA)
    store.putClips(extras.filter { it.id !in inLibrary }.mapIndexed { i, c -> ClipRow.of(c, ClipRow.EXTRA, i) })
}

/** A collection created from the app: listed straight away, without waiting for a sync. */
fun Library.addCollection(c: RgCollection) = synchronized(lock) {
    val list = _state.value.collections
    if (list.any { it.id == c.id }) return@synchronized
    saveCollections(list + c)
    if (c.count == 0) prefs.collectionCounts = prefs.collectionCounts + (c.id to 0)
    _state.update { it.copy(collections = list + c) }
}

/**
 * Notes that a clip was added to one of your RedGifs collections, so it shows there before the
 * next sync confirms it.
 */
fun Library.noteInCollection(clipIds: kotlin.collections.Collection<String>, col: RgCollection) = synchronized(lock) {
    if (clipIds.isEmpty()) return@synchronized
    val ids = clipIds.toHashSet()
    var added = 0
    fun mark(c: Clip) = if (c.id in ids && col.id !in c.colIds) { added++; c.copy(sources = c.sources - Clip.UNLIKED + col.name, colIds = c.colIds + col.id) } else c
    // One that was only saved here is one of your RedGifs clips from now on, as the next sync will have it.
    // (Unless your collections aren't read: then it wouldn't find it.)
    val (moved, stay) = extras.partition { it.id in ids && canKeepOnline(it) && prefs.includeCollections }
    raw = raw.map(::mark) + moved.map(::mark); val listed = added; val left = stay.map(::mark)
    if (added > 0 || moved.isNotEmpty()) saveLibrary()
    if (moved.isNotEmpty() || stay.any { it.id in ids }) { extras = left; saveExtras() }
    if (added > 0) touched[col.id] = Unit
    // (Counted as RedGifs will count, or the next sync would read the whole collection again. It has to where a clip isn't in RedGifs' own list yet.)
    prefs.collectionCounts.let { counts -> counts[col.id]?.let { if (it >= 0) prefs.collectionCounts = counts + (col.id to it + listed) } }
    val cols = _state.value.collections.map { if (it.id == col.id) it.copy(count = it.count + added) else it }
    saveCollections(cols)
    val clips = compose()
    _state.update { it.copy(clips = clips, collections = cols) }
}

internal fun Library.saveCollections(list: List<RgCollection>) = tx {
    store.clearCollections()
    store.putCollections(list.mapIndexed { i, c -> CollectionRow(c.id, i, c.name, c.count, c.thumb) })
}

internal fun Library.savePerformers(m: Map<String, Performer>) {
    if (m.isNotEmpty()) store.putPerformers(m.values.map(PerformerRow::of))
}

/** What is in a folder, sub-folders included: (document, path below the folder). Fails rather than skip a folder it can't read. */
internal fun Library.walk(tree: Uri, skipDocId: String? = null): List<Pair<Library.Doc, String>> {
    val out = ArrayList<Pair<Library.Doc, String>>()
    val todo = ArrayDeque(listOf(folderDocId(tree) to ""))
    while (todo.isNotEmpty()) {
        val (id, path) = todo.removeFirst()
        for (d in children(tree, id, strict = true)) {
            val docId = DocumentsContract.getDocumentId(d.uri)
            if (docId == skipDocId) continue // an export folder inside the folder being walked
            if (d.isDir) todo += docId to "$path${d.name}/" else out += d to path + d.name
        }
    }
    return out
}

private fun sha256(input: java.io.InputStream, also: java.io.OutputStream? = null): String {
    val md = java.security.MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(256 * 1024)
    while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n); also?.write(buf, 0, n) }
    return md.digest().joinToString("") { "%02x".format(it) }
}

/**
 * Moves everything in the save folder into the app's own storage, in one go. Each file is copied
 * and written through to storage, the copy is read back and compared with the original byte for
 * byte (by checksum), and only then is the original deleted. A file that is already inside with
 * the same content is not copied again, so an interrupted move carries on when started again; one
 * with the same name and other content is left where it is and counted as not moved.
 * Returns (moved, failed).
 */
suspend fun Library.moveIntoApp(onProgress: (String) -> Unit): Pair<Int, Int> {
    val from = prefs.folderUri ?: return 0 to 0
    if (PrivateDocs.isPrivate(from)) return 0 to 0 // already inside
    return moveTreeIntoApp(from, onProgress = onProgress)
}

/**
 * Where a file of a folder that is brought in goes (path below the save folder), wherever in that
 * folder it is: an export's Site/Collection folders hold the same files as a save folder does.
 * A file of a clip the library knows goes back under that clip; any other picture or video goes to
 * "imported" (in the folder it had there), where it is listed as a clip of its own. null = not a clip file: it is left where it is.
 */
object BringIn {
    fun place(path: String, knownIds: Set<String>, knownCopies: Set<String>): String? {
        val name = path.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in Clip.IMAGE_EXT + Clip.VIDEO_EXT) return null
        val base = name.substringBeforeLast('.')
        val id = if (ext != "mp4") null else when {
            base.endsWith("-hd") || base.endsWith("-sd") -> base.dropLast(3)
            else -> base
        }
        if (name in knownCopies || (id != null && id in knownIds)) return name
        return path.takeIf { ImportFolders.of(it) != null && Backup.target(Backup.FILES + it) != null } ?: "${Library.IMPORT_DIR}/$name"
    }
}

/**
 * The move itself, from the folder [from]. [foreign]: not the save folder but one that is brought in,
 * so each file goes where the library looks for it (see [BringIn]); [onSkipped] gets how many files were left there.
 */
internal suspend fun Library.moveTreeIntoApp(from: Uri, foreign: Boolean = false, onSkipped: (Int) -> Unit = {}, onProgress: (String) -> Unit): Pair<Int, Int> = withContext(Dispatchers.IO) {
    val resolver = ctx.contentResolver
    val dest = PrivateDocs.dir(ctx)
    val root = dest.canonicalPath + java.io.File.separator
    // Half-written copies of an earlier, interrupted run.
    dest.walkTopDown().filter { it.isFile && it.name.endsWith(".moving") }.toList().forEach { it.delete() }
    val (knownIds, knownCopies) = synchronized(lock) { (raw + extras).mapTo(HashSet()) { it.id } to copies.mapTo(HashSet()) { it.file } }
    val all = walk(from).filter { (d, _) -> d.name != ".nomedia" }
    val files = if (!foreign) all else all.mapNotNull { (doc, path) -> BringIn.place(path, knownIds, knownCopies)?.let { doc to it } }
    if (foreign) onSkipped(all.size - files.size)
    var moved = 0; var failed = 0
    files.forEachIndexed { i, (doc, path) ->
        onProgress("%,d of %,d".format(i + 1, files.size))
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        var tmp: java.io.File? = null
        try {
            val target = java.io.File(dest, path)
            // Checked before anything is created: nothing is ever made outside the private folder.
            if (!target.canonicalPath.startsWith(root)) error("the name leads outside the folder")
            target.parentFile?.mkdirs()
            if (target.exists()) {
                // Already inside (an earlier run)? Only if it is the same content; otherwise both are kept.
                val same = resolver.openInputStream(doc.uri)!!.use { sha256(it) } == target.inputStream().use { sha256(it) }
                if (!same) error("another file with this name is already inside; left in the folder")
            } else {
                val part = java.io.File(target.path + ".moving").also { tmp = it }
                val sum = resolver.openInputStream(doc.uri)!!.use { input ->
                    java.io.FileOutputStream(part).use { out -> sha256(input, out).also { out.flush(); out.fd.sync() } }
                }
                if (part.inputStream().use { sha256(it) } != sum) error("the copy doesn't match the original")
                if (!part.renameTo(target)) error("could not put the copy in place")
                tmp = null
                if (doc.modified > 0) target.setLastModified(doc.modified)
            }
            // The original goes only once a verified copy is in place.
            DocumentsContract.deleteDocument(resolver, doc.uri)
            moved++
        } catch (e: kotlinx.coroutines.CancellationException) {
            tmp?.delete(); throw e
        } catch (e: Exception) {
            tmp?.delete(); failed++
            AppLog.w("Not moved into the app: ${doc.name}: ${e.message}")
        }
    }
    AppLog.i("Moved into the app: $moved file(s), $failed failed")
    moved to failed
}

/** After a complete move: true when a fresh look at [from] finds no file left. Then its Gallery marker and empty sub-folders are removed. */
internal suspend fun Library.tidyMovedFolder(from: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        if (walk(from).any { (d, _) -> d.name != ".nomedia" }) return@runCatching false
        val resolver = ctx.contentResolver
        // A sub-folder goes only when listing it worked and showed nothing but the marker and folders that went.
        fun drop(d: Library.Doc): Boolean {
            val left = children(from, DocumentsContract.getDocumentId(d.uri), strict = true).filter { it.name != ".nomedia" }
            return left.all { it.isDir && drop(it) } && runCatching { DocumentsContract.deleteDocument(resolver, d.uri) }.getOrDefault(false)
        }
        for (d in children(from, folderDocId(from), strict = true)) {
            if (d.isDir) drop(d)
            else if (!d.isDir && d.name == ".nomedia") runCatching { DocumentsContract.deleteDocument(resolver, d.uri) }
        }
        true
    }.getOrDefault(false)
}

/** Where an export puts a file: under its site, in a folder for each collection it is in. */
object ExportPlan {
    private val BAD = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")

    /** A collection's name as a folder name. */
    fun folder(name: String): String = name.replace(" / ", " - ").replace(BAD, "_").trim().trim('.').take(60).trim().ifEmpty { "Collection" }

    /**
     * The folders (below the export folder) a file goes into: "Site/Collection" for every collection
     * in [cols] (that its clip is in), "Site/Unsorted" when it is in none. [clip] null = a file no clip accounts for: "Other".
     */
    fun folders(clip: Clip?, shelfNames: Map<String, String>, cols: Set<String> = clip?.cols.orEmpty()): List<String> {
        if (clip == null) return listOf("Other")
        val site = when {
            "Imported" in clip.sources || clip.id.startsWith("imp-") -> "Imported"
            else -> OnlineSource.of(clip.copyOf ?: clip.id).label
        }
        val names = cols.mapNotNull { shelfNames[it] }.map(::folder).distinct().sorted()
        return (names.ifEmpty { listOf("Unsorted") }).map { "${folder(site)}/$it" }
    }

    /** Each saved file of the library → its clip (file path relative to the save folder). */
    fun fileOwners(s: LibraryState): Map<String, Clip> {
        val out = HashMap<String, Clip>()
        for (c in s.clips) {
            c.copyFile?.let { out[it] = c }
            if (c.copyFile == null) Quality.entries.forEach { q -> out[q.fileName(c.id)] = c }
        }
        return out
    }
}

/**
 * Copies every finished file of the save folder into [to] as ordinary files, for a backup or to
 * take them elsewhere. Nothing is removed from the app. With [sorted] each file goes under its
 * site, into a folder for every collection its clip is in (so a clip in two collections is there
 * twice); otherwise the folders are kept as they are in the app. A ".nomedia" marker is put in [to]
 * first, so galleries don't pick the copies up. A file already there under the same name is
 * replaced only once the new copy is complete. Returns (copied, failed).
 */
suspend fun Library.exportTo(to: Uri, sorted: Boolean = false, onProgress: (String) -> Unit): Pair<Int, Int> = withContext(Dispatchers.IO) {
    val from = prefs.folderUri ?: return@withContext 0 to 0
    val resolver = ctx.contentResolver
    val root = DocumentFile.fromTreeUri(ctx, to) ?: error("Can't write to that folder")
    val toId = runCatching { DocumentsContract.getDocumentId(root.uri) }.getOrNull()
    if (from.authority == to.authority && toId == folderDocId(from)) error("That is the save folder itself")
    val files = walk(from, skipDocId = toId.takeIf { from.authority == to.authority })
        .filter { (d, _) -> !d.name.endsWith(".part") && !d.name.endsWith(".new") && !d.name.endsWith(".moving") && !d.name.endsWith(".exporting") && d.name != ".nomedia" }
    if (root.findFile(".nomedia") == null) root.createFile("application/octet-stream", ".nomedia")
    var copied = 0; var failed = 0
    val dirs = HashMap<String, DocumentFile>()
    val state = _state.value
    val owners = if (sorted) ExportPlan.fileOwners(state) else emptyMap()
    val shelfNames = state.shelves.associate { it.id to it.name }
    // One entry per place a file goes: the folder below [to], and the file.
    val jobs = files.flatMap { (doc, path) ->
        if (sorted) ExportPlan.folders(owners[path], shelfNames, owners[path]?.let(state::sorted).orEmpty()).map { it to doc } else listOf(path.substringBeforeLast('/', "") to doc)
    }
    jobs.forEachIndexed { i, (sub, doc) ->
        onProgress("%,d of %,d".format(i + 1, jobs.size))
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        var tmp: DocumentFile? = null
        try {
            val dir = if (sub.isEmpty()) root else dirs.getOrPut(sub) {
                sub.split('/').fold(root) { d, name -> d.findFile(name)?.takeIf { it.isDirectory } ?: d.createDirectory(name) ?: error("Could not create $name") }
            }
            val there = dir.findFile(doc.name)
            if (there != null && there.isDirectory) error("a folder with this name is in the way")
            val sum = resolver.openInputStream(doc.uri)!!.use { sha256(it) }
            if (there != null && resolver.openInputStream(there.uri)!!.use { sha256(it) } == sum) return@forEachIndexed // already exported
            val out = (dir.createFile("application/octet-stream", doc.name + ".exporting") ?: error("Could not create ${doc.name}")).also { tmp = it }
            resolver.openInputStream(doc.uri)!!.use { input -> resolver.openOutputStream(out.uri, "wt")!!.use { input.copyTo(it, 256 * 1024) } }
            if (resolver.openInputStream(out.uri)!!.use { sha256(it) } != sum) error("the copy doesn't match")
            there?.delete()
            if (!out.renameTo(doc.name)) error("could not name the copy")
            tmp = null
            copied++
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { tmp?.delete() }; throw e
        } catch (e: Exception) {
            runCatching { tmp?.delete() }; failed++
            AppLog.w("Not exported: ${doc.name}: ${e.message}")
        }
    }
    AppLog.i("Exported $copied file(s), $failed failed")
    copied to failed
}

/**
 * After everything was copied out to [folder]: removes each file inside the app whose copy in
 * [folder] has the same content, and nothing else. Returns how many files are still inside
 * (something saved meanwhile, or a copy that doesn't match): those are kept.
 */
internal suspend fun Library.dropCopiesAlsoIn(folder: Uri): Int = withContext(Dispatchers.IO) {
    val dir = PrivateDocs.dir(ctx)
    val resolver = ctx.contentResolver
    val there = runCatching { walk(folder).associate { (d, path) -> path to d.uri } }.getOrDefault(emptyMap())
    var left = 0
    dir.walkTopDown().filter { it.isFile }.toList().forEach { f ->
        val path = f.relativeTo(dir).path
        val temp = f.name.endsWith(".moving") || f.name.endsWith(".exporting") || f.name == ".nomedia"
        val same = !temp && there[path]?.let { u -> runCatching { resolver.openInputStream(u)!!.use { sha256(it) } == f.inputStream().use { sha256(it) } }.getOrDefault(false) } == true
        if (temp || same) f.delete() else left++
    }
    // Sub-folders that are empty now.
    dir.walkBottomUp().filter { it.isDirectory && it != dir && it.list().isNullOrEmpty() }.toList().forEach { it.delete() }
    left
}

