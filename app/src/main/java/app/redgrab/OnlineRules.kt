package app.redgrab

/** Why a clip isn't shown in an online list. [text] is what its tile says; [rule]: the [Dislike.key] it goes by, for what you disliked. */
data class Why(val kind: Kind, val text: String, val rule: String? = null) {
    enum class Kind {
        /** One of the filters: content, size, orientation, videos only. */
        Filter,
        /** A hidden tag. */
        Tag, Creator, Clip,
        /** What the picture check made of it. */
        Picture
    }
}

/** A clip that was taken out of a list, and why. */
data class LeftOut(val clip: Clip, val why: Why)

/** Something you hide, as it is offered where a list shows it all the same: a hidden tag ([tag]) or something disliked ([rule]). */
data class Hiding(val label: String, val tag: String? = null, val rule: String? = null)

/** What a list shows although it is hidden everywhere else, because it was opened for just that. [all]: it is one of your own lists. */
data class Exempt(val all: Boolean = false, val tags: Set<String> = emptySet(), val creators: Set<String> = emptySet(), val kinds: Set<String> = emptySet()) {
    companion object {
        val NONE = Exempt()

        fun of(f: Feed): Exempt {
            if (f is Feed.Collection || f is Feed.RedditSaved || f is Feed.RedditUpvoted) return Exempt(all = true)
            val names = when (f) {
                is Feed.Tags -> f.tags
                is Feed.Niche -> listOf(f.id, f.name)
                is Feed.Subreddit -> listOf(f.name)
                is Feed.FikFapTag -> listOf(f.tag)
                is Feed.Search, is Feed.AllSites, is Feed.SexSearch, is Feed.EromeSearch, is Feed.ChanThreads -> listOf(f.query)
                else -> emptyList()
            }.filter { it.isNotBlank() }
            return Exempt(tags = names.mapTo(HashSet(), Evidence::key) - "", creators = setOfNotNull(Creators.of(f)?.key),
                kinds = names.flatMap(DislikeWords::read).mapTo(HashSet()) { Disliked.Kind(it).key })
        }
    }
}

/**
 * What is known of a clip without looking at its picture: its tags and niches against the hidden tags, its creator, and whether it was
 * disliked itself. Made once whenever one of these lists changes. [shown]: clips you had shown all the same in this run of the app.
 */
class Bars(hiddenTags: List<String>, private val dislikes: Dislikes, private val shown: Set<String> = emptySet()) {
    private val tags: Map<String, String> = hiddenTags.associateBy(Evidence::key) - ""
    private val none = tags.isEmpty() && dislikes.creators.isEmpty() && dislikes.clips.isEmpty()
    /** The same few hundred names come with every clip of a list. */
    private val keys = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun key(name: String): String { if (keys.size > 5000) keys.clear(); return keys.getOrPut(name) { Evidence.key(name) } }

    /** Whether [name] (of a tag, a niche, a subreddit) is one of the hidden tags. */
    fun hides(name: String): Boolean = tags.isNotEmpty() && key(name) in tags
    fun hides(creator: Creators.Creator): Boolean = creator.key in dislikes.creators

    /** Null: nothing against it. */
    fun why(c: Clip, except: Exempt = Exempt.NONE): Why? {
        if (none || except.all || c.id in shown) return null
        dislikes.clips[c.id]?.let { d -> if (d.key !in except.kinds) return Why(Why.Kind.Clip, d.label, d.key) }
        if (dislikes.creators.isNotEmpty()) Creators.by(c)?.let { by -> dislikes.creators[by.key]?.let { if (by.key !in except.creators) return Why(Why.Kind.Creator, it.label, it.key) } }
        if (tags.isNotEmpty()) for (names in arrayOf(c.tags, c.niches, c.nicheIds)) for (n in names) {
            val k = key(n)
            tags[k]?.let { if (k !in except.tags) return Why(Why.Kind.Tag, "#$it") }
        }
        return null
    }

    /** What the list of [f] would hide if it hadn't been opened for it. */
    fun openedFor(f: Feed): List<Hiding> {
        val e = Exempt.of(f)
        return e.tags.mapNotNull { k -> tags[k]?.let { Hiding("#$it", tag = it) } } +
            e.creators.mapNotNull { k -> dislikes.creators[k]?.let { Hiding(it.label, rule = it.key) } } + e.kinds.mapNotNull { k -> dislikes[k]?.takeIf { it.on }?.let { Hiding(it.label, rule = it.key) } }
    }

