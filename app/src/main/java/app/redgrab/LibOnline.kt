package app.redgrab

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

// Clips that are kept online only: in the library and in your RedGifs collections, played from the site (through the
// play cache, [StreamCache]) and with no file on the phone unless one is asked for by hand.

/** Whether [c] can be kept online only: a RedGifs video. (Pictures and other sites' clips are saved to the phone.) */
fun canKeepOnline(c: Clip) = !c.isCopy && !c.imported && !c.isImage && OnlineSource.of(c.id) == OnlineSource.RedGifs && !OnlineSource.keepsOwnFile(c)

/**
 * Whether a saved clip's file can be taken off the phone while the clip stays online: a RedGifs video that is in your
 * likes or one of your RedGifs collections, that its site isn't known to have removed, and that isn't to stay on the phone.
 */
fun LibraryState.canOffload(c: Clip) = canKeepOnline(c) && c.id in saved && !phoneOnly(c) && (c.liked || c.colIds.isNotEmpty()) && c.id !in dead && online[c.id] != false

/** Marks clips as kept online only. One that has a file on the phone is left as it is. */
fun Library.keepOnline(ids: kotlin.collections.Collection<String>) = synchronized(lock) {
    val now = System.currentTimeMillis()
    val set = ids.filterTo(HashSet()) { it !in _state.value.saved }
    if (set.isEmpty()) return@synchronized
    tx { AppDb.sliced(set) { part -> store.putOnlineOnly(part.map { OnlineOnlyRow(it, now) }) } }
    _state.update { it.copy(onlineOnly = it.onlineOnly + set) }
}

/**
 * Takes a clip's files off the phone and keeps it online only. Its place in the library, its likes and collections and
 * its still picture stay. Returns the bytes freed, or -1 if a file couldn't be removed (then nothing else changes for it).
 */
fun Library.offload(id: String): Long {
    val freed = _state.value.sizes[id] ?: 0L
    val gone = ArrayList<Quality>()
    var stuck = false
    for (q in Quality.entries) {
        fileUri("$id${q.suffix}.part")?.takeIf(::exists)?.let { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
        val uri = fileUri(q.fileName(id))?.takeIf(::exists)
        if (uri == null) { gone += q; continue }
        if (runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }.getOrDefault(false)) gone += q else stuck = true
    }
    synchronized(lock) {
        tx {
            gone.forEach { store.deleteSavedFile(id, it.name) }
            if (!stuck) store.putOnlineOnly(listOf(OnlineOnlyRow(id, System.currentTimeMillis())))
            // "Phone and cloud" was said of a clip that is on the phone.
            if (!stuck && _state.value.stays[id] == Stay.PHONE) store.deleteStays(listOf(id))
        }
        forgetFiles(gone.map { it.fileName(id) })
        _state.update { s ->
            val left = (s.qualities[id] ?: emptySet()) - gone.toSet()
            s.copy(
                qualities = if (left.isEmpty()) s.qualities - id else s.qualities + (id to left),
                partial = s.partial - id,
                onlineOnly = if (stuck) s.onlineOnly else s.onlineOnly + id,
                sizes = if (stuck) s.sizes else s.sizes - id,
                stays = if (stuck || s.stays[id] != Stay.PHONE) s.stays else s.stays - id,
                duplicates = findDuplicates(),
            )
        }
    }
    return if (stuck) -1 else freed
}

/** Whether the file is a video that plays: it has a picture track and a length. */
internal fun playableVideo(ctx: Context, uri: Uri): Boolean = runCatching {
    val r = android.media.MediaMetadataRetriever()
    try {
        r.setDataSource(ctx, uri)
        val hasVideo = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        val dur = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        hasVideo && dur > 0
    } finally { r.release() }
}.getOrDefault(false)

/**
 * An online-only clip its site no longer has: if the play cache still holds all of it, that copy is written to the save
 * folder and is the clip's saved file from then on (HD if that is what was watched, else SD). Returns the quality kept,
 * or null when nothing could be kept (the cache has only a part of it, or there is no save folder).
 */
fun Library.rescue(id: String, cache: StreamCache = ctx.streamCache): Quality? {
    val s = _state.value
    if (id !in s.onlineOnly || id in s.saved) return null
    val q = listOf(Quality.HD, Quality.SD).firstOrNull { cache.whole(StreamCache.key(id, it)) != null } ?: return null
    val folder = folder() ?: return null
    val resolver = ctx.contentResolver
    val target = q.fileName(id)
    val partName = "$id${q.suffix}.part"
    fileUri(partName)?.takeIf(::exists)?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
    val part = folder.createFile("application/octet-stream", partName)?.uri ?: return null
    return try {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val size = (resolver.openOutputStream(part, "wt") ?: error("The save folder can't be written to")).use { out ->
            cache.copyTo(StreamCache.key(id, q), java.security.DigestOutputStream(out, md))
        }
        val renamed = DocumentsContract.renameDocument(resolver, part, target) ?: error("Could not rename the file")
        val saved = fileUri(target)?.takeIf(::exists) ?: renamed
        if (!playableVideo(ctx, saved)) {
            runCatching { DocumentsContract.deleteDocument(resolver, saved) }
            error("The cached copy isn't a playable video")
        }
        recordFile(target, size, md.digest().joinToString("") { "%02x".format(it) })
        makeThumb(id, saved)
        markSaved(id, q)
        _state.update { it.copy(sizes = it.sizes + (id to size)) }
        AppLog.i("$id is gone from its site: its cached copy (${Format.size(size)}) is kept as the saved file")
        q
    } catch (e: Exception) {
        fileUri(partName)?.takeIf(::exists)?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
        AppLog.w("$id is gone from its site and its cached copy couldn't be kept: ${e.message}")
        null
    }
}

