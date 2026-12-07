package app.redgrab

import android.app.Activity
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import androidx.test.core.app.ActivityScenario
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
 * Once with the page in no window (as from a background job) and once in the window of the screen in front.
 * Runs only when asked for: `am instrument -e liveRenewal 1`.
 */
@RunWith(AndroidJUnit4::class)
class RenewalLookTest {
    @Test fun whatThePageOutOfSightMeetsOnTheRealSite() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveRenewal") == "1")
        val app = ApplicationProvider.getApplicationContext<RedGrabApp>()
        val ua = WebSettings.getDefaultUserAgent(app)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var screen: Activity
            scenario.onActivity { screen = it }
            for (inWindow in listOf(false, true)) {
                // From nothing each time, so the second look doesn't find what the first left.
                scenario.onActivity { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData() }
                val seen = SessionRenewer.Seen()
                runBlocking { withTimeoutOrNull(30_000) { SessionRenewer.capture(app, ua, seen, host = if (inWindow) screen else null, check = false) } }
                Log.i("RedGrabTest", "the page out of sight, ${if (inWindow) "in the window in front" else "in no window"}: ${seen.describe()}")
            }
        }
    }
}
