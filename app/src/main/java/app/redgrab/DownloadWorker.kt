package app.redgrab

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Downloads the queued clip IDs into the save folder, in the background. */
/** The site says the clip no longer exists (deleted by its uploader or the site). */
class GoneException(site: String) : java.io.IOException("No longer on $site")

class DownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        private const val NAME = "download"
        private const val NOTIF_ID = 1
        private const val NOTIF_DONE_ID = 2

        /** True from the moment a run is requested until its worker finishes. */
        @Volatile var active = false
            private set

        /** True only while a worker is really executing (not while it waits for a connection). */
        @Volatile private var executing = false

        /** True when the stop came from the Pause button rather than from Android (connection lost). */
        @Volatile private var userPaused = false

        /** The partial file being written right now; housekeeping must leave it alone. */
        @Volatile var writing: String? = null
            private set

        internal fun networkOk(ctx: Context, wifiOnly: Boolean): Boolean {
            val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
            val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
            return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (!wifiOnly || caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        }

        /**
         * [items]: clip IDs (HD, falling back to SD) or "<id> HD" / "<id> SD" for a specific quality.
         * Returns false if a run is executing: the clips are then kept and saved when it is done.
         * [wifiOnly]: wait for an unmetered network (background sync with "Wi-Fi only"). [chain]: run after the current one.
         */
        @Synchronized
        fun start(ctx: Context, items: List<String>, wifiOnly: Boolean = false, chain: Boolean = false): Boolean {
            val lib = ctx.library
            val p = lib.prefs
            // What comes by itself gives way; what you paused of it stays as it is.
            if (!p.downloadOwnPaused && !executing) letGo(lib)
            if (active && executing && !chain) {
                // What the running one already has (a sync asks for everything still unsaved, every time) isn't queued a second time.
                val known = lib.readQueue() + p.downloadNext + p.downloadNextWifi
                val fresh = QueueLines.merge(known + items).filter { it !in known }
                if (wifiOnly) p.downloadNextWifi = (p.downloadNextWifi + fresh).distinct() else p.downloadNext = (p.downloadNext + fresh).distinct()
                lib.noteQueued()
                AppLog.i("Download queued behind the running one: ${fresh.size} clips" + if (wifiOnly) " (Wi-Fi only)" else "")
                return false
            }
            // What is left of an earlier run (waiting for a connection or for Wi-Fi, paused, cut off) is never dropped by a new request.
            val stored = lib.readQueue()
            // A queue that starts from nothing starts its count of saved clips from nothing.
            if (!chain && stored.isEmpty() && p.downloadNext.isEmpty() && p.downloadNextWifi.isEmpty()) p.downloadSaved = 0
            // Clips that wait for Wi-Fi keep waiting: a request for any connection goes first, and they follow it.
            val overtakes = stored.isNotEmpty() && p.downloadWifiOnly && !wifiOnly
            if (overtakes) items.mapTo(HashSet(), QueueLines::id).let { asked -> p.downloadNextWifi = (p.downloadNextWifi + stored.filter { QueueLines.id(it) !in asked }).distinct() }
            // A clip is in the queue once, however often it was asked for.
            val queue = when {
                overtakes -> QueueLines.merge(items)
                wifiOnly -> QueueLines.merge(stored + items)
                else -> QueueLines.merge(items + stored)
            }
            val wifi = !overtakes && (wifiOnly || (stored.isNotEmpty() && p.downloadWifiOnly))
            active = true
            userPaused = false
            lib.setQueue(queue)
            p.downloadWifiOnly = wifi
            enqueue(ctx, wifi, chain)
            if ((!chain || wifi) && !networkOk(ctx, wifi)) {
                lib.updateDownload {
                    DownloadProgress(waiting = true, left = queue.size,
                        message = (if (wifi) "Waiting for Wi-Fi. " else "Waiting for a connection. ") + "${queue.size} clip(s) queued; starts automatically.")
                }
            }
            AppLog.i("Download queued: ${items.size} clips" + if (wifiOnly) " (Wi-Fi only)" else "")
            return true
        }

        private fun enqueue(ctx: Context, wifi: Boolean, chain: Boolean = false) {
            val net = if (wifi) androidx.work.NetworkType.UNMETERED else androidx.work.NetworkType.CONNECTED
            val req = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                // Only run with a connection; if it drops, Android restarts the run when it's back.
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(net).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 30, java.util.concurrent.TimeUnit.SECONDS)
                .setInputData(androidx.work.workDataOf("wifi" to wifi))
                .build()
            // No run is working here, so one that is still waiting (for Wi-Fi, or restored by Android after a restart) is
            // replaced by this one, which carries its clips and the connection that fits them.
            val policy = if (chain) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
            WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, policy, req)
        }

        // What the app saves by itself ([CloudFill]) is a list of its own (Prefs.downloadOwn). It gives way to all you ask for, is never
        // mixed with it, and is let go of rather than kept when it can't go on: it is asked for again when its turn comes.

        /** The connection the app's own list was queued for in this process (true: Wi-Fi); null: it isn't. */
        @Volatile private var ownWaits: Boolean? = null

        /** Whether anything you asked for is to be saved: running, waiting or paused. */
        private fun yours(lib: Library): Boolean = active || lib.readQueue().isNotEmpty() || lib.prefs.downloadNext.isNotEmpty() || lib.prefs.downloadNextWifi.isNotEmpty()

        /** Something is being saved, waits to be or is paused; the app's own list is queued already, for the connection it is allowed now ([wifi]). */
        internal fun busy(lib: Library, wifi: Boolean): Boolean = yours(lib) || lib.prefs.downloadOwn.isNotEmpty() && (lib.prefs.downloadOwnPaused || ownWaits == wifi)

        /** Queues [ids] to be saved by themselves; false when there is anything else to be saved. */
        @Synchronized
        internal fun startOwn(ctx: Context, ids: List<String>, wifiOnly: Boolean): Boolean {
            val lib = ctx.library
            if (yours(lib)) return false
            lib.prefs.downloadOwn = ids; lib.prefs.downloadOwnPaused = false
            // (One that was once to stay on the phone has left it since. A place you choose now is noted once its save is queued.)
            ids.filter { lib.state.value.stays[it] == Stay.PHONE }.let { if (it.isNotEmpty()) lib.setStay(it, null) }
            ownWaits = wifiOnly; userPaused = false
            enqueue(ctx, wifiOnly)
            return true
        }

        /**
         * Empties the app's own list; nothing else does. What is left of it is asked for again when its turn comes. With [rest] that is in some
         * hours ([CloudFill]): you took it out, or that is how a run left it.
         */
        @Synchronized
        internal fun letGo(lib: Library, rest: Boolean = false) {
            val p = lib.prefs
            val own = p.downloadOwn
            // (With nothing left to resume, the card that offers it goes.)
            if (p.downloadOwnPaused && lib.readQueue().isEmpty()) lib.updateDownload { if (it.paused) DownloadProgress() else it }
            ownWaits = null; p.downloadOwnPaused = false
            if (own.isEmpty()) return
            p.downloadOwn = emptyList()
            val s = lib.state.value
            val again = if (rest) emptySet() else own.filterTo(HashSet()) { it in s.keptOnline && it !in s.failures }
            // (The hours count from now: the list may have waited for Wi-Fi all day.)
            AutoUpload.note(p) { it.copy(asked = it.asked - again, askedAt = System.currentTimeMillis()) }
        }

        /** With no run working: what was set aside to follow one joins the stored queue, so it is counted and resumed with it. */
        @Synchronized
        private fun foldNext(ctx: Context) { if (!executing) fold(ctx.library) }

        /**
         * As [foldNext]. A queue has one connection, so what waits for Wi-Fi never joins what may use any: it follows that. (No lock:
         * the library does this as it is read, perhaps while a request that holds the lock waits for it.)
         */
        internal fun fold(lib: Library) {
            val p = lib.prefs
            if (p.downloadNext.isEmpty() && p.downloadNextWifi.isEmpty()) return
            val stored = lib.readQueue()
            val any = QueueLines.merge((if (p.downloadWifiOnly) emptyList() else stored) + p.downloadNext)
            val ids = any.mapTo(HashSet(), QueueLines::id)
            val wifi = QueueLines.merge((if (p.downloadWifiOnly) stored else emptyList()) + p.downloadNextWifi).filter { QueueLines.id(it) !in ids }
            lib.setQueue(any.ifEmpty { wifi })
            p.downloadWifiOnly = any.isEmpty()
            p.downloadNext = emptyList(); p.downloadNextWifi = if (any.isEmpty()) emptyList() else wifi
            lib.noteQueued()
        }

        /** What stands still and goes on with "Resume": your queue, or what you paused of the app's own list. Shown as [message] has it. */
        private fun standing(lib: Library, message: (Int) -> String): DownloadProgress {
            val p = lib.prefs
            val n = (lib.readQueue() + p.downloadNext + p.downloadNextWifi).distinct().size.takeIf { it > 0 } ?: if (p.downloadOwnPaused) p.downloadOwn.size else 0
            return if (n > 0) DownloadProgress(paused = true, left = n, message = message(n)) else DownloadProgress()
        }

        /** What the app shows of the downloads as it starts: what is left from last time. */
        internal fun left(lib: Library): DownloadProgress = standing(lib) { "$it clip(s) waiting from last time." }

        /** Pauses: the run stops after the current chunk; what's left stays queued for "Resume". */
        fun stop(ctx: Context) {
            userPaused = true
            WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
            foldNext(ctx)
            if (!executing) {
                // Nothing was running (it was waiting for a connection), so no worker will report back: do it here.
                active = false
                if (!ctx.library.prefs.downloadOwnPaused) letGo(ctx.library)
                ctx.library.updateDownload { standing(ctx.library) { "Paused. $it clip(s) left." } }
            }
            AppLog.i("Download paused by user")
        }

        /** Continues a paused or interrupted run from its saved queue. */
        fun resume(ctx: Context): Boolean {
            foldNext(ctx)
            val p = ctx.library.prefs
            val left = ctx.library.readQueue()
            val own = p.downloadOwn
            p.downloadOwnPaused = false
            if (left.isNotEmpty()) return start(ctx, left)
            // (Nobody asked for these: they go over the connection that is allowed for them, whoever resumes them.)
            return own.isNotEmpty() && startOwn(ctx, own, CloudFill.wifiOnly(p)).also { ctx.library.updateDownload { DownloadProgress() } }
        }

        /** RedGifs' human check is passed: the run it interrupted goes on, and so does what comes by itself. */
        fun checked(ctx: Context) {
            val lib = ctx.library
            val p = lib.prefs
            p.pendingVerification = null; AutoCollect.wake(ctx)
            // Only a run that this check interrupted (not an old, finished queue). What waited for Wi-Fi still does: passing the check doesn't ask for mobile data.
            if (p.resumeAfterVerify) {
                p.resumeAfterVerify = false
                val left = lib.readQueue()
                if (left.isNotEmpty()) start(ctx, left, wifiOnly = p.downloadWifiOnly)
            } else if (lib.download.value.problem && lib.readQueue().isEmpty()) lib.updateDownload { DownloadProgress() } // (a queue of yours that stands keeps its card)
            AutoUpload.more(ctx)
        }

        /** Drops a paused run's queue. */
        fun clear(ctx: Context) {
            val p = ctx.library.prefs
            ctx.library.clearQueue()
            p.downloadNext = emptyList()
            p.downloadNextWifi = emptyList()
            // Of the app's own list what you paused, for some hours. One that is only being stopped along with yours goes on after it.
            if (p.downloadOwnPaused || userPaused) letGo(ctx.library, rest = p.downloadOwnPaused)
            ctx.library.noteQueued()
            ctx.library.updateDownload { DownloadProgress() }
            AutoUpload.more(ctx)
        }

        /** The client the downloads go through, when a test stands in for the sites. */
        @Volatile internal var clientForTests: okhttp3.OkHttpClient? = null

        /** Under this much free room, a file that couldn't be written is taken as "the storage is full". */
        private const val NO_ROOM_BYTES = 16L shl 20

        /**
         * True when the phone had no room for the file. Nothing is wrong with the clip and trying again changes
         * nothing, so the run stops there and keeps its queue.
         */
        fun isStorageFull(e: Throwable): Boolean =
            generateSequence(e) { it.cause }.take(8).any { it.message?.let { m -> "ENOSPC" in m || m.contains("No space left", true) } == true }

        /** True when the failure is "no usable connection", not something wrong with the clip. */
        fun isNetworkError(e: Throwable): Boolean =
            e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketException ||
                e is java.net.SocketTimeoutException || e is javax.net.ssl.SSLException ||
                (e is java.io.IOException && e.message?.contains("unexpected end of stream", true) == true)

        /** Plain-language reason shown next to a failed clip. [site]: where the clip is from. */
        fun reasonFor(e: Throwable, site: String = "RedGifs"): String = when {
            e is GoneException -> e.message ?: "No longer on $site"
            e is HttpException && e.code == 404 -> "Not found on $site (it may have been removed)"
            e is HttpException && e.code == 410 -> "Removed from $site"
            e is HttpException && e.code == 403 -> "$site refused the download (HTTP 403)"
            e is HttpException && e.code == 429 -> "$site is rate limiting; try later"
            e is HttpException -> "$site error (HTTP ${e.code})"
            e is HlsSaver.Unsupported -> e.message ?: "The stream can't be saved"
            e is javax.net.ssl.SSLHandshakeException || e is javax.net.ssl.SSLPeerUnverifiedException ->
                "Secure connection refused (this network may be blocking or inspecting it)"
            isNetworkError(e) -> "Connection lost"
            isStorageFull(e) -> "The phone's storage is full"
            e.message?.contains("playable", true) == true -> "The file wasn't a playable video"
            e.message?.contains("incomplete", true) == true -> "The download was cut short"
            e.message?.contains("folder", true) == true || e.message?.contains("create file", true) == true -> "Couldn't write to the save folder"
            else -> e.message?.take(80) ?: e.javaClass.simpleName
        }
    }

    private val lib = ctx.library
    private var lastNotify = 0L
    private fun isGone(code: Int) = code == 404 || code == 410

    /** Clips this run tried, so a follow-up run doesn't immediately retry its failures. */
    private var attempted: Set<String> = emptySet()

    /** This run works through the app's own list, not through what you asked for. */
    private var own = false
    /** Stopped from outside, by Pause or by Android. */
    private var stopped = false
    /** What the download last ended with, as it was shown before a run of the app's own list: shown again after it. */
    private var before = DownloadProgress()

    override suspend fun doWork(): Result {
        // (Under the lock a request is started with: one that is being queued this instant is in the queue before this run reads it.)
        synchronized(Companion) { executing = true; active = true }
        var result: Result? = null
        try { result = BatteryUse.during(BatteryUse.Kind.Download) { run() }; return result } catch (e: CancellationException) { stopped = true; throw e } finally { settle(result) }
    }

    /** The run is over: what was asked for meanwhile is saved next, or joins what is left. */
    private fun settle(result: Result?) = synchronized(Companion) {
        executing = false; active = false; writing = null
        val p = lib.prefs
        val next = p.downloadNext
        val nextWifi = p.downloadNextWifi
        // Android runs it again when there is a connection.
        val goesOn = result == Result.retry() || (stopped && !userPaused)
        if (own) { p.downloadSaved = 0; if (!goesOn) ownWaits = null }
        if (result == Result.success()) {
            if (next.isNotEmpty()) {
                // Asked for while this run was working. (What waits for Wi-Fi follows after that.)
                p.downloadNext = emptyList()
                AppLog.i("${next.size} more clip(s) asked for meanwhile; continuing")
                start(applicationContext, next, chain = true)
            } else {
                // Collections switched to "sync" while this was running: save their clips next. (Not after the app's own list: nobody asked for anything.)
                val more = if (own) emptyList() else lib.pendingWatched().filter { it !in attempted }
                if (nextWifi.isNotEmpty() || more.isNotEmpty()) {
                    p.downloadNextWifi = emptyList()
                    AppLog.i("${(nextWifi + more).distinct().size} more clip(s) queued; continuing")
                    start(applicationContext, (nextWifi + more).distinct(), wifiOnly = nextWifi.isNotEmpty() || p.syncWifiOnly || inputData.getBoolean("wifi", false), chain = true)
                } else if (p.downloadOwnPaused) lib.updateDownload { standing(lib) { "Paused. $it clip(s) left." } } // still there, and still for you to resume
            }
        } else if (goesOn && next.isNotEmpty() && (own || p.downloadWifiOnly)) {
            // You asked for these over any connection: they don't wait for Wi-Fi with the others.
            p.downloadNext = emptyList()
            start(applicationContext, next)
        } else if (goesOn && own && nextWifi.isNotEmpty()) {
            p.downloadNextWifi = emptyList()
            start(applicationContext, nextWifi, wifiOnly = true)
        } else fold(lib) // paused, stopped or waiting to try again: they join what is left
        lib.noteQueued()
        AutoUpload.more(applicationContext)
    }

    /** Whether the app's own list may go on, as things are at this moment: not once you ask for something yourself, and not where it would no longer be begun. */
    private fun ownGoesOn(): Boolean = lib.prefs.let { p ->
        p.keep == Keep.Cloud && !p.uploadsPaused && p.storageJob == null && p.downloadNext.isEmpty() && p.downloadNextWifi.isEmpty() && lib.readQueue().isEmpty() &&
            (inputData.getBoolean("wifi", false) || !CloudFill.wifiOnly(p) || networkOk(applicationContext, true))
    }

    /** What is still to be fetched of the app's own list. */
    private fun ownLeft(): List<String> { val go = CloudFill.left(lib.state.value).toHashSet(); return lib.prefs.downloadOwn.filter { it in go } }

    /** Whether [clip] is still to be fetched when its turn comes: one you deleted meanwhile isn't. */
    private fun wanted(clip: Clip): Boolean = if (own) clip.id in ownLeft() else !lib.deleted(clip.id)

    /** RedGifs refused one clip, but not the session: that is about the clip. */
    private suspend fun sessionWorks(): Boolean = runCatching { RedGifsApi(lib.prefs.token!!, lib.prefs.userAgent!!, redGifsClientForTests).checkSignedIn() }.isSuccess

    private suspend fun run(): Result = withContext(Dispatchers.IO) {
        val prefs = lib.prefs
        // Clips are being moved in or out: this run waits (Android tries again shortly) rather than write where files are being taken from.
        if (prefs.storageJob != null) { AppLog.i("Download waits for the move to finish"); return@withContext Result.retry() }
        val folder = lib.folder()
        val token = prefs.token
        val ua = applicationContext.userAgent
        // The RedGifs sign-in is only needed for RedGifs clips; other sites' clips download without it.
        val stored = lib.readQueue()
        own = stored.isEmpty()
        // (A queue that was emptied leaves its run standing: that one doesn't take up what you paused.)
        if (own && prefs.downloadOwnPaused) return@withContext Result.success()
        val queue = if (!own) stored else if (ownGoesOn()) ownLeft() else emptyList()
        val api = if (token != null && prefs.userAgent != null) RedGifsApi(token, ua) else null
        if (own && (queue.isEmpty() || api == null || folder == null)) {
            letGo(lib)
            lib.updateDownload { if (it.running || it.waiting) DownloadProgress() else it }
            return@withContext Result.success()
        }
        val (queuedRedGifs, queuedOther) = queue.partition { OnlineSource.of(it.substringBefore(' ')) == OnlineSource.RedGifs }
        if (folder == null || (api == null && queuedOther.isEmpty())) {
            val why = if (folder == null) "Save folder is missing or not writable. Choose it again in Settings." else "Not signed in."
            AppLog.e("Download not started: $why")
            lib.updateDownload { DownloadProgress(message = why, problem = true, left = lib.readQueue().size) }
            return@withContext Result.failure()
        }
        if (api == null && queuedRedGifs.isNotEmpty()) AppLog.w("Not signed in to RedGifs: its clips in this run are skipped")
        // Leftovers of a stream download that was cut off (only one run works at a time).
        java.io.File(applicationContext.cacheDir, "hls").deleteRecursively()
        val http = clientForTests ?: api?.http ?: RedGifsApi.clientFor(ua)
        val byId = lib.state.value.clips.associateBy { it.id }
        // HD by default; SD only when HD doesn't exist or the queue entry asks for SD.
        val preferred = Quality.HD
        // Resolve each queue entry to (clip, quality), skipping qualities that are already saved.
        val todo = queue.mapNotNull { line ->
            val parts = line.split(" ")
            val clip = byId[parts[0]]?.takeIf { !it.isCopy && !it.imported && !it.isImage } ?: return@mapNotNull null
            // Deleted on its site: nothing to fetch. (Asking for one again by hand clears that mark first.)
            if (clip.id in lib.state.value.dead) return@mapNotNull null
            if (api == null && OnlineSource.of(clip.id) == OnlineSource.RedGifs) return@mapNotNull null
            val asked = parts.getOrNull(1)?.let { runCatching { Quality.valueOf(it) }.getOrNull() }
            val have = lib.state.value.qualities[clip.id] ?: emptySet()
            if (asked == null && have.isNotEmpty()) return@mapNotNull null // already saved in some quality
            // Kept in the cloud only (it left the phone since it was queued): there is nothing to fetch.
            if (clip.id in lib.state.value.cloudOnly) return@mapNotNull null
            val q = asked ?: preferred
            // Kept on RedGifs only, and listed there without an address: RedGifs is asked for it, or says that the clip is gone.
            if (clip.hd == null && clip.sd == null && clip.id in lib.state.value.keptOnline) return@mapNotNull clip to q
            // Fall back to the other quality if RedGifs has no file for this one.
            val actual = if (clip.url(q) != null) q else if (q == Quality.HD) Quality.SD else Quality.HD
            if (actual in have || clip.url(actual) == null) null else clip to actual
        }.distinctBy { (clip, q) -> clip.id to q }
        attempted = todo.mapTo(HashSet()) { it.first.id }
        AppLog.i("Download started: ${todo.size} clips" + if (own) " from RedGifs only" else "")
        // What earlier runs of this queue saved: the numbers shown are for the queue, not for one run of it.
        val carried = if (own) 0 else prefs.downloadSaved
        // A run with nothing left to do (everything it was asked for is saved by now) leaves the result that is showing alone.
        if (todo.isEmpty() && (carried > 0 || (!own && queue.all { lib.state.value.has(QueueLines.id(it)) }))) {
            lib.clearQueue()
            lib.updateDownload {
                if (carried == 0 && !it.message.startsWith("Saved")) DownloadProgress()
                else it.copy(running = false, waiting = false, paused = false, problem = false, left = 0, currentId = null, etaSec = -1,
                    message = if (it.message.startsWith("Saved")) it.message else "Saved $carried clips.")
            }
            return@withContext Result.success()
        }

        // (Not what a run stopped over: that is dealt with by now.)
        if (own) before = lib.download.value.takeIf { !it.running && !it.waiting && !it.paused && !it.problem } ?: DownloadProgress()
        var progress = DownloadProgress(running = true, queued = todo.size, saved = carried, message = "Starting…")
        lib.updateDownload { progress }
        runCatching { setForeground(foreground(progress)) }

        var runBytes = 0L
        var finishedOk = 0
        var gone = 0
        var speed = 0.0
        var windowStart = SystemClock.elapsedRealtime()
        var windowBytes = 0L
        var stoppedForAuth = false
        var needsCheck: String? = null
        var gaveWay = false
        var lostNetwork = false
        var storageFull = false

        try {
            for ((i, item) in todo.withIndex()) {
                val (clip, quality) = item
                currentCoroutineContext().ensureActive()
                if (own && !ownGoesOn()) { gaveWay = true; break }
                if (!wanted(clip)) { progress = progress.copy(done = i + 1); continue }
                fileHave = 0; fileTotal = -1
                progress = progress.copy(currentId = clip.id, currentBytes = 0, currentTotal = -1, message = "Saving clip ${i + 1} of ${todo.size}")
                publish(progress, force = true)
                try {
                    saveWithRetry(http, api, folder, clip, quality) { n ->
                        fileHave += n
                        progress = progress.copy(currentBytes = fileHave, currentTotal = fileTotal)
                        runBytes += n
                        windowBytes += n
                        val now = SystemClock.elapsedRealtime()
                        val dt = now - windowStart
                        if (dt >= 1000) {
                            val inst = windowBytes * 1000.0 / dt
                            speed = if (speed == 0.0) inst else speed * 0.7 + inst * 0.3
                            windowStart = now
                            windowBytes = 0
                        }
                        // Time left = clips left × average clip size so far ÷ speed.
                        val avg = if (finishedOk > 0) runBytes.toDouble() / finishedOk else 0.0
                        val eta = if (avg > 0 && speed > 0) ((todo.size - i) * avg / speed).toLong() else -1
                        progress = progress.copy(bytesPerSec = speed.toLong(), etaSec = eta)
                        publish(progress)
                    }
                    if (prefs.downloadFullSaid) prefs.downloadFullSaid = false
                    BatteryUse.did(BatteryUse.Kind.Download)
                    // (Those that come by themselves keep their place: where you kept them on RedGifs.)
                    if (lib.markFetched(clip, quality, since = if (own) lib.keptSince(clip.id) else null)) {
                        // It was said to be gone, and here it is.
                        if (fileHave > 0 && lib.state.value.online[clip.id] == false) lib.setOnline(clip.id, true)
                        finishedOk++
                        if (!own) prefs.downloadSaved = carried + finishedOk
                        progress = progress.copy(saved = carried + finishedOk)
                        // Its small preview copy is made straight away, so the grid can play it at once.
                        runCatching { lib.fileUri(quality.fileName(clip.id))?.let { PreviewMaker.request(applicationContext, clip, it, onScreen = false) } }
                    } else AppLog.i("${clip.id} was deleted while it was being fetched: its file goes too")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AuthException) {
                    if (e.code == 403 && sessionWorks()) {
                        AppLog.w("${clip.id}: RedGifs refuses this clip; the others go on")
                        lib.markFailed(clip.id, reasonFor(HttpException(403, "Refused")))
                        progress = progress.copy(failed = progress.failed + 1, done = i + 1)
                        continue
                    }
                    stoppedForAuth = true
                    throw e
                } catch (e: VerificationRequiredException) {
                    needsCheck = e.subject
                    throw e
                } catch (e: Exception) {
                    // No connection at all is not this clip's fault: stop here and wait for the network.
                    if (isNetworkError(e) && !online()) {
                        lostNetwork = true
                        AppLog.w("Connection lost during ${clip.id}; the run will continue when it's back")
                        break
                    }
                    // No room on the phone is not this clip's fault either: it stays queued with the ones after it.
                    if (isStorageFull(e) || (e !is HttpException && e !is GoneException && e !is HlsSaver.Unsupported && !isNetworkError(e) && noRoom())) {
                        storageFull = true
                        AppLog.w("No room left on the phone during ${clip.id}; the run stops and keeps its queue")
                        break
                    }
                    val kept = clip.id in lib.state.value.keptOnline
                    // Deleted while it was being fetched, its unfinished file with it: no failure.
                    if (lib.deleted(clip.id)) lib.dropPartial(clip.id)
                    else if (e is GoneException && kept && runCatching { lib.goneOnline(clip.id) }.getOrNull() != null) {
                        // It was kept on RedGifs only: what the play cache had of it is its file now.
                        lib.dropPartial(clip.id)
                        finishedOk++
                        if (!own) prefs.downloadSaved = carried + finishedOk
                        progress = progress.copy(saved = carried + finishedOk)
                    } else if (e is GoneException) {
                        // Deleted on the site: remembered as such, never retried, and not reported as a failed download.
                        AppLog.w("${clip.id}: ${e.message}; marked as removed and not tried again")
                        lib.markFailed(clip.id, reasonFor(e), dead = true)
                        gone++
                        // Nothing of it is left looking like an unfinished download.
                        lib.dropPartial(clip.id)
                        // (One that was kept on RedGifs only has nothing else to stay in the library by: its collections are left as they are.)
                        if (!kept) prune(clip)
                    } else if (own && e is HttpException && e.code == 429) {
                        // Too much is asked of RedGifs, which says nothing of this clip: the rest comes in some hours.
                        AppLog.w("RedGifs is rate limiting; the run stops")
                        break
                    } else {
                        AppLog.e("Failed to save ${clip.id}: ${e.message}", e.takeUnless { it is HttpException || isNetworkError(it) })
                        lib.markFailed(clip.id, reasonFor(e, OnlineSource.of(clip.id).label))
                        progress = progress.copy(failed = progress.failed + 1)
                    }
                }
                progress = progress.copy(done = i + 1)
            }
        } catch (e: AuthException) {
            AppLog.e("Download stopped: signed out or session expired")
            // (The one that was refused: you may have signed in anew meanwhile.)
            if (own) AutoUpload.note(prefs) { it.copy(refused = e.token ?: prefs.token.hashCode()) }
        } catch (e: VerificationRequiredException) {
            AppLog.w("Download paused: RedGifs asks for a human check")
        } catch (e: CancellationException) {
            if (own) {
                val left = ownLeft()
                if (userPaused && left.isNotEmpty()) { prefs.downloadOwn = left; prefs.downloadOwnPaused = true } else if (userPaused) letGo(lib)
                lib.updateDownload { if (prefs.downloadOwnPaused) progress.copy(running = false, paused = true, left = left.size, currentId = null, etaSec = -1, message = "Paused. $finishedOk saved, ${left.size} left.") else before }
                throw e
            }
            // Paused by you (or stopped by Android): remember what's left so "Resume" continues from here.
            val left = todo.drop(progress.done).map { (c, q) -> "${c.id} ${q.name}" }
            lib.setQueue(left)
            if (userPaused || left.isEmpty()) {
                lib.updateDownload {
                    progress.copy(running = false, paused = left.isNotEmpty(), left = left.size, currentId = null, etaSec = -1,
                        message = "Paused. ${carried + finishedOk} saved, ${left.size} left.")
                }
            } else {
                // Android stopped the run because the connection went away; it starts it again when it's back.
                AppLog.w("Connection lost; ${left.size} clip(s) left. The run continues when it's back")
                lib.updateDownload {
                    progress.copy(running = false, waiting = true, left = left.size, currentId = null, etaSec = -1,
                        message = "Waiting for a connection. ${carried + finishedOk} saved, ${left.size} left; continues automatically.")
                }
            }
            throw e
        }

        if (own) return@withContext ownEnded(progress, gaveWay, lostNetwork, storageFull, stoppedForAuth, needsCheck)

        if (lostNetwork) {
            val left = todo.drop(progress.done).map { (c, q) -> "${c.id} ${q.name}" }
            lib.setQueue(left)
            lib.updateDownload {
                progress.copy(running = false, waiting = true, left = left.size, currentId = null, etaSec = -1,
                    message = "Waiting for a connection. ${left.size} clip(s) left; continues automatically.")
            }
            return@withContext Result.retry() // WorkManager runs it again once a network is available
        }

        if (storageFull) {
            val left = todo.drop(progress.done).map { (c, q) -> "${c.id} ${q.name}" }
            lib.setQueue(left)
            val msg = "Storage is full. ${left.size} clip(s) left. Free up space, then resume."
            AppLog.w("Download stopped: $msg")
            lib.updateDownload { progress.copy(running = false, currentId = null, etaSec = -1, message = msg, problem = true, left = left.size) }
            // Said once: a sync that starts the queue again while the phone is still full doesn't repeat it.
            if (!prefs.downloadFullSaid) { prefs.downloadFullSaid = true; notifyDone(Notices.FULL) }
            return@withContext Result.failure()
        }

        // Keep what's left in the queue so "Resume" picks up exactly where this stopped.
        var waiting = 0
        if (stoppedForAuth || needsCheck != null) {
            val left = todo.drop(progress.done).map { (c, q) -> "${c.id} ${q.name}" }
            lib.setQueue(left)
            waiting = left.size
        } else {
            lib.clearQueue() // finished: nothing left to resume
        }
        needsCheck?.let {
            lib.prefs.pendingVerification = it
            lib.prefs.resumeAfterVerify = true
            notifyVerify()
        }
        val msg = when {
            // The check continues the download by itself once it is passed (see VerifyActivity).
            needsCheck != null -> "Paused: RedGifs wants a quick human check."
            stoppedForAuth -> "Session expired. Sign in again, then resume."
            progress.failed > 0 -> "Saved ${carried + finishedOk} clips, ${progress.failed} failed. Open the Failed filter to see why and retry."
            else -> "Saved ${carried + finishedOk} clips."
        } + if (gone > 0 && needsCheck == null && !stoppedForAuth) " $gone no longer exist." else ""
        AppLog.i("Download finished: $msg (${Format.size(runBytes)})")
        lib.updateDownload { progress.copy(running = false, currentId = null, etaSec = -1, message = msg, problem = stoppedForAuth || needsCheck != null, left = waiting) }
        // A run that only found deleted clips has nothing worth a notification.
        // A "finished" notification is for when you aren't looking: not while the app is on screen (it shows the
        // result itself), and not for a single clip. Something that needs you (a check, a sign-in) is always said.
        val needsYou = stoppedForAuth || needsCheck != null
        if (needsYou || (!RedGrabApp.inFront && todo.size > 1 && (finishedOk > 0 || progress.failed > 0)))
            notifyDone(Notices.done(carried + finishedOk, progress.failed, needsCheck != null, stoppedForAuth))
        if (stoppedForAuth || needsCheck != null) Result.failure() else Result.success()
    }

    /**
     * The end of a run through the app's own list. It is quiet about it, unless clips failed or you are needed; and nothing of the list is left
     * standing: [AutoBackupWorker] asks for the rest again, once it can go on.
     */
    private fun ownEnded(p: DownloadProgress, gaveWay: Boolean, lostNetwork: Boolean, full: Boolean, signedOut: Boolean, check: String?): Result {
        val prefs = lib.prefs
        val left = ownLeft().size
        if (lostNetwork && prefs.downloadNext.isEmpty()) { lib.updateDownload { before }; return Result.retry() }
        when {
            // It counts as gone wrong, so it is tried again in some hours and not at once.
            full -> { letGo(lib, rest = true); if (!prefs.downloadFullSaid) { prefs.downloadFullSaid = true; notifyDone(Notices.FULL) } }
            signedOut -> { letGo(lib); notifyDone(Notices.done(0, 0, needsCheck = false, signedOut = true)) }
            check != null -> { letGo(lib); prefs.pendingVerification = check; notifyVerify() }
            gaveWay || lostNetwork -> letGo(lib)
            else -> letGo(lib, rest = true)
        }
        AppLog.i("Download of clips on RedGifs only ended: ${p.saved} saved, ${p.failed} failed, $left left" + listOfNotNull("gives way".takeIf { gaveWay }, "storage full".takeIf { full }, "session refused".takeIf { signedOut }, "human check".takeIf { check != null }).joinToString("") { ", $it" })
        val message = when {
            full -> "Storage is full. Free up space."
            signedOut -> "RedGifs session expired. Sign in again."
            check != null -> "Paused: RedGifs wants a quick human check."
            p.failed > 0 -> "Saved ${p.saved} clips, ${p.failed} failed. Open the Failed filter to see why and retry."
            else -> ""
        }
        lib.updateDownload { if (message.isEmpty()) before else p.copy(running = false, currentId = null, etaSec = -1, message = message, problem = full || signedOut || check != null, left = if (check != null) left else 0) }
        return Result.success()
    }

    /**
     * Tries a clip up to three times when the network drops or the server hiccups (waiting a
     * little longer each time). Thanks to the `.part` file each retry continues where the last
     * one stopped. Sign-in problems, human checks and "not found" are not retried.
     */
    /** Bytes of the current clip on the phone and its full size (-1 = unknown, e.g. a stream), for the progress shown on its Save button. */
    private var fileHave = 0L
    private var fileTotal = -1L

    private suspend fun saveWithRetry(http: okhttp3.OkHttpClient, api: RedGifsApi?, folder: DocumentFile, clip: Clip, q: Quality, onBytes: suspend (Int) -> Unit) {
        var attempt = 0
        writing = "${clip.id}${q.suffix}.part"
        while (true) {
            try {
                save(http, api, folder, clip, q, onBytes)
                return
            } catch (e: java.io.IOException) {
                val permanent = e is AuthException || e is VerificationRequiredException || e is HlsSaver.Unsupported || e is GoneException || isStorageFull(e) ||
                    (e is HttpException && e.code in 400..499 && e.code != 408 && e.code != 429)
                if (permanent || attempt >= 2) {
                    // Nothing was downloaded at all: don't leave an empty partial file lying around.
                    lib.fileUri("${clip.id}${q.suffix}.part")?.takeIf(lib::exists)?.let { part ->
                        if ((DocumentFile.fromSingleUri(applicationContext, part)?.length() ?: 1L) == 0L) {
                            runCatching { DocumentsContract.deleteDocument(applicationContext.contentResolver, part) }
                            lib.setPartial(clip.id, false)
                        }
                    }
                    throw e
                }
                attempt++
                AppLog.w("Download of ${clip.id} interrupted (${e.message}); retry $attempt of 2")
                kotlinx.coroutines.delay(2500L * attempt)
            }
        }
    }

    /**
     * A RedGifs clip the site says is deleted is taken out of your RedGifs collections too (unless
     * switched off), so the collection stops listing something that can never be downloaded.
     */
    private suspend fun prune(clip: Clip) {
        if (OnlineSource.of(clip.id) != OnlineSource.RedGifs || !lib.prefs.pruneCollections || clip.colIds.isEmpty()) return
        for (col in clip.colIds) {
            runCatching { withRedGifs(applicationContext) { it.removeFromCollection(col, listOf(clip.id)) } }
                .onSuccess { AppLog.i("${clip.id}: deleted on RedGifs, taken out of collection $col") }
                .onFailure { AppLog.w("${clip.id}: could not be taken out of collection $col: ${it.message}") }
        }
    }

    /**
     * Downloads into `<id>-<q>.part`, resuming an earlier partial file with an HTTP Range request
     * when the server supports it, then renames it to `<id>-hd.mp4` / `<id>-sd.mp4`. Never
     * overwrites an existing file. Refreshes media URLs once on 403/404/410. A failed or stopped
     * download keeps its `.part` file so the next run continues from there. A stream (FikFap's
     * HLS) is fetched whole and repacked as MP4 first; it can't be resumed part-way.
     */
    private suspend fun save(http: okhttp3.OkHttpClient, api: RedGifsApi?, folder: DocumentFile, clip: Clip, q: Quality, onBytes: suspend (Int) -> Unit) {
        val target = q.fileName(clip.id)
        val partName = "${clip.id}${q.suffix}.part"
        val resolver = applicationContext.contentResolver
        // Already there (e.g. saved outside this run): keep it, never overwrite.
        if (lib.fileUri(target)?.let(lib::exists) == true) {
            lib.fileUri(partName)?.takeIf(lib::exists)?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
            lib.setPartial(clip.id, false)
            return
        }
        val existingUri = lib.fileUri(partName)?.takeIf(lib::exists)
        val partUri = existingUri ?: (folder.createFile("application/octet-stream", partName)?.uri ?: error("Could not create file in folder"))
        lib.setPartial(clip.id, true)
        var have = if (existingUri != null) DocumentFile.fromSingleUri(applicationContext, partUri)?.length() ?: 0L else 0L

        /** A fresh copy of the clip from its own site (new media addresses), where the site offers that. */
        val site = OnlineSource.of(clip.id)
        suspend fun fresh(): Clip? = try {
            when (site) {
                // The session may have run out during a long run; it is renewed out of sight when needed.
                OnlineSource.RedGifs -> if (api == null) null else withRedGifs(applicationContext) { it.clip(clip.id) }
                OnlineSource.FikFap -> FikFapApi(http).post(clip.id.removePrefix(OnlineSource.FikFap.prefix))
                else -> null
            }
        } catch (e: HttpException) {
            // The site itself says the clip is gone (not just its old file address).
            if (isGone(e.code)) throw GoneException(site.label) else throw e
        }?.also { lib.replaceClip(it) }
        /** A site that can't be asked again: a file that is "not found" there has been deleted. */
        suspend fun freshOrGone(e: HttpException): Clip {
            val c = fresh()
            if (c == null && isGone(e.code) && site != OnlineSource.RedGifs && site != OnlineSource.FikFap) throw GoneException(site.label)
            return c ?: throw e
        }

        // No address at all (a collection can still list a clip the site has deleted): ask the site, which says so if it is gone.
        val firstUrl = clip.url(q) ?: fresh()?.url(q) ?: error("No ${q.label} video URL")
        if (HlsSaver.isHls(firstUrl)) {
            val work = java.io.File(applicationContext.cacheDir, "hls")
            val name = clip.id + q.suffix
            val mp4 = try {
                HlsSaver.save(http, firstUrl, work, name, onTotal = { fileTotal = it }, onBytes = onBytes)
            } catch (e: HttpException) {
                if (e.code !in setOf(401, 403, 404, 410)) throw e
                AppLog.w("Stream address for ${clip.id} expired (HTTP ${e.code}); fetching a fresh one")
                fileHave = 0
                HlsSaver.save(http, fresh()?.url(q) ?: throw e, work, name, onTotal = { fileTotal = it }, onBytes = onBytes)
            }
            try {
                resolver.openOutputStream(partUri, "wt")!!.use { out -> mp4.inputStream().use { it.copyTo(out, 256 * 1024) } }
            } finally { mp4.delete() }
            have = 0
        }
        fun open(url: String) = RedGifsApi.download(http, url, have)
        val response = if (HlsSaver.isHls(firstUrl)) null else try {
            open(firstUrl)
        } catch (e: HttpException) {
            when {
                // "Range not satisfiable": only trust the partial file if it's exactly the real size.
                e.code == 416 && have > 0 && e.rangeTotal == have -> null
                e.code == 416 && have > 0 -> {
                    AppLog.w("Partial file for ${clip.id} doesn't match the real size (${have} vs ${e.rangeTotal}); starting over")
                    have = 0
                    open(firstUrl)
                }
                e.code in setOf(403, 404, 410) -> {
                    AppLog.w("Media URL for ${clip.id} expired (HTTP ${e.code}); fetching a fresh one")
                    open(freshOrGone(e).url(q) ?: throw e)
                }
                else -> throw e
            }
        }
        var expected = -1L // full size of the finished file, when the server tells us
        response?.use { r ->
            // Only append when the server really continues from our byte offset.
            val range = r.header("Content-Range")
            val rangeStart = range?.substringAfter("bytes ", "")?.substringBefore('-')?.toLongOrNull()
            val resumed = have > 0 && r.code == 206 && rangeStart == have
            expected = if (r.code == 206) range?.substringAfter('/', "")?.toLongOrNull() ?: -1
            else r.header("Content-Length")?.toLongOrNull() ?: -1
            if (have > 0 && r.code == 206 && !resumed) throw java.io.IOException("Server resumed at the wrong position; will retry from the start")
            // For the progress ring: where this file starts and how large it will be.
            fileHave = if (resumed) have else 0
            fileTotal = expected
            if (have > 0) AppLog.i(if (resumed) "Resuming ${clip.id} from ${Format.size(have)}" else "Server can't resume ${clip.id}; starting over")
            // An answer that says it is larger than any clip, or that never ends, is not written out to the end.
            var room = HlsSaver.MAX_BYTES - fileHave
            val tooLarge = expected > HlsSaver.MAX_BYTES
            if (!tooLarge) resolver.openOutputStream(partUri, if (resumed) "wa" else "wt")!!.use { out ->
                val input = r.body!!.byteStream()
                val buf = ByteArray(64 * 1024)
                while (room >= 0) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    onBytes(n)
                    room -= n
                }
            }
            if (tooLarge || room < 0) {
                runCatching { DocumentsContract.deleteDocument(resolver, partUri) }
                throw HlsSaver.Unsupported("The file is larger than ${HlsSaver.MAX_BYTES shr 30} GB")
            }
        }
        // A connection that drops early must not be saved as a finished clip.
        val written = DocumentFile.fromSingleUri(applicationContext, partUri)?.length() ?: -1
        if (expected > 0 && written >= 0 && written != expected) {
            if (written > expected) runCatching { DocumentsContract.deleteDocument(resolver, partUri) } // corrupt: start clean next time
            throw java.io.IOException("Download incomplete (${Format.size(written)} of ${Format.size(expected)}); it will continue next time")
        }
        // Rename through the documents provider (DocumentFile for a single URI can't rename).
        val targetExisted = lib.fileUri(target)?.let(lib::exists) == true
        val renamed = runCatching { DocumentsContract.renameDocument(resolver, partUri, target) }.getOrNull()
            ?: error("Could not rename the finished file")
        val finalName = DocumentFile.fromSingleUri(applicationContext, renamed)?.name
        if (finalName != null && !finalName.equals(target, ignoreCase = true)) {
            if (targetExisted) {
                // The target appeared meanwhile and the provider chose another name: keep the existing file.
                runCatching { DocumentsContract.deleteDocument(resolver, renamed) }
            } else {
                AppLog.w("Saved ${clip.id} as ${AppLog.name(finalName)} (the storage provider changed the name)")
            }
        }
        lib.setPartial(clip.id, false)

        // The finished file must really be a video; a corrupt one is removed so it gets fetched again.
        val saved = lib.fileUri(target)?.takeIf(lib::exists) ?: renamed
        if (!isPlayable(saved)) {
            runCatching { DocumentsContract.deleteDocument(resolver, saved) }
            throw java.io.IOException("The downloaded file isn't a playable video; removed it")
        }
        // Checksum + size for the file index (integrity, and spotting byte-identical duplicates).
        runCatching {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            var size = 0L
            resolver.openInputStream(saved)!!.use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n); size += n }
            }
            lib.recordFile(target, size, md.digest().joinToString("") { "%02x".format(it) })
        }.onFailure { AppLog.w("Could not checksum $target: ${it.message}") }
        // A thumbnail kept on the phone, so the library looks right with no connection.
        lib.makeThumb(clip.id, saved)
        // Size and length, for sites that don't say (FikFap, Reddit GIFs).
        if (clip.width == 0 || clip.duration == 0.0) lib.learnFromFile(clip.id, saved)
    }

    /** Next to nothing is free on the phone's own storage (where the app's files and a folder you chose both are). */
    private fun noRoom(): Boolean = runCatching { applicationContext.filesDir.usableSpace < NO_ROOM_BYTES }.getOrDefault(false)

    private fun online(): Boolean {
        val cm = applicationContext.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun isPlayable(uri: android.net.Uri): Boolean = playableVideo(applicationContext, uri)

    private fun notifyVerify() = runCatching {
        val i = Intent(applicationContext, VerifyActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(applicationContext, 3, i, PendingIntent.FLAG_IMMUTABLE)
        val n = Notices.builder(applicationContext, RedGrabApp.CH_DONE)
            .setContentTitle(Notices.CHECK_TITLE)
            .setContentText(Notices.CHECK)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        applicationContext.getSystemService(NotificationManager::class.java).notify(4, n)
    }

    private var lastPublish = 0L

    /** Publishes progress at most ~4 times a second (and the notification once a second) unless forced. */
    private suspend fun publish(p: DownloadProgress, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastPublish < 250) return
        lastPublish = now
        lib.updateDownload { p }
        if (!force && now - lastNotify < 1000) return
        lastNotify = now
        runCatching { setForeground(foreground(p)) }
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        applicationContext, 0,
        Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun foreground(p: DownloadProgress): ForegroundInfo {
        // Counts and speed only: never which clip or which site (see Notices).
        val detail = Notices.progress(p.done, p.queued, Format.speed(p.bytesPerSec).takeIf { p.bytesPerSec > 0 }, Format.eta(p.etaSec).takeIf { p.etaSec >= 0 })
        val n = Notices.builder(applicationContext, RedGrabApp.CH_PROGRESS)
            .setContentTitle(Notices.SAVING)
            .setContentText(detail)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(p.queued.coerceAtLeast(1), p.done, p.queued == 0)
            .build()
        return ForegroundInfo(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun notifyDone(msg: String) = runCatching {
        if (!lib.prefs.notifyDone) return@runCatching
        val n = Notices.builder(applicationContext, RedGrabApp.CH_DONE)
            .setContentTitle("RedGrab")
            .setContentText(msg)
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        applicationContext.getSystemService(NotificationManager::class.java).notify(NOTIF_DONE_ID, n)
    }
}

object Format {
    /** "961K", "1.2M": a large count in a few characters. */
    fun count(n: Long): String = when {
        n >= 10_000_000 -> "%dM".format(n / 1_000_000)
        n >= 1_000_000 -> "%.1fM".format(n / 1e6)
        n >= 10_000 -> "%dK".format(n / 1000)
        n >= 1000 -> "%.1fK".format(n / 1e3)
        else -> n.toString()
    }

    fun speed(bps: Long): String = when {
        bps >= 1_000_000 -> "%.1f MB/s".format(bps / 1_000_000.0)
        bps >= 1_000 -> "%.0f KB/s".format(bps / 1_000.0)
        else -> "$bps B/s"
    }

    fun size(b: Long): String = when {
        b >= 1_000_000_000 -> "%.2f GB".format(b / 1e9)
        b >= 1_000_000 -> "%.1f MB".format(b / 1e6)
        else -> "%.0f KB".format(b / 1e3)
    }

    /** [size] where room is short: from 10 GB on without what follows the point. */
    fun roughly(b: Long): String = if (b >= 10_000_000_000) "%,.0f GB".format(b / 1e9) else size(b)

    fun eta(sec: Long): String = when {
        sec >= 3600 -> "%dh %02dm".format(sec / 3600, (sec % 3600) / 60)
        sec >= 60 -> "%dm %02ds".format(sec / 60, sec % 60)
        else -> "${sec}s"
    }

    fun duration(sec: Double): String {
        val s = sec.toInt()
        return "%d:%02d".format(s / 60, s % 60)
    }

    fun ago(epochMs: Long, now: Long = System.currentTimeMillis()): String {
        if (epochMs <= 0) return "never"
        val d = (now - epochMs) / 1000
        return when {
            d < 45 -> "just now"
            d < 3600 -> "${d / 60} min ago"
            d < 86400 -> "${d / 3600} h ago"
            else -> "${d / 86400} d ago"
        }
    }
}
