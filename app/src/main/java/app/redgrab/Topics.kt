package app.redgrab

/**
 * A category as the app lists it across sites: one entry for what the sites call the same thing.
 * [redGifs] = the RedGifs tag to ask for, [sexCom] = the sex.com category to search for; null =
 * that site has no such category. Other sites are searched for [name].
 */
data class Topic(val name: String, val redGifs: String?, val sexCom: String?, val count: Long) {
    val sites: List<OnlineSource> get() = listOfNotNull(OnlineSource.RedGifs.takeIf { redGifs != null }, OnlineSource.SexCom.takeIf { sexCom != null })
}

/**
 * One category list out of several sites' own lists, the way shared vocabularies are usually kept:
 * every category has one name it is listed under, each site keeps its own word for it, and two
 * words count as the same category only when their [key] is equal or a reviewed entry in [ALIASES]
 * says so. Nothing is merged because it merely looks alike: a wrong merge hides a category, a
 * missed one only lists it twice.
 */
object Topics {
    private val AGE_MARK = Regex("\\s*\\+\\s*18\\b")
    private val NOT_WORD = Regex("[^a-z0-9]+")

    /** A category's name as the site shows it, without an age mark ("Teen +18" → "Teen"). */
    fun clean(name: String): String = name.replace(AGE_MARK, "").trim()

    /**
     * What two spellings of one name share: lower case, "&" read as "and", an age mark dropped,
     * punctuation and spaces gone ("Group Sex" = "Groupsex", "Step-Mom" = "Step Mom"), and a plural
     * "s" at the end of a word dropped ("Toys" = "Toy").
     */
    fun key(name: String): String = clean(name).lowercase().replace("&", " and ").split(NOT_WORD).filter { it.isNotEmpty() }
        .joinToString("") { w -> if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss")) w.dropLast(1) else w }

    /**
     * Words that mean the same category although their spelling differs: the word → the one it is
     * listed under. Each pair was checked against the sites' own lists (RedGifs' tags and sex.com's
     * categories, 2026-11). Left apart on purpose: words that only overlap (Orgasm / Female Orgasm,
     * Muscles / Muscular Men, Trans / Transgender), since asking a site for the wider one returns other clips.
     */
    val ALIASES: Map<String, String> = listOf(
        "Masturbation" to "Masturbating", "Rough Sex" to "Rough", "Public Nudity" to "Public", "Pussy Lick" to "Pussy Licking",
        "Titty Fucking" to "Titty Fuck", "Tit Fuck" to "Titty Fuck", "Titfuck" to "Titty Fuck", "Feet Fetish" to "Foot Fetish",
        "Euro" to "European", "Beauty" to "Beautiful", "Old And Young" to "Age Gap", "Toy" to "Sex Toy",
    ).associate { (from, to) -> key(from) to key(to) }

    /** The key a name is listed under. */
    fun canon(name: String): String = key(name).let { ALIASES[it] ?: it }

    /**
     * One list from RedGifs' tags ([redGifs], with their clip counts) and sex.com's categories
     * ([sexCom]). Every sex.com category is in it, joined with the RedGifs tag of the same meaning
     * where there is one; then RedGifs' most used tags that sex.com doesn't have, up to [extra] of
     * them. Most used first; categories only sex.com has come last, A to Z.
     */
    fun merge(redGifs: List<Known>, sexCom: List<SexCategory>, extra: Int = 300): List<Topic> {
        // Several RedGifs tags can share a key ("Teen", "Teens"): the most used one is asked for.
        val rg = HashMap<String, Known>()
        for (t in redGifs) { val k = canon(t.name); val old = rg[k]; if (old == null || t.count > old.count) rg[k] = t }
        val out = LinkedHashMap<String, Topic>()
        for (c in sexCom) {
            val k = canon(c.name)
            if (k.isEmpty() || k in out) continue
            val t = rg[k]
            out[k] = Topic(t?.name ?: clean(c.name), t?.name, clean(c.name), t?.count ?: 0)
        }
        rg.entries.filter { it.key !in out }.sortedByDescending { it.value.count }.take(extra)
            .forEach { (k, t) -> out[k] = Topic(t.name, t.name, null, t.count) }
        return out.values.sortedWith(compareByDescending<Topic> { it.count }.thenBy { it.name.lowercase() })
    }

    /** The feed a category opens on [source]. */
    fun feed(topic: Topic, source: OnlineSource): Feed = when (source) {
        OnlineSource.RedGifs -> topic.redGifs?.let { Feed.Tags(listOf(it)) } ?: Feed.Search(topic.name)
        OnlineSource.SexCom -> Feed.SexSearch(topic.sexCom ?: topic.name)
        else -> Feed.fromQuery(source, topic.name)
    }
}
