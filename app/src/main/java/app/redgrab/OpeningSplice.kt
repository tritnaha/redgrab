package app.redgrab

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * The quick way to a copy of a clip that opens on a blurred picture (see [ClipExporter.hideOpening] for what that is
 * for). Nothing of the clip is decoded or encoded again: a fifth of a second of the blurred picture is encoded, six
 * frames, and written in front of the clip's own picture samples, which are copied as they are. The clip then starts
 * that fifth of a second later, sound included, and none of it is covered.
 *
 * Two things make that work in one MP4 track:
 *  - The blurred frames come from this phone's encoder and the clip from wherever it was made, so they don't share
 *    their settings (H.264's parameter sets). The file's header carries the blurred frames' settings; the clip's own
 *    are written into the stream in front of each of its key frames, where a decoder takes them up.
 *  - Only the blurred opening is listed as a key frame. A picture of the file made from a key frame (Android picks
 *    the heaviest of the first twenty) can then only be the opening. Playing goes through the file in order and
 *    doesn't need the list; jumping about in the copy lands on its start, as it does in a copy made the slow way.
 *
 * Whether every player accepts settings that change inside the stream is not known: Android's decoders do (checked on
 * each copy, see [ClipExporter.followsTheClip]); a player that only reads the header would show the clip broken after
 * the opening. So this is a setting, off unless switched on, and anything this can't do is left to the slow way.
 */
object OpeningSplice {
    /** How long the blurred picture stands in front of the clip. */
    const val LEAD_US = ClipExporter.OPENING_MS * 1000
    private const val FPS = 30
    private const val FRAMES = (LEAD_US * FPS / 1_000_000).toInt()
    private const val AVC = "video/avc"

    /** This file isn't one the quick way can do; the message says why. */
    class NotThisWay(why: String) : Exception(why)

    private class Sample(val data: ByteArray, val timeUs: Long, val key: Boolean)
    private class Lead(val format: MediaFormat, val samples: List<Sample>)

    /** Whether [data] begins with an H.264 start code (the form samples are handed out and taken in by Android). */
    internal fun startsWithStartCode(data: ByteArray, size: Int = data.size): Boolean =
        size >= 4 && data[0].toInt() == 0 && data[1].toInt() == 0 && (data[2].toInt() == 1 || (data[2].toInt() == 0 && data[3].toInt() == 1))

    /** The kind of the H.264 unit [data] begins with (7 = settings for the whole stream, 8 = for pictures, 5 = a key frame's picture), or -1. */
    internal fun firstUnit(data: ByteArray, size: Int = data.size): Int {
        if (!startsWithStartCode(data, size)) return -1
        val at = if (data[2].toInt() == 1) 3 else 4
        return if (at < size) data[at].toInt() and 0x1f else -1
    }

