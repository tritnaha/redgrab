package app.redgrab

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every button of the clip view can be pressed: whole, on the screen, clear of Android's bar and not behind another one, on a phone
 * 384 dp wide with normal and with the largest letters, upright and turned, with everything the panel can hold.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class)
class ClipButtonsPlaceTest {
    private val app get() = RuntimeEnvironment.getApplication() as RedGrabApp

    private fun wrong(where: String, phone: LookPhone, nav: Boolean): List<String> {
        val d = phone.activity.resources.displayMetrics.density; val out = arrayListOf<String>()
        val w = phone.root.width / d - if (nav && phone.root.width > phone.root.height) 48 else 0; val h = phone.root.height / d - if (nav && phone.root.width < phone.root.height) 48 else 0
        val there = phone.nodes(merged = true).filter { it.config.getOrNull(SemanticsActions.OnClick) != null }.map { n ->
            val b = n.boundsInWindow
            val name = n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text ?: "?"
            name to Rect(b.left / d, b.top / d, b.right / d, b.bottom / d)
        }
        for (what in listOf("Close", "Hide details", "Saved", "WhatsApp", "Edit", "Related clips", "Edit info", "Delete") + (if (nav) listOf() else listOf("Back")) + (if (where.startsWith("turned")) listOf("Turn upright") else listOf())) {
            val b = there.firstOrNull { it.first == what }?.second
            if (b == null) { out += "$where: no \"$what\""; continue }
            if (b.width < 34 || b.height < 34) out += "$where: \"$what\" is %.0f x %.0f dp".format(b.width, b.height)
            if (b.bottom > h + 1 || b.right > w + 1) out += "$where: \"$what\" is outside or under Android's bar"
            there.filter { it.first != what }.forEach { (other, o) -> val i = b.intersect(o); if (i.width > 1 && i.height > 1) out += "$where: \"$other\" is over \"$what\"" }
        }
        return out
    }

    @Test fun everyButtonCanBePressed() {
        val vm = MainViewModel(app); LookPhone.library(vm, app); val out = arrayListOf<String>()
        vm.changeNamesOnClip(true)
        for (turned in listOf(false, true)) for (font in listOf(1f, 1.3f, 2f)) {
            val phone = LookPhone(if (turned) LookPhone.SIDEWAYS else LookPhone.UPRIGHT, font)
            phone.clip(vm, if (turned) "wide" else "tall", turned); vm.changePlayerInfo(true)
            for (bar in listOf(true, false)) { vm.changeAndroidBar(bar); phone.bars(bar); phone.pass(300); out += wrong("${if (turned) "turned" else "upright"}, letters $font, ${if (bar) "with" else "without"} Android's bar", phone, bar) }
            vm.player = null; phone.pass(50); phone.close()
        }
        assertTrue(out.joinToString("\n", "\n"), out.isEmpty())
    }
}