    /** What isn't to be asked for in "Discover" and where a list ends: hidden tags and creators, as [taste] and [clips] have them. */
    fun skip(taste: Taste, clips: List<Clip> = emptyList()): Set<Taste.Key> {
        val out = HashSet<Taste.Key>()
        fun look(k: Taste.Key) { if (if (k.kind == Taste.Kind.Creator) Creators.Creator(OnlineSource.RedGifs, k.name).key in dislikes.creators else hides(k.name)) out += k }
        if (tags.isEmpty() && dislikes.creators.isEmpty()) return out
        taste.keys.forEach(::look)
        for (c in clips) { c.tags.forEach { look(Taste.key(Taste.Kind.Tag, it)) }; c.niches.forEach { look(Taste.key(Taste.Kind.Niche, it)) } }
        return out
    }
}

// ---- a list with clips taken out ------------------------------------------------------------------------------

/** The same list, sure to have everything it loaded in [DiscoverState.loaded]: one that was put on screen by its clips alone hasn't. */
internal fun DiscoverState.whole(): DiscoverState {
    var at = 0
    val fits = items.size == loaded.size - out.size && loaded.all { it.id in out || items.getOrNull(at++)?.id == it.id }
    return if (fits) this else copy(loaded = items, starts = pageStarts, out = emptyMap(), hidden = 0)
}

/** The list with [out] taken out of everything it loaded: what is shown, where each page begins in it and the count follow from that. What isn't in [out] (any more) is back in its place. */
internal fun DiscoverState.leaving(out: Map<String, Why>): DiscoverState {
    val w = whole()
    val here = if (out.isEmpty()) out else w.loaded.mapNotNull { c -> out[c.id]?.let { c.id to it } }.toMap()
    val items = if (here.isEmpty()) w.loaded else w.loaded.filter { it.id !in here }
    // How many are shown before each page's first: a page with nothing left begins where the next one does, so that the pages after it keep their numbers.
    val before = IntArray(w.loaded.size + 1)
    w.loaded.forEachIndexed { i, c -> before[i + 1] = before[i] + if (c.id in here) 0 else 1 }
    return w.copy(items = items, pageStarts = w.starts.map { before[it.coerceIn(0, w.loaded.size)] }, out = here, hidden = here.size)
}

/** The list with one more page at its end. */
internal fun DiscoverState.withPage(clips: List<Clip>, out: Map<String, Why>): DiscoverState =
    whole().let { it.copy(items = it.items + clips, pageStarts = it.pageStarts + it.items.size, loaded = it.loaded + clips, starts = it.starts + it.loaded.size).leaving(it.out + out) }

/** How many of the last pages have nothing left in the list, not counting the first [from]: after a few of them it isn't loaded further by itself. */
internal fun DiscoverState.emptyEnd(from: Int = 0): Int = pageStarts.drop(from).count { it >= items.size }

// ---- the clip that is open --------------------------------------------------------------------------------------

/** Where a step of [delta] leads, past every clip that is [passed] over; null when nothing is left that way. */
internal fun PlayerSession.step(delta: Int, passed: (String) -> Boolean): Int? {
    var i = index + delta
    while (delta != 0 && i in ids.indices) { if (!passed(ids[i])) return i; i += if (delta > 0) 1 else -1 }
    return null
}

/** The session without the clips [gone]. When the open one is among them the next one that isn't [passed] over is open, else the one before; null when there is none. */
internal fun PlayerSession.without(gone: Set<String>, passed: (String) -> Boolean = { false }): PlayerSession? {
    if (ids.none { it in gone }) return this
    val open = ids.getOrNull(index)?.takeIf { it !in gone } ?: (step(1) { it in gone || passed(it) } ?: step(-1) { it in gone || passed(it) })?.let(ids::get) ?: return null
    val left = ids.filter { it !in gone }
    return copy(ids = left, index = left.indexOf(open), version = version.takeIf { ids.getOrNull(index) == open })
}
