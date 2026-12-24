package app.redgrab

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** The cloud's encryption against rclone's: files and names rclone 1.60 made, and (with RCLONE set to a folder) rclone itself in both directions. */
class CloudCryptTest {
    private val password = "test password"
    private val crypt = CloudCrypt.of(CloudCrypt.keys(password))
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun sealed(b: ByteArray) = crypt.sealing(b.inputStream(), crypt.nonceFor(sha(b))).readBytes()

    @Test fun thePiecesGiveWhatTheirStandardsSay() {
        // RFC 7914, section 12.
        assertEquals("fdbabe1c9d3472007856e7190d01e9fe7c6ad7cbc8237830e77376634b3731622eaf30d92e22a3886ff109279d9830dac727afb94a83ee6d8360cbdfa2cc0640",
            hex(CloudCrypt.scrypt("password".toByteArray(), "NaCl".toByteArray(), 1024, 8, 16, 64)))
        // RFC 8439, section 2.5.2.
        val key = "85d6be7857556d337f4452fe42d506a80103808afb0db2fd4abff6af4149f51b".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val text = "Cryptographic Forum Research Group".toByteArray()
        assertEquals("a8061dc1305136c6c22b8baf0c0127a9", hex(CloudCrypt.poly1305(key, text, 0, text.size)))
    }

    @Test fun whatRcloneMadeOpens() {
        val made = mapOf(
            "q3n653nvofljtg9s1duvafcco8/r7mai9qut80t7hlf1fssf8ssgca89asfjd13cctd538kl8jgugc0" to "UkNMT05FAACZPWkUKvmxIT5FL8pXWfYkj9I9/Zi1VSWf44w1VyXr4z/ODEYk2YRlJPs4Zo0=",
            "j40fb6hhgki6ldim7fb7r8jsdg" to "UkNMT05FAAADGjj1Q9NSC+qjJlRBWwANT6TiXr0o0Ls=",
            "fab8jb0vgdu7jahdgc9ju6odrk" to "UkNMT05FAACeB9Y8tM96CXWoHqwaRTiMlyE4RsPXqOmGGvX2ITV0IpwwAfMtxVNPLw==",
        )
        val plain = mapOf("empty.mp4" to "", "one.mp4" to "a", "imported/Holiday 2026 ø.jpg" to "hello")
        assertEquals(plain.keys, made.keys.map { crypt.openPath(it) }.toSet())
        for ((name, data) in made) {
            val path = crypt.openPath(name)!!
            assertEquals(name, crypt.sealPath(path))
            assertEquals(plain[path], String(crypt.opening(java.util.Base64.getDecoder().decode(data).inputStream()).readBytes()))
        }
    }

    @Test fun everySizeComesBackAndHasTheSizeItShould() {
        for (n in listOf(0, 1, 15, 16, 17, 31, 32, 33, 63, 64, 65, 1000, 65535, 65536, 65537, 131072, 200_003)) {
            val b = ByteArray(n) { (it * 31 + it / 251).toByte() }
            val s = sealed(b)
            assertEquals(CloudCrypt.sealedSize(n.toLong()), s.size.toLong()); assertEquals(n.toLong(), CloudCrypt.openSize(s.size.toLong()))
            assertArrayEquals("$n bytes", b, crypt.opening(s.inputStream()).readBytes())
            assertArrayEquals("the same file gives the same bytes", s, sealed(b))
        }
        assertNull(CloudCrypt.openSize(31)); assertNull(CloudCrypt.openSize(32 + 16))
    }

    @Test fun oneBlockOpensByItself() {
        val b = ByteArray(200_003) { (it * 7).toByte() }
        val s = sealed(b)
        val nonce = crypt.nonceOf(s.copyOf(CloudCrypt.HEADER))
        val from = CloudCrypt.HEADER + 2 * (CloudCrypt.BLOCK + CloudCrypt.TAG)
        val part = s.copyOfRange(from, from + CloudCrypt.BLOCK + CloudCrypt.TAG)
        val out = ByteArray(CloudCrypt.BLOCK)
        assertEquals(CloudCrypt.BLOCK, crypt.open(nonce, 2, part, part.size, out))
        assertArrayEquals(b.copyOfRange(2 * CloudCrypt.BLOCK, 3 * CloudCrypt.BLOCK), out)
    }

    @Test fun damageAndAWrongPasswordAreNoticed() {
        val s = sealed(ByteArray(70_000) { it.toByte() })
        for (at in listOf(3, 20, 40, 60, 65_600, s.size - 1)) {
            val bad = s.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            assertTrue("a change at $at", runCatching { crypt.opening(bad.inputStream()).readBytes() }.exceptionOrNull() is java.io.IOException)
        }
        // Cut inside a block.
        assertTrue(runCatching { crypt.opening(s.copyOf(s.size - 5).inputStream()).readBytes() }.isFailure)
        val other = CloudCrypt.of(CloudCrypt.keys("another password"))
        assertTrue(runCatching { other.opening(s.inputStream()).readBytes() }.isFailure)
        assertNull(other.openPath(crypt.sealPath("files/abc.mp4")))
        assertNotEquals(crypt.sealName("abc.mp4"), other.sealName("abc.mp4"))
        for (n in listOf("no such name!", "abc", "zzzz")) assertNull(n, crypt.openName(n))
    }

    /** With RCLONE naming an empty folder: what the app writes is read by the installed rclone, and the other way round. */
    @Test fun rcloneItselfReadsItAndIsRead() {
        val dir = System.getenv("RCLONE")?.let(::File); assumeTrue(dir != null)
        val mine = File(dir, "app").apply { mkdirs() }; val its = File(dir, "rclone").apply { mkdirs() }; val out = File(dir, "out"); val src = File(dir, "src").apply { mkdirs() }
        fun rclone(vararg a: String): String {
            val p = ProcessBuilder("rclone", "--config", "/dev/null", *a).redirectErrorStream(true).start()
            val t = p.inputStream.bufferedReader().readText(); assertEquals(t, 0, p.waitFor()); return t.trim()
        }
        val pass = rclone("obscure", password).lines().last()
        fun remote(f: File) = ":crypt,remote='${f.path}',password='$pass':"
        val files = listOf("abc.mp4" to 0, "x.mp4" to 65536, "imported/Holiday 2026.jpg" to 1, "imported/a name that is longer than two blocks of sixteen.mp4" to 3_000_001, "RedGrab backup 2026-12-24 with files.zip" to 65537)
            .map { (n, size) -> n to ByteArray(size).also { java.util.Random(size.toLong()).nextBytes(it) } }
        for ((n, b) in files) {
            File(mine, crypt.sealPath(n)).apply { parentFile!!.mkdirs() }.writeBytes(sealed(b))
            File(src, n).apply { parentFile!!.mkdirs() }.writeBytes(b)
        }
        rclone("copy", remote(mine), out.path)
        for ((n, b) in files) assertArrayEquals(n, b, File(out, n).readBytes())
        rclone("copy", src.path, remote(its))
        for ((n, b) in files) assertArrayEquals(n, b, crypt.opening(File(its, crypt.sealPath(n)).inputStream()).use { it.readBytes() })
        // How fast, on this computer.
        val big = ByteArray(40_000_000); val t = System.nanoTime(); val s = sealed(big); val u = System.nanoTime()
        crypt.opening(s.inputStream()).use { i -> val buf = ByteArray(1 shl 16); while (i.read(buf) >= 0) {} }
        println("CRYPT: 40 MB sealed in ${(u - t) / 1_000_000} ms, opened in ${(System.nanoTime() - u) / 1_000_000} ms")
    }
}
