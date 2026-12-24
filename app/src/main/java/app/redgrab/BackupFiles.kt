package app.redgrab

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream

// Sending a backup's files, checking what arrived, and the record of how it went. No Android in here, so all of it is tested on the computer.

/** A file a backup or restore couldn't take, and why. */
data class FileFailed(val path: String, val why: String)

/**
 * A file as a backup names it: where it goes, its size and its MD5 (null in lists written before 13.117). [place]: where the
 * cloud has it, below "files": its path, or beside that when another file was there already ([beside]).
 */
data class BackupFileLine(val path: String, val bytes: Long, val md5: String?, val place: String = path) {
    companion object {
        private const val PIECE = 12
        private val BESIDE = Regex("~[0-9a-f]{$PIECE}(?=\\.[^./]+$)")

        /** "a.mp4" → "a~1f0c….mp4": a name of its own for a changed file, so that it never takes the place of the one before. */
        fun beside(path: String, md5: String): String {
            val dot = path.lastIndexOf('.')
            val name = path.substring(path.lastIndexOf('/') + 1)
            // The name stays within what a backup takes.
            val over = (name.length + PIECE + 1 - 200).coerceAtLeast(0)
            return path.substring(0, dot - over) + "~" + md5.take(PIECE) + path.substring(dot)
        }

        /** The path a [place] was made from; itself for one that is no [beside]. */
        fun plain(place: String): String = place.replace(BESIDE, "")
    }
}

/** A saved file to back up. [gone]: it is no longer there (deleted since the backup began), so there is nothing to miss. */
class BackupItem(val path: String, val size: Long, val modified: Long, val gone: () -> Boolean = { false }, val open: () -> InputStream)

/** No connection, or the service is down: the backup goes on later from where it is. */
class CloudCut(cause: Throwable) : IOException("No connection to ${ElgigantenCloud.NAME}", cause)

/** The MD5 of each saved file, kept with its size and date so that only new and changed files are read again. */
class Md5Notes(private val file: File) {
    private class Note(val size: Long, val modified: Long, val md5: String)
    private val notes = HashMap<String, Note>()
    private var fresh = 0

    init {
        runCatching {
            if (file.exists()) file.forEachLine { l ->
                val p = l.split('\t')
                if (p.size == 4) notes[p[0]] = Note(p[1].toLong(), p[2].toLong(), p[3])
            }
        }
    }

    /** [item] as the backup names it, read only when it isn't known as it is now. */
    fun of(item: BackupItem, progress: (Long) -> Unit = {}): BackupFileLine {
        notes[item.path]?.takeIf { item.modified > 0 && it.modified == item.modified && it.size == item.size }?.let { return BackupFileLine(item.path, it.size, it.md5) }
        var size = 0L
        val md5 = ElgigantenCloud.md5(item.open()) { size = it; progress(it) }
        notes[item.path] = Note(size, item.modified, md5)
        // Written now and then, so a backup cut short doesn't read everything again.
        if (++fresh % 100 == 0) save()
        return BackupFileLine(item.path, size, md5)
    }

    /** Writes the notes; with [only], those of files that are still there. */
    fun save(only: Set<String>? = null) {
        if (only != null) notes.keys.retainAll(only)
        val part = File(file.path + ".part")
        runCatching {
            part.bufferedWriter().use { w -> notes.forEach { (k, n) -> w.write("$k\t${n.size}\t${n.modified}\t${n.md5}\n") } }
            part.renameTo(file)
        }
    }
}

/** What was sent. [ok]: the files that are in the cloud as they are on the phone; [checked]: of those, how many the cloud's own checksum confirms. */
data class FilesSent(val ok: List<BackupFileLine>, val sent: Int, val bytes: Long, val there: Int, val checked: Int, val failed: List<FileFailed>)

/**
 * How far a backup or restore is: what it is doing and the percentage, and on lines of their own the count and, where known, the size. The percentage
 * goes by bytes where they are known ([done] of [total]), or else by files; 100% is only shown once everything is through.
 */
