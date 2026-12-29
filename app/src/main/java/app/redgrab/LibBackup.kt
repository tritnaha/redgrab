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

/** What a backup to a file held: clips listed, files that belong to it, those that are in it and their bytes, and what couldn't be read. */
data class BackupMade(val clips: Int, val files: Int, val done: Int, val bytes: Long, val failed: List<FileFailed>)

/**
 * What a restore did. [files] were put back and [filesThere] were there already; [expected] is how many the backup names,
 * [checked] how many of those put back have the checksum the backup names.
 */
data class Restored(val clips: Int, val keptOnline: Int, val files: Int, val filesThere: Int, val collections: Int, val left: Int,
    val expected: Int = 0, val checked: Int = 0, val failed: List<FileFailed> = emptyList())

/** Everything a backup holds, read from the library and the settings. */
internal fun Library.backupData(withFiles: Boolean): Backup.Data = synchronized(lock) {
    Backup.Data(
        made = System.currentTimeMillis(), build = BuildConfig.VERSION_CODE, withFiles = withFiles,
        // As the library holds them (the same as its database): likes and collections, saved ones, imported files.
        clips = raw.mapIndexed { i, c -> ClipRow.of(c, ClipRow.LIBRARY, i) } + extras.mapIndexed { i, c -> ClipRow.of(c, ClipRow.EXTRA, i) } +
            imports.mapIndexed { i, c -> ClipRow.of(c, ClipRow.IMPORTED, i) },
        hidden = store.hidden(), onlineOnly = store.onlineOnly(), unsaved = unsaved(), cloudOnly = store.cloudOnly(), stays = store.stays(), copies = store.copies(), edits = store.edits(), niches = store.niches(),
        overrides = store.overrides(), localCols = store.localCollections(), members = store.localMembers(), watched = store.watched(),
        shown = store.shownRows(), events = store.events(0, Int.MAX_VALUE), syncs = store.syncs(),
        dislikes = dislikes.now(), values = prefs.backupValues(),
    )
}

/**
 * Likes and clips of your collections that are saved nowhere. After a restore they are among the [Library.extras] until RedGifs has been synced; one that
 * is there because you saved it from Online isn't such a clip: it is wanted.
 */
private fun Library.unsaved(): List<String> {
    val s = _state.value
    return (raw + extras.filter { c -> c.sources.none { it in OnlineSource.SAVED_LABELS } }).map { it.id }.filter { it !in s.saved && it !in s.away }
}

/** The files a backup with files takes: each clip and picture at the top of the save folder and in its imported folder, folders in there too. */
internal fun Library.backupFiles(): List<BackupItem> {
    val tree = prefs.folderUri ?: return emptyList()
    val root = folder() ?: return emptyList()
    val resolver = ctx.contentResolver
    val out = ArrayList<BackupItem>()
    fun add(path: String, d: Library.Doc) {
        out += BackupItem(path, d.size, d.modified, { !exists(d.uri) }) { resolver.openInputStream(d.uri) ?: throw java.io.IOException("${AppLog.name(d.name)} couldn't be read") }
    }
    for (d in children(tree, DocumentsContract.getDocumentId(root.uri), strict = true)) if (!d.isDir && Backup.target(Backup.FILES + d.name) != null) add(d.name, d)
    importedFiles(strict = true).forEach { (d, path) -> add(path, d) }
    return out
}

/** Where the encrypted copies of files are in [cloud]. */
internal fun Library.seals(cloud: ElgigantenCloud): Seals? = if (cloud.crypt == null) null else Seals(java.io.File(ctx.filesDir, "cloud-seals.tsv"), cloud.place())

/** The checksums of the saved files, noted from one backup to the next. */
internal fun Library.md5Notes() = Md5Notes(java.io.File(ctx.filesDir, "backup-md5.tsv"))

/**
 * Writes a backup to [out]: the list, the names and checksums of its files, then (with [withFiles]) each saved file as it
 * is. A file that can't be read is left out and noted. [check] is called often and throws when the work is to stop.
 */
