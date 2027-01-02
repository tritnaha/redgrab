package app.redgrab

import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// What you don't want to see online: what you disliked, the hidden tags, and what both leave of a list. Only online lists; never what
// is saved. Part of MainViewModel, kept in a file of its own.

/**
 * How it was before the last dislike, or the last "Wrong": what it touched ([before]: null = wasn't there), the tags it hid, the
 * [labels] it took out of the content filter, the clip that was open, whether the clip was [shown] although something was against it,
 * what had been [told] of it, and what was [out] of the list by its picture. [swept]: others that were shown until a kind went on with it.
 */
internal class DislikeUndo(val clip: Clip, val before: Map<String, Dislike?>, val tags: List<String>, val player: PlayerSession?, val shown: Boolean, val out: Map<String, Why>, val labels: List<String> = emptyList(), val told: Told? = null, var swept: Set<String> = emptySet())
private fun MainViewModel.outByPicture() = (endPicks?.out.orEmpty() + discover.out).filterValues { it.kind == Why.Kind.Picture }

/**
 * Hides [clip] and what you said about it: the kinds of clip in [wants], its creator, or only itself; and these [tags], which go to the
 * hidden tags. What is too wide to hide by ([Dislikes.tooWide]) is left out. [labels] are switched off in the content filter. The
 * clip that is open makes way for the next one.
 */
fun MainViewModel.dislike(clip: Clip, wants: List<Want> = emptyList(), creator: Boolean = false, onlyThis: Boolean = false, tags: List<String> = emptyList(), labels: List<String> = emptyList()) {
    val what: List<Disliked> = (wants.filterNot(Dislikes::tooWide).map { Disliked.Kind(it) } +
        listOfNotNull(if (creator) Creators.by(clip)?.let { Disliked.By(it) } else null, if (onlyThis) Disliked.One(clip.id) else null)).distinctBy { it.key }
    val had = prefs.hiddenTags.mapTo(HashSet(), Evidence::key)
    val named = HiddenTags.tidy(tags); val hide = named.filter { Evidence.key(it) !in had }
    if (what.isEmpty() && named.isEmpty()) return
    val now = System.currentTimeMillis()
    val rules = library.dislikes.now()
    val shown = clip.id in shownAnyway
    val off = stillShown(labels)
    dislikeUndo = DislikeUndo(clip, what.associate { it.key to rules[it.key] }, hide, player, shown, outByPicture(), off, library.judged.now().told(clip.id)); val open = shownAnyway
    what.filterIsInstance<Disliked.Kind>().ifEmpty { null }?.let { k -> noteDisliked(clip, k, now) }
    shownAnyway = shownAnyway - clip.id
    library.dislikes.change { all ->
        what.fold(all) { l, w -> l.with((l[w.key]?.switch(true, now) ?: Dislike(w, now)).let { if (w is Disliked.Kind) it.with(Example(clip.id, now, thumb = clip.thumb), wrong = false) else it }) }
    }
    // (One you called wrong by its picture stays that: hidden for its creator or a tag now, it is shown as it is once that is taken back.)
    if (shown && clip.id !in library.dislikes.now().shown) gate.unshow(clip.id)
    takeDislikes(asked = true)
    dislikeUndo?.swept = open - shownAnyway - clip.id
    if (hide.isNotEmpty()) changeHiddenTags { it + hide }
    if (off.isNotEmpty()) filterHere(contentPrefs - off.toSet())
    // Shown until now although it was hidden: that may be all that changes.
    if (shown) refilter(asked = true)
    val names = what.map { if (it is Disliked.By) it.label else it.label.replaceFirstChar(Char::lowercase) } + named.map { "#$it" } + off.map { "label ${ContentPrefs.label(it)}" }
    AppLog.i("Disliked a clip: ${what.count { it is Disliked.Kind }} kind(s), creator ${what.any { it is Disliked.By }}, only this ${what.any { it is Disliked.One }}, ${hide.size} tag(s), ${off.size} label(s)")
    say("Hidden: " + names.joinToString(", "), "Undo", UNDO_SHOWN_MS) { undoDislike() }
}

/** Which of these [labels] the content filter lets through and could hide. (Not when nothing would be left of it.) */
internal fun MainViewModel.stillShown(labels: Collection<String>): List<String> = labels.filter { it in contentPrefs }.takeIf { (contentPrefs - it.toSet()).isNotEmpty() }.orEmpty()

/** Whether there is anything to ask about [clip]: your own lists (a collection, what you saved or upvoted on Reddit) hide nothing, so what is in one stays. */
fun MainViewModel.canDislike(clip: Clip): Boolean = !sfw && !(exempt(discover.feed).all && discover.loaded.any { it.id == clip.id })

