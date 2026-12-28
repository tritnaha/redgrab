package app.redgrab

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Where clips are kept: on the phone, there and in the cloud, or in the cloud only. Part of MainViewModel, kept in a file of its own.

/** Where new clips are kept, shown as "Mode" in Settings. It is read from the settings behind it, not stored. */
enum class Keep(val label: String, val body: String, /** What Save does with a clip. */ val save: String) {
    Phone("Phone", "Nothing is backed up by itself.", "Phone"),
    Backup("Phone with cloud backup", "Each clip is copied to the cloud too.", "Phone and cloud"),
    Cloud("In my cloud only", "Clips leave the phone and play from the cloud. Clips on RedGifs only are saved there too.", "My cloud");
}

val Prefs.keep: Keep get() = when {
    cloudRefresh == null || autoBackupDays <= 0 || !autoBackupFiles -> Keep.Phone
    cloudOnlyMode && crypt != null -> Keep.Cloud
    else -> Keep.Backup
}

/** One place a clip can be saved to. [Usual]: what the mode does. */
enum class SaveTo(val label: String) { Usual(""), Both("Phone and cloud"), PhoneOnly("Phone only"), CloudOnly("In my cloud only"), Online("On RedGifs only") }

/** What holding Save offers, first the one that Save does by itself. [online]: it could stay on RedGifs only, which no clip does where they are kept in the cloud ([CloudFill]). */
fun saveOptions(mode: Keep, online: Boolean): List<SaveTo> = when (mode) {
    Keep.Phone -> listOf(SaveTo.Usual, SaveTo.CloudOnly)
    Keep.Backup -> listOf(SaveTo.Usual, SaveTo.PhoneOnly, SaveTo.CloudOnly)
    Keep.Cloud -> listOf(SaveTo.Usual, SaveTo.Both, SaveTo.PhoneOnly)
} + if (online && mode != Keep.Cloud) listOf(SaveTo.Online) else emptyList()

/** What a question about moving clips is about. [all]: every saved clip. [open]: how many are open and so stay for now. */
data class CloudMoveAsk(val ids: List<String>, val clips: Int, val bytes: Long, val all: Boolean)
/** Another mode was picked, and there are clips that it doesn't cover: [clips] of [bytes] saved on the phone ([to] = [Keep.Cloud]), or in the cloud only. */
data class KeepAsk(val to: Keep, val clips: Int, val bytes: Long, val free: Long, /** Only the clips are brought back; the mode stays. */ val only: Boolean = false)

/** The cloud can take clips off the phone: signed in, and a password is set. */
val MainViewModel.canUseCloud: Boolean get() = cloudSignedIn && cloudEncrypted

internal fun MainViewModel.readKeep() { keep = prefs.keep }

/** The mode as picked. Asks first where clips are already on the other side. */
fun MainViewModel.pickKeep(to: Keep) {
    keepShown = false
    if (to == keep) return
    val s = state.value
    when {
        to != Keep.Phone && !cloudSignedIn -> { settingsPage = app.redgrab.ui.SettingsGroup.Backup; return say("Sign in to ${ElgigantenCloud.NAME} first.") }
        to == Keep.Cloud && !cloudEncrypted -> { keepNext = to; return askCloudPassword() }
        to == Keep.Cloud && s.saved.isNotEmpty() -> keepAsk = KeepAsk(to, s.originals.count { it.id in s.saved }, s.bytes, 0)
        keep == Keep.Cloud && s.cloudOnly.isNotEmpty() -> keepAsk = KeepAsk(to, s.originals.count { it.id in s.cloudOnly }, cloudOnlyBytes(s), getApplication<Application>().filesDir.usableSpace)
        else -> setKeep(to)
    }
}

internal fun cloudOnlyBytes(s: LibraryState) = s.cloudOnly.values.sumOf { rows -> rows.sumOf { it.bytes } }

/** The answer: the mode changes, and with [move] the clips that are there go where it has them. */
fun MainViewModel.answerKeep(move: Boolean) {
    val ask = keepAsk ?: return
    keepAsk = null
    val s = state.value
    if (ask.only) return if (move) fromCloud(s.cloudOnly.keys) else Unit
    viewModelScope.launch(Dispatchers.IO) {
        if (ask.to == Keep.Cloud) {
            val stay = s.saved.filter { s.stays[it] != Stay.NEVER }
            if (move) { library.setStay(stay, null); library.askCloud(CloudTask.MOVE, stay) } else library.setStay(stay, Stay.PHONE)
        } else if (move) library.askCloud(CloudTask.FETCH, s.cloudOnly.keys)
        withContext(Dispatchers.Main) { setKeep(ask.to) }
    }
}

