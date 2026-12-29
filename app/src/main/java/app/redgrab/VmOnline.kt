package app.redgrab

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// The Online tab: feeds, search, suggestions, niches, the content filter, Reddit. Part of MainViewModel, kept in a file of its own.

/** [startPage]: open a numbered feed at that page instead of the first. */
fun MainViewModel.openFeed(feed: Feed, order: OnlineOrder = discover.order, startPage: Int = 1) {
    val first = if (feed.numbered) startPage.coerceAtLeast(1) else 1
    discoverJob?.cancel()
    // Going somewhere else by yourself: Back no longer leads to a clip you left earlier.
    if (!leavingPlayer && feed != discover.feed) returnStack = emptyList()
    if (feed.source != discover.feed.source) {
        prefs.onlineSource = feed.source.name
        recents = prefs.recent(feed.source.name)
    }
    // Clips picked on the list that is left can't be saved from the next one.
    if (feed != discover.feed) onlinePicked = emptySet()
    // An order the feed doesn't offer becomes its first one. All sites has no choice of order, so none is carried into it.
    val o = if (feed is Feed.AllSites) OnlineOrder.Trending else order.takeIf { feed.orders.isEmpty() || it in feed.orders } ?: feed.orders.first()
    discover = discover.copy(feed = feed, order = o, items = emptyList(), page = first - 1, cursor = null, firstPage = first,
        pageStarts = emptyList(), pages = 0, hasMore = true, loading = false, error = null, hidden = 0, openedAt = System.currentTimeMillis(),
        loaded = emptyList(), starts = emptyList(), out = emptyMap())
    // (The clip view may still be open over it, after following a tag for one: what is there stays as it is, what comes next there isn't shown before it was looked at either.)
    gate.reset(keep = player?.takeIf { it.browsed }?.ids.orEmpty())
    if (player != null) lookAgain()
    loadMoreDiscover()
}

/**
 * What a page that was loaded adds to a list: its clips that aren't [listed] yet, each once. With [unseenOnly], what was
 * on screen before the list was opened is left out too (that isn't counted as hidden).
 */
internal fun addedByPage(wanted: List<Clip>, listed: Set<String>, unseenOnly: Boolean, largestFirst: Boolean, isNew: (Clip) -> Boolean): List<Clip> =
    wanted.filter { it.id !in listed }.filter { !unseenOnly || isNew(it) }.distinctBy { it.id }.let { if (largestFirst) SizeFilter.largestFirst(it) else it }

/** Whether [c] is new to you in the list on screen: not shown before the list was opened, and not on the phone. */
fun MainViewModel.isNew(c: Clip, openedAt: Long = discover.openedAt): Boolean = !state.value.has(c.id) && !library.seen.before(c.id, openedAt)

fun MainViewModel.changeUnseenOnly(v: Boolean) { if (v == unseenOnly) return; prefs.unseenOnly = v; unseenOnly = v; openFeed(discover.feed) }

/** These clips' tiles have been in view for a moment. Nothing is noted in SFW mode, nor of a tile that is plain or blurred: nothing was shown. */
fun MainViewModel.noteShown(listed: List<Clip>) {
    val clips = listed.filter { checkOf(it) == ClipCheck.Fine }
    if (sfw || clips.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) { runCatching { library.seen.shown(clips); seenCount = library.seen.size } }
}

/** These clips' tiles have been in view for a moment, blurred for a kind you don't want: they aren't new to you any more. One that couldn't be checked still is. */
fun MainViewModel.notePassed(listed: List<Clip>) {
    val clips = listed.filter { gate.blurred(it.id) }
    if (sfw || clips.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) { runCatching { library.seen.passed(clips); seenCount = library.seen.size } }
}

/** [clip] has been open in the clip view for a moment. */
fun MainViewModel.noteOpened(clip: Clip) {
    if (sfw) return
    viewModelScope.launch(Dispatchers.IO) { runCatching { library.seen.opened(clip); seenCount = library.seen.size } }
}

/** The clip that is open played through once more. */
fun MainViewModel.noteLooped(id: String) {
    if (sfw) return
    viewModelScope.launch(Dispatchers.IO) { runCatching { library.seen.looped(id) } }
}

/** The clips [ids] were handed to WhatsApp or Subtrackt. */
fun MainViewModel.noteShared(ids: List<String>) {
    if (sfw || ids.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) { runCatching { library.seen.shared(ids) } }
}

fun MainViewModel.forgetSeen() {
    viewModelScope.launch(Dispatchers.IO) { runCatching { library.seen.clear() }; seenCount = 0; say("Forgotten") }
}

/**
 * Fills [MainViewModel.topics]: RedGifs' tags (the list kept on the phone) and sex.com's categories
 * (read from the site once a week, kept in between), as one list, without what the content filter or a hidden tag hides.
 */
fun MainViewModel.loadTopics() {
    if (topicsLoading || sfw) return
    topicsLoading = true
    viewModelScope.launch(Dispatchers.IO) {
        searchIndex.load()
        val stale = System.currentTimeMillis() - prefs.sexCategoriesAt !in 0..SearchIndex.MAX_AGE_MS
        if (stale || prefs.sexCategories.isNullOrBlank()) runCatching { SexComApi(RedGifsApi.clientFor(getApplication<Application>().userAgent)).categories() }
            .onSuccess { c -> if (c.isNotEmpty()) { prefs.sexCategories = c.joinToString("\n") { "${it.id}=${it.name}" }; prefs.sexCategoriesAt = System.currentTimeMillis() } }
            .onFailure { AppLog.w("sex.com's categories couldn't be read: ${it.message}") }
        val sex = prefs.sexCategories.orEmpty().split('\n').mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 && it[1].isNotBlank() }?.let { SexCategory(it[0], it[1]) } }
        fun ok(name: String, labels: List<String> = emptyList()) = ContentPrefs.allows(contentPrefs, labels, listOf(name)) && !barsNow().hides(name)
        val list = Topics.merge(searchIndex.tags.filter { ok(it.name, it.labels) }, sex.filter { ok(it.name) })
        withContext(Dispatchers.Main) { topics = list; topicsLoading = false }
    }
}

/**
 * After sex.com's sign-in page: checks that the kept session is a signed-in one, then writes what the
 * account's pages and lists look like into the activity log (shapes only: no titles, names or addresses).
 */
fun MainViewModel.sexAccountCheck() {
    val cookie = prefs.sexCookie ?: run { sexSignedIn = false; return }
    if (sexChecking) return
    sexChecking = true
    viewModelScope.launch(Dispatchers.IO) {
        val http = RedGifsApi.clientFor(getApplication<Application>().userAgent)
        val ok = SexAccount.signedIn(http, cookie)
        if (ok == false) {
            prefs.sexCookie = null
            withContext(Dispatchers.Main) { sexSignedIn = false; sexChecking = false }
            return@launch say("sex.com didn't take that as signed in. Sign in on its page, then tap Done.")
        }
        withContext(Dispatchers.Main) { sexSignedIn = true }
        if (ok == true) {
            AppLog.i("sex.com account: what its pages and lists look like (no titles, names or addresses)")
            runCatching { SexAccount.shapes(http, cookie).forEach { AppLog.i("sex.com shape · $it") } }.onFailure { AppLog.w("sex.com account look failed: ${it.message}") }
            say("sex.com: signed in. The log now holds what your lists look like.")
        } else say("sex.com couldn't be reached. Try \"Check lists\" again later.")
        withContext(Dispatchers.Main) { sexChecking = false }
    }
}

fun MainViewModel.sexSignOut() {
    prefs.sexCookie = null
    sexSignedIn = false
    // The site's own pages in the app are signed out too: the next sign-in starts from nothing.
    SiteData.forget(getApplication(), "sex.com", SiteData.SEX)
    AppLog.i("Signed out of sex.com")
    say("Signed out of sex.com")
}

fun MainViewModel.openTopic(t: Topic) = openFeed(Topics.feed(t, discover.feed.source))

fun MainViewModel.openHistory(e: HistoryEntry) { e.feed()?.let { openFeed(it) } }

/** Forgets what was opened on the Online tab, and the recent searches beside each site's search box. */
fun MainViewModel.clearHistory() {
    history = emptyList(); prefs.history = emptyList()
    OnlineSource.entries.forEach { prefs.setRecent(it.name, emptyList()) }
    recents = emptyList()
}

/** Lets go of what is older than the history is kept for, and of the recent searches that went with it. */
fun MainViewModel.pruneHistory(now: Long = System.currentTimeMillis()) {
    val days = historyDays
    val kept = HistoryKeep.prune(history, days, now)
    if (kept.size != history.size) { history = kept; prefs.history = kept }
    if (days == HistoryKeep.ALWAYS) return
    for (s in OnlineSource.entries) {
        val had = prefs.recent(s.name)
        val keep = HistoryKeep.recents(had, s, kept, days)
        if (keep.size != had.size) prefs.setRecent(s.name, keep)
    }
    recents = prefs.recent(discover.feed.source.name)
}

