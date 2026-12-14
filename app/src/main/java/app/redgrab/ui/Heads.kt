package app.redgrab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.random.Random

/** One of the things a list can be switched to: a collection, a kind of clip, a feed. [menu]: it opens a list to choose from. */
class HeadLabel(val text: String, val count: Int? = null, val band: Color? = null, val on: Boolean = false, val menu: Boolean = false, val pick: () -> Unit)

/**
 * Everything a list of clips puts around itself. Each screen says what it has; the theme decides where it goes
 * ([ListHead] at the top, [ListDock] and the bottom bar below). Nothing here is left out by any theme.
 *
 * [nameMenu]: the menu behind the name (what to show, which site), given whether it is open and how to close it.
 * [nameLeads]: where the top is a row of labels, the name is the first of them. [labels]: what the list can be
 * switched to with one tap. [chips]: the screen's own row of chips. [states]: the same, as loose chips for a row
 * shared with the labels; [rowTools] the two buttons that go with them. [searchTools]: what sits beside the search.
 * [searchable]: there is something to search (not while the list is held back: no sign-in, SFW mode, no connection).
 * [keepSearch]: a search that is hidden behind an icon stays open (something is typed and narrows the list).
 */
class HeadParts(
    val name: String, val sub: String,
    val online: Boolean = false,
    val back: (() -> Unit)? = null, val backLabel: String = "Back",
    val nameLeads: Boolean = false,
    val nameMenu: @Composable (open: Boolean, close: () -> Unit) -> Unit,
    val labels: List<HeadLabel> = emptyList(),
    val actions: @Composable RowScope.() -> Unit,
    val searchable: Boolean = true,
    val query: String, val onQuery: (String) -> Unit, val hint: String, val onSearch: (() -> Unit)? = null,
    val keepSearch: Boolean = false, val onCloseSearch: () -> Unit = {},
    /** Told when the search box gets or loses the cursor. */
    val onSearchFocus: ((Boolean) -> Unit)? = null,
    val searchTools: (@Composable RowScope.() -> Unit)? = null,
    val suggestions: (@Composable () -> Unit)? = null,
    val chips: (@Composable () -> Unit)? = null,
    val states: (@Composable RowScope.() -> Unit)? = null,
    val rowTools: (@Composable RowScope.() -> Unit)? = null,
)

/**
 * Slides away with the list as [bar] says and is back on any scroll up. It tells [bar] its height, as a top bar
 * of Material's would, so the whole of it goes, one for one with the finger.
 */
@OptIn(ExperimentalMaterial3Api::class)
private fun Modifier.collapsing(bar: TopAppBarState) = clipToBounds().layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    if (bar.heightOffsetLimit != -p.height.toFloat()) bar.heightOffsetLimit = -p.height.toFloat()
    val h = (p.height + bar.heightOffset).roundToInt().coerceIn(0, p.height)
    layout(p.width, h) { p.place(0, h - p.height) }
}

/** A row that runs on under what stands after it: its last stretch fades out, so a label there isn't cut off sharp. */
private fun Modifier.fadeEnd(width: Dp = 16.dp) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val w = width.toPx()
    drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - w, endX = size.width),
        topLeft = Offset(size.width - w, 0f), size = Size(w, size.height), blendMode = BlendMode.DstIn)
}

