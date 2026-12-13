package app.redgrab

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import java.io.OutputStream
import java.util.TreeSet

/**
 * What was played from a site is kept here, so a replay doesn't download again: the clips that are kept online only are
 * watched from it. It holds up to a size set in Settings; what was played longest ago goes first.
 *
 * A RedGifs video is kept under its ID and quality rather than its address (the addresses change), so a clip the site
 * has since removed can still be found here, whole, and kept as its saved file ([whole], [copyTo]).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class StreamCache(ctx: Context, maxBytes: Long, dir: java.io.File = ctx.cacheDir.resolve("stream")) {
    private val evictor = SizedEvictor(maxBytes)
    val cache = SimpleCache(dir, evictor, StandaloneDatabaseProvider(ctx))

    /** What is kept right now, in bytes. */
    val bytes: Long get() = cache.cacheSpace

    /** A new size: what no longer fits goes at once, oldest first. */
    fun resize(maxBytes: Long) = synchronized(cache) { evictor.resize(cache, maxBytes) }

    fun clear() = cache.keys.toList().forEach { runCatching { cache.removeResource(it) } }

    /** The length of [key]'s file if every byte of it is here, else null. */
    fun whole(key: String): Long? {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length.takeIf { it > 0 && cache.isCached(key, 0, it) }
    }

    /**
     * Writes the whole of [key] to [out] from what is kept here; nothing is asked of the site. Returns the bytes written.
     * Fails if a part is missing, or goes missing while it is read (the cache may drop it at any time).
     */
    fun copyTo(key: String, out: OutputStream): Long {
        val length = whole(key) ?: error("Not all of it is in the cache")
        var at = 0L
        val buf = ByteArray(256 * 1024)
        for (span in cache.getCachedSpans(key).toList()) {
            check(span.isCached && span.position == at) { "The cached parts don't join up at $at" }
            val file = span.file ?: error("A cached part has no file")
            file.inputStream().use { input ->
                var left = span.length
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    check(n > 0) { "A cached part is shorter than it says" }
                    out.write(buf, 0, n); left -= n
                }
            }
            at += span.length
        }
        check(at == length) { "The cache gave $at of $length bytes" }
        return at
    }

    companion object {
        const val DEFAULT_MB = 1024
        /** The sizes Settings offers, in MB. */
        val SIZES_MB = listOf(300, 1024, 2048, 5120)

        /** Where a RedGifs video is kept, whatever its address is at the moment. */
        fun key(id: String, q: Quality) = "rg:${id.lowercase()}:${if (q == Quality.SD) "sd" else "hd"}"

        /**
         * The key for playing [url] of [clip], or null where the address itself has to be the key: other sites, pictures, and
         * streams made of many small files.
         */
        fun keyFor(clip: Clip, url: String): String? {
            if (OnlineSource.of(clip.id) != OnlineSource.RedGifs || clip.isCopy || clip.imported || clip.isImage || HlsSaver.isHls(url)) return null
            return when (url) { clip.hd -> key(clip.id, Quality.HD); clip.sd -> key(clip.id, Quality.SD); else -> null }
        }

        /** What the player is given for [url] of [clip]: kept under the clip's own key where it has one. */
        fun item(clip: Clip, url: android.net.Uri): MediaItem =
            keyFor(clip, url.toString())?.let { MediaItem.Builder().setUri(url).setCustomCacheKey(it).build() } ?: MediaItem.fromUri(url)
    }
}

/** Keeps the cache under a size that can be changed while it is in use; what was touched longest ago goes first. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class SizedEvictor(@Volatile private var maxBytes: Long) : CacheEvictor {
    private val oldestFirst = TreeSet<CacheSpan> { a, b ->
        if (a.lastTouchTimestamp != b.lastTouchTimestamp) a.lastTouchTimestamp.compareTo(b.lastTouchTimestamp) else a.compareTo(b)
    }
    private var size = 0L

    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() {}
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) { if (length != C.LENGTH_UNSET.toLong()) evict(cache, length) }
    override fun onSpanAdded(cache: Cache, span: CacheSpan) { oldestFirst.add(span); size += span.length; evict(cache, 0) }
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) { if (oldestFirst.remove(span)) size -= span.length }
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) { onSpanRemoved(cache, oldSpan); onSpanAdded(cache, newSpan) }

    /** Called with the cache's own lock held (see [StreamCache.resize]). */
    fun resize(cache: Cache, bytes: Long) { maxBytes = bytes; evict(cache, 0) }

    private fun evict(cache: Cache, needed: Long) {
        while (size + needed > maxBytes && oldestFirst.isNotEmpty()) cache.removeSpan(oldestFirst.first())
    }
}
