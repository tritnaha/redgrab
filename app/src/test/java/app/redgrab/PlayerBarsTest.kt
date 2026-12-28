package app.redgrab

import android.graphics.Insets
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.WindowCompat
import app.redgrab.ui.PlayerScreen
import app.redgrab.ui.RedGrabTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** The buttons over a clip that has the screen to itself, in the real clip view on the computer (with pictures: a video needs a decoder). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = "w412dp-h915dp-420dpi")
class PlayerBarsTest {
    private lateinit var vm: MainViewModel
    private lateinit var activity: ComponentActivity
    private lateinit var window: org.robolectric.android.controller.ActivityController<ComponentActivity>
    private lateinit var clips: List<Clip>
    private val root get() = activity.window.decorView
    private val frames = BroadcastFrameClock()
    private val job = Job()
    private val nav = 126 // 48 dp: Android's three buttons

    @Before fun open() {
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, ComponentActivity::class.java))
        vm = MainViewModel(app)
        clips = (0..2).map { i ->
            Clip(id = "chan$i", hd = "file:///nowhere/$i.gif", sd = null, thumb = null, duration = 0.0, width = 900, height = 1600, hasAudio = false,
                user = "somebody$i", created = 1L + i, sources = setOf("4chan"), tags = listOf("hills$i"))
        }
        check(clips.all { it.isImage }) { "the sample clips aren't pictures" }
        vm.changePlayerFill(true)
        show(clips)
        val c = Robolectric.buildActivity(ComponentActivity::class.java)
        activity = c.get().apply { setTheme(android.R.style.Theme_Material_NoActionBar) }
        c.setup()
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        // Frames of its own: Compose's shared ones stop when a second test in the same process starts.
        val scope = CoroutineScope(Handler(Looper.getMainLooper()).asCoroutineDispatcher() + frames + job)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        activity.setContentView(ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent { RedGrabTheme(vm.themeId) { vm.player?.let { PlayerScreen(vm, it) } } }
        })
        c.windowFocusChanged(true); window = c
        pass(200)
    }
    private fun show(list: List<Clip>, at: Int = 1) { vm.player = PlayerSession(list.map { it.id }, at, list.associateBy { it.id }) }

    @After fun close() { app.redgrab.ui.PlayerBars.ms = null; vm.player = null; pass(50); job.cancel() }

    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(minOf(left, 25), TimeUnit.MILLISECONDS); left -= 25
            frames.sendFrame(SystemClock.uptimeNanos()); shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** Where what says [text] (or is described so) is on the screen. */
    private fun find(text: String): Rect? {
        fun walk(v: View): RootForTest? = v as? RootForTest ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { walk(g.getChildAt(it)) } }
        val screen = walk(root)!!; screen.measureAndLayoutForTest()
        return screen.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).firstOrNull { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true || n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
        }?.boundsInWindow?.let { Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) }
    }
    private fun buttons() = find("Close") != null && find("WhatsApp") != null
    private fun gone() = find("Close") == null && find("WhatsApp") == null
    private fun touch(action: Int, x: Float, y: Float, down: Long) = root.dispatchTouchEvent(MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0))
    private fun tap(x: Double, y: Double = 0.45) {
        val t = SystemClock.uptimeMillis(); val px = (root.width * x).toFloat(); val py = (root.height * y).toFloat()
        touch(MotionEvent.ACTION_DOWN, px, py, t); pass(50); touch(MotionEvent.ACTION_UP, px, py, t); pass(250)
    }
    private fun swipe(from: Double, to: Double) {
        val t = SystemClock.uptimeMillis(); val y = root.height * 0.45f
        touch(MotionEvent.ACTION_DOWN, (root.width * from).toFloat(), y, t)
        for (i in 1..8) { pass(50); touch(MotionEvent.ACTION_MOVE, (root.width * (from + (to - from) * i / 8)).toFloat(), y, t) }
        touch(MotionEvent.ACTION_UP, (root.width * to).toFloat(), y, t); pass(250)
    }
    private val at get() = vm.player?.index
    /** For what is read off the main thread: that takes real time, not the test's. */
    private fun until(what: String, ok: () -> Boolean) { repeat(250) { if (ok()) return; Thread.sleep(20); pass(25) }; error(what) }
    /** Whether the app has asked for Android's own bars to be there (what is hidden for a clip has to come back after it). */
    private fun androids(): Boolean {
        val c = activity.window.insetsController!!
        val asked = c.javaClass.getMethod("getRequestedVisibleTypes").apply { isAccessible = true }.invoke(c) as Int
        val nav = asked and WindowInsets.Type.navigationBars() != 0
        assertEquals("one of Android's bars without the other", nav, asked and WindowInsets.Type.statusBars() != 0)
        return nav
    }

    @Test fun theFirstTapOnlyBringsTheButtonsBackWhereverItLands() {
        for (x in listOf(0.03, 0.2, 0.5, 0.8, 0.97)) {
            pass(3_000); assertTrue("they don't leave", gone())
            tap(x)
            assertTrue("a tap at $x doesn't bring them back", buttons())
            assertEquals("a tap at $x did something else too", 1, at)
        }
        // Also where the hidden buttons and bars are.
        for (y in listOf(0.01, 0.03, 0.75, 0.88, 0.95, 0.99)) for (x in listOf(0.05, 0.35, 0.65, 0.93)) {
            pass(3_000); assertTrue("they don't leave", gone()); val before = listOf(vm.player, vm.playerFill, vm.playerInfo, vm.playMuted, vm.shareChoice, vm.editingInfo)
            tap(x, y); assertTrue("a tap at $x, $y doesn't bring them back", buttons())
            assertEquals("a tap at $x, $y did something else too", before, listOf(vm.player, vm.playerFill, vm.playerInfo, vm.playMuted, vm.shareChoice, vm.editingInfo))
        }
        // With them there the sides change clips, one after the other, and they stay meanwhile.
        tap(0.97); assertEquals(2, at); assertTrue(buttons())
        pass(1_500); tap(0.03); assertEquals(1, at); assertTrue(buttons())
        pass(1_500); tap(0.03); assertEquals(0, at); assertTrue("a touch doesn't keep them", buttons())
        // A swipe goes on without them and brings none.
        pass(3_000); assertTrue(gone())
        swipe(0.8, 0.2); assertEquals("a swipe doesn't go on", 1, at); assertTrue("a swipe brought them", gone())
        swipe(0.2, 0.8); assertEquals("a swipe doesn't go back", 0, at)
    }

    @Test fun theyStayAsLongAsTheSettingSays() {
        assertEquals("2.5 seconds unless something else is chosen", 2_500, vm.hideButtonsMs)
        for (ms in listOf(2_500, 1_500, 5_000)) {
            vm.changeHideButtons(ms); pass(6_000); assertTrue(gone())
            tap(0.5) // (0.25 s of the time is over when this comes back)
            pass(ms - 600L); assertTrue("gone before $ms", buttons())
            pass(900); assertTrue("still there after $ms", gone())
        }
        vm.changeHideButtons(0); tap(0.5); pass(60_000)
        assertTrue("they leave although the setting says never", buttons())
        assertEquals("the setting isn't kept", 0, Prefs(activity).hideButtonsMs)
        vm.changeHideButtons(1_500); pass(2_000); assertTrue("a time chosen while they are there isn't kept to", gone())
        // Without the window (a question, a menu, the lock) the time stands still, and starts again with it.
        vm.changeHideButtons(2_500); tap(0.5); window.windowFocusChanged(false); pass(20_000); assertTrue("they leave under a question", buttons())
        window.windowFocusChanged(true); pass(2_000); assertTrue("they leave at once after a question", buttons()); pass(1_000); assertTrue("they stay for good after a question", gone())
        // What the emulator test sets instead counts at once, and so does taking it back.
        tap(0.5); app.redgrab.ui.PlayerBars.ms = 20_000; pass(10_000); assertTrue("the test's own time isn't used", buttons())
        app.redgrab.ui.PlayerBars.ms = null; vm.changeHideButtons(0); pass(30_000); assertTrue("never isn't noticed after the test's own time", buttons())
    }

    /** Over a clip that is still being looked at they stay, as over one that is paused, and have their time once it is there. */
    @Test fun theyStayWhileAClipIsCovered() {
        val held = kotlinx.coroutines.CompletableDeferred<Unit>(); val men = DislikeWords.BLACK_MAN
        // As far from that kind as a picture can be.
        val far = LookHeads.read(activity.assets.open(LookHeads.NUMBERS).readBytes(), activity.assets.open(LookHeads.ABOUT).reader().readText()).trained(men)!!.w.let { w -> FloatArray(w.size) { -w[it] } }
        PictureCheck.forTests = object : Looker {
            override suspend fun picture(c: Clip): FloatArray? { held.await(); return far }
            override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
            override suspend fun sentence(s: String): FloatArray? = null
        }
        try {
            vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(DislikeWords.of(men)), 1)) }; until("the check isn't on") { vm.gate.on }
            fun open(at: Int) { vm.player = PlayerSession(clips.map { it.id }, at, clips.associate { it.id to it.copy(thumb = "file:///nowhere/${it.id}.jpg") }, browsed = true); pass(200) }
            open(0); assertEquals(ClipCheck.Waiting, vm.checkOpen(clips[0])); if (gone()) tap(0.5); pass(20_000); assertTrue("they leave a clip that isn't there yet", buttons())
            // A swipe on to another one that waits.
            swipe(0.8, 0.2); assertEquals("a clip that waits is skipped", 1, at); assertEquals(ClipCheck.Waiting, vm.checkOpen(clips[1])); pass(20_000); assertTrue(buttons())
            held.complete(Unit); pass(200); assertEquals(ClipCheck.Fine, vm.checkOpen(clips[1])); pass(1_800); assertTrue("they leave at once when it is there", buttons()); pass(1_000); assertTrue("they stay for good", gone())
        } finally { held.complete(Unit); PictureCheck.forTests = null; vm.gate.stop(); vm.learnJob?.cancel(); vm.viewJob?.cancel(); vm.modelJob?.cancel() }
    }

    /** With a screen reader nothing leaves by itself: there would be nothing left to find. */
    @Test fun theyStayForAScreenReader() {
        shadowOf(activity.getSystemService(android.view.accessibility.AccessibilityManager::class.java)).apply { setEnabled(true); setTouchExplorationEnabled(true) }
        pass(2_600); show(clips, 0); pass(200); if (gone()) tap(0.5); pass(30_000)
        assertTrue("they leave with a screen reader on", buttons())
    }

    /** Android's bars go and come with the buttons, or stay away; whichever way the clip view ends, they are there again. */
    @Test fun androidsBarsAreAlwaysBackAfterwards() {
        assertTrue("away while the buttons are there", androids())
        pass(3_000); assertTrue(gone()); assertFalse("still there without the buttons", androids())
        tap(0.5); assertTrue("not back with the buttons", androids())
        fun ends(how: String, end: () -> Unit) { end(); pass(200); assertTrue("$how doesn't close it", vm.player == null); assertTrue("Android's bars are gone after $how", androids()); show(clips); pass(200) }
        pass(3_000); ends("closing without the buttons") { vm.closePlayer() }
        pass(3_000); ends("Android's Back") { activity.onBackPressedDispatcher.onBackPressed() }
        pass(3_000); ends("SFW mode") { vm.changeSfw(true) }; vm.changeSfw(false)
        vm.changeAndroidBar(false); pass(200); assertTrue(buttons()); assertFalse("there although switched off", androids())
        ends("the app's own Back") { press("Back") }
        // In full screen it is the same setting; the smaller view always has them.
        vm.changePlayerFill(false); pass(200); assertTrue("the smaller view has no bars", androids())
        press("Full screen"); tap(0.5); assertTrue(buttons()); assertFalse("full screen brings them although switched off", androids())
        vm.changeAndroidBar(true); pass(200); assertTrue("full screen doesn't bring them although switched on", androids())
        pass(3_000); assertFalse("full screen keeps them without the buttons", androids())
        // Android's Back does what the app's own does: from full screen to the smaller view, then out.
        activity.onBackPressedDispatcher.onBackPressed(); pass(200); assertTrue("Back closed the clip from full screen", vm.player != null); assertTrue(androids())
        ends("Android's Back from the smaller view") { activity.onBackPressedDispatcher.onBackPressed() }
    }

    /** They are there for another reason than a tap (a clip that failed, the smaller view): after that they have their time like after a tap. */
    @Test fun theyDontGoAtOnceAfterAFailedClipOrTheSmallerView() {
        val broken = clips[1].copy(hd = null, copyFile = "gone.gif", sources = setOf("Imported"))
        vm.player = null; pass(100); show(listOf(clips[0], broken, clips[2]), 0); pass(3_000); assertTrue(gone())
        val why = "The file is missing from the save folder."
        swipe(0.8, 0.2); until("the broken clip doesn't fail") { find(why) != null }; pass(8_000); assertEquals(1, at); assertTrue("they leave a clip that failed", buttons()); assertTrue(androids())
        tap(0.97); assertEquals(2, at); until("the next clip fails too") { find(why) == null }; pass(1_000); assertTrue("they go at once after a clip that failed", buttons()); pass(3_000); assertTrue(gone())
        // A wide clip turned sideways, on to an upright one (the smaller view), and that one filled.
        val wide = clips[1].copy(width = 1600, height = 900)
        vm.player = null; vm.changePlayerFill(false); pass(100); show(listOf(clips[0], wide, clips[2])); pass(200)
        press("Turn sideways"); assertTrue(gone()); assertFalse(androids())
        swipe(0.8, 0.2); pass(300); assertTrue("the smaller view has no buttons", buttons()); assertTrue(androids())
        press("Fill the screen"); assertTrue("they go at once when the clip fills the screen", buttons()); pass(3_000); assertTrue(gone())
    }

    /** A video: paused they stay, and leaving the app pauses it. (Nothing is decoded here; what counts is whether it is to play.) */
    @Test fun theyStayWhileAVideoIsPaused() {
        val file = java.io.File("src/androidTest/assets/sample.mp4").absoluteFile; check(file.exists())
        val videos = (0..2).map { clips[it].copy(id = "video$it", hd = "file://$file", duration = 8.0, sources = setOf("Liked")) }
        vm.player = null; pass(100); show(videos); pass(3_000); assertTrue("they don't leave a video", gone())
        tap(0.5); assertTrue(buttons()); pass(700); assertTrue("the first tap paused it", find("Paused") == null)
        // (The file is opened in real time, which on a busy computer is longer than the time passed here; until then it says "loading".)
        tap(0.5); until("it isn't paused") { find("Paused") != null }; pass(20_000); assertTrue("they leave while it is paused", buttons()); assertTrue("it isn't paused any more", find("Paused") != null); assertTrue(androids())
        tap(0.5); pass(3_000); assertTrue("they stay once it plays again", gone())
        window.pause(); pass(200); window.resume(); pass(5_000); assertTrue("not there after leaving the app", buttons()); assertTrue(androids())
        tap(0.97); assertEquals(2, at); repeat(10) { Thread.sleep(20); pass(100) }; assertTrue("they go at once with the next clip after leaving the app", buttons())
    }

    @Test fun theNameAndTagsAreAmongTheDetailsUnlessTheGridIsBehindTheClip() {
        assertTrue(buttons())
        assertTrue("the name covers the clip", find("somebody1") == null); assertTrue("the tags cover the clip", find("hills1") == null)
        vm.changePlayerInfo(true); pass(200)
        assertTrue("the details have no name", find("somebody1") != null); assertTrue("the details have no tags", find("hills1") != null)
        vm.changePlayerInfo(false); vm.changePlayerFill(false); pass(200)
        assertTrue("the smaller view has no name", find("somebody1") != null); assertTrue("the smaller view has no tags", find("hills1") != null)
        pass(20_000); assertTrue("they leave the smaller view", buttons())
    }

    /** Android's bars, there or hidden: its three buttons at [at], the status bar, and a camera cut-out at [cut]. */
    private fun bar(there: Boolean, at: Insets = Insets.of(0, 0, 0, nav), status: Int = 0, cut: Insets = Insets.NONE) {
        val b = WindowInsets.Builder().setInsets(WindowInsets.Type.displayCutout(), cut).setInsetsIgnoringVisibility(WindowInsets.Type.displayCutout(), cut)
        for ((type, its) in listOf(WindowInsets.Type.navigationBars() to at, WindowInsets.Type.statusBars() to Insets.of(0, status, 0, 0)))
            b.setInsets(type, if (there) its else Insets.NONE).setInsetsIgnoringVisibility(type, its).setVisible(type, there)
        root.dispatchApplyWindowInsets(b.build())
        pass(100)
    }
    private fun press(text: String) = (find(text) ?: error("no \"$text\"")).let { tap(it.exactCenterX().toDouble() / root.width, it.exactCenterY().toDouble() / root.height) }

    /** Android's bar comes back a moment after the buttons: they are drawn where they stay, above it. In full screen too. */
    @Test fun theButtonsDontMoveWhenAndroidsBarComes() {
        fun still(what: String) {
            bar(false)
            val before = find("WhatsApp") ?: error("no buttons $what")
            assertTrue("under Android's bar $what: $before of ${root.height}", before.bottom <= root.height - nav)
            bar(true)
            assertEquals("they moved $what", before, find("WhatsApp"))
            assertTrue("a second way back $what", find("Back") == null)
        }
        fun clip(v: View = root): View? = v as? androidx.media3.ui.PlayerView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { clip(g.getChildAt(it)) } }
        // (Its middle: over a picture the place of the video has no size.)
        fun middle() = run { find("Close"); clip()!!.parent as View }.let { (it.left + it.right) / 2 to (it.top + it.bottom) / 2 }
        for (there in listOf(false, true)) { bar(there, status = 90); assertEquals("the clip itself moves with Android's bars", root.width / 2 to root.height / 2, middle()) }
        still("over a clip that fills the screen")
        assertTrue("a full-screen button where nothing is left to make bigger", find("Full screen") == null)
        vm.changePlayerFill(false); pass(200); bar(true)
        press("Full screen"); assertTrue("full screen keeps them", gone())
        tap(0.5); still("in full screen")
        press("Leave full screen"); assertTrue("full screen isn't left", find("Full screen") != null)
    }

    /** Clear of Android's bar and of the camera wherever they are, once and not twice; the strips kept for them take no tap for the clip. */
    @Test fun theButtonsAreClearOfAndroidsBarAndTheCameraOnEverySide() {
        fun box(what: String): Rect = find(what) ?: error("no $what")
        bar(false); val left = box("Close").left; val right = root.width - box("Show details").right; val low = root.height - box("WhatsApp").bottom - nav; val first = box("WhatsApp").left; val high = box("Close").top
        for (own in listOf(false, true)) for (there in if (own) listOf(false) else listOf(false, true)) {
            vm.changeAndroidBar(!own); pass(100); val how = "own Back $own, bars $there"; fun kept(px: Int) = if (own) 0 else px
            fun sides(what: String, l: Int, t: Int, r: Int, b: Int) {
                if (gone()) tap(0.5)
                assertEquals("$what, $how", listOf(left + l, high + t, right + r, low + b, first + l), listOf(box("Close").left, box("Close").top, root.width - box("Show details").right, root.height - box("WhatsApp").bottom, box("WhatsApp").left))
            }
            bar(there, status = 90, cut = Insets.of(0, 100, 0, 0)); sides("upright", 0, 100, 0, kept(nav))
            bar(there, at = Insets.of(0, 0, 0, 63), status = 90, cut = Insets.of(0, 60, 0, 0)); sides("a gesture bar", 0, if (own) 60 else 90, 0, kept(63))
            bar(there, at = Insets.of(0, 0, nav, 0), status = 63, cut = Insets.of(90, 0, 0, 0)); sides("sideways, the camera left", 90, kept(63), kept(nav), 0)
            bar(there, at = Insets.of(nav, 0, 0, 0), status = 63, cut = Insets.of(0, 0, 90, 0)); sides("sideways, the camera right", kept(nav), kept(63), 90, 0)
            bar(there, at = Insets.of(0, 0, nav, 0), status = 63, cut = Insets.of(0, 0, 90, 0)); sides("sideways, both on the right", 0, kept(63), if (own) 90 else nav, 0)
        }
        // A second tap where Android's bar is only just coming, or on the strip beside the camera, isn't one for the next clip.
        // (They are up first: hiding and showing the bars makes the test's Android send insets of its own.)
        vm.changeHideButtons(0); vm.changeAndroidBar(true); pass(100); if (gone()) tap(0.5); bar(false, status = 90); assertTrue(buttons())
        tap(0.9, 0.985); assertEquals("a tap where Android's Back is about to be changed the clip", 1, at)
        tap(0.9, 0.01); assertEquals("a tap where the status bar is about to be changed the clip", 1, at)
    }

    /** With Android's bar switched off for it: the buttons at the very bottom, and a Back of their own that does what Android's does. */
    @Test fun withoutAndroidsBarTheButtonsHaveABackOfTheirOwn() {
        vm.changeAndroidBar(false); pass(100); bar(false)
        val low = find("WhatsApp") ?: error("no buttons")
        assertTrue("room is kept for a bar that doesn't come: $low of ${root.height}", low.bottom > root.height - nav)
        val back = find("Back") ?: error("no Back")
        assertTrue("not above the buttons, on the right: $back", back.bottom <= low.top && back.left > root.width * 3 / 4)
        // From full screen to the smaller view first, where Android's bar is; then out.
        vm.changePlayerFill(false); pass(200); assertTrue("the smaller view has a Back too", find("Back") == null)
        press("Full screen"); tap(0.5); press("Back")
        assertTrue("Back closed the clip from full screen", vm.player != null); assertTrue("full screen isn't left", find("Full screen") != null)
        // (Pressed at the edge of its 48 dp, not on the arrow.)
        vm.changePlayerFill(true); pass(200)
        val arrow = find("Back")!!; tap((arrow.exactCenterX() + 55.0) / root.width, (arrow.exactCenterY() + 0.0) / root.height)
        assertTrue("Back doesn't close the clip at its rim; it went from clip 1 to $at", vm.player == null)
        // Right beside it: nothing, least of all the next clip (it lies over the side that goes on).
        show(clips); pass(200)
        for ((dx, dy) in listOf(80 to 0, 0 to -75, 0 to 75, -75 to 0)) { tap((arrow.exactCenterX() + dx.toDouble()) / root.width, (arrow.exactCenterY() + dy.toDouble()) / root.height); assertEquals("a near miss of Back by $dx, $dy changed the clip", 1, at) }
    }

    /** Filling the screen while in full screen, then Back: one press closes, not a first one that changes nothing on the screen. */
    @Test fun fullScreenCountsOnlyWhereTheClipDoesntFillTheScreen() {
        vm.changePlayerFill(false); pass(200); press("Full screen"); tap(0.5)
        vm.changePlayerFill(true); vm.changeAndroidBar(false); pass(200)
        press("Back"); assertTrue("Back did something that can't be seen", vm.player == null)
    }

    /** All four forms: Android's bar or not, the name and tags or not. */
    @Test fun theNameAndTagsCanStayWithTheButtons() {
        for (bars in listOf(true, false)) for (names in listOf(true, false)) {
            vm.changeAndroidBar(bars); vm.changeNamesOnClip(names); pass(200)
            assertTrue("buttons", buttons())
            assertEquals("the name, bar $bars", names, find("somebody1") != null); assertEquals("the tags, bar $bars", names, find("hills1") != null)
            assertEquals("a Back of its own, bar $bars", !bars, find("Back") != null)
        }
        val kept = Prefs(activity); assertFalse(kept.androidBar); assertFalse(kept.namesOnClip)
    }
}
