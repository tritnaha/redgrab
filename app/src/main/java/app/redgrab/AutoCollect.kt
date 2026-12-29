package app.redgrab

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * One RedGifs collection of yours that every RedGifs clip you save goes into ([Prefs.autoCollect]), and with "Add the ones I have" those from before.
 * RedGifs takes one clip at a time, so it is done in the background, slowly: what is still to be added is in the library's own list of things to do
 * ([CloudTaskRow]). This changes your RedGifs account.
 */
object AutoCollect {
    /** What such a row stands for ([CloudTaskRow.what]): a clip saved since, which goes first; one from before; and one of either that RedGifs refused, to be asked once more. */
    const val NEW = 4
    const val NEW_AGAIN = 5
    const val OLD = 6
    const val AGAIN = 7
    /** Those saved since, refused or not. ("Stop" isn't about them.) */
    internal fun fresh(r: CloudTaskRow) = r.what < OLD

    private const val NOW = "collect"
    private const val LATER = "collect-later"
    /** Time to put a clip that was just saved into another collection: that one counts then. */
    internal var settle = 60_000L
    /** Between two clips; how long a run lasts, and the rest after it. */
    internal var gap = 1_500L
    internal var slice = 7 * 60_000L
    internal var rest = 4 * 60_000L
    /** Clips at a time: after each lot it is noted what is in the collection, and a sync that waits goes first. */
    private const val LOT = 20
    /** So many refused one after another say that it isn't the clips: then it waits, each time longer. */
    internal const val ROW = 5
    internal const val HOUR = 60 * 60_000L
    /** A refused one is asked once more after this. */
    internal var again = HOUR

    internal val running = Mutex()
    @Volatile private var armed = 0L

    /** How many are still to be added ([left] of [total] from before, [fresh] saved since), how many RedGifs didn't take, and whether the collection is gone. */
    data class Progress(val left: Int = 0, val total: Int = 0, val refused: Int = 0, val gone: Boolean = false, val until: Long = 0, val fresh: Int = 0)
    val progress = MutableStateFlow(Progress())

    /** Whose account the collection is on: a mark, not a name. */
    internal fun account(prefs: Prefs): String? = prefs.token?.let(Session::accountOf)?.let { ElgigantenCloud.md5("collect\n$it".byteInputStream()) }

    /** On, for the account that is signed in. (Without "Include my collections" the app doesn't know what is in it.) */
    fun on(prefs: Prefs): Boolean = prefs.autoCollect != null && prefs.includeCollections && prefs.signedIn && (prefs.autoCollectOf == null || prefs.autoCollectOf == account(prefs))

    /** Whether [c] can go into [col] and isn't there. */
    fun wants(s: LibraryState, c: Clip, col: String): Boolean = canKeepOnline(c) && s.has(c.id) && c.id !in s.dead && s.online[c.id] != false && col !in c.colIds

    /** What RedGifs' answer to one clip means. */
    internal enum class Answer { In, Refused, /** The sign-in isn't taken, or it may be the clip: to be looked into. */ Doubt, Missing, Check, Limit, Later }
    internal fun answer(e: Throwable?): Answer = when (e) {
        null -> Answer.In
        is VerificationRequiredException -> Answer.Check
        is AuthException -> Answer.Doubt
        is HttpException -> when {
            e.code == 409 || (e.code in 400..499 && e.message.orEmpty().contains("already", ignoreCase = true)) -> Answer.In
            e.code == 404 || e.code == 410 -> Answer.Missing
            e.code == 429 -> Answer.Limit
            e.code in 400..499 -> Answer.Refused
            else -> Answer.Later
        }
        else -> Answer.Later
    }

