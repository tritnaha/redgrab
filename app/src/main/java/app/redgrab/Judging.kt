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
// tested without a screen. What runs the page is [Judging]. The answers teach the check nothing and change nothing in the lists.

/** What you can say a clip is. [concept]: the kind of the picture check it stands for (it has none for Trans); [letter]: how it is written down. */
enum class JudgeKind(val label: String, internal val letter: Char, internal val concept: String?) {
    BlackMan("Black man", 'm', DislikeWords.BLACK_MAN), BlackWoman("Black woman", 'w', DislikeWords.BLACK_WOMAN), Interracial("Interracial", 'i', DislikeWords.INTERRACIAL),
    MenOnly("Men only", 'o', DislikeWords.MEN_ONLY), Trans("Trans", 't', null);

    companion object {
        /** The ones the picture check looks for. */
        val CHECKED: List<JudgeKind> = entries.filter { it.concept != null }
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
            c.why?.let { w -> JudgeKind.CHECKED.firstOrNull { Disliked.Kind(DislikeWords.of(it.concept!!)).key == w.rule } })
    }
}

/**
 * A clip you were shown. [near]: it was picked because the check was unsure whether it is of this kind; null = by chance. [kinds]: what
 * you said it is, empty = none of these, null = skipped. [words]: a hidden tag or the content filter keeps it out of the lists.
 * [saw]: null as long as the check hasn't looked at it.
 */
data class Judged(val clip: String, val near: JudgeKind?, val kinds: Set<JudgeKind>?, val words: Boolean = false, val saw: Saw? = null)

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

/** How the check did on the [clips] picked by chance that have an answer and that it has looked at. [four]: those that are of one of its kinds, by [each] kind too, and for Trans on its own; [none]: those that are none of these. */
data class Figures(val clips: Int, val four: Share, val each: Map<JudgeKind, Share>, val none: Share)

/** Everything you judged, in that order, skipped ones too, and how many pages of the site's lists were taken for it. A list that is never changed in place. */
data class Judgements(val list: List<Judged> = emptyList(), val pages: Int = 0) {
    /** How many have an answer. */
    val done: Int by lazy { list.count { it.kinds != null } }
    val finished get() = done >= ALL
    /** How many are still to be judged by chance, or [near] the line. */
    fun left(near: Boolean): Int = (if (near) NEAR else CHANCE) - list.count { it.kinds != null && (it.near != null) == near }

    /** What the check made of [clip], for those it hadn't looked at. */
    fun saw(clip: String, s: Saw) = if (list.none { it.clip == clip && it.saw == null }) this else copy(list = list.map { if (it.clip == clip && it.saw == null) it.copy(saw = s) else it })

    /** Null as long as fewer than [ENOUGH] by chance have an answer. The others were picked to be hard, and would make it look worse than it is. */
    fun figures(): Figures? {
        val said = list.filter { it.near == null && it.kinds != null }
        if (said.size < ENOUGH) return null
        val seen = said.filter { it.saw != null && it.saw.how != Saw.How.Gone }
        fun share(which: (Set<JudgeKind>) -> Boolean) = Share.of(seen.filter { which(it.kinds!!) })
        return Figures(seen.size, share { k -> k.any { it.concept != null } }, JudgeKind.entries.associateWith { share { k -> it in k } }, share { it.isEmpty() })
    }

    /** One line for the list it is opened from. */
    fun line(): String {
        if (done == 0) return "Not started"
        val f = figures()
        return listOfNotNull("${minOf(done, ALL)} of $ALL", listOfNotNull(f?.four?.percent?.let { "$it% hidden" }, f?.none?.percent?.let { "$it% wrongly" }).joinToString(", ").ifEmpty { null }).joinToString(" · ")
    }

    /** What is copied for training: the clips' names on RedGifs, how each was picked, and your answers. Skipped ones say nothing. */
    fun text(): String = (listOf(HEAD) + list.filter { it.kinds != null }.map { "${it.clip} ${if (it.near == null) 'c' else 'n'} ${letters(it.kinds!!)}" }).joinToString("\n")

    fun json(): JSONObject = JSONObject().put("format", 1).put("model", Dislikes.MODEL).put("pages", pages).put("clips", JSONArray().also { a -> list.forEach { a.put(json(it)) } })

    companion object {
        const val CHANCE = 250
        const val NEAR = 150
        const val ALL = CHANCE + NEAR
        /** So many by chance before there are figures. */
        const val ENOUGH = 100
        const val HEAD = "RedGrab judged 1"

        private fun letters(k: Set<JudgeKind>) = k.sorted().joinToString("") { it.letter.toString() }.ifEmpty { "-" }
        private fun kinds(s: String): Set<JudgeKind> = if (s == "-") emptySet() else s.mapTo(LinkedHashSet(), JudgeKind::of).also { require(it.isNotEmpty()) }

        private fun json(j: Judged) = JSONObject().put("id", j.clip).putOpt("near", j.near?.letter?.toString()).putOpt("is", j.kinds?.let(::letters)).also { o ->
            if (j.words) o.put("words", true)
            j.saw?.let { o.put("saw", it.how.name).putOpt("by", it.by?.letter?.toString()) }
        }

        /** An entry that can't be read is left out. What another model made of the pictures says nothing about this one: they are looked at again. */
        fun read(o: JSONObject): Judgements {
            val a = o.getJSONArray("clips"); val same = o.optString("model") == Dislikes.MODEL
            return Judgements((0 until a.length()).mapNotNull { i -> runCatching { one(a.getJSONObject(i), same) }.getOrNull() }.distinctBy { it.clip }, o.optInt("pages").coerceAtLeast(0))
        }

        private fun one(o: JSONObject, same: Boolean): Judged {
            fun kind(k: String) = if (o.has(k)) JudgeKind.of(o.getString(k).single()) else null
            return Judged(o.getString("id").also { require(Clip.validId(it)) }, kind("near"), if (o.has("is")) kinds(o.getString("is")) else null, o.optBoolean("words"),
                if (same && o.has("saw")) Saw(Saw.How.valueOf(o.getString("saw")), kind("by")) else null)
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

    /** Forgets all of it, also what was set aside because it couldn't be read. */
    fun clear() { change { Judgements() }; later { synchronized(writing) { damaged.delete() } } }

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
