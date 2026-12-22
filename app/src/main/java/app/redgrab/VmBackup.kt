package app.redgrab

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// Backups from Settings: written to a file you pick, and restored from one. Part of MainViewModel, kept in a file of its own.

/** The name a new backup is offered under. */
fun backupName(withFiles: Boolean): String =
    "RedGrab backup " + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()) + (if (withFiles) " with files" else " links") + ".zip"

private fun MainViewModel.busy(): Boolean = when {
    backupStatus != null -> true
    storageStatus != null -> { say("Wait for the move or export to finish."); true }
    importStatus != null -> { say("Wait for the import to finish."); true }
    else -> false
}

/** Writes a backup to [uri] (a file you created): the list, and with [withFiles] every saved file. */
fun MainViewModel.makeBackup(uri: Uri, withFiles: Boolean) {
    if (busy()) return
    backupStatus = "Starting"
    viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        // Noted while it is written: if the app is closed before it is done, what it left can be found and removed.
        prefs.backupWriting = uri.toString()
        // Kept across a restart of the app, or it couldn't remove the file then.
        runCatching { app.contentResolver.takePersistableUriPermission(uri, KEEP) }
        val r = runCatching {
            (app.contentResolver.openOutputStream(uri, "wt") ?: error("The file can't be written")).use { out ->
                library.writeBackup(out, withFiles) { backupStatus = it }
            }
        }
        if (r.isSuccess) forgetWriting(uri)
        backupStatus = null
        r.onSuccess { b ->
            say("Backed up %,d clips".format(b.clips) + if (withFiles) ", %,d files (%s)".format(b.files, Format.size(b.bytes)) else "")
        }.onFailure {
            AppLog.e("Backup failed", it)
            // A backup cut short is no backup: the file is removed.
            if (deleteDoc(uri)) forgetWriting(uri)
            findBackupLeftovers()
            say("Backup failed: ${it.message}")
        }
    }
}

private const val KEEP = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION

private fun MainViewModel.forgetWriting(uri: Uri) {
    prefs.backupWriting = null
    runCatching { getApplication<Application>().contentResolver.releasePersistableUriPermission(uri, KEEP) }
}

private fun MainViewModel.deleteDoc(uri: Uri): Boolean =
    runCatching { android.provider.DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, uri) }
        .onFailure { AppLog.w("A backup file couldn't be deleted: ${it.javaClass.simpleName}") }.getOrDefault(false)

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

/** Reads the backup at [uri] and asks what to restore from it. */
fun MainViewModel.askRestore(uri: Uri) {
    if (busy()) return
    backupStatus = "Reading the backup"
    viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        val r = runCatching { (app.contentResolver.openInputStream(uri) ?: error("The file can't be read")).use { library.peekBackup(it) } }
        backupStatus = null
        r.onSuccess { d ->
            restoreAsk = MainViewModel.RestoreAsk(uri, d.clips.size, d.withFiles, d.made, d.localCols.size, d.values.keys.any { it in Backup.SETTINGS })
        }.onFailure { dropCloudTemp(); AppLog.w("Not restored: ${it.message}"); say("Not restored: ${it.message}") }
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
    backupStatus = "Starting"
    viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        // A backup from the cloud names its files: each is fetched from there straight into the save folder.
        val fetch: ((String, java.io.OutputStream) -> Unit)? = if (cloudTemp == null) null else { path, out -> cloud().download("${ElgigantenCloud.FILES}/$path", out) {} }
        val r = runCatching {
            library.restoreBackup({ app.contentResolver.openInputStream(ask.uri) ?: error("The file can't be read") }, parts, fetch) { backupStatus = it }
        }
        backupStatus = null
        dropCloudTemp()
        r.onSuccess { d ->
            say(listOfNotNull(
                "Restored %,d clips".format(d.clips),
                if (d.keptOnline > 0) "%,d to download".format(d.keptOnline) else null,
                if (d.files > 0) "%,d files".format(d.files) else null,
                if (d.collections > 0) "%,d collections".format(d.collections) else null,
            ).joinToString(" · "))
            if (Backup.Part.Settings in parts && ask.settings) restartAsk = true
        }.onFailure { AppLog.e("Restore failed", it); say("Restore failed: ${it.message}") }
    }
}

