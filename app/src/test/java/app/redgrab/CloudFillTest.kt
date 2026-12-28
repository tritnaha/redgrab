package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** In the mode "In my cloud only": which of the clips on RedGifs only are saved next, and when; and what the app says and offers there. */
class CloudFillTest {
    private val t0 = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val plenty = 1L shl 40
    private fun clip(id: String, file: String? = null, copyOf: String? = null) = Clip(id = id, hd = "https://x.example/$id.mp4", sd = null, thumb = null, duration = 5.0, width = 1, height = 1, hasAudio = false,
        user = "", created = 0, sources = setOf("Liked"), copyFile = file, copyOf = copyOf)
    private fun ids(n: Int, name: String = "r") = (1..n).map { "$name$it" }
    /** [on] are on RedGifs only, [here] saved on the phone. */
    private fun lib(on: List<String>, here: List<String> = emptyList()) =
        LibraryState(clips = (here + on).map { clip(it) }, onlineOnly = on.toSet(), qualities = here.associateWith { setOf(Quality.HD) })
    private fun next(s: LibraryState, state: AutoState = AutoState(), now: Long = t0, room: Long = plenty, session: Boolean = true) = CloudFill.next(s, state, now, room, session)
    private fun fails(vararg f: Pair<String, Boolean>) = f.associate { (id, dead) -> id to fail(dead) }
    private fun fail(dead: Boolean) = Failure("x", 1, 1, 1, dead)

    @Test fun sixtyAreOnTheirWayAtMostAndTheNextOnesFollowAsThoseLeave() {
        val all = ids(908)
        // In the library's order.
        assertEquals(all.take(60), next(lib(all)).ids)
        assertEquals("sixty wait to leave", CloudFill.Next(wait = CloudFill.AGAIN), next(lib(all.drop(60), here = all.take(60))))
        assertEquals("not for a handful", CloudFill.Next(wait = CloudFill.AGAIN), next(lib(all.drop(60), here = all.take(46))))
        assertEquals(all.subList(60, 75), next(lib(all.drop(60), here = all.take(45))).ids)
        assertEquals("more than that is on the phone", emptyList<String>(), next(lib(all, here = ids(2000, "h"))).ids)
        // The last ones, however few.
        assertEquals(listOf("r1"), next(lib(ids(1), here = ids(40, "h"))).ids)
        assertEquals(CloudFill.Next(), next(lib(emptyList(), here = ids(5, "h"))))
    }

    @Test fun whatIsToStayOnThePhoneDoesntCountAndACopyGoesWithItsClip() {
        val here = ids(80, "h")
        val s = lib(ids(100), here)
        assertEquals(80, CloudFill.leaving(s))
        val stay = s.copy(stays = here.take(40).associateWith { Stay.PHONE } + here.drop(40).take(30).associateWith { Stay.NEVER })
        assertEquals(10, CloudFill.leaving(stay)); assertEquals(50, next(stay).ids.size)
        // Copies: of a clip that leaves (one with it), of one that stays (not at all), and of one that is gone from the phone itself.
        val copies = listOf(clip("e1", "e1.mp4", "h80"), clip("e2", "e2.mp4", "h80"), clip("e3", "e3.mp4", "h1"), clip("e4", "e4.mp4", "r9"))
        assertEquals(11, CloudFill.leaving(stay.copy(clips = stay.clips + copies)))
    }

    @Test fun theRoomOnThePhoneDecidesHowMany() {
        val s = lib(ids(200))
        fun n(free: Long) = next(s, room = CloudFill.FREE + free).ids.size
        assertEquals(60, n(60 * CloudFill.CLIP)); assertEquals(20, n(20 * CloudFill.CLIP)); assertEquals(20, n(21 * CloudFill.CLIP - 1))
        assertEquals(0, n(CloudFill.CLIP)); assertEquals(0, n(0)); assertEquals(0, n(-CloudFill.FREE))
        assertEquals("looked at again later", CloudFill.Next(wait = CloudFill.AGAIN, why = CloudFill.NO_ROOM), next(s, room = CloudFill.FREE))
        assertEquals(1, next(lib(ids(1)), room = CloudFill.FREE + CloudFill.CLIP).ids.size)
    }

    /** Signed out, only you can change that: the app doesn't wake up to look whether you have, signing in calls for the look. */
    @Test fun withoutASessionNothingIsAskedForAndNoLookIsPlanned() = assertEquals(CloudFill.Next(), next(lib(ids(30)), session = false))

