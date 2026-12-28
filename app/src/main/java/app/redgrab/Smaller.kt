package app.redgrab

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Makes saved videos smaller. A video is made again in H.265 at a data rate set by its picture's size and the level that
 * was picked; the picture keeps its size and the sound is copied as it is. What comes out is measured against the
 * original and shown beside it, and takes the original's place only when that is approved.
 *
 * A clip that would not get a fifth smaller is left alone, so a clip that is already low quality is never made worse,
 * and so is one that was made smaller before.
 */
@OptIn(UnstableApi::class)
object Smaller {
    /**
     * [mbit]: what a full-HD picture at 30 frames a second is asked to take. [over]: how much larger than asked the
     * picture came out on the phone this was measured on ("Compare formats", 13.89, S24 Ultra's hardware H.265: asked
     * for 70, 50 and 30% of 8 Mbit/s in 12 MB clips, the files were 73 to 80, 54 to 64 and 35 to 41% of them. About 3 of
     * those points were the 400 KB that version still left empty in each file, see [ClipExporter.compact]: a calm clip
     * came out as asked, a busy one a tenth to a quarter over.)
     */
    enum class Level(val label: String, val mbit: Double, val over: Double) {
        Light("Light", 5.6, 1.05), Medium("Medium", 4.0, 1.11), Strong("Strong", 2.4, 1.16)
    }

    /** A clip is left alone unless it gets at least this much smaller. */
    const val MIN_SAVING = 0.20
    /** A result whose picture measures below this against its original never replaces it. (A wrong picture measured 15 dB; the strongest setting on a busy clip 38.) */
    const val FLOOR_DB = 30.0
    const val MIME = MimeTypes.VIDEO_H265
    /** Formats that are left as they are: making them again gains little or nothing. */
    private val EFFICIENT = setOf(MimeTypes.VIDEO_H265, MimeTypes.VIDEO_AV1, MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_DOLBY_VISION)
    private const val MOMENTS = 4

    /** What a file is, read from the file: all of it in [bytes], its picture track in [videoBytes]. */
    data class Facts(val bytes: Long, val videoBytes: Long, val seconds: Double, val width: Int, val height: Int, val fps: Double, val mime: String)

    /**
     * What earlier looks read of each file, by file name, so that a look reads only the files that are new or changed
     * since: an entry holds while its file keeps the size it had. A file that couldn't be read is kept as such (no
     * picture, no length), so that it isn't read again every time either.
     */
    internal object Known {
        private fun file(ctx: Context) = File(ctx.filesDir, "smaller-known.tsv")

        /** The entry for [name] when its file still has [bytes]; null when the file has to be read. */
        fun of(known: Map<String, Facts>, name: String, bytes: Long?): Facts? = known[name]?.takeIf { bytes != null && it.bytes == bytes }

        /** What a file of [bytes] that couldn't be read is kept as. */
        fun unreadable(bytes: Long) = Facts(bytes, 0, 0.0, 0, 0, 0.0, "")

        /** One line a file: its name and its facts, split by tabs. */
        fun encode(known: Map<String, Facts>): String = buildString {
            for ((name, f) in known) {
                if ((name + f.mime).any { it == '\t' || it == '\n' || it == '\r' } || name.isEmpty()) continue
                append(name).append('\t').append(f.bytes).append('\t').append(f.videoBytes).append('\t').append(f.seconds).append('\t')
                    .append(f.width).append('\t').append(f.height).append('\t').append(f.fps).append('\t').append(f.mime).append('\n')
            }
        }

        fun decode(text: String): Map<String, Facts> = buildMap {
            for (line in text.lineSequence()) {
                val p = line.split('\t')
                if (p.size != 8 || p[0].isEmpty()) continue
                runCatching { Facts(p[1].toLong(), p[2].toLong(), p[3].toDouble(), p[4].toInt(), p[5].toInt(), p[6].toDouble(), p[7]) }.getOrNull()?.let { put(p[0], it) }
            }
        }

        fun read(ctx: Context): Map<String, Facts> = runCatching { file(ctx).takeIf { it.exists() }?.readText()?.let(::decode) }.getOrNull().orEmpty()

        fun write(ctx: Context, known: Map<String, Facts>) {
            runCatching {
                val f = file(ctx)
                val next = File(f.path + ".new")
                next.writeText(encode(known))
                if (!next.renameTo(f)) { f.delete(); check(next.renameTo(f)) }
            }.onFailure { AppLog.w("What Make smaller read couldn't be kept", it) }
        }
    }

