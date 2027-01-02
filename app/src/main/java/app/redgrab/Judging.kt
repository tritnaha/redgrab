package app.redgrab

import android.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

// "Judge clips": how good the picture check is, by your own eyes. What is picked, what is kept and what comes of it, all of it to be
// tested without a screen. What runs the page is [Judging]. First come clips the lists had hidden or blurred ([Caught]): what you say of
// those is the same as what you say under the thumbs-down ([Told]). Then clips by chance and near the line, whose answers change nothing in
// the lists. None of it teaches the check on the phone: it is collected, to be copied for training.

/**
 * What you can say a clip is. [concept]: the kind of the picture check it stands for (none for Trans and for a toy, which it isn't asked
 * for here); [letter]: how it is written down. [since]: the round of questions it came with: an answer from an earlier one says nothing
 * about it ([Judged.asked]).
 */
enum class JudgeKind(val label: String, internal val letter: Char, internal val concept: String?, internal val since: Int = 1) {
    BlackMan("Black man", 'm', DislikeWords.BLACK_MAN), BlackWoman("Black woman", 'w', DislikeWords.BLACK_WOMAN), Interracial("Interracial", 'i', DislikeWords.INTERRACIAL),
    MenOnly("Men only", 'o', DislikeWords.MEN_ONLY), Trans("Trans", 't', null),
    Pegging("Pegging", 'p', DislikeWords.PEGGING, 2), Femdom("Women in charge", 'f', DislikeWords.FEMDOM, 2), Cuckold("Cuckold", 'k', DislikeWords.CUCKOLD, 2), Drawn("Drawn", 'd', DislikeWords.DRAWN, 2),
    Toy("Toy", 'y', null, 2);

    /** The name of the rule it is among your dislikes: Trans and a toy have one there too. */
    internal val rule: String get() = concept ?: if (this == Toy) "toys" else "trans"
    internal val key: String get() = Disliked.Kind(DislikeWords.of(rule)).key

    companion object {
        /** The ones the picture check looks for. */
        val CHECKED: List<JudgeKind> = entries.filter { it.concept != null }
        /** The round of questions that is asked now. */
        internal val ROUND = entries.maxOf { it.since }
        internal fun of(letter: Char): JudgeKind = entries.first { it.letter == letter }
    }
}

/** What the online lists would have made of a clip by its picture, with all of [JudgeKind.CHECKED] on, and for which kind. */
data class Saw(val how: How, val by: JudgeKind? = null) {
    enum class How { Shown, Blurred, Hidden,
        /** Its site has it no more, and it can't be looked at. */
        Gone }

    companion object {
        internal fun of(c: ClipCheck): Saw = Saw(when (c) { is ClipCheck.Hidden -> How.Hidden; is ClipCheck.Doubtful -> How.Blurred; else -> How.Shown },
            c.why?.let { w -> JudgeKind.entries.firstOrNull { it.key == w.rule } })
    }
}

/** A clip of the online lists the picture check had hidden or blurred ([saw]), to be asked about. */
data class Caught(val clip: String, val saw: Saw) {
    companion object {
        /** So many wait to be asked about, the newest. */
        const val MOST = 300
        /** What is kept of it: null for what can't be asked about, by its kind, its site or its words. */
        internal fun of(c: Clip, check: ClipCheck): Caught? = Saw.of(check).takeIf { it.by != null && it.how != Saw.How.Shown && c.thumb != null && !c.isImage && OnlineSource.of(c.id) == OnlineSource.RedGifs && !JudgePick.young(c) }?.let { Caught(c.id, it) }
    }
}

/**
 * A clip you were shown. [near]: it was picked because the check was unsure whether it is of this kind; null = by chance. [kinds]: what
 * you said it is, empty = none of these, null = skipped. [words]: a hidden tag or the content filter keeps it out of the lists.
 * [saw]: null as long as the check hasn't looked at it. [asked]: which kinds you were asked about, those up to this round. [caught]: the
 * lists had hidden or blurred it, which was said and ticked; it counts for no figure, and what you said is kept as [Told] too.
 */
data class Judged(val clip: String, val near: JudgeKind?, val kinds: Set<JudgeKind>?, val words: Boolean = false, val saw: Saw? = null, val asked: Int = JudgeKind.ROUND, val caught: Boolean = false) {
    /** Whether the answer says if it is a [k]. */
    fun says(k: JudgeKind) = kinds != null && (k.since <= asked || k in kinds)
}

