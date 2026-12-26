package app.redgrab

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Checks how the three added sites' answers are turned into clips, and which requests are sent.
 * The answers here are written by hand from the field names in gallery-dl's extractors and
 * tests; they are not recordings of the real sites.
 */
class SourcesTest {

    /** A client that answers from [answer] instead of the network and remembers each request as sent. */
    private class Fake(val answer: (Request) -> Pair<Int, String>) {
        // Requests can arrive from several threads at once (the size probe asks a few at a time).
        val seen: MutableList<Request> = java.util.concurrent.CopyOnWriteArrayList()
        val http: OkHttpClient = RedGifsApi.clientFor("TestBrowser/1.0").newBuilder().addInterceptor { chain ->
            val req = chain.request()
            seen += req
            val (code, body) = answer(req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
    }

    private class Store(
        override var redditClientId: String? = "client123", override var redditAccess: String? = null,
        override var redditAccessExp: Long = 0, override var redditRefresh: String? = null, override var redditUser: String? = null,
    ) : RedditStore

    // ---- IDs, picture detection, headers --------------------------------------------------

    @Test fun sourceIsReadFromTheIdPrefix() {
        assertEquals(OnlineSource.RedGifs, OnlineSource.of("happybluewhale"))
        assertEquals(OnlineSource.Reddit, OnlineSource.of("rd-1abc9z"))
        assertEquals(OnlineSource.FikFap, OnlineSource.of("ff-1429486"))
        assertEquals(OnlineSource.SexCom, OnlineSource.of("sx-778899"))
        assertEquals(OnlineSource.FikFap, OnlineSource.of("ff-1429486-edit-1"))
        assertEquals(OnlineSource.EroMe, OnlineSource.of("er-nqgdlwvk-0123456789"))
        assertEquals(OnlineSource.FourChan, OnlineSource.of("4c-gif-1700000000000002"))
    }

    private fun clip(id: String, hd: String?, copyFile: String? = null) = Clip(id = id, hd = hd, sd = null, thumb = null, duration = 0.0,
        width = 0, height = 0, hasAudio = false, user = "", created = 0, sources = emptySet(), copyFile = copyFile)

    @Test fun onlineGifsArePicturesButRedditMp4CopiesAreNot() {
        assertTrue(clip("sx-1", "https://imagex1.sx.cdn.live/images/pinporn/2024/01/31/1.webp").isImage)
        assertTrue(clip("sx-1", "https://imagex1.sx.cdn.live/images/pinporn/2024/01/31/1.gif?width=300").isImage)
        assertFalse(clip("rd-1", "https://preview.redd.it/abc.gif?format=mp4&s=0123").isImage)
        assertFalse(clip("rd-1", "https://v.redd.it/abc/DASH_720.mp4?source=fallback").isImage)
        assertFalse(clip("ff-1", "https://vz-1-178.b-cdn.net/bcdn_token=x&expires=1/id/playlist.m3u8").isImage)
        assertFalse(clip("abc", null).isImage)
        // The file on the phone decides once there is one.
        assertTrue(clip("imp-a", null, "imported/a.GIF").isImage)
        assertFalse(clip("imp-b", null, "imported/b.mp4").isImage)
    }

    @Test fun eachSiteGetsItsOwnOriginAndReferer() {
        assertEquals("https://fikfap.com" to "https://fikfap.com/", SourceHeaders.forHost("api.fikfap.com"))
        assertEquals("https://fikfap.com" to "https://fikfap.com/", SourceHeaders.forHost("vz-5d293dac-178.b-cdn.net"))
        assertEquals(null to "https://www.sex.com/", SourceHeaders.forHost("www.sex.com"))
        assertEquals(null to "https://www.sex.com/", SourceHeaders.forHost("imagex1.sx.cdn.live"))
        assertEquals(null to null, SourceHeaders.forHost("oauth.reddit.com"))
        assertEquals(null to null, SourceHeaders.forHost("v.redd.it"))
        assertEquals(null to "https://www.erome.com/", SourceHeaders.forHost("v11.erome.com"))
        assertEquals(null to null, SourceHeaders.forHost("i.4cdn.org"))
        assertEquals("https://www.redgifs.com" to "https://www.redgifs.com/", SourceHeaders.forHost("media.redgifs.com"))
        // A look-alike host isn't the site.
        assertEquals("https://www.redgifs.com" to "https://www.redgifs.com/", SourceHeaders.forHost("notsex.com"))
    }

    // ---- sex.com -------------------------------------------------------------------------

    @Test fun sexComSearchBecomesPictureClips() {
        val fake = Fake { 200 to """{"data":[
            {"id":778899,"externalId":31415926,"uri":"/images/pinporn/2024/01/31/31415926.webp","title":"In bed","width":480,"height":640},
            {"id":778900,"uri":"/images/pinporn/2023/12/05/27182818.gif","title":null,"width":300,"height":200},
            {"id":"bad id","uri":"/x.gif"}
          ],"paging":{"numberOfPages":3}}""" }
        val page = SexComApi(fake.http).search(" bed ", 1)

        val url = fake.seen.single().url
        assertEquals("/portal/api/gifs/search", url.encodedPath)
        assertEquals("bed", url.queryParameter("search"))
        assertEquals("likeCount", url.queryParameter("order"))
        assertEquals("straight", url.queryParameter("sexual-orientation"))
        assertEquals("1", url.queryParameter("page"))
        assertEquals("40", url.queryParameter("limit"))
        assertEquals("https://www.sex.com/", fake.seen.single().header("Referer"))
        assertNull(fake.seen.single().header("Origin"))

        assertEquals(listOf("sx-778899", "sx-778900"), page.clips.map { it.id })
        assertTrue(page.hasMore)
        val c = page.clips[0]
        assertEquals("https://imagex1.sx.cdn.live/images/pinporn/2024/01/31/31415926.webp", c.hd)
        assertEquals("https://imagex1.sx.cdn.live/images/pinporn/2024/01/31/31415926.webp?width=300", c.thumb)
        assertEquals("In bed", c.description)
        assertEquals(480, c.width); assertEquals(640, c.height)
        assertEquals(setOf("sex.com"), c.sources)
        assertEquals(1706659200L, c.created) // 2024-01-31 00:00 UTC
        assertTrue(c.isImage)
        assertEquals("", page.clips[1].description)
        // Saving takes the file as listed; with "original GIFs" on, the real GIF behind a WebP first and then the WebP.
        assertEquals(listOf(c.hd), SexComApi.files(c, gif = false))
        assertEquals(listOf("https://imagex1.sx.cdn.live/images/pinporn/2024/01/31/31415926.gif", c.hd), SexComApi.files(c, gif = true))
        assertEquals(listOf(page.clips[1].hd), SexComApi.files(page.clips[1], gif = true))
        assertFalse(SexComApi(Fake { 200 to """{"data":[],"paging":{"numberOfPages":3}}""" }.http).search("bed", 3).hasMore)
    }

    @Test fun sexComListsItsMostLikedWithoutASearch() {
        val item = { n: Int -> """{"id":${1000 + n},"uri":"/images/pinporn/2020/02/0${1 + n % 9}/$n.webp","title":"t","width":4,"height":3}""" }
        val full = Fake { 200 to """{"data":[${(0 until 40).joinToString(",", transform = item)}]}""" }
        val page = SexComApi(full.http).popular(2, SexComApi.orientation(setOf("gay", "trans", "animated")))
        val url = full.seen.single().url
        // The site wants exactly these four, and no search.
        assertEquals("/portal/api/gifs", url.encodedPath)
        assertEquals(setOf("order", "sexual-orientation", "page", "limit"), url.queryParameterNames)
        assertEquals("likeCount", url.queryParameter("order"))
        assertEquals("gay", url.queryParameter("sexual-orientation"))
        assertEquals("2", url.queryParameter("page"))
        assertEquals(40, page.clips.size)
        // It doesn't say how many pages there are: a full page means there may be more, a short one is the end.
        assertTrue(page.hasMore)
        assertFalse(SexComApi(Fake { 200 to """{"data":[${(0 until 7).joinToString(",", transform = item)}]}""" }.http).popular(3).hasMore)
        // The site knows three orientations; anything else in the content filter means its default.
        assertEquals("straight", SexComApi.orientation(setOf("straight", "lesbian", "gay")))
        assertEquals("trans", SexComApi.orientation(setOf("lesbian", "trans")))
        assertEquals("straight", SexComApi.orientation(setOf("lesbian", "bisexual")))
        // No search: the most liked. One letter: the site refuses it, so nothing is asked.
        assertEquals("Most liked", Feed.home(OnlineSource.SexCom).title)
        assertTrue(Feed.SexSearch("a").needsQuery)
        assertFalse(Feed.SexSearch("ab").needsQuery)
    }

    @Test fun sexComCategoriesAreItsNumberedTags() {
        val html = """<div><a class="x" href="/en/categories/2"><img alt="Night Sky" src="a.webp"/><span>Night Sky</span></a>
            <a href="/en/categories/3656" data-x="1"><img alt="Sun &amp; Sea" src="b.webp"/></a><a href="/en/categories/2">Night Sky</a>
            <a href="/en/categories/all-tags">All</a><a href="/en/categories/77"><svg></svg></a><a href="/en/gifs?search=x">x</a></div>"""
        // Each numbered link once, named by its text or, without text, its picture's description. No number or no name: not a category.
        assertEquals(listOf(SexCategory("2", "Night Sky"), SexCategory("3656", "Sun & Sea")), SexComApi.parseCategories(html))
    }

    @Test fun categoriesOfTheSitesAreOneList() {
        // Same name whatever the spelling: capitals, spaces, hyphens, "&", a plural, an age mark.
        assertEquals(Topics.key("Group Sex"), Topics.key("Groupsex")); assertEquals(Topics.key("Redhead"), Topics.key("Red Head"))
        assertEquals(Topics.key("Step-Mom"), Topics.key("step mom")); assertEquals(Topics.key("Toys"), Topics.key("Toy")); assertEquals(Topics.key("Teen"), Topics.key("Teen +18"))
        assertFalse(Topics.key("Ass") == Topics.key("As")); assertFalse(Topics.key("Glass") == Topics.key("Glas"))
        // Different words for one thing only where the reviewed list says so; words that merely overlap stay apart.
        assertEquals(Topics.canon("Masturbating"), Topics.canon("Masturbation")); assertEquals(Topics.canon("Foot Fetish"), Topics.canon("Feet Fetish"))
        assertFalse(Topics.canon("Orgasm") == Topics.canon("Female Orgasm")); assertFalse(Topics.canon("Trans") == Topics.canon("Transgender"))
        // No entry of that list points at a word that is itself pointed elsewhere.
        assertTrue(Topics.ALIASES.values.none { it in Topics.ALIASES.keys })

        val rg = listOf(Known("Amateur", 900), Known("Teen", 800), Known("Teens", 20), Known("Masturbating", 700), Known("Redhead", 50), Known("Titty Fuck", 40), Known("Tit Fuck", 10),
            Known("OnlyFans", 600), Known("Cute", 500), Known("Rare Tag", 1))
        val sx = listOf(SexCategory("4", "Amateur"), SexCategory("9", "Teen +18"), SexCategory("12", "Masturbation"), SexCategory("15", "Red Head"), SexCategory("20", "Titty Fucking"), SexCategory("31", "Interactive"))
        val topics = Topics.merge(rg, sx, extra = 2)
        // Every sex.com category, joined with the RedGifs tag of the same meaning and listed under RedGifs' spelling; then RedGifs' most used others; sex.com's own last.
        assertEquals(listOf("Amateur", "Teen", "Masturbating", "OnlyFans", "Cute", "Redhead", "Titty Fuck", "Interactive"), topics.map { it.name })
        val teen = topics.single { it.name == "Teen" }
        assertEquals("Teen", teen.redGifs); assertEquals("Teen", teen.sexCom); assertEquals(800L, teen.count)
        assertEquals("Masturbation", topics.single { it.name == "Masturbating" }.sexCom)
        assertEquals(listOf(OnlineSource.SexCom), topics.single { it.name == "Interactive" }.sites)
        assertNull(topics.single { it.name == "OnlyFans" }.sexCom)
        // A category opens as each site wants it: RedGifs by its tag, sex.com by its own word, the others by the name.
        val m = topics.single { it.name == "Masturbating" }
        assertEquals(Feed.Tags(listOf("Masturbating")), Topics.feed(m, OnlineSource.RedGifs))
        assertEquals(Feed.SexSearch("Masturbation"), Topics.feed(m, OnlineSource.SexCom))
        assertEquals(Feed.AllSites("Masturbating"), Topics.feed(m, OnlineSource.All))
        assertEquals(Feed.SexSearch("Cute"), Topics.feed(topics.single { it.name == "Cute" }, OnlineSource.SexCom))
    }

    @Test fun uprightOrWideClipsOnly() {
        fun clip(id: String, w: Int, h: Int) = Clip(id = id, hd = "https://x/$id.mp4", sd = null, thumb = null, duration = 0.0, width = w, height = h, hasAudio = false, user = "", created = 0, sources = emptySet())
        val clips = listOf(clip("tall", 720, 1280), clip("wide", 1920, 1080), clip("square", 800, 800), clip("unknown", 0, 0), clip("half", 0, 720))
        fun ids(vertical: Boolean?, list: OnlineSource) = clips.filter { SizeFilter.way(it, vertical, list) }.map { it.id }
        // On every site that gives sizes, and on "All sites": what can't be judged is left out.
        for (site in OnlineSource.entries - OnlineSource.EroMe - OnlineSource.FikFap) {
            assertEquals(clips.map { it.id }, ids(null, site))
            assertEquals(listOf("tall"), ids(true, site))
            assertEquals(listOf("wide", "square"), ids(false, site)) // as in the saved list
        }
        // EroMe and FikFap never give a size: their own lists stay as they are.
        for (site in listOf(OnlineSource.EroMe, OnlineSource.FikFap)) { assertEquals(clips.map { it.id }, ids(true, site)); assertEquals(clips.map { it.id }, ids(false, site)) }
        assertTrue("onlineWay" in Backup.SETTINGS)
    }

    @Test fun smallPicturesCanBeLeftOutAndTheLargestPutFirst() {
        fun clip(id: String, w: Int, h: Int) = Clip(id = id, hd = "https://x/$id.webp", sd = null, thumb = null, duration = 0.0, width = w, height = h, hasAudio = false, user = "", created = 0, sources = emptySet())
        val clips = listOf(clip("small", 428, 338), clip("tall", 720, 1280), clip("unknown", 0, 0), clip("wide", 1920, 1080), clip("mid", 640, 480))
        // The shorter side counts, so a tall and a wide clip are judged alike. What the site gives no size for is kept.
        assertEquals(listOf("tall", "unknown", "wide", "mid"), clips.filter { SizeFilter.ok(it, 480) }.map { it.id })
        assertEquals(listOf("tall", "unknown", "wide"), clips.filter { SizeFilter.ok(it, 720) }.map { it.id })
        assertEquals(listOf("unknown", "wide"), clips.filter { SizeFilter.ok(it, 1080) }.map { it.id })
        assertEquals(clips, clips.filter { SizeFilter.ok(it, 0) })
        // Most pixels first; the unknown one last.
        assertEquals(listOf("wide", "tall", "mid", "small", "unknown"), SizeFilter.largestFirst(clips).map { it.id })
        assertEquals("Any size", SizeFilter.label(0)); assertEquals("720p or more", SizeFilter.label(720))
    }

    @Test fun fullSizePreviewsAreScaledNotEnlarged() {
        // The longer side comes down to the limit, the shape is kept, and a small picture is left as it is.
        assertEquals(1080 to 607, ChanFrames.fit(1920, 1080)); assertEquals(607 to 1080, ChanFrames.fit(1080, 1920))
        assertEquals(480 to 360, ChanFrames.fit(480, 360)); assertEquals(1080 to 1080, ChanFrames.fit(0, 0)); assertEquals(1080 to 1, ChanFrames.fit(4000, 2))
        assertEquals(720 to 405, ChanFrames.fit(1920, 1080, 720))
    }

    @Test fun redGifsPicturesAreLeftOutUnlessAskedFor() {
        fun clip(id: String, file: String) = Clip(id = id, hd = "https://x/$file", sd = null, thumb = null, duration = 0.0, width = 10, height = 10, hasAudio = false, user = "", created = 0, sources = emptySet())
        val clips = listOf(clip("brightwave", "brightwave.mp4"), clip("stillone", "stillone.jpg"), clip("sx-12", "12.webp"), clip("4c-gif-9", "9.gif"), clip("ff-3", "3.mp4"))
        // Videos only on RedGifs by default; other sites' pictures stay, since that is what those sites hold.
        assertEquals(listOf("brightwave", "sx-12", "4c-gif-9", "ff-3"), clips.filter { SizeFilter.kind(it, redGifsPictures = false) }.map { it.id })
        assertEquals(clips, clips.filter { SizeFilter.kind(it, redGifsPictures = true) })
    }

    /** A page loaded a short while ago is shown again without asking the site: kept for ten minutes, also across the app being closed. */
    @Test fun loadedPagesAreKeptForAWhile() {
        fun clip(id: String) = Clip(id = id, hd = "https://x/$id.mp4", sd = null, thumb = "https://x/$id.jpg", duration = 3.0, width = 10, height = 20, hasAudio = true, user = "u", created = 5,
            sources = setOf("Discover"), tags = listOf("a", "b"), nicheIds = listOf("n1"))
        val dir = java.io.File(System.getProperty("java.io.tmpdir"), "rg-pages-" + System.nanoTime())
        try {
            var time = 1_000_000L
            val cache = PageCache(dir) { time }
            val feed = Feed.Tags(listOf("Sunset"))
            val key = cache.key(feed, OnlineOrder.Trending, 1, null, "salt")
            assertNull(cache.get(key))
            val page = OnlinePage(listOf(clip("one"), clip("two")), 1, 40, cursor = "next", more = true)
            cache.put(key, page)
            assertEquals(page, cache.get(key))
            // Another order, page, place to continue from, feed, or anything else the answer depends on: another page.
            for (other in listOf(cache.key(feed, OnlineOrder.New, 1, null, "salt"), cache.key(feed, OnlineOrder.Trending, 2, null, "salt"), cache.key(feed, OnlineOrder.Trending, 1, "c", "salt"),
                cache.key(Feed.Tags(listOf("Sunrise")), OnlineOrder.Trending, 1, null, "salt"), cache.key(feed, OnlineOrder.Trending, 1, null, "other"))) assertNull(cache.get(other))
            // The app closed and opened again: still there, as it was.
            val again = PageCache(dir) { time }
            assertEquals(page, again.get(key)); assertEquals(1, again.hits)
            // A page without a place to continue from or a "more" keeps that.
            val plain = OnlinePage(listOf(clip("three")), 2, 0)
            val key2 = cache.key(feed, OnlineOrder.Trending, 2, null, "salt")
            cache.put(key2, plain); assertEquals(plain, PageCache(dir) { time }.get(key2))
            // Ten minutes on: asked for again, in memory and from the folder alike.
            time += PageCache.KEEP_MS
            assertNull(cache.get(key)); assertNull(PageCache(dir) { time }.get(key2))
            // "Refresh" (and SFW mode, and signing out) forget everything at once.
            time += 1; cache.put(key, page); cache.clear()
            assertNull(cache.get(key)); assertNull(PageCache(dir) { time }.get(key)); assertTrue(dir.listFiles().isNullOrEmpty())
            // Without a folder it still works in memory.
            val mem = PageCache(null) { time }; mem.put(key, page); assertEquals(page, mem.get(key))
        } finally { dir.deleteRecursively() }
    }

    @Test fun videosOnlyKeepsVideosAndWebpOnEverySite() {
        fun clip(id: String, file: String?) = Clip(id = id, hd = file?.let { "https://x/$it" }, sd = null, thumb = null, duration = 0.0, width = 10, height = 10, hasAudio = false, user = "", created = 0, sources = emptySet())
        val clips = listOf(clip("brightwave", "brightwave.mp4"), clip("stillone", "stillone.jpg"), clip("sx-12", "12.webp"), clip("4c-gif-9", "9.gif"), clip("4c-gif-10", "10.webm"),
            clip("er-1", "1.png"), clip("rd-2", "2.gif?format=mp4"), clip("fromreddit", null), clip("mv", "a.MOV?x=1"), clip("jp", "b.jpeg"))
        // Video files and WebP stay; GIFs and still pictures go, whichever site they are from. Reddit's MP4 copy of a GIF,
        // and a clip whose video is only looked up when it is opened, are videos.
        assertEquals(listOf("brightwave", "sx-12", "4c-gif-10", "rd-2", "fromreddit", "mv"), clips.filter(SizeFilter::video).map { it.id })
    }

    @Test fun whatWasOpenedCanBeOpenedAgain() {
        val feeds = listOf(Feed.Tags(listOf("Night Sky", "Sunset")), Feed.Niche("slow-dance", "Slow Dance"), Feed.Performer("northlight"), Feed.Search("night sky over water"),
            Feed.Subreddit("gifs"), Feed.FikFapUser("someone"), Feed.FikFapTag("dance"), Feed.SexSearch("yoga"), Feed.EromeSearch("cute girl"), Feed.EromeUser("Some.One"),
            Feed.ChanThreads("dance", "wsg"), Feed.ChanThreads("", "wsg"), Feed.AllSites("night sky"), Feed.Collection("abc123", "Evenings out"))
        // Each comes back as the same feed after being written as a line and read again.
        for (f in feeds) {
            val e = HistoryEntry.of(f, 42L) ?: error("nothing kept for $f")
            assertEquals(f, HistoryEntry.parse(e.line())?.feed())
            assertEquals(f.title, HistoryEntry.parse(e.line())?.label)
        }
        // A site's own start list is nothing to come back to.
        for (f in listOf(Feed.MyNiches, Feed.ForYou, Feed.Search(""), Feed.SexSearch(""), Feed.EromeExplore(false), Feed.ChanThreads(""), Feed.AllSites(""), Feed.Related("abc", "x")))
            assertNull(HistoryEntry.of(f, 1L))
        // The newest first; opening the same thing again moves it up instead of listing it twice; old entries fall off the end.
        var list = emptyList<HistoryEntry>()
        list = HistoryEntry.add(list, HistoryEntry.of(Feed.SexSearch("yoga"), 1L)!!)
        list = HistoryEntry.add(list, HistoryEntry.of(Feed.Tags(listOf("Sunset")), 2L)!!)
        list = HistoryEntry.add(list, HistoryEntry.of(Feed.SexSearch("Yoga"), 3L)!!)
        assertEquals(listOf("Yoga", "#Sunset"), list.map { it.label })
        repeat(HistoryEntry.KEEP + 5) { list = HistoryEntry.add(list, HistoryEntry.of(Feed.Search("q$it"), 10L + it)!!) }
        assertEquals(HistoryEntry.KEEP, list.size)
        // Lines that aren't entries are skipped.
        assertNull(HistoryEntry.parse("")); assertNull(HistoryEntry.parse("1\tNoSuchSite\tx\tq\tx")); assertNull(HistoryEntry.parse("x\tRedGifs\tx\tq\tx"))
    }

    @Test fun saveToLastUsedOnlyWhereItStillFits() {
        val shelves = Shelf.all(listOf(LocalCollection("lc-1", "Outdoor", 0, 0)), listOf(RgCollection("c1", "Loops", 3, null)))
        // One of the app's own takes a clip from any site. A choice from before collections was a category: now the collection of that name.
        assertEquals("lc-1", SaveMode.lastTarget("col\nlc-1", shelves, canCollect = false)?.id)
        assertEquals("lc-1", SaveMode.lastTarget("cat\noutdoor", shelves, canCollect = false)?.id)
        assertEquals("c1", SaveMode.lastTarget("col\nc1", shelves, canCollect = true)?.id)
        // A collection that is only on RedGifs is no place for a clip from another site, and one that is gone is no place at all.
        assertNull(SaveMode.lastTarget("col\nc1", shelves, canCollect = false))
        assertNull(SaveMode.lastTarget("col\ngone", shelves, canCollect = true))
        assertNull(SaveMode.lastTarget(null, shelves, true)); assertNull(SaveMode.lastTarget("cat\n ", shelves, true)); assertNull(SaveMode.lastTarget("nonsense", shelves, true))
    }

    @Test fun sexComTagsComeFromTheDetailPage() {
        val fake = Fake { 200 to """<html><h1>In bed</h1><div><a href="/en/gifs?search=bed">bed</a> <a href="/x">@Some One</a>
            <a href="/y">R&amp;B</a><a href="/z">bed</a></div></section><section><a>not a tag</a></section>""" }
        assertEquals(listOf("bed", "Some One", "R&B"), SexComApi(fake.http).tags("778899"))
        assertEquals("/en/gifs/778899", fake.seen.single().url.encodedPath)
    }

    // ---- FikFap --------------------------------------------------------------------------

    private fun fikfapPost(id: Int, extra: String = "", duration: String = "null") = """{"postId":$id,"label":"Label $id","duration":$duration,"likesCount":12,"viewsCount":3456,
        "createdAt":"2025-10-21T00:49:00.306Z","publishedAt":"2025-10-21T00:50:37.143Z","sexualOrientation":"STRAIGHT",
        "thumbnailStreamUrl":"https://vz-5d293dac-178.b-cdn.net/vid$id/thumbnail.jpg",
        "videoStreamUrl":"https://vz-5d293dac-178.b-cdn.net/bcdn_token=t&expires=9&token_path=%2Fvid$id%2F/vid$id/playlist.m3u8",
        "hashtags":[{"label":"lesbian"},{"label":"outercourse"}],
        "author":{"username":"alinevs","isVerified":true,"thumbnailUrl":"https://x/y.jpg"}$extra}"""

    @Test fun fikFapPostsBecomeVideoClipsAndContinueAfterTheLast() {
        val fake = Fake { 200 to (1..21).joinToString(",", "[", "]") { fikfapPost(1000 + it) } }
        val api = FikFapApi(fake.http)
        val page = api.tagPosts("foo bar", null, 1)

        val req = fake.seen.single()
        assertEquals("api.fikfap.com", req.url.host)
        assertEquals(listOf("hashtags", "label", "foo bar", "posts"), req.url.pathSegments)
        assertEquals("21", req.url.queryParameter("amount"))
        assertNull(req.url.queryParameter("afterId"))
        assertEquals("2527cc30-c3c5-41be-b8bb-104b6ea7a206", req.header("Authorization-Anonymous"))
        assertEquals("false", req.header("IsLoggedIn"))
        assertEquals("https://fikfap.com", req.header("Origin"))
        assertEquals("https://fikfap.com/", req.header("Referer"))

        assertEquals(21, page.clips.size)
        assertEquals("1021", page.cursor)
        assertTrue(page.hasMore)
        val c = page.clips[0]
        assertEquals("ff-1001", c.id)
        assertTrue(Clip.validId(c.id))
        assertTrue(HlsSaver.isHls(c.hd!!))
        assertEquals("https://vz-5d293dac-178.b-cdn.net/vid1001/thumbnail.jpg", c.thumb)
        assertEquals("alinevs", c.user)
        assertTrue(c.verified)
        assertEquals(listOf("lesbian", "outercourse"), c.tags)
        assertEquals("Label 1001", c.description)
        assertEquals(0.0, c.duration, 0.0)
        assertEquals(3456L, c.views); assertEquals(12L, c.likes)
        assertEquals(listOf("straight"), c.sexuality)
        assertEquals(setOf("FikFap"), c.sources)
        assertEquals(1761007837L, c.created)
        assertFalse(c.isImage)

        api.userPosts("alinevs", page.cursor, 2)
        assertEquals(listOf("profile", "username", "alinevs", "posts"), fake.seen[1].url.pathSegments)
        assertEquals("1021", fake.seen[1].url.queryParameter("afterId"))
    }

    @Test fun fikFapShortPageEndsTheFeedAndAnMp4IsPreferred() {
        val posts = "[" + fikfapPost(5, ""","videoFileOriginalUrl":"https://cdn.example/5.mp4"""", duration = "11.5") + "," +
            """{"postId":6,"label":"no video","hashtags":[],"author":null}""" + "]"
        val page = FikFapApi(Fake { 200 to posts }.http).tagPosts("x", "9", 2)
        assertEquals(listOf("ff-5"), page.clips.map { it.id })
        assertEquals("https://cdn.example/5.mp4", page.clips[0].hd)
        assertEquals(11.5, page.clips[0].duration, 0.0)
        assertFalse(page.hasMore)
        assertEquals("ff-7", FikFapApi(Fake { 200 to fikfapPost(7) }.http).post("7")?.id)
    }

    @Test fun siteErrorsCarryTheStatusCode() {
        try {
            FikFapApi(Fake { 404 to """{"message":"Not Found"}""" }.http).userPosts("nope", null, 1)
            fail("expected an error")
        } catch (e: HttpException) { assertEquals(404, e.code) }
        // A hashtag the site doesn't have (it answers 404) is an empty list, not an error.
        val none = FikFapApi(Fake { 404 to """{"message":"Not Found"}""" }.http).tagPosts("nope", null, 1)
        assertTrue(none.clips.isEmpty() && !none.hasMore)
        try { FikFapApi(Fake { 500 to "{}" }.http).tagPosts("x", null, 1); fail("expected an error") } catch (e: HttpException) { assertEquals(500, e.code) }
    }

    // ---- Reddit --------------------------------------------------------------------------

    private val listing = """{"data":{"after":"t3_next","children":[
      {"kind":"t3","data":{"id":"1AbC","title":"A RedGifs link","author":"poster1","subreddit":"clips","created_utc":1700000000.0,"ups":50,
        "is_video":false,"url":"https://www.redgifs.com/watch/HappyBlueWhale","domain":"redgifs.com",
        "preview":{"images":[{"source":{"url":"https://external-preview.redd.it/big.jpg","width":1080,"height":1920},
          "resolutions":[{"url":"https://external-preview.redd.it/108.jpg","width":108,"height":192},{"url":"https://external-preview.redd.it/320.jpg","width":320,"height":569},
            {"url":"https://external-preview.redd.it/640.jpg","width":640,"height":1138},{"url":"https://external-preview.redd.it/960.jpg","width":960,"height":1707}]}],
          "reddit_video_preview":{"fallback_url":"https://v.redd.it/prev/DASH_480.mp4","duration":9,"width":480,"height":854}}}},
      {"kind":"t3","data":{"id":"2def","title":"Hosted video","author":"poster2","subreddit":"videos","created_utc":1700000100.0,"ups":7,
        "is_video":true,"url":"https://v.redd.it/xyz",
        "secure_media":{"reddit_video":{"fallback_url":"https://v.redd.it/xyz/DASH_720.mp4?source=fallback","duration":14,"width":720,"height":1280,"has_audio":true}}}},
      {"kind":"t3","data":{"id":"3ghi","title":"A GIF","author":"[deleted]","subreddit":"gifs","created_utc":1700000200.0,"ups":3,
        "is_video":false,"url":"https://i.redd.it/pic.gif",
        "preview":{"images":[{"source":{"url":"https://preview.redd.it/pic.gif?format=png8&s=1","width":400,"height":300},"resolutions":[],
          "variants":{"mp4":{"source":{"url":"https://preview.redd.it/pic.gif?format=mp4&s=2","width":400,"height":300}}}}]}}},
      {"kind":"t3","data":{"id":"4jkl","title":"Just a photo","author":"p","subreddit":"pics","created_utc":1.0,"is_video":false,"url":"https://i.redd.it/photo.jpg",
        "preview":{"images":[{"source":{"url":"https://preview.redd.it/photo.jpg","width":1,"height":1},"resolutions":[]}]}}},
      {"kind":"t3","data":{"id":"5mno","title":"Text only","author":"p","subreddit":"ask","created_utc":1.0,"is_self":true,"is_video":false,"url":"https://www.reddit.com/r/ask/comments/5mno/"}},
      {"kind":"t3","data":{"id":"6pqr","title":"Crosspost","author":"poster6","subreddit":"reposts","created_utc":1700000300.0,"is_video":false,"url":"/r/videos/comments/2def/",
        "crosspost_parent_list":[{"id":"2def","is_video":true,"url":"https://v.redd.it/xyz",
          "secure_media":{"reddit_video":{"fallback_url":"https://v.redd.it/xyz/DASH_720.mp4?source=fallback","duration":14,"width":720,"height":1280}}}]}},
      {"kind":"t1","data":{"id":"comment"}}
    ]}}"""

    @Test fun redditListingKeepsOnlyPostsWithSomethingToPlay() {
        val store = Store()
        val fake = Fake { req ->
            if (req.url.encodedPath == "/api/v1/access_token") 200 to """{"access_token":"app-token","expires_in":3600}"""
            else 200 to (if (req.url.queryParameter("after") == null) listing else """{"data":{"after":null,"children":[]}}""")
        }
        val page = RedditApi(store, fake.http).listing(Feed.Subreddit("clips+videos"), OnlineOrder.TopWeek, null, 1)

        // Not signed in: an app-only token with the client ID as the user name and no password.
        val token = fake.seen[0]
        assertEquals("www.reddit.com", token.url.host)
        assertEquals(okhttp3.Credentials.basic("client123", ""), token.header("Authorization"))
        assertEquals("app-token", store.redditAccess)
        val get = fake.seen[1]
        assertEquals("oauth.reddit.com", get.url.host)
        assertEquals("/r/clips+videos/top", get.url.encodedPath)
        assertEquals("week", get.url.queryParameter("t"))
        assertEquals("1", get.url.queryParameter("raw_json"))
        assertEquals("100", get.url.queryParameter("limit"))
        assertEquals("Bearer app-token", get.header("Authorization"))
        assertEquals(RedditApi.USER_AGENT, get.header("User-Agent"))
        assertNull(get.header("Referer")); assertNull(get.header("Origin"))
        // Few playable posts: it reads on from where the first answer ended.
        assertEquals("t3_next", fake.seen[2].url.queryParameter("after"))

        assertEquals(listOf("happybluewhale", "rd-2def", "rd-3ghi", "rd-6pqr"), page.clips.map { it.id })
        assertFalse(page.hasMore)
        val rg = page.clips[0]
        assertNull(rg.hd); assertNull(rg.sd)
        // The preview for a tile: the smallest that is at least 600 px wide, not the 320 px one.
        assertEquals("https://external-preview.redd.it/640.jpg", rg.thumb)
        assertEquals("A RedGifs link", rg.description)
        assertEquals(setOf("Reddit"), rg.sources)
        val video = page.clips[1]
        assertEquals("https://v.redd.it/xyz/DASH_720.mp4?source=fallback", video.hd)
        assertEquals(14.0, video.duration, 0.0)
        assertEquals(720, video.width); assertEquals(1280, video.height)
        assertEquals("poster2", video.user)
        assertEquals(listOf("videos"), video.tags)
        assertEquals("Hosted video", video.description)
        assertEquals(1700000100L, video.created)
        assertFalse(video.hasAudio)
        val gif = page.clips[2]
        assertEquals("https://preview.redd.it/pic.gif?format=mp4&s=2", gif.hd)
        assertFalse(gif.isImage)
        assertEquals("", gif.user)
        assertEquals("https://v.redd.it/xyz/DASH_720.mp4?source=fallback", page.clips[3].hd)
    }

    @Test fun redditSignedInUsesTheRefreshTokenAndRetriesOnce() {
        val store = Store(redditAccess = "stale", redditAccessExp = Long.MAX_VALUE / 2, redditRefresh = "refresh-1", redditUser = "me_user")
        var tokens = 0
        val fake = Fake { req ->
            when {
                req.url.encodedPath == "/api/v1/access_token" -> { tokens++; 200 to """{"access_token":"fresh","expires_in":86400}""" }
                req.header("Authorization") == "Bearer stale" -> 401 to "{}"
                else -> 200 to """{"data":{"after":null,"children":[]}}"""
            }
        }
        val page = RedditApi(store, fake.http).listing(Feed.RedditSaved, OnlineOrder.Trending, null, 1)
        assertTrue(page.clips.isEmpty())
        assertEquals(1, tokens)
        assertEquals("fresh", store.redditAccess)
        assertEquals("refresh-1", store.redditRefresh)
        assertEquals("/user/me_user/saved", fake.seen.last().url.encodedPath)
        assertEquals("Bearer fresh", fake.seen.last().header("Authorization"))
    }

    @Test fun redditWithoutAClientIdSaysSo() {
        try {
            RedditApi(Store(redditClientId = null), Fake { 200 to "{}" }.http).listing(Feed.RedditHome, OnlineOrder.New, null, 1)
            fail("expected an error")
        } catch (e: RedditAuthException) { assertTrue(e.message!!.contains("client ID")) }
    }

    @Test fun redditSignInAddressAndCodeExchange() {
        val url = okhttp3.HttpUrl.Companion.run { RedditApi.authorizeUrl("client123", "st4te").toHttpUrl() }
        assertEquals("/api/v1/authorize.compact", url.encodedPath)
        assertEquals("client123", url.queryParameter("client_id"))
        assertEquals("code", url.queryParameter("response_type"))
        assertEquals("st4te", url.queryParameter("state"))
        assertEquals("redgrab://reddit", url.queryParameter("redirect_uri"))
        assertEquals("permanent", url.queryParameter("duration"))
        assertEquals("identity read history mysubreddits", url.queryParameter("scope"))

        val store = Store()
        val fake = Fake { req ->
            if (req.url.encodedPath == "/api/v1/access_token") 200 to """{"access_token":"a1","refresh_token":"r1","expires_in":86400}"""
            else 200 to """{"name":"me_user"}"""
        }
        assertEquals("me_user", RedditApi(store, fake.http).exchangeCode("the-code"))
        assertEquals("r1", store.redditRefresh)
        assertEquals("me_user", store.redditUser)
        val form = fake.seen[0].body as okhttp3.FormBody
        val sent = (0 until form.size).associate { form.name(it) to form.value(it) }
        assertEquals(mapOf("grant_type" to "authorization_code", "code" to "the-code", "redirect_uri" to "redgrab://reddit"), sent)

        // Signing out withdraws the lasting sign-in at Reddit, as its documentation asks: the token in the form, the app named as when signing in.
        val bye = Fake { 204 to "" }
        assertTrue(RedditApi(store, bye.http).revoke("r1"))
        val out = bye.seen.single()
        assertEquals("POST", out.method)
        assertEquals("https://www.reddit.com/api/v1/revoke_token", out.url.toString())
        assertEquals(okhttp3.Credentials.basic("client123", ""), out.header("Authorization"))
        val gone = out.body as okhttp3.FormBody
        assertEquals(mapOf("token" to "r1", "token_type_hint" to "refresh_token"), (0 until gone.size).associate { gone.name(it) to gone.value(it) })
        assertFalse(RedditApi(store, Fake { 401 to "" }.http).revoke("r1"))
    }

    @Test fun redgifsIdsAreReadOnlyFromVideoLinks() {
        assertEquals("happybluewhale", RedditApi.redgifsId("https://www.redgifs.com/watch/HappyBlueWhale"))
        assertEquals("happybluewhale", RedditApi.redgifsId("https://v3.redgifs.com/watch/happybluewhale#rel=user"))
        assertEquals("happybluewhale", RedditApi.redgifsId("https://redgifs.com/ifr/happybluewhale"))
        assertNull(RedditApi.redgifsId("https://i.redgifs.com/i/happybluewhale.jpg"))
        assertNull(RedditApi.redgifsId("https://www.redgifs.com/users/someone"))
        assertNull(RedditApi.redgifsId("https://notredgifs.com/watch/happybluewhale"))
        assertNull(RedditApi.redgifsId("/r/videos/comments/2def/"))
    }

    // ---- EroMe -------------------------------------------------------------------------

    private val eromeAlbum = """<html><head><meta property="og:title" content="Rock &amp; roll"></head><body>
        <div class="user-profile clearfix"><a id="user_name" href="https://www.erome.com/Some%20One">Some One</a>
          <p class="mt-10" id="tags"><a href="https://www.erome.com/search?q=%23first+tag">#first tag</a> <a href="https://www.erome.com/search?q=second">second</a></p></div>
        <div class="media-group" id="1"><div class="video"><video id="video_1" class="video-js" controls preload="none" poster="https://s11.erome.com/1234/NQgdlWvk/j7jlzmYB.jpg?v=1710720116">
          <source src="https://v11.erome.com/1234/NQgdlWvk/j7jlzmYB_480p.mp4" type='video/mp4' label='SD' res='480'></video></div></div>
        <div class="media-group" id="2"><div class="img"><img class="img-front lasyload" data-src="https://s11.erome.com/1234/NQgdlWvk/photo.jpg?v=1710720116"></div></div>
        <div class="media-group" id="3"><div class="video"><video id="video_3"><source src="https://v11.erome.com/1234/NQgdlWvk/Other_720p.mp4"></video></div></div>
        </body></html>"""

    @Test fun eromeSearchOpensAlbumsAndKeepsTheirVideos() {
        // 36 albums on the first list page (each linked twice, as on the site), so a second list page is expected later.
        val ids = (1..36).map { "Album%02d".format(it) }
        val fake = Fake { req ->
            when (req.url.pathSegments.first()) {
                "search" -> 200 to ids.joinToString("") { """<a class="album-link" href="https://www.erome.com/a/$it"></a><a href="https://www.erome.com/a/$it">t</a>""" }
                "a" -> if (req.url.pathSegments[1] == "Album02") 410 to "<h1>Album deleted</h1>" else 200 to eromeAlbum
                else -> 404 to ""
            }
        }
        val page = EromeApi(fake.http, pauseMs = 0).search(" cute girl ", null, 1)

        assertEquals("/search", fake.seen[0].url.encodedPath)
        assertEquals("cute girl", fake.seen[0].url.queryParameter("q"))
        assertEquals("1", fake.seen[0].url.queryParameter("page"))
        assertEquals("https://www.erome.com/", fake.seen[0].header("Referer"))
        assertNull(fake.seen[0].header("Origin"))
        // One list page, then albums until there are enough clips or five requests were made.
        assertEquals(listOf("/search", "/a/Album01", "/a/Album02", "/a/Album03", "/a/Album04"), fake.seen.map { it.url.encodedPath })
        assertEquals(6, page.clips.size) // two videos in each of three albums; the deleted album and the photo are left out
        assertEquals("2|" + ids.drop(4).joinToString(","), page.cursor)
        assertTrue(page.hasMore)

        val c = page.clips[0]
        assertTrue(c.id, Regex("er-album01-[0-9a-f]{10}").matches(c.id))
        assertTrue(Clip.validId(c.id))
        assertEquals(OnlineSource.EroMe, OnlineSource.of(c.id))
        assertEquals("https://v11.erome.com/1234/NQgdlWvk/j7jlzmYB_480p.mp4", c.hd)
        assertEquals("https://s11.erome.com/1234/NQgdlWvk/j7jlzmYB.jpg?v=1710720116", c.thumb)
        assertEquals("Rock & roll", c.description)
        assertEquals("Some One", c.user)
        assertEquals(listOf("first tag", "second"), c.tags)
        assertEquals(1710720116L, c.created)
        assertEquals(setOf("EroMe"), c.sources)
        assertFalse(c.isImage)
        assertNull(page.clips[1].thumb)
        assertEquals(6, page.clips.map { it.id }.toSet().size)

        // The next page carries on with the albums that weren't opened.
        val more = EromeApi(fake.http, pauseMs = 0).search("cute girl", page.cursor, 2)
        assertEquals("/a/Album05", fake.seen[5].url.encodedPath)
        assertTrue(more.cursor!!.startsWith("2|Album"))
    }

    @Test fun eromeUserPageEndsWhenTheListDoes() {
        val fake = Fake { req ->
            if (req.url.pathSegments.first() == "a") 200 to eromeAlbum
            else 200 to """<a href="https://www.erome.com/a/OnlyOne"></a><a href="https://www.erome.com/a/OnlyOne"></a>"""
        }
        val page = EromeApi(fake.http, pauseMs = 0).user("Some.One-1", null, 1)
        assertEquals("/Some.One-1", fake.seen[0].url.encodedPath)
        assertEquals("posts", fake.seen[0].url.queryParameter("t"))
        assertEquals(2, page.clips.size)
        assertNull(page.cursor)
        assertFalse(page.hasMore)
    }

    @Test fun eromeBotCheckIsReportedNotRetried() {
        val fake = Fake { 200 to "<html><head><title>Please wait a few moments</title></head></html>" }
        try { EromeApi(fake.http, pauseMs = 0).search("x", null, 1); fail("expected the check to be reported") }
        catch (e: SiteBlockedException) { assertTrue(e.message!!.contains("bot check")) }
        assertEquals(1, fake.seen.size)
    }

    // ---- 4chan --------------------------------------------------------------------------

    private val catalog = """[
      {"page":1,"threads":[
        {"no":100,"sticky":1,"sub":"Rules","com":"Read them","tim":1700000000000001,"ext":".png","images":0},
        {"no":201,"sub":"Dance &amp; music","com":"post yours<br>please","tim":1700000000000002,"ext":".webm","images":12},
        {"no":202,"com":"<span class=\"quote\">&gt;dance</span> party thread","images":3},
        {"no":203,"sub":"Text only","com":"nothing here","images":0}]},
      {"page":2,"threads":[{"no":204,"sub":"Cats","com":"meow","tim":1700000000000003,"ext":".gif","images":1}]}
    ]"""

    private fun thread(no: Int) = """{"posts":[
      {"no":$no,"sub":"Dance &amp; music","com":"post yours","tim":${no}0001,"ext":".webm","w":640,"h":360,"time":1700001000,"filename":"a"},
      {"no":${no}1,"com":"reply without a file","time":1700001100},
      {"no":${no}2,"tim":${no}0002,"ext":".jpg","w":10,"h":10,"time":1700001200},
      {"no":${no}3,"tim":${no}0003,"ext":".gif","w":200,"h":100,"time":1700001300},
      {"no":${no}4,"tim":${no}0004,"ext":".mp4","w":720,"h":1280,"time":1700001400},
      {"no":${no}5,"tim":${no}0005,"ext":".webm","w":1,"h":1,"time":1700001500,"filedeleted":1}
    ]}"""

    @Test fun fourChanCatalogIsFilteredAndThreadsBecomeClips() {
        val fake = Fake { req ->
            val last = req.url.pathSegments.last()
            when {
                last == "catalog.json" -> 200 to catalog
                last == "202.json" -> 404 to "" // gone since the catalog was read
                else -> 200 to thread(last.removeSuffix(".json").toInt())
            }
        }
        val page = FourChanApi(fake.http, pauseMs = 0).threads(" DANCE ", null, 1)

        assertEquals("a.4cdn.org", fake.seen[0].url.host)
        assertEquals(listOf("/gif/catalog.json", "/gif/thread/201.json", "/gif/thread/202.json"), fake.seen.map { it.url.encodedPath })
        assertNull(fake.seen[0].header("Referer")); assertNull(fake.seen[0].header("Origin"))
        // Thread 201 has a WebM, a GIF and an MP4; the photo, the deleted file and the text reply are left out.
        assertEquals(listOf("4c-gif-2010001", "4c-gif-2010003", "4c-gif-2010004"), page.clips.map { it.id })
        assertNull(page.cursor)
        assertFalse(page.hasMore)
        val c = page.clips[0]
        assertTrue(Clip.validId(c.id))
        assertEquals(OnlineSource.FourChan, OnlineSource.of(c.id))
        assertEquals("https://i.4cdn.org/gif/2010001.webm", c.hd)
        assertEquals("https://i.4cdn.org/gif/2010001s.jpg", c.thumb)
        assertEquals("Dance & music", c.description)
        assertEquals(640, c.width); assertEquals(360, c.height)
        assertEquals(1700001000L, c.created)
        assertEquals(setOf("4chan"), c.sources)
        assertFalse(c.isImage)
        assertEquals("webm", c.fileExt)
        assertTrue(OnlineSource.keepsOwnFile(c))
        assertTrue(page.clips[1].isImage)
        assertFalse(page.clips[1].hasAudio)

        // No search: every thread with files, in the catalog's order, except pinned ones; the rest waits in the cursor.
        val all = FourChanApi(Fake { req -> if (req.url.pathSegments.last() == "catalog.json") 200 to catalog else 200 to """{"posts":[]}""" }.http, pauseMs = 0)
            .threads("", null, 1)
        assertTrue(all.clips.isEmpty())
        assertNull(all.cursor) // 201, 202 and 204 were all opened within the request limit
        // Continuing: threads are opened until there are enough clips (here four threads of three); the rest stays in the cursor.
        val next = FourChanApi(fake.http, pauseMs = 0).threads("", "204,205,206,207,208", 2)
        assertEquals(12, next.clips.size)
        assertEquals("208", next.cursor)
        assertTrue(next.hasMore)
    }

    @Test fun fourChanBoardsAreListedAndABoardIsAskedByName() {
        val fake = Fake { req ->
            when (req.url.pathSegments.last()) {
                "boards.json" -> 200 to """{"boards":[{"board":"gif","title":"Adult GIF","ws_board":0},{"board":"wsg","title":"Worksafe GIF","ws_board":1},
                    {"board":"../x","title":"bad","ws_board":0},{"board":"hr","title":"High Resolution &amp; more","ws_board":0}]}"""
                "catalog.json" -> 200 to catalog
                else -> 200 to thread(req.url.pathSegments.last().removeSuffix(".json").toInt())
            }
        }
        // A board whose name couldn't be part of an address is left out.
        assertEquals(listOf(FourChanApi.Board("gif", "Adult GIF", true), FourChanApi.Board("wsg", "Worksafe GIF", false), FourChanApi.Board("hr", "High Resolution & more", true)),
            FourChanApi(fake.http, pauseMs = 0).boards())
        assertEquals("/boards.json", fake.seen.single().url.encodedPath)
        // Another board: its catalog, its threads, its files; the clip's ID carries the board.
        val page = FourChanApi(fake.http, "wsg", pauseMs = 0).threads("", null, 1)
        assertEquals("/wsg/catalog.json", fake.seen[1].url.encodedPath)
        assertTrue(fake.seen.drop(2).all { it.url.encodedPath.startsWith("/wsg/thread/") })
        assertTrue(page.clips.isNotEmpty() && page.clips.all { it.id.startsWith("4c-wsg-") && it.hd!!.startsWith("https://i.4cdn.org/wsg/") && Clip.validId(it.id) })
        // A board name that isn't one falls back to /gif/ rather than going into an address.
        FourChanApi(fake.http, "../../etc", pauseMs = 0).threads("", null, 1)
        assertEquals("/gif/catalog.json", fake.seen.last { it.url.pathSegments.last() == "catalog.json" }.url.encodedPath)
    }

    @Test fun eromeExploreListsAlbumsLikeASearchDoes() {
        val fake = Fake { req ->
            when (req.url.pathSegments.first()) {
                "explore" -> 200 to """<a href="https://www.erome.com/a/Album01">t</a><a href="https://www.erome.com/a/Album03">t</a>"""
                "a" -> 200 to eromeAlbum
                else -> 404 to ""
            }
        }
        val hot = EromeApi(fake.http, pauseMs = 0).explore(newest = false, cursor = null, page = 1)
        assertEquals("/explore", fake.seen[0].url.encodedPath)
        assertEquals("1", fake.seen[0].url.queryParameter("page"))
        assertTrue(hot.clips.isNotEmpty() && hot.clips.all { it.id.startsWith("er-") })
        fake.seen.clear()
        EromeApi(fake.http, pauseMs = 0).explore(newest = true, cursor = null, page = 1)
        assertEquals("/explore/new", fake.seen[0].url.encodedPath)
    }

    @Test fun onlyPicturesAnd4chanFilesAreKeptAsTheirOwnFile() {
        assertTrue(OnlineSource.keepsOwnFile(clip("sx-1", "https://imagex1.sx.cdn.live/a/1.webp")))
        assertTrue(OnlineSource.keepsOwnFile(clip("4c-gif-1", "https://i.4cdn.org/gif/1.mp4")))
        assertFalse(OnlineSource.keepsOwnFile(clip("er-a-0123456789", "https://v1.erome.com/1/a/x_720p.mp4")))
        assertFalse(OnlineSource.keepsOwnFile(clip("ff-1", "https://x.b-cdn.net/v/playlist.m3u8")))
        assertFalse(OnlineSource.keepsOwnFile(clip("abc", "https://media.redgifs.com/Abc.mp4")))
        assertEquals(setOf("Discover", "Reddit", "FikFap", "sex.com", "EroMe", "4chan"), OnlineSource.SAVED_LABELS)
    }

    // ---- what's typed in the search box -------------------------------------------------

    @Test fun typedTextOpensTheRightFeed() {
        assertEquals(Feed.Search("big"), Feed.fromQuery(OnlineSource.RedGifs, " big "))
        assertEquals(Feed.Subreddit("videos"), Feed.fromQuery(OnlineSource.Reddit, "r/videos"))
        assertEquals(Feed.Subreddit("videos"), Feed.fromQuery(OnlineSource.Reddit, " /r/videos/ "))
        assertEquals(Feed.Subreddit("a+b_c"), Feed.fromQuery(OnlineSource.Reddit, "a+b_c"))
        assertEquals(Feed.RedditUser("some-one"), Feed.fromQuery(OnlineSource.Reddit, "u/some-one"))
        assertEquals(Feed.RedditHome, Feed.fromQuery(OnlineSource.Reddit, "  "))
        assertEquals(Feed.FikFapTag("foo-bar"), Feed.fromQuery(OnlineSource.FikFap, "#foo-bar"))
        assertEquals(Feed.FikFapUser("Hot-sauce-34"), Feed.fromQuery(OnlineSource.FikFap, "@Hot-sauce-34"))
        assertEquals(Feed.SexSearch("bed"), Feed.fromQuery(OnlineSource.SexCom, "bed"))
        assertEquals(Feed.EromeSearch("cute girl"), Feed.fromQuery(OnlineSource.EroMe, " cute girl "))
        assertEquals(Feed.EromeUser("Some.One-1"), Feed.fromQuery(OnlineSource.EroMe, "@Some.One-1/?x"))
        assertEquals(Feed.ChanThreads("dance"), Feed.fromQuery(OnlineSource.FourChan, "dance"))
        // EroMe and sex.com list something by themselves: EroMe its "explore" page, sex.com its most liked GIFs.
        assertEquals(Feed.EromeExplore(false), Feed.home(OnlineSource.EroMe))
        assertEquals(Feed.EromeExplore(false), Feed.fromQuery(OnlineSource.EroMe, " "))
        assertFalse(Feed.home(OnlineSource.EroMe).needsQuery)
        assertFalse(Feed.home(OnlineSource.FourChan).needsQuery)
        assertTrue(Feed.home(OnlineSource.FikFap).needsQuery)
        assertFalse(Feed.home(OnlineSource.SexCom).needsQuery)
        // 4chan: a board other than /gif/ is part of the feed and of its title.
        assertEquals("/gif/", Feed.ChanThreads("").title)
        assertEquals("/wsg/ dance", Feed.ChanThreads("dance", "wsg").title)
        assertFalse(Feed.home(OnlineSource.Reddit).needsQuery)
        // What a feed puts in the search box opens the same feed again (that's how "recent" works).
        for (f in listOf(Feed.Subreddit("videos"), Feed.RedditUser("x"), Feed.FikFapTag("t"), Feed.FikFapUser("u"), Feed.SexSearch("q"),
            Feed.EromeSearch("q"), Feed.EromeUser("u"), Feed.ChanThreads("q"))) {
            assertEquals(f, Feed.fromQuery(f.source, f.query))
        }
    }

    // ---- streams ------------------------------------------------------------------------

    @Test fun streamSaverTakesTheBestVersionAndReadsItsPiecesInOrder() {
        val base = "https://vz-1-178.b-cdn.net/bcdn_token=t&expires=9/vid"
        val fake = Fake { req ->
            val name = req.url.pathSegments.takeLast(2).joinToString("/")
            when {
                name == "vid/playlist.m3u8" -> 200 to "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=480x854\n480p/video.m3u8\n" +
                    "#EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=720x1280,CODECS=\"avc1.64001f,mp4a.40.2\"\n720p/video.m3u8\n"
                name == "720p/video.m3u8" -> 200 to "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\nvideo0.ts\n#EXTINF:2.5,\nvideo1.ts\n#EXT-X-ENDLIST\n"
                name == "720p/video0.ts" -> 200 to "AAAA"
                name == "720p/video1.ts" -> 200 to "BB"
                else -> 404 to ""
            }
        }
        val dir = File(System.getProperty("java.io.tmpdir"), "hls-test-${System.nanoTime()}")
        var bytes = 0
        val totals = ArrayList<Long>()
        try {
            // On a computer there's no Android to repack the pieces, so it stops there; everything before is real.
            runBlocking { HlsSaver.save(fake.http, "$base/playlist.m3u8", dir, "ff-1-hd", onTotal = { totals += it }) { bytes += it } }
            fail("expected the repacking step to be unavailable off the phone")
        } catch (e: HlsSaver.Unsupported) {
        } finally { dir.deleteRecursively() }
        fun names(method: String) = fake.seen.filter { it.method == method }.map { it.url.pathSegments.takeLast(2).joinToString("/") }
        assertEquals(listOf("vid/playlist.m3u8", "720p/video.m3u8", "720p/video0.ts", "720p/video1.ts"), names("GET"))
        // Each piece is first asked for its size, without downloading it.
        assertEquals(setOf("720p/video0.ts", "720p/video1.ts"), names("HEAD").toSet())
        assertEquals(6, bytes)
        // This server gave no sizes, so the total was estimated from the pieces as they came: 4 of 2 pieces → 8, then all 6.
        assertEquals(listOf(8L, 6L), totals)
        assertTrue(fake.seen.all { it.header("Referer") == "https://fikfap.com/" && it.header("Origin") == "https://fikfap.com" })
    }

    @Test fun protectedAndLiveStreamsAreRefused() {
        fun save(playlist: String) = runBlocking {
            HlsSaver.save(Fake { 200 to playlist }.http, "https://x.b-cdn.net/v/playlist.m3u8", File(System.getProperty("java.io.tmpdir"), "hls-test-x"), "t") { }
        }
        for (bad in listOf(
            "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:4,\na.ts\n#EXT-X-ENDLIST\n",
            "#EXTM3U\n#EXTINF:4,\na.ts\n", // no end marker: still being broadcast
        )) {
            try { save(bad); fail("expected a refusal") } catch (e: HlsSaver.Unsupported) { }
        }
    }

    @Test fun redGifsOpensOnYourNichesWithForYouBehindIt() {
        // The home is the mix of followed niches; "For you" is what takes over when you follow none.
        assertEquals(Feed.MyNiches, Feed.home(OnlineSource.RedGifs))
        // It takes the three orders a niche has.
        assertEquals(listOf(OnlineOrder.Trending, OnlineOrder.New, OnlineOrder.TopAll), Feed.MyNiches.orders)
        assertTrue(!Feed.MyNiches.numbered && !Feed.MyNiches.needsQuery)
        assertEquals(OnlineSource.RedGifs, Feed.ForYou.source)
        // One order only, pages numbered, nothing to type first.
        assertTrue(Feed.ForYou.orders.isEmpty() && Feed.ForYou.numbered && !Feed.ForYou.needsQuery)
        // An empty search is still the general feed.
        assertEquals(Feed.Search(""), Feed.fromQuery(OnlineSource.RedGifs, " "))
    }
}
