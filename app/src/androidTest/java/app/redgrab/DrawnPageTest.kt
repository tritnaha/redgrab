package app.redgrab

import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Not a test of the app: a measurement of what a page can't do when it is never drawn.
 *
 * The page that renews the RedGifs sign-in out of sight belongs to no window, so nothing of it is ever drawn. In the
 * app's log (2026-12) that page found the site signed out 14 times where the sign-in screen, a drawn page with the same
 * storage, was signed in seconds later. This puts the two side by side: a page as the renewal builds it, and the same
 * page drawn onto a display of the app's own that nobody sees (its pictures go to a reader that drops them).
 */
@RunWith(AndroidJUnit4::class)
class DrawnPageTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app: Context get() = ApplicationProvider.getApplicationContext<RedGrabApp>()
    private fun note(what: String) = Log.i("RedGrabTest", "drawn page: $what")

    /** A display of the app's own that is shown nowhere; what is drawn on it is taken and dropped. */
    private class OutOfSight(app: Context, w: Int, h: Int) {
        private val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        private val display: VirtualDisplay
        private var shown: Presentation? = null
        init {
            reader.setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.close() } }, Handler(Looper.getMainLooper()))
            display = app.getSystemService(DisplayManager::class.java).createVirtualDisplay("redgrab-page", w, h, 420, reader.surface, 0)
        }
        fun show(app: Context, view: View) { shown = Presentation(app, display.display).also { it.setContentView(view); it.show() } }
        fun close() { runCatching { shown?.dismiss() }; runCatching { display.release() }; runCatching { reader.close() } }
    }

    /** As [SessionRenewer.capture] builds its page. */
    private fun page(client: WebViewClient): WebView = WebView(app).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkImage = true
        settings.mediaPlaybackRequiresUserGesture = true
        webViewClient = client
    }

    private fun neverDrawn(w: WebView) {
        w.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY))
        w.layout(0, 0, 1080, 1920)
        w.onResume()
        w.resumeTimers()
    }

    private fun js(web: WebView, code: String): List<String> {
        val latch = CountDownLatch(1)
        var raw: String? = null
        inst.runOnMainSync { web.evaluateJavascript(code) { raw = it; latch.countDown() } }
        latch.await(10, TimeUnit.SECONDS)
        return SessionRenewer.parseList(raw)
    }

    /** Counts what a page gets to do: pictures it is asked to draw, its timers, whether it is told what is in view. */
    private val counting = """
        (function(){ if (window.__c) return; var c = window.__c = { frames: 0, timers: 0, view: 'never told', idle: 'never' };
          (function loop(){ requestAnimationFrame(function(){ c.frames++; loop(); }); })();
          setInterval(function(){ c.timers++; }, 100);
          try { var t = document.body || document.documentElement; new IntersectionObserver(function(e){ c.view = e[0].isIntersecting ? 'in view' : 'not in view'; }).observe(t); } catch(e){ c.view = 'none'; }
          try { requestIdleCallback(function(){ c.idle = 'yes'; }); } catch(e){ c.idle = 'none'; }
        })()
    """.trimIndent()
    private val counted = """
        (function(){ var c = window.__c || {}; return JSON.stringify(['frames ' + c.frames, 'timer ticks ' + c.timers, 'told what is in view: ' + c.view, 'idle time: ' + c.idle,
          'says it is ' + document.visibilityState, 'has focus: ' + document.hasFocus(), 'window ' + window.innerWidth + 'x' + window.innerHeight]); })()
    """.trimIndent()

    /** No site is opened: a page of two words, built as the renewal's and counted for three seconds, never drawn and drawn out of sight. */
    @Test fun whatAPageThatIsNeverDrawnGetsToDo() {
        fun measure(drawn: Boolean): List<String> {
            lateinit var web: WebView
            var out: OutOfSight? = null
            inst.runOnMainSync {
                web = page(WebViewClient())
                if (drawn) out = OutOfSight(app, 1080, 1920).also { it.show(app, web) } else neverDrawn(web)
                web.loadDataWithBaseURL("https://page.invalid/", "<html><body><p>two words</p></body></html>", "text/html", "utf-8", null)
            }
            try {
                Thread.sleep(1500)
                js(web, "$counting; JSON.stringify([])")
                Thread.sleep(3000)
                return js(web, counted)
            } finally {
                inst.runOnMainSync { web.stopLoading(); out?.close(); web.destroy() }
            }
        }
        val never = measure(drawn = false)
        val drawn = measure(drawn = true)
        note("in three seconds, never drawn: $never")
        note("in three seconds, drawn out of sight: $drawn")
        // Both pages ran: their timers ticked. What differs between them is what this is here to note.
        assertTrue("the page that is never drawn didn't run: $never", never.any { Regex("timer ticks [1-9]").containsMatchIn(it) })
        assertTrue("the page drawn out of sight didn't run: $drawn", drawn.any { Regex("timer ticks [1-9]").containsMatchIn(it) })
    }

    /**
     * The real site, as a visitor (no account, nothing typed or pressed, no picture or clip fetched): what its page asks
     * for in half a minute when it is never drawn, and when it is drawn out of sight. Noted in shapes and counts only:
     * hosts, the first words of an address on the site's own hosts, how many. Runs only when asked for (`-e liveRenewal 1`).
     */
    @Test fun whatTheRealSitesPageAsksForDrawnAndNot() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveRenewal") == "1")
        fun own(host: String) = host == "redgifs.com" || host.endsWith(".redgifs.com")
        // Of an address, only what can't name anyone: the host; on the site's API also its first two words, and a third after a word about signing in.
        fun shape(u: android.net.Uri): String {
            val host = u.host ?: return "?"
            if (!own(host)) return host
            val seg = (u.pathSegments ?: emptyList()).map { s -> s.lowercase().takeIf { Regex("v[0-9]|[a-z-]{2,12}").matches(it) } ?: "~" }
            val keep = when {
                host != "api.redgifs.com" -> seg.take(1)
                seg.size >= 3 && Regex("auth|oauth|token|session|login|signin").containsMatchIn(seg.take(2).joinToString("/")) -> seg.take(3)
                else -> seg.take(2)
            }
            return host + "/" + keep.joinToString("/") + if (seg.size > keep.size) "/…" else ""
        }
        fun visit(drawn: Boolean) {
            val asked = java.util.concurrent.ConcurrentHashMap<String, Int>()
            val withToken = java.util.concurrent.atomic.AtomicInteger()
            val clips = java.util.concurrent.atomic.AtomicInteger()
            lateinit var web: WebView
            var out: OutOfSight? = null
            inst.runOnMainSync {
                // From nothing, so both visits start the same.
                CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData()
                web = page(object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                        val host = req.url.host ?: ""
                        asked.merge(shape(req.url), 1, Int::plus)
                        if (host == "api.redgifs.com" && req.requestHeaders.keys.any { it.equals("Authorization", ignoreCase = true) }) withToken.incrementAndGet()
                        // Asked for is counted; fetched is nothing.
                        if (host == "media.redgifs.com" || host == "userpic.redgifs.com") { clips.incrementAndGet(); return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) }
                        return null
                    }
                    override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean = req.isForMainFrame && !(req.url.scheme == "https" && own(req.url.host ?: ""))
                })
                web.settings.userAgentString = WebSettings.getDefaultUserAgent(app)
                if (drawn) out = OutOfSight(app, 1080, 1920).also { it.show(app, web) } else neverDrawn(web)
                web.loadUrl("https://www.redgifs.com/")
            }
            val what = if (drawn) "drawn out of sight" else "never drawn"
            try {
                Thread.sleep(4000)
                js(web, "$counting; JSON.stringify([])")
                Thread.sleep(26_000)
                val onSite = runCatching { var h: String? = null; inst.runOnMainSync { h = android.net.Uri.parse(web.url ?: "").host }; own(h ?: "") }.getOrDefault(false)
                note("the real page, $what: ${if (onSite) js(web, counted) else listOf("not on the site")}")
                note("the real page, $what: ${asked.values.sum()} requests, ${withToken.get()} to the API with a token, ${clips.get()} for pictures and clips (none fetched); " +
                    "tokens kept ${if (onSite) js(web, SessionRenewer.STORED_TOKENS_JS).size else 0}; the site keeps ${if (onSite) js(web, SessionRenewer.STORAGE_KEYS_JS).sorted() else emptyList()}")
                asked.entries.filter { own(it.key.substringBefore('/')) }.sortedBy { it.key }.map { "${it.key} ×${it.value}" }.chunked(14)
                    .forEachIndexed { i, part -> note("the real page, $what, asked of the site (${i + 1}): $part") }
                note("the real page, $what, asked of others: ${asked.entries.filter { !own(it.key.substringBefore('/')) }.sortedBy { it.key }.map { "${it.key} ×${it.value}" }.take(30)}")
            } finally {
                inst.runOnMainSync { web.stopLoading(); out?.close(); web.destroy() }
            }
        }
        visit(drawn = false)
        visit(drawn = true)
    }
}
