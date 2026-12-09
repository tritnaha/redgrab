package app.redgrab

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream

/**
 * Keeps the RedGifs sign-in going without asking you to log in again.
 *
 * RedGifs' access token only lasts a short while (and is tied to the network address it was
 * issued for). The site itself copes by quietly fetching a new one whenever it's opened, using
 * the longer-lived login it keeps in the browser's own storage. This does the same thing out of
 * sight: it opens redgifs.com in a WebView that is never shown (the same browser storage the
 * sign-in screen used), waits for the site to have a fresh token (one it sends with a request, or
 * the one it keeps in its storage, which is where the sign-in screen's own renewing finds it),
 * checks that token really belongs to a signed-in user, and stores it. No password or code is
 * involved, and no videos or pictures are loaded.
 *
 * When it runs: on coming back to the app with a session that has run out or is about to, when
 * RedGifs turns a request down, and every few hours in the background ([RenewWorker]).
 *
 * It only stops working when RedGifs' own login has ended (after weeks without use, or after
 * signing out); then the app asks you to sign in as before.
 */
object SessionRenewer {
    private val lock = Mutex()
    @Volatile private var renewedAt = 0L
    @Volatile private var failedAt = 0L

    /** Forgets what was tried a moment ago (tests start each case from nothing). */
    internal fun forget() { renewedAt = 0; failedAt = 0 }

    private fun isRedgifs(host: String?) = host != null && (host == "redgifs.com" || host.endsWith(".redgifs.com"))

    /**
     * Where the site keeps its token, as a JSON list of every one found. Seen on the site (2026-11): JSON {token} under
     * "session_data" in localStorage. Older places are still looked at: sessionStorage.auth_token, and JSON
     * {data:{access_token}} under "auth_data". The sign-in screen reads the same.
     */
    internal val STORED_TOKENS_JS = """
        (function(){
          function at(s, key, path){ try { var j = JSON.parse(s.getItem(key)||'null');
            for (var i = 0; i < path.length && j; i++) j = j[path[i]];
            return typeof j === 'string' ? j : null; } catch(e){ return null; } }
          var found = [];
          try { found = [at(localStorage,'session_data',['token']), at(sessionStorage,'session_data',['token']),
            sessionStorage.getItem('auth_token'), at(localStorage,'auth_data',['data','access_token']), at(sessionStorage,'auth_data',['data','access_token'])]; } catch(e){}
          return JSON.stringify(found.filter(function(t){ return !!t; }));
        })()
    """.trimIndent()

    /** The names the site keeps things under (never what is kept), digits masked: "local:name" and "session:name". */
    internal val STORAGE_KEYS_JS = """
        (function(){ var o = []; function all(s, p){ try { for (var i = 0; i < s.length && o.length < 24; i++) o.push(p + (s.key(i)||'').replace(/[0-9]/g,'#').slice(0,28)); } catch(e){} }
          all(localStorage, 'local:'); all(sessionStorage, 'session:'); return JSON.stringify(o); })()
    """.trimIndent()

    /** The names of what the site's stored session holds (never the values), one level into what is nested: "token", "user{id,name}". */
    internal val SESSION_SHAPE_JS = """
        (function(){ try { var j = JSON.parse(localStorage.getItem('session_data')||'null'); if (!j || typeof j !== 'object') return JSON.stringify([]);
          return JSON.stringify(Object.keys(j).slice(0, 24).map(function(k){ var v = j[k];
            return k.replace(/[0-9]/g,'#').slice(0,28) + (v && typeof v === 'object' ? '{' + Object.keys(v).slice(0,12).map(function(n){ return n.replace(/[0-9]/g,'#').slice(0,20); }).join(',') + '}' : ''); }));
        } catch(e){ return JSON.stringify([]); } })()
    """.trimIndent()

