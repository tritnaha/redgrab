package app.redgrab

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * The two halves of the model the picture check looks with, a file each. What makes them is in .github/look, and their checksums
 * there are these. The numbers in assets/look fit this picture half only: another file means another name, checksum and numbers.
 */
enum class LookHalf(internal val asset: String, val bytes: Long, internal val sha256: String, internal val job: String, internal val before: Before? = null) {
    /** Turns pictures into numbers. All that the kinds the app knows need: with it the picture check is ready. The one before gives the same numbers but for rounding, in twice the time. */
    Picture("look-picture-2.onnx", LookModel.BYTES, "da51766f5cdffc1f5486938755659df2cae2980ce0b4f7f324b7df8df7cd38e4", "look-model", Before(122_640_056, "2b7bfbf695297df124e6fc623e9d74e26b99f4af6ba38b5edf4cf28ade16bb0c")),
    /** Turns a sentence into numbers. Only a description in own words needs it, once. */
    Words("look-words-1.onnx", 70_070_623, "4a94af0dc645fcb78a2fd02d3631e905da114345d9460bd14b2e276dfcb4efa8", "look-words");

    /** On the phone. Another version of the file is another file. */
    internal val file = named(sha256)
    private fun named(sum: String) = "${name.lowercase()}-${sum.take(8)}.onnx"
    /** The one [before], as it is called on the phone. */
    internal val old = before?.let { named(it.sha256) }

    /** The file an earlier version of the app fetched. As long as it does as well as the new one it is used until that has come. */
    internal class Before(val bytes: Long, val sha256: String)
}

/**
 * The files the picture check needs ([PictureCheck], [LookHalf]): each is fetched once, on any connection, and kept on this phone.
 * The picture half comes when the first description is saved, the words half when the first one in own words is. They are
 * public files in this app's own repository, asked for as any program would, with nothing about you or the app. Under its own
 * name there is only ever a file that was complete and whose checksum was right; until then it is a ".part".
 */
object LookModel {
    /** Of the picture half. */
    const val BYTES = 90_672_761L
    /** Where .github/workflows/look-model.yml publishes it. */
    internal fun address(half: LookHalf) = "https://github.com/${BuildConfig.GITHUB_REPO}/releases/download/$TAG/${half.asset}"
    internal const val TAG = "look-2"
    private const val NOT_NOW = "Couldn't be downloaded"
    private const val NOT_STARTED = "Couldn't start the download"
    private const val CLOSED = "It made the app close"
    /** What the notification says. Like every one of them ([Notices]) it doesn't say what for. */
    internal const val NOTICE = "Downloading a file"
    /** Given up on after this many attempts in a row that brought nothing at all. */
    internal const val TRIES = 6

    sealed interface State {
        /** The app has no library for this phone's processor, or it doesn't start: there is no picture check. */
        data object Unsupported : State
        data object Missing : State
        /** Asked for; waiting for a connection or for the next try. */
        data object Waiting : State
        /** [whole] is how large this half is: the other one has a state of its own. */
        data class Fetching(val done: Long, val whole: Long = BYTES) : State { val percent get() = (done * 100 / whole).toInt().coerceIn(0, 100) }
        data object Checking : State
        data object Ready : State
        /** Stopped, with the reason in a few words; [start] tries again. */
        data class Failed(val why: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** What is known of a half. */
    internal class Known {
        val now = MutableStateFlow<State>(State.Missing)
        /** How it is with the new file while the one before is still used, whatever [now] says of that; null when there is no such thing. */
        val newer = MutableStateFlow<State?>(null)
        /** It was asked for by hand: on any connection. */
        @Volatile var hand = false
        @Volatile var asked = false
        @Volatile var refused = false
        /** Looks up whether it was asked for before the app was last closed. */
        @Volatile var earlier: Job? = null
        /** Held while the file is written, checked or removed. */
        val busy = Mutex()
        /** Attempts in a row that brought nothing. */
        @Volatile var idleTries = 0
        /** How often an earlier run of the app ended while it opened this half; -1 until it has been read. */
        @Volatile var crashes = -1L
    }
    private val halves = LookHalf.entries.associateWith { Known() }
    internal fun of(half: LookHalf) = halves.getValue(half)

    /** Its own client: the library's plain name, no browser's, no site's headers, and nothing that isn't https, wherever it is sent on to. */
    private val http by lazy { plainClient() }
    internal fun plainClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)).followSslRedirects(false)
        .addNetworkInterceptor(Traffic.interceptor).build()