    /**
     * Writes [src] to [out] behind a fifth of a second of [picture] (stretched over the clip's frame). [mute]: without its sound.
     * Throws [NotThisWay] for a file this can't do (not H.264, filmed turned, an odd size), and whatever the phone's
     * encoder or the writing throws; [out] is then not to be used.
     */
    fun make(src: File, out: File, picture: Bitmap, mute: Boolean) {
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            ex.setDataSource(src.path)
            fun mime(i: Int) = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            val video = (0 until ex.trackCount).firstOrNull { mime(it).startsWith("video/") } ?: throw NotThisWay("no picture in the file")
            val audio = if (mute) null else (0 until ex.trackCount).firstOrNull { mime(it).startsWith("audio/") }
            val vf = ex.getTrackFormat(video)
            if (mime(video) != AVC) throw NotThisWay("the picture is ${mime(video)}, not H.264")
            if (vf.containsKey(MediaFormat.KEY_ROTATION) && vf.getInteger(MediaFormat.KEY_ROTATION) != 0) throw NotThisWay("the clip is stored turned")
            val w = vf.getInteger(MediaFormat.KEY_WIDTH)
            val h = vf.getInteger(MediaFormat.KEY_HEIGHT)
            if (w % 2 != 0 || h % 2 != 0 || w < 64 || h < 64) throw NotThisWay("a picture of ${w}x$h")
            // The clip's own settings, to go in front of its key frames.
            val own = listOf("csd-0", "csd-1").map { key ->
                val b = vf.getByteBuffer(key) ?: throw NotThisWay("the file doesn't give its picture settings")
                ByteArray(b.remaining()).also { b.duplicate().get(it) }
            }
            if (!own.all { startsWithStartCode(it) }) throw NotThisWay("picture settings in a form not known here")
            val settings = own[0] + own[1]

            val lead = encode(picture, w, h)
            out.delete()
            muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val vOut = muxer.addTrack(lead.format)
            val aOut = audio?.let { muxer.addTrack(ex.getTrackFormat(it)) }
            muxer.start()
            val info = MediaCodec.BufferInfo()
            lead.samples.forEach { s ->
                info.set(0, s.data.size, s.timeUs, if (s.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(vOut, ByteBuffer.wrap(s.data), info)
            }

            // The first picture of the clip comes right after the blurred frames, and everything else moves with it.
            // Worked out before anything is copied, and by a reader of its own: a file may hold sound ahead of its
            // first picture, and going back to the start afterwards skips sound from before zero.
            val shift = LEAD_US - firstTime(src, video)
            ex.selectTrack(video)
            audio?.let(ex::selectTrack)
            var buf = ByteBuffer.allocate(1 shl 20)
            var pictures = 0
            while (true) {
                val size = ex.sampleSize
                if (size < 0) break
                if (size + settings.size > buf.capacity()) buf = ByteBuffer.allocate(size.toInt() + settings.size)
                val track = ex.sampleTrackIndex
                val key = ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                // In front of a key frame of the clip: its settings.
                val ahead = if (track == video && key) settings.size else 0
                val n = ex.readSampleData(buf, ahead)
                if (n < 0) break
                if (track == video) {
                    if (pictures == 0) {
                        if (!key) throw NotThisWay("the clip doesn't begin with a key frame")
                        if (!startsWithStartCode(ByteArray(4) { if (it < n) buf.get(ahead + it) else 0x7f })) throw NotThisWay("picture samples in a form not known here")
                        if (ex.sampleTime + shift != LEAD_US) throw NotThisWay("the clip's first picture isn't where the file was first read")
                    }
                    if (ahead > 0) for (i in settings.indices) buf.put(i, settings[i])
                    // No key frame of the clip is listed as one (see the top of this file).
                    info.set(0, n + ahead, ex.sampleTime + shift, 0)
                    muxer.writeSampleData(vOut, buf, info)
                    pictures++
                } else if (aOut != null && ex.sampleTime + shift >= 0) {
                    info.set(0, n, ex.sampleTime + shift, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    muxer.writeSampleData(aOut, buf, info)
                }
                if (!ex.advance()) break
            }
            if (pictures == 0) throw NotThisWay("no picture in the file")
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            ex.release()
        }
    }

    /** When the first sample of [track] in [src] is shown. */
    private fun firstTime(src: File, track: Int): Long {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(src.path)
            ex.selectTrack(track)
            if (ex.sampleSize < 0) throw NotThisWay("no picture in the file")
            return ex.sampleTime
        } finally {
            ex.release()
        }
    }

    /** [FRAMES] frames of [picture] at [w]×[h], encoded as H.264 by the phone, with the settings the encoder gave them. */
    private fun encode(picture: Bitmap, w: Int, h: Int): Lead {
        val scaled = Bitmap.createScaledBitmap(picture.copy(Bitmap.Config.ARGB_8888, false), w, h, true)
        val px = IntArray(w * h)
        scaled.getPixels(px, 0, w, 0, 0, w, h)
        // Brightness for every pixel, colour for every second one each way (what video encoders take).
        val y = ByteArray(w * h)
        val u = ByteArray((w / 2) * (h / 2))
        val v = ByteArray((w / 2) * (h / 2))
        for (row in 0 until h) for (col in 0 until w) {
            val p = px[row * w + col]
            val r = p shr 16 and 0xff; val g = p shr 8 and 0xff; val b = p and 0xff
            y[row * w + col] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
            if (row % 2 == 0 && col % 2 == 0) {
                val at = (row / 2) * (w / 2) + col / 2
                u[at] = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte()
                v[at] = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte()
            }
        }
        val format = MediaFormat.createVideoFormat(AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            // A blur needs little; this is more than enough for it to come out smooth.
            setInteger(MediaFormat.KEY_BIT_RATE, (w.toLong() * h * 2).coerceIn(400_000, 6_000_000).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 3600)
        }
        val codec = MediaCodec.createEncoderByType(AVC)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val frameUs = 1_000_000L / FPS
            val samples = ArrayList<Sample>()
            val info = MediaCodec.BufferInfo()
            var sent = 0
            var done = false
            var out: MediaFormat? = null
            val until = System.nanoTime() + 20_000_000_000L
            while (!done) {
                if (System.nanoTime() > until) error("the encoder didn't finish the blurred frames")
                if (sent <= FRAMES) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        if (sent == FRAMES) codec.queueInputBuffer(i, 0, 0, sent * frameUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        else {
                            fill(codec.getInputImage(i) ?: throw NotThisWay("the encoder takes no picture this way"), y, u, v, w, h)
                            codec.queueInputBuffer(i, 0, w * h * 3 / 2, sent * frameUs, 0)
                        }
                        sent++
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) out = codec.outputFormat
                else if (o >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val b = codec.getOutputBuffer(o) ?: error("the encoder handed out nothing")
                        val data = ByteArray(info.size)
                        b.position(info.offset); b.get(data)
                        samples += Sample(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                    codec.releaseOutputBuffer(o, false)
                }
            }
            val made = out ?: codec.outputFormat
            if (samples.size != FRAMES || !samples[0].key) error("the encoder made ${samples.size} frames of $FRAMES")
            if (samples.any { it.timeUs !in 0 until LEAD_US }) error("the blurred frames came out with other times")
            if (made.getByteBuffer("csd-0") == null || made.getByteBuffer("csd-1") == null) throw NotThisWay("the encoder doesn't give its picture settings")
            return Lead(made, samples.sortedBy { it.timeUs })
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
    }

    /** Puts the three planes into an encoder's input picture, whatever way it lays them out. */
    private fun fill(image: Image, y: ByteArray, u: ByteArray, v: ByteArray, w: Int, h: Int) {
        fun put(plane: Image.Plane, data: ByteArray, pw: Int, ph: Int) {
            val buf = plane.buffer
            val rowStride = plane.rowStride
            val step = plane.pixelStride
            if (step == 1) for (row in 0 until ph) { buf.position(row * rowStride); buf.put(data, row * pw, pw) }
            else for (row in 0 until ph) {
                var at = row * rowStride
                val from = row * pw
                for (col in 0 until pw) { buf.put(at, data[from + col]); at += step }
            }
        }
        // The picture belongs to the encoder's input buffer and goes with it when that is queued: it isn't closed here.
        put(image.planes[0], y, w, h)
        put(image.planes[1], u, w / 2, h / 2)
        put(image.planes[2], v, w / 2, h / 2)
    }
}
