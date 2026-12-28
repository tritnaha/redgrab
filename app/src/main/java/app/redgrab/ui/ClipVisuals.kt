package app.redgrab.ui

import app.redgrab.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.HeartBroken
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.border
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.lerp
import app.redgrab.Clip
import app.redgrab.Library
import app.redgrab.LibraryState
import app.redgrab.MainViewModel
import kotlin.math.ceil

/**
 * The one status icon every clip carries. Shape says where the clip comes from, fill and colour
 * say whether it's on the phone:
 *
 *   heart     = in your likes          bookmark = only in one of your collections
 *   globe     = found online (any site)    folder   = a file you imported
 *   broken heart = was in your likes or RedGifs collections and no longer is (kept because it is saved)
 *   outline, white = not on the phone   filled, green = saved on the phone
 */
@Composable
fun SourceIcon(liked: Boolean, inCollection: Boolean, saved: Boolean, size: Dp = 20.dp, imported: Boolean = false, unliked: Boolean = false) {
    val tint = if (saved) RgGreen else Color.White
    val (icon, what) = when {
        imported -> Icons.Default.Folder to "Imported"
        liked -> (if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder) to "Liked"
        inCollection -> (if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder) to "In a collection"
        unliked -> Icons.Default.HeartBroken to "No longer liked"
        else -> Icons.Default.Public to "Found online"
    }
    Icon(icon, "$what, ${if (saved) "saved on this phone" else "not saved"}", tint = tint, modifier = Modifier.size(size))
}

/** Thumbnail to show: the copy stored on the phone when there is one (works offline), else RedGifs' image. */
fun thumbModel(s: LibraryState, lib: Library, clip: Clip): Any? =
    if (clip.id in s.localThumbs) lib.thumbFile(clip.id) else clip.thumb

/** Tile shape: 3:4 in the even grid; the clip's own shape (within limits) on the wall. */
fun tileAspect(clip: Clip, wall: Boolean): Float =
    if (!wall || clip.width <= 0 || clip.height <= 0) 0.75f
    else (clip.width.toFloat() / clip.height).coerceIn(0.5f, 1.8f)

/** Layout options for the clip grids: even grid or wall, and how many previews per row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewSheet(vm: MainViewModel, onClose: () -> Unit) {
    val cfg = LocalConfiguration.current
    // Rough count of previews visible at once on this screen (below the header, above the tab bar).
    fun perScreen(cols: Int): Int {
        val tileW = (cfg.screenWidthDp - 24 - 6 * (cols - 1)) / cols.toFloat()
        val tileH = tileW / (if (vm.wall) 0.7f else 0.75f)
        val rows = (cfg.screenHeightDp - 150) / (tileH + 6)
        return cols * ceil(rows).toInt().coerceAtLeast(1)
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding()) {
            Text("View", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            // Three ready-made layouts; the two rows under them set each part on its own. A theme with a top of its own keeps its own.
            if (look.head != Head.Classic) Text("Layout: set by the theme.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else {
                val layout = ListLayout.of(vm.controls, vm.searchAt)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ListLayout.entries.forEachIndexed { i, l ->
                        SegmentedButton(layout == l, { vm.changeLayout(l) }, SegmentedButtonDefaults.itemShape(i, ListLayout.entries.size)) { Text(l.label) }
                    }
                }
                ViewPart("Controls", ListLayout.CONTROLS, vm.controls, vm::changeControls)
                ViewPart("Search", ListLayout.SEARCH, vm.searchAt, vm::changeSearchAt)
                // What only one of those places has: the row of filters online, and how a floating search behaves.
                if (vm.controls == ListLayout.ROWS) ViewPart("Filter row", ListLayout.FILTER_ROW, vm.filterRow, vm::changeFilterRow)
                if (vm.searchAt == ListLayout.FLOATING) ViewPart("Floating", ListLayout.FLOATING_STYLE, vm.floating, vm::changeFloating)
            }
            Spacer(Modifier.height(16.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(!vm.wall, { vm.changeWall(false) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Grid") }
                SegmentedButton(vm.wall, { vm.changeWall(true) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Wall") }
            }
            Text(if (vm.wall) "Wall: every preview keeps its own shape (tall clips are tall), packed like a mosaic."
                else "Grid: every preview is the same size, in even rows.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp))

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Preview size", fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text("${vm.columns} per row · about ${perScreen(vm.columns)} on screen",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Large", style = MaterialTheme.typography.labelSmall)
                Slider(vm.columns.toFloat(), { vm.changeColumns(it.toInt()) }, valueRange = 2f..6f, steps = 3, modifier = Modifier.weight(1f))
                Text("Small", style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.width(1.dp))
            Text("Applies to both the Saved and the Online view.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Clips per row for a screen of [widthDp] × [heightDp]: the chosen number when the phone is
 * upright; turned sideways, as many more as keep the tiles about the size they were.
 */
