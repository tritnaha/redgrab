package app.redgrab.ui

import app.redgrab.*
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Category
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.LocalContentColor
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import app.redgrab.NicheInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.Clip
import app.redgrab.Feed
import app.redgrab.Format
import app.redgrab.MainViewModel
import app.redgrab.OnlineOrder
import app.redgrab.OnlineSource
import coil3.compose.AsyncImage

/**
 * Online browsing, one site at a time (switch in the title): RedGifs (the niches you follow,
 * search, a creator's clips, "related"), Reddit (front page, subreddits, your saved and upvoted
 * posts), FikFap (a hashtag or a user) and sex.com (GIF search). Nothing here is saved until
 * you save it; saved or liked clips are marked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(vm: MainViewModel, onSignIn: () -> Unit, onOpenSettings: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val queued by vm.queued.collectAsStateWithLifecycle()
    val d = vm.discover
    val source = d.feed.source
    // Kept in the view model, so the place in a feed survives a visit to another tab.
    val grid = vm.onlineGrid
    androidx.compose.runtime.DisposableEffect(vm) { vm.onlineShown = true; onDispose { vm.onlineShown = false } }
    val keyboard = LocalSoftwareKeyboardController.current
    var query by rememberSaveable(d.feed) { mutableStateOf(d.feed.query) }
    val byId = remember(s.clips) { s.clips.associateBy { it.id } }
    // For the themes' marks: the order collections are listed in gives each its colour.
    val shelfOrder = remember(s.shelves) { s.shelves.map { it.id } }
    val home = d.feed == vm.homeFeed(source)
    // What each site needs before anything can load: RedGifs a sign-in, Reddit a client ID.
    val ready = when (source) {
        OnlineSource.All -> true
        OnlineSource.RedGifs -> vm.signedIn
        OnlineSource.Reddit -> vm.redditClientId.isNotBlank()
        else -> true
    }

    LaunchedEffect(ready, vm.sfw, source, vm.redditUser) {
        if (ready && !vm.sfw) {
            if (source == OnlineSource.RedGifs) vm.loadFollowedNiches()
            if (source == OnlineSource.RedGifs || source == OnlineSource.All) vm.ensureSearchIndex()
            if (source == OnlineSource.Reddit) vm.loadSubreddits()
            if (source == OnlineSource.FourChan) vm.loadChanBoards()
            if (d.items.isEmpty() && !d.loading && d.error == null) vm.loadMoreDiscover(byScroll = true)
        }
    }
    // Load the next page shortly before the end of the list.
    val nearEnd by remember { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 9 } }
    LaunchedEffect(nearEnd, d.items.size) { if (nearEnd && d.items.isNotEmpty()) vm.loadMoreDiscover(byScroll = true) }
    LaunchedEffect(nearEnd, vm.endsWithPicks(d), d.openedAt) { if (nearEnd) vm.loadEndPicks() }
    // A different feed, order or page starts at the top; coming back to the same one doesn't.
    LaunchedEffect(d.feed, d.order, d.firstPage) {
        val key = Triple(d.feed, d.order, d.firstPage)
        if (vm.onlineGridFor != key) { if (vm.onlineGridFor != null) grid.scrollToItem(0); vm.onlineGridFor = key }
    }
    // Where a RedGifs list ends, a few clips picked for it follow (none of them in the list itself).
    val ends = vm.endsWithPicks(d)
    val picks = remember(vm.endPicks, d.items, ends) {
        val own = d.items.mapTo(HashSet()) { it.id }
        vm.endPicks?.takeIf { ends && it.of == app.redgrab.endKey(d) }?.clips?.filter { it.id !in own } ?: emptyList()
    }
    // The grid's rows after the list's own clips: the line that says how the list stands, then the picks under their heading.
    val picksWait = ends && vm.endPicks?.takeIf { it.of == app.redgrab.endKey(d) }?.loading == true
    val afterRows = 1 + (if (picksWait) 1 else 0) + (if (picks.isNotEmpty()) 1 + picks.size else 0)
    val spot = followClipView(vm, grid, remember(d.items, picks) { (d.items + picks).map { it.id } }) { at, total ->
        val head = (total - d.items.size - afterRows).coerceAtLeast(0)
        if (at < d.items.size) head + at else head + d.items.size + (afterRows - picks.size) + (at - d.items.size)
    }

    // Not while Back leads to a clip you left (see MainActivity): that comes first, whichever handler was set up last.
    BackHandler(enabled = !home && vm.returnStack.isEmpty()) { vm.openFeed(vm.homeFeed(source)) }
    var showPrefs by remember { mutableStateOf(false) }
    var showTopics by remember { mutableStateOf(false) }
    if (showTopics) TopicsSheet(vm, source) { showTopics = false }
    var showHistory by remember { mutableStateOf(false) }
    // The search box has the cursor: with nothing typed, the last few searches stand under it.
    var searchFocused by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    // The profiles you follow on the site that is open (on "All sites": on every site).
    val creators = remember(vm.siteFollows, vm.discover.feed.source) { vm.creators(vm.discover.feed.source) }
    // The list of what you follow that is open: "niches", "tags", "creators", or none.
    var followedOpen by remember { mutableStateOf<String?>(null) }
    when (followedOpen) {
        "creators" -> {
            // Their sites are asked for what is new when the list opens (each profile again after a while).
            LaunchedEffect(Unit) { vm.checkCreators(vm.discover.feed.source) }
            val open = Creators.of(vm.discover.feed)?.key
            FollowedSheet("Creators", "Find a creator", vm.sfw, onClose = { followedOpen = null }, sorted = false,
                busy = if (vm.creatorsChecking) "Checking for new clips…" else null,
                entries = Creators.sorted(creators, vm.creatorFresh).map { c ->
                    Followed(c.key, if (vm.discover.feed.source == OnlineSource.All) "${c.label} · ${c.source.label}" else c.label, null, c.key == open,
                        note = vm.creatorFresh[c.key]?.label) { vm.openCreator(c) }
                })
        }
        "niches" -> FollowedSheet("Niches you follow", "Find a niche", vm.sfw, onClose = { followedOpen = null },
            entries = vm.discover.niches.map { n -> Followed(n.id, n.name, n.thumb, (vm.discover.feed as? Feed.Niche)?.id == n.id) { vm.openFeed(Feed.Niche(n.id, n.name)) } })
        "tags" -> FollowedSheet("Tags you follow", "Find a tag", vm.sfw, onClose = { followedOpen = null },
            entries = vm.followedTags.map { t ->
                val f = vm.discover.feed
                Followed(t, "#$t", null, (f is Feed.Search || f is Feed.Tags) && f.query.equals(t, ignoreCase = true)) { vm.openFeed(vm.feedFor(OnlineSource.RedGifs, t)) }
            })
    }
    if (showHistory) HistorySheet(vm) { showHistory = false }
    if (showPrefs) ContentPrefsDialog(vm) { showPrefs = false }
    // What was left out of this list, and why.
    var showHidden by remember { mutableStateOf(false) }
    if (showHidden && !vm.sfw) HiddenHereSheet(vm, onFilter = { showPrefs = true }) { showHidden = false }
    LaunchedEffect(vm.sfw) { if (vm.sfw) showHidden = false }
    // A picked clip that was taken out of the list, or of what follows where it ends, isn't picked any more.
    LaunchedEffect(d.out, vm.endPicks?.out) { val out = d.out.keys + vm.endPicks?.out?.keys.orEmpty(); if (vm.onlinePicked.any { it in out }) vm.onlinePicked -= out }

    val l = look
    val m = gridMetrics(vm.wall, l)
    // A theme with a top of its own lays the same parts out its own way (see HeadParts), some of them above the tabs.
    val themed = l.head != Head.Classic
    val basePad = LocalNavPad.current
    var dockPx by remember { mutableIntStateOf(0) }
    val navPad = basePad + with(LocalDensity.current) { dockPx.toDp() }
    // The even grid: one height for every tile, whatever pixel its column got (see evenTile).
    val columns = gridColumns(vm.columns)
    val sidePx = with(LocalDensity.current) { m.side.roundToPx() }
    val gapPx = with(LocalDensity.current) { m.gap.roundToPx() }
    val even by remember(vm.wall, columns, sidePx, gapPx) { derivedStateOf { if (vm.wall) 0 else evenTile(grid.layoutInfo.viewportSize.width, columns, sidePx, gapPx) } }
    // A tile that has been in view for about a second counts as shown (at least half of it; not while the clip view,
    // the editor or another screen is in front, and not behind the lock).
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val listed by androidx.compose.runtime.rememberUpdatedState(d.items + picks)
    LaunchedEffect(grid, d.openedAt) {
        val dwell = Dwell(); val blurred = Dwell()
        while (true) {
            kotlinx.coroutines.delay(250)
            val front = vm.player == null && vm.editing == null && !vm.sfw && !vm.nicheBrowserOpen && !app.redgrab.AppLock.locked &&
                life.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            if (!front) { dwell.pause(); blurred.pause(); continue }
            val info = grid.layoutInfo
            val inView = info.visibleItemsInfo.mapNotNull { item ->
                val top = item.offset.y
                val bottom = top + item.size.height
                (item.key as? String)?.takeIf { (minOf(bottom, info.viewportEndOffset) - maxOf(top, info.viewportStartOffset)) * 2 >= item.size.height }
            }
            // (A plain tile hasn't shown its clip: its second begins when it does. A blurred one has a second of its own.)
            val now = android.os.SystemClock.uptimeMillis()
            val due = dwell.tick(inView.filterTo(HashSet()) { vm.gate.check(it) == ClipCheck.Fine }, now)
            if (due.isNotEmpty()) vm.noteShown(listed.filter { it.id in due })
            val passed = blurred.tick(inView.filterTo(HashSet(), vm.gate::blurred), now)
            if (passed.isNotEmpty()) vm.notePassed(listed.filter { it.id in passed })
        }
    }
    // Counting taps on a preview: which clip, how many so far, and the wait for a further one.
    val tapScope = rememberCoroutineScope()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var tapId by remember { mutableStateOf<String?>(null) }
    var tapCount by remember { mutableStateOf(0) }
    var tapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // Long press picks clips to save together; while some are picked the bar stays and Back lets go of them.
    val picking = vm.onlinePicked.isNotEmpty()
    BackHandler(picking) { vm.onlinePicked = emptySet() }
    // Where the controls and search are (see ListLayout). Search that isn't a field is opened from its icon and closed again.
    // A theme with a top of its own keeps its own places for them.
    val controls = if (themed) ListLayout.ROWS else vm.controls
    val searchAt = if (themed) ListLayout.FIELD else vm.searchAt
    // A theme with a top of its own keeps the row it was drawn with: every filter a chip.
    val filterRow = if (themed) ListLayout.FULL_ROW else vm.filterRow
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val searchShown = searchAt == ListLayout.FIELD || searchOpen
    BackHandler(searchOpen && searchAt != ListLayout.FIELD) { searchOpen = false; vm.suggest("") }
    var showList by remember { mutableStateOf(false) }
    val bars = rememberChromeScroll(grid, pinned = picking || (searchOpen && searchAt != ListLayout.FIELD))
    val confirmIdentity = LocalConfirmIdentity.current
    var barMenu by remember { mutableStateOf(false) }
    var showView by remember { mutableStateOf(false) }
    if (showView) ViewSheet(vm) { showView = false }

    // Shortcuts: on RedGifs "For you" and the general feed; on Reddit your saved and upvoted posts and the
    // subreddits you joined; elsewhere what you opened recently.
    val shortcuts = remember(source, d.subs, vm.recents, vm.redditUser) {
        val mine = if (source == OnlineSource.Reddit && vm.redditUser != null) listOf(Feed.RedditSaved, Feed.RedditUpvoted) else emptyList()
        val recent = when (source) {
            OnlineSource.RedGifs -> listOf(Feed.MyNiches, Feed.Discover, Feed.ForYou, Feed.Search(""))
            // What these sites list by themselves, then what you opened recently.
            OnlineSource.EroMe -> listOf(Feed.EromeExplore(false), Feed.EromeExplore(true)) + vm.recents.map { Feed.fromQuery(source, it) }
            OnlineSource.SexCom -> listOf(Feed.SexSearch("")) + vm.recents.map { Feed.fromQuery(source, it) }
            else -> vm.recents.map { Feed.fromQuery(source, it) }
        }
        (mine + recent + d.subs.map { Feed.Subreddit(it) }).distinctBy { it.title.lowercase() }.filter { !it.needsQuery }
    }
    val hint = when (source) {
        OnlineSource.All -> "Search all sites"
        OnlineSource.RedGifs -> "Search RedGifs (tags, words)…"
        OnlineSource.Reddit -> "Subreddit, or u/name"
        OnlineSource.FikFap -> "Hashtag, or @user"
        OnlineSource.SexCom -> "Search GIFs"
        OnlineSource.EroMe -> "Search, or @user"
        OnlineSource.FourChan -> "Search /${(d.feed as? Feed.ChanThreads)?.board ?: "gif"}/ threads"
    }
    val search: () -> Unit = { keyboard?.hide(); vm.suggest(""); vm.openFeed(vm.feedFor(source, query)) }
    val searchTools: @Composable RowScope.() -> Unit = {
        if (vm.history.isNotEmpty()) IconButton(onClick = { showHistory = true }) { Icon(Icons.Default.History, "History") }
        IconButton(onClick = { vm.loadTopics(); showTopics = true }) { Icon(Icons.Default.Category, "Categories") }
    }
    // While typing: things that exist and match (tags and niches from the lists kept on the phone).
    val suggestions: @Composable () -> Unit = {
        // Nothing typed yet: the last few things opened here, newest first. A tap opens one again.
        val last = if (searchFocused && query.isBlank() && vm.suggestions.isEmpty()) HistoryKeep.last(vm.history, source) else emptyList()
        if (last.isNotEmpty()) {
            Column(Modifier.padding(horizontal = m.head).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                last.forEach { e ->
                    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open again") { keyboard?.hide(); focusManager.clearFocus(); searchOpen = false; vm.openHistory(e) }.padding(start = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.History, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(e.label, Modifier.weight(1f).padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (source == OnlineSource.All) Text(e.source.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        IconButton(onClick = { vm.forgetHistory(e) }) { Icon(Icons.Default.Close, "Remove ${e.label}", Modifier.size(18.dp)) }
                    }
                }
            }
        }
        if (vm.suggestions.isNotEmpty()) {
            Column(Modifier.padding(horizontal = m.head).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                vm.suggestions.forEach { sug ->
                    Row(Modifier.fillMaxWidth().clickable { keyboard?.hide(); vm.suggest(""); searchOpen = false; vm.openFeed(sug.feed) }.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(sug.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(sug.kind.word, sug.detail).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }
    val followsNiches = source == OnlineSource.RedGifs && d.niches.isNotEmpty()
    val onNiche = d.niches.any { it.id == (d.feed as? Feed.Niche)?.id }
    val followsTags = source == OnlineSource.RedGifs && vm.followedTags.isNotEmpty()
    val onTag = (d.feed is Feed.Search || d.feed is Feed.Tags) && vm.followedTags.any { it.equals(d.feed.query, ignoreCase = true) }
    val onCreator = Creators.of(d.feed)?.let { c -> creators.any { it.key == c.key } } == true
    val feedChips: @Composable () -> Unit = {
        CompactTouch {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = m.head)) {
                items(shortcuts, key = { it.title }) { f -> FilterChip(d.feed == f, { vm.openFeed(f) }, { Text(f.title, maxLines = 1) }) }
                // What you follow, each as one chip that opens a list to search (a long row of them was no way to find one).
                if (followsNiches) item(key = "followed-niches") {
                    FilterChip(onNiche, { followedOpen = "niches" }, { Text("Niches · %,d".format(d.niches.size), maxLines = 1) },
                        trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
                }
                if (followsTags) item(key = "followed-tags") {
                    FilterChip(onTag, { followedOpen = "tags" },
                        { Text("Tags · %,d".format(vm.followedTags.size), maxLines = 1) }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
                }
                if (creators.isNotEmpty()) item(key = "followed-creators") {
                    FilterChip(onCreator, { followedOpen = "creators" }, { Text("Creators · %,d".format(creators.size), maxLines = 1) },
                        trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
                }
                // Every niche on RedGifs, to look through, search and follow.
                if (source == OnlineSource.RedGifs) item(key = "browse-niches") {
                    AssistChip(onClick = vm::openNicheBrowser, label = { Text("Browse niches") }, leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(16.dp)) })
                }
            }
        }
    }
    val inNiches = vm.nicheBrowserOpen && source == OnlineSource.RedGifs
    // Nothing to search or pick while the feed is held back, or while the list of niches (with a search of its own) is open.
    val held = !ready || vm.sfw || vm.offline || inNiches
    val name = if (inNiches) "Niches" else if (home) source.label else d.feed.title
    // A niche's own list: which one it is, and whether you follow it, stay in the top bar.
    val nicheHere = (d.feed as? Feed.Niche)?.takeIf { !inNiches }?.let { f ->
        d.niches.firstOrNull { it.id == f.id } ?: vm.nicheBrowse?.items?.firstOrNull { it.id == f.id } ?: NicheInfo(f.id, f.name, null, 0, 0)
    }
    val followingHere = nicheHere != null && vm.follows(nicheHere.id)
    val sub = listOfNotNull(if (home) "Online" else source.label, d.order.label.takeIf { d.feed.orders.isNotEmpty() }, "Following".takeIf { followingHere }).joinToString(" · ")
    val sourceItems: @Composable (close: () -> Unit) -> Unit = { close ->
        OnlineSource.entries.forEach { o ->
            DropdownMenuItem(
                text = { Text(o.label) },
                onClick = { close(); vm.changeSource(o) },
                trailingIcon = { if (o == source) Icon(Icons.Default.Check, "Selected") },
            )
        }
    }
    val tools: @Composable RowScope.() -> Unit = {
        // Follow the niche from the top bar: it is back on any scroll up, the row at the head of the list is not.
        if (nicheHere != null && !held && d.nichesLoaded) IconButton(onClick = { vm.toggleFollow(nicheHere, tell = true) }, enabled = nicheHere.id !in vm.followBusy) {
            Icon(if (followingHere) Icons.Default.CheckCircle else Icons.Default.AddCircleOutline, if (followingHere) "Unfollow ${nicheHere.name}" else "Follow ${nicheHere.name}")
        }
        if (searchAt == ListLayout.ICON && !vm.sfw) IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) vm.suggest("") }) { Icon(Icons.Default.Search, "Search") }
        // SFW in the same place as on the Saved tab. Turning it off asks for the phone's unlock. (Floating search takes it along; while it is on it shows here.)
        if (searchAt != ListLayout.FLOATING || vm.sfw || vm.floating == ListLayout.CORNER) IconButton(onClick = { if (vm.sfw) confirmIdentity("Turn off SFW mode") { ok -> if (ok) vm.changeSfw(false) } else vm.changeSfw(true) }) {
            Icon(if (vm.sfw) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                if (vm.sfw) "SFW mode on (tap to turn off)" else "Turn on SFW mode", tint = if (vm.sfw) RgAmber else LocalContentColor.current)
        }
        Box {
            IconButton(onClick = { barMenu = true }) { Icon(Icons.Default.MoreVert, "Filter and view") }
            DropdownMenu(barMenu, { barMenu = false }) {
                // The content filter: applies to every site, and is the same setting as in Settings.
                if (!vm.sfw) DropdownMenuItem(text = { Text("Filter: what to show") },
                    leadingIcon = { Icon(Icons.Default.Tune, null) }, onClick = { barMenu = false; showPrefs = true })
                if (!vm.sfw && d.hidden > 0) DropdownMenuItem(text = { Text("Hidden · %,d".format(d.hidden)) },
                    leadingIcon = { Icon(Icons.Default.VisibilityOff, null) }, onClick = { barMenu = false; showHidden = true })
                DropdownMenuItem(text = { Text("View") }, leadingIcon = { Icon(Icons.Default.GridView, null) }, onClick = { barMenu = false; showView = true })
                // Pages loaded in the last ten minutes are shown again as they were; this asks the site.
                if (!vm.sfw) DropdownMenuItem(text = { Text("Refresh") }, leadingIcon = { Icon(Icons.Default.Refresh, null) }, onClick = { barMenu = false; vm.refreshDiscover() })
            }
        }
    }
    // The feeds to pick from stand at the top as labels where the theme has labels; elsewhere they are its row of chips.
    val asLabels = l.head == Head.Labels || l.head == Head.Slim
    val parts = if (!themed) null else HeadParts(
        name = name, subs = listOf(if (d.hidden > 0 && !vm.sfw) "$sub · %,d hidden".format(d.hidden) else sub), online = true,
        back = if (inNiches) vm::closeNicheBrowser else if (!home) ({ vm.openFeed(vm.homeFeed(source)) }) else null, backLabel = if (inNiches) "Back" else "Back to all",
        nameLeads = true, nameMenu = { open, close -> DropdownMenu(open, close) { sourceItems(close) } },
        labels = if (!asLabels || held) emptyList() else buildList {
            shortcuts.forEach { f -> add(HeadLabel(f.title, on = d.feed == f) { vm.openFeed(f) }) }
            if (followsNiches) add(HeadLabel("Niches", d.niches.size, on = onNiche, menu = true) { followedOpen = "niches" })
            if (followsTags) add(HeadLabel("Tags", vm.followedTags.size, on = onTag, menu = true) { followedOpen = "tags" })
            if (creators.isNotEmpty()) add(HeadLabel("Creators", creators.size, on = onCreator, menu = true) { followedOpen = "creators" })
            if (source == OnlineSource.RedGifs) add(HeadLabel("Browse niches") { vm.openNicheBrowser() })
        },
        actions = tools,
        searchable = !held, query = query, onQuery = { query = it; vm.suggest(it) }, hints = listOf(hint), onSearch = search, onCloseSearch = { vm.suggest("") },
        onSearchFocus = { searchFocused = it },
        searchTools = searchTools, suggestions = suggestions,
        chips = if (asLabels || held || (shortcuts.isEmpty() && creators.isEmpty())) null else feedChips,
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.nestedScroll(bars.nestedScrollConnection),
        topBar = {
            if (picking) TopAppBar(
                expandedHeight = TopBarHeight, scrollBehavior = bars,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                    scrolledContainerColor = MaterialTheme.colorScheme.primaryContainer),
                navigationIcon = { IconButton(onClick = { vm.onlinePicked = emptySet() }) { Icon(Icons.Default.Close, "Cancel selection") } },
                title = { Text("%,d selected".format(vm.onlinePicked.size), style = MaterialTheme.typography.titleMedium) },
                actions = {
                    // One clip: what about it you don't want to see. (Also where it is only blurred: then it is hidden for certain.)
                    (d.items + picks).filter { it.id in vm.onlinePicked }.singleOrNull()?.takeIf(vm::canDislike)?.let { c ->
                        IconButton(onClick = { vm.askDislike(c); vm.onlinePicked = emptySet() }) { Icon(Icons.Default.ThumbDown, "Dislike") }
                    }
                    IconButton(onClick = { val ids = vm.onlinePicked; vm.onlinePicked = emptySet(); vm.shareToWhatsApp((d.items + picks).filter { it.id in ids }) }) {
                        Icon(Icons.AutoMirrored.Filled.Send, if (vm.subtracktThere) "Share" else "Share to WhatsApp")
                    }
                    Button(onClick = { val ids = vm.onlinePicked; vm.saveOnlineMany((d.items + picks).filter { it.id in ids }) }, modifier = Modifier.padding(end = 8.dp)) {
                        Text("Save %,d".format(vm.onlinePicked.size))
                    }
                },
            ) else if (parts != null) ListHead(parts, bars.state)
            else TopAppBar(
                expandedHeight = TopBarHeight, scrollBehavior = bars,
                // Accent-coloured header: you always know this is the online side.
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    scrolledContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    actionIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                actions = tools,
                navigationIcon = {
                    if (vm.nicheBrowserOpen && source == OnlineSource.RedGifs) IconButton(onClick = vm::closeNicheBrowser) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    else if (!home) IconButton(onClick = { vm.openFeed(vm.homeFeed(source)) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to all") }
                },
                title = {
                    // The title is the source switch: tap it to pick another site. With the controls "in the title" it opens
                    // all of them, and the line under it says what is set.
                    var menu by remember { mutableStateOf(false) }
                    val inTitle = controls == ListLayout.TITLE
                    val set = onlineFiltersOn(vm, source, unseenToo = true)
                    Box {
                        Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = if (inTitle) "Site, feed, order and filters" else "Choose site") { if (inTitle) showList = true else menu = true },
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(if (inTitle && !inNiches) d.feed.title.ifBlank { source.label } else name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (!inTitle) sub else listOfNotNull(source.label, d.order.label.takeIf { d.feed.orders.isNotEmpty() }, "Following".takeIf { followingHere },
                                        (if (set == 1) "1 filter" else "$set filters").takeIf { set > 0 }).joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    // Clips left out of this feed: said here, in no row of its own. A tap says which, and why.
                                    if (d.hidden > 0 && !vm.sfw) Text(" · %,d hidden".format(d.hidden),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                                        modifier = Modifier.clickable(onClickLabel = "What was hidden") { showHidden = true })
                                }
                            }
                            Icon(Icons.Default.ArrowDropDown, "Choose source")
                        }
                        DropdownMenu(menu, { menu = false }) { sourceItems { menu = false } }
                    }
                },
            )
        },
    ) { pad ->
        // What stands in for the feed when it can't be shown.
        val notice = Modifier.padding(pad).padding(bottom = navPad)
        when {
            source == OnlineSource.RedGifs && !vm.signedIn -> { Notice(notice, title = "Sign in to browse RedGifs", action = "Sign in", onAction = onSignIn); return@Scaffold }
            source == OnlineSource.Reddit && vm.redditClientId.isBlank() -> { Notice(notice, title = "Reddit needs a client ID", action = "Settings", onAction = onOpenSettings); return@Scaffold }
            // SFW mode: online browsing is paused entirely; no thumbnails are fetched.
            vm.sfw -> {
                // A double tap anywhere asks for the phone's unlock and then turns SFW mode off.
                Notice(notice.pointerInput(Unit) { detectTapGestures(onDoubleTap = { confirmIdentity("Turn off SFW mode") { ok -> if (ok) vm.changeSfw(false) } }) },
                    Icons.Default.VisibilityOff, "Online browsing is paused in SFW mode", "Nothing is loaded while SFW mode is on.", "Turn off SFW mode") {
                    confirmIdentity("Turn off SFW mode") { ok -> if (ok) vm.changeSfw(false) }
                }
                return@Scaffold
            }
            vm.offline -> { Notice(notice, Icons.Default.CloudOff, "You're offline", "Online browsing needs a connection. Everything on the Saved tab still works."); return@Scaffold }
        }
        // Online clips animate only if "also preview unsaved clips" is on; saved ones always can.
        val streamOk = vm.previewUnsaved
        val onlineById = remember(d.items) { d.items.associateBy { it.id } }
        // (Nor a tile that is plain or blurred; it may start as soon as its clip is shown.)
        val shut by remember { derivedStateOf { grid.layoutInfo.visibleItemsInfo.mapNotNull { i -> (i.key as? String)?.takeIf { vm.gate.check(it) != ClipCheck.Fine } } } }
        val moving = rememberActivePreviews(grid, vm.previewsActive, vm.previewLimit, changeKey = s.saved.size to shut,
            cost = { id -> previewCost(byId[id] ?: onlineById[id], s.qualities[id], vm.previewCopies && id in s.localPreviews) }) { id -> (id in s.saved || streamOk) && vm.gate.check(id) == ClipCheck.Fine }
        val head = Modifier.padding(horizontal = m.head)
        val again = remember(d.feed, vm.hiddenTags, vm.dislikes) { vm.hiddenButOpened() }
        // Whether something keeps the descriptions from being judged here. (How far it is with that is read in the row that says it.)
        val wanted = remember(d.feed, vm.dislikes, vm.sfw) { vm.wantedHere() }
        val ownWords = wanted.any { it.said == null && (it.what as? Disliked.Kind)?.want?.concept == null }
        val unchecked = wanted.isNotEmpty() && isCheckMissing(ownWords)
        // The niche list takes the place of the feed while it is open.
        if (source == OnlineSource.RedGifs && vm.nicheBrowserOpen) {
            Box(Modifier.padding(pad).fillMaxSize()) { NicheBrowser(vm, navPad) }
            return@Scaffold
        }
        // The feeds to pick from, as one list: for the one chip and for the sheet behind the title.
        val feeds = shortcuts.map { f -> FeedEntry(f.title, d.feed == f, opens = false) { vm.openFeed(f) } } + listOfNotNull(
            FeedEntry("Niches · %,d".format(d.niches.size), onNiche, opens = true) { followedOpen = "niches" }.takeIf { followsNiches },
            FeedEntry("Tags · %,d".format(vm.followedTags.size), onTag, opens = true) { followedOpen = "tags" }.takeIf { followsTags },
            FeedEntry("Creators · %,d".format(creators.size), onCreator, opens = true) { followedOpen = "creators" }.takeIf { creators.isNotEmpty() },
            FeedEntry("Browse niches", false, opens = true, pick = vm::openNicheBrowser).takeIf { source == OnlineSource.RedGifs },
        )
        if (showList) OnlineListSheet(vm, source, feeds) { showList = false }
        Column(Modifier.padding(pad).fillMaxSize()) {
        // Search and the feeds to pick from stay with the bar: they slide away while the list is read and are
        // back with it on any scroll up, without going to the top of the list first.
        // (A theme with a top of its own has them among its parts.)
        if (!themed) Column(Modifier.collapseWith { bars.state.collapsedFraction }.padding(start = m.side, end = m.side, top = 6.dp), verticalArrangement = Arrangement.spacedBy(m.gap)) {
            // Beside the search box: what you opened before, and the categories of every site as one list.
            if (searchShown) Row(head, verticalAlignment = Alignment.CenterVertically) {
                BarSearchField(query, { query = it; vm.suggest(it) }, hint, modifier = Modifier.weight(1f), leadingIcon = true,
                    autoFocus = searchAt != ListLayout.FIELD, onClose = if (searchAt == ListLayout.FIELD) null else ({ searchOpen = false; vm.suggest("") }),
                    onSearch = { searchOpen = false; search() }, onFocus = { searchFocused = it })
                searchTools()
            }
            if (searchShown) suggestions()
            if (controls == ListLayout.ONE_ROW) CompactTouch {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = m.head), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FeedChip(feeds)
                    OrderChip(vm)
                    FiltersChip(vm, source)
                    UnseenChip(vm)
                }
            }
            if (controls == ListLayout.ROWS && (shortcuts.isNotEmpty() || creators.isNotEmpty())) feedChips()
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyVerticalStaggeredGrid(
            state = grid,
            columns = StaggeredGridCells.Fixed(columns),
            contentPadding = PaddingValues(start = m.side, end = m.side, top = 6.dp, bottom = navPad + 12.dp),
            horizontalArrangement = Arrangement.spacedBy(m.gap),
            verticalItemSpacing = m.gap,
            modifier = Modifier.fillMaxSize().then(pinchColumns { vm.changeColumns(vm.columns + it) }),
        ) {
            // 4chan's boards (the ones that aren't "work safe"): one tap opens a board's threads.
            if (source == OnlineSource.FourChan && vm.chanBoards.any { it.adult }) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    CompactTouch {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = m.head), verticalAlignment = Alignment.CenterVertically) {
                            item(key = "boards-label") { Text("Boards", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                            items(vm.chanBoards.filter { it.adult }, key = { "b" + it.name }) { b ->
                                FilterChip((d.feed as? Feed.ChanThreads)?.board == b.name, { vm.openFeed(Feed.ChanThreads("", b.name)) }, { Text("/${b.name}/ ${b.title}", maxLines = 1) })
                            }
                        }
                    }
                }
            }
            // What you follow on a site without following of its own (kept in the app); also part of All sites.
            if (source != OnlineSource.RedGifs && source != OnlineSource.All && vm.siteFollows[source].orEmpty().isNotEmpty()) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    CompactTouch {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = m.head), verticalAlignment = Alignment.CenterVertically) {
                            item(key = "site-follows-label") { Text("Following", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                            items(vm.siteFollows[source].orEmpty(), key = { "sf$it" }) { q ->
                                FilterChip(d.feed.query.equals(q, ignoreCase = true), { vm.openFeed(vm.feedFor(source, q)) }, { Text(q, maxLines = 1) })
                            }
                        }
                    }
                }
            }
            // One person's list: follow the profile from here. Kept in the app; a RedGifs creator is followed on the account as well.
            Creators.of(d.feed)?.takeIf { source != OnlineSource.All }?.let { c ->
                item(span = StaggeredGridItemSpan.FullLine) {
                    Row(head, verticalAlignment = Alignment.CenterVertically) {
                        Text(c.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (vm.followsCreator(c)) androidx.compose.material3.OutlinedButton(onClick = { vm.toggleCreator(c) }) { Text("Following") }
                        else androidx.compose.material3.FilledTonalButton(onClick = { vm.toggleCreator(c) }) { Text("Follow") }
                    }
                }
            }
            if (source != OnlineSource.RedGifs && source != OnlineSource.All && source != OnlineSource.Reddit && d.feed.query.isNotBlank() && Creators.of(d.feed) == null) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    Row(head, verticalAlignment = Alignment.CenterVertically) {
                        Text(d.feed.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (vm.followsOn(source, d.feed.query)) androidx.compose.material3.OutlinedButton(onClick = { vm.toggleSiteFollow(source, d.feed.query) }) { Text("Following") }
                        else androidx.compose.material3.FilledTonalButton(onClick = { vm.toggleSiteFollow(source, d.feed.query) }) { Text("Follow") }
                    }
                }
            }
            // (The niches and tags you follow are chips in the row above, each with a list to search.)
            if (source == OnlineSource.RedGifs && d.niches.isEmpty() && vm.followedTags.isEmpty() && d.nichesLoaded && home) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    Text("Follow niches or tags to fill “Following”.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = head)
                }
            }
            // Nothing can be hidden by the picture yet: everything is here, and that is said.
            if (unchecked) item(span = StaggeredGridItemSpan.FullLine) { CheckMissing(ownWords, head) }
            // Opened for something that is hidden everywhere else: shown here all the same, and hidden no more from here.
            items(again, span = { StaggeredGridItemSpan.FullLine }) { h ->
                Row(head, verticalAlignment = Alignment.CenterVertically) {
                    Text("${h.label} · hidden elsewhere", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    androidx.compose.material3.OutlinedButton(onClick = { vm.showAgain(h) }) { Text("Show again") }
                }
            }
            // Words that are existing tags: clips with exactly those tags, or the site's looser text search.
            val asTags = when (val f = d.feed) { is Feed.Tags -> f.tags; is Feed.Search -> vm.tagsIn(f.query); else -> null }
            if (asTags != null) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    CompactTouch {
                        Row(head, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(d.feed is Feed.Tags, { if (d.feed !is Feed.Tags) vm.openFeed(Feed.Tags(asTags)) }, { Text(if (asTags.size > 1) "Every tag" else "Exact tag") })
                            FilterChip(d.feed is Feed.Search, { if (d.feed !is Feed.Search) vm.openFeed(Feed.Search(asTags.joinToString(" "))) }, { Text("Text search") })
                        }
                    }
                }
            }
            // A tag, or a search for words: follow it from here.
            ((d.feed as? Feed.Search)?.query?.takeIf { it.isNotBlank() } ?: (d.feed as? Feed.Tags)?.tags?.singleOrNull())?.let { tag ->
                item(span = StaggeredGridItemSpan.FullLine) {
                    Row(head, verticalAlignment = Alignment.CenterVertically) {
                        Text("#$tag", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (vm.followsTag(tag)) androidx.compose.material3.OutlinedButton(onClick = { vm.toggleTag(tag) }) { Text("Following tag") }
                        else androidx.compose.material3.FilledTonalButton(onClick = { vm.toggleTag(tag) }) { Text("Follow tag") }
                    }
                }
            }
            // A niche's own feed: follow it from here.
            nicheHere?.let { known ->
                item(span = StaggeredGridItemSpan.FullLine) {
                    Row(head, verticalAlignment = Alignment.CenterVertically) {
                        Text(listOfNotNull("◆ ${known.name}", "${Format.count(known.clips)} clips · ${Format.count(known.subscribers)} following".takeIf { known.subscribers > 0 }).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        FollowButton(vm, known)
                    }
                }
            }
            if (controls == ListLayout.ROWS) item(span = StaggeredGridItemSpan.FullLine) {
                CompactTouch {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = m.head), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        // The site's own order, first in the row so it is seen without scrolling.
                        OrderChip(vm)
                        // The rest of the row, three ways (View → Filter row): one chip that opens the filters, so the row fits the
                        // screen; every filter as a chip of its own in a row that scrolls; or that row with "Videos only" up front.
                        if (filterRow == ListLayout.FILTERS) { FiltersChip(vm, source); UnseenChip(vm) } else {
                            val size: @Composable () -> Unit = {
                                // Picture size: what is smaller is left out, and each page can show its largest first. Done in the app, on every site.
                                Box {
                                    var sizeMenu by remember { mutableStateOf(false) }
                                    FilterChip(vm.minSide > 0, { sizeMenu = true }, { Text(SizeFilter.label(vm.minSide)) },
                                        trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
                                    DropdownMenu(sizeMenu, { sizeMenu = false }) {
                                        SizeFilter.STEPS.forEach { step ->
                                            DropdownMenuItem(text = { Text(SizeFilter.label(step)) }, onClick = { sizeMenu = false; vm.changeMinSide(step) },
                                                trailingIcon = { if (step == vm.minSide) Icon(Icons.Default.Check, "Selected") })
                                        }
                                    }
                                }
                                FilterChip(vm.largestFirst, { vm.changeLargestFirst(!vm.largestFirst) }, { Text("Largest first") },
                                    leadingIcon = if (vm.largestFirst) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null)
                            }
                            val way: @Composable () -> Unit = {
                                // Upright or wide clips only. Not every site says which is which.
                                if (SizeFilter.hasWay(source)) Box {
                                    var wayMenu by remember { mutableStateOf(false) }
                                    FilterChip(vm.onlineVertical != null, { wayMenu = true }, { Text(if (vm.onlineVertical == null) "Orientation" else SizeFilter.wayLabel(vm.onlineVertical)) },
                                        trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
                                    DropdownMenu(wayMenu, { wayMenu = false }) {
                                        WAYS.forEach { w ->
                                            DropdownMenuItem(text = { Text(SizeFilter.wayLabel(w)) }, onClick = { wayMenu = false; vm.changeOnlineVertical(w) },
                                                trailingIcon = { if (w == vm.onlineVertical) Icon(Icons.Default.Check, "Selected") })
                                        }
                                    }
                                }
                            }
                            val kinds: @Composable () -> Unit = {
                                // Every site: videos (and WebP) only, without GIFs and still pictures.
                                FilterChip(vm.videosOnly, { vm.changeVideosOnly(!vm.videosOnly) }, { Text("Videos only") },
                                    leadingIcon = if (vm.videosOnly) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null)
                                // RedGifs mixes still pictures into its feeds; they are left out unless this is on. (With "Videos only" there are none to show.)
                                if ((source == OnlineSource.RedGifs || source == OnlineSource.All) && !vm.videosOnly) FilterChip(vm.redGifsPictures, { vm.changeRedGifsPictures(!vm.redGifsPictures) }, { Text("Pictures") },
                                    leadingIcon = if (vm.redGifsPictures) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null)
                            }
                            if (filterRow == ListLayout.VIDEOS_FIRST) { kinds(); UnseenChip(vm); size(); way() } else { UnseenChip(vm); size(); way(); kinds() }
                        }
                    }
                }
            }
            // A tap on a preview opens it in its list. With "Triple-tap to save", three quick taps save the clip;
            // fewer open it, once it is clear that no more are coming.
            fun tap(c: Clip, among: List<Clip>) {
                if (!vm.tripleTapSave) { vm.openOnlinePlayer(among, among.indexOfFirst { it.id == c.id }.coerceAtLeast(0)); return }
                if (tapId != c.id) { tapId = c.id; tapCount = 0 }
                tapCount++
                tapJob?.cancel()
                if (tapCount >= 3) {
                    tapCount = 0
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    if (s.has(c.id)) vm.organise(c) else vm.saveOnline(c)
                } else tapJob = tapScope.launch {
                    kotlinx.coroutines.delay(TRIPLE_TAP_MS)
                    tapCount = 0
                    vm.openOnlinePlayer(among, among.indexOfFirst { it.id == c.id }.coerceAtLeast(0))
                }
            }
            itemsIndexed(d.items, key = { _, c -> c.id }) { i, c ->
                val mine = byId[c.id]
                val check = vm.checkOf(c)
                OnlineTile(c, check, wall = vm.wall, corner = m.corner, compact = columns >= 5, even = even, liked = mine?.liked == true, inCollection = mine != null && mine.colIds.isNotEmpty(),
                    saved = s.has(c.id), queued = c.id in queued && !s.has(c.id) && c.id !in s.failures, sfw = vm.sfw, fresh = !vm.sfw && vm.isNew(c, d.openedAt),
                    band = mine?.let { look.band(s.sorted(it), shelfOrder, it.liked) }, number = i + 1,
                    preview = if (isPreviewing(moving, c.id)) ({ VideoPreview(vm, mine ?: c, streamOk, Modifier.fillMaxSize()) }) else null,
                    spot = c.id == spot, picked = c.id in vm.onlinePicked, sharpMode = vm.chanSharp, onLong = { vm.toggleOnlinePick(c.id) },
                ) { if (picking) vm.toggleOnlinePick(c.id) else if (check.why != null) vm.showBlurred(c) else tap(c, d.items) }
            }
            // Nothing is left of what was loaded: how much was hidden, and the way to what and why.
            val allHidden: @Composable () -> Unit = { if (d.items.isEmpty() && d.hidden > 0) TextButton(onClick = { showHidden = true }) { Text("%,d hidden".format(d.hidden)) } }
            item(span = StaggeredGridItemSpan.FullLine) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    when {
                        d.loading -> CircularProgressIndicator()
                        d.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(d.error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(8.dp))
                            // The same step as "Renew" on the Saved tab and "Renew session" in Settings.
                            if (d.signIn) Button(onClick = onSignIn) { Text("Renew") }
                            else Button(onClick = { vm.loadMoreDiscover() }) { Text("Try again") }
                        }
                        d.feed.needsQuery -> Text(when (source) {
                                OnlineSource.FikFap -> "Enter a hashtag or @user."
                                OnlineSource.EroMe -> "Enter a search or @user."
                                OnlineSource.SexCom -> "Enter two letters or more."
                                else -> "Enter a search."
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        // More to come: normally loaded by scrolling; the button is for pages that added nothing to scroll to.
                        d.hasMore -> { if (d.page > 0) Column(horizontalAlignment = Alignment.CenterHorizontally) { TextButton(onClick = { vm.loadMoreDiscover() }) { Text("Load more") }; allHidden() } }
                        d.items.isEmpty() -> Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("Nothing found.", color = MaterialTheme.colorScheme.onSurfaceVariant); allHidden() }
                        else -> Text("That's everything.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            // After the end of a RedGifs list: clips from what its own clips are of, picked by what you like.
            if (ends) {
                if (picksWait) item(key = "suggested-wait", span = StaggeredGridItemSpan.FullLine) {
                    Box(Modifier.fillMaxWidth().padding(bottom = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                }
                if (picks.isNotEmpty()) {
                    item(key = "suggested", span = StaggeredGridItemSpan.FullLine) {
                        Row(Modifier.fillMaxWidth().padding(start = m.head, end = m.head, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Suggested", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { vm.openFeed(Feed.Discover) }) { Text("Discover") }
                        }
                    }
                    itemsIndexed(picks, key = { _, c -> c.id }) { i, c ->
                        val mine = byId[c.id]
                        val check = vm.checkOf(c)
                        OnlineTile(c, check, wall = vm.wall, corner = m.corner, compact = columns >= 5, even = even, liked = mine?.liked == true, inCollection = mine != null && mine.colIds.isNotEmpty(),
                            saved = s.has(c.id), queued = c.id in queued && !s.has(c.id) && c.id !in s.failures, sfw = vm.sfw, fresh = !vm.sfw && vm.isNew(c, d.openedAt),
                            band = mine?.let { look.band(s.sorted(it), shelfOrder, it.liked) }, number = d.items.size + i + 1,
                            preview = if (isPreviewing(moving, c.id)) ({ VideoPreview(vm, mine ?: c, streamOk, Modifier.fillMaxSize()) }) else null,
                            spot = c.id == spot, picked = c.id in vm.onlinePicked, sharpMode = vm.chanSharp, onLong = { vm.toggleOnlinePick(c.id) },
                        ) { if (picking) vm.toggleOnlinePick(c.id) else if (check.why != null) vm.showBlurred(c) else tap(c, picks) }
                    }
                }
            }
        }
        if (searchAt == ListLayout.FLOATING && !picking) FloatingTools(vm, navPad, { bars.state.collapsedFraction }) { searchOpen = !searchOpen; if (!searchOpen) vm.suggest("") }
        // Where you are in the feed, and the way back up. Pages are the site's own; on sites that
        // number them (RedGifs, sex.com) any page can be opened, on the others only those loaded so far.
        val itemIndex = remember(d.items) { HashMap<String, Int>(d.items.size * 2).apply { d.items.forEachIndexed { i, c -> put(c.id, i) } } }
        val page by remember(d.items, d.pageStarts, d.firstPage) {
            derivedStateOf {
                pageAt(grid.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { (it.key as? String)?.let(itemIndex::get) } ?: 0, d.pageStarts, d.firstPage)
            }
        }
        val atTop by remember { derivedStateOf { grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0 } }
        val lastLoaded = d.firstPage + (d.pageStarts.size - 1).coerceAtLeast(0)
        val known = d.feed.numbered && d.pages > 0
        if (d.items.isNotEmpty() && (lastLoaded > 1 || known || !atTop)) {
            val jumps = rememberCoroutineScope()
            PositionPill(page, if (known) d.pages else lastLoaded, more = !known && d.hasMore,
                reach = if (known) d.pages else lastLoaded, atTop = atTop && d.firstPage == 1, scrolling = grid.isScrollInProgress,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = navPad + 8.dp),
                offset = vm.pillOffset, onMoved = vm::changePillOffset,
                onTop = { if (d.firstPage > 1) vm.jumpToOnlinePage(1) else jumps.launch { grid.scrollToItem(0) } },
                onJump = { n ->
                    val at = d.pageStarts.getOrNull(n - d.firstPage)
                    when {
                        // Already loaded: scroll there. The rows above the clips come first in the grid; one row follows them.
                        at != null -> jumps.launch { grid.scrollToItem(if (n == d.firstPage) 0 else (grid.layoutInfo.totalItemsCount - d.items.size - afterRows).coerceAtLeast(0) + at) }
                        d.feed.numbered -> vm.jumpToOnlinePage(n)
                    }
                })
        }
        }
        }
    }
    ListBelow(parts, basePad) { dockPx = it }
}

/** A feed to pick from, however it is shown. [opens]: picking it opens a list of its own to choose from. */
private class FeedEntry(val label: String, val on: Boolean, val opens: Boolean, val pick: () -> Unit)

