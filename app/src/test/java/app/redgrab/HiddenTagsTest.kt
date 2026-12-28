package app.redgrab

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** The hidden tags and the "Blocked tags" of a RedGifs account. The shapes are those of the site's own settings page; the tags are made up. */
class HiddenTagsTest {
    /** An account that keeps its list the way the site does. [blocked]: null = the answer has no such field. */
    private class Account(var blocked: Any?, val takes: (String) -> Boolean = { true }, val code: Int = 200, val me: String = """{"username":"u","preferences":["straight"],"followers":3}""", val silent: Boolean = false) {
        val asked = ArrayList<String>(); val sent = ArrayList<JSONObject>()
        /** Called between the account taking a list and being read again. */
        var meanwhile: () -> Unit = {}
        val api = RedGifsApi("token", "TestBrowser/1.0", OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request(); asked += "${req.method} ${req.url.encodedPath}"
            val body = if (req.method == "GET") JSONObject(me).also { if (blocked != null && !silent) it.put("blockedTags", blocked) }.toString() else {
                val o = JSONObject(Buffer().also { req.body!!.writeTo(it) }.readUtf8()); sent += o
                if (code == 200) { blocked = JSONArray(o.getJSONArray("operations").getJSONObject(0).getJSONArray("value").strings().filter(takes)); meanwhile() }
                "{}"
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(if (req.method == "GET") 200 else code).message("x").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build())
        fun list() = (blocked as JSONArray).strings()
        fun round(mine: List<String>, agreed: List<String>?, spelled: (String) -> String? = { null }) = runBlocking { HiddenTags.round(api, mine, agreed, spelled) }
    }

    @Test fun namesAreTheSameWhateverTheirSpacesAndCapitals() {
        assertEquals(listOf("Tall Hats", "hats"), HiddenTags.tidy(listOf(" Tall  Hats ", "#tall-hats", "TALL_HATS", "", " # ", "hats", "ha\nts")))
        assertTrue(HiddenTags.same(listOf("Tall Hats", "x1"), listOf("X1", "tallhats")))
    }

    @Test fun whatChangedOnEitherSideIsDoneOnTheOther() {
        fun m(mine: List<String>, theirs: List<String>, agreed: List<String>?) = HiddenTags.merge(mine, theirs, agreed)
        // Never the same before: both keep everything, in the site's spelling.
        assertEquals(listOf("Hats", "Rain", "Snow"), m(listOf("hats", "Rain"), listOf("Snow", "Hats"), null))
        // Added here, added there, taken off here, taken off there.
        assertEquals(listOf("Hats", "Rain", "Snow"), m(listOf("Hats", "Rain", "Fog"), listOf("Hats", "Snow", "Sun"), listOf("Hats", "Sun", "Fog")))
        // Taken off here and there written anew in another way: the same name, still taken off.
        assertEquals(emptyList<String>(), m(emptyList(), listOf("tall-hats"), listOf("Tall Hats")))
        // Both added the same; both took the same off.
        assertEquals(listOf("Hats"), m(listOf("hats"), listOf("Hats"), listOf("Fog")))
    }

    @Test fun theAccountIsReadFirstAndSentTheTagsAlone() {
        val a = Account(JSONArray(listOf("Snow", "Sun")))
        val r = a.round(listOf("tall hats", "Sun"), listOf("Sun")) { if (it == "tallhats") "Tall Hats" else null }
        assertEquals(listOf("GET /v1/me", "PATCH /v1/me", "GET /v1/me"), a.asked)
        // One operation, nothing beside it; the site's own first, new ones as the site spells them.
        assertEquals("""{"operations":[{"op":"add","path":"/blocked_tags","value":["Snow","Sun","Tall Hats"]}]}""".let { JSONObject(it).toString() }, a.sent.single().toString())
        assertEquals(setOf("tallhats", "sun", "snow"), r.list.map(Evidence::key).toSet())
        assertEquals(listOf("Snow", "Sun", "Tall Hats"), r.agreed)
        // Nothing new on either side: it is only read.
        a.asked.clear(); assertEquals(r.agreed, a.round(r.list, r.agreed).agreed); assertEquals(listOf("GET /v1/me"), a.asked)
        // Taken off here: gone there. The last one too.
        a.round(listOf("Sun"), r.agreed); assertEquals(listOf("Sun"), a.list())
        assertEquals(emptyList<String>(), a.round(emptyList(), listOf("Sun")).list); assertEquals(emptyList<String>(), a.list())
        // Taken off there: gone here.
        a.blocked = JSONArray(listOf("Fog")); assertEquals(listOf("Fog"), a.round(listOf("Fog", "Rain"), listOf("Fog", "Rain")).list)
    }

