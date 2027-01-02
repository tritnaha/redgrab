package app.redgrab

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

// "Judge clips" while it is open: which clip is on screen, and what is fetched and looked at ahead of it. What is picked and kept is in Judging.kt.

/** Opens "Judge clips" in place of the list it is opened from; [closeJudging] leads back there. */
fun MainViewModel.openJudging() {
    if (sfw) return
    hidingShown = null
    keepCaught()
    judging = judge.also { it.open() }
}

fun MainViewModel.closeJudging() {
    if (judging == null) return
    judge.close(); judging = null
    keepCaught()
    hidingShown = app.redgrab.ui.Hides.Dislikes
}

/** SFW mode: it closes, and no picture is fetched or looked at any more. */
internal fun MainViewModel.stopJudging() { judge.stop(); judging = null }

/** Where [Judging] has its clips from, and what is known of them. */
interface JudgeFrom {
    /** Page [n] of all that is on RedGifs in [order], before anything is hidden or filtered. */
    suspend fun page(order: OnlineOrder, n: Int): List<Clip>
    /** One clip again; null when RedGifs no longer has it. */
    suspend fun clip(id: String): Clip?
    /** A line for each of [JudgeKind.CHECKED], as the lists judge by it. */
    suspend fun lines(): List<KindLine>
    fun looker(): Looker
    /** The clips in your library: none of them is shown. */
    fun mine(): Set<String>
    /** A hidden tag or the content filter keeps [c] out of the lists. */
    fun hidden(c: Clip): Boolean
    /** What to say of [e]. */
    fun failed(e: Exception): String
    /** What was said of a clip the lists had hidden or blurred, and what was said [before]: see [judgedCaught]. */
    fun said(c: Caught, thumb: String?, kinds: Set<JudgeKind>?, before: Set<JudgeKind>)
}

internal class JudgeClips(private val vm: MainViewModel) : JudgeFrom {
    private val app get() = vm.getApplication<RedGrabApp>()

    override suspend fun page(order: OnlineOrder, n: Int): List<Clip> = withContext(Dispatchers.IO) {
        if (!vm.prefs.signedIn) throw AuthException()
        // As the lists ask for it, and from what they keep of it for a while.
        val d = DiscoverState(feed = Feed.Search(""), order = order); val key = vm.pageCache.key(d.feed, order, n, null, vm.pageSalt(d))
        // (Wanted no more: SFW mode has come on meanwhile and has cleared them, or the page was closed.)
        (vm.pageCache.get(key) ?: vm.fetchPage(d, n).also { ensureActive(); vm.pageCache.put(key, it) }).clips.map(vm.library::resolveNiches)
    }
    override suspend fun clip(id: String): Clip? = withContext(Dispatchers.IO) {
        try { withRedGifs(app) { it.clip(id) }?.let(vm.library::resolveNiches) } catch (e: HttpException) { if (e.code == 404 || e.code == 410) null else throw e }
    }
    override suspend fun lines(): List<KindLine> {
        // Whether or not it is on.
        val rules = JudgeKind.CHECKED.map { k -> Disliked.Kind(DislikeWords.of(k.concept!!)).let { vm.dislikes[it.key] ?: Dislike(it, 0) } }
        // (What you called wrong is left out: how the check does is what this is about.)
        return withContext(Dispatchers.Default) { rules.map { KindLine(it.copy(wrong = emptyList()), vm.learner.line(app, it)!!) } }
    }
    override fun looker() = PictureCheck.of(app)
    override fun mine(): Set<String> = vm.state.value.let { s -> s.clips.mapTo(HashSet()) { it.id }.also { it += s.qualities.keys } }
    override fun hidden(c: Clip) = !vm.allowed(c) || vm.barsNow().let { b -> (c.tags + c.niches + c.nicheIds).any(b::hides) }
    override fun failed(e: Exception): String {
        if (e is VerificationRequiredException) { vm.prefs.pendingVerification = e.subject; vm.verifyNeeded = true }
        if (e !is AuthException) return vm.friendly(e).replace("Sync failed", "Couldn't load")
        vm.needsSignIn = true
        return NO_SIGN_IN
    }
    override fun said(c: Caught, thumb: String?, kinds: Set<JudgeKind>?, before: Set<JudgeKind>) = vm.judgedCaught(c, thumb, kinds, before)
}
/** What is said when it is the sign-in that is missing, and nothing else. */
internal const val NO_SIGN_IN = "Needs the RedGifs sign-in"

