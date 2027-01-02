package app.redgrab

import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import app.redgrab.ui.AppThemes
import app.redgrab.ui.Hides
import app.redgrab.ui.HidingSheet
import app.redgrab.ui.JudgeScreen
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
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.sqrt

/** "Judge clips" on the real screens, on the computer: pressed through what a screen reader finds there, with a stand-in for RedGifs and for the picture check. With LOOKS set it is drawn too, to app/build/looks. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = LookPhone.UPRIGHT)
class JudgeScreenTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private lateinit var vm: MainViewModel
    private var phone: LookPhone? = null
    private val picture get() = LookModel.of(LookHalf.Picture).now

    /** What RedGifs was asked, and what it has: every third clip is what the filter, the hidden tags or the sizes would keep out of a list. */
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    /** Not null: RedGifs' answer waits for it. Not 200: that is the answer. */
    @Volatile private var slow: java.util.concurrent.CountDownLatch? = null
    @Volatile private var code = 200
    private fun gif(id: String, i: Int) = JSONObject().put("id", id).put("urls", JSONObject().put("hd", "https://x.invalid/$id.mp4").put("sd", "https://x.invalid/$id-s.mp4").put("thumbnail", "https://x.invalid/$id.jpg"))
        .put("tags", JSONArray(if (i % 3 == 1) listOf("Rain") else listOf("Hills"))).put("sexuality", JSONArray(listOf(if (i % 3 == 2) "gay" else "straight"))).put("width", if (i % 2 == 0) 640 else 320).put("height", if (i % 4 == 0) 320 else 640).put("duration", 5).put("userName", "somebody")
    private fun signIn() {
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { c ->
            val u = c.request().url; asked += "${u.encodedPath}?${u.query.orEmpty()}"; slow?.await()
            val one = u.encodedPath.removePrefix("/v2/gifs/").takeIf { it != u.encodedPath && it != "search" }
            val body = if (one != null) JSONObject().put("gif", gif(one, 0)).toString() else if (code == 429) """{"error":{"subject":"x"}}""" else if (u.encodedPath != "/v2/gifs/search") "{}" else JSONObject().put("page", 1).put("pages", 99).put("gifs", JSONArray((0 until 40).map { i -> gif("${u.queryParameter("order")}${u.queryParameter("page")}x$i", i) })).toString()
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        vm.prefs.token = "h." + java.util.Base64.getUrlEncoder().encodeToString("""{"sub":"u1"}""".toByteArray()) + ".s"
        vm.prefs.userAgent = "TestBrowser/1.0"; vm.prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400; vm.signedIn = true
    }

    private val heads by lazy { LookHeads.read(app.assets.open(LookHeads.NUMBERS).readBytes(), app.assets.open(LookHeads.ABOUT).reader().readText()) }
    /** What the check sees in every clip: surely a black man. */
    private val eye = object : Looker {
        val sure by lazy { val l = heads.trained(DislikeWords.BLACK_MAN)!!; val long = sqrt(l.w.sumOf { it.toDouble() * it }); FloatArray(512) { (l.w[it] / long).toFloat() } }
        val looked = java.util.concurrent.CopyOnWriteArrayList<String>()
        override suspend fun picture(c: Clip): FloatArray { looked += c.id; return sure }
        override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
        override suspend fun sentence(s: String): FloatArray? = null
    }

    @Before fun open() {
        LookModel.state(app); LookModel.state(app, LookHalf.Words); picture.value = LookModel.State.Missing
        PictureCheck.forTests = eye
        vm = Vms.of(app); vm.offline = false
    }
    @After fun close() {
        vm.stopJudging(); vm.hidingShown = null; phone?.pass(100); phone?.close()
        vm.gate.stop(); vm.learnJob?.cancel(); vm.viewJob?.cancel(); vm.modelJob?.cancel(); vm.tagsJob?.cancel()
        PictureCheck.forTests = null; picture.value = LookModel.State.Missing
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { throw java.io.IOException("shut") }.build()
    }

    private var signIns = 0
    private val page: @Composable () -> Unit = { vm.hidingShown?.let { HidingSheet(vm, it) }; vm.judging?.let { JudgeScreen(vm, it) { signIns++ } } }
    private fun show(qualifiers: String = LookPhone.UPRIGHT, font: Float = 1f) { phone?.close(); phone = LookPhone(qualifiers, font).also { it.show(vm, page) } }

    /** Everything on screen, in every window: a sheet, a menu and a question have one each. */
    private fun all(): List<SemanticsNode> {
        val g = Class.forName("android.view.WindowManagerGlobal").let { c -> c.getMethod("getInstance").invoke(null).let { i -> c.getDeclaredField("mViews").apply { isAccessible = true }.get(i) } } as List<*>
        fun roots(v: View): List<RootForTest> = if (v is RootForTest) listOf(v) else (v as? ViewGroup)?.let { p -> (0 until p.childCount).flatMap { roots(p.getChildAt(it)) } }.orEmpty()
        return g.reversed().flatMap { roots(it as View) }.flatMap { r -> r.measureAndLayoutForTest(); r.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun words() = all().flatMap { it.words() }
    private fun saying(text: String) = all().filter { text in it.words() }.let { l -> l.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null } ?: l.firstOrNull() }
    private fun ticked(text: String) = saying(text)!!.config.getOrNull(SemanticsProperties.Selected) == true
    private fun press(text: String) { (saying(text)?.takeIf { it.config.getOrNull(SemanticsProperties.Disabled) == null }?.config?.getOrNull(SemanticsActions.OnClick)?.action ?: error("\"$text\" can't be pressed: ${words()}")).invoke(); phone!!.pass(500) }
    private fun until(what: String, ok: () -> Boolean) { repeat(300) { phone!!.pass(25); if (ok()) return; Thread.sleep(10) }; error("$what: ${words()}") }
    /** What the settings before it have set off is over. */
    private fun settle() = repeat(60) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(50, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(10) }
    private fun judged() = vm.library.judged.now()

    @Test fun fromTheListOfDislikesThroughAFewClipsAndBack() {
        signIn(); vm.prefs.hiddenTags = listOf("rain"); vm.takeHiddenTags(); vm.changeMinSide(480); vm.changeOnlineVertical(true); settle(); asked.clear()
        val rules = vm.dislikes; val online = vm.discover.copy(loading = false)
        vm.hidingShown = Hides.Dislikes; show()
        until("the row isn't there") { saying("Judge clips") != null }; assertNotNull(saying("Not started"))
        press("Start"); assertNull("the list lies over it", vm.hidingShown)
        until("no clip came") { saying("The clip") != null }
        for (t in listOf("0 of 600", "Shows everything, also what is hidden.", "Black man", "Black woman", "Interracial", "Men only", "Trans", "Pegging", "Women in charge", "Cuckold", "Drawn", "Toy", "None of these", "Skip", "Close")) assertNotNull(t, saying(t))
        assertEquals(Unit, saying("Back")!!.config.getOrNull(SemanticsProperties.Disabled)); assertNull("nothing to copy yet", saying("More"))
        // All that is new on RedGifs, in no way narrowed.
        assertEquals(listOf("/v2/gifs/search?type=g&count=40&page=1&order=latest"), asked.toList())
        // What the check makes of it shows nowhere: before it has looked and after, the page says the same.
        val first = vm.judging!!.clip!!.id; val before = words(); until("not looked at") { eye.looked.size > 5 }; assertEquals(before, words())

        press("Black man"); press("Trans"); assertTrue(ticked("Black man") && ticked("Trans") && !ticked("Men only")); assertNull(saying("None of these"))
        press("Next"); assertNotNull(saying("1 of 600")); assertFalse(ticked("Black man")); assertNotNull(saying("None of these"))
        press("Skip"); assertNotNull(saying("1 of 600")); press("None of these"); assertNotNull(saying("2 of 600"))
        repeat(3) { press("Back") }; assertTrue(ticked("Black man") && ticked("Trans")); assertEquals(first, vm.judging!!.clip!!.id)
        press("Next"); press("Skipped"); press("None of these"); repeat(30) { press("None of these") }
        until("not all looked at") { judged().list.none { it.kinds != null && it.saw == null } }
        assertTrue(judged().list.filter { it.kinds != null }.all { it.saw == Saw(Saw.How.Hidden, JudgeKind.BlackMan) })
        // Whether a tag or the filter would have hidden it is noted; its size and shape are nobody's business.
        val n = { id: String -> id.substringAfter('x').toInt() }
        assertTrue(judged().list.all { it.words == (n(it.clip) % 3 != 0) }); assertTrue(judged().list.map { n(it.clip) }.let { l -> l.any { it % 2 == 1 } && l.any { it % 4 == 0 } && l.any { it % 3 == 1 } && l.any { it % 3 == 2 } })
        assertTrue(asked.toString(), asked.size in 2..5 && asked.distinct() == asked && asked.all { it.startsWith("/v2/gifs/search?type=g&count=40&page=") })

        press("More"); assertNull("too few for that", saying("Results")); press("Copy for training")
        assertEquals(judged().text(), app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()); assertTrue(judged().text().startsWith("RedGrab judged 2\n$first c mt\n"))
        // And back to the list it was opened from, which says how far it is.
        press("Close"); assertNull(vm.judging); until("the row isn't there") { saying("32 of 600") != null }; press("Go on"); until("no clip came") { saying("The clip") != null }; assertNotNull(saying("32 of 600"))
        // Nothing else has changed by it: no dislike, no list, nothing that counts as seen; and it is kept where no backup looks.
        assertEquals(rules, vm.dislikes); assertEquals(online.items, vm.discover.items); assertEquals(0, vm.library.seen.size); assertTrue(vm.shownAnyway.isEmpty())
        until("not stored") { File(app.noBackupFilesDir, "judged.json").exists() }; assertTrue(app.filesDir.walk().none { "judged" in it.name })
    }

    /** First what the lists had hidden or blurred, with what for: that is ticked, and a tap more says it was wrong. Then the others, as ever. */
    @Test fun itBeginsWithWhatWasHidden() {
        signIn(); settle(); asked.clear(); vm.library.judged.change { it.with(listOf(Caught("hida", Saw(Saw.How.Hidden, JudgeKind.Interracial)), Caught("hidb", Saw(Saw.How.Blurred, JudgeKind.BlackMan)))) }
        vm.switchKind(DislikeWords.of(DislikeWords.INTERRACIAL), true); vm.hidingShown = Hides.Dislikes; show(); until("the row isn't there") { saying("2 hidden or blurred") != null }; press("Start"); until("no clip came") { saying("The clip") != null }
        for (t in listOf("0 of 2", "What your lists hid or blurred.", "Hidden as: Interracial", "Next", "Skip")) assertNotNull(t, saying(t)); assertTrue(ticked("Interracial")); assertNull(saying("None of these")); assertNull(saying("More"))
        // Skipped and gone back to, it is one of them still.
        // (Not in the first moment: a tap meant for the one before says nothing of it.)
        phone!!.pass(1_000); press("Skip"); assertNotNull("${words()}", saying("0 of 1")); phone!!.pass(1_000); press("Back"); for (t in listOf("0 of 2", "Hidden as: Interracial", "Skipped")) assertNotNull("$t: ${words()}", saying(t))
        assertEquals(listOf("/v2/gifs/hida", "/v2/gifs/hidb"), asked.map { it.substringBefore('?') }.filter { "hid" in it })
        press("Interracial"); assertFalse(ticked("Interracial")); press("Toy"); press("Next"); assertEquals(listOf("hida"), vm.dislikes["kind:interracial"]!!.wrong.map { it.clip }); assertTrue("hida" in vm.dislikes.shown)
        for (t in listOf("1 of 2", "Blurred as: Black man")) assertNotNull(t, saying(t)); press("Next"); until("no clip came") { saying("The clip") != null && saying("0 of 600") != null }
        assertNotNull(saying("Shows everything, also what is hidden.")); assertNull(saying("Blurred as: Black man")); assertFalse(JudgeKind.entries.any { ticked(it.label) })
        // Only these were answered: they can be copied, and there is nothing to delete.
        press("More"); assertNull(saying("Delete answers")); press("Copy for training"); assertEquals("RedGrab judged 2\nhidb r b m m\nhida w h i y", app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        repeat(2) { press("Back") }; assertNotNull(saying("Hidden as: Interracial")); assertTrue(ticked("Toy") && !ticked("Interracial")); assertNotNull(saying("2 of 2"))
        press("Close"); until("the row isn't there") { saying("Go on") != null }; assertNotNull(saying("0 of 600")); assertNotNull(saying("1 wrong, 1 right"))
    }

    @Test fun sfwModeClosesItAndWithoutThePictureCheckThereIsNoWayToIt() {
        signIn(); vm.openJudging(); show(); until("no clip came") { saying("The clip") != null }
        vm.changeSfw(true); phone!!.pass(300); assertNull(vm.judging); assertNull(vm.hidingShown); assertNull(saying("The clip"))
        vm.openJudging(); assertNull(vm.judging)
        vm.hidingShown = Hides.Dislikes; phone!!.pass(500); assertNotNull(saying("Picture check")); assertNull(saying("Judge clips"))
        vm.changeSfw(false); PictureCheck.forTests = null; vm.hidingShown = null; phone!!.pass(500); vm.hidingShown = Hides.Dislikes; phone!!.pass(500); assertNotNull(saying("Picture check")); assertNull(saying("Judge clips"))
        picture.value = LookModel.State.Ready; until("the row isn't there") { saying("Judge clips") != null }
        // Not signed in to RedGifs: it is said, and nobody is asked.
        vm.prefs.token = null; asked.clear(); vm.judge.stop(); press("Start"); until("it says nothing") { saying("Needs the RedGifs sign-in") != null }; assertTrue(asked.isEmpty()); press("Sign in"); assertEquals(1, signIns)
        // Signed in: it goes on by itself.
        signIn(); vm.needsSignIn = false; until("no clip came") { saying("The clip") != null }
    }

    private fun action(text: String) = saying(text)!!.config.getOrNull(SemanticsActions.OnClick)!!.action!!

    @Test fun aSecondTapDoesNotAnswerForAClipThatHasOnlyJustCome() {
        signIn(); vm.openJudging(); show(); until("no clip came") { saying("The clip") != null }
        press("Men only"); action("Next").invoke(); phone!!.pass(50); action("None of these").invoke(); action("Skip").invoke(); phone!!.pass(500)
        assertEquals(listOf<Set<JudgeKind>?>(setOf(JudgeKind.MenOnly)), judged().list.map { it.kinds })
        press("None of these"); assertEquals(2, judged().done)
        // Back as often and as fast as you like.
        action("Back").invoke(); phone!!.pass(25); action("Back").invoke(); phone!!.pass(500); assertTrue(ticked("Men only"))
    }

    @Test fun oneThatWasSkippedSaysSo() {
        signIn(); vm.openJudging(); show(); until("no clip came") { saying("The clip") != null }
        phone!!.pass(500); press("Skip"); press("None of these"); assertNull(saying("Skipped"))
        press("Back"); assertNull("that one has an answer", saying("Skipped")); press("Back"); assertNotNull(saying("Skipped")); assertNull(saying("Skip"))
        press("Skipped"); assertEquals(listOf(null, emptySet<JudgeKind>()), judged().list.map { it.kinds })
    }

    @Test fun aPageThatComesAfterSfwModeIsOnIsNotKept() {
        signIn(); settle(); vm.pageCache.clear(); asked.clear(); val gate = java.util.concurrent.CountDownLatch(1); slow = gate
        val pages = File(app.cacheDir, "pages"); vm.openJudging(); show(); until("nothing was asked") { asked.isNotEmpty() }
        vm.changeSfw(true); gate.countDown(); slow = null; settle()
        assertEquals(emptyList<String>(), pages.list().orEmpty().toList()); assertNull(vm.judging)
    }

    @Test fun whatWentWrongAndTheButtonFitAtTheLargestFont() {
        // (The longest thing it may have to say.)
        code = 429; signIn(); vm.needsSignIn = true; vm.openJudging()
        for (way in listOf(LookPhone.UPRIGHT, LookPhone.SIDEWAYS)) {
            show(way, 2f); until("it says nothing") { saying("Try again") != null }; assertNotNull(saying("RedGifs wants a quick human check before continuing."))
            val b = saying("Try again")!!; val d = phone!!.root.resources.displayMetrics.density
            if (System.getenv("LOOKS") != null) phone!!.draw("judge-error-${if (way == LookPhone.UPRIGHT) "upright" else "sideways"}-font2")
            assertTrue("$way: ${b.boundsInRoot}, ${b.size}", b.boundsInRoot.height >= 40 * d - 1 && b.boundsInRoot.height >= b.size.height - 1)
        }
        assertNull("the sign-in is not what is wrong", saying("Sign in")); assertEquals("a chip that does nothing isn't there", null, saying("Men only")); code = 200; press("Try again"); until("no clip came") { saying("The clip") != null }
    }

    /** 600 answers with known figures: 20 of 50 of the kinds hidden, 9 of 300 of none. */
    private fun all600() = Judgements(List(600) { i -> val k = JudgeKind.CHECKED[i % JudgeKind.CHECKED.size]
        Judged("j$i", if (i < 350) null else k, if (i < 50) setOf(k) else emptySet(), saw = when { i < 20 || i in 50 until 59 -> Saw(Saw.How.Hidden, JudgeKind.BlackMan); i in 59 until 74 -> Saw(Saw.How.Blurred, JudgeKind.MenOnly); else -> Saw(Saw.How.Shown) }) })

    @Test fun whenAllAreJudgedItSaysHowTheCheckDid() {
        signIn(); vm.library.judged.change { all600() }; asked.clear()
        vm.hidingShown = Hides.Dislikes; show(); until("the row isn't there") { saying("600 of 600 · 40% hidden, 3% wrongly") != null }; press("Open")
        for (t in listOf("600 of 600", "Of 350 picked by chance", "Any but Trans ·\u00A050", "40%", "Trans ·\u00A00", "too few", "None, or a toy ·\u00A0300", "3%", "8%", "Copy for training")) assertNotNull(t, saying(t))
        assertNull(saying("Skip")); assertTrue("nothing more is fetched", asked.isEmpty())
        // Read out line by line, each with its name.
        assertEquals(listOf("Any but Trans ·\u00A050", "40%", "40%"), saying("Any but Trans ·\u00A050")!!.words())
        press("Back"); assertNotNull("the last one, by its name", saying("Skip")); assertTrue(vm.judging!!.asks); phone!!.pass(500); press("None of these"); assertNotNull(saying("Copy for training"))
        press("Delete answers"); assertNotNull(saying("Delete 600 answers?")); press("Cancel"); assertEquals(600, judged().done)
        press("Delete answers"); press("Delete"); until("not begun anew") { saying("0 of 600") != null && saying("The clip") != null }; assertTrue(judged().list.isEmpty())
    }

    // ---- drawn, to judge the look ---------------------------------------------------------------------------------------

    /** Hills under a sky. */
    private fun hills(i: Int, w: Int, h: Int): String {
        val f = File(app.cacheDir, "judge$i.png"); val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val hue = 140f + i * 67 % 360
        fun hsv(x: Float, s: Float, v: Float) = android.graphics.Color.HSVToColor(floatArrayOf((x + 720) % 360, s, v))
        p.shader = LinearGradient(0f, 0f, 0f, h * .7f, hsv(hue, .5f, .9f), hsv(hue + 40, .3f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p); p.shader = null
        repeat(3) { l -> p.color = hsv(hue + 180, .5f, .55f - l * .13f); c.drawOval(w * (-.5f + l * .35f), h * (.5f + l * .14f), w * (1.2f + l * .3f), h * 1.4f, p) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return "file://${f.path}"
    }

    @Test fun drawn() {
        assumeTrue("LOOKS isn't set", System.getenv("LOOKS") != null)
        signIn()
        val d = DiscoverState(feed = Feed.Search(""), order = OnlineOrder.New)
        fun page(w: Int, h: Int) = vm.pageCache.put(vm.pageCache.key(d.feed, d.order, 1, null, vm.pageSalt(d)), OnlinePage((0 until 40).map { i -> Clip(id = "look${w}x$i", hd = "https://x.invalid/$i.mp4", sd = null, thumb = hills(i, w / 2, h / 2), duration = 5.0, width = w, height = h,
            hasAudio = false, user = "somebody", created = 1, sources = emptySet(), tags = listOf("Hills")) }, 1, 99))
        fun anew(w: Int, h: Int) { vm.stopJudging(); vm.library.judged.change { Judgements(List(37) { Judged("k$it", null, emptySet(), saw = Saw(Saw.How.Shown)) }) }; page(w, h); vm.openJudging(); until("no clip came") { vm.judging?.clip != null } }
        // More than once: a picture is asked for when it is first drawn, and fades in from the first time it is there.
        fun draw(name: String) = repeat(3) { phone!!.draw(name); Thread.sleep(300) }
        val light = AppThemes.all.first { !it.isDark }.id
        for (font in listOf(1f, 2f)) {
            val at = if (font > 1) "-font2" else ""
            show(font = font); anew(720, 1280); vm.judging!!.toggle(JudgeKind.BlackMan)
            for (t in listOf("redgrab", light, "spines", "contact", "house", "atlas")) { vm.changeTheme(t); draw("judge-$t$at") }
            vm.changeTheme("redgrab")
            // What was hidden, with what for: put there by hand, the next one in line.
            vm.stopJudging(); vm.library.judged.change { j -> j.with(listOf(Caught("lookhid", Saw(Saw.How.Hidden, JudgeKind.Interracial)))) }; vm.openJudging(); until("no clip came") { vm.judging?.saw != null }; for (t in listOf("redgrab", light, "contact")) { vm.changeTheme(t); draw("judge-hidden-$t$at") }; vm.changeTheme("redgrab")
            anew(720, 1280); vm.judging!!.skip(); vm.judging!!.back(); draw("judge-skipped$at"); anew(1280, 720); draw("judge-wide$at")
            show(LookPhone.SIDEWAYS, font); draw("judge-sideways$at"); anew(720, 1280); draw("judge-sideways-tall$at")
            show(font = font); vm.library.judged.change { all600() }; vm.judge.again(); draw("judge-done$at"); vm.changeTheme(light); draw("judge-done-$light$at"); vm.changeTheme("redgrab")
            vm.library.judged.change { j -> j.copy(list = j.list.take(355)) }; vm.closeJudging(); draw("judge-row$at"); vm.hidingShown = null
        }
    }
}