    /**
     * For RedGifs' log-in form. Its name field, seen on the site (2026-12): one text input named "login" on /auth/signin.
     * Puts [name] into that field when it is empty (as typing would, so the page notices), and from then on notes what is
     * typed there. Answers [has the field: "field" or "none", "filled" when it was filled in now, what the field holds].
     * A password field is never touched or read, whatever its name.
     */
    internal fun nameFieldJs(name: String?) = """
        (function(){
          var f = document.querySelector('input[name="login"]');
          if (!f || f.type === 'password') return JSON.stringify(['none', '', '']);
          var did = '';
          var name = ${org.json.JSONObject.quote(name ?: "")};
          if (name && !f.value) {
            var set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
            set.call(f, name);
            f.dispatchEvent(new Event('input', { bubbles: true }));
            f.dispatchEvent(new Event('change', { bubbles: true }));
            did = 'filled';
          }
          if (!window.__redgrabName) { window.__redgrabName = 1;
            document.addEventListener('input', function(e){ var t = e.target; if (t && t.name === 'login' && t.type !== 'password') window.__redgrabTyped = t.value; }, true); }
          return JSON.stringify(['field', did, window.__redgrabTyped || f.value || '']);
        })()
    """.trimIndent()

    /** The names of the cookies the site's page can see (never their values), digits masked. */
    internal fun cookieNames(): List<String> = runCatching {
        (CookieManager.getInstance().getCookie("https://www.redgifs.com") ?: "").split(';').map { it.substringBefore('=').trim().replace(Regex("[0-9]"), "#") }.filter { it.isNotEmpty() }
    }.getOrDefault(emptyList())

    /** What [STORED_TOKENS_JS] (or another script that answers with a JSON list of strings) came back with. */
    internal fun parseList(raw: String?): List<String> = runCatching {
        (org.json.JSONTokener(raw ?: "").nextValue() as? String)?.let { org.json.JSONArray(it).strings() }
    }.getOrNull() ?: emptyList()

    /**
     * Fetches a fresh token. True when a working signed-in token is stored afterwards. [asked]: you asked for it
     * yourself (a button), so a failure a moment ago doesn't stand in the way of trying again.
     */
    suspend fun renew(ctx: Context, asked: Boolean = false): Boolean = lock.withLock {
        val app = ctx.applicationContext
        val prefs = app.library.prefs
        val ua = prefs.userAgent ?: return@withLock false
        if (prefs.token == null) return@withLock false // signed out: nothing to keep going
        val now = System.currentTimeMillis()
        // Several things can ask at once (a sync, the Online tab); one renewal serves them all.
        if (now - renewedAt < 20_000) return@withLock true
        // After a failure, don't load the site again for every request that follows.
        if (!asked && now - failedAt < 120_000) return@withLock false
        AppLog.i("Renewing the RedGifs session in the background")
        val had = prefs.token
        val seen = Seen()
        val visit = visitForTests
        val fresh = withTimeoutOrNull(40_000) { if (visit != null) visit() else capture(app, ua, seen) }
        // Signed out (or signed in afresh) while this ran: what it found is not put in place of that.
        if (prefs.token != had) { AppLog.i("The sign-in changed meanwhile; the renewed session is not kept"); return@withLock false }
        // A session for another account can only have come from somewhere other than your own login: it is not put in place of yours.
        if (fresh != null && !Session.sameAccount(had, fresh)) {
            failedAt = System.currentTimeMillis()
            AppLog.w("The site handed over a session for another account; it is not kept")
            return@withLock false
        }
        if (fresh == null) {
            failedAt = System.currentTimeMillis()
            // Counts only, to tell a page that never got going from a login the site no longer keeps.
            AppLog.w("The RedGifs session couldn't be renewed out of sight (${seen.describe()}; the site keeps ${seen.keys})")
            return@withLock false
        }
        val exp = Session.expiryOf(fresh)
        prefs.token = fresh
        prefs.tokenExp = exp
        renewedAt = System.currentTimeMillis()
        AppLog.i("RedGifs session renewed" + if (exp > 0) " (valid until ${java.util.Date(exp * 1000)})" else "")
        true
    }