/** Takes the last dislike back, once: what it changed of the rules and tags, the clips back in their places, and the clip open again if the clip view still is. */
fun MainViewModel.undoDislike() {
    val u = dislikeUndo ?: return
    dislikeUndo = null; val was = library.dislikes.now()
    library.dislikes.change { all -> u.before.entries.fold(all) { l, (key, d) -> if (d == null) l.without(key) else l.with(l[key]?.without(u.clip.id, was = d) ?: d) } }
    library.judged.change { it.without(u.clip.id, u.told) }
    if (u.shown) { shownAnyway = shownAnyway + u.clip.id; gate.show(u.clip.id) }
    else if (u.clip.id in shownAnyway) { shownAnyway = shownAnyway - u.clip.id; if (u.clip.id !in library.dislikes.now().shown) gate.unshow(u.clip.id) }
    // (Only where it had learned from the clip: what own words hide is the same after "Wrong", which teaches them nothing.)
    library.dislikes.now().let { now -> bringBack(u.before.keys.filterTo(HashSet()) { was[it]?.disliked != now[it]?.disliked }) }
    takeDislikes()
    // (Unless another kind that has them among its clips was switched on meanwhile.)
    (u.swept - library.dislikes.now().clips.keys).let { l -> shownAnyway = shownAnyway + l; l.forEach(gate::show) }
    if (u.tags.isNotEmpty()) u.tags.mapTo(HashSet(), Evidence::key).let { gone -> changeHiddenTags { l -> l.filter { Evidence.key(it) !in gone } } }
    // What was out of the list by its picture is out again, also those of its creator or with its tag: above what is on screen they would come back as blurred tiles. (If that still holds: [refilter] looks.)
    if (u.out.isNotEmpty()) {
        fun back(now: Map<String, Why>) = now + u.out.filterKeys { now[it]?.kind != Why.Kind.Picture }
        discover = discover.whole().let { it.leaving(back(it.out)) }; endPicks = endPicks?.let { it.leaving(back(it.out)) }
    }
    // (A clip that was shown, or is hidden again, may be all that changes.)
    refilter()
    if (u.labels.isNotEmpty()) filterHere(contentPrefs + u.labels)
    val p = u.player
    val now = player
    if (p != null && p.browsed && now?.browsed == true && p.ids.containsAll(now.ids)) player = p.copy(index = p.ids.indexOf(u.clip.id).coerceAtLeast(0)).without(goneNow()) ?: now
}

/**
 * Shows a clip that is blurred, or that was taken out of the list, and leaves it alone while the app is open. That you look at it says
 * nothing of the description it was hidden by: you do ([callWrong]). What you had said of this very clip is taken back.
 */
fun MainViewModel.showAnyway(clip: Clip) {
    // (What the list says first: the picture check doesn't hear of what you disliked yourself.)
    val why = discover.out[clip.id] ?: endPicks?.out?.get(clip.id) ?: gate.check(clip.id).why ?: return
    calledFor(clip)?.let { against = against + (clip.id to it) }
    shownAnyway = shownAnyway + clip.id
    gate.show(clip.id)
    if (why.kind == Why.Kind.Clip) {
        val said = library.dislikes.now().list.any { d -> d.disliked.any { it.clip == clip.id } }
        library.dislikes.change { all -> Dislikes(all.list.filter { (it.what as? Disliked.One)?.clip != clip.id }.map { it.notOf(clip.id) }) }
        // (For "Only this clip" nothing was noted: what stands there was said in "Judge clips".)
        if (said) library.judged.change { j -> if (j.told(clip.id)?.right == false) j else j.without(clip.id, null) }
    }
    takeDislikes()
    refilter()
}

// ---- was it wrong? ----------------------------------------------------------------------------------------------------

/** What the picture check took a clip for, and how sure it was. [out]: it isn't in the list for that; one that was on screen already, or that it wasn't sure of, is blurred there. */
data class Against(val why: Why, val how: Saw.How, val out: Boolean = false)

/** What the picture check has against [clip], or had when you had it shown: what can be called wrong. Null: nothing. */
fun MainViewModel.calledFor(clip: Clip): Against? {
    if (sfw) return null
    fun of(w: Why?, how: Saw.How, out: Boolean = false) = w?.takeIf { it.kind == Why.Kind.Picture && ruleOf(it) != null }?.let { Against(it, how, out) }
    return of(discover.out[clip.id] ?: endPicks?.out?.get(clip.id), Saw.How.Hidden, out = true) ?: gate.check(clip.id).let { c -> of(c.why, if (c is ClipCheck.Hidden) Saw.How.Hidden else Saw.How.Blurred) }
        ?: against[clip.id]?.takeIf { ruleOf(it.why) != null }
}
private fun MainViewModel.ruleOf(w: Why): Dislike? = w.rule?.let { dislikes[it] }?.takeIf { it.what is Disliked.Kind }
internal fun MainViewModel.wantOf(a: Against): Want? = (ruleOf(a.why)?.what as? Disliked.Kind)?.want

/**
 * The picture check was wrong about [clip]: it is none of what it was taken for, but of these [kinds], or what [words] say. The clip is
 * shown from now on; unless it is of another kind you hide, which has it among its clips then. (One that is switched off as well, and
 * hides the clip once it is on.)
 */
fun MainViewModel.callWrong(clip: Clip, kinds: Set<JudgeKind>, words: String) {
    val a = calledFor(clip) ?: return
    val now = System.currentTimeMillis(); val rule = a.why.rule!!
    val of = judgedOf(kinds) - rule; val hides = of.mapNotNull { dislikes[it] }.filter { it.on }
    tell(clip, a, Told(clip.id, now, a.how, Told.by(wantOf(a)!!), false, kinds, words.trim()), of, rule)
    say(if (hides.isEmpty()) "Noted: wrong" else "Hidden: " + hides.joinToString(", ") { it.label.replaceFirstChar(Char::lowercase) }, "Undo", UNDO_SHOWN_MS) { undoDislike() }
}

/** The descriptions that [kinds] stand for: those among your dislikes, and those with a switch of their own, which may be switched on later. */
private fun MainViewModel.judgedOf(kinds: Set<JudgeKind>): Set<String> = kinds.filter { it.concept != null || dislikes[it.key] != null }.mapTo(HashSet()) { it.key }

