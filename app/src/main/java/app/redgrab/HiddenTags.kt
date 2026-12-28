package app.redgrab

import java.io.IOException

/**
 * The tags you never want to see: names you put there yourself, compared as a whole ([Evidence.key]: "Black" doesn't hide
 * "Tori Black"). The same list as the "Blocked tags" of your RedGifs account, kept so in both directions: what was added or taken
 * off on either side since both last held the same is done on the other. Nothing but this list is ever sent there.
 */
object HiddenTags {
    /** A name as it is kept: on one line, no "#" in front. */
    fun clean(name: String): String = name.replace(Regex("\\s+"), " ").trimStart('#', ' ').take(100).trim()

    /** What a name is compared by here: the same for the site's own entry and for what is kept of it, or that would look new, and the entry taken off. */
    private fun key(name: String) = Evidence.key(clean(name))

    /** Each name once, however it is written; what has no name in it is dropped. */
    fun tidy(names: Iterable<String>): List<String> = names.map(::clean).filter { key(it).isNotEmpty() }.distinctBy(::key)

    private fun Iterable<String>.keys(): Set<String> = mapTo(HashSet(), ::key) - ""

    /** Whether two lists hold the same names. */
    fun same(a: List<String>, b: List<String>) = a.keys() == b.keys()

    /**
     * What both sides should hold. [agreed]: what they held when they were last the same; null when they never were: then nothing was
     * taken off anywhere, and both keep everything. In the site's spelling where it has the name; yours first, in your order.
     */
    fun merge(mine: List<String>, theirs: List<String>, agreed: List<String>?): List<String> {
        val here = mine.keys(); val there = theirs.asReversed().associateBy(::key); val both = agreed.orEmpty().keys()
        return tidy(mine.filter { n -> key(n).let { it in there || it !in both } }.map { there[key(it)] ?: it } +
            theirs.filter { n -> key(n).let { it !in here && it !in both } })
    }

    /** The list to send: the site's own entries that stay, as it has them (one with no name in it too), then what is new to it, each written as [spelled] knows the site to. It compares letter by letter. */
    fun forSite(merged: List<String>, theirs: List<String>, spelled: (String) -> String?): List<String> {
        val want = merged.keys(); val there = theirs.keys()
        return theirs.filter { t -> key(t).let { it.isEmpty() || it in want } } + merged.filter { key(it) !in there }.map { spelled(key(it)) ?: it }
    }

    /** [list]: what this phone holds after a round with the site; [agreed]: what the site holds of what both have dealt with; [left]: what it was given and doesn't hold ([Evidence.key]). */
    data class Round(val list: List<String>, val agreed: List<String>, val left: Set<String> = emptySet())

    /** The account had names and all at once has none: that may be your doing, or an answer that isn't right. */
    class Emptied : IOException("RedGifs' list of blocked tags is empty all of a sudden; it is looked at again before that is believed")

    /** Has the account hold [list]. Null when it was taken, else what RedGifs answered. (403 is a refusal like any other: the list was read with this sign-in a moment ago.) */
    private suspend fun refusal(api: RedGifsApi, list: List<String>): Int? =
        try { api.setBlockedTags(list); null } catch (e: HttpException) { e.code } catch (e: AuthException) { if (e.code != 403) throw e; e.code }

    /**
     * One round with the account: always read first, and written only when something differs. What the account holds afterwards is read
     * back: a name the site doesn't take stays yours alone. Where it refuses the whole list, what it holds still counts here; the rest is
     * tried again another time. An account without the list is one that never had any; where there was one before, the site has changed,
     * and nothing is done: it throws then. So it does when all names are gone from there at once ([Emptied]), unless they were already the
     * last time ([emptied]): what goes here, and is written over there, can't be had back.
     */
    suspend fun round(api: RedGifsApi, mine: List<String>, agreed: List<String>?, spelled: (String) -> String?, emptied: Boolean = false): Round {
        val said = api.blockedTags()
        if (said == null && !agreed.isNullOrEmpty()) throw IOException("RedGifs doesn't say which tags are blocked")
        val theirs = said.orEmpty()
        val merged = merge(mine, theirs, agreed)
        if (theirs.isEmpty() && !emptied && merged.size < tidy(mine).size) throw Emptied()
        if (same(merged, theirs)) return Round(merged, theirs)
        val before = theirs.keys()
        var send = forSite(merged, theirs, spelled); var no = refusal(api, send)
        if (no == 400 || no == 422) {
            // One name it doesn't know may be enough for that: once more with those it has.
            val known = forSite(merged.filter { n -> key(n).let { it in before || spelled(it) != null } }, theirs, spelled)
            if (known != send && known != theirs) { send = known; no = refusal(api, send) }
        }
        if (no != null) { AppLog.w("Hidden tags: RedGifs refused the list ($no); they work in the app all the same"); return Round(merged, theirs) }
        // (Taken, and still not said, or not heard: it counts as held. It isn't written a second time without knowing what is there by then, and what you take off next goes there too.)
        val now = try { api.blockedTags() } catch (e: IOException) { AppLog.w("Hidden tags: RedGifs took the list and couldn't be asked for it: ${e.message}"); null } ?: send
        val held = now.keys(); val wanted = merged.keys(); val left = wanted - held
        if (left.isNotEmpty()) AppLog.w("Hidden tags: RedGifs didn't take ${left.size} of ${wanted.size}; they are hidden in the app all the same")
        // What came in there between the two looks is left for the next round: it counts as new then, not as taken off here.
        return Round(merged, now.filter { n -> key(n).let { it in wanted || it in before } }, left)
    }
}
