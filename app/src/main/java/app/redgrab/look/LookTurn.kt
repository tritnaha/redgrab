package app.redgrab

import kotlinx.coroutines.CompletableDeferred
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** How soon the answer is wanted by whoever asks a [Looker]: the lowest [rank] has its picture put to the model next. Asked anew each time the model is free, on whatever thread; without one it is 0. */
class Wanted(val rank: () -> Int) : AbstractCoroutineContextElement(Wanted) { companion object Key : CoroutineContext.Key<Wanted> }

/** One at a time, and of those that wait the one most wanted; of two alike the one that came first. */
internal class LookTurn {
    private class Waits(val rank: () -> Int) { val go = CompletableDeferred<Unit>() }
    private val waiting = ArrayList<Waits>()
    private var busy = false

    suspend fun <T> take(rank: () -> Int, what: suspend () -> T): T {
        val w = synchronized(waiting) { if (busy) Waits(rank).also { waiting += it } else { busy = true; null } }
        // (Whoever stops waiting just as its turn comes hands it on.)
        if (w != null) try { w.go.await() } catch (t: Throwable) { if (synchronized(waiting) { !waiting.remove(w) }) next(); throw t }
        try { return what() } finally { next() }
    }

    private fun next() { synchronized(waiting) { waiting.minByOrNull { it.rank() }.also { if (it == null) busy = false else waiting -= it } }?.go?.complete(Unit) }
}
