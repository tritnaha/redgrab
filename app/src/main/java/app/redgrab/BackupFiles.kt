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
 * cloud has it, below "files": its path, or beside that when another file was there already ([beside]). [seal]: what
 * it is once encrypted, where the cloud is; not part of a list.
 */
data class BackupFileLine(val path: String, val bytes: Long, val md5: String?, val place: String = path, val seal: Seal? = null) {
    /** The SHA-256 of a file, which its encryption starts from, and the MD5 of what comes out: the one the cloud will name. */
    data class Seal(val sha256: String, val md5: String)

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
    /** [seal] belongs to the password whose [CloudCrypt.id] is [key]. */
    private class Note(val size: Long, val modified: Long, val md5: String, val key: String? = null, val seal: BackupFileLine.Seal? = null)
    private val notes = HashMap<String, Note>()
    /** The files asked about since these notes were opened: there, whatever list [save] is given. */
    private val asked = HashSet<String>()
    private var fresh = 0

    init {
        runCatching {
            if (file.exists()) file.forEachLine { l ->
                val p = l.split('\t')
                if (p.size == 4) notes[p[0]] = Note(p[1].toLong(), p[2].toLong(), p[3])
                if (p.size == 7) notes[p[0]] = Note(p[1].toLong(), p[2].toLong(), p[3], p[4], BackupFileLine.Seal(p[5], p[6]))
            }
        }
    }

    /** [item] as the backup names it, read only when it isn't known as it is now. With [crypt], also what it is once encrypted: read twice for that. */
    fun of(item: BackupItem, crypt: CloudCrypt? = null, progress: (Long) -> Unit = {}): BackupFileLine {
        asked += item.path
        notes[item.path]?.takeIf { item.modified > 0 && it.modified == item.modified && it.size == item.size && (crypt == null || it.key == crypt.id) }
            ?.let { return BackupFileLine(item.path, it.size, it.md5, seal = if (crypt == null) null else it.seal) }
        var size = 0L
        val sha = java.security.MessageDigest.getInstance("SHA-256")
        val md5 = ElgigantenCloud.md5(if (crypt == null) item.open() else java.security.DigestInputStream(item.open(), sha)) { size = it; progress(it) }
        val seal = crypt?.let { c -> sha.digest().let { BackupFileLine.Seal(it.joinToString("") { b -> "%02x".format(b) }, ElgigantenCloud.md5(c.sealing(item.open(), c.nonceFor(it)), progress)) } }
        notes[item.path] = Note(size, item.modified, md5, crypt?.id, seal)
        // Written now and then, so a backup cut short doesn't read everything again.
        if (++fresh % 100 == 0) save()
        return BackupFileLine(item.path, size, md5, seal = seal)
    }

    /** Writes the notes; with [only], those of files that are still there. */
    fun save(only: Set<String>? = null) {
        if (only != null) notes.keys.retainAll { it in only || it in asked }
        val part = File(file.path + ".part")
        runCatching {
            part.bufferedWriter().use { w -> notes.forEach { (k, n) -> w.write("$k\t${n.size}\t${n.modified}\t${n.md5}${n.seal?.let { "\t${n.key}\t${it.sha256}\t${it.md5}" }.orEmpty()}\n") } }
            part.renameTo(file)
        }
    }
}

/**
 * Where the encrypted copy of a file is and what checksum the cloud names for it, by the file's own MD5. Noted as files go
 * up or come down, for what is asked when the file itself is no longer on the phone: whether the original of an edit is
 * in the cloud. [place]: the account, folder and password it is about ([ElgigantenCloud.place]).
 */
class Seals(private val file: File, private val place: String) {
    data class At(val bytes: Long, val place: String, val md5: String)
    private val notes = LinkedHashMap<String, At>()

