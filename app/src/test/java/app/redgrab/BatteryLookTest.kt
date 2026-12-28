package app.redgrab

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.redgrab.BatteryUse.Kind
import app.redgrab.ui.AppThemes
import app.redgrab.ui.BatteryView
import app.redgrab.ui.Head
import app.redgrab.ui.RedGrabTheme
import app.redgrab.ui.SettingsScreen
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/**
 * Draws "Battery used" on the computer, with figures that are made up: the row in Settings (the real screen, found through
 * its search) and the page, in the themes and at the largest letters. For judging the look; only with LOOKS set, as [LooksTest].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = "w412dp-h915dp-420dpi")
class BatteryLookTest {
    companion object {
        @org.junit.BeforeClass @JvmStatic fun onlyWhenAskedFor() = assumeTrue("LOOKS isn't set", System.getenv("LOOKS") != null)
    }

    /** A few days of use, told to a book as the app would. */
    private fun sample(): BatteryBook {
        val m = object : Meters {
            var awake = 0L; var cpu = 0L; var day = java.time.LocalDate.now().toEpochDay() - 5
            override fun awake() = awake
            override fun elapsed() = awake
            override fun cpu() = cpu
            override fun threadCpu() = 0L
            override fun today() = day
        }
        val b = BatteryBook(m); var charge = 4_300_000L; var lit = true; var plugged = false
        fun look() = b.look(PhoneState(plugged, 88, charge, -450, 'w', lit))
        fun minutes(n: Int, mah: Double, cpu: Long) = repeat(n) { m.awake += 60_000; m.cpu += cpu; if (!plugged) charge -= (mah * 1000).toLong(); look() }
        look()
        repeat(6) { day ->
            charge = 4_300_000L; look()
            repeat(5) { b.starting(); m.awake += 700; m.cpu += 1200; b.started() }
            b.front(on = true, main = true); b.screen(Kind.Still); minutes(4 + day, 5.2, 900)
            repeat(6) { b.play(Kind.Moving, true) }; b.data(38_000_000); minutes(16 + day * 2, 8.4, 5200)
            b.begin(Kind.Previews, video = true); minutes(3, 9.6, 9000); b.did(Kind.Previews, 14); b.end(Kind.Previews, video = true)
            repeat(6) { b.play(Kind.Moving, false) }; b.screen(Kind.Clip); b.play(Kind.Clip, true); b.data(412_000_000); minutes(21 + day, 6.9, 2600); b.play(Kind.Clip, false)
            b.screen(Kind.Screens); minutes(2, 5.0, 1100)
            b.front(on = false, main = false); lit = false; look()
            b.begin(Kind.Backup); b.did(Kind.Backup, 23); minutes(14, 2.6, 7600); b.end(Kind.Backup)
            b.begin(Kind.Sync); minutes(1, 1.5, 3100); b.end(Kind.Sync)
            plugged = true; look(); b.begin(Kind.Backup); minutes(40, 0.0, 7000); b.end(Kind.Backup); plugged = false; lit = true; look()
            b.counted(mapOf(Count.Clock to 5_000_000L * (day + 1), Count.Cpu to 460_000L * (day + 1), Count.Video to 2_900_000L * (day + 1), Count.Held to 960_000L * (day + 1)), 1)
            if (day < 5) m.day++
        }
        return b
    }

    @Test fun theRowAndThePage() {
        System.setProperty("roborazzi.test.record", "true")
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, ComponentActivity::class.java))
        val b = sample(); BatteryUse.book = b
        val vm = MainViewModel(app); vm.settingsQuery = "battery"
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        fun drawn(name: String) { repeat(8) { shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS); Thread.sleep(30) }; captureScreenRoboImage("build/looks/battery-$name.png") }
        activity.setContent { RedGrabTheme(vm.themeId) { SettingsScreen(vm, {}, {}, false) } }
        drawn("row")
        val today = b.table(1); val week = b.table(7)
        for (t in AppThemes.all.filter { it.look.head != Head.Classic } + AppThemes.all.first() + AppThemes.all.first { !it.isDark })
            captureRoboImage(filePath = "build/looks/battery-page-${t.id}.png") { RedGrabTheme(t.id) { BatteryView(1, week, false, {}, {}, {}, {}) } }
        captureRoboImage(filePath = "build/looks/battery-today.png") { RedGrabTheme(vm.themeId) { BatteryView(0, today, false, {}, {}, {}, {}) } }
        captureRoboImage(filePath = "build/looks/battery-nothing.png") { RedGrabTheme(vm.themeId) { BatteryView(0, BatteryBook(PhoneMeters(app)).table(1), false, {}, {}, {}, {}) } }
        for (scale in listOf(1.3f, 2f)) captureRoboImage(filePath = "build/looks/battery-letters-$scale.png") {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { RedGrabTheme(vm.themeId) { BatteryView(1, week, false, {}, {}, {}, {}) } }
        }
        // The largest letters on the real screen, and the page to its end.
        RuntimeEnvironment.setFontScale(2f)
        val large = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        large.setContent { RedGrabTheme(vm.themeId) { SettingsScreen(vm, {}, {}, false) } }
        drawn("row-letters-2.0")
        RuntimeEnvironment.setFontScale(1f); RuntimeEnvironment.setQualifiers("+h1500dp")
        captureRoboImage(filePath = "build/looks/battery-whole.png") { RedGrabTheme(vm.themeId) { BatteryView(1, week, false, {}, {}, {}, {}) } }
        println("BATTERY TEXT\n${BatteryUse.report(app)}\nBATTERY DETAILS\n${BugReport.details(app)}")
        BatteryUse.book = null
    }
}
