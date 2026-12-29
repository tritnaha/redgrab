package app.redgrab

/** What to show by state. [Unseen]: arrived in a sync and not opened yet. [Saved]: what you keep, on the phone, in the
 *  cloud only or online only. [Phone], [Cloud] and [Online]: one of these. [New]: none of them yet. */
enum class Filter { All, New, Saved, HD, SD, Edited, Failed, Dead, Unseen, Phone, Online, Cloud }

/** Where a clip comes from. */
enum class Origin(val label: String) {
    // "From Online": where the clip was found, not where it is. Saved ones are on the phone like any other.
    All("All"), Unsorted("Unsorted"), Liked("Liked"), Collections("Collections"), Synced("Synced"), Imported("Imported"), Online("From Online");

    fun matches(s: LibraryState, c: Clip): Boolean = when (this) {
        All -> true
        // In no collection of its own: what is still to be sorted.
        Unsorted -> s.sorted(c).isEmpty()
        Liked -> c.liked
        Collections -> c.colIds.isNotEmpty()
        Synced -> (Library.WATCH_LIKES in s.watched && c.liked) || c.colIds.any { it in s.watched }
        Imported -> "Imported" in c.sources
        Online -> c.sources.any { it in OnlineSource.SAVED_LABELS }
    }
}

/** A Browse selection: show only clips with this tag or by this performer. */
data class Facet(val kind: Kind, val value: String) {
    enum class Kind(val label: String) { Tag("Tag"), Performer("Performer"), Category("Category"), Niche("Niche"), Collection("Collection") }
    fun matches(c: Clip) = when (kind) {
        Kind.Tag -> c.tags.any { it.equals(value, ignoreCase = true) }
        Kind.Performer -> c.user.equals(value, ignoreCase = true)
        Kind.Category -> c.category.equals(value, ignoreCase = true)
        Kind.Niche -> c.niches.any { it.equals(value, ignoreCase = true) }
        // value = collection ID, or Library.WATCH_LIKES for your likes
        Kind.Collection -> if (value == Library.WATCH_LIKES) c.liked else value in c.cols
    }
}

enum class Sort(val label: String) {
    Saved("Last saved"), Liked("Liked order"), Newest("Newest upload"), Oldest("Oldest upload"), Views("Most viewed"),
    Likes("Most liked"), Longest("Longest"), Shortest("Shortest"), Collection("Collection"),
    Largest("Largest file"), Smallest("Smallest file"),
}

enum class Length(val label: String, val range: ClosedFloatingPointRange<Double>) {
    Any("Any length", 0.0..Double.MAX_VALUE), Short("Under 15 s", 0.0..15.0),
    Medium("15–60 s", 15.0..60.0), Long("Over 1 min", 60.0..Double.MAX_VALUE),
}

/** Whether a clip that is kept could be had again from its site (see [LibraryState.reach]). */
enum class Reach(val label: String) { Any("Any"), Online("Not removed"), Here("Imported or removed"), Unknown("Not checked") }

/** Extra filters from the "Filters" sheet. Null/Any = don't filter. */
data class AdvFilters(
    val sort: Sort = Sort.Saved,
    val length: Length = Length.Any,
    val vertical: Boolean? = null,
    val sound: Boolean? = null,
    val verifiedOnly: Boolean = false,
    val sexuality: String? = null,
    /** Only videos (true) or only GIFs and still pictures (false); null = both. */
    val video: Boolean? = null,
    /** Only clips whose files take this many bytes or more (see [Sizes.STEPS]); 0 = any. */
    val minBytes: Long = 0,
    /** Only clips that are kept and could, couldn't or might be had again. */
    val reach: Reach = Reach.Any,
    /** Only saved clips that are in the cloud, with their edited copies (true), or not (false), as [Whereabouts] counts them; null = both. */
    val cloud: Boolean? = null,
) {
    val activeCount get() = listOf(length != Length.Any, vertical != null, sound != null, sexuality != null, video != null, minBytes > 0, reach != Reach.Any, cloud != null).count { it }

    companion object {
        /** As [sexuality]: the clips RedGifs gave no audience at all. */
        const val NO_LABEL = ""
    }
}

/** One entry per clip: an edited copy whose original is on the same list is reached through it, not listed beside it. */
fun foldCopies(list: List<Clip>): List<Clip> {
    if (list.none { it.isCopy }) return list
    val here = list.mapTo(HashSet()) { it.id }
    return list.filter { it.copyOf == null || it.copyOf !in here }
}

/** How many clips [some] of [all] stand for, counted as [foldCopies] lists them: an edited copy goes with its original where that is among [all]. */
fun tiles(some: kotlin.collections.Collection<Clip>, all: kotlin.collections.Collection<Clip> = some): Int {
    val here = all.mapTo(HashSet()) { it.id }
    return some.mapTo(HashSet()) { it.copyOf?.takeIf(here::contains) ?: it.id }.size
}

/**
 * Clips shown in the Library grid (and paged through in the player). [fold]: edited copies are left to their
 * originals (see [foldCopies]); the "Edited" filter lists them one by one.
 */
