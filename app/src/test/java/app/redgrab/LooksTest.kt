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
import app.redgrab.ui.CompactNavBar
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
        Switch(online, {}, modifier = Modifier.scale(0.82f))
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
        name = if (online) "RedGifs" else "All saved", sub = if (online) "Online · Trending" else "1,284 on phone · 37 to save", online = online,
        nameLeads = online, nameMenu = { _, _ -> },
        labels = if (online) listOf(HeadLabel("For you", on = true) {}, HeadLabel("Trending") {}, HeadLabel("Niches", 12, menu = true) {}, HeadLabel("Tags", 4, menu = true) {}, HeadLabel("Browse niches") {})
            else listOf(HeadLabel("All saved", 1284, on = true) {}, HeadLabel("Liked", 310, band = bands.lastOrNull()) {}, HeadLabel("Evening", 96, band = bands.getOrNull(0)) {},
                HeadLabel("Coast", 41, band = bands.getOrNull(1)) {}, HeadLabel("Hills", 18, band = bands.getOrNull(2)) {}, HeadLabel("Unsorted", 12) {}),
        actions = actions, query = "", onQuery = {}, hint = if (online) "Search RedGifs (tags, words)…" else "Search tags, performers, IDs…",
        searchTools = if (online) ({ IconButton({}) { Icon(Icons.Default.History, null) }; IconButton({}) { Icon(Icons.Default.Category, null) } }) else null,
        chips = if (online && (l.head == Head.Labels || l.head == Head.Slim)) null else chips,
        states = if (online) null else ({ FilterChip(false, {}, { Text("Removed · 2") }) }),
        rowTools = if (online) null else ({ IconButton({}) { Icon(Icons.AutoMirrored.Filled.Sort, null) }; IconButton({}) { Icon(Icons.Default.Tune, null) } }),
    )
    val nav = listOf(NavItem(0, "Clips", Icons.Default.Smartphone), NavItem(1, "Browse", Icons.Default.Explore), NavItem(3, "Settings", Icons.Default.Settings, badge = true))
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
            CompactNavBar(nav, 0, 16.dp, {}, lead = if (l.search == SearchAt.Tabs) ({ TabsSearch(p) }) else null)
        }
    }
}
