package app.redgrab

/** What the Online tab is showing: one feed of one source. */
sealed interface Feed {
    val title: String
    val source: OnlineSource
    /** What the search box holds for this feed; also what's remembered as "recent". */
    val query: String get() = ""
    /** Nothing to load until something is typed (FikFap has no general feed). */
    val needsQuery: Boolean get() = false
    /** Sort orders the feed offers; empty = it has just one order. */
    val orders: List<OnlineOrder> get() = emptyList()
    /** The site numbers this feed's pages, so any page can be opened directly (others only continue from the last one). */
    val numbered: Boolean get() = false

    /** Every site that is set up, in one feed; with [query], every site searched for it (see AllSites). */
    data class AllSites(override val query: String) : Feed {
        override val title get() = if (query.isBlank()) "All sites" else "All sites: $query"
        override val source get() = OnlineSource.All
    }

    // RedGifs
    /** One feed made from the niches and tags you follow (see NicheMix). */
    data object MyNiches : Feed {
        override val title get() = "Following"
        override val source get() = OnlineSource.RedGifs
        // What a niche can be ordered by; tags take the same three.
        override val orders get() = listOf(OnlineOrder.Trending, OnlineOrder.New, OnlineOrder.TopAll)
    }
    /** Clips from creators, tags and niches you don't follow, picked by what you save and open (see DiscoverMix). */
    data object Discover : Feed {
        override val title get() = "Discover"
        override val source get() = OnlineSource.RedGifs
    }
    /** What the site's home page shows you when signed in. */
    data object ForYou : Feed {
        override val title get() = "For you"
        override val source get() = OnlineSource.RedGifs
        override val numbered get() = true
    }
    data class Search(override val query: String) : Feed {
        override val title get() = if (query.isBlank()) "All of RedGifs" else "Search: $query"
        override val source get() = OnlineSource.RedGifs
        override val orders get() = OnlineOrder.entries
        override val numbered get() = true
    }
    /** Clips that carry every one of [tags] (a search for words also returns clips with only some of them). */
    data class Tags(val tags: List<String>) : Feed {
        override val title get() = tags.joinToString(" + ") { "#$it" }
        override val query get() = tags.joinToString(" ")
        override val source get() = OnlineSource.RedGifs
        override val orders get() = OnlineOrder.entries
        override val numbered get() = true
    }
    data class Niche(val id: String, val name: String) : Feed {
        override val title get() = name
        override val source get() = OnlineSource.RedGifs
        // Niche feeds have no "top this week / month"; RedGifs rejects those.
        override val orders get() = listOf(OnlineOrder.Trending, OnlineOrder.New, OnlineOrder.TopAll)
        override val numbered get() = true
    }
    data class Performer(val name: String) : Feed {
        override val title get() = name
        override val source get() = OnlineSource.RedGifs
        // Creator feeds only sort by newest or top.
        override val orders get() = listOf(OnlineOrder.New, OnlineOrder.TopAll)
        override val numbered get() = true
    }
    /** One of your own RedGifs collections, as the site lists it. */
    data class Collection(val id: String, val name: String) : Feed {
        override val title get() = name
        override val source get() = OnlineSource.RedGifs
        override val numbered get() = true
    }
    data class Related(val clipId: String, val label: String) : Feed {
        override val title get() = "Related to $label"
        override val source get() = OnlineSource.RedGifs
        override val numbered get() = true
    }

    // Reddit
    data object RedditHome : Feed {
        override val title get() = "Front page"
        override val source get() = OnlineSource.Reddit
        override val orders get() = OnlineOrder.entries
    }
    data class Subreddit(val name: String) : Feed {
        override val title get() = "r/$name"
        override val source get() = OnlineSource.Reddit
        override val query get() = name
        override val orders get() = OnlineOrder.entries
    }
    data class RedditUser(val name: String) : Feed {
        override val title get() = "u/$name"
        override val source get() = OnlineSource.Reddit
        override val query get() = "u/$name"
        override val orders get() = OnlineOrder.entries
    }
    data object RedditSaved : Feed {
        override val title get() = "Saved"
        override val source get() = OnlineSource.Reddit
    }
    data object RedditUpvoted : Feed {
        override val title get() = "Upvoted"
        override val source get() = OnlineSource.Reddit
    }

