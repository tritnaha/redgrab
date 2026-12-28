package app.redgrab

import org.json.JSONArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.GZIPInputStream

/** The expected numbers are those of the tokenizers package, written by export_assets.py. */
class BpeTest {
    private val file = File("src/main/assets/" + Bpe.ASSET)
    private val bpe = file.inputStream().use { Bpe.read(it) }
    private fun plain(vararg ids: Long) = longArrayOf(Bpe.START.toLong(), *ids, Bpe.END.toLong())

    @Test
    fun everySentenceGetsTheNumbersTheModelWasTaught() {
        val all = JSONArray(File("src/test/resources/look/tokens.json").readText()); assertTrue(all.length() >= 40)
        for (i in 0 until all.length()) {
            val o = all.getJSONObject(i); val ids = o.getJSONArray("ids")
            assertArrayEquals(o.getString("text"), LongArray(ids.length()) { ids.getLong(it) }, bpe.ids(o.getString("text")))
        }
    }

    @Test
    fun aLongTextIsCutOffAndStillEnds() {
        for (t in listOf("word ".repeat(500), "x".repeat(20_000), "🙂".repeat(3_000))) bpe.ids(t).let { assertEquals(Bpe.MOST, it.size); assertEquals(Bpe.END.toLong(), it.last()); assertEquals(1, it.count { n -> n == Bpe.END.toLong() }) }
    }

    @Test
    fun theModelsOwnMarksAreJustSignsWhenTyped() {
        assertEquals(1, bpe.ids("a <|endoftext|> b").count { it == Bpe.END.toLong() })
        assertEquals(1, bpe.ids("<|startoftext|>").count { it == Bpe.START.toLong() })
    }

    @Test
    fun halfACharacterDoesNotStopIt() {
        assertArrayEquals(bpe.ids("a ? b"), bpe.ids("a \ud83d b"))
        assertArrayEquals(plain(), bpe.ids(" \n\u00a0"))
    }

    @Test
    fun theListMayComeUnpackedAndABrokenOneIsRefused() {
        val text = GZIPInputStream(file.inputStream()).use { it.readBytes() }
        assertArrayEquals(bpe.ids("a photo of a dog"), Bpe.read(ByteArrayInputStream(text)).ids("a photo of a dog"))
        assertThrows(IllegalArgumentException::class.java) { Bpe.read(ByteArrayInputStream("#version: 0.2\ni n\nt h\n".toByteArray())) }
    }
}
