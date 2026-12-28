package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How fast the picture check was, in one line. */
class LookPaceTest {
    @Test fun nothingAskedIsNothingToSay() { assertNull(LookPace().line()); assertNull(LookPace().left()) }

    @Test fun countsTheMiddleAndTheSlowest() {
        val p = LookPace()
        repeat(3) { p.still() }; p.film(); p.vain(); p.vain()
        assertEquals("3 clips looked at, 1 video, 2 in vain", p.line())
        for (ms in listOf(90L, 2_345L, 80L, 100L)) p.look(ms); for (ms in listOf(400L, 999L, 1_000L)) p.clip(5, ms)
        assertEquals("3 clips looked at, 1 video, 2 in vain, one look 90 ms (slowest 2.3 s), a clip 999 ms (slowest 1.0 s)", p.line())
    }

    /** One bad moment an hour ago stays the slowest, and the middle follows how it is lately; nothing grows with it. */
    @Test fun aLongRunKeepsTheSlowestAndTheLatestMiddle() {
        val p = LookPace(); p.look(9_000); repeat(5_000) { p.look(200) }; repeat(1_000) { p.look(50) }
        assertEquals("0 clips looked at, 0 videos, 0 in vain, one look 50 ms (slowest 9.0 s)", p.apply { vain() }.line()!!.replace("1 in vain", "0 in vain"))
    }

    @Test fun leavingSaysItOnceAndWhatWaitedForYouIsNoTime() {
        val p = LookPace(); p.back(50); p.still(); p.clip(40, 200)
        assertEquals("the app was there from the start", p.line()!!, p.left()); assertNull("nothing new", p.left())
        // Asked before the app was left, or while it was away (a second try, say), and answered after: hours, and none of them the check's.
        p.back(9_000_000); p.clip(900, 8_999_100); p.clip(31_000, 8_969_000); assertNull(p.left()); p.back(9_000_050); p.clip(9_000_100, 100)
        assertEquals("1 clip looked at, 0 videos, 0 in vain, a clip 100 ms (slowest 200 ms)", p.left())
    }
}
