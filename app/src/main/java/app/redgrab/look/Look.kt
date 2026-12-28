package app.redgrab

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import coil3.SingletonImageLoader
import coil3.decode.BitmapFactoryDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.size.Size
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * What the picture check sees: a picture or a sentence as 512 numbers (of length 1 together), alike for things that are alike.
 * What is made of them is in [LookHeads]. Nothing here ever throws: null means that it couldn't be looked at now.
 * Off the screen nothing is looked at: whoever asks waits until the app is back.
 */
interface Looker {
    /** The clip's preview picture. */
    suspend fun picture(c: Clip): FloatArray?
    /** Up to three moments of the clip's video, at [MOMENTS] of its length. Empty for a picture post, or when the video can't be read in time. Null: not now, and nothing may be made of that. */
    suspend fun moments(c: Clip): List<FloatArray>?
    /** The same, but no further than until [enough] is said of what there is so far. Asked again it goes on from there: null when more was wanted and none could be had. */
    suspend fun moments(c: Clip, enough: (List<FloatArray>) -> Boolean): List<FloatArray>? = moments(c)
    /** A sentence, as it stands. The first one has the words half of the model fetched ([LookHalf.Words]): null until that is there. */
    suspend fun sentence(s: String): FloatArray?
}

/** Where in a clip the moments are taken, as a share of its length: where the cut-offs were measured. The one that tells the most comes first. */
val MOMENTS = doubleArrayOf(.37, .12, .62)

/** The picture check on this phone. All of it runs here; neither pictures nor descriptions are sent anywhere. */
object PictureCheck {
    /** A made-up one for tests. */
    @Volatile var forTests: Looker? = null
    @Volatile private var made: PhoneLooker? = null
    @Volatile private var nets: List<LookNet<*>> = emptyList()
    /** How fast it is, in this run of the app. */
    val pace = LookPace()
    private var openPicture: (File) -> LookEngine<FloatArray> = ::PictureEngine
    private var openWords: (File) -> LookEngine<LongArray> = ::WordsEngine
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, t -> AppLog.w("Picture check: ${t.javaClass.simpleName}") })

    /** Whether clips can be looked at now: the library fits this phone and the picture half of the model is there. The words half may be missing. */
    fun ready(ctx: Context): Boolean = forTests != null || LookModel.file(ctx) != null

    fun of(ctx: Context): Looker = forTests ?: made ?: synchronized(this) { made ?: make(ctx.applicationContext).also { made = it } }

    /** Opens the model while a list is still loading, if there is one to open. */
    suspend fun warm(ctx: Context) { if (forTests == null && LookModel.file(ctx) != null) { of(ctx); warm?.invoke() } }
    @Volatile private var warm: (suspend () -> Unit)? = null

    /** Lets go of the model's memory once the picture being looked at is done. It opens again when it is needed. */
    suspend fun close() { for (n in nets) n.close() }

    /** As when the app has just started, with stand-ins for the model. */
    internal fun restartForTests(words: (File) -> LookEngine<LongArray> = ::WordsEngine, picture: (File) -> LookEngine<FloatArray> = ::PictureEngine) {
        openPicture = picture; openWords = words; made = null; nets = emptyList(); pace.forget()
    }

    private fun make(app: Context): PhoneLooker {
        val turn = LookTurn()
        // Off the screen the rest of a list waits: looking at it would open the model again at once.
        fun <Q> net(half: LookHalf, needs: Long, idleMs: Long, open: (File) -> LookEngine<Q>, waited: (Long) -> Unit = {}, took: (Long) -> Unit = {}) =
            LookNet(scope, { LookModel.file(app, half) }, open, { roomy(app, needs) }, LookModel.guard(app, half), { RedGrabApp.front.first { it } }, idleMs, turn = turn, here = { RedGrabApp.inFront }, waited = waited, took = took)
        val picture = net(LookHalf.Picture, NEEDS_PICTURE, 60_000, openPicture, pace::waited, pace::look)
        // Asked a handful of things when a description is added, and then not for days.
        val words = net(LookHalf.Words, NEEDS_WORDS, 10_000, openWords)
        nets = listOf(picture, words); warm = picture::warm
        // Both when the app leaves the screen and when Android runs short: at either moment this much memory is what gets an app closed.
        // (Android itself doesn't say that the app has left while a download or a backup goes on.)
        scope.launch { RedGrabApp.front.collect { if (it) pace.back(SystemClock.elapsedRealtime()) else { pace.left()?.let { l -> AppLog.i("Picture check: $l") }; close() } } }
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) { scope.launch { close() } }
            @Deprecated("Deprecated in Java") override fun onLowMemory() = onTrimMemory(0)
            override fun onConfigurationChanged(c: Configuration) {}
        })
        return PhoneLooker(app, scope, picture, words, { LookModel.wordsWanted(app) }, pace) { LookModel.file(app, it) != null }
    }

    /** Opening the model where there is no room for it would get the app closed instead of an error. */
    private fun roomy(app: Context, needs: Long): Boolean {
        val m = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return !m.lowMemory && m.availMem - m.threshold > needs
    }
    /** Measured on the computer: the picture half takes 170 MB while open, the words half 105 MB, within a second. */
    private const val NEEDS_PICTURE = 220L shl 20
    private const val NEEDS_WORDS = 200L shl 20
}

