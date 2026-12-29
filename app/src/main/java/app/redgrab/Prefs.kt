package app.redgrab

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * The app's settings and small bits of remembered state. Each is one line: the name it is stored
 * under and what it is when nothing is stored. Sign-in secrets go to [SecretStore] instead.
 */
class Prefs(context: Context) : RedditStore, CloudStore {
    private val sp = context.getSharedPreferences("redgrab", Context.MODE_PRIVATE)

    /** Sign-in secrets are kept encrypted, apart from the ordinary settings. */
    private val secrets = SecretStore.open(context).also { s ->
        // Versions before 13.5 kept them with the settings: move them over once.
        val moved = s.adopt(sp, SECRET_NAMES)
        if (moved > 0) AppLog.i("Moved $moved stored sign-in(s) into encrypted storage")
        // A GitHub token could be stored up to 13.44. Nothing uses one any more: one that is still there is deleted.
        if (s["githubToken"] != null) { s["githubToken"] = null; AppLog.i("Removed a stored GitHub token that is no longer used") }
    }

    init {
        // Settings that nothing reads any more ("HD first" lost its switch in 13.22; a waiting download is known from its queue): removed.
        if (sp.contains("hd") || sp.contains("downloadWaiting")) sp.edit { remove("hd"); remove("downloadWaiting") }
    }

    // ---- backups ----

    /** The settings and follows a backup takes ([Backup.SETTINGS], [Backup.isFollow]): never a sign-in, which isn't kept here anyway. */
    fun backupValues(): Map<String, Any> =
        sp.all.filter { (k, v) -> v != null && v !is Set<*> && (k in Backup.SETTINGS || Backup.isFollow(k)) }.mapValues { it.value!! }

    /**
     * Takes a backup's values: with [settings], each setting it has (of the kind it is stored as); with [follows], what
     * you follow and searched for is added to what is here.
     */
    fun restoreValues(values: Map<String, Any>, settings: Boolean, follows: Boolean) = sp.edit {
        for ((k, v) in values) {
            if (settings && k in Backup.SETTINGS) when (v) {
                is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is Long -> putLong(k, v); is Float -> putFloat(k, v); is String -> putString(k, v)
            }
            if (follows && Backup.isFollow(k) && v is String) {
                val mine = sp.getString(k, "") ?: ""
                putString(k, if (k.startsWith("creatorSeen.")) mine.ifEmpty { v } else if (k == "hiddenTags") HiddenTags.tidy(mine.split('\n') + v.split('\n')).joinToString("\n") else Backup.mergeLines(mine, v))
            }
        }
    }

    // ---- how a setting is stored ----

