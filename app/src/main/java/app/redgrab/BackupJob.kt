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
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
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
    enum class Kind { File, Cloud, Restore }

    /** What was asked for, kept until it is done. [sent] and [sentBytes] count over every time it went on; [idle]: times in a row it got nowhere. */
    data class Job(
        val id: Long, val kind: Kind, val withFiles: Boolean, val uri: String = "", val name: String = "",
        /** The cloud folder; null for a restore from a file. */
        val folder: String? = null, val wifi: Boolean = false, val auto: Boolean = false,
        val parts: Set<Backup.Part> = emptySet(),
        /** A list fetched from the cloud for this restore: deleted with the job. */
        val temp: String? = null,
        val sent: Int = 0, val sentBytes: Long = 0, val idle: Int = 0,
    ) {
        fun toJson(): String = JSONObject().put("id", id).put("kind", kind.name).put("withFiles", withFiles).put("uri", uri).put("name", name)
            .apply { if (folder != null) put("folder", folder); if (temp != null) put("temp", temp) }
            .put("wifi", wifi).put("auto", auto).put("parts", parts.joinToString(",") { it.key }).put("sent", sent).put("sentBytes", sentBytes).put("idle", idle).toString()

        companion object {
            fun fromJson(s: String?): Job? = runCatching {
                val j = JSONObject(s ?: return null)
                val parts = j.getString("parts").split(',')
                Job(j.getLong("id"), Kind.valueOf(j.getString("kind")), j.getBoolean("withFiles"), j.getString("uri"), j.getString("name"),
                    if (j.has("folder")) j.getString("folder") else null, j.getBoolean("wifi"), j.getBoolean("auto"),
                    Backup.Part.entries.filter { it.key in parts }.toSet(), if (j.has("temp")) j.getString("temp") else null,
                    j.getInt("sent"), j.getLong("sentBytes"), j.getInt("idle"))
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

    fun current(prefs: Prefs): Job? = Job.fromJson(prefs.backupJob)

    /** Starts [job]; false when one is running or waiting already. */
    @Synchronized
    fun start(ctx: Context, job: Job): Boolean {
        val prefs = ctx.library.prefs
        if (current(prefs) != null) return false
        prefs.backupJob = job.toJson()
        enqueue(ctx, job, ExistingWorkPolicy.REPLACE)
        return true
    }

    /** Called when the app starts: carries on with one that didn't finish. */
    fun resume(ctx: Context) { current(ctx.library.prefs)?.let { enqueue(ctx, it, ExistingWorkPolicy.KEEP) } }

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

    internal fun waiting(job: Job) = if (job.wifi) "Waiting for Wi-Fi" else "Waiting for a connection"

    /** Stop, pressed in Settings. What was sent or put back stays; a file that was being written is removed. */
    @Synchronized
    fun stop(ctx: Context) {
        val prefs = ctx.library.prefs
        val job = current(prefs) ?: return
        prefs.backupJob = null
        WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
        status.value = null
        keep(prefs, record(job).copy(sent = job.sent, bytes = job.sentBytes, error = "Stopped"))
        cleanUp(ctx, job, whole = false)
        AppLog.i("${if (job.kind == Kind.Restore) "Restore" else "Backup"} stopped by user")
        finished.value = Done("Stopped")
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
        if (job.kind == Kind.Cloud || job.uri.isEmpty()) return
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

    /** Files a cloud restore goes by: each one's bytes, and the checksums the cloud names. */
    internal fun source(cloud: ElgigantenCloud, check: () -> Unit): FileSource {
        val sender = CloudSender(cloud, check)
        return FileSource({ sender.sums(it) }, sender::rest) { path, out ->
            cloud.download("${ElgigantenCloud.FILES}/$path", out) { check() }
        }
    }
}

class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    /** More than [BIG_BACKUP] to send and no Wi-Fi: an automatic backup waits for it. */
    private class WaitForWifi(val bytes: Long) : RuntimeException()

    private val lib get() = applicationContext.library
    private val prefs get() = lib.prefs

    private fun openApp() = PendingIntent.getActivity(applicationContext, 9,
        Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

    private fun info(job: BackupJob.Job, text: String): ForegroundInfo {
        // Counts only, as with every notification (see Notices).
        val n = Notices.builder(applicationContext, RedGrabApp.CH_PROGRESS)
            .setContentTitle(if (job.kind == BackupJob.Kind.Restore) Notices.RESTORING else Notices.BACKING_UP).setContentText(text)
            .setContentIntent(openApp()).setOngoing(true).setOnlyAlertOnce(true).setSilent(true).build()
        return ForegroundInfo(10, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun notify(text: String) = runCatching {
        if (!prefs.notifyDone || RedGrabApp.inFront) return@runCatching
        val n = Notices.builder(applicationContext, RedGrabApp.CH_DONE).setContentTitle("RedGrab").setContentText(text)
            .setContentIntent(openApp()).setAutoCancel(true).build()
        applicationContext.getSystemService(NotificationManager::class.java).notify(11, n)
    }

    // One at a time: a run that was replaced finishes stopping before the next begins.
    override suspend fun doWork(): Result = one.withLock { work() }

    private suspend fun work(): Result {
        val job = BackupJob.current(prefs) ?: return Result.success()
        // Never while clips are being moved: one would read where the other takes files away.
        if (StorageJob.status.value != null) { BackupJob.status.value = "Waiting for the move"; return Result.retry() }
        runCatching { setForeground(info(job, "")) }
        val me = kotlinx.coroutines.currentCoroutineContext()
        val check = { me.ensureActive() }
        var told = 0L
        val progress: (String) -> Unit = { p ->
            check()
            if (BackupJob.current(prefs)?.id == job.id) BackupJob.status.value = p
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - told > 1500) { told = now; runCatching { setForegroundAsync(info(job, p)) } }
        }
        var sent = 0
        var bytes = 0L
        val cloud = job.folder?.let { BackupJob.connect(prefs, it) }
        return try {
            val (record, message, restart) = withContext(Dispatchers.IO) {
                coroutineScope {
                    // A transfer waits on the network and doesn't notice being stopped: it is ended from here.
                    val watch = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { cloud?.cancelAll() } }
                    try {
                        run(job, cloud, check, progress) { b ->
                            sent++; bytes += b
                            note(job) { it.copy(sent = job.sent + sent, sentBytes = job.sentBytes + bytes, idle = 0) }
                        }
                    } finally { watch.cancel() }
                }
            }
            end(job, record, message, restart)
        } catch (e: CancellationException) {
            // Stopped by Android (or by Stop, which has cleared the job): it goes on later.
            if (BackupJob.current(prefs)?.id == job.id) BackupJob.status.value = BackupJob.waiting(job)
            throw e
        } catch (e: WaitForWifi) {
            AppLog.i("Backup: ${Format.size(e.bytes)} to send, waits for Wi-Fi")
            note(job) { it.copy(wifi = true) }
            BackupJob.current(prefs)?.let { BackupJob.enqueue(applicationContext, it, ExistingWorkPolicy.APPEND_OR_REPLACE) }
            Result.success()
        } catch (e: Exception) {
            val signIn = e is CloudAuthException && e.message.orEmpty().let { "again" in it || "first" in it }
            val later = e is CloudCut || (e is CloudAuthException && !signIn) || (cloud != null && e is java.net.UnknownHostException)
            val idle = if (sent > 0) 0 else job.idle + 1
            if (later && idle <= MAX_IDLE) {
                AppLog.w("${ElgigantenCloud.NAME}: ${e.message}; goes on later")
                note(job) { it.copy(idle = idle) }
                BackupJob.status.value = "No connection. Goes on by itself."
                return Result.retry()
            }
            if (signIn) cloud?.signOut()
            AppLog.e("${if (job.kind == BackupJob.Kind.Restore) "Restore" else "Backup"} failed", e.takeUnless { it is CloudAuthException })
            if (job.auto) notify(if (signIn) Notices.BACKUP_SIGN_IN else Notices.BACKUP_FAILED)
            val now = BackupJob.current(prefs)
            val what = if (job.kind == BackupJob.Kind.Restore) "Restore" else "Backup"
            end(job, BackupJob.record(job).copy(sent = now?.sent ?: sent, bytes = now?.sentBytes ?: bytes, error = e.message ?: e.javaClass.simpleName),
                "$what failed: ${e.message}", false)
        }
    }

    /** Changes the stored job, as long as it is still [job]. */
    private fun note(job: BackupJob.Job, change: (BackupJob.Job) -> BackupJob.Job) = synchronized(BackupJob) {
        BackupJob.current(prefs)?.takeIf { it.id == job.id }?.let { prefs.backupJob = change(it).toJson() }
    }

    private fun end(job: BackupJob.Job, record: BackupRecord, message: String, restart: Boolean): Result = synchronized(BackupJob) {
        // Stop was pressed as it finished: that has been recorded already.
        if (BackupJob.current(prefs)?.id != job.id) return Result.success()
        BackupJob.keep(prefs, record)
        prefs.backupJob = null
        BackupJob.cleanUp(applicationContext, job, whole = record.outcome != BackupRecord.Outcome.Failed)
        BackupJob.status.value = null
        BackupJob.finished.value = BackupJob.Done(message, restart)
        if (!job.auto && record.outcome != BackupRecord.Outcome.Failed) notify(if (job.kind == BackupJob.Kind.Restore) "Restored." else "Backed up.")
        Result.success()
    }

    private data class Outcome(val record: BackupRecord, val message: String, val restart: Boolean)

    private fun run(job: BackupJob.Job, cloud: ElgigantenCloud?, check: () -> Unit, progress: (String) -> Unit, sent: (Long) -> Unit): Outcome {
        val resolver = applicationContext.contentResolver
        val base = BackupJob.record(job)
        return when (job.kind) {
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
                val need: (Long) -> Unit = { n ->
                    if (job.auto && !job.wifi && n >= BIG_BACKUP && !DownloadWorker.networkOk(applicationContext, wifiOnly = true)) throw WaitForWifi(n)
                }
                val b = lib.backupToCloud(cloud!!, job.name, job.withFiles, check, need, sent, progress)
                // What went up before it was cut short counts too; what arrived damaged doesn't.
                val r = base.copy(clips = b.clips, files = b.files, done = b.done, sent = job.sent + b.sent, bytes = job.sentBytes + b.sentBytes, checked = b.checked, failed = b.failed)
                Outcome(r, "Backup ${r.outcome.name.lowercase()} · ${r.result()}", false)
            }
            BackupJob.Kind.Restore -> {
                val from = cloud?.let { BackupJob.source(it, check) }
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

/** Automatic backups to Elgiganten Cloud: hands over to [BackupJob], which goes on by itself however long it takes. */
class AutoBackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    companion object {
        private const val NAME = "auto-backup"

        /** Applies the current settings: schedules, reschedules or cancels. */
        fun schedule(ctx: Context) {
            val prefs = ctx.library.prefs
            val wm = WorkManager.getInstance(ctx)
            if (prefs.autoBackupDays <= 0) { wm.cancelUniqueWork(NAME); return }
            val req = PeriodicWorkRequestBuilder<AutoBackupWorker>(prefs.autoBackupDays.toLong(), TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (prefs.autoBackupWifi) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true).build()).build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        /** The backup that is due, as the settings have it; null when it can't be made. */
        internal fun due(prefs: Prefs): BackupJob.Job? = if (prefs.autoBackupDays <= 0 || prefs.cloudRefresh == null) null else
            BackupJob.Job(System.currentTimeMillis(), BackupJob.Kind.Cloud, prefs.autoBackupFiles, name = backupName(prefs.autoBackupFiles),
                folder = prefs.cloudFolder, wifi = prefs.autoBackupWifi, auto = true)
    }

    override suspend fun doWork(): Result {
        val job = due(applicationContext.library.prefs)
        if (job == null) AppLog.w("Automatic backup: not signed in to ${ElgigantenCloud.NAME}")
        else if (BackupJob.start(applicationContext, job)) AppLog.i("Automatic backup started")
        return Result.success()
    }
}
