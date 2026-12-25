package app.redgrab

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.Call
import java.io.IOException

/**
 * Plays files straight from the backup folder in Elgiganten Cloud. The player is given an address of the app's own
 * ([uri]); the real one, with the sign-in, is put in its place each time the player opens a connection, so a sign-in
 * that has run out is renewed on the way and never stands in what is played. A jump asks for the rest of the file from
 * there (HTTP Range).
 */
@OptIn(UnstableApi::class)
object CloudSource {
    private const val SCHEME = "redgrab-cloud"

    /** The address the player is given for [path] ("files/name.mp4"). */
    fun uri(path: String): Uri = Uri.Builder().scheme(SCHEME).path("/$path").build()

    fun path(uri: Uri): String? = uri.takeIf { it.scheme == SCHEME }?.path?.removePrefix("/")

    /** [calls]: what makes the requests, [cloud]'s own unless something is measured on the way. [size]: the length of the one file that is played, where it is known. */
    fun factory(cloud: ElgigantenCloud, calls: Call.Factory = cloud.calls, listener: TransferListener? = null, size: Long? = null): DataSource.Factory =
        sent(cloud, calls, listener).let { f -> cloud.crypt?.let { CryptSource.Factory(f, it, size) } ?: f }

    private fun sent(cloud: ElgigantenCloud, calls: Call.Factory, listener: TransferListener?): DataSource.Factory =
        ResolvingDataSource.Factory(OkHttpDataSource.Factory(calls).setTransferListener(listener)) { spec ->
            val path = path(spec.uri) ?: throw IOException("Not a file in the cloud")
            // The player takes an IOException as a failed load; anything else would count as a fault of its own.
            val req = try { cloud.reading(path) } catch (e: CloudAuthException) { throw IOException(e.message, e) }
            spec.buildUpon().setUri(Uri.parse(req.url.toString())).setHttpRequestHeaders(spec.httpRequestHeaders + req.headers.toMap()).build()
        }
}
