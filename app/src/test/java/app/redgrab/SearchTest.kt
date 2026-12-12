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
import org.junit.Test
import java.io.File

/** Search suggestions from the lists kept on the phone, the every-tag search and the content filter. */
class SearchTest {

    private class Fake(val answer: (Request) -> Pair<Int, String>) {
        val seen: MutableList<Request> = java.util.concurrent.CopyOnWriteArrayList()
        val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            seen += req
            val (code, body) = answer(req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        fun api() = RedGifsApi("token", "TestBrowser/1.0", http)
    }

    private val tags = listOf(
        Known("Amateur", 10_000_000), Known("BDSM", 900_000), Known("Sensual", 400_000), Known("Big Tits", 6_800_000), Known("Big Ass", 3_000_000),
        Known("Blonde", 2_000_000), Known("Blowjob", 5_000_000), Known("Sensual Blowjob", 20_000), Known("Dancing", 140_000), Known("Pole Dancing", 9_000),
        Known("Gay", 700_000), Known("Abs", 50_000),
    )
    private val names = tags.associate { Suggest.norm(it.name) to it.name }

    @Test fun suggestionsAreOnlyThingsThatExistClosestFirst() {
        // Names that start with what was typed come before names that only have it in a later word; the most used first.
        assertEquals(listOf("Blowjob", "Blonde", "Sensual Blowjob"), Suggest.rank(tags, "bl", 5).map { it.name })
        assertEquals(listOf("Dancing", "Pole Dancing"), Suggest.rank(tags, " DAN ", 5).map { it.name })
        // The name itself wins over longer names.
        assertEquals(listOf("Sensual", "Sensual Blowjob"), Suggest.rank(tags, "sensual", 5).map { it.name })
        // Inside a word only from three letters on ("ab" must not bring up everything with "ab" in it).
        assertEquals(listOf("Abs"), Suggest.rank(tags, "ab", 5).map { it.name })
        assertEquals(listOf("Amateur"), Suggest.rank(tags, "ateu", 5).map { it.name })
        // Nothing made up: no match, no suggestion.
        assertTrue(Suggest.rank(tags, "zzz", 5).isEmpty())
        assertTrue(Suggest.rank(tags, "", 5).isEmpty())
        assertEquals(2, Suggest.rank(tags, "b", 2).size)
    }

    @Test fun aQueryOfSeveralWordsIsReadAsTags() {
        assertEquals(listOf("BDSM", "Sensual"), Suggest.asTags(names, "bdsm sensual"))
        assertEquals(listOf("BDSM", "Sensual"), Suggest.asTags(names, "  #BDSM,  sensual "))
        // The longest tag wins: "big tits", not "big" + "tits".
        assertEquals(listOf("Big Tits", "Blonde"), Suggest.asTags(names, "big tits blonde"))
        assertEquals(listOf("Sensual Blowjob", "Blonde"), Suggest.asTags(names, "sensual blowjob blonde"))
        // One tag alone is an ordinary search; a word that is no tag means it isn't a row of tags.
        assertNull(Suggest.asTags(names, "big tits"))
        assertNull(Suggest.asTags(names, "bdsm candlelight"))
        assertNull(Suggest.asTags(names, ""))
        // The same tag twice counts once.
        assertNull(Suggest.asTags(names, "bdsm bdsm"))
    }

    @Test fun halfTypedSearchesAreCompletedWithTags() {
        // The words that already are tags stay; the last one is finished with tags that exist.
        assertEquals(listOf(listOf("BDSM", "Sensual"), listOf("BDSM", "Sensual Blowjob")), Suggest.combos(names, tags, "bdsm sen", 3))
        assertEquals(listOf(listOf("Big Tits", "Blowjob"), listOf("Big Tits", "Blonde"), listOf("Big Tits", "Sensual Blowjob")), Suggest.combos(names, tags, "big tits bl", 3))
        // A finished row of tags is offered as it stands, first.
        assertEquals(listOf("BDSM", "Sensual"), Suggest.combos(names, tags, "bdsm sensual", 3).first())
        // One word, or a first word that is no tag: nothing to combine.
        assertTrue(Suggest.combos(names, tags, "bdsm", 3).isEmpty())
        assertTrue(Suggest.combos(names, tags, "candle sen", 3).isEmpty())
    }

    @Test fun theListsAreStoredAndReadBack() {
        val file = File.createTempFile("index", ".tsv").also { it.delete() }
        try {
            val index = SearchIndex(file)
            index.load()
            assertFalse(index.ready)
            val niches = listOf(Known("Slow Dance", 637_380, "slow-dance", listOf("straight", "lesbian")), Known("Odd\tName", 3, "odd", emptyList()))
            index.store(tags, niches)
            assertTrue(index.ready)
            val again = SearchIndex(file).also { it.load() }
            assertEquals(tags, again.tags)
            assertEquals(listOf(niches[0], Known("Odd Name", 3, "odd", emptyList())), again.niches)
            assertEquals("Big Tits", again.tagNames["big tits"])
            // A failed read of one list (empty) keeps what was stored.
            again.store(emptyList(), emptyList())
            assertEquals(tags.size, SearchIndex(file).also { it.load() }.tags.size)
            again.store(listOf(Known("Only", 1)), emptyList())
            val third = SearchIndex(file).also { it.load() }
            assertEquals(listOf(Known("Only", 1)), third.tags)
            assertEquals(2, third.niches.size)
        } finally { file.delete(); File(file.path + ".tmp").delete() }
    }

