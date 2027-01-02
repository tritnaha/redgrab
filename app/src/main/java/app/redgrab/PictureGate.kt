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
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** How it stands with a clip of an online list, for its tile and the clip view. */
sealed interface ClipCheck {
    /** Its picture is being looked at: a plain tile, however long that takes. */
    data object Waiting : ClipCheck
    /** Nothing against it (or nothing to check it by): shown as ever. */
    data object Fine : ClipCheck
    /** It may be of a kind you don't want to see: blurred, with the reason. */
    data class Doubtful(val why: Why) : ClipCheck
    /** It is of such a kind, but was on screen before that was known: blurred like a doubtful one instead of being pulled from under your finger. */
    data class Hidden(val why: Why) : ClipCheck

    companion object {
        /** Its picture couldn't be looked at: blurred like a doubtful one until it can. No description says so, so none learns when it is shown. */
        val NotChecked = Doubtful(Why(Why.Kind.Picture, "Not checked"))
    }
}

/** What is against it, if anything is. */
internal val ClipCheck.why: Why? get() = (this as? ClipCheck.Doubtful)?.why ?: (this as? ClipCheck.Hidden)?.why

/** One description, ready to judge by: its [line], and the clips you said it was [wrong] about. */
class KindLine(val rule: Dislike, val line: LookLine) {
    private val want = (rule.what as Disliked.Kind).want
    private val wrong = rule.wrong.mapTo(HashSet()) { it.clip }
    val key = rule.key
    val why = Why(Why.Kind.Picture, rule.label, rule.key)

    /** Whatever its picture shows, this has nothing against [c]: you said it was wrong about it, or for "Men only" its label and its words say that a woman is there. */
    fun clears(c: Clip): Boolean = c.id in wrong || want.concept == DislikeWords.MEN_ONLY && c.sexuality.any { it.lowercase() in WITH_HER } && Evidence.namesWoman(c)

    /** [moments]: null as long as the video wasn't looked at. The words of a clip never count against it here; for "Men only" they protect it. */
    fun judge(c: Clip, still: FloatArray, moments: List<FloatArray>?): Verdict {
        if (c.id in wrong) return Verdict.NO
        val v = line.judge(still, moments)
        if (want.concept != DislikeWords.MEN_ONLY || v == Verdict.NO || !Evidence.namesWoman(c)) return v
        if (c.sexuality.any { it.lowercase() in WITH_HER }) return Verdict.NO
        return if (v == Verdict.SURE) Verdict.DOUBT else v
    }

    /** Whether more moments than these wouldn't change what [judge] says of [c]. */
    private fun settled(c: Clip, still: FloatArray, moments: List<FloatArray>): Boolean = c.id in wrong || line.settled(still, moments) ||
        // (Protected by its words it is never more than doubtful, and that it stays.)
        want.concept == DislikeWords.MEN_ONLY && judge(c, still, moments) == Verdict.DOUBT && Evidence.namesWoman(c)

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

        /** Whether these moments of the video are all that [judge] needs: it is surely one of them, or none has anything to gain from more. */
        fun enough(lines: List<KindLine>, c: Clip, still: FloatArray, moments: List<FloatArray>): Boolean =
            judge(lines, c, still, moments) is ClipCheck.Hidden || lines.all { it.settled(c, still, moments) }
    }
}

/**
 * Looks at the pictures of the list on screen by your descriptions, ahead of the scroll, and says of each clip how it stands
 * ([check]). A clip that clearly is of a kind you don't want is handed to [takeOut]; one that is on screen already is only shut.
 * What there is something against is told to [caught], however it is shown.
 * Nothing is shown before it was looked at. Without a description it does nothing at all. Everything here runs on the main
 * thread; the looking itself doesn't ([Looker]).
 */
