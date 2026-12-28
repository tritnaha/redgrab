package app.redgrab

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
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
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Clips on RedGifs only find their way to the cloud: with the app's real library and its own workers, on the computer, against a stand-in cloud and a stand-in RedGifs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class CloudFillRunTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val lib get() = app.library
    private val prefs get() = lib.prefs
    private val state get() = lib.state.value
    private val dir get() = PrivateDocs.dir(app)
    private lateinit var stand: Stand
    private val connect = BackupJob.connect
    private val kept = 1_700_000_000_000L
    /** Whose files were asked for, and the clips that were asked about; and those RedGifs no longer has. */
    private val fetched = CopyOnWriteArrayList<String>()
    private val looked = CopyOnWriteArrayList<String>()
    private var gone = emptySet<String>()
    private var whenAsked = {}

    @Before fun setUp() {
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        val at = app.packageManager.resolveContentProvider(PrivateDocs.AUTHORITY, 0)!!
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(PrivateDocs.AUTHORITY, Door(Robolectric.buildContentProvider(PrivateDocs::class.java).create(at).get()).also { it.attachInfo(app, at) })
        stand = Stand()
        BackupJob.connect = { _, folder -> stand.cloud.at(folder) }
        prefs.folderUri = PrivateDocs.TREE
        prefs.cloudRefresh = "R"; prefs.cloudUser = "u1"; prefs.setCloudKeys(ByteArray(80) { it.toByte() })
        prefs.autoBackupDays = 1; prefs.autoBackupFiles = true; prefs.autoBackupWifi = false; prefs.cloudOnlyMode = true
        prefs.token = "t"; prefs.userAgent = "ua"; prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400
        prefs.previewCopies = false
        AutoState.quiet = 0; StayOnPhone.ms = 0; CloudFill.free = 0
        fun answer(c: okhttp3.Interceptor.Chain, code: Int, body: ByteArray) = Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody(null)).build()
        DownloadWorker.clientForTests = OkHttpClient.Builder().addInterceptor { c ->
            val id = c.request().url.encodedPath.removePrefix("/").removeSuffix(".mp4").removeSuffix("-new")
            fetched += id
            if (id in gone) answer(c, 404, ByteArray(0)) else answer(c, 200, "clip $id".toByteArray())
        }.build()
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { c ->
            val id = c.request().url.encodedPath.substringAfter("/v2/gifs/", "")
            looked += id; whenAsked()
            if (id.isEmpty() || id in gone) answer(c, 404, "{}".toByteArray())
            else answer(c, 200, """{"gif":{"id":"$id","duration":3,"width":10,"height":10,"hasAudio":true,"userName":"u","createDate":1,"tags":[],"urls":{"hd":"https://x.example/$id-new.mp4"}}}""".toByteArray())
        }.build()
        assertEquals(Keep.Cloud, prefs.keep)
    }

    @After fun tearDown() {
        BackupJob.connect = connect; AutoState.quiet = AutoState.QUIET; StayOnPhone.ms = 10 * 60_000L; CloudFill.free = CloudFill.FREE
        DownloadWorker.stop(app); DownloadWorker.clear(app); DownloadWorker.clientForTests = null
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { throw java.io.IOException("shut") }.build()
        prefs.cloudOnlyMode = false; prefs.autoBackupDays = 0; prefs.cloudRefresh = null; prefs.backupJob = null; prefs.uploadsPaused = false; prefs.setCloudKeys(null)
        prefs.token = null; prefs.tokenExp = 0; prefs.autoState = null
        BackupJob.status.value = null; BackupJob.finished.value = null
    }

    private fun file(id: String) = File(dir, Quality.HD.fileName(id))
    /** Clips that are on RedGifs only since [kept]. */
    private fun online(ids: List<String>, hd: Boolean = true) {
        for (id in ids) {
            lib.addExtra(Clip(id = id, hd = if (hd) "https://x.example/$id.mp4" else null, sd = null, thumb = null, duration = 3.0, width = 10, height = 10, hasAudio = true, user = "u", created = 1, sources = setOf("Liked"), colIds = setOf("mine")))
            // (What stands in for Android's reader of videos knows a file by its address.)
            ShadowMediaMetadataRetriever.addMetadata(org.robolectric.shadows.util.DataSource.toDataSource(app, lib.fileUri(Quality.HD.fileName(id))), MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO, "yes")
            ShadowMediaMetadataRetriever.addMetadata(org.robolectric.shadows.util.DataSource.toDataSource(app, lib.fileUri(Quality.HD.fileName(id))), MediaMetadataRetriever.METADATA_KEY_DURATION, "3000")
        }
        lib.keepOnline(ids)
        lib.store.deleteOnlineOnly(ids); lib.store.putOnlineOnly(ids.map { OnlineOnlyRow(it, kept) })
    }

    private fun params() = androidx.work.WorkerParameters(java.util.UUID.randomUUID(), androidx.work.Data.EMPTY, emptyList(), androidx.work.WorkerParameters.RuntimeExtras(), 1, 0, { it.run() }, Dispatchers.IO,
        androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor { it.run() }, object : androidx.work.WorkerFactory() { override fun createWorker(c: android.content.Context, name: String, p: androidx.work.WorkerParameters): androidx.work.ListenableWorker? = null }, { _, _, _ -> error("not here") }, { _, _, _ -> error("not here") })
    private fun look() = runBlocking { AutoBackupWorker(app, params()).doWork() }
    /** As [look], once what a look finds to send has gone up. */
    private fun rest() { while (true) { look(); if (BackupJob.current(prefs) == null) return; runBlocking { BackupWorker(app, params()).doWork() } } }
    private fun download() = runBlocking { DownloadWorker(app, params()).doWork() }
    private fun queue() = lib.readQueue().map(QueueLines::id)
    /** Looks at what is to be done, as the app does by itself, and does it, until there is nothing left: what was done, in its order. */
    private fun all(most: Int = 60, each: () -> Unit = {}): List<String> {
        val did = ArrayList<String>()
        while (true) {
            look(); each()
            val job = BackupJob.current(prefs)
            if (job == null && lib.readQueue().isEmpty()) return did
            if (job != null) { did += job.kind.name + if (job.kind == BackupJob.Kind.Cloud) (if (job.list) " list" else "") else ""; runBlocking { BackupWorker(app, params()).doWork() } }
            if (lib.readQueue().isNotEmpty()) { did += "Download ${lib.readQueue().size}"; download() }
            each()
            assertTrue("it never comes to an end: $did", did.size < most)
        }
    }
    /** The clips' files as they went up, by their own names. */
    private fun up() = stand.uploads.mapNotNull { p -> prefs.crypt?.openPath(p.removePrefix("RedGrab/encrypted/"))?.let(CloudLayout::clipAt)?.first }
    private fun restarted() = Library(app).state.value

    @Test fun theyGoToTheCloudAFewAtATimeAndEachOfThemOnce() {
        val ids = (100..229).map { "c$it" }
        online(ids)
        var most = 0
        val did = all { most = maxOf(most, dir.listFiles()!!.count { it.name.endsWith(".mp4") }); assertTrue(state.saved.size <= CloudFill.MOST) }
        assertEquals("$did", listOf("Download 60", "Download 60", "Download 10"), did.filter { it.startsWith("Download") })
        assertEquals(CloudFill.MOST, most)
        for (s in listOf(state, restarted())) {
            assertEquals(ids.toSet(), s.cloudOnly.keys); assertTrue(s.saved.isEmpty() && s.onlineOnly.isEmpty() && s.failures.isEmpty())
            // Their place among the saved ones is where they were kept, not today.
            assertEquals(setOf(kept), ids.map { s.savedAt[it] }.toSet())
        }
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".mp4") || it.name.endsWith(".part") })
        // Fetched once and sent once, and the list there names each.
        assertEquals(ids, fetched.sorted()); assertEquals(ids.map { Quality.HD.fileName(it) }, up().sorted())
        assertEquals(ids.toSet(), state.cloudFiles.values.map { it.clip }.toSet())
        // Another look finds nothing to do, then or later.
        val n = stand.uploads.size
        assertEquals(emptyList<String>(), all()); assertEquals(n, stand.uploads.size); assertEquals(ids.size, fetched.size)
    }

    /** From now on, too: one that is kept on RedGifs only later goes the same way. And one that the cloud has already isn't sent again. */
    @Test fun whatComesLaterGoesTooAndTheCloudHoldsItOnce() {
        online(listOf("aa")); all()
        assertEquals(setOf("aa"), state.cloudOnly.keys)
        online(listOf("bb")); all()
        assertEquals(setOf("aa", "bb"), state.cloudOnly.keys); assertEquals(2, up().size)
        // Backed up before, in another mode, and taken off the phone since to stay on RedGifs only.
        prefs.cloudOnlyMode = false
        online(listOf("cc")); file("cc").writeText("clip cc"); lib.markSaved("cc", Quality.HD); all()
        assertEquals(3, up().size); assertEquals(setOf("cc"), state.saved)
        assertTrue(lib.offload("cc") > 0 || "cc" in state.keptOnline); assertEquals(setOf("cc"), state.keptOnline)
        prefs.cloudOnlyMode = true
        all()
        assertEquals(setOf("aa", "bb", "cc"), state.cloudOnly.keys); assertEquals("sent twice", 3, up().size)
    }

    @Test fun inTheOtherModesNothingIsFetchedAndLeavingTheModeStopsIt() {
        val ids = (100..179).map { "c$it" }
        online(ids)
        prefs.cloudOnlyMode = false
        assertEquals(Keep.Backup, prefs.keep)
        assertTrue(all().none { it.startsWith("Download") }); assertTrue(fetched.isEmpty()); assertEquals(ids.toSet(), state.keptOnline)
        prefs.cloudOnlyMode = true
        look(); assertEquals(60, queue().size)
        // Left meanwhile: what is queued is finished, nothing more is asked for.
        prefs.cloudOnlyMode = false
        download(); assertTrue(all().none { it.startsWith("Download") })
        assertEquals(60, fetched.size); assertEquals(60, state.saved.size); assertEquals(20, state.keptOnline.size)
    }

    @Test fun nothingComesWhileUploadsArePausedOrRedGifsIsSignedOut() {
        prefs.tokenExp = 1; online(listOf("aa", "bb")); rest()
        prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400; prefs.uploadsPaused = true
        look(); assertTrue(queue().isEmpty())
        prefs.uploadsPaused = false; prefs.tokenExp = 1
        look(); assertTrue(queue().isEmpty())
        prefs.token = null
        look(); assertTrue(queue().isEmpty())
        prefs.token = "t"; prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400; prefs.pendingVerification = "x"
        look(); assertTrue(queue().isEmpty())
        prefs.pendingVerification = null
        // Nor while the cloud can't be reached for now.
        AutoUpload.note(prefs) { it.copy(holdUntil = System.currentTimeMillis() + 60_000) }
        look(); assertTrue(queue().isEmpty())
        AutoUpload.note(prefs) { it.copy(holdUntil = 0) }
        // Nor without the room.
        CloudFill.free = Long.MAX_VALUE / 2
        look(); assertTrue(queue().isEmpty())
        CloudFill.free = 0
        look(); assertEquals(listOf("aa", "bb"), queue()); assertTrue(fetched.isEmpty())
    }

    @Test fun aQueueYouPausedStaysAsItIsAndWhatYouTookOutIsLeftAlone() {
        online(listOf("aa", "bb"))
        lib.addExtra(Clip(id = "mine", hd = "https://x.example/mine.mp4", sd = null, thumb = null, duration = 3.0, width = 10, height = 10, hasAudio = true, user = "u", created = 1, sources = setOf("Liked")))
        DownloadWorker.start(app, listOf("mine")); DownloadWorker.stop(app)
        rest()
        assertEquals(listOf("mine"), queue()); assertTrue(state.download().paused)
        // Emptied by you: now they come.
        DownloadWorker.clear(app); look()
        assertEquals(listOf("aa", "bb"), queue())
        // And when those are taken out as well, they aren't put back in: not for hours.
        DownloadWorker.stop(app); DownloadWorker.clear(app)
        repeat(3) { look() }
        assertTrue(queue().isEmpty()); assertTrue(fetched.isEmpty()); assertEquals(setOf("aa", "bb"), state.keptOnline)
        AutoUpload.note(prefs) { it.copy(askedAt = it.askedAt - CloudFill.REST) }
        all()
        assertEquals(setOf("aa", "bb"), state.cloudOnly.keys)
    }

    private fun LibraryState.download() = lib.download.value

    @Test fun overWifiOnlyWhenEitherSettingAsksForIt() {
        prefs.tokenExp = 1; online(listOf("aa")); rest(); prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400
        for ((sync, backup) in listOf(false to false, true to false, false to true)) {
            prefs.syncWifiOnly = sync; prefs.autoBackupWifi = backup; AutoUpload.note(prefs) { it.copy(asked = emptySet()) }
            look()
            assertEquals(listOf("aa"), queue()); assertEquals("sync $sync, backup $backup", sync || backup, prefs.downloadWifiOnly)
            DownloadWorker.stop(app); DownloadWorker.clear(app)
            // (The settings are in the list there: it is due.)
            if (BackupJob.current(prefs) != null) runBlocking { BackupWorker(app, params()).doWork() }
        }
    }

    /** RedGifs no longer has some: what was watched of one is its file now and goes to the cloud, the other stays in the library as removed. */
    @Test fun oneThatIsGoneKeepsWhatWasWatchedOfItAndIsAskedForOnce() {
        online(listOf("aa", "bb", "cc", "dd", "ee"))
        gone = setOf("bb", "cc")
        val video = "watched bb".toByteArray()
        androidx.media3.datasource.cache.CacheDataSource(app.streamCache.cache, androidx.media3.datasource.ByteArrayDataSource(video)).let { s ->
            s.open(androidx.media3.datasource.DataSpec.Builder().setUri("https://x.example/bb.mp4").setKey(StreamCache.key("bb", Quality.HD)).build())
            val b = ByteArray(1024); while (s.read(b, 0, b.size) >= 0) Unit; s.close()
        }
        all()
        assertEquals(setOf("aa", "bb", "dd", "ee"), state.cloudOnly.keys)
        assertEquals(video.size.toLong(), state.size("bb"))
        assertEquals(setOf("cc"), state.dead); assertEquals(setOf("cc"), state.keptOnline)
        assertTrue("it is still in the library, and in its collection", state.clips.any { it.id == "cc" && it.colIds == setOf("mine") })
        assertTrue("it was taken out of its collection on RedGifs", looked.none { it.isEmpty() })
        assertEquals("1 clip · 1 removed", CloudFill.said(state, false, true))
        all(); assertEquals(1, fetched.count { it == "cc" })
    }

    @Test fun oneWithoutAnAddressIsAskedForAtRedGifsAndNeverDroppedInSilence() {
        online(listOf("aa", "bb"), hd = false)
        gone = setOf("bb")
        all()
        assertEquals(setOf("aa"), state.cloudOnly.keys); assertEquals(setOf("bb"), state.dead); assertEquals(listOf("aa"), fetched.toList())
    }

    /** RedGifs has a bad hour: some are noted as failed, and the others are kept for later. */
    @Test fun aBadHourDoesntMarkThemAll() {
        val ids = (100..199).map { "c$it" }
        online(ids)
        gone = ids.toSet()
        rest(); assertEquals(60, queue().size)
        // Nothing was saved, so nobody else notices that the run is over: it calls for the next look itself.
        AutoUpload.dirty = false; download(); assertTrue(AutoUpload.dirty)
        assertTrue(all().none { it.startsWith("Download") })
        assertEquals(60, state.dead.size); assertEquals(40, CloudFill.left(state).size)
        // Hours later it works again: the others go, and what failed waits for you.
        gone = emptySet()
        AutoUpload.note(prefs) { it.copy(askedAt = it.askedAt - CloudFill.REST) }
        all()
        assertEquals(40, state.cloudOnly.size); assertEquals(60, state.keptOnline.size)
        // ("Check again".)
        val again = state.dead.toList(); lib.clearFailures(again); DownloadWorker.start(app, again)
        all(); assertEquals(ids.toSet(), state.cloudOnly.keys); assertTrue(again.all { state.online[it] == true })
    }

    @Test fun oneThatOnceWasToStayOnThePhoneLeavesItWithTheOthers() {
        online(listOf("aa", "bb"))
        lib.setStay(listOf("aa"), Stay.PHONE); lib.setStay(listOf("bb"), Stay.NEVER)
        all()
        assertEquals(setOf("aa"), state.cloudOnly.keys); assertEquals(setOf("bb"), state.keptOnline); assertNull(state.stays["aa"])
    }

    @Test fun nothingIsTakenOffThePhoneToStayOnRedGifsInThatMode() {
        online(listOf("aa")); file("aa").writeText("clip aa"); lib.markSaved("aa", Quality.HD)
        KeepOnline.clear(); KeepOnline.start(app, listOf("aa"))
        assertFalse(KeepOnline.progress.value.running); assertEquals(0, KeepOnline.progress.value.total)
        assertTrue(file("aa").exists()); assertEquals(setOf("aa"), state.saved)
        // Under way in another mode, and the mode changes while RedGifs is asked about the clip: it stays, and so do those after it.
        online(listOf("bb", "cc")); for (id in listOf("bb", "cc")) { file(id).writeText("clip $id"); lib.markSaved(id, Quality.HD) }
        fun ended() { val end = System.nanoTime() + 20_000_000_000; do { Thread.sleep(20) } while (KeepOnline.progress.value.running && System.nanoTime() < end); assertFalse(KeepOnline.progress.value.running) }
        prefs.cloudOnlyMode = false; whenAsked = { prefs.cloudOnlyMode = true }; looked.clear()
        KeepOnline.start(app, listOf("aa", "bb", "cc")); ended()
        assertEquals(1, looked.size); assertEquals(setOf("aa", "bb", "cc"), state.saved); assertTrue(listOf("aa", "bb", "cc").all { file(it).exists() })
        // (Left in that mode, they go as they are meant to.)
        prefs.cloudOnlyMode = false; whenAsked = {}
        KeepOnline.start(app, listOf("aa")); ended()
        assertFalse(file("aa").exists()); assertEquals(setOf("aa"), state.keptOnline); KeepOnline.clear()
    }

    /** Save has nothing to ask about RedGifs there. What was remembered for the other modes is still there with them. */
    @Test fun saveGoesToTheCloudAtOnceWhateverWasRemembered() {
        prefs.saveWhere = SaveWhere.ONLINE; prefs.saveMode = SaveMode.JUST
        val vm = MainViewModel(app)
        fun idle(ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { assertTrue("not in time", System.nanoTime() < end); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) } }
        fun found(id: String) = Clip(id = id, hd = "https://x.example/$id.mp4", sd = null, thumb = null, duration = 3.0, width = 10, height = 10, hasAudio = true, user = "u", created = 1, sources = setOf("Discover"))
        idle { vm.state.value === lib.state.value }
        assertEquals(Keep.Cloud, vm.keep); assertFalse(vm.staysOnline(found("aa")))
        vm.saveOnline(found("aa"))
        assertNull(vm.saveChoice); assertNull(vm.collecting); idle { queue() == listOf("aa") }
        vm.saveOnlineMany(listOf(found("bb"), found("cc")))
        assertNull(vm.saveChoice); assertNull(vm.collecting); idle { queue().toSet() == setOf("aa", "bb", "cc") }
        // Held, it offers the other places; the answer isn't taken for one about RedGifs.
        vm.saveOnline(found("dd"), ask = true)
        assertEquals(listOf(SaveTo.Usual, SaveTo.Both, SaveTo.PhoneOnly), saveOptions(vm.keep, vm.saveChoice!!.clips.any(vm::staysOnline)))
        vm.answerSaveTo(SaveTo.PhoneOnly, remember = false); idle { state.stays["dd"] == Stay.NEVER }
        assertTrue("sorted into collections next", vm.collecting!!.let { it.save && !it.online }); vm.collecting = null
        vm.saveOnline(found("ee"), ask = true); vm.answerSaveTo(SaveTo.Usual, remember = false); vm.collecting = null
        assertEquals(SaveWhere.ONLINE, prefs.saveWhere)
        // Nor is anything offered to leave the phone for RedGifs.
        file("ff").writeText("clip ff"); lib.addExtra(found("ff").copy(colIds = setOf("mine"))); lib.markSaved("ff", Quality.HD); idle { "ff" in vm.state.value.saved }
        vm.offloadAll(); assertNull(vm.offloadAsk)
        // Another mode: as it was remembered.
        vm.setKeep(Keep.Backup)
        assertTrue(vm.staysOnline(found("gg"))); vm.saveOnline(found("gg")); assertTrue(vm.collecting!!.online)
        vm.offloadAll(); assertEquals(listOf("ff"), vm.offloadAsk?.map { it.id })
        // And back: what was about to leave stays, and what was asked for last is no reason to wait.
        AutoUpload.note(prefs) { it.copy(asked = setOf("x"), askedAt = 5) }
        vm.setKeep(Keep.Cloud); assertNull(vm.offloadAsk); assertEquals(emptySet<String>() to 0L, AutoUpload.state(prefs).let { it.asked to it.askedAt })
    }
}
