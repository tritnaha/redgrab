package app.redgrab

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts files and names for the cloud in rclone's "crypt" format (rclone.org/crypt), so that what is stored is
 * unreadable to the service and to anyone without the password, and rclone on a computer opens the same folder with it.
 *
 * - Keys: scrypt (N=16384, r=8, p=1) of the password with rclone's built-in salt → 32 bytes for contents, 32 for names, 16 for the names' tweak.
 * - A file: "RCLONE\0\0", a 24-byte nonce, then blocks of up to 64 KiB, each a NaCl secretbox (XSalsa20 and Poly1305) with
 *   the nonce counted up by one per block. Any block opens by itself, so a player can start anywhere.
 * - A name: padded (PKCS#7), AES-256 in EME mode, written in base32hex without padding, lowercase. Each folder by itself.
 *
 * The nonce comes from the file's own contents ([nonceFor]) rather than from chance: the same file always gives the same
 * bytes, so its checksum in the cloud can be checked again without keeping the encrypted copy.
 */
class CloudCrypt private constructor(private val dataKey: ByteArray, nameKey: ByteArray, private val tweak: ByteArray) {

    companion object {
        const val BLOCK = 64 * 1024
        const val TAG = 16
        const val HEADER = 32
        private val MAGIC = "RCLONE\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        /** What rclone uses when no second password is given. */
        private val SALT = intArrayOf(0xA8, 0x0D, 0xF4, 0x3A, 0x8F, 0xBD, 0x03, 0x08, 0xA7, 0xCA, 0xB8, 0x3E, 0x58, 0x1F, 0x86, 0xB1).map { it.toByte() }.toByteArray()
        private const val DIGITS = "0123456789abcdefghijklmnopqrstuv"

        /** The keys a password gives, as [of] takes them. Slow on purpose (some tenths of a second). */
        fun keys(password: String): ByteArray {
            require(password.isNotEmpty())
            return scrypt(password.toByteArray(), SALT, 16384, 8, 1, 80)
        }

        fun of(keys: ByteArray): CloudCrypt {
            require(keys.size == 80)
            return CloudCrypt(keys.copyOfRange(0, 32), keys.copyOfRange(32, 64), keys.copyOfRange(64, 80))
        }

        /** How large a file of [n] bytes is once encrypted. */
        fun sealedSize(n: Long): Long = HEADER + n + (n + BLOCK - 1) / BLOCK * TAG

        /** How large the file in an encrypted one of [n] bytes is, or null when no file comes out at that size. */
        fun openSize(n: Long): Long? {
            val body = n - HEADER
            if (body < 0) return null
            val whole = body / (BLOCK + TAG); val rest = body % (BLOCK + TAG)
            return if (rest == 0L) whole * BLOCK else if (rest > TAG) whole * BLOCK + rest - TAG else null
        }

        // --- scrypt (RFC 7914)

        internal fun scrypt(password: ByteArray, salt: ByteArray, n: Int, r: Int, p: Int, length: Int): ByteArray {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(password, "HmacSHA256")) }
            fun pbkdf2(salt: ByteArray, length: Int): ByteArray {
                val out = ByteArray(length); var at = 0; var i = 1
                while (at < length) {
                    mac.update(salt); mac.update(byteArrayOf((i ushr 24).toByte(), (i ushr 16).toByte(), (i ushr 8).toByte(), i.toByte()))
                    val t = mac.doFinal(); val k = minOf(t.size, length - at)
                    t.copyInto(out, at, 0, k); at += k; i++
                }
                return out
            }
            val words = 32 * r
            val b = pbkdf2(salt, p * words * 4)
            val v = IntArray(n * words); val x = IntArray(words); val y = IntArray(words); val t = IntArray(16)
            fun mix() {
                x.copyInto(t, 0, words - 16, words)
                for (i in 0 until 2 * r) {
                    for (j in 0 until 16) t[j] = t[j] xor x[i * 16 + j]
                    salsa(t, 8, t)
                    t.copyInto(y, (if (i % 2 == 0) i / 2 else r + i / 2) * 16)
                }
                y.copyInto(x)
            }
            for (part in 0 until p) {
                val base = part * words * 4
                for (i in 0 until words) x[i] = le(b, base + i * 4)
                for (i in 0 until n) { x.copyInto(v, i * words); mix() }
                for (i in 0 until n) {
                    val j = (x[words - 16] and (n - 1)) * words
                    for (k in 0 until words) x[k] = x[k] xor v[j + k]
                    mix()
                }
                for (i in 0 until words) le(x[i], b, base + i * 4)
            }
            return pbkdf2(b, length)
        }

        // --- Salsa20

        private fun le(b: ByteArray, i: Int) = (b[i].toInt() and 255) or (b[i + 1].toInt() and 255 shl 8) or (b[i + 2].toInt() and 255 shl 16) or (b[i + 3].toInt() shl 24)
        private fun le(v: Int, b: ByteArray, i: Int) { b[i] = v.toByte(); b[i + 1] = (v ushr 8).toByte(); b[i + 2] = (v ushr 16).toByte(); b[i + 3] = (v ushr 24).toByte() }

        /** The Salsa20 core: [rounds] over [s], added to [s] unless [add] is off, into [out] (which may be [s]). */
        private fun salsa(s: IntArray, rounds: Int, out: IntArray, add: Boolean = true) {
            var a0 = s[0]; var a1 = s[1]; var a2 = s[2]; var a3 = s[3]; var a4 = s[4]; var a5 = s[5]; var a6 = s[6]; var a7 = s[7]
            var a8 = s[8]; var a9 = s[9]; var a10 = s[10]; var a11 = s[11]; var a12 = s[12]; var a13 = s[13]; var a14 = s[14]; var a15 = s[15]
            var i = rounds
            while (i > 0) {
                a4 = a4 xor (a0 + a12).rotateLeft(7); a8 = a8 xor (a4 + a0).rotateLeft(9); a12 = a12 xor (a8 + a4).rotateLeft(13); a0 = a0 xor (a12 + a8).rotateLeft(18)
                a9 = a9 xor (a5 + a1).rotateLeft(7); a13 = a13 xor (a9 + a5).rotateLeft(9); a1 = a1 xor (a13 + a9).rotateLeft(13); a5 = a5 xor (a1 + a13).rotateLeft(18)
                a14 = a14 xor (a10 + a6).rotateLeft(7); a2 = a2 xor (a14 + a10).rotateLeft(9); a6 = a6 xor (a2 + a14).rotateLeft(13); a10 = a10 xor (a6 + a2).rotateLeft(18)
                a3 = a3 xor (a15 + a11).rotateLeft(7); a7 = a7 xor (a3 + a15).rotateLeft(9); a11 = a11 xor (a7 + a3).rotateLeft(13); a15 = a15 xor (a11 + a7).rotateLeft(18)
                a1 = a1 xor (a0 + a3).rotateLeft(7); a2 = a2 xor (a1 + a0).rotateLeft(9); a3 = a3 xor (a2 + a1).rotateLeft(13); a0 = a0 xor (a3 + a2).rotateLeft(18)
                a6 = a6 xor (a5 + a4).rotateLeft(7); a7 = a7 xor (a6 + a5).rotateLeft(9); a4 = a4 xor (a7 + a6).rotateLeft(13); a5 = a5 xor (a4 + a7).rotateLeft(18)
                a11 = a11 xor (a10 + a9).rotateLeft(7); a8 = a8 xor (a11 + a10).rotateLeft(9); a9 = a9 xor (a8 + a11).rotateLeft(13); a10 = a10 xor (a9 + a8).rotateLeft(18)
                a12 = a12 xor (a15 + a14).rotateLeft(7); a13 = a13 xor (a12 + a15).rotateLeft(9); a14 = a14 xor (a13 + a12).rotateLeft(13); a15 = a15 xor (a14 + a13).rotateLeft(18)
                i -= 2
            }
            if (add) {
                a0 += s[0]; a1 += s[1]; a2 += s[2]; a3 += s[3]; a4 += s[4]; a5 += s[5]; a6 += s[6]; a7 += s[7]
                a8 += s[8]; a9 += s[9]; a10 += s[10]; a11 += s[11]; a12 += s[12]; a13 += s[13]; a14 += s[14]; a15 += s[15]
            }
            out[0] = a0; out[1] = a1; out[2] = a2; out[3] = a3; out[4] = a4; out[5] = a5; out[6] = a6; out[7] = a7
            out[8] = a8; out[9] = a9; out[10] = a10; out[11] = a11; out[12] = a12; out[13] = a13; out[14] = a14; out[15] = a15
        }

        private fun state(key: IntArray, n0: Int, n1: Int, n2: Int, n3: Int) = intArrayOf(
            0x61707865, key[0], key[1], key[2], key[3], 0x3320646e, n0, n1, n2, n3, 0x79622d32, key[4], key[5], key[6], key[7], 0x6b206574)

        /** Poly1305 of [n] bytes of [m] from [off], with the one-time [key]. */
        internal fun poly1305(key: ByteArray, m: ByteArray, off: Int, n: Int): ByteArray {
            fun u(i: Int) = le(key, i).toLong() and 0xffffffffL
            val m26 = 0x3ffffffL
            val r0 = u(0) and 0x3ffffff; val r1 = (u(3) ushr 2) and 0x3ffff03; val r2 = (u(6) ushr 4) and 0x3ffc0ff; val r3 = (u(9) ushr 6) and 0x3f03fff; val r4 = (u(12) ushr 8) and 0x00fffff
            val s1 = r1 * 5; val s2 = r2 * 5; val s3 = r3 * 5; val s4 = r4 * 5
            var h0 = 0L; var h1 = 0L; var h2 = 0L; var h3 = 0L; var h4 = 0L
            val last = ByteArray(16)
            var at = 0
            while (at < n) {
                val b: ByteArray; val o: Int; val top: Long
                if (n - at >= 16) { b = m; o = off + at; top = 1L shl 24 }
                else { last.fill(0); m.copyInto(last, 0, off + at, off + n); last[n - at] = 1; b = last; o = 0; top = 0 }
                h0 += le(b, o).toLong() and 0x3ffffff
                h1 += (le(b, o + 3).toLong() and 0xffffffffL ushr 2) and m26
                h2 += (le(b, o + 6).toLong() and 0xffffffffL ushr 4) and m26
                h3 += (le(b, o + 9).toLong() and 0xffffffffL ushr 6) and m26
                h4 += (le(b, o + 12).toLong() and 0xffffffffL ushr 8) or top
                val d0 = h0 * r0 + h1 * s4 + h2 * s3 + h3 * s2 + h4 * s1
                var d1 = h0 * r1 + h1 * r0 + h2 * s4 + h3 * s3 + h4 * s2
                var d2 = h0 * r2 + h1 * r1 + h2 * r0 + h3 * s4 + h4 * s3
                var d3 = h0 * r3 + h1 * r2 + h2 * r1 + h3 * r0 + h4 * s4
                var d4 = h0 * r4 + h1 * r3 + h2 * r2 + h3 * r1 + h4 * r0
                d1 += d0 ushr 26; h0 = d0 and m26
                d2 += d1 ushr 26; h1 = d1 and m26
                d3 += d2 ushr 26; h2 = d2 and m26
                d4 += d3 ushr 26; h3 = d3 and m26
                h0 += (d4 ushr 26) * 5; h4 = d4 and m26
                h1 += h0 ushr 26; h0 = h0 and m26
                at += 16
            }
            h2 += h1 ushr 26; h1 = h1 and m26; h3 += h2 ushr 26; h2 = h2 and m26; h4 += h3 ushr 26; h3 = h3 and m26
            h0 += (h4 ushr 26) * 5; h4 = h4 and m26; h1 += h0 ushr 26; h0 = h0 and m26
            // Less the prime, if it isn't below it already.
            var g0 = h0 + 5; var g1 = h1 + (g0 ushr 26); g0 = g0 and m26; var g2 = h2 + (g1 ushr 26); g1 = g1 and m26
            var g3 = h3 + (g2 ushr 26); g2 = g2 and m26; val g4 = h4 + (g3 ushr 26) - (1L shl 26); g3 = g3 and m26
            val mask = g4 shr 63 // all ones when it is below
            h0 = (h0 and mask) or (g0 and mask.inv()); h1 = (h1 and mask) or (g1 and mask.inv()); h2 = (h2 and mask) or (g2 and mask.inv())
            h3 = (h3 and mask) or (g3 and mask.inv()); h4 = (h4 and mask) or (g4 and mask.inv())
            val out = ByteArray(16)
            var f = ((h0 or (h1 shl 26)) and 0xffffffffL) + u(16); le(f.toInt(), out, 0)
            f = ((h1 ushr 6 or (h2 shl 20)) and 0xffffffffL) + u(20) + (f ushr 32); le(f.toInt(), out, 4)
            f = ((h2 ushr 12 or (h3 shl 14)) and 0xffffffffL) + u(24) + (f ushr 32); le(f.toInt(), out, 8)
            f = ((h3 ushr 18 or (h4 shl 8)) and 0xffffffffL) + u(28) + (f ushr 32); le(f.toInt(), out, 12)
            return out
        }
    }

    private val key = IntArray(8) { le(dataKey, it * 4) }
    private val nameAes = SecretKeySpec(nameKey, "AES")

    /** Tells one password's keys from another's, and nothing about them. */
    val id: String = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(dataKey, "HmacSHA256")) }.doFinal("RedGrab key id".toByteArray()).copyOf(6).joinToString("") { "%02x".format(it) }

    /** The nonce of a file whose contents have this SHA-256: the same for the same file, and telling nothing without the key. */
    fun nonceFor(sha256: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(dataKey, "HmacSHA256")); update("RedGrab file nonce".toByteArray()) }
        .doFinal(sha256).copyOf(24)

    /** [nonce] counted up by [block]. */
    private fun at(nonce: ByteArray, block: Long): ByteArray {
        val n = nonce.copyOf()
        var add = block; var carry = 0
        for (i in n.indices) {
            val sum = (n[i].toInt() and 255) + (add and 255).toInt() + carry
            n[i] = sum.toByte(); carry = sum ushr 8; add = add ushr 8
            if (add == 0L && carry == 0) break
        }
        return n
    }

    /** What the stream for one block starts from; the first 32 bytes it gives are the block's Poly1305 key. */
    private fun stream(nonce: ByteArray): IntArray {
        val h = IntArray(16)
        salsa(state(key, le(nonce, 0), le(nonce, 4), le(nonce, 8), le(nonce, 12)), 20, h, add = false)
        return state(intArrayOf(h[0], h[5], h[10], h[15], h[6], h[7], h[8], h[9]), le(nonce, 16), le(nonce, 20), 0, 0)
    }

    /** Runs the stream over [n] bytes, from [a] to [b]; answers the block's Poly1305 key. */
    private fun run(s: IntArray, a: ByteArray, ao: Int, b: ByteArray, bo: Int, n: Int): ByteArray {
        val w = IntArray(16)
        salsa(s, 20, w)
        val poly = ByteArray(32).also { for (i in 0 until 8) le(w[i], it, i * 4) }
        val k = ByteArray(64)
        for (i in 0 until 16) le(w[i], k, i * 4)
        var done = 0; var from = 32
        while (done < n) {
            val take = minOf(64 - from, n - done)
            if (take == 64) for (i in 0 until 16) le(le(a, ao + done + i * 4) xor w[i], b, bo + done + i * 4)
            else {
                for (i in 0 until 16) le(w[i], k, i * 4)
                for (i in 0 until take) b[bo + done + i] = (a[ao + done + i].toInt() xor k[from + i].toInt()).toByte()
            }
            done += take; from = 0
            if (done < n) { if (++s[8] == 0) s[9]++; salsa(s, 20, w) }
        }
        return poly
    }

    /** Encrypts [n] bytes of [plain] as the file's block number [block], into [out]: the tag, then the bytes. Answers how many. */
    fun seal(nonce: ByteArray, block: Long, plain: ByteArray, n: Int, out: ByteArray): Int {
        val poly = run(stream(at(nonce, block)), plain, 0, out, TAG, n)
        poly1305(poly, out, TAG, n).copyInto(out)
        return n + TAG
    }

    /** Opens the file's block number [block], [n] bytes of [sealed], into [out]. Answers how many; fails when it isn't what was encrypted. */
    fun open(nonce: ByteArray, block: Long, sealed: ByteArray, n: Int, out: ByteArray): Int {
        if (n <= TAG) throw IOException("An encrypted block is cut short")
        val s = stream(at(nonce, block))
        // Checked before anything of it is used.
        val w = IntArray(16); salsa(s, 20, w)
        val poly = ByteArray(32).also { for (i in 0 until 8) le(w[i], it, i * 4) }
        if (!MessageDigest.isEqual(poly1305(poly, sealed, TAG, n - TAG), sealed.copyOf(TAG))) throw IOException("Wrong password, or a damaged file")
        run(s, sealed, TAG, out, 0, n - TAG)
        return n - TAG
    }

    fun header(nonce: ByteArray): ByteArray { require(nonce.size == 24); return MAGIC + nonce }

    /** The nonce in an encrypted file's first [HEADER] bytes. */
    fun nonceOf(header: ByteArray): ByteArray {
        if (header.size < HEADER || !header.copyOf(8).contentEquals(MAGIC)) throw IOException("Not an encrypted file")
        return header.copyOfRange(8, HEADER)
    }

    /** [plain] encrypted, as it is read. */
    fun sealing(plain: InputStream, nonce: ByteArray): InputStream = object : Blocks(plain, header(nonce), BLOCK) {
        override fun turn(block: Long, n: Int, from: ByteArray, to: ByteArray) = seal(nonce, block, from, n, to)
    }

    /** What is in the encrypted [sealed], as it is read. */
    fun opening(sealed: InputStream): InputStream {
        val nonce = nonceOf(sealed.readNBytes(HEADER))
        return object : Blocks(sealed, ByteArray(0), BLOCK + TAG) {
            override fun turn(block: Long, n: Int, from: ByteArray, to: ByteArray) = open(nonce, block, from, n, to)
        }
    }

    /** Reads [input] in blocks of [size] and hands on what each becomes, after [first]. */
    private abstract class Blocks(private val input: InputStream, first: ByteArray, private val size: Int) : InputStream() {
        private val from = ByteArray(size)
        private var ready = first.copyOf(maxOf(first.size, BLOCK + TAG)); private var pos = 0; private var end = first.size
        private var block = 0L; private var over = false
        abstract fun turn(block: Long, n: Int, from: ByteArray, to: ByteArray): Int
        private fun more(): Boolean {
            while (pos == end) {
                if (over) return false
                val n = input.readNBytes(from, 0, size)
                if (n < size) over = true
                if (n == 0) return false
                end = turn(block++, n, from, ready); pos = 0
            }
            return true
        }
        override fun read(): Int = if (more()) ready[pos++].toInt() and 255 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!more()) return -1
            val n = minOf(len, end - pos)
            ready.copyInto(b, off, pos, pos + n); pos += n
            return n
        }
        override fun close() = input.close()
    }

    // --- Names

    /** A path as it is stored: every folder and the name, each encrypted by itself. */
    fun sealPath(path: String) = path.split('/').joinToString("/") { sealName(it) }
    /** The path a stored one stands for, or null when it isn't one of this password's. */
    fun openPath(path: String): String? = path.split('/').map { openName(it) ?: return null }.joinToString("/")

    fun sealName(name: String): String {
        val b = name.toByteArray()
        if (b.isEmpty()) return ""
        val pad = 16 - b.size % 16
        return base32(eme(b + ByteArray(pad) { pad.toByte() }, Cipher.ENCRYPT_MODE))
    }

    fun openName(sealed: String): String? {
        if (sealed.isEmpty()) return ""
        val b = unbase32(sealed.lowercase())?.takeIf { it.isNotEmpty() && it.size % 16 == 0 && it.size <= 2048 } ?: return null
        val p = eme(b, Cipher.DECRYPT_MODE)
        val pad = p.last().toInt()
        if (pad !in 1..16 || (1..pad).any { p[p.size - it].toInt() != pad }) return null
        val text = p.copyOf(p.size - pad)
        return runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(text)).toString() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** EME (Halevi and Rogaway, 2003) over whole blocks of AES. */
    private fun eme(p: ByteArray, mode: Int): ByteArray {
        val aes = Cipher.getInstance("AES/ECB/NoPadding").apply { init(mode, nameAes) }
        val m = p.size / 16
        fun twice(b: ByteArray) {
            val top = b[15].toInt() and 128
            for (i in 15 downTo 1) b[i] = ((b[i].toInt() shl 1) or (b[i - 1].toInt() and 255 ushr 7)).toByte()
            b[0] = ((b[0].toInt() shl 1) xor (if (top != 0) 135 else 0)).toByte()
        }
        fun xor(a: ByteArray, ao: Int, b: ByteArray, bo: Int) { for (i in 0 until 16) a[ao + i] = (a[ao + i].toInt() xor b[bo + i].toInt()).toByte() }
        val l = ByteArray(m * 16)
        // Always the encrypting direction for this one, as EME's description has it.
        val li = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, nameAes) }.doFinal(ByteArray(16))
        for (j in 0 until m) { twice(li); li.copyInto(l, j * 16) }
        val c = p.copyOf()
        for (j in 0 until m) xor(c, j * 16, l, j * 16)
        aes.doFinal(c).copyInto(c)
        val mp = c.copyOf(16); xor(mp, 0, tweak, 0)
        for (j in 1 until m) xor(mp, 0, c, j * 16)
        val mc = aes.doFinal(mp)
        val mask = mp.copyOf(); xor(mask, 0, mc, 0)
        for (j in 1 until m) { twice(mask); xor(c, j * 16, mask, 0) }
        val first = mc.copyOf(); xor(first, 0, tweak, 0)
        for (j in 1 until m) xor(first, 0, c, j * 16)
        first.copyInto(c)
        aes.doFinal(c).copyInto(c)
        for (j in 0 until m) xor(c, j * 16, l, j * 16)
        return c
    }

    private fun base32(b: ByteArray): String = buildString {
        var bits = 0; var have = 0
        for (x in b) { bits = (bits shl 8) or (x.toInt() and 255); have += 8; while (have >= 5) { have -= 5; append(DIGITS[bits ushr have and 31]) }; bits = bits and ((1 shl have) - 1) }
        if (have > 0) append(DIGITS[bits shl (5 - have) and 31])
    }

    private fun unbase32(s: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream(); var bits = 0; var have = 0
        for (ch in s) {
            val v = DIGITS.indexOf(ch); if (v < 0) return null
            bits = (bits shl 5) or v; have += 5
            if (have >= 8) { have -= 8; out.write(bits ushr have and 255); bits = bits and ((1 shl have) - 1) }
        }
        return out.toByteArray()
    }
}
