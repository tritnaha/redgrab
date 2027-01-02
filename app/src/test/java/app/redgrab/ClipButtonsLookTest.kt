package app.redgrab

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Insets
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.redgrab.ui.PlayerScreen
import app.redgrab.ui.RedGrabTheme
import app.redgrab.ui.SettingsGroup
import app.redgrab.ui.SettingsScreen
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Draws the buttons over a clip in every form the settings give them, and those settings, on the computer: the real screens with
 * made-up clips, on a phone 384 dp wide with Android's bars drawn over them. For judging the look; only with LOOKS set, as
 * [BackupLookTest]. The pictures go to app/build/looks.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = LookPhone.UPRIGHT)
class ClipButtonsLookTest {
    companion object {
        @org.junit.BeforeClass @JvmStatic fun onlyWhenAskedFor() = assumeTrue("LOOKS isn't set", System.getenv("LOOKS") != null)
        private val THEMES = listOf("redgrab", "spines", "contact", "house", "atlas")
    }

    /** Settings → Browsing → Full screen, in each theme that has a look of its own, at the normal and the largest font. */
    @Test fun theSettings() {
        val vm = Vms.of(RuntimeEnvironment.getApplication() as RedGrabApp)
        for (font in listOf(1f, 2f)) {
            val phone = LookPhone(LookPhone.UPRIGHT, font)
            phone.show(vm) { SettingsScreen(vm, {}, {}, false) }
            vm.settingsPage = SettingsGroup.Browsing; vm.settingsQuery = "hide the buttons"
            for (theme in THEMES) { vm.changeTheme(theme); phone.draw("clip-settings-$theme-font${font.toInt()}") }
            phone.close()
        }
    }

    /** The details: the description closed and opened, and niches and tags that are followed after those that aren't. */
    @Test fun theDetails() {
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        val vm = Vms.of(app); LookPhone.library(vm, app); val lib = vm.library
        lib.prefs.token = "t"; lib.prefs.userAgent = "ua"; vm.signedIn = true; vm.offline = false
        lib.learnNiches(mapOf("a" to "Slow landscapes", "b" to "Night Owls", "c" to "Sea views")); lib._state.update { s -> s.copy(clips = s.clips.map { it.copy(niches = listOf("Slow landscapes", "Night Owls", "Sea views")) }) }
        vm.discover = vm.discover.copy(niches = listOf(NicheInfo("a", "Slow landscapes", null, 20, 6), NicheInfo("c", "Sea views", null, 20, 6)), nichesLoaded = true); vm.followedTags = listOf("hills", "morning")
        for (font in listOf(1f, 2f)) for (turned in listOf(false, true)) {
            val phone = LookPhone(if (turned) LookPhone.SIDEWAYS else LookPhone.UPRIGHT, font); val name = "details-${if (turned) "turned" else "upright"}-font${font.toInt()}"
            phone.clip(vm, if (turned) "wide" else "tall", turned); vm.changePlayerInfo(true); phone.bars(true)
            check(phone.nodes(merged = false).none { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { "every four seconds" in it.text } == true }) { "the description is there before it is asked for" }
            phone.draw("$name-closed"); phone.press("Description"); phone.draw("$name-open")
            check(phone.nodes(merged = false).any { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { "every four seconds" in it.text } == true }) { "it doesn't open" }
            vm.player = null; phone.pass(50); phone.close()
        }
    }

    /** The most buttons there can be: a saved clip the picture check has something against, opened from what was hidden. */
    @Test fun theMostButtons() {
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        val vm = Vms.of(app); LookPhone.library(vm, app); val want = DislikeWords.of(DislikeWords.BLACK_MAN); vm.switchKind(want, true)
        for (font in listOf(1f, 1.3f, 2f)) {
            val phone = LookPhone(LookPhone.UPRIGHT, font); phone.clip(vm, "tall"); vm.changePlayerInfo(true); phone.bars(true)
            val why = Why(Why.Kind.Picture, "Black men", Disliked.Kind(want).key); val c = vm.library.state.value.clips.first { it.id == "tall" }
            vm.player = vm.player!!.copy(leftOut = true); vm.discover = vm.discover.copy(loaded = listOf(c), items = emptyList(), out = mapOf("tall" to why)); phone.pass(200)
            phone.draw("clip-most-buttons-font$font"); vm.player = null; phone.pass(50); phone.close()
        }
    }

