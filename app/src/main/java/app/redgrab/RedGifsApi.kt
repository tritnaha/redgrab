package app.redgrab

import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A site's answer that couldn't be read. Its size is all that is said: the text itself would end up in the log. */
class BadAnswerException(chars: Int) : Exception("The site's answer couldn't be read ($chars characters)")

/** A site's answer as JSON; one that isn't is reported by its size (see [BadAnswerException]). */
internal fun jsonObject(text: String): JSONObject = try { JSONObject(text) } catch (e: org.json.JSONException) { throw BadAnswerException(text.length) }
internal fun jsonArray(text: String): JSONArray = try { JSONArray(text) } catch (e: org.json.JSONException) { throw BadAnswerException(text.length) }

/** [token]: the mark of the token that was refused, where one was sent. */
class AuthException(val code: Int = 401, val token: Int? = null) : IOException("RedGifs rejected the sign-in (expired or signed out)")
class HttpException(val code: Int, msg: String,
                    /** For HTTP 416: the file's real size, from the Content-Range header ("bytes star/total"), or -1. */
                    val rangeTotal: Long = -1,
                    /** For a niche RedGifs has renamed: the id it answers to now (see [nicheMovedTo]). */
                    val movedTo: String? = null) : IOException(msg)

/**
 * RedGifs' answer for a niche it has renamed: HTTP 301 with {"error":{"code":"NicheMoved","target":"<the id it answers to now>"}}
 * and nowhere to be sent on to (seen in the app's log, 2026-12). The new id, or null for any other answer.
 */
internal fun nicheMovedTo(code: Int, body: String): String? = if (code != 301) null else runCatching {
    JSONObject(body).optJSONObject("error")?.takeIf { it.optString("code") == "NicheMoved" }?.optString("target")?.takeIf { it.isNotBlank() && it.length <= 80 }
}.getOrNull()

/** Niches RedGifs has renamed: the id asked for → the id it answers to now, as the site said itself. Kept, so each is met only once. */
object NicheMoves {
    private const val MAX = 300
    @Volatile private var known: Map<String, String> = emptyMap()
    @Volatile private var keep: ((Map<String, String>) -> Unit)? = null

    /** What was kept from earlier runs, and where to keep what is learned from now on. */
    fun load(saved: Map<String, String>, keep: ((Map<String, String>) -> Unit)?) { known = saved; this.keep = keep }

    /** The id [id] answers to now (itself when it was never renamed). A rename of a rename is followed; a circle is not. */
    fun now(id: String): String {
        var at = id
        repeat(4) { at = known[at] ?: return at }
        return id
    }

    fun note(from: String, to: String) {
        if (from == to || known[from] == to) return
        val rest = (known - from).entries.toList().takeLast(MAX - 1).associate { it.key to it.value }
        known = rest + (from to to)
        keep?.invoke(known)
        AppLog.i("RedGifs renamed the niche ${AppLog.name(from)} to ${AppLog.name(to)}; asked for under the new name from now on")
    }
}

/**
 * A response body as text. Anything larger than [limit] is refused instead of read: no listing,
 * page or playlist the app asks for comes near it, so a larger answer is a broken or hostile one.
 */
internal fun okhttp3.Response.text(limit: Long = 16L * 1024 * 1024): String {
    val b = body ?: return ""
    val src = b.source()
    if (src.request(limit + 1)) throw java.io.IOException("The answer is too large (over ${limit / (1024 * 1024)} MB)")
    return src.buffer.readString(b.contentType()?.charset() ?: Charsets.UTF_8)
}

/**
 * RedGifs wants a human check (Cloudflare Turnstile) before continuing. The app shows the
 * check to the user, then posts the answer with [RedGifsApi.submitVerification] using [subject].
 */
class VerificationRequiredException(val subject: String) : IOException("RedGifs asks for a quick human check")

data class RgCollection(val id: String, val name: String, val count: Int = 0, val thumb: String? = null) {
    companion object {
        fun fromJson(j: JSONObject) = RgCollection(j.getString("id"), j.optString("name"), j.optInt("count"),
            j.optString("thumb").takeIf { it.startsWith("http") })
    }
}

/** A creator profile as returned alongside clips ("users" in feed responses). */
data class Performer(val username: String, val name: String, val verified: Boolean, val followers: Long, val avatar: String?) {
    companion object {
        fun fromJson(j: JSONObject) = Performer(j.getString("u"), j.optString("n"), j.optBoolean("v"), j.optLong("f"),
            j.optString("a").takeIf { it.startsWith("http") })
    }
}

/** A RedGifs niche (community), e.g. from the list of niches you follow. */
data class NicheInfo(val id: String, val name: String, val thumb: String?, val clips: Long, val subscribers: Long,
                     val tags: List<String> = emptyList(),
                     /** Audiences the niche is for ("straight", "gay", ...), as RedGifs labels it; empty = not labelled. */
                     val preferences: List<String> = emptyList())