fun MainViewModel.changeHistoryDays(days: Int) { prefs.historyDays = days; historyDays = days; pruneHistory() }

/** A page's clips that a list of [source] shows: without what the filters, the hidden tags and what you disliked leave out ([whyNot]). [except]: what the list was opened for. */
internal fun MainViewModel.shownOnline(clips: List<Clip>, source: OnlineSource, except: Exempt = Exempt.NONE): List<Clip> = clips.filter { whyNot(it, source, except) == null }

// ---- profiles you follow -------------------------------------------------------------------------------------

/** The profiles you follow on [source] ("All sites": on every site). */
fun MainViewModel.creators(source: OnlineSource): List<Creators.Creator> = Creators.among(siteFollows, source)

fun MainViewModel.followsCreator(c: Creators.Creator): Boolean = followsOn(c.source, Creators.entry(c))

/** Follows a profile, or stops. Kept in the app; a RedGifs creator is followed on the account as well. */
fun MainViewModel.toggleCreator(c: Creators.Creator) {
    val follow = !followsCreator(c)
    toggleSiteFollow(c.source, Creators.entry(c))
    val d = discover
    val seen = prefs.creatorSeen(c.source.name)
    when {
        // Its list is on screen from the top, newest first: that has been looked at, with what the picture check took out of it.
        follow && Creators.of(d.feed)?.key == c.key && d.firstPage == 1 && d.page >= 1 && d.order == (Creators.newestFirst(d.feed) ?: d.order) -> noteCreatorSeen(c, d.whole().loaded)
        !follow -> { prefs.setCreatorSeen(c.source.name, seen - c.name.lowercase()); creatorFresh = creatorFresh - c.key; creatorAskedAt.remove(c.key) }
    }
    if (c.source != OnlineSource.RedGifs) return
    viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { withRedGifs(getApplication()) { it.followCreator(c.name, follow) } } }
        r.onSuccess { AppLog.i((if (follow) "Following" else "Stopped following") + " the creator ${AppLog.name(c.name)} on the RedGifs account too") }
            .onFailure { e ->
                AppLog.w("RedGifs account: could not ${if (follow) "follow" else "unfollow"} ${AppLog.name(c.name)}: ${e.message}")
                say((if (follow) "Followed in the app. " else "Removed in the app. ") + "RedGifs didn't take it: ${friendly(e, OnlineSource.RedGifs).removePrefix("Sync failed: ")}")
            }
    }
}

/** A followed profile's newest clips have been looked at: what stands above them later is new. */
internal fun MainViewModel.noteCreatorSeen(c: Creators.Creator, clips: List<Clip>) {
    prefs.setCreatorSeen(c.source.name, prefs.creatorSeen(c.source.name) + (c.name.lowercase() to Creators.mark(clips)))
    creatorFresh = creatorFresh + (c.key to Creators.Fresh(0))
}

/** Opens a profile's list, newest first. */
fun MainViewModel.openCreator(c: Creators.Creator) = Creators.feed(c).let { f -> openFeed(f, Creators.newestFirst(f) ?: discover.order) }

/**
 * Asks the site of each profile followed on [source] for the profile's newest clips, one profile at a time, and counts
 * what wasn't there at the last look. A profile is asked about again after [CREATORS_FRESH_MS]; [force] asks now.
 */
fun MainViewModel.checkCreators(source: OnlineSource, force: Boolean = false) {
    if (sfw || creatorJob?.isActive == true) return
    val now = System.currentTimeMillis()
    val due = creators(source).filter { c -> force || now - (creatorAskedAt[c.key] ?: 0) > CREATORS_FRESH_MS }
        // A site that isn't set up isn't asked.
        .filter { c -> when (c.source) { OnlineSource.RedGifs -> prefs.signedIn; OnlineSource.Reddit -> !prefs.redditClientId.isNullOrBlank(); else -> true } }
    if (due.isEmpty()) return
    creatorsChecking = true
    creatorJob = viewModelScope.launch {
        val refused = HashSet<OnlineSource>()
        try {
            for (c in due) {
                if (c.source in refused) continue
                val feed = Creators.feed(c)
                val asked = DiscoverState(feed = feed, order = Creators.newestFirst(feed) ?: OnlineOrder.Trending)
                val answer = withContext(Dispatchers.IO) { runCatching { fetchPage(asked, 1).also { pageCache.put(pageCache.key(feed, asked.order, 1, null, pageSalt(asked)), it) } } }
                answer.onSuccess { pg ->
                    creatorAskedAt[c.key] = System.currentTimeMillis()
                    val clips = shownOnline(pg.clips, c.source, Exempt.of(feed))
                    val seen = prefs.creatorSeen(c.source.name)
                    val mark = seen[c.name.lowercase()]
                    // Not looked at since it was followed: counting starts from what it has now.
                    if (mark == null) prefs.setCreatorSeen(c.source.name, seen + (c.name.lowercase() to Creators.mark(clips)))
                    creatorFresh = creatorFresh + (c.key to Creators.fresh(clips, mark))
                }.onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    AppLog.w("Followed profile on ${c.source.label} not read: ${e.message}")
                    // A site that wants a sign-in or a human check isn't asked for the next profile.
                    if (e is AuthException || e is VerificationRequiredException || e is RedditAuthException || e is SiteBlockedException) refused += c.source
                }
                kotlinx.coroutines.delay(CREATORS_PAUSE_MS)
            }
        } finally { creatorsChecking = false }
    }
}

/** A profile's site isn't asked for its newest clips again within this time. */
const val CREATORS_FRESH_MS = 15 * 60_000L
/** The pause between two profiles. */
const val CREATORS_PAUSE_MS = 300L

fun MainViewModel.forgetHistory(e: HistoryEntry) { history = history - e; prefs.history = history }

/** Opens the feed on screen at page [n] (numbered feeds only). */
fun MainViewModel.jumpToOnlinePage(n: Int) = openFeed(discover.feed, discover.order, startPage = n)

fun MainViewModel.changeDiscoverOrder(order: OnlineOrder) = openFeed(discover.feed, order)

/** The smallest picture size shown on the Online tab; the feed on screen is read again with it. */
fun MainViewModel.changeMinSide(v: Int) { if (v == minSide) return; prefs.minSide = v; minSide = v; openFeed(discover.feed) }

/** Upright clips only, the others only, or both, on the Online tab; the feed on screen is read again with it. */
fun MainViewModel.changeOnlineVertical(v: Boolean?) { if (v == onlineVertical) return; prefs.onlineVertical = v; onlineVertical = v; openFeed(discover.feed) }

fun MainViewModel.changeVideosOnly(v: Boolean) { if (v == videosOnly) return; prefs.videosOnly = v; videosOnly = v; openFeed(discover.feed) }

fun MainViewModel.changeLargestFirst(v: Boolean) { if (v == largestFirst) return; prefs.largestFirst = v; largestFirst = v; openFeed(discover.feed) }

/** Switches the Online tab to another site. */
fun MainViewModel.changeSource(s: OnlineSource) { if (s != discover.feed.source) openFeed(homeFeed(s)) }

/** What a source shows first. On RedGifs: your niches mixed; without any, "For you"; without that, everything. */
fun MainViewModel.homeFeed(s: OnlineSource): Feed = when {
    s != OnlineSource.RedGifs -> Feed.home(s)
    !noNiches -> Feed.MyNiches
    !forYouUnavailable -> Feed.ForYou
    else -> Feed.Search("")
}

fun MainViewModel.contentPrefsAnswered() { prefs.contentPrefsAsked = true; askContentPrefs = false }

fun MainViewModel.changePruneCollections(v: Boolean) { prefs.pruneCollections = v; pruneCollections = v }

/** Whether [clip] passes the content filter (see [ContentPrefs.texts] for what is judged). */
fun MainViewModel.allowed(clip: Clip): Boolean = ContentPrefs.allows(contentPrefs, clip)

/**
 * Sets which kinds of content the Online tab shows (the same setting in Settings and behind the
 * filter button). Applied here to every feed, search and suggestion of every site, and stored on
 * your RedGifs account as the site's own "preferences" dialog does, so its feeds follow it too.
 */
fun MainViewModel.changeContentPrefs(allowed: Set<String>) {
    if (!keepContentPrefs(allowed)) return
    val feed = discover.feed
    val again = discover.items.isNotEmpty() || discover.hidden > 0 || discover.error != null
    // "For you" is made by the site from what the account says: what is loaded is filtered at once, and asked for anew when the account knows.
    val after = again && feed is Feed.ForYou && prefs.signedIn
    if (after) refilter() else if (again) openFeed(feed)
    // (Not under a clip that is open: its list is right as it is.)
    sendContentPrefs { if (after && discover.feed == feed && player == null) openFeed(feed) }
}

/** The same, with the list on screen kept as it is: what has to go goes, and what may come back is back in its place. Nothing is loaded for it. */
internal fun MainViewModel.filterHere(allowed: Set<String>) { if (keepContentPrefs(allowed)) { refilter(asked = true); sendContentPrefs() } }

