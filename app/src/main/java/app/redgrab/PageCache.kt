package app.redgrab

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Pages of online lists as the sites answered them, kept for a short while so that the same page isn't
 * asked for again: after a filter chip is changed, a feed or site is gone back to, a page is opened a
 * second time, or the app is opened again. Kept in memory and (so that it outlasts the app being closed)
 * in the app's cache folder. "Refresh" and anything older than [KEEP_MS] ask the site.
 *
 * What is kept is the site's page before the app's own filters, so a different filter needs no request.
 */
class PageCache(private val dir: File?, private val now: () -> Long = System::currentTimeMillis) {
    companion object {
        /** How long a page counts as fresh. */
        const val KEEP_MS = 10 * 60_000L
        private const val MAX_FILES = 200
    }

    private val memory = HashMap<String, Pair<Long, OnlinePage>>()
    /** Pages answered from here rather than by a site, since the app started. */
    @Volatile var hits = 0
        private set

    /**
     * The name a page is kept under: the feed, its order, the page and where it continues from, and [salt],
     * which is everything else the answer depends on (the content filter, what is followed, who is signed in).
     */
    fun key(feed: Feed, order: OnlineOrder, page: Int, cursor: String?, salt: String): String =
        MessageDigest.getInstance("SHA-256").digest("$feed|${order.name}|$page|${cursor.orEmpty()}|$salt".toByteArray())
            .joinToString("") { "%02x".format(it) }.take(40)

    @Synchronized fun get(key: String): OnlinePage? {
        val t = now()
        memory[key]?.let { (at, page) -> if (t - at in 0 until KEEP_MS) { hits++; return page } else memory.remove(key) }
        val f = file(key) ?: return null
        val page = runCatching {
            val j = JSONObject(f.readText())
            val at = j.getLong("t")
            if (t - at !in 0 until KEEP_MS) { f.delete(); return null }
            val clips = j.getJSONArray("clips").let { a -> (0 until a.length()).map { Clip.fromJson(a.getJSONObject(it)) } }
            at to OnlinePage(clips, j.getInt("page"), j.getInt("pages"), j.optString("cursor").takeIf { j.has("cursor") }, if (j.has("more")) j.getBoolean("more") else null)
        }.getOrNull() ?: run { f.delete(); return null }
        memory[key] = page
        hits++
        return page.second
    }

    @Synchronized fun put(key: String, page: OnlinePage) {
        val t = now()
        memory[key] = t to page
        if (memory.size > MAX_FILES) memory.entries.removeAll { t - it.value.first !in 0 until KEEP_MS }
        val f = file(key) ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val j = JSONObject().put("t", t).put("page", page.page).put("pages", page.pages).put("clips", JSONArray(page.clips.map { it.toJson() }))
            page.cursor?.let { j.put("cursor", it) }
            page.more?.let { j.put("more", it) }
            File(f.path + ".tmp").apply { writeText(j.toString()) }.renameTo(f)
            // Old pages go; so do the oldest when there are too many.
            val all = f.parentFile?.listFiles { x -> x.name.endsWith(".json") }.orEmpty()
            all.filter { t - it.lastModified() > KEEP_MS }.forEach { it.delete() }
            if (all.size > MAX_FILES) all.sortedBy { it.lastModified() }.take(all.size - MAX_FILES).forEach { it.delete() }
        }
    }

    /** Forgets everything: asked for by "Refresh", and when what is on the phone must not say what was looked at (SFW mode, signing out). */
    @Synchronized fun clear() {
        memory.clear()
        runCatching { dir?.listFiles()?.forEach { it.delete() } }
    }

    private fun file(key: String): File? = dir?.let { File(it, "$key.json") }
}
