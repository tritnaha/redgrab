package app.redgrab

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Clips that leave the phone for the cloud and come back: with the app's real library and its own storage, on the computer, against a stand-in cloud. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class CloudOnlyTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val lib get() = app.library
    private lateinit var stand: Stand
    private val crypt = CloudCrypt.of(ByteArray(80) { it.toByte() })
    private val cloud get() = stand.cloud.with(crypt)
    private val dir get() = PrivateDocs.dir(app)
    private val none: () -> Unit = {}

    @Before fun setUp() {
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        val docs = Robolectric.buildContentProvider(PrivateDocs::class.java).create(app.packageManager.resolveContentProvider(PrivateDocs.AUTHORITY, 0)!!).get()
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(PrivateDocs.AUTHORITY, Door(docs).also { it.attachInfo(app, app.packageManager.resolveContentProvider(PrivateDocs.AUTHORITY, 0)!!) })
        stand = Stand()
        lib.prefs.folderUri = PrivateDocs.TREE
        lib.prefs.cloudRefresh = "R"; lib.prefs.cloudUser = "u1"
    }

    private fun clip(id: String) = Clip(id = id, hd = "https://x.example/$id.mp4", sd = null, thumb = null, duration = 3.0, width = 10, height = 10, hasAudio = true, user = "u", created = 1, sources = setOf("Liked"))

    private fun save(vararg ids: String) {
        for (id in ids) {
            File(dir, Quality.HD.fileName(id)).apply { writeText("clip $id"); setLastModified(1_700_000_000_000) }
            lib.addExtra(clip(id)); lib.markSaved(id, Quality.HD)
        }
        lib.measure()
    }

    private fun move(vararg ids: String, check: () -> Unit = none) = lib.moveToCloud(cloud, ids.toSet(), check, {}, { 1 }) {}
    private fun fetch(vararg ids: String, stay: Boolean = false) = lib.fetchFromCloud(cloud, ids.toSet(), stay, none, { 1 }) {}
    private fun here() = lib.backupFiles().map { it.path }.sorted()
    /** The library as it is read when the app starts anew. */
    private fun restarted() = Library(app).state.value

    @Test fun aClipLeavesThePhoneOnceTheCloudHasItAndComesBackAsItWas() {
        save("aa", "bb")
        val at = lib.state.value.savedAt.getValue("aa")
        val m = move("aa")
        assertEquals(CloudMoved(1, 7), m)
        assertEquals(listOf("bb-hd.mp4"), here())
        for (s in listOf(lib.state.value, restarted())) {
            assertEquals(setOf("bb"), s.saved)
            assertEquals(setOf("aa"), s.cloudOnly.keys)
            // Kept, so nothing downloads it again, and in its place among the saved ones.
            assertEquals(emptyList<Clip>(), s.pending)
            assertEquals(at, s.savedAt["aa"])
            assertEquals(7L, s.size("aa"))
        }
        assertTrue(lib.prefs.cloudListDue)
        // Not a trace of its name or content in what the cloud holds.
        assertTrue(stand.held.keys.none { "aa" in it.substringAfterLast('/') && it.endsWith(".mp4") } && stand.held.values.none { "clip aa" in String(it) })
        assertEquals(CloudFetched(1, 7, emptyList()), fetch("aa"))
        assertEquals("clip aa", File(dir, "aa-hd.mp4").readText())
        for (s in listOf(lib.state.value, restarted())) { assertEquals(setOf("aa", "bb"), s.saved); assertTrue(s.cloudFiles.isEmpty()); assertEquals(at, s.savedAt["aa"]) }
        // The cloud keeps its copy: going there again sends nothing.
        val sent = stand.uploads.size
        assertEquals(1, move("aa").clips)
        assertEquals(sent, stand.uploads.size)
    }

    @Test fun aFileStaysWhenWhatArrivedIsNotIt() {
        save("aa", "bb")
        stand.spoil = { true }
        val m = move("aa", "bb")
        assertEquals(listOf(0, 2), listOf(m.clips, m.left)); assertTrue(m.why!!.isNotEmpty())
        assertEquals(listOf("aa-hd.mp4", "bb-hd.mp4"), here()); assertTrue(lib.state.value.cloudFiles.isEmpty())
        stand.spoil = { false }; stand.refuse = { true }
        assertEquals(0, runCatching { move("aa", "bb") }.getOrNull()?.clips ?: 0)
        assertEquals(setOf("aa", "bb"), lib.state.value.saved)
    }

    @Test fun aFileStaysWhenTheCloudNamesNoChecksum() {
        stand = Stand(md5s = false)
        save("aa")
        val m = move("aa")
        assertEquals(listOf(0, 1), listOf(m.clips, m.left)); assertEquals("The cloud names no checksum", m.why)
        assertEquals(listOf("aa-hd.mp4"), here())
    }

    /** Stopped at every single point there is to stop at: each clip is on the phone or in the cloud, and the next move finishes the job. */
    @Test fun aMoveCutShortAnywhereLosesNothing() {
        class Cut : RuntimeException()
        var at = 0
        while (true) {
            val ids = arrayOf("c$at-a", "c$at-b", "c$at-c")
            save(*ids)
            var left = at++
            // Once stopped it stays stopped: at a point to stop at, or before or after any request.
            val stop = { if (left-- <= 0) throw Cut() }
            stand.gate = stop
            val cut = runCatching { move(*ids, check = stop) }.exceptionOrNull()
            stand.gate = {}
            assertTrue("$cut", cut == null || cut is Cut)
            val s = restarted()
            for (id in ids) {
                val name = Quality.HD.fileName(id)
                val there = s.cloudFiles[name]
                assertTrue("$id is nowhere (cut at $at)", File(dir, name).exists() || there != null)
                assertTrue(id in s.saved || id in s.cloudOnly)
            }
            if (cut == null) break
            assertEquals(3, move(*ids).let { lib.state.value.cloudOnly.keys.count { k -> k in ids } })
        }
        assertTrue("$at", at > 20)
        val all = lib.state.value.cloudOnly.keys
        assertEquals(all.size, lib.fetchFromCloud(cloud, all, false, none, { 1 }) {}.clips)
        for (id in all) assertEquals("clip $id", File(dir, Quality.HD.fileName(id)).readText())
    }

    /** Each is noted as being there when it arrives, not when the last one has: nothing goes up again, and none is said to wait. */
    @Test fun whatIsBackIsKnownToBeInTheCloudAlsoWhenTheRestIsStopped() {
        save("aa", "bb"); move("aa", "bb"); assertEquals(2, lib.state.value.inCloudOnly)
        var stop = false
        val e = runCatching { lib.fetchFromCloud(cloud, setOf("aa", "bb"), false, { if (stop) throw java.util.concurrent.CancellationException() }, { 1 }, { stop = true }) {} }.exceptionOrNull()
        assertTrue("$e", e is java.util.concurrent.CancellationException)
        val back = lib.backupFiles().single(); assertEquals("aa-hd.mp4", back.path); assertEquals(1, lib.state.value.inCloudOnly)
        assertTrue(lib.cloudHas(cloud.crypt, cloud.place()).safe(back))
    }

    /** The app ended between noting a file as gone and deleting it. */
    @Test fun aFileThatIsHereAfterAllIsNotInTheCloudOnly() {
        save("aa"); move("aa")
        File(dir, "aa-hd.mp4").writeText("clip aa")
        lib.settleCloud()
        assertEquals(setOf("aa"), lib.state.value.saved); assertTrue(lib.state.value.cloudFiles.isEmpty()); assertTrue(restarted().cloudFiles.isEmpty())
    }

    @Test fun whatIsOpenStaysAndSoDoesWhatChangedMeanwhile() {
        save("aa", "bb")
        lib.inUse += "aa"
        val m = move("aa", "bb")
        assertEquals(listOf(1, 1, 1), listOf(m.clips, m.left, m.open)); assertNull(m.why)
        assertEquals(listOf("aa-hd.mp4"), here())
        lib.inUse.clear()
        // Replaced (made smaller) while the old one was on its way up.
        assertEquals(0, lib.moveToCloud(cloud, setOf("aa"), none, {}, { 1 }) { if (it.startsWith("Removing")) File(dir, "aa-hd.mp4").writeText("another") }.clips)
        assertEquals("another", File(dir, "aa-hd.mp4").readText())
    }

    @Test fun importedFilesAndEditedCopiesGoAndComeBackToo() {
        save("aa")
        File(dir, "imported/Trip").mkdirs()
        File(dir, "imported/Trip/x.gif").writeText("a picture")
        lib.adoptImported()
        File(dir, "aa-edit-1.mp4").writeText("edited")
        lib.addCopy(EditCopy("aa-edit-1", "aa", "aa-edit-1.mp4", "Trim", 5, 1.0, true))
        val imp = lib.state.value.clips.first { it.imported }.id
        assertEquals(setOf("aa", "aa-edit-1", imp), lib.state.value.saved)
        // (Three files of two clips: a clip and its edited copy count as one.)
        assertEquals(2, move("aa", "aa-edit-1", imp).clips)
        assertTrue(here().isEmpty())
        val s = restarted()
        assertEquals(setOf("aa", "aa-edit-1", imp), s.cloudOnly.keys); assertTrue(s.saved.isEmpty())
        // Listed all the same, and not listed twice when the folder is looked at.
        assertEquals(0, lib.adoptImported()); assertEquals(3, lib.state.value.clips.size)
        assertEquals(2, fetch("aa", "aa-edit-1", imp, stay = true).clips)
        assertEquals("a picture", File(dir, "imported/Trip/x.gif").readText())
        assertEquals(setOf(Stay.PHONE), lib.state.value.stays.values.toSet()); assertEquals(3, restarted().saved.size)
    }

    @Test fun aSpoiledFileDoesNotComeBack() {
        save("aa", "bb"); move("aa", "bb")
        val row = lib.state.value.cloudFiles.getValue("aa-hd.mp4")
        val path = stand.held.keys.first { it.endsWith(ElgigantenCloudPaths.of(cloud, row)) }
        stand.held[path] = stand.held.getValue(path).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        val f = runCatching { fetch("aa", "bb") }
        assertTrue(File(dir, "bb-hd.mp4").exists()); assertFalse(File(dir, "aa-hd.mp4").exists())
        assertTrue("$f", dir.list()!!.none { it.endsWith(".part") })
        assertEquals(setOf("aa"), lib.state.value.cloudOnly.keys)
        assertEquals(listOf("aa-hd.mp4"), lib.missingInCloud(cloud, check = none).map { it.path })
    }

    @Test fun deletingLeavesTheCloudAloneUnlessAskedTo() {
        save("aa", "bb", "cc"); move("aa", "bb")
        val held = stand.held.size
        lib.delete(listOf("aa"), emptyList(), hide = false)
        assertEquals(setOf("bb"), restarted().cloudOnly.keys); assertEquals(held, stand.held.size)
        lib.askTrash(listOf("aa-hd.mp4", "bb-hd.mp4", "cc-hd.mp4"))
        // Only what the library no longer has anywhere.
        assertEquals(1, lib.trashInCloud(cloud, lib.tasks(CloudTask.TRASH), none, { 1 }) {})
        assertEquals(held - 1, stand.held.size); assertTrue(lib.tasks(CloudTask.TRASH).isEmpty())
        assertEquals(1, fetch("bb").clips)
    }

    @Test fun theOriginalOfAnEditIsNeverTrashed() {
        save("aa"); move("aa")
        File(dir, "aa-edit-1.mp4").writeText("edited")
        lib.addCopy(EditCopy("aa-edit-1", "aa", "aa-edit-1.mp4", "Trim", 5, 1.0, true))
        lib.noteEdit("aa-edit-1.mp4", 6, EditRecipe("aa", "aa-hd.mp4", 7, ElgigantenCloud.md5("clip aa".byteInputStream()), emptyList()))
        lib.delete(listOf("aa"), emptyList(), hide = false)
        assertEquals(0, lib.trashInCloud(cloud, setOf("aa-hd.mp4"), none, { 1 }) {})
        lib.delete(emptyList(), listOf("aa-edit-1"), hide = false)
        assertEquals(1, lib.trashInCloud(cloud, setOf("aa-hd.mp4"), none, { 1 }) {})
    }

    @Test fun whatIsKeptOnThePhoneOnlyNeverGoesUp() {
        save("aa", "bb")
        lib.setStay(listOf("aa"), Stay.NEVER)
        assertEquals(listOf("bb-hd.mp4"), lib.forCloud(lib.backupFiles()).map { it.path })
        assertTrue(lib.uploadNew(cloud, none, {}) {}.isEmpty())
        assertEquals(1, stand.uploads.size)
        assertEquals(1, lib.backupToCloud(cloud, "x", withFiles = true) {}.files)
        // A backup to a file has it.
        assertEquals(2, lib.writeBackup(java.io.ByteArrayOutputStream(), withFiles = true) {}.files)
    }

    @Test fun aListNamesWhatIsInTheCloudOnlyAndARestoreFindsItAgain() {
        save("aa", "bb"); move("aa")
        val b = lib.backupToCloud(cloud, "x", withFiles = true, look = true) {}
        assertEquals(listOf(2, 2, 0), listOf(b.files, b.done, b.failed.size))
        val list = java.io.ByteArrayOutputStream().also { o -> cloud.download(cloud.list().first().name, o) {} }.toByteArray()
        // Another phone: nothing there.
        lib.delete(listOf("aa", "bb"), emptyList(), hide = false)
        assertTrue(restarted().clips.isEmpty())
        val r = lib.restoreBackup({ list.inputStream() }, setOf(Backup.Part.Clips), BackupJob.source(app, cloud, none)) {}
        assertEquals(listOf(2, 1, 0), listOf(r.clips, r.files, r.failed.size))
        // (What is in the folder is read when the app starts.)
        for (s in listOf(lib.state.value, Library(app).also { it.rescan() }.state.value)) { assertEquals(setOf("bb"), s.saved); assertEquals(setOf("aa"), s.cloudOnly.keys); assertTrue(s.onlineOnly.isEmpty()) }
        assertEquals(1, fetch("aa").clips)
        // One that was lost there is noticed.
        move("aa"); stand.held.keys.filter { "snapshots" !in it }.toList().forEach { stand.held.remove(it) }
        assertTrue(lib.backupToCloud(cloud, "x", withFiles = true, look = true) {}.failed.any { it.path == "aa-hd.mp4" })
    }

    @Test fun onlyWhatIsSettledLeavesByItself() {
        save("aa", "bb", "cc")
        lib.setStay(listOf("bb"), Stay.PHONE)
        lib.uploadNew(cloud, none, {}) {}
        lib.prefs.setCloudKeys(ByteArray(80) { it.toByte() })
        assertEquals(setOf("aa", "cc") to null, lib.dueToLeave(System.currentTimeMillis()))
        File(dir, "cc-hd.mp4").setLastModified(System.currentTimeMillis())
        val (due, later) = lib.dueToLeave(System.currentTimeMillis())
        // (Another date makes it another file until it has been compared again.)
        assertEquals(setOf("aa"), due); assertNull(later)
        lib.uploadNew(cloud, none, {}) {}
        assertTrue(lib.dueToLeave(System.currentTimeMillis()).second!! in 1..StayOnPhone.ms)
    }

    @Test fun theLaterWishCounts() {
        lib.askCloud(CloudTask.MOVE, listOf("aa", "bb")); lib.askCloud(CloudTask.FETCH, listOf("bb"))
        assertEquals(mapOf("aa" to true, "bb" to false), restarted().moving)
        lib.giveUp(BackupJob.Kind.Move)
        assertEquals(mapOf("bb" to false), lib.state.value.moving)
    }

    /** Another folder of the same name, with another file of the same name, is imported while the first one is in the cloud only. */
    @Test fun anotherFileOfTheSameNameNeverTakesThePlaceOfOneInTheCloud() {
        val f = File(dir, "imported/Trip/x.gif").apply { parentFile!!.mkdirs(); writeText("the first") }
        lib.adoptImported()
        val first = lib.state.value.clips.single().id
        assertEquals(1, move(first).clips)
        f.writeText("a second")
        assertEquals(1, lib.adoptImported())
        assertEquals("a second", File(dir, "imported/Trip/x (1).gif").readText()); assertFalse(f.exists())
        val second = lib.state.value.clips.first { it.id != first }.id
        assertEquals(setOf(first), lib.state.value.cloudOnly.keys); assertEquals(setOf(second), lib.state.value.saved)
        // As it is looked at in the background, too.
        f.writeText("a third!"); lib.settleCloud()
        assertEquals(3, lib.state.value.clips.size); assertEquals("a third!", File(dir, "imported/Trip/x (2).gif").readText())
        assertEquals(3, lib.state.value.clips.map { it.id }.also { ids -> move(*ids.toTypedArray()) }.count { it in lib.state.value.cloudOnly })
        assertEquals(3, fetch(*lib.state.value.cloudOnly.keys.toTypedArray()).clips)
        assertEquals(listOf("the first", "a second", "a third!"), listOf("x", "x (1)", "x (2)").map { File(dir, "imported/Trip/$it.gif").readText() })
    }

    /** A clip's file was fetched or restored again, and isn't the one that left. */
    @Test fun anotherVersionOnThePhoneLeavesTheOneInTheCloudAlone() {
        save("aa", "bb"); move("aa", "bb")
        val row = lib.state.value.cloudFiles.getValue("aa-hd.mp4")
        File(dir, "aa-hd.mp4").writeText("an older one"); lib.markSaved("aa", Quality.HD); lib.measure()
        lib.settleCloud()
        assertEquals(row, restarted().cloudFiles["aa-hd.mp4"]); assertEquals(setOf("aa"), lib.state.value.saved)
        val m = move("aa")
        assertEquals(listOf(0, 1), listOf(m.clips, m.left)); assertEquals("an older one", File(dir, "aa-hd.mp4").readText())
        // It holds nothing else up.
        val f = fetch("aa", "bb")
        assertEquals(1, f.clips); assertEquals(listOf("aa-hd.mp4"), f.failed.map { it.path })
        assertEquals(row, lib.state.value.cloudFiles["aa-hd.mp4"])
    }

    @Test fun aLookAtTheFolderThatBeganBeforeAMoveChangesNothing() {
        save("aa", "bb")
        val before = lib.scanFolderChecked()
        move("aa")
        assertEquals(setOf("bb"), lib.savedNow(before).keys)
        val away = lib.scanFolderChecked()
        fetch("aa")
        assertEquals(setOf("aa", "bb"), lib.savedNow(away).keys); assertEquals(setOf("aa", "bb"), restarted().saved)
    }

    /** A backup from before the clips moved: they stay where they are; one that the cloud lost comes back. */
    @Test fun aRestoreLeavesInTheCloudWhatIsThereOnly() {
        save("aa", "bb", "cc")
        lib.prefs.setCloudKeys(ByteArray(80) { it.toByte() })
        lib.backupToCloud(cloud, "x", withFiles = true) {}
        val list = java.io.ByteArrayOutputStream().also { o -> cloud.download(cloud.list().first().name, o) {} }.toByteArray()
        move("aa", "bb")
        val was = BackupJob.connect
        try {
            BackupJob.connect = { _, folder -> stand.cloud.at(folder) }
            lib.delete(listOf("cc"), emptyList(), hide = false)
            val r = lib.restoreBackup({ list.inputStream() }, setOf(Backup.Part.Clips), BackupJob.source(app, cloud, none)) {}
            assertEquals(1, r.files); assertEquals(listOf("cc-hd.mp4"), here())
            assertEquals(setOf("aa", "bb"), lib.state.value.cloudOnly.keys)
        } finally { BackupJob.connect = was; lib.prefs.setCloudKeys(null) }
    }

    /** What the player reads of a clip in the cloud is the clip, from any point on; it is kept, and the second time nothing is asked for. */
    @Test fun theClipThatIsPlayedIsTheOneThatLeft() {
        File(dir, "aa-hd.mp4").writeBytes(ByteArray(300_000) { (it * 31 % 251).toByte() })
        lib.addExtra(clip("aa")); lib.markSaved("aa", Quality.HD); lib.measure()
        val all = File(dir, "aa-hd.mp4").readBytes()
        move("aa")
        lib.prefs.setCloudKeys(ByteArray(80) { it.toByte() })
        val was = BackupJob.connect
        try {
            BackupJob.connect = { _, folder -> stand.cloud.at(folder) }
            val row = lib.state.value.cloudFile("aa")!!
            fun read(from: Long): ByteArray {
                val src = CloudPlay.source(app, row).createDataSource()
                val item = CloudPlay.item(row).localConfiguration!!
                src.open(androidx.media3.datasource.DataSpec.Builder().setUri(item.uri).setKey(item.customCacheKey).setPosition(from)
                    // As the player asks: what has no known length isn't kept.
                    .setFlags(androidx.media3.datasource.DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN or androidx.media3.datasource.DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build())
                try { return androidx.media3.datasource.DataSourceUtil.readToEnd(src) } finally { src.close() }
            }
            assertTrue(all.copyOfRange(200_001, all.size).contentEquals(read(200_001)))
            assertTrue(all.contentEquals(read(0)))
            assertEquals(all.size.toLong(), app.streamCache.whole(CloudPlay.key(row)))
            stand.refuse = { true }
            assertTrue(all.contentEquals(read(0)))
        } finally { BackupJob.connect = was; lib.prefs.setCloudKeys(null) }
    }

    @Test fun anEditOfAClipThatStaysOnThePhoneStaysToo() {
        save("aa", "bb")
        File(dir, "aa-edit-1.mp4").writeText("edited")
        lib.addCopy(EditCopy("aa-edit-1", "aa", "aa-edit-1.mp4", "Trim", 5, 1.0, true))
        lib.uploadNew(cloud, none, {}) {}
        lib.prefs.setCloudKeys(ByteArray(80) { it.toByte() })
        lib.setStay(listOf("aa"), Stay.NEVER)
        assertEquals(setOf("bb"), lib.dueToLeave(System.currentTimeMillis()).first)
        assertEquals(listOf("bb-hd.mp4"), lib.forCloud(lib.backupFiles()).map { it.path })
        lib.prefs.setCloudKeys(null)
    }

    @Test fun aPausedJobIsStillPausedAfterARestart() {
        val job = BackupJob.Job(1, BackupJob.Kind.Encrypt, true, folder = "RedGrab", auto = true, paused = true)
        assertEquals(job, BackupJob.Job.fromJson(job.toJson()))
        assertTrue(job.pausable); assertFalse(job.copy(folder = null, kind = BackupJob.Kind.File).pausable)
    }
}

/** Where the stand-in has a file. */
private object ElgigantenCloudPaths { fun of(c: ElgigantenCloud, r: CloudOnlyRow): String = c.reading("${ElgigantenCloud.FILES}/${r.place}").url.pathSegments.last() }

/** The app's own storage as this test environment can speak to it: it asks in a way that Android's document providers no longer answer. */
class Door(private val docs: PrivateDocs) : android.content.ContentProvider() {
    /** How often a folder or a file's facts were asked for. */
    val asked = java.util.concurrent.atomic.AtomicInteger()
    /** Files that are there and can't be opened. */
    @Volatile var shut: (String) -> Boolean = { false }
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = docs.query(uri, projection, android.os.Bundle(), null).also { asked.incrementAndGet() }
    override fun call(method: String, arg: String?, extras: android.os.Bundle?) = docs.call(method, arg, extras)
    override fun getType(uri: Uri) = docs.getType(uri)
    override fun openFile(uri: Uri, mode: String) = if (shut(uri.toString())) throw java.io.FileNotFoundException("shut") else docs.openFile(uri, mode)
    override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: android.content.ContentValues?, selection: String?, args: Array<out String>?) = 0
}
