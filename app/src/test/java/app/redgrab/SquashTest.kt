package app.redgrab

import org.json.JSONArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs

/** The expected pixels are Pillow's own, written by export_assets.py for the same made-up pictures. */
class SquashTest {
    private val dir = File("src/test/resources/look")

    /** The made-up picture of export_assets.py: slopes, fine noise and hard edges. The see-through part must not matter. */
    private fun picture(w: Int, h: Int) = IntArray(w * h) {
        val x = it % w; val y = it / w; val n = (x * 7919L + y * 104729L) % 65521
        val r = (x * 7 + y * 3) % 256; val g = (n * n % 65521 % 256).toInt(); val b = (x / 13 + y / 9) % 2 * 255
        (it % 251 shl 24) or (r shl 16) or (g shl 8) or b
    }

    @Test
    fun everyShapeComesOutAsPillowMakesIt() {
        val shapes = JSONArray(File(dir, "squash.json").readText()); val part = File(dir, "squash.bin").readBytes(); var at = 0; val off = ArrayList<String>()
        for (i in 0 until shapes.length()) {
            val s = shapes.getJSONObject(i); val w = s.getInt("w"); val h = s.getInt("h"); val out = Squash.squeeze(picture(w, h), w, h)
            assertEquals(224 * 224, out.size)
            var most = 0
            for (y in 0 until 224 step 8) for (x in 0 until 224 step 8) for (c in 16 downTo 0 step 8)
                most = maxOf(most, abs((out[y * 224 + x] shr c and 255) - (part[at++].toInt() and 255)))
            assertTrue("$w x $h is off by $most", most <= 1)
            val bytes = ByteArray(out.size * 3) { (out[it / 3] shr (16 - 8 * (it % 3))).toByte() }
            if (MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } != s.getString("sha256")) off += "$w x $h"
        }
        assertEquals(part.size, at)
        assertTrue(shapes.length() >= 10)
        assertEquals("every pixel the same", emptyList<String>(), off)
    }

    @Test
    fun theModelGetsRedThenGreenThenBlue() {
        val s = JSONArray(File(dir, "squash.json").readText()).getJSONObject(0); val w = s.getInt("w"); val h = s.getInt("h")
        val out = Squash.toInput(picture(w, h), w, h); assertEquals(3 * 224 * 224, out.size)
        val want = ByteBuffer.wrap(File(dir, "input.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        for (c in 0..2) for (y in 0 until 224 step 8) for (x in 0 until 224 step 8) assertEquals(want.get(), out[c * 224 * 224 + y * 224 + x], 1e-6f)
        assertEquals(0, want.remaining())
    }

    @Test
    fun oneColourStaysThatColour() {
        assertArrayEquals(IntArray(224 * 224) { 0x3264c8 }, Squash.squeeze(IntArray(70 * 501) { 0xff3264c8.toInt() }, 70, 501))
    }

    @Test
    fun aPictureThatIsNoneIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { Squash.toInput(IntArray(0), 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { Squash.toInput(IntArray(99), 10, 10) }
        assertThrows(IllegalArgumentException::class.java) { Squash.toInput(IntArray(4), 65536, 65536) }
    }
}
