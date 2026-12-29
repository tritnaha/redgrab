package app.redgrab

import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException

// Clips whose files are in the cloud and not on the phone: taken off it, played from there, brought back. Part of Library, kept in a file of its own.

/** Where a clip stays, whatever the mode ([LibraryState.stays]). */
object Stay {
    /** On the phone, though new clips are kept in the cloud only. */
    const val PHONE = 1
    /** On the phone only: never copied to the cloud. */
    const val NEVER = 2
}

/** What is still to be done with the cloud; kept until it is done, stopped or given up. */
object CloudTask {
    const val MOVE = 1
    const val FETCH = 2
    /** The cloud's copies of a saved file go to the account's trash. */
    const val TRASH = 3
}

/** What a move did: clips that left the phone and the bytes that freed; [left]: clips that stayed, of them [open] in use; [why]: the reason for the others. */
data class CloudMoved(val clips: Int, val bytes: Long, val left: Int = 0, val open: Int = 0, val why: String? = null) {
    val text get() = listOfNotNull("${counted(clips, "clip")} removed from the phone", Format.size(bytes).takeIf { bytes > 0 }, "%,d left on the phone".format(left).takeIf { left > 0 }).joinToString(" · ") +
        why?.let { ". $it" }.orEmpty()
}

/** What came back to the phone. */
data class CloudFetched(val clips: Int, val bytes: Long, val failed: List<FileFailed>) {
    val text get() = listOfNotNull("${counted(clips, "clip")} downloaded to the phone", Format.size(bytes).takeIf { bytes > 0 }, "%,d failed".format(failed.size).takeIf { failed.isNotEmpty() }).joinToString(" · ") +
        failed.firstOrNull()?.let { ". ${it.why}" }.orEmpty()
}

/** The file of [id] that is played from the cloud: HD, else what there is. */
fun LibraryState.cloudFile(id: String): CloudOnlyRow? = cloudOnly[id]?.let { rows -> rows.firstOrNull { it.name == Quality.HD.fileName(id) } ?: rows.first() }

internal fun Library.readMoving(): Map<String, Boolean> = store.cloudTasks().filter { it.what != CloudTask.TRASH }.associate { it.key to (it.what == CloudTask.MOVE) }

/** Asks for [ids] to go to the cloud ([CloudTask.MOVE]) or to come back ([CloudTask.FETCH]); the later wish counts. */
internal fun Library.askCloud(what: Int, ids: Collection<String>) = synchronized(lock) {
    val now = System.currentTimeMillis()
    tx {
        AppDb.sliced(ids.toSet()) { part ->
            store.deleteCloudTasks(if (what == CloudTask.MOVE) CloudTask.FETCH else CloudTask.MOVE, part)
            store.putCloudTasks(part.map { CloudTaskRow(it, what, now) })
        }
    }
    _state.update { it.copy(moving = readMoving()) }
}

/** Asks for the cloud's copies of the saved files [names] to be removed. */
internal fun Library.askTrash(names: Collection<String>) = tx { AppDb.sliced(names.toSet()) { part -> store.putCloudTasks(part.map { CloudTaskRow(it, CloudTask.TRASH, System.currentTimeMillis()) }) } }

internal fun Library.dropTasks(what: Int, keys: Collection<String>) = synchronized(lock) {
    tx { AppDb.sliced(keys) { store.deleteCloudTasks(what, it) } }
    _state.update { it.copy(moving = readMoving()) }
}

internal fun Library.tasks(what: Int): Set<String> = store.cloudTasks().filter { it.what == what }.mapTo(LinkedHashSet()) { it.key }

/** Notes where [ids] stay ([Stay]); null: where the mode has them. */
internal fun Library.setStay(ids: Collection<String>, how: Int?) = synchronized(lock) {
    val set = ids.toSet()
    tx { AppDb.sliced(set) { part -> if (how == null) store.deleteStays(part) else store.putStays(part.map { StayRow(it, how) }) } }
    _state.update { s -> s.copy(stays = if (how == null) s.stays - set else s.stays + set.associateWith { how }) }
}

/** Of [items], those that may be copied to the cloud: not the files of clips that are kept on this phone only. */
internal fun Library.forCloud(items: List<BackupItem>): List<BackupItem> {
    val s = _state.value
    val never = s.stays.filterValues { it == Stay.NEVER }.keys
    if (never.isEmpty()) return items
    val owners = ExportPlan.fileOwners(s)
    return items.filter { i -> owners[i.path].let { it?.id !in never && it?.copyOf !in never } }
}

