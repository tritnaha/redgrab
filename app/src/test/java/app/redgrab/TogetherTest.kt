package app.redgrab

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import app.redgrab.ui.DiscoverScreen
import app.redgrab.ui.DislikeSheet
import app.redgrab.ui.Hides
import app.redgrab.ui.HidingSheet
import app.redgrab.ui.JudgeScreen
import app.redgrab.ui.PlayerScreen
import app.redgrab.ui.RedGrabTheme
import app.redgrab.ui.SettingsGroup
import app.redgrab.ui.SettingsScreen
import app.redgrab.ui.askDislike
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import kotlin.math.sqrt

/** What was built one by one, together: Dislike, the lists of what is hidden, "Judge clips", conversions, the app lock and SFW mode. Made-up clips, a stand-in for RedGifs and for the picture check. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = "w412dp-h915dp-420dpi")
class TogetherTest {
    @get:org.junit.Rule val noRoute = NoRoute()
    private lateinit var vm: MainViewModel
    private lateinit var activity: ComponentActivity
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val frames = BroadcastFrameClock()
    private val job = Job()
    private var settings by mutableStateOf(false)
    private val feed = Feed.EromeSearch("quiet hills")
    private val men = DislikeWords.of(DislikeWords.BLACK_MAN)
    private val picture get() = LookModel.of(LookHalf.Picture).now
    private val words get() = LookModel.of(LookHalf.Words).now

    private val heads by lazy { LookHeads.read(app.assets.open(LookHeads.NUMBERS).readBytes(), app.assets.open(LookHeads.ABOUT).reader().readText()) }
    /** What clip [id] looks like: it scores [z] on the line for black men, and is like no other clip beside that. */
    private fun scoring(id: String, z: (Cuts) -> Float): FloatArray {
        val l = heads.trained(DislikeWords.BLACK_MAN)!!; val long = sqrt(l.w.sumOf { it.toDouble() * it })
        val a = DoubleArray(512) { l.w[it] / long }
        val r = kotlin.random.Random(id.hashCode()); val b = DoubleArray(512) { r.nextDouble() - .5 }; val along = b.indices.sumOf { b[it] * a[it] }; for (i in b.indices) b[i] -= along * a[i]
        val wide = sqrt(b.sumOf { it * it }); val c = ((z(l.cuts) + l.offset) / long).coerceIn(-1.0, 1.0); val s = sqrt(1 - c * c)
        return FloatArray(512) { (c * a[it] + s * b[it] / wide).toFloat() }
    }
    /** Nothing is heard of this one. */
    private var slow: String? = null
    private val held = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val eye = object : Looker {
        // (The first one can't be read: the description learns nothing from it, and the others score what they are said to.)
        override suspend fun picture(c: Clip) = if (c.id == slow) { held.await(); null } else if (c.id == "er-0") null else scoring(c.id) { when (c.id) { "er-3", "er-5" -> it.sure + .5f; "er-4" -> (it.doubt + it.sure) / 2; else -> it.no - 2 } }
        override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
        override suspend fun sentence(s: String): FloatArray? = null
    }
    private val clips = (0..8).map { i ->
        Clip(id = "er-$i", hd = "https://x.invalid/$i.gif", sd = null, thumb = "file:///nowhere/$i.jpg", duration = 0.0, width = 900, height = 1600, hasAudio = false,
            user = "somebody${i % 6}", created = 1L + i, sources = emptySet(), tags = listOf("hills${i % 6}"))
    }

    @Before fun open() {
        shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, ComponentActivity::class.java))
        android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocateDirect(16))
        vm = MainViewModel(app); vm.offline = false
        LookModel.state(app); LookModel.state(app, LookHalf.Words); picture.value = LookModel.State.Missing; words.value = LookModel.State.Missing
        opened()
        val c = Robolectric.buildActivity(ComponentActivity::class.java)
        activity = c.get().apply { setTheme(android.R.style.Theme_Material_NoActionBar) }
        c.setup()
        // Frames of its own: Compose's shared ones stop when a second test in the same process starts.
        val scope = CoroutineScope(Handler(Looper.getMainLooper()).asCoroutineDispatcher() + frames + job)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        activity.setContentView(ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent { RedGrabTheme(vm.themeId) { Box {
                if (settings) SettingsScreen(vm, {}, {}, false) else DiscoverScreen(vm, {}, {})
                vm.player?.let { PlayerScreen(vm, it) }
                val unlocked = !AppLock.locked
                vm.disliking?.takeIf { unlocked }?.let { DislikeSheet(vm, it) }
                vm.hidingShown?.takeIf { unlocked }?.let { HidingSheet(vm, it) }
                vm.judging?.takeIf { unlocked }?.let { JudgeScreen(vm, it) {} }
            } } }
        })
        c.windowFocusChanged(true)
        until("the list isn't there") { ids() == (0..8).toList() && saying("quiet hills") != null }
    }
    @After fun close() {
        locked(false); vm.stopJudging(); vm.disliking = null; vm.hidingShown = null; vm.player = null; pass(100)
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { throw java.io.IOException("shut") }.build()
        PictureCheck.forTests = null; picture.value = LookModel.State.Missing; words.value = LookModel.State.Missing
        vm.gate.stop(); vm.learnJob?.cancel(); vm.viewJob?.cancel(); vm.modelJob?.cancel(); vm.tagsJob?.cancel(); job.cancel()
    }

    /** The list from its start, after another one. Both from what the app keeps of pages: nothing is fetched. */
    private fun opened() = listOf(Feed.EromeSearch("other") to clips.takeLast(1), feed to clips).forEach { (f, l) ->
        vm.pageCache.put(vm.pageCache.key(f, OnlineOrder.Trending, 1, null, vm.pageSalt(vm.discover.copy(feed = f))), OnlinePage(l, 1, 1)); vm.openFeed(f, OnlineOrder.Trending)
    }
    private fun ids() = vm.discover.items.map { it.id.removePrefix("er-").toInt() }
    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(minOf(left, 25), TimeUnit.MILLISECONDS); left -= 25
            frames.sendFrame(SystemClock.uptimeNanos()); shadowOf(Looper.getMainLooper()).idle()
        }
    }
    private fun until(what: String, ok: () -> Boolean) { repeat(300) { pass(25); if (ok()) return; Thread.sleep(10) }; error("$what: ${vm.discover.items.map { it.id }} · ${vm.discover.out} · ${vm.dislikes.list.map { it.key }} · ${all().mapNotNull { it.words().firstOrNull() }}") }

    /** Everything on screen, in every window: a sheet has one of its own. */
    private fun all(): List<SemanticsNode> {
        val g = Class.forName("android.view.WindowManagerGlobal").let { c -> c.getMethod("getInstance").invoke(null).let { i -> c.getDeclaredField("mViews").apply { isAccessible = true }.get(i) } } as List<*>
        fun roots(v: View): List<RootForTest> = if (v is RootForTest) listOf(v) else (v as? ViewGroup)?.let { p -> (0 until p.childCount).flatMap { roots(p.getChildAt(it)) } }.orEmpty()
        return g.reversed().flatMap { roots(it as View) }.flatMap { r -> r.measureAndLayoutForTest(); r.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun saying(text: String) = all().filter { text in it.words() }.let { l -> l.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null } ?: l.firstOrNull() }
    private fun SemanticsNode.off() = config.getOrNull(SemanticsProperties.Disabled) != null
    private fun press(text: String) {
        val n = saying(text) ?: error("\"$text\" isn't on screen: ${all().flatMap { it.words() }}")
        assertFalse("\"$text\" is off", n.off())
        (n.config.getOrNull(SemanticsActions.OnClick)?.action ?: error("\"$text\" can't be pressed")).invoke(); pass(600)
    }
    private fun locked(on: Boolean) = AppLock::class.java.getDeclaredMethod("setLocked", Boolean::class.java).apply { isAccessible = true }.invoke(AppLock, on)

    // ---- a stand-in for RedGifs, as in JudgeScreenTest ----
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile private var hold: java.util.concurrent.CountDownLatch? = null
    private fun gif(id: String) = JSONObject().put("id", id).put("urls", JSONObject().put("hd", "https://x.invalid/$id.mp4").put("sd", "https://x.invalid/$id-s.mp4").put("thumbnail", "https://x.invalid/$id.jpg"))
        .put("tags", JSONArray(listOf("Hills"))).put("sexuality", JSONArray(listOf("straight"))).put("width", 640).put("height", 640).put("duration", 5).put("userName", "somebody")
    private fun signIn() {
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { c ->
            val u = c.request().url; asked += u.encodedPath; hold?.await()
            val body = if (u.encodedPath != "/v2/gifs/search") "{}" else JSONObject().put("page", 1).put("pages", 99).put("gifs", JSONArray((0 until 40).map { i -> gif("${u.queryParameter("order")}${u.queryParameter("page")}x$i") })).toString()
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("x").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        vm.prefs.token = "h." + java.util.Base64.getUrlEncoder().encodeToString("""{"sub":"u1"}""".toByteArray()) + ".s"
        vm.prefs.userAgent = "TestBrowser/1.0"; vm.prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400; vm.signedIn = true
    }
    /** The windows from the bottom to the top, each with what it says. */
    private fun windows(): List<List<String>> {
        val g = Class.forName("android.view.WindowManagerGlobal").let { c -> c.getMethod("getInstance").invoke(null).let { i -> c.getDeclaredField("mViews").apply { isAccessible = true }.get(i) } } as List<*>
        fun roots(v: View): List<RootForTest> = if (v is RootForTest) listOf(v) else (v as? ViewGroup)?.let { p -> (0 until p.childCount).flatMap { roots(p.getChildAt(it)) } }.orEmpty()
        return g.map { w -> roots(w as View).flatMap { r -> r.measureAndLayoutForTest(); r.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.flatMap { it.words() } }
    }
    /** The clip to judge is there, and the window it is in is the topmost. */
    private fun judgePageOnTop() { until("no clip to judge") { saying("The clip") != null }; val w = windows(); assertTrue("over the page: ${w.last().take(12)}", "The clip" in w.last()) }

    @Test fun judgeClipsFromTheFilterInSettingsIsNotUnderTheFilter() {
        PictureCheck.forTests = eye; signIn()
        settings = true; vm.settingsPage = SettingsGroup.Browsing; pass(600)
        press("Show"); assertNotNull(saying("No filter")); press("Dislikes"); press("Start"); pass(600)
        judgePageOnTop()
    }
    @Test fun judgeClipsFromTheOnlineTabsFilterIsNotUnderTheFilter() {
        PictureCheck.forTests = eye; signIn()
        vm.dislike(clips[1], onlyThis = true); pass(300); press(" \u00b7 1 hidden"); press("Filter"); assertNotNull(saying("No filter")); press("Dislikes"); press("Start"); pass(600)
        judgePageOnTop()
    }

    @Test fun twoQuickTapsOnHideAndThenUndo() {
        PictureCheck.forTests = eye
        vm.toggleOnlinePick("er-0"); pass(300); press("Dislike"); press("This creator"); press("#hills0")
        val hide = saying("Hide")!!.config.getOrNull(SemanticsActions.OnClick)!!.action!!
        hide.invoke(); hide.invoke(); pass(600)
        assertEquals(1, vm.dislikes.list.size); assertEquals(1, vm.hiddenTags.size)
        vm.undoDislike(); pass(600)
        assertTrue("still disliked: ${vm.dislikes.list.map { it.key }}, tags ${vm.hiddenTags}", vm.dislikes.isEmpty && vm.hiddenTags.isEmpty())
    }

    /** The clip to judge moves on beside a conversion, as one in the clip view does; so the conversion doesn't wait for it either. */
    @Test fun aConversionDoesNotWaitForTheClipToJudge() {
        PictureCheck.forTests = eye; signIn(); vm.openJudging(); until("no clip to judge") { saying("The clip") != null }; pass(300)
        val from = System.nanoTime(); kotlinx.coroutines.runBlocking { Codecs.enter() }; Codecs.leave()
        assertTrue("it waited ${(System.nanoTime() - from) / 1_000_000} ms", System.nanoTime() - from < 2_000_000_000)
    }

    // ---- two quick taps, as fingers do them ----

    private class Spot(val window: View, val x: Float, val y: Float)
    private fun spot(text: String): Spot {
        val g = Class.forName("android.view.WindowManagerGlobal").let { c -> c.getMethod("getInstance").invoke(null).let { i -> c.getDeclaredField("mViews").apply { isAccessible = true }.get(i) } } as List<*>
        fun roots(v: View): List<RootForTest> = if (v is RootForTest) listOf(v) else (v as? ViewGroup)?.let { p -> (0 until p.childCount).flatMap { roots(p.getChildAt(it)) } }.orEmpty()
        for (w in g.reversed()) for (r in roots(w as View)) { r.measureAndLayoutForTest(); r.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).firstOrNull { text in it.words() }?.boundsInWindow?.let { return Spot(w, it.center.x, it.center.y) } }
        error("$text isn't there")
    }
    private fun Spot.tap() { val t = SystemClock.uptimeMillis()
        fun touch(a: Int) = window.dispatchTouchEvent(android.view.MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, x, y, 0))
        touch(android.view.MotionEvent.ACTION_DOWN); pass(40); touch(android.view.MotionEvent.ACTION_UP) }

    @Test fun aDoubleTapDeletesOneDislikeOnly() {
        (0..19).forEach { i -> vm.dislike(clips[0].copy(id = "er-c$i", user = "maker$i"), creator = true) }; pass(300)
        vm.hidingShown = Hides.Dislikes; pass(800)
        val first = spot("Delete @maker16"); first.tap(); pass(120); first.tap(); pass(600)
        assertEquals((0..19).filter { it != 16 }.map { "@maker$it" }.reversed(), vm.dislikes.list.map { it.label })
    }
    @Test fun aDoubleTapTakesOneTagOffOnly() {
        (0..9).forEach { vm.hideTag("hidden$it") }; pass(300); vm.hidingShown = Hides.Tags; pass(800)
        val first = spot("Remove #hidden3"); first.tap(); pass(120); first.tap(); pass(600)
        assertEquals((0..9).filter { it != 3 }.map { "hidden$it" }, vm.hiddenTags)
    }
    @Test fun aDoubleTapOnShowBringsBackOneClipOnly() {
        val many = (0..29).map { i -> clips[0].copy(id = "er-m$i", user = "maker$i", tags = listOf(if (i < 25) "rain" else "sun")) }
        vm.pageCache.put(vm.pageCache.key(Feed.EromeSearch("more"), OnlineOrder.Trending, 1, null, vm.pageSalt(vm.discover.copy(feed = Feed.EromeSearch("more")))), OnlinePage(many, 1, 1)); vm.openFeed(Feed.EromeSearch("more"), OnlineOrder.Trending)
        until("no list") { vm.discover.items.size == 30 }; vm.hideTag("rain"); until("not hidden") { vm.discover.hidden == 25 }
        press(" \u00b7 25 hidden"); pass(600)
        val first = spot("Show"); first.tap(); pass(120); first.tap(); pass(600)
        assertEquals(24, vm.discover.hidden)
    }

    // ---- the battery figures ----

    @Test fun judgingIsOneActivityWhereverItIsOpenedFrom() {
        var awake = 1_000L
        val m = object : Meters { override fun awake() = awake; override fun elapsed() = awake; override fun cpu() = 0L; override fun threadCpu() = 0L; override fun today() = 20_000L }
        fun lines(list: Boolean): List<Triple<BatteryUse.Kind, Long, Long?>> { val b = BatteryBook(m); b.look(PhoneState(false, 80, 3_000_000L, null, 'w', true)); b.front(on = true, main = true); b.screen(vm.showing(grid = list)); b.play(BatteryUse.Kind.Moving, true); awake += 60_000; return b.table(1).lines.map { Triple(it.kind, it.ms, it.video) } }
        assertEquals(BatteryUse.Kind.Screens, vm.showing(grid = false)); assertEquals(BatteryUse.Kind.Still, vm.showing(grid = true))
        PictureCheck.forTests = eye; signIn(); vm.openJudging()
        assertEquals(listOf(Triple(BatteryUse.Kind.Moving, 60_000L, 60_000L)), lines(list = false)); assertEquals(lines(list = true), lines(list = false))
        locked(true); assertEquals(BatteryUse.Kind.Screens, vm.showing(grid = false))
    }

    // ---- saved, but not on this phone ----

    @Test fun aClipKeptInTheCloudIsYoursToo() {
        val before = vm.library._state.value
        vm.library._state.value = before.copy(clips = listOf(clips[1]), cloudFiles = mapOf("er-1.gif" to CloudOnlyRow("er-1.gif", "er-1", 100, 5, "m", "RedGrab", "place", "seal", 7)))
        pass(300); assertTrue(vm.state.value.has("er-1"))
        vm.openOnlinePlayer(vm.discover.items, 1); pass(600); assertNotNull(saying("Close"))
        val shown = saying("Dislike") != null; vm.library._state.value = before
        assertFalse("asked about", shown)
    }

    // ---- the lock, SFW mode, the model gone and back ----

    @Test fun theLockCoversEachAndLosesNothing() {
        PictureCheck.forTests = eye; signIn()
        fun names() = all().flatMap { it.words() }
        // The question, half answered.
        vm.toggleOnlinePick("er-0"); pass(300); press("Dislike"); press("Black men"); press("This creator")
        locked(true); pass(400); assertNull(saying("What don't you want to see?")); locked(false); pass(400)
        assertNotNull(saying("What don't you want to see?")); assertTrue(vm.disliking!!.creator); assertEquals(1, vm.disliking!!.kinds.size); press("Cancel")
        fun there() = names().any { it.startsWith("None yet.") || it.startsWith("Own words and creators") }
        for (h in Hides.entries) { vm.hidingShown = h; pass(500); assertTrue(there()); locked(true); pass(400); assertFalse(there()); locked(false); pass(400); assertTrue(there()); vm.hidingShown = null; pass(400) }
        vm.openJudging(); until("no clip") { saying("The clip") != null }; press("Black man"); val c = vm.judging!!.clip!!.id
        locked(true); pass(400); assertNull(saying("The clip")); locked(false); pass(600)
        assertEquals(c, vm.judging!!.clip!!.id); assertEquals(setOf(JudgeKind.BlackMan), vm.judging!!.kinds); assertNotNull(names().firstOrNull { it == "The clip" })
    }

    @Test fun sfwModeStopsAllOfItAndTheListIsLookedAtAfterwards() {
        val looks = java.util.concurrent.CopyOnWriteArrayList<String>()
        PictureCheck.forTests = object : Looker by eye { override suspend fun picture(c: Clip): FloatArray? { looks += c.id; kotlinx.coroutines.delay(50); return eye.picture(c) } }
        signIn(); vm.dislike(clips[0], listOf(men)); vm.openJudging(); until("no clip") { vm.judging?.clip != null }
        vm.changeSfw(true); pass(200); looks.clear(); asked.clear(); pass(3000); Thread.sleep(200); pass(500)
        assertNull(vm.judging); assertNull(vm.hidingShown); assertTrue("still looks: $looks", looks.isEmpty()); assertTrue("still asks: $asked", asked.none { "search" in it }); assertEquals(0, Codecs.previews.get())
        vm.changeSfw(false); opened(); until("the list isn't looked at") { ids() == listOf(1, 2, 4, 6, 7, 8) && vm.checkOf(clips[8]) == ClipCheck.Fine }
    }

    @Test fun theListIsLookedAtWhileClipsAreJudgedAndTheModelMayGoAndComeBack() {
        PictureCheck.forTests = eye; picture.value = LookModel.State.Ready; signIn(); vm.openJudging(); until("no clip") { vm.judging?.clip != null }
        vm.dislike(clips[0], listOf(men)); opened(); until("the list waits for the page") { ids() == listOf(1, 2, 4, 6, 7, 8) && vm.checkOf(clips[8]) == ClipCheck.Fine && vm.checkOf(clips[4]) is ClipCheck.Doubtful }
        pass(500); press("None of these"); vm.closeJudging(); pass(600); assertEquals(Hides.Dislikes, vm.hidingShown); assertNotNull(saying("Judge clips"))
        // Gone: everything shows; back: judged again.
        PictureCheck.forTests = null; picture.value = LookModel.State.Missing; pass(600); assertNull(saying("Judge clips"))
        until("still hidden without the check") { ids() == (0..8).toList() || !vm.gate.on }
        PictureCheck.forTests = eye; picture.value = LookModel.State.Ready; until("not judged again") { vm.gate.on && vm.gate.judged("er-8") }; opened(); until("not looked at again") { all(); ids() == listOf(1, 2, 4, 6, 7, 8) }
    }

    // ---- more of both at once ----

    /** From "Hidden", past the clip view and back: what was asked for plays, and Back leads out in the order it was opened. */
    @Test fun openedFromHiddenInTheMiddleOfASelection() {
        PictureCheck.forTests = eye
        vm.dislike(clips[0], onlyThis = true); pass(300); vm.openHidden(clips[0]); pass(400)
        assertEquals(listOf("er-0"), vm.player!!.ids); assertNull(saying("Dislike")); vm.showAnyway(clips[0]); pass(300)
        assertEquals("er-0", vm.player!!.run { ids[index] }); assertEquals((0..8).toList(), ids()); vm.closePlayer(); pass(300)
        // Shown twice says nothing twice.
        vm.showAnyway(clips[0]); assertTrue(vm.dislikes.isEmpty)
    }

    /** Undo after the lock, after another list and after SFW mode: the rule goes, nothing else moves. */
    @Test fun undoLateInAnotherPlace() {
        vm.openOnlinePlayer(vm.discover.items, 0); pass(300); vm.dislike(clips[0], creator = true, tags = listOf("hills0")); pass(300); assertEquals("er-1", vm.player!!.run { ids[index] })
        vm.changeSfw(true); pass(300); assertNull(vm.player); vm.undoDislike(); pass(300)
        assertNull("a clip opens in SFW mode", vm.player); assertTrue(vm.dislikes.isEmpty); assertTrue(vm.hiddenTags.isEmpty())
        vm.changeSfw(false); opened(); until("the list isn't whole") { ids() == (0..8).toList() }
    }

    /** The clip under the question goes from the list by another way while it is asked: answering still works. */
    @Test fun theQuestionOutlivesItsClip() {
        PictureCheck.forTests = eye
        vm.openOnlinePlayer(vm.discover.items, 0); pass(300); press("Dislike"); vm.hideTag("hills0"); pass(400)
        assertEquals("er-1", vm.player!!.run { ids[index] }); press("This creator"); press("Hide"); assertNull(vm.disliking); assertEquals(1, vm.dislikes.list.size); vm.undoDislike(); pass(300)
        assertTrue(vm.dislikes.isEmpty); assertEquals("er-1", vm.player!!.run { ids[index] })
    }

    @Test fun judgingOpenedTwiceAndClosedTwice() {
        PictureCheck.forTests = eye; signIn(); vm.openJudging(); vm.openJudging(); until("no clip") { vm.judging?.clip != null }; assertEquals(1, asked.count { "search" in it }.coerceAtMost(1))
        vm.closeJudging(); vm.closeJudging(); assertEquals(Hides.Dislikes, vm.hidingShown); vm.hidingShown = null; vm.closeJudging(); assertNull(vm.hidingShown)
    }

    /** A saved clip that the online list behind leaves out, opened from the Saved tab: nothing of the online list belongs there. */
    @Test fun theSavedSideKnowsNothingOfTheOnlineList() {
        val before = vm.library._state.value
        vm.library._state.value = before.copy(clips = listOf(clips[0]), qualities = mapOf("er-0" to setOf(Quality.HD)))
        vm.dislike(clips[6], creator = true); pass(300); assertTrue("er-0" in vm.discover.out)
        vm.openPlayer(listOf(clips[0]), 0); pass(600); assertNotNull(saying("Close"))
        val shown = saying("Show in the list") != null; vm.library._state.value = before
        assertFalse("\"Show in the list\" over a clip of the Saved tab", shown)
        // Where it belongs it is there.
        vm.closePlayer(); pass(300); vm.openHidden(clips[0]); pass(600); press("Show in the list"); assertTrue("er-0" !in vm.discover.out)
    }

    /** The phone's own Back: the page, then the list it was opened from, then the list of clips it lies over. */
    @Test fun theSystemsBackLeavesTheJudgePageFirst() {
        PictureCheck.forTests = eye; signIn(); vm.hidingShown = Hides.Dislikes; pass(600); press("Start"); until("no clip to judge") { saying("The clip") != null }
        judgePageOnTop(); val feedWas = vm.discover.feed
        locked(true); pass(300); locked(false); pass(600)
        activity.onBackPressedDispatcher.onBackPressed(); pass(600)
        assertNull(vm.judging); assertEquals(Hides.Dislikes, vm.hidingShown); assertEquals(feedWas, vm.discover.feed); assertNotNull(saying("Judge clips"))
    }
}