/** The choices of the orientation filter: both, upright, the others. */
private val WAYS = listOf(null, true, false)

/** How many of the online filters are set. */
private fun onlineFiltersOn(vm: MainViewModel, source: OnlineSource, unseenToo: Boolean): Int = listOf(
    unseenToo && vm.unseenOnly, vm.onlineVertical != null && SizeFilter.hasWay(source), vm.minSide > 0, vm.largestFirst, vm.videosOnly,
    vm.redGifsPictures && !vm.videosOnly && (source == OnlineSource.RedGifs || source == OnlineSource.All)).count { it }

/** The site's own order: the one in use, and a menu of the others. Nothing for a feed that has one order only. */
@Composable
private fun OrderChip(vm: MainViewModel) {
    val d = vm.discover
    if (d.feed.orders.isNotEmpty()) Box {
        var orderMenu by remember { mutableStateOf(false) }
        val order = d.order.takeIf { it in d.feed.orders } ?: d.feed.orders.first()
        FilterChip(true, { orderMenu = true }, { Text(order.label) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, "Order", Modifier.size(16.dp)) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
        DropdownMenu(orderMenu, { orderMenu = false }) {
            d.feed.orders.forEach { o ->
                DropdownMenuItem(text = { Text(o.label) }, onClick = { orderMenu = false; vm.changeDiscoverOrder(o) },
                    trailingIcon = { if (o == order) Icon(Icons.Default.Check, "Selected") })
            }
        }
    }
}

/** What hasn't been on screen before; a list that is opened again starts where the new clips are. */
@Composable
private fun UnseenChip(vm: MainViewModel) {
    FilterChip(vm.unseenOnly, { vm.changeUnseenOnly(!vm.unseenOnly) }, { Text("Unseen") },
        leadingIcon = if (vm.unseenOnly) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null)
}

/** All feeds behind one chip that names the one that is open. */
@Composable
private fun FeedChip(feeds: List<FeedEntry>) {
    if (feeds.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        val now = feeds.firstOrNull { it.on && !it.opens }
        FilterChip(now != null, { open = true }, { Text(now?.label ?: "Feeds", maxLines = 1) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, "Choose feed", Modifier.size(18.dp)) })
        DropdownMenu(open, { open = false }) {
            feeds.forEach { f ->
                DropdownMenuItem(text = { Text(f.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = { open = false; f.pick() },
                    trailingIcon = { if (f.on) Icon(Icons.Default.Check, "Open now") })
            }
        }
    }
}

/** Size, largest first, videos only and pictures behind one chip that says how many are set. The menu stays open while they are set. */
@Composable
private fun FiltersChip(vm: MainViewModel, source: OnlineSource) {
    var open by remember { mutableStateOf(false) }
    val n = onlineFiltersOn(vm, source, unseenToo = false)
    Box {
        FilterChip(n > 0, { open = true }, { Text(if (n > 0) "Filters · $n" else "Filters") },
            leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(16.dp)) })
        DropdownMenu(open, { open = false }) {
            @Composable fun pick(label: String, on: Boolean, change: () -> Unit) = DropdownMenuItem(text = { Text(label) }, onClick = change,
                trailingIcon = { if (on) Icon(Icons.Default.Check, "On") })
            if (SizeFilter.hasWay(source)) {
                WAYS.forEach { w -> pick(if (w == null) "Any orientation" else SizeFilter.wayLabel(w), w == vm.onlineVertical) { vm.changeOnlineVertical(w) } }
                androidx.compose.material3.HorizontalDivider()
            }
            SizeFilter.STEPS.forEach { step -> pick(SizeFilter.label(step), step == vm.minSide) { vm.changeMinSide(step) } }
            androidx.compose.material3.HorizontalDivider()
            pick("Largest first", vm.largestFirst) { vm.changeLargestFirst(!vm.largestFirst) }
            pick("Videos only", vm.videosOnly) { vm.changeVideosOnly(!vm.videosOnly) }
            if ((source == OnlineSource.RedGifs || source == OnlineSource.All) && !vm.videosOnly) pick("Pictures", vm.redGifsPictures) { vm.changeRedGifsPictures(!vm.redGifsPictures) }
        }
    }
}

