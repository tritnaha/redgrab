package app.redgrab

import android.util.Base64
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/**
 * Sign-in session lifetime. RedGifs' access token is a JWT whose payload carries an `exp`
 * (expiry, epoch seconds); we read it when the token is captured. A token without a readable
 * expiry is treated as "unknown" and simply used until RedGifs answers 401.
 */
object Session {
    enum class State { SignedOut, Valid, ExpiringSoon, Expired, Unknown }

    /**
     * Seconds before its end at which a token counts as run out and is renewed. Short on purpose: redgifs.com only
     * fetches itself a new token near the end of the old one. In the app's log (2026-12) the site had a new one
     * each time it was asked with under 110 seconds left (3 of 3), and never with 4 to 15 minutes left (0 of 22).
     */
    const val RENEW_MARGIN_S = 60L

    fun expiryOf(token: String): Long = runCatching {
        val payload = token.split(".").getOrNull(1) ?: return 0
        val json = String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
        JSONObject(json).optLong("exp", 0)
    }.getOrDefault(0)

    /** The names of what a token carries (never the values): tells whether it is tied to a browser or an address. */
    fun fieldsOf(token: String): List<String> = runCatching {
        val payload = token.split(".").getOrNull(1) ?: return emptyList()
        val json = JSONObject(String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)))
        json.keys().asSequence().toList().sorted()
    }.getOrDefault(emptyList())

    /**
     * Whether a request that carried a token was made by redgifs.com's own page. A frame of another site (an advert) can
     * ask RedGifs with a token of its own choosing; the browser names where a request comes from (Origin, Referer), and a
     * frame can't put another site's name there. A request that names nothing is not taken at its word.
     */
    fun fromSiteItself(headers: Map<String, String>): Boolean {
        val named = listOf("Origin", "Referer").mapNotNull { n -> headers.entries.firstOrNull { it.key.equals(n, ignoreCase = true) }?.value }
        return named.isNotEmpty() && named.all { v -> v.toHttpUrlOrNull()?.let { it.isHttps && (it.host == "redgifs.com" || it.host.endsWith(".redgifs.com")) } == true }
    }

    /** The account a token names, where it names one (never shown or logged): tells whether a renewed session is still the same account. */
    fun accountOf(token: String): String? = runCatching {
        val payload = token.split(".").getOrNull(1) ?: return null
        val json = JSONObject(String(java.util.Base64.getUrlDecoder().decode(payload.trimEnd('='))))
        listOf("sub", "username", "user_id", "uid").firstNotNullOfOrNull { k -> json.opt(k)?.toString()?.takeIf { it.isNotBlank() && it != "null" } }
    }.getOrNull()

    /** What a token says its account logs in with: the username, then the email address (never shown or logged). */
    fun loginsOf(token: String): List<String> = runCatching {
        val payload = token.split(".").getOrNull(1) ?: return emptyList()
        val json = JSONObject(String(java.util.Base64.getUrlDecoder().decode(payload.trimEnd('='))))
        listOf("preferred_username", "email").mapNotNull { k -> json.optString(k).trim().takeIf { it.isNotEmpty() && it != "null" && it.length <= 120 } }
    }.getOrDefault(emptyList())

    /**
     * The name for RedGifs' log-in form: what was [typed] there last time, as long as the [token] agrees it is this
     * account's (or names none); otherwise the token's own. So a session that was only ever renewed has its name too.
     */
    fun loginName(typed: String?, token: String?): String? {
        val known = token?.let(::loginsOf).orEmpty()
        return typed?.takeIf { t -> t.isNotBlank() && (known.isEmpty() || known.any { it.equals(t, ignoreCase = true) }) } ?: known.firstOrNull()
    }

    /**
     * What a request asked for, in a shape that names no one: off the site only the host; on the site the host and the
     * first word of the address (two on its API), and one more after a word about signing in. A part that isn't a short
     * plain word (a name with digits, an ID) is left out as "~"; what follows is "…".
     */
    fun shapeOf(method: String?, host: String?, segments: List<String>): String {
        val h = host?.lowercase() ?: return "?"
        if (!(h == "redgifs.com" || h.endsWith(".redgifs.com"))) return h
        val seg = segments.map { s -> s.lowercase().takeIf { Regex("v[0-9]|oauth2|[a-z-]{2,12}").matches(it) } ?: "~" }
        val keep = when {
            Regex("auth|token|session|login|signin").containsMatchIn(seg.take(2).joinToString("/")) -> 3
            h == "api.redgifs.com" -> 2
            else -> 1
        }
        val verb = method?.uppercase()?.takeIf { it != "GET" && Regex("[A-Z]{3,7}").matches(it) }?.let { "$it " } ?: ""
        return verb + h + "/" + seg.take(keep).joinToString("/") + if (seg.size > keep) "/…" else ""
    }

    /** A renewed session is kept only when it is not for another account than the one before (where both name theirs). */
    fun sameAccount(before: String?, after: String): Boolean {
        val was = before?.let(::accountOf) ?: return true
        return (accountOf(after) ?: return true) == was
    }

    fun state(prefs: Prefs, nowS: Long = System.currentTimeMillis() / 1000): State = when {
        !prefs.signedIn -> State.SignedOut
        prefs.tokenExp <= 0 -> State.Unknown
        nowS >= prefs.tokenExp -> State.Expired
        nowS >= prefs.tokenExp - RENEW_MARGIN_S -> State.ExpiringSoon
        else -> State.Valid
    }

    /** Whether the session should be renewed now: signed in, and run out or with less than [within] seconds left. One without a readable end is left alone. */
    fun due(prefs: Prefs, within: Long = RENEW_MARGIN_S, nowS: Long = System.currentTimeMillis() / 1000): Boolean =
        due(prefs.signedIn, prefs.tokenExp, within, nowS)

    fun due(signedIn: Boolean, exp: Long, within: Long, nowS: Long): Boolean = signedIn && exp > 0 && nowS >= exp - within

    /** Human description, e.g. "Valid for 21 h" or "Expired 2 h ago". */
    fun describe(prefs: Prefs, nowS: Long = System.currentTimeMillis() / 1000): String {
        val exp = prefs.tokenExp
        return when (state(prefs, nowS)) {
            State.SignedOut -> "Not signed in"
            State.Unknown -> "Signed in (expiry unknown; renewed automatically when RedGifs asks)"
            State.Expired -> "Session expired ${span(nowS - exp)} ago"
            else -> "Session valid for ${span(exp - nowS)}"
        }
    }

    private fun span(s: Long): String = when {
        s >= 86400 -> "${s / 86400} d ${(s % 86400) / 3600} h"
        s >= 3600 -> "${s / 3600} h ${(s % 3600) / 60} min"
        else -> "${(s / 60).coerceAtLeast(1)} min"
    }
}
