package app.redgrab

import android.app.Application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Collections: the app's own (on the phone, any site) and your RedGifs ones. A collection made in
// the app can be linked to a RedGifs collection; RedGifs clips put into it are then added there
// too, and taken out there when they are taken out here. That changes your RedGifs account.

/** Opens "which collections" for these clips. */
fun MainViewModel.collect(clips: List<Clip>) {
    if (clips.isEmpty()) return
    // As the library has them now: a clip that was just saved may have been put somewhere since.
    val now = state.value.clips.associateBy { it.id }
    collecting = MainViewModel.Collecting(clips.map { now[it.id] ?: it })
}

fun MainViewModel.collectSelected() {
    val ids = selection
    collect(state.value.clips.filter { it.id in ids })
}

fun MainViewModel.closeCollecting() { collecting = null }

/** Whether taking [clips] out of [shelf] would change your RedGifs account. */
fun MainViewModel.removalReachesRedGifs(shelf: Shelf, clips: List<Clip>): Boolean = shelf.rgId != null && clips.any { shelf.rgId in it.colIds && canCollect(it) }

/**
 * Puts [clips] into the collections [add] and takes them out of [remove] (collection IDs as the app
 * lists them). The app's own collections change at once. For a RedGifs collection, or an app
 * collection linked to one, RedGifs clips are added or removed on your account too, one request a
 * clip; what RedGifs refuses stays as it was there and is counted in the message. [remember]: the
 * first collection added to becomes the "last used" one.
 */
fun MainViewModel.applyCollections(clips: List<Clip>, add: Set<String>, remove: Set<String>, quiet: Boolean = false, remember: Boolean = true) {
    collecting = null
    if (clips.isEmpty() || (add.isEmpty() && remove.isEmpty())) return
    val shelves = state.value.shelves.associateBy { it.id }
    if (remember) add.firstOrNull()?.let { prefs.lastSaveTo = "col\n$it" }
    selection = emptySet()
    viewModelScope.launch(Dispatchers.IO) {
        // An edited copy belongs where its original does.
        library.setLocalMembers(clips.map { it.copyOf ?: it.id }.distinct(), add, remove)
        var refused = 0
        for (id in add) {
            val shelf = shelves[id] ?: continue
            val rg = shelf.rgId ?: continue
            refused += addOnRedGifs(rg, shelf.name, clips.filter { canCollect(it) && rg !in it.colIds })
        }
        for (id in remove) {
            val shelf = shelves[id] ?: continue
            val rg = shelf.rgId ?: continue
            refused += removeOnRedGifs(rg, shelf.name, clips.filter { canCollect(it) && rg in it.colIds })
            // In it on RedGifs, and not something this can take out there (signed out, or an edited copy): it stays.
            refused += clips.count { rg in it.colIds && !canCollect(it) }
        }
        if (quiet && refused == 0) return@launch
        fun name(ids: Set<String>) = ids.singleOrNull()?.let { shelves[it]?.name }
        val text = when {
            remove.isEmpty() -> "Added to ${name(add) ?: "${add.size} collections"}"
            add.isEmpty() -> "Removed from ${name(remove) ?: "${remove.size} collections"}"
            else -> "Collections updated"
        } + if (refused > 0) " · $refused not changed on RedGifs" else ""
        // Taking clips out can be undone: each goes back into what it was in, and only that, on RedGifs too.
        // [clips] are as they were before; the ones put back are read again, so that what RedGifs no longer has is added there.
        if (remove.isNotEmpty() && add.isEmpty()) say(text, "Undo") {
            val now = state.value.clips.associateBy { it.id }
            remove.forEach { id -> applyCollections(clips.filter { id in it.cols }.map { now[it.id] ?: it }, setOf(id), emptySet(), quiet = true, remember = false) }
        } else say(text)
    }
}

