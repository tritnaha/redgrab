package app.redgrab

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Replaces what an earlier version put in the cloud unencrypted: every file gets an encrypted copy, then every list is
 * stored again naming those, and only then what is unencrypted goes, one by one, each only while the cloud's own checksum
 * confirms its encrypted copy. Until a list is replaced, the old one and all it names are there; cut short anywhere, it
 * goes on from where it was. What can't be read, checked or understood stays. [work]: an empty folder for files on their way.
 */
class CloudEncrypt(private val plain: ElgigantenCloud, private val sealed: ElgigantenCloud, private val seals: Seals, private val work: File,
                   private val check: () -> Unit = {}, private val sent: (Long) -> Unit = {}, pause: (Int) -> Long = { 2000L * it }, private val progress: (String) -> Unit = {}) {
    private val from = CloudSender(plain, check, pause = pause)
    private val to = CloudSender(sealed, check, seals, pause)

    /** The unencrypted files this app put there, by path. */
    fun files(): List<Pair<String, CloudFile>> = from.must { plain.tree() }.filter { Backup.target(Backup.FILES + it.first) != null }

    /** Of [there], what makes sure that its encrypted copy is in the cloud now. */
    private fun copied(there: List<Pair<String, CloudFile>>): (CloudFile) -> Seals.At? {
        val have = to.held(seals.places() + there.map { it.first })
        return { f -> f.md5?.let { seals[it] }?.takeIf { at -> at.bytes == f.bytes && have[at.place].let { it != null && it.bytes == at.bytes && it.md5 == at.md5 } } }
    }

    /** Makes the encrypted copies. A file the phone has too ([items], read as [lines]) goes up from here, any other is fetched first. */
    fun copy(there: List<Pair<String, CloudFile>>, items: List<BackupItem>, lines: List<BackupFileLine>) {
        val wanted = there.mapNotNullTo(HashSet()) { it.second.md5 }
        to.send(items, lines.filter { it.md5 in wanted }, {}, sent, progress)
        val done = copied(there)
        val rest = there.filter { (_, f) -> f.md5 != null && done(f) == null }.distinctBy { it.second.md5 }
        val total = rest.sumOf { it.second.bytes }
        val chunk = ArrayList<BackupItem>(); var before = 0L; var row = 0
        fun flush() {
            if (chunk.isEmpty()) return
            val sums = Md5Notes(File(work, "sums.tsv"))
            to.send(chunk, readSums(chunk, sums, check, crypt = sealed.crypt) {}.first, {}, sent) {}
            chunk.clear(); work.listFiles()?.forEach { it.delete() }
        }
        for ((i, x) in rest.withIndex()) {
            check()
            progress(stepText("Encrypting what is in your cloud only", i + 1, rest.size, before, total))
            val (place, f) = x
            val path = BackupFileLine.plain(place)
            if (chunk.size >= 20 || chunk.sumOf { it.size } + f.bytes > CHUNK || chunk.any { it.path == path }) flush()
            before += f.bytes
            val file = File(work, "$i")
            try {
                fetch("${ElgigantenCloud.FILES}/$place", f, file)
                chunk += BackupItem(path, file.length(), time(f.modified)) { file.inputStream() }
                row = 0
            } catch (e: IOException) {
                check()
                file.delete()
                AppLog.w("A file in ${ElgigantenCloud.NAME} couldn't be encrypted: ${e.message}")
                if (e !is CloudRefused && e.message != FULL && ++row >= 4) throw CloudCut(e)
            }
        }
        flush()
    }

    private fun fetch(path: String, f: CloudFile, file: File) {
        if (work.usableSpace < f.bytes + SPARE) throw IOException(FULL)
        from.insist {
            file.outputStream().use { out -> plain.download(path, out) { check() } }
            if (f.md5 != null && ElgigantenCloud.md5(file.inputStream()) != f.md5) throw IOException("It arrived different")
        }
    }

    /** Stores the unencrypted lists again as snapshots of [phone] and removes each once that is confirmed. How many are left: those naming a file without an encrypted copy, and those that can't be read. */
    fun lists(phone: String, there: List<Pair<String, CloudFile>>): Int {
        val old = from.must { plain.list() }
        val done = copied(there)
        val byPlace = there.toMap()
        var left = 0
        for ((i, f) in old.withIndex()) {
            check()
            progress(stepText("Encrypting older backups", i + 1, old.size))
            val file = File(work, "list.zip"); val new = File(work, "new.zip")
            try {
                fetch(f.name, f, file)
                val made = ZipInputStream(file.inputStream().buffered()).use(::readList).made / 1000 * 1000
                if (!rewrite(file, new) { line ->
                        val now = byPlace[line.place]
                        // Its own version, or where that was replaced since, the one that took its place: a restore would have brought that.
                        val same = line.md5?.let { m -> there.firstOrNull { it.second.md5 == m }?.second ?: CloudFile("", line.bytes, "", m) }
                        val hit = same?.let(done)
                        if (hit != null) line.copy(place = hit.place, bytes = hit.bytes)
                        else if (now == null) line.copy(place = line.path)
                        else done(now)?.let { line.copy(place = it.place, bytes = it.bytes, md5 = now.md5) }
                    }) { left++; continue }
                var at = made
                val item = { BackupItem(CloudLayout.Snapshot(phone, at).place, new.length(), at) { new.inputStream() } }
                val sum = sealed.lineOf(item()).seal!!.md5
                val taken = to.must { sealed.list() }.associateBy { it.name }
                while (taken[CloudLayout.Snapshot(phone, at).place].let { it != null && it.md5 != sum }) at += 1000
                to.sendList(item())
                from.must { plain.delete(f.name) }
            } catch (e: CloudCut) { throw e } catch (e: Exception) {
                check()
                if (e is kotlinx.coroutines.CancellationException || e is CloudAuthException) throw e
                AppLog.w("An older backup couldn't be encrypted: ${e.message}")
                left++
            } finally { file.delete(); new.delete() }
        }
        return left
    }

    /** Writes [from] to [to] with the files it names where [place] says they are; false when [place] doesn't know of one. The same list gives the same bytes. */
    private fun rewrite(from: File, to: File, place: (BackupFileLine) -> BackupFileLine?): Boolean {
        ZipInputStream(from.inputStream().buffered(1 shl 16)).use { zip ->
            ZipOutputStream(to.outputStream().buffered(1 shl 16)).use { out ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    check()
                    out.putNextEntry(ZipEntry(e.name).apply { time = e.time })
                    if (e.name == Backup.CLOUD_FILES || e.name == Backup.CLOUD_EDITS)
                        out.write(Backup.fileLines(Backup.fileLines(String(zip.readNBytes(64 shl 20))).map { place(it) ?: return false }).toByteArray())
                    else zip.copyTo(out, 1 shl 16)
                    out.closeEntry()
                }
            }
        }
        return true
    }

    /** Moves the unencrypted files whose encrypted copies are confirmed to the account's trash. How many are left. */
    fun remove(there: List<Pair<String, CloudFile>>): Int {
        val go = copied(there).let { done -> there.filter { done(it.second) != null } }
        for ((i, x) in go.withIndex()) {
            check()
            if (i % 5 == 0) progress(stepText("Removing what isn't encrypted", i + 1, go.size))
            from.must { plain.delete("${ElgigantenCloud.FILES}/${x.first}") }
        }
        if (go.size == there.size) from.must { plain.deleteFiles() }
        return there.size - go.size
    }

    companion object {
        /** So much is fetched to the phone before it goes up again. */
        private const val CHUNK = 300L shl 20
        /** Left free on the phone. */
        private const val SPARE = 200L shl 20
        private const val FULL = "Not enough space on the phone"

        /** The service's time ("2026-12-24-T10:00:00Z") in epoch millis; now, when it can't be read. */
        fun time(s: String): Long = runCatching { java.time.OffsetDateTime.parse(s.replace("-T", "T")).toInstant().toEpochMilli() }.getOrDefault(System.currentTimeMillis())
    }
}