    private fun dir(ctx: Context) = File(ctx.noBackupFilesDir, "look")
    private fun target(ctx: Context, half: LookHalf) = File(dir(ctx), half.file)
    /** Tests fetch from a stand-in. */
    @Volatile internal var fetcherForTests: ((File) -> CheckedFetch)? = null
    private fun fetcher(ctx: Context, half: LookHalf) = target(ctx, half).let { fetcherForTests?.invoke(it) ?: CheckedFetch(http, address(half), half.bytes, half.sha256, it) }

    /** Whether the app holds the library for this phone's processor. Only looks for it; nothing is loaded. */
    fun supported(ctx: Context): Boolean = works(ctx, LookHalf.Picture)
    private fun works(ctx: Context, half: LookHalf) = !of(half).refused && has(ctx)
    private var found: Boolean? = null
    private fun has(ctx: Context): Boolean = found ?: runCatching {
        (ctx.classLoader as? dalvik.system.BaseDexClassLoader)?.let { l -> LIBRARIES.all { l.findLibrary(it) != null } } == true
    }.getOrDefault(false).also { found = it }
    private val LIBRARIES = listOf("onnxruntime", "onnxruntime4j_jni")

    /** The checked file, or as long as that hasn't come the one before; null when neither is there or it can't be used here. */
    fun file(ctx: Context, half: LookHalf = LookHalf.Picture): File? = if (!works(ctx, half) || crashed(ctx, half)) null else whole(ctx, half) ?: old(ctx, half)
    private fun whole(ctx: Context, half: LookHalf) = target(ctx, half).takeIf { it.length() == half.bytes }
    private fun old(ctx: Context, half: LookHalf) = half.old?.let { File(dir(ctx), it) }?.takeIf { it.length() == half.before!!.bytes }
    /** Whether [f] is of use to [half]: its file, finished or not, the one before, and the mark. */
    private fun wanted(ctx: Context, half: LookHalf, f: File) = f.name.startsWith(half.file) || f == old(ctx, half) || f == mark(ctx, half)

    /** Grows by one before a half is opened and goes once that went well: what is left of it when the app starts was a crash. */
    private fun mark(ctx: Context, half: LookHalf) = File(dir(ctx), "${half.name.lowercase()}-opening")
    /** Twice in a row is no accident. The app must not be closed by this at every start, so it is off until [start] is asked for. */
    private fun crashed(ctx: Context, half: LookHalf): Boolean = of(half).run {
        if (crashes < 0) synchronized(this) { if (crashes < 0) { val n = mark(ctx, half).length(); crashes = if (n >= 2 && back(ctx, half)) { mark(ctx, half).delete(); 0 } else n } }
        crashes >= 2
    }

    /** The new file doesn't work on this phone: the one before, kept until the new one has answered, is used again. False when it isn't there. */
    private fun back(ctx: Context, half: LookHalf): Boolean {
        val new = whole(ctx, half) ?: return false
        if (old(ctx, half) == null || !new.delete()) return false
        AppLog.w("Picture check: the new file doesn't work on this phone, the one before is used again")
        runCatching { unfit(ctx, half).createNewFile() }
        return true
    }
    /** There when the new file didn't work here: it isn't fetched again. */
    private fun unfit(ctx: Context, half: LookHalf) = File(dir(ctx), "${half.file}.unfit")