/** One half of the model, opened ([LookHalf]). Closing it gives back its memory. */
internal interface LookEngine<Q> : AutoCloseable {
    /** The 512 numbers for [q]. */
    fun run(q: Q): FloatArray
}

/** The picture half: a picture as [Squash.toInput] makes it. */
internal class PictureEngine(file: File) : OrtEngine<FloatArray>(file, "image", "image_embeddings") {
    override fun tensor(q: FloatArray): OnnxTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(q), Squash.SIDE.toLong().let { longArrayOf(1, 3, it, it) })
}

/** The words half: a sentence as [Bpe.ids] makes it, from the start mark to the end mark. */
internal class WordsEngine(file: File) : OrtEngine<LongArray>(file, "text", "text_embeddings") {
    override fun tensor(q: LongArray): OnnxTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(q), longArrayOf(1, q.size.toLong()))
}

/** The real ones. Each half has one [input] and one [output], under the names .github/look/make-model.py gives them. */
internal abstract class OrtEngine<Q>(file: File, private val input: String, private val output: String) : LookEngine<Q> {
    protected val env: OrtEnvironment = OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR).apply { runCatching { setTelemetry(false) } }
    private val session = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(4)
        // Its threads would go on running for a while after each picture, in case another comes: three times the work, measured, for no gain.
        o.addConfigEntry("session.intra_op.allow_spinning", "0")
        env.createSession(file.path, o)
    }

    protected abstract fun tensor(q: Q): OnnxTensor

    override fun run(q: Q): FloatArray = tensor(q).use { t ->
        session.run(mapOf(input to t), setOf(output)).use { r ->
            val b = (r[0] as OnnxTensor).floatBuffer
            FloatArray(b.remaining()).also { b.get(it) }
        }
    }

    override fun close() = session.close()
}

/**
 * Keeps one half of the model open while there is work and closes it after a while without. One question at a time ([turn] is
 * shared by both halves), never on the caller's thread. What goes wrong ends as null: a library that doesn't start turns the
 * check off, a damaged file is removed. [took] hears how many ms each answer took the model alone.
 */
