package app.redgrab

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Colour looks, like a phone gallery editor's filters. */
enum class Look(val label: String) { None("Original"), Mono("B&W"), Noir("Noir"), Sepia("Sepia"), Vintage("Vintage"), Vivid("Vivid"), Warm("Warm"), Cool("Cool"), Faded("Faded") }

/** Picture adjustments. Brightness/contrast -1..1, saturation -100..100, rotation in degrees (0/90/180/270). */
data class Adjust(val look: Look = Look.None, val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f,
                  val rotation: Int = 0, val mirror: Boolean = false) {
    val isIdentity get() = this == Adjust()
}

/** What the editor asks for. Times in milliseconds, relative to the source clip. */
data class EditParams(val startMs: Long, val endMs: Long, val fadeInMs: Long, val fadeOutMs: Long, val mute: Boolean,
                      val adjust: Adjust = Adjust(), val crop: CropRect = CropRect()) {
    val lengthMs get() = endMs - startMs

    /** Short human description, stored with copies (e.g. "Trim 0:03–0:12 · fade in/out · muted"). */
    fun describe(sourceMs: Long): String = buildList {
        if (startMs > 0 || endMs < sourceMs) add("Trim ${Format.duration(startMs / 1000.0)}–${Format.duration(endMs / 1000.0)}")
        when {
            fadeInMs > 0 && fadeOutMs > 0 -> add("fade in/out")
            fadeInMs > 0 -> add("fade in")
            fadeOutMs > 0 -> add("fade out")
        }
        if (mute) add("muted")
        if (adjust.look != Look.None) add(adjust.look.label)
        if (adjust.brightness != 0f || adjust.contrast != 0f || adjust.saturation != 0f) add("adjusted")
        if (adjust.rotation != 0) add("rotated ${adjust.rotation}°")
        if (adjust.mirror) add("mirrored")
        if (!crop.isFull) add("cropped")
    }.joinToString(" · ").ifEmpty { "Re-encoded copy" }
}

/**
 * Re-encodes a clip on the phone with Media3 Transformer: trim, fade video to/from black,
 * fade or remove audio. Nothing leaves the device.
 */
@OptIn(UnstableApi::class)
object ClipExporter {

    /** Runs the export into a temp file in the app's cache and returns it. [onProgress] gets 0..100. */
    suspend fun export(ctx: Context, src: Uri, p: EditParams, onProgress: (Int) -> Unit): File =
        File(ctx.cacheDir, "edit").apply { mkdirs(); listFiles()?.forEach { it.delete() } }.resolve("out.mp4").also { export(ctx, src, p, it, onProgress) }

    /** Makes an edited file again from [base], the file it was made from: the same edits in the same order. The result is beside [base]. */
    suspend fun remake(ctx: Context, base: File, r: EditRecipe, onProgress: (Int) -> Unit): File {
        var src = base
        r.steps.forEachIndexed { i, p ->
            val out = File(base.parentFile, "step$i.mp4").apply { delete() }
            export(ctx, Uri.fromFile(src), p, out, onProgress)
            if (src != base) src.delete()
            src = out
        }
        return src
    }

    private suspend fun export(ctx: Context, src: Uri, p: EditParams, out: File, onProgress: (Int) -> Unit) = coroutineScope {
        val lengthUs = p.lengthMs * 1000

        val item = MediaItem.Builder().setUri(src)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(p.startMs).setEndPositionMs(p.endMs).build()
            ).build()
        // Cut to the frame after turning and mirroring: the frame is drawn on the picture as it is shown.
        val video = pictureEffects(p.adjust) + cropEffects(p.crop) +
            (if (p.fadeInMs > 0 || p.fadeOutMs > 0) listOf(FadeToBlack(lengthUs, p.fadeInMs * 1000, p.fadeOutMs * 1000)) else emptyList())
        val audio: List<AudioProcessor> =
            if (!p.mute && (p.fadeInMs > 0 || p.fadeOutMs > 0)) listOf(AudioFade(lengthUs, p.fadeInMs * 1000, p.fadeOutMs * 1000)) else emptyList()
        val edited = EditedMediaItem.Builder(item)
            .setRemoveAudio(p.mute)
            .setEffects(Effects(audio, video))
            .build()