    /** What a visit to the site showed, in numbers: for the log and for the check against the real site. Never a token itself. */
    internal class Seen {
        /** Tokens met on the site's own requests, and in its storage. */
        @Volatile var onRequests = 0
        @Volatile var inStorage = 0
        /** Requests with a token that didn't name redgifs.com as where they came from: not counted above, and never used. */
        @Volatile var notTheSites = 0
        /** Of those: about to run out (the old one), refused as not signed in, and not answered at all. */
        @Volatile var stale = 0
        @Volatile var refused = 0
        @Volatile var unanswered = 0
        /** Names only: what the tokens carry, and what the site keeps under in its storage (digits masked). */
        @Volatile var fields: List<String> = emptyList()
        @Volatile var keys: List<String> = emptyList()
        /** What the page says of itself: "visible" or "hidden". */
        @Volatile var page = "?"
        @Volatile var firstAfterMs = -1L
        fun describe() = "tokens on requests $onRequests" + (if (notTheSites > 0) " (and $notTheSites requests not from the site's own page, left aside)" else "") + ", in storage $inStorage; old $stale, not signed in $refused, no answer $unanswered; page $page" +
            if (firstAfterMs >= 0) "; first after $firstAfterMs ms" else ""
    }

    /**
     * Opens the site unseen and returns the first token of its that passes the signed-in check: one it sends with a
     * request, or the one it keeps in its storage (which is where the sign-in screen's own renewing finds it).
     * With [check] off nothing is checked or returned: the visit only counts what it meets, until it is cancelled.
     */
    @SuppressLint("SetJavaScriptEnabled")
    internal suspend fun capture(app: Context, ua: String, seen: Seen = Seen(), check: Boolean = true): String? {
        val onRequests = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
        var web: WebView? = null
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            withContext(Dispatchers.Main) {
                val w = WebView(app)
                web = w
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
                w.settings.javaScriptEnabled = true
                w.settings.domStorageEnabled = true
                w.settings.allowFileAccess = false
                w.settings.allowContentAccess = false
                // The token is tied to the browser it was issued to: keep the one from sign-in.
                w.settings.userAgentString = ua
                w.settings.blockNetworkImage = true
                w.settings.mediaPlaybackRequiresUserGesture = true // nothing plays, and nothing is heard
                w.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                        val host = req.url.host
                        if (host == "api.redgifs.com") {
                            // Only what the site's own page sends counts: a frame of another site could send a token of its own choosing.
                            req.requestHeaders.entries.firstOrNull { it.key.equals("Authorization", ignoreCase = true) }
                                ?.value?.removePrefix("Bearer ")?.trim()?.takeIf { it.isNotEmpty() }
                                ?.let { if (Session.fromSiteItself(req.requestHeaders)) onRequests.add(it) else seen.notTheSites++ }
                        }
                        // Nothing is shown, so no clip or picture needs to be fetched.
                        if (host == "media.redgifs.com" || host == "userpic.redgifs.com") {
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                        return null
                    }

                    // The page stays on redgifs.com; a token seen there can only be RedGifs' own.
                    override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean =
                        req.isForMainFrame && !(req.url.scheme == "https" && isRedgifs(req.url.host))
                }
                // Never attached to a window, so nothing of it is on screen. Given a size so the page lays out as on a phone.
                // (Looked at on the real site as a visitor, 2026-12: the page counts itself visible like this, and has its token within seconds.)
                w.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY))
                w.layout(0, 0, 1080, 1920)
                w.onResume()
                w.resumeTimers()
                w.loadUrl("https://www.redgifs.com/")
            }
            val tried = HashSet<String>()
            val counted = HashSet<String>()
            while (true) {
                kotlinx.coroutines.delay(1000)
                val w = web ?: return null
                // The storage is only read on the site's own page.
                val (stored, page) = withContext(Dispatchers.Main) {
                    if (!isRedgifs(runCatching { android.net.Uri.parse(w.url ?: "").host }.getOrNull())) emptyList<String>() to "?"
                    else parseList(evaluate(w, STORED_TOKENS_JS)) to (parseList(evaluate(w, "JSON.stringify([document.visibilityState])")).firstOrNull() ?: "?")
                }
                val requested = synchronized(onRequests) { onRequests.toList() }
                seen.page = page
                (requested + stored).firstOrNull()?.let { seen.fields = Session.fieldsOf(it) }
                seen.keys = withContext(Dispatchers.Main) { if (isRedgifs(runCatching { android.net.Uri.parse(w.url ?: "").host }.getOrNull())) parseList(evaluate(w, STORAGE_KEYS_JS)) else emptyList() }
                seen.onRequests = requested.size
                counted += stored
                seen.inStorage = counted.size
                if (seen.firstAfterMs < 0 && (requested.isNotEmpty() || stored.isNotEmpty())) seen.firstAfterMs = android.os.SystemClock.elapsedRealtime() - started
                if (!check) continue
                for (token in requested + stored) {
                    if (token in tried) continue
                    val exp = Session.expiryOf(token)
                    // Skip one that is about to run out (the old one, if the site still had it).
                    if (exp > 0 && exp - System.currentTimeMillis() / 1000 < Session.RENEW_MARGIN_S) { tried += token; seen.stale++; continue }
                    // Before its own login is restored the site uses a visitor token; that one fails this check.
                    val answer = withContext(Dispatchers.IO) { runCatching { RedGifsApi(token, ua, redGifsClientForTests).checkSignedIn() } }
                    if (answer.isSuccess) return token
                    // Refused: not a signed-in token. No answer (no connection for a moment): asked again on the next look.
                    if (answer.exceptionOrNull() is AuthException) { tried += token; seen.refused++ } else seen.unanswered++
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                web?.let { w -> runCatching { w.stopLoading(); w.destroy() } }
            }
        }
    }

    private suspend fun evaluate(w: WebView, js: String): String? = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        runCatching { w.evaluateJavascript(js) { if (cont.isActive) cont.resumeWith(Result.success(it)) } }.onFailure { if (cont.isActive) cont.resumeWith(Result.success(null)) }
    }
}

