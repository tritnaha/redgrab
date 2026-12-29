package app.redgrab

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// "Sync": the files on the phone and those in the cloud compared by checksum, and what differs. Part of Library, kept in a file of its own.

/**
 * What a comparison found, as clips: [missing] have a file that the cloud has in no version, [changed] one that it has in another version only,
 * [unread] one that couldn't be read. [lost] were noted as being in the cloud only and aren't there any more. Every other saved clip is there as
 * it is here, [made] as its original and settings. [at]: when it ended, [from]: when it began. Kept until you have answered ([Library.compared]).
 */
data class CloudCompared(val at: Long, val missing: Set<String> = emptySet(), val changed: Set<String> = emptySet(), val unread: Set<String> = emptySet(), val lost: Set<String> = emptySet(),
                         val made: Set<String> = emptySet(), val from: Long = at) {
    fun toJson(): String = JSONObject().put("at", at).put("from", from).put("made", JSONArray(made)).put("missing", JSONArray(missing)).put("changed", JSONArray(changed)).put("unread", JSONArray(unread)).put("lost", JSONArray(lost)).toString()

    companion object {
        /** So long nothing goes up by itself while the question is open: whether it should is what is asked. */
        const val WAITS = 10 * 60_000L

        fun fromJson(s: String): CloudCompared? = runCatching {
            val j = JSONObject(s)
            fun ids(key: String) = j.getJSONArray(key).strings().toSet()
            CloudCompared(j.getLong("at"), ids("missing"), ids("changed"), ids("unread"), ids("lost"), ids("made"), j.getLong("from"))
        }.getOrNull()
    }
}

/** What is ticked in the question after a comparison. Left out, what is [missing] or [changed] stays on the phone only from then on; [phone]: what is to stay there only goes up after all. */
data class SyncPick(val missing: Boolean = true, val changed: Boolean = true, val phone: Boolean = false, val remove: Boolean = false, /** New clips are kept in the cloud only from now on. */ val new: Boolean = false,
                    val download: Boolean = false, val again: Boolean = false)

/** Both sides by what can be done with them, a clip with its edited copies as one. [away]: in the cloud only, and still there. Of [missing], [changed] and [phone], the size and the IDs are those of the files that would go up. */
data class SyncSides(val both: Whereabouts.Files, val missing: Whereabouts.Files, val changed: Whereabouts.Files, val phone: Whereabouts.Files, val away: Whereabouts.Files, val unread: Int, val lost: Int,
                     /** Files that nothing is known of: they couldn't be read, or came since. */ val rest: Set<String>) {
    val same get() = missing.clips + changed.clips + unread + lost == 0
}

/** What [c] found, as it is by now: what has gone up since, or was deleted, isn't among it. */
fun LibraryState.sides(c: CloudCompared): SyncSides {
    val here = clips.filter { it.id in saved }
    val (stay, free) = here.partition(::phoneOnly)
    fun late(ids: Set<String>) = free.filter { it.id in ids && inCloud(it) != true }
    fun files(of: List<Clip>, all: List<Clip>) = Whereabouts.Files(tiles(of, all), of.sumOf { sizes[it.id] ?: 0L }, of.mapTo(HashSet()) { it.id })
    val missing = late(c.missing); val changed = late(c.changed); val unread = late(c.unread)
    // What came while it compared or since, and what is another file by now: not looked at.
    val known = (missing + changed + unread).mapTo(HashSet()) { it.id } + c.made
    val since = free.filter { (savedAt[it.id] ?: if (it.isCopy) it.created else 0L) > c.from || (inCloud(it) == false && it.id !in known) }
    val roots = (missing + changed + unread + since + stay).mapTo(HashSet()) { it.copyOf ?: it.id }
    val both = free.filter { (it.copyOf ?: it.id) !in roots }
    val away = clips.filter { it.id in cloudOnly }; val (lost, there) = away.partition { it.id in c.lost }
    return SyncSides(files(both, both), files(missing, here), files(changed, here), files(stay, here),
        Whereabouts.Files(tiles(there, away), there.sumOf { one -> cloudOnly.getValue(one.id).sumOf { it.bytes } }, there.mapTo(HashSet()) { it.id }), tiles(unread, here), tiles(lost, away), (unread + since).mapTo(HashSet()) { it.id })
}

/** The clips that leave the phone with [pick]: what is there on both sides, and what goes up first. */
fun LibraryState.leaving(sides: SyncSides, pick: SyncPick): List<Clip> {
    val up = (if (pick.missing) sides.missing.ids else emptySet()) + (if (pick.changed) sides.changed.ids else emptySet()) + if (pick.phone) sides.phone.ids else emptySet()
    // A clip leaves with its edited copies or not at all: not one with a file that stays.
    val here = clips.filter { it.id in saved }
    val files = sides.missing.ids + sides.changed.ids + sides.phone.ids - up + sides.rest
    val stay = here.filter { it.id in files }.mapTo(HashSet()) { it.copyOf ?: it.id }
    return here.filter { (it.copyOf ?: it.id) !in stay }
}

private fun Library.comparedFile() = File(ctx.filesDir, "cloud-compared.json")