    init {
        runCatching {
            val lines = if (file.exists()) file.readLines() else emptyList()
            if (lines.firstOrNull() == "#$place") for (l in lines.drop(1)) { val p = l.split('\t'); if (p.size == 4 && p[3].length == 32) notes[p[0]] = At(p[1].toLong(), p[2], p[3]) }
        }
    }

    operator fun get(md5: String): At? = notes[md5]
    fun places(): List<String> = notes.values.map { it.place }
    /** Every note, in the order they were made. */
    fun all(): Map<String, At> = notes

    /** The cloud doesn't have these there any more. */
    fun forget(gone: Collection<String>) {
        if (!notes.keys.removeAll(gone.toSet())) return
        val part = File(file.path + ".part")
        part.bufferedWriter().use { w -> w.write("#$place\n"); notes.forEach { (k, a) -> w.write("$k\t${a.bytes}\t${a.place}\t${a.md5}\n") } }
        // (A note that stays would be looked for again and again: better a job that failed, which waits longer each time.)
        if (!part.renameTo(file)) throw java.io.IOException("The notes of the cloud's files can't be written.")
    }

    fun note(more: Map<String, At>) {
        val new = more.filter { (k, v) -> notes[k] != v }
        if (new.isEmpty()) return
        notes += new
        // Added at the end, a later line counting over an earlier one; begun anew where the notes are about another place.
        runCatching {
            val mine = file.exists() && file.bufferedReader().use { it.readLine() } == "#$place"
            java.io.FileOutputStream(file, mine).bufferedWriter().use { w -> if (!mine) w.write("#$place\n"); new.forEach { (k, a) -> w.write("$k\t${a.bytes}\t${a.place}\t${a.md5}\n") } }
        }
    }
}

/** What was sent. [ok]: the files that are in the cloud as they are on the phone; [checked]: of those, how many the cloud's own checksum confirms. */
data class FilesSent(val ok: List<BackupFileLine>, val sent: Int, val bytes: Long, val there: Int, val checked: Int, val failed: List<FileFailed>,
                     /** Those the cloud's own checksum confirms, by path. */
                     val sure: Set<String> = emptySet())

/** What [CloudSender.send] says it is doing. */
const val UPLOADING = "Uploading files"

/** Where one part of a longer upload begins and how much there is in all, for its progress. */
data class SendPart(val files: Int, val bytes: Long, val ofFiles: Int, val ofBytes: Long)

/**
 * How far a backup or restore is: what it is doing and the percentage, and on lines of their own the count and, where known, the size. The percentage
 * goes by bytes where they are known ([done] of [total]), or else by files; 100% is only shown once everything is through.
 */
fun stepText(what: String, n: Int, of: Int, done: Long = 0, total: Long = 0): String {
    val pct = if (total > 0) done * 100 / total else if (of > 0) (n - 1L) * 100 / of else 0
    return "$what · ${pct.coerceIn(0, 100)}%\n" + "%,d of %,d".format(n, of) + if (total > 0) "\n${Format.size(done.coerceAtMost(total))} of ${Format.size(total)}" else ""
}

/**
 * Reads every file's checksum. Returns the files as a backup names them, and those that can't be read. [keep]: the files there are;
 * notes of others are dropped (null: none are). [between]: has its turn before each file, true when it did something ([NewFirst]).
 */
fun readSums(items: List<BackupItem>, notes: Md5Notes, check: () -> Unit, keep: Set<String>? = items.mapTo(HashSet()) { it.path }, crypt: CloudCrypt? = null,
             between: () -> Boolean = { false }, progress: (String) -> Unit): Pair<List<BackupFileLine>, List<FileFailed>> {
    val lines = ArrayList<BackupFileLine>(items.size)
    val failed = ArrayList<FileFailed>()
    for ((i, item) in items.withIndex()) {
        check()
        if (between() || i % 10 == 0) progress(stepText("Reading files", i + 1, items.size))
        try { lines += notes.of(item, crypt) { check() } } catch (e: Exception) {
            check()
            if (!item.gone()) failed += FileFailed(item.path, "Couldn't be read")
        }
    }
    notes.save(keep)
    return lines to failed
}