/** With each of [kinds] that has never been switched on: off. A clip said to be of one is hidden once it is on. (Made and switched at no time: a backup that has it on switches it on.) */
private fun Dislikes.withAll(kinds: Set<String>): Dislikes =
    JudgeKind.CHECKED.filter { it.key in kinds && this[it.key] == null }.fold(this) { l, k -> l.with(Dislike(Disliked.Kind(DislikeWords.of(k.rule)), 0, on = false)) }

/** [t] in place of whatever was said of [clip]: [wrong] is the description that was wrong about it, [of] are those it is one of. */
private fun MainViewModel.tell(clip: Clip, a: Against, t: Told, of: Set<String>, wrong: String) {
    val was = library.dislikes.now(); val rules = was.withAll(of); val id = clip.id; val before = library.judged.now().told(id)
    // (It says of each kind that was offered whether the clip is one, and nothing of a description in your own words that it was disliked for.)
    val not = JudgeKind.entries.mapTo(HashSet()) { it.key }
    val touched = rules.list.filter { d -> d.what is Disliked.Kind && (d.key == wrong || d.key in of || d.key in not && d.disliked.any { it.clip == id }) }
    // (The clip view goes back to it only from where it was open.)
    dislikeUndo = DislikeUndo(clip, touched.associate { it.key to was[it.key] }, emptyList(), player?.takeIf { it.ids.getOrNull(it.index) == id }, id in shownAnyway, outByPicture(), told = before)
    library.judged.change { it.with(t) }
    against = against + (id to a)
    val e = Example(id, t.at, thumb = clip.thumb)
    library.dislikes.change { all -> touched.fold(all.withAll(of)) { l, d -> l[d.key]?.let { l.with(if (d.key == wrong) it.with(e, wrong = true) else if (d.key in of) it.with(e, wrong = false) else it.notOf(id)) } ?: l } }
    // (What else it was disliked for, or "Only this clip", goes on hiding it.)
    if (library.dislikes.now().clips[id] != null) { if (id in shownAnyway) { shownAnyway = shownAnyway - id; gate.unshow(id) } }
    else {
        // (A hidden tag or a filter that keeps it out has nothing to do with its picture.)
        val out = (discover.out[id] ?: endPicks?.out?.get(id))?.kind
        if (out == null || out == Why.Kind.Picture || out == Why.Kind.Clip) shownAnyway = shownAnyway + id
        gate.show(id)
    }
    takeDislikes(asked = true)
    refilter(asked = true)
    AppLog.i("The picture check was wrong about a clip (${t.how?.name?.lowercase()}), which is of ${t.kinds.size} kind(s)" + if (t.words.isEmpty()) "" else ", with words")
}

/**
 * What you said in "Judge clips" of a clip the lists had hidden or blurred, and what comes of it there: called wrong it is shown from
 * now on, unless it is of another kind you hide. Called right, or skipped ([kinds] null), it only takes an earlier "wrong" of it back,
 * and what was ticked [before] and isn't any more: what else you said of it, or that you had it shown, stays.
 */
internal fun MainViewModel.judgedCaught(c: Caught, thumb: String?, kinds: Set<JudgeKind>?, before: Set<JudgeKind> = emptySet()) {
    val by = c.saw.by ?: return; val id = c.clip; val wrong = kinds != null && by !in kinds
    val of = if (wrong) judgedOf(kinds) else emptySet(); val all = JudgeKind.entries.mapTo(HashSet()) { it.key }
    val e = Example(id, System.currentTimeMillis(), thumb = thumb)
    val was = library.dislikes.now(); val again = !wrong && was[by.key]?.wrong?.any { it.clip == id } == true
    val gone = if (wrong || kinds == null) emptySet() else before.filter { it !in kinds }.mapTo(HashSet()) { it.key }
    if (!wrong && !again && gone.none { k -> was[k]?.disliked?.any { it.clip == id } == true }) return
    // (A creator, a hidden tag or a filter that keeps it out has nothing to do with its picture.)
    val out = discover.out[id] ?: endPicks?.out?.get(id)
    // (Right after all: what else you disliked it for since, and have ticked here too, stays.)
    fun stays(d: Dislike) = if (again) d.key != by.key && kinds.orEmpty().any { it.key == d.key } else d.key !in gone
    val now = library.dislikes.change { rules -> rules.withAll(if (wrong) of + by.key else of).let { r -> r.list.filter { it.key in all }.fold(r) { l, d -> l.with(if (!wrong) (if (stays(d)) d else d.forget(id)) else if (d.key == by.key) d.with(e, wrong = true) else if (d.key in of) d.with(e, wrong = false) else d.notOf(id)) } } }
    // (Called wrong it is shown by that, as long as it stands. Another description may have it out of this list.)
    if (wrong && now.clips[id] == null) { if (out?.kind == Why.Kind.Picture && out.rule != by.key) shownAnyway = shownAnyway + id; gate.show(id) }
    else if (wrong || again) { shownAnyway = shownAnyway - id; gate.unshow(id) }
    takeDislikes(); refilter()
}

