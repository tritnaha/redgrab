package app.redgrab

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** A message at the foot of the screen, with at most one thing to tap. [millis]: how long it stays, when that isn't the usual time (an "Undo" is given longer). */
class Message(val text: String, val action: String? = null, val onAction: (() -> Unit)? = null, val millis: Long? = null)

/** Where a RedGifs video that could stay online is saved: asked every time, or the answer that was remembered. */
object SaveWhere {
    const val ASK = "ask"; const val PHONE = "phone"; const val ONLINE = "online"
    /** What is kept after an answer: the answer when it is to be remembered, otherwise asking. */
    fun after(online: Boolean, remember: Boolean) = if (!remember) ASK else if (online) ONLINE else PHONE
    /** Whether the question comes up. [ask]: Save was held, which asks whatever is remembered. */
    fun asks(where: String, ask: Boolean) = ask || (where != PHONE && where != ONLINE)
}

/** What Save does with an online clip. */
object SaveMode {
    const val JUST = "save"; const val LAST = "last"; const val ASK = "ask"
    /**
     * Where "last used" puts a clip. [last] is "col\nID" (or, from before collections, "cat\nName").
     * Null when nothing is remembered, the collection is gone, or it is one that exists only on
     * RedGifs and the clip can't go there ([canCollect]).
     */
    fun lastTarget(last: String?, shelves: List<Shelf>, canCollect: Boolean): Shelf? {
        val (kind, value) = last?.split('\n', limit = 2)?.takeIf { it.size == 2 && it[1].isNotBlank() } ?: return null
        return when (kind) {
            "cat" -> shelves.firstOrNull { it.local && it.name.equals(value, ignoreCase = true) }
            "col" -> shelves.firstOrNull { it.id == value }?.takeIf { it.local || canCollect }
            else -> null
        }
    }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val library = app.library
    internal val prefs = library.prefs
    val state = library.state
    val download = library.download
    /** Clips asked for and not saved yet (kept across a restart, as the download queue is). */
    val queued = library.queued