/**
 * What you said of a clip in the lists. [how]: what the check had done with it, null = it wasn't looking for that; [by]: what it took it
 * for, a letter of [JudgeKind] or a description in your own words. [right]: what you said to that, null = nothing: you disliked it, and
 * said what it is. [kinds] and [words]: what it is.
 */
data class Told(val clip: String, val at: Long, val how: Saw.How?, val by: String?, val right: Boolean?, val kinds: Set<JudgeKind>, val words: String = "") {
    /** The check had looked for it and let it through. */
    val missed get() = right == null && how == Saw.How.Shown
    /** What the check had made of it, when that was called right or wrong and is of a kind with a name. */
    internal val saw: Saw? get() = if (right == null || how == null) null else JudgeKind.entries.firstOrNull { it.letter.toString() == by }?.let { Saw(how, it) }

    companion object {
        /** So many are kept, the newest. */
        const val MOST = 2000
        /** What a rule of this [want] is written down as. */
        internal fun by(want: Want): String = kind(want)?.letter?.toString() ?: want.text
        /** The kinds among [wants], and the rest in words. */
        internal fun split(wants: List<Want>): Pair<Set<JudgeKind>, String> = wants.partition { kind(it) != null }.let { (k, w) -> k.mapNotNullTo(LinkedHashSet(), ::kind) to w.joinToString(", ") { it.text } }
        /** What was said in words at different times, each once. */
        internal fun join(vararg words: String?): String = words.flatMap { it.orEmpty().split(", ") }.filter { it.isNotBlank() }.distinct().joinToString(", ")
        private fun kind(w: Want) = w.concept?.let { c -> JudgeKind.entries.firstOrNull { it.rule == c } }
    }
}

/** Of [all] clips the check hides [hidden] and blurs [blurred]. */
data class Share(val all: Int, val hidden: Int, val blurred: Int) {
    /** Null: too few to go by. */
    val percent: Int? get() = of(hidden)
    val withBlurred: Int? get() = of(hidden + blurred)
    private fun of(n: Int) = if (all < FEW) null else (n * 100f / all).roundToInt()

    companion object {
        const val FEW = 30
        internal fun of(l: List<Judged>) = Share(l.size, l.count { it.saw?.how == Saw.How.Hidden }, l.count { it.saw?.how == Saw.How.Blurred })
    }
}

/**
 * How the check did on the [clips] picked by chance that have an answer and that it has looked at. [any]: those that are of one of its
 * kinds, by [each] kind too, and for Trans on its own; [none]: those that are none of these, of all that you were asked about.
 * (A toy is nothing to hide: it counts there.) [open]: so many more have an answer and are still to be looked at, after an update all of them.
 */
data class Figures(val clips: Int, val any: Share, val each: Map<JudgeKind, Share>, val none: Share, val open: Int = 0)

/**
 * Everything you judged, in that order, skipped ones too, and how many pages of the site's lists were taken for it; what you said of
 * clips in the lists ([told]), newest first, each clip once; and what those had hidden or blurred ([caught]), newest first. [more]: so many of
 * the latter were answered as well and aren't in the list as such any more. Lists that are never changed in place.
 */
data class Judgements(val list: List<Judged> = emptyList(), val pages: Int = 0, val told: List<Told> = emptyList(), val caught: List<Caught> = emptyList(), val more: Int = 0) {
    /** How many by chance and near the line have an answer. */
    val done: Int by lazy { list.count { it.kinds != null && !it.caught } }
    val finished get() = done >= ALL
    /** How many are still to be judged by chance, or [near] the line. */
    fun left(near: Boolean): Int = (if (near) NEAR else CHANCE) - list.count { it.kinds != null && !it.caught && (it.near != null) == near }

    /** Hidden or blurred, and nothing was said of them yet. */
    val open: List<Caught> by lazy { val said = list.mapTo(HashSet()) { it.clip }; told.mapTo(said) { it.clip }; caught.filter { it.clip !in said } }
    /** How many of those have an answer. */
    val checked: Int by lazy { more + list.count { it.caught && it.kinds != null } }
    /** [new] ones, the last first, before the others. */
    fun with(new: List<Caught>) = copy(caught = copy(caught = (new + open).distinctBy { it.clip }).open.take(Caught.MOST))
    /** [clip] can't be shown any more. */
    fun gone(clip: String) = copy(caught = caught.filter { it.clip != clip })
    /** What you said of a clip in the lists' place: [t], or nothing ([t] null, skipped). Of those shown before so many can be gone back to as are asked about at once. */
    fun answered(c: Caught, t: Told?): Judgements {
        val l = list + Judged(c.clip, null, t?.kinds, saw = c.saw, caught = true); val old = l.count { it.caught } - Caught.MOST
        val first = l.filter { it.caught }.take(old.coerceAtLeast(0))
        return copy(list = l - first.toSet(), caught = caught.filter { it.clip != c.clip }, more = more + first.count { it.kinds != null }).let { if (t == null) it else it.with(t) }
    }
    /**
     * [clip] was asked about as hidden or blurred and has come by chance as well: it counts among those from now on, as what you said it is
     * last, or the figures would be of clips the check has nothing against. [saw]: what that makes of it by all its kinds, null as long as
     * it hasn't looked. [words]: see [Judged].
     */
    fun byChance(clip: String, words: Boolean, saw: Saw?): Judgements {
        val l = list.map { if (it.clip == clip && it.caught && it.kinds != null) it.copy(kinds = told(clip)?.kinds ?: it.kinds, words = words, saw = saw, caught = false) else it }
        return copy(list = l, more = more + list.count { it.caught } - l.count { it.caught })
    }