    /** How a list of clips is ordered: by what each would free at the level, or by the size of its file. */
    enum class Rank(val label: String) { Frees("Most freed"), Size("Largest") }

    /** What [l] would convert among [items], the first first by [by]. */
    fun ranked(items: List<Item>, l: Level, by: Rank): List<Item> =
        items.filter { leave(l, it.name, it.facts, it.before) == null }.sortedByDescending { i ->
            val f = i.facts!!
            if (by == Rank.Size) f.bytes else f.bytes - estimate(l, f)
        }

    /** The clips left out when only the first [n] of [ranked] are kept. */
    fun beyond(ranked: List<Item>, n: Int): Set<String> = ranked.drop(n).mapTo(HashSet()) { it.clip.id }

    /**
     * The data rate a picture of this size is given at [l]. A smaller picture needs more per pixel to look the same and a
     * faster one less per frame: the usual rule of thumb (three quarters power of the pixels, square root of the frame rate).
     */
    fun targetBps(l: Level, width: Int, height: Int, fps: Double): Int {
        val pixels = (width.toDouble() * height).coerceAtLeast(1.0)
        return (l.mbit * 1_000_000 * (pixels / (1920.0 * 1080.0)).pow(0.75) * sqrt(fps.coerceIn(10.0, 60.0) / 30.0)).roundToInt().coerceAtLeast(100_000)
    }

    /** About what [f] takes once made smaller at [l]: its picture at the level's rate and what encoders add to that, the rest of the file as it is. */
    fun estimate(l: Level, f: Facts): Long =
        (targetBps(l, f.width, f.height, f.fps) * l.over * f.seconds / 8).toLong() + (f.bytes - f.videoBytes).coerceAtLeast(0)

    /** Why a clip keeps its file. The first four are known before anything is converted. */
    enum class Why(val label: String) {
        Small("already small"), Before("made smaller before"), Format("another format"), Unreadable("couldn't be read"),
        NotSmaller("didn't get small enough"), Picture("picture came out wrong"), Failed("couldn't be converted"), Declined("kept")
    }

    /** Why the file [name] is left alone at [l], or null when it is worth converting. [before]: it was made smaller already. */
    fun leave(l: Level, name: String, f: Facts?, before: Boolean): Why? = when {
        f == null || f.bytes <= 0 || f.seconds <= 0 || f.width <= 0 || f.height <= 0 -> Why.Unreadable
        before -> Why.Before
        // What comes out is an MP4 that keeps the file's name.
        !name.endsWith(".mp4", ignoreCase = true) || f.mime in EFFICIENT -> Why.Format
        estimate(l, f) > f.bytes * (1 - MIN_SAVING) -> Why.Small
        else -> null
    }

    /** Why a result of [after] bytes may not replace an original of [before], or null when it may. [db]: how close its picture stayed; null = not measured. */
    fun refuse(before: Long, after: Long, db: Double?): Why? = when {
        after <= 0 || after > before * (1 - MIN_SAVING) -> Why.NotSmaller
        db == null || db < FLOOR_DB -> Why.Picture
        else -> null
    }

    /** Whether this one is shown and asked about. One that can't be fetched again always is. */
    fun asks(forAll: Boolean, irreplaceable: Boolean) = !forAll || irreplaceable

    /** A saved video that was looked at. [irreplaceable]: an edit, a file of your own, or a clip its site no longer has. */
    data class Item(val clip: Clip, val name: String, val uri: Uri, val facts: Facts?, val before: Boolean, val irreplaceable: Boolean)

    /** What a level does to what was looked at: [convert] clips of [now] bytes become about [after]; [ask] of them are asked about one by one. */
    data class Sum(val convert: Int, val now: Long, val after: Long, val ask: Int, val left: Map<Why, Int>) {
        val frees get() = (now - after).coerceAtLeast(0)
    }

    fun sum(items: List<Item>, l: Level): Sum {
        var n = 0; var now = 0L; var after = 0L; var ask = 0
        val left = HashMap<Why, Int>()
        for (i in items) {
            val why = leave(l, i.name, i.facts, i.before)
            if (why != null) { left[why] = (left[why] ?: 0) + 1; continue }
            n++; now += i.facts!!.bytes; after += estimate(l, i.facts)
            if (i.irreplaceable) ask++
        }
        return Sum(n, now, after, ask, left)
    }

