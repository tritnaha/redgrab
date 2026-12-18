package app.redgrab

import android.provider.DocumentsContract
import kotlinx.coroutines.flow.update
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// Backups: the library in one zip file, and back again. What is in one is described in Backup.

/** What a backup held: clips listed, files put in and their bytes. */
data class BackupMade(val clips: Int, val files: Int, val bytes: Long)

/** What a restore did. */
data class Restored(val clips: Int, val keptOnline: Int, val files: Int, val filesThere: Int, val collections: Int, val left: Int)

/** Everything a backup holds, read from the library and the settings. */
internal fun Library.backupData(withFiles: Boolean): Backup.Data = synchronized(lock) {
    Backup.Data(
        made = System.currentTimeMillis(), build = BuildConfig.VERSION_CODE, withFiles = withFiles,
        // As the library holds them (the same as its database): likes and collections, saved ones, imported files.
        clips = raw.mapIndexed { i, c -> ClipRow.of(c, ClipRow.LIBRARY, i) } + extras.mapIndexed { i, c -> ClipRow.of(c, ClipRow.EXTRA, i) } +
            imports.mapIndexed { i, c -> ClipRow.of(c, ClipRow.IMPORTED, i) },
        hidden = store.hidden(), onlineOnly = store.onlineOnly(), copies = store.copies(), niches = store.niches(),
        overrides = store.overrides(), localCols = store.localCollections(), members = store.localMembers(), watched = store.watched(),
        shown = store.shownRows(), events = store.events(0, Int.MAX_VALUE), syncs = store.syncs(),
        values = prefs.backupValues(),
    )
}

/** The files a backup with files takes: each clip and picture at the top of the save folder and in its imported folder. */
private fun Library.backupFiles(): List<Pair<String, Library.Doc>> {
    val tree = prefs.folderUri ?: return emptyList()
    val root = folder() ?: return emptyList()
    val out = ArrayList<Pair<String, Library.Doc>>()
    for (d in children(tree, DocumentsContract.getDocumentId(root.uri), strict = true)) {
        if (d.isDir) {
            if (d.name == Library.IMPORT_DIR) children(tree, DocumentsContract.getDocumentId(d.uri), strict = true)
                .filter { !it.isDir && Backup.target(Backup.FILES + "${Library.IMPORT_DIR}/${it.name}") != null }
                .forEach { out += "${Library.IMPORT_DIR}/${it.name}" to it }
        } else if (Backup.target(Backup.FILES + d.name) != null) out += d.name to d
    }
    return out
}

/**
 * Writes a backup to [out]: the list first, then (with [withFiles]) each saved file as it is. A file that can't be read
 * stops the backup, so one that is written is whole.
 */
fun Library.writeBackup(out: OutputStream, withFiles: Boolean, progress: (String) -> Unit): BackupMade {
    progress("Reading the library")
    val data = backupData(withFiles)
    val files = if (withFiles) backupFiles() else emptyList()
    var bytes = 0L
    ZipOutputStream(out.buffered(1 shl 16)).use { zip ->
        zip.setLevel(Deflater.DEFAULT_COMPRESSION)
        zip.putNextEntry(ZipEntry(Backup.JSON))
        zip.write(Backup.toJson(data).toByteArray())
        zip.closeEntry()
        // Clips and pictures are packed already: stored as they are, which is quick.
        zip.setLevel(Deflater.NO_COMPRESSION)
        val resolver = ctx.contentResolver
        for ((i, f) in files.withIndex()) {
            if (i % 5 == 0) progress("Files: %,d of %,d".format(i, files.size))
            val (path, doc) = f
            (resolver.openInputStream(doc.uri) ?: throw java.io.IOException("${AppLog.name(doc.name)} couldn't be read")).use { input ->
                zip.putNextEntry(ZipEntry(Backup.FILES + path).apply { time = doc.modified })
                bytes += input.copyTo(zip, 1 shl 16)
                zip.closeEntry()
            }
        }
    }
    AppLog.i("Backup: %,d clips, %,d file(s), %s".format(data.clips.size, files.size, Format.size(bytes)))
    return BackupMade(data.clips.size, files.size, bytes)
}

/** Reads the list of a backup without restoring anything: for what to ask before a restore. */
fun Library.peekBackup(input: InputStream): Backup.Data = ZipInputStream(input.buffered()).use { zip -> readList(zip) }

private fun readList(zip: ZipInputStream): Backup.Data {
    val first = zip.nextEntry ?: throw IllegalArgumentException("Not a RedGrab backup")
    require(first.name == Backup.JSON) { "Not a RedGrab backup" }
    // A list of more than 256 MB is not one this app wrote.
    val bytes = zip.readNBytes(256 shl 20)
    return Backup.fromJson(String(bytes))
}

/**
 * Restores a backup: [parts] says what is taken from it. Files come back with the clips, each one only where the save
 * folder has no file of that name. Nothing that is there is replaced or removed.
 */
