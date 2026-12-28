package app.redgrab

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.WorkManagerImpl
import androidx.work.impl.utils.taskexecutor.SerialExecutor
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs

/** The picture check around the model itself, which has a stand-in here: when it is opened and closed, and what happens when something is missing. */
class LookNetTest {
    /** Stands in for the opened model: answers after [ms], and counts. */
    private class Fake(val ms: Long = 0, val said: () -> FloatArray = { floatArrayOf(3f, 4f) }) : LookEngine<LongArray> {
        val at = AtomicInteger(); @Volatile var most = 0; @Volatile var closed = false; @Volatile var closedWhileBusy = false; val threads = HashSet<Long>()
        override fun run(q: LongArray): FloatArray {
            check(!closed); most = maxOf(most, at.incrementAndGet()); synchronized(threads) { threads += Thread.currentThread().id }
            try { if (ms > 0) Thread.sleep(ms); return said() } finally { at.decrementAndGet() }
        }
        override fun close() { closed = true; if (at.get() > 0) closedWhileBusy = true }
    }

    private class Marks(var sound: Boolean = true) : LookNet.Guard {
        val said = java.util.Collections.synchronizedList(ArrayList<String>())
        override fun opening() { said += "opening" }
        override fun survived() { said += "survived" }
        override suspend fun sound(): Boolean { said += "sound?"; return sound }
        override fun refuse() { said += "refuse" }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file = File("there")
    private val ids = longArrayOf(1, 2)
    private suspend fun LookNet<LongArray>.ask() = run(ids)

    @Test fun oneAtATimeAndNotOnTheThreadThatAsks() = runBlocking {
        val opened = ArrayList<Fake>(); val g = Marks()
        val net = LookNet(scope, { file }, { Fake(5).also { opened += it } }, { true }, g)
        val all = List(30) { async(Dispatchers.Default) { net.ask() } }.awaitAll()
        assertEquals(1, opened.size); assertEquals(1, opened[0].most)
        val here = Thread.currentThread().id; net.ask(); assertFalse(here in opened[0].threads)
        // Of length one, whatever the model says.
        for (v in all) assertArrayEquals(floatArrayOf(.6f, .8f), v, 1e-6f)
        assertEquals(listOf("opening", "survived"), g.said)
    }

    /** The model alone, without the wait for its turn; what brings no answer isn't counted. */
    @Test fun whatItTakesIsHeard() = runBlocking {
        val took = java.util.Collections.synchronizedList(ArrayList<Long>()); var bad = false
        val net = LookNet(scope, { file }, { Fake(60) { if (bad) error("bad") else floatArrayOf(1f) } }, { true }, Marks(), restMs = 0, took = { took += it })
        val from = System.nanoTime(); List(4) { async(Dispatchers.Default) { net.ask() } }.awaitAll(); val all = (System.nanoTime() - from) / 1_000_000
        assertEquals(4, took.size); assertTrue("$took of $all", took.all { it >= 55 } && took.sum() <= all)
        bad = true; assertNull(net.ask()); assertEquals(4, took.size)
    }

    @Test fun closedAfterAWhileWithoutWorkAndOpenedAgain() = runBlocking {
        val opened = ArrayList<Fake>()
        val net = LookNet(scope, { file }, { Fake().also { opened += it } }, { true }, Marks(), idleMs = 700)
        // Work that keeps coming keeps it open.
        repeat(12) { assertNotNull(net.ask()); delay(100) }
        assertEquals(1, opened.size); assertFalse(opened[0].closed)
        repeat(100) { if (!opened[0].closed) delay(50) }; assertTrue(opened[0].closed)
        assertNotNull(net.ask()); assertEquals(2, opened.size)
    }

    @Test fun closingWaitsForThePictureInHand() = runBlocking {
        val opened = ArrayList<Fake>()
        val net = LookNet(scope, { file }, { Fake(200).also { opened += it } }, { true }, Marks())
        val run = async(Dispatchers.Default) { net.ask() }
        while (opened.isEmpty() || opened[0].at.get() == 0) delay(5)
        net.close()
        assertTrue(opened[0].closed); assertFalse(opened[0].closedWhileBusy); assertNotNull(run.await())
        net.close() // Closed already: nothing to do.
    }

    @Test fun withoutTheFileOrTheRoomItIsNotOpened() = runBlocking {
        val g = Marks(); val opens = AtomicInteger(); var there: File? = null; var roomy = false
        val net = LookNet(scope, { there }, { opens.incrementAndGet(); Fake() }, { roomy }, g)
        assertNull(net.ask()); there = file; assertNull(net.ask())
        assertEquals(0, opens.get()); assertTrue(g.said.isEmpty())
        roomy = true; assertNotNull(net.ask()) // No harm done: it works as soon as both are there.
    }

    @Test fun aLibraryThatDoesNotStartTurnsItOff() = runBlocking {
        for (e in listOf(UnsatisfiedLinkError(), NoClassDefFoundError(), ExceptionInInitializerError())) {
            val g = Marks(); val opens = AtomicInteger()
            val net = LookNet<LongArray>(scope, { file }, { opens.incrementAndGet(); throw e }, { true }, g, restMs = 0)
            repeat(3) { assertNull(net.ask()) }
            assertEquals(1, opens.get()); assertEquals(listOf("opening", "survived", "refuse"), g.said)
        }
    }

    @Test fun aDamagedFileIsNotHeldAgainstTheNextOne() = runBlocking {
        val g = Marks(sound = false); var bad = true; var there: File? = file
        val net = LookNet(scope, { there }, { if (bad) error("not a model") else Fake() }, { true }, g)
        assertNull(net.ask()); assertEquals(listOf("opening", "survived", "sound?"), g.said)
        there = null; assertNull(net.ask())
        there = file; bad = false; assertNotNull(net.ask())
    }

    @Test fun shortOfMemoryItRestsAndTriesAgain() = runBlocking {
        val g = Marks(); val opens = AtomicInteger(); var full = true
        val net = LookNet(scope, { file }, { opens.incrementAndGet(); if (full) throw OutOfMemoryError() else Fake() }, { true }, g, restMs = 200)
        assertNull(net.ask()); full = false; assertNull(net.ask()); assertEquals("Not at once", 1, opens.get())
        delay(300); assertNotNull(net.ask())
        // However often: it never turns the check off.
        val never = LookNet<LongArray>(scope, { file }, { opens.incrementAndGet(); throw OutOfMemoryError() }, { true }, g, restMs = 0)
        repeat(6) { assertNull(never.ask()) }; assertEquals(8, opens.get()); assertFalse("refuse" in g.said)
    }

    @Test fun aFailureInUseClosesItAndThreeInARowTurnItOff() = runBlocking {
        val g = Marks(); val opened = ArrayList<Fake>(); var bad = true
        val net = LookNet(scope, { file }, { Fake(said = { if (bad) error("bad") else floatArrayOf(1f) }).also { opened += it } }, { true }, g, restMs = 0)
        repeat(2) { assertNull(net.ask()) }
        assertEquals("An error is no crash", listOf("opening", "survived", "opening", "survived"), g.said)
        assertTrue(opened.all { it.closed }); bad = false; assertNotNull(net.ask()); bad = true
        repeat(2) { assertNull(net.ask()) }; assertFalse("A success in between starts the count again", "refuse" in g.said)
        assertNull(net.ask()); assertTrue("refuse" in g.said)
        val n = opened.size; bad = false; assertNull(net.ask()); assertEquals(n, opened.size)
    }

    @Test fun anAnswerThatIsNoneIsNull() = runBlocking {
        for (v in listOf(FloatArray(4), floatArrayOf(Float.NaN, 1f), floatArrayOf(Float.POSITIVE_INFINITY)))
            assertNull(LookNet(scope, { file }, { Fake(said = { v }) }, { true }, Marks()).ask())
    }

