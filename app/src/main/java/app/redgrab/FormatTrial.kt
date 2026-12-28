package app.redgrab

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EncoderUtil
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.log10

/**
 * Tries the formats this phone can make on the first seconds of a few saved clips: each encoder at a few sizes, with
 * what came out measured against the original picture. It only measures. The tries are made in the app's cache and
 * deleted again; no saved file is touched.
 *
 * Which format keeps the most picture for its size depends on the phone's own encoders, so the numbers are made here
 * rather than taken from somewhere else.
 */
@OptIn(UnstableApi::class)
object FormatTrial {
    /** What an MP4 file can hold and a phone may be able to make. */
    enum class Codec(val label: String, val mime: String) {
        H264("H.264", MimeTypes.VIDEO_H264), H265("H.265", MimeTypes.VIDEO_H265), AV1("AV1", MimeTypes.VIDEO_AV1), VP9("VP9", MimeTypes.VIDEO_VP9)
    }

    /**
     * Each encoder is asked for these parts of the original's size. What comes out can be larger: Android keeps H.264 and
     * H.265 from going below a quality of its own, so the lines say what was made, not what was asked for. (Up to 13.95
     * each try also carried 400 KB that the library left empty, see [ClipExporter.compact]: 3% of a 12 MB sample.)
     */
    val SHARES = listOf(0.7f, 0.5f, 0.3f)
    const val SECONDS = 12
    const val CLIPS = 3
    /** An encoder that takes longer than this many times the clip's own length is left out of the rest. */
    private const val SLOW = 5
    /** Pictures are compared at this many moments, each no larger than this on its long side. */
    private const val MOMENTS = 5
    private const val LONG_SIDE = 1920

    data class Encoder(val codec: Codec, val name: String, val hardware: Boolean) {
        val label get() = "${codec.label} ${if (hardware) "hardware" else "software"}"
    }

    /** The part of an original that was tried: its picture, how long, what its video takes and in which format. */
    data class Sample(val width: Int, val height: Int, val seconds: Double, val bytes: Long, val format: String)

    /**
     * One try. [bytes]: what came out; [ms]: how long it took; [db]: how close the picture stayed to the original
     * (PSNR in decibels, higher is closer). [note]: why there is no result.
     */
    data class Line(val sample: Int, val encoder: Encoder, val share: Float, val bytes: Long = 0, val ms: Long = 0, val db: Double = 0.0, val note: String? = null)

    data class State(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val encoders: List<Encoder> = emptyList(),
                     val samples: List<Sample> = emptyList(), val lines: List<Line> = emptyList(), val message: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    /** Every video encoder the phone has for the formats above, hardware first within a format. */
    fun encoders(): List<Encoder> = Codec.entries.flatMap { c ->
        runCatching { EncoderUtil.getSupportedEncoders(c.mime).map { Encoder(c, it.name, EncoderUtil.isHardwareAccelerated(it, c.mime)) } }
            .getOrDefault(emptyList()).sortedByDescending { it.hardware }
    }

    /** Mean squared difference of two pictures' brightness, pixel by pixel. */
    fun difference(a: ByteArray, b: ByteArray): Double {
        val n = minOf(a.size, b.size)
        if (n == 0) return 0.0
        var sum = 0L
        for (i in 0 until n) { val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF); sum += d * d }
        return sum.toDouble() / n
    }

    /** PSNR for a mean squared difference: 99 = no difference at all. */
    fun decibels(mse: Double): Double = if (mse <= 0.0) 99.0 else (10 * log10(255.0 * 255.0 / mse)).coerceAtMost(99.0)

    /** The results as plain text, to copy out. No names, addresses or IDs: sizes and measurements only. */
    fun report(s: State, version: String): String = buildString {
        appendLine("RedGrab $version · ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}")
        appendLine("Encoders: " + s.encoders.joinToString(", ") { "${it.label} (${it.name})" }.ifEmpty { "none" })
        s.samples.forEachIndexed { i, x ->
            appendLine("Clip ${i + 1}: ${x.width}×${x.height}, ${x.format}, ${Format.size(x.bytes)} for ${"%.1f".format(x.seconds)} s (${"%.1f".format(x.bytes * 8 / x.seconds / 1_000_000)} Mbit/s)")
            s.lines.filter { it.sample == i }.forEach { l ->
                append("  ${l.encoder.label} at ${(l.share * 100).toInt()}%: ")
                appendLine(l.note ?: "${Format.size(l.bytes)} (${(l.bytes * 100 / x.bytes.coerceAtLeast(1)).toInt()}%), ${"%.1f".format(l.db)} dB, ${"%.1f".format(l.ms / 1000.0)} s")
            }
        }
        s.message?.let { appendLine(it) }
    }.trim()

