package app.redgrab

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

// Backing up as you save: a clip goes up as soon as it is on the phone, the list (collections, settings) once changes have come to rest.

/**
 * The saved files that are known to be in the cloud as they are on the phone: noted only once the cloud's own listing has
 * been compared. [place] is the account and folder they are in ([CloudHas.place]); notes of another one count for nothing.
 */
class CloudHas(private val file: File, private val place: String) {
    /** [how]: 'f' = there as itself; an edited file whose original is there: 'e' = its settings go up with the next list, 'n' = they are there. */
    private class Note(val size: Long, val modified: Long, val how: Char)
    private val notes = HashMap<String, Note>()

    init {
        runCatching {
            val lines = if (file.exists()) file.readLines() else emptyList()
            if (lines.firstOrNull() == "#$place") for (l in lines.drop(1)) {
                val p = l.split('\t')
                if (p.size == 4) notes[p[0]] = Note(p[1].toLong(), p[2].toLong(), p[3].single())
            }
        }
    }

    private fun note(i: BackupItem) = notes[i.path]?.takeIf { it.size == i.size && it.modified == i.modified }

    /** Whether [i] is there as it is now: a file that was changed since is not. [notes]: an edited one needs no upload when its original is there. */
    fun has(i: BackupItem, notes: Boolean = false) = note(i).let { it != null && (it.how == 'f' || notes) }

    /** As [has], and an edited file's settings are there too. */
    fun safe(i: BackupItem, notes: Boolean = false) = note(i).let { it != null && (it.how == 'f' || (notes && it.how == 'n')) }

    /** Whether [i] is there only as its original and settings. */
    fun asNote(i: BackupItem) = note(i)?.how == 'n'

    /** Notes that [there] of [items] are in the cloud, and the originals of [edits]; [listed]: with the settings of those. [all]: nothing else is known any more. */
    fun note(items: List<BackupItem>, there: Collection<String>, all: Boolean, edits: Collection<String> = emptyList(), listed: Boolean = false) {
        if (all) notes.clear()
        val ok = there.toHashSet()
        val made = edits.toHashSet()
        for (i in items) if (i.path in ok) notes[i.path] = Note(i.size, i.modified, 'f') else if (i.path in made) notes[i.path] = Note(i.size, i.modified, if (listed) 'n' else 'e')
        val part = File(file.path + ".part")
        runCatching {
            part.bufferedWriter().use { w -> w.write("#$place\n"); notes.forEach { (k, n) -> w.write("$k\t${n.size}\t${n.modified}\t${n.how}\n") } }
            part.renameTo(file)
        }
    }

    companion object {
        /** An account and folder (and the password, where it is encrypted) as a mark that doesn't tell what they are; "" when the account isn't known yet. */
        fun place(user: String?, folder: String, crypt: CloudCrypt? = null): String =
            if (user.isNullOrEmpty()) "" else ElgigantenCloud.md5(("$user/$folder" + crypt?.let { "/${it.id}" }.orEmpty()).byteInputStream())
    }
}

