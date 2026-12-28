package app.redgrab

import app.redgrab.BatteryUse.Kind
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicLongArray

// The figures behind BatteryUse: what is added up, how it is shared out and how it is kept. Nothing of Android in here.

/** Where the figures come from: the phone ([PhoneMeters]), or made up in the tests. */
internal interface Meters {
    /** Milliseconds since the phone was started, without its sleep and with it. Neither follows the clock you can set. */
    fun awake(): Long
    fun elapsed(): Long
    /** Processor time of the app's process since it began (ms), and of the thread this is asked on (ns). */
    fun cpu(): Long
    fun threadCpu(): Long
    /** The day it is, as a number. */
    fun today(): Long
}

/** One look at the phone; null where it doesn't say. [charge]: left in the battery, µAh. [current]: as the phone gives it, below zero while it drains. [net]: w, m or n (Wi-Fi, mobile, none). */
internal data class PhoneState(val plugged: Boolean?, val level: Int? = null, val charge: Long? = null, val current: Long? = null, val net: Char = '?', val lit: Boolean? = null)

/** What Android itself counted for the app since the phone was last unplugged from a charge, on battery only: times in ms, data in bytes. [Held]: two locks at once count twice (a job has Android's and its own), with the screen lit too, so it isn't how long the phone was kept awake. */
internal enum class Count(val label: String) {
    Clock("On battery"), Cpu("CPU"), Video("Video"), Held("Wake locks (added up)"), Jobs("Jobs (added up)"), Front("In front"), Service("Background service"), Wifi("Wi-Fi"), Mobile("Mobile data")
}

/** What went on together: what was in [front], the [jobs] beside it (a bit each), on the charger or not, over which network, and with the app closed whether the screen was lit. */
internal data class BatteryKey(val front: Kind, val jobs: Int, val power: Char = '?', val net: Char = '?', val lit: Char = '-') {
    fun has(k: Kind) = jobs and (1 shl k.ordinal) != 0
    val work: List<Kind> get() = Kind.entries.filter(::has)
    override fun toString() = (listOf(front) + work).joinToString("+") { it.name } + "/$power$net$lit"

    companion object {
        fun of(s: String): BatteryKey? {
            val kinds = s.substringBeforeLast('/').split('+').map { k -> Kind.entries.firstOrNull { it.name == k } ?: return null }
            val how = s.substringAfterLast('/').takeIf { it.length == 3 } ?: return null
            if (!kinds[0].front || kinds.drop(1).any { it.front }) return null
            return BatteryKey(kinds[0], kinds.drop(1).fold(0) { a, k -> a or (1 shl k.ordinal) }, how[0], how[1], how[2])
        }
    }
}

/** What belongs to one activity and to no other: what its own threads computed (ns), its data, the playing time of its videos (ms), how many it did. */
internal class BatteryPart(var own: Long = 0, var bytes: Long = 0, var video: Long = 0, var done: Long = 0)

/** What a [BatteryKey] added up to: time and processor time (ms); what the whole phone drew meanwhile (µAh, by the charge left and by the current), each with the time that was measured. */
internal class BatteryRow {
    var ms = 0L; var cpu = 0L
    var phoneMs = 0L; var phone = 0L
    var currentMs = 0L; var current = 0L
    val parts = java.util.EnumMap<Kind, BatteryPart>(Kind::class.java)
    fun part(k: Kind) = parts.getOrPut(k) { BatteryPart() }

    fun add(o: BatteryRow) {
        ms += o.ms; cpu += o.cpu; phoneMs += o.phoneMs; phone += o.phone; currentMs += o.currentMs; current += o.current
        for ((k, p) in o.parts) part(k).let { it.own += p.own; it.bytes += p.bytes; it.video += p.video; it.done += p.done }
    }
}

/** One day. [full]: a full battery in µAh, as read at the highest [level] of the day. [looks] at the phone and what they cost this app ([cost], ns). */
internal class BatteryDay {
    val rows = LinkedHashMap<BatteryKey, BatteryRow>()
    var full = 0L; var level = 0
    var looks = 0L; var cost = 0L
    val android = java.util.EnumMap<Count, Long>(Count::class.java)
}