/**
 * Shows clips one at a time and takes the answers ([store]). First those the lists had hidden or blurred ([Judgements.open]), with what
 * for, which is ticked from the start: they are asked for by their names, one after the other. Then clips of the site's lists: a few are
 * ready ahead of the one on screen, and the picture check looks at them meanwhile, two at a time, by the same two steps as in the lists; a
 * clip it hasn't got to when it is judged is looked at afterwards. Of the site's lists no more is asked for than is judged. Everything
 * here runs on the main thread; the looking doesn't ([Looker]).
 */
class Judging(private val scope: CoroutineScope, private val store: JudgeStore, private val from: JudgeFrom, private val random: Random = Random.Default, private val now: () -> Long = SystemClock::elapsedRealtime) {
    /** [before]: those that came by chance between the last one and this and have their answer already ([passed]). */
    private class Pick(val clip: Clip, val near: JudgeKind?, val caught: Caught? = null, val before: List<Clip> = emptyList())
    /** What the check made of a clip, and how far it is from the line of each kind. */
    private class Seen(val saw: Saw, val far: Map<JudgeKind, Float>)

    /** The clip on screen. Null: one is on its way, there is none ([error]), or all are judged. */
    var clip by mutableStateOf<Clip?>(null)
        private set
    /** What is ticked for it. */
    var kinds by mutableStateOf(emptySet<JudgeKind>())
        private set
    /** What the lists had made of it, when they had hidden or blurred it. */
    var saw by mutableStateOf<Saw?>(null)
        private set
    /** Why there is no clip. */
    var error by mutableStateOf<String?>(null)
        private set
    /** An answer given before is on screen: its place in the list. Null: a new clip. */
    private var past by mutableStateOf<Int?>(null)

    val judged get() = store.flow
    /** An answer can be given: also to one shown again that can't be loaded any more. */
    val asks get() = clip != null || past != null
    /** Clips the lists had hidden or blurred are what it is about now: one is on screen, or the next one is on its way. */
    var hidden by mutableStateOf(false)
        private set
    /** So many of those are still to be asked about, with the one on screen. */
    var ahead by mutableIntStateOf(0)
        private set
    /** Those RedGifs refuses to give, as long as the page is open: the others come without them. */
    private var refused by mutableStateOf(emptySet<String>())
    /** All are judged, and none of them is shown again. */
    val finished: Boolean get() = past == null && store.flow.value?.let { j -> j.finished && j.open.all { it.clip in refused } } == true
    fun canGoBack(j: Judgements) = (past ?: j.list.size) > 0
    /** The one on screen was skipped before. */
    fun skipped(j: Judgements) = past?.let(j.list::getOrNull)?.let { it.kinds == null } == true

    private var open = false
    private var lines = emptyList<KindLine>()
    /** The next ones in their order; what is there by chance; what is there near the line; and what the latter are picked from. */
    private val next = ArrayList<Pick>(); private val chance = ArrayList<Clip>(); private val near = ArrayList<Pick>(); private val pool = ArrayList<Clip>()
    /**
     * Came by chance, and were asked about as hidden or blurred before. They count with the answer to the next one that came by chance: what
     * is in line and not judged is dropped when the app is closed, and if these had counted by then, there would be too many of them.
     */
    private val passed = ArrayList<Clip>()
    /** All that were in a page of which a quarter was picked by chance: none of them is drawn a second time when the next page has it again. */
    private val drawn = HashSet<String>()
    private val clips = HashMap<String, Clip>(); private val seen = HashMap<String, Seen>()
    private val looking = HashSet<String>(); private val vain = HashMap<String, Int>(); private val rest = HashMap<String, Long>()
    private var jobs = HashSet<Job>()
    private var loading = false; private var fetching = false; private var bringing = false
    /** Pages taken since the last answer, and when the last one came. */
    private var loads = 0; private var cameAt = 0L
    /** Of the [pool], looked at so far. */
    private var looked = 0
    /** Looks in a row that nothing came of, and clips asked for by their names that didn't come: hidden or blurred ones, and ones judged earlier. */
    private var mute = 0; private var missed = 0; private var lost = 0
    /** The check goes by nothing, or doesn't answer: none near the line can be picked for now. */
    private val silent get() = lines.isEmpty() || mute >= SILENT