internal class LookNet<Q>(private val scope: CoroutineScope, private val file: () -> File?, private val open: (File) -> LookEngine<Q>, private val roomy: () -> Boolean, private val guard: Guard,
                          val awake: suspend () -> Unit = {}, private val idleMs: Long = 60_000, private val restMs: Long = 30_000, private val turn: LookTurn = LookTurn(), private val here: () -> Boolean = { true }, private val waited: (Long) -> Unit = {}, private val took: (Long) -> Unit = {}) {

    /** What has to be known beyond this run of the app. */
    interface Guard {
        /** Before the model is opened. A crash inside the library can't be caught: this is how the next start knows of it. */
        fun opening()
        /** It answered, or failed in a way the app can deal with: no crash. */
        fun survived()
        /** Opened ahead of the first question, and that went well: what [opening] noted just now is taken back, and nothing from before. */
        fun unused() {}
        /** It can't be opened. True when its file is sound, and the file isn't the reason. */
        suspend fun sound(): Boolean
        /** The first answer of [file] since it was opened. */
        fun answered(file: File) {}
        /** It failed again and again. True when there is another file to go on with. */
        fun instead(): Boolean = false
        /** The library doesn't start on this phone. */
        fun refuse()
    }

    @Volatile private var engine: LookEngine<Q>? = null
    /** What [engine] was opened from. */
    private var from: File? = null
    private var idle: Job? = null
    /** Whether [Guard.survived] has been said of the model that is open. */
    private var proven = false
    /** Whether [Guard.opening] was said of it. */
    private var noted = false
    private var failures = 0
    @Volatile private var notBefore = System.nanoTime()
    private var short = false
    @Volatile private var off = false
    /** Just failed. */
    val resting: Boolean get() = off || System.nanoTime() - notBefore < 0
    /** Whether anything is worth fetching for it now: not while it rests, nor where there is no room to open it. */
    val able: Boolean get() = !resting && (engine != null || roomy())

    /** Waits for [awake] first: while the app is away nothing is opened. */
    suspend fun run(q: Q): FloatArray? = withContext(Dispatchers.IO) {
        val rank = currentCoroutineContext()[Wanted]?.rank ?: { 0 }
        var said: Said?
        do {
            awake()
            val came = System.nanoTime()
            // Its turn may come when the app has left and the model is closed. Opened then, it would stay open unseen: it waits for the app once more.
            said = turn.take(rank) { if (engine == null && !here()) null else { waited((System.nanoTime() - came) / 1_000_000); Said(answer(q)) } }
        } while (said == null)
        said.v
    }
    private class Said(val v: FloatArray?)

    /** (Timed without the wait for its turn: what it takes of the battery, see [BatteryUse].) */
    private suspend fun answer(q: Q): FloatArray? = BatteryUse.during(BatteryUse.Kind.PictureCheck) {
        idle?.cancel()
        val e = engine ?: opened() ?: return@during null
        if (!proven && !noted) { guard.opening(); noted = true }
        try {
            val began = System.nanoTime()
            // (An answer that is no number is none: a phone on which that is all there is needs the other file as well.)
            (toOne(e.run(q)) ?: throw ArithmeticException()).also { failures = 0; took((System.nanoTime() - began) / 1_000_000); if (!proven) from?.let(guard::answered) }
        } catch (t: Throwable) {
            AppLog.w("Picture check: failed (${t.javaClass.simpleName})")
            shut(); failed(t); null
        } finally {
            if (!proven) { proven = true; guard.survived() }
            if (engine != null) idle = scope.launch { delay(idleMs); close() }
        }
    }

    /** After those that wait already, or they would open it again at once; not after more than [CLOSE_MS] of them, though. */
    suspend fun close() = withContext(Dispatchers.IO) {
        val from = System.nanoTime()
        turn.take({ if (System.nanoTime() - from > CLOSE_MS * 1_000_000) Int.MIN_VALUE else Int.MAX_VALUE }) { idle?.cancel(); shut() }
    }

    /** Opens it ahead of the first question. (Open and unused is no crash when the app ends: what is noted of [Guard.opening] waits for the first picture.) */
    suspend fun warm() { withContext(Dispatchers.IO) { awake(); turn.take({ Int.MIN_VALUE }) {
        // (All of it inside: when whoever asked has left meanwhile, nothing after that is reached.)
        if (engine == null && here()) BatteryUse.during(BatteryUse.Kind.PictureCheck) { if (opened() != null) { guard.unused(); noted = false; idle = scope.launch { delay(idleMs); close() } } }
    } } }

    private fun shut() { runCatching { engine?.close() }; engine = null }

    /** Not again for a while; after the third time in a row not at all until the app starts again. Too little memory passes, so that never counts. */
    private fun failed(t: Throwable) {
        notBefore = System.nanoTime() + restMs * 1_000_000
        if (t is OutOfMemoryError || ++failures < 3) return
        // (Another file may have come since this one was opened: then that is the one to go on with.)
        val next = file()
        if (next != null && next != from || guard.instead()) { failures = 0; notBefore = System.nanoTime() } else { off = true; guard.refuse() }
    }

    private suspend fun opened(): LookEngine<Q>? {
        if (resting) return null
        val f = file() ?: return null
        if (!roomy()) { if (!short) { short = true; AppLog.i("Picture check: too little free memory for now") }; return null }
        short = false
        // (How often the one before failed is no fault of this one.)
        if (f != from) { from = f; failures = 0 }
        val began = System.nanoTime()
        return try {
            guard.opening(); noted = true
            open(f).also { engine = it; proven = false; AppLog.i("Picture check: opened in ${(System.nanoTime() - began) / 1_000_000} ms") }
        } catch (t: Throwable) {
            AppLog.w("Picture check: can't be opened (${t.javaClass.simpleName})")
            guard.survived()
            when {
                t is LinkageError -> { off = true; guard.refuse() }
                // Finished even when whoever asked has stopped waiting: else it would be opened, and checked, for each of them again.
                t is OutOfMemoryError || withContext(NonCancellable) { guard.sound() } -> failed(t)
            }
            null
        }
    }

    private companion object { const val CLOSE_MS = 2_000L }

    private fun toOne(v: FloatArray): FloatArray? {
        var s = 0.0; for (x in v) s += x.toDouble() * x
        val l = sqrt(s)
        return if (l > 1e-9 && l.isFinite()) FloatArray(v.size) { (v[it] / l).toFloat() } else null
    }
}