/** The clips the phone has files of, each file with its clip; what was deleted a moment ago (and may be undone) isn't among them, nor what is to stay on the phone only. */
private fun Library.filesOf(ids: Set<String>): List<Pair<BackupItem, Clip>> {
    val s = _state.value
    val owners = ExportPlan.fileOwners(s)
    return backupFiles().mapNotNull { i -> owners[i.path]?.takeIf { it.id in ids && !s.phoneOnly(it) }?.let { i to it } }
}

/**
 * Puts right what a move that was cut short left: a file that is on the phone after all isn't in the cloud only. (A file is
 * noted as being in the cloud only just before it is deleted, so at worst it is on both sides, never on none.) Another file
 * that took the name meanwhile never takes the place of the one in the cloud: an imported one gets a name of its own.
 */
internal fun Library.settleCloud() { if (settleFiles()) adoptImported() }

/** As [settleCloud]; true when an imported file was given another name and is to be listed. */
internal fun Library.settleFiles(): Boolean = synchronized(swapLock) {
    val rows = _state.value.cloudFiles
    if (rows.isEmpty()) return@synchronized false
    val all = runCatching { backupFiles() }.getOrElse { return@synchronized false }
    val both = all.filter { it.path in rows }
    if (both.isEmpty()) return@synchronized false
    val (back, others) = both.partition { i -> rows.getValue(i.path).let { r -> i.size == r.bytes && runCatching { ElgigantenCloud.md5(i.open()) }.getOrNull() == r.md5 } }
    val taken = all.mapTo(HashSet()) { it.path.lowercase() }.apply { rows.keys.forEach { add(it.lowercase()) } }
    var named = 0
    for (o in others) if ('/' in o.path) {
        val dir = o.path.substringBeforeLast('/'); val leaf = o.path.substringAfterLast('/')
        val stem = leaf.substringBeforeLast('.'); val ext = leaf.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        val free = generateSequence(1) { it + 1 }.map { "$stem ($it)$ext" }.first { "$dir/$it".lowercase() !in taken }
        runCatching { DocumentsContract.renameDocument(ctx.contentResolver, fileUri(o.path)!!, free)!! }
            .onSuccess { taken += "$dir/$free".lowercase(); named++ }.onFailure { AppLog.w("${AppLog.name(leaf)} couldn't be given another name: ${it.message}") }
    }
    if (back.isNotEmpty()) {
        val names = back.map { it.path }
        synchronized(lock) {
            tx { AppDb.sliced(names) { store.deleteCloudOnly(it) } }
            _state.update { it.copy(cloudFiles = it.cloudFiles - names.toSet()) }
        }
        rescan()
        AppLog.i("%,d file(s) were on the phone after all".format(back.size))
    }
    named > 0
}

/** The size and date of the document at [uri] now; null when it isn't there. */
private fun Library.facts(uri: Uri): Pair<Long, Long>? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null }
}.getOrNull()

private class Leaving(val item: BackupItem, val clip: Clip, val line: BackupFileLine)

private fun qualityOf(c: Clip, path: String): Quality? = if (c.copyFile != null) null else Quality.entries.first { it.fileName(c.id) == path }