class PictureGate(private val scope: CoroutineScope, private val looker: () -> Looker, private val now: () -> Long = SystemClock::elapsedRealtime, private val pace: LookPace = LookPace(), private val caught: (Clip, ClipCheck) -> Unit = { _, _ -> }, private val takeOut: (Map<String, Why>) -> Unit) {
    /**
     * What is on screen. [open]: the clip that is open, then the ones after it, whether the list still has them or not. [exempt]:
     * descriptions the list was opened for; they do count for [picks], the clips where it ends. [drawn]: false while another screen or
     * the clip view is there instead of the list; [visible] is then what will be there on the way back. [scrolled]: not at its top.
     */
    data class View(val items: List<Clip> = emptyList(), val picks: List<Clip> = emptyList(), val visible: List<String> = emptyList(), val open: List<Clip> = emptyList(), val exempt: Set<String> = emptySet(), val drawn: Boolean = true,
                    val scrolled: Boolean = true)

    private class Mark(first: ClipCheck) {
        var check by mutableStateOf(first)
        /** The [round] it was judged in, and whether its video is needed for that. */
        var round = 0; var film = false
        /** Answers that didn't come, and not to be asked again before then. */
        var vain = 0; var rest = 0L
        /** When it was asked about, how long it has been looked at since, and whether any of that was a while in coming: what is remembered from before says nothing about how fast this is. */
        var asked = 0L; var spent = 0L; var took = false
        /** Nothing against it, and shown as soon as the list has closed up ([sweep]). */
        var opens = false
        /** The descriptions its picture is needed for, worked out once for [of] in a round. */
        var by: List<KindLine>? = null; var of: Clip? = null

        /** To be looked at as if it never had been. What is said of it stays until then. */
        fun anew() { round = 0; film = false; vain = 0; rest = 0; asked = 0; by = null; opens = false }
    }

    /** A clip that is being looked at now, since [from]. */
    private class Work(val film: Boolean, val from: Long) { var job: Job? = null }

    /** Whether there is anything to judge by. */
    var on by mutableStateOf(false)
        private set
    private var lines = emptyList<KindLine>()
    private var shown = emptySet<String>()
    private var round = 0
    private var view = View()
    private val marks = HashMap<String, Mark>()
    private val going = LinkedHashMap<String, Why>()
    /** What to judge by is being worked out anew ([hold]). */
    private var held = false
    private val jobs = HashSet<Job>()
    private val working = LinkedHashMap<String, Work>()
    private var sweep: Job? = null; private var later: Job? = null

    /** How it stands with clip [id]. */
    fun check(id: String): ClipCheck = if (!on) ClipCheck.Fine else marks[id]?.check ?: ClipCheck.Fine
    /** Swiping goes past it. (Not past one that is still being looked at.) */
    fun passed(id: String) = check(id).let { it is ClipCheck.Doubtful || it is ClipCheck.Hidden }
    /** Blurred for what it may be, or is. (Not because it couldn't be looked at.) */
    fun blurred(id: String) = check(id).why?.rule != null
    /** Whether clip [id] was judged by the descriptions as they are now, or shown because you asked for it. */
    internal fun judged(id: String) = id in shown || marks[id]?.round == round

    /** These clips are about to be listed: until they are looked at they aren't shown. Before the list changes, or they would be there for a moment. */
    fun expect(clips: List<Clip>) = expectIds(clips.map { it.id })
    fun expectIds(ids: List<String>) { if (on) for (id in ids) marks.getOrPut(id) { Mark(if (id in shown) ClipCheck.Fine else ClipCheck.Waiting) } }

