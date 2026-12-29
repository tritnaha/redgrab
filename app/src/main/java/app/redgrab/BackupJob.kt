package app.redgrab

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * A backup or restore, run as background work with a notification: locking the phone or closing the app doesn't stop it.
 * One that Android stops, or that loses its connection, goes on by itself from where it was: files that are in place
 * already are not sent or fetched again. (Only a backup into one file has to be written from its beginning.)
 */
object BackupJob {
    enum class Kind { File, Cloud, Restore, /** What is in the cloud unencrypted is replaced ([encryptCloud]); makes way for everything else. */ Encrypt,
        /** Clips leave the phone once the cloud has them ([moveToCloud]). */ Move, /** They come back ([fetchFromCloud]). */ Fetch,
        /** The cloud's copies of deleted clips go to its trash ([trashInCloud]). */ Trash,
        /** A list that says which files are in the cloud only, where none is made by itself ([cloudListDue]). */ Note,
        /** The phone and the cloud are compared ([compareWithCloud]): nothing goes either way. */ Compare;

        /** Whether it is no backup or restore: what it was asked for is in the library's own list ([CloudTask]), if anywhere, and it leaves no record. */
        val moves get() = this == Move || this == Fetch || this == Trash || this == Note || this == Compare
        /** What it says it is. */
        val label get() = when (this) { Restore -> "Restore"; Move -> "Moving to the cloud"; Fetch -> "Downloading to the phone"; Trash -> "Deleting in the cloud"; Compare -> "Comparing with the cloud"; else -> "Backup" }
    }

    /** What was asked for, kept until it is done. [sent] and [sentBytes] count over every time it went on; [idle]: times in a row it got nowhere. */
    data class Job(
        val id: Long, val kind: Kind, val withFiles: Boolean, val uri: String = "", val name: String = "",
        /** The cloud folder; null for a restore from a file. */
        val folder: String? = null, val wifi: Boolean = false, val auto: Boolean = false,
        val parts: Set<Backup.Part> = emptySet(),
        /** A list fetched from the cloud for this restore: deleted with the job. */
        val temp: String? = null,
        val sent: Int = 0, val sentBytes: Long = 0, val idle: Int = 0,
        /** To the cloud: false = only the files that aren't there yet, without a list ([AutoUpload]). */
        val list: Boolean = true,
        /** A restore from the cloud: its files are encrypted there. */
        val sealed: Boolean = false,
        /** Held until you let it go on. */
        val paused: Boolean = false,
        /** Every file is sent, also one that is there ([SentAgain]). */
        val again: Boolean = false,
    ) {
        /** Only what goes on from where it was can be paused: anything with the cloud but the short ones. */
        val pausable get() = folder != null && kind != Kind.Trash && kind != Kind.Note && kind != Kind.Compare

        fun toJson(): String = JSONObject().put("id", id).put("kind", kind.name).put("withFiles", withFiles).put("uri", uri).put("name", name)
            .apply { if (folder != null) put("folder", folder); if (temp != null) put("temp", temp) }
            .put("wifi", wifi).put("auto", auto).put("parts", parts.joinToString(",") { it.key }).put("sent", sent).put("sentBytes", sentBytes).put("idle", idle).put("list", list).put("sealed", sealed).put("paused", paused).put("again", again).toString()

        companion object {
            fun fromJson(s: String?): Job? = runCatching {
                val j = JSONObject(s ?: return null)
                val parts = j.getString("parts").split(',')
                Job(j.getLong("id"), Kind.valueOf(j.getString("kind")), j.getBoolean("withFiles"), j.getString("uri"), j.getString("name"),
                    if (j.has("folder")) j.getString("folder") else null, j.getBoolean("wifi"), j.getBoolean("auto"),
                    Backup.Part.entries.filter { it.key in parts }.toSet(), if (j.has("temp")) j.getString("temp") else null,
                    j.getInt("sent"), j.getLong("sentBytes"), j.getInt("idle"), j.optBoolean("list", true), j.optBoolean("sealed"), j.optBoolean("paused"), j.optBoolean("again"))
            }.getOrNull()
        }
    }

