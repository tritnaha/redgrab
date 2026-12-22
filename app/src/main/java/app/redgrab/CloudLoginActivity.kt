package app.redgrab

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import app.redgrab.ui.RedGrabTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Elgiganten Cloud's own sign-in page. You sign in there; the app never sees what you type. The page then sends the
 * browser to http://localhost:53682/ with a one-time code, which is read here (only with the random `state` this
 * screen sent) and swapped for tokens. Only Elgiganten's and Jottacloud's pages open here, over https.
 */
class CloudLoginActivity : ComponentActivity() {

    private var web: WebView? = null
    private val state = ElgigantenCloud.random()
    private val verifier = ElgigantenCloud.random()
    private var tokenUrl: String? = null
    private var handled = false
    private var busy by mutableStateOf(true)
    private var authUrl by mutableStateOf<String?>(null)
    private var pageHost by mutableStateOf("")
    private var message by mutableStateOf<String?>(null)

    override fun onStart() { super.onStart(); if (AppLock.locked) finish() }

    private fun cloud() = ElgigantenCloud(library.prefs, RedGifsApi.clientFor("RedGrab/${BuildConfig.VERSION_NAME}"))

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppLog.i("${ElgigantenCloud.NAME} sign-in opened")
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { cloud().discover() } }
                .onSuccess { (auth, token) -> tokenUrl = token; authUrl = ElgigantenCloud.authorizeUrl(auth, state, verifier); busy = false }
                .onFailure { AppLog.w("${ElgigantenCloud.NAME} sign-in: ${it.message}"); message = it.message ?: "Can't be reached."; busy = false }
        }
        setContent {
            RedGrabTheme(library.prefs.theme) {
                val snack = remember { SnackbarHostState() }
                var loading by remember { mutableIntStateOf(0) }
                var canGoBack by remember { mutableStateOf(false) }
                BackHandler(enabled = canGoBack) { web?.goBack() }
                LaunchedEffect(message) { message?.let { snack.showSnackbar(it); message = null } }
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Column { Text("Sign in to ${ElgigantenCloud.NAME}"); if (pageHost.isNotEmpty()) Text(pageHost, style = MaterialTheme.typography.labelSmall) } },
                            navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close") } },
                        )
                    },
                    snackbarHost = { SnackbarHost(snack) },
                ) { pad ->
                    Box(Modifier.padding(pad).fillMaxSize()) {
                        authUrl?.let { url ->
                            AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx -> createWebView(ctx, url, onProgress = { loading = it }, onNav = { canGoBack = it }) })
                        }
                        if (loading in 1..99) LinearProgressIndicator(progress = { loading / 100f }, modifier = Modifier.fillMaxWidth())
                        if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                }
            }
        }
    }

    private fun allowed(url: String?): Boolean {
        val u = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return false
        val h = u.host?.lowercase().orEmpty()
        return u.scheme == "https" && (ElgigantenCloud.signInHost(h) || h == "jottacloud.com" || h.endsWith(".jottacloud.com"))
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(ctx: android.content.Context, url: String, onProgress: (Int) -> Unit, onNav: (Boolean) -> Unit): WebView {
        val w = WebView(ctx)
        web = w
        w.layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        CookieManager.getInstance().setAcceptCookie(true)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.allowFileAccess = false
        w.settings.allowContentAccess = false
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val to = req.url.toString()
                if (ElgigantenCloud.isRedirect(to)) { onRedirect(req.url); return true }
                if (req.isForMainFrame && !allowed(to)) { message = "Only ${ElgigantenCloud.NAME}'s pages open here."; return true }
                return false
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (url != null && ElgigantenCloud.isRedirect(url)) { view.stopLoading(); onRedirect(android.net.Uri.parse(url)); return }
                pageHost = runCatching { android.net.Uri.parse(url).host }.getOrNull().orEmpty()
                if (url != null && url.startsWith("http") && !allowed(url)) {
                    view.stopLoading(); if (view.canGoBack()) view.goBack(); message = "Only ${ElgigantenCloud.NAME}'s pages open here."
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = onNav(view.canGoBack())

            override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (!req.isForMainFrame) return
                // The redirect goes to an address nothing answers on: some browser views report it as an error instead of asking first.
                if (ElgigantenCloud.isRedirect(req.url.toString())) onRedirect(req.url)
                else AppLog.w("${ElgigantenCloud.NAME} sign-in page failed to load: ${err.errorCode} (${req.url.host})")
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress)
        }
        w.loadUrl(url)
        return w
    }

    private fun onRedirect(u: android.net.Uri) {
        if (handled) return
        if (u.getQueryParameter("state") != state) {
            AppLog.w("${ElgigantenCloud.NAME} redirect ignored: state didn't match")
            message = "That didn't match this sign-in. Try again."
            return
        }
        handled = true
        val code = u.getQueryParameter("code")
        val token = tokenUrl
        if (code.isNullOrEmpty() || token == null) {
            AppLog.w("${ElgigantenCloud.NAME} sign-in not completed: ${u.getQueryParameter("error")?.take(40) ?: "no code"}")
            finish()
            return
        }
        busy = true
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { cloud().exchangeCode(token, code, verifier) } }
            busy = false
            r.onSuccess {
                AppLog.i("Signed in to ${ElgigantenCloud.NAME}")
                // The token is all the app needs; the page's own sign-in isn't kept.
                SiteData.forgetCookies("elgiganten.se", listOf(ElgigantenCloud.DOMAIN))
                setResult(RESULT_OK)
                finish()
            }.onFailure { e ->
                AppLog.e("${ElgigantenCloud.NAME} sign-in failed: ${e.message}", e.takeUnless { it is CloudAuthException })
                message = (e as? CloudAuthException)?.message ?: "Sign-in failed. See Log."
            }
        }
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }
}
