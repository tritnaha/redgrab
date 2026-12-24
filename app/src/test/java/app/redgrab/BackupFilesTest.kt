package app.redgrab

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Whether a backup's files are sent, checked and told apart when something goes wrong; against a stand-in cloud, no site is reached. */
class BackupFilesTest {
    @get:Rule val dir = TemporaryFolder()

    private class Mem : CloudStore {
        override var cloudAccess: String? = "A"
        override var cloudAccessExp: Long = System.currentTimeMillis() / 1000 + 3600
        override var cloudRefresh: String? = "R"
        override var cloudTokenUrl: String? = null
        override var cloudUser: String? = "u1"
    }

    /** Keeps what it is sent, by path under Archive, and can go wrong in the ways that matter. */
    private class Stand(val folder: String = "RedGrab", val md5s: Boolean = true) {
        val held = LinkedHashMap<String, ByteArray>()
        val folders = LinkedHashSet<String>()
        val uploads = ArrayList<String>()
        val deleted = ArrayList<String>()
        var spoil: (String) -> Boolean = { false }
        var refuse: (String) -> Boolean = { false }
        var offline: (String) -> Boolean = { false }
        private var pending = ""

        private fun listing(dir: String): String {
            val files = held.filterKeys { it.substringBeforeLast('/', "") == dir }.map { (k, v) ->
                "<file name=\"${k.substringAfterLast('/').replace("&", "&amp;")}\"><currentRevision><state>COMPLETED</state><size>${v.size}</size>" +
                    (if (md5s) "<md5>${ElgigantenCloud.md5(v.inputStream())}</md5>" else "") + "</currentRevision></file>" }
            val sub = (folders + held.keys).flatMap { p -> generateSequence(if (p in folders) p else p.substringBeforeLast('/', "")) { it.substringBeforeLast('/', "") }.takeWhile { it.isNotEmpty() } }.filter { it.isNotEmpty() && it.substringBeforeLast('/', "") == dir }.distinct()
            return "<folder><folders>" + sub.joinToString("") { "<folder name=\"${it.substringAfterLast('/').replace("&", "&amp;")}\"/>" } +
                "<folder name=\"gone\" deleted=\"x\"/></folders><files>" + files.joinToString("") + "</files></folder>"
        }