    internal fun guard(ctx: Context, half: LookHalf = LookHalf.Picture) = object : LookNet.Guard {
        override fun opening() { runCatching { mark(ctx, half).appendBytes(byteArrayOf(1)) } }
        override fun survived() { mark(ctx, half).delete() }
        override fun unused() { runCatching { mark(ctx, half).run { if (length() > 1) java.io.RandomAccessFile(this, "rw").use { it.setLength(it.length() - 1) } else delete() } } }
        override suspend fun sound() = recheck(ctx, half)
        override fun answered(file: File) { if (file == target(ctx, half)) old(ctx, half)?.delete() }
        override fun instead() = back(ctx, half)
        override fun refuse() { of(half).refused = true; of(half).now.value = State.Unsupported }
    }

    /** As when the app has just started, on a phone the library fits ([library]) or doesn't. */
    internal fun restartForTests(library: Boolean) {
        found = library
        // (Of the start before: what it finds would be said of this one.)
        kotlinx.coroutines.runBlocking { for (k in halves.values) k.earlier?.cancelAndJoin() }
        // (In one go: whoever still asks from before must not find half of it.)
        for (k in halves.values) synchronized(k) { k.refused = false; k.crashes = -1; k.idleTries = 0; k.hand = false; k.now.value = State.Missing; k.newer.value = null; k.asked = false }
    }

    /** There once the files were removed, or their download stopped, by hand; until they are asked for again. */
    private fun off(ctx: Context) = File(dir(ctx), "removed")
    /** Whether they were removed by hand: then the start of the app is no reason to fetch them again. */
    fun removed(ctx: Context): Boolean = off(ctx).exists()

    /** What both halves take on the phone now, an unfinished download included. (Not what goes with the next picture.) */
    fun bytes(ctx: Context): Long { val going = LookHalf.entries.filter { whole(ctx, it) != null }.mapNotNull { old(ctx, it) }; return dir(ctx).listFiles()?.filter { it !in going }?.sumOf { it.length() } ?: 0 }

    /** How it is with one half. The picture check is ready as soon as the picture half is. */
    fun state(ctx: Context, half: LookHalf = LookHalf.Picture): StateFlow<State> = of(half).run {
        // (Whoever asks meanwhile waits: it would hear of no file.)
        if (!asked) synchronized(this) { if (!asked) {
            now.value = when {
                !works(ctx, half) -> State.Unsupported
                crashed(ctx, half) -> State.Failed(CLOSED)
                file(ctx, half) != null -> State.Ready
                else -> State.Missing
            }
            // Asked for before the app was last closed: it carries on by itself.
            if (now.value == State.Missing) earlier = scope.launch {
                val pending = runCatching { WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(half.job).first().any { !it.state.isFinished } }.getOrDefault(false)
                if (pending) now.compareAndSet(State.Missing, State.Waiting)
            }
            asked = true
        } }
        now
    }

    /**
     * A sentence was asked about ([Looker.sentence]) and the words half isn't there. It is fetched, provided that the picture half is
     * there or on its way (else nobody wants the picture check now); and not again by itself once that has failed.
     */
    internal fun wordsWanted(ctx: Context) {
        val picture = state(ctx).value
        if (state(ctx, LookHalf.Words).value == State.Missing && picture != State.Missing && picture != State.Unsupported && picture !is State.Failed) start(ctx, LookHalf.Words)
    }

    /**
     * Fetches a half unless it is there or on its way. Also what "Try again" does, and there is one of those for both: asked for
     * the picture half, it takes up the words half as well if that one failed.
     */
    fun start(ctx: Context, half: LookHalf = LookHalf.Picture) {
        if (half == LookHalf.Picture && state(ctx, LookHalf.Words).value is State.Failed) start(ctx, LookHalf.Words)
        val k = of(half)
        when (state(ctx, half).value) {
            State.Unsupported, State.Ready, State.Checking, is State.Fetching -> return
            else -> {}
        }
        mark(ctx, half).delete(); off(ctx).delete(); k.crashes = 0
        if (file(ctx, half) != null) { k.now.value = State.Ready; return }
        k.idleTries = 0
        k.now.value = State.Waiting
        // Replaces one that is waiting for its next try, so that asking again starts at once.
        enqueue(ctx, half, NetworkType.CONNECTED, ExistingWorkPolicy.REPLACE) { k.now.value = State.Failed(NOT_STARTED) }
    }