/** One activity over some days. A null is a figure there is none for. [cpu] in ms, [about]: part of it is worked out, not measured. [phone]: the whole phone in µAh, over [phoneMs]. */
internal class BatteryLine(val kind: Kind, val ms: Long, val cpu: Long?, val about: Boolean, val bytes: Long?, val video: Long?, val phone: Long?, val phoneMs: Long, val done: Long)

/** What is shown of some days: work on battery. [front]: the whole phone while the app was in front. [charging]: how long the app was in front or worked on the charger. */
internal class BatteryTable(val lines: List<BatteryLine>, val front: BatteryLine, val charging: Long, val full: Long?, val android: Map<Count, Long>) {
    fun percent(uah: Long?): Double? = if (uah == null || full == null) null else uah * 100.0 / full
    /** Percent of a full battery in an hour; null until there are a few minutes of it. */
    fun hourly(l: BatteryLine): Double? = if (l.phoneMs < BatteryBook.RATE_MS) null else percent(l.phone)?.let { it * 3_600_000 / l.phoneMs }
}

/**
 * Keeps the figures. Time is cut where something begins or ends, and each piece is added to the row of what went on
 * together, so nothing is split when it is stored; how the rows are shared out is decided when they are shown ([table]).
 * Only differences within one run of the app are ever added: a restart of the phone or the app, an update or a clock that is
 * set can't make a figure negative or count it twice.
 */
internal class BatteryBook(private val m: Meters) {
    companion object {
        const val DAYS = 14
        /** Two looks further apart than this don't say what the battery did in between. */
        const val MAX_GAP = 3 * 60_000L
        /** No rate per hour from less than this; for work with the app closed from less than [WORK_MS] (the charge is counted in steps of 5 mAh). */
        const val RATE_MS = 5 * 60_000L
        const val WORK_MS = 10 * 60_000L
        /** What a screen takes by itself is known once it was alone for this long. */
        const val ALONE_MS = 60_000L
        /** More than any phone draws (6 A, and two of the steps): a gauge that was corrected, not use. */
        fun tooMuch(uah: Long, ms: Long) = uah > 6_000_000.0 * ms / 3_600_000 + 10_000
        /** The current in µA. Samsung's phones give mA where µA is meant; with the screen lit no phone draws so little. */
        fun microamps(raw: Long): Long? = (if (raw in -20_000L..20_000L) raw * 1000 else raw).takeIf { it < 0 && it >= -10_000_000 }
    }

    private val size = Kind.entries.size
    // Counted as it happens, on any thread, and taken over at the next cut. Own threads in ns, data in bytes, things done.
    private val own = AtomicLongArray(size); private val bytes = AtomicLongArray(size); private val done = AtomicLongArray(size)
    private val running = IntArray(size); private val playing = IntArray(size); private val decoding = IntArray(size)
    private val days = TreeMap<Long, BatteryDay>()
    /** Before the first look nothing is known of the charger: kept apart until then. */
    private var early: LinkedHashMap<BatteryKey, BatteryRow>? = LinkedHashMap()
    private var inFront = false; private var main = false; private var screen = Kind.Screens
    private var power = '?'; private var net = '?'; private var lit: Boolean? = null
    private var at = m.awake()
    /** From the process's beginning on: what starting the app took is in the first piece. */
    private var cpuAt = 0L
    /** The last look, when it was, and which rows time went to since. */
    private var last: PhoneState? = null; private var lastAwake = 0L; private var lastElapsed = 0L
    private class Went(val key: BatteryKey, var ms: Long = 0)
    private val since = LinkedHashMap<BatteryRow, Went>()
    /** Android's counts as last read, and when (by the clock you can set); and when they were last asked for, answered or not. */
    private var counted: Map<Count, Long>? = null
    private var asked = 0L
    @Volatile var countedAt = 0L; private set
    /** The last looks, for the copied text: they show what this phone's figures look like. */
    private val latest = ArrayDeque<Pair<Long, PhoneState>>()

    @Volatile private var front = Kind.Away
    @Volatile private var jobs = 0
    /** Whether there is anything to measure: the app is in front, or something works. */
    val busy get() = front != Kind.Away || jobs != 0

    // ---- what goes on ----