/** One page of the niche list. */
data class NichePage(val niches: List<NicheInfo>, val pages: Int, val total: Int)

/** How the niche list can be ordered (the names RedGifs accepts). */
enum class NicheOrder(val api: String, val label: String) {
    Subscribers("subscribers", "Most followed"), Posts("posts", "Most clips"), Name("alphabetical_asc", "A–Z"), Match("best_match", "Best match"),
}

/** A search suggestion: a tag and how many clips carry it. */
data class TagSuggestion(val text: String, val clips: Long)

/**
 * What kinds of content to show. RedGifs labels clips and niches with an audience
 * ("sexuality"); these are its six labels. A clip is hidden when it carries a label that is
 * switched off, or when its tags say as much (not every clip is labelled, and other sites have
 * no labels at all). With all six on nothing is filtered.
 */
object ContentPrefs {
    val ALL = listOf("straight", "lesbian", "gay", "trans", "bisexual", "animated")
    /** What is shown until you choose otherwise: everything except gay and trans. */
    val DEFAULT = setOf("straight", "lesbian", "bisexual", "animated")
    fun label(v: String) = v.replaceFirstChar { it.uppercase() }

    private fun set(words: String): Set<String> = words.split(' ').toSet()
    private val GAY_WITH = "sex porn xxx nsfw boy boys guy guys men male males bro bros couple couples twink twinks bear bears daddy jock bareback anal cock dick cum kiss"

    /** Words in tags, niches and titles that put a clip under a label, whatever the site labelled it. */
    private val WORDS = mapOf(
        "gay" to set("gay gays twink twinks twunk twunks yaoi homosexual homosexuals gaymer gaymers gay4pay gaybrosgonewild gaybrosgonemild gaymersgonewild") +
            // Joined, as subreddits are written: "gaysex", "gaycouples".
            GAY_WITH.split(' ').map { "gay$it" },
        "trans" to set("trans transgender transexual transexuals transsexual transsexuals transvestite transvestites transgirl transgirls transwoman transwomen transfem tranny trannies shemale shemales tgirl tgirls ladyboy ladyboys femboy femboys femboi fembois " +
            "sissy sissies crossdress crossdressing crossdresser crossdressers futanari futa girlcock girldick boypussy bussy ftm mtf"),
        "lesbian" to set("lesbian lesbians yuri"),
        "bisexual" to set("bisexual"),
        "animated" to set("animated animation hentai anime cartoon sfm rule34"),
    )
    private val BY_WORD: Map<String, String> = WORDS.flatMap { (label, words) -> words.map { it to label } }.toMap()
    internal val labelWords: Set<String> get() = BY_WORD.keys
    private val TRANS_PHRASES = listOf("girl dick", "girl cock", "boy pussy", "t girl", "t girls", "she male", "she males", "lady boy", "lady boys", "cross dress", "cross dresser", "cross dressers", "cross dressing").map { it.split(' ') }.groupBy { it[0] }
    /** "My gay best friend" is in the room, "Trans Am" is a car. */
    private val MEANS_ELSE = mapOf("gay" to set("friend friends bestie bff"), "trans" to set("am europe siberian atlantic"))

    private fun meansElse(ws: List<String>, i: Int): Boolean {
        val other = MEANS_ELSE[ws[i]] ?: return false
        return ws.getOrNull(i + 1) in other || ws.getOrNull(i + 1) == "best" && ws.getOrNull(i + 2) in other
    }

    /**
     * The labels that [texts] (tags, niche names, a title) point to. A word that is only there to be denied ("no gay /
     * trans") doesn't count. Clips with men only are "gay" too ([Evidence.menOnly]), unless a woman is named in [texts] or in [beside].
     */
    fun labelsIn(texts: Iterable<String>, beside: Iterable<String> = emptyList()): Set<String> {
        val out = HashSet<String>()
        val cuts = texts.map(::Cut)
        for (c in cuts) for (ws in c.forms) {
            for (i in ws.indices) { val l = BY_WORD[ws[i]] ?: continue; if (l !in out && !meansElse(ws, i) && !Evidence.denied(ws, i)) out += l }
            if ("trans" !in out && Evidence.phrase(ws, TRANS_PHRASES) { !Evidence.denied(ws, it) }) out += "trans"
        }
        if ("gay" !in out && Evidence.menOnly(cuts, beside)) out += "gay"
        return out
    }

    /**
     * What of a clip is judged by its words. A RedGifs clip has no title of its own, only a caption; elsewhere (and for a
     * RedGifs clip found on Reddit) the title is often all there is.
     */
    fun texts(clip: Clip): List<String> = clip.tags + clip.niches + clip.nicheIds +
        if (OnlineSource.of(clip.id) == OnlineSource.RedGifs && OnlineSource.Reddit.label !in clip.sources) emptyList() else clip.sources + clip.description

