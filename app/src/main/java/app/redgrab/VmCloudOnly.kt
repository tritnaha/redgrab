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
    Phone("Phone", "Clips stay on this phone.", "Phone"),
    Backup("Phone with cloud backup", "Each clip is copied to the cloud too.", "Phone and cloud"),
    Cloud("In my cloud only", "Clips leave the phone and play from the cloud.", "My cloud");
}

val Prefs.keep: Keep get() = when {
    cloudRefresh == null || autoBackupDays <= 0 || !autoBackupFiles -> Keep.Phone
    cloudOnlyMode && crypt != null -> Keep.Cloud
    else -> Keep.Backup
}

/** One place a clip can be saved to. [Usual]: what the mode does. */
enum class SaveTo(val label: String) { Usual(""), Both("Phone and cloud"), PhoneOnly("Phone only"), CloudOnly("In my cloud only"), Online("On RedGifs only") }

/** What holding Save offers, first the one that Save does by itself. [online]: it could stay on RedGifs only, which no clip does where they are kept in the cloud ([CloudFill]). In the mode "Phone" the cloud isn't one of the places. */
fun saveOptions(mode: Keep, online: Boolean): List<SaveTo> = when (mode) {
    Keep.Phone -> listOf(SaveTo.Usual)
    Keep.Backup -> listOf(SaveTo.Usual, SaveTo.PhoneOnly, SaveTo.CloudOnly)
    Keep.Cloud -> listOf(SaveTo.Usual, SaveTo.Both, SaveTo.PhoneOnly)
} + if (online && mode != Keep.Cloud) listOf(SaveTo.Online) else emptyList()

/**
 * What a question about taking clips off the phone is about. [all]: every one that is in the cloud too. [up]: how many the cloud doesn't have yet;
 * null = not known. [stay]: of those picked, how many are to stay on the phone only. [new]: new clips are kept in the cloud only from then on.
 */
data class CloudMoveAsk(val ids: List<String>, val clips: Int, val bytes: Long, val all: Boolean, val up: Int? = 0, val stay: Int = 0, val new: Boolean = false)
/**
 * Another mode was picked, and there are clips that it doesn't cover: [clips] of [bytes] saved on the phone ([to] = [Keep.Cloud]), or in the cloud only.
 * [there]: how many of those on the phone the cloud has already; null = not known. [none]: it holds no backup at all.
 */
data class KeepAsk(val to: Keep, val clips: Int, val bytes: Long, val free: Long, /** Only the clips are brought back; the mode stays. */ val only: Boolean = false, val there: Int? = null, val none: Boolean = false)

/** The cloud can take clips off the phone: signed in, and a password is set. */
val MainViewModel.canUseCloud: Boolean get() = cloudSignedIn && cloudEncrypted

internal fun MainViewModel.readKeep() {
    keep = prefs.keep
    // Where nothing is known of the cloud, a list can't go by it, and nothing is asked about it.
    if (keep == Keep.Phone) { if (adv.cloud != null) adv = adv.copy(cloud = null); dropCompared() } else readCompared()
}

/** The mode as picked. Asks first where clips are already on the other side. */
fun MainViewModel.pickKeep(to: Keep) {
    keepShown = false
    // (Signed out of the cloud, the mode reads "Phone" while another is stored, which signing in would bring back: picked, it is stored.)
    if (to == keep && !(to == Keep.Phone && prefs.autoBackupDays > 0 && prefs.autoBackupFiles)) return
    val s = state.value
    when {
        to != Keep.Phone && !cloudSignedIn -> { settingsPage = app.redgrab.ui.SettingsGroup.Backup; return say("Sign in to ${ElgigantenCloud.NAME} first.") }
        to == Keep.Cloud && !cloudEncrypted -> { keepNext = to; return askCloudPassword() }
        to == Keep.Cloud && s.mayLeave.isNotEmpty() -> KeepAsk(to, foldCopies(s.mayLeave).size, s.mayLeave.sumOf { s.sizes[it.id] ?: 0L }, 0).let { keepAsk = it; lookBefore(it) }
        keep == Keep.Cloud && s.cloudOnly.isNotEmpty() -> keepAsk = KeepAsk(to, s.inCloudOnly, cloudOnlyBytes(s), getApplication<Application>().filesDir.usableSpace)
        else -> { val was = keep; setKeep(to); if (was == Keep.Phone && to != Keep.Phone) sayWhenNone(foldCopies(s.mayLeave).size) }
    }
}

/** The saved files that may leave the phone: all but what is to stay on it, edited copies of such a clip included. */
internal val LibraryState.mayLeave: List<Clip> get() = clips.filter { it.id in saved && !phoneOnly(it) }

internal fun cloudOnlyBytes(s: LibraryState) = s.cloudOnly.values.sumOf { rows -> rows.sumOf { it.bytes } }

