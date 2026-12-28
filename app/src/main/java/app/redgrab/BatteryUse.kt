package app.redgrab

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Bundle
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.health.HealthStats
import android.os.health.SystemHealthManager
import android.os.health.UidHealthStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext

/**
 * What the app takes of the battery, by activity: how long each went on, the processor time, the data, how long videos
 * played, and what the whole phone drew meanwhile. Kept for the last 14 days, on this phone only (it says nothing about
 * another one, so it isn't in a backup), shown in Settings beside [Traffic], and never sent: you copy it.
 *
 * Android tells an app nothing about its own share of the battery. So what is measured is measured, and what the phone
 * drew is said to be the whole phone's, screen included. The sums are in [BatteryBook].
 *
 * It has to cost next to nothing: no wake lock, no alarm. The clock and the processor time are read where something begins
 * or ends; the battery at most every ten seconds then, and once a minute while the app is in front or works. With the app
 * closed and nothing at work, nothing runs.
 */
object BatteryUse {
    /**
     * [front]: what is on screen, one at a time. The others are work, any number at a time, with the app on screen or closed.
     * [elsewhere]: most of its processor time is spent on threads the app doesn't have in hand (the video library's, a model's, a browser view's).
     * (Downloads, sync and backup have some too: the network library reads and decrypts on a thread of its own. Beside a screen that part stands with the screen; the copied text says so.)
     */
    enum class Kind(val label: String, val front: Boolean = false, val elsewhere: Boolean = false) {
        Moving("Lists, previews moving", front = true), Still("Lists, previews still", front = true), Clip("Watching clips", front = true),
        Editor("Editor", front = true), Screens("Other screens", front = true), Away("App closed", front = true),
        Start("App starts", elsewhere = true), Download("Downloads"), Sync("Sync"), Backup("Backup and cloud"), Previews("Making previews", elsewhere = true), Convert("Converting", elsewhere = true),
        PictureCheck("Picture check", elsewhere = true), Move("Moving files"), SignIn("Sign-in renewal", elsewhere = true),
    }

    /** Null until the app has started ([install]): what is told before, or in a test without it, goes nowhere. */
    @Volatile internal var book: BatteryBook? = null

    // ---- what the app tells ----

    /**
     * Runs [block] as work of this [kind]: its time, and the processor time of its own threads, whichever it moves to.
     * [clips]: how many it does, counted once it went well ([did] counts them one by one). [video]: with a video decoder at work all the while.
     */
    suspend fun <T> during(kind: Kind, clips: Int = 0, video: Boolean = false, block: suspend () -> T): T {
        val b = book ?: return block()
        b.begin(kind, video); wake()
        try { return withContext(Turns(b, kind)) { block() }.also { b.did(kind, clips) } } finally { b.end(kind, video); wake() }
    }

    /** What this thread does in [block] belongs to work of this [kind] that is under way elsewhere ([during]): its processor time and its data. */
    fun <T> here(kind: Kind, block: () -> T): T {
        val b = book ?: return block()
        val before = b.take(kind)
        try { return block() } finally { b.back(before) }
    }

    fun did(kind: Kind, n: Int = 1) { book?.did(kind, n) }
    /** For work that keeps its thread for long and neither moves data nor ends in between: what it computed is told so far. As often as you like; it looks at the clock first. */
    fun soFar() { book?.soFar() }
    /** Bytes that came (told by [Traffic]) or went, on the thread that moved them. */
    fun data(n: Long) { book?.data(n) }
    /** What the main screen shows. */
    fun screen(kind: Kind) { book?.screen(kind); wake() }
    /** Something starts or stops playing; [video]: with a decoder (a moving picture has none). Previews come and go with every scroll, so this alone reads no battery. */
    fun play(kind: Kind, on: Boolean, video: Boolean = true) { book?.play(kind, on, video) }

    /** Measures a coroutine on the thread it runs on, from where it is put on it to where it is taken off. */
    private class Turns(private val book: BatteryBook, private val kind: Kind) : ThreadContextElement<BatteryBook.Turn?> {
        companion object Key : CoroutineContext.Key<Turns>
        override val key get() = Key
        override fun updateThreadContext(context: CoroutineContext) = book.take(kind)
        override fun restoreThreadContext(context: CoroutineContext, oldState: BatteryBook.Turn?) = book.back(oldState)
    }

    // ---- looking at the phone ----

