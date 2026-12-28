package app.redgrab.ui

import app.redgrab.*
import app.redgrab.BatteryUse.time
import app.redgrab.BatteryUse.percent
import app.redgrab.BatteryUse.size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** The row in Settings: its title and line, with the last day the app was used on battery. Read again every few seconds while it is on screen. */
@Composable
internal fun batterySaid(): Pair<String, String> {
    val last by produceState<Pair<Long, BatteryTable>?>(null) { while (true) { value = withContext(Dispatchers.Default) { BatteryUse.book?.lastDay() }; delay(5000) } }
    return batterySaid(last, LocalDate.now())
}

/** "Battery used · 3.1%", and the day, how long the app was in front and what the whole phone took in an hour of it. */
internal fun batterySaid(last: Pair<Long, BatteryTable>?, today: LocalDate): Pair<String, String> {
    val (day, t) = last ?: return "Battery used" to "Nothing yet."
    val used = t.percent(t.front.phone)
    return "Battery used" + (if (used == null) "" else " · ${percent(used)}") to
        "${Stats.dayName(LocalDate.ofEpochDay(day), today)}: ${time(t.front.ms)} in front" + (t.hourly(t.front)?.let { ", ${percent(it)} an hour" } ?: "") + (if (used == null) "." else ", whole phone.")
}

