package app.redgrab

import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Not a test of the app: a look at Elgiganten Cloud's sign-in as the app asks for it, from the outside. Its public
 * configuration is read (which hosts it names), and its sign-in page is opened with the app's request, as a visitor:
 * noted is where the page is, its fields in shape and whether it says the request is wrong (a refused return address
 * or client). Nothing is typed or sent. Runs only when asked for: `am instrument -e liveRenewal 1`.
 */
@RunWith(AndroidJUnit4::class)
class CloudLookTest {
    @Test fun theSignInPageTakesTheAppsRequest() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveRenewal") == "1")
        val app = ApplicationProvider.getApplicationContext<RedGrabApp>()
        val inst = InstrumentationRegistry.getInstrumentation()
        fun note(what: String) = Log.i("RedGrabTest", "cloud: $what")
        val cloud = ElgigantenCloud(Mem(), RedGifsApi.clientFor("RedGrab/test"))
        val (auth, token) = runCatching { cloud.discover() }.getOrElse { note("configuration not read: ${it.message}"); throw it }
        fun shape(u: String) = u.toUri().let { "${it.host}${it.path?.replace(Regex("[0-9]"), "#")}" }
        note("configuration: sign-in at ${shape(auth)}, tokens at ${shape(token)}")

        inst.runOnMainSync { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData() }
        lateinit var web: android.webkit.WebView
        var redirected: String? = null
        inst.runOnMainSync {
            web = android.webkit.WebView(app).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.blockNetworkImage = true
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: android.webkit.WebView, req: android.webkit.WebResourceRequest): Boolean {
                        if (ElgigantenCloud.isRedirect(req.url.toString())) { redirected = req.url.queryParameterNames.sorted().joinToString(","); return true }
                        return false
                    }
                }
                measure(android.view.View.MeasureSpec.makeMeasureSpec(412, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(915, android.view.View.MeasureSpec.EXACTLY))
                layout(0, 0, 412, 915)
            }
        }
        fun js(code: String): List<String> {
            val latch = CountDownLatch(1)
            var raw: String? = null
            inst.runOnMainSync { web.evaluateJavascript(code) { raw = it; latch.countDown() } }
            latch.await(10, TimeUnit.SECONDS)
            return SessionRenewer.parseList(raw)
        }
        try {
            inst.runOnMainSync { web.loadUrl(ElgigantenCloud.authorizeUrl(auth, ElgigantenCloud.random(), ElgigantenCloud.random())) }
            Thread.sleep(12_000)
            val where = js("JSON.stringify([location.host + location.pathname.replace(/[0-9]/g,'#').slice(0,60)])")
            val fields = js("""(function(){ var o = []; [].forEach.call(document.querySelectorAll('input,textarea'), function(i){ if (i.type != 'hidden')
                o.push([i.tagName.toLowerCase(), i.type||'', 'name=' + (i.name||''), i.offsetParent ? 'shown' : 'not shown'].join(' ')); }); return JSON.stringify(o.slice(0,8)); })()""")
            // Keycloak's own words for a request it refuses (its error page), not the page's other words.
            val refused = js("""(function(){ var t = (document.body && document.body.innerText || ''); var m = t.match(/(Invalid [a-z_ ]{1,30}|invalid_[a-z_]{1,30}|Client not found|redirect_uri[a-z_ ]{0,20})/i); return JSON.stringify([m ? m[0] : '']); })()""")
            note("sign-in page at $where; fields $fields; says refused: ${refused.firstOrNull()?.ifEmpty { "no" }}; went to the app's return address: ${redirected ?: "no"}")
        } finally {
            inst.runOnMainSync { web.destroy(); CookieManager.getInstance().removeAllCookies(null) }
        }
    }

    private class Mem : CloudStore {
        override var cloudAccess: String? = null
        override var cloudAccessExp: Long = 0
        override var cloudRefresh: String? = null
        override var cloudTokenUrl: String? = null
        override var cloudUser: String? = null
    }

    private fun String.toUri() = android.net.Uri.parse(this)
}
