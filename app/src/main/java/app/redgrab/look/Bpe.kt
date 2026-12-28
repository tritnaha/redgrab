package app.redgrab

import java.io.BufferedInputStream
import java.io.InputStream
import java.text.Normalizer
import java.util.zip.GZIPInputStream

/**
 * Turns a sentence into the numbers the picture model reads, as CLIP's own tokenizer does. The text is taken apart by hand, not
 * with a regular expression: Android's and the computer's differ in what counts as a space, and the tests run on the computer.
 * The model's two marks typed as text ("<|endoftext|>") are plain characters here, so a description can't end itself early.
 */
class Bpe private constructor(private val merges: LongArray) {
    /** At most [MOST] numbers, [START] and [END] included; a longer text is cut off. */
    fun ids(text: String): LongArray {
        val s = lower(Normalizer.normalize(text, Normalizer.Form.NFC)); val out = ArrayList<Int>().apply { add(START) }
        var i = 0
        while (i < s.length && out.size < MOST) {
            val to = pieceEnd(s, i)
            if (to < 0) i += Character.charCount(s.codePointAt(i)) else { join(s.substring(i, to), out); i = to }
        }
        val n = minOf(out.size, MOST - 1)
        return LongArray(n + 1) { if (it < n) out[it].toLong() else END.toLong() }
    }

    /** Where the piece that begins at [i] ends: a short form ('s, 'll), letters, one digit, or other signs. -1 for a space. */
    private fun pieceEnd(s: String, i: Int): Int {
        SHORT.firstOrNull { s.startsWith(it, i) }?.let { return i + it.length }
        val kind = kind(s.codePointAt(i)); if (kind == SPACE) return -1
        var to = i
        do to += Character.charCount(s.codePointAt(to)) while (kind != NUMBER && to < s.length && kind(s.codePointAt(to)) == kind)
        return to
    }

    /** Joins the bytes of a piece two by two, the most common pair first, until no known pair is left. */
    private fun join(piece: String, out: MutableList<Int>) {
        val b = piece.toByteArray(); val p = IntArray(b.size) { PLACE[b[it].toInt() and 255] }; var n = p.size
        p[n - 1] += 256 // the last one of a word has a number of its own
        while (n > 1) {
            var best = NONE; for (i in 0 until n - 1) best = minOf(best, rank(p[i], p[i + 1]))
            if (best == NONE) break
            var from = 0; var to = 0
            while (from < n) if (from + 1 < n && rank(p[from], p[from + 1]) == best) { p[to++] = FIRST_PAIR + best; from += 2 } else p[to++] = p[from++]
            n = to
        }
        for (i in 0 until n) out += p[i]
    }

    /** The place of a pair in the list of merges, [NONE] when it isn't in it. */
    private fun rank(a: Int, b: Int): Int {
        val key = pair(a, b); val i = merges.binarySearch(key shl 16).let { if (it < 0) -it - 1 else it }
        return if (i < merges.size && merges[i] ushr 16 == key) (merges[i] and 0xffff).toInt() else NONE
    }

    companion object {
        const val START = 49406
        const val END = 49407
        const val MOST = 77
        /** The list of merges among the app's assets. The Android tools unpack it while building: on the phone it is there without the ".gz". */
        const val ASSET = "look/merges.txt.gz"
        private const val FIRST_PAIR = 512
        private const val NONE = Int.MAX_VALUE
        private const val SPACE = 0
        private const val LETTER = 1
        private const val NUMBER = 2
        private const val SIGN = 3
        private val SHORT = listOf("'s", "'t", "'re", "'ve", "'m", "'ll", "'d")

        /** The bytes in the model's order: those that are a visible character first, then the others. */
        private val ORDER = ((33..126) + (161..172) + (174..255)).let { seen -> seen + (0..255).filter { it !in seen } }
        private val PLACE = IntArray(256).also { for ((i, b) in ORDER.withIndex()) it[b] = i }

        private fun pair(a: Int, b: Int) = (a.toLong() shl 16) or b.toLong()

        /** Reads the list of merges, packed or not (see [ASSET]). */
        fun read(list: InputStream): Bpe {
            val raw = BufferedInputStream(list).apply { mark(2) }; val packed = raw.read() == 0x1f && raw.read() == 0x8b; raw.reset()
            val number = HashMap<String, Int>(100_000)
            for ((i, b) in ORDER.withIndex()) { val c = (if (i < 188) b else 256 + i - 188).toChar().toString(); number[c] = i; number["$c</w>"] = i + 256 }
            val merges = (if (packed) GZIPInputStream(raw) else raw).bufferedReader().useLines { lines ->
                lines.filter { it.isNotEmpty() && !it.startsWith("#version") }.mapIndexed { i, l ->
                    val (a, b) = l.split(' '); number[a + b] = FIRST_PAIR + i
                    (pair(number.getValue(a), number.getValue(b)) shl 16) or i.toLong()
                }.toList()
            }
            require(FIRST_PAIR + merges.size == START) { "${merges.size} merges" }
            return Bpe(merges.toLongArray().apply { sort() })
        }

        private fun kind(c: Int) = when (Character.getType(c).toByte()) {
            Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> SPACE
            Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> NUMBER
            else -> if (c in 9..13 || c == 0x85) SPACE else if (Character.isLetter(c)) LETTER else SIGN
        }

        /** Letter by letter, as the tokenizer does it: a whole-word rule (the Greek final s) would give other numbers. */
        private fun lower(s: String) = buildString(s.length) {
            var i = 0
            while (i < s.length) { val c = s.codePointAt(i); if (c == 0x130) append("i\u0307") else appendCodePoint(Character.toLowerCase(c)); i += Character.charCount(c) }
        }
    }
}