/** Notes the content filter; false when it was that already. */
private fun MainViewModel.keepContentPrefs(allowed: Set<String>): Boolean {
    if (allowed == contentPrefs) return false
    prefs.contentPrefs = allowed
    contentPrefs = prefs.contentPrefs
    AppLog.i("Content filter: ${ContentPrefs.summary(contentPrefs)}")
    prefs.contentPrefsUnsent = true
    suggest("")
    if (nicheBrowserOpen) loadNiches(reset = true)
    return true
}

/** Stores the content filter on your RedGifs account if it doesn't have it yet; [then] whether that worked or not. */
internal fun MainViewModel.sendContentPrefs(then: () -> Unit = {}) {
    if (!prefs.contentPrefsUnsent || !prefs.signedIn) return then()
    viewModelScope.launch {
        // One at a time: of two on their way at once the older one may be the last to get there. (Changed twice meanwhile, the next one has it all.)
        contentPrefsTurn.withLock {
            val now = prefs.contentPrefs
            if (prefs.contentPrefsUnsent) withContext(Dispatchers.IO) { runCatching { withRedGifs(getApplication()) { it.setAccountPrefs(ContentPrefs.ALL.filter { p -> p in now }) } } }
                .onSuccess { if (prefs.contentPrefs == now) prefs.contentPrefsUnsent = false }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; AppLog.w("Preferences not stored on RedGifs (they still apply in the app): ${it.message}") }
        }
        then()
    }
}

fun MainViewModel.openNicheBrowser() {
    if (sfw) return say("SFW mode is on.")
    val old = nicheBrowse ?: MainViewModel.NicheBrowse()
    nicheBrowse = old
    nicheBrowserOpen = true
    if (old.categories.isEmpty()) viewModelScope.launch {
        val cats = withContext(Dispatchers.IO) { runCatching { withRedGifs(getApplication()) { it.nicheCategories() } }.getOrDefault(emptyList()) }
        nicheBrowse = nicheBrowse?.copy(categories = cats)
    }
    if (old.items.isEmpty() || old.of != nicheFilter()) loadNiches(reset = true)
}

/** What decides which niches are listed, besides what is searched for. */
internal fun MainViewModel.nicheFilter(): String = contentPrefs.sorted().joinToString(",") + "|" + hiddenTags.map(Evidence::key).sorted().joinToString(",")

fun MainViewModel.closeNicheBrowser() { nicheBrowserOpen = false }

/** Shows the niche list for these words, group and order, from its first page. */
fun MainViewModel.searchNiches(query: String = nicheBrowse?.query.orEmpty(), category: String? = nicheBrowse?.category, order: NicheOrder = nicheBrowse?.order ?: NicheOrder.Subscribers) {
    val b = nicheBrowse ?: return
    nicheBrowse = b.copy(query = query, category = category, order = order)
    loadNiches(reset = true)
}

fun MainViewModel.loadNiches(reset: Boolean = false) {
    val b = nicheBrowse ?: return
    if (!reset && (b.loading || b.page >= b.pages)) return
    nicheJob?.cancel()
    val next = if (reset) 1 else b.page + 1
    nicheBrowse = b.copy(loading = true, error = null, of = if (reset) nicheFilter() else b.of, items = if (reset) emptyList() else b.items, page = if (reset) 0 else b.page)
    nicheJob = viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { withRedGifs(getApplication()) { it.searchNiches(b.query, b.category, b.order, next) } } }
        val now = nicheBrowse ?: return@launch
        r.onSuccess { pg ->
            // Niches for an audience you switched off are left out, and those named like a hidden tag; unlabelled ones stay.
            val shown = pg.niches.filter { ContentPrefs.allows(contentPrefs, it.preferences, listOf(it.name)) && !barsNow().hides(it.name) }
            val seen = now.items.mapTo(HashSet()) { it.id }
            nicheBrowse = now.copy(items = now.items + shown.filter { it.id !in seen }, page = next, pages = pg.pages.coerceAtLeast(next), total = pg.total, loading = false)
            withContext(Dispatchers.IO) { library.learnNiches(pg.niches.associate { it.id to it.name }) }
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) return@onFailure
            AppLog.w("Niche list failed: ${e.message}")
            nicheBrowse = now.copy(loading = false, error = friendly(e, OnlineSource.RedGifs).replace("Sync failed", "Couldn't load"))
        }
    }
}

fun MainViewModel.follows(nicheId: String) = discover.niches.any { it.id == nicheId }

fun MainViewModel.followsTag(tag: String) = followedTags.any { it.equals(tag.trim(), ignoreCase = true) }

fun MainViewModel.toggleTag(tag: String) {
    val t = tag.trim()
    if (t.isEmpty()) return
    prefs.followedTags = if (followsTag(t)) followedTags.filter { !it.equals(t, ignoreCase = true) } else followedTags + t
    followedTags = prefs.followedTags
    if (followedTags.isNotEmpty()) noNiches = false
    if (discover.feed == Feed.MyNiches) openFeed(Feed.MyNiches)
}

/** The same for a niche as a clip names it; says what was done, since the clip view shows no list that changes. */
fun MainViewModel.toggleFollowNamed(name: String) {
    val id = library.nicheId(name) ?: return
    toggleFollow(discover.niches.firstOrNull { it.id == id } ?: NicheInfo(id, name, null, 0, 0), tell = true)
}

/** Follows or stops following a niche on your RedGifs account. */
fun MainViewModel.toggleFollow(n: NicheInfo, tell: Boolean = false) {
    if (n.id in followBusy) return
    val follow = !follows(n.id)
    followBusy = followBusy + n.id
    viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { withRedGifs(getApplication()) { it.followNiche(n.id, follow) } } }
        followBusy = followBusy - n.id
        r.onSuccess {
            discover = discover.copy(niches = if (follow) discover.niches + n else discover.niches.filter { it.id != n.id }, nichesLoaded = true)
            if (follow) noNiches = false
            AppLog.i((if (follow) "Following" else "Stopped following") + " the niche ${AppLog.name(n.name)}")
            if (tell) say(if (follow) "Following ${n.name}" else "Unfollowed ${n.name}")
            // The mix is made from what you follow: redo it when that changes. (Not under a clip that is open: the list would
            // lose its place. Its next pages are made from the new follows as it is.)
            if (discover.feed == Feed.MyNiches && player == null) openFeed(Feed.MyNiches)
        }.onFailure { e ->
            AppLog.w("Could not ${if (follow) "follow" else "unfollow"} ${n.id}: ${e.message}")
            say("Couldn't ${if (follow) "follow" else "unfollow"} ${n.name}: ${friendly(e, OnlineSource.RedGifs).removePrefix("Sync failed: ")}")
        }
    }
}

/** Reads the stored tag and niche lists, and fetches them again when they are missing or a week old. The hidden tags are looked after along with them. */
fun MainViewModel.ensureSearchIndex() {
    if (isOnline()) syncHiddenTags()
    if (indexJob?.isActive == true || sfw) return
    indexJob = viewModelScope.launch(Dispatchers.IO) {
        searchIndex.load()
        val fresh = searchIndex.ready && System.currentTimeMillis() - prefs.searchIndexAt < SearchIndex.MAX_AGE_MS
        if (fresh || !prefs.signedIn || !isOnline()) return@launch
        runCatching {
            val tags = withRedGifs(getApplication()) { it.allTags() }
            // The tags alone already make suggestions work; the niches take about twenty requests more.
            searchIndex.store(tags, emptyList())
            val niches = runCatching { withRedGifs(getApplication()) { it.allNiches() } }
                .onFailure { AppLog.w("Niche list for suggestions not read: ${it.message}") }.getOrDefault(emptyList())
            searchIndex.store(tags, niches)
            if (tags.isNotEmpty()) prefs.searchIndexAt = System.currentTimeMillis()
            AppLog.i("Search suggestions: ${searchIndex.tags.size} tags, ${searchIndex.niches.size} niches stored")
        }.onFailure { AppLog.w("Tag list for suggestions not read: ${it.message}") }
    }
}

/** The tags [query] is made of, when every word of it belongs to an existing tag; null otherwise (or before the tag list is on the phone). */
fun MainViewModel.tagsIn(query: String): List<String>? = searchIndex.tagNames.takeIf { it.isNotEmpty() }?.let { Suggest.asTags(it, query, atLeast = 1) }

/**
 * The feed for what was typed. On RedGifs, words that are all existing tags open the clips
 * that carry exactly those tags; anything else is the site's text search, which is loose
 * ("gay" also finds "Age Gap" and "Gagged") and doesn't need every word to be there.
 */