    /** One-off messages for the snackbar. */
    internal val _messages = Channel<Message>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** The Saved tab opens on what's actually on the phone. */
    var filter by mutableStateOf(Filter.Saved)
    /** Where from: likes, collections, synced, imported… */
    var origin by mutableStateOf(Origin.All)
    /** The one collection the Saved tab shows (its ID); null = not narrowed to one. Chosen from the tab's title. */
    var collection by mutableStateOf<String?>(null)
    /** Progress text while a folder is being imported; null when idle. */
    var importStatus by mutableStateOf<String?>(null)
        internal set
    /** Progress text while a backup is written or restored; null when idle. */
    /** What runs or waits is an automatic backup: it makes way for one you start. */
    var backupAuto by mutableStateOf(false)
    var backupStatus by mutableStateOf<String?>(null)
        internal set
    /** A backup that was picked, read and not restored yet: what is asked before it is. */
    var restoreAsk by mutableStateOf<RestoreAsk?>(null)
        internal set
    /** Settings came back from a backup: they take effect once the app is opened again. */
    var restartAsk by mutableStateOf(false)
    /** [cloud]: the cloud folder it is in, null for a file. Of its [files] in the cloud, [missing] aren't there any more and [newer] were replaced since. */
    data class RestoreAsk(val uri: android.net.Uri, val clips: Int, val withFiles: Boolean, val made: Long, val collections: Int, val settings: Boolean,
        val cloud: String? = null, val files: Int = 0, val missing: Int = 0, val newer: Int = 0, val sealed: Boolean = false)
    /** A backup or restore runs or waits, and can be stopped. */
    var backupRuns by mutableStateOf(prefs.backupJob != null)
        internal set
    /** How the last ones went: the last backup that finished, one after it that didn't, the last restore. */
    var lastBackup by mutableStateOf(BackupRecord.fromJson(prefs.lastBackup))
        internal set
    var lastBackupFailed by mutableStateOf(BackupRecord.fromJson(prefs.lastBackupFailed))
        internal set
    var lastRestore by mutableStateOf(BackupRecord.fromJson(prefs.lastRestore))
        internal set
    var cloudFolder by mutableStateOf(prefs.cloudFolder)
        internal set
    /** What goes to the cloud is encrypted; how much is still there that isn't, and whether that is being replaced. */
    var cloudEncrypted by mutableStateOf(prefs.crypt != null)
        internal set
    var cloudPlain by mutableStateOf(prefs.cloudPlain)
        internal set
    var cloudEncrypting by mutableStateOf(prefs.cloudEncrypting)
        internal set
    /** Where clips are kept ([Keep]); whether the choice is on screen, the one waiting for a password, and the question that comes with it. */
    var keep by mutableStateOf(prefs.keep)
        internal set
    var keepShown by mutableStateOf(false)
    /** The RedGifs collection that saved clips go into: its ID and name, and whether it is being chosen. */
    var autoCollect by mutableStateOf(prefs.autoCollect to prefs.autoCollectName)
        internal set
    var choosingCollect by mutableStateOf(false)
    internal var keepNext: Keep? = null
    var keepAsk by mutableStateOf<KeepAsk?>(null)
    /** Saved clips waiting for "keep in the cloud only?". */
    var cloudMoveAsk by mutableStateOf<CloudMoveAsk?>(null)
    /** What runs with the cloud is paused, or can be; and everything that goes up by itself is. */
    var backupPaused by mutableStateOf(false)
        internal set
    var backupPausable by mutableStateOf(false)
        internal set
    var uploadsPaused by mutableStateOf(prefs.uploadsPaused)
    /** A backup has sent files that aren't noted yet: how many clips aren't in the cloud is known only once it has ended. */
    var cloudLate by mutableStateOf(false)
        internal set
    /** What "Sync" found and what is ticked, while it is asked what to do with it. */
    var compared by mutableStateOf<CloudCompared?>(null)
        internal set
    var syncPick by mutableStateOf(SyncPick())
    var cloudAdd by mutableStateOf(prefs.cloudAdd)
        internal set
    /** Ticked on the delete screen: the copies in the cloud go too. */
    var deleteInCloud by mutableStateOf(false)
    /** The question about the cloud's password on screen. */
    var cloudLock by mutableStateOf<CloudLock?>(null)
        internal set
    var autoBackup by mutableStateOf(prefs.autoBackupDays > 0)
        internal set
    var autoBackupFiles by mutableStateOf(prefs.autoBackupFiles)
        internal set
    var autoBackupWifi by mutableStateOf(prefs.autoBackupWifi)
    var uploadEdits by mutableStateOf(prefs.uploadEdits)
    /** The clip whose original is being fetched. */
    var gettingOriginal by mutableStateOf<String?>(null)
        internal set
    /** What a backup to the cloud with files would send now, in bytes; null = not known (yet). */
    var cloudNeed by mutableStateOf<Long?>(null)
        internal set
    /** Signed in to Elgiganten Cloud on this phone. */
    var cloudSignedIn by mutableStateOf(prefs.cloudRefresh != null)
        internal set
    /**
     * The cloud's folders on screen, to choose where backups go ([restore] = false) or one to restore. [path] is under
     * Archive; [content] is null while it is read, [error] why it couldn't be.
     */
    data class CloudBrowse(val restore: Boolean, val path: String, val content: CloudFolder? = null, val error: String? = null)
    var cloudBrowse by mutableStateOf<CloudBrowse?>(null)
        internal set
    /** What a backup cut short left on the phone (the app was closed while it ran), in bytes; null when nothing is left. */
    var backupLeftover by mutableStateOf<Long?>(null)
        internal set
    /** A backup file that was picked to be deleted, asked about before it is. [whole]: written to its end; null when that can't be told. */
    data class BackupFile(val uri: android.net.Uri, val name: String, val bytes: Long, val whole: Boolean?)
    var deleteAsk by mutableStateOf<BackupFile?>(null)
        internal set
    /** A backup fetched from the cloud for restoring: removed once it is restored or not. */
    internal var cloudTemp: java.io.File? = null
    var adv by mutableStateOf(AdvFilters(sort = Sort.entries.firstOrNull { it.name == prefs.sort } ?: Sort.Saved))
    var discover by mutableStateOf(DiscoverState(feed = Feed.home(
        startViewOf(prefs.startView).second ?: OnlineSource.entries.firstOrNull { it.name == prefs.onlineSource } ?: OnlineSource.RedGifs)))
        internal set
    /** Recently opened subreddits / hashtags / searches of the source on screen. */
    var recents by mutableStateOf(prefs.recent(discover.feed.source.name))
    /** RedGifs' still pictures are listed among its videos. */
    var redGifsPictures by mutableStateOf(prefs.redGifsPictures)
    /**
     * Where Back leads after a tag, creator or niche was opened from the clip view: the clip that was
     * on screen, with the list it came from as it was. One entry for each such step, oldest first.
     */
    data class ReturnPoint(val tab: Int, val discover: DiscoverState, val facet: Facet?, val query: String, val filter: Filter,
                           val origin: Origin, val collection: String?, val player: PlayerSession)
    var returnStack by mutableStateOf<List<ReturnPoint>>(emptyList())
    /** Set while a step out of the clip view is being taken, so that step doesn't count as "going somewhere else". */
    internal var leavingPlayer = false
    /** The tab on screen (0 Saved, 4 Online…), noted by the main screen. */
    var tabShown = 0
    /** Whether the online list is there (the clip view may be over it). Its grid says where its clips were also when it isn't. */
    var onlineShown by mutableStateOf(false)
    /** Online: the smallest picture size shown (see SizeFilter) and whether each page puts its largest first. */
    var minSide by mutableStateOf(prefs.minSide)
    var onlineVertical by mutableStateOf(prefs.onlineVertical)
    var largestFirst by mutableStateOf(prefs.largestFirst)
    var videosOnly by mutableStateOf(prefs.videosOnly)
    /** Online lists leave out what has been on screen before. */
    var unseenOnly by mutableStateOf(prefs.unseenOnly)
    /** How many clips the app remembers having shown (for Settings). */
    var seenCount by mutableStateOf(0)
    /** Signed in to sex.com (its session cookie is kept). */
    var sexSignedIn by mutableStateOf(prefs.sexCookie != null)
    var sexChecking by mutableStateOf(false)
    /** The categories of the sites, as one list (see Topics); empty until asked for. */
    var topics by mutableStateOf<List<Topic>>(emptyList())
    var topicsLoading by mutableStateOf(false)
    /** What was opened on the Online tab, newest first, across every site. */
    var history by mutableStateOf(prefs.history)
        internal set
    /** How many days that is kept (see [HistoryKeep]). */
    var historyDays by mutableStateOf(prefs.historyDays)
        internal set
    /** What is new on the profiles you follow, by profile ([Creators.Creator.key]). Not in it: not asked about yet. */
    var creatorFresh by mutableStateOf<Map<String, Creators.Fresh>>(emptyMap())
        internal set
    /** The profiles' sites are being asked. */
    var creatorsChecking by mutableStateOf(false)
        internal set
    /** When each profile's site was last asked (this run of the app). */
    internal val creatorAskedAt = HashMap<String, Long>()
    internal var creatorJob: kotlinx.coroutines.Job? = null
    var redditClientId by mutableStateOf(prefs.redditClientId ?: "")
        internal set
    /** Reddit account name when signed in to Reddit, else null. */
    var redditUser by mutableStateOf(if (prefs.redditRefresh != null) prefs.redditUser ?: "" else null)
        internal set
    /** Online files being saved straight into the save folder right now (pictures, 4chan clips), by clip ID. */
    var savingImages by mutableStateOf<Set<String>>(emptySet())
        internal set
    /** Bumped to ask the UI to switch to the Discover tab (e.g. after tapping Related). */
    var discoverRequests by mutableStateOf(0)
        internal set
    internal var discoverJob: kotlinx.coroutines.Job? = null
    /** Layout of the clip grids: even grid or wall, and how many previews per row. */
    var previews by mutableStateOf(prefs.previews)
        internal set
    var previewUnsaved by mutableStateOf(prefs.previewUnsaved)
        internal set
    var previewCount by mutableStateOf(prefs.previewCount)
        internal set
    var previewCopies by mutableStateOf(prefs.previewCopies)
        internal set
    /** Bytes the preview copies take up (read when Settings asks). */
    var previewCopyBytes by mutableStateOf(0L)
        internal set
    /** How many previews may really play at once: the chosen number, or as many as the phone can decode. */
    val previewLimit: Int get() = if (previewCount == 0) app.redgrab.ui.maxPreviews else previewCount
    var playerFill by mutableStateOf(prefs.playerFill)
    var hideButtonsMs by mutableStateOf(prefs.hideButtonsMs)
        internal set
    var androidBar by mutableStateOf(prefs.androidBar)
        internal set
    var namesOnClip by mutableStateOf(prefs.namesOnClip)
        internal set
    var quickBlur by mutableStateOf(prefs.quickBlur)
        internal set
    var playerInfo by mutableStateOf(prefs.playerInfo)
    // Full-size previews are on unless switched off: 4chan's own are too small to see anything in.
    var chanSharp by mutableStateOf(prefs.chanSharp ?: ChanFrames.ALWAYS)
    /** Pages loaded a short while ago, so they aren't asked for again (see PageCache). */
    internal val pageCache by lazy { PageCache(java.io.File(getApplication<Application>().cacheDir, "pages")) }
    var tripleTapSave by mutableStateOf(prefs.tripleTapSave)
        internal set
    /**
     * Whether tiles may animate right now: switched on, not in SFW mode, nothing covering the
     * grid (player, editor, delete screen), and the phone isn't in battery saver.
     */
    val previewsActive: Boolean
        get() = previews && !sfw && player == null && editing == null && deleteRequest == null && judging == null && !AppLock.locked && !powerSave()

