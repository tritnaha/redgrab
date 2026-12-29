package app.redgrab

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** The RedGifs collection that saved clips go into by themselves: with the app's real library, on the computer, against a stand-in RedGifs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class AutoCollectTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val lib get() = app.library
    private val prefs get() = lib.prefs
    private val state get() = lib.state.value
    /** What the account has: the collections, and what is in them; the likes. */
    private val there = LinkedHashMap<String, LinkedHashSet<String>>()
    private var likes = listOf<String>()
    private val asked = CopyOnWriteArrayList<String>()
    private val made = CopyOnWriteArrayList<String>()
    private var says: (String) -> Int = { 200 }
    private var body: (String) -> String = { "{}" }
    /** Clips the site has removed. */
    private val removed = HashSet<String>()
    private var goneCode = 404
    private var takesOut = true
    private var whileListed: () -> Unit = {}
    private var whileRead: () -> Unit = {}
    /** The whole site answers with an error. */
    private var down = false
    private val col = RgCollection("col1", "Saved clips")

    private fun token(name: String) = "h." + java.util.Base64.getUrlEncoder().encodeToString("""{"sub":"$name"}""".toByteArray()) + ".s"
    private fun gif(id: String) = """{"id":"$id","duration":3,"width":10,"height":10,"hasAudio":true,"userName":"u","createDate":1,"tags":[],"type":1,"urls":{"hd":"https://x.example/$id.mp4"}}"""

    @Before fun setUp() {
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        AutoCollect.settle = 0; AutoCollect.gap = 0; AutoCollect.slice = 60_000
        prefs.token = token("u1"); prefs.userAgent = "ua"; prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400; prefs.includeCollections = true; prefs.collectionCounts = mapOf("col1" to 0, "other" to 0)
        visitForTests = { null }
        there["col1"] = linkedSetOf(); there["other"] = linkedSetOf()
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { c ->
            val req = c.request(); val path = req.url.encodedPath; val sent = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
            fun list(ids: Collection<String>) = """{"pages":1,"total":${ids.size},"gifs":[${ids.joinToString(",", transform = ::gif)}]}"""
            var code = 200; var text = "{}"
            val into = Regex("/v2/me/collections/([^/]+)/gifs").matchEntire(path)?.groupValues?.get(1)
            when {
                path == "/v2/feeds/liked" -> { text = list(likes); whileListed() }
                path == "/v2/me/collections" && req.method == "POST" -> { val name = org.json.JSONObject(sent).getString("folderName"); made += name; there["new$name"] = linkedSetOf(); text = """{"collection":{"folderId":"new$name","folderName":"$name"}}""" }
                path == "/v2/me/collections" && down -> code = 503
                path == "/v2/me/collections" -> { text = """{"pages":1,"collections":[${there.entries.joinToString(",") { """{"folderId":"${it.key}","folderName":"${if (it.key == "col1") "Saved clips" else it.key}","contentCount":${it.value.size}}""" }}]}"""; whileRead() }
                into != null && req.method == "POST" -> {
                    val id = org.json.JSONObject(sent).getString("gifId"); asked += id
                    code = if (down) 503 else if (into !in there) 404 else if (id in removed) goneCode else says(id); if (code == 200) there.getValue(into) += id else text = body(id)
                }
                path.startsWith("/v2/gifs/") -> path.substringAfterLast('/').let { if (it in removed) code = 404 else text = """{"gif":${gif(it)}}""" }
                into != null && req.method == "DELETE" -> if (!takesOut) code = 503 else { asked += "-$sent"; there[into]?.removeAll(org.json.JSONArray(sent).strings().toSet()) }
                into != null -> text = list(there[into].orEmpty())
                else -> code = 404
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x").body(text.toResponseBody(null)).build()
        }.build()
    }

    @After fun tearDown() {
        AutoCollect.settle = 60_000; AutoCollect.gap = 1_500; AutoCollect.slice = 7 * 60_000L; AutoCollect.again = AutoCollect.HOUR; lib.puttingIn.clear(); prefs.pendingDelete = emptyList(); prefs.pendingUnlist = emptyList(); visitForTests = null
        lib.setAutoCollection(null); prefs.token = null; prefs.tokenExp = 0; prefs.pendingVerification = null
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { throw java.io.IOException("shut") }.build()
    }

    private fun clip(id: String, colIds: Set<String> = emptySet()) = Clip(id = id, hd = "https://x.example/$id.mp4", sd = null, thumb = null, duration = 3.0, width = 10, height = 10, hasAudio = true, user = "u", created = 1, sources = setOf("Discover"), colIds = colIds)
    /** As a download that has ended does it. */
    private fun save(vararg ids: String) = ids.forEach { lib.addExtra(clip(it)); assertTrue(lib.markFetched(clip(it), Quality.HD)) }
    private fun run(over: () -> Boolean = { false }) = runBlocking { AutoCollect.run(lib, over) }
    private fun rows() = lib.store.collectTasks().map { it.key }
    private fun sync() {
        var end: Result<Unit>? = null; Thread { end = runBlocking { runCatching { lib.refresh().getOrThrow() } } }.start(); val by = System.nanoTime() + 20_000_000_000
        while (end == null) { assertTrue(System.nanoTime() < by); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }; end!!.getOrThrow()
    }

    @Test fun whatIsSavedGoesInOnceUnlessItIsInAnother() {
        save("before"); lib.setAutoCollection(col); assertEquals("col1", state.autoCollect)
        save("aa", "bb"); lib.noteInCollection(listOf("bb"), RgCollection("other", "other"))
        // Another site's, an imported file and a picture have no place there.
        lib.addExtra(clip("rd-x").copy(id = OnlineSource.Reddit.prefix + "x")); lib.markFetched(clip(OnlineSource.Reddit.prefix + "x"), Quality.HD)
        assertEquals(listOf("aa", "bb"), rows()); assertNull(run())
        assertEquals("the one from before isn't asked for, and bb has its own", listOf("aa"), asked.toList()); assertEquals(setOf("aa"), there["col1"]!!.toSet())
        assertEquals(setOf("col1"), state.clips.first { it.id == "aa" }.colIds); assertEquals(emptyList<String>(), rows())
        // Fetched once more: it is no new clip.
        lib.markFetched(clip("aa"), Quality.SD); assertEquals(emptyList<String>(), rows())
        // It is one of your clips on RedGifs now, and stays "From Online" and unsorted.
        there["other"]!! += "bb"; val c = state.clips.first { it.id == "aa" }
        assertTrue(Origin.Online.matches(state, c) && Origin.Unsorted.matches(state, c)); assertFalse(Origin.Unsorted.matches(state, state.clips.first { it.id == "bb" }))
        sync(); state.clips.first { it.id == "aa" }.let { assertEquals(setOf("col1"), it.colIds); assertTrue(Origin.Online.matches(state, it) && Origin.Unsorted.matches(state, it)) }
        assertEquals(setOf("aa", "bb", "before", OnlineSource.Reddit.prefix + "x"), state.saved); assertEquals(setOf("Saved clips"), state.autoShelf?.name?.let(::setOf))
    }

    @Test fun thoseFromBeforeGoInToo() {
        val ids = (100..149).map { "c$it" }
        save(*ids.toTypedArray()); lib.noteInCollection(listOf("c100"), RgCollection("other", "other")); lib.noteInCollection(listOf("c101"), col); there["col1"]!! += "c101"
        lib.setOnline("c102", there = false); lib.setAutoCollection(col)
        assertEquals(48, state.toCollect("col1", prefs.autoCollectAt).size); assertEquals(48, lib.collectOld())
        // One saved meanwhile goes first; one deleted meanwhile doesn't.
        save("new"); lib.delete(listOf("c149"), emptyList(), hide = false)
        var n = 0; assertNull(run { n++ >= 25 }); val once = asked.size; assertEquals("new", asked.first()); assertTrue(once in 1..47)
        assertEquals("what is in is noted", once, there["col1"]!!.size - 1); assertEquals(48 - once, rows().size); AutoCollect.progress.value.let { assertEquals(48, it.total); assertEquals(rows().size, it.left) }
        run(); assertEquals(48, asked.size); assertEquals(asked.toSet().size, asked.size); assertEquals(0, AutoCollect.progress.value.left)
        assertTrue("c100" in there["col1"]!! && "c102" !in asked && "c149" !in asked)
        assertEquals(0, state.toCollect("col1", prefs.autoCollectAt).size); assertEquals(49, there["col1"]!!.size)
        // "Stop" leaves what is in.
        save("more"); lib.setAutoCollection(col); lib.collectOld(); lib.stopCollecting(); assertEquals(emptyList<String>(), rows()); run(); assertFalse("more" in asked)
    }

    /** A clip RedGifs doesn't take is asked once more, after all the others, and then left out; when it takes none, it waits. */
    @Test fun whatIsRefusedDoesNotHoldUpTheRest() {
        fun left() = lib.store.collectTasks().map { it.key to it.what }
        save("aa", "bb", "cc", "dd"); lib.setAutoCollection(col); lib.collectOld()
        says = { if (it == "bb") 400 else if (it == "cc") 403 else if (it == "dd") 409 else 200 }
        assertTrue(run()!! in 59 * 60_000L..60 * 60_000L); assertEquals(setOf("aa"), there["col1"]!!.toSet()); assertEquals(setOf("bb" to AutoCollect.AGAIN, "cc" to AutoCollect.AGAIN), left().toSet()); assertEquals(2, AutoCollect.progress.value.left)
        assertTrue("in it already counts", "col1" in state.clips.first { it.id == "dd" }.colIds)
        AutoCollect.again = 0; asked.clear(); assertNull(run()); assertEquals(listOf("bb", "cc"), asked.toList()); assertEquals(2, AutoCollect.progress.value.refused); assertEquals(emptyList<String>(), rows())
        // Nine in a row: after five it stops for an hour, then goes on with the others.
        AutoCollect.again = AutoCollect.HOUR
        val nine = (1..9).map { "n$it" }; save(*nine.toTypedArray()); lib.store.clearCloudTasks(AutoCollect.NEW); lib.delete(listOf("bb", "cc"), emptyList(), hide = false); lib.collectOld(); asked.clear(); says = { 400 }
        assertTrue(run()!! in 59 * 60_000L..60 * 60_000L); val five = asked.toList(); assertEquals(5, five.size); assertEquals(9, rows().size); run(); assertEquals(5, asked.size)
        // What is saved meanwhile goes in all the same, and that it does lets the others go on too.
        says = { if (it.startsWith("n")) 400 else 200 }; save("fresh"); run(); assertTrue("fresh" in there["col1"]!!); assertEquals((five + "fresh").toSet() + nine, asked.toSet()); assertEquals(10, asked.size)
        // Then the longer pauses, and an end: each is asked twice.
        AutoCollect.again = 0; repeat(9) { CollectState.note(prefs) { it.copy(until = 0, untilOld = 0) }; run() }; assertEquals(emptyList<String>(), rows()); assertEquals(19, asked.size); assertEquals(9, AutoCollect.progress.value.refused)
    }

    /** Twelve the site has removed, next to each other: each is asked about once, noted as removed, and the rest goes on. */
    @Test fun whatTheSiteHasRemovedDoesNotStopIt() {
        val ids = (100..139).map { "c$it" }; save(*ids.toTypedArray()); removed += ids.subList(5, 17); goneCode = 410; lib.setAutoCollection(col); lib.collectOld()
        assertNull(run()); assertEquals(28, there["col1"]!!.size); assertEquals(12, AutoCollect.progress.value.refused); assertEquals(emptyList<String>(), rows())
        assertTrue(removed.all { state.online[it] == false }); assertEquals("and they aren't offered again", 0, state.toCollect("col1", prefs.autoCollectAt).size)
    }

    /** One that RedGifs always answers with an error of its own doesn't hold up the others: tried twice, and left out. A RedGifs that is down as a whole costs none. */
    @Test fun oneThatRedGifsCantHandleIsLeftOut() {
        val ids = (100..129).map { "c$it" }; save(*ids.toTypedArray()); lib.setAutoCollection(col); lib.collectOld(); AutoCollect.again = 0
        fun on() { down = false; CollectState.note(prefs) { it.copy(until = 0, untilOld = 0) } }
        says = { if (it == "c103") 500 else 200 }; assertNull(run()); assertEquals(29, there["col1"]!!.size); assertEquals(emptyList<String>(), rows()); assertEquals(1, AutoCollect.progress.value.refused); assertEquals(2, asked.count { it == "c103" })
        // What is saved meanwhile isn't held up by it, and it is asked again hours later only.
        AutoCollect.again = AutoCollect.HOUR; save("bad"); says = { if (it == "bad") 500 else 200 }; assertTrue(run()!! in 359 * 60_000L..360 * 60_000L); save("good"); run(); assertTrue("good" in there["col1"]!!); assertEquals(listOf("bad"), rows())
        lib.setAutoCollection(col); AutoCollect.again = 0
        save("n1"); repeat(6) { on(); down = true; run() }; assertEquals("it is down: nothing is given up", listOf("n1"), rows()); assertEquals(6, CollectState.of(prefs).waits)
        // Only the adding is: five are asked, then it waits.
        on(); save(*(1..8).map { "k$it" }.toTypedArray()); asked.clear(); says = { 503 }; AutoCollect.again = AutoCollect.HOUR; assertTrue(run()!! > 59 * 60_000L); assertEquals(5, asked.size); assertEquals(9, rows().size)
        // (Their time has come.)
        lib.store.collectTasks().filter { it.what == AutoCollect.NEW_AGAIN }.let { t -> assertEquals(5, t.size); lib.store.clearCloudTasks(AutoCollect.NEW_AGAIN); lib.store.putCloudTasks(t.map { it.copy(at = 0) }) }
        says = { 200 }; on(); run(); assertTrue("n1" in there["col1"]!!); AutoCollect.again = 0; assertEquals(0, CollectState.of(prefs).waits)
        // What it takes in between counts: the pauses begin anew.
        lib.setAutoCollection(col); save(*(1..9).map { "m$it" }.toTypedArray()); var n = 0; says = { if (++n % 3 == 0) { down = true; 503 } else 200 }
        repeat(3) { on(); assertTrue(run()!! in 14 * 60_000L..15 * 60_000L) }
    }

    /** One saved now that is refused says nothing about "Add the ones I have", which nobody asked for. */
    @Test fun aRefusedNewOneIsNoneOfTheOldOnes() {
        save("old"); lib.setAutoCollection(col); says = { 400 }; save("aa"); run()
        AutoCollect.progress.value.let { assertEquals(0, it.left); assertEquals(0, it.total); assertEquals(1, it.fresh) }; assertEquals(listOf("aa"), rows())
        // Asked for, and through: the same.
        says = { if (it == "aa") 400 else 200 }; AutoCollect.again = 0; lib.collectOld(); run(); assertEquals(AutoCollect.Progress(refused = 2 - 1), AutoCollect.progress.value.copy(until = 0)); assertEquals(emptyList<String>(), rows())
        AutoCollect.again = AutoCollect.HOUR; save("bb"); says = { 400 }; run(); assertEquals(0, AutoCollect.progress.value.left)
        // "Stop" is about the others: this one is still asked once more. And "Add" doesn't take it along.
        lib.noteOutOfCollection(listOf("old"), col); assertEquals(2, lib.collectOld()); assertEquals(setOf("bb", "old", "aa"), rows().toSet()); lib.stopCollecting(); assertEquals(listOf("bb"), rows())
    }

    /** "Stop", switched off or signed out in the middle of a lot: nothing more goes there. */
    @Test fun stopIsAtOnce() {
        for (how in listOf<() -> Unit>({ lib.stopCollecting() }, { lib.setAutoCollection(null) }, { prefs.token = null }, { prefs.token = token("u2") })) {
            prefs.token = token("u1"); there["col1"]!!.clear(); lib.delete(state.clips.map { it.id }, emptyList(), hide = false); asked.clear()
            save(*(1..12).map { "s$it" }.toTypedArray()); lib.setAutoCollection(col); lib.collectOld()
            val no = asked.size; says = { if (asked.size == 3) { how(); 400 } else 200 }; run(); assertEquals("$no", 3, asked.size); says = { 200 }
            // (Signed out, they wait.)
            if (prefs.token == token("u1")) assertEquals(0, AutoCollect.progress.value.left) else assertTrue(AutoCollect.progress.value.left > 0)
            assertEquals(0, AutoCollect.progress.value.refused)
            assertTrue("asked again later though it was stopped", lib.store.collectTasks().none { it.what == AutoCollect.AGAIN })
        }
    }

    /** What you put into another collection yourself stays out of it: also while that is still going on, and with "Add the ones I have". */
    @Test fun whatYouSortStaysWhereYouPutIt() {
        val other = RgCollection("other", "other")
        save("old"); lib.noteInCollection(listOf("old"), other); Thread.sleep(5); lib.setAutoCollection(col); Thread.sleep(5)
        save("aa", "bb"); lib.puttingIn["aa"] = Unit; assertTrue(run()!! in 1_000L..15_000L); assertEquals(listOf("bb"), asked.toList()); assertEquals(listOf("aa"), rows())
        lib.noteInCollection(listOf("aa"), other); lib.puttingIn.clear(); assertNull(run()); assertEquals(listOf("bb"), asked.toList()); assertEquals(emptyList<String>(), rows())
        // Also one that "Add the ones I have" took along before you sorted it, or that RedGifs had refused.
        save("cc", "dd"); says = { if (it == "dd") 400 else 200 }; lib.collectOld(); lib.puttingIn["cc"] = Unit; run(); lib.puttingIn.clear(); lib.noteInCollection(listOf("cc", "dd"), other); AutoCollect.again = 0; says = { 200 }; asked.clear()
        lib.store.putCloudTasks(listOf(CloudTaskRow("cc", AutoCollect.OLD, 1), CloudTaskRow("dd", AutoCollect.AGAIN, 1))); run(); assertEquals(emptyList<String>(), asked.toList()); assertEquals(emptyList<String>(), rows())
        lib.noteOutOfCollection(listOf("old"), col); there["col1"]!! -= "old"
        assertEquals("one from before goes in, as asked", listOf("old"), state.toCollect("col1", prefs.autoCollectAt).map { it.id })
        // One of another site in a collection that this one is linked to: that is where you put it.
        val id = lib.localCollection("Linked", rgId = "col1").id; val rd = OnlineSource.Reddit.prefix + "x"; lib.addExtra(clip("x").copy(id = rd)); lib.markFetched(clip(rd), Quality.HD); lib.setLocalMembers(listOf(rd), setOf(id), emptySet())
        fun c(i: String) = state.clips.first { it.id == i }
        assertEquals(setOf(id), state.sorted(c(rd))); assertFalse(Origin.Unsorted.matches(state, c(rd))); assertTrue(Origin.Unsorted.matches(state, c("bb")))
    }

    /** Deleted in the middle of it: brought back, it still goes in; for good, it is taken out again, or later if RedGifs can't be reached. */
    @Test fun whatIsDeletedMeanwhileGoesOutAgain() {
        lib.setAutoCollection(col); save("aa"); prefs.pendingDelete = listOf("aa"); lib.setAside(listOf("aa")); assertTrue(run()!! > 59 * 60_000L); assertEquals(0, asked.size); assertEquals(listOf("aa"), rows())
        prefs.pendingDelete = emptyList(); lib.unhide(listOf("aa")); assertNull(run()); assertEquals(setOf("aa"), there["col1"]!!.toSet())
        // Set aside after it went in: noted, so that deleting it for good takes it out.
        save("bb"); says = { lib.setAside(listOf("bb")); 200 }; run(); assertEquals(setOf("col1"), lib.listedClips(listOf("bb")).single().colIds)
        // Gone for good before the end of the lot.
        says = { if (it == "cc") lib.delete(listOf("cc"), emptyList(), hide = false); 200 }; save("cc"); run(); assertFalse("cc" in there["col1"]!!)
        takesOut = false; says = { if (it == "dd") lib.delete(listOf("dd"), emptyList(), hide = false); 200 }; save("dd"); run()
        assertTrue("dd" in there["col1"]!! && state.clips.none { it.id == "dd" } && "dd" in state.hidden); assertEquals(listOf("dd"), prefs.pendingUnlist); assertEquals(setOf("col1"), lib.listedClips(listOf("dd")).single().colIds)
    }

    /** What you do while a sync goes on isn't lost to it, and looks like a change to the next one. */
    @Test fun aSyncLeavesAloneWhatChangesMeanwhile() {
        val other = RgCollection("other", "other"); there["other"]!! += listOf("o1", "o2"); sync(); assertEquals(2, prefs.collectionCounts["other"])
        // One kept on RedGifs only is put into a collection, with no file on the phone; and one is taken out.
        whileListed = { whileListed = {}; lib.addExtra(clip("far")); lib.noteInCollection(listOf("far"), other); lib.noteOutOfCollection(listOf("o1"), other) }
        sync(); assertEquals(setOf("other"), state.clips.first { it.id == "far" }.colIds)
        // (RedGifs has both changes by the time of the next one.)
        there["other"]!! += "far"; there["other"]!! -= "o1"; sync(); assertEquals(setOf("o2", "far"), state.clips.filter { "other" in it.colIds }.map { it.id }.toSet())
        // Your collections aren't read for a while: what is in them isn't known until they are again, and nothing of it is new then.
        lib.setAutoCollection(other); lib.markFetched(clip("o2"), Quality.HD); lib.markFetched(clip("far"), Quality.HD); prefs.includeCollections = false; sync(); prefs.includeCollections = true
        assertFalse(lib.collectionRead()); assertEquals(0, lib.collectOld()); sync(); assertTrue(lib.collectionRead()); assertEquals(emptySet<String>(), state.unseen.filter { it == "o2" || it == "far" }.toSet()); lib.setAutoCollection(null)
        // One saved from online that leaves the collection there keeps its mark, and one that is liked and unliked doesn't get it.
        save("aa"); lib.noteInCollection(listOf("aa"), other); there["other"]!! += "aa"; likes = listOf("ll"); sync(); lib.markFetched(clip("ll"), Quality.HD)
        there["other"]!!.clear(); likes = listOf("other1"); sync(); fun c(i: String) = state.clips.first { it.id == i }
        assertEquals(setOf("Discover"), c("aa").sources); assertEquals(setOf(Clip.UNLIKED), c("ll").sources)
    }

    /** Deleted, sorted or brought back while a sync goes on: its end leaves it as you did it. */
    @Test fun aSyncKnowsWhatYouDidMeanwhile() {
        val other = RgCollection("other", "other"); fun c(i: String) = state.clips.first { it.id == i }
        lib.setAutoCollection(col); save("aa"); lib.noteInCollection(listOf("aa"), other); there["other"]!! += "aa"; likes = listOf("ll", "l2"); there["other"]!! += "o1"; sync()
        whileListed = { whileListed = {}
            // As a delete that is through leaves them.
            lib.setAside(listOf("aa", "l2")); lib.noteOutOfCollection(listOf("aa"), other); lib.noteUnliked(listOf("l2")); lib.delete(listOf("aa", "l2"), emptyList(), hide = true); lib.forgetUnlisted(listOf("aa", "l2")); lib.unhide(listOf("aa", "l2"))
            lib.noteInCollection(listOf("ll"), other)
            // Saved into it and deleted, which can be undone.
            lib.addExtra(clip("ee")); lib.noteInCollection(listOf("ee"), other); lib.setAside(listOf("ee")) }
        // A collection made after RedGifs was asked for them.
        whileRead = { whileRead = {}; lib.addCollection(RgCollection("mid", "Mid")) }
        sync(); assertEquals(setOf("ll", "o1"), state.clips.map { it.id }.toSet()); assertTrue(state.unseen.none { it == "aa" || it == "l2" || it == "ee" })
        assertEquals(setOf("other"), c("ll").colIds); assertTrue("other" in c("ll").sources && c("ll").liked); assertEquals(3, state.collections.first { it.id == "other" }.count)
        lib.unhide(listOf("ee")); assertEquals(setOf("other"), c("ee").colIds); assertTrue(state.collections.any { it.id == "mid" }); assertEquals(0, prefs.collectionCounts["mid"])
        // Waiting for its download, put into a collection and taken out again: still there to be downloaded.
        lib.addExtra(clip("qq")); lib.noteInCollection(listOf("qq"), other); lib.noteOutOfCollection(listOf("qq"), other); there["other"]!!.let { it -= "aa"; it += listOf("ll", "ee") }; likes = listOf("ll"); sync()
        assertEquals(setOf("Discover"), c("qq").sources); assertEquals(setOf("ll", "o1", "ee", "qq"), state.clips.map { it.id }.toSet())
        // Put there while your collections aren't read: the next sync that reads them takes it into the list.
        prefs.includeCollections = false; lib.addExtra(clip("zz")); lib.noteInCollection(listOf("zz"), other); there["other"]!! += "zz"; prefs.includeCollections = true; sync(); assertEquals(setOf("other"), lib.listedClips(listOf("zz")).single().colIds)
    }

    /** Deleted, with an edited copy of it kept: it doesn't come back as one to save, though it is in a collection made in the app. */
    @Test fun aDeletedClipDoesntComeBackForItsCopy() {
        val mine = lib.localCollection("Mine"); lib.setAutoCollection(col); save("aa"); lib.setLocalMembers(listOf("aa"), setOf(mine.id), emptySet()); run(); assertEquals(setOf("col1"), lib.listedClips(listOf("aa")).single().colIds)
        // (As a delete with "keep the copy" leaves it: hidden, its file gone, still in the app's collection.)
        lib.setAside(listOf("aa")); lib._state.value = state.copy(qualities = state.qualities - "aa")
        lib.noteOutOfCollection(listOf("aa"), col); lib.forgetUnlisted(listOf("aa")); lib.unhide(listOf("aa")); assertTrue(state.clips.none { it.id == "aa" })
    }

    /** Settings from a backup name another collection: nothing of the one before goes there, and it isn't said to be gone. */
    @Test fun aRestoredChoiceBeginsAnew() {
        save("aa"); lib.setAutoCollection(col); lib.collectOld(); CollectState.note(prefs) { it.copy(gone = true) }
        prefs.autoCollect = "other"; prefs.autoCollectName = "other"; lib.autoCollectionChanged()
        assertEquals(emptyList<String>(), rows()); assertFalse(AutoCollect.progress.value.gone); assertEquals("other", state.autoCollect)
    }

    @Test fun itWaitsForWhatStandsInItsWay() {
        save("aa", "bb"); lib.setAutoCollection(col); lib.collectOld()
        // No connection, or RedGifs is down: later, each time longer.
        down = true; val first = run()!!; assertEquals(1, asked.size); assertEquals(2, rows().size); assertTrue(first in 14 * 60_000L..15 * 60_000L)
        CollectState.note(prefs) { it.copy(until = 0) }; assertTrue(run()!! > 29 * 60_000L); assertEquals(2, asked.size); assertEquals(2, rows().size); down = false
        // The human check: until it is passed.
        CollectState.note(prefs) { it.copy(until = 0) }; says = { 429 }; body = { """{"error":{"subject":"s"}}""" }; asked.clear()
        assertNull(run()); assertEquals("s", prefs.pendingVerification); assertNull(run()); assertEquals(1, asked.size)
        // The sign-in isn't taken any more: renewed once, then it waits.
        prefs.pendingVerification = null; prefs.tokenExp = 1; var visits = 0; visitForTests = { visits++; null }; SessionRenewer.forget(); asked.clear()
        assertNull(run()); assertEquals(1, visits); assertEquals(0, asked.size); assertEquals(2, rows().size)
        prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400; says = { 200 }; run(); assertEquals(setOf("aa", "bb"), there["col1"]!!.toSet())
        // The collection was deleted on RedGifs: said, and nothing more is asked until another is chosen.
        save("cc"); there.remove("col1"); assertNull(run()); assertTrue(AutoCollect.progress.value.gone); assertTrue(state.collections.none { it.id == "col1" }); asked.clear(); run(); assertEquals(0, asked.size); assertEquals(listOf("cc"), rows())
        lib.setAutoCollection(RgCollection("other", "other")); assertFalse(AutoCollect.progress.value.gone); save("dd"); run(); assertEquals(setOf("dd"), there["other"]!!.toSet())
    }

    /** Another account signed in: nothing of this goes there. */
    @Test fun itIsForTheAccountItWasChosenOn() {
        lib.setAutoCollection(col); save("aa"); prefs.token = token("u2")
        assertFalse(AutoCollect.on(prefs)); assertNull(run()); save("bb"); assertEquals(listOf("aa"), rows()); assertEquals(0, asked.size)
        prefs.token = token("u1"); prefs.includeCollections = false; assertFalse(AutoCollect.on(prefs)); prefs.includeCollections = true
        run(); assertEquals(listOf("aa"), asked.toList())
        // Off again: what is saved stays out of it.
        lib.setAutoCollection(null); save("cc"); run(); assertEquals(listOf("aa"), asked.toList()); assertNull(state.autoShelf)
    }

    /** A sync while it goes on: neither undoes the other, and the collection isn't read again for what the app put there. */
    @Test fun aSyncKnowsWhatWasPutThere() {
        likes = listOf("l1"); there["col1"]!! += "x1"; sync(); assertEquals(1, prefs.collectionCounts["col1"])
        lib.setAutoCollection(col); save("aa", "bb"); run(); assertEquals(3, prefs.collectionCounts["col1"]); assertEquals(3, there["col1"]!!.size)
        sync(); assertEquals(setOf("x1", "aa", "bb"), state.clips.filter { "col1" in it.colIds }.map { it.id }.toSet()); assertEquals(3, state.collections.first { it.id == "col1" }.count)
        assertTrue(AppLog.read().substringAfterLast("sync: likes").contains("0 of 2 collection(s) read"))
    }

    /** Chosen in Settings: one of yours, a new one, the one of that name, another account's, none. */
    @Test fun itIsChosenInSettings() {
        val vm = Vms.of(app); val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        fun until(what: String, ok: () -> Boolean) { val by = System.nanoTime() + 20_000_000_000; while (!ok()) { assertTrue(what, System.nanoTime() < by); main.idle(); Thread.sleep(5) }; main.idle() }
        try {
            main.idle(); sync(); save("old"); val aa = clip("aa"); assertEquals("", vm.alsoTo(listOf(aa)))
            vm.choosingCollect = true; vm.pickAutoCollection(col); until("chosen") { vm.autoCollect == ("col1" to "Saved clips") }; assertFalse(vm.choosingCollect); assertEquals("col1", state.autoCollect)
            assertEquals("those from before aren't asked for by that", emptyList<String>(), rows())
            // Said with what is saved, unless that is in another one or has no place there.
            assertEquals("\nAlso in “Saved clips” on RedGifs", vm.alsoTo(listOf(aa))); assertEquals("", vm.alsoTo(listOf(aa.copy(colIds = setOf("other"))))); assertEquals("", vm.alsoTo(listOf(aa.copy(id = OnlineSource.Reddit.prefix + "x"))))
            vm.addToAutoCollection(); until("asked for") { rows() == listOf("old") }; vm.stopAutoCollection(); until("stopped") { rows().isEmpty() }
            // Gone on RedGifs: nothing is promised, and choosing it again tries again. Renamed there: its new name is said.
            CollectState.note(prefs) { it.copy(gone = true) }; assertEquals("", vm.alsoTo(listOf(aa))); vm.pickAutoCollection(col); until("again") { !CollectState.of(prefs).gone }
            lib.forgetCollection("col1"); lib.addCollection(RgCollection("col1", "Everything")); assertEquals("\nAlso in “Everything” on RedGifs", vm.alsoTo(listOf(aa)))
            // As the library has it, not as an online list has it; and only when all of them go there.
            lib.addExtra(clip("sorted")); lib.noteInCollection(listOf("sorted"), RgCollection("other", "other")); main.idle(); assertEquals("", vm.alsoTo(listOf(clip("sorted")))); assertEquals("", vm.alsoTo(listOf(aa, aa.copy(id = OnlineSource.Reddit.prefix + "x"))))
            // One of that name is there already: that one. Otherwise it is made.
            vm.newAutoCollection(" OTHER "); until("found") { vm.autoCollect.first == "other" }; assertEquals(emptyList<String>(), made.toList())
            vm.newAutoCollection("Fresh"); until("made") { vm.autoCollect == ("newFresh" to "Fresh") }; assertEquals(listOf("Fresh"), made.toList()); assertTrue(state.collections.any { it.id == "newFresh" })
            // The same again on another account: it is that one's from then on.
            prefs.token = token("u2"); assertFalse(AutoCollect.on(prefs)); assertEquals("", vm.alsoTo(listOf(aa)))
            vm.pickAutoCollection(RgCollection("newFresh", "Fresh")); until("taken over") { AutoCollect.on(prefs) }
            vm.pickAutoCollection(null); until("off") { vm.autoCollect.first == null && state.autoCollect == null }; assertEquals("", vm.alsoTo(listOf(aa)))
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun whatAnAnswerMeans() {
        fun e(code: Int, text: String = "x") = AutoCollect.answer(HttpException(code, text))
        assertEquals(listOf(AutoCollect.Answer.In, AutoCollect.Answer.In, AutoCollect.Answer.Refused, AutoCollect.Answer.Missing, AutoCollect.Answer.Limit, AutoCollect.Answer.Later, AutoCollect.Answer.Later),
            listOf(e(409), e(400, "HTTP 400: Gif Already in collection"), e(422), e(404), e(429), e(500), AutoCollect.answer(java.io.IOException("cut"))))
        assertEquals(AutoCollect.Answer.Doubt, AutoCollect.answer(AuthException(403))); assertEquals(AutoCollect.Answer.Check, AutoCollect.answer(VerificationRequiredException("s")))
    }
}
