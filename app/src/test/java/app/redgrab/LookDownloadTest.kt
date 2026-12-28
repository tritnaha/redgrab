package app.redgrab

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.work.Data
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.SerialExecutor
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import app.redgrab.BatteryUse.Kind
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.Proxy
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.coroutines.EmptyCoroutineContext

/** The download of the picture check's file as Android runs it: where it stands in the two pages that say what the app used, and a connection that drops again and again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class LookDownloadTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val file = ByteArray(3_000_000) { (it * 31 + it / 977).toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(file).joinToString("") { "%02x".format(it) }
    private val http = LookModel.plainClient().newBuilder().proxy(Proxy.NO_PROXY).sslSocketFactory(LookModelTest.tls.socketFactory, LookModelTest.trust).build()
    private var clock = 1000L
    private val meters = object : Meters {
        override fun awake() = clock; override fun elapsed() = clock; override fun cpu() = clock / 10; override fun threadCpu() = 0L; override fun today() = 1L
    }

    @After fun over() { LookModel.fetcherForTests = null; File(app.noBackupFilesDir, "look").deleteRecursively(); LookModel.restartForTests(library = false); BatteryUse.stop() }

    private fun job(): LookModelWorker {
        val here = Executor { it.run() }
        val tasks = object : TaskExecutor { override fun getMainThreadExecutor() = here; override fun getSerialTaskExecutor() = object : SerialExecutor { override fun execute(r: Runnable) = r.run(); override fun hasPendingTasks() = false } }
        val none = object : WorkerFactory() { override fun createWorker(c: Context, n: String, p: WorkerParameters): ListenableWorker? = null }
        val shown = ForegroundUpdater { _, _, i -> assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, i.foregroundServiceType); CallbackToFutureAdapter.getFuture { c -> c.set(null); "notice" } }
        return LookModelWorker(app, WorkerParameters(UUID.randomUUID(), Data.EMPTY, emptyList(), WorkerParameters.RuntimeExtras(), 0, 0, here, EmptyCoroutineContext, tasks, none, { _, _, _ -> error("not used") }, shown))
    }

    private fun fetched(front: Boolean): BatteryTable {
        BatteryUse.stop(); val b = BatteryBook(meters); BatteryUse.book = b
        b.look(PhoneState(false, 80, 3_000_000, null, 'w', true))
        if (front) { b.front(true, main = true); b.screen(Kind.Still) } else b.front(false, main = false)
        LocalServer(true) { Answer(200, file) }.use { s ->
            LookModel.restartForTests(library = true)
            LookModel.fetcherForTests = { f -> CheckedFetch(http, s.at("localhost"), file.size.toLong(), sum, f) { Long.MAX_VALUE } }
            runBlocking { assertEquals(ListenableWorker.Result.success(), job().doWork()) }
        }
        clock += 60_000; b.look(PhoneState(false, 80, 2_990_000, null, 'w', true))
        return b.table(1)
    }
    private fun BatteryTable.said() = lines.associate { it.kind to (it.bytes ?: 0) }.filterValues { it > 0 }

    @Test fun withAListOnScreen() = assertEquals(mapOf(Kind.PictureCheck to file.size.toLong()), fetched(front = true).said())
    @Test fun withTheAppClosed() = assertEquals(mapOf(Kind.PictureCheck to file.size.toLong()), fetched(front = false).said())

    @Test fun inDataUsedItIsNoClip() {
        val before = Traffic.bytes().getValue(Traffic.Kind.Clips); val own = Traffic.bytes().getValue(Traffic.Kind.App)
        LocalServer(true) { Answer(200, file, mapOf("Content-Type" to "application/octet-stream")) }.use { s ->
            runBlocking { assertEquals(CheckedFetch.End.Done, CheckedFetch(http, s.at("localhost"), file.size.toLong(), sum, File(app.noBackupFilesDir, "look/x.onnx")) { Long.MAX_VALUE }.run()) }
        }
        assertEquals("Clips (played or saved)", 0L, Traffic.bytes().getValue(Traffic.Kind.Clips) - before)
        assertEquals(file.size.toLong(), Traffic.bytes().getValue(Traffic.Kind.App) - own)
    }

    /** A server that knows ranges and hangs up after [each] bytes, as a connection does that is lost again and again. */
    private fun cutting(each: Int) = LocalServer(true) { a -> (a.from ?: 0).let { f -> Answer(if (f > 0) 206 else 200, file.copyOfRange(f, file.size), if (f > 0) mapOf("Content-Range" to "bytes $f-${file.size - 1}/${file.size}") else emptyMap(), sent = each) } }

    /** Each attempt brought something, so the next one follows at once: Android's own waits double each time, to hours. One that brings nothing is left to those. */
    @Test fun aDownloadThatGetsOnIsNotPutOff() {
        cutting(300_000).use { s ->
            LookModel.restartForTests(library = true)
            LookModel.fetcherForTests = { f -> CheckedFetch(http, s.at("localhost"), file.size.toLong(), sum, f) { Long.MAX_VALUE } }
            assertEquals(ListenableWorker.Result.success(), runBlocking { job().doWork() })
            assertEquals(LookModel.State.Ready, LookModel.state(app).value); assertEquals(10, s.asked.size)
        }
        File(app.noBackupFilesDir, "look").deleteRecursively()
        LocalServer(true) { Answer(503, ByteArray(0)) }.use { s ->
            LookModel.restartForTests(library = true)
            LookModel.fetcherForTests = { f -> CheckedFetch(http, s.at("localhost"), file.size.toLong(), sum, f) { Long.MAX_VALUE } }
            assertEquals(ListenableWorker.Result.retry(), runBlocking { job().doWork() }); assertEquals(1, s.asked.size)
        }
    }

    @Test fun twoAtOnceAndOneCutOffByAnUpdate() = runBlocking<Unit> {
        val slow = LocalServer(true) { Answer(200, file, sent = 1_000_000, hang = true) }
        LookModel.restartForTests(library = true)
        LookModel.fetcherForTests = { f -> CheckedFetch(http, slow.at("localhost"), file.size.toLong(), sum, f) { Long.MAX_VALUE } }
        val one = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { job().doWork() }
        while (LookModel.bytes(app) < 1_000_000) kotlinx.coroutines.delay(10)
        // Another begins meanwhile: it waits for the first, and goes on where that was when it is stopped (replaced, or the app is).
        val good = LocalServer(true) { a -> (a.from ?: 0).let { f -> Answer(if (f > 0) 206 else 200, file.copyOfRange(f, file.size), if (f > 0) mapOf("Content-Range" to "bytes $f-${file.size - 1}/${file.size}") else emptyMap()) } }
        LookModel.fetcherForTests = { f -> CheckedFetch(http, good.at("localhost"), file.size.toLong(), sum, f) { Long.MAX_VALUE } }
        val two = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { job().doWork() }
        kotlinx.coroutines.delay(300); assertEquals(0, good.asked.size)
        one.cancel(); two.join()
        assertEquals("bytes=1000000-", good.asked.single().headers["range"]); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
        slow.close(); good.close()
    }
}