    /** What the check made of [clip], for those it hadn't looked at. */
    fun saw(clip: String, s: Saw) = if (list.none { it.clip == clip && it.saw == null }) this else copy(list = list.map { if (it.clip == clip && it.saw == null) it.copy(saw = s) else it })

    fun told(clip: String): Told? = told.firstOrNull { it.clip == clip }
    /** [t] in place of what was said of that clip before. */
    fun with(t: Told) = copy(told = (listOf(t) + told.filter { it.clip != t.clip }).take(Told.MOST))
    /** What was said of [clip] taken back: it is as it [was]. */
    fun without(clip: String, was: Told?) = copy(told = (told.filter { it.clip != clip } + listOfNotNull(was)).sortedByDescending { it.at })
    /** How many of each sort, in one line. */
    fun toldLine(): String = listOf("wrong" to told.count { it.right == false }, "right" to told.count { it.right == true }, "missed" to told.count { it.missed }, "disliked" to told.count { it.right == null && !it.missed })
        .filter { it.second > 0 }.joinToString(", ") { (what, n) -> "%,d $what".format(n) }

    /** Null as long as fewer than [ENOUGH] by chance have an answer. The others were picked to be hard, and would make it look worse than it is. */
    fun figures(): Figures? {
        val said = list.filter { it.near == null && it.kinds != null && !it.caught }
        if (said.size < ENOUGH) return null
        val seen = said.filter { it.saw != null && it.saw.how != Saw.How.Gone }
        fun share(which: (Judged) -> Boolean) = Share.of(seen.filter(which))
        return Figures(seen.size, share { j -> j.kinds!!.any { it.concept != null } }, JudgeKind.entries.associateWith { k -> share { k in it.kinds!! } }, share { j -> (j.kinds!! - JudgeKind.Toy).isEmpty() && JudgeKind.entries.all(j::says) }, said.count { it.saw == null })
    }

    /** One line for the list it is opened from. */
    fun line(): String {
        val wait = if (open.isEmpty()) null else "%,d hidden or blurred".format(open.size)
        if (done == 0) return wait ?: if (checked > 0) "0 of $ALL" else "Not started"
        val f = figures()
        return listOfNotNull(wait, "${minOf(done, ALL)} of $ALL", listOfNotNull(f?.any?.percent?.let { "$it% hidden" }, f?.none?.percent?.let { "$it% wrongly" }).joinToString(", ").ifEmpty { null }).joinToString(" · ")
    }

    /**
     * What is copied for training: the clips' names on RedGifs, how each was picked (c, n), your answers, and the round they are from when it
     * isn't the last one; skipped ones say nothing. Then what you said in the lists: w, r or d (wrong, right, disliked), what the check had
     * done (h, b or s: hidden, blurred, shown; - when it wasn't looking for that), what it took it for, what it is, and that in your words.
     */
    fun text(): String = (listOf(HEAD) + list.filter { it.kinds != null && !it.caught }.map { "${it.clip} ${if (it.near == null) 'c' else 'n'} ${letters(it.kinds!!)}${if (it.asked < JudgeKind.ROUND) " ${it.asked}" else ""}" } +
        told.map { t -> listOfNotNull(t.clip, when (t.right) { false -> "w"; true -> "r"; null -> "d" }, when (t.how) { Saw.How.Hidden -> "h"; Saw.How.Blurred -> "b"; Saw.How.Shown -> "s"; else -> "-" },
            t.by?.let { if (it.length == 1) it else JSONObject.quote(it) } ?: "-", letters(t.kinds), t.words.ifEmpty { null }?.let(JSONObject::quote)).joinToString(" ") }).joinToString("\n")