    /** What one ended with, for the app to show once. [restart]: settings came back. */
    data class Done(val message: String, val restart: Boolean = false)

    /** "Files: 12 of 340" while one runs or waits; null when there is none. */
    val status = MutableStateFlow<String?>(null)
    val finished = MutableStateFlow<Done?>(null)

    private const val NAME = "backup"

    /** How the cloud is spoken to; the tests put a stand-in here. */
    internal var connect: (Prefs, String) -> ElgigantenCloud = { prefs, folder ->
        // A dispatcher of its own, so stopping a backup ends its transfers and nobody else's.
        ElgigantenCloud(prefs, RedGifsApi.clientFor("RedGrab/${BuildConfig.VERSION_NAME}").newBuilder().dispatcher(okhttp3.Dispatcher()).build(), folder)
    }

    /** The cloud as backups are kept there: encrypted once a password is set, unless what is there without is meant. */
    internal fun cloud(prefs: Prefs, folder: String = prefs.cloudFolder, encrypted: Boolean = true): ElgigantenCloud =
        connect(prefs, folder).let { c -> if (encrypted && prefs.crypt != null) c.with(prefs.crypt) else c }

    fun current(prefs: Prefs): Job? = Job.fromJson(prefs.backupJob)

    /** Starts [job]; false when one is running or waiting already. An automatic one makes way for one you started: it comes back by itself. */
    @Synchronized
    fun start(ctx: Context, job: Job): Boolean {
        val prefs = ctx.library.prefs
        current(prefs)?.let { if (it.kind == Kind.Encrypt) { if (job.kind == Kind.Encrypt || job.kind == Kind.Note) return false } else if (!it.auto || job.auto) return false }
        prefs.backupJob = job.toJson()
        enqueue(ctx, job, ExistingWorkPolicy.REPLACE)
        return true
    }

    /** Called when the app starts: carries on with one that didn't finish. */
    fun resume(ctx: Context) { current(ctx.library.prefs)?.let { if (it.paused) status.value = PAUSED else enqueue(ctx, it, ExistingWorkPolicy.KEEP) } }

    const val PAUSED = "Paused"

    /** Holds the one that runs or waits: what is there stays, and [unpause] goes on from it. One that runs by itself holds everything of its kind. */
    @Synchronized
    fun pause(ctx: Context) {
        val prefs = ctx.library.prefs
        val job = current(prefs)?.takeIf { it.pausable && !it.paused } ?: return
        prefs.backupJob = job.copy(paused = true).toJson()
        if (job.auto) prefs.uploadsPaused = true
        WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
        status.value = PAUSED
        AppLog.i("${job.kind.label}: paused by user")
    }

    /** Lets everything that was paused go on. */
    @Synchronized
    fun unpause(ctx: Context) {
        val prefs = ctx.library.prefs
        prefs.uploadsPaused = false
        current(prefs)?.takeIf { it.paused }?.copy(paused = false, idle = 0)?.let { prefs.backupJob = it.toJson(); enqueue(ctx, it, ExistingWorkPolicy.REPLACE) }
        AppLog.i("Uploads go on")
        AutoUpload.changed(ctx, 0)
    }

    internal fun enqueue(ctx: Context, job: Job, policy: ExistingWorkPolicy) {
        val online = job.kind == Kind.Cloud || job.folder != null
        val net = if (!online) NetworkType.NOT_REQUIRED else if (job.wifi) NetworkType.UNMETERED else NetworkType.CONNECTED
        status.value = if (online && !DownloadWorker.networkOk(ctx, job.wifi)) waiting(job) else "Starting"
        val req = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(net).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .apply { if (!job.auto) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, policy, req)
    }

    /** Ends an automatic backup that runs or waits, without a word: the settings it was started with changed. */
    @Synchronized
    fun dropAuto(ctx: Context) {
        val prefs = ctx.library.prefs
        if (current(prefs)?.auto != true) return
        prefs.backupJob = null
        WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
        status.value = null
    }

    internal fun waiting(job: Job) = if (job.wifi) "Waiting for Wi-Fi" else "Waiting for a connection"