    /** The file that is to take the place of the one in use, see [Known.newer]. */
    fun newer(half: LookHalf = LookHalf.Picture): StateFlow<State?> = of(half).newer

    /** Fetches the new file while the one before goes on being used: by itself over Wi-Fi, and [now] on any connection. */
    fun renew(ctx: Context, now: Boolean = false) {
        val half = LookHalf.Picture; val k = of(half)
        // (There already, it is used, and the one before goes with its first answer.)
        if (state(ctx, half).value != State.Ready || old(ctx, half) == null || whole(ctx, half) != null || unfit(ctx, half).exists()) return
        when (k.newer.value) { null -> {}; State.Checking, is State.Fetching -> return; else -> if (!now) return }
        k.idleTries = 0
        k.hand = now; k.newer.value = if (now) State.Waiting else State.Missing
        enqueue(ctx, half, if (now) NetworkType.CONNECTED else NetworkType.UNMETERED, if (now) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP) { k.newer.value = State.Failed(NOT_STARTED) }
    }

    /** Nobody wants it any more: the new file isn't fetched, and what came of it goes. The one before stays; not so if the new one is there already, for no next picture would take it away. */
    suspend fun stopRenewing(ctx: Context) = withContext(NonCancellable + Dispatchers.IO) {
        val half = LookHalf.Picture
        try { withTimeoutOrNull(5000) { WorkManager.getInstance(ctx).cancelUniqueWork(half.job).await() } } catch (e: Exception) { AppLog.w("Picture check: the download couldn't be stopped", e) }
        of(half).busy.withLock { File(target(ctx, half).path + ".part").delete(); if (whole(ctx, half) != null) old(ctx, half)?.delete(); of(half).newer.value = null }
    }

    private fun enqueue(ctx: Context, half: LookHalf, on: NetworkType, policy: ExistingWorkPolicy, failed: () -> Unit) {
        val req = OneTimeWorkRequestBuilder<LookModelWorker>().setInputData(workDataOf(LookModelWorker.HALF to half.name))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(on).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
        fun no(t: Throwable) { AppLog.w("Picture check: the download couldn't be started", t); failed() }
        // (That there is no room on the phone to note it, for one, is only heard of afterwards.)
        runCatching { WorkManager.getInstance(ctx).enqueueUniqueWork(half.job, policy, req) }.onFailure(::no)
            .onSuccess { scope.launch { try { it.await() } catch (e: CancellationException) { throw e } catch (t: Throwable) { no(t) } } }
    }

    /**
     * Stops what is being fetched and removes [which] files, finished or not. Once begun it is finished, also when whoever asked has
     * gone. [byHand]: they aren't fetched again by themselves ([removed]); not so when the app only does without them for now.
     */
    suspend fun remove(ctx: Context, which: List<LookHalf> = LookHalf.entries, byHand: Boolean = true) = withContext(NonCancellable + Dispatchers.IO) {
        // Waited for: a job that begins just then would fetch on, and have the last word.
        for (h in which) try { withTimeoutOrNull(5000) { WorkManager.getInstance(ctx).cancelUniqueWork(h.job).await() } } catch (e: Exception) { AppLog.w("Picture check: the download couldn't be stopped", e) }
        // What it found before the jobs were cancelled is out of date, and would say "waiting" of a file that nobody fetches.
        for (h in which) of(h).earlier?.cancelAndJoin()
        if (LookHalf.Picture in which) PictureCheck.close()
        // (Only what is removed is waited for: the other half may be on its way for a good while yet.)
        val locks = which.sorted().map { of(it).busy }; for (l in locks) l.lock()
        try {
            val kept = LookHalf.entries - which.toSet()
            dir(ctx).listFiles()?.forEach { f -> if (kept.none { wanted(ctx, it, f) }) f.delete() }
            if (byHand) runCatching { dir(ctx).mkdirs(); off(ctx).createNewFile() }
            for (h in which) { of(h).newer.value = null; of(h).now.value = if (works(ctx, h)) State.Missing else State.Unsupported }
        } finally { for (l in locks) l.unlock() }
    }