/** Takes files off the phone that the cloud is known to have. Returns those that are gone: not one that changed meanwhile, or is in use. */
private fun Library.leavePhone(batch: List<Leaving>, folder: String): List<Leaving> {
    // The still picture stays on the phone, so one is made while there is something to make it from.
    for (l in batch) if (l.clip.id !in _state.value.localThumbs) fileUri(l.item.path)?.let { u -> if (l.clip.isImage) makeImageThumb(l.clip.id, u) else makeThumb(l.clip.id, u) }
    return synchronized(swapLock) {
        val s = _state.value
        // Never in the place of another version that is in the cloud only.
        val ready = batch.filter { l -> l.clip.id !in inUse && s.cloudFiles[l.item.path].let { it == null || it.md5 == l.line.md5 } && fileUri(l.item.path)?.let(::facts) == (l.item.size to l.item.modified) }
        val rows = ready.map { l -> CloudOnlyRow(l.item.path, l.clip.id, l.item.size, l.item.modified, l.line.md5!!, folder, l.line.place, l.line.seal!!.md5, s.savedAt[l.clip.id] ?: 0) }
        synchronized(lock) {
            folderMoves++
            tx { store.putCloudOnly(rows) }
            _state.update { it.copy(cloudFiles = it.cloudFiles + rows.associateBy { r -> r.name }) }
        }
        val gone = ready.filter { l ->
            val uri = fileUri(l.item.path)!!
            runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }.getOrDefault(false) || !exists(uri)
        }
        val stuck = (ready - gone.toSet()).map { it.item.path }
        synchronized(lock) {
            tx {
                store.deleteCloudOnly(stuck)
                gone.forEach { l -> qualityOf(l.clip, l.item.path)?.let { store.deleteSavedFile(l.clip.id, it.name) } }
            }
            forgetFiles(gone.map { it.item.path })
            _state.update { st ->
                val q = HashMap(st.qualities); val sizes = HashMap(st.sizes)
                for (l in gone) {
                    val id = l.clip.id
                    qualityOf(l.clip, l.item.path)?.let { was -> (q[id].orEmpty() - was).let { if (it.isEmpty()) q.remove(id) else q[id] = it } }
                    sizes[id]?.let { it - l.item.size }?.let { if (it > 0) sizes[id] = it else sizes.remove(id) }
                }
                st.copy(qualities = q, sizes = sizes, cloudFiles = st.cloudFiles - stuck.toSet(), duplicates = findDuplicates())
            }
        }
        if (gone.isNotEmpty()) prefs.cloudListDue = true
        gone
    }
}

/**
 * Moves the files of the clips [ids] to the cloud: what isn't there yet is sent, and a file is deleted from the phone only
 * once the cloud's own listing names its very checksum. An edited file goes up as itself. What is there already leaves
 * first, so room is made early; cut short anywhere, it goes on from where it is. [sent] is told of each file sent. [first]:
 * sends what is saved meanwhile, between two files.
 */
internal fun Library.moveToCloud(cloud: ElgigantenCloud, ids: Set<String>, check: () -> Unit, sent: (Long) -> Unit, pause: (Int) -> Long = { 2000L * it }, first: NewFirst? = null, progress: (String) -> Unit): CloudMoved {
    val crypt = requireNotNull(cloud.crypt) { "Set a password for ${ElgigantenCloud.NAME} first." }
    settleCloud()
    val sums = md5Notes()
    // Everything that is here now: what was waiting before keeps its place behind the move.
    first?.begin(backupFiles(), sums)
    val sender = CloudSender(cloud, check, seals(cloud), pause).with(first)
    val other = _state.value.cloudFiles
    val (blocked, files) = filesOf(ids).partition { it.first.path in other }
    val items = files.map { it.first }
    val clips = (files + blocked).associate { it.first.path to it.second }
    val (lines, unread) = readSums(items, sums, check, null, crypt, sender.between, progress)
    val byPath = items.associateBy { it.path }
    val placed = lines.map { it.copy(place = CloudLayout.clip(it.path, it.seal!!.sha256).removePrefix("${CloudLayout.CLIPS}/")) }
    progress("Looking in ${ElgigantenCloud.NAME}")
    val have = if (placed.isEmpty()) emptyMap() else sender.held(placed.map { it.place })
    val (there, rest) = placed.partition { sender.confirmed(it, have[it.place]) }
    var freed = 0L
    var n = 0
    val left = clips.values.mapTo(HashSet()) { it.id }
    fun take(part: List<BackupFileLine>) {
        noteInCloud(cloud, part.map { byPath.getValue(it.path) }, part.map { it.path }, all = false)
        for (batch in part.chunked(BATCH)) {
            check()
            progress(stepText("Removing from the phone", n + 1, files.size))
            val gone = leavePhone(batch.map { Leaving(byPath.getValue(it.path), clips.getValue(it.path), it) }, cloud.folder)
            n += batch.size
            freed += gone.sumOf { it.item.size }
            // A clip saved in two qualities has left once both have.
            val s = _state.value
            val done = gone.map { it.clip.id }.filter { it in s.cloudOnly }
            left -= done.toSet()
            dropTasks(CloudTask.MOVE, done)
        }
    }
    take(there)
    val failed = ArrayList(unread)
    blocked.mapTo(failed) { FileFailed(it.first.path, "Another version is in your cloud only") }
    val total = rest.sumOf { it.bytes }
    var before = 0; var bytes = 0L
    for (part in portions(rest)) {
        check()
        sender.part = SendPart(before, bytes, rest.size, total)
        val r = sender.send(part.map { byPath.getValue(it.path) }, part, {}, sent, progress)
        before += part.size; bytes += part.sumOf { it.bytes }
        failed += r.failed
        failed += r.ok.filter { it.path !in r.sure }.map { FileFailed(it.path, "The cloud names no checksum") }
        take(r.ok.filter { it.path in r.sure })
    }
    // (A clip with its edited copies is one, as it is wherever they are counted.)
    val all = clips.values.toSet(); val stayed = all.filter { it.id in left }
    val open = tiles(stayed.filter { it.id in inUse }, all); val went = tiles(all) - tiles(stayed, all)
    AppLog.i("Moved to ${ElgigantenCloud.NAME}: %,d of %,d clip(s), %s freed, %,d file(s) sent, %,d in use, %,d failed".format(went, tiles(all), Format.size(freed), rest.size, open, failed.size))
    return CloudMoved(went, freed, tiles(stayed, all), open, failed.firstOrNull()?.why)
}

