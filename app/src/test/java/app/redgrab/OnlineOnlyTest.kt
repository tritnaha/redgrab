package app.redgrab

import android.net.Uri
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

/** Clips kept online only: what counts as one, what leaves them alone, and the play cache they are watched from. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class OnlineOnlyTest {
    private fun clip(id: String, sources: Set<String> = setOf("Liked"), hd: String? = "https://media.example/$id-hd.mp4", sd: String? = "https://media.example/$id-sd.mp4",
                     cols: Set<String> = emptySet(), file: String? = null, copyOf: String? = null) =
        Clip(id = id, hd = hd, sd = sd, thumb = null, duration = 5.0, width = 1, height = 1, hasAudio = false, user = "", created = 0,
            sources = sources, colIds = cols, copyFile = file, copyOf = copyOf)

    @Test fun onlyARedGifsVideoCanBeKeptOnline() {
        assertTrue(canKeepOnline(clip("abc")))
        assertFalse("a picture", canKeepOnline(clip("pic", hd = "https://media.example/pic.jpg", sd = null)))
        assertFalse("another site's clip", canKeepOnline(clip("${OnlineSource.FikFap.prefix}1")))
        assertFalse("an edited copy", canKeepOnline(clip("abc-edit-1", file = "abc-edit-1.mp4", copyOf = "abc")))
        assertFalse("a file of your own", canKeepOnline(clip("imp-x", file = "imported/x.mp4", sources = setOf("Imported"))))
    }

    @Test fun aFileLeavesThePhoneOnlyWhileTheClipIsStillListedOnTheAccount() {
        val liked = clip("liked"); val collected = clip("collected", sources = setOf("Mine"), cols = setOf("c1"))
        val found = clip("found", sources = setOf("Discover")); val unliked = clip("unliked", sources = setOf(Clip.UNLIKED))
        val gone = clip("gone"); val unsaved = clip("unsaved")
        val s = LibraryState(clips = listOf(liked, collected, found, unliked, gone, unsaved),
            qualities = listOf("liked", "collected", "found", "unliked", "gone").associateWith { setOf(Quality.HD) }, online = mapOf("gone" to false, "liked" to true))
        assertTrue(s.canOffload(liked)); assertTrue(s.canOffload(collected))
        assertFalse("saved from Online, in no list of the account", s.canOffload(found))
        assertFalse("no longer liked", s.canOffload(unliked))
        assertFalse("its site no longer has it", s.canOffload(gone))
        assertFalse("has no file", s.canOffload(unsaved))
    }

    @Test fun whatIsKeptOnlineIsNotWaitingToBeSaved() {
        val s = LibraryState(clips = listOf(clip("a"), clip("b"), clip("c")), qualities = mapOf("c" to setOf(Quality.HD)), onlineOnly = setOf("a", "c"))
        assertEquals(listOf("b"), s.pending.map { it.id })
        assertEquals(1, s.newCount)
        // One that has a file again is simply saved.
        assertEquals(setOf("a"), s.keptOnline)
        // The check for removed clips covers them like the saved ones.
        assertEquals(listOf("a", "c"), StillOnline.due(s, emptyMap(), 0).map { it.id })
    }

    @Test fun aRedGifsVideoIsKeptUnderItsOwnKeyWhateverItsAddress() {
        val c = clip("AbC")
        assertEquals("rg:abc:hd", StreamCache.keyFor(c, c.hd!!))
        assertEquals("rg:abc:sd", StreamCache.keyFor(c, c.sd!!))
        assertNull("not one of the clip's addresses", StreamCache.keyFor(c, "https://media.example/other.mp4"))
        assertNull("a stream of many files", StreamCache.keyFor(clip("s", hd = "https://media.example/s.m3u8"), "https://media.example/s.m3u8"))
        assertNull("another site", StreamCache.keyFor(clip("${OnlineSource.FikFap.prefix}1"), "https://media.example/${OnlineSource.FikFap.prefix}1-hd.mp4"))
        assertEquals("rg:abc:hd", StreamCache.item(c, Uri.parse(c.hd)).localConfiguration?.customCacheKey)
        assertNull(StreamCache.item(clip("imp-x", file = "imported/x.mp4"), Uri.parse("https://media.example/imp-x-hd.mp4")).localConfiguration?.customCacheKey)
    }

    /** Plays [length] bytes from [from] of [data] through the cache, as the player would. */
    private fun play(cache: StreamCache, key: String, data: ByteArray, from: Int = 0, length: Int = -1, address: String = "https://media.example/a.mp4") {
        val source = CacheDataSource(cache.cache, ByteArrayDataSource(data))
        source.open(DataSpec.Builder().setUri(address).setKey(key).setPosition(from.toLong()).build())
        val buf = ByteArray(8 * 1024)
        var left = if (length < 0) Int.MAX_VALUE else length
        while (left > 0) { val n = source.read(buf, 0, minOf(buf.size, left)); if (n < 0) break; left -= n }
        source.close()
    }

    @Test fun aWatchedClipCanBeTakenWholeFromTheCacheAndAHalfWatchedOneCannot() {
        val ctx = RuntimeEnvironment.getApplication()
        val cache = StreamCache(ctx, 10L * 1024 * 1024, ctx.cacheDir.resolve("stream-whole"))
        val data = ByteArray(300_000) { (it * 31 % 251).toByte() }
        val key = StreamCache.key("abc", Quality.HD)
        // Watched to a third, then left.
        play(cache, key, data, length = 100_000)
        assertNull(cache.whole(key))
        assertTrue(runCatching { cache.copyTo(key, ByteArrayOutputStream()) }.isFailure)
        // Watched to the end later, from a new address: the parts join up.
        play(cache, key, data, from = 100_000, address = "https://media.example/moved.mp4")
        assertEquals(300_000L, cache.whole(key))
        val out = ByteArrayOutputStream()
        assertEquals(300_000L, cache.copyTo(key, out))
        assertArrayEquals(data, out.toByteArray())
        assertNull("the other quality was never played", cache.whole(StreamCache.key("abc", Quality.SD)))
        // Cleared: nothing is left.
        cache.clear()
        assertEquals(0L, cache.bytes)
        assertNull(cache.whole(key))
        cache.cache.release()
    }

    @Test fun theCacheKeepsToItsSizeAndDropsWhatWasPlayedLongestAgo() {
        val ctx = RuntimeEnvironment.getApplication()
        val cache = StreamCache(ctx, 250_000, ctx.cacheDir.resolve("stream-size"))
        val data = ByteArray(100_000) { it.toByte() }
        val keys = (1..3).map { StreamCache.key("clip$it", Quality.HD) }
        keys.forEachIndexed { i, k -> play(cache, k, data); Thread.sleep(5); assertEquals(100_000L * (i + 1).coerceAtMost(2), cache.bytes) }
        // The third didn't fit beside the first two: the first went.
        assertNull(cache.whole(keys[0])); assertEquals(100_000L, cache.whole(keys[1])); assertEquals(100_000L, cache.whole(keys[2]))
        // A smaller size takes effect at once.
        cache.resize(150_000)
        assertNull(cache.whole(keys[1])); assertEquals(100_000L, cache.whole(keys[2]))
        assertEquals(100_000L, cache.bytes)
        // A larger one makes room again.
        cache.resize(250_000)
        play(cache, keys[0], data)
        assertEquals(200_000L, cache.bytes)
        cache.cache.release()
    }
}
