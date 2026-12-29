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
    /** What the account has liked, the last one first. */
    private var likes = emptyList<String>()
    /** Called once the likes were read. */
    private var whileListed: () -> Unit = {}
    private var whenFetched: (String) -> Unit = {}

    @Before fun setUp() {
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        val at = app.packageManager.resolveContentProvider(PrivateDocs.AUTHORITY, 0)!!
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(PrivateDocs.AUTHORITY, Door(Robolectric.buildContentProvider(PrivateDocs::class.java).create(at).get()).also { it.attachInfo(app, at) })
        stand = Stand()
        BackupJob.connect = { _, folder -> stand.cloud.at(folder) }
        prefs.folderUri = PrivateDocs.TREE
        prefs.cloudRefresh = "R"; prefs.cloudUser = "u1"; prefs.setCloudKeys(ByteArray(80) { it.toByte() })
        prefs.autoBackupDays = 1; prefs.autoBackupFiles = true; prefs.autoBackupWifi = false; prefs.syncWifiOnly = false; prefs.cloudOnlyMode = true
        prefs.token = "t"; prefs.userAgent = "ua"; prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400
        prefs.previewCopies = false
        AutoState.quiet = 0; StayOnPhone.ms = 0; CloudFill.free = 0
        fun answer(c: okhttp3.Interceptor.Chain, code: Int, body: ByteArray) = Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody(null)).build()
        DownloadWorker.clientForTests = OkHttpClient.Builder().addInterceptor { c ->
            val id = c.request().url.encodedPath.removePrefix("/").removeSuffix(".mp4").removeSuffix("-new")
            whenFetched(id); fetched += id
            if (id in gone) answer(c, 404, ByteArray(0)) else answer(c, 200, "clip $id".toByteArray())
        }.build()
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { c ->
            val id = c.request().url.encodedPath.substringAfter("/v2/gifs/", "")
            if (c.request().url.encodedPath == "/v2/feeds/liked") whileListed()
            fun gif(id: String) = """{"id":"$id","duration":3,"width":10,"height":10,"hasAudio":true,"userName":"u","createDate":1,"tags":[],"urls":{"hd":"https://x.example/$id${if (id.startsWith("pic")) ".jpg" else "-new.mp4"}"}${if (id.startsWith("pic")) ""","type":2""" else ""}}"""
            if (c.request().url.encodedPath == "/v2/feeds/liked") return@addInterceptor answer(c, 200, """{"pages":1,"total":${likes.size},"gifs":[${likes.joinToString(",", transform = ::gif)}]}""".toByteArray())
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
        prefs.token = null; prefs.tokenExp = 0; prefs.autoState = null; prefs.pendingVerification = null; prefs.resumeAfterVerify = false; prefs.syncWifiOnly = true; prefs.cloudAdd = true; prefs.includeCollections = true; visitForTests = null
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

    /** [wifi]: Android runs it on Wi-Fi only, and has seen to that. */
    private fun params(wifi: Boolean = false) = androidx.work.WorkerParameters(java.util.UUID.randomUUID(), androidx.work.workDataOf("wifi" to wifi), emptyList(), androidx.work.WorkerParameters.RuntimeExtras(), 1, 0, { it.run() }, Dispatchers.IO,
        androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor { it.run() }, object : androidx.work.WorkerFactory() { override fun createWorker(c: android.content.Context, name: String, p: androidx.work.WorkerParameters): androidx.work.ListenableWorker? = null }, { _, _, _ -> error("not here") }, { _, _, _ -> error("not here") })
    private fun look() = runBlocking { AutoBackupWorker(app, params()).doWork() }
    /** As [look], once what a look finds to send has gone up. */
    private fun rest() { while (true) { look(); if (BackupJob.current(prefs) == null) return; runBlocking { BackupWorker(app, params()).doWork() } } }
    private fun download(wifi: Boolean = false) = runBlocking { DownloadWorker(app, params(wifi)).doWork() }
    /** What is to come by itself, and what you asked for. */
    private fun queue() = prefs.downloadOwn
    private fun mine() = lib.readQueue().map(QueueLines::id)
    /** Looks at what is to be done, as the app does by itself, and does it, until there is nothing left (but for what is paused): what was done, in its order. */
    private fun all(most: Int = 60, each: () -> Unit = {}): List<String> {
        val did = ArrayList<String>()
        while (true) {
            look(); each()
            val job = BackupJob.current(prefs)
            val go = (queue().size + mine().size).takeIf { !lib.download.value.paused } ?: 0
            if (job == null && go == 0) return did
            if (job != null) { did += job.kind.name + if (job.kind == BackupJob.Kind.Cloud) (if (job.list) " list" else "") else ""; runBlocking { BackupWorker(app, params()).doWork() } }
            if (go > 0) { did += "Download ${mine().ifEmpty { queue() }.size}"; download() }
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
        assertEquals("fetched though the cloud had it", listOf("aa", "bb"), fetched.toList())
    }

    @Test fun inTheOtherModesNothingIsFetchedAndLeavingTheModeStopsIt() {
        val ids = (100..179).map { "c$it" }
        online(ids)
        prefs.cloudOnlyMode = false
        assertEquals(Keep.Backup, prefs.keep)
        assertTrue(all().none { it.startsWith("Download") }); assertTrue(fetched.isEmpty()); assertEquals(ids.toSet(), state.keptOnline)
        prefs.cloudOnlyMode = true
        look(); assertEquals(60, queue().size)
        // Left while the third is on its way: that one is finished, and nothing after it.
        whenFetched = { if (it == ids[2]) prefs.cloudOnlyMode = false }
        download(); assertTrue(queue().isEmpty()); assertTrue(all().none { it.startsWith("Download") })
        assertEquals(ids.take(3), fetched.toList()); assertEquals(ids.take(3).toSet(), state.saved); assertEquals(77, state.keptOnline.size)
        // Back in it, they go on at once.
        prefs.cloudOnlyMode = true
        rest(); assertEquals(60, queue().size); assertEquals(17, state.keptOnline.size - 60)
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
        known("mine")
        DownloadWorker.start(app, listOf("mine")); DownloadWorker.stop(app)
        rest()
        assertEquals(listOf("mine"), mine()); assertTrue(queue().isEmpty()); assertTrue(lib.download.value.paused)
        // Emptied by you: now they come.
        DownloadWorker.clear(app); look()
        assertEquals(listOf("aa", "bb"), queue())
        // And when those are taken out as well, they aren't put back in: not for hours.
        whenFetched = { DownloadWorker.stop(app); throw kotlinx.coroutines.CancellationException("stopped") }
        runCatching { download() }; whenFetched = {}
        assertEquals(listOf("aa", "bb"), queue()); assertTrue(lib.download.value.paused)
        DownloadWorker.clear(app); assertTrue(queue().isEmpty())
        repeat(3) { look() }
        assertTrue(queue().isEmpty()); assertTrue(fetched.isEmpty()); assertEquals(setOf("aa", "bb"), state.keptOnline)
        AutoUpload.note(prefs) { it.copy(askedAt = it.askedAt - CloudFill.REST) }
        all()
        assertEquals(setOf("aa", "bb"), state.cloudOnly.keys)
    }

    @Test fun overWifiOnlyWhenEitherSettingAsksForIt() {
        prefs.tokenExp = 1; online(listOf("aa")); rest(); prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400
        for ((sync, backup) in listOf(false to false, true to false, false to true)) {
            prefs.syncWifiOnly = sync; prefs.autoBackupWifi = backup; AutoUpload.note(prefs) { it.copy(asked = emptySet()) }
            look()
            assertEquals(listOf("aa"), queue()); assertEquals("sync $sync, backup $backup", sync || backup, waitsForWifi())
            DownloadWorker.stop(app); assertTrue(queue().isEmpty())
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
        assertEquals("1 clip · 1 removed", CloudFill.said(state))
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
        val again = state.dead.toList(); lib.clearFailures(again); DownloadWorker.start(app, again); assertEquals(60, mine().size)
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

    /** What you like on RedGifs goes there by itself, with the switch: what comes with a sync, once each, and nothing that was liked and not saved before. */
    @Test fun newLikesGoToTheCloudByThemselves() {
        // (Beside the main thread, which it needs now and then.)
        fun sync() {
            var end: Result<Unit>? = null; val by = System.nanoTime() + 20_000_000_000
            Thread { end = runBlocking { runCatching { lib.refresh(asked = true).getOrThrow() } } }.start()
            while (end == null) { assertTrue("the sync doesn't end: ${AppLog.read().takeLast(600)}", System.nanoTime() < by); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }
            end!!.getOrThrow()
        }
        fun plain(id: String) = plays(id)
        prefs.includeCollections = false; likes = listOf("aa", "bb"); sync(); assertEquals(setOf("aa", "bb"), state.clips.map { it.id }.toSet())
        assertEquals("not those from before", emptySet<String>(), state.keptOnline); all(); assertEquals(emptyList<String>(), up())
        likes = listOf("cc", "pic", "aa", "bb"); listOf("cc", "dd", "ee").forEach(::plain); sync()
        assertEquals("a picture is there to be saved", setOf("cc"), state.keptOnline); assertTrue("pic" in state.clips.map { it.id })
        all(); assertEquals(listOf("cc-hd.mp4"), up()); assertEquals(setOf("cc"), state.cloudOnly.keys)
        // It is still a like: known by its link, so that it can be asked about.
        assertTrue(state.clips.first { it.id == "cc" }.liked); sync(); all(); assertEquals(1, up().size)
        // Off: they are there to be saved, as in the other modes, and what is on RedGifs only stays there.
        prefs.cloudAdd = false; likes = listOf("dd") + likes; sync(); assertEquals(emptySet<String>(), state.keptOnline)
        lib.keepOnline(listOf("dd")); all(); assertEquals(setOf("dd"), state.keptOnline); assertEquals(1, up().size)
        // On again: they go. In another mode a like is only a like.
        prefs.cloudAdd = true; all(); assertEquals(listOf("cc-hd.mp4", "dd-hd.mp4"), up())
        // One that comes while the cloud is signed out goes there afterwards.
        listOf("ff", "gg").forEach(::plain); prefs.cloudRefresh = null; likes = listOf("ff") + likes; sync(); assertEquals(emptySet<String>(), state.keptOnline)
        prefs.cloudRefresh = "R"; sync(); assertEquals(setOf("ff"), state.keptOnline); all(); assertEquals("ff-hd.mp4", up().last()); assertEquals(3, up().size)
        // RedGifs once named a part of them only: the others aren't new when they are back.
        val every = likes; likes = likes.take(1); sync(); likes = listOf("gg") + every; sync(); assertEquals(setOf("gg"), state.keptOnline); all(); assertEquals(4, up().size)
        // Deleted here, and taken from your likes, while a sync runs that had read them before.
        whileListed = { lib.noteUnliked(setOf("bb")); lib.forgetUnlisted(setOf("bb")) }; sync(); whileListed = {}; assertEquals(emptySet<String>(), state.keptOnline)
        // Another account's likes: none is known, so none is new.
        likes = listOf("hh", "ii"); listOf("hh", "ii").forEach(::plain); sync(); assertEquals(emptySet<String>(), state.keptOnline); all(); assertEquals(4, up().size)
        prefs.cloudOnlyMode = false; likes = listOf("ee") + likes; sync(); assertEquals(emptySet<String>(), state.keptOnline); assertFalse("ee" in state.saved)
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
        assertNull(vm.saveChoice); assertNull(vm.collecting); idle { mine() == listOf("aa") }
        vm.saveOnlineMany(listOf(found("bb"), found("cc")))
        assertNull(vm.saveChoice); assertNull(vm.collecting); idle { mine().toSet() == setOf("aa", "bb", "cc") }
        // Held, it offers the other places; the answer isn't taken for one about RedGifs.
        vm.saveOnline(found("dd"), ask = true)
        assertEquals(listOf(SaveTo.Usual, SaveTo.Both, SaveTo.PhoneOnly), saveOptions(vm.keep, vm.saveChoice!!.clips.any(vm::staysOnline)))
        vm.answerSaveTo(SaveTo.PhoneOnly, remember = false)
        assertTrue("sorted into collections next", vm.collecting!!.let { it.save && !it.online && it.place == SaveTo.PhoneOnly })
        // It counts once the clip is saved: not when that sheet is closed again.
        assertNull(state.stays["dd"]); vm.saveOnline(found("dd"), to = emptySet(), place = vm.collecting!!.place); idle { state.stays["dd"] == Stay.NEVER && "dd" in mine() }; assertNull(vm.collecting)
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

    // ---- beside what you ask for ----

    private fun waitsForWifi() = androidx.work.WorkManager.getInstance(app).getWorkInfosForUniqueWork("download").get().filter { !it.state.isFinished }
        // (The one that follows the run that has just ended, or else the only one.)
        .let { l -> l.singleOrNull { it.state == androidx.work.WorkInfo.State.BLOCKED } ?: l.single() }.constraints.requiredNetworkType == androidx.work.NetworkType.UNMETERED
    private fun plain(id: String) = Clip(id = id, hd = "https://x.example/$id.mp4", sd = null, thumb = null, duration = 3.0, width = 10, height = 10, hasAudio = true, user = "u", created = 1, sources = setOf("Liked"), colIds = setOf("mine"))
    private fun plays(id: String) {
        val at = org.robolectric.shadows.util.DataSource.toDataSource(app, lib.fileUri(Quality.HD.fileName(id)))
        ShadowMediaMetadataRetriever.addMetadata(at, MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO, "yes"); ShadowMediaMetadataRetriever.addMetadata(at, MediaMetadataRetriever.METADATA_KEY_DURATION, "3000")
    }
    /** In the library and saved nowhere. */
    private fun known(vararg ids: String) = ids.forEach { lib.addExtra(plain(it)); plays(it) }
    /** Sends the list there without RedGifs, so that the next look has only the clips on RedGifs to see to. */
    private fun quiet() { val exp = prefs.tokenExp; prefs.tokenExp = 1; rest(); prefs.tokenExp = exp }
    /** The clips "c100" to "c179", on their way: the first 60 of them are queued. */
    private fun batch(wifi: Boolean = false): List<String> {
        val ids = (100..179).map { "c$it" }
        online(ids); quiet(); prefs.syncWifiOnly = wifi; prefs.autoBackupWifi = wifi; rest()
        assertEquals(60, queue().size); assertEquals(wifi, waitsForWifi())
        return ids
    }
    /** The phone is online over a connection that costs data ([wifi] null: it is offline). */
    private fun net(wifi: Boolean?) {
        val m = app.getSystemService(android.net.ConnectivityManager::class.java); val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        if (wifi != null) for (c in listOfNotNull(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET, android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED, android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED.takeIf { wifi }))
            org.robolectric.Shadows.shadowOf(caps).addCapability(c)
        org.robolectric.Shadows.shadowOf(m).setNetworkCapabilities(m.activeNetwork, caps)
    }
    private fun cut(): Nothing { net(null); throw java.net.UnknownHostException("no net") }
    /** Android runs what it has queued. */
    private fun goOn() = download(waitsForWifi())
    /** What Settings says of them. */
    private fun said(onWifi: Boolean = true) = CloudFill.said(state, CloudFill.holds(lib, onWifi))
    /** The run is paused by you while it fetches [id]. */
    private fun pauseAt(id: String) { whenFetched = { if (it == id) { DownloadWorker.stop(app); throw kotlinx.coroutines.CancellationException("stopped") } }; runCatching { download() }; whenFetched = {} }
    private fun hoursPass(h: Int) = AutoUpload.note(prefs) { it.copy(askedAt = it.askedAt - h * 3_600_000L) }
    /** RedGifs doesn't accept the token [of] (null: any). */
    private fun refuses(of: String? = null) {
        val ok = redGifsClientForTests!!
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { c ->
            if (of == null || c.request().header("Authorization") == "Bearer $of") Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(401).message("x").body("{}".toResponseBody(null)).build()
            else ok.newCall(c.request()).execute() }.build()
    }

    @Test fun whatWaitsForWifiNeverGoesWithWhatYouAskForOverAnyConnection() {
        batch(wifi = true); known("mine"); net(false)
        DownloadWorker.start(app, listOf("mine"))
        assertEquals(listOf("mine"), mine()); assertFalse(waitsForWifi())
        // The connection drops for a moment while yours is fetched.
        var off = true; whenFetched = { if (off) cut() }
        assertEquals(androidx.work.ListenableWorker.Result.retry(), goOn())
        assertEquals(listOf("mine"), mine()); assertFalse(prefs.downloadWifiOnly)
        off = false; net(false); goOn()
        assertEquals(listOf("mine"), fetched.toList())
        // Then they wait for Wi-Fi again.
        rest(); assertEquals("all but the place yours has here until it has gone up", 59, queue().size); assertTrue(waitsForWifi()); assertEquals(1, fetched.size)
        assertEquals("80 clips · waiting for Wi-Fi", said(onWifi = false))
        assertFalse("nothing says so in the library: nobody asked for them", lib.download.value.waiting)
    }

    /** The same for what you queued yourself: several clips on Wi-Fi only, and one over any connection. */
    @Test fun aQueueForWifiStaysOneWhenTheConnectionDrops() {
        prefs.cloudOnlyMode = false; val many = (1..5).map { "many$it" }; known("mine", *many.toTypedArray()); net(false)
        DownloadWorker.start(app, many, wifiOnly = true); DownloadWorker.start(app, listOf("mine"))
        var off = true; whenFetched = { if (off) cut() }
        goOn(); assertEquals(listOf("mine"), mine()); assertEquals(many, prefs.downloadNextWifi); assertFalse(prefs.downloadWifiOnly)
        // Paused as well, and as the app starts again.
        DownloadWorker.stop(app); assertEquals(6, lib.download.value.left); assertEquals(6, Library(app).download.value.left)
        assertEquals(many, prefs.downloadNextWifi)
        DownloadWorker.resume(app); off = false; net(false); goOn()
        assertEquals(listOf("mine"), fetched.toList()); assertEquals(many, mine()); assertTrue(prefs.downloadWifiOnly)
        // They are on their way, you save another and leave the Wi-Fi: that one doesn't wait for it.
        known("next"); net(true); whenFetched = { if (it == many[1]) { DownloadWorker.start(app, listOf("next")); cut() } }
        download(wifi = true)
        assertEquals(listOf("next"), mine()); assertFalse(prefs.downloadWifiOnly); assertEquals(many.drop(1), prefs.downloadNextWifi.map(QueueLines::id))
    }

    /** RedGifs asks for its human check, and you pass it on mobile data. */
    @Test fun afterTheHumanCheckWhatWaitedForWifiStillDoes() {
        batch(wifi = true); whenAsked = {}; net(true)
        whenFetched = { throw VerificationRequiredException("s") }
        download(wifi = true)
        assertEquals("s", prefs.pendingVerification); assertTrue(queue().isEmpty()); assertFalse(prefs.resumeAfterVerify)
        assertTrue(lib.download.value.let { it.problem && it.left == 60 })
        assertEquals("80 clips · RedGifs wants a human check", said())
        repeat(2) { look() }; assertTrue(queue().isEmpty())
        whenFetched = {}; net(false); AutoUpload.dirty = false; DownloadWorker.checked(app)
        assertTrue("nobody looks", AutoUpload.dirty); assertEquals(DownloadProgress(), lib.download.value)
        look(); assertEquals(60, queue().size); assertTrue(waitsForWifi())
        // And what you queued yourself.
        known("one", "two"); DownloadWorker.start(app, listOf("one", "two"), wifiOnly = true)
        whenFetched = { throw VerificationRequiredException("s") }; download(wifi = true); assertTrue(prefs.resumeAfterVerify)
        DownloadWorker.checked(app); assertEquals(listOf("one", "two"), mine()); assertTrue(waitsForWifi())
    }

    @Test fun afterARestartItGoesOnByItselfAndOffersNothingToResume() {
        batch(wifi = true)
        assertEquals(DownloadProgress(), Library(app).download.value)
        // Android still has the run it queued; it takes up what was left.
        net(true); goOn(); assertEquals(60, fetched.size); assertEquals(60, state.saved.size)
        // Without that Wi-Fi the run does nothing, whoever started it.
        all(); fetched.clear(); online((200..279).map { "c$it" }); look(); net(false)
        val n = queue().size; assertTrue(n > 0)
        download(); assertTrue(fetched.isEmpty()); look(); assertTrue(waitsForWifi())
    }

    @Test fun whatYouSaveComesNextAndTheRestFollows() {
        val ids = batch(); known("mine", "more")
        // While it runs.
        whenFetched = { if (it == ids[1]) DownloadWorker.start(app, listOf("mine")) }
        download(); assertEquals(ids.take(2), fetched.toList()); assertEquals(listOf("mine"), mine()); assertTrue(queue().isEmpty())
        look(); assertTrue("nothing beside yours", queue().isEmpty())
        whenFetched = {}; download(); assertEquals("mine", fetched.last()); assertEquals("Saved 1 clips.", lib.download.value.message)
        rest(); assertEquals(ids.drop(2).take(57), queue().take(57))
        // While it waits.
        DownloadWorker.start(app, listOf("more"), wifiOnly = true); assertEquals(listOf("more"), mine()); assertTrue(queue().isEmpty())
        all(most = 90)
        assertEquals((ids + "mine" + "more").toSet(), state.cloudOnly.keys); assertEquals(82, fetched.size); assertEquals(82, fetched.toSet().size)
    }

    @Test fun oneYouSaveDuringARunDoesntWaitForWifiWithIt() {
        val ids = batch(wifi = true); known("mine"); net(true)
        whenFetched = { if (it == ids[2]) { DownloadWorker.start(app, listOf("mine")); cut() } }
        download(wifi = true)
        assertEquals(listOf("mine"), mine()); assertFalse(waitsForWifi()); assertTrue(queue().isEmpty())
        // Stopped by Android before the clip itself noticed: the same.
        whenFetched = {}; net(false); goOn(); rest(); assertTrue(waitsForWifi())
        known("other"); whenFetched = { DownloadWorker.start(app, listOf("other")); throw kotlinx.coroutines.CancellationException("the Wi-Fi is gone") }
        runCatching { download(wifi = true) }
        assertEquals(listOf("other"), mine()); assertFalse(waitsForWifi()); assertFalse(prefs.downloadOwnPaused)
    }

    @Test fun whatYouPausedStaysPausedUntilYouResumeIt() {
        val ids = batch(); known("mine")
        whenFetched = { if (it == ids[1]) { DownloadWorker.stop(app); throw kotlinx.coroutines.CancellationException("stopped") } }
        runCatching { download() }; whenFetched = {}; fetched.clear()
        assertEquals("Paused. 1 saved, 59 left.", lib.download.value.message)
        all(); assertEquals(59, queue().size); assertEquals("79 clips · the download is paused", said())
        // You save one: it alone.
        DownloadWorker.start(app, listOf("mine")); download(); repeat(3) { look() }
        assertEquals(listOf("mine"), fetched.toList()); assertEquals(59, queue().size)
        for (d in listOf(lib.download.value, Library(app).download.value)) assertTrue("$d", d.paused && d.left == 59)
        assertTrue(DownloadWorker.resume(app)); assertEquals(DownloadProgress(), lib.download.value)
        all(); assertEquals((ids + "mine").toSet(), state.cloudOnly.keys); assertEquals(80, fetched.size)
        // Paused, and the mode is left (what Settings does then): there is nothing to resume, and nothing says so.
        online(listOf("late")); rest(); assertEquals(listOf("late"), queue())
        whenFetched = { DownloadWorker.stop(app); throw kotlinx.coroutines.CancellationException("stopped") }
        runCatching { download() }; assertTrue(lib.download.value.paused)
        prefs.cloudOnlyMode = false; DownloadWorker.letGo(lib)
        assertEquals(DownloadProgress(), lib.download.value); assertTrue(queue().isEmpty()); assertFalse(DownloadWorker.resume(app))
    }

    @Test fun pausingUploadsStopsItToo() {
        val ids = batch()
        prefs.uploadsPaused = true
        assertEquals("80 clips · uploads are paused", said())
        download(); assertTrue(fetched.isEmpty()); assertTrue(queue().isEmpty())
        // Paused while it runs: after the clip that is on its way.
        prefs.uploadsPaused = false; look(); assertEquals(60, queue().size)
        whenFetched = { prefs.uploadsPaused = true }; download(); assertEquals(ids.take(1), fetched.toList())
        whenFetched = {}; prefs.uploadsPaused = false; look(); assertEquals(59, queue().size)
    }

    /** The RedGifs session ends in the middle and can't be renewed out of sight. */
    @Test fun afterSigningInAgainItGoesOnByItself() {
        val ids = (100..104).map { "c$it" }; online(ids); quiet(); look()
        visitForTests = { null }
        whenFetched = { if (it == ids[2]) throw AuthException() }
        download()
        assertEquals("RedGifs session expired. Sign in again.", lib.download.value.message); assertEquals(0, lib.download.value.left); assertTrue(queue().isEmpty())
        // With that session nothing is tried again, now or later.
        AutoUpload.note(prefs) { it.copy(askedAt = 0) }; all(); assertEquals(2, fetched.size); assertTrue(queue().isEmpty())
        assertEquals("3 clips · sign in to RedGifs first", said())
        // A new one calls for the look, and it goes on where it was.
        whenFetched = {}; visitForTests = { "t2" }; AutoUpload.dirty = false; SessionRenewer.forget()
        assertTrue(runBlocking { SessionRenewer.renew(app, asked = true) }); assertTrue("nobody looks", AutoUpload.dirty)
        prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400
        all(); assertEquals(ids.toSet(), state.cloudOnly.keys); assertEquals(ids, fetched.sorted())
    }

    /** RedGifs refuses one clip while the session is good: that clip failed, and the others go on. */
    @Test fun aClipThatIsRefusedDoesntEndTheRun() {
        online(listOf("aa", "bb", "cc")); quiet(); look()
        visitForTests = { null }; whenFetched = { if (it == "aa") throw AuthException(403) }
        redGifsClientForTests = OkHttpClient.Builder().addInterceptor { c -> Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("x").body("{}".toResponseBody(null)).build() }.build()
        all()
        assertEquals(setOf("aa"), state.failed); assertEquals(setOf("bb", "cc"), state.cloudOnly.keys)
        assertEquals("1 clip · 1 failed", CloudFill.said(state))
    }

    /** What is synced comes with a sync, or once you ask: never because a run of the app's own list ended. */
    @Test fun aRunOfItsOwnQueuesNothingOfYours() {
        known("w1", "w2"); lib.setWatched("mine", true); net(true)
        DownloadWorker.start(app, listOf("w1", "w2")); DownloadWorker.stop(app); DownloadWorker.clear(app)
        val ids = (100..104).map { "c$it" }; online(ids); lib.markFailed("w1", "x"); quiet(); look(); assertEquals(ids, queue())
        // Mobile data is turned off as it runs over it.
        net(false); whenFetched = { if (it == ids[1]) prefs.syncWifiOnly = true }
        download(); assertEquals(ids.take(2), fetched.toList()); assertTrue(mine().isEmpty()); assertEquals(1, state.failures.getValue("w1").attempts)
        // Switched to be synced while one works: that asks for them, and they come next.
        whenFetched = {}; prefs.syncWifiOnly = false; rest(); assertTrue(queue().isNotEmpty())
        whenFetched = { DownloadWorker.start(app, lib.pendingWatched()) }; download(); assertEquals(listOf("w1", "w2"), mine())
    }

    /** One you save over mobile data doesn't bring the clips of a synced collection over it. */
    @Test fun whatIsSyncedWaitsForWifiWhateverRanBefore() {
        prefs.cloudOnlyMode = false; known("w1", "w2", "x"); lib.setWatched("mine", true); prefs.syncWifiOnly = true; net(false)
        DownloadWorker.start(app, listOf("x")); download(); assertEquals(listOf("x"), fetched.toList())
        assertEquals(listOf("w1", "w2"), mine()); assertTrue(waitsForWifi())
    }

    /** The list waited for Wi-Fi all day: the hours of rest are counted from when it was taken out, or went wrong. */
    @Test fun theRestBeginsWhenTheRunEnds() {
        val ids = batch(); pauseAt(ids[1]); assertEquals(59, queue().size); hoursPass(7)
        DownloadWorker.clear(app); repeat(2) { look() }; assertTrue(queue().isEmpty()); assertEquals("79 clips · tried again later", said())
        hoursPass(6); rest(); assertEquals("all but the place of the one that is here", 59, queue().size)
        // A bad hour at RedGifs.
        val next = queue().toSet(); hoursPass(7); gone = ids.toSet(); download(); repeat(2) { look() }
        assertTrue(queue().isEmpty()); assertEquals(next, state.dead)
    }

    /** RedGifs says that it is asked too much: it isn't asked on, and no clip is marked for it. */
    @Test fun whenRedGifsIsAskedTooMuchTheRunStops() {
        online(listOf("aa", "bb", "cc")); quiet(); look(); assertEquals(3, queue().size)
        var asked = 0; whenFetched = { asked++; throw HttpException(429, "too much") }; download()
        assertEquals("one clip, tried three times", 3, asked); assertTrue(state.failures.isEmpty()); assertEquals(DownloadProgress(), lib.download.value)
        repeat(2) { look() }; assertTrue(queue().isEmpty()); assertEquals("3 clips · tried again later", said())
    }

    /** Your queue stands over something else: the human check has nothing to do with its card, which is the way to go on with it. */
    @Test fun theHumanCheckLeavesTheCardOfYourQueue() {
        prefs.cloudOnlyMode = false; net(true); full("one", "two")
        val card = lib.download.value; assertTrue("$card", card.problem && card.left == 2)
        prefs.pendingVerification = "s"; DownloadWorker.checked(app)
        assertEquals(card, lib.download.value); assertEquals(listOf("one", "two"), mine())
    }
    /** The phone is full as these are saved. */
    private fun full(vararg ids: String) { known(*ids); DownloadWorker.start(app, ids.toList()); whenFetched = { throw java.io.IOException("ENOSPC (No space left on device)") }; download(); whenFetched = {} }

    @Test fun settingsSaysSoWhenTheyDontGo() {
        val ids = batch(); net(true); assertEquals("80 clips · go to the cloud by themselves", said())
        download(); assertEquals("20 clips · go to the cloud by themselves", said())
        // Your own queue stands, and its card was closed.
        full("one", "two"); assertEquals("20 clips · the download is paused", said())
        lib.updateDownload { DownloadProgress() }; rest(); assertTrue(queue().isEmpty()); assertEquals(2, mine().size); assertEquals(20, state.keptOnline.size); assertEquals("20 clips · the download is paused", said())
        // While it waits it goes on by itself, and so do they.
        assertTrue(DownloadWorker.resume(app)); assertEquals("20 clips · go to the cloud by themselves", said()); DownloadWorker.stop(app); DownloadWorker.clear(app)
        // The phone has no room for them.
        CloudFill.free = Long.MAX_VALUE / 2; look(); assertTrue(queue().isEmpty()); assertEquals("20 clips · not enough free space on the phone", said()); CloudFill.free = 0
        // The cloud can't be reached.
        AutoUpload.note(prefs) { it.gaveUp(System.currentTimeMillis()) }; look(); assertTrue(queue().isEmpty()); assertEquals("20 clips · tried again later", said())
        AutoUpload.note(prefs) { it.copy(holdUntil = 0) }; assertEquals("20 clips · go to the cloud by themselves", said())
        all(); assertEquals(ids.toSet(), state.cloudOnly.keys); assertEquals("0 clips", said())
    }

    /** You sign in while the app is still trying to renew the session that ran out: the new one isn't the one RedGifs refused. */
    @Test fun theSessionThatWasRefusedIsTheOneThatIsRemembered() {
        online(listOf("aa", "bb"), hd = false); quiet(); look(); SessionRenewer.forget()
        refuses(of = "t"); visitForTests = { prefs.token = "t2"; null }
        download(); assertTrue(fetched.isEmpty())
        look(); assertEquals(listOf("aa", "bb"), queue()); assertEquals("2 clips · go to the cloud by themselves", said())
        // Renewed out of sight, and the new one is refused as well: that is the end of it.
        refuses(); visitForTests = { "t3" }; SessionRenewer.forget(); download()
        assertEquals("t3", prefs.token); repeat(2) { look() }; assertTrue(queue().isEmpty()); assertEquals("2 clips · sign in to RedGifs first", said())
    }

    /** RedGifs refused a session for a while only: accepted again at your request, it counts, though it is the same one. */
    @Test fun aSessionThatIsAcceptedAgainCounts() {
        online(listOf("aa", "bb"), hd = false); quiet(); look(); SessionRenewer.forget()
        val works = redGifsClientForTests; refuses(); visitForTests = { null }; download(); look(); assertTrue(queue().isEmpty()); assertEquals("2 clips · sign in to RedGifs first", said())
        redGifsClientForTests = works; visitForTests = { "t" }
        fun renew(asked: Boolean) { SessionRenewer.forget(); assertTrue(runBlocking { SessionRenewer.renew(app, asked) }); prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400; look() }
        // (Renewed without being asked for, each refusal would bring the next try.)
        renew(asked = false); assertTrue(queue().isEmpty())
        renew(asked = true); assertEquals(listOf("aa", "bb"), queue())
    }

    /** One saved without a connection and taken out again leaves its run with Android: that one doesn't fetch what you paused. */
    @Test fun aRunWithoutAQueueLeavesWhatYouPaused() {
        val ids = batch(); pauseAt(ids[1]); fetched.clear(); known("mine"); net(null)
        DownloadWorker.start(app, listOf("mine")); lib.setQueue(emptyList()); lib.markFailed("mine", Library.SKIPPED, dead = true)
        net(true); goOn()
        assertTrue(fetched.isEmpty()); assertTrue(prefs.downloadOwnPaused); assertEquals(ids.drop(1).take(59), queue()); assertTrue(lib.download.value.let { it.paused && it.left == 59 })
        assertTrue(DownloadWorker.resume(app)); all(); assertEquals(ids.toSet(), state.cloudOnly.keys)
    }

    /** "Clear all" among the clips that wait to be saved, while the app's own run works: that isn't about these. */
    @Test fun whatYouSetAsideIsntTheAppsOwnList() {
        val ids = batch()
        whenFetched = { if (it == ids[1]) { DownloadWorker.stop(app); DownloadWorker.clear(app); throw kotlinx.coroutines.CancellationException("stopped") } }
        runCatching { download() }; whenFetched = {}; assertTrue(queue().isEmpty()); assertEquals(DownloadProgress(), lib.download.value)
        rest(); assertEquals("all but the place of the one that is here", 59, queue().size)
    }

    @Test fun whatYourOwnRunSaidIsStillThereAfterwards() {
        online((100..104).map { "c$it" }); quiet(); known("one", "two"); net(true); whenFetched = { if (it == "two") throw HlsSaver.Unsupported("x") }
        DownloadWorker.start(app, listOf("one", "two")); download(); whenFetched = {}
        val card = lib.download.value; assertEquals("Saved 1 clips, 1 failed. Open the Failed filter to see why and retry.", card.message)
        // Through a run that loses its connection, and the one that follows.
        rest(); assertEquals(5, queue().size); whenFetched = { cut() }; assertEquals(androidx.work.ListenableWorker.Result.retry(), download()); assertEquals(card, lib.download.value)
        whenFetched = {}; net(true); download(); assertEquals(6, state.saved.size + state.cloudOnly.size); assertEquals(card, lib.download.value)
        // Not what is over: signed in again, nothing says that the session has expired.
        lib.updateDownload { DownloadProgress() }; online(listOf("late")); rest(); visitForTests = { null }; whenFetched = { throw AuthException() }; download(); whenFetched = {}
        assertTrue(lib.download.value.problem); prefs.token = "t2"; look(); assertEquals(listOf("late"), queue()); download(); assertEquals(DownloadProgress(), lib.download.value)
    }

    /** You ask for the very clip that is on its way: it is saved, and nothing more is said. A run that could save nothing still says so. */
    @Test fun askingForTheOneOnItsWaySaysNothing() {
        val ids = batch(); net(true); whenFetched = { if (it == ids[1]) DownloadWorker.start(app, listOf(ids[1])) }
        download(); whenFetched = {}; assertTrue(ids[1] in state.saved); assertEquals(listOf(ids[1]), mine()); goOn()
        assertTrue(mine().isEmpty()); assertEquals(DownloadProgress(), lib.download.value); assertEquals(2, fetched.size)
        lib.addExtra(plain("none").copy(hd = null)); DownloadWorker.start(app, listOf("none")); download(); assertEquals("Saved 0 clips.", lib.download.value.message)
    }

    // ---- clips that go, or are there already ----

    @Test fun oneYouDeleteWhileTheyComeStaysDeleted() {
        val ids = (100..104).map { "c$it" }; online(ids); quiet(); look()
        // The last one before its turn; and the second while it is being fetched.
        whenFetched = { if (it == ids[0]) lib.finishDelete(listOf(ids[4])); if (it == ids[1]) lib.finishDelete(listOf(ids[1])) }
        download(); all()
        assertEquals(ids.take(4), fetched.toList()); assertEquals(setOf(ids[0], ids[2], ids[3]), state.cloudOnly.keys)
        assertEquals(listOf(ids[0], ids[2], ids[3]).map { Quality.HD.fileName(it) }, up().sorted())
        for (id in listOf(ids[1], ids[4])) { assertFalse(file(id).exists()); assertTrue(state.clips.none { it.id == id }); assertFalse(id in state.saved || id in state.failures) }
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") }); assertTrue(restarted().saved.isEmpty())
        // The same for what you queued yourself.
        known("one", "two"); DownloadWorker.start(app, listOf("one", "two")); whenFetched = { lib.finishDelete(listOf("two")) }
        fetched.clear(); download(); assertEquals(listOf("one"), fetched.toList())
        // And for one whose download ends while it is being deleted, after its files were looked for.
        known("late"); assertTrue(lib.markFetched(state.clips.first { it.id == "late" }, Quality.HD)); assertTrue("late" in state.saved)
        lib.finishDelete(listOf("late")); file("late").writeText("x"); assertFalse(lib.markFetched(plain("late"), Quality.HD)); assertFalse(file("late").exists())
        // Deleted, and that taken back while it was on its way: it is there, and saved.
        known("back"); val back = state.clips.first { it.id == "back" }; lib.setAside(listOf("back")); file("back").writeText("clip back")
        assertTrue(lib.markFetched(back, Quality.HD)); assertTrue(state.clips.none { it.id == "back" }); lib.unhide(listOf("back"))
        assertTrue("back" in state.saved && state.clips.count { it.id == "back" } == 1); assertEquals(back, state.clips.first { it.id == "back" })
        // Deleted for good, and saved again later: a new one.
        lib.finishDelete(listOf("back")); assertFalse(file("back").exists()); known("back"); assertTrue(lib.markFetched(back, Quality.HD)); assertTrue("back" in state.saved)
    }

    /** Taken out of its last list on RedGifs (by you, or a sync finds it gone from there): one whose file is on its way stays, as a saved one does; one whose turn was yet to come leaves. */
    @Test fun oneThatLeavesYourListsIsListedOrNotThere() {
        val ids = (100..104).map { "c$it" }; online(ids)
        // As a sync has them: listed from your account.
        synchronized(lib.lock) { lib.raw = lib.extras.filter { it.id in ids }.map { it.copy(sources = setOf("mine"), colIds = setOf("mine")) }; lib.extras = lib.extras.filter { it.id !in ids }; val c = lib.compose(); lib._state.value = state.copy(clips = c, collections = listOf(RgCollection("mine", "mine", 5))) }
        quiet(); look(); assertEquals(5, queue().size)
        fun out(id: String) { lib.noteOutOfCollection(listOf(id), RgCollection("mine", "mine")); lib.forgetUnlisted(listOf(id)); assertTrue(state.clips.none { it.id == id }) }
        whenFetched = { if (it == ids[1]) { out(ids[1]); out(ids[4]) } }
        download(); all()
        assertEquals(ids.take(4), fetched.toList()); assertEquals(ids.take(4).toSet(), state.cloudOnly.keys)
        for (s in listOf(state, restarted())) assertEquals(setOf(Clip.UNLIKED), s.clips.single { it.id == ids[1] }.sources)
        assertFalse(file(ids[4]).exists()); assertFalse(Quality.HD.fileName(ids[4]) in up())
        // One you asked to save yourself is saved all the same.
        synchronized(lib.lock) { lib.raw = lib.raw + plain("mine").copy(sources = setOf("mine")); val c = lib.compose(); lib._state.value = state.copy(clips = c) }; plays("mine"); plays("first"); known("first")
        whenFetched = { if (it == "first") out("mine") }; DownloadWorker.start(app, listOf("first", "mine")); download()
        assertTrue("mine" in state.saved && state.clips.any { it.id == "mine" })
    }

    /** Backed up, then taken off the phone to stay on RedGifs, which has made its file anew since. */
    @Test fun oneTheCloudHasFromBeforeIsNeitherFetchedNorThereTwice() {
        prefs.cloudOnlyMode = false
        online(listOf("aa", "bb", "cc"))
        for (id in listOf("aa", "bb")) { file(id).writeText("clip $id as it was"); lib.markSaved(id, Quality.HD) }
        all(); assertEquals(2, up().size); lib.offload("aa"); lib.offload("bb"); all(); assertEquals(setOf("aa", "bb", "cc"), state.keptOnline)
        // One of them was deleted there since; and RedGifs no longer has the other.
        stand.held.keys.removeIf { p -> prefs.crypt!!.openPath(p.removePrefix("RedGrab/encrypted/"))?.let(CloudLayout::clipAt)?.first == Quality.HD.fileName("bb") }
        lib.markFailed("aa", "gone", dead = true); gone = setOf("aa")
        prefs.cloudOnlyMode = true; val did = all()
        assertEquals("$did", setOf("aa", "bb", "cc"), state.cloudOnly.keys); assertEquals(listOf("bb", "cc"), fetched.toList())
        assertEquals("the cloud has two versions of it", 1, up().count { it == Quality.HD.fileName("aa") })
        assertTrue(state.dead.isEmpty()); assertEquals(false, state.online["aa"])
        // It is the file as it was, and the list there names it.
        for (s in listOf(state, restarted())) assertEquals("clip aa as it was".length.toLong(), s.cloudOnly.getValue("aa").single().bytes)
        lib.askCloud(CloudTask.FETCH, listOf("aa")); look(); runBlocking { BackupWorker(app, params()).doWork() }
        assertEquals("clip aa as it was", file("aa").readText())
        assertTrue(lib.sentBefore().isEmpty())
    }

    private fun taken(id: String): String { lib.askCloud(CloudTask.FETCH, listOf(id)); look(); runBlocking { BackupWorker(app, params()).doWork() }; return file(id).readText() }
    private fun put(id: String, text: String) { file(id).writeText(text); lib.markSaved(id, Quality.HD) }

    /** 13.125 left the note "stays on the phone" with clips that it took off the phone: they are looked for in the cloud all the same, and the note goes. */
    @Test fun oneTheCloudHasIsTakenFromThereWhateverWasNotedOfIt() {
        prefs.cloudOnlyMode = false; val ids = (100..104).map { "c$it" }; online(ids)
        ids.forEach { put(it, "clip $it as it was") }; all(); assertEquals(5, up().size); ids.forEach { lib.offload(it) }
        lib.setStay(ids.take(4), Stay.PHONE); lib.setStay(ids.drop(4), Stay.NEVER)
        prefs.cloudOnlyMode = true; all()
        assertTrue("fetched again: $fetched", fetched.isEmpty()); assertEquals(5, up().size)
        for (s in listOf(state, restarted())) { assertEquals(ids.take(4).toSet(), s.cloudOnly.keys); assertEquals(mapOf(ids[4] to Stay.NEVER), s.stays); assertEquals(setOf(ids[4]), s.keptOnline) }
    }

    /** One you ask to save while the app looks for it in the cloud goes where you want it. */
    @Test fun oneYouSaveIsntTakenOverMeanwhile() {
        prefs.cloudOnlyMode = false; online(listOf("aa", "bb")); for (id in listOf("aa", "bb")) put(id, "clip $id as it was")
        all(); lib.offload("aa"); lib.offload("bb"); prefs.cloudOnlyMode = true; look(); assertEquals(BackupJob.Kind.Move, BackupJob.current(prefs)?.kind)
        // The look in the cloud ends while its file, which RedGifs has made anew, is on its way: "Phone and cloud".
        DownloadWorker.start(app, listOf("aa")); lib.setStay(listOf("aa"), Stay.PHONE)
        whenFetched = { runBlocking { BackupWorker(app, params()).doWork() } }; download(); whenFetched = {}
        assertEquals(setOf("bb"), state.cloudOnly.keys); assertEquals(setOf("aa"), state.saved); assertTrue(state.cloudFiles.values.none { it.clip == "aa" })
        all(); assertEquals(setOf("aa"), state.saved); assertEquals("clip aa", file("aa").readText()); assertEquals(mapOf("aa" to Stay.PHONE), state.stays)
    }

    /** With edits uploaded as files, the cloud may hold more than one file of a clip under its name: it is the whole clip that counts. */
    @Test fun anEditInTheCloudIsntTakenForItsClip() {
        prefs.cloudOnlyMode = false; prefs.uploadEdits = true
        val whole = "the whole clip"; val cut = EditParams(0, 1000, 0, 0, mute = true)
        fun edit(id: String, to: String) { val c = state.clips.first { it.id == id }; val r = lib.recipeAfter(c, cut)!!; lib.replaceFile(c, File(app.cacheDir, "e.mp4").also { it.writeText(to) }); lib.noteEdit(Quality.HD.fileName(id), to.length.toLong(), r); lib.rescan() }
        fun original(id: String) { lib.replaceFile(state.clips.first { it.id == id }, File(app.cacheDir, "o.mp4").also { it.writeText("$whole $id") }); lib.store.deleteEdit(Quality.HD.fileName(id)); lib.rescan() }
        val ids = listOf("one", "thentrim", "trimback", "trimfirst", "firstback", "twice", "goneback", "goneedit"); online(ids)
        for (id in ids) put(id, "$whole $id"); for (id in listOf("trimfirst", "firstback", "goneedit")) edit(id, "short $id")
        rest(); for (id in listOf("thentrim", "trimback", "twice", "goneback")) edit(id, "trimmed $id"); rest(); edit("twice", "even less"); for (id in listOf("trimback", "firstback", "goneback")) original(id); rest()
        assertEquals("each file once", 8 + 4 + 2, up().size)
        ids.forEach { lib.offload(it) }; for (id in listOf("goneback", "goneedit")) lib.markFailed(id, "gone", dead = true)
        // What RedGifs has is the whole clip too.
        prefs.cloudOnlyMode = true; prefs.uploadEdits = false; all()
        assertEquals(ids.toSet(), state.cloudOnly.keys)
        // From the cloud where that is the whole clip for sure; else from RedGifs. What it no longer has: the most there is.
        assertEquals(setOf("trimback", "trimfirst", "firstback"), fetched.toSet())
        for (id in listOf("one", "thentrim", "twice", "goneback")) assertEquals("$whole $id", taken(id)); assertEquals("short goneedit", taken("goneedit"))
        for (id in fetched.toList()) assertEquals("clip $id", taken(id))
    }

    /** "Phone and cloud", picked for one that is on RedGifs only: a look while the sheet that follows is open doesn't take it back. */
    @Test fun whereYouWantOneIsntTakenBack() {
        online(listOf("aa", "bb")); quiet()
        val vm = MainViewModel(app)
        fun idle(ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { assertTrue("not in time", System.nanoTime() < end); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) } }
        idle { vm.state.value === lib.state.value }
        val c = state.clips.first { it.id == "aa" }
        vm.saveOnline(c, ask = true); vm.answerSaveTo(SaveTo.Both, remember = false)
        look(); assertEquals(listOf("aa", "bb"), queue())
        vm.saveOnline(c, to = emptySet(), place = vm.collecting!!.place); idle { mine() == listOf("aa") && state.stays["aa"] == Stay.PHONE }
        all()
        assertTrue("aa" in state.saved && Quality.HD.fileName("aa") in up()); assertEquals(setOf("bb"), state.cloudOnly.keys)
        // Taken off the phone to stay on RedGifs, in another mode: then that is over.
        prefs.cloudOnlyMode = false; lib.offload("aa"); assertNull(state.stays["aa"]); assertTrue(restarted().stays.isEmpty())
    }

    /** A backup lists every like, saved or not: those you never saved come back as that, and aren't saved by themselves. */
    @Test fun aRestoreDoesntSaveWhatYouNeverSaved() {
        val ids = (100..139).map { "n$it" }
        synchronized(lib.lock) { lib.raw = ids.map(::plain); val c = lib.compose(); lib._state.value = state.copy(clips = c) }
        lib.keepOnline(listOf(ids[0])); lib.markSaved(ids[1], Quality.HD); known("mine")
        val data = lib.backupData(withFiles = false); assertEquals(ids.drop(2), data.unsaved); assertEquals(data, Backup.fromJson(Backup.toJson(data)))
        val zip = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> z.putNextEntry(java.util.zip.ZipEntry(Backup.JSON)); z.write(Backup.toJson(data).toByteArray()); z.closeEntry() } }.toByteArray()
        // Another phone.
        synchronized(lib.lock) { lib.raw = emptyList(); lib.extras = emptyList(); lib.store.clearClips(ClipRow.EXTRA); lib.store.deleteSaved(ids); lib.store.deleteOnlineOnly(ids); lib.reloadAfterRestore() }
        lib.rescan(); assertTrue(state.clips.isEmpty() && state.saved.isEmpty()); quiet()
        val r = lib.restoreBackup({ zip.inputStream() }, setOf(Backup.Part.Clips)) {}
        assertEquals(41 to 3, r.clips to r.keptOnline); assertEquals(setOf(ids[0], ids[1], "mine"), state.keptOnline); assertEquals(38, state.newCount)
        look(); assertEquals(setOf(ids[0], ids[1], "mine"), queue().toSet())
        // A backup made there before RedGifs has been synced says the same.
        val again = lib.backupData(withFiles = false); assertTrue(lib.raw.isEmpty()); assertEquals(ids.drop(2), again.unsaved)
    }

    /** Nothing comes by itself for as long as [what] stands, however long that is, and Settings says [why]. */
    private fun stands(why: String, what: () -> Unit) {
        online(listOf("aa", "bb", "cc")); quiet(); what()
        repeat(3) { look() }; hoursPass(30); repeat(3) { look() }
        val queue = queue(); val said = said()
        prefs.cloudPlain = 0; prefs.cloudClips = 0; prefs.cloudHeld = false; prefs.backupJob = null
        assertTrue(queue.isEmpty()); assertEquals("3 clips · $why", said)
    }
    @Test fun settingsSayThatWhatYouMovedIsPaused() = stands("uploads are paused") {
        known("mine"); file("mine").writeText("clip mine"); lib.markSaved("mine", Quality.HD); lib.askCloud(CloudTask.MOVE, listOf("mine")); look()
        BackupJob.pause(app); assertFalse(prefs.uploadsPaused)
    }
    @Test fun settingsSayThatALibraryThatLooksEmptiedIsHeld() = stands("uploads are paused") { prefs.cloudClips = 5000 }
    @Test fun settingsSayThatEncryptingIsNotDone() = stands("waiting for encryption") { prefs.cloudPlain = 3 }
}
