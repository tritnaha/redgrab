package app.redgrab

import kotlin.math.abs
import kotlin.math.ceil

/**
 * Makes a picture ready for the picture model: the whole of it squeezed to a square of [SIDE] pixels, then the model's own scale.
 * The model was measured on pictures made smaller by Pillow (bicubic, every pixel of the original counted). Android's own
 * scaling skips pixels and gives other scores, so Pillow's sums are done here the way it does them, whole numbers included.
 */
object Squash {
    const val SIDE = 224
    /** Pillow counts in whole numbers of 1/2^22. */
    private const val BITS = 22
    private val MEAN = floatArrayOf(.48145466f, .4578275f, .40821073f)
    private val STD = floatArrayOf(.26862954f, .26130258f, .27577711f)
    /** What each of the 256 values of a colour becomes, for red, green and blue. */
    private val scaled = Array(3) { c -> FloatArray(256) { (it / 255f - MEAN[c]) / STD[c] } }

    /** The picture ([pixels] row by row, 0xAARRGGBB, see-through ignored) as the model takes it: all of red, then green, then blue. */
    fun toInput(pixels: IntArray, w: Int, h: Int): FloatArray {
        val small = squeeze(pixels, w, h); val n = small.size; val out = FloatArray(3 * n)
        for (i in 0 until n) for (c in 0..2) out[c * n + i] = scaled[c][small[i] shr (16 - 8 * c) and 255]
        return out
    }

    /**
     * The picture as [SIDE] by [SIDE] pixels, 0xRRGGBB. First each row is made shorter, then each column, rounded in between; a tall
     * picture (480 x 854, but not 1080 x 1920) goes the other way round, as in Pillow 13. At hard edges the order shows.
     */
    fun squeeze(pixels: IntArray, w: Int, h: Int): IntArray {
        require(w > 0 && h > 0 && pixels.size >= w.toLong() * h) { "A picture of $w x $h with ${pixels.size} pixels" }
        val across = Shares(w); val down = Shares(h); val out = IntArray(SIDE * SIDE)
        if (h > SIDE && h - SIDE > 2 * (w - SIDE)) {
            val part = IntArray(w * SIDE); pass(pixels, w, 1, part, w, 1, w, down); pass(part, 1, w, out, 1, SIDE, SIDE, across)
        } else {
            val part = IntArray(SIDE * h); pass(pixels, 1, w, part, 1, SIDE, h, across); pass(part, SIDE, 1, out, SIDE, 1, SIDE, down)
        }
        return out
    }

    /** One direction, line by line: [step] leads to the next pixel of a line and [line] to the next line in [from], [oStep] and [oLine] in [to]. */
    private fun pass(from: IntArray, step: Int, line: Int, to: IntArray, oStep: Int, oLine: Int, lines: Int, s: Shares) {
        for (l in 0 until lines) for (o in 0 until SIDE) {
            var r = HALF; var g = HALF; var b = HALF
            var at = l * line + s.first[o] * step; var k = o * s.most
            repeat(s.count[o]) {
                val p = from[at]; val f = s.share[k++]
                r += (p shr 16 and 255) * f; g += (p shr 8 and 255) * f; b += (p and 255) * f; at += step
            }
            to[l * oLine + o * oStep] = (eight(r) shl 16) or (eight(g) shl 8) or eight(b)
        }
    }

    private const val HALF = 1 shl (BITS - 1)
    /** Bicubic overshoots at hard edges, hence the limits. */
    private fun eight(sum: Int) = (sum shr BITS).coerceIn(0, 255)

    /** For each of the [SIDE] new pixels: which of the [size] old ones it is made of, and how much of each. */
    private class Shares(size: Int) {
        private val scale = size.toDouble() / SIDE
        /** Making smaller widens the curve, so that no pixel is left out; making larger doesn't narrow it. */
        private val wide = maxOf(scale, 1.0)
        val most = ceil(2 * wide).toInt() * 2 + 1
        val first = IntArray(SIDE); val count = IntArray(SIDE); val share = IntArray(SIDE * most)

        init {
            val w = DoubleArray(most)
            for (o in 0 until SIDE) {
                val mid = (o + .5) * scale; val a = (mid - 2 * wide + .5).toInt().coerceAtLeast(0); val n = (mid + 2 * wide + .5).toInt().coerceAtMost(size) - a
                var sum = 0.0
                for (i in 0 until n) { w[i] = curve((i + a - mid + .5) * (1 / wide)); sum += w[i] }
                first[o] = a; count[o] = n
                for (i in 0 until n) { val v = (if (sum != 0.0) w[i] * (1 / sum) else w[i]) * (1 shl BITS); share[o * most + i] = (if (v < 0) v - .5 else v + .5).toInt() }
            }
        }

        private fun curve(at: Double): Double {
            val x = abs(at)
            return if (x < 1) (1.5 * x - 2.5) * x * x + 1 else if (x < 2) (((x - 5) * x + 8) * x - 4) * -.5 else 0.0
        }
    }
}