/** What the app took of the battery, by activity (see [BatteryUse]). Opened from Settings. */
@Composable
internal fun BatteryScreen(vm: MainViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    var period by rememberSaveable { mutableIntStateOf(0) }
    var cleared by remember { mutableIntStateOf(0) }
    var copying by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val table by produceState<BatteryTable?>(null, period, cleared) {
        while (true) { value = withContext(Dispatchers.Default) { BatteryUse.book?.table(BatteryUse.PERIODS[period].first) }; delay(5000) }
    }
    LaunchedEffect(Unit) { BatteryUse.refresh(ctx) }
    BatteryView(period, table, copying, { period = it }, onCopy = {
        copying = true
        scope.launch { try { copyText(ctx, "RedGrab battery", withContext(Dispatchers.IO) { BatteryUse.report(ctx) }); vm.say("Copied") } finally { copying = false } }
    }, onClear = { confirm = true }, onBack)
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Clear the battery figures?") },
        confirmButton = { TextButton(onClick = { confirm = false; scope.launch { withContext(Dispatchers.Default) { BatteryUse.clear() }; cleared++ } }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}

/** The page itself: [table] over the chosen [period] (null = not read yet). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatteryView(period: Int, table: BatteryTable?, copying: Boolean, onPeriod: (Int) -> Unit, onCopy: () -> Unit, onClear: () -> Unit, onBack: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Scaffold(
        containerColor = c.background,
        topBar = {
            TopAppBar(title = { Text("Battery used") }, expandedHeight = TopBarHeight,
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Settings") } })
        },
        bottomBar = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCopy, enabled = !copying && table != null) { Text(if (copying) "Copying…" else "Copy") }
                OutlinedButton(onClick = onClear, enabled = table != null) { Text("Clear") }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                BatteryUse.PERIODS.forEachIndexed { i, (_, name) -> SegmentedButton(period == i, { onPeriod(i) }, SegmentedButtonDefaults.itemShape(i, BatteryUse.PERIODS.size)) { Text(name) } }
            }
            val t = table ?: return@Column
            val (screens, work) = t.lines.partition { it.kind.front && it.kind != BatteryUse.Kind.Away }
            // What you notice: the whole phone, while the app was in front and not charging.
            Text(t.hourly(t.front)?.let { "${percent(it)} an hour" } ?: "–", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 4.dp, top = 12.dp))
            Text("Whole phone with the app in front, screen included." + (if (t.front.ms > 0) "\n${percent(t.percent(t.front.phone))} in ${time(t.front.ms)}." else "\nNothing yet."),
                style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
            Lines("On screen", t, screens)
            Lines("Work", t, work)
            val notes = listOfNotNull(
                "Battery: the whole phone's.${if (screens.isEmpty()) "" else " Video: each playing clip counts."}".takeIf { t.lines.isNotEmpty() },
                "Work and screens overlap.".takeIf { screens.isNotEmpty() && work.isNotEmpty() },
                "≈ shared out, not measured.".takeIf { t.lines.any { it.about } },
                "Charging, not counted: ${time(t.charging)}.".takeIf { t.charging >= 1000 },
                t.android[Count.Cpu]?.let { cpu -> "Android counted: " + listOfNotNull("CPU ${time(cpu)}", t.android[Count.Video]?.let { "video ${time(it)}" }).joinToString(", ") + "." },
            )
            if (notes.isNotEmpty()) Text(notes.joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 16.dp))
        }
    }
}

/** A figure of an activity: what it is called, itself, and what it comes to per minute or hour. */
private class Figure(val name: String, val value: String, val rate: String? = null)
private val FIGURES = listOf("Time", "CPU", "Data", "Video", "Battery")

/** In the order of [FIGURES]. */
private fun figures(t: BatteryTable, l: BatteryLine) = listOf(
    Figure("Time", time(l.ms)),
    Figure("CPU", time(l.cpu, l.about), BatteryUse.aMinute(l)?.let { "%.1fs/min".format(it) }),
    Figure("Data", size(l.bytes)),
    Figure("Video", time(l.video)),
    Figure("Battery", percent(t.percent(l.phone)), t.hourly(l)?.let { "${percent(it)}/h" }),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Lines(title: String, t: BatteryTable, lines: List<BatteryLine>) {
    if (lines.isEmpty()) return
    val c = MaterialTheme.colorScheme
    val number = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
    val name = MaterialTheme.typography.labelMedium; val small = MaterialTheme.typography.labelSmall
    // Each column as wide as its widest figure in either table: the themes' letters differ, and a figure that is cut off is a wrong one.
    val measure = rememberTextMeasurer()
    val widths = remember(t, number, name, small, measure) {
        fun wide(s: String, style: TextStyle) = measure.measure(s, style, softWrap = false, maxLines = 1).size.width
        val all = t.lines.map { figures(t, it) }
        FIGURES.mapIndexed { i, n -> maxOf(wide(n, name), all.maxOf { maxOf(wide(it[i].value, number), it[i].rate?.let { r -> wide(r, small) } ?: 0) }) }
    }
    GroupHead(title, Modifier.padding(start = 4.dp, bottom = 6.dp, top = 20.dp))
    GroupCard {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
            // Five columns while they fit beside each other; with large letters or little room each figure carries its name instead.
            val spare = (constraints.maxWidth - widths.sum()) / widths.size
            val columns = with(LocalDensity.current) { spare >= 6.dp.roundToPx() }
            @Composable fun column(i: Int) = with(LocalDensity.current) { Modifier.width((widths[i] + spare).toDp()) }
            Column {
                if (columns) Row(Modifier.padding(top = 10.dp).clearAndSetSemantics { }) {
                    FIGURES.forEachIndexed { i, n -> Text(n, column(i), style = name, color = c.onSurfaceVariant, maxLines = 1, softWrap = false) }
                }
                lines.forEachIndexed { at, l ->
                    if (at > 0) HorizontalDivider(thickness = 0.5.dp, color = c.outlineVariant)
                    val all = figures(t, l)
                    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Text(l.kind.label + if (l.done > 0) " · %,d".format(l.done) else "", style = MaterialTheme.typography.bodyLarge)
                        val said = Modifier.clearAndSetSemantics { contentDescription = all.filter { it.value != "–" }.joinToString(", ") { "${it.name} ${it.value}${it.rate?.let { r -> " ($r)" }.orEmpty()}" } }
                        if (columns) Row(Modifier.padding(top = 2.dp).then(said)) {
                            all.forEachIndexed { i, f -> Column(column(i)) {
                                Text(f.value, style = number, maxLines = 1, softWrap = false)
                                if (f.rate != null) Text(f.rate, style = small, color = c.onSurfaceVariant, maxLines = 1, softWrap = false)
                            } }
                        } else FlowRow(Modifier.padding(top = 2.dp).then(said), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            for (f in all) if (f.value != "–") Row {
                                Text("${f.name} ", style = number, color = c.onSurfaceVariant)
                                Text(f.value + f.rate?.let { " ($it)" }.orEmpty(), style = number)
                            }
                        }
                    }
                }
            }
        }
    }
}
