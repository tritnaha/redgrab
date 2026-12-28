package app.redgrab

import android.content.Context
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import java.io.File
import java.util.concurrent.atomic.AtomicLongArray

/**
 * How much the app downloads, by kind: lists and pages (the sites' answers: likes, collections, feeds, searches),
 * pictures (thumbnails), clips (played or saved), and the app's own files (updates, the picture check). Counted as it arrives over the network, before it is unpacked;
 * what comes from a cache on the phone isn't counted. Kept across restarts until it is reset.
 */
object Traffic {
    enum class Kind(val label: String) { Lists("Lists and pages"), Pictures("Pictures"), Clips("Clips"), App("App files") }

    private val bytes = AtomicLongArray(Kind.entries.size)
    private val calls = AtomicLongArray(Kind.entries.size)
    @Volatile var since: Long = 0L
        private set
    @Volatile private var file: File? = null
    @Volatile private var savedAt = 0L

    /** Which kind an answer is, by what the site says it is, else by its address. */
    fun kindOf(contentType: String?, path: String): Kind {
        val t = contentType?.lowercase().orEmpty()
        val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return when {
            t.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif") && !t.startsWith("video/") -> Kind.Pictures
            t.startsWith("video/") || t == "application/octet-stream" || t.contains("mpegurl") || ext in setOf("mp4", "m4s", "ts", "m3u8", "webm", "mov") -> Kind.Clips
            else -> Kind.Lists
        }
    }

    fun add(kind: Kind, n: Long, call: Boolean) {
        if (n > 0) { bytes.addAndGet(kind.ordinal, n); BatteryUse.data(n) }
        if (call) calls.incrementAndGet(kind.ordinal)
        val now = System.currentTimeMillis()
        if (now - savedAt > 20_000) { savedAt = now; save() }
    }

    /** Bytes so far, by kind. */
    fun bytes(): Map<Kind, Long> = Kind.entries.associateWith { bytes.get(it.ordinal) }
    fun calls(): Map<Kind, Long> = Kind.entries.associateWith { calls.get(it.ordinal) }
    fun total(): Long = Kind.entries.sumOf { bytes.get(it.ordinal) }

    /** "Lists and pages 12 MB (340) · Pictures 80 MB · Clips 1.2 GB" */
    fun summary(): String = Kind.entries.joinToString(" · ") { k -> "${k.label} ${Format.size(bytes.get(k.ordinal))}" }

    /** On the network client, where the bytes come in. */
    val interceptor = Interceptor { chain ->
        val r = chain.proceed(chain.request())
        val body = r.body ?: return@Interceptor r.also { add(Kind.Lists, 0, call = true) }
        // (A file of the app's own is asked for with its kind: by what comes it would be a clip.)
        val kind = chain.request().tag(Kind::class.java) ?: kindOf(r.header("Content-Type"), chain.request().url.encodedPath)
        add(kind, 0, call = true)
        val counted = object : ForwardingSource(body.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long = super.read(sink, byteCount).also { if (it > 0) add(kind, it, call = false) }
        }.buffer()
        r.newBuilder().body(counted.asResponseBody(body.contentType(), body.contentLength())).build()
    }

    // ---- kept on the phone ----

    fun load(ctx: Context) {
        val f = File(ctx.filesDir, "traffic.tsv")
        file = f
        val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
        since = lines.firstOrNull()?.toLongOrNull() ?: System.currentTimeMillis().also { since = it; save() }
        for (line in lines.drop(1)) {
            val p = line.split('\t')
            val k = Kind.entries.firstOrNull { it.name == p.getOrNull(0) } ?: continue
            bytes.set(k.ordinal, p.getOrNull(1)?.toLongOrNull() ?: 0)
            calls.set(k.ordinal, p.getOrNull(2)?.toLongOrNull() ?: 0)
        }
    }

    fun save() {
        val f = file ?: return
        runCatching {
            val tmp = File(f.path + ".new")
            tmp.writeText(since.toString() + "\n" + Kind.entries.joinToString("\n") { "${it.name}\t${bytes.get(it.ordinal)}\t${calls.get(it.ordinal)}" })
            tmp.renameTo(f)
        }
    }

    fun reset() {
        Kind.entries.forEach { bytes.set(it.ordinal, 0); calls.set(it.ordinal, 0) }
        since = System.currentTimeMillis()
        save()
    }

    /** What was downloaded between [before] (from [bytes]) and now, for the log: "Lists and pages 1.2 MB in 14 requests, Pictures …". */
    fun since(before: Map<Kind, Long>, callsBefore: Map<Kind, Long>): String {
        val now = bytes(); val c = calls()
        return Kind.entries.filter { (c[it] ?: 0) > (callsBefore[it] ?: 0) }.joinToString(", ") { k ->
            "${k.label} ${Format.size((now[k] ?: 0) - (before[k] ?: 0))} in %,d request(s)".format((c[k] ?: 0) - (callsBefore[k] ?: 0))
        }.ifEmpty { "nothing" }
    }
}
