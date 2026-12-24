package app.redgrab

import org.json.JSONArray
import org.json.JSONObject

/**
 * How an edited file came to be: the clip and the very file it was made from ([bytes], [md5]), and every edit since, in
 * order, with its exact settings. Enough to make it again from that file; the file itself may be on its site, in a backup
 * or gone. Kept for edited copies and for edits that took the original's place.
 */
data class EditRecipe(val clip: String, val file: String, val bytes: Long, val md5: String, val steps: List<EditParams>) {
    fun toJson(): String = JSONObject().put("v", 1).put("clip", clip).put("file", file).put("bytes", bytes).put("md5", md5)
        .put("steps", JSONArray().also { a -> steps.forEach { a.put(json(it)) } }).toString()

    companion object {
        /** The recipe after [p] was applied to a file: [before] is that file's own, null when it is no edit itself. */
        fun after(before: EditRecipe?, clip: String, file: String, bytes: Long, md5: String, p: EditParams) =
            before?.let { it.copy(steps = it.steps + p) } ?: EditRecipe(clip, file, bytes, md5, listOf(p))

        /** null for one that can't be read, or that a newer version wrote. */
        fun fromJson(s: String?): EditRecipe? = runCatching {
            val j = JSONObject(s!!)
            require(j.getInt("v") == 1)
            val a = j.getJSONArray("steps")
            EditRecipe(j.getString("clip"), j.getString("file"), j.getLong("bytes"), j.getString("md5"), (0 until a.length()).map { params(a.getJSONObject(it)) })
        }.getOrNull()

        private fun json(p: EditParams) = JSONObject().put("start", p.startMs).put("end", p.endMs).put("fadeIn", p.fadeInMs).put("fadeOut", p.fadeOutMs).put("mute", p.mute)
            .put("look", p.adjust.look.name).put("brightness", p.adjust.brightness.toDouble()).put("contrast", p.adjust.contrast.toDouble())
            .put("saturation", p.adjust.saturation.toDouble()).put("rotation", p.adjust.rotation).put("mirror", p.adjust.mirror)
            .put("crop", JSONArray(listOf(p.crop.left, p.crop.top, p.crop.right, p.crop.bottom).map { it.toDouble() }))

        private fun params(j: JSONObject): EditParams {
            val c = j.getJSONArray("crop")
            fun at(i: Int) = c.getDouble(i).toFloat()
            return EditParams(j.getLong("start"), j.getLong("end"), j.getLong("fadeIn"), j.getLong("fadeOut"), j.getBoolean("mute"),
                Adjust(Look.valueOf(j.getString("look")), j.getDouble("brightness").toFloat(), j.getDouble("contrast").toFloat(), j.getDouble("saturation").toFloat(),
                    j.getInt("rotation"), j.getBoolean("mirror")), CropRect(at(0), at(1), at(2), at(3)))
        }
    }
}

/** The recipe of the saved file [name], as long as it is still the file it was written for. */
fun Library.recipeOf(name: String, bytes: Long): EditRecipe? = store.edit(name)?.takeIf { it.bytes == bytes }?.let { EditRecipe.fromJson(it.recipe) }

internal fun Library.noteEdit(name: String, bytes: Long, recipe: EditRecipe) = store.putEdits(listOf(EditRow(name, bytes, recipe.toJson())))