    /** Android's bar or not, the name and tags or not, the details open or closed; upright and turned. */
    @Test fun theForms() {
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        val vm = Vms.of(app)
        LookPhone.library(vm, app)
        for (font in listOf(1f, 2f)) for (turned in listOf(false, true)) {
            val phone = LookPhone(if (turned) LookPhone.SIDEWAYS else LookPhone.UPRIGHT, font)
            phone.clip(vm, if (turned) "wide" else "tall", turned)
            for (bar in listOf(true, false)) for (names in listOf(false, true)) for (info in listOf(false, true)) {
                if (info && names) continue // (The details have the name and the tags anyway.)
                vm.changeAndroidBar(bar); vm.changeNamesOnClip(names); vm.changePlayerInfo(info); phone.bars(bar)
                phone.draw("clip-${if (turned) "turned" else "upright"}-${if (bar) "bar" else "nobar"}${if (names) "-names" else ""}${if (info) "-details" else ""}-font${font.toInt()}")
            }
            vm.changeNamesOnClip(true); vm.changePlayerInfo(false)
            if (font == 1f) for (theme in THEMES.drop(1)) {
                vm.changeTheme(theme); vm.changeAndroidBar(false); phone.bars(false)
                phone.draw("clip-${if (turned) "turned" else "upright"}-$theme")
            }
            vm.changeTheme(THEMES[0]); vm.player = null; phone.pass(50); phone.close()
        }
    }
}