    @Test fun aCheckOfTheFileIsFinishedWhoeverStopsWaiting() = runBlocking {
        val opens = AtomicInteger(); val checked = AtomicInteger()
        val g = object : LookNet.Guard { override fun opening() {}; override fun survived() {}; override fun refuse() {}; override suspend fun sound(): Boolean { delay(200); checked.incrementAndGet(); return true } }
        val net = LookNet<LongArray>(scope, { file }, { opens.incrementAndGet(); error("not now") }, { true }, g)
        repeat(3) { val j = launch(Dispatchers.Default) { net.ask() }; while (opens.get() == 0) delay(5); delay(50); j.cancelAndJoin() }
        assertEquals("Opened once, checked once, and then it rests", 1 to 1, opens.get() to checked.get()); assertTrue(net.resting)
    }

    @Test fun offTheScreenItWaitsInsteadOfOpeningAgain() = runBlocking {
        val shown = MutableStateFlow(true); val opened = ArrayList<Fake>()
        val net = LookNet(scope, { file }, { Fake(10).also { opened += it } }, { true }, Marks(), { shown.first { it } })
        assertNotNull(net.ask()); shown.value = false; net.close()
        val rest = List(10) { async(Dispatchers.Default) { net.ask() } }
        delay(300); assertEquals(1, opened.size); assertTrue(rest.none { it.isCompleted })
        shown.value = true; assertTrue(withTimeout(5000) { rest.awaitAll() }.all { it != null }); assertEquals(2, opened.size)
    }

    /** It closes two seconds after the app has left, whoever still waits: those wait for the app then, and don't open it again. */
    @Test fun whoStillWaitsWhenTheAppLeavesDoesntOpenItAgain() = runBlocking {
        val shown = MutableStateFlow(true); val opened = java.util.Collections.synchronizedList(ArrayList<Fake>())
        val net = LookNet(scope, { file }, { Fake(500).also { opened += it } }, { true }, Marks(), { shown.first { it } }, here = { shown.value })
        val rest = List(8) { async(Dispatchers.Default) { net.ask() } }
        while (opened.isEmpty()) delay(5)
        delay(100); shown.value = false; withTimeout(4000) { net.close() }
        delay(1200); assertEquals(1, opened.size); assertTrue(opened[0].closed); assertTrue(rest.any { it.isCompleted } && rest.any { !it.isCompleted })
        net.warm(shown); assertEquals("Nor ahead of time", 1, opened.size)
        shown.value = true; assertTrue(withTimeout(8000) { rest.awaitAll() }.all { it != null }); assertEquals(2, opened.size)
    }
    /** The app leaves just as the model is to be opened ahead. */
    private suspend fun LookNet<LongArray>.warm(shown: MutableStateFlow<Boolean>) { val j = scope.launch { warm() }; delay(50); j.cancel(); assertFalse(shown.value) }

    @Test fun whoStopsWaitingIsLetGo() = runBlocking {
        val net = LookNet(scope, { file }, { Fake(100) }, { true }, Marks())
        val jobs = List(20) { launch(Dispatchers.Default) { net.ask() } }
        delay(50); jobs.forEach { it.cancel() }
        val from = System.nanoTime(); assertNotNull(net.ask())
        assertTrue("The others' turns are gone", System.nanoTime() - from < 1_500_000_000)
    }
}

/** The same with Android around it: the app's own picture loader, made-up pictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class)
class LookTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // (With the app off the screen nothing is looked at.)
    @Before fun onScreen() { RedGrabApp.inFront = true }
    @After fun offScreen() { RedGrabApp.inFront = false }
    private fun clip(id: String, thumb: String?, hd: String? = null, sd: String? = null) = Clip(id = id, hd = hd, sd = sd, thumb = thumb, duration = 5.0, width = 1, height = 1, hasAudio = false, user = "maker", created = 0, sources = emptySet())

    private class Heard<Q> : LookEngine<Q> {
        val asked: MutableList<Q> = java.util.Collections.synchronizedList(ArrayList<Q>())
        override fun run(q: Q): FloatArray { asked += q; return floatArrayOf(0f, 2f) }
        override fun close() {}
    }
    /** Answers as [answer] says. */
    private fun <Q> says(answer: () -> FloatArray) = object : LookEngine<Q> { override fun run(q: Q) = answer(); override fun close() {} }
    private val none = object : LookNet.Guard { override fun opening() {}; override fun survived() {}; override suspend fun sound() = true; override fun refuse() {} }
    private fun <Q> net(e: LookEngine<Q>, restMs: Long = 30_000) = LookNet(scope, { File("there") }, { e }, { true }, none, restMs = restMs)
    private val pace = LookPace()
    private fun looker(e: LookEngine<FloatArray>, words: LookEngine<LongArray> = says { error("not asked for") }, restMs: Long = 30_000) = PhoneLooker(app, scope, net(e, restMs), net(words), pace = pace) { true }

    private fun drawn(w: Int, h: Int): Pair<IntArray, String> {
        val px = IntArray(w * h) { val x = it % w; val y = it / w; (0xff shl 24) or ((x * 255 / w) shl 16) or ((y * 255 / h) shl 8) or ((x + y) % 256) }
        val f = File.createTempFile("look", ".png", app.cacheDir)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return px to "file://${f.path}"
    }

    @Test fun thePreviewReachesTheModelUntouched() = runBlocking {
        val e = Heard<FloatArray>(); val l = looker(e)
        val (px, at) = drawn(480, 270)
        assertArrayEquals(floatArrayOf(0f, 1f), l.picture(clip("a", at)), 0f)
        assertArrayEquals(Squash.toInput(px, 480, 270), e.asked.single(), 0f)
        // Seen before: neither loaded nor judged again.
        File(at.removePrefix("file://")).delete()
        assertNotNull(l.picture(clip("a", at))); assertEquals(1, e.asked.size); assertEquals("1 clip looked at, 0 videos, 0 in vain", pace.line()!!.substringBefore(", a "))
        // Nothing to look at.
        assertNull(l.picture(clip("b", at))); assertNull(l.picture(clip("c", null)))
        assertEquals(emptyList<FloatArray>(), l.moments(clip("d", null, hd = "https://example.net/a.jpg"))); assertEquals(1, e.asked.size)
    }

    @Test fun aHugePictureIsReadSmaller() = runBlocking {
        val e = Heard<FloatArray>(); val l = looker(e)
        val (px, at) = drawn(3200, 1800)
        assertNotNull(l.picture(clip("a", at)))
        // The same picture all the same: close to what the whole of it gives.
        val whole = Squash.toInput(px, 3200, 1800); val got = e.asked.single()!!
        val n = Squash.SIDE * Squash.SIDE // red and green; blue is a pattern as fine as the pixels
        val off = (0 until 2 * n).map { abs(whole[it] - got[it]) }.average()
        assertTrue("$off", off < .02)
    }

    private fun pngs() = LocalServer(false) { Thread.sleep(100); Answer(200, File(drawn(300, 200).second.removePrefix("file://")).readBytes(), mapOf("Content-Type" to "image/png")) }

    @Test fun aPreviewIsFetchedOnceWhoeverAsksForIt() = runBlocking {
        pngs().use { s ->
            val e = Heard<FloatArray>(); val l = looker(e); val c = clip("a", s.at("127.0.0.1"))
            assertTrue(List(4) { async(Dispatchers.Default) { l.picture(c) } }.awaitAll().all { it != null })
            assertEquals("Looked at once", 1, e.asked.size); assertEquals(1, s.asked.size)
            // The tile that shows it afterwards has it from the phone.
            assertTrue(SingletonImageLoader.get(app).execute(ImageRequest.Builder(app).data(c.thumb).size(100).build()) is SuccessResult); assertEquals(1, s.asked.size)
            // Who comes second isn't let down when the first leaves.
            val d = clip("d", s.at("127.0.0.1") + "/d"); val first = launch(Dispatchers.Default) { l.picture(d) }
            while (s.asked.size < 2) delay(5)
            val second = async(Dispatchers.Default) { l.picture(d) }; delay(30); first.cancel(); assertNotNull(second.await())
        }
    }