/** Only the on-device tests set this: what a visit to the site comes back with (a token, or null for none), so no test opens the real site. */
@Volatile internal var visitForTests: (suspend () -> String?)? = null

/** Only the on-device tests set this: a client that answers from canned replies, so nothing they do reaches an account. */
@Volatile internal var redGifsClientForTests: okhttp3.OkHttpClient? = null

/**
 * Runs [block] with the RedGifs API as the signed-in user. A session that has run out (or that
 * RedGifs no longer accepts) is renewed in the background once and [block] is tried again.
 */
suspend fun <T> withRedGifs(ctx: Context, block: suspend (RedGifsApi) -> T): T {
    val prefs = ctx.library.prefs
    fun api() = RedGifsApi(prefs.token ?: throw AuthException(), prefs.userAgent ?: throw AuthException(), redGifsClientForTests)
    if (Session.state(prefs) == Session.State.Expired) SessionRenewer.renew(ctx)
    return try {
        block(api())
    } catch (e: AuthException) {
        if (!SessionRenewer.renew(ctx)) throw e
        block(api())
    }
}

/**
 * Keeps the RedGifs sign-in going while the app is closed: every few hours, with a connection, a session that has
 * run out (or will before the next look) is renewed out of sight. Nothing to set and nothing shown; when RedGifs'
 * own login has ended, the app asks you to sign in the next time it is opened.
 */
class RenewWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    companion object {
        private const val NAME = "keep-signed-in"
        const val EVERY_H = 6L

        fun schedule(ctx: Context) {
            val req = androidx.work.PeriodicWorkRequestBuilder<RenewWorker>(EVERY_H, java.util.concurrent.TimeUnit.HOURS)
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .build()
            androidx.work.WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(NAME, androidx.work.ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }

    override suspend fun doWork(): Result {
        val prefs = applicationContext.library.prefs
        // The next look is EVERY_H away, and can be late: a session with less left than that (and a bit) is renewed now.
        if (Session.due(prefs, within = (EVERY_H + 2) * 3600)) SessionRenewer.renew(applicationContext)
        return Result.success()
    }
}
