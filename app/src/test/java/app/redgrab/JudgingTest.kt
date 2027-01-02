package app.redgrab

import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** "Judge clips" without its screen: what is picked, kept and counted, and the page's own work with made-up lists, a made-up eye and the looper's clock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class JudgingTest {
    @get:Rule val tmp = TemporaryFolder()

    private val man = JudgeKind.BlackMan; private val woman = JudgeKind.BlackWoman; private val mixed = JudgeKind.Interracial; private val men = JudgeKind.MenOnly; private val trans = JudgeKind.Trans
    private val shown = Saw(Saw.How.Shown); private val blurred = Saw(Saw.How.Blurred, JudgeKind.BlackMan); private val hidden = Saw(Saw.How.Hidden, JudgeKind.BlackMan)
    private fun clip(id: String, vararg tags: String, niche: String = "", text: String = "") = Clip(id = id, hd = "https://x.invalid/$id.mp4", sd = null, thumb = "https://x.invalid/$id.jpg", duration = 5.0, width = 9, height = 16,
        hasAudio = false, user = "", created = 0, sources = emptySet(), tags = tags.toList(), niches = listOf(niche).filter { it.isNotEmpty() }, description = text)

    // ---- what comes of the answers ----------------------------------------------------------------------------------

    private var number = 0
    private fun some(n: Int, saw: Saw?, vararg kinds: JudgeKind, near: JudgeKind? = null) = List(n) { Judged("k${number++}", near, kinds.toSet(), saw = saw) }

    @Test fun aSetWithKnownAnswersGivesTheKnownFigures() {
        // By chance: 50 of the four kinds (40 hidden, 5 blurred), 40 trans (4 hidden, 6 blurred), 100 of none (3 hidden, 7 blurred).
        val all = some(31, hidden, man) + some(4, blurred, man) + some(5, shown, man) + some(9, hidden, woman, mixed) + some(1, blurred, men) +
            some(4, hidden, trans) + some(6, blurred, trans) + some(30, shown, trans) + some(3, hidden) + some(7, blurred) + some(90, shown) +
            // What doesn't count: near the line, skipped, not looked at yet, and gone from the site.
            some(60, shown, man, near = man) + some(60, hidden, near = men) + List(20) { Judged("s$it", null, null, saw = hidden) } + some(9, null, man) + some(9, Saw(Saw.How.Gone))
        val f = Judgements(all).figures()!!
        assertEquals(Share(50, 40, 5), f.any); assertEquals(80, f.any.percent); assertEquals(90, f.any.withBlurred)
        assertEquals(Share(100, 3, 7), f.none); assertEquals(3, f.none.percent); assertEquals(10, f.none.withBlurred)
        assertEquals(Share(40, 4, 6), f.each[trans]); assertEquals(10, f.each[trans]!!.percent)
        assertEquals(Share(40, 31, 4), f.each[man]); assertEquals(78, f.each[man]!!.percent)
        assertEquals(Share(9, 9, 0), f.each[woman]); assertNull("nine are too few", f.each[woman]!!.percent); assertNull(f.each[men]!!.withBlurred)
        assertEquals("those that were looked at", 190, f.clips)
        assertEquals("328 of 600 · 80% hidden, 3% wrongly", Judgements(all).line())
    }

    @Test fun figuresWaitForAHundredByChance() {
        val near = some(120, hidden, man, near = man)
        assertNull(Judgements(near + some(99, shown)).figures()); assertEquals("219 of 600", Judgements(near + some(99, shown)).line())
        assertNotNull(Judgements(near + some(100, shown)).figures())
        // Of the four kinds there are too few yet: nothing is said of them.
        assertEquals("120 of 600 · 0% wrongly", Judgements(some(100, shown) + some(20, hidden, man)).line())
        assertEquals("Not started", Judgements(listOf(Judged("a", null, null))).line())
        assertEquals(30, Share(30, 9, 0).percent); assertNull(Share(29, 9, 0).percent)
    }

    /** Answers from before the last four kinds were asked about: they count for what they say, and nothing is made up about the rest. */
    @Test fun earlierAnswersSayNothingAboutTheKindsThatCameLater() {
        val peg = JudgeKind.Pegging; fun old(l: List<Judged>) = l.map { it.copy(asked = 1) }
        val before = old(some(40, hidden, man) + some(10, shown, man) + some(100, hidden) + some(100, shown)); val f = Judgements(before).figures()!!
        assertEquals(Share(50, 40, 0), f.any); assertEquals(Share(50, 40, 0), f.each[man]); assertEquals("what else they are wasn't asked", Share(0, 0, 0), f.none); assertEquals(Share(0, 0, 0), f.each[peg])
        assertEquals("250 of 600 · 80% hidden", Judgements(before).line())
        val g = Judgements(before + some(30, hidden, peg) + some(10, blurred, peg) + some(3, hidden) + some(97, shown)).figures()!!
        assertEquals(Share(40, 30, 10), g.each[peg]); assertEquals(Share(100, 3, 0), g.none); assertEquals(Share(90, 70, 10), g.any); assertEquals(390, g.clips)
        val one = Judged("a", null, emptySet(), asked = 1); assertTrue(one.says(man)); assertFalse(one.says(peg)); assertTrue(one.copy(asked = 2).says(peg)); assertFalse(Judged("a", null, null).says(man))
        // What is copied says which ones they are.
        assertEquals("RedGrab judged 2\na c - 1\nb n mp", Judgements(listOf(one, Judged("b", peg, setOf(man, peg)))).text())
    }

    /** The file as 13.129 and earlier wrote it. */
    @Test fun answersOfAnEarlierVersionAreKeptAndLookedAtAgain() {
        val f = File(tmp.root, "judged.json"); f.writeText("""{"format":1,"model":"look-1","pages":9,"clips":[{"id":"a","is":"mt","words":true,"saw":"Hidden","by":"m"},{"id":"b","near":"i","is":"-","saw":"Blurred","by":"i"},{"id":"c"},{"id":"d","is":"o","saw":"Gone"}]}""")
        val j = JudgeStore(f) { it() }.now()
        assertEquals(Judgements(listOf(Judged("a", null, setOf(man, trans), words = true, asked = 1), Judged("b", mixed, emptySet(), asked = 1), Judged("c", null, null, asked = 1), Judged("d", null, setOf(men), saw = Saw(Saw.How.Gone), asked = 1)), pages = 9), j)
        assertEquals(j, Judgements.read(JSONObject(j.json().toString()))); assertEquals(3, j.done); assertEquals(Judgements.CHANCE - 2, j.left(false))
    }

    /** Other lines or limits than those [Judgements.LINES] stands for: count it up, or what the earlier ones made of the judged clips is taken for theirs. Then note the new sum here. */
    @Test fun theNumberOfTheLinesIsTheirs() {
        val sum = java.security.MessageDigest.getInstance("SHA-256"); for (n in listOf("heads.bin", "heads.json")) sum.update(File("src/main/assets/look/$n").readBytes())
        assertEquals(LINES_ARE, "${Judgements.LINES} ${sum.digest().joinToString("") { "%02x".format(it) }.take(16)}")
    }
    private val LINES_ARE = "2 e8979c160ba1b2ac"

    @Test fun whatIsCopiedIsNamesAndAnswersOnly() {
        val j = Judgements(listOf(Judged("quiethills", null, setOf(trans, man), words = true, saw = hidden), Judged("tallhat", mixed, emptySet(), saw = blurred), Judged("skipped", null, null), Judged("rain", men, setOf(mixed, woman, men))))
        assertEquals("RedGrab judged 2\nquiethills c mt\ntallhat n -\nrain n wio", j.text())
    }

    @Test fun whatIsKeptComesBackAsItWas() {
        val f = File(tmp.root, "judged.json")
        val j = Judgements(listOf(Judged("a", null, setOf(man, trans), words = true, saw = hidden), Judged("b", mixed, emptySet(), saw = shown), Judged("c", null, null), Judged("d", men, setOf(men)), Judged("e", null, setOf(woman), saw = Saw(Saw.How.Gone))), pages = 7)
        JudgeStore(f) { it() }.change { j }
        assertEquals(j, JudgeStore(f) { it() }.now()); assertEquals("only one file", listOf("judged.json"), tmp.root.list()!!.toList())
        // Judged with another model: the answers stay, what it made of them doesn't. What is gone stays gone.
        val o = JSONObject(f.readText()).put("model", "look-0"); assertEquals(j.list.map { it.copy(saw = it.saw?.takeIf { s -> s.how == Saw.How.Gone }) }, Judgements.read(o).list)
        // An entry this version doesn't understand is lost alone, a damaged file is set aside.
        o.getJSONArray("clips").getJSONObject(0).put("is", "x"); o.getJSONArray("clips").getJSONObject(1).put("id", "../b"); assertEquals(listOf("c", "d", "e"), Judgements.read(o).list.map { it.clip })
        f.writeText("{\"clips\":[{"); assertEquals(Judgements(), JudgeStore(f) { it() }.now()); assertEquals("{\"clips\":[{", File(f.path + ".damaged").readText())
    }

    /** What is said of clips in the lists is kept and copied with the answers, each clip once, and counts for none of the figures. */
    @Test fun whatIsSaidInTheListsIsKeptBesideTheAnswers() {
        val f = File(tmp.root, "judged.json"); val store = JudgeStore(f) { it() }
        val told = listOf(Told("rain", 9, Saw.How.Hidden, "m", false, setOf(trans, mixed), "a \"red\" hat"), Told("hats", 8, Saw.How.Blurred, "men with beards", true, emptySet(), "men with beards"), Told("snow", 7, Saw.How.Shown, null, null, setOf(men)), Told("fog", 6, null, null, null, setOf(JudgeKind.Drawn)))
        store.change { told.reversed().fold(it.copy(list = listOf(Judged("a", null, setOf(man))))) { j, t -> j.with(t) } }
        assertEquals(told, JudgeStore(f) { it() }.now().told); assertEquals(1, store.now().done)
        assertEquals("RedGrab judged 2\na c m\nrain w h m it \"a \\\"red\\\" hat\"\nhats r b \"men with beards\" - \"men with beards\"\nsnow d s - o\nfog d - - d", store.now().text())
        assertEquals("1 wrong, 1 right, 1 missed, 1 disliked", store.now().toldLine()); assertEquals("2 disliked", Judgements(told = listOf(told[3], told[3].copy(clip = "x"))).toldLine())
        // Said again: in place of the first; and that taken back.
        val again = store.now().with(told[2].copy(at = 10, kinds = setOf(men, man))); assertEquals(listOf("snow", "rain", "hats", "fog"), again.told.map { it.clip }); assertEquals(told, again.without("snow", told[2]).told); assertEquals(3, again.without("snow", null).told.size)
        // "Delete answers" is about the answers. One that can't be read is lost alone.
        store.clear(); assertEquals(Judgements(told = told), store.now())
        val o = JSONObject(f.readText()); o.getJSONArray("told").getJSONObject(1).put("is", "?"); o.getJSONArray("told").getJSONObject(2).put("id", "../x"); assertEquals(listOf("rain", "fog"), Judgements.read(o).told.map { it.clip })
        assertEquals(Told.MOST, (0..Told.MOST).fold(Judgements()) { j, i -> if (i % 500 == 0 || i > Told.MOST - 3) j.with(told[0].copy(clip = "n$i")) else j.copy(told = j.told + told[0].copy(clip = "n$i")) }.told.size)
    }

    // ---- what is picked ---------------------------------------------------------------------------------------------

    @Test fun nothingThatSoundsYoungIsShown() {
        for (t in listOf("Teen", "teens", "Barely Legal", "BarelyLegal", "18", "19 Years Old", "18yo", "Schoolgirl", "young-ish", "Petite")) assertTrue(t, JudgePick.young(clip("a", "Hills", t)))
        assertTrue(JudgePick.young(clip("a", niche = "Petite Hats"))); assertTrue(JudgePick.young(clip("a", text = "she just turned 19")))
        for (t in listOf("Hills", "Milf", "Nineteen Eighties", "Canteen", "2018", "Illegal Parking")) assertFalse(t, JudgePick.young(clip("a", t)))
    }

    @Test fun aQuarterOfEachPageIsByChanceAndBothSortsComeMixed() {
        val page = (0 until 40).map { clip("c$it") }
        val (c, rest) = JudgePick.split(page, Random(1)); assertEquals(10, c.size); assertEquals(page.toSet(), (c + rest).toSet()); assertEquals(40, c.size + rest.size)
        assertEquals(1, JudgePick.split(page.take(2), Random(1)).first.size); assertEquals(0, JudgePick.split(emptyList(), Random(1)).first.size)
        // No place on the page is preferred: over many pages each is picked about as often.
        val often = IntArray(40); val r = Random(2); repeat(4000) { JudgePick.split(page, r).first.forEach { often[it.id.drop(1).toInt()]++ } }
        assertTrue(often.joinToString(), often.all { it in 850..1150 })
        // Both come to their number, and neither in one piece.
        for (seed in 0..9) {
            var a = 250; var b = 150; val order = StringBuilder(); val rnd = Random(seed)
            while (a + b > 0) if (JudgePick.near(a, b, rnd)) { b--; order.append('n') } else { a--; order.append('c') }
            assertEquals(0 to 0, a to b); assertTrue(order.chunked(50).all { p -> p.count { it == 'n' } in 6..34 })
        }
    }

    @Test fun nearTheLineIsWhereTheVerdictTurns() {
        val c = Cuts(no = 1f, doubt = 2f, sure = 3f, doubt2 = 2f, sure2 = 3f)
        fun far(z: Float, vararg m: Float) = JudgePick.far(c, z, m.toList().ifEmpty { null })
        assertEquals(0f, far(2.5f, 2.5f, 0f, 1f), 1e-6f); assertEquals(.5f, far(2.9f, 3.1f, 0f), 1e-6f); assertEquals(1f, far(1f, 2f, 0f), 1e-6f)
        // Settled by the still picture: further off, the clearer it is.
        assertEquals(.5f, far(3f), 1e-6f); assertEquals(2.5f, far(5f), 1e-6f); assertEquals(1.5f, far(0f), 1e-6f)
        // Nothing to be had from the video: by the still picture.
        assertEquals(0f, far(2.5f), 1e-6f); assertEquals(Float.MAX_VALUE, far(Float.NaN), 0f)
    }

    @Test fun ofEveryKindTheSameShareAndTheNearestOnes() {
        val r = Random(3); val pool = (0 until 200).associate { "c$it" to JudgeKind.CHECKED.associateWith { r.nextFloat() * 9 } }
        val out = JudgePick.nearest(pool, emptyMap(), 40)
        assertEquals(JudgeKind.CHECKED.associateWith { 5 }, out.groupingBy { it.second }.eachCount()); assertEquals(40, out.map { it.first }.distinct().size)
        for (k in JudgeKind.CHECKED) { val mine = out.filter { it.second == k }.map { it.first }.toSet(); val others = pool.keys - out.map { it.first }.toSet()
            assertTrue(mine.maxOf { pool[it]!![k]!! } <= others.minOf { pool[it]!![k]!! }) }
        // The kinds that are behind come first; there is no more than there is.
        assertEquals(setOf(mixed, men), JudgePick.nearest(pool, JudgeKind.CHECKED.associateWith { 5 } + mapOf(mixed to 4, men to 4), 2).map { it.second }.toSet())
        assertEquals(3, JudgePick.nearest(pool.entries.take(3).associate { it.key to it.value }, emptyMap(), 40).size)
    }

    // ---- while it is open ---------------------------------------------------------------------------------------------

    /** The made-up eye: what it was asked to look at, and how many at a time. */
    private inner class Eye : Looker {
        val looked = ArrayList<String>(); val filmed = ArrayList<String>(); var held: CompletableDeferred<Unit>? = null; var blind = false; var away = false
        /** So long it takes for one look. */
        var takes = 0L
        var atOnce = 0; var most = 0
        override suspend fun picture(c: Clip): FloatArray? { looked += c.id; atOnce++; most = maxOf(most, atOnce); try { held?.await(); if (takes > 0) delay(takes) } finally { atOnce-- }; return if (blind) null else score(c.id) }
        override suspend fun moments(c: Clip): List<FloatArray>? { filmed += c.id; return if (away) null else if (c.id.hashCode() % 9 == 0) emptyList() else List(3) { score(c.id + it) } }
        override suspend fun sentence(s: String): FloatArray? = error("nothing is said here")
    }

    private inner class Site : JudgeFrom {
        val asked = ArrayList<String>(); val again = ArrayList<String>(); var library = setOf<String>(); var gone = setOf<String>(); var fails = false; var broken = setOf<String>(); var linesFail = false
        /** So many pages each list has; asked for more, it answers with an empty one, or refuses. */
        var pages = 100; var refuses = false
        val eye = Eye()
        override suspend fun page(order: OnlineOrder, n: Int): List<Clip> {
            asked += "$order $n"; if (fails) throw java.net.UnknownHostException("x")
            if (n > pages && refuses) throw HttpException(400, "x")
            return if (n > pages) emptyList() else (0 until 40).map { i -> clip("${order.api}$n-$i", if (i == 7) "Teen" else "Hills") }
        }
        override suspend fun clip(id: String): Clip? { again += id; if (fails) throw java.net.UnknownHostException("x"); if (id in broken) throw HttpException(500, "x"); return if (id in gone) null else clip(id, "Hills") }
        override suspend fun lines() = if (linesFail) throw java.io.IOException("x") else kindLines
        override fun looker() = eye
        override fun mine() = library
        override fun hidden(c: Clip) = c.id.endsWith("3")
        override fun failed(e: Exception) = "No internet connection."
    }
    /** One number a kind: its score. Most clips are clearly nothing. */
    private fun score(id: String): FloatArray = Random(id.hashCode()).let { r -> FloatArray(8) { r.nextFloat() * 6 - 2.6f } }
    private val kindLines = JudgeKind.CHECKED.mapIndexed { i, k -> KindLine(Dislike(Disliked.Kind(DislikeWords.of(k.concept!!)), 1), LookLine(FloatArray(8) { if (it == i) 1f else 0f }, 0f, Cuts(1f, 2f, 3f, 2f, 3f))) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val site = Site()
    private val file by lazy { File(tmp.root, "judged.json") }
    private lateinit var store: JudgeStore
    private fun begin(seed: Int = 1) = Judging(scope, JudgeStore(file) { it() }.also { store = it }, site, Random(seed))
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun until(what: String, ok: () -> Boolean) { repeat(400) { pass(50); if (ok()) return; Thread.sleep(2) }; error("$what: ${store.now().line()}, asked ${site.asked.size}") }
    /** Opens it, and waits until it has read what is kept: that is done beside the main thread. */
    private fun Judging.begun() = also { val n = site.asked.size; it.open(); until("nothing was asked") { site.asked.size > n } }
    private fun Judging.ready() = also { until("no clip came") { it.clip != null } }

    @After fun end() = scope.cancel()

    @Test fun sixHundredClipsFromFirstToLast() {
        site.library = setOf("latest1-0", "new1-1", "trending1-2")
        val j = begin(); j.open(); j.ready()
        val seen = ArrayList<String>()
        while (!j.finished) {
            j.ready(); val c = j.clip!!; seen += c.id
            // The truth, as the test sees it: by the first number of the picture.
            if (seen.size % 25 == 0) { j.skip(); continue }
            JudgeKind.CHECKED.forEachIndexed { i, k -> if (score(c.id)[i] > 2.4f) j.toggle(k) }
            j.answer()
        }
        val all = store.now(); val said = all.list.filter { it.kinds != null }
        assertEquals(600, all.done); assertEquals(350, said.count { it.near == null }); assertEquals("never one twice", seen.size, seen.distinct().size); assertEquals(seen, all.list.map { it.clip })
        // Near the line: of each kind the same share, and nearer than clips are by chance.
        val share = said.mapNotNull { it.near }.groupingBy { it }.eachCount(); assertEquals(JudgeKind.CHECKED.toSet(), share.keys); assertTrue("$share", share.values.all { it in 29..33 })
        fun far(l: List<Judged>) = l.map { x -> JudgeKind.CHECKED.minOf { k -> score(x.clip).let { s -> JudgeKind.CHECKED.indexOf(k).let { i -> JudgePick.far(kindLines[i].line.cuts, s[i], List(3) { score(x.clip + it)[i] }) } } } }.average()
        assertTrue("${far(said.filter { it.near != null })} against ${far(said.filter { it.near == null })}", far(said.filter { it.near != null }) < .6 * far(said.filter { it.near == null }))
        // Mixed: what comes near the line doesn't come in one piece.
        assertTrue(said.drop(40).chunked(60).all { p -> p.count { it.near != null } in 8..45 })
        // From both lists, page after page, each page once, and no more of them than is needed for that many.
        assertEquals(site.asked.distinct(), site.asked); assertEquals(site.asked.size / 2.0, site.asked.count { it.startsWith("New") }.toDouble(), 1.0); assertTrue("${site.asked.size} pages", site.asked.size in 38..48)
        assertTrue(seen.none { it.endsWith("-7") || it in site.library })
        // What the check makes of each is what the lists would, by both steps, and the figures are what a count by hand gives.
        until("not all were looked at") { store.now().list.none { it.kinds != null && it.saw == null } }
        fun verdict(id: String): ClipCheck = KindLine.judge(kindLines, clip(id), score(id), null) ?: KindLine.judge(kindLines, clip(id), score(id), if (id.hashCode() % 9 == 0) emptyList() else List(3) { score(id + it) })!!
        for (x in store.now().list.filter { it.kinds != null }) { val v = verdict(x.clip)
            assertEquals(x.clip, when (v) { is ClipCheck.Hidden -> Saw.How.Hidden; is ClipCheck.Doubtful -> Saw.How.Blurred; else -> Saw.How.Shown }, x.saw!!.how); assertEquals(v.why?.rule, x.saw.by?.let { "kind:${it.concept}" }); assertEquals(x.clip.endsWith("3"), x.words) }
        val f = store.now().figures()!!; val any = said.filter { it.near == null && it.kinds!!.isNotEmpty() }
        assertEquals(Share(any.size, any.count { verdict(it.clip) is ClipCheck.Hidden }, any.count { verdict(it.clip) is ClipCheck.Doubtful }), f.any)
        assertTrue("two at a time", site.eye.most <= Judging.LOOKS)
        // Done: nothing more is asked for.
        val pages = site.asked.size; pass(60_000); assertEquals(pages, site.asked.size); assertNull(j.clip); assertNull(j.error)
    }

    @Test fun noMoreIsAskedOfTheSiteThanIsJudged() {
        val j = begin(); j.open(); j.ready(); pass(120_000)
        assertEquals("one page for the first clips", listOf("New 1"), site.asked); assertEquals("each looked at once", site.eye.looked.distinct(), site.eye.looked); assertEquals(39, site.eye.looked.size)
        var n = 0; while (site.asked.size == 1) { j.answer(); pass(1_000); n++ }; assertEquals(listOf("New 1", "Trending 1"), site.asked); assertTrue("after $n answers", n in 3..7); j.stop()
        // Nothing new in any page (all of it is yours): it gives up, says so, and asks again when told to.
        val k = begin().also { store.change { Judgements() } }; site.asked.clear(); site.library = (0 until 40).flatMap { i -> (1..50).flatMap { listOf("latest$it-$i", "new$it-$i", "trending$it-$i") } }.toSet()
        k.open(); until("it says nothing") { k.error != null }; assertEquals(Judging.PAGES, site.asked.size); assertFalse(k.asks); pass(60_000); assertEquals(Judging.PAGES, site.asked.size)
        site.library = emptySet(); k.again(); k.ready(); assertNull(k.error)
    }

    @Test fun whatIsJudgedBeforeItWasLookedAtIsLookedAtLater() {
        site.eye.held = CompletableDeferred()
        val j = begin(); j.open(); j.ready(); val a = j.clip!!.id; j.answer(); val b = j.clip!!.id; j.skip()
        assertNull(store.now().list[0].saw)
        // Also with the page closed; then nothing else is looked at any more.
        val before = site.eye.looked.size; j.close()
        site.eye.held!!.complete(Unit); site.eye.held = null; until("not looked at") { store.now().list[0].saw != null }
        assertEquals(listOf(a), site.eye.looked.drop(before)); assertNull("a skipped one doesn't matter", store.now().list.first { it.clip == b }.saw)
        // SFW mode: not even that.
        site.eye.held = CompletableDeferred(); j.open(); j.ready(); j.answer(); j.stop(); val then = site.eye.looked.size; pass(60_000); assertEquals(then, site.eye.looked.size); assertNull(j.clip)
    }

    @Test fun noAnswerOfTheCheckIsTriedAgainAFewTimes() {
        site.eye.blind = true
        val j = begin(); j.open(); j.ready(); val a = j.clip!!.id; j.answer(); pass(1_000)
        assertNull(store.now().list[0].saw); assertEquals(1, site.eye.looked.count { it == a })
        pass(300_000); assertEquals(setOf(Judging.TRIES), site.eye.looked.groupingBy { it }.eachCount().values.toSet()); assertNull(store.now().list[0].saw)
        // The next time it is opened, once more.
        j.close(); site.eye.blind = false; j.open(); until("not looked at") { store.now().list[0].saw != null }
    }

    /** A video that can't be had now says nothing about the clip: what the check makes of it isn't noted before that. */
    @Test fun aVideoThatCantBeHadNowIsNotNotedAsAnAnswer() {
        site.eye.away = true; val j = begin(); j.begun(); repeat(12) { j.ready(); j.answer(); pass(300) }; pass(20_000)
        val open = store.now().list.filter { it.saw == null }.map { it.clip }
        assertTrue("no video was asked for", site.eye.filmed.isNotEmpty()); assertTrue(open.isNotEmpty() && open.all { it in site.eye.filmed })
        assertTrue(store.now().list.none { it.clip in site.eye.filmed && it.saw != null })
        site.eye.away = false; j.close(); j.open(); until("not looked at") { store.now().list.none { it.clip in open && it.saw == null } }
    }

    @Test fun afterARestartItGoesOnWhereItWas() {
        val j = begin(); j.open(); j.ready(); j.toggle(man); j.toggle(trans); val a = j.clip!!.id; j.answer(); j.ready(); val b = j.clip!!.id; j.skip(); j.ready(); val c = j.clip!!.id; j.answer(); pass(1_000)
        j.stop(); store.change { it.copy(list = it.list.map { x -> if (x.clip == c) x.copy(near = null, saw = null) else x }) }
        val k = begin(seed = 2); k.open(); k.ready()
        assertEquals("2 of 600", store.now().line()); assertTrue(k.clip!!.id !in listOf(a, b, c))
        // The one that wasn't looked at is asked for by its name, and looked at.
        until("not looked at") { store.now().list[2].saw != null }; assertEquals(listOf(c), site.again)
        // Back, through the answers as they were given: only their names were kept.
        k.back(); assertTrue(k.asks); k.ready(); assertEquals(c, k.clip!!.id); assertEquals(emptySet<JudgeKind>(), k.kinds)
        k.back(); k.ready(); assertEquals(b, k.clip!!.id); k.back(); k.ready(); assertEquals(a, k.clip!!.id); assertEquals(setOf(man, trans), k.kinds); assertFalse(k.canGoBack(store.now())); k.back(); assertEquals(a, k.clip!!.id)
        // Changed, and on to the next ones, which are as they were.
        k.toggle(trans); k.answer(); assertEquals(setOf(man), store.now().list[0].kinds); assertEquals(b, k.clip!!.id); k.toggle(men); k.answer(); assertEquals(c, k.clip!!.id); k.answer(); k.ready()
        assertEquals("a b c, each once", listOf(a, b, c), store.now().list.map { it.clip }); assertEquals("3 of 600", store.now().line()); assertTrue(k.clip!!.id !in listOf(a, b, c)); assertEquals(emptySet<JudgeKind>(), k.kinds)
        assertEquals(store.now(), JudgeStore(file) { it() }.now())
    }

    @Test fun whatIsGoneOrCannotBeHadIsSaid() {
        site.fails = true
        val j = begin(); j.open(); until("it says nothing") { j.error != null }; assertEquals("No internet connection.", j.error); assertFalse(j.asks); assertEquals("asked once", 1, site.asked.size)
        site.fails = false; j.again(); j.ready(); assertNull(j.error)
        // Cut off in between: what is there can be judged, and the next answer asks again.
        site.fails = true; val had = site.asked.size; while (site.asked.size == had) { assertNotNull(j.clip); j.answer(); pass(1_000) }
        pass(60_000); assertEquals("asked once", had + 1, site.asked.size); assertNotNull(j.clip); assertNull(j.error); j.answer(); pass(1_000); assertEquals(had + 2, site.asked.size); assertNotNull(j.clip)
        site.fails = false; val a = store.now().list.last().clip; pass(1_000); j.stop()
        // Gone from the site: it is said, the answer can still be changed, and it isn't asked for at every start.
        site.gone = setOf(a); store.change { it.copy(list = it.list.map { x -> if (x.clip == a) x.copy(near = null, saw = null) else x }) }
        val k = begin(); k.open(); k.ready(); until("asked for no more") { store.now().list.last().saw?.how == Saw.How.Gone }
        k.back(); until("it says nothing") { k.error != null }; assertEquals("No longer on RedGifs", k.error); assertTrue(k.asks); k.toggle(woman); k.answer(); assertNull(k.error); assertEquals(setOf(woman), store.now().list.last().kinds)
    }

    @Test fun oldAddressesMakeWayAndDeletingBeginsAnew() {
        val j = begin(); j.open(); j.ready(); val a = j.clip!!.id; j.fresh(); assertEquals("not after a moment", a, j.clip!!.id)
        j.answer(); pass(1_000); val b = j.clip!!.id; j.toggle(man); pass(Judging.KEEP_MS); j.fresh(); assertNull(j.clip); assertTrue(j.kinds.isEmpty()); j.ready(); assertTrue(j.clip!!.id != b)
        j.forget(); assertEquals(Judgements(), store.now().copy(pages = 0)); j.ready(); assertEquals("Not started", store.now().line()); assertFalse(j.canGoBack(store.now()))
    }

    /** All by chance are judged: only ones near the line are left to come. */
    private fun chanceDone() = Judgements(List(Judgements.CHANCE) { Judged("done$it", null, emptySet(), saw = shown) })

    @Test fun aCheckThatDoesNotAnswerIsSaidAndNotWaitedForWithoutAnEnd() {
        site.eye.blind = true
        val j = begin(); store.change { chanceDone() }; j.begun(); pass(20_000)
        assertNull(j.clip); assertEquals("The picture check doesn't answer", j.error); assertEquals("more pages are no help", 1, site.asked.size)
        pass(600_000); assertEquals("The picture check doesn't answer", j.error); assertEquals(1, site.asked.size)
        // It answers again: by hand, and by itself when it does so within its tries.
        site.eye.blind = false; j.again(); j.ready(); assertNull(j.error); j.stop()
        site.eye.blind = true; j.begun(); pass(20_000); assertNotNull(j.error); site.eye.blind = false; pass(Judging.REST_MS + 5_000); assertNotNull(j.clip); assertNull(j.error); j.stop()
        // What the check goes by can't be read: the ones by chance can be judged all the same, then it is said.
        site.linesFail = true; store.change { chanceDone().let { it.copy(list = it.list.drop(3)) } }
        val k = begin(); k.open(); repeat(3) { k.ready(); k.answer() }; pass(20_000); assertNull(k.clip); assertEquals("The picture check doesn't answer", k.error)
    }

    @Test fun inShortSittingsBothSortsStayMixedToo() {
        // Ten at a time, and the app was closed in between: what was fetched ahead is gone each time.
        var j = begin(); j.begun(); var n = 0
        while (!j.finished) { j.ready(); j.answer(); pass(3_000); if (++n % 10 == 0 && !j.finished) { j.stop(); j = begin(seed = n); j.begun() } }
        val near = store.now().list.map { it.near != null }; assertEquals(250, near.count { it })
        assertTrue("so many near the line in each fifty: ${near.chunked(50).map { p -> p.count { it } }}", near.chunked(50).all { p -> p.count { it } in 8..42 })
        val kinds = store.now().list.mapNotNull { it.near }.groupingBy { it }.eachCount(); assertTrue("$kinds", kinds.values.all { it in 29..33 })
    }

    @Test fun aSlowCheckHoldsNothingUpOnceItHasSeenEnough() {
        // One look takes 3 s, an answer 2 s: it falls behind.
        site.eye.takes = 3_000
        val j = begin(); j.open(); j.ready(); var waited = 0; var longest = 0; var now = 0
        while (!j.finished) { if (j.clip != null) { j.answer(); now = 0; pass(2_000) } else { waited++; now++; longest = maxOf(longest, now); pass(500); check(waited < 4_000) { store.now().line() } } }
        val near = store.now().list.mapNotNull { it.near }.groupingBy { it }.eachCount(); assertEquals(250, near.values.sum()); assertTrue("$near", near.values.all { it in 29..33 })
        assertTrue("waited ${waited / 2} s in all, ${longest / 2} s at a time", waited / 2 < 60)
    }

    @Test fun whatCannotBeHadByItsNameIsNotAskedForOneAfterTheOther() {
        val j = begin(); store.change { Judgements(List(60) { Judged("old$it", null, emptySet()) }) }
        site.fails = true; j.begun(); pass(120_000); assertTrue("asked ${site.again.size} times", site.again.size <= Judging.TRIES)
        // One that never comes doesn't hold up the others.
        site.fails = false; site.broken = setOf("old0", "old7"); j.again(); pass(70 * Judging.AGAIN_MS); until("not looked at") { store.now().list.count { it.saw == null } == 2 }
        assertTrue(site.again.groupingBy { it }.eachCount().toString(), site.again.count { it == "old0" } <= 2)
    }

    /** After an update all that were judged are looked at once more: no faster than the check gets to them, or they would stand before every list afterwards; and only those that are counted. */
    @Test fun theOldOnesAreFetchedAsTheyAreLookedAt() {
        val j = begin(); store.change { Judgements(List(140) { Judged("old$it", mixed.takeIf { _ -> it % 7 == 0 }, emptySet()) }) }
        assertEquals("0 of 120", "${store.now().figures()!!.clips} of ${store.now().figures()!!.open}")
        site.eye.held = CompletableDeferred(); j.begun(); pass(100 * Judging.AGAIN_MS); assertTrue("fetched ${site.again.size}", site.again.size in 1..Judging.LOOKS)
        j.close(); site.eye.held!!.complete(Unit); site.eye.held = null; pass(60_000); val left = store.now().list.count { it.saw == null }; assertTrue("$left", left >= 140 - Judging.LOOKS)
        j.open(); var n = 0; while (store.now().figures()!!.open > 0 && n++ < 400) { pass(Judging.AGAIN_MS); Thread.sleep(2) }; assertEquals(0, store.now().figures()!!.open)
        assertEquals(20, store.now().list.count { it.saw == null }); assertTrue(site.again.none { it.drop(3).toInt() % 7 == 0 }); assertEquals(120, site.again.distinct().size)
    }

    @Test fun deletingAfterManyPagesBeginsWithTheFirstOnesAgain() {
        val j = begin(); j.open(); while (site.asked.size < 14) { j.ready(); j.answer() }; pass(1_000)
        site.asked.clear(); j.toggle(man); j.forget(); assertTrue(j.kinds.isEmpty()); assertNull("not one of before", j.clip)
        until("no clip came") { check(j.error == null) { j.error!! }; j.clip != null }
        assertEquals(listOf("New 1"), site.asked); assertEquals(1, store.now().pages); assertTrue(store.now().list.isEmpty())
        repeat(30) { j.ready(); j.answer() }; assertEquals(30, store.now().done); assertNull(j.error)
    }

    @Test fun pastTheLastPageItBeginsAtTheTopAgain() {
        for (how in listOf(false, true)) {
            site.pages = 5; site.refuses = how; site.asked.clear()
            val j = begin(); store.change { Judgements(listOf(Judged("k", null, emptySet(), saw = shown)), pages = 14) }
            j.open(); j.ready(); assertEquals(listOf("New 8", "New 1"), site.asked); assertNull(j.error); j.stop()
        }
        // Refused at the top as well: that is said, not asked for without an end.
        site.pages = 0; site.asked.clear(); val k = begin(); store.change { Judgements() }; k.begun(); pass(60_000); assertNotNull(k.error); assertTrue("${site.asked}", site.asked.size <= Judging.PAGES)
        // Closed with that, it isn't what the page opens with.
        k.close(); assertNull(k.error)
    }

    @Test fun closedAtAnEarlierAnswerItOpensWithTheNextClip() {
        val j = begin(); j.open(); j.ready(); val a = j.clip!!.id; j.answer(); val b = j.clip!!.id; j.back(); assertEquals(a, j.clip!!.id)
        j.close(); assertNull("nothing of it stays", j.clip); assertFalse(j.asks)
        // Before it has got going: nothing to answer, or the right clip.
        j.open(); assertTrue(j.clip == null || j.clip!!.id == b); j.ready(); assertEquals(b, j.clip!!.id); j.answer(); assertEquals(listOf(a, b), store.now().list.map { it.clip })
    }

    @Test fun deletingLeavesNoCopyOfWhatCouldNotBeRead() {
        val f = File(tmp.root, "judged.json"); f.writeText("{\"clips\":[{"); val s = JudgeStore(f) { it() }; s.now(); assertTrue(File(f.path + ".damaged").exists())
        s.change { it.copy(pages = 1) }; assertTrue("kept until you delete", File(f.path + ".damaged").exists())
        s.clear(); assertFalse(File(f.path + ".damaged").exists()); assertEquals(Judgements(), JudgeStore(f) { it() }.now())
    }
}
