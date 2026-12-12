package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Profiles that are followed, what counts as new on one, and how long the search history is kept. */
class CreatorsTest {

    private fun clip(id: String) = Clip(id = id, hd = "https://x/$id.mp4", sd = null, thumb = null, duration = 5.0, width = 1, height = 1,
        hasAudio = false, user = "", created = 0, sources = emptySet())

    private fun clips(vararg ids: String) = ids.map(::clip)

    @Test fun aProfileIsFollowedTheWayItsSiteWritesOne() {
        for (c in listOf(Creators.Creator(OnlineSource.RedGifs, "northlight"), Creators.Creator(OnlineSource.Reddit, "north_light"),
            Creators.Creator(OnlineSource.FikFap, "northlight"), Creators.Creator(OnlineSource.EroMe, "northlight"))) {
            // The list of a profile and the profile of that list are each other's.
            assertEquals(c, Creators.of(Creators.feed(c)))
            // What is written among the site's follows reads back as the same profile.
            assertEquals(c, Creators.parse(c.source, Creators.entry(c)))
        }
        assertEquals("u/north_light", Creators.entry(Creators.Creator(OnlineSource.Reddit, "north_light")))
        assertEquals("@northlight", Creators.entry(Creators.Creator(OnlineSource.FikFap, "northlight")))
    }

    @Test fun aTagASubredditOrASearchIsNotAProfile() {
        assertNull(Creators.parse(OnlineSource.RedGifs, "sunset"))
        assertNull(Creators.parse(OnlineSource.RedGifs, "@"))
        assertNull(Creators.parse(OnlineSource.RedGifs, "@two words"))
        assertNull(Creators.parse(OnlineSource.Reddit, "r/sunsets"))
        assertNull(Creators.parse(OnlineSource.Reddit, "sunsets"))
        assertNull(Creators.parse(OnlineSource.FikFap, "#sunset"))
        assertNull(Creators.parse(OnlineSource.EroMe, "sunset"))
        assertNull(Creators.parse(OnlineSource.SexCom, "@northlight"))
        assertNull(Creators.parse(OnlineSource.FourChan, "@northlight"))
        assertNull(Creators.of(Feed.Search("sunset")))
    }

    @Test fun theListOfProfilesIsWhatIsFollowedOnTheSiteOrOnAllOfThem() {
        val follows = mapOf(
            OnlineSource.RedGifs to listOf("@Northlight", "@northlight", "sunset"),
            OnlineSource.Reddit to listOf("u/north_light", "sunsets"),
            OnlineSource.FikFap to listOf("#sunset", "@quiet"),
            OnlineSource.SexCom to listOf("@nobody"),
        )
        // One profile whatever the case it was written in; tags and subreddits aren't in the list.
        assertEquals(listOf("Northlight"), Creators.among(follows, OnlineSource.RedGifs).map { it.name })
        assertEquals(listOf("north_light"), Creators.among(follows, OnlineSource.Reddit).map { it.name })
        assertEquals(emptyList<Creators.Creator>(), Creators.among(follows, OnlineSource.SexCom))
        assertEquals(listOf("Northlight", "north_light", "quiet"), Creators.among(follows, OnlineSource.All).map { it.name })
    }

    @Test fun newIsWhatStandsAboveTheClipsThatWereThereAtTheLastLook() {
        val seen = Creators.mark(clips("c", "b", "a"))
        assertEquals(listOf("c", "b", "a"), seen)
        // Never looked at: nothing is called new. Nothing changed: nothing new.
        assertEquals(Creators.Fresh(0), Creators.fresh(clips("c", "b", "a"), null))
        assertEquals(Creators.Fresh(0), Creators.fresh(clips("c", "b", "a"), seen))
        assertNull(Creators.fresh(clips("c", "b", "a"), seen).label)
        // Two were added on top.
        assertEquals(Creators.Fresh(2), Creators.fresh(clips("e", "d", "c", "b", "a"), seen))
        assertEquals("2 new", Creators.fresh(clips("e", "d", "c", "b", "a"), seen).label)
        // One of the seen ones was deleted, so an older clip moved up below them: it isn't new.
        assertEquals(Creators.Fresh(1), Creators.fresh(clips("d", "c", "a", "z"), seen))
        // Nothing that was seen is on the page any more: all of it is new, and there may be more behind it.
        assertEquals(Creators.Fresh(3, more = true), Creators.fresh(clips("h", "g", "f"), seen))
        assertEquals("3+ new", Creators.fresh(clips("h", "g", "f"), seen).label)
        // An empty page (the site didn't answer with clips) says nothing.
        assertEquals(Creators.Fresh(0), Creators.fresh(emptyList(), seen))
        // Only the newest are kept as the mark.
        assertEquals(Creators.KEEP, Creators.mark((1..100).map { clip("n$it") }).size)
    }

