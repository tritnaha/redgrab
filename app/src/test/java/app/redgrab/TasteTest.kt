package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteTest {
    private val day = 86_400_000L
    private val now = 400 * day

    private fun clip(id: String, user: String, tags: List<String> = emptyList(), niches: List<String> = emptyList()) = Clip(id = id, hd = "https://x/$id.mp4", sd = null,
        thumb = null, duration = 5.0, width = 1, height = 1, hasAudio = false, user = user, created = 0, sources = emptySet(), tags = tags, niches = niches)

    private fun event(liked: Double, user: String, tags: List<String>, niches: List<String> = emptyList(), at: Long = now) = Taste.Event(user, tags, niches, liked, at)

    /** Twenty clips saved with "beach", forty passed over with "city", and "sky" on a few of each. */
    private fun sample(): Taste = Taste.of(
        (0 until 20).map { event(1.0, "ann", listOf("Beach", "sky").take(if (it < 4) 2 else 1), listOf("Seaside")) } +
            (0 until 40).map { event(0.0, "bob", listOf("city", "sky").take(if (it < 8) 2 else 1)) }, now)

    @Test
    fun whatIsSavedLiftsItsTagsAndWhatIsPassedOverLowersThem() {
        val t = sample()
        assertEquals(20.0 / 60, t.base, 1e-9)
        assertTrue(t.lift(Taste.Kind.Tag, "beach") > 0.5)
        assertTrue(t.lift(Taste.Kind.Tag, "city") < -0.5)
        // Spellings fall together; the label is as it was written.
        assertEquals(t.lift(Taste.Kind.Tag, "beach"), t.lift(Taste.Kind.Tag, " BEACH "), 1e-12)
        assertEquals("Beach", t.stat(Taste.Kind.Tag, "beach")!!.label)
        // On a third of the clips of each kind: about as wanted as anything.
        assertTrue(kotlin.math.abs(t.lift(Taste.Kind.Tag, "sky")) < 0.2)
        assertTrue(t.lift(Taste.Kind.Creator, "ann") > 0 && t.lift(Taste.Kind.Creator, "bob") < 0)
        assertTrue(t.lift(Taste.Kind.Niche, "seaside") > 0)
        // Never met: neither for nor against.
        assertEquals(0.0, t.lift(Taste.Kind.Tag, "forest"), 1e-12)
    }

    @Test
    fun littleEvidenceMovesARateLittle() {
        val few = Taste.of(listOf(event(1.0, "ann", listOf("beach"))) + (0 until 30).map { event(0.0, "bob", listOf("city")) }, now)
        val many = Taste.of((0 until 12).map { event(1.0, "ann", listOf("beach")) } + (0 until 30).map { event(0.0, "bob", listOf("city")) }, now)
        assertTrue(few.rate(Taste.Kind.Tag, "beach") < 0.5)
        assertTrue(many.rate(Taste.Kind.Tag, "beach") > 0.8)
    }

    @Test
    fun olderClipsCountLess() {
        // Liked a year ago, passed over this week: against. The other way round: for.
        val then = now - 360 * day
        val cooled = Taste.of((0 until 10).map { event(1.0, "a", listOf("x"), at = then) } + (0 until 10).map { event(0.0, "b", listOf("x")) } +
            (0 until 10).map { event(1.0, "c", listOf("y")) } + (0 until 10).map { event(0.0, "d", listOf("y"), at = then) }, now)
        assertTrue(cooled.lift(Taste.Kind.Tag, "x") < 0)
        assertTrue(cooled.lift(Taste.Kind.Tag, "y") > 0)
        // After one half-life a clip counts half.
        val half = Taste.of(listOf(event(1.0, "a", listOf("x"), at = now - 90 * day)), now)
        assertEquals(0.5, half.stat(Taste.Kind.Tag, "x")!!.shown, 1e-9)
    }

    @Test
    fun aClipScoresByItsCreatorTagsAndNichesAndSaysWhy() {
        val t = sample()
        val good = t.score(clip("1", "someone", listOf("beach")))
        val bad = t.score(clip("2", "bob", listOf("city")))
        val unknown = t.score(clip("3", "someone", listOf("forest")))
        assertTrue(good.score > unknown.score && unknown.score > bad.score)
        assertEquals(0.0, unknown.score, 1e-12)
        assertEquals(Taste.Source(Taste.Kind.Tag, "Beach"), good.why)
        assertNull(bad.why)
        assertNull(unknown.why)
        // The creator is the reason when the creator is what lifts it most.
        assertEquals(Taste.Kind.Creator, t.score(clip("4", "Ann", listOf("sky"))).why!!.kind)
        // Wanted once isn't a reason yet.
        val once = Taste.of(listOf(event(1.0, "ann", listOf("beach"))) + (0 until 30).map { event(0.0, "bob", listOf("city")) }, now)
        assertNull(once.score(clip("5", "x", listOf("beach"))).why)
    }

    @Test
    fun aLibraryCountsAsWantedAndTheScreenByWhatWasDoneThere() {
        val lib = listOf(clip("a", "ann", listOf("beach"), listOf("Seaside")), clip(OnlineSource.Reddit.prefix + "b", "red", listOf("other")),
            clip("c-copy", "ann", listOf("beach")).copy(copyOf = "a", copyFile = "c.mp4"))
        fun row(id: String, opened: Int, loops: Int) = ShownRow(id, now, now, 1, opened, loops, "bob", listOf("city", "night").joinToString(SeenLog.SEP), "")
        val events = Taste.events(lib, mapOf("a" to now - day), listOf(row("a", 1, 0), row("p", 0, 0), row("q", 1, 0), row("r", 1, 5), row(OnlineSource.Reddit.prefix + "s", 1, 0)), now)
        // The saved clip once (not again as a row), three rows of RedGifs; the Reddit clip, the copy and the Reddit row are left out.
        assertEquals(listOf(1.0, 0.0, 0.5, 0.8), events.map { it.liked })
        assertEquals(now - day, events[0].at)
        assertEquals(listOf("city", "night"), events[1].tags)
        assertEquals(emptyList<String>(), events[1].niches)
        assertEquals(listOf("Seaside"), events[0].niches)
    }

    @Test
    fun sourcesLeaveOutWhatIsFollowedAndComeOutTheSameForTheSameDraw() {
        val t = sample()
        val all = t.sources(10, emptySet(), java.util.Random(7))
        assertEquals(all, t.sources(10, emptySet(), java.util.Random(7)))
        assertEquals(t.size, all.size)
        assertTrue(Taste.Source(Taste.Kind.Tag, "Beach") in all.take(3))
        val skipped = t.sources(10, setOf(Taste.key(Taste.Kind.Tag, "BEACH"), Taste.key(Taste.Kind.Niche, "seaside")), java.util.Random(7))
        assertFalse(skipped.any { it.label == "Beach" || it.label == "Seaside" })
        assertEquals(2, t.sources(2, emptySet(), java.util.Random(7)).size)
        // No more creators than asked for.
        assertEquals(0, t.sources(10, emptySet(), java.util.Random(7), creators = 0).count { it.kind == Taste.Kind.Creator })
        assertEquals(emptyList<Taste.Source>(), Taste.of(emptyList(), now).sources(6, emptySet(), java.util.Random(1)))
    }

    @Test
    fun whatIsWantedComesFirstAndWhatIsRarelySeenGetsATurn() {
        val t = sample()
        var beach = 0; var city = 0
        for (seed in 0 until 400) when (t.sources(1, emptySet(), java.util.Random(seed.toLong()), creators = 0).single().label) {
            "Beach", "Seaside" -> beach++
            "city" -> city++
        }
        assertTrue("wanted first $beach of 400 times", beach > 300)
        // Forty passed over and none wanted: next to never first.
        assertTrue("passed over first $city of 400 times", city < 8)
        // Three tags met once or twice. One place in three is theirs, whichever the draw favours; the wanted ones more often.
        val thin = Taste.of((0 until 20).map { event(1.0, "ann", listOf("beach")) } + (0 until 40).map { event(0.0, "bob", listOf("city")) } +
            listOf(event(1.0, "cy", listOf("dunes")), event(0.0, "di", listOf("dunes")), event(1.0, "ed", listOf("reef")), event(0.0, "flo", listOf("cliff"))), now)
        val rare = (0 until 400).map { thin.sources(3, emptySet(), java.util.Random(it.toLong()), creators = 0) }
        assertTrue(rare.all { it.first().label == "beach" })
        fun turns(label: String) = rare.count { r -> r.any { it.label == label } }
        assertTrue(rare.all { r -> r.drop(1).all { it.label in setOf("dunes", "reef", "cliff") } })
        assertTrue("reef ${turns("reef")}, cliff ${turns("cliff")}", turns("reef") > turns("cliff") && turns("cliff") > 0)
        // With nothing rarely seen, every place goes to what is wanted.
        assertEquals(listOf("Beach", "Seaside", "sky"), t.sources(3, emptySet(), java.util.Random(3), creators = 0).map { it.label }.sorted())
    }

    @Test
    fun theOrderMixesCreatorsAndKeepsTheBestNearTheTop() {
        val t = sample()
        val clips = (0 until 6).map { clip("a$it", "ann", listOf("beach")) } + (0 until 3).map { clip("o$it", "other$it", listOf("sky")) } + clip("z", "bob", listOf("city"))
        val out = Taste.arrange(clips.map(t::score))
        assertEquals(clips.map { it.id }.toSet(), out.map { it.clip.id }.toSet())
        assertEquals("ann", out.first().clip.user)
        // Never the same creator twice in a row while another clip is left.
        val users = out.map { it.clip.user }
        val firstRepeat = users.zipWithNext().indexOfFirst { (a, b) -> a == b }
        assertTrue("a creator twice in a row at $firstRepeat in $users", firstRepeat < 0 || users.drop(firstRepeat).all { it == "ann" })
        // What is passed over stays towards the end.
        assertTrue(users.indexOf("bob") >= 5)
        assertEquals(1.0, Taste.alike(clips[0], clips[1]), 1e-12)
        assertEquals(0.0, Taste.alike(clips[0], clips[6]), 1e-12)
        assertEquals(1.0 / 3, Taste.alike(clip("1", "p", listOf("a", "b")), clip("2", "q", listOf("B", "c"))), 1e-12)
    }

    @Test
    fun aDiscoverListKeepsToItsPicksAndGoesOnWhereASourceStopped() {
        val t = sample()
        val one = DiscoverMix.plan(1, t, emptySet(), seed = 5)
        assertEquals(one, DiscoverMix.plan(1, t, emptySet(), seed = 5))
        assertTrue(one.isNotEmpty() && one.all { it.second == 1 })
        // Few sources here, so the same ones come again: each on its next page.
        val three = DiscoverMix.plan(3, t, emptySet(), seed = 5)
        assertEquals(one.map { it.first }.toSet(), three.map { it.first }.toSet())
        assertTrue(three.all { it.second == 3 })
        // What is followed is left to its own feed; with nothing known there is nothing to plan.
        assertFalse(DiscoverMix.plan(1, t, setOf(Taste.key(Taste.Kind.Tag, "beach")), 5).any { it.first.label == "Beach" })
        assertEquals(emptyList<Pair<Taste.Source, Int>>(), DiscoverMix.plan(1, Taste.of(emptyList(), now), emptySet(), 5))
        assertEquals(emptyList<Pair<Taste.Source, Int>>(), DiscoverMix.plan(0, t, emptySet(), 5))
    }

    @Test
    fun aDiscoverPageLeavesOutWhatYouKnowUnlessLittleElseIsLeft() {
        val t = sample()
        val beach = (0 until 8).map { clip("b$it", "maker$it", listOf("beach")) }
        val city = (0 until 8).map { clip("c$it", "other$it", listOf("city")) }
        val known = setOf("b0", "b1", "c0")
        val page = DiscoverMix.page(listOf(beach, city, beach.take(2)), t) { it.id in known }
        // No clip twice, none of the known ones, and what fits comes before what doesn't.
        assertEquals(13, page.size)
        assertTrue(page.none { it.clip.id in known })
        assertTrue(page.take(6).all { it.clip.id.startsWith("b") })
        assertEquals("#Beach", DiscoverMix.reason(page.first().why!!))
        // With next to nothing new, the known ones fill the page, after the new.
        val thin = DiscoverMix.page(listOf(beach.take(3)), t) { it.id in known }
        assertEquals(listOf("b2", "b0", "b1"), thin.map { it.clip.id }.let { ids -> listOf(ids.first()) + ids.drop(1).sorted() })
        assertEquals("◆ Seaside", DiscoverMix.reason(Taste.Source(Taste.Kind.Niche, "Seaside")))
        assertEquals("ann", DiscoverMix.reason(Taste.Source(Taste.Kind.Creator, "ann")))
    }

    @Test
    fun whereAListEndsItsOwnTagsAreAskedWeighedByWhatYouWant() {
        val t = sample()
        // A creator's list: every clip has "city" (passed over forty times), half have "beach" (always saved), a few "dune" (new to you).
        val list = (0 until 20).map { clip("l$it", "zed", listOfNotNull("city", "beach".takeIf { _ -> it % 2 == 0 }, "dune".takeIf { _ -> it < 3 }, "Solo")) }
        val own = setOf(Taste.key(Taste.Kind.Tag, "solo"))
        val runs = (1L..40L).map { DiscoverMix.after(list, own, t, it, count = 2) }
        // What the list is of itself is never asked again; nothing twice; what you want is there far more often than what you pass over.
        assertTrue(runs.all { r -> r.none { it.label.equals("solo", ignoreCase = true) } && r.map { it.label.lowercase() }.distinct().size == r.size })
        fun turns(label: String) = runs.count { r -> r.any { it.label == label } }
        assertTrue("beach ${turns("beach")}, city ${turns("city")}", turns("beach") >= 36 && turns("beach") > turns("city") * 2)
        // What has hardly been on screen gets the turn kept for it now and then.
        assertTrue("dune ${turns("dune")}", turns("dune") >= 3)
        // The same list gives the same picks.
        assertEquals(DiscoverMix.after(list, own, t, 5), DiscoverMix.after(list, own, t, 5))
        // A tag and a niche of one name are one pick; a list without tags gets what Discover would pick.
        val twins = (0 until 4).map { clip("t$it", "zed", listOf("Dune"), listOf("dune")) }
        assertEquals(1, DiscoverMix.after(twins, emptySet(), t, 1).size)
        assertTrue(DiscoverMix.after(listOf(clip("n", "zed")), emptySet(), t, 1).isNotEmpty())
    }

    @Test
    fun theClipsWhereAListEndsAreNoneOfTheListAndNoMoreThanAsked() {
        val t = sample()
        val beach = (0 until 10).map { clip("b$it", "maker$it", listOf("beach")) }
        val city = (0 until 10).map { clip("c$it", "other$it", listOf("city")) }
        val picks = DiscoverMix.afterPage(listOf(beach, city), t, listed = setOf("b0", "c0"), count = 12) { it.id == "b1" }
        assertEquals(12, picks.size)
        assertTrue(picks.none { it.clip.id in setOf("b0", "c0", "b1") })
        assertTrue(picks.take(6).all { it.clip.id.startsWith("b") })
    }

    @Test
    fun whatYouDislikedSpeaksForNothing() {
        fun row(id: String, opened: Int) = ShownRow(id, now, now, 3, opened, 2, "maker-$id", "beach", "")
        val saved = listOf(clip("s1", "ann", listOf("city")), clip("s2", "ann", listOf("city")))
        fun liked(vararg disliked: String) = Taste.events(saved, emptyMap(), listOf(row("o1", 4), row("o2", 4), row("o3", 0)), now, disliked.toSet()).map { it.liked }
        assertEquals(listOf(1.0, 1.0, .8, .8, .0), liked())
        // Opened to see what it was, and disliked: passed over, not opened. A saved one too.
        assertEquals(listOf(1.0, .0, .0, .8, .0), liked("o1", "s2", "o3"))
    }
}