    /** The file is there and can't be opened: it is checked once more, and goes if it is no longer what was fetched. True when it was sound. */
    private suspend fun recheck(ctx: Context, half: LookHalf): Boolean = withContext(Dispatchers.IO) {
        suspend fun check(): Boolean {
            val f = file(ctx, half) ?: return false
            // Only what was read and is wrong, or can't be read at all. Not being allowed to finish says nothing about the file.
            val sound = try { if (f == target(ctx, half)) fetcher(ctx, half).right(f) else CheckedFetch.checksum(f) == half.before!!.sha256 } catch (e: IOException) { false }
            if (!sound) { AppLog.w("Picture check: the file is damaged and was removed"); f.delete(); if (file(ctx, half) == null) of(half).now.value = State.Failed("The file was damaged") }
            return sound
        }
        // (The one before is never written to. While the new one comes, which may take long, nobody has to wait for that.)
        if (whole(ctx, half) == null) check() else of(half).busy.withLock { check() }
    }

    /** One attempt, for the background job. [progress] hears how far it is, in percent. */
    internal suspend fun attempt(ctx: Context, half: LookHalf = LookHalf.Picture, progress: (Int) -> Unit): CheckedFetch.End {
        state(ctx, half)
        return of(half).run { busy.withLock {
            // The one before is there: how the picture check is doesn't change by this, and only [Known.newer] says how far it is.
            val quiet = whole(ctx, half) == null && old(ctx, half) != null
            // (The check may have been turned off meanwhile, or before: that it came doesn't change that. "Try again" does.)
            fun say(s: State) { if (!quiet) newer.value = null else if (s != State.Ready) { newer.value = if (s == State.Waiting && !hand) State.Missing else s; return }
                now.value = if (s != State.Ready) s else if (!works(ctx, half)) State.Unsupported else if (crashed(ctx, half)) State.Failed(CLOSED) else s }
            // Stopped before it began: it has nothing to say.
            currentCoroutineContext().ensureActive()
            // Android still had this job from before that was found out.
            if (quiet && unfit(ctx, half).exists()) { newer.value = null; return@withLock CheckedFetch.End.Stop("It doesn't work on this phone") }
            // What an older version of the app fetched is of no use to this one. The other half stays as it is, finished or not.
            dir(ctx).listFiles()?.forEach { f -> if (LookHalf.entries.none { wanted(ctx, it, f) }) f.delete() }
            val f = fetcher(ctx, half)
            val before = f.kept
            try {
                val end = f.run { done ->
                    val s = if (done >= half.bytes) State.Checking else State.Fetching(done, half.bytes)
                    say(s)
                    progress((s as? State.Fetching)?.percent ?: 100)
                }
                idleTries = if (f.kept > before) 0 else idleTries + 1
                say(when (end) {
                    CheckedFetch.End.Done -> {
                        AppLog.i("Picture check: file downloaded (${Format.size(half.bytes)})")
                        // It is judged by itself: how often the one before made the app close is no fault of the new one. And one that did so twice is nothing to go back to.
                        if (quiet) { if (crashed(ctx, half)) old(ctx, half)?.delete() else mark(ctx, half).delete() }
                        State.Ready
                    }
                    is CheckedFetch.End.Later -> { AppLog.i("Picture check: download interrupted (${end.why})"); if (idleTries >= TRIES) State.Failed(NOT_NOW) else State.Waiting }
                    is CheckedFetch.End.Stop -> { AppLog.w("Picture check: download stopped (${end.why})"); State.Failed(end.why) }
                })
                end
            } catch (e: CancellationException) {
                // Android stopped it (the connection went, most often) and starts it again; or it was removed, and then remove() has the last word.
                say(State.Waiting)
                throw e
            } catch (t: Throwable) {
                // Nothing foreseen. It must not go on saying that it is being fetched: "Try again" would do nothing.
                AppLog.w("Picture check: download stopped (${t.javaClass.simpleName})")
                say(State.Failed(NOT_NOW))
                CheckedFetch.End.Stop(NOT_NOW)
            }
        // From the next picture on the new one is used. (Without [Known.busy]: who has the model open may be waiting for that.)
        } }.also { if (it == CheckedFetch.End.Done) try { if (old(ctx, half) != null) PictureCheck.close() } finally { of(half).newer.value = null } }
    }
}

