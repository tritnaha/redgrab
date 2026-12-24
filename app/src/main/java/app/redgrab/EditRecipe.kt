package app.redgrab

import org.json.JSONArray
import org.json.JSONObject

/**
 * How an edited file came to be: the clip and the very file it was made from ([bytes], [md5]), and every edit since, in
 * order, with its exact settings; none for a file that was only made smaller. Enough to make it again from that file; the file itself may be on its site, in a backup
 * or gone. Kept for edited copies and for edits that took the original's place.
 */
data class EditRecipe(val clip: String, val file: String, val bytes: Long, val md5: String, val steps: List<EditParams>) {
    fun toJson(): String = JSONObject().put("v", 1).put("clip", clip).put("file", file).put("bytes", bytes).put("md5", md5)
        .put("steps", JSONArray().also { a -> steps.forEach { a.put(json(it)) } }).toString()

    companion object {
        /** The recipe after [p] was applied to a file: [before] is that file's own, null when it is no edit itself. */
        fun after(before: EditRecipe?, clip: String, file: String, bytes: Long, md5: String, p: EditParams?) =
            before?.let { it.copy(steps = it.steps + listOfNotNull(p)) } ?: EditRecipe(clip, file, bytes, md5, listOfNotNull(p))

        /** null for one that can't be read, or that a newer version wrote. */
        fun fromJson(s: String?): EditRecipe? = runCatching {
            val j = JSONObject(s!!)
            require(j.getInt("v") == 1)
            // It may come from a backup: only a file that belongs in the save folder.
            require(Backup.target(Backup.FILES + j.getString("file")) != null && j.getString("md5").length == 32)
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

internal fun Library.noteEdit(name: String, bytes: Long, recipe: EditRecipe) {
    store.putEdits(listOf(EditRow(name, bytes, recipe.toJson())))
    // An edit that takes its original's place changes nothing that is listed: said here.
    AutoUpload.changed(ctx)
}

/**
 * How the file of [clip] comes to be once [p] is applied to it (null: it is only made smaller). Reads the file as it is
 * now, so it is asked for before that may be replaced; null when it can't be read.
 */
internal fun Library.recipeAfter(clip: Clip, p: EditParams?): EditRecipe? = runCatching {
    val (uri, q) = localFile(clip) ?: error("no file")
    val name = clip.copyFile ?: q!!.fileName(clip.id)
    var bytes = 0L
    val md5 = ElgigantenCloud.md5(ctx.contentResolver.openInputStream(uri) ?: error("no file")) { bytes = it }
    EditRecipe.after(recipeOf(name, bytes), clip.id, name, bytes, md5, p)
}.onFailure { AppLog.w("What a file was made from isn't noted: ${it.message}") }.getOrNull()

/** Of [items], the edited files whose settings are known, unless you want those uploaded as files too. */
internal fun Library.editNotes(items: List<BackupItem>): Map<String, EditRecipe> {
    if (prefs.uploadEdits) return emptyMap()
    val size = items.associate { it.path to it.size }
    return store.edits().filter { size[it.name] == it.bytes }.mapNotNull { e -> EditRecipe.fromJson(e.recipe)?.let { e.name to it } }.toMap()
}