fun columnsFor(chosen: Int, widthDp: Int, heightDp: Int): Int =
    if (widthDp <= heightDp || heightDp <= 0) chosen
    else kotlin.math.round(chosen * widthDp.toFloat() / heightDp).toInt().coerceIn(chosen, 14)

/** Clips per row on the screen as it is held right now (see [columnsFor]). */
@androidx.compose.runtime.Composable
fun gridColumns(chosen: Int): Int {
    val c = androidx.compose.ui.platform.LocalConfiguration.current
    return columnsFor(chosen, c.screenWidthDp, c.screenHeightDp)
}

/**
 * Keeps a grid in step with the clip view: while clips are paged through in it, the grid behind
 * scrolls so that the clip on show is in view, and that clip's tile is marked (see [spotlit]).
 * Closing the clip view therefore leaves you at the clip you last saw, not at the one you first
 * tapped. The mark stays a few seconds after closing. Returns the ID to mark, or null.
 * [ids] are the grid's clips in order; the grid's first items are headers, not clips.
 */
@androidx.compose.runtime.Composable
fun followClipView(vm: app.redgrab.MainViewModel, grid: androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState, ids: List<String>,
                   /** Rows the grid has after the clips (a "load more" line), which are not rows before them. */ trailing: Int = 0,
    place: ((at: Int, total: Int) -> Int)? = null): String? {
    val current = vm.player?.let { it.ids.getOrNull(it.index) }
    var spot by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val list by androidx.compose.runtime.rememberUpdatedState(ids)
    // Where in the grid clip number [at] is, for a grid with rows among or after its clips; without it, the clips are the grid's last rows.
    val placed by androidx.compose.runtime.rememberUpdatedState(place)
    androidx.compose.runtime.LaunchedEffect(current) {
        if (current == null) { kotlinx.coroutines.delay(3500); spot = null; return@LaunchedEffect }
        spot = current
        val at = list.indexOf(current)
        if (at < 0 || grid.layoutInfo.visibleItemsInfo.any { it.key == current }) return@LaunchedEffect
        val total = grid.layoutInfo.totalItemsCount
        grid.scrollToItem(placed?.invoke(at, total)?.coerceIn(0, (total - 1).coerceAtLeast(0)) ?: ((total - list.size - trailing).coerceAtLeast(0) + at))
    }
    return spot
}

/** The mark on the tile of the clip that is (or was just) open: a bright frame. */
fun androidx.compose.ui.Modifier.spotlit(on: Boolean, shape: androidx.compose.ui.graphics.Shape, color: androidx.compose.ui.graphics.Color): androidx.compose.ui.Modifier =
    if (on) this.then(androidx.compose.ui.Modifier.border(androidx.compose.foundation.BorderStroke(3.dp, color), shape)) else this

/** One part of the layout: its name and the places it can be in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewPart(name: String, options: List<String>, value: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(84.dp))
        SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
            options.forEachIndexed { i, o ->
                SegmentedButton(value == i, { onChange(i) }, SegmentedButtonDefaults.itemShape(i, options.size), icon = {}) { Text(o, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

/**
 * New to you: a small dot in a corner of a clip, the same on saved and online clips. Quiet on purpose: the theme's colour
 * taken halfway to grey, inside a dark ring that keeps it readable on a bright picture.
 */
@Composable
fun NewDot(modifier: Modifier = Modifier, small: Boolean = false) {
    Box(modifier.size(if (small) 7.dp else 8.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(1.5.dp)
        .background(lerp(MaterialTheme.colorScheme.primary, Color(0xFF8A8A95), 0.5f), CircleShape))
}