fun MainViewModel.feedFor(source: OnlineSource, text: String): Feed {
    if (source == OnlineSource.RedGifs) tagsIn(text)?.let { return Feed.Tags(it) }
    // A search on 4chan stays on the board that is open.
    if (source == OnlineSource.FourChan) return Feed.ChanThreads(text.trim(), (discover.feed as? Feed.ChanThreads)?.board ?: FourChanApi.BOARD)
    return Feed.fromQuery(source, text)
}

/**
 * Fills the list under the search box with things that exist and match what has been typed.
 * Tags and niches come from the lists kept on the phone, at once; creators and subreddits are
 * asked for after a short pause in typing.
 */
fun MainViewModel.suggest(text: String) {
    suggestJob?.cancel()
    val q = Suggest.norm(text)
    val site = discover.feed.source
    val redGifs = (site == OnlineSource.RedGifs || site == OnlineSource.All) && prefs.signedIn
    val reddit = (site == OnlineSource.Reddit || site == OnlineSource.All) && !prefs.redditClientId.isNullOrBlank()
    if (q.length < 2 || sfw || (!redGifs && !reddit)) { suggestions = emptyList(); return }
    val bars = barsNow()
    val ok = { k: Known -> ContentPrefs.allows(contentPrefs, k.labels, listOf(k.name)) && !bars.hides(k.name) }
    val local = if (!redGifs || !searchIndex.ready) emptyList() else {
        val tags = searchIndex.tags
        Suggest.combos(searchIndex.tagNames, tags, q, 3).filter { c -> ContentPrefs.allows(contentPrefs, emptyList(), c) && c.none(bars::hides) }
            .map { Suggestion(Suggestion.Kind.Tags, it.joinToString(" + "), "", Feed.Tags(it)) } +
            Suggest.rank(tags.filter(ok), q, 6).map {
                Suggestion(Suggestion.Kind.Tag, it.name, Format.count(it.count), if (site == OnlineSource.All) Feed.AllSites(it.name) else Feed.Tags(listOf(it.name)))
            } +
            Suggest.rank(searchIndex.niches.filter(ok), q, 4).map { Suggestion(Suggestion.Kind.Niche, it.name, Format.count(it.count), Feed.Niche(it.id, it.name)) }
    }
    suggestions = local
    suggestJob = viewModelScope.launch {
        kotlinx.coroutines.delay(350)
        val live = withContext(Dispatchers.IO) {
            val out = ArrayList<Suggestion>()
            if (redGifs) {
                // Until the lists are on the phone, the site is asked instead.
                if (!searchIndex.ready) {
                    runCatching { withRedGifs(getApplication()) { it.suggestTags(q) } }.getOrDefault(emptyList())
                        .filter { ContentPrefs.allows(contentPrefs, emptyList(), listOf(it.text)) && !bars.hides(it.text) }.take(6)
                        .forEach { out += Suggestion(Suggestion.Kind.Tag, it.text, Format.count(it.clips), if (site == OnlineSource.All) Feed.AllSites(it.text) else Feed.Search(it.text)) }
                    runCatching { withRedGifs(getApplication()) { it.searchNiches(q, null, NicheOrder.Match, 1, count = 10).niches } }.getOrDefault(emptyList())
                        .filter { ContentPrefs.allows(contentPrefs, it.preferences, listOf(it.name)) && !bars.hides(it.name) }.take(4)
                        .forEach { out += Suggestion(Suggestion.Kind.Niche, it.name, Format.count(it.subscribers), Feed.Niche(it.id, it.name)) }
                }
                runCatching { withRedGifs(getApplication()) { it.suggestCreators(q) } }.getOrDefault(emptyList())
                    .filter { ContentPrefs.allows(contentPrefs, emptyList(), listOf(it)) && !bars.hides(Creators.Creator(OnlineSource.RedGifs, it)) }.take(3)
                    .forEach { out += Suggestion(Suggestion.Kind.Creator, "@$it", "", Feed.Performer(it)) }
            }
            // Reddit's counterpart of a niche is a subreddit.
            if (reddit) runCatching { RedditApi(prefs, RedGifsApi.clientFor(getApplication<Application>().userAgent)).searchSubreddits(q) }
                .onFailure { AppLog.w("Subreddit search failed: ${it.message}") }.getOrDefault(emptyList())
                .filter { ContentPrefs.allows(contentPrefs, emptyList(), listOf(it.name)) && !bars.hides(it.name) }.take(4)
                .forEach { out += Suggestion(Suggestion.Kind.Subreddit, "r/${it.name}", Format.count(it.subscribers), Feed.Subreddit(it.name)) }
            out
        }
        suggestions = local + live
    }
}

/** A new client ID means a different Reddit app: the old sign-in doesn't belong to it. */
fun MainViewModel.changeRedditClientId(v: String) {
    val id = v.trim()
    if (id == redditClientId) return
    prefs.redditSignOut()
    prefs.redditClientId = id.ifEmpty { null }
    redditClientId = id
    redditUser = null
    discover = discover.copy(subs = emptyList(), subsLoaded = false)
    AppLog.i(if (id.isEmpty()) "Reddit client ID removed" else "Reddit client ID set")
}

fun MainViewModel.redditSignOut() {
    // The lasting sign-in is withdrawn at Reddit as well, so a copy of it would be worth nothing. Without a connection it is only forgotten here.
    val refresh = prefs.redditRefresh
    val ua = getApplication<Application>().userAgent
    if (refresh != null) viewModelScope.launch(Dispatchers.IO) {
        val withdrawn = runCatching { RedditApi(prefs, RedGifsApi.clientFor(ua)).revoke(refresh) }.getOrDefault(false)
        AppLog.i(if (withdrawn) "Reddit withdrew the sign-in" else "Reddit couldn't be told to withdraw the sign-in; it is forgotten on this phone")
    }
    prefs.redditSignOut()
    SiteData.forget(getApplication(), "reddit.com", SiteData.REDDIT)
    redditUser = null
    discover = discover.copy(subs = emptyList(), subsLoaded = false)
    AppLog.i("Signed out of Reddit")
}

/** Subreddits the Reddit account has joined, for the shortcuts row. */
fun MainViewModel.loadSubreddits(force: Boolean = false) {
    if (sfw || prefs.redditRefresh == null) return
    if (discover.subsLoaded && !force) return
    viewModelScope.launch {
        val list = withContext(Dispatchers.IO) {
            runCatching { RedditApi(prefs, RedGifsApi.clientFor(getApplication<Application>().userAgent)).mySubreddits() }
                .onFailure { AppLog.w("Could not read your subreddits: ${it.message}") }.getOrNull()
        }
        if (list != null) discover = discover.copy(subs = list, subsLoaded = true)
    }
}

/** Shows RedGifs' related clips for [clip] in Discover. */
fun MainViewModel.openRelated(clip: Clip) {
    val id = clip.copyOf ?: clip.id
    if (OnlineSource.of(id) != OnlineSource.RedGifs) return
    player = null
    openFeed(Feed.Related(id, clip.user.ifBlank { "this clip" }))
    discoverRequests++
}

/** Whether [site] can be browsed right now: there is a connection, SFW mode is off, and the site lets you in. */
fun MainViewModel.canBrowseOnline(site: OnlineSource): Boolean =
    !offline && !sfw && (site != OnlineSource.RedGifs || signedIn) && (site != OnlineSource.Reddit || redditClientId.isNotBlank())

/** Opens a niche online, by its RedGifs name (as shown on a clip). */
fun MainViewModel.openNicheOnline(name: String) {
    val id = library.nicheId(name) ?: return say("“$name” is one of your own niches, so there's no RedGifs feed for it.")
    player = null
    openFeed(Feed.Niche(id, name))
    discoverRequests++
}

/** Opens one of your RedGifs collections as the site lists it. */
fun MainViewModel.openCollectionOnline(rgId: String, name: String) {
    player = null
    openFeed(Feed.Collection(rgId, name))
    discoverRequests++
}

/** Searches [source] for [query] (on Reddit: opens that subreddit; on FikFap: that hashtag). */
fun MainViewModel.searchOnline(query: String, source: OnlineSource = discover.feed.source) {
    player = null
    openFeed(feedFor(source, query))
    discoverRequests++
}

/** Opens a creator's (on Reddit: a user's) clips on [source]. */
fun MainViewModel.openPerformerOnline(name: String, source: OnlineSource = OnlineSource.RedGifs) {
    player = null
    openFeed(when (source) {
        OnlineSource.All -> Feed.AllSites(name)
        OnlineSource.RedGifs -> Feed.Performer(name)
        OnlineSource.Reddit -> Feed.fromQuery(source, "u/$name")
        OnlineSource.FikFap -> Feed.FikFapUser(name)
        OnlineSource.SexCom -> Feed.SexSearch(name)
        OnlineSource.EroMe -> Feed.fromQuery(source, "@$name")
        OnlineSource.FourChan -> Feed.ChanThreads(name)
    })
    discoverRequests++
}