/** What [encryptCloud] did: the backup it made, and how many files and lists are still there unencrypted. */
internal class CloudEncrypted(val made: CloudBackupMade, val left: Int)

/** Encrypts what [plain] holds, and what the phone has besides, into [sealed]: the same folder with a password. */
internal fun Library.encryptCloud(plain: ElgigantenCloud, sealed: ElgigantenCloud, check: () -> Unit, sent: (Long) -> Unit, progress: (String) -> Unit): CloudEncrypted {
    val work = File(ctx.cacheDir, "encrypt").apply { deleteRecursively(); mkdirs() }
    try {
        progress("Looking in ${ElgigantenCloud.NAME}")
        val e = CloudEncrypt(plain, sealed, seals(sealed)!!, work, check, sent, progress = progress)
        val there = e.files()
        if (there.isNotEmpty()) {
            val items = backupFiles()
            e.copy(there, items, readSums(items, md5Notes(), check, crypt = sealed.crypt, progress = progress).first)
        }
        val made = backupToCloud(sealed, "", withFiles = there.isNotEmpty(), check = check, sent = sent, progress = progress)
        val lists = e.lists(prefs.cloudPhone, there)
        // A list that is still there as it was needs its files.
        val left = if (lists > 0) lists + there.size else e.remove(there)
        AppLog.i("${ElgigantenCloud.NAME}: encrypted; %,d file(s) and list(s) are left as they were".format(left))
        return CloudEncrypted(made, left)
    } finally { work.deleteRecursively() }
}
