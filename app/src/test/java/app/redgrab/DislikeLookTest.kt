package app.redgrab

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.redgrab.ui.AppThemes
import app.redgrab.ui.ContentPrefsDialog
import app.redgrab.ui.DiscoverScreen
import app.redgrab.ui.DislikeDraft
import app.redgrab.ui.DislikeSheet
import app.redgrab.ui.askDislike
import app.redgrab.ui.wrongDraft
import app.redgrab.ui.HiddenHereSheet
import app.redgrab.ui.Hides
import app.redgrab.ui.HidingSheet
import app.redgrab.ui.PlayerScreen
import app.redgrab.ui.SettingsGroup
import app.redgrab.ui.SettingsScreen
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Draws what belongs to "Dislike" on the computer: the question, the tiles that are plain or blurred, the clip view, the lists and the
 * settings. The real screens with made-up clips and pictures. For judging the look; only with LOOKS set, as [LooksTest]. The pictures
 * go to app/build/looks.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = RedGrabApp::class, qualifiers = LookPhone.UPRIGHT)
class DislikeLookTest {
    companion object {
        @org.junit.BeforeClass @JvmStatic fun onlyWhenAskedFor() = assumeTrue("LOOKS isn't set", System.getenv("LOOKS") != null)
    }

    private lateinit var vm: MainViewModel
    private lateinit var app: RedGrabApp
    private val feed = Feed.EromeSearch("quiet hills")
    private val held = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val heads by lazy { LookHeads.read(app.assets.open(LookHeads.NUMBERS).readBytes(), app.assets.open(LookHeads.ABOUT).reader().readText()) }

    /** A picture that scores [z] on the line for [concept]. */
    private fun scoring(concept: String, z: (Cuts) -> Float): FloatArray {
        val l = heads.trained(concept)!!; val long = sqrt(l.w.sumOf { it.toDouble() * it })
        val a = DoubleArray(512) { l.w[it] / long }
        val b = DoubleArray(512) { ((it * 7919) % 13 - 6).toDouble() }; val along = b.indices.sumOf { b[it] * a[it] }; for (i in b.indices) b[i] -= along * a[i]
        val wide = sqrt(b.sumOf { it * it }); val c = ((z(l.cuts) + l.offset) / long).coerceIn(-1.0, 1.0); val s = sqrt(1 - c * c)
        return FloatArray(512) { (c * a[it] + s * b[it] / wide).toFloat() }
    }
    private val eye = object : Looker {
        override suspend fun picture(c: Clip): FloatArray? = when (c.user) {
            "slow" -> { held.await(); null }
            "maybe" -> scoring(DislikeWords.BLACK_MAN) { (it.doubt + it.sure) / 2 }
            "surely" -> scoring(DislikeWords.BLACK_MAN) { it.sure + .5f }
            else -> scoring(DislikeWords.BLACK_MAN) { it.no - 2 }
        }
        override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
        override suspend fun sentence(s: String): FloatArray? = null
    }

    /** Hills under a sky. */
    private fun picture(i: Int): String {
        val f = File(app.cacheDir, "look$i.png"); val b = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val hue = i * 47f % 360
        fun hsv(h: Float, s: Float, v: Float) = android.graphics.Color.HSVToColor(floatArrayOf((h + 360) % 360, s, v))
        p.shader = LinearGradient(0f, 0f, 0f, 480f, hsv(hue, .5f, .9f), hsv(hue + 40, .3f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, 360f, 640f, p); p.shader = null
        p.color = hsv(hue + 60, .2f, 1f); c.drawCircle(90f + i * 37 % 180, 150f, 40f, p)
        repeat(3) { l -> p.color = hsv(hue + 180, .5f, .55f - l * .13f); c.drawOval(-200f + l * 130 + i * 13 % 50, 330f + l * 90, 460f + l * 120, 900f, p) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return "file://${f.path}"
    }
    private fun clip(i: Int, user: String) = Clip(id = "er-look$i", hd = "https://x.invalid/$i.mp4", sd = null, thumb = picture(i), duration = 5.0 + i, width = 1080, height = 1920, hasAudio = true,
        user = user, created = 1L + i, sources = emptySet(), tags = listOf("Quiet hills", "Morning light", "Walking", "Outdoors", "A longer tag with words"))

    private fun idle(ms: Long = 1) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun until(what: String, ok: () -> Boolean) { repeat(400) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); idle(); if (ok()) return; Thread.sleep(25) }; error(what) }

