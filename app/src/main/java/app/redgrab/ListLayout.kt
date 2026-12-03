package app.redgrab

/**
 * How the lists of clips are laid out around the clips: where their controls are and where search is. Three layouts are
 * ready-made; each part can also be set on its own, which makes the layout "Custom".
 */
enum class ListLayout(val label: String, val controls: Int, val searchAt: Int) {
    /** Rows of chips above the clips, search as a field. */
    Classic("Classic", 0, 0),
    /** One row of chips, search as an icon in the bar. */
    Compact("Compact", 1, 1),
    /** Nothing above the clips but the bar: the title opens the controls, search floats. */
    Open("Open", 2, 2);

    companion object {
        const val ROWS = 0; const val ONE_ROW = 1; const val TITLE = 2
        const val FIELD = 0; const val ICON = 1; const val FLOATING = 2
        val CONTROLS = listOf("Rows", "One row", "In the title")
        val SEARCH = listOf("Field", "Icon", "Floating")

        /** The ready-made layout these two parts amount to, or null for a mix of one's own. */
        fun of(controls: Int, searchAt: Int): ListLayout? = entries.firstOrNull { it.controls == controls && it.searchAt == searchAt }
    }
}