/** [lines] in parts of so many files and bytes, each sent and taken off the phone before the next. */
internal fun portions(lines: List<BackupFileLine>, files: Int = 200, bytes: Long = 2L shl 30): List<List<BackupFileLine>> {
    val out = ArrayList<List<BackupFileLine>>()
    var part = ArrayList<BackupFileLine>(); var size = 0L
    for (l in lines) {
        if (part.isNotEmpty() && (part.size >= files || size + l.bytes > bytes)) { out += part; part = ArrayList(); size = 0 }
        part += l; size += l.bytes
    }
    if (part.isNotEmpty()) out += part
    return out
}

private const val BATCH = 25
/** Left free on the phone. */
private const val SPARE = 200L shl 20

/** Brings the files of [ids] back from the cloud, each whole or not at all. With [stay] they stay on the phone from now on. */
internal fun Library.fetchFromCloud(cloud: ElgigantenCloud, ids: Set<String>, stay: Boolean, check: () -> Unit, pause: (Int) -> Long = { 2000L * it }, came: (Long) -> Unit = {}, progress: (String) -> Unit): CloudFetched {
    settleCloud()
    val rows = _state.value.cloudFiles.values.filter { it.clip in ids }.sortedBy { it.name }
    val total = rows.sumOf { it.bytes }
    if (rows.isNotEmpty() && ctx.filesDir.usableSpace < total + SPARE) throw IllegalStateException("${Format.size(total)} needed, ${Format.size(ctx.filesDir.usableSpace)} free.")
    val clips = HashSet<String>()
    val failed = ArrayList<FileFailed>()
    var bytes = 0L; var before = 0L; var row = 0; var cut: IOException? = null
    for ((i, r) in rows.withIndex()) {
        check()
        var shown = ""
        fun tell(got: Long) = stepText("Downloading to the phone", i + 1, rows.size, before + got, total).let { if (it != shown) { shown = it; progress(it) } }
        tell(0)
        val at = cloud.at(r.folder)
        if (fileUri(r.name)?.let(::exists) == true) {
            failed += FileFailed(r.name, "Another version is on the phone")
            dropTasks(CloudTask.FETCH, listOf(r.clip))
            before += r.bytes
            continue
        }
        try {
            CloudSender(at, check, pause = pause).insist { bringBack(at, r) { got -> check(); tell(got) } }
            // As it is on the phone now, it is in the cloud: nothing to send again. Noted at once, or it would be said to wait until the last one is here.
            if (r.folder == cloud.folder) runCatching { fileUri(r.name)?.let(::facts)?.let { (size, date) -> noteInCloud(cloud, listOf(BackupItem(r.name, size, date) { error("Only noted") }), listOf(r.name), all = false) } }
            bytes += r.bytes; row = 0
            came(r.bytes)
            clips += r.clip
            if (stay) setStay(listOf(r.clip), Stay.PHONE)
        } catch (e: IOException) {
            check()
            failed += FileFailed(r.name, if (e is CloudRefused) (if (e.code == 404) "Not in the cloud" else "Refused (HTTP ${e.code})") else e.message ?: "Not fetched")
            // No connection: it is fetched when there is one.
            if (e is CloudRefused || e.message == DIFFERENT) { row = 0; dropTasks(CloudTask.FETCH, listOf(r.clip)) } else { cut = e; if (++row >= 4) break }
        }
        before += r.bytes
        if (_state.value.cloudFiles.values.none { it.clip == r.clip }) dropTasks(CloudTask.FETCH, listOf(r.clip))
    }
    if (clips.isNotEmpty()) { prefs.cloudListDue = true; measure() }
    val back = tiles(_state.value.clips.filter { it.id in clips })
    AppLog.i("Back from ${ElgigantenCloud.NAME}: %,d clip(s), %s, %,d failed".format(back, Format.size(bytes), failed.size))
    cut?.let { throw CloudCut(it) }
    return CloudFetched(back, bytes, failed)
}