fun stepText(what: String, n: Int, of: Int, done: Long = 0, total: Long = 0): String {
    val pct = if (total > 0) done * 100 / total else if (of > 0) (n - 1L) * 100 / of else 0
    return "$what · ${pct.coerceIn(0, 100)}%\n" + "%,d of %,d".format(n, of) + if (total > 0) "\n${Format.size(done.coerceAtMost(total))} of ${Format.size(total)}" else ""
}

/** Reads every file's checksum. Returns the files as a backup names them, and those that can't be read. [keep]: the files there are; notes of others are dropped (null: none are). */
fun readSums(items: List<BackupItem>, notes: Md5Notes, check: () -> Unit, keep: Set<String>? = items.mapTo(HashSet()) { it.path }, progress: (String) -> Unit): Pair<List<BackupFileLine>, List<FileFailed>> {
    val lines = ArrayList<BackupFileLine>(items.size)
    val failed = ArrayList<FileFailed>()
    for ((i, item) in items.withIndex()) {
        check()
        if (i % 10 == 0) progress(stepText("Reading files", i + 1, items.size))
        try { lines += notes.of(item) { check() } } catch (e: Exception) {
            check()
            if (!item.gone()) failed += FileFailed(item.path, "Couldn't be read")
        }
    }
    notes.save(keep)
    return lines to failed
}

/** The cloud side of a backup: what is sent, and whether it arrived. [pause] is how long to wait before another try. */
class CloudSender(private val cloud: ElgigantenCloud, private val check: () -> Unit = {}, private val pause: (Int) -> Long = { 2000L * it }) {

    /** Waits [ms], unless the work is stopped meanwhile. */
    fun rest(ms: Long) { var left = ms; while (left > 0) { check(); Thread.sleep(left.coerceAtMost(200)); left -= 200 } }

    /** Does [what], up to three times when the connection drops or the service is busy. An answer (a refusal, a sign-in that ran out) is final. */
    fun <T> insist(what: () -> T): T {
        var tries = 0
        while (true) try { return what() } catch (e: IOException) {
            check()
            if (e is CloudRefused || ++tries >= 3) throw e
            rest(pause(tries))
        }
    }

    /** As [insist], where nothing can go on without it: no connection means later. */
    private fun <T> must(what: () -> T): T = try { insist(what) } catch (e: CloudRefused) { throw e } catch (e: IOException) { throw CloudCut(e) }

    private fun held(paths: Collection<String>): Map<String, CloudFile> = must { cloud.held(paths) }

    /** Whether the cloud has [f] as it is here: the same size and, where the cloud names a checksum, the same checksum. */
    private fun same(f: BackupFileLine, c: CloudFile?) = c != null && c.bytes == f.bytes && (c.md5 == null || f.md5 == null || c.md5 == f.md5)
    private fun confirmed(f: BackupFileLine, c: CloudFile?) = same(f, c) && c!!.md5 != null && f.md5 != null