/** What [CloudSender.match] found, by path: the files the cloud has as they are here, and those it has in another version. */
data class Matched(val there: Set<String>, val other: Set<String>)

/** The cloud side of a backup: what is sent, and whether it arrived. [pause] is how long to wait before another try. */
class CloudSender(private val cloud: ElgigantenCloud, private val check: () -> Unit = {}, private val seals: Seals? = null, private val pause: (Int) -> Long = { 2000L * it }) {
    /** What [send] is one part of, for what it says of its progress. */
    var part: SendPart? = null
    /** Has its turn before each file that [send] sends; [passed] tells of a file that is no longer the one that was listed. */
    var between: () -> Boolean = { false }
    var passed: (String) -> Boolean = { false }
    /** Every file is put in the cloud, also one that is there; those in it have been. */
    var again: SentAgain? = null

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
    fun <T> must(what: () -> T): T = try { insist(what) } catch (e: CloudRefused) { throw e } catch (e: IOException) { throw CloudCut(e) }

    /** What the cloud has in the folders [paths] are in. */
    fun held(paths: Collection<String>): Map<String, CloudFile> = must { cloud.held(paths) }

    /** Whether the cloud has [f] as it is here: the same size and, where the cloud names a checksum, the same checksum. */
    private fun same(f: BackupFileLine, c: CloudFile?) = c != null && c.bytes == f.bytes && (c.md5 == null || mine(f) == null || c.md5 == mine(f))
    fun confirmed(f: BackupFileLine, c: CloudFile?) = same(f, c) && c!!.md5 != null && mine(f) != null
    /** The checksum the cloud should name for [f]. */
    private fun mine(f: BackupFileLine) = if (cloud.crypt == null) f.md5 else f.seal?.md5

    /** Encrypted, a file's place carries a piece of its checksum: another file never has the same. null: unencrypted, where it goes by what is there ([places]). */
    private fun sealed(all: List<BackupFileLine>) = if (cloud.crypt == null) null else all.map { it.copy(place = CloudLayout.clip(it.path, it.seal!!.sha256).removePrefix("${CloudLayout.CLIPS}/")) }
    private fun places(all: List<BackupFileLine>, have: Map<String, CloudFile>) = all.map { f ->
        val beside = f.md5?.let { f.copy(place = BackupFileLine.beside(f.path, it)) } ?: f
        if (same(f, have[f.path]) || (have[f.path] == null && !same(beside, have[beside.place]))) f else beside
    }

    /** Which of [all] the cloud has, by size and checksum. Nothing is sent. */
    fun match(all: List<BackupFileLine>): Matched {
        if (all.isEmpty()) return Matched(emptySet(), emptySet())
        val placed = sealed(all)
        val have = held((placed ?: all).map { it.place })
        val (there, rest) = (placed ?: places(all, have)).partition { same(it, have[it.place]) }
        noteSeals(there, have)
        val names = have.keys.mapTo(HashSet()) { p -> if (cloud.crypt == null) BackupFileLine.plain(p) else CloudLayout.clipAt("${CloudLayout.CLIPS}/$p")?.first ?: p }
        return Matched(there.mapTo(HashSet()) { it.path }, rest.map { it.path }.filterTo(HashSet()) { it in names })
    }

    private fun noteSeals(lines: List<BackupFileLine>, have: Map<String, CloudFile>) {
        if (cloud.crypt != null) seals?.note(lines.filter { confirmed(it, have[it.place]) }.associate { it.md5!! to Seals.At(it.bytes, it.place, it.seal!!.md5) })
    }

