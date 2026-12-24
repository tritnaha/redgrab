package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditRecipeTest {
    private val md5 = "0123456789abcdef0123456789abcdef"
    private val trim = EditParams(1234, 5678, 0, 0, mute = false)
    private val look = EditParams(0, 4444, 500, 250, mute = true, Adjust(Look.Noir, 0.1f, -0.35f, 42.5f, 270, true), CropRect(0.1f, 0.2f, 0.93f, 1f))

    @Test fun everySettingComesBackExactly() {
        val r = EditRecipe("abc", "abc-hd.mp4", 4_000_000_000, "0123456789abcdef0123456789abcdef", listOf(trim, look))
        assertEquals(r, EditRecipe.fromJson(r.toJson()))
    }

    @Test fun anEditOfAnEditStillLeadsToTheOriginal() {
        val one = EditRecipe.after(null, "abc", "abc-hd.mp4", 100, "m1", trim)
        assertEquals(EditRecipe("abc", "abc-hd.mp4", 100, "m1", listOf(trim)), one)
        val two = EditRecipe.after(one, "abc-edit-1", "abc-edit-1.mp4", 50, "m2", look)
        assertEquals(EditRecipe("abc", "abc-hd.mp4", 100, "m1", listOf(trim, look)), two)
    }

    @Test fun whatCantBeReadIsNoRecipe() {
        val r = EditRecipe("abc", "abc-hd.mp4", 1, md5, listOf(look))
        assertEquals(r, EditRecipe.fromJson(r.toJson()))
        assertNull(EditRecipe.fromJson(null)); assertNull(EditRecipe.fromJson("")); assertNull(EditRecipe.fromJson("{}"))
        assertNull(EditRecipe.fromJson(r.toJson().replace("\"v\":1", "\"v\":2")))
        assertNull(EditRecipe.fromJson(r.toJson().replace("Noir", "Unknown")))
        // One in a backup may name anything: only a file that belongs in the save folder is looked for.
        for (f in listOf("../abc.mp4", "other/abc.mp4", "abc.sh", "")) assertNull(f, EditRecipe.fromJson(r.copy(file = f).toJson()))
        assertNull(EditRecipe.fromJson(r.copy(md5 = "short").toJson()))
    }

    @Test fun makingSmallerIsNoEditButLeadsToTheOriginalToo() {
        val small = EditRecipe.after(null, "abc", "abc-hd.mp4", 100, md5, null)
        assertEquals(emptyList<EditParams>(), small.steps)
        assertEquals(small, EditRecipe.fromJson(small.toJson()))
        assertEquals(EditRecipe("abc", "abc-hd.mp4", 100, md5, listOf(trim)), EditRecipe.after(small, "abc", "abc-hd.mp4", 60, "m2", trim))
        assertEquals(listOf(trim), EditRecipe.after(EditRecipe.after(null, "abc", "abc-hd.mp4", 100, md5, trim), "abc", "abc-hd.mp4", 60, "m2", null).steps)
    }

    @Test fun aBackupTakesItAlong() {
        val d = Backup.Data(1, 1, true, edits = listOf(EditRow("abc-edit-1.mp4", 50, EditRecipe("abc", "abc-hd.mp4", 1, "m", listOf(trim)).toJson())))
        assertEquals(d.edits, Backup.fromJson(Backup.toJson(d)).edits)
    }
}