    /**
     * Sends what the cloud lacks. A file it has differently is put beside the one there, which stays as it is. Then it reads the cloud's listing again and compares every file with
     * it. A file that fails is noted and the rest go on; several in a row mean that the cloud can't be reached
     * ([CloudCut]) or takes nothing more (its refusal). [need] is told the bytes to send before anything goes up.
     */
    fun send(items: List<BackupItem>, all: List<BackupFileLine>, need: (Long) -> Unit, sent: (Long) -> Unit, progress: (String) -> Unit): FilesSent {
        if (all.isEmpty()) return FilesSent(emptyList(), 0, 0, 0, 0, emptyList())
        progress("Looking in ${ElgigantenCloud.NAME}")
        var have = held(all.map { it.path })
        val lines = all.map { f ->
            val beside = f.md5?.let { f.copy(place = BackupFileLine.beside(f.path, it)) } ?: f
            if (same(f, have[f.path]) || (have[f.path] == null && !same(beside, have[beside.place]))) f else beside
        }
        val byPath = items.associateBy { it.path }
        val todo = lines.filter { !same(it, have[it.place]) }
        val total = todo.sumOf { it.bytes }
        need(total)
        var before = 0L // the bytes of the files before this one, sent or not
        val failed = LinkedHashMap<String, String>()
        val dropped = HashSet<String>()
        var row = 0
        var count = 0
        var bytes = 0L
        for ((i, f) in todo.withIndex()) {
            check()
            fun told(up: Long) = stepText("Uploading files", i + 1, todo.size, before + up, total)
            var shown = told(0)
            progress(shown)
            val item = byPath.getValue(f.path)
            try {
                insist {
                    cloud.upload("${ElgigantenCloud.FILES}/${f.place}", f.bytes, item.modified, f.md5!!, item.open) { up ->
                        check()
                        if (f.bytes >= 4L shl 20) told(up).let { if (it != shown) { shown = it; progress(it) } }
                    }
                }
                row = 0; count++; bytes += f.bytes
                sent(f.bytes)
            } catch (e: IOException) {
                check()
                if (item.gone()) { dropped += f.path; continue }
                failed[f.path] = if (e is CloudRefused) "Refused (HTTP ${e.code})" else "Not sent"
                if (++row >= 4) throw if (e is CloudRefused) e else CloudCut(e)
            } catch (e: SecurityException) {
                if (item.gone()) dropped += f.path else failed[f.path] = "Couldn't be read"
            } finally { before += f.bytes }
        }
        // What arrived, as the cloud itself lists it. A listing can lag behind for a moment, so a difference is looked at again.
        if (count > 0) {
            val mine = todo.filter { it.path !in failed && it.path !in dropped }
            for (look in 1..3) {
                progress("Checking what arrived")
                have = held(lines.map { it.path })
                if (mine.all { same(it, have[it.place]) }) break
                if (look < 3) rest(pause(look))
            }
            for (f in mine) if (!same(f, have[f.place])) { failed[f.path] = if (have[f.place] == null) "Not there after sending" else "Arrived different"; count--; bytes -= f.bytes }
        }
        val ok = lines.filter { it.path !in failed && it.path !in dropped }
        return FilesSent(ok, count, bytes, lines.size - todo.size, ok.count { confirmed(it, have[it.place]) }, failed.map { FileFailed(it.key, it.value) })
    }

    /** Puts a backup's list in place and makes sure that it is the one that was sent. */
    fun sendList(name: String, list: ByteArray) {
        val line = BackupFileLine(name, list.size.toLong(), ElgigantenCloud.md5(list.inputStream()))
        must { cloud.upload(name, line.bytes, System.currentTimeMillis(), line.md5!!, { list.inputStream() }) { check() } }
        for (look in 1..3) {
            if (same(line, must { cloud.list() }.firstOrNull { it.name == name })) return
            if (look < 3) rest(pause(look))
        }
        throw IOException("The backup's list didn't arrive as it was sent")
    }

    /**
     * Of edited files ([edits], by path) those that can be made again from what the cloud holds: the very file each was
     * made from is there, confirmed by the cloud's own checksum. Answers that file's size, checksum and place for each.
     */
    fun covered(edits: Map<String, EditRecipe>): List<BackupFileLine> {
        if (edits.isEmpty()) return emptyList()
        val have = held(edits.values.map { it.file })
        return edits.mapNotNull { (path, r) -> source(r, have)?.let { BackupFileLine(path, r.bytes, r.md5, it) } }
    }

    /** Where the cloud has the file [r] starts from; null when it hasn't. */
    fun find(r: EditRecipe): String? = source(r, held(listOf(r.file)))

    private fun source(r: EditRecipe, have: Map<String, CloudFile>) =
        listOf(r.file, BackupFileLine.beside(r.file, r.md5)).firstOrNull { p -> have[p]?.let { it.bytes == r.bytes && it.md5 == r.md5 } == true }

