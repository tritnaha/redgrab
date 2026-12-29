package app.redgrab

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// Syncing, selecting, downloading and deleting. Part of MainViewModel, kept in a file of its own.

internal fun MainViewModel.powerSave(): Boolean =
    getApplication<Application>().getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true

internal fun MainViewModel.isOnline(): Boolean {
    val cm = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java) ?: return true
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
    return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

internal fun MainViewModel.watchNetwork() {
    val cm = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java) ?: return
    offline = !isOnline()
    val cb = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) { offline = false }
        override fun onLost(network: android.net.Network) { offline = !isOnline() }
    }
    if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) netCallback = cb
}

internal fun MainViewModel.refreshPartialInfo() {
    val parts = runCatching { library.partials() }.getOrDefault(emptyList())
    partialInfo = parts.size to parts.sumOf { it.size }
}

fun MainViewModel.onResume() {
    signedIn = prefs.signedIn
    if (signedIn) needsSignIn = false
    sessionState = Session.state(prefs)
    sessionText = Session.describe(prefs)
    // A session that has run out is renewed out of sight; only if that fails are you asked to sign in.
    if (sessionState == Session.State.Expired || sessionState == Session.State.ExpiringSoon) keepSessionAlive()
    verifyNeeded = prefs.pendingVerification != null
    redditUser = if (prefs.redditRefresh != null) prefs.redditUser ?: "" else null
    readBackups()
    findBackupLeftovers()
}

/** Syncs with RedGifs: a quick one that fetches what is new, or with [full] everything again. */
fun MainViewModel.refresh(quiet: Boolean = false, full: Boolean = false) {
    if (!prefs.signedIn) {
        say("Sign in first (Settings → Account).")
        return
    }
    if (offline && !isOnline()) {
        if (!quiet) say("You're offline. Everything saved still works; syncing needs a connection.")
        return
    }
    viewModelScope.launch {
        // What a delete still has to take out of your account goes first: the sync then reads the account as it should be.
        withContext(Dispatchers.IO) { runCatching { unlistOnRedGifs() } }
        library.refresh(full, asked = !quiet).also { sessionState = Session.state(prefs); sessionText = Session.describe(prefs) }.onSuccess {
            needsSignIn = false; AutoCollect.wake(getApplication())
            val s = state.value
            // Auto-sync: anything new in the collections you marked gets downloaded right away.
            val pending = library.pendingWatched()
            // As every download of many clips: on Wi-Fi only, unless mobile data is allowed.
            if (pending.isNotEmpty() && hasFolder && DownloadWorker.start(getApplication(), pending, wifiOnly = !mobileData)) {
                say("Synced. Saving ${pending.size} clip(s) from your synced collections.")
            } else if (!quiet) say("Synced: ${s.originals.size} clips, ${s.newCount} not saved")
        }.onFailure { e ->
            if (e is AuthException) needsSignIn = true
            if (e is VerificationRequiredException) { prefs.pendingVerification = e.subject; verifyNeeded = true }
            say(friendly(e))
        }
    }
}

fun MainViewModel.toggle(id: String) {
    selection = if (id in selection) selection - id else selection + id
}

fun MainViewModel.clearSelection() { selection = emptySet() }

fun MainViewModel.selectAllNew() {
    val s = state.value
    // The same clips the header counts as "to save": removed ones can't be saved.
    selection = s.pending.map { it.id }.toSet()
}

fun MainViewModel.downloadSelected() {
    val s = state.value
    val ids = s.originals.filter { it.id in selection && it.id !in s.saved && s.moving[it.id] != false }.map { it.id }
    selection = emptySet()
    startDownload(ids)
}