    @Test fun whatIsGoneFailedOrIsToStayHereIsPassedOver() {
        val s = lib(listOf("ok", "gone", "failed", "never", "phone", "asked", "there"), here = listOf("saved"))
            .let { it.copy(clips = it.clips + clip("${OnlineSource.FikFap.prefix}1"), onlineOnly = it.onlineOnly + "${OnlineSource.FikFap.prefix}1" + "saved") }
            .copy(failures = fails("gone" to true, "failed" to false), online = mapOf("asked" to false, "there" to true), stays = mapOf("never" to Stay.NEVER, "phone" to Stay.PHONE))
        assertEquals(listOf("ok", "phone", "there"), CloudFill.left(s))
        // One in the cloud already isn't on RedGifs only any more.
        assertEquals(listOf("phone", "there"), CloudFill.left(s.copy(cloudFiles = mapOf("ok-hd.mp4" to CloudOnlyRow("ok-hd.mp4", "ok", 1, 1, "m", "f", "p", "s", 1)))))
        // "Try again" takes the failure back: then it is one of them again.
        assertTrue("failed" in CloudFill.left(s.copy(failures = emptyMap())))
    }

    /** Never in a circle: what came back without being saved, or a run of failures, is left alone for some hours. */
    @Test fun afterARunThatWentWrongItRests() {
        val all = ids(40)
        fun after(n: Int, at: Long = t0 - hour) = AutoState(asked = all.take(n).toSet(), askedAt = at)
        // Taken out of the queue by you: none of the others either, until six hours after they were asked for.
        val s = lib(all.drop(5), here = all.take(5))
        assertEquals(CloudFill.Next(wait = 5 * hour, why = CloudFill.LATER), next(s, after(20)))
        val later = next(s, after(20, t0 - 6 * hour))
        assertEquals(35, later.ids.size)
        assertEquals("those that came back have their turn last", all.drop(20) + all.subList(5, 20), later.ids)
        // Half of them failed, or are said to be gone: more than the clips' own fault.
        val bad = lib(all.drop(10), here = all.take(10)).let { it.copy(failures = all.subList(10, 20).associateWith { fail(it == "r11") }) }
        assertEquals(CloudFill.Next(wait = 5 * hour, why = CloudFill.LATER), next(bad, after(20)))
        // One or two of a short run say nothing: that is what is left when it gave way to something of yours.
        assertEquals(30, next(lib(all.drop(10), here = all.take(8)).copy(failures = all.subList(8, 10).associateWith { fail(false) }), AutoState(asked = all.subList(8, 10).toSet(), askedAt = t0 - hour)).ids.size)
        // Fewer: they stay out, the others go on at once.
        val few = lib(all.drop(11), here = all.take(11)).let { it.copy(failures = all.subList(11, 20).associateWith { fail(false) }) }
        assertEquals(all.drop(20), next(few, after(20)).ids)
        // All of them saved: nothing to wait for. And a clock that was put back holds nothing up.
        assertEquals(20, next(lib(all.drop(20), here = all.take(20)), after(20)).ids.size)
        assertEquals(35, next(s, after(20, t0 + 100 * hour)).ids.size)
        assertEquals(1, next(lib(listOf("new"), here = ids(1, "h")).copy(failures = fails("r1" to false)), AutoState(asked = setOf("r1"), askedAt = t0 - 7 * hour)).ids.size)
    }

    @Test fun whatWasAskedForLastIsKeptWithTheRest() {
        val s = AutoState().listDone(t0, "A", emptySet()).copy(asked = setOf("r1", "r2"), askedAt = t0, refused = -7)
        assertEquals(s, AutoState.fromJson(s.toJson()))
        // Written by the version before.
        val old = org.json.JSONObject(s.toJson()).apply { remove("asked"); remove("askedAt"); remove("refused") }.toString()
        assertEquals(s.copy(asked = emptySet(), askedAt = 0, refused = 0), AutoState.fromJson(old))
        // What backing up notes doesn't touch it.
        assertEquals(s.asked, s.next(t0 + 1, setOf("a.mp4"), "B").state.filesDone(t0 + 2, emptySet()).listDone(t0 + 3, "B", emptySet()).gaveUp(t0 + 4).asked)
    }

