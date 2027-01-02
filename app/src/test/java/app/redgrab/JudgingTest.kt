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

    // ---- what the lists had hidden or blurred comes first ------------------------------------------------------------

    private fun hid(id: String, k: JudgeKind = man, how: Saw.How = Saw.How.Hidden): Caught = Caught(id, Saw(how, k))

    /** Of RedGifs, a video, of a known kind: no other clip is kept to be asked about. And only the newest, each once. */
    @Test fun whatTheListsHideIsKeptToBeAskedAbout() {
        fun why(rule: String) = Why(Why.Kind.Picture, "x", rule)
        val sure = ClipCheck.Hidden(why(man.key)); val maybe = ClipCheck.Doubtful(why(JudgeKind.Toy.key))
        assertEquals(hid("quiethills"), Caught.of(clip("quiethills"), sure)); assertEquals(hid("quiethills", JudgeKind.Toy, Saw.How.Blurred), Caught.of(clip("quiethills"), maybe)); assertEquals(trans, Caught.of(clip("a"), ClipCheck.Hidden(why(trans.key)))!!.saw.by)
        for (c in listOf(clip("er-a"), clip("a", "Teen"), clip("a").copy(thumb = null), clip("a").copy(hd = "https://x.invalid/a.jpg"))) assertNull("$c", Caught.of(c, sure))
        for (v in listOf(ClipCheck.Fine, ClipCheck.Waiting, ClipCheck.NotChecked, ClipCheck.Hidden(why("words:men with beards")), ClipCheck.Hidden(why("kind:fat")))) assertNull("$v", Caught.of(clip("a"), v))
        val j = Judgements().with((0 until Caught.MOST).map { hid("c$it") }).with(listOf(hid("new"), hid("c5", woman)))
        assertEquals(listOf("new", "c5", "c0", "c1"), j.caught.take(4).map { it.clip }); assertEquals(Caught.MOST, j.caught.size); assertEquals(woman, j.caught[1].saw.by); assertEquals(Caught.MOST, j.caught.distinctBy { it.clip }.size)
        // One that was left as it was is hidden again in every list it comes by in: it takes no place of one that waits.
        val full = Judgements().with((0 until Caught.MOST).map { hid("c$it") }); val some = (0 until 100).map { hid("old$it") }; val said = some.fold(full) { a, c -> a.answered(c, Told(c.clip, 1, Saw.How.Hidden, "m", true, setOf(man))) }
        assertEquals(full.caught, said.with(some).caught); assertEquals(Caught.MOST, said.with(some + hid("new")).open.size); assertEquals("new", said.with(some + hid("new")).open.first().clip)
        // What was judged by chance, or said of in a list, isn't asked about again.
        val k = Judgements(listOf(Judged("a", null, emptySet()), Judged("b", null, null)), told = listOf(Told("c", 1, Saw.How.Hidden, "m", false, emptySet())), caught = listOf(hid("a"), hid("b"), hid("c"), hid("d"))); assertEquals(listOf("d"), k.open.map { it.clip })
        assertEquals("1 hidden or blurred", Judgements(caught = listOf(hid("d"))).line()); assertEquals("1 hidden or blurred · 1 of 600", k.line())
    }

    /** They come before any other, one after the other; what each was taken for is ticked. Left so it was right, unticked it was wrong, and both are copied as if said in the list. */
    @Test fun thoseComeFirstWithWhatTheyWereTakenForTicked() {
        val j = begin(); store.change { it.with(listOf(hid("a"), hid("b", mixed, Saw.How.Blurred), hid("c", men), hid("d", woman), hid("e", trans))) }
        j.open(); j.ready(); assertEquals("a", j.clip!!.id); assertEquals(hidden, j.saw); assertEquals(setOf(man), j.kinds); pass(5_000)
        assertEquals("no more at once than are shown soon", 4, site.again.size); assertTrue("a list was asked for as well", site.asked.isEmpty()); assertTrue("looked at again", site.eye.looked.isEmpty())
        j.answer(); assertEquals("b", j.clip!!.id); assertEquals(Saw(Saw.How.Blurred, mixed), j.saw); assertEquals(setOf(mixed), j.kinds)
        j.toggle(mixed); j.toggle(JudgeKind.Toy); j.answer(); assertEquals(setOf(men), j.kinds); j.skip(); j.toggle(trans); j.answer()
        assertEquals("RedGrab judged 2\nd r h w wt\nb w b i y\na r h m m", store.now().text()); assertEquals(listOf("a" to setOf(man), "b" to setOf(JudgeKind.Toy), "c" to null, "d" to setOf(woman, trans)), site.told.map { (c, k) -> c to k?.toSet() })
        assertEquals(3, store.now().checked); assertEquals(0, store.now().done); assertNull(store.now().figures()); assertEquals(listOf("e"), store.now().open.map { it.clip })
        // Back, through them: what was said, and what of.
        j.back(); assertEquals("d", j.clip!!.id); assertEquals(setOf(woman, trans), j.kinds); assertEquals(Saw(Saw.How.Hidden, woman), j.saw); j.back(); assertTrue(j.skipped(store.now())); assertEquals("as at first", setOf(men), j.kinds); j.back(); assertEquals("b", j.clip!!.id)
        j.toggle(mixed); j.answer(); assertEquals("b" to setOf(JudgeKind.Toy, mixed), site.told.last()); assertEquals(setOf(JudgeKind.Toy), site.earlier); assertEquals("b r b i iy", store.now().text().lines()[1]); j.answer(); assertEquals("c r h o o", store.now().text().lines()[1]); j.skip(); assertEquals("d" to null, site.told.last()); assertNull(store.now().told("d"))
        // The last of them, and then the others, by chance and near the line, with nothing ticked.
        assertEquals("e", j.clip!!.id); j.answer(); j.ready(); assertNull(j.saw); assertTrue(j.kinds.isEmpty()); assertEquals("New 1", site.asked.first()); assertEquals(0, store.now().done); j.answer(); assertEquals(1, store.now().done); assertEquals("1 of 600", store.now().line())
        j.back(); j.back(); assertEquals("e", j.clip!!.id); assertEquals(setOf(trans), j.kinds)
        // New ones that come meanwhile are next.
        j.answer(); j.answer(); j.ready(); val now = j.clip!!.id; store.change { it.with(listOf(hid("f"))) }; repeat(4) { j.answer(); pass(500); j.ready() }; assertTrue(now != "f"); assertTrue("f is not asked about", store.now().list.any { it.clip == "f" && it.caught })
        assertEquals("nothing of them is looked at", emptyList<String>(), site.eye.looked.filter { it.length == 1 }); assertEquals(store.now(), JudgeStore(file) { it() }.now())
    }

    /** Gone from RedGifs, or young by its words: it isn't asked about. What just doesn't come holds nothing up, and is asked for again the next time. */
    @Test fun whatCannotBeShownOfThoseIsPassedOver() {
        site.gone = setOf("a"); site.broken = setOf("b"); val j = begin(); store.change { it.with(listOf(hid("a"), hid("b"), hid("c"))) }
        j.open(); j.ready(); assertEquals("c", j.clip!!.id); assertEquals(listOf("b", "c"), store.now().open.map { it.clip }); j.answer(); j.ready(); assertNull("the others", j.saw); assertEquals(1, site.again.count { it == "b" })
        j.close(); site.broken = emptySet(); site.again.clear(); j.open(); until("not asked again") { "b" in site.again }; j.ready(); assertEquals("b", j.clip!!.id); assertNotNull(j.saw); j.close()
        // Without a connection it is said, and "Try again" goes on.
        val k = begin(); store.change { Judgements(caught = listOf(hid("x"), hid("y"))) }; site.fails = true; k.open(); until("it says nothing") { k.error != null }; assertEquals("No internet connection.", k.error); assertFalse(k.asks)
        site.fails = false; k.again(); k.ready(); assertEquals("x", k.clip!!.id); assertNull(k.error)
    }

    /** With all 600 judged they are asked about all the same, and only without any is it finished. */
    @Test fun afterSixHundredTheyAreStillAskedAbout() {
        val all = Judgements(List(600) { Judged("j$it", if (it < 350) null else man, emptySet(), saw = shown) }); val j = begin(); store.change { all.with(listOf(hid("a"))) }; val f = store.now().figures()
        j.open(); assertFalse(j.finished); j.ready(); assertEquals("a", j.clip!!.id); j.toggle(man); j.answer(); assertTrue(j.finished); assertNull(j.clip); assertEquals(f, store.now().figures()); pass(5_000); assertTrue(site.asked.isEmpty()); assertNull(j.error)
        // (Nothing of it stays: "1 of 1" and "What your lists hid or blurred." would stand over the results.)
        assertNull(j.saw); assertTrue(j.kinds.isEmpty()); assertFalse(j.hidden)
        j.back(); assertEquals("a", j.clip!!.id); assertTrue(j.hidden); assertFalse(j.finished); j.answer(); assertTrue(j.finished)
        // More of them while the results are on screen: on with those, not a page that waits for nothing.
        store.change { it.with(listOf(hid("n"))) }; j.more(); j.ready(); assertEquals("n", j.clip!!.id); j.answer(); assertTrue(j.finished)
        // One that RedGifs refuses doesn't stand before the results; it is asked for again the next time.
        site.broken = setOf("r"); store.change { it.with(listOf(hid("r"))) }; j.more(); until("it waits for it") { j.finished }; assertNull(j.error); j.close(); site.again.clear(); j.open(); until("not asked again") { "r" in site.again && j.finished }; assertNull(j.error)
        site.broken = emptySet(); j.close(); j.open(); j.ready(); assertEquals("r", j.clip!!.id); j.answer(); assertTrue(j.finished)
        // Without a connection that is said.
        store.change { it.with(listOf(hid("o"))) }; site.fails = true; j.more(); until("it says nothing") { j.error != null }; site.fails = false; j.again(); j.ready(); assertEquals("o", j.clip!!.id); j.answer()
        // "Delete answers" leaves what was said of the lists' clips, and what is still to be asked.
        store.change { it.with(listOf(hid("b"))) }; store.clear(); assertEquals(listOf("o", "r", "n", "a"), store.now().told.map { it.clip }); assertEquals(listOf("b"), store.now().open.map { it.clip }); assertEquals(0, store.now().done)
    }

    /** RedGifs refuses three of them, one after the other: that is said, and "Try again" goes on with what is left. The lists come after them. */
    @Test fun whatIsRefusedHoldsNothingUp() {
        site.broken = setOf("a", "b", "c", "d"); val j = begin(); store.change { it.with(listOf("a", "b", "c", "d").map(::hid)) }
        j.open(); until("it says nothing") { j.error != null }; assertEquals(listOf("a", "b", "c"), site.again); assertTrue(site.asked.isEmpty())
        j.again(); j.ready(); assertEquals(listOf("a", "b", "c", "d"), site.again); assertNull(j.error); assertNull(j.saw); assertFalse(j.hidden); assertEquals(listOf("New 1"), site.asked)
    }

    /** With a page of the lists at hand and all 600 judged: one that doesn't come is said, not waited for without an end. */
    @Test fun withAllJudgedWhatDoesNotComeIsSaid() {
        val j = begin(); store.change { Judgements(List(599) { Judged("j$it", if (it < 349) null else man, emptySet(), saw = shown) }) }; j.begun(); j.ready(); pass(5_000); j.answer(); assertTrue(j.finished); j.close()
        store.change { it.with(listOf(hid("a"), hid("b"))) }; site.away = setOf("b"); j.open(); j.ready(); assertEquals("a", j.clip!!.id); pass(1_000); j.answer()
        until("it waits for ever") { j.error != null }; assertFalse(j.finished); site.away = emptySet(); j.again(); j.ready(); assertEquals("b", j.clip!!.id); j.answer(); assertTrue(j.finished)
    }

    /** RedGifs answers for one clip as if the sign-in were missing, and for the others as ever: on with those. */
    @Test fun oneThatIsDeniedDoesNotAskForTheSignIn() {
        site.denied = setOf("a"); val j = begin(); store.change { it.with(listOf(hid("a"))) }; j.open(); j.ready(); assertNull(j.error); assertNull(j.saw); assertEquals("New 1", site.asked.single()); assertEquals(1, site.again.count { it == "a" }); j.stop()
        store.change { Judgements(caught = listOf(hid("a"), hid("b"))) }; val k = begin(); k.open(); k.ready(); assertEquals("b", k.clip!!.id); assertNull(k.error); k.stop()
        // All are, as with an old sign-in: once that is there again they are asked about after all. Refused even so, they don't ask for it for ever.
        site.denied = setOf("a", "b", "c"); val s = begin(); store.change { Judgements(caught = listOf(hid("a"), hid("b"), hid("c"))) }; s.open(); until("it says nothing") { s.error != null }; site.denied = emptySet(); s.signedIn(); s.ready(); assertEquals("a", s.clip!!.id); s.stop()
        site.denied = setOf("a", "b", "c"); val o = begin(); o.open(); until("it says nothing") { o.error != null }; o.signedIn(); until("it says nothing") { o.error != null }; o.signedIn(); o.ready(); assertNull(o.saw)
    }

    /** The last place by chance is filled by clips answered before, and one that was hidden meanwhile waits behind them: it comes, and nothing waits for ever. */
    @Test fun oneBehindTheLastPlaceStillComes() {
        var met = 0
        for (seed in 1..40) {
            val j = begin(seed); store.change { Judgements(List(599) { Judged("j$it", if (it < 349) null else man, emptySet(), saw = shown) } + (1 until 40 step 2).map { Judged("new1-$it", null, emptySet(), saw = hidden, caught = true) }, caught = listOf(hid("last")), told = (1 until 40 step 2).map { Told("new1-$it", 1, Saw.How.Hidden, "m", false, emptySet()) }) }
            j.open(); j.ready(); assertEquals("last", j.clip!!.id); pass(2_000); j.close(); store.change { it.with(Told("last", 5, Saw.How.Hidden, "m", false, emptySet())).with(listOf(hid("new1-${seed * 2 % 40}"))) }
            j.open(); until("seed $seed waits for ever") { j.clip != null || j.error != null || j.finished }; if (store.now().done == 600 && j.clip?.id == "new1-${seed * 2 % 40}") met++; j.stop(); site.asked.clear()
        }
        assertTrue("never met", met > 0)
    }

    /** Opened again within the hour: two others were in line already, and those that were hidden meanwhile come before them. So many as are shown are in the title. */
    @Test fun openedAgainItBeginsWithWhatWasHiddenMeanwhile() {
        val j = begin(); j.begun(); j.ready(); pass(5_000); val first = j.clip!!.id; j.close(); val page = site.eye.looked.toList(); assertEquals(39, page.size)
        store.change { it.with(listOf(hid("a"), hid("b"), hid("c")) + page.filter { it != first }.take(14).map(::hid)) }
        j.open(); j.ready(); assertEquals("a", j.clip!!.id); val all = store.now().checked + j.ahead; assertTrue("$all", all in 5..16); var n = 0
        while (j.hidden) { j.ready(); assertEquals("at ${n++}", all, store.now().checked + j.ahead); if (n == 2) { j.skip(); j.back(); assertTrue(j.skipped(store.now())); assertEquals(all - 1, store.now().checked + j.ahead) }; j.answer(); pass(300); j.ready() }
        assertEquals(all, store.now().checked); assertEquals(0, j.ahead); assertEquals("the one that was on screen", first, j.clip!!.id)
    }

    /** Counted among the ones by chance by now: gone back to, another answer still reaches the lists and what is copied. */
    @Test fun anotherAnswerCountsForOneThatCameByChanceToo() {
        val j = begin(); store.change { it.with((0 until 40).filter { i -> i != 7 }.map { i -> hid("new1-$i") }) }; j.open()
        repeat(39) { j.ready(); j.answer(); pass(200) }; j.ready(); pass(5_000); assertTrue("counted before the next one has", store.now().list.all { it.caught }); j.answer(); pass(1_000); val i = store.now().list.indexOfLast { !it.caught && store.now().told(it.clip) != null }; assertTrue("none came by chance", i >= 0); val id = store.now().list[i].clip
        assertEquals(setOf(man), store.now().list[i].kinds); assertEquals("it was looked at already, or is now", true, store.now().list[i].saw != null); site.told.clear()
        repeat(store.now().list.size - i) { j.back() }; assertEquals(id, j.clip!!.id); assertNull(j.saw); j.toggle(man); j.toggle(JudgeKind.Toy); j.answer()
        assertEquals(listOf(id to setOf(JudgeKind.Toy)), site.told.map { (c, k) -> c to k?.toSet() }); store.now().told(id)!!.let { assertEquals(false, it.right); assertEquals(setOf(JudgeKind.Toy), it.kinds); assertEquals("m", it.by) }
        assertEquals(setOf("$id c y", "$id w h m y"), store.now().text().lines().filter { it.startsWith("$id ") }.toSet())
        // Skipped there, what was said for the lists stays; and another answer after that is the last word again.
        j.back(); assertEquals(id, j.clip!!.id); site.told.clear(); val said = store.now().told(id); j.skip(); assertEquals(said, store.now().told(id)); assertTrue(site.told.isEmpty())
        j.back(); assertTrue(j.skipped(store.now())); assertEquals("as it was said last", said!!.kinds, j.kinds); j.answer(); assertEquals(said, store.now().told(id)); assertTrue(site.told.isEmpty())
        j.back(); j.skip(); j.back(); j.toggle(JudgeKind.Toy); j.toggle(woman); j.answer(); assertEquals(listOf(id to setOf(woman)), site.told.map { (c, k) -> c to k?.toSet() }); assertEquals(setOf(woman), store.now().told(id)!!.kinds)
        // One that was judged by chance alone says nothing to the lists.
        repeat(store.now().list.size - i - 1) { j.answer() }; store.change { it.copy(list = it.list + Judged("quiethills", null, setOf(man), saw = shown)) }; j.back(); j.ready(); assertEquals("quiethills", j.clip!!.id)
        site.told.clear(); j.toggle(woman); j.answer(); assertTrue(site.told.isEmpty()); assertNull(store.now().told("quiethills"))
    }

    /** So many as are wanted, not one more, and it ends: also when there is no other clip by chance any more that those answered before could count with. */
    @Test fun withThemTheNumberIsReachedExactly() {
        for (all in listOf(false, true)) for (missing in listOf(1, 6)) {
            val l = (1..60).flatMap { n -> (0 until 40).flatMap { i -> listOf("new$n-$i", "latest$n-$i", "trending$n-$i") } }.filter { all || it.hashCode() % 2 == 0 }
            val j = begin(); store.change { Judgements(List(600 - missing) { Judged("j$it", if (it < 350 - missing) null else man, emptySet(), saw = shown) } + l.map { Judged(it, null, emptySet(), saw = hidden, caught = true) }, told = l.map { Told(it, 1, Saw.How.Hidden, "m", false, emptySet()) }) }
            j.open(); var n = 0; until("it doesn't end") { if (!j.finished && j.clip != null) { j.answer(); n++ }; j.finished }; assertEquals("$all, $missing", 600, store.now().done); assertEquals(0, store.now().left(false)); assertTrue("$n answers", if (all) n == 0 else n <= missing); assertNull(j.error); j.stop()
        }
    }

    /** In sittings of a few answers, and with lists that have moved on between two pages: what was hidden and answered before counts as often as it is there, not more. */
    @Test fun whatWasHiddenCountsNoMoreThanItIsThere() {
        fun saw(id: String) = Saw.of(KindLine.judge(kindLines, clip(id), score(id), null) ?: KindLine.judge(kindLines, clip(id), score(id), if (id.hashCode() % 9 == 0) emptyList() else List(3) { score(id + it) })!!)
        // (Few are: that is where too many of them show most. First each page goes on where the last one ended, then most of it is the one before again.)
        rare = true
        for (moves in listOf(40, 8)) {
            site.moves = moves; val l = (0 until 4_000).flatMap { listOf("new$it", "latest$it", "trending$it") }; val there = l.count { saw(it).by != null } * 100f / l.size
            val j = begin(); store.change { l.map { Caught(it, saw(it)) }.filter { it.saw.by != null }.fold(Judgements()) { a, c -> a.copy(list = a.list + Judged(c.clip, null, emptySet(), saw = c.saw, caught = true), told = a.told + Told(c.clip, 1, c.saw.how, c.saw.by!!.letter.toString(), false, emptySet())) } }
            fun said() = store.now().list.filter { it.near == null && !it.caught && it.kinds != null }
            while (said().size < 200) { j.open(); repeat(8) { if (said().size < 200) { j.ready(); j.answer(); pass(300) } }; if (moves == 40) { j.stop() } }
            j.open(); var n = 0; while (said().any { it.saw == null } && n++ < 400) pass(Judging.AGAIN_MS); j.stop()
            val got = said().count { it.saw!!.by != null } * 100f / said().size; assertTrue("$moves: $got % of them hidden or blurred, $there % in the lists", kotlin.math.abs(got - there) < 4)
        }
    }

    /** Lined up, and then said of under the thumbs-down: what was said there stays. Also when it is gone back to. */
    @Test fun whatWasSaidInTheListsMeanwhileStays() {
        val j = begin(); store.change { it.with(listOf(hid("a"), hid("b"), hid("c"))) }; j.open(); j.ready(); pass(1_000); assertEquals("a", j.clip!!.id); j.close()
        val wrong = Told("a", 5, Saw.How.Hidden, "m", false, setOf(trans), "a hat"); store.change { it.with(wrong) }
        j.open(); j.ready(); assertEquals("it is asked about again", "b", j.clip!!.id); assertEquals(wrong, store.now().told("a")); assertEquals(0, store.now().checked)
        j.answer(); j.close(); val later = wrong.copy(clip = "b"); store.change { it.with(later) }; site.told.clear()
        j.open(); j.ready(); assertEquals("c", j.clip!!.id); j.back(); assertEquals("b", j.clip!!.id); assertEquals("as it was said last", setOf(trans), j.kinds); j.skip(); assertEquals(later, store.now().told("b"))
        // Something else said here counts, with the words.
        j.back(); j.answer(); assertEquals(later, store.now().told("b")); assertTrue(site.told.isEmpty()); j.back(); assertEquals(setOf(trans), j.kinds); j.toggle(woman); j.answer(); assertEquals(listOf("b" to setOf(trans, woman)), site.told.map { (c, k) -> c to k?.toSet() })
        store.now().told("b")!!.let { assertEquals(setOf(trans, woman), it.kinds); assertEquals("a hat", it.words); assertEquals(false, it.right) }
        // And what was said here is taken back by "Skip".
        j.back(); j.skip(); assertNull(store.now().told("b")); assertEquals("b" to null, site.told.last())
    }

    /** One that is there already for the lists' part is asked about once, as what it is: by chance, or as hidden. */
    @Test fun noneIsAskedAboutTwice() {
        val j = begin(); j.begun(); j.ready(); pass(5_000); store.change { it.with((0 until 40).map { i -> hid("new1-$i") }) }; j.close(); j.open()
        val seen = ArrayList<String>(); while (store.now().open.isNotEmpty()) { j.ready(); seen += j.clip!!.id; j.answer(); pass(200) }; repeat(40) { j.ready(); seen += j.clip!!.id; j.answer(); pass(200) }
        assertEquals(seen, seen.distinct()); assertEquals(seen, store.now().list.map { it.clip }); val first = store.now().list.filter { it.clip.startsWith("new1-") }
        assertTrue("${first.count { it.caught }} as hidden", first.count { it.caught } in 25..32); assertTrue(first.filter { !it.caught }.all { it.near == null }); assertEquals(store.now(), JudgeStore(file) { it() }.now())
    }

    /** All that the lists had hidden is answered first, and comes again by chance: the figures are the same as without that. */
    @Test fun whatWasHiddenCountsAmongTheOnesByChance() {
        fun truth(id: String) = JudgeKind.CHECKED.filterIndexedTo(HashSet()) { i, _ -> score(id)[i] > 2.4f }
        fun run(before: Boolean): Judgements {
            val j = begin(); store.change { Judgements() }; site.asked.clear()
            // (Every page the two lists will give has been scrolled through.)
            if (before) { val l = (1..12).flatMap { n -> (0 until 40).filter { it != 7 }.flatMap { i -> listOf("new$n-$i", "latest$n-$i", "trending$n-$i") } }.distinct()
                fun saw(id: String) = Saw.of(KindLine.judge(kindLines, clip(id), score(id), null) ?: KindLine.judge(kindLines, clip(id), score(id), if (id.hashCode() % 9 == 0) emptyList() else List(3) { score(id + it) })!!)
                store.change { all -> l.map { Caught(it, saw(it)) }.filter { it.saw.by != null }.fold(all) { a, c -> a.answered(c, Told(c.clip, 1, c.saw.how, c.saw.by!!.letter.toString(), c.saw.by in truth(c.clip), truth(c.clip))) } } }
            val checked = store.now().checked; j.begun()
            while (store.now().list.count { it.near == null && it.kinds != null && !it.caught } < 250) { j.ready(); if (!before) j.kinds.forEach(j::toggle); truth(j.clip!!.id).forEach(j::toggle); j.answer(); pass(300) }
            assertTrue("$checked, ${store.now().checked}", store.now().checked >= checked); j.close(); j.open(); var n = 0; while (store.now().figures()!!.open > 0 && n++ < 600) pass(Judging.AGAIN_MS); j.stop(); return store.now()
        }
        val plain = run(false).figures()!!; val all = run(true); val f = all.figures()!!; assertEquals(0, f.open)
        assertTrue("${all.list.count { it.near == null && !it.caught && all.told(it.clip) != null }} of them by chance", all.list.any { !it.caught && all.told(it.clip) != null })
        assertTrue("$plain, $f", kotlin.math.abs(plain.any.percent!! - f.any.percent!!) <= 12 && kotlin.math.abs(plain.none.percent!! - f.none.percent!!) <= 12)
    }

    /** While they come, the ones judged earlier are looked at as well: after an update that is every one of them. */
    @Test fun whileTheyComeTheOldOnesAreLookedAt() {
        val j = begin(); store.change { Judgements(List(5) { Judged("old$it", null, emptySet()) }).with((0 until 20).map { i -> hid("h$i") }) }
        j.open(); j.ready(); pass(10 * Judging.AGAIN_MS); assertEquals("h0", j.clip!!.id); until("not looked at") { store.now().list.none { it.saw == null } }; assertTrue(site.asked.isEmpty())
    }

    /** More of them than can be gone back to: the number of those that were answered goes on. */
    @Test fun theNumberOfThemGoesOn() {
        val n = Caught.MOST + 20; val many = (0 until n).fold(Judgements(listOf(Judged("z", null, emptySet())))) { k, i -> k.answered(hid("n$i"), if (i == 3) null else Told("n$i", 1, Saw.How.Hidden, "m", true, setOf(man))) }
        assertEquals(n - 1, many.checked); assertEquals(Caught.MOST, many.list.count { it.caught }); assertEquals(many.checked, Judgements.read(JSONObject(many.json().toString())).checked)
        val b = listOf("n50", "n3", "z", "x").fold(many.with(many.told("n50")!!.copy(kinds = setOf(woman)))) { l, c -> l.byChance(c, true, shown) }; assertEquals(n - 1, b.checked); assertEquals("as it was said last", Judged("n50", null, setOf(woman), words = true, saw = shown), b.list.first { it.clip == "n50" }); assertEquals(2, b.done); assertEquals(many.told.map { it.clip }.toSet(), b.told.map { it.clip }.toSet())
        assertEquals("0 of 600", many.copy(list = many.list.drop(1)).line()); assertEquals("1 of 600", many.line())
    }

    /** Kept with the answers; by other lines or another model it isn't asked about any more, but what was said stays. */
    @Test fun whatTheListsHadHiddenIsKept() {
        val f = File(tmp.root, "judged.json"); val store = JudgeStore(f) { it() }
        store.change { it.with(listOf(hid("a"), hid("b", JudgeKind.Toy, Saw.How.Blurred), hid("c"))).let { j -> j.answered(j.caught[0], Told("a", 5, Saw.How.Hidden, "m", false, emptySet())) } }
        val j = store.now(); assertEquals(j, JudgeStore(f) { it() }.now()); assertEquals(Judged("a", null, emptySet(), saw = hidden, caught = true), j.list.single())
        val o = JSONObject(f.readText()); for (w in listOf(JSONObject(o.toString()).put("lines", 1), JSONObject(o.toString()).put("model", "look-0"))) { val k = Judgements.read(w); assertTrue(k.caught.isEmpty()); assertEquals(j.list, k.list); assertEquals(j.told, k.told) }
        o.getJSONArray("caught").getJSONObject(0).put("by", "?"); assertEquals(listOf("c"), Judgements.read(o).caught.map { it.clip })
        // So many of those that were shown can be gone back to, and the file doesn't grow with them for ever.
        val many = (0 until Caught.MOST + 20).fold(Judgements(listOf(Judged("z", null, emptySet())))) { k, i -> k.answered(hid("n$i"), null) }; assertEquals(Caught.MOST, many.list.count { it.caught }); assertEquals("z", many.list.first().clip); assertEquals("n20", many.list[1].clip)
    }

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
        assertEquals(Share(100, 3, 7), f.none); assertEquals(3, f.none.percent); assertEquals("a toy is nothing to hide", f.none, Judgements(all.map { if (it.kinds?.isEmpty() == true) it.copy(kinds = setOf(JudgeKind.Toy)) else it }).figures()!!.none); assertEquals(10, f.none.withBlurred)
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
    private val LINES_ARE = "2 cc5ac5c5f43ec2f5"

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
        val asked = ArrayList<String>(); val again = ArrayList<String>(); var library = setOf<String>(); var gone = setOf<String>(); var fails = false; var broken = setOf<String>(); var denied = setOf<String>(); var away = setOf<String>(); var linesFail = false
        /** So many pages each list has; asked for more, it answers with an empty one, or refuses. */
        var pages = 100; var refuses = false
        /** So far the list goes on from one page to the next, when its clips go by their number in the list: 40, or less when new ones have come. */
        var moves = 0
        val eye = Eye()
        override suspend fun page(order: OnlineOrder, n: Int): List<Clip> {
            asked += "$order $n"; if (fails) throw java.net.UnknownHostException("x")
            if (n > pages && refuses) throw HttpException(400, "x")
            if (moves > 0) return (0 until 40).map { i -> clip("${order.api}${(n - 1) * moves + i}", "Hills") }
            return if (n > pages) emptyList() else (0 until 40).map { i -> clip("${order.api}$n-$i", if (i == 7) "Teen" else "Hills") }
        }
        override suspend fun clip(id: String): Clip? { again += id; if (fails || id in away) throw java.net.UnknownHostException("x"); if (id in broken) throw HttpException(500, "x"); if (id in denied) throw AuthException(403); return if (id in gone) null else clip(id, "Hills") }
        override suspend fun lines() = if (linesFail) throw java.io.IOException("x") else kindLines
        override fun looker() = eye
        override fun mine() = library
        override fun hidden(c: Clip) = c.id.endsWith("3")
        override fun failed(e: Exception) = "No internet connection."
        /** What the lists are told of those they had hidden or blurred. */
        val told = ArrayList<Pair<String, Set<JudgeKind>?>>()
        override fun said(c: Caught, thumb: String?, kinds: Set<JudgeKind>?, before: Set<JudgeKind>) { assertEquals("https://x.invalid/${c.clip}.jpg", thumb); told += c.clip to kinds; earlier = before }
        /** What was said before the last of them. */
        var earlier = emptySet<JudgeKind>()
    }
    /** One number a kind: its score. Most clips are clearly nothing. */
    private fun score(id: String): FloatArray = if (rare) FloatArray(8) { if (id.hashCode() % 11 == 0) 4f else -1f } else Random(id.hashCode()).let { r -> FloatArray(8) { r.nextFloat() * 6 - 2.6f } }
    /** One in eleven is clearly everything, and the others clearly nothing. */
    private var rare = false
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