/** "Remove from phone, keep on RedGifs" for the selection, or for every saved clip that is on RedGifs too: asked first. Not where clips are kept in the cloud only. */
fun MainViewModel.offloadSelected() { val s = state.value; askOffload(s.originals.filter { it.id in selection && s.canOffload(it) }) }
fun MainViewModel.offloadAll() { val s = state.value; askOffload(s.originals.filter(s::canOffload)) }
private fun MainViewModel.askOffload(clips: List<Clip>) {
    if (keep == Keep.Cloud) return
    if (!signedIn) return say("Sign in to RedGifs first.")
    if (KeepOnline.progress.value.running) { offloadShown = true; return }
    if (clips.isEmpty()) return say("None of them is in your RedGifs likes or collections.")
    offloadAsk = clips
}
/** "Make smaller" for what is selected, or for every saved video. A run that is under way is shown again. */
fun MainViewModel.makeSmaller(ids: kotlin.collections.Collection<String> = state.value.clips.map { it.id }) {
    if (!Smaller.busy) { Smaller.clear(); Smaller.look(getApplication(), ids) }
    smallerShown = true
}
fun MainViewModel.confirmOffload() {
    val clips = offloadAsk ?: return
    offloadAsk = null
    selection = emptySet()
    offloadShown = true
    KeepOnline.start(getApplication(), clips.map { it.id })
}

/** How much of what is played from the sites is kept for replays. A smaller size takes effect at once. */
fun MainViewModel.changeStreamCache(mb: Int) {
    prefs.streamCacheMb = mb
    streamCacheMb = mb
    viewModelScope.launch(Dispatchers.IO) { getApplication<android.app.Application>().streamCache.resize(mb * 1024L * 1024L) }
}
fun MainViewModel.clearStreamCache(done: () -> Unit) {
    viewModelScope.launch(Dispatchers.IO) { getApplication<android.app.Application>().streamCache.clear(); withContext(Dispatchers.Main) { done() } }
}

/** "Save all": everything the header counts as "to save". Asking by hand gives clips whose downloads had given up another go. */
fun MainViewModel.downloadAllNew() {
    val ids = state.value.pending.map { it.id }
    viewModelScope.launch(Dispatchers.IO) {
        library.clearFailures(ids)
        withContext(Dispatchers.Main) { startDownload(ids) }
    }
}

/** Tries the failed downloads again, with a fresh set of attempts. */
fun MainViewModel.retryFailed(ids: kotlin.collections.Collection<String> = state.value.failed) {
    val list = ids.filter { it !in state.value.saved }
    if (list.isEmpty()) return say("Nothing to retry.")
    viewModelScope.launch(Dispatchers.IO) {
        library.clearFailures(list)
        withContext(Dispatchers.Main) { startDownload(list) }
    }
}

fun MainViewModel.resumeDownload() {
    if (!DownloadWorker.resume(getApplication())) say("Nothing to resume.")
    else if (prefs.downloadOwn.isNotEmpty() && CloudFill.wifiOnly(prefs) && !DownloadWorker.networkOk(getApplication(), wifiOnly = true)) say("Waiting for Wi-Fi")
}

fun MainViewModel.clearDownloadQueue() = DownloadWorker.clear(getApplication())

/**
 * "Don't save": sets clips aside so they are not counted, downloaded or retried again. They
 * stay in the library under "Removed", where "Check again" brings them back.
 */
fun MainViewModel.skip(ids: kotlin.collections.Collection<String>) {
    val set = ids.toSet()
    if (set.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) {
        library.setQueue(library.readQueue().filter { it.substringBefore(' ') !in set })
        set.forEach { library.markFailed(it, Library.SKIPPED, dead = true); library.dropPartial(it) }
        AppLog.i("${set.size} unsaved clip(s) set aside; they won't be downloaded")
    }
}

/** Everything that is waiting to be saved: stops what is running, empties the queue and sets all of it aside. */
fun MainViewModel.skipPending() {
    val s = state.value
    val ids = s.pending.map { it.id }
    DownloadWorker.stop(getApplication())
    DownloadWorker.clear(getApplication())
    skip(ids)
    if (ids.isNotEmpty()) say("%,d set aside. Find them under Removed.".format(ids.size))
}

fun MainViewModel.download(id: String) = startDownload(listOf(id))

