package app.redgrab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/**
 * Full-size preview pictures for 4chan. The site's own thumbnails are 125 pixels (250 for the first
 * post of a thread), which is a blur at the size a preview is shown. There is nothing larger to ask
 * the site for, so the picture is taken from the file itself: a frame near the start of a video,
 * read over the network without fetching the whole file, or the first frame of a GIF. Each is kept
 * in the app's cache as a small JPEG, so a clip is read once.
 */
object ChanFrames {
    /** The longer side of a kept picture: enough for a preview at two per row on a large phone. */
    const val SIDE = 720
    /** The pictures kept at most; the oldest go first. */
    private const val KEEP = 600
    /** A GIF is fetched whole to get at its first frame; larger ones keep the site's thumbnail. */
    private const val GIF_CAP = 6L * 1024 * 1024
    private val VIDEO = setOf("webm", "mp4")
    /** A few at a time: each is a connection to the site. */
    private val gate = Semaphore(3)
    @Volatile private var made = 0

    const val WIFI = "wifi"; const val ALWAYS = "always"; const val OFF = "off"

    /** Whether full-size pictures may be fetched now, by the setting and the kind of connection. */
    fun allowed(ctx: Context, mode: String): Boolean = when (mode) {
        OFF -> false
        ALWAYS -> true
        else -> ctx.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered == false
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "chan-frames")

    fun file(ctx: Context, id: String) = File(dir(ctx), id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg")

    /** The size ([w], [h]) scaled so that its longer side is at most [side]; never enlarged. */
    fun fit(w: Int, h: Int, side: Int = SIDE): Pair<Int, Int> {
        if (w <= 0 || h <= 0) return side to side
        val f = minOf(1f, side.toFloat() / maxOf(w, h))
        return maxOf(1, (w * f).toInt()) to maxOf(1, (h * f).toInt())
    }

    /** The full-size picture for [c], made if it isn't there yet. Null when it can't be made; the thumbnail stays then. */
    suspend fun get(ctx: Context, c: Clip): File? = withContext(Dispatchers.IO) {
        val out = file(ctx, c.id)
        if (out.length() > 0) return@withContext out
        val url = c.hd ?: return@withContext null
        gate.withPermit {
            if (out.length() > 0) return@withPermit out
            runCatching {
                val bmp = (if (c.fileExt in VIDEO) videoFrame(ctx, url, c) else firstFrame(ctx, url)) ?: return@runCatching null
                out.parentFile?.mkdirs()
                val tmp = File(out.path + ".tmp")
                tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 86, it) }
                bmp.recycle()
                if (!tmp.renameTo(out)) { tmp.delete(); return@runCatching null }
                if (++made % 50 == 0) trim(ctx)
                out
            }.onFailure { AppLog.w("No full-size preview for ${c.id}: ${it.javaClass.simpleName}") }.getOrNull()
        }
    }

    /** A frame about a second in (many clips open on black), from the nearest point the video can be read at. */
    private fun videoFrame(ctx: Context, url: String, c: Clip): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(url, mapOf("User-Agent" to ctx.userAgent))
            val (w, h) = fit(c.width, c.height)
            r.getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w, h)
                ?: r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w, h)
        } finally { runCatching { r.release() } }
    }

    /** The first frame of a GIF (or the picture itself), scaled down while it is read. */
    private fun firstFrame(ctx: Context, url: String): Bitmap? =
        RedGifsApi.clientFor(ctx.userAgent).newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val len = r.body?.contentLength() ?: -1
            if (len > GIF_CAP) return null
            val bytes = r.body?.byteStream()?.readNBytes((GIF_CAP + 1).toInt()) ?: return null
            if (bytes.size > GIF_CAP) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIDE) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            // Halving while reading leaves a picture up to twice the size wanted: the rest of the way it is scaled.
            val (w, h) = fit(bmp.width, bmp.height)
            if (w == bmp.width && h == bmp.height) bmp else Bitmap.createScaledBitmap(bmp, w, h, true).also { if (it !== bmp) bmp.recycle() }
        }

    private fun trim(ctx: Context) = runCatching {
        val files = dir(ctx).listFiles()?.sortedBy { it.lastModified() } ?: return@runCatching
        files.take((files.size - KEEP).coerceAtLeast(0)).forEach { it.delete() }
    }
}
