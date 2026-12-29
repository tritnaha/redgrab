package app.redgrab

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.redgrab.ui.RedGrabTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Shows the real redgifs.com site. You sign in yourself (username, emailed code,
 * captcha); the app only reads the resulting session token afterwards.
 */
class LoginActivity : ComponentActivity() {
    /** Host of the page the browser view is showing. */
    private var pageHost by androidx.compose.runtime.mutableStateOf("")

    companion object {
        /** Open in "renew" mode: close automatically once a fresh token shows up. */
        const val EXTRA_RENEW = "renew"
        /** RedGifs' log-in form (2026-12: the site's own "Log in" leads here). */
        const val SIGN_IN_PAGE = "https://www.redgifs.com/auth/signin"
        /** Looks at the page (every 2.5 s) before the log-in form is opened for a login the site no longer has: thirty seconds. */
        const val FORM_AFTER_ROUNDS = 12
        /** Times the way to the form (the account icon) is pressed where the form's address didn't bring its name field up, and how far apart. */
        const val PRESSES = 3
        const val PRESS_EVERY_MS = 5000L
    }

    /** Last bearer token seen on a request to api.redgifs.com. */
    @Volatile private var seenToken: String? = null
    /** True while the page shown is on redgifs.com (tokens are only read then). */
    @Volatile private var onRedgifs = false

    private fun isRedgifs(url: String?): Boolean {
        val u = runCatching { android.net.Uri.parse(url ?: "") }.getOrNull() ?: return false
        val host = u.host?.lowercase() ?: return false
        return u.scheme == "https" && (host == "redgifs.com" || host.endsWith(".redgifs.com"))
    }
    private var web: WebView? = null

