package app.redgrab

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Signing out of one site empties what that site left in the app's built-in browser and leaves the other sites' alone.
 * Tried on addresses that don't exist (".invalid"), with pages made here: no site is opened.
 */
@RunWith(AndroidJUnit4::class)
class SiteDataTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private lateinit var web: WebView

    /** Shows a page made here under [host]'s address and gives back what [code] says there. */
    private fun at(host: String, code: String): String {
        val loaded = CountDownLatch(1)
        inst.runOnMainSync {
            web.webViewClient = object : android.webkit.WebViewClient() { override fun onPageFinished(view: WebView, url: String?) { loaded.countDown() } }
            web.loadDataWithBaseURL("https://$host/", "<html><body></body></html>", "text/html", "utf-8", null)
        }
        assertTrue("the page for $host didn't load", loaded.await(15, TimeUnit.SECONDS))
        val said = CountDownLatch(1)
        var raw: String? = null
        inst.runOnMainSync { web.evaluateJavascript("(function(){ $code })()") { raw = it; said.countDown() } }
        assertTrue(said.await(10, TimeUnit.SECONDS))
        return raw.orEmpty().trim('"')
    }

    @Test fun signingOutOfOneSiteLeavesTheOthersAsTheyWere() {
        val app = ApplicationProvider.getApplicationContext<RedGrabApp>()
        val mine = listOf("www.left.invalid", "left.invalid")
        inst.runOnMainSync { web = WebView(app).apply { settings.javaScriptEnabled = true; settings.domStorageEnabled = true } }
        try {
            val cookies = CookieManager.getInstance().apply { setAcceptCookie(true) }
            for (host in mine + "www.kept.invalid") {
                assertEquals("stored", at(host, "localStorage.setItem('session', 'here'); return localStorage.getItem('session') ? 'stored' : 'refused';"))
                cookies.setCookie("https://$host/", "sid=abc; Path=/; Secure")
            }
            cookies.setCookie("https://www.left.invalid/", "wide=abc; Path=/; Domain=.left.invalid; Secure")
            cookies.flush()
            assertTrue(cookies.getCookie("https://www.left.invalid/").orEmpty().contains("sid="))

            val done = CountDownLatch(1)
            SiteData.forget(app, "left.invalid", mine) { done.countDown() }
            assertTrue("the clean-up didn't finish", done.await(30, TimeUnit.SECONDS))

            for (host in mine) {
                assertEquals("what $host stored is still there", "empty", at(host, "return localStorage.getItem('session') ? 'stored' : 'empty';"))
                assertEquals("$host still has cookies", "", cookies.getCookie("https://$host/").orEmpty())
            }
            assertEquals("stored", at("www.kept.invalid", "return localStorage.getItem('session') ? 'stored' : 'empty';"))
            assertTrue(cookies.getCookie("https://www.kept.invalid/").orEmpty().contains("sid="))
        } finally {
            inst.runOnMainSync { web.destroy() }
            SiteData.forgetCookies("kept.invalid", listOf("www.kept.invalid"))
        }
    }
}