/** Everything a page's answer depends on besides the feed, order and page: kept pages are only used again while this is the same. */
internal fun MainViewModel.pageSalt(d: DiscoverState): String = listOf(
    contentPrefs.sorted().joinToString(","), prefs.signedIn.toString(), redditUser.orEmpty(),
    // The mixed feeds are made from what you follow.
    // "Discover" draws anew each time it is opened.
    if (d.feed is Feed.Discover) d.openedAt.toString() else if (d.feed is Feed.MyNiches || d.feed is Feed.AllSites) (followedTags + d.niches.map { it.id } + siteFollows.toSortedMap().map { "${it.key}=${it.value}" }).joinToString(",") else "",
).joinToString("|")

/** The feed on screen again, asked from the site whatever was loaded before. */
fun MainViewModel.refreshDiscover() { pageCache.clear(); openFeed(discover.feed) }

/**
 * Loads the next page of the list on screen. Pages that leave nothing, whatever is hiding it, are gone past by itself, up to
 * [EMPTY_PAGES] in a row; asking again by hand goes on from there. [byScroll]: it is the scrolling that asks, which doesn't.
 */
fun MainViewModel.loadMoreDiscover(byScroll: Boolean = false) {
    if (!byScroll) emptyFrom = discover.pageStarts.size
    else if (discover.emptyEnd(emptyFrom) >= EMPTY_PAGES) return
    loadPage()
}
/** After so many pages in a row with nothing left of them, a list isn't loaded further by itself. */
const val EMPTY_PAGES = 7

private fun MainViewModel.loadPage() {
    val d = discover
    if (sfw) return // SFW mode: nothing is fetched from any site
    if (d.loading || !d.hasMore || d.feed.needsQuery) return
    val source = d.feed.source
    // Each source needs its own thing first: RedGifs a sign-in, Reddit a client ID, the others nothing.
    // The Online tab asks for it on screen; loading starts by itself once it's there.
    if (source == OnlineSource.RedGifs && !prefs.signedIn) return
    if (source == OnlineSource.Reddit && prefs.redditClientId.isNullOrBlank()) return
    discover = d.copy(loading = true, error = null, signIn = false)
    // The picture check gets ready meanwhile.
    if (d.items.isEmpty() && wantedHere().isNotEmpty()) viewModelScope.launch { PictureCheck.warm(getApplication()) }
    discoverJob = viewModelScope.launch {
        val next = d.page + 1
        val result = withContext(Dispatchers.IO) {
            runCatching {
                // What you disliked is known before the first list is filtered by it.
                runCatching { library.dislikes.now() }
                // A page that was loaded a short while ago is shown again without asking the site.
                val key = pageCache.key(d.feed, d.order, next, d.cursor, pageSalt(d))
                pageCache.get(key)?.let { it.copy(clips = it.clips.map(library::resolveNiches)) } ?: fetchPage(d, next).also { pageCache.put(key, it) }
            }
        }
        val failure = result.exceptionOrNull()
        // "Following" with no niche followed: "For you" takes its place until you follow one.
        if (d.feed == Feed.MyNiches && failure is NoNichesException) {
            noNiches = true
            discover = discover.copy(loading = false)
            openFeed(homeFeed(OnlineSource.RedGifs))
            return@launch
        }
        // "For you" with nothing in it (or refused by the site): show the general feed instead.
        if (d.feed == Feed.ForYou && next == d.firstPage && d.items.isEmpty() &&
            // A refusal counts too: if the sign-in really has lapsed, the general feed will say so.
            (result.getOrNull()?.clips?.isEmpty() == true || failure is HttpException || failure is AuthException)) {
            AppLog.w("For you: ${failure?.message ?: "empty"}; showing all of RedGifs instead")
            forYouUnavailable = true
            discover = discover.copy(loading = false)
            openFeed(Feed.Search(""))
            return@launch
        }
        result.onSuccess { pg ->
            takeDislikes()
            untilLearnt()
            val had = discover.whole().loaded
            // The content filter: clips labelled or tagged for an audience you switched off are left out, on every site; so are hidden tags and what you disliked.
            // RedGifs lists still pictures among its videos; they are left out unless asked for. Other sites' pictures are what those sites are for.
            val except = exempt(d.feed)
            val out = HashMap<String, Why>()
            pg.clips.forEach { c -> whyNot(c, source, except)?.let { out[c.id] = it } }
            val fresh = addedByPage(pg.clips, had.mapTo(HashSet()) { it.id }, unseenOnly, largestFirst) { isNew(it, d.openedAt) }
            // (Known to be looked at before they are listed: a clip isn't there for a moment and gone then.)
            if (!except.all) gate.expect(fresh.filter { it.id !in out })
            // A RedGifs clip an earlier page had from Reddit, by its ID alone: here with its labels.
            val bare = had.filter { it.stream == null }.associateBy { it.id }
            if (bare.isNotEmpty()) pg.clips.filter { it.stream != null && it.id in bare }.forEach { c -> putOnline(AllSites.join(bare.getValue(c.id), c)); whyNot(discover.loaded.first { it.id == c.id }, source, except)?.let { out[c.id] = it } }
            discover = discover.withPage(fresh, out).copy(page = next, cursor = pg.cursor,
                pages = if (pg.pages > 0) pg.pages else discover.pages,
                // A page can come back empty (no playable posts) and still have more behind it.
                hasMore = pg.hasMore && (pg.clips.isNotEmpty() || pg.cursor != null), loading = false)
            // A page with nothing left after filtering: go on to the next one (a few times at most).
            if (fresh.all { it.id in out } && pg.clips.isNotEmpty() && discover.hasMore && discover.emptyEnd(emptyFrom) < EMPTY_PAGES) loadPage()
            lookAgain()
            // Something that gave results is something to come back to.
            if (historyDays != 0 && next == d.firstPage && pg.clips.isNotEmpty()) HistoryEntry.of(d.feed, System.currentTimeMillis())?.let { e ->
                history = HistoryKeep.prune(HistoryEntry.add(history, e), historyDays, e.time)
                prefs.history = history
            }
            // The top of a followed profile's list, newest first: it has been looked at.
            if (next == 1) Creators.of(d.feed)?.let { c ->
                if (followsCreator(c) && d.order == (Creators.newestFirst(d.feed) ?: d.order)) { noteCreatorSeen(c, pg.clips.filter { it.id !in out }); creatorAskedAt[c.key] = System.currentTimeMillis() }
            }
            if (historyDays != 0 && source != OnlineSource.RedGifs && next == 1 && pg.clips.isNotEmpty() && d.feed.query.isNotBlank()) {
                prefs.addRecent(source.name, d.feed.query)
                recents = prefs.recent(source.name)
            }
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) return@onFailure
            if (e is AuthException) needsSignIn = true
            if (e is VerificationRequiredException) { prefs.pendingVerification = e.subject; verifyNeeded = true }
            AppLog.e("Online failed (${source.label}, ${AppLog.name(d.feed.title)}): ${e.message}",
                e.takeUnless { it is AuthException || it is HttpException || it is RedditAuthException || it is SiteBlockedException })
            discover = discover.copy(loading = false, error = friendly(e, source).replace("Sync failed", "Couldn't load"), 
                // Whatever RedGifs answered: with a session that has run out, what helps is the sign-in page.
                signIn = e is AuthException || (source == OnlineSource.RedGifs && Session.state(prefs) == Session.State.Expired))
        }
    }
}

/** After signing in again: what the account wasn't told is sent, and a list that had stopped for the sign-in loads on. */
fun MainViewModel.afterSignIn() {
    sendContentPrefs()
    syncHiddenTags(now = true)
    if (discover.signIn) loadMoreDiscover()
}

/** The clips shown where the list [of] ends ([DiscoverMix.after]); [loading] while they are asked for. [all]: with those taken [out] since. */
data class EndPicks(val of: String, val clips: List<Clip> = emptyList(), val loading: Boolean = false, val all: List<Clip> = clips, val out: Map<String, Why> = emptyMap()) {
    internal fun leaving(out: Map<String, Why>) = copy(clips = all.filter { it.id !in out }, out = out.filterKeys { id -> all.any { it.id == id } })
}

/** Which list the [EndPicks] belong to: a list opened again draws anew. */
internal fun endKey(d: DiscoverState) = "${d.feed}|${d.order}|${d.openedAt}"

/** Whether the list on screen is one that gets clips where it ends: a RedGifs list, other than Discover itself, that has run out. */
fun MainViewModel.endsWithPicks(d: DiscoverState = discover): Boolean = endSuggestions && !sfw && prefs.signedIn && d.feed.source == OnlineSource.RedGifs &&
    d.feed !is Feed.Discover && !d.feed.needsQuery && !d.loading && !d.hasMore && d.error == null && d.items.isNotEmpty()

/**
 * Asks for the clips shown where the list on screen ends, once per list. They come from a few of the tags and niches
 * its own clips have, weighed by what you like; a failure shows nothing, the list is complete without them.
 */