    /** Whether one of the app's screens is on display, and whether it is the main one. */
    @Synchronized fun front(on: Boolean, main: Boolean) = change { inFront = on; this.main = main }
    /** What the main screen shows. */
    @Synchronized fun screen(k: Kind) = change { screen = k; begun() }
    @Synchronized fun begin(k: Kind, video: Boolean = false) = change { running[k.ordinal]++; if (video) decoding[k.ordinal]++; if (k != Kind.Start) begun() }
    @Synchronized fun end(k: Kind, video: Boolean = false) = change { less(running, k); if (video) less(decoding, k) }
    /** One more or one less that plays; [video]: with a decoder at work. */
    @Synchronized fun play(k: Kind, on: Boolean, video: Boolean = true) = change {
        if (on) { playing[k.ordinal]++; if (video) decoding[k.ordinal]++ } else { less(playing, k); if (video) less(decoding, k) }
    }
    /** The app's process has just begun. What that takes (a second or so of the processor) is an activity of its own until a screen is there or work begins: it is no doing of the closed app. */
    @Synchronized fun starting() { running[Kind.Start.ordinal] = 1; now(); did(Kind.Start) } // Nothing is cut here: what it took up to now is part of it.
    /** Started, and nothing came of it (a notice from Android): over all the same. Answers whether it still was starting. */
    @Synchronized fun started(): Boolean = (running[Kind.Start.ordinal] > 0).also { if (it) change { begun() } }
    private fun begun() { running[Kind.Start.ordinal] = 0 }
    private fun less(a: IntArray, k: Kind) { a[k.ordinal] = (a[k.ordinal] - 1).coerceAtLeast(0) }

    private inline fun change(what: () -> Unit) {
        cut(); what(); now()
    }
    private fun now() {
        front = when { !inFront -> Kind.Away; !main -> Kind.Screens; screen == Kind.Still && playing[Kind.Moving.ordinal] > 0 -> Kind.Moving; else -> screen }
        jobs = Kind.entries.fold(0) { a, k -> if (running[k.ordinal] > 0) a or (1 shl k.ordinal) else a }
    }

    fun did(k: Kind, n: Int = 1) { if (n > 0) done.addAndGet(k.ordinal, n.toLong()); soFar() }
    /** Data that came or went: the work's whose thread this is, else what is in front. */
    fun data(n: Long) { if (n > 0) bytes.addAndGet((onThread.get()?.kind ?: front).ordinal, n); soFar() }

    // ---- what a piece of work computes itself ----

    /** [began]: the thread's processor time then, [at]: when that was. */
    internal class Turn(val kind: Kind, val began: Long, val at: Long)
    private val onThread = ThreadLocal<Turn?>()
    /** This thread works for [k] from here on; answers what it did before, for [back]. Work within work: each has its own part, none is counted twice. */
    internal fun take(k: Kind): Turn? { val before = onThread.get(); val now = settle(before); onThread.set(Turn(k, now, m.awake())); return before }
    internal fun back(before: Turn?) { val now = settle(onThread.get()); onThread.set(before?.let { Turn(it.kind, now, m.awake()) }) }
    /**
     * What this thread computed up to here is told now, at most every second. A run of downloads or a backup keeps its thread for hours: told only at its end,
     * all of it would stand with the screen that was in front until then, and be lost with a process that is ended.
     */
    fun soFar() { val t = onThread.get() ?: return; val now = m.awake(); if (now - t.at >= 1000) onThread.set(Turn(t.kind, settle(t), now)) }
    private fun settle(t: Turn?): Long { val now = m.threadCpu(); if (t != null && now > t.began) own.addAndGet(t.kind.ordinal, now - t.began); return now }

    // ---- adding up ----

    private fun day(): BatteryDay = days.getOrPut(m.today()) { BatteryDay() }

    /** Ends the piece of time that runs and adds it to its row. */
    private fun cut() {
        // What this thread computed up to here belongs to the piece that ends.
        val now = m.awake()
        onThread.get()?.let { onThread.set(Turn(it.kind, settle(it), now)) }
        val cpu = m.cpu()
        val ms = (now - at).coerceAtLeast(0); val used = (cpu - cpuAt).coerceAtLeast(0)
        at = now; cpuAt = cpu
        val key = BatteryKey(front, jobs, power, net, if (front != Kind.Away) '-' else when (lit) { true -> 'l'; false -> 'd'; null -> '?' })
        var row: BatteryRow? = null
        fun row() = row ?: (early ?: day().rows).getOrPut(key) { BatteryRow() }.also { row = it }
        if (ms > 0 || used > 0) row().let { it.ms += ms; it.cpu += used }
        for (k in Kind.entries) {
            val i = k.ordinal
            own.getAndSet(i, 0).let { if (it > 0) row().part(k).own += it }
            bytes.getAndSet(i, 0).let { if (it > 0) row().part(k).bytes += it }
            done.getAndSet(i, 0).let { if (it > 0) row().part(k).done += it }
            if (decoding[i] > 0 && ms > 0) row().part(k).video += decoding[i] * ms
        }
        if (ms > 0) since.getOrPut(row()) { Went(key) }.ms += ms
    }

