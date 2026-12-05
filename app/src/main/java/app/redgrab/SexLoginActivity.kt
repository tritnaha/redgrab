package app.redgrab

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.redgrab.ui.RedGrabTheme

/**
 * sex.com's own sign-in page. You sign in on the site's page; the app never sees the password.
 * "Done" keeps the session cookie the site set, which is what the site knows your account by.
 * Only sex.com's pages open here, so signing in through Google or another site doesn't work.
 */
class SexLoginActivity : ComponentActivity() {

    private var web: WebView? = null
    private var pageHost by mutableStateOf("")
    private var message by mutableStateOf<String?>(null)

    /** Locked while this screen was out of sight: back to the main screen, which asks you to unlock. */
    override fun onStart() { super.onStart(); if (AppLock.locked) finish() }

    private fun ours(host: String) = host == "sex.com" || host.endsWith(".sex.com")

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppLog.i("sex.com sign-in opened")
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
                            title = { Column { Text("Sign in to sex.com"); if (pageHost.isNotEmpty()) Text(pageHost, style = MaterialTheme.typography.labelSmall) } },
                            navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close") } },
                            actions = { TextButton(onClick = ::done) { Text("Done") } },
                        )
                    },
                    snackbarHost = { SnackbarHost(snack) },
                ) { pad ->
                    Box(Modifier.padding(pad).fillMaxSize()) {
                        AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx -> createWebView(ctx, onProgress = { loading = it }, onNav = { canGoBack = it }) })
                        if (loading in 1..99) LinearProgressIndicator(progress = { loading / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }

    /** Keeps the cookie the site set for this session. Whether it is a signed-in one is checked by whoever opened this page. */
    private fun done() {
        CookieManager.getInstance().flush()
        val cookie = CookieManager.getInstance().getCookie("https://www.sex.com/")?.trim().orEmpty()
        if (cookie.isEmpty()) { message = "Sign in first."; return }
        library.prefs.sexCookie = cookie
        AppLog.i("sex.com session kept (${cookie.split(';').size} cookie(s))")
        setResult(RESULT_OK)
        finish()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(ctx: android.content.Context, onProgress: (Int) -> Unit, onNav: (Boolean) -> Unit): WebView {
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
                val ok = req.url.scheme == "https" && ours(req.url.host?.lowercase().orEmpty())
                if (req.isForMainFrame && !ok) message = "Only sex.com's pages open here."
                return req.isForMainFrame && !ok
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                pageHost = runCatching { android.net.Uri.parse(url).host }.getOrNull().orEmpty()
                // A form can lead elsewhere without being asked about above: such a page is stopped.
                if (url != null && url.startsWith("http") && !(url.startsWith("https://") && ours(pageHost.lowercase()))) {
                    view.stopLoading(); if (view.canGoBack()) view.goBack(); message = "Only sex.com's pages open here."
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = onNav(view.canGoBack())
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress)
        }
        w.loadUrl("https://www.sex.com/en/login")
        return w
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        /** Forgets the site's session in the app's browser view. */
        fun forgetCookies() = runCatching {
            val cm = CookieManager.getInstance()
            for (url in listOf("https://www.sex.com/", "https://sex.com/")) {
                val names = cm.getCookie(url)?.split(';')?.mapNotNull { it.substringBefore('=').trim().takeIf(String::isNotEmpty) } ?: continue
                for (n in names) { cm.setCookie(url, "$n=; Max-Age=0; Path=/; Secure"); cm.setCookie(url, "$n=; Max-Age=0; Path=/; Domain=.sex.com; Secure") }
            }
            cm.flush()
        }
    }
}