fun MainViewModel.loadEndPicks() {
    val d = discover
    if (!endsWithPicks(d)) return
    val key = endKey(d)
    if (endPicks?.of == key) return
    endPicks = EndPicks(key, loading = true)
    viewModelScope.launch {
        val picks = withContext(Dispatchers.IO) { runCatching { fetchEndPicks(d) }.onFailure { AppLog.w("Suggestions: ${it.message}") }.getOrDefault(emptyList()) }
        // (What was hidden while they were asked for goes too.)
        if (endPicks?.of == key) { picks.filter { p -> whyNot(p, OnlineSource.RedGifs) == null }.let { gate.expect(it); endPicks = EndPicks(key, it) }; lookAgain() }
    }
}

private suspend fun MainViewModel.fetchEndPicks(d: DiscoverState): List<Clip> {
    val s = state.value
    val now = System.currentTimeMillis()
    val taste = tasteFor?.takeIf { it.first == d.openedAt }?.second ?: Taste.of(Taste.events(s.clips, s.savedAt, library.seen.rows(), now, library.dislikes.now().said), now).also { tasteFor = d.openedAt to it }
    // What the list is of has just run out: asking it again would bring the same clips. What is hidden would bring none at all.
    val own = when (val f = d.feed) {
        is Feed.Tags -> f.tags
        is Feed.Niche -> listOf(f.name)
        is Feed.Search -> listOf(f.query)
        else -> emptyList()
    }.flatMap { listOf(Taste.key(Taste.Kind.Tag, it), Taste.key(Taste.Kind.Niche, it)) }.toSet() + barsNow().skip(taste, d.items)
    val sources = DiscoverMix.after(d.items, own, taste, d.openedAt)
    if (sources.isEmpty()) return emptyList()
    val extras = FeedExtras()
    val lists = withRedGifs(getApplication()) { api ->
        sources.map { source ->
            try {
                when (source.kind) {
                    Taste.Kind.Creator -> api.performerClips(source.label, OnlineOrder.New, 1, extras).clips.take(DiscoverMix.PER_SOURCE)
                    Taste.Kind.Niche -> (library.nicheId(source.label)?.let { api.nicheClips(it, OnlineOrder.Trending, 1, extras, count = DiscoverMix.PER_SOURCE) }
                        ?: api.searchClips(source.label, OnlineOrder.Trending, 1, extras, count = DiscoverMix.PER_SOURCE)).clips
                    Taste.Kind.Tag -> (searchIndex.tagNames[Suggest.norm(source.label)]?.let { api.tagClips(listOf(it), OnlineOrder.Trending, 1, extras, count = DiscoverMix.PER_SOURCE) }
                        ?: api.searchClips(source.label, OnlineOrder.Trending, 1, extras, count = DiscoverMix.PER_SOURCE)).clips
                }
            } catch (e: HttpException) { AppLog.w("Suggestions: ${source.kind}: ${e.message}"); emptyList() }
        }
    }
    library.learn(extras)
    val mine = s.clips.mapTo(HashSet()) { it.id }
    // The same filters as the list above them.
    val wanted = lists.map { l -> shownOnline(l.map(library::resolveNiches), OnlineSource.RedGifs) }
    val scored = DiscoverMix.afterPage(wanted, taste, d.items.mapTo(HashSet()) { it.id }) { it.id in mine || library.seen.before(it.id, d.openedAt) }
    val why = scored.mapNotNull { p -> p.why?.let { p.clip.id to DiscoverMix.reason(it) } }
    if (why.isNotEmpty()) withContext(Dispatchers.Main) { discoverWhy = discoverWhy + why }
    return scored.map { it.clip }
}

/** Page [next] of the feed on screen, from whichever site it belongs to. */
internal suspend fun MainViewModel.fetchPage(d: DiscoverState, next: Int): OnlinePage {
    suspend fun redgifs(load: suspend (RedGifsApi, FeedExtras) -> OnlinePage): OnlinePage {
        val extras = FeedExtras()
        val page = withRedGifs(getApplication()) { load(it, extras) }
        library.learn(extras)
        return page.copy(clips = page.clips.map(library::resolveNiches))
    }
    val http by lazy { RedGifsApi.clientFor(getApplication<Application>().userAgent) }
    return when (val f = d.feed) {
        is Feed.MyNiches -> {
            var followed = d.niches
            if (followed.isEmpty() && !d.nichesLoaded) {
                followed = withRedGifs(getApplication()) { it.followedNiches() }
                withContext(Dispatchers.Main) { discover = discover.copy(niches = followed, nichesLoaded = true) }
            }
            // Niches (followed on RedGifs) and tags (followed in the app) take turns alike.
            val tags = followedTags
            if (followed.isEmpty() && tags.isEmpty()) throw NoNichesException()
            val order = d.order.takeIf { it in f.orders } ?: OnlineOrder.Trending
            redgifs { api, x ->
                // A few clips from each in turn. One of them failing doesn't spoil the page; a lapsed sign-in still does.
                var failed: HttpException? = null
                val parts = NicheMix.plan(next, followed.map { "n:" + it.id } + tags.map { "t:$it" }).map { (key, p) ->
                    try {
                        if (key.startsWith("n:")) api.nicheClips(key.drop(2), order, p, x, count = NicheMix.PER_NICHE)
                        // A followed tag that exists is asked for exactly; followed words go through the text search.
                        else searchIndex.tagNames[Suggest.norm(key.drop(2))]?.let { api.tagClips(listOf(it), order, p, x, count = NicheMix.PER_NICHE) }
                            ?: api.searchClips(key.drop(2), order, p, x, count = NicheMix.PER_NICHE)
                    } catch (e: HttpException) { AppLog.w("My feed: ${AppLog.name(key)} page $p: ${e.message}"); failed = failed ?: e; null }
                }
                // All of them failing is an error to show (and to try again), not the end of the feed.
                failed?.let { if (parts.all { p -> p == null }) throw it }
                OnlinePage(NicheMix.mix(parts.map { it?.clips ?: emptyList() }, order), next, 0, more = parts.any { it != null && it.hasMore })
            }
        }
        is Feed.Discover -> {
            // What you like, as it stood when the list was opened: one list keeps to one reading of it.
            val taste = tasteFor?.takeIf { it.first == d.openedAt }?.second ?: run {
                val s = state.value
                val now = System.currentTimeMillis()
                Taste.of(Taste.events(s.clips, s.savedAt, library.seen.rows(), now, library.dislikes.now().said), now).also {
                    tasteFor = d.openedAt to it
                    withContext(Dispatchers.Main) { discoverWhy = emptyMap() }
                }
            }
            // What is followed has its own feed; what is hidden would only make for an empty turn.
            var followed = d.niches
            if (followed.isEmpty() && !d.nichesLoaded) {
                followed = withRedGifs(getApplication()) { it.followedNiches() }
                withContext(Dispatchers.Main) { discover = discover.copy(niches = followed, nichesLoaded = true) }
            }
            val skip = (followedTags.map { Taste.key(Taste.Kind.Tag, it) } + followed.map { Taste.key(Taste.Kind.Niche, it.name) }).toSet() + barsNow().skip(taste)
            val plan = DiscoverMix.plan(next, taste, skip, d.openedAt)
            if (plan.isEmpty()) throw NoTasteException()
            val mine = state.value.clips.mapTo(HashSet()) { it.id }
            var lists = emptyList<List<Clip>>()
            val page = redgifs { api, x ->
                // A few clips from each. One of them failing doesn't spoil the page; a lapsed sign-in still does.
                var failed: HttpException? = null
                val parts = plan.map { (source, p) ->
                    try {
                        when (source.kind) {
                            Taste.Kind.Creator -> api.performerClips(source.label, OnlineOrder.New, p, x).let { it.copy(clips = it.clips.take(DiscoverMix.PER_SOURCE)) }
                            Taste.Kind.Niche -> library.nicheId(source.label)?.let { api.nicheClips(it, OnlineOrder.Trending, p, x, count = DiscoverMix.PER_SOURCE) }
                                ?: api.searchClips(source.label, OnlineOrder.Trending, p, x, count = DiscoverMix.PER_SOURCE)
                            Taste.Kind.Tag -> searchIndex.tagNames[Suggest.norm(source.label)]?.let { api.tagClips(listOf(it), OnlineOrder.Trending, p, x, count = DiscoverMix.PER_SOURCE) }
                                ?: api.searchClips(source.label, OnlineOrder.Trending, p, x, count = DiscoverMix.PER_SOURCE)
                        }
                    } catch (e: HttpException) { AppLog.w("Discover: ${source.kind} page $p: ${e.message}"); failed = failed ?: e; null }
                }
                failed?.let { if (parts.all { p -> p == null }) throw it }
                lists = parts.map { it?.clips ?: emptyList() }
                OnlinePage(emptyList(), next, 0, more = parts.any { it != null && it.hasMore })
            }
            // Scored once the niches met on this page have their names, which is how the taste knows them.
            val scored = DiscoverMix.page(lists.map { it.map(library::resolveNiches) }, taste) { it.id in mine || library.seen.before(it.id, d.openedAt) }
            val why = scored.mapNotNull { s -> s.why?.let { s.clip.id to DiscoverMix.reason(it) } }
            if (why.isNotEmpty()) withContext(Dispatchers.Main) { discoverWhy = discoverWhy + why }
            page.copy(clips = scored.map { it.clip })
        }
        is Feed.ForYou -> redgifs { api, x -> api.forYou(next, x) }
        is Feed.Search -> redgifs { api, x -> api.searchClips(f.query, d.order, next, x) }
        is Feed.Tags -> redgifs { api, x -> api.tagClips(f.tags, d.order, next, x) }
        is Feed.Niche -> redgifs { api, x -> api.nicheClips(f.id, d.order, next, x) }
        is Feed.Performer -> redgifs { api, x -> api.performerClips(f.name, d.order, next, x) }
        is Feed.Collection -> redgifs { api, x -> api.collectionPage(f.id, next, x) }
        is Feed.Related -> redgifs { api, x -> api.relatedClips(f.clipId, next, x) }
        is Feed.RedditHome, is Feed.Subreddit, is Feed.RedditUser, is Feed.RedditSaved, is Feed.RedditUpvoted ->
            RedditApi(prefs, http).listing(f, d.order, d.cursor, next)
        is Feed.FikFapTag -> FikFapApi(http).tagPosts(f.tag, d.cursor, next)
        is Feed.FikFapUser -> FikFapApi(http).userPosts(f.name, d.cursor, next)
        is Feed.SexSearch -> SexComApi.orientation(contentPrefs).let { o -> if (f.query.isBlank()) SexComApi(http).popular(next, o) else SexComApi(http).search(f.query, next, o) }
        is Feed.EromeExplore -> EromeApi(http).explore(f.newest, d.cursor, next)
        is Feed.EromeSearch -> EromeApi(http).search(f.query, d.cursor, next)
        is Feed.EromeUser -> EromeApi(http).user(f.name, d.cursor, next)
        is Feed.ChanThreads -> FourChanApi(http, f.board).threads(f.query, d.cursor, next)
        is Feed.AllSites -> {
            val place = AllSites.decode(d.cursor)
            fun subsFor(page: Int) = AllSites.feeds(f.query, redGifs = prefs.signedIn, reddit = !prefs.redditClientId.isNullOrBlank(),
                personal = d.niches.isNotEmpty() || followedTags.isNotEmpty() || !d.nichesLoaded, follows = siteFollows, page = page)
            val subs = subsFor(next).filter { it.key !in place.done }
            val cursors = HashMap(place.cursors)
            val done = HashSet(place.done)
            var failed: Exception? = null
            var answered = 0
            val parts = subs.map { (key, sub) ->
                try {
                    val sd = d.copy(feed = sub, order = if (d.order in sub.orders) d.order else OnlineOrder.Trending, cursor = place.cursors[key])
                    // A list that is one of several on its site (something you follow) counts its own pages.
                    val turn = if ('|' in key) (siteFollows[sub.source]?.size ?: 1).coerceAtLeast(1).let { n -> (next - 1) * minOf(AllSites.FOLLOWS_PER_PAGE, n) / n + 1 } else next
                    val pg = try { fetchPage(sd, turn) } catch (e: NoNichesException) { fetchPage(sd.copy(feed = Feed.Search("")), next) }
                    if (pg.cursor != null) cursors[key] = pg.cursor else cursors.remove(key)
                    if (!pg.hasMore || (pg.clips.isEmpty() && pg.cursor == null)) done += key
                    answered++
                    pg.clips
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    // One list failing (site not set up, down, blocked) doesn't stop the others; it sits out the rest of this feed.
                    AppLog.w("All sites: ${sub.source.label} (${sub.title}) left out: ${e.message}")
                    done += key
                    failed = failed ?: e
                    emptyList()
                }
            }
            // Every list failing is an error to show (and to try again), not the end of the feed.
            failed?.let { if (answered == 0) throw it }
            // More to come while any list of this page or the next (other follows take their turn there) hasn't run out.
            val more = (subs + subsFor(next + 1)).any { it.key !in done }
            OnlinePage(AllSites.once(NicheMix.interleave(parts)), next, 0, cursor = AllSites.encode(AllSites.Place(cursors, done)), more = more)
        }
    }
}

