package app.redgrab

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

// From an edit back to the clip it was made from.

/**
 * The original of an edited clip that isn't on the phone as such: [clip] under the name [file]. [inPlace]: the edit has
 * taken its place (or it was made smaller). [recipe]: null for copies made before 13.119, which only know their clip.
 */
data class Original(val clip: String, val file: String, val recipe: EditRecipe?, val inPlace: Boolean)

/** What [c] was made from, when there is something to get back; null when [c] is no edit or its original is on the phone. */
fun Library.originalOf(c: Clip): Original? {
    val (uri, q) = localFile(c) ?: return null
    val name = c.copyFile ?: q!!.fileName(c.id)
    val bytes = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: return null
    val r = recipeOf(name, bytes)
    if (r != null && r.file == name) return Original(r.clip, name, r, inPlace = true)
    val id = c.copyOf ?: return null
    if (_state.value.qualities[id]?.isNotEmpty() == true) return null
    val known = r?.takeIf { it.clip == id }
    // An imported clip has no name of its own to look for.
    if (known == null && StillOnline.ownFile(c)) return null
    val file = known?.file ?: Quality.HD.fileName(id)
    return if (fileUri(file)?.let(::exists) == true) null else Original(id, file, known, inPlace = false)
}

/** Puts [from] into the save folder as [path], whole or not at all. */
private fun Library.putFile(path: String, from: File) {
    val dir = (if ('/' in path) importedDir(create = true, ImportFolders.of(path).orEmpty()) else folder()) ?: error("Save folder not available")
    val name = path.substringAfterLast('/')
    val part = dir.createFile("application/octet-stream", "$name.part")?.uri ?: error("The save folder can't be written to")
    try {
        ctx.contentResolver.openOutputStream(part, "wt")!!.use { o -> from.inputStream().use { it.copyTo(o) } }
        DocumentsContract.renameDocument(ctx.contentResolver, part, name) ?: error("The file can't be named")
    } catch (e: Exception) { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, part) }; throw e }
}

/** Keeps the edited file of [c] as a copy of its own, with its settings; its place is then free for the original. */
internal fun Library.editToCopy(c: Clip, o: Original): Clip {
    val r = o.recipe!!
    val (uri, _) = localFile(c) ?: error("The file isn't there")
    val folder = folder() ?: error("Save folder not available")
    val facts = Smaller.probe(ctx, uri)
    val root = c.copyOf ?: c.id
    val (id, wanted) = nextCopyName(root)
    val doc = folder.createFile("video/mp4", wanted) ?: error("Could not create $wanted")
    val size = try { ctx.contentResolver.openOutputStream(doc.uri, "wt")!!.use { out -> ctx.contentResolver.openInputStream(uri)!!.use { it.copyTo(out) } } }
        catch (e: Exception) { runCatching { doc.delete() }; throw e }
    val name = doc.name ?: wanted
    // (The length the site names is rounded: a tenth of a second is no trim.)
    val note = if (r.steps.isEmpty()) "Made smaller" else r.steps.joinToString(" · ") { it.describe((c.duration * 1000).toLong() - 100) }
    makeThumb(id, doc.uri)
    noteEdit(name, size, r)
    val copy = EditCopy(id, root, name, note, System.currentTimeMillis(), facts?.seconds ?: c.duration, c.hasAudio && r.steps.none { it.mute }, facts?.width ?: c.width, facts?.height ?: c.height)
    addCopy(copy)
    return _state.value.clips.first { it.id == id }
}

/**
 * Fetches [o] from the cloud and puts it in its place; false when the cloud hasn't got it. An edit that is in that place
 * becomes a copy first; a file that was only made smaller is replaced.
 */
