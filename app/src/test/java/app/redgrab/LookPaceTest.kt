package app.redgrab

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** What makes the picture check quick: whose turn it is with the model, a video's pieces, and looking while the next picture is read. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class)
class LookPaceTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pool = Executors.newCachedThreadPool()

    @Before fun on() { RedGrabApp.inFront = true }
    @After fun off() { RedGrabApp.inFront = false; scope.cancel(); pool.shutdownNow() }

    // ---- whose turn it is ----

    @Test fun theMostWantedIsNext() = runBlocking {
        val t = LookTurn(); val order = Collections.synchronizedList(ArrayList<Int>()); val hold = CompletableDeferred<Unit>()
        val first = launch { t.take({ 0 }) { hold.await() } }
        yield()
        val ranks = hashMapOf(1 to 5, 2 to 3, 3 to 5, 4 to 9)
        val all = (1..4).map { n -> launch { t.take({ ranks.getValue(n) }) { order += n } }.also { yield() } }
        // Scrolled meanwhile: what was wanted last is wanted first.
        ranks[4] = 1; hold.complete(Unit); first.join(); all.joinAll()
        assertEquals(listOf(4, 2, 1, 3), order)
    }

    @Test fun neverTwoAtATimeAndNobodyIsLeftBehind() = runBlocking {
        val t = LookTurn(); val inside = AtomicInteger(); val most = AtomicInteger(); val done = AtomicInteger(); val r = Random(4)
        withTimeout(60_000) {
            List(2_000) { n ->
                val rank = r.nextInt(100); val quits = r.nextInt(3) == 0; val after = r.nextLong(20)
                scope.launch {
                    val j = launch { t.take({ rank }) { most.accumulateAndGet(inside.incrementAndGet(), ::maxOf); try { if (n % 7 == 0) delay(1) else Thread.yield() } finally { inside.decrementAndGet() }; done.incrementAndGet() } }
                    if (quits) { delay(after); j.cancel() }
                }
            }.joinAll()
            t.take({ 0 }) { }
        }
        assertEquals(1, most.get()); assertTrue("${done.get()}", done.get() >= 1_200)
    }

    // ---- where a video's pictures are ----

    private fun box(name: String, what: DataOutputStream.() -> Unit): ByteArray {
        val b = ByteArrayOutputStream().also { DataOutputStream(it).what() }.toByteArray()
        return ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(b.size + 8); writeBytes(name); write(b) } }.toByteArray()
    }
    private fun DataOutputStream.ints(vararg x: Int) = x.forEach { writeInt(it) }

    /** Twelve pictures in four parts of three, every fourth of them whole; the sound's table stands before the pictures'. With [tableLast] the table comes after them. */
    private inner class Film(tableLast: Boolean = false, private val far: Boolean = false) {
        val sizes = IntArray(12) { if (it % 4 == 0) 9_000 + it else 700 + 13 * it }
        val pictures = Random(3).nextBytes(sizes.sum() + 4 * 5_000)
        private fun table(from: Int): ByteArray {
            fun track(kind: String, stbl: DataOutputStream.() -> Unit) = box("trak") { write(box("mdia") { write(box("hdlr") { ints(0, 0); writeBytes(kind); ints(0, 0, 0) }); write(box("minf") { write(box("stbl", stbl)) }) }) }
            return box("moov") {
                write(track("soun") { write(box("stts") { ints(0, 1, 99, 1) }) })
                write(track("vide") {
                    // Six pictures of 10 each, then six of 20: 180 in all.
                    write(box("stts") { ints(0, 2, 6, 10, 6, 20) }); write(box("stss") { ints(0, 3, 1, 5, 9) })
                    write(box("stsz") { ints(0, 0, 12); ints(*sizes) }); write(box("stsc") { ints(0, 1, 1, 3, 1) })
                    val chunks = IntArray(4) { from + it * 5_000 + sizes.take(3 * it).sum() }
                    write(if (far) box("co64") { ints(0, 4); chunks.forEach { writeLong(it.toLong()) } } else box("stco") { ints(0, 4); ints(*chunks) })
                })
            }
        }
        private val head = box("ftyp") { writeBytes("isom"); ints(0) }
        private val before = head.size + (if (tableLast) 0 else table(0).size) + 8
        val bytes = head + (if (tableLast) ByteArray(0) else table(before)) + box("mdat") { write(pictures) } + (if (tableLast) table(before) else ByteArray(0))
        val table = before
        fun place(n: Int): LongRange { val at = before + (n / 3) * 5_000L + sizes.take(n).sum(); return at until at + sizes[n] }
    }

    @Test fun theLastWholePictureBeforeEachMoment() {
        // 12, 37 and 62 % of 180 are 21, 66 and 111: the third, seventh and ninth picture, for which it takes the first, the fifth and the ninth.
        for (f in listOf(Film(), Film(far = true))) assertEquals(listOf(f.place(0), f.place(4), f.place(8)), FilmPlaces.of(f.bytes.copyOf(f.table), doubleArrayOf(.12, .37, .62)))
        // The same one for two moments counts once.
        Film().let { f -> assertEquals(listOf(f.place(0)), FilmPlaces.of(f.bytes, doubleArrayOf(.01, .12))) }
        // The table at the end isn't in what was read first: no guess. Read whole, it is found.
        Film(tableLast = true).let { f -> assertEquals(emptyList<LongRange>(), FilmPlaces.of(f.bytes.copyOf(20_000), MOMENTS)); assertEquals(3, FilmPlaces.of(f.bytes, doubleArrayOf(.12, .37, .62)).size) }
    }

    @Test fun aTableThatIsCutOrDamagedGivesNoGuessAndNoCrash() {
        val f = Film(); val r = Random(1)
        for (n in 0 until f.table - 8) assertEquals(emptyList<LongRange>(), FilmPlaces.of(f.bytes.copyOf(n), MOMENTS))
        repeat(5_000) { val b = f.bytes.copyOf(f.table); repeat(4) { b[r.nextInt(b.size)] = r.nextInt().toByte() }; FilmPlaces.of(b, MOMENTS) }
        assertEquals(emptyList<LongRange>(), FilmPlaces.of(Random(2).nextBytes(5_000), MOMENTS))
    }

    // ---- its pieces ----

    private fun served(film: ByteArray, wait: Long = 0, asked: MutableList<Int> = Collections.synchronizedList(ArrayList())) = LocalServer(false) { q ->
        val (from, to) = q.headers.getValue("range").removePrefix("bytes=").split('-').map { it.toInt() }
        val end = minOf(to + 1, film.size); asked += end - from; Thread.sleep(wait)
        Answer(206, film.copyOfRange(from, end), mapOf("Content-Range" to "bytes $from-${end - 1}/${film.size}"))
    }

    @Test fun thePicturesComeOneByOneAndNoMoreThanThem() {
        val f = Film(); val asked = Collections.synchronizedList(ArrayList<Int>())
        served(f.bytes, wait = 100, asked = asked).use { s ->
            RangedVideo(OkHttpClient(), s.at("127.0.0.1"), 10_000, piece = 2_000, first = 1, more = 20, moments = MOMENTS).use { v ->
                v.readAt(0, ByteArray(1_000), 0, 1_000); Thread.sleep(300); assertEquals("Nothing ahead", 1, asked.size)
                val places = FilmPlaces.of(f.bytes, MOMENTS)
                for ((i, p) in places.withIndex()) { val c = ByteArray((p.last - p.first + 1).toInt()); assertEquals(c.size, v.readAt(p.first, c, 0, c.size)); assertArrayEquals(f.bytes.copyOfRange(p.first.toInt(), p.last.toInt() + 1), c); assertEquals(i + 2, asked.size) }
                assertTrue("$asked", asked.drop(1).zip(places).all { (n, p) -> n <= p.last - p.first + 1 + 2 * 2_000 })
            }
        }
    }

    @Test fun readHereAndThereAtOnceItIsAlwaysWhatIsThere() {
        val f = Film(); val asked = Collections.synchronizedList(ArrayList<Int>())
        served(f.bytes, asked = asked).use { s ->
            RangedVideo(OkHttpClient(), s.at("127.0.0.1"), 60_000, piece = 1_500, first = 3, more = 4, moments = MOMENTS).use { v ->
                val r = Random(2)
                List(200) {
                    val at = r.nextInt(f.bytes.size); val n = r.nextInt(1, 9_000)
                    pool.submit { val c = ByteArray(n); val got = v.readAt(at.toLong(), c, 0, n); assertEquals(minOf(n, f.bytes.size - at), got); assertArrayEquals(f.bytes.copyOfRange(at, at + got), c.copyOf(got)) }
                }.forEach { it.get() }
                // Nothing came twice.
                assertTrue(v.came <= f.bytes.size); assertEquals(v.came, asked.sumOf { it.toLong() })
            }
        }
    }

    // ---- looking while the next picture is read ----

    /** Android's reader with a video whose pictures take 300 ms each, and the one numbered [stuck] nine seconds. */
    @Implements(MediaMetadataRetriever::class) class Slow {
        @Implementation protected fun setDataSource(s: MediaDataSource) {}
        @Implementation protected fun extractMetadata(k: Int): String? = when (k) { MediaMetadataRetriever.METADATA_KEY_DURATION -> "10000"; MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH -> "50"; MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT -> "40"; else -> null }
        @Implementation protected fun getFrameAtTime(t: Long, o: Int, p: MediaMetadataRetriever.BitmapParams): Bitmap {
            val n = asked.incrementAndGet(); Thread.sleep(if (n == stuck) 9_000 else 300)
            return Bitmap.createBitmap(50, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff000000.toInt() + 50 * n) }
        }
        @Implementation protected fun release() {}
        companion object { val asked = AtomicInteger(); var stuck = 0 }
    }
    private fun looker(look: Long): PhoneLooker {
        val sure = object : LookNet.Guard { override fun opening() {}; override fun survived() {}; override suspend fun sound() = true; override fun refuse() {} }
        val model = object : LookEngine<FloatArray> { override fun run(q: FloatArray): FloatArray { Thread.sleep(look); return floatArrayOf(1f, q[2 * 224 * 224]) }; override fun close() {} }
        return PhoneLooker(app, scope, LookNet(scope, { File("there") }, { model }, { true }, sure), LookNet<LongArray>(scope, { File("there") }, { error("no") }, { true }, sure)) { true }
    }
    private fun clip(id: String) = Clip(id = id, hd = null, sd = "https://example.net/$id.mp4", thumb = null, duration = 5.0, width = 1, height = 1, hasAudio = false, user = "", created = 0, sources = emptySet())
    private fun timed(l: PhoneLooker, id: String, stuck: Int = 0): Pair<Int, Long> = runBlocking { Slow.asked.set(0); Slow.stuck = stuck; val from = System.nanoTime(); l.moments(clip(id))!!.size to (System.nanoTime() - from) / 1_000_000 }

    @Test @Config(shadows = [Slow::class]) fun eachMomentIsLookedAtWhileTheNextIsRead() {
        val l = looker(300); timed(l, "first")
        // One after the other it would be 1,800.
        timed(l, "a").let { (n, ms) -> assertEquals(MOMENTS.size, n); assertTrue("$ms", ms < 1_650) }
        // The model doesn't keep up: all that came in time counts, however late it is looked at.
        assertEquals(MOMENTS.size, timed(looker(2_500), "c").first)
        // One that never comes: what there is after six seconds is what it gets.
        timed(l, "b", stuck = 3).let { (n, ms) -> assertEquals(2, n); assertTrue("$ms", ms in 5_500..8_000) }
    }

    /** Android's reader, that reads a picture where it stands in the file. One of those in [lacking] it can't make out. */
    @Implements(MediaMetadataRetriever::class) class Parts {
        private lateinit var s: MediaDataSource
        @Implementation protected fun setDataSource(s: MediaDataSource) { this.s = s; if (s.readAt(0, ByteArray(1_000), 0, 1_000) != 1_000) throw RuntimeException("not a video") }
        @Implementation protected fun extractMetadata(k: Int): String? = when (k) { MediaMetadataRetriever.METADATA_KEY_DURATION -> "10000"; MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH -> "50"; MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT -> "40"; else -> null }
        @Implementation protected fun getFrameAtTime(t: Long, o: Int, p: MediaMetadataRetriever.BitmapParams): Bitmap? {
            if (t in lacking) return null
            val c = ByteArray(1_000); try { s.readAt(t / 10, c, 0, 1_000) } catch (_: java.io.IOException) { return null }
            return Bitmap.createBitmap(50, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff000000.toInt() + (c[0].toInt() and 255)) }
        }
        @Implementation protected fun release() {}
        companion object { val lacking = HashSet<Long>() }
    }
    /** A film of a megabyte that is different at each moment, from a server that answers while [ok] says so of the how-manieth request. */
    private fun parted(no: Int = 503, ok: (Int) -> Boolean): Pair<LocalServer, AtomicInteger> {
        val film = ByteArray(1_000_000) { (it / 100_000 * 20).toByte() }; val n = AtomicInteger()
        return LocalServer(false) { q -> if (!ok(n.incrementAndGet())) Answer(no, ByteArray(0)) else { val (from, to) = q.headers.getValue("range").removePrefix("bytes=").split('-').map { it.toInt() }
            val end = minOf(to + 1, film.size); Answer(206, film.copyOfRange(from, end), mapOf("Content-Range" to "bytes $from-${end - 1}/${film.size}")) } } to n
    }

    /** The connection goes after the first of three moments: that one is no answer for the whole clip. What came is kept, and the rest is asked for again. */
    @Test @Config(shadows = [Parts::class]) fun aLineThatBreaksOffIsNotTheEndOfTheVideo() = runBlocking {
        Parts.lacking.clear(); var back = false; val (s, n) = parted { back || it <= 2 }
        s.use {
            val l = looker(0); val c = clip("cut").copy(sd = s.at("127.0.0.1"))
            assertEquals(null, l.moments(c)); val cut = n.get(); assertEquals(3, cut)
            assertEquals("still away", null, l.moments(c)); back = true; val before = n.get()
            assertEquals(MOMENTS.size, l.moments(c)!!.size); assertEquals("the start and the two that were missing", 3, n.get() - before)
            l.moments(c); assertEquals("kept", 3, n.get() - before)
        }
    }

    /** Two moments were enough at first; another description wants the third, which this video doesn't have: then two is all there is, and it isn't read again and again. */
    @Test @Config(shadows = [Parts::class]) fun aVideoWithoutTheLastMomentIsJudgedByWhatItHas() = runBlocking {
        Parts.lacking.clear(); Parts.lacking += 6_200_000L; val (s, n) = parted { true }
        try { s.use {
            val l = looker(0); val c = clip("short").copy(sd = s.at("127.0.0.1"))
            assertEquals(2, l.moments(c) { it.size == 2 }!!.size); assertEquals(2, l.moments(c)!!.size)
            val asked = n.get(); assertEquals(2, l.moments(c)!!.size); assertEquals(asked, n.get())
        } } finally { Parts.lacking.clear() }
    }

    /** One moment was enough at first. When the rest is wanted the address is no longer served: that won't change, so it is judged by what there is until there is a new address. */
    @Test @Config(shadows = [Parts::class]) fun aVideoThatIsRefusedIsJudgedByWhatThereIs() = runBlocking {
        Parts.lacking.clear()
        for (no in listOf(403, 404, 410)) { var gone = false; val (s, n) = parted(no) { !gone }; s.use {
            val l = looker(0); val c = clip("no$no").copy(sd = s.at("127.0.0.1")); assertEquals(1, l.moments(c) { true }!!.size)
            gone = true; val before = n.get(); repeat(5) { assertEquals("HTTP $no", 1, l.moments(c)?.size) }
            // (The next piece may have been on its way when the first moment was enough.)
            assertTrue("${n.get() - before}", n.get() - before <= 6)
            // Listed anew, with an address that is served: then the rest is looked at as well.
            gone = false; assertEquals("HTTP $no, served again", MOMENTS.size, l.moments(c)?.size)
        } }
        // Too much at once passes: that is asked for again.
        val (s, _) = parted(429) { it <= 2 }; s.use { assertEquals(null, looker(0).moments(clip("429").copy(sd = s.at("127.0.0.1")))) }
    }

    /** The time is up while a piece is on its way: that is no broken line, and what came until then is what it gets. */
    @Test fun timeThatIsUpIsNoBrokenLine() {
        val film = ByteArray(1_000_000)
        LocalServer(false) { q -> val from = q.headers.getValue("range").removePrefix("bytes=").substringBefore('-').toInt(); if (from > 0) Thread.sleep(5_000); Answer(206, film.copyOf(1_000), mapOf("Content-Range" to "bytes $from-${from + 999}/1000000")) }.use { s ->
            val lost = List(60) { pool.submit<Boolean> { RangedVideo(OkHttpClient(), s.at("127.0.0.1"), 3_000, piece = 1_000).use { v ->
                v.readAt(0, ByteArray(10), 0, 10); assertTrue(runCatching { v.readAt(500_000, ByteArray(10), 0, 10) }.exceptionOrNull() is java.io.IOException); assertTrue(v.over); v.lost } } }.count { it.get() }
            assertEquals(0, lost)
        }
    }
}
