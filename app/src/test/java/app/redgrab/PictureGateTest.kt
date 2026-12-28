package app.redgrab

import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** The picture check ahead of the scroll, with a made-up eye and the looper's clock: a picture is one number, which is its score. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class PictureGateTest {
    private class Eye : Looker {
        val score = HashMap<String, Float>(); val films = HashMap<String, List<Float>>()
        /** Nobody answers until this is open. */
        var held: CompletableDeferred<Unit>? = null
        val asked = ArrayList<String>(); val filmed = ArrayList<String>()
        var atOnce = 0; var most = 0
        override suspend fun picture(c: Clip): FloatArray? {
            asked += c.id; atOnce++; most = maxOf(most, atOnce)
            try { held?.await() } finally { atOnce-- }
            return score.getOrDefault(c.id, 0f).takeIf { !it.isNaN() }?.let { floatArrayOf(it) }
        }
        override suspend fun moments(c: Clip): List<FloatArray> { filmed += c.id; return films[c.id].orEmpty().map { floatArrayOf(it) } }
        override suspend fun sentence(s: String): FloatArray? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val eye = Eye()
    private val gone = LinkedHashMap<String, Why>()
    private var items = (0 until 100).map { clip("c$it") }
    private val gate: PictureGate = PictureGate(scope, { eye }) { gone += it; items = items.filter { c -> c.id !in it }; look() }
    private var visible = listOf<String>(); private var open = listOf<String>(); private var exempt = setOf<String>(); private var picks = listOf<Clip>()

    private fun clip(id: String, tags: List<String> = emptyList(), labels: List<String> = emptyList()) = Clip(id = id, hd = null, sd = null, thumb = "https://x.invalid/$id.jpg", duration = 5.0, width = 9, height = 16,
        hasAudio = false, user = "", created = 0, sources = emptySet(), tags = tags, sexuality = labels)
    private fun look() { gate.look(PictureGate.View(items, picks, visible, open, exempt)) }
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun line(concept: String = DislikeWords.BLACK_MAN, wrong: List<String> = emptyList(), w: Float = 1f) =
        KindLine(Dislike(Disliked.Kind(DislikeWords.of(concept)), 1, wrong = wrong.map { Example(it, 1) }), LookLine(floatArrayOf(w), 0f, Cuts(1f, 2f, 3f, 2f, 3f)))
    private fun begin(vararg l: KindLine, seen: List<String> = emptyList()) { visible = seen; look(); gate.judgeBy(l.toList(), emptySet()); if (visible.isEmpty()) visible = listOf("c0", "c1", "c2"); look() }
    private fun of(id: String) = gate.check(id).let { when (it) { ClipCheck.Waiting -> "waiting"; ClipCheck.Fine -> "fine"; is ClipCheck.Doubtful -> "doubt: ${it.why.text}"; is ClipCheck.Hidden -> "hidden: ${it.why.text}" } }

    @After fun end() = scope.cancel()

    @Test fun withoutDescriptionsNothingIsLookedAt() {
        look(); gate.expect(items); gate.judgeBy(emptyList(), emptySet()); pass(5_000)
        assertFalse(gate.on); assertEquals("fine", of("c0")); assertTrue(eye.asked.isEmpty())
    }

    @Test fun clearOnesGoDoubtfulOnesAreMarkedTheRestIsShown() {
        eye.score += mapOf("c1" to 5f, "c4" to 1.5f, "c5" to 1.5f, "c6" to 2.5f, "c7" to 9f, "c8" to 1.5f)
        eye.films += mapOf("c4" to listOf(0f, 0f, 0f), "c5" to listOf(3.1f, 0f, 2f), "c8" to listOf(6f, 6f, 0f)) // c6: a picture post
        begin(line())
        pass(1_000)
        assertEquals(setOf("c1", "c7", "c8"), gone.keys); assertEquals(Why(Why.Kind.Picture, "Black men", "kind:black man"), gone["c7"])
        assertEquals(listOf("fine", "fine", "doubt: Black men", "doubt: Black men"), listOf("c0", "c4", "c5", "c6").map(::of))
        assertEquals(setOf("c4", "c5", "c6", "c8"), eye.filmed.toSet())
        // Forty ahead of what is on screen and no further, three at a time, each once.
        assertTrue("${eye.asked.size}", eye.asked.distinct().size in 40..48); assertTrue("c60" !in eye.asked); assertTrue(eye.most <= 5)
        assertEquals("waiting", of("c60")); assertTrue(gate.passed("c5") && !gate.passed("c0") && !gate.passed("c60"))
        val before = eye.asked.size; look(); pass(100); assertEquals("nothing is asked twice", before, eye.asked.size)
        visible = listOf("c30", "c31"); look(); pass(500); assertEquals("fine", of("c60"))
    }

    @Test fun atMostThreeAtOnceAndWhatIsOnScreenFirst() {
        eye.held = CompletableDeferred(); open = listOf("c20", "c21")
        begin(line(), seen = emptyList())
        assertEquals(listOf("c20", "c21", "c0"), eye.asked.takeLast(3)); assertEquals(3, eye.atOnce)
    }

    @Test fun nobodyWaitsLongerThanThreeSeconds() {
        eye.score += mapOf("c0" to 5f, "c1" to 1.5f, "c9" to 5f); eye.held = CompletableDeferred()
        begin(line())
        assertEquals("waiting", of("c0")); pass(2_900); assertEquals("waiting", of("c0")); pass(200)
        assertEquals(listOf("fine", "fine", "waiting"), listOf("c0", "c1", "c9").map(::of))
        // The answer comes later: what is on screen is shut, not pulled away; what is further down goes.
        eye.held!!.complete(Unit); eye.held = null; pass(1_000)
        assertEquals("hidden: Black men", of("c0")); assertEquals("fine", of("c1"))
        assertEquals(setOf("c9"), gone.keys)
        assertTrue(gate.passed("c0"))
    }

    @Test fun whatIsAboveTheScreenStaysWhereItIs() {
        eye.score += mapOf("c2" to 5f, "c3" to 5f, "c50" to 5f); eye.held = CompletableDeferred()
        begin(line()); visible = listOf("c40", "c41"); look()
        eye.held!!.complete(Unit); eye.held = null; pass(1_000)
        // (The first three had been asked for before the list was scrolled on.)
        assertEquals("hidden: Black men", of("c2")); assertEquals(setOf("c50"), gone.keys)
        // Come back to: plain until it is looked at, then gone.
        visible = listOf("c2", "c3", "c4"); look(); pass(1_000); assertTrue("c3" in gone)
    }

    /** Judged ahead of the scroll and passed before the list closes up: taken out then, it would move the clips on screen. */
    @Test fun whatTheScrollOvertakesStaysInTheList() {
        eye.score += mapOf("c5" to 5f, "c9" to 5f)
        begin(line()); assertTrue("c5" in eye.asked && gone.isEmpty())
        visible = listOf("c6", "c7"); look(); pass(1_000)
        assertEquals(setOf("c9"), gone.keys); assertEquals("hidden: Black men", of("c5"))
    }

    @Test fun theOpenClipIsShutNotTaken() {
        eye.score += mapOf("c5" to 5f, "c6" to 5f)
        open = listOf("c5", "c6", "c7"); begin(line()); pass(1_000)
        assertEquals("hidden: Black men", of("c5")); assertEquals(setOf("c6"), gone.keys)
    }

    @Test fun switchedOnUnderAListWhatWasSeenStaysUntilItIsKnown() {
        eye.held = CompletableDeferred(); eye.score += mapOf("c1" to 1.5f, "c3" to 5f, "c4" to 5f)
        begin(line(), seen = listOf("c2", "c3"))
        assertEquals(listOf("fine", "fine", "fine", "waiting"), listOf("c0", "c2", "c3", "c4").map(::of))
        eye.held!!.complete(Unit); eye.held = null; pass(1_000)
        assertEquals("hidden: Black men", of("c3")); assertEquals(setOf("c4"), gone.keys)
        // Learned something: judged again, nothing goes plain for it.
        gate.judgeBy(listOf(line(wrong = listOf("c3"))), emptySet()); assertEquals("fine", of("c3"))
        // Switched off: everything as it is without.
        gate.judgeBy(emptyList(), emptySet()); assertFalse(gate.on); assertEquals("fine", of("c3"))
    }

    @Test fun noAnswerIsNotAnAnswer() {
        eye.score += mapOf("c0" to Float.NaN)
        begin(line()); pass(1_000); assertEquals("waiting", of("c0")); pass(2_500); assertEquals("fine", of("c0"))
        // Asked again after a while: then it can be told.
        eye.score["c0"] = 1.2f; eye.films["c0"] = listOf(4f, 1f, 1f); pass(31_000); assertEquals("doubt: Black men", of("c0"))
        // Never an answer: given up on after three times.
        eye.score["c1"] = Float.NaN; gate.reset(); eye.asked.clear(); gate.expect(items); look(); pass(300_000)
        assertEquals(3, eye.asked.count { it == "c1" }); assertEquals("fine", of("c1"))
    }

    @Test fun aListOpenedForItAndTheClipsAfterIt() {
        eye.score += mapOf("c0" to 5f, "p1" to 5f); items = items.take(5); picks = listOf(clip("p0"), clip("p1")); exempt = setOf("kind:black man")
        begin(line()); pass(1_000)
        assertEquals("fine", of("c0")); assertEquals(setOf("p1"), gone.keys)
        assertFalse("what the list is exempt from isn't even looked at", "c0" in eye.asked)
    }

    @Test fun shownAnywayStaysShown() {
        eye.score += mapOf("c0" to 2.5f)
        begin(line()); pass(500); assertEquals("doubt: Black men", of("c0"))
        gate.show("c0"); assertEquals("fine", of("c0"))
        gate.judgeBy(listOf(line(), line(DislikeWords.INTERRACIAL)), setOf("c0")); pass(1_000); assertEquals("fine", of("c0"))
    }

    /** Tapped to be shown while it is being judged anew: the answer to that doesn't shut it again. */
    @Test fun shownWhileItIsBeingLookedAtStaysShown() {
        eye.score += mapOf("c0" to 2.5f)
        begin(line()); pass(500); assertEquals("doubt: Black men", of("c0"))
        eye.held = CompletableDeferred(); gate.judgeBy(listOf(line()), emptySet()); assertTrue(eye.atOnce > 0)
        gate.show("c0"); eye.held!!.complete(Unit); eye.held = null; pass(1_000); assertEquals("fine", of("c0"))
        // The same for one that would go.
        eye.score["c1"] = 5f; eye.held = CompletableDeferred(); gate.reset(); gate.expect(items); look(); gate.show("c1"); eye.held!!.complete(Unit); eye.held = null; pass(1_000)
        assertEquals("fine", of("c1")); assertFalse("c1" in gone)
        // Listed again: what you had shown isn't plain first.
        gate.expect(listOf(items.first { it.id == "c1" }.also { gate.reset() })); assertEquals("fine", of("c1"))
    }

    /** A blur goes with the description it is there for, also where nobody is looking just now. */
    @Test fun aDescriptionSwitchedOffTakesItsBlurWithIt() {
        eye.score += mapOf("c1" to 2.5f); val other = line(DislikeWords.INTERRACIAL, w = .1f)
        begin(line(), other); pass(500); assertEquals("doubt: Black men", of("c1"))
        visible = listOf("c20", "c21"); look(); pass(500)
        gate.judgeBy(listOf(other), emptySet()); assertEquals("fine", of("c1")); assertFalse(gate.passed("c1"))
        // The one that stays keeps its blur until it has judged anew.
        gate.judgeBy(listOf(line(), other), emptySet()); visible = listOf("c0", "c1"); look(); pass(500); assertEquals("doubt: Black men", of("c1"))
        eye.held = CompletableDeferred(); gate.judgeBy(listOf(line()), emptySet()); assertEquals("doubt: Black men", of("c1"))
    }

    @Test fun anotherListForgetsWhatWasAskedFor() {
        eye.held = CompletableDeferred(); eye.score += mapOf("c0" to 5f, "c1" to 5f)
        begin(line()); gate.reset(); eye.held!!.complete(Unit); eye.held = null; items = listOf(clip("n0"), clip("n1")); gate.expect(items); visible = emptyList(); look(); pass(5_000)
        assertTrue(gone.isEmpty()); assertEquals("fine", of("n0")); assertEquals("fine", of("c0"))
    }

    @Test fun aClipWithoutAPictureIsNotWaitedFor() {
        items = listOf(clip("n0").copy(thumb = null), clip("n1")); eye.held = CompletableDeferred()
        begin(line()); gate.reset(); gate.expect(items); look()
        assertEquals("fine", of("n0")); assertEquals("waiting", of("n1")); assertFalse("n0" in eye.asked)
    }

    @Test fun scrollingThroughFiveHundredClipsCostsLittle() {
        val r = java.util.Random(1); fun v() = FloatArray(512) { r.nextFloat() - .5f }
        val seen = HashMap<String, FloatArray>(); items = (0 until 500).map { clip("c$it") }.onEach { seen[it.id] = v() }
        val quick = object : Looker {
            override suspend fun picture(c: Clip) = seen[c.id]
            override suspend fun moments(c: Clip) = emptyList<FloatArray>()
            override suspend fun sentence(s: String): FloatArray? = null
        }
        val g = PictureGate(scope, { quick }) {}
        val five = DislikeWords.MAIN.plus(DislikeWords.of(DislikeWords.BLACK_MAN).copy(text = "x")).map { KindLine(Dislike(Disliked.Kind(it), 1), LookLine(v(), 0f, Cuts(50f, 60f, 70f, 60f, 70f))) }
        val times = (1..6).map {
            g.reset(); g.expect(items); var t = System.nanoTime()
            g.look(PictureGate.View(items)); g.judgeBy(five, emptySet())
            for (i in 0 until 500 step 3) g.look(PictureGate.View(items, visible = (i until minOf(i + 12, 500)).map { n -> "c$n" }))
            val all = (System.nanoTime() - t) / 1e6; assertEquals(ClipCheck.Fine, g.check("c499"))
            t = System.nanoTime(); repeat(100) { g.look(PictureGate.View(items, visible = (240 until 252 + it % 2).map { n -> "c$n" })) }
            all to (System.nanoTime() - t) / 1e8
        }
        println("GATE TIME judging 500 clips by five descriptions while scrolling through them, without the model: first %.1f ms, then %.1f ms; a scroll step with nothing new %.3f ms".format(times[0].first, times.drop(2).map { it.first }.average(), times.drop(2).map { it.second }.average()))
        assertTrue(times.last().first < 2_000)
    }

    /** "Men only" is the one where a wrong guess hides what you want to see: words protect a clip there, and only there. */
    @Test fun aNamedWomanProtectsFromMenOnly() {
        val men = line(DislikeWords.MEN_ONLY); fun v(z: Float, c: Clip, m: List<Float>? = null) = men.judge(c, floatArrayOf(z), m?.map { floatArrayOf(it) })
        val her = clip("a", tags = listOf("Blowjob", "Wife")); val him = clip("b", tags = listOf("Solo Male"))
        assertEquals(Verdict.SURE, v(9f, him)); assertEquals(Verdict.DOUBT, v(9f, her)); assertEquals(Verdict.DOUBT, v(1.5f, her, listOf(9f, 9f))); assertEquals(Verdict.LOOK_AGAIN, v(1.5f, her)); assertEquals(Verdict.NO, v(0f, her))
        for (l in listOf("straight", "Lesbian")) { assertEquals(Verdict.NO, v(9f, her.copy(sexuality = listOf(l)))); assertEquals("no woman named: the label alone protects nothing", Verdict.SURE, v(9f, him.copy(sexuality = listOf(l)))) }
        assertEquals(Verdict.SURE, line(DislikeWords.BLACK_MAN).judge(her, floatArrayOf(9f), null))
        assertEquals(Verdict.NO, line(wrong = listOf("b")).judge(him, floatArrayOf(9f), null))
        // One sure is enough; a doubt waits for what still has to be looked at again.
        val other = line(DislikeWords.BLACK_MAN, w = .2f)
        assertNull(KindLine.judge(listOf(men, other), her, floatArrayOf(5.5f), null))
        assertEquals("Men only", (KindLine.judge(listOf(men, other), her, floatArrayOf(5.5f), emptyList()) as ClipCheck.Doubtful).why.text)
        assertEquals("Black men", (KindLine.judge(listOf(men, other), her, floatArrayOf(20f), null) as ClipCheck.Hidden).why.text)
        assertEquals(ClipCheck.Fine, KindLine.judge(listOf(men, other), him, floatArrayOf(0f), null))
    }
}