    /** True when nothing is filtered: every label is on. */
    fun unfiltered(allowed: Set<String>) = allowed.containsAll(ALL)

    /** True when something labelled [labels] and described by [texts] passes with [allowed] switched on. */
    fun allows(allowed: Set<String>, labels: List<String>, texts: Iterable<String> = emptyList(), beside: Iterable<String> = emptyList()): Boolean {
        if (unfiltered(allowed)) return true
        if (labels.any { l -> l.lowercase().let { it in ALL && it !in allowed } }) return false
        return labelsIn(texts, beside).all { it in allowed }
    }

    /** Whether [clip] passes: its RedGifs labels, and what its tags, niches and title say. A caption can only speak for it. */
    fun allows(allowed: Set<String>, clip: Clip): Boolean = allows(allowed, clip.sexuality, texts(clip), listOf(clip.description))

    /** One line saying what is shown, for Settings. */
    fun summary(allowed: Set<String>) = if (unfiltered(allowed)) "No filter" else ALL.filter { it in allowed }.joinToString(", ") { label(it) }.ifEmpty { "Nothing" }
}

/**
 * One page of an online feed. Feeds without page numbers (Reddit, FikFap) continue from
 * [cursor] and say in [more] whether anything follows.
 */
data class OnlinePage(val clips: List<Clip>, val page: Int, val pages: Int, val cursor: String? = null, val more: Boolean? = null) {
    val hasMore get() = more ?: if (pages > 0) page < pages else clips.isNotEmpty()
}

/** Sort orders RedGifs' own site uses for online feeds. */
enum class OnlineOrder(val api: String, val label: String) {
    Trending("trending", "Trending"), New("new", "Newest"), TopWeek("top7", "Top this week"),
    TopMonth("top28", "Top this month"), TopAll("top", "Top all time"),
}

/** Extra data collected while paging feeds: niche names and creator profiles. */
class FeedExtras {
    val niches = HashMap<String, String>()        // niche id → display name
    val performers = HashMap<String, Performer>() // lower-case username → profile
}

/**
 * The private web API that www.redgifs.com itself uses. RedGifs no longer offers public
 * third-party API access, so endpoints and fields were taken from the site's own JavaScript
 * (2026-11) and may change without notice.
 *
 *  - GET  v2/feeds/for-you?page&count                  → {gifs, page, pages?, …} (user token only)
 *  - GET  v2/feeds/liked?type=g&page&count(10..100)   → {gifs, users, niches?, page, pages, total}
 *  - GET  v2/me/collections?page&count                 → {collections:[{folderId, folderName}], pages}
 *  - GET  v2/me/collections/{id}/gifs?page&count       → {gifs, users, page, pages, total}
 *  - GET  v2/gifs/{id}                                 → {gif, user}
 *  - GET  v2/niches/{id}                               → {niche:{id, name, …}}
 *  - POST v2/auth/rate-limit {subject, captcha}        ← answer to a 429 {error:{subject}} check
 */
