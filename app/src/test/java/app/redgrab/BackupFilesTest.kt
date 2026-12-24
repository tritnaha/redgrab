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
        var spoil: (String) -> Boolean = { false }
        var refuse: (String) -> Boolean = { false }
        var offline: (String) -> Boolean = { false }
        private var pending = ""

        private fun listing(dir: String): String {
            val files = held.filterKeys { it.substringBeforeLast('/', "") == dir }.map { (k, v) ->
                "<file name=\"${k.substringAfterLast('/').replace("&", "&amp;")}\"><currentRevision><state>COMPLETED</state><size>${v.size}</size>" +
                    (if (md5s) "<md5>${ElgigantenCloud.md5(v.inputStream())}</md5>" else "") + "</currentRevision></file>" }
            val sub = (folders + held.keys.map { it.substringBeforeLast('/', "") }).filter { it.isNotEmpty() && it.substringBeforeLast('/', "") == dir }.distinct()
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
}