/** Download the selection in a specific quality (SD only when asked for explicitly). */
fun MainViewModel.downloadSelectedAs(q: Quality) {
    val s = state.value
    val items = s.originals.filter { it.id in selection && q !in (s.qualities[it.id] ?: emptySet()) }.map { "${it.id} ${q.name}" }
    selection = emptySet()
    startDownload(items)
}

/** Save a specific quality of a clip (e.g. HD when only SD is saved). */
fun MainViewModel.downloadQuality(id: String, q: Quality) = startDownload(listOf("$id ${q.name}"))

/** Starts deleting the given clips; if any have edited copies, the user picks which copies go too. */
fun MainViewModel.requestDelete(ids: kotlin.collections.Collection<String>) {
    val byId = state.value.clips.associateBy { it.id }
    val picked = ids.mapNotNull(byId::get)
    val originals = picked.filter { !it.isCopy }
    val pickedCopies = picked.filter { it.isCopy }
    // Copies of the originals that weren't selected themselves: ask about these.
    val related = library.copiesOf(originals.map { it.id }).filter { c -> pickedCopies.none { it.id == c.id } }
    deleteInCloud = false
    deleteRequest = DeleteRequest(originals, pickedCopies + related, pickedCopies.map { it.id }.toSet())
    player = null
}

fun MainViewModel.toggleDeleteCopy(id: String) {
    val r = deleteRequest ?: return
    deleteRequest = r.copy(selectedCopies = if (id in r.selectedCopies) r.selectedCopies - id else r.selectedCopies + id)
}

fun MainViewModel.cancelDelete() { deleteRequest = null }

/**
 * Deletes what the delete screen lists: the clips' files, the ticked copies, the clips' places in collections made in
 * the app, and (for clips your RedGifs account lists) their like and their places in your collections there.
 */
fun MainViewModel.confirmDelete() {
    val r = deleteRequest ?: return
    deleteRequest = null
    selection = emptySet()
    val inCloud = deleteInCloud && cloudSignedIn
    val s = state.value
    viewModelScope.launch(Dispatchers.IO) {
        val ids = r.originals.map { it.id }
        // (Their names, before the library forgets them.)
        val names = if (!inCloud) emptyList() else (r.originals + r.copies.filter { it.id in r.selectedCopies })
            .flatMap { c -> c.copyFile?.let(::listOf) ?: Quality.entries.map { q -> q.fileName(c.id) } }
        queueUnlist(ids)
        val n = runCatching { library.finishDelete(ids, r.selectedCopies) }
            .onFailure { AppLog.e("Delete failed", it) }.getOrDefault(0)
        val kept = r.copies.size - r.selectedCopies.size
        if (names.isNotEmpty()) { library.askTrash(names); AutoUpload.changed(getApplication(), 0) }
        say((if (n == 0 && ids.any { it in s.cloudOnly }) "Deleted ${counted(ids.size, "clip")}" else "Deleted $n file(s)") + (if (kept > 0) " · kept $kept edited cop${if (kept == 1) "y" else "ies"}" else ""))
        unlistOnRedGifs(report = true)
    }
}

/** How long "Deleted · Undo" stays up, and how long a delete can be undone: that, and a moment more. */
internal const val UNDO_SHOWN_MS = 8_000L
private const val UNDO_MS = UNDO_SHOWN_MS + 1_500L
private val pendingLock = Any()

/**
 * Deletes saved clips at once, with a way back. They leave the library now (every list, their like and their
 * collections with them), and their edited copies with them; the files, the places in collections, and the like and the
 * collections on RedGifs go only when the time to undo is over, so "Undo" brings everything back as it was.
 * If the app is closed before that, the delete is finished at the next start ([finishPendingDeletes]).
 */
