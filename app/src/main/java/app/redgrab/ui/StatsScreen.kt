package app.redgrab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.Clip
import app.redgrab.EventRow
import app.redgrab.Format
import app.redgrab.MainViewModel
import app.redgrab.SeenLog
import app.redgrab.openPlayer
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/** The three views of [StatsScreen]: [MainViewModel.statsView]. */
object Stats {
    const val VIEWED = 0
    const val SHARED = 1
    const val HISTORY = 2
    val views = listOf("Viewed", "Shared", "History")
    /** The periods: days back, null = everything that is kept. */
    val periods = listOf<Pair<Int?, String>>(7 to "7 days", 30 to "30 days", null to "All")
    /** How many clips a ranking lists. */
    const val TOP = 100

    /** The heading over the day [day] in the history, seen on [today]. */
    fun dayName(day: LocalDate, today: LocalDate): String = when {
        day == today -> "Today"
        day == today.minusDays(1) -> "Yesterday"
        day.year == today.year -> day.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
        else -> day.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))
    }
}

/**
 * What you opened and shared most, and the history of it, among the clips of the Saved tab. Opened from that tab's menu.
 * [onSaved]: a tag, creator or collection was picked in the clip view; its list is in the Saved tab.
 */
@Composable
fun StatsScreen(vm: MainViewModel, onBack: () -> Unit, onSaved: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val byId = remember(s.clips) { s.clips.associateBy { it.id } }
    // Nothing of this in SFW mode.
    LaunchedEffect(vm.sfw) { if (vm.sfw) onBack() }
    // A step out of the clip view that didn't go online ended in the Saved tab, also when that tab's list didn't change.
    var mark by remember { mutableStateOf(vm.returnStack.size to vm.discoverRequests) }
    LaunchedEffect(vm.returnStack.size, vm.discoverRequests) {
        val (steps, asked) = mark
        mark = vm.returnStack.size to vm.discoverRequests
        if (vm.returnStack.size > steps && vm.discoverRequests == asked) onSaved()
    }

    val view = vm.statsView
    val days = vm.statsDays
    // Read again when the clip view closes: what was open in it counts.
    val closed = vm.player == null
    val ranked by produceState<List<Pair<Clip, Int>>?>(null, view, days, closed, byId) {
        if (view != Stats.HISTORY) value = withContext(Dispatchers.IO) {
            runCatching { vm.library.seen.most(if (view == Stats.SHARED) SeenLog.SHARED else SeenLog.OPENED, days) }.getOrDefault(emptyList())
        }.mapNotNull { t -> byId[t.id]?.let { it to t.n } }.take(Stats.TOP)
    }
    val history by produceState<List<EventRow>?>(null, view, closed, byId) {
        if (view == Stats.HISTORY) value = withContext(Dispatchers.IO) { runCatching { vm.library.seen.history() }.getOrDefault(emptyList()) }.filter { it.clip in byId }
    }

    val zone = remember { ZoneId.systemDefault() }
    val ctx = LocalContext.current
    val clock = remember { android.text.format.DateFormat.getTimeFormat(ctx) }
    val lines: List<StatLine>? = if (view != Stats.HISTORY) ranked?.mapIndexed { i, (clip, n) ->
        StatLine(clip.id, null, "${i + 1}", name(clip), thumbModel(s, vm.library, clip), about(clip), "$n×")
    } else history?.let { list ->
        val today = LocalDate.now(zone)
        val days = list.map { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
        list.mapIndexedNotNull { i, e ->
            val clip = byId[e.clip] ?: return@mapIndexedNotNull null
            val time = clock.format(Date(e.at))
            StatLine(e.n, if (i == 0 || days[i - 1] != days[i]) Stats.dayName(days[i], today) else null, null, name(clip), thumbModel(s, vm.library, clip),
                if (e.kind == SeenLog.SHARED) "Shared" else "Viewed", time)
        }
    }
    StatsView(view, days, lines, { vm.statsView = it }, { vm.statsDays = it }, onBack) { i ->
        // The clip view pages through what is listed, each clip once.
        if (view != Stats.HISTORY) ranked?.let { r -> vm.openPlayer(r.map { it.first }, i) }
        else history?.let { h -> val clips = h.map { it.clip }.distinct().mapNotNull(byId::get); vm.openPlayer(clips, clips.indexOfFirst { it.id == h.getOrNull(i)?.clip }) }
    }
}

/** One clip in a list of [StatsView]: under the heading [head] when it has one, its place ([lead], in a ranking), its picture, its [name] over [line], and [trail] at the end. */
class StatLine(val key: Any, val head: String?, val lead: String?, val name: String, val thumb: Any?, val line: String, val trail: String)

/** The screen itself: the [view] and period ([days]) that are chosen, and the [lines] to list (null = not read yet). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsView(view: Int, days: Int?, lines: List<StatLine>?, onView: (Int) -> Unit, onDays: (Int?) -> Unit, onBack: () -> Unit, onOpen: (Int) -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Statistics") },
                expandedHeight = TopBarHeight,
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Saved") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Stats.views.forEachIndexed { i, name ->
                    SegmentedButton(view == i, { onView(i) }, SegmentedButtonDefaults.itemShape(i, Stats.views.size)) { Text(name) }
                }
            }
            if (view != Stats.HISTORY) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stats.periods.forEach { (d, name) -> FilterChip(days == d, { onDays(d) }, { Text(name) }, shape = look.chip) }
            }
            val shape = RoundedCornerShape(look.corner ?: 8.dp)
            if (lines != null && lines.isEmpty()) Box(Modifier.fillMaxWidth().padding(24.dp)) { Text("Nothing yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            else if (lines != null) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                itemsIndexed(lines, key = { _, l -> l.key }) { i, l ->
                    if (l.head != null) GroupHead(l.head, Modifier.padding(start = 16.dp, end = 16.dp, top = if (i == 0) 8.dp else 20.dp, bottom = 6.dp))
                    StatRow(l, shape) { onOpen(i) }
                }
            }
        }
    }
}

private fun name(clip: Clip): String = clip.user.ifEmpty { clip.tags.firstOrNull() ?: "Clip" }

/** What a clip is, in a few words under its name. */
private fun about(clip: Clip): String =
    (if (clip.isCopy) "Edited · " else "") + if (clip.isImage) clip.fileExt.uppercase() else Format.duration(clip.duration)

@Composable
private fun StatRow(l: StatLine, shape: RoundedCornerShape, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (l.lead != null) Text(l.lead, Modifier.width(30.dp).padding(end = 10.dp), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = c.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1)
        AsyncImage(model = l.thumb, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(54.dp, 72.dp).clip(shape).background(c.surfaceContainerHigh))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(l.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(l.line, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1)
        }
        Text(l.trail, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"), color = if (l.lead != null) c.onSurface else c.onSurfaceVariant)
    }
}
