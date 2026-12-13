package app.redgrab

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.AssetLoader
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * The phone's video decoders and encoders are shared by everything in the app that shows or
 * converts video: the grid's moving previews, the player, and every conversion (preview copies,
 * blurred and cut copies for sharing, smaller files). The previews may use all the decoding the
 * phone is rated for (see ui/VideoPreview.kt), and a conversion that starts next to a screenful
 * of them was refused its decoder or encoder at the start (the app's log, 2026-12: MediaCodec.start
 * failing for preview copies and for blurred copies). So a conversion can ask for the previews to
 * stop while it runs, and takes the phone's next decoder when the first can't be had.
 */
@OptIn(UnstableApi::class)
object Codecs {
    private val _alone = MutableStateFlow(0)
    /** How many conversions are running that need the previews out of the way. The grid plays none while this is above 0. */
    val alone: StateFlow<Int> = _alone
    /** Preview players holding a decoder now. */
    val previews = AtomicInteger()

    /** Stops the previews and waits (not for long) until they have given their decoders back. Every call needs its [leave]. */
    suspend fun enter() {
        _alone.update { it + 1 }
        try {
            if (withTimeoutOrNull(WAIT_MS) { while (previews.get() > 0) delay(30) } != null) delay(SETTLE_MS)
            else AppLog.i("${previews.get()} previews still held a decoder ${WAIT_MS / 1000} s after a conversion asked for them")
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Given up while waiting: the caller never gets to its leave().
            leave()
            throw e
        }
    }

    fun leave() = _alone.update { (it - 1).coerceAtLeast(0) }

    /** Runs [block] with the previews stopped. */
    suspend fun <T> alone(block: suspend () -> T): T {
        enter()
        try { return block() } finally { leave() }
    }

    /**
     * What a conversion reads its clip with: as Transformer does it by itself, except that the phone's
     * next decoder (the software one) is taken when the first can't be started.
     */
    fun loader(ctx: Context): AssetLoader.Factory {
        val decoders = DefaultDecoderFactory.Builder(ctx.applicationContext)
            .setEnableDecoderFallback(true)
            .setListener { name, refused -> if (refused.isNotEmpty()) AppLog.i("Decoder $name used: ${refused.size} before it couldn't be started") }
            .build()
        return DefaultAssetLoaderFactory(ctx.applicationContext, decoders, Clock.DEFAULT, null)
    }

    /** The longest wait. Players are closed one after the other on the main thread; ten of them took just over 2 s on the test emulator. */
    private const val WAIT_MS = 5_000L
    /** A player's decoder is given back a moment after the player is. */
    private const val SETTLE_MS = 150L
}
