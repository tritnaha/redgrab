package app.redgrab

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// Backups from Settings: what is asked and shown. The work itself runs in the background (BackupJob). Part of MainViewModel, kept in a file of its own.

/** The name a new backup gets: with the time to the second, so that one never takes the place of another. */
fun backupName(withFiles: Boolean, at: Long = System.currentTimeMillis()): String =
    "RedGrab backup " + java.text.SimpleDateFormat("yyyy-MM-dd HHmmss", java.util.Locale.ROOT).format(java.util.Date(at)) + (if (withFiles) " with files" else " links") + ".zip"

internal fun MainViewModel.busy(): Boolean = when {
    backupStatus != null && !backupAuto -> true
    storageStatus != null -> { say("Wait for the move or export to finish."); true }
    importStatus != null -> { say("Wait for the import to finish."); true }
    else -> false
}

internal fun MainViewModel.readRunning() { BackupJob.current(prefs).let { backupRuns = it != null; backupAuto = it?.auto == true; backupPaused = it?.paused == true; backupPausable = it?.pausable == true }; uploadsPaused = prefs.uploadsPaused
    // (One that 13.127 or earlier left half way didn't note that.)
    cloudLate = prefs.cloudLate || BackupJob.current(prefs)?.let { it.kind == BackupJob.Kind.Cloud && it.withFiles && it.sent > 0 } == true }

/** What is stored about backups, read again for the screen. */
internal fun MainViewModel.readBackups() {
    cloudSignedIn = prefs.cloudRefresh != null
    cloudEncrypted = prefs.crypt != null; cloudPlain = prefs.cloudPlain; cloudEncrypting = prefs.cloudEncrypting
    readRunning()
    readKeep()
    lastBackup = BackupRecord.fromJson(prefs.lastBackup)
    lastBackupFailed = BackupRecord.fromJson(prefs.lastBackupFailed)
    lastRestore = BackupRecord.fromJson(prefs.lastRestore)
}

internal fun MainViewModel.backupFinished(d: BackupJob.Done) {
    readBackups()
    findBackupLeftovers()
    if (d.message.isNotEmpty()) say(d.message)
    if (d.restart) restartAsk = true
    // A restore may have brought hidden tags. (Dislikes say so themselves.)
    takeHiddenTags()
}

internal fun MainViewModel.startJob(job: BackupJob.Job) {
    if (!BackupJob.start(getApplication(), job)) return say("A backup or restore is running.")
    backupStatus = BackupJob.status.value
    readRunning()
}

/** Stops the backup or restore that runs or waits. */
fun MainViewModel.stopBackup() = BackupJob.stop(getApplication())

/** Writes a backup to [uri] (a file you created): the list, and with [withFiles] every saved file. */
fun MainViewModel.makeBackup(uri: Uri, withFiles: Boolean) {
    if (busy()) return
    // Noted while it is written: if it never finishes, what it left can be found and removed.
    prefs.backupWriting = uri.toString()
    // Kept across a restart of the app, or it couldn't go on, or remove the file, then.
    runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, BackupJob.GRANT) }
    startJob(BackupJob.Job(System.currentTimeMillis(), BackupJob.Kind.File, withFiles, uri = uri.toString()))
}

private fun MainViewModel.forgetWriting(uri: Uri) {
    prefs.backupWriting = null
    runCatching { getApplication<Application>().contentResolver.releasePersistableUriPermission(uri, BackupJob.GRANT) }
}

private fun MainViewModel.deleteDoc(uri: Uri): Boolean = BackupJob.deleteDoc(getApplication(), uri)

/** Looks at the file at [uri] and, when it is a backup of this app (whole or cut short), asks whether to delete it. */
fun MainViewModel.askDeleteBackup(uri: Uri) {
    if (busy()) return
    viewModelScope.launch(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val r = runCatching {
            val (name, bytes) = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() to c.getLong(1) else null } ?: error("The file can't be read")
            val ours = name.startsWith("RedGrab backup ") || runCatching { resolver.openInputStream(uri)!!.use { library.peekBackup(it) } }.isSuccess
            require(ours) { "Not a RedGrab backup" }
            val whole = runCatching {
                resolver.openFileDescriptor(uri, "r")!!.use { fd ->
                    java.io.FileInputStream(fd.fileDescriptor).use { f ->
                        f.channel.position((f.channel.size() - 22).coerceAtLeast(0))
                        Backup.closed(f.readNBytes(22))
                    }
                }
            }.getOrNull()
            MainViewModel.BackupFile(uri, name, bytes, whole)
        }
        r.onSuccess { deleteAsk = it }.onFailure { say("Not deleted: ${it.message}") }
    }
}

