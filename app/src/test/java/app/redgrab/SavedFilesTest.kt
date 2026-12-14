package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Saved" follows the files in the save folder: what a look at the folder is read as, and which history rows it ends. */
class SavedFilesTest {

    @Test fun aFoldersNamesAreReadAsQualitiesAndUnfinishedDownloads() {
        val (found, parts) = Library.readNames(listOf(
            "clipone-hd.mp4", "clipone-sd.mp4", "cliptwo.mp4", "ClipThree-HD.MP4", "sx-12-hd.mp4",
            "clipfour-hd.part", "clipfive-hd.mp4.new", "clipsix-hd.mp4.old", "clipone-edit-1.mp4", ".nomedia", "notes.txt"))
        assertEquals(setOf(Quality.HD, Quality.SD), found["clipone"])
        assertEquals(setOf(Quality.LEGACY), found["cliptwo"])
        assertEquals(setOf(Quality.HD), found["clipthree"])
        assertEquals(setOf(Quality.HD), found["sx-12"])
        // A file in the middle of being replaced is there; one that is still arriving is not.
        assertEquals(setOf(Quality.HD), found["clipsix"])
        assertTrue("clipfive" !in found && "clipfour" !in found)
        assertEquals(setOf("clipfour"), parts)
        // Edited copies are kept track of by themselves; other files are nothing to the library.
        assertEquals(setOf("clipone", "cliptwo", "clipthree", "sx-12", "clipsix"), found.keys)
    }

    @Test fun aRowWhoseFileIsGoneEndsAndTheOthersStay() {
        val found = mapOf("clipone" to setOf(Quality.HD), "cliptwo" to setOf(Quality.LEGACY))
        val rows = listOf(
            SavedRow("clipone", "HD", 100), SavedRow("clipone", "SD", 100),   // the SD file was deleted, the HD one is there
            SavedRow("cliptwo", "LEGACY", 0), SavedRow("cliptwo", "something older versions wrote", 0),
            SavedRow("clipthree", "HD", 100),                                  // gone altogether
            SavedRow("clipfour", "HD", 500), SavedRow("clipfive", "HD", 700),  // saved while, or after, the folder was looked at
        )
        val gone = Library.goneRows(rows, found, since = 500)
        assertEquals(listOf("clipone" to "SD", "clipthree" to "HD"), gone.map { it.id to it.quality })
        // Nothing found (an empty folder that was really read): everything from before the look ends.
        assertEquals(5, Library.goneRows(rows, emptyMap(), since = 500).size)
        assertTrue(Library.goneRows(emptyList(), found, since = 500).isEmpty())
    }
}