/** The top of a list of clips in a theme with a top of its own (every [Head] but the classic one). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListHead(p: HeadParts, bar: TopAppBarState) {
    val l = look
    val c = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    // The one sign of the online side besides the switch: the line under the top takes the accent.
    val rule = if (p.online) c.primary.copy(alpha = 0.7f) else c.outlineVariant
    Column(Modifier.fillMaxWidth().background(c.background).windowInsetsPadding(WindowInsets.statusBars)) {
        Column(Modifier.collapsing(bar)) {
            // (No bar of Material's around these: icons and text get the colour such a bar would give them.)
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp, LocalContentColor provides c.onSurface) {
                when (l.head) {
                    Head.Classic -> Unit
                    Head.Labels -> Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Back(p)
                        Row(Modifier.weight(1f).fadeEnd().horizontalScroll(rememberScrollState()).padding(start = if (p.back == null) 8.dp else 0.dp, end = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (p.nameLeads) Box {
                                TapeLabel(HeadLabel(p.name, on = true, menu = true) { menu = true })
                                p.nameMenu(menu) { menu = false }
                            }
                            p.labels.forEach { TapeLabel(it) }
                        }
                        p.actions(this)
                    }
                    Head.Line -> {
                        Row(Modifier.height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                            Back(p)
                            Box(Modifier.weight(1f)) {
                                Row(Modifier.fillMaxHeight().clickable(onClickLabel = "Choose what to show") { menu = true }.padding(start = if (p.back == null) 12.dp else 0.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(l.text(p.name), style = MaterialTheme.typography.titleMedium, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 190.dp).semantics { contentDescription = p.name })
                                    Icon(Icons.Default.ArrowDropDown, null, Modifier.size(20.dp))
                                    Text(p.sub, style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(start = 4.dp))
                                }
                                p.nameMenu(menu) { menu = false }
                            }
                            p.actions(this)
                        }
                        HorizontalDivider(color = rule)
                    }
                    Head.Bill -> {
                        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Back(p)
                            Box(Modifier.weight(1f)) {
                                Column(Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "Choose what to show") { menu = true }
                                    .padding(start = if (p.back == null) 14.dp else 2.dp, end = 4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(l.text(p.name), style = MaterialTheme.typography.headlineSmall, color = if (p.online) c.primary else c.onSurface, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = p.name })
                                        Icon(Icons.Default.ArrowDropDown, null, Modifier.size(24.dp))
                                    }
                                    Text(p.sub, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                p.nameMenu(menu) { menu = false }
                            }
                            p.actions(this)
                        }
                        if (p.searchable) SearchRow(p, Modifier.padding(start = 10.dp, end = if (p.searchTools == null) 10.dp else 2.dp, top = 6.dp, bottom = 4.dp))
                        if (p.searchable) p.suggestions?.invoke()
                        p.chips?.invoke()
                    }
                    Head.Slim -> {
                        val open = p.searchable && (searching || p.keepSearch)
                        Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (open) {
                                BarSearchField(p.query, p.onQuery, p.hint, Modifier.weight(1f).padding(start = 8.dp), autoFocus = p.query.isEmpty(),
                                    onSearch = p.onSearch?.let { go -> { go(); searching = false } }, onClose = { searching = false; p.onCloseSearch() }, onFocus = p.onSearchFocus)
                                p.searchTools?.invoke(this)
                            } else {
                                Back(p)
                                Box(Modifier.weight(1f)) {
                                    Column(Modifier.fillMaxHeight().clickable(onClickLabel = "Choose what to show") { menu = true }.padding(start = if (p.back == null) 12.dp else 0.dp, end = 4.dp),
                                        verticalArrangement = Arrangement.Center) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(l.text(p.name), style = MaterialTheme.typography.labelLarge, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = p.name })
                                            Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp))
                                        }
                                        Text(p.sub, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    p.nameMenu(menu) { menu = false }
                                }
                                if (p.searchable) IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, "Search") }
                                p.actions(this)
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = rule)
                        if (open) p.suggestions?.invoke()
                        if (p.labels.isNotEmpty() || p.states != null || p.rowTools != null) {
                            Row(Modifier.height(38.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f).fadeEnd().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    p.states?.invoke(this)
                                    p.labels.forEach { StarLabel(it) }
                                }
                                p.rowTools?.invoke(this)
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = c.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

/**
 * What a theme with its search below puts above the tabs: the screen's chips, and the search itself unless that
 * is in the bottom bar ([TabsSearch]). What is typed is answered right above the search, where the thumb is.
 */
@Composable
fun ListDock(p: HeadParts, modifier: Modifier = Modifier) {
    val l = look
    // A surface, so a tap between the chips doesn't land on the clip behind them.
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (p.searchable) p.suggestions?.invoke()
            CompactTouch {
                p.chips?.let { Box(Modifier.padding(top = 3.dp)) { it() } }
                if (l.search == SearchAt.Dock && p.searchable) SearchRow(p, Modifier.padding(start = 8.dp, end = if (p.searchTools == null) 8.dp else 2.dp, top = 3.dp, bottom = 5.dp))
            }
        }
    }
}

/** The search as it sits in the bottom bar, beside the tabs. There is less room there: the hint loses what it has in brackets. */
@Composable
fun TabsSearch(p: HeadParts) = CompactTouch { SearchRow(p, Modifier, p.hint.substringBefore(" (").removeSuffix("…")) }

@Composable
private fun SearchRow(p: HeadParts, modifier: Modifier, hint: String = p.hint) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    BarSearchField(p.query, p.onQuery, hint, Modifier.weight(1f), leadingIcon = true, onSearch = p.onSearch, onFocus = p.onSearchFocus)
    p.searchTools?.invoke(this)
}

/**
 * What a list keeps at the bottom in a theme that has its search there: the dock above the tabs, and the search
 * in the bottom bar where the theme wants it in that. Called after the list itself, so it lies on top of it.
 * [navPad]: the room the bottom bar takes. [onHeight]: the dock's height in pixels (0 without one), for the list to end clear of it.
 * It slides away with the bottom bar, and stands on the keyboard while something is typed.
 */