/** Where backing up as you save has got to; kept from one look to the next. Times in epoch millis, 0 = none. */
data class AutoState(
    /** The list as it was last sent, and as it was at the last look, since when it is so and since when it differs from the sent one. */
    val sent: String = "", val seen: String = "", val seenAt: Long = 0, val since: Long = 0,
    /** When the whole was last compared with the cloud. */
    val checkedAt: Long = 0,
    /** Since when files have been waiting without a break, and whether you were told. */
    val waitingSince: Long = 0, val told: Boolean = false,
    /** Files that failed, tried again from [retryAt]. [holdUntil]: nothing at all is tried before. [fails]: times in a row. */
    val failing: Set<String> = emptySet(), val retryAt: Long = 0, val holdUntil: Long = 0, val fails: Int = 0,
) {
    enum class Step { Files, List, Wait, Nothing }

    /** What to do now, and for [Step.Wait] when to look again (in millis). */
    data class Next(val state: AutoState, val step: Step, val wait: Long = 0)

    /** Decides from what is not in the cloud yet ([waiting], by path) and what the list looks like now ([list]). */
    fun next(now: Long, waiting: Set<String>, list: String): Next {
        val s = copy(
            waitingSince = if (waiting.isEmpty()) 0 else if (waitingSince == 0L) now else waitingSince, told = told && waiting.isNotEmpty(),
            seen = list, seenAt = if (list != seen || seenAt > now) now else seenAt, since = if (list == sent) 0 else if (since == 0L || since > now) now else since,
        )
        // (A hold further off than any that is given comes from a clock that was wrong.)
        if (now < holdUntil && holdUntil - now <= MAX_PAUSE) return Next(s, Step.Wait, holdUntil - now)
        val later = now < retryAt && retryAt - now <= MAX_PAUSE
        if ((if (later) waiting - failing else waiting).isNotEmpty()) return Next(s, Step.Files)
        val retry = if (later && waiting.isNotEmpty()) retryAt - now else Long.MAX_VALUE
        if (list != sent) {
            val quiet = minOf(quiet - (now - s.seenAt), LONGEST - (now - s.since))
            return if (quiet <= 0) Next(s, Step.List) else Next(s, Step.Wait, minOf(quiet, retry))
        }
        if (now - checkedAt >= CHECK || checkedAt > now) return Next(s, Step.List)
        return if (retry == Long.MAX_VALUE) Next(s, Step.Nothing) else Next(s, Step.Wait, retry)
    }

    /** Whether you should be told that files have been waiting for long. */
    fun stuck(now: Long) = !told && waitingSince > 0 && now - waitingSince >= STUCK

    /** After files went up; [failed] are those that didn't. */
    fun filesDone(now: Long, failed: Set<String>) = if (failed.isEmpty()) copy(failing = emptySet(), retryAt = 0, holdUntil = 0, fails = 0) else
        copy(failing = failed, fails = fails + 1, retryAt = now + pause(fails + 1), holdUntil = 0)

    /** After a whole backup with the list [list]. */
    fun listDone(now: Long, list: String, failed: Set<String>) = filesDone(now, failed).copy(sent = list, since = 0, checkedAt = now)

    /** After one that didn't finish. */
    fun gaveUp(now: Long) = copy(fails = fails + 1, holdUntil = now + pause(fails + 1))

    fun toJson(): String = JSONObject().put("sent", sent).put("seen", seen).put("seenAt", seenAt).put("since", since).put("checkedAt", checkedAt)
        .put("waitingSince", waitingSince).put("told", told).put("failing", JSONArray(failing)).put("retryAt", retryAt).put("holdUntil", holdUntil).put("fails", fails).toString()

    companion object {
        /** The list goes up once nothing has changed for so long, or after so long of changes without a break. */
        const val QUIET = 3 * 60_000L
        /** [QUIET]; the emulator test shortens it. */
        @Volatile internal var quiet = QUIET
        const val LONGEST = 60 * 60_000L
        /** The whole is compared with the cloud at least this often. */
        const val CHECK = 7 * 24 * 3_600_000L
        const val STUCK = 2 * 24 * 3_600_000L
        const val MAX_PAUSE = 6 * 3_600_000L

        /** 15 minutes after a failure, then twice as long each time, six hours at most. */
        fun pause(fails: Int): Long = (15 * 60_000L shl (fails - 1).coerceIn(0, 10)).coerceAtMost(MAX_PAUSE)

        fun fromJson(s: String?): AutoState = runCatching {
            val j = JSONObject(s!!)
            val f = j.getJSONArray("failing")
            AutoState(j.getString("sent"), j.getString("seen"), j.getLong("seenAt"), j.getLong("since"), j.getLong("checkedAt"), j.getLong("waitingSince"), j.getBoolean("told"),
                (0 until f.length()).mapTo(HashSet()) { f.getString(it) }, j.getLong("retryAt"), j.getLong("holdUntil"), j.getInt("fails"))
        }.getOrDefault(AutoState())
    }
}

/** Notices what changed and hands what is to be sent to [BackupJob], which waits for the connection you allow and goes on by itself. */
object AutoUpload {
    private const val NOW = "auto-upload"
    private const val LATER = "auto-upload-later"
    private const val DAILY = "auto-backup"
    @Volatile internal var dirty = false
    internal val one = Mutex()
    /** What is there unencrypted is replaced over Wi-Fi only; the emulator test has none to wait for. */
    @Volatile internal var encryptWifi = true

    fun on(prefs: Prefs) = prefs.autoBackupDays > 0 && prefs.cloudRefresh != null

    /** What is in the cloud unencrypted is to be replaced. */
    internal fun encrypting(prefs: Prefs) = prefs.cloudEncrypting && prefs.crypt != null && prefs.cloudRefresh != null

