package app.redgrab

import app.redgrab.CheckedFetch.End
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** Fetching the picture check's file and reading a video in pieces, against a server on this computer. */
class LookModelTest {
    private val dir: File = File.createTempFile("look", "").let { it.delete(); it.mkdirs(); it }
    private val out = File(dir, "model-new.onnx")
    private val part = File(dir, "model-new.onnx.part")
    private val servers = ArrayList<Closeable>()
    /** The file: large enough to come in many reads. */
    private val file = ByteArray(3_000_000) { (it * 31 + it / 977).toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(file).joinToString("") { "%02x".format(it) }

    @Before fun before() { dir.listFiles()?.forEach { it.delete() } }
    @After fun after() { servers.forEach { it.close() }; dir.deleteRecursively() }

    /** The app's own client, except that it knows this test's certificate and doesn't wait as long. */
    private val http = LookModel.plainClient().newBuilder().proxy(Proxy.NO_PROXY).readTimeout(5, TimeUnit.SECONDS)
        .sslSocketFactory(tls.socketFactory, trust).build()

    private fun server(secure: Boolean = true, answer: (Asked) -> Answer) = LocalServer(secure, answer).also { servers += it }
    private fun fetch(at: String, room: () -> Long = { Long.MAX_VALUE }) = CheckedFetch(http, at, file.size.toLong(), sum, out, room)

    /** A server that knows about ranges, as the real one does. */
    private fun proper(a: Asked): Answer = a.from?.let { f ->
        if (f >= file.size) Answer(416) else Answer(206, file.copyOfRange(f, file.size), mapOf("Content-Range" to "bytes $f-${file.size - 1}/${file.size}"))
    } ?: Answer(200, file)

    private fun assertComplete() { assertArrayEquals(file, out.readBytes()); assertEquals(listOf(out.name), dir.list()!!.toList()) }
    private fun assertNothingKept() { assertFalse(out.exists()); assertFalse(part.exists()) }

    /** Were they others, every phone would fetch them whole and throw them away. */
    @Test fun whatIsAskedForIsWhatIsPublished() {
        val published = File("../.github/look/files.sha256").readLines().associate { it.substringAfter("  ") to it.substringBefore("  ") }
        assertEquals(published, LookHalf.entries.associate { it.asset to it.sha256 })
        val tag = Regex("^  TAG: (\\S+)$", RegexOption.MULTILINE).find(File("../.github/workflows/look-model.yml").readText())!!.groupValues[1]
        for (h in LookHalf.entries) assertEquals("https://github.com/tritnaha/redgrab/releases/download/$tag/${h.asset}", LookModel.address(h))
    }

    @Test fun aFreshDownload() = runBlocking {
        val other = File(dir, "other.onnx.part").apply { writeText("the other half, not finished") }
        val s = server(answer = ::proper)
        val heard = ArrayList<Long>()
        assertEquals(End.Done, fetch(s.at("localhost")).run { heard += it })
        assertTrue("Nobody else's file is touched", other.delete()); assertComplete()
        assertEquals(heard.sorted(), heard); assertEquals(0L, heard.first()); assertEquals(file.size.toLong(), heard.last())
        // Asked for as any program would: nothing that names the app, its user or a site.
        val h = s.asked.single().headers
        assertEquals(setOf("host", "connection", "accept-encoding", "user-agent"), h.keys)
        assertEquals("okhttp/4.12.0", h["user-agent"]); assertEquals("identity", h["accept-encoding"])
        // There already: nobody is asked.
        assertEquals(End.Done, fetch(s.at("localhost")).run())
        assertEquals(1, s.asked.size)
    }

    @Test fun goesOnWhereItStopped() = runBlocking {
        part.writeBytes(file.copyOf(1_234_567))
        val s = server(answer = ::proper)
        assertEquals(End.Done, fetch(s.at("localhost")).run())
        assertComplete()
        assertEquals("bytes=1234567-", s.asked.single().headers["range"])
    }

    @Test fun cutOffTwiceAndStillWhole() = runBlocking {
        val s = server { a -> proper(a).let { if (servers.first().let { x -> (x as LocalServer).asked.size } <= 2) it.copy(sent = 900_000) else it } }
        val f = fetch(s.at("localhost"))
        assertTrue(f.run() is End.Later); assertFalse(out.exists())
        val first = f.kept; assertTrue("$first", first in 1..900_000L)
        assertTrue(f.run() is End.Later); assertTrue(f.kept > first)
        assertEquals(End.Done, f.run())
        assertComplete()
        assertEquals("bytes=$first-", s.asked[1].headers["range"])
    }

    @Test fun aConnectionThatEndsWithoutSayingHowMuchThereWas() = runBlocking {
        val s = server { Answer(200, file, announced = null, sent = 500_000) }
        assertEquals(End.Later("cut short"), fetch(s.at("localhost")).run())
        assertEquals(500_000L, part.length())
    }

    @Test fun aServerThatSendsEverythingAgain() = runBlocking {
        part.writeBytes(ByteArray(1_000_000) { 7 })
        val s = server { Answer(200, file) }
        assertEquals(End.Done, fetch(s.at("localhost")).run())
        assertComplete(); assertEquals(1, s.asked.size)
    }

    @Test fun anotherSizeIsRefusedBeforeItIsFetched() = runBlocking {
        val s = server { Answer(200, ByteArray(9_000_000), sent = 100_000, hang = true) }
        assertEquals(End.Stop(CheckedFetch.WRONG), fetch(s.at("localhost")).run())
        assertNothingKept()
        val short = server { Answer(200, ByteArray(1000)) }
        assertEquals(End.Stop(CheckedFetch.WRONG), fetch(short.at("localhost")).run())
        assertNothingKept()
    }

    @Test fun neverMoreThanTheFileIsLong() = runBlocking {
        val s = server { Answer(200, ByteArray(20_000_000), announced = null) }
        var most = 0L
        assertEquals(End.Stop(CheckedFetch.WRONG), fetch(s.at("localhost")).run { most = maxOf(most, it) })
        assertTrue(most <= file.size); assertNothingKept()
    }

    @Test fun aWrongChecksumIsNeverKept() = runBlocking {
        val s = server { a -> Answer(200, file.copyOf().also { it[2_000_000]++ }).also { assertNull(a.from) } }
        assertEquals(End.Stop(CheckedFetch.WRONG), fetch(s.at("localhost")).run())
        assertNothingKept(); assertEquals(1, s.asked.size)
    }

    @Test fun aSpoiledBeginningIsFetchedOnceMore() = runBlocking {
        part.writeBytes(file.copyOf(2_000_000).also { it[5]++ })
        val s = server(answer = ::proper)
        assertEquals(End.Done, fetch(s.at("localhost")).run())
        assertComplete(); assertEquals(listOf("bytes=2000000-", null), s.asked.map { it.headers["range"] })
        // The whole length is there and spoiled: found without asking for anything first.
        out.delete(); part.writeBytes(file.copyOf().also { it[5]++ })
        assertEquals(End.Done, fetch(s.at("localhost")).run())
        assertComplete(); assertEquals(3, s.asked.size)
        // Longer than the file can be.
        out.delete(); part.writeBytes(ByteArray(file.size + 1))
        assertEquals(End.Done, fetch(s.at("localhost")).run())
        assertComplete(); assertNull(s.asked[3].from)
    }

    @Test fun aRangeTheServerDoesNotHave() = runBlocking {
        part.writeBytes(file.copyOf(10))
        val s = server { a -> if (a.from != null) Answer(416) else Answer(200, file) }
        assertEquals(End.Done, fetch(s.at("localhost")).run())
        assertComplete()
        // Another place than the one asked for would be joined on wrongly.
        out.delete(); part.writeBytes(file.copyOf(10))
        val odd = server { a -> if (a.from != null) Answer(206, file.copyOfRange(20, file.size), mapOf("Content-Range" to "bytes 20-${file.size - 1}/${file.size}")) else Answer(200, file) }
        assertEquals(End.Done, fetch(odd.at("localhost")).run())
        assertComplete()
    }

    @Test fun noRoom() = runBlocking {
        val s = server(answer = ::proper)
        assertEquals(End.Stop(CheckedFetch.FULL), fetch(s.at("localhost")) { CheckedFetch.SPARE + file.size - 1 }.run())
        assertEquals(0, s.asked.size); assertNothingKept()
        // Only what is missing has to fit.
        part.writeBytes(file.copyOf(2_000_000))
        assertEquals(End.Done, fetch(s.at("localhost")) { CheckedFetch.SPARE + 1_000_000 }.run())
        // It fills up on the way: writing fails, and that isn't taken for a bad connection.
        out.delete()
        var free = Long.MAX_VALUE
        val cut = server { proper(it).copy(sent = 500_000) }
        assertEquals(End.Stop(CheckedFetch.FULL), fetch(cut.at("localhost")) { free }.run { free = 1000 })
    }

    @Test fun sentOnToAnotherServer() = runBlocking {
        part.writeBytes(file.copyOf(500_000))
        val second = server(answer = ::proper)
        val first = server { Answer(302, headers = mapOf("Location" to second.at("127.0.0.1"))) }
        assertEquals(End.Done, fetch(first.at("localhost")).run())
        assertComplete()
        assertEquals("bytes=500000-", second.asked.single().headers["range"])
    }

    @Test fun neverSentOnToAnUnprotectedAddress() = runBlocking {
        val open = server(secure = false, answer = ::proper)
        val first = server { Answer(302, headers = mapOf("Location" to open.at("localhost"))) }
        assertEquals(End.Stop("The server sent it elsewhere (HTTP 302)"), fetch(first.at("localhost")).run())
        assertEquals(0, open.asked.size); assertNothingKept()
        // Nor fetched from one to begin with.
        assertTrue(fetch(open.at("localhost")).run() is End.Later)
        assertEquals(0, open.asked.size)
    }

    @Test fun refusedOrBusy() = runBlocking {
        for (code in listOf(401, 403, 404, 410, 451)) assertEquals(End.Stop("The server refused it (HTTP $code)"), fetch(server { Answer(code) }.at("localhost")).run())
        part.writeBytes(file.copyOf(100))
        for (code in listOf(408, 429, 500, 503)) assertEquals(End.Later("HTTP $code"), fetch(server { Answer(code) }.at("localhost")).run())
        assertEquals("What was there is kept", 100L, part.length())
        // Nobody there at all.
        val gone = server(answer = ::proper); val at = gone.at("localhost"); gone.close()
        assertTrue(fetch(at).run() is End.Later); assertEquals(100L, part.length())
    }

    @Test fun stoppedWhileItWaitsForTheServer() = runBlocking {
        val s = server { Answer(200, file, sent = 700_000, hang = true) }
        val f = fetch(s.at("localhost"))
        var heard = 0L
        val job = async(Dispatchers.Default) { f.run { heard = it } }
        val from = System.nanoTime()
        while (part.length() < 700_000 && System.nanoTime() - from < 4e9) delay(20)
        val asked = System.nanoTime()
        job.cancel(); runCatching { job.await() }
        assertTrue("It hangs up at once instead of waiting for the server", System.nanoTime() - asked < 3_000_000_000)
        assertTrue(job.isCancelled); assertFalse(out.exists()); assertEquals(700_000L, part.length())
        // And what had come is used the next time.
        assertEquals(End.Done, fetch(server(answer = ::proper).at("localhost")).run()); assertComplete()
    }

    @Test fun stoppedWithEveryThreadTaken() = runBlocking {
        val s = server { Answer(200, file, sent = 0, hang = true) }
        // All threads for waiting on something are held but the one that the fetch takes.
        val gate = CountDownLatch(1); val held = AtomicInteger()
        val others = List(63) { launch(Dispatchers.IO) { held.incrementAndGet(); gate.await() } }
        while (held.get() < 63) delay(5)
        try {
            val f = fetch(s.at("localhost"))
            val job = async(Dispatchers.Default) { f.run() }
            while (s.asked.isEmpty()) delay(5)
            delay(500); val from = System.nanoTime(); job.cancel(); runCatching { job.await() }
            assertTrue("It hangs up all the same", System.nanoTime() - from < 3_000_000_000)
        } finally { gate.countDown(); others.forEach { it.join() } }
    }

    @Test fun whatCannotBeReadBackIsNoReasonToCrash() = runBlocking {
        val s = server(answer = ::proper)
        // Gone just before it is checked.
        assertEquals(End.Stop("Couldn't store the file"), fetch(s.at("localhost")).run { if (it == file.size.toLong()) part.delete() })
        assertNothingKept()
        // There and unreadable: not kept either, or every later try would end here again.
        part.writeBytes(file); val f = CheckedFetch(http, s.at("localhost"), file.size.toLong(), sum, out, { Long.MAX_VALUE })
        assertEquals(End.Stop("Couldn't store the file"), f.run { if (it == file.size.toLong()) { part.delete(); part.mkdirs() } })
        assertNothingKept()
    }

    // ---- a video read in pieces ----

    private fun film(s: LocalServer, patience: Long = 5000, most: Long = 1L shl 20) = RangedVideo(http, s.at("localhost"), patience, piece = 10_000, most = most)

    private fun ranged(a: Asked): Answer {
        val (from, to) = a.headers.getValue("range").removePrefix("bytes=").split('-').map { it.toInt() }
        return if (from >= file.size) Answer(416) else Answer(206, file.copyOfRange(from, minOf(to + 1, file.size)), mapOf("Content-Range" to "bytes $from-${minOf(to, file.size - 1)}/${file.size}"))
    }

    @Test fun onlyThePiecesThatAreAskedFor() {
        val s = server(answer = ::ranged)
        val v = film(s)
        assertEquals(file.size.toLong(), v.size)
        val b = ByteArray(25_005)
        // Over the edges of three pieces, into the middle of the buffer.
        assertEquals(25_000, v.readAt(1_995_000, b, 5, 25_000))
        assertArrayEquals(file.copyOfRange(1_995_000, 2_020_000), b.copyOfRange(5, 25_005))
        // The end, and past it.
        assertEquals(3, v.readAt(file.size - 3L, b, 0, 100)); assertArrayEquals(file.copyOfRange(file.size - 3, file.size), b.copyOf(3))
        assertEquals(-1, v.readAt(file.size.toLong(), b, 0, 100)); assertEquals(0, v.readAt(0, b, 0, 0))
        // What is there isn't asked for again.
        assertEquals(100, v.readAt(2_000_000, b, 0, 100))
        assertEquals(listOf(0, 1_990_000, 2_000_000, 2_010_000, 2_990_000), s.asked.map { it.from })
    }

    @Test fun aVideoNeverComesWhole() {
        val b = ByteArray(1000)
        // A server that ignores what was asked would send all of it: it is hung up on.
        val all = server { Answer(200, file) }
        val v = film(all)
        assertThrows(IOException::class.java) { v.size }
        assertThrows(IOException::class.java) { v.readAt(0, b, 0, 1000) }
        assertEquals("Asked once, not again and again", 1, all.asked.size)
        // More than its share.
        val s = server(answer = ::ranged)
        film(s, most = 30_000).let { f -> for (i in 0..2) assertEquals(1000, f.readAt(i * 10_000L, b, 0, 1000)); assertThrows(IOException::class.java) { f.readAt(30_000, b, 0, 1000) } }
        assertEquals(3, s.asked.size)
    }

    @Test fun aVideoThatTakesTooLongOrIsClosed() {
        val b = ByteArray(1000)
        val slow = server { ranged(it).copy(sent = 500, hang = true) }
        val from = System.nanoTime()
        assertThrows(IOException::class.java) { film(slow, patience = 300).readAt(0, b, 0, 1000) }
        assertTrue(System.nanoTime() - from < 3_000_000_000)
        // Closed while it waits: the reader is let go at once.
        val v = film(slow, patience = 60_000)
        thread { Thread.sleep(300); v.close() }
        val again = System.nanoTime()
        assertThrows(IOException::class.java) { v.readAt(0, b, 0, 1000) }
        assertTrue(System.nanoTime() - again < 3_000_000_000)
        assertThrows(IOException::class.java) { v.readAt(0, b, 0, 1000) }
        assertEquals(2, slow.asked.size)
    }

    companion object {
        /** A certificate for this computer only, made anew for each run by Java's own tool. */
        private val keys: KeyStore by lazy {
            val f = File.createTempFile("look", ".p12").also { it.delete() }
            val made = ProcessBuilder(File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-alias", "t", "-keyalg", "EC", "-dname", "CN=localhost",
                "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-validity", "2", "-storetype", "PKCS12", "-keystore", f.path, "-storepass", "changeit").redirectErrorStream(true).start()
            val said = made.inputStream.bufferedReader().readText(); check(made.waitFor() == 0) { said }
            KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, "changeit".toCharArray()) }; f.delete() }
        }
        internal val trust: X509TrustManager by lazy {
            val known = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("t", keys.getCertificate("t")) }
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(known) }.trustManagers.filterIsInstance<X509TrustManager>().single()
        }
        internal val tls: SSLContext by lazy {
            val own = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, "changeit".toCharArray()) }
            SSLContext.getInstance("TLS").apply { init(own.keyManagers, arrayOf(trust), null) }
        }
    }
}

