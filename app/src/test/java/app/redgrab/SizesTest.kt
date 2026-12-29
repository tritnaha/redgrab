package app.redgrab

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the saved files take, which clips only the phone has, and the measure the format trial uses. */
class SizesTest {
    private fun clip(id: String, file: String? = null, copyOf: String? = null, sources: Set<String> = emptySet(), url: String? = "https://x/$id.mp4") =
        Clip(id = id, hd = url, sd = null, thumb = null, duration = 5.0, width = 1, height = 1, hasAudio = false, user = "", created = 0,
            sources = sources, copyFile = file, copyOf = copyOf)

    private val clips = listOf(
        clip("both"), clip("old"), clip("unsaved"), clip("sx-pic", file = "imported/sx-pic.webp"),
        clip("imp-mine", file = "imported/Mine.MP4", sources = setOf("Imported")), clip("both-edit-1", file = "both-edit-1.mp4", copyOf = "both"),
    )
    private val files = mapOf(
        "both-hd.mp4" to 30_000_000L, "both-sd.mp4" to 9_000_000L, "old.mp4" to 60_000_000L, "imported/sx-pic.webp" to 2_000_000L,
        "imported/mine.mp4" to 120_000_000L, "both-edit-1.mp4" to 4_000_000L, "stray.txt" to 5L,
    )
    private val state = LibraryState(clips = clips, sizes = Sizes.perClip(clips, files),
        qualities = mapOf("both" to setOf(Quality.HD, Quality.SD), "old" to setOf(Quality.LEGACY)))

    @Test fun aClipTakesWhatItsFilesTake() {
        // Both qualities count; a file kept under its own name is found whatever its capitals; a clip with no file has no size.
        assertEquals(mapOf("both" to 39_000_000L, "old" to 60_000_000L, "sx-pic" to 2_000_000L, "imp-mine" to 120_000_000L, "both-edit-1" to 4_000_000L), state.sizes)
        assertEquals(225_000_000L, state.bytes)
        // A list of clips takes what they and their edited copies take.
        assertEquals(43_000_000L, Sizes.of(state, listOf(clips[0])))
        assertEquals(60_000_000L, Sizes.of(state, listOf(clips[1], clips[2])))
        assertEquals("Any", Sizes.label(0)); assertEquals("50 MB+", Sizes.label(50_000_000))
    }

    @Test fun theListIsFilteredAndOrderedBySize() {
        fun ids(adv: AdvFilters) = visibleClips(state, Filter.All, "", null, adv).map { it.id }
        assertEquals(listOf("both", "old", "unsaved", "sx-pic", "imp-mine"), ids(AdvFilters(sort = Sort.Liked)))
        assertEquals(listOf("both", "old", "imp-mine"), ids(AdvFilters(sort = Sort.Liked, minBytes = 25_000_000)))
        assertEquals(listOf("imp-mine"), ids(AdvFilters(sort = Sort.Liked, minBytes = 100_000_000)))
        assertEquals(listOf("imp-mine", "old", "both", "sx-pic", "unsaved"), ids(AdvFilters(sort = Sort.Largest)))
        // Smallest first; what has no file comes last here too.
        assertEquals(listOf("sx-pic", "both", "old", "imp-mine", "unsaved"), ids(AdvFilters(sort = Sort.Smallest)))
        assertEquals(1, AdvFilters(minBytes = 10_000_000).activeCount)
    }

    @Test fun onlyNotFoundAndGoneSayAClipWasDeleted() {
        assertEquals(StillOnline.Answer.Gone, StillOnline.read(HttpException(404, "")))
        assertEquals(StillOnline.Answer.Gone, StillOnline.read(HttpException(410, "")))
        assertEquals(StillOnline.Answer.Gone, StillOnline.read(GoneException("EroMe")))
        for (e in listOf(HttpException(403, ""), HttpException(429, ""), HttpException(500, ""), AuthException(), java.io.IOException("x")))
            assertEquals(StillOnline.Answer.Unknown, StillOnline.read(e))

        assertEquals(StillOnline.Answer.There, StillOnline.readFile(206, "video/mp4"))
        assertEquals(StillOnline.Answer.There, StillOnline.readFile(200, null))
        assertEquals(StillOnline.Answer.Gone, StillOnline.readFile(404, "text/html"))
        // A page where the file should be (a block page, a sign-in page) says nothing about the clip.
        assertEquals(StillOnline.Answer.Unknown, StillOnline.readFile(200, "text/html; charset=utf-8"))
        assertEquals(StillOnline.Answer.Unknown, StillOnline.readFile(403, null))
        assertEquals(StillOnline.Answer.Unknown, StillOnline.readFile(503, null))
    }