    @Test fun theTagAndNicheListsAreReadFromTheSite() = runBlocking {
        val fake = Fake { req ->
            when (req.url.encodedPath) {
                "/v1/tags" -> 200 to """{"tags":[{"name":"Amateur","count":10803232},{"name":" Ass ","count":7808765},{"name":"","count":4}]}"""
                "/v2/niches/search" -> {
                    val page = req.url.queryParameter("page")!!.toInt()
                    200 to """{"page":$page,"pages":2,"total":3,"niches":[{"id":"n$page","name":"Niche $page","gifs":5,"subscribers":${10 - page},"tags":[],"preferences":["straight"]}]}"""
                }
                "/v1/tags/suggest" -> 200 to """[{"type":"tag","text":"Mia Melano"},{"type":"creator","text":"@miamia","username":"miamia"},{"type":"creator","text":"@other"}]"""
                else -> 404 to "{}"
            }
        }
        assertEquals(listOf(Known("Amateur", 10803232), Known("Ass", 7808765)), fake.api().allTags())
        assertEquals(listOf(Known("Niche 1", 9, "n1", listOf("straight")), Known("Niche 2", 8, "n2", listOf("straight"))), fake.api().allNiches())
        val nicheCalls = fake.seen.filter { it.url.encodedPath == "/v2/niches/search" }
        assertEquals(listOf("1", "2"), nicheCalls.map { it.url.queryParameter("page") })
        assertTrue(nicheCalls.all { it.url.queryParameter("count") == "100" })
        assertEquals(listOf("miamia", "other"), fake.api().suggestCreators("mia"))
    }

    @Test fun everyTagSearchAsksForAllTagsAtOnce() = runBlocking {
        val fake = Fake { 200 to """{"page":2,"pages":10,"total":364,"gifs":[]}""" }
        fake.api().tagClips(listOf("Big Tits", "BDSM"), OnlineOrder.New, 2, FeedExtras())
        val url = fake.seen.single().url
        assertEquals("/v2/gifs/search", url.encodedPath)
        assertEquals("Big Tits,BDSM", url.queryParameter("tags"))
        assertEquals("latest", url.queryParameter("order"))
        assertEquals("2", url.queryParameter("page"))
        assertNull(url.queryParameter("query"))
    }

    @Test fun lastSavedComesFirstWhereverItIsFrom() {
        fun clip(id: String) = Clip(id = id, hd = "https://x/$id.mp4", sd = null, thumb = null, duration = 1.0, width = 1, height = 1, hasAudio = false,
            user = "", created = 0, sources = setOf("Liked"))
        val clips = listOf(clip("liked1"), clip("liked2"), clip("unsaved"), clip("ff-9"), clip("er-a-1"))
        val state = LibraryState(clips = clips, qualities = clips.filter { it.id != "unsaved" }.associate { it.id to setOf(Quality.HD) },
            savedAt = mapOf("liked1" to 100L, "liked2" to 300L, "ff-9" to 500L, "er-a-1" to 400L))
        // A clip saved from another site just now is first; what isn't on the phone keeps its place at the end.
        assertEquals(listOf("ff-9", "er-a-1", "liked2", "liked1", "unsaved"), visibleClips(state, Filter.All, "", null, AdvFilters(sort = Sort.Saved)).map { it.id })
        assertEquals(Sort.Saved, AdvFilters().sort)
        assertEquals(clips.map { it.id }, visibleClips(state, Filter.All, "", null, AdvFilters(sort = Sort.Liked)).map { it.id })
    }