    /**
     * A look at the phone: what its battery lost since the last one goes to what went on meanwhile, by time. Only where both
     * looks were on battery, near each other, and the phone didn't sleep in between; a charge that went up or fell further than a phone can draw says nothing.
     * Whether the screen is lit is only known at a look: where the first was dark and the second isn't, the lit part would be laid to work in the dark, so that gets nothing.
     */
    @Synchronized fun look(p: PhoneState, cost: Long = 0) {
        cut()
        val awake = m.awake(); val elapsed = m.elapsed()
        power = when (p.plugged) { true -> 'c'; false -> 'b'; null -> '?' }; net = p.net; lit = p.lit
        val d = day()
        early?.let { e -> early = null; for ((k, r) in e) d.rows.getOrPut(k.copy(power = power, net = net, lit = if (k.front != Kind.Away) '-' else when (lit) { true -> 'l'; false -> 'd'; null -> '?' })) { BatteryRow() }.add(r) }
        d.looks++; d.cost += cost.coerceAtLeast(0)
        if (p.charge != null && p.level != null && p.level in 5..100 && p.level > d.level) { d.level = p.level; d.full = p.charge * 100 / p.level }
        val q = last
        val ms = awake - lastAwake
        if (q != null && q.plugged == false && p.plugged == false && ms in 1..MAX_GAP && elapsed - lastElapsed - ms < 1000) {
            if (q.charge != null && p.charge != null) (q.charge - p.charge).let { if (it >= 0 && !tooMuch(it, ms)) spread(it) { r, key, part, of -> if (key.lit != 'd' || p.lit == false) { r.phone += part; r.phoneMs += of } } }
            // The unit is only sure with the screen lit.
            if (q.lit == true && p.lit == true && q.current != null && p.current != null) {
                val a = microamps(q.current); val b = microamps(p.current)
                if (a != null && b != null) spread(-(a + b) / 2 * ms / 3_600_000) { r, _, part, of -> r.current += part; r.currentMs += of }
            }
        }
        last = p; lastAwake = awake; lastElapsed = elapsed; since.clear()
        latest.addLast(elapsed to p); while (latest.size > 10) latest.removeFirst()
    }

    private fun spread(uah: Long, add: (BatteryRow, BatteryKey, Long, Long) -> Unit) {
        val all = since.values.sumOf { it.ms }; if (all <= 0) return
        var time = 0L; var given = 0L
        for ((row, went) in since) { time += went.ms; val to = uah * time / all; add(row, went.key, to - given, went.ms); given = to }
    }

    /**
     * Android's own counts. The first ever only says where to count from. They start again at nothing when the phone is
     * unplugged from a charge: then the clock or the processor time is lower than it was, and what is there now is all new.
     */
    @Synchronized fun counted(now: Map<Count, Long>, at: Long) {
        val was = counted
        if (was != null) {
            val afresh = listOf(Count.Clock, Count.Cpu).any { (now[it] ?: 0) < (was[it] ?: 0) }
            val d = day()
            for ((c, v) in now) (v - if (afresh) 0 else was[c] ?: 0).let { if (it > 0) d.android.merge(c, it, Long::plus) }
        }
        counted = now.filterValues { it >= 0 }; countedAt = at
    }

    /**
     * Whether to ask Android for its counts now: not within [every] of the last time, also when that failed (it may have taken ten seconds of waiting) or hasn't
     * been answered yet: two answers in the wrong order would count everything twice. A clock that was set back doesn't stop it.
     */
    @Synchronized fun ask(now: Long, every: Long): Boolean = listOf(asked, countedAt).none { now - it in 0 until every }.also { if (it) asked = now }