/** The answer: the mode changes, and with [move] the clips that are there go where it has them. */
fun MainViewModel.answerKeep(move: Boolean) {
    val ask = keepAsk ?: return
    keepAsk = null
    val s = state.value
    if (ask.only) return if (move) fromCloud(s.cloudOnly.keys) else Unit
    viewModelScope.launch(Dispatchers.IO) {
        if (ask.to == Keep.Cloud) {
            val stay = s.mayLeave.map { it.id }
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
    if (to == Keep.Phone) {
        // Nothing leaves the phone here, also not what was on its way.
        if (BackupJob.current(prefs)?.let { !it.auto && (it.kind == BackupJob.Kind.Move || it.kind == BackupJob.Kind.Compare) } == true) BackupJob.stop(getApplication())
        library.dropTasks(CloudTask.MOVE, library.tasks(CloudTask.MOVE))
    } else if (keep == Keep.Phone && prefs.autoBackupDays > 0 && !prefs.autoBackupFiles) prefs.autoLists = true
    val lists = to == Keep.Phone && prefs.autoLists
    prefs.autoBackupDays = if (to == Keep.Phone && !lists) 0 else 1
    prefs.autoBackupFiles = !lists
    autoBackup = prefs.autoBackupDays > 0; autoBackupFiles = prefs.autoBackupFiles
    readKeep()
    AppLog.i("Mode: ${to.label}")
    autoChanged()
}

/** "Remove from phone, keep in my cloud": asked first, with what it frees. The edited copies of a clip go with it. */
fun MainViewModel.askToCloud(ids: kotlin.collections.Collection<String>, all: Boolean = false) {
    if (!cloudEncrypted) return say("Set a password in Settings → Backup first.")
    val s = state.value
    val these = ids.flatMapTo(HashSet()) { id -> listOf(id) + s.copiesOf[id].orEmpty().map { it.id } }
    val (stay, clips) = s.clips.filter { it.id in these && it.id in s.saved }.partition(s::phoneOnly)
    if (clips.isEmpty()) return say(if (stay.isEmpty()) "None of them is on this phone." else "Phone only: it stays here.")
    // (An edited clip that the cloud has as its original and settings goes up as itself before it leaves.)
    val late = clips.filter { s.inCloud(it) != true || it.id in s.cloudNotes }
    val up = if ((cloudPlain > 0 && !cloudEncrypting) || (late.isNotEmpty() && (s.whereabouts.too == null || cloudCountsLate(s)))) null else tiles(late, clips)
    cloudMoveAsk = CloudMoveAsk(clips.map { it.id }, foldCopies(clips).size, clips.sumOf { s.sizes[it.id] ?: 0L }, all, up, foldCopies(stay).size)
}

/** Every saved clip that the cloud has too; where that isn't known, or not yet by number, every one that may leave. Without a password that is set first. */
fun MainViewModel.askAllToCloud() {
    if (!cloudEncrypted) return askCloudPassword()
    val s = state.value
    askToCloud(s.whereabouts.too?.ids?.takeIf { !cloudCountsLate(s) } ?: s.mayLeave.map { it.id }, all = true)
}

/** Some of the saved clips aren't known to be in the cloud while a backup is under way, or was cut short: what it has sent is only noted at its end. */
fun MainViewModel.cloudCountsLate(s: LibraryState): Boolean = cloudLate && s.whereabouts.let { it.too != null && it.here.clips - it.too.clips > it.never }

/** Has the Saved tab list exactly the clips that a number in Settings counts: its other filters and the search are cleared. */
fun MainViewModel.listOnly(what: Filter, cloud: Boolean? = null, reach: Reach = Reach.Any) {
    filter = what; adv = AdvFilters(sort = adv.sort, cloud = cloud, reach = reach)
    query = ""; facet = null; origin = Origin.All; collection = null; selection = emptySet()
    // (Back leads to Settings, not to a clip that was open before.)
    returnStack = emptyList()
}

/** Moves what was asked about. */
fun MainViewModel.confirmToCloud() {
    val ask = cloudMoveAsk ?: return
    cloudMoveAsk = null
    selection = emptySet()
    viewModelScope.launch(Dispatchers.IO) {
        leavePhone(ask.ids, if (ask.new) Keep.Cloud else keep)
        say(if (cloudEncrypting) "Removed once encrypting is done." else "Removing ${counted(ask.clips, "clip")} from the phone")
    }
}

/** "Download to phone": the clips' files come back from the cloud. They stay there too. */
fun MainViewModel.fromCloud(ids: kotlin.collections.Collection<String>, but: Set<String> = emptySet()) {
    val s = state.value
    val go = ids.flatMap { id -> listOf(id) + s.copiesOf[id].orEmpty().map { it.id } }.distinct().filter { it in s.cloudOnly && it !in but }
    selection = emptySet()
    if (go.isEmpty()) return
    CloudPlay.missing(prefs)?.let { return say(it.replace("play this clip", "get it")) }
    val need = go.sumOf { s.size(it) }
    val free = getApplication<Application>().filesDir.usableSpace
    if (free < need + FREE_LEFT) return say("${Format.size(need)} needed, ${Format.size(free)} free.")
    viewModelScope.launch(Dispatchers.IO) {
        library.askCloud(CloudTask.FETCH, go)
        AutoUpload.changed(getApplication(), 0)
        say("Downloading ${counted(go.toHashSet().let { ids -> tiles(s.clips.filter { it.id in ids }) }, "clip")} to the phone")
    }
}

/** "Download" for everything that is in the cloud only: asked first, with the room it takes. The mode stays. */
fun MainViewModel.keepAllHere() { val s = state.value; keepAsk = KeepAsk(keep, s.inCloudOnly, cloudOnlyBytes(s), getApplication<Application>().filesDir.usableSpace, only = true) }

/** What is free on the phone. */
fun MainViewModel.freeRoom(): Long = getApplication<Application>().filesDir.usableSpace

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
fun MainViewModel.clipsHeld(): String? = CloudFill.holds(library)