    /**
     * Sends what the cloud lacks. A file it has differently is put beside the one there, which stays as it is. Then it reads the cloud's listing again and compares every file with
     * it. A file that fails is noted and the rest go on; several in a row mean that the cloud can't be reached
     * ([CloudCut]) or takes nothing more (its refusal). [need] is told the bytes to send before anything goes up.
     */
    fun send(items: List<BackupItem>, all: List<BackupFileLine>, need: (Long) -> Unit, sent: (Long) -> Unit, progress: (String) -> Unit): FilesSent {
        if (all.isEmpty()) return FilesSent(emptyList(), 0, 0, 0, 0, emptyList())
        progress("Looking in ${ElgigantenCloud.NAME}")
        val placed = sealed(all)
        var have = held((placed ?: all).map { it.place })
        val lines = placed ?: places(all, have)
        val byPath = items.associateBy { it.path }
        val todo = lines.filter { l -> !same(l, have[l.place]) || again.let { it != null && l.path !in it } }
        val total = todo.sumOf { it.bytes }
        need(total)
        var before = 0L // the bytes of the files before this one, sent or not
        val failed = LinkedHashMap<String, String>()
        val dropped = HashSet<String>()
        var row = 0
        // Those that were offered; the cloud can have what is in one already, and then nothing of it goes up.
        var tried = false
        val went = HashSet<String>()
        var count = 0
        var bytes = 0L
        for ((i, f) in todo.withIndex()) {
            check()
            between()
            // What this was is no longer on the phone.
            if (passed(f.path)) { dropped += f.path; before += f.bytes; continue }
            fun told(up: Long) = part.let { p -> if (p == null) stepText(UPLOADING, i + 1, todo.size, before + up, total) else stepText(UPLOADING, p.files + i + 1, p.ofFiles, p.bytes + before + up, p.ofBytes) }
            var shown = told(0)
            progress(shown)
            val item = byPath.getValue(f.path)
            try {
                val up = insist {
                    cloud.put(f, item.modified, item.open) { up ->
                        check()
                        if (f.bytes >= 4L shl 20) told(up).let { if (it != shown) { shown = it; progress(it) } }
                    }
                }
                row = 0; tried = true
                if (up) { went += f.path; count++; bytes += f.bytes }
                // Where it went, for an edit that is made of it meanwhile; it counts only while the cloud's listing confirms it.
                if (cloud.crypt != null) seals?.note(mapOf(f.md5!! to Seals.At(f.bytes, f.place, f.seal!!.md5)))
                again?.add(f.path)
                sent(if (up) f.bytes else 0)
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
        if (tried) {
            val mine = todo.filter { it.path !in failed && it.path !in dropped }
            for (look in 1..3) {
                progress("Checking what arrived")
                have = held(lines.map { it.place })
                if (mine.all { same(it, have[it.place]) }) break
                if (look < 3) rest(pause(look))
            }
            for (f in mine) if (!same(f, have[f.place])) { failed[f.path] = if (have[f.place] == null) "Not there after sending" else "Arrived different"; if (went.remove(f.path)) { count--; bytes -= f.bytes } }
        }
        val ok = lines.filter { it.path !in failed && it.path !in dropped }
        noteSeals(ok, have)
        val sure = ok.filter { confirmed(it, have[it.place]) }.mapTo(HashSet()) { it.path }
        return FilesSent(ok, count, bytes, lines.size - todo.size + todo.count { it.path !in went && it.path !in failed && it.path !in dropped }, sure.size, failed.map { FileFailed(it.key, it.value) }, sure)
    }

    /** Puts a backup's list in place and makes sure that it is the one that was sent. */
    fun sendList(name: String, list: ByteArray) = sendList(BackupItem(name, list.size.toLong(), System.currentTimeMillis()) { list.inputStream() })

    fun sendList(list: BackupItem) {
        val name = list.path
        val line = cloud.lineOf(list)
        must { cloud.putList(line, list) { check() } }
        for (look in 1..3) {
            if (same(line, must { cloud.list() }.firstOrNull { it.name == name })) return
            if (look < 3) rest(pause(look))
        }
        // Encrypted, it had a place of its own: a damaged one isn't left among the others.
        if (cloud.crypt != null) runCatching { cloud.delete(name) }
        throw IOException("The backup's list didn't arrive as it was sent")
    }

    /**
     * Of edited files ([edits], by path) those that can be made again from what the cloud holds: the very file each was
     * made from is there, confirmed by the cloud's own checksum. Answers that file's size, checksum and place for each.
     */
    fun covered(edits: Map<String, EditRecipe>): List<BackupFileLine> {
        if (edits.isEmpty()) return emptyList()
        val have = held(edits.values.mapNotNull { if (cloud.crypt == null) it.file else seals?.get(it.md5)?.place })
        return edits.mapNotNull { (path, r) -> source(r, have)?.let { BackupFileLine(path, r.bytes, r.md5, it) } }
    }

    /** Where the cloud has the file [r] starts from; null when it hasn't. Encrypted and never noted, it is the first of that name and size: to be checked once it is here. */
    fun find(r: EditRecipe): String? {
        seals?.get(r.md5)?.takeIf { cloud.crypt != null }?.let { at -> source(r, held(listOf(at.place)))?.let { return it } }
        val have = held(listOf(r.file))
        return if (cloud.crypt == null) source(r, have) else versions(r.file, have).firstOrNull { it.second.bytes == r.bytes }?.first
    }

    /** Every version the cloud has of the saved file [path], the earliest first. Encrypted only. */
    fun versions(path: String): List<Pair<String, CloudFile>> = versions(path, held(listOf(path)))
    private fun versions(path: String, have: Map<String, CloudFile>) =
        have.toList().filter { (p, _) -> CloudLayout.clipAt("${CloudLayout.CLIPS}/$p")?.first == path }.sortedBy { it.second.modified }

    private fun source(r: EditRecipe, have: Map<String, CloudFile>) = if (cloud.crypt != null)
        seals?.get(r.md5)?.takeIf { at -> at.bytes == r.bytes && have[at.place].let { it != null && it.bytes == at.bytes && it.md5 == at.md5 } }?.place
        else listOf(r.file, BackupFileLine.beside(r.file, r.md5)).firstOrNull { p -> have[p]?.let { it.bytes == r.bytes && it.md5 == r.md5 } == true }

    /** Now that the list [made] is in place and was checked: removes this phone's older ones that needn't be kept ([CloudLayout.mayGo]). */
    fun prune(made: CloudLayout.Snapshot) {
        val go = CloudLayout.mayGo(must { cloud.list() }.mapNotNull { CloudLayout.snapshotAt(it.name) }, made)
        // Not worth failing a backup for: the next one tries again.
        for (s in go) { check(); try { cloud.delete(s.place) } catch (e: IOException) { AppLog.w("An old list couldn't be removed: ${e.message}"); return } }
        if (go.isNotEmpty()) AppLog.i("${ElgigantenCloud.NAME}: ${go.size} old list(s) removed")
    }

    /** Of a backup's [lines]: those the cloud no longer has, and those it has a newer copy of (backups share one copy of each file). */
    fun compare(lines: List<BackupFileLine>): Pair<List<BackupFileLine>, List<BackupFileLine>> {
        if (lines.isEmpty()) return emptyList<BackupFileLine>() to emptyList()
        val have = held(lines.map { it.place })
        val (there, missing) = lines.partition { it.place in have }
        return missing to there.filter { !same(if (it.bytes < 0) it.copy(bytes = have.getValue(it.place).bytes) else it, have[it.place]) }
    }

    /** The checksums the cloud names for its files; none of encrypted ones, which are not the files' own. */
    fun sums(paths: Collection<String>): Map<String, String> = if (cloud.crypt != null) emptyMap() else held(paths).mapNotNull { (k, v) -> v.md5?.let { k to it } }.toMap()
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
