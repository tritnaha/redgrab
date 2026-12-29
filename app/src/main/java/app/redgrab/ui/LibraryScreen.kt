package app.redgrab.ui

import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CloudDone
import app.redgrab.*
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.CreateNewFolder
import kotlin.math.roundToInt
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Compress
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.Hd
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sd
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.draw.blur
import app.redgrab.Sort
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.SwipeDown
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import kotlinx.coroutines.flow.first
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.AppLog
import app.redgrab.Clip
import app.redgrab.DownloadProgress
import app.redgrab.Facet
import app.redgrab.Filter
import app.redgrab.Origin
import app.redgrab.Quality
import app.redgrab.visibleClips
import app.redgrab.Format
import app.redgrab.LibraryState
import app.redgrab.MainViewModel
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(vm: MainViewModel, snack: SnackbarHostState, onSignIn: () -> Unit, onOpenSettings: () -> Unit, onStats: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val selecting = vm.selection.isNotEmpty()

    // Re-render "synced x min ago" every 30 s.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }

    // What only two of the filters ask about: where a clip is, and whether its site still has it. The lists are made again for it only while one of those is on.
    val asked = if (vm.adv.cloud == null && vm.adv.reach == Reach.Any) null else listOf(s.cloudWaiting, s.cloudSeen, s.stays, s.online)
    val shown = remember(s.clips, s.qualities, s.onlineOnly, s.cloudFiles, s.failures, s.unseen, s.watched, vm.filter, vm.query, vm.facet, vm.adv, vm.origin, vm.collection, s.savedAt, s.sizes, asked) {
        visibleClips(s, vm.filter, vm.query, vm.facet, vm.adv, vm.origin, vm.collection)
    }
    // Counts for the title's menu, within the current state filter, search, tag and filters.
    val scopeBase = remember(s.clips, s.qualities, s.onlineOnly, s.cloudFiles, s.failures, s.unseen, s.watched, vm.filter, vm.query, vm.facet, vm.adv, s.sizes, asked) {
        visibleClips(s, vm.filter, vm.query, vm.facet, vm.adv)
    }
    // The two numbers under the title are for what the title names: one collection, a kind of clip, a tag or a search,
    // and the whole library only when nothing narrows it. (Whichever state filter is on: they are about what is on the phone.)
    val narrowedTo = vm.collection != null || vm.origin != Origin.All || vm.facet != null || vm.query.isNotBlank()
    val wide = remember(s.clips, s.qualities, s.cloudFiles, s.failures, vm.query, vm.facet, vm.origin, vm.collection, narrowedTo) {
        if (!narrowedTo) null else visibleClips(s, Filter.All, vm.query, vm.facet, AdvFilters(), vm.origin, vm.collection, fold = false)
    }
    val titled = remember(wide) { wide?.filter { !it.isCopy } }
    // (An edited copy whose original isn't beside it is a clip of its own, here as in Settings.)
    val onPhone = remember(wide, s.savedCount) { wide?.let { l -> foldCopies(l.filter { it.id in s.saved }).size } ?: s.savedCount }
    val inCloud = remember(wide, s.inCloudOnly) { wide?.let { l -> foldCopies(l.filter { it.id in s.cloudOnly }).size } ?: s.inCloudOnly }
    val toSave = titled?.count { it.id !in s.saved && it.id !in s.dead && it.id !in s.away } ?: s.newCount
    // What those files take, edited copies included; nothing is said until the folder has been measured.
    val room = remember(titled, s.sizes) { (titled?.let { Sizes.of(s, it) } ?: s.bytes).takeIf { it > 0 }?.let(Format::roughly) }
    val originCounts = remember(scopeBase) { Origin.entries.associateWith { o -> scopeBase.count { o.matches(s, it) } } }
    val collectionCounts = remember(scopeBase) { scopeBase.flatMap { it.cols }.groupingBy { it }.eachCount() }
    var scopeMenu by remember { mutableStateOf(false) }
    val has = remember(s.clips, s.watched, s.collections) {
        mapOf(
            Origin.Collections to s.collections.isNotEmpty(), Origin.Synced to s.watched.isNotEmpty(),
            Origin.Imported to s.clips.any { Origin.Imported.matches(s, it) }, Origin.Online to s.clips.any { Origin.Online.matches(s, it) },
        )
    }
    // Download progress updates several times a second; only these three derived values touch this screen.
    val dlState = vm.download.collectAsStateWithLifecycle()
    val dlRunning by remember { derivedStateOf { dlState.value.running } }
    val dlCurrent by remember { derivedStateOf { dlState.value.currentId } }
    val dlHasMessage by remember { derivedStateOf { dlState.value.message.isNotEmpty() } }
    var showFilters by remember { mutableStateOf(false) }
    var showView by remember { mutableStateOf(false) }
    val confirmIdentity = LocalConfirmIdentity.current
    val unlockSfw: () -> Unit = { confirmIdentity("Turn off SFW mode") { ok -> if (ok) vm.changeSfw(false) } }
    var confirmSaveAll by remember { mutableStateOf(false) }
    var selMenu by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    // Search lives in the top bar: closed it's an icon, open it replaces the title.
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val searching = searchOpen || vm.query.isNotEmpty()
    BackHandler(searching && !selecting && vm.returnStack.isEmpty()) { vm.query = ""; searchOpen = false }
    // Back with clips picked puts the picking away, nothing else.
    BackHandler(selecting) { vm.selection = emptySet() }
    // Chip counts follow the current search/tag/performer filter.
    val narrowed = remember(s.clips, s.qualities, s.onlineOnly, s.cloudFiles, s.failures, vm.query, vm.facet, vm.adv, s.sizes, asked) { visibleClips(s, Filter.All, vm.query, vm.facet, vm.adv, fold = false) }
    val counts = remember(narrowed, s.qualities, s.onlineOnly, s.cloudFiles) {
        // As many as there are tiles under each filter: a clip and its edited copies are one, except under "Edited".
        intArrayOf(
            narrowed.count { !it.isCopy && it.id !in s.saved && it.id !in s.dead && it.id !in s.away },
            foldCopies(narrowed.filter { it.id in s.saved || it.id in s.away }).size,
            narrowed.count { Quality.HD in (s.qualities[it.id] ?: emptySet()) },
            narrowed.count { Quality.SD in (s.qualities[it.id] ?: emptySet()) },
            narrowed.count { it.isCopy || it.metaEdited },
        )
    }
    val newHere = counts[0]; val savedHere = counts[1]; val hdHere = counts[2]; val sdHere = counts[3]; val editedHere = counts[4]

    // One layout for both modes: "Grid" gives every tile the same shape, "Wall" each clip's own.
    // Kept in the view model, so the position survives a visit to another tab.
    val gridState = vm.savedGrid
    val shownIds = remember(shown) { shown.map { it.id } }
    // For the themes' marks: a clip's place in the list, and the order collections are listed in (which gives each its colour).
    val numberOf = remember(shown) { HashMap<String, Int>(shown.size * 2).apply { shown.forEachIndexed { i, c -> put(c.id, i) } } }
    val shelfOrder = remember(s.shelves) { s.shelves.map { it.id } }
    val spot = followClipView(vm, gridState, shownIds)
    // Coming back after the app was closed: return to the clip that was at the top when it was left.
    LaunchedEffect(Unit) {
        if (!vm.restoreSavedTop) return@LaunchedEffect
        vm.restoreSavedTop = false
        val at = shownIds.indexOf(vm.library.prefs.savedTop ?: return@LaunchedEffect)
        if (at <= 0) return@LaunchedEffect
        val total = androidx.compose.runtime.snapshotFlow { gridState.layoutInfo.totalItemsCount }.first { it >= shownIds.size }
        gridState.scrollToItem((total - shownIds.size).coerceAtLeast(0) + at)
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        fun remember() { gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key in shownIdSet(shownIds) }?.let { vm.library.prefs.savedTop = it.key as? String } }
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev -> if (ev == androidx.lifecycle.Lifecycle.Event.ON_STOP) remember() }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val l = look
    val m = gridMetrics(vm.wall, l)
    // A theme with a top of its own lays the same parts out its own way (see HeadParts), some of them above the tabs.
    val themed = l.head != Head.Classic
    // Where the controls and search are (see ListLayout); a theme with a top of its own keeps its own places for them.
    // This side's search has always been an icon; "Floating" moves it and the eye.
    val inTitle = !themed && vm.controls == ListLayout.TITLE
    val floating = !themed && vm.searchAt == ListLayout.FLOATING
    val basePad = LocalNavPad.current
    var dockPx by remember { mutableIntStateOf(0) }
    val navPad = basePad + with(LocalDensity.current) { dockPx.toDp() }
    // The even grid: one height for every tile, whatever pixel its column got (see evenTile).
    val columns = gridColumns(vm.columns)
    val sidePx = with(LocalDensity.current) { m.side.roundToPx() }
    val gapPx = with(LocalDensity.current) { m.gap.roundToPx() }
    val even by remember(vm.wall, columns, sidePx, gapPx) { derivedStateOf { if (vm.wall) 0 else evenTile(gridState.layoutInfo.viewportSize.width, columns, sidePx, gapPx) } }
    // Both bars slide away while you scroll down and come back when you scroll up.
    val bars = rememberChromeScroll(gridState, pinned = selecting)

    val title = vm.collection?.let { id -> s.shelves.firstOrNull { it.id == id }?.name ?: "Collection" }
        ?: if (vm.origin == Origin.All) (if (vm.filter == Filter.Saved) "All saved" else "All clips") else vm.origin.label
    // The three big number cards, folded into one line.
    val subs = when {
        s.refreshing -> listOf(s.refreshMessage.ifEmpty { "Syncing…" })
        s.clips.isEmpty() -> listOf(if (vm.offline) "Offline" else "On this phone")
        else -> app.redgrab.savedLines(onPhone, room, inCloud, toSave, vm.offline)
    }
    val more = listOf(Origin.Synced, Origin.Imported, Origin.Online).filter { has[it] == true }
    // What the tab shows: everything, a kind of clip, or one collection. A tag or the filters still apply on top.
    @Composable fun ScopeItems(close: () -> Unit) {
        @Composable fun entry(label: String, count: Int, on: Boolean, pick: () -> Unit) = DropdownMenuItem(
            text = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = { close(); pick() },
            leadingIcon = { if (on) Icon(Icons.Default.Check, "Shown") else Spacer(Modifier.size(24.dp)) },
            trailingIcon = { Text("%,d".format(count), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) })
        val one = vm.collection != null
        entry(if (vm.filter == Filter.Saved) "All saved" else "All clips", originCounts[Origin.All] ?: 0, !one && vm.origin == Origin.All) { vm.showScope(Origin.All) }
        entry("Unsorted", originCounts[Origin.Unsorted] ?: 0, !one && vm.origin == Origin.Unsorted) { vm.showScope(Origin.Unsorted) }
        entry("Liked", originCounts[Origin.Liked] ?: 0, !one && vm.origin == Origin.Liked) { vm.showScope(Origin.Liked) }
        if (s.shelves.isNotEmpty()) {
            androidx.compose.material3.HorizontalDivider()
            s.shelves.forEach { c -> entry(c.name, collectionCounts[c.id] ?: 0, vm.collection == c.id) { vm.showScope(Origin.All, c.id) } }
        }
        if (more.isNotEmpty()) {
            androidx.compose.material3.HorizontalDivider()
            more.forEach { o -> entry(o.label, originCounts[o] ?: 0, !one && vm.origin == o) { vm.showScope(o) } }
        }
        if (s.localCollections.isNotEmpty()) {
            androidx.compose.material3.HorizontalDivider()
            DropdownMenuItem(text = { Text("Manage collections…") }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                onClick = { close(); vm.managingCollections = true })
        }
    }
    // SFW and the menu: at the end of the top, in every theme.
    val tools: @Composable RowScope.() -> Unit = {
        // With floating search the eye is down there too; while SFW is on it shows here, where it can't slide away.
        if (!floating || vm.sfw || vm.floating == ListLayout.CORNER) IconButton(onClick = { if (vm.sfw) unlockSfw() else vm.changeSfw(true) }) {
            Icon(if (vm.sfw) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                if (vm.sfw) "SFW mode on (tap to turn off)" else "Turn on SFW mode",
                tint = if (vm.sfw) RgAmber else LocalContentColor.current)
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "View and sync") }
            DropdownMenu(menu, { menu = false }) {
                // Everything that isn't on the phone yet, in one go.
                if (!dlRunning && s.newCount > 0 && vm.signedIn) DropdownMenuItem(
                    text = { Text("Save all %,d not saved yet".format(s.newCount)) },
                    leadingIcon = { Icon(Icons.Default.CloudDownload, null) },
                    onClick = { menu = false; confirmSaveAll = true })
                DropdownMenuItem(
                    text = { Column { Text("View"); Text(if (vm.wall) "Wall · ${vm.columns} per row" else "Grid · ${vm.columns} per row",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                    leadingIcon = { Icon(Icons.Default.GridView, null) },
                    onClick = { menu = false; showView = true })
                // What you opened and shared most. Not in SFW mode, where none of it is shown or counted.
                if (!vm.sfw) DropdownMenuItem(
                    text = { Text("Statistics") },
                    leadingIcon = { Icon(Icons.Default.BarChart, null) },
                    onClick = { menu = false; onStats() })
                DropdownMenuItem(
                    text = { Column { Text(if (s.refreshing) "Syncing…" else "Sync now"); Text("Synced ${Format.ago(s.lastSynced, now)}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                    leadingIcon = { Icon(Icons.Default.Refresh, null) }, enabled = !s.refreshing,
                    onClick = { menu = false; vm.refresh() })
            }
        }
    }
    val parts = if (!themed) null else HeadParts(
        name = title, subs = subs,
        nameMenu = { open, close -> DropdownMenu(open, close) { ScopeItems(close) } },
        // One tap to another shelf, where the theme shows them: in the order of the menu, collections with their band.
        labels = if (l.head != Head.Labels && l.head != Head.Slim) emptyList() else buildList {
            val one = vm.collection != null
            add(HeadLabel(if (vm.filter == Filter.Saved) "All saved" else "All clips", originCounts[Origin.All] ?: 0, on = !one && vm.origin == Origin.All) { vm.showScope(Origin.All) })
            add(HeadLabel("Liked", originCounts[Origin.Liked] ?: 0, band = l.bands.lastOrNull(), on = !one && vm.origin == Origin.Liked) { vm.showScope(Origin.Liked) })
            s.shelves.forEach { c -> add(HeadLabel(c.name, collectionCounts[c.id] ?: 0, band = l.band(setOf(c.id), shelfOrder, false), on = vm.collection == c.id) { vm.showScope(Origin.All, c.id) }) }
            add(HeadLabel("Unsorted", originCounts[Origin.Unsorted] ?: 0, on = !one && vm.origin == Origin.Unsorted) { vm.showScope(Origin.Unsorted) })
            more.forEach { o -> add(HeadLabel(o.label, originCounts[o] ?: 0, on = !one && vm.origin == o) { vm.showScope(o) }) }
            // Where the labels stand in for the menu, what else the menu had goes with them.
            if (l.head == Head.Labels && s.localCollections.isNotEmpty()) add(HeadLabel("Manage…") { vm.managingCollections = true })
        },
        actions = tools,
        // A top that is all labels has no line for the numbers: they are said where the search is.
        query = vm.query, onQuery = { vm.query = it }, hints = if (l.head == Head.Labels) subs.map { "Search · $it" } else listOf("Search tags, performers, IDs…"),
        keepSearch = vm.query.isNotEmpty(), onCloseSearch = { vm.query = "" },
        chips = if (s.clips.isNotEmpty() && l.head != Head.Slim) ({ SavedRow(vm, s, m.head) { showFilters = true } }) else null,
        states = if (s.clips.isNotEmpty() && l.head == Head.Slim) ({ SavedStates(vm, s, basic = false) }) else null,
        rowTools = if (s.clips.isNotEmpty() && l.head == Head.Slim) ({ SortTool(vm, chip = false); FiltersTool(vm, chip = false) { showFilters = true } }) else null,
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.nestedScroll(bars.nestedScrollConnection),
        topBar = { Column(Modifier.background(MaterialTheme.colorScheme.background)) {
            if (selecting) {
                val toSave = vm.selection.count { it !in s.saved && s.moving[it] != false }
                TopAppBar(
                    expandedHeight = TopBarHeight, scrollBehavior = bars,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                        scrolledContainerColor = MaterialTheme.colorScheme.primaryContainer),
                    navigationIcon = { IconButton(onClick = vm::clearSelection) { Icon(Icons.Default.Close, "Cancel selection") } },
                    title = { Text("${vm.selection.size} selected", style = MaterialTheme.typography.titleMedium, maxLines = 1) },
                    actions = {
                        // Saving the selection: a plain icon with the count, where the big button used to be.
                        if (toSave > 0) IconButton(onClick = vm::downloadSelected) {
                            BadgedBox(badge = { androidx.compose.material3.Badge(containerColor = MaterialTheme.colorScheme.primary) { Text(shortCount(toSave)) } }) {
                                Icon(Icons.Default.Download, "Save the $toSave selected clips that aren't on this phone")
                            }
                        }
                        IconButton(onClick = { vm.collectSelected() }) { Icon(Icons.Default.CreateNewFolder, "Add to collection") }
                        IconButton(onClick = { vm.shareSelectedToWhatsApp() }) { Icon(Icons.AutoMirrored.Filled.Send, if (vm.subtracktThere) "Share" else "Share to WhatsApp") }
                        IconButton(onClick = { vm.requestDelete(vm.selection) }) { Icon(Icons.Default.DeleteOutline, "Delete selected") }
                        Box {
                            IconButton(onClick = { selMenu = true }) { Icon(Icons.Default.MoreVert, "More") }
                            DropdownMenu(selMenu, { selMenu = false }) {
                                DropdownMenuItem(text = { Text("Select all not saved") }, leadingIcon = { Icon(Icons.Default.DoneAll, null) },
                                    onClick = { selMenu = false; vm.selectAllNew() })
                                DropdownMenuItem(text = { Text("Edit info (performer, tags…)") }, leadingIcon = { Icon(Icons.Default.EditNote, null) },
                                    onClick = { selMenu = false; vm.editInfo(vm.selection) })
                                // Saved clips that are in your RedGifs likes or collections: the file goes, the clip stays and plays from RedGifs.
                                if (vm.keep != Keep.Cloud && s.originals.any { it.id in vm.selection && s.canOffload(it) }) DropdownMenuItem(
                                    text = { Text("Remove from phone, keep on RedGifs") }, leadingIcon = { Icon(Icons.Default.Cloud, null) },
                                    onClick = { selMenu = false; vm.offloadSelected() })
                                // The files go to the cloud, where the clips play from.
                                if (vm.canUseCloud && vm.keep != Keep.Phone && vm.selection.any { it in s.saved }) DropdownMenuItem(
                                    text = { Text("Remove from phone, keep in my cloud") }, leadingIcon = { Icon(Icons.Default.CloudUpload, null) },
                                    onClick = { selMenu = false; vm.askToCloud(vm.selection.toList()) })
                                if (vm.selection.any { it in s.cloudOnly }) DropdownMenuItem(
                                    text = { Text("Download from my cloud") }, leadingIcon = { Icon(Icons.Default.CloudDownload, null) },
                                    onClick = { selMenu = false; vm.fromCloud(vm.selection.filter { it in s.cloudOnly }) })
                                if (s.clips.any { it.id in vm.selection && !it.isImage && it.id in s.saved }) DropdownMenuItem(
                                    text = { Text("Make smaller…") }, leadingIcon = { Icon(Icons.Default.Compress, null) },
                                    onClick = { selMenu = false; vm.makeSmaller(vm.selection.toList()) })
                                DropdownMenuItem(text = { Text("Download in SD") }, leadingIcon = { Icon(Icons.Default.Sd, null) },
                                    onClick = { selMenu = false; vm.downloadSelectedAs(Quality.SD) })
                                DropdownMenuItem(text = { Text("Download in HD") }, leadingIcon = { Icon(Icons.Default.Hd, null) },
                                    onClick = { selMenu = false; vm.downloadSelectedAs(Quality.HD) })
                            }
                        }
                    },
                )
            } else if (parts != null) ListHead(parts, bars.state)
            else {
                TopAppBar(
                    expandedHeight = TopBarHeight, scrollBehavior = bars,
                    colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface),
                    title = {
                        if (searching) {
                            BarSearchField(vm.query, { vm.query = it }, "Search tags, performers, IDs…",
                                autoFocus = vm.query.isEmpty(), onClose = { vm.query = ""; searchOpen = false })
                        } else Box {
                          Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Choose what to show") { scopeMenu = true }.padding(end = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false))
                                Icon(Icons.Default.ArrowDropDown, null, Modifier.size(22.dp))
                            }
                            Fitting(subs, MaterialTheme.typography.labelSmall, MaterialTheme.colorScheme.onSurfaceVariant)
                          }
                          // With the controls "in the title", the order and the filters are in the same place as what to show.
                          if (!inTitle) DropdownMenu(scopeMenu, { scopeMenu = false }) { ScopeItems { scopeMenu = false } }
                          else if (scopeMenu) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { scopeMenu = false },
                            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp).navigationBarsPadding()) {
                                if (s.clips.isNotEmpty()) SavedRow(vm, s, 10.dp) { scopeMenu = false; showFilters = true }
                                ScopeItems { scopeMenu = false }
                            }
                          }
                        }
                    },
                    actions = {
                        if (!searching && !floating) IconButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, "Search") }
                        tools()
                    },
                )
            }
            // The order and the filters stay with the bar: they slide away with it and come back with it.
            // (A theme with a top of its own has them among its parts; while clips are picked, where it has no place below for them, they are here.)
            if (s.clips.isNotEmpty() && (if (parts == null) !searching && !inTitle else selecting && !l.below)) Box(Modifier.collapseWith { bars.state.collapsedFraction }) { SavedRow(vm, s, m.head) { showFilters = true } }
        } },
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = s.refreshing,
            onRefresh = { vm.refresh() },
            modifier = Modifier.padding(pad).fillMaxSize(),
        ) {
            // Moving previews: the first few eligible tiles on screen, once scrolling stops.
            val streamOk = vm.previewUnsaved && !vm.offline
            val shownById = remember(shown) { shown.associateBy { it.id } }
            val moving = rememberActivePreviews(gridState, vm.previewsActive, vm.previewLimit, changeKey = s.saved.size,
                cost = { id -> previewCost(shownById[id], s.qualities[id], vm.previewCopies && id in s.localPreviews) }) { id ->
                id in s.saved || (streamOk && shownById[id]?.let { it.sd != null || it.hd != null } == true)
            }
            // Rows above the tiles keep a margin even when the tiles themselves run edge to edge.
            val head = Modifier.padding(horizontal = m.head)
            LazyVerticalStaggeredGrid(
                state = gridState,
                columns = StaggeredGridCells.Fixed(columns),
                contentPadding = PaddingValues(start = m.side, end = m.side, top = 2.dp, bottom = navPad + 12.dp),
                horizontalArrangement = Arrangement.spacedBy(m.gap),
                verticalItemSpacing = m.gap,
                // Pinch with two fingers to change how many previews fit per row.
                modifier = Modifier.fillMaxSize().then(pinchColumns { vm.changeColumns(vm.columns + it) }),
            ) {
                if (!vm.signedIn || vm.needsSignIn) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        Box(head) {
                            Banner(Icons.AutoMirrored.Filled.Login,
                                if (vm.needsSignIn) "Your RedGifs session expired" else "Sign in to RedGifs",
                                "RedGrab reads your likes and collections from your account.",
                                if (vm.needsSignIn) "Renew" else "Sign in", onSignIn)
                        }
                    }
                }
                if (vm.signedIn && !vm.hasFolder) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        Box(head) {
                            Banner(Icons.Default.FolderOpen, "Choose where to save clips",
                                "Pick any folder, including one inside Secure Folder.", "Choose folder", onOpenSettings)
                        }
                    }
                }
                if (dlRunning || dlHasMessage) {
                    item(span = StaggeredGridItemSpan.FullLine) { Box(head) { DownloadCard(dlState.value, s.failed.size, vm) } }
                }
                if (vm.filter == Filter.Unseen && s.unseen.isNotEmpty()) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = head.fillMaxWidth()) {
                            Text("Arrived since your last syncs and not opened yet.", Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { vm.markAllSeen(); vm.filter = Filter.Saved }) { Text("Mark all seen") }
                        }
                    }
                }
                if (vm.filter == Filter.Dead && s.dead.isNotEmpty()) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = head.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text("Deleted on the site, or set aside by you. Not downloaded again.", Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { vm.retryFailed(s.dead) }) { Text("Check again") }
                        }
                    }
                }
                if (vm.filter == Filter.Failed && s.failed.isNotEmpty()) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        val gaveUp = s.failures.values.count { it.gaveUp && !it.dead }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = head.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text("Open a clip to see why it failed." + if (gaveUp > 0) " $gaveUp stopped retrying automatically (after ${app.redgrab.Failure.MAX_ATTEMPTS} runs or 7 days)." else " They're retried automatically on the next save.",
                                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { vm.retryFailed() }) { Text("Retry all") }
                        }
                    }
                }
                items(shown, key = { it.id }) { clip ->
                    ClipTile(
                        clip = clip,
                        unseen = clip.id in s.unseen,
                        thumb = thumbModel(s, vm.library, clip),
                        wall = vm.wall,
                        corner = m.corner,
                        compact = columns >= 5, even = even,
                        preview = if (isPreviewing(moving, clip.id)) ({ VideoPreview(vm, clip, streamOk, Modifier.fillMaxSize()) }) else null,
                        saved = clip.id in s.saved,
                        // Its edited copies are reached through it (the clip view lists them), unless they are listed here themselves.
                        copies = if (vm.filter == Filter.Edited) 0 else s.copiesOf[clip.id]?.size ?: 0,
                        band = look.band(s.sorted(clip), shelfOrder, clip.liked),
                        number = (numberOf[clip.id] ?: 0) + 1,
                        partial = clip.id in s.partial,
                        sfw = vm.sfw,
                        failed = clip.id in s.failed,
                        dead = clip.id in s.dead,
                        kept = clip.id in s.onlineOnly, cloud = clip.id in s.cloudOnly,
                        spot = clip.id == spot,
                        downloading = dlRunning && dlCurrent == clip.id,
                        selected = clip.id in vm.selection,
                        selecting = selecting,
                        onClick = { if (selecting) vm.toggle(clip.id) else vm.openPlayer(shown, shown.indexOf(clip)) },
                        // In SFW mode a double tap asks for the phone's unlock and then shows the clips again.
                        onDoubleClick = if (vm.sfw) unlockSfw else null,
                        onLongClick = { vm.toggle(clip.id) },
                    )
                }
                if (vm.signedIn && s.clips.isEmpty() && !s.refreshing) {
                    item(span = StaggeredGridItemSpan.FullLine) { EmptyHint(s.lastSynced == 0L) }
                }
                if (s.clips.isNotEmpty() && shown.isEmpty()) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(when {
                                vm.query.isNotBlank() || vm.facet != null || vm.adv.activeCount > 0 || vm.origin != Origin.All || vm.collection != null -> "No clips match."
                                vm.filter == Filter.New -> "Everything is saved."
                                vm.filter == Filter.Saved -> "Nothing is saved on this phone yet."
                                else -> "Nothing here."
                            }, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (vm.facet != null || vm.adv.activeCount > 0 || vm.adv.verifiedOnly || vm.origin != Origin.All || vm.collection != null) {
                                Spacer(Modifier.height(12.dp))
                                FilledTonalButton(onClick = vm::clearFilters) { Text("Clear filters") }
                            }
                            // The Saved view is empty but there are liked clips waiting: point to them.
                            if (vm.filter == Filter.Saved && newHere > 0) {
                                Spacer(Modifier.height(12.dp))
                                FilledTonalButton(onClick = { vm.filter = Filter.New }) { Text("Show %,d not saved yet".format(newHere)) }
                            }
                        }
                    }
                }
            }
            // Where you are in the list, and the way back up. The Saved grid has no pages of its
            // own, so a page is every 50 clips of what is listed now.
            val shownIndex = remember(shown) { HashMap<String, Int>(shown.size * 2).apply { shown.forEachIndexed { i, c -> put(c.id, i) } } }
            val page by remember(shown) {
                derivedStateOf { pageOf(gridState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { (it.key as? String)?.let(shownIndex::get) } ?: 0) }
            }
            val atTop by remember { derivedStateOf { gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0 } }
            val pages = pageCount(shown.size)
            if (floating && !selecting && !searching) FloatingTools(vm, navPad, { bars.state.collapsedFraction }) { searchOpen = true }
            if (pages > 1 && !selecting) {
                val jumps = rememberCoroutineScope()
                PositionPill(page, pages, more = false, reach = pages, atTop = atTop, scrolling = gridState.isScrollInProgress,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = navPad + 8.dp),
                    offset = vm.pillOffset, onMoved = vm::changePillOffset,
                    onTop = { jumps.launch { gridState.scrollToItem(0) } },
                    onJump = { n ->
                        jumps.launch {
                            // The rows above the clips (search, filters, banners) come first in the grid.
                            val head = (gridState.layoutInfo.totalItemsCount - shown.size).coerceAtLeast(0)
                            gridState.scrollToItem(if (n <= 1) 0 else head + (n - 1) * LIBRARY_PAGE)
                        }
                    })
            }
        }
    }

    ListBelow(parts, basePad) { dockPx = it }

    if (confirmSaveAll) {
        // The queue: everything waiting to be saved. Save it all, clear it all, or take single clips out.
        val pending = s.pending
        if (pending.isEmpty()) confirmSaveAll = false
        AlertDialog(
            onDismissRequest = { confirmSaveAll = false },
            title = { Text("%,d to save".format(pending.size)) },
            text = {
                Column {
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                        items(pending.size, key = { pending[it].id }) { i ->
                            val c = pending[i]
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                AsyncImage(c.thumb, null, contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                                        .then(if (vm.sfw) Modifier.blur(12.dp) else Modifier))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(c.user.ifBlank { c.id }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    Text(s.failures[c.id]?.reason ?: c.sources.joinToString(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { vm.skip(listOf(c.id)) }) { Icon(Icons.Default.Close, "Don't save this one") }
                            }
                        }
                    }
                    // The same setting as in Settings → Downloads.
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp).clickable { vm.changeMobileData(!vm.mobileData) }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Use mobile data")
                            Text(if (vm.mobileData) "Can use a lot of data." else "Off: waits for Wi-Fi.", style = MaterialTheme.typography.bodySmall,
                                color = if (vm.mobileData) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        androidx.compose.material3.Switch(vm.mobileData, vm::changeMobileData)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { confirmSaveAll = false; vm.downloadAllNew() }) { Text("Save all") } },
            dismissButton = {
                Row {
                    // Sets every waiting clip aside for good, so it asks once more.
                    var sure by remember { mutableStateOf(false) }
                    TextButton(onClick = { if (sure) { confirmSaveAll = false; vm.skipPending() } else sure = true }) {
                        Text(if (sure) "Really clear?" else "Clear all", color = if (sure) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
                    }
                    TextButton(onClick = { confirmSaveAll = false }) { Text("Close") }
                }
            },
        )
    }
    if (showFilters) FilterSheet(vm, s) { showFilters = false }
    if (showView) ViewSheet(vm) { showView = false }
}

