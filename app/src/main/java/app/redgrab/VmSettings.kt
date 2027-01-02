package app.redgrab

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.UnknownHostException
import javax.net.ssl.SSLException

// Settings, layout, SFW mode and coming back to where you were. Part of MainViewModel, kept in a file of its own.

/**
 * With SFW mode on, the phone may be in someone else's hands: what would put clips outside the app (sharing, exporting,
 * a folder other apps can see) or show what was done (the log) asks for the phone's unlock first, as turning SFW off does.
 */
fun MainViewModel.whenItsYou(title: String, then: () -> Unit) { if (sfw) identityAsk = MainViewModel.IdentityAsk(title, then) else then() }

fun MainViewModel.changeSfw(v: Boolean) {
    prefs.sfw = v; sfw = v
    if (v) {
        player = null
        // Nothing to go back to either: a remembered clip view would open again without the unlock that turning SFW off asks for.
        returnStack = emptyList()
        onlinePicked = emptySet()
        disliking = null; correcting = null; hidingShown = null; stopJudging()
        // Drop what was loaded online so no thumbnails stay in memory or on screen, and no list of them on the phone.
        pageCache.clear()
        discoverJob?.cancel()
        gate.reset()
        discover = DiscoverState(feed = discover.feed, order = discover.order)
    } else if (dislikes.kinds.isNotEmpty()) relearn()
    AppLog.i("SFW mode ${if (v) "on" else "off"}")
}

fun MainViewModel.changeSfwOnStart(v: Boolean) { prefs.sfwOnStart = v; sfwOnStart = v }

fun MainViewModel.changeBackToTabs(v: Boolean) { prefs.backToTabs = v; backToTabs = v }

fun MainViewModel.changeStartView(v: String) { prefs.startView = v; startView = v }

fun MainViewModel.changeMobileData(v: Boolean) { prefs.syncWifiOnly = !v; mobileData = v; SyncWorker.schedule(getApplication()); AutoUpload.more(getApplication()) }

fun MainViewModel.changeVolumeGuard(v: Boolean) { prefs.volumeGuard = v; volumeGuard = v }

fun MainViewModel.changeVolumeLimit(v: Int) { prefs.volumeLimit = v; volumeLimit = v }

fun MainViewModel.changeTheme(id: String) { prefs.theme = id; themeId = id }

fun MainViewModel.changeWall(v: Boolean) { prefs.wall = v; wall = v }
fun MainViewModel.changeControls(v: Int) { prefs.controls = v; controls = v }
fun MainViewModel.changeSearchAt(v: Int) { prefs.searchAt = v; searchAt = v }
fun MainViewModel.changeLayout(l: ListLayout) { changeControls(l.controls); changeSearchAt(l.searchAt) }
fun MainViewModel.changeFilterRow(v: Int) { prefs.filterRow = v; filterRow = v }
fun MainViewModel.changeFloating(v: Int) { prefs.floating = v; floating = v }
fun MainViewModel.changeSettingsFront(v: Int) { prefs.settingsFront = v; settingsFront = v }

fun MainViewModel.changePreviews(v: Boolean) { prefs.previews = v; previews = v }

fun MainViewModel.changePreviewUnsaved(v: Boolean) { prefs.previewUnsaved = v; previewUnsaved = v }

fun MainViewModel.changePreviewCount(v: Int) { prefs.previewCount = v; previewCount = prefs.previewCount }

fun MainViewModel.changePreviewCopies(v: Boolean) { prefs.previewCopies = v; previewCopies = v; if (!v) PreviewMaker.cancel() }

fun MainViewModel.measurePreviewCopies() { viewModelScope.launch(Dispatchers.IO) { previewCopyBytes = library.previewBytes() } }

fun MainViewModel.makeAllPreviewCopies() { viewModelScope.launch(Dispatchers.Default) { PreviewMaker.requestAll(getApplication<Application>()) } }

fun MainViewModel.clearPreviewCopies() { PreviewMaker.cancel(); viewModelScope.launch(Dispatchers.IO) { library.clearPreviews(); previewCopyBytes = 0 } }