    @Test fun theSavedTabShowsOneCollectionOrWhatIsUnsorted() {
        fun clip(id: String, cols: Set<String> = emptySet(), tags: List<String> = emptyList()) = Clip(id = id, hd = "https://x/$id.mp4", sd = null,
            thumb = null, duration = 1.0, width = 1, height = 1, hasAudio = false, user = "", created = 0, sources = setOf("Liked"), cols = cols, tags = tags)
        val clips = listOf(clip("a", setOf("c2"), tags = listOf("sky")), clip("b"), clip("c", setOf("c1", "c2")), clip("d", setOf("lc-1")), clip("e", setOf("c1"), tags = listOf("sky")), clip("ff-1", emptySet()))
        val state = LibraryState(clips = clips, collections = listOf(RgCollection("c1", "Zebra"), RgCollection("c2", "apple")), localCollections = listOf(LocalCollection("lc-1", "Night", 0, 0)),
            savedAt = mapOf("a" to 1L, "b" to 2L, "c" to 3L, "d" to 4L, "e" to 5L, "ff-1" to 6L))
        fun ids(origin: Origin = Origin.All, collection: String? = null, facet: Facet? = null, sort: Sort = Sort.Liked) =
            visibleClips(state, Filter.All, "", facet, AdvFilters(sort = sort), origin, collection).map { it.id }
        assertEquals(listOf("c", "e"), ids(collection = "c1"))
        // A collection and a tag together: the title's choice no longer gives way to the tag.
        assertEquals(listOf("e"), ids(collection = "c1", facet = Facet(Facet.Kind.Tag, "sky")))
        // Unsorted: in no collection, whichever site it is from.
        assertEquals(listOf("b", "ff-1"), ids(Origin.Unsorted))
        // By collection: A to Z by the first name a clip has, the app's own and RedGifs' alike, newest save first within one, the unsorted last.
        assertEquals(listOf("c", "a", "d", "e", "ff-1", "b"), ids(sort = Sort.Collection))
    }

    @Test fun collectionsOfTheAppAndOfRedGifsAreOneList() {
        val own = listOf(LocalCollection("lc-2", "Night", 1, 0), LocalCollection("lc-1", "Loops", 0, 0, rgId = "r1"))
        val shelves = Shelf.all(own, listOf(RgCollection("r1", "Loops on the site"), RgCollection("r2", "Favourites")))
        // The app's own in their order, then RedGifs' own; a RedGifs collection that one of the app's is linked to isn't listed twice.
        assertEquals(listOf("lc-1", "lc-2", "r2"), shelves.map { it.id })
        assertEquals(listOf(true, true, false), shelves.map { it.local })
        assertEquals(listOf("r1", null, "r2"), shelves.map { it.rgId })
        // A clip that is in the linked RedGifs collection is in the app's collection, whether or not it was put there in the app.
        val link = mapOf("r1" to "lc-1")
        assertEquals(setOf("lc-1", "r2"), Shelf.of(emptySet(), setOf("r1", "r2"), link))
        assertEquals(setOf("lc-1", "lc-2"), Shelf.of(setOf("lc-2", "lc-1"), setOf("r1"), link))
        assertEquals(setOf("lc-2"), Shelf.of(setOf("lc-2"), emptySet(), link))
    }

    @Test fun categoriesBecomeCollections() {
        val (cols, members) = AppDb.foldCategories(listOf("a" to "Outdoor", "b" to " outdoor ", "c" to "Night", "d" to "  ", "e" to "OUTDOOR"), now = 7)
        // One collection per name, capitals and spaces aside, in the order met and under the first spelling.
        assertEquals(listOf("lc-1" to "Outdoor", "lc-2" to "Night"), cols.map { it.id to it.name })
        assertEquals(listOf(0, 1), cols.map { it.pos })
        assertEquals(listOf("lc-1" to "a", "lc-1" to "b", "lc-2" to "c", "lc-1" to "e"), members.map { it.colId to it.clipId })
        assertTrue(AppDb.foldCategories(emptyList(), 0).first.isEmpty())
    }

    /** One view for saved and online clips: what is open online names a part of the library, and what is saved of it comes first. */
    @Test fun aFeedNamesAPartOfTheLibrary() {
        fun clip(id: String, user: String = "", tags: List<String> = emptyList(), niches: List<String> = emptyList()) = Clip(id = id, hd = null, sd = null,
            thumb = null, duration = 1.0, width = 1, height = 1, hasAudio = false, user = user, created = 0, sources = setOf("Liked"), tags = tags, niches = niches)
        // Nothing chosen: the site's own lists. They name no part of the library.
        listOf(Feed.MyNiches, Feed.ForYou, Feed.Search(""), Feed.AllSites(" "), Feed.RedditHome, Feed.SexSearch(""), Feed.EromeExplore(true), Feed.ChanThreads(""))
            .forEach { assertTrue("$it", Unified.isHome(it)); assertNull("$it", Unified.scope(it)) }
        // A tag, a creator, a niche: the same thing in the library. Several tags, or words: a search of it.
        assertEquals(Unified.Scope(Facet(Facet.Kind.Tag, "Sunset")), Unified.scope(Feed.Tags(listOf("Sunset"))))
        assertEquals(Unified.Scope(query = "Sunset Coast"), Unified.scope(Feed.Tags(listOf("Sunset", "Coast"))))
        assertEquals(Unified.Scope(Facet(Facet.Kind.Performer, "northlight")), Unified.scope(Feed.Performer("northlight")))
        assertEquals(Unified.Scope(Facet(Facet.Kind.Performer, "someone")), Unified.scope(Feed.FikFapUser("someone")))
        assertEquals(Unified.Scope(Facet(Facet.Kind.Niche, "Slow Dance")), Unified.scope(Feed.Niche("slow-dance", "Slow Dance")))
        assertEquals(Unified.Scope(Facet(Facet.Kind.Tag, "EarthPorn")), Unified.scope(Feed.Subreddit("EarthPorn")))
        assertEquals(Unified.Scope(query = "night sky"), Unified.scope(Feed.Search(" night sky ")))
        assertEquals(Unified.Scope(query = "yoga"), Unified.scope(Feed.SexSearch("yoga")))
        assertFalse(Unified.isHome(Feed.Tags(listOf("Sunset"))))
        // Related clips and your own lists on a site are neither: no part of the library, and not a home either.
        assertNull(Unified.scope(Feed.Related("abc", "x"))); assertFalse(Unified.isHome(Feed.Related("abc", "x")))
        assertNull(Unified.scope(Feed.RedditSaved))
        // What is saved of it: only clips on the phone, the one saved last first.
        val s = LibraryState(clips = listOf(clip("a", tags = listOf("sunset")), clip("b", tags = listOf("Sunset", "coast")), clip("c", tags = listOf("sunset")), clip("d", user = "Northlight")),
            qualities = mapOf("a" to setOf(Quality.HD), "b" to setOf(Quality.SD), "d" to setOf(Quality.HD)), savedAt = mapOf("a" to 10L, "b" to 20L, "d" to 5L))
        assertEquals(listOf("b", "a"), Unified.saved(s, Unified.scope(Feed.Tags(listOf("Sunset")))!!).map { it.id })
        assertEquals(listOf("d"), Unified.saved(s, Unified.scope(Feed.Performer("northlight"))!!).map { it.id })
        assertEquals(listOf("b"), Unified.saved(s, Unified.scope(Feed.Search("coast"))!!).map { it.id })
    }

