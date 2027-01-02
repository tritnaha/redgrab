package app.redgrab

import android.os.Looper
import app.redgrab.ui.askDislike
import app.redgrab.ui.pageAt
import app.redgrab.ui.saidWrong
import app.redgrab.ui.wrongDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Dislikes and hidden tags in the app's own view model, on the computer. Pages come from what the app keeps of pages, or from a stand-in
 * for RedGifs; what the picture check sees is made up from the trained lines themselves, so that any numbers they come with will do.
 */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class VmDislikeTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private lateinit var vm: MainViewModel
    private val feed = Feed.EromeSearch("quiet hills")

    /** RedGifs, as far as it is asked here. */
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
    @Volatile private var blocked = listOf<String>()
    @Volatile private var refuses = false
    @Volatile private var gifs = mapOf<String, JSONObject>()
    /** While it is there, RedGifs' stand-in keeps its answer: a quick one comes before the next line of the test. */
    @Volatile private var held: java.util.concurrent.CountDownLatch? = null
    private fun signIn(name: String = "u1") {
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { chain ->
            held?.await(5, TimeUnit.SECONDS)
            val req = chain.request(); asked += "${req.method} ${req.url.encodedPath}"
            val path = req.url.encodedPath
            val body = when {
                req.method == "PATCH" -> JSONObject(Buffer().also { req.body!!.writeTo(it) }.readUtf8()).let { o ->
                    if (!refuses) { sent += o; o.getJSONArray("operations").getJSONObject(0).let { if (it.getString("path") == "/blocked_tags") blocked = it.getJSONArray("value").strings() } }; "{}" }
                path == "/v1/me" -> JSONObject().put("username", name).put("blockedTags", JSONArray(blocked)).toString()
                path.startsWith("/v2/gifs/") -> gifs[path.removePrefix("/v2/gifs/")]?.let { JSONObject().put("gif", it).toString() } ?: "{}"
                path == "/v2/niches/search" -> """{"page":1,"pages":1,"total":2,"niches":[{"id":"hats","name":"Hats","gifs":5,"subscribers":9},{"id":"rain","name":"Rain","gifs":5,"subscribers":9}]}"""
                else -> "{}"
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(if (refuses && req.method == "PATCH") 400 else 200).message("x").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        vm.prefs.token = "h." + java.util.Base64.getUrlEncoder().encodeToString("""{"sub":"$name"}""".toByteArray()) + ".s"
        vm.prefs.userAgent = "TestBrowser/1.0"; vm.prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400
        vm.signedIn = true
    }

    private val eye = object : Looker {
        val sees = HashMap<String, FloatArray>(); val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        var words = false; var blind = setOf<String>()
        /** Those of whom nothing is heard until [held] is open; null: all of them. */
        var slow: Set<String>? = null
        /** Nobody answers until this is open. */
        @Volatile var held: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        override suspend fun picture(c: Clip): FloatArray? { asked += c.id; if (slow?.contains(c.id) != false) held?.await(); return if (c.id in blind) null else sees[c.id] ?: plain }
        override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
        override suspend fun sentence(s: String): FloatArray? { asked += s; return if (words) FloatArray(512).also { it[3] = 1f } else null }
    }
    private val heads by lazy { LookHeads.read(app.assets.open(LookHeads.NUMBERS).readBytes(), app.assets.open(LookHeads.ABOUT).reader().readText()) }
    /** A picture that scores [z] on the line for [concept]. */
    private fun scoring(concept: String, z: (Cuts) -> Float): FloatArray {
        val l = heads.trained(concept)!!; val long = sqrt(l.w.sumOf { it.toDouble() * it })
        val a = DoubleArray(512) { l.w[it] / long }
        val b = DoubleArray(512) { ((it * 7919) % 13 - 6).toDouble() }; val along = b.indices.sumOf { b[it] * a[it] }; for (i in b.indices) b[i] -= along * a[i]
        val wide = sqrt(b.sumOf { it * it }); val c = ((z(l.cuts) + l.offset) / long).coerceIn(-1.0, 1.0); val s = sqrt(1 - c * c)
        return FloatArray(512) { (c * a[it] + s * b[it] / wide).toFloat() }
    }
    /** The same, and as far from [other] as it can be. */
    private fun scoring(concept: String, other: String, z: (Cuts) -> Float): FloatArray {
        val l = heads.trained(concept)!!; val o = heads.trained(other)!!; val long = sqrt(l.w.sumOf { it.toDouble() * it }); val a = DoubleArray(512) { l.w[it] / long }
        val along = a.indices.sumOf { o.w[it] * a[it] }; val b = DoubleArray(512) { along * a[it] - o.w[it] }; val wide = sqrt(b.sumOf { it * it })
        val c = ((z(l.cuts) + l.offset) / long).coerceIn(-1.0, 1.0); val s = sqrt(1 - c * c); return FloatArray(512) { (c * a[it] + s * b[it] / wide).toFloat() }
    }
    private val plain by lazy { scoring(DislikeWords.BLACK_MAN) { it.no - 2 } }
    private val sure by lazy { scoring(DislikeWords.BLACK_MAN) { it.sure + .5f } }
    private val unsure by lazy { scoring(DislikeWords.BLACK_MAN) { (it.doubt + it.sure) / 2 } }
    private val blackMen = DislikeWords.of(DislikeWords.BLACK_MAN)

    @get:org.junit.Rule val noRoute = NoRoute()
    /** All that were made here. One left behind asks for the model in its own test's folder, and what it finds would be said of the next test's. */
    private val made = ArrayList<MainViewModel>()
    private fun another() = Vms.of(app).also { made += it }
    @Before fun open() { vm = another(); idle() }
    @After fun close() {
        PictureCheck.forTests = null; for (vm in made) { vm.gate.stop(); vm.learnJob?.cancel(); vm.viewJob?.cancel(); vm.modelJob?.cancel(); vm.tagsJob?.cancel() }
        // (Not taken away but shut: what this view model still asks for afterwards must not reach the site.)
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { throw java.io.IOException("shut") }.build()
    }

    /** (What changed is passed on as the screen does it.) */
    private fun idle(ms: Long = 1) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS) }
    private fun until(what: String, ok: () -> Boolean) { repeat(400) { idle(); if (ok()) return; Thread.sleep(25) }; error("$what: ${ids()} · ${vm.discover.error} · ${vm.player?.ids} · ${vm.dislikes}") }
    private fun ids() = vm.discover.items.joinToString(" ") { it.id.removePrefix("er-") }
    private fun shown(w: String) = until("not $w") { ids() == w && !vm.discover.loading }
    private fun clip(id: String, user: String = "", vararg tags: String) = Clip(id = id, hd = "https://x.invalid/$id.mp4", sd = null, thumb = "https://x.invalid/$id.jpg", duration = 5.0, width = 90, height = 160,
        hasAudio = false, user = user, created = 1, sources = emptySet(), tags = tags.toList())
    private fun e(id: String, user: String = "", vararg tags: String) = clip("er-$id", user, *tags)
    private fun page(n: Int, clips: List<Clip>, pages: Int = 1, f: Feed = feed) = vm.pageCache.put(vm.pageCache.key(f, OnlineOrder.Trending, n, null, vm.pageSalt(vm.discover.copy(feed = f))), OnlinePage(clips, n, pages))
    private fun list(vararg c: Clip, f: Feed = feed) { page(1, c.toList(), f = f); vm.openFeed(f, OnlineOrder.Trending) }
    private fun on(id: String) = vm.discover.loaded.first { it.id == "er-$id" }
    private fun stored() = DislikeStore(File(app.filesDir, "dislikes.json")).now()

    @Test fun withoutAnythingHiddenNothingIsDone() {
        PictureCheck.forTests = eye
        list(e("a"), e("b")); shown("a b"); idle(5_000)
        assertFalse(vm.gate.on); assertTrue(eye.asked.isEmpty()); assertNull(vm.viewJob); assertNull(vm.modelJob); assertNull(vm.learnJob)
        assertFalse(File(app.filesDir, "dislikes.json").exists())
        assertEquals(LookModel.State.Missing::class, (LookModel.state(app).value.takeIf { it is LookModel.State.Missing } ?: LookModel.State.Missing)::class)
        vm.noteShown(vm.discover.items); until("not noted") { vm.library.seen.size == 2 }
    }

    @Test fun aCreatorGoesAndUndoBringsTheClipsBack() {
        list(e("a", "ann"), e("b", "bob"), e("c", "Ann"), e("d")); shown("a b c d")
        vm.openOnlinePlayer(vm.discover.items, 2)
        vm.dislike(on("c"), creator = true)
        assertEquals("b d", ids()); assertEquals(2, vm.discover.hidden); assertEquals(listOf("@Ann", "@Ann"), vm.discover.leftOut.map { it.why.text })
        // The clip view goes on with the next one.
        assertEquals(listOf("er-b", "er-d") to 1, vm.player!!.ids to vm.player!!.index)
        vm.undoDislike()
        assertEquals("a b c d", ids()); assertEquals(0, vm.discover.hidden); assertEquals("er-c", vm.player!!.run { ids[index] }); assertTrue(vm.dislikes.isEmpty)
        vm.undoDislike(); assertEquals("only the last one, once", "a b c d", ids())
        // Only this clip, and stored.
        vm.closePlayer(); vm.dislike(on("a"), onlyThis = true); assertEquals("b c d", ids())
        until("not stored") { stored().clips.keys == setOf("er-a") }
        // The next list, and a new start of the app, leave it out from the beginning.
        val vm2 = another(); until("not read") { !vm2.dislikes.isEmpty }
        vm.openFeed(feed); shown("b c d")
        // What was hidden can be opened, and shown again: the list has it back.
        vm.openHidden(on("a")); assertEquals(listOf("er-a"), vm.player!!.ids); assertEquals(ClipCheck.Fine, vm.checkOpen(on("a")))
        vm.showAnyway(on("a")); assertEquals("a b c d", ids()); assertTrue(vm.dislikes.isEmpty)
        // Nothing said, nothing hidden; too wide words are nothing said.
        vm.dislike(on("a"), wants = listOf(Want(null, "women"))); vm.dislike(on("a")); assertTrue(vm.dislikes.isEmpty && ids() == "a b c d")
    }

    @Test fun aHiddenTagIsHiddenOnEverySiteButWhereItWasAskedFor() {
        list(e("a", "", "Tall Hats"), e("b", "", "hat"), e("c", "", "tall-hats", "Rain")); shown("a b c")
        vm.hideTag("tall hats"); assertEquals("b", ids()); assertEquals(listOf("tall hats"), vm.prefs.hiddenTags); assertTrue(vm.isHiddenTag("TallHats"))
        assertEquals(setOf("#tall hats"), vm.discover.leftOut.map { it.why.text }.toSet())
        // At load, too.
        vm.openFeed(feed); shown("b"); assertEquals(2, vm.discover.hidden)
        val own = Feed.EromeSearch("tall hats"); list(e("x", "", "Tall Hats"), e("y", "", "Tall Hats", "Rain"), f = own); shown("x y")
        assertEquals(listOf(Hiding("#tall hats", tag = "tall hats")), vm.hiddenButOpened())
        vm.hideTag("rain"); assertEquals("x", ids())
        vm.showAgain(vm.hiddenButOpened().single()); assertEquals(listOf("rain"), vm.hiddenTags); assertTrue(vm.hiddenButOpened().isEmpty())
        vm.unhideTag("RAIN"); assertEquals("x y", ids()); assertTrue(vm.prefs.hiddenTags.isEmpty())
        // From what is stored: something added elsewhere in the meantime isn't lost.
        vm.prefs.hiddenTags = listOf("Snow"); vm.hideTag("Fog"); assertEquals(listOf("Snow", "Fog"), vm.hiddenTags)
        // By the way of the sheet, with its undo.
        vm.dislike(on("x"), tags = listOf("Tall Hats", "snow")); assertEquals(listOf("Snow", "Fog", "Tall Hats"), vm.hiddenTags)
        vm.undoDislike(); assertEquals(listOf("Snow", "Fog"), vm.hiddenTags)
    }

    @Test fun aDescriptionGoesByThePicture() {
        PictureCheck.forTests = eye
        // (The disliked one can't be looked at yet: the line is the trained one as it is.)
        eye.sees += mapOf("er-c" to sure, "er-d" to unsure, "er-e" to sure, "er-f" to unsure); eye.blind = setOf("er-b")
        // The words say otherwise everywhere: they count for nothing here.
        list(e("a", "", "BBC"), e("b"), e("c", "", "Rain"), e("d"), e("e"), e("f"), e("g")); shown("a b c d e f g")
        vm.dislike(on("b"), wants = listOf(blackMen))
        assertEquals("a c d e f g", ids())
        until("not looked at") { ids() == "a d f g" && vm.checkOf(on("d")) is ClipCheck.Doubtful && vm.checkOf(on("f")) is ClipCheck.Doubtful }
        assertEquals("Black men", (vm.checkOf(on("d")) as ClipCheck.Doubtful).why.text); assertEquals(ClipCheck.Fine, vm.checkOf(on("a")))
        assertEquals(setOf("er-b" to Why.Kind.Clip, "er-c" to Why.Kind.Picture, "er-e" to Why.Kind.Picture), vm.discover.leftOut.map { it.clip.id to it.why.kind }.toSet())
        assertTrue(vm.dislikesWaiting.isEmpty())
        until("not stored") { !stored().isEmpty }; assertNull(stored().list.single().disliked.single().v)
        // Swiping goes past the doubtful ones, both ways; they aren't noted as shown.
        vm.openOnlinePlayer(vm.discover.items, 0); assertEquals(3, vm.nextInPlayer(1)); vm.movePlayer(1); assertEquals("er-g", vm.player!!.run { ids[index] }); assertNull(vm.nextInPlayer(1))
        vm.movePlayer(1); assertEquals(3, vm.player!!.index); vm.movePlayer(-1); assertEquals(0, vm.player!!.index); vm.closePlayer()
        vm.noteShown(vm.discover.items); until("not noted") { vm.library.seen.size == 2 }
        // Shown anyway: only that one is, and nothing is learned from it. Called wrong, something is.
        vm.showAnyway(on("d")); assertEquals(ClipCheck.Fine, vm.checkOf(on("d"))); assertTrue(vm.dislikes.list.single().wrong.isEmpty()); assertNull(vm.library.judged.now().told("er-d"))
        vm.callWrong(on("d"), emptySet(), ""); assertEquals(ClipCheck.Fine, vm.checkOf(on("d"))); assertEquals(listOf("er-d"), vm.dislikes.list.single().wrong.map { it.clip })
        idle(1_000); assertEquals(ClipCheck.Fine, vm.checkOf(on("d"))); assertNull("its picture was fetched for that", vm.dislikes.list.single().wrong.single().v)
        // One that was taken out, too: it is back in its place.
        vm.showAnyway(on("c")); assertEquals("a c d f g", ids())
        // Off: everything is there again, and nothing is asked.
        vm.switchDislike(vm.dislikes.list.single().key, false); assertEquals("a b c d e f g", ids()); assertFalse(vm.gate.on)
        val n = eye.asked.size; vm.openFeed(feed); shown("a b c d e f g"); idle(5_000); assertEquals(n, eye.asked.size)
        // On again, with its clips: the one it was said of is out at once.
        vm.switchDislike(vm.dislikes.list.single().key, true); assertFalse("er-b" in vm.discover.items.map { it.id })
        vm.deleteDislike(vm.dislikes.list.single().key); assertTrue(vm.dislikes.isEmpty && ids().contains("b"))
        // What the picture of a disliked clip is like is kept with your own words, so that they can learn from it: also when it can only be looked at later.
        eye.words = true; vm.dislike(on("b"), wants = listOf(Want(null, "men with tall hats"))); idle(500); assertNull(vm.dislikes.list.single().disliked.single().v)
        eye.blind = emptySet(); vm.relearn(); until("no picture kept") { !stored().isEmpty && stored().list.single().disliked.single().let { it.clip == "er-b" && it.v != null } }
    }

    @Test fun aSavedOrOwnListIsLeftAlone() {
        PictureCheck.forTests = eye; signIn()
        eye.sees["er-a"] = sure; eye.sees["rg1"] = sure
        val own = Feed.Collection("abc", "Mine"); list(clip("rg1", "ann", "Rain"), clip("rg2", "ann"), f = own); until("not there") { vm.discover.items.size == 2 }
        vm.hideTag("rain"); vm.dislike(vm.discover.items[1], wants = listOf(blackMen), creator = true)
        idle(2_000); Thread.sleep(200); idle(2_000)
        assertEquals("rg1 rg2", ids()); assertEquals(0, vm.discover.hidden); assertFalse("rg1" in eye.asked)
        // Opened from the Saved side nothing is passed over or checked, whatever the online list thinks of the clip.
        vm.openPlayer(vm.discover.items, 0); assertEquals(1, vm.nextInPlayer(1)); assertEquals(ClipCheck.Fine, vm.checkOpen(vm.discover.items[0]))
    }

    @Test fun ownWordsWaitForTheWordsHalf() {
        PictureCheck.forTests = eye
        list(e("a"), e("b")); shown("a b")
        vm.dislike(on("a"), wants = listOf(Want(null, "tall hats")))
        assertEquals("b", ids())
        until("not waiting") { vm.dislikesWaiting == setOf("words:tall hats") && eye.asked.any { "tall hats" in it } }
        assertFalse("nothing to judge by yet, so nothing is plain", vm.gate.on); assertNull(vm.dislikes.list.single().said)
        // There now: asked again after a while, kept, and never asked again.
        eye.words = true; idle(61_000); until("still waiting") { vm.dislikesWaiting.isEmpty() && vm.gate.on }
        until("not stored") { stored().list.singleOrNull()?.said != null }
        val n = eye.asked.count { "tall hats" in it }; vm.relearn(); idle(2_000); Thread.sleep(200); idle(2_000); assertEquals(n, eye.asked.count { "tall hats" in it })
    }

    @Test fun withoutThePictureCheckADescriptionWaits() {
        list(e("a"), e("b")); shown("a b")
        vm.dislike(on("a"), wants = listOf(blackMen)); assertEquals("b", ids())
        until("not waiting") { vm.dislikesWaiting == setOf("kind:black man") }
        assertFalse(vm.gate.on); assertEquals(ClipCheck.Fine, vm.checkOf(on("b")))
    }

    /** "Remove file" is meant: the next start of the app doesn't fetch it again by itself. The next new description does. */
    @Test fun aFileRemovedByHandStaysAway() {
        fun fresh() { LookModel.restartForTests(library = true) }
        fun now() = LookModel.state(app).value
        fun start(): MainViewModel { fresh(); return another().also { v -> until("not read") { v.dislikes.kinds.isNotEmpty() }; idle(200) } }
        try {
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            LookModel.fetcherForTests = { f -> CheckedFetch(OkHttpClient(), "https://127.0.0.1:9/", LookModel.BYTES, "", f) { Long.MAX_VALUE } }
            fresh(); list(e("a"), e("b")); shown("a b"); assertEquals(LookModel.State.Missing, now())
            vm.dislike(on("a"), wants = listOf(blackMen)); assertTrue("not asked for", now() != LookModel.State.Missing)
            start(); assertTrue("Never fetched, so it is asked for again", now() != LookModel.State.Missing)
            asked { LookModel.remove(app) }; assertEquals(LookModel.State.Missing, now()); assertEquals(0L, LookModel.bytes(app))
            val v = start(); assertEquals(LookModel.State.Missing, now())
            v.dislike(on("b"), wants = listOf(DislikeWords.of(DislikeWords.INTERRACIAL))); assertTrue("not asked for", now() != LookModel.State.Missing)
            start(); assertTrue(now() != LookModel.State.Missing)
        } finally { asked { LookModel.remove(app) }; LookModel.fetcherForTests = null; File(app.noBackupFilesDir, "look").deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    @Test fun pagesWithNothingLeftAreGonePastAFewTimes() {
        vm.hideTag("rain")
        (1..20).forEach { page(it, listOf(e("p$it", "", "Rain")), pages = 20) }; page(16, listOf(e("last")), pages = 20)
        vm.openFeed(feed, OnlineOrder.Trending); until("didn't stop") { vm.discover.page == EMPTY_PAGES && !vm.discover.loading }
        idle(100); Thread.sleep(100); idle(100); assertEquals(EMPTY_PAGES, vm.discover.page); assertEquals(EMPTY_PAGES, vm.discover.hidden)
        // The scroll that comes to rest at the end asks no further; asked for by hand it goes on for as long again.
        vm.loadMoreDiscover(byScroll = true); assertFalse(vm.discover.loading)
        vm.loadMoreDiscover(); until("didn't go on") { vm.discover.page == 2 * EMPTY_PAGES && !vm.discover.loading }
        vm.loadMoreDiscover(); shown("last"); assertEquals(16, vm.discover.page)
        assertEquals("the page it is on is the site's", 16, pageAt(0, vm.discover.pageStarts, 1))
        // Another list starts counting anew.
        vm.openFeed(feed, OnlineOrder.Trending); until("didn't start again") { vm.discover.page == EMPTY_PAGES && !vm.discover.loading }
    }

    @Test fun backToAClipGoesByWhatIsHiddenNow() {
        list(e("a", "ann", "Rain"), e("b", "bob"), e("c", "cid")); shown("a b c")
        vm.openOnlinePlayer(vm.discover.items, 0)
        vm.fromPlayer { vm.closePlayer(); page(1, listOf(e("z")), f = Feed.EromeUser("ann")); vm.openFeed(Feed.EromeUser("ann"), OnlineOrder.Trending) }; shown("z")
        vm.hideTag("Rain"); vm.backToClip()
        assertEquals("b c", ids()); assertEquals("er-b", vm.player!!.run { ids[index] })
        // And the other way round: what was hidden when the list was left, and isn't any more, is back.
        vm.fromPlayer { vm.closePlayer(); vm.openFeed(Feed.EromeUser("ann"), OnlineOrder.Trending) }; shown("z")
        vm.unhideTag("Rain"); vm.backToClip(); assertEquals("a b c", ids()); assertEquals("er-b", vm.player!!.run { ids[index] })
    }

    private fun gif(id: String, vararg labels: String) = JSONObject().put("id", id).put("urls", JSONObject().put("hd", "https://x.invalid/$id.mp4").put("thumbnail", "https://x.invalid/$id.jpg"))
        .put("duration", 5).put("width", 90).put("height", 160).put("userName", "ann").put("createDate", 1).put("sexuality", JSONArray(labels.toList())).put("tags", JSONArray(listOf("Rain")))
    private fun <T> asked(what: suspend () -> T): T { val r = GlobalScope.async(Dispatchers.IO) { what() }; until("no answer") { r.isCompleted }; return runBlocking { r.await() } }

    @Test fun aClipFoundOnRedditIsJudgedOnceItsLabelsAreKnown() {
        signIn(); gifs = mapOf("rg1" to gif("rg1", "gay"), "rg2" to gif("rg2", "straight"), "rg3" to gif("rg3", "straight"))
        fun bare(id: String) = clip(id).copy(hd = null, tags = listOf("somesub"))
        list(bare("rg1"), bare("rg2"), bare("rg3")); shown("rg1 rg2 rg3")
        vm.openOnlinePlayer(vm.discover.items, 0)
        // To be saved: never refused.
        assertEquals("https://x.invalid/rg1.mp4", asked { vm.resolveOnline(vm.discover.items[0], save = true) }?.hd); assertEquals("rg1 rg2 rg3", ids())
        // To be played: the content filter has something to say about it now.
        assertNull(asked { vm.resolveOnline(bare("rg1")) }); assertEquals("rg2 rg3", ids()); assertEquals("rg2", vm.player!!.run { ids[index] }); assertEquals("Content filter", vm.discover.leftOut.single().why.text)
        assertEquals("ann", asked { vm.resolveOnline(bare("rg2")) }?.user); assertEquals("rg2 rg3", ids())
        // A hidden tag as well.
        vm.hideTag("rain"); assertEquals("rg3", ids()); assertNull(asked { vm.resolveOnline(bare("rg3")) }); assertEquals("", ids()); assertNull(vm.player)
    }

    @Test fun aLaterPageBringsTheLabelsOfABareClip() {
        page(1, listOf(clip("rg1").copy(hd = null), e("b")), pages = 2); page(2, listOf(clip("rg1").copy(sexuality = listOf("gay")), e("c")), pages = 2)
        vm.openFeed(feed, OnlineOrder.Trending); shown("rg1 b"); vm.loadMoreDiscover(); shown("b c"); assertEquals(listOf("rg1"), vm.discover.leftOut.map { it.clip.id }); assertEquals(listOf(0, 1), vm.discover.pageStarts)
    }

    @Test fun hiddenTagsAndRedGifsAreKeptTheSame() {
        signIn(); blocked = listOf("Snow"); vm.searchIndex.store(listOf(Known("Tall Hats", 5)), emptyList())
        list(e("a", "", "Snow"), e("b")); shown("a b")
        vm.hideTag("tall-hats"); until("not the same") { vm.hiddenTags.toSet() == setOf("tall-hats", "Snow") && blocked == listOf("Snow", "Tall Hats") && vm.tagsJob?.isActive == false }
        assertEquals("b", ids())
        assertEquals("only the list is ever sent", setOf("/blocked_tags"), sent.map { it.getJSONArray("operations").let { o -> assertEquals(1, o.length()); o.getJSONObject(0).getString("path") } }.toSet())
        // Taken off on the site: gone here with the next look, which isn't before a few hours are over.
        blocked = listOf("Tall Hats"); vm.syncHiddenTags(); idle(50); assertTrue(vm.isHiddenTag("snow"))
        vm.prefs.hiddenTagsAt = 1; vm.syncHiddenTags(); until("still there") { !vm.isHiddenTag("snow") && vm.tagsJob?.isActive == false }; assertEquals("a b", ids())
        // Refused: it works here all the same, and goes there with the next sign-in.
        refuses = true; vm.hideTag("Rain"); until("not refused") { vm.tagsJob?.isActive == false }; assertTrue(vm.isHiddenTag("rain")); assertEquals(listOf("Tall Hats"), blocked)
        refuses = false; vm.afterSignIn(); until("not sent") { blocked == listOf("Tall Hats", "Rain") && vm.tagsJob?.isActive == false }
        // Another account never had what this one had: nothing is taken for "taken off there".
        signIn("u2"); blocked = listOf("Fog"); vm.afterSignIn(); until("not added") { vm.hiddenTags.size == 3 && blocked.size == 3 && vm.tagsJob?.isActive == false }
        // Signed out, and in SFW mode, nothing is asked.
        val n = asked.size; fun quiet() { until("busy") { vm.tagsJob?.isActive != true }; assertEquals(n, asked.size) }
        vm.sfw = true; vm.hideTag("Sun"); quiet(); vm.sfw = false; vm.prefs.token = null; vm.hideTag("Moon"); quiet(); assertEquals(5, vm.hiddenTags.size)
        assertFalse("nothing disliked is ever sent", sent.any { "ann" in it.toString() })
    }

    @Test fun theContentFilterGoesToTheAccountWhenItCan() {
        signIn(); vm.prefs.token = null; val all = ContentPrefs.ALL.toSet()
        vm.changeContentPrefs(all); idle(100); assertTrue(sent.isEmpty()); assertTrue(vm.prefs.contentPrefsUnsent)
        signIn(); vm.afterSignIn(); until("not sent") { sent.any { "preferences" in it.toString() } && !vm.prefs.contentPrefsUnsent }
        assertEquals(ContentPrefs.ALL, sent.first { "preferences" in it.toString() }.getJSONArray("operations").getJSONObject(0).getJSONArray("value").strings())
        val n = sent.size; vm.afterSignIn(); idle(200); Thread.sleep(200); idle(); assertEquals("once is enough", n, sent.count { "preferences" in it.toString() } + sent.count { "blocked_tags" in it.toString() })
    }

    @Test fun nichesAndSuggestionsLeaveOutHiddenNames() {
        signIn(); vm.openNicheBrowser(); fun names() = vm.nicheBrowse?.items?.joinToString(" ") { it.name }
        until("no niches") { names() == "Hats Rain" }
        vm.closeNicheBrowser(); vm.hideTag("hats"); assertEquals("Rain", names())
        // Shown again while the list was closed: read anew when it opens. So it is after another content filter.
        vm.unhideTag("hats"); vm.openNicheBrowser(); until("not read anew") { names() == "Hats Rain" }
        fun reads() = asked.count { it.endsWith("/niches/search") }
        val n = reads(); vm.closeNicheBrowser(); vm.openNicheBrowser(); idle(50); assertEquals("nothing changed: kept as it was", n, reads())
        vm.closeNicheBrowser(); vm.changeContentPrefs(ContentPrefs.ALL.toSet()); vm.openNicheBrowser(); until("kept under the old filter") { reads() > n && names() == "Hats Rain" }
        vm.searchIndex.store(listOf(Known("Hats", 5), Known("Hatstand", 3)), listOf(Known("Hats", 4, "hats", emptyList())))
        vm.discover = vm.discover.copy(feed = Feed.Search("x"))
        vm.suggest("hats"); val before = vm.suggestions.map { it.label }; assertTrue("$before", "Hats" in before)
        vm.hideTag("HATS"); vm.suggest("hats"); assertEquals(listOf("Hatstand"), vm.suggestions.map { it.label })
    }

    @Test fun aBackupBringsThemBack() {
        list(e("a", "ann"), e("b", "bob"), e("c")); shown("a b c")
        vm.dislike(on("a"), creator = true); vm.prefs.hiddenTags = listOf("Rain"); vm.takeHiddenTags()
        val data = Backup.fromJson(Backup.toJson(vm.library.backupData(false)))
        assertEquals(vm.dislikes, data.dislikes); assertEquals("Rain", data.values["hiddenTags"])
        vm.deleteDislike(vm.dislikes.list.single().key); vm.dislike(on("b"), creator = true); vm.prefs.hiddenTags = listOf("r-ain", "Fog")
        // What a restore does with them, on its own thread; the screen follows.
        asked { vm.library.prefs.restoreValues(data.values, settings = false, follows = true); vm.library.dislikes.change { Dislikes.merge(it, data.dislikes) } }
        until("not merged") { vm.dislikes.creators.size == 2 && ids() == "c" }; assertEquals(listOf("r-ain", "Fog"), vm.prefs.hiddenTags)
    }

    /** Described before, and the app has just been opened: working out what to judge by takes a moment, and the first list isn't there without it. */
    @Test fun theFirstListAfterTheStartIsLookedAtToo() {
        PictureCheck.forTests = eye; eye.held = kotlinx.coroutines.CompletableDeferred()
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
        repeat(5) {
            val v = another(); v.pageCache.put(v.pageCache.key(feed, OnlineOrder.Trending, 1, null, v.pageSalt(v.discover.copy(feed = feed))), OnlinePage(listOf(e("a"), e("b")), 1, 1))
            v.openFeed(feed, OnlineOrder.Trending)
            until("no list") { v.discover.items.isNotEmpty().also { there -> if (there) assertEquals(List(2) { ClipCheck.Waiting }, v.discover.items.map(v::checkOf)) } }
            v.gate.stop(); v.learnJob?.cancel(); v.viewJob?.cancel(); v.modelJob?.cancel()
        }
    }

    /** The clip view, opened on one that is fine while the next ones are still looked at: a swipe leads to each in turn and shows none of them before its time. */
    @Test fun aSwipeToAClipThatWaitsNeitherSkipsNorShowsIt() {
        PictureCheck.forTests = eye; eye.held = kotlinx.coroutines.CompletableDeferred(); eye.slow = setOf("er-b", "er-c", "er-d", "er-e"); eye.sees["er-b"] = sure; eye.blind = setOf("er-c")
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c"), e("d"), e("e")); shown("a b c d e"); until("not looked at") { vm.checkOf(on("a")) == ClipCheck.Fine }
        fun open() = vm.player!!.run { ids[index] }
        vm.openOnlinePlayer(vm.discover.items, 0); idle(100); assertEquals(1, vm.nextInPlayer(1))
        for (id in listOf("er-b", "er-c", "er-d")) { vm.movePlayer(1); idle(3_600_000); assertEquals(id, open()); assertEquals(ClipCheck.Waiting, vm.checkOpen(vm.discover.items.first { it.id == id })) }
        vm.movePlayer(-1); vm.movePlayer(-1); idle(100); assertEquals("er-b", open())
        eye.held!!.complete(Unit); eye.held = null; idle(1_000)
        // The one that is open is shut where it is; one that couldn't be looked at is passed over like a doubtful one.
        assertTrue(vm.checkOpen(on("b")) is ClipCheck.Hidden); assertEquals("er-b", open()); assertEquals(ClipCheck.NotChecked, vm.checkOpen(on("c"))); assertEquals(3, vm.nextInPlayer(1))
        // Neither is noted as shown. The one you ask for is, and no description learns from that.
        vm.noteShown(vm.discover.items); until("not noted") { vm.library.seen.size == 3 }
        vm.closePlayer(); vm.showAnyway(on("c")); assertEquals(ClipCheck.Fine, vm.checkOf(on("c"))); idle(500); assertEquals(ClipCheck.Fine, vm.checkOf(on("c")))
        assertTrue("it says that a description was wrong", vm.dislikes.list.single().run { wrong.isEmpty() && disliked.isEmpty() })
    }

    /** A tag followed from the clip view makes the list behind it anew: what comes after the open clip is still looked at first, and so is it after Back from somewhere else. */
    @Test fun aListMadeAnewUnderTheClipViewShowsNothingUnlookedAt() {
        PictureCheck.forTests = eye; eye.held = kotlinx.coroutines.CompletableDeferred(); eye.slow = setOf("er-b", "er-c")
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c")); shown("a b c"); until("not looked at") { vm.checkOf(on("a")) == ClipCheck.Fine }
        vm.openOnlinePlayer(vm.discover.items, 0); idle(100); val open = vm.player!!.online
        fun checks() = open.values.map(vm::checkOpen)
        page(1, listOf(e("x"))); vm.openFeed(feed); assertEquals(listOf(ClipCheck.Fine, ClipCheck.Waiting, ClipCheck.Waiting), checks())
        shown("x"); assertEquals(listOf(ClipCheck.Fine, ClipCheck.Waiting, ClipCheck.Waiting), checks()); assertEquals(1, vm.nextInPlayer(1))
        val other = Feed.EromeSearch("elsewhere"); page(1, listOf(e("y")), f = other)
        vm.fromPlayer { vm.player = null; vm.openFeed(other) }; shown("y"); vm.backToClip(); assertEquals(listOf(ClipCheck.Fine, ClipCheck.Waiting, ClipCheck.Waiting), checks())
        eye.held!!.complete(Unit); eye.held = null; idle(500); assertEquals(List(3) { ClipCheck.Fine }, checks())
    }

    /** Swiped back to under a list that was made anew: a doubtful clip is passed over as before, one that was never looked at is covered, and the open one goes on as it was. */
    @Test fun aListMadeAnewUnderTheClipViewForgetsNothingOfIt() {
        PictureCheck.forTests = eye; eye.sees["er-b"] = unsure; eye.held = kotlinx.coroutines.CompletableDeferred(); eye.slow = setOf("er-a")
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c")); shown("a b c"); until("not looked at") { vm.checkOf(on("c")) == ClipCheck.Fine }
        vm.openOnlinePlayer(vm.discover.items, 2); idle(100); assertEquals(0, vm.nextInPlayer(-1)); val clips = vm.player!!.online.values.toList()
        eye.slow = null // From here on nobody answers.
        page(1, listOf(e("x"))); vm.openFeed(feed); assertEquals("the clip that plays is covered", ClipCheck.Fine, vm.checkOpen(clips[2])); assertTrue("the doubtful one can be swiped to", vm.checkOpen(clips[1]) is ClipCheck.Doubtful); assertEquals(0, vm.nextInPlayer(-1))
        vm.movePlayer(-1); assertEquals("there to see, though nobody has looked", ClipCheck.Waiting, vm.checkOpen(clips[0])); vm.movePlayer(1); shown("x")
        // And after Back from somewhere else.
        val other = Feed.EromeSearch("elsewhere"); page(1, listOf(e("y")), f = other)
        vm.fromPlayer { vm.player = null; vm.openFeed(other) }; shown("y"); vm.backToClip(); assertEquals(1, vm.nextInPlayer(-1)); vm.movePlayer(-1); assertEquals(ClipCheck.Waiting, vm.checkOpen(clips[1]))
        eye.held!!.complete(Unit); eye.held = null
    }

    /** Shown although its tag is hidden, then disliked itself, and that taken back in the list of rules: "Show" is over, so it is looked at like any other. */
    @Test fun whatYouAskedForIsShutAgainOnceItIsDisliked() {
        PictureCheck.forTests = eye; eye.sees["er-a"] = unsure; vm.hideTag("rain")
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
        list(e("a", "", "Rain"), e("b")); shown("b"); vm.showAnyway(on("a")); shown("a b"); idle(100); assertEquals(ClipCheck.Fine, vm.checkOf(on("a")))
        vm.dislike(on("a"), onlyThis = true); shown("b"); vm.unhideTag("rain"); idle(100); eye.held = kotlinx.coroutines.CompletableDeferred()
        vm.deleteDislike(vm.dislikes.list.first { it.what is Disliked.One }.key); shown("a b"); assertEquals("there to see, though nobody has looked", ClipCheck.Waiting, vm.checkOf(on("a")))
        eye.held!!.complete(Unit); eye.held = null; until("not looked at") { vm.checkOf(on("a")) is ClipCheck.Doubtful }
    }

    /** The connection was away for longer than the tries last: what couldn't be looked at then is looked at when it is back, or when the app is opened again. */
    @Test fun notCheckedIsLookedAtWhenTheConnectionIsBack() {
        PictureCheck.forTests = eye; eye.blind = setOf("er-a", "er-b")
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
        try {
            RedGrabApp.inFront = true; list(e("a"), e("b")); shown("a b"); vm.offline = true; idle(600_000); assertEquals(listOf(ClipCheck.NotChecked, ClipCheck.NotChecked), vm.discover.items.map(vm::checkOf))
            eye.blind = setOf("er-b"); idle(600_000); assertEquals(ClipCheck.NotChecked, vm.checkOf(on("a")))
            vm.offline = false; until("not looked at") { vm.checkOf(on("a")) == ClipCheck.Fine }; idle(600_000); assertEquals(ClipCheck.NotChecked, vm.checkOf(on("b")))
            eye.blind = emptySet(); RedGrabApp.inFront = false; idle(); RedGrabApp.inFront = true; until("not looked at") { vm.checkOf(on("b")) == ClipCheck.Fine }
        } finally { RedGrabApp.inFront = false }
    }

    /** The clips where a list ends wait like those of the list, also after a list of your own; what they are waited for in is never your own list. */
    @Test fun theClipsWhereAListEndsWaitToo() {
        PictureCheck.forTests = eye; signIn(); eye.held = kotlinx.coroutines.CompletableDeferred(); eye.sees["rg8"] = sure; eye.sees["rg1"] = sure
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
        list(clip("rg1"), f = Feed.Collection("abc", "Mine")); shown("rg1"); assertTrue(vm.wantedHere().isEmpty())
        vm.endPicks = EndPicks(endKey(vm.discover), listOf(clip("rg8"), clip("rg9"))); vm.refilter()
        assertEquals(listOf(ClipCheck.Fine, ClipCheck.Waiting, ClipCheck.Waiting), (vm.discover.items + vm.endPicks!!.clips).map(vm::checkOf))
        vm.openOnlinePlayer(vm.endPicks!!.clips, 0); idle(100); assertEquals(ClipCheck.Waiting, vm.checkOpen(clip("rg9"))); vm.closePlayer(); idle(100)
        eye.held!!.complete(Unit); eye.held = null; until("not looked at") { vm.endPicks!!.clips.map { it.id } == listOf("rg9") && vm.checkOf(clip("rg9")) == ClipCheck.Fine }
        assertFalse("rg1" in eye.asked)
        // A list opened for just that kind says nothing of a check it doesn't need.
        list(e("a"), f = Feed.EromeSearch("black men")); assertTrue(vm.wantedHere().isEmpty()); list(e("a")); assertEquals(1, vm.wantedHere().size); vm.sfw = true; assertTrue(vm.wantedHere().isEmpty()); vm.sfw = false
    }

    /** The app with the real check around a stand-in for the model, whose file is there: [open] is what opening it does. */
    private fun withModel(open: () -> LookEngine<FloatArray>, test: () -> Unit) {
        val look = File(app.noBackupFilesDir, "look").apply { mkdirs() }
        try {
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            LookModel.restartForTests(library = true); java.io.RandomAccessFile(File(look, LookHalf.Picture.file), "rw").use { it.setLength(LookModel.BYTES) }
            PictureCheck.restartForTests { open() }; RedGrabApp.inFront = true; memory(4L shl 30)
            assertEquals(LookModel.State.Ready, LookModel.state(app).value)
            vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
            test()
        } finally { RedGrabApp.inFront = false; vm.gate.stop(); vm.learnJob?.cancel(); vm.modelJob?.cancel(); PictureCheck.restartForTests(); look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }
    private fun memory(free: Long) = shadowOf(app.getSystemService(android.app.ActivityManager::class.java)).setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { availMem = free; threshold = 1 })
    /** With a picture that is really there. */
    private fun drawn(id: String) = File(app.cacheDir, "$id.png").let { f ->
        f.outputStream().use { android.graphics.Bitmap.createBitmap(60, 50, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }; e(id).copy(thumb = "file://${f.path}") }

    /** The library turns out not to work on this phone while the tiles wait: they are shown after all, and it is said why nothing is hidden. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aModelThatFailsForGoodLeavesNoTileWaiting() {
        val opening = java.util.concurrent.CountDownLatch(1)
        withModel({ opening.await(); throw UnsatisfiedLinkError() }) {
            list(drawn("a"), drawn("b"), drawn("c"), drawn("d"), drawn("e")); shown("a b c d e"); idle(100); assertTrue(vm.discover.items.all { vm.checkOf(it) == ClipCheck.Waiting })
            opening.countDown(); until("still on") { !vm.gate.on }
            assertTrue(vm.discover.items.all { vm.checkOf(it) == ClipCheck.Fine }); assertEquals(LookModel.State.Unsupported, LookModel.state(app).value); assertEquals(setOf("kind:black man"), vm.dislikesWaiting)
            assertEquals(1, vm.wantedHere().size)
        }
    }

    /** Too little memory for the model passes: until then the tiles say that they weren't checked, and are looked at when there is room again. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun tooLittleMemoryIsNotChecked() = withModel({ object : LookEngine<FloatArray> { override fun run(q: FloatArray) = plain; override fun close() {} } }) {
        memory(100L shl 20); list(drawn("a"), drawn("b")); shown("a b"); until("not tried") { vm.discover.items.all { vm.checkOf(it) == ClipCheck.NotChecked } }
        assertTrue(vm.gate.on); assertEquals("nothing is wrong with the model", LookModel.State.Ready, LookModel.state(app).value)
        memory(4L shl 30); idle(20_000); assertTrue(vm.discover.items.all { vm.checkOf(it) == ClipCheck.NotChecked }); idle(11_000); until("not tried again") { vm.discover.items.all { vm.checkOf(it) == ClipCheck.Fine } }
        // What the problem report says of it: the state, counts and times.
        val said = BugReport.details(app).lines().single { it.startsWith("Picture check: ") }
        assertTrue(said, Regex("Picture check: ready; [\\d.,]+ clips? looked at, [\\d.,]+ videos?, [\\d.,]+ in vain, one look .+ \\(slowest .+\\), a clip .+ \\(slowest .+\\)").matches(said))
    }

    /** "Trans" said of a clip: RedGifs' own label goes too when that was left on, the list stays where it is, and "Undo" brings both back. */
    @Test fun aLabelGoesWithTheDescriptionAndComesBackWithUndo() {
        signIn(); val trans = DislikeWords.of("trans"); vm.changeContentPrefs(ContentPrefs.ALL.toSet()); until("not sent") { !vm.prefs.contentPrefsUnsent }
        list(e("a"), e("b", "", "Trans"), e("c"), e("d", "", "Gay")); shown("a b c d"); val at = vm.discover.openedAt; sent.clear()
        assertEquals(listOf("trans"), vm.stillShown(listOf("trans")))
        vm.dislike(on("a"), wants = listOf(trans), labels = listOf("trans"))
        assertEquals("c d", ids()); assertEquals(ContentPrefs.ALL.toSet() - "trans", vm.contentPrefs); assertEquals(vm.contentPrefs, vm.prefs.contentPrefs); assertEquals("the list was loaded anew", at, vm.discover.openedAt)
        until("RedGifs wasn't told") { sent.any { "preferences" in it.toString() } }; assertTrue(vm.stillShown(listOf("trans")).isEmpty())
        vm.undoDislike(); assertEquals("a b c d", ids()); assertEquals(ContentPrefs.ALL.toSet(), vm.prefs.contentPrefs); assertEquals(at, vm.discover.openedAt); assertTrue(vm.dislikes.isEmpty)
        // One that was off before isn't switched on by "Undo".
        vm.filterHere(setOf("straight", "gay")); list(e("a"), e("b")); shown("a b"); vm.dislike(on("a"), wants = listOf(trans), labels = listOf("trans")); vm.undoDislike(); assertEquals(setOf("straight", "gay"), vm.prefs.contentPrefs)
        // With nothing else on the filter would hide everything: then the label stays.
        vm.filterHere(setOf("trans")); list(e("a", "", "Trans"), e("b", "", "Trans")); shown("a b"); assertTrue(vm.stillShown(listOf("trans")).isEmpty())
        vm.dislike(on("a"), wants = listOf(trans), labels = listOf("trans")); assertEquals("b", ids()); assertEquals(setOf("trans"), vm.prefs.contentPrefs)
    }

    /** The very first description, under a list that is there: what is further down isn't shown before it was looked at. */
    @Test fun whatIsFurtherDownWaitsWhenTheFirstDescriptionComes() {
        PictureCheck.forTests = eye; eye.held = kotlinx.coroutines.CompletableDeferred(); eye.sees["er-c"] = sure; eye.blind = setOf("er-a")
        list(e("a"), e("b"), e("c")); shown("a b c")
        vm.dislike(on("a"), wants = listOf(blackMen)); until("not on") { vm.gate.on }
        assertEquals(listOf(ClipCheck.Waiting, ClipCheck.Waiting), listOf("b", "c").map { vm.checkOf(on(it)) })
        eye.held!!.complete(Unit); eye.held = null; until("not looked at") { ids() == "b" && vm.checkOf(on("b")) == ClipCheck.Fine }
        // A clip that comes back, because a tag isn't hidden any more, is looked at first like any other.
        vm.hideTag("rain"); list(e("d", "", "Rain"), e("e")); shown("e"); until("not looked at") { vm.checkOf(on("e")) == ClipCheck.Fine }
        eye.sees["er-d"] = sure; eye.held = kotlinx.coroutines.CompletableDeferred(); vm.unhideTag("rain")
        assertEquals("d e", ids()); assertEquals(ClipCheck.Waiting, vm.checkOf(on("d"))); assertEquals(ClipCheck.Fine, vm.checkOf(on("e")))
        eye.held!!.complete(Unit); eye.held = null; until("still there") { ids() == "e" }
        // One you have shown isn't plain again, and stays.
        vm.showAnyway(on("d")); assertEquals("d e", ids()); assertEquals(ClipCheck.Fine, vm.checkOf(on("d"))); idle(1_000); assertEquals("d e", ids())
    }

    /** In SFW mode nothing comes from any site: not the pictures of clips a description still has to learn from either. */
    @Test fun nothingIsLookedAtInSfwMode() {
        PictureCheck.forTests = eye; eye.words = true; vm.changeSfw(true)
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(Want(null, "men with tall hats")), 1, disliked = listOf(Example("er-x", 1, thumb = "https://x.invalid/er-x.jpg")))) }
        until("not ready") { vm.gate.on }; idle(1_000); Thread.sleep(100); idle(1_000)
        assertTrue("${eye.asked}", eye.asked.none { it.startsWith("er-") })
        vm.changeSfw(false); until("not learned") { vm.dislikes.list.single().disliked.single().v != null }
    }

    /** RedGifs' list comes while a clip is open that has one of its tags: the list behind goes by it, the clip you watch stays until you leave it. */
    @Test fun theOpenClipStaysWhenRedGifsBringsATag() {
        signIn(); blocked = listOf("Snow"); list(e("a"), e("b", "", "Snow"), e("c"), e("d", "", "Snow")); shown("a b c d")
        vm.openOnlinePlayer(vm.discover.items, 1); vm.syncHiddenTags(now = true)
        until("not hidden") { vm.isHiddenTag("snow") && vm.tagsJob?.isActive == false }; assertEquals("a c", ids())
        fun open() = vm.player!!.run { ids[index] }
        assertEquals("er-b", open()); assertEquals(listOf("er-a", "er-b", "er-c"), vm.player!!.ids)
        // Something else that goes doesn't take it along.
        vm.takeOut(emptyMap()); assertEquals("er-b", open())
        vm.movePlayer(1); assertEquals("er-c", open()); assertEquals("not back to it", 0, vm.nextInPlayer(-1)); vm.movePlayer(-1); assertEquals("er-a", open())
        // Hidden by yourself it does make way.
        vm.dislike(on("a"), onlyThis = true); assertEquals("er-c", open()); assertEquals(listOf("er-c"), vm.player!!.ids)
    }

    /** Undo takes back that one dislike, not what was said since, nor before. */
    @Test fun undoLeavesTheRestAlone() {
        // (Nothing to learn from the two disliked ones: all the others look like them here, and would go as well, sooner or later.)
        PictureCheck.forTests = eye; eye.sees["er-c"] = unsure; eye.blind = setOf("er-a", "er-b")
        list(e("a"), e("b"), e("c"), e("d", "", "Rain")); shown("a b c d")
        vm.dislike(on("a"), wants = listOf(blackMen)); until("not looked at") { vm.checkOf(on("c")) is ClipCheck.Doubtful }
        vm.dislike(on("b"), wants = listOf(blackMen)); until("not looked at") { vm.checkOf(on("c")) is ClipCheck.Doubtful }
        vm.callWrong(on("c"), emptySet(), ""); vm.undoDislike(); assertTrue(vm.dislikes.list.single().wrong.isEmpty()); until("not looked at") { vm.checkOf(on("c")) is ClipCheck.Doubtful }
        // (Said once more, and the dislike before it taken back in its place.)
        vm.callWrong(on("c"), emptySet(), ""); vm.dislike(on("a"), wants = listOf(blackMen)); vm.undoDislike()
        assertEquals("c d", ids()); vm.library.dislikes.change { all -> Dislikes(all.list.map { it.notOf("er-b") }) }; vm.takeDislikes(); vm.refilter()
        assertEquals("b c d", ids()); assertEquals(listOf("er-a") to listOf("er-c"), vm.dislikes.list.single().run { disliked.map { it.clip } to wrong.map { it.clip } })
        // One you had shown although its tag is hidden is there again.
        vm.hideTag("rain"); assertEquals("b c", ids()); vm.showAnyway(on("d")); assertEquals("b c d", ids())
        vm.dislike(on("d"), onlyThis = true); assertEquals("b c", ids()); vm.undoDislike(); assertEquals("b c d", ids())
        // A clip the description had been wrong about, then disliked for it all the same, and back.
        vm.dislike(on("c"), wants = listOf(blackMen)); assertEquals("b d", ids()); vm.undoDislike(); assertEquals(listOf("er-c"), vm.dislikes.list.single().wrong.map { it.clip }); assertEquals("b c d", ids())
    }

    /** A sign-in to another account while the first one's list is on its way: what was agreed with the one says nothing about the other. */
    @Test fun anotherAccountInTheMiddleOfARoundLosesNothing() {
        signIn("u1"); vm.hideTag("Fog"); until("not sent") { blocked == listOf("Fog") && vm.tagsJob?.isActive == false }
        synchronized(vm.searchIndex) {
            vm.unhideTag("Fog"); Thread.sleep(200)
            signIn("u2"); blocked = listOf("Fog", "Sun"); vm.afterSignIn()
        }
        until("not read") { vm.hiddenTags.toSet() == setOf("Fog", "Sun") && vm.tagsJob?.isActive == false }
        assertEquals(listOf("Fog", "Sun"), blocked)
        // SFW mode switched on meanwhile: the round after it waits.
        synchronized(vm.searchIndex) { vm.hideTag("Rain"); vm.hideTag("Snow"); vm.sfw = true }
        until("not stopped") { vm.tagsJob?.isActive == false }; val n = asked.size; idle(500); assertEquals(n, asked.size); assertTrue("Snow" !in blocked); vm.sfw = false
    }

    /** The picture check empties one page after the other: gone past a few times, then only by hand. */
    @Test fun pagesThePictureCheckEmptiesDontGoOnForEver() {
        PictureCheck.forTests = eye
        (1..20).forEach { n -> page(n, listOf(e("p$n"), e("q$n")), pages = 20); eye.sees["er-p$n"] = sure; eye.sees["er-q$n"] = sure }
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
        vm.openFeed(feed, OnlineOrder.Trending); until("didn't stop") { idle(100); vm.discover.page == EMPTY_PAGES && vm.discover.items.isEmpty() && !vm.discover.loading }
        idle(5_000); Thread.sleep(200); idle(5_000); assertEquals(EMPTY_PAGES, vm.discover.page); assertEquals(2 * EMPTY_PAGES, vm.discover.hidden)
        vm.loadMoreDiscover(); until("didn't go on") { idle(100); vm.discover.page == 2 * EMPTY_PAGES && vm.discover.items.isEmpty() && !vm.discover.loading }
    }

    /** "For you" is asked for anew once RedGifs knows the filter; not under a clip that is open. */
    @Test fun anotherContentFilterDoesntReloadUnderAnOpenClip() {
        signIn(); val f = Feed.ForYou; list(clip("rg1").copy(sexuality = listOf("straight")), clip("rg2").copy(sexuality = listOf("lesbian")), f = f); shown("rg1 rg2"); val at = vm.discover.openedAt
        vm.openOnlinePlayer(vm.discover.items, 0); idle(50); vm.changeContentPrefs(setOf("straight"))
        until("not sent") { !vm.prefs.contentPrefsUnsent }; idle(200)
        assertEquals("rg1", ids()); assertEquals(at, vm.discover.openedAt); assertEquals(listOf("rg1"), vm.player!!.ids)
        vm.closePlayer(); Thread.sleep(5); held = java.util.concurrent.CountDownLatch(1); vm.changeContentPrefs(setOf("straight", "lesbian")); assertEquals("rg1 rg2", ids())
        held!!.countDown(); until("not asked anew") { vm.discover.openedAt > at }
    }

    /** Through the file itself, there and back; one made before there were any dislikes, or by a version that keeps them another way, leaves yours as they are. */
    @Test fun aWholeBackupFileIsAddedToWhatIsThere() {
        list(e("a", "ann"), e("b", "bob"), e("c")); shown("a b c")
        fun rezip(z: ByteArray, how: (JSONObject) -> Unit): ByteArray = java.io.ByteArrayOutputStream().also { out -> java.util.zip.ZipOutputStream(out).use { o -> java.util.zip.ZipInputStream(z.inputStream()).use { i ->
            generateSequence { i.nextEntry }.forEach { n -> o.putNextEntry(java.util.zip.ZipEntry(n.name)); val b = i.readBytes(); o.write(if (n.name == Backup.JSON) JSONObject(String(b)).also(how).toString().toByteArray() else b) } } } }.toByteArray()
        fun restore(z: ByteArray, vararg parts: Backup.Part) = asked { vm.library.restoreBackup({ z.inputStream() }, parts.toSet()) {} }.also { vm.takeHiddenTags(); idle() }
        vm.prefs.folderUri = null // (No files here: only what goes with the list.)
        vm.dislike(on("a"), wants = listOf(blackMen), creator = true); vm.hideTag("Rain")
        val z = asked { java.io.ByteArrayOutputStream().also { vm.library.writeBackup(it, withFiles = false) {} }.toByteArray() }; val was = vm.dislikes
        vm.dislikes.list.forEach { vm.deleteDislike(it.key) }; vm.unhideTag("Rain"); vm.dislike(on("b"), creator = true); vm.hideTag("Fog"); val mine = vm.dislikes; val tags = vm.hiddenTags
        // Without the part they are in; of before 13.124; and of a later version.
        restore(z, Backup.Part.Settings, Backup.Part.Collections); assertEquals(mine, vm.dislikes); assertEquals(tags, vm.hiddenTags)
        restore(rezip(z) { it.remove("dislikes"); it.getJSONObject("values").remove("hiddenTags") }, Backup.Part.Follows); assertEquals(mine, vm.dislikes); assertEquals(tags, vm.hiddenTags)
        restore(rezip(z) { it.put("dislikes", JSONObject("""{"format":2,"kept":{"a":1}}""")) }, Backup.Part.Follows); assertEquals(mine, vm.dislikes)
        restore(rezip(z) { it.getJSONObject("dislikes").put("format", 2).getJSONArray("rules").put(JSONObject("""{"made":5,"scent":"x"}""")) }, Backup.Part.Follows)
        assertEquals(mine.list.toSet() + was.list, vm.dislikes.list.toSet()); assertEquals(listOf("Fog", "Rain"), vm.hiddenTags); assertEquals("c", ids()); until("not stored") { stored().list.size == 3 }
    }

    /** What only went by blurred on this phone gives way to what a backup knows of it; what doesn't goes through one as it is. */
    @Test fun aBackupKnowsMoreOfWhatOnlyWentByBlurred() {
        vm.prefs.folderUri = null; val seen = vm.library.seen; val a = e("a"); val b = e("b"); val c = e("c")
        fun written() = asked { java.io.ByteArrayOutputStream().also { vm.library.writeBackup(it, withFiles = false) {} }.toByteArray() }
        fun restore(z: ByteArray) { asked { vm.library.restoreBackup({ z.inputStream() }, setOf(Backup.Part.History)) {} } }
        fun rows() = seen.rows().associate { it.id to (it.times to it.opened) }
        repeat(3) { seen.opened(a); seen.opened(b) }; seen.passed(listOf(c)); val z = written(); val was = rows()
        seen.clear(); seen.passed(listOf(a)); seen.shown(listOf(b)); restore(z)
        assertEquals(mapOf("er-a" to was["er-a"], "er-b" to (1 to 0), "er-c" to (0 to 0)), rows()); assertTrue(seen.before("er-c", Long.MAX_VALUE))
    }

    /** A kind switched on in Settings asks for the file, also after a failure; off again while it is on its way, it isn't fetched for nothing. */
    @Test fun aSwitchFetchesThePictureCheckOnlyWhileItIsWanted() {
        fun now() = LookModel.state(app).value
        val men = DislikeWords.of(DislikeWords.MEN_ONLY); val women = DislikeWords.of(DislikeWords.BLACK_WOMAN)
        try {
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            LookModel.fetcherForTests = { f -> CheckedFetch(OkHttpClient(), "https://127.0.0.1:9/", LookModel.BYTES, "", f) { Long.MAX_VALUE } }
            LookModel.restartForTests(library = true); assertEquals(LookModel.State.Missing, now())
            vm.switchKind(men, true); assertTrue("not asked for", now() != LookModel.State.Missing)
            vm.switchKind(women, true); LookModel.of(LookHalf.Picture).now.value = LookModel.State.Fetching(1_000, 2_000); vm.switchKind(men, false); idle(300); assertTrue("one still wants it", now() is LookModel.State.Fetching)
            vm.switchKind(women, false); until("fetched for nothing") { now() == LookModel.State.Missing }; idle(300)
            LookModel.of(LookHalf.Picture).now.value = LookModel.State.Failed("No connection")
            vm.switchKind(women, true); assertTrue("not tried again: ${now()}", now() !is LookModel.State.Failed)
        } finally { asked { LookModel.remove(app) }; LookModel.fetcherForTests = null; File(app.noBackupFilesDir, "look").deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** The last description switched off by the other switch, or by "Show again" of a list opened for it, or deleted. */
    @Test fun whicheverWayTheLastOneGoesThePictureCheckIsntFetchedForNothing() {
        fun now() = LookModel.state(app).value
        val men = DislikeWords.of(DislikeWords.MEN_ONLY); val left = ArrayList<String>()
        try {
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            LookModel.fetcherForTests = { f -> CheckedFetch(OkHttpClient(), "https://127.0.0.1:9/", LookModel.BYTES, "", f) { Long.MAX_VALUE } }
            LookModel.restartForTests(library = true)
            for ((name, how) in listOf<Pair<String, () -> Unit>>("switchDislike" to { vm.switchDislike("kind:men only", false) }, "showAgain" to { vm.showAgain(Hiding("Men only", rule = "kind:men only")) }, "deleteDislike" to { vm.deleteDislike("kind:men only") })) {
                vm.switchKind(men, true); assertEquals(1, vm.dislikes.kinds.size); LookModel.of(LookHalf.Picture).now.value = LookModel.State.Fetching(1_000, 2_000)
                how(); assertTrue(vm.dislikes.kinds.isEmpty()); repeat(40) { idle(50); Thread.sleep(10) }; if (now() is LookModel.State.Fetching) left += name
            }
            assertEquals("still fetched for nothing after", emptyList<String>(), left)
        } finally { asked { LookModel.remove(app) }; LookModel.fetcherForTests = null; File(app.noBackupFilesDir, "look").deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** The words half is for own words alone: with the last of them gone it isn't fetched on, and the picture half stays. */
    @Test fun withoutOwnWordsTheWordsHalfIsntFetchedOn() {
        val look = File(app.noBackupFilesDir, "look")
        fun words() = LookModel.state(app, LookHalf.Words).value
        fun rest() = repeat(40) { idle(50); Thread.sleep(10) }
        try {
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            LookModel.fetcherForTests = { f -> CheckedFetch(OkHttpClient(), "https://127.0.0.1:9/", LookModel.BYTES, "", f) { Long.MAX_VALUE } }
            look.mkdirs(); java.io.RandomAccessFile(File(look, LookHalf.Picture.file), "rw").use { it.setLength(LookModel.BYTES) }; LookModel.restartForTests(library = true); RedGrabApp.inFront = true
            assertEquals(LookModel.State.Ready, LookModel.state(app).value)
            vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(Want(null, "tall hats")), 1)) }; repeat(200) { if (words() == LookModel.State.Missing) { idle(50); Thread.sleep(10) } }; assertTrue(words() != LookModel.State.Missing)
            LookModel.of(LookHalf.Words).now.value = LookModel.State.Fetching(1_000, LookHalf.Words.bytes); File(look, LookHalf.Words.file + ".part").writeBytes(ByteArray(1_000))
            // Another kind says nothing about it; without own words it is over.
            vm.switchKind(DislikeWords.of(DislikeWords.BLACK_MAN), true); rest(); assertTrue("${words()}", words() is LookModel.State.Fetching)
            vm.switchDislike("words:tall hats", false); rest(); assertEquals(LookModel.State.Missing, words()); assertEquals(LookModel.State.Ready, LookModel.state(app).value)
            assertEquals(listOf(LookHalf.Picture.file), look.list()!!.toList()); assertTrue(!LookModel.removed(app))
        } finally { RedGrabApp.inFront = false; asked { LookModel.remove(app) }; LookModel.fetcherForTests = null; look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** Off and on again, and the app left before the file was removed: at its next start it is fetched, for nobody removed it by hand. */
    @Test fun whatTheAppStoppedItselfItFetchesAgain() {
        fun now() = LookModel.state(app).value
        fun rest() = repeat(60) { idle(50); Thread.sleep(8) }
        val men = DislikeWords.of(DislikeWords.BLACK_MAN)
        try {
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            LookModel.fetcherForTests = { f -> CheckedFetch(OkHttpClient(), "https://127.0.0.1:9/", LookModel.BYTES, "", f) { Long.MAX_VALUE } }; LookModel.restartForTests(library = true)
            vm.switchKind(men, true); LookModel.of(LookHalf.Picture).now.value = LookModel.State.Fetching(1_000, 2_000); vm.switchKind(men, false); vm.switchKind(men, true)
            MainViewModel::class.java.superclass!!.superclass!!.declaredMethods.first { it.name.startsWith("clear") && it.parameterCount == 0 }.also { it.isAccessible = true }.invoke(vm); rest()
            assertEquals(LookModel.State.Missing, now()); vm = another(); repeat(200) { if (now() == LookModel.State.Missing) { idle(50); Thread.sleep(10) } }; assertTrue(now() != LookModel.State.Missing)
        } finally { asked { LookModel.remove(app) }; LookModel.fetcherForTests = null; File(app.noBackupFilesDir, "look").deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** Switched off in the moment the file that has just come is being checked, and on again: it isn't waited for without anybody fetching it. */
    @Test fun switchedOffWhileTheFileIsBeingChecked() {
        fun now() = LookModel.state(app).value
        fun rest(ok: () -> Boolean) { repeat(200) { if (ok()) return; idle(50); Thread.sleep(10) } }
        fun jobs() = androidx.work.WorkManager.getInstance(app).getWorkInfosForUniqueWork(LookHalf.Picture.job).get().map { it.state }
        val men = DislikeWords.of(DislikeWords.BLACK_MAN); val look = File(app.noBackupFilesDir, "look")
        try {
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            LookModel.fetcherForTests = { f -> CheckedFetch(OkHttpClient(), "https://127.0.0.1:9/", LookModel.BYTES, "", f) { Long.MAX_VALUE } }; LookModel.restartForTests(library = true)
            vm.switchKind(men, true); rest { now() == LookModel.State.Waiting }; assertEquals(LookModel.State.Waiting, now())
            LookModel.of(LookHalf.Picture).now.value = LookModel.State.Checking
            vm.switchKind(men, false); rest { jobs().all { it.isFinished } && now() == LookModel.State.Missing }; assertEquals(LookModel.State.Missing, now()); assertTrue("${jobs()}", jobs().all { it.isFinished })
            vm.switchKind(men, true); rest { jobs().any { !it.isFinished } }; assertEquals(LookModel.State.Waiting, now()); assertTrue("nobody fetches it: ${jobs()}", jobs().any { !it.isFinished })
        } finally { asked { LookModel.remove(app) }; LookModel.fetcherForTests = null; look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** The faster file waits for Wi-Fi, and the last description is switched off: it isn't fetched for nothing. */
    @Test fun withoutADescriptionTheFasterFileIsntFetched() {
        fun rest(ok: () -> Boolean) { repeat(200) { if (ok()) return; idle(50); Thread.sleep(10) } }
        val men = DislikeWords.of(DislikeWords.BLACK_MAN); val look = File(app.noBackupFilesDir, "look").apply { mkdirs() }; val old = File(look, LookHalf.Picture.old!!)
        val newer = LookModel.newer()
        try {
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            fun job() = androidx.work.WorkManager.getInstance(app).getWorkInfosForUniqueWork(LookHalf.Picture.job).get().map { it.state }
            java.io.RandomAccessFile(old, "rw").use { it.setLength(LookHalf.Picture.before!!.bytes) }; LookModel.restartForTests(library = true)
            vm.switchKind(men, true); rest { newer.value != null }; assertEquals(LookModel.State.Missing, newer.value); assertEquals(listOf(androidx.work.WorkInfo.State.ENQUEUED), job())
            vm.switchKind(men, false); rest { newer.value == null }; assertNull(newer.value); assertTrue(job().none { !it.isFinished }); assertTrue(old.exists())
            // On again: asked for anew.
            vm.switchKind(men, true); rest { newer.value != null }; assertEquals(LookModel.State.Missing, newer.value); assertTrue(androidx.work.WorkInfo.State.ENQUEUED in job())
            // The check was turned off after two crashes, and nothing is said of the new file: what still waits for Wi-Fi goes all the same.
            File(look, "picture-opening").writeText("11"); LookModel.restartForTests(library = true); assertTrue(LookModel.state(app).value is LookModel.State.Failed); assertNull(newer.value)
            vm.switchKind(men, false); rest { job().none { !it.isFinished } }; assertTrue("${job()}", job().none { !it.isFinished })
        } finally { asked { LookModel.remove(app) }; look.deleteRecursively(); LookModel.restartForTests(library = false) }
    }

    /** It went by blurred today; the backup knows it from more than a year ago: is it new again? */
    @Test fun aBackupTooOldToCountDoesntMakeAClipNewAgain() {
        vm.prefs.folderUri = null; val seen = vm.library.seen; val a = e("a")
        seen.shown(listOf(a)); val old = System.currentTimeMillis() - 400 * 86_400_000L
        vm.library.store.run { clearShown(); addShown(listOf(ShownRow("er-a", old, old, 1, 0, 0, "", "", ""))) }
        val z = asked { java.io.ByteArrayOutputStream().also { vm.library.writeBackup(it, withFiles = false) {} }.toByteArray() }
        seen.clear(); seen.passed(listOf(a)); assertTrue(seen.before("er-a", Long.MAX_VALUE))
        asked { vm.library.restoreBackup({ z.inputStream() }, setOf(Backup.Part.History)) {} }
        assertTrue("new again", seen.before("er-a", Long.MAX_VALUE))
    }

    // ---- was it wrong? ----

    private fun told(id: String) = vm.library.judged.now().told("er-$id")
    private fun men() = vm.dislikes["kind:black man"]!!

    /** Opened to have a look: that alone says nothing. "Wrong" shows the clip from now on, and is kept to be copied. */
    @Test fun whatTheCheckGotWrongIsSaidByYou() {
        PictureCheck.forTests = eye; eye.sees += mapOf("er-b" to unsure, "er-c" to sure); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c"), e("d")); until("not looked at") { ids() == "a b d" && vm.checkOf(on("b")) is ClipCheck.Doubtful && vm.checkOf(on("d")) == ClipCheck.Fine }
        assertNull("nothing against it", vm.calledFor(on("a"))); assertEquals(Saw.How.Blurred to "Black men", vm.calledFor(on("b"))!!.let { it.how to it.why.text }); assertEquals(Saw.How.Hidden, vm.calledFor(on("c"))!!.how)
        // One that was taken out of the list is back in it, and with "Undo" it goes again.
        vm.openHidden(on("c")); vm.callWrong(on("c"), emptySet(), ""); assertEquals("a b c d", ids()); idle(1_000); assertEquals(ClipCheck.Fine, vm.checkOf(on("c"))); assertEquals(Saw.How.Hidden, told("c")!!.how)
        assertEquals("1 wrong", vm.library.judged.now().toldLine()); assertEquals(listOf("er-c"), men().wrong.map { it.clip })
        vm.undoDislike(); until("still there") { ids() == "a b d" && vm.checkOf(on("b")) is ClipCheck.Doubtful }; assertNull(told("c")); assertTrue(men().wrong.isEmpty()); vm.closePlayer()
        vm.openOnlinePlayer(vm.discover.items, 1); vm.showAnyway(on("b")); idle(500)
        assertEquals(ClipCheck.Fine, vm.checkOpen(on("b"))); assertEquals("still to be said", "Black men", vm.calledFor(on("b"))!!.why.text); assertTrue(men().wrong.isEmpty() && vm.library.judged.now().told.isEmpty())
        vm.callWrong(on("b"), setOf(JudgeKind.Trans), " a tattoo "); assertEquals(listOf("er-b"), men().wrong.map { it.clip }); assertEquals("it stays open", "er-b", vm.player!!.run { ids[index] })
        assertEquals(Told("er-b", told("b")!!.at, Saw.How.Blurred, "m", false, setOf(JudgeKind.Trans), "a tattoo"), told("b"))
        assertEquals("RedGrab judged 2\ner-b w b m t \"a tattoo\"", vm.library.judged.now().text())
        // Said again, otherwise: in place of the first.
        vm.callWrong(on("b"), emptySet(), ""); assertEquals("RedGrab judged 2\ner-b w b m -", vm.library.judged.now().text())
        // Taken back: what was said before stands.
        vm.undoDislike(); assertEquals("a tattoo", told("b")!!.words); assertEquals(1, men().wrong.size)
        assertEquals("1 wrong", vm.library.judged.now().toldLine())
    }

    /** Hidden for what it was taken for, which the sheet has ticked: it was right, and the clip view goes on. */
    @Test fun hidingItForThatSaysTheCheckWasRight() {
        PictureCheck.forTests = eye; eye.sees += mapOf("er-b" to unsure, "er-c" to sure); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c"), e("d")); until("not looked at") { ids() == "a b d" && vm.checkOf(on("b")) is ClipCheck.Doubtful && vm.checkOf(on("d")) == ClipCheck.Fine }
        vm.showAnyway(on("b")); vm.openOnlinePlayer(vm.discover.items, 1)
        fun right(c: Clip) { vm.askDislike(c); val d = vm.disliking!!; assertEquals(listOf(blackMen), d.wants.toList()); vm.dislike(c, d.wants); vm.disliking = null }
        vm.askDislike(on("a")); assertTrue("nothing against it", vm.disliking!!.wants.isEmpty() && vm.wrongDraft(on("a")) == null)
        right(on("b")); assertEquals("a d", ids()); assertEquals("er-d", vm.player!!.run { ids[index] }); assertEquals(listOf("er-b"), men().disliked.map { it.clip })
        assertEquals("RedGrab judged 2\ner-b r b m m", vm.library.judged.now().text())
        vm.undoDislike(); assertTrue("er-b" in vm.discover.items.map { it.id }); assertEquals("er-b", vm.player!!.run { ids[index] }); assertEquals("shown, as it was", ClipCheck.Fine, vm.checkOf(on("b"))); assertNull(told("b")); assertTrue(men().disliked.isEmpty())
        // Opened from what was hidden it stays open, and out of the list; and what was said can be changed.
        // (What the description had hidden is looked at once more after that.)
        until("not hidden again") { ids() == "a b d" }
        vm.closePlayer(); vm.openHidden(on("c")); right(on("c")); idle(500); assertEquals("a b d", ids()); assertEquals(listOf("er-c"), vm.player!!.ids); assertEquals(true, told("c")!!.right)
        assertEquals("Black men", vm.calledFor(on("c"))!!.why.text)
        vm.callWrong(on("c"), emptySet(), ""); assertEquals("a b c d", ids()); assertTrue(men().disliked.isEmpty()); assertEquals(listOf("er-c"), men().wrong.map { it.clip }); assertEquals(false, told("c")!!.right)
        // (Called wrong, it isn't ticked any more: that was said.)
        vm.askDislike(on("c")); assertTrue(vm.disliking!!.wants.isEmpty()); assertTrue(vm.saidWrong(on("c"))); vm.disliking = null
        vm.dislike(on("c"), listOf(blackMen)); assertEquals("a b d", ids()); assertTrue(men().wrong.isEmpty()); assertFalse(vm.saidWrong(on("c")))
        // "Show" takes back what was said of that clip itself, also of what is kept for training.
        vm.closePlayer(); vm.showAnyway(on("c")); assertEquals("a b c d", ids()); assertTrue(men().disliked.isEmpty()); assertNull(told("c"))
    }

    /** Wrong, but something else that isn't wanted either: it goes for that. Of a kind that is off it is only noted. */
    @Test fun wrongCanBeAnotherKindThatIsHidden() {
        PictureCheck.forTests = eye
        // (None of them looks drawn.)
        fun like(z: (Cuts) -> Float) = scoring(DislikeWords.BLACK_MAN, DislikeWords.DRAWN, z)
        val maybe = like { (it.doubt + it.sure) / 2 }; eye.sees += mapOf("er-a" to like({ it.no - 2 }), "er-b" to maybe, "er-c" to maybe)
        vm.switchKind(blackMen, true); vm.switchKind(DislikeWords.of(DislikeWords.DRAWN), true); until("not ready") { vm.gate.on && vm.dislikesWaiting.isEmpty() }
        list(e("a"), e("b"), e("c")); until("not looked at") { "abc".all { vm.gate.judged("er-$it") && vm.checkOf(on("$it")) != ClipCheck.Waiting } }
        val seen = "bc".filter { vm.calledFor(on("$it"))?.why?.rule == "kind:black man" }; assertEquals("bc", seen)
        vm.callWrong(on("b"), setOf(JudgeKind.Drawn), ""); assertFalse("er-b" in vm.discover.items.map { it.id }); assertEquals("Drawn or animated", vm.discover.out["er-b"]!!.text)
        assertEquals(listOf("er-b"), vm.dislikes["kind:cartoon"]!!.disliked.map { it.clip }); assertEquals(listOf("er-b"), men().wrong.map { it.clip })
        vm.undoDislike(); assertTrue(vm.dislikes["kind:cartoon"]!!.disliked.isEmpty() && men().wrong.isEmpty()); until("not back") { "er-b" in vm.discover.items.map { it.id } }
        vm.callWrong(on("c"), setOf(JudgeKind.Pegging), ""); assertTrue("er-c" in vm.discover.items.map { it.id }); assertEquals("a kind that was off is on", false, vm.dislikes["kind:pegging"]!!.on); assertEquals(setOf(JudgeKind.Pegging), told("c")!!.kinds)
        // Once that one is on, it goes: in this run, and after a restart.
        vm.switchKind(DislikeWords.of(DislikeWords.PEGGING), true); assertFalse("er-c" in vm.discover.items.map { it.id }); assertEquals("Pegging", vm.discover.out["er-c"]!!.text); until("not stored") { stored().clips["er-c"]?.key == "kind:pegging" }
        vm.switchKind(DislikeWords.of(DislikeWords.PEGGING), false); until("not back") { "er-c" in vm.discover.items.map { it.id } }
        // So it does when another clip is disliked for that kind, which switches it on.
        vm.showAnyway(on("c")); vm.dislike(on("a"), listOf(DislikeWords.of(DislikeWords.PEGGING))); assertTrue(vm.dislikes["kind:pegging"]!!.on); assertFalse("er-c is still there", "er-c" in vm.discover.items.map { it.id })
    }

    /** A dislike says what the check has missed; or that it was right; or, of what it wasn't looking for, only what it is. */
    @Test fun aDislikeIsNotedToo() {
        // (Nothing to learn from that one: the others look like it here.)
        PictureCheck.forTests = eye; eye.sees += mapOf("er-c" to unsure); eye.blind = setOf("er-a"); list(e("a"), e("b"), e("c"), e("d")); shown("a b c d")
        vm.dislike(on("a"), wants = listOf(blackMen)); assertEquals("er-a d - - m", vm.library.judged.now().text().lines().last())
        until("not looked at") { vm.checkOf(on("c")) is ClipCheck.Doubtful && vm.gate.judged("er-b") && vm.gate.judged("er-d") }
        vm.dislike(on("b"), wants = listOf(blackMen, Want(null, "men with beards"))); assertEquals("er-b d s - m \"men with beards\"", vm.library.judged.now().text().lines()[1]); assertTrue(told("b")!!.missed)
        vm.undoDislike(); assertNull(told("b"))
        until("not looked at") { vm.checkOf(on("c")) is ClipCheck.Doubtful }; vm.dislike(on("c"), wants = listOf(blackMen)); assertEquals("er-c r b m m", vm.library.judged.now().text().lines()[1])
        // Its creator, a tag or the clip alone say nothing of a picture.
        vm.dislike(on("d"), onlyThis = true); assertNull(told("d"))
    }

    /** "Show" takes back what you had said of a clip, also of one that was blurred when you said it. */
    @Test fun showTakesBackTheDislikeOfABlurredClip() {
        PictureCheck.forTests = eye; eye.sees += mapOf("er-b" to unsure, "er-c" to unsure); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c")); shown("a b c"); until("not looked at") { "bc".all { vm.checkOf(on("$it")) is ClipCheck.Doubtful } }
        vm.dislike(on("b"), wants = listOf(blackMen)); assertEquals("a c", ids()); assertEquals(true, told("b")!!.right)
        vm.showAnyway(on("b")); assertTrue("er-b" in vm.discover.items.map { it.id }); assertTrue(men().disliked.isEmpty()); assertNull(told("b"))
        vm.dislike(on("c"), onlyThis = true); assertFalse("er-c" in vm.discover.items.map { it.id }); vm.showAnyway(on("c")); assertTrue(vm.dislikes.list.none { it.what is Disliked.One }); assertTrue("er-c" in vm.discover.items.map { it.id })
    }

    /** What you called wrong stays wrong when you dislike the clip for something else; and what stands open because you wanted it was never let through. */
    @Test fun aDislikeAfterWrongIsNoMiss() {
        PictureCheck.forTests = eye; eye.sees += mapOf("er-b" to unsure, "er-c" to unsure); vm.switchKind(blackMen, true); vm.switchKind(DislikeWords.of("trans"), true); until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c")); shown("a b c"); until("not looked at") { "bc".all { vm.calledFor(on("$it"))?.why?.rule == "kind:black man" } }
        vm.callWrong(on("b"), setOf(JudgeKind.Drawn), "a hat"); vm.dislike(on("b"), wants = listOf(DislikeWords.of("trans"))); assertEquals("er-b w b m td \"a hat\"", vm.library.judged.now().text().lines()[1])
        vm.undoDislike(); assertEquals("er-b w b m d \"a hat\"", vm.library.judged.now().text().lines()[1])
        // The next day nothing is known of it here but that it is to be shown. It is still not a clip the check had missed.
        vm.against = emptyMap(); vm.shownAnyway = emptySet(); vm.dislike(on("b"), wants = listOf(blackMen)); assertEquals("er-b r b m md \"a hat\"", vm.library.judged.now().text().lines()[1])
        // Shown for now, by a tag or because it couldn't be looked at: the same.
        vm.showAnyway(on("c")); vm.against = emptyMap(); vm.dislike(on("c"), wants = listOf(blackMen)); assertEquals("er-c d - - m", vm.library.judged.now().text().lines()[1]); assertFalse(told("c")!!.missed)
    }

    /** It is Trans, which "Judge clips" has no clips near the line of but is a dislike like the others; and a kind that is off keeps it for when it is on. */
    @Test fun wrongCanBeTransOrAKindThatIsOff() {
        PictureCheck.forTests = eye
        fun like(z: (Cuts) -> Float) = scoring(DislikeWords.BLACK_MAN, "trans", z)
        val maybe = like { (it.doubt + it.sure) / 2 }; eye.sees += mapOf("er-a" to like({ it.no - 2 }), "er-b" to maybe, "er-c" to maybe)
        vm.switchKind(blackMen, true); vm.switchKind(DislikeWords.of("trans"), true); vm.switchKind(DislikeWords.of(DislikeWords.DRAWN), true); vm.switchDislike("kind:cartoon", false); until("not ready") { vm.gate.on && vm.dislikesWaiting.isEmpty() }
        list(e("a"), e("b"), e("c")); shown("a b c"); until("not looked at") { "bc".all { vm.calledFor(on("$it"))?.why?.rule == "kind:black man" } }
        vm.callWrong(on("b"), setOf(JudgeKind.Trans), ""); assertFalse("er-b" in vm.discover.items.map { it.id }); assertEquals(listOf("er-b"), vm.dislikes["kind:trans"]!!.disliked.map { it.clip })
        vm.undoDislike(); until("not back") { "er-b" in vm.discover.items.map { it.id } && vm.calledFor(on("c")) != null }
        vm.callWrong(on("c"), setOf(JudgeKind.Drawn), ""); assertTrue("er-c" in vm.discover.items.map { it.id }); assertEquals(listOf("er-c"), vm.dislikes["kind:cartoon"]!!.disliked.map { it.clip }); assertFalse("er-c" in vm.dislikes.clips)
        vm.switchDislike("kind:cartoon", true); assertTrue("er-c" in vm.dislikes.clips); assertFalse("it is still there", "er-c" in vm.discover.items.map { it.id })
        // "Undo" of a word for a kind that never was on leaves no trace of it.
        vm.callWrong(on("b"), setOf(JudgeKind.Cuckold), ""); assertFalse(vm.dislikes["kind:cuckold"]!!.on)
        // (A backup that has it on has the last word.)
        assertTrue(Dislikes.merge(vm.dislikes, Dislikes(listOf(Dislike(Disliked.Kind(DislikeWords.of(DislikeWords.CUCKOLD)), 1))))["kind:cuckold"]!!.on); vm.undoDislike(); assertNull(vm.dislikes["kind:cuckold"])
    }

    /** Hidden for one kind says nothing of another it was disliked for; and "Wrong" about its picture leaves a hidden tag as it is. */
    @Test fun rightAndWrongTouchNothingElse() {
        PictureCheck.forTests = eye; eye.sees += mapOf("er-b" to unsure, "er-c" to sure); val hats = Want(null, "men with tall hats")
        vm.dislike(e("b"), wants = listOf(hats)); vm.switchDislike("words:men with tall hats", false); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c", "", "Rain")); until("not looked at") { ids() == "a b" && vm.checkOf(on("b")) is ClipCheck.Doubtful }
        vm.dislike(on("b"), listOf(blackMen)); assertEquals("a", ids()); assertEquals(listOf("er-b"), vm.dislikes["words:men with tall hats"]!!.disliked.map { it.clip }); assertEquals(listOf("er-b"), men().disliked.map { it.clip }); vm.undoDislike()
        until("not looked at again") { vm.calledFor(on("c")) != null }; val against = vm.calledFor(on("c"))!!; vm.hideTag("rain"); vm.against = mapOf("er-c" to against); assertEquals(Why.Kind.Tag, vm.discover.out["er-c"]!!.kind)
        vm.callWrong(on("c"), emptySet(), ""); assertFalse("the tag is hidden still", "er-c" in vm.discover.items.map { it.id }); assertEquals(listOf("er-c"), men().wrong.map { it.clip })
        vm.unhideTag("rain"); until("still hidden") { "er-c" in vm.discover.items.map { it.id } && vm.checkOf(on("c")) == ClipCheck.Fine }
    }

    /** Disliked for more than the kind it was taken for: "Wrong" is about that one, and what else was said of the clip holds, on the list and in the copied text. */
    @Test fun wrongIsAboutTheOneDescriptionOnly() {
        PictureCheck.forTests = eye; eye.sees += mapOf("er-b" to unsure, "er-c" to unsure); val hats = Want(null, "men with tall hats")
        vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }; list(e("a"), e("b"), e("c")); shown("a b c"); until("not looked at") { "bc".all { vm.calledFor(on("$it"))?.why?.rule == "kind:black man" } }
        vm.showAnyway(on("b")); vm.dislike(on("b"), wants = listOf(hats)); assertEquals("er-b d b m - \"men with tall hats\"", vm.library.judged.now().text().lines()[1]); assertFalse("er-b" in vm.discover.items.map { it.id })
        vm.wrongDraft(on("b"))!!.let { d -> assertEquals("men with tall hats", d.words); assertEquals(JudgeKind.entries - JudgeKind.BlackMan, d.offered); vm.callWrong(on("b"), d.kinds, d.words) }
        assertEquals(listOf("er-b"), vm.dislikes["words:men with tall hats"]!!.disliked.map { it.clip }); assertEquals(listOf("er-b"), men().wrong.map { it.clip }); assertFalse("it is disliked for the hats still", "er-b" in vm.discover.items.map { it.id })
        assertEquals("er-b w b m - \"men with tall hats\"", vm.library.judged.now().text().lines()[1]); vm.undoDislike()
        vm.dislike(on("b"), listOf(blackMen)); assertEquals("er-b r b m m \"men with tall hats\"", vm.library.judged.now().text().lines()[1]); assertEquals(listOf("er-b"), men().disliked.map { it.clip })
        // Right for one kind, and then disliked for another one: both are kept.
        vm.dislike(on("b"), wants = listOf(DislikeWords.of(DislikeWords.FEMDOM))); assertEquals("er-b r b m mf \"men with tall hats\"", vm.library.judged.now().text().lines()[1])
        // "Only this clip" is only taken back by "Show".
        vm.dislike(on("c"), onlyThis = true); vm.callWrong(on("c"), emptySet(), ""); assertFalse("er-c" in vm.discover.items.map { it.id }); assertFalse("er-c" in vm.shownAnyway)
        vm.showAnyway(on("c")); assertTrue("er-c" in vm.discover.items.map { it.id }); assertEquals(listOf("er-c"), men().wrong.map { it.clip })
    }

    /** What was opened in an older version stood there as wrong: it stays shown, and teaches nothing. */
    @Test fun whatWasOnlyOpenedBeforeTeachesNothing() {
        val old = JSONObject("""{"format":1,"model":"${Dislikes.MODEL}","rules":[{"concept":"black man","text":"black men","made":5,"on":true,"switched":5,"wrong":[{"clip":"er-b","at":7,"v":"${Vec.small(unsure)}","thumb":"https://x.invalid/er-b.jpg"}]}]}""")
        PictureCheck.forTests = eye; eye.sees += mapOf("er-b" to unsure, "er-c" to unsure); vm.library.dislikes.change { Dislikes.read(old) }; until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c")); shown("a b c"); until("not looked at") { vm.checkOf(on("c")) is ClipCheck.Doubtful && vm.gate.judged("er-b") }
        assertEquals(ClipCheck.Fine, vm.checkOf(on("b"))); idle(2_000); assertEquals("said of it", 0, men().clips); assertFalse("er-b" in eye.asked)
        // And so after the next start.
        assertEquals(0, Dislikes.read(vm.dislikes.json())["kind:black man"]!!.clips); assertEquals(setOf("er-b"), Dislikes.read(vm.dislikes.json()).shown)
    }

    /** A known kind is judged by the line it came with, whatever was said of it; own words learn from what was disliked for them, and only that. No picture is fetched for anything else. */
    @Test fun onlyOwnWordsLearn() {
        PictureCheck.forTests = eye; eye.words = true; val hats = Want(null, "men with tall hats"); val h = Disliked.Kind(hats).key
        vm.switchKind(blackMen, true); vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(hats), 1)) }; vm.takeDislikes(); until("not ready") { vm.gate.on && vm.learner.line(app, vm.dislikes[h]!!) != null }
        fun line(k: String) = vm.learner.line(app, vm.dislikes[k]!!)!!
        val known = line("kind:black man"); val own = line(h); assertFalse(vm.dislikes["kind:black man"]!!.learns); assertTrue(vm.dislikes[h]!!.learns)
        list(e("a"), e("b"), e("c"), e("d")); shown("a b c d"); eye.sees["er-a"] = unsure; eye.asked.clear()
        vm.dislike(on("a"), listOf(blackMen)); vm.library.dislikes.change { l -> l.with(l[h]!!.with(Example("er-b", 5, thumb = "https://x.invalid/b.jpg"), wrong = true)) }; vm.takeDislikes(); idle(2_000)
        assertSame(known, line("kind:black man")); assertSame("learned from a wrong one", own, line(h)); assertNull(men().disliked.single().v)
        vm.dislike(on("c"), listOf(hats)); until("nothing was learned") { vm.dislikes[h]!!.disliked.single().v != null }; assertTrue(line(h).let { it !== own && it.score(plain) > own.score(plain) })
        vm.unlearnDislike(h); until("not as before") { vm.dislikes[h]!!.disliked.isEmpty() && vm.learner.line(app, vm.dislikes[h]!!) != null }; assertEquals(own.score(plain), line(h).score(plain), 1e-4f)
    }

    // ---- "Judge clips" begins with what was hidden or blurred ----

    /** RedGifs' clips only, noted with what for, the newest first; what is said there is as if it were said in the list. */
    @Test fun whatWasHiddenIsAskedAboutInJudgeClips() {
        PictureCheck.forTests = eye; eye.sees += mapOf("b" to unsure, "c" to sure, "d" to sure, "er-e" to sure); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        fun r(id: String, vararg tags: String) = e(id, "", *tags).copy(id = id)
        list(r("a"), r("b"), r("c"), r("d", "Teen"), e("e")); until("not looked at") { ids() == "a b" && vm.checkOf(vm.discover.items[1]) is ClipCheck.Doubtful }
        // (Written now and then, not at every clip.)
        assertTrue(vm.library.judged.now().caught.isEmpty()); idle(11_000); assertEquals(setOf(Caught("b", Saw(Saw.How.Blurred, JudgeKind.BlackMan)), Caught("c", Saw(Saw.How.Hidden, JudgeKind.BlackMan))), vm.library.judged.now().caught.toSet())
        fun c(id: String) = vm.library.judged.now().caught.first { it.clip == id }
        // Wrong: back in the list, and from now on shown.
        vm.judgedCaught(c("c"), "https://x.invalid/c.jpg", setOf(JudgeKind.Toy)); until("not back") { ids() == "a b c" }; assertEquals(listOf("c"), men().wrong.map { it.clip }); assertNull("a toy is no dislike", vm.dislikes["kind:toys"]); idle(1_000); assertEquals(ClipCheck.Fine, vm.checkOf(vm.discover.items.first { it.id == "c" }))
        // Thought better of: right. It is looked at again, and goes.
        vm.judgedCaught(c("c"), null, setOf(JudgeKind.BlackMan, JudgeKind.Toy)); until("still there") { ids() == "a b" || vm.gate.check("c") is ClipCheck.Hidden }; assertTrue(men().wrong.isEmpty() && men().disliked.isEmpty())
        // Something else you hide: hidden for that.
        vm.switchKind(DislikeWords.of("trans"), true); vm.judgedCaught(c("b"), null, setOf(JudgeKind.Trans)); until("still there") { "b" !in vm.discover.items.map { it.id } }; assertEquals("Trans", vm.discover.out["b"]!!.text); assertEquals(listOf("b"), men().wrong.map { it.clip })
        vm.judgedCaught(c("b"), null, null); assertTrue(men().wrong.isEmpty() && vm.dislikes["kind:trans"]!!.disliked.isEmpty())
    }

    /** What you say in "Judge clips" is about the picture: a creator, a tag or a filter that hides the clip goes on doing so, and what you said of it elsewhere stays. */
    @Test fun judgingTakesNothingElseBack() {
        PictureCheck.forTests = eye; eye.sees += mapOf("a" to sure, "b" to sure, "c" to sure, "d" to unsure); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        fun r(id: String, user: String = "", vararg tags: String) = e(id, user, *tags).copy(id = id)
        fun hid(id: String) = Caught(id, Saw(Saw.How.Hidden, JudgeKind.BlackMan))
        list(r("a", "ann"), r("b", "", "Rain"), r("c"), r("d"), r("z")); until("not looked at") { ids() == "d z" && vm.checkOf(vm.discover.items[0]) is ClipCheck.Doubtful }
        // (A clip of another list: this one doesn't get it.)
        vm.dislike(r("x", "ann"), creator = true); vm.hideTag("rain"); for (id in listOf("a", "b", "nowhere")) vm.judgedCaught(hid(id), null, emptySet()); idle(1_000)
        assertEquals("d z", ids()); assertEquals(setOf("a", "b", "nowhere"), men().wrong.map { it.clip }.toSet()); assertTrue(vm.shownAnyway.isEmpty())
        vm.unhideTag("rain"); until("not back") { ids() == "b d z" }; idle(1_000); assertEquals("called wrong", ClipCheck.Fine, vm.checkOf(vm.discover.items[0]))
        // Right, or skipped: a clip you had opened stays open, and one you disliked stays disliked.
        vm.showAnyway(vm.discover.items.first { it.id == "d" }); assertEquals(ClipCheck.Fine, vm.gate.check("d")); vm.judgedCaught(Caught("d", Saw(Saw.How.Blurred, JudgeKind.BlackMan)), null, setOf(JudgeKind.BlackMan)); idle(1_000); assertEquals(ClipCheck.Fine, vm.gate.check("d")); assertTrue("d" in vm.shownAnyway)
        vm.dislike(vm.discover.out.let { vm.discover.leftOut.first { l -> l.clip.id == "c" }.clip }, listOf(blackMen)); assertEquals(listOf("c"), men().disliked.map { it.clip }); for (k in listOf(setOf(JudgeKind.BlackMan), null)) vm.judgedCaught(hid("c"), null, k); assertEquals(listOf("c"), men().disliked.map { it.clip })
    }

    /** Called wrong there, said to be something else in the list since, and right after all: that something else stays, and so does the clip's place. */
    @Test fun rightAfterAllTakesNoDislikeBack() {
        PictureCheck.forTests = eye; eye.sees += mapOf("b" to sure); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }; val cuckold = DislikeWords.of(DislikeWords.CUCKOLD)
        list(e("a").copy(id = "a"), e("b").copy(id = "b")); until("not looked at") { ids() == "a" }; val c = Caught("b", Saw(Saw.How.Hidden, JudgeKind.BlackMan))
        // Never switched on, and said to be it there: kept for when it is.
        vm.judgedCaught(c, null, setOf(JudgeKind.Cuckold)); until("not back") { ids() == "a b" }; assertEquals(listOf("b") to false, vm.dislikes["kind:cuckold"]!!.run { disliked.map { it.clip } to on }); assertTrue("it is shown as it was called wrong, not as opened", vm.shownAnyway.isEmpty())
        vm.dislike(vm.discover.items.last(), listOf(cuckold)); assertEquals("a", ids())
        vm.judgedCaught(c, null, setOf(JudgeKind.BlackMan, JudgeKind.Cuckold)); idle(500); assertEquals("a", ids()); assertEquals(listOf("b"), vm.dislikes["kind:cuckold"]!!.disliked.map { it.clip }); assertTrue(men().wrong.isEmpty())
        // Gone back to once more, and only that one ticked no longer: taken back, and the "right" stays.
        vm.judgedCaught(c, null, setOf(JudgeKind.BlackMan), before = setOf(JudgeKind.BlackMan, JudgeKind.Cuckold)); assertTrue(vm.dislikes["kind:cuckold"]!!.disliked.isEmpty()); assertTrue(men().wrong.isEmpty()); until("still there") { ids() == "a" }; assertEquals(Why.Kind.Picture, vm.discover.out["b"]!!.kind)
        // What was disliked for the kind it was taken for stays, whatever else is unticked. Nothing to take back: nothing changes.
        vm.library.dislikes.change { it.with(men().with(Example("b", 7), wrong = false)) }; vm.judgedCaught(c, null, setOf(JudgeKind.BlackMan), before = setOf(JudgeKind.BlackMan, JudgeKind.Cuckold)); assertEquals(listOf("b"), men().disliked.map { it.clip }); vm.library.dislikes.change { it.with(men().forget("b")) }; idle(500)
        // Not ticked there any more: taken back.
        vm.judgedCaught(c, null, emptySet()); assertTrue(vm.dislikes["kind:cuckold"]!!.disliked.isEmpty()); vm.judgedCaught(c, null, setOf(JudgeKind.BlackMan)); until("still there") { ids() == "a" }
    }

    /** What was called wrong is forgotten: it is covered and looked at, also when the kind is off, and when it was said in "Judge clips". */
    @Test fun whatIsForgottenIsLookedAt() {
        val both = DislikeWords.of(DislikeWords.INTERRACIAL); PictureCheck.forTests = eye; eye.sees += mapOf("er-b" to sure, "er-c" to sure); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c")); until("not looked at") { ids() == "a" }
        vm.judgedCaught(Caught("er-b", Saw(Saw.How.Hidden, JudgeKind.BlackMan)), null, emptySet()); until("not back") { ids() == "a b" }; idle(500); assertEquals(ClipCheck.Fine, vm.checkOf(on("b"))); assertTrue(vm.shownAnyway.isEmpty())
        vm.unlearnDislike("kind:black man"); until("it stays open") { ids() == "a" }
        // Off, with another that is on.
        vm.judgedCaught(Caught("er-c", Saw(Saw.How.Hidden, JudgeKind.BlackMan)), null, emptySet()); until("not back") { ids() == "a c" }; vm.switchKind(both, true); vm.switchKind(blackMen, false); until("not ready") { vm.gate.on && vm.dislikesWaiting.isEmpty() }; idle(500)
        assertEquals(ClipCheck.Fine, vm.gate.check("er-c")); eye.asked.clear(); vm.unlearnDislike("kind:black man"); until("not looked at") { "er-c" in eye.asked }
    }

    /** Called wrong, then hidden for its creator, and the creator shown again: what was said of its picture holds. */
    @Test fun calledWrongHoldsAfterItsCreatorWasHidden() {
        // (Surely both.)
        fun way(k: String) = heads.trained(k)!!.w.let { w -> val long = sqrt(w.sumOf { it.toDouble() * it }); DoubleArray(512) { w[it] / long } }
        val a = way(DislikeWords.BLACK_MAN); val b = way(DislikeWords.INTERRACIAL); val long = sqrt(a.indices.sumOf { (a[it] + b[it]) * (a[it] + b[it]) })
        PictureCheck.forTests = eye; eye.sees["er-b"] = FloatArray(512) { ((a[it] + b[it]) / long).toFloat() }; vm.switchKind(blackMen, true); vm.switchKind(DislikeWords.of(DislikeWords.INTERRACIAL), true); until("not ready") { vm.gate.on && vm.dislikesWaiting.isEmpty() }
        list(e("a"), e("b", "ann")); until("not looked at") { ids() == "a" }; vm.callWrong(on("b"), emptySet(), ""); assertEquals("a b", ids())
        vm.dislike(on("b"), creator = true); assertEquals("a", ids()); vm.switchDislike(vm.dislikes.creators.values.single().key, false); assertEquals("a b", ids()); assertEquals("the other kind has it", ClipCheck.Fine, vm.checkOf(on("b"))); idle(500); assertEquals("a b", ids())
        // Hidden for what it shows after all, that is no longer so.
        vm.dislike(on("b"), listOf(blackMen)); assertEquals("a", ids()); vm.undoDislike(); assertEquals("a b", ids()); assertEquals(ClipCheck.Fine, vm.checkOf(on("b")))
    }

    /** Taken out by its picture, opened from there, something said of it, and "Undo": it is out again, not back in the list as a blurred tile. */
    @Test fun undoLeavesWhatWasTakenOutWhereItWas() {
        PictureCheck.forTests = eye; eye.sees["er-b"] = sure; vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c")); until("not looked at") { ids() == "a c" }; val b = on("b")
        vm.callWrong(b, emptySet(), ""); assertEquals("a b c", ids()); vm.undoDislike(); assertEquals("a c", ids()); assertEquals(Why.Kind.Picture, vm.discover.out["er-b"]!!.kind)
        vm.dislike(b, onlyThis = true); assertEquals(Why.Kind.Clip, vm.discover.out["er-b"]!!.kind); vm.undoDislike(); assertEquals("a c", ids()); assertEquals(Why.Kind.Picture, vm.discover.out["er-b"]!!.kind); assertTrue(vm.dislikes.clips.isEmpty())
    }

    /** "Show" on a clip hidden for itself takes that back, and nothing that was said of it in "Judge clips". */
    @Test fun showLeavesWhatWasJudged() {
        list(e("a"), e("b")); shown("a b"); val t = Told("er-b", 5, Saw.How.Hidden, "m", true, setOf(JudgeKind.BlackMan)); vm.library.judged.change { it.with(t) }
        vm.dislike(on("b"), onlyThis = true); assertEquals("a", ids()); vm.showAnyway(on("b")); assertEquals("a b", ids()); assertEquals(t, told("b"))
        // Disliked for a kind and then for itself: with the dislike goes what was noted with it.
        PictureCheck.forTests = eye; vm.dislike(on("a"), listOf(blackMen)); assertNotNull(told("a")); vm.dislike(on("a"), onlyThis = true); assertEquals("b", ids()); vm.showAnyway(on("a")); assertTrue(men().disliked.isEmpty()); assertNull(told("a"))
    }

    /** "Wrong" teaches own words nothing: undone, what they have taken out of the list stays out. */
    @Test fun undoneWrongBringsNothingElseBack() {
        PictureCheck.forTests = eye; eye.words = true; val f = FloatArray(512).also { it[3] = 1f }; eye.sees += mapOf("er-b" to f, "er-c" to f, "er-z" to f, "er-a" to FloatArray(512).also { it[3] = -1f }); vm.dislike(e("z"), wants = listOf(Want(null, "men with tall hats"))); until("not ready") { vm.gate.on && vm.dislikesWaiting.isEmpty() }
        list(e("a"), e("b"), e("c")); until("not looked at") { ids() == "a" }; assertEquals(setOf("er-b", "er-c"), vm.discover.out.filterValues { it.kind == Why.Kind.Picture }.keys)
        vm.callWrong(on("b"), emptySet(), ""); assertEquals("a b", ids()); vm.undoDislike(); assertEquals("a", ids()); assertEquals(setOf("er-b", "er-c"), vm.discover.out.keys)
    }

    /** How the check does is counted without what you called wrong: that isn't its doing. */
    @Test fun judgedByTheLinesAlone() {
        PictureCheck.forTests = eye; eye.sees["er-b"] = sure; vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }; list(e("a"), e("b")); until("not looked at") { ids() == "a" }; vm.callWrong(on("b"), emptySet(), ""); assertEquals(listOf("er-b"), men().wrong.map { it.clip })
        val lines = runBlocking { JudgeClips(vm).lines() }; assertEquals(JudgeKind.CHECKED.map { it.key }, lines.map { it.rule.key }); assertEquals(Saw(Saw.How.Hidden, JudgeKind.BlackMan), Saw.of(KindLine.judge(lines.take(1), on("b"), sure, null)!!))
    }

    /** Called wrong there when the kind has no switch of its own any more: kept, so that it isn't hidden for that once the kind is on. */
    @Test fun calledWrongIsKeptWithoutTheKind() {
        PictureCheck.forTests = eye; eye.sees["b"] = sure; vm.judgedCaught(Caught("b", Saw(Saw.How.Hidden, JudgeKind.BlackMan)), null, emptySet()); assertFalse(men().on); assertEquals(listOf("b"), men().wrong.map { it.clip })
        vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }; list(e("a").copy(id = "a"), e("b").copy(id = "b")); until("not there") { ids() == "a b" }; idle(1_000); assertEquals("a b", ids()); assertEquals(ClipCheck.Fine, vm.gate.check("b"))
    }

    /** A dislike switches its kind on, and with it goes another clip said to be of it, which was shown: "Undo" shows that one again. */
    @Test fun undoShowsAgainWhatWentWithIt() {
        val drawn = DislikeWords.of(DislikeWords.DRAWN); PictureCheck.forTests = eye; eye.sees["er-b"] = unsure; list(e("a"), e("b"), e("c"), e("d")); shown("a b c d")
        vm.dislike(on("b"), listOf(drawn)); vm.switchKind(drawn, false); vm.switchKind(blackMen, true); until("not blurred") { ids() == "a b c d" && vm.checkOf(on("b")) is ClipCheck.Doubtful }
        vm.showAnyway(on("b")); assertEquals(ClipCheck.Fine, vm.checkOf(on("b"))); assertEquals("said to be of it still", listOf("er-b"), vm.dislikes["kind:cartoon"]!!.disliked.map { it.clip })
        vm.dislike(on("c"), listOf(drawn)); assertEquals("a d", ids()); vm.undoDislike(); assertEquals("a b c d", ids()); idle(1_000); assertEquals(ClipCheck.Fine, vm.checkOf(on("b"))); assertEquals("a b c d", ids())
        // Not when it was said to be of another kind too, and that one went on before "Undo".
        val peg = DislikeWords.of(DislikeWords.PEGGING); vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(peg), 1, on = false).with(Example("er-b", 2), wrong = false)) }; vm.takeDislikes(); assertEquals("a b c d", ids())
        vm.dislike(on("c"), listOf(drawn)); assertEquals("a d", ids()); vm.switchKind(peg, true); vm.undoDislike(); assertEquals("a c d", ids()); assertEquals("Pegging", vm.discover.out["er-b"]!!.text); assertFalse("er-b" in vm.shownAnyway)
    }

    /** "Wrong" said twice, and the second taken back: the first holds, whatever other kind is on. */
    @Test fun theFirstWrongHoldsWhenTheSecondIsUndone() {
        fun way(k: String) = heads.trained(k)!!.w.let { w -> val long = sqrt(w.sumOf { it.toDouble() * it }); DoubleArray(512) { w[it] / long } }
        val x = way(DislikeWords.BLACK_MAN); val y = way(DislikeWords.INTERRACIAL); val long = sqrt(x.indices.sumOf { (x[it] + y[it]) * (x[it] + y[it]) })
        PictureCheck.forTests = eye; eye.sees["er-b"] = FloatArray(512) { ((x[it] + y[it]) / long).toFloat() }; vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b", "ann")); until("not looked at") { ids() == "a" }; vm.callWrong(on("b"), emptySet(), ""); assertEquals("a b", ids())
        vm.dislike(on("b"), creator = true); vm.switchDislike(vm.dislikes.creators.values.single().key, false); assertEquals("a b", ids())
        vm.switchKind(DislikeWords.of(DislikeWords.INTERRACIAL), true); vm.switchKind(blackMen, false); until("not ready") { vm.gate.on && vm.dislikesWaiting.isEmpty() }; idle(1_000); assertEquals("a b", ids())
        vm.callWrong(on("b"), setOf(JudgeKind.Femdom), ""); vm.undoDislike(); idle(1_000); assertEquals("a b", ids()); assertEquals(ClipCheck.Fine, vm.checkOf(on("b"))); assertEquals(listOf("er-b"), men().wrong.map { it.clip })
    }

    /** Hidden for its creator, and "Undo": another clip by them that was out of the list by its picture stays out. */
    @Test fun undoOfACreatorBringsNoOtherClipIn() {
        PictureCheck.forTests = eye; eye.sees["er-b"] = sure; vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b", "ann"), e("c", "ann", "Rain")); until("not looked at") { ids() == "a c" }
        vm.dislike(on("c"), creator = true); assertEquals("a", ids()); assertEquals(Why.Kind.Creator, vm.discover.out["er-b"]!!.kind); vm.undoDislike(); assertEquals("a c", ids()); assertEquals(Why.Kind.Picture, vm.discover.out["er-b"]!!.kind)
        // A kind that was switched off meanwhile holds nothing back.
        vm.dislike(on("c"), creator = true); vm.switchKind(blackMen, false); vm.undoDislike(); assertEquals("a b c", ids())
    }

    /** Kept a moment later, and at once when the app is left; not while "Judge clips" is open, which has its clips from it. */
    @Test fun whatWasHiddenIsKeptWhenTheAppIsLeft() {
        PictureCheck.forTests = eye; eye.sees += mapOf("b" to sure, "c" to sure); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        fun r(id: String) = e(id).copy(id = id)
        fun caught() = vm.library.judged.now().caught.map { it.clip }
        list(r("a"), r("b")); until("not looked at") { ids() == "a" }; assertEquals(emptyList<String>(), caught()); vm.keepCaught(); assertEquals(listOf("b"), caught())
        vm.openJudging(); list(r("a"), r("c")); until("not looked at") { ids() == "a" }; idle(12_000); assertEquals(listOf("b"), caught()); vm.closeJudging(); assertEquals(listOf("c", "b"), caught())
    }

    /** A kind that is off: "Hide" in the thumbs-down's sheet would switch it on, so it isn't ticked. */
    @Test fun whatIsSwitchedOffIsNotTicked() {
        PictureCheck.forTests = eye; eye.sees["er-b"] = unsure; vm.switchKind(blackMen, true); vm.switchKind(DislikeWords.of(DislikeWords.INTERRACIAL), true); until("not ready") { vm.gate.on }
        list(e("a"), e("b")); until("not looked at") { vm.discover.items.size == 2 && vm.checkOf(on("b")) is ClipCheck.Doubtful }
        vm.askDislike(on("b")); assertEquals(setOf(blackMen), vm.disliking!!.kinds); vm.disliking = null
        vm.showAnyway(on("b")); vm.switchKind(blackMen, false); idle(500); assertNotNull("it can still be called wrong", vm.calledFor(on("b"))); vm.askDislike(on("b")); assertTrue(vm.disliking!!.kinds.isEmpty()); vm.disliking = null
    }

    /** "Wrong" on a clip you had hidden yourself, and "Undo": it is gone again, not there as a blurred tile. */
    @Test fun undoHidesAgainWhatYouHadHidden() {
        PictureCheck.forTests = eye; eye.sees["er-b"] = unsure; vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b")); until("not looked at") { vm.discover.items.size == 2 && vm.checkOf(on("b")) is ClipCheck.Doubtful }
        vm.dislike(on("b"), listOf(blackMen)); assertEquals("a", ids()); vm.callWrong(on("b"), emptySet(), ""); assertEquals("a b", ids()); vm.undoDislike(); idle(500); assertEquals("a", ids()); assertEquals(listOf("er-b"), men().disliked.map { it.clip }); assertTrue(men().wrong.isEmpty())
    }

    /** What is forgotten of a kind the check knows by itself changes nothing of what it hides: only the clips it was said of come back, and are looked at first. */
    @Test fun forgettingBringsBackOnlyWhatWasSaid() {
        PictureCheck.forTests = eye; eye.sees += mapOf("er-b" to sure, "er-c" to sure); vm.switchKind(blackMen, true); until("not ready") { vm.gate.on }
        list(e("a"), e("b"), e("c"), e("d")); until("not looked at") { ids() == "a d" }; vm.dislike(on("d"), listOf(blackMen)); assertEquals("a", ids()); vm.callWrong(on("c"), emptySet(), ""); until("not back") { ids() == "a c" }; idle(500)
        // (As after a restart: shown because you said so, no longer because you had it opened.)
        vm.shownAnyway = emptySet(); vm.unlearnDislike("kind:black man"); assertEquals("b is hidden as before", "a c d", ids()); until("still there") { ids() == "a d" }
    }

    /** Hidden before and shown for now: disliking it again hides it again, also when nothing new is said. */
    @Test fun whatWasShownForNowCanBeHiddenAgain() {
        list(e("a", "ann"), e("b", "ann", "Rain"), e("c", "", "Rain")); shown("a b c")
        vm.dislike(on("a"), creator = true); vm.hideTag("rain"); assertEquals("", ids())
        vm.showAnyway(on("a")); vm.showAnyway(on("c")); assertEquals("a c", ids())
        vm.dislike(on("a"), creator = true); assertEquals("c", ids()); vm.dislike(on("c"), tags = listOf("Rain")); assertEquals("", ids()); assertEquals(listOf("rain"), vm.hiddenTags)
        vm.undoDislike(); assertEquals("c", ids()); assertEquals("the tag was hidden before", listOf("rain"), vm.hiddenTags)
    }

    /** What the picture check takes out of a profile's list isn't new there at the next look, which doesn't go by pictures. */
    @Test fun aFollowedProfileCountsNothingTwice() {
        PictureCheck.forTests = eye; eye.sees["er-b"] = sure; val ann = Feed.EromeUser("ann")
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(blackMen), 1)) }; until("not ready") { vm.gate.on }
        list(e("a", "ann"), e("b", "ann"), e("c", "ann"), f = ann); until("still there") { idle(100); ids() == "a c" }
        vm.toggleCreator(Creators.of(ann)!!)
        assertEquals(0, Creators.fresh(vm.shownOnline(vm.discover.loaded, OnlineSource.EroMe, Exempt.of(ann)), vm.prefs.creatorSeen("EroMe")["ann"]).count)
    }

    @Test fun fiveHundredClipsAreFilteredInNoTime() {
        val tags = (1..300).map { "Some Tag $it" }; val r = java.util.Random(1)
        val many = (1..500).map { i -> e("n$i", "u${i % 90}", *Array(12) { tags[r.nextInt(tags.size)] }) }
        vm.discover = vm.discover.copy(feed = feed).withPage(many, emptyMap()).copy(hasMore = false)
        fun ms(what: () -> Unit) = (1..25).map { val t = System.nanoTime(); what(); (System.nanoTime() - t) / 1e6 }.drop(5).average()
        val filters = ms { many.count { vm.whyNot(it, OnlineSource.EroMe) == null } }
        vm.prefs.hiddenTags = (1..30).map { "some-tag-$it" }; vm.takeHiddenTags(); vm.library.dislikes.change { d -> (1..20).fold(d) { l, i -> l.with(Dislike(Disliked.By(Creators.Creator(OnlineSource.EroMe, "u$i")), 1)) } }; vm.takeDislikes()
        val hiding = ms { many.count { vm.whyNot(it, OnlineSource.EroMe) == null } }; val all = ms { vm.refilter() }
        println("GATE TIME in the view model, 500 clips: the filters alone %.2f ms, with 30 tags and 20 creators hidden %.2f ms, the whole list done again %.2f ms".format(filters, hiding, all))
        assertTrue(vm.discover.hidden > 100); assertNotNull(vm.discover.leftOut.firstOrNull()); assertTrue("$hiding", hiding < 100)
    }
}