    fun open() {
        if (open) return
        open = true; refused = emptySet(); renewed = false
        if (old()) forgetClips()
        run {
            withContext(Dispatchers.IO) { store.now() }
            // (Two others may be in line since the last time: after those the lists had hidden or blurred.)
            vain.clear(); if (waiting().isNotEmpty()) { val (c, n) = next.partition { it.caught != null }; next.clear(); next += c; near.addAll(0, n.filter { it.near != null }); chance.addAll(0, n.filter { it.near == null }.flatMap { it.before + it.clip } + passed); passed.clear() }
            lines = try { from.lines() } catch (e: CancellationException) { throw e } catch (e: Exception) { AppLog.e("Judging: the kinds couldn't be read", e); lines }
            again()
        }
    }

    /** The app is back on screen: clips that were fetched long ago make way for new ones, their addresses don't last. */
    fun fresh() { if (open && store.flow.value != null && clip != null && old()) { forgetClips(); again() } }
    private fun old() = now() - cameAt > KEEP_MS

    /** More clips were hidden or blurred by the lists. */
    fun more() { if (open && store.flow.value != null) { if (past == null && clip == null && error == null) show() else pump() } }

    /** What is judged and not looked at yet is still looked at; nothing more is fetched. */
    fun close() { shut(); pump() }

    fun stop() { shut(); forgetClips() }

    private fun shut() { open = false; past = null; kinds = emptySet(); saw = null; clip = null; hidden = false; on = NOTHING; error = null; halt() }
    private fun halt() { jobs.toList().forEach { it.cancel() }; jobs.clear(); looking.clear(); loading = false; fetching = false; bringing = false }
    private fun forgetClips() { next.clear(); chance.clear(); passed.clear(); near.clear(); pool.clear(); clips.clear(); seen.clear(); drawn.clear(); looked = 0 }

    fun toggle(k: JudgeKind) { kinds = if (k in kinds) kinds - k else kinds + k }
    /** What is ticked is the answer: nothing ticked, none of these. */
    fun answer() = give(kinds)
    /** Can't be told, or doesn't load. Another clip takes its place. */
    fun skip() = give(null)

    /** The answer before the one on screen, as it was given. */
    fun back() {
        val l = store.now().list; val p = (past ?: l.size) - 1
        if (p < 0) return
        past = p; error = null; show()
    }

    /** Tries again what didn't come. */
    fun again() { loads = 0; mute = 0; missed = 0; lost = 0; vain.clear(); rest.clear(); error = null; show() }

    /** The sign-in is there again: those that were refused may have been for that. Once, or some that are refused anyway would ask for it for ever. */
    fun signedIn() { if (!renewed) { renewed = true; refused = emptySet() }; again() }
    private var renewed = false

    /** Forgets every answer and begins anew, with the first pages: what was shown may come again. */
    fun forget() { past = null; halt(); forgetClips(); store.clear(); again() }

