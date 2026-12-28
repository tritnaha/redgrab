package app.redgrab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.redgrab.ui.AppThemes
import app.redgrab.ui.ClipBand
import app.redgrab.ui.ClipMark
import app.redgrab.ui.ClipSign
import app.redgrab.ui.CompactNavBar
import app.redgrab.ui.GroupCard
import app.redgrab.ui.GroupHead
import app.redgrab.ui.ShelfSign
import app.redgrab.ui.chip
import app.redgrab.ui.editorLines
import app.redgrab.ui.perforated
import app.redgrab.ui.signsShelves
import app.redgrab.ui.CompactTouch
import app.redgrab.ui.Head
import app.redgrab.ui.HeadLabel
import app.redgrab.ui.HeadParts
import app.redgrab.ui.ListDock
import app.redgrab.ui.ListHead
import app.redgrab.ui.MarkState
import app.redgrab.ui.NavItem
import app.redgrab.ui.RedGrabTheme
import app.redgrab.ui.SearchAt
import app.redgrab.ui.TabsSearch
import app.redgrab.ui.TileFrame
import app.redgrab.ui.evenTile
import app.redgrab.ui.gridMetrics
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws the list of clips in each theme that has a look of its own, on the computer: no phone, no emulator.
 * For judging a look while it is made. Only with LOOKS set (LOOKS=1 ./gradlew testDebugUnitTest --tests '*LooksTest');
 * the pictures go to app/build/looks. What is drawn here is sample content around the themes' real pieces
 * ([ListHead], [ListDock], the bottom bar, the clips' marks), not the screens themselves: those are checked on the emulator.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "w412dp-h915dp-420dpi")
class LooksTest {
    companion object {
        // Asked before anything of Android is set up for the test, so an ordinary test run doesn't wait for that.
        @org.junit.BeforeClass @JvmStatic fun onlyWhenAskedFor() = assumeTrue("LOOKS isn't set", System.getenv("LOOKS") != null)
    }

    @Test fun theListsInEachTheme() {
        System.setProperty("roborazzi.test.record", "true")
        for (t in AppThemes.all.filter { it.look.head != Head.Classic }) for (online in listOf(false, true))
            captureRoboImage(filePath = "build/looks/${t.id}-${if (online) "online" else "saved"}.png") { RedGrabTheme(t.id) { Sample(online) } }
    }

    /** Statistics ([app.redgrab.ui.StatsView]): a ranking and the history, in each theme with a look of its own and in the app's own. */
    @Test fun statisticsInEachTheme() {
        System.setProperty("roborazzi.test.record", "true")
        val names = listOf("eveningwalker", "coastline_22", "hillside", "a_very_long_name_that_runs_past_the_edge_of_the_row", "northlight", "quiet.harbour")
        val ranked = names.mapIndexed { i, n -> app.redgrab.ui.StatLine(n, null, "${i + 1}", n, null, if (i == 2) "Edited · 0:08" else "0:${31 - i * 4}", "${listOf(112, 48, 17, 9, 9, 1)[i]}×") }
        val history = names.mapIndexed { i, n -> app.redgrab.ui.StatLine(n, when (i) { 0 -> "Today"; 2 -> "Yesterday"; 4 -> "Sat 5 Dec"; else -> null }, null, n, null,
            if (i % 3 == 1) "Shared" else "Viewed", "${21 - i * 2}:0$i") }
        for (t in AppThemes.all.filter { it.look.head != Head.Classic } + AppThemes.all.first()) for (view in listOf(app.redgrab.ui.Stats.VIEWED, app.redgrab.ui.Stats.HISTORY))
            captureRoboImage(filePath = "build/looks/${t.id}-statistics-${if (view == app.redgrab.ui.Stats.HISTORY) "history" else "viewed"}.png") {
                RedGrabTheme(t.id) { app.redgrab.ui.StatsView(view, 30, if (view == app.redgrab.ui.Stats.HISTORY) history else ranked, {}, {}, {}, {}) }
            }
    }

    /** The pieces a theme carries past the lists: its mark in the clip view, a collection's sign, Settings' groups, the editor's lines. */
    @Test fun whatEachThemeCarriesFurther() {
        System.setProperty("roborazzi.test.record", "true")
        for (t in AppThemes.all.filter { it.look.head != Head.Classic })
            captureRoboImage(filePath = "build/looks/${t.id}-further.png") { RedGrabTheme(t.id) { Further() } }
    }
}

private val skies = listOf(Color(0xFF9AD4EA) to Color(0xFF4F9E6A), Color(0xFF6A2B5C) to Color(0xFF3A1B4A), Color(0xFF3C3550) to Color(0xFF2B2B40),
    Color(0xFF7A5A48) to Color(0xFF2C4A3A), Color(0xFF16173A) to Color(0xFF101A30), Color(0xFF1F5F6C) to Color(0xFF0E3F4C))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sample(online: Boolean) {
    val l = app.redgrab.ui.look
    val m = gridMetrics(false, l)
    val bands = l.bands
    val actions: @Composable RowScope.() -> Unit = {
        IconButton({}) { Icon(Icons.Default.Visibility, null) }
        IconButton({}) { Icon(Icons.Default.MoreVert, null) }
    }
    val chips: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (online) listOf("For you", "Trending", "Niches · 12", "Tags · 4", "Browse niches").forEachIndexed { i, s -> FilterChip(i == 0, {}, { Text(s) }) }
            else {
                AssistChip({}, { Text("Last saved") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(18.dp)) }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
                AssistChip({}, { Text("Filters") }, leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(18.dp)) })
                FilterChip(true, {}, { Text("On phone") })
                FilterChip(false, {}, { Text("Removed · 2") })
            }
        }
    }
    val p = HeadParts(
        name = if (online) "RedGifs" else "All saved", subs = if (online) listOf("Online · Trending") else savedLines(1284, "12.40 GB", 40, 37, false), online = online,
        nameLeads = online, nameMenu = { _, _ -> },
        labels = if (online) listOf(HeadLabel("For you", on = true) {}, HeadLabel("Trending") {}, HeadLabel("Niches", 12, menu = true) {}, HeadLabel("Tags", 4, menu = true) {}, HeadLabel("Browse niches") {})
            else listOf(HeadLabel("All saved", 1284, on = true) {}, HeadLabel("Liked", 310, band = bands.lastOrNull()) {}, HeadLabel("Evening", 96, band = bands.getOrNull(0)) {},
                HeadLabel("Coast", 41, band = bands.getOrNull(1)) {}, HeadLabel("Hills", 18, band = bands.getOrNull(2)) {}, HeadLabel("Unsorted", 12) {}),
        actions = actions, query = "", onQuery = {}, hints = if (online) listOf("Search RedGifs (tags, words)…") else if (l.head == Head.Labels) savedLines(1284, "12.40 GB", 40, 37, false).map { "Search · $it" } else listOf("Search tags, performers, IDs…"),
        searchTools = if (online) ({ IconButton({}) { Icon(Icons.Default.History, null) }; IconButton({}) { Icon(Icons.Default.Category, null) } }) else null,
        chips = if (online && (l.head == Head.Labels || l.head == Head.Slim)) null else chips,
        states = if (online) null else ({ FilterChip(false, {}, { Text("Removed · 2") }) }),
        rowTools = if (online) null else ({ IconButton({}) { Icon(Icons.AutoMirrored.Filled.Sort, null) }; IconButton({}) { Icon(Icons.Default.Tune, null) } }),
    )
    val nav = listOf(NavItem(0, "Saved", Icons.Default.Smartphone), NavItem(1, "Browse", Icons.Default.Explore), NavItem(4, "Online", Icons.Default.Public),
        NavItem(3, "Settings", Icons.Default.Settings, badge = true))
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            ListHead(p, rememberTopAppBarState())
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f)) {
                val even = with(androidx.compose.ui.platform.LocalDensity.current) { evenTile(maxWidth.roundToPx(), 3, m.side.roundToPx(), m.gap.roundToPx()) }
                run {
                    LazyVerticalStaggeredGrid(StaggeredGridCells.Fixed(3), contentPadding = PaddingValues(start = m.side, end = m.side, top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(m.gap), verticalItemSpacing = m.gap) {
                        items(18) { i ->
                            val saved = !online || i % 4 == 0
                            TileFrame(Modifier.clip(RoundedCornerShape(m.corner)), 0.75f,
                                MarkState(saved, liked = i % 3 == 0, band = if (saved) bands.getOrNull(i % 5) else null, copies = if (i == 1) 2 else 0, number = i + 1,
                                    length = "0:%02d".format(20 + i * 3), silent = i % 4 == 1), strip = true, even = even) {
                                val (sky, hill) = skies[i % skies.size]
                                Canvas(Modifier.fillMaxSize()) {
                                    drawRect(Brush.verticalGradient(listOf(sky, hill)))
                                    drawCircle(Color(0xFFF6EBC0), size.width * 0.16f, Offset(size.width * (0.3f + 0.1f * (i % 4)), size.height * 0.25f))
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter)) {
            if (l.below) ListDock(p)
            CompactNavBar(nav, if (online) 4 else 0, 16.dp, {}, lead = if (l.search == SearchAt.Tabs) ({ TabsSearch(p) }) else null)
        }
    }
}

@Composable
private fun Further() {
    val l = app.redgrab.ui.look
    val c = MaterialTheme.colorScheme
    val bands = l.bands
    androidx.compose.material3.Surface(color = c.background) { Column(Modifier.fillMaxSize()) {
        // The clip view's panel: always on black.
        Column(Modifier.fillMaxWidth().background(Color(0xFF0B0B0E)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((i, name) in listOf("eveningwalker", "coastline_22", "hillside").withIndex()) {
                val m = MarkState(saved = i < 2, liked = i != 1, band = bands.getOrNull(i), copies = 0, number = 14 + i, length = "", silent = false)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        ClipBand(m)
                        Text(name, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                        if (l.mark == ClipMark.Dot) ClipSign(m) {}
                    }
                    if (l.mark != ClipMark.Dot) ClipSign(m) {}
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Evening", color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.clip(l.chip).background((bands.getOrNull(0) ?: c.primary).copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 4.dp))
                for (tag in listOf("sunset", "outdoors", "walk")) Text(tag, color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.clip(l.chip).background(Color.White.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Save", color = c.onPrimary, modifier = Modifier.clip(l.chip).background(c.primary).padding(horizontal = 11.dp, vertical = 6.dp))
                Row(Modifier.clip(l.chip).background(Color.White.copy(alpha = 0.15f))
                    .then(if (l.mark == ClipMark.Stub) Modifier.perforated(33.dp, Color.White.copy(alpha = 0.55f)) else Modifier).padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.History, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Text("WhatsApp", color = Color.White, modifier = Modifier.padding(start = if (l.mark == ClipMark.Stub) 13.dp else 5.dp))
                }
            }
        }
        // "Add to collection" and Browse: a collection with its sign.
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            for ((i, name) in listOf("Evening", "Coast", "Hills").withIndex()) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(i == 0, {}, Modifier.size(24.dp))
                Box(Modifier.size(12.dp))
                if (l.signsShelves) ShelfSign(name, bands.getOrNull(i), Modifier.padding(end = 10.dp))
                Text(if (l.mark == ClipMark.Band) l.text(name) else name, Modifier.weight(1f), style = if (l.mark == ClipMark.Band) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyLarge)
                Text("${96 - i * 30}", style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
            }
        }
        // Settings: a heading and its group.
        Column(Modifier.padding(horizontal = 16.dp)) {
            for (title in listOf("Player", "Downloads")) {
                GroupHead(title, Modifier.padding(start = 4.dp, bottom = 6.dp, top = 14.dp))
                app.redgrab.ui.GroupCard {
                    for (row in listOf("Start clips muted" to "Sound comes on with a tap.", "Fill the screen" to "Off: the whole clip is shown.")) androidx.compose.material3.ListItem(
                        colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = { Icon(Icons.Default.Tune, null) }, headlineContent = { Text(row.first) }, supportingContent = { Text(row.second) },
                        trailingContent = { Switch(row.first.startsWith("Start"), {}) })
                }
            }
        }
        // The editor's crop frame, over a picture.
        val lines = editorLines
        Canvas(Modifier.padding(16.dp).fillMaxWidth().weight(1f)) {
            drawRect(Brush.verticalGradient(listOf(skies[0].first, skies[0].second)))
            val le = size.width * 0.18f; val t = size.height * 0.12f; val r = size.width * 0.82f; val b = size.height * 0.88f
            drawRect(Color.Black.copy(alpha = 0.6f), Offset.Zero, androidx.compose.ui.geometry.Size(le, size.height))
            drawRect(Color.Black.copy(alpha = 0.6f), Offset(r, 0f), androidx.compose.ui.geometry.Size(size.width - r, size.height))
            drawRect(lines.frame, Offset(le, t), androidx.compose.ui.geometry.Size(r - le, b - t), style = androidx.compose.ui.graphics.drawscope.Stroke(lines.width.dp.toPx()))
            for (i in 1..2) {
                drawLine(lines.guide, Offset(le + (r - le) * i / 3f, t), Offset(le + (r - le) * i / 3f, b), lines.guideWidth.dp.toPx())
                drawLine(lines.guide, Offset(le, t + (b - t) * i / 3f), Offset(r, t + (b - t) * i / 3f), lines.guideWidth.dp.toPx())
            }
            val arm = 18.dp.toPx(); val thick = lines.cornerWidth.dp.toPx()
            val cap = if (lines.round) androidx.compose.ui.graphics.StrokeCap.Round else androidx.compose.ui.graphics.StrokeCap.Butt
            for ((cx, cy, sx, sy) in listOf(listOf(le, t, 1f, 1f), listOf(r, t, -1f, 1f), listOf(le, b, 1f, -1f), listOf(r, b, -1f, -1f))) {
                drawLine(lines.corner, Offset(cx, cy), Offset(cx + sx * arm, cy), thick, cap)
                drawLine(lines.corner, Offset(cx, cy), Offset(cx, cy + sy * arm), thick, cap)
            }
        }
    } }
}