    private fun filmed(vararg at: Long) {
        ShadowMediaMetadataRetriever.addMetadata("MediaDataSource", MediaMetadataRetriever.METADATA_KEY_DURATION, "10000")
        for ((i, t) in at.withIndex()) ShadowMediaMetadataRetriever.addFrame("MediaDataSource", t, Bitmap.createBitmap(50, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff000000.toInt() + 60 * i) })
    }

    @Test fun theMomentsOfAVideo() = runBlocking {
        filmed(1_200_000, 3_700_000, 6_200_000)
        val c = clip("a", null, sd = "https://example.net/a.mp4"); val e = Heard<FloatArray>(); val l = looker(e)
        assertEquals(3, l.moments(c)!!.size); assertEquals(3, e.asked.size)
        assertArrayEquals(Squash.toInput(IntArray(2000) { 0xff000000.toInt() + 60 }, 50, 40), e.asked[0], 0f)
        l.moments(c); assertEquals("Seen before", 3, e.asked.size); assertEquals("0 clips looked at, 1 video, 0 in vain", pace.line()!!.substringBefore(", a "))
        // The model fails at the second one. That is no reason to go by the first alone from then on.
        val n = AtomicInteger(); val m = looker(says { if (n.incrementAndGet() == 2) error("once") else floatArrayOf(1f) }, restMs = 0)
        assertNull("not by the first alone", m.moments(c)); assertEquals(3, m.moments(c)!!.size)
    }

    /** What settles a clip ends the reading of its video; who needs more later has only the rest looked at. */
    @Test fun aVideoIsLookedAtNoFurtherThanNeeded() = runBlocking {
        filmed(1_200_000, 3_700_000, 6_200_000)
        val c = clip("a", null, sd = "https://example.net/a.mp4"); val e = Heard<FloatArray>(); val l = looker(e)
        assertEquals(1, l.moments(c) { true }!!.size); assertEquals(1, e.asked.size)
        assertEquals("in memory", 1, l.moments(c) { it.size == 1 }!!.size); assertEquals(1, e.asked.size)
        assertEquals(2, l.moments(c) { it.size == 2 }!!.size); assertEquals(2, e.asked.size)
        assertEquals(3, l.moments(c)!!.size); assertEquals(3, e.asked.size)
        // The most telling one first, and each of them once.
        assertEquals(listOf(60, 0, 120).map { b -> Squash.toInput(IntArray(2000) { 0xff000000.toInt() + b }, 50, 40).toList() }, e.asked.map { it!!.toList() })
        assertEquals("all of them are there", 3, l.moments(c) { true }!!.size); assertEquals(3, e.asked.size); assertEquals("0 clips looked at, 1 video, 0 in vain", pace.line()!!.substringBefore(", a "))
        // The same picture for two moments is looked at once and counts twice.
        filmed(1_200_000, 3_700_000, 6_200_000); ShadowMediaMetadataRetriever.addFrame("MediaDataSource", 6_200_000L, Bitmap.createBitmap(50, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff000000.toInt() + 60) })
        assertEquals(3, l.moments(clip("b", null, sd = "https://example.net/b.mp4"))!!.size); assertEquals(5, e.asked.size)
        // The model fails while the rest is looked at: what was known stays, and the rest is asked for again.
        val n = AtomicInteger(); val m = looker(says { if (n.incrementAndGet() == 2) error("once") else floatArrayOf(1f) }, restMs = 0)
        assertEquals(1, m.moments(c) { true }!!.size); assertNull("one is no answer to who wants more", m.moments(c)); assertEquals("and stays one to who doesn't", 1, m.moments(c) { true }!!.size); assertEquals(3, m.moments(c)!!.size); assertEquals(4, n.get())
    }

    /** Android's reader with a video it can make nothing of: it reads here and there and gives up. */
    @Implements(MediaMetadataRetriever::class) class GivesUp {
        @Implementation protected fun setDataSource(s: MediaDataSource) { val b = ByteArray(1000); for (i in 0..3) s.readAt(i * 200_000L, b, 0, 1000); throw RuntimeException("not a video") }
    }

    @Test @Config(shadows = [GivesUp::class]) fun aVideoIsNotReadInVainTwice() = runBlocking {
        val film = ByteArray(1_000_000)
        LocalServer(false) { a -> val (f, t) = a.headers.getValue("range").removePrefix("bytes=").split('-').map { it.toInt() }; Answer(206, film.copyOfRange(f, minOf(t + 1, film.size)), mapOf("Content-Range" to "bytes $f-${minOf(t, film.size - 1)}/${film.size}")) }.use { s ->
            val c = clip("a", null, sd = s.at("127.0.0.1"))
            // Not at all while the model can't be used: what came would be of no use.
            var bad = true; val l = looker(says { if (bad) error("bad") else floatArrayOf(1f) }, restMs = 1000)
            assertNull(l.picture(clip("b", drawn(50, 50).second))); assertNull(l.moments(c)); assertEquals(0, s.asked.size)
            bad = false; delay(1100)
            assertEquals(0, l.moments(c)!!.size); assertEquals(4, s.asked.size)
            assertEquals(0, l.moments(c)!!.size); assertEquals(4, s.asked.size)
        }
    }

    /** Android's reader, with a video it can read: it reads here and there. */
    @Implements(MediaMetadataRetriever::class) class Reads {
        @Implementation protected fun setDataSource(s: MediaDataSource) { val b = ByteArray(1000); for (i in 0..3) s.readAt(i * 200_000L, b, 0, 1000) }
        @Implementation protected fun extractMetadata(k: Int): String? = when (k) { 9 -> "10000"; 18 -> "50"; 19 -> "40"; else -> null }
        @Implementation protected fun getFrameAtTime(t: Long, o: Int, p: MediaMetadataRetriever.BitmapParams): Bitmap = Bitmap.createBitmap(50, 40, Bitmap.Config.ARGB_8888)
        @Implementation protected fun release() {}
    }

    /** While there is no room for the model, a video isn't fetched: what came would be of no use, and it would be fetched again. */
    @Test @Config(shadows = [Reads::class]) fun withoutRoomForTheModelNoVideoIsRead() = runBlocking {
        val film = ByteArray(1_000_000)
        LocalServer(false) { a -> val (f, t) = a.headers.getValue("range").removePrefix("bytes=").split('-').map { it.toInt() }; Answer(206, film.copyOfRange(f, minOf(t + 1, film.size)), mapOf("Content-Range" to "bytes $f-${minOf(t, film.size - 1)}/${film.size}")) }.use { s ->
            val c = clip("a", null, sd = s.at("127.0.0.1")); var room = false
            val l = PhoneLooker(app, scope, LookNet<FloatArray>(scope, { File("there") }, { says { floatArrayOf(1f) } }, { room }, none), net(says { error("not asked for") })) { true }
            repeat(5) { assertNull(l.moments(c)) }
            assertEquals("the video was read although nothing could be looked at", 0, s.asked.size)
            room = true; assertEquals(3, l.moments(c)!!.size)
            // Open already: it needs no more room.
            room = false; assertEquals(3, l.moments(clip("b", null, sd = s.at("127.0.0.1")))!!.size)
        }
    }

    @Test fun leavingTheScreenAndComingBack() = runBlocking {
        LookModel.restartForTests(library = true); zeros(File(look, PICTURE), LookModel.BYTES)
        shadowOf(app.getSystemService(ActivityManager::class.java)).setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 4L shl 30; threshold = 1 })
        val opened = AtomicInteger(); val closed = AtomicInteger()
        PictureCheck.restartForTests { opened.incrementAndGet(); object : LookEngine<FloatArray> { override fun run(q: FloatArray) = floatArrayOf(1f); override fun close() { closed.incrementAndGet() } } }
        try {
            // Asked for the first time with the app away, as when the model has come meanwhile.
            val at = drawn(60, 50).second; RedGrabApp.inFront = false
            val l = PictureCheck.of(app); val a = async(Dispatchers.Default) { l.picture(clip("a", at)) }
            delay(300); assertFalse(a.isCompleted); assertEquals(0, opened.get())
            RedGrabApp.inFront = true; assertNotNull(withTimeout(5000) { a.await() }); assertEquals(1, opened.get())
            // Left, and Android says nothing of it: it doesn't while a download or a backup goes on.
            RedGrabApp.inFront = false
            repeat(100) { if (closed.get() == 0) delay(20) }; assertEquals(1, closed.get())
            // How fast it was goes to the log then.
            assertTrue(AppLog.read().lines().any { Regex(".*Picture check: \\d+ clips? looked at, .* in vain, one look .*").matches(it) })
            val b = async(Dispatchers.Default) { l.picture(clip("b", at)) }
            delay(300); assertFalse(b.isCompleted); assertEquals(1, opened.get())
            RedGrabApp.inFront = true
            assertNotNull(withTimeout(5000) { b.await() }); assertEquals(2, opened.get())
            // Said late, with the app on the screen again: closed, and nobody is kept waiting.
            app.onTrimMemory(20); repeat(100) { if (closed.get() == 1) delay(20) }; assertEquals(2, closed.get())
            assertNotNull(withTimeout(5000) { l.picture(clip("c", at)) })
            // Too little memory left to open it.
            PictureCheck.close(); shadowOf(app.getSystemService(ActivityManager::class.java)).setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 200L shl 20; threshold = 1 })
            assertNull(l.picture(clip("d", at)))
        } finally { PictureCheck.restartForTests(); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    @Test fun aSentenceGoesInAsNumbers() = runBlocking {
        val e = Heard<LongArray>(); val l = looker(says { error("not asked for") }, e)
        assertNotNull(l.sentence("a dog")); assertNotNull(l.sentence("a dog"))
        assertEquals(listOf(49406L, 320L, 1929L, 49407L), e.asked.single().toList())
    }

    @Test fun withoutTheLibraryNothingHappensAndNothingIsFetched() = runBlocking {
        LookModel.restartForTests(library = false) // a phone with another processor
        assertFalse(LookModel.supported(app)); assertFalse(PictureCheck.ready(app))
        assertEquals(LookModel.State.Unsupported, LookModel.state(app).value)
        LookModel.start(app)
        assertEquals(LookModel.State.Unsupported, LookModel.state(app).value)
        val l = PictureCheck.of(app)
        assertNull(l.picture(clip("a", drawn(50, 50).second))); assertNull(l.sentence("a dog")); assertNull(l.moments(clip("a", null, hd = "https://example.net/a.mp4")))
        app.onTrimMemory(80); PictureCheck.close(); LookModel.remove(app)
        assertEquals(0L, LookModel.bytes(app)); assertEquals(LookModel.State.Unsupported, LookModel.state(app).value)
        PictureCheck.forTests = object : Looker { override suspend fun picture(c: Clip) = null; override suspend fun moments(c: Clip) = emptyList<FloatArray>(); override suspend fun sentence(s: String) = null }
        try { assertTrue(PictureCheck.ready(app)); assertTrue(PictureCheck.of(app) === PictureCheck.forTests) } finally { PictureCheck.forTests = null }
    }

    private val PICTURE = "picture-da51766f.onnx"; private val WORDS = "words-4a94af0d.onnx"
    private val look get() = File(app.noBackupFilesDir, "look").apply { mkdirs() }
    private fun zeros(f: File, n: Long) = java.io.RandomAccessFile(f, "rw").use { it.setLength(n) }

    @Test fun theStateFollowsTheDownload() = runBlocking {
        LookModel.restartForTests(library = true)
        val state = LookModel.state(app); assertEquals(LookModel.State.Missing, state.value)
        // A file of nothing but zeros that is there except for its end.
        val end = 1000L; val whole = MessageDigest.getInstance("SHA-256").let { d -> val b = ByteArray(1 shl 20); var n = LookModel.BYTES; while (n > 0) { val k = minOf(n, b.size.toLong()); d.update(b, 0, k.toInt()); n -= k }; d.digest().joinToString("") { "%02x".format(it) } }
        var code = 503
        val http = OkHttpClient.Builder().addInterceptor { c ->
            assertEquals("bytes=${LookModel.BYTES - end}-", c.request().header("Range"))
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").header("Content-Range", "bytes ${LookModel.BYTES - end}-${LookModel.BYTES - 1}/${LookModel.BYTES}").body(ByteArray(if (code == 206) end.toInt() else 0).toResponseBody()).build()
        }.build()
        var name = ""
        LookModel.fetcherForTests = { f -> name = f.name; look; zeros(File(f.path + ".part"), LookModel.BYTES - end); CheckedFetch(http, "https://example.net/file", LookModel.BYTES, whole, f) { Long.MAX_VALUE } }
        try {
            repeat(LookModel.TRIES - 1) { LookModel.attempt(app) {}; assertEquals(LookModel.State.Waiting, state.value) }
            LookModel.attempt(app) {}; assertEquals(LookModel.State.Failed("Couldn't be downloaded"), state.value)
            code = 403; LookModel.attempt(app) {}; assertEquals(LookModel.State.Failed("The server refused it (HTTP 403)"), state.value)
            assertNull(LookModel.file(app)); assertFalse(PictureCheck.ready(app)); assertEquals("Shown in Settings, unfinished as it is", LookModel.BYTES - end, LookModel.bytes(app))
            code = 206; val heard = ArrayList<Int>()
            assertEquals(CheckedFetch.End.Done, LookModel.attempt(app) { heard += it })
            assertEquals(LookModel.State.Ready, state.value); assertEquals(100, heard.last()); assertEquals(name, LookModel.file(app)!!.name)
            assertTrue(PictureCheck.ready(app)); assertEquals(LookModel.BYTES, LookModel.bytes(app))
            LookModel.start(app); assertEquals("There is nothing to start", LookModel.State.Ready, state.value)
            LookModel.restartForTests(library = true); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
            LookModel.remove(app)
            assertEquals(LookModel.State.Missing, state.value); assertEquals(0L, LookModel.bytes(app)); assertFalse(PictureCheck.ready(app))
        } finally { LookModel.fetcherForTests = null; LookModel.restartForTests(library = false) }
    }

    /** A fetch that finds a file of nothing but zeros there except for its last [end] bytes, and gets those. */
    private fun almostThere(end: Int = 1000) = { f: File ->
        val size = LookHalf.entries.single { it.file == f.name }.bytes
        val whole = MessageDigest.getInstance("SHA-256").let { d -> val b = ByteArray(1 shl 20); var n = size; while (n > 0) { val k = minOf(n, b.size.toLong()); d.update(b, 0, k.toInt()); n -= k }; d.digest().joinToString("") { "%02x".format(it) } }
        val http = OkHttpClient.Builder().addInterceptor { c ->
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(206).message("x").header("Content-Range", "bytes ${size - end}-${size - 1}/$size").body(ByteArray(end).toResponseBody()).build()
        }.build()
        look; File(f.path + ".part").let { it.delete(); zeros(it, size - end) }; CheckedFetch(http, "https://example.net/file", size, whole, f) { Long.MAX_VALUE }
    }

    @Test fun eachHalfIsFetchedByItselfAndLeavesTheOtherAlone() = runBlocking {
        LookModel.restartForTests(library = true)
        val picture = LookModel.state(app); val words = LookModel.state(app, LookHalf.Words)
        LookModel.fetcherForTests = almostThere()
        try {
            // The picture half is half there; a file of an older version of the app, and what it left, are of no use to anybody.
            File(look, PICTURE + ".part").writeText("the beginning"); val mark = File(look, "picture-opening").apply { writeText("1") }
            val older = listOf("model-05d070c8.onnx", "model-05d070c8.onnx.part", "opening", "words-00000000.onnx").map { File(look, it).apply { writeText("older") } }
            var first: LookModel.State? = null
            assertEquals(CheckedFetch.End.Done, LookModel.attempt(app, LookHalf.Words) { if (first == null) first = words.value })
            assertEquals("Of its own size", LookHalf.Words.bytes, (first as LookModel.State.Fetching).whole); assertEquals(99, (first as LookModel.State.Fetching).percent)
            assertEquals(LookModel.State.Ready, words.value); assertEquals(LookModel.State.Missing, picture.value)
            assertEquals(WORDS, LookModel.file(app, LookHalf.Words)!!.name); assertNull(LookModel.file(app)); assertFalse("Words alone are no picture check", PictureCheck.ready(app))
            assertEquals("the beginning", File(look, PICTURE + ".part").readText()); assertTrue(mark.exists()); assertTrue(older.none { it.exists() })
            assertEquals(CheckedFetch.End.Done, LookModel.attempt(app) {})
            assertEquals(LookModel.State.Ready, picture.value); assertTrue(PictureCheck.ready(app)); assertNotNull(LookModel.file(app, LookHalf.Words))
            assertTrue(mark.delete()); assertEquals(LookHalf.entries.sumOf { it.bytes }, LookModel.bytes(app))
            // One that is damaged goes alone, and one that doesn't work is off alone.
            assertFalse(LookModel.guard(app, LookHalf.Words).let { LookModel.fetcherForTests = null; it.sound() })
            assertEquals(LookModel.State.Failed("The file was damaged"), words.value); assertTrue(PictureCheck.ready(app)); assertEquals(LookModel.BYTES, LookModel.bytes(app))
            LookModel.guard(app, LookHalf.Words).refuse(); assertEquals(LookModel.State.Unsupported, words.value); assertTrue(LookModel.supported(app)); assertTrue(PictureCheck.ready(app))
            LookModel.restartForTests(library = true); LookModel.state(app); LookModel.state(app, LookHalf.Words)
            zeros(File(look, WORDS), LookHalf.Words.bytes); LookModel.remove(app)
            assertEquals(0L, LookModel.bytes(app)); assertEquals(LookModel.State.Missing, picture.value); assertEquals(LookModel.State.Missing, words.value)
        } finally { LookModel.fetcherForTests = null; look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** The one before fails, and then the new one comes: it has its own three tries. And what answers with no number at all doesn't work either. */
    @Test fun eachFileIsHeldToWhatItDidItself() = runBlocking {
        val old = File(look, LookHalf.Picture.old!!); val before = LookHalf.Picture.before!!.bytes; val new = File(look, PICTURE); val opened = java.util.Collections.synchronizedList(ArrayList<String>())
        val sound = object : LookNet.Guard by LookModel.guard(app) { override suspend fun sound() = true }; var bad = 0; var none = false
        fun net() = LookNet<FloatArray>(scope, { LookModel.file(app) }, { f -> opened += f.name; says { if (none && f == new) floatArrayOf(Float.NaN) else if (bad > 0) { bad--; error("bad") } else floatArrayOf(1f) } }, { true }, sound, restMs = 0)
        suspend fun LookNet<FloatArray>.ask() = run(floatArrayOf(0f))
        fun again() { look.deleteRecursively(); look.mkdirs(); LookModel.restartForTests(library = true); zeros(old, before); LookModel.state(app); opened.clear(); LookModel.fetcherForTests = almostThere() }
        try {
            again(); var n = net(); bad = 3; repeat(2) { assertNull(n.ask()) }; LookModel.attempt(app) {}; n.close()
            assertNull(n.ask()); assertEquals("the first time", new, LookModel.file(app)); assertNotNull(n.ask()); assertEquals(listOf(old.name, old.name, new.name, new.name), opened); assertFalse(old.exists())
            // It comes while the one before is open, and that fails for the third time: the new one was never tried.
            again(); n = net(); assertNotNull(n.ask()); bad = 3; repeat(2) { assertNull(n.ask()) }; bad = 0; assertNotNull(n.ask()); bad = 2; repeat(2) { assertNull(n.ask()) }; bad = 1
            zeros(new, LookModel.BYTES); LookModel.newer().let { assertNull(it.value) }; n.ask(); assertEquals(new, LookModel.file(app)); assertNotNull(n.ask()); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
            again(); n = net(); none = true; zeros(new, LookModel.BYTES); repeat(3) { assertNull(n.ask()) }; assertNotNull("the one before goes on", n.ask()); assertEquals(old, LookModel.file(app)); assertFalse(new.exists())
            // A job that Android still had from before: what doesn't work here isn't fetched once more.
            assertEquals(CheckedFetch.End.Stop("It doesn't work on this phone"), LookModel.attempt(app) {}); assertEquals(old, LookModel.file(app)); assertFalse(new.exists()); assertNull(LookModel.newer().value); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
        } finally { LookModel.fetcherForTests = null; LookModel.remove(app); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** The new file has come, and nobody wants the check any more: no next picture takes the one before away, so it goes at once. */
    @Test fun bothFilesDontStayForNobody() = runBlocking {
        LookModel.restartForTests(library = true); runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
        val old = File(look, LookHalf.Picture.old!!)
        try {
            zeros(old, LookHalf.Picture.before!!.bytes); LookModel.state(app); LookModel.stopRenewing(app); assertTrue("the only one there is", old.exists())
            LookModel.fetcherForTests = almostThere(); LookModel.attempt(app) {}; assertTrue(old.exists()); LookModel.stopRenewing(app)
            assertEquals(listOf(PICTURE), look.list()!!.toList()); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
        } finally { LookModel.fetcherForTests = null; LookModel.remove(app); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** The app is newer than the file on the phone. */
    @Test fun theFileThatIsThereDoesItsWorkUntilTheNewOneHasCome() = runBlocking {
        LookModel.restartForTests(library = true); runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
        val old = File(look, LookHalf.Picture.old!!); val before = LookHalf.Picture.before!!.bytes; val new = File(look, PICTURE)
        shadowOf(app.getSystemService(ActivityManager::class.java)).setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 4L shl 30; threshold = 1 })
        val opened = java.util.Collections.synchronizedList(ArrayList<String>())
        PictureCheck.restartForTests(words = { says { floatArrayOf(1f) } }) { f -> opened += f.name; says { floatArrayOf(1f) } }
        try {
            zeros(old, before); val state = LookModel.state(app); val newer = LookModel.newer()
            assertEquals(LookModel.State.Ready, state.value); assertEquals(old, LookModel.file(app)); assertNull(newer.value)
            val l = PictureCheck.of(app); val thumb = drawn(60, 50).second; assertNotNull(l.picture(clip("a", thumb)))
            // By itself it waits for Wi-Fi, and is asked for once; by hand it doesn't wait.
            LookModel.renew(app); LookModel.renew(app); assertEquals(LookModel.State.Missing, newer.value)
            LookModel.renew(app, now = true); assertEquals(LookModel.State.Waiting, newer.value); assertEquals(LookModel.State.Ready, state.value)
            // It doesn't come yet: the picture check goes on, and the other half's download leaves the old file alone.
            LookModel.fetcherForTests = { f -> CheckedFetch(LookModel.plainClient(), "https://127.0.0.1:1/file", LookModel.BYTES, "00", f) { Long.MAX_VALUE } }
            repeat(LookModel.TRIES) { LookModel.attempt(app) {} }; assertEquals(LookModel.State.Failed("Couldn't be downloaded"), newer.value); assertEquals(LookModel.State.Ready, state.value)
            LookModel.fetcherForTests = almostThere(); LookModel.attempt(app, LookHalf.Words) {}; LookModel.remove(app, listOf(LookHalf.Words)); assertTrue(old.exists()); File(look, "removed").delete()
            assertNotNull(l.picture(clip("b", thumb))); assertEquals(listOf(old.name), opened)
            // There it is: the next picture is looked at with it, and the old one is gone.
            val seen = java.util.Collections.synchronizedSet(HashSet<LookModel.State>())
            // (Settings measures what is there at the moment "newer" is over: the old one doesn't count by then.)
            val left = java.util.Collections.synchronizedList(ArrayList<Long>()); val watch = launch(Dispatchers.Unconfined) { newer.collect { if (it == null) left += LookModel.bytes(app) } }
            assertEquals(CheckedFetch.End.Done, LookModel.attempt(app) { seen += state.value; seen += newer.value!! })
            assertTrue(LookModel.State.Ready in seen && seen.any { it is LookModel.State.Fetching }); assertNull(newer.value); assertEquals(LookModel.State.Ready, state.value)
            watch.cancel(); assertEquals(listOf(LookModel.BYTES), left)
            assertTrue("kept until the new one has answered", old.exists()); assertEquals(new, LookModel.file(app)); assertNotNull(l.picture(clip("c", thumb))); assertFalse(old.exists()); assertEquals(listOf(old.name, new.name), opened)
            // The app was closed between the two: nothing is fetched again, and the old one goes with the next answer.
            LookModel.restartForTests(library = true); PictureCheck.close(); zeros(old, before); LookModel.state(app); assertEquals(new, LookModel.file(app)); LookModel.renew(app); assertNull(newer.value)
            assertNotNull(l.picture(clip("d", thumb))); assertFalse(old.exists())
            // Only the old one there, and damaged: that is said, and the new one is what "Try again" fetches.
            new.delete(); zeros(old, before); LookModel.fetcherForTests = null; assertFalse(LookModel.guard(app).sound()); assertFalse(old.exists()); assertEquals(LookModel.State.Failed("The file was damaged"), state.value)
            LookModel.start(app); assertEquals(LookModel.State.Waiting, state.value)
            // Not finished, or of another length: of no use to anybody.
            zeros(old, before - 1); assertNull(LookModel.file(app)); LookModel.renew(app); assertNull(newer.value)
        } finally { LookModel.fetcherForTests = null; LookModel.remove(app); PictureCheck.restartForTests(); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** The check made the app close, or can't run here: that a newer file has come changes nothing about that, and is not to hide it. */
    @Test fun aNewerFileDoesntHideThatTheCheckIsOff() = runBlocking {
        val mark = File(look, "picture-opening"); val old = File(look, LookHalf.Picture.old!!); val before = LookHalf.Picture.before!!.bytes
        try {
            zeros(old, before); mark.writeText("11"); LookModel.restartForTests(library = true); val state = LookModel.state(app)
            val closed = LookModel.State.Failed("It made the app close"); assertEquals(closed, state.value); LookModel.renew(app); assertNull(LookModel.newer().value)
            LookModel.fetcherForTests = almostThere(); assertEquals(CheckedFetch.End.Done, LookModel.attempt(app) {})
            assertEquals(closed, state.value); assertNull(LookModel.file(app)); assertNull(LookModel.newer().value)
            // "Try again" then has all it needs.
            LookModel.start(app); assertEquals(LookModel.State.Ready, state.value); assertEquals(File(look, PICTURE), LookModel.file(app))
            // The library is refused while the new file is still coming.
            File(look, PICTURE).delete(); mark.delete(); zeros(old, before); LookModel.restartForTests(library = true); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
            var told = false; LookModel.attempt(app) { if (!told) { told = true; LookModel.guard(app).refuse() } }
            assertTrue(told); assertEquals(LookModel.State.Unsupported, state.value); assertNull(LookModel.file(app))
        } finally { LookModel.fetcherForTests = null; LookModel.remove(app); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** The new file can't be used on this phone, or makes the app close: the one before goes on doing its work, and the new one isn't fetched again. */
    @Test fun aNewFileThatDoesntWorkHereGivesWayToTheOneBefore() = runBlocking {
        LookModel.restartForTests(library = true); runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
        val old = File(look, LookHalf.Picture.old!!); val before = LookHalf.Picture.before!!.bytes; val new = File(look, PICTURE); val mark = File(look, "picture-opening")
        val none = object : LookNet.Guard by LookModel.guard(app) { override suspend fun sound() = true }
        var broken = "opening"; val opened = java.util.Collections.synchronizedList(ArrayList<String>())
        fun net() = LookNet<FloatArray>(scope, { LookModel.file(app) }, { f -> opened += f.name; if (f == new && broken == "opening") error("not on this phone"); says { if (f == new) error("not on this phone") else floatArrayOf(1f) } }, { true }, none, restMs = 0)
        try {
            for (how in listOf("opening", "answering")) {
                broken = how; opened.clear(); LookModel.restartForTests(library = true); zeros(old, before); LookModel.state(app); LookModel.renew(app); assertEquals(how, LookModel.State.Missing, LookModel.newer().value)
                LookModel.fetcherForTests = almostThere(); assertEquals(CheckedFetch.End.Done, LookModel.attempt(app) {}); assertEquals(new, LookModel.file(app))
                val n = net(); repeat(3) { assertNull(n.run(floatArrayOf(0f))) }
                assertNotNull("$how: nobody goes on", n.run(floatArrayOf(0f))); assertEquals(List(3) { new.name } + old.name, opened)
                assertEquals(LookModel.State.Ready, LookModel.state(app).value); assertFalse(new.exists()); assertTrue(old.exists())
                LookModel.renew(app); assertNull("fetched again", LookModel.newer().value)
                LookModel.restartForTests(library = true); LookModel.state(app); LookModel.renew(app); assertNull("fetched again after a start", LookModel.newer().value)
                n.close(); LookModel.remove(app); assertEquals("nothing left behind", listOf("removed"), look.list()!!.toList())
            }
            // It closes the app twice.
            zeros(old, before); zeros(new, LookModel.BYTES); mark.writeText("11"); LookModel.restartForTests(library = true)
            assertEquals(LookModel.State.Ready, LookModel.state(app).value); assertEquals(old, LookModel.file(app)); assertFalse(new.exists()); assertFalse(mark.exists())
            // So does the one before: then it is off.
            mark.writeText("11"); LookModel.restartForTests(library = true); assertEquals(LookModel.State.Failed("It made the app close"), LookModel.state(app).value)
        } finally { LookModel.fetcherForTests = null; LookModel.remove(app); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** Turned off after two crashes, and the new file's download is cut: it still says why it is off, and what is there is used by "Try again". */
    @Test fun aDownloadThatIsCutDoesntHideThatTheCheckIsOff() = runBlocking {
        val mark = File(look, "picture-opening"); val old = File(look, LookHalf.Picture.old!!); val closed = LookModel.State.Failed("It made the app close")
        try {
            zeros(old, LookHalf.Picture.before!!.bytes); mark.writeText("11"); LookModel.restartForTests(library = true); val state = LookModel.state(app); assertEquals(closed, state.value)
            LookModel.fetcherForTests = { f -> CheckedFetch(LookModel.plainClient(), "https://127.0.0.1:1/file", LookModel.BYTES, "00", f) { Long.MAX_VALUE } }
            LookModel.attempt(app) {}; assertEquals(closed, state.value)
            LookModel.start(app); assertEquals(LookModel.State.Ready, state.value); assertEquals(old, LookModel.file(app))
        } finally { LookModel.fetcherForTests = null; LookModel.remove(app); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** Whoever opened it ahead leaves while it opens: that is no crash. */
    @Test fun leavingWhileItOpensIsNoCrash() = runBlocking {
        val noted = AtomicInteger(); val g = object : LookNet.Guard { override fun opening() { noted.incrementAndGet() }; override fun survived() { noted.set(0) }; override fun unused() { noted.decrementAndGet() }; override suspend fun sound() = true; override fun refuse() {} }
        val net = LookNet<FloatArray>(scope, { File("there") }, { Thread.sleep(300); says { floatArrayOf(1f) } }, { true }, g)
        val j = launch(Dispatchers.Default) { net.warm() }; while (noted.get() == 0) delay(5); j.cancel(); j.join(); net.close(); assertEquals(0, noted.get())
    }

    /** Many ask how it is at the moment the app starts: all of them hear of the file that is there. */
    @Test fun theFirstToAskIsNotTheOnlyOneToHearOfTheFile() = runBlocking {
        try {
            zeros(File(look, PICTURE), LookModel.BYTES)
            repeat(200) { LookModel.restartForTests(library = true); val go = java.util.concurrent.CountDownLatch(1); val all = List(4) { async(Dispatchers.IO) { go.await(); LookModel.state(app).value } }; go.countDown(); assertEquals(List(4) { LookModel.State.Ready }, all.awaitAll()) }
        } finally { look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** The old file turns out to be damaged while the new one comes slowly: whoever wants a picture looked at is told at once. */
    @Test fun nobodyWaitsForTheNewFileToHearThatTheOldOneIsDamaged() = runBlocking {
        val old = File(look, LookHalf.Picture.old!!); val k = LookModel.of(LookHalf.Picture)
        try {
            zeros(old, LookHalf.Picture.before!!.bytes); LookModel.restartForTests(library = true); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
            k.busy.lock(); try { assertFalse(withTimeout(20_000) { LookModel.guard(app).sound() }) } finally { k.busy.unlock() }
            assertFalse(old.exists()); assertEquals(LookModel.State.Failed("The file was damaged"), k.now.value)
        } finally { LookModel.remove(app); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    @Test fun theFirstSentenceHasTheWordsFetched() = runBlocking {
        LookModel.restartForTests(library = true); val words = LookModel.state(app, LookHalf.Words)
        try {
            runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
            PictureCheck.restartForTests(words = { says { floatArrayOf(3f, 4f) } }, picture = { says { floatArrayOf(1f) } })
            shadowOf(app.getSystemService(ActivityManager::class.java)).setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 4L shl 30; threshold = 1 })
            val l = PictureCheck.of(app)
            assertNull(l.sentence("a dog")); assertEquals("Nobody asked for the picture check", LookModel.State.Missing, words.value)
            zeros(File(look, PICTURE), LookModel.BYTES); LookModel.start(app); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
            assertNotNull(l.picture(clip("a", drawn(60, 50).second))); assertEquals("Pictures don't need them", LookModel.State.Missing, words.value)
            assertNull(l.sentence("a dog")); assertEquals(LookModel.State.Waiting, words.value)
            zeros(File(look, WORDS), LookHalf.Words.bytes)
            assertArrayEquals(floatArrayOf(.6f, .8f), l.sentence("a dog"), 1e-6f)
        } finally { LookModel.remove(app); PictureCheck.restartForTests(); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    @Test fun theTwoHalvesTakeTurnsAndFailApart() = runBlocking {
        LookModel.restartForTests(library = true); val words = LookModel.state(app, LookHalf.Words)
        zeros(File(look, PICTURE), LookModel.BYTES); zeros(File(look, WORDS), LookHalf.Words.bytes)
        shadowOf(app.getSystemService(ActivityManager::class.java)).setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 4L shl 30; threshold = 1 })
        val at = AtomicInteger(); val most = AtomicInteger(); val open = AtomicInteger(); var bad = false
        fun <Q> slow() = object : LookEngine<Q> {
            init { open.incrementAndGet() }
            override fun run(q: Q): FloatArray { most.accumulateAndGet(at.incrementAndGet(), ::maxOf); Thread.sleep(40); at.decrementAndGet(); return floatArrayOf(1f) }
            override fun close() { open.decrementAndGet() }
        }
        PictureCheck.restartForTests(words = { if (bad) error("not a model") else slow() }) { slow() }
        try {
            runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
            val l = PictureCheck.of(app); val thumb = drawn(60, 50).second
            assertTrue(List(8) { i -> async(Dispatchers.Default) { if (i % 2 == 0) l.sentence("$i") else l.picture(clip("$i", thumb)) } }.awaitAll().all { it != null })
            assertEquals("One at a time, whichever half it is", 1, most.get()); assertEquals(2, open.get())
            PictureCheck.close(); assertEquals("Both let go of their memory", 0, open.get())
            // The words turn out to be damaged: they go, and pictures are looked at as before.
            bad = true; assertNull(l.sentence("a dog")); assertEquals(LookModel.State.Failed("The file was damaged"), words.value)
            assertEquals(LookModel.BYTES, LookModel.bytes(app)); assertNotNull(l.picture(clip("a", thumb)))
            assertNull(l.sentence("a dog")); assertTrue("Fetched again when that is asked for, not by itself", words.value is LookModel.State.Failed)
            LookModel.start(app); assertEquals(LookModel.State.Waiting, words.value)
        } finally { LookModel.remove(app); PictureCheck.restartForTests(); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    @Test fun oneTryAgainForBoth() = runBlocking {
        LookModel.restartForTests(library = true); val words = LookModel.state(app, LookHalf.Words)
        try {
            runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
            LookModel.fetcherForTests = { f -> CheckedFetch(LookModel.plainClient(), "http://127.0.0.1:1/file", LookHalf.Words.bytes, "00", f) { 0 } }
            LookModel.attempt(app, LookHalf.Words) {}; assertTrue(words.value is LookModel.State.Failed)
            LookModel.wordsWanted(app); assertTrue("Not over and over by itself", words.value is LookModel.State.Failed)
            zeros(File(look, PICTURE), LookModel.BYTES); LookModel.start(app); assertEquals(LookModel.State.Waiting, words.value)
        } finally { LookModel.fetcherForTests = null; LookModel.remove(app); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    private val numbers = java.util.concurrent.CopyOnWriteArraySet<Int>()
    /** The background job as Android starts it; [notice] is told when it asks for its notification, whose number is kept in [numbers]. */
    private fun job(data: Data = Data.EMPTY, notice: (CallbackToFutureAdapter.Completer<Void>) -> Unit = { it.set(null) }): LookModelWorker {
        val here = Executor { it.run() }
        val tasks = object : TaskExecutor { override fun getMainThreadExecutor() = here; override fun getSerialTaskExecutor() = object : SerialExecutor { override fun execute(r: Runnable) = r.run(); override fun hasPendingTasks() = false } }
        val none = object : WorkerFactory() { override fun createWorker(c: Context, n: String, p: WorkerParameters): ListenableWorker? = null }
        val shown = ForegroundUpdater { _, _, i -> assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, i.foregroundServiceType); numbers += i.notificationId; CallbackToFutureAdapter.getFuture { c -> notice(c); "notice" } }
        return LookModelWorker(app, WorkerParameters(UUID.randomUUID(), data, emptyList(), WorkerParameters.RuntimeExtras(), 0, 0, here, EmptyCoroutineContext, tasks, none, { _, _, _ -> error("not used") }, shown))
    }

    @Test fun theJobTriesAgainForAWhileAndThenStops() = runBlocking {
        LookModel.restartForTests(library = true); val state = LookModel.state(app); val words = androidx.work.workDataOf(LookModelWorker.HALF to "Words")
        // Nobody listens there.
        LookModel.fetcherForTests = { f -> CheckedFetch(LookModel.plainClient(), "https://127.0.0.1:1/file", LookModel.BYTES, "00", f) { Long.MAX_VALUE } }
        try {
            // Android may refuse the notification; the download goes on without.
            repeat(LookModel.TRIES - 1) { i -> assertEquals(ListenableWorker.Result.retry(), job { if (i % 2 == 0) it.setException(IllegalStateException()) else it.set(null) }.doWork()); assertEquals(LookModel.State.Waiting, state.value) }
            assertEquals(ListenableWorker.Result.success(), job().doWork()); assertEquals(LookModel.State.Failed("Couldn't be downloaded"), state.value)
            assertEquals("The other half's tries are its own", ListenableWorker.Result.retry(), job(words).doWork()); assertEquals("And so is its notification", 2, numbers.size)
            // Removed while a job is about to begin: the job has no say any more.
            var held: CallbackToFutureAdapter.Completer<Void>? = null
            val j = launch(Dispatchers.Default) { job { held = it }.doWork() }
            while (held == null) delay(5)
            LookModel.remove(app); j.cancel(); j.join()
            assertEquals(LookModel.State.Missing, state.value); assertEquals(0L, LookModel.bytes(app))
        } finally { LookModel.fetcherForTests = null; LookModel.restartForTests(library = false) }
    }

    @Test fun theJobFetchesTheHalfItIsToldTo() = runBlocking {
        LookModel.restartForTests(library = true); LookModel.fetcherForTests = almostThere()
        try {
            assertEquals(ListenableWorker.Result.success(), job(androidx.work.workDataOf(LookModelWorker.HALF to "Words")).doWork())
            assertEquals(LookModel.State.Ready, LookModel.state(app, LookHalf.Words).value); assertEquals(LookModel.State.Missing, LookModel.state(app).value)
            assertEquals(ListenableWorker.Result.success(), job().doWork()); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
        } finally { LookModel.fetcherForTests = null; LookModel.remove(app); LookModel.restartForTests(library = false) }
    }

    @Test fun removingIsFinishedWhoeverStopsWaiting() = runBlocking {
        LookModel.restartForTests(library = true); val state = LookModel.state(app)
        // On its way, from a server that says nothing.
        val s = LocalServer(true) { Answer(200, announced = LookModel.BYTES.toInt(), hang = true) }
        val http = LookModel.plainClient().newBuilder().proxy(java.net.Proxy.NO_PROXY).sslSocketFactory(LookModelTest.tls.socketFactory, LookModelTest.trust).build()
        LookModel.fetcherForTests = { f -> CheckedFetch(http, s.at("localhost"), LookModel.BYTES, "00", f) { Long.MAX_VALUE } }
        try {
            look; File(look, PICTURE + ".part").writeText("the beginning")
            val download = launch(Dispatchers.Default) { LookModel.attempt(app) {} }
            while (s.asked.isEmpty()) delay(5)
            // Settings is left at once.
            val remove = launch(Dispatchers.Default) { LookModel.remove(app) }; delay(300); remove.cancel()
            download.cancel(); download.join(); remove.join()
            assertEquals(LookModel.State.Missing, state.value); assertEquals(0L, LookModel.bytes(app))
        } finally { s.close(); LookModel.fetcherForTests = null; LookModel.restartForTests(library = false) }
    }

    @Test fun removingWaitsUntilNoJobCanBegin() = runBlocking {
        LookModel.restartForTests(library = true)
        try {
            runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
            for (h in LookHalf.entries) { LookModel.start(app, h); assertEquals(LookModel.State.Waiting, LookModel.state(app, h).value) }
            val jobs = WorkManager.getInstance(app) as WorkManagerImpl
            val dao = jobs.workDatabase.workSpecDao()
            // Behind what the list still has to do.
            suspend fun listed(name: String) = withContext(jobs.workTaskExecutor.taskCoroutineDispatcher) { dao.getWorkSpecIdAndStatesForName(name).map { dao.getWorkSpec(it.id)!! } }
            // Asked again while it waits for its next try, which may be hours away: a new job in its place.
            val waiting = listed("look-model").single().id; LookModel.start(app); assertFalse(waiting == listed("look-model").single().id)
            // Android's list of jobs has other work to do first.
            jobs.workTaskExecutor.serialTaskExecutor.execute { Thread.sleep(700) }
            LookModel.remove(app)
            for ((h, name) in listOf(LookHalf.Picture to "look-model", LookHalf.Words to "look-words")) {
                val left = listed(name)
                assertEquals("A job each, told which half it is for", listOf(h.name), left.map { it.input.getString(LookModelWorker.HALF) })
                assertTrue(left.all { it.state.isFinished }); assertEquals(LookModel.State.Missing, LookModel.state(app, h).value)
            }
        } finally { LookModel.restartForTests(library = false) }
    }

    @Test fun removingRightAfterTheStartLeavesNothingWaiting() = runBlocking {
        try {
            runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
            // Whether it was asked for before the app was last closed is still being looked up then. Many times: it was wrong one time in fourteen.
            repeat(60) {
                LookModel.restartForTests(library = true); for (h in LookHalf.entries) LookModel.start(app, h)
                LookModel.remove(app); delay(20)
                for (h in LookHalf.entries) assertEquals("Round $it", LookModel.State.Missing, LookModel.state(app, h).value)
            }
        } finally { LookModel.restartForTests(library = false) }
    }

    @Test fun somethingUnforeseenDoesNotLeaveItAtDownloading() = runBlocking {
        LookModel.restartForTests(library = true); val state = LookModel.state(app)
        LookModel.fetcherForTests = { f -> look; zeros(File(f.path + ".part"), LookModel.BYTES); CheckedFetch(LookModel.plainClient(), "https://127.0.0.1:1/file", LookModel.BYTES, "00", f) { Long.MAX_VALUE } }
        try {
            assertEquals(CheckedFetch.End.Stop("Couldn't be downloaded"), LookModel.attempt(app) { error("unforeseen") })
            assertEquals(LookModel.State.Failed("Couldn't be downloaded"), state.value)
        } finally { LookModel.fetcherForTests = null; LookModel.remove(app); LookModel.restartForTests(library = false) }
    }

    @Test fun aCheckThatIsCutShortCostsNoFile() = runBlocking {
        try {
            LookModel.restartForTests(library = true); val f = File(look, PICTURE); zeros(f, LookModel.BYTES); val state = LookModel.state(app)
            val g = LookModel.guard(app)
            val j = launch(Dispatchers.Default) { g.sound(); fail("It was finished before it could be stopped") }
            delay(30); j.cancelAndJoin()
            assertEquals(LookModel.BYTES, f.length()); assertEquals(LookModel.State.Ready, state.value)
        } finally { look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** Opened ahead of time each time, and gone with the first picture. */
    @Test fun openingAheadDoesntForgetThatTheAppWasClosed() = runBlocking {
        LookModel.restartForTests(library = true); zeros(File(look, PICTURE), LookModel.BYTES); val gone = java.util.concurrent.CountDownLatch(1)
        try {
            for (start in 1..2) {
                LookModel.restartForTests(library = true); assertEquals("start $start", LookModel.State.Ready, LookModel.state(app).value)
                val inside = java.util.concurrent.CountDownLatch(1)
                val net = LookNet<FloatArray>(scope, { LookModel.file(app) }, { object : LookEngine<FloatArray> { override fun run(q: FloatArray): FloatArray { inside.countDown(); gone.await(); return q }; override fun close() {} } }, { true }, LookModel.guard(app))
                net.warm(); assertEquals("Open and unused is no crash", start - 1L, File(look, "picture-opening").length())
                scope.launch { net.run(floatArrayOf(1f)) }; inside.await(); assertEquals(start.toLong(), File(look, "picture-opening").length())
            }
            LookModel.restartForTests(library = true); assertEquals(LookModel.State.Failed("It made the app close"), LookModel.state(app).value)
        } finally { gone.countDown(); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    @Test fun aLibraryThatClosesTheAppIsLeftAloneUntilYouAsk() = runBlocking {
        try {
            LookModel.restartForTests(library = true)
            val f = File(look, PICTURE); zeros(f, LookModel.BYTES)
            assertEquals(f, LookModel.file(app))
            val g = LookModel.guard(app)
            // Once may be anything. While it is being tried, others aren't told that it is off.
            g.opening(); LookModel.restartForTests(library = true); assertEquals(LookModel.State.Ready, LookModel.state(app).value); g.opening(); assertEquals(f, LookModel.file(app))
            // Twice in a row isn't.
            LookModel.restartForTests(library = true)
            assertEquals(LookModel.State.Failed("It made the app close"), LookModel.state(app).value); assertNull(LookModel.file(app)); assertFalse(PictureCheck.ready(app))
            LookModel.start(app)
            assertEquals(LookModel.State.Ready, LookModel.state(app).value); assertEquals(f, LookModel.file(app))
            // And one that works leaves no trace.
            g.opening(); g.survived(); assertEquals(LookModel.BYTES, LookModel.bytes(app))
            // This file has the right length and nothing in it: found out when it can't be opened, and gone.
            assertFalse(g.sound())
            assertEquals(LookModel.State.Failed("The file was damaged"), LookModel.state(app).value); assertEquals(0L, LookModel.bytes(app))
        } finally { look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }
}
