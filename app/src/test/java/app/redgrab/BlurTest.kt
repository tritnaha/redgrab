package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BlurTest {
    private fun grey(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    private fun red(p: Int) = (p shr 16) and 0xFF

    /** The mean step between neighbours along the rows, between two columns: how much can be made out there. */
    private fun detail(px: IntArray, w: Int, h: Int, from: Int, to: Int): Double {
        var sum = 0L
        for (y in 0 until h) for (x in from until to - 1) sum += abs(red(px[y * w + x]) - red(px[y * w + x + 1]))
        return sum.toDouble() / (h * (to - from - 1))
    }

    @Test
    fun aBlurredPictureKeepsItsLightAndLosesItsLines() {
        val w = 160; val h = 24
        // Stripes four pixels wide, black and white: as sharp as a picture gets.
        val stripes = IntArray(w * h) { i -> grey(if ((i % w) / 4 % 2 == 0) 0 else 255) }
        // The blur a picture 48 pixels on its shorter side gets.
        val soft = Blur.gaussian(stripes, w, h, 48 * Blur.SHARE)
        // (Away from the sides, where the picture's last stripe is repeated outwards.)
        val before = detail(stripes, w, h, 40, 120); val after = detail(soft, w, h, 40, 120)
        assertTrue("stripes are still there: $before -> $after", after < before / 100)
        // As light as before.
        assertEquals(127.5, (40 until 120).map { red(soft[it]) }.average(), 3.0)
        assertTrue(soft.all { it ushr 24 == 0xFF })
    }

    @Test
    fun aPlainPictureStaysAsItIsAndTheSidesKeepTheirColour() {
        val w = 30; val h = 20
        val plain = IntArray(w * h) { 0xFF336699.toInt() }
        assertTrue(Blur.gaussian(plain, w, h, 5f).all { it == 0xFF336699.toInt() })
        // Left half dark, right half light: far from the middle each side keeps its own; the middle is in between.
        val halves = IntArray(w * h) { i -> grey(if (i % w < w / 2) 20 else 220) }
        val soft = Blur.gaussian(halves, w, h, 2f)
        assertEquals(20, red(soft[0]))
        assertEquals(220, red(soft[w - 1]))
        assertTrue(red(soft[w / 2]) in 100..160)
        // No blur asked for: the picture as it is.
        assertTrue(Blur.gaussian(halves, w, h, 0f).contentEquals(halves))
    }
}
