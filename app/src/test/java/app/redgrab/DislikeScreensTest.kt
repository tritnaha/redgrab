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

/** What belongs to "Dislike" on the real screens, on the computer: pressed through what a screen reader finds there. With made-up clips and a stand-in for the picture check. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = "w412dp-h915dp-420dpi")
class DislikeScreensTest {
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
        vm = Vms.of(app); vm.offline = false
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
                vm.disliking?.let { DislikeSheet(vm, it) }
                vm.hidingShown?.let { HidingSheet(vm, it) }
            } } }
        })
        c.windowFocusChanged(true)
        until("the list isn't there") { ids() == (0..8).toList() && saying("quiet hills") != null }
    }
    @After fun close() {
        vm.disliking = null; vm.hidingShown = null; vm.player = null; pass(100)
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

    @Test fun fromThePickedClipToTheListWithoutItsKind() {
        PictureCheck.forTests = eye
        assertNull("offered with nothing picked", saying("Dislike"))
        vm.toggleOnlinePick("er-0"); vm.toggleOnlinePick("er-1"); pass(300); assertNull("offered for two", saying("Dislike"))
        vm.toggleOnlinePick("er-1"); pass(300); press("Dislike")
        assertEquals("er-0", vm.disliking!!.clip.id); assertTrue(vm.onlinePicked.isEmpty())
        for (t in listOf("What don't you want to see?", "Black men", "Black women", "Interracial", "Men only", "In your own words", "#hills0", "This creator", "Only this clip")) assertNotNull(t, saying(t))
        assertTrue("Hide is on with nothing chosen", saying("Hide")!!.off())
        // (The stand-in needs no file.)
        assertNull(all().flatMap { it.words() }.firstOrNull { "downloads" in it })
        press("Black men"); press("Hide")
        until("not hidden") { ids() == listOf(1, 2, 3, 4, 5, 6, 7, 8) || ids() == listOf(1, 2, 4, 6, 7, 8) }
        assertNull(vm.disliking)
        // From its start: nothing that is surely that kind is in it, and what may be is blurred, with the reason.
        opened()
        until("not judged") { ids() == listOf(1, 2, 4, 6, 7, 8) && vm.checkOf(clips[4]) is ClipCheck.Doubtful && vm.checkOf(clips[8]) == ClipCheck.Fine }
        assertEquals(3, vm.discover.hidden)
        press("Blurred: Black men")
        assertEquals(ClipCheck.Fine, vm.checkOf(clips[4])); assertNull("opened as well", vm.player); assertTrue("looking at it says nothing", vm.dislikes.kinds.single().wrong.isEmpty())
        // What was hidden, and one of them back.
        press(" · 3 hidden"); assertNotNull(saying("Hidden · 3")); assertEquals(3, all().count { "Show" in it.words() })
        press("Show"); until("not back") { vm.discover.hidden == 2 }
        assertNotNull(saying("Hidden · 2"))
        // The rest plays from there, one after the other, uncovered: what is hidden isn't skipped where it was asked for.
        vm.openHidden(vm.discover.leftOut.first().clip); pass(300)
        assertEquals(2, vm.player!!.ids.size); assertEquals(1, vm.nextInPlayer(1)); assertEquals(ClipCheck.Fine, vm.checkOpen(vm.discover.leftOut.first().clip)); assertNull(saying("Show it"))
    }

    @Test fun theClipViewAsksToo() {
        PictureCheck.forTests = eye
        vm.openOnlinePlayer(vm.discover.items, 0); pass(400)
        press("Dislike"); press("This creator"); assertTrue(vm.disliking!!.creator)
        press("Only this clip"); assertFalse("both ticked", vm.disliking!!.creator); press("This creator"); press("Hide")
        until("the creator's clips are still there") { ids() == listOf(1, 2, 3, 4, 5, 7, 8) }
        assertEquals("er-1", vm.player!!.run { ids[index] })
        // Doubtful: covered, and shown when asked for.
        vm.closePlayer(); vm.dislike(clips[0], listOf(men)); until("not judged") { vm.checkOf(clips[4]) is ClipCheck.Doubtful }
        vm.player = PlayerSession(vm.discover.items.map { it.id }, vm.discover.items.indexOfFirst { it.id == "er-4" }, vm.discover.items.associateBy { it.id }, browsed = true); pass(400)
        press("Show it"); assertEquals(ClipCheck.Fine, vm.checkOpen(clips[4])); assertNull(saying("Show it"))
        // The thumbs-down says what it was blurred for, which is ticked. Wrong: every other kind is offered, and a line for anything else.
        assertNull("asked without the button", saying("Wrong")); press("Dislike"); assertNotNull(saying("Blurred: black men")); assertEquals(listOf(men), vm.disliking!!.wants.toList()); press("Wrong"); assertNotNull(saying("What is it really?")); assertNull("the question before it is still there", saying("Hide")); assertNotNull(saying("Something else")); assertNull("the kind it was taken for", saying("Black man"))
        for (k in JudgeKind.entries - JudgeKind.BlackMan) assertNotNull(k.label, saying(k.label))
        press("Cancel"); assertNull(vm.disliking); assertTrue(vm.library.judged.now().told("er-4") == null && vm.dislikes.kinds.single().wrong.isEmpty())
        press("Dislike"); press("Wrong"); assertNotNull(saying("None of these")); press("Trans"); assertNull(saying("None of these")); vm.disliking!!.wrong!!.type("a tattoo"); pass(100); press("Done")
        assertNull(vm.disliking); assertEquals("er-4", vm.player!!.run { ids[index] }); assertEquals("er-4 w b m t \"a tattoo\"", vm.library.judged.now().text().lines()[1]); assertEquals(listOf("er-4"), vm.dislikes.kinds.single().wrong.map { it.clip })
        // It is marked, and opens with what was said; the kind isn't ticked any more. Hidden for it all the same it goes.
        press("Dislike"); assertEquals(true, saying("Wrong")!!.config.getOrNull(SemanticsProperties.Selected)); assertTrue(vm.disliking!!.wants.isEmpty()); press("Wrong"); assertEquals(setOf(JudgeKind.Trans) to "a tattoo", vm.disliking!!.wrong!!.run { kinds to words }); press("Cancel")
        press("Dislike"); press("Black men"); press("Hide"); assertFalse(4 in ids()); assertFalse("er-4" in vm.player!!.ids); assertEquals("er-4 r b m mt \"a tattoo\"", vm.library.judged.now().text().lines()[1])
        // Of a clip there is nothing against it isn't asked.
        press("Dislike"); assertNotNull(saying("Hide")); assertNull(saying("Wrong")); press("Cancel")
        // One opened from what was hidden has the button too; one that is there for its tag or its creator doesn't.
        vm.hideTag("hills1"); vm.closePlayer(); opened(); until("not judged") { vm.discover.out["er-3"]?.kind == Why.Kind.Picture }; vm.openHidden(clips[7]); pass(600); assertNull(saying("Dislike")); vm.closePlayer(); vm.openHidden(clips[3]); pass(600); press("Dislike"); assertNotNull(saying("Hidden: black men")); press("Cancel")
        // A clip that isn't from an online list isn't asked about.
        vm.player = PlayerSession(listOf("er-1"), 0, mapOf("er-1" to clips[1])); pass(400)
        assertNotNull(saying("Close")); vm.discover.items.first().let { assertNull(all().firstOrNull { n -> "Dislike" in n.words() }) }
    }

    /** One that is surely of a kind and was on screen already stands there blurred: that is what its sheet says too, not that it was hidden. */
    @Test fun whatStandsBlurredIsNotCalledHidden() {
        PictureCheck.forTests = eye; vm.dislike(clips[0], listOf(men)); until("not judged") { vm.checkOf(clips[5]) is ClipCheck.Hidden }; pass(400)
        assertTrue("${ids()}", 5 in ids()); assertNotNull(saying("Blurred: Black men")); vm.showAnyway(clips[5]); vm.openOnlinePlayer(vm.discover.items, vm.discover.items.indexOfFirst { it.id == "er-5" }); pass(600)
        press("Dislike"); assertNotNull(saying("Blurred: black men")); assertNull(saying("Hidden: black men")); press("Cancel")
    }

    /** What you said is collected under "Dislikes", to be copied or deleted; before there is anything, nothing of it is there. */
    @Test fun whatWasSaidIsCollectedWithTheDislikes() {
        PictureCheck.forTests = eye; picture.value = LookModel.State.Ready
        vm.dislike(clips[0], listOf(men)); vm.library.judged.change { Judgements() }; until("not judged") { vm.checkOf(clips[3]) is ClipCheck.Hidden && vm.checkOf(clips[4]) is ClipCheck.Doubtful }
        settings = true; vm.hidingShown = Hides.Dislikes; pass(600); assertNull(saying("Corrections")); vm.hidingShown = null
        vm.callWrong(clips[4], emptySet(), ""); vm.dislike(clips[3], listOf(men))
        vm.hidingShown = Hides.Dislikes; pass(600); assertNotNull(saying("Corrections")); assertNotNull(saying("1 wrong, 1 right"))
        press("Copy"); val clip = app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString(); assertEquals("RedGrab judged 2\ner-3 r h m m\ner-4 w b m -", clip)
        press("Delete corrections"); assertNotNull(saying("Delete 2 corrections?")); press("Delete"); assertTrue(vm.library.judged.now().told.isEmpty()); assertNull(saying("Corrections"))
        assertEquals("the clip is hidden again", 1, vm.dislikes.kinds.single().toldWrong)
    }

    /** What a covered clip would show stays in the player until the next one is loaded: not a glimpse of it, on the way there or by itself. */
    @Test fun nothingOfACoveredClipIsSeenOnTheWayToTheNext() {
        val fetched = java.util.concurrent.CopyOnWriteArrayList<String>()
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(app).components { add(coil3.intercept.Interceptor { c -> fetched += c.request.data.toString(); c.proceed() }) }.build())
        try {
            PictureCheck.forTests = eye
            vm.dislike(clips[0], listOf(men)); until("not judged") { vm.checkOf(clips[4]) is ClipCheck.Doubtful && vm.checkOf(clips[6]) == ClipCheck.Fine }
            vm.player = PlayerSession(listOf("er-4", "er-6"), 0, listOf(clips[4], clips[6]).associateBy { it.id }, browsed = true); pass(1_500)
            // (Laid out after every frame, as on a phone: a picture is fetched once it is known how large it is to be.)
            fun drawn(what: String, ok: () -> Boolean) = until(what) { all(); ok() }
            repeat(20) { pass(25); all() }; assertNotNull(saying("Show it")); assertFalse("under its cover", "https://x.invalid/4.gif" in fetched)
            vm.movePlayer(1); drawn("the next one isn't there") { "https://x.invalid/6.gif" in fetched }
            assertEquals("er-6", vm.player!!.run { ids[index] }); assertFalse("on the way to the next", "https://x.invalid/4.gif" in fetched)
            // And there after all when it is asked for.
            vm.movePlayer(-1); assertEquals("a step goes past it", 1, vm.player!!.index); vm.player = vm.player!!.copy(index = 0); pass(600)
            press("Show it"); drawn("not shown") { "https://x.invalid/4.gif" in fetched }
        } finally { coil3.SingletonImageLoader.reset() }
    }

    /** Your own lists hide nothing: there is nothing to ask about a clip in one of them. */
    @Test fun aClipInAListOfYourOwnIsNotAskedAbout() {
        vm.openOnlinePlayer(vm.discover.items, 0); pass(400); assertNotNull(saying("Dislike")); vm.closePlayer()
        vm.discover = vm.discover.copy(feed = Feed.RedditSaved); pass(300)
        vm.openOnlinePlayer(vm.discover.items, 0); pass(400); assertNotNull(saying("Close")); assertNull(saying("Dislike")); vm.closePlayer()
        vm.toggleOnlinePick("er-0"); pass(300); assertNotNull(saying("1 selected")); assertNull(saying("Dislike"))
    }

    /** Neither one of the list nor one of those shown where it ends stays picked once it is gone: "2 selected" would save what isn't there. */
    @Test fun whatIsTakenOutIsNotPickedAnyMore() {
        val more = clips[1].copy(id = "er-20", user = "elsewhere")
        vm.endPicks = EndPicks(endKey(vm.discover), listOf(more)); vm.onlinePicked = setOf("er-0", "er-6", "er-1", "er-20"); pass(300); assertNotNull(saying("4 selected"))
        vm.dislike(clips[0], creator = true); pass(300); assertEquals(setOf("er-1", "er-20"), vm.onlinePicked)
        vm.dislike(more, creator = true); pass(300); assertEquals(setOf("er-1"), vm.onlinePicked)
    }

    @Test fun whatIsStillBeingLookedAtIsCoveredHoweverLongThatTakes() {
        PictureCheck.forTests = eye; slow = "er-7"
        vm.dislike(clips[0], listOf(men)); until("the check isn't on") { vm.gate.on }
        opened(); pass(300)
        assertEquals(ClipCheck.Waiting, vm.checkOf(clips[7])); assertNotNull(saying("Not looked at yet"))
        vm.openOnlinePlayer(vm.discover.items, vm.discover.items.indexOfFirst { it.id == "er-7" }); pass(200)
        assertEquals(ClipCheck.Waiting, vm.checkOpen(clips[7])); assertNull("there is no verdict to go against yet", saying("Show it")); assertNotNull(saying("Dislike"))
        assertEquals("said of the tile and of the clip that is open", 2, all().count { "Not looked at yet" in it.words() })
        if (System.getenv("LOOKS") != null) { System.setProperty("roborazzi.test.record", "true"); com.github.takahirom.roborazzi.captureScreenRoboImage("build/looks/dislike-clip-waiting.png") }
        shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MINUTES); pass(100)
        assertEquals(ClipCheck.Waiting, vm.checkOpen(clips[7])); assertNull(saying("Show it"))
        // Nothing came of it: said at once, and shown when it is asked for. No description hears of that.
        held.complete(Unit); pass(300); assertEquals(ClipCheck.NotChecked, vm.checkOpen(clips[7])); assertNotNull(saying("Not checked")); assertNotNull(saying("Show it"))
        vm.closePlayer(); pass(200); assertNull(saying("Not looked at yet")); assertNotNull(saying("Blurred: Not checked"))
        press("Blurred: Not checked"); assertEquals(ClipCheck.Fine, vm.checkOf(clips[7])); assertNull("opened as well", vm.player); assertTrue(vm.dislikes.kinds.single().wrong.isEmpty())
    }

    /** A description without the picture check hides nothing: the list says so, and what can be done about it. */
    @Test fun theListSaysWhenPicturesCantBeLookedAt() {
        fun row() = all().flatMap { it.words() }.firstOrNull { it.startsWith("Picture check") || it.startsWith("Own words: ") }
        // Without a description nobody even asks for the file.
        settings = true; pass(200); LookHalf.entries.forEach { LookModel.of(it).asked = false }; settings = false; pass(300); assertNull("there is nothing to check by", row()); assertFalse(LookHalf.entries.any { LookModel.of(it).asked })
        LookModel.state(app); LookModel.state(app, LookHalf.Words)
        vm.dislike(clips[0], listOf(men)); picture.value = LookModel.State.Missing; pass(300)
        assertEquals("Picture check not downloaded", row()); assertEquals(8, ids().size); assertNotNull(saying("Download"))
        // (There is no background work in this test: the download can't be started, and that is said.)
        press("Download"); assertEquals("Picture check: couldn't start the download", row()); assertNotNull(saying("Try again")); assertNull(saying("Download"))
        picture.value = LookModel.State.Fetching(LookHalf.Picture.bytes * 45 / 100 + 1, LookHalf.Picture.bytes); pass(300)
        assertEquals("Picture check: downloading 45% of 91 MB", row()); assertNull(saying("Try again")); assertNull(saying("Download"))
        // Not where the kind was asked for, nor in a list of your own, nor in the clip view.
        val here = vm.discover; vm.discover = here.copy(feed = Feed.EromeSearch("black men")); pass(300); assertNull(row())
        vm.discover = here.copy(feed = Feed.RedditSaved); pass(300); assertNull(row()); vm.discover = here; pass(300); assertNotNull(row())
        picture.value = LookModel.State.Ready; pass(300); assertNull(row())
        // Words of your own wait for the second file. One that was read already doesn't.
        vm.dislike(clips[1], listOf(Want(null, "tall hats"))); words.value = LookModel.State.Missing; pass(300); assertEquals("Own words: not downloaded · 70 MB", row()); assertNotNull(saying("Download"))
        vm.library.dislikes.change { all -> Dislikes(all.list.map { if (it.label == "Tall hats") it.copy(said = Vec.whole(listOf(FloatArray(512) { 1f }))) else it }) }; vm.takeDislikes(); pass(300); assertNull(row())
        picture.value = LookModel.State.Missing; pass(300); assertNotNull(row()); vm.dislikes.kinds.forEach { vm.switchDislike(it.key, false) }; pass(300); assertNull("nothing is on", row())
    }

    /** "Trans" and "gay" are labels of the content filter as well: offered along with the description while it still shows them, and a word when it doesn't. */
    @Test fun theSheetOffersTheLabelThatGoesWithIt() {
        PictureCheck.forTests = eye
        vm.toggleOnlinePick("er-0"); pass(300); press("Dislike"); assertNull(saying("Filter: Trans off"))
        vm.disliking!!.type("shemale"); pass(300); assertNotNull(saying("RedGifs' label Trans is hidden already.")); assertNull(saying("Filter: Trans off"))
        press("Men only"); assertNotNull(saying("RedGifs' label Gay is hidden already."))
        vm.disliking = null; vm.filterHere(ContentPrefs.ALL.toSet()); vm.toggleOnlinePick("er-0"); pass(300); press("Dislike"); press("Men only"); vm.disliking!!.type("shemale"); pass(300)
        assertNull(saying("RedGifs' label Trans is hidden already.")); assertEquals(listOf(true, true), listOf("Filter: Trans off", "Filter: Gay off").map { saying(it)!!.config.getOrNull(SemanticsProperties.Selected) })
        press("Filter: Gay off"); assertEquals(false, saying("Filter: Gay off")!!.config.getOrNull(SemanticsProperties.Selected))
        press("Hide"); assertEquals(ContentPrefs.ALL.toSet() - "trans", vm.contentPrefs); vm.undoDislike(); assertEquals(ContentPrefs.ALL.toSet(), vm.contentPrefs)
    }

    @Test fun theDownloadStandsInTheSheetsPlace() {
        vm.toggleOnlinePick("er-0"); pass(300); press("Dislike")
        assertNotNull(saying("The picture check downloads 91 MB once."))
        press("Black men"); press("Hide")
        assertTrue(vm.disliking!!.sent); assertEquals(1, vm.dislikes.kinds.size)
        // (There is no background work in this test: it says that it failed, and offers to try again.)
        picture.value = LookModel.State.Failed("No connection"); pass(300)
        assertNotNull(saying("No connection")); assertNotNull(saying("Try again")); assertNull(saying("Goes on when this is closed."))
        picture.value = LookModel.State.Fetching(LookHalf.Picture.bytes / 4 + 1, LookHalf.Picture.bytes); pass(300)
        assertNotNull(saying("Downloading 25% of 91 MB")); assertNull(saying("Try again"))
        picture.value = LookModel.State.Ready; pass(600)
        assertNull("it stays open with all there", vm.disliking)
        // What needs no pictures downloads nothing and just closes.
        picture.value = LookModel.State.Missing
        vm.toggleOnlinePick(vm.discover.items.last().id); pass(300); press("Dislike"); press("Only this clip"); press("Hide")
        assertNull(vm.disliking); assertEquals(LookModel.State.Missing, picture.value)
        // "Undo" in the progress takes it back.
        vm.toggleOnlinePick(vm.discover.items.last().id); pass(300); press("Dislike"); press("Interracial"); press("Hide")
        assertEquals(2, vm.dislikes.kinds.size); press("Undo"); assertEquals(1, vm.dislikes.kinds.size); assertNull(vm.disliking)
        // With no description left the file is for nothing: it isn't fetched any further.
        vm.deleteDislike(vm.dislikes.kinds.single().key)
        vm.toggleOnlinePick(vm.discover.items.last().id); pass(300); press("Dislike"); press("Interracial"); press("Hide")
        picture.value = LookModel.State.Fetching(5, LookHalf.Picture.bytes); pass(300); press("Undo"); assertTrue(vm.dislikes.kinds.isEmpty())
        until("it is still being fetched") { picture.value == LookModel.State.Missing || picture.value == LookModel.State.Unsupported }
        // One you started by hand goes on when something else is taken back.
        vm.toggleOnlinePick(vm.discover.items.last().id); pass(300); press("Dislike"); press("Only this clip"); press("Hide")
        picture.value = LookModel.State.Fetching(5, LookHalf.Picture.bytes); vm.undoDislike(); pass(600); assertTrue(picture.value is LookModel.State.Fetching)
    }

    /** The row "Picture check" while a faster file is still to come: what its buttons do is what its line speaks of, and the check can always be removed. */
    @Test fun theFasterFileLeavesTheOtherButtonsWhereTheyWere() {
        PictureCheck.forTests = eye; val newer = LookModel.of(LookHalf.Picture).newer
        fun row() = all().flatMap { it.words() }.filter { it in listOf("Download", "Try again", "Remove file") || it.startsWith("Faster file") || it.startsWith("Own words: ") }
        try {
            vm.switchKind(men, true); picture.value = LookModel.State.Ready; words.value = LookModel.State.Ready; newer.value = LookModel.State.Missing
            vm.hidingShown = Hides.Dislikes; pass(600)
            assertEquals(listOf("Faster file over Wi-Fi", "Download", "Remove file"), row())
            press("Remove file"); assertNotNull(saying("Remove the picture check?")); press("Cancel")
            newer.value = LookModel.State.Failed("Couldn't be downloaded"); pass(300); assertEquals(listOf("Faster file: couldn't be downloaded", "Try again", "Remove file"), row())
            newer.value = LookModel.State.Fetching(1); pass(300); assertEquals(listOf("Faster file: downloading 0% of 91 MB", "Remove file"), row())
            // A description in own words: its half comes first, in the line and for the button.
            vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(Want(null, "tall hats")), 1)) }; newer.value = LookModel.State.Missing
            words.value = LookModel.State.Waiting; pass(300); assertEquals(listOf("Own words: waiting for the download", "Remove file"), row())
            words.value = LookModel.State.Ready; pass(300); assertEquals(listOf("Faster file over Wi-Fi", "Download", "Remove file"), row())
        } finally { newer.value = null }
    }

    @Test fun aPhoneWithoutTheLibraryIsNotAskedForDescriptions() {
        picture.value = LookModel.State.Unsupported
        vm.toggleOnlinePick("er-0"); pass(300); press("Dislike")
        assertNotNull(saying("The picture check doesn't run on this phone.")); assertNull(saying("Black men"))
        press("#hills0"); press("Hide"); assertEquals(listOf("hills0"), vm.hiddenTags.map { it.lowercase() }); assertNull(vm.disliking)
    }

    @Test fun sfwModeClosesWhatIsOpenAndAsksNothing() {
        vm.toggleOnlinePick("er-0"); pass(300); press("Dislike"); vm.hidingShown = Hides.Tags; pass(300)
        vm.changeSfw(true); pass(300)
        assertNull(vm.disliking); assertNull(vm.hidingShown); assertNull(saying("What don't you want to see?"))
        vm.askDislike(clips[0]); assertNull(vm.disliking)
        // Nor does the list of what was hidden come back by itself with the end of it.
        vm.changeSfw(false); opened(); vm.dislike(clips[1], onlyThis = true); pass(300); press(" · 1 hidden"); assertNotNull(saying("Hidden · 1"))
        vm.changeSfw(true); pass(300); vm.changeSfw(false); pass(600); assertNull(all().flatMap { it.words() }.firstOrNull { it.startsWith("Hidden · ") }); vm.changeSfw(true); pass(300)
        // In Settings the lists wait for the phone's unlock then: nothing of them is on screen before.
        settings = true; vm.settingsPage = SettingsGroup.Browsing; pass(600)
        press("Hidden tags"); assertNull(vm.hidingShown); assertNotNull(vm.identityAsk); vm.identityAsk = null
    }

    /** The kinds that are offered are switched on in Settings as they are, without a clip to start from, and off again. */
    @Test fun theOfferedKindsNeedNoClip() {
        PictureCheck.forTests = eye
        until("nothing is listed") { ids().isNotEmpty() }
        val all = ids(); settings = true; vm.settingsPage = SettingsGroup.Browsing; pass(600)
        assertTrue(vm.dislikes.isEmpty); press("Dislikes")
        for (k in listOf("Black men", "Black women", "Interracial", "Men only", "Pegging", "Women in charge", "Cuckold", "Drawn or animated")) { assertNotNull(k, saying(k)); assertNull(saying("Forget the clips of $k")) }
        press("Hide Black men")
        assertEquals(listOf("Black men"), vm.dislikes.kinds.map { it.label }); assertTrue("a clip was needed", vm.dislikes.list.single().disliked.isEmpty())
        // Back at the list, from its start.
        fun list(to: Boolean) { vm.hidingShown = null; settings = !to; pass(600); if (to) opened() }
        list(true); until("nothing is hidden") { ids() == all - listOf(3, 5) && vm.checkOf(clips[4]) is ClipCheck.Doubtful }
        list(false); press("Dislikes"); press("Hide Men only"); assertEquals(setOf("Men only", "Black men"), vm.dislikes.kinds.mapTo(HashSet()) { it.label })
        vm.hidingShown = null; pass(600); assertNotNull(saying("2 kinds"))
        press("Dislikes"); press("Hide Men only"); press("Hide Black men"); assertTrue(vm.dislikes.kinds.isEmpty()); until("not back") { ids() == all }
        vm.hidingShown = null; pass(600); assertNull("what is off is counted", saying("2 kinds"))
        // Kept, and there again when the app starts.
        assertEquals(listOf(false, false), vm.library.dislikes.now().list.map { it.on })
    }

    /** RedGifs' own tags and its label for a kind are offered under its switch, and only once it is on: each is hidden and shown again by its own tap. */
    @Test fun tagsAndTheLabelAreOfferedUnderTheSwitch() {
        PictureCheck.forTests = eye; settings = true; vm.settingsPage = SettingsGroup.Browsing; pass(600); press("Dislikes")
        for (t in listOf("#Femdom", "#Pegging", "#Cuckold", "Filter: Animated off", "Filter: Gay off")) assertNull(t, saying(t))
        press("Hide Women in charge"); for (t in listOf("#Femdom", "#Dominatrix", "#Mistress", "#Ballbusting")) assertNotNull(t, saying(t)); assertNull(saying("#Pegging"))
        assertTrue("nothing is hidden by itself", vm.hiddenTags.isEmpty()); press("#Femdom"); press("#Mistress"); assertEquals(listOf("Femdom", "Mistress"), vm.hiddenTags); press("#Mistress"); assertEquals(listOf("Femdom"), vm.hiddenTags)
        press("Hide Drawn or animated"); assertTrue("animated" in vm.contentPrefs); press("Filter: Animated off"); assertFalse("animated" in vm.contentPrefs); press("Filter: Animated off"); assertTrue("animated" in vm.contentPrefs)
        // Off again: the chips go, what you hid stays.
        press("Hide Women in charge"); assertNull(saying("#Femdom")); assertEquals(listOf("Femdom"), vm.hiddenTags)
    }

    @Test fun bothListsAreReachedFromSettings() {
        PictureCheck.forTests = eye
        vm.dislike(clips[0], listOf(men), creator = true); vm.dislike(clips[1], onlyThis = true); vm.hideTag("hills2")
        until("not hidden") { ids().none { it in listOf(0, 1, 2, 6, 8) } }
        settings = true; vm.settingsPage = SettingsGroup.Browsing; pass(600)
        press("Dislikes"); assertEquals(Hides.Dislikes, vm.hidingShown)
        assertNotNull(saying("Picture check")); assertNotNull(saying("Single clips"))
        press("Hide Black men"); assertTrue(vm.dislikes.kinds.isEmpty()); press("Hide Black men"); assertEquals(1, vm.dislikes.kinds.size)
        assertNull("there are others", saying("Own words and creators: dislike an online clip."))
        press("Delete @somebody0"); assertTrue(vm.dislikes.creators.isEmpty())
        fun ones() = vm.dislikes.list.count { it.what is Disliked.One }
        press("Show single clips again"); assertEquals("before the question was answered", 1, ones()); press("Show"); assertEquals(0, ones())
        // One of the four stays there, on, and has forgotten the clip it was said of.
        press("Forget the clips of Black men"); assertEquals(listOf(true to 0), vm.dislikes.list.map { it.on to it.disliked.size }); assertNull(saying("Forget the clips of Black men"))
        assertNotNull(saying("Own words and creators: dislike an online clip."))
        press("Hide Black men"); assertTrue(vm.dislikes.kinds.isEmpty())
        // Clips that are shown only because they were opened, up to 13.129, would go with it: that is asked about too.
        fun ex(i: Int, at: Long) = Example("er-$i", at)
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(men), 1, wrong = listOf(ex(3, -1), ex(5, -2)))) }; vm.hidingShown = null; vm.switchKind(men, true); pass(300); vm.hidingShown = Hides.Dislikes; pass(600)
        press("Forget the clips of Black men"); assertNotNull(saying("2 opened before")); press("Cancel"); vm.library.dislikes.change { it.with(it[Disliked.Kind(men).key]!!.copy(wrong = listOf(ex(3, -1), ex(5, 2), ex(6, 3)))) }; vm.switchKind(men, false); pass(300)
        press("Forget the clips of Black men"); assertNotNull(saying("2 wrong, 1 opened before")); press("Forget"); assertTrue(vm.dislikes[Disliked.Kind(men).key]!!.wrong.isEmpty())
        vm.hidingShown = null; pass(600)
        press("Hidden tags"); assertNotNull(saying("Same as RedGifs' blocked tags")); assertNotNull(saying("Needs the RedGifs sign-in"))
        press("Remove #hills2"); assertTrue(vm.hiddenTags.isEmpty()); until("not back") { ids() == (0..8).toList() }
    }
}