/** Counts for the small badges: 87, 999, 1.2k, 12k. */
fun shortCount(n: Int): String = when {
    n < 1000 -> "$n"
    n < 10_000 -> "%.1fk".format(n / 1000.0)
    else -> "${n / 1000}k"
}

@Composable
private fun DownloadCard(p: DownloadProgress, failedCount: Int, vm: MainViewModel) {
    Card(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp)) {
            when {
                p.running -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            buildString {
                                // How far the run is (failed and removed ones count as done with), and what is saved so far.
                                append("%,d of %,d · %,d saved".format(p.done, p.queued, p.saved))
                                append(if (p.bytesPerSec > 0) " · " + Format.speed(p.bytesPerSec) else " · starting…")
                                if (p.etaSec >= 0) append(" · ${Format.eta(p.etaSec)} left")
                                if (p.failed > 0) append(" · ${p.failed} failed")
                            },
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = vm::stopDownload) { Text("Pause") }
                    }
                    val frac by animateFloatAsState(if (p.queued > 0) p.done.toFloat() / p.queued else 0f, label = "dl")
                    val bar = Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 8.dp).height(3.dp).clip(CircleShape)
                    if (p.queued == 0) LinearProgressIndicator(bar) else LinearProgressIndicator(progress = { frac }, modifier = bar)
                }
                // Lost the connection: nothing to do but wait; it carries on by itself.
                p.waiting -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CloudOff, null, tint = RgAmber)
                    Spacer(Modifier.width(12.dp))
                    Text(p.message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = vm::stopDownload) { Text("Pause") }
                }
                // Paused by you, or left over from last time.
                p.paused -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PauseCircle, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Text(p.message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = vm::resumeDownload) { Text("Resume") }
                    TextButton(onClick = vm::clearDownloadQueue) { Text("Clear queue") }
                }
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    // The tick is for a run that ended well: not beside a message that says it stopped, or that clips failed.
                    val trouble = p.problem || p.failed > 0
                    Icon(if (trouble) Icons.Default.ErrorOutline else Icons.Default.CheckCircle, null, tint = if (trouble) RgAmber else RgGreen)
                    Spacer(Modifier.width(12.dp))
                    Text(p.message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    if (p.problem && p.left > 0) {
                        if (vm.checkWaiting) TextButton(onClick = vm::openCheck) { Text("Verify") } else TextButton(onClick = vm::resumeDownload) { Text("Resume") }
                    }
                    else if (failedCount > 0) TextButton(onClick = { vm.retryFailed() }) { Text("Retry $failedCount") }
                    IconButton(onClick = vm::dismissDownloadMessage) { Icon(Icons.Default.Close, "Dismiss") }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClipTile(
    clip: Clip, unseen: Boolean, thumb: Any?, wall: Boolean, corner: Dp, compact: Boolean, even: Int = 0, preview: (@Composable () -> Unit)?, saved: Boolean, copies: Int, band: Color?, number: Int, partial: Boolean, sfw: Boolean, failed: Boolean, dead: Boolean = false, cloud: Boolean = false, kept: Boolean = false, spot: Boolean = false, downloading: Boolean,
    selected: Boolean, selecting: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, onDoubleClick: (() -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(if (selected) 0.92f else 1f, label = "sel")
    val shape = RoundedCornerShape(corner)
    // The theme's own mark takes the place of the icons on the picture (see TileFrame); "classic" is the app's own look.
    val classic = look.mark == ClipMark.Classic
    val mark = MarkState(saved, clip.liked, band, copies, number, if (clip.isImage) clip.fileExt.uppercase() else Format.duration(clip.duration), !clip.hasAudio && !clip.isImage)
    TileFrame(
        Modifier
            .scale(scale)
            .clip(shape)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            // The clip that is open (or was a moment ago) in the clip view.
            .spotlit(spot && !selected, shape, Color.White)
            .combinedClickable(
                onClick = onClick,
                onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() },
                onDoubleClick = onDoubleClick,
            ),
        aspect = tileAspect(clip, wall), mark = mark, strip = !wall && !compact, even = even,
    ) {
        AsyncImage(
            model = thumb,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            // SFW mode: heavy blur so nothing is recognisable.
            modifier = Modifier.fillMaxSize().then(if (sfw) Modifier.blur(28.dp) else Modifier),
        )
        // Moving preview on top of the still (never in SFW mode).
        if (!sfw) preview?.invoke()
        // The length along the bottom: only in the roomy grid. The wall is all picture.
        if (!wall && !compact && classic) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(32.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
            )
            Row(Modifier.align(Alignment.BottomStart).padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(mark.length, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                if (mark.silent) NoSound(Color.White, Modifier.padding(start = 4.dp), described = true)
            }
        }
        if (classic) Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(28.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent)))
        )
        // Status (top-right).
        Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            when {
                downloading -> CircularProgressIndicator(
                    Modifier.size(20.dp),
                    strokeWidth = 2.dp, color = Color.White,
                )
                clip.isCopy -> TileLabel(if (compact) "E" else "EDIT", RgPurple)
                partial && !saved -> Icon(Icons.Default.Downloading, "Partly downloaded; resumes next time", tint = RgAmber,
                    modifier = Modifier.size(20.dp))
                dead && !saved -> Icon(Icons.Default.LinkOff, "Removed from the site", tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(20.dp))
                failed && !saved -> Icon(Icons.Default.ErrorOutline, "Failed", tint = RgAmber, modifier = Modifier.size(20.dp))
                // Kept online only: no file on the phone, played from its site. The same in every theme.
                // In the cloud only: no file on the phone, played from there.
                cloud && !saved -> Icon(Icons.Default.CloudDone, "In my cloud only", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(if (compact) 14.dp else 18.dp))
                kept && !saved -> Icon(Icons.Default.Cloud, "On ${OnlineSource.of(clip.id).label} only", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(if (compact) 14.dp else 18.dp))
                !classic -> {}
                // One mark for where it came from and whether it is on the phone: heart, bookmark or globe; outline = not saved,
                // green = saved. Quality is in the clip view; a video without sound has a small mark beside its length.
                else -> SourceIcon(liked = clip.liked, inCollection = clip.colIds.isNotEmpty(), saved = saved, size = if (compact) 14.dp else 18.dp, imported = "Imported" in clip.sources, unliked = Clip.UNLIKED in clip.sources)
            }
        }
        // Edited copies of this clip (bottom-right): a count. They are picked in the clip view.
        if (copies > 0 && classic) Row(
            Modifier.align(Alignment.BottomEnd).padding(4.dp).background(RgPurple, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 2.dp)
                .semantics(mergeDescendants = true) { contentDescription = if (copies == 1) "1 edited copy" else "$copies edited copies" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!compact) { Icon(Icons.Default.ContentCut, null, tint = Color.White, modifier = Modifier.size(10.dp)); Spacer(Modifier.width(3.dp)) }
            Text("$copies", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        // New since the last sync and not opened yet: a small dot.
        if (unseen && !selecting) NewDot(Modifier.align(Alignment.TopStart).padding(6.dp), small = compact)
        // Selection tick (top-left).
        AnimatedVisibility(selecting, Modifier.align(Alignment.TopStart).padding(6.dp), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
            Box(
                Modifier.size(22.dp).clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.4f))
                    .border(2.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun TileLabel(text: String, bg: Color) {
    Text(text, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.background(bg, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
}

@Composable
private fun Banner(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String, action: String, onAction: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun EmptyHint(neverSynced: Boolean) {
    Column(Modifier.fillMaxWidth().padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.SwipeDown, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text(if (neverSynced) "Pull down to sync your likes" else "No liked clips found",
            style = MaterialTheme.typography.titleMedium)
        Text("New likes from the RedGifs app or website show up here after a sync.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 40.dp, vertical = 4.dp))
    }
}

/** The IDs as a set, for telling a clip's tile from the grid's header items. */
private fun shownIdSet(ids: List<String>): Set<String> = ids.toHashSet()

/** Under the Saved bar: the order by name, the filters, and every filter that is on as a chip that removes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SavedRow(vm: MainViewModel, s: LibraryState, side: Dp, onFilters: () -> Unit) {
    CompactTouch {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = side + 2.dp)) {
            SortTool(vm, chip = true)
            FiltersTool(vm, chip = true, onFilters)
            SavedStates(vm, s, basic = true)
        }
    }
}

/** The order of the list: a chip that names it, or (where a theme has no room for the row) a button. */
@Composable
private fun SortTool(vm: MainViewModel, chip: Boolean) {
    val a = vm.adv
    Box {
        var sortMenu by remember { mutableStateOf(false) }
        if (chip) androidx.compose.material3.AssistChip(onClick = { sortMenu = true }, label = { Text(a.sort.label) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, "Order", Modifier.size(18.dp)) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
        else IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Order: ${a.sort.label}") }
        DropdownMenu(sortMenu, { sortMenu = false }) {
            Sort.entries.forEach { o ->
                DropdownMenuItem(text = { Text(o.label) }, onClick = { sortMenu = false; vm.changeSort(o) },
                    trailingIcon = { if (o == a.sort) Icon(Icons.Default.Check, "Selected") })
            }
        }
    }
}

/** The way to the filters, with how many are on (their own chips may be further along the row than the screen is wide). */
@Composable
private fun FiltersTool(vm: MainViewModel, chip: Boolean, onFilters: () -> Unit) {
    val n = vm.adv.activeCount
    if (chip) androidx.compose.material3.AssistChip(onClick = onFilters, label = { Text(if (n > 0) "Filters · $n" else "Filters") },
        leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(18.dp)) })
    else IconButton(onClick = onFilters) {
        BadgedBox(badge = { if (n > 0) androidx.compose.material3.Badge(containerColor = MaterialTheme.colorScheme.primary) { Text("$n") } }) {
            Icon(Icons.Default.Tune, if (n > 0) "Filters: $n on" else "Filters")
        }
    }
}

/**
 * What narrows the list, each to be taken off again, and what there is to look at (new, failed, removed).
 * [basic]: with "On phone" as a chip of its own. Without it (a row shared with other things) it is said only
 * when it is off; the filters have it too.
 */
@Composable
private fun SavedStates(vm: MainViewModel, s: LibraryState, basic: Boolean) {
    val a = vm.adv
    @Composable fun on(label: String, clear: () -> Unit) = InputChip(selected = true, onClick = clear, label = { Text(label, maxLines = 1) },
        trailingIcon = { Icon(Icons.Default.Close, "Remove", Modifier.size(16.dp)) })
    // Right beside "Filters", so it is in view however many chips follow.
    if (vm.facet != null || a.activeCount > 0 || vm.filter !in setOf(Filter.Saved, Filter.All)) TextButton(onClick = vm::clearFilters) { Text("Clear") }
    // On by default: only what's on the phone. Off: everything, saved or not.
    if (basic) FilterChip(vm.filter == Filter.Saved, { vm.filter = if (vm.filter == Filter.Saved) Filter.All else Filter.Saved },
        { Text(if (s.keptOnline.isEmpty() && s.cloudOnly.isEmpty()) "On phone" else "All saved") },
        leadingIcon = if (vm.filter == Filter.Saved) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null)
    else if (vm.filter == Filter.All) on("Everything") { vm.filter = Filter.Saved }
    vm.facet?.let { f -> on("${f.kind.label}: ${f.value}") { vm.facet = null } }
    when (vm.filter) { Filter.New -> "Not saved"; Filter.HD -> "HD"; Filter.SD -> "SD"; Filter.Edited -> "Edited"; Filter.Phone -> "On phone"; else -> null }?.let { on(it) { vm.filter = Filter.Saved } }
    if (a.length != Length.Any) on(a.length.label) { vm.adv = a.copy(length = Length.Any) }
    a.vertical?.let { v -> on(if (v) "Vertical" else "Horizontal") { vm.adv = a.copy(vertical = null) } }
    a.sound?.let { v -> on(if (v) "With sound" else "Silent") { vm.adv = a.copy(sound = null) } }
    a.video?.let { v -> on(if (v) "Videos" else "GIFs and pictures") { vm.adv = a.copy(video = null) } }
    a.sexuality?.let { x -> on(if (x == AdvFilters.NO_LABEL) "No label" else x.replaceFirstChar { it.uppercase() }) { vm.adv = a.copy(sexuality = null) } }
    // Shown only when there is something: clips kept online only, new arrivals, failed downloads, clips the site has deleted.
    if (s.cloudOnly.isNotEmpty()) FilterChip(vm.filter == Filter.Cloud,
        { vm.filter = if (vm.filter == Filter.Cloud) Filter.Saved else Filter.Cloud },
        { Text("In my cloud only · %,d".format(s.inCloudOnly)) })
    if (s.keptOnline.isNotEmpty()) FilterChip(vm.filter == Filter.Online,
        { vm.filter = if (vm.filter == Filter.Online) Filter.Saved else Filter.Online },
        { Text("${s.onlineLabel} · %,d".format(s.keptOnline.size)) },
        leadingIcon = { Icon(Icons.Default.Cloud, null, Modifier.size(16.dp)) })
    if (s.unseen.isNotEmpty()) FilterChip(vm.filter == Filter.Unseen,
        { vm.filter = if (vm.filter == Filter.Unseen) Filter.Saved else Filter.Unseen },
        { Text("New · %,d".format(s.unseen.size)) })
    if (s.failed.isNotEmpty()) FilterChip(vm.filter == Filter.Failed,
        { vm.filter = if (vm.filter == Filter.Failed) Filter.Saved else Filter.Failed },
        { Text("Failed · %,d".format(s.failed.size)) },
        leadingIcon = { Icon(Icons.Default.ErrorOutline, null, Modifier.size(16.dp), tint = RgAmber) })
    if (s.dead.isNotEmpty()) FilterChip(vm.filter == Filter.Dead,
        { vm.filter = if (vm.filter == Filter.Dead) Filter.Saved else Filter.Dead },
        { Text("Removed · %,d".format(s.dead.size)) },
        leadingIcon = { Icon(Icons.Default.LinkOff, null, Modifier.size(16.dp)) })
}
