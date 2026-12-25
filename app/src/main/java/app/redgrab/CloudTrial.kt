package app.redgrab

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Plays a few backed-up videos straight from Elgiganten Cloud and measures it: how long until the picture is there, how
 * long a jump takes, whether it stops on the way, how fast the bytes come. It only reads: nothing in the cloud or on
 * the phone is changed, and nothing it fetches is kept.
 */
@OptIn(UnstableApi::class)
object CloudTrial {
    const val CLIPS = 6
    /** How long each clip plays before the jump. */
    private const val PLAY_MS = 2_500L
    private const val AFTER_JUMP_MS = 1_500L
    /** A start or a jump that takes longer than this is given up on. */
    private const val LIMIT_MS = 30_000L
    /** Where to jump to: far enough in that it isn't there yet, in all but the small ones. */
    private const val JUMP = 0.75

    /**
     * One clip. [startMs]: from asking for it until its first picture; [jumpMs]: from the jump until it plays again, and
     * [loaded] when that part had arrived already; [stops]: how often it waited for data on its own; [kbps]: how fast the
     * bytes came; [ranged]: whether the service sent the rest of the file from the jump on, null when it wasn't asked to.
     */
    data class Line(val bytes: Long, val seconds: Double = 0.0, val startMs: Long? = null, val jumpMs: Long? = null, val loaded: Boolean = false,
                    val stops: Int = 0, val kbps: Long = 0, val ranged: Boolean? = null, val note: String? = null)

    data class State(val looking: Boolean = false, val running: Boolean = false, val files: List<CloudFile> = emptyList(), val lines: List<Line> = emptyList(),
                     val wifi: Boolean = true, val sealed: Boolean = false, val fetched: Long = 0, val message: String? = null)

    internal val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    /** What plays right now, for the screen to show. */
    private val _player = MutableStateFlow<ExoPlayer?>(null)
    val player: StateFlow<ExoPlayer?> = _player

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    /** Videos of every size there is, from the smallest to the largest: [n] of them, evenly spread. */
    fun pick(files: Collection<CloudFile>, n: Int = CLIPS): List<CloudFile> {
        val videos = files.filter { it.bytes > 0 && it.name.endsWith(".mp4", ignoreCase = true) }.sortedWith(compareBy({ it.bytes }, { it.name }))
        if (videos.size <= n) return videos
        return (0 until n).map { videos[(it.toLong() * (videos.size - 1) / (n - 1)).toInt()] }
    }

    fun seconds(ms: Long) = "%.1f s".format(ms / 1000.0)

    /** "Starts in 0.6 s · jumps in 0.4 s · no stops" */
    fun said(l: Line): String = l.note ?: listOfNotNull(
        l.startMs?.let { "starts in ${seconds(it)}" },
        l.jumpMs?.let { if (l.loaded) "jump already loaded" else "jumps in ${seconds(it)}" },
        if (l.stops == 0) "no stops" else counted(l.stops, "stop"),
    ).joinToString(" · ").replaceFirstChar { it.uppercase() }

    /** The middle one of the starts, and of the jumps that had to fetch. */
    fun middle(lines: List<Line>): Pair<Long?, Long?> {
        fun mid(x: List<Long>) = x.sorted().let { it.getOrNull(it.size / 2) }
        return mid(lines.mapNotNull { it.startMs }) to mid(lines.filter { !it.loaded }.mapNotNull { it.jumpMs })
    }

    /** The results as plain text, to copy out: sizes and measurements only. */
    fun report(s: State, version: String): String = buildString {
        appendLine("RedGrab $version · ${android.os.Build.MODEL} · played from ${ElgigantenCloud.NAME} over ${if (s.wifi) "Wi-Fi" else "mobile data"}, ${if (s.sealed) "encrypted" else "not encrypted"}")
        s.lines.forEachIndexed { i, l ->
            append("Clip ${i + 1}: ${Format.size(l.bytes)}")
            if (l.seconds > 0) append(", ${"%.0f".format(l.seconds)} s, ${"%.1f".format(l.bytes * 8 / l.seconds / 1_000_000)} Mbit/s needed")
            if (l.kbps > 0) append(", ${"%.1f".format(l.kbps / 1000.0)} Mbit/s came")
            append(": ${said(l)}")
            l.ranged?.let { append(if (it) " · sent from the jump on" else " · sent from the beginning again") }
            appendLine()
        }
        val (start, jump) = middle(s.lines)
        appendLine("Middle: start ${start?.let(::seconds) ?: "none"}, jump ${jump?.let(::seconds) ?: "none"}. Fetched ${Format.size(s.fetched)}.")
        s.message?.let { appendLine(it) }
    }.trim()