    // FikFap
    data class FikFapTag(val tag: String) : Feed {
        override val title get() = "#$tag"
        override val source get() = OnlineSource.FikFap
        override val query get() = tag
        override val needsQuery get() = tag.isBlank()
    }
    data class FikFapUser(val name: String) : Feed {
        override val title get() = "@$name"
        override val source get() = OnlineSource.FikFap
        override val query get() = "@$name"
    }

    // sex.com: its GIFs, most liked first, or a search. The site's search wants two letters or more.
    data class SexSearch(override val query: String) : Feed {
        override val title get() = query.ifBlank { "Most liked" }
        override val source get() = OnlineSource.SexCom
        override val needsQuery get() = query.trim().length == 1
        override val numbered get() = true
    }

    // EroMe: the site's own "explore" lists, albums found by search, or one uploader's albums
    data class EromeExplore(val newest: Boolean) : Feed {
        override val title get() = if (newest) "New" else "Hot"
        override val source get() = OnlineSource.EroMe
    }
    data class EromeSearch(override val query: String) : Feed {
        override val title get() = query
        override val source get() = OnlineSource.EroMe
        override val needsQuery get() = query.isBlank()
    }
    data class EromeUser(val name: String) : Feed {
        override val title get() = "@$name"
        override val source get() = OnlineSource.EroMe
        override val query get() = "@$name"
    }

    // 4chan: every thread of a board, or the threads whose subject has the words
    data class ChanThreads(override val query: String, val board: String = FourChanApi.BOARD) : Feed {
        override val title get() = if (query.isBlank()) "/$board/" else "/$board/ $query"
        override val source get() = OnlineSource.FourChan
    }

    companion object {
        /** What a source shows first. */
        fun home(s: OnlineSource): Feed = when (s) {
            OnlineSource.All -> AllSites("")
            OnlineSource.RedGifs -> MyNiches
            OnlineSource.Reddit -> RedditHome
            OnlineSource.FikFap -> FikFapTag("")
            OnlineSource.SexCom -> SexSearch("")
            OnlineSource.EroMe -> EromeExplore(false)
            OnlineSource.FourChan -> ChanThreads("")
        }

        private val REDDIT_NAME = Regex("[^A-Za-z0-9_+-]")
        /** EroMe user names go into the page address: letters, digits, dash, underscore, dot. Anything after that is dropped. */
        private val EROME_NAME = Regex("^[A-Za-z0-9_.-]+")

        /**
         * A feed as a short text ("kind", a tab, its value), so that it can be kept in the history and
         * opened again. Null = nothing to come back to: a site's own start list, or "related to" a clip.
         */
        fun historyKey(f: Feed): String? = when (f) {
            is Tags -> "tags\t" + f.tags.joinToString("\u001f")
            is Niche -> "niche\t${f.id}\u001f${f.name}"
            is Performer -> "creator\t${f.name}"
            is Collection -> "col\t${f.id}\u001f${f.name}"
            is ChanThreads -> if (f.query.isBlank() && f.board == FourChanApi.BOARD) null else "chan\t${f.board}\u001f${f.query}"
            is Related -> null
            else -> f.query.trim().takeIf { it.isNotEmpty() }?.let { "q\t$it" }
        }

        /** The feed a [historyKey] stands for on [s]; null when the text isn't one. */
        fun fromHistory(s: OnlineSource, key: String): Feed? {
            val kind = key.substringBefore('\t'); val value = key.substringAfter('\t', "")
            val parts = value.split('\u001f')
            return when (kind) {
                "tags" -> parts.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let(::Tags)
                "niche" -> if (parts.size == 2 && parts[0].isNotBlank()) Niche(parts[0], parts[1]) else null
                "creator" -> value.takeIf { it.isNotBlank() }?.let(::Performer)
                "col" -> if (parts.size == 2 && parts[0].isNotBlank()) Collection(parts[0], parts[1]) else null
                "chan" -> if (parts.size == 2 && parts[0].isNotBlank()) ChanThreads(parts[1], parts[0]) else null
                "q" -> value.takeIf { it.isNotBlank() }?.let { fromQuery(s, it) }
                else -> null
            }
        }

        /** The feed for what was typed in the search box (or tapped in "recent"). */
        fun fromQuery(s: OnlineSource, text: String): Feed {
            val t = text.trim()
            return when (s) {
                OnlineSource.All -> AllSites(t)
                OnlineSource.RedGifs -> Search(t)
                OnlineSource.Reddit -> {
                    val path = t.removePrefix("/")
                    val user = path.startsWith("u/", ignoreCase = true) || path.startsWith("user/", ignoreCase = true)
                    val name = path.substringAfter('/', path).replace(REDDIT_NAME, "")
                    when {
                        name.isEmpty() -> RedditHome
                        user -> RedditUser(name)
                        else -> Subreddit(name)
                    }
                }
                OnlineSource.FikFap -> if (t.startsWith("@")) t.drop(1).trim().let { if (it.isEmpty()) FikFapTag("") else FikFapUser(it) }
                    else FikFapTag(t.trimStart('#').trim())
                OnlineSource.SexCom -> SexSearch(t)
                OnlineSource.EroMe -> if (t.startsWith("@")) EROME_NAME.find(t.drop(1).trim())?.value?.let { EromeUser(it) } ?: EromeExplore(false)
                    else if (t.isEmpty()) EromeExplore(false) else EromeSearch(t)
                OnlineSource.FourChan -> ChanThreads(t)
            }
        }
    }
}