    /** Watches the library for as long as the app's process lives; downloads run in it too. */
    fun install(ctx: Context) {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            ctx.library.state.distinctUntilChanged { a, b ->
                a.clips === b.clips && a.qualities === b.qualities && a.sizes === b.sizes && a.localCollections === b.localCollections &&
                    a.hidden === b.hidden && a.onlineOnly === b.onlineOnly && a.cloudFiles === b.cloudFiles && a.stays === b.stays && a.watched === b.watched
            }.drop(1).collect { changed(ctx) }
        }
    }

    /** Something may have changed: looked at in a few seconds. Called as often as you like. */
    fun changed(ctx: Context, delayMs: Long = 5_000) {
        val prefs = ctx.library.prefs
        if (!on(prefs) && !encrypting(prefs) && !(prefs.cloudRefresh != null && (prefs.cloudListDue || ctx.library.store.cloudTasks().isNotEmpty()))) return
        dirty = true
        enqueue(ctx, NOW, delayMs, ExistingWorkPolicy.KEEP)
    }

    internal fun enqueue(ctx: Context, name: String, delayMs: Long, policy: ExistingWorkPolicy) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(name, policy,
            OneTimeWorkRequestBuilder<AutoBackupWorker>().setInitialDelay(delayMs, TimeUnit.MILLISECONDS).build())
    }

    internal fun again(ctx: Context) = enqueue(ctx, NOW, 5_000, ExistingWorkPolicy.APPEND_OR_REPLACE)
    internal fun later(ctx: Context, ms: Long) = enqueue(ctx, LATER, ms, ExistingWorkPolicy.REPLACE)

    /** Applies the settings: a look now and one a day, in case a change went unnoticed; or none at all. */
    fun schedule(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (ctx.library.prefs.autoBackupDays <= 0) {
            listOf(NOW, LATER, DAILY).forEach { wm.cancelUniqueWork(it) }
            return
        }
        wm.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<AutoBackupWorker>(1, TimeUnit.DAYS).build())
    }

    internal fun state(prefs: Prefs) = AutoState.fromJson(prefs.autoState)

    @Synchronized
    internal fun note(prefs: Prefs, change: (AutoState) -> AutoState) { prefs.autoState = change(state(prefs)).toJson() }

    /** The whole backup that is due, as the settings have it; null when it can't be made. */
    internal fun due(prefs: Prefs, list: Boolean = true): BackupJob.Job? = if (!on(prefs)) null else
        BackupJob.Job(System.currentTimeMillis(), BackupJob.Kind.Cloud, prefs.autoBackupFiles, name = backupName(prefs.autoBackupFiles),
            folder = prefs.cloudFolder, wifi = prefs.autoBackupWifi, auto = true, list = list)
}

