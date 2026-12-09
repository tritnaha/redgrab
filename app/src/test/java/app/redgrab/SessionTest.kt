package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTest {
    private val now = 1_800_000_000L

    /** Renewed when run out or about to; in the background early enough that it lasts until the next look. */
    @Test fun aSessionIsRenewedBeforeItRunsOut() {
        fun due(left: Long, within: Long = Session.RENEW_MARGIN_S) = Session.due(signedIn = true, exp = now + left, within = within, nowS = now)
        assertFalse(due(left = 20 * 3600L))
        assertTrue(due(left = 10 * 60L))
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

    /** The log line about a renewal that failed carries numbers and nothing of a token. */
    @Test fun whatAVisitMetIsToldInNumbers() {
        val seen = SessionRenewer.Seen().apply { onRequests = 2; inStorage = 1; refused = 2; stale = 1; page = "hidden" }
        assertEquals("tokens on requests 2, in storage 1; old 1, not signed in 2, no answer 0; page hidden", seen.describe())
        seen.notTheSites = 3
        assertEquals("tokens on requests 2 (and 3 requests not from the site's own page, left aside), in storage 1; old 1, not signed in 2, no answer 0; page hidden", seen.describe())
    }
}
