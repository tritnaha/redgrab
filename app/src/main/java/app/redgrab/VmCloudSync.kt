package app.redgrab

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// "Sync" in Settings: compares, then asks what to do with what differs. Part of MainViewModel, kept in a file of its own.

/** Compares the phone with the cloud ([compareWithCloud]); what differs is asked about at its end, also when the app was closed meanwhile. */
fun MainViewModel.syncCloud() {
    if (busy()) return
    dropCompared()
    startJob(BackupJob.Job(System.currentTimeMillis(), BackupJob.Kind.Compare, withFiles = true, folder = prefs.cloudFolder))
}

/** What a comparison left to ask. */
internal fun MainViewModel.readCompared() {
    if (prefs.comparedAt == compared?.at) return
    compared = library.compared(); syncPick = SyncPick()
}

/** The question is answered, or what it was about no longer holds. */
fun MainViewModel.dropCompared() {
    if (compared == null && prefs.comparedAt == 0L) return
    compared = null
    library.keepCompared(null)
}

/** "Cancel": everything goes on as before. */
fun MainViewModel.cancelSync() { dropCompared(); AutoUpload.changed(getApplication(), 0) }

/** Does what is ticked: what goes up first, then what leaves the phone, then what comes back. */
fun MainViewModel.answerSync() {
    val s = state.value
    val c = compared ?: return; val sides = s.sides(c); val pick = syncPick
    dropCompared()
    val leave = if (pick.remove && cloudEncrypted) s.leaving(sides, pick) else emptyList()
    val up = (if (pick.missing) sides.missing.clips else 0) + (if (pick.changed) sides.changed.clips else 0) + if (pick.phone) sides.phone.clips else 0
    viewModelScope.launch(Dispatchers.IO) {
        val stay = (if (pick.missing) emptySet() else sides.missing.ids) + if (pick.changed) emptySet() else sides.changed.ids
        // (What goes up by itself has its files listed already: it ends, and begins anew without these.)
        if (stay.isNotEmpty()) { library.setStay(stay, Stay.NEVER); BackupJob.dropAuto(getApplication()) }
        // In the cloud only, what has no mark leaves the phone; those that weren't to be removed stay here as well.
        if (pick.phone) library.setStay(s.clips.filter { it.id in sides.phone.ids }.flatMap { listOfNotNull(it.id, it.copyOf) }.filter { s.stays[it] == Stay.NEVER }, if (keep == Keep.Cloud) Stay.PHONE else null)
        if (pick.again) library.forgetSums()
        // (Those that leave are sent on their way. A backup that you start goes first: the rest waits for it.)
        if (pick.again || (up > 0 && leave.isEmpty())) withContext(Dispatchers.Main) {
            // (While some of it is there unencrypted, a whole backup would send all of that again. Without a list only what is missing goes.)
            if (pick.again || prefs.crypt == null || prefs.cloudPlain == 0) cloudBackup(withFiles = true, wifi = prefs.autoBackupWifi, again = pick.again)
            else AutoUpload.due(prefs, list = false)?.let(::startJob)
        }
        if (leave.isNotEmpty()) leavePhone(leave.map { it.id }, if (pick.new) Keep.Cloud else keep)
        withContext(Dispatchers.Main) { if (pick.download) fromCloud(sides.away.ids, but = c.lost); AutoUpload.changed(getApplication(), 0) }
        if (leave.isNotEmpty() && !pick.again) say(if (cloudEncrypting) "Removed once encrypting is done." else "Removing ${counted(foldCopies(leave).size, "clip")} from the phone")
    }
}

/** Has the clips [ids] leave the phone. Where that changes the mode to [mode], the other saved clips stay here: they weren't asked about. */
internal suspend fun MainViewModel.leavePhone(ids: List<String>, mode: Keep) {
    library.setStay(ids, null)
    library.askCloud(CloudTask.MOVE, ids)
    if (mode == Keep.Cloud && keep != Keep.Cloud) { val go = ids.toHashSet(); library.setStay(state.value.mayLeave.map { it.id }.filter { it !in go }, Stay.PHONE) }
    withContext(Dispatchers.Main) { if (mode != keep) setKeep(mode) else AutoUpload.changed(getApplication(), 0) }
}

/** What the cloud has already, for the question that comes with a mode: looked up after it is on screen. */
internal fun MainViewModel.lookBefore(ask: KeepAsk) {
    viewModelScope.launch(Dispatchers.IO) {
        // (After one that was cut short, or with some of it to be encrypted first, how many is only known once that is done.)
        if (prefs.cloudLate || (prefs.cloudPlain > 0 && !prefs.cloudEncrypting)) return@launch
        val there = runCatching { library.notedInCloud() }.getOrDefault(0)
        val none = there == 0 && noneThere()
        withContext(Dispatchers.Main) { if (keepAsk === ask) keepAsk = ask.copy(there = if (there > 0 || none) there else null, none = none) }
    }
}

/** Whether the cloud says that it holds no backup; not when it can't be asked. */
private fun MainViewModel.noneThere() = runCatching { library.noBackupThere(BackupJob.cloud(prefs)) }.getOrDefault(false)

/** A mode with the cloud was picked and nothing was asked: says so where there is no backup yet. */
internal fun MainViewModel.sayWhenNone(clips: Int) {
    viewModelScope.launch(Dispatchers.IO) {
        if (!prefs.cloudLate && runCatching { library.notedInCloud() }.getOrDefault(0) == 0 && noneThere())
            say("No backup in my cloud yet. " + if (clips > 0) "Uploading ${counted(clips, "clip")}." else "New clips are uploaded from now on.")
    }
}

/** In the mode "In my cloud only": whether new likes and what is on RedGifs only are saved there by themselves. */
fun MainViewModel.changeCloudAdd(v: Boolean) {
    prefs.cloudAdd = v; cloudAdd = v
    val app = getApplication<Application>()
    DownloadWorker.letGo(library)
    AutoUpload.note(prefs) { it.copy(asked = emptySet(), askedAt = 0) }
    AutoUpload.changed(app, 0)
}
