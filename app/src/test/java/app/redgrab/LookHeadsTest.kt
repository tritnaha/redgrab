package app.redgrab

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * The expected scores are worked out by export_assets.py with whole matrices, from the numbers the app carries. Cut-offs are read
 * from the app's file, never written here: they are measured anew whenever the lines are trained again.
 */
class LookHeadsTest {
    private val assets = File("src/main/assets"); private val numbers = File(assets, LookHeads.NUMBERS).readBytes(); private val about = File(assets, LookHeads.ABOUT).readText()
    private val heads = LookHeads.read(numbers, about)
    private val said = JSONObject(File("src/test/resources/look/scores.json").readText())
    private val vectors = File("src/test/resources/look/scores.bin").readBytes().let { b ->
        val f = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); List(said.getInt("vectors")) { FloatArray(heads.size).also { f.get(it) } }
    }
    private val pictures = vectors.take(said.getInt("pictures"))
    private fun JSONArray.pick() = List(length()) { vectors[getInt(it)] }
    private fun cases() = said.getJSONArray("cases").let { a -> List(a.length()) { a.getJSONObject(it) } }
    private fun start(o: JSONObject) = if (o.has("concept")) heads.trained(o.getString("concept"))!! else heads.described(o.getJSONArray("said").pick())!!

    @Test
    fun theScoresAreThoseOfTheFormulas() {
        for (o in cases()) {
            val line = start(o).let { s -> o.getJSONArray("disliked").pick().let { if (it.isEmpty()) s else heads.learned(s, it) } }
            val want = o.getJSONArray("scores"); assertEquals(pictures.size, want.length())
            for ((i, p) in pictures.withIndex()) assertEquals("${o.getString("case")}, picture $i", want.getDouble(i).toFloat(), line.score(p), 1e-3f)
        }
        assertEquals(setOf("start", "sentence", "learned", "the same clip twice"), cases().map { it.getString("case") }.toSet())
    }

    /** Lines trained on one model say nothing about another one's pictures: with the wrong file every clip was a sure match. */
    @Test
    fun theLinesWereTrainedOnThePictureHalfThatIsFetched() {
        assertEquals(LookHalf.Picture.sha256, JSONObject(File("src/main/assets/${LookHeads.ABOUT}").readText()).getString("picture"))
    }

    @Test
    fun theFourThatMatterHaveALineAndEveryLineHasCutOffsInOrder() {
        assertTrue(heads.concepts.containsAll(listOf("black man", "black woman", "interracial", "men only")))
        assertNull(heads.trained("a red car"))
        for (c in heads.concepts.map { heads.trained(it)!!.cuts } + heads.described(vectors.take(4))!!.cuts) assertTrue("$c", c.no <= c.doubt && c.doubt <= c.sure && c.doubt2 <= c.sure2)
    }

    /** With other numbers in the file than the ones that are there now, so that no two of them happen to be the same. */
    @Test
    fun everyKindGetsItsOwnCutOffsAndKeepsThemWhenItLearns() {
        val j = JSONObject(about); val kinds = j.getJSONArray("heads")
        fun mark(o: JSONObject, n: Int) = listOf("no", "doubt", "sure", "doubt2", "sure2").forEachIndexed { i, k -> o.put(k, 10 * n + i) }
        fun want(n: Int) = Cuts(no = 10f * n, doubt = 10f * n + 1, sure = 10f * n + 2, doubt2 = 10f * n + 3, sure2 = 10f * n + 4)
        mark(j.getJSONObject("sentence"), 0); for (i in 0 until kinds.length()) mark(kinds.getJSONObject(i), i + 1)
        val h = LookHeads.read(numbers, j.toString())
        val lines = (0 until kinds.length()).associate { i -> i + 1 to h.trained(kinds.getJSONObject(i).getString("id"))!! } + (0 to h.described(vectors.take(4))!!)
        for ((n, line) in lines) { assertEquals(want(n), line.cuts); assertEquals(want(n), h.learned(line, vectors.takeLast(2)).cuts) }
    }

    @Test
    fun theKindsAreCalledWhatTheWordsCallThem() {
        for (c in heads.concepts) assertEquals(c, DislikeWords.read(c).single().concept)
    }

    /** Without its answers, or with some of them, there would be a line all the same, and it would take clips out at random. */
    @Test
    fun aSentenceThatWasNotAnsweredMakesNoLine() {
        val some = vectors.take(3); assertNotNull(heads.described(vectors.take(4)))
        for (said in listOf(emptyList(), some, some + FloatArray(heads.size), some + FloatArray(3), some + FloatArray(heads.size) { Float.NaN })) assertNull(heads.described(said))
    }

    @Test
    fun theTemplatesTakeTheWordsAsTheyAre() {
        val s = heads.sentences("red {} \$1 cars"); assertEquals(4, s.size)
        assertTrue(s.all { "red {} \$1 cars" in it }); assertTrue("red {} \$1 cars" in s)
    }

    @Test
    fun aDislikedClipCountsMore() {
        val s = heads.described(vectors.take(4))!!; val clip = vectors.last()
        assertTrue(heads.learned(s, listOf(clip)).score(clip) > s.score(clip))
    }

    /** A toy of that colour is what two of the kinds were taken in by: the line for it clears what they have against a clip, the sure ones too, and nothing else. */
    @Test
    fun aToyIsNotTakenForAMan() {
        val j = JSONObject(about).getJSONObject("toy"); val limits = j.getJSONObject("limits"); val on = limits.keys().asSequence().toSet(); assertEquals(setOf("black man", "interracial"), on)
        val n = heads.size; val toy = ByteBuffer.wrap(numbers).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { f -> f.position(f.capacity() - n); FloatArray(n).also { f.get(it) } }
        val line = LookLine(toy, j.getDouble("offset").toFloat(), Cuts(0f, 0f, 0f, 0f, 0f))
        // A picture that scores [z] for the kind and [t] for the toy, by the two lines alone.
        fun seen(k: LookLine, z: Float, t: Float): FloatArray {
            fun dot(a: FloatArray, b: FloatArray) = a.indices.sumOf { a[it].toDouble() * b[it] }
            val aa = dot(k.w, k.w); val ab = dot(k.w, toy); val bb = dot(toy, toy); val x = (z + k.offset).toDouble(); val y = (t + line.offset).toDouble(); val d = aa * bb - ab * ab
            return FloatArray(n) { ((x * bb - y * ab) / d * k.w[it] + (y * aa - x * ab) / d * toy[it]).toFloat() }
        }
        for (c in heads.concepts) {
            val k = heads.trained(c)!!; val sure = k.cuts.sure + .2f; val some = (k.cuts.no + k.cuts.sure) / 2; val doubt = (k.cuts.doubt2 + k.cuts.sure2) / 2; val cleared = c in on; val limit = if (cleared) limits.getDouble(c).toFloat() else 0f
            seen(k, sure, limit + .3f).let { assertEquals(sure, k.score(it), 1e-3f); assertEquals(limit + .3f, line.score(it), 1e-3f) }
            fun says(want: Verdict, z: Float, t: Float, film: List<FloatArray>?) = assertEquals("$c, $z, toy $t", want, k.judge(seen(k, z, t), film))
            // By the picture alone, and with the video: on average over all that was looked at.
            says(if (cleared) Verdict.NO else Verdict.SURE, sure, limit + .1f, null); says(Verdict.SURE, sure, limit - .1f, null)
            if (k.cuts.doubt2 < k.cuts.sure2) { says(if (cleared) Verdict.NO else Verdict.DOUBT, doubt, limit + .1f, listOf(seen(k, doubt, limit + .1f))); says(Verdict.DOUBT, doubt, limit - .1f, listOf(seen(k, doubt, limit - .1f))) }
            says(Verdict.SURE, some, limit - 1f, List(3) { seen(k, k.cuts.sure2 + 1, limit + .2f) }); says(if (cleared) Verdict.NO else Verdict.SURE, some, limit - .1f, List(3) { seen(k, k.cuts.sure2 + 1, limit + .2f) })
            // One that isn't settled stays so: the video may still tell.
            says(Verdict.LOOK_AGAIN, some, limit + 1f, null); says(Verdict.NO, k.cuts.no - .1f, limit + 1f, null)
        }
    }

    @Test
    fun nothingToLearnFromLeavesTheLineAsItIs() {
        val s = heads.described(vectors.take(4))!!
        assertSame(s, heads.learned(s, emptyList()))
        assertSame(s, heads.learned(s, listOf(FloatArray(heads.size), FloatArray(3), FloatArray(heads.size) { Float.NaN })))
    }

    @Test
    fun examplesKeptInEightBitsTeachTheSame() {
        val s = heads.described(vectors.take(4))!!; val good = vectors.takeLast(9)
        val kept = good.map { v -> val top = v.maxOf { abs(it) }; FloatArray(v.size) { (v[it] / top * 127).roundToInt().toFloat() } }
        val a = heads.learned(s, good); val b = heads.learned(s, kept)
        for (p in pictures) assertEquals(a.score(p), b.score(p), .1f)
    }

    @Test
    fun learningIsQuickEnoughToRedoEachTime() {
        val s = heads.described(vectors.take(4))!!; val good = List(100) { vectors[it % vectors.size] }
        val t = System.nanoTime(); repeat(100) { heads.learned(s, good) }; val ms = (System.nanoTime() - t) / 1e8
        println("learning from 100 examples: %.2f ms".format(ms)); assertTrue("$ms ms", ms < 50)
    }

    @Test
    fun aFileThatIsNotWholeIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { LookHeads.read(numbers.copyOf(numbers.size - 4), about) }
        assertThrows(IllegalArgumentException::class.java) { heads.trained("men only")!!.score(FloatArray(3)) }
    }

    private val cuts = Cuts(no = 1f, doubt = 1.5f, sure = 2.5f, doubt2 = 1.6f, sure2 = 2.2f)

    @Test
    fun theStillPictureDecidesWhenItIsClear() {
        assertEquals(Verdict.SURE, cuts.judge(2.5f, null)); assertEquals(Verdict.NO, cuts.judge(.99f, null))
        assertEquals(Verdict.LOOK_AGAIN, cuts.judge(1f, null)); assertEquals(Verdict.LOOK_AGAIN, cuts.judge(2.49f, null))
        // What the video says afterwards doesn't change a clear answer.
        assertEquals(Verdict.SURE, cuts.judge(2.5f, listOf(-3f, -3f, -3f))); assertEquals(Verdict.NO, cuts.judge(.99f, listOf(9f, 9f, 9f)))
        assertEquals(Verdict.NO, cuts.judge(Float.NaN, null))
    }

    @Test
    fun theSecondLookGoesByTheTwoHighest() {
        assertEquals(Verdict.SURE, cuts.judge(2f, listOf(-1f, 2.5f, 0f)))       // 2.25
        assertEquals(Verdict.SURE, cuts.judge(1f, listOf(2.2f, 2.2f, 0f)))      // the still isn't one of the two
        assertEquals(Verdict.DOUBT, cuts.judge(1.2f, listOf(2.1f)))             // 1.65
        assertEquals(Verdict.DOUBT, cuts.judge(2.4f, listOf(1f, .5f, -1f)))     // 1.7
        assertEquals(Verdict.NO, cuts.judge(1.9f, listOf(1f, .5f, -1f)))        // 1.45, though the still alone was above doubt
        assertEquals(Verdict.DOUBT, cuts.judge(1.6f, listOf(Float.NaN, 1.7f)))
        // Its own two borders, not those of the still picture.
        val c = Cuts(no = 0f, doubt = 1f, sure = 4f, doubt2 = 2f, sure2 = 3f)
        assertEquals(Verdict.NO, c.judge(1.5f, listOf(2.25f))); assertEquals(Verdict.DOUBT, c.judge(1.5f, listOf(2.5f)))
        assertEquals(Verdict.DOUBT, c.judge(2.5f, listOf(3.25f))); assertEquals(Verdict.SURE, c.judge(2.5f, listOf(3.5f)))
    }

    @Test
    fun moreMomentsAreForWhatTheyCanStillChange() {
        fun settled(z: Float, vararg m: Float, early: Float = .2f) = cuts.settled(z, m.toList(), early)
        assertTrue(settled(2.5f)); assertTrue(settled(.99f)); assertTrue(settled(Float.NaN)) // the still picture did it
        assertFalse(settled(2f)); assertFalse(settled(2f, Float.NaN)); assertFalse(settled(2f, 2f)); assertTrue(settled(2f, 2.4f)) // 2.2: sure
        assertTrue(settled(1.2f, 1.3f)); assertFalse(settled(1.2f, 1.4f)); assertTrue(settled(1.2f, 1.3f, .1f)) // below 1.3, a fifth of the way up
        assertFalse(settled(1.2f, 1f, early = 0f)); assertTrue(settled(1.2f, .7f, early = 0f)) // below "no"
        // Never where it is blurred by now, however wide the borders of the still picture are.
        assertFalse(Cuts(0f, 1f, 10f, 1f, 9f).settled(1.1f, listOf(1f), .2f)); assertTrue(Cuts(0f, 1f, 10f, 1f, 9f).settled(1.1f, listOf(.8f), .2f))
        // Sure is sure, whatever comes after. And what isn't stopped is judged as ever.
        val r = Random(3)
        repeat(20_000) {
            val z = 3f * r.nextFloat(); val all = List(3) { 4f * r.nextFloat() - 1 }; val end = cuts.judge(z, all)
            for (n in 1..3) { val m = all.take(n); if (cuts.judge(z, m) == Verdict.SURE) assertEquals(Verdict.SURE, end); if (cuts.settled(z, m, .2f)) assertTrue(cuts.judge(z, m) != Verdict.DOUBT) }
        }
        // The four that were counted go further than any other line; one that has learned is another line.
        fun early(l: LookLine): Boolean { val k = l.cuts; val at = k.no + .1f * (k.sure - k.no); val long = l.w.sumOf { it.toDouble() * it }; val x = FloatArray(l.w.size) { ((at + l.offset) / long * l.w[it]).toFloat() }; return l.settled(x, listOf(x)) }
        for (k in heads.concepts) assertEquals(k, k in setOf("black man", "black woman", "interracial", "men only"), early(heads.trained(k)!!))
        val men = heads.trained("black man")!!; assertFalse(early(heads.learned(men, listOf(FloatArray(512) { if (it == 7) 1f else 0f }))))
    }

    @Test
    fun withoutAMomentTheStillPictureCanOnlyLeaveADoubt() {
        assertEquals(Verdict.DOUBT, cuts.judge(2.49f, emptyList())); assertEquals(Verdict.DOUBT, cuts.judge(1.5f, emptyList()))
        assertEquals(Verdict.NO, cuts.judge(1.49f, emptyList())); assertEquals(Verdict.DOUBT, cuts.judge(1.5f, listOf(Float.NaN)))
    }

    @Test
    fun aPictureIsJudgedInOneGo() {
        val line = LookLine(floatArrayOf(2f, 0f), .5f, cuts); fun seen(z: Float) = floatArrayOf((z + .5f) / 2, 9f)
        assertEquals(1.25f, line.score(seen(1.25f)), 1e-6f)
        assertEquals(Verdict.SURE, line.judge(seen(3f), null)); assertEquals(Verdict.LOOK_AGAIN, line.judge(seen(2f), null)); assertEquals(Verdict.DOUBT, line.judge(seen(2f), emptyList()))
        assertEquals(Verdict.SURE, line.judge(seen(2f), listOf(seen(-3f), seen(0f), seen(3f)))); assertEquals(Verdict.NO, line.judge(seen(2f), listOf(seen(-3f), seen(0f), seen(1f))))
        assertEquals(Verdict.NO, line.judge(seen(2f), listOf(seen(-3f)))) // a moment that says no isn't the same as no moment
    }
}
