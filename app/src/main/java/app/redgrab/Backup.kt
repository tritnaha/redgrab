package app.redgrab

import org.json.JSONArray
import org.json.JSONObject

/**
 * A backup of the library in one zip file: "backup.json" first (the clips with their links, collections, history,
 * settings and follows), then, when it was made with them, the saved files under "files/" as they are in the save
 * folder. Sign-ins, passwords, the save folder and what the app notes for itself are never in it.
 *
 * Restoring adds to what is there and replaces nothing that you have: a clip, collection or file that is there already
 * stays as it is. A clip that comes back without its file is listed and kept online, to download when you choose.
 */
object Backup {
    const val FORMAT = 1
    const val JSON = "backup.json"
    const val FILES = "files/"
    /**
     * In a backup kept in Elgiganten Cloud: the files that belong to it, one "path<tab>size<tab>md5" a line. The files
     * themselves are in the cloud's own "files" folder, one copy each, shared by every backup.
     */
    const val CLOUD_FILES = "cloud-files.txt"
    /** After [CLOUD_FILES]: edited files that are not there themselves, each with the file it is remade from ([EditRecipe]): that one's size, checksum and place. */
    const val CLOUD_EDITS = "cloud-edits.txt"

    /** Whether a zip that ends in [tail] (its last 22 bytes) was written to its end: a backup cut short lacks the closing record. */
    fun closed(tail: ByteArray): Boolean = tail.size == 22 && tail[0] == 0x50.toByte() && tail[1] == 0x4b.toByte() && tail[2] == 5.toByte() && tail[3] == 6.toByte()

    /** In a backup with files in one zip (since 13.117): the files it holds, as [CLOUD_FILES] lists them. Second in the zip, before the files. */
    const val FILE_LIST = "files.txt"

    /** The files such a list names, each one a backup may put back: "path<tab>size<tab>md5" a line, the md5 since 13.117. */
    fun fileLines(text: String): List<BackupFileLine> = text.lineSequence().map { it.split('\t') }
        .filter { it[0].isNotEmpty() && target(FILES + it[0]) != null }
        .map { BackupFileLine(it[0], it.getOrNull(1)?.toLongOrNull() ?: -1, it.getOrNull(2)?.takeIf { m -> m.length == 32 }, it.getOrNull(3)?.takeIf { p -> target(FILES + p) != null } ?: it[0]) }
        .distinctBy { it.path }.toList()

    fun fileLines(files: List<BackupFileLine>): String = files.joinToString("") { "${it.path}\t${it.bytes}\t${it.md5.orEmpty()}${if (it.place != it.path) "\t${it.place}" else ""}\n" }

    enum class Part(val key: String, val label: String) {
        Clips("clips", "Clips"),
        Collections("collections", "Collections and tags"),
        History("history", "History and counts"),
        Settings("settings", "Settings"),
        Follows("follows", "Follows, searches and dislikes"),
    }

    /** The settings that are yours to choose. Never a sign-in, the save folder, or something the app notes for itself. */
    val SETTINGS = setOf(
        "collections", "downloadWifiOnly", "notifyDone", "pruneCollections", "refreshOnStart", "startSyncHours", "autoSyncHours",
        "syncWifiOnly", "playMuted", "sfw", "sfwOnStart", "volumeGuard", "volumeLimit", "previews", "previewUnsaved", "chanSharp",
        "previewCopies", "previewCount", "playerFill", "hideButtonsMs", "androidBar", "namesOnClip", "quickBlur", "playerInfo", "tripleTapSave", "endSuggestions", "wall", "columns",
        "controls", "searchAt", "filterRow", "floating", "settingsFront", "sort", "saveMode", "saveWhere", "streamCacheMb", "sexGif",
        "theme", "backToTabs", "startView", "onlineSource", "historyDays", "redGifsPictures", "minSide", "onlineWay", "largestFirst", "videosOnly",
        "unseenOnly", "autoCollect", "autoCollectName", "autoCollectOf", "autoCollectAt", "contentPrefs", "contentPrefsAsked", "autoUpdate", "appLock", "appLockAfterSec",
    )

    /** What you follow, hide and searched for: per site ("follow.<site>", "creatorSeen.<site>", "recent.<site>"), tags, hidden tags, and the Online history. */
    fun isFollow(key: String) = key == "followedTags" || key == "hiddenTags" || key == "history" ||
        listOf("follow.", "creatorSeen.", "recent.").any { key.startsWith(it) && key.length > it.length && key.length < 60 }