    private const val MINUTE = 60_000L
    /** Changes that follow each other faster than this are looked at together. */
    private const val SOON = 10_000L
    private const val SAVE_EVERY = 5 * MINUTE
    /** Android tells that the charger came or went first, and changes what it says of the battery after that. */
    private const val PLUGGED = 1_000L
    /** Android's own counts take it up to some seconds, so they are read rarely: as the app is left, and as the figures are opened. */
    private const val COUNT_EVERY = 60 * MINUTE
    private const val COUNT_ASKED = 10 * MINUTE

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1) + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> AppLog.e("Battery figures stopped", e) })
    private val told = Channel<Unit>(Channel.CONFLATED)
    /** The charger came or went: looked at without waiting. */
    @Volatile private var atOnce = false
    @Volatile private var file: File? = null
    private fun wake() { told.trySend(Unit) }

    fun install(app: Application) {
        if (book != null) return
        val meters = PhoneMeters(app)
        val b = BatteryBook(meters)
        b.starting()
        book = b
        file = File(app.filesDir, "battery.tsv")
        app.registerActivityLifecycleCallbacks(Shown)
        runCatching { app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { atOnce = true; wake() }
        }, IntentFilter().apply { addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED) }, Context.RECEIVER_NOT_EXPORTED) }
        scope.launch { delay(SOON); if (b.started()) wake() }
        scope.launch {
            file?.let { f -> runCatching { b.read(f.readText()) } }
            look(b, meters)
            var saved = SystemClock.elapsedRealtime()
            while (true) {
                // Nothing at work and the app closed: this waits, and no clock runs.
                val before = SystemClock.elapsedRealtime()
                if (b.busy) withTimeoutOrNull(MINUTE) { told.receive() } else told.receive()
                val left = SOON - (SystemClock.elapsedRealtime() - before)
                if (left > 0 && b.busy && !atOnce) withTimeoutOrNull(left) { while (b.busy && !atOnce) told.receive() }
                if (atOnce) { atOnce = false; delay(PLUGGED) }
                look(b, meters)
                val now = SystemClock.elapsedRealtime()
                if (!b.busy || now - saved >= SAVE_EVERY) { saved = now; save(b) }
                if (!b.busy) count(meters, COUNT_EVERY)
            }
        }
    }

    /** For the tests: what runs ends, so that the next app starts its own. */
    internal fun stop() { scope.coroutineContext[Job]?.cancelChildren(); book = null }

    private fun look(b: BatteryBook, m: PhoneMeters) {
        val t = Debug.threadCpuTimeNanos()
        val p = m.phone()
        b.look(p, Debug.threadCpuTimeNanos() - t)
    }

    private fun save(b: BatteryBook) {
        val f = file ?: return
        runCatching { val tmp = File(f.path + ".new"); tmp.writeText(b.write()); tmp.renameTo(f) }
    }

    /** Reads Android's own counts, unless that was tried less than [every] ago. It can take seconds: on a thread of its own. */
    private fun count(m: PhoneMeters, every: Long) {
        val b = book ?: return
        if (b.ask(System.currentTimeMillis(), every)) scope.launch(Dispatchers.IO) { m.counts()?.let { b.counted(it, System.currentTimeMillis()) } }
    }

    /** The figures are opened: Android's counts are brought up to date, if they are old. */
    internal fun refresh(ctx: Context) { count(PhoneMeters(ctx.applicationContext), COUNT_ASKED) }

    /** Everything is forgotten. */
    fun clear() { val b = book ?: return; b.clear(); atOnce = true; wake(); scope.launch { save(b) } }

    /** Which of the app's screens are on display: the sign-in pages are activities of their own. */
    private object Shown : Application.ActivityLifecycleCallbacks {
        private var shown = 0; private var mains = 0
        override fun onActivityStarted(a: Activity) { shown++; if (a is MainActivity) mains++; tell() }
        override fun onActivityStopped(a: Activity) {
            shown = (shown - 1).coerceAtLeast(0); if (a is MainActivity) mains = (mains - 1).coerceAtLeast(0)
            // Turning the phone rebuilds the screen; that isn't leaving.
            if (!a.isChangingConfigurations) tell()
        }
        private fun tell() { book?.front(shown > 0, mains > 0); wake() }
        override fun onActivityCreated(a: Activity, b: Bundle?) {}
        override fun onActivityResumed(a: Activity) {}
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
    }

    // ---- as text: kinds, counts and times only ----

    /** "1h 05m", with what is worked out marked as such. */
    internal fun time(ms: Long?, about: Boolean = false): String = if (ms == null) "–" else (if (about) "≈" else "") + if (ms < 1000) "<1s" else Format.eta(ms / 1000)
    internal fun percent(p: Double?): String = if (p == null) "–" else if (p < 0.05) "<0.1%" else "%.1f%%".format(p)
    internal fun size(b: Long?): String = if (b == null) "–" else Format.size(b)

    /** Seconds of the processor per minute. Starting the app is over in less than one: it is told by how often. */
    internal fun aMinute(l: BatteryLine): Double? = l.cpu?.takeIf { l.ms >= 1000 && l.kind != Kind.Start }?.let { it * 60.0 / l.ms }

    /** One activity in a line: what there is no figure for is left out. */
    private fun line(t: BatteryTable, l: BatteryLine): String = "${l.kind.label}: " + listOfNotNull(
        time(l.ms), l.cpu?.let { "CPU ${time(it, l.about)}" + (aMinute(l)?.let { s -> " (%.1f s a minute)".format(java.util.Locale.US, s) } ?: "") },
        l.bytes?.let { size(it) }, l.video?.let { "video ${time(it)}" }, t.percent(l.phone)?.let { "phone ${percent(it)}" }, t.hourly(l)?.let { "${percent(it)} an hour" },
        l.done.takeIf { it > 0 }?.let { "%,d done".format(it) }).joinToString(", ")

    private fun front(t: BatteryTable) = "in front ${time(t.front.ms)}" + (t.percent(t.front.phone)?.let { ", phone ${percent(it)}" } ?: "") + (t.hourly(t.front)?.let { ", ${percent(it)} an hour" } ?: "")

    private fun lines(t: BatteryTable): List<String> = t.lines.map { line(t, it) } + listOfNotNull(
        if (t.charging >= 1000) "On the charger, not counted: ${time(t.charging)}" else null,
        t.android.takeIf { it.isNotEmpty() }?.let { "Android counted: " + it.entries.joinToString(", ") { (c, v) -> "${c.label} ${if (c == Count.Wifi || c == Count.Mobile) size(v) else time(v)}" } })

    /** For the problem report: the last 7 days, a line for each activity. */
    fun brief(): String {
        val t = (book ?: return "none").table(7)
        return if (t.lines.isEmpty()) "nothing yet" else (listOf("7 days, on battery: ${front(t)} (whole phone)") + lines(t)).joinToString("\n  ")
    }

    /** All of it, to paste: the three tables, then the rows as they are kept. */
    internal fun report(ctx: Context): String {
        val b = book ?: return ""
        return buildString {
            append("RedGrab ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}\n")
            append("Battery used, on battery. \"Phone\" is the whole phone, screen included. ≈: shared out, not measured. Work and screens overlap.\n")
            // What a figure leaves out: whoever changes the app by them has to know.
            append("The charge falls in steps, up to half a minute late: short visits blur into what was around them.\n")
            append("CPU is the app's own process, without Android's decoders, drawing and browser views. Beside a screen, work has its own threads only: the network library's are with the screen.\n")
            append("Android's CPU has the browser views and, with the screen dark, a share of other apps' too. Wake locks overlap, and count with the screen lit.\n")
            for ((n, name) in PERIODS) { val t = b.table(n); append("\n$name: ").append(if (t.lines.isEmpty()) "nothing yet" else front(t)).append('\n'); lines(t).forEach { append(it).append('\n') } }
            append('\n').append(b.raw())
            append(PhoneMeters(ctx.applicationContext).more())
        }
    }

    internal val PERIODS = listOf(1 to "Today", 7 to "7 days", BatteryBook.DAYS to "14 days")
}

