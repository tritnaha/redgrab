package app.redgrab

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** What looking at a clip came to. [LOOK_AGAIN]: the still picture can't settle it, take moments of the video. */
enum class Verdict { SURE, DOUBT, NO, LOOK_AGAIN }

/** Where the verdicts begin: [no], [doubt] and [sure] for the still picture alone, [doubt2] and [sure2] once moments of the video count too. */
data class Cuts(val no: Float, val doubt: Float, val sure: Float, val doubt2: Float, val sure2: Float) {
    /**
     * [z] is the still picture's score. [moments]: null when the video wasn't looked at yet, empty when there was nothing to be had
     * from it, otherwise the scores of its moments. The mean of the two highest decides then: one odd moment proves nothing.
     */
    fun judge(z: Float, moments: List<Float>?): Verdict {
        if (z >= sure) return Verdict.SURE
        if (!(z >= no)) return Verdict.NO // also when it isn't a number
        if (moments == null) return Verdict.LOOK_AGAIN
        val two = two(z, moments) ?: return if (z >= doubt) Verdict.DOUBT else Verdict.NO
        return if (two >= sure2) Verdict.SURE else if (two >= doubt2) Verdict.DOUBT else Verdict.NO
    }

    /**
     * Whether more moments than these needn't be looked at: the still picture settled it, it is sure (that mean can only rise), or it
     * is so far down that it hardly ever comes up again. How far that is says [early], a share of the way from [no] to [sure].
     */
    fun settled(z: Float, moments: List<Float>, early: Float): Boolean {
        if (z >= sure || !(z >= no)) return true
        val two = two(z, moments) ?: return false
        return two >= sure2 || two < minOf(no + early * (sure - no), doubt2)
    }

    /** The mean of the two highest; null when there is nothing but the still picture. */
    private fun two(z: Float, moments: List<Float>): Float? = moments.filter { it.isFinite() }.let { seen -> if (seen.isEmpty()) null else (seen + z).sortedDescending().let { (it[0] + it[1]) / 2 } }
}

/** A toy, told from a man of its colour: above [limit], on average over what was looked at, it is one. Each kind has a limit of its own. Right only about clips one of its kinds has something against. */
class ToyLine(private val line: LookLine, private val limit: Float) {
    fun there(still: FloatArray, moments: List<FloatArray>): Boolean = (moments + still).map(line::score).filter { it.isFinite() }.let { it.isNotEmpty() && it.average() > limit }
}

/** One description as it is measured on a picture: 0 is the ordinary clip, 1 the usual distance from it. [early]: see [Cuts.settled]. [toy]: what it is taken for by mistake, which clears a clip. */
class LookLine(val w: FloatArray, val offset: Float, val cuts: Cuts, private val early: Float = 0f, private val toy: ToyLine? = null) {
    /** [picture]: what the model made of a picture, brought to length 1. */
    fun score(picture: FloatArray): Float {
        require(picture.size == w.size) { "${picture.size} numbers" }
        var z = -offset.toDouble(); for (i in w.indices) z += w[i].toDouble() * picture[i]
        return z.toFloat()
    }

    fun judge(still: FloatArray, moments: List<FloatArray>?): Verdict = cuts.judge(score(still), moments?.map { score(it) }).let { v ->
        if (toy != null && (v == Verdict.SURE || v == Verdict.DOUBT) && toy.there(still, moments.orEmpty())) Verdict.NO else v
    }
    fun settled(still: FloatArray, moments: List<FloatArray>) = cuts.settled(score(still), moments.map { score(it) }, early)
}

/**
 * The lines the descriptions start from, and how they learn. A known kind (the ids in [concepts]) has a line trained beforehand, and
 * that stays as it is; anything else starts from what the model makes of the words, and every clip disliked for it moves the line, by
 * one closed sum (no training), so it is simply done anew each time. What ordinary clips look like, needed to give all lines the same
 * scale, is in the file as their mean, the [rank] directions they differ in most, and one number for all other directions.
 */