    /** "12 already small, 3 made smaller before". */
    fun reasons(left: Map<Why, Int>): String = Why.entries.mapNotNull { w -> left[w]?.takeIf { it > 0 }?.let { "%,d %s".format(it, w.label) } }.joinToString(", ")

    enum class Phase { Idle, Looking, Ready, Working, Done }
    enum class Reply { Yes, No, Cancel }

    /** One result waiting for an answer: [made] against [original]. [more]: how many come after it. */
    data class Ask(val clip: Clip, val original: Uri, val made: File, val before: Long, val after: Long, val db: Double, val irreplaceable: Boolean, val more: Int)

    data class State(
        val phase: Phase = Phase.Idle,
        /** While looking: how many of [total] files were looked at, and how many of those had to be [read] (the rest were known). */
        val looked: Int = 0, val total: Int = 0, val read: Int = 0, val items: List<Item> = emptyList(),
        val level: Level? = null,
        /** While working: [done] of [todo], and how far the one in work is (0..100). */
        val done: Int = 0, val todo: Int = 0, val part: Int = 0,
        val replaced: Int = 0, val freed: Long = 0, val left: Map<Why, Int> = emptyMap(),
        val ask: Ask? = null, val message: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile private var waiting: CompletableDeferred<Pair<Reply, Boolean>>? = null

    val busy get() = job?.isActive == true

    fun stop() { job?.cancel() }
    /** Back to nothing, once nothing runs. */
    fun clear() { if (!busy) _state.value = State() }

    /** The answer to [State.ask]. [all]: with Yes, the rest is replaced without asking; with No, the rest is left as it is. */
    fun answer(reply: Reply, all: Boolean) { waiting?.complete(reply to all) }

    /** Reads the saved videos among [ids]: what each takes now, so that every level can say what it would free. */
    @Synchronized fun look(ctx: Context, ids: kotlin.collections.Collection<String>) {
        if (busy) return
        val app = ctx.applicationContext
        val lib = app.library
        val want = ids.toSet()
        val s = lib.state.value
        val clips = s.clips.filter { it.id in want && !it.isImage && (it.id in s.saved || it.copyFile != null) }
        // Said at once, so that what shows the run never finds it not begun.
        _state.value = State(Phase.Looking, total = clips.size)
        job = scope.launch {
            val items = ArrayList<Item>()
            val known = HashMap<String, Facts>()
            var read = 0
            try {
                withContext(Dispatchers.IO) {
                    known += Known.read(app)
                    val rows = lib.smallerRows()
                    for (c in clips) {
                        ensureActive()
                        val found = lib.localFile(c)
                        val name = c.copyFile ?: found?.second?.fileName(c.id)
                        if (found != null && name != null) {
                            val bytes = sizeOf(app, found.first)
                            val facts = Known.of(known, name, bytes) ?: run {
                                read++
                                (runCatching { probe(app, found.first) }.getOrNull() ?: bytes?.let(Known::unreadable))?.also { known[name] = it }
                            }
                            val usable = facts?.takeIf { it.seconds > 0 }
                            items += Item(c, name, found.first, usable, usable != null && rows[name]?.after == usable.bytes, c.isCopy || s.reach(c) == false)
                        }
                        _state.update { it.copy(looked = it.looked + 1, read = read) }
                    }
                }
                AppLog.i("Make smaller: looked at %,d clips, read %,d of them, the rest were known".format(clips.size, read))
                _state.update { it.copy(phase = Phase.Ready, items = items) }
            } catch (e: CancellationException) {
                _state.value = State()
                throw e
            } finally {
                // What was read is kept, also when the look was stopped; files of clips that are gone are forgotten.
                if (read > 0 || known.isNotEmpty()) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    val names = lib.state.value.clips.flatMapTo(HashSet()) { c -> listOfNotNull(c.copyFile) + Quality.entries.map { it.fileName(c.id) } }
                    known.keys.retainAll(names)
                    Known.write(app, known)
                }
            }
        }
    }

