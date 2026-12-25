package app.redgrab

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The database itself, on the computer: what an update does to one that is already on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class DbUpgradeTest {
    @Test
    fun theUpdateFrom13_77KeepsWhatWasThereAndCountsOpensAndSharesFromThenOn() {
        val ctx = RuntimeEnvironment.getApplication()
        val name = "upgrade.db"
        // A database as this version makes it, with something in it...
        AppDb.open(ctx, name).apply {
            store().addShown(listOf(ShownRow("before", 1_000, 2_000, 3, 4, 0, "maker", "", "")))
            close()
        }
        // ...taken back to what 13.77 left on the phone: version 6, without the table that is new.
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE clip_event")
            it.version = 6
        }

        // Opening it runs the update. Room compares the result with what it expects and refuses to open when they differ.
        val db = AppDb.open(ctx, name)
        var now = 10_000L
        val log = SeenLog(RoomSeenStore(db.store())) { now }
        assertEquals(1, log.size)
        assertEquals(listOf(Tally("before", 4, 2_000)), log.most(SeenLog.OPENED, null))
        assertTrue(log.history().isEmpty())

        // And the record works in the real database as it does in the tests' stand-in.
        val clip = Clip(id = "now", hd = null, sd = null, thumb = null, duration = 5.0, width = 1, height = 1, hasAudio = false, user = "maker", created = 0, sources = emptySet())
        log.opened(clip)
        now = 20_000
        log.opened(clip); log.shared(listOf("now", "before"))
        assertEquals(listOf("before" to 4, "now" to 2), log.most(SeenLog.OPENED, null).map { it.id to it.n })
        assertEquals(listOf(Tally("now", 2, 20_000)), log.most(SeenLog.OPENED, 1))
        assertEquals(listOf("before", "now"), log.most(SeenLog.SHARED, null).map { it.id })
        assertEquals(listOf("before", "now", "now", "now"), log.history().map { it.clip })
        assertEquals(listOf(SeenLog.SHARED, SeenLog.SHARED, SeenLog.OPENED, SeenLog.OPENED), log.history().map { it.kind })
        log.clear()
        assertTrue(log.history().isEmpty())
        db.close()
    }

    @Test
    fun theUpdateFrom13_81KeepsWhatWasThereAndRemembersWhatTheSitesSay() {
        val ctx = RuntimeEnvironment.getApplication()
        val name = "upgrade-8.db"
        AppDb.open(ctx, name).apply {
            store().putHidden(listOf(HiddenRow("before")))
            store().addEvents(listOf(EventRow(clip = "before", kind = SeenLog.OPENED, at = 5)))
            close()
        }
        // What 13.81 left on the phone: version 7, without the table that is new.
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE online_check")
            it.version = 7
        }

        val db = AppDb.open(ctx, name)
        val store = db.store()
        assertEquals(listOf("before"), store.hidden())
        assertEquals(listOf("before"), store.events(0, 10).map { it.clip })
        assertTrue(store.onlineChecks().isEmpty())
        store.putOnlineChecks(listOf(OnlineCheckRow("a", StillOnline.THERE, 10), OnlineCheckRow("b", StillOnline.GONE, 20)))
        // Asked again: the newer answer takes the older one's place.
        store.putOnlineChecks(listOf(OnlineCheckRow("a", StillOnline.GONE, 30)))
        assertEquals(listOf(OnlineCheckRow("a", StillOnline.GONE, 30), OnlineCheckRow("b", StillOnline.GONE, 20)), store.onlineChecks().sortedBy { it.id })
        store.deleteOnlineChecks(listOf("a"))
        assertEquals(listOf("b"), store.onlineChecks().map { it.id })
        db.close()
    }

    @Test
    fun theUpdateFrom13_91KeepsWhatWasThereAndRemembersWhatIsKeptOnlineOnly() {
        val ctx = RuntimeEnvironment.getApplication()
        val name = "upgrade-9.db"
        AppDb.open(ctx, name).apply {
            store().putHidden(listOf(HiddenRow("before")))
            store().putSaved(listOf(SavedRow("before", Quality.HD.name, 7)))
            store().putOnlineChecks(listOf(OnlineCheckRow("before", StillOnline.THERE, 10)))
            close()
        }
        // What 13.91 left on the phone: version 8, without the table that is new.
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE online_only")
            it.version = 8
        }

        val db = AppDb.open(ctx, name)
        val store = db.store()
        assertEquals(listOf("before"), store.hidden())
        assertEquals(listOf(SavedRow("before", Quality.HD.name, 7)), store.saved())
        assertEquals(listOf(OnlineCheckRow("before", StillOnline.THERE, 10)), store.onlineChecks())
        assertTrue(store.onlineOnly().isEmpty())
        store.putOnlineOnly(listOf(OnlineOnlyRow("a", 10), OnlineOnlyRow("b", 20)))
        // Marked again: it stays marked, once.
        store.putOnlineOnly(listOf(OnlineOnlyRow("a", 30)))
        assertEquals(listOf("a", "b"), store.onlineOnly().sorted())
        store.deleteOnlineOnly(listOf("a"))
        assertEquals(listOf("b"), store.onlineOnly())
        db.close()
    }

    @Test
    fun theUpdateFrom13_95KeepsWhatWasThereAndRemembersWhatWasMadeSmaller() {
        val ctx = RuntimeEnvironment.getApplication()
        val name = "upgrade-10.db"
        AppDb.open(ctx, name).apply {
            store().putHidden(listOf(HiddenRow("before")))
            store().putSaved(listOf(SavedRow("before", Quality.HD.name, 7)))
            store().putOnlineOnly(listOf(OnlineOnlyRow("before", 10)))
            store().putFiles(listOf(FileRow("before-hd.mp4", 100, "abc")))
            close()
        }
        // What 13.95 left on the phone: version 9, without the table that is new.
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE smaller")
            it.version = 9
        }

        val db = AppDb.open(ctx, name)
        val store = db.store()
        assertEquals(listOf("before"), store.hidden())
        assertEquals(listOf(SavedRow("before", Quality.HD.name, 7)), store.saved())
        assertEquals(listOf("before"), store.onlineOnly())
        assertEquals(listOf(FileRow("before-hd.mp4", 100, "abc")), store.files())
        assertTrue(store.smaller().isEmpty())
        store.putSmaller(listOf(SmallerRow("a-hd.mp4", 1, 100, 40, 10), SmallerRow("b-hd.mp4", 2, 200, 60, 20)))
        // Made smaller once more (after it was saved again): the newer record stands.
        store.putSmaller(listOf(SmallerRow("a-hd.mp4", 2, 90, 30, 30)))
        assertEquals(listOf(SmallerRow("a-hd.mp4", 2, 90, 30, 30), SmallerRow("b-hd.mp4", 2, 200, 60, 20)), store.smaller().sortedBy { it.name })
        store.deleteSmaller(listOf("a-hd.mp4"))
        assertEquals(listOf("b-hd.mp4"), store.smaller().map { it.name })
        db.close()
    }

    @Test
    fun theUpdateFrom13_118KeepsWhatWasThereAndRemembersHowEditsWereMade() {
        val ctx = RuntimeEnvironment.getApplication()
        val name = "upgrade-11.db"
        AppDb.open(ctx, name).apply {
            store().putHidden(listOf(HiddenRow("before")))
            store().putCopies(listOf(CopyRow("a-edit-1", "a", "a-edit-1.mp4", "Trim 0:01–0:03", 5, 2.0, true, 720, 1280)))
            store().putSmaller(listOf(SmallerRow("a-hd.mp4", 1, 100, 40, 10)))
            close()
        }
        // What 13.98 to 13.118 left on the phone: version 10, without the table that is new.
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE edit")
            it.version = 10
        }

        val db = AppDb.open(ctx, name)
        val store = db.store()
        assertEquals(listOf("before"), store.hidden())
        assertEquals(listOf(CopyRow("a-edit-1", "a", "a-edit-1.mp4", "Trim 0:01–0:03", 5, 2.0, true, 720, 1280)), store.copies())
        assertEquals(listOf(SmallerRow("a-hd.mp4", 1, 100, 40, 10)), store.smaller())
        assertTrue(store.edits().isEmpty())
        store.putEdits(listOf(EditRow("a-edit-1.mp4", 40, "one")))
        // Edited once more: the newer record stands.
        store.putEdits(listOf(EditRow("a-edit-1.mp4", 30, "two")))
        assertEquals(EditRow("a-edit-1.mp4", 30, "two"), store.edit("a-edit-1.mp4"))
        assertEquals(null, store.edit("a-hd.mp4"))
        db.close()
    }

    @Test
    fun theUpdateFrom13_120KeepsWhatWasThereAndRemembersWhatIsInTheCloudOnly() {
        val ctx = RuntimeEnvironment.getApplication()
        val name = "upgrade-12.db"
        AppDb.open(ctx, name).apply {
            store().putHidden(listOf(HiddenRow("before")))
            store().putSaved(listOf(SavedRow("a", Quality.HD.name, 7)))
            store().putFiles(listOf(FileRow("a-hd.mp4", 100, "abc")))
            store().putEdits(listOf(EditRow("a-edit-1.mp4", 40, "one")))
            close()
        }
        // What 13.119 and 13.120 left on the phone: version 11, without the tables that are new.
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            for (t in listOf("cloud_only", "stay", "cloud_queue")) it.execSQL("DROP TABLE $t")
            it.version = 11
        }

        val db = AppDb.open(ctx, name)
        val store = db.store()
        assertEquals(listOf("before"), store.hidden())
        assertEquals(listOf(SavedRow("a", Quality.HD.name, 7)), store.saved())
        assertEquals(listOf(FileRow("a-hd.mp4", 100, "abc")), store.files())
        assertEquals("one", store.edit("a-edit-1.mp4")?.recipe)
        assertTrue(store.cloudOnly().isEmpty() && store.stays().isEmpty() && store.cloudTasks().isEmpty())
        val row = CloudOnlyRow("a-hd.mp4", "a", 100, 5, "m", "RedGrab", "place", "seal", 7)
        store.putCloudOnly(listOf(row)); store.putCloudOnly(listOf(row.copy(bytes = 90)))
        assertEquals(listOf(row.copy(bytes = 90)), store.cloudOnly())
        store.deleteCloudOnly(listOf("a-hd.mp4")); assertTrue(store.cloudOnly().isEmpty())
        store.putStays(listOf(StayRow("a", Stay.PHONE))); store.putStays(listOf(StayRow("a", Stay.NEVER)))
        assertEquals(listOf(StayRow("a", Stay.NEVER)), store.stays())
        store.deleteStays(listOf("a")); assertTrue(store.stays().isEmpty())
        // In the order they were asked for; the same clip can be asked for twice over, once each way.
        store.putCloudTasks(listOf(CloudTaskRow("b", CloudTask.MOVE, 1), CloudTaskRow("a", CloudTask.MOVE, 2), CloudTaskRow("a", CloudTask.TRASH, 3)))
        assertEquals(listOf("b", "a", "a"), store.cloudTasks().map { it.key })
        store.deleteCloudTasks(CloudTask.MOVE, listOf("a"))
        assertEquals(listOf("b" to CloudTask.MOVE, "a" to CloudTask.TRASH), store.cloudTasks().map { it.key to it.what })
        store.clearCloudTasks(CloudTask.MOVE); assertEquals(1, store.cloudTasks().size)
        db.close()
    }
}