/** Everything that decides what the list shows, in one sheet: for the layout that keeps nothing but the bar above the clips. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OnlineListSheet(vm: MainViewModel, source: OnlineSource, feeds: List<FeedEntry>, onClose: () -> Unit) {
    val d = vm.discover
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding()) {
            @Composable fun part(name: String, first: Boolean = false, chips: @Composable () -> Unit) {
                Text(name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = if (first) 0.dp else 14.dp, bottom = 2.dp))
                CompactTouch { androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { chips() } }
            }
            @Composable fun chip(label: String, on: Boolean, pick: () -> Unit) = FilterChip(on, pick, { Text(label, maxLines = 1) },
                leadingIcon = if (on) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null)
            part("Site", first = true) { OnlineSource.entries.forEach { o -> chip(o.label, o == source) { vm.changeSource(o) } } }
            if (feeds.isNotEmpty()) part("Feed") { feeds.forEach { f -> chip(f.label, f.on) { if (f.opens) onClose(); f.pick() } } }
            if (d.feed.orders.isNotEmpty()) part("Order") {
                val order = d.order.takeIf { it in d.feed.orders } ?: d.feed.orders.first()
                d.feed.orders.forEach { o -> chip(o.label, o == order) { vm.changeDiscoverOrder(o) } }
            }
            part("Show") {
                chip("Unseen", vm.unseenOnly) { vm.changeUnseenOnly(!vm.unseenOnly) }
                chip("Largest first", vm.largestFirst) { vm.changeLargestFirst(!vm.largestFirst) }
                chip("Videos only", vm.videosOnly) { vm.changeVideosOnly(!vm.videosOnly) }
                if ((source == OnlineSource.RedGifs || source == OnlineSource.All) && !vm.videosOnly) chip("Pictures", vm.redGifsPictures) { vm.changeRedGifsPictures(!vm.redGifsPictures) }
            }
            if (SizeFilter.hasWay(source)) part("Orientation") { WAYS.forEach { w -> chip(SizeFilter.wayLabel(w), w == vm.onlineVertical) { vm.changeOnlineVertical(w) } } }
            part("Size") { SizeFilter.STEPS.forEach { step -> chip(SizeFilter.label(step), step == vm.minSide) { vm.changeMinSide(step) } } }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun OnlineTile(c: Clip, check: ClipCheck, wall: Boolean, corner: Dp, compact: Boolean, even: Int = 0, liked: Boolean, inCollection: Boolean, saved: Boolean, queued: Boolean = false, sfw: Boolean, fresh: Boolean = false,
                       band: Color? = null, number: Int = 0, preview: (@Composable () -> Unit)?, spot: Boolean = false, picked: Boolean = false, sharpMode: String = app.redgrab.ChanFrames.OFF,
                       onLong: () -> Unit = {}, onClick: () -> Unit) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    // 4chan's own thumbnails are tiny: a full-size picture is taken from the file and shown once it is there.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val sharp by androidx.compose.runtime.produceState<java.io.File?>(null, c.id, sharpMode, check == ClipCheck.Fine) {
        value = if (sfw || check != ClipCheck.Fine || OnlineSource.of(c.id) != OnlineSource.FourChan || !app.redgrab.ChanFrames.allowed(ctx, sharpMode)) null
            else app.redgrab.ChanFrames.get(ctx.applicationContext, c)
    }
    // Not looked at yet: a plain tile. Maybe of a kind you don't want to see: blurred, with the reason, and a tap shows it.
    val why = check.why?.text
    val open = check == ClipCheck.Fine
    // The theme's own mark takes the place of what the app draws on the picture (see TileFrame).
    val classic = look.mark == ClipMark.Classic
    val mark = MarkState(saved, liked, band, 0, number, if (c.isImage) c.fileExt.uppercase() else if (c.duration > 0) Format.duration(c.duration) else "", silent = false)
    TileFrame(
        Modifier.clip(RoundedCornerShape(corner))
            .spotlit(spot, RoundedCornerShape(corner), Color.White)
            .then(if (picked) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(corner)) else Modifier)
            .combinedClickable(onClick = onClick, onClickLabel = if (why != null) "Show it" else null, onLongClickLabel = "Select",
                onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onLong() }),
        aspect = tileAspect(c, wall), mark = mark, strip = !wall && !compact, even = even,
    ) {
        if (check == ClipCheck.Waiting) Box(Modifier.fillMaxSize().semantics { contentDescription = "Not looked at yet" })
        else AsyncImage(sharp ?: c.thumb, null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().then(if (sfw || why != null) Modifier.blur(28.dp) else Modifier))
        if (!sfw && open) preview?.invoke()
        if (why != null) Veil(why, compact)
        if (!wall && !compact && classic && open) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(32.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))))
            // Pictures say their type; a length is shown when the site gives one.
            Text(if (c.isImage) c.fileExt.uppercase() else if (c.duration > 0) Format.duration(c.duration) else "",
                color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.align(Alignment.BottomStart).padding(5.dp))
        }
        if (classic && open) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(28.dp)
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent))))
        // Only what is yours is marked: liked, in a collection or saved. A clip that is none of these carries nothing.
        if (classic && (liked || inCollection || saved)) Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            // Same icon language as the Saved tab: heart / bookmark / globe, green and filled once it's on the phone.
            SourceIcon(liked = liked, inCollection = inCollection, saved = saved, size = if (compact) 14.dp else 18.dp)
        }
        // Asked for and not on the phone yet (being saved, or waiting in the queue): a clock, in every theme.
        if (queued && !saved) Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(if (compact) 16.dp else 20.dp).background(Color.Black.copy(alpha = 0.55f), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Schedule, "Queued", tint = Color.White, modifier = Modifier.size(if (compact) 11.dp else 14.dp))
        }
        // New to you: not on screen before this list was opened.
        if (fresh && !picked && open) NewDot(Modifier.align(Alignment.TopStart).padding(6.dp).semantics { contentDescription = "New" }, small = compact)
        if (picked) Box(Modifier.align(Alignment.TopStart).padding(5.dp).size(22.dp).background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Check, "Selected", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
        }
    }
}

/** What was opened on the Online tab, newest first: tap one to open it again, on whichever site it was. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistorySheet(vm: MainViewModel, onClose: () -> Unit) {
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 12.dp).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("History", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.clearHistory(); onClose() }) { Text("Clear") }
            }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(vm.history, key = { it.source.name + it.key }) { e ->
                    Row(Modifier.fillMaxWidth().clickable { onClose(); vm.openHistory(e) }.padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(e.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${e.source.label} · ${Format.ago(e.time)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { vm.forgetHistory(e) }) { Icon(Icons.Default.Close, "Remove ${e.label}", Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }
}

/** Something you follow: its name, a picture if it has one, whether it is what is open now, and how to open it. */
private class Followed(val key: String, val label: String, val thumb: String?, val current: Boolean, val note: String? = null, val open: () -> Unit)

