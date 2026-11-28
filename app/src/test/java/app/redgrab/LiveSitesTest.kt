package app.redgrab

import okhttp3.Request
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs the app's code for the sites other than RedGifs against the real sites. Skipped unless
 * asked for (REDGRAB_LIVE_SITES=1); the workflow "Live sites" runs it on GitHub's runner.
 *
 * It prints counts only: no titles, names or addresses. A site that answers with a bot check or
 * refuses the runner is reported as BLOCKED and is not a failure of the code; nothing is done to
 * get around it. Reddit needs a client ID (REDDIT_CLIENT_ID) and is skipped without one.
 */
class LiveSitesTest {
    private val ua = "Mozilla/5.0 (Linux; Android 16; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Mobile Safari/537.36"
    private val http = RedGifsApi.clientFor(ua)
    private val lines = ArrayList<String>()
    private var failures = 0

    private fun say(s: String) { println("LIVE  $s"); lines += s }

    /** Runs one check; tells a refusal by the site from a fault in the code. */
    private fun <T> check(site: String, what: String, body: () -> T): T? = try {
        body()
    } catch (e: SiteBlockedException) { say("$site · $what: BLOCKED (bot check)"); null
    } catch (e: HttpException) {
        if (e.code == 403 || e.code == 429 || e.code == 503) say("$site · $what: BLOCKED (HTTP ${e.code})") else { failures++; say("$site · $what: FAIL (HTTP ${e.code}: ${e.message?.take(160)})") }
        null
    } catch (e: Exception) { failures++; say("$site · $what: FAIL (${e.javaClass.simpleName}: ${e.message?.take(120)})"); null }

    private fun page(site: String, what: String, min: Int = 1, load: () -> OnlinePage): OnlinePage? = check(site, what) {
        val p = load()
        val c = p.clips
        val ok = c.size >= min && c.all { Clip.validId(it.id) && (it.hd != null || it.sd != null) } && c.map { it.id }.toSet().size == c.size
        say("$site · $what: ${if (ok) "ok" else "FAIL"} · ${c.size} clips, more=${p.hasMore}, thumbnail ${c.count { it.thumb != null }}, size ${c.count { it.width > 0 }}, " +
            "length ${c.count { it.duration > 0 }}, creator ${c.count { it.user.isNotEmpty() }}, tags ${c.count { it.tags.isNotEmpty() }}, labelled ${c.count { it.sexuality.isNotEmpty() }}")
        if (!ok) failures++
        p
    }

    /** The first bytes of a clip's file, with the headers the app sends: is it really a video, picture or playlist? */
    private fun media(site: String, clip: Clip?) {
        val url = clip?.hd ?: clip?.sd ?: return
        check(site, "file") {
            RedGifsApi.download(http, url).use { r ->
                val head = ByteArray(16).also { r.body!!.byteStream().read(it) }
                val text = String(head, Charsets.ISO_8859_1)
                val kind = when {
                    "ftyp" in text -> "MP4"; text.startsWith("#EXTM3U") -> "stream playlist"; text.startsWith("GIF8") -> "GIF"
                    head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() -> "WebM"; text.startsWith("RIFF") -> "WebP"; else -> "unknown"
                }
                say("$site · file: ${if (kind == "unknown") "FAIL" else "ok"} · $kind, type ${r.header("Content-Type")}, ${r.header("Content-Length") ?: "?"} bytes")
                if (kind == "unknown") failures++
            }
        }
        clip?.thumb?.let { t -> check(site, "thumbnail") { http.newCall(Request.Builder().url(t).build()).execute().use { r -> say("$site · thumbnail: ${if (r.isSuccessful) "ok" else "FAIL (HTTP ${r.code})"}"); if (!r.isSuccessful) failures++ } } }
    }