    /** Stop, pressed in Settings. What was sent or put back stays; a file that was being written is removed. */
    @Synchronized
    fun stop(ctx: Context) {
        val prefs = ctx.library.prefs
        val job = current(prefs) ?: return
        prefs.backupJob = null
        WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
        status.value = null
        if (job.kind == Kind.Encrypt) prefs.cloudEncrypting = false
        else if (job.auto) AutoUpload.note(prefs) { it.gaveUp(System.currentTimeMillis()) }
        // Yours to stop: nothing of what was asked for is taken up again.
        if (job.kind.moves && !job.auto) ctx.library.giveUp(job.kind)
        if (job.list && job.kind != Kind.Encrypt && !job.kind.moves) keep(prefs, record(job).copy(sent = job.sent, bytes = job.sentBytes, error = "Stopped"))
        cleanUp(ctx, job, whole = false)
        AppLog.i("${job.kind.label}: stopped by user")
        finished.value = Done("Stopped")
        AutoUpload.changed(ctx)
    }

    internal fun record(job: Job) = BackupRecord(System.currentTimeMillis(), job.kind == Kind.Restore, job.folder != null, job.folder.orEmpty(), job.withFiles, job.auto)

    internal fun keep(prefs: Prefs, r: BackupRecord) {
        when {
            r.restore -> prefs.lastRestore = r.toJson()
            r.outcome == BackupRecord.Outcome.Failed -> prefs.lastBackupFailed = r.toJson()
            else -> { prefs.lastBackup = r.toJson(); prefs.lastBackupFailed = null }
        }
    }

    internal const val GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    /** Lets go of what the job held. A backup file that isn't [whole] is no backup: it is deleted. */
    internal fun cleanUp(ctx: Context, job: Job, whole: Boolean) {
        job.temp?.let { java.io.File(it).delete() }
        if (job.kind == Kind.Cloud || job.kind == Kind.Encrypt || job.uri.isEmpty()) return
        val uri = Uri.parse(job.uri)
        val prefs = ctx.library.prefs
        if (job.kind == Kind.File) {
            // Still noted when it couldn't be deleted: Settings then offers to clear it.
            if (!whole && !deleteDoc(ctx, uri)) return
            if (prefs.backupWriting == job.uri) prefs.backupWriting = null
        }
        runCatching { ctx.contentResolver.releasePersistableUriPermission(uri, GRANT) }
    }

    internal fun deleteDoc(ctx: Context, uri: Uri): Boolean =
        runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
            .onFailure { AppLog.w("A backup file couldn't be deleted: ${it.javaClass.simpleName}") }.getOrDefault(false)

    internal fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, 9,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

    internal fun notify(ctx: Context, text: String) = runCatching {
        if (!ctx.library.prefs.notifyDone || RedGrabApp.inFront) return@runCatching
        val n = Notices.builder(ctx, RedGrabApp.CH_DONE).setContentTitle("RedGrab").setContentText(text)
            .setContentIntent(openApp(ctx)).setAutoCancel(true).build()
        ctx.getSystemService(NotificationManager::class.java).notify(11, n)
    }

    /** Files a cloud restore goes by: each one's bytes, and the checksums the cloud names. */
    internal fun source(ctx: Context, cloud: ElgigantenCloud, check: () -> Unit): FileSource {
        val seals = ctx.library.seals(cloud)
        val sender = CloudSender(cloud, check, seals)
        var have = emptyMap<String, CloudFile>()
        val remake = { base: java.io.File, r: EditRecipe ->
            kotlinx.coroutines.runBlocking {
                val all = this
                // Ends the conversion when the work is to stop.
                val watch = launch(Dispatchers.Default) { while (true) { runCatching(check).onFailure { all.coroutineContext[kotlinx.coroutines.Job]?.cancel(); return@launch }; kotlinx.coroutines.delay(300) } }
                try { ClipExporter.remake(ctx, base, r) {} } finally { watch.cancel() }
            }
        }
        // Clips that are in the cloud only and still there: a restore leaves them there.
        val there = { rows: List<CloudOnlyRow> ->
            val lib = ctx.library
            if (lib.prefs.crypt == null) emptySet() else rows.map { it.name }.toSet() - lib.missingInCloud(cloud(lib.prefs, lib.prefs.cloudFolder), rows, check).map { it.path }.toSet()
        }
        return FileSource({ paths -> if (seals != null) have = sender.held(paths); sender.sums(paths) }, sender::rest,
            // Known from now on: an edit made from it needs no upload.
            { f -> have[f.place]?.let { c -> if (f.md5 != null && c.md5 != null && c.bytes == f.bytes) seals?.note(mapOf(f.md5 to Seals.At(c.bytes, f.place, c.md5))) } }, remake, there) { path, out ->
            cloud.download("${ElgigantenCloud.FILES}/$path", out) { check() }
        }
    }
}

