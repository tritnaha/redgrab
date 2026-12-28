package app.redgrab

import android.os.Looper
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** The hidden tags and the content filter on the RedGifs account, when RedGifs doesn't answer as it should: nothing is lost, and nothing asked over and over. With a stand-in for RedGifs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class AccountTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private lateinit var vm: MainViewModel
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile private var blocked = listOf<String>()
    @Volatile private var preferences = listOf<String>()
    /** What a request is answered with instead: a code. */
    @Volatile private var code: (method: String, n: Int) -> Int = { _, _ -> 200 }
    /** Runs before the account takes a change. */
    @Volatile private var before: (JSONObject) -> Unit = {}
    @Volatile private var takes: (String) -> Boolean = { true }
    /** Lists it answers with 400. */
    @Volatile private var refuses: (List<String>) -> Boolean = { false }
    private fun value(r: okhttp3.Request) = JSONObject(Buffer().also { r.body!!.writeTo(it) }.readUtf8()).getJSONArray("operations").getJSONObject(0).getJSONArray("value").strings()
    /** What it says is blocked, where that isn't what it holds. */
    @Volatile private var says: () -> List<String>? = { null }

    private fun token(name: String) = "h." + java.util.Base64.getUrlEncoder().encodeToString("""{"sub":"$name"}""".toByteArray()) + ".s"
    private fun signIn(name: String = "u1") {
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request(); val n: Int
            synchronized(asked) { asked += "${req.method} ${req.url.encodedPath}"; n = asked.size }
            val c = if (req.url.encodedPath != "/v1/me") 200 else if (req.method == "PATCH" && refuses(value(req))) 400 else code(req.method, n)
            var body = "{}"
            if (c == 200 && req.method == "PATCH") {
                val o = JSONObject(Buffer().also { req.body!!.writeTo(it) }.readUtf8()).getJSONArray("operations").getJSONObject(0); before(o)
                val v = o.getJSONArray("value").strings(); if (o.getString("path") == "/blocked_tags") blocked = v.filter(takes) else preferences = v
            } else if (req.url.encodedPath == "/v1/me") body = JSONObject().put("username", name).put("blockedTags", JSONArray(says() ?: blocked)).toString()
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(c).message("x").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        vm.prefs.token = token(name); vm.prefs.userAgent = "TestBrowser/1.0"; vm.prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400; vm.signedIn = true
    }

    @get:org.junit.Rule val noRoute = NoRoute()
    @Before fun open() { vm = MainViewModel(app); idle() }
    @After fun close() { visitForTests = null; vm.tagsJob?.cancel(); redGifsClientForTests = OkHttpClient.Builder().addInterceptor { throw java.io.IOException("shut") }.build() }
    private fun idle(ms: Long = 1) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS) }
    private fun until(what: String, ok: () -> Boolean) { repeat(400) { idle(); if (ok()) return; Thread.sleep(10) }; error("$what: $asked · ${vm.hiddenTags} · $blocked") }
    private fun quiet() = until("busy") { vm.tagsJob?.isActive != true }

    /** RedGifs took the list, and the look at it afterwards came to nothing. "Undo" right after must hold. */
    @Test fun undoHoldsAlthoughTheLookAfterwardsFailed() {
        signIn(); vm.syncHiddenTags(now = true); quiet(); asked.clear()
        code = { m, n -> if (m == "GET" && n == 3) 500 else 200 }
        vm.hideTag("Rain"); quiet(); assertEquals(listOf("GET /v1/me", "PATCH /v1/me", "GET /v1/me"), asked.toList()); assertEquals(listOf("Rain"), blocked)
        vm.unhideTag("Rain"); assertEquals(emptyList<String>(), vm.hiddenTags); quiet()
        assertEquals("what was taken off is back in the app", emptyList<String>(), vm.hiddenTags)
        assertEquals("and stays on the account", emptyList<String>(), blocked)
    }

    /** The other way round: taken off, and hidden again. */
    @Test fun whatIsHiddenAgainStaysAlthoughTheLookAfterwardsFailed() {
        signIn(); blocked = listOf("Rain"); vm.syncHiddenTags(now = true); quiet(); asked.clear()
        code = { m, n -> if (m == "GET" && n == 3) 500 else 200 }
        vm.unhideTag("Rain"); quiet(); assertEquals(emptyList<String>(), blocked)
        vm.hideTag("Rain"); quiet()
        assertEquals(listOf("Rain"), vm.hiddenTags); assertEquals(listOf("Rain"), blocked)
    }

    /** 403 is a refusal of the list like any other: what the account holds counts here all the same, and the site isn't opened for it each time. */
    @Test fun aListRefusedWith403IsNoLostSignIn() {
        signIn(); blocked = listOf("Snow"); var visits = 0; visitForTests = { visits++; token("u1") + visits }
        code = { m, _ -> if (m == "PATCH") 403 else 200 }
        vm.hideTag("Rain"); quiet()
        assertTrue("the account's own list isn't hidden here: ${vm.hiddenTags}", vm.isHiddenTag("snow"))
        assertEquals("the site was opened to renew a session that is fine", 0, visits)
    }

    /** Two changes of the content filter, one right after the other (a dislike with "Filter: Trans off", and Undo): the account ends with the last one. */
    @Test fun theLastContentFilterIsTheAccounts() {
        val all = ContentPrefs.ALL.toSet()
        signIn(); vm.changeContentPrefs(all); until("not sent") { !vm.prefs.contentPrefsUnsent }; assertEquals(ContentPrefs.ALL, preferences)
        // The first one is a little longer on its way.
        val first = java.util.concurrent.atomic.AtomicBoolean(true)
        before = { if (first.getAndSet(false)) Thread.sleep(400) }
        vm.filterHere(all - "trans"); idle(); Thread.sleep(50); vm.filterHere(all)
        until("not sent") { !vm.prefs.contentPrefsUnsent }; Thread.sleep(700); idle(50)
        assertEquals(all, vm.prefs.contentPrefs); assertFalse(vm.prefs.contentPrefsUnsent)
        assertEquals("the app says the account has it, and it has the one before", ContentPrefs.ALL, preferences)
    }

    /** One answer with an empty list, from an account that has one: nothing goes here and nothing is written there. Said again ten minutes later it is what you did on the site. */
    @Test fun oneEmptyAnswerEmptiesNothing() {
        fun later() { vm.prefs.hiddenTagsAt = System.currentTimeMillis() - 11 * 60_000 }
        signIn(); val real = listOf("Snow", "Rain", "Fog", "Sun"); blocked = real; vm.syncHiddenTags(now = true); quiet(); assertEquals(4, vm.hiddenTags.size)
        // (The account itself still has all four: only the answer is empty.)
        says = { emptyList() }; asked.clear(); vm.hideTag("Hats"); quiet()
        assertEquals(listOf("GET /v1/me"), asked.toList()); assertEquals(real, blocked); assertEquals(5, vm.hiddenTags.size)
        // Asked again soon, not in six hours; then all is as it was, and the new one gets there.
        says = { null }; later(); vm.syncHiddenTags(); quiet(); assertEquals((real + "Hats").toSet(), blocked.toSet()); assertEquals(5, vm.hiddenTags.size); assertEquals(0L, vm.prefs.hiddenTagsGone)
        // Emptied on the site.
        blocked = emptyList(); vm.syncHiddenTags(now = true); quiet(); vm.syncHiddenTags(now = true); quiet(); assertEquals(5, vm.hiddenTags.size)
        vm.prefs.hiddenTagsGone -= 11 * 60_000; later(); vm.syncHiddenTags(); quiet()
        assertEquals(emptyList<String>(), vm.hiddenTags); assertEquals(emptyList<String>(), blocked); assertEquals(0L, vm.prefs.hiddenTagsGone)
    }

    /** What a round costs, and a burst of changes. */
    @Test fun aBurstOfChangesIsAFewRequests() {
        signIn(); vm.syncHiddenTags(now = true); quiet(); asked.clear()
        (1..20).forEach { vm.hideTag("tag$it") }; quiet(); assertEquals(20, blocked.size); assertTrue(asked.size <= 6)
        asked.clear(); repeat(50) { vm.syncHiddenTags() }; quiet(); assertEquals(0, asked.size)
        // RedGifs is down: one request for a change, and no more by itself for ten minutes.
        code = { _, _ -> 500 }; vm.hideTag("more"); quiet(); val n = asked.size; repeat(50) { vm.syncHiddenTags(); quiet() }; assertEquals(n, asked.size)
        // The clock is set back a year, then ahead: one look each, not one after the other.
        code = { _, _ -> 200 }; vm.prefs.hiddenTagsAt = System.currentTimeMillis() + 365L * 86_400_000; asked.clear(); repeat(20) { vm.syncHiddenTags(); quiet() }; assertTrue(asked.size <= 3)
    }

    /** A name RedGifs doesn't take (a tag of another site): how often the whole list is written again. */
    @Test fun aNameTheSiteDropsIsntWrittenOverAndOver() {
        signIn(); takes = { it != "somesub" }; vm.hideTag("somesub"); quiet(); vm.hideTag("Rain"); quiet(); asked.clear()
        repeat(10) { vm.prefs.hiddenTagsAt = System.currentTimeMillis() - 11 * 60_000; vm.syncHiddenTags(); quiet() }
        assertTrue("written ${asked.count { it.startsWith("PATCH") }} times without a change", asked.count { it.startsWith("PATCH") } <= 1)
    }

    /** RedGifs refuses a list with a name it doesn't know: do the others get there? */
    @Test fun oneOddNameDoesntKeepTheOthersBack() {
        signIn(); vm.searchIndex.store(listOf(Known("Rain", 5), Known("Snow", 5)), emptyList())
        refuses = { "somesub" in it }
        vm.hideTag("somesub"); quiet(); vm.hideTag("Rain"); quiet(); vm.hideTag("Snow"); quiet()
        assertEquals(setOf("Rain", "Snow"), blocked.toSet())
    }

    private fun e(id: String, user: String = "", vararg tags: String) = Clip(id = "er-$id", hd = "https://x.invalid/$id.mp4", sd = null, thumb = "https://x.invalid/$id.jpg", duration = 5.0, width = 90, height = 160,
        hasAudio = false, user = user, created = 1, sources = emptySet(), tags = tags.toList())

    /** "Show it" on a blurred clip teaches the description something. That is no reason to send the whole library's list to the cloud again: it goes along with the next one, like history and counts. */
    @Test fun whatADescriptionLearnsIsNoReasonForANewList() {
        val lib = vm.library; vm.dislike(e("a", "ann"), wants = listOf(DislikeWords.MAIN[0])); idle()
        val before = lib.listMark(false)
        // What browsing leaves behind otherwise doesn't count.
        lib.seen.shown(listOf(e("x"))); lib.seen.opened(e("x")); assertEquals(before, lib.listMark(false))
        lib.dislikes.change { d -> d.with(d.list.first().with(Example("er-b", 5, "AAAA", "https://x.invalid/b.jpg"), wrong = true)) }
        assertEquals(before, lib.listMark(false))
        // What you chose yourself is one.
        vm.dislike(e("d", "dora"), creator = true); idle(); assertTrue(before != lib.listMark(false))
    }

    /** What was typed, the tags, the creators and the clips are in neither the log nor the report nor what is copied. */
    @Test fun nothingOfItIsInTheLogOrTheReport() {
        signIn(); val words = listOf("zebraword", "quaggatag", "okapimaker", "er-gnuclip", "x.invalid")
        val c = e("gnuclip", "okapimaker", "quaggatag")
        code = { m, _ -> if (m == "PATCH") 400 else 200 }
        vm.dislike(c, wants = DislikeWords.read("zebraword stripes"), creator = true, onlyThis = true, tags = listOf("quaggatag"), labels = listOf("gay")); quiet(); idle(100)
        vm.showAnyway(c); vm.undoDislike(); quiet(); code = { _, _ -> 500 }; vm.hideTag("quaggatag"); quiet(); code = { m, _ -> if (m == "PATCH") 403 else 200 }; visitForTests = { null }; vm.syncHiddenTags(now = true); quiet()
        vm.library.judged.change { it.copy(list = listOf(Judged("er-gnuclip", null, setOf(JudgeKind.Trans)))) }; idle(200); Thread.sleep(200)
        java.io.File(app.filesDir, "dislikes.json").writeText("""{"rules":[{"text":"zebraword""""); DislikeStore(java.io.File(app.filesDir, "dislikes.json")).now()
        val log = AppLog.read(); val report = BugReport.build(app, ""); val battery = BatteryUse.report(app)
        for (w in words) { assertFalse("log: $w", w in log); assertFalse("report: $w", w in report); assertFalse("battery: $w", w in battery) }
        // And what is copied for training comes out as it is.
        val t = Judgements(List(300) { Judged("happybluefox$it", if (it % 2 == 0) null else JudgeKind.MenOnly, setOf(JudgeKind.entries[it % 5])) }).text(); assertEquals(t, BugReport.redact(t, BugReport.secrets(app)))
    }
}