/** The real [Looker]. What was seen of the last clips is remembered, so that going back to a list costs nothing. */
internal class PhoneLooker(private val ctx: Context, private val scope: CoroutineScope, private val net: LookNet<FloatArray>, private val words: LookNet<LongArray>,
                           private val wordsWanted: () -> Unit = {}, private val pace: LookPace = LookPace(), private val ready: (LookHalf) -> Boolean) : Looker {
    private val stills = Recent<FloatArray>(4000)
    private val films = Recent<Film>(1000)
    private val said = Recent<FloatArray>(100)
    /** When a video was read and nothing came of it: it isn't read again for a while. */
    private val vain = Recent<Long>(1000)
    private val asked = OneEach(); private val filmed = OneEach()
    /** Few at a time: each holds a whole picture in memory while it waits for its turn. */
    private val loads = Semaphore(3)
    private val reads = Semaphore(3)
    private val bpe by lazy {
        // Android's tools may unpack a ".gz" while building, and drop the ending.
        Bpe.read(runCatching { ctx.assets.open(Bpe.ASSET) }.getOrElse { ctx.assets.open(Bpe.ASSET.removeSuffix(".gz")) }.buffered())
    }

    override suspend fun picture(c: Clip): FloatArray? = stills[c.id] ?: quietly(null) {
        val address = c.thumb
        if (address == null || !ready(LookHalf.Picture)) null
        else asked.of(c.id) { stills[c.id] ?: loads.withPermit { net.awake(); val from = System.nanoTime(); withTimeoutOrNull(SLOW) { preview(address) }?.let { input(it) }?.also { pace.load(since(from)) } }
            ?.let { net.run(it) }?.also { stills[c.id] = it; pace.still(); BatteryUse.did(BatteryUse.Kind.PictureCheck) } }
    }

    override suspend fun moments(c: Clip): List<FloatArray>? = moments(c) { false }
    override suspend fun moments(c: Clip, enough: (List<FloatArray>) -> Boolean): List<FloatArray>? = films[c.id]?.said(enough) ?: quietly(null) {
        val address = video(c)
        if (address == null) emptyList()
        else if (!ready(LookHalf.Picture)) null
        else filmed.of(c.id) { films[c.id]?.said(enough) ?: reads.withPermit {
            net.awake()
            val had = films[c.id]?.seen.orEmpty()
            // (Too few is no answer. Whoever asked would take what they leave open for seen.)
            if (!net.able) return@withPermit null
            if (had.isEmpty() && vain[c.id]?.let { System.nanoTime() - it < AGAIN } == true) return@withPermit had
            val out = ArrayList(had); var whole = true; var done = false
            val looked = ArrayList<Pair<Bitmap, FloatArray>>()
            // Each is looked at while the next one is being read.
            val left = frames(address, c.duration, MOMENTS.drop(had.size).toDoubleArray(), inVain = { if (had.isEmpty()) vain[c.id] = System.nanoTime() }) { b ->
                // A clip with few places to start from gives one picture for two moments. It counts twice, as it did where the cut-offs were measured.
                val v = looked.firstOrNull { it.first.sameAs(b) }?.second ?: net.run(input(b))
                if (v == null) whole = false else { out += v; looked += b to v; done = enough(out) }
                whole && !done
            }
            // Fewer because the model gave up half way, or none of the rest: that isn't kept, and is no answer.
            if (!whole || left == Left.Late && had.isNotEmpty() && out.size == had.size) null
            // The line broke off: what came is kept, and the rest is asked for again.
            else if (left == Left.Lost && out.isNotEmpty()) { films[c.id] = Film(out, false); null }
            // (Refused, it is judged by what came. With a new address there may be more of it, so that isn't noted as all.)
            else out.also { if (it.isNotEmpty()) { films[c.id] = Film(it, !done && left != Left.Refused); if (had.isEmpty()) pace.film() } }
        } }
    }

    /** Why no more of a video came: there is no more to be had, or enough was; the site doesn't give it (any more); the time was up; the line broke off. */
    private enum class Left { None, Refused, Late, Lost }

    /** The moments of a video that were looked at, and whether that is [all] there is to be had. */
    private class Film(val seen: List<FloatArray>, val all: Boolean) {
        /** Null: more of them are wanted. */
        fun said(enough: (List<FloatArray>) -> Boolean): List<FloatArray>? = seen.takeIf { all || it.size >= MOMENTS.size || enough(it) }
    }

    override suspend fun sentence(s: String): FloatArray? = said[s] ?: quietly(null) {
        if (!ready(LookHalf.Words)) { wordsWanted(); null } else words.run(withContext(Dispatchers.IO) { bpe.ids(s) })?.also { said[s] = it }
    }

    private suspend fun <T> quietly(otherwise: T, what: suspend () -> T): T = try { what() } catch (e: CancellationException) { throw e } catch (t: Throwable) {
        AppLog.w("Picture check: ${t.javaClass.simpleName}"); otherwise
    }

    private fun since(from: Long) = (System.nanoTime() - from) / 1_000_000

    private suspend fun input(b: Bitmap): FloatArray = withContext(Dispatchers.Default) {
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        Squash.toInput(px, b.width, b.height)
    }

    /**
     * The preview as the site sends it, through the app's own loader: the tile that shows it afterwards finds it on the phone. Not
     * made smaller on the way (that is [Squash]'s work, and another way of doing it gives other scores), except for huge ones.
     */
    private suspend fun preview(address: String): Bitmap? = (SingletonImageLoader.get(ctx).execute(ImageRequest.Builder(ctx).data(address)
        .size(Size.ORIGINAL).maxBitmapSize(Size(MOST, MOST)).allowHardware(false).memoryCachePolicy(CachePolicy.DISABLED)
        .decoderFactory(BitmapFactoryDecoder.Factory()).build()) as? SuccessResult)?.image?.toBitmap() // the first picture of an animation

    /** The small video, else the only one there is. Streams in parts (HLS) can't be read this way. */
    private fun video(c: Clip): String? = c.sd ?: c.hd?.takeIf { c.fileExt in Clip.VIDEO_EXT }

    /** Hands on the pictures [at] these shares of its length as they come, from the nearest place before each that the video can be read from, until [each] has enough. What there is after [PATIENCE] is what it gets; [inVain] hears of data that came for nothing. */
    private suspend fun frames(address: String, seconds: Double, at: DoubleArray, inVain: () -> Unit, each: suspend (Bitmap) -> Boolean): Left {
        var left = Left.None; val got = Channel<Pair<Bitmap, Long>>(at.size); var n = 0; var read = 0L; var all = false
        val began = System.nanoTime()
        val film = RangedVideo(RedGifsApi.clientFor(ctx.userAgent), address, PATIENCE, piece = 32 * 1024, first = 3, more = 4, moments = at)
        // On its own: Android's reader can't be interrupted, only starved. The caller doesn't wait for it to notice.
        val job = scope.launch(Dispatchers.IO) { BatteryUse.during(BatteryUse.Kind.PictureCheck) {
            try {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(film)
                    fun number(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0
                    val us = (number(MediaMetadataRetriever.METADATA_KEY_DURATION).takeIf { it > 0 } ?: (seconds * 1000).toLong()) * 1000
                    val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(); val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
                    val how = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                    for (share in at) {
                        currentCoroutineContext().ensureActive()
                        val t = (us * share).toLong(); val from = MediaMetadataRetriever.OPTION_PREVIOUS_SYNC
                        val b = (if (maxOf(w, h) <= MOST) r.getFrameAtTime(t, from, how) else ChanFrames.fit(w, h, MOST).let { (fw, fh) -> r.getScaledFrameAtTime(t, from, fw, fh, how) }) ?: break
                        got.trySend(b to since(began))
                    }
                } finally { got.close(); runCatching { r.release() } }
            } catch (_: Throwable) { } finally { got.close() } // A video that can't be read has no moments; that is all there is to say.
        } }
        val end = scope.launch { delay(PATIENCE); film.close(); job.cancel(); got.close() }
        try { for ((b, ms) in got) { n++; read = ms; all = !each(b) || n == at.size; if (all) break }; if (!all) left = if (film.refused) Left.Refused else if (film.lost) Left.Lost else if (film.over) Left.Late else Left.None } finally { end.cancel(); film.close(); job.cancel() }
        // (One that was cut short says nothing about how long they take.)
        if (all) pace.read(read) else if (n == 0 && film.came > 0) inVain()
        return left
    }

    /** Who asks about a clip that is being looked at waits for what is found, instead of having it fetched and looked at twice. */
    private class OneEach {
        private class Turn { val lock = Mutex(); var users = 0 }
        private val turns = HashMap<String, Turn>()
        suspend fun <T> of(k: String, what: suspend () -> T): T {
            val t = synchronized(turns) { turns.getOrPut(k) { Turn() }.also { it.users++ } }
            try { return t.lock.withLock { what() } } finally { synchronized(turns) { if (--t.users == 0) turns.remove(k) } }
        }
    }

    /** The last [most] things asked for, by name. */
    private class Recent<T>(private val most: Int) {
        private val map = object : LinkedHashMap<String, T>(64, .75f, true) { override fun removeEldestEntry(e: Map.Entry<String, T>) = size > most }
        @Synchronized operator fun get(k: String): T? = map[k]
        @Synchronized operator fun set(k: String, v: T) { map[k] = v }
    }

    companion object {
        /** The longest side a picture is read at. */
        const val MOST = 1600
        /** How long a video may take. */
        const val PATIENCE = 6000L
        /** A preview that takes longer than this no longer keeps others waiting. */
        private const val SLOW = 15_000L
        /** Ten minutes, in ns. */
        private const val AGAIN = 600_000_000_000L
    }
}