    /**
     * Judges by [lines] from now on. What is openly on screen stays as it is until its new verdict is there; anything else isn't shown
     * before that, wherever it stands and whatever it was before. A blur goes with the description it is there for. [shown]: clips you
     * want to see whatever they are.
     */
    fun judgeBy(lines: List<KindLine>, shown: Set<String>) {
        held = false
        if (lines.isEmpty()) return stop()
        // Something more to judge by, or something learned.
        val more = lines.any { l -> this.lines.none { it.key == l.key && it.line === l.line } }
        val here = all().mapTo(HashSet()) { it.id }; val open = view.visible.filter { view.drawn && it in here && check(it) == ClipCheck.Fine } + listOfNotNull(view.open.firstOrNull()?.id)
        // (Called wrong or asked for until now, and not any more: it was never looked at by these.)
        val shut = this.shown - shown
        this.lines = lines; this.shown = shown; round++; going.clear()
        for (m in marks.values) {
            m.anew()
            // (The others may have something against it as well: they are asked first.)
            if (m.check.why?.rule?.let { r -> lines.none { it.key == r } } == true) m.check = ClipCheck.Waiting
        }
        for (id in shut) if (id !in open) marks[id]?.let { if (it.check == ClipCheck.Fine) it.check = ClipCheck.Waiting }
        on = true
        if (more) {
            val stays = shown + open
            // (Also what the list doesn't have now, for a tag or a filter: it may come back.)
            for ((id, m) in marks) if (id !in stays && m.check == ClipCheck.Fine) m.check = ClipCheck.Waiting
            for (c in all() + view.open) marks.getOrPut(c.id) { Mark(if (c.id in stays) ClipCheck.Fine else ClipCheck.Waiting) }
        }
        pump()
    }

    /** You want to see this one whatever it is. */
    fun show(id: String) { shown = shown + id; marks[id]?.run { check = ClipCheck.Fine; opens = false }; going -= id }

    /** Not any more: like one that was never looked at. */
    fun unshow(id: String) { shown = shown - id; marks[id]?.run { anew(); check = ClipCheck.Waiting } }

    /** The descriptions have changed and what they are judged by isn't there yet: until [judgeBy] nothing is settled by how they were. */
    fun hold() { held = on }

    fun stop() {
        held = false
        if (on || marks.isNotEmpty()) { reset(); on = false; lines = emptyList() }
    }

    /** Another list: nothing of the last one is waited for. [keep]: clips that stay on screen all the same, in the clip view over it. */
    fun reset(keep: Collection<String> = emptyList()) {
        jobs.toList().forEach { it.cancel() }; jobs.clear(); sweep = null; later = null
        marks.keys.retainAll(keep.toSet()); marks.values.forEach(Mark::anew)
        going.clear(); working.clear(); view = View()
    }

    /** What couldn't be looked at so far has a chance again: the connection is back, or the app is. */
    fun again() { for (m in marks.values) if (m.round != round && m.vain > 0) { m.vain = 0; m.rest = 0 }; pump() }

    /** What is on screen changed. */
    fun look(v: View) { view = v; pump() }

    private fun all() = if (view.picks.isEmpty()) view.items else view.items + view.picks
    /** From the first of [all] in view to the last. (One between them that isn't is about to be: the list was just filled anew.) */
    private fun inView(all: List<Clip>): IntRange { val v = view.visible.toHashSet(); return all.indexOfFirst { it.id in v }..all.indexOfLast { it.id in v } }

    /** (A picture that is in memory is judged at once, which asks for the next one: a round, not a call within a call.) */
    private fun pump() {
        if (!on || held) return
        if (pumping) { more = true; return }
        pumping = true
        try { do { more = false; fill() } while (more) } finally { pumping = false }
    }
    private var pumping = false; private var more = false

    /** Where each clip stands in what is wanted ([Wanted]): the ones on screen first, and of them the ones whose video is needed last. Replaced as a whole: it is read on other threads. */
    @Volatile private var place: Map<String, Int> = emptyMap()
    private fun rank(id: String, film: Boolean): Int = place[id]?.let { if (film) it + BLOCK / 2 else it } ?: Int.MAX_VALUE