internal fun MainViewModel.setKeep(to: Keep) {
    prefs.cloudOnlyMode = to == Keep.Cloud
    // Clips that are taken off the phone to stay on RedGifs only would come back at once; and what is on RedGifs only is asked for without a rest.
    if (to == Keep.Cloud) { KeepOnline.stop(); offloadAsk = null }
    DownloadWorker.letGo(library)
    AutoUpload.note(prefs) { it.copy(asked = emptySet(), askedAt = 0) }
    prefs.autoBackupDays = if (to == Keep.Phone) 0 else 1
    if (to != Keep.Phone) prefs.autoBackupFiles = true
    autoBackup = prefs.autoBackupDays > 0; autoBackupFiles = prefs.autoBackupFiles
    readKeep()
    AppLog.i("Mode: ${to.label}")
    autoChanged()
}

/** "Remove from phone, keep in my cloud": asked first, with what it frees. The edited copies of a clip go with it. */
fun MainViewModel.askToCloud(ids: kotlin.collections.Collection<String>, all: Boolean = false) {
    if (!cloudEncrypted) return say("Set a password in Settings → Backup first.")
    val s = state.value
    val with = ids.flatMap { id -> listOf(id) + s.copiesOf[id].orEmpty().map { it.id } }.distinct().filter { it in s.saved }
    if (with.isEmpty()) return say("None of them is on this phone.")
    cloudMoveAsk = CloudMoveAsk(with, s.clips.filter { it.id in with }.map { it.copyOf ?: it.id }.distinct().size, with.sumOf { s.sizes[it] ?: 0L }, all)
}

/** Every saved clip, but those that are kept on this phone only. */
fun MainViewModel.askAllToCloud() { val s = state.value; askToCloud(s.saved.filter { s.stays[it] != Stay.NEVER }, all = true) }

/** Moves what was asked about. [mode]: where new clips are kept from now on. */
fun MainViewModel.confirmToCloud(mode: Keep = keep) {
    val ask = cloudMoveAsk ?: return
    cloudMoveAsk = null
    selection = emptySet()
    viewModelScope.launch(Dispatchers.IO) {
        library.setStay(ask.ids, null)
        library.askCloud(CloudTask.MOVE, ask.ids)
        withContext(Dispatchers.Main) { if (mode != keep) setKeep(mode) else AutoUpload.changed(getApplication(), 0) }
        say(if (cloudEncrypting) "Moved once encrypting is done." else "Moving ${counted(ask.clips, "clip")} to the cloud")
    }
}

/** "Save to phone": the clips' files come back from the cloud. They stay there too. */
fun MainViewModel.fromCloud(ids: kotlin.collections.Collection<String>) {
    val s = state.value
    val go = ids.flatMap { id -> listOf(id) + s.copiesOf[id].orEmpty().map { it.id } }.distinct().filter { it in s.cloudOnly }
    selection = emptySet()
    if (go.isEmpty()) return
    CloudPlay.missing(prefs)?.let { return say(it.replace("play this clip", "get it")) }
    val need = go.sumOf { s.size(it) }
    val free = getApplication<Application>().filesDir.usableSpace
    if (free < need + FREE_LEFT) return say("${Format.size(need)} needed, ${Format.size(free)} free.")
    viewModelScope.launch(Dispatchers.IO) {
        library.askCloud(CloudTask.FETCH, go)
        AutoUpload.changed(getApplication(), 0)
        say("Saving ${counted(go.map { id -> s.clips.firstOrNull { it.id == id }?.copyOf ?: id }.distinct().size, "clip")} to the phone")
    }
}

/** "Save" for everything that is in the cloud only: asked first, with the room it takes. The mode stays. */
fun MainViewModel.keepAllHere() { val s = state.value; keepAsk = KeepAsk(keep, s.originals.count { it.id in s.cloudOnly }, cloudOnlyBytes(s), getApplication<Application>().filesDir.usableSpace, only = true) }

private const val FREE_LEFT = 200L shl 20

/** Notes where [clips] are to be kept, before they are saved. */
internal fun MainViewModel.noteSaveTo(clips: List<Clip>, to: SaveTo) {
    val ids = clips.map { it.id }
    library.setStay(ids, when (to) { SaveTo.PhoneOnly -> Stay.NEVER; SaveTo.Both -> Stay.PHONE; else -> null })
    if (to == SaveTo.CloudOnly) library.askCloud(CloudTask.MOVE, ids) else library.dropTasks(CloudTask.MOVE, ids)
}

/** Whether [id] is kept in the cloud only once it is saved. */
fun MainViewModel.goesToCloud(id: String): Boolean = state.value.let { s -> s.moving[id] == true || (keep == Keep.Cloud && id !in s.stays) }

fun MainViewModel.pauseUploads() = BackupJob.pause(getApplication())
fun MainViewModel.resumeUploads() = BackupJob.unpause(getApplication())

/** What keeps the clips on RedGifs only from going to the cloud for now, in the words of Settings; null: nothing. */
fun MainViewModel.clipsHeld(): String? = CloudFill.holds(prefs, library.download.value, DownloadWorker.networkOk(getApplication(), wifiOnly = true))