    @Test fun profilesWithSomethingNewComeFirst() {
        val a = Creators.Creator(OnlineSource.RedGifs, "anna"); val b = Creators.Creator(OnlineSource.RedGifs, "Bea")
        val c = Creators.Creator(OnlineSource.FikFap, "cleo"); val d = Creators.Creator(OnlineSource.EroMe, "dora")
        val fresh = mapOf(c.key to Creators.Fresh(2), d.key to Creators.Fresh(7, more = true), a.key to Creators.Fresh(0))
        assertEquals(listOf(d, c, a, b), Creators.sorted(listOf(b, a, c, d), fresh))
    }

    private val day = 24 * 3600_000L
    private fun entry(source: OnlineSource, f: Feed, at: Long) = HistoryEntry.of(f, at)!!.also { assertEquals(source, it.source) }

    @Test fun theSearchHistoryIsKeptForAsLongAsWasChosen() {
        val now = 100 * day
        val list = listOf(
            entry(OnlineSource.RedGifs, Feed.Search("sunset"), now - 1000),
            entry(OnlineSource.FikFap, Feed.fromQuery(OnlineSource.FikFap, "#beach"), now - 2 * day),
            entry(OnlineSource.RedGifs, Feed.Performer("northlight"), now - 10 * day),
            entry(OnlineSource.FourChan, Feed.fromQuery(OnlineSource.FourChan, "loops"), now - 40 * day),
        )
        assertEquals(list, HistoryKeep.prune(list, HistoryKeep.ALWAYS, now))
        assertEquals(emptyList<HistoryEntry>(), HistoryKeep.prune(list, 0, now))
        assertEquals(list.take(1), HistoryKeep.prune(list, 1, now))
        assertEquals(list.take(2), HistoryKeep.prune(list, 7, now))
        assertEquals(list.take(3), HistoryKeep.prune(list, 30, now))
        // Every choice in Settings is one of these.
        assertEquals(listOf(0, 1, 7, 30, HistoryKeep.ALWAYS), HistoryKeep.STEPS.map { it.first })
    }

    @Test fun aSitesRecentSearchesGoWithTheHistoryTheyCameFrom() {
        val now = 100 * day
        val kept = listOf(
            entry(OnlineSource.FikFap, Feed.fromQuery(OnlineSource.FikFap, "@quiet"), now - 1000),
            entry(OnlineSource.FourChan, Feed.fromQuery(OnlineSource.FourChan, "loops"), now - 2000),
            entry(OnlineSource.Reddit, Feed.fromQuery(OnlineSource.Reddit, "u/north_light"), now - 3000),
        )
        // What is still in the history stays (whatever its case); what isn't goes.
        assertEquals(listOf("@Quiet"), HistoryKeep.recents(listOf("@Quiet", "beach"), OnlineSource.FikFap, kept, 7))
        assertEquals(listOf("loops"), HistoryKeep.recents(listOf("loops", "older"), OnlineSource.FourChan, kept, 7))
        assertEquals(listOf("u/north_light"), HistoryKeep.recents(listOf("u/north_light"), OnlineSource.Reddit, kept, 7))
        // Another site's entry doesn't keep a search here.
        assertEquals(emptyList<String>(), HistoryKeep.recents(listOf("loops"), OnlineSource.EroMe, kept, 7))
        // Kept until cleared: nothing is taken away.
        assertEquals(listOf("@Quiet", "beach"), HistoryKeep.recents(listOf("@Quiet", "beach"), OnlineSource.FikFap, emptyList(), HistoryKeep.ALWAYS))
    }

    @Test fun theSearchBoxListsTheLastFewOfItsSite() {
        val h = (1..9).map { entry(OnlineSource.RedGifs, Feed.Search("s$it"), 1000L - it) } +
            entry(OnlineSource.FikFap, Feed.fromQuery(OnlineSource.FikFap, "#beach"), 5)
        assertEquals(listOf("s1", "s2", "s3", "s4", "s5", "s6"), HistoryKeep.last(h, OnlineSource.RedGifs).map { it.feed()!!.query })
        assertEquals(1, HistoryKeep.last(h, OnlineSource.FikFap).size)
        assertEquals(0, HistoryKeep.last(h, OnlineSource.EroMe).size)
        // "All sites" lists every site's.
        assertEquals(10, HistoryKeep.last(h, OnlineSource.All, n = 20).size)
    }
}
