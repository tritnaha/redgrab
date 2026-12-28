package app.redgrab

import app.redgrab.ui.DislikeDraft
import app.redgrab.ui.checkLine
import app.redgrab.ui.megabytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is picked and typed under "What don't you want to see?", and how the picture check's state is put. */
class DislikeDraftTest {
    private val clip = Clip(id = "er-a", hd = null, sd = null, thumb = null, duration = 1.0, width = 9, height = 16, hasAudio = false, user = "ann", created = 1, sources = emptySet(), tags = listOf("Rain"))
    private val men = DislikeWords.of(DislikeWords.BLACK_MAN)
    private fun DislikeDraft.labels() = wants.map(DislikeWords::label)

    @Test fun nothingPickedIsNothingToHide() {
        val d = DislikeDraft(clip)
        assertFalse(d.any); assertFalse(d.vague); assertTrue(d.wants.isEmpty())
        d.toggle(men); assertTrue(d.any); d.toggle(men); assertFalse(d.any)
        d.toggleTag("Rain"); assertTrue(d.any); d.toggleTag("Rain"); assertFalse(d.any)
        d.byCreator(true); assertTrue(d.any); d.byCreator(false); assertFalse(d.any)
    }

    @Test fun whatWasUnderstoodCanBeTakenOff() {
        val d = DislikeDraft(clip); d.type("men with beards, umbrellas")
        assertEquals(2, d.read.size); assertTrue(d.ownWords); assertFalse(d.vague)
        val first = d.read.first(); d.takeOff(first)
        assertEquals(1, d.read.size); assertFalse(first in d.wants); assertTrue(d.any)
        d.takeOff(d.read.first()); assertFalse("all taken off", d.any)
    }

    /** Taken off and typed anew it is meant after all: without it there would be no chip, no word why, and nothing to press. */
    @Test fun whatWasTakenOffCanBeTypedAgain() {
        val d = DislikeDraft(clip); d.type("umbrellas, hats"); d.takeOff(d.read.first())
        d.type("umbrellas, hats and coats"); assertEquals("still off while it stands there", listOf("Hats", "Coats"), d.labels())
        d.type(""); d.type("umbrellas"); assertEquals(listOf("Umbrellas"), d.labels()); assertTrue(d.any)
        d.takeOff(d.read.single()); d.only(true); d.type("umbrellas"); assertTrue(d.any)
    }

    @Test fun wordsThatMatchNearlyEverythingAskForMore() {
        val d = DislikeDraft(clip); d.type("people")
        assertTrue(d.vague); assertTrue(d.wants.isEmpty()); assertFalse(d.any)
        d.toggle(men); assertTrue("the chip counts all the same", d.any)
        d.type(""); assertFalse(d.vague)
    }

    @Test fun theSameThingTwiceIsOne() {
        val d = DislikeDraft(clip); d.toggle(men); d.type("black men")
        assertEquals(listOf(DislikeWords.label(men)), d.labels()); assertFalse(d.ownWords)
    }

    @Test fun onlyThisClipIsNothingElse() {
        val d = DislikeDraft(clip); d.toggle(men); d.type("umbrellas"); d.toggleTag("Rain"); d.byCreator(true)
        d.only(true)
        assertTrue(d.onlyThis); assertTrue(d.any); assertTrue(d.wants.isEmpty()); assertTrue(d.tags.isEmpty()); assertFalse(d.creator); assertEquals("", d.text)
        d.byCreator(true); assertFalse("the creator is more than the clip", d.onlyThis)
        d.only(true); d.type("umbrellas"); assertFalse(d.onlyThis)
        d.only(true); d.toggle(men); assertFalse(d.onlyThis)
    }

    @Test fun aBlurredClipComesWithItsReason() {
        assertEquals(listOf(men), DislikeDraft(clip, men).wants)
        val own = DislikeWords.read("men with beards").first { it.concept == null }
        assertEquals(DislikeWords.label(own), DislikeDraft(clip, own).labels().single())
    }

    @Test fun howItStandsInOneLine() {
        val r = LookModel.State.Ready; val m = LookModel.State.Missing
        assertEquals("123 MB", megabytes(LookHalf.Picture.bytes)); assertEquals("193 MB", megabytes(LookHalf.Picture.bytes + LookHalf.Words.bytes))
        assertEquals("Not downloaded · 123 MB", checkLine(m, m, true, 0))
        assertEquals("Downloading 50% of 123 MB", checkLine(LookModel.State.Fetching(LookHalf.Picture.bytes / 2 + 1, LookHalf.Picture.bytes), m, false, 0))
        assertEquals("Own words: not downloaded · 70 MB", checkLine(r, m, true, 5))
        assertEquals("own words aren't there: not asked for", "123 MB on this phone", checkLine(r, m, false, LookHalf.Picture.bytes))
        assertEquals("No connection", checkLine(LookModel.State.Failed("No connection"), r, true, 0))
        for (h in LookHalf.entries) assertTrue(checkLine(r, m, h == LookHalf.Words, 193_000_000).length <= 40)
    }
}
