package app.redgrab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import app.redgrab.ui.DiscoverScreen
import app.redgrab.ui.DislikeSheet
import app.redgrab.ui.Hides
import app.redgrab.ui.HidingSheet
import app.redgrab.ui.PlayerScreen
import app.redgrab.ui.SettingsGroup
import app.redgrab.ui.SettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.sqrt

/** What "Dislike" is like to look at, on the real screens with made-up clips: nothing moves under your eyes, what is said can be read, and what you had shown stays. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = LookPhone.UPRIGHT)
class DislikeSeenTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private lateinit var vm: MainViewModel
    private var phone: LookPhone? = null
    private val feed = Feed.EromeSearch("quiet hills")
    private val picture get() = LookModel.of(LookHalf.Picture).now
    private val words get() = LookModel.of(LookHalf.Words).now
    private val heads by lazy { LookHeads.read(app.assets.open(LookHeads.NUMBERS).readBytes(), app.assets.open(LookHeads.ABOUT).reader().readText()) }

    private fun scoring(l: LookLine = heads.trained(DislikeWords.BLACK_MAN)!!, z: (Cuts) -> Float): FloatArray {
        val long = sqrt(l.w.sumOf { it.toDouble() * it })
        val a = DoubleArray(512) { l.w[it] / long }
        val b = DoubleArray(512) { ((it * 7919) % 13 - 6).toDouble() }; val along = b.indices.sumOf { b[it] * a[it] }; for (i in b.indices) b[i] -= along * a[i]
        val wide = sqrt(b.sumOf { it * it }); val c = ((z(l.cuts) + l.offset) / long).coerceIn(-1.0, 1.0); val s = sqrt(1 - c * c)
        return FloatArray(512) { (c * a[it] + s * b[it] / wide).toFloat() }
    }

    /** What each made-up clip is. The model takes one picture at a time, [LOOK] ms each; what it needs from the network takes a while as well. */
    private enum class Is { Fine, Sure, FilmFine, FilmSure, FilmDoubt }
    private fun kind(id: String): Is = when (id.removePrefix("er-look").toInt() % 20) { 2, 9, 14 -> Is.Sure; 4, 17 -> Is.FilmSure; 7 -> Is.FilmDoubt; 0, 11, 15, 19 -> Is.FilmFine; else -> Is.Fine }
    private val turn = Mutex(); private var looks = 0
    private val slow = object : Looker {
        val stills = HashMap<String, FloatArray>(); val films = HashMap<String, List<FloatArray>>()
        override suspend fun picture(c: Clip): FloatArray? = stills[c.id] ?: run {
            delay(150); turn.withLock { delay(LOOK); looks++ }
            scoring { when (kind(c.id)) { Is.Fine -> it.no - 1; Is.Sure -> it.sure + .5f; else -> (it.doubt + it.sure) / 2 } }.also { stills[c.id] = it }
        }
        override suspend fun moments(c: Clip): List<FloatArray> = films[c.id] ?: run {
            delay(900)
            List(3) { turn.withLock { delay(LOOK); looks++ }; scoring { when (kind(c.id)) { Is.FilmSure -> it.sure2 + 1; Is.FilmDoubt -> (it.doubt2 + it.sure2) / 2; else -> it.doubt2 - 4 } } }.also { films[c.id] = it }
        }
        override suspend fun sentence(s: String): FloatArray? = null
    }

    private fun hills(i: Int, bright: Boolean = false): String {
        val f = File(app.cacheDir, "seen$i$bright.png"); val b = Bitmap.createBitmap(240, 426, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val hue = i * 47f % 360
        fun hsv(h: Float, s: Float, v: Float) = Color.HSVToColor(floatArrayOf((h + 360) % 360, s, v))
        if (bright) c.drawColor(0xFFFBF7F2.toInt()) else {
            p.shader = LinearGradient(0f, 0f, 0f, 300f, hsv(hue, .5f, .9f), hsv(hue + 40, .3f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, 240f, 426f, p); p.shader = null
            repeat(3) { l -> p.color = hsv(hue + 180, .5f, .55f - l * .13f); c.drawOval(-130f + l * 80, 220f + l * 60, 300f + l * 80, 600f, p) }
        }
        p.color = if (bright) 0xFFD9D2C8.toInt() else Color.WHITE; p.textSize = 90f; c.drawText("$i", 60f, 140f, p)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return "file://${f.path}"
    }
    private fun clip(i: Int, bright: Boolean = false) = Clip(id = "er-look$i", hd = "https://x.invalid/$i.gif", sd = null, thumb = hills(i, bright), duration = 5.0, width = 1080, height = 1920, hasAudio = true,
        user = "somebody$i", created = 1L + i, sources = emptySet(), tags = listOf("Quiet hills", "Morning light"))

    @Before fun begin() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocateDirect(16))
        LookModel.state(app); LookModel.state(app, LookHalf.Words); picture.value = LookModel.State.Missing; words.value = LookModel.State.Missing
        vm = Vms.of(app); vm.offline = false
    }
    @After fun close() {
        vm.disliking = null; vm.hidingShown = null; vm.player = null; phone?.pass(100); phone?.close(); PictureCheck.forTests = null; picture.value = LookModel.State.Missing; words.value = LookModel.State.Missing
        vm.gate.stop(); vm.learnJob?.cancel(); vm.viewJob?.cancel(); vm.modelJob?.cancel(); vm.tagsJob?.cancel()
    }

    private fun list(clips: List<Clip>) { vm.pageCache.put(vm.pageCache.key(feed, OnlineOrder.Trending, 1, null, vm.pageSalt(vm.discover.copy(feed = feed))), OnlinePage(clips, 1, 1)) }
    private fun all(): List<SemanticsNode> {
        val g = Class.forName("android.view.WindowManagerGlobal").let { c -> c.getMethod("getInstance").invoke(null).let { i -> c.getDeclaredField("mViews").apply { isAccessible = true }.get(i) } } as List<*>
        fun roots(v: View): List<RootForTest> = if (v is RootForTest) listOf(v) else (v as? ViewGroup)?.let { p -> (0 until p.childCount).flatMap { roots(p.getChildAt(it)) } }.orEmpty()
        return g.reversed().flatMap { roots(it as View) }.flatMap { r -> r.measureAndLayoutForTest(); r.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun words() = all().flatMap { it.words() }

    /** Where each clip that is openly there stands on screen. */
    private fun there(): Map<String, Pair<Int, Int>> = vm.onlineGrid.layoutInfo.visibleItemsInfo.mapNotNull { i -> (i.key as? String)?.takeIf { vm.gate.judged(it) && vm.gate.check(it) == ClipCheck.Fine }?.let { it to (i.offset.x to i.offset.y) } }.toMap()

    /** "Newest" with "Unseen", a phone that takes 0.3 s a look: nobody touches it, and no clip that is there to see moves. */
    @Test fun whatIsShownStaysWhereItIsWhileTheRestIsLookedAt() {
        PictureCheck.forTests = slow
        vm.prefs.unseenOnly = true; vm.unseenOnly = true
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(DislikeWords.of(DislikeWords.BLACK_MAN)), 1)) }; vm.takeDislikes()
        list(List(40, ::clip))
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { DiscoverScreen(vm, {}, {}) } }
        repeat(80) { phone!!.pass(25); if (vm.gate.on) return@repeat; Thread.sleep(10) }
        vm.openFeed(feed, OnlineOrder.Trending)
        repeat(200) { if (vm.discover.loaded.isEmpty()) { phone!!.pass(1); Thread.sleep(10) } }
        var before = there(); var last = before; val moved = ArrayList<String>()
        fun seen() = vm.onlineGrid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.filter { it.startsWith("er-") }
        for (t in 1..150) {
            phone!!.pass(100); all()
            val now = there(); val n = now.keys.intersect(before.keys).filter { now[it] != before[it] }
            if (n.isNotEmpty()) moved += "at ${t / 10.0} s: ${n.size} of the ${before.size} that were there to see"
            // (Shown just now, at the place it had until then, it may not have been drawn yet.)
            before = now.filterKeys { it in last }; last = now
        }
        assertTrue("not all are looked at", seen().none { vm.gate.check(it) == ClipCheck.Waiting }); assertTrue("nothing went", vm.discover.hidden >= 3)
        // What the first look was sure of is gone; only what took the second one is shut in its place.
        assertTrue("${seen()}", seen().none { kind(it) == Is.Sure })
        assertEquals("clips that were there to see have moved", emptyList<String>(), moved)
    }

    /** With "Unseen" on, a blurred clip that went by doesn't come back; one that couldn't be checked, or that was never in view, does. */
    @Test fun aBlurredClipThatWentByIsNotNewAgain() {
        PictureCheck.forTests = object : Looker {
            override suspend fun picture(c: Clip) = when (c.id) { "er-look1" -> scoring { (it.doubt + it.sure) / 2 }; "er-look2" -> null; "er-look30" -> scoring { (it.doubt + it.sure) / 2 }; else -> scoring { it.no - 1 } }
            override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
            override suspend fun sentence(s: String): FloatArray? = null
        }
        vm.prefs.unseenOnly = true; vm.unseenOnly = true
        vm.switchKind(DislikeWords.of(DislikeWords.BLACK_MAN), true)
        list(List(40, ::clip))
        fun until(what: String, ok: () -> Boolean) { repeat(400) { if (ok()) return; phone!!.pass(25); all(); Thread.sleep(5) }; error("$what: ${vm.library.seen.size} seen, ${vm.onlineGrid.layoutInfo.visibleItemsInfo.size} in view") }
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { DiscoverScreen(vm, {}, {}) } }
        until("no description to judge by") { vm.gate.on }
        vm.openFeed(feed, OnlineOrder.Trending)
        until("not judged") { vm.gate.blurred("er-look1") && vm.checkOf(clip(2)) == ClipCheck.NotChecked && vm.checkOf(clip(0)) == ClipCheck.Fine }
        until("not noted") { vm.library.seen.before("er-look0", Long.MAX_VALUE) && vm.library.seen.before("er-look1", Long.MAX_VALUE) }
        phone!!.pass(1_500); Thread.sleep(50)
        assertTrue("one that couldn't be checked is still new", !vm.library.seen.before("er-look2", Long.MAX_VALUE)); assertTrue(!vm.library.seen.before("er-look30", Long.MAX_VALUE))
        assertTrue("it left the list it went by in", vm.discover.items.any { it.id == "er-look1" })
        assertEquals("your taste heard of it", 0, vm.library.seen.rows().single { it.id == "er-look1" }.times)
        // The list opened anew: those that were there are gone from it, the two others aren't.
        Thread.sleep(5); list(List(40, ::clip)); vm.openFeed(feed, OnlineOrder.Trending); until("not listed") { vm.discover.items.isNotEmpty() }
        val now = vm.discover.items.map { it.id }
        assertTrue("$now", "er-look0" !in now && "er-look1" !in now && "er-look2" in now && "er-look30" in now)
    }

    private val men = DislikeWords.of(DislikeWords.BLACK_MAN)
    /** In your own words: that learns from what is disliked for it. The model answers every sentence with [said]. */
    private val hats = Want(null, "men with tall hats"); private val said = FloatArray(512).also { it[3] = 1f }; private val hatsKey = Disliked.Kind(hats).key
    private fun quick(sure: Set<String>, like: Map<String, FloatArray> = emptyMap(), slowly: () -> Long = { 0 }) = object : Looker {
        override suspend fun picture(c: Clip): FloatArray { delay(slowly()); return like[c.id] ?: scoring { if (c.id in sure) it.sure + .5f else it.no - 1 } }
        override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
        override suspend fun sentence(s: String): FloatArray? = said
    }
    /** The own words are there and answered, and [clips] were looked at by them. */
    private fun withHats(clips: Set<String>) {
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(hats), 1)) }; vm.takeDislikes()
        until("the words weren't answered") { hatsKey !in vm.dislikesWaiting && vm.gate.on && clips.all { vm.gate.judged(it) } }
    }
    private fun began(until: (String, () -> Boolean) -> Unit) {
        vm.switchKind(men, true); list(List(60, ::clip))
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { DiscoverScreen(vm, {}, {}) } }
        until("no description to judge by") { vm.gate.on }; vm.openFeed(feed, OnlineOrder.Trending)
    }
    private fun until(what: String, ok: () -> Boolean) { repeat(400) { if (ok()) return; phone!!.pass(25); all(); Thread.sleep(5) }; error("$what: out ${vm.discover.out.keys}, ${vm.discover.items.size} listed") }

    /** A kind switched off and on again: what it had taken out was never on screen, so it isn't there to see further up either. */
    @Test fun offAndOnAgainUncoversNothing() {
        val sure = setOf("er-look3", "er-look5", "er-look12"); var wait = 0L
        PictureCheck.forTests = quick(sure) { wait }; began(::until)
        until("not taken out") { vm.discover.out.keys.containsAll(sure) && vm.checkOf(clip(20)) == ClipCheck.Fine }
        fun to(i: Int) { vm.onlineGrid.requestScrollToItem(i); repeat(3) { phone!!.pass(25); all() } }
        for (i in 0..30 step 6) { to(i); phone!!.pass(300) }
        wait = 200; vm.switchKind(men, false); assertTrue("not back", vm.discover.items.map { it.id }.containsAll(sure)); vm.switchKind(men, true)
        until("not judged by it") { vm.gate.on }
        val open = LinkedHashSet<String>()
        fun look() = vm.onlineGrid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.filterTo(open) { it in sure && vm.gate.check(it) == ClipCheck.Fine }
        val met = LinkedHashSet<String>()
        for (i in listOf(24, 18, 12, 6, 0)) { to(i); repeat(6) { look(); vm.onlineGrid.layoutInfo.visibleItemsInfo.mapNotNullTo(met) { it.key as? String }; phone!!.pass(25); all() } }
        assertTrue("the list wasn't scrolled up: $met", "er-look0" in met && "er-look24" in met); assertEquals("there to see", emptySet<String>(), open)
    }

    /** A clip that came back, was looked at and is on screen is one like any other: another kind doesn't cover it while you look at it. */
    @Test fun whatIsBackAndSeenIsntCoveredAgain() {
        PictureCheck.forTests = quick(emptySet()) { 150 }; began(::until)
        val by = "er-look1"; until("not judged") { vm.gate.judged(by) && vm.gate.check(by) == ClipCheck.Fine }
        vm.dislike(vm.discover.items.first { it.id == by }, creator = true); assertTrue(by in vm.discover.out); phone!!.pass(300)
        vm.switchDislike(vm.dislikes.list.first { it.what is Disliked.By }.key, false); assertTrue("not back", vm.discover.items.any { it.id == by })
        fun here() = by in vm.onlineGrid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } && vm.gate.check(by) == ClipCheck.Fine && vm.gate.judged(by)
        until("not there") { here() }; vm.onlineGrid.requestScrollToItem(2); phone!!.pass(300); all(); vm.onlineGrid.requestScrollToItem(0); phone!!.pass(300); all(); until("not there again") { here() }
        vm.switchKind(DislikeWords.of(DislikeWords.BLACK_WOMAN), true); var covered = 0; var anew = false
        repeat(120) { phone!!.pass(25); all(); if (vm.gate.check(by) == ClipCheck.Waiting) covered++; if (!vm.gate.judged(by)) anew = true; Thread.sleep(2) }
        assertTrue("the second kind didn't look at it", anew && vm.gate.judged(by)); assertEquals("covered while it was there to see", 0, covered)
    }

    /** What a kind only hid for what it had learned comes back when that is forgotten, and isn't shown before it was looked at. */
    @Test fun whatIsForgottenHidesNothing() {
        // (Alike, and just short of a doubt: the line goes over them once one of them is disliked.)
        val like = scoring(heads.described(List(4) { said })!!) { it.no - .3f }; val alike = setOf("er-look20", "er-look30", "er-look50")
        PictureCheck.forTests = quick(setOf("er-look3"), alike.associateWith { like }); began(::until)
        until("not judged") { "er-look3" in vm.discover.out && vm.gate.judged("er-look20") && vm.gate.judged("er-look30") }; withHats(setOf("er-look20", "er-look30")); assertTrue(vm.discover.items.map { it.id }.containsAll(alike))
        vm.dislike(vm.discover.items.first { it.id == "er-look50" }, listOf(hats)); until("nothing was learned") { vm.discover.out.keys.containsAll(alike) }
        vm.unlearnDislike(hatsKey); assertTrue("not back", vm.discover.items.map { it.id }.containsAll(alike)); assertTrue("shown before it was looked at", alike.none { vm.gate.check(it) == ClipCheck.Fine && !vm.gate.judged(it) })
        // (What it is still sure of is in view now, among clips that are shown: it stays there, blurred.)
        until("not judged by the line as it was") { alike.minus("er-look50").all { vm.gate.judged(it) && vm.gate.check(it) == ClipCheck.Fine } && ("er-look3" in vm.discover.out || vm.gate.check("er-look3") is ClipCheck.Hidden) }
        assertEquals(listOf(true to 0), listOf(vm.dislikes[hatsKey]!!).map { it.on to it.disliked.size })
    }

    // ---- what was there to see, and what wasn't ----

    private val women = DislikeWords.of(DislikeWords.BLACK_WOMAN)
    private fun inView() = vm.onlineGrid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.filter { it.startsWith("er-") }
    private fun at(id: String) = vm.onlineGrid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.let { it.offset.x to it.offset.y }
    private fun open(id: String) = vm.gate.check(id) == ClipCheck.Fine
    private fun to(i: Int) { vm.onlineGrid.requestScrollToItem(i); repeat(3) { phone!!.pass(25); all() } }
    private fun started(on: Boolean) {
        if (on) vm.switchKind(men, true); list(List(60, ::clip))
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { DiscoverScreen(vm, {}, {}) } }
        if (on) until("no description to judge by") { vm.gate.on }; vm.openFeed(feed, OnlineOrder.Trending)
        until("not listed") { vm.discover.items.size > 40 && inView().size > 3 }
    }
    /** Scrolls up to the top, and says which of [ids] were openly there on the way without having been judged. */
    private fun openOnTheWayUp(ids: Set<String>): Set<String> {
        val seen = LinkedHashSet<String>(); val met = LinkedHashSet<String>()
        for (i in listOf(20, 16, 12, 8, 4, 0)) { to(i); repeat(6) { met += inView(); inView().filterTo(seen) { it in ids && open(it) && !vm.gate.judged(it) }; phone!!.pass(25); all() } }
        assertTrue("the list wasn't scrolled up: $met", met.containsAll(ids)); return seen
    }
    private fun otherList() {
        val f = Feed.EromeSearch("other hills")
        vm.pageCache.put(vm.pageCache.key(f, OnlineOrder.Trending, 1, null, vm.pageSalt(vm.discover.copy(feed = f))), OnlinePage(List(8) { clip(it + 70) }, 1, 1))
        vm.fromPlayer { vm.player = null; vm.openFeed(f, OnlineOrder.Trending) }; until("not the other list") { vm.discover.feed == f && vm.discover.items.size == 8 }; phone!!.pass(300)
    }

    /** Hidden with its creator and shown again, then looked at for seconds with nothing on: a kind that is disliked then doesn't cover it. */
    @Test fun whatWasUndoneAndSeenIsntCoveredByTheFirstKind() {
        PictureCheck.forTests = quick(emptySet()) { 200 }; started(false)
        val by = "er-look1"; vm.dislike(vm.discover.items.first { it.id == by }, creator = true); assertTrue(by in vm.discover.out); phone!!.pass(300)
        vm.undoDislike(); until("not back") { by in inView() }; phone!!.pass(5_000); all(); assertTrue(by in inView() && open(by)); assertTrue(!vm.gate.on)
        vm.dislike(vm.discover.items.first { it.id == "er-look3" }, listOf(men))
        var covered = 0; repeat(120) { phone!!.pass(25); all(); if (by in inView() && vm.gate.check(by) == ClipCheck.Waiting) covered++; Thread.sleep(2) }
        assertTrue(vm.gate.on); assertEquals("frames covered while in view", 0, covered)
    }

    /** The same with a hidden tag and all that is in view: nothing is covered, nothing moves. */
    @Test fun aTagTakenOffThenAKindMovesNothingInView() {
        PictureCheck.forTests = quick(setOf("er-look2", "er-look3")) { 200 }; started(false)
        vm.hideTag("Morning light"); phone!!.pass(300); all(); vm.unhideTag("Morning light"); until("not back") { inView().size > 3 }; phone!!.pass(5_000); all()
        val was = inView().associateWith { at(it) }; assertTrue(was.keys.all(::open) && !vm.gate.on)
        vm.switchKind(men, true); val covered = LinkedHashSet<String>(); val moved = LinkedHashSet<String>()
        repeat(120) { phone!!.pass(25); all(); for ((id, p) in was) { if (vm.gate.check(id) == ClipCheck.Waiting) covered += id; if (at(id) != p) moved += id }; Thread.sleep(2) }
        assertTrue(vm.gate.on); assertEquals("covered / moved while looked at, of ${was.keys}", emptySet<String>() to emptySet<String>(), covered to moved)
    }

    /** Blurred further up, so never there to see: neither when the only kind goes off and on again, nor when the model was away meanwhile. */
    private fun blurredAbove(between: () -> Unit) {
        val doubt = setOf("er-look3", "er-look5"); var wait = 0L
        val e = quick(emptySet(), doubt.associateWith { scoring { (it.doubt + it.sure) / 2 } }) { wait }
        PictureCheck.forTests = e; started(true); until("not blurred") { doubt.all { vm.gate.blurred(it) } }
        for (i in 0..24 step 4) { to(i); phone!!.pass(200) }; to(24); assertTrue(inView().none { it in doubt })
        wait = 200; between(); PictureCheck.forTests = e; until("not on") { vm.gate.on }
        assertEquals("openly there, not judged, never shown before", emptySet<String>(), openOnTheWayUp(doubt))
    }
    @Test fun whatIsBlurredFurtherUpStaysCoveredOffAndOnAgain() = blurredAbove { vm.switchKind(men, false); vm.switchKind(men, true) }
    @Test fun whatIsBlurredFurtherUpStaysCoveredWhenTheModelComesBack() = blurredAbove {
        PictureCheck.forTests = null; vm.relearn(); until("not stopped") { !vm.gate.on }; PictureCheck.forTests = quick(emptySet(), setOf("er-look3", "er-look5").associateWith { scoring { (it.doubt + it.sure) / 2 } }) { 200 }; vm.relearn()
    }

    /** The first kind switched on in Settings, with the list behind it: on the way back nothing is there to see that wasn't judged. */
    @Test fun switchedOnInSettingsNothingIsSeenOnTheWayBackBeforeItIsJudged() {
        val sure = setOf("er-look1", "er-look4"); PictureCheck.forTests = quick(sure) { 700 }; list(List(60, ::clip)); var settings by mutableStateOf(false)
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { if (settings) SettingsScreen(vm, {}, {}, false) else DiscoverScreen(vm, {}, {}) } }
        vm.openFeed(feed, OnlineOrder.Trending); until("not listed") { vm.discover.items.size > 40 && inView().containsAll(sure) }; phone!!.pass(500)
        settings = true; until("Settings isn't there") { "Settings" in words() || !vm.onlineShown }; phone!!.pass(300)
        vm.switchKind(men, true); until("not on") { vm.gate.on }; settings = false; until("the list isn't back") { vm.onlineShown }
        val seen = LinkedHashSet<String>(); repeat(200) { inView().filterTo(seen) { open(it) && !vm.gate.judged(it) }; phone!!.pass(25); all(); Thread.sleep(2) }
        assertEquals("there to see, not judged", emptySet<String>(), seen); assertTrue("they stayed", vm.discover.out.keys.containsAll(sure))
    }

    /** The first dislike, said in the clip view: the clips in the list behind it are looked at before they are there again. (Those before one that is there already are blurred: it doesn't move.) */
    @Test fun dislikedInTheClipViewTheListBehindIsLookedAtFirst() {
        val sure = setOf("er-look1", "er-look4"); PictureCheck.forTests = quick(sure) { 700 }; list(List(60, ::clip))
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { DiscoverScreen(vm, {}, {}); vm.player?.let { p -> PlayerScreen(vm, p) } } }
        vm.openFeed(feed, OnlineOrder.Trending); until("not listed") { vm.discover.items.size > 40 && inView().containsAll(sure) }; phone!!.pass(500)
        vm.openOnlinePlayer(vm.discover.items, 6); phone!!.pass(300); all(); vm.dislike(vm.discover.items[6], listOf(men)); until("not on") { vm.gate.on }
        // (The one that opened instead is on screen before there is anything to judge it by: it isn't covered again.)
        val next = vm.player!!.let { it.ids[it.index] }; assertTrue("$next was covered", next != "er-look6" && open(next)); vm.closePlayer(); assertTrue(vm.player == null)
        val seen = LinkedHashSet<String>(); repeat(200) { inView().filterTo(seen) { it != next && open(it) && !vm.gate.judged(it) }; phone!!.pass(25); all(); Thread.sleep(2) }
        assertEquals("there to see, not judged", emptySet<String>(), seen); assertTrue("there to see", sure.all { it in vm.discover.out || vm.gate.check(it) is ClipCheck.Hidden })
    }

    /** Taken out, on to another list, the kind off there, Back, and the kind on again: what came back further up was never there to see. */
    @Test fun backToTheListBeforeUncoversNothing() {
        val sure = setOf("er-look3", "er-look5", "er-look12"); var wait = 0L
        PictureCheck.forTests = quick(sure) { wait }; started(true)
        until("not taken out") { vm.discover.out.keys.containsAll(sure) && vm.checkOf(clip(20)) == ClipCheck.Fine }
        for (i in 0..24 step 4) { to(i); phone!!.pass(200) }; to(24)
        vm.openOnlinePlayer(vm.discover.items, 25); otherList()
        wait = 200; vm.switchKind(men, false); phone!!.pass(100); vm.backToClip(); assertTrue("not back", vm.discover.items.map { it.id }.containsAll(sure)); vm.closePlayer(); phone!!.pass(100); all(); to(24)
        assertTrue("${inView()}", inView().isNotEmpty() && inView().none { it in sure }); vm.switchKind(men, true); until("not on") { vm.gate.on }
        assertEquals("openly there, not judged, never shown before", emptySet<String>(), openOnTheWayUp(sure))
    }

    /** Forgotten while another list is open: the one before has what was only hidden for that, too. */
    @Test fun whatIsForgottenComesBackInTheListBefore() {
        val like = scoring(heads.described(List(4) { said })!!) { it.no - .3f }; val alike = setOf("er-look20", "er-look30")
        PictureCheck.forTests = quick(emptySet(), (alike + "er-look50").associateWith { like }); started(true)
        withHats(alike)
        vm.dislike(vm.discover.items.first { it.id == "er-look50" }, listOf(hats)); until("nothing was learned") { vm.discover.out.keys.containsAll(alike) }
        vm.openOnlinePlayer(vm.discover.items, 0); otherList()
        vm.unlearnDislike(hatsKey); phone!!.pass(300); vm.backToClip(); vm.closePlayer(); phone!!.pass(1_000)
        assertEquals("still out for what was forgotten", emptySet<String>(), vm.discover.out.keys.intersect(alike))
    }

    /** Taken back, a dislike doesn't go on hiding what only it had taught to hide, here or in the list before. */
    @Test fun whatWasUndoneHidesNothingElse() {
        val like = scoring(heads.described(List(4) { said })!!) { it.no - .3f }; val alike = setOf("er-look20", "er-look30")
        PictureCheck.forTests = quick(emptySet(), (alike + "er-look50").associateWith { like }); started(true); withHats(alike)
        vm.openOnlinePlayer(vm.discover.items, 0); val f = vm.discover.feed; vm.dislike(vm.discover.items.first { it.id == "er-look50" }, listOf(hats)); until("nothing was learned") { vm.discover.out.keys.containsAll(alike) }
        otherList(); vm.undoDislike(); phone!!.pass(300); vm.backToClip(); vm.closePlayer(); phone!!.pass(1_000)
        assertEquals(f, vm.discover.feed); assertEquals("still out for what was taken back", emptySet<String>(), vm.discover.out.keys.intersect(alike + "er-look50"))
    }

    /** The last clip of a list in a row of its own, known late to be of the kind: gone, it would pull all others down. */
    @Test fun theEndOfTheListStaysWhereItIs() {
        val last = "er-look24"; PictureCheck.forTests = object : Looker {
            override suspend fun picture(c: Clip): FloatArray { delay(if (c.id == last) 4_000 else 20); return scoring { if (c.id == last) it.sure + .5f else it.no - 1 } }
            override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
            override suspend fun sentence(s: String): FloatArray? = null
        }
        vm.changeColumns(3); vm.changeEndSuggestions(false); vm.switchKind(men, true); list(List(25, ::clip)); phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { DiscoverScreen(vm, {}, {}) } }
        until("no description to judge by") { vm.gate.on }; vm.openFeed(feed, OnlineOrder.Trending); until("not listed") { vm.discover.items.size == 25 && inView().size > 3 }
        for (i in 0..24 step 3) to(i); until("not at the end, or judged") { last in inView() && open("er-look23") && vm.gate.check(last) == ClipCheck.Waiting }; phone!!.pass(100); all()
        val was = (inView() - last).associateWith { at(it) }; until("never judged") { vm.gate.judged(last) }; phone!!.pass(1_000); all()
        assertEquals("moved", was, was.keys.associateWith { at(it) }); assertTrue("${vm.gate.check(last)}", vm.gate.check(last) is ClipCheck.Hidden && vm.discover.out.isEmpty())
    }

    /** Wrong about some of them, and that forgotten: nothing else of the kind is shown for a moment by that. */
    @Test fun whatIsForgottenShowsNothingOfTheKind() {
        val like = scoring { it.sure + .1f }; val alike = (0..9).map { "er-look${it + 2}" }.toSet()
        PictureCheck.forTests = quick(emptySet(), alike.associateWith { like }); started(true); until("not out") { vm.discover.out.keys.containsAll(alike) }
        for (id in alike.drop(2)) vm.callWrong(vm.discover.leftOut.first { it.clip.id == id }.clip, emptySet(), "")
        repeat(60) { phone!!.pass(25); all(); Thread.sleep(5) }
        val left = alike.take(2).filter { it in vm.discover.out }; assertTrue("$left", left.isNotEmpty())
        vm.unlearnDislike("kind:black man"); val at = left.associateWith { vm.gate.check(it) }
        val seen = LinkedHashSet<String>(); repeat(40) { phone!!.pass(25); all(); for (id in left) if (id in inView() && open(id)) seen += id; Thread.sleep(2) }
        assertEquals("fine by the line as it was / drawn", emptyList<String>() to emptySet<String>(), left.filter { at[it] == ClipCheck.Fine } to seen)
    }

    private fun lin(v: Int): Double {
        val x = v / 255.0
        return if (x <= 0.04045) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
    }
    private fun light(c: Int): Double = 0.2126 * lin(Color.red(c)) + 0.7152 * lin(Color.green(c)) + 0.0722 * lin(Color.blue(c))
    private fun contrast(a: Int, b: Int): Double { val x = light(a); val y = light(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    /** White words over the blurred picture of a bright clip: in the list, and in the clip view. */
    @Test fun theReasonCanBeReadOverABrightClip() {
        PictureCheck.forTests = object : Looker {
            override suspend fun picture(c: Clip) = scoring { (it.doubt + it.sure) / 2 }
            override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
            override suspend fun sentence(s: String): FloatArray? = null
        }
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(DislikeWords.of(DislikeWords.BLACK_MAN)), 1)) }; vm.takeDislikes()
        list(List(9) { clip(it, bright = true) })
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { DiscoverScreen(vm, {}, {}); vm.player?.let { PlayerScreen(vm, it) } } }
        vm.openFeed(feed, OnlineOrder.Trending)
        repeat(200) { if (vm.checkOf(clip0) !is ClipCheck.Doubtful) { phone!!.pass(25); Thread.sleep(10) } }
        fun behind(name: String, x: Float, y: Float) = contrast(Color.WHITE, BitmapFactory.decodeFile("build/looks/$name.png").getPixel(x.toInt(), y.toInt()))
        // In the clip view: between the word and the button under it, and inside the button. In the list (drawn after it: its pictures are loaded by then): the tile's middle, beside the word.
        vm.openOnlinePlayer(vm.discover.items, 0); repeat(60) { phone!!.pass(25); Thread.sleep(15) }; phone!!.draw("dislike-bright-clip")
        val button = all().first { "Show it" in it.words() }.boundsInRoot
        val open = behind("dislike-bright-clip", button.center.x, button.top - 6f)
        val press = behind("dislike-bright-clip", button.left + button.width * .06f, button.center.y)
        vm.player = null; repeat(60) { phone!!.pass(25); Thread.sleep(15) }; phone!!.draw("dislike-bright-list")
        val tile = all().first { "Blurred: Black men" in it.words() }.boundsInRoot
        val inList = behind("dislike-bright-list", tile.left + tile.width * .08f, tile.center.y)
        assertTrue("reason in the list %.2f, in the clip view %.2f, button %.2f".format(inList, open, press), minOf(inList, open, press) >= 4.5)
    }
    private val clip0 by lazy { clip(0, true) }

    /** What one would type to find it. */
    @Test fun theSettingsSearchFindsWhatDislikeIsMadeOf() {
        PictureCheck.forTests = slow
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(DislikeWords.of(DislikeWords.BLACK_MAN)), 1)) }; vm.takeDislikes()
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { SettingsScreen(vm, {}, {}, false) } }
        val missed = listOf("dislike", "hide", "hide clips", "black men", "men only", "interracial", "blur", "blurred", "not checked", "judge", "picture check", "model", "remove file", "download", "blocked tags", "wrong", "creator").filter { q ->
            vm.settingsQuery = q; phone!!.pass(600); "Dislikes" !in words() && !(q == "blocked tags" && "Hidden tags" in words()) }
        assertEquals(emptyList<String>(), missed)
    }

    /** A clip two descriptions have something against, brought back by hand: it stays back after the app was started anew. */
    @Test fun whatWasShownAgainStaysAfterARestart() {
        val a = heads.trained(DislikeWords.BLACK_MAN)!!; val b = heads.trained(DislikeWords.INTERRACIAL)!!
        fun long(l: LookLine) = sqrt(l.w.sumOf { it.toDouble() * it })
        val both = DoubleArray(512) { a.w[it] / long(a) + b.w[it] / long(b) }; val wide = sqrt(both.sumOf { it * it }); val v = FloatArray(512) { (both[it] / wide).toFloat() }
        PictureCheck.forTests = object : Looker {
            override suspend fun picture(c: Clip) = if (c.id == "er-look2") v else scoring { it.no - 1 }
            override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
            override suspend fun sentence(s: String): FloatArray? = null
        }
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(DislikeWords.of(DislikeWords.BLACK_MAN)), 1)).with(Dislike(Disliked.Kind(DislikeWords.of(DislikeWords.INTERRACIAL)), 1)) }; vm.takeDislikes()
        list(List(12, ::clip))
        fun until(what: () -> Boolean) = repeat(300) { if (!what()) { phone!!.pass(25); Thread.sleep(10) } }
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { DiscoverScreen(vm, {}, {}) } }
        repeat(80) { phone!!.pass(25); Thread.sleep(5) }
        vm.openFeed(feed, OnlineOrder.Trending); until { "er-look2" in vm.discover.out }
        vm.callWrong(vm.discover.leftOut.first { it.clip.id == "er-look2" }.clip, emptySet(), ""); phone!!.pass(1_500); until { vm.discover.items.any { it.id == "er-look2" } }
        assertTrue("it is back", vm.discover.items.any { it.id == "er-look2" })
        // The app is started anew.
        val old = vm; phone!!.close(); old.gate.stop(); old.learnJob?.cancel(); old.viewJob?.cancel(); old.modelJob?.cancel()
        vm = Vms.of(app); vm.offline = false; list(List(12, ::clip))
        phone = LookPhone(LookPhone.UPRIGHT).also { it.show(vm) { DiscoverScreen(vm, {}, {}) } }
        repeat(80) { phone!!.pass(25); Thread.sleep(5) }
        vm.openFeed(feed, OnlineOrder.Trending); until { vm.discover.items.isNotEmpty() && vm.discover.items.all { vm.gate.judged(it.id) } && vm.discover.items.none { vm.checkOf(it) == ClipCheck.Waiting } }
        phone!!.pass(1_500)
        assertEquals("hidden again after a restart by", null, vm.discover.out["er-look2"]?.text)
    }

    private companion object { const val LOOK = 300L }
}
