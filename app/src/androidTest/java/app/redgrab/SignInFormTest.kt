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

    /** The form the app filled in is sent once, by its own button; any other form is left alone. */
    @Test fun theFormIsSentOnlyWithTheNameTheAppFilledIn() {
        inst.runOnMainSync { web = WebView(ApplicationProvider.getApplicationContext<RedGrabApp>()).apply { settings.javaScriptEnabled = true } }
        try {
            fun form(inside: String) = page("""<form onsubmit="window.sends = (window.sends || 0) + 1; return false;">$inside</form>""")
            fun sends() = js("JSON.stringify([String(window.sends || 0)])")[0]
            fun send(name: String = "northlight", press: Boolean = true) = js(SessionRenewer.sendFormJs(name, press))[0]

            form("""<input type="text" name="login"><button>Continue</button><button type="button">Help</button>""")
            // Nothing in the field yet, or another name than the app's: not sent.
            assertEquals("changed", send())
            assertEquals(listOf("field", "filled", "northlight"), js(SessionRenewer.nameFieldJs("northlight")))
            assertEquals("changed", send("someone-else"))
            // Asked without pressing (how the real site is looked at): nothing is sent.
            assertEquals("would send", send(press = false)); assertEquals("0", sends())
            // Pressed: the page gets it as a tap on its button.
            assertEquals("sent", send()); assertEquals("1", sends())
            // You changed the name after it was filled in: left to you.
            js("(function(){ var f = document.querySelector('[name=login]'); f.value = 'tidepool'; f.dispatchEvent(new Event('input', { bubbles: true })); return JSON.stringify([]); })()")
            assertEquals("changed", send()); assertEquals("1", sends())

            // A button that can't be pressed yet is waited for.
            form("""<input type="text" name="login" value="northlight"><button type="submit" disabled>Continue</button>""")
            assertEquals("wait", send()); assertEquals("0", sends())
            // Two buttons that send the form, or none: not the app's to choose.
            form("""<input type="text" name="login" value="northlight"><button>Continue</button><input type="submit" value="Other">""")
            assertEquals("buttons 2", send()); assertEquals("0", sends())
            form("""<input type="text" name="login" value="northlight"><button type="button">Continue</button>""")
            assertEquals("buttons 0", send())
            // A form that asks for a password, a field outside any form, a page without the field: never sent.
            form("""<input type="text" name="login" value="northlight"><input type="password" name="secret"><button>Log in</button>""")
            assertEquals("password", send()); assertEquals("0", sends())
            page("""<input type="text" name="login" value="northlight"><button>Continue</button>""")
            assertEquals("none", send())
            form("""<input type="text" name="search" value="northlight"><button>Go</button>""")
            assertEquals("none", send()); assertEquals("0", sends())
        } finally {
            inst.runOnMainSync { web.destroy() }
        }
    }

    /**
     * A page without the name field: the account icon (a person drawn, no words, its label "Log in", as on the site in
     * 2026-12) is pressed, and the form it brings up gets the name. Words "Sign in" are pressed where no icon is.
     */
    @Test fun theAccountIconIsPressedWhenTheFieldIsNotThere() {
        inst.runOnMainSync { web = WebView(ApplicationProvider.getApplicationContext<RedGrabApp>()).apply { settings.javaScriptEnabled = true } }
        try {
            val form = "<form><input type=text name=login><button>Continue</button></form>"
            fun header(icon: String) = page("""<div style="height:56px"><a href="/" aria-label="Link to home page"><svg width=20 height=20></svg></a>
                $icon<button aria-label="Open the menu"><svg width=20 height=20></svg></button></div><main id=m><p>Clips</p></main>
                <script>window.opened = 0; function open_(){ window.opened++; document.getElementById('m').innerHTML = '$form'; }</script>""")
            fun opened() = js("JSON.stringify([String(window.opened)])")[0]

            header("""<button class="_profileButton_x1y2 icon" aria-label="Log in" onclick="open_()"><svg width=24 height=24></svg></button>""")
            assertEquals("none", js(SessionRenewer.nameFieldJs("northlight"))[0])
            assertEquals(listOf("label"), js(SessionRenewer.PRESS_ACCOUNT_JS))
            assertEquals("1", opened())
            assertEquals(listOf("field", "filled", "northlight"), js(SessionRenewer.nameFieldJs("northlight")))

            // No label: the class tells it apart (the menu button beside it is never pressed).
            header("""<button class="_profileButton_x1y2" onclick="open_()"><svg width=24 height=24></svg></button>""")
            assertEquals(listOf("class"), js(SessionRenewer.PRESS_ACCOUNT_JS)); assertEquals("1", opened())

            // No icon at all: a "Sign in" with words.
            header("""<p style="margin-top:300px"><button onclick="open_()">Sign in</button></p>""")
            assertEquals(listOf("words"), js(SessionRenewer.PRESS_ACCOUNT_JS)); assertEquals("1", opened())

            // Nothing that leads to the form: nothing is pressed.
            header("")
            assertEquals(listOf("none"), js(SessionRenewer.PRESS_ACCOUNT_JS)); assertEquals("0", opened())
        } finally {
            inst.runOnMainSync { web.destroy() }
        }
    }
}