/** The picture check has something against [clip]: noted, to be asked about in "Judge clips". Several at once: the file is written now and then, not at every clip. */
internal fun MainViewModel.noteCaught(clip: Clip, check: ClipCheck) {
    val c = Caught.of(clip, check) ?: return
    caughtNow.removeAll { it.clip == c.clip }; caughtNow.addFirst(c)
    if (caughtJob?.isActive != true) caughtJob = viewModelScope.launch { delay(CAUGHT_MS); if (judging == null) keepCaught() }
}
/** Writes them down: now and then, when "Judge clips" opens or closes, and when the app is left. (Not while it is open: nothing changes there but by your answers.) */
internal fun MainViewModel.keepCaught() {
    if (caughtNow.isEmpty()) return
    val new = caughtNow.toList(); caughtNow.clear()
    library.judged.change { it.with(new) }
    judging?.more()
}
private const val CAUGHT_MS = 10_000L

/** You disliked [clip] for what it is: whether the picture check had seen that, or had let it through. What you had said of it before holds as well. */
private fun MainViewModel.noteDisliked(clip: Clip, kinds: List<Disliked.Kind>, now: Long) {
    val a = calledFor(clip); val before = library.judged.now().told(clip.id); val (of, words) = Told.split(kinds.map { it.want })
    // (Shown because you said so in an earlier run: what the check had made of it is what was noted then.)
    val how = if (a != null) a.how else before?.how?.takeIf { before.by != null }; val by = if (a != null) Told.by(wantOf(a)!!) else before?.by
    val right = if (by == null) null else if (kinds.any { Told.by(it.want) == by }) true else before?.takeIf { it.by == by }?.right
    val t = Told(clip.id, now, how ?: if (before?.missed == true || letThrough(clip, kinds)) Saw.How.Shown else null, by, right, of + before?.kinds.orEmpty(), Told.join(before?.words, words))
    library.judged.change { it.with(t) }
    // (Hidden by you now, it is asked about as before: it can still be called wrong.)
    if (a != null) against = against + (clip.id to a)
}

/** The picture check looked at [clip] for one of [kinds] and had nothing against it. (Shown because you wanted that, it wasn't looked at.) */
private fun MainViewModel.letThrough(clip: Clip, kinds: List<Disliked.Kind>): Boolean {
    if (!gate.on || !gate.judged(clip.id) || clip.id in shownAnyway || clip.id in dislikes.shown) return false
    val except = if (endPicks?.clips?.any { it.id == clip.id } == true) emptySet() else exempt(discover.feed).kinds
    return kinds.any { k -> dislikes[k.key]?.on == true && k.key !in dislikesWaiting && k.key !in except }
}

/** Switches something disliked off, or on again. Its clips stay. */
fun MainViewModel.switchDislike(key: String, on: Boolean) {
    library.dislikes.change { all -> all[key]?.let { all.with(it.switch(on, System.currentTimeMillis())) } ?: all }
    takeDislikes()
}

/** Switches a kind of clip that is always offered ([DislikeWords.MAIN]) on or off. It needn't have been said of a clip before. */
fun MainViewModel.switchKind(want: Want, on: Boolean) {
    val what = Disliked.Kind(want); val now = System.currentTimeMillis()
    library.dislikes.change { all -> all[what.key]?.let { all.with(it.switch(on, now)) } ?: if (on) all.with(Dislike(what, now)) else all }
    takeDislikes()
}

/** Forgets the clips a description was said of, and those it was wrong about. It stays as it is otherwise: on, or off. */
fun MainViewModel.unlearnDislike(key: String) {
    library.dislikes.change { all -> all[key]?.let { all.with(Dislike(it.what, it.made, it.on, it.switched)) } ?: all }
    bringBack(setOf(key))
    takeDislikes(); refilter()
}

/** What those of the descriptions [all] that learn are against by its picture may only have gone for something they no longer know: back it comes, in every list, and is looked at before it is shown. */
private fun MainViewModel.bringBack(all: Set<String>) {
    val rules = library.dislikes.now(); val keys = all.filterTo(HashSet()) { rules[it]?.learns == true }
    if (keys.isEmpty()) return
    fun rest(out: Map<String, Why>) = out.filterValues { it.rule !in keys || it.kind != Why.Kind.Picture }
    discover = discover.leaving(rest(discover.out)); endPicks = endPicks?.let { it.leaving(rest(it.out)) }
    returnStack = returnStack.map { it.copy(discover = it.discover.leaving(rest(it.discover.out))) }
}

/** Forgets something disliked, with its clips. */
fun MainViewModel.deleteDislike(key: String) {
    library.dislikes.change { it.without(key) }
    takeDislikes()
}

/** Shows again what the list on screen was opened for ([hiddenButOpened]): the tag is taken off the hidden ones, a dislike is switched off. */
fun MainViewModel.showAgain(h: Hiding) { h.tag?.let(::unhideTag); h.rule?.let { switchDislike(it, false) } }

/** What the list on screen shows only because it was opened for it: hidden everywhere else. */
fun MainViewModel.hiddenButOpened(): List<Hiding> = barsNow().openedFor(discover.feed)

/** How it stands with [clip] on its tile in the online list: read while the tile is drawn, it is drawn again when that changes. */
fun MainViewModel.checkOf(clip: Clip): ClipCheck = gate.check(clip.id)

/** The same for the clip that is open. A clip from the Saved side, or opened from what was hidden, is always fine. */
fun MainViewModel.checkOpen(clip: Clip): ClipCheck = if (player?.browsed == true) gate.check(clip.id) else ClipCheck.Fine

/** The clip a step of [delta] leads to in the clip view, past the doubtful ones; null when there is none that way. */
fun MainViewModel.nextInPlayer(delta: Int): Int? = player?.let { p -> p.step(delta, ::passedOver) }

