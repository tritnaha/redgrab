package app.redgrab

import android.net.Uri
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Making clips smaller: what a level asks for, what it is expected to free, and which clips are left alone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class SmallerTest {
    private val light = Smaller.Level.Light
    private val medium = Smaller.Level.Medium
    private val strong = Smaller.Level.Strong

    /** A file of [seconds] whose picture takes [mbit] and whose sound takes 128 kbit/s. */
    private fun facts(mbit: Double, w: Int = 1920, h: Int = 1080, fps: Double = 30.0, seconds: Double = 12.0, mime: String = MimeTypes.VIDEO_H264): Smaller.Facts {
        val video = (mbit * 1_000_000 * seconds / 8).toLong()
        return Smaller.Facts(video + (128_000 * seconds / 8).toLong(), video, seconds, w, h, fps, mime)
    }

    private fun clip(id: String) = Clip(id = id, hd = "https://media.example/$id.mp4", sd = null, thumb = null, duration = 12.0, width = 1920, height = 1080,
        hasAudio = true, user = "", created = 0, sources = setOf("Liked"))

    private fun item(id: String, f: Smaller.Facts?, before: Boolean = false, irreplaceable: Boolean = false, name: String = "$id-hd.mp4") =
        Smaller.Item(clip(id), name, Uri.EMPTY, f, before, irreplaceable)

    @Test fun aLevelAsksForLessTheStrongerItIsAndTheSmallerThePicture() {
        // Full HD at 30 frames a second: the figures the levels are named by.
        assertEquals(5_600_000, Smaller.targetBps(light, 1920, 1080, 30.0))
        assertEquals(4_000_000, Smaller.targetBps(medium, 1920, 1080, 30.0))
        assertEquals(2_400_000, Smaller.targetBps(strong, 1920, 1080, 30.0))
        // Turned on its side it is the same picture.
        assertEquals(Smaller.targetBps(medium, 1920, 1080, 30.0), Smaller.targetBps(medium, 1080, 1920, 30.0))
        // A smaller picture gets less, but more for each of its pixels.
        val small = Smaller.targetBps(medium, 1280, 720, 30.0)
        assertTrue(small < 4_000_000)
        assertTrue(small / (1280.0 * 720) > 4_000_000 / (1920.0 * 1080))
        // Twice the frames is not twice the data, and a frame rate out of the ordinary doesn't run away.
        val fast = Smaller.targetBps(medium, 1920, 1080, 60.0)
        assertTrue(fast in 4_000_001 until 8_000_000)
        assertEquals(fast, Smaller.targetBps(medium, 1920, 1080, 240.0))
        // Never next to nothing.
        assertEquals(100_000, Smaller.targetBps(strong, 64, 64, 30.0))
    }

    @Test fun theEstimateIsThePictureAtTheLevelsRateWithTheSoundAsItIs() {
        val f = facts(8.0)
        val sound = f.bytes - f.videoBytes
        // What the owner's phone made of 8 Mbit/s clips in "Compare formats", less the 400 KB each file then carried empty:
        // 70 to 77, 51 to 61 and 32 to 38% of the picture's size.
        fun share(l: Smaller.Level) = (Smaller.estimate(l, f) - sound).toDouble() / f.videoBytes
        assertTrue(share(light) in 0.70..0.77)
        assertTrue(share(medium) in 0.51..0.61)
        assertTrue(share(strong) in 0.32..0.38)
        // Twice as long: twice the estimate.
        assertEquals(Smaller.estimate(medium, f) * 2.0, Smaller.estimate(medium, facts(8.0, seconds = 24.0)).toDouble(), 2.0)
    }

    @Test fun aClipThatIsAlreadyLowIsLeftAlone() {
        // 8 Mbit/s full HD: worth it at every level.
        Smaller.Level.entries.forEach { assertNull(Smaller.leave(it, "a-hd.mp4", facts(8.0), false)) }
        // 4 Mbit/s: only the strongest level makes it a fifth smaller.
        assertEquals(Smaller.Why.Small, Smaller.leave(light, "a-hd.mp4", facts(4.0), false))
        assertEquals(Smaller.Why.Small, Smaller.leave(medium, "a-hd.mp4", facts(4.0), false))
        assertNull(Smaller.leave(strong, "a-hd.mp4", facts(4.0), false))
        // 2 Mbit/s: nothing is gained at any level, so it is never made worse.
        Smaller.Level.entries.forEach { assertEquals(Smaller.Why.Small, Smaller.leave(it, "a-hd.mp4", facts(2.0), false)) }
        // No level ever asks for more than the clip has when it is converted.
        for (l in Smaller.Level.entries) for (mbit in listOf(0.5, 1.0, 2.0, 3.0, 4.0, 6.0, 8.0, 12.0)) for ((w, h) in listOf(1920 to 1080, 1280 to 720, 854 to 480)) {
            val f = facts(mbit, w, h)
            if (Smaller.leave(l, "a-hd.mp4", f, false) == null) assertTrue(Smaller.targetBps(l, w, h, 30.0) < mbit * 1_000_000)
        }
    }

    @Test fun whatWasMadeSmallerBeforeOrIsAnotherFormatIsLeftAlone() {
        assertEquals(Smaller.Why.Before, Smaller.leave(strong, "a-hd.mp4", facts(8.0), true))
        assertEquals(Smaller.Why.Format, Smaller.leave(strong, "a-hd.mp4", facts(8.0, mime = MimeTypes.VIDEO_H265), false))
        assertEquals(Smaller.Why.Format, Smaller.leave(strong, "a-hd.mp4", facts(8.0, mime = MimeTypes.VIDEO_AV1), false))
        // What comes out is an MP4 under the file's own name.
        assertEquals(Smaller.Why.Format, Smaller.leave(strong, "imported/a.webm", facts(8.0, mime = MimeTypes.VIDEO_VP8), false))
        assertNull(Smaller.leave(strong, "imported/a.MP4", facts(8.0), false))
        assertEquals(Smaller.Why.Unreadable, Smaller.leave(strong, "a-hd.mp4", null, false))
        assertEquals(Smaller.Why.Unreadable, Smaller.leave(strong, "a-hd.mp4", facts(8.0, w = 0), false))
    }

    @Test fun aResultReplacesItsOriginalOnlyWhenItIsAFifthSmallerAndThePictureHeld() {
        assertNull(Smaller.refuse(1000, 800, 40.0))
        assertNull(Smaller.refuse(1000, 400, Smaller.FLOOR_DB))
        assertEquals(Smaller.Why.NotSmaller, Smaller.refuse(1000, 801, 45.0))
        assertEquals(Smaller.Why.NotSmaller, Smaller.refuse(1000, 1200, 45.0))
        assertEquals(Smaller.Why.NotSmaller, Smaller.refuse(1000, 0, 45.0))
        // The picture that came out wrong on the owner's phone measured 15 dB.
        assertEquals(Smaller.Why.Picture, Smaller.refuse(1000, 400, 15.2))
        assertEquals(Smaller.Why.Picture, Smaller.refuse(1000, 400, null))
    }

    @Test fun aClipThatCantBeFetchedAgainIsAlwaysAskedAbout() {
        assertTrue(Smaller.asks(forAll = false, irreplaceable = false))
        assertFalse(Smaller.asks(forAll = true, irreplaceable = false))
        assertTrue(Smaller.asks(forAll = true, irreplaceable = true))
        assertTrue(Smaller.asks(forAll = false, irreplaceable = true))
    }

    @Test fun aLevelSaysWhatItFreesAndWhatItLeaves() {
        val items = listOf(
            item("a", facts(8.0)), item("b", facts(8.0), irreplaceable = true), item("c", facts(4.0)), item("d", facts(2.0)),
            item("e", facts(8.0), before = true), item("f", null), item("g", facts(8.0, mime = MimeTypes.VIDEO_H265)),
        )
        val m = Smaller.sum(items, medium)
        assertEquals(2, m.convert)
        assertEquals(1, m.ask)
        assertEquals(facts(8.0).bytes * 2, m.now)
        assertEquals(Smaller.estimate(medium, facts(8.0)) * 2, m.after)
        assertEquals(m.now - m.after, m.frees)
        assertEquals(mapOf(Smaller.Why.Small to 2, Smaller.Why.Before to 1, Smaller.Why.Unreadable to 1, Smaller.Why.Format to 1), m.left)
        assertEquals("2 already small, 1 made smaller before, 1 another format, 1 couldn't be read", Smaller.reasons(m.left))
        // The strongest level also takes the 4 Mbit/s clip, and frees more of each.
        val s = Smaller.sum(items, strong)
        assertEquals(3, s.convert)
        assertTrue(s.frees > m.frees)
        // Nothing to gain: nothing converted, nothing freed.
        val none = Smaller.sum(listOf(item("d", facts(2.0))), light)
        assertEquals(0, none.convert)
        assertEquals(0L, none.frees)
        assertEquals("", Smaller.reasons(emptyMap()))
    }

    @Test fun whatWasReadIsKeptAndReadAgainOnlyWhenTheFileChanged() {
        val a = facts(8.0)
        val gone = Smaller.Known.unreadable(5_000)
        val known = mapOf("a-hd.mp4" to a, "b-hd.mp4" to gone, "c.mp4" to facts(3.0, w = 720, h = 1280, fps = 29.97, seconds = 7.25, mime = MimeTypes.VIDEO_H265))
        // Kept and read back as it was.
        val back = Smaller.Known.decode(Smaller.Known.encode(known))
        assertEquals(known, back)
        // Known while the file keeps its size; read again once it has another, or when its size can't be had.
        assertEquals(a, Smaller.Known.of(back, "a-hd.mp4", a.bytes))
        assertNull(Smaller.Known.of(back, "a-hd.mp4", a.bytes - 1))
        assertNull(Smaller.Known.of(back, "a-hd.mp4", null))
        assertNull(Smaller.Known.of(back, "new-hd.mp4", 10))
        // A file that couldn't be read is known as such: left alone without being read again.
        assertEquals(gone, Smaller.Known.of(back, "b-hd.mp4", 5_000))
        assertEquals(Smaller.Why.Unreadable, Smaller.leave(medium, "b-hd.mp4", gone, before = false))
        // A name that would break a line is not kept; broken lines are passed over.
        assertEquals(emptyMap<String, Smaller.Facts>(), Smaller.Known.decode(Smaller.Known.encode(mapOf("x\ty.mp4" to a, "" to a))))
        assertEquals(mapOf("a-hd.mp4" to a), Smaller.Known.decode("junk\n" + Smaller.Known.encode(mapOf("a-hd.mp4" to a)) + "a\tb\tc\td\te\tf\tg\th\n"))
    }

    @Test fun theListIsOrderedByWhatEachFreesOrByItsSizeAndTheTopCanBePicked() {
        // b frees the most (a long file at a high rate); c is the largest file but in a format that is left alone; d is small already.
        val items = listOf(
            item("a", facts(8.0, seconds = 10.0)),
            item("b", facts(12.0, seconds = 20.0)),
            item("c", facts(20.0, seconds = 30.0, mime = MimeTypes.VIDEO_H265)),
            item("d", facts(2.0)),
            item("e", facts(6.0, w = 1280, h = 720, seconds = 25.0)),
        )
        val byFrees = Smaller.ranked(items, medium, Smaller.Rank.Frees)
        assertEquals(listOf("b", "e", "a"), byFrees.map { it.clip.id })
        val frees = byFrees.map { it.facts!!.bytes - Smaller.estimate(medium, it.facts!!) }
        assertEquals(frees.sortedDescending(), frees)
        val bySize = Smaller.ranked(items, medium, Smaller.Rank.Size)
        assertEquals(bySize.map { it.facts!!.bytes }.sortedDescending(), bySize.map { it.facts!!.bytes })
        assertEquals(setOf("a", "b", "e"), bySize.map { it.clip.id }.toSet())
        // The top two keep b and e; a is taken out, and what isn't converted anyway is never in the list.
        assertEquals(setOf("a"), Smaller.beyond(byFrees, 2))
        assertEquals(emptySet<String>(), Smaller.beyond(byFrees, 10))
        val chosen = items.filter { it.clip.id !in Smaller.beyond(byFrees, 2) }
        assertEquals(2, Smaller.sum(chosen, medium).convert)
    }
}
