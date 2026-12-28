package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeenTest {
    /** The database's part, kept in a map. */
    private class Rows : SeenStore {
        val rows = LinkedHashMap<String, ShownRow>()
        override fun firstShown() = rows.mapValues { it.value.firstAt }
        override fun shownRows() = rows.values.toList()
        override fun addShown(rows: List<ShownRow>) { rows.forEach { this.rows.putIfAbsent(it.id, it) } }
        override fun shownAgain(ids: List<String>, now: Long) { ids.forEach { id -> rows[id]?.let { rows[id] = it.copy(lastAt = now, times = it.times + 1) } } }
        override fun opened(id: String, now: Long) { rows[id]?.let { rows[id] = it.copy(lastAt = now, opened = it.opened + 1) } }
        override fun looped(id: String) { rows[id]?.let { rows[id] = it.copy(loops = it.loops + 1) } }
        override fun clearShown() = rows.clear()
        override fun dropShownBefore(limit: Long) { rows.values.removeAll { it.lastAt < limit } }
        val events = ArrayList<EventRow>()
        override fun openedCounts() = rows.values.filter { it.opened > 0 }.map { Tally(it.id, it.opened, it.lastAt) }
        override fun addEvents(rows: List<EventRow>) { rows.forEach { events += it.copy(n = events.size + 1L) } }
        override fun events(since: Long, limit: Int) = events.filter { it.at >= since }.sortedWith(compareByDescending<EventRow> { it.at }.thenByDescending { it.n }).take(limit)
        override fun clearEvents() = events.clear()
        override fun dropEventsBefore(limit: Long) { events.removeAll { it.at < limit } }
    }

    private fun clip(id: String, tags: List<String> = emptyList(), niches: List<String> = emptyList()) = Clip(id = id, hd = "https://x/$id.mp4", sd = null, thumb = null,
        duration = 5.0, width = 1, height = 1, hasAudio = false, user = "maker-$id", created = 0, sources = emptySet(), tags = tags, niches = niches)

    @Test
    fun aTileCountsOnceItHasBeenInViewForASecondWithoutABreak() {
        val d = Dwell(1000)
        assertEquals(emptySet<String>(), d.tick(setOf("a", "b"), 0))
        assertEquals(emptySet<String>(), d.tick(setOf("a", "b"), 750))
        // "b" scrolls out before its time is up; "c" comes in.
        assertEquals(setOf("a"), d.tick(setOf("a", "c"), 1000))
        // "b" is back: it starts again. "a" isn't told twice.
        assertEquals(emptySet<String>(), d.tick(setOf("a", "b", "c"), 1500))
        assertEquals(setOf("c"), d.tick(setOf("a", "b", "c"), 2000))
        assertEquals(setOf("b"), d.tick(setOf("a", "b", "c"), 2500))
        // Another screen in front: the count starts again, and what was told stays told.
        val e = Dwell(1000)
        e.tick(setOf("x"), 0); e.pause()
        assertEquals(emptySet<String>(), e.tick(setOf("x"), 1200))
        assertEquals(setOf("x"), e.tick(setOf("x"), 2200))
        assertEquals(emptySet<String>(), e.tick(setOf("x"), 3200))
    }

    @Test
    fun whatWasShownBeforeAListWasOpenedIsNotNewInIt() {
        var now = 1_000L
        val rows = Rows()
        val log = SeenLog(rows) { now }
        log.shown(listOf(clip("a", tags = listOf("Sunset", "Dusk"), niches = listOf("slow-dance")), clip("b")))
        assertEquals(2, log.size)
        // The list they were shown in was opened at 500: there they stay new. A list opened later has seen them.
        assertFalse(log.before("a", 500))
        assertTrue(log.before("a", 2_000))
        assertFalse(log.before("never", 2_000))
        // What a clip is about is kept with it: most of these clips are never in the library.
        assertEquals("Sunset${SeenLog.SEP}Dusk", rows.rows["a"]!!.tags)
        assertEquals("slow-dance", rows.rows["a"]!!.niches)
        assertEquals("maker-a", rows.rows["a"]!!.user)

        now = 5_000
        log.shown(listOf(clip("a"), clip("c")))
        assertEquals(2, rows.rows["a"]!!.times)
        assertEquals(1_000L to 5_000L, rows.rows["a"]!!.let { it.firstAt to it.lastAt })
        assertEquals(1, rows.rows["c"]!!.times)
        assertTrue(log.before("a", 2_000)) // when it was first shown doesn't move

        // Opened without its tile having been in view (from a link, say): it is known from then on.
        now = 6_000
        log.opened(clip("d"))
        log.opened(clip("a"))
        log.looped("a"); log.looped("a"); log.looped("nobody")
        assertEquals(1, rows.rows["d"]!!.opened)
        assertEquals(listOf(1, 2), rows.rows["a"]!!.let { listOf(it.opened, it.loops) })
        assertTrue(log.before("d", 7_000))

        // The record is read back as it was left.
        val again = SeenLog(rows) { now }
        assertEquals(4, again.size)
        assertTrue(again.before("b", 2_000))
    }

    @Test
    fun unseenLeavesOutWhatWasOnScreenBeforeTheListWasOpened() {
        var now = 1_000L
        val log = SeenLog(Rows()) { now }
        log.shown(listOf(clip("a"), clip("b")))
        val opened = 2_000L
        val page = listOf(clip("a"), clip("c"), clip("c"), clip("listed"), clip("b"), clip("d"))
        fun ids(unseenOnly: Boolean) = addedByPage(page, setOf("listed"), unseenOnly, largestFirst = false) { !log.before(it.id, opened) }.map { it.id }
        assertEquals(listOf("a", "c", "b", "d"), ids(false))
        assertEquals(listOf("c", "d"), ids(true))
        // What comes into view while the list is open stays in it: it was new when the list was opened.
        now = 3_000
        log.shown(listOf(clip("c")))
        assertEquals(listOf("c", "d"), ids(true))
    }

    /** Gone by blurred: not new any more, but nothing of it was seen, so your taste doesn't hear of it until it is. */
    @Test
    fun whatWentByBlurredIsNotNewAndSaysNothingAboutYourTaste() {
        var now = 1_000L
        val rows = Rows(); val log = SeenLog(rows) { now }
        fun events(disliked: Set<String> = emptySet()) = Taste.events(emptyList(), emptyMap(), log.rows(), now, disliked)
        log.shown(listOf(clip("a"))); log.passed(listOf(clip("a"), clip("b", tags = listOf("Dusk")), clip("c"))); log.passed(emptyList())
        assertEquals(3, log.size); assertFalse("it stays in the list it went by in", log.before("b", 500)); assertTrue(log.before("b", 2_000))
        assertEquals("shown is what it was before", listOf(1, 0, 0), listOf("a", "b", "c").map { rows.rows[it]!!.times })
        assertEquals(listOf("maker-a"), events().map { it.user })
        // Disliked, it does say something.
        assertEquals(listOf("maker-a" to 0.0, "maker-b" to 0.0), events(setOf("b")).map { it.user to it.liked })
        // Shown after all, or opened: from then on it counts like any other, with what it is about.
        now = 3_000; log.shown(listOf(clip("b"))); log.opened(clip("c"))
        assertEquals(listOf("maker-a" to 0.0, "maker-b" to 0.0, "maker-c" to 0.5), events().map { it.user to it.liked }); assertEquals(listOf("Dusk"), events()[1].tags)
        assertEquals("when it first went by doesn't move", 1_000L, rows.rows["b"]!!.firstAt)
        assertTrue(SeenLog(rows) { now }.before("b", 2_000))
    }

    @Test
    fun whatWasOpenedAndSharedIsCountedByPeriodAndListedNewestFirst() {
        val day = 86_400_000L
        var now = 100 * day
        val rows = Rows()
        val log = SeenLog(rows) { now }
        // Opened before the times were kept (13.63 to 13.77): counted per clip only.
        rows.rows["old"] = ShownRow("old", now, now, 3, 5, 0, "maker-old", "", "")
        fun ids(kind: Int, days: Int?) = log.most(kind, days).map { it.id to it.n }

        log.opened(clip("a")); log.opened(clip("b"))
        now += 10 * day
        log.opened(clip("a")); log.shared(listOf("a", "c"))
        now += 25 * day
        log.opened(clip("b")); log.opened(clip("b")); log.shared(listOf("c"))
        now += day

        // The last week, the last month, and for as long as the record goes back (with what was counted before).
        assertEquals(listOf("b" to 2), ids(SeenLog.OPENED, 7))
        assertEquals(listOf("b" to 2, "a" to 1), ids(SeenLog.OPENED, 30))
        assertEquals(listOf("old" to 5, "b" to 3, "a" to 2), ids(SeenLog.OPENED, null))
        assertEquals(listOf("c" to 1), ids(SeenLog.SHARED, 7))
        assertEquals(listOf("c" to 2, "a" to 1), ids(SeenLog.SHARED, null))
        // As often: the one that was last, first.
        log.shared(listOf("a"))
        assertEquals(listOf("a", "c"), log.most(SeenLog.SHARED, null).map { it.id })

        // The history: everything with its time, newest first.
        assertEquals(listOf("a" to SeenLog.SHARED, "c" to SeenLog.SHARED, "b" to SeenLog.OPENED, "b" to SeenLog.OPENED), log.history(4).map { it.clip to it.kind })
        assertEquals(9, log.history().size)
        assertEquals(now, log.history().first().at)

        // Kept as long as the rest, and forgotten with it.
        now += 340 * day
        log.prune(365)
        assertEquals(listOf("b" to 2), ids(SeenLog.OPENED, 365))
        assertEquals(listOf("a" to 1, "c" to 1), ids(SeenLog.SHARED, null))
        log.clear()
        assertTrue(log.history().isEmpty())
        assertTrue(log.most(SeenLog.OPENED, null).isEmpty())
    }

    @Test
    fun whatWasShownLongAgoIsNewAgainAndEverythingCanBeForgotten() {
        var now = 0L
        val rows = Rows()
        val log = SeenLog(rows) { now }
        log.shown(listOf(clip("old"), clip("kept")))
        now = 300L * 86_400_000
        log.shown(listOf(clip("kept")))
        now = 400L * 86_400_000
        log.prune(365)
        assertEquals(setOf("kept"), rows.rows.keys)
        assertFalse(log.before("old", now))
        assertTrue(log.before("kept", now))
        log.clear()
        assertEquals(0, log.size)
        assertTrue(rows.rows.isEmpty())
        assertFalse(log.before("kept", now))
    }
}