/**
 * A video on a site, read where Android's reader asks for it, a piece at a time: its table of contents and a few pictures, not the
 * whole of it. It ends for good when it is closed, after [patience] ms, or once [most] bytes have come in. The first request brings
 * [first] pieces and any other [more]; with [moments] the table says how far each picture goes, and one request brings it whole. Nothing
 * is fetched ahead: side by side they share the line, so the first one, which settles most clips, would come later.
 */
internal class RangedVideo(private val http: OkHttpClient, private val address: String, patience: Long, private val piece: Int = 128 * 1024, private val most: Long = 4L shl 20,
                           private val first: Int = 1, private val more: Int = 1, private val moments: DoubleArray? = null) : MediaDataSource() {
    /** Pieces that come with one request: [n] of them from number [at] on. */
    private inner class Run(val at: Long, val n: Int) {
        private val task = FutureTask { fetch(at * piece, n * piece) }
        // Android asks on threads of its own: what comes in there is the picture check's, not the screen's in front.
        fun go() = BatteryUse.here(BatteryUse.Kind.PictureCheck) { task.run() }
        fun bytes(): ByteArray = try { task.get() } catch (e: ExecutionException) { throw e.cause as? IOException ?: IOException(e.cause) }
    }
    private val until = System.nanoTime() + patience * 1_000_000
    private val pieces = HashMap<Long, Run>()
    private val calls = HashSet<Call>()
    /** Where the pictures are that will be asked for. */
    @Volatile private var places = emptyList<LongRange>()
    @Volatile private var whole = -1L
    @Volatile var came = 0L; private set
    @Volatile private var closed = false
    val over get() = closed
    /** A request failed, with time left and not too much read: it is the line, not the video. */
    @Volatile var lost = false; private set
    /** The site doesn't give it (any more): asking again at this address won't change that. */
    @Volatile var refused = false; private set

    override fun getSize(): Long { if (whole < 0) having(0); return whole }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size <= 0) return 0
        if (position < 0 || position >= getSize()) return -1
        var n = 0
        while (n < size && position + n < whole) {
            val at = position + n; val r = having(at / piece); val b = r.bytes(); val from = (at - r.at * piece).toInt()
            val part = minOf(size - n, b.size - from)
            b.copyInto(buffer, offset + n, from, from + part); n += part
        }
        return n
    }

    /** Those of the [n] pieces from [no] on that nobody has asked for yet, up to the first that somebody has. */
    private fun ask(no: Long, n: Int): Run? { val free = (0 until n).takeWhile { no + it !in pieces }.size; return if (free == 0) null else Run(no, free).also { r -> repeat(free) { pieces[no + it] = r } } }

    /** Piece [no], fetched once: whoever needs one that is on its way waits for it. */
    private fun having(no: Long): Run {
        var mine = false
        // (All of a picture and no more, where it is known how far it goes.)
        val far = if (no == 0L) first else places.firstOrNull { no in it.first / piece..it.last / piece }?.let { (it.last / piece - no + 1).toInt() } ?: more
        val r = synchronized(pieces) { pieces[no] ?: ask(no, far)!!.also { mine = true } }
        if (mine) { r.go(); if (no == 0L && moments != null) try { places = FilmPlaces.of(r.bytes(), moments) } catch (_: IOException) {} }
        try { r.bytes() } catch (e: IOException) { if (!closed && came < most && System.nanoTime() < until) lost = true; closed = true; throw e }
        return r
    }

    private fun fetch(from: Long, bytes: Int): ByteArray {
        // (In ns: rounded down to ms, the request would end a moment before [until], and look like a broken line.)
        val left = until - System.nanoTime()
        if (closed || left <= 0 || came >= most) throw IOException("Not read any further")
        val c = http.newCall(Request.Builder().url(address).header("Range", "bytes=$from-${from + bytes - 1}").build()).also { it.timeout().timeout(left, TimeUnit.NANOSECONDS) }
        synchronized(calls) { calls += c }
        try {
            // Closed between the check above and now: nobody else would hang up.
            if (closed) throw IOException("Closed")
            return c.execute().use { r ->
                // Anything else would be the whole video.
                val range = r.header("Content-Range")
                if (r.code in 400..499 && r.code != 408 && r.code != 425 && r.code != 429) refused = true
                if (r.code != 206 || range?.startsWith("bytes $from-") != true) throw IOException("HTTP ${r.code}")
                val total = range.substringAfter('/', "").toLongOrNull() ?: throw IOException("No length")
                val want = minOf(bytes.toLong(), total - from).toInt()
                val b = r.body!!.byteStream().readNBytes(want)
                if (b.size < want) throw IOException("Cut short")
                synchronized(calls) { came += b.size; whole = total }
                b
            }
        } finally { synchronized(calls) { calls -= c } }
    }

    override fun close() { closed = true; synchronized(calls) { calls.toList() }.forEach { it.cancel() } }
}