/** Adds RedGifs clips to one of your RedGifs collections. Returns how many RedGifs didn't take. */
private suspend fun MainViewModel.addOnRedGifs(rgId: String, name: String, clips: List<Clip>): Int {
    if (clips.isEmpty()) return 0
    val col = state.value.collections.firstOrNull { it.id == rgId } ?: RgCollection(rgId, name)
    val done = ArrayList<String>()
    clips.forEach { library.puttingIn[it.id] = Unit }
    try { for ((i, c) in clips.withIndex()) {
        runCatching { withRedGifs(getApplication<Application>()) { it.addToCollection(rgId, c.id) } }
            .onSuccess { done += c.id }
            .onFailure { e -> AppLog.w("Could not add ${c.id} to the RedGifs collection ${AppLog.name(name)}: ${e.message}") }
        if (i < clips.lastIndex) delay(250)
    } } finally { library.noteInCollection(done, col); clips.forEach { library.puttingIn -= it.id } }
    if (done.isNotEmpty()) AppLog.i("Added ${done.size} clip(s) to the RedGifs collection ${AppLog.name(name)}")
    return clips.size - done.size
}

/** Takes RedGifs clips out of one of your RedGifs collections, in one request. Returns how many are still in it. */
private suspend fun MainViewModel.removeOnRedGifs(rgId: String, name: String, clips: List<Clip>): Int {
    if (clips.isEmpty()) return 0
    val col = state.value.collections.firstOrNull { it.id == rgId } ?: RgCollection(rgId, name)
    val ids = clips.map { it.id }
    return runCatching { withRedGifs(getApplication<Application>()) { it.removeFromCollection(rgId, ids) } }
        .onSuccess { library.noteOutOfCollection(ids, col); AppLog.i("Removed ${ids.size} clip(s) from the RedGifs collection ${AppLog.name(name)}") }
        .onFailure { e -> AppLog.w("Could not remove ${ids.size} clip(s) from the RedGifs collection ${AppLog.name(name)}: ${e.message}") }
        .fold({ 0 }, { ids.size })
}

/**
 * Makes a collection (or finds the one of that name) and hands its ID to [done]. [onRedGifs] also
 * makes, or finds, a RedGifs collection of the same name and links the two.
 */
fun MainViewModel.newCollection(name: String, onRedGifs: Boolean, done: (String) -> Unit) {
    val clean = name.trim()
    if (clean.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) {
        val rg = if (!onRedGifs || !signedIn) null else runCatching {
            state.value.collections.firstOrNull { it.name.equals(clean, ignoreCase = true) }
                ?: withRedGifs(getApplication<Application>()) { it.createCollection(clean) }.also { library.addCollection(it); AppLog.i("Created the RedGifs collection ${AppLog.name(it.name)}") }
        }.onFailure { e ->
            AppLog.w("Could not create the RedGifs collection ${AppLog.name(clean)}: ${e.message}")
            say("Not made on RedGifs: ${friendly(e, OnlineSource.RedGifs).removePrefix("Sync failed: ")}")
        }.getOrNull()
        val col = library.localCollection(clean, rg?.id)
        if (rg != null && col.rgId == null) library.linkLocalCollection(col.id, rg.id)
        withContext(Dispatchers.Main) {
            // The RedGifs collection is now listed as this one: what pointed at it points here.
            if (rg != null && library.linkedTo(rg.id) == col.id) {
                if (collection == rg.id) collection = col.id
                if (prefs.lastSaveTo == "col\n${rg.id}") prefs.lastSaveTo = "col\n${col.id}"
            }
            done(col.id)
        }
    }
}

fun MainViewModel.renameCollection(id: String, name: String) { viewModelScope.launch(Dispatchers.IO) { library.renameLocalCollection(id, name) } }

/** Deletes a collection made in the app. Its clips stay; a RedGifs collection it was linked to isn't touched. */
fun MainViewModel.deleteCollection(id: String) {
    if (collection == id) collection = null
    if (prefs.lastSaveTo == "col\n$id") prefs.lastSaveTo = null
    viewModelScope.launch(Dispatchers.IO) { library.deleteLocalCollection(id) }
}