/**
 * What you follow, A to Z (or, not [sorted], in the order given), with a box on top that narrows the list as you type.
 * A tap opens one. [busy]: a line said under the title while something is being asked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FollowedSheet(title: String, hint: String, sfw: Boolean, entries: List<Followed>, sorted: Boolean = true, busy: String? = null, onClose: () -> Unit) {
    var find by remember { mutableStateOf("") }
    val shown = remember(entries.map { it.key + it.current + it.note }, find) {
        val f = find.trim().removePrefix("#")
        entries.filter { f.isEmpty() || it.label.contains(f, ignoreCase = true) }.let { l -> if (sorted) l.sortedBy { it.label.lowercase() } else l }
    }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 12.dp).navigationBarsPadding().imePadding()) {
            Text("$title · %,d".format(entries.size), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
            if (busy != null) Text(busy, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
            BarSearchField(find, { find = it }, hint, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp), leadingIcon = true)
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(shown, key = { it.key }) { e ->
                    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open") { onClose(); e.open() }.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (e.thumb != null) {
                            AsyncImage(e.thumb, null, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).then(if (sfw) Modifier.blur(10.dp) else Modifier))
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(e.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (e.current) FontWeight.SemiBold else FontWeight.Normal)
                        if (e.note != null) Text(e.note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, modifier = Modifier.padding(start = 12.dp, end = 4.dp))
                        if (e.current) Icon(Icons.Default.Check, "Open now", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                if (shown.isEmpty()) item(key = "none") { Text("Nothing found.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
            }
        }
    }
}

/** Every category, as one list across the sites. Tapping one opens it on the site being browsed (on "All sites": on each). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopicsSheet(vm: MainViewModel, source: OnlineSource, onClose: () -> Unit) {
    var filter by remember { mutableStateOf("") }
    val shown = remember(vm.topics, filter, source) {
        val f = Topics.key(filter)
        // On one site only what that site has; on the others everything, since they are searched by the name.
        vm.topics.filter { t -> (source != OnlineSource.RedGifs || t.redGifs != null) && (source != OnlineSource.SexCom || t.sexCom != null) && (f.isEmpty() || f in Topics.key(t.name)) }
    }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 12.dp).navigationBarsPadding()) {
            Text("Categories", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
            BarSearchField(filter, { filter = it }, "Find a category", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), leadingIcon = true)
            if (shown.isEmpty()) Text(if (vm.topicsLoading) "Loading…" else "Nothing found.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(shown, key = { Topics.key(it.name) }) { t ->
                    Row(Modifier.fillMaxWidth().clickable { onClose(); vm.openTopic(t) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(t.sites.joinToString(" · ") { it.label }.takeIf { it.isNotEmpty() }, Format.count(t.count).takeIf { t.count > 0 }).joinToString("  "),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The longest pause between taps that still counts them together. */
const val TRIPLE_TAP_MS = 280L
