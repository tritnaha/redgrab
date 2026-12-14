package app.redgrab

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * sex.com with an account. The app's sign-in page keeps the site's session cookie; this is what is
 * asked of the site with it. So far that is one thing: a look at what the account's pages and lists
 * are shaped like, so that reading Favorites and Playlists can be written from real answers.
 */
object SexAccount {
    private const val SITE = "https://www.sex.com"

    private class Got(val code: Int, val location: String?, val body: String)

    private fun get(http: OkHttpClient, cookie: String, url: String, json: Boolean): Got? = runCatching {
        Thread.sleep(700)
        http.newCall(Request.Builder().url(url).header("Cookie", cookie).header("Accept", if (json) "application/json" else "text/html").build()).execute().use { r ->
            Got(r.code, r.header("Location")?.substringBefore('?'), r.body?.byteStream()?.readNBytes(3_000_000)?.let { String(it, Charsets.UTF_8) }.orEmpty())
        }
    }.getOrNull()

    /**
     * Whether the site takes [cookie] for a signed-in session. Only a refusal (401, 403, or being sent elsewhere) says no;
     * null = it couldn't be told (no answer, or an answer that says nothing about the sign-in, such as an error of the site's).
     */
    fun signedIn(http: OkHttpClient, cookie: String): Boolean? =
        get(http.newBuilder().followRedirects(false).build(), cookie, "$SITE/portal/api/user/current", json = true)?.let {
            when (it.code) { in 200..299 -> true; 401, 403, in 300..399 -> false; else -> null }
        }

    private val WORDS = setOf("en", "portal", "api", "user", "users", "current", "favorites", "playlists", "gifs", "videos", "pins", "pictures", "images",
        "my-content", "login", "search", "feed", "popular", "liked", "likes", "boards", "tags", "categories", "pornstars", "creators", "collections",
        "list", "lists", "me", "account", "settings", "clips", "content", "following", "followers", "history", "saved", "v1", "v2")

    /**
     * An address from a signed-in answer, reduced to its shape: the site's own words stay, anything else (a name, an ID)
     * becomes "*", and another site's address is only said to be one.
     */
    internal fun shape(address: String?): String? {
        if (address == null) return null
        val path = if (address.startsWith("http")) {
            val u = runCatching { java.net.URI(address) }.getOrNull() ?: return "(unreadable)"
            if (!ours(u.host)) return "(another site)"
            u.path.orEmpty()
        } else address
        return path.substringBefore('?').split('/').joinToString("/") { s ->
            if (s.isEmpty() || s.lowercase() in WORDS || s.startsWith(":") || Regex("[a-z]{2}").matches(s)) s else "*"
        }
    }

    private fun ours(host: String?) = host != null && (host == "sex.com" || host.endsWith(".sex.com"))

    /** Field names and the kind of each value. Never a value. */
    private fun fields(o: JSONObject?) = o?.keys()?.asSequence()?.sorted()?.map { k -> "$k:${o.opt(k)?.javaClass?.simpleName?.take(6)}" }?.toList()

    private val LIST_API = Regex("listApiPath\\\\?\":\\\\?\"([A-Za-z0-9_/:\\-]+)")
    private val PIN_TYPE = Regex("pinType\\\\?\":\\\\?\"([a-z]+)")
    private val API_PATH = Regex("/portal/api/[A-Za-z0-9_/:\\-]+")
    private val FIELD = Regex("\\\\?\"([A-Za-z]{2,28})\\\\?\":")
    private val PLAYLIST = Regex("href=\\\\?\"(/[a-z]{2})?/playlists/([A-Za-z0-9_\\-]+)")