/** Looks at what is not in the cloud yet and starts what is due. Needs no connection itself: [BackupJob] waits for that. */
class AutoBackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = AutoUpload.one.withLock {
        withContext(Dispatchers.IO) {
            val ctx = applicationContext
            AutoUpload.dirty = false
            runCatching { look(ctx) }.onFailure { AppLog.w("Backing up as you save: ${it.message}"); AutoUpload.later(ctx, AutoState.pause(1)) }
            if (AutoUpload.dirty) AutoUpload.again(ctx)
            Result.success()
        }
    }

    /** Goes on replacing what is unencrypted, when nothing else runs; always over Wi-Fi. */
    private fun encrypt(ctx: Context, prefs: Prefs) {
        if (!AutoUpload.encrypting(prefs) || prefs.uploadsPaused || BackupJob.current(prefs) != null) return
        val wait = AutoUpload.state(prefs).holdUntil - System.currentTimeMillis()
        if (wait in 1..AutoState.MAX_PAUSE) return AutoUpload.later(ctx, wait)
        BackupJob.start(ctx, BackupJob.Job(System.currentTimeMillis(), BackupJob.Kind.Encrypt, true, folder = prefs.cloudFolder, wifi = AutoUpload.encryptWifi, auto = true))
    }

    private fun start(ctx: Context, prefs: Prefs, kind: BackupJob.Kind, wifi: Boolean, auto: Boolean) =
        BackupJob.start(ctx, BackupJob.Job(System.currentTimeMillis(), kind, false, folder = prefs.cloudFolder, wifi = wifi, auto = auto))

    /** Starts what was asked for by hand ([CloudTask]): what is wanted back first, then what is to leave, then what is to be deleted there. */
    private fun moves(ctx: Context, prefs: Prefs): Boolean {
        if (prefs.cloudRefresh == null || BackupJob.current(prefs)?.let { !it.auto } == true) return false
        val lib = ctx.library
        val back = lib.tasks(CloudTask.FETCH)
        if (back.isNotEmpty()) return start(ctx, prefs, BackupJob.Kind.Fetch, wifi = back.size > 1 && prefs.syncWifiOnly, auto = false)
        val s = lib.state.value
        // Not while what is there is still being encrypted: it is on its way up as it is.
        val go = if (prefs.crypt == null || AutoUpload.encrypting(prefs)) emptyList() else lib.tasks(CloudTask.MOVE).filter { it in s.saved }
        if (go.any { it !in lib.inUse }) return start(ctx, prefs, BackupJob.Kind.Move, wifi = prefs.autoBackupWifi, auto = false)
        if (go.isNotEmpty()) AutoUpload.later(ctx, 60_000)
        if (lib.tasks(CloudTask.TRASH).isNotEmpty()) return start(ctx, prefs, BackupJob.Kind.Trash, wifi = false, auto = false)
        return false
    }

    /** With nothing backed up by itself: a list that names what is only in the cloud now, so that another phone finds it. */
    private fun note(ctx: Context, prefs: Prefs) {
        if (!prefs.cloudListDue || prefs.uploadsPaused || prefs.cloudRefresh == null || prefs.crypt == null || BackupJob.current(prefs) != null) return
        if (ctx.library.state.value.cloudFiles.isEmpty()) { prefs.cloudListDue = false; return }
        val wait = AutoUpload.state(prefs).holdUntil - System.currentTimeMillis()
        if (wait in 1..AutoState.MAX_PAUSE) return AutoUpload.later(ctx, wait)
        start(ctx, prefs, BackupJob.Kind.Note, wifi = false, auto = true)
    }

    private fun look(ctx: Context) {
        val lib = ctx.library
        val prefs = lib.prefs
        val now = System.currentTimeMillis()
        val files = lib.lookAtCloud()
        // Never while clips are being moved.
        if (StorageJob.status.value != null) return AutoUpload.later(ctx, 10 * 60_000L)
        lib.settleCloud()
        // What you asked for comes first, whatever the settings.
        if (moves(ctx, prefs)) return
        if (!AutoUpload.on(prefs)) { encrypt(ctx, prefs); return note(ctx, prefs) }
        // Nothing goes up from a library that looks emptied until you have said so (or it is filled again).
        val held = CloudLayout.looksEmptied(prefs.cloudClips, lib.listed())
        if (held && !prefs.cloudHeld) BackupJob.notify(ctx, Notices.BACKUP_HELD)
        prefs.cloudHeld = held
        lib.showHeld(held)
        if (held) return
        val list = lib.listMark(prefs.autoBackupFiles)
        var next: AutoState.Next? = null
        AutoUpload.note(prefs) { s -> s.next(now, files, list).also { next = it }.state }
        val n = next!!
        if (n.state.stuck(now) && !prefs.uploadsPaused) { BackupJob.notify(ctx, Notices.BACKUP_WAITING); AutoUpload.note(prefs) { it.copy(told = true) } }
        // One that runs or waits takes along what is new by then; when it ends, this is looked at again.
        BackupJob.current(prefs)?.let { if (it.kind != BackupJob.Kind.Encrypt) return }
        if (prefs.uploadsPaused) return
        // In the cloud only: what is there, and named by a list there, leaves the phone.
        var leaves = Long.MAX_VALUE
        if (prefs.cloudOnlyMode && prefs.autoBackupFiles && prefs.crypt != null && prefs.cloudPlain == 0 && list == n.state.sent && now >= n.state.holdUntil &&
            (n.step == AutoState.Step.Nothing || n.step == AutoState.Step.Wait)) {
            val (due, later) = lib.dueToLeave(now)
            if (due.isNotEmpty()) { start(ctx, prefs, BackupJob.Kind.Move, wifi = prefs.autoBackupWifi, auto = true); return }
            if (later != null) leaves = later
        }
        when (n.step) {
            AutoState.Step.Files -> BackupJob.start(ctx, AutoUpload.due(prefs, list = false)!!)
            // While there is something unencrypted, the list waits: it would send everything, over any connection.
            AutoState.Step.List -> if (prefs.crypt == null || prefs.cloudPlain == 0) BackupJob.start(ctx, AutoUpload.due(prefs)!!)
            AutoState.Step.Wait -> AutoUpload.later(ctx, minOf(n.wait, leaves))
            AutoState.Step.Nothing -> if (leaves < Long.MAX_VALUE) AutoUpload.later(ctx, leaves)
        }
        encrypt(ctx, prefs)
    }
}

