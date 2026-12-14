package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrimTest {
    @Test
    fun theEndsStayHalfASecondApartAndInsideTheClip() {
        val t = Trim.whole(10_000)
        assertTrue(t.isWhole)
        assertEquals(9_500, t.withStart(12_000).startMs)
        assertEquals(0, t.withStart(-40).startMs)
        assertEquals(500, t.withEnd(0).endMs)
        assertEquals(10_000, t.withEnd(99_000).endMs)
        val cut = t.withStart(4_000).withEnd(4_100)
        assertEquals(4_000L to 4_500L, cut.startMs to cut.endMs)
        assertFalse(cut.isWhole)
        assertEquals(4_000, cut.within(10))
        assertEquals(4_500, cut.within(9_999))
    }

    @Test
    fun aClipShorterThanHalfASecondIsKeptWhole() {
        val t = Trim.whole(300)
        assertEquals(0, t.withStart(200).startMs)
        assertEquals(300, t.withEnd(10).endMs)
    }

    @Test
    fun aStepIsOneWholePicture() {
        val frame = 1000.0 / 25 // 40 ms
        val t = Trim(1_010, 5_000, 10_000)
        // 1010 lies on picture 25 (1000 ms): one on is 1040, one back is 960.
        assertEquals(1_040, t.stepped(end = false, frames = 1, frameMs = frame).startMs)
        assertEquals(960, t.stepped(end = false, frames = -1, frameMs = frame).startMs)
        assertEquals(5_040, t.stepped(end = true, frames = 1, frameMs = frame).endMs)
        assertEquals(4_960, t.stepped(end = true, frames = -1, frameMs = frame).endMs)
        // Many steps don't drift off the pictures, at a rate that isn't a whole number of milliseconds.
        var s = Trim(0, 9_000, 10_000)
        repeat(30) { s = s.stepped(false, 1, 1000.0 / 30) }
        assertEquals(1_000, s.startMs)
        // A step never leaves the clip or crosses the other end.
        assertEquals(10_000, Trim(0, 10_000, 10_000).stepped(true, 1, frame).endMs)
        assertEquals(0, Trim(0, 10_000, 10_000).stepped(false, -1, frame).startMs)
        assertEquals(4_500, Trim(4_480, 5_000, 10_000).stepped(false, 3, frame).startMs)
    }

    @Test
    fun thePictureLengthComesFromTheFileWhenItMakesSense() {
        assertEquals(40.0, Trim.frameMs(250, 10_000), 0.001)
        assertEquals(Trim.FRAME_MS, Trim.frameMs(0, 10_000), 0.001)
        assertEquals(Trim.FRAME_MS, Trim.frameMs(2, 60_000), 0.001) // a still picture with sound, say
        assertEquals(Trim.FRAME_MS, Trim.frameMs(300, 0), 0.001)
    }

    @Test
    fun timesAreShownToTheHundredth() {
        assertEquals("0:00.00", Trim.clock(0))
        assertEquals("0:03.47", Trim.clock(3_468))
        assertEquals("1:05.10", Trim.clock(65_099))
        assertEquals("12:00.00", Trim.clock(720_000))
    }
}