    data class Data(
        val made: Long,
        val build: Int,
        val withFiles: Boolean,
        val clips: List<ClipRow> = emptyList(),
        val hidden: List<String> = emptyList(),
        val onlineOnly: List<String> = emptyList(),
        /** Likes and clips of your collections that are only listed: saved nowhere, and not kept on RedGifs only either. Backups up to 13.125 don't tell. */
        val unsaved: List<String> = emptyList(),
        /** Files that are in the cloud and not on the phone, and where clips stay; not in backups up to 13.120. */
        val cloudOnly: List<CloudOnlyRow> = emptyList(),
        val stays: List<StayRow> = emptyList(),
        val copies: List<CopyRow> = emptyList(),
        /** How edited files came to be; not in backups up to 13.118. */
        val edits: List<EditRow> = emptyList(),
        val niches: List<NicheRow> = emptyList(),
        val overrides: List<OverrideRow> = emptyList(),
        val localCols: List<LocalColRow> = emptyList(),
        val members: List<LocalMemberRow> = emptyList(),
        val watched: List<String> = emptyList(),
        val shown: List<ShownRow> = emptyList(),
        val events: List<EventRow> = emptyList(),
        val syncs: List<SyncRow> = emptyList(),
        /** What you disliked online; not in backups up to 13.123. */
        val dislikes: Dislikes = Dislikes(),
        /** Settings and follows, as stored (String, Boolean, Int, Long or Float). */
        val values: Map<String, Any> = emptyMap(),
    )

    // ---- to and from JSON ----

