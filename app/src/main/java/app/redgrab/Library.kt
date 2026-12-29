package app.redgrab

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import java.io.File

class Library(internal val ctx: Context) {
    val prefs = Prefs(ctx)
    internal val db = AppDb.open(ctx)
    internal val store = db.store()
    /** What has been on screen. Read from the database when first used. */
    val seen by lazy { SeenLog(RoomSeenStore(store)) }
    /** What you disliked online. Read from its file when first used. */
    val dislikes by lazy { DislikeStore(File(ctx.filesDir, "dislikes.json")) }
    /** What you said of clips in "Judge clips". In no backup, Android's or the app's. */
    val judged by lazy { JudgeStore(File(ctx.noBackupFilesDir, "judged.json")) }
    internal val thumbDir = File(ctx.filesDir, "thumbs")
    internal val previewDir = File(ctx.filesDir, "previews")
    /** Saved file name → (size in bytes, SHA-256), recorded when a download finishes. */
    internal var fileIndex: Map<String, Pair<Long, String>> = emptyMap()
    internal val refreshLock = Mutex()
    /** Syncs that wait for [refreshLock]: what holds it for something that can wait lets go. */
    internal val syncWaits = java.util.concurrent.atomic.AtomicInteger()
    /** RedGifs collections that something was put into or taken out of since the last sync began: the lists that one read are from before. */
    internal val touched: MutableMap<String, Unit> = java.util.concurrent.ConcurrentHashMap()
    /** Clips that are being put into a RedGifs collection by hand, one after another. */
    internal val puttingIn: MutableMap<String, Unit> = java.util.concurrent.ConcurrentHashMap()

    /** Guards raw/extras/overrides/copies/hidden and the history file: they're touched from UI, sync and the download worker. */
    internal val lock = Any()

    /** Clips exactly as RedGifs returned them (no user edits). */
    internal var raw: List<Clip> = emptyList()
    /** Clips saved from online browsing that aren't in your likes/collections. */
    internal var extras: List<Clip> = emptyList()
    /** Files you imported from a folder on the phone. */
    internal var imports: List<Clip> = emptyList()
    internal var overrides: Map<String, MetaOverride> = emptyMap()
    internal var copies: List<EditCopy> = emptyList()
    internal var hidden: Set<String> = emptySet()
    /** Clips deleted for good since the app started: a download that was already on its way doesn't bring them back ([deleted]). */
    @Volatile internal var erased: Set<String> = emptySet()
    internal var nicheNames: Map<String, String> = emptyMap()
    /** Collections made in the app, and which of them each clip is in (clip ID → collection IDs). */
    internal var localCols: List<LocalCollection> = emptyList()
    internal var members: Map<String, Set<String>> = emptyMap()

    internal val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state

    /** Download progress lives in its own stream so frequent updates don't recompute the library. */
    internal val _download = MutableStateFlow(DownloadProgress())
    val download: StateFlow<DownloadProgress> = _download

    /** Clips asked for and not saved yet: in the stored queue, or set aside to follow the run that is working. Kept across a restart, as the queue is. */
    internal val _queued = MutableStateFlow<Set<String>>(emptySet())
    val queued: StateFlow<Set<String>> = _queued

    init {
        importLegacyFiles()
        NicheMoves.load(prefs.nicheMoves) { prefs.nicheMoves = it }
        try {
            raw = store.clips(ClipRow.LIBRARY).map { it.toClip() }
            extras = store.clips(ClipRow.EXTRA).map { it.toClip() }
            imports = store.clips(ClipRow.IMPORTED).let { rows ->
                val (kept, gone) = repairImports(rows)
                if (kept != rows) {
                    gone.chunked(500).forEach(store::deleteClips)
                    store.putClips(kept.filter { it !in rows })
                    gone.forEach { thumbFile(it).delete(); previewFile(it).delete() }
                    AppLog.w("Saved files: ${kept.count { it !in rows }} record(s) put right, ${gone.size} double entr${if (gone.size == 1) "y" else "ies"} removed")
                }
                kept
            }.map { it.toClip() }
            extras.forEach { if (OnlineSource.of(it.id) == OnlineSource.FikFap) SourceHeaders.learnFikFap(it.hd) }
            overrides = store.overrides().associate { it.id to it.toOverride() }
            localCols = store.localCollections().map { it.toLocal() }
            members = store.localMembers().groupBy({ it.clipId }, { it.colId }).mapValues { it.value.toSet() }
            copies = store.copies().map { it.toCopy() }
            hidden = store.hidden().toSet()
            nicheNames = store.niches().associate { it.id to it.name }
            fileIndex = store.files().associate { it.name to (it.size to it.sha) }
            _state.value = LibraryState(
                clips = compose(), qualities = readHistory(), savedAt = readSavedAt(), localCollections = localCols, lastSynced = prefs.lastSynced,
                failures = store.failures().associate { it.id to Failure(it.reason, it.firstAt, it.lastAt, it.attempts, it.dead) },
                history = store.syncs().map { SyncRecord(it.time, it.total, it.added, it.removed, it.saved) },
                performers = store.performers().associate { it.key to it.toPerformer() },
                hidden = hidden,
                collections = store.collections().map { RgCollection(it.id, it.name, it.count, it.thumb) },
                watched = store.watched().toSet(),
                localThumbs = thumbDir.list()?.mapTo(HashSet()) { it.removeSuffix(".jpg") } ?: emptySet(),
                localPreviews = previewDir.list()?.filter { it.endsWith(".mp4") }?.mapTo(HashSet()) { it.removeSuffix(".mp4") } ?: emptySet(),
                duplicates = findDuplicates(),
                unseen = store.unseen().toSet(),
                online = store.onlineChecks().associate { it.id to (it.state == StillOnline.THERE) },
                onlineOnly = store.onlineOnly().toSet(),
                cloudFiles = store.cloudOnly().associateBy { it.name }, stays = store.stays().associate { it.id to it.how }, moving = readMoving(), autoCollect = prefs.autoCollect,
            )
            // A queue left over from a stopped or interrupted run: offer to resume it.
            // (With what was asked for during a run that never got to finish.)
            if (!DownloadWorker.active) DownloadWorker.fold(this)
            noteQueued()
            _download.value = DownloadWorker.left(this)
        } catch (e: Exception) {
            AppLog.e("Could not read the library database", e)
        }
    }