/** Fetches one half as background work: it goes on with the app closed, and picks up where it was when the connection comes back. */
class LookModelWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val half = LookHalf.entries.find { it.name == params.inputData.getString(HALF) } ?: LookHalf.Picture

    private fun info(text: String): ForegroundInfo {
        val n = Notices.builder(applicationContext, RedGrabApp.CH_PROGRESS).setContentTitle(LookModel.NOTICE).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).build()
        return ForegroundInfo(12 + half.ordinal, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override suspend fun doWork(): Result = BatteryUse.during(BatteryUse.Kind.PictureCheck) { fetch() }

    private suspend fun fetch(): Result {
        if (!LookModel.supported(applicationContext)) return Result.success()
        // Android may refuse this from the background; the download then simply has less time per go.
        runCatching { setForeground(info("")) }
        var shown = 0L
        suspend fun attempt() = LookModel.attempt(applicationContext, half) { percent ->
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - shown > 1500) { shown = now; runCatching { setForegroundAsync(info("$percent%")) } }
        }
        var end = attempt()
        // Cut off, but it got on: again soon. Android's own waits double each time, whatever came of the one before: with a connection that drops now and then it would be hours.
        while (end is CheckedFetch.End.Later && LookModel.of(half).idleTries == 0) { delay(SOON_MS); end = attempt() }
        // What stopped it for good is in LookModel's state, with "Try again" beside it; the job itself is over.
        return if (end is CheckedFetch.End.Later && LookModel.of(half).idleTries < LookModel.TRIES) Result.retry() else Result.success()
    }

    companion object { internal const val HALF = "half"; private const val SOON_MS = 2_000L }
}

/**
 * Fetches one known file: goes on where an earlier attempt stopped, never takes more than the file is long, and gives it its
 * name only once its size and checksum are right. Knows nothing of Android, so all of it is tested on the computer.
 */
