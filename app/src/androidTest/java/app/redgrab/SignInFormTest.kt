package app.redgrab

import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * What the sign-in screen does on RedGifs' log-in form, tried on a page of the same shape that is made here
 * (one text field named "login"): no site is opened.
 */
@RunWith(AndroidJUnit4::class)
class SignInFormTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private lateinit var web: WebView

    private fun js(code: String): List<String> {
        val latch = CountDownLatch(1)
        var raw: String? = null
        inst.runOnMainSync { web.evaluateJavascript(code) { raw = it; latch.countDown() } }
        latch.await(10, TimeUnit.SECONDS)
        return SessionRenewer.parseList(raw)
    }

    private fun page(body: String) {
        val loaded = CountDownLatch(1)
        inst.runOnMainSync {
            web.webViewClient = object : android.webkit.WebViewClient() { override fun onPageFinished(view: WebView, url: String?) { loaded.countDown() } }
            web.loadDataWithBaseURL("https://example.invalid/auth/signin", "<html><body>$body</body></html>", "text/html", "utf-8", null)
        }
        loaded.await(15, TimeUnit.SECONDS)
    }

    @Test fun yourNameIsFilledInOnceAndWhatYouTypeIsNoted() {
        inst.runOnMainSync { web = WebView(ApplicationProvider.getApplicationContext<RedGrabApp>()).apply { settings.javaScriptEnabled = true } }
        try {
            // The form as the site has it; the page listens for typing, as the site's own code does.
            page("""<form><input type="text" name="login"><input type="password" name="secret"></form>
                <script>var heard = []; document.querySelector('[name=login]').addEventListener('input', function(e){ heard.push(e.target.value); });</script>""")
            fun field() = js("JSON.stringify([document.querySelector('[name=login]').value, String(heard.length), document.querySelector('[name=secret]').value])")
            assertEquals(listOf("field", "filled", "northlight"), js(SessionRenewer.nameFieldJs("northlight")))
            // In the field, and the page heard it as it hears typing.
            assertEquals("northlight", field()[0]); assertEquals("1", field()[1])
            // Asked again with nothing to fill in (the app fills in once): nothing changes.
            assertEquals(listOf("field", "northlight"), js(SessionRenewer.nameFieldJs(null)).filter { it.isNotEmpty() })
            // A name in the field is never written over.
            assertEquals(listOf("field", "northlight"), js(SessionRenewer.nameFieldJs("someone-else")).filter { it.isNotEmpty() })
            // What you type instead is what is noted for next time.
            js("(function(){ var f = document.querySelector('[name=login]'); f.value = 'tidepool'; f.dispatchEvent(new Event('input', { bubbles: true })); return JSON.stringify([]); })()")
            assertEquals(listOf("field", "tidepool"), js(SessionRenewer.nameFieldJs(null)).filter { it.isNotEmpty() })
            // The other field is never touched.
            assertEquals("", js("JSON.stringify([document.querySelector('[name=secret]').value + '|'])")[0].removeSuffix("|"))

            // A page without the field, and one where a field of that name is for a password: left alone.
            page("""<form><input type="text" name="search"></form>""")
            assertEquals("none", js(SessionRenewer.nameFieldJs("northlight"))[0])
            page("""<form><input type="password" name="login"></form>""")
            assertEquals("none", js(SessionRenewer.nameFieldJs("northlight"))[0])
            assertEquals("|", js("JSON.stringify([document.querySelector('[name=login]').value + '|'])")[0])
        } finally {
            inst.runOnMainSync { web.destroy() }
        }
    }
}