fun MainViewModel.changeColumns(v: Int) { prefs.columns = v; columns = prefs.columns }

fun MainViewModel.setFolder(uri: Uri) {
    // A running download writes to the folder it started with; switching under it would split the files.
    if (DownloadWorker.active) { say("Pause the download before changing the save folder."); return }
    if (storageStatus != null) { say("Wait for the move or export to finish."); return }
    val ctx = getApplication<Application>()
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    runCatching { ctx.contentResolver.takePersistableUriPermission(uri, flags) }
        .onFailure { AppLog.e("Could not keep folder permission", it) }
    prefs.folderUri = uri
    prefs.folderLabel = labelFor(uri)
    privateStorage = PrivateDocs.isPrivate(uri)
    AppLog.i("Save folder set: ${AppLog.name(prefs.folderLabel)}")
    refreshFolderInfo()
    rescanFolder()
    // Keep clips out of the phone's Gallery by default; can be switched off in Settings.
    changeHiddenFromGallery(true)
}

/** Creates a subfolder (a leading dot makes it hidden) inside the current folder and switches to it. */
fun MainViewModel.createSubfolder(name: String) {
    val clean = name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
    if (clean.isEmpty() || clean == "." || clean == "..") return say("Enter a folder name.")
    if (DownloadWorker.active) return say("Pause the download before changing the save folder.")
    viewModelScope.launch {
        val created = withContext(Dispatchers.IO) {
            runCatching {
                val parent = library.folder() ?: error("Choose a folder first")
                parent.findFile(clean)?.takeIf { it.isDirectory } ?: parent.createDirectory(clean)
                    ?: error("The folder could not be created")
            }
        }
        created.onSuccess { dir ->
            prefs.folderUri = dir.uri
            prefs.folderLabel = (prefs.folderLabel ?: "") + "/" + clean
            AppLog.i("Created and switched to subfolder: ${AppLog.name(prefs.folderLabel)}")
            refreshFolderInfo()
            rescanFolder()
            changeHiddenFromGallery(true)
            say("Now saving to “$clean”")
        }.onFailure { e ->
            AppLog.e("Create subfolder failed", e)
            say("Couldn't create folder: ${e.message}")
        }
    }
}

fun MainViewModel.changeHiddenFromGallery(hide: Boolean) {
    viewModelScope.launch(Dispatchers.IO) {
        val folder = library.folder() ?: return@launch say("Choose a folder first.")
        runCatching {
            val existing = folder.findFile(".nomedia")
            if (hide && existing == null) folder.createFile("application/octet-stream", ".nomedia")
            if (!hide) existing?.delete()
        }.onFailure { AppLog.e("Changing .nomedia failed", it) }
        hiddenFromGallery = folder.findFile(".nomedia") != null
        AppLog.i("Hide from Gallery: $hiddenFromGallery")
    }
}

fun MainViewModel.changeIncludeCollections(v: Boolean) {
    val on = v && !prefs.includeCollections
    prefs.includeCollections = v; includeCollections = v
    // What is in them isn't known until they are read.
    if (on && signedIn) refresh(quiet = true)
}

fun MainViewModel.changeAppLock(v: Boolean) { prefs.appLock = v; appLock = v; AppLog.i(if (v) "App lock on" else "App lock off") }

fun MainViewModel.changeAppLockAfter(sec: Int) { prefs.appLockAfterSec = sec; appLockAfterSec = prefs.appLockAfterSec }

fun MainViewModel.changeRefreshOnStart(v: Boolean) { prefs.refreshOnStart = v; refreshOnStart = v }

fun MainViewModel.changeStartSyncHours(v: Int) { prefs.startSyncHours = v; startSyncHours = prefs.startSyncHours }

fun MainViewModel.signOut() {
    prefs.signOut()
    android.webkit.CookieManager.getInstance().removeAllCookies(null)
    android.webkit.WebStorage.getInstance().deleteAllData()
    signedIn = false
    pageCache.clear()
    AppLog.i("Signed out")
}