    var wall by mutableStateOf(prefs.wall)
        internal set
    var columns by mutableStateOf(prefs.columns)
    /** Where a list's controls are and where search is: see [ListLayout]. */
    var controls by mutableStateOf(prefs.controls)
    var searchAt by mutableStateOf(prefs.searchAt)
        internal set
    var filterRow by mutableStateOf(prefs.filterRow)
        internal set
    var floating by mutableStateOf(prefs.floating)
        internal set
    /** Settings: the group that is open (none: the first page), what is searched for, and the form of the first page. */
    var settingsPage by mutableStateOf<app.redgrab.ui.SettingsGroup?>(null)
    var settingsQuery by mutableStateOf("")
    var settingsFront by mutableStateOf(prefs.settingsFront)
        internal set
    var autoSyncHours by mutableStateOf(prefs.autoSyncHours)
        internal set
    /** No internet right now: the Saved side keeps working, Online and syncing wait. */
    var offline by mutableStateOf(false)
        internal set
    /** Partial downloads in the save folder: count and total bytes (for Settings). */
    var partialInfo by mutableStateOf(0 to 0L)
        internal set
    var themeId by mutableStateOf(prefs.theme)
        internal set
    // "Start in SFW mode" is for opening the app after being away, not for coming straight back from
    // another app: Android may rebuild the screen in between, which used to switch SFW on each time.
    var sfw by mutableStateOf(if (prefs.sfwOnStart && awayLongEnough(prefs.lastLeftAt)) true.also { prefs.sfw = true } else prefs.sfw)
        internal set
    var sfwOnStart by mutableStateOf(prefs.sfwOnStart)
        internal set
    var volumeGuard by mutableStateOf(prefs.volumeGuard)
        internal set
    var volumeLimit by mutableStateOf(prefs.volumeLimit)
        internal set
    var deleteRequest by mutableStateOf<DeleteRequest?>(null)
        internal set
    /** Set when RedGifs wants a human check; the UI opens the verification screen. */
    var verifyNeeded by mutableStateOf(prefs.pendingVerification != null)
        internal set
    var sessionText by mutableStateOf(Session.describe(prefs))
        internal set
    var sessionState by mutableStateOf(Session.state(prefs))
        internal set
    var query by mutableStateOf("")
    var facet by mutableStateOf<Facet?>(null)
    var player by mutableStateOf<PlayerSession?>(null)
        internal set
    /** The setting "Start clips muted". */
    var startMuted by mutableStateOf(prefs.playMuted)
    /** Sound off right now; starts as [startMuted] when the app starts or was locked, and is what the sound button says until then. */
    var playMuted by mutableStateOf(prefs.playMuted)
        internal set
    /** Set when both WhatsApp and WhatsApp Business are installed and the user must pick. */
    /** Something that waits for the phone's unlock before it happens (see [whenItsYou]); the screen shows the prompt. */
    class IdentityAsk(val title: String, val then: () -> Unit)
    var identityAsk by mutableStateOf<IdentityAsk?>(null)
    /**
     * What is about to be sent, each clip with how it goes to WhatsApp, the WhatsApp apps installed (package to name),
     * and whether the Subtrackt on this phone takes these clips ([SubtracktShare]).
     */
    data class ShareChoice(val items: List<ShareItem>, val apps: Map<String, String>, val subtrackt: Boolean = false)
    var shareChoice by mutableStateOf<ShareChoice?>(null)
    /** The clip of that send which is open in the editor: its result goes in the clip's place this once and is not saved. */
    var shareEditing by mutableStateOf<String?>(null)
        internal set
    /** While several clips are made ready: how many are done, of how many. */
    var shareProgress by mutableStateOf<Pair<Int, Int>?>(null)
        internal set
    internal var shareJob: kotlinx.coroutines.Job? = null
    /** Clips made ready for WhatsApp or Subtrackt ([links] go there as text) while the app was left or locked: sent when you say so. */
    class ShareReady(val pkg: String, val uris: List<android.net.Uri>, val ids: List<String>, val links: List<String> = emptyList()) {
        val label get() = if (pkg == SubtracktShare.pkg) SubtracktShare.LABEL else "WhatsApp"
    }
    var shareReady by mutableStateOf<ShareReady?>(null)
    var sharing by mutableStateOf(false)
        internal set
    /** The Subtrackt on this phone takes clips: the share buttons say "Send" instead of naming WhatsApp. Looked up as the app comes to the front. */
    var subtracktThere by mutableStateOf(false)
    var selection by mutableStateOf<Set<String>>(emptySet())
        internal set
    var signedIn by mutableStateOf(prefs.signedIn)
        internal set
    var needsSignIn by mutableStateOf(false)
        internal set
    var folderLabel by mutableStateOf(prefs.folderLabel)
        internal set
    var hasFolder by mutableStateOf(prefs.folderUri != null)
        internal set
    var includeCollections by mutableStateOf(prefs.includeCollections)
        internal set
    var refreshOnStart by mutableStateOf(prefs.refreshOnStart)
        internal set
    var hiddenFromGallery by mutableStateOf(false)
        internal set
    var lastCrash by mutableStateOf(AppLog.takeLastCrash())
        internal set
    /** Clip open in the editor, if any. */
    var editing by mutableStateOf<Clip?>(null)
        internal set
    /** Clip IDs whose info (performer/category/tags) is being edited. */
    var editingInfo by mutableStateOf<List<String>?>(null)
        internal set