    /** Converts what [level] finds worth converting among what was looked at, but for the clips in [skip]. What is replaced stays replaced when the run is stopped. */
    @Synchronized fun start(ctx: Context, level: Level, skip: Set<String> = emptySet()) {
        if (busy) return
        val before = _state.value
        if (before.phase != Phase.Ready) return
        val app = ctx.applicationContext
        val lib = app.library
        val chosen = before.items.filter { it.clip.id !in skip }
        val todo = chosen.filter { leave(level, it.name, it.facts, it.before) == null }
        val left = HashMap(sum(chosen, level).left)
        _state.value = before.copy(phase = Phase.Working, level = level, todo = todo.size, done = 0, part = 0, replaced = 0, freed = 0, left = left.toMap(), ask = null, message = null)
        job = scope.launch {
            val work = File(app.cacheDir, "smaller").apply { deleteRecursively(); mkdirs() }
            var message: String? = null
            var forAll = false
            var replaced = 0
            var encoder: String? = null
            try {
                for ((index, item) in todo.withIndex()) {
                    ensureActive()
                    val f = item.facts!!
                    val out = File(work, "out.mp4").apply { delete() }
                    // The result is written here and then once more next to the original, before the original goes.
                    if (work.usableSpace < estimate(level, f) * 5 / 2 + 16_000_000) { message = "Not enough free room to go on"; break }
                    _state.update { it.copy(part = 0) }
                    val limit = (f.seconds * 20_000).toLong().coerceAtLeast(120_000)
                    val made = withTimeoutOrNull(limit) {
                        runCatching { Codecs.alone { BatteryUse.during(BatteryUse.Kind.Convert, clips = 1, video = true) { encode(app, item.uri, targetBps(level, f.width, f.height, f.fps), out) { p -> _state.update { it.copy(part = p) } } } } }
                    }
                    (made?.exceptionOrNull() as? CancellationException)?.let { throw it }
                    val result = made?.getOrNull()
                    var db: Double? = null
                    var why: Why? = when {
                        // Another format, or another picture size than the original's: not what was asked for.
                        result == null || result.videoMimeType != MIME || result.width.toLong() * result.height != f.width.toLong() * f.height -> Why.Failed
                        // The size first: a file that is not smaller needs no measuring.
                        refuse(f.bytes, out.length(), 99.0) != null -> Why.NotSmaller
                        else -> { db = BatteryUse.during(BatteryUse.Kind.Convert) { withContext(Dispatchers.IO) { picture(app, item.uri, out, f) } }; refuse(f.bytes, out.length(), db) }
                    }
                    when {
                        made == null -> AppLog.w("A clip took too long to make smaller")
                        made.exceptionOrNull() != null -> AppLog.w("A clip couldn't be made smaller", made.exceptionOrNull())
                        why == Why.Failed -> AppLog.w("A clip came out as ${result?.videoMimeType} ${result?.width}×${result?.height}, not $MIME ${f.width}×${f.height}")
                    }
                    encoder = result?.videoEncoderName ?: encoder
                    var last = false
                    if (why == null && asks(forAll, item.irreplaceable)) {
                        val reply = CompletableDeferred<Pair<Reply, Boolean>>()
                        waiting = reply
                        _state.update { it.copy(ask = Ask(item.clip, item.uri, out, f.bytes, out.length(), db ?: 0.0, item.irreplaceable, todo.size - index - 1)) }
                        val (r, all) = try { reply.await() } finally { waiting = null; _state.update { it.copy(ask = null) } }
                        when (r) {
                            Reply.Yes -> if (all) forAll = true
                            Reply.No -> { why = Why.Declined; last = all }
                            Reply.Cancel -> { why = Why.Declined; last = true }
                        }
                    }
                    if (why == null) {
                        val size = out.length()
                        try {
                            withContext(Dispatchers.IO) {
                                val recipe = lib.recipeAfter(item.clip, null)
                                val name = lib.replaceFile(item.clip, out)
                                recipe?.let { lib.noteEdit(name, size, it) }
                                lib.noteSmaller(SmallerRow(name, level.ordinal, f.bytes, size, System.currentTimeMillis()))
                            }
                            replaced++
                            _state.update { it.copy(replaced = it.replaced + 1, freed = it.freed + (f.bytes - size)) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            AppLog.e("A smaller file couldn't be put in place", e)
                            why = Why.Failed
                        }
                    }
                    if (why != null) left[why] = (left[why] ?: 0) + 1
                    out.delete()
                    _state.update { it.copy(done = it.done + 1, left = left.toMap()) }
                    if (last) { message = "Stopped"; break }
                }
            } catch (e: CancellationException) {
                message = "Stopped"
                throw e
            } catch (e: Exception) {
                AppLog.e("Making clips smaller stopped", e)
                message = "Stopped: ${e.message?.take(80) ?: e.javaClass.simpleName}"
            } finally {
                waiting = null
                work.deleteRecursively()
                if (replaced > 0) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { runCatching { lib.measure() } }
                _state.update { it.copy(phase = Phase.Done, ask = null, message = message) }
                val s = _state.value
                AppLog.i("Made smaller (${level.label}): ${s.replaced} of ${s.todo} replaced, ${Format.size(s.freed)} freed" +
                    (reasons(s.left).takeIf { it.isNotEmpty() }?.let { "; $it" } ?: "") + (encoder?.let { "; $it" } ?: ""))
            }
        }
    }

    /** How many bytes the file takes, or null when it can't be opened. */
    private fun sizeOf(ctx: Context, uri: Uri): Long? = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull()

    /** What a file takes and what its picture track is, read from the file itself. */
    internal fun probe(ctx: Context, uri: Uri): Facts? {
        val bytes = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: return null
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return null
            val f = ex.getTrackFormat(track)
            ex.selectTrack(track)
            var video = 0L; var first = -1L; var last = 0L; var n = 0
            while (true) {
                val t = ex.sampleTime
                if (t < 0) break
                video += ex.sampleSize.coerceAtLeast(0)
                if (first < 0 || t < first) first = t
                if (t > last) last = t
                n++
                if (!ex.advance()) break
            }
            if (n < 2 || last <= first) return null
            val fps = ((n - 1) * 1_000_000.0 / (last - first)).coerceIn(1.0, 240.0)
            fun int(key: String) = if (f.containsKey(key)) f.getInteger(key) else 0
            return Facts(bytes, video, (last - first) / 1e6 + 1 / fps, int(MediaFormat.KEY_WIDTH), int(MediaFormat.KEY_HEIGHT), fps, f.getString(MediaFormat.KEY_MIME).orEmpty())
        } finally { ex.release() }
    }

