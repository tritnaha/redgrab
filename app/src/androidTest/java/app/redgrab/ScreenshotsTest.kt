package app.redgrab

import app.redgrab.ui.PlayerBars
import app.redgrab.ui.SettingsGroup
import app.redgrab.ui.AppThemes
import app.redgrab.ui.ClipMark
import app.redgrab.ui.Head
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import coil3.request.allowHardware
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Takes the pictures in the README. Runs the app on a phone or emulator, fills it with made-up
 * clips whose thumbnails are drawn here (skies and hills), and photographs a few screens. Nothing
 * in the pictures comes from any site, and nothing is fetched.
 *
 * Not part of the normal build or tests. To retake them, with a device attached:
 *
 *     ./gradlew assembleDebug assembleDebugAndroidTest
 *     adb install -r app/build/outputs/apk/debug/app-debug.apk
 *     adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 *     adb shell am instrument -w -e class app.redgrab.ScreenshotsTest app.redgrab.test/androidx.test.runner.AndroidJUnitRunner
 *     (one picture: -e class app.redgrab.ScreenshotsTest#online)
 *     adb pull /sdcard/Android/data/app.redgrab/files/shots screenshots
 *
 * It overwrites the app's sign-in and library on that device: use an emulator or a spare phone.
 *
 * On an emulator without a graphics card behind it, app windows can come out black. The pictures
 * in the repository were taken on such an emulator with a local debug build that draws in
 * software (android:hardwareAccelerated="false" in a debug manifest that isn't kept in the
 * repository); what is drawn is the same.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotsTest {

    private val device by lazy { UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()) }

    private val app get() = ApplicationProvider.getApplicationContext<RedGrabApp>()
    private val out by lazy { File(app.getExternalFilesDir(null), "shots").apply { mkdirs() } }

    // ---- sample pictures: a sky, a sun or moon, hills -------------------------------------

    private val palettes = listOf(
        intArrayOf(0x1B2A49, 0xF2994A, 0xFFE29A, 0x2D4B3E, 0x16302B), // dusk
        intArrayOf(0x0B1026, 0x3A2E6E, 0xE8E6F0, 0x1C2541, 0x0B132B), // night
        intArrayOf(0x7EC8E3, 0xE3F6FF, 0xFFF3B0, 0x4F9D69, 0x2F6F4F), // day
        intArrayOf(0x3D1E4F, 0xE85D75, 0xFFD6A5, 0x5B2A5E, 0x2B1535), // magenta dusk
        intArrayOf(0x0F4C5C, 0x9AD1D4, 0xFDFCDC, 0x1B6B73, 0x0B3C49), // teal
        intArrayOf(0x22223B, 0xC9ADA7, 0xF2E9E4, 0x4A4E69, 0x2B2D42), // slate
    )
    private fun opaque(rgb: Int) = rgb or (0xFF shl 24)
    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a shr shift and 0xFF) * (1 - t) + (b shr shift and 0xFF) * t).toInt() and 0xFF) shl shift
        return opaque(ch(16) or ch(8) or ch(0))
    }

    private fun picture(file: File, w: Int, h: Int, seed: Int) {
        val r = Random(seed)
        val p = palettes[seed % palettes.size]
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.75f, opaque(p[0]), opaque(p[1]), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.color = opaque(p[2])
        c.drawCircle(w * (0.2f + r.nextFloat() * 0.6f), h * (0.18f + r.nextFloat() * 0.25f), w * (0.10f + r.nextFloat() * 0.10f), paint)
        for (layer in 0..2) {
            val base = h * (0.58f + layer * 0.13f)
            val amp = h * (0.05f + r.nextFloat() * 0.05f)
            val phase = r.nextDouble() * 2 * PI
            val waves = 1.0 + r.nextDouble() * 1.5
            val path = Path().apply {
                moveTo(0f, h.toFloat())
                var x = 0
                while (x <= w) { lineTo(x.toFloat(), base + amp * sin(phase + x.toDouble() / w * 2 * PI * waves).toFloat()); x += 4 }
                lineTo(w.toFloat(), h.toFloat()); close()
            }
            paint.color = mix(p[3], p[4], layer / 2f)
            c.drawPath(path, paint)
        }
        file.parentFile?.mkdirs()
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
    }

    private val users = listOf("northlight", "tidepool", "slowshutter", "highmeadow", "duskwalker", "harbourfog")
    private val tagSets = listOf(listOf("timelapse", "sunset"), listOf("night sky", "stars"), listOf("hills", "morning"),
        listOf("coast", "loop"), listOf("clouds", "wide"), listOf("valley", "mist"))
    private val shapes = listOf(1080 to 1920, 1080 to 1920, 1920 to 1080, 1080 to 1350, 1080 to 1080, 1080 to 1920, 1920 to 1080)

    /** What the third one says of itself. */
    private val WORDS = "Said by the one who put it there"
    private fun sample(i: Int, prefix: String, sources: Set<String>): Clip {
        val (w, h) = shapes[i % shapes.size]
        val file = File(app.cacheDir, "samples/$prefix$i.jpg")
        picture(file, w / 3, h / 3, i + prefix.length * 7)
        return Clip(id = "$prefix$i", hd = "https://example.invalid/$prefix$i.mp4", sd = "https://example.invalid/$prefix$i-sd.mp4",
            thumb = Uri.fromFile(file).toString(), duration = 8.0 + i * 3, width = w, height = h, hasAudio = i % 3 != 0,
            user = users[i % users.size], created = 1_760_000_000L - i * 86_400L, sources = sources,
            tags = tagSets[i % tagSets.size], views = 1200L * (i + 3), likes = 40L * (i + 1), verified = i % 4 == 0, description = if (i == 2) WORDS else "")
    }

    // ---- the app, as someone with a small library would see it ------------------------------

    /**
     * RedGifs, for what the app asks of it through the signed-in session: a stand-in, so that nothing these tests do
     * reaches an account or the site. Null: there is no route (as without a connection). A test that needs answers gives them here.
     */
    @Volatile private var redGifs: ((okhttp3.Request) -> Pair<Int, String>)? = null

    private fun seed(): List<Clip> {
        val lib = app.library
        redGifs = null
        // No test opens the real site to renew the sign-in: the visit finds nothing unless a test says what it finds.
        visitForTests = { null }
        SessionRenewer.forget()
        redGifsClientForTests = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val (code, body) = redGifs?.invoke(req) ?: throw java.io.IOException("no route to RedGifs in these tests")
            okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("x")
                .body(okhttp3.ResponseBody.create(null, body)).build()
        }.build()
        // Plain bitmaps, so the pictures also draw where the screen is drawn in software (some emulators).
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(app).allowHardware(false).build())
        lib.prefs.apply {
            userAgent = "Mozilla/5.0 (sample)"
            token = "sample"
            tokenExp = System.currentTimeMillis() / 1000 + 20 * 3600
            lastSynced = System.currentTimeMillis() - 40 * 60_000   // recent: opening the app doesn't sync
            lastUpdateCheck = System.currentTimeMillis()
            lastFolderScan = System.currentTimeMillis()             // the samples' "saved" marks have no files behind them: the folder isn't looked at
            previews = false                                        // there is no video behind the samples
            // A save folder, so the "choose a folder" card isn't the first thing in the picture. Nothing is written to it.
            folderUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMovies%2FRedGrab")
            folderLabel = "Movies/RedGrab"
            lastSeenBuild = BuildConfig.VERSION_CODE
            contentPrefsAsked = true                                // the first-run question isn't part of these pictures
            searchIndexAt = System.currentTimeMillis()              // the lists below count as fresh: nothing is fetched
            sexCategories = "3=Dancing\n9=Night Sky\n31=Yoga"          // sex.com's categories, as kept from the last read
            sexCategoriesAt = System.currentTimeMillis()
        }
        // What the search box suggests from: a few tags and niches, in the form the app stores RedGifs' lists.
        File(app.filesDir, "search-index.tsv").writeText(
            "T\tDancing\t140000\nT\tSunset\t90000\nT\tSunrise\t40000\nT\tNight Sky\t30000\nT\tGay\t700000\n" +
                "N\tslow-dance\tSlow Dance\t637380\tstraight,lesbian\nN\tsun-seekers\tSun Seekers\t1200\tstraight\n")
        val mine = (0 until 18).map { i ->
            sample(i, "sample", if (i % 4 == 3) setOf("Favourites") else if (i % 5 == 4) setOf("Liked", "Landscapes") else setOf("Liked"))
        }
        // Likes and collections arrive through a sync; here they are put in place directly.
        Library::class.java.getDeclaredField("raw").apply { isAccessible = true }.set(lib, mine)
        lib.addExtra(sample(40, "saved", setOf("Discover")))
        mine.forEachIndexed { i, c -> if (i != 2 && i != 9) lib.markSaved(c.id, if (i % 6 == 5) Quality.SD else Quality.HD) }
        lib.markSaved("saved40", Quality.HD)
        lib.markFailed(mine[9].id, "No longer on RedGifs", dead = true)
        lib.setLocalMembers(listOf(mine[0].id), setOf(lib.localCollection("Favourites").id), emptySet())
        lib.setLocalMembers(listOf(mine[4].id), setOf(lib.localCollection("Coast").id), emptySet())
        return mine
    }

    /** Waits until [text] is on screen: the sign that a screen has been drawn (a slow emulator can take a while). */
    /**
     * Waits for [text] to be on screen. With a fresh look every few seconds: what the test remembers of the screen can
     * stay behind what is drawn when the app changed it without a touch (a failure once listed the awaited text, letter
     * for letter, among what was on screen).
     */
    private fun await(text: String) {
        val there = device.wait(Until.hasObject(By.text(text)), 15_000) || (1..21).any { fresh(); device.wait(Until.hasObject(By.text(text)), 5_000) }
        check(there) { "\"$text\" didn't appear; on screen: ${onScreen()}" }
    }

    /** Scrolls the page until [text] is on it: down, then back up. */
    private fun scrollTo(text: String) {
        // (With a fresh look when it seems missing: after a short scroll the test can still have the screen as it was.)
        fun there() = device.wait(Until.hasObject(By.text(text)), 1500) || run { fresh(); device.wait(Until.hasObject(By.text(text)), 500) }
        val x = device.displayWidth / 20; val low = device.displayHeight * 7 / 10; val high = device.displayHeight * 4 / 10
        check(there() || (1..8).any { device.swipe(x, low, x, high, 30); there() } || (1..16).any { device.swipe(x, high, x, low, 30); there() }) { "\"$text\" isn't on the page; on screen: ${onScreen()}" }
        device.waitForIdle()
    }

    private fun shot(name: String) {
        device.waitForIdle()
        Thread.sleep(4000) // pictures are decoded off the main thread; a slow emulator needs a moment
        device.waitForIdle()
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: error("no screenshot")
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** What the test remembers of the screen is dropped, so its next look is a fresh one (a list that moved, a bar that changed). */
    private fun fresh() { InstrumentationRegistry.getInstrumentation().uiAutomation.let { it.serviceInfo = it.serviceInfo } }

    /** Finds something on screen, with a fresh look when what the test remembers of the screen doesn't have it. */
    private fun look(what: androidx.test.uiautomator.BySelector, ms: Long = 15_000) =
        device.wait(Until.findObject(what), ms) ?: run { fresh(); Thread.sleep(500); device.wait(Until.findObject(what), ms) }

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    /** A tab of the bottom bar by its name: written out, or (where a theme shows icons only) what the icon is called. */
    private fun bar(name: String) {
        check(device.wait(Until.hasObject(By.text(name)), 20_000) || device.wait(Until.hasObject(By.desc(name)), 10_000)) { "no \"$name\" in the bottom bar. On screen: ${onScreen()}" }
        // The screen may be redrawn between finding the tab and tapping it: then it is found again.
        fun tap() = ((device.findObjects(By.text(name)) + device.findObjects(By.desc(name))).maxByOrNull { it.visibleBounds.top } ?: error("no \"$name\" on screen")).click()
        try { tap() } catch (e: androidx.test.uiautomator.StaleObjectException) { fresh(); Thread.sleep(800); tap() }
        device.waitForIdle(); Thread.sleep(1500)
    }

    /** What the screen holds, for a failure to say: its texts, and what its buttons without text are called. */
    private fun onScreen(): String = "texts " + device.findObjects(By.clazz("android.widget.TextView")).mapNotNull { runCatching { it.text }.getOrNull() }.filter { it.isNotBlank() }.take(30) +
        "; named " + device.findObjects(By.descStartsWith("")).mapNotNull { runCatching { it.contentDescription }.getOrNull() }.filter { it.isNotBlank() }.distinct().take(30) +
        "; keyboard " + device.executeShellCommand("dumpsys input_method").lineSequence().firstOrNull { "mInputShown" in it }?.trim()

    /**
     * Brings [text] into view in the row of chips that [anchor] is in: on a small screen the row is wider than the screen.
     * (The swipes start well inside the screen: from its edge they are the system's "Back".)
     */
    private fun along(anchor: String, text: String) {
        val y = (device.wait(Until.findObject(By.text(anchor)), 60_000) ?: error("no \"$anchor\" on screen")).visibleBounds.centerY()
        val w = device.displayWidth
        for (attempt in 1..4) {
            if (device.hasObject(By.text(text))) return
            device.swipe(w * 4 / 5, y, w / 10, y, 30)
            device.waitForIdle(); Thread.sleep(1500); fresh()
        }
    }

    /** Taps a tab of the bar at the bottom, as a finger would. */
    private fun tab(label: String) {
        device.wait(Until.hasObject(By.text(label)), 20_000)
        (device.findObjects(By.text(label)).maxByOrNull { it.visibleBounds.top } ?: error("no \"$label\" on screen: ${onScreen()}")).click()
        device.waitForIdle()
        Thread.sleep(1500)
    }

    private fun MainViewModel.showOnline(clips: List<Clip>) {
        val next = discover.copy(items = clips, page = 1, firstPage = 1, pages = 40, pageStarts = listOf(0), hasMore = false, loading = false, error = null,
            openedAt = System.currentTimeMillis())
        discover = next
    }

    /**
     * Opens the app with the sample library and hands over its view model once the first screen is up. Most checks here read
     * the Classic layout with its full row of filters and Settings in its full form, so that is what they start from;
     * [asShipped] leaves the layout and the Settings page as a first start has them.
     */
    private fun withApp(asShipped: Boolean = false, block: (ActivityScenario<MainActivity>, MainViewModel, List<Clip>) -> Unit) {
        val mine = seed()
        if (asShipped) app.getSharedPreferences("redgrab", android.content.Context.MODE_PRIVATE).edit()
            .apply { listOf("controls", "searchAt", "filterRow", "floating", "settingsFront").forEach { remove(it) } }.commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: MainViewModel
            scenario.onActivity {
                vm = ViewModelProvider(it)[MainViewModel::class.java]
                if (!asShipped) { vm.changeLayout(ListLayout.Classic); vm.changeFilterRow(ListLayout.FULL_ROW); vm.changeFloating(ListLayout.HIDES); vm.changeSettingsFront(0) }
            }
            // A busy emulator can take a while to draw the first screen, and may put one of its own dialogs
            // ("... isn't responding") on top: that one is answered with "Wait".
            var up = false
            for (attempt in 1..12) {
                if (device.wait(Until.hasObject(By.text("Browse")), 10_000)) { up = true; break }
                device.findObject(By.text("Wait"))?.click()
            }
            check(up) {
                // What is on screen instead, so a failure says why.
                val texts = device.findObjects(By.clazz("android.widget.TextView")).mapNotNull { runCatching { it.text }.getOrNull() }.filter { it.isNotBlank() }.take(12)
                "the app's first screen didn't come up; in front: ${device.currentPackageName}, showing $texts"
            }
            block(scenario, vm, mine)
        }
    }

    /** A feed of clips that aren't saved, with two that are in the library. */
    private fun feed(mine: List<Clip>) = (0 until 14).map { sample(it, "online", emptySet()) }.toMutableList().apply { add(3, mine[1]); add(8, mine[6]) }

    /**
     * The first clip of the feed with a real video behind it, so the clip view has something to play:
     * eight seconds of its own thumbnail, kept with this test (assets/sample.mp4, made with ffmpeg).
     */
    private fun playable(c: Clip): Clip {
        val file = File(app.cacheDir, "samples/sample.mp4")
        InstrumentationRegistry.getInstrumentation().context.assets.open("sample.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
        val url = Uri.fromFile(file).toString()
        return c.copy(hd = url, sd = url)
    }

    /**
     * Not a test of anything: puts the sample library in place and keeps it there, for the flows that drive the app
     * by touch afterwards (.maestro, run by .github/scripts/flows.sh). One clip gets a real video, kept inside the
     * app, so there is something to play, edit and crop. Does nothing unless it is asked for with "-e flows 1".
     */
    @Test fun seedForFlows() {
        if (InstrumentationRegistry.getArguments().getString("flows") != "1") return
        val mine = seed()
        val lib = app.library
        // What a sync would have stored: the list is there again when the app is started by hand.
        lib.saveLibrary()
        lib.prefs.folderUri = PrivateDocs.TREE
        lib.prefs.folderLabel = "Inside the app"
        val video = File(PrivateDocs.dir(app), Quality.HD.fileName(mine[0].id))
        InstrumentationRegistry.getInstrumentation().context.assets.open("sample.mp4").use { input -> video.outputStream().use { input.copyTo(it) } }
        check(lib.localFile(mine[0]) != null) { "the clip's video isn't found where the app looks for it" }
        // Settings are written in the background: they are on disk before this process ends.
        Thread.sleep(3000)
    }

    // One picture per test, so each can be retaken by itself.

    @Test fun saved() = withApp { _, _, _ ->
        // A video without sound has a mark beside its length (every third sample clip has none).
        check(device.wait(Until.hasObject(By.desc("No sound")), 20_000)) { "no clip is marked as having no sound; on screen: ${onScreen()}" }
        shot("v13-saved")
    }

    /**
     * Several clips to WhatsApp at once. Each goes without sound and opening blurred unless it is set apart on its row,
     * one can be edited for the send without anything being saved, and what is made ready is checked on the files:
     * no sound track where it was muted, the blurred opening where it was blurred.
     * (No WhatsApp here: the question is put up directly, and the files are made as Send makes them.)
     */
    @Test fun severalClipsGoToWhatsAppMutedAndBlurred() = withApp { scenario, vm, mine ->
        fun within(what: String, ms: Long = 20_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what }
        val lib = app.library
        lib.prefs.folderUri = PrivateDocs.TREE
        lib.prefs.folderLabel = "Inside the app"
        // Three saved videos that are listed as having sound, in the best quality.
        val sent = listOf(mine[1], mine[4], mine[7])
        val files = sent.map { File(PrivateDocs.dir(app), Quality.HD.fileName(it.id)) }
        val shares = File(app.cacheDir, "share")
        fun lengthMs(f: File): Long = android.media.MediaMetadataRetriever().let { r ->
            try { r.setDataSource(f.path); r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() } finally { r.release() }
        }
        try {
            files.forEach { f -> InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { input -> f.outputStream().use { input.copyTo(it) } } }
            check(sent.all { it.hasAudio && lib.localFile(it) != null } && files.all { ClipExporter.hasSound(it) }) { "the samples aren't three saved videos with sound" }
            val clipsBefore = vm.state.value.clips.size
            scenario.onActivity { vm.shareChoice = MainViewModel.ShareChoice(sent.map { ShareItem(it) }, mapOf("com.whatsapp" to "WhatsApp")) }
            await("Send 3 to WhatsApp"); await("Mute"); await("Blur preview"); await("Send")
            fun items() = vm.shareChoice?.items ?: error("the question is gone")
            check(items().all { it.mute && it.blur && it.edited == null }) { "a send doesn't start with every clip muted and blurred" }
            fun rows(desc: String) = device.findObjects(By.desc(desc)).sortedBy { it.visibleBounds.top }
            within("the three clips aren't listed with their marks. On screen: ${onScreen()}") { rows("Sound off").size == 3 && rows("Blurred").size == 3 && rows("Edit").size == 3 }
            shot("v13-whatsapp-many")

            // The second keeps its sound, the third goes unblurred: set on their own rows, the others as they were.
            rows("Sound off")[1].click()
            within("the second clip's sound wasn't turned on by its row") { !items()[1].mute && items()[0].mute && items()[2].mute }
            rows("Blurred")[2].click()
            within("the third clip's blur wasn't turned off by its row") { !items()[2].blur && items()[0].blur && items()[1].blur }

            // The first is edited for this send: the editor opens on it and "Use" brings what it made back to the question.
            rows("Edit")[0].click()
            await("Edit for WhatsApp")
            check(vm.shareEditing == sent[0].id && !device.hasObject(By.text("Send 3 to WhatsApp"))) { "the question stayed over the editor" }
            val strip = device.wait(Until.findObject(By.descStartsWith("Trim: ")), 60_000) ?: error("no trim strip in the editor")
            within("the editor never got the clip's length: ${strip.contentDescription}", 90_000) {
                (device.findObject(By.descStartsWith("Trim: "))?.contentDescription ?: "").substringAfter(" to ").trim() !in setOf("", "0:00.00")
            }
            check(!device.hasObject(By.text("Save as copy"))) { "the editor offers to save, opened for a send" }
            (look(By.text("Use")) ?: error("no \"Use\" in the editor. On screen: ${onScreen()}")).click()
            within("the edit wasn't brought back to the question: editing ${vm.editing?.id}, edited ${vm.shareChoice?.items?.firstOrNull()?.edited}", 6 * 60_000L) {
                vm.editing == null && vm.shareChoice?.items?.firstOrNull()?.edited != null
            }
            await("Send 3 to WhatsApp")
            val edit = items()[0].edited!!
            check(edit.exists() && items()[0].note == "muted" && items()[0].mute && !ClipExporter.hasSound(edit)) { "the edit: there ${edit.exists()}, note ${items()[0].note}, mute ${items()[0].mute}" }
            check(!items()[1].mute && !items()[2].blur) { "editing one clip changed the others" }
            check(vm.state.value.clips.size == clipsBefore) { "editing for a send added a clip to the library" }
            shot("v13-whatsapp-edited")

            // Made ready as Send makes them. The first clip's own file is gone by then: what goes is the edit.
            files[0].delete()
            val began = System.currentTimeMillis()
            val steps = ArrayList<Int>()
            val uris = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(12 * 60_000L) { WhatsAppShare.prepare(app, items()) { steps += it } } }
            val took = System.currentTimeMillis() - began
            val dir = shares.listFiles()!!.filter { it.isDirectory && it.name.all(Char::isDigit) }.maxBy { it.name.toLong() }
            val made = uris.map { File(dir, it.lastPathSegment!!) }
            check(made.size == 3 && made.all { it.exists() } && steps == listOf(0, 1, 2)) { "made ${made.map { it.name to it.exists() }}, steps $steps" }
            val sound = made.map { ClipExporter.hasSound(it) }
            val blurred = made.map { ClipExporter.opensOnPlaceholder(it) }
            check(sound == listOf(false, true, false)) { "sound in what was made: $sound (wanted none, some, none)" }
            check(blurred[0] && blurred[1]) { "the blurred clips don't open on the blur: $blurred" }
            // The clip that was only muted is the clip itself otherwise: its length, and its opening is not the blur's.
            val src = files[2]
            val lengths = lengthMs(src) to lengthMs(made[2])
            check(kotlin.math.abs(lengths.first - lengths.second) < 150) { "muting changed the length: $lengths" }
            // Its picture is the file's own, sample for sample: nothing was encoded again, and the copy is no larger than the clip.
            val samples = ClipExporter.pictureSamples(src) to ClipExporter.pictureSamples(made[2])
            check(samples.first.isNotEmpty() && samples.first == samples.second) { "muting wrote the picture anew: ${samples.first.size} samples of ${samples.first.sum()} B -> ${samples.second.size} of ${samples.second.sum()} B" }
            check(made[2].length() <= src.length()) { "the muted copy is larger than the clip: ${src.length()} -> ${made[2].length()} B" }
            android.util.Log.i("RedGrabTest", "several to WhatsApp: sound $sound, the two blurred open on the blur; muted only: length ${lengths.first} -> ${lengths.second} ms, " +
                "picture copied as it was (${samples.first.size} samples), ${src.length() / 1000} -> ${made[2].length() / 1000} KB; " +
                "the edit went in place of the first clip, whose own file was gone; all three made in ${took / 1000} s")

            // Cancel takes the question away and the edit with it.
            tab("Cancel")
            check(vm.shareChoice == null && !edit.exists()) { "Cancel left the question up or the edit behind" }
        } finally {
            scenario.onActivity { vm.cancelShareChoice(); vm.closeEditor() }
            files.forEach { it.delete() }
            shares.deleteRecursively()
        }
    }

    /**
     * Clips to Subtrackt. Subtrackt is not on the emulator, so a stand-in in the tests' own package takes what is sent the
     * way Subtrackt is asked to ([StandInReceiver]) and says on its screen what arrived: a RedGifs video as its link on
     * redgifs.com, an edit as a file it could read with the permission the send gave it. Only shapes and counts are read.
     */
    @Test fun clipsGoToSubtracktAsLinksOrFiles() = withApp { scenario, vm, mine ->
        fun within(what: String, ms: Long = 20_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what }
        val inst = InstrumentationRegistry.getInstrumentation()
        val real = SubtracktShare.pkg
        val shares = File(app.cacheDir, "share")
        val sent = listOf(mine[1], mine[4], mine[7])
        fun edit(n: Int) = File(File(shares, "edits").apply { mkdirs() }, "stand-in-$n.mp4").also { f -> inst.context.assets.open("detail.mp4").use { input -> f.outputStream().use { input.copyTo(it) } } }
        /** Asks to send [clips], swaps in [items] (the same clips, some as edits), sends, and returns what the stand-in says arrived. */
        fun send(title: String, items: List<ShareItem>): String {
            scenario.onActivity { vm.shareToWhatsApp(items.map { it.clip }) }
            await(title)
            scenario.onActivity { vm.shareChoice = vm.shareChoice!!.copy(items = items) }
            tab("Send")
            val said = device.wait(Until.findObject(By.textStartsWith("stand-in: ")), 60_000)?.text
                ?: error("the stand-in didn't come up. In front: ${device.currentPackageName}; on screen: ${onScreen()}")
            // Back to the app, as after a send to the real one.
            device.pressBack()
            if (!device.wait(Until.hasObject(By.text("Browse")), 10_000)) {
                app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                await("Browse")
            }
            within("the send wasn't finished: sharing ${vm.sharing}, question ${vm.shareChoice != null}") { !vm.sharing && vm.shareChoice == null && vm.shareReady == null }
            return said.removePrefix("stand-in: ")
        }
        try {
            // No Subtrackt and no WhatsApp here: nothing is offered.
            check(!SubtracktShare.there(app)) { "the emulator has a Subtrackt of its own" }
            scenario.onActivity { vm.shareToWhatsApp(sent) }
            device.waitForIdle()
            check(vm.shareChoice == null) { "a send was offered with nothing to send to" }

            SubtracktShare.pkg = inst.context.packageName
            check(SubtracktShare.there(app)) { "the stand-in isn't seen by the app" }

            // Two RedGifs videos: two links in one text. The question names Subtrackt and has no sound or blur switches.
            scenario.onActivity { vm.shareToWhatsApp(sent.take(2)) }
            await("Send 2 to Subtrackt"); await("Subtrackt gets the link, or the file as it is.")
            check(!device.hasObject(By.text("Mute")) && !device.hasObject(By.text("Blur preview")) && !device.hasObject(By.desc("Sound off"))) { "WhatsApp's switches are shown with no WhatsApp. On screen: ${onScreen()}" }
            shot("v13-subtrackt")
            scenario.onActivity { vm.cancelShareChoice() }
            val links = send("Send 2 to Subtrackt", sent.take(2).map { ShareItem(it) })
            check(links == "SEND | text/plain | links 2 of 2 | files 0 readable 0") { "two links arrived as: $links" }

            // A link and an edit: the edit as a file the stand-in can read, the link beside it.
            val mixed = send("Send 2 to Subtrackt", listOf(ShareItem(sent[0]), ShareItem(sent[1], edited = edit(1))))
            check(mixed == "SEND | video/mp4 | links 1 of 1 | files 1 readable 1") { "a link and a file arrived as: $mixed" }

            // Two edits and a link: both files in one send.
            val many = send("Send 3 to Subtrackt", listOf(ShareItem(sent[0], edited = edit(2)), ShareItem(sent[1], edited = edit(3)), ShareItem(sent[2])))
            check(many == "SEND_MULTIPLE | video/mp4 | links 1 of 1 | files 2 readable 2") { "two files and a link arrived as: $many" }
            check(File(shares, "edits").listFiles().isNullOrEmpty()) { "the edits were left behind after the sends" }
            android.util.Log.i("RedGrabTest", "to Subtrackt (a stand-in in the tests' package): two videos -> [$links]; a video and an edit -> [$mixed]; two edits and a video -> [$many]")
        } finally {
            SubtracktShare.pkg = real
            scenario.onActivity { vm.cancelShareChoice() }
            shares.deleteRecursively()
        }
    }

    /**
     * The quick way to a blurred copy (Settings → Privacy → "Quick blurred copies"): a fifth of a second of the blurred
     * picture in front of the clip's own picture data, which is not encoded again. Measured on three real videos (one
     * with frames stored out of order and sound, one with a key frame every few frames, one upright in HD):
     * the copy holds the clip's picture data as it was, lists only its opening as a key frame, shows the clip's own
     * pictures a fifth of a second later than the clip does, keeps or drops the sound as asked, and plays to its end.
     */
    @Test fun blurredCopyTheQuickWay() {
        val dir = File(app.cacheDir, "samples").apply { mkdirs() }
        fun retriever(f: File) = android.media.MediaMetadataRetriever().apply { setDataSource(f.path) }
        fun frame(f: File, atUs: Long): android.graphics.Bitmap = retriever(f).let { r ->
            try { r.getScaledFrameAtTime(atUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST, 192, 192) ?: error("no picture at ${atUs / 1000} ms in ${f.name}") } finally { r.release() }
        }
        fun lengthMs(f: File): Long = retriever(f).let { r -> try { r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() } finally { r.release() } }
        // How much fine detail a picture has: the mean difference between neighbouring pixels.
        fun detail(b0: android.graphics.Bitmap): Double {
            val b = b0.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            var sum = 0L
            for (y in 0 until b.height) for (x in 0 until b.width - 1) sum += kotlin.math.abs(((b.getPixel(x, y) shr 8) and 0xff) - ((b.getPixel(x + 1, y) shr 8) and 0xff))
            return sum.toDouble() / (b.height * (b.width - 1))
        }
        /** Every sample of one kind of track: when it is shown, its size, and whether the file lists it as a key frame. */
        fun samples(f: File, kind: String): List<Triple<Long, Long, Boolean>> {
            val ex = android.media.MediaExtractor()
            try {
                ex.setDataSource(f.path)
                val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith(kind) == true } ?: return emptyList()
                ex.selectTrack(track)
                val out = ArrayList<Triple<Long, Long, Boolean>>()
                while (ex.sampleSize >= 0) { out += Triple(ex.sampleTime, ex.sampleSize, ex.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0); if (!ex.advance()) break }
                return out
            } finally { ex.release() }
        }
        /** Plays [f] with the player the app uses, into a surface that takes every picture; returns the pictures shown and the player's error, if any. */
        fun played(f: File, w: Int, h: Int): Pair<Int, String?> {
            val shown = java.util.concurrent.atomic.AtomicInteger()
            val thread = android.os.HandlerThread("pictures").apply { start() }
            val reader = android.media.ImageReader.newInstance(w, h, android.graphics.ImageFormat.PRIVATE, 3)
            reader.setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.close() }; shown.incrementAndGet() }, android.os.Handler(thread.looper))
            var failed: String? = null
            var ended = false
            lateinit var exo: androidx.media3.exoplayer.ExoPlayer
            onMain {
                exo = androidx.media3.exoplayer.ExoPlayer.Builder(app).build().apply {
                    addListener(object : androidx.media3.common.Player.Listener {
                        override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failed = error.errorCodeName + ": " + (error.cause?.message ?: error.message) }
                        override fun onPlaybackStateChanged(state: Int) { if (state == androidx.media3.common.Player.STATE_ENDED) ended = true }
                    })
                    volume = 0f
                    setVideoSurface(reader.surface)
                    setMediaItem(androidx.media3.common.MediaItem.fromUri(Uri.fromFile(f)))
                    prepare(); play()
                }
            }
            try { (1..240).any { Thread.sleep(250); ended || failed != null } } finally { onMain { exo.release() }; Thread.sleep(200); reader.close(); thread.quitSafely() }
            return shown.get() to (failed ?: if (ended) null else "it didn't reach its end in a minute")
        }
        val notes = ArrayList<String>()
        // Each video is tried whatever the one before it did, so one run says all there is to say.
        val wrong = ArrayList<String>()
        for (name in listOf("detail.mp4", "ramp.mp4", "sample.mp4")) runCatching {
            val src = File(dir, "quick-$name")
            InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input -> src.outputStream().use { input.copyTo(it) } }
            val out = File(dir, "quick-blurred-$name").apply { delete() }
            val began = System.currentTimeMillis()
            val quick = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(3 * 60_000L) { ClipExporter.hideOpening(app, src, out, quick = true) } }
            val took = System.currentTimeMillis() - began
            check(quick) { "$name: not made the quick way; the app's log: ${AppLog.read().lines().lastOrNull { "quick way" in it }}" }

            val from = samples(src, "video/"); val to = samples(out, "video/")
            val lead = to.size - from.size
            check(lead == 6) { "$name: ${to.size} picture samples in the copy for ${from.size} in the clip" }
            // The clip's samples are in the copy as they were; a key frame of the clip has the clip's settings in front of it, always the same few bytes.
            val extra = to[lead].second - from[0].second
            check(extra in 8..400) { "$name: the clip's first sample grew by $extra bytes" }
            check(from.indices.all { to[lead + it].second == from[it].second + if (from[it].third) extra else 0 }) { "$name: the clip's picture samples aren't in the copy as they were" }
            check(to.count { it.third } == 1 && to[0].third) { "$name: ${to.count { it.third }} samples are listed as key frames, the first ${if (to[0].third) "among them" else "not"}" }
            check(ClipExporter.opensOnPlaceholder(out)) { "$name: the copy does not open on the blurred picture" }
            // Each of the clip's pictures is shown a fifth of a second later than in the clip, the last ones too.
            val shift = OpeningSplice.LEAD_US - from.minOf { it.first }
            check(from.indices.all { kotlin.math.abs(to[lead + it].first - (from[it].first + shift)) <= 1_000 }) { "$name: the clip's pictures aren't all moved by the same fifth of a second" }
            check(lengthMs(out) - lengthMs(src) in 150..260) { "$name: the copy is ${lengthMs(out)} ms long, the clip ${lengthMs(src)} ms" }
            val times = from.map { it.first }.sorted()
            val looked = listOf(times[0], times[times.size / 3], times[times.size * 2 / 3], times[times.size - 2])
            val apart = looked.map { ClipExporter.pictureDistance(frame(src, it), frame(out, it + shift), cells = 48) }
            check(apart.all { it < 6 }) { "$name: the copy's pictures differ from the clip's by $apart (0..255) at ${looked.map { it / 1000 }} ms" }
            // The opening is the blur: far less detail than the clip's first picture, and the same from its first frame to its last.
            val open0 = frame(out, 0); val open1 = frame(out, 150_000); val first = frame(src, times[0])
            check(ClipExporter.pictureDistance(open0, open1, cells = 48) < 4) { "$name: the opening changes while it stands" }
            if (name != "ramp.mp4") check(detail(open0) < detail(first) * 0.5) { "$name: the opening has detail ${"%.1f".format(detail(open0))}, the clip's first picture ${"%.1f".format(detail(first))}" }
            // Sound: kept, and moved with the picture; or gone when the copy is asked for without it.
            val heard = samples(src, "audio/"); val hears = samples(out, "audio/")
            check(heard.size == hears.size && heard.map { it.second } == hears.map { it.second }) {
                "$name: ${hears.size} sound samples in the copy for ${heard.size} in the clip; the clip's run ${heard.firstOrNull()?.first}..${heard.lastOrNull()?.first} µs, the copy's ${hears.firstOrNull()?.first}..${hears.lastOrNull()?.first} µs; " +
                    "first sizes ${heard.take(3).map { it.second }} against ${hears.take(3).map { it.second }}, last ${heard.takeLast(2).map { it.second }} against ${hears.takeLast(2).map { it.second }}"
            }
            if (heard.isNotEmpty()) {
                check(hears[0].first - heard[0].first in 150_000..260_000) { "$name: the sound starts at ${hears[0].first / 1000} ms in the copy, ${heard[0].first / 1000} ms in the clip" }
                val silent = File(dir, "quick-silent-$name").apply { delete() }
                check(kotlinx.coroutines.runBlocking { ClipExporter.hideOpening(app, src, silent, mute = true, quick = true) } && !ClipExporter.hasSound(silent) &&
                    samples(silent, "video/").map { it.second } == to.map { it.second }) { "$name: the copy without sound isn't the same picture without sound" }
                silent.delete()
            }
            val f = Smaller.probe(app, Uri.fromFile(src)) ?: error("$name can't be read")
            val (shown, stopped) = played(out, f.width, f.height)
            check(stopped == null && shown >= to.size * 6 / 10) { "$name: played with $shown of ${to.size} pictures shown; ${stopped ?: "no error"}" }
            // The slow way on the same clip, for the comparison of times.
            val whole = File(dir, "quick-whole-$name").apply { delete() }
            val began2 = System.currentTimeMillis()
            kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(8 * 60_000L) { ClipExporter.hideOpening(app, src, whole) } }
            notes += "${f.width}x${f.height}, ${"%.0f".format(f.seconds)} s, ${from.size} pictures (${from.count { it.third }} key): quick $took ms and ${out.length() / 1024} KB, whole clip ${System.currentTimeMillis() - began2} ms and ${whole.length() / 1024} KB; " +
                "pictures apart $apart; played $shown of ${to.size}"
            listOf(src, out, whole).forEach { it.delete() }
        }.onFailure { wrong += it.message ?: it.toString() }
        android.util.Log.i("RedGrabTest", "blurred copy the quick way: " + notes.joinToString(" | "))
        check(wrong.isEmpty()) { wrong.joinToString(" || ") }
    }

    /**
     * WhatsApp with a blurred preview: the copy that is sent opens on a blur of the clip's own first picture (the chat's
     * picture of a clip is made from its opening) and is the clip itself after that, with its sound. Measured on a real export.
     */
    @Test fun blurredOpeningForWhatsApp() {
        val src = File(app.cacheDir, "samples/detail.mp4").apply { parentFile!!.mkdirs() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { input -> src.outputStream().use { input.copyTo(it) } }
        val out = File(app.cacheDir, "samples/detail-blurred.mp4").apply { delete() }
        val began = System.currentTimeMillis()
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(8 * 60_000L) { ClipExporter.hideOpening(app, src, out) } }
        val took = System.currentTimeMillis() - began
        fun frame(f: File, atMs: Long): android.graphics.Bitmap = android.media.MediaMetadataRetriever().let { r ->
            try { r.setDataSource(f.path); r.getFrameAtTime(atMs * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: error("no frame at $atMs ms in ${f.name}") } finally { r.release() }
        }
        // How much fine detail a picture has: the mean difference between neighbouring pixels of a small copy.
        fun detail(frame: android.graphics.Bitmap): Double {
            val b = android.graphics.Bitmap.createScaledBitmap(frame.copy(android.graphics.Bitmap.Config.ARGB_8888, false), 160, 284, true)
            var sum = 0L
            for (y in 0 until b.height) for (x in 0 until b.width - 1) sum += kotlin.math.abs(((b.getPixel(x, y) shr 8) and 0xff) - ((b.getPixel(x + 1, y) shr 8) and 0xff))
            return sum.toDouble() / (b.height * (b.width - 1))
        }
        fun lengthMs(f: File): Long = android.media.MediaMetadataRetriever().let { r ->
            try { r.setDataSource(f.path); r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() } finally { r.release() }
        }
        fun tracks(f: File): List<String> = android.media.MediaExtractor().let { ex ->
            try { ex.setDataSource(f.path); (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME).orEmpty().substringBefore('/') } } finally { ex.release() }
        }
        val own = frame(src, 0)
        val shown = frame(out, 0)
        // What the opening should be: the clip's own first picture, blurred, the right way up (stretched a little past the frame's edges).
        val whole = ClipExporter.blurred(own)
        val cw = (whole.width / 1.05f).toInt(); val ch = (whole.height / 1.05f).toInt()
        val expected = android.graphics.Bitmap.createBitmap(whole, (whole.width - cw) / 2, (whole.height - ch) / 2, cw, ch)
        val upsideDown = android.graphics.Bitmap.createBitmap(expected, 0, 0, cw, ch, android.graphics.Matrix().apply { postScale(1f, -1f) }, false)
        val toBlur = ClipExporter.pictureDistance(shown, expected)
        val toUpsideDown = ClipExporter.pictureDistance(shown, upsideDown)
        // (Against the blur itself before it was written into the video: wide blocks of colour keep their soft edges in both.)
        val opening = Triple(detail(own), detail(shown), detail(expected))
        val later = detail(frame(src, 1000)) to detail(frame(out, 1000))
        val fmt = { d: Double -> "%.2f".format(d) }
        val keys = ClipExporter.keyFrameSizes(out)
        // For the eye: the clip's first picture beside the one the copy opens on.
        runCatching {
            val h = 568; val w1 = own.width * h / own.height; val w2 = shown.width * h / shown.height
            val pair = android.graphics.Bitmap.createBitmap(w1 + w2 + 12, h, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(pair).apply {
                drawColor(android.graphics.Color.BLACK)
                drawBitmap(android.graphics.Bitmap.createScaledBitmap(own.copy(android.graphics.Bitmap.Config.ARGB_8888, false), w1, h, true), 0f, 0f, null)
                drawBitmap(android.graphics.Bitmap.createScaledBitmap(shown.copy(android.graphics.Bitmap.Config.ARGB_8888, false), w2, h, true), w1 + 12f, 0f, null)
            }
            File(this.out, "v13-share-blur.png").outputStream().use { pair.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        android.util.Log.i("RedGrabTest", "hidden opening: first frame is $toBlur from the clip's own blurred ($toUpsideDown from that upside down; 0..255); its detail ${fmt(opening.first)} -> ${fmt(opening.second)} (the blur by itself ${fmt(opening.third)}); " +
            "one second in, detail ${fmt(later.first)} -> ${fmt(later.second)}; key frames in bytes $keys; length ${lengthMs(src)} -> ${lengthMs(out)} ms; " +
            "${src.length() / 1024} -> ${out.length() / 1024} KB; tracks ${tracks(out)}; made in ${took / 1000} s")
        check(toBlur < 14 && toBlur <= toUpsideDown) { "the first frame isn't the clip's own picture blurred: $toBlur from it, $toUpsideDown from it upside down" }
        val written = Smaller.probe(app, Uri.fromFile(out)) ?: error("the file made for WhatsApp can't be read")
        check(written.bytes - written.videoBytes in 0..150_000) { "the file made for WhatsApp carries ${written.bytes - written.videoBytes} B that isn't its picture" }
        check(opening.second < opening.first * 0.6 && opening.second < opening.third * 1.5 + 0.5) { "the opening has more in it than the blur: detail ${fmt(opening.first)} -> ${fmt(opening.second)}, the blur by itself ${fmt(opening.third)}" }
        // Both ways a chat picture can be picked give the blurred opening: the frame at the start, and Android's "representative" frame (one key frame only).
        check(ClipExporter.opensOnPlaceholder(out) && keys.size == 1) { "the copy doesn't open on the blurred picture by both rules: key frames $keys" }
        check(later.second > later.first * 0.8) { "the clip isn't sharp after its opening: ${fmt(later.first)} -> ${fmt(later.second)}" }
        check(kotlin.math.abs(lengthMs(out) - lengthMs(src)) < 300) { "the length changed: ${lengthMs(src)} -> ${lengthMs(out)} ms" }
        check(tracks(out).sorted() == listOf("audio", "video")) { "tracks of the copy: ${tracks(out)}" }
    }

    /**
     * Crop, measured on a real export: the copy has the size of the frame and shows the part of the picture
     * that was inside it, not another part.
     */
    @Test fun cropKeepsWhatIsInTheFrame() {
        val src = File(app.cacheDir, "samples/detail.mp4").apply { parentFile!!.mkdirs() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { input -> src.outputStream().use { input.copyTo(it) } }
        fun frame(f: File, atMs: Long): android.graphics.Bitmap = android.media.MediaMetadataRetriever().let { r ->
            try { r.setDataSource(f.path); r.getFrameAtTime(atMs * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: error("no frame at $atMs ms in ${f.name}") } finally { r.release() }
        }
        val (w, h) = ClipExporter.pictureSize(app, Uri.fromFile(src)) ?: error("the sample's picture size can't be read")
        // The right half of the picture, the middle half of its height.
        val crop = CropRect(0.5f, 0.25f, 1f, 0.75f).snapped(w, h)
        val want = crop.pixels(w, h)
        val began = System.currentTimeMillis()
        val out = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(8 * 60_000L) {
            ClipExporter.export(app, Uri.fromFile(src), EditParams(0, 1500, 0, 0, mute = false, crop = crop)) {}
        } }
        val got = ClipExporter.pictureSize(app, Uri.fromFile(out)) ?: error("the copy's picture size can't be read")
        val whole = frame(src, 500)
        val shown = frame(out, 500)
        val kept = android.graphics.Bitmap.createBitmap(whole, want[0], want[1], want[2], want[3])
        val other = android.graphics.Bitmap.createBitmap(whole, 0, want[1], want[2], want[3]) // the left half instead
        val toKept = ClipExporter.pictureDistance(shown, kept)
        val toOther = ClipExporter.pictureDistance(shown, other)
        android.util.Log.i("RedGrabTest", "crop: ${w}x$h -> asked ${want[2]}x${want[3]}, written ${got.first}x${got.second}; a frame is $toKept from the part in the frame and $toOther from the other half (0..255); " +
            "${out.length() / 1024} KB, made in ${(System.currentTimeMillis() - began) / 1000} s")
        // An encoder may round a size to what it can write: a few pixels, no more.
        check(kotlin.math.abs(got.first - want[2]) <= 16 && kotlin.math.abs(got.second - want[3]) <= 16) { "the copy is ${got.first}x${got.second}, the frame was ${want[2]}x${want[3]}" }
        check(toKept < 20 && toOther > toKept + 20) { "the copy doesn't show the part in the frame: $toKept from it, $toOther from the other half" }
        // The same edit without a frame keeps the whole picture.
        val plain = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(8 * 60_000L) { ClipExporter.export(app, Uri.fromFile(src), EditParams(0, 1500, 0, 0, mute = false)) {} } }
        check(ClipExporter.pictureSize(app, Uri.fromFile(plain)) == w to h) { "an edit without a crop changed the picture size to ${ClipExporter.pictureSize(app, Uri.fromFile(plain))}" }
    }

    /**
     * A clip and its edited copies are one tile, with the number of copies on it. The clip view lists the
     * versions: the original is shown first, the one that is picked is shown in its place, and the next clip starts
     * on its original again. "Edited" lists the copies one by one.
     */
    @Test fun editedCopiesAreReachedThroughTheirClip() = withApp { scenario, vm, _ ->
        val lib = app.library
        tab("Saved")
        check(device.wait(Until.hasObject(By.textContains("on phone")), 120_000)) { "the Saved tab didn't come up" }
        val filterBefore = vm.filter
        val clip = visibleClips(vm.state.value, vm.filter, vm.query, vm.facet, vm.adv, vm.origin, vm.collection).first { !it.isCopy && it.id in vm.state.value.saved }
        val copies = listOf("${clip.id}-edit-1", "${clip.id}-edit-2")
        try {
            lib.addCopy(EditCopy(copies[0], clip.id, "${copies[0]}.mp4", "Trim 0:01–0:03", System.currentTimeMillis() - 60_000, 2.0, false))
            lib.addCopy(EditCopy(copies[1], clip.id, "${copies[1]}.mp4", "cropped", System.currentTimeMillis(), 8.0, false, 608, 1080))
            fun shown() = visibleClips(vm.state.value, vm.filter, vm.query, vm.facet, vm.adv, vm.origin, vm.collection)
            check((1..40).any { Thread.sleep(250); vm.state.value.copiesOf[clip.id]?.size == 2 }) { "the copies weren't added" }
            val list = shown()
            check(list.none { it.isCopy } && list.count { it.id == clip.id } == 1) { "copies are listed beside their clip: ${list.count { it.isCopy }}" }
            check(vm.state.value.clips.first { it.id == copies[1] }.let { it.width == 608 && it.height == 1080 }) { "the cropped copy doesn't have its own picture size" }
            check(device.wait(Until.hasObject(By.descContains("2 edited copies")), 30_000)) { "the tile doesn't say it has two edited copies" }
            shot("v13-copies")
            // The clip view: the original is what opens; a version that is picked is shown in its place.
            scenario.onActivity { vm.openPlayer(list, list.indexOfFirst { it.id == clip.id }) }
            await("Original"); await("Edit 1"); await("Edit 2")
            check(vm.player?.version == null) { "a copy was shown before one was picked" }
            device.findObject(By.text("Edit 2")).click()
            check((1..40).any { Thread.sleep(250); vm.player?.version == copies[1] }) { "picking a version didn't show it: ${vm.player?.version}" }
            await("Original")
            shot("v13-copies-clip")
            device.findObject(By.text("Original")).click()
            check((1..40).any { Thread.sleep(250); vm.player?.version == null }) { "picking the original didn't go back to it" }
            // The next clip starts on its own original.
            scenario.onActivity { vm.showVersion(copies[0]); vm.movePlayer(1) }
            check(vm.player?.version == null && vm.player?.index == list.indexOfFirst { it.id == clip.id } + 1) { "the next clip kept the picked version: ${vm.player}" }
            // "Edited" lists the copies themselves, the newest first.
            scenario.onActivity { vm.closePlayer(); vm.filter = Filter.Edited }
            check(shown().filter { it.isCopy }.map { it.id } == copies.reversed()) { "under Edited: ${shown().map { it.id }}" }
        } finally {
            scenario.onActivity { vm.closePlayer(); vm.filter = filterBefore }
            copies.forEach { lib.removeCopy(it) }
        }
    }

    /**
     * 4chan's thumbnails are tiny, so previews are taken from the files themselves. Tried here against
     * real files: a video's frame is read over the network, a GIF's first frame from the file. Left
     * out when the site can't be reached from where the test runs.
     */
    @Test fun chanPreviewsAreTakenFromTheFile() {
        val http = RedGifsApi.clientFor(app.userAgent)
        val clips = runCatching { FourChanApi(http).threads("", null, 1).clips }.getOrNull()
        if (clips.isNullOrEmpty()) { android.util.Log.i("RedGrabTest", "4chan couldn't be reached: full-size previews not tried"); return }
        val tried = clips.filter { it.fileExt in setOf("webm", "mp4") }.take(4) + clips.filter { it.fileExt == "gif" }.take(1)
        val sizes = ArrayList<String>()
        for (c in tried) {
            ChanFrames.file(app, c.id).delete()
            val f = kotlinx.coroutines.runBlocking { ChanFrames.get(app, c) } ?: continue
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            // Not a thumbnail's size: 126 or more on the long side, unless the file itself is smaller (a preview is never bigger than its file).
            val least = minOf(126, maxOf(c.width, c.height))
            check(maxOf(o.outWidth, o.outHeight) in least..ChanFrames.SIDE) { "a full-size preview of ${o.outWidth}x${o.outHeight} for a ${c.width}x${c.height} ${c.fileExt}" }
            sizes += "${c.fileExt} ${c.width}x${c.height} -> ${o.outWidth}x${o.outHeight}, ${f.length() / 1024} KB"
            // The second time it comes from the cache: the same file, nothing fetched.
            check(kotlinx.coroutines.runBlocking { ChanFrames.get(app, c) } == f)
        }
        android.util.Log.i("RedGrabTest", "full-size 4chan previews: ${sizes.size} of ${tried.size} made: $sizes")
        check(tried.isEmpty() || sizes.isNotEmpty()) { "no full-size preview could be made from ${tried.size} 4chan files" }
        check(!ChanFrames.allowed(app, ChanFrames.OFF) && ChanFrames.allowed(app, ChanFrames.ALWAYS))
    }

    /** Collections made in the app: kept in the database, shown from the title, and gone without taking their clips along. */
    @Test fun collectionsOfYourOwn() = withApp { scenario, vm, _ ->
        val lib = vm.library
        val clips = vm.state.value.clips.filter { !it.isCopy }.take(3)
        val ids = clips.map { it.id }
        val col = lib.localCollection("Loops")
        check(lib.localCollection(" loops ").id == col.id) { "the same name made a second collection" }
        lib.setLocalMembers(ids, setOf(col.id), emptySet())
        check(lib.store.localMembers().count { it.colId == col.id } == 3 && lib.store.localCollections().any { it.id == col.id && it.name == "Loops" }) { "not in the database" }
        fun shown(origin: Origin = Origin.All, c: String? = null) = visibleClips(vm.state.value, Filter.All, "", null, vm.adv, origin, c).map { it.id }
        check(shown(c = col.id).toSet() == ids.toSet()) { "the collection shows ${shown(c = col.id)}" }
        check(shown(Origin.Unsorted).none { it in ids }) { "clips in a collection are listed as unsorted" }
        scenario.onActivity { vm.showScope(Origin.All, col.id) }
        scenario.onActivity { vm.collect(vm.state.value.clips.filter { it.id in ids }) }
        await("Add 3 clips to"); await("On this phone"); await("Loops")
        scenario.onActivity { vm.closeCollecting() }
        // Taking one out, then deleting the collection: the clips stay.
        lib.setLocalMembers(ids.take(1), emptySet(), setOf(col.id))
        check(shown(c = col.id).size == 2) { "a clip wasn't taken out" }
        scenario.onActivity { vm.deleteCollection(col.id); check(vm.collection == null) { "the deleted collection is still what the tab shows" } }
        Thread.sleep(1500)
        check(vm.state.value.localCollections.none { it.id == col.id } && lib.store.localMembers().none { it.colId == col.id }) { "the collection wasn't deleted" }
        check(vm.state.value.clips.map { it.id }.containsAll(ids)) { "deleting a collection took clips along" }
    }

    /** The Saved tab's title picks what is shown, the row under it names the order and carries each filter that is on. */
    @Test fun savedTitleAndRow() = withApp { scenario, vm, _ ->
        await("All saved"); await("Last saved"); await("Filters")
        // Tapping the title opens the list of what can be shown; picking from it changes what the grid holds.
        tab("All saved")
        await("Unsorted"); await("Liked")
        tab("Unsorted")
        scenario.onActivity { check(vm.origin == Origin.Unsorted && vm.collection == null) { "picking Unsorted from the title's list did nothing: ${vm.origin}" } }
        // A filter that is on is counted on "Filters", with "Clear" beside it (its own chip may be off the screen's edge).
        scenario.onActivity { vm.adv = vm.adv.copy(length = Length.Short) }
        await("Filters · 1"); await("Clear")
        scenario.onActivity { vm.clearFilters(); check(vm.origin == Origin.All && vm.collection == null && vm.adv.length == Length.Any) { "filters weren't cleared" } }
    }

    /**
     * The themes with a look of their own (Spines, Contact sheet, House lights, Night atlas): each draws the saved clips and
     * the online side its own way, and nothing the lists could do is lost: the filters, the order, the search (above the
     * keyboard, where the theme has it at the bottom), another shelf, the feeds to pick from.
     */
    @Test fun themesOfTheirOwn() = withApp { scenario, vm, mine ->
        val lib = app.library
        val before = vm.themeId
        val copy = "${mine[0].id}-edit-1"
        fun within(what: String, ms: Long = 20_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what }
        fun keyboardUp() = InstrumentationRegistry.getInstrumentation().uiAutomation.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        try {
            lib.addCopy(EditCopy(copy, mine[0].id, "$copy.mp4", "cropped", System.currentTimeMillis(), 4.0, false, 608, 1080))
            tab("Saved")
            check(device.wait(Until.hasObject(By.textContains("on phone")), 120_000)) { "the library didn't come up" }
            // From the top, so the pictures show the first clips (one of them with its edited copy).
            scenario.onActivity { kotlinx.coroutines.MainScope().launch { vm.savedGrid.scrollToItem(0) } }
            val own = AppThemes.all.filter { it.look.mark != ClipMark.Classic }
            check(own.map { it.id } == listOf("spines", "contact", "house", "atlas")) { "the themes with a look of their own: ${own.map { it.id }}" }
            check(own.all { it.look.head != Head.Classic } && own.count { it.look.below } == 2) { "two of them have the search below, two at the top: ${own.map { it.look.search }}" }
            for (t in own) {
                val id = t.id
                scenario.onActivity { vm.changeTheme(id) }
                within("the theme $id wasn't put on") { vm.themeId == id }
                // Everything on screen was drawn anew: what the test remembers of it is from the theme before.
                device.waitForIdle(); Thread.sleep(1500); fresh()
                check(look(By.desc("Turn on SFW mode"), 30_000) != null) { "$id: the saved clips aren't drawn, or have lost the SFW button. On screen: ${onScreen()}" }
                // The tabs are still found by their plain names, whatever the lettering (or with none, where the theme shows icons only).
                for (name in listOf("Saved", "Browse", "Online", "Settings")) check(device.hasObject(By.desc(name)) || device.hasObject(By.text(name))) { "$id: the bottom bar lost \"$name\"" }
                check(device.hasObject(By.text("Filters")) || device.hasObject(By.descStartsWith("Filters"))) { "$id: no way to the filters" }
                check(device.hasObject(By.descStartsWith("Order"))) { "$id: no way to change the order" }
                shot("v13-theme-$id")

                // The search, wherever this theme has it: what is typed narrows the list.
                if (t.look.head == Head.Slim) (look(By.desc("Search")) ?: error("$id: no search button. On screen: ${onScreen()}")).click()
                // What the test remembers of the screen can be from before the theme changed: a fresh look, when the box isn't found.
                val box = look(By.clazz("android.widget.EditText")) ?: error("$id: no search box. On screen: ${onScreen()}")
                if (t.look.below) check(box.visibleBounds.top > device.displayHeight / 2) { "$id: the search isn't at the bottom: ${box.visibleBounds}" }
                else check(box.visibleBounds.bottom < device.displayHeight / 2) { "$id: the search isn't at the top: ${box.visibleBounds}" }
                box.click()
                box.text = "sun"
                within("$id: typing in the search didn't reach the list: \"${vm.query}\"") { vm.query == "sun" }
                device.waitForIdle()
                // With the keyboard up the box has to be above it, not behind it.
                if (keyboardUp()) {
                    val keys = InstrumentationRegistry.getInstrumentation().uiAutomation.windows.first { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                    val top = android.graphics.Rect().also { keys.getBoundsInScreen(it) }.top
                    val now = device.findObject(By.clazz("android.widget.EditText"))?.visibleBounds
                    check(now != null && now.bottom <= top + 4) { "$id: the search box is behind the keyboard: box $now, keyboard from $top" }
                }
                shot("v13-theme-$id-search")
                if (keyboardUp()) device.pressBack()
                // Where the search takes the place of the name, its cross closes it and brings the name back.
                if (t.look.head == Head.Slim) {
                    (look(By.desc("Close search")) ?: error("$id: no way to close the search")).click()
                    within("$id: the cross didn't clear the search: \"${vm.query}\"") { vm.query.isEmpty() }
                    check(look(By.desc("Search")) != null) { "$id: closing the search didn't bring its button back" }
                } else onMain { vm.query = "" }
                within("$id: the search wasn't cleared") { vm.query.isEmpty() }
                Thread.sleep(800)

                // Another shelf: a label where the theme has labels, the menu behind the name elsewhere.
                val name = if (vm.filter == Filter.Saved) "All saved" else "All clips"
                if (t.look.head == Head.Labels || t.look.head == Head.Slim) (look(By.desc("Liked")) ?: error("$id: no label for the liked clips. On screen: ${onScreen()}")).click()
                else {
                    (device.findObjects(By.desc(name)).minByOrNull { it.visibleBounds.top } ?: error("$id: the name of the list isn't there. On screen: ${onScreen()}")).click()
                    (device.wait(Until.findObject(By.text("Liked")), 15_000) ?: error("$id: the menu behind the name didn't open")).click()
                }
                within("$id: the liked clips weren't opened: ${vm.origin}") { vm.origin == Origin.Liked }
                onMain { vm.showScope(Origin.All) }
                within("$id: not back on everything") { vm.origin == Origin.All }

                // The Online tab in the same theme: the feeds to pick from and the search are there.
                scenario.onActivity { vm.showOnline(feed(mine)) }
                // A keyboard left up from the search covers the bottom bar.
                Thread.sleep(500)
                if (keyboardUp()) { device.pressBack(); Thread.sleep(500) }
                bar("Online")
                check(look(By.desc("For you"), 20_000) != null || look(By.text("For you"), 5_000) != null) { "$id: the feeds to pick from aren't on the Online tab. On screen: ${onScreen()}" }
                check(t.look.head == Head.Slim || device.hasObject(By.clazz("android.widget.EditText"))) { "$id: no search on the Online tab" }
                shot("v13-theme-$id-online")
                bar("Saved")
                check(look(By.descStartsWith("Order"), 20_000) != null) { "$id: the saved clips didn't come back. On screen: ${onScreen()}" }
            }
        } finally {
            scenario.onActivity { vm.changeTheme(before ?: AppThemes.default.id); vm.query = ""; vm.showScope(Origin.All) }
            lib.removeCopy(copy)
        }
        check(vm.themeId == (before ?: AppThemes.default.id)) { "the theme wasn't put back: ${vm.themeId}" }
    }

    /** What those themes carry past the lists: the clip view, "Add to collection", Browse and Settings, each still with all it had. */
    @Test fun themesReachFurther() = withApp { scenario, vm, _ ->
        val lib = vm.library
        val before = vm.themeId
        fun within(what: String, ms: Long = 20_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what }
        fun awaitNamed(name: String, what: String) = check(device.wait(Until.hasObject(By.text(name)), 20_000) || device.wait(Until.hasObject(By.desc(name)), 10_000)) { "$what. On screen: ${onScreen()}" }
        tab("Saved")
        check(device.wait(Until.hasObject(By.textContains("on phone")), 120_000)) { "the library didn't come up" }
        val list = visibleClips(vm.state.value, vm.filter, vm.query, vm.facet, vm.adv, vm.origin, vm.collection)
        val at = list.indexOfFirst { !it.isCopy && it.id in vm.state.value.saved && it.user.isNotEmpty() }
        check(at >= 0) { "no saved clip with a name to open" }
        val clip = list[at]
        val col = lib.localCollection("Loops")
        lib.setLocalMembers(listOf(clip.id), setOf(col.id), emptySet())
        try {
            within("the clip wasn't put in the collection") { vm.state.value.clips.firstOrNull { it.id == clip.id }?.cols?.contains(col.id) == true }
            for (t in AppThemes.all.filter { it.look.mark != ClipMark.Classic }) {
                val id = t.id
                scenario.onActivity { vm.changeTheme(id) }
                within("the theme $id wasn't put on") { vm.themeId == id }
                device.waitForIdle(); Thread.sleep(1500); fresh()

                // The clip view: the theme's own mark says the clip is on the phone; Contact sheet says its number too.
                scenario.onActivity { vm.openPlayer(visibleClips(vm.state.value, vm.filter, vm.query, vm.facet, vm.adv, vm.origin, vm.collection), at) }
                await("WhatsApp")
                check(look(By.descContains("saved on this phone")) != null) { "$id: the clip view doesn't say the clip is on the phone. On screen: ${onScreen()}" }
                if (t.look.mark == ClipMark.Ring) check(device.hasObject(By.descStartsWith("${at + 1}, "))) { "$id: no frame number in the clip view" }
                check(device.hasObject(By.text("Saved")) && device.hasObject(By.text("Loops"))) { "$id: the clip view lost its Saved button or the clip's collection" }
                shot("v13-theme-$id-clip")

                // "Add to collection", from the clip view: the collection is listed under its own name.
                scenario.onActivity { vm.organise(vm.state.value.clips.first { it.id == clip.id }) }
                await("On this phone")
                check(device.findObjects(By.text("Loops")).size + device.findObjects(By.desc("Loops")).size >= 1) { "$id: the collection isn't in the list" }
                shot("v13-theme-$id-collect")
                scenario.onActivity { vm.closeCollecting(); vm.closePlayer() }
                within("$id: the clip view didn't close") { vm.player == null }

                // Browse: the collections, each with its sign where the theme has one. "Mine" lists the app's own.
                bar("Browse")
                awaitNamed("Likes", "$id: Browse doesn't list the likes")
                shot("v13-theme-$id-browse")
                // The row of tabs is wider than the screen in a wide lettering: "Mine", its last, is brought in first.
                fun mine() = device.findObject(By.textStartsWith("Mine")) ?: device.findObject(By.descStartsWith("Mine"))
                if (mine() == null) {
                    val y = (look(By.textStartsWith("Collections")) ?: error("$id: no row of tabs in Browse. On screen: ${onScreen()}")).visibleBounds.centerY()
                    device.swipe(device.displayWidth - 60, y, 60, y, 40)
                    device.waitForIdle(); Thread.sleep(1500); fresh(); Thread.sleep(500)
                }
                // The app's own collections, when their tab can be reached by a swipe (the picture above has the sign either way).
                val own = mine()
                if (own == null) android.util.Log.i("RedGrabTest", "$id: \"Mine\" wasn't reached in Browse; tabs seen: " + device.findObjects(By.textContains(" · ")).map { it.text.substringBefore(" ·") })
                else {
                    own.click()
                    awaitNamed("Loops", "$id: Browse doesn't list the collection")
                    shot("v13-theme-$id-mine")
                }

                // Settings: the list of groups, then one group with its headings.
                bar("Settings")
                check(device.wait(Until.hasObject(By.text("Accounts")), 20_000)) { "$id: Settings doesn't list its groups. On screen: ${onScreen()}" }
                scrollTo("Privacy")
                onMain { vm.settingsPage = SettingsGroup.Privacy }
                check(look(By.desc("Back to Settings"), 10_000) != null) { "$id: the Privacy page didn't open" }
                shot("v13-theme-$id-settings")
                onMain { vm.settingsPage = null }
                bar("Saved")
                check(look(By.descStartsWith("Order"), 15_000) != null) { "$id: the saved clips didn't come back. On screen: ${onScreen()}" }
            }
        } finally {
            scenario.onActivity { vm.closeCollecting(); vm.closePlayer(); vm.settingsPage = null; vm.changeTheme(before ?: AppThemes.default.id); vm.deleteCollection(col.id) }
        }
        check(vm.themeId == (before ?: AppThemes.default.id)) { "the theme wasn't put back: ${vm.themeId}" }
    }

    @Test fun online() = withApp { scenario, vm, mine ->
        val feed = feed(mine)
        scenario.onActivity { vm.showOnline(feed) }
        tab("Online")
        await("For you"); await("Discover")
        // Picture size: a filter and "largest first", offered on every site.
        await("Any size"); await("Largest first")
        shot("v13-online")
        // Picking clips (a long press does this) turns the bar into "n selected" with one button that saves them all.
        scenario.onActivity { vm.toggleOnlinePick(feed[0].id); vm.toggleOnlinePick(feed[1].id) }
        await("2 selected"); await("Save 2")
        check(look(By.desc("Share to WhatsApp")) != null) { "the picked clips can't be sent to WhatsApp. On screen: ${onScreen()}" }
        // (Read from the app, not from the screen: a label that changes in place isn't always refreshed for the test's view of it.)
        scenario.onActivity { vm.toggleOnlinePick(feed[1].id); check(vm.onlinePicked == setOf(feed[0].id)) { "un-picking left ${vm.onlinePicked}" } }
        scenario.onActivity { vm.onlinePicked = emptySet() }
        await("For you")
        // SFW from the Online bar: on in one tap; the tab then shows that browsing is paused.
        scenario.onActivity { vm.changeSfw(true) }
        await("Online browsing is paused in SFW mode")
        scenario.onActivity { vm.changeSfw(false) }
        await("For you")
        // Categories: the sites' own lists as one. What both sites have is one entry; here, on RedGifs, only what RedGifs has is offered.
        device.findObject(By.desc("Categories")).click()
        // (The sheet's title is the only text "Categories"; the button carries it as a description.)
        if (!device.wait(Until.hasObject(By.text("Categories")), 15_000)) device.findObject(By.desc("Categories"))?.click()
        await("Categories")
        // (The list is read from the app: with the keyboard left up by an earlier test only its first rows are on screen.)
        await("Dancing")
        check((1..40).any { Thread.sleep(250); vm.topics.map { it.name }.containsAll(listOf("Dancing", "Sunset", "Sunrise", "Night Sky", "Yoga")) }) { "the categories kept: ${vm.topics.map { it.name }}" }
        check(vm.topics.single { it.name == "Dancing" }.sites == listOf(OnlineSource.RedGifs, OnlineSource.SexCom)) { "Dancing isn't one entry for both sites: ${vm.topics}" }
        check(vm.topics.single { it.name == "Yoga" }.redGifs == null && vm.topics.none { it.name == "Gay" }) { "categories: ${vm.topics}" }
        tab("Dancing")
        check(vm.discover.feed == Feed.Tags(listOf("Dancing"))) { "the category opened ${vm.discover.feed}" }
        // The order is the first chip of the row, a menu of what the feed offers. "Newest" is the site's latest uploads.
        device.wait(Until.findObject(By.desc("Order")), 20_000).click()
        await("Newest"); await("Top all time")
        tab("Newest")
        check((1..20).any { Thread.sleep(250); vm.discover.order == OnlineOrder.New }) { "the order is ${vm.discover.order}" }
        // My feed has the three orders a niche has; one it doesn't offer becomes its first.
        scenario.onActivity { vm.openFeed(Feed.MyNiches, OnlineOrder.TopWeek) }
        check(vm.discover.order == OnlineOrder.Trending && OnlineOrder.New in vm.discover.feed.orders) { "My feed opened by ${vm.discover.order}" }
        // History: what was opened before is listed, and opens again.
        scenario.onActivity { vm.history = listOf(HistoryEntry.of(Feed.Tags(listOf("Night Sky")), System.currentTimeMillis())!!, HistoryEntry.of(Feed.SexSearch("yoga"), 1L)!!) }
        Thread.sleep(1500)
        device.findObject(By.desc("History")).click()
        await("#Night Sky"); await("yoga")
        tab("yoga")
        check(vm.discover.feed == Feed.SexSearch("yoga")) { "the history entry opened ${vm.discover.feed}" }
        scenario.onActivity { vm.changeSource(OnlineSource.RedGifs) }
        // The size filter is kept, and can be set back.
        scenario.onActivity { vm.changeMinSide(720); vm.changeLargestFirst(true) }
        check(vm.minSide == 720 && vm.largestFirst && vm.library.prefs.minSide == 720) { "the size filter wasn't kept" }
        scenario.onActivity { vm.changeMinSide(0); vm.changeLargestFirst(false) }
        // A page loaded a short while ago is shown again without asking the site. (Put in place directly: the sample sign-in loads nothing.)
        val kept = Feed.Tags(listOf("Sunrise"))
        val keptPage = OnlinePage(feed.take(5), 1, 3)
        val hitsBefore = vm.pageCache.hits
        scenario.onActivity {
            vm.pageCache.put(vm.pageCache.key(kept, OnlineOrder.Trending, 1, null, vm.pageSalt(vm.discover.copy(feed = kept))), keptPage)
            vm.openFeed(kept, OnlineOrder.Trending)
        }
        check((1..60).any { Thread.sleep(250); vm.discover.items.map { it.id } == keptPage.clips.map { it.id } }) { "the kept page wasn't shown: ${vm.discover.items.size} clips, error ${vm.discover.error}" }
        check(vm.pageCache.hits > hitsBefore && vm.discover.pages == 3) { "the page came from somewhere else" }
        // Orientation: the list on screen is read again with it, by the chip in the row, and it is kept.
        val upright = keptPage.clips.filter { it.isVertical }.map { it.id }; val others = keptPage.clips.filter { !it.isVertical }.map { it.id }
        check(upright.isNotEmpty() && others.isNotEmpty()) { "the kept page has one orientation only" }
        scenario.onActivity { vm.changeOnlineVertical(false) }
        check((1..60).any { Thread.sleep(250); vm.discover.items.map { it.id } == others }) { "Horizontal shows ${vm.discover.items.map { "${it.width}x${it.height}" }}" }
        check(vm.library.prefs.onlineVertical == false && vm.discover.hidden == upright.size) { "the orientation wasn't kept, or ${vm.discover.hidden} hidden" }
        fresh()
        fun ways() = look(By.text("Horizontal"), 2_000) ?: look(By.textStartsWith("Filters"), 500)
        // (The row of chips scrolls sideways: it is behind the sizes.)
        (ways() ?: look(By.text("Any size"))?.let { val y = it.visibleBounds.centerY(); device.swipe(device.displayWidth * 4 / 5, y, device.displayWidth / 10, y, 30); fresh(); ways() }
            ?: error("no orientation among the filters; on screen: ${onScreen()}")).click()
        (look(By.text("Vertical")) ?: error("no Vertical to pick; on screen: ${onScreen()}")).click()
        check((1..60).any { Thread.sleep(250); vm.discover.items.map { it.id } == upright }) { "Vertical shows ${vm.discover.items.map { "${it.width}x${it.height}" }}" }
        shot("v14-online-vertical")
        scenario.onActivity { vm.changeOnlineVertical(null) }
        check((1..60).any { Thread.sleep(250); vm.discover.items.size == keptPage.clips.size }) { "Any shows ${vm.discover.items.size} of ${keptPage.clips.size}" }
        if (look(By.text("Any size"), 1_500) != null && look(By.text("Any orientation"), 500) != null) device.pressBack() // the filters' menu stays open
        // "Refresh" forgets it and asks the site.
        scenario.onActivity { vm.refreshDiscover() }
        check(vm.pageCache.get(vm.pageCache.key(kept, OnlineOrder.Trending, 1, null, vm.pageSalt(vm.discover))) == null) { "Refresh kept the page" }
        scenario.onActivity { vm.changeSource(OnlineSource.RedGifs) }
    }

    /** Suggestions under the search box: tags and niches that exist, from the lists kept on the phone. */
    @Test fun search() = withApp { scenario, vm, mine ->
        scenario.onActivity { vm.changeSource(OnlineSource.RedGifs); vm.showOnline(feed(mine)) }
        tab("Online")
        await("For you")
        Thread.sleep(3000)
        scenario.onActivity { vm.showOnline(feed(mine)); vm.suggest("sun") }
        await("Sunset")
        // Creators are looked up on the site; the picture shows only the made-up tags and niches.
        Thread.sleep(4000)
        scenario.onActivity { vm.suggestions = vm.suggestions.filter { it.kind != Suggestion.Kind.Creator && it.kind != Suggestion.Kind.Subreddit } }
        shot("v13-search")
    }

    /** A clip opened over the grid. */
    @Test fun clip() = withApp { scenario, vm, mine ->
        val feed = feed(mine).also { it[0] = playable(it[0]) }
        scenario.onActivity { vm.showOnline(feed) }
        tab("Online")
        await("For you")
        scenario.onActivity { vm.openOnlinePlayer(feed, 0) }
        await("WhatsApp")
        // WhatsApp asks first: the clip goes without sound and opening blurred unless that is switched off, for this send only;
        // then Send. (No WhatsApp here: the question is put up directly.)
        scenario.onActivity { vm.shareChoice = MainViewModel.ShareChoice(listOf(ShareItem(feed[0])), mapOf("com.whatsapp" to "WhatsApp")) }
        await("Send to WhatsApp"); await("Send"); await("Mute"); await("Blur preview")
        fun asked() = vm.shareChoice?.items?.single() ?: error("the question is gone")
        check(asked().mute && asked().blur) { "a send doesn't start muted and blurred: mute ${asked().mute}, blur ${asked().blur}" }
        shot("v13-whatsapp")
        device.findObject(By.text("Blur preview")).click()
        check((1..20).any { Thread.sleep(250); !asked().blur } && asked().mute) { "the switch didn't turn the blur off" }
        device.findObject(By.text("Mute")).click()
        check((1..20).any { Thread.sleep(250); !asked().mute }) { "the switch didn't turn the sound on" }
        device.findObject(By.text("Mute")).click()
        check((1..20).any { Thread.sleep(250); asked().mute }) { "the switch didn't turn the sound off again" }
        tab("Cancel")
        check(vm.shareChoice == null) { "Cancel left the question up" }
        // Compact by default: name, tags and buttons. Size, views and where it plays from are behind the "i".
        check(!vm.playerInfo && device.findObject(By.textContains("views")) == null) { "the details are showing without being asked for" }
        shot("v13-clip")
        device.findObject(By.desc("Show details")).click()
        check(device.wait(Until.hasObject(By.textContains("views")), 20_000) && vm.playerInfo) { "the details didn't open" }
        shot("v13-clip-details")
        scenario.onActivity { vm.changePlayerInfo(false) }
        // Sound: the button holds for every clip from then on, also in a view opened later, until the app is locked or started again.
        val startMuted = vm.startMuted
        device.findObject(By.desc(if (startMuted) "Unmute" else "Mute")).click()
        check((1..20).any { Thread.sleep(250); vm.playMuted != startMuted }) { "the sound button did nothing" }
        scenario.onActivity { vm.movePlayer(1) }
        check(vm.playMuted != startMuted && vm.library.prefs.playMuted == startMuted && vm.startMuted == startMuted) { "the sound button changed the setting, or the next clip lost it" }
        scenario.onActivity { vm.closePlayer(); vm.openOnlinePlayer(feed, 0) }
        check(vm.playMuted != startMuted) { "a clip opened later lost the sound" }
        await("WhatsApp")
        check(device.hasObject(By.desc(if (startMuted) "Mute" else "Unmute"))) { "the button of the new view says something else" }
        scenario.onActivity { vm.forgetSound() }
        check(vm.playMuted == startMuted) { "after a lock the sound isn't as the setting says" }
        // The arrows at the sides: there for a moment after a tap or a new clip, over the part that takes the tap; none before the first clip.
        val forward = By.desc("Tap here for the next clip"); val backward = By.desc("Tap here for the previous clip")
        check(device.wait(Until.gone(forward), 10_000)) { "the arrows stay" }
        scenario.onActivity { vm.movePlayer(1) }
        val on = device.wait(Until.findObject(forward), 5_000)?.visibleCenter ?: error("no arrow when a clip opens")
        shot("v13-clip-arrows")
        check(on.x > device.displayWidth * 0.75) { "the arrow lies where a tap doesn't go on: ${on.x} of ${device.displayWidth}" }
        check(device.wait(Until.gone(forward), 10_000)) { "the arrows don't fade" }
        device.click(on.x, on.y)
        check((1..20).any { Thread.sleep(100); vm.player?.index == 2 }) { "a tap where the arrow was didn't go on: ${vm.player?.index}" }
        val back = device.wait(Until.findObject(backward), 5_000)?.visibleCenter ?: error("no arrow back")
        device.click(back.x, back.y)
        check((1..20).any { Thread.sleep(100); vm.player?.index == 1 }) { "a tap on the arrow didn't go back: ${vm.player?.index}" }
        // Once both are gone, or the one that is still fading would be taken for a new one.
        check(device.wait(Until.gone(forward), 10_000) && device.wait(Until.gone(backward), 10_000)) { "the arrows don't fade after a tap" }
        scenario.onActivity { vm.movePlayer(-1) }
        check(device.wait(Until.hasObject(forward), 5_000) && !device.hasObject(backward)) { "an arrow back before the first clip, or none on" }
        // From the clip to one of its tags, then Back: the clip again on the list it was opened from, not that list alone.
        val clipBefore = vm.player!!; val feedBefore = vm.discover.feed; val listBefore = vm.discover.items.map { it.id }
        scenario.onActivity { vm.fromPlayer { vm.searchOnline("sunset", OnlineSource.RedGifs) } }
        check(vm.player == null && vm.returnStack.size == 1 && vm.discover.feed != feedBefore) { "the tag didn't open: ${vm.discover.feed}, ${vm.returnStack.size} to go back to" }
        Thread.sleep(1500)
        device.pressBack()
        check((1..20).any { Thread.sleep(250); vm.player != null }) { "Back didn't return to the clip" }
        check(vm.player!!.ids == clipBefore.ids && vm.player!!.index == clipBefore.index && vm.discover.feed == feedBefore && vm.discover.items.map { it.id } == listBefore && vm.returnStack.isEmpty()) {
            "Back returned to ${vm.player?.index} of ${vm.discover.feed}"
        }
        // Back once more closes the clip and leaves the list it was opened from.
        Thread.sleep(1000)
        device.pressBack()
        check((1..20).any { Thread.sleep(250); vm.player == null } && vm.discover.feed == feedBefore) { "the second Back didn't close the clip" }
        // Going somewhere else by yourself forgets the clip you left.
        scenario.onActivity { vm.openOnlinePlayer(feed, 0); vm.fromPlayer { vm.searchOnline("sunset", OnlineSource.RedGifs) } }
        check(vm.returnStack.size == 1)
        scenario.onActivity { vm.openFeed(Feed.Search("something else")) }
        check(vm.returnStack.isEmpty()) { "an old clip is still where Back leads" }
        // Holding Save asks where the clip goes; the "Saved" button and the message's button only file a clip that is saved.
        // (A RedGifs video is asked about first, phone or on RedGifs only: "Phone" goes on as a save always did.)
        scenario.onActivity { vm.saveOnline(feed[0], ask = true) }
        await("On RedGifs only")
        check(vm.collecting == null) { "the collections were asked for before the answer" }
        device.findObject(By.text("Phone")).click()
        await("Save to")
        check(vm.saveChoice == null) { "the question stayed up after its answer" }
        scenario.onActivity { check(vm.collecting?.save == true) { "asked as if the clip were saved" }; vm.closeCollecting(); vm.organise(feed[0]) }
        await("Add to collection")
        scenario.onActivity { check(vm.collecting?.save == false) { "the clip would be saved a second time" }; vm.closeCollecting() }
        // SFW mode on after stepping out of a clip: there is nothing left to go back to, so Back can't open the clip again.
        scenario.onActivity { vm.showOnline(feed); vm.openOnlinePlayer(feed, 0); vm.fromPlayer { vm.searchOnline("sunset", OnlineSource.RedGifs) } }
        check(vm.returnStack.size == 1) { "no clip to return to before SFW mode" }
        scenario.onActivity { vm.changeSfw(true) }
        check(vm.returnStack.isEmpty() && vm.player == null && vm.onlinePicked.isEmpty()) { "SFW mode left ${vm.returnStack.size} clip view(s) to go back to" }
        scenario.onActivity { check(vm.backToClip() == null && vm.player == null) { "a clip opened in SFW mode" } }
        // In SFW mode, what would put clips outside the app waits for the phone's unlock: it doesn't happen at once, and the
        // screen takes the question up. (This emulator has no screen lock, so the question answers itself and the action follows.)
        var went = false
        scenario.onActivity { vm.whenItsYou("Export all") { went = true }; check(!went && vm.identityAsk != null) { "in SFW mode the action didn't wait for the unlock" } }
        check((1..40).any { Thread.sleep(250); went && vm.identityAsk == null }) { "the screen never asked for the unlock, or the action didn't follow it" }
        // Out of SFW mode nothing is asked.
        went = false
        scenario.onActivity { vm.changeSfw(false); vm.whenItsYou("Export all") { went = true }; check(went && vm.identityAsk == null) { "asked for the unlock outside SFW mode" } }
    }

    /** The niche list opens (on a device without a route to RedGifs it shows its own "couldn't load" line). */
    @Test fun niches() = withApp { scenario, vm, mine ->
        scenario.onActivity { vm.showOnline(feed(mine)) }
        tab("Online")
        await("For you")
        along("For you", "Browse niches")
        tab("Browse niches")
        await("Most followed")
        shot("v13-niches")
    }

    // ---- behaviour checks (no pictures): things that only show on a device -------------------

    /** Going to another tab and back keeps your place; Back returns to the tab you came from. */
    @Test fun placeIsKeptAndBackGoesToThePreviousTab() = withApp { scenario, vm, _ ->
        // Scrolled directly rather than by a swipe: an emulator without acceleration can't keep up with touch input.
        scenario.onActivity { kotlinx.coroutines.MainScope().launch { vm.savedGrid.scrollToItem(12) } }
        Thread.sleep(3000)
        device.waitForIdle()
        val before = vm.savedGrid.firstVisibleItemIndex
        check(before > 0) { "the grid didn't scroll (at $before)" }
        tab("Settings"); await("Accounts")
        // The Saved tab's own title line ("17 on phone · …") stays put while the grid is scrolled.
        fun awaitSaved() = check(device.wait(Until.hasObject(By.textContains("on phone")), 120_000)) { "the Saved tab didn't come up" }
        tab("Saved"); awaitSaved()
        Thread.sleep(1500)
        check(vm.savedGrid.firstVisibleItemIndex == before) { "place lost: was at $before, now at ${vm.savedGrid.firstVisibleItemIndex}" }
        // Back: from Settings to Saved, not out of the app.
        tab("Settings"); await("Accounts")
        device.pressBack()
        awaitSaved()
        check(vm.savedGrid.firstVisibleItemIndex == before) { "place lost after Back: was at $before, now at ${vm.savedGrid.firstVisibleItemIndex}" }
        check(device.currentPackageName == app.packageName) { "Back left the app" }
        // Back with a clip picked puts the picking away: it doesn't leave the app or change tab.
        scenario.onActivity { vm.toggle(vm.state.value.clips.first().id) }
        check((1..20).any { Thread.sleep(250); vm.selection.isNotEmpty() }) { "nothing was picked" }
        Thread.sleep(1000)
        device.pressBack()
        check((1..20).any { Thread.sleep(250); vm.selection.isEmpty() }) { "Back left the clip picked" }
        awaitSaved()
        check(device.currentPackageName == app.packageName) { "Back with a clip picked left the app" }
    }

    /**
     * Where a RedGifs list ends, a few clips follow under "Suggested": asked from the site by what the list's own clips are
     * tagged with, without the list's clips, and with what is saved already after what is new.
     */
    @Test fun aListThatEndsSuggestsMore() = withApp { scenario, vm, mine ->
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        // A short list, so its end is on screen at once. (The second sample of the library isn't in it.)
        val list = (0 until 5).map { sample(it, "online", emptySet()) }
        fun gif(id: String, user: String) = """{"id":"$id","urls":{"hd":"https://example.invalid/$id.mp4"},"width":1080,"height":1920,"duration":9,"userName":"$user","tags":["sunset"],"createDate":1760000000}"""
        redGifs = { req ->
            val path = req.url.encodedPath
            if ("/gifs/search" in path || path.endsWith("/gifs")) {
                asked += "$path?${req.url.encodedQuery}"
                200 to """{"gifs":[${gif("pickone", "farshore")},${gif(list[0].id, list[0].user)},${gif(mine[2].id, mine[2].user)},${gif("picktwo", "lowtide")}],"pages":1}"""
            } else 200 to "{}"
        }
        try {
            scenario.onActivity { vm.showOnline(list) }
            tab("Online")
            fun picks() = vm.endPicks?.takeIf { !it.loading }?.clips?.map { it.id }
            check((1..80).any { Thread.sleep(250); picks()?.isNotEmpty() == true }) { "no clips for the end of the list: ${vm.endPicks}; feed ${vm.discover.feed}; asked $asked" }
            val got = picks()!!
            check(got.take(2).toSet() == setOf("pickone", "picktwo") && got.drop(2) == listOf(mine[2].id)) { "the clips for the end of the list: $got" }
            check(asked.isNotEmpty() && asked.size <= DiscoverMix.AFTER_SOURCES && asked.all { "count=${DiscoverMix.PER_SOURCE}" in it }) { "what RedGifs was asked: $asked" }
            check((1..40).any { Thread.sleep(250); fresh(); device.hasObject(By.text("Suggested")) }) { "no \"Suggested\" under the list; ${onScreen()}" }
            shot("v13-online-suggested")
            // A list opened again asks anew; with the setting off nothing is asked or shown.
            scenario.onActivity { vm.changeEndSuggestions(false) }
            check(device.wait(Until.gone(By.text("Suggested")), 10_000) && vm.endPicks == null) { "\"Suggested\" stays with the setting off" }
            val before = asked.size
            scenario.onActivity { vm.showOnline(list) }
            Thread.sleep(3000)
            check(asked.size == before && vm.endPicks == null) { "asked with the setting off: ${asked.drop(before)}" }
        } finally {
            redGifs = null
            scenario.onActivity { vm.changeEndSuggestions(true) }
        }
    }

    /**
     * A session that has run out is renewed out of sight: the token is replaced and nothing asks you to sign in.
     * When RedGifs' own login has ended, a list that stops for it offers "Renew" (the step Settings offers), and
     * loads on by itself once the session is there again.
     */
    @Test fun aSessionThatRanOutIsRenewedAndAListThatStoppedOffersRenew() = withApp { scenario, vm, _ ->
        val prefs = app.library.prefs
        fun now() = System.currentTimeMillis() / 1000
        // A token as RedGifs' are: the end of its time is in its middle part.
        fun token(exp: Long) = "x." + android.util.Base64.encodeToString("""{"exp":$exp}""".toByteArray(), android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP) + ".y"
        fun gif(id: String) = """{"id":"$id","urls":{"hd":"https://example.invalid/$id.mp4"},"width":1080,"height":1920,"duration":9,"userName":"farshore","tags":["sunset"],"createDate":1760000000}"""
        try {
            // Run out, and RedGifs' own login still stands: the visit comes back with a new token.
            val first = token(now() + 20 * 3600)
            visitForTests = { first }
            prefs.tokenExp = now() - 600
            scenario.onActivity { vm.onResume() }
            check((1..40).any { Thread.sleep(250); prefs.token == first }) { "the token wasn't replaced: state ${vm.sessionState}" }
            check(prefs.tokenExp == Session.expiryOf(first) && Session.state(prefs) == Session.State.Valid) { "the renewed session ends ${prefs.tokenExp}" }
            check((1..20).any { Thread.sleep(250); vm.sessionState == Session.State.Valid && !vm.needsSignIn }) { "after renewing: ${vm.sessionState}, asks to sign in ${vm.needsSignIn}" }

            // RedGifs no longer takes the sign-in and the visit finds nothing: the list stops and offers "Renew".
            SessionRenewer.forget()
            visitForTests = { null }
            redGifs = { 401 to "{}" }
            scenario.onActivity { vm.openFeed(Feed.Search("far shore")) }
            tab("Online")
            check((1..60).any { Thread.sleep(250); vm.discover.signIn }) { "the list didn't stop for the sign-in: ${vm.discover.error}, loading ${vm.discover.loading}" }
            check((1..40).any { Thread.sleep(250); fresh(); device.hasObject(By.text("Renew")) }) { "no \"Renew\" under the list; ${onScreen()}" }
            check(!device.hasObject(By.text("Try again"))) { "\"Try again\" beside \"Renew\"; ${onScreen()}" }
            check(prefs.token == first) { "a visit that found nothing changed the token" }

            // Whatever RedGifs answers: with a session past its time, the list offers "Renew" too.
            SessionRenewer.forget()
            redGifs = { 500 to "{}" }
            prefs.tokenExp = now() - 60
            scenario.onActivity { vm.openFeed(Feed.Search("low tide")) }
            check((1..60).any { Thread.sleep(250); vm.discover.error != null }) { "the list didn't stop: loading ${vm.discover.loading}" }
            check(vm.discover.signIn) { "a list that stopped with the session run out doesn't offer the sign-in: ${vm.discover.error}" }
            check((1..40).any { Thread.sleep(250); fresh(); device.hasObject(By.text("Renew")) && !device.hasObject(By.text("Try again")) }) { "no \"Renew\" under the list; ${onScreen()}" }

            // The session is there again (renewed out of sight on coming back to the app): the list loads on by itself.
            SessionRenewer.forget()
            val second = token(now() + 30 * 3600)
            visitForTests = { second }
            redGifs = { req -> if ("gifs" in req.url.encodedPath) 200 to """{"gifs":[${gif("renewedone")},${gif("renewedtwo")}],"pages":1}""" else 200 to "{}" }
            prefs.tokenExp = now() - 60
            scenario.onActivity { vm.onResume() }
            check((1..60).any { Thread.sleep(250); vm.discover.items.isNotEmpty() }) { "the list didn't load on: ${vm.discover.error}, sign-in ${vm.discover.signIn}, token renewed ${prefs.token == second}" }
            check(prefs.token == second && !vm.discover.signIn && vm.discover.error == null) { "after renewing: ${vm.discover.error}" }
            check((1..40).any { Thread.sleep(250); fresh(); !device.hasObject(By.text("Renew")) }) { "\"Renew\" stays under a list that loaded; ${onScreen()}" }
        } finally {
            redGifs = null
            visitForTests = { null }
            SessionRenewer.forget()
            prefs.token = "sample"
            prefs.tokenExp = now() + 20 * 3600
        }
    }

    /**
     * The niches you follow are one chip in the row of feeds, not a row of their own: it opens a list that narrows
     * as you type, and a tap on a niche opens it. (The tags you follow have the same.)
     */
    @Test fun followedNichesAreAListToSearch() = withApp { scenario, vm, mine ->
        val niches = listOf(NicheInfo("slow-dance", "Slow Dance", null, 10, 5), NicheInfo("sun-seekers", "Sun Seekers", null, 20, 6), NicheInfo("night-owls", "Night Owls", null, 3, 1))
        val tagsBefore = vm.followedTags
        try {
            scenario.onActivity { vm.showOnline(feed(mine)); vm.discover = vm.discover.copy(niches = niches, nichesLoaded = true); vm.followedTags = listOf("sunset", "timelapse") }
            tab("Online")
            along("For you", "Niches · 3")
            check(device.wait(Until.hasObject(By.text("Niches · 3")), 60_000)) { "no chip for the niches that are followed; ${onScreen()}" }
            check(!device.hasObject(By.text("Niches you follow")) && !device.hasObject(By.text("Tags you follow"))) { "the rows of followed niches or tags are still in the list" }
            device.findObject(By.text("Niches · 3")).click()
            await("Niches you follow · 3"); await("Night Owls"); await("Slow Dance")
            shot("v13-followed-niches")
            // Typing narrows the list. (The box in the sheet is the lower of the two on screen.)
            val box = device.findObjects(By.clazz("android.widget.EditText")).maxByOrNull { it.visibleBounds.top } ?: error("no search box in the list")
            box.text = "sun"
            check(device.wait(Until.gone(By.text("Night Owls")), 20_000) && device.hasObject(By.text("Sun Seekers"))) { "typing didn't narrow the list to the niche that matches" }
            device.findObject(By.text("Sun Seekers")).click()
            check((1..40).any { Thread.sleep(250); vm.discover.feed == Feed.Niche("sun-seekers", "Sun Seekers") }) { "the niche didn't open: ${vm.discover.feed}" }
            check(device.wait(Until.gone(By.text("Niches you follow · 3")), 20_000)) { "the list stayed open" }
        } finally {
            scenario.onActivity { vm.followedTags = tagsBefore }
        }
    }

    /**
     * A profile is followed from its own list: kept in the app, and a RedGifs creator is asked of the account too. The
     * "Creators" list says how many of a profile's clips are new since the last look. The search box lists the last
     * searches when nothing is typed, and Settings says how long they are kept. (RedGifs is a stand-in here: whether
     * the real site takes the follow request was never tried.)
     */
    @Test fun aProfileIsFollowedAndTheLastSearchesAreUnderTheBox() = withApp { scenario, vm, mine ->
        val prefs = app.library.prefs
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val c = Creators.Creator(OnlineSource.RedGifs, "northlight")
        var ids = listOf("crthree", "crtwo", "crone")
        val followBody = java.util.concurrent.atomic.AtomicReference<String?>(null)
        fun gif(id: String) = """{"id":"$id","urls":{"hd":"https://example.invalid/$id.mp4"},"width":1080,"height":1920,"duration":9,"userName":"northlight","tags":["sunset"],"createDate":1760000000}"""
        redGifs = { req ->
            val path = req.url.encodedPath
            asked += "${req.method} $path"
            // As the site does: following with a body that isn't JSON is refused.
            val sent = if (req.method == "PUT" && "/me/follows/" in path) okio.Buffer().also { req.body?.writeTo(it) }.readUtf8().also { followBody.set(it) } else null
            if (sent != null && runCatching { org.json.JSONObject(sent) }.isFailure) 400 to """{"error":{"code":"BadRequest","message":"error parsing json","status":400}}"""
            else if ("/users/northlight/search" in path) 200 to """{"gifs":[${ids.joinToString(",") { gif(it) }}],"pages":1}""" else 200 to "{}"
        }
        val followsBefore = prefs.follows(OnlineSource.RedGifs.name); val historyBefore = prefs.history; val daysBefore = prefs.historyDays
        val seenBefore = prefs.creatorSeen(OnlineSource.RedGifs.name)
        try {
            scenario.onActivity { vm.changeHistoryDays(HistoryKeep.ALWAYS); vm.clearHistory(); vm.pageCache.clear(); vm.openCreator(c) }
            tab("Online")
            check((1..120).any { Thread.sleep(250); vm.discover.items.map { it.id } == ids }) { "the profile's list didn't load: ${vm.discover.items.size} clips, ${vm.discover.error}; asked $asked" }
            // Opening it is something to come back to.
            check(vm.history.firstOrNull()?.feed() == Feed.Performer("northlight")) { "the profile isn't the newest of the history: ${vm.history.size} entries" }
            check(!vm.followsCreator(c)) { "followed before it was asked for" }
            (look(By.text("Follow")) ?: error("no \"Follow\" on the profile's list; ${onScreen()}")).click()
            check((1..40).any { Thread.sleep(250); vm.followsCreator(c) }) { "the profile isn't followed" }
            check((1..40).any { Thread.sleep(250); "PUT /v1/me/follows/northlight" in asked }) { "the RedGifs account wasn't asked to follow: $asked" }
            // With a body the site can read (it answers 400 to none), and taken: the app says so and shows no refusal.
            check(runCatching { org.json.JSONObject(followBody.get() ?: "").getString("source") }.getOrNull() == "profile") { "the follow went out with ${followBody.get()?.length ?: -1} characters that aren't what the site reads" }
            check(!device.wait(Until.hasObject(By.textContains("didn't take it")), 3_000)) { "the app says RedGifs refused the follow; ${onScreen()}" }
            check(prefs.follows(OnlineSource.RedGifs.name).contains("@northlight")) { "the follow isn't kept: ${prefs.follows(OnlineSource.RedGifs.name).size} entries" }
            check(prefs.creatorSeen(OnlineSource.RedGifs.name)["northlight"] == ids) { "what was on its list isn't kept as looked at: ${prefs.creatorSeen(OnlineSource.RedGifs.name)["northlight"]}" }
            await("Following")
            shot("v13-creator-followed")

            // Two clips are added on its site: the list of profiles says so.
            ids = listOf("crfive", "crfour") + ids
            scenario.onActivity { vm.showOnline(feed(mine)); vm.checkCreators(OnlineSource.RedGifs, force = true) }
            check((1..80).any { Thread.sleep(250); vm.creatorFresh[c.key] == Creators.Fresh(2) }) { "new clips counted: ${vm.creatorFresh[c.key]}; asked $asked" }
            along("For you", "Creators · 1")
            (look(By.text("Creators · 1")) ?: error("no chip for the profiles that are followed; ${onScreen()}")).click()
            await("Creators · 1"); await("@northlight"); await("2 new")
            shot("v13-creators")
            device.findObject(By.text("@northlight")).click()
            check((1..80).any { Thread.sleep(250); vm.discover.feed == Feed.Performer("northlight") && vm.discover.items.size == 5 }) { "the profile didn't open: ${vm.discover.feed}, ${vm.discover.items.size} clips" }
            // Looked at from the top, newest first: nothing is new any more.
            check((1..40).any { Thread.sleep(250); vm.creatorFresh[c.key] == Creators.Fresh(0) }) { "still counted as new after it was opened: ${vm.creatorFresh[c.key]}" }
            check(prefs.creatorSeen(OnlineSource.RedGifs.name)["northlight"] == ids) { "the look wasn't kept" }

            // The search box with nothing typed lists the last searches; a tap opens one again.
            scenario.onActivity { vm.showOnline(feed(mine)) }
            Thread.sleep(1000)
            val box = look(By.clazz("android.widget.EditText")) ?: (look(By.desc("Search")) ?: error("no search on the Online tab; ${onScreen()}")).let { it.click(); look(By.clazz("android.widget.EditText")) }
                ?: error("no search box; ${onScreen()}")
            box.click()
            check(device.wait(Until.hasObject(By.desc("Remove northlight")), 20_000)) { "the last searches aren't under the box; ${onScreen()}" }
            shot("v13-last-searches")
            device.findObject(By.text("northlight")).click()
            check((1..80).any { Thread.sleep(250); vm.discover.feed == Feed.Performer("northlight") }) { "the search wasn't opened again: ${vm.discover.feed}" }
            if (InstrumentationRegistry.getInstrumentation().uiAutomation.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }) device.pressBack()

            // Unfollowing asks the account too, and forgets the mark.
            scenario.onActivity { vm.toggleCreator(c) }
            check((1..40).any { Thread.sleep(250); "DELETE /v1/me/follows/northlight" in asked }) { "the RedGifs account wasn't asked to stop following: $asked" }
            check(!vm.followsCreator(c) && prefs.creatorSeen(OnlineSource.RedGifs.name)["northlight"] == null && vm.creatorFresh[c.key] == null) { "the profile is still kept after unfollowing" }

            // "Off" keeps nothing: what there was goes, and nothing opened from then on is remembered.
            check(vm.history.isNotEmpty()) { "no history to let go of" }
            scenario.onActivity { vm.changeHistoryDays(0) }
            check(vm.history.isEmpty() && prefs.history.isEmpty()) { "${vm.history.size} entries are still kept with the history off" }
            scenario.onActivity { vm.pageCache.clear(); vm.openCreator(c) }
            check((1..120).any { Thread.sleep(250); vm.discover.items.size == 5 }) { "the list didn't load again" }
            check(vm.history.isEmpty() && prefs.history.isEmpty()) { "an opened list was remembered with the history off" }
            // Settings has the choice and the row that clears it.
            tab("Settings"); await("Accounts")
            scenario.onActivity { vm.settingsQuery = "search history" }
            await("Keep search history"); await("Search history")
            check(device.hasObject(By.text("7 days")) && device.hasObject(By.text("Always")) && device.hasObject(By.text("Clear"))) { "the choices for the search history aren't there; ${onScreen()}" }
            shot("v13-settings-search-history")
            Log.i("RedGrabTest", "creators: followed and unfollowed on the stand-in account, 2 new clips counted, last searches under the box, history off keeps nothing")
        } finally {
            redGifs = null
            scenario.onActivity {
                vm.settingsQuery = ""
                vm.changeHistoryDays(daysBefore)
                vm.history = historyBefore; prefs.history = historyBefore
                prefs.setFollows(OnlineSource.RedGifs.name, followsBefore); vm.siteFollows = vm.siteFollows + (OnlineSource.RedGifs to followsBefore)
                prefs.setCreatorSeen(OnlineSource.RedGifs.name, seenBefore)
                vm.creatorFresh = emptyMap()
            }
        }
    }

    /**
     * "Delete" in the sheet the Saved button opens: the clip is gone at once, "Undo" puts it back exactly as it was
     * (file, like, collection), and once the time to undo is over the file is deleted and the clip has left its collections.
     */
    @Test fun aSavedClipIsDeletedWithUndo() = withApp { scenario, vm, mine ->
        val lib = app.library
        val clip = vm.state.value.clips.first { it.id == mine[0].id }
        check(clip.liked && clip.cols.isNotEmpty() && clip.id in vm.state.value.saved) { "the sample clip isn't liked, in a collection and saved: ${clip.cols}" }
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        // A file for it, kept inside the app, so there is something to delete.
        lib.prefs.folderUri = PrivateDocs.TREE
        val file = File(PrivateDocs.dir(app), Quality.HD.fileName(clip.id)).apply { writeBytes(ByteArray(5000) { 7 }) }
        fun inLibrary() = vm.state.value.clips.firstOrNull { it.id == clip.id }
        try {
            check(lib.localFile(clip) != null) { "the clip's file isn't found where the app looks" }
            scenario.onActivity { vm.openPlayer(listOf(clip), 0); vm.organise(clip) }
            await("Add to collection")
            device.findObject(By.text("Delete")).click()
            check((1..40).any { Thread.sleep(250); inLibrary() == null && vm.player == null && vm.collecting == null }) { "the clip is still listed after Delete" }
            check(file.exists() && lib.prefs.pendingDelete == listOf(clip.id)) { "the file went before the time to undo was over: exists ${file.exists()}, pending ${lib.prefs.pendingDelete.size}" }
            check(device.wait(Until.hasObject(By.text("Undo")), 5_000)) { "no Undo is offered" }
            // The message is up for a few seconds only: the picture is taken at once, without the usual wait.
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { bmp -> File(out, "v13-delete-undo.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            (device.findObject(By.text("Undo")) ?: error("Undo was gone before it could be tapped")).click()
            check((1..40).any { Thread.sleep(250); inLibrary() != null }) { "Undo didn't bring the clip back" }
            val back = inLibrary()!!
            check(back.liked && back.cols == clip.cols && back.id in vm.state.value.saved && file.length() == 5000L && lib.prefs.pendingDelete.isEmpty() && back.id !in vm.state.value.hidden) {
                "after Undo: liked ${back.liked}, collections ${back.cols == clip.cols}, saved ${back.id in vm.state.value.saved}, file ${file.length()}, pending ${lib.prefs.pendingDelete.size}"
            }
            // Not undone: when the time is over the file is gone, and so are the clip's places in collections.
            scenario.onActivity { vm.deleteWithUndo(listOf(back)) }
            check((1..120).any { Thread.sleep(250); !file.exists() }) { "the file is still there after the time to undo" }
            // The file goes first; what the app knows of it follows a moment later. Only then is the delete over.
            check((1..40).any { Thread.sleep(250); vm.state.value.qualities[clip.id].isNullOrEmpty() }) { "the clip still counts as saved after its file is gone" }
            Thread.sleep(1500)
            check(inLibrary() == null && clip.id in vm.state.value.hidden && lib.prefs.pendingDelete.isEmpty()) { "after the delete: listed ${inLibrary() != null}, hidden ${clip.id in vm.state.value.hidden}" }
            // Brought back from "Hidden clips", it is a clip that isn't saved and is in no collection of yours.
            lib.unhide(listOf(clip.id))
            val later = inLibrary() ?: error("unhiding didn't list the clip again")
            check(later.id !in vm.state.value.saved && later.cols.isEmpty() && later.liked) { "after unhiding: saved ${later.id in vm.state.value.saved}, collections ${later.cols}" }
        } finally {
            lib.unhide(listOf(clip.id))
            lib.prefs.pendingDelete = emptyList()
            lib.prefs.pendingUnlist = emptyList()
            file.delete()
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
        }
    }

    /**
     * "Saved" follows the files. A clip whose file was deleted outside the app (with a file manager, say) stops counting as
     * saved once the folder is looked at; one whose file is there stays. Nothing is concluded from a folder that can't be
     * read, or while clips are being moved between folders.
     */
    @Test fun aFileThatIsGoneStopsCountingAsSaved() = withApp { scenario, vm, mine ->
        val lib = app.library
        val here = mine[0].id; val gone = mine[1].id
        fun saved(id: String) = id in vm.state.value.saved
        check(saved(here) && saved(gone)) { "the sample clips aren't saved to begin with" }
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        val file = File(PrivateDocs.dir(app), Quality.HD.fileName(here))
        try {
            // The samples' folder can't be read: a look at it leaves everything as it was.
            check(!lib.rescan() && saved(here) && saved(gone)) { "an unreadable folder was taken for an empty one" }
            lib.prefs.folderUri = PrivateDocs.TREE
            file.writeBytes(ByteArray(4000) { 3 })
            Thread.sleep(50)
            // A move between folders is under way: files are in neither place for a moment, so nothing is concluded.
            lib.prefs.storageJob = "in\ncontent://x\n"
            check(lib.rescan() && saved(here) && saved(gone)) { "saved marks were dropped during a move" }
            lib.prefs.storageJob = null
            scenario.onActivity { vm.checkSavedFiles() }
            check((1..40).any { Thread.sleep(250); !saved(gone) }) { "a clip without its file still counts as saved" }
            check(saved(here)) { "the clip whose file is there no longer counts as saved" }
            check(vm.state.value.qualities[here] == setOf(Quality.HD)) { "the file that is there isn't read as HD: ${vm.state.value.qualities[here]}" }
            // And it is offered for saving again like any clip that isn't on the phone.
            check(vm.state.value.clips.first { it.id == gone }.liked) { "the clip left the library with its file" }
            // The file that was there goes too: the next look says so in words.
            file.delete()
            scenario.onActivity { vm.checkSavedFiles() }
            check(device.wait(Until.hasObject(By.text("1 clip is no longer on this phone")), 15_000)) { "the check didn't say that a file is gone" }
            check(!saved(here)) { "still saved after its file was deleted" }
        } finally {
            lib.prefs.storageJob = null
            file.delete()
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
        }
    }

    /**
     * A delete reaches your RedGifs account and the clip's edited copies. "Undo" brings the copy back with the clip and
     * asks RedGifs for nothing. Not undone: the clip is unliked and taken out of its collection there, in the way the
     * site's own pages ask for it; its copy is deleted with it; and nothing of it is left behind, hidden or listed.
     * (RedGifs is a stand-in here: nothing reaches an account. Whether the site takes the requests is only seen on a phone.)
     */
    @Test fun aDeleteReachesRedGifsAndTheCopies() = withApp { scenario, vm, mine ->
        val lib = app.library
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        redGifs = { req -> asked += "${req.method} ${req.url.encodedPath}"; 200 to "{}" }
        val id = mine[1].id
        val col = RgCollection("rgcol1", "Landscapes")
        val collectionsBefore = vm.state.value.collections
        lib.addCollection(col); lib.noteInCollection(listOf(id), col)
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        lib.prefs.folderUri = PrivateDocs.TREE
        val file = File(PrivateDocs.dir(app), Quality.HD.fileName(id)).apply { writeBytes(ByteArray(5000) { 7 }) }
        val copyId = "$id-e1"
        val copyFile = File(PrivateDocs.dir(app), "$copyId.mp4").apply { writeBytes(ByteArray(3000) { 5 }) }
        lib.addCopy(EditCopy(copyId, id, "$copyId.mp4", "Trim 0:01–0:03", System.currentTimeMillis(), 2.0, false))
        fun listed(x: String) = vm.state.value.clips.any { it.id == x }
        fun clip() = vm.state.value.clips.first { it.id == id }
        try {
            check(clip().liked && col.id in clip().colIds && listed(copyId) && lib.localFile(clip()) != null) {
                "not set up: liked ${clip().liked}, in the collection ${col.id in clip().colIds}, copy listed ${listed(copyId)}, file found ${lib.localFile(clip()) != null}"
            }
            scenario.onActivity { vm.deleteWithUndo(listOf(clip())) }
            check((1..40).any { Thread.sleep(250); !listed(id) && !listed(copyId) }) { "after Delete: clip listed ${listed(id)}, its copy listed ${listed(copyId)}" }
            check(device.wait(Until.hasObject(By.textContains("1 edited copy")), 5_000)) { "the message doesn't say the copy went too" }
            (device.findObject(By.text("Undo")) ?: error("Undo was gone before it could be tapped")).click()
            check((1..40).any { Thread.sleep(250); listed(id) && listed(copyId) }) { "after Undo: clip listed ${listed(id)}, its copy listed ${listed(copyId)}" }
            check(asked.isEmpty() && file.exists() && copyFile.exists() && clip().liked && col.id in clip().colIds && vm.state.value.hidden.none { it == id || it == copyId }) {
                "after Undo: RedGifs asked ${asked.size} time(s), file ${file.exists()}, copy's file ${copyFile.exists()}, liked ${clip().liked}"
            }
            // Not undone: RedGifs is asked once the time to undo is over, and the clip is gone for good.
            scenario.onActivity { vm.deleteWithUndo(listOf(clip())) }
            check((1..160).any { Thread.sleep(250); "DELETE /v2/gifs/$id/like" in asked }) { "RedGifs wasn't asked to unlike the clip; asked: $asked" }
            check("DELETE /v2/me/collections/rgcol1/gifs" in asked && asked.size == 2) { "what RedGifs was asked: $asked" }
            check((1..40).any { Thread.sleep(250); lib.prefs.pendingUnlist.isEmpty() && id !in vm.state.value.hidden }) {
                "after the delete: still to do on RedGifs ${lib.prefs.pendingUnlist.size}, hidden ${id in vm.state.value.hidden}"
            }
            check(!file.exists() && !copyFile.exists() && !listed(id) && !listed(copyId) && lib.listedClips(listOf(id)).isEmpty() && copyId !in vm.state.value.hidden && lib.copyIdsOf(listOf(id)).isEmpty()) {
                "after the delete: file ${file.exists()}, copy's file ${copyFile.exists()}, listed ${listed(id)}, copy listed ${listed(copyId)}, on the account ${lib.listedClips(listOf(id)).size}"
            }
            check(vm.state.value.collections.first { it.id == col.id }.count == 0) { "the collection still counts the clip" }
        } finally {
            redGifs = null
            lib.removeCopy(copyId)
            lib.unhide(listOf(id, copyId))
            lib.prefs.pendingDelete = emptyList()
            lib.prefs.pendingUnlist = emptyList()
            lib.saveCollections(collectionsBefore)
            lib._state.update { it.copy(collections = collectionsBefore) }
            file.delete(); copyFile.delete()
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
        }
    }

    /**
     * A tag tapped in the clip view opens on the clip's site, also for a clip of your own opened from the Saved tab.
     * Without a connection it is your own clips of the tag. Back returns to the clip either way.
     */
    @Test fun aTagInTheClipViewOpensOnline() = withApp { scenario, vm, _ ->
        val shown = visibleClips(vm.state.value, vm.filter, vm.query, vm.facet, vm.adv, vm.origin, vm.collection)
        val at = shown.indexOfFirst { it.tags.isNotEmpty() && !it.isCopy && it.id in vm.state.value.saved }
        check(at >= 0) { "no saved sample clip has a tag" }
        val tag = shown[at].tags.first()
        try {
            scenario.onActivity { vm.openPlayer(shown, at) }
            await("WhatsApp")
            device.findObject(By.text(tag)).click()
            check((1..40).any { Thread.sleep(250); vm.player == null && vm.tabShown == 4 }) { "the tag didn't open the Online tab: tab ${vm.tabShown}, clip view open ${vm.player != null}" }
            check(vm.discover.feed == vm.feedFor(OnlineSource.RedGifs, tag) && vm.facet == null) { "the tag opened ${vm.discover.feed}, and ${vm.facet} in the library" }
            device.pressBack()
            await("WhatsApp")
            check(vm.player != null && vm.tabShown == 0) { "Back didn't return to the clip: tab ${vm.tabShown}" }
            // No connection: the site can't be used, so it is what you have of the tag.
            scenario.onActivity { vm.offline = true }
            Thread.sleep(1000)
            device.findObject(By.text(tag)).click()
            check((1..40).any { Thread.sleep(250); vm.player == null && vm.facet == Facet(Facet.Kind.Tag, tag) && vm.tabShown == 0 }) { "without a connection the tag opened tab ${vm.tabShown}, ${vm.facet}" }
            device.pressBack()
            await("WhatsApp")
        } finally {
            scenario.onActivity { vm.offline = false; vm.closePlayer(); vm.facet = null }
        }
    }

    /**
     * Over a clip that fills the screen, and in full screen, the buttons leave after a moment of playing. A tap anywhere brings
     * them back and does nothing else, at the sides too; the next one pauses in the middle and changes clips at the sides, and a
     * swipe changes clips with or without them. The name and the tags are behind the "i" there. In the smaller view over the grid
     * everything is always there. How long they stay is a setting.
     */
    @Test fun theButtonsLeaveTheClipAlone() = withApp { scenario, vm, mine ->
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel; val fillBefore = vm.playerFill
        val stayBefore = vm.hideButtonsMs; val infoBefore = vm.playerInfo; val barBefore = vm.androidBar; val namesBefore = vm.namesOnClip
        val clips = listOf(mine[2], mine[3])
        fun file(c: Clip) = File(PrivateDocs.dir(app), Quality.HD.fileName(c.id))
        fun buttons(): Boolean { fresh(); return device.hasObject(By.desc("Close")) && device.hasObject(By.text("WhatsApp")) }
        fun gone(): Boolean { fresh(); return !device.hasObject(By.desc("Close")) && !device.hasObject(By.text("WhatsApp")) }
        fun within(what: String, ms: Long = 60_000, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { check(System.currentTimeMillis() < end) { "$what; on screen: ${onScreen()}" }; Thread.sleep(150) } }
        val w = device.displayWidth; val h = device.displayHeight
        fun tapAt(x: Int) { device.click(x, h * 45 / 100) }
        try {
            // Android's own notice the first time an app hides the bars ("Viewing full screen") would lie over the buttons.
            device.executeShellCommand("settings put secure immersive_mode_confirmations confirmed")
            // (Long enough for the test to do something with them: a look at the screen takes a while here.)
            PlayerBars.ms = 20_000
            lib.prefs.folderUri = PrivateDocs.TREE; lib.prefs.folderLabel = "Inside the app"
            val sample = InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { it.readBytes() }
            clips.forEach { file(it).writeBytes(sample) }
            lib.rescan()
            fun open(fill: Boolean) = scenario.onActivity { vm.changePlayerFill(fill); vm.openPlayer(clips.mapNotNull { c -> vm.state.value.clips.firstOrNull { it.id == c.id } }, 0) }

            // The smaller view: there for good.
            open(fill = false)
            within("no buttons over the smaller view") { buttons() }
            Thread.sleep(28_000)
            check(buttons()) { "they left the smaller view; on screen: ${onScreen()}" }
            scenario.onActivity { vm.closePlayer() }

            // Filling the screen.
            open(fill = true)
            within("no buttons when it opens") { buttons() }
            within("they don't leave") { gone() }
            shot("v13-player-alone")
            tapAt(w / 2)
            within("a tap in the middle doesn't bring them back", 8_000) { buttons() }
            check(!device.hasObject(By.desc("Paused"))) { "that tap paused it too" }
            tapAt(w / 2)
            within("the second tap doesn't pause", 8_000) { fresh(); device.hasObject(By.desc("Paused")) }
            shot("v13-player-buttons")
            Thread.sleep(22_000)
            check(buttons()) { "they left while it is paused; on screen: ${onScreen()}" }
            tapAt(w / 2)
            within("they don't leave once it plays again") { gone() }
            check(vm.player?.index == 0) { "a tap in the middle changed the clip" }
            // At the side too: the first tap only brings them back, the second one changes the clip and they stay for a while.
            tapAt(w * 9 / 10)
            within("a tap at the side doesn't bring them back", 8_000) { buttons() }
            check(vm.player?.index == 0) { "that tap changed the clip too" }
            tapAt(w * 9 / 10)
            within("the second tap at the side doesn't go on", 8_000) { vm.player?.index == 1 }
            check(buttons()) { "changing clips took the buttons away; on screen: ${onScreen()}" }
            within("they don't leave after a change of clips") { gone() }
            // A swipe needs no buttons and brings none.
            device.swipe(w / 4, h * 45 / 100, w * 3 / 4, h * 45 / 100, 12)
            within("a swipe doesn't go back without the buttons", 8_000) { vm.player?.index == 0 }
            Thread.sleep(1_000)
            check(gone()) { "a swipe brought them back; on screen: ${onScreen()}" }

            // The name and the tags are part of the details there, and the setting says how long the buttons stay.
            // (Looked for right above the buttons: the grid is still there behind the clip.)
            fun above(text: String): Boolean {
                fresh(); val row = device.findObject(By.text("WhatsApp"))?.visibleBounds ?: return false
                return device.findObjects(By.text(text)).any { o -> o.visibleBounds.let { it.bottom <= row.top && it.top > row.top - h / 4 } }
            }
            // "Never" from here on, so that nothing leaves meanwhile: each look first waits up to ten seconds for the screen to come to rest,
            // and the look at the details takes a dozen of them.
            val tag = clips[0].tags.first(); val user = clips[0].user
            scenario.onActivity { PlayerBars.ms = null; vm.changeHideButtons(0) }
            tapAt(w / 2)
            within("a tap doesn't bring them back after the swipe", 8_000) { buttons() }
            check(!above(tag) && !above(user)) { "the name or the tags cover the clip; on screen: ${onScreen()}" }
            scenario.onActivity { vm.changePlayerInfo(true) }
            within("the details don't bring the name and the tags", 8_000) { above(tag) && above(user) }
            shot("v15-player-details")
            scenario.onActivity { vm.changePlayerInfo(false) }
            Thread.sleep(6_000)
            check(buttons()) { "they left although the setting says never; on screen: ${onScreen()}" }
            scenario.onActivity { vm.changeHideButtons(1_500) }
            within("the shortest setting doesn't hide them", 30_000) { gone() }
            scenario.onActivity { vm.changeHideButtons(0) }

            // The description opens when it is pressed, and nothing leaves while it is read.
            val words = clips[0].description
            scenario.onActivity { vm.changePlayerInfo(true) }
            tapAt(w / 2)
            within("no buttons for the description", 8_000) { buttons() }
            check(words.isNotBlank() && !above(words)) { "the description is open by itself; on screen: ${onScreen()}" }
            (look(By.text("Description"), 5_000) ?: error("no Description; on screen: ${onScreen()}")).click()
            within("it doesn't open", 8_000) { above(words) }
            scenario.onActivity { vm.changeHideButtons(1_500) }
            Thread.sleep(6_000)
            check(buttons() && above(words)) { "it left while it was open; on screen: ${onScreen()}" }
            (look(By.text("Description"), 5_000) ?: error("no Description to close; on screen: ${onScreen()}")).click()
            within("they don't leave once it is closed", 30_000) { gone() }
            scenario.onActivity { vm.changeHideButtons(0); vm.changePlayerInfo(false) }

            // Without Android's bar the way back is among the app's own buttons; the name and the tags can stay with the buttons.
            // (Only the app's own is looked for: Android's three buttons have one of the same name.)
            val back = By.desc("Back").pkg(app.packageName)
            tapAt(w / 2)
            within("no buttons for the other settings", 8_000) { buttons() }
            check(!device.hasObject(back)) { "two ways back; on screen: ${onScreen()}" }
            scenario.onActivity { vm.changeAndroidBar(false); vm.changeNamesOnClip(true) }
            within("the setting doesn't bring the name and the tags", 8_000) { above(tag) && above(user) }
            shot("v15-player-own-back")
            (look(back, 5_000) ?: error("no Back button of the app's own; on screen: ${onScreen()}")).click()
            within("the app's own Back doesn't close the clip", 8_000) { vm.player == null }
            scenario.onActivity { vm.changeAndroidBar(true); vm.changeNamesOnClip(false); PlayerBars.ms = 20_000 }

            // The full-screen button: gone at once, and the way out is among the buttons.
            scenario.onActivity { vm.closePlayer() }
            open(fill = false)
            (look(By.desc("Full screen")) ?: error("no full-screen button; on screen: ${onScreen()}")).click()
            within("they don't leave at once", 4_000) { gone() }
            shot("v13-player-full")
            tapAt(w / 2)
            within("a tap doesn't bring them back in full screen", 8_000) { buttons() }
            tapAt(w / 2)
            within("it doesn't pause in full screen", 8_000) { fresh(); device.hasObject(By.desc("Paused")) }
            shot("v13-player-full-buttons")
            (look(By.desc("Leave full screen"), 3_000) ?: error("no way out of full screen; on screen: ${onScreen()}")).click()
            within("full screen isn't left") { fresh(); device.hasObject(By.desc("Full screen")) }
            check(buttons()) { "they left the smaller view after full screen; on screen: ${onScreen()}" }
        } finally {
            PlayerBars.ms = null
            scenario.onActivity { vm.closePlayer(); vm.changePlayerFill(fillBefore); vm.changeHideButtons(stayBefore); vm.changePlayerInfo(infoBefore); vm.changeAndroidBar(barBefore); vm.changeNamesOnClip(namesBefore) }
            clips.forEach { file(it).delete() }
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
            lib.rescan()
        }
    }

    /**
     * With "Fill the screen" on, going from an upright clip to a wide one: the wide one has the screen to itself too, no tap closes it
     * and, once the buttons are there, the sides change clips. "Turn sideways" shows it across the whole screen, until an upright clip comes. In the
     * smaller view a tap beside the clip still closes it.
     */
    @Test fun wideClipsHaveTheScreenToThemselves() = withApp { scenario, vm, mine ->
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel; val fillBefore = vm.playerFill
        val clips = listOf(mine[1], mine[2], mine[6], mine[7]) // upright, wide, wide, upright (see shapes)
        check(clips.map { it.width > it.height } == listOf(false, true, true, false)) { "the sample clips have other shapes" }
        fun file(c: Clip) = File(PrivateDocs.dir(app), Quality.HD.fileName(c.id))
        fun within(what: String, ms: Long = 30_000, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { check(System.currentTimeMillis() < end) { "$what; clip ${vm.player?.index}, ${device.displayWidth}x${device.displayHeight}, on screen: ${onScreen()}" }; Thread.sleep(150) } }
        fun has(desc: String): Boolean { fresh(); return device.hasObject(By.desc(desc)) }
        fun tapAt(x: Double, y: Double) { device.click((device.displayWidth * x).toInt(), (device.displayHeight * y).toInt()) }
        fun wide() = device.displayWidth > device.displayHeight
        try {
            device.executeShellCommand("settings put secure immersive_mode_confirmations confirmed")
            // The phone's own rotation off, as in bed: turning has to work without it.
            device.executeShellCommand("settings put system accelerometer_rotation 0")
            device.executeShellCommand("settings put system user_rotation 0")
            PlayerBars.ms = 20_000
            lib.prefs.folderUri = PrivateDocs.TREE; lib.prefs.folderLabel = "Inside the app"
            fun asset(name: String) = InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes() }
            clips.forEachIndexed { i, c -> file(c).writeBytes(asset(if (i == 1 || i == 2) "ramp.mp4" else "sample.mp4")) }
            lib.rescan()
            fun open(fill: Boolean, at: Int) = scenario.onActivity {
                vm.changePlayerFill(fill)
                vm.openPlayer(clips.mapNotNull { c -> vm.state.value.clips.firstOrNull { it.id == c.id } }, at)
            }

            /** A tap at a side: the first one only brings the buttons (when they are away), the next one goes to clip [to]. */
            fun side(what: String, x: Double, y: Double, to: Int) {
                repeat(3) {
                    val from = vm.player?.index
                    if (!has("Close")) { tapAt(x, y); within("$what: no buttons", 8_000) { has("Close") }; check(vm.player?.index == from) { "$what: the first tap changed the clip" } }
                    tapAt(x, y)
                    // (They may have left between the look and the tap: then once more.)
                    val end = System.currentTimeMillis() + 5_000
                    while (System.currentTimeMillis() < end) { if (vm.player?.index == to) return; Thread.sleep(100) }
                }
                error("$what; clip ${vm.player?.index}; on screen: ${onScreen()}")
            }

            open(fill = true, at = 0)
            within("the buttons don't leave", 60_000) { !has("Close") }
            device.swipe(device.displayWidth * 3 / 4, device.displayHeight / 2, device.displayWidth / 4, device.displayHeight / 2, 12)
            within("a swipe doesn't go on to the wide clip") { vm.player?.index == 1 }
            Thread.sleep(2_000)
            check(!has("Close")) { "the wide clip brought the buttons back; on screen: ${onScreen()}" }
            shot("v14-player-wide")
            // Far above, below and at the very edge of the clip, where a thumb lands: never back to the grid.
            side("below the clip at the right doesn't go on", 0.98, 0.68, to = 2)
            side("above the clip at the left doesn't go back", 0.02, 0.2, to = 1)
            within("the buttons don't leave before the tap in the middle", 60_000) { !has("Close") }
            tapAt(0.5, 0.68)
            within("a tap below the clip in the middle doesn't show the buttons", 8_000) { has("Close") }
            check(vm.player?.index == 1) { "that tap did something else too" }
            shot("v14-player-wide-buttons")
            if (!has("Turn sideways")) tapAt(0.5, 0.4)
            (look(By.desc("Turn sideways"), 5_000) ?: error("no Turn button; on screen: ${onScreen()}")).click()
            within("the clip isn't turned") { wide() }
            within("the buttons don't leave when it turns", 8_000) { !has("Close") }
            shot("v14-player-turned")
            side("the side doesn't go on while turned", 0.85, 0.5, to = 2) // (clear of where Android's bar can be, sideways)
            Thread.sleep(2_000)
            check(wide()) { "the next wide clip isn't sideways" }
            if (!has("Turn upright")) tapAt(0.5, 0.45)
            within("a tap doesn't bring the buttons back while turned", 8_000) { has("Turn upright") }
            shot("v14-player-turned-buttons")
            side("the side doesn't go on to the upright clip", 0.85, 0.5, to = 3)
            within("an upright clip doesn't turn the screen back") { !wide() }
            // Back turns it upright first, then closes; closed while turned, the grid is upright again.
            side("the side doesn't go back", 0.05, 0.5, to = 2)
            Thread.sleep(2_000)
            check(!wide()) { "a wide clip turned by itself" }
            if (!has("Turn sideways")) tapAt(0.5, 0.3)
            (look(By.desc("Turn sideways"), 5_000) ?: error("no Turn button the second time; on screen: ${onScreen()}")).click()
            within("the clip isn't turned the second time") { wide() }
            device.pressBack()
            within("Back doesn't turn it upright") { !wide() }
            check(vm.player != null) { "Back closed the clip as well" }
            if (!has("Turn sideways")) tapAt(0.5, 0.3)
            (look(By.desc("Turn sideways"), 5_000) ?: error("no Turn button the third time; on screen: ${onScreen()}")).click()
            within("the clip isn't turned the third time") { wide() }
            scenario.onActivity { vm.closePlayer() }
            within("the grid stays sideways") { !wide() }

            // The smaller view over the grid: a tap beside the clip closes it, as before.
            open(fill = false, at = 1)
            within("no Turn button in the smaller view") { has("Turn sideways") }
            shot("v14-player-wide-small")
            tapAt(0.03, 0.4)
            within("a tap beside the smaller view doesn't close it") { vm.player == null }
        } finally {
            PlayerBars.ms = null
            scenario.onActivity { vm.closePlayer(); vm.changePlayerFill(fillBefore) }
            clips.forEach { file(it).delete() }
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
            lib.rescan()
        }
    }

    /** Paging through clips in the clip view moves the grid behind it; closing leaves you at the last clip seen. */
    @Test fun gridFollowsTheClipView() = withApp { scenario, vm, _ ->
        val shown = visibleClips(vm.state.value, vm.filter, vm.query, vm.facet, vm.adv, vm.origin, vm.collection)
        check(shown.size >= 16) { "only ${shown.size} sample clips" }
        scenario.onActivity { vm.openPlayer(shown, 0) }
        await("WhatsApp")
        scenario.onActivity { repeat(15) { vm.movePlayer(1) } }
        Thread.sleep(4000)
        val target = shown[15].id
        scenario.onActivity { vm.closePlayer() }
        Thread.sleep(2500)
        device.waitForIdle()
        val visible = vm.savedGrid.layoutInfo.visibleItemsInfo.map { it.key }
        check(target in visible) { "the last clip seen ($target) isn't on screen after closing; visible: $visible" }
    }

    /** The combined view opens and takes a search (without a route to the sites it simply finds nothing). */
    @Test fun allSitesOpens() = withApp { scenario, vm, _ ->
        scenario.onActivity { vm.changeSource(OnlineSource.All) }
        tab("Online")
        await("All sites")
        scenario.onActivity { vm.openFeed(Feed.AllSites("night sky")) }
        await("All sites: night sky")
        Thread.sleep(8000)
        check(vm.discover.feed == Feed.AllSites("night sky")) { "All sites didn't stay open: ${vm.discover.feed}" }
    }

    /** The list under the search box: only things that exist, the filter applied, and a tap opens the exact tag. */
    @Test fun searchSuggestsWhatExists() = withApp { scenario, vm, mine ->
        scenario.onActivity { vm.changeSource(OnlineSource.RedGifs); vm.showOnline(feed(mine)) }
        tab("Online")
        await("For you")
        Thread.sleep(3000) // the stored lists are read when the tab opens
        scenario.onActivity { vm.suggest("dan") }
        await("Dancing")
        await("Slow Dance")
        // Creators are looked up on the site as you type: when it answers they join the list. They aren't this test's
        // to judge, and what the site said is never printed: a failure names the kinds of what was suggested, nothing else.
        fun stored() = vm.suggestions.filter { it.kind != Suggestion.Kind.Creator && it.kind != Suggestion.Kind.Subreddit }
        fun kinds() = vm.suggestions.groupingBy { it.kind }.eachCount()
        check(stored().map { it.label } == listOf("Dancing", "Slow Dance")) { "suggestions for \"dan\": ${kinds()}" }
        // Several words: the ones that are tags stay, the last is completed.
        scenario.onActivity { vm.suggest("sunset dan") }
        await("Sunset + Dancing")
        // "Gay" exists but is filtered out unless asked for.
        scenario.onActivity { vm.suggest("ga") }
        Thread.sleep(1500)
        check(vm.suggestions.none { it.label == "Gay" }) { "a filtered tag was suggested: ${kinds()}" }
        scenario.onActivity { vm.changeContentPrefs(ContentPrefs.ALL.toSet()); vm.suggest("ga") }
        await("Gay")
        scenario.onActivity { vm.changeContentPrefs(ContentPrefs.DEFAULT); vm.suggest("sun") }
        await("Sunset")
        device.findObject(By.text("Sunset")).click()
        Thread.sleep(2500)
        check(vm.discover.feed == Feed.Tags(listOf("Sunset"))) { "tapping a tag opened ${vm.discover.feed}" }
        check(vm.suggestions.isEmpty()) { "the list stayed open" }
        // Typed words that are all tags open those tags; anything else is the site's text search.
        check(vm.feedFor(OnlineSource.RedGifs, "night sky sunset") == Feed.Tags(listOf("Night Sky", "Sunset")))
        check(vm.feedFor(OnlineSource.RedGifs, "night sky over water") == Feed.Search("night sky over water"))
        // The bar's menu holds the filter, which opens the same dialog as Settings.
        device.findObject(By.desc("Filter and view")).click()
        tab("Filter: what to show")
        await("No filter")
        device.pressBack()
    }

    /**
     * Clips kept inside the app: the private store takes files through the same calls the save folder
     * gets (create, write, list, read, rename, delete), a whole folder moves in at once with nothing
     * lost, and export writes plain files back out.
     */
    @Test fun privateStorageKeepsMovesAndExports() {
        val lib = app.library
        val resolver = app.contentResolver
        val before = lib.prefs.folderUri; val label = lib.prefs.folderLabel
        PrivateDocs.dir(app).deleteRecursively()
        try {
            // The private store behaves like a save folder.
            lib.prefs.folderUri = PrivateDocs.TREE
            val folder = lib.folder() ?: error("the private store isn't usable as a save folder")
            val part = folder.createFile("application/octet-stream", "clipone-hd.part") ?: error("no file created")
            resolver.openOutputStream(part.uri, "wt")!!.use { it.write(ByteArray(5000) { 7 }) }
            resolver.openOutputStream(part.uri, "wa")!!.use { it.write(ByteArray(3000) { 9 }) }
            val done = android.provider.DocumentsContract.renameDocument(resolver, part.uri, "clipone-hd.mp4") ?: error("not renamed")
            check(lib.listNames() == listOf("clipone-hd.mp4")) { "listing: ${lib.listNames()}" }
            check(lib.listEntries().single().size == 8000L) { "size: ${lib.listEntries()}" }
            check(lib.fileUri("clipone-hd.mp4")?.let(lib::exists) == true) { "the file isn't found by name" }
            check(resolver.openInputStream(done)!!.use { it.readBytes() }.let { it.size == 8000 && it[0] == 7.toByte() && it[7999] == 9.toByte() })
            check(File(PrivateDocs.dir(app), "clipone-hd.mp4").length() == 8000L)
            // Nothing outside the folder can be reached through it.
            check(runCatching { resolver.openInputStream(android.provider.DocumentsContract.buildDocumentUriUsingTree(PrivateDocs.TREE, "clips/../shared_prefs/redgrab.xml")) }.isFailure)
            android.provider.DocumentsContract.deleteDocument(resolver, done)
            check(lib.listNames().isEmpty())

            // A name that is taken is not handed out twice: a second file gets a name of its own.
            val first = folder.createFile("video/mp4", "same.mp4")!!; val second = folder.createFile("video/mp4", "same.mp4")!!
            check(first.name == "same.mp4" && second.name == "same (1).mp4") { "names: ${first.name}, ${second.name}" }
            first.delete(); second.delete()
            // The folder itself can't be renamed or deleted through the store.
            check(runCatching { android.provider.DocumentsContract.renameDocument(resolver, android.provider.DocumentsContract.buildDocumentUriUsingTree(PrivateDocs.TREE, "clips"), "x") }.getOrNull() == null)

            // A folder of files, one in a sub-folder, moves in at once; the originals are gone afterwards.
            // The old folder is addressed the way "New subfolder" addresses one: as a document inside a picked folder.
            // The move must take that folder only, not everything in the folder that was picked.
            val store = PrivateDocs.dir(app)
            val old = File(store, "old").apply { mkdirs() }
            File(old, "a-hd.mp4").writeBytes(ByteArray(4000) { 1 }); File(old, "b-sd.mp4").writeBytes(ByteArray(2500) { 2 })
            File(old, "imported").mkdirs(); File(old, "imported/c.gif").writeBytes(ByteArray(900) { 3 }); File(old, ".nomedia").writeBytes(ByteArray(0))
            File(store, "elsewhere").mkdirs(); File(store, "elsewhere/not-ours.mp4").writeBytes(ByteArray(700) { 5 })
            // Already inside under the same name but with other content: must not be overwritten, and its original must stay.
            File(store, "b-sd.mp4").writeBytes(ByteArray(2500) { 8 })
            val oldFolder = android.provider.DocumentsContract.buildDocumentUriUsingTree(PrivateDocs.TREE, "clips/old")
            check(kotlinx.coroutines.runBlocking { lib.prefs.folderUri = PrivateDocs.TREE; lib.moveIntoApp { } } == (0 to 0)) { "a folder already inside was moved" }
            val (moved, failed) = kotlinx.coroutines.runBlocking { lib.moveTreeIntoApp(oldFolder, onProgress = { }) }
            check(moved == 2 && failed == 1) { "moved $moved, failed $failed" }
            check(File(store, "a-hd.mp4").readBytes().let { it.size == 4000 && it.all { b -> b == 1.toByte() } } && File(store, "imported/c.gif").length() == 900L) { "the moved files aren't in place" }
            check(File(store, "b-sd.mp4").readBytes().all { it == 8.toByte() } && File(old, "b-sd.mp4").readBytes().all { it == 2.toByte() }) { "a different file of the same name was overwritten or its original deleted" }
            check(!File(old, "a-hd.mp4").exists() && !File(old, "imported/c.gif").exists()) { "originals were left behind" }
            check(File(store, "elsewhere/not-ours.mp4").length() == 700L && !File(store, "not-ours.mp4").exists()) { "the move reached outside the folder it was given" }
            check(store.walkTopDown().none { it.name.endsWith(".moving") }) { "a half-made copy was left" }
            // A file in "imported" is listed once, however often the folder is read, and its record leads back to the file.
            lib.adoptImported(); lib.adoptImported()
            val listed = lib.state.value.clips.filter { it.imported }
            check(listed.size == 1 && listed[0].copyFile == "imported/c.gif" && lib.localFile(listed[0]) != null) { "imported files listed: ${listed.map { it.id to it.copyFile }}" }
            // Not everything could be moved, so the old folder is not tidied away.
            check(!kotlinx.coroutines.runBlocking { lib.tidyMovedFolder(oldFolder) } && File(old, ".nomedia").exists())
            File(old, "b-sd.mp4").delete()
            check(kotlinx.coroutines.runBlocking { lib.tidyMovedFolder(oldFolder) } && !File(old, ".nomedia").exists() && !File(old, "imported").exists()) { "the emptied folder wasn't tidied" }
            old.deleteRecursively(); File(store, "elsewhere").deleteRecursively()

            // Export: plain files, sub-folder kept, a marker against galleries, the app's own copies stay.
            lib.prefs.folderUri = PrivateDocs.TREE
            File(store, "out").mkdirs()
            val outTree = android.provider.DocumentsContract.buildTreeDocumentUri(PrivateDocs.AUTHORITY, "clips/out")
            // (Into a folder inside the store itself, which is all a test may write to; the export must not copy its own output.)
            val (copied, bad) = kotlinx.coroutines.runBlocking { lib.exportTo(outTree) { } }
            check(bad == 0 && copied == 3) { "exported $copied, failed $bad" }
            check(File(store, "out/a-hd.mp4").length() == 4000L && File(store, "out/imported/c.gif").length() == 900L && File(store, "out/.nomedia").exists()) { "exported files missing" }
            check(!File(store, "out/out").exists() && File(store, "out").walkTopDown().none { it.name.endsWith(".exporting") }) { "the export copied itself or left a half-made file" }
            check(File(store, "a-hd.mp4").exists()) { "export removed the app's copy" }
            // A second export copies nothing again.
            check(kotlinx.coroutines.runBlocking { lib.exportTo(outTree) { } } == (0 to 0))

            // The same move as background work, the way the app runs it: it finishes by itself and the app then uses its own storage.
            File(store, "out").deleteRecursively()

            // Export as the app does it: each file under its site, in a folder for every collection its clip is in.
            val imp = lib.state.value.clips.single { it.imported }
            val trips = lib.localCollection("Trips"); val odd = lib.localCollection("A/B?")
            lib.setLocalMembers(listOf(imp.id), setOf(trips.id, odd.id), emptySet())
            File(store, "sorted").mkdirs()
            val sortedTree = android.provider.DocumentsContract.buildTreeDocumentUri(PrivateDocs.AUTHORITY, "clips/sorted")
            val (sc, sb) = kotlinx.coroutines.runBlocking { lib.exportTo(sortedTree, sorted = true) { } }
            check(sb == 0 && sc == 4) { "sorted export: $sc copied, $sb failed" }
            check(File(store, "sorted/Imported/Trips/c.gif").length() == 900L && File(store, "sorted/Imported/A_B_/c.gif").length() == 900L) { "a clip in two collections isn't in both folders: ${File(store, "sorted").walkTopDown().map { it.relativeTo(store).path }.toList()}" }
            check(File(store, "sorted/Other/a-hd.mp4").length() == 4000L && !File(store, "sorted/imported").exists()) { "a file no clip accounts for isn't under Other" }
            check(kotlinx.coroutines.runBlocking { lib.exportTo(sortedTree, sorted = true) { } } == (0 to 0)) { "a second sorted export copied again" }
            File(store, "sorted").deleteRecursively()
            lib.deleteLocalCollection(trips.id); lib.deleteLocalCollection(odd.id)

            val later = File(store, "later").apply { mkdirs() }
            File(later, "d-hd.mp4").writeBytes(ByteArray(3000) { 4 }); File(later, "e-hd.mp4").writeBytes(ByteArray(1200) { 6 })
            val laterFolder = android.provider.DocumentsContract.buildDocumentUriUsingTree(PrivateDocs.TREE, "clips/later")
            lib.prefs.folderUri = laterFolder
            StorageJob.finished.value = null
            StorageJob.start(app, StorageJob.IN, laterFolder)
            val until = System.currentTimeMillis() + 90_000
            while (lib.prefs.storageJob != null && System.currentTimeMillis() < until) Thread.sleep(500)
            check(lib.prefs.storageJob == null) { "the background move didn't finish (status: ${StorageJob.status.value})" }
            check(File(store, "d-hd.mp4").length() == 3000L && File(store, "e-hd.mp4").length() == 1200L && !File(later, "d-hd.mp4").exists()) { "the background move left files behind: ${StorageJob.finished.value}" }
            check(lib.prefs.folderUri == PrivateDocs.TREE) { "the app didn't switch to its own storage: ${StorageJob.finished.value}" }
            StorageJob.finished.value = null
        } finally {
            PrivateDocs.dir(app).deleteRecursively()
            lib.prefs.folderUri = before; lib.prefs.folderLabel = label
        }
    }

    /** Following something on a site without following of its own: it shows in a row there, and can be undone. */
    @Test fun followsOnOtherSites() = withApp { scenario, vm, _ ->
        scenario.onActivity { vm.changeSource(OnlineSource.FikFap); if (!vm.followsOn(OnlineSource.FikFap, "sunset")) vm.toggleSiteFollow(OnlineSource.FikFap, "sunset") }
        tab("Online")
        await("Following")
        await("sunset")
        check(vm.followsOn(OnlineSource.FikFap, "SUNSET")) { "the follow wasn't kept: ${vm.siteFollows}" }
        // It is part of the mix "All sites" shows when nothing is typed.
        check(AllSites.feeds("", redGifs = false, reddit = false, personal = false, follows = vm.siteFollows).any { it.key == "FikFap|sunset" })
        scenario.onActivity { vm.toggleSiteFollow(OnlineSource.FikFap, "sunset"); vm.changeSource(OnlineSource.RedGifs) }
        check(!vm.followsOn(OnlineSource.FikFap, "sunset"))
    }

    @Test fun whatsNew() = withApp { scenario, vm, _ ->
        // What an update shows: the versions that are new to you (here, the last two).
        val recent = vm.changelog.take(2)
        scenario.onActivity { vm.whatsNew = recent }
        await("What's new")
        shot("v13-whats-new")
    }

    /** Settings: the switches used most, a short list of groups that each open as a page, and a search that finds single rows. */
    @Test fun settings() = withApp { scenario, vm, _ ->
        fun onMain(f: () -> Unit) = scenario.onActivity { f() }
        // Looks for a text, scrolling down a few times if it isn't on screen yet.
        fun seen(text: String): Boolean {
            repeat(4) {
                if (device.hasObject(By.text(text))) return true
                // The page itself is scrolled (a swipe at a fixed place can land on something else).
                device.findObject(By.scrollable(true))?.scroll(androidx.test.uiautomator.Direction.DOWN, 0.6f)
                    ?: device.swipe(device.displayWidth / 2, device.displayHeight / 2, device.displayWidth / 2, device.displayHeight / 4, 25)
                Thread.sleep(800)
                device.waitForIdle()
                // The page moved (the picture shows it) while the test kept reading the list as it was before:
                // what it remembers of the screen is dropped, so the next look is a fresh one.
                InstrumentationRegistry.getInstrumentation().uiAutomation.let { it.serviceInfo = it.serviceInfo }
            }
            return device.hasObject(By.text(text))
        }
        // What the screen holds when something isn't found: the app's own labels and whether the keyboard is up.
        fun screen(): String = "on screen: " + device.findObjects(By.clazz("android.widget.TextView")).mapNotNull { runCatching { it.text }.getOrNull() }.take(40) +
            "; keyboard " + device.executeShellCommand("dumpsys input_method").lineSequence().firstOrNull { "mInputShown" in it }?.trim() +
            "; scrollable: " + device.findObjects(By.scrollable(true)).map { "${it.className.substringAfterLast('.')} ${it.visibleBounds.toShortString()}" } +
            "; windows: " + device.executeShellCommand("dumpsys window windows").lineSequence().filter { "Window #" in it }.map { it.trim().substringAfter("Window{").substringBefore("}").substringAfterLast(' ') }.toList()
        // The same page moved by the accessibility action instead of a finger: tells a page that can't scroll from touches that don't arrive.
        fun scrolledByAction(): Boolean {
            fun find(n: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
                if (n == null) return null
                if (n.isScrollable) return n
                for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }
                return null
            }
            val node = find(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow) ?: return false
            return node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD).also { Thread.sleep(1000) }
        }
        tab("Settings")
        await("Accounts")
        // On top: the quick switches. No row of a group is on this list.
        check(device.hasObject(By.text("Update automatically")) && device.hasObject(By.text("Start clips muted")) && device.hasObject(By.text("SFW mode")) && device.hasObject(By.text("Use mobile data"))) { "the quick switches aren't on top of Settings" }
        check(!device.hasObject(By.text("App lock")) && !device.hasObject(By.text("Fill the screen"))) { "rows of a group are on the list of groups" }
        shot("v13-settings")
        check(vm.settingsQuery.isEmpty()) { "something was typed into the search by itself; ${screen()}" }
        for (g in SettingsGroup.entries) if (!seen(g.title)) {
            shot("v13-settings-after-scrolling")
            val before = screen()
            val byAction = scrolledByAction()
            shot("v13-settings-after-action")
            error("\"${g.title}\" isn't on the list of groups; $before; scrolled by the accessibility action: $byAction, found then: ${device.hasObject(By.text(g.title))}")
        }
        // A group opens as a page under its own name; Back leads to the list again, not out of Settings.
        onMain { vm.settingsPage = SettingsGroup.Privacy }
        await("App lock"); await("SFW mode")
        check(!device.hasObject(By.text("Fill the screen")) && !device.hasObject(By.text("Update automatically"))) { "the Privacy page shows rows of other groups" }
        shot("v13-settings-page")
        device.pressBack()
        await("Accounts")
        check(vm.settingsPage == null && device.currentPackageName == app.packageName) { "Back from a group left Settings" }
        // The rarely used sections of a group are behind "More".
        onMain { vm.settingsPage = SettingsGroup.About }
        await("What's new")
        check(!device.hasObject(By.text("Activity log"))) { "Troubleshooting isn't folded away" }
        check(seen("More")) { "no More row on the About page; ${screen()}" }
        device.findObject(By.text("More")).click()
        check(seen("Activity log") && seen("Report a problem")) { "More didn't open Troubleshooting" }
        // The search finds a single row by its name, whichever group it is in, and shows only that row, ready to change.
        onMain { vm.settingsPage = null; vm.settingsQuery = "muted" }
        await("Start clips muted")
        check(device.hasObject(By.text("Browsing · Player"))) { "the found row doesn't say where it is" }
        check(!device.hasObject(By.text("Fill the screen")) && !device.hasObject(By.text("App lock"))) { "the search shows more than the row it found" }
        onMain { vm.settingsQuery = "4chan" }
        await("Full-size 4chan previews")
        shot("v13-settings-search")
        onMain { vm.settingsQuery = "activity log" }
        await("Activity log")
        onMain { vm.settingsQuery = "zzzz" }
        await("Nothing found.")
        // Back clears the search first.
        device.pressBack()
        check((1..20).any { Thread.sleep(250); vm.settingsQuery.isEmpty() } && device.wait(Until.hasObject(By.text("Accounts")), 20_000)) { "Back didn't clear the search" }
    }

    /** Turned sideways: more clips per row. */
    @Test fun sideways() = withApp { scenario, _, _ ->
        scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        Thread.sleep(4000)
        shot("v13-sideways")
        scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    /**
     * The first page of Settings in its shorter forms: the updates are left to "About" and each group says how it stands
     * at the end of its row, with what is in it under its name in full; as tiles, the switches still switch and each
     * says whether it is on.
     */
    @Test fun theSettingsPageHasShorterForms() = withApp { scenario, vm, _ ->
        try {
            scenario.onActivity { vm.settingsQuery = ""; vm.settingsPage = null; vm.changeSettingsFront(1) }
            tab("Settings")
            await("About and help")
            device.waitForIdle()
            check(!device.hasObject(By.text("Update automatically"))) { "the short page still has the update switch" }
            check(device.hasObject(By.text("SFW mode")) && device.hasObject(By.text("Use mobile data"))) { "the short page lacks its switches" }
            shot("v13-settings-short")
            scrollTo("Lock, SFW mode, alerts")
            check(look(By.textStartsWith("Lock o")) != null) { "a group doesn't say how it stands" }
            scrollTo("Updates, what's new, log")
            scenario.onActivity { vm.changeSettingsFront(2) }
            scrollTo("Mode")
            await("Start muted")
            device.waitForIdle()
            check(!device.hasObject(By.text("Use mobile data")) && device.hasObject(By.text("Auto-update")) && device.hasObject(By.text("Mobile data"))) { "the tiles aren't the four switches" }
            check(device.findObjects(By.text("On")).size + device.findObjects(By.text("Off")).size == 4) { "a tile doesn't say whether it is on" }
            val was = vm.startMuted
            device.findObject(By.text("Start muted")).click()
            val began = System.currentTimeMillis()
            while (vm.startMuted == was) { check(System.currentTimeMillis() - began < 5_000) { "a tile didn't switch" }; Thread.sleep(200) }
            shot("v13-settings-tiles")
            scenario.onActivity { vm.changePlayMuted(was) }
        } finally {
            scenario.onActivity { vm.changeSettingsFront(0) }
        }
    }

    /**
     * The three layouts move a list's controls and its search: rows of chips and a field (Classic), one row and an icon
     * (Compact), or nothing but the bar, with everything behind the title and search floating (Open). Classic's row of
     * filters and the floating search each come three ways.
     */
    @Test fun theLayoutsMoveTheControls() = withApp { scenario, vm, mine ->
        try {
            scenario.onActivity { vm.changeLayout(ListLayout.Classic); vm.showOnline(feed(mine)) }
            tab("Online")
            await("Largest first")
            // Classic's row of filters: every filter a chip (as here), the same with the kind of clip up front, or one chip for them all.
            scenario.onActivity { vm.changeFilterRow(ListLayout.VIDEOS_FIRST) }
            // (With a fresh look when the first one doesn't have it: the row was just redrawn.)
            check(look(By.text("Videos only")) != null) { "\"Videos first\" doesn't put the kind of clip where it is seen without a swipe. ${onScreen()}" }
            scenario.onActivity { vm.changeFilterRow(ListLayout.FILTERS) }
            // (A fresh look each time: chips that left the row can stay in what the test remembers of the screen.)
            check((1..40).any { Thread.sleep(250); fresh(); !device.hasObject(By.text("Videos only")) && !device.hasObject(By.text("Largest first")) }) {
                "\"Filters\" still shows the filters as chips (filter row ${vm.filterRow}, controls ${vm.controls}); ${onScreen()}"
            }
            await("Filters")
            shot("v13-layout-classic-filters")
            device.findObject(By.text("Filters")).click()
            await("Largest first")
            device.pressBack()
            check(device.wait(Until.gone(By.text("Largest first")), 5_000)) { "Classic's filters menu didn't close" }
            device.waitForIdle()
            val afterBack = onScreen()

            scenario.onActivity { vm.changeLayout(ListLayout.Compact) }
            // ("Filters" is on screen already, from Classic: what tells that Compact is drawn is its search icon.)
            check((1..40).any { Thread.sleep(500); fresh(); device.hasObject(By.desc("Search")) }) {
                "Compact has no search icon in the bar; SFW ${vm.sfw}, picked ${vm.onlinePicked.size}, controls ${vm.controls}, search ${vm.searchAt}; ${onScreen()}; after Back in Classic: $afterBack"
            }
            await("Filters")
            device.waitForIdle()
            check(!device.hasObject(By.text("Largest first"))) { "Compact still shows the row of filters" }
            shot("v13-layout-compact")
            device.findObject(By.text("Filters")).click()
            await("Largest first")
            device.pressBack()
            check(device.wait(Until.gone(By.text("Largest first")), 5_000)) { "the filters menu didn't close" }

            scenario.onActivity { vm.changeLayout(ListLayout.Open) }
            check(device.wait(Until.gone(By.text("Filters")), 5_000)) { "Open still shows a row of chips" }
            device.waitForIdle()
            check(device.hasObject(By.desc("Search")) && device.hasObject(By.desc("Turn on SFW mode"))) { "Open has no floating search and eye" }
            shot("v13-layout-open")
            // The title opens everything that was in the rows.
            device.findObject(By.desc("Choose source")).click()
            await("Videos only")
            check(device.hasObject(By.text("Site")) && device.hasObject(By.text("Size"))) { "the sheet behind the title lacks the site or the sizes" }
            shot("v13-layout-open-sheet")
            device.pressBack()
            check(device.wait(Until.gone(By.text("Videos only")), 5_000)) { "the sheet behind the title didn't close" }
            // Floating search opens the field at the top.
            device.findObject(By.desc("Search")).click()
            check(device.wait(Until.hasObject(By.desc("Close search")), 5_000)) { "floating search opened no field" }
            device.findObject(By.desc("Close search")).click()
            check(device.wait(Until.gone(By.desc("Close search")), 5_000)) { "the search field didn't close" }
            // Floating search as a round button in the corner: search alone, the eye is back in the bar. "Stays" is the pill again.
            val w = device.displayWidth
            fun searchAt() = device.findObject(By.desc("Search"))?.visibleBounds?.centerX() ?: -1
            check(searchAt() in w / 4..w * 3 / 4) { "the floating search isn't in the middle (at ${searchAt()} of $w)" }
            scenario.onActivity { vm.changeFloating(ListLayout.CORNER) }
            check((1..20).any { Thread.sleep(500); fresh(); searchAt() > w * 3 / 4 }) { "\"Corner\" didn't move search to the corner (at ${searchAt()} of $w)" }
            // (A fresh look each time: an icon that joins the bar isn't in what the test remembers of the screen.)
            fun eyes() = device.findObjects(By.desc("Turn on SFW mode")).map { it.visibleBounds.centerY() }
            check((1..20).any { Thread.sleep(500); fresh(); eyes().any { it < device.displayHeight / 4 } }) {
                "with search in the corner the eye isn't in the bar (eyes at ${eyes()} of ${device.displayHeight}; floating ${vm.floating}, search ${vm.searchAt}, SFW ${vm.sfw}); ${onScreen()}"
            }
            shot("v13-layout-open-corner")
            scenario.onActivity { vm.changeFloating(ListLayout.STAYS) }
            check((1..20).any { Thread.sleep(500); fresh(); searchAt() in w / 4..w * 3 / 4 }) { "\"Stays\" isn't the pill in the middle (at ${searchAt()} of $w)" }
            scenario.onActivity { vm.changeFloating(ListLayout.HIDES) }

            tab("Saved")
            await("All saved")
            device.waitForIdle()
            fresh()
            check(!device.hasObject(By.text("Filters"))) { "Open still shows the saved clips' row of chips" }
            check(device.wait(Until.hasObject(By.desc("Search")), 5_000)) { "Open has no floating search on the saved clips" }
            shot("v13-layout-open-saved")
        } finally {
            scenario.onActivity { vm.changeLayout(ListLayout.Classic); vm.changeFilterRow(ListLayout.FULL_ROW); vm.changeFloating(ListLayout.HIDES) }
        }
    }

    /** A first start: the lists in the Compact layout, and Settings as tiles above its groups. */
    @Test fun aFirstStartIsCompactWithTiles() = withApp(asShipped = true) { scenario, vm, mine ->
        check(ListLayout.of(vm.controls, vm.searchAt) == ListLayout.Compact) { "a first start isn't Compact: controls ${vm.controls}, search ${vm.searchAt}" }
        check(vm.filterRow == ListLayout.FILTERS && vm.floating == ListLayout.HIDES && vm.settingsFront == 2) {
            "a first start has filter row ${vm.filterRow}, floating ${vm.floating}, Settings page ${vm.settingsFront}"
        }
        scenario.onActivity { vm.showOnline(feed(mine)) }
        tab("Online")
        await("Filters")
        device.waitForIdle()
        check(!device.hasObject(By.text("Largest first")) && device.hasObject(By.desc("Search"))) { "the Online list isn't in the Compact layout" }
        shot("v13-first-start-online")
        tab("Saved")
        check(device.wait(Until.hasObject(By.textContains("on phone")), 60_000)) { "the Saved tab didn't come up" }
        shot("v13-first-start-saved")
        tab("Settings")
        await("Start muted"); await("Accounts")
        check(device.hasObject(By.text("Auto-update")) && !device.hasObject(By.text("Update automatically"))) { "Settings doesn't start as tiles" }
        shot("v13-first-start-settings")
    }

    /**
     * What has been on screen is remembered. A tile that has been in view for a moment counts as shown, one further down
     * the list doesn't; in the list they were shown in the clips stay marked as new, and in a list opened afterwards
     * only what hasn't been on screen carries the dot. A clip that is opened is noted as opened. All of it can be forgotten.
     */
    @Test fun whatWasOnScreenIsRemembered() = withApp { scenario, vm, _ ->
        val log = app.library.seen
        log.clear()
        val feed = (0 until 60).map { sample(it, "seen", emptySet()) }
        scenario.onActivity { vm.showOnline(feed) }
        tab("Online")
        await("Largest first")
        // The dot is part of its tile, which says "New" with whatever else it carries.
        fun dots() = device.findObjects(By.descContains("New")).size
        check(device.wait(Until.hasObject(By.descContains("New")), 30_000)) { "no clip of a list that was just opened is marked as new" }
        device.waitForIdle(); Thread.sleep(1500)
        val before = dots()
        // In view for well over a second: the first clips are remembered, the last ones (far down the list) are not.
        val began = System.currentTimeMillis()
        while (!log.before(feed[0].id, Long.MAX_VALUE)) { check(System.currentTimeMillis() - began < 30_000) { "a clip in view wasn't remembered" }; Thread.sleep(500) }
        Thread.sleep(2500)
        check(!log.before(feed.last().id, Long.MAX_VALUE)) { "a clip that was never in view counts as shown" }
        val shownSoFar = log.size
        check(shownSoFar in 1 until feed.size) { "$shownSoFar of ${feed.size} clips count as shown, with one screen of them in view" }
        // In the list they were shown in, they are still the new ones.
        check(vm.isNew(feed[0]) && dots() >= before) { "a clip stopped being new in the list it was first shown in ($before marked, now ${dots()})" }
        shot("v13-online-new")
        fun screen() = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: error("no screenshot")
        val marked = screen()
        // The same clips in a list opened now: the ones that were in view aren't new any more.
        Thread.sleep(50)
        scenario.onActivity { vm.showOnline(feed) }
        device.waitForIdle(); Thread.sleep(3000)
        check(!vm.isNew(feed[0]) && vm.isNew(feed.last())) { "after opening the list again: first new ${vm.isNew(feed[0])}, last new ${vm.isNew(feed.last())}" }
        // Their dots are gone from the screen: read off the screen itself, in the part where the first rows of clips are
        // (the same pictures in the same places before and after, so what differs is the dots).
        val unmarked = screen()
        File(out, "v13-online-seen.png").outputStream().use { unmarked.compress(Bitmap.CompressFormat.PNG, 100, it) }
        var differ = 0
        for (y in marked.height * 27 / 100 until marked.height * 60 / 100) for (x in 0 until marked.width) if (marked.getPixel(x, y) != unmarked.getPixel(x, y)) differ++
        check(differ in 300..60_000) { "the dots didn't go from the clips that had been in view: $differ pixels of the first rows changed (marked as new by name: $before before, ${dots()} now)" }
        // "Unseen" would leave exactly those out of a page (the page loader's rule, here on this list).
        val left = addedByPage(feed, emptySet(), unseenOnly = true, largestFirst = false) { vm.isNew(it) }
        check(left.size == feed.size - shownSoFar && feed[0] !in left && feed.last() in left) { "Unseen keeps ${left.size} of ${feed.size} with $shownSoFar shown" }
        // A clip that is opened and stays open is noted as opened.
        scenario.onActivity { vm.openOnlinePlayer(feed, 40) }
        Thread.sleep(6000)
        check(log.before(feed[40].id, Long.MAX_VALUE)) { "a clip that was opened isn't remembered" }
        scenario.onActivity { vm.closePlayer() }
        // (Back on the list, at the clip that was open: the tiles now in view are counted before the next step.)
        Thread.sleep(4000)
        // And all of it can be forgotten.
        scenario.onActivity { vm.forgetSeen() }
        Thread.sleep(2000)
        check(log.size == 0 && vm.isNew(feed[0])) { "\"Forget\" left ${log.size} clips remembered" }
    }

    /**
     * Statistics, from the Saved tab's menu: what was opened and shared most, by period, and the history of it. A clip opened
     * from there counts, a tag picked in its clip view is listed in the Saved tab with Back returning, and none of it is offered in SFW mode.
     */
    @Test fun statisticsListWhatWasOpenedAndShared() = withApp { scenario, vm, mine ->
        val log = app.library.seen
        log.clear()
        try {
            // Opened four, three and two times and two of them shared, noted as the clip view and a share note it; one more opened forty days ago.
            repeat(4) { log.opened(mine[0]) }; repeat(3) { log.opened(mine[4]) }; repeat(2) { log.opened(mine[6]) }
            log.shared(listOf(mine[4].id)); log.shared(listOf(mine[4].id, mine[0].id))
            SeenLog(RoomSeenStore(app.library.store)) { System.currentTimeMillis() - 40L * 86_400_000 }.opened(mine[7])

            fun find(what: androidx.test.uiautomator.BySelector, name: String) = look(what) ?: error("no $name. On screen: ${onScreen()}")
            fun y(part: String) = find(By.textContains(part), "\"$part\" in Statistics").visibleBounds.centerY()
            fun gone(part: String) = (1..40).any { Thread.sleep(250); fresh(); !device.hasObject(By.textContains(part)) }
            // (The topmost: a row of the history says "Viewed" or "Shared" too.)
            fun view(name: String) { device.findObjects(By.text(name)).minByOrNull { it.visibleBounds.top }?.click() ?: error("no \"$name\" in Statistics. ${onScreen()}"); device.waitForIdle(); Thread.sleep(1000) }
            find(By.desc("View and sync"), "menu in the Saved tab").click()
            find(By.text("Statistics"), "\"Statistics\" in the Saved tab's menu").click()
            await("History")
            // Everything that is kept, most first.
            check(y("4×") < y("3×") && y("3×") < y("2×") && y("2×") < y("1×")) { "what was opened most isn't listed first. ${onScreen()}" }
            shot("v13-statistics-viewed")
            // The last 30 days leave out what was opened before them.
            find(By.text("30 days"), "\"30 days\"").click()
            check(gone("1×")) { "the last 30 days list what was opened 40 days ago. ${onScreen()}" }
            check(y("4×") < y("2×")) { "the last 30 days lost what was opened in them" }
            // Shared: its own count.
            view("Shared")
            check(gone("4×")) { "\"Shared\" still lists what was opened. ${onScreen()}" }
            check(y("2×") < y("1×")) { "what was shared most isn't listed first. ${onScreen()}" }
            // The history: the newest first, under its day.
            view("History")
            check(look(By.text("Today")) != null || look(By.text("Yesterday"), 2_000) != null) { "the history has no day over it. ${onScreen()}" }
            check(device.findObjects(By.textContains("Shared")).size >= 3) { "the history doesn't list what was shared last. ${onScreen()}" }
            shot("v13-statistics-history")

            // A clip opened from the ranking is the one that was tapped, and it counts once it has been open for a moment.
            view("Viewed")
            find(By.textContains("4×"), "the clip opened four times").click()
            check((1..40).any { Thread.sleep(250); vm.player != null }) { "a tap on a clip in Statistics didn't open it" }
            check(vm.player!!.let { it.ids[it.index] } == mine[0].id) { "Statistics opened another clip than the one tapped" }
            Thread.sleep(5000)
            // A tag picked in the clip view is listed in the Saved tab; Back returns to the clip, and from it to Statistics.
            scenario.onActivity { vm.fromPlayer { vm.browse(Facet(Facet.Kind.Tag, mine[0].tags.first())) } }
            check(look(By.desc("View and sync")) != null && vm.player == null) { "a tag picked in a clip opened from Statistics isn't listed in the Saved tab. ${onScreen()}" }
            device.pressBack()
            check((1..40).any { Thread.sleep(250); vm.player != null }) { "Back from the tag's list didn't return to the clip" }
            Thread.sleep(1000)
            device.pressBack()
            check((1..40).any { Thread.sleep(250); vm.player == null }) { "Back didn't close the clip" }
            check(look(By.textContains("5×")) != null) { "back in Statistics, the clip that was just open doesn't count. ${onScreen()}" }
            // Back from Statistics: the Saved tab.
            device.pressBack()
            check(look(By.desc("View and sync")) != null) { "Back from Statistics didn't return to the Saved tab. ${onScreen()}" }

            // SFW mode: not offered, and left when it is turned on.
            find(By.desc("View and sync"), "menu in the Saved tab").click()
            find(By.text("Statistics"), "\"Statistics\" in the Saved tab's menu").click()
            await("History")
            scenario.onActivity { vm.changeSfw(true) }
            find(By.desc("View and sync"), "menu in the Saved tab, in SFW mode").click()
            await("Sync now")
            check(!device.hasObject(By.text("Statistics"))) { "Statistics is offered in SFW mode" }
            device.pressBack()
        } finally {
            scenario.onActivity { vm.changeSfw(false) }
            log.clear()
        }
    }

    /**
     * Moving previews and conversions share the phone's video decoders. While a conversion needs them to itself no
     * preview plays, and they play again afterwards; and a clip that plays from its own file gets its small preview
     * copy made next to the playing previews, as on a phone. With a real video behind the saved clips.
     */
    @Test fun previewsMakeRoomForAConversion() = withApp { scenario, vm, mine ->
        val lib = app.library
        lib.prefs.folderUri = PrivateDocs.TREE
        lib.prefs.folderLabel = "Inside the app"
        val files = mine.flatMap { c -> listOf(Quality.HD, Quality.SD).map { File(PrivateDocs.dir(app), it.fileName(c.id)) } }
        var entered = false
        try {
            val video = InstrumentationRegistry.getInstrumentation().context.assets.open("sample.mp4").use { it.readBytes() }
            files.forEach { it.writeBytes(video) }
            fun playing() = Codecs.previews.get()
            // Earlier tests left these sample clips given up on (their "saved" files were no videos); here they are.
            PreviewMaker.forget()
            val mark = "the test of previews and conversions begins"
            AppLog.i(mark)
            /** What the app's log says about copies and decoders since this test began (sample clips only). */
            fun said() = AppLog.read().substringAfterLast(mark, "").lineSequence().filter { "review cop" in it || "Decoder " in it || "couldn't start" in it }.toList()
                .let { l -> "${l.size} line(s) in the app's log" + l.takeLast(8).joinToString("") { "\n  " + it.take(420) } }
            val standingBefore = PreviewMaker.standing()
            check(playing() == 0) { "${playing()} previews are counted before any was switched on" }
            scenario.onActivity { vm.changePreviews(true) }
            check((1..160).any { Thread.sleep(250); playing() > 0 }) { "no preview started; previews allowed: ${vm.previewsActive}; on screen: ${onScreen()}" }
            Thread.sleep(1500)
            val before = playing()
            // A conversion asks for the decoders: by the time it may start, every preview has given its own back.
            val began = System.currentTimeMillis()
            entered = true
            kotlinx.coroutines.runBlocking { Codecs.enter() }
            val waited = System.currentTimeMillis() - began
            val during = (0 until 6).map { Thread.sleep(250); playing() }
            check(playing() == 0 && during.all { it == 0 }) { "previews played on while a conversion had the decoders: $during ($before before)" }
            Codecs.leave(); entered = false
            check((1..160).any { Thread.sleep(250); playing() > 0 }) { "the previews didn't start again after the conversion" }
            android.util.Log.i("RedGrabTest", "previews and conversions: $before previews played, none within $waited ms of a conversion asking, ${playing()} again afterwards")
            // A clip playing from its own file has its small copy ordered; it is made while the others play.
            val ids = mine.map { it.id }.toSet()
            check((1..720).any { Thread.sleep(250); lib.state.value.localPreviews.any { it in ids } }) { "no preview copy was made in three minutes; ${playing()} previews playing; copies: ${PreviewMaker.standing()} (before the test: $standingBefore); ${said()}" }
            val made = lib.state.value.localPreviews.filter { it in ids }
            val copy = lib.previewFile(made.first())
            val size = Smaller.probe(app, Uri.fromFile(copy)) ?: error("the preview copy can't be read")
            check(minOf(size.width, size.height) <= PreviewMaker.SHORT_SIDE + 2 && copy.length() in 1_000..2_000_000) { "the preview copy is ${size.width}x${size.height}, ${copy.length()} bytes" }
            android.util.Log.i("RedGrabTest", "previews and conversions: ${made.size} preview cop${if (made.size == 1) "y" else "ies"} made, the first ${size.width}x${size.height} in ${copy.length() / 1024} KB; ${said()}")
        } finally {
            if (entered) Codecs.leave()
            scenario.onActivity { vm.changePreviews(false) }
            PreviewMaker.cancel()
            Thread.sleep(500)
            mine.forEach { runCatching { lib.dropPreview(it.id) } }
            files.forEach { it.delete() }
        }
    }

    /** A saved edit notes the file it was made from and its settings; one more edit of it still leads back to that file. */
    @Test fun anEditRemembersWhatItWasMadeFrom() = withApp { scenario, vm, mine ->
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        lib.prefs.folderUri = PrivateDocs.TREE; lib.prefs.folderLabel = "Inside the app"
        val clip = mine[0]
        val name = Quality.HD.fileName(clip.id)
        val video = File(PrivateDocs.dir(app), name)
        val copyId = "${clip.id}-edit-1"
        val stand = CloudStand()
        val connect = BackupJob.connect
        val listFile = File(app.cacheDir, "edits-list.zip")
        fun within(what: () -> String, ms: Long = 120_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what() }
        fun files() = stand.held.keys.filter { it.startsWith("RedGrab/files/") }.toSet()
        /** Opens [c] in the editor, picks [look] (one of the first, which are in view without a swipe) and presses [save]; done when the editor has closed. */
        fun edit(c: Clip, look: Look, vararg save: String) {
            scenario.onActivity { vm.editing = c }
            await("Edit clip")
            device.wait(Until.findObject(By.descStartsWith("Trim: ")), 60_000) ?: error("the editor didn't open; on screen: ${onScreen()}")
            for (t in listOf(look.label) + save) {
                val o = (0 until 12).firstNotNullOfOrNull {
                    device.findObjects(By.text(t).enabled(true)).lastOrNull() ?: run { device.swipe(device.displayWidth / 20, device.displayHeight * 3 / 4, device.displayWidth / 20, device.displayHeight / 2, 20); Thread.sleep(500); null }
                } ?: error("\"$t\" isn't there; on screen: ${onScreen()}")
                o.click(); device.waitForIdle(); Thread.sleep(500)
            }
            check((1..720).any { vm.editing == null || run { Thread.sleep(500); false } }) { "the edit wasn't saved; on screen: ${onScreen()}" }
        }
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("ramp.mp4").use { input -> video.outputStream().use { input.copyTo(it) } }
            lib.rescan()
            val bytes = video.length(); val md5 = ElgigantenCloud.md5(video.inputStream())
            lib.backupToCloud(stand.cloud(), "RedGrab backup 1 with files.zip", withFiles = true) {}
            val before = files()
            check("RedGrab/files/$name" in before) { "the original didn't go up: $before" }
            edit(clip, Look.Mono, "Save as copy")
            val copy = lib.state.value.clips.firstOrNull { it.id == copyId } ?: error("no copy was saved")
            val file = File(PrivateDocs.dir(app), copy.copyFile!!)
            val r = lib.recipeOf(copy.copyFile!!, file.length()) ?: error("the copy doesn't say how it was made")
            check(r.clip == clip.id && r.file == name && r.bytes == bytes && r.md5 == md5 && r.steps.map { it.adjust.look } == listOf(Look.Mono)) { "the copy says $r" }
            check(lib.recipeOf(name, bytes) == null) { "the original is taken for an edit" }

            // The copy edited in its turn, in its own place: both edits, from the original.
            edit(copy, Look.Noir, "Overwrite this copy", "Overwrite")
            val again = lib.recipeOf(copy.copyFile!!, file.length()) ?: error("the copy edited again doesn't say how it was made")
            check(again.md5 == md5 && again.clip == clip.id && again.steps.map { it.adjust.look } == listOf(Look.Mono, Look.Noir)) { "edited again, the copy says $again" }

            // The original replaced: what it was is noted.
            edit(clip, Look.Mono, "Overwrite original", "Overwrite")
            val own = lib.recipeOf(name, video.length()) ?: error("the replaced original doesn't say what it was")
            check(own.md5 == md5 && own.bytes == bytes && own.steps.single().adjust.look == Look.Mono) { "the replaced original says $own" }

            // Backed up: neither edit goes up as a file, both are named with the original they are remade from.
            val up = lib.backupToCloud(stand.cloud(), "RedGrab backup 2 with files.zip", withFiles = true) {}
            check(up.failed.isEmpty() && up.sent == 0 && files() == before) { "edits went up as files: $up, ${files() - before}" }
            listFile.writeBytes(stand.held["RedGrab/RedGrab backup 2 with files.zip"] ?: error("no list"))
            check(cloudFilesOf(listFile.inputStream()).filter { it.md5 == md5 }.map { it.path }.toSet() == setOf(name, copy.copyFile)) { "the list doesn't name both edits" }
            // Lost and restored: both are made again from the original, and still know how.
            lib.delete(emptyList(), listOf(copyId), hide = false); video.delete(); lib.rescan()
            val back = lib.restoreBackup({ listFile.inputStream() }, setOf(Backup.Part.Clips), BackupJob.source(app, stand.cloud()) {}) {}
            check(back.failed.isEmpty() && back.files == 2 && video.length() > 1000 && file.length() > 1000) { "the edits weren't remade: $back" }
            val lengths = listOf(video, file).map { Smaller.probe(app, Uri.fromFile(it))?.seconds ?: 0.0 }
            check(lengths.all { it in 5.5..6.5 }) { "remade edits last $lengths s" }
            check(lib.recipeOf(name, video.length())?.steps == own.steps && lib.recipeOf(copy.copyFile!!, file.length())?.steps == again.steps) { "remade edits lost their settings" }
            check(lib.state.value.clips.any { it.id == copyId }) { "the copy isn't listed again" }

            // Back to the original: the edit in its place becomes a copy.
            BackupJob.connect = { _, folder -> stand.cloud(folder) }
            lib.prefs.cloudRefresh = "R"; lib.prefs.cloudUser = "u1"
            fun original(c: Clip) { scenario.onActivity { vm.getOriginal(c) }; within({ "getting the original doesn't end" }) { vm.gettingOriginal == null } }
            val now = lib.state.value.clips.first { it.id == clip.id }
            check(lib.originalOf(now)?.inPlace == true) { "no original is offered: ${lib.originalOf(now)}" }
            original(now)
            check(video.length() == bytes && ElgigantenCloud.md5(video.inputStream()) == md5 && lib.recipeOf(name, bytes) == null) { "the original isn't back: ${video.length()} bytes" }
            val kept = lib.state.value.clips.firstOrNull { it.id == "${clip.id}-edit-2" } ?: error("the edit wasn't kept as a copy")
            check(lib.recipeOf(kept.copyFile!!, File(PrivateDocs.dir(app), kept.copyFile!!).length())?.steps == own.steps) { "the kept edit lost its settings" }
            check(lib.originalOf(copy) == null) { "an original that is on the phone is offered" }

            // Only the edits left, the original deleted and hidden: it comes back and is listed again.
            lib.delete(listOf(clip.id), emptyList(), hide = true)
            check(!video.exists() && lib.originalOf(copy)?.inPlace == false) { "no original is offered for a copy: ${lib.originalOf(copy)}" }
            original(copy)
            check(ElgigantenCloud.md5(video.inputStream()) == md5 && lib.state.value.clips.any { it.id == clip.id } && clip.id in lib.state.value.saved) { "the deleted original isn't back" }

            // Wanted as files after all: both go up.
            lib.prefs.uploadEdits = true
            val asFiles = lib.backupToCloud(stand.cloud(), "RedGrab backup 3 with files.zip", withFiles = true) {}
            check(asFiles.sent == 2 && (files() - before).size == 2) { "the edits didn't go up as files: $asFiles, ${files() - before}" }

            // With a password: the same from encrypted copies.
            lib.prefs.uploadEdits = false
            lib.prefs.setCloudKeys(CloudCrypt.keys("correct horse"))
            val sealed = lib.backupToCloud(BackupJob.cloud(lib.prefs), "", withFiles = true) {}
            check(sealed.failed.isEmpty() && sealed.sent < sealed.files) { "encrypted, the edits went up as files: $sealed" }
            listFile.outputStream().use { o -> BackupJob.cloud(lib.prefs).let { c -> c.download(c.list().first().name, o) {} } }
            lib.delete(listOf(clip.id), listOf(copyId), hide = true); lib.rescan()
            check(!video.exists() && !file.exists()) { "the files are still there" }
            val opened = lib.restoreBackup({ listFile.inputStream() }, setOf(Backup.Part.Clips), BackupJob.source(app, BackupJob.cloud(lib.prefs)) {}) {}
            check(opened.failed.isEmpty() && ElgigantenCloud.md5(video.inputStream()) == md5 && file.length() > 1000) { "not all came back from the encrypted copies: $opened" }
            lib.delete(listOf(clip.id), emptyList(), hide = true)
            original(copy)
            check(ElgigantenCloud.md5(video.inputStream()) == md5) { "the original isn't back from its encrypted copy" }
            Log.i("RedGrabTest", "edits: remade ${lengths.joinToString()} s, ${video.length()} bytes back, then ${asFiles.sent} as files")
        } finally {
            scenario.onActivity { vm.closeEditor() }
            BackupJob.connect = connect
            forgetPassword()
            lib.prefs.cloudRefresh = null; lib.prefs.cloudUser = null; lib.prefs.uploadEdits = false
            listFile.delete()
            lib.delete(emptyList(), lib.copiesOf(listOf(clip.id)).map { it.id }, hide = false)
            lib.unhide(listOf(clip.id))
            video.delete()
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
            lib.rescan()
        }
    }

    /**
     * The editor's trim strip. The picture follows the end that is dragged and the play position between the ends, a
     * handle that is held moves finely, and the arrows move an end by one picture of the video. Run on a video whose
     * brightness tells the time (assets/ramp.mp4: six seconds from black to white, thirty pictures a second, made with
     * ffmpeg), so what is on screen can be checked against where the handle is.
     */
    @Test fun theTrimStripShowsWhatIsCut() = withApp { scenario, vm, mine ->
        val lib = app.library
        lib.prefs.folderUri = PrivateDocs.TREE
        lib.prefs.folderLabel = "Inside the app"
        val video = File(PrivateDocs.dir(app), Quality.HD.fileName(mine[0].id))
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("ramp.mp4").use { input -> video.outputStream().use { input.copyTo(it) } }
            scenario.onActivity { vm.editing = mine[0] }
            await("Edit clip")
            fun strip() = device.wait(Until.findObject(By.descStartsWith("Trim: ")), 60_000) ?: error("no trim strip on screen")
            fun ms(t: String) = t.trim().let { val (m, rest) = it.split(":"); val (sec, c) = rest.split("."); m.toInt() * 60_000 + sec.toInt() * 1000 + c.toInt() * 10 }
            fun ends() = strip().contentDescription.removePrefix("Trim: ").split(" to ").let { ms(it[0]) to ms(it[1]) }
            // The clip's length is known once the player has it: the strip then spans all six seconds.
            val began = System.currentTimeMillis()
            while (ends().second < 5_900) { check(System.currentTimeMillis() - began < 90_000) { "the editor never got the clip's length: ${ends()}" }; Thread.sleep(500) }
            check(ends().first == 0) { "the trim doesn't start at the beginning: ${ends()}" }
            // Paused, so the picture stays where an end puts it.
            val frame = device.wait(Until.findObject(By.descStartsWith("Crop frame")), 60_000) ?: error("no picture in the editor")
            val picture = frame.visibleBounds
            /** How bright the picture is right now, 0 to 255, away from its middle (where the play sign is) and its corners (the crop marks). */
            fun level(): Int {
                val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: error("no screenshot")
                val cx = picture.left + picture.width() / 4; val cy = picture.top + picture.height() / 3
                var sum = 0
                for (y in cy - 4..cy + 4) for (x in cx - 4..cx + 4) sum += (bmp.getPixel(x, y) shr 8) and 0xff
                return sum / 81
            }
            /**
             * The same, once the picture has had time to follow what was done. With [want] it is read on for a while when
             * it isn't there yet, and the log says whether it came late or not at all: this test has failed on a picture
             * that stayed as it was, and that tells a slow emulator from a player that has stopped showing what it is put on.
             */
            fun brightness(what: String = "", want: IntRange? = null): Int {
                device.waitForIdle(); Thread.sleep(2500)
                var v = level()
                if (want != null && v !in want) {
                    val began = System.currentTimeMillis()
                    while (v !in want && System.currentTimeMillis() - began < 12_000) { Thread.sleep(500); v = level() }
                    android.util.Log.i("RedGrabTest", "trim strip: the picture for $what " +
                        (if (v in want) "came late, ${(2500 + System.currentTimeMillis() - began) / 100 / 10.0} s after the touch" else "didn't come in 14 s") + ": brightness $v, wanted $want")
                }
                return v
            }
            // A tap on the picture pauses it: it then stays as bright as it is. (Read off the screen: while it plays, this
            // video gets brighter all the time, and starts again from black.)
            frame.click()
            Thread.sleep(1500)
            val still = (0 until 4).map { Thread.sleep(600); level() }
            check(still.max() - still.min() <= 4) { "a tap on the picture didn't pause it: its brightness went on changing, $still" }
            val b = strip().visibleBounds
            val pad = (16 * app.resources.displayMetrics.density).toInt()   // a handle's width; the pictures lie between the two
            val y = b.centerY()
            fun x(part: Float) = b.left + pad + ((b.width() - 2 * pad) * part).toInt()

            // The end, dragged to three quarters: the picture is the one from there, a bright one.
            device.swipe(b.right - pad / 2, y, x(0.75f) + pad / 2, y, 30)
            val (_, end) = ends()
            check(end in 4_200..4_800) { "the end was dragged to 4.5 s and is at $end ms" }
            val atEnd = brightness("the end at 4.5 s", 140..235)
            shot("v13-editor-trim-end")
            // The start, dragged to a quarter: the picture is the one from there, a dark one.
            device.swipe(b.left + pad / 2, y, x(0.25f) - pad / 2, y, 30)
            val (start, endAfter) = ends()
            check(start in 1_200..1_800 && endAfter == end) { "the start was dragged to 1.5 s: now $start to $endAfter ms" }
            val atStart = brightness("the start at 1.5 s", 20..120)
            // A touch between the ends puts the play position, and the picture, there.
            device.click(x(0.5f), y)
            val between = brightness("the touch at 3 s", 100..160)
            check(ends() == start to end) { "a touch between the ends moved one of them: ${ends()}" }
            if (!(atStart + 40 < between && between + 40 < atEnd)) {
                // For the log, before this fails: what the player still does. An arrow puts the picture somewhere without a
                // drag; a tap plays, and this video then gets brighter all the time.
                val arrow = runCatching { device.findObject(By.desc("End one frame back"))?.click(); brightness() }.getOrNull()
                val played = runCatching { frame.click(); (0 until 5).map { Thread.sleep(700); level() } }.getOrNull()
                runCatching { frame.click() }
                val said = runCatching {
                    device.executeShellCommand("logcat -d -t 4000").lineSequence()
                        .filter { l -> listOf("ExoPlayer", "MediaCodec", "CCodec", "Codec2", "VideoFrame", "goldfish").any { it in l } && (" W " in l || " E " in l) }
                        // From the player's own error on, when there is one: what comes after it is its consequences.
                        .toList().let { all -> all.indexOfFirst { "Playback error" in it }.let { i -> if (i >= 0) all.drop(i).take(40) else all.takeLast(25) } }.map { it.take(220) }
                }.getOrDefault(emptyList())
                android.util.Log.i("RedGrabTest", "trim strip, picture not following: after an arrow $arrow; then playing $played; ${said.size} warning(s) from the player and the decoders follow")
                said.forEach { android.util.Log.i("RedGrabTest", "trim strip: $it") }
            }
            check(atStart + 40 < between && between + 40 < atEnd) { "the picture doesn't follow what is dragged: $atStart at the start, $between between, $atEnd at the end" }
            check(atStart in 20..120 && atEnd in 140..235) { "the pictures aren't the ones at 1.5 s and 4.5 s: brightness $atStart and $atEnd" }

            // The arrows: one picture of the video at a time (a thirtieth of a second here), and the picture goes along.
            (device.findObject(By.desc("End one frame back")) ?: error("no arrow for the end")).click()
            device.waitForIdle()
            val stepped = ends().second
            check(end - stepped in 10..70) { "one picture back took the end from $end to $stepped ms" }
            (device.findObject(By.desc("Start one frame on")) ?: error("no arrow for the start")).click()
            device.waitForIdle()
            val steppedStart = ends().first
            check(steppedStart - start in 10..70) { "one picture on took the start from $start to $steppedStart ms" }

            // A handle that is held before it is moved goes finely: the same finger travel moves it far less than before.
            val from = android.graphics.Point(x(steppedStart / 6000f) - pad / 2, y)
            val travel = (b.width() - 2 * pad) / 4   // a quarter of the strip: a second and a half when not held
            device.swipe(arrayOf(from, from, android.graphics.Point(from.x + travel, y)), 140)
            val fine = ends().first
            check(fine - steppedStart in 100..900) { "held and moved a quarter of the strip, the start went from $steppedStart to $fine ms" }
            shot("v13-editor-trim")

            // The player made to stop with an error, as Media3's effects now and then do on a seek: it starts again by itself,
            // stays paused, and the picture goes on following. The same with a look on, which is what turns the effects on.
            val failed = java.util.concurrent.CopyOnWriteArrayList<String>()
            fun <T> player(block: (androidx.media3.exoplayer.ExoPlayer) -> T): T {
                var out: Result<T>? = null
                scenario.onActivity { a ->
                    fun find(v: android.view.View): androidx.media3.ui.PlayerView? = v as? androidx.media3.ui.PlayerView
                        ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
                    out = runCatching { block((find(a.window.decorView)?.player ?: error("no player on screen")) as androidx.media3.exoplayer.ExoPlayer) }
                }
                return out!!.getOrThrow()
            }
            player { it.addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlayerError(e: androidx.media3.common.PlaybackException) { failed += generateSequence<Throwable>(e) { it.cause }.last().javaClass.simpleName }
            }) }
            fun failAndRecover(how: String) {
                val before = failed.size
                player { it.createMessage { _, _ -> throw IllegalStateException("made to fail by the test") }.send() }
                val since = System.currentTimeMillis()
                while (failed.size == before || player { it.playerError != null || it.playbackState != androidx.media3.common.Player.STATE_READY }) {
                    check(System.currentTimeMillis() - since < 30_000) { "$how: the player didn't come back after an error (${failed.size - before} seen, state ${player { it.playbackState }})" }
                    Thread.sleep(250)
                }
                check(!player { it.playWhenReady }) { "$how: a paused player plays after an error" }
            }
            failAndRecover("plain")
            device.click(x(0.62f), y)
            val afterError = brightness("the touch at 3.7 s, after an error", 135..185)
            check(afterError in 135..185) { "after an error the picture doesn't follow a touch: brightness $afterError" }

            for (i in 0 until 6) {
                if (device.hasObject(By.text("B&W"))) break
                device.swipe(device.displayWidth / 2, device.displayHeight * 85 / 100, device.displayWidth / 2, device.displayHeight * 65 / 100, 30)
                device.waitForIdle()
            }
            (device.findObject(By.text("B&W")) ?: error("no look to choose; on screen: ${onScreen()}")).click()
            Thread.sleep(2000)
            player { it.seekTo(1_000) }
            val looked = brightness("1 s with a look", 15..75)
            check(looked in 15..75) { "with a look the picture doesn't follow: brightness $looked at 1 s" }
            failAndRecover("with a look")
            player { it.seekTo(3_700) }
            val lookedAfter = brightness("3.7 s with a look, after an error", 135..185)
            check(lookedAfter in 135..185) { "with a look, after an error, the picture doesn't follow: brightness $lookedAfter" }
            android.util.Log.i("RedGrabTest", "editor: the player came back after ${failed.size} error(s) $failed; brightness $afterError, then with a look $looked and $lookedAfter")
        } finally {
            scenario.onActivity { vm.closeEditor() }
            video.delete()
        }
    }

    /**
     * A phone with no room left stops the download run instead of failing clip after clip: the clip is asked for once, isn't
     * marked failed and stays queued, and "Resume" saves it once there is room. (The site is a stand-in, and "no room" is
     * the error Android gives for it, raised here by the stand-in: a phone that really is full was not tried.)
     */
    @Test fun aFullPhonePausesTheDownloadsAndKeepsTheQueue() = withApp { _, _, _ ->
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        val clip = sample(41, "kept", setOf("Discover"))
        val file = File(PrivateDocs.dir(app), Quality.HD.fileName(clip.id))
        val video = InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { it.readBytes() }
        val full = java.util.concurrent.atomic.AtomicBoolean(true)
        val asked = java.util.concurrent.atomic.AtomicInteger()
        try {
            lib.prefs.folderUri = PrivateDocs.TREE
            lib.prefs.downloadFullSaid = false
            lib.addExtra(clip)
            DownloadWorker.clear(app)
            DownloadWorker.clientForTests = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                asked.incrementAndGet()
                if (full.get()) throw java.io.IOException("write failed: ENOSPC (No space left on device)")
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                    .header("Content-Length", video.size.toString()).body(okhttp3.ResponseBody.create(null, video)).build()
            }.build()
            DownloadWorker.start(app, listOf(clip.id))
            check((1..240).any { Thread.sleep(250); lib.download.value.let { it.problem && !it.running } }) { "the run didn't stop: ${lib.download.value.copy(currentId = null)}" }
            val stopped = lib.download.value
            check(stopped.left == 1 && stopped.failed == 0 && stopped.message.startsWith("Storage is full")) { "stopped with ${stopped.left} left, ${stopped.failed} failed: ${stopped.message}" }
            check(lib.readQueue() == listOf("${clip.id} HD")) { "${lib.readQueue().size} entries are queued" }
            check(clip.id !in lib.state.value.failures && clip.id !in lib.state.value.saved) { "the clip counts as failed or saved" }
            check(asked.get() == 1) { "the file was asked for ${asked.get()} times" }
            check(lib.prefs.downloadFullSaid) { "the notice wasn't noted as said" }
            // On screen: what happened, and the way on.
            check(device.wait(Until.hasObject(By.textStartsWith("Storage is full")), 20_000)) { "the list doesn't say the storage is full; on screen: ${onScreen()}" }
            check(device.hasObject(By.text("Resume"))) { "no \"Resume\"; on screen: ${onScreen()}" }
            shot("v13-storage-full")
            // Still no room: "Resume" ends the same way, and nothing is lost.
            device.findObject(By.text("Resume")).click()
            check((1..240).any { Thread.sleep(250); asked.get() == 2 && lib.download.value.let { it.problem && !it.running } }) { "the second run didn't stop: ${lib.download.value.copy(currentId = null)}" }
            check(lib.readQueue() == listOf("${clip.id} HD") && clip.id !in lib.state.value.failures) { "after a second full run ${lib.readQueue().size} entries are queued" }
            // Room again.
            full.set(false)
            check(device.wait(Until.hasObject(By.text("Resume")), 20_000)) { "no \"Resume\" after the second run; on screen: ${onScreen()}" }
            device.findObject(By.text("Resume")).click()
            check((1..480).any { Thread.sleep(250); clip.id in lib.state.value.saved && !lib.download.value.running }) { "the clip wasn't saved: ${lib.download.value.copy(currentId = null)}" }
            check(file.length() == video.size.toLong()) { "the file has ${file.length()} of ${video.size} bytes" }
            check(lib.readQueue().isEmpty() && !lib.download.value.problem) { "${lib.readQueue().size} entries left after saving: ${lib.download.value.message}" }
            check(!lib.prefs.downloadFullSaid) { "a later full phone wouldn't be said" }
            Log.i("RedGrabTest", "full phone: the run stopped twice with its 1 clip kept and not failed (asked for once each time); Resume saved it (${file.length()} B)")
        } finally {
            DownloadWorker.clientForTests = null
            DownloadWorker.clear(app)
            runCatching { lib.delete(listOf(clip.id), emptyList(), hide = false) }
            file.delete()
            lib.prefs.downloadFullSaid = false
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
        }
    }

    /**
     * A clip that was asked for and waits in the queue says so online, on its tile and on its Save button, also after
     * the app was left and come back to. "Resume" from there saves it, and only once, even where the queue has it twice.
     */
    @Test fun aQueuedClipSaysSoAfterTheAppWasLeft() = withApp { scenario, vm, _ ->
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        val ids = listOf("quone", "qutwo")
        fun gif(id: String) = """{"id":"$id","urls":{"hd":"https://example.invalid/$id.mp4"},"width":1080,"height":1920,"duration":9,"userName":"queuer","tags":["sunset"],"createDate":1760000000}"""
        redGifs = { req -> if ("/users/queuer/search" in req.url.encodedPath) 200 to """{"gifs":[${ids.joinToString(",") { gif(it) }}],"pages":1}""" else 200 to "{}" }
        val video = InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { it.readBytes() }
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val file = File(PrivateDocs.dir(app), Quality.HD.fileName(ids[0]))
        try {
            lib.prefs.folderUri = PrivateDocs.TREE
            DownloadWorker.clear(app)
            lib.prefs.downloadSaved = 0
            DownloadWorker.clientForTests = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                asked.incrementAndGet()
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                    .header("Content-Length", video.size.toString()).body(okhttp3.ResponseBody.create(null, video)).build()
            }.build()
            scenario.onActivity { vm.pageCache.clear(); vm.openCreator(Creators.Creator(OnlineSource.RedGifs, "queuer")) }
            tab("Online")
            check((1..120).any { Thread.sleep(250); vm.discover.items.map { it.id } == ids }) { "the profile's list didn't load: ${vm.discover.items.size} clips, ${vm.discover.error}" }
            val clip = vm.discover.items[0]
            check(vm.queued.value.isEmpty()) { "${vm.queued.value.size} clips count as queued before any was asked for" }
            // What a run that stopped leaves behind, as the app finds it when it is opened again: the clip in the stored queue
            // (twice, as an older version could leave it), and no run working.
            lib.addExtra(clip)
            lib.setQueue(listOf("${clip.id} HD", clip.id))
            lib.updateDownload { DownloadProgress(paused = true, left = 1, message = "1 clip(s) waiting from last time.") }
            check(vm.queued.value == setOf(clip.id)) { "${vm.queued.value.size} clips count as queued" }
            // The app is left and come back to.
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            Thread.sleep(1500)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            fresh()
            check(vm.queued.value == setOf(clip.id) && vm.discover.items.map { it.id } == ids) { "back in the app ${vm.queued.value.size} clips count as queued, ${vm.discover.items.size} are listed" }
            // The clock on the first tile is for the eye (a tile is one thing to the screen reader, named after its first mark).
            shot("v13-queued-tile")
            scenario.onActivity { vm.openOnlinePlayer(vm.discover.items, 0) }
            check(look(By.text("Queued")) != null) { "the clip's Save button doesn't say \"Queued\"; ${onScreen()}" }
            check(asked.get() == 0 && clip.id !in lib.state.value.saved) { "something was fetched before it was asked for: ${asked.get()}" }
            shot("v13-queued")
            // A tap says what it waits for, with the way on.
            device.findObject(By.text("Queued")).click()
            (look(By.text("Resume")) ?: error("no \"Resume\" after a tap on \"Queued\"; ${onScreen()}")).click()
            check((1..480).any { Thread.sleep(250); clip.id in lib.state.value.saved && !lib.download.value.running }) { "the clip wasn't saved: ${lib.download.value.copy(currentId = null)}" }
            check(asked.get() == 1) { "the file was asked for ${asked.get()} times" }
            check(file.length() == video.size.toLong()) { "the file has ${file.length()} of ${video.size} bytes" }
            check(lib.download.value.message.startsWith("Saved 1 clips")) { "the run says: ${lib.download.value.message}" }
            check(lib.readQueue().isEmpty() && vm.queued.value.isEmpty()) { "${lib.readQueue().size} entries left, ${vm.queued.value.size} count as queued" }
            check(!vm.saveWaits(clip.id, lib.download.value, lib.state.value, vm.queued.value)) { "a saved clip still counts as waiting" }
            // Asked for again: nothing is fetched a second time.
            DownloadWorker.start(app, listOf(clip.id))
            check((1..80).any { Thread.sleep(250); !lib.download.value.running && lib.readQueue().isEmpty() }) { "the second request didn't end: ${lib.download.value.copy(currentId = null)}" }
            check(asked.get() == 1) { "a saved clip was fetched again: ${asked.get()} requests" }
            Log.i("RedGrabTest", "queued: the clip said so on its tile and its button after the app was left; Resume saved it with ${asked.get()} request (${file.length()} B); asked for again, ${asked.get()} request")
        } finally {
            DownloadWorker.clientForTests = null
            DownloadWorker.clear(app)
            runCatching { scenario.onActivity { vm.closePlayer() } }
            runCatching { lib.delete(ids, emptyList(), hide = false) }
            file.delete()
            lib.prefs.downloadSaved = 0
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
        }
    }

    /**
     * What the library takes on the phone is said above the list and in Settings, measured from the files themselves; the
     * list is filtered and ordered by it. Asking the sites marks the clips that only the phone still has, which have a
     * filter of their own. (The sites are stand-ins here: whether the real ones answer this way is only seen on a phone.)
     */
    @Test fun theLibrarySaysWhatItTakesAndWhatOnlyThePhoneHas() = withApp { scenario, vm, mine ->
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        val small = File(PrivateDocs.dir(app), Quality.HD.fileName(mine[0].id))
        val large = File(PrivateDocs.dir(app), Quality.HD.fileName(mine[1].id))
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        fun shown() = visibleClips(vm.state.value, vm.filter, vm.query, vm.facet, vm.adv, vm.origin, vm.collection).map { it.id }
        try {
            lib.prefs.folderUri = PrivateDocs.TREE
            small.writeBytes(ByteArray(4_000) { 3 })
            large.outputStream().use { o -> val block = ByteArray(1_000_000) { 5 }; repeat(26) { o.write(block) } }
            lib.measure()
            val s = vm.state.value
            check(s.sizes[mine[0].id] == 4_000L && s.sizes[mine[1].id] == 26_000_000L) { "the files weren't measured: ${s.sizes.size} sizes, ${s.sizes[mine[0].id]} and ${s.sizes[mine[1].id]}" }
            check(s.bytes == 26_004_000L) { "the library takes ${s.bytes}" }
            // Above the list, beside the count.
            // (What the test remembers of the screen can be from before the size was there: a fresh look when it isn't found.)
            check(device.wait(Until.hasObject(By.textContains(Format.size(s.bytes))), 20_000) ||
                (1..80).any { Thread.sleep(500); fresh(); device.hasObject(By.textContains(Format.size(s.bytes))) }) { "the list's title doesn't say what the library takes (${Format.size(s.bytes)}); on screen: ${onScreen()}" }
            scenario.onActivity { vm.adv = vm.adv.copy(minBytes = 25_000_000) }
            await("Filters · 1")
            check(shown() == listOf(mine[1].id)) { "25 MB and more shows ${shown().size} clips" }
            scenario.onActivity { vm.adv = vm.adv.copy(minBytes = 0, sort = Sort.Largest) }
            check(shown().take(2) == listOf(mine[1].id, mine[0].id)) { "largest first begins with ${shown().take(2)}" }
            scenario.onActivity { vm.adv = vm.adv.copy(sort = Sort.Saved) }

            // The sites are asked: RedGifs no longer has the first clip, and has the others.
            redGifs = { req ->
                val id = req.url.encodedPath.substringAfterLast('/')
                asked += id
                if (id == mine[0].id) 404 to """{"error":{"code":"GifNotFound"}}"""
                else 200 to """{"gif":{"id":"$id","urls":{"hd":"https://example.invalid/$id.mp4"},"width":1080,"height":1920,"duration":9,"userName":"northlight","tags":["sunset"],"createDate":1760000000}}"""
            }
            StillOnline.clientForTests = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("no other site is asked in these tests") }.build()
            val saved = vm.state.value.let { st -> st.originals.count { it.id in st.saved } }
            StillOnline.start(app)
            check((1..240).any { Thread.sleep(250); StillOnline.progress.value.let { !it.running && it.total > 0 } }) { "asking the sites didn't finish: ${StillOnline.progress.value}" }
            val p = StillOnline.progress.value
            check(p.total == saved && p.done == saved && p.gone == 1 && p.message == null) { "asked about ${p.done} of ${p.total} ($saved saved), ${p.gone} gone, ${p.message}" }
            check(asked.size == saved && asked.distinct().size == saved) { "RedGifs was asked ${asked.size} times for $saved clips" }
            val after = vm.state.value
            check(after.online[mine[0].id] == false && after.online.count { it.value } == saved - 1 && after.removed == 1 && after.imported == 0) { "${after.online.size} answers kept, ${after.removed} removed, ${after.imported} imported" }
            scenario.onActivity { vm.adv = vm.adv.copy(reach = Reach.Here) }
            await("Filters · 1")
            check(shown() == listOf(mine[0].id)) { "\"Imported or removed\" shows ${shown().size} clips" }
            scenario.onActivity { vm.adv = vm.adv.copy(reach = Reach.Unknown) }
            check(shown().isEmpty()) { "after asking, ${shown().size} clips still count as not checked" }
            scenario.onActivity { vm.clearFilters() }
            // Asked again straight away, nothing is due: what was there is asked about after a week, what is gone never again.
            asked.clear()
            StillOnline.start(app)
            check((1..40).any { Thread.sleep(250); !StillOnline.progress.value.running }) { "the second run didn't end" }
            check(asked.isEmpty() && StillOnline.progress.value.total == 0) { "a second run asked about ${asked.size} clips again" }
            // The answers are in the database: they are there after the app has been closed.
            check(lib.onlineChecks().size == saved) { "${lib.onlineChecks().size} answers in the database" }

            // Settings says both, and has the row for comparing formats.
            tab("Settings"); await("Accounts")
            scenario.onActivity { vm.settingsQuery = "removed online" }
            await("Removed online")
            check(device.wait(Until.hasObject(By.textContains("1 removed")), 20_000)) { "Settings doesn't count the clip its site no longer has; on screen: ${onScreen()}" }
            check(device.hasObject(By.textContains(Format.size(after.bytes)))) { "Settings doesn't say what the library takes; on screen: ${onScreen()}" }
            check(device.hasObject(By.text("Compare formats"))) { "no row for comparing formats; on screen: ${onScreen()}" }
            shot("v13-settings-library")
            Log.i("RedGrabTest", "library size: 2 files measured; sites asked about $saved clips, 1 gone, none asked twice")
        } finally {
            StillOnline.clientForTests = null
            small.delete(); large.delete()
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
            lib.store.deleteOnlineChecks(lib.onlineChecks().keys.toList())
            lib._state.value = lib._state.value.copy(online = emptyMap(), sizes = emptyMap())
            scenario.onActivity { vm.settingsQuery = ""; vm.clearFilters() }
        }
    }

    /**
     * A niche's list says which niche it is and whether you follow it in its top bar, and is followed from there.
     * In the clip view the niche of the list and the clip's own niches each have a plus or a tick on them, those not followed first.
     * RedGifs is told each time, and what "Following" is made from (the list of followed niches) changes with it.
     */
    @Test fun aNicheIsFollowedFromItsListAndFromAClip() = withApp { scenario, vm, mine ->
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        redGifs = { req -> asked += "${req.method} ${req.url.encodedPath}"; 200 to "{}" }
        fun told(method: String, niche: String) = asked.any { it.startsWith("$method ") && it.endsWith("/niches/$niche/subscription") }
        val here = NicheInfo("sun-seekers", "Sun Seekers", null, 20, 6)
        app.library.learnNiches(mapOf(here.id to here.name, "night-owls" to "Night Owls"))
        val before = vm.discover
        try {
            val clips = feed(mine).mapIndexed { i, c -> if (i == 0) playable(c).copy(nicheIds = listOf("night-owls"), niches = listOf("Night Owls")) else c }
            scenario.onActivity {
                vm.discover = vm.discover.copy(feed = Feed.Niche(here.id, here.name), niches = emptyList(), nichesLoaded = true)
                vm.showOnline(clips)
            }
            tab("Online")
            check(device.wait(Until.hasObject(By.desc("Follow Sun Seekers")), 60_000)) { "no button to follow the niche in the top bar of its list; ${onScreen()}" }
            check(device.hasObject(By.textStartsWith("◆ Sun Seekers")) && !device.hasObject(By.textContains("· Following"))) { "the list doesn't name its niche, or says it is followed; ${onScreen()}" }
            device.findObject(By.desc("Follow Sun Seekers")).click()
            check(device.wait(Until.hasObject(By.desc("Unfollow Sun Seekers")), 30_000)) { "the button didn't change after following; asked: $asked; ${onScreen()}" }
            check(told("POST", "sun-seekers") && vm.follows(here.id)) { "RedGifs wasn't told, or the niche isn't among the followed ones: $asked" }
            check(device.wait(Until.hasObject(By.textContains("· Following")), 20_000)) { "the top bar doesn't say the niche is followed; ${onScreen()}" }
            shot("v13-niche-list")

            // The clip view: the clip's own niche first (not followed), then the list's (followed).
            scenario.onActivity { vm.openOnlinePlayer(clips, 0) }
            check(device.wait(Until.hasObject(By.desc("Unfollow Sun Seekers")), 60_000)) { "the clip view doesn't name the niche of the list it was opened from; ${onScreen()}" }
            await("Night Owls")
            /** A niche's name in the clip view: the lowest on screen. (The list behind the clip names its niche too, with a button of its own.) */
            fun chip(niche: String) = device.findObjects(By.text(niche)).maxByOrNull { it.visibleBounds.top }?.visibleBounds
            check(chip("Night Owls")!!.left < chip("Sun Seekers")!!.left && kotlin.math.abs(chip("Sun Seekers")!!.centerY() - chip("Night Owls")!!.centerY()) < 12) { "the niche that isn't followed isn't first; ${onScreen()}" }
            /** The mark on a niche in the clip view, to the right of its name: [word] says what a tap on it does. */
            fun on(niche: String, word: String): androidx.test.uiautomator.UiObject2? {
                val name = chip(niche) ?: return null
                return device.findObjects(By.desc("$word $niche")).firstOrNull { kotlin.math.abs(it.visibleBounds.centerY() - name.centerY()) < 12 && it.visibleBounds.left >= name.right - 4 }
            }
            check(on("Sun Seekers", "Unfollow") != null && on("Night Owls", "Follow") != null) { "the niches don't say whether they are followed; ${onScreen()}" }
            shot("v13-clip-niches")
            on("Night Owls", "Follow")!!.click()
            check((1..80).any { Thread.sleep(250); vm.follows("night-owls") } && told("POST", "night-owls")) { "following from the clip view did nothing: $asked" }
            check((1..40).any { Thread.sleep(250); on("Night Owls", "Unfollow") != null }) { "the niche doesn't show that it is followed; ${onScreen()}" }
            // And off again from the clip, for the list's niche.
            check(chip("Night Owls")!!.left < chip("Sun Seekers")!!.left) { "it moved away once it was followed; ${onScreen()}" }
            (on("Sun Seekers", "Unfollow") ?: error("no way to unfollow on the list's niche; ${onScreen()}")).click()
            check((1..80).any { Thread.sleep(250); !vm.follows(here.id) } && told("DELETE", "sun-seekers")) { "unfollowing from the clip view did nothing: $asked" }
            check((1..40).any { Thread.sleep(250); on("Sun Seekers", "Follow") != null }) { "the niche doesn't show that it isn't followed any more; ${onScreen()}" }
            check(vm.discover.niches.map { it.id } == listOf("night-owls")) { "the followed niches are ${vm.discover.niches.size}, not the one that is left" }
            android.util.Log.i("RedGrabTest", "niche follow: ${asked.size} requests to the stand-in, ${asked.count { it.startsWith("POST") }} to follow and ${asked.count { it.startsWith("DELETE") }} to unfollow")
        } finally {
            scenario.onActivity { vm.closePlayer(); vm.discover = before }
        }
    }

    /**
     * A RedGifs video saved from Online is asked about first: to the phone, or on RedGifs only. The latter puts it into a
     * RedGifs collection and the library, with no file and nothing queued. A saved clip's file leaves the phone only
     * after RedGifs has said it still has the clip. A clip that is kept online only and is then removed there keeps
     * what the play cache has of it as its saved file, if that is all of it.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun clipsAreKeptOnlineOnlyAndAFileLeavesThePhoneOnlyWhileTheSiteHasTheClip() = withApp { scenario, vm, mine ->
        val lib = app.library
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val removed = java.util.concurrent.CopyOnWriteArraySet<String>()
        fun gif(id: String) = """{"gif":{"id":"$id","urls":{"hd":"https://example.invalid/$id.mp4"},"width":1080,"height":1920,"duration":9,"userName":"northlight","tags":["sunset"],"createDate":1760000000}}"""
        redGifs = { req ->
            asked += "${req.method} ${req.url.encodedPath}"
            val id = req.url.encodedPath.substringAfterLast('/')
            if (req.method != "GET") 200 to "{}" else if (id in removed) 404 to """{"error":{"code":"GifNotFound"}}""" else 200 to gif(id)
        }
        StillOnline.clientForTests = okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("no other site is asked in these tests") }.build()
        val col = RgCollection("rgcol9", "Evenings")
        val collectionsBefore = vm.state.value.collections
        lib.addCollection(col)
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        lib.prefs.folderUri = PrivateDocs.TREE
        val stays = File(PrivateDocs.dir(app), Quality.HD.fileName(mine[0].id)).apply { writeBytes(ByteArray(4_000) { 3 }) }
        val leaves = File(PrivateDocs.dir(app), Quality.HD.fileName(mine[1].id)).apply { writeBytes(ByteArray(9_000) { 5 }) }
        val found = sample(41, "found", emptySet())
        val cache = app.streamCache
        fun state() = vm.state.value
        fun kept(filter: Filter) = visibleClips(state(), filter, "", null).map { it.id }
        fun watch(id: String, file: File, bytes: Long = Long.MAX_VALUE) {
            val source = androidx.media3.datasource.cache.CacheDataSource(cache.cache, androidx.media3.datasource.FileDataSource())
            source.open(androidx.media3.datasource.DataSpec.Builder().setUri(Uri.fromFile(file)).setKey(StreamCache.key(id, Quality.HD)).build())
            val buf = ByteArray(16 * 1024)
            var left = bytes
            while (left > 0) { val n = source.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) break; left -= n }
            source.close()
        }
        try {
            lib.measure()
            // Only a RedGifs video is asked about: a picture, and a clip of another site, are saved to the phone as before.
            check(vm.staysOnline(found)) { "a RedGifs video can't be kept online: signed in ${vm.signedIn}" }
            check(!vm.staysOnline(found.copy(id = "pic1", hd = "https://example.invalid/pic1.jpg", sd = null)) &&
                !vm.staysOnline(found.copy(id = "${OnlineSource.FikFap.prefix}77"))) { "a picture or another site's clip would be asked about" }

            // "Cancel" leaves everything as it was.
            scenario.onActivity { vm.saveOnline(found) }
            await("On RedGifs only")
            tab("Cancel")
            check(vm.saveChoice == null && vm.collecting == null && vm.saveRequested.isEmpty() && found.id !in state().clips.map { it.id }) { "Cancel saved, or left the question up" }

            // "Remember this choice": the answer is kept and the question stays away. Without the tick nothing is kept.
            // The words and the row or chip that carries the tick are two things on screen: the state is read from the one around the words.
            fun box(label: String) = device.findObject(By.text(label)) ?: error("no \"$label\"; on screen: ${onScreen()}")
            fun on(label: String) = box(label).let { w -> listOfNotNull(w, w.parent).any { it.isChecked || it.isSelected } }
            check(vm.saveWhere == SaveWhere.ASK) { "an answer is remembered before one was given: ${vm.saveWhere}" }
            scenario.onActivity { vm.saveOnline(found) }
            await("Remember this choice")
            check(!on("Remember this choice")) { "the tick is set although nothing is remembered" }
            box("Remember this choice").click()
            check((1..20).any { Thread.sleep(250); on("Remember this choice") }) { "the tick didn't take; on screen: ${onScreen()}" }
            shot("v13-save-remember")
            device.findObject(By.text("On RedGifs only")).click()
            await("Keep on RedGifs in")
            check(vm.saveWhere == SaveWhere.ONLINE && lib.prefs.saveWhere == SaveWhere.ONLINE && vm.saveChoice == null) { "the answer wasn't remembered: ${vm.saveWhere}" }
            scenario.onActivity { vm.closeCollecting() }
            // Not asked again, one clip or several: straight to the RedGifs collections.
            scenario.onActivity { vm.saveOnline(found) }
            check((1..40).any { Thread.sleep(250); vm.collecting?.online == true } && vm.saveChoice == null) { "asked again although the answer was remembered" }
            scenario.onActivity { vm.closeCollecting(); vm.saveOnlineMany(listOf(found)) }
            check((1..40).any { Thread.sleep(250); vm.collecting?.online == true } && vm.saveChoice == null) { "several at once were asked about although the answer was remembered" }
            scenario.onActivity { vm.closeCollecting() }
            // "Phone" remembered: a save goes on as it always did (here to its collections, which this asks for), without the question.
            val modeBefore = vm.saveMode
            scenario.onActivity { vm.changeSaveWhere(SaveWhere.PHONE); vm.changeSaveMode(SaveMode.ASK); vm.saveOnline(found) }
            check((1..40).any { Thread.sleep(250); vm.collecting?.save == true } && vm.saveChoice == null && vm.collecting?.online == false) { "\"Phone\" was remembered and the question came all the same" }
            scenario.onActivity { vm.closeCollecting(); vm.changeSaveMode(modeBefore) }
            // Holding Save asks whatever is remembered: the tick is set, and taking it away asks every time again.
            scenario.onActivity { vm.saveOnline(found, ask = true) }
            await("Remember this choice")
            check(on("Remember this choice")) { "the tick doesn't show that an answer is remembered" }
            box("Remember this choice").click()
            check((1..20).any { Thread.sleep(250); !on("Remember this choice") }) { "the tick couldn't be taken away" }
            device.findObject(By.text("On RedGifs only")).click()
            await("Keep on RedGifs in")
            check(vm.saveWhere == SaveWhere.ASK && lib.prefs.saveWhere == SaveWhere.ASK) { "without the tick the answer stayed remembered: ${vm.saveWhere}" }
            scenario.onActivity { vm.closeCollecting() }
            check(found.id !in state().clips.map { it.id } && vm.saveRequested.isEmpty() && asked.none { it.startsWith("POST") }) { "one of the questions saved something: asked $asked" }

            // Asked first; "On RedGifs only" asks for a RedGifs collection and can't go on without one.
            scenario.onActivity { vm.saveOnline(found) }
            await("On RedGifs only")
            check(device.hasObject(By.text("Phone")) && vm.saveRequested.isEmpty() && found.id !in state().clips.map { it.id }) { "the save started before the answer; on screen: ${onScreen()}" }
            shot("v13-save-choice")
            device.findObject(By.text("On RedGifs only")).click()
            await("Keep on RedGifs in"); await("Evenings")
            check(!device.hasObject(By.text("On this phone"))) { "collections that are only on the phone are offered; on screen: ${onScreen()}" }
            device.findObject(By.text("Keep")).click()
            Thread.sleep(1_000)
            check(vm.collecting != null && asked.none { it.startsWith("POST") }) { "it went on with no collection picked: asked $asked" }
            shot("v13-keep-online-in")
            device.findObject(By.text("Evenings")).click()
            device.findObject(By.text("Keep")).click()
            check((1..80).any { Thread.sleep(250); "POST /v2/me/collections/rgcol9/gifs" in asked && found.id in state().keptOnline }) {
                "not kept online: asked $asked, listed ${found.id in state().clips.map { it.id }}, marked ${found.id in state().onlineOnly}"
            }
            Thread.sleep(1_500)
            val listed = state().clips.first { it.id == found.id }
            check(found.id !in state().saved && col.id in listed.colIds && lib.readQueue().isEmpty() && vm.saveRequested.isEmpty()) {
                "kept online: saved ${found.id in state().saved}, in the collection ${col.id in listed.colIds}, queued ${lib.readQueue().size}"
            }
            check(state().pending.none { it.id == found.id } && found.id !in lib.pendingWatched() && found.id in kept(Filter.Saved) && found.id !in kept(Filter.New) && kept(Filter.Online) == listOf(found.id)) {
                "kept online: waiting to be saved ${state().pending.any { it.id == found.id }}, under Kept ${found.id in kept(Filter.Saved)}, under Not saved ${found.id in kept(Filter.New)}, online only ${kept(Filter.Online).size}"
            }

            // Two liked clips with files, and one that is in no list of the account: RedGifs no longer has the first.
            removed += mine[0].id
            asked.clear()
            scenario.onActivity { vm.selection = setOf(mine[0].id, mine[1].id, mine[3].id); vm.offloadSelected() }
            await("Remove 2 from this phone?")
            check(device.hasObject(By.textContains("Frees ${Format.size(13_000)}"))) { "the question doesn't say what is freed; on screen: ${onScreen()}" }
            shot("v13-remove-from-phone")
            device.findObject(By.text("Remove")).click()
            check((1..240).any { Thread.sleep(250); KeepOnline.progress.value.let { !it.running && it.total == 2 && it.done == 2 } }) { "taking the files off didn't finish: ${KeepOnline.progress.value}" }
            val p = KeepOnline.progress.value
            check(p.removed == 1 && p.kept == 1 && p.freed == 9_000L && p.message == null) { "removed ${p.removed}, left ${p.kept}, freed ${p.freed}, ${p.message}" }
            check(!leaves.exists() && stays.exists()) { "the file RedGifs still has a clip for is there ${leaves.exists()}, the one it no longer has ${stays.exists()}" }
            val after = state()
            check(mine[1].id in after.keptOnline && mine[1].id !in after.saved && mine[0].id in after.saved && mine[0].id !in after.onlineOnly && after.online[mine[0].id] == false) {
                "after: second kept online ${mine[1].id in after.keptOnline}, still counted as saved ${mine[1].id in after.saved}, first saved ${mine[0].id in after.saved}, first known gone ${after.online[mine[0].id] == false}"
            }
            check(after.clips.first { it.id == mine[1].id }.liked && asked.all { it.startsWith("GET") } && asked.size == 2) { "the account was changed, or asked more than once a clip: $asked" }
            check(mine[1].id !in lib.pendingWatched() && after.pending.none { it.id == mine[1].id }) { "the clip whose file left is waiting to be saved again" }
            check(device.wait(Until.hasObject(By.textContains("Removed 1")), 20_000) && device.hasObject(By.textContains("1 left on this phone"))) { "the result isn't said; on screen: ${onScreen()}" }
            device.findObject(By.text("OK")).click()
            // The list keeps them, with a chip for the two that are online only.
            check(device.wait(Until.hasObject(By.textContains("On RedGifs only · 2")), 20_000) ||
                (1..40).any { Thread.sleep(500); fresh(); device.hasObject(By.textContains("On RedGifs only · 2")) }) { "no chip for the clips kept online only; on screen: ${onScreen()}" }
            shot("v13-online-only")

            // Watched to the end from the site, then removed there: the cached copy becomes the saved file.
            val video = File(app.cacheDir, "samples/sample.mp4").apply { parentFile!!.mkdirs() }
            InstrumentationRegistry.getInstrumentation().context.assets.open("sample.mp4").use { input -> video.outputStream().use { input.copyTo(it) } }
            watch(mine[1].id, video)
            check(cache.whole(StreamCache.key(mine[1].id, Quality.HD)) == video.length()) { "the play cache has ${cache.bytes} of ${video.length()} bytes" }
            // One that was only watched in part has nothing to keep.
            watch(found.id, video, bytes = video.length() / 3)
            removed += listOf(mine[1].id, found.id)
            val again = kotlinx.coroutines.runBlocking { vm.refreshClip(state().clips.first { it.id == mine[1].id }) }
            check(again == null && (1..40).any { Thread.sleep(250); mine[1].id in state().saved }) { "the removed clip wasn't kept from the cache: fresh copy ${again != null}, saved ${mine[1].id in state().saved}" }
            check(leaves.exists() && leaves.readBytes().contentEquals(video.readBytes()) && Quality.HD in state().qualities[mine[1].id].orEmpty() &&
                mine[1].id !in state().onlineOnly && state().online[mine[1].id] == false) {
                "kept from the cache: file ${leaves.exists()} of ${leaves.length()} bytes (the video has ${video.length()}), online only ${mine[1].id in state().onlineOnly}, known gone ${state().online[mine[1].id] == false}"
            }
            check(lib.goneOnline(found.id) == null && found.id !in state().saved && state().online[found.id] == false &&
                !File(PrivateDocs.dir(app), Quality.HD.fileName(found.id)).exists()) { "a clip watched in part was kept as a file" }

            // Settings: the cache's size and what is online only.
            tab("Settings"); await("Accounts")
            scenario.onActivity { vm.settingsQuery = "online cache" }
            await("Online cache"); await("1 GB")
            check(device.wait(Until.hasObject(By.textContains("used")), 20_000)) { "Settings doesn't say what the cache holds; on screen: ${onScreen()}" }
            shot("v13-settings-online-cache")
            scenario.onActivity { vm.changeStreamCache(300) }
            check((1..40).any { Thread.sleep(250); lib.prefs.streamCacheMb == 300 && vm.streamCacheMb == 300 }) { "the cache's size wasn't kept" }
            // Settings has the same choice as the tick: it shows what is remembered and changes it.
            scenario.onActivity { vm.settingsQuery = "save redgifs videos to" }
            await("Save RedGifs videos to"); await("Ask every time")
            check(on("Ask every time") && !on("Phone") && !on("On RedGifs only")) { "Settings doesn't show that it is asked every time; on screen: ${onScreen()}" }
            box("Phone").click()
            check((1..20).any { Thread.sleep(250); vm.saveWhere == SaveWhere.PHONE && lib.prefs.saveWhere == SaveWhere.PHONE && on("Phone") && !on("Ask every time") }) { "\"Phone\" in Settings wasn't kept: ${vm.saveWhere}" }
            shot("v13-settings-save-where")
            scenario.onActivity { vm.saveOnline(found) }
            Thread.sleep(1_000)
            check(vm.saveChoice == null) { "the question came although Settings says \"Phone\"" }
            scenario.onActivity { vm.closeCollecting() }
            box("Ask every time").click()
            check((1..20).any { Thread.sleep(250); vm.saveWhere == SaveWhere.ASK && on("Ask every time") }) { "\"Ask every time\" in Settings wasn't kept: ${vm.saveWhere}" }
            Log.i("RedGrabTest", "online only: asked before the save, not again once the answer was remembered, and Settings shows and changes the same; kept online in a RedGifs collection with nothing queued; of 2 files 1 left the phone and the one " +
                "RedGifs no longer has stayed; a removed clip kept its cached copy (${video.length() / 1024} KB) as its file, a half-watched one didn't")
        } finally {
            redGifs = null
            StillOnline.clientForTests = null
            KeepOnline.stop(); KeepOnline.clear()
            scenario.onActivity { vm.saveChoice = null; vm.offloadAsk = null; vm.offloadShown = false; vm.collecting = null; vm.selection = emptySet(); vm.settingsQuery = ""; vm.changeStreamCache(StreamCache.DEFAULT_MB); vm.changeSaveWhere(SaveWhere.ASK) }
            runCatching { cache.clear() }
            lib.delete(listOf(found.id), emptyList(), hide = false)
            stays.delete(); leaves.delete()
            lib.forgetFiles(Quality.entries.flatMap { q -> listOf(q.fileName(mine[0].id), q.fileName(mine[1].id)) })
            lib.store.deleteOnlineOnly(lib.store.onlineOnly())
            lib.store.deleteOnlineChecks(lib.onlineChecks().keys.toList())
            lib.saveCollections(collectionsBefore)
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
            lib._state.update { it.copy(collections = collectionsBefore, onlineOnly = emptySet(), online = emptyMap(), sizes = emptyMap()) }
            lib.markSaved(mine[1].id, Quality.HD)
        }
    }

    /** [src] made again in H.264 at a steady [bps]: a file that carries far more data than its picture needs. [size]: its picture's width and height; null = as it is. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun oversized(src: File, out: File, bps: Int, size: Pair<Int, Int>? = null) {
        val done = java.util.concurrent.CountDownLatch(1)
        var failure: Exception? = null
        onMain {
            val settings = androidx.media3.transformer.VideoEncoderSettings.Builder().setBitrate(bps)
                .setBitrateMode(android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR).build()
            androidx.media3.transformer.Transformer.Builder(app)
                .setVideoMimeType(androidx.media3.common.MimeTypes.VIDEO_H264)
                .setEncoderFactory(androidx.media3.transformer.DefaultEncoderFactory.Builder(app).setRequestedVideoEncoderSettings(settings).build())
                .build().apply {
                    addListener(object : androidx.media3.transformer.Transformer.Listener {
                        override fun onCompleted(composition: androidx.media3.transformer.Composition, result: androidx.media3.transformer.ExportResult) { done.countDown() }
                        override fun onError(composition: androidx.media3.transformer.Composition, result: androidx.media3.transformer.ExportResult, e: androidx.media3.transformer.ExportException) { failure = e; done.countDown() }
                    })
                    val item = androidx.media3.transformer.EditedMediaItem.Builder(androidx.media3.common.MediaItem.fromUri(Uri.fromFile(src)))
                    if (size != null) item.setEffects(androidx.media3.transformer.Effects(emptyList(), listOf(
                        androidx.media3.effect.Presentation.createForWidthAndHeight(size.first, size.second, androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT))))
                    start(item.build(), out.path)
                }
        }
        check(done.await(180, java.util.concurrent.TimeUnit.SECONDS)) { "the oversized sample wasn't made in time" }
        failure?.let { throw it }
    }

    /**
     * A backup, written as Settings writes one and restored through its question: with files, a clip saved from Online,
     * a saved file, a collection, a setting and a follow come back after they were lost, and nothing that is there is
     * replaced; links only, the clip comes back without a file and is kept online, to download when you choose.
     */
    /** In the mode "Phone with cloud backup" a clip that lands on the phone goes up by itself and the list follows, ahead of the files of a backup that runs; nothing in the cloud is replaced. */
    @Test fun clipsGoUpAsTheyAreSaved() = withApp { scenario, vm, mine ->
        val lib = app.library
        val prefs = lib.prefs
        val folderBefore = prefs.folderUri; val labelBefore = prefs.folderLabel
        val connect = BackupJob.connect
        val stand = CloudStand()
        val clips = listOf(mine[2], mine[3], mine[5], mine[7])
        fun file(c: Clip) = File(PrivateDocs.dir(app), Quality.HD.fileName(c.id))
        fun place(c: Clip) = "RedGrab/files/" + Quality.HD.fileName(c.id)
        val sample = InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { it.readBytes() }
        fun save(c: Clip, end: Int) { file(c).writeBytes(sample + ByteArray(end)); lib.rescan() }
        fun within(what: () -> String, ms: Long = 120_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what() }
        fun lists() = stand.held.keys.count { it.endsWith(".zip") }
        fun how() = "state ${prefs.autoState}, job ${prefs.backupJob}, status ${vm.backupStatus}, held ${stand.held.keys}, waiting ${lib.state.value.cloudWaiting}"
        try {
            BackupJob.connect = { _, folder -> stand.cloud(folder) }
            AutoState.quiet = 4_000
            prefs.folderUri = PrivateDocs.TREE; prefs.folderLabel = "Inside the app"
            prefs.cloudRefresh = "R"; prefs.cloudUser = "u1"; prefs.autoState = null; prefs.autoBackupWifi = false; prefs.autoBackupFiles = true
            forgetPassword()
            save(clips[0], 1)
            tab("Settings")
            scenario.onActivity { vm.readBackups(); vm.autoBackupWifi = false; vm.settingsPage = SettingsGroup.Backup; vm.setKeep(Keep.Backup) }

            // Turned on: what is there goes up, then the list.
            within({ "the saved clip didn't go up: ${how()}" }) { stand.held.containsKey(place(clips[0])) }
            within({ "the list didn't follow: ${how()}" }) { lists() == 1 && prefs.backupJob == null }
            within({ "it isn't shown as being there: ${how()}" }) { lib.state.value.cloudWaiting?.isEmpty() == true }

            // Saved after that: by itself, and another list beside the first.
            save(clips[1], 2)
            within({ "a clip saved later didn't go up: ${how()}" }) { stand.held.containsKey(place(clips[1])) }
            within({ "no list with it: ${how()}" }) { lists() == 2 && prefs.backupJob == null }

            // Changed on the phone: the one in the cloud stays, the new one is beside it.
            save(clips[1], 7)
            val beside = "RedGrab/files/" + BackupFileLine.beside(Quality.HD.fileName(clips[1].id), ElgigantenCloud.md5(file(clips[1]).inputStream()))
            within({ "the changed clip didn't go up: ${how()}" }) { stand.held.containsKey(beside) }
            check(stand.held[place(clips[1])]?.size == sample.size + 2 && stand.held[beside]?.size == sample.size + 7) { "the first version was touched: ${how()}" }
            within({ "it didn't come to rest: ${how()}" }) { lists() == 3 && prefs.backupJob == null }

            // No connection: said on the page, and it doesn't stand in the way of a backup you start.
            stand.offline = { true }
            save(clips[2], 3)
            within({ "the waiting clip isn't counted: ${how()}" }) { lib.state.value.cloudWaiting == setOf(clips[2].id) && vm.backupAuto && vm.backupStatus != null }
            scrollTo("Back up over Wi-Fi only")
            shot("v13-upload-waiting")
            stand.offline = { false }
            scenario.onActivity { vm.cloudBackup(false) }
            within({ "the backup that was started didn't run: ${how()}" }) { stand.held.keys.any { it.endsWith(" links.zip") } }
            within({ "the clip that waited didn't go up: ${how()}" }) { stand.held.containsKey(place(clips[2])) }
            within({ "it is still said to wait: ${how()}" }) { lib.state.value.cloudWaiting?.isEmpty() == true && prefs.backupJob == null }

            // Saved while a whole backup runs: before the files it still has to send, once, and no part of what it did.
            stand.held.clear(); stand.uploads.clear(); stand.slow = 6_000
            scenario.onActivity { vm.cloudBackup(true) }
            within({ "the whole backup sent nothing: ${how()}" }) { stand.uploads.any { "/files/" in it } }
            save(clips[3], 4)
            within({ "the new clip isn't said to go up: ${how()}" }) { vm.backupStatus?.startsWith("Uploading new clips") == true }
            within({ "the whole backup didn't end: ${how()}" }) { stand.uploads.last().endsWith(" with files.zip") }
            stand.slow = 0
            val files = stand.uploads.filter { "/files/" in it }
            check(files.size == 4 && files.toSet().size == 4 && files.indexOf(place(clips[3])) in 1..2) { "not before the rest, or not once: ${files.indexOf(place(clips[3]))} of ${files.size}" }
            within({ "the record counts it: ${vm.lastBackup}" }) { vm.lastBackup?.let { it.files == 3 && it.sent == 3 && it.failedCount == 0 } == true }
            within({ "it is said to wait: ${how()}" }) { lib.state.value.cloudWaiting?.isEmpty() == true && prefs.backupJob == null }
            check(stand.uploads.count { "/files/" in it } == 4) { "something went up again: ${how()}" }

            // Off: nothing more goes up.
            scenario.onActivity { vm.setKeep(Keep.Phone) }
            within({ "it still looks: ${how()}" }) { lib.state.value.cloudWaiting == null }
            val n = stand.uploads.size
            save(clips[2], 9); Thread.sleep(12_000)
            check(stand.uploads.size == n) { "it went up though it is off: ${how()}" }
            Log.i("RedGrabTest", "as you save: ${stand.uploads.size} uploads, ${lists()} lists")
        } finally {
            scenario.onActivity { vm.setKeep(Keep.Phone) }
            BackupJob.stop(app)
            BackupJob.connect = connect
            AutoState.quiet = AutoState.QUIET
            prefs.cloudRefresh = null; prefs.cloudUser = null; prefs.autoState = null; prefs.autoBackupWifi = true
            prefs.lastBackup = null; prefs.lastBackupFailed = null
            clips.forEach { file(it).delete() }
            prefs.folderUri = folderBefore; prefs.folderLabel = labelBefore
            lib.rescan()
            scenario.onActivity { vm.settingsPage = null; vm.onResume() }
        }
    }

    /** Clips from a folder you imported have no link to fetch them by: a backup with files brings them back, one with links only can't. */
    @Test fun importedClipsComeBackFromABackup() = withApp { _, _, _ ->
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        val zip = File(app.cacheDir, "backup-imported.zip"); val links = File(app.cacheDir, "backup-imported-links.zip"); val list = File(app.cacheDir, "backup-imported-list.zip")
        val name = "holiday video.mp4"
        val path = "${Library.IMPORT_DIR}/$name"
        val f = File(PrivateDocs.dir(app), path)
        fun mine() = lib.state.value.clips.filter { it.copyFile == path }
        fun lose() { lib.delete(mine().map { it.id }, emptyList(), hide = false); f.delete(); check(mine().isEmpty() && !f.exists()) { "the loss didn't happen" } }
        try {
            lib.prefs.folderUri = PrivateDocs.TREE; lib.prefs.folderLabel = "Inside the app"
            f.parentFile!!.mkdirs()
            InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { input -> f.outputStream().use { input.copyTo(it) } }
            val bytes = f.readBytes()
            lib.rescan(); lib.adoptImported()
            val clip = mine().singleOrNull() ?: error("the imported file isn't listed: ${mine().size}")
            zip.outputStream().use { lib.writeBackup(it, withFiles = true) {} }
            links.outputStream().use { lib.writeBackup(it, withFiles = false) {} }
            val stand = CloudStand()
            val up = lib.backupToCloud(stand.cloud(), "RedGrab backup imported with files.zip", withFiles = true) {}
            check(up.failed.isEmpty() && stand.held["RedGrab/files/$path"]?.contentEquals(bytes) == true) { "the imported file didn't go up: $up" }
            list.writeBytes(stand.held["RedGrab/RedGrab backup imported with files.zip"] ?: error("the list didn't go up"))

            lose()
            val none = lib.restoreBackup({ links.inputStream() }, setOf(Backup.Part.Clips)) {}
            check(mine().isEmpty() && none.files == 0) { "a links-only backup brought back an imported clip without its file: $none" }
            lib.restoreBackup({ zip.inputStream() }, setOf(Backup.Part.Clips)) {}
            check(f.readBytes().contentEquals(bytes) && mine().singleOrNull()?.id == clip.id) { "it didn't come back from the file: ${mine().size}" }
            lose()
            val back = lib.restoreBackup({ list.inputStream() }, setOf(Backup.Part.Clips), BackupJob.source(app, stand.cloud()) {}) {}
            check(back.failed.isEmpty() && f.readBytes().contentEquals(bytes) && mine().singleOrNull()?.id == clip.id) { "it didn't come back from the cloud: $back, ${mine().size}" }
            Log.i("RedGrabTest", "imported: from the file and from the cloud, links only left out ${none.left}")
        } finally {
            lib.delete(mine().map { it.id }, emptyList(), hide = false); f.delete()
            zip.delete(); links.delete(); list.delete()
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
            lib.rescan()
        }
    }

    /** A folder that is imported keeps its name and its sub-folders, each with a collection, also through a backup to the cloud and back. */
    @Test fun anImportedFolderKeepsItsName() = withApp { _, _, _ ->
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        val inApp = PrivateDocs.dir(app)
        // A folder of its own to pick, as another app's would be: its files leave it.
        val source = File(inApp, "Trip")
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri(PrivateDocs.AUTHORITY, "${PrivateDocs.ROOT_ID}/Trip")
        val list = File(app.cacheDir, "imported-folders-list.zip")
        val clip = InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { it.readBytes() }
        fun put(path: String, end: Int) = File(source, path).run { parentFile!!.mkdirs(); writeBytes(clip + ByteArray(end)) }
        val paths = listOf("imported/Trip/a.mp4", "imported/Trip/Beach/a.mp4")
        fun mine() = lib.state.value.clips.filter { it.copyFile?.startsWith("imported/Trip/") == true }
        fun inCollection(name: String): Set<String?> {
            val col = lib.state.value.localCollections.firstOrNull { it.name == name } ?: return emptySet()
            return lib.state.value.clips.filter { col.id in it.cols }.mapTo(HashSet()) { it.copyFile }
        }
        fun right(whenIs: String) {
            check(mine().map { it.copyFile }.toSet() == paths.toSet()) { "$whenIs: listed ${mine().map { it.copyFile }}" }
            check(inCollection("Trip") == setOf(paths[0]) && inCollection("Trip / Beach") == setOf(paths[1])) { "$whenIs: Trip holds ${inCollection("Trip")}, Trip / Beach ${inCollection("Trip / Beach")}" }
            paths.forEachIndexed { i, p -> check(File(inApp, p).length() == clip.size + i + 1L) { "$whenIs: $p isn't the right file" } }
            check(mine().all { lib.localFile(it) != null }) { "$whenIs: a clip's file isn't found" }
        }
        fun clear() {
            lib.delete(mine().map { it.id }, emptyList(), hide = false)
            lib.state.value.localCollections.filter { it.name.startsWith("Trip") }.forEach { lib.deleteLocalCollection(it.id) }
            File(inApp, "imported/Trip").deleteRecursively()
        }
        try {
            lib.prefs.folderUri = PrivateDocs.TREE; lib.prefs.folderLabel = "Inside the app"
            lib.rescan()
            put("a.mp4", 1); put("Beach/a.mp4", 2); File(source, "notes.txt").writeText("x")
            val made = lib.importFolder(tree) {}
            check(made == 2 to 0) { "imported $made" }
            right("imported")
            check(!File(source, "a.mp4").exists() && File(source, "notes.txt").exists()) { "the folder that was picked isn't as it should be" }
            lib.measure()
            check(mine().all { (lib.state.value.sizes[it.id] ?: 0L) > clip.size }) { "the sizes aren't known" }

            // The same folder again, with a new clip in it: beside the others, in the same collection.
            put("b.mp4", 3)
            check(lib.importFolder(tree) {} == 1 to 0 && inCollection("Trip") == setOf(paths[0], "imported/Trip/b.mp4")) { "a second import went to ${inCollection("Trip")}" }
            lib.delete(mine().filter { it.copyFile == "imported/Trip/b.mp4" }.map { it.id }, emptyList(), hide = false)

            val stand = CloudStand()
            val up = lib.backupToCloud(stand.cloud(), "RedGrab backup folders with files.zip", withFiles = true) {}
            check(up.failed.isEmpty() && paths.all { stand.held.containsKey("RedGrab/files/$it") }) { "the folders didn't go up: $up" }
            check(lib.cloudNeed(stand.cloud()) == 0L) { "it would send ${lib.cloudNeed(stand.cloud())} B again" }
            list.writeBytes(stand.held["RedGrab/RedGrab backup folders with files.zip"] ?: error("the list didn't go up"))
            clear()
            check(mine().isEmpty() && inCollection("Trip").isEmpty()) { "the loss didn't happen" }
            val back = lib.restoreBackup({ list.inputStream() }, setOf(Backup.Part.Clips, Backup.Part.Collections), BackupJob.source(app, stand.cloud()) {}) {}
            check(back.failed.isEmpty()) { "restored $back" }
            right("restored")
        } finally {
            clear()
            source.deleteRecursively(); list.delete()
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
            lib.rescan()
        }
    }

    @Test fun aBackupBringsBackWhatWasLost() = withApp { scenario, vm, mine ->
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        val zip = File(app.cacheDir, "backup-test.zip")
        val links = File(app.cacheDir, "backup-test-links.zip")
        val kept = mine[2]
        val saved = sample(41, "saved", setOf("Discover"))
        fun file(c: Clip) = File(PrivateDocs.dir(app), Quality.HD.fileName(c.id))
        fun within(what: () -> String, ms: Long = 60_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what() }
        fun lose() {
            file(kept).delete()
            lib.state.value.localCollections.firstOrNull { it.name == "Backed up" }?.let { lib.deleteLocalCollection(it.id) }
            synchronized(lib.lock) { lib.store.deleteClips(listOf(saved.id)); lib.store.deleteOnlineOnly(listOf(saved.id)); lib.reloadAfterRestore() }
            lib.prefs.columns = 3
            lib.prefs.setFollows("RedGifs", emptyList())
            lib.rescan()
        }
        val columnsBefore = lib.prefs.columns
        try {
            lib.prefs.folderUri = PrivateDocs.TREE
            lib.prefs.folderLabel = "Inside the app"
            InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { input -> file(kept).outputStream().use { input.copyTo(it) } }
            val bytes = file(kept).length()
            lib.rescan()
            lib.addExtra(saved)
            val col = lib.localCollection("Backed up")
            lib.setLocalMembers(listOf(saved.id, kept.id), add = setOf(col.id), remove = emptySet())
            lib.prefs.columns = 5
            lib.prefs.setFollows("RedGifs", listOf("@backedup"))
            check(kept.id in lib.state.value.qualities) { "the sample file isn't counted as saved" }

            zip.outputStream().use { lib.writeBackup(it, withFiles = true) {} }
            links.outputStream().use { lib.writeBackup(it, withFiles = false) {} }
            val names = java.util.zip.ZipFile(zip).use { z -> z.entries().toList().map { it.name } }
            check(zip.inputStream().use { checkBackup(it) {} }.isEmpty()) { "a backup just written doesn't check out" }
            check(names.take(2) == listOf(Backup.JSON, Backup.FILE_LIST) && "files/${Quality.HD.fileName(kept.id)}" in names) { "the backup holds ${names.size} entries, the file among them: ${"files/${Quality.HD.fileName(kept.id)}" in names}" }
            check(java.util.zip.ZipFile(links).use { z -> z.entries().toList().map { it.name } } == listOf(Backup.JSON)) { "a links-only backup holds files" }
            val listed = java.util.zip.ZipFile(zip).use { z -> String(z.getInputStream(z.getEntry(Backup.JSON)).readBytes()) }
            check("\"token\"" !in listed && "\"folder\"" !in listed && "sample" !in Backup.fromJson(listed).values.values.map { it.toString() }) { "the backup holds a sign-in or the save folder" }

            // Lost: the file, the clip saved from Online, the collection, a setting, a follow.
            lose()
            check(!file(kept).exists() && lib.state.value.clips.none { it.id == saved.id } && kept.id !in lib.state.value.qualities) { "the loss didn't happen" }

            // Restored through Settings' question, everything ticked.
            tab("Settings"); await("Accounts")
            scenario.onActivity { vm.askRestore(Uri.fromFile(zip)) }
            await("Restore backup?")
            check(Backup.Part.entries.all { device.hasObject(By.text(it.label)) } && device.hasObject(By.textContains("with files"))) { "the question doesn't list what can be restored; on screen: ${onScreen()}" }
            shot("v13-backup-restore")
            // The question's own button: the one nearest under its title (Settings has a "Restore" of its own further down).
            val title = device.findObject(By.text("Restore backup?")).visibleBounds
            device.findObjects(By.text("Restore")).filter { it.visibleBounds.top > title.top }.minBy { it.visibleBounds.top - title.top }.click()
            within({ "the restore didn't finish; on screen: ${onScreen()}" }) { vm.backupStatus == null && vm.restoreAsk == null && lib.state.value.clips.any { it.id == saved.id } }
            val s = lib.state.value
            check(file(kept).length() == bytes && kept.id in s.qualities) { "the saved file didn't come back whole (${file(kept).length()} of $bytes B)" }
            check(saved.id in s.onlineOnly) { "the clip without a file isn't kept online" }
            val back = lib.state.value.localCollections.firstOrNull { it.name == "Backed up" } ?: error("the collection didn't come back")
            check(s.clips.first { it.id == saved.id }.cols.contains(back.id) && s.clips.first { it.id == kept.id }.cols.contains(back.id)) { "the collection came back without its clips" }
            check(lib.prefs.columns == 5 && lib.prefs.follows("RedGifs") == listOf("@backedup")) { "settings or follows didn't come back: ${lib.prefs.columns} columns, ${lib.prefs.follows("RedGifs").size} follows" }
            within({ "the restart question didn't come up; on screen: ${onScreen()}" }) { device.hasObject(By.text("Settings restored")) }
            device.findObject(By.text("Later")).click()

            // Again: nothing is doubled or replaced.
            val clipsBefore = lib.state.value.clips.size
            val made = lib.restoreBackup({ zip.inputStream() }, Backup.Part.entries.toSet()) {}
            check(made.clips == 0 && made.files == 0 && made.filesThere >= 1 && made.collections == 0 && lib.state.value.clips.size == clipsBefore) { "a second restore added $made" }

            // Links only: the clip comes back, kept online; no file is written.
            lose()
            val l = lib.restoreBackup({ links.inputStream() }, setOf(Backup.Part.Clips)) {}
            check(l.clips == 1 && l.keptOnline == 1 && l.files == 0 && !file(kept).exists() && saved.id in lib.state.value.onlineOnly) { "links only restored $l" }
            check(lib.prefs.columns == 3) { "a setting came back though settings weren't asked for" }
            Log.i("RedGrabTest", "backup: with files ${zip.length() / 1024} KB, links only ${links.length() / 1024} KB; restored $made then $l")

            // To Elgiganten Cloud (a stand-in that keeps what it is sent): the file goes up as itself, read where it is,
            // with no copy on the phone; the list goes last and names it. A second backup sends nothing again. Restoring
            // fetches the file straight into the save folder.
            val stand = CloudStand()
            val cloudHeld = stand.held
            lose(); lib.restoreBackup({ zip.inputStream() }, Backup.Part.entries.toSet()) {}
            val cacheBefore = app.cacheDir.walk().sumOf { it.length() }
            val up = lib.backupToCloud(stand.cloud(), "RedGrab backup cloud with files.zip", withFiles = true) {}
            val fileName = Quality.HD.fileName(kept.id)
            check(up.sent == 1 && up.checked == up.files && up.failed.isEmpty() && cloudHeld["RedGrab/files/$fileName"]?.size?.toLong() == bytes) { "the file didn't go up as itself: $up, ${cloudHeld.keys.size} held" }
            check(app.cacheDir.walk().sumOf { it.length() } - cacheBefore < bytes) { "the backup was copied on the phone first" }
            val listZip = cloudHeld["RedGrab/RedGrab backup cloud with files.zip"] ?: error("the list didn't go up")
            val inList = java.util.zip.ZipInputStream(listZip.inputStream()).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
            check(inList == listOf(Backup.JSON, Backup.CLOUD_FILES)) { "the list holds $inList" }
            val again = lib.backupToCloud(stand.cloud(), "RedGrab backup cloud with files.zip", withFiles = true) {}
            check(again.sent == 0 && again.there == 1) { "a second backup sent it again: $again" }
            lose()
            val listFile = java.io.File(app.cacheDir, "cloud-list-test.zip").apply { writeBytes(listZip) }
            val fromCloud = try {
                lib.restoreBackup({ listFile.inputStream() }, Backup.Part.entries.toSet(), BackupJob.source(app, stand.cloud()) {}) {}
            } finally { listFile.delete() }
            check(fromCloud.files == 1 && fromCloud.checked == 1 && fromCloud.failed.isEmpty() && file(kept).length() == bytes && kept.id in lib.state.value.qualities) { "the file didn't come back from the cloud: $fromCloud" }
            Log.i("RedGrabTest", "backup to the cloud: sent ${up.sent} file(s) of ${up.files}, then ${again.sent}; list ${listZip.size / 1024} KB; restored $fromCloud")

            // A backup file that was cut short is picked, shown for what it is, and deleted; a file that is no backup is not.
            fun doc(name: String, bytes: ByteArray): Uri {
                val u = lib.folder()!!.createFile("application/zip", name)!!.uri
                app.contentResolver.openOutputStream(u, "wt")!!.use { it.write(bytes) }
                return u
            }
            val inApp = PrivateDocs.dir(app)
            val half = doc("RedGrab backup 2026-01-01 with files.zip", zip.readBytes().let { it.copyOf(it.size / 2) })
            val other = doc("holiday.zip", ByteArray(100))
            scenario.onActivity { vm.askDeleteBackup(other) }
            Thread.sleep(1500)
            check(vm.deleteAsk == null) { "a file that is no backup is offered for deleting" }
            scenario.onActivity { vm.askDeleteBackup(half) }
            await("Delete backup file?")
            check(vm.deleteAsk?.whole == false && device.hasObject(By.textContains("Not complete"))) { "a backup cut short isn't shown as one; on screen: ${onScreen()}" }
            shot("v13-backup-delete")
            device.findObject(By.text("Delete")).click()
            within({ "the cut-short backup is still there" }) { !File(inApp, "RedGrab backup 2026-01-01 with files.zip").exists() }
            check(File(inApp, "holiday.zip").exists()) { "another file was deleted" }
            File(inApp, "holiday.zip").delete()

            // One the app was closed on: found again by itself, its size shown, removed with Clear.
            val left = doc("RedGrab backup 2026-01-02 with files.zip", ByteArray(3000))
            val old = File(app.cacheDir, "cloud-upload.zip").apply { writeBytes(ByteArray(2000)) }
            lib.prefs.backupWriting = left.toString()
            scenario.onActivity { vm.findBackupLeftovers() }
            within({ "what a backup left isn't found: ${vm.backupLeftover}" }) { vm.backupLeftover == 5000L }
            scenario.onActivity { vm.clearBackupLeftovers() }
            within({ "what a backup left isn't removed" }) { !old.exists() && !File(inApp, "RedGrab backup 2026-01-02 with files.zip").exists() && lib.prefs.backupWriting == null && vm.backupLeftover == null }
        } finally {
            lib.prefs.backupWriting = null
            PrivateDocs.dir(app).listFiles { f -> f.name.startsWith("RedGrab backup ") || f.name == "holiday.zip" }?.forEach { it.delete() }
            file(kept).delete()
            lib.state.value.localCollections.filter { it.name == "Backed up" }.forEach { lib.deleteLocalCollection(it.id) }
            synchronized(lib.lock) { lib.store.deleteClips(listOf(saved.id)); lib.store.deleteOnlineOnly(listOf(saved.id)); lib.reloadAfterRestore() }
            lib.prefs.setFollows("RedGifs", emptyList())
            // The restores bring the backup's settings back (5 columns): the tests after this one start as before it.
            lib.prefs.columns = columnsBefore
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
            zip.delete(); links.delete()
        }
    }

    /**
     * Settings → Backup → "Play from the cloud": says what it will fetch, plays backed-up clips from the stand-in with the
     * real player, asks for the rest of a file on a jump, names a clip that is refused and goes on, and changes nothing.
     * How fast it is says nothing here; that is only seen on the owner's phone.
     */
    @Test fun clipsPlayStraightFromTheCloud() = withApp { scenario, vm, _ ->
        val prefs = app.library.prefs
        fun within(what: () -> String, ms: Long = 60_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what() }
        val stand = CloudStand()
        val connect = BackupJob.connect
        try {
            BackupJob.connect = { _, folder -> stand.cloud(folder) }
            val sample = InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { it.readBytes() }
            val base = "${prefs.cloudFolder}/files"
            listOf("a", "b", "c").forEachIndexed { i, n -> stand.held["$base/$n.mp4"] = sample + ByteArray((i + 1) * 1000) }
            stand.held["$base/picture.jpg"] = ByteArray(10)
            // The largest is listed but refused: it is named as failed, and the others still play.
            stand.refuse = { it.endsWith("c.mp4") }
            val before = HashMap(stand.held)
            // (In a mode with the cloud; what the app has saved doesn't go up meanwhile.)
            prefs.cloudRefresh = "R"; prefs.uploadsPaused = true; prefs.autoBackupDays = 1
            scenario.onActivity { vm.onResume(); vm.settingsQuery = ""; vm.settingsPage = SettingsGroup.Backup }
            tab("Settings")
            scrollTo("Play from the cloud")
            device.findObject(By.text("Try")).click()
            within({ "what it will do isn't said; on screen: ${onScreen()}" }) { device.hasObject(By.textContains("3 backed-up clips")) }
            shot("v13-cloud-play-ask")
            // The dialog's Start, not the page's behind it.
            val row = device.findObject(By.text("Close")).visibleCenter.y
            device.findObjects(By.text("Start")).minBy { kotlin.math.abs(it.visibleCenter.y - row) }.click()
            within({ "nothing plays; on screen: ${onScreen()}" }) { CloudTrial.state.value.lines.isNotEmpty() }
            shot("v13-cloud-play-running")
            within({ "it doesn't end: ${CloudTrial.state.value}" }, 180_000) { !CloudTrial.state.value.running }
            val s = CloudTrial.state.value
            Log.i("RedGrabTest", "cloud play: " + s.lines.joinToString("; ") { CloudTrial.said(it) } + "; rests asked for: ${stand.rests.size}")
            check(s.lines.size == 3 && s.message == null) { "it says $s" }
            s.lines.take(2).forEach { l -> check(l.note == null && l.startMs != null && l.jumpMs != null && l.ranged == true && l.seconds in 1.0..5.0) { "a clip came out as $l" } }
            check(stand.rests.isNotEmpty()) { "no jump asked for the rest of a file" }
            check(s.lines[2].note == "Failed: HTTP 404") { "the refused clip came out as ${s.lines[2]}" }
            check(CloudTrial.player.value == null) { "the player is still there" }
            check(stand.held == before && stand.uploads.isEmpty()) { "something in the cloud changed" }
            await("Again"); await("Copy")
            shot("v13-cloud-play-done")
            device.findObject(By.text("Close")).click()
        } finally {
            BackupJob.connect = connect
            CloudTrial.stop()
            prefs.cloudRefresh = null; prefs.cloudUser = null; prefs.uploadsPaused = false; prefs.autoBackupDays = 0
            scenario.onActivity { vm.onResume(); vm.settingsPage = null }
        }
    }

    /**
     * Settings → Backup from end to end, with a stand-in for Elgiganten Cloud: a folder is made and chosen, a backup with
     * files runs as background work and says how it went, one that loses its connection goes on by itself without
     * sending anything twice, a file that arrives damaged is named, a restore is chosen from the folder and checks what
     * it fetches, and one that is stopped is let go of.
     */
    @Test fun backupsRunByThemselvesAndSayHowTheyWent() = withApp { scenario, vm, mine ->
        val lib = app.library
        val prefs = lib.prefs
        val folderBefore = prefs.folderUri; val labelBefore = prefs.folderLabel
        val clips = listOf(mine[2], mine[3], mine[5])
        fun file(c: Clip) = File(PrivateDocs.dir(app), Quality.HD.fileName(c.id))
        fun within(what: () -> String, ms: Long = 60_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what() }
        fun ended() = prefs.backupJob == null && vm.backupStatus == null
        fun press(text: String) {
            within({ "\"$text\" isn't there; on screen: ${onScreen()}" }) { device.hasObject(By.text(text).enabled(true)) }
            device.findObjects(By.text(text)).last().click()
            device.waitForIdle()
        }
        val stand = CloudStand()
        val connect = BackupJob.connect
        try {
            BackupJob.connect = { _, folder -> stand.cloud(folder) }
            // What earlier tests backed up or restored isn't this one's.
            prefs.lastBackup = null; prefs.lastBackupFailed = null; prefs.lastRestore = null
            prefs.folderUri = PrivateDocs.TREE; prefs.folderLabel = "Inside the app"
            val sample = InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { it.readBytes() }
            clips.forEachIndexed { i, c -> file(c).writeBytes(sample + ByteArray(i + 1)) }
            lib.rescan()
            prefs.cloudRefresh = "R"
            scenario.onActivity { vm.onResume(); vm.settingsQuery = ""; vm.settingsPage = SettingsGroup.Backup }
            tab("Settings")
            await("Last backup"); await("None yet"); scrollTo("Archive / RedGrab")
            shot("v13-backup-page")

            // Where it goes: a folder made there and then.
            // (The mode has a "Change" too.)
            val saveTo = device.findObject(By.text("Archive / RedGrab")).visibleCenter.y
            device.findObjects(By.text("Change")).minBy { kotlin.math.abs(it.visibleCenter.y - saveTo) }.click(); await("Save backups to")
            press("Up"); press("New folder")
            within({ "no field for the folder's name; on screen: ${onScreen()}" }) { device.hasObject(By.clazz("android.widget.EditText")) }
            device.findObject(By.clazz("android.widget.EditText")).text = "Phone"
            press("Create")
            await("Archive / Phone")
            shot("v13-backup-folder")
            press("Use this folder")
            within({ "the folder isn't kept: ${prefs.cloudFolder}" }) { prefs.cloudFolder == "Phone" && "Phone" in stand.folders }

            // The question, then a backup that loses its connection after the first file and goes on by itself.
            press("Start"); await("Back up")
            press("With files")
            within({ "what is to be sent isn't said; on screen: ${onScreen()}" }) { device.hasObject(By.textContains("to send")) }
            check(device.hasObject(By.text("Wi-Fi only"))) { "Wi-Fi only isn't offered; on screen: ${onScreen()}" }
            shot("v13-backup-question")
            device.pressBack()
            stand.offline = { stand.uploads.size >= 1 }
            scenario.onActivity { vm.cloudBackup(withFiles = true) }
            within({ "the lost connection isn't waited out: ${vm.backupStatus}, record ${prefs.lastBackupFailed}" }, 120_000) { vm.backupStatus == "No connection. Goes on by itself." }
            check(prefs.backupJob != null && stand.uploads.size == 1) { "it gave up, or sent more: ${stand.uploads.size}" }
            stand.offline = { false }
            within({ "it didn't go on by itself: ${vm.backupStatus}" }, 240_000) { ended() }
            val r = vm.lastBackup ?: error("no record of the backup: ${prefs.lastBackupFailed}")
            check(r.outcome == BackupRecord.Outcome.Complete && r.files == clips.size && r.done == clips.size && r.checked == clips.size && r.sent == clips.size) { "the record says $r" }
            check(stand.uploads.count { it.endsWith(".mp4") } == clips.size) { "something went up twice: ${stand.uploads.size}" }
            await("Last backup")
            within({ "the page doesn't say how it went; on screen: ${onScreen()}" }) { device.hasObject(By.textContains("Complete")) }
            shot("v13-backup-done")

            // One file is damaged on its way and comes back different: a partial backup, with the file named.
            stand.held.keys.filter { it.endsWith(Quality.HD.fileName(clips[1].id)) }.forEach { stand.held.remove(it) }
            stand.spoil = { it.endsWith(Quality.HD.fileName(clips[1].id)) }
            scenario.onActivity { vm.cloudBackup(withFiles = true) }
            Thread.sleep(500)
            within({ "the second backup didn't end: ${vm.backupStatus}" }, 120_000) { ended() }
            val part = vm.lastBackup!!
            check(part.outcome == BackupRecord.Outcome.Partial && part.done == clips.size - 1 && part.failed.map { it.path } == listOf(Quality.HD.fileName(clips[1].id))) { "the damaged file isn't told: $part" }
            within({ "the page doesn't say partial; on screen: ${onScreen()}" }) { device.hasObject(By.textContains("Partial")) }
            press("Details")
            within({ "the failed file isn't named; on screen: ${onScreen()}" }) { device.hasObject(By.text("Arrived different")) }
            shot("v13-backup-partial")
            press("Close")
            stand.spoil = { false }

            // Restored from the folder: what is missing is fetched and checked. The file the backup couldn't take isn't in it.
            clips.forEach { file(it).delete() }
            lib.rescan()
            press("Choose"); await("Restore from")
            press("Choose the folder and backup")
            within({ "no backup to choose; on screen: ${onScreen()}" }) { device.hasObject(By.textContains("with files")) && vm.cloudBrowse?.content?.backups?.isNotEmpty() == true }
            shot("v13-backup-choose")
            scenario.onActivity { vm.cloudRestore(vm.cloudBrowse!!.content!!.backups.first { "with files" in it.name }) }
            await("Restore backup?")
            check(device.hasObject(By.textContains("all there"))) { "whether the files are there isn't said; on screen: ${onScreen()}" }
            scenario.onActivity { vm.restore(setOf(Backup.Part.Clips)) }
            Thread.sleep(500)
            within({ "the restore didn't end: ${vm.backupStatus}" }, 120_000) { ended() }
            val back = vm.lastRestore ?: error("no record of the restore")
            check(back.outcome == BackupRecord.Outcome.Complete && back.sent == clips.size - 1 && back.checked == back.sent) { "the restore's record says $back" }
            check(file(clips[0]).readBytes().contentEquals(sample + ByteArray(1)) && file(clips[2]).exists() && !file(clips[1]).exists()) { "the files didn't come back as they were" }

            // Stopped while it waits: let go of, and said.
            stand.offline = { it.endsWith(".zip") }
            scenario.onActivity { vm.cloudBackup(withFiles = false) }
            within({ "the third backup doesn't wait: ${vm.backupStatus}" }, 120_000) { vm.backupStatus == "No connection. Goes on by itself." }
            press("Stop")
            within({ "Stop didn't stop it" }) { ended() && vm.lastBackupFailed?.error == "Stopped" }
            check(vm.lastBackup?.at == part.at) { "a stopped backup counts as the last one" }

            // Automatic: what is due is what the settings say; turned off, nothing is.
            prefs.autoBackupFiles = false
            check(AutoUpload.due(prefs) == null) { "a backup is due though automatic is off" }
            prefs.autoBackupDays = 7
            val due = AutoUpload.due(prefs) ?: error("nothing is due")
            check(due.auto && due.wifi && !due.withFiles && due.folder == "Phone") { "due: $due" }
            // With "Wi-Fi only" off it doesn't wait for Wi-Fi, however much there is.
            prefs.autoBackupWifi = false
            check(AutoUpload.due(prefs)?.wifi == false) { "it still waits for Wi-Fi" }
            Log.i("RedGrabTest", "backup by itself: ${r.result()}; ${part.result()}; ${back.result()}")
        } finally {
            BackupJob.stop(app)
            BackupJob.connect = connect
            prefs.autoBackupDays = 0; prefs.autoBackupFiles = true; prefs.autoBackupWifi = true; AutoUpload.schedule(app)
            prefs.cloudRefresh = null; prefs.cloudFolder = ElgigantenCloud.FOLDER
            prefs.lastBackup = null; prefs.lastBackupFailed = null; prefs.lastRestore = null
            clips.forEach { file(it).delete() }
            prefs.folderUri = folderBefore; prefs.folderLabel = labelBefore
            lib.rescan()
            scenario.onActivity { vm.settingsPage = null; vm.onResume() }
        }
    }

    private fun forgetPassword() {
        app.library.prefs.run { setCloudKeys(null); cloudPlain = 0; cloudEncrypting = false; cloudClips = 0; cloudHeld = false }
        app.library.showHeld(false)
        listOf("cloud-has.tsv", "cloud-has-sealed.tsv", "cloud-seals.tsv").forEach { File(app.filesDir, it).delete() }
    }

    /**
     * A password set in Settings: what was in the cloud unencrypted is replaced, also what is no longer on the phone, and
     * nothing readable is left; what is saved from then on goes up encrypted. A library that looks emptied sends nothing
     * until you say so. On a phone without the password nothing goes up beside it, a wrong one isn't taken, and with the
     * right one everything comes back as it was. The clips play from their encrypted copies.
     */
    @Test fun theCloudIsEncryptedWithAPassword() = withApp { scenario, vm, mine ->
        val lib = app.library
        val prefs = lib.prefs
        val folderBefore = prefs.folderUri; val labelBefore = prefs.folderLabel
        val connect = BackupJob.connect
        val stand = CloudStand()
        val word = "correct horse battery"
        val crypt = CloudCrypt.of(CloudCrypt.keys(word))
        val clips = listOf(mine[2], mine[3], mine[5], mine[7])
        fun file(c: Clip) = File(PrivateDocs.dir(app), Quality.HD.fileName(c.id))
        val sample = InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { it.readBytes() }
        fun bytes(c: Clip) = sample + ByteArray(clips.indexOf(c) + 1)
        fun save(c: Clip) { file(c).writeBytes(bytes(c)); lib.rescan() }
        fun within(what: () -> String, ms: Long = 120_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what() }
        fun plain() = stand.held.keys.filter { !it.startsWith("RedGrab/encrypted/") }
        fun opened() = stand.held.filterKeys { it.startsWith("RedGrab/encrypted/") }.map { (k, v) -> crypt.openPath(k.removePrefix("RedGrab/encrypted/")) to v }.toMap()
        fun there(c: Clip) = opened().any { (k, v) -> k != null && k.startsWith("clips/" + Quality.HD.fileName(c.id).removeSuffix(".mp4") + "~") && crypt.opening(v.inputStream()).readBytes().contentEquals(bytes(c)) }
        fun lists() = opened().keys.count { it!!.startsWith("snapshots/") }
        fun ended() = prefs.backupJob == null && vm.backupStatus == null
        fun how() = "job ${prefs.backupJob}, status ${vm.backupStatus}, unencrypted ${plain()}, encrypted ${opened().keys}, left ${prefs.cloudPlain}, going ${prefs.cloudEncrypting}, state ${prefs.autoState}, failed ${prefs.lastBackupFailed}"
        fun press(text: String) {
            within({ "\"$text\" isn't there; on screen: ${onScreen()}" }, 60_000) { device.hasObject(By.text(text).enabled(true)) }
            device.findObjects(By.text(text)).last().click(); device.waitForIdle()
        }
        fun type(vararg texts: String) {
            within({ "no field for the password; on screen: ${onScreen()}" }, 60_000) { device.findObjects(By.clazz("android.widget.EditText")).size == texts.size }
            texts.forEachIndexed { i, t -> device.findObjects(By.clazz("android.widget.EditText")).sortedBy { it.visibleBounds.top }[i].text = t }
            device.waitForIdle()
        }
        try {
            BackupJob.connect = { _, folder -> stand.cloud(folder) }
            AutoState.quiet = 4_000; AutoUpload.encryptWifi = false
            forgetPassword()
            prefs.folderUri = PrivateDocs.TREE; prefs.folderLabel = "Inside the app"
            prefs.cloudRefresh = "R"; prefs.cloudUser = "u1"; prefs.autoState = null; prefs.autoBackupWifi = false; prefs.autoBackupFiles = true; prefs.autoBackupDays = 0
            prefs.lastBackup = null; prefs.lastBackupFailed = null
            clips.take(3).forEach(::save)
            scenario.onActivity { vm.onResume(); vm.settingsQuery = ""; vm.settingsPage = SettingsGroup.Backup; vm.cloudBackup(withFiles = true) }
            Thread.sleep(500)
            within({ "the unencrypted backup didn't end: ${how()}" }) { ended() && plain().size == 4 }
            // One of them is only in the cloud from here on.
            file(clips[2]).delete(); lib.rescan()

            tab("Settings")
            scrollTo("Set password")
            press("Set password"); await("Set a password")
            check(device.hasObject(By.textContains("4 files and lists"))) { "what is there isn't counted; on screen: ${onScreen()}" }
            type("too short", "too short"); await("At least 10 characters.")
            type(word, word + "x"); await("Not the same.")
            type(word, word)
            shot("v13-encrypt-password")
            press("Set")
            within({ "what was unencrypted wasn't replaced: ${how()}" }, 180_000) { prefs.crypt != null && plain().isEmpty() && ended() && !prefs.cloudEncrypting }
            check(clips.take(3).all(::there) && lists() == 2 && prefs.cloudPlain == 0) { "not everything has an encrypted copy: ${how()}" }
            check(stand.folders.none { it.startsWith("RedGrab/files") }) { "the emptied folder is still there: ${stand.folders}" }
            scrollTo("On: files and their names.")
            shot("v13-encrypt-on")

            // Saved from now on: encrypted, and so is the list.
            scenario.onActivity { vm.setKeep(Keep.Backup) }
            save(clips[3])
            within({ "a clip saved later didn't go up encrypted: ${how()}" }) { there(clips[3]) && lists() >= 3 && ended() && lib.state.value.cloudWaiting?.isEmpty() == true }
            check(plain().isEmpty()) { "something went up unencrypted: ${how()}" }

            // A library that looks emptied sends nothing.
            prefs.cloudClips = lib.listed() * 3
            val n = stand.uploads.size
            clips[3].let { file(it).writeBytes(bytes(it) + 1); lib.rescan() }
            within({ "it isn't held: ${how()}" }) { lib.state.value.cloudHeld }
            Thread.sleep(6_000)
            check(stand.uploads.size == n) { "it went up though the library looks emptied: ${how()}" }
            scenario.onActivity { vm.backUpAnyway() }
            within({ "it doesn't carry on: ${how()}" }) { stand.uploads.size > n && ended() && !lib.state.value.cloudHeld }
            // Played from the encrypted copies.
            scrollTo("Play from the cloud")
            press("Try")
            within({ "no encrypted clips to play: ${CloudTrial.state.value}" }) { CloudTrial.state.value.files.isNotEmpty() && device.hasObject(By.text("Close")) }
            val row = device.findObject(By.text("Close")).visibleCenter.y
            device.findObjects(By.text("Start")).minBy { kotlin.math.abs(it.visibleCenter.y - row) }.click()
            within({ "the trial doesn't end: ${CloudTrial.state.value}" }, 240_000) { !CloudTrial.state.value.running && CloudTrial.state.value.lines.isNotEmpty() }
            check(CloudTrial.state.value.lines.all { (it.seconds > 0) && it.note == null }) { "encrypted clips don't play: ${CloudTrial.state.value.lines}" }
            press("Close")
            // (Where clips stay on the phone only, it isn't offered.)
            scenario.onActivity { vm.setKeep(Keep.Phone) }
            check(device.wait(Until.gone(By.text("Play from the cloud")), 15_000)) { "the mode Phone still offers to play from the cloud: ${onScreen()}" }

            // A phone without the password: nothing goes up unencrypted beside it.
            val keep = stand.held.keys.toSet()
            forgetPassword()
            scenario.onActivity { vm.readBackups(); vm.cloudBackup(withFiles = true) }
            Thread.sleep(500)
            within({ "the refused backup didn't end: ${how()}" }) { ended() && vm.lastBackupFailed?.error?.contains("encrypted") == true }
            check(stand.held.keys.toSet() == keep) { "something went up without the password: ${stand.held.keys - keep}" }
            clips.forEach { file(it).delete() }; lib.rescan()
            scenario.onActivity { vm.cloudOpen(restore = true) }
            press("Encrypted backups"); await("Type the password")
            type("not the right one"); press("Use"); await("Not this folder's password.")
            check(prefs.crypt == null) { "a wrong password was taken" }
            type(word); press("Use")
            within({ "the backups can't be chosen; on screen: ${onScreen()}" }) { vm.cloudBrowse?.content?.backups?.isNotEmpty() == true && vm.cloudLock == null }
            shot("v13-encrypt-choose")
            // The oldest: the one made before there was a password.
            scenario.onActivity { vm.cloudRestore(vm.cloudBrowse!!.content!!.backups.last()) }
            await("Restore backup?")
            check(device.hasObject(By.textContains("all there"))) { "whether the files are there isn't said; on screen: ${onScreen()}" }
            scenario.onActivity { vm.restore(setOf(Backup.Part.Clips)) }
            Thread.sleep(500)
            within({ "the restore didn't end: ${how()}" }) { ended() }
            val back = vm.lastRestore ?: error("no record of the restore")
            check(back.outcome == BackupRecord.Outcome.Complete && back.checked == 3 && clips.take(3).all { file(it).exists() && file(it).readBytes().contentEquals(bytes(it)) }) { "the files didn't come back as they were: $back" }
            Log.i("RedGrabTest", "encrypted: ${opened().size} files, ${lists()} lists; played ${CloudTrial.state.value.lines.size}; ${back.result()}")
        } finally {
            CloudTrial.stop()
            scenario.onActivity { vm.setKeep(Keep.Phone); vm.closeCloudPassword(); vm.cloudClose(); vm.cancelRestore() }
            BackupJob.stop(app)
            BackupJob.connect = connect
            AutoState.quiet = AutoState.QUIET; AutoUpload.encryptWifi = true
            forgetPassword()
            prefs.cloudRefresh = null; prefs.cloudUser = null; prefs.autoState = null; prefs.autoBackupWifi = true
            prefs.lastBackup = null; prefs.lastBackupFailed = null; prefs.lastRestore = null
            clips.forEach { file(it).delete() }
            prefs.folderUri = folderBefore; prefs.folderLabel = labelBefore
            lib.rescan()
            scenario.onActivity { vm.settingsPage = null; vm.onResume() }
        }
    }

    /** "Also add to RedGifs": the collection is chosen in Settings, those from before go into it, and so does a clip that is saved then. */
    @Test fun savedClipsGoIntoOneCollection() = withApp { scenario, vm, mine ->
        val lib = app.library; val prefs = lib.prefs
        val into = java.util.concurrent.CopyOnWriteArrayList<String>()
        val folderBefore = prefs.folderUri; val labelBefore = prefs.folderLabel
        val taken = java.util.concurrent.atomic.AtomicInteger(Int.MAX_VALUE)
        fun within(what: () -> String, ms: Long = 60_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what() }
        fun how() = "added $into, left ${lib.store.collectTasks().size}, ${AutoCollect.progress.value}; on screen: ${onScreen()}"
        redGifs = { req ->
            val path = req.url.encodedPath
            if (req.method == "POST" && path == "/v2/me/collections/rgall/gifs") {
                // (It stands still after so many, for a look at it.)
                while (into.size >= taken.get()) Thread.sleep(50)
                into += org.json.JSONObject(okio.Buffer().also { req.body!!.writeTo(it) }.readUtf8()).getString("gifId"); 200 to "{}"
            } else 200 to "{}"
        }
        try {
            AutoCollect.settle = 0; AutoCollect.gap = 50
            prefs.folderUri = PrivateDocs.TREE; prefs.folderLabel = "Inside the app"
            lib.addCollection(RgCollection("rgall", "Everything saved")); lib.addCollection(RgCollection("rgother", "Another"))
            scenario.onActivity { prefs.includeCollections = true; vm.includeCollections = true; vm.settingsPage = null; vm.settingsQuery = "also add to redgifs" }
            tab("Settings"); await("Also add to RedGifs"); await("Choose")
            check(!device.hasObject(By.text("Add the ones I have"))) { "offered before a collection is chosen; on screen: ${onScreen()}" }
            device.findObject(By.text("Choose")).click(); await("Everything saved"); await("New collection")
            shot("v16-collect-choose")
            device.findObject(By.text("Everything saved")).click()
            within({ "it isn't chosen: ${how()}" }) { prefs.autoCollect == "rgall" && vm.autoCollect.second == "Everything saved" }
            await("Add the ones I have")
            check(into.isEmpty()) { "added without being asked: ${how()}" }
            val old = lib.state.value.toCollect("rgall", prefs.autoCollectAt).map { it.id }.toSet(); check(old.size > 5) { "only ${old.size} to add" }

            taken.set(4)
            device.findObject(By.text("Add")).click(); await("Stop")
            within({ "they aren't added: ${how()}" }) { into.size == 4 }
            shot("v16-collect-going")
            taken.set(Int.MAX_VALUE)
            within({ "not all were added: ${how()}" }, 120_000) { lib.store.collectTasks().isEmpty() }
            check(into.toSet() == old && into.size == old.size) { "not each of them once: ${how()}" }
            within({ "the row for them stays: ${how()}" }) { fresh(); !device.hasObject(By.text("Add the ones I have")) }

            // Saved now: it goes there too, by itself.
            val new = sample(45, "found", setOf("Discover"))
            lib.addExtra(new); check(lib.markFetched(new, Quality.HD))
            within({ "one that is saved isn't added: ${how()}" }) { into.lastOrNull() == new.id }
            within({ "it isn't noted: ${how()}" }) { lib.state.value.clips.first { it.id == new.id }.colIds == setOf("rgall") }
            check(Origin.Unsorted.matches(lib.state.value, lib.state.value.clips.first { it.id == new.id })) { "it counts as sorted" }

            // Off again.
            scenario.onActivity { vm.settingsQuery = "also add to redgifs" }
            device.findObject(By.text("Change")).click(); await("New collection"); device.findObjects(By.text("Off")).last().click()
            within({ "it stays on: ${how()}" }) { prefs.autoCollect == null }
            val n = into.size; val last = sample(46, "found", setOf("Discover")); lib.addExtra(last); lib.markFetched(last, Quality.HD); Thread.sleep(3_000)
            check(into.size == n) { "added although it is off: ${how()}" }
        } finally {
            taken.set(Int.MAX_VALUE); AutoCollect.stop(app); lib.setAutoCollection(null); redGifs = null
            AutoCollect.settle = 60_000; AutoCollect.gap = 1_500; prefs.folderUri = folderBefore; prefs.folderLabel = labelBefore
            lib.delete(listOf(sample(45, "found", emptySet()).id, sample(46, "found", emptySet()).id), emptyList(), hide = false); lib.forgetCollection("rgall"); lib.forgetCollection("rgother")
            scenario.onActivity { vm.settingsQuery = ""; vm.settingsPage = null }
        }
    }

    /**
     * Clips kept in the cloud only: picked ones leave the phone once the cloud has them, play from there, and come back as
     * they were. In the mode "In my cloud only" a new clip leaves by itself and the ones from before stay, and one that is on RedGifs
     * only is fetched and goes there too. A move can be paused and goes on without sending anything twice; leaving the mode brings everything back.
     */
    @Test fun clipsAreKeptInTheCloudOnly() = withApp { scenario, vm, mine ->
        val lib = app.library
        val prefs = lib.prefs
        val folderBefore = prefs.folderUri; val labelBefore = prefs.folderLabel; val infoBefore = vm.playerInfo
        val connect = BackupJob.connect
        val stand = CloudStand()
        val crypt = CloudCrypt.of(ByteArray(80) { (it * 7).toByte() })
        val clips = listOf(mine[2], mine[3], mine[5], mine[7])
        val far = sample(43, "far", emptySet())
        val fetched = java.util.concurrent.CopyOnWriteArrayList<String>()
        val wifiBefore = prefs.syncWifiOnly
        fun file(c: Clip) = File(PrivateDocs.dir(app), Quality.HD.fileName(c.id))
        val sample = InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { it.readBytes() }
        fun bytes(c: Clip) = sample + ByteArray(clips.indexOf(c) + 1)
        fun save(c: Clip) { file(c).writeBytes(bytes(c)); lib.rescan(); lib.measure() }
        fun within(what: () -> String, ms: Long = 120_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what() }
        fun sent() = stand.uploads.mapNotNull { crypt.openPath(it.removePrefix("RedGrab/encrypted/")) }.filter { it.startsWith("clips/") }
        fun away(c: Clip) = c.id in lib.state.value.cloudOnly && !file(c).exists()
        fun here(c: Clip) = c.id in lib.state.value.saved && file(c).exists() && file(c).readBytes().contentEquals(bytes(c))
        fun ended() = prefs.backupJob == null && lib.state.value.moving.isEmpty()
        fun how() = "job ${prefs.backupJob}, status ${vm.backupStatus}, mode ${vm.keep}, moving ${lib.state.value.moving}, in the cloud ${lib.state.value.cloudOnly.keys}, here ${clips.filter(::here).map { it.id }}, sent ${sent()}, state ${prefs.autoState}, on screen ${onScreen()}"
        fun press(text: String) {
            within({ "\"$text\" isn't there: ${how()}" }, 60_000) { device.hasObject(By.text(text).enabled(true)) }
            device.findObjects(By.text(text)).last().click(); device.waitForIdle()
        }
        try {
            BackupJob.connect = { _, folder -> stand.cloud(folder) }
            AutoState.quiet = 4_000; StayOnPhone.ms = 3_000
            forgetPassword()
            prefs.folderUri = PrivateDocs.TREE; prefs.folderLabel = "Inside the app"
            prefs.setCloudKeys(ByteArray(80) { (it * 7).toByte() })
            prefs.cloudRefresh = "R"; prefs.cloudUser = "u1"; prefs.autoState = null; prefs.autoBackupWifi = false; prefs.autoBackupFiles = true; prefs.autoBackupDays = 0
            clips.take(3).forEach(::save)
            scenario.onActivity { vm.settingsQuery = ""; vm.settingsPage = null; vm.onResume(); vm.readBackups(); vm.autoBackupWifi = false }

            // Picked in the library. (In a mode with the cloud: where clips stay on the phone, that isn't offered.)
            tab("Saved")
            scenario.onActivity { vm.setKeep(Keep.Backup) }
            scenario.onActivity { vm.selection = setOf(clips[0].id, clips[1].id) }
            (look(By.desc("More")) ?: error("no menu for the selection; on screen: ${onScreen()}")).click()
            press("Remove from phone, keep in my cloud"); await("Remove 2 clips from this phone?")
            shot("v13-cloud-only-ask")
            press("Remove from phone")
            within({ "they didn't leave the phone: ${how()}" }) { away(clips[0]) && away(clips[1]) && ended() }
            check(here(clips[2])) { "one that wasn't picked is gone: ${how()}" }
            within({ "no list says so: ${how()}" }) { !prefs.cloudListDue && ended() }
            scenario.onActivity { vm.filter = Filter.Cloud }
            shot("v13-cloud-only-list")

            // Played from there.
            val read = stand.reads.size
            scenario.onActivity { vm.changePlayerInfo(true); vm.openPlayer(clips.take(2).mapNotNull { c -> lib.state.value.clips.firstOrNull { it.id == c.id } }, 0) }
            within({ "it doesn't play from the cloud: ${how()}" }, 30_000) { stand.reads.size > read && device.hasObject(By.textContains("Playing from the cloud")) }
            Thread.sleep(4_000)
            check(!device.hasObject(By.textContains("Can't play"))) { "it can't be played: ${onScreen()}" }
            val row = lib.state.value.cloudOnly.getValue(clips[0].id).single()
// What was played is the clip as it was, opened. (The player stops after the last frame: it never reads the bytes added at the end.)
            val kept = java.io.ByteArrayOutputStream()
            for (span in app.streamCache.cache.getCachedSpans(CloudPlay.key(row)).toList()) if (span.position == kept.size().toLong()) kept.write(span.file!!.readBytes())
            check(kept.size() >= sample.size * 9 / 10 && kept.toByteArray().contentEquals(bytes(clips[0]).copyOf(kept.size()))) { "what was played isn't the clip as it was: ${kept.size()} of ${row.bytes}" }
            shot("v13-cloud-only-play")
            // The Save button brings it back.
            press("In my cloud")
            within({ "it didn't come back: ${how()}" }) { here(clips[0]) && ended() }
            within({ "it isn't played from the phone now: ${how()}" }, 30_000) { device.hasObject(By.textContains("Playing saved")) }
            check(away(clips[1])) { "the other one came back too: ${how()}" }
            scenario.onActivity { vm.closePlayer(); vm.filter = Filter.Saved }

            // The mode: from here on new clips leave by themselves, those from before stay.
            tab("Settings")
            // Settings says where the clips are, and has the way back beside those that left.
            scenario.onActivity { vm.settingsQuery = "removed online" }
            await("On this phone too"); await("Not on this phone"); await("Download")
            check(!device.hasObject(By.text("Free up"))) { "the old button is still there: ${onScreen()}" }
            shot("v13-space-places")
            // "Sync": compared with the cloud, and then asked what to do with what differs. Not answered, nothing leaves and nothing goes up.
            val before = sent().size
            press("Sync")
            within({ "nothing is asked after Sync: ${how()}, compared ${prefs.comparedAt}, last ${vm.lastBackup}, failed ${vm.lastBackupFailed}" }, 180_000) { device.hasObject(By.textContains("Remove 2 clips from this phone")) }
            check(device.hasObject(By.text("Phone and cloud match")) && device.hasObject(By.text("Upload everything again"))) { "it doesn't say what it found: ${onScreen()}" }
            shot("v13-sync-ask")
            press("Close")
            within({ "it is still asked" }) { vm.compared == null && prefs.comparedAt == 0L }
            check(here(clips[0]) && here(clips[2]) && away(clips[1]) && sent().size == before) { "Sync moved something by itself: ${how()}" }
            // A tap on a number lists those clips.
            press("Not on this phone")
            within({ "the list isn't shown: filter ${vm.filter}, tab ${vm.tabShown}" }) { vm.filter == Filter.Cloud && vm.tabShown == 0 }
            scenario.onActivity { vm.filter = Filter.Saved }
            tab("Settings")
            scenario.onActivity { vm.settingsQuery = "" }
            await("Mode"); device.waitForIdle()
            press("Change"); await("Phone with cloud backup")
            shot("v13-mode")
            press("In my cloud only"); await("Remove saved clips from this phone?"); shot("v13-mode-ask"); press("Keep on phone too")
            within({ "the mode isn't set: ${how()}" }) { vm.keep == Keep.Cloud }
            save(clips[3])
            within({ "a new clip didn't leave by itself: ${how()}" }) { away(clips[3]) && prefs.backupJob == null }
            check(here(clips[0]) && here(clips[2])) { "one from before left too: ${how()}" }
            shot("v13-mode-cloud")

            // One that is on RedGifs only: fetched by itself, sent, and off the phone again; each of it once.
            CloudFill.free = 0; prefs.syncWifiOnly = false
            DownloadWorker.clientForTests = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                fetched += chain.request().url.encodedPath
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                    .header("Content-Length", sample.size.toString()).body(okhttp3.ResponseBody.create(null, sample)).build()
            }.build()
            lib.addExtra(far); lib.keepOnline(listOf(far.id))
            check(far.id in lib.state.value.keptOnline) { "it isn't on RedGifs only to begin with" }
            within({ "the clip on RedGifs only isn't in the cloud: fetched $fetched, queued ${prefs.downloadOwn}, ${lib.download.value}, failed ${lib.state.value.failures[far.id]}, ${how()}" }, 180_000) { away(far) && prefs.backupJob == null }
            check(far.id !in lib.state.value.onlineOnly && lib.state.value.cloudOnly.getValue(far.id).single().bytes == sample.size.toLong()) { "it isn't there as it was: ${how()}" }
            Thread.sleep(8_000)
            check(fetched.size == 1 && sent().count { far.id in it } == 1 && prefs.downloadOwn.isEmpty() && lib.readQueue().isEmpty() && away(far)) { "it was fetched ${fetched.size} times and sent ${sent().count { far.id in it }} times: ${how()}" }
            check(here(clips[0]) && here(clips[2])) { "one from before left with it: ${how()}" }
            // Settings says how many are left in its row, and has no question about RedGifs any more.
            scenario.onActivity { vm.settingsQuery = "redgifs" }
            scrollTo("On RedGifs only"); scrollTo("Online cache")
            check(device.hasObject(By.text("0 clips"))) { "Settings doesn't say that none is left: ${onScreen()}" }
            check(!device.hasObject(By.text("Save RedGifs videos to"))) { "Settings still asks where RedGifs videos are saved: ${onScreen()}" }
            shot("v13-mode-cloud-space")
            // (The first page has a "Change" of its own. Pressed before that page is there, the tap lands where one of the search results had it: on SFW mode.)
            scenario.onActivity { vm.settingsQuery = "" }
            await("Mode"); check(device.wait(Until.gone(By.text("Hidden tags")), 15_000)) { "the search is still there: ${onScreen()}" }; device.waitForIdle()

            // Everything back: out of the mode.
            press("Change"); await("Phone with cloud backup"); press("Phone"); await("Download 3 clips to this phone?"); press("Download all")
            within({ "not everything came back: ${how()}" }) { clips.all(::here) && ended() && lib.state.value.cloudFiles.isEmpty() }
            check(far.id in lib.state.value.saved && file(far).readBytes().contentEquals(sample)) { "the one from RedGifs didn't come back: ${how()}" }
            lib.delete(listOf(far.id), emptyList(), hide = false)

            // Paused half way, and on again: nothing goes twice.
            stand.held.clear(); stand.folders.clear(); stand.folders += "RedGrab"; stand.uploads.clear(); stand.slow = 4_000
            prefs.autoState = null; File(app.filesDir, "cloud-seals.tsv").delete()
            scenario.onActivity { vm.settingsPage = SettingsGroup.Backup; vm.askAllToCloud(); vm.confirmToCloud() }
            within({ "nothing goes up: ${how()}" }) { sent().isNotEmpty() }
            scrollTo("In progress"); press("Pause"); await("Paused")
            Thread.sleep(6_000)
            val n = sent().size
            check(n < 4 && prefs.backupJob != null) { "it didn't stop half way: ${how()}" }
            Thread.sleep(6_000)
            check(sent().size == n) { "it goes on though paused: ${how()}" }
            shot("v13-paused")
            stand.slow = 0
            press("Resume")
            within({ "it doesn't go on: ${how()}" }) { clips.all(::away) && ended() }
            check(sent().size == sent().toSet().size && sent().size == 4) { "something went up twice: ${how()}" }
            scenario.onActivity { vm.fromCloud(clips.map { it.id }) }
            within({ "they didn't come back at the end: ${how()}" }) { clips.all(::here) && ended() }
            Log.i("RedGrabTest", "cloud only: ${stand.uploads.size} uploads, ${stand.reads.size} reads")
        } finally {
            BackupJob.stop(app)
            scenario.onActivity { vm.closePlayer(); vm.settingsQuery = ""; if (vm.sfw) vm.changeSfw(false); vm.keepAsk = null; vm.cloudMoveAsk = null; vm.keepShown = false; vm.setKeep(Keep.Phone); vm.filter = Filter.Saved; vm.changePlayerInfo(infoBefore) }
            BackupJob.connect = connect
            AutoState.quiet = AutoState.QUIET; StayOnPhone.ms = 10 * 60_000L; CloudFill.free = CloudFill.FREE
            DownloadWorker.stop(app); DownloadWorker.clear(app); DownloadWorker.clientForTests = null; prefs.syncWifiOnly = wifiBefore
            runCatching { lib.delete(listOf(far.id), emptyList(), hide = false) }
            listOf(CloudTask.MOVE, CloudTask.FETCH, CloudTask.TRASH).forEach { lib.dropTasks(it, lib.tasks(it)) }
            lib.setStay(lib.state.value.stays.keys, null)
            lib.store.deleteCloudOnly(lib.state.value.cloudFiles.keys.toList())
            lib.reloadAfterRestore()
            forgetPassword()
            prefs.cloudRefresh = null; prefs.cloudUser = null; prefs.autoState = null; prefs.autoBackupWifi = true; prefs.cloudListDue = false; prefs.uploadsPaused = false
            prefs.lastBackup = null; prefs.lastBackupFailed = null
            clips.forEach { file(it).delete() }
            prefs.folderUri = folderBefore; prefs.folderLabel = labelBefore
            lib.rescan(); lib.measure()
            scenario.onActivity { vm.settingsPage = null; vm.onResume() }
        }
    }

    /** A stand-in for Elgiganten Cloud that keeps what it is sent (by path under Archive) and can lose its connection or damage a file. */
    private class CloudStand {
        val held = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        val folders = java.util.concurrent.CopyOnWriteArraySet<String>(listOf("RedGrab"))
        val uploads = java.util.concurrent.CopyOnWriteArrayList<String>()
        @Volatile var offline: (String) -> Boolean = { false }
        @Volatile var spoil: (String) -> Boolean = { false }
        /** Listed, but not handed out. */
        @Volatile var refuse: (String) -> Boolean = { false }
        /** The files that were asked for, by path; how long each upload takes. */
        val reads = java.util.concurrent.CopyOnWriteArrayList<String>()
        @Volatile var slow = 0L
        /** Where each request for the rest of a file started. */
        val rests = java.util.concurrent.CopyOnWriteArrayList<Long>()
        @Volatile private var pending = ""
        private val store = object : CloudStore {
            override var cloudAccess: String? = "A"; override var cloudAccessExp: Long = System.currentTimeMillis() / 1000 + 36000
            override var cloudRefresh: String? = "R"; override var cloudTokenUrl: String? = null; override var cloudUser: String? = "u1"
        }
        private fun parent(p: String) = p.substringBeforeLast('/', "")
        private fun listing(dir: String) = "<folder><folders>" +
            (folders + held.keys).flatMap { p -> generateSequence(if (p in folders) p else parent(p), ::parent).takeWhile { it.isNotEmpty() } }.filter { it.isNotEmpty() && parent(it) == dir }.distinct().joinToString("") { "<folder name=\"${it.substringAfterLast('/')}\"/>" } +
            "</folders><files>" + held.filterKeys { parent(it) == dir }.map { (k, v) ->
                "<file name=\"${k.substringAfterLast('/')}\"><currentRevision><state>COMPLETED</state><size>${v.size}</size><md5>${ElgigantenCloud.md5(v.inputStream())}</md5></currentRevision></file>" }.joinToString("") + "</files></folder>"
        private val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val sent = req.body?.let { b -> okio.Buffer().also { b.writeTo(it) }.readByteArray() } ?: ByteArray(0)
            val path = req.url.pathSegments.drop(4).joinToString("/")
            if (req.url.encodedPath != "/files/v1/allocate" && offline(path)) throw java.net.SocketException("cut")
            val (code, bytes) = when {
                req.url.encodedPath == "/files/v1/allocate" -> {
                    pending = org.json.JSONObject(String(sent)).getString("path").removePrefix("/jfs/Jotta/Archive/")
                    if (offline(pending)) throw java.net.SocketException("cut")
                    200 to """{"state":"INCOMPLETE","upload_url":"https://up.jottacloud.com/u","resume_pos":0}""".toByteArray()
                }
                req.url.host == "up.jottacloud.com" -> { if (slow > 0) Thread.sleep(slow); uploads += pending; held[pending] = if (spoil(pending)) ByteArray(sent.size) else sent; 201 to "{}".toByteArray() }
                req.url.queryParameter("mkDir") == "true" -> { folders += path; 200 to "<folder/>".toByteArray() }
                req.url.queryParameter("dl") == "true" -> (if (held.remove(path) != null) 200 else 404) to ByteArray(0)
                req.url.queryParameter("dlDir") == "true" -> { folders.removeIf { it == path || it.startsWith("$path/") }; held.keys.removeIf { it.startsWith("$path/") }; 200 to ByteArray(0) }
                req.url.queryParameter("mode") == "bin" -> {
                    val from = req.header("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    val all = held[path].takeIf { !refuse(path) && req.header("Authorization") == "Bearer A" }
                    if (from > 0) rests += from.toLong()
                    reads += path
                    if (all == null) 404 to ByteArray(0) else if (from > 0) 206 to all.copyOfRange(from, all.size) else 200 to all
                }
                req.method == "GET" -> 200 to listing(path).toByteArray()
                else -> 404 to ByteArray(0)
            }
            okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("x")
                .body(okhttp3.ResponseBody.Companion.run { bytes.toResponseBody(null) }).build()
        }.build()
        fun cloud(folder: String = ElgigantenCloud.FOLDER) = ElgigantenCloud(store, http, folder)
    }

    /**
     * "Make smaller", from the selection's menu to the files: every level says what it would free and what it leaves
     * alone; a clip that is small already is never converted; each result is shown against its original and replaces it
     * only after a Yes; a clip its site no longer has is asked about even when "for all selected" was ticked; what
     * would be converted is listed with what each frees; and the next time, what was made smaller is left alone and only
     * the file that changed is read again. The sizes and the picture's likeness are this emulator's
     * (software H.265); on the owner's phone they are only seen there.
     */
    @Test fun clipsAreMadeSmallerOnlyWhereItPaysAndAfterALookAtEach() = withApp { scenario, vm, mine ->
        fun within(what: () -> String, ms: Long = 180_000, ok: () -> Boolean) = check((1..(ms / 250).toInt()).any { ok() || run { Thread.sleep(250); false } }) { what() }
        val lib = app.library
        val folderBefore = lib.prefs.folderUri; val labelBefore = lib.prefs.folderLabel
        val low = File(app.cacheDir, "samples/low.mp4").apply { parentFile!!.mkdirs() }
        val fat = File(app.cacheDir, "samples/fat.mp4")
        // Three saved videos: two that carry far more data than their picture needs (the second no longer on its site), and one that is small already.
        val first = mine[1]; val gone = mine[4]; val small = mine[7]
        val all = listOf(first, gone, small)
        fun file(c: Clip) = File(PrivateDocs.dir(app), Quality.HD.fileName(c.id))
        fun state() = Smaller.state.value
        val keptReads = File(app.filesDir, "smaller-known.tsv")
        try {
            keptReads.delete()
            lib.prefs.folderUri = PrivateDocs.TREE
            lib.prefs.folderLabel = "Inside the app"
            InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { input -> low.outputStream().use { input.copyTo(it) } }
            // The picture keeps its size, so the sample has to be one this device's H.265 encoders take (an emulator's stops at a small one).
            val encoders = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(Smaller.MIME, true) } }
            val known = encoders.mapNotNull { i -> i.getCapabilitiesForType(Smaller.MIME).videoCapabilities?.let { i to it } }
            val takes = known.map { it.second }
            val said = known.joinToString { (i, c) -> "${if (i.isHardwareAccelerated) "hardware" else "software"} ${c.supportedWidths.lower}..${c.supportedWidths.upper} × ${c.supportedHeights.lower}..${c.supportedHeights.upper}" }
            val size = listOf(320 to 568, 288 to 512, 252 to 448, 216 to 384, 180 to 320).firstOrNull { (w, h) -> takes.any { it.isSizeSupported(h, w) } }
                ?: error("no H.265 encoder here takes even 320×180: $said")
            Log.i("RedGrabTest", "smaller: H.265 encoders here: $said; the sample's picture is ${size.first}×${size.second}")
            val pixels = size.first.toLong() * size.second
            oversized(low, fat, 6_000_000, size.takeIf { it != (320 to 568) })
            val big = fat.length()
            check(big > low.length() * 4) { "the oversized sample came out at $big B from ${low.length()} B" }
            fat.copyTo(file(first), overwrite = true); fat.copyTo(file(gone), overwrite = true); low.copyTo(file(small), overwrite = true)
            lib.setOnline(gone.id, false)
            lib.measure()

            // From the selection's menu.
            scenario.onActivity { vm.selection = all.mapTo(HashSet()) { it.id } }
            (look(By.desc("More")) ?: error("no menu for the selection; on screen: ${onScreen()}")).click()
            await("Make smaller…")
            device.findObject(By.text("Make smaller…")).click()
            await("Start")
            val ready = state()
            check(ready.phase == Smaller.Phase.Ready && ready.items.map { it.clip.id }.toSet() == all.map { it.id }.toSet()) { "looked at ${ready.items.size} of 3, ${ready.phase}" }
            check(ready.read == 3 && keptReads.exists()) { "the first look read ${ready.read} of 3 files; kept: ${keptReads.exists()}" }
            val f = ready.items.first { it.clip.id == first.id }.facts ?: error("the file wasn't read")
            check(f.bytes == big && f.width.toLong() * f.height == pixels && f.mime == "video/avc" && f.seconds in 1.5..2.6 && f.fps in 10.0..65.0 && f.videoBytes in 1..big) { "the file was read as $f" }
            check(ready.items.first { it.clip.id == gone.id }.irreplaceable && ready.items.none { it.clip.id != gone.id && it.irreplaceable }) { "which clip can't be fetched again isn't known" }
            Smaller.Level.entries.forEach { l ->
                val x = Smaller.sum(ready.items, l)
                check(x.convert == 2 && x.ask == 1 && x.now == big * 2 && x.after < x.now && x.left == mapOf(Smaller.Why.Small to 1)) { "${l.label} would convert ${x.convert}, ask about ${x.ask}, leave ${x.left}" }
            }
            check(device.hasObject(By.textContains("2 of 3 clips")) && device.hasObject(By.textContains("1 already small")) && device.hasObject(By.textContains("1 can't be downloaded again"))) {
                "the question doesn't say what is converted and what is left; on screen: ${onScreen()}" }
            check(Smaller.Level.entries.all { device.hasObject(By.text(it.label)) } && device.findObjects(By.textContains("frees about")).size == 3) { "the levels don't say what they free; on screen: ${onScreen()}" }
            // Under the levels, the two that would be converted, each with what it frees, in an order to choose.
            check(device.hasObject(By.text("Most freed")) && device.hasObject(By.text("Largest")) && device.hasObject(By.text("All")) &&
                device.findObjects(By.textStartsWith("\u2212")).size == 2) { "the clips aren't listed with what each frees; on screen: ${onScreen()}" }
            device.findObject(By.text("Light")).click()
            Thread.sleep(600)
            shot("v13-smaller-levels")
            device.findObject(By.text("Start")).click()

            // The first result, against its original: nothing is replaced before the answer.
            within({ "no result was shown: ${state().copy(items = emptyList())}; on screen: ${onScreen()}" }) { state().ask != null || state().phase == Smaller.Phase.Done }
            val ask = state().ask ?: error("the run ended without asking: left ${state().left}, ${state().message}; the log: " +
                AppLog.read().lines().filter { "smaller" in it || "came out as" in it || "Exception" in it }.takeLast(5).joinToString(" | ") { it.take(240) })
            check(ask.clip.id == first.id && !ask.irreplaceable && ask.more == 1 && ask.before == big && ask.after == ask.made.length() && ask.after <= big * 0.8 && ask.db >= Smaller.FLOOR_DB) {
                "asked about ${if (ask.clip.id == first.id) "the first" else "another"}: ${ask.before} -> ${ask.after} B, ${ask.db} dB, ${ask.more} more" }
            check(file(first).length() == big && file(gone).length() == big) { "a file was replaced before the answer" }
            await("Replace the original?")
            check(device.hasObject(By.text("For all selected (1 more)")) && device.hasObject(By.text("Yes")) && device.hasObject(By.text("No")) && device.hasObject(By.text("Cancel"))) {
                "the question lacks its answers; on screen: ${onScreen()}" }
            Thread.sleep(2000)
            shot("v13-smaller-review")
            device.findObject(By.text("Original")).click(); Thread.sleep(1200)
            device.findObject(By.text("Smaller")).click(); Thread.sleep(600)
            check(state().ask?.made == ask.made && file(first).length() == big) { "looking at the original changed something" }
            val made = ask.after
            val db = ask.db
            device.findObject(By.text("For all selected (1 more)")).click()
            device.findObject(By.text("Yes")).click()

            // The second can't be fetched again: asked about although "for all selected" was ticked, and here kept.
            within({ "the clip that is only on this phone wasn't asked about: ${state().copy(items = emptyList())}" }) { state().ask?.clip?.id == gone.id || state().phase == Smaller.Phase.Done }
            val second = state().ask ?: error("the run ended without asking about the clip that is only on this phone: left ${state().left}")
            check(second.irreplaceable && second.more == 0) { "asked as if it could be fetched again" }
            check(file(first).length() == made) { "the first wasn't replaced after Yes: ${file(first).length()} B" }
            within({ "the question doesn't say the clip is only on this phone; on screen: ${onScreen()}" }, 20_000) { device.hasObject(By.text("Can't be downloaded again")) && !device.hasObject(By.textStartsWith("For all selected")) }
            device.findObject(By.text("No")).click()
            within({ "the run didn't end: ${state().copy(items = emptyList())}" }) { state().phase == Smaller.Phase.Done }
            val end = state()
            check(end.replaced == 1 && end.freed == big - made && end.left == mapOf(Smaller.Why.Small to 1, Smaller.Why.Declined to 1) && end.message == null) {
                "replaced ${end.replaced}, freed ${end.freed}, left ${end.left}, ${end.message}" }
            within({ "the end doesn't say what was done; on screen: ${onScreen()}" }, 20_000) { device.hasObject(By.textStartsWith("Made 1 smaller · freed ${Format.size(big - made)}")) }
            shot("v13-smaller-done")

            // The files: one replaced by an H.265 file of the same picture size and length with its sound, the others as they were.
            check(file(gone).length() == big && file(small).length() == low.length()) { "a file that should have stayed was changed" }
            val now = Smaller.probe(app, lib.localFile(first)!!.first) ?: error("the new file can't be read")
            check(now.bytes == made && now.mime == Smaller.MIME && now.width.toLong() * now.height == pixels && kotlin.math.abs(now.seconds - f.seconds) < 0.3) { "the new file was read as $now (the original: $f)" }
            check(ClipExporter.hasSound(file(first)) == ClipExporter.hasSound(fat)) { "the sound didn't come along" }
            // Nothing in the new file but the clip: the sample still carries the room its writer left empty.
            val rest = now.bytes - now.videoBytes
            check(rest in 0..150_000) { "the new file carries $rest B that isn't its picture" }
            val name = Quality.HD.fileName(first.id)
            val rows = lib.smallerRows()
            check(rows.keys == setOf(name) && rows.getValue(name).let { it.level == Smaller.Level.Light.ordinal && it.before == big && it.after == made }) { "what was made smaller wasn't noted: ${rows.size} rows" }
            check(vm.state.value.sizes[first.id] == made) { "the library still counts the old size" }
            check(PrivateDocs.dir(app).list().orEmpty().none { it.endsWith(".new") || it.endsWith(".old") } && !File(app.cacheDir, "smaller").exists()) { "something of the run was left behind" }
            device.findObject(By.text("OK")).click()

            // Asked again: what was made smaller is left alone, at every level.
            scenario.onActivity { vm.makeSmaller(all.map { it.id }) }
            within({ "the second look didn't finish: ${state().phase}" }) { state().phase == Smaller.Phase.Ready }
            check(state().read == 1) { "the second look read ${state().read} files again; only the one made smaller changed" }
            Smaller.Level.entries.forEach { l ->
                val x = Smaller.sum(state().items, l)
                check(x.convert == 1 && x.left == mapOf(Smaller.Why.Small to 1, Smaller.Why.Before to 1)) { "asked again, ${l.label} would convert ${x.convert} and leave ${x.left}" }
            }
            within({ "the question doesn't say what was made smaller before; on screen: ${onScreen()}" }, 20_000) { device.hasObject(By.textContains("1 made smaller before")) }
            device.findObject(By.text("Cancel")).click()
            Log.i("RedGrabTest", "smaller: a ${big / 1024} KB clip (${"%.1f".format(f.videoBytes * 8 / f.seconds / 1_000_000)} Mbit/s, ${(f.bytes - f.videoBytes) / 1024} KB of it not picture) became ${made / 1024} KB " +
                "(${rest / 1024} KB not picture; Light said about ${Smaller.estimate(Smaller.Level.Light, f) / 1024} KB) at ${"%.1f".format(db)} dB after a Yes; " +
                "the one that is only on this phone was asked about by itself and kept; the small one (${low.length() / 1024} KB) was never converted; asked again, the one made smaller is left alone and only its file was read again")
        } finally {
            Smaller.stop()
            Thread.sleep(500)
            Smaller.answer(Smaller.Reply.Cancel, false)
            (1..40).any { !Smaller.busy || run { Thread.sleep(250); false } }
            Smaller.clear()
            scenario.onActivity { vm.smallerShown = false; vm.selection = emptySet() }
            all.forEach { file(it).delete() }
            low.delete(); fat.delete()
            lib.forgetFiles(all.map { Quality.HD.fileName(it.id) })
            lib.store.deleteSmaller(lib.store.smaller().map { it.name })
            keptReads.delete()
            lib.store.deleteOnlineChecks(lib.onlineChecks().keys.toList())
            lib.prefs.folderUri = folderBefore; lib.prefs.folderLabel = labelBefore
            lib._state.update { it.copy(online = emptyMap(), sizes = emptyMap()) }
        }
    }

    /**
     * "Battery used" (Settings): a minute of a playing clip is counted as watching clips, with the time, the processor time and
     * the video's, the work beside it on its own line, and the page and the copied text hold it. An emulator is always on its
     * charger, where nothing is counted: it is told it isn't, and what its battery says then is no measure of anything.
     */
    @Test fun batteryIsCountedByActivity() = withApp { scenario, vm, mine ->
        val book = BatteryUse.book ?: error("the app started without its battery figures")
        fun line(k: BatteryUse.Kind) = book.table(1).lines.firstOrNull { it.kind == k }
        try {
            device.executeShellCommand("dumpsys battery unplug")
            val feed = feed(mine).also { it[0] = playable(it[0]) }
            scenario.onActivity { vm.showOnline(feed) }
            tab("Online"); await("For you")
            // The charger is looked at a second after Android tells of it.
            Thread.sleep(3_000)
            BatteryUse.clear()
            Thread.sleep(12_000)
            val list = (line(BatteryUse.Kind.Still)?.ms ?: 0) + (line(BatteryUse.Kind.Moving)?.ms ?: 0)
            check(list in 8_000..40_000 && book.table(1).charging == 0L) { "12 s of the list were counted as $list ms, ${book.table(1).charging} ms of it on the charger" }
            scenario.onActivity { vm.openOnlinePlayer(feed, 0) }
            await("WhatsApp")
            // Something at work beside it: its own time, and the clip's isn't less for it.
            val done = kotlinx.coroutines.runBlocking { BatteryUse.during(BatteryUse.Kind.PictureCheck, clips = 12) { val end = android.os.SystemClock.uptimeMillis() + 3_000; var n = 0L; while (android.os.SystemClock.uptimeMillis() < end) n++; n } }
            Thread.sleep(57_000)
            val clip = line(BatteryUse.Kind.Clip) ?: error("no line for watching clips: ${book.table(1).lines.map { it.kind }}")
            check(clip.ms in 55_000..150_000) { "a minute of a clip was counted as ${clip.ms} ms" }
            check((clip.cpu ?: 0) in 100..clip.ms * Runtime.getRuntime().availableProcessors()) { "a minute of a clip took ${clip.cpu} ms of the processor" }
            check((clip.video ?: 0) in 20_000..clip.ms) { "of ${clip.ms} ms of a clip ${clip.video} ms were counted as playing" }
            val work = line(BatteryUse.Kind.PictureCheck) ?: error("no line for the work beside it")
            check(done > 0 && work.done == 12L && work.ms in 2_900..20_000 && (work.cpu ?: 0) > 300) { "3 s of work were counted as ${work.ms} ms, ${work.cpu} ms of the processor, ${work.done} done" }
            check((line(BatteryUse.Kind.Still)?.ms ?: 0) + (line(BatteryUse.Kind.Moving)?.ms ?: 0) <= list + 30_000) { "the list went on being counted under the clip" }
            scenario.onActivity { vm.closePlayer() }
            // Settings finds the row, and the row opens the page.
            tab("Settings"); await("Accounts")
            for (word in listOf("power", "usage", "drain")) {
                scenario.onActivity { vm.settingsQuery = word }
                check(look(By.textStartsWith("Battery used")) != null) { "the search for \"$word\" doesn't find it; ${onScreen()}" }
            }
            look(By.textStartsWith("Battery used"))!!.click()
            await("14 days"); await("Watching clips"); await("Copy"); await("Clear")
            shot("v15-battery")
            val text = BatteryUse.report(app)
            check("Watching clips: " in text && "Picture check: " in text && "Last looks" in text) { "the text to copy lacks something: ${text.length} letters" }
            check(feed.none { it.id in text || it.user in text }) { "a clip or a creator is named in the text" }
            check("Watching clips: " in BugReport.details(app)) { "the problem report has nothing of it" }
            // What a look at the phone costs here; the owner's phone writes its own down (in the copied text).
            val phone = PhoneMeters(app); repeat(20) { phone.phone() }
            val wall = android.os.SystemClock.elapsedRealtimeNanos(); val cpu = android.os.Debug.threadCpuTimeNanos()
            repeat(50) { phone.phone() }
            val each = (android.os.SystemClock.elapsedRealtimeNanos() - wall) / 50_000.0; val own = (android.os.Debug.threadCpuTimeNanos() - cpu) / 50_000.0
            Log.i("RedGrabTest", "battery: a minute of a clip ${clip.ms} ms, processor ${clip.cpu} ms, video ${clip.video} ms; a look at the phone %.0f µs, %.0f µs of it the app's; Android's own counts: ".format(each, own) + (phone.counts()?.keys ?: "no answer"))
            device.pressBack()
            check(device.wait(Until.gone(By.text("14 days")), 10_000) && look(By.textStartsWith("Battery used")) != null) { "Back didn't return to Settings; ${onScreen()}" }
        } finally {
            device.executeShellCommand("dumpsys battery reset")
            BatteryUse.clear()
            scenario.onActivity { vm.closePlayer(); vm.settingsQuery = ""; vm.settingsPage = null }
        }
    }

    /**
     * "Compare formats" makes a clip again with each encoder the device has and measures what comes out against the
     * original: every try ends in a size and a likeness or in a reason, and H.264 (which every device has) is measured.
     * What the numbers are on the owner's phone is only seen there; this shows that the trial runs and measures.
     */
    @Test fun formatsAreCompared() {
        val src = File(app.cacheDir, "samples/detail.mp4").apply { parentFile!!.mkdirs() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("detail.mp4").use { input -> src.outputStream().use { input.copyTo(it) } }
        try {
            kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(12 * 60_000L) { FormatTrial.run(app, listOf(Uri.fromFile(src)), seconds = 2, shares = listOf(0.6f, 0.3f)) } }
            val t = FormatTrial.state.value
            check(!t.running && t.message == null) { "the trial ended with: ${t.message}" }
            check(t.encoders.any { it.codec == FormatTrial.Codec.H264 }) { "no H.264 encoder found: ${t.encoders.map { it.label }}" }
            check(t.samples.size == 1 && t.samples[0].bytes > 10_000 && t.samples[0].width == 320 && t.samples[0].height == 568) { "the original was read as ${t.samples}" }
            check(t.lines.size == t.encoders.size * 2) { "${t.lines.size} tries for ${t.encoders.size} encoders" }
            val measured = t.lines.filter { it.note == null }
            check(measured.all { it.bytes > 1_000 && it.db in 15.0..99.0 && it.ms > 0 }) { "a try without a sensible result: ${measured.map { "${it.bytes} B ${it.db} dB" }}" }
            val h264 = measured.filter { it.encoder.codec == FormatTrial.Codec.H264 }
            check(h264.isNotEmpty()) { "H.264 wasn't measured: ${t.lines.filter { it.encoder.codec == FormatTrial.Codec.H264 }.map { it.note }}" }
            // The picture that comes out is the original's (not a black or shifted one): well above what unrelated pictures give.
            check(h264.maxOf { it.db } > 24.0) { "H.264 came out at ${h264.map { it.db }} dB" }
            check(!File(app.cacheDir, "formats").exists()) { "the tries were left in the cache" }
            val text = FormatTrial.report(t, "test")
            check("Clip 1: 320×568" in text && "H.264" in text) { "the report doesn't hold the results" }
            Log.i("RedGrabTest", "formats: " + t.encoders.joinToString(", ") { it.label } + "; " + measured.size + " of " + t.lines.size + " tries measured" +
                t.lines.filter { it.note != null }.map { it.encoder.label + " " + it.note }.distinct().let { if (it.isEmpty()) "" else " (" + it.joinToString("; ") + ")" })
            Log.i("RedGrabTest", "formats, original " + t.samples[0].bytes + " B: " + measured.joinToString(", ") {
                it.encoder.label + " " + (it.share * 100).toInt() + "% → " + (it.bytes * 100 / t.samples[0].bytes) + "% of it, " + "%.1f".format(it.db) + " dB, " + it.ms + " ms" })
        } finally { src.delete() }
    }

    // ---- Dislike ------------------------------------------------------------------------------------------------------

    /**
     * What the picture check would see of clip [id] if it scores [z] on the trained line for [concept]: made up from that line itself, so
     * that any numbers it comes with will do. Beside that it is like no other clip.
     */
    private fun scoring(id: String, concept: String, z: (Cuts) -> Float): FloatArray {
        val l = LookHeads.read(app.assets.open(LookHeads.NUMBERS).use { it.readBytes() }, app.assets.open(LookHeads.ABOUT).use { it.reader().readText() }).trained(concept)!!
        fun FloatArray.dot(o: FloatArray) = indices.sumOf { this[it].toDouble() * o[it] }
        val long = kotlin.math.sqrt(l.w.dot(l.w)); val a = FloatArray(l.w.size) { (l.w[it] / long).toFloat() }
        val r = Random(id.hashCode()); val b = FloatArray(a.size) { r.nextFloat() - .5f }; val along = b.dot(a); for (i in b.indices) b[i] -= (along * a[i]).toFloat()
        val wide = kotlin.math.sqrt(b.dot(b)); val c = ((z(l.cuts) + l.offset) / long).coerceIn(-1.0, 1.0); val s = kotlin.math.sqrt(1 - c * c)
        return FloatArray(a.size) { (c * a[it] + s * b[it] / wide).toFloat() }
    }

    /**
     * Dislike from end to end, with a stand-in for the picture check: what is described goes from the list, what may be it is
     * blurred and says why, showing that one and calling it wrong, which teaches the description, "Undo", what was hidden and why, the clip
     * view's button, the lists in Settings, and hidden tags while RedGifs can't be reached. Nothing is downloaded.
     */
    @Test fun whatIsDislikedGoesFromTheOnlineLists() = withApp { scenario, vm, mine ->
        val lib = app.library; val rulesBefore = lib.dislikes.now(); val tagsBefore = lib.prefs.hiddenTags; val toldBefore = lib.judged.now().told
        fun within(what: String, ms: Long = 30_000, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { check(System.currentTimeMillis() < end) { "$what; list ${vm.discover.items.map { it.id }}, hidden ${vm.discover.out}, rules ${vm.dislikes.list.map { it.key }}, on screen: ${onScreen()}" }; Thread.sleep(150) } }
        fun ids() = vm.discover.items.map { it.id.removePrefix("online").toInt() }
        val clips = (0 until 9).map { sample(it, "online", emptySet()) }.map { if (it.id == "online0" || it.id == "online4") playable(it) else it }
        val feed = Feed.Tags(listOf("Sunrise")); val other = Feed.Tags(listOf("Dancing"))
        fun open() = scenario.onActivity {
            for ((f, l) in listOf(other to clips.takeLast(1), feed to clips)) {
                vm.pageCache.put(vm.pageCache.key(f, OnlineOrder.Trending, 1, null, vm.pageSalt(vm.discover.copy(feed = f))), OnlinePage(l, 1, 1)); vm.openFeed(f, OnlineOrder.Trending)
            }
        }
        try {
            PictureCheck.forTests = object : Looker {
                // (The one that is disliked can't be read: the description learns nothing from it, and the others score what they are said to.)
                override suspend fun picture(c: Clip) = if (c.id == "online0") null else scoring(c.id, DislikeWords.BLACK_MAN) { when (c.id) { "online3", "online5" -> it.sure + .5f; "online4" -> (it.doubt + it.sure) / 2; else -> it.no - 2 } }
                override suspend fun moments(c: Clip): List<FloatArray> = emptyList()
                override suspend fun sentence(s: String): FloatArray? = null
            }
            scenario.onActivity { lib.dislikes.change { Dislikes() }; lib.judged.change { it.copy(told = emptyList()) }; vm.takeDislikes(); vm.hiddenTags.forEach(vm::unhideTag) }
            open(); tab("Online")
            within("the list isn't there") { ids() == (0..8).toList() }
            check(!vm.gate.on) { "pictures are looked at although nothing is disliked" }

            // One clip is picked (a long press does this): the bar has the button, and the question offers the kinds, the tags and the creator.
            scenario.onActivity { vm.toggleOnlinePick("online0") }
            await("1 selected")
            (look(By.desc("Dislike")) ?: error("no Dislike for a picked clip; on screen: ${onScreen()}")).click()
            await("What don't you want to see?"); await("Interracial"); await("#" + clips[0].tags.first()); await("Only this clip")
            check(vm.onlinePicked.isEmpty() && vm.disliking?.any == false) { "something is ticked from the start" }
            tab("Black men")
            within("the chip wasn't taken") { vm.disliking?.wants?.size == 1 }
            shot("v14-dislike-question")
            tab("Hide")
            within("the clip is still there") { 0 !in ids() && vm.dislikes.kinds.size == 1 && vm.disliking == null }
            // The message says so for a few seconds and takes it back.
            (device.wait(Until.findObject(By.text("Undo")), 7_000) ?: error("no Undo; on screen: ${onScreen()}")).click()
            within("Undo didn't bring it back") { ids() == (0..8).toList() && vm.dislikes.isEmpty }

            // Again, and the list from its start: what is surely that kind isn't in it, what may be is blurred.
            scenario.onActivity { vm.dislike(vm.discover.items.first(), listOf(DislikeWords.of(DislikeWords.BLACK_MAN))) }
            open()
            within("the kind is still in the list") { ids() == listOf(1, 2, 4, 6, 7, 8) && vm.checkOf(clips[4]) is ClipCheck.Doubtful && vm.checkOf(clips[8]) == ClipCheck.Fine }
            check(vm.discover.hidden == 3) { "${vm.discover.hidden} hidden instead of 3" }
            fresh()
            val blurred = look(By.descContains("Blurred: Black men")) ?: error("no tile says what it is blurred for; on screen: ${onScreen()}")
            shot("v14-dislike-tiles")
            // A tap shows it and does no more: nothing is learned from that. Whether it was wrong can be said from the message, which goes when another clip is opened.
            blurred.click()
            within("the tap didn't show it") { vm.checkOf(clips[4]) == ClipCheck.Fine }
            check(vm.player == null) { "the tap opened the clip as well" }
            check(device.wait(Until.hasObject(By.text("Wrong")), 7_000)) { "the message doesn't ask whether it was wrong; on screen: ${onScreen()}" }
            check(lib.dislikes.now().kinds.single().wrong.isEmpty() && lib.judged.now().told("online4") == null) { "showing it counts as wrong: ${lib.judged.now().told("online4")}" }
            scenario.onActivity { vm.openOnlinePlayer(vm.discover.items, 0) }
            check(device.wait(Until.gone(By.text("Wrong")), 3_000)) { "the message about another clip stays over the one that is open; on screen: ${onScreen()}" }
            // The clip itself asks too. Wrong: it is something else, and the description learns that.
            scenario.onActivity { vm.openOnlinePlayer(vm.discover.items, vm.discover.items.indexOfFirst { it.id == "online4" }) }
            (look(By.text("Wrong")) ?: error("the clip that was blurred doesn't ask whether that was right; on screen: ${onScreen()}")).let { check(look(By.text("Right")) != null) { "no Right; on screen: ${onScreen()}" }; shot("v16-wrong-or-right"); tab("Wrong") }
            await("What is it really?"); await("Something else"); check(!device.hasObject(By.text("Black man"))) { "the kind it was taken for is offered" }
            tab("Drawn"); within("the kind wasn't ticked") { vm.correcting?.kinds == setOf(JudgeKind.Drawn) }
            shot("v16-what-is-it")
            tab("Done")
            within("it wasn't noted") { vm.correcting == null && lib.judged.now().told("online4")?.let { it.right == false && it.kinds == setOf(JudgeKind.Drawn) } == true }
            check(lib.dislikes.now().kinds.single().wrong.map { it.clip } == listOf("online4") && 4 in ids()) { "it wasn't learned: ${lib.dislikes.now().kinds.single().wrong.map { it.clip }}, list ${ids()}" }
            scenario.onActivity { vm.closePlayer() }

            // What was hidden, and why; one of them back.
            fresh()
            (look(By.text(java.util.regex.Pattern.compile(".*[0-9] hidden"))) ?: error("the title doesn't say how much is hidden; on screen: ${onScreen()}")).click()
            await("Hidden · 3")
            shot("v14-dislike-hidden")
            (look(By.text("Show")) ?: error("nothing to put back; on screen: ${onScreen()}")).click()
            within("it isn't back in the list") { vm.discover.hidden == 2 }
            device.pressBack(); device.waitForIdle()

            // The clip view: the button is there for a clip from an online list, and the creator goes with the clip.
            scenario.onActivity { vm.openOnlinePlayer(vm.discover.items, 0) }
            val first = vm.discover.items.first()
            val button = look(By.desc("Dislike")) ?: error("no Dislike in the clip view; on screen: ${onScreen()}")
            shot("v14-dislike-clip")
            button.click(); await("What don't you want to see?")
            tab("This creator"); within("the creator wasn't ticked") { vm.disliking?.creator == true }
            tab("Hide")
            within("the creator's clips are still there") { vm.discover.items.none { it.user == first.user } && vm.dislikes.creators.size == 1 }
            within("the clip view didn't go on") { vm.player?.let { it.ids[it.index] } == vm.discover.items.first().id }
            // Not for a saved clip.
            scenario.onActivity { vm.closePlayer(); vm.openPlayer(listOf(mine[1]), 0) }
            check(look(By.desc("Edit info")) != null) { "the saved clip isn't open; on screen: ${onScreen()}" }
            fresh(); check(!device.hasObject(By.desc("Dislike"))) { "Dislike is offered for a saved clip" }
            scenario.onActivity { vm.closePlayer() }

            // A hidden tag works without RedGifs (there is no route to it here), and is one of the reasons.
            val tag = vm.discover.items.last().tags.first()
            scenario.onActivity { vm.hideTag(tag) }
            within("the tag's clips are still there") { vm.discover.items.none { tag in it.tags } && vm.discover.out.values.any { it.kind == Why.Kind.Tag } }
            check(tag in lib.prefs.hiddenTags) { "the hidden tag wasn't kept" }

            // Settings: both lists.
            bar("Settings")
            scenario.onActivity { vm.settingsQuery = ""; vm.settingsPage = SettingsGroup.Browsing }
            scrollTo("Dislikes"); tab("Dislikes")
            await("Black men"); await("Drawn or animated")
            shot("v14-dislike-settings")
            // (Below the eight kinds: further down than the screen goes.)
            scrollTo(Creators.by(first)!!.label); scrollTo("Picture check"); scrollTo("Corrections")
            lib.judged.now().toldLine().let { check(it.startsWith("1 wrong")) { "collected: $it" }; await(it) }
            shot("v16-dislike-corrections")
            device.pressBack(); device.waitForIdle()
            scrollTo("Dislikes"); tab("Dislikes"); await("Black men")
            val had = vm.discover.hidden
            (look(By.desc("Hide Black men")) ?: error("no switch; on screen: ${onScreen()}")).click()
            within("switched off, it still hides") { vm.dislikes.kinds.isEmpty() && vm.discover.hidden < had && !vm.gate.on }
            // Another of the four is switched on without a clip to start from, and off again.
            (look(By.desc("Hide Men only")) ?: error("no switch for a kind that no clip was disliked for; on screen: ${onScreen()}")).click()
            within("it isn't on") { vm.dislikes.kinds.singleOrNull()?.let { it.label == "Men only" && it.disliked.isEmpty() } == true && vm.gate.on }
            shot("v15-dislike-switches")
            (look(By.desc("Hide Men only")) ?: error("the switch is gone; on screen: ${onScreen()}")).click()
            within("it isn't off") { vm.dislikes.kinds.isEmpty() && !vm.gate.on }
            device.pressBack(); device.waitForIdle()
            scrollTo("Hidden tags"); tab("Hidden tags")
            await("#$tag"); await("Same as RedGifs' blocked tags")
            shot("v14-dislike-tags")
            (look(By.desc("Remove #$tag")) ?: error("the tag can't be taken off; on screen: ${onScreen()}")).click()
            within("the tag still hides") { vm.hiddenTags.isEmpty() && vm.discover.out.values.none { it.kind == Why.Kind.Tag } }
            device.pressBack(); device.waitForIdle()
        } finally {
            scenario.onActivity {
                vm.closePlayer(); vm.disliking = null; vm.correcting = null; vm.hidingShown = null; vm.settingsPage = null; vm.onlinePicked = emptySet()
                lib.dislikes.change { rulesBefore }; lib.judged.change { it.copy(told = toldBefore) }; vm.takeDislikes(); vm.hiddenTags.forEach(vm::unhideTag); tagsBefore.forEach(vm::hideTag)
            }
            PictureCheck.forTests = null
        }
    }

    /** Where the picture check's own file was put on this device ("-e lookPicture"); without it the test is skipped. */
    private fun lookFile(): String = InstrumentationRegistry.getArguments().getString("lookPicture").orEmpty().also { org.junit.Assume.assumeTrue("the picture check's file wasn't handed over", it.isNotEmpty()) }

    /** Puts that file where the app keeps the one it downloads. */
    private fun putLookFile(from: String) {
        val half = LookHalf.Picture; val file = File(app.noBackupFilesDir, "look/${half.file}")
        // Read as the shell reads it: the app itself may not be allowed to.
        file.parentFile!!.mkdirs(); val sum = java.security.MessageDigest.getInstance("SHA-256")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("cat $from")).use { i ->
            java.security.DigestOutputStream(file.outputStream().buffered(), sum).use { i.copyTo(it, 1 shl 16) }
        }
        check(file.length() == half.bytes && sum.digest().joinToString("") { "%02x".format(it) } == half.sha256) { "the file handed over isn't the one the app would download: ${file.length()} bytes" }
        check(PictureCheck.ready(app)) { "the picture check doesn't run on this device: ${android.os.Build.SUPPORTED_ABIS.toList()}" }
    }

    /**
     * The real picture check on a real device: the file the app downloads, the library it runs on, and the picture prepared on the way. A
     * picture drawn here has to come out as the 512 numbers it has on a computer (assets/look-made.bin: ONNX Runtime 1.23.2 with the same
     * file, for the picture and for it upside down). The file is too large for the repository: whoever runs this puts it on the device
     * and says where with "-e lookPicture /data/local/tmp/look-picture-2.onnx" (behaviour-tests.sh does). Without it there is nothing to check.
     */
    @Test fun theRealPictureCheckGivesTheNumbersItHasOnAComputer() {
        val from = lookFile()
        // (Open meanwhile: with the app off the screen the check waits.)
        withApp { _, _, _ ->
            try {
                putLookFile(from)

                // A sky, a sun and two hills, in whole numbers, so that it is the same picture everywhere.
                val side = 300; val hills = IntArray(side * side) { i ->
                    val x = i % side; val y = i / side
                    opaque(when {
                        y > 200 + x * x / 1500 -> 0x284E34
                        y > 170 + (x - 90) * (x - 90) / 400 -> 0x467846
                        (x - 210) * (x - 210) + (y - 80) * (y - 80) < 1024 -> 0xFFECAA
                        else -> (90 + y / 3 shl 16) or (140 + y / 4 shl 8) or (230 - y / 5)
                    })
                }
                val over = IntArray(hills.size) { hills[(side - 1 - it / side) * side + it % side] }
                val numbers = java.nio.ByteBuffer.wrap(InstrumentationRegistry.getInstrumentation().context.assets.open("look-made.bin").use { it.readBytes() }).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                val known = List(2) { FloatArray(512).also(numbers::get) }
                fun dot(p: FloatArray, q: FloatArray) = p.indices.sumOf { p[it].toDouble() * q[it] }
                fun alike(p: FloatArray, q: FloatArray) = dot(p, q) / kotlin.math.sqrt(dot(p, p) * dot(q, q))
                val looker = PictureCheck.of(app); val took = ArrayList<Long>()
                val found = listOf(hills, over).mapIndexed { i, px ->
                    val png = File(app.cacheDir, "samples/made$i.png").apply { parentFile!!.mkdirs() }
                    png.outputStream().use { Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
                    val clip = sample(0, "online", emptySet()).copy(id = "made$i", thumb = Uri.fromFile(png).toString())
                    // (Null is "not now": a busy emulator may have to make room first.)
                    var v: FloatArray? = null; val end = System.currentTimeMillis() + 180_000
                    while (v == null) {
                        val t = System.nanoTime(); v = kotlinx.coroutines.runBlocking { looker.picture(clip) }; took += (System.nanoTime() - t) / 1_000_000
                        if (v == null) {
                            check(System.currentTimeMillis() < end) { "no numbers for the picture; memory: ${android.app.ActivityManager.MemoryInfo().also { app.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.run { "$availMem free, $threshold is little" }}" }
                            Thread.sleep(5_000)
                        }
                    }
                    v
                }
                val own = found.indices.map { alike(found[it], known[it]) }; val crossed = found.indices.map { alike(found[it], known[1 - it]) }
                Log.i("RedGrabTest", "picture check: ${own.joinToString { "%.5f".format(it) }} like the computer's, ${crossed.joinToString { "%.3f".format(it) }} like the other picture's; ${took.joinToString()} ms")
                // (Another processor rounds otherwise: .9986 where it has AVX2 and nothing newer.)
                check(own.all { it > 0.995 } && crossed.all { it < 0.97 }) { "the numbers are off: $own like the computer's, $crossed like the other picture's" }
            } finally { kotlinx.coroutines.runBlocking { LookModel.remove(app) } }
        }
    }

    /**
     * The whole of it on the real list: RedGifs' "Newest" with "Unseen", as a visitor without an account, by the four main descriptions
     * and the real model (handed over as above). At no moment while it is scrolled may a tile be there to see that wasn't looked at.
     * What it notes, and what it says when it fails, are counts and times; no picture is taken of the screen, nor its texts read.
     * If RedGifs doesn't let this device in, the test says so and is skipped.
     */
    @Test fun newestIsCheckedBeforeItIsSeen() {
        val from = lookFile()
        withApp { scenario, vm, _ ->
            val lib = app.library; val rulesBefore = lib.dislikes.now(); val unseenBefore = vm.unseenOnly; val closed = redGifsClientForTests
            fun note(what: String) = Log.i("RedGrabTest", "newest, checked first: $what")
            fun skip(why: String): Nothing { note("skipped, $why"); throw org.junit.AssumptionViolatedException(why) }
            fun <T> main(what: () -> T): T { var r: Result<T>? = null; scenario.onActivity { r = runCatching(what) }; return r!!.getOrThrow() }
            fun tiles(): List<Clip> { val at = vm.onlineGrid.layoutInfo.visibleItemsInfo.mapNotNullTo(HashSet()) { it.key as? String }; return vm.discover.items.filter { it.id in at } }

            val ua = android.webkit.WebSettings.getDefaultUserAgent(app)
            val pass = try {
                RedGifsApi.clientFor(ua).newCall(okhttp3.Request.Builder().url("https://api.redgifs.com/v2/auth/temporary").build()).execute().use { r ->
                    if (r.isSuccessful) org.json.JSONObject(r.body!!.string()).getString("token") else skip("RedGifs refused a visitor: HTTP ${r.code}") }
            } catch (e: java.io.IOException) { skip("RedGifs gave no answer: ${e.javaClass.simpleName}") }

            // What was on screen, what of it was there to see, and what of that hadn't been looked at: noted at every frame.
            val met = HashSet<String>(); val open = HashSet<String>(); val early = HashSet<String>(); var frames = 0
            val watch = android.view.ViewTreeObserver.OnDrawListener {
                val now = tiles(); if (now.isNotEmpty()) frames++
                for (c in now) { met += c.id; if (vm.checkOf(c) == ClipCheck.Fine) { open += c.id; if (!vm.gate.on || !vm.gate.judged(c.id)) early += c.id } }
            }
            /** Until nothing on screen waits any more; the seconds it took. */
            fun settled(most: Int): Double {
                val t = System.nanoTime(); fun past() = (System.nanoTime() - t) / 1e9
                while (true) {
                    val error = main { vm.discover.error }; if (error != null) skip("RedGifs' list didn't load: $error")
                    if (main { !vm.discover.hasMore && !vm.discover.loading && vm.discover.items.isEmpty() }) skip("RedGifs' list left nothing")
                    if (main { tiles().let { l -> l.isNotEmpty() && l.none { vm.checkOf(it) == ClipCheck.Waiting } } }) return past()
                    check(past() < most) { main { "after $most s ${tiles().count { vm.checkOf(it) == ClipCheck.Waiting }} of ${tiles().size} tiles still wait; ${PictureCheck.pace.line()}" } }
                    Thread.sleep(200)
                }
            }
            val loader = app.newImageLoader(app)
            try {
                putLookFile(from); PictureCheck.pace.forget()
                redGifsClientForTests = null; coil3.SingletonImageLoader.setUnsafe(loader)
                main {
                    lib.prefs.userAgent = ua; lib.prefs.token = pass; vm.pageCache.clear(); LookModel.start(app)
                    lib.dislikes.change { DislikeWords.MAIN.fold(Dislikes()) { l, w -> l.with(Dislike(Disliked.Kind(w), 1)) } }; vm.takeDislikes()
                }
                val end = System.currentTimeMillis() + 60_000
                while (!main { vm.gate.on }) { check(System.currentTimeMillis() < end) { "the descriptions aren't judged by: ${LookModel.state(app).value}, ${vm.dislikes.kinds.size} of them" }; Thread.sleep(200) }
                scenario.onActivity { it.window.decorView.viewTreeObserver.addOnDrawListener(watch) }
                main { lib.prefs.unseenOnly = true; vm.unseenOnly = true; vm.openFeed(Feed.Search(""), OnlineOrder.New) }
                tab("Online")
                val first = settled(150); val then = ArrayList<Double>()
                // On, a screen at a time, each in two quick swipes. (From the middle: at the edges a swipe is the system's.)
                repeat(3) {
                    val x = device.displayWidth / 2; val h = device.displayHeight
                    repeat(2) { device.swipe(x, h * 7 / 10, x, h * 3 / 10, 12) }
                    then += settled(90)
                }
                val said = main {
                    val now = vm.discover.items.filter { it.id in met }.map(vm::checkOf); val none = now.count { it == ClipCheck.NotChecked }
                    val hidden = vm.discover.out.values.count { it.kind == Why.Kind.Picture } + now.count { it is ClipCheck.Hidden }
                    if (open.isEmpty() && hidden == 0 && none == now.size) skip("no picture could be looked at here: ${PictureCheck.pace.line()}")
                    "${met.size} clips on screen, ${open.size} of them shown, $hidden hidden, ${now.count { it is ClipCheck.Doubtful } - none} blurred, $none not checked"
                }
                note("$said; first screen settled after %.1f s, the next after ${then.joinToString { "%.1f".format(it) }} s; $frames frames watched; ${PictureCheck.pace.line()}".format(first))
                check(frames > 0 && early.isEmpty()) { "${early.size} clips were there to see before they were looked at, in $frames frames: $said" }
            } finally {
                scenario.onActivity { it.window.decorView.viewTreeObserver.removeOnDrawListener(watch) }
                // Nothing of the clips stays: not their pictures, nor that they were shown.
                main { vm.showOnline(emptyList()); lib.dislikes.change { rulesBefore }; vm.takeDislikes(); lib.prefs.unseenOnly = unseenBefore; vm.unseenOnly = unseenBefore; lib.prefs.token = "sample"; vm.pageCache.clear() }
                redGifsClientForTests = closed; coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(app).allowHardware(false).build())
                loader.memoryCache?.clear(); loader.diskCache?.clear(); loader.shutdown(); lib.seen.clear()
                kotlinx.coroutines.runBlocking { LookModel.remove(app) }
            }
        }
    }
}
