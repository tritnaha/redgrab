package app.redgrab

import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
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
        /** So many ms for each answer. */
        var slow = 0L; var slowFilms = 0L; val late = HashMap<String, Long>()
        override suspend fun picture(c: Clip): FloatArray? {
            asked += c.id; atOnce++; most = maxOf(most, atOnce)
            try { held?.await(); (slow + (late[c.id] ?: 0)).let { if (it > 0) delay(it) } } finally { atOnce-- }
            return score.getOrDefault(c.id, 0f).takeIf { !it.isNaN() }?.let { floatArrayOf(it) }
        }
        override suspend fun moments(c: Clip) = moments(c) { false }
        /** How many moments of each were looked at. */
        val taken = HashMap<String, Int>()
        /** Videos that can't be had now. */
        val away = HashSet<String>()
        override suspend fun moments(c: Clip, enough: (List<FloatArray>) -> Boolean): List<FloatArray>? {
            filmed += c.id; if (slowFilms > 0) delay(slowFilms); if (c.id in away) return null
            val out = ArrayList<FloatArray>(); for (z in films[c.id].orEmpty()) { out += floatArrayOf(z); if (enough(out)) break }
            taken[c.id] = out.size; return out
        }
        override suspend fun sentence(s: String): FloatArray? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val eye = Eye()
    private val gone = LinkedHashMap<String, Why>()
    private var items = (0 until 100).map { clip("c$it") }
    private val pace = LookPace()
    private val gate: PictureGate = PictureGate(scope, { eye }, pace = pace) { gone += it; items = items.filter { c -> c.id !in it }; look() }
    private var visible = listOf<String>(); private var open = listOf<String>(); private var exempt = setOf<String>(); private var picks = listOf<Clip>(); private var drawn = true; private var scrolled = true

    private fun clip(id: String, tags: List<String> = emptyList(), labels: List<String> = emptyList()) = Clip(id = id, hd = null, sd = null, thumb = "https://x.invalid/$id.jpg", duration = 5.0, width = 9, height = 16,
        hasAudio = false, user = "", created = 0, sources = emptySet(), tags = tags, sexuality = labels)
    private fun look() { gate.look(PictureGate.View(items, picks, visible, open.map { id -> items.firstOrNull { it.id == id } ?: clip(id) }, exempt, drawn, scrolled)) }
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

    /** A video is looked at until nothing more can come of it, by all descriptions together. */
    @Test fun aVideoIsLookedAtUntilTheClipIsSettled() {
        eye.score += listOf("c4", "c5", "c6", "c7", "c8", "c9").associateWith { 1.5f }
        eye.films += mapOf("c4" to listOf(5f, 0f, 0f), "c5" to listOf(0f, 0f, 0f), "c6" to listOf(2f, 0f, 9f), "c7" to listOf(1.5f, 1f, 1.6f), "c8" to listOf(.2f, 9f, 9f), "c9" to listOf(2.5f, 2.6f, 2.6f))
        // (These lines stop below "no" only: 1.)
        begin(line()); pass(3_000)
        assertEquals(mapOf("c4" to 1, "c5" to 1, "c6" to 3, "c7" to 3, "c8" to 1, "c9" to 3), eye.taken.toMap())
        assertEquals(setOf("c4", "c6"), gone.keys); assertEquals(listOf("fine", "fine", "fine", "doubt: Black men"), listOf("c5", "c7", "c8", "c9").map(::of))
    }

    /** "Men only", and its words name a woman: doubtful is the most it gets, and that it is after the first. Another description may still want the rest. */
    /** Too little to go by is no answer: the clip is shown when the rest was there and nothing was found, not before. */
    @Test fun aVideoThatCantBeHadNowOpensNothing() {
        eye.score["c0"] = 1.5f; eye.films["c0"] = listOf(1.6f, 5f, 5f); eye.score["c1"] = 1.5f; eye.films["c1"] = listOf(0f, 0f, 0f); eye.away += listOf("c0", "c1")
        begin(line()); pass(1_000); assertEquals(ClipCheck.NotChecked, gate.check("c0")); assertEquals(ClipCheck.NotChecked, gate.check("c1"))
        eye.away.clear(); pass(120_000)
        assertTrue("$gone ${of("c0")}", "c0" in gone || of("c0").startsWith("hidden")); assertEquals("fine", of("c1"))
    }

    @Test fun whatItsWordsProtectNeedsNoMoreThanADoubt() {
        items = items.map { if (it.id in setOf("c4", "c5")) clip(it.id, tags = listOf("Blonde", "Girlfriend")) else it }
        eye.score += mapOf("c4" to 2.5f, "c5" to 2.5f); eye.films += mapOf("c4" to listOf(2.2f, 9f, 9f), "c5" to listOf(1f, 1.2f, 9f))
        begin(line(DislikeWords.MEN_ONLY)); pass(3_000)
        assertEquals(mapOf("c4" to 1, "c5" to 3), eye.taken.toMap()); assertEquals(listOf("doubt: Men only", "doubt: Men only"), listOf("c4", "c5").map(::of)); assertTrue(gone.isEmpty())
        gate.judgeBy(listOf(line(DislikeWords.MEN_ONLY), line()), emptySet()); pass(3_000)
        assertEquals(mapOf("c4" to 2, "c5" to 3), eye.taken.toMap()); assertEquals(setOf("c4", "c5"), gone.keys)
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

    @Test fun nothingIsShownBeforeItWasLookedAtHoweverLongThatTakes() {
        eye.score += mapOf("c0" to 5f, "c1" to 1.5f, "c9" to 5f); eye.held = CompletableDeferred()
        begin(line())
        for (s in listOf(3L, 60L, 3_600L)) { pass(s * 1_000); assertEquals("after $s s", listOf("waiting", "waiting", "waiting"), listOf("c0", "c1", "c9").map(::of)) }
        assertEquals("asked once, not again and again", 3, eye.asked.size); assertFalse(gate.passed("c0"))
        // The answer comes: what is surely of that kind goes without ever having been there to see.
        eye.held!!.complete(Unit); eye.held = null; pass(1_000)
        assertEquals("fine", of("c1")); assertEquals(setOf("c0", "c9"), gone.keys)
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

    /** The video says so a while after the picture: by then the ones beside it are there to see. */
    @Test fun whatStandsBeforeClipsThatAreThereToSeeIsShutInItsPlace() {
        for (c in listOf("c1", "c5")) { eye.score[c] = 1.5f; eye.films[c] = listOf(6f, 6f, 6f) }; eye.score["c3"] = 5f
        eye.held = CompletableDeferred(); eye.slowFilms = 800; begin(line()); visible = (0..5).map { "c$it" }; look()
        eye.held!!.complete(Unit); eye.held = null; pass(600); assertEquals(setOf("c3"), gone.keys); assertEquals(listOf("fine", "waiting", "fine", "fine", "waiting"), listOf("c0", "c1", "c2", "c4", "c5").map(::of)); pass(2_000)
        // (Nothing on screen comes after the last one, and the third was known before any was shown.)
        assertEquals("hidden: Black men", of("c1")); assertEquals(setOf("c3", "c5"), gone.keys); assertEquals("fine", of("c4"))
    }

    @Test fun nothingIsShownWhileTheListIsAboutToCloseUp() {
        eye.score += mapOf("c0" to 5f); begin(line()); pass(100)
        assertEquals("shown now it would move in a moment", listOf("waiting", "waiting"), listOf("c1", "c2").map(::of)); assertTrue(gone.isEmpty())
        gate.show("c2"); assertEquals("fine", of("c2")); gate.unshow("c2")
        pass(1_000); assertEquals(setOf("c0"), gone.keys); assertEquals(listOf("fine", "fine"), listOf("c1", "c2").map(::of))
    }

    /** A preview that comes sooner than the one before it. It isn't waited for long, though. */
    @Test fun whatIsKnownSoonerThanTheOneBeforeItWaitsAMoment() {
        eye.score["c0"] = 5f; eye.late["c0"] = 200; eye.held = CompletableDeferred(); begin(line()); eye.held!!.complete(Unit); eye.held = null; pass(150); assertEquals(listOf("waiting", "waiting"), listOf("c1", "c2").map(::of))
        pass(600); assertEquals(setOf("c0"), gone.keys); assertEquals(listOf("fine", "fine"), listOf("c1", "c2").map(::of))
        eye.score["c60"] = 5f; eye.late["c60"] = 3_000; visible = listOf("c60", "c61", "c62"); look(); pass(300); assertEquals(listOf("waiting", "fine", "fine"), visible.map(::of))
        pass(4_000); assertEquals("hidden: Black men", of("c60"))
    }

    /** The same list loaded once more: what went from it is in it again, and what is in view is still told from before. */
    @Test fun whatIsTakenOutGoesAgainWhenTheListIsLoadedAgain() {
        val all = items; eye.score += mapOf("c1" to 5f, "c3" to 5f); begin(line()); pass(1_000); assertEquals(setOf("c1", "c3"), gone.keys)
        visible = listOf("c0", "c2", "c4"); look(); gone.clear()
        gate.reset(); items = all; gate.expect(items); look(); pass(100); visible = listOf("c0", "c1", "c2"); look(); pass(1_000)
        assertEquals(setOf("c1", "c3"), gone.keys); assertEquals(listOf("fine", "fine", "fine"), listOf("c0", "c2", "c4").map(::of))
    }

    @Test fun whatWaitsForTheListToCloseUpIsNotForgottenByANewDescription() {
        eye.score += mapOf("c0" to 5f); begin(line()); pass(100); gate.judgeBy(listOf(line(), line(DislikeWords.INTERRACIAL, w = .1f)), emptySet())
        assertEquals("waiting", of("c1")); pass(1_000); assertEquals(setOf("c0"), gone.keys); assertEquals(listOf("fine", "fine"), listOf("c1", "c2").map(::of))
        // Nor by a list that is left in the middle of it: the clip view goes on with its clip.
        eye.score += mapOf("c50" to 5f); eye.score += mapOf("c51" to 0f); visible = listOf("c50", "c51"); look(); gate.reset(keep = listOf("c51")); visible = emptyList(); open = listOf("c51"); look(); pass(1_000); assertEquals("fine", of("c51"))
    }

    /** The last clips of a list, known late: with fewer clips than places in view, the ones above would slide down to fill them. */
    @Test fun atTheEndOfAListNothingSlides() {
        items = (0 until 12).map { clip("c$it") }; eye.score += mapOf("c10" to 5f, "c11" to 5f); eye.late["c10"] = 2_000; eye.late["c11"] = 2_000
        begin(line(), seen = emptyList()); visible = (6..11).map { "c$it" }; look(); pass(500); assertEquals(listOf("fine", "waiting", "waiting"), listOf("c9", "c10", "c11").map(::of))
        pass(4_000); assertEquals(listOf("hidden: Black men", "hidden: Black men"), listOf("c10", "c11").map(::of)); assertTrue(gone.isEmpty())
        // One is left below, for the place of one of two: the first goes, the other stays.
        gate.reset(); items = (0 until 13).map { clip("c$it") }; gate.expect(items); look(); pass(500); pass(4_000); assertEquals(setOf("c10"), gone.keys); assertEquals("hidden: Black men", of("c11"))
        // At its top a list has nothing to slide down, and what nobody looks at may move.
        for (top in listOf(true, false)) { gone.clear(); gate.reset(); scrolled = !top; drawn = top; items = (0 until 12).map { clip("c$it") }; gate.expect(items); look(); pass(500); pass(4_000); assertEquals("at the top: $top", setOf("c10", "c11"), gone.keys) }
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
        // (What was scrolled past isn't on screen now: it is looked at before it is there again.)
        assertEquals(listOf("waiting", "fine", "fine", "waiting"), listOf("c0", "c2", "c3", "c4").map(::of))
        eye.held!!.complete(Unit); eye.held = null; pass(1_000)
        assertEquals("hidden: Black men", of("c3")); assertEquals(setOf("c4"), gone.keys)
        // Learned something: judged again, nothing goes plain for it.
        gate.judgeBy(listOf(line(wrong = listOf("c3"))), emptySet()); assertEquals("fine", of("c3"))
        // Switched off: everything as it is without.
        gate.judgeBy(emptyList(), emptySet()); assertFalse(gate.on); assertEquals("fine", of("c3"))
    }

    /** Switched on in Settings, with the list behind it: nobody is looking at what was in view, so it is looked at first as well. */
    @Test fun switchedOnFromAnotherScreenNothingIsThereToSeeOnTheWayBack() {
        eye.held = CompletableDeferred(); eye.score += mapOf("c1" to 5f); drawn = false
        begin(line(), seen = listOf("c0", "c1", "c2")); assertEquals(listOf("waiting", "waiting", "waiting"), listOf("c0", "c1", "c2").map(::of))
        // It is done while the other screen is still there, and what is clear leaves the list instead of being shut in its place.
        eye.held!!.complete(Unit); eye.held = null; pass(1_000); assertEquals(setOf("c1"), gone.keys); assertEquals(listOf("fine", "fine"), listOf("c0", "c2").map(::of))
        // A second one, the same way: the first says nothing about it.
        eye.held = CompletableDeferred(); gate.judgeBy(listOf(line(), line(DislikeWords.INTERRACIAL)), emptySet()); assertEquals(listOf("waiting", "waiting"), listOf("c0", "c2").map(::of))
        drawn = true; look(); assertEquals("waiting", of("c0")); eye.held!!.complete(Unit); eye.held = null; pass(1_000); assertEquals("fine", of("c0"))
    }

    /** Jumped past (the page pill), so never on screen; then another description. */
    @Test fun whatWasJumpedPastWasNeverSeen() {
        begin(line()); pass(1_000); visible = listOf("c80", "c81"); look(); pass(1_000); assertEquals("fine", of("c80"))
        eye.score["c30"] = 5f; eye.held = CompletableDeferred(); gate.judgeBy(listOf(line(), line(DislikeWords.INTERRACIAL, w = .1f)), emptySet())
        visible = listOf("c30", "c31"); look(); pass(1_000)
        assertEquals("never in view, never judged", listOf("waiting", "waiting"), listOf("c30", "c31").map(::of))
    }

    @Test fun withoutAnAnswerItSaysThatItWasntChecked() {
        for (c in listOf("c0", "c1", "c2", "c9", "c10")) eye.score[c] = Float.NaN
        begin(line()); pass(100); val five = listOf("c0", "c1", "c2", "c9", "c10")
        // At once, and in the way of a doubtful one: blurred, and passed over by a swipe. No description is told anything by showing it.
        assertEquals(List(5) { "doubt: Not checked" }, five.map(::of)); assertTrue(gate.passed("c0")); assertNull(gate.check("c0").why!!.rule); assertEquals("fine", of("c3"))
        // Asked again after a while, and then it can be told: what is in view is shut or shown, what is further down goes or is shown.
        eye.score += mapOf("c0" to 1.2f, "c1" to 5f, "c2" to 0f, "c9" to 5f, "c10" to 0f); eye.films["c0"] = listOf(4f, 1f, 1f)
        pass(29_000); assertEquals("doubt: Not checked", of("c0")); pass(2_000)
        assertEquals(listOf("doubt: Black men", "hidden: Black men", "fine", "fine"), listOf("c0", "c1", "c2", "c10").map(::of)); assertEquals(setOf("c9"), gone.keys)
    }

    @Test fun afterTheLastTryItStaysNotChecked() {
        eye.score["c1"] = Float.NaN
        begin(line()); pass(3_600_000); assertEquals(3, eye.asked.count { it == "c1" }); assertEquals("doubt: Not checked", of("c1"))
        // Shown when you ask for it, whatever comes of another look.
        gate.show("c1"); assertEquals("fine", of("c1")); eye.score["c1"] = 5f; gate.judgeBy(listOf(line(), line(DislikeWords.INTERRACIAL)), setOf("c1")); pass(1_000); assertEquals("fine", of("c1"))
    }

    /** What a new, a changed or a deleted description does to them: none of it makes one that nobody looked at a clip that was. */
    @Test fun notCheckedStaysThatUntilItIsLookedAt() {
        eye.score += mapOf("c0" to Float.NaN, "c1" to Float.NaN); val other = line(DislikeWords.INTERRACIAL, w = .1f)
        begin(line()); pass(100_000); assertEquals(3, eye.asked.count { it == "c0" })
        // Another description, one of them deleted, one that learned: each asks anew, and until there is an answer nothing changes.
        for (l in listOf(listOf(line(), other), listOf(other), listOf(line(DislikeWords.INTERRACIAL, w = .2f)))) {
            eye.asked.clear(); gate.judgeBy(l, emptySet()); pass(100); assertEquals("doubt: Not checked", of("c0")); assertEquals(1, eye.asked.count { it == "c0" })
        }
        eye.score["c0"] = 0f; pass(31_000); assertEquals("fine", of("c0")); assertEquals("doubt: Not checked", of("c1"))
        // Without any description there is nothing to check.
        gate.judgeBy(emptyList(), emptySet()); assertEquals("fine", of("c1"))
    }

    /** Passed by one description isn't passed by the next: what is still to come waits for it, what has been on screen stays. */
    @Test fun aSecondDescriptionLetsNothingByUnlookedAt() {
        eye.score += mapOf("c2" to 1.5f, "c20" to 1.5f); val none = line(w = .1f); val some = line(DislikeWords.INTERRACIAL, w = 4f)
        begin(none); pass(1_000); assertEquals(listOf("fine", "fine"), listOf("c2", "c20").map(::of))
        eye.held = CompletableDeferred(); gate.judgeBy(listOf(none, some), emptySet())
        assertEquals(listOf("fine", "waiting", "waiting"), listOf("c2", "c3", "c20").map(::of))
        eye.held!!.complete(Unit); eye.held = null; pass(1_000); assertEquals("hidden: Interracial", of("c2")); assertTrue("c20" in gone)
        // The same ones with nothing learned, or one less: what they let by isn't plain again for that.
        assertEquals("fine", of("c21")); eye.held = CompletableDeferred()
        for (l in listOf(listOf(none, some), listOf(some))) { gate.judgeBy(l, emptySet()); assertEquals("fine", of("c21")) }
    }

    /** Hundreds of tiles go by while three looks hang: the ones that are on screen in the end don't wait for those. */
    @Test fun aLongScrollOverASlowNetworkLooksAtWhereItEnds() {
        items = (0 until 600).map { clip("c$it") }; eye.held = CompletableDeferred(); begin(line())
        for (i in 0 until 500 step 3) { visible = (i..i + 11).map { "c$it" }; look(); pass(16); assertTrue(visible.all { of(it) == "waiting" }) }
        assertTrue("asked for ${eye.asked.size} on the way", eye.asked.size <= 3 + 3 * 4)
        pass(1_100); assertEquals(visible.take(3), eye.asked.takeLast(3)); assertEquals("the ones left behind are let go of", 3, eye.atOnce)
        eye.held!!.complete(Unit); eye.held = null; pass(1_000)
        assertTrue(visible.all { of(it) == "fine" }); assertEquals("waiting", of("c100"))
        // Come back to: looked at then.
        visible = listOf("c100", "c101"); look(); pass(100); assertEquals("fine", of("c100"))
    }

    /** Nothing comes at all: each says so when its own look has failed, three at a time, and none is shown. */
    @Test fun aDeadNetworkShowsNothing() {
        eye.slow = 15_000; for (c in items) eye.score[c.id] = Float.NaN
        begin(line()); visible = (0..11).map { "c$it" }; look()
        // (Each once before any of them a second time.)
        for (s in 1..200) { pass(1_000); assertTrue("after $s s", visible.none { of(it) == "fine" }); if (s >= 61) assertTrue("after $s s", visible.all { of(it) == "doubt: Not checked" }) }
        assertTrue(gone.isEmpty())
        // The network is back: what is on screen is told apart after all.
        eye.slow = 0; eye.score.clear(); gate.reset(); gate.expect(items); look(); pass(100); assertTrue(visible.all { of(it) == "fine" })
    }

    /** The clip view: the next one is neither skipped nor shown while it is looked at, also when the list has lost it meanwhile. */
    @Test fun theOpenClipIsLookedAtWhereverItIsFrom() {
        eye.score += mapOf("x0" to 0f, "x1" to 5f, "x2" to 1.5f); eye.films["x2"] = listOf(2.5f, 2.5f, 2.5f); eye.held = CompletableDeferred()
        begin(line(), seen = listOf("c0")); open = listOf("x0", "x1", "x2"); look()
        assertEquals(List(3) { "waiting" }, open.map(::of)); assertTrue(open.none(gate::passed))
        eye.held!!.complete(Unit); eye.held = null; pass(1_000)
        assertEquals(listOf("fine", "hidden: Black men", "doubt: Black men"), open.map(::of)); assertTrue("not in the list, so not taken out of it", gone.isEmpty())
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
        // (What the other one makes of it isn't known: it is a plain tile until somebody comes back to it.)
        gate.judgeBy(listOf(other), emptySet()); assertEquals("waiting", of("c1")); assertFalse(gate.passed("c1"))
        visible = listOf("c0", "c1"); look(); pass(500); assertEquals("fine", of("c1"))
        // The one that stays keeps its blur until it has judged anew.
        gate.judgeBy(listOf(line(), other), emptySet()); visible = listOf("c0", "c1"); look(); pass(500); assertEquals("doubt: Black men", of("c1"))
        eye.held = CompletableDeferred(); gate.judgeBy(listOf(line()), emptySet()); assertEquals("doubt: Black men", of("c1"))
    }

    /** Called wrong, and that taken back or forgotten: nobody has looked at it by these lines, which are the same as before. Only what is openly on screen stays until then. */
    @Test fun whatIsNoLongerCalledWrongIsShutUntilItIsLookedAt() {
        eye.score += mapOf("c0" to 5f, "c20" to 5f, "c30" to 5f); val one = line(); visible = listOf("c0", "c2"); look(); gate.judgeBy(listOf(one), setOf("c0", "c20", "c30")); look(); pass(1_000)
        assertEquals(listOf("fine", "fine", "fine"), listOf("c0", "c20", "c30").map(::of)); assertTrue(gone.isEmpty())
        eye.held = CompletableDeferred(); gate.judgeBy(listOf(one), setOf("c30")); assertEquals(listOf("fine", "waiting", "fine"), listOf("c0", "c20", "c30").map(::of)); assertEquals("nothing else is shut", "fine", of("c2"))
        eye.held!!.complete(Unit); eye.held = null; pass(2_000); assertTrue("c20" in gone); assertEquals("hidden: Black men", of("c0")); assertEquals("fine", of("c30"))
        // With Settings over the list, nothing is on screen.
        val k = eye.score.keys.toList(); gone.clear(); items = (0 until 100).map { clip("d$it") }; eye.score.clear(); eye.score["d0"] = 5f; check(k.isNotEmpty())
        gate.reset(); gate.judgeBy(listOf(one), setOf("d0")); gate.expect(items); visible = listOf("d0"); look(); pass(1_000); assertEquals("fine", of("d0")); drawn = false; look(); eye.held = CompletableDeferred(); gate.judgeBy(listOf(one), emptySet()); assertEquals("waiting", of("d0"))
    }

    /** What to judge by is being worked out anew: nothing is looked at, or settled by how it was, until it is there. */
    @Test fun nothingIsSettledWhileItIsHeld() {
        eye.score["c5"] = 5f; begin(line()); pass(500); gate.hold(); val n = eye.asked.size; items = listOf(clip("n0"), clip("n1")); eye.score["n1"] = 2.5f; gate.expect(items); visible = listOf("n0", "n1"); look(); pass(5_000)
        assertEquals("looked at by the old lines", n, eye.asked.size); assertEquals(listOf("waiting", "waiting"), listOf("n0", "n1").map(::of))
        gate.judgeBy(listOf(line()), emptySet()); pass(1_000); assertEquals(listOf("fine", "doubt: Black men"), listOf("n0", "n1").map(::of))
    }

    @Test fun anotherListForgetsWhatWasAskedFor() {
        eye.held = CompletableDeferred(); eye.score += mapOf("c0" to 5f, "c1" to 5f)
        begin(line()); gate.reset(); eye.held!!.complete(Unit); eye.held = null; items = listOf(clip("n0"), clip("n1")); gate.expect(items); visible = emptyList(); look(); pass(5_000)
        assertTrue(gone.isEmpty()); assertEquals("fine", of("n0")); assertEquals("fine", of("c0"))
    }

    /** Without a preview there is nothing to look at; unless what the clip says of itself is answer enough, or its site still names one. */
    @Test fun aClipWithoutAPreviewCantBeChecked() {
        val her = listOf("Wife"); val straight = listOf("Straight")
        items = listOf(clip("n0").copy(thumb = null), clip("n1"), clip("n2", her, straight).copy(thumb = null), clip("n3", her).copy(thumb = null), clip("n4", her, straight)); eye.score["n0"] = 5f
        begin(line(DislikeWords.MEN_ONLY)); visible = items.map { it.id }; look(); pass(100)
        assertEquals(listOf("doubt: Not checked", "fine", "fine", "doubt: Not checked", "fine"), items.map { of(it.id) }); assertEquals("only what a look can say something of", listOf("n1"), eye.asked)
        // For another description that says nothing. (What was there to see before stays; opened anew it isn't.)
        gate.judgeBy(listOf(line(DislikeWords.MEN_ONLY), line()), emptySet()); pass(100); assertEquals("fine", of("n2")); assertTrue("n4" in eye.asked)
        gate.reset(); gate.expect(items); look(); pass(100); assertEquals("doubt: Not checked", of("n2")); assertEquals("fine", of("n4"))
        items = items.map { if (it.id == "n0") clip("n0") else it }; look(); pass(100); assertEquals("hidden: Men only", of("n0"))
    }

    /** Counts and times: what came from memory says nothing about how fast this is. */
    @Test fun howLongAClipTakesIsNoted() {
        eye.slow = 200; items = items.take(4); eye.score["c1"] = Float.NaN; eye.score["c3"] = 1.5f
        begin(line()); pass(1_000)
        assertEquals("0 clips looked at, 0 videos, 1 in vain, a clip 200 ms (slowest 400 ms)", pace.line())
        eye.slow = 0; gate.judgeBy(listOf(line(), line(DislikeWords.INTERRACIAL)), emptySet()); pass(1_000)
        assertEquals("0 clips looked at, 0 videos, 2 in vain, a clip 200 ms (slowest 400 ms)", pace.line())
    }

    /** Judged by a description that is switched off before the list closes up: it stays, and isn't there to see until the others have had their look at it. */
    @Test fun whatStaysAfterAllIsLookedAtAnew() {
        eye.score += mapOf("c5" to 5f); var left = emptyMap<String, Why>(); val g = PictureGate(scope, { eye }) { left = it }
        g.look(PictureGate.View(items)); g.judgeBy(listOf(line()), emptySet()); g.look(PictureGate.View(items, visible = listOf("c0", "c1"))); pass(1_000); assertEquals(setOf("c5"), left.keys)
        assertEquals("nobody took it out, and it is shown", ClipCheck.Waiting, g.check("c5"))
        eye.score["c5"] = 0f; g.look(PictureGate.View(items, visible = listOf("c4", "c5"))); pass(100); assertEquals(ClipCheck.Fine, g.check("c5"))
    }

    /** The two clocks of the phone don't tick at the same moment: a look put off for 30 s must not be a millisecond early, and then never be. */
    @Test fun aLookPutOffIsTakenWhateverTheClocksSay() {
        var behind = 0L; eye.score["c0"] = Float.NaN
        val g = PictureGate(scope, { eye }, now = { android.os.SystemClock.elapsedRealtime() - behind }) {}; g.look(PictureGate.View(items.take(1))); g.judgeBy(listOf(line()), emptySet()); pass(100); assertEquals(ClipCheck.NotChecked, g.check("c0"))
        behind = 1; eye.score["c0"] = 0f; pass(31_000); assertEquals(ClipCheck.Fine, g.check("c0"))
    }

    /** As on a phone: three previews and two videos loaded at once, the model takes one picture at a time ([look] ms), and what was seen is remembered. */
    private inner class Phone(val look: Long, val load: Long, val video: Long, val film: Set<String>, val sure: Set<String> = emptySet(), val broken: Set<String> = emptySet(), val hangs: Set<String> = emptySet()) : Looker {
        private val turn = Mutex(); private val loads = Semaphore(3); private val reads = Semaphore(2)
        private val stills = HashMap<String, FloatArray>(); private val films = HashMap<String, List<FloatArray>>(); val looks = ArrayList<String>()
        private suspend fun model(c: Clip) = turn.withLock { delay(look); looks += c.id }
        override suspend fun picture(c: Clip): FloatArray? = stills[c.id] ?: loads.withPermit {
            delay(if (c.id in hangs) 15_000 else load); if (c.id in hangs || c.id in broken) return@withPermit null
            model(c); floatArrayOf(if (c.id in sure) 5f else if (c.id in film) 1.5f else 0f).also { stills[c.id] = it } }
        override suspend fun moments(c: Clip): List<FloatArray> = films[c.id] ?: reads.withPermit { delay(video); repeat(3) { model(c) }; List(3) { floatArrayOf(0f) }.also { films[c.id] = it } }
        override suspend fun sentence(s: String): FloatArray? = null
    }

    /** What is there to see doesn't wait for what comes later: that has its turn when there is nothing else to load, one at a time. */
    @Test fun whatIsOnScreenDoesntWaitForWhatComesLater() {
        val phone = Phone(300, 200, 1_000, film = setOf("c1", "c4", "c7", "c10", "c20")); val g = PictureGate(scope, { phone }) {}
        val seen = (0..11).map { "c$it" }; g.expect(items); g.judgeBy(listOf(line()), emptySet()); g.look(PictureGate.View(items, visible = seen))
        var ms = 0; while (seen.any { g.check(it) == ClipCheck.Waiting }) { pass(100); ms += 100; check(ms < 60_000) }
        // 24 looks at them, 7.2 s; what comes later is looked at once they are done.
        val between = phone.looks.count { it !in seen }; assertTrue("$between looks at others", between <= 6); assertTrue("$ms ms", ms < 10_500)
        pass(20_000); assertEquals(ClipCheck.Fine, g.check("c40"))
    }

    /** Three hundred clips read a screen at a time and then rushed through; a third need their video, some have no picture to look at. Not one is there to see without a verdict, and none waits for ever. */
    @Test fun threeHundredClipsOnAnOrdinaryPhone() {
        fun through(name: String, screen: Int, look: Long, load: Long, video: Long, first: Double, most: Double) {
            items = (0 until 300).map { clip("c$it") }; val ids = items.map { it.id }.shuffled(java.util.Random(7)); val pace = LookPace(); var at = 0; var gone = 0
            val phone = Phone(look, load, video, film = ids.subList(27, 127).toSet(), sure = ids.subList(127, 157).toSet(), broken = ids.subList(0, 24).toSet(), hangs = ids.subList(24, 27).toSet())
            fun seen() = items.subList(minOf(at, items.size), minOf(at + screen, items.size)).map { it.id }
            lateinit var g: PictureGate; fun see() = g.look(PictureGate.View(items, visible = seen()))
            g = PictureGate(scope, { phone }, pace = pace) { gone += it.size; items = items.filter { c -> c.id !in it }; see() }
            g.expect(items); g.judgeBy(listOf(line()), emptySet())
            val since = HashMap<String, Long>(); val waits = ArrayList<Long>(); val early = HashSet<String>(); var t = 0L
            fun step(ms: Long) { see(); for (i in 0 until ms step 50) { pass(50); t += 50; val now = seen(); since.keys.retainAll(now.toSet())
                for (id in now) when (g.check(id)) { ClipCheck.Waiting -> since.getOrPut(id) { t }; else -> { since.remove(id)?.let { waits += t - it }; if (g.check(id) == ClipCheck.Fine && !g.judged(id)) early += id } } } }
            fun settled(): Double { val from = t; step(50); while (seen().any { g.check(it) == ClipCheck.Waiting }) { step(50); check(t - from < 120_000) { "$name: still waiting after two minutes" } }; return (t - from) / 1e3 }
            val times = arrayListOf(settled()); repeat(6) { step(4_000); repeat(screen / 2) { at += 3; step(50) }; times += settled() }; repeat(33) { at += 3; step(50) }; val rushed = settled()
            waits.sort(); println("GATE TIME 300 clips, $name: first screen settled after %.1f s, the next ones ${times.drop(1).joinToString { "%.1f".format(it) }} s, after a rush through a hundred %.1f s; a tile there to see waits %.1f s in the middle, %.1f s at most; $gone taken out, ${phone.looks.size} looks; ${pace.line()}"
                .format(times[0], rushed, waits[waits.size / 2] / 1e3, waits.last() / 1e3))
            assertTrue("$name: $early", early.isEmpty()); assertTrue("$name: $times", times[0] <= first && (times + rushed).max() <= most); g.stop()
        }
        through("12 on screen, 0.3 s a look", 12, 300, 400, 1_000, 10.0, 20.0)
        through("12 on screen, 0.1 s a look", 12, 100, 300, 800, 5.0, 16.0)
        through("35 on screen, 0.3 s a look", 35, 300, 400, 1_000, 30.0, 40.0)
        through("12 on screen, 0.3 s a look, slow network", 12, 300, 1_500, 3_000, 20.0, 25.0)
    }

    /** The time a clip took is the time it was looked at: not how long its video waited for the scroll to come near, nor how long the app was away. */
    @Test fun whatAClipWaitedForIsNoTime() {
        eye.slow = 200; eye.score["c30"] = 1.5f; begin(line()); pass(600_000); assertEquals("waiting", of("c30")); assertEquals(43, eye.asked.size)
        visible = listOf("c20", "c21"); look(); pass(5_000); assertEquals("fine", of("c30"))
        assertTrue(pace.line(), pace.line()!!.endsWith("a clip 200 ms (slowest 400 ms)"))
    }

    /** Three tries, and the connection comes back after the last: another three, and what is known stays known. */
    @Test fun askedAgainWhenThereIsAConnection() {
        for (c in items) eye.score[c.id] = Float.NaN; eye.score["c0"] = 0f; begin(line()); pass(600_000); assertEquals(listOf("fine", "doubt: Not checked"), listOf("c0", "c1").map(::of))
        eye.score.clear(); eye.score["c2"] = 5f; pass(600_000); assertEquals("doubt: Not checked", of("c1")); val before = eye.asked.count { it == "c0" }
        gate.again(); pass(1_000); assertEquals(listOf("fine", "hidden: Black men", "fine"), listOf("c1", "c2", "c10").map(::of)); assertEquals(before, eye.asked.count { it == "c0" })
    }

    /** Another list under the clip view: what is open there, and what lies before and after it, is what it was, and looked at anew. */
    @Test fun anotherListKeepsWhatTheClipViewShows() {
        eye.score["c4"] = 1.5f; eye.films["c4"] = listOf(2.5f, 2.5f, 2.5f); begin(line()); visible = listOf("c4", "c5"); look(); pass(1_000); assertEquals("doubt: Black men", of("c4"))
        eye.held = CompletableDeferred(); gate.reset(keep = listOf("c4", "c5", "c90")); items = listOf(clip("n0")); gate.expect(items); open = listOf("c5"); visible = emptyList(); look()
        assertEquals(listOf("doubt: Black men", "fine", "waiting", "waiting"), listOf("c4", "c5", "c90", "n0").map(::of)); assertTrue("c5" in eye.asked)
        eye.held!!.complete(Unit); eye.held = null
    }

    /** Out of the list for a tag, say, while another description came: what was said of it before that says nothing now. */
    @Test fun whatWasOutOfTheListComesBackShut() {
        begin(line()); pass(1_000); assertEquals("fine", of("c5")); val all = items
        items = all.filter { it.id != "c5" }; look(); eye.score["c5"] = 5f; eye.held = CompletableDeferred(); gate.judgeBy(listOf(line(), line(DislikeWords.INTERRACIAL)), emptySet())
        items = all; gate.expect(items); look(); assertEquals(listOf("waiting", "fine"), listOf("c5", "c1").map(::of))
        eye.held!!.complete(Unit); eye.held = null; pass(1_000); assertTrue("c5" in gone)
    }

    /** Judged at the very moment the list was without it: it was never on screen, so it isn't there blurred when it comes back. */
    @Test fun whatWasJudgedOutOfTheListIsNotBackInIt() {
        eye.score["c2"] = 5f; eye.held = CompletableDeferred(); begin(line()); val all = items; assertTrue("c2" in eye.asked)
        items = all.filter { it.id != "c2" }; visible = listOf("c0", "c1"); look(); eye.held!!.complete(Unit); eye.held = null; pass(1_000)
        items = all; gate.expect(items); look(); assertEquals("waiting", of("c2")); pass(1_000); assertTrue("c2" in gone && "c2" !in items.map { it.id })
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
