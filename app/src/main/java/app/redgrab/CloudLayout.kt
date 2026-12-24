package app.redgrab

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Where things go in the cloud, so that nothing is ever written over: a clip's file carries a piece of its checksum in
 * its name (a changed file is another file, beside the old one), and every snapshot of the library's list is a file of
 * its own, in its phone's folder, named by its time. These are the names before they are encrypted.
 */
object CloudLayout {
    const val CLIPS = "clips"
    const val SNAPSHOTS = "snapshots"
    const val DELETED = "deleted"
    private const val MARK = "~"
    private const val PIECE = 12
    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss", java.util.Locale.ROOT).withZone(ZoneOffset.UTC)

    /** Encrypted, a name of so many bytes is as long as the service takes (255 characters). */
    private const val LONGEST = 143

    /** [s] cut to [bytes] bytes, never within a character. */
    private fun cut(s: String, bytes: Int): String {
        var n = 0; var i = 0
        while (i < s.length) { val c = s.codePointAt(i); n += String(Character.toChars(c)).toByteArray().size; if (n > bytes) break; i += Character.charCount(c) }
        return s.substring(0, i)
    }

    private fun folder(name: String): String = if (name.toByteArray().size <= LONGEST) name else cut(name, LONGEST - PIECE - 1).trimEnd() + MARK +
        java.security.MessageDigest.getInstance("SHA-256").digest(name.toByteArray()).joinToString("") { "%02x".format(it) }.take(PIECE)

    /** A saved file's folders ("imported/Holiday") as they are called in the cloud. */
    fun folders(dir: String): String = if (dir.isEmpty()) "" else dir.split('/').joinToString("/") { folder(it) }

    /** "abc.mp4" with its SHA-256 → "clips/abc~1f0c….mp4"; "imported/x.jpg" keeps its folder. A name too long to be stored encrypted is cut: the list has it whole. */
    fun clip(path: String, sha256: String): String {
        require(Backup.target(Backup.FILES + path) != null) { "not a saved file" }
        require(sha256.length == 64 && sha256.all { it in "0123456789abcdef" })
        val dot = path.lastIndexOf('.'); val slash = path.lastIndexOf('/')
        val end = MARK + sha256.take(PIECE) + path.substring(dot)
        val folders = if (slash < 0) "" else folders(path.substring(0, slash)) + "/"
        return "$CLIPS/$folders${cut(path.substring(slash + 1, dot), LONGEST - end.length)}$end"
    }

    /** The saved file a clip's place in the cloud stands for, and the piece of its checksum; null when it isn't one. */
    fun clipAt(place: String): Pair<String, String>? {
        val p = place.removePrefix("$CLIPS/").takeIf { it != place } ?: return null
        val dot = p.lastIndexOf('.'); val mark = p.lastIndexOf(MARK)
        if (mark <= 0 || dot != mark + 1 + PIECE) return null
        val piece = p.substring(mark + 1, dot)
        val path = p.substring(0, mark) + p.substring(dot)
        return (path to piece).takeIf { piece.all { it in "0123456789abcdef" } && Backup.target(Backup.FILES + path) != null }
    }

    /** One stored list of the library. */
    data class Snapshot(val phone: String, val at: Long) {
        val place get() = "$SNAPSHOTS/$phone/${STAMP.format(Instant.ofEpochMilli(at))}.zip"
    }

    /** A phone's own name in the cloud: made once at random, telling nothing about the phone. */
    fun newPhone(): String = ByteArray(5).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    fun snapshotAt(place: String): Snapshot? {
        val parts = place.split('/')
        if (parts.size != 3 || parts[0] != SNAPSHOTS || !Regex("[0-9a-f]{10}").matches(parts[1]) || !parts[2].endsWith(".zip")) return null
        val at = runCatching { LocalDateTime.parse(parts[2].removeSuffix(".zip"), STAMP).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull() ?: return null
        return Snapshot(parts[1], at)
    }

    const val KEEP_LAST = 10
    const val KEEP_DAYS = 30
    const val KEEP_MONTHS = 12

    /**
     * Which of one phone's snapshots may go: all but the last [KEEP_LAST], the last of each of the [KEEP_DAYS] latest days
     * that have one, and the last of each of the [KEEP_MONTHS] latest months. Counted in days that have snapshots and not
     * from today, so a phone that lies in a drawer for a year, or has its clock wrong, loses nothing. [checked]: the newest
     * one read back and found whole; nothing goes before there is one, and nothing as new as it.
     */
    fun mayGo(all: Collection<Snapshot>, checked: Snapshot?): List<Snapshot> {
        if (checked == null || checked !in all) return emptyList()
        return all.groupBy { it.phone }[checked.phone].orEmpty().sortedByDescending { it.at }.let { mine ->
            fun day(s: Snapshot) = Instant.ofEpochMilli(s.at).atZone(ZoneOffset.UTC).toLocalDate()
            val keep = HashSet(mine.take(KEEP_LAST))
            keep += mine.distinctBy { day(it) }.take(KEEP_DAYS)
            keep += mine.distinctBy { day(it).let { d -> d.year to d.month } }.take(KEEP_MONTHS)
            mine.filter { it !in keep && it.at < checked.at }
        }
    }

    /**
     * Whether a library looks emptied rather than changed: it had [before] clips in the last snapshot and has [now]. Then
     * nothing goes up by itself until you have said whether to restore or to carry on.
     */
    fun looksEmptied(before: Int, now: Int): Boolean = before >= 10 && now * 2 < before

    const val UNDO_DAYS = 30
    /** Where a clip deleted everywhere waits, and since when. */
    fun deleted(place: String, at: Long): String { require(clipAt(place) != null); return "$DELETED/${STAMP.format(Instant.ofEpochMilli(at))}/${place.removePrefix("$CLIPS/")}" }

    /** The clip's place before it was deleted, and when that was; null when it isn't one. */
    fun deletedAt(place: String): Pair<String, Long>? {
        val parts = place.split('/', limit = 3)
        if (parts.size != 3 || parts[0] != DELETED) return null
        val at = runCatching { LocalDateTime.parse(parts[1], STAMP).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull() ?: return null
        return ("$CLIPS/${parts[2]}").takeIf { clipAt(it) != null }?.let { it to at }
    }

    /** Whether its time to be undone has run out. A time that lies ahead (a wrong clock) counts as just deleted. */
    fun gone(at: Long, now: Long): Boolean = now - at > UNDO_DAYS * 86_400_000L
}