/** A clip's site said just now that the clip is gone. If it is kept online only, what the play cache has of it is kept. */
fun Library.goneOnline(id: String): Quality? {
    val s = _state.value
    if (id !in s.onlineOnly || id in s.saved) return null
    setOnline(id, false)
    return rescue(id)
}

/**
 * Online-only clips that are about to leave the library because a sync no longer found them in your likes or
 * collections ([listed] = what it found). Those whose whole file is in the play cache are asked about: one the site
 * has removed keeps its cached copy as its saved file (and so stays); one that is still there was taken out by you.
 */
suspend fun Library.rescueLeaving(listed: Set<String>, http: OkHttpClient) {
    val s = _state.value
    val cache = ctx.streamCache
    val leaving = s.originals.filter { c ->
        c.id in s.onlineOnly && c.id !in s.saved && c.id !in listed && canKeepOnline(c) &&
            Quality.entries.any { cache.whole(StreamCache.key(c.id, it)) != null }
    }
    for (c in leaving) {
        val answer = runCatching { StillOnline.ask(ctx, http, c) }.getOrDefault(StillOnline.Answer.Unknown)
        if (answer == StillOnline.Answer.Gone) goneOnline(c.id)
        delay(StillOnline.PAUSE_MS)
    }
}

/** Takes saved clips off the phone, one at a time, each only after its site has said it still has the clip. */
object KeepOnline {
    data class Progress(
        val running: Boolean = false, val done: Int = 0, val total: Int = 0,
        /** Taken off the phone, and what that freed. */
        val removed: Int = 0, val freed: Long = 0,
        /** Left on the phone: the site no longer has them, or couldn't say. */
        val kept: Int = 0, val message: String? = null,
    )

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    fun stop() { job?.cancel() }
    fun clear() { if (job?.isActive != true) _progress.value = Progress() }

    /**
     * Each of [ids] that can be kept online ([canOffload]) is asked about on RedGifs; one that is there loses its file and
     * is kept online only. One that is gone, or that couldn't be asked about, keeps its file. What is done stays done when
     * the run is stopped or the app ends.
     */
    @Synchronized fun start(ctx: Context, ids: kotlin.collections.Collection<String>) {
        if (job?.isActive == true) return
        val app = ctx.applicationContext
        val lib = app.library
        // In the mode "In my cloud only" the clip would be fetched again at once ([CloudFill]).
        if (lib.prefs.keep == Keep.Cloud) return
        val want = ids.toSet()
        job = scope.launch {
            val todo = lib.state.value.let { s -> s.originals.filter { it.id in want && s.canOffload(it) } }
            _progress.value = Progress(running = true, total = todo.size)
            val http = StillOnline.clientForTests ?: RedGifsApi.clientFor(app.userAgent)
            var message: String? = null
            try {
                for (c in todo) {
                    ensureActive()
                    var removed = false
                    var freed = 0L
                    try {
                        when (StillOnline.ask(app, http, c)) {
                            StillOnline.Answer.There -> {
                                // The mode changed while RedGifs was asked: nothing leaves this way any more.
                                if (lib.prefs.keep == Keep.Cloud) break
                                lib.setOnline(c.id, true)
                                freed = lib.offload(c.id)
                                removed = freed >= 0
                            }
                            StillOnline.Answer.Gone -> lib.setOnline(c.id, false)
                            StillOnline.Answer.Unknown -> Unit
                        }
                        delay(StillOnline.PAUSE_MS)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        when {
                            DownloadWorker.isNetworkError(e) -> { message = "No connection"; break }
                            e is AuthException -> { message = "Sign in to RedGifs first"; break }
                            e is VerificationRequiredException || e is SiteBlockedException -> { message = "RedGifs wants a human check"; break }
                            e is HttpException && e.code == 429 -> { message = "RedGifs says try later"; break }
                            else -> AppLog.w("${c.id}: couldn't be asked about on RedGifs, its file stays: ${DownloadWorker.reasonFor(e, "RedGifs")}")
                        }
                    }
                    _progress.update {
                        it.copy(done = it.done + 1, removed = it.removed + if (removed) 1 else 0, freed = it.freed + freed.coerceAtLeast(0),
                            kept = it.kept + if (removed) 0 else 1)
                    }
                }
            } finally {
                val p = _progress.value
                AppLog.i("On RedGifs only: ${p.removed} of ${p.total} clip(s) taken off the phone (${Format.size(p.freed)}), ${p.kept} left on it" +
                    (message?.let { " ($it)" } ?: ""))
                _progress.value = p.copy(running = false, message = message)
            }
        }
    }
}