data class DiscoverState(
    val feed: Feed = Feed.Search(""),
    val order: OnlineOrder = OnlineOrder.Trending,
    val items: List<Clip> = emptyList(),
    val page: Int = 0,
    /** Where the next page starts, for feeds that continue from a marker instead of a page number. */
    val cursor: String? = null,
    /** The page the list starts at (not 1 after jumping straight to a page). */
    val firstPage: Int = 1,
    /** Where in [items] each loaded page begins, in order; the first belongs to [firstPage]. */
    val pageStarts: List<Int> = emptyList(),
    /** How many pages the site says there are; 0 = it doesn't say. */
    val pages: Int = 0,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val error: String? = null,
    /** The list stopped because RedGifs no longer takes the sign-in: what helps is renewing it, not trying again. */
    val signIn: Boolean = false,
    val niches: List<NicheInfo> = emptyList(),
    val nichesLoaded: Boolean = false,
    /** Subreddits the Reddit account has joined. */
    val subs: List<String> = emptyList(),
    val subsLoaded: Boolean = false,
    /** Clips of this feed left out so far, by a filter or by what you hide ([leftOut]). */
    val hidden: Int = 0,
    /** When this list was opened: what was on screen before then is not new in it. */
    val openedAt: Long = 0,
    /** Everything the pages brought, in order, and where each begins in it; [items] and [pageStarts] are this without [out] ([leaving]). */
    val loaded: List<Clip> = emptyList(),
    val starts: List<Int> = emptyList(),
    /** What was taken out of the list, by clip, and why. */
    val out: Map<String, Why> = emptyMap(),
) {
    /** What was taken out of the list, in the list's order. */
    val leftOut: List<LeftOut> by lazy { loaded.mapNotNull { c -> out[c.id]?.let { LeftOut(c, it) } } }
}

/** One line in the list under the Online search box: something that exists and what tapping it opens. */
data class Suggestion(val kind: Kind, val label: String, val detail: String, val feed: Feed) {
    enum class Kind(val word: String) { Tags("Every tag"), Tag("Tag"), Niche("Niche"), Creator("Creator"), Subreddit("Subreddit") }
}

