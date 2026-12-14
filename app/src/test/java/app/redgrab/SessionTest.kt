package app.redgrab

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTest {
    private val now = 1_800_000_000L

    /** Renewed when run out or in its last minute (the site has no new one earlier); in the background early enough that it lasts until the next look. */
    @Test fun aSessionIsRenewedBeforeItRunsOut() {
        fun due(left: Long, within: Long = Session.RENEW_MARGIN_S) = Session.due(signedIn = true, exp = now + left, within = within, nowS = now)
        assertFalse(due(left = 20 * 3600L))
        assertFalse(due(left = 10 * 60L))
        assertTrue(due(left = 30L))
        assertTrue(due(left = -5L))
        // The background job looks every RenewWorker.EVERY_H hours: what wouldn't last until the next look is renewed now.
        val ahead = (RenewWorker.EVERY_H + 2) * 3600
        assertTrue(due(left = 7 * 3600L, within = ahead))
        assertFalse(due(left = 9 * 3600L, within = ahead))
        // Signed out: nothing to renew. No readable end: used until RedGifs says no.
        assertFalse(Session.due(signedIn = false, exp = now - 5, within = ahead, nowS = now))
        assertFalse(Session.due(signedIn = true, exp = 0, within = ahead, nowS = now))
    }

    /** What the page hands back about its stored tokens: a JSON list inside a JSON string. Anything else is no token. */
    @Test fun theTokensThePageStoresAreReadAsAList() {
        assertEquals(listOf("one", "two"), SessionRenewer.parseList("\"[\\\"one\\\",\\\"two\\\"]\""))
        assertEquals(emptyList<String>(), SessionRenewer.parseList("\"[]\""))
        for (odd in listOf(null, "", "null", "undefined", "{}", "\"not a list\"", "[\"bare\"]")) assertEquals("for $odd", emptyList<String>(), SessionRenewer.parseList(odd))
    }

    /** A token is taken from a request only when the browser names redgifs.com as where the request came from. */
    @Test fun onlyTheSitesOwnRequestsCarryATokenThatCounts() {
        assertTrue(Session.fromSiteItself(mapOf("Origin" to "https://www.redgifs.com", "Referer" to "https://www.redgifs.com/")))
        assertTrue(Session.fromSiteItself(mapOf("referer" to "https://redgifs.com/watch/x")))
        assertTrue(Session.fromSiteItself(mapOf("origin" to "https://www.redgifs.com")))
        // An advert's frame names itself; one that hides where it is from names nothing, or "null".
        assertFalse(Session.fromSiteItself(mapOf("Origin" to "https://ads.example", "Referer" to "https://www.redgifs.com/")))
        assertFalse(Session.fromSiteItself(mapOf("Referer" to "https://ads.example/frame")))
        assertFalse(Session.fromSiteItself(mapOf("Origin" to "null")))
        assertFalse(Session.fromSiteItself(mapOf("Authorization" to "Bearer x")))
        assertFalse(Session.fromSiteItself(emptyMap()))
        // Not the site: a name that only ends like it, and the site without encryption.
        assertFalse(Session.fromSiteItself(mapOf("Origin" to "https://notredgifs.com")))
        assertFalse(Session.fromSiteItself(mapOf("Origin" to "https://redgifs.com.example")))
        assertFalse(Session.fromSiteItself(mapOf("Origin" to "http://www.redgifs.com")))
    }

    /** A renewed session is kept when it is for the same account, or when either token doesn't say whose it is. */
    @Test fun aRenewedSessionForAnotherAccountIsNotKept() {
        fun token(body: String) = "h." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray()) + ".s"
        val mine = token("""{"sub":"user/one","exp":1900000000}""")
        assertEquals("user/one", Session.accountOf(mine))
        assertTrue(Session.sameAccount(mine, token("""{"sub":"user/one","exp":1900009999}""")))
        assertFalse(Session.sameAccount(mine, token("""{"sub":"user/two","exp":1900009999}""")))
        // Nothing to compare: no session before, a token that names nobody, or one that isn't of this kind at all.
        assertTrue(Session.sameAccount(null, mine))
        assertTrue(Session.sameAccount(mine, token("""{"exp":1900009999}""")))
        assertTrue(Session.sameAccount(token("""{"exp":1}"""), mine))
        assertTrue(Session.sameAccount("first", "second"))
        assertEquals(null, Session.accountOf("not a token"))
    }

    /** The name for the log-in form comes from the session itself; what was typed is kept only where the session agrees. */
    @Test fun theNameForTheLogInFormComesFromTheSession() {
        fun token(body: String) = "h." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray()) + ".s"
        val mine = token("""{"sub":"user/one","preferred_username":"northlight","email":"north@example.invalid","exp":1900000000}""")
        assertEquals(listOf("northlight", "north@example.invalid"), Session.loginsOf(mine))
        // Never typed (the session was only ever renewed): the session's own name.
        assertEquals("northlight", Session.loginName(null, mine))
        assertEquals("northlight", Session.loginName(" ", mine))
        // Typed as the session has it, in other letters or as the email address: what was typed.
        assertEquals("NorthLight", Session.loginName("NorthLight", mine))
        assertEquals("north@example.invalid", Session.loginName("north@example.invalid", mine))
        // Something else that was typed into the form (a code, another name) is not taken for the name.
        assertEquals("northlight", Session.loginName("K7Q2MX", mine))
        // A session that names nobody: what was typed is all there is. Nothing at all: no name.
        assertEquals("tidepool", Session.loginName("tidepool", token("""{"exp":1}""")))
        assertEquals("tidepool", Session.loginName("tidepool", null))
        assertEquals(null, Session.loginName(null, token("""{"exp":1}""")))
        assertEquals(null, Session.loginName(null, "not a token"))
        assertEquals(emptyList<String>(), Session.loginsOf("not a token"))
    }

    /** What goes into the log of a page's requests: hosts and the first plain words of an address, never a name, an ID or what was asked with. */
    @Test fun whatAPageAskedForIsToldInShapesThatNameNoOne() {
        fun shape(method: String, url: String) = url.toHttpUrl().let { Session.shapeOf(method, it.host, it.pathSegments.filter { s -> s.isNotEmpty() }) }
        // The site's API: two words, a third only after a word about signing in.
        assertEquals("api.redgifs.com/v2/auth/temporary", shape("GET", "https://api.redgifs.com/v2/auth/temporary"))
        assertEquals("POST api.redgifs.com/v2/oauth/token", shape("POST", "https://api.redgifs.com/v2/oauth/token?x=1"))
        assertEquals("api.redgifs.com/v2/users/…", shape("GET", "https://api.redgifs.com/v2/users/somebody/search?page=2"))
        assertEquals("api.redgifs.com/v2/gifs/…", shape("GET", "https://api.redgifs.com/v2/gifs/longlowercaseclipname"))
        assertEquals("api.redgifs.com/v2/me", shape("get", "https://api.redgifs.com/v2/me"))
        // Elsewhere on the site: one word; a name, an ID or a file is never one.
        assertEquals("www.redgifs.com/users/…", shape("GET", "https://www.redgifs.com/users/somebody"))
        assertEquals("media.redgifs.com/~", shape("GET", "https://media.redgifs.com/SomeClip-mobile.mp4"))
        assertEquals("www.redgifs.com/auth/signin", shape("GET", "https://www.redgifs.com/auth/signin"))
        assertEquals("auth.redgifs.com/oauth2/token", shape("GET", "https://auth.redgifs.com/oauth2/token"))
        assertEquals("api.redgifs.com/v2/auth/~", shape("GET", "https://api.redgifs.com/v2/auth/abc123def"))
        assertEquals("www.redgifs.com/", shape("GET", "https://www.redgifs.com/"))
        // Off the site: the host and nothing more. A site that only looks like RedGifs is off the site.
        assertEquals("challenges.example.com", shape("POST", "https://challenges.example.com/a/b/c?token=1"))
        assertEquals("notredgifs.com", shape("GET", "https://notredgifs.com/v2/auth/temporary"))
        assertEquals("?", Session.shapeOf("GET", null, emptyList()))

        val asked = SessionRenewer.Asked()
        repeat(2) { asked.note("GET", "api.redgifs.com", listOf("v2", "me")) }
        asked.note("POST", "api.redgifs.com", listOf("v2", "auth", "refresh"))
        asked.note("GET", "www.redgifs.com", listOf("static", "app.js"))
        asked.note("GET", "cdn.example.com", listOf("x"))
        assertEquals("of RedGifs [POST v2/auth/refresh ×1, v2/me ×2, www.redgifs.com/static/… ×1]; of others [cdn.example.com ×1]", asked.describe())
        assertEquals("of RedGifs []; of others []", SessionRenewer.Asked().describe())
    }

    /** The log line about a renewal that failed carries numbers and nothing of a token. */
    @Test fun whatAVisitMetIsToldInNumbers() {
        val seen = SessionRenewer.Seen().apply { onRequests = 2; inStorage = 1; refused = 2; stale = 1; page = "hidden" }
        assertEquals("tokens on requests 2, in storage 1; old 1, not signed in 2, no answer 0; page hidden", seen.describe())
        seen.notTheSites = 3
        assertEquals("tokens on requests 2 (and 3 requests not from the site's own page, left aside), in storage 1; old 1, not signed in 2, no answer 0; page hidden", seen.describe())
    }

    /** The site's own login is called gone only when it showed no user, no old token of yours, and RedGifs refused what it had. */
    @Test fun aSiteThatIsSignedOutIsToldFromOneThatIsNotReadyYet() {
        fun seen(refused: Int, stale: Int, unanswered: Int = 0, user: Boolean) = SessionRenewer.Seen().apply {
            this.refused = refused; this.stale = stale; this.unanswered = unanswered
            keys = listOf("local:session_data") + if (user) listOf("local:user_data") else emptyList()
        }
        assertTrue(seen(refused = 1, stale = 0, user = false).signedOut())
        // Still holding your old token, still knowing a user, not answered, or nothing met at all: asked again soon.
        assertFalse(seen(refused = 1, stale = 1, user = false).signedOut())
        assertFalse(seen(refused = 1, stale = 0, user = true).signedOut())
        assertFalse(seen(refused = 1, stale = 0, unanswered = 1, user = false).signedOut())
        assertFalse(seen(refused = 0, stale = 0, user = false).signedOut())
    }

    /** The failure line says how long ago the last renewal was and whether the app was started again since: what tells a login lost with a restart. */
    @Test fun theLogTellsWhetherTheAppRestartedSinceTheLastRenewal() {
        val start = 1_000_000_000_000L
        assertEquals("; last renewed 46 min ago, before this start", SessionRenewer.lastRenewal(start - 40 * 60_000, start + 6 * 60_000, start))
        assertEquals("; last renewed 5 min ago, since this start", SessionRenewer.lastRenewal(start + 60_000, start + 6 * 60_000, start))
        assertEquals("", SessionRenewer.lastRenewal(0, start, start))
    }
}