    @Test fun aFileIsAskedForByItsFirstByteOnly() {
        val asked = ArrayList<String?>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            asked += chain.request().header("Range")
            val code = chain.request().url.encodedPath.trim('/').substringBefore('.').toInt()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .header("Content-Type", "video/mp4").body("".toResponseBody(null)).build()
        }.build()
        assertEquals(StillOnline.Answer.There, StillOnline.file(http, "https://x.invalid/206.mp4"))
        assertEquals(StillOnline.Answer.Gone, StillOnline.file(http, "https://x.invalid/404.mp4"))
        assertEquals(StillOnline.Answer.Unknown, StillOnline.file(http, "https://x.invalid/403.mp4"))
        assertEquals(listOf<String?>("bytes=0-0", "bytes=0-0", "bytes=0-0"), asked)
        // No address, or a stream's playlist: nothing to ask for.
        assertEquals(StillOnline.Answer.Unknown, StillOnline.file(http, null))
        assertEquals(StillOnline.Answer.Unknown, StillOnline.file(http, "https://x.invalid/200.m3u8"))
        assertEquals(3, asked.size)
    }

    /** With less room the size goes first. "In cloud only" is there whole or not at all. */
    @Test fun theLineUnderTheTitleGivesWayPieceByPiece() {
        assertEquals(listOf("4,796 on phone · 49.14 GB · 40 in cloud only · all saved", "4,796 on phone · 49.14 GB · 40 in cloud only", "4,796 on phone · 40 in cloud only", "4,796 on phone"), savedLines(4796, "49.14 GB", 40, 0, false))
        assertEquals(listOf("Offline · 7 on phone · 2 MB · 1 in cloud only · 3 to save", "Offline · 7 on phone · 1 in cloud only · 3 to save", "Offline · 7 on phone · 1 in cloud only", "Offline · 7 on phone", "7 on phone"), savedLines(7, "2 MB", 1, 3, true))
        assertEquals(listOf("7 on phone · 2 MB · all saved", "7 on phone · 2 MB", "7 on phone"), savedLines(7, "2 MB", 0, 0, false))
        assertEquals(listOf("0 on phone · 3 to save", "0 on phone"), savedLines(0, null, 0, 3, false))
        assertEquals(listOf("49 GB", "10 GB", "9.99 GB", "120.0 MB"), listOf(49_140_000_000, 10_000_000_000, 9_990_000_000, 120_000_000).map(Format::roughly))
        for (l in listOf(savedLines(1, "1 MB", 1, 1, true), savedLines(1, null, 5, 0, false))) assertEquals(l.sortedByDescending { it.length }, l)
    }

    /** "On this phone" and "in the cloud" are two counts: what is backed up is on both, and only what has left the phone is in the cloud only. */
    @Test fun settingsSayWhereTheSavedClipsAre() {
        val n = state.savedCount; assertTrue(n > 2)
        fun LibraryState.at() = whereabouts.let { w -> listOf(w.cloud, w.too?.clips, w.only?.clips, w.away.clips) }
        // Backing up is off, or nobody has looked yet: nothing is said of the cloud.
        assertEquals(listOf(0, null, null, 0), state.at()); assertNull(state.notInCloud); assertNull(state.inCloud(clips[0]))
        assertEquals(n, state.whereabouts.here.clips); assertEquals(state.bytes, state.whereabouts.here.bytes); assertEquals(state.saved, state.whereabouts.here.ids)
        val all = state.copy(cloudWaiting = emptySet())
        assertEquals(listOf(n, n, 0, 0), all.at()); assertEquals(true, all.inCloud(clips[0])); assertEquals(all.whereabouts.here, all.whereabouts.too)
        val ids = all.originals.filter { it.id in all.saved }.map { it.id }
        val some = all.copy(cloudWaiting = setOf(ids[0], "gone from the library"))
        assertEquals(listOf(n - 1, n - 1, 1, 0), some.at()); assertEquals("Not in the cloud yet.", some.whereabouts.onlyWhy); assertTrue(ids[0] !in some.whereabouts.too!!.ids)
        // What is kept on the phone only waits for nothing, and isn't in the cloud either.
        val never = all.copy(stays = mapOf(ids[1] to Stay.NEVER, ids[2] to Stay.PHONE))
        assertEquals(listOf(n - 1, n - 1, 1, 0), never.at()); assertEquals("Phone only.", never.whereabouts.onlyWhy)
        assertEquals(listOf(n - 2, n - 2, 2, 0), some.copy(stays = never.stays).at()); assertEquals("1 not in the cloud yet, 1 phone only.", some.copy(stays = never.stays).whereabouts.onlyWhy)
        fun shown(s: LibraryState, cloud: Boolean) = visibleClips(s, Filter.Saved, "", null, AdvFilters(cloud = cloud)).filter { !it.isCopy }.map { it.id }.toSet()
        assertEquals(setOf(ids[1]), shown(never, false)); assertEquals(ids.toSet() - ids[1], shown(never, true))
        assertEquals(setOf(ids[0], ids[1]), shown(some.copy(stays = never.stays), false))
        // A copy made from it stays with it.
        val copy = clips.first { it.isCopy }; assertEquals(false, all.copy(stays = mapOf(copy.copyOf!! to Stay.NEVER)).inCloud(copy))
        assertEquals(listOf(0, 0, 0, 0), LibraryState(cloudWaiting = emptySet()).at())
        assertEquals(listOf(0, 0, n, 0), all.copy(stays = ids.associateWith { Stay.NEVER }).at())
        // A clip and its copy are one clip: it waits when either does, and its files count together.
        assertEquals(1 to 0, all.copy(cloudWaiting = setOf(copy.id, copy.copyOf!!)).notInCloud)
        for (w in listOf(setOf(copy.id), setOf(copy.copyOf!!))) all.copy(cloudWaiting = w).whereabouts.let { assertEquals(1, it.only!!.clips); assertEquals(setOf(copy.id, copy.copyOf!!).filter { id -> id in all.saved }.toSet(), it.only!!.ids) }
        // One saved since the last look isn't said to be there.
        val late = all.copy(cloudSeen = all.saved - ids[0]); assertEquals(false, late.inCloud(all.originals.first { it.id == ids[0] })); assertEquals(listOf(n - 1, n - 1, 1, 0), late.at())
        // Off the phone: in the cloud, and not counted as being here. The total has every clip once.
        val row = CloudOnlyRow("f.mp4", ids[0], 5_000, 1, "m", "f", "p", "s", 1)
        val gone = all.copy(qualities = all.qualities - ids[0], cloudFiles = mapOf("f.mp4" to row))
        // Each number is as long as the list that a tap on it opens.
        fun listed(s: LibraryState, f: Filter, cloud: Boolean?) = visibleClips(s, f, "", null, AdvFilters(cloud = cloud)).size
        val away = all.copy(cloudFiles = mapOf("f.mp4" to row.copy(clip = copy.id)), clips = all.clips.map { if (it.id == copy.id) it.copy(copyFile = "else.mp4") else it })
        for (s in listOf(all, some, never, some.copy(stays = never.stays), gone, away, all.copy(cloudWaiting = setOf(copy.id)))) s.whereabouts.let { w ->
            assertEquals(listOf(w.cloud, w.too!!.clips, w.only!!.clips, w.away.clips, w.here.clips),
                listOf(listed(s, Filter.Saved, true), listed(s, Filter.Phone, true), listed(s, Filter.Phone, false), listed(s, Filter.Cloud, null), listed(s, Filter.Phone, null)))
        }
        assertEquals(n, gone.at()[0]); assertEquals(1, gone.at()[3]); assertEquals("1 clip · ${Format.size(5_000)}", gone.whereabouts.away.text)
        // The clip view, in the same words.
        val one = all.originals.first { it.id == ids[1] }
        assertEquals(listOf(null, "In the cloud", "Original in the cloud", "Not in the cloud yet", "Phone only"),
            listOf(state, all, all.copy(cloudNotes = setOf(one.id)), all.copy(cloudWaiting = setOf(one.id)), never).map { it.place(one) })
        assertEquals("Phone only", all.copy(stays = mapOf(copy.copyOf!! to Stay.NEVER)).place(copy))
    }

    @Test fun theClipsOnlyThePhoneHasAreKnownAndFiltered() {
        val s = state.copy(online = mapOf("both" to false, "old" to true),
            failures = mapOf("sx-pic" to Failure("Removed from sex.com", 0, 0, 1, dead = true)))
        // Gone on its site, an imported file, a clip whose site said so during a download: only here. An edited copy goes by its clip.
        assertEquals(false, s.reach(clips[0])); assertEquals(true, s.reach(clips[1])); assertNull(s.reach(clips[2]))
        assertEquals(false, s.reach(clips[3])); assertEquals(false, s.reach(clips[4])); assertEquals(false, s.reach(clips[5]))
        assertEquals(2, s.removed); assertEquals(1, s.imported)
        // Kept without a file on the phone: they count, and are listed, all the same.
        val off = s.copy(qualities = s.qualities - "both", onlineOnly = setOf("both")); assertTrue("both" !in off.saved)
        assertEquals(2, off.removed); assertTrue(visibleClips(off, Filter.All, "", null, AdvFilters(reach = Reach.Here)).any { it.id == "both" })

        fun ids(r: Reach) = visibleClips(s, Filter.All, "", null, AdvFilters(sort = Sort.Liked, reach = r)).map { it.id }
        assertEquals(listOf("both", "sx-pic", "imp-mine"), ids(Reach.Here))
        assertEquals(listOf("old"), ids(Reach.Online))
        // "Not checked" is about saved clips: one that isn't on the phone is in none of the three.
        assertTrue(ids(Reach.Unknown).isEmpty())
        assertEquals(listOf("old"), visibleClips(state, Filter.All, "", null, AdvFilters(sort = Sort.Liked, reach = Reach.Unknown)).map { it.id }.filter { it == "old" })
        assertEquals(5, ids(Reach.Any).size)

        // Asked now: saved clips from a site that were never asked about, or were there more than a week ago. Not imports, not what is known to be gone.
        val now = 100 * 86_400_000L
        fun due(checks: List<OnlineCheckRow>) = StillOnline.due(state, checks.associateBy { it.id }, now).map { it.id }
        assertEquals(listOf("both", "old", "sx-pic"), due(emptyList()))
        assertEquals(listOf("old"), due(listOf(
            OnlineCheckRow("both", StillOnline.GONE, 0), OnlineCheckRow("old", StillOnline.THERE, now - StillOnline.FRESH_MS - 1),
            OnlineCheckRow("sx-pic", StillOnline.THERE, now - 1000))))
    }

    @Test fun theTrialsMeasureIsTheUsualOne() {
        val a = ByteArray(1000) { 100 }
        assertEquals(99.0, FormatTrial.decibels(FormatTrial.difference(a, a.copyOf())), 0.0)
        // Every pixel off by 5: a mean squared difference of 25, which is 34.15 dB.
        val b = ByteArray(1000) { 105 }
        assertEquals(25.0, FormatTrial.difference(a, b), 0.0)
        assertEquals(34.15, FormatTrial.decibels(25.0), 0.01)
        // Bytes are brightness from 0 to 255, not signed numbers.
        assertEquals(255.0 * 255.0, FormatTrial.difference(ByteArray(4) { 0 }, ByteArray(4) { -1 }), 0.0)
        assertTrue(FormatTrial.decibels(4.0) > FormatTrial.decibels(40.0))

        val enc = FormatTrial.Encoder(FormatTrial.Codec.H265, "c2.sample.hevc.encoder", true)
        val text = FormatTrial.report(FormatTrial.State(encoders = listOf(enc),
            samples = listOf(FormatTrial.Sample(1080, 1920, 12.0, 9_000_000, "H.264")),
            lines = listOf(FormatTrial.Line(0, enc, 0.4f, 3_600_000, 4_200, 41.83), FormatTrial.Line(0, enc, 0.25f, note = "too slow"))), "13.83 (96)")
        assertTrue(text, "Clip 1: 1080×1920, H.264, 9.0 MB for 12.0 s (6.0 Mbit/s)" in text)
        assertTrue(text, "H.265 hardware at 40%: 3.6 MB (40%), 41.8 dB, 4.2 s" in text)
        assertTrue(text, "H.265 hardware at 25%: too slow" in text)
    }
}