    /**
     * Starts what there is room for: the open clip and the next ones, what is on screen, then what comes after it. Of those there to
     * see, the ones that haven't been asked about yet come before those asked in vain. The model takes one picture at a time: while
     * one of them waits, nothing further down is begun, but for a single one when there is nothing else to load.
     */
    private fun fill() {
        val all = all(); val seen = inView(all); val last = seen.last
        val order = LinkedHashMap<String, Clip>()
        for (c in view.open) order[c.id] = c
        if (last >= 0) for (i in seen) order.putIfAbsent(all[i].id, all[i])
        val near = order.size; val again = order.values.filter { c -> (marks[c.id]?.vain ?: 0) > 0 && c !== view.open.firstOrNull() }
        for (c in again) { order -= c.id; order[c.id] = c }
        for (i in last + 1..minOf(last + AHEAD, all.lastIndex)) order.putIfAbsent(all[i].id, all[i])
        // The next screens in the same way, each for itself: one that is ready but for its videos is of no use yet.
        place = HashMap<String, Int>().also { p -> var n = 0; for (id in order.keys) { p[id] = n / maxOf(near, 1) * BLOCK + n; n++ } }
        var first = false
        for ((n, c) in order.values.withIndex()) {
            val m = marks.getOrPut(c.id) { Mark(ClipCheck.Waiting) }
            if (m.round == round || m.vain >= TRIES || now() < m.rest) continue
            if (c.id in working) { if (n < near) first = true; continue }
            val by = judges(c, m)
            if (c.id in shown || by.isEmpty()) { settle(c, m, ClipCheck.Fine); continue }
            // Without a preview there is nothing to look at. (Its site may still say where there is one: then it is.)
            if (c.thumb == null) { if (m.check == ClipCheck.Waiting) m.check = ClipCheck.NotChecked; continue }
            if (m.film && n >= near + FILMS_AHEAD) continue
            if (n < near) first = true
            val most = if (first && n >= near) 1 else if (m.film) FILMS else STILLS
            if (working.values.count { it.film == m.film } < most || n < near && makeWay(order.keys, m.film)) work(c, m, by)
        }
    }

    /** The descriptions that [c]'s picture is needed for. */
    private fun judges(c: Clip, m: Mark): List<KindLine> = m.by?.takeIf { m.of === c } ?: lines.filter { l ->
        !(l.key in view.exempt && view.picks.none { it.id == c.id }) && !l.clears(c) }.also { m.by = it; m.of = c }

    /** What is on screen doesn't wait for a clip that was scrolled past: one that is still being looked at after [PAST_MS] is let go of. Not at once, or a long scroll would ask for hundreds and take none. */
    private fun makeWay(wanted: Set<String>, film: Boolean): Boolean {
        val (id, w) = working.entries.firstOrNull { (id, w) -> w.film == film && id !in wanted } ?: return false
        val left = w.from + PAST_MS - now()
        if (left > 0) { if (later?.isActive != true) later = run { delay(left); later = null; pump() }; return false }
        w.job?.cancel(); working -= id; marks[id]?.asked = 0
        return true
    }

    private fun run(context: CoroutineContext = EmptyCoroutineContext, what: suspend () -> Unit): Job = scope.launch(context) { what() }.also { j -> if (j.isActive) { jobs += j; j.invokeOnCompletion { jobs -= j } } }

    /** Has [c] looked at: its preview, or its video as well where that left a doubt. */
    private fun work(c: Clip, m: Mark, by: List<KindLine>) {
        val w = Work(m.film, now()); working[c.id] = w; val r = round
        if (m.asked == 0L) { m.asked = w.from; m.spent = 0; m.took = false }
        val j = run(Wanted { rank(c.id, w.film) }) {
            val v = looker().picture(c); val film = if (v != null && w.film) looker().moments(c) { KindLine.enough(by, c, v, it) } else null
            currentCoroutineContext().ensureActive()
            working -= c.id; m.spent += now() - w.from
            // (Asked by lines that have changed since: again, from what is in memory.)
            if (v == null || w.film && film == null) inVain(m) else if (r == round && !held) KindLine.judge(by, c, v, film).let { if (it == null && !w.film) m.film = true else {
                if (m.took) pace.clip(m.asked, m.spent)
                m.asked = 0; settle(c, m, it ?: ClipCheck.Fine)
            } }
            pump()
        }
        w.job = j; if (j.isActive) m.took = true
    }

    /** No answer means "not now", never "nothing found": what was plain says so from now on, and it is asked again a little later, a few times. */
    private fun inVain(m: Mark) {
        pace.vain(); m.asked = 0
        if (m.check == ClipCheck.Waiting) m.check = ClipCheck.NotChecked
        if (++m.vain >= TRIES) return
        m.rest = now() + REST_MS
        // (By the same clock it is asked by: the one behind [delay] may be a moment ahead of it.)
        run { do delay(m.rest - now()) while (now() < m.rest); pump() }
    }

