package app.redgrab

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * What you like, worked out on the phone from what you did with clips: one you saved counts for its creator, its tags
 * and its niches; one you opened or let play again counts a little; one that was on screen and passed over counts
 * against them. Older clips count less. Nothing here leaves the phone.
 *
 * Each creator, tag and niche gets a rate: how much of what was shown of it was wanted, pulled towards the rate of
 * everything while there is little to go on. A clip's score is how far its own stand above or below that.
 */
class Taste private constructor(private val stats: Map<Key, Stat>, val base: Double) {
    enum class Kind { Tag, Niche, Creator }

    /** A creator, tag or niche; [name] in lower case, so spellings fall together. */
    data class Key(val kind: Kind, val name: String)

    /** [liked] of [shown] were wanted (both fade with age); [label]: the name as it was last written. */
    data class Stat(val liked: Double, val shown: Double, val label: String)

    /** One clip that was on screen or saved, and how much it was wanted: 0 (passed over) to 1 (saved). */
    data class Event(val user: String, val tags: List<String>, val niches: List<String>, val liked: Double, val at: Long)

    /** Something to draw clips from, and how it was written where it was met. */
    data class Source(val kind: Kind, val label: String)

    /** A clip with its score and, where one thing about it stands out, that thing. */
    data class Scored(val clip: Clip, val score: Double, val why: Source?)

    val size get() = stats.size
    val keys: Set<Key> get() = stats.keys

    fun stat(kind: Kind, name: String): Stat? = stats[Key(kind, name.trim().lowercase())]

    /** The share of [kind] [name] that was wanted, pulled towards [base] while little of it has been seen. */
    fun rate(kind: Kind, name: String): Double = stat(kind, name)?.let { (it.liked + PRIOR * base) / (it.shown + PRIOR) } ?: base

    /** Above 0: wanted more than clips in general; below: less. Something never met is 0. */
    fun lift(kind: Kind, name: String): Double = ln(rate(kind, name) / base)

    /**
     * How well [clip] fits: its creator, the average of its tags and the average of its niches, each as [lift].
     * The reason is the one thing that lifts it most, if you have wanted that more than once.
     */
    fun score(clip: Clip): Scored {
        var best: Source? = null
        var bestLift = 0.0
        fun part(kind: Kind, names: List<String>): Double {
            if (names.isEmpty()) return 0.0
            var sum = 0.0
            for (n in names) {
                val l = lift(kind, n)
                sum += l
                val s = stat(kind, n)
                if (l > bestLift && s != null && s.liked >= REASON_AT) { bestLift = l; best = Source(kind, s.label) }
            }
            return sum / names.size
        }
        val score = part(Kind.Creator, listOf(clip.user).filter { it.isNotBlank() }) + part(Kind.Tag, clip.tags) + part(Kind.Niche, clip.niches)
        return Scored(clip, score, best)
    }

    /** A draw around the rate of [kind] [name]: the less of it has been on screen, the further it can fall from the rate. */
    fun draw(kind: Kind, name: String, random: java.util.Random): Double {
        val s = stat(kind, name)
        return beta(PRIOR * base + (s?.liked ?: 0.0), PRIOR * (1 - base) + ((s?.shown ?: 0.0) - (s?.liked ?: 0.0)).coerceAtLeast(0.0), random)
    }