    fun json(): JSONObject = JSONObject().put("format", 2).put("model", Dislikes.MODEL).put("lines", LINES).put("pages", pages).put("more", more).put("clips", JSONArray().also { a -> list.forEach { a.put(json(it)) } })
        .also { o -> if (told.isNotEmpty()) o.put("told", JSONArray().also { a -> told.forEach { a.put(json(it)) } })
            if (caught.isNotEmpty()) o.put("caught", JSONArray().also { a -> caught.forEach { a.put(JSONObject().put("id", it.clip).put("saw", it.saw.how.name).put("by", it.saw.by!!.letter.toString())) } }) }

    companion object {
        const val CHANCE = 350
        const val NEAR = 250
        const val ALL = CHANCE + NEAR
        /** So many by chance before there are figures. */
        const val ENOUGH = 100
        const val HEAD = "RedGrab judged 2"
        /** Counts up with the kinds' lines and limits (look/heads.bin, heads.json): what earlier ones made of a clip is not what these do. */
        const val LINES = 2

        private fun letters(k: Set<JudgeKind>) = k.sorted().joinToString("") { it.letter.toString() }.ifEmpty { "-" }
        private fun kinds(s: String): Set<JudgeKind> = if (s == "-") emptySet() else s.mapTo(LinkedHashSet(), JudgeKind::of).also { require(it.isNotEmpty()) }

        private fun json(j: Judged) = JSONObject().put("id", j.clip).putOpt("near", j.near?.letter?.toString()).putOpt("is", j.kinds?.let(::letters)).also { o ->
            if (j.words) o.put("words", true)
            o.put("asked", j.asked)
            if (j.caught) o.put("caught", true)
            j.saw?.let { o.put("saw", it.how.name).putOpt("by", it.by?.letter?.toString()) }
        }

        private fun json(t: Told) = JSONObject().put("id", t.clip).put("at", t.at).putOpt("how", t.how?.name).putOpt("by", t.by).putOpt("right", t.right).put("is", letters(t.kinds)).putOpt("words", t.words.ifEmpty { null })
        private fun told(o: JSONObject) = Told(o.getString("id").also { require(Clip.validId(it)) }, o.optLong("at"), if (o.has("how")) Saw.How.valueOf(o.getString("how")) else null,
            if (o.has("by")) o.getString("by") else null, if (o.has("right")) o.getBoolean("right") else null, kinds(o.getString("is")), o.optString("words"))

        private fun caught(o: JSONObject) = Caught(o.getString("id").also { require(Clip.validId(it)) }, Saw(Saw.How.valueOf(o.getString("saw")), JudgeKind.of(o.getString("by").single())))

        /** An entry that can't be read is left out. What another model, or the same one with other lines, made of the pictures says nothing about this one: they are looked at again, and what it had caught isn't asked about. */
        fun read(o: JSONObject): Judgements {
            val a = o.getJSONArray("clips"); val same = o.optString("model") == Dislikes.MODEL && o.optInt("lines", 1) == LINES
            return Judgements((0 until a.length()).mapNotNull { i -> runCatching { one(a.getJSONObject(i), same) }.getOrNull() }.distinctBy { it.clip }, o.optInt("pages").coerceAtLeast(0),
                o.optJSONArray("told")?.let { t -> (0 until t.length()).mapNotNull { i -> runCatching { told(t.getJSONObject(i)) }.getOrNull() } }.orEmpty().distinctBy { it.clip },
                o.optJSONArray("caught")?.takeIf { same }?.let { t -> (0 until t.length()).mapNotNull { i -> runCatching { caught(t.getJSONObject(i)) }.getOrNull() } }.orEmpty().distinctBy { it.clip }, o.optInt("more").coerceAtLeast(0))
        }

        private fun one(o: JSONObject, same: Boolean): Judged {
            fun kind(k: String) = if (o.has(k)) JudgeKind.of(o.getString(k).single()) else null
            val caught = o.optBoolean("caught")
            return Judged(o.getString("id").also { require(Clip.validId(it)) }, kind("near"), if (o.has("is")) kinds(o.getString("is")) else null, o.optBoolean("words"),
                if (o.has("saw")) Saw(Saw.How.valueOf(o.getString("saw")), kind("by")).takeIf { same || caught || it.how == Saw.How.Gone } else null, o.optInt("asked", 1).coerceIn(1, JudgeKind.ROUND), caught)
        }
    }
}