/** Plays one of the clips that were taken out of the list on screen ([DiscoverState.leftOut]); a swipe goes to the next of them. */
fun MainViewModel.openHidden(clip: Clip) {
    val l = discover.leftOut.map { it.clip }
    if (sfw || l.isEmpty()) return
    openOnlinePlayer(l, l.indexOfFirst { it.id == clip.id }.coerceAtLeast(0))
    player = player?.copy(browsed = false, leftOut = true)
}

/** Doubtful, or out of the list since the clip view was opened from it. */
internal fun MainViewModel.passedOver(id: String): Boolean = player?.browsed == true && (gate.passed(id) || id in discover.out || endPicks?.out?.containsKey(id) == true)

// ---- hidden tags --------------------------------------------------------------------------------------------------

fun MainViewModel.hideTag(name: String) = changeHiddenTags { it + name }
fun MainViewModel.unhideTag(name: String) { val k = Evidence.key(name); changeHiddenTags { l -> l.filter { Evidence.key(it) != k } } }
fun MainViewModel.isHiddenTag(name: String): Boolean = Evidence.key(name).let { k -> hiddenTags.any { Evidence.key(it) == k } }

/** From what is stored, not from what is on screen: a restore or RedGifs may have added to it. */
private fun MainViewModel.changeHiddenTags(how: (List<String>) -> List<String>) {
    val was = prefs.hiddenTags
    val next = HiddenTags.tidy(how(was))
    if (next != was) prefs.hiddenTags = next
    takeHiddenTags(asked = true)
    if (next != was) syncHiddenTags(now = true)
}

/** The hidden tags as they are stored take effect. [asked]: see [settlePlayer]. */
internal fun MainViewModel.takeHiddenTags(asked: Boolean = false) {
    val now = prefs.hiddenTags
    if (now == hiddenTags) return
    val keys = now.mapTo(HashSet(), Evidence::key); val back = hiddenTags.any { Evidence.key(it) !in keys }
    val before = nicheFilter()
    hiddenTags = now
    refilter(asked)
    suggest("")
    // What is hidden goes from the lists of names. Is something shown again, they are read anew: at once when open, else when they are opened.
    topics = if (back) emptyList() else topics.filter { !barsNow().hides(it.name) }
    nicheBrowse?.let { b -> nicheBrowse = b.copy(items = b.items.filter { !barsNow().hides(it.name) }, of = if (back || b.of != before) "" else nicheFilter()) }
    if (back && nicheBrowserOpen) loadNiches(reset = true)
}

/**
 * Brings the hidden tags and the "Blocked tags" of your RedGifs account to the same ([HiddenTags.round]). [now]: at once, for a change
 * you made or a new sign-in; otherwise a few times a day. RedGifs refusing, or having changed, leaves the list here as it is.
 */
internal fun MainViewModel.syncHiddenTags(now: Boolean = false) {
    if (sfw || !prefs.signedIn) return
    // What RedGifs doesn't have yet (SFW mode was on, or it refused) isn't left for hours. What it has just not taken is: it would be given the same list over and over.
    val every = if (prefs.hiddenTagsGone == 0L && HiddenTags.same(prefs.hiddenTags.filter { Evidence.key(it) !in tagsLeft }, prefs.hiddenTagsAgreed(tagsAccount()).orEmpty())) TAGS_EVERY_MS else TAGS_AGAIN_MS
    if (!now && System.currentTimeMillis() - prefs.hiddenTagsAt in 0 until every) return
    if (tagsJob?.isActive == true) { tagsAgain = tagsAgain || now; return }
    tagsJob = viewModelScope.launch {
        do {
            tagsAgain = false
            val mine = prefs.hiddenTags
            val account = tagsAccount()
            val gone = prefs.hiddenTagsGone
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    prefs.hiddenTagsAt = System.currentTimeMillis()
                    searchIndex.load()
                    val names = if (mine.isEmpty()) emptyMap() else searchIndex.tags.associate { Evidence.key(it.name) to it.name }
                    withRedGifs(getApplication()) { api ->
                        // What was agreed with one account says nothing about another: names would be taken off there.
                        if (tagsAccount() != account) throw java.io.IOException("another account has signed in")
                        HiddenTags.round(api, mine, prefs.hiddenTagsAgreed(account), names::get, emptied = gone > 0 && System.currentTimeMillis() - gone !in 0 until TAGS_AGAIN_MS)
                    }
                }
            }
            r.onFailure { if (it is CancellationException) throw it; if (it is HiddenTags.Emptied && gone == 0L) prefs.hiddenTagsGone = System.currentTimeMillis(); AppLog.w("Hidden tags: not the same as on RedGifs now (they work in the app): ${it.message}") }
            val round = r.getOrNull() ?: continue
            prefs.hiddenTagsGone = 0; tagsLeft = round.left
            // Another account in the meantime: this was not its list.
            if (tagsAccount() != account) continue
            val since = prefs.hiddenTags
            // Changed here while RedGifs was asked: that is done to the new list as well, and goes there in another round.
            val list = if (since == mine) round.list else HiddenTags.merge(since, round.list, mine).also { tagsAgain = true }
            prefs.keepHiddenTags(list, account, round.agreed)
            if (list != mine) AppLog.i("Hidden tags: ${list.size} after a look at RedGifs' list")
            takeHiddenTags()
        } while (tagsAgain && !sfw && prefs.signedIn)
    }
}

