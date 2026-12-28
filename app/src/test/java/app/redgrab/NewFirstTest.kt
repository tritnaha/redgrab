package app.redgrab

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

/** Clips saved while a backup runs go up before its next file: with the app's real library and its own workers, on the computer, against a stand-in cloud. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class NewFirstTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val lib get() = app.library
    private val prefs get() = lib.prefs
    private val dir get() = PrivateDocs.dir(app)
    private val none: () -> Unit = {}
    private lateinit var stand: Stand
    private lateinit var door: Door
    private val connect = BackupJob.connect
    private val ten = (0..9).map { "c$it" }

    @Before fun setUp() {
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        val at = app.packageManager.resolveContentProvider(PrivateDocs.AUTHORITY, 0)!!
        // (The first app of a test run starts before there is a WorkManager, and watches nothing.)
        AutoUpload.install(app)
        door = Door(Robolectric.buildContentProvider(PrivateDocs::class.java).create(at).get()).also { it.attachInfo(app, at) }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(PrivateDocs.AUTHORITY, door)
        stand = Stand()
        BackupJob.connect = { _, folder -> stand.cloud.at(folder) }
        prefs.folderUri = PrivateDocs.TREE
        prefs.cloudRefresh = "R"; prefs.cloudUser = "u1"
        prefs.autoBackupDays = 1; prefs.autoBackupFiles = true; prefs.autoBackupWifi = false
        AutoState.quiet = 0
    }

    @After fun tearDown() {
        BackupJob.connect = connect; AutoState.quiet = AutoState.QUIET
        prefs.autoBackupDays = 0; prefs.cloudRefresh = null; prefs.backupJob = null; prefs.uploadsPaused = false; prefs.setCloudKeys(null)
        BackupJob.status.value = null; BackupJob.finished.value = null
    }

    private val cloud get() = BackupJob.cloud(prefs)
    private fun within(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { assertTrue(what, System.nanoTime() < end); Thread.sleep(5) } }

    /** Puts a clip's file in place and lists it, as a download does; [text] is what is in it. */
    private fun save(id: String, text: String = "clip $id", at: Long = System.currentTimeMillis()) {
        File(dir, Quality.HD.fileName(id)).apply { writeText(text); setLastModified(at) }
        if (lib.state.value.clips.none { it.id == id })
            lib.addExtra(Clip(id = id, hd = "https://x.example/$id.mp4", sd = null, thumb = null, duration = 3.0, width = 10, height = 10, hasAudio = true, user = "u", created = 1, sources = setOf("Liked")))
        lib.markSaved(id, Quality.HD)
    }
    /** As [save], and the app has noticed. */
    private fun saveNow(id: String, text: String = "clip $id", at: Long = System.currentTimeMillis()) { val n = AutoUpload.changes.get(); save(id, text, at); within("it isn't noticed") { AutoUpload.changes.get() > n } }
    private fun before() { ten.forEach { save(it, at = 1_700_000_000_000) }; settled(); Thread.sleep(5) }
    /** What was changed so far has been noticed. */
    private fun settled() { var n = -1; within("it doesn't come to rest") { val m = AutoUpload.changes.get(); (m == n).also { n = m; Thread.sleep(60) } } }
    private fun file(id: String) = Quality.HD.fileName(id)

    /** The clips' files as they went up, by their own names. */
    private fun up(): List<String> = stand.uploads.mapNotNull { p ->
        if ("/files/" in p) p.substringAfter("/files/")
        else prefs.crypt?.openPath(p.removePrefix("RedGrab/encrypted/"))?.let(CloudLayout::clipAt)?.first
    }
    private fun lists() = cloud.list().map { it.name }
    /** The clips a list has, and the files it names; every one of those must be in the cloud as it says. */
    private fun read(name: String): Pair<Set<String>, Set<String>> {
        val bytes = ByteArrayOutputStream().also { o -> cloud.download(name, o) {} }.toByteArray()
        val clips = ZipInputStream(bytes.inputStream()).use(::readList).clips.mapTo(HashSet()) { it.id }
        val files = cloudFilesOf(bytes.inputStream())
        assertEquals("a list names what isn't there", 0 to 0, CloudSender(cloud.with(null).takeIf { prefs.crypt == null } ?: cloud, none).compare(if (prefs.crypt == null) files else files.map { it.copy(md5 = null) }).let { it.first.size to it.second.size })
        return clips to files.mapTo(HashSet()) { it.path }
    }

    /** Does [what] once, while the [n]th file is on its way. */
    private fun during(n: Int, what: () -> Unit) { var done = false; stand.gate = { if (!done && up().size == n) { done = true; what() } } }
    private fun first(check: () -> Unit = none, now: () -> Long = System::currentTimeMillis, since: Long = System.currentTimeMillis(), said: (String) -> Unit = {}) = NewFirst(lib, cloud, since, check, now, progress = said)
    private fun back(f: NewFirst = first(), check: () -> Unit = none, sent: (Long) -> Unit = {}, progress: (String) -> Unit = {}) = lib.backupToCloud(cloud, backupName(true), withFiles = true, check = check, sent = sent, first = f, progress = progress)

    // The app's workers as they are, run from here.
    private fun params() = androidx.work.WorkerParameters(java.util.UUID.randomUUID(), androidx.work.Data.EMPTY, emptyList(), androidx.work.WorkerParameters.RuntimeExtras(), 1, 0, { it.run() }, Dispatchers.IO,
        androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor { it.run() }, object : androidx.work.WorkerFactory() { override fun createWorker(c: android.content.Context, name: String, p: androidx.work.WorkerParameters): androidx.work.ListenableWorker? = null }, { _, _, _ -> error("not here") }, { _, _, _ -> error("not here") })
    private fun job(list: Boolean = true) = BackupJob.Job(System.currentTimeMillis(), BackupJob.Kind.Cloud, true, name = backupName(true), folder = prefs.cloudFolder, list = list).also { prefs.backupJob = it.toJson() }
    private fun run() = runBlocking { BackupWorker(app, params()).doWork() }
    /** Looks at what is to be done, as the app does after every change, and does it; how often there was something. */
    private fun look(): Int { var n = 0; while (true) { runBlocking { AutoBackupWorker(app, params()).doWork() }; if (prefs.backupJob == null) return n; n++; run(); assertTrue("it never comes to an end", n < 5) } }

    @Test fun aClipSavedWhileTheThirdFileGoesUpIsTheFourthAndGoesOnce() {
        before()
        during(3) { saveNow("new") }
        val f = first()
        val b = back(f)
        assertEquals(file("new"), up()[3])
        assertEquals((ten + "new").map(::file).sorted(), up().sorted())
        // It isn't part of the backup: not counted, and not in its list.
        assertEquals(listOf(10, 10, 10, 10, 10, 0), listOf(b.clips, b.files, b.done, b.sent, b.checked, b.failed.size)); assertEquals(70L, b.sentBytes)
        assertEquals(ten.toSet() to ten.map(::file).toSet(), read(lists().single()))
        // Known as being there: nothing is looked for or sent again, by any of them.
        assertEquals(setOf(file("new")), f.there); assertTrue(lib.lookAtCloud().isEmpty())
        val n = stand.uploads.size
        assertTrue(lib.uploadNew(cloud, none, {}) {}.isEmpty()); assertEquals(n, stand.uploads.size)
        val again = lib.backupToCloud(cloud, "RedGrab backup 2.zip", withFiles = true) {}
        assertEquals(listOf(11, 0, 11), listOf(again.files, again.sent, again.there)); assertEquals(11, up().size)
    }

    @Test fun aClipIsSaidToBeInTheCloudOnlyOnceThatWasLookedUp() {
        before(); back(); assertTrue(lib.lookAtCloud().isEmpty())
        fun said(id: String) = lib.state.value.let { s -> s.place(s.clips.first { it.id == id }) }
        fun all() = lib.state.value.savedWhere()
        assertEquals("In the cloud", said("c1")); assertEquals("On this phone. All in the cloud too.", all())
        // Just saved: nobody has looked yet. Then it waits, then it is there.
        saveNow("new"); assertEquals("Not in the cloud yet", said("new")); assertEquals("On this phone. 1 not in the cloud yet.", all())
        assertEquals(setOf(file("new")), lib.lookAtCloud()); assertEquals("Not in the cloud yet", said("new"))
        lib.uploadNew(cloud, none, {}) {}; assertTrue(lib.lookAtCloud().isEmpty()); assertEquals("In the cloud", said("new"))
        // A save folder that can't be reached says nothing about the cloud.
        prefs.folderUri = android.net.Uri.parse("content://gone.example/tree/x")
        lib.lookAtCloud(); assertNull(lib.state.value.cloudWaiting); assertNull(said("c1")); assertEquals("Saved on this phone.", all())
        prefs.folderUri = PrivateDocs.TREE; lib.lookAtCloud(); assertEquals("In the cloud", said("c1"))
        // The sign-in has run out when something is to go up: from then on nothing is claimed.
        BackupJob.connect = { _, _ -> ElgigantenCloud(prefs, stand.http).at("RedGrab") }
        job(); run()
        assertNull(prefs.cloudRefresh); assertNull(lib.state.value.cloudWaiting); save("later"); assertNull(said("later"))
    }

    @Test fun oneSavedWhileFilesAreOnlyBeingReadGoesUpBeforeThem() {
        before()
        var left = 12
        val check = { if (left-- == 0) saveNow("new") }
        val said = ArrayList<String>()
        val f = first(said = { said += it })
        val b = back(f, check) { said += it }
        assertEquals(file("new"), up().first()); assertEquals(11, up().toSet().size); assertEquals(11, up().size); assertEquals(10, b.sent)
        val i = said.indexOfFirst { it.startsWith("Uploading new clips · 0%\n1 of 1") }
        assertTrue("$said", i > 0 && said[i - 1].startsWith("Reading files") && said[i + 1].let { it.startsWith("Reading files") && it.lines()[1].endsWith(" of 10") })
        // Its checksum is kept with the others: read once.
        assertTrue(File(app.filesDir, "backup-md5.tsv").readLines().map { it.substringBefore('\t') }.containsAll((ten + "new").map(::file)))
    }

    /** The app's own workers: the record, the counters, what is shown, and the list that follows by itself. */
    @Test fun theBackupsRecordIsItsOwnAndTheNextListHasTheNewClip() {
        before()
        val shown = ArrayList<String>(); val counted = ArrayList<Int>()
        during(3) { saveNow("new") }
        val gate = stand.gate
        stand.gate = { gate(); BackupJob.status.value?.let { shown += it }; if (up().size == 4) counted += BackupJob.current(prefs)!!.sent }
        job(); run()
        assertEquals(file("new"), up()[3])
        val r = BackupRecord.fromJson(prefs.lastBackup)!!
        assertEquals(BackupRecord.Outcome.Complete, r.outcome)
        assertEquals(listOf(10, 10, 10, 10, 10, 70), listOf(r.clips, r.files, r.done, r.sent, r.checked, r.bytes.toInt()))
        assertEquals(setOf(3), counted.toSet())
        assertTrue("$shown", shown.any { it.startsWith("Uploading new clips · 0%\n1 of 1\n") } && shown.any { it.startsWith("Uploading files") && "\n4 of 10\n" in it })
        assertNull(prefs.backupJob)
        // The look after it: one list, no file. (Lists are named by the second.)
        Thread.sleep(1_000)
        assertEquals(1, look())
        assertEquals(11, up().size); assertEquals(2, lists().size)
        assertEquals((ten + "new").toSet() to (ten + "new").map(::file).toSet(), read(lists().first()))
        assertEquals(0, look())
    }

    @Test fun aLongRunWithoutAListIsNoOtherAndNeitherIsAnEncryptedFolder() {
        prefs.setCloudKeys(ByteArray(80) { it.toByte() })
        before()
        during(3) { saveNow("new") }
        job(list = false); run()
        assertEquals(file("new"), up()[3]); assertEquals(11, up().toSet().size)
        assertEquals(1, look()); assertEquals(11, up().size)
        assertEquals((ten + "new").map(::file).toSet(), read(lists().single()).second)
        // And the whole one, encrypted: another ten on their way.
        (0..9).forEach { save("d$it", at = 1_700_000_000_000) }; settled(); Thread.sleep(5)
        during(14) { saveNow("newer") }
        job(); run()
        assertEquals(file("newer"), up()[14]); assertEquals(22, up().size)
        val (clips, files) = read(lists().first()); assertFalse("newer" in clips || file("newer") in files); assertEquals(21, files.size)
        assertEquals(1, look()); assertEquals(22, up().size); assertEquals(22, read(lists().first()).second.size)
        assertTrue(stand.held.keys.none { "new" in it })
    }

    @Test fun aNewClipThatFailsHoldsNothingUpAndIsTriedAgainLater() {
        before()
        var time = System.currentTimeMillis()
        // Damaged on its way; there and not to be read; gone again before its turn.
        stand.spoil = { file("bad") in it }
        var reads = 0
        door.shut = { u -> (file("gone") in u && File(dir, file("gone")).delete()) || (file("shut") in u && reads++ % 2 == 0) }
        var done = false
        stand.gate = {
            if (!done && up().size == 3) { done = true; listOf("bad", "shut", "gone").forEach { save(it) }; settled() }
            // A quarter of an hour later the damaged one arrives as it is.
            if (up().size == 7) { time += AutoState.pause(1); stand.spoil = { false } }
        }
        val f = first(now = { time })
        val b = back(f)
        assertEquals(listOf(10, 10, 10, 0), listOf(b.files, b.done, b.sent, b.failed.size))
        assertEquals(listOf(file("bad")), up().subList(3, 4)); assertEquals(1, up().drop(4).indexOfFirst { it.startsWith("bad") }.let { if (it > 0) 1 else 0 }); assertEquals(12, up().size)
        assertEquals(setOf(file("shut")), f.failing); assertEquals(setOf(file("bad")), f.there - file("gone"))
        // Afterwards it is the only one left, and goes once it can be read.
        assertEquals(setOf(file("shut")), lib.lookAtCloud())
        door.shut = { false }
        assertTrue(look() > 0); assertEquals(file("shut"), up().last()); assertEquals(13, up().size)
    }

    /** Several in a row, so that they end their own upload: the backup isn't ended with them, and its state says what is to be tried again. */
    @Test fun manyFailingAtOnceDontEndTheBackupEither() {
        before()
        val bad = (1..5).map { "x$it" }
        stand.refuse = { p -> bad.any { file(it) in p } }
        during(3) { bad.forEach { save(it) }; settled() }
        job(); run()
        val r = BackupRecord.fromJson(prefs.lastBackup)!!
        assertEquals(listOf(10, 10, 0), listOf(r.files, r.done, r.failedCount)); assertEquals(10, up().size)
        stand.refuse = { p -> file("x1") in p }
        assertTrue(look() > 0)
        assertEquals(14, up().toSet().size); assertEquals(14, up().size)
        assertEquals(setOf(file("x1")), AutoUpload.state(prefs).failing)
        // One that fails while the backup goes on is left for later too.
        stand.refuse = { p -> file("y") in p }
        (0..4).forEach { save("e$it", at = 1_700_000_000_000) }; settled()
        during(16) { saveNow("y") }
        job(); run()
        assertEquals(setOf(file("y")), AutoUpload.state(prefs).failing); assertTrue(AutoUpload.state(prefs).retryAt > System.currentTimeMillis())
    }

    private fun online(vararg caps: Int) {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val c = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        (caps.toList() + NetworkCapabilities.NET_CAPABILITY_INTERNET).forEach { shadowOf(c).addCapability(it) }
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, c)
    }

    @Test fun onlyWhenBackingUpAsYouSaveMay() {
        before()
        var n = 0
        /** Whether a new clip goes ahead of what is left with [set]. */
        fun ahead(set: () -> Unit): Boolean {
            stand.held.clear(); stand.uploads.clear(); File(app.filesDir, "cloud-has.tsv").delete()
            val id = "n${n++}"
            var there = 0
            stand.gate = { if (there == 0 && up().size == 3) { set(); val c = AutoUpload.changes.get(); save(id); if (AutoUpload.on(prefs)) within("it isn't noticed") { AutoUpload.changes.get() > c } else Thread.sleep(100); there = up().size } }
            back()
            File(dir, file(id)).delete()
            prefs.uploadsPaused = false; prefs.autoBackupDays = 1; prefs.autoBackupFiles = true; prefs.autoBackupWifi = false; prefs.cloudHeld = false; prefs.cloudFolder = ElgigantenCloud.FOLDER; prefs.setCloudKeys(null)
            settled()
            val sent = file(id) in up()
            if (sent) assertEquals(3, up().indexOf(file(id)))
            return sent
        }
        assertTrue(ahead {})
        assertFalse("paused", ahead { prefs.uploadsPaused = true })
        assertFalse("off", ahead { prefs.autoBackupDays = 0 })
        assertFalse("without files", ahead { prefs.autoBackupFiles = false })
        assertFalse("held", ahead { prefs.cloudHeld = true })
        assertFalse("another folder", ahead { prefs.cloudFolder = "Other" })
        assertFalse("a password", ahead { prefs.setCloudKeys(ByteArray(80) { 1 }) })
        // Over Wi-Fi only, though the backup itself was allowed any connection.
        online()
        assertFalse("no Wi-Fi", ahead { prefs.autoBackupWifi = true })
        online(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        assertTrue("on Wi-Fi", ahead { prefs.autoBackupWifi = true })
    }

    /** On mobile data while it waits, and Wi-Fi comes back later in the same backup. */
    @Test fun itGoesAsSoonAsItMay() {
        before(); prefs.autoBackupWifi = true; online()
        stand.gate = { if (up().size == 3 && lib.state.value.clips.size == 10) saveNow("new"); if (up().size == 6) online(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
        back()
        assertEquals(file("new"), up()[6]); assertEquals(11, up().size)
    }

    /** Paused by hand in the middle, a clip saved then, and on again. */
    @Test fun pausedMeansNothingGoesUpAndThenTheNewOneIsFirst() = runBlocking {
        before()
        var run: Job? = null
        // As the fourth begins: in the third's last moment it would only be found there afterwards, and not count as sent.
        var n = 0
        stand.gate = { if (up().size == 3 && ++n == 2) { BackupJob.pause(app); run!!.cancel() } }
        job()
        // Begun by the join, so that it can be stopped from its first file on.
        run = launch(Dispatchers.IO, kotlinx.coroutines.CoroutineStart.LAZY) { BackupWorker(app, params()).doWork() }
        run.join()
        assertEquals(3, up().size); assertTrue(BackupJob.current(prefs)!!.paused); assertEquals(BackupJob.PAUSED, BackupJob.status.value)
        saveNow("new")
        AutoBackupWorker(app, params()).doWork(); BackupWorker(app, params()).doWork()
        assertEquals("nothing while it is paused", 3, up().size); assertNotNull(prefs.backupJob)
        BackupJob.unpause(app)
        BackupWorker(app, params()).doWork()
        assertEquals(file("new"), up()[3]); assertEquals(11, up().size); assertEquals(11, up().toSet().size)
        // Begun again, it has the new one too: found there, not sent by it.
        val r = BackupRecord.fromJson(prefs.lastBackup)!!
        assertEquals(listOf(11, 11, 10), listOf(r.files, r.done, r.sent)); assertEquals(11, read(lists().single()).second.size)
    }

    @Test fun aLostConnectionIsWaitedOutAndTheNewOneGoesFirstThen() {
        before()
        during(3) { saveNow("new"); stand.offline = { true } }
        job()
        assertEquals(androidx.work.ListenableWorker.Result.retry(), run())
        assertEquals(3, up().size); assertEquals(3 to 0, BackupJob.current(prefs)!!.let { it.sent to it.idle })
        stand.offline = { false }
        run()
        assertEquals(file("new"), up()[3]); assertEquals(11, up().size)
        assertEquals(10, BackupRecord.fromJson(prefs.lastBackup)!!.sent)
    }

    /** Trimmed or made smaller while the backup runs, before and after the file it was made from had its turn. */
    @Test fun aFileThatIsReplacedGoesUpAsItIsNow() {
        before(); prefs.uploadEdits = true
        var early = ""; var late = ""
        during(3) {
            early = up().first(); late = ten.map(::file).last { it !in up() }
            for (p in listOf(early, late)) saveNow(p.removeSuffix("-hd.mp4"), "smaller")
        }
        val b = back()
        prefs.uploadEdits = false
        // The one that was still to go is no longer there as the backup knew it: not sent, not missed.
        assertEquals(listOf(9, 9, 0), listOf(b.files, b.done, b.failed.size)); assertEquals(9 + 2, up().size)
        assertEquals("smaller", String(stand.held.getValue("RedGrab/files/$late")))
        assertEquals("clip " + early.removeSuffix("-hd.mp4"), String(stand.held.getValue("RedGrab/files/$early")))
        assertEquals("smaller", String(stand.held.getValue("RedGrab/files/" + BackupFileLine.beside(early, ElgigantenCloud.md5("smaller".byteInputStream())))))
        read(lists().single())
        assertTrue(lib.lookAtCloud().isEmpty()); assertEquals(1, look()); assertEquals(11, up().size)
    }

    private fun recipe(id: String) = EditRecipe(id, file(id), 7, ElgigantenCloud.md5("clip $id".byteInputStream()), emptyList())
    /** An edited copy of [id], as the editor saves one. */
    private fun copyOf(id: String) { lib.noteEdit("$id-edit-1.mp4", 6, recipe(id)); File(dir, "$id-edit-1.mp4").writeText("edited"); lib.addCopy(EditCopy("$id-edit-1", id, "$id-edit-1.mp4", "Trim", 5, 1.0, true)) }

    /** The same when the backup was cut short or paused, and goes on with both among its files. */
    @Test fun anEditMadeWhileItWaitedNeedsItsOriginalOnly() {
        before()
        val since = System.currentTimeMillis()
        copyOf("c5"); saveNow("new"); settled()
        val f = first(since = since)
        val b = back(f)
        assertEquals(file("new"), up().first()); assertEquals(11, up().size); assertTrue(f.there.isEmpty())
        assertEquals(listOf(12, 12, 10), listOf(b.files, b.done, b.sent)); assertTrue(lib.lookAtCloud().isEmpty())
    }

    /** An edited clip needs its settings only, as long as its original is in the cloud or on its way there. */
    @Test fun anEditMadeMeanwhileGoesAsItsSettings() {
        for (sealed in listOf(false, true)) {
            lib.delete(lib.state.value.saved.toList(), emptyList(), hide = false); dir.listFiles()!!.forEach { it.delete() }
            stand = Stand(); File(app.filesDir, "cloud-has.tsv").delete()
            prefs.setCloudKeys(if (sealed) ByteArray(80) { it.toByte() } else null)
            before()
            var there = ""; var coming = ""
            during(3) {
                there = up().first().removeSuffix("-hd.mp4"); coming = ten.last { file(it) !in up() }
                // In its original's place, and a copy of one that has yet to go.
                lib.noteEdit(file(there), 6, recipe(there)); saveNow(there, "edited")
                copyOf(coming); settled()
            }
            val f = first()
            back(f)
            assertEquals("$sealed", 10, up().size); assertEquals("$sealed", setOf(file(there)), f.there)
            assertTrue(look() in 1..2); assertEquals("$sealed", 10, up().size)
            val last = ByteArrayOutputStream().also { o -> cloud.download(lists().first(), o) {} }.toByteArray()
            assertTrue(cloudFilesOf(last.inputStream()).map { it.path }.containsAll(listOf(file(there), "$coming-edit-1.mp4")))
        }
    }

    /** A move of many clips to the cloud: the new one goes up between them, stays on the phone, and the move is what it was. */
    @Test fun aMoveLetsANewClipGoFirstToo() {
        prefs.setCloudKeys(ByteArray(80) { it.toByte() })
        before(); save("other", at = 1_700_000_000_000); settled(); Thread.sleep(5)
        during(3) { saveNow("new") }
        val m = lib.moveToCloud(cloud, ten.toSet(), none, {}, { 1 }, first()) {}
        assertEquals(CloudMoved(10, 70), m)
        assertEquals(file("new"), up()[3]); assertEquals("what was waiting before is no newer for it", 11, up().size)
        assertEquals(setOf("new", "other"), lib.state.value.saved); assertEquals(ten.toSet(), lib.state.value.cloudOnly.keys)
        assertEquals(setOf(file("other")), lib.lookAtCloud())
    }

    /** Clips saved without a pause, the next as soon as the last one is up: the backup still gets on, and ends. */
    @Test fun clipsSavedWithoutEndDontHoldTheBackupUpForever() {
        before()
        var n = 0
        stand.gate = { val u = up(); if (u.isNotEmpty() && n < 200 && (n == 0 || file("n${n - 1}") in u) && ten.any { file(it) !in u }) saveNow("n${n++}") }
        val b = back()
        assertEquals(listOf(10, 10, 0), listOf(b.files, b.sent, b.failed.size))
        // Those saved while a new one went up went ahead too, up to five in a row; then one of the backup's own has its turn.
        val own = up().withIndex().filter { it.value.startsWith("c") }.map { it.index }
        assertEquals("${up()}", List(9) { 5 }, own.zipWithNext { a, b -> b - a - 1 })
        assertEquals(up().size, up().toSet().size)
        stand.gate = {}
        look(); assertEquals(10 + n, up().size); assertEquals(10 + n, up().toSet().size)
    }

    /** The Wi-Fi goes, or it is turned off, with several new ones waiting: those left don't follow over what the backup may use. */
    @Test fun whatIsLeftOfSeveralStopsWhenItMayNoLonger() {
        before(); prefs.autoBackupWifi = true; online(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        var done = false
        stand.gate = {
            if (!done && up().size == 3) { done = true; listOf("n1", "n2", "n3").forEach { save(it) }; settled() }
            if (up().size == 4) online()
            if (up().size == 7) online(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
        val f = first()
        val b = back(f)
        assertEquals("${up()}", listOf(3, 7, 8), up().withIndex().filter { it.value.startsWith("n") }.map { it.index })
        assertEquals(13, up().size); assertEquals(listOf(10, 10, 0), listOf(b.files, b.sent, b.failed.size))
        assertTrue(f.failing.isEmpty()); assertTrue(lib.lookAtCloud().isEmpty())
    }

    /** One that failed has its own time: a change of something else isn't it. */
    @Test fun oneThatFailedIsLeftAloneUntilItsTime() {
        before(); stand.spoil = { "/bad" in it }
        var at = -1
        stand.gate = { val u = up(); if (u.size in 3..11 && u.size != at) { at = u.size; if (u.size == 3) saveNow("bad") else { val c = AutoUpload.changes.get(); lib.setStay(listOf("c1"), if (u.size % 2 == 0) Stay.PHONE else null); within("it isn't noticed") { AutoUpload.changes.get() > c } } } }
        val f = first()
        val b = back(f)
        assertEquals("${up()}", 1, up().count { it.startsWith("bad") }); assertEquals(setOf(file("bad")), f.failing); assertEquals(10, b.sent)
    }

    /** Trimmed while the backup runs, and the new version doesn't arrive: the old one is no longer on the phone, so nothing goes up in its name. */
    @Test fun aReplacedFileThatFailsIsntSentAsTheOldOne() {
        before(); prefs.uploadEdits = true
        var late = ""
        stand.refuse = { late.isNotEmpty() && late in it }
        during(3) { late = ten.map(::file).last { it !in up() }; saveNow(late.removeSuffix("-hd.mp4"), "smaller") }
        val f = first()
        val b = back(f)
        prefs.uploadEdits = false
        assertEquals(listOf(9, 9, 0), listOf(b.files, b.done, b.failed.size)); assertFalse(late in up()); assertEquals(setOf(late), f.failing)
        assertEquals(setOf(late), lib.lookAtCloud()); read(lists().single())
    }

    /** New ones got through and then the connection was lost, again and again: that is no time it got nowhere. */
    @Test fun whatWentAheadCountsAsGettingSomewhere() {
        before()
        val j = job(list = false).copy(idle = 9); prefs.backupJob = j.toJson(); Thread.sleep(5)
        saveNow("new")
        stand.offline = { p -> file("new") !in p }
        assertEquals(androidx.work.ListenableWorker.Result.retry(), run())
        assertEquals(listOf(file("new")), up()); assertEquals(0 to 1, BackupJob.current(prefs)!!.let { it.sent to it.idle })
    }

    /** Stop, and a backup started by hand in the place of one that ran by itself, both while a new clip is on its way. */
    @Test fun stoppedOrReplacedWhileANewOneIsOnItsWay() = runBlocking {
        before()
        var run: Job? = null
        fun going(what: () -> Unit) {
            var saved = false; var done = false
            val n = up().size
            stand.gate = { if (!saved && up().size == n + 2) { saved = true; saveNow("new$n") }; if (!done && BackupJob.status.value?.startsWith("Uploading new clips") == true) { done = true; what() } }
        }
        suspend fun go() { run = launch(Dispatchers.IO, kotlinx.coroutines.CoroutineStart.LAZY) { BackupWorker(app, params()).doWork() }; run!!.join() }
        going { BackupJob.stop(app); run!!.cancel() }
        job(); go()
        assertEquals(2, up().size); assertNull(prefs.backupJob); assertNull(BackupJob.status.value); assertEquals("Stopped", BackupRecord.fromJson(prefs.lastBackupFailed)!!.error)
        // One by itself makes way for yours: it ends there, and yours has what it hadn't.
        stand.gate = {}
        val auto = job().copy(auto = true); prefs.backupJob = auto.toJson()
        var mine: BackupJob.Job? = null
        going { mine = auto.copy(id = System.currentTimeMillis(), auto = false); assertTrue(BackupJob.start(app, mine!!)); run!!.cancel() }
        go()
        assertEquals(4, up().size); assertEquals(mine!!.id, BackupJob.current(prefs)!!.id)
        stand.gate = {}
        go()
        assertNull(prefs.backupJob); assertEquals(12, up().size); assertEquals(12, up().toSet().size)
        assertEquals(12, BackupRecord.fromJson(prefs.lastBackup)!!.files); assertEquals(12, read(lists().first()).second.size)
    }

    @Test fun lookingCostsNothingWhenNothingWasSaved() {
        before()
        val f = first()
        f.begin(lib.backupFiles(), lib.md5Notes())
        val asked = door.asked.get()
        val t = System.nanoTime()
        repeat(4_000) { assertFalse(f.between()) }
        val ms = (System.nanoTime() - t) / 1e6
        assertEquals(asked, door.asked.get()); assertTrue(stand.uploads.isEmpty()); assertTrue("$ms ms", ms < 500)
        println("NewFirst: 4,000 looks with nothing new: %.2f ms".format(ms))
        // Something else changed: one look, and no more until the next change.
        lib.setStay(listOf("c1"), Stay.PHONE); settled()
        assertTrue(f.between())
        val once = door.asked.get()
        repeat(100) { assertFalse(f.between()) }
        assertEquals(once, door.asked.get()); assertTrue(stand.uploads.isEmpty())
    }

    /** The battery page counts what went up: also the clip that went ahead of the others. */
    @Test fun whatWentAheadIsCountedAsSentToo() {
        before()
        val m = object : Meters { override fun awake() = System.nanoTime() / 1_000_000; override fun elapsed() = awake(); override fun cpu() = 0L; override fun threadCpu() = 0L; override fun today() = 20_000L }
        val b = BatteryBook(m); b.look(PhoneState(false, 80, 3_000_000L, null, 'w', true)); BatteryUse.book = b
        try {
            job(); during(2) { saveNow("new") }; run()
            assertEquals(11, up().size)
            assertEquals(11L, b.table(1).lines.first { it.kind == BatteryUse.Kind.Backup }.done)
        } finally { BatteryUse.book = null }
    }
}