    /**
     * Up to [count] creators, tags and niches to draw clips from, none of them in [skip] (what is followed already).
     * Most are what you want most: each gets a draw around its rate, and what was wanted more often weighs more.
     * [rare] of them are kept for what has hardly been on screen yet (less than [RARE_BELOW] clips' worth), picked by
     * a draw alone, so the list doesn't keep to what it already knows. No more than [creators] of the first kind are
     * creators. The same [random] gives the same picks.
     */
    fun sources(count: Int, skip: Set<Key>, random: java.util.Random, creators: Int = 2, rare: Int = count / 3): List<Source> {
        val drawn = stats.entries.filter { it.key !in skip }
            // In a fixed order, so the draws don't depend on how the map happens to be laid out.
            .sortedWith(compareBy({ it.key.kind }, { it.key.name }))
            .map { (key, s) ->
                val a = PRIOR * base + s.liked
                val b = PRIOR * (1 - base) + (s.shown - s.liked).coerceAtLeast(0.0)
                Drawn(key, s, beta(a, b, random))
            }
        val out = ArrayList<Source>(count)
        val taken = HashSet<Key>()
        var ofCreators = 0
        for (d in drawn.sortedByDescending { it.draw * ln(2 + it.stat.liked) }) {
            if (out.size >= count - rare) break
            if (d.key.kind == Kind.Creator && ofCreators++ >= creators) continue
            out += Source(d.key.kind, d.stat.label); taken += d.key
        }
        // Creators aren't among the rarely seen: nearly every creator is.
        for (d in drawn.filter { it.key !in taken && it.key.kind != Kind.Creator && it.stat.shown < RARE_BELOW }.sortedByDescending { it.draw }) {
            if (out.size >= count) break
            out += Source(d.key.kind, d.stat.label); taken += d.key
        }
        // Not enough of those: the rest goes to what is wanted, as above.
        for (d in drawn.sortedByDescending { it.draw * ln(2 + it.stat.liked) }) {
            if (out.size >= count) break
            if (d.key in taken || d.key.kind == Kind.Creator && ofCreators++ >= creators) continue
            out += Source(d.key.kind, d.stat.label)
        }
        return out
    }

    private class Drawn(val key: Key, val stat: Stat, val draw: Double)