    private fun wifi(ctx: Context) = DownloadWorker.networkOk(ctx, wifiOnly = true)

    /** Looks at what is in the backup folder and picks the clips; nothing is played yet. */
    fun look(ctx: Context) {
        if (job?.isActive == true) return
        val app = ctx.applicationContext
        _state.value = State(looking = true)
        job = scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { cloud(app).let { c -> pick(c.files(ElgigantenCloud.FILES).values).also { used = c } }.ifEmpty { BackupJob.cloud(app.library.prefs, encrypted = false).let { c -> pick(c.files(ElgigantenCloud.FILES).values).also { used = c } } } } }
            (r.exceptionOrNull() as? CancellationException)?.let { throw it }
            _state.value = State(files = r.getOrDefault(emptyList()), wifi = wifi(app), sealed = used?.crypt != null,
                message = r.exceptionOrNull()?.let(::why) ?: "No videos in the backup folder. Back up with files first.".takeIf { r.getOrNull().isNullOrEmpty() })
        }
    }

    private fun cloud(app: Context) = BackupJob.cloud(app.library.prefs)
    /** Where the clips were found. */
    private var used: ElgigantenCloud? = null

    private fun why(e: Throwable): String {
        val all = generateSequence(e) { it.cause }.take(6).toList()
        all.firstNotNullOfOrNull { it as? CloudAuthException }?.let { return it.message ?: "Sign in again." }
        all.firstNotNullOfOrNull { it as? CloudRefused }?.let { return it.message ?: "Refused" }
        all.firstNotNullOfOrNull { it as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException }?.let { return "HTTP ${it.responseCode}" }
        return (e as? PlaybackException)?.errorCodeName?.removePrefix("ERROR_CODE_")?.lowercase()?.replace('_', ' ') ?: e.message?.take(100) ?: e.javaClass.simpleName
    }

    fun stop() { job?.cancel() }

    fun start(ctx: Context) {
        if (job?.isActive == true) return
        val app = ctx.applicationContext
        val files = _state.value.files.ifEmpty { return }
        _state.value = State(running = true, files = files, wifi = wifi(app))
        job = scope.launch { run(app, files) }
    }

    /** What is seen of one clip while it plays. */
    private class Seen : Player.Listener {
        var frames = 0; var ready = false; var stops = 0; var expecting = true; var loading = true; var error: PlaybackException? = null
        override fun onRenderedFirstFrame() { frames++ }
        override fun onPlaybackStateChanged(state: Int) {
            ready = state == Player.STATE_READY || state == Player.STATE_ENDED
            // Waiting that neither the start nor the jump explains.
            if (state == Player.STATE_BUFFERING && !expecting) stops++
        }
        override fun onIsLoadingChanged(isLoading: Boolean) { loading = isLoading }
        override fun onPlayerError(e: PlaybackException) { error = e }
    }

    /** Waits for [ok], looking every few milliseconds; how long it took, or null when the limit passed. Throws what the player failed with. */
    private suspend fun until(seen: Seen, limit: Long = LIMIT_MS, ok: () -> Boolean): Long? {
        val began = SystemClock.elapsedRealtime()
        while (true) {
            seen.error?.let { throw it }
            val took = SystemClock.elapsedRealtime() - began
            if (ok()) return took
            if (took > limit) return null
            delay(10)
        }
    }

    private suspend fun run(app: Context, files: List<CloudFile>) {
        var message: String? = null
        val fetched = AtomicLong(); val firstByte = AtomicLong()
        val counter = object : TransferListener {
            override fun onTransferInitializing(source: DataSource, spec: DataSpec, isNetwork: Boolean) {}
            override fun onTransferStart(source: DataSource, spec: DataSpec, isNetwork: Boolean) {}
            override fun onBytesTransferred(source: DataSource, spec: DataSpec, isNetwork: Boolean, n: Int) {
                firstByte.compareAndSet(0, SystemClock.elapsedRealtime()); fetched.addAndGet(n.toLong())
            }
            override fun onTransferEnd(source: DataSource, spec: DataSpec, isNetwork: Boolean) {}
        }
        // Whether a request for the rest of a file was answered with the rest (206) or with all of it again.
        var ranged: Boolean? = null
        val cloud = used ?: cloud(app)
        val calls = cloud.calls.newBuilder().apply {
            interceptors().add(0, okhttp3.Interceptor { chain ->
                val r = chain.proceed(chain.request())
                val from = chain.request().header("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toLongOrNull() ?: 0
                if (from > 0 && r.isSuccessful) ranged = r.code == 206
                r
            })
        }.build()
        val media = DefaultMediaSourceFactory(CloudSource.factory(cloud, calls, counter))
        val exo = ExoPlayer.Builder(app).build().apply { volume = 0f; playWhenReady = true } // Once through: a loop would fetch the clip again.
        try {
            // Not before there is something to draw on, or the first clip's start would count that too.
            var shown = false
            exo.addListener(object : Player.Listener { override fun onSurfaceSizeChanged(w: Int, h: Int) { if (w > 0 && h > 0) shown = true } })
            _player.value = exo
            until(Seen(), 5_000) { shown }
            for (f in files) {
                val seen = Seen()
                val before = fetched.get()
                firstByte.set(0); ranged = null
                exo.addListener(seen)
                val line = try {
                    exo.setMediaSource(media.createMediaSource(MediaItem.fromUri(CloudSource.uri("${ElgigantenCloud.FILES}/${f.name}"))))
                    exo.prepare()
                    val start = until(seen) { seen.frames > 0 && seen.ready }
                    if (start == null) Line(f.bytes, note = "No picture after ${LIMIT_MS / 1000} s") else {
                        seen.expecting = false
                        // Until as much has arrived as the player wants for now: from then on it takes its time.
                        var kbps = 0L
                        until(seen, PLAY_MS) {
                            val ms = SystemClock.elapsedRealtime() - firstByte.get()
                            if (seen.loading && ms > 0) kbps = (fetched.get() - before) * 8 / ms
                            false
                        }
                        val length = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                        val to = (length * JUMP).toLong()
                        // What was played already isn't kept, so only what lies ahead can be there.
                        val there = to in exo.currentPosition..exo.bufferedPosition
                        seen.expecting = true
                        val frames = seen.frames
                        exo.seekTo(to)
                        val jump = until(seen) { seen.frames > frames && (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_ENDED) }
                        seen.expecting = false
                        if (jump != null) until(seen, AFTER_JUMP_MS) { false }
                        Line(f.bytes, length / 1000.0, start, jump, there, seen.stops, kbps, ranged, if (jump == null) "Starts in ${seconds(start)} · nothing ${LIMIT_MS / 1000} s after a jump" else null)
                    }
                } catch (e: PlaybackException) {
                    AppLog.w("Playing from ${ElgigantenCloud.NAME} failed: ${why(e)}")
                    Line(f.bytes, note = "Failed: ${why(e)}")
                } finally { exo.removeListener(seen); exo.stop() }
                _state.update { it.copy(lines = it.lines + line, fetched = fetched.get()) }
            }
        } catch (e: CancellationException) {
            message = "Stopped"
            throw e
        } finally {
            _player.value = null
            exo.release()
            _state.update { it.copy(running = false, fetched = fetched.get(), message = message) }
            report(_state.value, BuildConfig.VERSION_NAME).lines().forEach { AppLog.i("Cloud trial: $it") }
        }
    }
}