class RedGifsApi(private val token: String, private val userAgent: String,
                 /** Only tests pass their own client (one that answers from canned replies). */
                 client: OkHttpClient? = null) {

    companion object {
        /** One shared client: connection reuse for API, thumbnails and downloads. */
        private val base: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            // What comes in over the network, by kind (see Traffic).
            .addNetworkInterceptor(Traffic.interceptor)
            .build()

        /**
         * Adds the user agent and the Origin/Referer the request's site expects (see
         * [SourceHeaders]) to every request: API calls, downloads, thumbnails and streaming.
         */
        fun clientFor(userAgent: String): OkHttpClient = base.newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host
                val b = req.newBuilder()
                // Reddit's API gets the app's own name (set on the request); everything else the browser's.
                if (req.header("User-Agent") == null || !SourceHeaders.isReddit(host)) b.header("User-Agent", userAgent)
                val (origin, referer) = SourceHeaders.forHost(host)
                origin?.let { b.header("Origin", it) }
                referer?.let { b.header("Referer", it) }
                chain.proceed(b.build())
            }
            .build()

        /**
         * Opens a media download. With [fromByte] > 0 asks for the rest of a partly saved file
         * (HTTP Range); check [Response.code] == 206 to know whether the server resumed.
         */
        fun download(http: OkHttpClient, url: String, fromByte: Long = 0): Response {
            val req = Request.Builder().url(url).apply { if (fromByte > 0) header("Range", "bytes=$fromByte-") }.build()
            val r = http.newCall(req).execute()
            if (!r.isSuccessful) {
                val code = r.code
                val total = r.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull() ?: -1
                r.close()
                throw HttpException(code, "HTTP $code downloading clip", total)
            }
            return r
        }

        /** The Likes page of the site asks for 30 at a time. */
        private const val LIKES_PER_PAGE = 30
        /** When likes have to be looked up one by one, stop at this many. */
        private const val MAX_LIKES_BY_ID = 600

        /** Cloudflare Turnstile site key used by www.redgifs.com for its human check. */
        const val TURNSTILE_SITE_KEY = "0x4AAAAAAAVj1T69HYyETNAA"
    }

    val http: OkHttpClient = client ?: clientFor(userAgent)

    private suspend fun get(path: String): JSONObject = jsonObject(getText(path))

    /** A request that changes something on your RedGifs account (follow a niche, add to a collection...). Returns the answer's text. */
    private suspend fun send(method: String, path: String, body: JSONObject? = null): String =
        getText(path, method, (body?.toString() ?: "").toRequestBody("application/json".toMediaType()).takeIf { body != null || method != "DELETE" })

    private suspend fun getText(path: String, method: String = "GET", body: okhttp3.RequestBody? = null): String {
        var attempt = 0
        while (true) {
            val req = Request.Builder()
                .url("https://api.redgifs.com/$path")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .method(method, if (method == "GET") null else body)
                .build()
            http.newCall(req).execute().use { r ->
                val body = r.text()
                when {
                    r.code == 401 || r.code == 403 -> throw AuthException(r.code, token.hashCode())
                    r.code == 429 -> {
                        // With a "subject", RedGifs wants a human check; without, it's plain rate limiting.
                        val subject = runCatching { JSONObject(body).optJSONObject("error")?.optString("subject") }.getOrNull()
                        if (!subject.isNullOrEmpty()) throw VerificationRequiredException(subject)
                        if (attempt >= 3) throw HttpException(429, "Rate limited by RedGifs; try again in a few minutes")
                        AppLog.w("Rate limited on ${path.substringBefore('?')}, waiting before retry")
                    }
                    !r.isSuccessful -> throw HttpException(r.code, "HTTP ${r.code} for ${AppLog.name(path.substringBefore('?'))}: ${body.take(200)}", movedTo = nicheMovedTo(r.code, body))
                    else -> return body
                }
            }
            attempt++
            delay(2000L * attempt)
        }
    }

    /**
     * Passes only for a logged-in user's token. RedGifs also hands a token to visitors who
     * aren't logged in, and most endpoints (the liked feed included, which just comes back empty)
     * accept it; the collections list answers 401 "UserTokenRequired" to those.
     */
    suspend fun checkSignedIn() {
        get("v2/me/collections?count=10&page=1")
    }

    /** Sends the user's Turnstile answer so RedGifs lets requests through again. */
    fun submitVerification(subject: String, captcha: String) {
        val body = JSONObject().put("subject", subject).put("captcha", captcha).toString()
            .toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url("https://api.redgifs.com/v2/auth/rate-limit")
            .header("Authorization", "Bearer $token").post(body).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw HttpException(r.code, "Verification was not accepted (HTTP ${r.code})")
        }
    }

    /**
     * Everything you've liked. Asked for exactly as the site's own Likes page asks (30 at a
     * time). If that feed comes back empty, the list of liked IDs is used instead and each clip
     * is looked up on its own.
     */
    /**
     * Your likes, newest first. With [known] (the IDs already on the phone) reading stops at the
     * first page that holds nothing new: a quick sync. Without it, all pages are read.
     */
    suspend fun likedClips(extras: FeedExtras, known: Set<String>? = null, onPage: suspend (page: Int, pages: Int, total: Int) -> Unit): List<Clip> {
        val fromFeed = paged("v2/feeds/liked?count=$LIKES_PER_PAGE&type=g", "Liked", extras, LIKES_PER_PAGE, onPage) { page ->
            known != null && page.isNotEmpty() && page.all { it.id in known }
        }
        if (fromFeed.isNotEmpty() || known != null) return fromFeed
        val ids = runCatching {
            val t = getText("v2/likes").trim()
            val arr = if (t.startsWith("[")) jsonArray(t)
            else jsonObject(t).let { it.optJSONArray("likes") ?: it.optJSONArray("gifs") ?: it.optJSONArray("items") ?: JSONArray() }
            (0 until arr.length()).mapNotNull { i ->
                when (val v = arr.opt(i)) { is String -> v; is JSONObject -> v.optString("id").ifEmpty { v.optString("gifId") }; else -> null }
            }.map { it.lowercase() }.filter { Clip.validId(it) }.distinct()
        }.onFailure { if (it is AuthException) throw it; AppLog.w("Could not read the list of liked IDs: ${it.message}") }.getOrDefault(emptyList())
        AppLog.i("The liked feed came back empty; RedGifs' list of liked IDs has ${ids.size}")
        val out = ArrayList<Clip>()
        for ((i, id) in ids.take(MAX_LIKES_BY_ID).withIndex()) {
            onPage(i + 1, ids.size.coerceAtMost(MAX_LIKES_BY_ID), ids.size)
            try { clip(id)?.let { out += it.copy(sources = setOf("Liked")) } }
            catch (e: HttpException) { if (e.code == 429) throw e } // a removed clip: leave it out
            delay(120)
        }
        return out
    }

    suspend fun myCollections(): List<RgCollection> {
        val out = mutableListOf<RgCollection>()
        var page = 1
        while (true) {
            val j = get("v2/me/collections?count=50&page=$page")
            val arr = j.optJSONArray("collections") ?: j.optJSONArray("items") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val c = arr.getJSONObject(i)
                val id = c.optString("folderId").ifEmpty { c.optString("id") }
                if (id.isNotEmpty()) out += RgCollection(
                    id, c.optString("folderName").ifEmpty { "Collection" }, c.optInt("contentCount"),
                    (c.optString("thumbnail").ifEmpty { c.optString("thumb") }).takeIf { it.startsWith("http") },
                )
            }
            val pages = j.optInt("pages", 0)
            if (arr.length() == 0 || pages in 1..page || (pages == 0 && arr.length() < 50)) break
            page++
        }
        return out
    }

    suspend fun collectionClips(c: RgCollection, extras: FeedExtras): List<Clip> =
        paged("v2/me/collections/${c.id}/gifs?count=100", c.name, extras, 100, onPage = { _, _, _ -> }).map { it.copy(colIds = setOf(c.id)) }

    /** One page of one of your collections, for looking through it online. */
    suspend fun collectionPage(collectionId: String, page: Int, extras: FeedExtras, count: Int = 40): OnlinePage =
        onlinePage("v2/me/collections/${enc(collectionId)}/gifs?count=$count&page=$page", page, extras)

    /** Fresh copy of one clip (new media URLs if the old ones stopped working). */
    suspend fun clip(id: String): Clip? =
        get("v2/gifs/$id").optJSONObject("gif")?.let { parseClip(it, "") }

    // ---- online browsing ---------------------------------------------------------------

    private fun niches(j: JSONObject): List<NicheInfo> {
        val arr = j.optJSONArray("niches") ?: j.optJSONArray("items") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val n = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = n.optString("id").ifEmpty { return@mapNotNull null }
            NicheInfo(id, n.optString("name").ifEmpty { id }, n.optString("thumbnail").takeIf { it.startsWith("http") },
                n.optLong("gifs"), n.optLong("subscribers"),
                n.optJSONArray("tags")?.strings() ?: emptyList(), n.optJSONArray("preferences")?.strings() ?: emptyList())
        }
    }

    /** Niches you follow on RedGifs. */
    suspend fun followedNiches(): List<NicheInfo> = niches(get("v2/niches/following"))

    /** The groups RedGifs sorts its niches into ("Amateur", "Fetish", ...). */
    suspend fun nicheCategories(): List<String> = get("v2/niches/categories").optJSONArray("categories")?.strings() ?: emptyList()

    /**
     * The niche list: all of them, or those matching [query] and/or in [category]. Checked against
     * the site (2026-11): it accepts the orders in [NicheOrder] and answers "bad sorting order" to others.
     */
    suspend fun searchNiches(query: String, category: String?, order: NicheOrder, page: Int, count: Int = 30): NichePage {
        val q = (if (query.isBlank()) "" else "&query=${enc(query.trim())}") + (if (category.isNullOrBlank()) "" else "&category=${enc(category)}")
        // "Best match" only means something with words to match.
        val o = if (order == NicheOrder.Match && query.isBlank()) NicheOrder.Subscribers else order
        val j = get("v2/niches/search?order=${o.api}&page=$page&count=$count$q")
        return NichePage(niches(j), j.optInt("pages", 0), j.optInt("total", 0))
    }

    /**
     * Follow or stop following a creator on your RedGifs account. Following needs a JSON body: sent with none, the site
     * answers 400 "error parsing json" (seen from the app on a phone). What goes in it is what another app for the
     * site sends from a profile; it could not be tried against the site from where this was written, so the app keeps
     * what you follow itself whatever the site answers.
     */
    suspend fun followCreator(username: String, follow: Boolean) {
        val path = "v1/me/follows/${enc(username)}"
        if (follow) send("PUT", path, JSONObject().put("source", "profile").put("source_id", JSONObject.NULL).put("position", 0)) else send("DELETE", path)
    }

    /** Follow or stop following a niche on your RedGifs account. */
    suspend fun followNiche(id: String, follow: Boolean) { atNiche(id) { send(if (follow) "POST" else "DELETE", "v2/niches/${enc(it)}/subscription") } }

    /**
     * Asks about a niche under the id it has now. When the site answers that it was renamed (see [nicheMovedTo]), it is
     * asked once more under the new id, and that one is kept ([NicheMoves]).
     */
    private suspend fun <T> atNiche(id: String, ask: suspend (String) -> T): T {
        val at = NicheMoves.now(id)
        return try { ask(at) } catch (e: HttpException) {
            val to = e.movedTo?.takeIf { it != at } ?: throw e
            NicheMoves.note(id, to)
            ask(to)
        }
    }

    /** Every tag the site has, with how many clips carry it (one request, about 7,500 tags). */
    suspend fun allTags(): List<Known> {
        val arr = get("v1/tags").optJSONArray("tags") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            o.optString("name").trim().takeIf { it.isNotEmpty() }?.let { Known(it, o.optLong("count")) }
        }
    }

    /** Every niche the site has (about 1,900, a hundred per request), most followed first. */
    suspend fun allNiches(): List<Known> {
        val out = ArrayList<Known>()
        var page = 1
        while (page <= 40) {
            val pg = searchNiches("", null, NicheOrder.Subscribers, page, count = 100)
            out += pg.niches.map { Known(it.name, it.subscribers, it.id, it.preferences) }
            if (pg.niches.isEmpty() || page >= pg.pages) break
            page++
            kotlinx.coroutines.delay(150)
        }
        return out.distinctBy { it.id }
    }

    /** Creators whose name matches what has been typed. */
    suspend fun suggestCreators(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        val arr = jsonArray(getText("v1/tags/suggest?query=${enc(query.trim())}"))
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.optString("type") != "creator") return@mapNotNull null
            o.optString("username").ifEmpty { o.optString("text").removePrefix("@") }.takeIf { it.isNotBlank() }
        }
    }

    /** Tags matching what has been typed so far, most used first. */
    suspend fun suggestTags(query: String): List<TagSuggestion> {
        if (query.isBlank()) return emptyList()
        val arr = jsonArray(getText("v2/search/suggest?query=${enc(query.trim())}"))
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.optString("type", "tag") != "tag") return@mapNotNull null
            o.optString("text").takeIf { it.isNotBlank() }?.let { TagSuggestion(it, o.optLong("gifs")) }
        }.sortedByDescending { it.clips }
    }

    // ---- changes to your RedGifs account, as the site's own pages make them ---------------

    /** Adds a clip to one of your collections. */
    suspend fun addToCollection(collectionId: String, clipId: String) {
        send("POST", "v2/me/collections/${enc(collectionId)}/gifs", JSONObject().put("gifId", clipId))
    }

    /**
     * Takes clips out of one of your collections, as the site's own "remove selected" does: a
     * DELETE to the collection's list with the clip IDs as a JSON array. Written from the site's
     * script; not run against an account from the build machine.
     */
    suspend fun removeFromCollection(collectionId: String, clipIds: List<String>) {
        if (clipIds.isEmpty()) return
        getText("v2/me/collections/${enc(collectionId)}/gifs", "DELETE", JSONArray(clipIds).toString().toRequestBody("application/json".toMediaType()))
    }

    /**
     * Takes a clip out of your likes, as the heart on the site's own pages does: a DELETE to the clip's "like", with
     * the JSON object the page sends (it carries nothing when the page gives no context). Written from the site's
     * script; not run against an account from the build machine.
     */
    suspend fun unlike(clipId: String) {
        getText("v2/gifs/${enc(clipId)}/like", "DELETE", "{}".toRequestBody("application/json".toMediaType()))
    }

    /** Creates a private collection and returns it (its ID is read from the answer, else looked up by name). */
    suspend fun createCollection(name: String): RgCollection {
        val text = send("POST", "v2/me/collections", JSONObject().put("folderName", name.trim()).put("description", JSONObject.NULL).put("published", false))
        val j = runCatching { JSONObject(text) }.getOrNull()
        val c = j?.optJSONObject("collection") ?: j
        val id = c?.optString("folderId").orEmpty().ifEmpty { c?.optString("id").orEmpty() }
        if (id.isNotEmpty()) return RgCollection(id, c?.optString("folderName").orEmpty().ifEmpty { name.trim() })
        return myCollections().firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: throw IOException("RedGifs didn't return the new collection")
    }

    /** The content preferences stored on your RedGifs account, or null when it has none. */
    suspend fun accountPrefs(): List<String>? = get("v1/me").optJSONArray("preferences")?.strings()

    /** Stores the content preferences on your RedGifs account, which its own feeds follow. */
    suspend fun setAccountPrefs(allowed: List<String>) = setMine("/preferences", allowed)

    /**
     * The tags blocked on your RedGifs account. Null when the answer doesn't say: an account that never had any may not have the field,
     * and neither would a site that has changed. Anything there that isn't a list of names is no answer to build on, and neither is one
     * that isn't an account, or that has the list somewhere else: what is there would be written over.
     */
    suspend fun blockedTags(): List<String>? {
        val me = get("v1/me"); val v = me.remove("blockedTags")
        if (v == null || v == JSONObject.NULL) {
            if (me.optString("username").isBlank() || ELSEWHERE.containsMatchIn(me.toString())) throw IOException("RedGifs' answer isn't an account as it was")
            return null
        }
        val a = v as? JSONArray ?: throw IOException("RedGifs' blocked tags aren't a list")
        return (0 until a.length()).map { a.opt(it) as? String ?: throw IOException("RedGifs' blocked tags aren't names") }.filter { it.isNotBlank() }
    }

    private val ELSEWHERE = Regex("\"blocked_?tags\"\\s*:", RegexOption.IGNORE_CASE)

    /** Stores the whole list of blocked tags on your RedGifs account, in place of the one there. */
    suspend fun setBlockedTags(tags: List<String>) = setMine("/blocked_tags", tags)

    /** One field of your account, as the site's own settings page stores it (read from its script, 2026-12): "add" also replaces. */
    private suspend fun setMine(path: String, value: List<String>) {
        send("PATCH", "v1/me", JSONObject().put("operations", JSONArray().put(JSONObject().put("op", "add").put("path", path).put("value", JSONArray(value)))))
    }

    private suspend fun onlinePage(path: String, page: Int, extras: FeedExtras): OnlinePage {
        val j = get(path)
        val arr = j.optJSONArray("gifs") ?: j.optJSONArray("items") ?: JSONArray()
        val clips = (0 until arr.length()).mapNotNull { parseClip(arr.getJSONObject(it), "Discover") }
        collectExtras(j, extras)
        return OnlinePage(clips, page, j.optInt("pages", 0))
    }

    /**
     * Clips in a niche. Niche feeds have their own sort names: checked against the site
     * (2026-11), it accepts hot, latest, best and oldest, and answers HTTP 400 "BadOrder" to
     * the trending / top7 / top28 that search uses. So: Trending → hot, Newest → latest, any Top → best.
     */
    suspend fun nicheClips(nicheId: String, order: OnlineOrder, page: Int, extras: FeedExtras, count: Int = 40): OnlinePage {
        val o = when (order) { OnlineOrder.Trending -> "hot"; OnlineOrder.New -> "latest"; else -> "best" }
        return atNiche(nicheId) { onlinePage("v2/niches/${enc(it)}/gifs?count=${count.coerceIn(10, 100)}&page=$page&order=$o&type=g", page, extras) }
    }

    /**
     * Your "For You" feed: what the site's home page shows a signed-in user. Needs a user's token
     * (a visitor gets 401 "UserTokenRequired"). The site also sends an analytics session ID with
     * this request; it is left out here.
     */
    suspend fun forYou(page: Int, extras: FeedExtras): OnlinePage = onlinePage("v2/feeds/for-you?page=$page&count=40", page, extras)

    /** Site-wide search by free text; an empty query gives the general feed in that order. */
    suspend fun searchClips(query: String, order: OnlineOrder, page: Int, extras: FeedExtras, count: Int = 40): OnlinePage {
        val q = if (query.isBlank()) "" else "&query=${enc(query.trim())}"
        // The search endpoint calls "newest" `latest`.
        val o = if (order == OnlineOrder.New) "latest" else order.api
        return onlinePage("v2/gifs/search?type=g&count=${count.coerceIn(10, 100)}&page=$page&order=$o$q", page, extras)
    }

    /**
     * Clips that carry every one of [tags]. Checked against the site (2026-11): "tags=a,b" returns
     * only clips with both, where the free-text "query=a b" also returns clips with just one.
     */
    suspend fun tagClips(tags: List<String>, order: OnlineOrder, page: Int, extras: FeedExtras, count: Int = 40): OnlinePage {
        val o = if (order == OnlineOrder.New) "latest" else order.api
        return onlinePage("v2/gifs/search?type=g&count=${count.coerceIn(10, 100)}&page=$page&order=$o&tags=${tags.joinToString(",") { enc(it.trim()) }}", page, extras)
    }

    /** A creator's clips. */
    suspend fun performerClips(username: String, order: OnlineOrder, page: Int, extras: FeedExtras): OnlinePage {
        val o = if (order == OnlineOrder.New || order == OnlineOrder.Trending) "new" else "top"
        return onlinePage("v2/users/${enc(username)}/search?type=g&count=40&page=$page&order=$o", page, extras)
    }

    /** RedGifs' own "related" list for a clip (based on its tags). */
    suspend fun relatedClips(clipId: String, page: Int, extras: FeedExtras) =
        onlinePage("v2/recommend/tags/${enc(clipId)}?count=40&page=$page", page, extras)

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Name of a niche (RedGifs community) by ID, or null if unknown. */
    suspend fun nicheName(id: String): String? = runCatching {
        atNiche(id) { get("v2/niches/$it") }.let { j -> (j.optJSONObject("niche") ?: j).optString("name").takeIf { it.isNotBlank() } }
    }.getOrNull()

    private suspend fun paged(base: String, source: String, extras: FeedExtras, perPage: Int, onPage: suspend (Int, Int, Int) -> Unit,
                              /** Given the clips of the page just read: true = nothing further is needed. */
                              stop: (List<Clip>) -> Boolean = { false }): List<Clip> {
        val out = mutableListOf<Clip>()
        var page = 1
        while (true) {
            val j = get("$base&page=$page")
            val arr = j.optJSONArray("gifs") ?: j.optJSONArray("items") ?: JSONArray()
            val before = out.size
            for (i in 0 until arr.length()) parseClip(arr.getJSONObject(i), source)?.let(out::add)
            collectExtras(j, extras)
            val pages = j.optInt("pages", 0)
            if (page == 1) {
                // What RedGifs answered, so an empty list can be told from a list the app couldn't read.
                AppLog.i("${AppLog.name(source)}: first page has ${arr.length()} item(s), ${out.size - before} usable; RedGifs reports ${j.optInt("total", 0)} in $pages page(s)")
                if (arr.length() == 0) AppLog.i("${AppLog.name(source)}: the empty answer holds " + j.keys().asSequence().sorted().joinToString(", ") { k ->
                    val v: Any? = j.opt(k)
                    "$k=" + when (v) { is JSONArray -> "[${v.length()}]"; is JSONObject -> "{${v.length()}}"; null -> "null"; else -> v.toString().take(20) }
                })
            }
            onPage(page, pages, j.optInt("total", 0))
            if (arr.length() == 0 || pages in 1..page || (pages == 0 && arr.length() < perPage)) break
            if (stop(out.subList(before, out.size))) break
            page++
            delay(250)
        }
        return out
    }

    /** Responses carry "users" (array or map) and sometimes "niches"; keep what's useful. */
    private fun collectExtras(j: JSONObject, extras: FeedExtras) {
        fun user(u: JSONObject) {
            val name = u.optString("username").ifEmpty { u.optString("userName") }.ifEmpty { return }
            extras.performers[name.lowercase()] = Performer(
                username = name, name = u.optString("name"), verified = u.optBoolean("verified"),
                followers = u.optLong("followers"), avatar = u.optString("profileImageUrl").takeIf { it.startsWith("http") },
            )
        }
        when (val users = j.opt("users")) {
            is JSONArray -> for (i in 0 until users.length()) users.optJSONObject(i)?.let(::user)
            is JSONObject -> users.keys().forEach { k -> users.optJSONObject(k)?.let(::user) }
            null -> {}
            else -> {}
        }
        j.optJSONArray("niches")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { n ->
                val id = n.optString("id"); val name = n.optString("name")
                if (id.isNotEmpty() && name.isNotEmpty()) extras.niches[id] = name
            }
        }
    }

    private fun parseClip(g: JSONObject, source: String): Clip? {
        // The ID becomes part of file names, so only plain IDs are accepted.
        val id = g.optString("id").lowercase().takeIf { Clip.validId(it) } ?: return null
        val urls = g.optJSONObject("urls") ?: return null
        fun url(k: String) = urls.optString(k).takeIf { it.startsWith("http") }
        val hd = url("hd")
        val sd = url("sd")
        if (hd == null && sd == null) return null // images or removed clips
        val w = g.optInt("width"); val h = g.optInt("height")
        val sexuality = when (val sx = g.opt("sexuality")) {
            is JSONArray -> sx.strings()
            is String -> listOf(sx).filter { it.isNotBlank() }
            null -> emptyList()
            else -> emptyList()
        }
        return Clip(
            id = id,
            hd = hd,
            sd = sd,
            thumb = url("thumbnail") ?: url("poster"),
            duration = g.optDouble("duration", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            width = w,
            height = h,
            hasAudio = g.optBoolean("hasAudio"),
            user = g.optString("userName").takeIf { it != "null" } ?: "",
            created = g.optLong("createDate"),
            sources = if (source.isEmpty()) emptySet() else setOf(source),
            tags = g.optJSONArray("tags")?.strings() ?: emptyList(),
            views = g.optLong("views"),
            likes = g.optLong("likes"),
            nicheIds = g.optJSONArray("niches")?.strings() ?: emptyList(),
            sexuality = sexuality,
            verified = g.optBoolean("verified"),
            description = g.optString("description").takeIf { it != "null" } ?: "",
        )
    }

}
