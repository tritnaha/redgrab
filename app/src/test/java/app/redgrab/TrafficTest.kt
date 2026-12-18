package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Test

class TrafficTest {
    @Test fun eachAnswerIsCountedAsWhatItIs() {
        assertEquals(Traffic.Kind.Lists, Traffic.kindOf("application/json; charset=utf-8", "/v2/me/likes"))
        assertEquals(Traffic.Kind.Lists, Traffic.kindOf("text/html", "/"))
        assertEquals(Traffic.Kind.Lists, Traffic.kindOf(null, "/v2/gifs/search"))
        assertEquals(Traffic.Kind.Pictures, Traffic.kindOf("image/jpeg", "/abc-poster"))
        assertEquals(Traffic.Kind.Pictures, Traffic.kindOf(null, "/thumbs/abc.jpg"))
        assertEquals(Traffic.Kind.Clips, Traffic.kindOf("video/mp4", "/abc.mp4"))
        assertEquals(Traffic.Kind.Clips, Traffic.kindOf("application/octet-stream", "/file"))
        assertEquals(Traffic.Kind.Clips, Traffic.kindOf(null, "/abc-silent.mp4"))
        assertEquals(Traffic.Kind.Clips, Traffic.kindOf("application/vnd.apple.mpegurl", "/x/index.m3u8"))
        // A GIF that is sent as a video is a clip.
        assertEquals(Traffic.Kind.Clips, Traffic.kindOf("video/mp4", "/abc.gif"))
    }

    @Test fun whatASyncDownloadedIsTheDifference() {
        val b = Traffic.bytes(); val c = Traffic.calls()
        Traffic.add(Traffic.Kind.Lists, 0, call = true); Traffic.add(Traffic.Kind.Lists, 2048, call = false)
        Traffic.add(Traffic.Kind.Lists, 0, call = true); Traffic.add(Traffic.Kind.Lists, 1024, call = false)
        assertEquals("Lists and pages ${Format.size(3072)} in 2 request(s)", Traffic.since(b, c))
        assertEquals("nothing", Traffic.since(Traffic.bytes(), Traffic.calls()))
    }
}
