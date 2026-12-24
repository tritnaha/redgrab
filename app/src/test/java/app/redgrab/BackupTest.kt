package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private fun clip(id: String, kind: Int = ClipRow.LIBRARY, pos: Int = 0, file: String? = null) = ClipRow(
        id = id, kind = kind, pos = pos, hd = "https://media.example/$id.mp4", sd = null, thumb = null, duration = 12.5, width = 720, height = 1280,
        hasAudio = true, user = "someone", created = 1_700_000_000, sources = listOf("Liked", "Collection").pack(), tags = listOf("a", "b").pack(),
        views = 10_000_000_000L, likes = 3, nicheIds = "", sexuality = "", verified = false, description = "line one\nline \"two\"", colIds = "", file = file)

    @Test fun everythingInABackupComesBackAsItWas() {
        val d = Backup.Data(
            made = 1_766_000_000_000, build = 123, withFiles = true,
            clips = listOf(clip("a"), clip("imp-x", ClipRow.IMPORTED, 0, "imported/x.mp4")),
            hidden = listOf("h"), onlineOnly = listOf("o"),
            copies = listOf(CopyRow("a-edit-1", "a", "a-edit-1.mp4", "trim", 5, 3.0, false, 720, 1280)),
            niches = listOf(NicheRow("n1", "Niche")),
            overrides = listOf(OverrideRow("a", null, null, listOf("x", "y").pack(), null)),
            localCols = listOf(LocalColRow("c1", "Best", 0, 9, null)),
            members = listOf(LocalMemberRow("c1", "a", 11)),
            watched = listOf("liked"),
            shown = listOf(ShownRow("a", 1, 2, 3, 4, 5, "u", "t", "n")),
            events = listOf(EventRow(n = 7, clip = "a", kind = 1, at = 99)),
            syncs = listOf(SyncRow(100, 5, 1, 0, 1)),
            values = mapOf("theme" to "dark", "columns" to 4, "lastFullSync" to 5L, "volumeLimit" to 70, "x" to 0.5f, "sfw" to true),
        )
        val back = Backup.fromJson(Backup.toJson(d))
        assertEquals(d.copy(events = listOf(EventRow(n = 0, clip = "a", kind = 1, at = 99))), back)
        // The kind of each value is kept: an Int stays an Int, a Float a Float.
        assertEquals(4, back.values["columns"])
        assertEquals(5L, back.values["lastFullSync"])
        assertEquals(0.5f, back.values["x"])
    }

    @Test fun aFileThatIsNoBackupOrOfANewerKindIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { Backup.fromJson("""{"clips":[]}""") }
        val newer = assertThrows(IllegalArgumentException::class.java) { Backup.fromJson("""{"format":${Backup.FORMAT + 1}}""") }
        assertTrue(newer.message!!.contains("newer"))
    }

    @Test fun filesAreOnlyWrittenWhereTheyBelong() {
        assertEquals("abc.mp4", Backup.target("files/abc.mp4"))
        assertEquals("abc-edit-2.mp4", Backup.target("files/abc-edit-2.mp4"))
        assertEquals("imported/holiday.gif", Backup.target("files/imported/holiday.gif"))
        assertEquals("imported/Holiday/Beach/a.mp4", Backup.target("files/imported/Holiday/Beach/a.mp4"))
        for (bad in listOf("abc.mp4", "files/../abc.mp4", "files/other/abc.mp4", "files/imported/../../x.mp4", "files/a/b/c.mp4", "files/imported//x.mp4", "files/imported/./x.mp4",
            "files/imported/a/../x.mp4", "files/imported/.a/x.mp4", "files/imported/a\\b/x.mp4", "files/imported/" + "a/".repeat(ImportFolders.DEPTH + 1) + "x.mp4",
            "files/.hidden.mp4", "files/abc.mp4.part", "files/notes.txt", "files/", "files/imported/", "backup.json")) {
            assertNull(bad, Backup.target(bad))
        }
    }

    @Test fun anImportedFolderKeepsItsNameAndGetsACollection() {
        assertEquals("Holiday", ImportFolders.place(listOf("Holiday")))
        assertEquals("Holiday/Beach", ImportFolders.place(listOf("Holiday", "Beach")))
        // Whatever the folders are called and however deep they lie, a backup takes what is in them.
        for (names in listOf(listOf("..", ".hidden", "a:b"), List(20) { "d$it" }, listOf("x".repeat(200), " "))) {
            val path = "imported/${ImportFolders.place(names)}/a.mp4"
            assertEquals(path, Backup.target("files/$path"))
            assertEquals(ImportFolders.place(names), ImportFolders.of(path))
        }
        assertNull(ImportFolders.of("imported/a.mp4")); assertNull(ImportFolders.of("a.mp4"))
        assertEquals("Holiday / Beach", ImportFolders.collection("Holiday/Beach"))
        val long = ImportFolders.collection("Holiday/" + "x".repeat(60) + "/Beach")
        assertTrue(long, long.length <= 60 && long.endsWith("/ Beach"))
        assertEquals("Holiday - Beach", ExportPlan.folder("Holiday / Beach"))
        val ids = setOf("brightwave")
        assertEquals("imported/Holiday/Beach/a.mp4", BringIn.place("imported/Holiday/Beach/a.mp4", ids, emptySet()))
        assertEquals("brightwave.mp4", BringIn.place("imported/Holiday/brightwave.mp4", ids, emptySet()))
    }

    @Test fun aRestoreAddsOnlyWhatIsMissingAndKeepsOnlineWhatHasNoFile() {
        val rows = listOf(clip("have"), clip("on-phone"), clip("not-on-phone", ClipRow.EXTRA), clip("imp-back", ClipRow.IMPORTED, 0, "imported/b.mp4"),
            clip("imp-lost", ClipRow.IMPORTED, 0, "imported/l.mp4"), clip("on-phone", ClipRow.EXTRA))
        val onPhone = setOf("on-phone", "imp-back")
        val (add, online) = Backup.newClips(rows, have = setOf("have"), onPhone = { it.id in onPhone }, nextPos = 40)
        assertEquals(listOf("on-phone", "not-on-phone", "imp-back"), add.map { it.id })
        // From a site: added as saved ones, after yours; a file you imported keeps its kind and its file.
        assertEquals(listOf(ClipRow.EXTRA, ClipRow.EXTRA, ClipRow.IMPORTED), add.map { it.kind })
        assertEquals(listOf(40, 41), add.take(2).map { it.pos })
        assertEquals(listOf(null, null, "imported/b.mp4"), add.map { it.file })
        assertEquals(setOf("not-on-phone"), online)
    }

    @Test fun collectionsOfTheSameNameBecomeOneAndTheOthersAreAddedAfterYours() {
        val mine = listOf(LocalColRow("m1", "Best", 0, 1, null), LocalColRow("dup", "Mine", 1, 1, null))
        val theirs = listOf(LocalColRow("t1", " best ", 0, 1, null), LocalColRow("t2", "New one", 1, 1, "rg9"), LocalColRow("dup", "Other", 2, 1, null))
        val (map, add) = Backup.collections(mine, theirs)
        assertEquals(mapOf("t1" to "m1", "t2" to "t2"), map)
        assertEquals(listOf("t2"), add.map { it.id })
        assertEquals(2, add.single().pos)
    }

    @Test fun followsAndSearchesAreAddedToYours() {
        assertEquals("cats\ndogs\nbirds", Backup.mergeLines("cats\ndogs", "Dogs\nbirds\n\ncats"))
        assertEquals("x", Backup.mergeLines("", "x"))
        assertTrue(Backup.isFollow("follow.RedGifs") && Backup.isFollow("recent.Reddit") && Backup.isFollow("creatorSeen.FikFap") &&
            Backup.isFollow("followedTags") && Backup.isFollow("history"))
        assertTrue(!Backup.isFollow("follow.") && !Backup.isFollow("token") && !Backup.isFollow("folder"))
    }

    @Test fun noSignInOrSaveFolderIsEverASetting() {
        for (k in listOf("token", "rgLogin", "ua", "tokenExp", "folder", "folderLabel", "redditAccess", "redditRefresh", "redditUser",
            "sexCookie", "redditClientId", "lastFullSync", "lastSynced", "lastSeenBuild", "storageJob", "savedTop")) {
            assertTrue(k, k !in Backup.SETTINGS && !Backup.isFollow(k))
        }
    }
}
