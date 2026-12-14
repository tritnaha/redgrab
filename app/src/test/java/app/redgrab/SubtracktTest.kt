package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What goes to Subtrackt as a link and what as a file, and how the send is addressed. */
class SubtracktTest {
    private fun clip(id: String, hd: String? = "https://example.invalid/$id.mp4", copyOf: String? = null, copyFile: String? = null) =
        Clip(id = id, hd = hd, sd = null, thumb = null, duration = 5.0, width = 320, height = 568, hasAudio = true,
            user = "u", created = 0, sources = emptySet(), tags = emptyList(), copyOf = copyOf, copyFile = copyFile)

    @Test fun aRedGifsVideoGoesAsItsLinkAndEverythingElseAsTheFile() {
        val video = ShareItem(clip("QuickBrownFox"))
        assertTrue(SubtracktShare.asLink(video, removed = false))
        assertEquals("https://www.redgifs.com/watch/quickbrownfox", SubtracktShare.link(video.clip))
        // RedGifs no longer has it: the link would lead nowhere.
        assertFalse(SubtracktShare.asLink(video, removed = true))
        // An edit made for this send, a picture, another site's clip, an edited copy, an imported file.
        assertFalse(SubtracktShare.asLink(video.copy(edited = File("edit.mp4")), removed = false))
        assertFalse(SubtracktShare.asLink(ShareItem(clip("picture", hd = "https://example.invalid/picture.jpg")), removed = false))
        assertFalse(SubtracktShare.asLink(ShareItem(clip("ff-123")), removed = false))
        assertFalse(SubtracktShare.asLink(ShareItem(clip("copy-1", copyOf = "quickbrownfox", copyFile = "Edited/copy-1.mp4")), removed = false))
        assertFalse(SubtracktShare.asLink(ShareItem(clip("imp-1", copyFile = "Imported/a.mp4")), removed = false))
    }

    @Test fun aSendIsSplitIntoLinksAndFilesInTheirOrder() {
        val items = listOf(ShareItem(clip("aaa")), ShareItem(clip("ff-1")), ShareItem(clip("bbb")), ShareItem(clip("gone")))
        val plan = SubtracktShare.plan(items) { it == "gone" }
        assertEquals(listOf("https://www.redgifs.com/watch/aaa", "https://www.redgifs.com/watch/bbb"), plan.links)
        assertEquals(listOf("ff-1", "gone"), plan.files.map { it.clip.id })
    }

    @Test fun theSendIsAddressedByWhatItHolds() {
        val send = "android.intent.action.SEND"
        val many = "android.intent.action.SEND_MULTIPLE"
        // Links only, however many: one text.
        assertEquals(SubtracktShare.Shape(send, "text/plain"), SubtracktShare.shape(1, emptyList()))
        assertEquals(SubtracktShare.Shape(send, "text/plain"), SubtracktShare.shape(7, emptyList()))
        // One file, with or without links beside it.
        assertEquals(SubtracktShare.Shape(send, "video/mp4"), SubtracktShare.shape(0, listOf("mp4")))
        assertEquals(SubtracktShare.Shape(send, "image/gif"), SubtracktShare.shape(2, listOf("gif")))
        // Several files: of one kind, or mixed.
        assertEquals(SubtracktShare.Shape(many, "video/mp4"), SubtracktShare.shape(0, listOf("mp4", "webm")))
        assertEquals(SubtracktShare.Shape(many, "image/*"), SubtracktShare.shape(1, listOf("jpg", "gif")))
        assertEquals(SubtracktShare.Shape(many, "*/*"), SubtracktShare.shape(0, listOf("mp4", "jpg")))
        // An edit is always MP4, whatever the clip is.
        assertEquals("mp4", SubtracktShare.kind(ShareItem(clip("x", hd = "https://example.invalid/x.webm"), edited = File("e.mp4"))))
        assertEquals("webm", SubtracktShare.kind(ShareItem(clip("x", hd = "https://example.invalid/x.webm"))))
    }
}
