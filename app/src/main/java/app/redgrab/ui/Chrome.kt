package app.redgrab.ui

import androidx.compose.material.icons.filled.Visibility
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxSize
import app.redgrab.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Height of the compact bottom navigation (without the system gesture area below it). */
val NavBarHeight = 52.dp

/** Height of the compact top bars. */
val TopBarHeight = 52.dp

/**
 * The bars that slide away while you scroll a grid: 0 = fully shown, 1 = fully hidden.
 * [lead]: what the screen on show puts in the bottom bar beside the tabs (its search, in a theme that has it there).
 * [dock]: the height of what that screen keeps above the bottom bar, so messages stay clear of it.
 */
class ChromeState {
    var hidden by mutableFloatStateOf(0f)
    var lead by mutableStateOf<(@Composable () -> Unit)?>(null)
    var dock by mutableStateOf(0.dp)
}

val LocalChrome = staticCompositionLocalOf { ChromeState() }

/** Space the bottom navigation covers (bar + gesture area). Grids pad their end by this. */
val LocalNavPad = compositionLocalOf { 0.dp }

/**
 * Spacing for the two layouts. Grid: small gaps and soft corners. Wall: tiles run edge to edge
 * with hairline gaps and square corners, so the screen is nearly all picture. [head] is the
 * extra side padding for the rows above the tiles (search, chips), which never run to the edge.
 */
data class GridMetrics(val side: Dp, val gap: Dp, val corner: Dp, val head: Dp)

/** [look]: a theme's own corners, gaps and margins take the place of the app's in the even grid. The wall is all picture in every theme. */
fun gridMetrics(wall: Boolean, look: Look = Look()) =
    if (wall) GridMetrics(side = 0.dp, gap = 2.dp, corner = 0.dp, head = 10.dp)
    else (look.side ?: 6.dp).let { side -> GridMetrics(side = side, gap = look.gap ?: 4.dp, corner = look.corner ?: 8.dp, head = (10.dp - side).coerceAtLeast(4.dp)) }

/**
 * Top-bar behaviour for the clip grids: the bar slides away as you scroll down and returns as
 * soon as you scroll up, and the bottom navigation follows it. [pinned] keeps both in place
 * (while selecting or searching). Nothing hides when the list is too short to scroll.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberChromeScroll(grid: LazyStaggeredGridState, pinned: Boolean): TopAppBarScrollBehavior {
    val chrome = LocalChrome.current
    val top = rememberTopAppBarState()
    val pinnedNow by rememberUpdatedState(pinned)
    val canScroll = remember(grid, top) {
        { !pinnedNow && (grid.canScrollForward || grid.canScrollBackward || top.heightOffset < 0f) }
    }
    val behavior = TopAppBarDefaults.enterAlwaysScrollBehavior(top, canScroll)
    LaunchedEffect(pinned) { if (pinned) top.heightOffset = 0f }
    LaunchedEffect(top) { snapshotFlow { top.collapsedFraction }.collect { chrome.hidden = it } }
    return behavior
}

/** Shrinks to nothing as the top bar slides away ([fraction] 0 → 1) and comes back with it: on any scroll up, wherever the list is. */
internal fun Modifier.collapseWith(fraction: () -> Float) = clipToBounds().layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val h = (p.height * (1f - fraction().coerceIn(0f, 1f))).roundToInt()
    layout(p.width, h) { p.place(0, h - p.height) }
}

/**
 * Pinch on a grid to change how many previews fit per row: spread two fingers for bigger
 * previews ([onStep] -1), pinch for smaller ones (+1). One-finger scrolling is untouched.
 */
@Composable
fun pinchColumns(onStep: (Int) -> Unit): Modifier {
    val step by rememberUpdatedState(onStep)
    val haptic = LocalHapticFeedback.current
    return Modifier.pointerInput(Unit) {
        awaitEachGesture {
            var zoom = 1f
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.changes.count { it.pressed } >= 2) {
                    zoom *= ev.calculateZoom()
                    ev.changes.forEach { it.consume() } // the grid must not scroll while pinching
                    if (zoom > 1.3f || zoom < 0.77f) {
                        step(if (zoom > 1f) -1 else 1)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        zoom = 1f
                    }
                }
            } while (ev.changes.any { it.pressed })
        }
    }
}

