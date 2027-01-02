package app.redgrab

import app.redgrab.ui.DislikeDraft
import app.redgrab.ui.checkLine
import app.redgrab.ui.checkMissing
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

    /** The kinds a picture often doesn't show bring RedGifs' tags for them along; what was picked with a kind goes with it. */
    @Test fun aKindBringsItsTags() {
        val women = DislikeWords.of(DislikeWords.FEMDOM); val d = DislikeDraft(clip.copy(tags = listOf("Rain", "femdom")))
        assertEquals(listOf("Rain", "femdom"), d.offered); d.toggle(women); assertEquals("each once, as the clip has it", listOf("Rain", "femdom", "Dominatrix", "Mistress", "Ballbusting"), d.offered)
        assertTrue("nothing is ticked by itself", d.tagsOn.isEmpty()); d.toggleTag("Mistress"); d.toggleTag("Rain"); assertEquals(listOf("Rain", "Mistress"), d.tagsOn)
        d.toggle(women); assertEquals(listOf("Rain"), d.tagsOn); d.toggleTag("Rain"); assertFalse("nothing that can't be seen is hidden", d.any)
        d.type("pegging"); assertEquals(listOf("Rain", "femdom", "Pegging"), d.offered)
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

    /** "Trans" and "gay" have a label of their own in the content filter; what only has to do with them hasn't. */
    @Test fun someWordsHaveALabel() {
        fun labels(typed: String) = DislikeDraft(clip).apply { type(typed) }.labels
        for (t in listOf("trans", "shemale", "Shemales", "i don't like trans", "ladyboys")) assertEquals(t, listOf("trans"), labels(t))
        for (t in listOf("gay", "gay men", "men only")) assertEquals(t, listOf("gay"), labels(t))
        assertEquals(setOf("gay", "trans"), labels("gay, trans").toSet())
        for (t in listOf("", "lesbian", "black men", "umbrellas", "trans women with umbrellas")) assertTrue(t, labels(t).isEmpty())
        val d = DislikeDraft(clip); d.toggle(DislikeWords.of(DislikeWords.MEN_ONLY)); d.type("gay"); assertEquals("once", listOf("gay"), d.labelsOff)
        d.toggleLabel("gay"); assertTrue(d.labelsOff.isEmpty()); d.toggleLabel("gay"); assertEquals(listOf("gay"), d.labelsOff)
        d.toggle(DislikeWords.of(DislikeWords.MEN_ONLY)); d.takeOff(d.read.single()); assertTrue("nothing said, no label", d.labels.isEmpty())
    }

    /** Above a list that nothing can be hidden from yet. */
    @Test fun whatIsMissingInOneLine() {
        val r = LookModel.State.Ready; val m = LookModel.State.Missing
        assertEquals("Picture check not downloaded", checkMissing(m, m, false))
        assertEquals("Picture check: downloading 45% of 91 MB", checkMissing(LookModel.State.Fetching(LookHalf.Picture.bytes * 45 / 100 + 1, LookHalf.Picture.bytes), m, true))
        assertEquals("Picture check: waiting for the download", checkMissing(LookModel.State.Waiting, m, false))
        assertEquals("Picture check: the server refused it (HTTP 403)", checkMissing(LookModel.State.Failed("The server refused it (HTTP 403)"), m, false))
        assertEquals("Picture check: doesn't run on this phone", checkMissing(LookModel.State.Unsupported, m, false))
        assertEquals(null, checkMissing(r, m, false)); assertEquals("Own words: not downloaded · 70 MB", checkMissing(r, m, true)); assertEquals(null, checkMissing(r, r, true))
    }

    @Test fun howItStandsInOneLine() {
        val r = LookModel.State.Ready; val m = LookModel.State.Missing
        assertEquals("91 MB", megabytes(LookHalf.Picture.bytes)); assertEquals("161 MB", megabytes(LookHalf.Picture.bytes + LookHalf.Words.bytes))
        assertEquals("Not downloaded · 91 MB", checkLine(m, m, true, 0))
        assertEquals("Downloading 50% of 91 MB", checkLine(LookModel.State.Fetching(LookHalf.Picture.bytes / 2 + 1, LookHalf.Picture.bytes), m, false, 0))
        assertEquals("Own words: not downloaded · 70 MB", checkLine(r, m, true, 5))
        assertEquals("own words aren't there: not asked for", "91 MB on this phone", checkLine(r, m, false, LookHalf.Picture.bytes))
        assertEquals("No connection", checkLine(LookModel.State.Failed("No connection"), r, true, 0))
        for (h in LookHalf.entries) assertTrue(checkLine(r, m, h == LookHalf.Words, 193_000_000).length <= 40)
        // The new file is still to come while the one before does the work.
        assertEquals("Faster file over Wi-Fi", checkLine(r, r, true, 5, m)); assertEquals("Faster file: downloading 50% of 91 MB", checkLine(r, m, false, 5, LookModel.State.Fetching(LookHalf.Picture.bytes / 2 + 1)))
        assertEquals("Faster file: couldn't be downloaded", checkLine(r, m, false, 5, LookModel.State.Failed("Couldn't be downloaded")))
        assertEquals("What is missing altogether comes first", "Own words: not downloaded · 70 MB", checkLine(r, m, true, 5, m)); assertEquals("No connection", checkLine(LookModel.State.Failed("No connection"), r, true, 0, m))
    }
}