    /** The two builds never take each other's updates: the app wants a plain APK from a release, the dev build an encrypted file from a "dev-" pre-release. */
    @Test fun theAppAndTheDevBuildNeverTakeEachOthersUpdates() {
        fun release(tag: String, asset: String) = """{"tag_name":"$tag","body":"notes","assets":[{"name":"$asset","size":7,"url":"https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/assets/1"}]}"""
        val app = release("v13.50", "RedGrab-13.50-70.apk")
        val dev53 = release("dev-13.40-53", "RedGrab-dev-13.40-53.apk.enc")
        val dev54 = release("dev-13.41-54", "RedGrab-dev-13.41-54.apk.enc")
        val list = "[$app,$dev53,$dev54," + release("v13.38", "RedGrab-13.38-51.apk") + "]"
        // The dev build: the newest of its own, and never the app's release, however new that is.
        assertEquals(54, Updater.parseDevRelease(list)?.build)
        assertNull(Updater.parseDevRelease("[$app]"))
        // Not a plain APK under a dev tag either, nor an encrypted file under one of the app's tags.
        assertNull(Updater.parseDevRelease("[" + release("dev-13.41-54", "RedGrab-dev-13.41-54.apk") + "]"))
        assertNull(Updater.parseDevRelease("[" + release("v13.50", "RedGrab-13.50-70.apk.enc") + "]"))
        // The app: a plain APK, and an encrypted file is nothing to it even if GitHub handed one over as "latest".
        assertEquals(70, Updater.parseRelease(app, dev = false)?.build)
        assertNull(Updater.parseRelease(dev54, dev = false))
        // This build (the one the tests run in) is the app, not the dev build.
        assertFalse(BuildConfig.DEV_CHANNEL); assertEquals("", BuildConfig.DEV_KEY)
        // A file of another repository is no update for either.
        val elsewhere = """{"tag_name":"v9","assets":[{"name":"RedGrab-9-99.apk","size":7,"url":"https://api.github.com/repos/someone/else/releases/assets/1"}]}"""
        assertNull(Updater.parseRelease(elsewhere, dev = false))
    }

    /** What the publishing script encrypts, the dev build opens again, with the right key only. (Run with the real script.) */
    @Test fun aPublishedDevBuildOpensOnlyWithItsKey() {
        val script = File("../.github/scripts/dev-encrypt.sh")
        org.junit.Assume.assumeTrue("needs bash and openssl", script.exists() && listOf("bash", "openssl").all { tool ->
            runCatching { ProcessBuilder("sh", "-c", "command -v $tool").start().waitFor() == 0 }.getOrDefault(false) })
        val dir = File(System.getProperty("java.io.tmpdir"), "rg-dev-" + System.nanoTime()).apply { mkdirs() }
        try {
            val key = "0f".repeat(32)
            // Stands in for an APK: starts as one does, and is not a whole number of cipher blocks long.
            val plain = File(dir, "in.apk").apply { writeBytes(byteArrayOf(0x50, 0x4b, 3, 4) + ByteArray(70_001) { (it * 31 % 251).toByte() }) }
            val enc = File(dir, "out.apk.enc")
            val made = ProcessBuilder("bash", script.path, plain.path, enc.path).apply { environment()["DEV_KEY"] = key }.redirectErrorStream(true).start()
            val said = made.inputStream.bufferedReader().readText()
            assertEquals(said, 0, made.waitFor())
            // Nothing an installer or a zip tool would take, and not the APK's bytes.
            assertEquals("RGD1", String(enc.readBytes().copyOf(4), Charsets.US_ASCII))
            assertFalse(enc.readBytes().drop(20).take(4) == plain.readBytes().take(4))
            val back = File(dir, "back.apk")
            DevFile.decrypt(enc, back, key)
            assertTrue(back.readBytes().contentEquals(plain.readBytes()))
            // Another key, no key, or a file that isn't a dev build: nothing comes out.
            for (bad in listOf("1e".repeat(32), "", "xyz")) {
                val out = File(dir, "bad.apk")
                assertTrue(runCatching { DevFile.decrypt(enc, out, bad) }.exceptionOrNull() is java.io.IOException)
                assertFalse(out.exists() && out.readBytes().contentEquals(plain.readBytes()))
            }
            assertTrue(runCatching { DevFile.decrypt(plain, File(dir, "x.apk"), key) }.exceptionOrNull() is java.io.IOException)
        } finally { dir.deleteRecursively() }
    }