    private fun enqueue(ctx: Context, name: String, ms: Long, how: ExistingWorkPolicy) {
        val req = OneTimeWorkRequestBuilder<CollectWorker>().setInitialDelay(ms, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(name, how, req)
    }

    /** Something may be waiting, or able to go on: the app is opened, or RedGifs took a sign-in. */
    fun wake(ctx: Context) { if (on(ctx.library.prefs) && ctx.library.store.collectCount() > 0) enqueue(ctx, NOW, 0, ExistingWorkPolicy.KEEP) }

    internal fun later(ctx: Context, ms: Long) { armed = System.currentTimeMillis() + ms; enqueue(ctx, LATER, ms, ExistingWorkPolicy.REPLACE) }

    /** A clip was saved: its turn comes in a moment. (Once for many that come together. A run that is under way isn't cut off by it, and one that is hours away isn't waited for.) */
    internal fun soon(ctx: Context) {
        val now = System.currentTimeMillis()
        if (armed - now in 1..settle) return
        runCatching { armed = now + settle; enqueue(ctx, LATER, settle, if (running.isLocked) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE) }
    }

    internal fun stop(ctx: Context) { armed = 0; WorkManager.getInstance(ctx).let { it.cancelUniqueWork(NOW); it.cancelUniqueWork(LATER) } }

    /** Goes on until its time is up or nothing is left. Returns when to go on, in ms; null = when something calls for it. */
    internal suspend fun run(lib: Library, over: () -> Boolean = { false }): Long? = running.withLock {
        val prefs = lib.prefs; val end = System.currentTimeMillis() + slice; var renewed = false; val row = Refusals()
        try {
            while (true) {
                val col = lib.autoCollection() ?: return null
                val now = System.currentTimeMillis(); val st = CollectState.of(prefs)
                if (st.gone || prefs.pendingVerification != null) return null
                if (st.until > now) return st.until - now
                val rows = lib.store.collectTasks(); val leaving = prefs.pendingDelete.toSet()
                // When a row's turn comes: one that is being put into another collection right now, or deleted (it can be brought back, and says so then), waits for that.
                fun at(r: CloudTaskRow) = when { r.key in lib.puttingIn -> now + 15_000; r.key in leaving -> now + HOUR; r.what == NEW -> r.at + settle; r.what == NEW_AGAIN -> r.at + again; r.what == OLD -> st.untilOld; else -> maxOf(r.at + again, st.untilOld) }
                val ready = rows.filter { at(it) <= now }
                if (ready.isEmpty()) return rows.minOfOrNull { at(it) - now }?.coerceAtLeast(1_000)
                if (now >= end) return rest
                if (over()) return null
                if (Session.state(prefs) == Session.State.Expired) { if (renewed || !SessionRenewer.renew(lib.ctx)) return null; renewed = true }
                val api = RedGifsApi(prefs.token ?: return null, prefs.userAgent ?: return null, redGifsClientForTests)
                val part = ready.take(LOT)
                row.took = false
                val answer = lib.refreshLock.withLock { lib.collectSome(api, col, part, row) { over() || lib.syncWaits.get() > 0 } }
                // (Said of a collection that isn't the chosen one any more.)
                if (lib.autoCollection()?.id != col.id) continue
                // It took one: what it waits now is the first time again.
                if (row.took) CollectState.note(prefs) { it.copy(waits = 0, until = 0, untilOld = 0) }
                val waits = CollectState.of(prefs).waits
                when (answer) {
                    Answer.In -> {}
                    // (The older ones' refusals don't hold up what is saved now.)
                    Answer.Refused -> { val ms = (HOUR shl waits.coerceAtMost(5)).coerceAtMost(24 * HOUR); val new = row.new; row.clear()
                        CollectState.note(prefs) { if (new) it.copy(until = now + ms, waits = waits + 1) else it.copy(untilOld = now + ms, waits = waits + 1) } }
                    Answer.Missing -> { CollectState.note(prefs) { it.copy(gone = true) }; lib.forgetCollection(col.id); AppLog.w("The RedGifs collection that saved clips go into is gone") }
                    Answer.Check -> return null
                    // (Turned down although it isn't said to have run out: renewed once. If that doesn't help, it waits for a sign-in.)
                    Answer.Doubt -> { if (renewed || !SessionRenewer.renew(lib.ctx)) return null; renewed = true }
                    Answer.Limit, Answer.Later -> CollectState.note(prefs) { it.copy(until = now + (15 * 60_000L shl waits.coerceAtMost(5)).coerceAtMost(6 * HOUR), waits = waits + 1) }
                }
            }
            @Suppress("UNREACHABLE_CODE") null
        } finally { lib.readCollect() }
    }
}

/** How many RedGifs refused one after another, in one run; [new]: one saved since was among them; [took]: it took one in this lot. */
internal class Refusals { var count = 0; var new = false; var took = false; fun clear() { count = 0; new = false } }

/**
 * What is noted of the adding ([Prefs.collectState]). [total] and [refused] are about "Add the ones I have"; [until]: nothing before then, [untilOld]: those from before not;
 * [waits]: how often it had to wait in a row.
 */
internal data class CollectState(val total: Int = 0, val refused: Int = 0, val gone: Boolean = false, val until: Long = 0, val waits: Int = 0, val untilOld: Long = 0) {
    companion object {
        fun of(prefs: Prefs): CollectState = runCatching { JSONObject(prefs.collectState!!).let { CollectState(it.getInt("total"), it.getInt("refused"), it.getBoolean("gone"), it.getLong("until"), it.getInt("waits"), it.optLong("untilOld")) } }.getOrDefault(CollectState())
        @Synchronized fun note(prefs: Prefs, f: (CollectState) -> CollectState) {
            val s = f(of(prefs))
            prefs.collectState = JSONObject().put("total", s.total).put("refused", s.refused).put("gone", s.gone).put("until", s.until).put("waits", s.waits).put("untilOld", s.untilOld).toString()
        }
    }
}

/** The collection saved clips go into, as the library has it; null when that is off. */
internal fun Library.autoCollection(): RgCollection? {
    if (!AutoCollect.on(prefs)) return null
    val id = prefs.autoCollect ?: return null
    return _state.value.collections.firstOrNull { it.id == id } ?: RgCollection(id, prefs.autoCollectName ?: "Collection")
}

/** Shows how far it is. */
internal fun Library.readCollect() {
    // "Add the ones I have" is through when none of those is left. (A refused one that was saved since isn't among them.)
    val old = store.collectCount(AutoCollect.OLD); if (old == 0 && CollectState.of(prefs).total > 0) CollectState.note(prefs) { it.copy(total = 0) }
    val st = CollectState.of(prefs); val left = if (st.total > 0) old else 0
    AutoCollect.progress.value = AutoCollect.Progress(left, st.total, st.refused, st.gone && prefs.autoCollect != null, maxOf(st.until, st.untilOld), store.collectCount() - left)
}

/** Whether it is known what is in the collection: it was read, or made here. (Not while "Include my collections" was off.) */
internal fun Library.collectionRead(): Boolean = prefs.autoCollect.let { it != null && it in prefs.collectionCounts }

/** A clip's file was saved for the first time. (Within the lock.) */
internal fun Library.noteToCollect(clip: Clip) {
    if (!AutoCollect.on(prefs) || !canKeepOnline(clip) || clip.colIds.isNotEmpty()) return
    store.putCloudTasks(listOf(CloudTaskRow(clip.id, AutoCollect.NEW, System.currentTimeMillis())))
    readCollect(); AutoCollect.soon(ctx)
}

/** The saved clips that "Add the ones I have" is about: all that aren't in [col]. Not one saved after that was chosen ([since]) and put into another collection. */
fun LibraryState.toCollect(col: String, since: Long): List<Clip> = clips.filter { AutoCollect.wants(this, it, col) && (it.colIds.isEmpty() || (savedAt[it.id] ?: 0L) < since) }

/** Has all of them added. Returns how many there are. */
internal fun Library.collectOld(): Int = synchronized(lock) {
    val col = autoCollection()?.takeIf { collectionRead() } ?: return 0
    // (Those saved since have their turn anyway.)
    val fresh = store.collectTasks().filter(AutoCollect::fresh).mapTo(HashSet()) { it.key }
    val now = System.currentTimeMillis(); val ids = _state.value.toCollect(col.id, prefs.autoCollectAt).map { it.id }.filter { it !in fresh }
    tx { forgetOld(); AppDb.sliced(ids) { part -> store.putCloudTasks(part.map { CloudTaskRow(it, AutoCollect.OLD, now) }) } }
    CollectState.note(prefs) { CollectState(total = ids.size) }
    readCollect(); ids.size
}

private fun Library.forgetOld() { store.clearCloudTasks(AutoCollect.OLD); store.clearCloudTasks(AutoCollect.AGAIN) }

/** "Stop": those from before that aren't in it yet are left as they are. */
internal fun Library.stopCollecting() = synchronized(lock) { forgetOld(); CollectState.note(prefs) { it.copy(total = 0, refused = 0, untilOld = 0) }; readCollect() }

/** Another collection, or none: what was still to be added is forgotten. */
internal fun Library.setAutoCollection(col: RgCollection?) = synchronized(lock) {
    prefs.autoCollect = col?.id; prefs.autoCollectName = col?.name; prefs.autoCollectOf = if (col == null) null else AutoCollect.account(prefs); prefs.autoCollectAt = System.currentTimeMillis()
    autoCollectionChanged()
}

/** What was still to be added was for another one. */
internal fun Library.autoCollectionChanged() = synchronized(lock) {
    forgetOld(); store.clearCloudTasks(AutoCollect.NEW); store.clearCloudTasks(AutoCollect.NEW_AGAIN); prefs.collectState = null
    _state.update { it.copy(autoCollect = prefs.autoCollect) }
    readCollect()
}

/** A collection that RedGifs no longer has: it isn't offered any more. (What was in it is read by the next sync.) */
internal fun Library.forgetCollection(id: String) = synchronized(lock) {
    val cols = _state.value.collections.filter { it.id != id }
    saveCollections(cols); _state.update { it.copy(collections = cols) }
}

/**
 * Adds the clips of [rows] to [col] one after another, until [over] says so or RedGifs' answer is a reason to stop (which is returned; [AutoCollect.Answer.In]: none).
 * What is in is noted at the end, however it ends. [row] counts what was refused one after another.
 */
internal suspend fun Library.collectSome(api: RedGifsApi, col: RgCollection, rows: List<CloudTaskRow>, row: Refusals, over: () -> Boolean): AutoCollect.Answer {
    val added = LinkedHashMap<String, Clip>(); var refused = 0; var asked = false
    // That the collection is there: asked once for them all.
    var listed = false
    fun through(r: CloudTaskRow) = store.deleteCloudTasks(r.what, listOf(r.key))
    // (Unless it was stopped, or another one chosen, meanwhile.)
    fun ifStill(r: CloudTaskRow, what: () -> Unit) = synchronized(lock) { if (store.hasTask(r.what, r.key) > 0 && autoCollection()?.id == col.id) { through(r); what() } }
    fun leaveOut(r: CloudTaskRow) = ifStill(r) { refused++; CollectState.note(prefs) { it.copy(refused = it.refused + 1) } }
    // Asked once more, after the others ([wait]: that much later); the second time it is left out.
    fun refuse(r: CloudTaskRow, wait: Long) = if (r.what == AutoCollect.AGAIN || r.what == AutoCollect.NEW_AGAIN) leaveOut(r)
        else ifStill(r) { store.putCloudTasks(listOf(CloudTaskRow(r.key, if (r.what == AutoCollect.NEW) AutoCollect.NEW_AGAIN else AutoCollect.AGAIN, System.currentTimeMillis() + wait))) }
    try {
        for (r in rows) {
            if (asked) { asked = false; delay(AutoCollect.gap) }
            // (Switched off, another one chosen, or signed out meanwhile.)
            if (over() || autoCollection()?.id != col.id) return AutoCollect.Answer.In
            // "Stop"; deleted, but it may come back; being put into another one.
            if (store.hasTask(r.what, r.key) == 0 || r.key in puttingIn || r.key in prefs.pendingDelete) continue
            if (r.key in added) { through(r); continue }
            val s = _state.value; val c = s.clips.firstOrNull { it.id == r.key }
            // Deleted since, there already, or put into another one after it was saved (as [toCollect] has it).
            if (c == null || !AutoCollect.wants(s, c, col.id) || (c.colIds.isNotEmpty() && (AutoCollect.fresh(r) || (s.savedAt[c.id] ?: 0L) >= prefs.autoCollectAt))) { through(r); continue }
            asked = true
            val said = attempt { api.addToCollection(col.id, c.id) }
            var a = AutoCollect.answer(said)
            // A refusal can be about the clip, the collection, the sign-in or the whole site: RedGifs says so where it is asked for your collections.
            val notFound = a == AutoCollect.Answer.Missing; val broke = a == AutoCollect.Answer.Later && said is HttpException
            if (a == AutoCollect.Answer.Doubt || broke || (notFound && !listed)) {
                val seen = runCatching { api.myCollections() }.onFailure { if (it is CancellationException) throw it }
                a = if (seen.isFailure) AutoCollect.answer(seen.exceptionOrNull()).let { if (it == AutoCollect.Answer.Missing) AutoCollect.Answer.Later else it }
                    else if (seen.getOrThrow().any { it.id == col.id }) { listed = true; AutoCollect.Answer.Refused } else AutoCollect.Answer.Missing
            } else if (notFound) a = AutoCollect.Answer.Refused
            // "Not found", and the collection is there: the clip itself is asked about, as "Removed online" does it.
            if (a == AutoCollect.Answer.Refused && notFound) {
                val e = attempt { api.clip(c.id) }
                if (e != null && StillOnline.read(e) == StillOnline.Answer.Gone) { setOnline(c.id, there = false); leaveOut(r); continue }
            }
            when (a) {
                AutoCollect.Answer.In -> { row.clear(); row.took = true; added[c.id] = c; through(r) }
                AutoCollect.Answer.Refused -> {
                    refuse(r, if (broke) 5 * AutoCollect.again else 0)
                    row.new = row.new || AutoCollect.fresh(r)
                    if (++row.count >= AutoCollect.ROW) return a
                }
                else -> return a
            }
        }
        return AutoCollect.Answer.In
    } finally {
        withContext(NonCancellable) {
            // Deleted here while it was on its way there: it goes out again. (One that can still be brought back is only noted: deleting it for good takes it out.)
            val (there, gone) = synchronized(lock) { val here = (raw + extras).mapTo(HashSet()) { it.id }; added.values.partition { it.id in here } }
            noteInCollection(there.map { it.id }, col)
            if (gone.isNotEmpty() && runCatching { api.removeFromCollection(col.id, gone.map { it.id }) }.isFailure) takeOutLater(gone, col)
            if (there.isNotEmpty() || refused > 0) AppLog.i("RedGifs collection ${AppLog.name(col.name)}: ${counted(there.size, "clip")} added" + if (refused > 0) ", $refused not taken" else "")
            readCollect()
        }
    }
}

/** Deleted here, but still in [col] on RedGifs: kept as hidden clips until they are taken out of it, as any other deleted clip ([Prefs.pendingUnlist]). */
private fun Library.takeOutLater(clips: List<Clip>, col: RgCollection) = synchronized(lock) {
    val ids = clips.map { it.id }
    hidden = hidden + ids; store.putHidden(ids.map(::HiddenRow))
    raw = raw + clips.map { it.copy(sources = setOf(col.name), colIds = setOf(col.id)) }; saveLibrary()
    prefs.pendingUnlist = (prefs.pendingUnlist + ids).distinct()
    val all = compose(); _state.update { it.copy(clips = all, hidden = hidden) }
}

private suspend fun Library.attempt(what: suspend () -> Unit): Throwable? = try { what(); null } catch (e: CancellationException) { throw e } catch (e: VerificationRequiredException) { prefs.pendingVerification = e.subject; e } catch (e: Exception) { e }

class CollectWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val again = BatteryUse.during(BatteryUse.Kind.Sync) { AutoCollect.run(applicationContext.library) { isStopped } }
        // What RedGifs' page wrote while the sign-in was renewed is on disk before the app may end.
        SessionRenewer.settled()
        if (again != null) AutoCollect.later(applicationContext, again)
        return Result.success()
    }
}