fun Library.restoreBackup(open: () -> InputStream, parts: Set<Backup.Part>, progress: (String) -> Unit): Restored {
    var written = 0
    var there = 0
    val data: Backup.Data
    open().use { raw ->
        ZipInputStream(raw.buffered(1 shl 16)).use { zip ->
            progress("Reading the backup")
            data = readList(zip)
            if (Backup.Part.Clips in parts && data.withFiles) {
                val folder = folder() ?: error("Choose a save folder first")
                val resolver = ctx.contentResolver
                while (true) {
                    val e = zip.nextEntry ?: break
                    val path = Backup.target(e.name) ?: continue
                    if (fileUri(path)?.let(::exists) == true) { there++; continue }
                    val dir = if ('/' in path) importedDir(create = true) ?: error("The save folder can't be written to") else folder
                    val name = path.substringAfterLast('/')
                    val part = dir.createFile("application/octet-stream", "$name.part")?.uri ?: error("The save folder can't be written to")
                    try {
                        (resolver.openOutputStream(part, "wt") ?: error("The save folder can't be written to")).use { zip.copyTo(it, 1 shl 16) }
                        DocumentsContract.renameDocument(resolver, part, name) ?: error("Could not rename ${AppLog.name(name)}")
                    } catch (x: Exception) {
                        runCatching { DocumentsContract.deleteDocument(resolver, part) }
                        throw x
                    }
                    written++
                    if (written % 5 == 0) progress("Files: %,d put back".format(written))
                }
            }
        }
    }
    if (written > 0) rescan()
    progress("Adding to the library")
    val s = _state.value
    var added = 0
    var online = 0
    var cols = 0
    var left = 0
    synchronized(lock) {
        tx {
            if (Backup.Part.Clips in parts) {
                val have = (raw + extras + imports).mapTo(HashSet()) { it.id }
                val onPhone = { r: ClipRow -> if (r.kind == ClipRow.IMPORTED) r.file?.let { f -> fileUri(f)?.let(::exists) } == true else r.id in s.qualities }
                val next = (store.clips(ClipRow.EXTRA).maxOfOrNull { it.pos } ?: -1) + 1
                val (add, keep) = Backup.newClips(data.clips, have, onPhone, next)
                AppDb.sliced(add) { store.putClips(it) }
                val now = System.currentTimeMillis()
                AppDb.sliced(keep.toList()) { part -> store.putOnlineOnly(part.map { OnlineOnlyRow(it, now) }) }
                AppDb.sliced(data.hidden) { part -> store.putHidden(part.map(::HiddenRow)) }
                val copyIds = copies.mapTo(HashSet()) { it.id }
                store.putCopies(data.copies.filter { it.id !in copyIds && fileUri(it.file)?.let(::exists) == true })
                store.putNiches(data.niches.filter { it.id !in nicheNames })
                added = add.size
                online = keep.size
                // Files you imported come back only with their file.
                left = data.clips.count { it.id !in have && it.kind == ClipRow.IMPORTED } - add.count { it.kind == ClipRow.IMPORTED }
            }
            if (Backup.Part.Collections in parts) {
                val (map, add) = Backup.collections(store.localCollections(), data.localCols)
                store.putLocalCollections(add)
                AppDb.sliced(data.members.mapNotNull { m -> map[m.colId]?.let { m.copy(colId = it) } }) { store.putLocalMembers(it) }
                val mine = store.overrides().mapTo(HashSet()) { it.id }
                store.putOverrides(data.overrides.filter { it.id !in mine })
                store.putWatched(data.watched.map(::WatchedRow))
                cols = add.size
            }
            if (Backup.Part.History in parts) {
                AppDb.sliced(data.shown) { store.addShown(it) }
                val known = store.events(0, Int.MAX_VALUE).mapTo(HashSet()) { Triple(it.clip, it.kind, it.at) }
                AppDb.sliced(data.events.filter { Triple(it.clip, it.kind, it.at) !in known }.map { it.copy(n = 0) }) { store.addEvents(it) }
                store.putSyncs(data.syncs)
                store.trimSyncs()
            }
        }
        reloadAfterRestore()
    }
    if (Backup.Part.History in parts) seen.prune()
    prefs.restoreValues(data.values, settings = Backup.Part.Settings in parts, follows = Backup.Part.Follows in parts)
    adoptImported()
    AppLog.i("Restore: %,d clips added (%,d kept online), %,d file(s) put back, %,d already there, %,d collection(s)".format(added, online, written, there, cols))
    return Restored(added, online, written, there, cols, left)
}

/** After a restore: the library's lists read again from the database. (Likes and collections are left: a restore adds none.) */
internal fun Library.reloadAfterRestore() {
    extras = store.clips(ClipRow.EXTRA).map { it.toClip() }
    imports = store.clips(ClipRow.IMPORTED).map { it.toClip() }
    overrides = store.overrides().associate { it.id to it.toOverride() }
    localCols = store.localCollections().map { it.toLocal() }
    members = store.localMembers().groupBy({ it.clipId }, { it.colId }).mapValues { it.value.toSet() }
    copies = store.copies().map { it.toCopy() }
    hidden = store.hidden().toSet()
    nicheNames = store.niches().associate { it.id to it.name }
    _state.update {
        it.copy(
            clips = compose(), localCollections = localCols, hidden = hidden, watched = store.watched().toSet(),
            onlineOnly = store.onlineOnly().toSet(), history = store.syncs().map { r -> SyncRecord(r.time, r.total, r.added, r.removed, r.saved) },
        )
    }
}
