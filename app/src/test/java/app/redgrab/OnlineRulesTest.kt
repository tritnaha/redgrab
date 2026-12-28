package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is left of an online list, and of the clip view over it, when clips are taken out. */
class OnlineRulesTest {
    private fun clip(id: String, user: String = "", tags: List<String> = emptyList(), niches: List<String> = emptyList(), hd: String? = "https://x.invalid/$id.mp4", labels: List<String> = emptyList(), text: String = "") =
        Clip(id = id, hd = hd, sd = null, thumb = "https://x.invalid/$id.jpg", duration = 5.0, width = 9, height = 16, hasAudio = false, user = user, created = 0, sources = emptySet(), tags = tags, niches = niches,
            nicheIds = niches.map { it.lowercase().replace(' ', '-') }, sexuality = labels, description = text)
    private val gone = Why(Why.Kind.Tag, "#Hats")
    private fun ids(d: DiscoverState) = d.items.joinToString(" ") { it.id }
    private fun kind(c: String) = Disliked.Kind(DislikeWords.of(c))

    @Test fun clipsGoFromAListAndComeBackInTheirPlace() {
        fun page(vararg id: String) = id.map { clip(it) }
        var d = DiscoverState().withPage(page("a", "b", "c"), mapOf("b" to gone)).withPage(page("d", "e"), mapOf("d" to gone, "e" to gone)).withPage(page("f", "g"), emptyMap())
        assertEquals("a c f g", ids(d)); assertEquals(3, d.hidden)
        // The page with nothing left begins where the next one does: page 3 is still called page 3.
        assertEquals(listOf(0, 2, 2), d.pageStarts)
        assertEquals(listOf(1, 1, 3, 3), listOf(0, 1, 2, 3).map { app.redgrab.ui.pageAt(it, d.pageStarts, 1) })
        assertEquals(listOf("b", "d", "e"), d.leftOut.map { it.clip.id })
        // One more goes later, others come back.
        d = d.leaving(d.out - "d" + ("a" to gone))
        assertEquals("c d f g", ids(d)); assertEquals(listOf(0, 1, 2), d.pageStarts); assertEquals(3, d.hidden)
        val all = d.leaving(emptyMap())
        assertEquals("a b c d e f g", ids(all)); assertEquals(listOf(0, 3, 5), all.pageStarts); assertEquals(0, all.hidden)
        // Something that isn't in the list says nothing about it.
        assertEquals(0, all.leaving(mapOf("zz" to gone)).hidden)
        assertEquals("", ids(all.leaving(all.items.associate { it.id to gone })))
    }

    @Test fun aListPutOnScreenByItsClipsAloneIsTakenAsItIs() {
        val old = DiscoverState().withPage(listOf(clip("x"), clip("y")), mapOf("x" to gone))
        val d = old.copy(items = listOf(clip("p"), clip("q"), clip("r")), pageStarts = listOf(0, 2)).leaving(mapOf("q" to gone, "x" to gone))
        assertEquals("p r", ids(d)); assertEquals(listOf(0, 1), d.pageStarts); assertEquals(1, d.hidden)
        assertSame(d, d.whole())
    }

    @Test fun pagesThatLeaveNothingAreCounted() {
        var d = DiscoverState().withPage(listOf(clip("a")), emptyMap())
        repeat(3) { n -> d = d.withPage(listOf(clip("n$n")), mapOf("n$n" to gone)) }
        assertEquals(3, d.emptyEnd()); assertEquals(1, d.emptyEnd(from = 3)); assertEquals(0, d.emptyEnd(from = 4))
        // Emptied later, by the picture check: the same.
        assertEquals(4, d.leaving(d.out + ("a" to gone)).emptyEnd())
        assertEquals(0, d.withPage(listOf(clip("b")), emptyMap()).emptyEnd())
    }

    @Test fun theOpenClipKeepsItsPlace() {
        val p = PlayerSession(listOf("a", "b", "c", "d", "e"), 2, version = "v", browsed = true)
        assertEquals(1, p.without(setOf("a", "d"))!!.index); assertEquals(listOf("b", "c", "e"), p.without(setOf("a", "d"))!!.ids); assertEquals("v", p.without(setOf("a"))!!.version)
        assertSame(p, p.without(setOf("zz")))
        // The open one itself goes: the next one that isn't passed over, else the one before.
        fun open(p: PlayerSession?) = p?.let { it.ids[it.index] }
        assertEquals("d", open(p.without(setOf("c")))); assertNull(p.without(setOf("c"))!!.version)
        assertEquals("e", open(p.without(setOf("c")) { it == "d" }))
        assertEquals("b", open(p.without(setOf("c", "d", "e")))); assertEquals("a", open(p.without(setOf("c", "d", "e")) { it == "b" }))
        assertNull(p.without(p.ids.toSet())); assertNull(p.without(setOf("c")) { true })
        // Swiping.
        assertEquals(3, p.step(1) { false }); assertEquals(4, p.step(1) { it == "d" }); assertNull(p.step(1) { it >= "d" }); assertEquals(0, p.step(-1) { it == "b" }); assertNull(p.copy(index = 0).step(-1) { false })
    }