    fun stop() { job?.cancel() }

    /** Tries the formats on the largest saved videos. */
    @Synchronized fun start(ctx: Context) {
        if (job?.isActive == true) return
        val app = ctx.applicationContext
        val lib = app.library
        job = scope.launch {
            val s = lib.state.value
            val sources = s.originals.asSequence().filter { it.id in s.saved && !it.isImage && it.duration >= 3 }
                .sortedByDescending { s.sizes[it.id] ?: 0L }.mapNotNull { lib.localFile(it)?.first }.take(CLIPS).toList()
            run(app, sources)
        }
    }

    /** The trial itself, on [sources]. Results appear in [state] as they come. */
    suspend fun run(app: Context, sources: List<Uri>, seconds: Int = SECONDS, shares: List<Float> = SHARES) {
        val all = encoders()
        _state.value = State(running = true, encoders = all, total = sources.size * all.size * shares.size)
        val work = File(app.cacheDir, "formats").apply { deleteRecursively(); mkdirs() }
        var message: String? = if (sources.isEmpty()) "No saved video to try" else if (all.isEmpty()) "This phone has no video encoder" else null
        try {
            val slow = HashSet<Encoder>()
            for (uri in sources) {
                val probe = withContext(Dispatchers.IO) { runCatching { probe(app, uri, seconds) }.getOrNull() }
                if (probe == null || probe.bytes <= 0 || probe.windowUs < 500_000) {
                    _state.update { it.copy(total = it.total - all.size * shares.size) }
                    continue
                }
                val index = _state.value.samples.size
                // The moments compared, and for each the original's picture there and one frame to either side:
                // a re-made file can sit a frame off, which would otherwise count as a difference.
                val step = (1_000_000 / probe.fps).toLong().coerceIn(8_000, 200_000)
                val moments = (0 until MOMENTS).map { (probe.windowUs * (2 * it + 1) / (2 * MOMENTS)).coerceAtLeast(step) }
                val originals = withContext(Dispatchers.IO) {
                    moments.map { t -> listOf(t - step, t, t + step).mapNotNull { luma(app, uri, null, it, null) } }
                }
                val size = originals.firstOrNull()?.firstOrNull()
                if (size == null) { _state.update { it.copy(total = it.total - all.size * shares.size) }; continue }
                _state.update { it.copy(samples = it.samples + Sample(size.w, size.h, probe.windowUs / 1e6, probe.bytes, probe.format)) }
                for (enc in all) for (share in shares) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val line = if (enc in slow) Line(index, enc, share, note = "left out: too slow") else {
                        val out = File(work, "try.mp4").apply { delete() }
                        val bps = (probe.bytes * 8 * 1_000_000 / probe.windowUs * share).toInt().coerceAtLeast(100_000)
                        val began = System.nanoTime()
                        val limit = (probe.windowUs / 1000 * SLOW).coerceAtLeast(20_000)
                        val made = withTimeoutOrNull(limit) { runCatching { Codecs.alone { encode(app, uri, enc, bps, probe.windowUs / 1000, out) } } }
                        val ms = (System.nanoTime() - began) / 1_000_000
                        val e = made?.exceptionOrNull()
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        when {
                            made == null -> { slow += enc; Line(index, enc, share, ms = ms, note = "too slow") }
                            e != null -> Line(index, enc, share, note = (e as? ExportException)?.errorCodeName?.removePrefix("ERROR_CODE_")?.lowercase()?.replace('_', ' ') ?: "failed")
                            made.getOrNull() != enc.codec.mime -> Line(index, enc, share, note = "the phone made another format")
                            else -> withContext(Dispatchers.IO) {
                                val mse = moments.indices.mapNotNull { i ->
                                    val mine = luma(app, null, out.path, moments[i], size) ?: return@mapNotNull null
                                    originals[i].minOfOrNull { difference(it.y, mine.y) }
                                }
                                if (mse.isEmpty()) Line(index, enc, share, bytes = out.length(), ms = ms, note = "couldn't be read back")
                                else Line(index, enc, share, out.length(), ms, decibels(mse.average()))
                            }
                        }.also { out.delete() }
                    }
                    _state.update { it.copy(done = it.done + 1, lines = it.lines + line) }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            message = "Stopped"
            throw e
        } catch (e: Exception) {
            AppLog.e("The format trial stopped", e)
            message = "Stopped: ${e.message?.take(80) ?: e.javaClass.simpleName}"
        } finally {
            work.deleteRecursively()
            _state.update { it.copy(running = false, message = message) }
            val s = _state.value
            AppLog.i("Format trial: ${s.encoders.size} encoder(s), ${s.samples.size} clip(s), ${s.lines.count { it.note == null }} of ${s.lines.size} tries measured")
        }
    }

    private class Probe(val format: String, val fps: Float, val windowUs: Long, val bytes: Long)

    /** What the video in the first [seconds] of a file takes, read from the file itself. */
    private fun probe(ctx: Context, uri: Uri, seconds: Int): Probe? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return null
            val f = ex.getTrackFormat(track)
            ex.selectTrack(track)
            val limit = seconds * 1_000_000L
            var bytes = 0L; var last = 0L; var n = 0
            while (true) {
                val t = ex.sampleTime
                if (t < 0 || t >= limit) break
                bytes += ex.sampleSize.coerceAtLeast(0)
                if (t > last) last = t
                n++
                if (!ex.advance()) break
            }
            if (n < 2) return null
            val fps = (n - 1) * 1_000_000f / last.coerceAtLeast(1)
            val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
            return Probe(Codec.entries.firstOrNull { it.mime == mime }?.label ?: mime.removePrefix("video/"), fps.coerceIn(5f, 120f), last + (1_000_000 / fps).toLong(), bytes)
        } finally { ex.release() }
    }

    internal class Luma(val w: Int, val h: Int, val y: ByteArray)

    /** The picture at [us] in a file ([uri] or [path]) as brightness values, no larger than [LONG_SIDE]; brought to [like]'s size when given. */
    internal fun luma(ctx: Context, uri: Uri?, path: String?, us: Long, like: Luma?): Luma? {
        val r = MediaMetadataRetriever()
        try {
            if (uri != null) r.setDataSource(ctx, uri) else r.setDataSource(path)
            return luma(r, us, like)
        } catch (e: Exception) {
            return null
        } finally { runCatching { r.release() } }
    }

    /** The same from a file that is already open in [r], for several pictures of one file. */
    internal fun luma(r: MediaMetadataRetriever, us: Long, like: Luma?): Luma? = try {
        r.getFrameAtTime(us.coerceAtLeast(0), MediaMetadataRetriever.OPTION_CLOSEST)?.let { first ->
            var b = first
            val (w, h) = if (like != null) like.w to like.h else {
                val long = maxOf(b.width, b.height)
                if (long <= LONG_SIDE) b.width to b.height else (b.width * LONG_SIDE / long) to (b.height * LONG_SIDE / long)
            }
            if (b.width != w || b.height != h) b = Bitmap.createScaledBitmap(b, w, h, true).also { if (it !== b) b.recycle() }
            val px = IntArray(w * h)
            b.getPixels(px, 0, w, 0, 0, w, h)
            b.recycle()
            val y = ByteArray(px.size)
            for (i in px.indices) { val p = px[i]; y[i] = ((77 * (p shr 16 and 0xFF) + 150 * (p shr 8 and 0xFF) + 29 * (p and 0xFF)) shr 8).toByte() }
            Luma(w, h, y)
        }
    } catch (e: Exception) {
        null
    }

    /** Makes the first [lengthMs] of [uri] again with [enc] at [bps], without sound. Returns the format that came out. */
    private suspend fun encode(app: Context, uri: Uri, enc: Encoder, bps: Int, lengthMs: Long, out: File): String? {
        val item = MediaItem.Builder().setUri(uri)
            .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(lengthMs).build()).build()
        val edited = EditedMediaItem.Builder(item).setRemoveAudio(true).build()
        // Transformer wants a thread with a message loop; the conversion itself runs on its own threads.
        return BatteryUse.during(BatteryUse.Kind.Convert, clips = 1, video = true) { withContext(Dispatchers.Main) {
            val transformer = Transformer.Builder(app)
                .setVideoMimeType(enc.codec.mime)
                .setMuxerFactory(ClipExporter.compact())
                .setAssetLoaderFactory(Codecs.loader(app))
                .setEncoderFactory(DefaultEncoderFactory.Builder(app)
                    // This encoder and no other, so that the line says what it measured.
                    .setVideoEncoderSelector { mime -> com.google.common.collect.ImmutableList.copyOf(EncoderUtil.getSupportedEncoders(mime).filter { i: MediaCodecInfo -> i.name == enc.name }) }
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bps).build())
                    .build())
                .build()
            suspendCancellableCoroutine { cont ->
                transformer.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) { cont.resume(result.videoMimeType) }
                    override fun onError(composition: Composition, result: ExportResult, e: ExportException) { cont.resumeWithException(e) }
                })
                // The time limit fires on a timer thread; Transformer only takes calls on the thread it was built on.
                cont.invokeOnCancellation { ClipExporter.onMain { runCatching { transformer.cancel() } } }
                transformer.start(edited, out.path)
            }
        } }
    }
}
