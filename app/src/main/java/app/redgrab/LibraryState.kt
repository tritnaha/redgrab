package app.redgrab

import org.json.JSONArray
import org.json.JSONObject

/** User edits to a clip's info. Null fields = keep RedGifs' value. */
data class MetaOverride(val user: String? = null, val category: String? = null, val tags: List<String>? = null,
                        val niches: List<String>? = null) {
    companion object {
        fun fromJson(j: JSONObject) = MetaOverride(
            user = if (j.has("user")) j.getString("user") else null,
            category = if (j.has("category")) j.getString("category") else null,
            tags = j.optJSONArray("tags")?.strings(),
            niches = j.optJSONArray("niches")?.strings(),
        )
    }
}

/** A collection made in the app: on the phone, for clips from any site. [rgId] = the RedGifs collection it is also kept in. */
data class LocalCollection(val id: String, val name: String, val pos: Int, val created: Long, val rgId: String? = null)

/**
 * A collection as the app lists it: one made in the app ([local]), or one that exists only on your
 * RedGifs account. [rgId] = the RedGifs collection behind it, if any; changing such a one changes the account.
 */
data class Shelf(val id: String, val name: String, val local: Boolean, val rgId: String?) {
    companion object {
        /** The app's own collections in their order, then the RedGifs ones that none of them is linked to. */
        fun all(local: List<LocalCollection>, redGifs: List<RgCollection>): List<Shelf> {
            val linked = local.mapNotNullTo(HashSet()) { it.rgId }
            return local.sortedBy { it.pos }.map { Shelf(it.id, it.name, true, it.rgId) } + redGifs.filter { it.id !in linked }.map { Shelf(it.id, it.name, false, it.id) }
        }

        /**
         * The collections a clip is in: the app's own it was put into, and its RedGifs ones, where a
         * RedGifs collection that an app collection is linked to counts as that app collection.
         */
        fun of(own: Set<String>, redGifs: Set<String>, link: Map<String, String>): Set<String> =
            if (redGifs.isEmpty()) own else own + redGifs.map { link[it] ?: it }
    }
}

/** An edited copy made in the app, linked to its original. */
/** An edited copy. [width], [height]: its picture in pixels; 0 = as the clip it was made from (copies made before 13.51 don't say). */
data class EditCopy(val id: String, val originalId: String, val file: String, val note: String, val created: Long, val duration: Double, val hasAudio: Boolean,
                    val width: Int = 0, val height: Int = 0) {
    fun toJson() = JSONObject().put("id", id).put("orig", originalId).put("file", file).put("note", note)
        .put("created", created).put("duration", duration).put("audio", hasAudio).put("w", width).put("h", height)
    companion object {
        fun fromJson(j: JSONObject) = EditCopy(j.getString("id"), j.getString("orig"), j.getString("file"), j.optString("note"),
            j.optLong("created"), j.optDouble("duration", 0.0), j.optBoolean("audio"), j.optInt("w"), j.optInt("h"))
    }
}

/** Live progress of a download run. */
/**
 * A download that didn't work, kept until it succeeds or you delete the clip.
 * [attempts] counts whole runs (each run already retries three times); [first] is when it first failed.
 */
data class Failure(val reason: String, val first: Long, val last: Long, val attempts: Int,
                   /** The site says the clip no longer exists: never retried automatically and not counted as a failed download. */
                   val dead: Boolean = false) {
    /** After this many failed runs, or this long, automatic retries stop; you can still retry by hand. A dead clip is never retried. */
    val gaveUp get() = dead || attempts >= MAX_ATTEMPTS || last - first > MAX_AGE_MS
    companion object {
        const val MAX_ATTEMPTS = 5
        const val MAX_AGE_MS = 7 * 86_400_000L
        fun fromJson(j: JSONObject) = Failure(j.optString("reason"), j.optLong("first"), j.optLong("last"), j.optInt("attempts", 1))
    }
}

data class DownloadProgress(
    /** Waiting for a connection; the run continues by itself when one is back. */
    val waiting: Boolean = false,
    /** Stopped by you (or interrupted) with [left] clips still to do; "Resume" continues. */
    val paused: Boolean = false,
    val left: Int = 0,
    val running: Boolean = false,
    val queued: Int = 0,
    val done: Int = 0,
    /** Clips saved since the queue was last empty (not only by the run that is working now). */
    val saved: Int = 0,
    val failed: Int = 0,
    val currentId: String? = null,
    /** Bytes of the clip being saved that are on the phone, and its full size (-1 = the server didn't say). */
    val currentBytes: Long = 0,
    val currentTotal: Long = -1,
    val bytesPerSec: Long = 0,
    val etaSec: Long = -1,
    val message: String = "",
    /** The run stopped over something that needs you (a sign-in, a human check, the save folder); [left] clips wait. */
    val problem: Boolean = false,
)