    @Test fun tagsCountByTheirWholeName() {
        val b = Bars(listOf("Black", "Tall Hats"), Dislikes())
        assertEquals(Why(Why.Kind.Tag, "#Black"), b.why(clip("a", tags = listOf("x", "BLACK"))))
        for (t in listOf("Tori Black", "Blacked", "black hair")) assertNull(t, b.why(clip("a", tags = listOf(t))))
        for (t in listOf("tall-hats", "TallHats", "tall_hats")) assertEquals("#Tall Hats", b.why(clip("a", tags = listOf(t)))?.text)
        assertEquals("#Tall Hats", b.why(clip("a", niches = listOf("tall hats")))?.text)
        // Titles say nothing here, and neither does a name on a creator.
        assertNull(b.why(clip("a", user = "black", text = "tall hats")))
        assertTrue(b.hides("tall hats") && !b.hides("hats") && !b.hides(""))
        assertNull(Bars(listOf("-", "#"), Dislikes()).why(clip("a", tags = listOf("", "_"))))
    }

    @Test fun creatorsCountByTheirSite() {
        val b = Bars(emptyList(), Dislikes(listOf(Dislike(Disliked.By(Creators.Creator(OnlineSource.Reddit, "Ann")), 1), Dislike(Disliked.One("one"), 2), Dislike(kind(DislikeWords.INTERRACIAL), 3, disliked = listOf(Example("ex", 1)), wrong = listOf(Example("not", 1))))))
        assertEquals(Why(Why.Kind.Creator, "u/Ann", "by:Reddit|ann"), b.why(clip("rd-1", user = "ann")))
        assertNull(b.why(clip("rg1", user = "ann"))); assertNull(b.why(clip("rd-2"))); assertNull(b.why(clip("sx-2", user = "ann")))
        assertEquals("This clip", b.why(clip("one"))?.text); assertEquals(Why(Why.Kind.Clip, "Interracial", "kind:interracial"), b.why(clip("ex"))); assertNull(b.why(clip("not")))
        // Switched off, or shown all the same.
        assertNull(Bars(emptyList(), Dislikes(listOf(Dislike(Disliked.One("one"), 2, on = false)))).why(clip("one")))
        assertNull(Bars(listOf("x1"), Dislikes(), setOf("one")).why(clip("one", tags = listOf("x1"))))
    }

    @Test fun aListOpenedForItShowsIt() {
        val b = Bars(listOf("BBC", "Hats"), Dislikes(listOf(Dislike(kind(DislikeWords.BLACK_MAN), 1, disliked = listOf(Example("ex", 1))), Dislike(Disliked.By(Creators.Creator(OnlineSource.RedGifs, "Ann")), 1))))
        val c = clip("a", tags = listOf("BBC")); val both = clip("b", tags = listOf("BBC", "Hats"))
        for (f in listOf(Feed.Tags(listOf("bbc")), Feed.Niche("bbc", "BBC"), Feed.Search("BBC"), Feed.AllSites("bbc"), Feed.Subreddit("BBC"), Feed.FikFapTag("bbc"), Feed.SexSearch("bbc"), Feed.ChanThreads("bbc"))) {
            assertNull("$f", b.why(c, Exempt.of(f))); assertEquals("$f", "#Hats", b.why(both, Exempt.of(f))?.text)
        }
        // The description it amounts to doesn't count there either; one that is about something else does.
        assertTrue("kind:black man" in Exempt.of(Feed.Tags(listOf("BBC"))).kinds); assertNull(b.why(clip("ex"), Exempt.of(Feed.Search("black men"))))
        assertTrue(Exempt.of(Feed.Search("")).kinds.isEmpty() && "kind:black man" !in Exempt.of(Feed.Search("interracial")).kinds)
        assertNull(b.why(clip("c", user = "Ann"), Exempt.of(Feed.Performer("ann")))); assertEquals("@Ann", b.why(clip("c", user = "Ann"), Exempt.of(Feed.Performer("bob")))?.text)
        // Your own lists show everything; a mix, what is related and what a site suggests don't.
        for (f in listOf(Feed.Collection("1", "BBC"), Feed.RedditSaved, Feed.RedditUpvoted)) assertNull(b.why(both.copy(user = "Ann"), Exempt.of(f)))
        for (f in listOf(Feed.MyNiches, Feed.ForYou, Feed.Discover, Feed.RedditHome, Feed.Related("ex", "BBC"))) assertFalse("$f", b.why(c, Exempt.of(f)) == null)
        assertEquals(listOf(Hiding("#BBC", tag = "BBC"), Hiding("Black men", rule = "kind:black man")), b.openedFor(Feed.Tags(listOf("bbc")))); assertTrue(b.openedFor(Feed.MyNiches).isEmpty())
    }

