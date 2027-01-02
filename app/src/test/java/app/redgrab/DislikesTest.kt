package app.redgrab

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What was disliked, as it is kept: the file, the backup, and what follows from it. */
class DislikesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val blackMen = Disliked.Kind(DislikeWords.of(DislikeWords.BLACK_MAN))
    private val hats = Disliked.Kind(Want(null, "tall hats"))
    private val ann = Disliked.By(Creators.Creator(OnlineSource.RedGifs, "Ann"))
    private fun v(vararg x: Float) = Vec.small(x)!!
    private fun ex(id: String, at: Long = 1, v: String? = v(1f, -.5f, 0f), thumb: String? = "https://x.invalid/$id.jpg") = Example(id, at, v, thumb)
    private fun store(f: File) = DislikeStore(f) { it() }

    @Test fun vectorsKeepTheirDirectionInEightBits() {
        assertArrayEquals(floatArrayOf(127f, -64f, 0f), Vec.small(v(.02f, -.0101f, 0f))!!, 0f)
        assertNull(Vec.small(floatArrayOf(0f, 0f))); assertNull(Vec.small(floatArrayOf(Float.NaN, 1f))); assertNull(Vec.small(floatArrayOf())); assertNull(Vec.small("not base64 !"))
        val whole = listOf(floatArrayOf(.25f, -3f), floatArrayOf(1e-7f, 8f))
        val back = Vec.whole(Vec.whole(whole), 2)!!
        assertEquals(2, back.size); whole.zip(back).forEach { (a, b) -> assertArrayEquals(a, b, 0f) }
        assertNull(Vec.whole(Vec.whole(whole), 3))
    }

    @Test fun whatIsKeptComesBackAsItWas() {
        val f = File(tmp.root, "dislikes.json")
        val all = Dislikes(listOf(
            Dislike(blackMen, 10, disliked = listOf(ex("a", 5), ex("b", 4, v = null)), wrong = listOf(ex("c", 6, thumb = null))),
            Dislike(hats, 11, on = false, switched = 12, said = Vec.whole(listOf(floatArrayOf(1f, 2f, 3f)))), Dislike(ann, 13), Dislike(Disliked.One("onlyone"), 14)))
        store(f).change { all }
        // As after an update of the app: read by another store, from the file.
        assertEquals(all, store(f).now())
        assertFalse(File(f.path + ".new").exists())
        assertEquals(listOf("kind:black man", "words:tall hats", "by:RedGifs|ann", "clip:onlyone"), all.list.map { it.key })
        assertEquals(listOf("Black men", "@Ann", "This clip"), listOf(all.list[0], all.list[2], all.list[3]).map { it.label })
        // Off: it hides nothing, but what was disliked by it still doesn't speak for what is liked.
        assertEquals(listOf("kind:black man"), all.kinds.map { it.key })
        assertEquals(setOf("a", "b", "onlyone"), all.clips.keys)
        assertEquals(setOf("a", "b", "onlyone"), all.said)
        assertEquals(setOf("RedGifs|ann"), all.creators.keys)
    }

    @Test fun aDamagedFileIsSetAsideAndABadEntryLeftOut() {
        val f = File(tmp.root, "dislikes.json").apply { writeText("{\"format\":1,\"rules\":[{\"te") }
        val s = store(f)
        assertTrue(s.now().isEmpty)
        assertEquals("{\"format\":1,\"rules\":[{\"te", File(f.path + ".damaged").readText())
        s.change { it.with(Dislike(blackMen, 1)) }
        assertEquals(1, store(f).now().list.size)
        // Something this version doesn't know, a site that is no site, a name that is no clip: those alone are lost.
        val o = Dislikes(listOf(Dislike(blackMen, 1), Dislike(ann, 2))).json()
        o.getJSONArray("rules").put(JSONObject("""{"made":3,"smell":"x"}""")).put(JSONObject("""{"made":3,"site":"Nowhere","name":"x"}""")).put(JSONObject("""{"made":3,"clip":"../x"}""")).put(7)
        assertEquals(listOf(blackMen.key, ann.key), Dislikes.read(o).list.map { it.key })
    }

    @Test fun anotherModelDropsItsNumbersAndKeepsTheClips() {
        val had = Dislikes(listOf(Dislike(hats, 1, disliked = listOf(ex("a")), wrong = listOf(ex("b")), said = "AAAA")))
        val d = Dislikes.read(had.json().put("model", "look-2")).list.single()
        assertNull(d.said)
        assertEquals(listOf(Example("a", 1, null, "https://x.invalid/a.jpg")), d.disliked)
        assertEquals(listOf("b" to null), d.wrong.map { it.clip to it.v })
        assertEquals("AAAA", Dislikes.read(had.json()).list.single().said)
    }

    @Test fun aClipIsAnExampleOrAMistakeAsYouSaidLast() {
        var d = Dislike(blackMen, 1).with(ex("a", 1), wrong = false).with(ex("b", 2), wrong = false).with(ex("a", 3, v = null, thumb = null), wrong = true)
        assertEquals(listOf("b"), d.disliked.map { it.clip }); assertEquals(listOf("a"), d.wrong.map { it.clip })
        // What was known of its picture stays.
        assertEquals(v(1f, -.5f, 0f), d.wrong[0].v); assertEquals("https://x.invalid/a.jpg", d.wrong[0].thumb)
        // The newest sixty are learned from, the names of the ones before them are kept a good while longer.
        for (i in 1..600) d = d.with(ex("n$i", 10L + i), wrong = false)
        assertEquals(500, d.disliked.size); assertEquals(60, d.disliked.count { it.v != null }); assertTrue(d.disliked.take(60).all { it.v != null })
        assertEquals("n600", d.disliked.first().clip); assertNull(d.disliked[60].thumb)
    }

    @Test fun aBackupIsAddedToWhatIsThere() {
        val mine = Dislikes(listOf(
            Dislike(blackMen, 10, on = false, switched = 50, disliked = listOf(ex("a", 5), ex("b", 6, v = null)), wrong = listOf(ex("c", 7))), Dislike(ann, 3)))
        val theirs = Dislikes(listOf(
            Dislike(Disliked.One("z1"), 9), Dislike(blackMen, 8, on = true, switched = 40, disliked = listOf(ex("c", 9), ex("d", 2), ex("b", 1)), wrong = listOf(ex("a", 4)))))
        val m = Dislikes.merge(mine, theirs)
        assertEquals(listOf(blackMen.key, ann.key, "clip:z1"), m.list.map { it.key })
        val d = m.list[0]
        assertEquals(listOf(8L, 50L), listOf(d.made, d.switched)); assertFalse("the last switch counts", d.on)
        // Each clip once: "c" was called a mistake before it was disliked there, "a" the other way round.
        assertEquals(listOf("c", "b", "a", "d"), d.disliked.map { it.clip }); assertTrue(d.wrong.isEmpty())
        assertTrue("b's picture was known in the backup", d.disliked.all { it.v != null })
        // The other way round it is the same but for the order of the list, and a second time changes nothing.
        assertEquals(m.list.toSet(), Dislikes.merge(theirs, mine).list.toSet())
        assertEquals(m, Dislikes.merge(m, theirs))
        // Through a backup and back.
        val data = Backup.Data(1, 1, false, dislikes = m)
        assertEquals(m, Backup.fromJson(Backup.toJson(data)).dislikes)
        assertFalse("a library without any has nothing of it in its backup", JSONObject(Backup.toJson(data.copy(dislikes = Dislikes()))).has("dislikes"))
        assertTrue(Backup.fromJson(Backup.toJson(data).replace("\"rules\"", "\"rulez\"")).dislikes.isEmpty)
        assertTrue(Backup.isFollow("hiddenTags") && !Backup.isFollow("hiddenTagsAgreed") && !Backup.isFollow("hiddenTagsAt"))
    }

    /** What was typed before the app knew it as a kind is that kind from now on, with what it has learned, and once. What is typed since is left as it is read. */
    @Test fun wordsThatHaveBecomeAKindAreThatKind() {
        val pegging = Disliked.Kind(DislikeWords.of(DislikeWords.PEGGING)); fun words(t: String) = Disliked.Kind(Want(null, t))
        val old = Dislikes(listOf(Dislike(words("strap ons"), 9, on = false, switched = 9, disliked = listOf(ex("a", 9)), said = "AAAA"), Dislike(hats, 8), Dislike(words("pegging"), 7, switched = 7, disliked = listOf(ex("b", 7)))))
        val d = Dislikes.read(old.json().put("format", 1)); assertEquals(listOf(pegging.key, hats.key), d.list.map { it.key })
        assertEquals(listOf("a", "b"), d.list[0].disliked.map { it.clip }); assertTrue("one of them hid such clips", d.list[0].on); assertEquals(listOf(7L, 7L), listOf(d.list[0].made, d.list[0].switched)); assertEquals("Pegging", d.list[0].label)
        assertEquals(old, Dislikes.read(old.json()))
    }

    /** Up to 13.129 a clip you opened stood there as wrong. It stays shown, also when a backup from before that is put back; one from after it hides it. */
    @Test fun whatWasOpenedInAnOlderVersionStaysShown() {
        fun old(d: Dislike) = Dislikes.read(Dislikes(listOf(d)).json().put("format", 1))
        val mine = old(Dislike(blackMen, 1, wrong = listOf(ex("x", 9)))); val m = mine.list.single(); assertEquals(0, m.toldWrong); assertEquals(0, m.learned); assertEquals(setOf("x"), mine.shown)
        assertEquals(setOf("x"), Dislikes.merge(mine, old(Dislike(blackMen, 1, disliked = listOf(ex("x", 5))))).shown)
        assertEquals(setOf("x"), Dislikes.merge(mine, old(Dislike(blackMen, 1, disliked = listOf(ex("x", 12))))).clips.keys)
        assertEquals(mine, Dislikes.read(mine.json()))
    }

    @Test fun someWordsWouldLeaveNothing() {
        for (t in listOf("women", "girls", "people", "couple", "sex", "Hot women", "a girl", "the", "x", "sexy girls and women", "!!")) assertTrue(t, Dislikes.tooWide(Want(null, t)))
        for (t in listOf("feet", "women with tattoos", "tall hats", "pregnant women", "vr", "old men")) assertFalse(t, Dislikes.tooWide(Want(null, t)))
        for (w in DislikeWords.MAIN) assertFalse(Dislikes.tooWide(w))
    }
}
