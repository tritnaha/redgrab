package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Backing up as you save: what is done when, and what counts as being in the cloud. */
class AutoUploadTest {
    @get:Rule val dir = TemporaryFolder()

    private val min = 60_000L
    private val t0 = 1_800_000_000_000L
    /** Everything is in the cloud and the list is as it was sent. */
    private val calm = AutoState().listDone(t0, "A", emptySet())
    private fun item(path: String, size: Long = 10, modified: Long = 5) = BackupItem(path, size, modified) { "x".byteInputStream() }

    @Test fun aSavedClipGoesUpAtOnceAndTheListOnceThingsAreQuiet() {
        assertEquals(AutoState.Step.Nothing, calm.next(t0 + min, emptySet(), "A").step)
        // Saved: straight away, whatever the list does.
        val saved = calm.next(t0 + min, setOf("a.mp4"), "B")
        assertEquals(AutoState.Step.Files, saved.step)
        // It is up: the list follows three minutes after the last change.
        val up = saved.state.filesDone(t0 + min + 5_000, emptySet()).next(t0 + min + 5_000, emptySet(), "B")
        assertEquals(AutoState.Step.Wait, up.step); assertEquals(AutoState.QUIET - 5_000, up.wait)
        // Another change in between: counted from that one.
        val more = up.state.next(t0 + 2 * min, emptySet(), "C")
        assertEquals(AutoState.QUIET, more.wait)
        assertEquals(AutoState.Step.List, more.state.next(t0 + 5 * min, emptySet(), "C").step)
        assertEquals(AutoState.Step.Nothing, more.state.listDone(t0 + 5 * min, "C", emptySet()).next(t0 + 6 * min, emptySet(), "C").step)
    }

    @Test fun changesWithoutABreakDontKeepTheListWaitingForever() {
        var s = calm
        var at = t0
        var steps = 0
        while (true) {
            at += min; steps++
            val n = s.next(at, emptySet(), "list $steps")
            s = n.state
            if (n.step == AutoState.Step.List) break
            assertTrue("still waiting after $steps minutes", steps < 70)
        }
        assertEquals(61, steps)
        // A change taken back before it was sent: nothing to send.
        assertEquals(AutoState.Step.Nothing, calm.next(t0 + min, emptySet(), "B").state.next(t0 + 2 * min, emptySet(), "A").step)
    }

    @Test fun aFileThatFailsIsTriedAgainLaterAndHoldsNothingElseUp() {
        val s = calm.filesDone(t0, setOf("bad.mp4"))
        val n = s.next(t0 + min, setOf("bad.mp4"), "A")
        assertEquals(AutoState.Step.Wait, n.step); assertEquals(14 * min, n.wait)
        // A new clip meanwhile goes up at once.
        assertEquals(AutoState.Step.Files, s.next(t0 + min, setOf("bad.mp4", "new.mp4"), "A").step)
        assertEquals(AutoState.Step.Files, s.next(t0 + 15 * min, setOf("bad.mp4"), "A").step)
        // Longer each time, six hours at most, and forgotten once it works.
        assertEquals(listOf(15L, 30, 60, 120, 240, 360, 360), (1..7).map { AutoState.pause(it) / min })
        assertEquals(360 * min, AutoState.pause(500))
        assertEquals(0, s.filesDone(t0, emptySet()).fails)
        // After one that didn't finish (or that you stopped), nothing runs for a while, then it does.
        val held = calm.gaveUp(t0)
        assertEquals(AutoState.Step.Wait, held.next(t0 + min, setOf("new.mp4"), "B").step)
        assertEquals(AutoState.Step.Files, held.next(t0 + 15 * min, setOf("new.mp4"), "B").step)
    }

    @Test fun youAreToldOnceWhenFilesWaitForDays() {
        val day = 24 * 60 * min
        var s = calm.next(t0, setOf("a.mp4"), "A").state
        assertFalse(s.stuck(t0 + day))
        s = s.next(t0 + 2 * day, setOf("a.mp4", "b.mp4"), "A").state
        assertTrue(s.stuck(t0 + 2 * day))
        assertFalse(s.copy(told = true).next(t0 + 3 * day, setOf("a.mp4"), "A").state.stuck(t0 + 3 * day))
        // All up, then waiting again: from the beginning.
        val again = s.copy(told = true).next(t0 + 3 * day, emptySet(), "A").state.next(t0 + 4 * day, setOf("c.mp4"), "A").state
        assertFalse(again.stuck(t0 + 5 * day)); assertTrue(again.stuck(t0 + 6 * day))
    }

