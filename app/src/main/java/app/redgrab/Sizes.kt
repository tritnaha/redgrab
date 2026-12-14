package app.redgrab

import kotlinx.coroutines.flow.update

/** How much room the saved files take: per clip and, added up, for the library. */
object Sizes {
    /** The steps of the "File size" filter, in bytes: 0 = any, the others "that much or more". */
    val STEPS = listOf(0L, 10_000_000L, 25_000_000L, 50_000_000L, 100_000_000L)

    fun label(step: Long): String = if (step <= 0) "Any" else "${step / 1_000_000} MB+"

    /**
     * Bytes on the phone per clip. [files]: every finished file of the save folder, by its path in it (lower case) → bytes.
     * A clip saved in two qualities takes the room of both; an edited copy and a file kept as it came count on their own.
     * A clip with no file is not in the result.
     */
    fun perClip(clips: List<Clip>, files: Map<String, Long>): Map<String, Long> {
        val out = HashMap<String, Long>()
        for (c in clips) {
            val bytes = c.copyFile?.let { files[it.lowercase()] } ?: Quality.entries.sumOf { q -> files[q.fileName(c.id).lowercase()] ?: 0L }
            if (bytes > 0) out[c.id] = bytes
        }
        return out
    }

    /** What [clips] take together with their edited copies. */
    fun of(s: LibraryState, clips: List<Clip>): Long =
        clips.sumOf { c -> (s.sizes[c.id] ?: 0L) + (s.copiesOf[c.id]?.sumOf { s.sizes[it.id] ?: 0L } ?: 0L) }
}

/**
 * Looks at the save folder (and the folder of files kept as they came) and notes what each clip takes. Two provider
 * queries, whatever the number of files. Unfinished downloads and files in the middle of being replaced don't count.
 * Reads storage: not for the main thread.
 */
fun Library.measure() {
    val files = HashMap<String, Long>()
    var kept: String? = null
    for (e in listEntries()) {
        if (e.name == Library.IMPORT_DIR) { kept = e.docId; continue }
        if (e.name.endsWith(".part") || e.name.endsWith(".new") || e.name.endsWith(".old")) continue
        files[e.name.lowercase()] = e.size
    }
    kept?.let { dir -> listEntries(dir).forEach { files["${Library.IMPORT_DIR}/${it.name}".lowercase()] = it.size } }
    _state.update { it.copy(sizes = Sizes.perClip(it.clips, files)) }
}