    private fun give(answer: Set<JudgeKind>?) {
        val p = past
        if (p != null) {
            val was = store.now().list[p]
            store.change { j -> j.copy(list = j.list.mapIndexed { i, it -> if (i == p) it.copy(kinds = answer, asked = JudgeKind.ROUND) else it }) }
            corrected(was, answer)
            past = (p + 1).takeIf { it < store.now().list.size }
        } else {
            val n = next.removeFirstOrNull() ?: return
            if (n.caught != null) { store.change { it.answered(n.caught, told(n.caught, answer)) }; from.said(n.caught, n.clip.thumb, answer, emptySet()) }
            else store.change { it.copy(list = it.list + Judged(n.clip.id, n.near, answer, from.hidden(n.clip), seen[n.clip.id]?.saw)) }
            count(n.before)
        }
        loads = 0; missed = 0; lost = 0; error = null; on = NOTHING
        show()
    }
    /**
     * Another answer about a clip the lists had hidden or blurred; also about one that counts among those by chance by now, where what was
     * said of it still stands ("Skip" is about its place among those alone). What was said of it under the thumbs-down since stays, unless
     * this says something else.
     */
    private fun corrected(was: Judged, answer: Set<JudgeKind>?) {
        val t = store.now().told(was.clip); val same = was.kinds != null && was.kinds == t?.kinds
        if (if (answer != null) answer == t?.kinds else !same || !was.caught) return
        val c = Caught(was.clip, if (was.caught) was.saw!! else t?.saw?.takeIf { same || was.kinds == null } ?: return)
        store.change { j -> told(c, answer)?.let { j.with(it.copy(words = t?.words.orEmpty())) } ?: j.without(c.clip, null) }
        from.said(c, clips[c.clip]?.thumb, answer, t?.kinds.orEmpty())
    }
    private fun told(c: Caught, answer: Set<JudgeKind>?): Told? = answer?.let { Told(c.clip, System.currentTimeMillis(), c.saw.how, c.saw.by!!.letter.toString(), c.saw.by in it, it) }
    /** What [kinds] and [saw] stand for: a place in the list, or the name of a new clip; null as long as that is on its way. */
    private var on: Any? = NOTHING

    /** Puts on screen what belongs there, and gets on with what comes after it. */
    private fun show() {
        val p = past
        // (Once more when nothing came of it: with the number by chance reached by clips answered before, another one may be waiting now.)
        if (p == null) { lineUp(); if (next.isEmpty()) lineUp() }
        val id = if (p == null) next.firstOrNull()?.clip?.id else store.now().list[p].clip
        clip = id?.let(clips::get)
        if (on != (p ?: id)) {
            on = p ?: id; val j = p?.let { store.now().list[it] }
            saw = if (j != null) j.saw.takeIf { j.caught } else next.firstOrNull()?.caught?.saw
            // (What it was taken for is ticked: left so, that was right. Or what was said of it last, here or under the thumbs-down; also of one that was skipped here.)
            kinds = j?.takeIf { it.caught || it.kinds == null }?.let { store.now().told(it.clip) }?.kinds ?: j?.kinds ?: setOfNotNull(saw?.by)
        }
        ahead = waiting().size + next.count { it.caught != null }; hidden = saw != null || p == null && id == null && ahead > 0
        if (clip != null) error = null else if (p != null && id != null) bring(id)
        pump()
    }

    /** A clip judged in an earlier run of the app: only its name was kept. */
    private fun bring(id: String) = run {
        val c = try { from.clip(id) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (isPast(id)) error = from.failed(e); return@run }
        if (c != null) clips[id] = c
        if (isPast(id)) { clip = c; if (c == null) error = "No longer on RedGifs" }
        pump()
    }
    private fun isPast(id: String) = past?.let { store.now().list.getOrNull(it)?.clip } == id