fun MainViewModel.deleteWithUndo(clips: List<Clip>) {
    val ids = clips.filter { !it.isCopy && state.value.has(it.id) }.map { it.id }.distinct()
    if (ids.isEmpty()) return
    if (storageStatus != null) return say("Wait for the move or export to finish.")
    collecting = null
    player = null
    selection = selection - ids.toSet()
    viewModelScope.launch(Dispatchers.IO) {
        val copies = library.copyIdsOf(ids)
        synchronized(pendingLock) { prefs.pendingDelete = (prefs.pendingDelete + ids).distinct() }
        library.setAside(ids + copies)
        val what = if (ids.size == 1) "Deleted" else "Deleted %,d clips".format(ids.size)
        say(what + if (copies.isEmpty()) "" else " and %,d edited cop%s".format(copies.size, if (copies.size == 1) "y" else "ies"), "Undo", UNDO_SHOWN_MS) { undoDelete(ids) }
        kotlinx.coroutines.delay(UNDO_MS)
        finishPendingDeletes(ids)
    }
}

private fun MainViewModel.undoDelete(ids: List<String>) {
    viewModelScope.launch(Dispatchers.IO) {
        // Only what hasn't been finished meanwhile can come back.
        val back = synchronized(pendingLock) { ids.filter { it in prefs.pendingDelete }.also { prefs.pendingDelete = prefs.pendingDelete - it.toSet() } }
        if (back.isEmpty()) return@launch
        library.unhide(back + library.copyIdsOf(back)); AutoCollect.wake(getApplication())
        say(if (back.size == 1) "Restored" else "Restored %,d clips".format(back.size))
    }
}

/** Finishes deletes whose time to undo is over: [ids], or everything left over from before the app was closed. Off the main thread. */
internal suspend fun MainViewModel.finishPendingDeletes(ids: List<String>? = null) {
    val due = synchronized(pendingLock) {
        val pending = prefs.pendingDelete
        (ids?.filter { it in pending } ?: pending).also {
            // Noted before they leave the list of deletes to finish: closed in between, the app still knows RedGifs has them.
            queueUnlist(it)
            prefs.pendingDelete = pending - it.toSet()
        }
    }
    if (due.isNotEmpty()) runCatching { library.finishDelete(due) }.onFailure { AppLog.e("Delete failed", it) }
    unlistOnRedGifs(report = due.isNotEmpty())
}

/** Notes the clips among [ids] that your RedGifs account lists: they are taken out of it by [unlistOnRedGifs]. */
private fun MainViewModel.queueUnlist(ids: List<String>) {
    val mine = library.listedClips(ids).filter { it.liked || it.colIds.isNotEmpty() }.map { it.id }
    if (mine.isNotEmpty()) synchronized(pendingLock) { prefs.pendingUnlist = (prefs.pendingUnlist + mine).distinct() }
}

private val unlistMutex = kotlinx.coroutines.sync.Mutex()

/**
 * Takes deleted clips out of your RedGifs account: out of your likes, and out of your collections there, as the
 * site's own pages do. A clip that is out of both no longer needs hiding. What couldn't be reached (signed out, no
 * connection) is tried again at the next start and before the next sync; what RedGifs refuses is left as it is
 * there, and the clip stays hidden here. [report]: say so when something is still liked.
 */