    companion object {
        /** How many clips' worth of "like everything else" each creator, tag and niche starts with. */
        const val PRIOR = 4.0
        /** What was wanted this much counts as a reason. */
        const val REASON_AT = 1.5
        /** Less than this many clips' worth on screen so far: rarely seen. */
        const val RARE_BELOW = 6.0
        /** After this long a clip counts half. */
        const val HALF_LIFE_DAYS = 90.0

        fun key(kind: Kind, name: String) = Key(kind, name.trim().lowercase())

        fun of(events: Iterable<Event>, now: Long, halfLifeDays: Double = HALF_LIFE_DAYS): Taste {
            val liked = HashMap<Key, Double>()
            val shown = HashMap<Key, Double>()
            val labels = HashMap<Key, String>()
            var allLiked = 0.0
            var allShown = 0.0
            for (e in events) {
                val age = ((now - e.at).coerceAtLeast(0) / 86_400_000.0)
                val w = 0.5.pow(age / halfLifeDays)
                val l = e.liked.coerceIn(0.0, 1.0) * w
                allLiked += l; allShown += w
                fun add(kind: Kind, name: String) {
                    val n = name.trim()
                    if (n.isEmpty()) return
                    val k = Key(kind, n.lowercase())
                    liked[k] = (liked[k] ?: 0.0) + l
                    shown[k] = (shown[k] ?: 0.0) + w
                    labels[k] = n
                }
                add(Kind.Creator, e.user)
                e.tags.distinctBy { it.trim().lowercase() }.forEach { add(Kind.Tag, it) }
                e.niches.distinctBy { it.trim().lowercase() }.forEach { add(Kind.Niche, it) }
            }
            // Never 0 or 1: with nothing passed over yet (or nothing wanted) every rate would be the same.
            val base = (if (allShown > 0) allLiked / allShown else 0.5).coerceIn(0.02, 0.98)
            return Taste(shown.mapValues { (k, s) -> Stat(liked[k] ?: 0.0, s, labels[k] ?: k.name) }, base)
        }

        /**
         * The events of a library and what was on screen. A clip in the library counts as wanted; one that was only on
         * screen counts by whether it was opened and how often it was left to play again. Only RedGifs clips: the other
         * sites have tags of their own. One you disliked ([disliked]) counts as passed over, whatever else you did with it.
         */
        fun events(library: List<Clip>, savedAt: Map<String, Long>, shown: List<ShownRow>, now: Long, disliked: Set<String> = emptySet()): List<Event> {
            val out = ArrayList<Event>(library.size + shown.size)
            val mine = HashSet<String>(library.size * 2)
            for (c in library) {
                if (c.isCopy || c.imported || OnlineSource.of(c.id) != OnlineSource.RedGifs) continue
                mine += c.id
                out += Event(c.user, c.tags, c.niches, if (c.id in disliked) 0.0 else 1.0, savedAt[c.id] ?: now)
            }
            for (r in shown) {
                if (r.id in mine || OnlineSource.of(r.id) != OnlineSource.RedGifs) continue
                // Only ever there blurred ([SeenLog.passed]): it wasn't seen, so it wasn't passed over either.
                if (r.times == 0 && r.opened == 0 && r.id !in disliked) continue
                val liked = if (r.opened > 0 && r.id !in disliked) (0.5 + 0.15 * r.loops.coerceIn(0, 2)) else 0.0
                out += Event(r.user, r.tags.split(SeenLog.SEP).filter { it.isNotBlank() }, r.niches.split(SeenLog.SEP).filter { it.isNotBlank() }, liked, r.lastAt)
            }
            return out
        }

        /**
         * [scored] put in order: the best first, but a clip much like the ones just before it waits (same creator, or
         * mostly the same tags), and the same creator never comes twice in a row while another clip is left.
         */
        fun arrange(scored: List<Scored>, variety: Double = 0.35, window: Int = 5): List<Scored> {
            if (scored.size < 3) return scored.sortedByDescending { it.score }
            val left = scored.sortedByDescending { it.score }.toMutableList()
            val lo = left.last().score
            val span = (left.first().score - lo).takeIf { it > 1e-9 } ?: 1.0
            val out = ArrayList<Scored>(scored.size)
            while (left.isNotEmpty()) {
                val recent = out.takeLast(window)
                val last = out.lastOrNull()?.clip?.user
                var pick = -1
                var best = Double.NEGATIVE_INFINITY
                for (i in left.indices) {
                    val c = left[i]
                    if (last != null && last.isNotBlank() && c.clip.user.equals(last, ignoreCase = true) && left.any { !it.clip.user.equals(last, ignoreCase = true) }) continue
                    val v = (1 - variety) * ((c.score - lo) / span) - variety * (recent.maxOfOrNull { alike(it.clip, c.clip) } ?: 0.0)
                    if (v > best) { best = v; pick = i }
                }
                out += left.removeAt(if (pick < 0) 0 else pick)
            }
            return out
        }

        /** 1 for the same creator, else the share of tags two clips have in common. */
        fun alike(a: Clip, b: Clip): Double {
            if (a.user.isNotBlank() && a.user.equals(b.user, ignoreCase = true)) return 1.0
            if (a.tags.isEmpty() || b.tags.isEmpty()) return 0.0
            val x = a.tags.mapTo(HashSet()) { it.lowercase() }
            val y = b.tags.mapTo(HashSet()) { it.lowercase() }
            val both = x.count { it in y }
            return both.toDouble() / (x.size + y.size - both)
        }

        /** A draw from the Beta distribution with these two counts. */
        internal fun beta(a: Double, b: Double, r: java.util.Random): Double {
            val x = gamma(a, r); val y = gamma(b, r)
            return if (x + y <= 0.0) 0.5 else x / (x + y)
        }

        /** A draw from the Gamma distribution of shape [k] (Marsaglia and Tsang's method). */
        private fun gamma(k: Double, r: java.util.Random): Double {
            if (k < 1.0) return gamma(k + 1.0, r) * r.nextDouble().coerceAtLeast(1e-12).pow(1.0 / k.coerceAtLeast(1e-6))
            val d = k - 1.0 / 3.0
            val c = 1.0 / sqrt(9.0 * d)
            while (true) {
                var x: Double; var v: Double
                do { x = r.nextGaussian(); v = 1.0 + c * x } while (v <= 0.0)
                v = v * v * v
                val u = r.nextDouble()
                if (u < 1.0 - 0.0331 * x * x * x * x || ln(u.coerceAtLeast(1e-300)) < 0.5 * x * x + d * (1.0 - v + ln(v))) return d * v
            }
        }
    }
}

/**
 * The "Discover" feed: clips from creators, tags and niches you don't follow, picked by [Taste]. Each page is put
 * together from a few of them ([Taste.sources]), a few clips from each; what is in the library or has been on screen
 * already is left out, and the rest is put in order by how well it fits, without one creator or one kind of clip in a row.
 */
object DiscoverMix {
    /** Creators, tags and niches asked on each page. */
    const val PER_PAGE = 6
    /** Clips asked from each. */
    const val PER_SOURCE = 12
    /** With fewer clips than this left that are new to you, the ones you have seen fill the page. */
    const val MIN_FRESH = 6

