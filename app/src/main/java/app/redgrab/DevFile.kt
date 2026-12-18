package app.redgrab

import java.io.File
import java.io.IOException
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A dev build as it is published. The repository is public, so the file there is encrypted: it can't be
 * installed or read by anyone who downloads it. Only the dev build itself can open it, with the key it was
 * built with (see app/build.gradle.kts and .github/scripts/dev-encrypt.sh, which writes this format).
 *
 * The format: the four letters "RGD1", 16 bytes to start the cipher with, then the APK under AES-256 (CBC).
 * What comes out is checked like any update: it must be this app, newer, and signed with the same key.
 */
object DevFile {
    private val MAGIC = "RGD1".toByteArray(Charsets.US_ASCII)
    private val ZIP = byteArrayOf(0x50, 0x4b, 3, 4)

    /** The 32 bytes a key written as 64 hex digits stands for; null when it isn't that. */
    fun key(hex: String): ByteArray? =
        if (hex.length != 64 || !hex.all { it in "0123456789abcdef" }) null else ByteArray(32) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** Writes the APK inside [from] to [to]. Throws when the file isn't a dev build's or the key doesn't open it. */
    fun decrypt(from: File, to: File, keyHex: String) {
        val key = key(keyHex) ?: throw IOException("This build can't open dev updates")
        try {
            from.inputStream().buffered().use { input ->
                val head = ByteArray(MAGIC.size + 16)
                if (input.readNBytes(head, 0, head.size) != head.size || !head.copyOf(MAGIC.size).contentEquals(MAGIC)) throw IOException("The file isn't a dev build")
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(head, MAGIC.size, 16))
                CipherInputStream(input, cipher).use { plain -> to.outputStream().use { plain.copyTo(it, 128 * 1024) } }
            }
            // A wrong key leaves padding that happens to fit about one time in 256, and then nothing complains.
            // What comes out must be an APK, which is a zip archive and starts as one.
            val start = ByteArray(ZIP.size)
            if (to.inputStream().use { it.readNBytes(start, 0, start.size) } != start.size || !start.contentEquals(ZIP)) throw IOException("The file can't be opened with this build's key")
        } catch (e: IOException) {
            to.delete()
            // A wrong key shows as padding that doesn't fit when the last block is read.
            throw if (e.cause is java.security.GeneralSecurityException) IOException("The file can't be opened with this build's key") else e
        } catch (e: java.security.GeneralSecurityException) {
            to.delete()
            throw IOException("The file can't be opened with this build's key")
        }
    }
}