fun MainViewModel.cancelDeleteBackup() { deleteAsk = null }

/** Deletes the backup file that was asked about. */
fun MainViewModel.deleteBackup() {
    val f = deleteAsk ?: return
    deleteAsk = null
    if (busy()) return
    viewModelScope.launch(Dispatchers.IO) {
        if (deleteDoc(f.uri)) {
            if (prefs.backupWriting == f.uri.toString()) forgetWriting(f.uri)
            AppLog.i("Deleted a backup file: ${Format.size(f.bytes)}")
            say("Deleted ${Format.size(f.bytes)}")
        } else say("Couldn't delete it. Delete it in the Files app.")
        findBackupLeftovers()
    }
}

/** Reads the backup at [uri] and asks what to restore from it. [cloudIn]: the cloud folder it came from, [sealed]: encrypted there. */
fun MainViewModel.askRestore(uri: Uri, cloudIn: String? = null, sealed: Boolean = false) {
    if (busy()) return
    backupStatus = "Reading the backup"
    viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        fun open() = app.contentResolver.openInputStream(uri) ?: error("The file can't be read")
        val r = runCatching {
            val d = open().use { library.peekBackup(it) }
            // Of a backup in the cloud, whether its files are still there.
            val lines = if (cloudIn != null && d.withFiles) open().use { cloudFilesOf(it) } else emptyList()
            val (missing, newer) = if (cloudIn == null) emptyList<BackupFileLine>() to emptyList() else CloudSender(cloud(cloudIn, sealed)).compare(lines)
            MainViewModel.RestoreAsk(uri, d.clips.size, d.withFiles, d.made, d.localCols.size, d.values.keys.any { it in Backup.SETTINGS },
                cloudIn, lines.size, missing.size, newer.size, sealed)
        }
        backupStatus = null
        r.onSuccess { restoreAsk = it }.onFailure { dropCloudTemp(); AppLog.w("Not restored: ${it.message}"); say("Not restored: ${it.message}") }
    }
}

fun MainViewModel.cancelRestore() { restoreAsk = null; dropCloudTemp() }

private fun MainViewModel.dropCloudTemp() { cloudTemp?.delete(); cloudTemp = null }

