package app.redgrab

import kotlinx.coroutines.flow.update

// Collections made in the app. They live in tables of their own, so a sync (which rewrites every
// clip row from the site) can't touch them, and they take clips from any site.

private fun Library.publishCollections() {
    val clips = compose()
    val cols = localCols
    _state.update { it.copy(clips = clips, localCollections = cols) }
}

/** The collection of that name (capitals aside), made if there is none. [rgId] links a new one to a RedGifs collection. */
fun Library.localCollection(name: String, rgId: String? = null): LocalCollection = synchronized(lock) {
    val clean = name.trim().take(60)
    require(clean.isNotEmpty()) { "A collection needs a name" }
    localCols.firstOrNull { it.name.equals(clean, ignoreCase = true) }?.let { return@synchronized it }
    // An ID is never handed out twice, so nothing that remembers a deleted collection can end up pointing at a new one.
    val created = System.currentTimeMillis()
    var id = "lc-" + created.toString(36)
    var n = 1
    while (localCols.any { it.id == id }) id = "lc-" + created.toString(36) + "-" + n++
    val col = LocalCollection(id, clean, (localCols.maxOfOrNull { it.pos } ?: -1) + 1, created, rgId.takeIf { rg -> rg != null && localCols.none { it.rgId == rg } })
    store.putLocalCollections(listOf(LocalColRow.of(col)))
    localCols = localCols + col
    publishCollections()
    col
}

/** Renames a collection. A name another collection has (capitals aside) is not taken. */
fun Library.renameLocalCollection(id: String, name: String) = changeLocal(id) { old ->
    val clean = name.trim().take(60)
    if (clean.isEmpty() || localCols.any { it.id != id && it.name.equals(clean, ignoreCase = true) }) old else old.copy(name = clean)
}

/** Links a collection to one of your RedGifs collections (null = no longer linked). One RedGifs collection is linked to one collection only. */
fun Library.linkLocalCollection(id: String, rgId: String?) = changeLocal(id) { old ->
    if (rgId != null && localCols.any { it.id != id && it.rgId == rgId }) old else old.copy(rgId = rgId)
}

/** The app collection a RedGifs collection is linked to, if any. */
fun Library.linkedTo(rgId: String): String? = synchronized(lock) { localCols.firstOrNull { it.rgId == rgId }?.id }

private fun Library.changeLocal(id: String, f: (LocalCollection) -> LocalCollection) = synchronized(lock) {
    val old = localCols.firstOrNull { it.id == id } ?: return@synchronized
    val new = f(old)
    if (new == old) return@synchronized
    store.putLocalCollections(listOf(LocalColRow.of(new)))
    localCols = localCols.map { if (it.id == id) new else it }
    publishCollections()
}

/** Removes the collection. Its clips stay where they are; a linked RedGifs collection isn't touched. */
fun Library.deleteLocalCollection(id: String) = synchronized(lock) {
    if (localCols.none { it.id == id }) return@synchronized
    tx { store.clearLocalMembers(id); store.deleteLocalCollection(id) }
    localCols = localCols.filter { it.id != id }
    members = members.mapValues { it.value - id }.filterValues { it.isNotEmpty() }
    publishCollections()
}

/** Puts clips into ([add]) and takes them out of ([remove]) collections made in the app, in one step. Other IDs are ignored. */
fun Library.setLocalMembers(clipIds: kotlin.collections.Collection<String>, add: Set<String>, remove: Set<String>) = synchronized(lock) {
    val known = localCols.mapTo(HashSet()) { it.id }
    val on = add.filter { it in known }
    val off = remove.filter { it in known }
    if (clipIds.isEmpty() || (on.isEmpty() && off.isEmpty())) return@synchronized
    val now = System.currentTimeMillis()
    tx {
        off.forEach { col -> AppDb.sliced(clipIds) { store.deleteLocalMembers(col, it) } }
        AppDb.sliced(on.flatMap { col -> clipIds.map { LocalMemberRow(col, it, now) } }) { store.putLocalMembers(it) }
    }
    val m = HashMap(members)
    clipIds.forEach { id -> ((m[id] ?: emptySet()) - off.toSet() + on).let { if (it.isEmpty()) m.remove(id) else m[id] = it } }
    members = m
    publishCollections()
}

/** Notes that clips were taken out of one of your RedGifs collections, so they leave it before the next sync confirms it. */
fun Library.noteOutOfCollection(clipIds: kotlin.collections.Collection<String>, col: RgCollection) = synchronized(lock) {
    val ids = clipIds.toHashSet()
    var gone = 0
    fun unmark(c: Clip) = if (c.id in ids && col.id in c.colIds) { gone++; c.copy(sources = c.sources - col.name, colIds = c.colIds - col.id) } else c
    raw = raw.map(::unmark)
    // Stored too: otherwise the clips would be back in the collection at the next start, until a sync read it again.
    if (gone > 0) { saveLibrary(); touched[col.id] = Unit }
    if (extras.any { it.id in ids }) { extras = extras.map(::unmark); saveExtras() }
    prefs.collectionCounts.let { counts -> counts[col.id]?.let { if (it >= 0) prefs.collectionCounts = counts + (col.id to (it - gone).coerceAtLeast(0)) } }
    val cols = _state.value.collections.map { if (it.id == col.id) it.copy(count = (it.count - gone).coerceAtLeast(0)) else it }
    saveCollections(cols)
    val clips = compose()
    _state.update { it.copy(clips = clips, collections = cols) }
}
