package app.redgrab

/**
 * Profiles you follow: one person's clips on a site. They are kept in the app with the other things followed on a
 * site ([Prefs.follows]), written the way that site's search box takes a profile ("@name"; on Reddit "u/name"), so a
 * profile followed on FikFap or EroMe before this is one already. A RedGifs creator is followed on the account as well.
 *
 * What is new on a profile is counted from its newest clips: the ones that were on top at the last look are kept
 * ([mark]), and what stands above them now is new ([fresh]).
 */
object Creators {
    /** The sites whose lists can be one person's. */
    val SITES = listOf(OnlineSource.RedGifs, OnlineSource.Reddit, OnlineSource.FikFap, OnlineSource.EroMe)

    data class Creator(val source: OnlineSource, val name: String) {
        /** One name for the profile whatever its letters' case. */
        val key get() = "${source.name}|${name.lowercase()}"
        val label get() = entry(this)
    }

    /** The profile a list shows; null when the list is no one's. */
    fun of(f: Feed): Creator? = when (f) {
        is Feed.Performer -> Creator(OnlineSource.RedGifs, f.name)
        is Feed.RedditUser -> Creator(OnlineSource.Reddit, f.name)
        is Feed.FikFapUser -> Creator(OnlineSource.FikFap, f.name)
        is Feed.EromeUser -> Creator(OnlineSource.EroMe, f.name)
        else -> null
    }

    /** Whose clip [c] is; null when it doesn't say, or is of a site without profiles. */
    fun by(c: Clip): Creator? = OnlineSource.of(c.id).takeIf { it in SITES && c.user.isNotBlank() }?.let { Creator(it, c.user) }

    /** The profile's list. */
    fun feed(c: Creator): Feed = when (c.source) {
        OnlineSource.RedGifs -> Feed.Performer(c.name)
        OnlineSource.Reddit -> Feed.RedditUser(c.name)
        OnlineSource.FikFap -> Feed.FikFapUser(c.name)
        OnlineSource.EroMe -> Feed.EromeUser(c.name)
        else -> Feed.fromQuery(c.source, c.name)
    }

    /** The order in which a profile's list has its newest clips first; the lists with one order only are newest first as they are. */
    fun newestFirst(f: Feed): OnlineOrder? = if (f.orders.isEmpty()) null else OnlineOrder.New.takeIf { it in f.orders } ?: f.orders.first()

    /** How a profile is written among what is followed on its site. */
    fun entry(c: Creator): String = if (c.source == OnlineSource.Reddit) "u/${c.name}" else "@${c.name}"

    /** The profile a followed entry stands for; null for a tag, a search, a board. */
    fun parse(source: OnlineSource, entry: String): Creator? {
        val t = entry.trim()
        return when (source) {
            OnlineSource.RedGifs -> t.takeIf { it.startsWith("@") }?.drop(1)?.trim()?.takeIf { it.isNotEmpty() && ' ' !in it }?.let { Creator(source, it) }
            // The site's own rules for a name are those of its search box.
            OnlineSource.Reddit, OnlineSource.FikFap, OnlineSource.EroMe -> of(Feed.fromQuery(source, t))
            else -> null
        }
    }

    /** The profiles among what is followed, on [source] or (for "All sites") on every site, as they were followed: newest first. */
    fun among(follows: Map<OnlineSource, List<String>>, source: OnlineSource): List<Creator> =
        (if (source == OnlineSource.All) SITES else listOf(source)).flatMap { s -> follows[s].orEmpty().mapNotNull { parse(s, it) } }.distinctBy { it.key }

    /** How many of a list's newest clips are kept as "seen at the last look". */
    const val KEEP = 30

    /** What is kept of a profile's list (newest first) when it is looked at. */
    fun mark(clips: List<Clip>): List<String> = clips.take(KEEP).map { it.id }

    /** [count] new clips; [more]: the whole first page is new, so there may be more behind it. */
    data class Fresh(val count: Int, val more: Boolean = false) {
        val label: String? get() = if (count == 0) null else "%,d".format(count) + (if (more) "+" else "") + " new"
    }

    /**
     * How many clips of [clips] (a profile's first page, newest first) weren't there at the last look ([seen], from [mark]).
     * Counted down to the lowest clip that was there: one below it only moved up because another was deleted, and isn't new.
     * Never looked at ([seen] null): nothing counts as new. Nothing that was seen is on the page: all of it is new.
     */
    fun fresh(clips: List<Clip>, seen: List<String>?): Fresh {
        if (seen == null || clips.isEmpty()) return Fresh(0)
        val known = seen.toHashSet()
        val last = clips.indexOfLast { it.id in known }
        if (last < 0) return Fresh(clips.size, more = seen.isNotEmpty())
        return Fresh(clips.take(last).count { it.id !in known })
    }

    /** The profiles in the order of the list: those with something new first (most first), then A to Z. */
    fun sorted(list: List<Creator>, fresh: Map<String, Fresh>): List<Creator> =
        list.sortedWith(compareByDescending<Creator> { fresh[it.key]?.count ?: 0 }.thenBy { it.name.lowercase() })
}

/**
 * How long what was opened on the Online tab is kept: [days] 0 = not at all, [ALWAYS] = until it is cleared.
 * (The list holds [HistoryEntry.KEEP] entries at most in any case.)
 */
object HistoryKeep {
    const val ALWAYS = -1
    val STEPS = listOf(0 to "Off", 1 to "1 day", 7 to "7 days", 30 to "30 days", ALWAYS to "Always")
    private const val DAY_MS = 24 * 3600_000L

    /** [list] without what is older than [days] allow at [now]. */
    fun prune(list: List<HistoryEntry>, days: Int, now: Long): List<HistoryEntry> = when {
        days == ALWAYS -> list
        days <= 0 -> emptyList()
        else -> list.filter { now - it.time < days * DAY_MS }
    }

    /**
     * A site's recent searches (its shortcuts) that are still in [history]: they have no date of their own, so they go
     * when the entry that carries their date goes. With [days] = [ALWAYS] they stay as they are.
     */
    fun recents(recent: List<String>, source: OnlineSource, history: List<HistoryEntry>, days: Int): List<String> =
        if (days == ALWAYS) recent
        else recent.filter { q -> history.any { it.source == source && it.feed()?.query?.trim().equals(q.trim(), ignoreCase = true) } }

    /** The last few searches for the box on [source] ("All sites": of every site), newest first. */
    fun last(history: List<HistoryEntry>, source: OnlineSource, n: Int = 6): List<HistoryEntry> =
        history.filter { source == OnlineSource.All || it.source == source }.take(n)
}