/** Something that was opened on the Online tab: a search, a tag, a niche, a creator. Kept so it can be opened again. */
data class HistoryEntry(val time: Long, val source: OnlineSource, val label: String, val key: String) {
    fun feed(): Feed? = Feed.fromHistory(source, key)
    /** One line: time, site, label, then the key (which holds a tab of its own). */
    fun line() = listOf(time.toString(), source.name, label.replace('\t', ' ').replace('\n', ' '), key.replace('\n', ' ')).joinToString("\t")

    companion object {
        const val KEEP = 60
        fun of(f: Feed, now: Long): HistoryEntry? = Feed.historyKey(f)?.let { HistoryEntry(now, f.source, f.title, it) }
        fun parse(line: String): HistoryEntry? {
            val p = line.split('\t', limit = 4)
            if (p.size < 4) return null
            val source = OnlineSource.entries.firstOrNull { it.name == p[1] } ?: return null
            return HistoryEntry(p[0].toLongOrNull() ?: return null, source, p[2], p[3]).takeIf { it.feed() != null }
        }
        /** [e] first, anything that opens the same thing dropped, the oldest beyond [KEEP] let go. */
        fun add(list: List<HistoryEntry>, e: HistoryEntry): List<HistoryEntry> =
            (listOf(e) + list.filter { it.source != e.source || !it.key.equals(e.key, ignoreCase = true) }).take(KEEP)
    }
}

/**
 * Picture size, for the Online tab: leave out what is smaller than you want, and put the largest
 * first. A site is never asked for this (none of them offers it; sex.com has one order only), so
 * it works on the clips of each page as it arrives: "largest first" orders a page, not the whole site.
 */
object SizeFilter {
    /** The shorter side a clip must have at least; 0 = any. */
    val STEPS = listOf(0, 360, 480, 720, 1080)

    fun label(minSide: Int) = if (minSide <= 0) "Any size" else "${minSide}p or more"

    /** A clip whose size the site doesn't give can't be judged and is kept. */
    fun ok(c: Clip, minSide: Int): Boolean = minSide <= 0 || c.width <= 0 || c.height <= 0 || minOf(c.width, c.height) >= minSide

    /**
     * Upright clips only (true), the others only (false), or both (null), told apart as in the saved list. A clip whose size the
     * site doesn't give is left out, except in the lists of a site that never gives one ([hasWay]): there would be nothing left.
     */
    fun way(c: Clip, vertical: Boolean?, list: OnlineSource): Boolean =
        vertical == null || !hasWay(list) || (c.width > 0 && c.height > 0 && c.isVertical == vertical)

    /** Whether [list]'s site says how large its clips are (measured on the sites: EroMe and FikFap never do). */
    fun hasWay(list: OnlineSource) = list != OnlineSource.EroMe && list != OnlineSource.FikFap

    fun wayLabel(vertical: Boolean?) = when (vertical) { null -> "Any"; true -> "Vertical"; false -> "Horizontal" }

    /**
     * Videos and pictures: RedGifs' still pictures are shown only when [redGifsPictures] is on. Pictures
     * from the other sites always are (sex.com has nothing else; 4chan's GIFs are what was posted).
     */
    fun kind(c: Clip, redGifsPictures: Boolean): Boolean = redGifsPictures || !c.isImage || OnlineSource.of(c.id) != OnlineSource.RedGifs

    /**
     * What "Videos only" keeps, on every site: video files, and WebP (which is how sites hand out moving pictures).
     * GIFs and still pictures (PNG, JPEG) are left out. A clip whose file isn't known yet (a RedGifs clip found
     * on Reddit: its video is looked up when it is opened) is a video.
     */
    fun video(c: Clip): Boolean = c.fileExt.isEmpty() || c.fileExt == "webp" || c.fileExt in Clip.VIDEO_EXT

    /** Most pixels first; clips of unknown size keep their place at the end, in the site's order. */
    fun largestFirst(clips: List<Clip>): List<Clip> = clips.sortedByDescending { it.width.toLong() * it.height }
}