internal suspend fun MainViewModel.unlistOnRedGifs(report: Boolean = false) = unlistMutex.withLock {
    val hidden = state.value.hidden
    // One that was brought back since ("Hidden clips" in Settings) is wanted: it is left alone.
    val ids = synchronized(pendingLock) { prefs.pendingUnlist.filter { it in hidden }.also { prefs.pendingUnlist = it } }
    // Signed out: they wait until you are signed in again.
    if (ids.isEmpty() || !prefs.signedIn) return@withLock
    val app = getApplication<Application>()
    val mine = library.listedClips(ids)
    val later = HashSet<String>()
    var refused = 0
    // A refusal that trying again won't change: the request itself isn't accepted.
    fun final(e: Throwable) = e is HttpException && e.code in 400..499 && e.code != 408 && e.code != 429
    fun failed(e: Throwable, clips: List<String>, what: String) {
        if (final(e)) refused += clips.size else later += clips
        AppLog.w("Could not $what on RedGifs: ${e.message}")
    }
    val cols = state.value.collections.associateBy { it.id }
    for (rg in mine.flatMap { it.colIds }.distinct()) {
        val inIt = mine.filter { rg in it.colIds }.map { it.id }
        val col = cols[rg] ?: RgCollection(rg, "")
        runCatching { withRedGifs(app) { it.removeFromCollection(rg, inIt) } }
            .onSuccess { library.noteOutOfCollection(inIt, col); AppLog.i("Deleted here: ${inIt.size} clip(s) taken out of the RedGifs collection ${AppLog.name(col.name)}") }
            .onFailure { failed(it, inIt, "take ${inIt.size} deleted clip(s) out of a collection") }
        kotlinx.coroutines.delay(250)
    }
    val unliked = ArrayList<String>()
    val liked = mine.filter { it.liked }.map { it.id }
    for ((i, id) in liked.withIndex()) {
        val e = runCatching { withRedGifs(app) { it.unlike(id) } }.exceptionOrNull()
        if (e == null) unliked += id else failed(e, listOf(id), "unlike a deleted clip")
        // Signed out or no connection: the rest would fail the same way, each after a wait.
        if (e != null && !final(e)) { later += liked.drop(i + 1); break }
        kotlinx.coroutines.delay(250)
    }
    if (unliked.isNotEmpty()) { library.noteUnliked(unliked); AppLog.i("Deleted here: ${unliked.size} clip(s) unliked on RedGifs") }
    library.forgetUnlisted(ids)
    // Out of the account: nothing would list them again, so they need no hiding. (Their files are gone already.)
    val still = library.listedClips(ids).mapTo(HashSet()) { it.id }
    library.unhide(ids.filter { it !in still })
    synchronized(pendingLock) { prefs.pendingUnlist = prefs.pendingUnlist.filter { it !in ids || it in later } }
    if (report && (later.isNotEmpty() || refused > 0)) say(if (refused > 0) "RedGifs refused the unlike" else "Not unliked on RedGifs yet")
}

fun MainViewModel.unhide(ids: List<String>) { viewModelScope.launch(Dispatchers.IO) { library.unhide(ids) } }

/** Marks a collection (or [Library.WATCH_LIKES]) to be kept in sync; new clips in it download automatically. */
fun MainViewModel.setWatched(key: String, on: Boolean) {
    viewModelScope.launch(Dispatchers.IO) {
        library.setWatched(key, on)
        if (on) {
            val pending = library.pendingWatched()
            withContext(Dispatchers.Main) {
                when {
                    pending.isEmpty() -> say("Syncing on. Everything in it is already saved.")
                    !hasFolder -> say("Syncing on. Choose a save folder (Settings) to start saving.")
                    DownloadWorker.start(getApplication(), pending, wifiOnly = !mobileData) -> say("Syncing on. Saving ${pending.size} clip(s).")
                    else -> say("Syncing on. The clips are saved after the current download.")
                }
            }
        }
    }
}

fun MainViewModel.openCollection(key: String) = browse(Facet(Facet.Kind.Collection, key))

fun MainViewModel.changeAutoSyncHours(h: Int) { prefs.autoSyncHours = h; autoSyncHours = h; SyncWorker.schedule(getApplication()) }

fun MainViewModel.clearPartials() {
    viewModelScope.launch(Dispatchers.IO) {
        val freed = library.cleanPartials(all = true)
        refreshPartialInfo()
        say(if (freed > 0) "Removed partial downloads (${Format.size(freed)} freed)" else "No partial downloads to remove")
    }
}

fun MainViewModel.verificationHandled() { verifyNeeded = false }

/** RedGifs' human check is still to be done. */
val MainViewModel.checkWaiting: Boolean get() = prefs.pendingVerification != null

/** Opens the check again (it is shown once by itself; this is for coming back to it). */
fun MainViewModel.openCheck() { verifyNeeded = prefs.pendingVerification != null }