fun Library.writeBackup(out: OutputStream, withFiles: Boolean, check: () -> Unit = {}, progress: (String) -> Unit): BackupMade {
    progress("Reading the library")
    val data = backupData(withFiles)
    val items = if (withFiles) backupFiles() else emptyList()
    val (lines, unread) = readSums(items, md5Notes(), check, progress = progress)
    val byPath = items.associateBy { it.path }
    val failed = ArrayList(unread)
    var bytes = 0L
    val all = lines.sumOf { it.bytes }
    var total = lines.size + unread.size
    ZipOutputStream(out.buffered(1 shl 16)).use { zip ->
        zip.setLevel(Deflater.DEFAULT_COMPRESSION)
        zip.putNextEntry(ZipEntry(Backup.JSON))
        zip.write(Backup.toJson(data).toByteArray())
        zip.closeEntry()
        if (withFiles) {
            zip.putNextEntry(ZipEntry(Backup.FILE_LIST))
            zip.write(Backup.fileLines(lines).toByteArray())
            zip.closeEntry()
        }
        // Clips and pictures are packed already: stored as they are, which is quick.
        zip.setLevel(Deflater.NO_COMPRESSION)
        val buf = ByteArray(1 shl 16)
        for ((i, line) in lines.withIndex()) {
            check()
            if (i % 5 == 0) progress(stepText("Writing files", i + 1, lines.size, bytes, all))
            val item = byPath.getValue(line.path)
            val input = try { item.open() } catch (e: Exception) {
                if (item.gone()) total-- else failed += FileFailed(line.path, "Couldn't be read")
                continue
            }
            input.use {
                zip.putNextEntry(ZipEntry(Backup.FILES + line.path).apply { time = item.modified })
                val md = java.security.MessageDigest.getInstance("MD5")
                while (true) {
                    check()
                    // Only a file that can't be read is left out; a backup that can't be written stops.
                    val n = try { it.read(buf) } catch (e: java.io.IOException) { -1 }
                    if (n < 0) break
                    zip.write(buf, 0, n); md.update(buf, 0, n); bytes += n
                }
                zip.closeEntry()
                if (md.hex() != line.md5) failed += FileFailed(line.path, "Couldn't be read whole")
            }
        }
    }
    AppLog.i("Backup: %,d clips, %,d of %,d file(s), %s".format(data.clips.size, total - failed.size, total, Format.size(bytes)))
    return BackupMade(data.clips.size, total, total - failed.size, bytes, failed)
}

internal fun java.security.MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }

/**
 * Reads a backup that was just written from its first byte to its last: every file against its checksum. Returns those
 * that are missing or differ. A zip that can't be read to its end is no backup, and throws.
 */