data class NavItem(val key: Int, val label: String, val icon: ImageVector, val badge: Boolean = false)

/**
 * A compact bottom navigation: 52 dp instead of Material's 80 dp, small icon over a small
 * label, the selected destination in the accent colour. [systemInset] is the gesture-bar
 * space below it. In a theme with the search in this bar the tabs are icons at its end and
 * [lead] has the rest; without a [lead] the name of the tab stands there.
 */
@Composable
fun CompactNavBar(items: List<NavItem>, selected: Int, systemInset: Dp, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null) {
    val l = look
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        if (l.search == SearchAt.Tabs) Row(Modifier.padding(bottom = systemInset).height(NavBarHeight), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(start = 8.dp, end = 2.dp), contentAlignment = Alignment.CenterStart) {
                if (lead != null) lead()
                else Text(l.text(items.firstOrNull { it.key == selected }?.label ?: ""), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
            }
            Row(Modifier.fillMaxHeight().selectableGroup()) {
                items.forEach { item ->
                    val on = item.key == selected
                    val tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    Box(Modifier.width(50.dp).fillMaxHeight().selectable(selected = on, role = Role.Tab) { onSelect(item.key) }.semantics { contentDescription = item.label },
                        contentAlignment = Alignment.Center) {
                        Box {
                            Icon(item.icon, null, tint = tint, modifier = Modifier.size(23.dp))
                            if (item.badge) Box(Modifier.align(Alignment.TopEnd).size(7.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                        }
                        // The tab on show: a short rule under its icon, in place of the name.
                        if (on) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp).width(18.dp).height(2.dp).background(tint))
                    }
                }
            }
        } else
        Row(Modifier.padding(bottom = systemInset).height(NavBarHeight).selectableGroup(), horizontalArrangement = Arrangement.SpaceEvenly) {
            items.forEach { item ->
                val on = item.key == selected
                val tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.weight(1f).fillMaxHeight().selectable(selected = on, role = Role.Tab) { onSelect(item.key) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Box {
                        Icon(item.icon, null, tint = tint, modifier = Modifier.size(22.dp))
                        if (item.badge) Box(Modifier.align(Alignment.TopEnd).size(7.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                    }
                    // In the theme's lettering. Its own look keeps the plain weights it had.
                    if (l.label == null && !l.caps) Text(item.label, color = tint, fontSize = 10.sp, lineHeight = 13.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                    else Text(l.text(item.label), style = MaterialTheme.typography.labelSmall, color = tint, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1,
                        modifier = Modifier.semantics { contentDescription = item.label })
                }
            }
        }
    }
}

/** One line that says as much as there is room for: the first of [texts] (longest first) that fits, and only the last is ever cut short. */
@Composable
internal fun Fitting(texts: List<String>, style: androidx.compose.ui.text.TextStyle, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    if (texts.size == 1) return Text(texts[0], style = style, color = color, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = modifier)
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val room = constraints.maxWidth
        val text = remember(texts, style, room, androidx.compose.ui.platform.LocalDensity.current) { texts.firstOrNull { measure.measure(it, style, softWrap = false, maxLines = 1).size.width <= room } ?: texts.last() }
        Text(text, style = style, color = color, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
fun BarSearchField(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    autoFocus: Boolean = false, leadingIcon: Boolean = false, onSearch: (() -> Unit)? = null, onClose: (() -> Unit)? = null,
    onFocus: ((Boolean) -> Unit)? = null,
) = BarSearchField(value, onChange, listOf(placeholder), modifier, autoFocus, leadingIcon, onSearch, onClose, onFocus)

/**
 * A slim (40 dp) search field for top bars and grid headers. [onClose] adds a close button
 * that is always there; otherwise a clear button shows while there is text. [placeholders]: longest first, as in [Fitting].
 */
@Composable
fun BarSearchField(
    value: String, onChange: (String) -> Unit, placeholders: List<String>, modifier: Modifier = Modifier,
    autoFocus: Boolean = false, leadingIcon: Boolean = false, onSearch: (() -> Unit)? = null, onClose: (() -> Unit)? = null,
    onFocus: ((Boolean) -> Unit)? = null,
) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { if (autoFocus) runCatching { focus.requestFocus() } }
    val style = MaterialTheme.typography.bodyMedium
    Row(
        modifier.fillMaxWidth().height(40.dp)
            // Round as a pill in the app's own look; a theme with corners of its own gives the field those.
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, androidx.compose.foundation.shape.RoundedCornerShape(look.corner?.coerceAtLeast(2.dp) ?: 20.dp))
            .padding(start = if (leadingIcon) 10.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon) {
            Icon(androidx.compose.material.icons.Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Fitting(placeholders, style, MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.foundation.text.BasicTextField(
                value, onChange, singleLine = true,
                textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSearch?.invoke() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).then(if (onFocus == null) Modifier else Modifier.onFocusChanged { onFocus(it.isFocused) }),
            )
        }
        if (onClose != null || value.isNotEmpty()) {
            androidx.compose.material3.IconButton(onClick = { if (onClose != null) onClose() else onChange("") }, modifier = Modifier.size(40.dp)) {
                Icon(androidx.compose.material.icons.Icons.Default.Close, if (onClose != null) "Close search" else "Clear", modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** A message that takes a screen's place when its content can't be shown: optional icon, a line or two, optional button. */
@Composable
fun Notice(modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, title: String, body: String? = null,
           action: String? = null, onAction: () -> Unit = {}) {
    androidx.compose.foundation.layout.Column(modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        if (icon != null) {
            androidx.compose.material3.Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
        }
        androidx.compose.material3.Text(title, style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (body != null) androidx.compose.material3.Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        if (action != null) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
            androidx.compose.material3.Button(onClick = onAction) { androidx.compose.material3.Text(action) }
        }
    }
}

/** Rows of chips sit closer together than Material's 48 dp touch targets allow: 40 dp inside this. */
@Composable
fun CompactTouch(content: @Composable () -> Unit) =
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 40.dp, content = content)

/**
 * Search and the SFW eye near the thumb, for the layout that keeps them out of the bar: small, in the middle so neither hand
 * is favoured and the page pill keeps its corner. Three ways of it ([app.redgrab.ListLayout.FLOATING_STYLE]): gone with the bars
 * while the list is read, always there, or search alone as a round button above the page pill, where a tile shows neither its
 * length nor its mark. [fraction]: how far the bars are hidden.
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.FloatingTools(vm: app.redgrab.MainViewModel, navPad: androidx.compose.ui.unit.Dp, fraction: () -> Float, onSearch: () -> Unit) {
    val style = vm.floating
    val hides = style == app.redgrab.ListLayout.HIDES
    val gone by remember(hides) { androidx.compose.runtime.derivedStateOf { hides && fraction() > 0.95f } }
    if (gone) return
    if (style == app.redgrab.ListLayout.CORNER) {
        Box(
            Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = navPad + 56.dp)
                .shadow(6.dp, androidx.compose.foundation.shape.CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, androidx.compose.foundation.shape.CircleShape),
        ) { androidx.compose.material3.IconButton(onClick = onSearch) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Search, "Search") } }
        return
    }
    Row(
        Modifier.align(Alignment.BottomCenter).padding(bottom = navPad + 12.dp)
            .graphicsLayer { val f = if (hides) fraction() else 0f; alpha = 1f - f; translationY = f * 72.dp.toPx() }
            .shadow(6.dp, androidx.compose.foundation.shape.CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, androidx.compose.foundation.shape.CircleShape)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.IconButton(onClick = onSearch) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Search, "Search") }
        // Turning SFW on is here; while it is on, the eye is in the bar, where it stays in view.
        if (!vm.sfw) androidx.compose.material3.IconButton(onClick = { vm.changeSfw(true) }) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Visibility, "Turn on SFW mode")
        }
    }
}