/** A phone on the computer for the drawing tests: a real screen in it, and Android's bars over it as the app would find them. */
internal class LookPhone(qualifiers: String, font: Float = 1f) {
    // Frames of its own: Compose's shared ones stop when a second test in the same process starts.
    private val frames = BroadcastFrameClock()
    private val job = Job()
    private val noRoute = NoRoute().apply { before() }
    private val controller = run {
        System.setProperty("roborazzi.test.record", "true")
        RuntimeEnvironment.setQualifiers(qualifiers); RuntimeEnvironment.setFontScale(font)
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java)
    }
    val activity: ComponentActivity = controller.get().apply { setTheme(android.R.style.Theme_Material_NoActionBar) }
    val root: View get() = activity.window.decorView
    private val density get() = activity.resources.displayMetrics.density
    private val over: Bars
    private var narrow by mutableStateOf(false)
    private var first = true

    /** What is in the window. It hands on the bars that were asked for, whatever this pretended Android says of its own. */
    private val stage: Stage

    init {
        controller.setup()
        WindowCompat.setDecorFitsSystemWindows(activity.window, false); activity.window.isNavigationBarContrastEnforced = false
        over = Bars(activity); stage = Stage(activity)
    }

    private class Stage(c: Context) : FrameLayout(c) {
        var bars: WindowInsets? = null
        override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets = super.dispatchApplyWindowInsets(bars ?: insets)
    }

    fun show(vm: MainViewModel, content: @Composable () -> Unit) {
        val scope = CoroutineScope(Handler(Looper.getMainLooper()).asCoroutineDispatcher() + frames + job)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        activity.setContentView(stage.apply {
            addView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent { RedGrabTheme(vm.themeId) { Box { Box(if (narrow) Modifier.fillMaxHeight().requiredWidth(200.dp) else Modifier.fillMaxSize()) { content() } } } }
            })
            addView(over)
        })
        controller.windowFocusChanged(true)
        bars(true)
    }

    /** Opens clip [id] of [library] with the screen to itself; [turned]: by its "Turn sideways" button. */
    fun clip(vm: MainViewModel, id: String, turned: Boolean = false, fill: Boolean = true) {
        val ids = vm.library.state.value.originals.map { it.id }
        vm.changePlayerFill(fill); vm.changeHideButtons(0); vm.changePlayerInfo(false)
        vm.player = PlayerSession(ids, ids.indexOf(id))
        narrow = turned // (That button is there on an upright screen only.)
        show(vm) { vm.player?.let { PlayerScreen(vm, it) } }
        if (turned) { press("Turn sideways"); narrow = false; pass(200); tap(0.5, 0.5) }
    }

    fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(minOf(left, 25), TimeUnit.MILLISECONDS); left -= 25
            frames.sendFrame(SystemClock.uptimeNanos()); shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** What accessibility sees; [merged]: a button with its label as one. */
    fun nodes(merged: Boolean = false): List<SemanticsNode> {
        fun walk(v: View): RootForTest? = v as? RootForTest ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { walk(g.getChildAt(it)) } }
        val screen = walk(root)!!; screen.measureAndLayoutForTest()
        return screen.semanticsOwner.getAllSemanticsNodes(mergingEnabled = merged)
    }
    /** Scrolls whatever can be scrolled to its end, in every window: a sheet has one of its own. */
    fun toEnd() {
        fun walk(v: View): List<RootForTest> = if (v is RootForTest) listOf(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { walk(g.getChildAt(it)) } }.orEmpty()
        val g = Class.forName("android.view.WindowManagerGlobal").let { c -> c.getMethod("getInstance").invoke(null).let { i -> c.getDeclaredField("mViews").apply { isAccessible = true }.get(i) } } as List<*>
        g.flatMap { walk(it as View) }.flatMap { r -> r.measureAndLayoutForTest(); r.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.forEach { it.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, 100_000f) }
        pass(1500)
    }
    fun press(what: String) {
        fun there() = nodes(merged = true).firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(what) == true || it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == what } == true }
        repeat(100) { if (there() == null) { Thread.sleep(20); pass(25) } } // (a clip's shape is known once its file was looked for)
        (there() ?: error("no \"$what\"")).config[SemanticsActions.OnClick].action!!.invoke(); pass(250)
    }
    fun tap(x: Double, y: Double) {
        val t = SystemClock.uptimeMillis()
        for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            root.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, (root.width * x).toFloat(), (root.height * y).toFloat(), 0)); pass(50)
        }
        pass(300)
    }

    /** Android's bars, there or gone; at the bottom its three buttons (beside a screen that is sideways), or the line of gestures. */
    fun bars(there: Boolean, gestures: Boolean = false) {
        fun px(dp: Int) = (dp * density).toInt()
        val side = root.width > root.height
        val camera = if (side) Insets.of(px(34), 0, 0, 0) else Insets.of(0, px(34), 0, 0)
        val status = Insets.of(0, px(if (side) 24 else 34), 0, 0)
        val nav = if (gestures) Insets.of(0, 0, 0, px(24)) else if (side) Insets.of(0, 0, px(48), 0) else Insets.of(0, 0, 0, px(48))
        val b = WindowInsets.Builder().setInsets(WindowInsets.Type.displayCutout(), camera).setInsetsIgnoringVisibility(WindowInsets.Type.displayCutout(), camera)
        for ((type, size) in listOf(WindowInsets.Type.statusBars() to status, WindowInsets.Type.navigationBars() to nav))
            b.setInsets(type, if (there) size else Insets.NONE).setInsetsIgnoringVisibility(type, size).setVisible(type, there)
        stage.bars = b.build(); stage.dispatchApplyWindowInsets(stage.bars!!)
        over.set(there, gestures, status.top, nav)
        pass(200)
    }

    fun draw(name: String) {
        pass(2_500) // (The arrows at the sides are gone by then.)
        // (The clip's picture is asked for when it is first drawn, and read beside the main thread.)
        if (first) { captureScreenRoboImage("build/looks/$name.png"); repeat(100) { Thread.sleep(20); pass(25) } }
        first = false
        repeat(15) { Thread.sleep(20); pass(25) }
        captureScreenRoboImage("build/looks/$name.png")
    }

    fun close() { pass(50); job.cancel(); controller.pause().stop().destroy(); noRoute.after() }

    /** The clock and Android's three buttons, so that what lies under them is seen to. */
    private class Bars(c: Context) : View(c) {
        private var there = false; private var gestures = false; private var top = 0; private var nav = Insets.NONE
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun set(there: Boolean, gestures: Boolean, top: Int, nav: Insets) { this.there = there; this.gestures = gestures; this.top = top; this.nav = nav; invalidate() }
        override fun onDraw(c: Canvas) {
            if (!there) return
            val d = resources.displayMetrics.density
            p.style = Paint.Style.FILL; p.color = Color.WHITE; p.textSize = 14 * d
            c.drawText("12:30", 24 * d, top - 9 * d, p); c.drawRect(width - 48 * d, top - 19 * d, width - 28 * d, top - 9 * d, p)
            if (gestures) { c.drawRoundRect(width / 2f - 54 * d, height - 14 * d, width / 2f + 54 * d, height - 10 * d, 2 * d, 2 * d, p); return }
            p.color = 0x66000000
            if (nav.right > 0) c.drawRect((width - nav.right).toFloat(), 0f, width.toFloat(), height.toFloat(), p) else c.drawRect(0f, (height - nav.bottom).toFloat(), width.toFloat(), height.toFloat(), p)
            p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d
            for (i in 0..2) {
                val x = if (nav.right > 0) width - nav.right / 2f else width * (i + 1) / 4f
                val y = if (nav.right > 0) height * (3 - i) / 4f else height - nav.bottom / 2f
                when (i) {
                    0 -> for (k in -1..1) c.drawLine(x + k * 5 * d, y - 7 * d, x + k * 5 * d, y + 7 * d, p)
                    1 -> c.drawRoundRect(x - 7 * d, y - 7 * d, x + 7 * d, y + 7 * d, 3 * d, 3 * d, p)
                    else -> c.drawPath(Path().apply { moveTo(x + 4 * d, y - 7 * d); lineTo(x - 4 * d, y); lineTo(x + 4 * d, y + 7 * d) }, p)
                }
            }
        }
    }

    companion object {
        /** A narrow phone of today with a sharp screen, held upright and sideways. */
        const val UPRIGHT = "w384dp-h832dp-port-450dpi"
        const val SIDEWAYS = "w832dp-h384dp-land-450dpi"

        /** Made-up clips: "tall" and "wide" are saved and have everything a clip can have, "tallcopy" is an edit of "tall", "new" isn't saved. */
        fun library(vm: MainViewModel, app: RedGrabApp) {
            fun picture(name: String, w: Int, h: Int): String {
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG)
                p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(0xFF6FA8DC.toInt(), 0xFFF6D7A7.toInt(), 0xFFE9EEF2.toInt()), null, Shader.TileMode.CLAMP)
                c.drawPaint(p); p.shader = null
                for (i in 0..3) {
                    p.color = listOf(0xFF8FB3A5, 0xFF5E8C6A, 0xFF9DBF7C, 0xFFE4E7D0)[i].toInt()
                    c.drawPath(Path().apply {
                        moveTo(0f, h.toFloat())
                        for (x in 0..w step 8) lineTo(x.toFloat(), h * (0.45f + i * 0.13f) + h * 0.06f * kotlin.math.sin(x * 6.0 / w + i * 1.7).toFloat())
                        lineTo(w.toFloat(), h.toFloat()); close()
                    }, p)
                }
                return File(app.cacheDir, "$name.png").apply { outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.toURI().toString().replace("file:/", "file:///")
            }
            // Something to play that needs no decoder: twenty seconds of silence, as the saved file of each.
            val dir = PrivateDocs.dir(app)
            val silence = java.nio.ByteBuffer.allocate(44 + 320_000).order(java.nio.ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + 320_000).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16).put("data".toByteArray()).putInt(320_000).array()
            for (name in listOf("tall-hd.mp4", "wide-hd.mp4", "wide-sd.mp4", "tall-edit.mp4", "new.mp4")) File(dir, name).writeBytes(silence)
            val place = app.packageManager.resolveContentProvider(PrivateDocs.AUTHORITY, 0)!!
            val docs = Robolectric.buildContentProvider(PrivateDocs::class.java).create(place).get()
            org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(PrivateDocs.AUTHORITY, Door(docs).also { it.attachInfo(app, place) })
            vm.library.prefs.folderUri = PrivateDocs.TREE
            val online = "file://${File(dir, "new.mp4").path}"
            val tall = Clip(id = "tall", hd = online, sd = online, thumb = picture("tall", 900, 1600), duration = 20.0, width = 1080, height = 1920, hasAudio = true,
                user = "the_northlight_timelapse_studio", created = 1, sources = setOf("Liked"), views = 1_284_120, cols = setOf("c1"),
                tags = listOf("hills", "morning", "timelapse", "sunrise over the valley", "drone", "autumn", "fog", "mountains"), niches = listOf("Slow landscapes"), nicheIds = listOf("slow-landscapes"),
                description = "The valley at sunrise, one picture every four seconds, from the first light until the fog has gone from between the hills on the far side.")
            val wide = tall.copy(id = "wide", thumb = picture("wide", 1600, 900), width = 1920, height = 1080)
            val edit = tall.copy(id = "tallcopy", copyOf = "tall", copyFile = "tall-edit.mp4", copyNote = "Trimmed", created = 2)
            val new = wide.copy(id = "new", cols = emptySet(), sources = setOf("Online"), user = "someone")
            vm.library._state.value = LibraryState(clips = listOf(tall, edit, wide, new), qualities = mapOf("tall" to setOf(Quality.HD), "wide" to setOf(Quality.HD, Quality.SD)),
                sizes = mapOf("tall" to 48_300_000L, "wide" to 112_000_000L, "tallcopy" to 9_100_000L), localCollections = listOf(LocalCollection("c1", "Evenings", 0, 1)))
        }
    }
}