    // ---- refresh -------------------------------------------------------------

    /** One file in the save folder. */
    data class Entry(val name: String, val docId: String, val size: Long, val modified: Long)

    // ---- saved / history ------------------------------------------------------

    // ---- deleting & hiding ---------------------------------------------------------

    // ---- niche names & profiles learned while browsing online -------------------------

    // ---- clips saved from online browsing ------------------------------------------

    // ---- info edits ---------------------------------------------------------------

    fun override(id: String): MetaOverride? = synchronized(lock) { overrides[id] }


    // ---- edited copies -------------------------------------------------------------

    /** Held while a file is swapped for its edited version, so housekeeping doesn't interfere. */
    val swapLock = Any()
    /** Counts what went to the cloud or came back: a look at the folder that began before that is out of date. */
    @Volatile internal var folderMoves = 0

    /** Clips that are open right now, in the clip view or the editor: their files don't leave the phone meanwhile. */
    val inUse: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    // ---- download queue (persisted so the worker can pick it up) --------------

    // ---- thumbnails stored on the phone (so the library works offline) ---------------

    // ---- small preview copies for the grid (made by PreviewMaker) ----------------------------

    // ---- "New": clips that arrived in a sync and haven't been opened ------------------------

    // ---- files imported from a folder on the phone -------------------------------------------

    internal data class Doc(val uri: Uri, val name: String, val modified: Long, val isDir: Boolean, val size: Long = -1)

    /** Held while files in "imported" are listed or added, so a file is never listed twice. */
    internal val importLock = Any()

    // ---- auto-sync: watched collections ------------------------------------------------

    // ---- file index: size + checksum of every finished download --------------------------

    // ---- storage helpers -----------------------------------------------------------

    // ---- one-time move of the files used up to version 10 into the database ------------

    companion object {
        /** Why a clip you chose not to download ("Don't save these") is set aside. */
        const val SKIPPED = "Set aside by you"
        internal val EDIT_RE = Regex(".+-edit-[0-9]+")
        internal val UNSAFE_NAME = Regex("[^A-Za-z0-9_-]")
        /** Subfolder of the save folder that holds imported files. */
        const val IMPORT_DIR = "imported"
        /**
         * 13.14 to 13.17 recorded the place of imported and online-saved files with a broken prefix
         * ("…Library$Companion@1a2b.IMPORT_DIR/x.gif"), so the files were there but not found. The right
         * place for such a record, or null when the record is fine.
         */
        fun repairedImportPath(file: String?): String? =
            file?.takeIf { !it.startsWith("$IMPORT_DIR/") && ".IMPORT_DIR/" in it }?.let { "$IMPORT_DIR/" + it.substringAfterLast(".IMPORT_DIR/") }

        /**
         * Puts those records right. The same fault listed every file again at each start, so of several
         * entries for one file one is kept: the clip as saved from its site, else the first.
         * Returns the entries to keep (in order) and the IDs to remove.
         */
        fun repairImports(rows: List<ClipRow>): Pair<List<ClipRow>, List<String>> {
            val fixed = rows.map { r -> repairedImportPath(r.file)?.let { r.copy(file = it) } ?: r }
            val keep = fixed.filter { it.file != null }.groupBy { it.file }.mapValues { (_, same) -> (same.firstOrNull { !it.id.startsWith("imp-") } ?: same.first()).id }
            val gone = fixed.filter { it.file != null && keep[it.file] != it.id }.map { it.id }
            return fixed.filter { it.id !in gone.toSet() } to gone
        }
        internal val LEGACY_FILES = listOf("library.json", "extras.json", "overrides.json", "copies.json", "hidden.txt",
            "downloaded.txt", "queue.txt", "sync_history.json", "collections.json", "watched.txt", "files.json",
            "failures.json", "niches.json", "performers.json")
        /** Watch-list key for "everything I like". */
        const val WATCH_LIKES = "liked"
    }
}