    fun toJson(d: Data): String {
        val o = JSONObject()
        o.put("format", FORMAT).put("made", d.made).put("build", d.build).put("withFiles", d.withFiles)
        o.put("clips", arr(d.clips) { c -> JSONObject().put("id", c.id).put("kind", c.kind).put("pos", c.pos).putOpt("hd", c.hd).putOpt("sd", c.sd)
            .putOpt("thumb", c.thumb).put("duration", c.duration).put("width", c.width).put("height", c.height).put("hasAudio", c.hasAudio)
            .put("user", c.user).put("created", c.created).put("sources", c.sources).put("tags", c.tags).put("views", c.views).put("likes", c.likes)
            .put("nicheIds", c.nicheIds).put("sexuality", c.sexuality).put("verified", c.verified).put("description", c.description)
            .put("colIds", c.colIds).putOpt("file", c.file) })
        o.put("hidden", JSONArray(d.hidden)).put("onlineOnly", JSONArray(d.onlineOnly)).put("unsaved", JSONArray(d.unsaved)).put("watched", JSONArray(d.watched))
        // By name: the same files give the same list, in whatever order they were noted.
        o.put("cloudOnly", arr(d.cloudOnly.sortedBy { it.name }) { c -> JSONObject().put("name", c.name).put("clip", c.clip).put("bytes", c.bytes).put("modified", c.modified)
            .put("md5", c.md5).put("folder", c.folder).put("place", c.place).put("seal", c.seal).put("at", c.at) })
        o.put("stays", arr(d.stays.sortedBy { it.id }) { JSONObject().put("id", it.id).put("how", it.how) })
        o.put("copies", arr(d.copies) { c -> JSONObject().put("id", c.id).put("originalId", c.originalId).put("file", c.file).put("note", c.note)
            .put("created", c.created).put("duration", c.duration).put("hasAudio", c.hasAudio).put("width", c.width).put("height", c.height) })
        o.put("edits", arr(d.edits) { JSONObject().put("name", it.name).put("bytes", it.bytes).put("recipe", it.recipe) })
        o.put("niches", arr(d.niches) { JSONObject().put("id", it.id).put("name", it.name) })
        o.put("overrides", arr(d.overrides) { JSONObject().put("id", it.id).putOpt("user", it.user).putOpt("category", it.category)
            .putOpt("tags", it.tags).putOpt("niches", it.niches) })
        o.put("collections", arr(d.localCols) { JSONObject().put("id", it.id).put("name", it.name).put("pos", it.pos).put("created", it.created).putOpt("rgId", it.rgId) })
        o.put("members", arr(d.members) { JSONObject().put("colId", it.colId).put("clipId", it.clipId).put("addedAt", it.addedAt) })
        o.put("shown", arr(d.shown) { JSONObject().put("id", it.id).put("firstAt", it.firstAt).put("lastAt", it.lastAt).put("times", it.times)
            .put("opened", it.opened).put("loops", it.loops).put("user", it.user).put("tags", it.tags).put("niches", it.niches) })
        o.put("events", arr(d.events) { JSONObject().put("clip", it.clip).put("kind", it.kind).put("at", it.at) })
        o.put("syncs", arr(d.syncs) { JSONObject().put("time", it.time).put("total", it.total).put("added", it.added).put("removed", it.removed).put("saved", it.saved) })
        if (!d.dislikes.isEmpty) o.put("dislikes", d.dislikes.json())
        val values = JSONObject()
        d.values.forEach { (k, v) ->
            // The kind is kept with the value: JSON alone doesn't tell an Int from a Long or a Float.
            val kind = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> return@forEach }
            values.put(k, JSONArray().put(kind).put(if (v is Float) v.toDouble() else v))
        }
        o.put("values", values)
        return o.toString()
    }

    /** Reads a backup's JSON. Throws when it isn't one, or is of a newer kind than this version knows. */
    fun fromJson(s: String): Data {
        val o = JSONObject(s)
        val format = o.optInt("format", -1)
        require(format >= 1) { "Not a RedGrab backup" }
        require(format <= FORMAT) { "Made by a newer version of RedGrab: update first" }
        val values = HashMap<String, Any>()
        o.optJSONObject("values")?.let { v ->
            for (k in v.keys()) {
                val a = v.optJSONArray(k) ?: continue
                val value: Any = when (a.optString(0)) {
                    "b" -> a.optBoolean(1); "i" -> a.optInt(1); "l" -> a.optLong(1); "f" -> a.optDouble(1).toFloat(); "s" -> a.optString(1)
                    else -> continue
                }
                values[k] = value
            }
        }
        return Data(
            made = o.optLong("made"), build = o.optInt("build"), withFiles = o.optBoolean("withFiles"),
            clips = list(o, "clips") { c -> ClipRow(
                id = c.getString("id"), kind = c.optInt("kind"), pos = c.optInt("pos"), hd = c.str("hd"), sd = c.str("sd"), thumb = c.str("thumb"),
                duration = c.optDouble("duration", 0.0), width = c.optInt("width"), height = c.optInt("height"), hasAudio = c.optBoolean("hasAudio"),
                user = c.optString("user"), created = c.optLong("created"), sources = c.optString("sources"), tags = c.optString("tags"),
                views = c.optLong("views"), likes = c.optLong("likes"), nicheIds = c.optString("nicheIds"), sexuality = c.optString("sexuality"),
                verified = c.optBoolean("verified"), description = c.optString("description"), colIds = c.optString("colIds"), file = c.str("file")) },
            hidden = strings(o, "hidden"), onlineOnly = strings(o, "onlineOnly"), unsaved = strings(o, "unsaved"), watched = strings(o, "watched"),
            // (Read as from anywhere: only files that belong in the save folder and in a backup folder.)
            cloudOnly = list(o, "cloudOnly") { c -> CloudOnlyRow(c.getString("name"), c.getString("clip"), c.getLong("bytes"), c.optLong("modified"), c.getString("md5"),
                c.getString("folder"), c.getString("place"), c.getString("seal"), c.optLong("at")).also {
                require(target(FILES + it.name) != null && target(FILES + it.place) != null && ElgigantenCloud.isFolder(it.folder) && it.md5.length == 32) } },
            stays = list(o, "stays") { StayRow(it.getString("id"), it.getInt("how")) },
            copies = list(o, "copies") { c -> CopyRow(c.getString("id"), c.getString("originalId"), c.getString("file"), c.optString("note"),
                c.optLong("created"), c.optDouble("duration", 0.0), c.optBoolean("hasAudio"), c.optInt("width"), c.optInt("height")) },
            edits = list(o, "edits") { EditRow(it.getString("name"), it.getLong("bytes"), it.getString("recipe")) },
            niches = list(o, "niches") { NicheRow(it.getString("id"), it.getString("name")) },
            overrides = list(o, "overrides") { OverrideRow(it.getString("id"), it.str("user"), it.str("category"), it.str("tags"), it.str("niches")) },
            localCols = list(o, "collections") { LocalColRow(it.getString("id"), it.getString("name"), it.optInt("pos"), it.optLong("created"), it.str("rgId")) },
            members = list(o, "members") { LocalMemberRow(it.getString("colId"), it.getString("clipId"), it.optLong("addedAt")) },
            shown = list(o, "shown") { ShownRow(it.getString("id"), it.optLong("firstAt"), it.optLong("lastAt"), it.optInt("times"), it.optInt("opened"),
                it.optInt("loops"), it.optString("user"), it.optString("tags"), it.optString("niches")) },
            events = list(o, "events") { EventRow(clip = it.getString("clip"), kind = it.optInt("kind"), at = it.optLong("at")) },
            syncs = list(o, "syncs") { SyncRow(it.getLong("time"), it.optInt("total"), it.optInt("added"), it.optInt("removed"), it.optInt("saved")) },
            dislikes = o.optJSONObject("dislikes")?.let { runCatching { Dislikes.read(it) }.getOrNull() } ?: Dislikes(),
            values = values,
        )
    }

    private fun <T> arr(items: List<T>, f: (T) -> JSONObject) = JSONArray().also { a -> items.forEach { a.put(f(it)) } }
    private fun JSONObject.str(k: String): String? = if (isNull(k) || !has(k)) null else optString(k)
    private fun strings(o: JSONObject, k: String): List<String> = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifEmpty { null } } } ?: emptyList()
    /** One bad entry is left out, not the whole backup. */
    private fun <T> list(o: JSONObject, k: String, f: (JSONObject) -> T): List<T> =
        o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { runCatching { f(it) }.getOrNull() } } } ?: emptyList()

    // ---- what a restore does ----

    /**
     * Where a file of a backup goes in the save folder, or null if it may not be written: a clip or picture at the top,
     * or one in the folder of imported files or a folder in there. Never another folder, a path that leads out, or a file half-written.
     */
    fun target(entry: String): String? {
        if (!entry.startsWith(FILES)) return null
        val path = entry.removePrefix(FILES)
        val parts = path.split('/')
        val name = parts.last()
        if (parts.size > 1 && parts[0] != Library.IMPORT_DIR) return null
        val folders = parts.drop(1).dropLast(1)
        if (folders.size > ImportFolders.DEPTH || folders.any { it.isEmpty() || it.startsWith('.') || '\\' in it || it.any { c -> c < ' ' } || it.length > 100 }) return null
        if (name.isEmpty() || name.startsWith('.') || '\\' in name || '\u0000' in name || name.length > 200) return null
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in Clip.VIDEO_EXT + Clip.IMAGE_EXT) return null
        return path
    }

    /**
     * The clips a restore adds: each one not in the library yet. A clip from a site is added as one you saved; one that
     * isn't on the phone afterwards ([onPhone]) is kept online, to download when you choose; one that was saved nowhere
     * ([unsaved]) is to be saved still, as it was. A file you imported comes back only with its file. Answers the rows to
     * add (placed after [nextPos]) and the IDs to keep online.
     */
    fun newClips(rows: List<ClipRow>, have: Set<String>, onPhone: (ClipRow) -> Boolean, nextPos: Int, unsaved: Set<String> = emptySet()): Pair<List<ClipRow>, Set<String>> {
        val add = ArrayList<ClipRow>()
        val online = HashSet<String>()
        val taken = HashSet(have)
        var pos = nextPos
        for (r in rows) {
            if (!taken.add(r.id)) continue
            if (r.kind == ClipRow.IMPORTED) {
                if (r.file != null && onPhone(r)) add += r else taken -= r.id
                continue
            }
            add += r.copy(kind = ClipRow.EXTRA, pos = pos++, file = null)
            if (!onPhone(r) && r.id !in unsaved) online += r.id
        }
        return add to online
    }

    /**
     * Collections made in the app: one with the same name as one of yours is taken as that one; the others are added
     * after yours. Answers the backup's collection ID → yours, and the collections to add.
     */
    fun collections(mine: List<LocalColRow>, theirs: List<LocalColRow>): Pair<Map<String, String>, List<LocalColRow>> {
        val byName = mine.associateBy { it.name.trim().lowercase() }
        val ids = mine.mapTo(HashSet()) { it.id }
        var pos = (mine.maxOfOrNull { it.pos } ?: -1) + 1
        val map = HashMap<String, String>()
        val add = ArrayList<LocalColRow>()
        for (c in theirs.sortedBy { it.pos }) {
            val same = byName[c.name.trim().lowercase()]
            when {
                same != null -> map[c.id] = same.id
                c.id in ids -> continue // another collection of yours has that ID: left out rather than mixed up
                else -> { map[c.id] = c.id; add += c.copy(pos = pos++); ids += c.id }
            }
        }
        return map to add
    }

    /** A list of lines from the backup added to yours: yours first, then each of theirs you don't have (case aside). */
    fun mergeLines(mine: String, theirs: String): String {
        val have = mine.split('\n').filter { it.isNotBlank() }
        val seen = have.mapTo(HashSet()) { it.lowercase() }
        return (have + theirs.split('\n').filter { it.isNotBlank() && seen.add(it.lowercase()) }).joinToString("\n")
    }
}