    /**
     * How close [made]'s picture stayed to [original]'s: PSNR in decibels over a few moments spread across the clip
     * (see [FormatTrial]). Each moment is compared with the original there and one frame to either side, since a file
     * that was made again can sit a frame off. Null when too few of the moments could be read.
     */
    internal fun picture(ctx: Context, original: Uri, made: File, f: Facts): Double? {
        val a = MediaMetadataRetriever()
        val b = MediaMetadataRetriever()
        try {
            a.setDataSource(ctx, original)
            b.setDataSource(made.path)
            val length = (f.seconds * 1e6).toLong()
            val step = (1_000_000 / f.fps).toLong().coerceIn(8_000, 200_000)
            val mse = (0 until MOMENTS).mapNotNull { i ->
                val t = (length * (2 * i + 1) / (2 * MOMENTS)).coerceAtLeast(step)
                val mine = FormatTrial.luma(b, t, null) ?: return@mapNotNull null
                listOf(t - step, t, t + step).mapNotNull { FormatTrial.luma(a, it, mine) }.minOfOrNull { FormatTrial.difference(it.y, mine.y) }
            }
            return if (mse.size <= MOMENTS / 2) null else FormatTrial.decibels(mse.average())
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { a.release() }
            runCatching { b.release() }
        }
    }

    /** Makes [uri] again in H.265 at [bps]: the same picture size, the sound as it is. */
    private suspend fun encode(app: Context, uri: Uri, bps: Int, out: File, onProgress: (Int) -> Unit): ExportResult = coroutineScope {
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri)).build()
        // Transformer wants a thread with a message loop; the conversion itself runs on its own threads.
        withContext(Dispatchers.Main) {
            val transformer = Transformer.Builder(app)
                .setVideoMimeType(MIME)
                .setMuxerFactory(ClipExporter.compact())
                .setAssetLoaderFactory(Codecs.loader(app))
                .setEncoderFactory(DefaultEncoderFactory.Builder(app)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bps).build())
                    .build())
                .build()
            val ticker = launch {
                val holder = ProgressHolder()
                while (true) {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                    delay(250)
                }
            }
            try {
                suspendCancellableCoroutine { cont ->
                    transformer.addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, result: ExportResult) { cont.resume(result) }
                        override fun onError(composition: Composition, result: ExportResult, e: ExportException) { cont.resumeWithException(e) }
                    })
                    // A time limit fires on a timer thread; Transformer only takes calls on the thread it was built on.
                    cont.invokeOnCancellation { ClipExporter.onMain { runCatching { transformer.cancel() } } }
                    transformer.start(edited, out.path)
                }
            } finally {
                ticker.cancel()
            }
        }
    }
}
