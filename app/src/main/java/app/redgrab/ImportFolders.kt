package app.redgrab

/** Where the clips of an imported folder go: "imported/<its name>/<its sub-folders>/", and the collection that shows them in the app. */
object ImportFolders {
    /** Folders below "imported": one that lies deeper is put in the last of them. */
    const val DEPTH = 6

    /** The folder below "imported" for the folder [names] (the one that was picked, then its sub-folders). */
    fun place(names: List<String>): String = names.take(DEPTH).joinToString("/") { ExportPlan.folder(it) }

    /** The folder below "imported" that [path] is in; null for a file straight in "imported" or outside it. */
    fun of(path: String): String? = path.takeIf { it.startsWith("${Library.IMPORT_DIR}/") }
        ?.removePrefix("${Library.IMPORT_DIR}/")?.substringBeforeLast('/', "")?.ifEmpty { null }

    /** "Holiday/Beach" → "Holiday / Beach". A long one keeps its end, which tells it from its neighbours. */
    fun collection(folder: String): String = folder.split('/').joinToString(" / ").let { if (it.length <= 60) it else "…" + it.takeLast(59).trimStart() }
}
