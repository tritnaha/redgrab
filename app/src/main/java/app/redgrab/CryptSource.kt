package app.redgrab

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Plays an encrypted file ([CloudCrypt]) from [upstream] as if it weren't: a read from any place opens the block it lies
 * in and goes on from there. The file's nonce stands at its start, so the first jump into a file not opened before
 * costs one short request more; [nonces] keeps it for the next. [whole]: the length of the opened file where it is known,
 * for a server that doesn't name one; the player keeps nothing of a file without a length.
 */
@OptIn(UnstableApi::class)
class CryptSource(private val upstream: DataSource, private val crypt: CloudCrypt, private val nonces: MutableMap<String, ByteArray>, private val whole: Long? = null) : DataSource {

    class Factory(private val upstream: DataSource.Factory, private val crypt: CloudCrypt, private val whole: Long? = null) : DataSource.Factory {
        private val nonces = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        override fun createDataSource(): DataSource = CryptSource(upstream.createDataSource(), crypt, nonces, whole)
    }

    private var uri: Uri? = null
    private var nonce = ByteArray(0)
    private var block = 0L
    private val sealed = ByteArray(CloudCrypt.BLOCK + CloudCrypt.TAG)
    private val plain = ByteArray(CloudCrypt.BLOCK)
    private var pos = 0; private var end = 0
    private var last = false
    /** What is still to be handed on, when that is known. */
    private var left = C.LENGTH_UNSET.toLong()

    override fun addTransferListener(listener: TransferListener) = upstream.addTransferListener(listener)
    override fun getUri(): Uri? = uri
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun open(spec: DataSpec): Long {
        val key = spec.uri.toString()
        block = spec.position / CloudCrypt.BLOCK
        val skip = (spec.position % CloudCrypt.BLOCK).toInt()
        pos = 0; end = 0; last = false
        val from = CloudCrypt.HEADER + block * (CloudCrypt.BLOCK + CloudCrypt.TAG)
        val known = nonces[key]
        // From the start the nonce comes with the rest; further in it is asked for first, once per file.
        val rest: Long = if (block == 0L) {
            val n = upstream.open(spec.buildUpon().setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build())
            nonce = crypt.nonceOf(fill(ByteArray(CloudCrypt.HEADER)))
            if (n == C.LENGTH_UNSET.toLong()) n else n - CloudCrypt.HEADER
        } else {
            nonce = known ?: try {
                upstream.open(spec.buildUpon().setPosition(0).setLength(CloudCrypt.HEADER.toLong()).build())
                crypt.nonceOf(fill(ByteArray(CloudCrypt.HEADER)))
            } finally { upstream.close() }
            upstream.open(spec.buildUpon().setPosition(from).setLength(C.LENGTH_UNSET.toLong()).build())
        }
        nonces[key] = nonce
        uri = spec.uri
        // From the start of a block on, either way.
        val size = if (rest != C.LENGTH_UNSET.toLong()) CloudCrypt.openSize(rest + CloudCrypt.HEADER) else whole?.let { it - block * CloudCrypt.BLOCK }
        if (size != null && skip > size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        if (skip > 0) { if (!next() || end < skip) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE); pos = skip }
        left = if (spec.length != C.LENGTH_UNSET.toLong()) spec.length else if (size != null) size - skip else C.LENGTH_UNSET.toLong()
        return left
    }

    private fun fill(b: ByteArray): ByteArray { if (take(b) < b.size) throw IOException("An encrypted file is cut short"); return b }

    /** Reads until [b] is full or the file ends; how much there was. */
    private fun take(b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = upstream.read(b, n, b.size - n); if (r == C.RESULT_END_OF_INPUT) break; n += r }
        return n
    }

    private fun next(): Boolean {
        if (last) return false
        val n = take(sealed)
        if (n < sealed.size) last = true
        if (n == 0) return false
        end = crypt.open(nonce, block++, sealed, n, plain); pos = 0
        return true
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        if (pos == end && !next()) return C.RESULT_END_OF_INPUT
        var n = minOf(length, end - pos)
        if (left != C.LENGTH_UNSET.toLong()) n = minOf(n.toLong(), left).toInt()
        plain.copyInto(buffer, offset, pos, pos + n)
        pos += n
        if (left != C.LENGTH_UNSET.toLong()) left -= n
        return n
    }

    override fun close() { uri = null; upstream.close() }
}