/** What a [LocalServer] was asked: the headers, their names in small letters. */
internal class Asked(val headers: Map<String, String>) {
    val from: Int? get() = headers["range"]?.removePrefix("bytes=")?.substringBefore('-')?.toInt()
}

/** What it says: [announced] is the length it gives (null: none), [sent] how much it really sends before it hangs up, or with [hang] before it falls silent. */
internal data class Answer(val code: Int, val body: ByteArray = ByteArray(0), val headers: Map<String, String> = emptyMap(),
                           val announced: Int? = body.size, val sent: Int = body.size, val hang: Boolean = false)

/** A small server on this computer, one request per connection. */
internal class LocalServer(private val secure: Boolean, private val answer: (Asked) -> Answer) : Closeable {
    val asked: MutableList<Asked> = CopyOnWriteArrayList()
    private val open: MutableSet<Socket> = Collections.synchronizedSet(HashSet())
    // On every address of this computer, so that "localhost" and "127.0.0.1" are two servers with one certificate.
    private val door = (if (secure) LookModelTest.tls.serverSocketFactory.createServerSocket(0, 50) else ServerSocket(0, 50))
    init { check(InetAddress.getByName("localhost").isLoopbackAddress); thread(isDaemon = true) { while (true) { val s = runCatching { door.accept() }.getOrNull() ?: break; open += s; thread(isDaemon = true) { runCatching { talk(s) }; open -= s } } } }

    fun at(host: String) = "${if (secure) "https" else "http"}://$host:${door.localPort}/file"

    private fun talk(s: Socket) = s.use {
        val lines = s.getInputStream().bufferedReader(Charsets.ISO_8859_1).lineSequence().takeWhile { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return
        val a = Asked(lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }).also { asked += it }
        val r = answer(a)
        val o = s.getOutputStream()
        val head = r.headers + (r.announced?.let { mapOf("Content-Length" to "$it") } ?: emptyMap()) + ("Connection" to "close")
        o.write(("HTTP/1.1 ${r.code} x\r\n" + head.entries.joinToString("") { "${it.key}: ${it.value}\r\n" } + "\r\n").toByteArray())
        o.write(r.body, 0, minOf(r.sent, r.body.size)); o.flush()
        if (r.hang) Thread.sleep(20_000)
    }

    override fun close() { runCatching { door.close() }; synchronized(open) { open.toList() }.forEach { runCatching { it.close() } } }
}
