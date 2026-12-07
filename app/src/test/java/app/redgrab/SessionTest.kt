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

    /** The log line about a renewal that failed carries numbers and nothing of a token. */
    @Test fun whatAVisitMetIsToldInNumbers() {
        val seen = SessionRenewer.Seen().apply { onRequests = 2; inStorage = 1; refused = 2; stale = 1; page = "hidden" }
        assertEquals("tokens on requests 2, in storage 1; old 1, not signed in 2, no answer 0; page hidden, not in a window", seen.describe())
    }
}