/** What the last comparison found, while it waits for your answer. */
internal fun Library.compared(): CloudCompared? = if (prefs.comparedAt == 0L) null else runCatching { CloudCompared.fromJson(comparedFile().readText()) }.getOrNull()

internal fun Library.keepCompared(c: CloudCompared?) {
    if (c == null) { if (prefs.comparedAt != 0L) { prefs.comparedAt = 0; comparedFile().delete() }; return }
    comparedFile().writeText(c.toJson())
    prefs.comparedAt = c.at
}

/**
 * Compares every saved file with what the cloud has, by checksum, and notes what is there. Nothing is sent, fetched or deleted. A file that hasn't
 * changed since it was last read isn't read again. What is there unencrypted still counts as well, until it has been replaced.
 */
internal fun Library.compareWithCloud(cloud: ElgigantenCloud, check: () -> Unit, progress: (String) -> Unit): CloudCompared {
    val from = System.currentTimeMillis()
    // (It would look as if nothing was saved, and what is noted of the files would be lost.)
    folder() ?: throw IllegalStateException("The save folder can't be reached")
    settleCloud()
    progress("Reading the library")
    val items = forCloud(backupFiles())
    val (lines, unread) = readSums(items, md5Notes(), check, null, cloud.crypt, progress = progress)
    progress("Comparing with ${ElgigantenCloud.NAME}")
    /** What [c] has of them, and the edited files whose original it has: they can be made again. */
    fun look(c: ElgigantenCloud): Pair<Matched, Set<String>> {
        val sender = CloudSender(c, check, seals(c))
        val found = sender.match(lines)
        val made = sender.covered(editNotes(items)).mapTo(HashSet()) { it.path } - found.there
        // Whether a list there has their settings already is known only here.
        val listed = cloudHas(c.crypt, c.place()).let { has -> items.filter { it.path in made && has.asNote(it) }.map { it.path } }
        noteInCloud(c, items, found.there, all = true, edits = made)
        if (listed.isNotEmpty()) noteInCloud(c, items, emptyList(), all = false, edits = listed, listed = true)
        return found to made
    }
    val (found, sealed) = look(cloud)
    val (plain, old) = if (cloud.crypt == null || prefs.cloudPlain == 0) null to emptySet() else look(cloud.with(null))
    val made = sealed + old
    val lost = if (cloud.crypt == null || _state.value.cloudFiles.isEmpty()) emptyList() else missingInCloud(cloud, check = check).also { prefs.cloudOnlyChecked = System.currentTimeMillis() }
    val s = _state.value
    val owners = ExportPlan.fileOwners(s)
    fun clips(paths: Collection<String>) = paths.mapNotNullTo(LinkedHashSet()) { owners[it]?.id }
    val there = found.there + made + plain?.there.orEmpty()
    val (changed, missing) = lines.map { it.path }.filter { it !in there }.partition { it in found.other || it in plain?.other.orEmpty() }
    AppLog.i("Compared with ${ElgigantenCloud.NAME}: %,d file(s), %,d there, %,d missing, %,d in another version, %,d unread, %,d of those only there gone".format(
        items.size, there.size, missing.size, changed.size, unread.size, lost.size))
    // (A clip in two qualities can be both: then it is one to upload.)
    return clips(missing).let { m -> CloudCompared(System.currentTimeMillis(), m, clips(changed) - m, clips(unread.map { it.path }) - m, lost.mapNotNullTo(LinkedHashSet()) { s.cloudFiles[it.path]?.clip }, clips(made), from) }
}

/** Of the clips that may leave the phone, how many the cloud is known to have, each with all its files as they are (an edited one goes up as itself before it leaves): as the last backup noted it. */
internal fun Library.notedInCloud(): Int {
    val s = _state.value
    val has = cloudHas(); val old = cloudHasPlain()
    val owners = ExportPlan.fileOwners(s)
    val free = s.clips.filter { it.id in s.saved && !s.phoneOnly(it) }
    val late = forCloud(backupFiles()).filterNot { has.has(it) || old?.has(it) == true }.mapNotNullTo(HashSet()) { i -> owners[i.path]?.let { it.copyOf ?: it.id } }
    return foldCopies(free.filter { (it.copyOf ?: it.id) !in late }).size
}

/** Whether no backup was ever finished in the cloud folder: it holds no list. */
internal fun Library.noBackupThere(cloud: ElgigantenCloud): Boolean = cloud.list().isEmpty() && (cloud.crypt == null || cloud.with(null).list().isEmpty())

/** The files that "Upload everything again" has sent so far, by path: cut short, it goes on after them. */
class SentAgain(private val file: File) {
    private val done = HashSet(runCatching { file.readLines() }.getOrDefault(emptyList()))
    operator fun contains(path: String) = path in done
    fun add(path: String) { if (done.add(path)) runCatching { file.appendText("$path\n") } }
    fun drop() { file.delete() }
}

internal fun Library.sentAgain() = SentAgain(File(ctx.filesDir, "cloud-again.txt"))

/** For "Upload everything again": every file is read anew, whatever was noted of it. */
internal fun Library.forgetSums() { sentAgain().drop(); File(ctx.filesDir, "backup-md5.tsv").delete() }