    internal var netCallback: android.net.ConnectivityManager.NetworkCallback? = null

    override fun onCleared() {
        netCallback?.let { cb ->
            runCatching { getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        super.onCleared()
    }

    // ---- updates and problem reports ---------------------------------------------------

    var autoUpdate by mutableStateOf(prefs.autoUpdate)
        internal set

    // ---- what's new ---------------------------------------------------------------------

    val changelog: List<ChangelogEntry> by lazy { Changelog.load(getApplication()) }
    /** Versions to show in "What's new" right now; null = nothing to show. */
    var whatsNew by mutableStateOf<List<ChangelogEntry>?>(null)
        internal set
    var notifyDone by mutableStateOf(prefs.notifyDone)
        internal set
    internal var renewing = false

    // ---- sync -----------------------------------------------------------------

    // ---- selection & downloads -------------------------------------------------

    // ---- deleting -------------------------------------------------------------------

    // ---- SFW, volume, theme, session -----------------------------------------------

    // ---- where you were ------------------------------------------------------------------

    /** The grids' scroll positions live here, so they survive going to another tab and back. */
    val savedGrid = androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState()
    val onlineGrid = androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState()
    /** The feed the Online grid was last scrolled for; it only jumps to the top when this changes. */
    var onlineGridFor: Any? = null
    /** True until the Saved grid has gone back to where it was when the app was last left. */
    var restoreSavedTop = true

    var backToTabs by mutableStateOf(prefs.backToTabs)
        internal set
    var startView by mutableStateOf(prefs.startView)
        internal set
    /** Mobile data may be used for syncing and saving many clips at once (off = those wait for Wi-Fi). */
    var mobileData by mutableStateOf(!prefs.syncWifiOnly)
        internal set
    // ---- layout ---------------------------------------------------------------------

    // ---- collections & auto-sync -----------------------------------------------------

    // ---- info editing & clip editor ---------------------------------------------

    // ---- player & sharing --------------------------------------------------------

    /** An online clip waiting for "which category?" before it is saved. */
    /**
     * The "which collections" sheet is open for these clips. [save]: the one clip is an online clip
     * that is saved once the answer is in ([quality] null = the usual one).
     */
    data class Collecting(val clips: List<Clip>, val save: Boolean = false, val quality: Quality? = null,
                          /** The clips are to be kept online only: one of your RedGifs collections is picked for them. */
                          val online: Boolean = false,
                          /** Where the clip is to be kept, when that was picked; noted once it is saved. */
                          val place: SaveTo? = null)
    var collecting by mutableStateOf<Collecting?>(null)
    /** Asked before a RedGifs video is saved from Online: to the phone, or kept online only. [ask]: the save was asked for with "where to". */
    class SaveChoice(val clips: List<Clip>, val ask: Boolean = false)
    var saveChoice by mutableStateOf<SaveChoice?>(null)
    /** Saved clips waiting for "remove from phone?" ([KeepOnline]); and whether its progress is showing. */
    var offloadAsk by mutableStateOf<List<Clip>?>(null)
    var offloadShown by mutableStateOf(false)
    /** "Make smaller" is on screen (see [Smaller]). */
    var smallerShown by mutableStateOf(false)
    var streamCacheMb by mutableStateOf(prefs.streamCacheMb)
        internal set
    var managingCollections by mutableStateOf(false)
    /** Statistics ([app.redgrab.ui.StatsScreen]): the view that is open (viewed, shared, history) and the period, in days back; null = all. */
    var statsView by mutableStateOf(0)
    var statsDays by mutableStateOf<Int?>(null)
    /** Online clips picked by a long press, to be saved together. */
    var onlinePicked by mutableStateOf<Set<String>>(emptySet())
        internal set
    var saveMode by mutableStateOf(prefs.saveMode ?: SaveMode.JUST)
    var saveWhere by mutableStateOf(prefs.saveWhere ?: SaveWhere.ASK)
    var sexGif by mutableStateOf(prefs.sexGif)
        internal set
    /** Clips whose save was asked for in this run and hasn't finished: their Save button shows the progress. */
    var saveRequested by mutableStateOf<Set<String>>(emptySet())
        internal set
    /** How far a file saved directly (pictures, 4chan) has come: 0..1, or -1 while the size isn't known. */
    var savingFraction by mutableStateOf<Map<String, Float>>(emptyMap())
        internal set

    // ---- Discover (online browsing) ---------------------------------------------------

    /** How many pages the list had when it was last asked to load on by hand: only those after it count as tried in vain. */
    internal var emptyFrom = 0

    /** "Discover": what you like as it stood when the list on screen was opened (by that time), and why each of its clips is in it. */
    internal var tasteFor: Pair<Long, Taste>? = null
    var discoverWhy by mutableStateOf<Map<String, String>>(emptyMap())
        internal set
    /** Where a RedGifs list ends: clips picked for it (see [loadEndPicks]), and whether they are shown at all. */
    var endPicks by mutableStateOf<EndPicks?>(null)
        internal set
    var endSuggestions by mutableStateOf(prefs.endSuggestions)
        internal set
    /** RedGifs refused "For you" or had nothing in it: the general feed is the home for the rest of this run. */
    internal var forYouUnavailable by mutableStateOf(false)
    /** You follow no niches (yet), so there is nothing to mix: "For you" is the home until you follow one. */
    internal var noNiches by mutableStateOf(false)

    // ---- what to show: content preferences ------------------------------------------------

    internal val contentPrefsTurn = kotlinx.coroutines.sync.Mutex()
    var contentPrefs by mutableStateOf(prefs.contentPrefs)
        internal set

    /** Asked once: the first time the app runs, or the first time after the update that brought the filter. */
    var askContentPrefs by mutableStateOf(!prefs.contentPrefsAsked)
        internal set
    var pruneCollections by mutableStateOf(prefs.pruneCollections)
        internal set
    // ---- what you don't want to see: dislikes and hidden tags (VmDislike.kt) --------------------

    /** What you disliked online, newest first. */
    var dislikes by mutableStateOf(Dislikes())
        internal set
    /** They have been read since the app started. */
    internal var dislikesRead = false
    /** Those of them (by [Dislike.key]) that are on and can't be judged by yet: they wait for the picture check, or for what it makes of the words. */
    var dislikesWaiting by mutableStateOf<Set<String>>(emptySet())
        internal set
    /** The tags hidden on every site, the same as the "Blocked tags" of your RedGifs account. */
    var hiddenTags by mutableStateOf(prefs.hiddenTags)
        internal set
    /** Clips you had shown although something is against them, in this run of the app. */
    internal var shownAnyway by mutableStateOf<Set<String>>(emptySet())
    /** What the picture check had against those of them that it had blurred or hidden. */
    internal var against by mutableStateOf<Map<String, Against>>(emptyMap())
    internal var dislikeUndo: DislikeUndo? = null
    /** "What don't you want to see?" is open for a clip; null = it isn't. */
    var disliking by mutableStateOf<app.redgrab.ui.DislikeDraft?>(null)
    /** Which list of what is hidden is open: the dislikes, or the hidden tags. */
    var hidingShown by mutableStateOf<app.redgrab.ui.Hides?>(null)
    /** "Judge clips" is open (VmJudging.kt); null = it isn't. */
    var judging by mutableStateOf<Judging?>(null)
        internal set
    internal val judge by lazy { Judging(viewModelScope, library.judged, JudgeClips(this)) }
    @Volatile internal var bars: Pair<Triple<List<String>, Dislikes, Set<String>>, Bars>? = null
    @Volatile internal var exemptFor: Pair<Feed, Exempt>? = null
    internal val gate = PictureGate(viewModelScope, { PictureCheck.of(getApplication()) }, pace = PictureCheck.pace, caught = ::noteCaught) { takeOut(it) }
    /** What the picture check hid or blurred just now, the last first, and is about to be noted with the others ([noteCaught]). */
    internal val caughtNow = ArrayDeque<Caught>()
    internal var caughtJob: kotlinx.coroutines.Job? = null
    internal val learner = Learner()
    internal var learnJob: kotlinx.coroutines.Job? = null
    /** Done as soon as it is known what pictures are judged by, or that there is nothing to judge by. */
    internal var learnt: kotlinx.coroutines.Job? = null
    internal var modelJob: kotlinx.coroutines.Job? = null
    internal var viewJob: kotlinx.coroutines.Job? = null
    internal var tagsJob: kotlinx.coroutines.Job? = null
    internal var tagsAgain = false
    /** Hidden tags that RedGifs was given and didn't take, in this run of the app ([Evidence.key]). */
    internal var tagsLeft = emptySet<String>()

    // ---- niches: browse, search, follow -----------------------------------------------------

    /** The niche list on screen; null = not open. */
    data class NicheBrowse(val query: String = "", val category: String? = null, val order: NicheOrder = NicheOrder.Subscribers,
                           val items: List<NicheInfo> = emptyList(), val page: Int = 0, val pages: Int = 1, val total: Int = 0,
                           val loading: Boolean = false, val error: String? = null, val categories: List<String> = emptyList(),
                           /** What was left out when [items] were read ([nicheFilter]): under another filter they are read anew. */
                           val of: String = "")
    var nicheBrowse by mutableStateOf<NicheBrowse?>(null)
        internal set
    /** The niche list is showing. (What it held stays when it is closed, so you come back to the same place.) */
    var nicheBrowserOpen by mutableStateOf(false)
        internal set
    internal var nicheJob: kotlinx.coroutines.Job? = null
    /** Niches whose follow or unfollow is on its way to RedGifs. */
    var followBusy by mutableStateOf<Set<String>>(emptySet())
        internal set

    /** Tags you follow (kept in the app; they are part of "My feed"). */
    var followedTags by mutableStateOf(prefs.followedTags)
        internal set
    // ---- suggestions while typing in the Online search box ------------------------------------

    /** Every tag and niche on RedGifs, kept on the phone (see SearchIndex). */
    internal val searchIndex by lazy { SearchIndex(java.io.File(getApplication<Application>().filesDir, "search-index.tsv")) }
    internal var indexJob: kotlinx.coroutines.Job? = null

    var suggestions by mutableStateOf<List<Suggestion>>(emptyList())
        internal set
    internal var suggestJob: kotlinx.coroutines.Job? = null

    // ---- Reddit account ----------------------------------------------------------------

    /** Where the page indicator sits, as dragged (pixels from its usual place). */
    var pillOffset by mutableStateOf(androidx.compose.ui.geometry.Offset(prefs.pillX, prefs.pillY))
        internal set
    // ---- settings --------------------------------------------------------------

    var appLock by mutableStateOf(prefs.appLock)
        internal set
    var appLockAfterSec by mutableStateOf(prefs.appLockAfterSec)
        internal set
    var startSyncHours by mutableStateOf(prefs.startSyncHours)
        internal set
    // Start-up work. This block is deliberately the last thing in the class: Kotlin sets up a class's
    // properties from top to bottom, so anything here may use every property above it. (In 13.6 it sat
    // further up and used the changelog before that existed, which stopped the app on the first start
    // after an update.)
    /** What you follow on the sites that have no following of their own, by site. */
    var siteFollows by mutableStateOf(OnlineSource.SITES.associateWith { prefs.follows(it.name) })
        internal set
    /** 4chan's boards, once asked for. */
    var chanBoards by mutableStateOf<List<FourChanApi.Board>>(emptyList())
        internal set

    /** Clips are kept inside the app (see PrivateDocs), not in a folder other apps can see. */
    var privateStorage by mutableStateOf(PrivateDocs.isPrivate(prefs.folderUri))
        internal set
    var lastExport by mutableStateOf(prefs.lastExport)
        internal set
    /** Progress of moving clips into the app or exporting them; null when neither is running. */
    var storageStatus by mutableStateOf<String?>(null)
        internal set

    init {
        // Moves and exports run in the background; their progress and outcome are shown here.
        viewModelScope.launch { StorageJob.status.collect { storageStatus = it } }
        // So do backups and restores.
        viewModelScope.launch { BackupJob.status.collect { backupStatus = it; readRunning() } }
        viewModelScope.launch { BackupJob.finished.collect { d -> if (d != null) { BackupJob.finished.value = null; backupFinished(d) } } }
        viewModelScope.launch { StorageJob.finished.collect { m -> if (m != null) { StorageJob.finished.value = null; storageFinished(m) } } }
        // No save folder chosen (a new install): clips are kept inside the app from the start.
        if (prefs.folderUri == null) { prefs.folderUri = PrivateDocs.TREE; prefs.folderLabel = "Inside the app"; privateStorage = true; hasFolder = true; folderLabel = prefs.folderLabel }
        // A delete whose "Undo" was still on offer when the app was closed: it wasn't undone, so it is finished now.
        // So is what a delete still has to take out of your RedGifs account.
        if (prefs.pendingDelete.isNotEmpty() || prefs.pendingUnlist.isNotEmpty()) viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { finishPendingDeletes() }
        refreshFolderInfo()
        // What was opened online longer ago than it is kept for is let go.
        pruneHistory()
        // What you disliked is read from its file before the first list is filtered ([loadPage] waits for it), and every change of it is followed.
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { library.dislikes.now() }; runCatching { library.judged.now() } }
        viewModelScope.launch { library.dislikes.flow.collect { takeDislikes() } }
        // What was shown long ago is new again. (This is also what reads the record, off the main thread.)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { library.seen.prune(); seenCount = library.seen.size } }
        // What the saved files take is measured again whenever a file comes or goes (a download, an edit, a delete, a look at the folder).
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            library.state.map { it.qualities to it.clips.size }.distinctUntilChanged().collectLatest {
                // Not after every clip of a download run: once what is saved has stood still for a moment.
                kotlinx.coroutines.delay(1500)
                runCatching { library.measure() }.onFailure { AppLog.w("The save folder couldn't be measured: ${it.message}") }
            }
        }
        // When a download run ends, no Save button is left showing progress.
        viewModelScope.launch {
            var was = false
            library.download.collect { p ->
                // (Clips asked for during the run are saved right after it: theirs stay.)
                if (was && !p.running && !p.waiting) saveRequested = (prefs.downloadNext + prefs.downloadNextWifi).mapTo(HashSet()) { it.substringBefore(' ') }.let { n -> saveRequested.filterTo(HashSet()) { it in n } }
                was = p.running
            }
        }
        watchNetwork()
        // Housekeeping off the main thread: look at the save folder again when the last look is half a day old (files added,
        // moved or deleted outside the app are then reflected without a sync), drop stale partial downloads,
        // and make sure every saved clip has a thumbnail stored on the phone.
        rescanFolder(force = false)
        lookForUpdate()
        // Showing what's new must never be able to stop the app from starting.
        runCatching { greetAfterUpdate() }.onFailure { AppLog.e("What's new couldn't be prepared", it) }
        if (!startupRefreshDone && prefs.refreshOnStart && prefs.signedIn && !syncIsFresh(prefs.lastSynced, prefs.startSyncHours)) {
            startupRefreshDone = true
            // Offline at launch is normal, not an error: just show what's on the phone.
            if (isOnline()) refresh(quiet = true) else offline = true
        }
    }

    companion object {
        /** Refresh once per app launch, not on every screen rotation. */
        private var startupRefreshDone = false

        /** Set when the user presses the phone's volume keys: from then on this launch, the volume guard stays out of the way. */
        @Volatile var volumeOverride = false
    }
}