class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    private val lib get() = applicationContext.library
    private val prefs get() = lib.prefs


    private fun info(job: BackupJob.Job, text: String): ForegroundInfo {
        // Counts only, as with every notification (see Notices).
        val n = Notices.builder(applicationContext, RedGrabApp.CH_PROGRESS)
            .setContentTitle(when (job.kind) { BackupJob.Kind.Restore -> Notices.RESTORING; BackupJob.Kind.Move, BackupJob.Kind.Fetch, BackupJob.Kind.Trash -> Notices.MOVING; BackupJob.Kind.Compare -> Notices.COMPARING; else -> Notices.BACKING_UP }).setContentText(text.replace("\n", " · "))
            .setContentIntent(BackupJob.openApp(applicationContext)).setOngoing(true).setOnlyAlertOnce(true).setSilent(true).build()
        return ForegroundInfo(10, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun notify(text: String) = BackupJob.notify(applicationContext, text)

    // One at a time: a run that was replaced finishes stopping before the next begins.
    override suspend fun doWork(): Result = one.withLock { BatteryUse.during(BatteryUse.Kind.Backup) { work() } }

    private suspend fun work(): Result {
        val job = BackupJob.current(prefs)?.takeIf { !it.paused } ?: return Result.success()
        // Never while clips are being moved: one would read where the other takes files away.
        if (StorageJob.status.value != null) { BackupJob.status.value = "Waiting for the move"; return Result.retry() }
        runCatching { setForeground(info(job, "")) }
        val me = kotlinx.coroutines.currentCoroutineContext()
        val check = { me.ensureActive(); BatteryUse.soFar() }
        var told = 0L
        val progress: (String) -> Unit = { p ->
            check()
            BackupJob.current(prefs)?.let { if (it.id == job.id && !it.paused) BackupJob.status.value = p }
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - told > 1500) { told = now; runCatching { setForegroundAsync(info(job, p)) } }
        }
        var sent = 0
        var some = false
        var bytes = 0L
        val cloud = job.folder?.let { BackupJob.cloud(prefs, it, encrypted = job.kind != BackupJob.Kind.Restore || job.sealed) }
        return try {
            val (record, message, restart) = withContext(Dispatchers.IO) {
                coroutineScope {
                    // A transfer waits on the network and doesn't notice being stopped: it is ended from here.
                    val watch = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { cloud?.cancelAll() } }
                    try {
                        run(job, cloud, check, progress) { b ->
                            // (0: the cloud had what is in it already.)
                            some = true; if (b > 0) sent++; bytes += b
                            // What a backup sends is noted at its end: until then the notes say too little.
                            if (job.kind == BackupJob.Kind.Cloud || job.kind == BackupJob.Kind.Move) prefs.cloudLate = true
                            BatteryUse.did(BatteryUse.Kind.Backup)
                            note(job) { it.copy(sent = job.sent + sent, sentBytes = job.sentBytes + bytes, idle = 0) }
                        }
                    } finally { watch.cancel() }
                }
            }
            // What it noted is looked up before it is said to have ended: until the next look by itself nothing new would be known to be there.
            if (cloud != null && job.kind != BackupJob.Kind.Restore) withContext(Dispatchers.IO) { runCatching { lib.lookAtCloud() } }
            end(job, record, message, restart)
        } catch (e: CancellationException) {
            // Stopped by Android (or by Stop, which has cleared the job): it goes on later.
            BackupJob.current(prefs)?.takeIf { it.id == job.id }?.let { BackupJob.status.value = if (it.paused) BackupJob.PAUSED else BackupJob.waiting(job) }
            throw e
        } catch (e: Exception) {
            val signIn = e is CloudAuthException && e.message.orEmpty().let { "again" in it || "first" in it }
            val later = e is CloudCut || (e is CloudAuthException && !signIn) || (cloud != null && e is java.net.UnknownHostException)
            val idle = if (some) 0 else (BackupJob.current(prefs)?.takeIf { it.id == job.id } ?: job).idle + 1
            if (later && idle <= MAX_IDLE) {
                AppLog.w("${ElgigantenCloud.NAME}: ${e.message}; goes on later")
                note(job) { it.copy(idle = idle) }
                BackupJob.status.value = "No connection. Goes on by itself."
                return Result.retry()
            }
            // Nothing goes up from now on: what was known of the cloud no longer holds for what is saved next.
            if (signIn) { cloud?.signOut(); lib.lookAtCloud() }
            AppLog.e("${job.kind.label} failed", e.takeUnless { it is CloudAuthException })
            if (job.auto) {
                // Tried again after a while, longer each time; said once.
                if (signIn || AutoUpload.state(prefs).fails == 0) notify(if (signIn) Notices.BACKUP_SIGN_IN else Notices.BACKUP_FAILED)
                AutoUpload.note(prefs) { it.gaveUp(System.currentTimeMillis()) }
            }
            val now = BackupJob.current(prefs)
            val what = job.kind.label
            if (job.kind.moves) {
                if (!job.auto) lib.giveUp(job.kind)
                return end(job, null, if (signIn) "Sign in to ${ElgigantenCloud.NAME} again." else "$what failed: ${e.message}", false, failed = true)
            }
            end(job, BackupJob.record(job).copy(sent = now?.sent ?: sent, bytes = now?.sentBytes ?: bytes, error = e.message ?: e.javaClass.simpleName),
                "$what failed: ${e.message}", false)
        }
    }

    /** Changes the stored job, as long as it is still [job]. */
    private fun note(job: BackupJob.Job, change: (BackupJob.Job) -> BackupJob.Job) = synchronized(BackupJob) {
        BackupJob.current(prefs)?.takeIf { it.id == job.id }?.let { prefs.backupJob = change(it).toJson() }
    }

    /** What is saved while [job] runs: it isn't counted, but [job] got somewhere with it. */
    private fun ahead(job: BackupJob.Job, cloud: ElgigantenCloud, check: () -> Unit, progress: (String) -> Unit) =
        NewFirst(lib, cloud, job.id, check, got = { BatteryUse.did(BatteryUse.Kind.Backup); note(job) { it.copy(idle = 0) } }, progress = progress)

    /** [record]: null for files that went up as you saved them; the whole backup that follows has one. */
    private fun end(job: BackupJob.Job, record: BackupRecord?, message: String, restart: Boolean, failed: Boolean = record?.outcome == BackupRecord.Outcome.Failed): Result = synchronized(BackupJob) {
        // Stop was pressed as it finished: that has been recorded already.
        if (BackupJob.current(prefs)?.id != job.id) return Result.success()
        if (record != null) BackupJob.keep(prefs, record)
        prefs.backupJob = null
        BackupJob.cleanUp(applicationContext, job, whole = !failed)
        BackupJob.status.value = null
        // An automatic one that went well says nothing.
        // (Nor does a comparison, in the app: it asks.)
        BackupJob.finished.value = BackupJob.Done(if (!failed && (job.kind == BackupJob.Kind.Compare || job.auto && job.kind != BackupJob.Kind.Encrypt)) "" else message, restart)
        AutoUpload.changed(applicationContext)
        if (!job.auto && !failed && job.kind != BackupJob.Kind.Trash) notify(if (job.kind.moves) message else if (job.kind == BackupJob.Kind.Restore) "Restored." else "Backed up.")
        Result.success()
    }

    private data class Outcome(val record: BackupRecord?, val message: String, val restart: Boolean)

    private fun run(job: BackupJob.Job, cloud: ElgigantenCloud?, check: () -> Unit, progress: (String) -> Unit, sent: (Long) -> Unit): Outcome {
        val resolver = applicationContext.contentResolver
        val base = BackupJob.record(job)
        // What is there under a password never gets unencrypted files beside it, or ones under another.
        if ((job.kind == BackupJob.Kind.Cloud || job.kind == BackupJob.Kind.Encrypt || job.kind.moves) && CloudSender(cloud!!, check).must { cloud.opens() } == false)
            throw IllegalStateException(if (cloud.crypt == null) "The cloud folder is encrypted. Type its password first." else "The cloud folder has another password.")
        return when (job.kind) {
            BackupJob.Kind.Move -> {
                // What is asked for while this runs has its turn after it.
                val first = ahead(job, cloud!!, check, progress)
                val want = if (job.auto) lib.dueToLeave(System.currentTimeMillis()).first else lib.tasks(CloudTask.MOVE).filterTo(HashSet()) { it in lib.state.value.saved }
                // Clips on RedGifs only that are there from before need no way up.
                val found = if (job.auto) lib.takeFromCloud(cloud, check, progress) else 0
                // It notes what it sends part by part, but not what a backup before it left unnoted.
                val late = prefs.cloudLate
                val m = if (found > 0 && want.isEmpty()) CloudMoved(0, 0) else lib.moveToCloud(cloud, want, check, sent, first = first, progress = progress)
                prefs.cloudLate = late
                if (job.auto) { if (m.clips == 0 && found == 0) AutoUpload.note(prefs) { it.gaveUp(System.currentTimeMillis()) } }
                // What couldn't go stays and isn't tried again; what is open goes once it is closed.
                else lib.dropTasks(CloudTask.MOVE, want.filter { it !in lib.inUse })
                Outcome(null, m.text, false)
            }
            BackupJob.Kind.Fetch -> {
                // One clip may come over any connection; those asked for since then wait for Wi-Fi if that is the setting.
                val want = lib.tasks(CloudTask.FETCH).let { if (!job.wifi && it.size > 1 && prefs.syncWifiOnly && !DownloadWorker.networkOk(applicationContext, true)) setOf(it.first()) else it }
                val f = lib.fetchFromCloud(cloud!!, want, stay = prefs.cloudOnlyMode, check, came = sent, progress = progress)
                lib.dropTasks(CloudTask.FETCH, want)
                Outcome(null, f.text, false)
            }
            BackupJob.Kind.Trash -> { lib.trashInCloud(cloud!!, lib.tasks(CloudTask.TRASH), check, progress = progress); Outcome(null, "Deleted in ${ElgigantenCloud.NAME} too.", false) }
            BackupJob.Kind.Compare -> {
                lib.keepCompared(lib.compareWithCloud(cloud!!, check, progress))
                // The cloud can be reached, and what is there is known.
                prefs.cloudLate = false
                AutoUpload.note(prefs) { it.copy(failing = emptySet(), retryAt = 0, holdUntil = 0, fails = 0) }
                Outcome(null, "Phone and cloud compared.", false)
            }
            BackupJob.Kind.Note -> {
                prefs.cloudListDue = false
                try { lib.backupToCloud(cloud!!, backupName(true), withFiles = true, check = check, known = true, progress = progress) } catch (e: Throwable) { prefs.cloudListDue = true; throw e }
                Outcome(null, "", false)
            }
            BackupJob.Kind.Encrypt -> {
                val e = lib.encryptCloud(cloud!!.with(null), cloud, check, sent, progress)
                val b = e.made
                prefs.cloudPlain = e.left; prefs.cloudEncrypting = false
                if (e.left == 0 && b.failed.isEmpty()) AutoUpload.note(prefs) { it.filesDone(System.currentTimeMillis(), emptySet()) }
                val r = base.copy(withFiles = b.files > 0, auto = false, clips = b.clips, files = b.files, done = b.done, sent = job.sent + b.sent, bytes = job.sentBytes + b.sentBytes, checked = b.checked, failed = b.failed)
                Outcome(r, if (e.left == 0) "Encrypted. Nothing is left unencrypted." else "Encrypted, but %,d left as they were.".format(e.left), false)
            }
            BackupJob.Kind.File -> {
                val uri = Uri.parse(job.uri)
                val b = (resolver.openOutputStream(uri, "wt") ?: error("The file can't be written")).use { lib.writeBackup(it, job.withFiles, check, progress) }
                // Read back from where it was written: every file against its checksum.
                val bad = (resolver.openInputStream(uri) ?: error("The file can't be read")).use { checkBackup(it, check, progress) }
                val failed = b.failed + bad.filter { x -> b.failed.none { it.path == x.path } }
                val r = base.copy(clips = b.clips, files = b.files, done = b.files - failed.size, sent = b.files - failed.size, bytes = b.bytes, checked = b.files - failed.size, failed = failed)
                Outcome(r, "Backup ${r.outcome.name.lowercase()} · ${r.result()}", false)
            }
            BackupJob.Kind.Cloud -> {
                // What is saved from here on doesn't wait for the end of it.
                val first = ahead(job, cloud!!, check, progress)
                fun failed(l: List<FileFailed>) = l.mapTo(HashSet()) { it.path } + first.failing
                if (!job.list) {
                    val left = lib.uploadNew(cloud, check, sent, first, progress = progress)
                    prefs.cloudLate = false
                    AutoUpload.note(prefs) { it.filesDone(System.currentTimeMillis(), failed(left)) }
                    return Outcome(null, "", false)
                }
                // As it is now: with anything saved since, the list isn't this one, and another follows.
                val mark = lib.listMark(job.withFiles)
                val b = lib.backupToCloud(cloud, job.name, job.withFiles, check, sent = sent, look = !job.auto || System.currentTimeMillis() - prefs.cloudOnlyChecked !in 0..86_400_000L, first = first, again = if (job.again) lib.sentAgain() else null, progress = progress)
                prefs.cloudListDue = false
                if (job.withFiles) prefs.cloudLate = false
                if (job.again) lib.sentAgain().drop()
                if (job.withFiles == prefs.autoBackupFiles && job.folder == prefs.cloudFolder) AutoUpload.note(prefs) { it.listDone(System.currentTimeMillis(), mark, failed(b.failed)) }
                // What went up before it was cut short counts too; what arrived damaged doesn't.
                val r = base.copy(clips = b.clips, files = b.files, done = b.done, sent = job.sent + b.sent, bytes = job.sentBytes + b.sentBytes, checked = b.checked, failed = b.failed)
                Outcome(r, "Backup ${r.outcome.name.lowercase()} · ${r.result()}", false)
            }
            BackupJob.Kind.Restore -> {
                val from = cloud?.let { BackupJob.source(applicationContext, it, check) }
                val open = {
                    (if (job.temp != null) java.io.File(job.temp).inputStream() else resolver.openInputStream(Uri.parse(job.uri))) ?: error("The file can't be read")
                }
                val d = lib.restoreBackup(open, job.parts, from, check, progress)
                val r = base.copy(clips = d.clips, files = d.expected, done = d.expected - d.failed.size, sent = d.files, checked = d.checked, failed = d.failed,
                    withFiles = job.withFiles && Backup.Part.Clips in job.parts)
                val message = listOfNotNull(
                    "Restored %,d clips".format(d.clips),
                    if (d.keptOnline > 0) "%,d to download".format(d.keptOnline) else null,
                    if (d.files > 0) "%,d files".format(d.files) else null,
                    if (d.failed.isNotEmpty()) "%,d failed".format(d.failed.size) else null,
                    if (d.collections > 0) "%,d collections".format(d.collections) else null,
                ).joinToString(" · ")
                Outcome(r, message, Backup.Part.Settings in job.parts)
            }
        }
    }

    private companion object {
        /** So many times in a row without getting anywhere, and it is given up (they are up to some minutes apart). */
        const val MAX_IDLE = 10
        val one = Mutex()
    }
}