    /** Everything so far is forgotten; what runs is counted from now on. */
    @Synchronized fun clear() {
        cut(); days.clear(); early?.clear(); since.clear(); last = null; counted = null; countedAt = 0; asked = 0
    }

    // ---- sharing out ----

    /** What each screen's processor time is per ms while nothing works beside it. */
    private fun alone(): Map<Kind, Double> {
        val ms = HashMap<Kind, Long>(); val cpu = HashMap<Kind, Long>()
        for (d in days.values) for ((k, r) in d.rows) if (k.jobs == 0) { ms.merge(k.front, r.ms, Long::plus); cpu.merge(k.front, r.cpu, Long::plus) }
        return ms.filterValues { it >= ALONE_MS }.mapValues { (k, t) -> cpu.getValue(k).toDouble() / t }
    }

    /**
     * Whose the processor time of [rows] is, in ms, and how much of it is worked out instead of measured. All of it adds up to the rows' own total.
     *  - Work gets what its own threads were measured at. (What a calculation took is only known once it says so or ends, maybe in another row: it is then taken from the rows it ran in.)
     *  - The rest is what is in front, or with the app closed the work itself.
     *  - Where the work is done on threads the app doesn't have in hand ([Kind.elsewhere]: the video library, a model), what is in front
     *    keeps what it takes when it is alone, and the work gets what is over; with nothing to go by yet, equal parts.
     */
    private fun shares(rows: List<Pair<BatteryKey, BatteryRow>>, alone: Map<Kind, Double>): Pair<Map<Kind, Double>, Map<Kind, Double>> {
        val got = HashMap<Kind, Double>(); val about = HashMap<Kind, Double>(); val owed = HashMap<Kind, Double>()
        val rest = DoubleArray(rows.size)
        fun give(k: Kind, x: Double, sure: Boolean = true) { got.merge(k, x, Double::plus); if (!sure) about.merge(k, x, Double::plus) }
        rows.forEachIndexed { i, (_, r) ->
            val all = r.parts.values.sumOf { it.own } / 1e6; val fits = if (all > r.cpu) r.cpu / all else 1.0
            for ((k, p) in r.parts) if (p.own > 0) { val want = p.own / 1e6; give(k, want * fits); if (fits < 1) owed.merge(k, want * (1 - fits), Double::plus) }
            rest[i] = (r.cpu - all).coerceAtLeast(0.0)
        }
        for ((k, all) in owed) { var o = all; rows.forEachIndexed { i, (key, _) -> if (o > 0 && key.has(k)) { val x = minOf(o, rest[i]); give(k, x); rest[i] -= x; o -= x } } }
        rows.forEachIndexed { i, (key, r) ->
            val left = rest[i]; if (left <= 0) return@forEachIndexed
            val work = key.work; val far = work.filter { it.elsewhere }
            when {
                key.front == Kind.Away && work.isNotEmpty() -> (far.ifEmpty { work }).let { to ->
                    val mine = to.map { r.parts[it]?.own ?: 0 }; val all = mine.sum()
                    to.forEachIndexed { j, k -> give(k, if (all > 0) left * mine[j] / all else left / to.size, sure = to.size == 1) }
                }
                far.isEmpty() -> give(key.front, left)
                else -> {
                    val keeps = alone[key.front]?.let { minOf(left, it * r.ms) } ?: (left / (far.size + 1))
                    give(key.front, keeps, sure = false)
                    for (k in far) give(k, (left - keeps) / far.size, sure = false)
                }
            }
        }
        return got to about
    }

    /** What the last [n] days were, today included. */
    @Synchronized fun table(n: Int): BatteryTable { cut(); return tableOf(days.subMap(m.today() - n + 1, m.today() + 1).values.toList()) }
    /** The days the figures are for. (More can be kept: from before a pause, or from a clock that was set ahead.) */
    private fun recent() = days.subMap(m.today() - DAYS + 1, m.today() + 1)
    /** The last day the app was in front on battery, and what it was. */
    @Synchronized fun lastDay(): Pair<Long, BatteryTable>? {
        cut()
        return days.headMap(m.today() + 1).entries.lastOrNull { (_, d) -> d.rows.any { (k, r) -> k.front != Kind.Away && k.power != 'c' && r.ms > 0 } }?.let { it.key to tableOf(listOf(it.value)) }
    }

