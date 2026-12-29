package app.redgrab

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The RedGifs collection that saved clips go into ([AutoCollect]). Part of MainViewModel, kept in a file of its own.

/** Every RedGifs clip saved from now on goes into [col]; null: into none. */
fun MainViewModel.pickAutoCollection(col: RgCollection?) {
    choosingCollect = false
    if (col?.id == prefs.autoCollect && AutoCollect.on(prefs) && !CollectState.of(prefs).gone) return
    viewModelScope.launch(Dispatchers.IO) {
        AutoCollect.stop(getApplication()); library.setAutoCollection(col)
        AppLog.i(if (col == null) "Saved clips no longer go into a RedGifs collection" else "Saved clips go into the RedGifs collection ${AppLog.name(col.name)} too")
        withContext(Dispatchers.Main) { autoCollect = prefs.autoCollect to prefs.autoCollectName }
    }
}

/** Makes a collection on RedGifs, or finds the one of that name, and has saved clips go into it. */
fun MainViewModel.newAutoCollection(name: String) {
    val clean = name.trim()
    if (clean.isEmpty()) return
    choosingCollect = false
    viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            state.value.collections.firstOrNull { it.name.equals(clean, ignoreCase = true) } ?: withRedGifs(getApplication<Application>()) { it.createCollection(clean) }.also(library::addCollection)
        }.onSuccess { withContext(Dispatchers.Main) { pickAutoCollection(it) } }
            .onFailure { AppLog.w("Could not create the RedGifs collection ${AppLog.name(clean)}: ${it.message}"); say("Not made on RedGifs: ${friendly(it, OnlineSource.RedGifs).removePrefix("Sync failed: ")}") }
    }
}

/** "Add the ones I have". */
fun MainViewModel.addToAutoCollection() {
    viewModelScope.launch(Dispatchers.IO) { if (library.collectOld() > 0) AutoCollect.wake(getApplication()) }
}

fun MainViewModel.stopAutoCollection() { viewModelScope.launch(Dispatchers.IO) { library.stopCollecting() } }

/** What a message about saving [clips] adds: that they go into that collection too (all of them). */
internal fun MainViewModel.alsoTo(clips: List<Clip>): String {
    val col = library.autoCollection() ?: return ""
    if (CollectState.of(prefs).gone) return ""
    // (As the library has them: an online list doesn't say which collection of yours a clip is in.)
    val ids = clips.mapTo(HashSet()) { it.id }; val sorted = state.value.clips.filter { it.id in ids && it.colIds.isNotEmpty() }
    return if (clips.isNotEmpty() && clips.all { canKeepOnline(it) && it.colIds.isEmpty() } && sorted.isEmpty()) "\nAlso in “${col.name}” on RedGifs" else ""
}
