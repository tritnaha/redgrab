package app.redgrab

import android.content.Intent
import android.os.BatteryManager
import android.os.Looper
import androidx.activity.ComponentActivity
import app.redgrab.BatteryUse.Kind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.util.concurrent.TimeUnit

/** What looks at the phone while the app runs (see [BatteryUse.install]), with the real app class on the computer: when it looks, what it takes from Android, when it saves. The phone's clock stands until the test moves it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = RedGrabApp::class)
class BatteryLoopTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp
    private val file get() = File(app.filesDir, "battery.tsv")

    private fun battery(plugged: Int) = app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 80).putExtra(BatteryManager.EXTRA_SCALE, 100).putExtra(BatteryManager.EXTRA_PLUGGED, plugged))
    private fun settle() = shadowOf(Looper.getMainLooper()).idle()
    /** Waits for the other thread, in real time. */
    private fun until(what: String, seconds: Int = 8, f: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!f()) { assertTrue("$what:\n" + BatteryUse.book?.raw(), System.nanoTime() < end); settle(); Thread.sleep(20) }
    }
    /** The last looks at the phone: whether it was on the charger. */
    private fun looks(b: BatteryBook) = Regex(" 80 (true|false) ").findAll(b.raw().substringAfter("Last looks")).map { it.groupValues[1].toBoolean() }.toList()
    private fun start(): BatteryBook { BatteryUse.stop(); BatteryUse.install(app); return BatteryUse.book!!.also { b -> until("the first look") { looks(b).isNotEmpty() } } }

    @After fun over() { BatteryUse.stop(); file.delete() }

    @Test fun theChargerIsSeenAndLeavingSaves() {
        battery(0); file.delete()
        val b = start(); assertEquals(listOf(false), looks(b)); assertTrue("starting", b.busy)
        shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, ComponentActivity::class.java))
        val screen = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume(); settle()
        b.screen(Kind.Still); ShadowSystemClock.advanceBy(60, TimeUnit.SECONDS)
        // Android says that the charger came, and a moment later that the battery is on it.
        app.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED)); settle(); Thread.sleep(300); battery(BatteryManager.BATTERY_PLUGGED_AC)
        until("the charger") { looks(b).last() }
        ShadowSystemClock.advanceBy(40, TimeUnit.SECONDS)
        app.sendBroadcast(Intent(Intent.ACTION_POWER_DISCONNECTED)); settle(); Thread.sleep(300); battery(0)
        until("the charger is off") { !looks(b).last() }
        val t = b.table(1)
        assertEquals("another screen than the main one", 60_000L, t.lines.first { it.kind == Kind.Screens }.ms); assertEquals(40_000L, t.charging)
        // Left: looked at and written at once, and then nothing runs.
        val before = looks(b).size
        screen.pause().stop(); settle(); until("looked at and saved") { looks(b).size > before && file.exists() }
        assertFalse(b.busy); assertTrue(file.readText(), "\tScreens/b" in file.readText())
        // (Here the app has started twice, so it hears twice that the screen was left; the second time may come after that look.)
        Thread.sleep(300)
        val n = looks(b).size; ShadowSystemClock.advanceBy(600, TimeUnit.SECONDS); Thread.sleep(300); assertEquals("nothing looks while the app is closed", n, looks(b).size)
        // The next run takes up what was written.
        val next = start(); assertEquals(60_000L, next.table(1).lines.first { it.kind == Kind.Screens }.ms)
    }
}
