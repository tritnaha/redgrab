package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueTest {
    @Test
    fun aClipIsInTheQueueOnceHoweverOftenItWasAskedFor() {
        // A run that stopped left "abc HD" behind; the same clip asked for again comes as a plain id.
        assertEquals(listOf("abc HD", "def"), QueueLines.merge(listOf("abc HD", "abc", "def", "def")))
        assertEquals(listOf("new", "abc SD"), QueueLines.merge(listOf("abc", "new", "abc SD", "")))
        // Two qualities of one clip, each asked for by itself, both stay.
        assertEquals(listOf("abc HD", "abc SD"), QueueLines.merge(listOf("abc HD", "abc SD", "abc HD")))
        assertEquals(emptyList<String>(), QueueLines.merge(emptyList()))
        assertEquals("abc", QueueLines.id("abc HD"))
        assertEquals("abc", QueueLines.id("abc"))
    }
}