/** Looks at the save folder now: a clip whose file is gone counts as not saved from here on. */
fun MainViewModel.checkSavedFiles() {
    if (storageStatus != null) return say("Wait for the move or export to finish.")
    viewModelScope.launch(Dispatchers.IO) {
        val before = library.state.value.qualities.keys
        val read = runCatching { library.rescan() }.getOrDefault(false)
        val gone = (before - library.state.value.qualities.keys).size
        say(when {
            !read -> "Can't read the save folder."
            gone == 0 -> "Every saved file is there."
            gone == 1 -> "1 clip is no longer on this phone"
            else -> "%,d clips are no longer on this phone".format(gone)
        })
    }
}

fun MainViewModel.dismissCrash() { lastCrash = null }

/**
 * Housekeeping after the folder may have changed. Listing the whole save folder is slow with
 * many files, so on an ordinary start ([force] off) it is skipped when it was done in the last
 * twelve hours: the app's own record of what it saved is used meanwhile.
 */
internal fun MainViewModel.rescanFolder(force: Boolean = true) = viewModelScope.launch(Dispatchers.IO) {
    val due = force || System.currentTimeMillis() - prefs.lastFolderScan !in 0..12 * 3_600_000L
    if (due) runCatching { library.rescan() }.onFailure { AppLog.e("Folder scan failed", it) }
    runCatching { library.cleanPartials() }
    refreshPartialInfo()
    runCatching { library.adoptImported() }
    runCatching { library.backfillThumbs() }
    // Every saved clip gets its small preview copy without being asked for (they are made in the background, one at a time).
    if (prefs.previewCopies) runCatching { PreviewMaker.requestAll(getApplication<Application>()) }
}

/** Moves the GIFs and videos of a folder you picked into RedGrab and lists them as "Imported". */
fun MainViewModel.importFolder(uri: Uri) {
    if (importStatus != null) return
    if (storageStatus != null) return say("Wait for the move or export to finish.")
    if (!hasFolder) return say("Choose a save folder first.")
    importStatus = "Starting"
    viewModelScope.launch(Dispatchers.IO) {
        val r = runCatching { library.importFolder(uri) { importStatus = it } }
        importStatus = null
        r.onSuccess { (moved, failed) ->
            say("Imported %,d file(s)".format(moved) + if (failed > 0) ". %,d couldn't be moved (see the log).".format(failed) else "")
        }.onFailure { AppLog.e("Import failed", it); say("Import failed: ${it.message}") }
    }
}

fun MainViewModel.markAllSeen() { viewModelScope.launch(Dispatchers.IO) { library.markAllSeen() } }

internal fun MainViewModel.refreshFolderInfo() {
    hasFolder = prefs.folderUri != null
    folderLabel = prefs.folderLabel
    viewModelScope.launch(Dispatchers.IO) {
        val f = library.folder()
        if (prefs.folderUri != null && f == null) {
            AppLog.w("Save folder is no longer accessible: ${AppLog.name(prefs.folderLabel)}")
            say("Can't access the save folder any more. Choose it again in Settings.")
        }
        hiddenFromGallery = f?.findFile(".nomedia") != null
    }
}