/** One finished sync, kept for the history list. */
data class SyncRecord(val time: Long, val total: Int, val added: Int, val removed: Int, val saved: Int) {
    companion object {
        fun fromJson(j: JSONObject) = SyncRecord(j.getLong("t"), j.optInt("total"), j.optInt("added"), j.optInt("removed"), j.optInt("saved"))
    }
}

data class LibraryState(
    /** RedGifs clips (with the user's info edits applied), each followed by its edited copies. */
    val clips: List<Clip> = emptyList(),
    /** Saved qualities per clip ID: what the save folder held when it was last looked at, plus what was saved since. */
    val qualities: Map<String, Set<Quality>> = emptyMap(),
    /** When each clip was last saved to the phone (epoch millis), for "Last saved" order. */
    val savedAt: Map<String, Long> = emptyMap(),
    /** Downloads that failed, by clip ID, with the reason. Kept across restarts. */
    val failures: Map<String, Failure> = emptyMap(),
    val refreshing: Boolean = false,
    val refreshMessage: String = "",
    val lastSynced: Long = 0,
    val likedTotal: Int = 0,
    val history: List<SyncRecord> = emptyList(),
    /** Creator profiles keyed by lower-case username. */
    val performers: Map<String, Performer> = emptyMap(),
    /** Clip IDs hidden by the user (deleted and not to be downloaded again). */
    val hidden: Set<String> = emptySet(),
    /** Clip IDs with a partly downloaded `.part` file waiting to be resumed. */
    val partial: Set<String> = emptySet(),
    /** Your RedGifs collections (cached, so they're listed offline too). */
    val collections: List<RgCollection> = emptyList(),
    /** Collections made in the app. */
    val localCollections: List<LocalCollection> = emptyList(),
    /** What auto-sync watches: collection IDs, plus [Library.WATCH_LIKES] for your likes. */
    val watched: Set<String> = emptySet(),
    /** Clip IDs with a thumbnail stored on the phone (works offline). */
    val localThumbs: Set<String> = emptySet(),
    /** Clip IDs with a small preview copy on the phone (see [PreviewMaker]). */
    val localPreviews: Set<String> = emptySet(),
    /** Files that are byte-for-byte identical to another saved file: file name → the first file with that content. */
    val duplicates: Map<String, String> = emptyMap(),
    /** Clips that arrived in a sync and haven't been opened yet. */
    val unseen: Set<String> = emptySet(),
    /** Bytes on the phone per clip ID, as the save folder was when it was last measured (see [measure]). Empty until then. */
    val sizes: Map<String, Long> = emptyMap(),
    /** What each clip's site said when it was last asked for the clip ([StillOnline]): true = still there, false = gone. Not in it: never asked. */
    val online: Map<String, Boolean> = emptyMap(),
    /** Clips kept online only: listed and played from their site, and left out of everything that downloads by itself. */
    val onlineOnly: Set<String> = emptySet(),
    /** With backing up as you save on: clips with a saved file that isn't known to be in the cloud yet. null = off, or not looked at. */
    val cloudWaiting: Set<String>? = null,
    /** The saved clips there were when that was looked up: of one saved since, nothing is known yet. null = all of them. */
    val cloudSeen: Set<String>? = null,
    /** Of those that are: edited ones the cloud has as their original and their settings. */
    val cloudNotes: Set<String> = emptySet(),
    /** Backing up as you save is paused: far fewer clips here than in the last backup. */
    val cloudHeld: Boolean = false,
    /** Saved files that are in the cloud and no longer on the phone, by their place in the save folder. */
    val cloudFiles: Map<String, CloudOnlyRow> = emptyMap(),
    /** Clips that stay where the mode wouldn't have them ([Stay]). */
    val stays: Map<String, Int> = emptyMap(),
    /** The RedGifs collection every saved RedGifs clip goes into ([Prefs.autoCollect]). */
    val autoCollect: String? = null,
    /** Clips on their way to the cloud (true) or back to the phone (false), or waiting for it. */
    val moving: Map<String, Boolean> = emptyMap(),
) {
    /** Every collection, the app's own first. */
    val shelves: List<Shelf> by lazy { Shelf.all(localCollections, collections) }
    /** The collection every saved RedGifs clip goes into ([AutoCollect]), as it is listed here. */
    val autoShelf: Shelf? by lazy { autoCollect?.let { id -> shelves.firstOrNull { it.rgId == id } } }
    /** The collections you put a clip into: not the one that RedGifs clips go into by themselves. (An edited copy goes by its clip.) */
    fun sorted(c: Clip): Set<String> = (autoShelf?.id ?: autoCollect).let { if (it != null && it in c.cols && (canKeepOnline(c) || c.copyOf?.let { o -> !c.imported && !o.startsWith("imp-") && OnlineSource.of(o) == OnlineSource.RedGifs } == true)) c.cols - it else c.cols }

    /** Downloads that failed and may still work. */
    // (Of the clips that are listed: a clip that has left the library since leaves no count behind.)
    private val listed: Set<String> by lazy { clips.mapTo(HashSet()) { it.id } }
    val failed: Set<String> by lazy { failures.filter { !it.value.dead && it.key in listed }.keys }
    /** Clips the site no longer has (deleted there): listed, but never downloaded again. */
    val dead: Set<String> by lazy { failures.filter { it.value.dead && it.key in listed }.keys }

    /** IDs with at least one saved file. Edited copies always count as saved. */
    val saved: Set<String> by lazy { qualities.filterValues { it.isNotEmpty() }.keys + clips.filter { c -> c.copyFile != null && c.copyFile !in cloudFiles }.map { it.id } }
    /** The files of each clip that is in the cloud and has none on the phone. */
    val cloudOnly: Map<String, List<CloudOnlyRow>> by lazy { cloudFiles.values.groupBy { it.clip }.filterKeys { it !in saved && it in listed } }
    /** How many clips that are, one with its edited copies as one: as many as there are tiles. */
    val inCloudOnly: Int by lazy { foldCopies(clips.filter { it.id in cloudOnly }).size }
    /** Clips on their way off the phone ([up]) or back, counted in the same way. (One that has yet to be downloaded has no file to leave.) */
    fun onTheWay(up: Boolean): Int = if (moving.isEmpty()) 0 else foldCopies(clips.filter { moving[it.id] == up && (if (up) it.id in saved else it.id in cloudOnly) }).size
    /** Clips that are kept without a file on the phone: online only, or in the cloud only. */
    val away: Set<String> by lazy { if (cloudOnly.isEmpty()) onlineOnly else onlineOnly + cloudOnly.keys }
    /** Whether a file of the clip is kept: on the phone, or in the cloud only. */
    fun has(id: String): Boolean = id in saved || id in cloudOnly
    /** What a clip's files take, on the phone or else in the cloud; 0 when that isn't known. */
    fun size(id: String): Long = sizes[id] ?: cloudOnly[id]?.sumOf { it.bytes } ?: 0L
    val originals: List<Clip> by lazy { clips.filter { !it.isCopy } }
    /** The edited copies of each clip, by the clip's ID, oldest first. */
    val copiesOf: Map<String, List<Clip>> by lazy { clips.filter { it.isCopy }.groupBy { it.copyOf!! }.mapValues { (_, v) -> v.sortedBy { it.created } } }
    /** Clips that can still be saved: not on the phone, and not deleted on their site. */
    /** Clips waiting to be saved: not on the phone, and not deleted on their site or set aside. */
    val pending: List<Clip> get() = originals.filter { it.id !in saved && it.id !in dead && it.id !in away }
    val newCount get() = originals.count { it.id !in saved && it.id !in dead && it.id !in away }
    /** Clips that are kept online only (and have no file on the phone). */
    val keptOnline: Set<String> by lazy { originals.mapNotNullTo(HashSet()) { c -> c.id.takeIf { it in onlineOnly && it !in saved && it !in cloudOnly } } }
    /** What those are called. (After a restore without its file, a clip of another site can be one of them.) */
    val onlineLabel: String by lazy { if (keptOnline.all { OnlineSource.of(it) == OnlineSource.RedGifs }) "On RedGifs only" else "On their sites only" }
    /** Clips on the phone, one with its edited copies as one: as many as there are tiles. */
    val savedCount: Int by lazy { foldCopies(clips.filter { it.id in saved }).size }
    /**
     * Whether the clip (for an edited copy: the clip it was made from) could be had again: true = its site still has it,
     * false = only the phone has it (an imported file, or deleted on its site), null = not known.
     */
    fun reach(c: Clip): Boolean? {
        val id = c.copyOf ?: c.id
        return when {
            StillOnline.ownFile(c) || id in dead || online[id] == false -> false
            online[id] == true -> true
            else -> null
        }
    }
    /** Clips that are kept and can't be had again, as many as [Reach.Here] lists. */
    private val onlyHere: List<Clip> by lazy { foldCopies(clips.filter { (it.id in saved || it.id in away) && reach(it) == false }) }
    /** Of those, files of your own, wherever they are kept. */
    val imported: Int by lazy { onlyHere.count { StillOnline.ownFile(it) } }
    /** And clips that their site no longer has. */
    val removed: Int by lazy { onlyHere.size - imported }
    /** Whether a clip is to stay on this phone only, by itself or with the clip it was made from. */
    fun phoneOnly(c: Clip) = stays[c.id] == Stay.NEVER || (c.copyOf != null && stays[c.copyOf] == Stay.NEVER)
    /** Whether the cloud has a saved clip too, as it is on the phone; null = not known. One that wasn't looked at yet ([cloudSeen]) isn't said to be there. */
    fun inCloud(c: Clip): Boolean? = cloudWaiting?.let { c.id !in it && cloudSeen?.contains(c.id) != false && !phoneOnly(c) }
    /** Saved clips that aren't in the cloud yet (one with its edited copies is one), and those that are to stay on the phone only; null = not known. */
    val notInCloud: Pair<Int, Int>? by lazy {
        if (cloudWaiting == null) null
        else clips.filter { it.id in saved && !phoneOnly(it) && inCloud(it) == false }.mapTo(HashSet()) { it.copyOf ?: it.id }.size to foldCopies(clips.filter { it.id in saved && phoneOnly(it) }).size
    }
    /** The clips with a file, by where it is ([Whereabouts]). */
    val whereabouts: Whereabouts by lazy {
        val here = clips.filter { it.id in saved }; val away = clips.filter { it.id in cloudOnly }
        // A clip and its edited copies are one: it is in the cloud too when every file of it is.
        val late = here.filter { inCloud(it) != true }.mapTo(HashSet()) { it.copyOf ?: it.id }
        fun files(of: List<Clip>) = Whereabouts.Files(foldCopies(of).size, of.sumOf { sizes[it.id] ?: 0L }, of.mapTo(HashSet()) { it.id })
        val too = if (cloudWaiting == null) null else files(here.filter { (it.copyOf ?: it.id) !in late })
        Whereabouts(files(here), too, foldCopies(here.filter(::phoneOnly)).size, Whereabouts.Files(foldCopies(away).size, cloudOnlyBytes(this), cloudOnly.keys),
            foldCopies(clips.filter { it.id in cloudOnly || too != null && it.id in too.ids }).size)
    }
    /** Where a clip's file is kept, in the words of the clip view; null = it has none, or nothing is known of the cloud. */
    fun place(c: Clip): String? = when {
        c.id in cloudOnly -> "In my cloud only"
        c.id !in saved -> null
        phoneOnly(c) -> "Phone only"
        else -> inCloud(c)?.let { if (!it) "Not in the cloud yet" else if (c.id in cloudNotes) "Original in the cloud" else "In the cloud" }
    }
    /** What every saved file takes together. */
    val bytes: Long by lazy { sizes.values.sum() }
}

