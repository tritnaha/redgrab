package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditRecipeTest {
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
        val r = EditRecipe("abc", "abc-hd.mp4", 1, "m", listOf(look))
        assertNull(EditRecipe.fromJson(null)); assertNull(EditRecipe.fromJson("")); assertNull(EditRecipe.fromJson("{}"))
        assertNull(EditRecipe.fromJson(r.toJson().replace("\"v\":1", "\"v\":2")))
        assertNull(EditRecipe.fromJson(r.toJson().replace("Noir", "Unknown")))
    }

    @Test fun aBackupTakesItAlong() {
        val d = Backup.Data(1, 1, true, edits = listOf(EditRow("abc-edit-1.mp4", 50, EditRecipe("abc", "abc-hd.mp4", 1, "m", listOf(trim)).toJson())))
        assertEquals(d.edits, Backup.fromJson(Backup.toJson(d)).edits)
    }
}