/** Whether [query] is followed on [source] (sites without following of their own; kept in the app). */
fun MainViewModel.followsOn(source: OnlineSource, query: String): Boolean = siteFollows[source].orEmpty().any { it.equals(query.trim(), ignoreCase = true) }

fun MainViewModel.toggleSiteFollow(source: OnlineSource, query: String) {
    val q = query.trim()
    if (q.isEmpty()) return
    val now = siteFollows[source].orEmpty()
    prefs.setFollows(source.name, if (followsOn(source, q)) now.filter { !it.equals(q, ignoreCase = true) } else listOf(q) + now)
    siteFollows = siteFollows + (source to prefs.follows(source.name))
    AppLog.i("${source.label}: ${siteFollows[source]?.size ?: 0} followed")
}

/** 4chan's boards, for the row of boards (asked once). */
fun MainViewModel.loadChanBoards() {
    if (sfw || chanBoards.isNotEmpty()) return
    viewModelScope.launch {
        chanBoards = withContext(Dispatchers.IO) {
            runCatching { FourChanApi(RedGifsApi.clientFor(getApplication<Application>().userAgent)).boards() }
                .onFailure { AppLog.w("4chan's board list not read: ${it.message}") }.getOrDefault(emptyList())
        }
    }
}

fun MainViewModel.loadFollowedNiches(force: Boolean = false) {
    if (sfw) return
    if (discover.nichesLoaded && !force) return
    if (!prefs.signedIn) return
    viewModelScope.launch {
        val list = withContext(Dispatchers.IO) {
            runCatching { withRedGifs(getApplication()) { it.followedNiches() } }
                .onFailure { AppLog.w("Could not read followed niches: ${it.message}") }.getOrNull()
        }
        if (list != null) discover = discover.copy(niches = list, nichesLoaded = true)
        if (list != null) withContext(Dispatchers.IO) { library.learnNiches(list.associate { it.id to it.name }) }
    }
}

fun MainViewModel.movePlayer(delta: Int) {
    val p = player ?: return
    p.step(delta, ::passedOver)?.let { player = p.copy(index = it, version = null) }
}

fun MainViewModel.closePlayer() { player = null }

/**
 * A step out of the clip view to something of the clip's: its tags, creator, niche, collection or
 * related clips. The clip and the list behind it are remembered, so that Back from there returns to
 * the clip instead of to the list it was opened from.
 */
fun MainViewModel.fromPlayer(go: () -> Unit) {
    val p = player
    if (p != null) returnStack = (returnStack + MainViewModel.ReturnPoint(tabShown, discover, facet, query, filter, origin, collection, p)).takeLast(8)
    leavingPlayer = true
    try { go() } finally { leavingPlayer = false }
    // Nothing was opened after all (a niche of your own has no feed, say): nothing to come back from.
    if (p != null && player != null) returnStack = returnStack.dropLast(1)
}

/** Back, after such a step: the list as it was, less what has been hidden or filtered since, and the clip open on it again (or the next one, if it is hidden now). Returns the tab to show; null = nothing to go back to. */
fun MainViewModel.backToClip(): Int? {
    if (sfw) { returnStack = emptyList(); return null }
    val r = returnStack.lastOrNull() ?: return null
    returnStack = returnStack.dropLast(1)
    discoverJob?.cancel()
    val back = filtered(r.discover.copy(loading = false))
    emptyFrom = back.pageStarts.size
    gate.reset(); if (!exempt(back.feed).all) { gate.expect(back.items); if (r.player.browsed) gate.expectIds(r.player.ids) }
    discover = back
    facet = r.facet; query = r.query; filter = r.filter; origin = r.origin; collection = r.collection
    player = r.player
    settlePlayer(asked = true); lookAgain()
    return r.tab
}

fun MainViewModel.changeRedGifsPictures(v: Boolean) { if (v == redGifsPictures) return; prefs.redGifsPictures = v; redGifsPictures = v; openFeed(discover.feed) }

/** The setting: whether clips start without sound. */
fun MainViewModel.changePlayMuted(v: Boolean) { prefs.playMuted = v; startMuted = v; playMuted = v }
/** The sound button of the clip view: for every clip from then on, until the app is locked or started again ([forgetSound]). */
fun MainViewModel.muteForNow(v: Boolean) { playMuted = v }
/** The app was locked: clips start as the setting says again. */
fun MainViewModel.forgetSound() { playMuted = prefs.playMuted }

fun MainViewModel.changePlayerFill(v: Boolean) { prefs.playerFill = v; playerFill = v }
fun MainViewModel.changeHideButtons(ms: Int) { prefs.hideButtonsMs = ms; hideButtonsMs = prefs.hideButtonsMs }
fun MainViewModel.changeAndroidBar(v: Boolean) { prefs.androidBar = v; androidBar = v }
fun MainViewModel.changeNamesOnClip(v: Boolean) { prefs.namesOnClip = v; namesOnClip = v }
fun MainViewModel.changeQuickBlur(v: Boolean) { prefs.quickBlur = v; quickBlur = v }