internal class CheckedFetch(private val http: OkHttpClient, private val address: String, private val bytes: Long, private val sha256: String,
                            private val out: File, private val room: () -> Long = { out.parentFile?.usableSpace ?: 0 }) {

    sealed interface End {
        data object Done : End
        /** Cut short in a way that passes by itself. What came is kept. */
        data class Later(val why: String) : End
        /** Trying again by itself wouldn't help. */
        data class Stop(val why: String) : End
    }

    private val part = File(out.path + ".part")
    /** How much is on the phone, finished or not. */
    val kept: Long get() = if (out.length() == bytes) bytes else part.length()

    /** What is on the phone, or what the server sends, isn't (the rest of) the file. */
    private class Unfit : Exception()

    /** One attempt. [progress] hears how many bytes are there; the whole number means that it is being checked. */
    suspend fun run(progress: (Long) -> Unit = {}): End = withContext(Dispatchers.IO) {
        if (out.length() == bytes) return@withContext End.Done
        out.parentFile?.mkdirs()
        if (part.length() > bytes) part.delete()
        // What an earlier attempt left may not fit, or be spoiled: then once more from the beginning. A fresh download that is wrong stays wrong.
        do {
            val older = part.length() > 0
            try { return@withContext once(progress) } catch (e: Unfit) { part.delete() }
        } while (older)
        End.Stop(WRONG)
    }

    private suspend fun once(progress: (Long) -> Unit): End {
        val have = part.length()
        if (have < bytes) {
            if (room() < bytes - have + SPARE) return End.Stop(FULL)
            try {
                receive(have, progress)?.let { return it }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                return if (room() < SPARE) End.Stop(FULL) else End.Later(e.javaClass.simpleName)
            }
            if (part.length() < bytes) return End.Later("cut short")
        }
        progress(bytes)
        // What can't be read back won't get any better: from the beginning the next time.
        if (!try { right(part) } catch (e: IOException) { part.delete(); return End.Stop(UNSTORED) }) throw Unfit()
        return try {
            Files.move(part.toPath(), out.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            End.Done
        } catch (e: IOException) { End.Stop(UNSTORED) }
    }

    /** Whether [f] is the file, by its checksum. */
    suspend fun right(f: File): Boolean = checksum(f) == sha256

    /** Asks for what is missing after [have] and adds it to the part. Null when the answer was taken in, however much of it came. */
    private suspend fun receive(have: Long, progress: (Long) -> Unit): End? = http.newCall(Request.Builder().url(address).tag(Traffic.Kind::class.java, Traffic.Kind.App)
        // As it is: packed on the way it would have another length.
        .header("Accept-Encoding", "identity").apply { if (have > 0) header("Range", "bytes=$have-") }.build()).cancellable { r ->
        val range = r.header("Content-Range")?.takeIf { r.code == 206 }
        val whole = if (r.code == 206) range?.substringAfter('/', "")?.toLongOrNull() else r.body?.contentLength()?.takeIf { it >= 0 }
        // Where the answer begins: the whole file may come although only the rest was asked for.
        val from = if (r.code == 206) range?.removePrefix("bytes ")?.substringBefore('-')?.trim()?.toLongOrNull() else 0
        when {
            r.code == 408 || r.code == 425 || r.code == 429 || r.code >= 500 -> return@cancellable End.Later("HTTP ${r.code}")
            r.code == 416 -> throw Unfit()
            // Left where it was: it would have led out of https (see plainClient).
            r.isRedirect -> return@cancellable End.Stop("The server sent it elsewhere (HTTP ${r.code})")
            r.code != 200 && r.code != 206 -> return@cancellable End.Stop("The server refused it (HTTP ${r.code})")
            whole != null && whole != bytes || from == null || from != 0L && from != have -> throw Unfit()
        }
        var done = from!!
        FileOutputStream(part, done > 0).use { o ->
            val input = r.body!!.byteStream()
            val buf = ByteArray(128 * 1024)
            var told = -1L
            while (true) {
                currentCoroutineContext().ensureActive()
                if (done / STEP != told) { told = done / STEP; progress(done) }
                val n = input.read(buf)
                if (n < 0) break
                if (done + n > bytes) throw Unfit()
                o.write(buf, 0, n)
                done += n
            }
            // On the disk before it gets its name: a phone that goes out just then must not keep an empty file under it.
            o.fd.sync()
        }
        null
    }

    /** Runs the call and hangs up at once when the coroutine is cancelled; a read that waits for the network wouldn't notice by itself. */
    private suspend fun <T> Call.cancellable(use: suspend (Response) -> T): T = coroutineScope {
        // On whichever thread cancels it: one that had to wait for a free thread would hang up late, or never.
        val watch = launch(Dispatchers.Unconfined) { try { awaitCancellation() } finally { cancel() } }
        try { execute().use { use(it) } } finally { watch.cancel() }
    }

    companion object {
        /** Left free on the phone. */
        const val SPARE = 200L shl 20
        const val FULL = "Not enough free storage"
        const val WRONG = "The server has a different file"
        const val UNSTORED = "Couldn't store the file"
        private const val STEP = 1L shl 20

        /** SHA-256, in small letters. */
        suspend fun checksum(f: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s ->
                val buf = ByteArray(1 shl 20)
                while (true) { currentCoroutineContext().ensureActive(); val n = s.read(buf); if (n < 0) break; d.update(buf, 0, n) }
            }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