@Composable
fun ListBelow(p: HeadParts?, navPad: Dp, onHeight: (Int) -> Unit) {
    val l = look
    val chrome = LocalChrome.current
    val density = LocalDensity.current
    val now by rememberUpdatedState(p)
    val tabs = p != null && p.searchable && l.search == SearchAt.Tabs
    DisposableEffect(tabs) {
        if (tabs) chrome.lead = { now?.let { TabsSearch(it) } }
        onDispose { if (tabs) chrome.lead = null }
    }
    // (Nothing to put there: no dock, not an empty strip.)
    val show = p != null && l.below && (p.chips != null || (p.searchable && l.search == SearchAt.Dock))
    var px by remember { mutableIntStateOf(0) }
    DisposableEffect(show) { onDispose { px = 0; chrome.dock = 0.dp; onHeight(0) } }
    if (p == null || !show) return
    val keys = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val edge = if (l.search == SearchAt.Tabs) NavBarHeight + maxOf(navPad - NavBarHeight, keys) else maxOf(navPad, keys)
    val navPx = with(density) { navPad.toPx() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        ListDock(p, Modifier.offset { IntOffset(0, (chrome.hidden * (px + navPx)).roundToInt()) }.padding(bottom = edge)
            .onSizeChanged { if (it.height != px) { px = it.height; chrome.dock = with(density) { px.toDp() }; onHeight(px) } })
    }
}

@Composable
private fun Back(p: HeadParts) { p.back?.let { IconButton(onClick = it) { Icon(Icons.AutoMirrored.Filled.ArrowBack, p.backLabel) } } }

/** A label as on the spine of a tape: label stock when it is the one shown, the band of its collection down its edge. */
@Composable
private fun TapeLabel(x: HeadLabel) {
    val c = MaterialTheme.colorScheme
    val ink = if (x.on) c.onPrimary else c.onSurface
    Row(Modifier.height(30.dp).clip(RoundedCornerShape(2.dp)).background(if (x.on) c.primary else c.surfaceContainerHigh)
        .clickable(role = if (x.menu) Role.DropdownList else Role.Tab, onClick = x.pick).semantics { if (!x.menu) selected = x.on },
        verticalAlignment = Alignment.CenterVertically) {
        if (x.band != null) Box(Modifier.width(5.dp).fillMaxHeight().background(x.band))
        Text(look.text(x.text), style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 1,
            modifier = Modifier.padding(start = 8.dp, end = if (x.count == null && !x.menu) 8.dp else 0.dp).semantics { contentDescription = x.text })
        x.count?.let { Text("%,d".format(it), style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = 0.6f), modifier = Modifier.padding(start = 6.dp, end = if (x.menu) 0.dp else 8.dp)) }
        if (x.menu) Icon(Icons.Default.ArrowDropDown, null, Modifier.padding(end = 2.dp).size(18.dp), tint = ink)
    }
}

/** A name with its own small figure of dots and lines, as a chart names a constellation. */
@Composable
private fun StarLabel(x: HeadLabel) {
    val c = MaterialTheme.colorScheme
    val tint = if (x.on) c.primary else c.onSurfaceVariant
    Row(Modifier.fillMaxHeight().clickable(role = if (x.menu) Role.DropdownList else Role.Tab, onClick = x.pick).semantics { if (!x.menu) selected = x.on }
        .drawBehind { if (x.on) drawLine(tint, Offset(0f, size.height - 1.dp.toPx()), Offset(size.width, size.height - 1.dp.toPx()), 1.5.dp.toPx()) },
        verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(18.dp)) { figure(x.text, tint) }
        Text(look.text(x.text), style = MaterialTheme.typography.labelSmall, color = if (x.on) c.onSurface else c.onSurfaceVariant, maxLines = 1,
            modifier = Modifier.padding(start = 6.dp).semantics { contentDescription = x.text })
        x.count?.let { Text("%,d".format(it), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.padding(start = 5.dp)) }
        if (x.menu) Icon(Icons.Default.ArrowDropDown, null, Modifier.size(16.dp), tint = tint)
    }
}

/** The figure of [name]: three to five stars joined by a line, the same every time for the same name. */
fun DrawScope.figure(name: String, color: Color) {
    val r = Random(name.lowercase().hashCode())
    val n = 3 + r.nextInt(3)
    val stars = List(n) { Offset(size.width * (0.08f + 0.84f * r.nextFloat()), size.height * (0.1f + 0.8f * r.nextFloat())) }.sortedBy { it.x }
    val bright = r.nextInt(n)
    for (i in 1 until n) drawLine(color.copy(alpha = 0.5f), stars[i - 1], stars[i], strokeWidth = 1f)
    stars.forEachIndexed { i, at -> drawCircle(color, (if (i == bright) 1.9f else 1.2f).dp.toPx(), at) }
}