    /** A folder that is brought in, an export included: every clip file ends up where the library looks for it. */
    @Test fun broughtInFilesGoWhereTheLibraryLooks() {
        val ids = setOf("brightwave", "sx-12")
        val copies = setOf("ff-9-edit-1.mp4")
        // A save folder as it is: known clips at the top, the rest among the imported files.
        assertEquals("brightwave-hd.mp4", BringIn.place("brightwave-hd.mp4", ids, copies))
        assertEquals("imported/holiday.gif", BringIn.place("imported/holiday.gif", ids, copies))
        // An export's Site/Collection folders: back to the same two places, whichever collection folder a copy was in.
        assertEquals("brightwave-hd.mp4", BringIn.place("RedGifs/Loops/brightwave-hd.mp4", ids, copies))
        assertEquals("brightwave-hd.mp4", BringIn.place("RedGifs/Favourites/brightwave-hd.mp4", ids, copies))
        assertEquals("sx-12-sd.mp4", BringIn.place("sex.com/Unsorted/sx-12-sd.mp4", ids, copies))
        assertEquals("ff-9-edit-1.mp4", BringIn.place("FikFap/Unsorted/ff-9-edit-1.mp4", ids, copies))
        assertEquals("imported/holiday.mp4", BringIn.place("Imported/Loops/holiday.mp4", ids, copies))
        // A clip the library doesn't know (a new phone, say) is listed as an imported file rather than left where nothing shows it.
        assertEquals("imported/stranger-hd.mp4", BringIn.place("RedGifs/Unsorted/stranger-hd.mp4", ids, copies))
        assertEquals("imported/stranger-hd.mp4", BringIn.place("stranger-hd.mp4", ids, copies))
        assertEquals("imported/x-edit-2.mp4", BringIn.place("Other/x-edit-2.mp4", ids, copies))
        // What isn't a picture or video stays where it is.
        assertNull(BringIn.place("notes.txt", ids, copies))
        assertNull(BringIn.place("RedGifs/Loops/brightwave-hd.mp4.part", ids, copies))
    }

    @Test fun exportPutsEachFileUnderItsSiteAndCollections() {
        fun clip(id: String, cols: Set<String> = emptySet(), sources: Set<String> = emptySet(), file: String? = null, copyOf: String? = null) = Clip(id = id, hd = null, sd = null,
            thumb = null, duration = 1.0, width = 1, height = 1, hasAudio = false, user = "", created = 0, sources = sources, cols = cols, copyFile = file, copyOf = copyOf)
        val names = mapOf("lc-1" to "Loops", "lc-2" to "A/B: \"x\"?", "r1" to "Favourites")
        // A clip in two collections goes into both; one in none into "Unsorted"; the site comes from where the clip is from.
        assertEquals(listOf("RedGifs/Favourites", "RedGifs/Loops"), ExportPlan.folders(clip("brightwave", setOf("lc-1", "r1")), names))
        assertEquals(listOf("sex.com/Unsorted"), ExportPlan.folders(clip("sx-12"), names))
        assertEquals(listOf("EroMe/A_B_ _x__"), ExportPlan.folders(clip("er-a-1", setOf("lc-2")), names))
        assertEquals(listOf("Imported/Loops"), ExportPlan.folders(clip("imp-holiday", setOf("lc-1"), setOf("Imported"), "imported/holiday.mp4"), names))
        // An edited copy belongs to its original's site; a collection that is gone doesn't make a folder; a file without a clip goes to "Other".
        assertEquals(listOf("FikFap/Unsorted"), ExportPlan.folders(clip("ff-9-edit-1", setOf("gone"), setOf("Edited"), "ff-9-edit-1.mp4", copyOf = "ff-9"), names))
        assertEquals(listOf("Other"), ExportPlan.folders(null, names))
        // No name can climb out of the export folder or be empty.
        assertEquals("_.._x", ExportPlan.folder("/../x")); assertEquals("Collection", ExportPlan.folder(" .. ")); assertEquals(60, ExportPlan.folder("x".repeat(90)).length)
        // Which file is whose: both qualities of a clip, and the file an imported clip or a copy names.
        val owners = ExportPlan.fileOwners(LibraryState(clips = listOf(clip("abc"), clip("imp-h", file = "imported/h.gif"))))
        assertEquals("abc", owners["abc-hd.mp4"]?.id); assertEquals("abc", owners["abc-sd.mp4"]?.id); assertEquals("imp-h", owners["imported/h.gif"]?.id)
        assertNull(owners["imp-h-hd.mp4"])
    }