    /**
     * What the account's pages and lists look like: statuses, where a page leads, the API paths and
     * field names in them, and how many of each. Never a title, a name, an address, an ID or the cookie:
     * the lines are meant to be read by someone else.
     */
    fun shapes(client: OkHttpClient, cookie: String): List<String> {
        val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val out = ArrayList<String>()
        out += "cookie: ${cookie.split(';').size} part(s), names " + cookie.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.sorted()
        fun api(label: String, url: String) {
            val g = get(http, cookie, url, json = true) ?: run { out += "$label → no answer"; return }
            val line = StringBuilder("$label → ${g.code} to=${shape(g.location)}")
            if (g.code in 200..299) runCatching {
                val t = g.body.trim()
                if (t.startsWith("[")) { val a = JSONArray(t); line.append(" list of ${a.length()} first=${fields(a.optJSONObject(0))}") }
                else {
                    val j = JSONObject(t)
                    line.append(" keys=${fields(j)}")
                    j.keys().asSequence().toList().forEach { k ->
                        (j.opt(k) as? JSONArray)?.let { a -> line.append(" $k[${a.length()}] first=${fields(a.optJSONObject(0))}") }
                        (j.opt(k) as? JSONObject)?.let { o -> line.append(" $k{}=${fields(o)}") }
                    }
                }
            }.onFailure { line.append(" (not JSON, ${g.body.length} chars)") }
            out += line.toString()
        }
        api("api user/current", "$SITE/portal/api/user/current")
        val apiPaths = sortedSetOf<String>()
        var firstPlaylist: String? = null
        for (path in listOf("favorites", "favorites/videos", "playlists", "my-content", "gifs")) {
            var g = get(http, cookie, "$SITE/en/$path", json = false) ?: run { out += "page /en/$path → no answer"; continue }
            var hops = 0
            // The site's own redirects are followed by hand, a few steps at most, and never to the sign-in page.
            while (g.code in 300..399 && g.location != null && hops < 3 && "login" !in g.location!!) {
                val loc = g.location!!
                out += "  /en/$path moved to ${shape(loc)}"
                // The session cookie goes to the site itself only, wherever a redirect points.
                if (loc.startsWith("http") && !ours(runCatching { java.net.URI(loc).host }.getOrNull())) break
                g = get(http, cookie, if (loc.startsWith("http")) loc else SITE + loc, json = false) ?: break
                hops++
            }
            val found = API_PATH.findAll(g.body).map { it.value }.toSortedSet()
            apiPaths += found
            val links = PLAYLIST.findAll(g.body).map { it.groupValues[2] }.distinct().toList()
            if (path == "playlists") firstPlaylist = links.firstOrNull()
            out += "page /en/$path → ${g.code} to=${shape(g.location)} signedOut=${g.location?.contains("login") == true} chars=${g.body.length} " +
                "lists=${LIST_API.findAll(g.body).map { shape(it.groupValues[1]) }.distinct().toList()} kinds=${PIN_TYPE.findAll(g.body).map { it.groupValues[1] }.distinct().toList()} " +
                "api=${found.map(::shape).distinct()} playlistLinks=${links.size}"
            out += "  field names in /en/$path: " + FIELD.findAll(g.body).map { it.groupValues[1] }.groupingBy { it }.eachCount().entries
                .filter { it.value >= 2 }.sortedByDescending { it.value }.take(70).joinToString { "${it.key}×${it.value}" }
        }
        firstPlaylist?.let { id ->
            val g = get(http, cookie, "$SITE/en/playlists/$id", json = false) ?: return@let
            out += "one playlist's page → ${g.code} to=${shape(g.location)} chars=${g.body.length} lists=${LIST_API.findAll(g.body).map { shape(it.groupValues[1]) }.distinct().toList()} " +
                "kinds=${PIN_TYPE.findAll(g.body).map { it.groupValues[1] }.distinct().toList()} api=${API_PATH.findAll(g.body).map { shape(it.value) }.distinct().toList()}"
        }
        // The lists the pages name, and a few likely ones, asked the way the site's own pages ask.
        val q = "order=likeCount&sexual-orientation=straight&page=1&limit=40"
        for (p in (apiPaths.filter { ':' !in it } + listOf("/portal/api/user/favorites", "/portal/api/favorites", "/portal/api/favorites/videos", "/portal/api/favorites/gifs",
            "/portal/api/playlists", "/portal/api/user/playlists", "/portal/api/user/my-content/gifs", "/portal/api/user/my-content/videos")).distinct().take(20)) {
            val label = shape(p)!!.removePrefix("/portal/api/")
            api("api $label", SITE + p)
            api("api $label +paging", "$SITE$p?$q")
        }
        return out
    }
}
