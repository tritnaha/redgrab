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

    /**
     * Notes that [there] of [items] are in the cloud, and the originals of [edits]; [listed]: with the settings of those. [all]: nothing else is known any more,
     * [but] of these files: noted while [items] were on their way, perhaps as a newer version, and that stands.
     */
    fun note(items: List<BackupItem>, there: Collection<String>, all: Boolean, edits: Collection<String> = emptyList(), listed: Boolean = false, but: Set<String> = emptySet()) {
        if (all) notes.keys.retainAll(but)
        val ok = there.toHashSet()
        val made = edits.toHashSet()
        for (i in items) if (i.path in but && note(i) == null) continue else if (i.path in ok) notes[i.path] = Note(i.size, i.modified, 'f') else if (i.path in made) notes[i.path] = Note(i.size, i.modified, if (listed) 'n' else 'e')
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
    /** The clips from RedGifs that were asked for last ([CloudFill]), and when. */
    val asked: Set<String> = emptySet(), val askedAt: Long = 0,
    /** The mark of the session RedGifs turned down while they were fetched: nothing is asked for with it again. */
    val refused: Int = 0,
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
        .put("waitingSince", waitingSince).put("told", told).put("failing", JSONArray(failing)).put("retryAt", retryAt).put("holdUntil", holdUntil).put("fails", fails)
        .put("asked", JSONArray(asked)).put("askedAt", askedAt).put("refused", refused).toString()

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
                (0 until f.length()).mapTo(HashSet()) { f.getString(it) }, j.getLong("retryAt"), j.getLong("holdUntil"), j.getInt("fails"),
                j.optJSONArray("asked")?.strings()?.toSet().orEmpty(), j.optLong("askedAt"), j.optInt("refused"))
        }.getOrDefault(AutoState())
    }
}

