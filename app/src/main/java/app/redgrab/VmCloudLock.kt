package app.redgrab

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// The password what goes to the cloud is encrypted with: set, typed on another phone, checked. Part of MainViewModel, kept in a file of its own.

/** The question about the password of [folder]. [use]: backups go there from then on. [plain]: how many files and lists are there unencrypted, and their [bytes]. */
data class CloudLock(val folder: String, val step: Step = Step.Looking, val plain: Int = 0, val bytes: Long = 0, val busy: Boolean = false, val error: String? = null, val use: Boolean = false) {
    enum class Step { Looking, New, Type, Check }

    companion object {
        const val SHORTEST = 10
        /** What is wrong with a new password; null when nothing is. A space at an end can't be seen and would never be found again. */
        fun wrong(password: String): String? = when {
            password.length < SHORTEST -> "At least $SHORTEST characters."
            password != password.trim() -> "No space at the start or end."
            else -> null
        }
    }
}

private fun MainViewModel.countPlain(folder: String): Pair<Int, Long> = BackupJob.cloud(prefs, folder, encrypted = false).let { c ->
    val all = c.tree().filter { Backup.target(Backup.FILES + it.first) != null }.map { it.second } + c.list()
    all.size to all.sumOf { it.bytes }
}

/** Looks at [folder] and asks for its password: a new one, the one it has, or (when it is set here) whether you still know it. */
fun MainViewModel.askCloudPassword(folder: String = prefs.cloudFolder, use: Boolean = false) {
    val at = CloudLock(folder, use = use)
    cloudLock = at
    viewModelScope.launch(Dispatchers.IO) {
        val r = runCatching {
            if (BackupJob.cloud(prefs, folder).opens() == false) at.copy(step = CloudLock.Step.Type)
            else if (prefs.crypt != null) at.copy(step = CloudLock.Step.Check)
            else countPlain(folder).let { (n, b) -> at.copy(step = CloudLock.Step.New, plain = n, bytes = b) }
        }
        if (cloudLock != at) return@launch
        cloudLock = r.getOrElse { at.copy(error = it.message ?: "Couldn't be read") }
    }
}

fun MainViewModel.closeCloudPassword() { if (cloudLock?.busy != true) { cloudLock = null; keepNext = null } }

/** Takes [password] for the question on screen. Only the keys made from it are kept, in the phone's encrypted storage. */
fun MainViewModel.giveCloudPassword(password: String) {
    val at = cloudLock?.takeIf { !it.busy } ?: return
    if (BackupJob.current(prefs)?.auto == false) { cloudLock = at.copy(error = "Wait for the backup or restore to finish."); return }
    cloudLock = at.copy(busy = true, error = null)
    viewModelScope.launch(Dispatchers.IO) {
        val r = runCatching {
            val keys = CloudCrypt.keys(password)
            val crypt = CloudCrypt.of(keys)
            val opens = if (at.step == CloudLock.Step.Check) crypt.id == prefs.crypt?.id else BackupJob.cloud(prefs, at.folder, encrypted = false).with(crypt).opens()
            when {
                at.step == CloudLock.Step.Check -> if (opens == true) null else "Not the password."
                // Another phone may have set one meanwhile.
                opens == false -> "Not this folder's password."
                at.step == CloudLock.Step.Type && opens == null -> "The folder isn't encrypted any more."
                else -> {
                    val plain = if (at.step == CloudLock.Step.New) at.plain else countPlain(if (at.use) at.folder else prefs.cloudFolder).first
                    prefs.setCloudKeys(keys)
                    // On another phone what is there is replaced only when you say so.
                    prefs.cloudPlain = plain; prefs.cloudEncrypting = at.step == CloudLock.Step.New && plain > 0
                    AppLog.i("${ElgigantenCloud.NAME}: password set; ${prefs.cloudPlain} file(s) and list(s) are there unencrypted")
                    null
                }
            }
        }
        val error = r.getOrElse { it.message ?: "Couldn't be checked" }
        if (error != null) { cloudLock = at.copy(error = error); return@launch }
        cloudLock = null
        if (at.step == CloudLock.Step.Check) return@launch say("That's the password.")
        readBackups()
        if (at.use) useFolder(at.folder, prefs.cloudPlain) else autoChanged()
        // It was asked for to keep clips in the cloud only: back to that.
        keepNext?.let { keepNext = null; kotlinx.coroutines.withContext(Dispatchers.Main) { pickKeep(it) } }
        // The backups to choose from can be opened now.
        cloudBrowse?.let { cloudOpen(it.restore, it.path) }
        say("Encrypted from now on.")
    }
}

/** Replaces what is still there unencrypted. */
fun MainViewModel.encryptPlain() {
    prefs.cloudEncrypting = true
    AutoUpload.note(prefs) { it.copy(holdUntil = 0) }
    readBackups()
    AutoUpload.changed(getApplication(), 0)
}

/** The library is right as it is: backing up goes on. */
fun MainViewModel.backUpAnyway() {
    prefs.cloudClips = 0; prefs.cloudHeld = false
    library.showHeld(false)
    AutoUpload.changed(getApplication(), 0)
}

/** How a backup in the cloud is shown: when it was made, and what else there is to say about it. */
fun MainViewModel.shownBackup(f: CloudFile): Pair<String, String> {
    val s = CloudLayout.snapshotAt(f.name) ?: return f.name.removePrefix("RedGrab backup ").removeSuffix(".zip") to Format.size(f.bytes)
    return java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(s.at)) to
        listOfNotNull(Format.size(f.bytes), "encrypted", if (s.phone != prefs.cloudPhone) "another phone" else null).joinToString(" · ")
}