    /** Of a backup's [lines]: those the cloud no longer has, and those it has a newer copy of (backups share one copy of each file). */
    fun compare(lines: List<BackupFileLine>): Pair<List<BackupFileLine>, List<BackupFileLine>> {
        if (lines.isEmpty()) return emptyList<BackupFileLine>() to emptyList()
        val have = held(lines.map { it.place })
        val (there, missing) = lines.partition { it.place in have }
        return missing to there.filter { !same(if (it.bytes < 0) it.copy(bytes = have.getValue(it.place).bytes) else it, have[it.place]) }
    }

    /** The checksums the cloud names for its files. */
    fun sums(paths: Collection<String>): Map<String, String> = held(paths).mapNotNull { (k, v) -> v.md5?.let { k to it } }.toMap()
}

/** "1 clip", "1,200 clips" */
fun counted(n: Int, what: String) = "%,d %s%s".format(n, what, if (n == 1) "" else "s")

/** How a backup or a restore went, kept for Settings. */
data class BackupRecord(
    val at: Long, val restore: Boolean, val cloud: Boolean, val folder: String, val withFiles: Boolean, val auto: Boolean,
    val clips: Int = 0,
    /** Files that belong to it, and how many of those are in it (or were put back or there already). */
    val files: Int = 0, val done: Int = 0,
    val sent: Int = 0, val bytes: Long = 0,
    /** Files whose checksum was compared and is right. */
    val checked: Int = 0,
    /** Files that failed; of a great many, only the first are named and [unnamed] counts the rest. */
    val failed: List<FileFailed> = emptyList(), val unnamed: Int = 0,
    /** Why it didn't finish; null = it did. */
    val error: String? = null,
) {
    enum class Outcome { Complete, Partial, Failed }
    val failedCount get() = failed.size + unnamed
    val outcome get() = when { error != null -> Outcome.Failed; failedCount > 0 -> Outcome.Partial; else -> Outcome.Complete }

    /** Where it is: "Elgiganten Cloud" or "File". */
    val place get() = if (cloud) ElgigantenCloud.NAME else "File"

    /** "Complete · with files", "Partial · with files", "Not finished · links only" */
    fun kind() = (if (outcome == Outcome.Failed) "Not finished" else outcome.name) + " · " + if (withFiles) "with files" else "links only"

    /** "1,200 clips · 980 files", "978 of 980 files · 2 failed", or why it didn't finish. */
    fun result() = when (outcome) {
        Outcome.Failed -> error!!
        Outcome.Partial -> "%,d of %,d files · %,d failed".format(done, files, failedCount)
        Outcome.Complete -> listOfNotNull(counted(clips, "clip") + if (restore) " added" else "", if (withFiles) counted(files, "file") else null).joinToString(" · ")
    }

    fun toJson(): String = JSONObject().put("at", at).put("restore", restore).put("cloud", cloud).put("folder", folder).put("withFiles", withFiles).put("auto", auto)
        .put("clips", clips).put("files", files).put("done", done).put("sent", sent).put("bytes", bytes).put("checked", checked).put("failedCount", failedCount)
        .put("failed", JSONArray().also { a -> failed.take(MAX_FAILED).forEach { a.put(JSONArray().put(it.path).put(it.why)) } })
        .apply { if (error != null) put("error", error) }.toString()

    companion object {
        private const val MAX_FAILED = 500
        fun fromJson(s: String?): BackupRecord? = runCatching {
            val j = JSONObject(s ?: return null)
            val f = j.getJSONArray("failed")
            BackupRecord(j.getLong("at"), j.getBoolean("restore"), j.getBoolean("cloud"), j.getString("folder"), j.getBoolean("withFiles"), j.getBoolean("auto"),
                j.getInt("clips"), j.getInt("files"), j.getInt("done"), j.getInt("sent"), j.getLong("bytes"), j.getInt("checked"),
                (0 until f.length()).map { i -> f.getJSONArray(i).let { FileFailed(it.getString(0), it.getString(1)) } }, j.getInt("failedCount") - f.length(),
                if (j.has("error")) j.getString("error") else null)
        }.getOrNull()
    }
}

/** From this many bytes on, Wi-Fi only is what a backup started by hand proposes. It is never forced on one. */
const val BIG_BACKUP = 2_000_000_000L
