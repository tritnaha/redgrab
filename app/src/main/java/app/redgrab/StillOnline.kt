package app.redgrab

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Whether a saved clip could be had again from its site. A clip the site has deleted exists only on the phone:
 * that is worth knowing before anything is done to its file.
 */
object StillOnline {
    const val THERE = 1
    const val GONE = 2
    /** A clip that was there is asked about again after this long. One that is gone isn't asked about again. */
    const val FRESH_MS = 7 * 86_400_000L
    /** Between two questions to a site. */
    internal const val PAUSE_MS = 350L

    enum class Answer { There, Gone, Unknown }

    /** A file you imported: it never came from a site the app can ask. */
    fun ownFile(c: Clip) = "Imported" in c.sources || (c.copyOf ?: c.id).startsWith("imp-")

    /** What a refusal means. Only "not found" and "gone" say the clip was deleted; anything else says nothing. */
    fun read(e: Throwable): Answer =
        if (e is GoneException || (e is HttpException && (e.code == 404 || e.code == 410))) Answer.Gone else Answer.Unknown

    /** What the answer to a request for a clip's file means: [type] is its Content-Type. A page in place of the file says nothing. */
    fun readFile(code: Int, type: String?): Answer = when {
        code == 404 || code == 410 -> Answer.Gone
        code in 200..299 && type?.startsWith("text/", true) != true -> Answer.There
        else -> Answer.Unknown
    }

    /**
     * The clips to ask about now, in the library's order: saved ones and those kept online only, never asked about or last
     * seen longer ago than [FRESH_MS].
     */
    fun due(s: LibraryState, checks: Map<String, OnlineCheckRow>, now: Long): List<Clip> = s.originals.filter { c ->
        (c.id in s.saved || c.id in s.onlineOnly) && !ownFile(c) && c.id !in s.dead &&
            checks[c.id].let { it == null || (it.state == THERE && now - it.at > FRESH_MS) }
    }

    /** Asks the clip's site. RedGifs and FikFap say so themselves; elsewhere the clip's file is asked for (its first byte only). */
    suspend fun ask(ctx: Context, http: OkHttpClient, c: Clip): Answer = try {
        when (OnlineSource.of(c.id)) {
            OnlineSource.RedGifs -> if (withRedGifs(ctx) { it.clip(c.id) } != null) Answer.There else Answer.Unknown
            OnlineSource.FikFap -> if (FikFapApi(http).post(c.id.removePrefix(OnlineSource.FikFap.prefix)) != null) Answer.There else Answer.Unknown
            else -> file(http, c.stream)
        }
    } catch (e: HttpException) {
        if (read(e) == Answer.Gone) Answer.Gone else throw e
    }

    internal fun file(http: OkHttpClient, url: String?): Answer {
        if (url == null || !url.startsWith("http") || HlsSaver.isHls(url)) return Answer.Unknown
        return http.newCall(Request.Builder().url(url).header("Range", "bytes=0-0").build()).execute().use { readFile(it.code, it.header("Content-Type")) }
    }

    data class Progress(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val gone: Int = 0, val message: String? = null)

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    /** The on-device tests ask a stand-in, never a real site. */
    @Volatile internal var clientForTests: OkHttpClient? = null

    fun stop() { job?.cancel() }

    /**
     * Asks about every saved clip that is due, one at a time. Each answer is kept as it comes, so a run that is stopped
     * (or ends with the app) is carried on by the next one. A site that wants a sign-in, a human check or a pause is
     * left for later and the other sites go on; without a connection the run ends.
     */
    @Synchronized fun start(ctx: Context) {
        if (job?.isActive == true) return
        val app = ctx.applicationContext
        val lib = app.library
        job = scope.launch {
            val todo = due(lib.state.value, lib.onlineChecks(), System.currentTimeMillis())
            _progress.value = Progress(running = true, total = todo.size)
            val http = clientForTests ?: RedGifsApi.clientFor(app.userAgent)
            val left = HashMap<OnlineSource, String>()
            var message: String? = null
            try {
                for (c in todo) {
                    ensureActive()
                    val site = OnlineSource.of(c.id)
                    var gone = false
                    if (site !in left) try {
                        when (ask(app, http, c)) {
                            Answer.There -> lib.setOnline(c.id, true)
                            // (A clip kept online only: what the play cache has of it is kept as its file.)
                            Answer.Gone -> { if (lib.goneOnline(c.id) == null) lib.setOnline(c.id, false); gone = true }
                            Answer.Unknown -> Unit
                        }
                        delay(PAUSE_MS)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        when {
                            DownloadWorker.isNetworkError(e) -> { message = "No connection"; break }
                            e is AuthException -> left[site] = "sign in first"
                            e is VerificationRequiredException || e is SiteBlockedException -> left[site] = "wants a human check"
                            e is HttpException && e.code == 429 -> left[site] = "try later"
                            // One clip the site couldn't answer for: nothing is known about it, the run goes on.
                            else -> AppLog.w("${c.id}: couldn't be asked about on ${site.label}: ${DownloadWorker.reasonFor(e, site.label)}")
                        }
                    }
                    _progress.update { it.copy(done = it.done + 1, gone = it.gone + if (gone) 1 else 0) }
                }
                if (left.isNotEmpty()) message = left.entries.joinToString("; ") { "${it.key.label}: ${it.value}" }
            } finally {
                val p = _progress.value
                AppLog.i("Asked the sites about ${p.done} of ${p.total} saved clip(s): ${p.gone} no longer there" + (message?.let { " ($it)" } ?: ""))
                _progress.value = p.copy(running = false, message = message)
            }
        }
    }
}

/** What the sites said when they were last asked, by clip ID. */
fun Library.onlineChecks(): Map<String, OnlineCheckRow> = store.onlineChecks().associateBy { it.id }

/** Keeps what a clip's site said just now: [there] = it still has the clip. */
fun Library.setOnline(id: String, there: Boolean) {
    store.putOnlineChecks(listOf(OnlineCheckRow(id, if (there) StillOnline.THERE else StillOnline.GONE, System.currentTimeMillis())))
    _state.update { it.copy(online = it.online + (id to there)) }
}