/** Restores [parts] of the backup that was asked about. */
fun MainViewModel.restore(parts: Set<Backup.Part>) {
    val ask = restoreAsk ?: return
    restoreAsk = null
    if (parts.isEmpty() || busy()) return dropCloudTemp()
    if (ask.withFiles && Backup.Part.Clips in parts && DownloadWorker.active) { dropCloudTemp(); return say("Wait for the download to finish first.") }
    // Kept across a restart of the app, or it couldn't go on then. (Not for a list fetched from the cloud: that is the app's own.)
    val temp = cloudTemp
    if (temp == null) runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(ask.uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    cloudTemp = null
    startJob(BackupJob.Job(System.currentTimeMillis(), BackupJob.Kind.Restore, ask.withFiles, uri = if (temp == null) ask.uri.toString() else "",
        folder = ask.cloud, parts = parts, temp = temp?.path, sealed = ask.sealed))
}

// ---- Elgiganten Cloud: the same backup, kept there ----

private fun MainViewModel.cloud(folder: String = prefs.cloudFolder, encrypted: Boolean = true) = BackupJob.cloud(prefs, folder, encrypted)

/** A sign-in that ran out is forgotten, so Settings offers to sign in. */
private fun MainViewModel.signedOut(e: Throwable) { if (e is CloudAuthException && e.message?.contains("again") == true) cloudSignOut(quiet = true) }

private fun MainViewModel.cloudFailed(what: String, e: Throwable) {
    signedOut(e)
    AppLog.e("${ElgigantenCloud.NAME}: $what failed", e.takeUnless { it is CloudAuthException })
    say("$what failed: ${e.message}")
}

/** Backs up to the cloud straight from the library: each file goes up as itself, ones already there are skipped, unless [again]. [wifi]: over Wi-Fi only. */
fun MainViewModel.cloudBackup(withFiles: Boolean, wifi: Boolean = false, again: Boolean = false) {
    if (busy()) return
    startJob(BackupJob.Job(System.currentTimeMillis(), BackupJob.Kind.Cloud, withFiles, name = backupName(withFiles), folder = prefs.cloudFolder, wifi = wifi, again = again))
}

/** Works out what a backup with files would send, for the question before it. */
fun MainViewModel.measureCloudNeed() {
    cloudNeed = null
    if (!cloudSignedIn) return
    viewModelScope.launch(Dispatchers.IO) {
        cloudNeed = runCatching { library.cloudNeed(cloud()) }.getOrElse {
            AppLog.w("${ElgigantenCloud.NAME}: what is to be sent isn't known: ${it.message}")
            // Everything, then: the most it can be.
            library.state.value.bytes
        }
    }
}

/** What runs with the settings as they were ends; what is due with the new ones starts, at once and not after an earlier failure's pause. */
internal fun MainViewModel.autoChanged() {
    val app = getApplication<Application>()
    readKeep()
    BackupJob.dropAuto(app)
    AutoUpload.note(prefs) { it.copy(retryAt = 0, holdUntil = 0, fails = 0) }
    AutoUpload.schedule(app)
    AutoUpload.changed(app, 0)
    if (!AutoUpload.on(prefs) || !prefs.autoBackupFiles) viewModelScope.launch(Dispatchers.IO) { library.lookAtCloud() }
}

/** Lists only, in the mode [Keep.Phone]: with files it would be another mode, which is picked as such. */
fun MainViewModel.changeAutoLists(v: Boolean) { prefs.autoLists = v; prefs.autoBackupFiles = !v; autoBackupFiles = !v; prefs.autoBackupDays = if (v) 1 else 0; autoBackup = v; autoChanged() }
fun MainViewModel.changeUploadEdits(v: Boolean) { prefs.uploadEdits = v; uploadEdits = v; autoChanged() }
fun MainViewModel.changeAutoBackupWifi(v: Boolean) { prefs.autoBackupWifi = v; autoBackupWifi = v; autoChanged() }

// ---- What a backup cut short left on the phone ----

/** Files the cloud's backups and restores keep for a moment (13.113 wrote whole backups there before sending them). */
private fun MainViewModel.cloudLeftovers(): List<java.io.File> = getApplication<Application>().cacheDir.let { dir ->
    listOf("cloud-upload.zip", "cloud-restore.zip").map { java.io.File(dir, it) }.filter { it.exists() && it != cloudTemp }
}

/** Looks for what a backup or restore cut short left on the phone; shown in Settings with a way to remove it. */
fun MainViewModel.findBackupLeftovers() {
    if (backupStatus != null || prefs.backupJob != null) return
    viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        val files = cloudLeftovers()
        var bytes = files.sumOf { it.length() }
        var found = files.isNotEmpty()
        prefs.backupWriting?.let { u ->
            val size = runCatching {
                app.contentResolver.query(Uri.parse(u), arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            }.getOrNull()
            if (size == null) prefs.backupWriting = null else { found = true; bytes += size }
        }
        if (backupStatus == null) backupLeftover = if (found) bytes else null
    }
}

/** Removes what a backup or restore cut short left on the phone. */
fun MainViewModel.clearBackupLeftovers() {
    if (busy()) return
    val freed = backupLeftover ?: return
    backupLeftover = null
    viewModelScope.launch(Dispatchers.IO) {
        var gone = cloudLeftovers().all { it.delete() }
        prefs.backupWriting?.let { u -> if (deleteDoc(Uri.parse(u))) forgetWriting(Uri.parse(u)) else gone = false }
        if (gone) {
            AppLog.i("Removed what a backup cut short left: ${Format.size(freed)}")
            say("Removed ${Format.size(freed)}")
        } else say("Couldn't remove all of it. Use Delete file.")
        findBackupLeftovers()
    }
}

/** Opens the cloud's folders at [path] (under Archive): to choose where backups go, or with [restore] a backup in one. */
fun MainViewModel.cloudOpen(restore: Boolean, path: String = prefs.cloudFolder) {
    val at = MainViewModel.CloudBrowse(restore, path)
    cloudBrowse = at
    viewModelScope.launch(Dispatchers.IO) {
        val r = runCatching { cloud().browse(path) }
        // Closed or gone elsewhere meanwhile.
        if (cloudBrowse != at) return@launch
        r.onSuccess { c -> cloudBrowse = at.copy(content = c ?: CloudFolder(emptyList(), emptyList())) }
            .onFailure { cloudBrowse = at.copy(error = it.message ?: "Couldn't be read"); signedOut(it) }
    }
}

fun MainViewModel.cloudClose() { cloudBrowse = null }

/** Makes a folder called [name] in the one on screen and opens it. */
fun MainViewModel.cloudNewFolder(name: String) {
    val at = cloudBrowse ?: return
    if (!ElgigantenCloud.isFolderName(name)) return say("A folder can't be called that.")
    val path = if (at.path.isEmpty()) name else "${at.path}/$name"
    cloudBrowse = at.copy(content = null)
    viewModelScope.launch(Dispatchers.IO) {
        runCatching { cloud().makeFolder(path) }
            .onSuccess { if (cloudBrowse != null) cloudOpen(at.restore, path) }
            .onFailure { cloudBrowse = at; cloudFailed("New folder", it) }
    }
}

/** Backups go to the folder on screen from now on. Those made before stay where they are. */
fun MainViewModel.cloudUseFolder() {
    val at = cloudBrowse ?: return
    if (!ElgigantenCloud.isFolder(at.path)) return
    if (prefs.crypt == null) return useFolder(at.path, 0)
    cloudBrowse = at.copy(content = null)
    viewModelScope.launch(Dispatchers.IO) {
        runCatching { if (cloud(at.path).opens() == false) null else cloud(at.path, encrypted = false).let { c -> c.tree().count { Backup.target(Backup.FILES + it.first) != null } + c.list().size } }
            .onSuccess { n -> if (cloudBrowse?.path == at.path) { if (n == null) { cloudBrowse = null; askCloudPassword(at.path, use = true) } else useFolder(at.path, n) } }
            .onFailure { cloudBrowse = at; cloudFailed("Choosing the folder", it) }
    }
}

/** [plain]: what is there unencrypted, when a password is set. It is replaced only when you say so. */
internal fun MainViewModel.useFolder(path: String, plain: Int) {
    prefs.cloudFolder = path
    prefs.cloudPlain = plain; prefs.cloudEncrypting = false
    // Another folder's last backup says nothing about this one.
    prefs.cloudClips = 0; prefs.cloudLate = false
    dropCompared()
    readBackups()
    cloudFolder = path
    cloudBrowse = null
    autoChanged()
}

/** Fetches [file] from the cloud and asks what to restore from it, as for a file on the phone. */
fun MainViewModel.cloudRestore(file: CloudFile) {
    val from = cloudBrowse?.path ?: prefs.cloudFolder
    val sealed = CloudLayout.snapshotAt(file.name) != null
    cloudBrowse = null
    if (busy()) return
    backupStatus = "Downloading"
    viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        dropCloudTemp()
        val temp = java.io.File(app.cacheDir, "cloud-restore.zip")
        val r = runCatching {
            var shown = -1L
            temp.outputStream().use { out ->
                cloud(from, sealed).download(file.name, out) { got ->
                    val pct = if (file.bytes > 0) got * 100 / file.bytes else -1
                    if (pct != shown) { shown = pct; backupStatus = if (pct >= 0) "Downloading $pct%" else "Downloading ${Format.size(got)}" }
                }
            }
            // (Encrypted, a damaged one doesn't open.)
            if (!sealed && file.md5 != null && temp.inputStream().use { ElgigantenCloud.md5(it) } != file.md5) throw java.io.IOException("it didn't arrive whole")
        }
        backupStatus = null
        r.onSuccess { cloudTemp = temp; askRestore(android.net.Uri.fromFile(temp), from, sealed) }
            .onFailure { temp.delete(); cloudFailed("Download", it) }
    }
}

/** Forgets the cloud sign-in on this phone. */
fun MainViewModel.cloudSignOut(quiet: Boolean = false) {
    cloud().signOut()
    cloudSignedIn = false
    autoChanged()
    if (!quiet) AppLog.i("Signed out of ${ElgigantenCloud.NAME}")
}