fun MainViewModel.changePlayerInfo(v: Boolean) { prefs.playerInfo = v; playerInfo = v }

fun MainViewModel.changeChanSharp(v: String) { prefs.chanSharp = v; chanSharp = v }

fun MainViewModel.changeTripleTapSave(v: Boolean) { prefs.tripleTapSave = v; tripleTapSave = v }

fun MainViewModel.changeEndSuggestions(v: Boolean) { prefs.endSuggestions = v; endSuggestions = v; if (!v) endPicks = null }

fun MainViewModel.changePillOffset(o: androidx.compose.ui.geometry.Offset) { prefs.pillX = o.x; prefs.pillY = o.y; pillOffset = o }

fun MainViewModel.browse(f: Facet) {
    if (!leavingPlayer) returnStack = emptyList()
    query = ""
    filter = Filter.All
    player = null
    // A collection (or your likes) is what the Saved tab's title shows, so a tag can still be added to it.
    // A RedGifs collection that one of the app's is linked to is listed as that one.
    if (f.kind == Facet.Kind.Collection) return showScope(if (f.value == Library.WATCH_LIKES) Origin.Liked else Origin.All,
        f.value.takeIf { it != Library.WATCH_LIKES }?.let { id -> state.value.localCollections.firstOrNull { it.rgId == id }?.id ?: id })
    facet = f
    origin = Origin.All
    collection = null
}

/** What the Saved tab's title picks: everything, a kind of clip, or one collection. */
fun MainViewModel.showScope(o: Origin, col: String? = null) {
    origin = o
    collection = col
    if (facet?.kind == Facet.Kind.Collection) facet = null
}

/** Every filter off, the order and the search kept. */
fun MainViewModel.clearFilters() {
    facet = null
    adv = AdvFilters(sort = adv.sort)
    origin = Origin.All
    collection = null
    if (filter != Filter.All) filter = Filter.Saved
}

fun MainViewModel.shareToWhatsApp(clip: Clip) = shareToWhatsApp(listOf(clip))

/** Shares the selected clips (up to 30 at once) to WhatsApp. */
fun MainViewModel.shareSelectedToWhatsApp() {
    val byId = state.value.clips.associateBy { it.id }
    val clips = selection.mapNotNull(byId::get)
    selection = emptySet()
    shareToWhatsApp(clips)
}

/**
 * Asks before sending: every send starts with its videos muted and their opening blurred. That can be changed
 * for all of them or for one, and one can be edited first; then which WhatsApp, when there are two.
 */
fun MainViewModel.shareToWhatsApp(clips: List<Clip>) {
    if (clips.isEmpty()) return
    if (clips.size > WhatsAppShare.MAX_CLIPS) return say("WhatsApp takes up to ${WhatsAppShare.MAX_CLIPS} clips at a time. Select fewer.")
    val apps = WhatsAppShare.installed(getApplication())
    val items = clips.map { ShareItem(it) }
    val subtrackt = subtracktTakes(items)
    if (apps.isEmpty() && !subtrackt) return say("WhatsApp isn't installed in this profile. Inside Secure Folder, add WhatsApp to Secure Folder too.")
    whenItsYou(if (subtrackt) "Share" else "Share to WhatsApp") { shareChoice = MainViewModel.ShareChoice(items, apps, subtrackt) }
}

/** RedGifs is known not to have the clip any more: its link would lead nowhere. */
private fun MainViewModel.removedOnline(id: String) = state.value.failures[id]?.dead == true

/** Whether the Subtrackt on this phone takes these clips as they would go now (links, files or both). */
private fun MainViewModel.subtracktTakes(items: List<ShareItem>) =
    SubtracktShare.canTake(getApplication(), SubtracktShare.shape(SubtracktShare.plan(items, ::removedOnline)))

/**
 * Sends what the question holds. To WhatsApp, as each clip is set there. To Subtrackt ([pkg] is its package), a RedGifs
 * video as its link and anything else as the file as it is: the sound and blur switches are WhatsApp's.
 */
fun MainViewModel.shareTo(pkg: String) {
    val items = shareChoice?.items ?: return
    if (sharing) return
    val subtrackt = pkg == SubtracktShare.pkg
    val plan = if (subtrackt) SubtracktShare.plan(items, ::removedOnline) else null
    // The files that are made ready: for Subtrackt only what doesn't go as a link, untouched.
    val files = plan?.files?.map { it.copy(mute = false, blur = false) } ?: items
    val to = if (subtrackt) SubtracktShare.LABEL else "WhatsApp"
    shareChoice = null
    sharing = true
    val ids = items.map { it.clip.id }
    shareJob = viewModelScope.launch {
        try {
            val uris = if (files.isEmpty()) emptyList()
                else WhatsAppShare.prepare(getApplication(), files) { done -> if (files.size > 1) shareProgress = done to files.size }
            // Left or locked while the clips were made ready: the other app is not opened over that; the send waits for you.
            if (!RedGrabApp.inFront || AppLock.locked) shareReady = MainViewModel.ShareReady(pkg, uris, ids, plan?.links.orEmpty())
            else { if (plan != null) SubtracktShare.send(getApplication(), plan.links, uris) else WhatsAppShare.send(getApplication(), pkg, uris); noteShared(ids) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            AppLog.i("Share to $to cancelled")
        } catch (e: Exception) {
            AppLog.e("Share to $to failed: ${e.message}", e.takeUnless { it is HttpException })
            // Nothing is sent when the blur or the copy without sound can't be made.
            say(when (e) {
                is BlurFailed -> "Couldn't blur the clip. Not sent."
                is MuteFailed -> "Couldn't mute the clip. Not sent."
                else -> friendly(e).replace("Sync failed", "Share failed")
            })
        } finally {
            sharing = false
            shareProgress = null
            items.forEach { it.edited?.delete() }
        }
    }
}

/** Stops making the clips ready; nothing is sent. */
fun MainViewModel.cancelSharing() { shareJob?.cancel() }

private fun MainViewModel.shareItems(change: (ShareItem) -> ShareItem) {
    // An edit goes to Subtrackt as a file where the clip's link went before: asked again whether it takes that.
    shareChoice = shareChoice?.let { c -> c.items.map(change).let { c.copy(items = it, subtrackt = subtracktTakes(it)) } }
}

/** The switches above the list: for every clip of this send. */
fun MainViewModel.muteShare(v: Boolean) = shareItems { it.copy(mute = v) }
fun MainViewModel.blurShare(v: Boolean) = shareItems { it.copy(blur = v) }
/** One clip of the send, set apart from the rest. */
fun MainViewModel.muteShare(id: String, v: Boolean) = shareItems { if (it.clip.id == id) it.copy(mute = v) else it }
fun MainViewModel.blurShare(id: String, v: Boolean) = shareItems { if (it.clip.id == id) it.copy(blur = v) else it }

/** Opens the editor on one clip of the send. What it makes goes in the clip's place this once; the library is left as it is. */
fun MainViewModel.editForShare(id: String) {
    val c = shareChoice?.items?.firstOrNull { it.clip.id == id }?.clip ?: return
    if (c.isImage) return
    if (c.id !in state.value.saved) return say(if (c.id in state.value.cloudOnly) "Download it to the phone first, then edit it." else "Save the clip first, then edit it.")
    player = null
    shareEditing = id
    editing = c
}

/** The editor's result [file] (already kept with [WhatsAppShare.keepEdit]) for the clip that was opened from the send. */
fun MainViewModel.useForShare(file: java.io.File, p: EditParams, sourceMs: Long) {
    val id = shareEditing
    if (id == null || shareChoice?.items?.none { it.clip.id == id } != false) { file.delete(); return closeEditor() }
    shareItems {
        if (it.clip.id != id) it
        else { it.edited?.delete(); it.copy(edited = file, note = p.describe(sourceMs), mute = p.mute) }
    }
    closeEditor()
}

fun MainViewModel.cancelShareChoice() {
    shareChoice?.items?.forEach { it.edited?.delete() }
    shareChoice = null
}

/** Sends what was made ready while the app was out of sight. */
fun MainViewModel.sendReady() {
    val r = shareReady ?: return
    // SFW mode may have come on while the app was away (it does after five minutes, if set so).
    whenItsYou("Share to ${r.label}") {
        shareReady = null
        runCatching {
            if (r.pkg == SubtracktShare.pkg) SubtracktShare.send(getApplication(), r.links, r.uris) else WhatsAppShare.send(getApplication(), r.pkg, r.uris)
        }.onSuccess { noteShared(r.ids) }.onFailure { AppLog.e("Share to ${r.label} failed: ${it.message}"); say("Share failed") }
    }
}

fun MainViewModel.dropReady() { shareReady = null }