/** The phone's own figures. What it doesn't say (0, or nothing) is null; nothing here may throw. */
internal class PhoneMeters(private val app: Context) : Meters {
    override fun awake() = SystemClock.uptimeMillis()
    override fun elapsed() = SystemClock.elapsedRealtime()
    override fun cpu() = Process.getElapsedCpuTime()
    override fun threadCpu() = Debug.threadCpuTimeNanos()
    override fun today() = LocalDate.now().toEpochDay()

    /** A few calls to the system, a millisecond or so: never on the main thread. */
    fun phone(): PhoneState {
        val i = runCatching { app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val bm = app.getSystemService(BatteryManager::class.java)
        fun prop(id: Int) = runCatching { bm?.getIntProperty(id) }.getOrNull()?.takeIf { it != Int.MIN_VALUE && it != 0 }?.toLong()
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1; val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val net = runCatching {
            val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = cm.activeNetwork?.let(cm::getNetworkCapabilities)
            if (caps == null) 'n' else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) 'm' else 'w'
        }.getOrDefault('?')
        return PhoneState(i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)?.takeIf { it >= 0 }?.let { it != 0 }, if (level >= 0 && scale > 0) level * 100 / scale else null,
            prop(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 },
            prop(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE) ?: prop(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW), net,
            runCatching { app.getSystemService(PowerManager::class.java)?.isInteractive }.getOrNull())
    }

    private fun snapshot(): HealthStats? = runCatching { app.getSystemService(SystemHealthManager::class.java)?.takeMyUidSnapshot() }
        .onFailure { AppLog.w("Android's battery counts couldn't be read: ${it.message}") }.getOrNull()

    /** Android's own counts for the app, its browser views and helpers included. It waits for the answer, up to 10 seconds. Null: no answer; empty: nothing counted yet. */
    fun counts(): Map<Count, Long>? = snapshot()?.let { s -> runCatching { read(s) }.getOrNull() }

    private fun read(s: HealthStats): Map<Count, Long> {
        fun n(vararg keys: Int): Long? = keys.filter(s::hasMeasurement).takeIf { it.isNotEmpty() }?.sumOf(s::getMeasurement)
        fun t(key: Int): Long? = if (s.hasTimer(key)) s.getTimerTime(key) else null
        fun all(key: Int): Long? = if (s.hasTimers(key)) s.getTimers(key).values.sumOf { it.time } else null
        return buildMap {
            fun set(c: Count, v: Long?) { if (v != null && v > 0) put(c, v) }
            set(Count.Clock, n(UidHealthStats.MEASUREMENT_REALTIME_BATTERY_MS))
            set(Count.Cpu, n(UidHealthStats.MEASUREMENT_USER_CPU_TIME_MS, UidHealthStats.MEASUREMENT_SYSTEM_CPU_TIME_MS))
            set(Count.Video, t(UidHealthStats.TIMER_VIDEO))
            set(Count.Held, all(UidHealthStats.TIMERS_WAKELOCKS_PARTIAL))
            set(Count.Jobs, all(UidHealthStats.TIMERS_JOBS))
            set(Count.Front, t(UidHealthStats.TIMER_PROCESS_STATE_TOP_MS))
            set(Count.Service, t(UidHealthStats.TIMER_PROCESS_STATE_FOREGROUND_SERVICE_MS))
            set(Count.Wifi, n(UidHealthStats.MEASUREMENT_WIFI_RX_BYTES, UidHealthStats.MEASUREMENT_WIFI_TX_BYTES))
            set(Count.Mobile, n(UidHealthStats.MEASUREMENT_MOBILE_RX_BYTES, UidHealthStats.MEASUREMENT_MOBILE_TX_BYTES))
        }
    }

    /** For the copied text only: what kept the phone awake longest, how Android ranks the app, how often it ended it for using too much, and the busiest threads of this run. */
    fun more(): String = buildString {
        runCatching { snapshot()?.takeIf { it.hasTimers(UidHealthStats.TIMERS_WAKELOCKS_PARTIAL) }?.getTimers(UidHealthStats.TIMERS_WAKELOCKS_PARTIAL) }.getOrNull()
            ?.entries?.filter { it.value.time > 0 }?.groupBy { plain(it.key) }?.map { (n, l) -> Triple(n, l.sumOf { it.value.time }, l.sumOf { it.value.count }) }?.sortedByDescending { it.second }?.take(6)
            ?.let { l -> if (l.isNotEmpty()) append("Kept awake by, since unplugged (ms, times): ").append(l.joinToString("; ") { (n, ms, times) -> "$n $ms, $times" }).append('\n') }
        runCatching { app.getSystemService(android.app.usage.UsageStatsManager::class.java)?.appStandbyBucket }.getOrNull()?.let { append("Standby bucket: $it\n") }
        runCatching { app.getSystemService(android.app.ActivityManager::class.java)?.getHistoricalProcessExitReasons(null, 0, 0)
            ?.count { it.reason == android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE } }.getOrNull()?.let { append("Ended for using too much: $it\n") }
        val threads = threads()
        if (threads.isNotEmpty()) append("Threads of this run (CPU s): ").append(threads.joinToString("; ") { (n, s) -> "$n %.1f".format(java.util.Locale.US, s) }).append('\n')
    }

    /** The processor time of the threads that run now, by name, the busiest first. A name can hold a site's address (OkHttp's do): only what stands before it is kept. */
    private fun threads(): List<Pair<String, Double>> = runCatching {
        val tick = android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK).takeIf { it > 0 } ?: 100L
        File("/proc/self/task").listFiles().orEmpty().mapNotNull { f -> runCatching { threadLine(f.resolve("stat").readText(), tick) }.getOrNull() }
            .groupBy({ it.first }, { it.second }).map { (n, s) -> n to s.sum() }.filter { it.second > 0 }.sortedByDescending { it.second }.take(12)
    }.getOrDefault(emptyList())

    companion object {
        /** What a wake lock is called, without what tells one piece of work from another (WorkManager puts the work's ID in it). */
        fun plain(lock: String) = lock.replace(Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"), "#").replace(Regex("\\d+"), "#").take(60)

        /** A line of /proc/…/stat: the thread's name without numbers and addresses, and its seconds of processor time. */
        fun threadLine(stat: String, tick: Long): Pair<String, Double> {
            val name = stat.substringAfter('(').substringBeforeLast(')')
            val rest = stat.substringAfterLast(") ").split(' ')
            val plain = if (name.startsWith("OkHttp")) "OkHttp" else name.takeWhile { it != '.' && it != '/' }.replace(Regex("\\d+"), "#")
            return plain to (rest[11].toLong() + rest[12].toLong()).toDouble() / tick
        }
    }
}