    @Test fun aClipFoundOnTwoSitesHasTheLabelsOfBoth() {
        // From Reddit a RedGifs clip has its ID and a title, no labels; it came first, so it was the one that was kept.
        val bare = clip("rg", tags = listOf("somesub"), hd = null, text = "A title"); val full = clip("rg", user = "ann", tags = listOf("Hats"), labels = listOf("gay"))
        for (l in listOf(listOf(bare, clip("x"), full), listOf(full, clip("x"), bare))) {
            val one = AllSites.once(l)
            assertEquals(listOf("rg", "x"), one.map { it.id })
            assertEquals(setOf("Hats", "somesub"), one[0].tags.toSet()); assertEquals("https://x.invalid/rg.mp4", one[0].hd); assertEquals("ann", one[0].user); assertEquals("A title", one[0].description)
            assertFalse("the content filter sees its label", ContentPrefs.allows(ContentPrefs.DEFAULT, one[0]))
        }
        val x = clip("x"); assertSame(x, AllSites.once(listOf(x))[0])
    }

    @Test fun nothingHiddenIsAskedForInDiscover() {
        fun e(user: String, vararg tags: String) = Taste.Event(user, tags.toList(), listOf("Slow Dance"), 1.0, 1)
        val taste = Taste.of(listOf(e("Ann", "Tall Hats", "Rain"), e("bob", "Rain")), 1)
        val b = Bars(listOf("tall-hats", "SlowDance"), Dislikes(listOf(Dislike(Disliked.By(Creators.Creator(OnlineSource.RedGifs, "ann")), 1))))
        val skip = b.skip(taste, listOf(clip("a", tags = listOf("TALLHATS"))))
        assertEquals(setOf("tall hats", "slow dance", "ann", "tallhats"), skip.map { it.name }.toSet())
        assertTrue(DiscoverMix.plan(1, taste, skip, 1).none { it.first.label in setOf("Tall Hats", "Ann", "Slow Dance") })
        assertTrue(Bars(emptyList(), Dislikes()).skip(taste).isEmpty())
    }

    @Test fun aListOfFiveHundredCostsNextToNothing() {
        val tags = (1..400).map { "Some Tag $it" }; val r = java.util.Random(1)
        val list = (1..500).map { i -> clip("c$i", user = "u${i % 90}", tags = List(12) { tags[r.nextInt(tags.size)] }, niches = List(2) { tags[r.nextInt(tags.size)] }) }
        val rules = Dislikes((1..20).map { Dislike(Disliked.By(Creators.Creator(OnlineSource.RedGifs, "u$it")), 1) } + Dislike(kind(DislikeWords.BLACK_MAN), 1, disliked = (1..60).map { Example("c${it * 3}", 1) }))
        fun ms(b: Bars) = (1..30).map { val t = System.nanoTime(); list.count { b.why(it) != null }; (System.nanoTime() - t) / 1e6 }
        val on = ms(Bars((1..30).map { "some-tag-$it" }, rules)); val off = ms(Bars(emptyList(), Dislikes()))
        val d = DiscoverState().withPage(list, emptyMap()); val out = list.filterIndexed { i, _ -> i % 5 == 0 }.associate { it.id to gone }
        val cut = (1..30).map { val t = System.nanoTime(); d.leaving(out); (System.nanoTime() - t) / 1e6 }
        println("GATE TIME 500 clips: first %.2f ms, then %.3f ms; nothing hidden %.4f ms; taking 100 out %.3f ms".format(on.first(), on.drop(5).average(), off.drop(5).average(), cut.drop(5).average()))
        assertTrue(on.drop(5).average() < 20)
    }
}