/** How many clips a list would name now. */
internal fun Library.listed(): Int = synchronized(lock) { raw.size + extras.size + imports.size }

internal fun Library.showHeld(held: Boolean) = _state.update { it.copy(cloudHeld = held) }

internal fun Library.cloudHas(crypt: CloudCrypt? = prefs.crypt, place: String = CloudHas.place(prefs.cloudUser, prefs.cloudFolder, crypt)) =
    CloudHas(File(ctx.filesDir, if (crypt == null) "cloud-has.tsv" else "cloud-has-sealed.tsv"), place)

/** What is there unencrypted and not replaced yet: in the cloud all the same. */
private fun Library.cloudHasPlain(): CloudHas? = if (prefs.crypt != null && prefs.cloudPlain > 0) cloudHas(null) else null

/** Works out which saved files aren't in the cloud yet and shows it by clip ([LibraryState.cloudWaiting]). Returns their paths. */
internal fun Library.lookAtCloud(): Set<String> {
    if (!AutoUpload.on(prefs) || !prefs.autoBackupFiles) { _state.update { it.copy(cloudWaiting = null) }; return emptySet() }
    val has = cloudHas(); val old = cloudHasPlain()
    val items = forCloud(backupFiles())
    val notes = !prefs.uploadEdits
    val waiting = items.filterNot { has.safe(it, notes) || old?.safe(it, notes) == true }
    val asNotes = if (notes) items.filter { has.asNote(it) || old?.asNote(it) == true } else emptyList()
    _state.update { s ->
        val owners = if (waiting.isEmpty() && asNotes.isEmpty()) emptyMap() else ExportPlan.fileOwners(s)
        fun ids(l: List<BackupItem>) = l.mapNotNullTo(HashSet()) { owners[it.path]?.id }
        s.copy(cloudWaiting = ids(waiting), cloudNotes = ids(asNotes))
    }
    return waiting.filterNot { has.has(it, notes) || old?.has(it, notes) == true }.mapTo(HashSet()) { it.path }
}

/** Notes what a backup found or put in the cloud. */
internal fun Library.noteInCloud(cloud: ElgigantenCloud, items: List<BackupItem>, there: Collection<String>, all: Boolean, edits: Collection<String> = emptyList(), listed: Boolean = false) =
    cloudHas(cloud.crypt, cloud.place()).note(items, there, all, edits, listed)

/** Sends the saved files that aren't known to be in the cloud, without a list. */
internal fun Library.uploadNew(cloud: ElgigantenCloud, check: () -> Unit, sent: (Long) -> Unit, progress: (String) -> Unit): List<FileFailed> {
    val has = cloudHas(cloud.crypt, cloud.place()); val old = cloudHasPlain(); val notes = !prefs.uploadEdits
    val items = forCloud(backupFiles()).filterNot { has.has(it, notes) || old?.has(it, notes) == true }
    val (r, unread, edits) = sendFiles(cloud, items, null, check, {}, sent, progress)
    noteInCloud(cloud, items, r.ok.map { it.path }, all = false, edits = edits.map { it.path })
    AppLog.i("Backing up as you save: %,d new, %,d sent (%s), %,d there already, %,d confirmed by checksum, %,d as settings, %,d failed".format(
        items.size, r.sent, Format.size(r.bytes), r.there, r.checked, edits.size, unread.size + r.failed.size))
    return unread + r.failed
}

/**
 * A mark of what a backup's list would say now: another one when a clip, a collection, a setting or a saved file is another.
 * What changes with every look at the app (history, counts, searches) doesn't count; it goes along with the next list.
 */
internal fun Library.listMark(withFiles: Boolean): String {
    val d = backupData(withFiles)
    val values = d.values.filterKeys { k -> k != "history" && !k.startsWith("recent.") && !k.startsWith("creatorSeen.") }.toSortedMap()
    val list = Backup.toJson(d.copy(made = 0, build = 0, shown = emptyList(), events = emptyList(), syncs = emptyList(), values = values))
    val files = if (withFiles) forCloud(backupFiles()).map { "${it.path}\t${it.size}\t${it.modified}" }.sorted().joinToString("\n") else ""
    return ElgigantenCloud.md5((list + "\n" + files + "\n" + prefs.uploadEdits + prefs.crypt?.id.orEmpty()).byteInputStream())
}