    private fun tableOf(of: List<BatteryDay>): BatteryTable {
        val cpu = HashMap<Kind, Double>(); val about = HashMap<Kind, Double>(); val lone = alone()
        val android = java.util.EnumMap<Count, Long>(Count::class.java)
        val rows = ArrayList<Pair<BatteryKey, BatteryRow>>(); var charging = 0L
        for (d in of) {
            val (on, off) = d.rows.entries.map { it.key to it.value }.partition { it.first.power == 'c' }
            charging += on.sumOf { (k, r) -> if (k.front != Kind.Away || k.jobs != 0) r.ms else 0 }
            shares(off, lone).let { (got, worked) -> got.forEach { (k, x) -> cpu.merge(k, x, Double::plus) }; worked.forEach { (k, x) -> about.merge(k, x, Double::plus) } }
            rows += off
            for ((c, v) in d.android) android.merge(c, v, Long::plus)
        }
        // One phone, one battery: read where its level was highest, whatever day that was. (The level is cut to whole percents: at 6 that is up to a sixth of it.)
        val full = days.values.filter { it.full > 0 }.maxByOrNull { it.level }?.full
        fun line(k: Kind): BatteryLine? {
            val mine = rows.filter { (key, _) -> if (k.front) key.front == k && (k != Kind.Away || key.jobs == 0) else key.has(k) }
            val parts = rows.mapNotNull { (_, r) -> r.parts[k] }
            val ms = mine.sumOf { it.second.ms }; val done = parts.sumOf { it.done }
            val c = cpu[k] ?: 0.0
            if (ms <= 0 && done <= 0 && c <= 0 && parts.all { it.bytes == 0L }) return null
            // The whole phone: while this was in front; for work only where it had the phone to itself, the screen dark and the app closed.
            val phone = if (k.front) mine.filter { k != Kind.Away } else mine.filter { (key, _) -> key.front == Kind.Away && key.lit == 'd' && key.work.size == 1 }
            val over = phone.sumOf { it.second.phoneMs }; val uah = phone.sumOf { it.second.phone }
            return BatteryLine(k, ms, Math.round(c).takeIf { it > 0 }, (about[k] ?: 0.0) > c / 10, parts.sumOf { it.bytes }.takeIf { it > 0 }, parts.sumOf { it.video }.takeIf { it > 0 },
                uah.takeIf { it > 0 && (k.front || over >= WORK_MS) }, over, done)
        }
        val lines = Kind.entries.mapNotNull(::line)
        val shown = lines.filter { it.kind.front && it.kind != Kind.Away }
        fun sum(f: (BatteryLine) -> Long?) = shown.mapNotNull(f).takeIf { it.isNotEmpty() }?.sum()
        return BatteryTable(lines, BatteryLine(Kind.Screens, shown.sumOf { it.ms }, sum { it.cpu }, false, sum { it.bytes }, sum { it.video }, sum { it.phone }, shown.sumOf { it.phoneMs }, 0), charging, full, android)
    }

    // ---- as text ----

    /** Every row as it is kept, added up over the days, and the last looks at the phone: for whoever changes the app by these figures. */
    @Synchronized fun raw(): String = buildString {
        cut()
        val all = LinkedHashMap<BatteryKey, BatteryRow>()
        for (d in recent().values) for ((k, r) in d.rows) all.getOrPut(k) { BatteryRow() }.add(r)
        fun mah(x: Long) = "%.1f".format(java.util.Locale.US, x / 1000.0)
        fun s(ms: Long) = "%.1f".format(java.util.Locale.US, ms / 1000.0)
        append("What ran together (b battery, c charger; w Wi-Fi, m mobile; l lit, d dark): s, CPU s, mAh by charge (in s), mAh by current (in s)\n")
        for ((k, r) in all.entries.sortedByDescending { it.value.ms }) {
            append("$k: ${s(r.ms)}, ${s(r.cpu)}, ${mah(r.phone)} (${s(r.phoneMs)}), ${mah(r.current)} (${s(r.currentMs)})")
            for ((p, x) in r.parts) append("; ${p.name} own ${s(x.own / 1_000_000)}, ${x.bytes / 1000} KB, video ${s(x.video)}, ${x.done} done")
            append('\n')
        }
        val both = all.values.filter { it.phone > 0 && it.current > 0 }
        if (both.isNotEmpty()) append("Current against charge: %.2f\n".format(java.util.Locale.US, both.sumOf { it.current.toDouble() / it.currentMs * it.phoneMs } / both.sumOf { it.phone }))
        append("Days: ")
        recent().entries.joinTo(this, "; ") { (n, d) -> "${java.time.LocalDate.ofEpochDay(n)} ${s(d.rows.values.sumOf { it.ms })} s, full ${mah(d.full)} at ${d.level}%, ${d.looks} looks ${d.cost / 1_000_000} ms" +
            if (d.android.isEmpty()) "" else ", Android " + d.android.entries.joinToString(" ") { (c, v) -> "${c.name} $v" } }
        append('\n')
        val now = m.elapsed()
        append("Last looks (s ago, level, plugged, charge, current): ")
        latest.joinTo(this, "; ") { (t, p) -> "${(now - t) / 1000} ${p.level} ${p.plugged} ${p.charge} ${p.current}" }
        append('\n')
    }