    private fun lineUp() {
        var j = store.now()
        // (Said under the thumbs-down since it was lined up: it isn't asked about again.)
        next.removeAll { n -> n.caught != null && (j.told(n.clip.id) != null || j.list.any { it.clip == n.clip.id }) }
        for (c in waiting()) {
            if (next.size >= AHEAD) return
            next += Pick(clips[c.clip] ?: return, null, c)
            chance.removeAll { it.id == c.clip }; near.removeAll { it.clip.id == c.clip }; pool.removeAll { it.id == c.clip }
        }
        // (With these the number is reached: no other one is judged that they could wait for.)
        fun full() { if (passed.isNotEmpty() && j.left(false) <= byChance()) { count(passed); passed.clear(); j = store.now() } }
        full()
        while (next.size < AHEAD && j.done + byChance() + next.count { it.near != null } < Judgements.ALL) {
            val c = j.left(false) - byChance(); val n = j.left(true) - next.count { it.near != null }
            val some = chance.isNotEmpty() && c > 0
            // Nothing else at hand: out of what the check has seen so far, rather than waiting for it to see more.
            if (!some && near.isEmpty() && wantsNear() > 0 && pool.count { it.id in seen } >= ENOUGH) pickNear(JudgeKind.CHECKED.size)
            next += when {
                near.isNotEmpty() && n > 0 && (!some || JudgePick.near(c, n, random)) -> near.removeAt(0)
                some -> { val o = chance.removeAt(0); val was = j.list.firstOrNull { it.clip == o.id }
                    // It was asked about as hidden or blurred: with that it has its answer. (Skipped then, another takes its place.)
                    if (was != null) { if (was.caught && was.kinds != null) { passed += o; full() }; continue }
                    Pick(o, null, before = passed.toList()).also { passed.clear() } }
                else -> return
            }
        }
    }

    /** So many by chance are in line, or have their answer and are about to count. */
    private fun byChance() = next.sumOf { if (it.near == null && it.caught == null) 1 + it.before.size else 0 } + passed.size
    private fun count(l: List<Clip>) = l.forEach { o -> if (store.now().left(false) > 0) store.change { it.byChance(o.id, from.hidden(o), seen[o.id]?.saw) } }

    // ---- ahead of the clip on screen -------------------------------------------------------------------------------

    /** (What is known already is there at once, which asks for the next one: a round, not a call within a call.) */
    private fun pump() {
        if (pumping) { more = true; return }
        pumping = true
        try { do { more = false; fill() } while (more) } finally { pumping = false }
    }
    private var pumping = false; private var more = false

    private fun fill() {
        // The hidden or blurred ones first, and no list beside them: until the last of them is in line, the others can wait.
        val w = if (open && store.flow.value != null) waiting() else emptyList()
        if (open) ahead = w.size + next.count { it.caught != null }
        if (w.isNotEmpty()) bringCaught(w) else if (open && wantsPage()) load()
        while (looking.size < LOOKS) look(toLook() ?: break)
        // (Not further ahead than they are looked at: closed, no more than these are left, and the lists have the check to themselves.)
        if (open && !fetching && !bringing && lost < TRIES) owed().filter(::tryable).let { l -> if (l.count { it in clips } < LOOKS) l.firstOrNull { it !in clips }?.let(::fetch) }
        // Nothing to show, and nothing on its way that could change that.
        if (open && past == null && clip == null && error == null && !finished && store.flow.value != null && waiting().isEmpty() && !loading && !wantsPage() && (silent || wantsNear() <= 0 || pool.none { tryable(it.id) }))
            error = if (silent && store.now().left(false) <= 0) "The picture check doesn't answer" else "No more clips for now"
    }

    /**
     * Hidden or blurred by the lists, to be asked about, and not in line yet; without those that just don't come. One that came by chance
     * as well is asked about like the others that did, without what it was hidden for, as long as some by chance are still to be judged.
     */
    private fun waiting(): List<Caught> {
        val j = store.now(); if (j.open.isEmpty()) return emptyList()
        val lined = next.mapTo(HashSet()) { it.clip.id }; if (j.left(false) > byChance()) chance.mapTo(lined) { it.id }
        return j.open.filter { c -> c.clip !in lined && c.clip !in refused && (vain[c.clip] ?: 0) < TRIES }
    }

