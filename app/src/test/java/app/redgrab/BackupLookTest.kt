package app.redgrab

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.redgrab.ui.CloudTrialDialog
import app.redgrab.ui.RedGrabTheme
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

/**
 * Draws Settings → Backup and its questions on the computer: the real screen, with made-up records. For judging the look;
 * only with LOOKS set, as [LooksTest]. The pictures go to app/build/looks.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = "w412dp-h915dp-420dpi")
class BackupLookTest {
    companion object {
        @org.junit.BeforeClass @JvmStatic fun onlyWhenAskedFor() = assumeTrue("LOOKS isn't set", System.getenv("LOOKS") != null)
    }

    @Test fun theBackupPageAndItsQuestions() {
        System.setProperty("roborazzi.test.record", "true")
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, ComponentActivity::class.java))
        val vm = MainViewModel(app)
        val now = System.currentTimeMillis()
        val cloud = BackupRecord(now - 2 * 3_600_000, restore = false, cloud = true, folder = "RedGrab", withFiles = true, auto = false,
            clips = 1240, files = 980, done = 980, sent = 42, bytes = 512_000_000, checked = 980)
        val partial = cloud.copy(done = 978, checked = 978, failed = listOf(FileFailed("abc.mp4", "Not sent"), FileFailed("imported/holiday.jpg", "Arrived different")))
        // The question opens on the kind made last.
        vm.lastBackup = cloud
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { RedGrabTheme(vm.themeId) { SettingsScreen(vm, {}, {}, false) } }
        fun draw(name: String, set: () -> Unit) {
            set()
            repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS) }
            captureScreenRoboImage("build/looks/backup-$name.png")
        }
        draw("list") {}
        draw("first") { vm.lastBackup = null; vm.settingsPage = SettingsGroup.Backup }
        draw("page") { vm.cloudSignedIn = true; vm.lastBackup = cloud; vm.autoBackup = true }
        draw("trouble") {
            vm.lastBackup = partial; vm.lastBackupFailed = cloud.copy(at = now - 600_000, error = "No connection to Elgiganten Cloud")
            vm.lastRestore = cloud.copy(restore = true, sent = 12, checked = 12); vm.backupRuns = true; vm.backupStatus = stepText("Reading files", 2134, 4742)
        }
        draw("uploading") { vm.backupStatus = stepText("Uploading files", 2134, 4742, 18_400_000_000, 40_100_000_000) }
        draw("choose") { vm.backupStatus = null; vm.cloudBrowse = MainViewModel.CloudBrowse(true, "RedGrab", CloudFolder(listOf("Old"), listOf(CloudFile("RedGrab backup 2026-12-24 with files.zip", 96000, ""), CloudFile("RedGrab backup 2026-12-20 links.zip", 91000, "")))) }
        draw("folder") { vm.cloudBrowse = MainViewModel.CloudBrowse(false, "Backups", CloudFolder(listOf("Phone", "RedGrab"), emptyList())) }
        draw("restore") { vm.cloudBrowse = null; vm.restoreAsk = MainViewModel.RestoreAsk(android.net.Uri.EMPTY, 1240, true, now, 4, true, "RedGrab", 980, 3, 12) }
        draw("lock-new") { vm.restoreAsk = null; vm.cloudLock = CloudLock("RedGrab", CloudLock.Step.New, 4742, 40_100_000_000) }
        draw("lock-type") { vm.cloudLock = CloudLock("RedGrab", CloudLock.Step.Type, error = "Not this folder's password.") }
        draw("lock-replacing") { vm.cloudLock = null; vm.cloudEncrypted = true; vm.cloudPlain = 4742; vm.cloudEncrypting = true }
        draw("lock-choose") { vm.cloudBrowse = MainViewModel.CloudBrowse(true, "RedGrab", CloudFolder(emptyList(), listOf(CloudFile("snapshots/0123456789/2026-12-24 101010.zip", 96000, ""), CloudFile("RedGrab backup 2026-12-20 101010 links.zip", 91000, "")))) }
        draw("lock-locked") { vm.cloudEncrypted = false; vm.cloudBrowse = MainViewModel.CloudBrowse(true, "RedGrab", CloudFolder(emptyList(), emptyList(), locked = true)) }
        draw("closed") { vm.cloudBrowse = null; vm.cloudPlain = 0; vm.cloudEncrypting = false }
        // Playing from the cloud, drawn by itself.
        fun lines(n: Int) = listOf(CloudTrial.Line(2_100_000, 8.0, 640, 410, kbps = 48_000, ranged = true), CloudTrial.Line(9_400_000, 21.0, 720, 380, true, 0, 52_000),
            CloudTrial.Line(31_000_000, 40.0, 1310, 900, stops = 1, kbps = 21_000, ranged = true), CloudTrial.Line(88_000_000, note = "Failed: HTTP 404")).take(n)
        val connect = BackupJob.connect
        BackupJob.connect = { _, _ -> error("not here") }
        activity.setContent { RedGrabTheme(vm.themeId) { CloudTrialDialog(false) {} } }
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS) }
        val files = List(6) { CloudFile("$it.mp4", 20_000_000, "") }
        draw("play-ask") { CloudTrial._state.value = CloudTrial.State(files = files) }
        draw("play-done") { CloudTrial._state.value = CloudTrial.State(files = files, lines = lines(4), fetched = 74_000_000) }
        CloudTrial._state.value = CloudTrial.State()
        BackupJob.connect = connect
        activity.setContent { RedGrabTheme(vm.themeId) { SettingsScreen(vm, {}, {}, false) } }
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS) }
        // The questions the page itself opens: pressed through what accessibility sees.
        fun press(text: String, nth: Int = 0) {
            val root = activity.window.decorView
            val found = ArrayList<android.graphics.Rect>()
            fun walk(v: android.view.View) {
                (v.accessibilityNodeProvider)?.let { p ->
                    fun node(id: Int) {
                        val n = p.createAccessibilityNodeInfo(id) ?: return
                        if (n.text?.toString() == text) found += android.graphics.Rect().also { n.getBoundsInScreen(it) }
                        val ids = n.javaClass.getMethod("getChildId", Int::class.java)
                        for (i in 0 until n.childCount) node(((ids.invoke(n, i) as Long) shr 32).toInt())
                    }
                    node(android.view.View.NO_ID)
                }
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(root)
            val r = found.getOrNull(nth) ?: return println("LOOK: \"$text\" isn't there")
            val t = android.os.SystemClock.uptimeMillis()
            for (a in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP))
                root.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + 50, a, r.exactCenterX(), r.exactCenterY(), 0))
        }
        draw("details") { vm.lastBackupFailed = null; vm.lastRestore = null; shadowOf(Looper.getMainLooper()).idle(); press("Details") }
        draw("question") { vm.lastBackup = cloud; vm.lastBackupFailed = null; vm.lastRestore = null; shadowOf(Looper.getMainLooper()).idle(); press("Start"); shadowOf(Looper.getMainLooper()).idle(); vm.cloudNeed = 3_400_000_000 }
    }
}