    // ---- kept on the phone ----

    @Synchronized fun write(): String = buildString {
        cut()
        append("battery\t1\n")
        while (days.size > DAYS) days.remove(days.firstKey())
        fun rows(rows: Map<BatteryKey, BatteryRow>) { for ((k, r) in rows) {
            append("R\t$k\t${r.ms}\t${r.cpu}\t${r.phoneMs}\t${r.phone}\t${r.currentMs}\t${r.current}")
            for ((p, x) in r.parts) append("\t${p.name}:${Math.round(x.own / 1e6)}:${x.bytes}:${x.video}:${x.done}")
            append('\n')
        } }
        for ((n, d) in days) {
            append("D\t$n\t${d.full}\t${d.level}\t${d.looks}\t${d.cost}\n")
            rows(d.rows)
            for ((c, v) in d.android) append("A\t${c.name}\t$v\n")
        }
        // Not looked at the phone yet: it stays as it is, under today.
        early?.takeIf { it.isNotEmpty() }?.let { append("D\t${m.today()}\t0\t0\t0\t0\n"); rows(it) }
        counted?.let { c -> append("S\t$countedAt"); for ((k, v) in c) append("\t${k.name}:$v"); append('\n') }
    }

    /** Takes up what [write] kept; a line that makes no sense is left out. */
    @Synchronized fun read(text: String) {
        val lines = text.lines(); if (lines.first() != "battery\t1") return
        fun num(s: String?) = s?.toLongOrNull()?.coerceAtLeast(0) ?: 0
        var d: BatteryDay? = null
        for (line in lines.drop(1)) {
            val p = line.split('\t')
            when (p[0]) {
                "D" -> d = p.getOrNull(1)?.toLongOrNull()?.let { n -> days.getOrPut(n) { BatteryDay() } }?.also {
                    it.full = maxOf(it.full, num(p.getOrNull(2))); it.level = maxOf(it.level, num(p.getOrNull(3)).toInt()); it.looks += num(p.getOrNull(4)); it.cost += num(p.getOrNull(5)) }
                "R" -> { val key = p.getOrNull(1)?.let(BatteryKey::of) ?: continue; val row = BatteryRow()
                    row.ms = num(p.getOrNull(2)); row.cpu = num(p.getOrNull(3)); row.phoneMs = num(p.getOrNull(4)); row.phone = num(p.getOrNull(5)); row.currentMs = num(p.getOrNull(6)); row.current = num(p.getOrNull(7))
                    for (x in p.drop(8)) x.split(':').let { v -> Kind.entries.firstOrNull { it.name == v[0] }?.let { k -> row.part(k).let { it.own = num(v.getOrNull(1)) * 1_000_000; it.bytes = num(v.getOrNull(2)); it.video = num(v.getOrNull(3)); it.done = num(v.getOrNull(4)) } } }
                    d?.rows?.getOrPut(key) { BatteryRow() }?.add(row) }
                "A" -> Count.entries.firstOrNull { it.name == p.getOrNull(1) }?.let { c -> d?.android?.merge(c, num(p.getOrNull(2)), Long::plus) }
                "S" -> { countedAt = num(p.getOrNull(1)); counted = p.drop(2).mapNotNull { x -> Count.entries.firstOrNull { it.name == x.substringBefore(':') }?.let { it to num(x.substringAfter(':')) } }.toMap() }
            }
        }
    }
}
