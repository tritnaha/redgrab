package app.redgrab

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt

/** The blur a picture gets where it mustn't be recognised, worked out on the pixels themselves (no screen needed). */
object Blur {
    /**
     * How far the blur spreads, as a share of the picture's shorter side: what a tile gets in SFW mode
     * (28 dp on a tile about 135 dp wide; the system spreads that over 0.577 × 28 dp).
     */
    const val SHARE = 0.12f

    /** [px] ([w] × [h], ARGB) blurred with a Gaussian that spreads over [sigma] pixels. The edges repeat; the result is opaque. */
    fun gaussian(px: IntArray, w: Int, h: Int, sigma: Float): IntArray {
        require(w > 0 && h > 0 && px.size == w * h) { "not a $w × $h picture" }
        if (sigma <= 0f) return IntArray(px.size) { px[it] or (0xFF shl 24) }
        val r = ceil(sigma * 3.0).toInt().coerceAtLeast(1)
        val k = FloatArray(2 * r + 1) { i -> exp(-((i - r) * (i - r)) / (2.0 * sigma * sigma)).toFloat() }
        val sum = k.sum()
        for (i in k.indices) k[i] /= sum
        val tmp = FloatArray(px.size)
        // Red, green and blue each by themselves: across, then down.
        val channels = Array(3) { c -> FloatArray(px.size) { i -> ((px[i] shr (16 - 8 * c)) and 0xFF).toFloat() } }
        for (ch in channels) {
            for (y in 0 until h) for (x in 0 until w) {
                var s = 0f
                for (i in -r..r) s += k[i + r] * ch[y * w + (x + i).coerceIn(0, w - 1)]
                tmp[y * w + x] = s
            }
            for (y in 0 until h) for (x in 0 until w) {
                var s = 0f
                for (i in -r..r) s += k[i + r] * tmp[(y + i).coerceIn(0, h - 1) * w + x]
                ch[y * w + x] = s
            }
        }
        fun at(c: Int, i: Int) = channels[c][i].roundToInt().coerceIn(0, 255)
        return IntArray(px.size) { i -> (0xFF shl 24) or (at(0, i) shl 16) or (at(1, i) shl 8) or at(2, i) }
    }
}