/** Which clips are shown. */
internal object JudgePick {
    private val YOUNG = listOf("teen", "young", "18", "19", "barely", "legal", "schoolgirl", "petite")
    /** A tag, a niche or the caption sounds of somebody young: never shown here. Also what only begins so ("teens", "18yo", "BarelyLegal"): one too many left out does no harm. */
    fun young(c: Clip): Boolean = (c.tags + c.niches + c.nicheIds + c.description).any { t -> Cut(t).forms.any { ws -> ws.any { w -> YOUNG.any(w::startsWith) } } }

    /** A page of a list in two: a quarter of it by chance, and the rest, from which the ones near the line are picked. */
    fun split(page: List<Clip>, random: Random): Pair<List<Clip>, List<Clip>> = page.shuffled(random).let { l -> ((l.size + 3) / 4).let { l.take(it) to l.drop(it) } }

    /** Whether the next one is one near the line, with so many of both to go: they come mixed, and end together. */
    fun near(chance: Int, near: Int, random: Random): Boolean = near > 0 && (chance <= 0 || random.nextInt(chance + near) < near)

    /**
     * How far a clip is from where the verdict turns, by the scores the lists go by ([Cuts.judge]): 0 is the middle of what is
     * blurred. What the still picture settles alone is further off than anything that needed the second look.
     */
    fun far(c: Cuts, z: Float, moments: List<Float>?): Float {
        val half = (c.sure2 - c.doubt2) / 2
        if (z >= c.sure) return half + z - c.sure
        if (!(z >= c.no)) return if (z.isNaN()) Float.MAX_VALUE else half + c.no - z
        val seen = moments.orEmpty().filter { it.isFinite() }
        if (seen.isEmpty()) return abs(z - (c.doubt + c.sure) / 2)
        return abs((seen + z).sortedDescending().let { (it[0] + it[1]) / 2 } - (c.doubt2 + c.sure2) / 2)
    }

    /**
     * [n] clips of [pool] that are nearest to the line, by how [far] each is from it for each kind: as many for every kind, the ones
     * with the fewest so far ([had]) first. A clip stands for one kind only.
     */
    fun nearest(pool: Map<String, Map<JudgeKind, Float>>, had: Map<JudgeKind, Int>, n: Int): List<Pair<String, JudgeKind>> {
        val left = LinkedHashMap(pool); val count = HashMap(had); val out = ArrayList<Pair<String, JudgeKind>>()
        while (out.size < n && left.isNotEmpty()) {
            val kind = JudgeKind.CHECKED.minBy { count[it] ?: 0 }
            val id = left.minBy { it.value[kind] ?: Float.MAX_VALUE }.key
            left -= id; count[kind] = (count[kind] ?: 0) + 1; out += id to kind
        }
        return out
    }
}

/**
 * Keeps [Judgements] in one file of the app's own, which neither Android's backup nor the app's takes along. [later] runs the
 * writing; what is written is always whole.
 */
class JudgeStore(private val file: File, private val later: (() -> Unit) -> Unit = { w -> background.launch { w() } }) {
    private val held = MutableStateFlow<Judgements?>(null)
    private val writing = Any()
    private val damaged = File(file.path + ".damaged")

    /** Null until it has been read. */
    val flow: StateFlow<Judgements?> get() = held

    /** The first time it is read from the phone: not on the main thread. */
    fun now(): Judgements = held.value ?: synchronized(this) { held.value ?: read().also { held.value = it } }

    fun change(how: (Judgements) -> Judgements) {
        val changed = synchronized(this) { now().let { b -> how(b).also { held.value = it } != b } }
        if (changed) later(::save)
    }

    /** Forgets every answer, also what was set aside because it couldn't be read. What was said of clips of the lists stays, and what is still to be said. */
    fun clear() { change { Judgements(told = it.told, caught = it.open) }; later { synchronized(writing) { damaged.delete() } } }

    private fun save() { synchronized(writing) {
        val f = AtomicFile(file); val j = held.value ?: return
        runCatching { val o = f.startWrite(); try { o.write(j.json().toString().toByteArray()); f.finishWrite(o) } catch (e: Exception) { f.failWrite(o); throw e } }
            .onFailure { AppLog.w("Judged clips couldn't be stored: ${it.javaClass.simpleName}") }
    } }

    private fun read(): Judgements {
        if (!file.exists()) return Judgements()
        return runCatching { Judgements.read(JSONObject(String(AtomicFile(file).readFully()))) }.getOrElse {
            AppLog.w("Judged clips couldn't be read (${it.javaClass.simpleName}): the file is kept as ${damaged.name}")
            runCatching { file.copyTo(damaged, overwrite = true) }
            Judgements()
        }
    }

    private companion object { val background = CoroutineScope(SupervisorJob() + Dispatchers.IO) }
}