/** Which account it is, as a number that says nothing about it. [Prefs.NO_ACCOUNT]: the sign-in doesn't name one, so signing out forgets what was agreed with it. */
private fun MainViewModel.tagsAccount(): String = prefs.token?.let(Session::accountOf)?.let { a ->
    java.security.MessageDigest.getInstance("SHA-256").digest("tags|$a".toByteArray()).take(8).joinToString("") { "%02x".format(it) } } ?: Prefs.NO_ACCOUNT

/** Whether RedGifs' "Blocked tags" were the same as the hidden tags at the last look; false when it hasn't been asked yet, or something changed here since. */
internal fun MainViewModel.tagsInStep(): Boolean = prefs.hiddenTagsAgreed(tagsAccount())?.let { HiddenTags.same(prefs.hiddenTags, it) } == true

/** RedGifs isn't asked for its "Blocked tags" more often than this, unless something changed here. */
const val TAGS_EVERY_MS = 6 * 3_600_000L
private const val TAGS_AGAIN_MS = 10 * 60_000L

// ---- what it does to the lists on screen ----------------------------------------------------------------------------

/** What is known against clips without looking at them, as things stand. */
internal fun MainViewModel.barsNow(): Bars {
    val of = Triple(hiddenTags, dislikes, shownAnyway)
    return bars?.takeIf { it.first == of }?.second ?: Bars(of.first, of.second, of.third).also { bars = of to it }
}

/** What the list of [f] shows although it is hidden. (Kept: reading a search as a description takes a moment, and this is asked at every scroll.) */
internal fun MainViewModel.exempt(f: Feed): Exempt = exemptFor?.takeIf { it.first == f }?.second ?: Exempt.of(f).also { exemptFor = f to it }

/** Why a list of [source] doesn't show [c]: a filter, or what you hide; null when it does. Its picture isn't looked at here ([PictureGate]). */
internal fun MainViewModel.whyNot(c: Clip, source: OnlineSource, except: Exempt = Exempt.NONE): Why? = when {
    c.id in shownAnyway -> null
    !allowed(c) -> CONTENT
    !SizeFilter.ok(c, minSide) -> SIZE
    !SizeFilter.way(c, onlineVertical, source) -> WAY
    !SizeFilter.kind(c, redGifsPictures) || videosOnly && !SizeFilter.video(c) -> VIDEO
    else -> barsNow().why(c, except)
}
private val CONTENT = Why(Why.Kind.Filter, "Content filter")
private val SIZE = Why(Why.Kind.Filter, "Size")
private val WAY = Why(Why.Kind.Filter, "Orientation")
private val VIDEO = Why(Why.Kind.Filter, "Not a video")

/** What is left out of [clips] (all that a list of [f] loaded): by what is known now, and what the picture check found before ([had]) as long as that still holds. */
private fun MainViewModel.leftOut(clips: List<Clip>, source: OnlineSource, except: Exempt, had: Map<String, Why>): Map<String, Why> {
    val out = HashMap<String, Why>()
    for (c in clips) (whyNot(c, source, except) ?: had[c.id]?.takeIf { it.kind == Why.Kind.Picture && c.id !in shownAnyway && holds(it, c.id, except) })?.let { out[c.id] = it }
    return out
}

/** Whether what the picture check said of a clip still counts: its description is on and wasn't told it was wrong. */
private fun MainViewModel.holds(w: Why, clip: String, except: Exempt = Exempt.NONE): Boolean =
    w.rule !in except.kinds && !except.all && dislikes[w.rule.orEmpty()]?.let { d -> d.on && d.wrong.none { it.clip == clip } } == true

/** [d] by what is hidden and filtered now: what has to go goes, what may come back is back in its place. */
internal fun MainViewModel.filtered(d: DiscoverState): DiscoverState = d.whole().let { w -> w.leaving(leftOut(w.loaded, w.feed.source, exempt(w.feed), w.out)) }

/** After any change of what is hidden: the list on screen, the clips where it ends, and the clip view ([asked]: see [settlePlayer]). Nothing is loaded again. */
internal fun MainViewModel.refilter(asked: Boolean = false) {
    // (What comes back is looked at first, like what is new.)
    if (discover.items.isNotEmpty() || discover.loaded.isNotEmpty()) discover = filtered(discover).also { if (!exempt(it.feed).all) gate.expect(it.items) }
    endPicks?.let { p -> endPicks = p.leaving(leftOut(p.all, OnlineSource.RedGifs, Exempt.NONE, p.out)).also { gate.expect(it.clips) } }
    settlePlayer(asked)
    lookAgain()
}

private fun MainViewModel.goneNow(): Set<String> = discover.out.keys + endPicks?.out?.keys.orEmpty()

/**
 * The clip view follows its list: clips that were taken out go from it. The open one does only when that comes of what you just did
 * ([asked]); then the next one opens. What RedGifs' list or a restore brings doesn't pull it from under you: it goes when you leave it.
 */
internal fun MainViewModel.settlePlayer(asked: Boolean = false) {
    val p = player?.takeIf { it.browsed } ?: return
    player = p.without(if (asked) goneNow() else goneNow() - setOfNotNull(p.ids.getOrNull(p.index)), gate::passed)
}

/** The picture check found these to be of a kind you don't want: they go. */
internal fun MainViewModel.takeOut(found: Map<String, Why>) {
    val d = discover.whole(); val except = exempt(d.feed)
    discover = d.leaving(d.out + found.filter { (id, w) -> id !in shownAnyway && holds(w, id, except) })
    endPicks?.let { p -> endPicks = p.leaving(p.out + found.filter { (id, w) -> id !in shownAnyway && holds(w, id) }) }
    settlePlayer()
    // Nothing left of what was loaded: on to the next page, a few times at most.
    if (discover.items.isEmpty()) loadMoreDiscover(byScroll = true)
}