    private fun <T> stored(get: () -> T, set: (T) -> Unit) = object : ReadWriteProperty<Any?, T> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = get()
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) = set(value)
    }
    private fun bool(key: String, default: Boolean) = stored({ sp.getBoolean(key, default) }) { v -> sp.edit { putBoolean(key, v) } }
    /** [within]: values written are kept inside this range. */
    private fun int(key: String, default: Int, within: IntRange? = null) =
        stored({ sp.getInt(key, default) }) { v -> sp.edit { putInt(key, if (within != null) v.coerceIn(within) else v) } }
    private fun long(key: String) = stored({ sp.getLong(key, 0) }) { v -> sp.edit { putLong(key, v) } }
    private fun float(key: String) = stored({ sp.getFloat(key, 0f) }) { v -> sp.edit { putFloat(key, v) } }
    private fun lines(key: String) = stored({ (sp.getString(key, "") ?: "").split('\n').filter { it.isNotBlank() } }) { v: List<String> -> sp.edit { putString(key, v.joinToString("\n")) } }
    private fun text(key: String) = stored<String?>({ sp.getString(key, null) }) { v -> sp.edit { putString(key, v) } }
    private fun secret(key: String) = stored<String?>({ secrets[key] }) { v -> secrets[key] = v }

    // ---- RedGifs sign-in ----

    /** The RedGifs session token. */
    var token: String? by secret("token")
    /** User agent of the WebView the token came from; all requests reuse it. */
    var userAgent: String? by text("ua")
    /** Expiry (epoch seconds) read from the token itself; 0 = unknown. */
    var tokenExp: Long by long("tokenExp")
    /** When the RedGifs session was last renewed or signed in to (epoch milliseconds); 0 = not noted. Only for the log. */
    var renewedAt: Long by long("renewedAt")
    /** Subject of a human check RedGifs asked for and the user hasn't answered yet. */
    var pendingVerification: String? by text("verifySubject")
    /** What you typed as your name when you last logged in to RedGifs: filled in for you when it asks again. Forgotten on signing out. */
    var redGifsLogin: String? by secret("rgLogin")
    val signedIn: Boolean get() = token != null && userAgent != null
    fun signOut() {
        secrets["token"] = null; secrets["rgLogin"] = null
        sp.edit { remove("tokenExp"); if (hiddenTagsAgreed(NO_ACCOUNT) != null) remove("hiddenTagsAgreed") }
    }

    // ---- save folder and downloads ----

    /** Tree or child-document URI of the save folder (Storage Access Framework). */
    var folderUri: Uri?
        get() = sp.getString("folder", null)?.let(Uri::parse)
        set(v) = sp.edit { putString("folder", v?.toString()) }
    /** Human-readable folder path for display. */
    var folderLabel: String? by text("folderLabel")
    var includeCollections: Boolean by bool("collections", true)
    /** Clips saved since the download queue was last empty: one total across the runs a queue takes (interrupted, continued, chained). */
    var downloadSaved: Int by int("downloadSaved", 0)
    /** The notification "storage is full" was posted and no clip has been saved since: it isn't posted again. */
    var downloadFullSaid: Boolean by bool("downloadFullSaid", false)
    /** An update file that was downloaded and found unusable ("build/size"): not fetched again. */
    var updateRejected: String? by text("updateRejected")
    /** The stored download queue waits for Wi-Fi. */
    var downloadWifiOnly: Boolean by bool("downloadWifiOnly", false)
    /** Asked for while a download run was working: saved next, on any connection ([downloadNextWifi]: on Wi-Fi only). */
    var downloadNext: List<String> by lines("downloadNext")
    var downloadNextWifi: List<String> by lines("downloadNextWifi")
    /** Clips on RedGifs only that are to be saved by themselves next ([CloudFill]), and whether you paused that. Never mixed with what you ask for. */
    var downloadOwn: List<String> by lines("downloadOwn")
    var downloadOwnPaused: Boolean by bool("downloadOwnPaused", false)
    /** Clips deleted with "Undo" on offer, whose files are still there: the delete is finished when the time to undo is over, or at the next start. */
    var pendingDelete: List<String> by lines("pendingDelete")
    /** Deleted clips that are still in your RedGifs likes or collections: taken out there when RedGifs can be reached. */
    var pendingUnlist: List<String> by lines("pendingUnlist")
    /** True when a download run was paused by a human check and should continue after it. */
    var resumeAfterVerify: Boolean by bool("resumeAfterVerify", false)
    /** Ask which category an online clip goes into when saving it. */
    /** Post a notification when a download run finishes or sync needs you. (The one shown while saving is required by Android.) */
    var notifyDone: Boolean by bool("notifyDone", true)
    /** A clip RedGifs says is deleted is also taken out of your RedGifs collections, so it stops coming back with every sync. */
    var pruneCollections: Boolean by bool("pruneCollections", true)

    // ---- syncing ----

    var refreshOnStart: Boolean by bool("refreshOnStart", true)
    /** Opening the app syncs only when the last sync is older than this many hours; 0 = every time. */
    var startSyncHours: Int by int("startSyncHours", 6, within = 0..168)
    /** Epoch millis of the last successful refresh, 0 = never. */
    var lastSynced: Long by long("lastSynced")
    /** Background check for new clips in synced collections: every N hours, 0 = off. */
    var autoSyncHours: Int by int("autoSyncHours", 12)
    /** Background sync only on Wi-Fi (unmetered). */
    var syncWifiOnly: Boolean by bool("syncWifiOnly", true)
    /** When everything was last read from RedGifs (epoch millis); quick syncs in between only fetch what is new. */
    var lastFullSync: Long by long("lastFullSync")
    /** How many likes RedGifs reported at the last sync. */
    var likedSiteTotal: Int by int("likedSiteTotal", 0)
    /** For each collection, the number of clips RedGifs reported when it was last read. */
    var collectionCounts: Map<String, Int>
        get() = runCatching { org.json.JSONObject(sp.getString("collectionCounts", "{}") ?: "{}").let { j -> j.keys().asSequence().associateWith { j.optInt(it) } } }.getOrDefault(emptyMap())
        set(v) = sp.edit { putString("collectionCounts", org.json.JSONObject(v as Map<*, *>).toString()) }
    /** Niches RedGifs has renamed: the old id → the id it answers to now (see [NicheMoves]). */
    var nicheMoves: Map<String, String>
        get() = runCatching { org.json.JSONObject(sp.getString("nicheMoves", "{}") ?: "{}").let { j -> j.keys().asSequence().associateWith { j.optString(it) } } }.getOrDefault(emptyMap())
        set(v) = sp.edit { putString("nicheMoves", org.json.JSONObject(v as Map<*, *>).toString()) }
    /** When the save folder was last listed. */
    var lastFolderScan: Long by long("lastFolderScan")
    /** True once the JSON/text files of version 10 and earlier have been moved into the database. */
    var legacyImported: Boolean by bool("legacyImported", false)

    // ---- viewing ----

    /** Start clips muted in the player. */
    var playMuted: Boolean by bool("playMuted", true)
    /** SFW mode: blur previews, block playback, mute. */
    var sfw: Boolean by bool("sfw", false)
    /** Turn SFW mode on every time the app starts. */
    var sfwOnStart: Boolean by bool("sfwOnStart", false)
    /** Lower loud volume when playing through the phone's own speaker. */
    var volumeGuard: Boolean by bool("volumeGuard", true)
    /** Max speaker volume (percent of max) the guard allows. */
    var volumeLimit: Int by int("volumeLimit", 40)
    /** Moving previews in the grids. */
    var previews: Boolean by bool("previews", true)
    /** Also animate clips that aren't saved, by streaming them (uses data). */
    var previewUnsaved: Boolean by bool("previewUnsaved", false)
    /** Full-size preview pictures for 4chan, taken from the files themselves: on Wi-Fi only, always, or never (see ChanFrames). */
    var chanSharp: String? by text("chanSharp")
    /** Make and play small preview copies of saved clips (see PreviewMaker). */
    var previewCopies: Boolean by bool("previewCopies", true)
    /** How many previews may play at the same time: 2, 4 or 6, or 0 for everything on screen. */
    var previewCount: Int by int("previewCount", 0, within = 0..6)
    /**
     * In the player, upright clips fill the whole screen (edges cropped). Off (the default): a
     * clip opens as a larger view over the grid, which stays visible around it.
     */
    var playerFill: Boolean by bool("playerFill", false)
    /** How long the buttons stay over a clip that has the screen to itself, in ms; 0 = they never leave by themselves. */
    var hideButtonsMs: Int by int("hideButtonsMs", 2_500, within = 0..10_000)
    /** Over such a clip: Android's own bars come and go with the buttons. Off = they stay away, and the buttons have a Back of their own. */
    var androidBar: Boolean by bool("androidBar", true)
    /** Over such a clip: the creator's name and the tags come with the buttons. Off = they are among the details. */
    var namesOnClip: Boolean by bool("namesOnClip", false)
    /** A blurred copy for sharing is made the quick way where it can be (see [OpeningSplice]). A trial: off unless switched on. */
    var quickBlur: Boolean by bool("quickBlur", false)
    /** Clip view: the details (size, site, description, qualities) are shown. Off = only name, tags and buttons. */
    var playerInfo: Boolean by bool("playerInfo", false)
    /** Online: three quick taps on a preview save it. A single tap then opens a moment later, once it is clear no more follow. */
    var tripleTapSave: Boolean by bool("tripleTapSave", true)
    /** Online (RedGifs): where a list ends, a few clips picked by what its own clips are of and what you like. */
    var endSuggestions: Boolean by bool("endSuggestions", true)
    /** Library layout: false = even grid, true = wall (each preview keeps its own shape). */
    var wall: Boolean by bool("wall", false)
    /** Previews per row (2..6). */
    var columns: Int by int("columns", 3, within = 2..6)
    /** Where a list's controls are: [ListLayout.ROWS], [ListLayout.ONE_ROW] or [ListLayout.TITLE]. */
    var controls: Int by int("controls", 1, within = 0..2)
    /** Where search is: [ListLayout.FIELD], [ListLayout.ICON] or [ListLayout.FLOATING]. */
    var searchAt: Int by int("searchAt", 1, within = 0..2)
    /** What the row of filters shows where the controls are rows: [ListLayout.FILTERS], [ListLayout.FULL_ROW] or [ListLayout.VIDEOS_FIRST]. */
    var filterRow: Int by int("filterRow", 0, within = 0..2)
    /** How a floating search behaves: [ListLayout.HIDES], [ListLayout.STAYS] or [ListLayout.CORNER]. */
    var floating: Int by int("floating", 0, within = 0..2)
    /** The first page of Settings: 0 the full list of switches, 1 a short one, 2 tiles. */
    var settingsFront: Int by int("settingsFront", 2, within = 0..2)
    /** The order of the Saved grid ([Sort] name); null = last saved first. */
    var sort: String? by text("sort")
    /** What Save does with an online clip: see SaveMode. Unset = just save. */
    var saveMode: String? by text("saveMode")
    /** Where a RedGifs video that could stay online goes: see SaveWhere. Unset = asked every time. */
    var saveWhere: String? by text("saveWhere")
    /** The category or collection chosen last when saving ("cat\nName" / "col\nID"). */
    var lastSaveTo: String? by text("lastSaveTo")
    /** How much of what is played from the sites is kept for replays, in MB ([StreamCache]). */
    var streamCacheMb: Int by int("streamCacheMb", StreamCache.DEFAULT_MB, 100..20_480)
    /** sex.com: fetch the original GIF instead of the smaller WebP. */
    var sexGif: Boolean by bool("sexGif", false)
    /** Selected design theme ID. */
    var theme: String? by text("theme")
    /** Where the page indicator was dragged to, in pixels from its usual place (bottom right). */
    var pillX: Float by float("pillX")
    var pillY: Float by float("pillY")

    // ---- navigation and coming back ----

    /** When the app was last left (epoch millis); "start in SFW mode" only counts after a real absence. */
    var lastLeftAt: Long by long("lastLeftAt")
    /** The clip at the top of the Saved grid when the app was left, to come back to. */
    var savedTop: String? by text("savedTop")
    /** Back goes to the tab you were on before; off = Back leaves the app from any tab. */
    var backToTabs: Boolean by bool("backToTabs", true)
    /** What the app opens on: "saved", "online" (the site used last) or "online:<site>". */
    var startView: String
        get() = sp.getString("startView", "saved") ?: "saved"
        set(v) = sp.edit { putString("startView", v) }
    /** The build whose "What's new" has been shown; 0 = none yet. */
    var lastSeenBuild: Int by int("lastSeenBuild", 0)

    // ---- Online tab ----

    /** The source last shown on the Online tab ([OnlineSource] name). */
    var onlineSource: String? by text("onlineSource")

    /** What was last opened on a source (subreddits, hashtags, searches), newest first. */
    fun recent(source: String): List<String> = sp.getString("recent.$source", "")!!.split('\n').filter { it.isNotBlank() }

    fun addRecent(source: String, query: String) {
        val q = query.trim().replace('\n', ' ')
        if (q.isEmpty()) return
        sp.edit { putString("recent.$source", (listOf(q) + recent(source).filter { !it.equals(q, ignoreCase = true) }).take(12).joinToString("\n")) }
    }

    fun setRecent(source: String, list: List<String>) = sp.edit { putString("recent.$source", list.take(12).joinToString("\n")) }

    /** How many days what was opened on the Online tab is kept (see [HistoryKeep]): 0 = not at all, -1 = until cleared. */
    var historyDays: Int by int("historyDays", HistoryKeep.ALWAYS)

    /** RedGifs: its still pictures are listed too. Off = videos only (the site's feeds mix both). */
    var redGifsPictures: Boolean by bool("redGifsPictures", false)

    /** Online: the shorter side a clip must have at least (0 = any), and whether each page shows its largest first. */
    var minSide: Int by int("minSide", 0)
    /** Upright clips only on the Online tab (1), the others only (2), or both (0). */
    private var onlineWay: Int by int("onlineWay", 0, within = 0..2)
    var onlineVertical: Boolean?
        get() = when (onlineWay) { 1 -> true; 2 -> false; else -> null }
        set(v) { onlineWay = when (v) { null -> 0; true -> 1; false -> 2 } }
    var largestFirst: Boolean by bool("largestFirst", false)
    /** Online lists leave out GIFs and still pictures, on every site. */
    var videosOnly: Boolean by bool("videosOnly", false)
    /** Online lists leave out what has been on screen before. */
    var unseenOnly: Boolean by bool("unseenOnly", false)

    /** sex.com's categories as last read ("number=name" a line) and when, so the list is there without asking each time. */
    var sexCategories: String? by text("sexCategories")
    var sexCategoriesAt: Long by long("sexCategoriesAt")

    /** When an update was handed to Android while the app was in front (epoch ms; 0 = not): the new version opens itself again then. */
    var reopenAfterUpdate: Long
        get() = sp.getLong("reopenAfterUpdate", 0)
        // Written at once: the app is closed by the update moments later.
        set(v) { sp.edit(commit = true) { putLong("reopenAfterUpdate", v) } }

    /** What was opened on the Online tab, newest first (see HistoryEntry). */
    var history: List<HistoryEntry>
        get() = sp.getString("history", "")!!.split('\n').mapNotNull { HistoryEntry.parse(it) }
        set(v) = sp.edit { putString("history", v.joinToString("\n") { it.line() }) }

    /** A move or export that hasn't finished: "kind\nfolder\nlabel" (see StorageJob); null = none. */
    var storageJob: String? by text("storageJob")

    /** Where and when plain copies were last exported to ("Movies/backup · 2026-11-28"); null = never. */
    var lastExport: String? by text("lastExport")

    /** What you follow on a site that has no following of its own (hashtags, searches, boards). Kept in the app, newest first. */
    fun follows(source: String): List<String> = sp.getString("follow.$source", "")!!.split('\n').filter { it.isNotBlank() }

    fun setFollows(source: String, list: List<String>) =
        sp.edit { putString("follow.$source", list.map { it.trim().replace('\n', ' ') }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(40).joinToString("\n")) }

    /**
     * The newest clips of each followed profile on a site when its list was last looked at (see [Creators.mark]),
     * by the profile's name in small letters. A profile that isn't in it hasn't been looked at since it was followed.
     */
    fun creatorSeen(source: String): Map<String, List<String>> = sp.getString("creatorSeen.$source", "")!!.split('\n').mapNotNull { line ->
        val name = line.substringBefore('\t').takeIf { it.isNotBlank() && '\t' in line } ?: return@mapNotNull null
        name to line.substringAfter('\t').split(',').filter { it.isNotBlank() }
    }.toMap()

    fun setCreatorSeen(source: String, seen: Map<String, List<String>>) =
        sp.edit { putString("creatorSeen.$source", seen.entries.joinToString("\n") { (name, ids) -> name + "\t" + ids.joinToString(",") { it.replace(',', ' ').replace('\n', ' ') } }) }

    /** Which kinds of content the Online tab shows (see ContentPrefs); gay and trans off unless you choose. */
    var contentPrefs: Set<String>
        get() = sp.getString("contentPrefs", null)?.split(',')?.filterTo(LinkedHashSet()) { it in ContentPrefs.ALL } ?: ContentPrefs.DEFAULT
        set(v) = sp.edit { putString("contentPrefs", v.filter { it in ContentPrefs.ALL }.joinToString(",")) }
    /** The "what do you want to see?" question has been answered (asked once: on first use, or after the update that brought it). */
    var contentPrefsAsked: Boolean by bool("contentPrefsAsked", false)

    /** Tags you follow. RedGifs has no such thing on the account, so the list lives in the app. */
    var followedTags: List<String>
        get() = sp.getString("followedTags", null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
        set(v) = sp.edit { putString("followedTags", v.map { it.trim().replace('\n', ' ') }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.joinToString("\n")) }
    /** The content filter was changed and your RedGifs account hasn't been told: it is, with the next sign-in. */
    var contentPrefsUnsent: Boolean by bool("contentPrefsUnsent", false)

    /** The tags you never want to see online, one a line (see [HiddenTags]). */
    var hiddenTags: List<String> by lines("hiddenTags")
    /** When RedGifs was last asked for its "Blocked tags" (epoch millis). */
    var hiddenTagsAt: Long by long("hiddenTagsAt")
    /** Since when RedGifs has said that none are left of those it had, which isn't believed at once (epoch millis); 0: it doesn't. */
    var hiddenTagsGone: Long by long("hiddenTagsGone")
    /** What the RedGifs account [account] held of them when both were last the same; null for another account, or before the first time. */
    fun hiddenTagsAgreed(account: String): List<String>? =
        sp.getString("hiddenTagsAgreed", null)?.split('\n')?.takeIf { it[0] == account }?.drop(1)?.filter { it.isNotBlank() }
    /** Both lists after a round with the account, in one go: the one without the other would look as if you had taken names off. */
    fun keepHiddenTags(list: List<String>, account: String, agreed: List<String>) =
        sp.edit { putString("hiddenTags", list.joinToString("\n")).putString("hiddenTagsAgreed", (listOf(account) + agreed).joinToString("\n")) }

    /** When the lists behind the search suggestions (every tag and niche on RedGifs) were last read (epoch millis). */
    var searchIndexAt: Long by long("searchIndexAt")

    // ---- Reddit: a client ID and the tokens from signing in ----

    /** Client ID of the "installed app" created at reddit.com/prefs/apps: the one entered here, else the one the build carries. */
    override var redditClientId: String?
        get() = sp.getString("redditClientId", null) ?: BuildConfig.REDDIT_CLIENT_ID.ifEmpty { null }
        set(v) = sp.edit { putString("redditClientId", v) }
    /** Short-lived access token (the user's, or an app-only one when not signed in). */
    override var redditAccess: String? by secret("redditAccess")
    /** When [redditAccess] stops working, epoch seconds. */
    override var redditAccessExp: Long by long("redditAccessExp")
    /** Lasting token from signing in; null = not signed in to Reddit. */
    override var redditRefresh: String? by secret("redditRefresh")
    override var redditUser: String? by text("redditUser")

    fun redditSignOut() {
        secrets["redditAccess"] = null; secrets["redditRefresh"] = null
        sp.edit { remove("redditAccessExp"); remove("redditUser") }
    }

    // ---- Elgiganten Cloud: where backups can go ----

    override var cloudAccess: String? by secret("cloudAccess")
    override var cloudAccessExp: Long by long("cloudAccessExp")
    override var cloudRefresh: String? by secret("cloudRefresh")
    override var cloudTokenUrl: String? by text("cloudTokenUrl")
    override var cloudUser: String? by secret("cloudUser")
    /** The file a backup is being written to; still set after the app was closed mid-backup, so what it left can be removed. */
    var backupWriting: String? by text("backupWriting")
    /** The backup or restore that is running or waiting to go on ([BackupJob.Job]); null = none. */
    var backupJob: String? by text("backupJob")
    /** How backups went ([BackupRecord]): the last that finished (whole or in part), the last that didn't, and the last restore. */
    var lastBackup: String? by text("lastBackup")
    var lastBackupFailed: String? by text("lastBackupFailed")
    var lastRestore: String? by text("lastRestore")
    /** The keys what goes to the cloud is encrypted with ([CloudCrypt.keys]), in hex; null = it isn't. The password itself is kept nowhere. */
    private var cloudKeys: String? by secret("cloudKeys")
    @Volatile private var cryptMade: CloudCrypt? = null
    var crypt: CloudCrypt?
        get() = cryptMade ?: cloudKeys?.let { k -> CloudCrypt.of(k.chunked(2).map { it.toInt(16).toByte() }.toByteArray()) }?.also { cryptMade = it }
        private set(v) { cryptMade = v }
    fun setCloudKeys(keys: ByteArray?) { cloudKeys = keys?.joinToString("") { "%02x".format(it) }; crypt = null }
    /** This phone's own name in the encrypted folder. */
    private var cloudPhoneSet: String? by text("cloudPhone")
    val cloudPhone: String get() = cloudPhoneSet ?: CloudLayout.newPhone().also { cloudPhoneSet = it }
    /** How many files and lists the cloud folder holds unencrypted beside [crypt], and whether they are being replaced ([encryptCloud]). */
    var cloudPlain: Int by int("cloudPlain", 0)
    var cloudEncrypting: Boolean by bool("cloudEncrypting", false)
    /** How many clips the last list in the cloud had, and whether lists wait because the library looks emptied since ([CloudLayout.looksEmptied]). */
    var cloudClips: Int by int("cloudClips", 0)
    var cloudHeld: Boolean by bool("cloudHeld", false)
    /** Where in Elgiganten Cloud backups go, under Archive. */
    private var cloudFolderSet: String? by text("cloudFolder")
    var cloudFolder: String
        get() = cloudFolderSet?.takeIf(ElgigantenCloud::isFolder) ?: ElgigantenCloud.FOLDER
        set(v) { cloudFolderSet = v }
    /** Backing up to Elgiganten Cloud as you save ([AutoUpload]): on when above 0 (up to 13.118 the days between backups), with files or links only, and over Wi-Fi only. This phone's own choice: not in a backup. */
    var autoBackupDays: Int by int("autoBackupDays", 0)
    var autoBackupFiles: Boolean by bool("autoBackupFiles", true)
    var autoBackupWifi: Boolean by bool("autoBackupWifi", true)
    /** Clips are kept in the cloud only: with backing up as you save on, each file leaves the phone once it is there ([Keep.Cloud]). */
    var cloudOnlyMode: Boolean by bool("cloudOnlyMode", false)
    /** What goes up by itself was paused; it goes on when you say so ([BackupJob.pause]). */
    var uploadsPaused: Boolean by bool("uploadsPaused", false)
    /** In the mode "In my cloud only", new likes and what is on RedGifs only are saved there by themselves ([CloudFill]). */
    var cloudAdd: Boolean by bool("cloudAdd", true)
    /** That mode is the one that was picked, also while signed out of the cloud, when it reads "Phone". */
    val cloudMode: Boolean get() = cloudOnlyMode && autoBackupDays > 0 && autoBackupFiles
    /** Likes that came meanwhile: they go there after signing in again. */
    var likesWaiting: List<String> by lines("likesWaiting")
    /** In the mode "Phone", collections and settings go to the cloud all the same: kept for when that mode is in use again. */
    var autoLists: Boolean by bool("autoLists", false)
    /** When the comparison was made that you have yet to answer ([Library.compared]); 0 = none. */
    var comparedAt: Long by long("comparedAt")
    /** Files went up that aren't noted as being there yet: the numbers are the least it can be. */
    var cloudLate: Boolean by bool("cloudLate", false)
    /** The RedGifs collection that every saved RedGifs clip goes into ([AutoCollect]); null = none. Its name, and a mark of the account it is on. */
    var autoCollect: String? by text("autoCollect")
    var autoCollectName: String? by text("autoCollectName")
    var autoCollectOf: String? by text("autoCollectOf")
    /** When it was chosen. */
    var autoCollectAt: Long by long("autoCollectAt")
    /** How far that has got ([CollectState]). */
    var collectState: String? by text("collectState")
    /** Files left the phone, or came back, since the last list went to the cloud. */
    var cloudListDue: Boolean by bool("cloudListDue", false)
    /** When it was last looked whether the files that are only in the cloud are still there. */
    var cloudOnlyChecked: Long by long("cloudOnlyChecked")
    /** Edited files go to the cloud as files even where their original and settings are enough to make them again. */
    var uploadEdits: Boolean by bool("uploadEdits", false)
    /** Where that has got to ([AutoState]). */
    var autoState: String? by text("autoState")

    // ---- updates through GitHub ----

    /** sex.com's session cookie, as its sign-in page in the app left it; null = not signed in there. */
    var sexCookie: String? by secret("sexCookie")
    /** Look for new releases in the background and install them when the app isn't in use. */
    var autoUpdate: Boolean by bool("autoUpdate", true)
    /** When GitHub was last asked for the latest release, epoch millis. */
    var lastUpdateCheck: Long by long("lastUpdateCheck")

    // ---- app lock ----

    /** Ask for the phone's own unlock (fingerprint, face, PIN, pattern, password) before showing the app. */
    var appLock: Boolean by bool("appLock", false)
    /** Lock again after the app has been out of sight this many seconds; 0 = straight away. */
    var appLockAfterSec: Int by int("appLockAfterSec", 0, within = 0..3600)

    companion object {
        /** Stands for the account in [hiddenTagsAgreed] when the sign-in doesn't name one. */
        internal const val NO_ACCOUNT = "?"

        /** What must never be stored readable: anything that lets someone act as you on a site. */
        // ("githubToken" stays in the list only so that one left with the settings by a very old version is moved, and then deleted above.)
        private val SECRET_NAMES = listOf("token", "redditAccess", "redditRefresh", "githubToken")
    }
}
