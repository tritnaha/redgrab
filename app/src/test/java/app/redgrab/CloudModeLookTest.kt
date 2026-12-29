package app.redgrab

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import app.redgrab.ui.CloudOnlyDialogs
import app.redgrab.ui.CollectionSheet
import app.redgrab.ui.DeleteScreen
import app.redgrab.ui.FilterSheet
import app.redgrab.ui.LibraryScreen
import app.redgrab.ui.OffloadDialogs
import app.redgrab.ui.RedGrabTheme
import app.redgrab.ui.SaveChoiceDialog
import app.redgrab.ui.AppThemes
import app.redgrab.ui.SettingsGroup
import app.redgrab.ui.SettingsScreen
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.flow.update
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** Draws the modes and the questions about keeping clips in the cloud, as [BackupLookTest] does the Backup page; only with LOOKS set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = "w412dp-h915dp-420dpi")
class CloudModeLookTest {
    companion object {
        @org.junit.BeforeClass @JvmStatic fun onlyWhenAskedFor() = assumeTrue("LOOKS isn't set", System.getenv("LOOKS") != null)
    }

    @Test fun theModesAndTheirQuestions() {
        System.setProperty("roborazzi.test.record", "true")
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, ComponentActivity::class.java))
        val vm = MainViewModel(app)
        val clip = Clip(id = "aa", hd = "https://x.example/aa.mp4", sd = null, thumb = null, duration = 3.0, width = 10, height = 10, hasAudio = true, user = "someone", created = 1, sources = setOf("Liked"))
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { RedGrabTheme(vm.themeId) { Box {
            SettingsScreen(vm, {}, {}, false)
            CloudOnlyDialogs(vm)
            vm.saveChoice?.let { SaveChoiceDialog(vm, it) }
            vm.deleteRequest?.let { DeleteScreen(vm, it) }
        } } }
        fun draw(name: String, set: () -> Unit) {
            set()
            repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS) }
            captureScreenRoboImage("build/looks/mode-$name.png")
        }
        draw("front") { vm.cloudSignedIn = true; vm.cloudEncrypted = true; vm.keep = Keep.Backup }
        draw("choice") { vm.keepShown = true }
        draw("to-cloud") { vm.keepShown = false; vm.keepAsk = KeepAsk(Keep.Cloud, 4742, 40_100_000_000, 0) }
        draw("to-phone") { vm.keepAsk = KeepAsk(Keep.Backup, 4742, 40_100_000_000, 21_000_000_000) }
        draw("move") { vm.keepAsk = null; vm.cloudMoveAsk = CloudMoveAsk(listOf("a"), 12, 310_000_000, false) }
        draw("move-all") { vm.cloudEncrypting = true; vm.cloudMoveAsk = CloudMoveAsk(listOf("a"), 4742, 40_100_000_000, true, null) }
        draw("save") { vm.cloudEncrypting = false; vm.cloudMoveAsk = null; vm.saveChoice = MainViewModel.SaveChoice(listOf(clip), true) }
        draw("paused") {
            vm.saveChoice = null; vm.settingsPage = SettingsGroup.Backup; vm.backupRuns = true; vm.backupPausable = true
            vm.backupStatus = stepText("Uploading files", 2134, 4742, 18_400_000_000, 40_100_000_000)
        }
        draw("paused-now") { vm.backupPaused = true; vm.backupStatus = BackupJob.PAUSED }
        draw("space") { vm.settingsPage = null; vm.settingsQuery = "cloud only" }
        draw("delete") { vm.settingsQuery = ""; vm.deleteRequest = DeleteRequest(listOf(clip), emptyList(), emptySet()) }
    }

    /**
     * The names of the places, "On RedGifs only" and "In my cloud only", wherever they stand, in the mode "In my cloud only" and in the one before it;
     * at the normal and the largest font.
     */
    @Test fun wherePlacesAreNamed() {
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        val vm = MainViewModel(app); val lib = vm.library
        LookPhone.library(vm, app)
        lib.prefs.token = "t"; lib.prefs.userAgent = "ua"; vm.signedIn = true; vm.cloudSignedIn = true; vm.cloudEncrypted = true
        val new = lib.state.value.clips.first { it.id == "new" }
        // One clip in the cloud only, and 908 on RedGifs only.
        val far = (1..907).map { new.copy(id = "r$it") }
        lib._state.update { it.copy(clips = it.clips + far, onlineOnly = far.map { c -> c.id }.toSet() + "new", qualities = it.qualities - "wide", cloudFiles = mapOf("wide-hd.mp4" to CloudOnlyRow("wide-hd.mp4", "wide", 38_000_000, 1, "m", "f", "p", "s", 1))) }
        lib._state.update { it.copy(cloudWaiting = emptySet()) }
        for (font in listOf(1f, 2f)) {
            fun screen(name: String, content: @androidx.compose.runtime.Composable () -> Unit, set: (LookPhone) -> Unit = {}) {
                val phone = LookPhone(LookPhone.UPRIGHT, font)
                phone.show(vm, content); set(phone); phone.draw("place-$name-font${font.toInt()}"); phone.close()
            }
            fun settings(name: String, set: () -> Unit) { vm.settingsPage = null; vm.settingsQuery = ""; set(); screen(name, { Box { SettingsScreen(vm, {}, {}, false); CloudOnlyDialogs(vm); OffloadDialogs(vm); vm.saveChoice?.let { SaveChoiceDialog(vm, it) } } }) }
            for (mode in listOf(Keep.Cloud, Keep.Backup)) {
                vm.keep = mode; vm.autoBackup = true; vm.autoBackupFiles = true
                settings("space-$mode") { vm.settingsQuery = "on redgifs only" }
                settings("backup-$mode") { vm.settingsQuery = "automatic uploaded" }
                settings("save-$mode") { vm.saveChoice = MainViewModel.SaveChoice(listOf(new.copy(id = "found")), true) }
                vm.saveChoice = null
            }
            // What the clips on RedGifs only do in that mode, and the longest there is to say when they are held.
            vm.keep = Keep.Cloud; lib.prefs.syncWifiOnly = false; lib.prefs.autoBackupWifi = false
            settings("space-going") { vm.settingsQuery = "on redgifs only" }
            val before = lib.state.value.failures
            lib.prefs.pendingVerification = "s"; lib._state.update { it.copy(failures = before + (1..15).associate { n -> "r$n" to Failure("x", 1, 1, 1, dead = n > 3) }) }
            settings("space-held") { vm.settingsQuery = "on redgifs only" }
            // One of another site among them, and no room on the phone.
            val one = lib.state.value; val other = new.copy(id = OnlineSource.Reddit.prefix + "x"); CloudFill.free = Long.MAX_VALUE / 2; lib.prefs.pendingVerification = null
            lib._state.update { it.copy(clips = it.clips + other, onlineOnly = it.onlineOnly + other.id) }
            settings("space-full") { vm.settingsQuery = "on their sites only" }; settings("backup-full") { vm.settingsQuery = "automatic uploaded" }
            screen("list-full", { LibraryScreen(vm, androidx.compose.material3.SnackbarHostState(), {}, {}, {}) })
            CloudFill.free = CloudFill.FREE; lib._state.value = one
            lib._state.update { it.copy(failures = before) }; lib.prefs.syncWifiOnly = true; lib.prefs.autoBackupWifi = true; vm.keep = Keep.Backup
            settings("chips-Backup") { vm.settingsQuery = "save redgifs videos to" }
            settings("choice") { vm.keepShown = true }; vm.keepShown = false
            settings("move") { vm.cloudMoveAsk = CloudMoveAsk(listOf("a"), 4742, 40_100_000_000, false) }; vm.cloudMoveAsk = null
            settings("offload") { vm.offloadAsk = listOf(new) }; vm.offloadAsk = null
            // Over a clip, and in the list.
            for (id in listOf("new", "wide")) { val phone = LookPhone(LookPhone.UPRIGHT, font); phone.clip(vm, id); phone.draw("place-clip-$id-font${font.toInt()}"); vm.player = null; phone.pass(50); phone.close() }
            val list: @androidx.compose.runtime.Composable () -> Unit = { LibraryScreen(vm, androidx.compose.material3.SnackbarHostState(), {}, {}, {}) }
            screen("list", list)
            screen("collections", { CollectionSheet(vm, MainViewModel.Collecting(listOf(new, new.copy(id = "r1")), online = true)) })
            screen("filters", { FilterSheet(vm, vm.state.value) {} })
            for (f in listOf(Filter.Online, Filter.Cloud)) { vm.filter = f; screen("list-$f", list) }; vm.filter = Filter.Saved
        }
    }

    /** How many clips are on the phone, and which of them are in the cloud too or in the cloud only: under the title and in Settings. */
    @Test fun whereTheSavedClipsAre() {
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        val vm = MainViewModel(app); val lib = vm.library
        LookPhone.library(vm, app)
        lib.prefs.token = "t"; lib.prefs.userAgent = "ua"; vm.signedIn = true; vm.cloudSignedIn = true; vm.cloudEncrypted = true; vm.keep = Keep.Backup; vm.autoBackup = true; vm.autoBackupFiles = true
        val one = lib.state.value.clips.first { it.id == "new" }
        val here = (1..4796).map { n -> one.copy(id = if (n <= 2180) "imp-$n" else "h$n", sources = setOf(if (n <= 2180) "Imported" else "Liked"), copyFile = if (n <= 2180) "imported/$n.gif" else null) }
        val far = (1..40).map { one.copy(id = "c$it") }
        val base = lib.state.value.copy(clips = here + far, qualities = here.drop(2180).associate { it.id to setOf(Quality.HD) }, sizes = here.associate { it.id to 10_246_000L }, onlineOnly = emptySet(),
            online = here.drop(2180).take(20).associate { it.id to false }, cloudFiles = far.associate { "${it.id}-hd.mp4" to CloudOnlyRow("${it.id}-hd.mp4", it.id, 38_000_000, 1, "m", "f", "p", "s", 1) })
        for (font in listOf(1f, 2f)) for ((name, at) in listOf("off" to base, "all" to base.copy(cloudWaiting = emptySet()),
            "some" to base.copy(cloudWaiting = here.takeLast(12).map { it.id }.toSet(), stays = here.takeLast(15).take(3).associate { it.id to Stay.NEVER }), "kept" to base.copy(cloudWaiting = emptySet(), stays = here.takeLast(3).associate { it.id to Stay.NEVER }))) {
            lib._state.value = at
            fun screen(what: String, content: @androidx.compose.runtime.Composable () -> Unit) { val phone = LookPhone(LookPhone.UPRIGHT, font); phone.show(vm, content); phone.draw("where-$what-$name-font${font.toInt()}"); phone.close() }
            vm.settingsPage = null; vm.settingsQuery = "removed online"
            for (mode in Keep.entries) { vm.keep = mode; vm.cloudLate = false; lib._state.value = if (mode == Keep.Phone) at.copy(cloudWaiting = null) else at; screen("space-$mode", { SettingsScreen(vm, {}, {}, false) }) }
            vm.keep = Keep.Backup; vm.cloudLate = true; screen("space-unfinished", { SettingsScreen(vm, {}, {}, false) })
            // A "Sync" runs.
            vm.backupRuns = true; vm.backupStatus = stepText("Reading files", 1250, 4796); screen("space-sync", { SettingsScreen(vm, {}, {}, false) })
            vm.backupStatus = null; vm.backupRuns = false; vm.cloudLate = false
            vm.settingsQuery = "automatic uploaded"; screen("backup", { SettingsScreen(vm, {}, {}, false) }); vm.settingsQuery = ""
            screen("list", { LibraryScreen(vm, androidx.compose.material3.SnackbarHostState(), {}, {}, {}) })
        }
        // The line under the title in every form of the top: it is never cut within "in cloud only".
        for (theme in AppThemes.all.distinctBy { it.look.head }) for ((name, at) in listOf("all" to base.copy(cloudWaiting = emptySet()), "moving" to base.copy(clips = here.take(1960) + far + (41..2876).map { one.copy(id = "c$it") }, cloudWaiting = emptySet(),
            cloudFiles = (1..2876).associate { "c$it-hd.mp4" to CloudOnlyRow("c$it-hd.mp4", "c$it", 38_000_000, 1, "m", "f", "p", "s", 1) }))) {
            vm.changeTheme(theme.id); lib._state.value = at; vm.offline = false
            val phone = LookPhone(LookPhone.UPRIGHT); phone.show(vm) { LibraryScreen(vm, androidx.compose.material3.SnackbarHostState(), {}, {}, {}) }; phone.draw("where-top-${theme.id}-$name"); phone.close()
            // (As many clips each time, or the app measures them and finds no files.)
            check(lib.state.value.sizes.isNotEmpty()) { "drawn without the size" }
        }
    }

    /** What is asked before clips leave the phone or come back, in all its forms: after "Sync", with another mode, and for the clips picked; and the page while they are on their way. */
    @Test fun whatIsAskedOfTheSavedClips() {
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        val vm = MainViewModel(app); val lib = vm.library
        LookPhone.library(vm, app)
        vm.signedIn = true; vm.cloudSignedIn = true; vm.cloudEncrypted = true; vm.keep = Keep.Backup; vm.autoBackup = true; vm.autoBackupFiles = true
        val one = lib.state.value.clips.first { it.id == "new" }
        val here = (1..4796).map { n -> one.copy(id = "h$n", sources = setOf("Liked")) }; val far = (1..41).map { one.copy(id = "c$it") }
        val base = lib.state.value.copy(clips = here + far, qualities = here.associate { it.id to setOf(Quality.HD) }, sizes = here.associate { it.id to 10_246_000L }, onlineOnly = emptySet(), online = emptyMap(), stays = emptyMap(),
            cloudWaiting = emptySet(), cloudFiles = far.associate { "${it.id}-hd.mp4" to CloudOnlyRow("${it.id}-hd.mp4", it.id, 38_000_000, 1, "m", "f", "p", "s", 1) })
        fun ids(n: IntRange) = n.map { "h$it" }.toSet()
        fun clear() { vm.cloudMoveAsk = null; vm.keepAsk = null; vm.compared = null; vm.syncPick = SyncPick(); vm.cloudEncrypting = false; vm.cloudEncrypted = true; vm.keep = Keep.Backup; vm.settingsPage = null; vm.settingsQuery = "removed online"; lib._state.value = base }
        for (font in listOf(1f, 2f)) {
            fun draw(name: String, set: () -> Unit) {
                clear(); set(); val phone = LookPhone(LookPhone.UPRIGHT, font); phone.show(vm) { Box { SettingsScreen(vm, {}, {}, false); CloudOnlyDialogs(vm) } }; phone.draw("ask-$name-font${font.toInt()}"); phone.close()
            }
            val at = System.currentTimeMillis()
            draw("sync-same") { vm.compared = CloudCompared(at, emptySet(), emptySet(), emptySet(), emptySet()) }
            draw("sync-new") { vm.compared = CloudCompared(at, ids(1..312), ids(313..324), ids(330..331), setOf("c1", "c2")); lib._state.value = base.copy(stays = ids(400..402).associateWith { Stay.NEVER }, cloudWaiting = ids(1..331)) }
            draw("sync-ticked") { vm.compared = CloudCompared(at, ids(1..312), ids(313..313), emptySet(), emptySet()); vm.syncPick = SyncPick(missing = false, remove = true, new = true); lib._state.value = base.copy(cloudWaiting = ids(1..313), clips = base.clips + (1..12).map { one.copy(id = "r$it") }, onlineOnly = (1..12).map { "r$it" }.toSet()) }
            draw("sync-plain") { vm.cloudEncrypted = false; lib._state.value = base.copy(cloudWaiting = ids(1..2)); vm.compared = CloudCompared(at, ids(1..2), emptySet(), emptySet(), emptySet()) }
            draw("sync-cloud") { vm.keep = Keep.Cloud; vm.compared = CloudCompared(at, emptySet(), emptySet(), emptySet(), emptySet()); vm.syncPick = SyncPick(remove = true) }
            for ((name, ask) in listOf("unknown" to KeepAsk(Keep.Cloud, 4796, 49_140_000_000, 0), "all" to KeepAsk(Keep.Cloud, 4796, 49_140_000_000, 0, there = 4796), "some" to KeepAsk(Keep.Cloud, 4796, 49_140_000_000, 0, there = 4400),
                "none" to KeepAsk(Keep.Cloud, 4796, 49_140_000_000, 0, there = 0, none = true), "back" to KeepAsk(Keep.Phone, 4837, 50_700_000_000, 61_000_000_000))) draw("mode-$name") { vm.keepAsk = ask }
            draw("remove-all") { lib._state.value = base.copy(clips = base.clips + (1..12).map { one.copy(id = "r$it") }, onlineOnly = (1..12).map { "r$it" }.toSet()); vm.askAllToCloud(); vm.cloudMoveAsk = vm.cloudMoveAsk!!.copy(new = true) }
            draw("remove-some") { vm.cloudMoveAsk = CloudMoveAsk(listOf("h1"), 14, 143_000_000, false, up = 3, stay = 2) }
            draw("moving") { vm.keep = Keep.Cloud; lib._state.value = base.copy(moving = here.take(2400).associate { it.id to true } + far.take(3).associate { it.id to false }) }
            draw("gone") { vm.keep = Keep.Cloud; lib._state.value = base.copy(clips = far, qualities = emptyMap(), sizes = emptyMap()) }
            for (on in listOf(true, false)) draw("likes-$on") { vm.keep = Keep.Cloud; vm.cloudAdd = on; vm.settingsQuery = "save new likes" }
            vm.cloudAdd = true
        }
        clear()
    }
}