// ---- the picture check ------------------------------------------------------------------------------------------------

/** The rules as they are stored take effect: at the start of the app, after each change, and after a restore. [asked]: see [settlePlayer]. */
internal fun MainViewModel.takeDislikes(asked: Boolean = false) {
    val now = library.dislikes.flow.value ?: return
    val before = dislikes
    val first = !dislikesRead; dislikesRead = true
    // (A change made on this thread has been heard of by now, from the store: only the clip view is left to do.)
    if (now == before) { if (asked) settlePlayer(true); return }
    dislikes = now
    // On by now, by whatever way: the clips you said are of it go, also those that are shown because something else was wrong about them.
    shownAnyway = shownAnyway - now.kinds.filter { before[it.key]?.on != true }.flatMapTo(HashSet()) { d -> d.disliked.map { it.clip } }
    val learned = now.kinds != before.kinds
    // (Before the list is gone through: what is in memory would be judged at once, by how they were.)
    if (learned) gate.hold()
    refilter(asked)
    // (What was called wrong by one that is off is shown whatever it is: no longer called that, it is looked at by those that are on.)
    if (!learned) { if (gate.on && now.shown != before.shown) relearn(); return }
    // A description that is new, or on again, is what the model is fetched for, also after a failure. When the app starts they all look new: then only if it wasn't removed by hand.
    val app = getApplication<RedGrabApp>(); val model = LookModel.state(app).value
    if (now.kinds.any { k -> before.kinds.none { it.key == k.key } }) {
        if (PictureCheck.forTests == null && if (first) model == LookModel.State.Missing && !LookModel.removed(app) else model == LookModel.State.Missing || model is LookModel.State.Failed) LookModel.start(app)
    }
    fun coming(half: LookHalf) = LookModel.state(app, half).value.let { it == LookModel.State.Waiting || it is LookModel.State.Fetching || it == LookModel.State.Checking }
    // (The app is newer than the file it has: the next one comes while that does its work. With nobody left who wants it the job goes, whatever the state says of it.)
    if (now.kinds.isNotEmpty()) { if (PictureCheck.forTests == null) LookModel.renew(app) }
    else if (!coming(LookHalf.Picture)) viewModelScope.launch { LookModel.stopRenewing(app); if (dislikes.kinds.isNotEmpty()) LookModel.renew(app) }
    // Still on its way for the last one, that is gone or off: it is wanted no more. (Another one meanwhile: then it is after all.) The words half is for own words alone.
    fun own() = dislikes.kinds.any { (it.what as Disliked.Kind).want.concept == null }
    if (now.kinds.isEmpty() && coming(LookHalf.Picture)) viewModelScope.launch { LookModel.remove(app, byHand = false); if (dislikes.kinds.isNotEmpty()) LookModel.start(app) }
    else if (!own() && coming(LookHalf.Words)) viewModelScope.launch { LookModel.remove(app, listOf(LookHalf.Words), byHand = false); if (own()) LookModel.wordsWanted(app) }
    relearn()
}

/** Works out what each description is judged by, with what own words have learned, and has the list on screen judged by that. Without descriptions it all stops. */
internal fun MainViewModel.relearn() {
    learnJob?.cancel()
    val kinds = dislikes.kinds
    if (kinds.isEmpty()) {
        gate.stop(); dislikesWaiting = emptySet()
        modelJob?.cancel(); modelJob = null; viewJob?.cancel(); viewJob = null
        return
    }
    val app = getApplication<RedGrabApp>()
    // The model has come, or was removed: that changes what can be judged.
    if (modelJob == null) modelJob = viewModelScope.launch {
        combine(LookModel.state(app), LookModel.state(app, LookHalf.Words)) { a, b -> (a == LookModel.State.Ready) to (b == LookModel.State.Ready) }.distinctUntilChanged().drop(1).collect { relearn() }
    }
    gate.hold()
    // (Whoever waits for the one before waits for this one: see [untilLearnt].)
    val done = Job(); learnt = done
    learnJob = viewModelScope.launch {
        if (!withContext(Dispatchers.IO) { PictureCheck.ready(app) }) { gate.stop(); dislikesWaiting = kinds.mapTo(HashSet()) { it.key }; return@launch }
        // (What is said of its verdicts is read before the first can be: not on the main thread.)
        withContext(Dispatchers.IO) { library.judged.now() }
        val lines = withContext(Dispatchers.Default) { runCatching { kinds.mapNotNull { d -> learner.line(app, d)?.let { KindLine(d, it) } } }.onFailure { AppLog.e("The descriptions couldn't be read", it) }.getOrDefault(emptyList()) }
        // (Behind what is being done right now: when both of these are quick, that goes on without a break, and the clip view would still be at the clip that was just disliked.)
        withContext(Dispatchers.Main) {}
        dislikesWaiting = kinds.mapTo(HashSet()) { it.key } - lines.mapTo(HashSet()) { it.key }
        // (It has to know what of the list is there to see right now: the rest isn't shown before it was looked at.)
        gate.look(onScreen())
        gate.judgeBy(lines, shownAnyway + dislikes.shown)
        done.complete()
        if (viewJob == null && lines.isNotEmpty()) viewJob = viewModelScope.launch {
            // What couldn't be looked at has another chance when the connection is back, or the app.
            launch { snapshotFlow { offline }.combine(RedGrabApp.front) { off, front -> front && !off }.distinctUntilChanged().drop(1).collect { if (it) gate.again() } }
            snapshotFlow { onScreen() }.collect { gate.look(it) }
        }
        lookAgain()
        lookUp(kinds)
        // Own words without an answer although all is there: once more in a while.
        if (dislikesWaiting.isNotEmpty() && (PictureCheck.forTests != null || LookModel.state(app, LookHalf.Words).value == LookModel.State.Ready)) { delay(SENTENCES_AGAIN_MS); relearn() }
    }.also { it.invokeOnCompletion { done.complete() } }
}
private const val SENTENCES_AGAIN_MS = 60_000L

