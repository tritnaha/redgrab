package app.redgrab

import android.content.pm.PackageInstaller
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/** An update ends the app: never while the RedGifs session is being renewed, and none is begun once the installer has the file. Nothing is installed here and no site is reached. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class UpdateHoldTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val next = Updater.Release("99.1", 9901, "https://x.invalid/a.apk", 3, "")
    private val sessions: List<PackageInstaller.SessionInfo> get() = app.packageManager.packageInstaller.mySessions

    @Before fun begin() {
        app.library.prefs.apply { token = "h." + java.util.Base64.getUrlEncoder().encodeToString("""{"sub":"u1"}""".toByteArray()) + ".s"; userAgent = "TestBrowser/1.0" }
        File(app.cacheDir, "update").mkdirs(); File(app.cacheDir, "update/RedGrab-9901.apk").writeText("apk"); SessionRenewer.forget()
        // (The installer here answers at once, with no word of how it went: as if the update had failed. Nobody hears it.)
        shadowOf(app).registeredReceivers.map { it.broadcastReceiver }.filter { it is UpdateReceiver }.forEach(app::unregisterReceiver)
    }
    @After fun end() { visitForTests = null; SessionRenewer.letGo(); SessionRenewer.forget(); scope.cancel() }

    private fun pass(ms: Long) { shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS); Thread.sleep(20) }
    private fun until(what: String, ok: () -> Boolean) { repeat(300) { pass(1); if (ok()) return }; error(what) }

    @Test fun theUpdateWaitsForTheRenewalAndNoneIsBegunAfterIt() {
        val site = CompletableDeferred<String?>(); var visits = 0; visitForTests = { visits++; site.await() }
        val renewal = scope.async { SessionRenewer.renew(app, asked = true) }; until("not begun") { visits == 1 }
        val update = scope.async { Updater.install(app, next) }
        repeat(25) { pass(1) }; assertTrue("handed over while the session was being renewed", sessions.isEmpty()); assertFalse(update.isCompleted)
        assertEquals("nothing says that the app is about to close", Updater.State.Installing(next), Updater.state.value)
        site.complete(app.library.prefs.token); until("the renewal hasn't ended") { renewal.isCompleted }; until("not handed over") { update.isCompleted }
        assertEquals(1, sessions.size); assertEquals(Updater.State.Installing(next), Updater.state.value)
        // Until the app is replaced no other one is begun.
        SessionRenewer.forget(); val later = scope.async { SessionRenewer.renew(app, asked = true) }
        repeat(25) { pass(1) }; assertEquals(1, visits); assertFalse(later.isCompleted)
        // It wasn't replaced after all: the session is renewed as ever.
        Updater.failed("The update was cancelled."); until("still held") { later.isCompleted }; assertEquals(2, visits)
    }

    /** Android never says what came of it: a minute and a half later it is over by itself, once. */
    @Test fun withoutAnAnswerItIsOverByItself() {
        var visits = 0; visitForTests = { visits++; app.library.prefs.token }
        val update = scope.async { Updater.install(app, next) }; until("not handed over") { update.isCompleted }
        val later = scope.async { SessionRenewer.renew(app, asked = true) }; repeat(10) { pass(1_000) }; assertEquals(0, visits)
        pass(90_000); until("still held") { later.isCompleted }; assertEquals(1, visits)
        Updater.failed("late"); SessionRenewer.letGo(); SessionRenewer.forget()
        val again = scope.async { SessionRenewer.renew(app, asked = true) }; until("held for good") { again.isCompleted }; assertEquals(2, visits)
    }

    /** Stopped by Android while it waits for the last page to close: the session can be renewed as ever, and the update is offered again. */
    @Test fun anUpdateThatIsCutShortHoldsNothing() {
        var visits = 0; visitForTests = { visits++; app.library.prefs.token }; val page = CompletableDeferred<Unit>(); SessionRenewer.afterwards { page.await() }
        val update = scope.async { Updater.install(app, next) }; repeat(25) { pass(1) }; assertTrue(sessions.isEmpty()); assertFalse(update.isCompleted)
        update.cancel(); until("not ended") { update.isCompleted }; assertEquals(Updater.State.Ready(next), Updater.state.value)
        val later = scope.async { SessionRenewer.renew(app, asked = true) }; until("held") { later.isCompleted }; assertEquals(1, visits)
        page.complete(Unit); val closed = scope.async { SessionRenewer.settled() }; until("the page is still there") { closed.isCompleted }
    }

    /** You opened the app, or are signing in, while it waited: it isn't closed under your hands. One you asked for goes on. */
    @Test fun whatIsInUseByThenIsNotReplaced() {
        val site = CompletableDeferred<String?>(); var visits = 0; visitForTests = { visits++; site.await() }; val was = RedGrabApp.inFront
        try {
            RedGrabApp.inFront = false; assertFalse(Updater.busy); scope.async { SessionRenewer.renew(app, asked = true) }; until("not begun") { visits == 1 }
            val update = scope.async { Updater.install(app, next, ifIdle = true) }; repeat(25) { pass(1) }; assertFalse(update.isCompleted)
            RedGrabApp.inFront = true; site.complete(app.library.prefs.token); until("not ended") { update.isCompleted }
            assertTrue(sessions.isEmpty()); assertEquals(Updater.State.Ready(next), Updater.state.value)
            SessionRenewer.forget(); val later = scope.async { SessionRenewer.renew(app, asked = true) }; until("held") { later.isCompleted }; assertEquals(2, visits)
            val mine = scope.async { Updater.install(app, next) }; until("not handed over") { mine.isCompleted }; assertEquals(1, sessions.size)
        } finally { RedGrabApp.inFront = was }
        // A sign-in that is open counts, also while the code is being fetched from another app.
        RedGrabApp.inFront = false
        val c = org.robolectric.Robolectric.buildActivity(LoginActivity::class.java); assertFalse(Updater.busy)
        try { c.create(); assertTrue(Updater.busy); c.recreate(); assertEquals(1, AppLock.pages) } finally { c.destroy(); RedGrabApp.inFront = was }; assertEquals(0, AppLock.pages)
    }

    /** Android wants a yes and nobody looks: the sign-in can be renewed, and the app offers the update again. */
    @Test fun anUpdateThatWaitsForAYesIsOfferedAgain() {
        val update = scope.async { Updater.install(app, next) }; until("not handed over") { update.isCompleted }; assertEquals(Updater.State.Installing(next), Updater.state.value)
        Updater.waiting(); assertEquals(Updater.State.Ready(next), Updater.state.value)
        var visits = 0; visitForTests = { visits++; app.library.prefs.token }; val later = scope.async { SessionRenewer.renew(app, asked = true) }; until("held") { later.isCompleted }; assertEquals(1, visits)
        // (One that failed stays as it is.)
        Updater.failed("x"); Updater.waiting(); assertEquals(Updater.State.Failed("x"), Updater.state.value)
    }

    /** The file is gone, or the installer refuses: nothing is held. */
    @Test fun anUpdateThatCannotBeStartedHoldsNothing() {
        File(app.cacheDir, "update/RedGrab-9901.apk").delete(); var visits = 0; visitForTests = { visits++; app.library.prefs.token }
        val update = scope.async { Updater.install(app, next) }; until("not ended") { update.isCompleted }
        val later = scope.async { SessionRenewer.renew(app, asked = true) }; until("held") { later.isCompleted }; assertEquals(1, visits)
    }
}