private const val DIFFERENT = "It arrived different"

/** Writes [r] from the cloud to [out] and makes sure that it is the file that left. Returns its SHA-256. */
internal fun readCloudFile(cloud: ElgigantenCloud, r: CloudOnlyRow, out: java.io.OutputStream, got: (Long) -> Unit): String {
    val md5 = java.security.MessageDigest.getInstance("MD5"); val sha = java.security.MessageDigest.getInstance("SHA-256")
    cloud.at(r.folder).download("${ElgigantenCloud.FILES}/${r.place}", java.security.DigestOutputStream(java.security.DigestOutputStream(out, md5), sha), got)
    if (md5.hex() != r.md5) throw IOException(DIFFERENT)
    return sha.hex()
}

private fun Library.bringBack(cloud: ElgigantenCloud, r: CloudOnlyRow, got: (Long) -> Unit) {
    val resolver = ctx.contentResolver
    val dir = (if ('/' in r.name) importedDir(create = true, ImportFolders.of(r.name).orEmpty()) else folder()) ?: error("Choose a save folder first")
    val leaf = r.name.substringAfterLast('/')
    dir.findFile("$leaf.part")?.delete()
    val part = dir.createFile("application/octet-stream", "$leaf.part")?.uri ?: error("The save folder can't be written to")
    try {
        val sha = (resolver.openOutputStream(part, "wt") ?: error("The save folder can't be written to")).use { readCloudFile(cloud, r, it, got) }
        synchronized(swapLock) {
            if (fileUri(r.name)?.let(::exists) == true) error("There is another file of that name")
            DocumentsContract.renameDocument(resolver, part, leaf) ?: error("The file can't be named")
            recordFile(r.name, r.bytes, sha)
            val q = Quality.entries.firstOrNull { it.fileName(r.clip) == r.name }
            synchronized(lock) {
                val now = System.currentTimeMillis()
                folderMoves++
                tx {
                    if (q != null) store.putSaved(listOf(SavedRow(r.clip, q.name, if (r.at > 0) r.at else now)))
                    store.deleteCloudOnly(listOf(r.name))
                }
                _state.update { s ->
                    s.copy(cloudFiles = s.cloudFiles - r.name, qualities = if (q == null) s.qualities else s.qualities + (r.clip to (s.qualities[r.clip].orEmpty() + q)),
                        sizes = s.sizes + (r.clip to (s.sizes[r.clip] ?: 0L) + r.bytes), cloudSeen = s.cloudSeen?.plus(r.clip))
                }
            }
        }
    } catch (e: Throwable) { runCatching { DocumentsContract.deleteDocument(resolver, part) }; throw e }
}

/**
 * Moves every version the cloud has of the saved files [names] to the account's trash. Not of one that is on the phone or
 * named by the library (again), and not the file an edit that stays was made from. Returns how many went.
 */
