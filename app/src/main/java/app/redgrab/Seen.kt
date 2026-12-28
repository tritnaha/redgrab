package app.redgrab

/**
 * What has been on screen: kept on the phone only, so lists can show what is new to you and, later, so the app can
 * learn from what you open. A clip counts as shown once its tile has been in view for about a second ([Dwell]).
 */
class SeenLog(private val store: SeenStore, private val clock: () -> Long = System::currentTimeMillis) {
    /** When each clip was first shown, by ID. */
    private val first = HashMap<String, Long>()
    private val lock = Any()

    init { synchronized(lock) { first.putAll(store.firstShown()) } }

    val size get() = synchronized(lock) { first.size }

    /** Whether [id] had been shown before [at] (say, before the list on screen was opened). */
    fun before(id: String, at: Long): Boolean = synchronized(lock) { first[id]?.let { it < at } == true }

    /** These clips' tiles have been in view. Writes to the phone's storage: not for the main thread. */
    fun shown(clips: List<Clip>) {
        if (clips.isEmpty()) return
        val now = clock()
        val new = synchronized(lock) { clips.filter { first.putIfAbsent(it.id, now) == null } }
        store.addShown(new.map { row(it, now) })
        store.shownAgain((clips - new.toSet()).map { it.id }, now)
    }

    /**
     * These clips' tiles have been in view, but blurred: a list of what is new leaves them out from now on. Nothing of them was shown,
     * so they are kept as shown no times and say nothing about what you like ([Taste.events]). Writes to the phone's storage as well.
     */
    fun passed(clips: List<Clip>) {
        if (clips.isEmpty()) return
        val now = clock()
        val new = synchronized(lock) { clips.filter { first.putIfAbsent(it.id, now) == null } }
        store.addShown(new.map { row(it, now).copy(times = 0) })
    }

    /** [clip] was opened in the clip view. */
    fun opened(clip: Clip) {
        val now = clock()
        val new = synchronized(lock) { first.putIfAbsent(clip.id, now) == null }
        if (new) store.addShown(listOf(row(clip, now)))
        store.opened(clip.id, now)
        store.addEvents(listOf(EventRow(clip = clip.id, kind = OPENED, at = now)))
    }

    /** The clips [ids] were handed to WhatsApp or Subtrackt. */
    fun shared(ids: List<String>) {
        val now = clock()
        store.addEvents(ids.map { EventRow(clip = it, kind = SHARED, at = now) })
    }

    /**
     * How often each clip was opened ([OPENED]) or shared ([SHARED]) in the last [days] days, most first; null = for as long
     * as the record goes back. (Opening has been counted per clip since 13.63; the times of it, and sharing, since 13.79.)
     */
    fun most(kind: Int, days: Int?): List<Tally> {
        val counts = if (kind == OPENED && days == null) store.openedCounts()
            else store.events(days?.let { clock() - it * DAY } ?: 0, Int.MAX_VALUE).filter { it.kind == kind }.groupBy { it.clip }
                .map { (id, e) -> Tally(id, e.size, e.maxOf { it.at }) }
        return counts.sortedWith(compareByDescending<Tally> { it.n }.thenByDescending { it.at }.thenBy { it.id })
    }

    /** What was opened and shared, newest first. */
    fun history(limit: Int = HISTORY): List<EventRow> = store.events(0, limit)

    /** [id], open in the clip view, played through once more. */
    fun looped(id: String) = store.looped(id)

    /** Everything that is kept, for working out what you like ([Taste]). Reads the phone's storage: not for the main thread. */
    fun rows(): List<ShownRow> = store.shownRows()

    /** Forgets everything. */
    fun clear() { synchronized(lock) { first.clear() }; store.clearShown(); store.clearEvents() }

    /** Drops what was last shown more than [days] ago; a clip that is met again after that is new again. */
    fun prune(days: Int = KEEP_DAYS) {
        val limit = clock() - days * DAY
        store.dropShownBefore(limit)
        store.dropEventsBefore(limit)
        synchronized(lock) { first.clear(); first.putAll(store.firstShown()) }
    }

    private fun row(c: Clip, now: Long) = ShownRow(c.id, now, now, 1, 0, 0, c.user, c.tags.joinToString(SEP), c.niches.joinToString(SEP))

    companion object {
        const val KEEP_DAYS = 365
        /** The kinds of [EventRow]. */
        const val OPENED = 0
        const val SHARED = 1
        /** How far back the history is listed. */
        const val HISTORY = 500
        private const val DAY = 86_400_000L
        /** Between the tags (and the niches) of a row. */
        const val SEP = "\u001f"
    }
}

/** The part of the database [SeenLog] uses. */
interface SeenStore {
    fun firstShown(): Map<String, Long>
    fun shownRows(): List<ShownRow>
    fun addShown(rows: List<ShownRow>)
    fun shownAgain(ids: List<String>, now: Long)
    fun opened(id: String, now: Long)
    fun looped(id: String)
    fun clearShown()
    fun dropShownBefore(limit: Long)
    /** How often each clip was opened, from what is kept per clip. */
    fun openedCounts(): List<Tally>
    fun addEvents(rows: List<EventRow>)
    /** What happened from [since] on, newest first, [limit] at most. */
    fun events(since: Long, limit: Int): List<EventRow>
    fun clearEvents()
    fun dropEventsBefore(limit: Long)
}

/**
 * Which tiles have been in view long enough to count as shown: [needMs] without a break. Fed with what is in view
 * a few times a second; a tile that scrolls out before its time is up starts again when it comes back.
 */
class Dwell(private val needMs: Long = 1000) {
    private val since = HashMap<String, Long>()
    private val told = HashSet<String>()

    /** [inView] at [now]: returns the tiles whose time is up, each of them once. */
    fun tick(inView: Set<String>, now: Long): Set<String> {
        since.keys.retainAll(inView)
        val due = HashSet<String>()
        for (k in inView) {
            val t = since.getOrPut(k) { now }
            if (now - t >= needMs && told.add(k)) due += k
        }
        return due
    }

    /** Nothing is in view (another screen is in front): every tile starts again. */
    fun pause() = since.clear()
}