/**
 * The clips whose files are kept, by where they are, as Settings counts them and the Saved tab lists them; one with its edited copies is
 * one clip. [here]: on this phone. [too]: of those, the ones the cloud has as well; null = not known. [never]: those that are to stay on
 * the phone only. [away]: in the cloud and not on this phone. [cloud]: all the cloud is known to have. What a backup sends is noted at its
 * end: until then [too] and [cloud] are the least it can be.
 */
data class Whereabouts(val here: Files, val too: Files?, val never: Int, val away: Files, val cloud: Int) {
    data class Files(val clips: Int, val bytes: Long, /** With the edited copies. */ val ids: Set<String>) {
        val text get() = counted(clips, "clip") + if (bytes > 0) " · ${Format.size(bytes)}" else ""
    }
    /** On this phone and not known to be in the cloud. */
    val only: Files? get() = too?.let { Files(here.clips - it.clips, here.bytes - it.bytes, here.ids - it.ids) }
    /** Why those aren't there. */
    val onlyWhy: String get() = (here.clips - (too?.clips ?: 0)).let { n ->
        if (never == 0) "Not in the cloud yet." else if (never >= n) "Phone only." else "%,d not in the cloud yet, %,d phone only.".format(n - never, never)
    }
}

/**
 * The numbers under the title of the Saved tab, longest first, for as much room as there is: the size goes first, and "in cloud only" is
 * said whole or not at all (cut short it reads as if no more were in the cloud). [cloud]: clips in the cloud and no longer on the phone.
 */
fun savedLines(phone: Int, room: String?, cloud: Int, toSave: Int, offline: Boolean): List<String> {
    val here = (if (offline) "Offline · " else "") + "%,d on phone".format(phone)
    val away = if (cloud > 0) " · %,d in cloud only".format(cloud) else ""
    val size = room?.let { " · $it" }.orEmpty()
    val left = if (toSave > 0) " · %,d to save".format(toSave) else ""
    return listOf(here + size + away + left.ifEmpty { " · all saved" }, here + size + away + left, here + away + left, here + away, here, "%,d on phone".format(phone)).distinct()
}

/**
 * Single source of truth for clips, saved files, edits and history. Everything is stored in
 * the app's private storage: the database redgrab.db (see Db.kt) and, as image files, the
 * offline thumbnails (files/thumbs). The lists are read into memory once at start; every change
 * updates memory and writes just the affected rows.
 */