        run(ctx, edited, out, onProgress)
    }

    /** How much of a clip's opening [hideOpening] covers: the first frame and a few past it. */
    const val OPENING_MS = 200L
    private const val PLACEHOLDER_PX = 640
    private const val BLUR_SHORT_PX = 48

    /**
     * [frame] blurred until nothing in it can be made out, as the tiles are in SFW mode: what stands in for a clip's opening.
     * Worked out on a small copy (the blur spreads over [Blur.SHARE] of its shorter side) and stretched back up.
     */
    fun blurred(frame: android.graphics.Bitmap): android.graphics.Bitmap {
        val k = BLUR_SHORT_PX.toFloat() / minOf(frame.width, frame.height)
        val w = Math.round(frame.width * k).coerceIn(1, 16 * BLUR_SHORT_PX)
        val h = Math.round(frame.height * k).coerceIn(1, 16 * BLUR_SHORT_PX)
        val small = android.graphics.Bitmap.createScaledBitmap(frame.copy(android.graphics.Bitmap.Config.ARGB_8888, false), w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        val soft = android.graphics.Bitmap.createBitmap(Blur.gaussian(px, w, h, BLUR_SHORT_PX * Blur.SHARE), w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val up = PLACEHOLDER_PX.toFloat() / maxOf(w, h)
        return android.graphics.Bitmap.createScaledBitmap(soft, Math.round(w * up).coerceAtLeast(1), Math.round(h * up).coerceAtLeast(1), true)
    }

    /** The picture a video opens on, as it is shown (turned as its file says), small. */
    private fun openingFrame(src: File, firstUs: Long): android.graphics.Bitmap {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(src.path)
            return r.getScaledFrameAtTime(firstUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 256)
                ?: r.getScaledFrameAtTime(-1, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 256)
                ?: error("No picture in the file")
        } finally { runCatching { r.release() } }
    }

    /**
     * A copy of [src] in [out] whose opening shows the clip's own first picture [blurred] instead of the clip, and the
     * rest untouched, so the picture a chat makes for the clip gives nothing away while the clip plays as it is. Sound is kept.
     *
     * What is known of how that picture is made: the sending WhatsApp makes it from the file. WhatsApp Web and the
     * open-source clients take the frame at the very start. The one version of the Android app whose code could be
     * read (2016) asked Android for the "representative" frame, which for an MP4 is the heaviest of its first 20 key
     * frames. Today's Android app is not known. So the copy is made to give the blurred picture under both rules: a
     * blur takes few bytes, less than any later key frame would, so the copy is written with one key frame only (the
     * opening). [opensOnPlaceholder] checks that it came out so; if not this throws and nothing is sent.
     * Trimming the start inside WhatsApp cuts the blurred opening away.
     *
     * [quick]: the copy is made without encoding the clip again where that can be done ([OpeningSplice]: the blurred
     * picture goes in front of the clip instead of over its opening), and the way described above where it can't or
     * the result doesn't pass its checks. Returns whether the quick way made the copy.
     */
    suspend fun hideOpening(ctx: Context, src: File, out: File, mute: Boolean = false, quick: Boolean = false, onProgress: (Int) -> Unit = {}): Boolean {
        val (firstUs, longSide) = withContext(Dispatchers.IO) { videoStart(src) }
        val picture = withContext(Dispatchers.IO) { blurred(openingFrame(src, firstUs)) }
        if (quick) {
            // It needs the phone's encoder for a moment: the previews stop for it as for any conversion.
            val why = Codecs.alone { BatteryUse.during(BatteryUse.Kind.Convert) { withContext(Dispatchers.IO) { runCatching {
                OpeningSplice.make(src, out, picture, mute)
                if (!opensOnPlaceholder(out)) error("the copy does not open on the blurred picture")
                if (!followsTheClip(src, out)) error("the copy doesn't show the clip after its opening")
                if (mute && hasSound(out)) error("the copy still has sound")
            }.exceptionOrNull() } } }
            if (why == null) { BatteryUse.did(BatteryUse.Kind.Convert); onProgress(100); return true }
            if (why is kotlinx.coroutines.CancellationException) throw why
            out.delete()
            val said = "Blurred copy not made the quick way (${why.message ?: why.javaClass.simpleName}); the whole clip is encoded"
            if (why is OpeningSplice.NotThisWay) AppLog.i(said) else AppLog.w(said)
        }
        // The picture is stretched over the whole frame, a little past its edges.
        val scale = longSide * 1.05f / maxOf(picture.width, picture.height)
        val cover = androidx.media3.effect.OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(
            androidx.media3.effect.BitmapOverlay.createStaticBitmapOverlay(picture, androidx.media3.effect.StaticOverlaySettings.Builder().setScale(scale, scale).build())))
        val opening = androidx.media3.effect.TimestampWrapper(cover, 0, firstUs + OPENING_MS * 1000)
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(src))).setRemoveAudio(mute).setEffects(Effects(emptyList(), listOf(opening))).build()
        out.delete()
        coroutineScope { run(ctx, edited, out, onProgress, oneKeyFrame = true) }
        if (!withContext(Dispatchers.IO) { opensOnPlaceholder(out) }) { out.delete(); error("the copy does not open on the blurred picture") }
        if (mute && withContext(Dispatchers.IO) { hasSound(out) }) { out.delete(); error("the copy still has sound") }
        return false
    }

    /**
     * Whether [copy], made by [OpeningSplice] from [src], shows what [src] shows once its blurred opening is over: the
     * same picture of the clip, a little way in, is taken from both and compared. Decoding the copy up to there goes
     * through the place where the clip begins, so a decoder that doesn't take up the clip's own settings there gives
     * another picture, or none. (Android makes these pictures with its own decoder, not the phone maker's.)
     */
    fun followsTheClip(src: File, copy: File): Boolean {
        // A picture that is in the file, so that both are asked for exactly the same one.
        val ex = android.media.MediaExtractor()
        val (firstUs, atUs) = try {
            ex.setDataSource(src.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return false
            ex.selectTrack(track)
            val first = ex.sampleTime
            var at = first
            var seen = 0
            while (ex.advance() && ex.sampleTime >= 0 && seen++ < 45) { at = ex.sampleTime; if (at - first >= 800_000) break }
            first to at
        } catch (e: Exception) { return false } finally { ex.release() }
        if (atUs <= firstUs) return false
        fun picture(f: File, us: Long): android.graphics.Bitmap? {
            val r = android.media.MediaMetadataRetriever()
            return try { r.setDataSource(f.path); r.getScaledFrameAtTime(us, android.media.MediaMetadataRetriever.OPTION_CLOSEST, 192, 192) }
            catch (e: Exception) { null } finally { runCatching { r.release() } }
        }
        val a = picture(src, atUs) ?: return false
        val b = picture(copy, atUs - firstUs + OpeningSplice.LEAD_US) ?: return false
        return a.width == b.width && a.height == b.height && pictureDistance(a, b, cells = 48) < 6
    }

    /**
     * Writes [src] to [out] without its sound, and checks that none is left; if some is, this throws and [out] is gone.
     * The picture is copied as it is, sample for sample ([copyPicture]); only where the phone can't put it in an MP4
     * that way is the clip written anew.
     */
    suspend fun removeSound(ctx: Context, src: File, out: File, onProgress: (Int) -> Unit = {}) {
        out.delete()
        val copied = withContext(Dispatchers.IO) {
            runCatching { BatteryUse.during(BatteryUse.Kind.Convert, clips = 1) { copyPicture(src, out) } }.onFailure { out.delete(); AppLog.w("Picture of ${src.name} not copied as it is (${it.message}); written anew") }.isSuccess
        }
        if (!copied) {
            val edited = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(src))).setRemoveAudio(true).build()
            coroutineScope { run(ctx, edited, out, onProgress) }
        }
        if (withContext(Dispatchers.IO) { hasSound(out) }) { out.delete(); error("the copy still has sound") }
    }

    /** The picture track(s) of [src] in a new MP4 [out], every sample as it is in the file: nothing is decoded or encoded. */
    fun copyPicture(src: File, out: File) {
        val ex = android.media.MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        try {
            ex.setDataSource(src.path)
            val tracks = (0 until ex.trackCount).filter { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            require(tracks.isNotEmpty()) { "no picture in the file" }
            muxer = android.media.MediaMuxer(out.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            // A clip filmed turned keeps its turn: the file says by how much, and the copy says the same.
            val first = ex.getTrackFormat(tracks[0])
            if (first.containsKey(android.media.MediaFormat.KEY_ROTATION)) muxer.setOrientationHint(first.getInteger(android.media.MediaFormat.KEY_ROTATION))
            val into = tracks.associateWith { muxer.addTrack(ex.getTrackFormat(it)) }
            tracks.forEach(ex::selectTrack)
            muxer.start()
            var buf = java.nio.ByteBuffer.allocate(1 shl 20)
            val info = android.media.MediaCodec.BufferInfo()
            var written = 0
            while (true) {
                val size = ex.sampleSize
                if (size < 0) break
                if (size > buf.capacity()) buf = java.nio.ByteBuffer.allocate(size.toInt())
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                info.set(0, n, ex.sampleTime, if (ex.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(into.getValue(ex.sampleTrackIndex), buf, info)
                written++
                if (!ex.advance()) break
            }
            require(written > 0) { "no picture in the file" }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            ex.release()
        }
    }

    /** The sizes in bytes of every picture sample of [file], in file order: two files with the same list hold the same picture data. */
    fun pictureSamples(file: File): List<Long> {
        val ex = android.media.MediaExtractor()
        try {
            ex.setDataSource(file.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return emptyList()
            ex.selectTrack(track)
            val out = ArrayList<Long>()
            while (ex.sampleSize >= 0) { out += ex.sampleSize; if (!ex.advance()) break }
            return out
        } finally { ex.release() }
    }

    /** Whether [file] has a sound track. A file that can't be read counts as having one: nothing is called silent unseen. */
    fun hasSound(file: File): Boolean {
        val ex = android.media.MediaExtractor()
        return try {
            ex.setDataSource(file.path)
            (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        } catch (e: Exception) { true } finally { ex.release() }
    }

    /** Bytes of the first key frames of [file]'s video (up to [max]), in order. */
    fun keyFrameSizes(file: File, max: Int = 20): List<Long> {
        val ex = android.media.MediaExtractor()
        try {
            ex.setDataSource(file.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return emptyList()
            ex.selectTrack(track)
            val out = ArrayList<Long>()
            while (out.size < max && ex.sampleTime >= 0) {
                if (ex.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0) out += ex.sampleSize
                if (!ex.advance()) break
            }
            return out
        } finally { ex.release() }
    }

    /**
     * Whether a picture made from [file] is its opening, by both ways of picking the frame: the opening is the
     * heaviest of the first key frames (Android's own rule for the "representative" frame), and what this phone
     * hands out as that frame looks the same as the frame at the very start.
     */
    fun opensOnPlaceholder(file: File): Boolean {
        val sizes = keyFrameSizes(file)
        if (sizes.isEmpty() || sizes.drop(1).any { it >= sizes[0] }) return false
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(file.path)
            val picked = r.getScaledFrameAtTime(-1, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 96, 96) ?: return false
            val first = r.getScaledFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 96, 96) ?: return false
            pictureDistance(picked, first) < 14
        } catch (e: Exception) { false } finally { runCatching { r.release() } }
    }

    /** How far apart two pictures are: the mean difference in brightness over a grid of [cells]×[cells], 0..255. */
    fun pictureDistance(a: android.graphics.Bitmap, b: android.graphics.Bitmap, cells: Int = 12): Int {
        fun grid(src: android.graphics.Bitmap): IntArray {
            val s = android.graphics.Bitmap.createScaledBitmap(src.copy(android.graphics.Bitmap.Config.ARGB_8888, false), cells, cells, true)
            return IntArray(cells * cells) { i -> s.getPixel(i % cells, i / cells).let { p -> ((p shr 16 and 0xFF) * 3 + (p shr 8 and 0xFF) * 6 + (p and 0xFF)) / 10 } }
        }
        val x = grid(a); val y = grid(b)
        return x.indices.sumOf { kotlin.math.abs(x[it] - y[it]) } / x.size
    }

    /** When the video's first frame is shown (microseconds; files cut from a stream don't always start at 0) and its longer side in pixels. */
    private fun videoStart(src: File): Pair<Long, Int> {
        val ex = android.media.MediaExtractor()
        try {
            ex.setDataSource(src.path)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") != true) continue
                ex.selectTrack(i)
                val w = if (f.containsKey(android.media.MediaFormat.KEY_WIDTH)) f.getInteger(android.media.MediaFormat.KEY_WIDTH) else 0
                val h = if (f.containsKey(android.media.MediaFormat.KEY_HEIGHT)) f.getInteger(android.media.MediaFormat.KEY_HEIGHT) else 0
                return ex.sampleTime.coerceIn(0, 60_000_000) to maxOf(w, h, 320)
            }
            error("No video in the file")
        } finally { ex.release() }
    }

    /** [oneKeyFrame]: no key frame after the first is asked for, so the opening is the only frame a picture can be made from without decoding on. */
    private suspend fun run(ctx: Context, edited: EditedMediaItem, out: File, onProgress: (Int) -> Unit, oneKeyFrame: Boolean = false) = Codecs.alone { BatteryUse.during(BatteryUse.Kind.Convert, clips = 1, video = true) { coroutineScope {
        withContext(Dispatchers.Main) {
            val transformer = Transformer.Builder(ctx)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setMuxerFactory(compact())
                .setAssetLoaderFactory(Codecs.loader(ctx))
                .apply {
                    if (oneKeyFrame) setEncoderFactory(androidx.media3.transformer.DefaultEncoderFactory.Builder(ctx)
                        .setRequestedVideoEncoderSettings(androidx.media3.transformer.VideoEncoderSettings.Builder().setiFrameIntervalSeconds(3600f).build()).build())
                }
                .build()
            val ticker = launch {
                val holder = ProgressHolder()
                while (true) {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                    delay(250)
                }
            }
            try {
                suspendCancellableCoroutine { cont ->
                    transformer.addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, result: ExportResult) { cont.resume(Unit) }
                        override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                            cont.resumeWithException(e)
                        }
                    })
                    cont.invokeOnCancellation { onMain { runCatching { transformer.cancel() } } }
                    transformer.start(edited, out.path)
                }
            } finally {
                ticker.cancel()
            }
        }
        onProgress(100)
    } } }

    /**
     * How every video the app makes is written: without the 400 KB the library otherwise keeps free at the start of each
     * file (room for the file's index, so that it could play while still arriving over the web). These files are played
     * from the phone, and a short clip would carry more of nothing than of picture.
     */
    fun compact(): androidx.media3.muxer.Muxer.Factory = androidx.media3.transformer.InAppMp4Muxer.Factory().setAttemptStreamableOutputEnabled(false)

    /** Runs [block] on the main thread: now when already there, otherwise posted. Transformer only takes calls on the thread it was built on. */
    fun onMain(block: () -> Unit) {
        val main = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == main) block() else android.os.Handler(main).post(block)
    }

    /** The effect that keeps [c] of the picture and drops the rest. (The effect counts from the middle, upwards: -1..1.) */
    fun cropEffects(c: CropRect): List<androidx.media3.common.Effect> =
        if (c.isFull) emptyList() else listOf(androidx.media3.effect.Crop(2f * c.left - 1f, 2f * c.right - 1f, 1f - 2f * c.bottom, 1f - 2f * c.top))

    /** A video's picture as it is shown (turned as its file says), in pixels; null when it can't be read. */
    fun pictureSize(ctx: Context, uri: Uri): Pair<Int, Int>? = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            fun n(key: Int) = r.extractMetadata(key)?.toIntOrNull() ?: 0
            val w = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val turned = n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
            if (w <= 0 || h <= 0) null else if (turned) h to w else w to h
        } finally { r.release() }
    }.getOrNull()

    /** Video effects for a look + adjustments; also used for the live preview in the editor. */
    fun pictureEffects(a: Adjust): List<androidx.media3.common.Effect> = buildList {
        when (a.look) {
            Look.None -> {}
            Look.Mono -> add(androidx.media3.effect.RgbFilter.createGrayscaleFilter())
            Look.Noir -> { add(androidx.media3.effect.RgbFilter.createGrayscaleFilter()); add(androidx.media3.effect.Contrast(0.35f)) }
            Look.Sepia -> add(Matrix(sepia(1f)))
            Look.Vintage -> { add(Matrix(sepia(0.55f))); add(androidx.media3.effect.Contrast(-0.12f)); add(androidx.media3.effect.Brightness(0.04f)) }
            Look.Vivid -> { add(hsl(35f)); add(androidx.media3.effect.Contrast(0.12f)) }
            Look.Warm -> add(androidx.media3.effect.RgbAdjustment.Builder().setRedScale(1.08f).setBlueScale(0.86f).build())
            Look.Cool -> add(androidx.media3.effect.RgbAdjustment.Builder().setRedScale(0.88f).setBlueScale(1.1f).build())
            Look.Faded -> { add(hsl(-30f)); add(androidx.media3.effect.Contrast(-0.25f)); add(androidx.media3.effect.Brightness(0.06f)) }
        }
        if (a.brightness != 0f) add(androidx.media3.effect.Brightness(a.brightness))
        if (a.contrast != 0f) add(androidx.media3.effect.Contrast(a.contrast))
        if (a.saturation != 0f) add(hsl(a.saturation))
        if (a.rotation != 0 || a.mirror) add(
            androidx.media3.effect.ScaleAndRotateTransformation.Builder()
                .setRotationDegrees(a.rotation.toFloat()).setScale(if (a.mirror) -1f else 1f, 1f).build()
        )
    }

    private fun hsl(sat: Float) = androidx.media3.effect.HslAdjustment.Builder().adjustSaturation(sat).build()

    /** Sepia blended with the original by [amount] (0..1), as a column-major 4×4 matrix. */
    private fun sepia(amount: Float): FloatArray {
        val s = floatArrayOf(0.393f, 0.349f, 0.272f, 0f, 0.769f, 0.686f, 0.534f, 0f, 0.189f, 0.168f, 0.131f, 0f, 0f, 0f, 0f, 1f)
        val i = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        return FloatArray(16) { k -> i[k] + (s[k] - i[k]) * amount }
    }

    private class Matrix(private val m: FloatArray) : RgbMatrix {
        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean) = m
    }

    private fun gain(tUs: Long, lengthUs: Long, inUs: Long, outUs: Long): Float {
        var g = 1f
        if (inUs > 0 && tUs < inUs) g = minOf(g, tUs.toFloat() / inUs)
        if (outUs > 0 && tUs > lengthUs - outUs) g = minOf(g, (lengthUs - tUs).toFloat() / outUs)
        return g.coerceIn(0f, 1f)
    }

    /** Video fade: scales RGB toward black at the start and end. */
    private class FadeToBlack(private val lengthUs: Long, private val inUs: Long, private val outUs: Long) : RgbMatrix {
        private var baseUs = -1L
        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
            // Frame times may or may not start at 0 after trimming; measure from the first frame seen.
            if (baseUs < 0 || presentationTimeUs < baseUs) baseUs = presentationTimeUs
            val f = gain(presentationTimeUs - baseUs, lengthUs, inUs, outUs)
            return floatArrayOf(f, 0f, 0f, 0f, 0f, f, 0f, 0f, 0f, 0f, f, 0f, 0f, 0f, 0f, 1f)
        }
    }

    /** Audio fade on 16-bit PCM: linear volume ramp at the start and end. */
    private class AudioFade(private val lengthUs: Long, private val inUs: Long, private val outUs: Long) : BaseAudioProcessor() {
        private var frames = 0L
        private var rate = 44100
        private var channels = 2

        override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
            if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
            rate = inputAudioFormat.sampleRate
            channels = inputAudioFormat.channelCount
            return inputAudioFormat
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val out = replaceOutputBuffer(inputBuffer.remaining())
            val frameBytes = 2 * channels
            while (inputBuffer.remaining() >= frameBytes) {
                val g = gain(frames * 1_000_000L / rate, lengthUs, inUs, outUs)
                repeat(channels) {
                    val v = (inputBuffer.short * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    out.putShort(v.toShort())
                }
                frames++
            }
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
            out.flip()
        }

        override fun onReset() { frames = 0 }
    }
}