internal fun Library.trashInCloud(cloud: ElgigantenCloud, names: Set<String>, check: () -> Unit, pause: (Int) -> Long = { 2000L * it }, progress: (String) -> Unit): Int {
    val go = names.filter { n -> n !in _state.value.cloudFiles && fileUri(n)?.let(::exists) != true }
    var gone = 0
    if (go.isNotEmpty()) {
        progress("Looking in ${ElgigantenCloud.NAME}")
        val here = backupFiles().associate { it.path to it.size }
        val away = _state.value.cloudFiles
        // The originals of the edits that are still there, on either side.
        val needed = store.edits().filter { e -> (here[e.name] ?: away[e.name]?.bytes) == e.bytes }.mapNotNull { EditRecipe.fromJson(it.recipe) }
        val seals = seals(cloud)
        for (c in listOfNotNull(cloud, cloud.with(null).takeIf { cloud.crypt != null && prefs.cloudPlain > 0 })) {
            val sender = CloudSender(c, check, pause = pause)
            val have = sender.held(go)
            val wanted = go.toSet()
            val places = have.filter { (place, f) ->
                val path = if (c.crypt != null) CloudLayout.clipAt("${CloudLayout.CLIPS}/$place")?.first else BackupFileLine.plain(place)
                path in wanted && needed.none { r -> r.file == path && (if (c.crypt == null) f.md5 == null || f.md5 == r.md5 else seals?.get(r.md5).let { it == null || it.place == place }) }
            }.keys
            for (p in places) { check(); sender.must { c.delete("${ElgigantenCloud.FILES}/$p") }; gone++ }
        }
        AppLog.i("${ElgigantenCloud.NAME}: %,d file(s) of deleted clips moved to its trash".format(gone))
    }
    dropTasks(CloudTask.TRASH, names)
    return gone
}

/** A file that went to the cloud before: its name in the save folder, its checksum and where it was put. */
internal class SentBefore(val name: String, val md5: String, val at: Seals.At)

/** Whether [id], a clip on RedGifs only, may be in the cloud only instead: not one that you asked to save (that goes where you wanted it), or that is never to go there. */
private fun Library.mayBeThere(id: String) = _state.value.stays[id] != Stay.NEVER && id !in queued.value

/**
 * Of the clips on RedGifs only, those whose file went to the cloud before they were taken off the phone, by the clip's ID: HD first. Known from
 * this phone's own notes; whether it is still there, only the cloud can say ([takeFromCloud]). An edit that had taken its clip's place may have gone
 * there under the same name. The whole clip is meant: the file that the edit was made from, or else the only one there is. Where that doesn't
 * tell, the clip comes from RedGifs; one that RedGifs no longer has is taken as the cloud has it, the largest first.
 */
internal fun Library.sentBefore(seals: Seals? = prefs.crypt?.let { Seals(File(ctx.filesDir, "cloud-seals.tsv"), CloudHas.place(prefs.cloudUser, prefs.cloudFolder, it)) }): Map<String, List<SentBefore>> {
    val s = _state.value
    val names = HashMap<String, String>()
    for (id in s.keptOnline) if (mayBeThere(id)) Quality.entries.forEach { names[it.fileName(id)] = id }
    if (names.isEmpty() || seals == null) return emptyMap()
    val origin by lazy { store.edits().filter { it.name in names }.associate { it.name to EditRecipe.fromJson(it.recipe)?.md5 } }
    return seals.all().mapNotNull { (md5, at) -> CloudLayout.clipAt("${CloudLayout.CLIPS}/${at.place}")?.first?.takeIf { it in names }?.let { SentBefore(it, md5, at) } }
        .groupBy { names.getValue(it.name) }.mapValues { (id, all) ->
            val hdFirst = compareBy<SentBefore> { f -> Quality.entries.indexOfFirst { it.fileName(id) == f.name } }
            val byName = all.groupBy { it.name }
            val whole = byName.mapNotNull { (name, l) -> if (name in origin) l.firstOrNull { it.md5 == origin[name] } else l.singleOrNull() }.sortedWith(hdFirst)
            when {
                id in s.dead || s.online[id] == false -> whole + (all - whole.toSet()).sortedWith(hdFirst.thenByDescending { it.at.bytes })
                whole.size == byName.size -> whole
                else -> emptyList()
            }
        }.filterValues { it.isNotEmpty() }
}

/**
 * Clips on RedGifs only that the cloud has from before ([sentBefore]) are in the cloud only from now on: nothing is fetched and sent again, and
 * there is no second version of them there. One the cloud no longer has is forgotten, and comes from RedGifs. Returns how many were looked for.
 */
