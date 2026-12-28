package app.redgrab

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** How it stands with a clip of an online list, for its tile and the clip view. */
sealed interface ClipCheck {
    /** Its picture is being looked at: a plain tile. Never for longer than [PictureGate.WAIT_MS] once it is in view. */
    data object Waiting : ClipCheck
    /** Nothing against it (or nothing to check it by): shown as ever. */
    data object Fine : ClipCheck
    /** It may be of a kind you don't want to see: blurred, with the reason. */
    data class Doubtful(val why: Why) : ClipCheck
    /** It is of such a kind, but was on screen before that was known: blurred like a doubtful one instead of being pulled from under your finger. */
    data class Hidden(val why: Why) : ClipCheck
}

/** What is against it, if anything is. */
internal val ClipCheck.why: Why? get() = (this as? ClipCheck.Doubtful)?.why ?: (this as? ClipCheck.Hidden)?.why

/** One description, ready to judge by: its [line] with what it has learned, and the clips you said it was [wrong] about. */
class KindLine(val rule: Dislike, val line: LookLine) {
    private val want = (rule.what as Disliked.Kind).want
    private val wrong = rule.wrong.mapTo(HashSet()) { it.clip }
    val key = rule.key
    val why = Why(Why.Kind.Picture, rule.label, rule.key)

    /** [moments]: null as long as the video wasn't looked at. The words of a clip never count against it here; for "Men only" they protect it. */
    fun judge(c: Clip, still: FloatArray, moments: List<FloatArray>?): Verdict {
        if (c.id in wrong) return Verdict.NO
        val v = line.judge(still, moments)
        if (want.concept != DislikeWords.MEN_ONLY || v == Verdict.NO || !Evidence.namesWoman(c)) return v
        if (c.sexuality.any { it.lowercase() in WITH_HER }) return Verdict.NO
        return if (v == Verdict.SURE) Verdict.DOUBT else v
    }

    companion object {
        private val WITH_HER = setOf("straight", "lesbian")

        /** What all descriptions together make of a clip; null: its video has to be looked at first. */
        fun judge(lines: List<KindLine>, c: Clip, still: FloatArray, moments: List<FloatArray>?): ClipCheck? {
            var doubt: Why? = null; var again = false
            for (l in lines) when (l.judge(c, still, moments)) {
                Verdict.SURE -> return ClipCheck.Hidden(l.why)
                Verdict.DOUBT -> if (doubt == null) doubt = l.why
                Verdict.LOOK_AGAIN -> again = true
                Verdict.NO -> {}
            }
            return if (again) null else doubt?.let { ClipCheck.Doubtful(it) } ?: ClipCheck.Fine
        }
    }
}

/**
 * Looks at the pictures of the list on screen by your descriptions, ahead of the scroll, and says of each clip how it stands
 * ([check]). A clip that clearly is of a kind you don't want is handed to [takeOut]; one that is on screen already is only shut.
 * Without a description it does nothing at all. Everything here runs on the main thread; the looking itself doesn't ([Looker]).
 */
class PictureGate(private val scope: CoroutineScope, private val looker: () -> Looker, private val now: () -> Long = SystemClock::elapsedRealtime, private val takeOut: (Map<String, Why>) -> Unit) {
    /** What is on screen. [open]: the clip that is open, then the ones after it. [exempt]: descriptions the list was opened for; they do count for [picks], the clips where it ends. */
    data class View(val items: List<Clip> = emptyList(), val picks: List<Clip> = emptyList(), val visible: List<String> = emptyList(), val open: List<String> = emptyList(), val exempt: Set<String> = emptySet())

    private class Mark(first: ClipCheck) {
        var check by mutableStateOf(first)
        /** The [round] it was judged in, and whether its video is needed for that. */
        var round = 0; var film = false
        var busy = false
        /** Answers that didn't come, and not to be asked again before then. */
        var vain = 0; var rest = 0L
        var inView = false
        /** Judged, and out of the list in a moment. */
        var leaves = false
    }

