package app.redgrab

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Makes a small copy of a saved clip for the grid previews: a few seconds long, about 360
 * pixels on its short side, no sound. A grid tile is far smaller than a full-HD picture, so
 * playing the original means decoding roughly ten times more than the tile can show; with these
 * copies a screenful of previews costs about as much as one HD clip did.
 *
 * Copies live in the app's private storage (files/previews), not in the save folder, and can be
 * cleared at any time: a clip without one simply plays from its own file as before. They are
 * made one at a time, in the background, for the clips that come up on screen (or for the whole
 * library when asked), and not in battery saver. Nothing leaves the phone.
 */
@OptIn(UnstableApi::class)
object PreviewMaker {
    /** Length of a preview loop. */
    const val LENGTH_MS = 6_000L
    /** The short side of the small picture, in pixels. */
    const val SHORT_SIDE = 360
    /** What a preview copy costs to decode next to a full-HD stream (360×640 against 1080×1920). */
    const val COST = 0.12f
    /** While copies are being made, this much decoding is left free for the conversion (in full-HD streams). */
    const val RESERVE = 1.5f
    private const val URGENT_MAX = 40
    private const val GIVE_UP_AFTER = 6
    /** After that many failures in a row nothing is made for this long; then it goes on. */
    private const val PAUSE_MS = 5 * 60_000L
    /** A clip whose copy failed in the phone's decoder or encoder gets this many tries until the app restarts. */
    private const val TRIES = 2
    /** The decoder or encoder couldn't be started at all: what happens when the previews hold what the phone has (see [Codecs]). */
    private val REFUSED = setOf(ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODER_INIT_FAILED)
    /** The decoder or encoder couldn't be had, or gave up on the way: seen in bursts while clips play and save (the app's log, 2026-12), so not taken as the clip's fault at once. */
    private val CODEC_FAILURES = setOf(ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FAILED,
        ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FAILED)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default +
        kotlinx.coroutines.CoroutineExceptionHandler { _, e -> AppLog.e("Preview copies stopped", e) })
    private class Job(val clip: Clip, val source: Uri, val onScreen: Boolean)
    private val lock = Any()
    /** Clips that came up on screen: the newest is made first, since that is what you are looking at. */
    private val urgent = ArrayDeque<Job>()
    /** "Make all": in library order, whenever nothing on screen is waiting. */
    private val bulk = ArrayDeque<Job>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** Waiting or being made, so a clip isn't queued twice. */
    private val pending = HashSet<String>()
    /** Couldn't be made (odd format, unreadable, or out of tries): not tried again until the app restarts. */
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val tries = ConcurrentHashMap<String, Int>()
    @Volatile private var failuresInARow = 0
    /** Several failed in a row: nothing is made before this moment (on the clock that counts since the phone started). */
    @Volatile private var pausedUntil = 0L

    private fun paused() = android.os.SystemClock.elapsedRealtime() < pausedUntil

    /** Every clip gets its tries again, as after a restart of the app (the tests share one start, and their sample clips share names). */
    internal fun forget() { failed.clear(); tries.clear(); failuresInARow = 0; pausedUntil = 0 }

    /** Where the making of copies stands, in numbers (for the tests' reports). */
    internal fun standing(): String = "${pending.size} waiting, ${failed.size} given up, $failuresInARow failed in a row, ${if (paused()) "paused" else "not paused"}"

    /** Whether a clip that failed with Transformer's [errorCode] is tried again later, given how many tries it has had ([triesSoFar], this one included). */
    internal fun triedAgain(errorCode: Int?, triesSoFar: Int): Boolean = errorCode in CODEC_FAILURES && triesSoFar < TRIES

    /** Whether a copy that failed with Transformer's [errorCode] is made once more at once, with the previews stopped. */
    internal fun refused(errorCode: Int?): Boolean = errorCode in REFUSED

    /** What stopped a copy, for the log: Transformer's name for it, what the phone's decoder or encoder said itself, then which one it was and how it was set up. */
    internal fun why(e: Throwable?, full: Boolean = true): String {
        if (e == null) return "took too long"
        val parts = ArrayList<String>()
        if (e is ExportException) parts += e.errorCodeName
        var c: Throwable? = if (e is ExportException) e.cause else e
        var depth = 0
        while (c != null && depth++ < 3) {
            val codec = (c as? android.media.MediaCodec.CodecException)?.let {
                " (code 0x${Integer.toHexString(it.errorCode)}, ${if (it.isTransient) "transient" else "not transient"}, ${if (it.isRecoverable) "recoverable" else "not recoverable"}, ${it.diagnosticInfo})"
            }.orEmpty()
            parts += c.javaClass.simpleName + (c.message?.let { ": " + it.take(200) } ?: "") + codec
            c = c.cause
        }
        if (full && e is ExportException) e.message?.let { parts += it.take(900) }
        return parts.joinToString("; ")
    }
    private var started = false

    private val _waiting = MutableStateFlow(0)
    /** How many clips are waiting for their copy (for the progress line in Settings). */
    val waiting: StateFlow<Int> = _waiting

    /** Where a preview loop starts in a clip of [durationMs]: a little way in for longer clips, so it isn't the intro. */
    fun startMs(durationMs: Long): Long = if (durationMs > 2 * LENGTH_MS) (durationMs * 15 / 100).coerceAtMost(5_000) else 0

    /** The height to scale to so that the short side becomes [SHORT_SIDE] (never larger than the original). */
    fun targetHeight(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return SHORT_SIDE
        val h = if (width < height) SHORT_SIDE.toLong() * height / width else SHORT_SIDE.toLong()
        // Encoders want even sizes.
        return (h.toInt().coerceAtMost(height) / 2 * 2).coerceAtLeast(2)
    }

    /**
     * Asks for a copy of [clip] to be made from its saved file [source], unless there is one, it
     * is queued, or it failed before. [onScreen] = it is showing now and goes ahead of the rest.
     */
    fun request(ctx: Context, clip: Clip, source: Uri, onScreen: Boolean = true): Boolean {
        val lib = ctx.library
        if (!lib.prefs.previewCopies || clip.isImage || paused()) return false
        if (clip.id in lib.state.value.localPreviews || clip.id in failed) return false
        synchronized(lock) {
            if (!pending.add(clip.id)) return false
            if (onScreen) {
                urgent.addFirst(Job(clip, source, true))
                // Clips scrolled past long ago aren't worth the battery; they are asked for again when they next show.
                while (urgent.size > URGENT_MAX) pending -= urgent.removeLast().clip.id
            } else bulk.addLast(Job(clip, source, false))
            _waiting.value = pending.size
            if (!started) { started = true; scope.launch { work(ctx.applicationContext) } }
        }
        wake.trySend(Unit)
        return true
    }

    /** Queues every saved clip that has no copy yet. Returns how many were added. */
    fun requestAll(ctx: Context): Int {
        val lib = ctx.library
        val s = lib.state.value
        var n = 0
        for (c in s.clips) {
            if (c.isImage || c.id !in s.saved || c.id in s.localPreviews) continue
            val (uri, local) = lib.previewSource(c, allowStream = false, verify = false) ?: continue
            if (!local) continue
            if (request(ctx, c, uri, onScreen = false)) n++
        }
        return n
    }

    /** Drops everything that is waiting (the one being made finishes). */
    fun cancel() = synchronized(lock) {
        (urgent + bulk).forEach { pending -= it.clip.id }
        urgent.clear(); bulk.clear()
        _waiting.value = pending.size
    }

    private fun next(): Job? = synchronized(lock) { urgent.removeFirstOrNull() ?: bulk.removeFirstOrNull() }

    private suspend fun work(app: Context) {
        val lib = app.library
        // Half-made copies left by a run that was cut short.
        runCatching { lib.previewFile("x").parentFile?.listFiles()?.filter { it.name.endsWith(".tmp") }?.forEach { it.delete() } }
        // Previews are stopped for the copies: from the first one the phone refused until nothing is waiting.
        var alone = false
        while (true) {
            val job = next() ?: run { if (alone) { alone = false; Codecs.leave() }; wake.receive(); null } ?: continue
            val clip = job.clip
            try {
                val saving = app.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
                if (!lib.prefs.previewCopies || saving || clip.id in lib.state.value.localPreviews || paused()) continue
                // Two minutes is far more than a few seconds of small video needs; a stuck conversion is abandoned.
                var result = withTimeoutOrNull(120_000) { runCatching { make(app, clip, job.source) } }
                val first = result?.exceptionOrNull()
                val playing = Codecs.previews.get()
                if (!alone && playing > 0 && refused((first as? ExportException)?.errorCode)) {
                    File(lib.previewFile(clip.id).path + ".tmp").delete()
                    // Not on screen (just saved, or one of "make all"): the previews you are looking at aren't stopped for it.
                    // It is made when it next shows.
                    if (!job.onScreen) { AppLog.i("Preview copy for ${clip.id} put off, $playing previews were playing: ${why(first, full = false)}"); continue }
                    alone = true
                    Codecs.enter()
                    result = withTimeoutOrNull(120_000) { runCatching { make(app, clip, job.source) } }
                    if (result?.isSuccess == true) AppLog.i("Preview copy for ${clip.id} made with the previews stopped ($playing were playing): ${why(first, full = false)}")
                }
                if (result?.isSuccess == true) { failuresInARow = 0; lib.notePreview(clip.id); continue }
                File(lib.previewFile(clip.id).path + ".tmp").delete()
                val e = result?.exceptionOrNull()
                if (e is kotlinx.coroutines.CancellationException) throw e
                // The phone's decoder or encoder (previews and the player use them too): the clip gets another try when it next shows.
                val code = (e as? ExportException)?.errorCode
                if (!triedAgain(code, tries.merge(clip.id, 1, Int::plus) ?: 1)) failed += clip.id
                AppLog.w("No preview copy for ${clip.id} (previews ${if (alone) "stopped, $playing were playing before" else "playing: $playing"}): ${why(e)}")
                if (++failuresInARow >= GIVE_UP_AFTER) {
                    // A burst, not the end of it: in the app's log most copies before and after such a run were made.
                    failuresInARow = 0
                    pausedUntil = android.os.SystemClock.elapsedRealtime() + PAUSE_MS
                    AppLog.w("$GIVE_UP_AFTER preview copies in a row failed; none are made for ${PAUSE_MS / 60_000} minutes")
                    cancel()
                } else if (code in CODEC_FAILURES) delay(3_000)
            } finally {
                synchronized(lock) { pending -= clip.id; _waiting.value = pending.size }
            }
        }
    }

    /** Converts one clip. Throws when the phone can't read or convert it. */
    private suspend fun make(app: Context, clip: Clip, source: Uri) = BatteryUse.during(BatteryUse.Kind.Previews, clips = 1, video = true) {
        val lib = app.library
        // The file itself says how long and how large it is (sites don't always).
        var durationMs = (clip.duration * 1000).toLong()
        var w = clip.width
        var h = clip.height
        withContext(Dispatchers.IO) {
            runCatching {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(app, source)
                    fun num(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0L
                    num(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION).takeIf { it > 0 }?.let { durationMs = it }
                    val fw = num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
                    val fh = num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
                    if (fw > 0 && fh > 0) {
                        val turned = num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt() % 180 != 0
                        w = if (turned) fh else fw
                        h = if (turned) fw else fh
                    }
                } finally { r.release() }
            }
        }
        val out = lib.previewFile(clip.id)
        val tmp = File(out.path + ".tmp")
        out.parentFile?.mkdirs()
        tmp.delete()

        val start = startMs(durationMs)
        val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start)
            // Only cut the end when the clip really is longer than a loop.
            .apply { if (durationMs > start + LENGTH_MS) setEndPositionMs(start + LENGTH_MS) }.build()
        val item = MediaItem.Builder().setUri(source).setClippingConfiguration(clipping).build()
        val edited = EditedMediaItem.Builder(item)
            .setRemoveAudio(true)
            .setEffects(Effects(emptyList(), listOf(FrameDropEffect.createDefaultFrameDropEffect(30f), Presentation.createForHeight(targetHeight(w, h)))))
            .build()

        // Transformer wants a thread with a message loop; the conversion itself runs on its own threads.
        withContext(Dispatchers.Main) {
            val transformer = Transformer.Builder(app)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setMuxerFactory(ClipExporter.compact())
                .setAssetLoaderFactory(Codecs.loader(app))
                .setEncoderFactory(DefaultEncoderFactory.Builder(app)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(450_000).build()).build())
                .build()
            suspendCancellableCoroutine { cont ->
                transformer.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) { cont.resume(Unit) }
                    override fun onError(composition: Composition, result: ExportResult, e: ExportException) { cont.resumeWithException(e) }
                })
                // The time limit fires on a timer thread; Transformer only takes calls on the thread it was built on.
                cont.invokeOnCancellation { ClipExporter.onMain { runCatching { transformer.cancel() } } }
                transformer.start(edited, tmp.path)
            }
        }
        if (tmp.length() < 1_000 || !tmp.renameTo(out)) { tmp.delete(); throw java.io.IOException("the copy came out empty") }
    }
}