    @Test fun wronglyRecordedSavedFilesAreFoundAgain() {
        fun row(id: String, file: String?, pos: Int) = ClipRow.of(Clip(id = id, hd = null, sd = null, thumb = null, duration = 0.0, width = 1, height = 1,
            hasAudio = false, user = "", created = 0, sources = emptySet(), copyFile = file), ClipRow.IMPORTED, pos)
        val bad = "app.redgrab.Library\$Companion@1a2b3c.IMPORT_DIR"
        val rows = listOf(row("imp-old", "imported/old.gif", 0), row("sx-12", "$bad/sx-12.gif", 1), row("imp-sx-12", "app.redgrab.Library\$Companion@ffff.IMPORT_DIR/sx-12.gif", 2),
            row("imp-old-2", "$bad/old.gif", 3), row("imp-new", "$bad/new.mp4", 4), row("imp-new-2", "$bad/new.mp4", 5))
        val (kept, gone) = Library.repairImports(rows)
        assertEquals(listOf("imp-old" to "imported/old.gif", "sx-12" to "imported/sx-12.gif", "imp-new" to "imported/new.mp4"), kept.map { it.id to it.file })
        assertEquals(listOf("imp-sx-12", "imp-old-2", "imp-new-2"), gone)
        // Nothing wrong: nothing changes.
        assertEquals(kept to emptyList<String>(), Library.repairImports(kept))
        assertEquals(null, Library.repairedImportPath("imported/a.gif"))
    }