    /** Whether there is anything to judge by. */
    var on by mutableStateOf(false)
        private set
    private var lines = emptyList<KindLine>()
    private var shown = emptySet<String>()
    private var round = 0
    private var view = View()
    private val marks = HashMap<String, Mark>()
    private val going = LinkedHashMap<String, Why>()
    private var jobs = HashSet<Job>()
    private var stills = 0; private var films = 0
    private var sweep: Job? = null

    /** How it stands with clip [id]. */
    fun check(id: String): ClipCheck = if (!on) ClipCheck.Fine else marks[id]?.check ?: ClipCheck.Fine
    /** Swiping goes past it. */
    fun passed(id: String) = check(id).let { it is ClipCheck.Doubtful || it is ClipCheck.Hidden }

    /** These clips are about to be listed: until they are looked at they aren't shown. Before the list changes, or they would be there for a moment. */
    fun expect(clips: List<Clip>) { if (on) for (c in clips) marks.getOrPut(c.id) { Mark(if (c.id in shown) ClipCheck.Fine else ClipCheck.Waiting) } }

    /** Judges by [lines] from now on. What is on screen stays as it is until its new verdict is there; only what was against it by a description that is gone goes at once. [shown]: clips you want to see whatever they are. */
    fun judgeBy(lines: List<KindLine>, shown: Set<String>) {
        if (lines.isEmpty()) return stop()
        val first = !on
        this.lines = lines; this.shown = shown; round++
        for (m in marks.values) { m.film = false; m.vain = 0; m.rest = 0; if (m.check.why?.let { w -> lines.none { it.key == w.rule } } == true) m.check = ClipCheck.Fine }
        on = true
        if (first) {
            // What hasn't been on screen yet isn't shown before it was looked at; what has been doesn't disappear for it.
            val last = lastInView()
            all().forEachIndexed { i, c -> marks.getOrPut(c.id) { Mark(if (i <= last || c.id == view.open.firstOrNull()) ClipCheck.Fine else ClipCheck.Waiting) } }
        }
        pump()
    }

    /** You want to see this one whatever it is. */
    fun show(id: String) { shown = shown + id; marks[id]?.let { it.check = ClipCheck.Fine; it.leaves = false }; going -= id }

    fun stop() { if (on || marks.isNotEmpty()) { reset(); on = false; lines = emptyList() } }

    /** Another list: nothing of the last one is waited for. */
    fun reset() {
        jobs.toList().forEach { it.cancel() }; jobs.clear(); sweep?.cancel(); sweep = null
        marks.clear(); going.clear(); stills = 0; films = 0; view = View()
    }

    /** What is on screen changed. */
    fun look(v: View) {
        if (!on) { view = v; return }
        view = v
        val came = (v.visible + v.open.take(1)).mapNotNull(marks::get).filter { !it.inView }
        came.forEach { it.inView = true }
        // From here on they may be plain for so long and no longer. (One on its way out isn't shown for its last moment.)
        if (came.any { it.check == ClipCheck.Waiting }) run { delay(WAIT_MS); came.forEach { if (it.check == ClipCheck.Waiting && !it.leaves) it.check = ClipCheck.Fine } }
        pump()
    }

    private fun all() = if (view.picks.isEmpty()) view.items else view.items + view.picks
    private fun lastInView(): Int { val v = view.visible.toHashSet(); return if (v.isEmpty()) -1 else all().indexOfLast { it.id in v } }

    /** (A picture that is in memory is judged at once, which asks for the next one: a round, not a call within a call.) */
    private fun pump() {
        if (pumping) { more = true; return }
        pumping = true
        try { do { more = false; fill() } while (more) } finally { pumping = false }
    }
    private var pumping = false; private var more = false

