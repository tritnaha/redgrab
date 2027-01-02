package app.redgrab

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    /** The site itself was signed out at the last try: nothing to gain from loading it again soon. */
    @Volatile private var siteSignedOut = false

    /** After a failure the site isn't loaded again for this long, unless you ask for it yourself. */
    private const val RETRY_AFTER_MS = 2 * 60_000L
    private const val RETRY_SIGNED_OUT_MS = 15 * 60_000L
    /** How long the page stays open once its new token is in hand: the site may still be writing its own copy of the login. */
    private const val SETTLE_MS = 3_000L

    private val closing = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** The last visit's page on its way out, and the site's cookies on their way to disk. */
    @Volatile private var leaving: kotlinx.coroutines.Job? = null

    /** Forgets what was tried a moment ago (tests start each case from nothing). */
    internal fun forget() { renewedAt = 0; failedAt = 0; siteSignedOut = false; leaving = null }

    /**
     * Waits until the last visit's page is closed and the site's cookies are on disk. WebView writes cookies to disk a
     * while after they change, and Android can freeze or end the app before that. In the app's log (2026-12) every time
     * the site had forgotten the login, the app had been restarted since its last renewal (10 of 10), and never while it
     * kept running: that fits a renewed login that didn't reach the disk, which is what this is for. Not proven.
     */
    suspend fun settled() { withTimeoutOrNull(15_000) { leaving?.join() } }

    /**
     * Before the app is replaced: waits for a renewal that is going on and for what it wrote, and lets none begin. In the app's log
     * (2026-12, 11 updates) the site was signed out after 3 of the 4 that began while the session was being renewed, and after none of the
     * others: the renewed login was gone with the page. [letGo] when the app isn't replaced after all; after [HOLD_MS] it is over by itself.
     */
    internal suspend fun hold() {
        val mine = Any()
        // (Nothing waits between the lock and the clock that ends it: cut short here, it isn't held for good.)
        val got = withTimeoutOrNull(HOLD_WAIT_MS) { lock.lock(mine); held.set(mine); closing.launch { delay(HOLD_MS); if (held.compareAndSet(mine, null)) lock.unlock(mine) }; true }
        if (got != true) AppLog.w("A renewal of the RedGifs session is still going on; the update doesn't wait for it any longer")
        try { settled() } catch (e: kotlinx.coroutines.CancellationException) { letGo(); throw e }
    }
    internal fun letGo() { held.getAndSet(null)?.let(lock::unlock) }
    private val held = java.util.concurrent.atomic.AtomicReference<Any?>(null)
    /** From the installer's start until the app is replaced took 2 to 9 seconds in the log; the first time Android asks, which takes as long as you do. */
    private const val HOLD_MS = 90_000L
    /** Longer than any renewal takes: the site has 40 seconds, and the check of its token ends within [CHECK_MS]. */
    private const val HOLD_WAIT_MS = 60_000L
    private const val CHECK_MS = 10_000L

    /** Writes the site's cookies to disk now. */
    internal suspend fun store() { withContext(Dispatchers.IO) { runCatching { CookieManager.getInstance().flush() } } }

    /** The same, for a caller that doesn't wait (the sign-in screen closing). */
    internal fun storeSoon() = afterwards { store() }

    /** One after the other, so that [settled] waits for all of it. */
    internal fun afterwards(block: suspend () -> Unit) {
        val before = leaving
        leaving = closing.launch { before?.join(); block() }
    }

    /** For the log: how long ago the session was last renewed, and whether the app has been started again since. */
    internal fun lastRenewal(renewedAtMs: Long, nowMs: Long, startedAtMs: Long): String =
        if (renewedAtMs <= 0) "" else "; last renewed ${(nowMs - renewedAtMs).coerceAtLeast(0) / 60_000} min ago, ${if (renewedAtMs >= startedAtMs) "since" else "before"} this start"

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

    /** Words that mark a pressable thing near the top of the site as the way to your account or to logging in. */
    private const val ACCOUNT_WORDS = "/account|user|profile|avatar|person|log.?in|sign.?in|auth/i"

    /** The pressable things without words near the top of the page, in shape only: kind, screen-reader label, where it leads, class words about accounts, what it holds. */
    internal val ACCOUNT_ICONS_JS = """
        (function(){
          var o = [];
          [].forEach.call(document.querySelectorAll('a,button,[role=button]'), function(b){
            var r = b.getBoundingClientRect(); if (!r.width || r.top > 140 || (b.innerText||'').trim()) return;
            var m = function(v){ return (v||'').replace(/[0-9]/g,'#').slice(0,30); };
            var href = ''; try { href = b.href ? new URL(b.href).pathname : ''; } catch(e){}
            var cls = (typeof b.className === 'string' ? b.className : '').split(/\s+/).filter(function(c){ return $ACCOUNT_WORDS.test(c); }).slice(0,3).join('.');
            o.push([b.tagName.toLowerCase(), 'label=' + m(b.getAttribute('aria-label')), 'title=' + m(b.getAttribute('title')), 'to=' + m(href), 'class=' + m(cls),
              b.querySelector('svg') ? 'svg' : '', b.querySelector('img') ? 'img' : '', 'x=' + Math.round(r.left)].join(' '));
          });
          return JSON.stringify(o.slice(0,16));
        })()
    """.trimIndent()

    /**
     * Presses the way to RedGifs' log-in form once: the site's account icon (the little person at the top: a pressable
     * thing without words near the top whose screen-reader label, title, address or class speaks of an account, a user
     * or logging in), else a shown button or link that reads "Log in" or "Sign in". Answers what it pressed, in shape
     * ("label", "title", "to", "class" or "words"), or "none". Nothing else is touched.
     */
    internal val PRESS_ACCOUNT_JS = """
        (function(){
          var re = $ACCOUNT_WORDS;
          var hit = 'none';
          var all = document.querySelectorAll('a,button,[role=button]');
          [].some.call(all, function(b){
            var r = b.getBoundingClientRect(); if (!r.width || r.top > 140 || (b.innerText||'').trim()) return false;
            var href = ''; try { href = b.href ? new URL(b.href).pathname : ''; } catch(e){}
            var cls = typeof b.className === 'string' ? b.className : '';
            var why = re.test(b.getAttribute('aria-label')||'') ? 'label' : re.test(b.getAttribute('title')||'') ? 'title' : re.test(href) ? 'to' : re.test(cls) ? 'class' : '';
            if (!why) return false;
            b.click(); hit = why; return true;
          });
          if (hit === 'none') [].some.call(all, function(b){
            var r = b.getBoundingClientRect(); if (!r.width) return false;
            var t = (b.innerText||b.getAttribute('aria-label')||'').trim();
            if (!/^(log.?in|sign.?in)${'$'}/i.test(t)) return false;
            b.click(); hit = 'words'; return true;
          });
          return JSON.stringify([hit]);
        })()
    """.trimIndent()

    /** The shown buttons and links whose words are about logging in, in shape (the words, digits masked). */
    internal val LOG_IN_WORDS_JS = """
        (function(){ var o = {}; [].forEach.call(document.querySelectorAll('a,button,[role=button]'), function(b){
          var t = (b.innerText||b.getAttribute('aria-label')||'').trim(); if (b.offsetParent && t.length < 24 && /log.?in|sign.?in/i.test(t)) o[t.replace(/[0-9]/g,'#')] = 1; });
          return JSON.stringify(Object.keys(o).slice(0,8)); })()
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

    /**
     * Presses the log-in form's own button, as a tap on it would, when the form is the one the app filled in: its name
     * field still holds [name], it has no password field, and it has exactly one button that sends it. Answers what it
     * did: "sent", "wait" (the button can't be pressed yet), or why it is left alone ("none", "changed", "password",
     * "buttons N"). With [press] off nothing is pressed and "sent" reads "would send". Nothing else on the page is touched.
     */
    internal fun sendFormJs(name: String, press: Boolean = true) = """
        (function(){
          var f = document.querySelector('input[name="login"]');
          if (!f || f.type === 'password' || !f.form) return JSON.stringify(['none']);
          if (f.value !== ${org.json.JSONObject.quote(name)}) return JSON.stringify(['changed']);
          if (f.form.querySelector('input[type="password"]')) return JSON.stringify(['password']);
          var b = [].filter.call(f.form.querySelectorAll('button, input[type="submit"]'), function(x){
            return (x.getAttribute('type') || 'submit').toLowerCase() === 'submit' && x.offsetParent !== null; });
          if (b.length !== 1) return JSON.stringify(['buttons ' + b.length]);
          if (b[0].disabled || b[0].getAttribute('aria-disabled') === 'true') return JSON.stringify(['wait']);
          if (!${press}) return JSON.stringify(['would send']);
          b[0].click();
          return JSON.stringify(['sent']);
        })()
    """.trimIndent()

    /** What the page says of itself: [visible or hidden, frames it was asked to draw since the first look, whether it has the focus]. */
    internal val PAGE_STATE_JS = """
        (function(){ if (!window.__redgrabFrames) { window.__redgrabFrames = 1; (function loop(){ requestAnimationFrame(function(){ window.__redgrabFrames++; loop(); }); })(); }
          return JSON.stringify([document.visibilityState, String(window.__redgrabFrames - 1), String(document.hasFocus())]); })()
    """.trimIndent()

    /** What a page asked for, in shapes and counts ([Session.shapeOf]); never an address in full. */
    internal class Asked {
        private val counts = java.util.concurrent.ConcurrentHashMap<String, Int>()
        fun note(method: String?, host: String?, segments: List<String>) {
            val shape = Session.shapeOf(method, host, segments)
            if (counts.size < 120 || counts.containsKey(shape)) counts.merge(shape, 1, Int::plus)
        }
        fun note(req: WebResourceRequest) = note(req.method, req.url.host, req.url.pathSegments ?: emptyList())
        /** The site's own first (its API without the host), then the others by host. */
        fun describe(): String {
            fun own(k: String) = k.substringAfter(' ').substringBefore('/').let { it == "redgifs.com" || it.endsWith(".redgifs.com") }
            val all = counts.entries.sortedBy { it.key.substringAfter(' ') }
            val site = all.filter { own(it.key) }.map { "${it.key.replace("api.redgifs.com/", "")} ×${it.value}" }
            val others = all.filter { !own(it.key) }.map { "${it.key} ×${it.value}" }
            return "of RedGifs ${site.take(48)}${if (site.size > 48) " and ${site.size - 48} more" else ""}; of others ${others.take(16)}${if (others.size > 16) " and ${others.size - 16} more" else ""}"
        }
    }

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
        if (!asked && now - failedAt < (if (siteSignedOut) RETRY_SIGNED_OUT_MS else RETRY_AFTER_MS)) return@withLock false
        AppLog.i("Renewing the RedGifs session in the background")
        val had = prefs.token
        val seen = Seen()
        val visit = visitForTests
        val fresh = withTimeoutOrNull(40_000) { if (visit != null) visit() else BatteryUse.during(BatteryUse.Kind.SignIn) { capture(app, ua, seen) } }
        // In shapes and counts: what tells this page from the sign-in screen's, which renews where this one doesn't (2026-12).
        if (visit == null) AppLog.i("The page out of sight: ${seen.further()}")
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
            siteSignedOut = seen.signedOut()
            // Counts only, to tell a page that never got going from a login the site no longer keeps.
            val startedAt = failedAt - (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime())
            AppLog.w("The RedGifs session couldn't be renewed out of sight (${seen.describe()}; the site keeps ${seen.keys}${lastRenewal(prefs.renewedAt, failedAt, startedAt)})")
            return@withLock false
        }
        val exp = Session.expiryOf(fresh)
        prefs.token = fresh
        prefs.tokenExp = exp
        renewedAt = System.currentTimeMillis()
        prefs.renewedAt = renewedAt
        siteSignedOut = false
        AppLog.i("RedGifs session renewed" + if (exp > 0) " (valid until ${java.util.Date(exp * 1000)})" else "")
        if (asked) AutoUpload.signedIn(app) else AutoUpload.more(app)
        AutoCollect.wake(app)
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
        /** Drawn on a display of the app's own ([OutOfSight]), or in no window at all; and why not, where the phone wouldn't have it. */
        @Volatile var drawn = false
        @Volatile var notDrawnFor = ""
        @Volatile var frames = "?"
        @Volatile var focus = "?"
        /** Names only: what the site's stored session holds; and how many cookies its page can see. */
        @Volatile var session: List<String> = emptyList()
        @Volatile var cookies = 0
        val asked = Asked()
        fun further() = (if (drawn) "drawn" else "not drawn" + if (notDrawnFor.isNotEmpty()) " ($notDrawnFor)" else "") + ", $frames frames, focus $focus; its session holds $session; $cookies cookies; asked ${asked.describe()}"
        /** RedGifs called the site's tokens not signed in, none was an old one of yours, and the site keeps no user: its own login is gone. */
        fun signedOut() = refused > 0 && stale == 0 && unanswered == 0 && "local:user_data" !in keys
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
        var out: OutOfSight? = null
        var found = false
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
                        seen.asked.note(req)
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
                // Drawn where nobody sees it: on a display of the app's own, so the page gets its frames as on a screen. The
                // sign-in screen's page, which is drawn, renews where a page in no window found the site signed out (the app's
                // log, 2026-12: 14 times). Whether the drawing is what does it is not known; the log says which way this went.
                out = OutOfSight.showing(app, w) { seen.notDrawnFor = it.javaClass.simpleName }
                seen.drawn = out != null
                if (out == null) {
                    // In no window, so nothing of it is on screen. Given a size so the page lays out as on a phone.
                    // (Looked at on the real site as a visitor, 2026-12: the page counts itself visible like this, and has its token within seconds.)
                    w.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY))
                    w.layout(0, 0, 1080, 1920)
                }
                w.onResume()
                w.resumeTimers()
                w.loadUrl("https://www.redgifs.com/")
            }
            val tried = HashSet<String>()
            val counted = HashSet<String>()
            // (An answer that doesn't come would keep this going past its time.)
            val checker = redGifsClientForTests ?: RedGifsApi.clientFor(ua).newBuilder().callTimeout(CHECK_MS, java.util.concurrent.TimeUnit.MILLISECONDS).build()
            while (true) {
                kotlinx.coroutines.delay(1000)
                val w = web ?: return null
                // The storage is only read on the site's own page.
                val (stored, state) = withContext(Dispatchers.Main) {
                    if (!isRedgifs(runCatching { android.net.Uri.parse(w.url ?: "").host }.getOrNull())) emptyList<String>() to emptyList()
                    else {
                        seen.session = parseList(evaluate(w, SESSION_SHAPE_JS))
                        parseList(evaluate(w, STORED_TOKENS_JS)) to parseList(evaluate(w, PAGE_STATE_JS))
                    }
                }
                val requested = synchronized(onRequests) { onRequests.toList() }
                seen.page = state.getOrNull(0) ?: "?"
                state.getOrNull(1)?.let { seen.frames = it }
                state.getOrNull(2)?.let { seen.focus = it }
                seen.cookies = cookieNames().size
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
                    val answer = withContext(Dispatchers.IO) { runCatching { RedGifsApi(token, ua, checker).checkSignedIn() } }
                    if (answer.isSuccess) { found = true; return token }
                    // Refused: not a signed-in token. No answer (no connection for a moment): asked again on the next look.
                    if (answer.exceptionOrNull() is AuthException) { tried += token; seen.refused++ } else seen.unanswered++
                }
            }
        } finally {
            val w = web
            val o = out
            val wait = found
            // Not in this call's own scope: it goes on when the call is over, or was cut short.
            afterwards {
                if (wait) delay(SETTLE_MS)
                w?.let { runCatching { it.stopLoading() } }
                o?.close()
                w?.let { runCatching { it.destroy() } }
                store()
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
        if (Session.due(prefs, within = (EVERY_H + 2) * 3600)) {
            SessionRenewer.renew(applicationContext)
            // Nothing else keeps the app going once this returns: what the site wrote has to be on disk first.
            SessionRenewer.settled()
        }
        return Result.success()
    }
}