internal fun Library.originalFromCloud(c: Clip, o: Original, cloud: ElgigantenCloud): Boolean {
    val seals = seals(cloud)
    val sender = CloudSender(cloud, seals = seals)
    val r = o.recipe
    // Without its settings the original is known by its name only: what the cloud has under that is taken, by the cloud's own checksum.
    val place: String; val md5: String?
    if (r != null) { place = sender.find(r) ?: return false; md5 = r.md5 }
    else if (cloud.crypt != null) { place = sender.versions(o.file).firstOrNull()?.first ?: return false; md5 = null } // Encrypted, a damaged one doesn't open.
    else { place = o.file; md5 = sender.sums(listOf(o.file))[o.file] ?: return false }
    val work = File(ctx.cacheDir, "original").apply { deleteRecursively(); mkdirs() }
    try {
        val f = File(work, "original.mp4")
        sender.insist {
            f.outputStream().use { cloud.download("${ElgigantenCloud.FILES}/$place", it) {} }
            if (md5 != null && ElgigantenCloud.md5(f.inputStream()) != md5) throw java.io.IOException("It arrived different")
        }
        if (o.inPlace) {
            if (r!!.steps.isNotEmpty() && !c.isCopy) editToCopy(c, o)
            val name = replaceFile(c, f)
            store.deleteEdit(name)
            if (c.isCopy) Smaller.probe(ctx, Uri.fromFile(f))?.let { p -> updateCopy(c.id) { it.copy(duration = p.seconds, width = p.width, height = p.height) } }
            fileUri(name)?.let { makeThumb(c.id, it) }
            dropPreview(c.id)
        } else putFile(o.file, f)
        return true
    } finally { work.deleteRecursively() }
}

/** Gets the original of the edited clip [c] back: from the cloud, or else from its site. The edit is kept. */
fun MainViewModel.getOriginal(c: Clip) {
    if (gettingOriginal != null) return
    if (storageStatus != null || prefs.storageJob != null) return say("Wait for the move or export to finish.")
    if (BackupJob.current(prefs)?.kind == BackupJob.Kind.Restore) return say("Wait for the restore to finish.")
    gettingOriginal = c.id
    say("Getting the original")
    viewModelScope.launch(Dispatchers.IO) {
        try {
            val o = library.originalOf(c) ?: return@launch say("The original is on the phone.")
            if (!o.inPlace && o.file in library.state.value.cloudFiles) { launch(Dispatchers.Main) { fromCloud(listOf(o.clip)) }; return@launch }
            // From the site's list first: a clip that left the library is listed again.
            suspend fun find(id: String) = if (OnlineSource.of(id) != OnlineSource.RedGifs || StillOnline.ownFile(c)) null else runCatching { withRedGifs(getApplication<Application>()) { it.clip(id) } }.getOrNull()
            fun listed() = library.state.value.clips.firstOrNull { it.id == o.clip }
            fun list(from: Clip?) { if (o.clip in library.state.value.hidden) library.unhide(listOf(o.clip)); if (listed() == null && from != null && '/' !in o.file) library.addExtra(from) }
            val cloud = if (prefs.cloudRefresh == null) false else runCatching {
                library.originalFromCloud(c, o, BackupJob.cloud(prefs)) || (prefs.crypt != null && prefs.cloudPlain > 0 && library.originalFromCloud(c, o, BackupJob.cloud(prefs, encrypted = false)))
            }
                .onFailure { AppLog.w("The original couldn't be fetched from ${ElgigantenCloud.NAME}: ${it.message}") }.getOrDefault(false)
            if (cloud) {
                if (!o.inPlace) {
                    list(find(o.clip) ?: c.copy(id = o.clip, copyOf = null, copyFile = null, copyNote = "", metaEdited = false))
                    if ('/' in o.file) library.adoptImported()
                }
                library.rescan(); library.measure()
                AutoUpload.changed(getApplication<Application>())
                AppLog.i("Original fetched from ${ElgigantenCloud.NAME}")
                return@launch say(if (o.inPlace && o.recipe!!.steps.isNotEmpty() && !c.isCopy) "Original back. The edit is kept as a copy." else "Original back.")
            }
            // Its site: only for a clip that has one, and is still there.
            val there = if ('/' in o.file || (o.inPlace && c.isCopy)) null else find(o.clip) ?: listed()?.takeIf { OnlineSource.of(o.clip) != OnlineSource.RedGifs && it.url(Quality.HD) != null && library.state.value.reach(it) != false }
            if (there == null) return@launch say("The original isn't in the cloud or on its site.")
            if (o.inPlace) {
                library.editToCopy(c, o)
                library.localFile(c)?.first?.let { DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, it) }
                library.store.deleteEdit(o.file)
                library.rescan()
            } else list(there)
            launch(Dispatchers.Main) { say("Downloading the original"); downloadQuality(o.clip, Quality.HD) }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLog.e("Getting the original failed", e)
            say("The original couldn't be put back: ${e.message}")
        } finally { gettingOriginal = null }
    }
}