fun visibleClips(s: LibraryState, filter: Filter, query: String, facet: Facet?, adv: AdvFilters = AdvFilters(),
                 origin: Origin = Origin.All, collection: String? = null, fold: Boolean = filter != Filter.Edited): List<Clip> {
    val words = query.lowercase().split(" ").map { it.trim() }.filter { it.isNotEmpty() }
    return s.clips.filter { c ->
        val q = s.qualities[c.id] ?: emptySet()
        when (filter) {
            Filter.All -> true
            // "Not saved" is what can still be saved: a clip its site removed is under "Removed", as in the count above the list.
            Filter.New -> c.id !in s.saved && c.id !in s.dead && c.id !in s.away
            // Everything that is kept: on the phone (edited copies included), in the cloud only or online only.
            Filter.Saved -> c.id in s.saved || c.id in s.away
            Filter.Phone -> c.id in s.saved
            Filter.Online -> c.id in s.keptOnline
            Filter.Cloud -> c.id in s.cloudOnly
            Filter.HD -> Quality.HD in q
            Filter.SD -> Quality.SD in q
            Filter.Edited -> c.isCopy || c.metaEdited
            Filter.Failed -> c.id in s.failed
            Filter.Dead -> c.id in s.dead
            Filter.Unseen -> c.id in s.unseen
        } &&
            origin.matches(s, c) &&
            (collection == null || collection in c.cols) &&
            (facet == null || facet.matches(c)) &&
            c.duration in adv.length.range &&
            (adv.vertical == null || c.isVertical == adv.vertical) &&
            (adv.sound == null || c.hasAudio == adv.sound) &&
            (adv.video == null || c.isImage != adv.video) &&
            (adv.minBytes <= 0 || s.size(c.id) >= adv.minBytes) &&
            (adv.reach == Reach.Any || ((c.id in s.saved || c.id in s.away) && s.reach(c) == when (adv.reach) { Reach.Online -> true; Reach.Here -> false; else -> null })) &&
            (adv.cloud == null || (s.cloudWaiting == null && s.cloudFiles.isEmpty()) ||
                (if (c.id in s.saved) s.whereabouts.too.let { it != null && (c.id in it.ids) == adv.cloud } else adv.cloud && c.id in s.cloudOnly)) &&
            (!adv.verifiedOnly || c.verified) &&
            (adv.sexuality == null || (if (adv.sexuality == AdvFilters.NO_LABEL) c.sexuality.isEmpty() else c.sexuality.any { it.equals(adv.sexuality, true) })) &&
            words.all { c.searchText.contains(it) }
    }.let { list ->
        when (adv.sort) {
            // What you saved last comes first, wherever it is from; clips not on the phone follow in their usual order.
            // (An edited copy was saved when it was made.)
            Sort.Saved -> list.sortedByDescending { s.savedAt[it.id] ?: if (it.isCopy) it.created else 0L }
            Sort.Liked -> list
            Sort.Newest -> list.sortedByDescending { it.created }
            Sort.Oldest -> list.sortedBy { it.created }
            Sort.Views -> list.sortedByDescending { it.views }
            Sort.Likes -> list.sortedByDescending { it.likes }
            Sort.Longest -> list.sortedByDescending { it.duration }
            Sort.Shortest -> list.sortedBy { it.duration }
            // By what a clip's files take, on the phone or in the cloud. Clips with no file come last either way.
            Sort.Largest -> list.sortedByDescending { s.size(it.id) }
            Sort.Smallest -> list.sortedWith(compareBy<Clip> { s.size(it.id) == 0L }.thenBy { s.size(it.id) })
            // By the name of the collection a clip is in, A to Z; what is in none comes last. Last saved first within each.
            Sort.Collection -> {
                val names = s.shelves.associate { it.id to it.name.lowercase() }
                fun key(c: Clip) = s.sorted(c).mapNotNull { names[it] }.minOrNull()
                list.sortedWith(compareBy<Clip> { key(it) == null }.thenBy { key(it).orEmpty() }.thenByDescending { s.savedAt[it.id] ?: 0L })
            }
        }
    }.let { if (fold) foldCopies(it) else it }
}

/**
 * Whether the last sync is recent enough that opening the app shouldn't sync again: the library on
 * the phone is shown as it is. [maxAgeHours] 0 = never fresh (sync every time). A clock set back
 * (a sync "in the future") doesn't count as fresh.
 */
fun syncIsFresh(lastSynced: Long, maxAgeHours: Int, now: Long = System.currentTimeMillis()): Boolean =
    maxAgeHours > 0 && lastSynced in 1..now && now - lastSynced < maxAgeHours * 3_600_000L

/** Whether the app has been out of use long enough (five minutes) for "start in SFW mode" to apply. Never left, or a clock set back, counts as long enough. */
fun awayLongEnough(lastLeftAt: Long, now: Long = System.currentTimeMillis()): Boolean =
    lastLeftAt <= 0 || now < lastLeftAt || now - lastLeftAt > 5 * 60_000L

/** Which tab and site the app opens on, from the "Open on" setting: (tab, site or null for the one used last). */
fun startViewOf(setting: String): Pair<Int, OnlineSource?> = when {
    setting == "online" -> 4 to null
    setting.startsWith("online:") -> 4 to OnlineSource.entries.firstOrNull { it.name == setting.removePrefix("online:") }
    else -> 0 to null
}

/** "My niches" was asked for, but you follow none. */
class NoNichesException : java.io.IOException("You follow no niches yet")

/** "Discover" has nothing to pick by: no RedGifs clip saved, opened or shown yet. */
class NoTasteException : java.io.IOException("Nothing to go on yet. Save or open a few clips first.")

/** What the delete screen is asking about. */
data class DeleteRequest(val originals: List<Clip>, val copies: List<Clip>, val selectedCopies: Set<String>)

/** What the full-screen player is showing: a fixed list of clip IDs and the current one. */
data class PlayerSession(val ids: List<String>, val index: Int,
                         /** Clips from online browsing that aren't in the library, by ID. */
                         val online: Map<String, Clip> = emptyMap(),
                         /** Another version of the current clip picked to be shown in its place (its original, or one of its edited copies), by ID. */
                         val version: String? = null,
                         /** Opened from an online list: a clip in it that is doubtful is passed over. */
                         val browsed: Boolean = false,
                         /** Opened from what the online list leaves out ([openHidden]): each can be put back in it. */
                         val leftOut: Boolean = false)