    @Test fun theWholeIsComparedOnceAWeekAndAWrongClockStopsNothing() {
        assertEquals(AutoState.Step.List, calm.next(t0 + AutoState.CHECK, emptySet(), "A").step)
        // Everything noted a year ahead, by a clock that was wrong.
        val year = 365 * 24 * 60 * min
        val s = AutoState().listDone(t0 + year, "A", setOf("a.mp4")).gaveUp(t0 + year).copy(seenAt = t0 + year, since = t0 + year)
        assertEquals(AutoState.Step.Files, s.next(t0, setOf("a.mp4"), "B").step)
        assertEquals(AutoState.QUIET, s.next(t0, emptySet(), "B").wait)
    }

    @Test fun itIsKeptAsItIs() {
        val s = calm.next(t0 + min, setOf("a.mp4"), "B").state.filesDone(t0, setOf("a.mp4", "imported/Trip/b.mp4")).copy(told = true)
        assertEquals(s, AutoState.fromJson(s.toJson()))
        assertEquals(AutoState(), AutoState.fromJson(null)); assertEquals(AutoState(), AutoState.fromJson("{"))
        val j = BackupJob.Job(1, BackupJob.Kind.Cloud, true, folder = "RedGrab", auto = true, list = false)
        assertEquals(j, BackupJob.Job.fromJson(j.toJson()))
        // One noted by an earlier version is a whole backup.
        assertTrue(BackupJob.Job.fromJson(org.json.JSONObject(j.toJson()).apply { remove("list") }.toString())!!.list)
    }

    @Test fun anEditIsSafeOnceItsSettingsAreThereToo() {
        val f = File(dir.root, "has-edits.tsv"); val here = CloudHas.place("me", "RedGrab")
        val a = item("a.mp4"); val e = item("a-edit-1.mp4")
        CloudHas(f, here).note(listOf(a, e), listOf("a.mp4"), all = true, edits = listOf("a-edit-1.mp4"))
        // Nothing to upload, but not said to be there before the list with its settings is.
        CloudHas(f, here).run { assertTrue(has(e, notes = true)); assertFalse(safe(e, notes = true)); assertFalse(asNote(e)); assertTrue(safe(a)) }
        CloudHas(f, here).note(listOf(a, e), emptyList(), all = false, edits = listOf("a-edit-1.mp4"), listed = true)
        // Edits wanted as files after all: it is to be uploaded.
        CloudHas(f, here).run { assertTrue(safe(e, notes = true)); assertTrue(asNote(e)); assertFalse(has(e)); assertFalse(safe(e)); assertTrue(has(a)) }
        assertFalse(CloudHas(f, here).has(item("a-edit-1.mp4", size = 9), notes = true))
    }

    @Test fun onlyWhatWasComparedCountsAsBeingInTheCloud() {
        val f = File(dir.root, "has.tsv")
        val here = CloudHas.place("me", "RedGrab")
        val a = item("a.mp4"); val b = item("imported/Trip/b.mp4")
        CloudHas(f, here).run { assertFalse(has(a)); note(listOf(a, b), listOf("a.mp4"), all = false); assertTrue(has(a)); assertFalse(has(b)) }
        val again = CloudHas(f, here)
        assertTrue(again.has(a))
        // Changed since: not in the cloud any more.
        assertFalse(again.has(item("a.mp4", size = 9))); assertFalse(again.has(item("a.mp4", modified = 6)))
        again.note(listOf(a, b), listOf("imported/Trip/b.mp4"), all = true)
        assertTrue(CloudHas(f, here).run { has(b) && !has(a) })
        // Another account or folder has none of it, and the notes don't tell whose they are.
        assertFalse(CloudHas(f, CloudHas.place("you", "RedGrab")).has(b)); assertFalse(CloudHas(f, CloudHas.place("me", "Other")).has(b))
        assertEquals("", CloudHas.place(null, "RedGrab"))
        assertFalse("RedGrab" in f.readText())
    }
}