    /** What you blocked on the site yourself stays there as you wrote it, unless you take it off: whatever the app makes of the name. */
    @Test fun nothingOfTheSitesOwnIsLostOrRewritten() {
        val odd = listOf("##Odd", "-", "x".repeat(130), "Tall  Hats", "tall-hats", " Rain "); val a = Account(JSONArray(odd))
        val r = a.round(listOf("Hats"), null)
        assertEquals(odd + "Hats", a.list())
        // The same then: it is only read from here on.
        a.asked.clear(); val again = a.round(r.list, r.agreed); assertEquals(listOf("GET /v1/me"), a.asked); assertEquals(r.list, again.list)
        // Taken off in the app: that one goes, in every way it is written, and nothing else.
        a.round(r.list.filter { Evidence.key(it) != "tallhats" }, r.agreed); assertEquals(listOf("##Odd", "-", "x".repeat(130), " Rain ", "Hats"), a.list())
    }

    /** An answer that isn't an account as the site gives it says nothing about its list: nothing is written over it. */
    @Test fun anAnswerThatIsNoAccountIsNoEmptyList() {
        for (said in listOf("{}", """{"user":{"username":"u","blockedTags":["Snow"]}}""", """{"username":"u","blocked_tags":["Snow"]}""", """{"username":"u","settings":{"blockedTags":["Snow"]}}""")) {
            val b = Account(null, me = said)
            try { b.round(listOf("Hats"), null); fail("$said was taken for an account without blocked tags") } catch (_: IOException) {}
            assertTrue(said, b.sent.isEmpty())
        }
    }

    /** It took the list and still doesn't say what it holds: sent once, not every few minutes over whatever you do there. */
    @Test fun aListThatCantBeReadBackIsSentOnce() {
        val b = Account(null, silent = true)
        val r = b.round(listOf("Hats"), null); assertEquals(1, b.sent.size)
        try { b.round(r.list + "Rain", r.agreed); fail("written without knowing what is there") } catch (_: IOException) {}
        assertEquals(1, b.sent.size)
    }

    @Test fun anAccountThatNeverHadAnyGetsYoursAndASiteThatChangedNothing() {
        val a = Account(null)
        assertNull(runBlocking { a.api.blockedTags() })
        assertEquals(listOf("Hats"), a.round(listOf("Hats"), null).agreed)
        // It had a list and doesn't say so any more: nothing is taken off here, and nothing is written there.
        for (gone in listOf(null, JSONObject.NULL, "Hats,Rain", JSONArray(listOf(1, 2)), JSONObject())) {
            val b = Account(gone)
            try { b.round(listOf("Hats"), listOf("Hats")); fail("$gone was taken for a list") } catch (_: IOException) {}
            assertTrue(b.sent.isEmpty())
        }
    }

    @Test fun whatTheSiteDoesntTakeStaysYours() {
        // It refuses the list (one odd name may be enough for that): what was blocked there is hidden here all the same, and nothing is taken for the same.
        val no = Account(JSONArray(listOf("Snow", "Sun")), code = 400)
        val left = no.round(listOf("Hats"), listOf("Sun")); assertEquals(listOf("Hats", "Snow"), left.list); assertEquals(listOf("Snow", "Sun"), left.agreed)
        // The next time it takes it: what was added and taken off here is still to be done, and nothing else.
        assertEquals(listOf("Hats", "Snow"), Account(JSONArray(no.list())).also { a -> assertEquals(left.list.toSet(), a.round(left.list, left.agreed).list.toSet()) }.list().sorted())
        // It drops one name without a word: hidden here all the same, and not taken for one that was taken off there.
        val some = Account(JSONArray(), takes = { it != "Not A Tag" })
        val r = some.round(listOf("Hats", "Not A Tag"), emptyList())
        assertEquals(listOf("Hats", "Not A Tag"), r.list); assertEquals(listOf("Hats"), r.agreed)
        assertEquals(listOf("Hats", "Not A Tag"), some.round(r.list, r.agreed).list)
        // Added on the site in the moment between: it isn't what both had, so the next round brings it here.
        val busy = Account(JSONArray()); busy.meanwhile = { busy.blocked = JSONArray(busy.list() + "Late"); busy.meanwhile = {} }
        val first = busy.round(listOf("Hats"), emptyList())
        assertEquals(listOf("Hats"), first.agreed); assertEquals(listOf("Hats", "Late"), busy.round(first.list, first.agreed).list)
        // One that was taken off here and that the site holds on to doesn't come back.
        val firm = Account(JSONArray(listOf("Hats", "Snow"))); firm.meanwhile = { firm.blocked = JSONArray(listOf("Hats", "Snow")) }
        val kept = firm.round(listOf("Snow"), listOf("Hats", "Snow")); assertEquals(listOf("Snow"), kept.list)
        assertEquals(listOf("Snow"), firm.round(kept.list, kept.agreed).list)
    }
}