    /** Locked while this screen was out of sight: back to the main screen, which asks you to unlock. */
    override fun onStart() { super.onStart(); if (AppLock.locked) finish() }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppLog.i("Sign-in screen opened")
        setContent {
            RedGrabTheme(library.prefs.theme) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                var loading by remember { mutableIntStateOf(0) }
                var checking by remember { mutableStateOf(false) }
                var canGoBack by remember { mutableStateOf(false) }
                val nameKnown = remember { Session.loginName(library.prefs.redGifsLogin, library.prefs.token) != null }

                BackHandler(enabled = canGoBack) { web?.goBack() }

                // The page is watched while it is open: once RedGifs has you signed in, the screen closes by itself.
                // Renewing: if RedGifs still knows you, that happens without a touch; if it doesn't, its log-in form is opened.
                LaunchedEffect(Unit) {
                    var round = 0
                    while (true) {
                        kotlinx.coroutines.delay(2500)
                        round++
                        if (tryToken(quiet = true) == null) return@LaunchedEffect
                        // Thirty seconds for the site to renew itself (in the app's log, 2026-12, it took 9 to 15 on this screen, 13 times
                        // of 14; the form used to come at 15); then, if all it has is a visitor's token, its form. A page that shows nothing after fifty: the form too.
                        if (renew && !formOpened && (round >= FORM_AFTER_ROUNDS && siteSignedOut || round >= 20)) {
                            openForm(freshBrowser = true)
                            val say = if (siteSignedOut) "RedGifs asks you to log in again." else "Couldn't renew automatically. Log in on the page."
                            launch { snack.showSnackbar(say) }
                        }
                        tendForm()
                    }
                }

                Scaffold(
                    topBar = {
                        TopAppBar(
                            // The address of the page on show, so a page that isn't RedGifs can be told apart.
                            title = { androidx.compose.foundation.layout.Column { Text("Sign in to RedGifs"); if (pageHost.isNotEmpty()) Text(pageHost, style = MaterialTheme.typography.labelSmall) } },
                            navigationIcon = {
                                IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close") }
                            },
                            actions = {
                                Button(
                                    enabled = !checking,
                                    onClick = {
                                        checking = true
                                        scope.launch {
                                            val msg = tryToken(quiet = false)
                                            checking = false
                                            if (msg != null) snack.showSnackbar(msg)
                                        }
                                    },
                                    modifier = Modifier.padding(end = 8.dp),
                                ) {
                                    if (checking) CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp)
                                    else Text("Done")
                                }
                            },
                        )
                    },
                    snackbarHost = { SnackbarHost(snack) },
                ) { pad ->
                    Column(Modifier.padding(pad).fillMaxSize()) {
                        Text(
                            if (renew && !formShown) "Renewing. Closes by itself; the log-in form opens after 30 s if RedGifs asks for it."
                            else if (nameKnown) "Your name is filled in and sent. RedGifs may email a code to type in. Closes by itself when you're in."
                            else "Log in with your username and the code RedGifs emails you. Closes by itself when you're in.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        Box(Modifier.fillMaxSize()) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    createWebView(ctx, onProgress = { loading = it }, onNav = { canGoBack = it })
                                },
                            )
                            if (loading in 1..99) {
                                LinearProgressIndicator(
                                    progress = { loading / 100f },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(ctx: android.content.Context, onProgress: (Int) -> Unit, onNav: (Boolean) -> Unit): WebView {
        val w = WebView(ctx)
        web = w
        // Without this the page is told the screen has no height (Android does that for a browser
        // view that "wraps its content"), and sites laid out to fill the screen, like RedGifs, show nothing.
        w.layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        // A web page has no business reading files or other apps' content.
        w.settings.allowFileAccess = false
        w.settings.allowContentAccess = false
        // RedGifs ties its login to the exact browser it was given to (seen in its tokens, 2026-12: "valid_agent"), and
        // the phone's browser changes its name with every update. While renewing, the page is shown as the browser the
        // login was given to, as every other request of the app is; a new log-in is made as the browser of today.
        today = w.settings.userAgentString
        if (renew) library.prefs.userAgent?.let { w.settings.userAgentString = it }
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                if (onRedgifs) asked.note(req)
                // Only what the site's own page sends counts: a frame of another site could send a token of its own choosing.
                if (onRedgifs && req.url.host == "api.redgifs.com" && Session.fromSiteItself(req.requestHeaders)) {
                    req.requestHeaders.entries
                        .firstOrNull { it.key.equals("Authorization", ignoreCase = true) }
                        ?.value?.removePrefix("Bearer ")?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { seenToken = it }
                }
                return null
            }

            // The page stays on RedGifs: a link or redirect to another site is not followed here.
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean =
                req.isForMainFrame && !isRedgifs(req.url.toString())

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                pageHost = runCatching { android.net.Uri.parse(url).host }.getOrNull().orEmpty()
                // A form can lead elsewhere without being asked about above: such a page is stopped and the sign-in page comes back.
                if (url != null && url.startsWith("http") && !isRedgifs(url)) { view.stopLoading(); if (view.canGoBack()) view.goBack() }
                onRedgifs = isRedgifs(url)
                if (!onRedgifs) seenToken = null // a token seen earlier doesn't carry over to another site
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                onRedgifs = isRedgifs(url)
                onNav(view.canGoBack())
            }

            override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (req.isForMainFrame) AppLog.w("Sign-in page failed to load: ${err.errorCode} ${err.description} (${req.url.host})")
            }

            override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, resp: WebResourceResponse) {
                if (req.isForMainFrame) AppLog.w("Sign-in page HTTP ${resp.statusCode} (${req.url.host})")
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress)
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) AppLog.w("Page error: ${m.message().take(200)}")
                return true
            }
        }
        // Renewing starts on the site's first page (where it renews itself); a new sign-in starts on its log-in form.
        if (renew) w.loadUrl("https://www.redgifs.com/") else { formOpened = true; formShown = true; formAt = android.os.SystemClock.elapsedRealtime(); w.loadUrl(SIGN_IN_PAGE) }
        return w
    }

    /** What this screen's page asked for, in shapes and counts: for the log, beside the same of the page out of sight. */
    private val asked = SessionRenewer.Asked()
    private var askedLogged = false
    private fun logAsked() { if (!askedLogged) { askedLogged = true; AppLog.i("The sign-in screen's page asked ${asked.describe()}") } }

    /** The browser view's own name of today (see where it is set). */
    private var today: String? = null
    /** RedGifs' log-in form has been opened by the app (and not only its first page). */
    private var formOpened = false
    private var formShown by mutableStateOf(false)
    private var formAt = 0L
    private var presses = 0
    private var pressedAt = 0L
    private var filled = false
    /** Every token the site has was looked at and none is a signed-in one: the site no longer knows the login. */
    @Volatile private var siteSignedOut = false
    private val refused = HashSet<String>()
    /** What was typed into the form's name field on this visit; kept for next time once the sign-in went through. */
    private var typedName: String? = null
    /** The name the app put into the form, and when; the form is sent once with it. */
    private var filledName: String? = null
    private var filledAt = 0L
    private var sent = false

    /** Opens RedGifs' log-in form. [freshBrowser]: the old login is gone, so the new one is made as the browser of today. */
    private fun openForm(freshBrowser: Boolean) {
        val w = web ?: return
        formOpened = true
        formShown = true
        formAt = android.os.SystemClock.elapsedRealtime()
        if (freshBrowser) today?.let { if (w.settings.userAgentString != it) w.settings.userAgentString = it }
        w.loadUrl(SIGN_IN_PAGE)
    }

    /**
     * Looks after the log-in form, wherever on the site it comes up: your name (the one typed last time, else the one
     * your session carries) is put into its name field (once, and only into an empty one), and the form is then sent
     * once, as a tap on its button would, so a browser RedGifs still knows is signed in without a touch. What is typed
     * there is noted for next time. The code RedGifs emails is yours to type, and so is any check it puts up; neither
     * is read or touched. Should the form's address not bring its name field up, the site's account icon (the little
     * person at the top, which leads to the form) is pressed, a few times at most.
     */
    private suspend fun tendForm() {
        val w = web ?: return
        if (!isRedgifs(w.url)) return
        val name = Session.loginName(library.prefs.redGifsLogin, library.prefs.token)
        val state = SessionRenewer.parseList(suspendCancellableCoroutine { cont -> w.evaluateJavascript(SessionRenewer.nameFieldJs(name.takeIf { !filled })) { cont.resume(it) } })
        // [has the field, was filled in now, what is in the field]
        val now = android.os.SystemClock.elapsedRealtime()
        if (state.getOrNull(0) == "field") formShown = true
        if (state.getOrNull(1) == "filled") { filled = true; filledName = name; filledAt = now; AppLog.i("Sign-in: your name was filled in") }
        // Sent a moment after it was filled in (the page has taken the name in by then), and only by the app's own filling.
        val mine = filledName
        if (mine != null && !sent && now - filledAt >= 2000) {
            val did = SessionRenewer.parseList(suspendCancellableCoroutine { cont -> w.evaluateJavascript(SessionRenewer.sendFormJs(mine)) { cont.resume(it) } }).firstOrNull() ?: "no answer"
            when {
                did == "sent" -> { sent = true; AppLog.i("Sign-in: the form was sent with your name") }
                // A button that can't be pressed yet is waited for, for half a minute.
                did == "wait" && now - filledAt < 30_000 -> Unit
                else -> { sent = true; AppLog.i("Sign-in: the form is left to you ($did)") }
            }
        }
        // (Never a short run of digits: should the emailed code ever be asked for in a field of the same name, it isn't kept.)
        state.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 120 && !Regex("\\d{4,8}").matches(it) }?.let { typedName = it }
        val waited = now - formAt
        // Once the form is wanted, whatever the site's tokens say: a page without the name field gets the icon pressed.
        if (formOpened && state.getOrNull(0) != "field" && presses < PRESSES && waited > 4000 && now - pressedAt >= PRESS_EVERY_MS) {
            presses++
            pressedAt = now
            val how = SessionRenewer.parseList(suspendCancellableCoroutine { cont -> w.evaluateJavascript(SessionRenewer.PRESS_ACCOUNT_JS) { cont.resume(it) } }).firstOrNull() ?: "no answer"
            AppLog.i("Sign-in: no name field on the page; " + if (how == "none") "nothing to press for the form" else "pressed the account icon ($how)")
        }
    }

    private val renew by lazy { intent.getBooleanExtra(EXTRA_RENEW, false) }

    /** Returns an error message to show, or null after a successful sign-in (screen closes). */
    private suspend fun tryToken(quiet: Boolean): String? {
        val w = web ?: return "Page not ready yet."
        // Another site's page could hold a token of its own choosing: only redgifs.com counts.
        if (!isRedgifs(w.url)) return "Finish signing in on redgifs.com, then tap Done."
        // Where the site keeps its token: the same places the renewal out of sight looks in. Every one found is tried.
        val raw = suspendCancellableCoroutine { cont -> w.evaluateJavascript(SessionRenewer.STORED_TOKENS_JS) { cont.resume(it) } }
        val stored = SessionRenewer.parseList(raw)
        val candidates = (stored + listOfNotNull(seenToken)).distinct()
        val ua = w.settings.userAgentString
        val good = withContext(Dispatchers.IO) {
            // While watching, a token RedGifs already said no to isn't asked about again; "Done" asks about all.
            candidates.filter { !quiet || it !in refused }.firstOrNull { t ->
                runCatching { RedGifsApi(t, ua).checkSignedIn() }
                    .onFailure { if (it is AuthException) refused += t else AppLog.w("Sign-in check failed: ${it.message}") }
                    .isSuccess
            }
        }
        if (good == null) {
            siteSignedOut = candidates.isNotEmpty() && candidates.all { it in refused }
            if (!quiet) AppLog.w("Sign-in not complete (${candidates.size} token candidates, none accepted)")
            return "Not signed in yet. Finish logging in on the page, then tap Done."
        }
        // Renewing keeps the account you signed in with; another one is taken only when you log in with it yourself.
        if (renew && !formOpened && !Session.sameAccount(library.prefs.token, good)) {
            if (!quiet) AppLog.w("The page holds a session for another account; it is not kept")
            return "Another account is signed in on the page. Sign out in Settings to change account."
        }
        val exp = Session.expiryOf(good)
        // While renewing automatically, wait for a token with real time left on it.
        if (quiet && exp > 0 && exp - System.currentTimeMillis() / 1000 < Session.RENEW_MARGIN_S) {
            return "Waiting for a fresh session…"
        }
        library.prefs.apply { token = good; userAgent = ua; tokenExp = exp; renewedAt = System.currentTimeMillis() }
        // Kept only where the new session agrees it is this account's name (or names none): never something else typed into the form.
        typedName?.takeIf { Session.loginName(it, good) == it }?.let { library.prefs.redGifsLogin = it }
        AppLog.i((if (renew && !formOpened) "Session renewed" else "Signed in") + if (exp > 0) " (token valid until ${java.util.Date(exp * 1000)})" else "")
        // What the login is made of, in names only (never a value): what tells why a later renewal works or doesn't.
        val keeps = SessionRenewer.parseList(suspendCancellableCoroutine { cont -> w.evaluateJavascript(SessionRenewer.STORAGE_KEYS_JS) { cont.resume(it) } })
        val session = SessionRenewer.parseList(suspendCancellableCoroutine { cont -> w.evaluateJavascript(SessionRenewer.SESSION_SHAPE_JS) { cont.resume(it) } })
        AppLog.i("RedGifs login, in names only: the token carries ${Session.fieldsOf(good)}; the site keeps $keeps; its session holds $session; " +
            "${SessionRenewer.cookieNames().size} cookies; browser as at the last sign-in: ${ua == today}")
        logAsked()
        AutoUpload.signedIn(this); AutoCollect.wake(this)
        setResult(RESULT_OK)
        finish()
        return null
    }

    override fun onDestroy() {
        logAsked()
        web?.destroy()
        web = null
        // The login the site just wrote is put on disk now, not whenever WebView gets round to it.
        SessionRenewer.storeSoon()
        super.onDestroy()
    }
}