    /** "$Name.CONSTANT" in a string prints the object and then the text ".CONSTANT": how saved files got lost in 13.14. */
    @Test fun noStringPrintsAnObjectWhereAConstantWasMeant() {
        val wrong = Regex("\\$[A-Z][A-Za-z0-9]*\\.[A-Z][A-Z_0-9]+")
        val hits = java.io.File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (wrong.containsMatchIn(l) && !l.trimStart().startsWith("*") && !l.trimStart().startsWith("//")) "${f.name}:${i + 1}" else null } }.toList()
        assertEquals(emptyList<String>(), hits)
    }

    @Test fun oversizedAnswersAreRefusedNotRead() {
        fun response(size: Int) = Response.Builder().request(Request.Builder().url("https://example.com/").build()).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK").body("x".repeat(size).toResponseBody("application/json".toMediaType())).build()
        assertEquals(2000, response(2000).text(limit = 5000).length)
        assertEquals("x".repeat(1000), response(1000).text(limit = 1000))
        try { response(1001).text(limit = 1000); org.junit.Assert.fail("an answer over the limit was read") } catch (e: java.io.IOException) { assertTrue(e.message!!.contains("too large")) }
    }

    @Test fun theFilterHidesGayAndTransUnlessAskedFor() {
        val d = ContentPrefs.DEFAULT
        assertEquals(setOf("straight", "lesbian", "bisexual", "animated"), d)
        // By label.
        assertTrue(ContentPrefs.allows(d, listOf("straight")))
        assertFalse(ContentPrefs.allows(d, listOf("gay")))
        assertFalse(ContentPrefs.allows(d, listOf("trans")))
        // By what the tags, niches or title say, when there is no label or the label says otherwise.
        assertFalse(ContentPrefs.allows(d, emptyList(), listOf("Gay", "Amateur")))
        assertFalse(ContentPrefs.allows(d, listOf("straight"), listOf("Trans Woman")))
        assertFalse(ContentPrefs.allows(d, emptyList(), listOf("gay-porn")))
        assertFalse(ContentPrefs.allows(d, emptyList(), listOf("My first femboy video")))
        assertTrue(ContentPrefs.allows(d, emptyList(), listOf("Amateur", "Transparent Dress", "Gayle", "Translucent")))
        assertTrue(ContentPrefs.allows(d, emptyList()))
        // Straight only.
        val straight = setOf("straight")
        assertTrue(ContentPrefs.allows(straight, listOf("straight"), listOf("Blonde")))
        assertFalse(ContentPrefs.allows(straight, listOf("lesbian")))
        assertFalse(ContentPrefs.allows(straight, listOf("straight"), listOf("Lesbians")))
        assertFalse(ContentPrefs.allows(straight, emptyList(), listOf("Hentai")))
        // No filter: everything, whatever it is labelled or tagged.
        val all = ContentPrefs.ALL.toSet()
        assertTrue(ContentPrefs.unfiltered(all))
        assertFalse(ContentPrefs.unfiltered(d))
        assertTrue(ContentPrefs.allows(all, listOf("gay", "trans"), listOf("Gay", "Shemale")))
        assertEquals("No filter", ContentPrefs.summary(all))
        assertEquals("Straight, Lesbian, Bisexual, Animated", ContentPrefs.summary(d))
    }

    /** The saved view can be narrowed to videos, or to GIFs and still pictures: by the kind of file, wherever it is from. */
    @Test fun theSavedViewCanBeNarrowedToVideosOrToPictures() {
        fun clip(id: String, file: String? = null, url: String? = null) = Clip(id = id, hd = url, sd = null, thumb = null, duration = 5.0,
            width = 1, height = 1, hasAudio = false, user = "", created = 0, sources = setOf(if (file != null) "Imported" else "Liked"), copyFile = file)
        val clips = listOf(clip("liked", url = "https://x/liked.mp4"), clip("gif", "imported/a.gif"), clip("film", "imported/b.mp4"),
            clip("photo", "imported/c.JPG"), clip("online-gif", url = "https://x/d.webp?x=1"), clip("bare"))
        val s = LibraryState(clips = clips)
        fun ids(video: Boolean?) = visibleClips(s, Filter.All, "", null, AdvFilters(sort = Sort.Liked, video = video)).map { it.id }
        assertEquals(listOf("liked", "gif", "film", "photo", "online-gif", "bare"), ids(null))
        assertEquals(listOf("liked", "film", "bare"), ids(true))
        assertEquals(listOf("gif", "photo", "online-gif"), ids(false))
        assertEquals(1, AdvFilters(video = false).activeCount)
    }

    /** Most clips carry no audience label: "No label" shows exactly those, so they don't hide behind the labelled ones. */
    @Test fun clipsWithoutAnAudienceLabelAreAGroupOfTheirOwn() {
        fun clip(id: String, audience: List<String>) = Clip(id = id, hd = "https://x/$id.mp4", sd = null, thumb = null, duration = 5.0,
            width = 1, height = 1, hasAudio = false, user = "", created = 0, sources = setOf("Liked"), sexuality = audience)
        val s = LibraryState(clips = listOf(clip("a", listOf("Straight")), clip("b", emptyList()), clip("c", listOf("gay", "straight")), clip("d", emptyList())))
        fun ids(x: String?) = visibleClips(s, Filter.All, "", null, AdvFilters(sort = Sort.Liked, sexuality = x)).map { it.id }
        assertEquals(listOf("a", "b", "c", "d"), ids(null))
        assertEquals(listOf("a", "c"), ids("straight"))
        assertEquals(listOf("b", "d"), ids(AdvFilters.NO_LABEL))
    }

    /** A clip and its edited copies are one entry of a list: the copies are reached through the clip, and listed one by one only under "Edited". */
    @Test fun editedCopiesGoWithTheirOriginal() {
        fun clip(id: String, copyOf: String? = null, made: Long = 0, tags: List<String> = listOf("t")) = Clip(id = id, hd = "https://x/$id.mp4", sd = null, thumb = null, duration = 5.0,
            width = 1, height = 1, hasAudio = false, user = "", created = made, sources = setOf(if (copyOf == null) "Liked" else "Edited"), tags = tags,
            copyOf = copyOf, copyFile = copyOf?.let { "$id.mp4" })
        // "a" has two copies, "b" none; "c" is listed but its file is gone from the phone, while a copy of it is kept; "gone" isn't in the library any more.
        val clips = listOf(clip("a"), clip("a-edit-2", "a", made = 900), clip("a-edit-1", "a", made = 800), clip("b"), clip("c"), clip("c-edit-1", "c", made = 700), clip("gone-edit-1", "gone", made = 950))
        val s = LibraryState(clips = clips, qualities = mapOf("a" to setOf(Quality.HD), "b" to setOf(Quality.HD)), savedAt = mapOf("a" to 500L, "b" to 600L))
        fun ids(f: Filter, sort: Sort = Sort.Liked) = visibleClips(s, f, "", null, AdvFilters(sort = sort)).map { it.id }
        // One entry per clip. A copy with no original on the list stands for itself.
        assertEquals(listOf("a", "b", "c", "gone-edit-1"), ids(Filter.All))
        // On the phone: "c" isn't, so its copy is the entry.
        assertEquals(listOf("a", "b", "c-edit-1", "gone-edit-1"), ids(Filter.Saved))
        // "Edited" lists the copies themselves.
        assertEquals(listOf("a-edit-2", "a-edit-1", "c-edit-1", "gone-edit-1"), ids(Filter.Edited))
        // Last saved first: a copy counts from when it was made, instead of going to the very end.
        assertEquals(listOf("gone-edit-1", "c-edit-1", "b", "a"), ids(Filter.Saved, Sort.Saved))
        assertEquals(listOf("gone-edit-1", "a-edit-2", "a-edit-1", "c-edit-1"), ids(Filter.Edited, Sort.Saved))
        // What the clip view offers for a clip: its copies, oldest first.
        assertEquals(listOf("a-edit-1", "a-edit-2"), s.copiesOf["a"]?.map { it.id })
        assertNull(s.copiesOf["b"])
        assertEquals(clips.map { it.id }, visibleClips(s, Filter.All, "", null, AdvFilters(sort = Sort.Liked), fold = false).map { it.id })
        // A copy keeps its own picture size (a cropped one isn't the shape of its original); older ones carry none.
        val copy = EditCopy("a-edit-3", "a", "a-edit-3.mp4", "cropped", 1L, 4.0, true, 608, 1080)
        assertEquals(copy, EditCopy.fromJson(copy.toJson()))
        assertEquals(0, EditCopy.fromJson(org.json.JSONObject("{\"id\":\"x\",\"orig\":\"a\",\"file\":\"x.mp4\"}")).width)
    }

    /** The crop frame: shapes, dragging a corner, moving, and the whole even pixels that are written. */
    @Test fun theCropFrameKeepsItsShapeAndStaysOnThePicture() {
        fun near(a: Float, b: Float) = assertEquals(a.toDouble(), b.toDouble(), 0.001)
        fun same(a: CropRect, b: CropRect) { near(a.left, b.left); near(a.top, b.top); near(a.right, b.right); near(a.bottom, b.bottom) }
        val wide = 16f / 9f // a 1920×1080 picture
        assertTrue(CropRect().isFull)
        assertTrue(CropRect.of(CropShape.Free, wide).isFull && CropRect.of(CropShape.Original, wide).isFull)
        // A square out of a wide picture: its full height, in the middle. 9:16 likewise; 16:9 out of an upright one is its full width.
        CropRect.of(CropShape.Square, wide).let { near(1f, it.height); near(9f / 16f, it.width); near(0.5f, (it.left + it.right) / 2) }
        assertEquals(listOf(656, 0, 608, 1080), CropRect.of(CropShape.Tall, wide).pixels(1920, 1080).toList())
        CropRect.of(CropShape.Wide, 9f / 16f).let { near(1f, it.width); assertEquals(listOf(0, 656, 1080, 608), it.pixels(1080, 1920).toList()) }
        // Free: the dragged corner goes where the finger is; the opposite one stays; never off the picture or smaller than the least.
        val free = CropRect().dragged(CropRect.Corner.TopLeft, 0.25f, 0.4f)
        same(CropRect(0.25f, 0.4f, 1f, 1f), free)
        same(CropRect(0.25f, 0.4f, 1f, 1f), free.dragged(CropRect.Corner.BottomRight, 1.4f, 2f))
        free.dragged(CropRect.Corner.BottomRight, 0f, 0f).let { near(CropRect.MIN, it.width); near(CropRect.MIN, it.height); near(0.25f, it.left); near(0.4f, it.top) }
        // Held to a shape: whatever the finger does, the frame is that shape in pixels and inside the picture.
        val lock = CropRect.lock(CropShape.Square, wide)
        assertNull(CropRect.lock(CropShape.Free, wide))
        for ((x, y) in listOf(0.9f to 0.2f, 0.3f to 0.95f, 2f to 2f, -1f to -1f, 0.5f to 0.5f)) for (corner in CropRect.Corner.entries) {
            val r = CropRect.of(CropShape.Square, wide).dragged(corner, x, y, lock)
            assertTrue("$corner to $x,$y gave $r", r.left >= -0.0001f && r.top >= -0.0001f && r.right <= 1.0001f && r.bottom <= 1.0001f && r.width > 0f && r.height > 0f)
            near(1f, (r.width * 1920f) / (r.height * 1080f))
        }
        // Moving stops at the edges and keeps the size.
        same(CropRect(0.5f, 0f, 1f, 0.5f), CropRect(0.2f, 0.2f, 0.7f, 0.7f).moved(5f, -5f))
        // Written on even pixels, inside the picture, also for odd sizes; and the frame that is written is exactly those pixels.
        for ((w, h) in listOf(1920 to 1080, 1081 to 1921, 853 to 480)) for (r in listOf(CropRect(0.333f, 0.111f, 0.777f, 0.999f), CropRect(0f, 0f, 0.5f, 0.5f), CropRect(0.9f, 0.9f, 1f, 1f))) {
            val (x, y, pw, ph) = r.pixels(w, h)
            assertTrue("$r of $w×$h gave $x,$y $pw×$ph", pw % 2 == 0 && ph % 2 == 0 && pw >= 2 && ph >= 2 && x >= 0 && y >= 0 && x + pw <= w && y + ph <= h)
            assertEquals(listOf(x, y, pw, ph), r.snapped(w, h).pixels(w, h).toList())
        }
        // What a copy is described as.
        assertEquals("Trim 0:01–0:03 · cropped", EditParams(1000, 3000, 0, 0, false, crop = CropRect(0f, 0f, 0.5f, 1f)).describe(5000))
        assertEquals("Re-encoded copy", EditParams(0, 5000, 0, 0, false).describe(5000))
    }
}