internal fun MainViewModel.labelFor(uri: Uri): String = runCatching {
    val id = if (DocumentsContract.isDocumentUri(getApplication(), uri)) DocumentsContract.getDocumentId(uri)
    else DocumentsContract.getTreeDocumentId(uri)
    val (vol, path) = id.split(":", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
    val volName = if (vol == "primary") "Internal storage" else vol
    if (path.isEmpty()) volName else "$volName/$path"
}.getOrElse { DocumentFile.fromTreeUri(getApplication(), uri)?.name ?: uri.toString() }

internal fun MainViewModel.say(msg: String, action: String? = null, millis: Long? = null, clip: String? = null, onAction: (() -> Unit)? = null) { _messages.trySend(Message(msg, action, onAction, millis, clip)) }
fun MainViewModel.changeSexGif(v: Boolean) { prefs.sexGif = v; sexGif = v }

internal fun MainViewModel.friendly(e: Throwable, source: OnlineSource = OnlineSource.RedGifs): String = when (e) {
    is AuthException -> "Your RedGifs session expired. Tap Renew to sign in again."
    is VerificationRequiredException -> "RedGifs wants a quick human check before continuing."
    is RedditAuthException -> e.message ?: "Reddit sign-in failed."
    is SiteBlockedException -> e.message ?: "${source.label} is blocking the app."
    is NoTasteException -> e.message ?: "Nothing to go on yet."
    is UnknownHostException -> "No internet connection."
    is SSLException -> "Secure connection failed. A network filter may be blocking ${source.label}."
    is HttpException -> when {
        e.code == 404 && source != OnlineSource.RedGifs -> "Not found on ${source.label}."
        e.code == 403 && source == OnlineSource.Reddit -> "Reddit won't show this (HTTP 403)."
        else -> "${source.label} returned an error (HTTP ${e.code}). See Log."
    }
    else -> "Sync failed: ${e.message ?: e.javaClass.simpleName}"
}

/** Points the save folder at the app's own storage. */
internal fun MainViewModel.usePrivateStorage() {
    prefs.folderUri = PrivateDocs.TREE
    prefs.folderLabel = "Inside the app"
    privateStorage = true
    refreshFolderInfo()
}

/**
 * "Keep clips inside the app": moves everything from the save folder (or, already inside, from
 * another folder of RedGrab clips: [from]) into the app's own storage in one go, then uses that
 * from now on. It runs in the background (see StorageJob): closing the app doesn't stop it.
 */
fun MainViewModel.moveIntoApp(from: Uri? = null) {
    if (storageStatus != null || (privateStorage && from == null)) return
    if (DownloadWorker.active || importStatus != null) return say("Wait for the download or import to finish first.")
    if (prefs.backupJob != null) return say("Wait for the backup or restore to finish first.")
    val source = from ?: prefs.folderUri
    if (source == null) { usePrivateStorage(); rescanFolder(force = true); return }
    if (PrivateDocs.isPrivate(source)) return
    val app = getApplication<Application>()
    if (from != null) runCatching { app.contentResolver.takePersistableUriPermission(from, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
    viewModelScope.launch(Dispatchers.IO) {
        // The folder has to be there and readable; an unreachable one is not an empty one.
        if (from == null && library.folder() == null) return@launch say("Can't reach the save folder. Nothing was changed.")
        StorageJob.start(app, StorageJob.IN, source)
    }
}

/** Copies every saved file into [to] as ordinary files. The folder gets a marker that keeps galleries from showing them. */
fun MainViewModel.exportAll(to: Uri) = startStorage(StorageJob.EXPORT, to)

/** "Use a visible folder": everything is copied out to [to] and checked, [to] becomes the save folder, and the copies inside the app are removed. */
fun MainViewModel.moveOutOfApp(to: Uri) { if (privateStorage) startStorage(StorageJob.OUT, to) }

private fun MainViewModel.startStorage(kind: String, to: Uri) {
    if (storageStatus != null) return
    if (DownloadWorker.active || importStatus != null) return say("Wait for the download or import to finish first.")
    if (prefs.backupJob != null) return say("Wait for the backup or restore to finish first.")
    val app = getApplication<Application>()
    runCatching { app.contentResolver.takePersistableUriPermission(to, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
    StorageJob.start(app, kind, to, labelFor(to))
}

/** A move or export ended (possibly while the app was closed): show what it said and pick up where the clips are now. */
internal fun MainViewModel.storageFinished(message: String) {
    privateStorage = PrivateDocs.isPrivate(prefs.folderUri)
    lastExport = prefs.lastExport
    refreshFolderInfo()
    rescanFolder(force = true)
    say(message)
}

/** The order of the Saved grid; remembered. */
fun MainViewModel.changeSort(o: Sort) { prefs.sort = o.name; adv = adv.copy(sort = o) }

