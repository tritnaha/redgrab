package app.redgrab

import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Not a test of the app: a look at what the page that renews the sign-in out of sight meets on the real site.
 * As a visitor (no account, nothing typed), with no picture or clip fetched, and noted in numbers only: how many
 * tokens the page sent and stored, what the page says of itself (visible or hidden), and after how long.
 * Runs only when asked for: `am instrument -e liveRenewal 1`.
 */
@RunWith(AndroidJUnit4::class)
class RenewalLookTest {
    @Test fun whatThePageOutOfSightMeetsOnTheRealSite() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveRenewal") == "1")
        val app = ApplicationProvider.getApplicationContext<RedGrabApp>()
        val ua = WebSettings.getDefaultUserAgent(app)
        // From nothing, so what is counted is what this visit met.
        InstrumentationRegistry.getInstrumentation().runOnMainSync { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData() }
        val seen = SessionRenewer.Seen()
        runBlocking { withTimeoutOrNull(30_000) { SessionRenewer.capture(app, ua, seen, check = false) } }
        Log.i("RedGrabTest", "the page out of sight: ${seen.describe()}")
        Log.i("RedGrabTest", "the page out of sight, further: ${seen.further()}")
        Log.i("RedGrabTest", "a visitor's token carries ${seen.fields}; the site keeps ${seen.keys}; cookies " +
            (CookieManager.getInstance().getCookie("https://www.redgifs.com") ?: "").split(';').map { it.substringBefore('=').trim().replace(Regex("[0-9]"), "#") }.filter { it.isNotEmpty() })
    }

    /**
     * The site's account icon (the little person at the top), as a visitor: the pressable things near the top of the page
     * that carry no words, in shape only (kind, its label for screen readers, where it leads, class words about accounts,
     * whether it holds a picture), and where pressing the one about accounts leads, with the fields shown there. Nothing
     * is typed or sent; no picture or clip is fetched. Looked at on the first page and on the form's own address.
     */
    @Test fun theAccountIcon() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveRenewal") == "1")
        val app = ApplicationProvider.getApplicationContext<RedGrabApp>()
        val inst = InstrumentationRegistry.getInstrumentation()
        fun note(what: String) = Log.i("RedGrabTest", "account icon: $what")
        inst.runOnMainSync { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData() }
        lateinit var web: android.webkit.WebView
        inst.runOnMainSync {
            web = android.webkit.WebView(app).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.blockNetworkImage = true
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldInterceptRequest(view: android.webkit.WebView, req: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? =
                        if (req.url.host == "media.redgifs.com" || req.url.host == "userpic.redgifs.com") android.webkit.WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))) else null
                }
                // A phone's width, so the page lays itself out as it does on one.
                measure(android.view.View.MeasureSpec.makeMeasureSpec(412, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(915, android.view.View.MeasureSpec.EXACTLY))
                layout(0, 0, 412, 915)
            }
        }
        fun js(code: String): List<String> {
            val latch = java.util.concurrent.CountDownLatch(1)
            var raw: String? = null
            inst.runOnMainSync { web.evaluateJavascript(code) { raw = it; latch.countDown() } }
            latch.await(10, java.util.concurrent.TimeUnit.SECONDS)
            return SessionRenewer.parseList(raw)
        }
        fun open(url: String) { inst.runOnMainSync { web.loadUrl(url) } }
        val where = "JSON.stringify([location.host + location.pathname.replace(/[0-9]/g,'#').slice(0,40)])"
        val fields = """(function(){ var o = []; [].forEach.call(document.querySelectorAll('input,textarea'), function(i){ if (i.type != 'hidden')
            o.push([i.tagName.toLowerCase(), i.type||'', 'name=' + (i.name||''), i.offsetParent ? 'shown' : 'not shown'].join(' ')); }); return JSON.stringify(o.slice(0,8)); })()"""
        fun icons() = js(SessionRenewer.ACCOUNT_ICONS_JS)
        try {
            for (start in listOf("https://www.redgifs.com/", LoginActivity.SIGN_IN_PAGE)) {
                open("about:blank"); Thread.sleep(800)
                open(start)
                var found = emptyList<String>()
                for (i in 1..20) { Thread.sleep(1000); found = icons(); if (found.isNotEmpty() && i >= 6) break }
                note("at ${js(where)}: fields ${js(fields)}")
                found.chunked(4).forEachIndexed { i, part -> note("at ${js(where)}, pressable without words (${i + 1}): $part") }
                val pressed = js(SessionRenewer.PRESS_ACCOUNT_JS)
                Thread.sleep(5000)
                note("pressed ${pressed}; now at ${js(where)}: fields ${js(fields)}; log-in words ${js(SessionRenewer.LOG_IN_WORDS_JS)}")
            }
        } finally {
            inst.runOnMainSync { web.stopLoading(); web.destroy() }
        }
    }

    /**
     * The shape of the site's sign-in form, as a visitor: where it is (paths), which fields it has (type, name,
     * what the browser is told to fill in) and which frames it sits in (hosts). Nothing is typed, sent or pressed
     * but a "log in" link or button; no picture or clip is fetched.
     */
    @Test fun theShapeOfTheSignInForm() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveRenewal") == "1")
        val app = ApplicationProvider.getApplicationContext<RedGrabApp>()
        val inst = InstrumentationRegistry.getInstrumentation()
        fun note(what: String) = Log.i("RedGrabTest", "sign-in form: $what")
        lateinit var web: android.webkit.WebView
        inst.runOnMainSync {
            web = android.webkit.WebView(app).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.blockNetworkImage = true
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldInterceptRequest(view: android.webkit.WebView, req: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? =
                        if (req.url.host == "media.redgifs.com" || req.url.host == "userpic.redgifs.com") android.webkit.WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))) else null
                }
                measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY))
                layout(0, 0, 1080, 1920)
            }
        }
        fun js(code: String): List<String> {
            val latch = java.util.concurrent.CountDownLatch(1)
            var raw: String? = null
            inst.runOnMainSync { web.evaluateJavascript(code) { raw = it; latch.countDown() } }
            latch.await(10, java.util.concurrent.TimeUnit.SECONDS)
            return SessionRenewer.parseList(raw)
        }
        fun open(url: String) { inst.runOnMainSync { web.loadUrl(url) } }
        // Words only where they are about signing in; digits masked, so nothing that names anyone gets through.
        val words = "/log.?in|sign.?in|sign.?up|register|account|auth/i"
        val links = """(function(){ var o = {}; [].forEach.call(document.querySelectorAll('a[href]'), function(a){ try { var u = new URL(a.href);
            if ($words.test(u.pathname)) o[u.host + u.pathname.replace(/[0-9]/g,'#').slice(0,40)] = 1; } catch(e){} }); return JSON.stringify(Object.keys(o).slice(0,12)); })()"""
        val buttons = """(function(){ var o = {}; [].forEach.call(document.querySelectorAll('button,[role=button]'), function(b){ var t = (b.innerText||b.getAttribute('aria-label')||'').trim();
            if (t.length < 24 && $words.test(t)) o[t.replace(/[0-9]/g,'#')] = 1; }); return JSON.stringify(Object.keys(o).slice(0,12)); })()"""
        val fields = """(function(){ function f(i){ return [i.tagName.toLowerCase(), i.type||'', 'name=' + (i.name||''), 'id=' + (i.id||'').replace(/[0-9]/g,'#').slice(0,24), 'fill=' + (i.autocomplete||''),
            'hint=' + (i.placeholder||'').slice(0,24), i.offsetParent ? 'shown' : 'not shown'].join(' '); }
            var o = [location.host + location.pathname.replace(/[0-9]/g,'#').slice(0,40), 'forms ' + document.forms.length];
            [].forEach.call(document.querySelectorAll('input,textarea'), function(i){ if (i.type != 'hidden') o.push(f(i)); });
            [].forEach.call(document.querySelectorAll('iframe'), function(i){ try { o.push('frame ' + new URL(i.src, location.href).host); } catch(e){} });
            return JSON.stringify(o.slice(0,16)); })()"""
        val press = """(function(){ var hit = ''; [].some.call(document.querySelectorAll('a,button,[role=button]'), function(b){ var t = (b.innerText||b.getAttribute('aria-label')||'').trim();
            if (t.length < 24 && /^(log.?in|sign.?in)$/i.test(t)) { b.click(); hit = t; return true; } return false; }); return JSON.stringify([hit]); })()"""
        try {
            open("https://www.redgifs.com/")
            var found = emptyList<String>()
            for (i in 1..20) { Thread.sleep(1000); found = js(links) + js(buttons); if (found.isNotEmpty() && i >= 6) break }
            note("on the first page, links ${js(links)}, buttons ${js(buttons)}")
            note("first page fields ${js(fields)}")
            val pressed = js(press)
            Thread.sleep(6000)
            note("after pressing $pressed: ${js(fields)}")
            // The form's own address, opened as the app's sign-in screen opens it; and the name filled in as the app does it.
            open("about:blank"); Thread.sleep(1000)
            open(LoginActivity.SIGN_IN_PAGE)
            Thread.sleep(10_000)
            note("opened the form's address: ${js(fields)}")
            val filled = js(SessionRenewer.nameFieldJs("sample-name"))
            Thread.sleep(1500)
            note("filling in a sample name: ${filled.take(2)}, the field then holds it: ${js("JSON.stringify([String((document.querySelector('input[name=\"login\"]')||{}).value === 'sample-name')])")}")
            // What sends the form: its buttons in shape only (kind, a short label with digits masked, whether they can be pressed), and
            // what the app would do with it. Nothing is pressed and nothing is sent: the name is a sample.
            note("the form's buttons: ${js("""(function(){ var f = document.querySelector('input[name="login"]'); if (!f) return JSON.stringify(['no field']); if (!f.form) return JSON.stringify(['field outside a form']);
                var o = ['password fields ' + f.form.querySelectorAll('input[type="password"]').length];
                [].forEach.call(f.form.querySelectorAll('button, input[type="submit"]'), function(b){ o.push([b.tagName.toLowerCase(), 'type=' + (b.getAttribute('type')||''), '"' + (b.innerText||b.value||'').trim().replace(/[0-9]/g,'#').slice(0,24) + '"',
                    (b.disabled || b.getAttribute('aria-disabled') === 'true') ? 'off' : 'on', b.offsetParent ? 'shown' : 'not shown'].join(' ')); });
                return JSON.stringify(o.slice(0,10)); })()""")}; the app would: ${js(SessionRenewer.sendFormJs("sample-name", press = false))}")
            // How the site's own code speaks of signing in and renewing: addresses and words from its scripts, nothing of anyone.
            val code = js("""(function(){ window.__found = window.__found || null; if (window.__found) return JSON.stringify(window.__found);
                var srcs = [].map.call(document.querySelectorAll('script[src]'), function(x){ return x.src; }).filter(function(u){ try { return /redgifs\.com${'$'}/.test(new URL(u).host); } catch(e){ return false; } }).slice(0, 40);
                var out = {}; var left = srcs.length; if (!left) { window.__found = ['no scripts']; return JSON.stringify([]); }
                srcs.forEach(function(u){ fetch(u).then(function(r){ return r.text(); }).then(function(t){
                    var m, re = /["'`]([^"'`\s]{0,50}(?:auth|token|refresh|signin|session|oauth)[^"'`\s]{0,40})["'`]/gi;
                    while ((m = re.exec(t)) && Object.keys(out).length < 120) { var v = m[1]; if (/^(\/|https?:|v[0-9]\/)/.test(v) || /refresh|grant|oauth/i.test(v)) out[v.slice(0, 90)] = 1; }
                }).catch(function(){}).then(function(){ if (--left <= 0) window.__found = ['scripts ' + srcs.length].concat(Object.keys(out).sort()); }); });
                return JSON.stringify([]); })()""")
            var words = code
            for (i in 1..25) { if (words.isNotEmpty()) break; Thread.sleep(1000); words = js("JSON.stringify(window.__found || [])") }
            words.chunked(12).forEachIndexed { i, part -> note("the site's code on signing in (${i + 1}): $part") }
        } finally {
            inst.runOnMainSync { web.stopLoading(); web.destroy() }
        }
    }
}