/** Notices what changed and hands what is to be sent to [BackupJob], which waits for the connection you allow and goes on by itself. */
object AutoUpload {
    private const val NOW = "auto-upload"
    private const val LATER = "auto-upload-later"
    private const val DAILY = "auto-backup"
    @Volatile internal var dirty = false
    /** Goes up with every change that is noticed: as long as it stands still nothing was saved, and there is nothing to look for. */
    internal val changes = java.util.concurrent.atomic.AtomicInteger()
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
        changes.incrementAndGet()
        look(ctx, delayMs)
    }

    /** As [changed], where nothing is new: only what is shown and what is due may be another. */
    internal fun look(ctx: Context, delayMs: Long = 5_000) {
        dirty = true
        enqueue(ctx, NOW, delayMs, ExistingWorkPolicy.KEEP)
    }

    /** Clips on RedGifs only may have their turn now, where they go to the cloud by themselves ([CloudFill]). */
    internal fun more(ctx: Context) { ctx.library.let { if (it.prefs.keep == Keep.Cloud && it.prefs.cloudAdd && it.state.value.keptOnline.isNotEmpty()) look(ctx) } }

    /** You had RedGifs accept a session: whatever it said of that one before no longer counts. (Not for a renewal nobody asked for, or one that is refused each time would go round.) */
    internal fun signedIn(ctx: Context) { note(ctx.library.prefs) { it.copy(refused = 0) }; more(ctx) }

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
        BatteryUse.during(BatteryUse.Kind.Backup) { withContext(Dispatchers.IO) {
            val ctx = applicationContext
            AutoUpload.dirty = false
            runCatching { look(ctx) }.onFailure { AppLog.w("Backing up as you save: ${it.message}"); AutoUpload.later(ctx, AutoState.pause(1)) }
            if (AutoUpload.dirty) AutoUpload.again(ctx)
            Result.success()
        } }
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

    /**
     * In the mode "In my cloud only": has the next of the clips that are on RedGifs only saved ([CloudFill]); once they are here they go up and leave
     * like any other. Returns in how many millis to look again, where nothing else may call for it.
     */
    private fun fill(ctx: Context, prefs: Prefs, now: Long): Long {
        // (What is there unencrypted has to be replaced first: until then nothing leaves.)
        if (prefs.keep != Keep.Cloud || !prefs.cloudAdd || prefs.cloudPlain > 0) return Long.MAX_VALUE
        val lib = ctx.library
        val wifi = CloudFill.wifiOnly(prefs)
        // (The end of what is being saved calls for the next look.)
        if (lib.state.value.keptOnline.isEmpty() || DownloadWorker.busy(lib, wifi)) return Long.MAX_VALUE
        // What the cloud has from before isn't fetched and sent again: it is looked for there first.
        if (lib.sentBefore().isNotEmpty()) { start(ctx, prefs, BackupJob.Kind.Move, wifi = prefs.autoBackupWifi, auto = true); return Long.MAX_VALUE }
        DownloadWorker.letGo(lib)
        val before = AutoUpload.state(prefs)
        val next = CloudFill.next(lib.state.value, before, now, ctx.filesDir.usableSpace, CloudFill.session(prefs, before))
        if (next.ids.isEmpty()) return next.wait ?: Long.MAX_VALUE
        if (lib.folder() == null) return CloudFill.AGAIN
        AutoUpload.note(prefs) { it.copy(asked = next.ids.toSet(), askedAt = now) }
        if (DownloadWorker.startOwn(ctx, next.ids, wifi)) AppLog.i("On RedGifs only: ${counted(next.ids.size, "clip")} on the way to the cloud" + if (wifi) " (Wi-Fi only)" else "")
        else AutoUpload.note(prefs) { it.copy(asked = before.asked, askedAt = before.askedAt) }
        return Long.MAX_VALUE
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
        // Whether what differs is to go up is being asked.
        (prefs.comparedAt + CloudCompared.WAITS - now).let { if (it in 1..CloudCompared.WAITS) return AutoUpload.later(ctx, it) }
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
        // One that runs sends what is new before its next file ([NewFirst]); when it ends, this is looked at again.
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
        // And what is on RedGifs only comes, unless the cloud can't be reached for now.
        val again = minOf(leaves, if (n.state.holdUntil - now in 1..AutoState.MAX_PAUSE) Long.MAX_VALUE else fill(ctx, prefs, now))
        when (n.step) {
            AutoState.Step.Files -> BackupJob.start(ctx, AutoUpload.due(prefs, list = false)!!)
            // While there is something unencrypted, the list waits: it would send everything, over any connection.
            AutoState.Step.List -> if (prefs.crypt == null || prefs.cloudPlain == 0) BackupJob.start(ctx, AutoUpload.due(prefs)!!)
            AutoState.Step.Wait -> AutoUpload.later(ctx, minOf(n.wait, again))
            AutoState.Step.Nothing -> if (again < Long.MAX_VALUE) AutoUpload.later(ctx, again)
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
internal fun Library.cloudHasPlain(): CloudHas? = if (prefs.crypt != null && prefs.cloudPlain > 0) cloudHas(null) else null

/** Works out which saved files aren't in the cloud yet and shows it by clip ([LibraryState.cloudWaiting]). Returns their paths. */
internal fun Library.lookAtCloud(): Set<String> {
    // Not known where backing up is off, and where the save folder can't be reached: it would look as if nothing waited.
    if (!AutoUpload.on(prefs) || !prefs.autoBackupFiles || folder() == null) { _state.update { it.copy(cloudWaiting = null, cloudSeen = null) }; return emptySet() }
    // (Taken before the files are listed: what is saved meanwhile is looked at the next time.)
    val seen = _state.value.let { s -> s.clips.filter { it.id in s.saved && !s.phoneOnly(it) }.mapTo(HashSet()) { it.id } }
    val has = cloudHas(); val old = cloudHasPlain()
    val items = forCloud(backupFiles())
    val notes = !prefs.uploadEdits
    val waiting = items.filterNot { has.safe(it, notes) || old?.safe(it, notes) == true }
    val asNotes = if (notes) items.filter { has.asNote(it) || old?.asNote(it) == true } else emptyList()
    _state.update { s ->
        val owners = if (waiting.isEmpty() && asNotes.isEmpty()) emptyMap() else ExportPlan.fileOwners(s)
        fun ids(l: List<BackupItem>) = l.mapNotNullTo(HashSet()) { owners[it.path]?.id }
        // (Switched off, or signed out, while the files were listed: nothing would put this right again.)
        if (!AutoUpload.on(prefs) || !prefs.autoBackupFiles) s.copy(cloudWaiting = null, cloudSeen = null)
        else s.copy(cloudWaiting = ids(waiting), cloudSeen = seen, cloudNotes = ids(asNotes))
    }
    return waiting.filterNot { has.has(it, notes) || old?.has(it, notes) == true }.mapTo(HashSet()) { it.path }
}

/** Notes what a backup found or put in the cloud. */
internal fun Library.noteInCloud(cloud: ElgigantenCloud, items: List<BackupItem>, there: Collection<String>, all: Boolean, edits: Collection<String> = emptyList(), listed: Boolean = false, but: Set<String> = emptySet()) =
    cloudHas(cloud.crypt, cloud.place()).note(items, there, all, edits, listed, but)

/** Sends the saved files that aren't known to be in the cloud, without a list; of them only what [pick] takes. [first]: sends what is saved meanwhile. */
internal fun Library.uploadNew(cloud: ElgigantenCloud, check: () -> Unit, sent: (Long) -> Unit, first: NewFirst? = null, sums: Md5Notes = md5Notes(),
                               pick: (List<BackupItem>) -> List<BackupItem> = { it }, progress: (String) -> Unit): List<FileFailed> {
    val has = cloudHas(cloud.crypt, cloud.place()); val old = cloudHasPlain(); val notes = !prefs.uploadEdits
    val items = pick(forCloud(backupFiles()).filterNot { has.has(it, notes) || old?.has(it, notes) == true })
    if (items.isEmpty()) return emptyList()
    val (r, unread, edits) = sendFiles(cloud, items, null, check, {}, sent, first, sums, progress = progress)
    noteInCloud(cloud, items, r.ok.map { it.path }, all = false, edits = edits.map { it.path }, but = first?.there.orEmpty())
    AppLog.i("Backing up as you save: %,d new, %,d sent (%s), %,d there already, %,d confirmed by checksum, %,d as settings, %,d failed".format(
        items.size, r.sent, Format.size(r.bytes), r.there, r.checked, edits.size, unread.size + r.failed.size))
    return unread + r.failed
}

/**
 * What is saved while a backup or a move to the cloud runs: it goes up before the next file of that, by the rules of backing
 * up as you save, and never cuts one off. It is no part of what runs, which counts and lists what was there when it began;
 * the list that names the new clips follows by itself. A new clip that fails is tried again later and holds nothing up.
 * [since]: when what runs was asked for. [now]: the time; the tests set it. [got]: a new one went up, so what runs got somewhere.
 */
internal class NewFirst(private val lib: Library, private val cloud: ElgigantenCloud, private val since: Long, private val check: () -> Unit,
                        private val now: () -> Long = System::currentTimeMillis, private val got: () -> Unit = {}, private val progress: (String) -> Unit) {
    /** The settings or the connection no longer allow it: what is left waits until they do. */
    private class NotNow : RuntimeException()

    private var seen = AutoUpload.changes.get()
    private var begun = emptyMap<String, BackupItem>()
    private lateinit var sums: Md5Notes
    /** The files that went up between the others, or are gone again: what runs doesn't have them, or as they were before. */
    val there = HashSet<String>()
    /** Files of what runs that are no longer as it knows them: sent in its name, one would arrive wrong, perhaps in the place of the newer version. */
    private val replaced = HashSet<String>()
    /** Those that failed the last time. They are tried again from [again] on, later each time. */
    var failing: Set<String> = emptySet()
        private set
    /** Looked again from then on though nothing changed (0 = no need to); before [hold], nothing at all is tried. */
    private var again = 0L
    private var hold = 0L
    private var fails = 0

    /**
     * What runs is about to take [items], reading them with [notes]. When it was cut short or had to wait, what was saved since is
     * among them: that goes up now, and is found there when its turn comes.
     */
    fun begin(items: List<BackupItem>, notes: Md5Notes) {
        sums = notes
        begun = items.associateBy { it.path }
        val s = lib.state.value
        val owners = ExportPlan.fileOwners(s)
        val late = items.filter { i -> owners[i.path]?.let { i.modified >= since || (s.savedAt[it.id] ?: 0) >= since } == true }.mapTo(HashSet()) { it.path }
        if (late.isEmpty() || !allowed()) return
        send { all -> onItsOwn(all.filter { it.path in late }) }
        // They are among the others still, so what runs finds them there and counts them, or tries again what failed.
        there.clear(); failing = emptySet(); again = 0; hold = 0; fails = 0
    }

    /**
     * Between two files. True when it was looked for new ones. Next to nothing as long as nothing changed. What is saved
     * meanwhile goes too, [TURNS] times at most: what runs gets on, however much is saved.
     */
    fun between(): Boolean {
        var turns = 0
        while (turns < TURNS && (AutoUpload.changes.get() != seen || (again > 0 && now() >= again)) && now() >= hold && allowed()) { turns++; if (!send(::fresh)) break }
        return turns > 0
    }

    /** Whether the file [path] of what runs was replaced meanwhile: that is a new one, and this one can't be sent any more. */
    fun passed(path: String) = path in replaced

    /** Whether it may go up now, as the settings are at this moment; what runs may have been allowed more. */
    private fun allowed(): Boolean = lib.prefs.let { p ->
        AutoUpload.on(p) && p.autoBackupFiles && !p.uploadsPaused && !p.cloudHeld && StorageJob.status.value == null &&
            p.cloudFolder == cloud.folder && p.crypt?.id == cloud.crypt?.id && (!p.autoBackupWifi || DownloadWorker.networkOk(lib.ctx, wifiOnly = true))
    }

    /** Of the files that aren't in the cloud, those of clips that weren't there when it began, or not as they are now. */
    private fun fresh(items: List<BackupItem>): List<BackupItem> {
        val owners = ExportPlan.fileOwners(lib.state.value)
        val new = items.filter { i -> i.path in owners && begun[i.path].let { it == null || it.size != i.size || it.modified != i.modified } }
        new.mapNotNullTo(replaced) { i -> i.path.takeIf { it in begun } }
        return onItsOwn(new)
    }

    /** Without the edited copies whose original may be on its way with the others: their settings will do once it is there. */
    private fun onItsOwn(new: List<BackupItem>): List<BackupItem> {
        val edits = lib.editNotes(new)
        return new.filter { i -> edits[i.path].let { r -> r == null || r.file == i.path || begun[r.file]?.size != r.bytes } }
    }

    /** True when there was something to send, and all of it is there. */
    private fun send(pick: (List<BackupItem>) -> List<BackupItem>): Boolean {
        seen = AutoUpload.changes.get()
        var mine = emptyList<BackupItem>(); var early = false
        try {
            val bad = lib.uploadNew(cloud, check, { got() }, sums = sums, pick = { all ->
                val new = pick(all)
                // What failed has a time of its own, whatever else changes meanwhile.
                early = now() < again && new.isNotEmpty() && new.all { it.path in failing }
                (if (early) emptyList() else new).also { mine = it }
            }) { p ->
                if (!p.startsWith(UPLOADING)) return@uploadNew check()
                if (!allowed()) throw NotNow()
                progress(p.replaceFirst(UPLOADING, "Uploading new clips"))
            }
            if (early) return false
            failing = bad.mapTo(HashSet()) { it.path }
            mine.mapNotNullTo(there) { i -> i.path.takeIf { it !in failing } }
            if (failing.isEmpty()) { again = 0; fails = 0 } else again = now() + AutoState.pause(++fails)
        } catch (e: Exception) {
            check()
            if (e is kotlinx.coroutines.CancellationException) throw e
            again = now()
            if (e !is NotNow) {
                // Without a connection what runs ends soon too, and goes on later.
                AppLog.w("Backing up as you save: ${e.message}")
                hold = again + if (e is CloudCut) 30_000L else AutoState.pause(++fails)
            }
        }
        // Shown as being there.
        if (mine.isNotEmpty()) AutoUpload.look(lib.ctx)
        return mine.isNotEmpty() && again == 0L
    }

    private companion object { const val TURNS = 5 }
}

/** Lets [first] have its turn between the files this sends. */
internal fun CloudSender.with(first: NewFirst?) = also { if (first != null) { between = first::between; passed = first::passed } }

/**
 * A mark of what a backup's list would say now: another one when a clip, a collection, a setting or a saved file is another.
 * What changes with every look at the app (history, counts, searches, what the dislikes learn) doesn't count; it goes along with the next list.
 */
internal fun Library.listMark(withFiles: Boolean): String {
    val d = backupData(withFiles)
    val values = d.values.filterKeys { k -> k != "history" && !k.startsWith("recent.") && !k.startsWith("creatorSeen.") }.toSortedMap()
    val list = Backup.toJson(d.copy(made = 0, build = 0, shown = emptyList(), events = emptyList(), syncs = emptyList(), values = values, dislikes = d.dislikes.unlearned()))
    val files = if (withFiles) forCloud(backupFiles()).map { "${it.path}\t${it.size}\t${it.modified}" }.sorted().joinToString("\n") else ""
    return ElgigantenCloud.md5((list + "\n" + files + "\n" + prefs.uploadEdits + prefs.crypt?.id.orEmpty()).byteInputStream())
}