class LookHeads private constructor(
    private val mu: FloatArray, private val star: FloatArray, private val v: FloatArray, private val u: Array<FloatArray>,
    private val rest: Double, private val lift: Double, private val half: Double, private val known: Map<String, LookLine>,
    private val templates: List<String>, private val sentenceCuts: Cuts,
) {
    val size get() = mu.size
    private val rank get() = v.size
    /** The kinds with a trained line: "black man", "men only" and so on. */
    val concepts: Set<String> get() = known.keys

    /** The line trained for a kind, null for one that has none. */
    fun trained(concept: String): LookLine? = known[concept]

    /** What to give the model for a description in free words; [described] takes its answers. */
    fun sentences(text: String): List<String> = templates.map { it.replace("{}", text) }

    /**
     * The line for free words, from what the model made of each of [sentences]. Null as long as one of them wasn't answered: fewer
     * give another line than the one the cut-offs are for, and none at all gives one that takes clips out at random.
     */
    fun described(said: List<FloatArray>): LookLine? {
        if (said.size != templates.size || !said.all(::usable)) return null
        val w = mean(said) ?: return null; val long = sqrt(dot(w, w)).coerceAtLeast(TINY)
        for (i in w.indices) w[i] = w[i] / long - star[i]
        return line(w, dot(w, mu), 1.0, sentenceCuts)
    }

    /**
     * [start] moved towards the pictures [disliked]. [start] is always the line of [described], never one that has learned already: all
     * the examples are given each time. Away from the clips it was wrong about it isn't moved: they look so much like the right ones
     * that 20 of them cost half of what is found.
     */
    fun learned(start: LookLine, disliked: List<FloatArray>): LookLine {
        val good = disliked.filter(::usable); val n = good.size
        val ex = mean(good)?.let { m -> DoubleArray(size) { m[it] - mu[it] } } ?: return start
        val w1 = inverse(ex); val wide = spread(w1); if (wide < TINY) return start
        // The line keeps its own scale, the one its cut-offs were measured on; the first example must not shift them.
        val w0 = DoubleArray(size) { start.w[it].toDouble() }; val unit = spread(w0); val a = n / (n + half) * unit / wide
        return line(DoubleArray(size) { w0[it] + a * w1[it] }, start.offset + a * dot(w1, mu), unit, start.cuts)
    }

    /** [w] and its offset, stretched so that ordinary clips are spread by [unit]. */
    private fun line(w: DoubleArray, offset: Double, unit: Double, cuts: Cuts): LookLine {
        val f = unit / spread(w).coerceAtLeast(TINY)
        return LookLine(FloatArray(size) { (w[it] * f).toFloat() }, (offset * f).toFloat(), cuts)
    }

    /** How far the scores of ordinary clips lie apart along [w]. */
    private fun spread(w: DoubleArray): Double {
        var s = 0.0; var inside = 0.0
        for (j in 0 until rank) { val p = dot(w, u[j]); s += v[j] * p * p; inside += p * p }
        return sqrt((s + rest * (dot(w, w) - inside)).coerceAtLeast(0.0))
    }

    /** [d] divided by how much ordinary clips differ in each direction; [lift] keeps the directions they hardly differ in from taking over. */
    private fun inverse(d: DoubleArray): DoubleArray {
        val out = DoubleArray(size) { d[it] / (rest + lift) }
        for (j in 0 until rank) { val p = dot(d, u[j]) * (1 / (v[j] + lift) - 1 / (rest + lift)); for (i in out.indices) out[i] += p * u[j][i] }
        return out
    }

    /** The mean of [of], each brought to length 1 first: examples are kept in 8 bits and come back a little off. */
    private fun mean(of: List<FloatArray>): DoubleArray? {
        if (of.isEmpty()) return null
        val m = DoubleArray(size)
        for (x in of) { val f = 1 / (length(x).coerceAtLeast(TINY) * of.size); for (i in m.indices) m[i] += x[i] * f }
        return m
    }

    private fun usable(x: FloatArray) = x.size == size && length(x).let { it.isFinite() && it > TINY }
    private fun length(x: FloatArray): Double { var s = 0.0; for (a in x) s += a.toDouble() * a; return sqrt(s) }
    private fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }
    private fun dot(a: DoubleArray, b: FloatArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }

    companion object {
        private const val TINY = 1e-9
        /**
         * [Cuts.settled] for the lines this was counted with, as they come. On 1,299 clips the four together then need 2 moments a video
         * instead of 3, and not one clip of those kinds was hidden or blurred less for it. With only one of the four on, up to 1 in 100 clips
         * of its kind is open instead of blurred, and none instead of hidden. Any other line, and one that has learned, stops only below
         * [Cuts.no]: of what their videos hide that lost 1 in 750, as far up as for the four it would be 1 in 115.
         */
        private const val EARLY = .2f
        private val COUNTED = setOf(DislikeWords.BLACK_MAN, DislikeWords.BLACK_WOMAN, DislikeWords.INTERRACIAL, DislikeWords.MEN_ONLY)
        /** The files among the app's assets: the numbers, and what they are. */
        const val NUMBERS = "look/heads.bin"
        const val ABOUT = "look/heads.json"

        /** [numbers] is a row of 32-bit floats, lowest byte first: mean, star, spreads, directions, a line per kind in [about]'s order, and the toy line. */
        fun read(numbers: ByteArray, about: String): LookHeads {
            val j = JSONObject(about); val size = j.getInt("size"); val rank = j.getInt("rank"); val heads = j.getJSONArray("heads")
            val f = ByteBuffer.wrap(numbers).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            require(numbers.size == 4 * (2 * size + rank + (rank + heads.length() + 1) * size)) { "${numbers.size} bytes of numbers" }
            fun next(n: Int) = FloatArray(n).also { f.get(it) }
            val mu = next(size); val star = next(size); val v = next(rank); val u = Array(rank) { next(size) }
            val lines = List(heads.length()) { next(size) }; val t1 = j.getJSONObject("toy"); val limits = t1.getJSONObject("limits")
            val toy = LookLine(next(size), t1.getDouble("offset").toFloat(), Cuts(0f, 0f, 0f, 0f, 0f))
            val known = LinkedHashMap<String, LookLine>()
            for ((i, w) in lines.withIndex()) heads.getJSONObject(i).let { val id = it.getString("id"); known[id] = LookLine(w, it.getDouble("offset").toFloat(), cuts(it), if (id in COUNTED) EARLY else 0f, if (limits.has(id)) ToyLine(toy, limits.getDouble(id).toFloat()) else null) }
            val t = j.getJSONArray("templates")
            return LookHeads(mu, star, v, u, j.getDouble("rest"), j.getDouble("lift"), j.getDouble("half"), known, List(t.length()) { t.getString(it) }, cuts(j.getJSONObject("sentence")))
        }

        private fun cuts(j: JSONObject): Cuts {
            fun n(k: String) = j.getDouble(k).toFloat()
            return Cuts(n("no"), n("doubt"), n("sure"), n("doubt2"), n("sure2"))
        }
    }
}
