package app.redgrab

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView

/**
 * What one site left in the app's built-in browser: its cookies and what its pages stored there. Removed for that site
 * alone; the other sites' stay (RedGifs' are needed to renew its session).
 */
object SiteData {
    val REDDIT = listOf("www.reddit.com", "reddit.com", "old.reddit.com", "accounts.reddit.com")
    val SEX = listOf("www.sex.com", "sex.com")

    /** Forgets the sign-in cookies of [hosts] (all of one [domain]). */
    fun forgetCookies(domain: String, hosts: List<String>) = runCatching {
        val cm = CookieManager.getInstance()
        for (url in hosts.map { "https://$it/" }) {
            val names = cm.getCookie(url)?.split(';')?.mapNotNull { it.substringBefore('=').trim().takeIf(String::isNotEmpty) } ?: continue
            for (n in names) {
                // A cookie is replaced only by one with the same scope, so both common scopes are cleared.
                cm.setCookie(url, "$n=; Max-Age=0; Path=/; Secure")
                cm.setCookie(url, "$n=; Max-Age=0; Path=/; Domain=.$domain; Secure")
            }
        }
        cm.flush()
    }

    /** The whole page that is shown under a site's address to empty what that site stored. Nothing is fetched. */
    internal const val EMPTY_PAGE = """<html><body><script>
        function over(){ document.title = 'emptied'; }
        try { localStorage.clear(); } catch (e) {}
        try { sessionStorage.clear(); } catch (e) {}
        var jobs = [];
        try { if (window.indexedDB && indexedDB.databases) jobs.push(indexedDB.databases().then(function(l){ l.forEach(function(d){ if (d.name) indexedDB.deleteDatabase(d.name); }); })); } catch (e) {}
        try { if (window.caches) jobs.push(caches.keys().then(function(k){ return Promise.all(k.map(function(n){ return caches.delete(n); })); })); } catch (e) {}
        try { if (navigator.serviceWorker) jobs.push(navigator.serviceWorker.getRegistrations().then(function(r){ return Promise.all(r.map(function(x){ return x.unregister(); })); })); } catch (e) {}
        Promise.all(jobs.map(function(j){ return j.catch(function(){}); })).then(over, over);
        </script></body></html>"""

    /**
     * Signing out of a site: its cookies go, and so does what its pages stored (the browser has no way to remove that for
     * one site from outside, so an empty page under each of the site's addresses clears its own). [done] runs when it is over.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun forget(ctx: Context, domain: String, hosts: List<String>, done: () -> Unit = {}) {
        forgetCookies(domain, hosts)
        val main = Handler(Looper.getMainLooper())
        main.post {
            runCatching {
                val w = WebView(ctx.applicationContext)
                w.settings.javaScriptEnabled = true
                w.settings.domStorageEnabled = true
                w.settings.blockNetworkLoads = true
                val left = ArrayDeque(hosts)
                var at = 0 // which page is up: a late answer from an earlier one is ignored
                fun next() {
                    val turn = ++at
                    val host = left.removeFirstOrNull() ?: run { w.destroy(); done(); return }
                    w.loadDataWithBaseURL("https://$host/", EMPTY_PAGE, "text/html", "utf-8", null)
                    // A page that never reports back doesn't hold the rest up.
                    main.postDelayed({ if (at == turn) next() }, 4_000)
                }
                w.webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView, title: String?) { if (title == "emptied") { val turn = at; main.post { if (at == turn) next() } } }
                }
                next()
            }.onFailure { AppLog.w("What the site's pages stored couldn't be cleared: ${it.javaClass.simpleName}"); done() }
        }
    }
}
