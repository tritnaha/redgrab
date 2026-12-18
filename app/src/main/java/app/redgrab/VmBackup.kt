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
        val r = runCatching {
            (app.contentResolver.openOutputStream(uri, "wt") ?: error("The file can't be written")).use { out ->
                library.writeBackup(out, withFiles) { backupStatus = it }
            }
        }
        backupStatus = null
        r.onSuccess { b ->
            say("Backed up %,d clips".format(b.clips) + if (withFiles) ", %,d files (%s)".format(b.files, Format.size(b.bytes)) else "")
        }.onFailure {
            AppLog.e("Backup failed", it)
            // A backup cut short is no backup: the file is removed.
            runCatching { android.provider.DocumentsContract.deleteDocument(app.contentResolver, uri) }
            say("Backup failed: ${it.message}")
        }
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
        }.onFailure { AppLog.w("Not restored: ${it.message}"); say("Not restored: ${it.message}") }
    }
}

fun MainViewModel.cancelRestore() { restoreAsk = null }

/** Restores [parts] of the backup that was asked about. */
fun MainViewModel.restore(parts: Set<Backup.Part>) {
    val ask = restoreAsk ?: return
    restoreAsk = null
    if (parts.isEmpty() || busy()) return
    if (ask.withFiles && Backup.Part.Clips in parts && DownloadWorker.active) return say("Wait for the download to finish first.")
    backupStatus = "Starting"
    viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        val r = runCatching {
            library.restoreBackup({ app.contentResolver.openInputStream(ask.uri) ?: error("The file can't be read") }, parts) { backupStatus = it }
        }
        backupStatus = null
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
