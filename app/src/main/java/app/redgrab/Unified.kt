package app.redgrab

/**
 * Saved and online clips in one view. A feed and a selection of the library stand for each other:
 * the tag, creator, niche or search that is open online is also a part of what is saved, and the other way round.
 */
object Unified {
    /** A part of the library: what [facet] and [query] leave of it. */
    data class Scope(val facet: Facet? = null, val query: String = "")

    /** How many saved clips are shown above the online ones before "all of them" is a tap away. */
    const val SAVED_SHOWN = 24

    /** A feed with nothing chosen: what a site shows by itself. */
    fun isHome(feed: Feed): Boolean = when (feed) {
        is Feed.MyNiches, is Feed.ForYou, is Feed.RedditHome, is Feed.EromeExplore -> true
        is Feed.Search, is Feed.AllSites, is Feed.SexSearch, is Feed.ChanThreads -> feed.query.isBlank()
        else -> false
    }

    /** The part of the library that belongs to [feed]. null = none in particular (a home feed, related clips, your lists on a site). */
    fun scope(feed: Feed): Scope? = when (feed) {
        is Feed.Tags -> if (feed.tags.size == 1) Scope(Facet(Facet.Kind.Tag, feed.tags[0])) else Scope(query = feed.tags.joinToString(" "))
        is Feed.Niche -> Scope(Facet(Facet.Kind.Niche, feed.name))
        is Feed.Performer -> Scope(Facet(Facet.Kind.Performer, feed.name))
        is Feed.RedditUser -> Scope(Facet(Facet.Kind.Performer, feed.name))
        is Feed.FikFapUser -> Scope(Facet(Facet.Kind.Performer, feed.name))
        is Feed.EromeUser -> Scope(Facet(Facet.Kind.Performer, feed.name))
        // A clip saved from Reddit carries its subreddit as a tag.
        is Feed.Subreddit -> Scope(Facet(Facet.Kind.Tag, feed.name))
        is Feed.FikFapTag -> Scope(Facet(Facet.Kind.Tag, feed.tag))
        is Feed.Search, is Feed.AllSites, is Feed.SexSearch, is Feed.EromeSearch, is Feed.ChanThreads ->
            feed.query.trim().takeIf { it.isNotEmpty() }?.let { Scope(query = it) }
        else -> null
    }

    /** The clips on the phone that belong to [scope], last saved first. */
    fun saved(s: LibraryState, scope: Scope): List<Clip> = visibleClips(s, Filter.Saved, scope.query, scope.facet)

    /** Whether the test build's own releases are what [tag] names (see Updater): they are kept apart from the app's. */
    fun isTestTag(tag: String): Boolean = tag.startsWith("test-")
}

/** Online is switched on and can be used right now: there is a connection and SFW mode is off. */
val MainViewModel.onlineNow: Boolean get() = onlineMode && !offline && !sfw

/** The Online switch. Off: only what is saved, and nothing of the online side is shown or loaded. */
fun MainViewModel.changeOnlineMode(on: Boolean) {
    val wasShowingFeed = onlineNow && !libraryOpen
    prefs.onlineMode = on; onlineMode = on
    if (!on) {
        onlinePicked = emptySet()
        // What was open online stays open in what is saved: the same tag, creator, niche or search.
        if (wasShowingFeed) Unified.scope(discover.feed).let { facet = it?.facet; query = it?.query.orEmpty(); origin = Origin.All; collection = null }
        return
    }
    when {
        offline -> say("Online is on. No connection.")
        sfw -> say("Online is on. SFW mode pauses it.")
        else -> {
            // And the other way round. A collection or a kind of clip exists only on the phone: that stays the library.
            val feed = feedOf(facet, query)
            if (feed != null) { libraryOpen = false; openFeed(feed) }
            else libraryOpen = facet != null || collection != null || origin != Origin.All
        }
    }
}

/** The feed that stands for a selection of the library on [source]. null = it exists only on the phone (a collection, your likes). */
fun MainViewModel.feedOf(facet: Facet?, query: String, source: OnlineSource = discover.feed.source): Feed? = when (facet?.kind) {
    null -> query.trim().takeIf { it.isNotEmpty() }?.let { feedFor(source, it) }
    // A tag that exists on RedGifs is asked for exactly, also when its name has more than one word.
    Facet.Kind.Tag -> (if (source == OnlineSource.RedGifs) searchIndex.tagNames[Suggest.norm(facet.value)]?.let { Feed.Tags(listOf(it)) } else null) ?: feedFor(source, facet.value)
    Facet.Kind.Performer -> performerFeed(facet.value, source)
    Facet.Kind.Niche -> if (source == OnlineSource.RedGifs || source == OnlineSource.All) library.nicheId(facet.value)?.let { Feed.Niche(it, facet.value) } else feedFor(source, facet.value)
    else -> null
}

/** A creator's (on Reddit: a user's) clips on [source]. */
fun MainViewModel.performerFeed(name: String, source: OnlineSource): Feed = when (source) {
    OnlineSource.All -> Feed.AllSites(name)
    OnlineSource.RedGifs -> Feed.Performer(name)
    OnlineSource.Reddit -> Feed.fromQuery(source, "u/$name")
    OnlineSource.FikFap -> Feed.FikFapUser(name)
    OnlineSource.SexCom -> Feed.SexSearch(name)
    OnlineSource.EroMe -> Feed.fromQuery(source, "@$name")
    OnlineSource.FourChan -> Feed.ChanThreads(name)
}

/** Shows the library itself: everything saved, or the part [scope] names. With Online on, Back leads to the feed again. */
fun MainViewModel.openLibrary(scope: Unified.Scope? = null) {
    facet = scope?.facet
    query = scope?.query.orEmpty()
    origin = Origin.All
    collection = null
    filter = Filter.Saved
    onlinePicked = emptySet()
    libraryOpen = true
}

fun MainViewModel.closeLibrary() { libraryOpen = false }