    private fun settle(c: Clip, m: Mark, found: ClipCheck) {
        // (Shown by you while it was being looked at.)
        val verdict = if (c.id in shown) ClipCheck.Fine else found
        m.round = round
        if (verdict.why != null) caught(c, verdict)
        if (verdict !is ClipCheck.Hidden || !mayGo(c.id, m)) {
            going -= c.id
            if (verdict is ClipCheck.Hidden) shut(c.id, m, verdict)
            else if (m.check == ClipCheck.Waiting && verdict == ClipCheck.Fine && c.id !in shown && (going.isNotEmpty() || overtook(c.id))) { m.opens = true; sweep() } else m.check = verdict
            return
        }
        going[c.id] = verdict.why; sweep()
    }

    /** Shown now it would move in a moment, or keep one before it in its place that should go: that one is being looked at, and the list closes up without it. */
    private fun overtook(id: String): Boolean { val all = all(); val seen = inView(all); val at = all.indexOfFirst { it.id == id }; return at in seen && (seen.first until at).any { working[all[it].id]?.film == false } }

    private fun sweep() {
        // Several at once: the list closes up now and then instead of at every clip.
        if (sweep?.isActive != true) sweep = run { delay(SWEEP_MS); sweep = null; clear() }
    }

    /** Taken out is what comes after the clips on screen, and what is still a plain tile there with none after it that is shown already. Anything else would move the ones you look at. */
    private fun mayGo(id: String, m: Mark, less: Int = 1): Boolean {
        if (id == view.open.firstOrNull()?.id) return false
        val all = all(); val at = all.indexOfFirst { it.id == id }
        val seen = inView(all)
        if (slides(all, seen, less)) return false
        return at > seen.last || at >= 0 && at in seen && m.check == ClipCheck.Waiting && (at + 1..seen.last).none { check(all[it].id) == ClipCheck.Fine }
    }

    /** At the end of a list nothing comes up from below for what goes: with [less] clips fewer than there are places in view, the ones you look at would slide down. */
    private fun slides(all: List<Clip>, seen: IntRange, less: Int) = view.drawn && view.scrolled && all.size - less <= seen.last && seen.first >= 0 && seen.any { check(all[it].id) == ClipCheck.Fine }

    /** Stays, blurred. Gone from the list and the clip view by itself meanwhile, it wasn't seen: it is looked at when it comes back, and goes then. */
    private fun shut(id: String, m: Mark, how: ClipCheck.Hidden) {
        if (view.open.any { it.id == id } || all().any { it.id == id }) m.check = how else { m.anew(); m.check = ClipCheck.Waiting }
    }

    private fun clear() {
        // (By how the descriptions were: all of it is judged anew in a moment.)
        if (held) return
        val out = LinkedHashMap<String, Why>()
        for ((id, why) in going) { val m = marks[id] ?: continue; if (mayGo(id, m, out.size + 1)) out[id] = why else shut(id, m, ClipCheck.Hidden(why)) }
        going.clear()
        for (m in marks.values) if (m.opens) { m.opens = false; m.check = ClipCheck.Fine }
        // (One that comes back, or stays because its description was switched off just now, is looked at first.)
        for (id in out.keys) marks[id]?.run { anew(); check = ClipCheck.Waiting }
        if (out.isNotEmpty()) takeOut(out)
    }

    companion object {
        /** So many clips after the last one on screen are looked at, and of so many the videos. */
        const val AHEAD = 40
        const val FILMS_AHEAD = 15
        /** So many at once: the pictures come over the network, the model takes them one by one. */
        const val STILLS = 3
        const val FILMS = 3
        /** More than clips are ever wanted at once, for [place]. */
        private const val BLOCK = 10_000
        const val TRIES = 3
        const val REST_MS = 30_000L
        const val SWEEP_MS = 250L
        /** So long a clip that was scrolled past may keep one on screen waiting. */
        const val PAST_MS = 1_000L
    }
}
