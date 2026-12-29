package app.redgrab

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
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
import org.robolectric.annotation.Config
import java.io.File

/** "Sync", the question after it and the change of mode: with the app's real library, view model and workers, on the computer, against a stand-in cloud. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class CloudSyncTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val lib get() = app.library
    private val prefs get() = lib.prefs
    private val state get() = lib.state.value
    private lateinit var stand: Stand
    private lateinit var vm: MainViewModel
    private val connect = BackupJob.connect

    @Before fun setUp() {
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        val at = app.packageManager.resolveContentProvider(PrivateDocs.AUTHORITY, 0)!!
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(PrivateDocs.AUTHORITY, Door(Robolectric.buildContentProvider(PrivateDocs::class.java).create(at).get()).also { it.attachInfo(app, at) })
        stand = Stand()
        BackupJob.connect = { _, folder -> stand.cloud.at(folder) }
        prefs.folderUri = PrivateDocs.TREE
        prefs.cloudRefresh = "R"; prefs.cloudUser = "u1"; prefs.setCloudKeys(ByteArray(80) { it.toByte() })
        prefs.autoBackupDays = 1; prefs.autoBackupFiles = true; prefs.autoBackupWifi = false; prefs.cloudOnlyMode = false; prefs.previewCopies = false
        AutoState.quiet = 0; StayOnPhone.ms = 0
        vm = Vms.of(app); idle { vm.state.value === lib.state.value }
        assertEquals(Keep.Backup, vm.keep)
    }

    @After fun tearDown() {
        // (One that lives on would take what the next test's is told.)
        vm.viewModelScope.cancel()
        BackupJob.connect = connect; AutoState.quiet = AutoState.QUIET; StayOnPhone.ms = 10 * 60_000L
        prefs.cloudOnlyMode = false; prefs.autoBackupDays = 0; prefs.cloudRefresh = null; prefs.backupJob = null; prefs.uploadsPaused = false; prefs.setCloudKeys(null)
        prefs.autoState = null; prefs.cloudAdd = true; prefs.autoLists = false; prefs.cloudLate = false; lib.keepCompared(null)
        BackupJob.status.value = null; BackupJob.finished.value = null
    }

    private fun file(id: String) = File(PrivateDocs.dir(app), Quality.HD.fileName(id))
    private fun clip(id: String) = Clip(id = id, hd = "https://x.example/$id.mp4", sd = null, thumb = null, duration = 3.0, width = 10, height = 10, hasAudio = true, user = "u", created = 1, sources = setOf("Liked"), colIds = setOf("mine"))
    /** Saved a while ago. */
    private fun save(vararg ids: String, text: String = "clip") {
        ids.forEach { id -> lib.addExtra(clip(id)); file(id).writeText("$text $id"); file(id).setLastModified(1_700_000_000_000); lib.markSaved(id, Quality.HD) }
        lib._state.update2 { s -> s.copy(savedAt = s.savedAt + ids.associateWith { 1_700_000_000_000 }, sizes = s.sizes + ids.associateWith { file(it).length() }) }
    }
    private fun kotlinx.coroutines.flow.MutableStateFlow<LibraryState>.update2(f: (LibraryState) -> LibraryState) { value = f(value) }
    private fun params() = androidx.work.WorkerParameters(java.util.UUID.randomUUID(), androidx.work.Data.EMPTY, emptyList(), androidx.work.WorkerParameters.RuntimeExtras(), 1, 0, { it.run() }, Dispatchers.IO,
        androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor { it.run() }, object : androidx.work.WorkerFactory() { override fun createWorker(c: android.content.Context, name: String, p: androidx.work.WorkerParameters): androidx.work.ListenableWorker? = null }, { _, _, _ -> error("not here") }, { _, _, _ -> error("not here") })
    private fun look() = runBlocking { AutoBackupWorker(app, params()).doWork() }
    private fun work() { assertNotNull("nothing to do", BackupJob.current(prefs)); runBlocking { BackupWorker(app, params()).doWork() } }
    /** What the app does by itself, until there is nothing left: what was done, in its order. */
    private fun rest(): List<String> {
        val did = ArrayList<String>()
        while (true) { look(); val job = BackupJob.current(prefs) ?: return did; did += job.kind.name + if (job.kind == BackupJob.Kind.Cloud && job.list) " list" else ""; work(); assertTrue("no end: $did", did.size < 30) }
    }
    private fun idle(ok: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!ok()) { assertTrue("not in time", System.nanoTime() < end); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) } }
    /** Everything the view model set going on other threads has come to rest. */
    private fun settle() { repeat(20) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) } }
    private fun up(from: Int = 0) = stand.uploads.drop(from).mapNotNull { p -> prefs.crypt?.openPath(p.removePrefix("RedGrab/encrypted/"))?.let(CloudLayout::clipAt)?.first?.removeSuffix("-hd.mp4") }
    private fun there() = stand.held.keys.mapNotNull { p -> prefs.crypt?.openPath(p.removePrefix("RedGrab/encrypted/"))?.let(CloudLayout::clipAt)?.first?.removeSuffix("-hd.mp4") }
    private fun place(id: String) = stand.held.keys.first { p -> prefs.crypt?.openPath(p.removePrefix("RedGrab/encrypted/"))?.let(CloudLayout::clipAt)?.first == Quality.HD.fileName(id) }
    /** Presses "Sync" and lets it run: what is asked. */
    private fun sync(): SyncSides { settle(); vm.syncCloud(); assertEquals(BackupJob.Kind.Compare, BackupJob.current(prefs)?.kind); work(); idle { vm.compared != null }; settle(); return state.sides(vm.compared!!) }
    private fun SyncSides.counts() = listOf(both.clips, missing.clips, changed.clips, phone.clips, away.clips, unread, lost)
    private fun answer(p: SyncPick) { vm.syncPick = p; vm.answerSync(); assertNull(vm.compared); settle() }

    @Test fun itComparesAndSendsNothing() {
        save("aa", "bb", "cc"); rest()
        assertEquals(setOf("aa", "bb", "cc"), there().toSet())
        val n = stand.uploads.size
        assertEquals(listOf(3, 0, 0, 0, 0, 0, 0), sync().counts()); assertTrue(state.sides(vm.compared!!).same)
        assertEquals("nothing goes up", n, stand.uploads.size); assertNull("it is no backup", vm.lastBackup?.takeIf { !it.auto })
        vm.cancelSync()
        // One was never sent, one is another file now, one is gone in the cloud, though the app has it noted as there.
        save("dd"); save("bb", text = "smaller"); stand.held.remove(place("cc"))
        val s = sync()
        assertEquals(listOf(1, 2, 1, 0, 0, 0, 0), s.counts()); assertEquals(setOf("cc", "dd"), s.missing.ids); assertEquals(setOf("bb"), s.changed.ids); assertEquals(n, stand.uploads.size)
        assertEquals("the page says the same", 1 to 3, state.whereabouts.let { it.too!!.clips to it.only!!.clips })
        // Closed before it was answered: it is asked again.
        val again = Vms.of(app); settle(); again.onResume(); assertEquals(vm.compared, again.compared); again.viewModelScope.cancel()
        // Nothing of it goes up by itself meanwhile; after a while it does, and is no longer asked about.
        look(); assertNull(BackupJob.current(prefs))
        lib.keepCompared(vm.compared!!.copy(at = System.currentTimeMillis() - CloudCompared.WAITS - 1)); rest(); settle()
        assertEquals(listOf("bb", "cc", "dd"), up(n).sorted()); assertTrue(state.sides(vm.compared!!).same)
        assertEquals("the earlier version stays", 2, there().count { it == "bb" })
    }

    @Test fun whatIsTickedGoesUpAndTheRestStaysOnThePhoneOnly() {
        save("aa", "bb"); rest(); val n = stand.uploads.size
        save("cc"); save("bb", text = "other")
        sync(); answer(SyncPick(missing = true, changed = false))
        assertEquals(BackupJob.Kind.Cloud, BackupJob.current(prefs)?.kind); work(); rest(); settle()
        assertEquals(listOf("cc"), up(n)); assertEquals(mapOf("bb" to Stay.NEVER), state.stays)
        assertEquals("it stays that way", listOf(2, 0, 0, 1, 0, 0, 0), sync().counts())
        // It can be sent after all.
        answer(SyncPick(phone = true)); work(); rest(); settle()
        assertEquals(listOf("cc", "bb"), up(n)); assertEquals(emptyMap<String, Int>(), state.stays)
    }

    @Test fun whatIsOnBothLeavesThePhoneAndComesBack() {
        save("aa", "bb"); rest(); save("cc"); val n = stand.uploads.size
        val s = sync(); assertEquals(setOf("aa", "bb"), state.leaving(s, SyncPick(missing = false)).map { it.id }.toSet())
        assertEquals(setOf("aa", "bb", "cc"), state.leaving(s, SyncPick()).map { it.id }.toSet())
        answer(SyncPick(remove = true)); assertEquals(listOf("Move"), rest().take(1)); settle()
        assertEquals("what was missing goes up first, the others don't go again", listOf("cc"), up(n))
        assertEquals(setOf("aa", "bb", "cc"), state.cloudOnly.keys); assertFalse(file("aa").exists() || file("cc").exists()); assertEquals("the mode stays", Keep.Backup, prefs.keep)
        // One of them is no longer there: said, and the others come back.
        stand.held.remove(place("bb"))
        // (Counted among those that are only there no longer, and not asked for either.)
        val b = sync(); assertEquals(listOf(0, 0, 0, 0, 2, 0, 1), b.counts()); assertEquals(setOf("aa", "cc"), b.away.ids); assertEquals("clip aa".length * 2L, b.away.bytes)
        answer(SyncPick(download = true)); assertEquals(setOf("aa", "cc"), lib.tasks(CloudTask.FETCH).toSet()); rest(); settle()
        assertEquals("clip aa", file("aa").readText()); assertEquals(setOf("aa", "cc"), state.saved)
    }

    /** What was saved after the comparison isn't said to be in the cloud, and doesn't leave with the others. */
    @Test fun whatCameSinceIsNotAmongThem() {
        save("aa"); rest(); sync()
        lib.addExtra(clip("bb")); file("bb").writeText("clip bb"); lib.markSaved("bb", Quality.HD)
        val s = state.sides(vm.compared!!)
        assertEquals(1, s.both.clips); assertEquals(setOf("aa"), state.leaving(s, SyncPick(remove = true)).map { it.id }.toSet())
    }

    /** Nor what was saved while it compared, or replaced since. */
    @Test fun whatChangesMeanwhileIsNotAmongThemEither() {
        save("aa", "bb", "cc"); rest(); settle()
        lib.keepCompared(lib.compareWithCloud(BackupJob.cloud(prefs), {}) { if (it.startsWith("Comparing")) { lib.addExtra(clip("dd")); file("dd").writeText("clip dd"); lib.markSaved("dd", Quality.HD); file("bb").writeText("smaller bb") } })
        lib.lookAtCloud(); vm.readCompared(); vm.compared!!.let { assertTrue(it.from <= it.at); assertEquals(it, CloudCompared.fromJson(it.toJson())) }
        val s = state.sides(vm.compared!!); assertEquals(listOf(2, 0, 0, 0, 0, 0, 0), s.counts()); assertEquals(setOf("bb", "dd"), s.rest)
        file("cc").writeText("smaller cc"); lib.lookAtCloud(); assertEquals(setOf("aa"), state.sides(vm.compared!!).both.ids)
        assertEquals(setOf("aa"), state.leaving(state.sides(vm.compared!!), SyncPick(remove = true)).map { it.id }.toSet())
    }

    /** Uploading by itself had begun when the question was answered: what is to stay on the phone only isn't sent by that either. */
    @Test fun whatIsLeftOutIsNotSentByWhatRunsAlready() {
        save("aa"); rest(); save("bb", "cc"); val n = stand.uploads.size; sync()
        lib.keepCompared(vm.compared!!.copy(at = System.currentTimeMillis() - CloudCompared.WAITS - 1)); look()
        assertTrue(BackupJob.current(prefs)!!.let { it.auto && it.kind == BackupJob.Kind.Cloud })
        vm.syncPick = SyncPick(missing = false); vm.answerSync(); idle { BackupJob.current(prefs) == null }; settle()
        rest(); assertEquals(emptyList<String>(), up(n)); assertEquals(setOf("bb", "cc"), state.stays.filterValues { it == Stay.NEVER }.keys)
    }

    /** "Upload" isn't "remove", also where clips are kept in the cloud only. */
    @Test fun whatIsUploadedAfterAllStaysOnThePhone() {
        vm.setKeep(Keep.Cloud); save("aa", "bb"); lib.setStay(listOf("aa", "bb"), Stay.NEVER); rest(); settle()
        assertEquals(listOf(0, 0, 0, 2, 0, 0, 0), sync().counts())
        answer(SyncPick(phone = true)); work(); rest(); settle()
        assertEquals(setOf("aa", "bb"), there().toSet()); assertTrue(file("aa").exists() && file("bb").exists()); assertEquals(setOf(Stay.PHONE), state.stays.values.toSet())
        // Ticked as well, they go.
        sync(); answer(SyncPick(remove = true)); rest(); assertEquals(setOf("aa", "bb"), state.cloudOnly.keys)
    }

    /** The cloud holds edited clips as their original and settings. */
    private fun edited(id: String): String {
        val name = "$id-edit-1.mp4"
        lib.noteEdit(name, 9, EditRecipe(id, Quality.HD.fileName(id), file(id).length(), ElgigantenCloud.md5(file(id).inputStream()), emptyList()))
        File(PrivateDocs.dir(app), name).writeText("edited $id"); lib.addCopy(EditCopy("$id-edit-1", id, name, "Trim", 1, 3.0, true)); return "$id-edit-1"
    }

    @Test fun anEditedClipIsSaidToGoUpBeforeItLeaves() {
        prefs.uploadEdits = false; vm.setKeep(Keep.Phone); save("aa", "bb"); edited("aa"); idle { vm.state.value.copiesOf.containsKey("aa") }
        vm.cloudBackup(withFiles = true); work(); settle(); assertEquals(setOf("aa", "bb"), there().toSet())
        vm.pickKeep(Keep.Cloud); idle { vm.keepAsk?.there != null }; assertEquals(2 to 1, vm.keepAsk!!.let { it.clips to it.there })
        // It counts as one of two on both sides all the same.
        vm.answerKeep(false); settle(); rest(); assertEquals(listOf(2, 0, 0, 0, 0, 0, 0), sync().counts()); vm.cancelSync()
        // Cut short, a backup has sent more than is noted: no number, and not that there is none.
        prefs.cloudLate = true; vm.setKeep(Keep.Phone); prefs.cloudLate = true; vm.pickKeep(Keep.Cloud); settle(); assertEquals(null to false, vm.keepAsk!!.let { it.there to it.none })
    }

    /** Encrypting is only half done: what is there unencrypted is there, also an edited clip's original, and it isn't sent for the sake of one that is missing. */
    @Test fun whatIsThereUnencryptedIsNeitherMissingNorSentAgain() {
        prefs.uploadEdits = false; val keys = ByteArray(80) { it.toByte() }
        prefs.setCloudKeys(null); save("aa", "bb"); edited("aa"); rest(); settle(); val n = stand.uploads.size
        assertEquals(setOf("aa-edit-1"), state.cloudNotes)
        prefs.setCloudKeys(keys); prefs.cloudPlain = 2; prefs.cloudEncrypting = false; save("cc")
        val s = sync(); assertEquals(setOf("cc"), s.missing.ids); assertEquals(listOf(2, 1, 0, 0, 0, 0, 0), s.counts()); assertEquals("Original in the cloud", state.place(state.clips.first { it.isCopy }))
        answer(SyncPick()); assertFalse(BackupJob.current(prefs)!!.list); work(); settle()
        assertEquals("only that one", n + 1, stand.uploads.size); assertEquals(listOf("cc"), up(n)); prefs.cloudPlain = 0
    }

    /** A clip whose edited copy alone is kept on the phone isn't said to be all in the cloud. */
    @Test fun anEditedCopyThatStaysHereIsCounted() {
        prefs.uploadEdits = true; save("aa", "bb"); edited("aa"); lib.setStay(listOf("aa-edit-1"), Stay.NEVER); rest(); prefs.uploadEdits = false
        assertEquals(0 to 1, state.notInCloud); assertEquals(1, state.whereabouts.never)
    }

    /** Not known what is on the phone: nothing is said, and nothing noted is lost. */
    @Test fun withoutTheSaveFolderNothingIsCompared() {
        save("aa"); rest(); settle(); vm.syncCloud(); prefs.folderUri = null; work(); settle(); prefs.folderUri = PrivateDocs.TREE
        assertNull(vm.compared); assertEquals(0L, prefs.comparedAt); lib.lookAtCloud(); assertEquals(0 to 0, state.notInCloud)
    }

    /** From a number in Settings, Back leads there and not to a clip that was open before. */
    @Test fun aListFromSettingsBeginsAnew() {
        vm.returnStack = listOf(MainViewModel.ReturnPoint(0, vm.discover, null, "", Filter.All, Origin.All, null, PlayerSession(listOf("aa"), 0)))
        vm.listOnly(Filter.Cloud); assertTrue(vm.returnStack.isEmpty())
    }

    @Test fun everythingIsSentAgainOnce() {
        save("aa", "bb", "cc"); rest(); val n = stand.uploads.size; val held = stand.held.keys.toSet()
        sync(); answer(SyncPick(again = true))
        // Cut short before the second was confirmed, it goes on with that one.
        var left = 2
        stand.gate = { if (up(n).size >= left) throw java.net.SocketException("cut") }
        runCatching { work() }; assertTrue(BackupJob.current(prefs)!!.again); assertEquals(2, up(n).size)
        left = Int.MAX_VALUE; work(); settle()
        assertEquals(listOf(1, 1, 2), up(n).groupingBy { it }.eachCount().values.sorted()); assertNull(BackupJob.current(prefs)); assertEquals("nothing is lost there", held, stand.held.keys.filter { it in held }.toSet())
        assertEquals(BackupRecord.Outcome.Complete, vm.lastBackup?.outcome); rest(); assertEquals(4, up(n).size)
        // The service doesn't take what it holds: all of them were offered, and nothing is said to have been sent.
        stand.knows = true; stand.offered.clear(); val m = stand.uploads.count { "/files/" in it || "/encrypted/" in it }; sync(); answer(SyncPick(again = true)); work(); settle()
        assertEquals(3, stand.offered.mapNotNull { p -> prefs.crypt?.openPath(p.removePrefix("RedGrab/encrypted/"))?.let(CloudLayout::clipAt) }.size)
        vm.lastBackup!!.let { assertEquals(BackupRecord.Outcome.Complete, it.outcome); assertEquals(listOf(3L, 3L, 0L, 0L, 3L), listOf(it.files.toLong(), it.done.toLong(), it.sent.toLong(), it.bytes, it.checked.toLong())) }
        assertEquals("only the list went up", m + 1, stand.uploads.count { "/files/" in it || "/encrypted/" in it })
    }

    /** "Clips stay on this phone": also those whose removal was asked for before. */
    @Test fun inTheModePhoneNothingLeavesAnyMore() {
        save("aa", "bb"); rest()
        vm.askAllToCloud(); vm.confirmToCloud(); settle(); look()
        assertEquals(BackupJob.Kind.Move, BackupJob.current(prefs)?.kind)
        vm.pickKeep(Keep.Phone); settle()
        assertNull(BackupJob.current(prefs)); assertEquals(emptySet<String>(), lib.tasks(CloudTask.MOVE)); rest()
        assertTrue(file("aa").exists() && file("bb").exists()); assertEquals(emptyMap<String, List<CloudOnlyRow>>(), state.cloudOnly)
        // Signed out, the mode reads "Phone" while another is stored. Picked, it is stored, and signing in brings nothing back.
        vm.setKeep(Keep.Cloud); prefs.cloudRefresh = null; vm.readBackups(); assertEquals(Keep.Phone, vm.keep)
        vm.pickKeep(Keep.Phone); prefs.cloudRefresh = "R"; vm.readBackups(); assertEquals(Keep.Phone, vm.keep)
        // Lists by themselves were on: they are again.
        vm.changeAutoLists(true); vm.setKeep(Keep.Backup); assertTrue(prefs.autoBackupFiles); vm.setKeep(Keep.Phone)
        assertTrue(vm.autoBackup && !vm.autoBackupFiles); assertEquals(Keep.Phone, vm.keep)
        vm.changeAutoLists(false); vm.setKeep(Keep.Backup); vm.setKeep(Keep.Phone); assertFalse(vm.autoBackup)
    }

    @Test fun whatIsPhoneOnlyIsNeverTaken() {
        save("aa", "bb"); lib.setStay(listOf("bb"), Stay.NEVER)
        File(PrivateDocs.dir(app), "bb-edit-1.mp4").writeText("edited bb")
        lib.addCopy(EditCopy("bb-edit-1", "bb", "bb-edit-1.mp4", "", 1, 3.0, true)); rest()
        assertEquals(listOf("aa"), there()); assertFalse(state.canOffload(state.clips.first { it.id == "bb" })); assertTrue(state.canOffload(state.clips.first { it.id == "aa" }))
        idle { vm.state.value.copiesOf.containsKey("bb") }
        vm.askToCloud(listOf("bb", "bb-edit-1")); assertNull(vm.cloudMoveAsk)
        vm.askToCloud(listOf("aa", "bb")); assertEquals(listOf("aa") to 1, vm.cloudMoveAsk!!.let { it.ids to it.stay }); vm.confirmToCloud(); settle()
        // Asked for behind the app's back, they stay all the same.
        lib.askCloud(CloudTask.MOVE, listOf("bb", "bb-edit-1")); rest()
        assertEquals(setOf("bb", "bb-edit-1"), state.saved); assertEquals(setOf("aa"), state.cloudOnly.keys); assertEquals(listOf("aa"), there())
        // The clip is deleted and its edited copy kept: that is still not to go there.
        lib.delete(listOf("bb"), emptyList(), hide = false)
        assertEquals(mapOf("bb-edit-1" to Stay.NEVER), state.stays); assertEquals(listOf("bb-edit-1"), Library(app).state.value.stays.keys.toList()); rest(); assertEquals(listOf("aa"), there())
        lib.delete(emptyList(), listOf("bb-edit-1"), hide = false); assertEquals(emptyMap<String, Int>(), state.stays)
    }

    /** The mode is changed from the question: what it left out stays here, and what comes later goes. */
    @Test fun theModeCanBeChangedWithTheQuestion() {
        save("aa"); rest(); save("bb"); lib.lookAtCloud(); idle { vm.state.value.whereabouts.too?.clips == 1 }
        vm.askAllToCloud(); assertEquals(listOf("aa"), vm.cloudMoveAsk!!.ids); assertFalse("not unless it is ticked", vm.cloudMoveAsk!!.new)
        vm.cloudMoveAsk = vm.cloudMoveAsk!!.copy(new = true); vm.confirmToCloud(); settle()
        assertEquals(Keep.Cloud, prefs.keep); rest(); assertEquals(setOf("aa"), state.cloudOnly.keys); assertEquals(mapOf("bb" to Stay.PHONE), state.stays)
        save("cc"); rest(); assertEquals(setOf("aa", "cc"), state.cloudOnly.keys); assertTrue(file("bb").exists())
    }

    /** Whether there is a backup already is said before the clips leave the phone. */
    @Test fun changingTheModeSaysWhatIsThere() {
        vm.setKeep(Keep.Phone); save("aa", "bb"); idle { vm.state.value.saved.size == 2 }
        vm.pickKeep(Keep.Cloud); assertNull(vm.keepAsk!!.there); idle { vm.keepAsk?.none == true }; assertEquals(0, vm.keepAsk!!.there); vm.keepAsk = null
        // A backup by hand, in the mode "Phone": it counts, and every clip goes, not only new ones.
        vm.cloudBackup(withFiles = true); work(); settle(); save("cc"); idle { vm.state.value.saved.size == 3 }
        val n = stand.uploads.size
        vm.pickKeep(Keep.Cloud); idle { vm.keepAsk?.there != null }; assertEquals(Triple(3, 2, false), vm.keepAsk!!.let { Triple(it.clips, it.there, it.none) })
        vm.answerKeep(true); settle(); assertEquals(Keep.Cloud, prefs.keep); rest()
        assertEquals("only what wasn't there goes up", listOf("cc"), up(n)); assertEquals(setOf("aa", "bb", "cc"), state.cloudOnly.keys)
        // As they were on the phone, from the cloud.
        for (id in listOf("aa", "bb", "cc")) { val out = java.io.ByteArrayOutputStream(); readCloudFile(BackupJob.cloud(prefs), state.cloudFile(id)!!, out) {}; assertEquals("clip $id", String(out.toByteArray())) }
    }

    /** The numbers are "at least" only while something was sent that isn't noted. */
    @Test fun aBackupCutShortSaysThatItsNumbersAreLate() {
        save("aa", "bb", "cc"); vm.cloudBackup(withFiles = true)
        stand.gate = { if (up().size >= 2) throw java.net.SocketException("cut") }
        val end = runCatching { work() }; vm.readBackups(); assertTrue("$end, sent ${up()}, ${BackupJob.current(prefs)}, ${AppLog.read().takeLast(900)}", vm.cloudLate)
        lib.lookAtCloud(); assertTrue("${state.whereabouts}", vm.cloudCountsLate(state))
        stand.gate = {}; BackupJob.stop(app); vm.readBackups(); assertTrue("stopped, they still are", vm.cloudLate)
        assertEquals(listOf(2, 1, 0, 0, 0, 0, 0), sync().counts()); assertFalse(vm.cloudLate)
    }
}