        val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val sent = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readByteArray() } ?: ByteArray(0)
            val path = req.url.pathSegments.drop(4).joinToString("/")
            val (code, text) = when {
                req.url.encodedPath == "/files/v1/allocate" -> {
                    pending = JSONObject(String(sent)).getString("path").removePrefix("/jfs/Jotta/Archive/")
                    if (offline(pending)) throw java.net.SocketException("cut")
                    if (refuse(pending)) 400 to "{}" else 200 to """{"state":"INCOMPLETE","upload_url":"https://up.example.net/u","resume_pos":0}"""
                }
                req.url.host == "up.example.net" -> { uploads += pending; held[pending] = if (spoil(pending)) ByteArray(sent.size) else sent; 201 to "{}" }
                req.url.queryParameter("mkDir") == "true" -> { folders += path; 200 to "<folder/>" }
                req.url.queryParameter("dl") == "true" -> { check(req.method == "POST"); deleted += path; (if (held.remove(path) != null) 200 else 404) to "<file/>" }
                req.url.queryParameter("dlDir") == "true" -> { deleted += path; folders.removeIf { it == path || it.startsWith("$path/") }; held.keys.removeIf { it.startsWith("$path/") }; 200 to "<folder/>" }
                req.url.queryParameter("mode") == "bin" -> {
                    if (offline(path)) throw java.net.SocketException("cut")
                    return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(if (path in held) 200 else 404).message("x").body((held[path] ?: ByteArray(0)).toResponseBody(null)).build()
                }
                else -> 200 to listing(path)
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x").body(text.toResponseBody(null)).build()
        }.build()
        val cloud = ElgigantenCloud(Mem(), http, folder)
    }

    private fun item(path: String, text: String, modified: Long = 1000) = BackupItem(path, text.length.toLong(), modified) { text.byteInputStream() }
    private val none: () -> Unit = {}
    private fun notes() = Md5Notes(File(dir.root, "md5.tsv"))
    private fun Stand.back(items: List<BackupItem>, check: () -> Unit = none, need: (Long) -> Unit = {}) =
        CloudSender(cloud, check) { 1 }.send(items, readSums(items, notes(), check) {}.first, need, {}, {})

    @Test fun filesOfTheSameNameInTwoImportedFoldersStayApart() {
        val s = Stand()
        val items = listOf(item("a.mp4", "top"), item("imported/a.mp4", "loose"), item("imported/Holiday/a.mp4", "first"), item("imported/Holiday/Beach & Sun/a.mp4", "second"))
        val r = s.back(items)
        assertEquals(listOf(4, 4, 0), listOf(r.sent, r.checked, r.failed.size))
        assertEquals("second", String(s.held.getValue("RedGrab/files/imported/Holiday/Beach & Sun/a.mp4")))
        val again = s.back(items)
        assertEquals(listOf(0, 4), listOf(again.sent, again.there))
    }

    @Test fun aBackupNeverTakesTheNameOfAnother() {
        val now = System.currentTimeMillis()
        val names = listOf(0L, 1_000, 60_000, 3_600_000).flatMap { listOf(backupName(true, now + it), backupName(false, now + it)) }
        assertEquals(names.size, names.toSet().size)
        for (n in names) assertTrue(n, ElgigantenCloud.isBackupName(n))
        // Newest first, as the list of backups is sorted.
        assertTrue(backupName(true, now + 3_600_000) > backupName(true, now))
    }

    @Test fun theProgressSaysHowFarItIsWithTheCountOnItsOwnLine() {
        assertEquals(listOf("Reading files · 44%", "%,d of %,d".format(2134, 4742)), stepText("Reading files", 2134, 4742).lines())
        assertTrue(stepText("Reading files", 1, 3).startsWith("Reading files · 0%"))
        // Never 100% while the last file is still on its way.
        assertTrue(stepText("Reading files", 4742, 4742).startsWith("Reading files · 99%"))
        assertTrue(stepText("Reading files", 1, 0).startsWith("Reading files · 0%"))
        // By bytes where they are known: one big file among small ones counts for what it is. What is there already isn't counted.
        val s = Stand()
        s.back(listOf(item("there.mp4", "t".repeat(50))))
        val said = ArrayList<String>()
        val items = listOf(item("there.mp4", "t".repeat(50)), item("a.mp4", "a".repeat(90)), item("b.mp4", "b".repeat(10)))
        CloudSender(s.cloud, none) { 1 }.send(items, readSums(items, notes(), none) {}.first, {}, {}) { said += it }
        val up = said.filter { it.startsWith("Uploading") }.map { it.lines() }
        assertEquals(listOf("Uploading files · 0%", "Uploading files · 90%"), up.map { it[0] })
        assertEquals("2 of 2", up[1][1]); assertTrue(up.all { it.size == 3 })
    }

    /** An edit is left out only where the very file it was made from is in the cloud, by the cloud's own checksum. */
    @Test fun anEditNeedsNoUploadOnceItsOriginalIsThere() {
        fun of(text: String, file: String = "a-hd.mp4") = EditRecipe("a", file, text.length.toLong(), ElgigantenCloud.md5(text.byteInputStream()), emptyList())
        val s = Stand()
        s.back(listOf(item("a-hd.mp4", "first"), item("imported/Trip/b.mp4", "trip")))
        val sender = CloudSender(s.cloud)
        val got = sender.covered(mapOf("a-hd.mp4" to of("first"), "a-edit-1.mp4" to of("first"), "b-edit-1.mp4" to of("trip", "imported/Trip/b.mp4"),
            "same size.mp4" to of("other"), "other size.mp4" to of("longer"), "not there.mp4" to of("first", "c-hd.mp4")))
        assertEquals(listOf("a-hd.mp4", "a-edit-1.mp4", "b-edit-1.mp4"), got.map { it.path })
        assertEquals(listOf("a-hd.mp4", "a-hd.mp4", "imported/Trip/b.mp4"), got.map { it.place })
        assertEquals(got, Backup.fileLines(Backup.fileLines(got)))
        // A later version of the file lies beside the first: each edit finds its own.
        s.back(listOf(item("a-hd.mp4", "other", modified = 2000)))
        assertEquals(BackupFileLine.beside("a-hd.mp4", of("other").md5), sender.find(of("other")))
        assertEquals("a-hd.mp4", sender.find(of("first")))
        // What an edit is remade from is looked for before a restore, in its own folder.
        assertEquals(0, sender.compare(got).first.size)
        s.held.remove("RedGrab/files/a-hd.mp4")
        assertEquals(listOf("a-hd.mp4", "a-edit-1.mp4"), sender.compare(got).first.map { it.path })
        // No checksum from the cloud is no confirmation: the edit goes up as a file.
        val quiet = Stand(md5s = false); quiet.back(listOf(item("a-hd.mp4", "first")))
        assertEquals(emptyList<BackupFileLine>(), CloudSender(quiet.cloud).covered(mapOf("a-edit-1.mp4" to of("first"))))
    }

    @Test fun everyFileIsSentOnceAndConfirmedByTheCloudsChecksum() {
        val s = Stand()
        val items = listOf(item("a.mp4", "aaaa"), item("b.mp4", "bbbbbb"), item("imported/c.jpg", "cc"))
        var need = -1L
        val r = s.back(items) { need = it }
        assertEquals(12L, need)
        assertEquals(listOf(3, 0, 3, 0), listOf(r.sent, r.there, r.checked, r.failed.size))
        assertEquals("cc", String(s.held.getValue("RedGrab/files/imported/c.jpg")))
        // Again: nothing goes up.
        val again = s.back(items) { need = it }
        assertEquals(0L, need); assertEquals(listOf(0, 3, 3), listOf(again.sent, again.there, again.checked))
        assertEquals(3, s.uploads.size)
        // One that is another in the cloud, at the same size: seen by its checksum and sent again, beside the one there.
        s.held["RedGrab/files/a.mp4"] = "xxxx".toByteArray()
        assertEquals(1, s.back(items).sent)
        assertEquals("xxxx", String(s.held.getValue("RedGrab/files/a.mp4")))
        assertEquals("aaaa", String(s.held.getValue("RedGrab/files/" + BackupFileLine.beside("a.mp4", ElgigantenCloud.md5("aaaa".byteInputStream())))))
    }

    @Test fun aFileChangedOnThePhoneNeverTakesThePlaceOfTheOneInTheCloud() {
        val s = Stand()
        fun back(text: String) = s.back(listOf(item("imported/Trip/My clip.v2.mp4", text, modified = text.hashCode().toLong()))).ok.single()
        val first = back("the original")
        assertEquals(first.path, first.place)
        val second = back("smaller")
        assertEquals("the original", String(s.held.getValue("RedGrab/files/${first.place}")))
        assertEquals("smaller", String(s.held.getValue("RedGrab/files/${second.place}")))
        assertEquals(first.path, second.path); assertTrue(second.place, Regex("imported/Trip/My clip\\.v2~[0-9a-f]{12}\\.mp4").matches(second.place))
        assertEquals(second.path, BackupFileLine.plain(second.place)); assertEquals("a.mp4", BackupFileLine.plain("a.mp4"))
        // Neither is sent again, the list says where each one is, and a third version has a place of its own too.
        val n = s.uploads.size
        assertEquals(second, back("smaller")); assertEquals(first, back("the original")); assertEquals(n, s.uploads.size)
        assertEquals(3, setOf(first.place, second.place, back("smaller still").place).size)
        assertEquals(listOf(second, first.copy(path = "b.mp4", place = "b.mp4")), Backup.fileLines(Backup.fileLines(listOf(second, first.copy(path = "b.mp4", place = "b.mp4")))))
        assertEquals("imported/x.mp4", Backup.fileLines("imported/x.mp4\t1\t\t../out.mp4\n").single().place)
        // The longest name a backup takes still gets one.
        val long = "x".repeat(196) + ".mp4"
        assertEquals(200, BackupFileLine.beside(long, "0123456789abcdef0123456789abcdef").length)
        // Compared with a list: each version by its own place.
        assertEquals(0 to 0, CloudSender(s.cloud, none).compare(listOf(first)).let { it.first.size to it.second.size })
        assertEquals(0 to 0, CloudSender(s.cloud, none).compare(listOf(second)).let { it.first.size to it.second.size })
    }

    @Test fun aFileThatArrivesDifferentOrIsRefusedIsNamedAndTheOthersGoOn() {
        val s = Stand().apply { spoil = { "b.mp4" in it }; refuse = { "c.mp4" in it } }
        val items = listOf("a", "b", "c", "d").map { item("$it.mp4", it.repeat(5)) }
        val r = s.back(items)
        assertEquals(mapOf("b.mp4" to "Arrived different", "c.mp4" to "Refused (HTTP 400)"), r.failed.associate { it.path to it.why })
        assertEquals(listOf("a.mp4", "d.mp4"), r.ok.map { it.path })
        assertEquals(2, r.sent); assertEquals(10L, r.bytes); assertEquals(2, r.checked)
        // Next time only those two are sent.
        s.spoil = { false }; s.refuse = { false }; s.uploads.clear()
        assertEquals(4, s.back(items).ok.size)
        assertEquals(listOf("RedGrab/files/" + BackupFileLine.beside("b.mp4", ElgigantenCloud.md5("bbbbb".byteInputStream())), "RedGrab/files/c.mp4"), s.uploads)
    }

    @Test fun withoutChecksumsFromTheCloudSizeDecidesAndThatIsSaid() {
        val r = Stand(md5s = false).back(listOf(item("a.mp4", "aaaa")))
        assertEquals(1, r.ok.size); assertEquals(0, r.checked)
    }

    @Test fun aLostConnectionMeansLaterAndWhatIsThereIsNotSentAgain() {
        val s = Stand()
        val items = ('a'..'j').map { item("$it.mp4", "$it".repeat(3)) }
        s.offline = { it.substringAfterLast('/')[0] >= 'c' }
        try { s.back(items); fail("went on without a connection") } catch (_: CloudCut) {}
        assertEquals(2, s.uploads.size)
        s.offline = { false }
        val r = s.back(items)
        assertEquals(listOf(8, 2, 0), listOf(r.sent, r.there, r.failed.size))
        assertEquals(10, s.uploads.size)
    }

    @Test fun aCloudThatTakesNothingMoreEndsIt() {
        val s = Stand().apply { refuse = { true } }
        try { s.back(('a'..'j').map { item("$it.mp4", "x$it") }); fail("kept trying") } catch (e: CloudRefused) { assertEquals(400, e.code) }
        assertTrue(s.uploads.isEmpty())
    }

    @Test fun stoppingStopsAndADeletedFileIsNotMissed() {
        val s = Stand()
        var left = 25
        class Stopped : RuntimeException()
        try { s.back((1..50).map { item("$it.mp4", "$it") }, check = { if (left-- <= 0) throw Stopped() }); fail("didn't stop") } catch (_: Stopped) {}
        val gone = BackupItem("gone.mp4", 3, 1000, { true }) { throw java.io.FileNotFoundException() }
        val lost = BackupItem("lost.mp4", 3, 1000, { false }) { throw java.io.FileNotFoundException() }
        val (lines, failed) = readSums(listOf(item("a.mp4", "a"), gone, lost), notes(), none) {}
        assertEquals(listOf("a.mp4"), lines.map { it.path })
        assertEquals(listOf(FileFailed("lost.mp4", "Couldn't be read")), failed)
    }

    @Test fun aFileIsReadAgainOnlyWhenItChanged() {
        var reads = 0
        fun one(text: String, modified: Long) = BackupItem("a.mp4", text.length.toLong(), modified) { reads++; text.byteInputStream() }
        val first = readSums(listOf(one("abc", 5)), notes(), none) {}.first.single()
        assertEquals(first, readSums(listOf(one("abc", 5)), notes(), none) {}.first.single())
        assertEquals(1, reads)
        assertFalse(first.md5 == readSums(listOf(one("abd", 6)), notes(), none) {}.first.single().md5)
        assertEquals(2, reads)
        // A date that isn't known proves nothing.
        repeat(2) { readSums(listOf(one("abd", 0)), notes(), none) {} }
        assertEquals(4, reads)
    }

    @Test fun theListIsCheckedToo() {
        val s = Stand()
        CloudSender(s.cloud, none) { 1 }.sendList("RedGrab backup 2026-12-24 links.zip", "list".toByteArray())
        assertEquals("list", String(s.held.getValue("RedGrab/RedGrab backup 2026-12-24 links.zip")))
        s.spoil = { true }
        try { CloudSender(s.cloud, none) { 1 }.sendList("RedGrab backup 2026-12-25 links.zip", "list".toByteArray()); fail("took a damaged list") } catch (e: java.io.IOException) { assertTrue("arrive" in e.message!!) }
    }

    @Test fun aBackupInTheCloudIsComparedWithWhatIsThere() {
        val s = Stand()
        val items = listOf(item("a.mp4", "aaaa"), item("b.mp4", "bb"), item("c.mp4", "cc"))
        val lines = s.back(items).ok
        assertEquals(lines, Backup.fileLines(Backup.fileLines(lines)))
        s.held.remove("RedGrab/files/a.mp4"); s.held["RedGrab/files/b.mp4"] = "smaller".toByteArray()
        val (missing, newer) = CloudSender(s.cloud, none).compare(lines)
        assertEquals(listOf("a.mp4"), missing.map { it.path }); assertEquals(listOf("b.mp4"), newer.map { it.path })
        // A list from before checksums and sizes: only what isn't there counts.
        assertEquals(1 to 0, CloudSender(s.cloud, none).compare(Backup.fileLines("a.mp4\t-1\nc.mp4\t-1\n")).let { it.first.size to it.second.size })
    }

    @Test fun anotherFolderIsChosenMadeAndUsed() {
        val s = Stand("Backups/My phone")
        s.cloud.makeFolder("Backups"); s.cloud.makeFolder("Backups/My phone")
        assertEquals(CloudFolder(listOf("Backups"), emptyList()), s.cloud.browse(""))
        assertEquals(listOf("My phone"), s.cloud.browse("Backups")!!.folders)
        s.back(listOf(item("a.mp4", "aaaa")))
        CloudSender(s.cloud, none) { 1 }.sendList("RedGrab backup 2026-12-24 with files.zip", "list".toByteArray())
        assertTrue("Backups/My phone/files/a.mp4" in s.held)
        // Next to backups, their own "files" isn't a folder to go into.
        val c = s.cloud.browse("Backups/My phone")!!
        assertEquals(emptyList<String>(), c.folders); assertEquals(1, c.backups.size)
        assertEquals("Archive / Backups / My phone", ElgigantenCloud.shown("Backups/My phone"))
        listOf("", "/", "a//b", "../x", "a/..", "a\\b", " ").forEach { assertFalse(it, ElgigantenCloud.isFolder(it)) }
        listOf("", "a/b", ".hidden", "a:b", " a", "a.", "..").forEach { assertFalse(it, ElgigantenCloud.isFolderName(it)) }
        assertTrue(ElgigantenCloud.isFolderName("Min telefon åäö 2"))
        try { ElgigantenCloud(Mem(), s.http, "../other"); fail("went out of Archive") } catch (_: IllegalArgumentException) {}
    }

    @Test fun aFileBackupIsReadBackAndWhatIsWrongIsNamed() {
        fun zip(b: String?): ByteArray {
            val out = ByteArrayOutputStream()
            val lines = listOf(item("a.mp4", "aaaa"), item("b.mp4", "bbbb"))
            ZipOutputStream(out).use { z ->
                fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
                put(Backup.JSON, Backup.toJson(Backup.Data(1, 1, true)))
                put(Backup.FILE_LIST, Backup.fileLines(readSums(lines, notes(), none) {}.first))
                put("files/a.mp4", "aaaa"); if (b != null) put("files/b.mp4", b)
            }
            return out.toByteArray()
        }
        assertEquals(emptyList<FileFailed>(), checkBackup(zip("bbbb").inputStream()) {})
        assertEquals(listOf("b.mp4"), checkBackup(zip("bb").inputStream()) {}.map { it.path })
        assertEquals(listOf("b.mp4"), checkBackup(zip(null).inputStream()) {}.map { it.path })
        // A bit that turned over in the file itself.
        val bad = zip("bbbb").also { z -> val at = String(z, Charsets.ISO_8859_1).indexOf("files/a.mp4") + 14; z[at] = (z[at].toInt() xor 1).toByte() }
        try { assertTrue(checkBackup(bad.inputStream()) {}.isNotEmpty()) } catch (_: java.io.IOException) {}
    }

    @Test fun theRecordSaysHowItWent() {
        val base = BackupRecord(5, restore = false, cloud = true, folder = "RedGrab", withFiles = true, auto = true, clips = 1200, files = 980, done = 980, sent = 12, bytes = 99, checked = 980)
        assertEquals(BackupRecord.Outcome.Complete, base.outcome)
        assertEquals("1,200 clips · 980 files", base.result().replace('.', ',').replace('\u00a0', ','))
        assertEquals("Elgiganten Cloud", base.place); assertEquals("Complete · with files", base.kind())
        val part = base.copy(done = 978, failed = listOf(FileFailed("a.mp4", "Not sent"), FileFailed("b.mp4", "Arrived different")))
        assertEquals(BackupRecord.Outcome.Partial, part.outcome)
        assertEquals("Partial · with files", part.kind()); assertEquals("978 of 980 files · 2 failed", part.result())
        assertEquals(part, BackupRecord.fromJson(part.toJson()))
        assertEquals("Not finished · with files" to "Stopped", base.copy(error = "Stopped").let { it.kind() to it.result() })
        assertEquals("links only", base.copy(cloud = false, withFiles = false).kind().substringAfter("· "))
        assertNull(BackupRecord.fromJson("nonsense")); assertNull(BackupRecord.fromJson(null))
        // A great many failures: some are named, all are counted.
        val many = base.copy(failed = (1..900).map { FileFailed("$it", "x") })
        assertEquals(500 to 900, BackupRecord.fromJson(many.toJson())!!.let { it.failed.size to it.failedCount })
    }

    @Test fun aJobSurvivesTheAppBeingClosed() {
        val job = BackupJob.Job(7, BackupJob.Kind.Restore, true, uri = "content://x", folder = "Backups/Phone", wifi = true, parts = setOf(Backup.Part.Clips, Backup.Part.Follows), temp = "/t", sent = 3, sentBytes = 9, idle = 1)
        assertEquals(job, BackupJob.Job.fromJson(job.toJson()))
        val file = BackupJob.Job(8, BackupJob.Kind.File, false, uri = "content://y")
        assertEquals(file, BackupJob.Job.fromJson(file.toJson()))
        assertNull(BackupJob.Job.fromJson("{}"))
    }

    // ---- Encrypted ----

    private val crypt = CloudCrypt.of(CloudCrypt.keys("test password"))
    private fun Stand.lock(c: CloudCrypt = crypt) = cloud.with(c)
    private fun Stand.seals() = Seals(File(dir.root, "seals.tsv"), lock().place())
    /** What is encrypted, by the names and contents rclone would show. */
    private fun Stand.opened(c: CloudCrypt = crypt) = held.filterKeys { it.startsWith("$folder/encrypted/") }.map { (k, v) -> c.openPath(k.removePrefix("$folder/encrypted/"))!! to String(c.opening(v.inputStream()).readBytes()) }.toMap()
    private fun Stand.plain() = held.keys.filter { !it.startsWith("$folder/encrypted/") }
    private fun zip(vararg parts: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> parts.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
    private fun list(made: Long) = Backup.toJson(Backup.Data(made, 1, true, emptyList()))
    private fun entries(b: ByteArray) = java.util.zip.ZipInputStream(b.inputStream()).use { z -> generateSequence { z.nextEntry }.associate { it.name to String(z.readBytes()) } }

    @Test fun whatIsEncryptedShowsNothingAndIsCheckedAllTheSame() {
        val s = Stand()
        val items = listOf(item("abc.mp4", "aaaa"), item("imported/Holiday/b.jpg", "bbbbbb"))
        fun back(i: List<BackupItem>) = CloudSender(s.lock(), none, s.seals()) { 1 }.send(i, readSums(i, notes(), none, crypt = crypt) {}.first, {}, {}, {})
        val r = back(items)
        assertEquals(listOf(2, 2, 0), listOf(r.sent, r.checked, r.failed.size))
        assertTrue(s.held.toString(), s.held.keys.all { k -> listOf("abc", "mp4", "Holiday", "imported", "files", "clips").none { it in k.removePrefix("RedGrab/encrypted/") } })
        assertEquals(setOf("aaaa", "bbbbbb"), s.opened().values.toSet())
        assertEquals(setOf("abc.mp4", "imported/Holiday/b.jpg"), s.opened().keys.map { CloudLayout.clipAt(it)!!.first }.toSet())
        // Sent once; a changed one goes beside the first.
        assertEquals(0, back(items).sent)
        assertEquals(1, back(listOf(item("abc.mp4", "changed", 2000))).sent)
        assertEquals(3, s.held.size)
        // The original of an edit is found by its own checksum, though the phone no longer has it.
        val of = { t: String -> EditRecipe("abc", "abc.mp4", t.length.toLong(), ElgigantenCloud.md5(t.byteInputStream()), emptyList()) }
        val sender = CloudSender(s.lock(), seals = s.seals())
        assertEquals(listOf("e1", "e2"), sender.covered(mapOf("e1" to of("aaaa"), "e2" to of("changed"), "e3" to of("other"))).map { it.path })
        for (t in listOf("aaaa", "changed")) assertEquals(t, ByteArrayOutputStream().also { o -> s.lock().download("files/" + sender.find(of(t))!!, o) {} }.toString())
        // On a phone that never sent it, by name and size.
        assertEquals(sender.find(of("aaaa")), CloudSender(s.lock()).find(of("aaaa")))
        // Notes about another account or password count for nothing.
        assertNull(Seals(File(dir.root, "seals.tsv"), "elsewhere")[of("aaaa").md5])
        // Damaged on the way: noticed.
        s.spoil = { true }
        assertEquals(listOf("Arrived different"), back(listOf(item("d.mp4", "dddd"))).failed.map { it.why })
    }

    @Test fun aFolderTellsWhetherThePasswordIsItsOwn() {
        val s = Stand()
        assertNull(s.cloud.opens()); assertNull(s.lock().opens())
        CloudSender(s.lock(), none) { 1 }.sendList(CloudLayout.Snapshot("0123456789", 1_700_000_000_000).place, "list".toByteArray())
        assertEquals(true, s.lock().opens()); assertEquals(false, s.cloud.opens()); assertEquals(false, s.lock(CloudCrypt.of(CloudCrypt.keys("another one"))).opens())
        // Shown as backups with the password, as locked without.
        assertEquals(listOf("snapshots/0123456789/2023-11-14 221320.zip"), s.lock().browse("RedGrab")!!.backups.map { it.name })
        s.cloud.browse("RedGrab")!!.let { assertTrue(it.locked); assertEquals(emptyList<Any>(), it.backups + it.folders) }
    }

    @Test fun oldListsGoOnlyAfterTheNewOneIsThere() {
        val s = Stand()
        val day = 86_400_000L
        val all = (0 until 60).map { CloudLayout.Snapshot("0123456789", 1_700_000_000_000 + it * day) } + CloudLayout.Snapshot("ffffffffff", 1_600_000_000_000)
        val sender = CloudSender(s.lock(), none) { 1 }
        all.forEach { x -> s.held["RedGrab/encrypted/" + crypt.sealPath(x.place)] = crypt.sealing("x".byteInputStream(), ByteArray(24)).readBytes() }
        sender.prune(CloudLayout.Snapshot("0123456789", 1_700_000_000_000 + 90 * day))
        assertEquals("one that isn't there lets nothing go", 61, s.held.size)
        sender.prune(all[59])
        val left = s.lock().list().map { CloudLayout.snapshotAt(it.name)!! }
        assertTrue(all[59] in left && all[60] in left && all.subList(30, 60).all { it in left } && left.size < 40)
        assertEquals(61 - left.size, s.deleted.size)
    }

    /** What an earlier version left unencrypted: files of several kinds, and lists that name them. */
    private fun old(s: Stand): List<BackupItem> {
        val here = listOf(item("a.mp4", "here"), item("imported/Trip/b.jpg", "trip"))
        s.back(here); s.back(listOf(item("gone.mp4", "only there"))); s.back(listOf(item("gone.mp4", "its second", 2000)))
        val lines = here.map { BackupFileLine(it.path, it.size, ElgigantenCloud.md5(it.open())) } + BackupFileLine("gone.mp4", 10, ElgigantenCloud.md5("its second".byteInputStream()), BackupFileLine.beside("gone.mp4", ElgigantenCloud.md5("its second".byteInputStream())))
        s.held["RedGrab/RedGrab backup 2026-12-20 101010 with files.zip"] = zip(Backup.JSON to list(1_766_000_000_123), Backup.CLOUD_FILES to Backup.fileLines(lines),
            Backup.CLOUD_EDITS to Backup.fileLines(listOf(BackupFileLine("edit.mp4", 10, ElgigantenCloud.md5("only there".byteInputStream()), "gone.mp4"))))
        // Written before checksums were kept, and one with links only; both made in the same second.
        s.held["RedGrab/RedGrab backup 2026-12-19 101010 with files.zip"] = zip(Backup.JSON to list(1_765_000_000_000), Backup.CLOUD_FILES to "a.mp4\t4\nlost.mp4\t4\n")
        s.held["RedGrab/RedGrab backup 2026-12-19 101010 links.zip"] = zip(Backup.JSON to list(1_765_000_000_500))
        return here
    }
    private fun Stand.encrypt(here: List<BackupItem>, check: () -> Unit = none): Int {
        val e = CloudEncrypt(cloud, lock(), seals(), File(dir.root, "work").apply { deleteRecursively(); mkdirs() }, check, pause = { 1 })
        val there = e.files()
        e.copy(there, here, readSums(here, notes(), none, crypt = crypt) {}.first)
        return e.lists("0123456789", there).let { if (it > 0) it + there.size else e.remove(there) }
    }
    private fun replaced(s: Stand) {
        assertEquals(emptyList<String>(), s.plain())
        val now = s.opened()
        assertEquals(setOf("here", "trip", "only there", "its second"), now.filterKeys { it.startsWith("clips/") }.values.toSet())
        val lists = s.lock().list().map { f -> f.name to entries(ByteArrayOutputStream().also { o -> s.lock().download(f.name, o) {} }.toByteArray()) }
        assertEquals(3, lists.size); assertEquals(3, lists.map { it.first }.toSet().size)
        // Every file a list names is where it says, whole.
        val (first, second) = lists.filter { Backup.CLOUD_FILES in it.second }.map { it.second }
        fun at(l: BackupFileLine) = now["clips/" + l.place]
        assertEquals(listOf("here", "trip", "its second"), Backup.fileLines(first.getValue(Backup.CLOUD_FILES)).map(::at))
        assertEquals(listOf("only there"), Backup.fileLines(first.getValue(Backup.CLOUD_EDITS)).map(::at))
        assertEquals(listOf("here", null), Backup.fileLines(second.getValue(Backup.CLOUD_FILES)).map(::at))
        for (l in (first.getValue(Backup.CLOUD_FILES) + second.getValue(Backup.CLOUD_FILES)).let(Backup::fileLines)) at(l)?.let { assertEquals(l.md5, ElgigantenCloud.md5(it.byteInputStream())) }
    }

    @Test fun whatWasUnencryptedIsReplacedByEncryptedCopies() {
        val s = Stand(); val here = old(s)
        assertEquals(0, s.encrypt(here))
        replaced(s)
        assertFalse("the empty folder goes too", s.folders.any { it.startsWith("RedGrab/files") })
        val n = s.uploads.size
        assertEquals(0, s.encrypt(here)); assertEquals(n, s.uploads.size)
    }

    /** With RCLONE naming an empty folder: the folder as the app leaves it, opened by the installed rclone with the same password. */
    @Test fun rcloneOpensWhatTheAppPutThere() {
        val at = System.getenv("RCLONE")?.let { File(it, "layout") }; org.junit.Assume.assumeTrue(at != null)
        val s = Stand(); assertEquals(0, s.encrypt(old(s)))
        s.held.forEach { (k, v) -> File(at, k).apply { parentFile!!.mkdirs() }.writeBytes(v) }
        fun rclone(vararg a: String) = ProcessBuilder("rclone", "--config", "/dev/null", *a).start().let { p -> p.inputStream.bufferedReader().readText().trim().also { assertEquals(0, p.waitFor()) } }
        val pass = rclone("obscure", "test password")
        rclone("copy", ":crypt,remote='${at!!.path}/RedGrab/encrypted',password='$pass':", "${at.path}/out")
        val out = File(at, "out").walk().filter { it.isFile }.associate { it.relativeTo(File(at, "out")).path to String(it.readBytes()) }
        assertEquals(s.opened(), out); assertEquals(7, out.size)
    }

    @Test fun cutShortAnywhereNothingIsLostAndItGoesOn() {
        var at = 1
        while (true) {
            dir.root.listFiles()!!.forEach { it.deleteRecursively() }
            val s = Stand(); val here = old(s)
            val texts = s.held.filterKeys { "/files/" in it }.values.map { String(it) }.toSet()
            val lists = s.plain().count { it.endsWith(".zip") }
            var calls = 0
            val cut = runCatching { s.encrypt(here) { if (++calls >= at) throw kotlinx.coroutines.CancellationException("stopped") } }.isFailure
            // At every point each file and each list is there in one form or the other, and no unencrypted list has lost a file.
            assertTrue("after $at", (s.opened().values + s.plain().map { String(s.held.getValue(it)) }).containsAll(texts))
            assertTrue("after $at", s.plain().count { it.endsWith(".zip") } + s.lock().list().size >= lists)
            if (s.plain().any { it.endsWith(".zip") }) assertEquals("after $at", texts, s.plain().filter { "/files/" in it }.map { String(s.held.getValue(it)) }.toSet())
            assertEquals("after $at", 0, s.encrypt(here)); replaced(s)
            if (!cut) break
            at += 1
        }
        assertTrue("stopped at $at places only", at > 40)
    }

    @Test fun whatCantBeCheckedStaysAsItIs() {
        // Encrypted copies that arrive damaged: nothing unencrypted goes.
        val s = Stand(); val here = old(s); val before = s.plain().toSet()
        s.spoil = { "/encrypted/" in it }
        assertTrue(s.encrypt(here) > 0); assertEquals(before, s.plain().toSet()); assertTrue(s.deleted.all { "/encrypted/" in it })
        s.spoil = { false }
        assertEquals(0, s.encrypt(here)); replaced(s)
        // A cloud that names no checksums confirms nothing.
        val quiet = Stand(md5s = false, folder = "Quiet"); val items = old(quiet.also { q -> q.held.clear() }).also { quiet.held.keys.toList().forEach { k -> quiet.held[k.replace("RedGrab/", "Quiet/").replace("Quiet/Quiet backup", "Quiet/RedGrab backup")] = quiet.held.getValue(k) } }
        val files = quiet.held.keys.filter { "Quiet/files/" in it }.toSet()
        assertTrue(quiet.encrypt(items) > 0); assertTrue(quiet.held.keys.containsAll(files)); assertTrue(quiet.deleted.none { "/files" in it })
        // A file that isn't the app's is left alone, and so is its folder.
        val other = Stand(folder = "Other"); other.held["Other/files/notes.txt"] = "mine".toByteArray(); other.back(listOf(item("a.mp4", "here")))
        assertEquals(0, other.encrypt(listOf(item("a.mp4", "here")))); assertEquals(listOf("Other/files/notes.txt"), other.plain())
    }

    @Test fun namesTooLongToBeStoredEncryptedAreCutAndFoundAgain() {
        val s = Stand()
        val folder = "æ".repeat(100); val path = "imported/$folder/${"n".repeat(190)}.mp4"
        val items = listOf(item(path, "long"))
        val r = CloudSender(s.lock(), none, s.seals()) { 1 }.send(items, readSums(items, notes(), none, crypt = crypt) {}.first, {}, {}, {})
        assertEquals(listOf(1, 1), listOf(r.sent, r.checked))
        assertTrue(s.held.keys.flatMap { it.split('/') }.maxOf { it.length } <= 255)
        assertEquals("the list has its own name", path, Backup.fileLines(Backup.fileLines(r.ok)).single().path)
        assertEquals("long", ByteArrayOutputStream().also { o -> s.lock().download("files/" + Backup.fileLines(Backup.fileLines(r.ok)).single().place, o) {} }.toString())
        assertEquals(0, CloudSender(s.lock(), none, s.seals()) { 1 }.send(items, readSums(items, notes(), none, crypt = crypt) {}.first, {}, {}, {}).sent)
    }
}
