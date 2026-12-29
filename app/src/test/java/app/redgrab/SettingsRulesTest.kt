package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The rules every row of Settings follows (see CLAUDE.md, "A setting"), read from the code of the pages. */
class SettingsRulesTest {
    private val pages = listOf("SettingsScreen.kt", "BackupSettings.kt").associateWith { File("src/main/java/app/redgrab/ui/$it").readText() }
    private val choice = Regex("""Text\((?:if \(.*?\) "[^"]*" else )?"([^"]+)", fontWeight = FontWeight\.Medium""")
    private val words = Regex("""(?:\bFind\(|\bfind = )"([^"]*)"""")

    /** What stands between the brackets of each call of [name], piece by piece, however many lines it takes. (Not where it is declared.) */
    private fun calls(code: String, name: String): List<List<String>> = Regex("""(?<!fun )\b$name\(""").findAll(code).map { m ->
        val pieces = arrayListOf(StringBuilder()); var depth = 0; var text = false; var i = m.range.last + 1
        while (depth >= 0) {
            val c = code[i++]
            if (c == '"' && code[i - 2] != '\\') text = !text
            if (!text) when (c) {
                '(', '{', '[' -> depth++
                ')', '}', ']' -> if (--depth < 0) break
                ',' -> if (depth == 0) { pieces += StringBuilder(); continue }
            }
            pieces.last().append(c)
        }
        pieces.map { it.trim().toString() }.filter { it.isNotEmpty() }
    }.toList()

    /** The texts a piece of code can show: every one of an if or a when; one that goes on after a plus sign is one text. */
    private fun texts(piece: String) = Regex("\"([^\"]*)\"").findAll(piece.replace(Regex("\"\\s*\\+\\s*\""), "")).map { it.groupValues[1] }.toList()

    @Test fun aSwitchHasAnIconAShortTitleAndOneShortLine() {
        var seen = 0
        for ((page, code) in pages) for (row in calls(code, "SwitchRow")) {
            val (icon, title, line) = row; seen++
            assertTrue("$page: $title has no icon of the app's set", icon.startsWith("Icons."))
            assertTrue("$page: the title $title isn't written out", texts(title).isNotEmpty())
            for (t in texts(title)) {
                assertTrue("$page: \"$t\" is too long for a title", t.length <= 38)
                assertTrue("$page: \"$t\" is a sentence, not a title", !t.endsWith(".") && t.first().isUpperCase())
            }
            for (t in texts(line)) assertTrue("$page: $title says more than one short line: \"$t\"", t.length in 1..63) // (the longest there was)
            assertTrue("$page: the line of $title doesn't end as the others do", texts(line).all { it.endsWith(".") || ' ' !in it })
        }
        assertTrue("only $seen switches were read", seen >= 20)
    }

    /** No switch is put together by hand: it would have other spaces, and the search wouldn't find it. */
    @Test fun aSwitchIsMadeByTheRowsOfTheApp() {
        val by = pages.values.flatMap { code ->
            // (One without an action of its own only shows what the row around it switches: in a dialog.)
            Regex("""\bSwitch\((?![^\n]*onCheckedChange = null)""").findAll(code).map { m -> Regex("""fun (\w+)\(""").findAll(code.substring(0, m.range.first)).last().groupValues[1] }
        }
        assertEquals("a page has a switch of its own", listOf("MobileDataRow", "QuickSwitch", "SwitchRow"), by.sorted())
    }

    /** What is chosen from a row of values has a title, and the search finds it by every word of that title. */
    @Test fun aChoiceIsFoundByItsTitle() {
        var seen = 0
        for ((page, code) in pages) for (m in choice.findAll(code)) {
            val title = m.groupValues[1]; seen++
            val before = code.substring(0, m.range.first)
            val found = words.findAll(before).last().groupValues[1]
            assertEquals("$page: the search's words are looked for in lower case", found.lowercase(), found)
            val section = Regex("""Section\("([^"]+)"""").findAll(before).lastOrNull()?.groupValues?.get(1).orEmpty().lowercase()
            title.lowercase().split(' ').forEach { assertTrue("$page: the search doesn't find \"$title\" by \"$it\"", it in "$section $found") }
        }
        assertTrue("only $seen choices were read", seen >= 10)
    }

    /** A switch in a section that is found as one piece ("find =") is still found by its own title. */
    @Test fun aSwitchIsFoundByItsTitleWhereItsSectionHasTheWords() {
        for ((page, code) in pages) for (part in code.split(Regex("""(?=\bSection\()""")).filter { it.startsWith("Section(") }) {
            val head = calls(part, "Section").first(); val found = head.firstOrNull { it.startsWith("find = ") }?.let { texts(it).firstOrNull() } ?: continue
            for (row in calls(part, "SwitchRow")) for (t in texts(row[1])) for (w in t.lowercase().split(' ').map { it.trim('.', ',', ':') })
                assertTrue("$page: the search doesn't find \"$t\" by \"$w\"", w in "${texts(head[0]).last()} $found".lowercase())
        }
    }

    /** Four values at most stand in one segmented row: on a phone a fifth doesn't fit. */
    @Test fun aSegmentedRowHasAtMostFourValues() {
        assertTrue(StreamCache.SIZES_MB.size <= 4); assertTrue(ListLayout.entries.size <= 4); assertEquals(4, app.redgrab.ui.HIDE_AFTER.size)
        var seen = 0
        for (code in pages.values) for (row in code.split("SingleChoiceSegmentedButtonRow(").drop(1)) {
            seen++
            // (The lists that stand elsewhere are counted above.)
            if (Regex("""StreamCache\.SIZES_MB|ListLayout\.entries|HIDE_AFTER""").containsMatchIn(row.substringBefore("SegmentedButton("))) continue
            val values = calls(row, "listOf").first()
            assertTrue("a row with ${values.size} values: $values", values.size in 2..4)
            val said = Regex("""itemShape\(\w+, ([\w.]+)\)""").find(row)!!.groupValues[1]
            assertTrue("a row of ${values.size} values is drawn as one of $said", said == "${values.size}" || said.endsWith(".size"))
        }
        assertTrue("only $seen rows were read", seen >= 6)
    }

    /** What is yours to choose is in the backup: all of Prefs, but for what the app notes for itself. A new setting is in one of the two. */
    @Test fun whatIsYoursToChooseIsInTheBackup() {
        val prefs = File("src/main/java/app/redgrab/Prefs.kt").readText()
        val kept = Regex("""by (?:bool|int|text)\("(\w+)"""").findAll(prefs).map { it.groupValues[1] }.toSet()
        val own = setOf("ua", "verifySubject", "folderLabel", "downloadSaved", "downloadFullSaid", "downloadOwnPaused", "updateRejected", "resumeAfterVerify", "likedSiteTotal", "legacyImported",
            "lastSaveTo", "savedTop", "lastSeenBuild", "sexCategories", "storageJob", "lastExport", "redditUser", "cloudTokenUrl",
            // Backing up itself: this phone's own choices and its records.
            "autoBackupDays", "autoBackupFiles", "autoBackupWifi", "autoState", "uploadEdits", "uploadsPaused", "cloudAdd", "likesWaiting", "collectState", "autoLists", "comparedAt", "cloudLate", "backupJob", "backupWriting", "lastBackup", "lastBackupFailed", "lastRestore",
            "cloudClips", "cloudHeld", "cloudListDue", "cloudOnlyMode", "cloudFolder", "cloudPhone", "cloudPlain", "cloudEncrypting",
            // Whether the site has heard of the filter that was picked here.
            "contentPrefsUnsent")
        assertEquals("a setting that is neither in Backup.SETTINGS nor in this list", emptySet<String>(), kept - Backup.SETTINGS - own)
        for (key in listOf("playerFill", "hideButtonsMs", "androidBar", "namesOnClip", "playMuted", "playerInfo")) assertTrue("$key isn't in the backup", key in Backup.SETTINGS)
    }
}
