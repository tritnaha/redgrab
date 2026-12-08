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
}