    @Test fun settingsSaysHowManyAreLeftAndWhatTheyWaitFor() {
        fun said(s: LibraryState, why: String? = null) = CloudFill.said(s, why)
        assertEquals("908 clips · go to the cloud by themselves", said(lib(ids(908))))
        assertEquals("1 clip · goes to the cloud by itself", said(lib(ids(1))))
        assertEquals("0 clips", said(lib(emptyList())))
        assertEquals("1,200 clips · uploads are paused", said(lib(ids(1200)), "uploads are paused"))
        // Only what could go is held by anything.
        assertEquals("1 clip · 1 removed", said(lib(ids(1)).copy(failures = fails("r1" to true)), "sign in to RedGifs first"))
        val some = lib(ids(9)).copy(failures = fails("r1" to false, "r2" to false, "r3" to true), online = mapOf("r3" to false, "r4" to false))
        assertEquals("9 clips · 5 go to the cloud by themselves · 2 failed · 2 removed", said(some))
        assertEquals("1 clip · 1 failed", said(lib(ids(1)).copy(failures = fails("r1" to false))))
    }

    /** After a restore without its file, a clip of another site is one of them: then the name isn't RedGifs' alone, wherever they are counted. */
    @Test fun theNameFitsTheClipsThatAreCounted() {
        val s = lib(ids(2)); assertEquals("On RedGifs only", s.onlineLabel); assertEquals("On RedGifs only", lib(emptyList()).onlineLabel)
        val other = clip("${OnlineSource.Reddit.prefix}abc").copy(sources = setOf("Reddit"))
        val more = s.copy(clips = s.clips + other, onlineOnly = s.onlineOnly + other.id)
        assertEquals("On their sites only", more.onlineLabel); assertEquals("3 clips · 2 go to the cloud by themselves", CloudFill.said(more))
        assertEquals(3, visibleClips(more, Filter.Online, "", null, AdvFilters()).size)
        // Once its file is there, it is RedGifs' again.
        assertEquals("On RedGifs only", more.copy(qualities = mapOf(other.id to setOf(Quality.HD))).onlineLabel)
    }

    @Test fun whereClipsAreKeptInTheCloudOnlyNothingIsOfferedOnRedGifsOnly() {
        for (online in listOf(true, false)) assertEquals(listOf(SaveTo.Usual, SaveTo.Both, SaveTo.PhoneOnly), saveOptions(Keep.Cloud, online))
        for (mode in listOf(Keep.Phone, Keep.Backup)) { assertEquals(SaveTo.Online, saveOptions(mode, true).last()); assertFalse(SaveTo.Online in saveOptions(mode, false)) }
    }

    /** The place is named: the owner's cloud, or RedGifs. */
    @Test fun theNamesSayWhichPlace() {
        assertEquals("In my cloud only", Keep.Cloud.label); assertEquals("My cloud", Keep.Cloud.save)
        assertEquals("In my cloud only", SaveTo.CloudOnly.label); assertEquals("On RedGifs only", SaveTo.Online.label)
        // The stored values are as they were.
        assertEquals(listOf("Phone", "Backup", "Cloud"), Keep.entries.map { it.name })
        val texts = java.io.File("src/main/java/app/redgrab").walk().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().filter { !it.trim().startsWith("//") && !it.trim().startsWith("*") && !it.trim().startsWith("/**") }.flatMap { l -> Regex("\"([^\"]*)\"").findAll(l).map { it.groupValues[1] } }
        }.toList()
        assertTrue("${texts.size}", texts.size > 2000)
        // (In small letters they are search words: the old names still find the rows.)
        assertEquals(emptyList<String>(), texts.filter { Regex("Online only|Cloud only|Keep online|keep online\\b(?! (in|remove))|keep in cloud|in the cloud only|Kept online").containsMatchIn(it) }
            .filterNot { it.startsWith("library size space") })
        // Settings finds the rows by the old names and the new ones, a word at a time.
        val space = texts.single { it.startsWith("library size space") }
        for (q in listOf("online only", "cloud only", "keep online", "keep in cloud", "on redgifs only", "in my cloud only", "keep on redgifs", "on their sites only"))
            assertEquals(q, emptyList<String>(), q.split(' ').filter { it !in space })
        val mode = texts.single { it.startsWith("mode phone") }; for (q in listOf("cloud only", "in my cloud only", "phone with cloud backup")) assertTrue(q, q.split(' ').all { it in mode })
        val where = texts.single { it.startsWith("save redgifs videos to") }; for (q in listOf("online only", "on redgifs only")) assertTrue(q, q.split(' ').all { it in where })
    }
}
