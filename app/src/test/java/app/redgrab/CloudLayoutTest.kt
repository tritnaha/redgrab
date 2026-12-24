package app.redgrab

import androidx.media3.common.C
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.time.Instant

/** What keeps the cloud's copies apart, how long each is kept, and playing an encrypted file from any place in it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class CloudLayoutTest {
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private val day = 86_400_000L
    private val start = Instant.parse("2026-12-24T12:00:00Z").toEpochMilli()

    @Test fun aChangedFileGetsAPlaceOfItsOwn() {
        val a = hex(sha(byteArrayOf(1))); val b = hex(sha(byteArrayOf(2)))
        for (p in listOf("abc.mp4", "abc_sd.mp4", "imported/My ~ clip.v2.jpg")) {
            assertNotEquals(CloudLayout.clip(p, a), CloudLayout.clip(p, b))
            assertEquals(CloudLayout.clip(p, a), CloudLayout.clip(p, a))
            assertEquals(p to a.take(12), CloudLayout.clipAt(CloudLayout.clip(p, a)))
            val gone = CloudLayout.deleted(CloudLayout.clip(p, a), start)
            assertEquals(CloudLayout.clip(p, a) to start, CloudLayout.deletedAt(gone)); assertNull(CloudLayout.clipAt(gone))
        }
        for (bad in listOf("../x.mp4", "a/b/c.mp4", "x.txt", ".mp4")) assertTrue(bad, runCatching { CloudLayout.clip(bad, a) }.isFailure)
        for (bad in listOf("clips/abc.mp4", "abc~${a.take(12)}.mp4", "clips/abc~xyz.mp4", "clips/../abc~${a.take(12)}.mp4")) assertNull(bad, CloudLayout.clipAt(bad))
        assertFalse(CloudLayout.gone(start, start + 29 * day)); assertTrue(CloudLayout.gone(start, start + 31 * day)); assertFalse(CloudLayout.gone(start + 400 * day, start))
    }

    @Test fun snapshotsAreNeverTheSameAndOldOnesGoOnlyAfterANewerOneIsChecked() {
        val one = CloudLayout.newPhone(); val two = CloudLayout.newPhone()
        assertNotEquals(one, two)
        assertNotEquals(CloudLayout.Snapshot(one, start).place, CloudLayout.Snapshot(two, start).place)
        assertNotEquals(CloudLayout.Snapshot(one, start).place, CloudLayout.Snapshot(one, start + 1000).place)
        assertEquals(CloudLayout.Snapshot(one, start), CloudLayout.snapshotAt(CloudLayout.Snapshot(one, start).place))
        for (bad in listOf("snapshots/x/2026-12-24 120000.zip", "snapshots/$one/latest.zip", "clips/$one/2026-12-24 120000.zip")) assertNull(bad, CloudLayout.snapshotAt(bad))

        // Three a day for 500 days, and another phone's.
        val mine = (0 until 1500).map { CloudLayout.Snapshot(one, start - it * day / 3) }
        val other = CloudLayout.Snapshot(two, start - 900 * day)
        val all = mine + other
        assertEquals(emptyList<Any>(), CloudLayout.mayGo(all, null))
        assertEquals(emptyList<Any>(), CloudLayout.mayGo(all, CloudLayout.Snapshot(one, start + 5000)))
        val go = CloudLayout.mayGo(all, mine[0]).toSet()
        assertFalse(other in go)
        assertTrue(mine.take(10).none { it in go })
        val left = mine.filter { it !in go }
        fun date(s: CloudLayout.Snapshot) = Instant.ofEpochMilli(s.at).toString().take(10)
        assertEquals(30, left.map(::date).distinct().take(30).size)
        assertTrue("a day in a row is missing", left.map(::date).distinct().take(30).zipWithNext().all { (a, b) -> Instant.parse(a + "T00:00:00Z").toEpochMilli() - Instant.parse(b + "T00:00:00Z").toEpochMilli() == day })
        assertEquals(12, left.map { date(it).take(7) }.distinct().size)
        // Clearing again takes nothing more.
        assertEquals(emptyList<Any>(), CloudLayout.mayGo(left, mine[0]))
        // The newest checked one is an old one: nothing as new as it goes.
        assertTrue(CloudLayout.mayGo(all, mine[700]).all { it.at < mine[700].at })
        // One every other month: all of the first twelve stay, however long ago.
        val rare = (0 until 12).map { CloudLayout.Snapshot(one, start - it * 61 * day) }
        assertEquals(emptyList<Any>(), CloudLayout.mayGo(rare, rare[0]))
    }

    @Test fun anEmptiedLibraryIsToldFromAChangedOne() {
        assertTrue(CloudLayout.looksEmptied(1240, 0)); assertTrue(CloudLayout.looksEmptied(1240, 3)); assertTrue(CloudLayout.looksEmptied(10, 0))
        assertFalse(CloudLayout.looksEmptied(1240, 1200)); assertFalse(CloudLayout.looksEmptied(1240, 620)); assertFalse(CloudLayout.looksEmptied(0, 0)); assertFalse(CloudLayout.looksEmptied(4, 0))
    }

    @Test fun anEncryptedFilePlaysFromAnyPlace() {
        val crypt = CloudCrypt.of(CloudCrypt.keys("test password"))
        for (size in listOf(200_003, 131_072, 10)) {
            val b = ByteArray(size).also { java.util.Random(size.toLong()).nextBytes(it) }
            val s = crypt.sealing(b.inputStream(), crypt.nonceFor(sha(b))).readBytes()
            val opens = ArrayList<Long>()
            val upstream = DataSource.Factory {
                val inner = ByteArrayDataSource(s)
                object : DataSource by inner { override fun open(spec: DataSpec): Long { opens += spec.position; return inner.open(spec) } }
            }
            val source = CryptSource.Factory(upstream, crypt).createDataSource()
            fun read(from: Long, length: Long = C.LENGTH_UNSET.toLong()): ByteArray {
                val said = source.open(DataSpec.Builder().setUri("redgrab-cloud:/files/a.mp4").setPosition(from).setLength(length).build())
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(7001)
                while (true) { val n = source.read(buf, 0, buf.size); if (n == C.RESULT_END_OF_INPUT) break; out.write(buf, 0, n) }
                source.close()
                assertEquals("length from $from of $size", out.size().toLong(), said)
                return out.toByteArray()
            }
            for (from in listOf(0L, 1L, 9L, 65_535L, 65_536L, 65_537L, 131_071L, 131_072L, 150_000L, 200_002L).filter { it < size })
                assertArrayEquals("from $from of $size", b.copyOfRange(from.toInt(), size), read(from))
            assertArrayEquals(b.copyOfRange(3, 8), read(3, 5))
            // A jump in a file that was opened before is one request, at the block it lies in.
            if (size > 150_000) { opens.clear(); read(150_000); assertEquals(listOf(32L + 2 * 65_552), opens) }
        }
    }
}