    /** The next ones of them, by their names. */
    private fun bringCaught(all: List<Caught>) {
        if (bringing || missed >= TRIES || all.take(READY).none { it.clip !in clips }) return
        val id = all.first { it.clip !in clips }.clip; bringing = true
        run {
            val c = try { from.clip(id) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                AppLog.w("Judging: ${e.javaClass.simpleName}"); bringing = false; vain[id] = TRIES; missed++
                // (403 is what an old sign-in gets as well: then the lists are refused too, and say so.)
                val own = e is HttpException && e.code != 429 || e is AuthException && e.code == 403; if (own) refused = refused + id
                // (The lists come after the last of them, and say for themselves what is wrong: with all judged there are none to come.)
                if (past != null || clip != null) pump() else if (!own && (e is AuthException || e is VerificationRequiredException) || missed >= TRIES || store.now().finished && !finished && waiting().isEmpty()) error = from.failed(e) else show()
                return@run
            }
            // (Of this one the address is new. What a page brought before is as old as it was.)
            bringing = false; missed = 0; if (clips.isEmpty()) cameAt = now()
            if (c?.thumb == null || JudgePick.young(c)) store.change { it.gone(id) } else clips[id] = c
            if (past == null && clip == null) show() else pump()
        }
    }

    private fun tryable(id: String) = id !in seen && (vain[id] ?: 0) < TRIES
    private fun ready(c: Clip) = tryable(c.id) && c.id !in looking && now() >= (rest[c.id] ?: 0)
    /** Judged, and not looked at yet. (Those by chance: what it makes of the others isn't counted.) */
    private fun owed(): List<String> = store.flow.value?.list.orEmpty().filter { it.near == null && it.kinds != null && it.saw == null }.map { it.clip }

    /**
     * What is looked at next: what is shown soon, and beside it the ones the near ones are picked from as long as none is there (the two
     * sorts would come one after the other); then what else is there, and what was judged before the check had got to it.
     */
    private fun toLook(): Clip? {
        if (lines.isEmpty()) return null
        fun owes() = owed().firstNotNullOfOrNull { id -> clips[id]?.takeIf(::ready) }
        if (!open) return owes()
        val from = if (wantsNear() > 0) pool.firstOrNull(::ready) else null
        val short = near.isEmpty()
        return from?.takeIf { short && pool.none { it.id in looking } } ?: next.firstOrNull { it.caught == null && ready(it.clip) }?.clip ?: from?.takeIf { short } ?: chance.firstOrNull(::ready) ?: owes() ?: from
    }

    private fun wantsNear(): Int = (store.flow.value ?: return 0).left(true) - near.size - next.count { it.near != null }
    private fun wantsPage(): Boolean {
        val j = store.flow.value ?: return false
        if (loading || loads >= PAGES || j.finished) return false
        // Pages come for the ones by chance; once those are all there, for the ones to pick from.
        if (j.left(false) - byChance() > chance.size) return chance.size + next.size < LOW
        return wantsNear() > 0 && near.size + next.size < LOW && !silent && pool.none { tryable(it.id) }
    }

    private fun run(what: suspend () -> Unit) { scope.launch { what() }.let { j -> if (j.isActive) { jobs += j; j.invokeOnCompletion { jobs -= j } } } }

    /** The next page: newest and trending in turn, further down each time. */
    private fun load() {
        loading = true; loads++
        val k = store.now().pages; val order = if (k % 2 == 0) OnlineOrder.New else OnlineOrder.Trending
        run {
            delay(PAUSE_MS)
            val page = try { from.page(order, k / 2 + 1) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // Past the last page: refused, or empty. From the top again; what was judged doesn't come twice.
                if (k > 1 && e is HttpException && e.code in 400..499 && e.code != 429) { loading = false; store.change { it.copy(pages = 0) }; pump(); return@run }
                // (Tried again with the next answer; said only when there is nothing to answer.)
                AppLog.w("Judging: ${e.javaClass.simpleName}"); loading = false; loads = PAGES
                if (past == null && clip == null) error = from.failed(e)
                return@run
            }
            currentCoroutineContext().ensureActive()
            loading = false; cameAt = now()
            store.change { it.copy(pages = if (page.isEmpty()) 0 else k + 1) }
            // (Those the lists had hidden or blurred are in it when it is split: without them the ones by chance would all be clips the check has nothing against.)
            val j = store.now(); val hid = j.list.filter { it.caught }.mapTo(HashSet()) { it.clip }; j.open.mapTo(hid) { it.clip }
            val had = j.list.mapTo(HashSet()) { it.clip }.also { h -> h += clips.keys; h -= hid; h += drawn; h += from.mine() }; for (n in next + near) had += n.clip.id; for (o in chance + pool) had += o.id
            val new = page.filter { it.thumb != null && !it.isImage && it.id !in had && !JudgePick.young(it) }.distinctBy { it.id }
            val (c, others) = if (j.left(false) > chance.size + byChance()) JudgePick.split(new, random) else emptyList<Clip>() to new
            new.forEach { clips[it.id] = it }; chance += c; pool += others.filter { it.id !in hid }; if (c.isNotEmpty()) new.mapTo(drawn) { it.id }
            AppLog.i("Judging: ${page.size} clips came, ${new.size} new, ${c.size} by chance")
            if (past == null && clip == null) show() else pump()
        }
    }