    @Test fun otherSitesAnswerAsTheCodeExpects() {
        assumeTrue("set REDGRAB_LIVE_SITES=1 to run against the real sites", System.getenv("REDGRAB_LIVE_SITES") == "1")

        // 4chan
        val boards = check("4chan", "boards") { FourChanApi(http).boards().also { b -> say("4chan · boards: ${if (b.size > 20 && b.any { it.name == "gif" && it.adult }) "ok" else "FAIL"} · ${b.size}, ${b.count { it.adult }} not work-safe"); if (b.size <= 20) failures++ } }
        val chan = page("4chan", "/gif/ threads") { FourChanApi(http).threads("", null, 1) }
        if (chan?.cursor != null) page("4chan", "/gif/ next page", min = 0) { FourChanApi(http).threads("", chan.cursor, 2) }
        if (boards != null) page("4chan", "another board (wsg)") { FourChanApi(http, "wsg").threads("", null, 1) }
        media("4chan", chan?.clips?.firstOrNull())

        // EroMe
        val hot = page("EroMe", "Hot") { EromeApi(http).explore(false, null, 1) }
        page("EroMe", "New") { EromeApi(http).explore(true, null, 1) }
        val found = page("EroMe", "search") { EromeApi(http).search("dance", null, 1) }
        if (found?.cursor != null) page("EroMe", "search, next page", min = 0) { EromeApi(http).search("dance", found.cursor, 2) }
        (hot ?: found)?.clips?.firstOrNull { it.user.isNotEmpty() }?.let { c -> page("EroMe", "an uploader") { EromeApi(http).user(c.user, null, 1) } }
        media("EroMe", (hot ?: found)?.clips?.firstOrNull())

        // sex.com
        val sx = page("sex.com", "search") { SexComApi(http).search("dance", 1) }
        page("sex.com", "search, page 2") { SexComApi(http).search("dance", 2) }
        val liked = page("sex.com", "most liked") { SexComApi(http).popular(1) }
        val liked2 = page("sex.com", "most liked, page 2") { SexComApi(http).popular(2) }
        if (liked != null && liked2 != null) say("sex.com · page 2 is another page: ${if (liked2.clips.none { c -> liked.clips.any { it.id == c.id } }) "ok" else "FAIL".also { failures++ }}")
        page("sex.com", "most liked, gay", min = 0) { SexComApi(http).popular(1, "gay") }
        val cats = check("sex.com", "categories") { SexComApi(http).categories().also { c -> say("sex.com · categories: ${if (c.size >= 40) "ok" else "FAIL".also { failures++ }} · ${c.size}") } }
        // The site's own category words (its public list), for matching them with the other sites' tags.
        cats?.chunked(15)?.forEach { say("sex.com · category list: " + it.joinToString(" ")) }
        cats?.firstOrNull()?.let { c -> page("sex.com", "a category, by its name") { SexComApi(http).search(SexComApi.categoryName(c), 1) } }
        cats?.firstOrNull()?.let { c ->
            check("sex.com", "a category's page") {
                val html = http.getText(okhttp3.HttpUrl.Builder().scheme("https").host("www.sex.com").addPathSegments("en/categories/$c").build(), mapOf("Accept" to "text/html"))
                say("sex.com · a category's page: ${html.length} chars, lists=${Regex("listApiPath\\\\?\":\\\\?\"([A-Za-z0-9_/:\\-]+)").findAll(html).map { it.groupValues[1] }.distinct().toList()} " +
                    "kinds=${Regex("pinType\\\\?\":\\\\?\"([a-z]+)").findAll(html).map { it.groupValues[1] }.distinct().toList()} " +
                    "param names=${Regex("\\\\?\"params\\\\?\":\\{([^}]{0,200})\\}").findAll(html).flatMap { m -> Regex("\\\\?\"([A-Za-z\\-]+)\\\\?\":").findAll(m.groupValues[1]).map { it.groupValues[1] } }.distinct().toList()} " +
                    "tagId numbers=${Regex("tagId\\\\?\":\\\\?\"?\\d+").findAll(html).count()} tabs=${Regex("href=\\\\?\"/[a-z]{2}/categories/$c/([a-z]+)").findAll(html).map { it.groupValues[1] }.distinct().toList()}")
            }
        }
        media("sex.com", sx?.clips?.firstOrNull())

        // FikFap (a post and a user known from gallery-dl's own tests, then hashtags)
        check("FikFap", "one post") { val p = FikFapApi(http).post("1429486"); say("FikFap · one post: ${if (p != null) "ok" else "FAIL (no playable post)"}"); if (p == null) failures++ }
        val user = page("FikFap", "a user") { FikFapApi(http).userPosts("alinevs", null, 1) }
        if (user?.cursor != null) page("FikFap", "a user, next page", min = 0) { FikFapApi(http).userPosts("alinevs", user.cursor, 2) }
        // A hashtag from a real post, so a 404 can't be the test's own guess at a name.
        val label = user?.clips?.flatMap { it.tags }?.groupingBy { it }?.eachCount()?.maxByOrNull { it.value }?.key
        say("FikFap · a hashtag was found on the user's posts: ${label != null}")
        val tag = page("FikFap", "hashtag") { FikFapApi(http).tagPosts(label ?: "amateur", null, 1) }
        if (tag?.cursor != null) page("FikFap", "hashtag, next page", min = 0) { FikFapApi(http).tagPosts(label ?: "amateur", tag.cursor, 2) }
        media("FikFap", (tag ?: user)?.clips?.firstOrNull())

        // Reddit
        val id = System.getenv("REDDIT_CLIENT_ID").orEmpty()
        if (id.isBlank()) say("Reddit: SKIPPED (no client ID set)") else {
            val store = object : RedditStore {
                override var redditClientId: String? = id; override var redditAccess: String? = null
                override var redditAccessExp: Long = 0; override var redditRefresh: String? = null; override var redditUser: String? = null
            }
            val api = RedditApi(store, http)
            val sub = page("Reddit", "a subreddit") { api.listing(Feed.Subreddit("gifs"), OnlineOrder.Trending, null, 1) }
            if (sub?.cursor != null) page("Reddit", "subreddit, next page", min = 0) { api.listing(Feed.Subreddit("gifs"), OnlineOrder.Trending, sub.cursor, 2) }
            page("Reddit", "front page", min = 0) { api.listing(Feed.RedditHome, OnlineOrder.Trending, null, 1) }
            check("Reddit", "subreddit search") { val s = api.searchSubreddits("gif"); say("Reddit · subreddit search: ${if (s.isNotEmpty()) "ok" else "FAIL"} · ${s.size}"); if (s.isEmpty()) failures++ }
            media("Reddit", sub?.clips?.firstOrNull { OnlineSource.of(it.id) == OnlineSource.Reddit && it.hd != null })
        }

        say("summary: ${lines.count { ": ok" in it }} ok, ${lines.count { "BLOCKED" in it }} blocked, ${lines.count { "FAIL" in it }} failed")
        if (failures > 0) fail("$failures check(s) failed:\n" + lines.filter { "FAIL" in it }.joinToString("\n"))
    }

    /**
     * Which of sex.com's account pages exist, asked signed out and without following a redirect: a page that
     * exists sends a visitor to the sign-in page, one that doesn't answers "not found". Prints the status and
     * where it points, nothing else. Cannot fail the run.
     */
    @Test fun sexComAccountPages() {
        assumeTrue("set REDGRAB_LIVE_SITES=1 to run against the real sites", System.getenv("REDGRAB_LIVE_SITES") == "1")
        val plain = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        for (path in listOf("favorites", "favorites/gifs", "favorites/pics", "favorites/pictures", "favorites/videos", "playlists", "playlists/gifs", "my-content", "my-content/gifs",
            "likes", "likes/gifs", "collections", "boards", "saved", "library", "profile", "account", "login", "no-such-page-xyz")) {
            runCatching {
                Thread.sleep(700)
                plain.newCall(Request.Builder().url("https://www.sex.com/en/$path").header("Accept", "text/html").build()).execute().use { r ->
                    val body = r.body?.byteStream()?.readNBytes(600_000)?.let { String(it, Charsets.UTF_8) }.orEmpty()
                    say("sxa /en/$path → ${r.code} to=${r.header("Location")?.substringBefore('?')} notFound=${"__next_error__" in body || "NEXT_NOT_FOUND" in body} " +
                        "listApi=${Regex("listApiPath\\\\?\":\\\\?\"([A-Za-z0-9_/:\\-]+)").find(body)?.groupValues?.get(1)} pinType=${Regex("pinType\\\\?\":\\\\?\"([a-z]+)").find(body)?.groupValues?.get(1)}")
                }
            }.onFailure { say("sxa /en/$path → ${it.javaClass.simpleName}") }
        }
    }

    /**
     * A signed-in look at sex.com's Favorites and Playlists, for building the app's reader from real answers.
     * Runs only when the repository has a secret SEXCOM_COOKIE (the "cookie" request header of a signed-in
     * browser session, set by the repository's owner). Prints shapes only: statuses, field names, counts and
     * API paths. Never a title, a name, an address, an ID or the cookie. Cannot fail the run.
     */
    @Test fun sexComSignedIn() {
        assumeTrue("set REDGRAB_LIVE_SITES=1 to run against the real sites", System.getenv("REDGRAB_LIVE_SITES") == "1")
        val cookie = System.getenv("SEXCOM_COOKIE").orEmpty().trim()
        if (cookie.isEmpty()) { say("sxs SKIPPED (no SEXCOM_COOKIE secret set)"); return }
        say("sxs cookie: ${cookie.split(';').size} part(s), names " + cookie.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.sorted())
        val plain = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        fun get(url: String, json: Boolean): Triple<Int, String?, String>? = runCatching {
            Thread.sleep(800)
            plain.newCall(Request.Builder().url(url).header("Cookie", cookie).header("Accept", if (json) "application/json" else "text/html").build()).execute().use { r ->
                Triple(r.code, r.header("Location")?.substringBefore('?'), r.body?.byteStream()?.readNBytes(3_000_000)?.let { String(it, Charsets.UTF_8) }.orEmpty())
            }
        }.onFailure { say("sxs ${url.substringAfter("sex.com")} → ${it.javaClass.simpleName}") }.getOrNull()
        /** Field names and the kind of each value, for an object or the first item of a list. Never values. */
        fun fields(o: org.json.JSONObject?) = o?.keys()?.asSequence()?.sorted()?.map { k -> "$k:${o.opt(k)?.javaClass?.simpleName?.take(6)}" }?.toList()
        fun jsonShape(label: String, url: String) {
            val (code, loc, body) = get(url, json = true) ?: return
            val line = StringBuilder("sxs $label → $code to=$loc")
            if (code in 200..299) runCatching {
                val t = body.trim()
                if (t.startsWith("[")) { val a = org.json.JSONArray(t); line.append(" list of ${a.length()} first=${fields(a.optJSONObject(0))}") }
                else { val j = org.json.JSONObject(t); line.append(" keys=${fields(j)}")
                    j.keys().asSequence().toList().forEach { k -> (j.opt(k) as? org.json.JSONArray)?.let { a -> line.append(" $k[${a.length()}] first=${fields(a.optJSONObject(0))}") }
                        (j.opt(k) as? org.json.JSONObject)?.let { o -> line.append(" $k{}=${fields(o)}") } } }
            }.onFailure { line.append(" (not JSON, ${body.length} chars)") }
            say(line.toString())
        }
        jsonShape("api user/current", "https://www.sex.com/portal/api/user/current")
        val apiPaths = sortedSetOf<String>()
        var playlistLinks = 0
        var firstPlaylist: String? = null
        for (path in listOf("favorites", "favorites/videos", "favorites/gifs", "playlists", "my-content", "gifs")) {
            var (code, loc, body) = get("https://www.sex.com/en/$path", json = false) ?: continue
            var hops = 0
            // Follow the site's own redirects by hand (a signed-in page may move on), a few steps at most.
            while (code in 300..399 && loc != null && hops < 3 && "login" !in loc) {
                val next = get(if (loc.startsWith("http")) loc else "https://www.sex.com$loc", json = false) ?: break
                say("sxs   /en/$path moved to ${loc.replace(Regex("\\d{3,}"), "#")}")
                code = next.first; loc = next.second; body = next.third; hops++
            }
            val found = Regex("/portal/api/[A-Za-z0-9_/:\\-]+").findAll(body).map { it.value }.toSortedSet()
            apiPaths += found
            val links = Regex("href=\\\\?\"(/[a-z]{2})?/playlists/([A-Za-z0-9_\\-]+)").findAll(body).map { it.groupValues[2] }.distinct().toList()
            if (path == "playlists") { playlistLinks = links.size; firstPlaylist = links.firstOrNull() }
            say("sxs page /en/$path → $code to=$loc signedOut=${loc?.contains("login") == true} chars=${body.length} " +
                "listApi=${Regex("listApiPath\\\\?\":\\\\?\"([A-Za-z0-9_/:\\-]+)").findAll(body).map { it.groupValues[1] }.distinct().toList()} " +
                "pinTypes=${Regex("pinType\\\\?\":\\\\?\"([a-z]+)").findAll(body).map { it.groupValues[1] }.distinct().toList()} api=$found playlistLinks=${links.size}")
            say("sxs   field names in /en/$path: " + Regex("\\\\?\"([A-Za-z]{2,28})\\\\?\":").findAll(body).map { it.groupValues[1] }.groupingBy { it }.eachCount().entries
                .filter { it.value >= 2 }.sortedByDescending { it.value }.take(70).joinToString { "${it.key}×${it.value}" })
        }
        say("sxs playlists linked from /en/playlists: $playlistLinks")
        firstPlaylist?.let { id ->
            val (code, loc, body) = get("https://www.sex.com/en/playlists/$id", json = false) ?: return@let
            say("sxs one playlist's page → $code to=$loc chars=${body.length} listApi=${Regex("listApiPath\\\\?\":\\\\?\"([A-Za-z0-9_/:\\-]+)").findAll(body).map { it.groupValues[1] }.distinct().toList()} " +
                "pinTypes=${Regex("pinType\\\\?\":\\\\?\"([a-z]+)").findAll(body).map { it.groupValues[1] }.distinct().toList()} api=${Regex("/portal/api/[A-Za-z0-9_/:\\-]+").findAll(body).map { it.value }.toSortedSet()}")
        }
        // The lists the pages name, and a few likely ones, asked as the site's own pages would.
        val q = "order=likeCount&sexual-orientation=straight&page=1&limit=40"
        for (p in (apiPaths.filter { ':' !in it } + listOf("/portal/api/user/favorites", "/portal/api/favorites", "/portal/api/favorites/videos", "/portal/api/favorites/gifs",
            "/portal/api/playlists", "/portal/api/user/playlists", "/portal/api/user/my-content/gifs", "/portal/api/user/my-content/videos")).distinct().take(24)) {
            jsonShape("api ${p.removePrefix("/portal/api/")}", "https://www.sex.com$p")
            jsonShape("api ${p.removePrefix("/portal/api/")} +paging", "https://www.sex.com$p?$q")
        }
    }
}