    @Test fun whatBelongsToDislike() {
        app = RuntimeEnvironment.getApplication() as RedGrabApp
        // Before anything runs beside the test: the computer's stand-in for Android's graphics looks up its classes the first time a
        // buffer is handed to it, and now and then doesn't find them from the thread that decodes a picture.
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).let { b -> b.copyPixelsToBuffer(java.nio.ByteBuffer.allocateDirect(b.byteCount)); b.copyPixelsToBuffer(java.nio.IntBuffer.allocate(4)) }
        val clips = listOf("ann", "maybe", "bob", "slow", "surely", "cleo", "maybe", "dora", "slow", "eve", "fay", "gus").mapIndexed(::clip)
        vm = Vms.of(app)
        PictureCheck.forTests = eye
        vm.pageCache.put(vm.pageCache.key(feed, OnlineOrder.Trending, 1, null, vm.pageSalt(vm.discover.copy(feed = feed))), OnlinePage(clips, 1, 1))
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(DislikeWords.of(DislikeWords.BLACK_MAN)), 1, disliked = listOf(Example("er-1", 1), Example("er-2", 1)), wrong = listOf(Example("er-3", 1)))) }
        vm.takeDislikes()
        until("the dislike isn't there") { !vm.dislikes.isEmpty }
        vm.openFeed(feed, OnlineOrder.Trending)
        until("the list isn't there") { vm.discover.loaded.isNotEmpty() && vm.gate.on }

        var phone: LookPhone? = null
        fun show(font: Float, content: @androidx.compose.runtime.Composable () -> Unit) {
            phone?.close()
            phone = LookPhone(LookPhone.UPRIGHT, font).also { p -> p.show(vm) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                content()
                vm.disliking?.let { DislikeSheet(vm, it) }
                vm.hidingShown?.let { HidingSheet(vm, it) }
            } } }
        }
        // (Three times: a picture is asked for when its tile is first drawn, and is there a moment later.)
        fun draw(name: String, set: () -> Unit = {}) { set(); vm.offline = false; repeat(3) { phone!!.draw("dislike-$name") } }
        val online: @androidx.compose.runtime.Composable () -> Unit = { DiscoverScreen(vm, {}, {}) }
        val picture = LookModel.of(LookHalf.Picture).now; val words = LookModel.of(LookHalf.Words).now
        val want = DislikeWords.of(DislikeWords.BLACK_MAN)

        // With two that are still being looked at.
        show(1f, online)
        draw("tiles")
        println("LOOK: " + vm.discover.items.joinToString { "${it.user} ${vm.checkOf(it)}" })
        for (t in listOf("spines", "contact", "house", "atlas")) draw("tiles-$t") { vm.changeTheme(t) }
        vm.changeTheme("redgrab")
        for (n in listOf(1, 5)) draw("tiles-$n-wide") { vm.changeColumns(n) }
        vm.changeColumns(3)
        draw("tiles-wall") { vm.wall = true }
        vm.wall = false
        draw("picked") { vm.onlinePicked = setOf(clips[1].id) }
        vm.onlinePicked = emptySet()

        // Nothing came of those two.
        held.complete(Unit)
        draw("tiles-not-checked")
        draw("tiles-not-checked-5-wide") { vm.changeColumns(5) }
        vm.changeColumns(3)

        // The question.
        PictureCheck.forTests = null
        picture.value = LookModel.State.Missing; words.value = LookModel.State.Missing
        // Without the picture check: everything is shown, and the list says so.
        vm.relearn(); until("still judged") { !vm.gate.on }
        for (t in listOf("redgrab", "spines", "contact", "house", "atlas")) draw("row-$t") { vm.changeTheme(t) }
        vm.changeTheme("redgrab")
        draw("row-coming") { picture.value = LookModel.State.Fetching(55_000_000, LookHalf.Picture.bytes) }
        draw("row-failed") { picture.value = LookModel.State.Failed("The server refused it (HTTP 403)") }
        picture.value = LookModel.State.Missing
        val d = DislikeDraft(clips[0])
        var over by mutableStateOf<(@androidx.compose.runtime.Composable () -> Unit)?>(null)
        draw("sheet") { vm.disliking = d }
        draw("sheet-women") { d.toggle(DislikeWords.of(DislikeWords.FEMDOM)) }; d.toggle(DislikeWords.of(DislikeWords.FEMDOM))
        draw("sheet-words") { d.toggle(want); d.type("men with beards, tattoos"); d.toggleTag("Walking") }
        draw("sheet-label-hidden") { d.type("trans") }
        draw("sheet-label") { vm.filterHere(ContentPrefs.ALL.toSet()) }
        vm.filterHere(ContentPrefs.DEFAULT)
        draw("sheet-vague") { d.type("people") }
        draw("sheet-atlas") { vm.changeTheme("atlas"); d.type("tattoos") }
        draw("sheet-house") { vm.changeTheme("house") }
        AppThemes.all.firstOrNull { !it.isDark }?.let { t -> draw("sheet-light") { vm.changeTheme(t.id) } }
        vm.changeTheme("redgrab")
        draw("sheet-coming") { d.sent = true; picture.value = LookModel.State.Fetching(41_000_000, LookHalf.Picture.bytes) }
        draw("sheet-failed") { picture.value = LookModel.State.Failed("No connection") }
        vm.disliking = null
        show(2f, online)
        d.sent = false; picture.value = LookModel.State.Missing
        draw("sheet-large-font") { vm.disliking = d }
        draw("sheet-label-large-font") { d.type("trans"); vm.filterHere(ContentPrefs.ALL.toSet()) }
        d.type("people"); vm.filterHere(ContentPrefs.DEFAULT)
        draw("tiles-large-font") { vm.disliking = null }
        draw("row-failed-large-font") { picture.value = LookModel.State.Failed("The server refused it (HTTP 403)") }
        picture.value = LookModel.State.Missing

        // What was hidden in this list, and the filter it is a part of.
        show(1f) { DiscoverScreen(vm, {}, {}); over?.invoke() }
        draw("hidden") { over = { HiddenHereSheet(vm, {}, {}) } }
        draw("filter") { over = { ContentPrefsDialog(vm) {} } }
        over = null

        // The lists, and the way to them.
        vm.library.dislikes.change { it.with(Dislike(Disliked.Kind(DislikeWords.read("men with beards").first()), 2)).with(Dislike(Disliked.By(Creators.by(clips[2])!!), 3)).with(Dislike(Disliked.One("er-look9"), 4)) }
        for (k in listOf(DislikeWords.FEMDOM, DislikeWords.CUCKOLD, DislikeWords.DRAWN)) vm.switchKind(DislikeWords.of(k), true)
        vm.takeDislikes(); picture.value = LookModel.State.Missing
        listOf("Rain", "Umbrella hats", "Long walks", "Femdom").forEach { vm.hideTag(it) }
        vm.library.judged.change { j -> (1..23).fold(j) { l, i -> l.with(Told("x$i", i.toLong(), if (i % 5 == 0) Saw.How.Shown else Saw.How.Blurred, "m", if (i % 5 == 0) null else i % 4 != 0, emptySet())) } }
        for (font in listOf(1f, 2f)) {
            val at = if (font > 1) "-large-font" else ""
            show(font) { SettingsScreen(vm, {}, {}, false) }
            draw("settings$at") { vm.settingsPage = SettingsGroup.Browsing }
            draw("list$at") { picture.value = LookModel.State.Ready; vm.dislikesWaiting = emptySet(); vm.hidingShown = Hides.Dislikes }
            if (font == 1f) words.value.let { was ->
                // A faster file is to come while the one before does the work.
                draw("list-newer") { words.value = LookModel.State.Ready; LookModel.of(LookHalf.Picture).newer.value = LookModel.State.Missing }
                words.value = was; LookModel.of(LookHalf.Picture).newer.value = null
            }
            vm.hidingShown = Hides.Dislikes; phone!!.pass(1000); phone!!.toEnd(); draw("list-end$at")
            draw("tags$at") { vm.hidingShown = Hides.Tags }
            vm.hidingShown = null
        }
        draw("list-coming") { picture.value = LookModel.State.Fetching(41_000_000, LookHalf.Picture.bytes); vm.hidingShown = Hides.Dislikes }
        vm.hidingShown = null

        for (k in listOf(DislikeWords.FEMDOM, DislikeWords.CUCKOLD, DislikeWords.DRAWN)) vm.switchKind(DislikeWords.of(k), false)
        // The clip view: open, looked at, doubtful.
        PictureCheck.forTests = eye; vm.relearn()
        until("nothing is doubtful") { vm.checkOf(clips[1]) is ClipCheck.Doubtful }
        for (font in listOf(1f, 1.5f)) {
            show(font) { vm.player?.let { PlayerScreen(vm, it) } }
            draw(if (font > 1) "clip-large-font" else "clip") { vm.openOnlinePlayer(vm.discover.items, 0) }
        }
        // (As a picture: the made-up video can't be played, and the row makes way for the word of that.)
        fun asPicture() { vm.player = vm.player?.let { p -> p.copy(online = p.online + (clips[1].id to clips[1].copy(hd = clips[1].thumb))) } }
        draw("clip-blurred") { vm.player = vm.player?.let { p -> p.copy(index = p.ids.indexOf(clips[1].id).coerceAtLeast(0)) }; asPicture() }
        // Opened all the same, and the thumbs-down: what it was blurred for, whether that was wrong, and what it is.
        draw("clip-shown") { vm.showAnyway(clips[1]) }
        draw("wrong") { vm.askDislike(clips[1]) }
        for (t in listOf("spines", "contact", "house", "atlas", "paper")) draw("wrong-$t") { vm.changeTheme(t) }
        vm.changeTheme("redgrab")
        draw("wrong-sheet") { vm.disliking!!.wrong = vm.wrongDraft(clips[1]) }
        draw("wrong-sheet-said") { vm.disliking!!.wrong!!.run { toggle(JudgeKind.Drawn); type("a statue in a garden") } }
        draw("wrong-said") { vm.callWrong(clips[1], setOf(JudgeKind.Trans), "a statue in a garden"); vm.askDislike(clips[1]) }
        vm.disliking = null
        // The fullest row of buttons with the largest letters. (One that is still being looked at is drawn by DislikeScreensTest.)
        show(2f) { vm.player?.let { PlayerScreen(vm, it) } }
        draw("clip-largest-font") { clips[0].copy(id = "quiethills").let { c -> vm.player = PlayerSession(listOf(c.id), 0, mapOf(c.id to c), browsed = true) } }
        draw("clip-shown-largest-font") { vm.openOnlinePlayer(vm.discover.items, vm.discover.items.indexOfFirst { it.id == clips[1].id }); asPicture() }
        draw("wrong-largest-font") { vm.askDislike(clips[1]) }
        draw("wrong-sheet-largest-font") { vm.disliking!!.wrong = vm.wrongDraft(clips[1]) }
        vm.disliking = null; vm.player = null
        // Nothing disliked yet.
        vm.library.dislikes.change { Dislikes() }; vm.takeDislikes()
        show(2f) { SettingsScreen(vm, {}, {}, false) }
        draw("list-empty-large-font") { vm.hidingShown = Hides.Dislikes }
        // The faster file to come, and with the largest letters: the row's two buttons beside its line.
        picture.value = LookModel.State.Ready; words.value = LookModel.State.Ready; LookModel.of(LookHalf.Picture).newer.value = LookModel.State.Failed("Couldn't be downloaded")
        vm.hidingShown = Hides.Dislikes; phone!!.pass(1000); phone!!.toEnd()
        draw("list-newer-large-font")
        LookModel.of(LookHalf.Picture).newer.value = null
        vm.hidingShown = null; phone?.close()
        PictureCheck.forTests = null
        picture.value = LookModel.State.Missing; words.value = LookModel.State.Missing
    }
}