// ---- Elgiganten Cloud: the same backup, kept there ----

private fun MainViewModel.cloud() = ElgigantenCloud(prefs, RedGifsApi.clientFor("RedGrab/${BuildConfig.VERSION_NAME}"))

private fun MainViewModel.cloudFailed(what: String, e: Throwable) {
    if (e is CloudAuthException && e.message?.contains("again") == true) { cloudSignOut(quiet = true) }
    AppLog.e("${ElgigantenCloud.NAME}: $what failed", e.takeUnless { it is CloudAuthException })
    say("$what failed: ${e.message}")
}

/** Backs up to the cloud straight from the library: each file goes up as itself, ones already there are skipped. */
fun MainViewModel.cloudBackup(withFiles: Boolean) {
    if (busy()) return
    backupStatus = "Starting"
    viewModelScope.launch(Dispatchers.IO) {
        val r = runCatching { library.backupToCloud(cloud(), backupName(withFiles), withFiles) { backupStatus = it } }
        backupStatus = null
        r.onSuccess { b ->
            say("Backed up %,d clips to ${ElgigantenCloud.NAME}".format(b.clips) +
                if (withFiles) " · %,d files sent (%s) · %,d already there".format(b.sent, Format.size(b.sentBytes), b.there) else "")
        }.onFailure { cloudFailed("Backup", it) }
    }
}

// ---- What a backup cut short left on the phone ----

/** Files the cloud's backups and restores keep for a moment (13.113 wrote whole backups there before sending them). */
private fun MainViewModel.cloudLeftovers(): List<java.io.File> = getApplication<Application>().cacheDir.let { dir ->
    listOf("cloud-upload.zip", "cloud-restore.zip").map { java.io.File(dir, it) }.filter { it.exists() && it != cloudTemp }
}

/** Looks for what a backup or restore cut short left on the phone; shown in Settings with a way to remove it. */
fun MainViewModel.findBackupLeftovers() {
    if (backupStatus != null) return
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

/** Lists the backups in the cloud, to pick one to restore. */
fun MainViewModel.cloudPick() {
    if (busy()) return
    backupStatus = "Looking in ${ElgigantenCloud.NAME}"
    viewModelScope.launch(Dispatchers.IO) {
        val r = runCatching { cloud().list() }
        backupStatus = null
        r.onSuccess { files -> if (files.isEmpty()) say("No backups in ${ElgigantenCloud.NAME} yet.") else cloudFiles = files }
            .onFailure { cloudFailed("Listing", it) }
    }
}

fun MainViewModel.cloudPickDone() { cloudFiles = null }

/** Fetches [file] from the cloud and asks what to restore from it, as for a file on the phone. */
fun MainViewModel.cloudRestore(file: CloudFile) {
    cloudFiles = null
    if (busy()) return
    backupStatus = "Downloading"
    viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        dropCloudTemp()
        val temp = java.io.File(app.cacheDir, "cloud-restore.zip")
        val r = runCatching {
            var shown = -1L
            temp.outputStream().use { out ->
                cloud().download(file.name, out) { got ->
                    val pct = if (file.bytes > 0) got * 100 / file.bytes else -1
                    if (pct != shown) { shown = pct; backupStatus = if (pct >= 0) "Downloading $pct%" else "Downloading ${Format.size(got)}" }
                }
            }
        }
        backupStatus = null
        r.onSuccess { cloudTemp = temp; askRestore(android.net.Uri.fromFile(temp)) }
            .onFailure { temp.delete(); cloudFailed("Download", it) }
    }
}

/** Forgets the cloud sign-in on this phone. */
fun MainViewModel.cloudSignOut(quiet: Boolean = false) {
    cloud().signOut()
    cloudSignedIn = false
    if (!quiet) AppLog.i("Signed out of ${ElgigantenCloud.NAME}")
}