/** Waits until it is worked out what pictures are judged by, which takes a moment when the app starts: a list that came before that would be there to see, not looked at. */
internal suspend fun MainViewModel.untilLearnt() { while (true) { val l = learnt ?: return; l.join(); if (l === learnt) return } }

/** The descriptions the list on screen would be judged by, if the picture check were there; none in your own lists. */
internal fun MainViewModel.wantedHere(): List<Dislike> = exempt(discover.feed).let { e -> if (sfw || e.all) emptyList() else dislikes.kinds.filter { it.key !in e.kinds } }

/** Asks the model for what the descriptions still lack: what it makes of own words, and of the pictures of clips they learn from. Kept with the rules, so each is asked once. */
private suspend fun MainViewModel.lookUp(kinds: List<Dislike>) {
    val looker = PictureCheck.of(getApplication())
    val said = HashMap<String, String>(); val seen = HashMap<String, String>()
    for (d in kinds) {
        if (d.said == null && d.key in dislikesWaiting) {
            val v = learner.sentences(d).map { looker.sentence(it) ?: return@map null }
            if (v.isNotEmpty() && v.none { it == null }) said[d.key] = Vec.whole(v.filterNotNull())
        }
        // (Only own words learn. In SFW mode no picture is fetched; they are asked for when it goes off.)
        if (d.learns) for (e in d.disliked.take(Dislikes.LEARN)) if (!sfw && e.v == null && e.thumb != null && e.clip !in seen)
            looker.picture(Clip(id = e.clip, hd = null, sd = null, thumb = e.thumb, duration = 0.0, width = 0, height = 0, hasAudio = false, user = "", created = 0, sources = emptySet()))?.let(Vec::small)?.let { seen[e.clip] = it }
    }
    if (said.isEmpty() && seen.isEmpty()) return
    fun full(l: List<Example>) = l.map { e -> if (e.v == null) seen[e.clip]?.let { e.copy(v = it) } ?: e else e }
    library.dislikes.change { all -> Dislikes(all.list.map { d -> if (d.learns) d.copy(said = d.said ?: said[d.key], disliked = Dislikes.kept(full(d.disliked))) else d }) }
    takeDislikes()
}

/** What the picture check goes by: the list, what of it is in view, and the clip that is open with the next few. */
private fun MainViewModel.onScreen(): PictureGate.View {
    val d = discover; val except = exempt(d.feed)
    val picks = endPicks?.takeIf { it.of == endKey(d) }?.clips.orEmpty()
    // (Also when the list has lost them meanwhile, or is another one by now: a clip that is open is still to be looked at.)
    fun clip(p: PlayerSession, id: String): Clip? = p.online[id] ?: d.loaded.firstOrNull { it.id == id } ?: picks.firstOrNull { it.id == id } ?: state.value.clips.firstOrNull { it.id == id }
    val open = player?.takeIf { it.browsed }?.let { p -> p.ids.subList(p.index.coerceIn(0, p.ids.size), minOf(p.index + 6, p.ids.size)).mapNotNull { clip(p, it) } }.orEmpty()
    return PictureGate.View(if (except.all) emptyList() else d.items, picks, onlineGrid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String },
        if (except.all) open.filter { c -> picks.any { it.id == c.id } } else open, except.kinds, drawn = onlineShown && player == null, scrolled = onlineGrid.canScrollBackward)
}

internal fun MainViewModel.lookAgain() { if (gate.on) gate.look(onScreen()) }

/** The line a description is judged by: the one trained for its kind; for own words worked out from them and the clips disliked for them, and kept until one of these changes. */
internal class Learner {
    private val lines = HashMap<String, Pair<Dislike, LookLine>>()
    @Volatile private var heads: LookHeads? = null
    private fun heads(app: RedGrabApp): LookHeads = heads ?: synchronized(this) { heads ?: LookHeads.read(app.assets.open(LookHeads.NUMBERS).use { it.readBytes() }, app.assets.open(LookHeads.ABOUT).use { it.reader().readText() }).also { heads = it } }

    /** Null as long as own words weren't put to the model. */
    @Synchronized fun line(app: RedGrabApp, d: Dislike): LookLine? {
        val h = heads(app)
        (d.what as Disliked.Kind).want.concept?.let(h::trained)?.let { return it }
        lines[d.key]?.let { (of, line) -> if (of.disliked == d.disliked && of.said == d.said) return line }
        val start = d.said?.let { Vec.whole(it, h.size) }?.let(h::described) ?: return null
        return h.learned(start, d.disliked.take(Dislikes.LEARN).mapNotNull { it.v?.let(Vec::small) }).also { lines[d.key] = d to it }
    }

    /** What the model is asked about for own words. */
    fun sentences(d: Dislike): List<String> = heads?.sentences((d.what as Disliked.Kind).want.text).orEmpty()
}