    /** Starts what there is room for: the open clip and the next ones, what is on screen, then what comes after it. */
    private fun fill() {
        if (!on) return
        val all = all(); val last = lastInView()
        val seen = view.visible.toHashSet(); val byId = HashMap<String, Clip>()
        if (view.open.isNotEmpty() || seen.isNotEmpty()) for (c in all) if (c.id in seen || c.id in view.open) byId[c.id] = c
        val order = LinkedHashMap<String, Clip>()
        for (id in view.open + view.visible) byId[id]?.let { order[id] = it }
        val near = order.size
        for (i in last + 1..minOf(last + AHEAD, all.lastIndex)) order.putIfAbsent(all[i].id, all[i])
        for ((n, c) in order.values.withIndex()) {
            if (stills >= STILLS && films >= FILMS) break
            val m = marks.getOrPut(c.id) { Mark(ClipCheck.Fine) }
            if (m.round == round || m.busy || m.vain >= TRIES || now() < m.rest) continue
            val by = if (view.exempt.isEmpty() || view.items.none { it === c }) lines else lines.filter { it.key !in view.exempt }
            // (Without a preview there is nothing to look at.)
            if (c.id in shown || by.isEmpty() || c.thumb == null) { settle(c, m, ClipCheck.Fine); continue }
            if (m.film) { if (films < FILMS && n < near + FILMS_AHEAD) film(c, m, by) } else if (stills < STILLS) still(c, m, by)
        }
    }

    private fun run(what: suspend () -> Unit): Job = scope.launch { what() }.also { j -> if (j.isActive) { jobs += j; j.invokeOnCompletion { jobs -= j } } }

    private fun still(c: Clip, m: Mark, by: List<KindLine>) {
        m.busy = true; stills++; val r = round
        run {
            val v = looker().picture(c)
            currentCoroutineContext().ensureActive()
            m.busy = false; stills--
            // (Asked by lines that have changed since: again, from what is in memory.)
            if (v == null) inVain(m) else if (r == round) KindLine.judge(by, c, v, null).let { if (it == null) m.film = true else settle(c, m, it) }
            pump()
        }
    }

    private fun film(c: Clip, m: Mark, by: List<KindLine>) {
        m.busy = true; films++; val r = round
        run {
            val v = looker().picture(c); val film = if (v == null) emptyList() else looker().moments(c)
            currentCoroutineContext().ensureActive()
            m.busy = false; films--
            if (v == null) inVain(m) else if (r == round) settle(c, m, KindLine.judge(by, c, v, film) ?: ClipCheck.Fine)
            pump()
        }
    }

    /** No answer means "not now", never "nothing found": it is asked again a little later, a few times. */
    private fun inVain(m: Mark) {
        if (++m.vain >= TRIES) { if (m.check == ClipCheck.Waiting) m.check = ClipCheck.Fine; return }
        m.rest = now() + REST_MS
        run { delay(REST_MS); pump() }
    }

    private fun settle(c: Clip, m: Mark, found: ClipCheck) {
        // (Shown by you while it was being looked at.)
        val verdict = if (c.id in shown) ClipCheck.Fine else found
        m.round = round
        m.leaves = verdict is ClipCheck.Hidden && mayGo(c.id, m)
        if (!m.leaves) { going -= c.id; m.check = verdict; return }
        going[c.id] = (verdict as ClipCheck.Hidden).why
        // Several at once: the list closes up now and then instead of at every clip.
        if (sweep?.isActive != true) sweep = run { delay(SWEEP_MS); sweep = null; clear() }
    }

    /** Taken out is what comes after the clips on screen, and what is still a plain tile there. Anything above would move the ones you look at. */
    private fun mayGo(id: String, m: Mark): Boolean {
        if (id == view.open.firstOrNull()) return false
        val at = all().indexOfFirst { it.id == id }
        return at > lastInView() || id in view.visible && m.check == ClipCheck.Waiting
    }

    private fun clear() {
        val out = LinkedHashMap<String, Why>()
        for ((id, why) in going) { val m = marks[id] ?: continue; if (mayGo(id, m)) out[id] = why else { m.leaves = false; m.check = ClipCheck.Hidden(why) } }
        going.clear()
        if (out.isNotEmpty()) { out.keys.forEach(marks::remove); takeOut(out) }
    }

    companion object {
        /** So long a clip in view waits to be looked at. */
        const val WAIT_MS = 3_000L
        /** So many clips after the last one on screen are looked at, and of so many the videos. */
        const val AHEAD = 40
        const val FILMS_AHEAD = 15
        /** So many at once: the pictures come over the network, the model takes them one by one. */
        const val STILLS = 3
        const val FILMS = 2
        const val TRIES = 3
        const val REST_MS = 30_000L
        const val SWEEP_MS = 250L
    }
}