    /**
     * What makes up page [page] (from 1), and which page of each: one that had a turn on an earlier page goes on
     * where it stopped. [seed] is the list's own (when it was opened), so a list keeps to its picks and the next one
     * opened draws anew.
     */
    fun plan(page: Int, taste: Taste, skip: Set<Taste.Key>, seed: Long): List<Pair<Taste.Source, Int>> {
        if (page < 1) return emptyList()
        val turns = HashMap<Taste.Source, Int>()
        var picks = emptyList<Taste.Source>()
        for (p in 1..page) {
            picks = taste.sources(PER_PAGE, skip, java.util.Random(seed * 31 + p))
            if (p < page) picks.forEach { turns[it] = (turns[it] ?: 0) + 1 }
        }
        return picks.map { it to (turns[it] ?: 0) + 1 }
    }

    /** The page made of these lists. [known]: in the library, or on screen before this list was opened. */
    fun page(lists: List<List<Clip>>, taste: Taste, known: (Clip) -> Boolean): List<Taste.Scored> {
        val all = NicheMix.interleave(lists).distinctBy { it.id }
        val fresh = all.filterNot(known)
        return Taste.arrange(fresh.map(taste::score)) + if (fresh.size >= MIN_FRESH) emptyList() else Taste.arrange(all.filter(known).map(taste::score))
    }

    /** Tags and niches asked for the clips shown where a list ends. */
    const val AFTER_SOURCES = 4
    /** Clips shown where a list ends. */
    const val AFTER = 12

    /**
     * What to draw from where a list ends: the tags and niches its clips have most, each weighed by a draw around how
     * much you want it, and one of them that has hardly been on screen yet. [own] is what the list itself is of (its
     * tag, its niche): that has just run out. A list that says nothing about its clips gets what Discover would pick.
     * The same [seed] gives the same picks.
     */
    fun after(items: List<Clip>, own: Set<Taste.Key>, taste: Taste, seed: Long, count: Int = AFTER_SOURCES): List<Taste.Source> {
        val random = java.util.Random(seed * 31 + 7)
        val met = HashMap<Taste.Key, Int>()
        val labels = HashMap<Taste.Key, String>()
        for (c in items) {
            fun add(kind: Taste.Kind, names: List<String>) = names.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.forEach {
                val k = Taste.key(kind, it)
                met[k] = (met[k] ?: 0) + 1; labels[k] = it
            }
            add(Taste.Kind.Tag, c.tags); add(Taste.Kind.Niche, c.niches)
        }
        class Met(val key: Taste.Key, val share: Double, val draw: Double)
        // In a fixed order, so the draws don't depend on how the map happens to be laid out.
        val drawn = met.entries.filter { it.key !in own }.sortedWith(compareBy({ it.key.kind }, { it.key.name }))
            .map { (k, n) -> Met(k, n.toDouble() / items.size, taste.draw(k.kind, k.name, random)) }
        if (drawn.isEmpty()) return taste.sources(count, own, random)
        val out = ArrayList<Taste.Source>(count)
        val names = HashSet<String>()
        // (A tag and a niche of one name bring the same clips: one of the two.)
        fun take(m: Met) { if (out.size < count && names.add(m.key.name)) out += Taste.Source(m.key.kind, labels[m.key] ?: m.key.name) }
        // The root of the share: what nearly every clip has doesn't crowd out what a few of them are about.
        val fitting = drawn.sortedByDescending { kotlin.math.sqrt(it.share) * it.draw }
        for (m in fitting) { if (out.size >= count - 1) break; take(m) }
        drawn.filter { it.key.name !in names && (taste.stat(it.key.kind, it.key.name)?.shown ?: 0.0) < Taste.RARE_BELOW }.maxByOrNull { it.draw }?.let(::take)
        fitting.forEach(::take)
        return out
    }

    /** The clips for the end of a list out of [lists]: none of [listed] (the list itself), what you know last, [count] at most. */
    fun afterPage(lists: List<List<Clip>>, taste: Taste, listed: Set<String>, count: Int = AFTER, known: (Clip) -> Boolean): List<Taste.Scored> =
        page(lists.map { l -> l.filter { it.id !in listed } }, taste, known).take(count)

    /** The reason as the clip view words it. */
    fun reason(why: Taste.Source): String = when (why.kind) {
        Taste.Kind.Tag -> "#${why.label}"
        Taste.Kind.Niche -> "◆ ${why.label}"
        Taste.Kind.Creator -> why.label
    }
}