internal fun Library.takeFromCloud(cloud: ElgigantenCloud, check: () -> Unit, progress: (String) -> Unit): Int {
    val seals = seals(cloud) ?: return 0
    if (sentBefore(seals).isEmpty()) return 0
    // (A file that is on the phone after all counts as saved.)
    rescan()
    val known = sentBefore(seals)
    progress("Looking in ${ElgigantenCloud.NAME}")
    val have = if (known.isEmpty()) emptyMap() else CloudSender(cloud, check).held(known.values.flatten().map { it.at.place })
    val there = known.mapNotNull { (id, l) -> l.firstOrNull { f -> have[f.at.place].let { it != null && it.bytes == f.at.bytes && it.md5 == f.at.md5 } }?.let { id to it } }
    val rows = synchronized(lock) {
        val s = _state.value
        val rows = there.filter { (id, _) -> id in s.keptOnline && mayBeThere(id) }.map { (id, f) ->
            val at = keptSince(id) ?: System.currentTimeMillis()
            CloudOnlyRow(f.name, id, f.at.bytes, at, f.md5, cloud.folder, f.at.place, f.at.md5, at)
        }
        val ids = rows.map { it.clip }
        val dead = ids.filter { it in s.dead }
        tx {
            AppDb.sliced(rows) { store.putCloudOnly(it) }
            // (With what an earlier version left noted of one that was to stay on the phone: it has left it since.)
            AppDb.sliced(ids) { store.deleteOnlineOnly(it); store.deleteFailures(it); store.deleteStays(it) }
        }
        _state.update { st -> st.copy(cloudFiles = st.cloudFiles + rows.associateBy { it.name }, onlineOnly = st.onlineOnly - ids.toSet(), failures = st.failures - ids.toSet(), stays = st.stays - ids.toSet(), savedAt = st.savedAt + rows.associate { it.clip to it.at }) }
        // RedGifs had said that they are gone: the cloud's copy is the only one.
        dead.forEach { setOnline(it, false) }
        rows
    }
    seals.forget((known - there.mapTo(HashSet()) { it.first }).values.flatten().map { it.md5 })
    if (rows.isNotEmpty()) prefs.cloudListDue = true
    AppLog.i("On RedGifs only: %,d clip(s) are in ${ElgigantenCloud.NAME} from before, %,d no longer".format(rows.size, known.size - there.size))
    return maxOf(known.size, 1)
}

/** The files that are only in the cloud and that it hasn't got any more as they were. */
internal fun Library.missingInCloud(cloud: ElgigantenCloud, of: Collection<CloudOnlyRow> = _state.value.cloudFiles.values, check: () -> Unit): List<FileFailed> =
    of.groupBy { it.folder }.flatMap { (folder, rows) ->
        val have = CloudSender(cloud.at(folder), check).held(rows.map { it.place })
        rows.filter { r -> have[r.place].let { it == null || it.bytes != r.bytes || (it.md5 != null && it.md5 != r.seal) } }.map { FileFailed(it.name, "Not in the cloud any more") }
    }

/** The clips that leave the phone by themselves now, and in how many millis there is another one that will; null = none. */
internal fun Library.dueToLeave(now: Long): Pair<Set<String>, Long?> {
    val s = _state.value
    val owners = ExportPlan.fileOwners(s)
    val has = cloudHas()
    val files = backupFiles().mapNotNull { i -> owners[i.path]?.takeIf { it.id !in s.stays && it.copyOf !in s.stays && i.path !in s.cloudFiles && it.id !in inUse && it.id !in s.moving && has.has(i, notes = true) }?.let { it.id to i.modified } }
    val (due, later) = files.groupBy({ it.first }) { it.second }.mapValues { (_, m) -> m.max() + StayOnPhone.ms - now }.entries.partition { it.value <= 0 }
    return due.mapTo(HashSet()) { it.key } to later.minOfOrNull { it.value }?.coerceAtMost(StayOnPhone.ms)
}

/** How long a clip that was just saved is still on the phone when clips are kept in the cloud only; the emulator test shortens it. */
internal object StayOnPhone { @Volatile var ms = 10 * 60_000L }

/** What was asked for and is stopped, or can't be done: forgotten. */
internal fun Library.giveUp(kind: BackupJob.Kind) {
    val what = when (kind) { BackupJob.Kind.Move -> CloudTask.MOVE; BackupJob.Kind.Fetch -> CloudTask.FETCH; BackupJob.Kind.Trash -> CloudTask.TRASH; else -> return }
    dropTasks(what, tasks(what))
}
