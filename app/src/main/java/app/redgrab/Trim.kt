package app.redgrab

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlin.math.roundToLong

/** The part of a clip that is kept, in milliseconds of the file, and the moves the editor makes on it. */
data class Trim(val startMs: Long, val endMs: Long, val durationMs: Long) {
    val lengthMs get() = endMs - startMs
    /** The shortest part that can be kept: half a second, or the whole of a clip shorter than that. */
    val least get() = minOf(LEAST_MS, durationMs)

    fun withStart(ms: Long) = copy(startMs = ms.coerceIn(0L, (endMs - least).coerceAtLeast(0L)))
    fun withEnd(ms: Long) = copy(endMs = ms.coerceIn(minOf(startMs + least, durationMs), durationMs))
    /** A place between the two ends, for the play position. */
    fun within(ms: Long) = ms.coerceIn(startMs, endMs)

    /** The start or the end moved by [frames] whole pictures of [frameMs] each; it lands on a picture, not between two. */
    fun stepped(end: Boolean, frames: Int, frameMs: Double): Trim {
        val to = onFrame(if (end) endMs else startMs, frameMs, frames)
        return if (end) withEnd(to) else withStart(to)
    }

    val isWhole get() = startMs == 0L && endMs == durationMs

    companion object {
        const val LEAST_MS = 500L
        /** Used when a file doesn't say how many pictures it has. */
        const val FRAME_MS = 1000.0 / 30

        fun whole(durationMs: Long) = Trim(0L, durationMs, durationMs)

        /** [ms] on the nearest whole picture, then [frames] pictures on. */
        fun onFrame(ms: Long, frameMs: Double, frames: Int = 0): Long =
            if (frameMs <= 0) ms else ((ms / frameMs).roundToLong() + frames).times(frameMs).roundToLong()

        /** How long one picture is shown, from the number of pictures in the file; [FRAME_MS] when that isn't sensible. */
        fun frameMs(frames: Int, durationMs: Long): Double =
            if (frames > 1 && durationMs > 0) (durationMs.toDouble() / frames).takeIf { it in 4.0..200.0 } ?: FRAME_MS else FRAME_MS

        /** A time to the hundredth of a second: "0:03.47". */
        fun clock(ms: Long): String {
            val c = (ms.coerceAtLeast(0L) + 5) / 10
            return "%d:%02d.%02d".format(c / 6000, c / 100 % 60, c % 100)
        }

        /**
         * Small pictures of [count] moments spread evenly over the file, for the trim strip, each [height] pixels tall.
         * [each] gets a picture as soon as it is there (not on the main thread) and answers whether to go on.
         * Returns how long one picture of the video is shown, in milliseconds.
         */
        fun strip(ctx: Context, uri: Uri, count: Int, height: Int, each: (Int, Bitmap) -> Boolean): Double {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, uri)
                fun n(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0L
                val ms = n(MediaMetadataRetriever.METADATA_KEY_DURATION)
                val w = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val h = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                val frame = frameMs(n(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT).toInt(), ms)
                if (ms <= 0 || w <= 0 || h <= 0) return frame
                // The size is asked for as the file has it; the picture comes back turned the right way up.
                val scale = height.toFloat() / minOf(w, h)
                val dw = (w * scale).toInt().coerceAtLeast(2)
                val dh = (h * scale).toInt().coerceAtLeast(2)
                for (i in 0 until count) {
                    val at = ((i + 0.5) / count * ms * 1000).toLong()
                    val b = runCatching { r.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST, dw, dh) }.getOrNull() ?: continue
                    if (!each(i, b)) break
                }
                return frame
            } finally { runCatching { r.release() } }
        }
    }
}