fun checkBackup(input: InputStream, check: () -> Unit = {}, progress: (String) -> Unit): List<FileFailed> = ZipInputStream(input.buffered(1 shl 16)).use { zip ->
    readList(zip)
    var lines = emptyMap<String, BackupFileLine>()
    val good = HashSet<String>()
    val buf = ByteArray(1 shl 16)
    var i = 0
    while (true) {
        val e = zip.nextEntry ?: break
        check()
        if (e.name == Backup.FILE_LIST) { lines = Backup.fileLines(String(zip.readNBytes(64 shl 20))).associateBy { it.path }; continue }
        val path = Backup.target(e.name) ?: continue
        if (i++ % 5 == 0) progress(stepText("Checking files", i, lines.size))
        val md = java.security.MessageDigest.getInstance("MD5")
        while (true) { check(); val n = zip.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        if (md.hex() == lines[path]?.md5) good += path
    }
    lines.keys.filter { it !in good }.map { FileFailed(it, "Not whole in the backup") }
}

/**
 * What a backup to the cloud did: clips listed, files that belong to it, those that are in the cloud, of those how many
 * were sent (and their bytes), were there already, and are confirmed by the cloud's own checksum.
 */
data class CloudBackupMade(val clips: Int, val files: Int, val done: Int, val sent: Int, val sentBytes: Long, val there: Int, val checked: Int, val failed: List<FileFailed>)

/** What [sendFiles] did. [edits]: the edited files that needn't go up, each with the file in the cloud it is remade from. */
internal data class SentAll(val sent: FilesSent, val unread: List<FileFailed>, val edits: List<BackupFileLine>)

/**
 * Sends [items] to the cloud. An edited file goes up only when it can't be made again: its settings aren't known, the
 * file it was made from isn't confirmed to be there, or you want edits uploaded too. [keep]: as for [readSums].
 * [first]: sends what is saved meanwhile, between two files. [again]: every file is sent, also one that is there.
 */
internal fun Library.sendFiles(cloud: ElgigantenCloud, items: List<BackupItem>, keep: Set<String>?, check: () -> Unit, need: (Long) -> Unit, sent: (Long) -> Unit,
                               first: NewFirst? = null, sums: Md5Notes = md5Notes(), again: SentAgain? = null, progress: (String) -> Unit): SentAll {
    first?.begin(items, sums)
    val sender = CloudSender(cloud, check, seals(cloud)).with(first).also { it.again = again }
    val notes = editNotes(items)
    fun send(part: List<BackupItem>): Pair<FilesSent, List<FileFailed>> {
        val (lines, unread) = readSums(part, sums, check, keep, cloud.crypt, sender.between, progress)
        return sender.send(part, lines, need, sent, progress) to unread
    }
    // The others first: an original may be among them.
    val (r, unread) = send(items.filter { it.path !in notes })
    val edits = sender.covered(notes)
    val rest = notes.keys - edits.mapTo(HashSet()) { it.path }
    if (rest.isEmpty()) return SentAll(r, unread, edits)
    val (r2, unread2) = send(items.filter { it.path in rest })
    return SentAll(FilesSent(r.ok + r2.ok, r.sent + r2.sent, r.bytes + r2.bytes, r.there + r2.there, r.checked + r2.checked, r.failed + r2.failed, r.sure + r2.sure), unread + unread2, edits)
}

/**
 * Backs up to Elgiganten Cloud, straight from where things are: nothing is copied on the phone. With [withFiles] each
 * saved file goes up as itself into the cloud's "files" folder, unless the same one is there already; the cloud's
 * checksums are compared with the phone's; then the list goes up as [name], last, so a backup shows in the cloud only
 * once what it names is there. A backup cut short goes on from where it stopped. [need] is told the bytes to send
 * before any go up, [known] leaves out what isn't there already, [look] makes sure of the files that are only there, [sent] each file's bytes once it is there; [check] throws when the work is to stop.
 * [first] sends what is saved meanwhile: not part of this backup and not in its list, which is the library as it was when it began. [again]: as for [sendFiles].
 */
internal fun Library.backupToCloud(cloud: ElgigantenCloud, name: String, withFiles: Boolean, check: () -> Unit = {}, need: (Long) -> Unit = {},
                          sent: (Long) -> Unit = {}, known: Boolean = false, look: Boolean = false, first: NewFirst? = null, again: SentAgain? = null, progress: (String) -> Unit): CloudBackupMade {
    progress("Reading the library")
    val data = backupData(withFiles)
    val has = if (known) cloudHas(cloud.crypt, cloud.place()) else null
    val items = if (withFiles) forCloud(backupFiles()).filter { has?.has(it, notes = true) != false } else emptyList()
    // What the phone no longer has: looked for now and then, so that a loss is noticed.
    val away = _state.value.cloudFiles.size
    val missing = if (look && away > 0) missingInCloud(cloud, check = check).also { prefs.cloudOnlyChecked = System.currentTimeMillis() } else emptyList()
    val (r, unread, edits) = sendFiles(cloud, items, items.mapTo(HashSet()) { it.path }, check, need, sent, first, again = again, progress = progress)
    val new = first?.there.orEmpty()
    if (withFiles) noteInCloud(cloud, items, r.ok.map { it.path }, all = true, edits = edits.map { it.path }, but = new)
    val failed = missing + unread + r.failed
    progress("Uploading the list")
    val list = java.io.ByteArrayOutputStream()
    ZipOutputStream(list).use { zip ->
        zip.putNextEntry(ZipEntry(Backup.JSON))
        zip.write(Backup.toJson(data).toByteArray())
        zip.closeEntry()
        if (withFiles) {
            zip.putNextEntry(ZipEntry(Backup.CLOUD_FILES))
            zip.write(Backup.fileLines(r.ok).toByteArray())
            zip.closeEntry()
            if (edits.isNotEmpty()) {
                zip.putNextEntry(ZipEntry(Backup.CLOUD_EDITS))
                zip.write(Backup.fileLines(edits).toByteArray())
                zip.closeEntry()
            }
        }
    }
    val sender = CloudSender(cloud, check)
    val snapshot = cloud.crypt?.let { CloudLayout.Snapshot(prefs.cloudPhone, System.currentTimeMillis() / 1000 * 1000) }
    sender.sendList(snapshot?.place ?: name, list.toByteArray())
    prefs.cloudClips = data.clips.size; prefs.cloudHeld = false
    if (snapshot != null) sender.prune(snapshot)
    if (edits.isNotEmpty()) noteInCloud(cloud, items, emptyList(), all = false, edits = edits.map { it.path }, listed = true, but = new)
    AppLog.i("Backup to ${ElgigantenCloud.NAME}: %,d clips, %,d file(s): %,d sent (%s), %,d there already, %,d confirmed by checksum, %,d as settings, %,d failed; list %s".format(
        data.clips.size, r.ok.size + edits.size + failed.size, r.sent, Format.size(r.bytes), r.there, r.checked, edits.size, failed.size, Format.size(list.size().toLong())))
    val e = edits.size
    // Those that are only there belong to it as well.
    val only = if (withFiles) away - missing.size else 0
    return CloudBackupMade(data.clips.size, r.ok.size + e + only + failed.size, r.ok.size + e + only, r.sent, r.bytes, r.there + e + only, r.checked + e + if (look) only else 0, failed)
}

/** The bytes a backup with files would send to [cloud] now: by name and size only, so nothing is read for it. */
fun Library.cloudNeed(cloud: ElgigantenCloud): Long {
    val all = forCloud(backupFiles())
    val edits = CloudSender(cloud, seals = seals(cloud)).covered(editNotes(all)).mapTo(HashSet()) { it.path }
    val items = all.filter { it.path !in edits }
    val have = cloud.held(items.map { it.path })
    val sizes = have.entries.groupBy({ BackupFileLine.plain(it.key) }) { it.value.bytes }
    return items.filter { have[it.path]?.bytes != it.size && it.size !in sizes[it.path].orEmpty() }.sumOf { it.size.coerceAtLeast(0) }
}

/** The files in the cloud that a backup kept there needs, read from its list, those its edits are remade from too; none for one with links only or with the files in it. */
fun cloudFilesOf(input: InputStream): List<BackupFileLine> = ZipInputStream(input.buffered()).use { zip ->
    readList(zip)
    generateSequence { zip.nextEntry }.takeWhile { it.name == Backup.CLOUD_FILES || it.name == Backup.CLOUD_EDITS }.flatMap { Backup.fileLines(String(zip.readNBytes(64 shl 20))) }.toList()
}

/** Reads the list of a backup without restoring anything: for what to ask before a restore. */
fun Library.peekBackup(input: InputStream): Backup.Data = ZipInputStream(input.buffered()).use { zip -> readList(zip) }

internal fun readList(zip: ZipInputStream): Backup.Data {
    val first = zip.nextEntry ?: throw IllegalArgumentException("Not a RedGrab backup")
    require(first.name == Backup.JSON) { "Not a RedGrab backup" }
    // A list of more than 256 MB is not one this app wrote.
    val bytes = zip.readNBytes(256 shl 20)
    return Backup.fromJson(String(bytes))
}

/**
 * Files of a backup that are kept elsewhere: [fetch] writes one (its path) to a stream, [sums] names the checksums of what
 * is there now, [came] is told of each file that arrived whole. [remake] makes an edited file again from the one it was made from, in a file of its own.
 */
class FileSource(val sums: (List<String>) -> Map<String, String> = { emptyMap() }, val rest: (Long) -> Unit = {}, val came: (BackupFileLine) -> Unit = {},
                 val remake: (java.io.File, EditRecipe) -> java.io.File = { _, _ -> error("Edits can't be remade here") },
                 /** Of files that are in the cloud only, the names of those it still has. */
                 val away: (List<CloudOnlyRow>) -> Set<String> = { emptySet() }, val fetch: (String, OutputStream) -> Unit)

/** The save folder can't take any more: a restore stops there. */
private class SaveFolderFailed(message: String) : java.io.IOException(message)

/**
 * Restores a backup: [parts] says what is taken from it. Files come back with the clips, each one only where the save
 * folder has no file of that name, and only if it is whole: its checksum has to be the one the backup names. One that
 * isn't, or can't be read, is noted and the rest go on. Nothing that is there is replaced or removed. A backup kept in
 * Elgiganten Cloud names its files instead of holding them: [from] fetches those, straight into the save folder.
 */
fun Library.restoreBackup(open: () -> InputStream, parts: Set<Backup.Part>, from: FileSource? = null, check: () -> Unit = {}, progress: (String) -> Unit): Restored {
    var written = 0
    var there = 0
    var checked = 0
    var expected = 0
    val failed = ArrayList<FileFailed>()
    val data: Backup.Data
    open().use { raw ->
        ZipInputStream(raw.buffered(1 shl 16)).use { zip ->
            progress("Reading the backup")
            data = readList(zip)
            if (Backup.Part.Clips in parts && data.withFiles) {
                val folder = folder() ?: error("Choose a save folder first")
                val resolver = ctx.contentResolver
                val dirs = HashMap<String, androidx.documentfile.provider.DocumentFile>()
                val recipes = data.edits.associateBy { it.name }
                // Written as name.part and renamed once whole, so a file cut short is never taken for a clip.
                fun putBack(path: String, md5: Set<String>, write: (OutputStream) -> Unit) {
                    val dir = if ('/' !in path) folder else dirs.getOrPut(ImportFolders.of(path).orEmpty()) {
                        importedDir(create = true, ImportFolders.of(path).orEmpty()) ?: throw SaveFolderFailed("The save folder can't be written to")
                    }
                    val name = path.substringAfterLast('/')
                    val part = dir.createFile("application/octet-stream", "$name.part")?.uri ?: throw SaveFolderFailed("The save folder can't be written to")
                    try {
                        val md = java.security.MessageDigest.getInstance("MD5")
                        val target = resolver.openOutputStream(part, "wt") ?: throw SaveFolderFailed("The save folder can't be written to")
                        target.use { t ->
                            write(object : OutputStream() {
                                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                                override fun write(b: ByteArray, off: Int, len: Int) {
                                    check()
                                    md.update(b, off, len)
                                    try { t.write(b, off, len) } catch (e: java.io.IOException) { throw SaveFolderFailed("The save folder can't be written to: ${e.message}") }
                                }
                            })
                        }
                        if (md5.isNotEmpty()) { if (md.hex() !in md5) throw java.io.IOException(DIFFERS); checked++ }
                        DocumentsContract.renameDocument(resolver, part, name) ?: error("Could not rename ${AppLog.name(name)}")
                        // Noted at once: a restore that goes on later finds the file there and passes it by.
                        recipes[path]?.let { store.putEdits(listOf(it)) }
                    } catch (x: Throwable) {
                        runCatching { DocumentsContract.deleteDocument(resolver, part) }
                        throw x
                    }
                }
                fun onPhone(path: String) = fileUri(path)?.let(::exists) == true
                var inCloud = emptyList<BackupFileLine>()
                var edits = emptyList<BackupFileLine>()
                var listed = emptyMap<String, BackupFileLine>()
                val met = HashSet<String>()
                try {
                    while (true) {
                        val e = zip.nextEntry ?: break
                        check()
                        if (e.name == Backup.CLOUD_FILES) { inCloud = Backup.fileLines(String(zip.readNBytes(64 shl 20))); continue }
                        if (e.name == Backup.CLOUD_EDITS) { edits = Backup.fileLines(String(zip.readNBytes(64 shl 20))); continue }
                        if (e.name == Backup.FILE_LIST) { listed = Backup.fileLines(String(zip.readNBytes(64 shl 20))).associateBy { it.path }; continue }
                        val path = Backup.target(e.name) ?: continue
                        met += path
                        if (onPhone(path)) { there++; continue }
                        try {
                            putBack(path, setOfNotNull(listed[path]?.md5)) { zip.copyTo(it, 1 shl 16) }
                            written++
                        } catch (x: java.util.zip.ZipException) { met -= path; throw x } catch (x: java.io.EOFException) { met -= path; throw x } catch (x: java.io.IOException) {
                            check()
                            if (x.message != DIFFERS) throw x
                            failed += FileFailed(path, DIFFERS)
                        }
                        progress(if (listed.isEmpty()) "Restoring files\n%,d put back".format(written) else stepText("Restoring files", met.size, listed.size))
                    }
                } catch (x: java.io.IOException) {
                    // The file is damaged from here on: what came before it is kept, the rest is named.
                    check()
                    if (x is SaveFolderFailed) throw x
                    AppLog.w("Restore: the backup can't be read any further: ${x.javaClass.simpleName}")
                    if (listed.isEmpty()) failed += FileFailed("The rest of the backup", "Couldn't be read")
                }
                listed.keys.filter { it !in met }.forEach { failed += FileFailed(it, "Not whole in the backup") }
                expected = if (listed.isNotEmpty()) listed.size else written + there + failed.size
                if (inCloud.isNotEmpty() || edits.isNotEmpty()) {
                    expected = inCloud.size + edits.size
                    if (from == null) {
                        AppLog.w("Restore: %,d file(s) are in ${ElgigantenCloud.NAME}, not in this file".format(expected))
                        (inCloud + edits).filter { !onPhone(it.path) }.forEach { failed += FileFailed(it.path, "In ${ElgigantenCloud.NAME}") }
                    } else {
                        // Backups share one copy of each file, so one may have been replaced since by a newer one (a clip made
                        // smaller): whole is what the backup names or what the cloud itself says it holds now.
                        progress("Looking in ${ElgigantenCloud.NAME}")
                        val now = from.sums((inCloud + edits).map { it.place })
                        // What is in the cloud only stays there, as long as it is there.
                        val away = _state.value.cloudFiles.let { c -> (inCloud + edits).mapNotNull { c[it.path] } }.let { if (it.isEmpty()) emptySet() else from.away(it) }
                        var row = 0
                        for ((i, f) in inCloud.withIndex()) {
                            check()
                            if (f.path in away || onPhone(f.path)) { there++; continue }
                            progress(stepText("Restoring files", i + 1, inCloud.size))
                            try {
                                val md5 = setOfNotNull(f.md5, now[f.place])
                                // One that is cut short or arrives different is fetched again, twice at most.
                                var tries = 0
                                while (true) try { putBack(f.path, md5) { from.fetch(f.place, it) }; break } catch (x: java.io.IOException) {
                                    check()
                                    if (x is SaveFolderFailed || x is CloudRefused || ++tries >= 3) throw x
                                    from.rest(2000L * tries)
                                }
                                from.came(f)
                                written++; row = 0
                            } catch (x: java.io.IOException) {
                                check()
                                if (x is SaveFolderFailed) throw x
                                failed += FileFailed(f.path, if (x is CloudRefused) (if (x.code == 404) "Not in the cloud" else "Refused (HTTP ${x.code})") else if (x.message == DIFFERS) DIFFERS else "Not fetched")
                                // A few in a row that never arrived: no connection. It goes on later; what is back stays.
                                if (x is CloudRefused || x.message == DIFFERS) row = 0 else if (++row >= 4 || i == inCloud.lastIndex) throw CloudCut(x)
                            }
                        }
                        // Then the edits that are there only as their settings: made again from the file each was made from.
                        val work = java.io.File(ctx.cacheDir, "remake").apply { deleteRecursively(); mkdirs() }
                        try {
                            val base = java.io.File(work, "original.mp4")
                            var held: String? = null
                            row = 0
                            for ((i, f) in edits.sortedBy { it.md5 }.withIndex()) {
                                check()
                                if (f.path in away || onPhone(f.path)) { there++; continue }
                                progress(stepText("Remaking edits", i + 1, edits.size))
                                val r = EditRecipe.fromJson(recipes[f.path]?.recipe)?.takeIf { it.md5 == f.md5 }
                                if (r == null) { failed += FileFailed(f.path, "Its settings can't be read"); continue }
                                try {
                                    if (held != r.md5) { held = null; getOriginal(r, f.place, from, base, check); from.came(f); held = r.md5; row = 0 }
                                } catch (x: java.io.IOException) {
                                    check()
                                    failed += FileFailed(f.path, if (x is CloudRefused) (if (x.code == 404) "Its original isn't in the cloud" else "Refused (HTTP ${x.code})") else if (x.message == DIFFERS) DIFFERS else "Not fetched")
                                    if (x is CloudRefused || x.message == DIFFERS) row = 0 else if (++row >= 4 || i == edits.lastIndex) throw CloudCut(x)
                                    continue
                                }
                                try {
                                    // Only made smaller: the original itself comes back.
                                    val made = if (r.steps.isEmpty()) base else from.remake(base, r)
                                    putBack(f.path, emptySet()) { out -> made.inputStream().use { it.copyTo(out, 1 shl 16) } }
                                    if (r.steps.isEmpty()) store.deleteEdit(f.path) else noteEdit(f.path, made.length(), r)
                                    checked++; written++
                                    if (made != base) made.delete()
                                } catch (x: Exception) {
                                    check()
                                    if (x is SaveFolderFailed) throw x
                                    AppLog.w("Restore: an edit couldn't be remade", x)
                                    failed += FileFailed(f.path, "Couldn't be remade")
                                }
                            }
                        } finally { work.deleteRecursively() }
                    }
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
                // Files that were in the cloud only still are: nothing is fetched for them.
                val known = store.cloudOnly().mapTo(HashSet()) { it.name }
                val away = data.cloudOnly.filter { it.name !in known && fileUri(it.name)?.let(::exists) != true }
                AppDb.sliced(away) { store.putCloudOnly(it) }
                val there = store.cloudOnly().let { rows -> rows.mapTo(HashSet()) { it.name } to rows.mapTo(HashSet()) { it.clip } }
                val mineStay = store.stays().mapTo(HashSet()) { it.id }
                AppDb.sliced(data.stays.filter { it.id !in mineStay }) { store.putStays(it) }
                val onPhone = { r: ClipRow -> if (r.kind == ClipRow.IMPORTED) r.file?.let { f -> f in there.first || fileUri(f)?.let(::exists) == true } == true else r.id in s.qualities || r.id in there.second }
                val next = (store.clips(ClipRow.EXTRA).maxOfOrNull { it.pos } ?: -1) + 1
                val (add, keep) = Backup.newClips(data.clips, have, onPhone, next, data.unsaved.toHashSet())
                AppDb.sliced(add) { store.putClips(it) }
                val now = System.currentTimeMillis()
                AppDb.sliced(keep.toList()) { part -> store.putOnlineOnly(part.map { OnlineOnlyRow(it, now) }) }
                AppDb.sliced(data.hidden) { part -> store.putHidden(part.map(::HiddenRow)) }
                val copyIds = copies.mapTo(HashSet()) { it.id }
                store.putCopies(data.copies.filter { it.id !in copyIds && (it.file in there.first || fileUri(it.file)?.let(::exists) == true) })
                // Also where the file isn't back: it still says what it was made from.
                val noted = store.edits().mapTo(HashSet()) { it.name }
                store.putEdits(data.edits.filter { it.name !in noted })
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
                // (What only went by blurred here makes way for what the backup knows of it, unless that is so old that it would be dropped.)
                AppDb.sliced(data.shown.filter { (it.times > 0 || it.opened > 0) && it.lastAt >= System.currentTimeMillis() - SeenLog.KEEP_DAYS * 86_400_000L }.map { it.id }) { store.dropPassed(it) }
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
    val collect = prefs.autoCollect
    prefs.restoreValues(data.values, settings = Backup.Part.Settings in parts, follows = Backup.Part.Follows in parts)
    if (prefs.autoCollect != collect) autoCollectionChanged()
    if (Backup.Part.Follows in parts && !data.dislikes.isEmpty) dislikes.change { Dislikes.merge(it, data.dislikes) }
    adoptImported()
    AppLog.i("Restore: %,d clips added (%,d without a file), %,d file(s) put back, %,d already there, %,d checked, %,d failed, %,d collection(s)".format(added, online, written, there, checked, failed.size, cols))
    return Restored(added, online, written, there, cols, left, expected, checked, failed)
}

/** Puts the file [r] starts from into [to]: from the phone where that very file is there, or else from the cloud. Whole, or it throws. */
internal fun Library.getOriginal(r: EditRecipe, place: String, from: FileSource, to: java.io.File, check: () -> Unit = {}) {
    val own = fileUri(r.file)?.takeIf(::exists)
    if (own != null && runCatching {
        (ctx.contentResolver.openInputStream(own) ?: error("no file")).use { i -> to.outputStream().use { i.copyTo(it, 1 shl 16) } }
        to.length() == r.bytes && ElgigantenCloud.md5(to.inputStream()) == r.md5
    }.getOrDefault(false)) return
    var tries = 0
    while (true) try {
        to.outputStream().use { from.fetch(place, it) }
        if (ElgigantenCloud.md5(to.inputStream()) != r.md5) throw java.io.IOException(DIFFERS)
        return
    } catch (x: java.io.IOException) {
        check()
        if (x is CloudRefused || ++tries >= 3) throw x
        from.rest(2000L * tries)
    }
}

private const val DIFFERS = "Checksum differs"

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
            onlineOnly = store.onlineOnly().toSet(), cloudFiles = store.cloudOnly().associateBy { c -> c.name }, stays = store.stays().associate { c -> c.id to c.how },
            savedAt = readSavedAt(), history = store.syncs().map { r -> SyncRecord(r.time, r.total, r.added, r.removed, r.saved) },
        )
    }
}
