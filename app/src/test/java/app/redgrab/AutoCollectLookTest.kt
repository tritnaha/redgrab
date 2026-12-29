package app.redgrab

import androidx.compose.foundation.layout.Box
import app.redgrab.ui.AutoCollectDialog
import app.redgrab.ui.SettingsScreen
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws "Also add to RedGifs" in Settings → Downloads, what is asked there, and the clip view with that collection (with LOOKS=1). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = LookPhone.UPRIGHT, application = RedGrabApp::class)
class AutoCollectLookTest {
    @Test fun theCollectionSavedClipsGoInto() {
        assumeTrue(System.getenv("LOOKS") != null)
        val app = RuntimeEnvironment.getApplication() as RedGrabApp
        val vm = Vms.of(app); val lib = vm.library
        LookPhone.library(vm, app)
        val token = "h." + java.util.Base64.getUrlEncoder().encodeToString("""{"sub":"u1"}""".toByteArray()) + ".s"
        lib.prefs.collectionCounts = mapOf("c1" to 4, "c2" to 0, "c3" to 0); lib.prefs.token = token; lib.prefs.userAgent = "ua"; lib.prefs.tokenExp = System.currentTimeMillis() / 1000 + 86_400; vm.signedIn = true; vm.includeCollections = true; lib.prefs.includeCollections = true
        val one = lib.state.value.clips.first { it.id == "new" }
        val here = (1..2600).map { n -> one.copy(id = "h$n", sources = setOf("Liked"), colIds = if (n <= 4) setOf("c1") else emptySet(), cols = if (n <= 4) setOf("c1") else emptySet()) }
        val cols = listOf(RgCollection("c1", "Saved clips", 1204), RgCollection("c2", "Favourites", 88), RgCollection("c3", "A collection with quite a long name that goes on for a while", 12))
        lib._state.value = lib.state.value.copy(clips = lib.state.value.clips + here, qualities = lib.state.value.qualities + here.associate { it.id to setOf(Quality.HD) }, collections = cols)
        for (font in listOf(1f, 2f)) {
            fun draw(name: String, p: AutoCollect.Progress = AutoCollect.Progress(), set: () -> Unit = {}) {
                vm.settingsPage = null; vm.settingsQuery = "also add to redgifs"; vm.choosingCollect = false; set()
                val phone = LookPhone(LookPhone.UPRIGHT, font)
                phone.show(vm) { Box { SettingsScreen(vm, {}, {}, false); AutoCollectDialog(vm) } }; phone.pass(300); AutoCollect.progress.value = p; phone.pass(100)
                phone.draw("collect-$name-font${font.toInt()}"); phone.close()
            }
            fun on(col: RgCollection?) { lib.setAutoCollection(col); vm.autoCollect = lib.prefs.autoCollect to lib.prefs.autoCollectName }
            on(null); draw("off"); draw("choose") { vm.choosingCollect = true }
            on(cols[0]); draw("on"); draw("going", AutoCollect.Progress(1356, 2596, 3)); draw("waits", AutoCollect.Progress(1356, 2596, 0, until = System.currentTimeMillis() + 900_000)); draw("gone", AutoCollect.Progress(1356, 2596, gone = true))
            on(cols[2]); draw("long"); draw("chosen") { vm.choosingCollect = true }
            // Under a clip it stands last, and the collection it was put into by hand first.
            on(cols[0])
            lib._state.value = lib.state.value.copy(clips = lib.state.value.clips.map { if (it.id == "tall") it.copy(cols = setOf("c1", "c2"), colIds = setOf("c1", "c2")) else it })
            val phone = LookPhone(LookPhone.UPRIGHT, font); phone.clip(vm, "tall"); vm.changePlayerInfo(true); phone.bars(true); phone.draw("collect-clip-font${font.toInt()}"); vm.player = null; phone.pass(50); phone.close()
        }
        lib.setAutoCollection(null); lib.prefs.token = null
    }
}
