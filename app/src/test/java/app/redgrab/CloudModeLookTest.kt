package app.redgrab

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import app.redgrab.ui.CloudOnlyDialogs
import app.redgrab.ui.DeleteScreen
import app.redgrab.ui.RedGrabTheme
import app.redgrab.ui.SaveChoiceDialog
import app.redgrab.ui.SettingsGroup
import app.redgrab.ui.SettingsScreen
import com.github.takahirom.roborazzi.captureScreenRoboImage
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
        draw("move-all") { vm.cloudEncrypting = true; vm.cloudMoveAsk = CloudMoveAsk(listOf("a"), 4742, 40_100_000_000, true) }
        draw("save") { vm.cloudEncrypting = false; vm.cloudMoveAsk = null; vm.saveChoice = MainViewModel.SaveChoice(listOf(clip), true) }
        draw("paused") {
            vm.saveChoice = null; vm.settingsPage = SettingsGroup.Backup; vm.backupRuns = true; vm.backupPausable = true
            vm.backupStatus = stepText("Uploading files", 2134, 4742, 18_400_000_000, 40_100_000_000)
        }
        draw("paused-now") { vm.backupPaused = true; vm.backupStatus = BackupJob.PAUSED }
        draw("space") { vm.settingsPage = null; vm.settingsQuery = "cloud only" }
        draw("delete") { vm.settingsQuery = ""; vm.deleteRequest = DeleteRequest(listOf(clip), emptyList(), emptySet()) }
    }
}