    /** One judged in an earlier run of the app that hasn't been looked at. */
    private fun fetch(id: String) {
        fetching = true
        run {
            delay(AGAIN_MS)
            val c = try { from.clip(id) } catch (e: CancellationException) { throw e } catch (e: Exception) { fetching = false; vain[id] = TRIES; lost++; pump(); return@run }
            fetching = false; lost = 0
            if (c?.thumb != null) clips[id] = c else store.change { it.saw(id, Saw(Saw.How.Gone)) }
            pump()
        }
    }

    private fun look(c: Clip) {
        looking += c.id
        run {
            val s = see(c)
            currentCoroutineContext().ensureActive()
            looking -= c.id
            if (s == null) {
                // No answer means "not now": again a little later, a few times.
                mute++; vain[c.id] = (vain[c.id] ?: 0) + 1; rest[c.id] = now() + REST_MS
                run { delay(REST_MS); pump() }
            } else {
                mute = 0; seen[c.id] = s
                store.change { it.saw(c.id, s.saw) }
                if (pool.any { it.id == c.id } && ++looked % EACH == 0) pickNear(1)
            }
            if (open && past == null && clip == null) show() else pump()
        }
    }

    /** The two steps of the lists ([PictureGate]). */
    private suspend fun see(c: Clip): Seen? {
        val still = from.looker().picture(c) ?: return null
        var film: List<FloatArray>? = null
        val check = KindLine.judge(lines, c, still, null) ?: KindLine.judge(lines, c, still, (from.looker().moments(c) ?: return null).also { film = it }) ?: ClipCheck.Fine
        return Seen(Saw.of(check), JudgeKind.CHECKED.zip(lines).associate { (k, l) -> k to JudgePick.far(l.line.cuts, l.line.score(still), film?.map(l.line::score)) })
    }

    /** So [many] out of all that were looked at and not picked before, for the kinds that have the fewest. */
    private fun pickNear(many: Int) {
        val had = (store.now().list.filter { it.kinds != null }.mapNotNull { it.near } + (next + near).mapNotNull { it.near }).groupingBy { it }.eachCount()
        val picked = JudgePick.nearest(pool.mapNotNull { c -> seen[c.id]?.let { c.id to it.far } }.toMap(), had, minOf(many, wantsNear())).toMap()
        near += picked.map { (id, k) -> Pick(clips.getValue(id), k) }
        pool.removeAll { it.id in picked }
    }

    companion object {
        private val NOTHING = Any()
        /** So many have their place, the one on screen among them: no more, or the first ones of every sitting would all be by chance. And with fewer than so many left another page is asked for. */
        const val AHEAD = 2
        /** So many of those the lists had hidden or blurred are there before they are in line. */
        const val READY = 3
        const val LOW = 8
        const val LOOKS = 2
        /** So many are looked at for each one near the line: about 1,250 for the 250. And of so many at least one is picked. */
        const val EACH = 5
        const val ENOUGH = 20
        /** So many pages at most without an answer. */
        const val PAGES = 4
        const val PAUSE_MS = 250L
        /** Between two that are asked for by their names: after an update with other lines that is every one judged so far. */
        const val AGAIN_MS = 1_500L
        const val TRIES = 3
        /** So many looks in a row without an answer, and it is said. */
        const val SILENT = 6
        const val REST_MS = 30_000L
        const val KEEP_MS = 3_600_000L
    }
}
