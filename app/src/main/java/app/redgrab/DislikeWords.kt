package app.redgrab

import java.text.Normalizer
import kotlin.math.abs

/**
 * One kind of thing you don't want to see. [concept] = a kind the picture check was taught (its names are in
 * [DislikeWords]); null = your own words, compared with the picture as a sentence. [text] = how it is written, lower
 * case: the same for a concept however it was typed.
 */
data class Want(val concept: String?, val text: String)

/**
 * Reads what was typed under "What don't you want to see?". Word lists and a handful of rules, no model: what was
 * understood is shown as chips before anything is hidden, so a wrong reading can be seen and taken off. A known kind is
 * only read when every word in that part is accounted for: "men in uniform with women" is not "men", "black dress" not "black".
 */
object DislikeWords {
    const val BLACK_MAN = "black man"
    const val BLACK_WOMAN = "black woman"
    const val INTERRACIAL = "interracial"
    /** Men having sex with men, or a man on his own. Never a clip with a woman in it. */
    const val MEN_ONLY = "men only"
    const val PEGGING = "pegging"
    /** A woman in charge of a man. Not a woman who is the one below. */
    const val FEMDOM = "femdom"
    const val CUCKOLD = "cuckold"
    /** Drawn or made on a computer. */
    const val DRAWN = "cartoon"

    private val WRITTEN = linkedMapOf(BLACK_MAN to "black men", BLACK_WOMAN to "black women", INTERRACIAL to INTERRACIAL, MEN_ONLY to MEN_ONLY,
        PEGGING to PEGGING, FEMDOM to "women in charge", CUCKOLD to CUCKOLD, DRAWN to "drawn or animated")

    fun of(concept: String) = Want(concept, WRITTEN[concept] ?: concept)

    /** The ones offered by name, each with its switch. */
    val MAIN: List<Want> = WRITTEN.keys.map(::of)

    /** RedGifs' own tags for kinds a picture shows only now and then: offered beside them, as hidden tags like any other. */
    val TAGS: Map<String, List<String>> = mapOf(PEGGING to listOf("Pegging"), FEMDOM to listOf("Femdom", "Dominatrix", "Mistress", "Ballbusting"), CUCKOLD to listOf("Cuckold"))

    /** The labels of the content filter that stand for just a kind: [ContentPrefs]. */
    val LABELS: Map<String, String> = mapOf(MEN_ONLY to "gay", "trans" to "trans", DRAWN to "animated")

    /** For a chip: "Black men", "Men only", "Women with glasses". */
    fun label(w: Want): String = w.text.replaceFirstChar { it.uppercase() }

    // ---- What single words are. A word can be several things ("blondes" are white and women). ----

    private const val BLACK = 1
    /** Another race than black; [WHITE] = white in particular. */
    private const val OTHER = 1 shl 1
    private const val WHITE = 1 shl 2
    private const val MAN = 1 shl 3
    private const val WOMAN = 1 shl 4
    private const val PEOPLE = 1 shl 5
    private const val COUPLE = 1 shl 6
    private const val COCK = 1 shl 7
    /** A man, but only said of one beside "black" or "gay" ("black bulls"): alone it isn't "men". */
    private const val HIS_ROLE = 1 shl 8
    /** A woman beside "black" ("black booty"); beside "men" it is theirs. */
    private const val BEHIND = 1 shl 9
    private const val GAY = 1 shl 10
    private const val MIXED = 1 shl 11
    private const val NO_WOMAN = 1 shl 12
    private const val ALONE = 1 shl 13
    private const val ACT = 1 shl 14
    /** Acts that mostly mean a woman is there: they don't go with plain "men" ("men getting blowjobs"). */
    private const val HER_ACT = 1 shl 15
    /** What comes after it is somebody else ("black men with women"). */
    private const val LINK = 1 shl 16
    /** Looks that hardly narrow "black" or "gay", but do narrow plain "men". */
    private const val LOOKS = 1 shl 17
    private const val SKIP = 1 shl 18
    private const val SKIN = 1 shl 19
    private const val MEN = MAN or HIS_ROLE

    /** Says nothing by itself; at the start and end it is also taken off your own words ("I don't like ... please"). */
    private const val EDGE = "i im ive id we me my mine you your u a an the any all some every no not dont do does did didnt doesnt cant cannot couldnt wont shouldnt want wants wanted wanting wanna " +
        "like likes liked to see seeing seen sees watch watching watched look looking looks at hate hates hated hating dislike dislikes disliked disliking into interested fan of please pls plz " +
        "thanks thank sorry stop showing show shown shows hide hides hidden hiding block blocked remove removed skip avoid filter get gets getting rid less fewer never ever again anymore stuff content " +
        "contents thing things kind kinds type types sort sorts clip clips video videos vid vids gif gifs post posts scene scenes porn porno movie movies film films more picture pictures pics pic " +
        "images image photo photos with where when that thats which who whos whom contain contains containing contained feature features featuring featured include includes including involving involve involves " +
        "have has having had there theres here is are was were be been being isnt arent wasnt werent aint it its this these those they them their theyre in so much many too lots lot really very such similar etc " +
        "general also as well for from about anything everything something nothing someone somebody anyone anybody everyone would could should can will if than then because cuz coz since enjoy enjoying personally honestly " +
        "simply especially particularly mostly mainly usually basically actually literally find finding think thinking feed app online way ones one eg ie why how what hi hey hello am rather wish wishes prefer attracted care cares need needs needed another " +
        "either neither exclude excludes excluding excluded ban bans banned banning delete deletes deleted deleting recommend recommended recommending suggest suggested suggesting " +
        "tag tags hashtag hashtags whatever enough whole know thx ty ugh yikes meh yuck ew eww"
    private val EDGES = EDGE.split(' ').toSet()

    private val KINDS: Map<String, Int> = HashMap<String, Int>().apply {
        fun put(kind: Int, words: String) = words.split(' ').forEach { this[it] = (this[it] ?: 0) or kind }
        put(BLACK, "black blacks african africans ebony ebonies eboni melanated")
        put(OTHER, "asian asians latin latino latinos hispanic arab arabs indian")
        put(OTHER or WHITE, "white whites caucasian caucasians pale")
        put(OTHER or WHITE or WOMAN, "blonde blondes blond blonds redhead redheads brunette brunettes pawg pawgs")
        put(OTHER or WOMAN, "latina latinas")
        put(MAN, "man men mans mens guy guys dude dudes male males bro bros fella fellas lad lads bloke blokes gent gents gentleman gentlemen boy boys boi bois he hes him")
        put(HIS_ROLE, "husband husbands hubby boyfriend boyfriends bf bull bulls stud studs daddy daddies thug thugs brother brothers brotha brothas hunk hunks jock jocks bear bears")
        put(COCK, "cock cocks dick dicks penis penises dong dongs schlong schlongs")
        put(WOMAN, "woman women womans womens girl girls lady ladies female females chick chicks gal gals babe babes milf milfs mom moms mum mums mama mamas wife wives girlfriend girlfriends gf " +
            "slut sluts whore whores bitch bitches hoe hoes queen queens goddess goddesses princess actress actresses lesbian lesbians sista sistas she shes her hers " +
            "pussy pussies vagina vaginas tits titties boobs breasts")
        put(BEHIND, "ass asses booty booties butt butts bum bums")
        put(PEOPLE, "people peoples person persons ppl peeps folk folks human humans individual individuals performer performers actor actors model models pornstar pornstars")
        put(PEOPLE or SKIN, "skin skinned body bodies")
        put(COUPLE, "couple couples pair pairs relationship relationships")
        put(GAY, "gay gays gayness homo homos homosexual homosexuals homosexuality homoerotic queer queers twink twinks twunk twunks mm mmm m4m mlm msm mxm yaoi gayporn gaysex")
        put(MIXED, "interracial")
        put(NO_WOMAN, "nowoman")
        put(ALONE, "only just solo solos alone single lone lonely exclusively solely himself themselves themself own one two three both several multiple bunch group groups")
        put(ACT, "sex sexual fuck fucks fucking fucked masturbate masturbates masturbating masturbation jerk jerks jerked jerking jerkoff jack jacks jacking wank wanks wanked wanking stroke strokes stroked stroking cums cumming kiss kisses kissing " +
            "touch touches touching play plays playing pleasuring suck sucks sucking blowing bang bangs banging screwing humping grinding anal oral bareback love loving lover lovers making action actions act acts " +
            "activity activities intercourse together posing flexing each other")
        put(HER_ACT, "creampie creampies blowjob blowjobs bj bjs deepthroat cum cumshot cumshots facial facials gangbang gangbangs threesome threesomes orgy orgies cuckold cuckolds cuckolding hardcore breeding worship worshipping taking riding")
        put(LINK, "with on by x vs versus fucking taking riding sucking banging for inside")
        put(LOOKS, "big bigger huge large massive giant monster hung long thick ugly young muscular muscly buff ripped unattractive")
        put(SKIP, EDGE)
        put(SKIP, "his out off up turn turns turned turning gross grosses disgusting disgusts nasty annoying annoys boring bad worst awful terrible horrible sick tired fed stand tolerate bothers bother interest interests " +
            "ruin ruins ruined unwanted everywhere always constantly keep keeps coming lately shit crap bullshit without naked nude nudes nudity hot sexy horny random real doing done ok okay fine good nice sight cup tea visible present allowed related make makes taste preference time others co age ages gender keyword keywords category")
    }

    // ---- Spellings, put right before anything else is looked at. ----

    private const val WOMEN = "(?:wom[ae]ns?|girls?|females?|lady|ladies|chicks?)"

    private const val PERSON = "(?:m[ae]n|guys?|dudes?|males?|couples?|people|$WOMEN)"
    private const val IS = "(?:(?:is|are|was|can be|to be|is to be) )?"
    private const val SEEN = "(?:visible|present|involved|around|anywhere|seen|shown)"

    private val SPELT: List<Pair<Regex, String>> = listOf(
        """(?<=\w)\.(?:com|net|org|tv)\b|\be\.g\.?|\bi\.e\.?""" to " ", """\s[-–—]+\s|^\s*[-–—*•]+|\n\s*[-–—*•]+""" to "\n", """(?<=^|\s)\d{1,2}[.)](?=\s)""" to "\n",
        // "Male(s)", "#BBC #Black": one word, and a list.
        """(?<=[a-z])\((e?s|[aeo])\)""" to "$1", """(?<=\S)\s+#(?=\S)""" to ", ", """\bb ?[/&] ?w\b""" to "black and white",
        """[-_()\[\]"“”„«»*#~<>]""" to " ", """\b(?:cbt\s+)?cock\s*(?:and|&|n)\s*balls?\s+torture\b(?:\s+cbt\b)?""" to "cbt", """\bw/o\b""" to "without", """\bw/""" to "with ", """\bwith (?:or|and|/) ?without\b""" to "with",
        """\b(do|does|did|is|are|was|were|could|would|should|ca|wo)(?:n | )?not\b""" to "$1nt", """\bcan ?not\b""" to "cant", """\b(?:i ?a?m|as) (?:totally |very |just )?(?:a )?(?:straight|hetero)(?: (?:man|guy|dude|male))?\b""" to " , ",
        """\bmore than (?:one|two|1|2)\b""" to "several", """\b(?:can|could|would) (?:do|live|be fine) without\b""" to " ", """\bmake ?up\b""" to "makeup",
        // "Only straight" is said of what may stay: without the gay part.
        """\b(?:only|just) straight(?: (?:sex|porn|content|stuff|clips|videos))?\b(?! \w+ing\b| $PERSON\b)|\bstraight (?:(?:sex|porn|content|stuff|clips|videos) )?only\b""" to "gay", """\b(?:isnt|arent) white\b""" to "nonwhite",
        """\b(?:blk|blak|blakc|blck|balck|blac|blacc|blackk|bkack|lback|blsck)\b""" to "black", """\b(?:gey|ga+y+)\b""" to "gay", """\b(?:guyz|gyus|guus|gusy)\b""" to "guys",
        """\b(?:menn|menz|manz|mne|mrn|mwn|meb|nen)\b""" to "men", """\b(?:wmen|womn)\b""" to "women", """\b(?:gurls?|grils?|gilrs|girsl)\b""" to "girls",
        """\b(black|white|ebony|solo|gay|male|men)(m[ae]ns?|wom[ae]ns?|girls?|guys?|dudes?|males?|females?|cocks?|dicks?|people|couples?|only|solo)\b""" to "$1 $2", """\bgay(stuff|shit)\b""" to "gay $1", """\bbig ?black ?(cocks?|dicks?)\b""" to "black $1",
        """\b(cock|dick) ?(pics?)\b""" to "$1 $2",
        // Shorthand of the sites.
        """\b(?:bm|wm|bf|bw)\s*[/x+&]?\s*(?:wf|ww|bf|bw|wm|bm)\b|\bir\b(?! (?:cam|camera|light)\b)|\bbnwo\b|\bqos\b|\bqueens? of spades\b|\bsnow ?bunn(?:y|ies)\b""" to "interracial",
        """\bm\s*[/+&]\s*m(?:\s*[/+&]\s*m)?\b""" to "mm", """\bm\s*/\s*f\b""" to "mf", """\bf\s*/\s*m\b""" to "fm",
        """\bbbc(sluts?|whores?|worship|lovers?|queens?)\b""" to "black cock $1", """\bbbcs?\b""" to "black cock",
        """\bblacked(?: ?raw)?\b(?! (?:out|up)\b)""" to "interracial",
        // "Interracial" in all its spellings, and what else is said for it.
        """\binter ?(?:r?acial|races?\b)\w*|\brac(?:e|ial) ?mix(?:ing|ed)?\b|\bcouples? of mixed races?\b""" to "interracial",
        """\bmix(?:ed)? (?:races? |racial )?(?=(?:couples?|sex|porn|pairs?|relationships?)\b)|\b(?:bi|multi) ?racial (?=(?:couples?|sex|porn)\b)""" to "interracial ",
        """\b(?:(?:couples?|people) )?(?:(?:of|from|with) )?(?:two |2 )?different (?:races?|ethnicit(?:y|ies))\b""" to "interracial",
        """\bdark(?:er)? ?(?:skin(?:ned|s)?|complexion(?:ed)?)\b""" to "black skin", """\bdark (?=(?:m[ae]n|guys?|dudes?|males?|people|persons?|$WOMEN)\b)""" to "black ",
        """\b(?:afro|african|black) ?americans?\b""" to "african",
        """\bgay ?(?:4|for) ?pay\b|\bgays? ?(?:/|or|and|&) ?bi(?:sexuals?)?\b(?! (?:racial|$WOMEN)\b)""" to "gay", """\blgbtq?i?a?\b""" to "gay , lesbian , trans",
        """\bsausage ?fest\b""" to "nowoman",
        """\b(m[ae]n|guys?|dudes?|males?) giving (?:(?:a|each other|another (?:man|guy|dude)) )*(?:head|bjs?|blow ?jobs?|oral)\b""" to "$1 sucking",
        // "No women", "clips that don't have a woman", but not "no women with tattoos": only when nothing more is said about them.
        ("""\b(?:no|without|with no|zero|0|minus|missing|(?:not|isnt|arent|wasnt|aint) (?:a|any|one)|lack(?:ing)?(?: of)?|(?:doesnt|didnt|dont) (?:have|contain)|not (?:having|containing|including|featuring|showing)|""" +
            """(?:doesnt|didnt) (?:include|feature|show)|(?:that|which|where|when|clips|videos|vids|gifs) (?:(?:you|i|we|they) )?(?:dont|cant) (?:include|feature|show|see)|^ ?where(?:s| is| are)(?= the\b))""" +
            """(?: (?:any|a|an|the|single|other))* $WOMEN(?: ?(?:or|and|,|/|nor) ?(?:no |any |other )*$WOMEN)*""" +
            """(?=\s*(?:$|[,;:.!?/&+|\n]|(?:$IS(?:in (?:it|this|them|the|there|sight|view|my|general|these|those)|at all|there|$SEEN)|is|are|isnt|arent|dont|again|anymore|whatsoever|please|pls|just|only|or|and|no|but)\b))(?: $IS$SEEN)?""") to "nowoman",
        """\bbi(?:sexual)? (?=(?:m[ae]n|guys?|dudes?|males?|boys?)\b(?! and\b| or\b|/))""" to "gay ",
    ).map { (from, to) -> Regex(from) to to }

    /** More than anyone types about a clip; a whole page pasted by mistake isn't gone through. */
    private const val LONGEST = 600

    /** Words people get wrong, and by how many letters they may be off. */
    private val NEAR = listOf("black" to 1, "interracial" to 2, "homosexual" to 2, "masturbating" to 2, "masturbation" to 2, "couple" to 1, "couples" to 1, "people" to 1, "persons" to 1, "female" to 1, "females" to 1, "women" to 1)

    private val OTHER_WORDS = setOf("blank", "slack", "flack", "clack")

    private fun meant(word: String): String = if (word.length < 5 || word in KINDS || word in OTHER_WORDS) word
        else NEAR.firstOrNull { (w, most) -> abs(w.length - word.length) <= most && typos(word, w) <= most }?.first ?: word

    /** How many letters are wrong, missing, too many or swapped. */
    private fun typos(a: String, b: String): Int {
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }

    // ---- Sentences into parts. ----

    /** What stands between two commas or "and"s. [joined] = it hangs on the part before it by "and", "or" or a slash. */
    private class Part(text: String, val joined: Boolean = false) {
        val words: List<String> = text.split(NOT_A_WORD).filter { it.isNotEmpty() }
        val kinds: List<Int> = words.map { w -> KINDS[w] ?: if (w.all(Char::isDigit)) ALONE else 0 }
        private val all: Int = kinds.fold(0) { a, k -> a or k }
        /** Something in it that isn't in the lists: then it is about more than the known kinds. */
        val strange = 0 in kinds
        val text = words.dropWhile { it in EDGES }.dropLastWhile { it in EDGES || it == "on" }.joinToString(" ") { if (it == "nowoman") "no women" else it }
        val man get() = has(MAN or COCK or HIS_ROLE)
        val woman get() = has(WOMAN or BEHIND)
        fun has(kind: Int) = all and kind != 0
        /** "Women without tattoos", "women with no tattoos": the opposite of "tattoos". */
        val lacks get() = "without" in words || words.zipWithNext().any { (a, b) -> b == "no" && (a == "with" || a == "have" || a == "has") }
        /** Nothing but [kind], apart from words that say nothing. */
        fun only(kind: Int) = has(kind) && kinds.all { it and (kind or SKIP) != 0 }
        fun says(vararg w: String) = w.any { it in words }
        /** "Men", "the women": people, and nothing about them. */
        fun bare(kind: Int) = only(kind) && !has(OTHER) && !says("he", "him", "hes", "she", "her", "shes")
    }

    private val APOSTROPHE = Regex("""['’‘`´](?:(?<!where.)s\b)?""")
    private val BLANKS = Regex("""[ \u00a0]+""")
    /** What "black" may be said together with when it is said of a thing. */
    private val COLOURS = setOf("white", "red", "blue", "grey", "gray", "gold", "golden", "pink", "purple", "green", "silver", "brown", "yellow", "orange", "beige")
    private val SENTENCE = Regex("""[.!?…\n\r]+""")
    private val COMMA = Regex("""[,;:|•·\t]+""")
    private val AND = Regex("""\s*(?:[/\\&+]|\b(?:as well as|and also|or also|and|or|nor|plus|n)\b)\s*""")
    /** "No gay no black": a list without commas. */
    private val NO = Regex("""(?<!\b(?:with|have|has|having|wearing|who|that|are|is|of|in|there|theres|im|am|and|or|but|its))\s+(?=(?:no|not|less|fewer) (?!(?:ok|okay|fine|good|great|cool|nice|allowed)\b))""")
    private val NOT_A_WORD = Regex("""[^\p{L}\p{N}\p{M}]+""")
    private val WORD = Regex("""[\p{L}\p{N}\p{M}]+""")
    private val REASON = Regex("""\b(?:because|cuz|coz|since)\b(?! of\b)[^.\n]*""")
    /** What follows is what may stay. */
    private val SPARE = Regex("""\b(?:except(?: for)?|unless|other than|apart from|besides|instead of|rather than|(?:every|any)(?:thing|one|body)? but)\b.*""")
    /** So is this, unless it says otherwise. */
    private val BUT = Regex("""\b(?:but|although|though|however)\b""")
    private val AGAINST = Regex("""\b(?:no|not|dont|doesnt|cant|hates?|dislike|never|hide|hidden|block|removed?|gone|stop|avoid|less|without|fewer|neither|exclude|ban|delete|nowoman|gross|disgusting|disgusts|nasty|annoying|annoys|awful|ruins?|off)\b|\b(?:isnt|arent)$""")
    private val LIKED = Regex("""^(?:(?:(?:i|im|we|id) |(?=(?:only|just) ))(?:am |are |do |would |really |only |just |mostly |also |still |usually |rather )*(?:like|love|enjoy|prefer|want|into|ok with|okay with|fine with|good with)\b""" +
        """|(?:please |pls )?(?:(?:only |just )+show|show (?:me|only|just|more))\b|(?:love|prefer|more)\b(?! (?:handles?|bites?|dolls?|juices?|than)\b)|yes to\b|needs? more\b|keep (?!(?:on|seeing|getting|showing|coming|popping)\b))""" +
        """|\b(?:is|are) (?:all |totally |still |perfectly |also )*(?:good|great|cool|allowed)$|\b(?:fine|ok|okay|yes|(?:can|may|should) stay)$|\bnothing (?:against|wrong)\b""" +
        """|(?:^at least|\b(?:must|should|has to|have to) (?:have|include|contain|show)(?: at least)?) (?:a|one|some) $WOMEN\b|^(?:only|just) (?:clips|videos|vids|gifs|content|stuff|porn) (?:with|of|containing) (?:a |the )?$WOMEN\b""")
    /** What isn't to be hidden, though it says "don't" ("I don't want to hide men as such, just ..."). */
    private val SPARED = Regex("""^(?:i |we )?dont mind\b|^not enough\b|(?<!why )\b(?:dont|not|never|no need to|wouldnt|shouldnt) (?:(?:want to|wanna|need to|have to|mean to|trying to|going to) )?(?:hide|hiding|block|blocking|remove|removing|filter|exclude|ban|delete)\b""")
    /** Says how, not what. */
    private val LOOSE = setOf("alone", "together", "each", "other", "both", "with", "by", "themselves")
    private val ONLY = Regex("""^(?:only|just)\b""")
    private val ONLY_WOMEN = Regex("""^(?:(?:only|just) )+$WOMEN$|^$WOMEN only$""")
    /** "No men": beside it "only women" is what should be left. ("No women" is one word by then.) */
    private val REFUSED = Regex("""(?:^|[,.;:!?\n&/] ?|\b(?:and|but) )no \w""")
    private val BRACKETS = Regex("""\(([^()]*)\)""")
    private val PRAISE = Regex("""^(?:nice|great|good|hot|beautiful|cute|lovely)\b|\b(?:is|was|are|looks?) (?:so |very |really )*(?:hot|nice|great|beautiful|cute|sexy|pretty|lovely|perfect)$""")
    /** "Not white men" after something else is what may stay; "not into white men" isn't. */
    private val NOT_THIS = Regex("""^not (?!(?:into|in to|interested|a fan|fan|fond|keen|my|to|only|just)\b)""")
    private val ALSO = Regex("""^(?:also|especially|mostly|mainly)\b""")

    /** [text] cut before every "no" and "not", but "women not shaved" stays whole: without its end it would be all women. */
    private fun bits(text: String): List<String> {
        val out = ArrayList<String>()
        for (b in text.split(NO)) if (b.startsWith("not ") && out.isNotEmpty() && Part(b).strange && Part(out.last()).let { it.bare(MEN) || it.bare(WOMAN) || it.bare(PEOPLE) }) out[out.lastIndex] += " $b" else out += b
        return out
    }

    private fun parts(text: String): List<Part> {
        val out = ArrayList<Part>()
        val refused = REFUSED.containsMatchIn(text)
        for (sentence in text.split(SENTENCE)) {
            var liked = false; var spared = false; var list = false
            for (clause in sentence.split(COMMA)) {
                val sides = SPARE.replace(clause, "").split(BUT).map { it.trim() }
                for ((n, side) in sides.withIndex()) {
                    if (n == 0 && sides.size > 1 && PRAISE.containsMatchIn(side)) continue
                    // "I like women but not black men" turns round; "gay stuff but lesbians are fine" ends there.
                    if (n > 0) { if (liked) liked = false else if (out.isNotEmpty() && !ALSO.containsMatchIn(side) && (NOT_THIS.containsMatchIn(side) || !AGAINST.containsMatchIn(side))) continue }
                    var joined = false
                    for (piece in side.split(AND)) for (bit in bits(piece.trim())) {
                        val against = AGAINST.containsMatchIn(bit)
                        if (SPARED.containsMatchIn(bit)) { liked = true; spared = true; continue }
                        if (LIKED.containsMatchIn(bit) && !against) { liked = true; spared = false; continue }
                        if (refused && (ONLY_WOMEN.containsMatchIn(bit) || ONLY.containsMatchIn(bit) && !against && known(Part(bit)) != listOf(MEN_ONLY))) continue
                        if (against || spared && ONLY.containsMatchIn(bit)) liked = false
                        if (liked) continue
                        // "Black men, not white men" is one thing; "not gay, not black" is a list of two.
                        val not = NOT_THIS.containsMatchIn(bit)
                        // "Women, not men": all women can't be what should go.
                        if (not && out.singleOrNull()?.bare(WOMAN) == true) out.clear()
                        if (not && out.isNotEmpty() && !list) continue
                        list = not || bit.startsWith("no ")
                        val part = Part(bit, joined)
                        // "Black men alone or with women": that is still about the men.
                        if (part.text.isNotEmpty() && !(joined && part.words[0] == "with" && part.bare(WOMAN))) { out += part; joined = true }
                    }
                }
            }
        }
        // "Black men, yuck", "men, alone or together": that is only kept when there is nothing else.
        return out.filter { p -> p.words.indices.any { p.kinds[it] != SKIP && p.words[it] !in LOOSE } }.ifEmpty { out }
    }

    // ---- Parts into wants. ----

    /**
     * What [text] asks to be hidden, in the order it was written and each thing once. A known kind comes out as its
     * concept however it was typed; anything else stays your own words, without "I don't like" and the like. What you
     * say you do like ("... but women are fine") is left out. Empty when nothing is asked for.
     */
    fun read(text: String): List<Want> {
        var t = Normalizer.normalize(text.take(LONGEST), Normalizer.Form.NFKC).lowercase().replace(APOSTROPHE, "").replace(BLANKS, " ")
        t = BRACKETS.replace(t) { b -> if (b.groupValues[1].trim().let { LIKED.containsMatchIn(it) && !AGAINST.containsMatchIn(it) }) " " else b.value }
        t = WORD.replace(t) { meant(it.value) }
        for ((from, to) in SPELT) t = from.replace(t, to)
        t = t.replace(BLANKS, " ")
        // "Black men because ..." needs no reason; "I don't like it because the man is black" is all reason.
        return wants(REASON.replace(t, " ")).ifEmpty { wants(t) }
    }

    private fun wants(text: String): List<Want> {
        val out = LinkedHashSet<Want>()
        val parts = parts(text)
        var i = 0
        while (i < parts.size) i += take(parts[i], parts.getOrNull(i + 1), parts.drop(i + 1), out)
        return out.toList()
    }

    /** Reads [p] into [out], together with what comes after it when the two belong together. Returns how many parts that were. */
    private fun take(p: Part, next: Part?, rest: List<Part>, out: MutableSet<Want>): Int {
        fun add(vararg concepts: String) { concepts.mapTo(out, ::of) }
        val joined = next?.takeIf { it.joined }
        if (joined != null && !p.strange && !joined.strange) {
            val colours = p.only(BLACK or MIXED) && joined.has(WHITE) && !joined.has(BLACK) || p.only(WHITE) && !p.has(WOMAN) && joined.has(BLACK) && !joined.has(OTHER)
            if (colours && !joined.man && !joined.woman) {
                // "Black and white couples" are one thing; "black and white" is a kind of picture.
                if (joined.only(BLACK or OTHER) && !p.has(MIXED)) out += Want(null, "${p.text} and ${joined.text}") else add(INTERRACIAL)
                return 2
            }
            if (p.bare(MEN) && joined.bare(WOMAN) || p.bare(WOMAN) && joined.bare(MEN) || p.only(MAN or ALONE) && p.has(MAN) && joined.has(WOMAN) && joined.only(WOMAN or ALONE or ACT) && !p.says("only", "just", "solo", "alone")) {
                out += Want(null, "${p.text} and ${joined.text}")
                return 2
            }
        }
        // "A girl and a black guy".
        if (joined != null && p.bare(WOMAN) && joined.has(BLACK) && joined.man && !joined.woman) return 1
        // "Black and gay men": the noun is for both.
        if (joined != null && p.only(BLACK) && !joined.has(BLACK or MIXED) && joined.kinds.indexOfFirst { it == 0 || it and (OTHER or GAY) != 0 }.let { a -> a >= 0 && joined.kinds.drop(a + 1).any { it and (MAN or COCK or HIS_ROLE or WOMAN or BEHIND) != 0 } }) {
            add(if (joined.man) BLACK_MAN else BLACK_WOMAN)
            return 1
        }
        // "Black and red lingerie", "black and white footage": the colour of a thing.
        if (joined != null && p.words.singleOrNull { it !in EDGES } == "black" && joined.strange && joined.text.substringBefore(' ') in COLOURS && ' ' in joined.text && !joined.has(MEN or COCK or WOMAN or BEHIND or PEOPLE or COUPLE)) {
            out += Want(null, "${p.text} and ${joined.text}")
            return 2
        }
        if (joined != null && p.only(WHITE) && !p.has(WOMAN) && joined.has(BLACK) && (joined.man || joined.woman)) {
            out += Want(null, "${p.text} ${if (joined.man) "men" else "women"}")
            return 1
        }
        // "Just a penis, no woman", "men in the shower, no women".
        if (next != null && (!p.strange || p.has(MAN)) && next.only(NO_WOMAN) && !p.has(BLACK or OTHER or WOMAN or MIXED)) { add(MEN_ONLY); return 2 }
        val known = known(p)
        // "A black man and a white woman", also with a comma or a full stop between them.
        if (next != null && !p.strange && !next.strange) {
            val pair = p.has(BLACK) && !p.has(OTHER) && next.has(WHITE) && !next.has(BLACK) || p.has(WHITE) && !p.has(BLACK) && next.has(BLACK) && !next.has(OTHER)
            if (pair && (p.man && !p.woman && next.woman && !next.man || p.woman && !p.man && next.man && !next.woman)) {
                if (!next.joined && !p.has(MIXED)) add(*(known.orEmpty() + known(next).orEmpty()).toTypedArray())
                add(INTERRACIAL)
                return 2
            }
        }
        if (known == null) {
            out += CONCEPTS[plainly(p.words)]?.takeIf { !p.lacks }?.let(::of) ?: Want(null, p.text)
            return 1
        }
        add(*known.toTypedArray())
        // "Gay men and women", and "black men and women": both. "Women" alone after "black men," can't be meant as all women either.
        if (joined != null && known == listOf(MEN_ONLY) && p.has(GAY) && joined.bare(WOMAN)) { add("women only"); return 2 }
        var n = 1
        // "Black people, men and women".
        if (BLACK_MAN in known && BLACK_WOMAN in known && rest.size > 1 && rest[1].joined && (rest[0].bare(MEN) && rest[1].bare(WOMAN) || rest[0].bare(WOMAN) && rest[1].bare(MEN))) return 3
        if (BLACK_MAN in known || BLACK_WOMAN in known) for (r in rest) {
            if (!(r.bare(MEN) || r.bare(WOMAN)) || !r.joined && !(r.bare(WOMAN) && BLACK_WOMAN !in known)) break
            add(if (r.has(MEN)) BLACK_MAN else BLACK_WOMAN)
            n++
        }
        return n
    }

    /** The known kinds [p] stands for, or null when it is about something else as well. */
    private fun known(p: Part): List<String>? {
        if (p.text == "mixed" || p.text == "mixed race" || p.text == "mixed races") return listOf(INTERRACIAL)
        // "A guy filming himself", "men in the shower, no women": whatever he does, he is alone.
        if (p.strange) return listOf(MEN_ONLY).takeIf { p.has(MAN) && !p.has(BLACK or OTHER or WOMAN) && (p.has(NO_WOMAN) || p.says("himself", "themselves", "alone", "solo")) || p.has(COCK) && p.has(NO_WOMAN) && !p.has(BLACK or OTHER or WOMAN) }
        if (p.has(BLACK)) {
            if (p.has(OTHER)) return if (mixed(p)) listOf(INTERRACIAL) else null
            // "Interracial with a black guy" is one thing, "gay black interracial" three.
            if (p.has(MIXED) && p.has(LINK)) return listOf(INTERRACIAL)
            val whom = blackWhom(p) ?: return null
            return whom + listOfNotNull(INTERRACIAL.takeIf { p.has(MIXED) }, MEN_ONLY.takeIf { p.has(GAY or NO_WOMAN) })
        }
        if (p.has(MIXED)) return listOfNotNull(INTERRACIAL, MEN_ONLY.takeIf { p.has(GAY) })
        if (p.has(OTHER or WOMAN)) return null
        val menOnly = p.has(GAY or NO_WOMAN) || p.has(MAN) && p.only(MAN or ALONE or ACT or LINK or COCK or BEHIND or PEOPLE or COUPLE) ||
            p.has(COCK) && p.says("only", "just", "solo", "alone", "pic", "pics") && p.only(COCK or ALONE or ACT)
        return if (menOnly) listOf(MEN_ONLY) else null
    }

    /** Black and another race in one part: a pair ("black on white", "white girl black guy"), not two words for one person ("black asian women"). */
    private fun mixed(p: Part): Boolean {
        val black = p.kinds.indices.filter { p.kinds[it] and BLACK != 0 }; val other = p.kinds.indices.filter { p.kinds[it] and OTHER != 0 }
        return p.has(COUPLE or PEOPLE or ACT) || black.any { b -> other.any { o -> (minOf(b, o) + 1 until maxOf(b, o)).any { p.kinds[it] and (LINK or MAN or COCK or HIS_ROLE or WOMAN or BEHIND) != 0 } } }
    }

    /** Whom "black" is said of in [p]: the words after it, else the ones before it ("the man is black"), else both. Null for "women in black". */
    private fun blackWhom(p: Part): List<String>? {
        val out = LinkedHashSet<String>()
        fun note(kind: Int): Boolean {
            if (kind and (MAN or COCK or HIS_ROLE) != 0) out += BLACK_MAN
            if (kind and (WOMAN or BEHIND) != 0) out += BLACK_WOMAN
            return kind and (MAN or COCK or HIS_ROLE or WOMAN or BEHIND) != 0
        }
        for (b in p.words.indices.filter { p.kinds[it] and BLACK != 0 }) {
            var found = false; var people = false; var skin = false; var i = b + 1
            while (i < p.words.size && p.kinds[i] and BLACK != 0) i++ // "black African men"
            while (i < p.words.size && p.kinds[i] and (LINK or BLACK) == 0) {
                val k = p.kinds[i++]
                if (found && k and ACT != 0) break // "black man fucks girl": her colour isn't said
                if (k and SKIN != 0) skin = true else if (k and (PEOPLE or COUPLE) != 0) people = true
                if (note(k)) found = true
                if (k and COCK != 0) break
            }
            // "Male black performers".
            if (!found && people && b > 0 && note(p.kinds[b - 1])) continue
            if (found) continue
            if (!people) {
                if (!skin && p.words.getOrNull(b - 1) == "in") return null
                i = b - 1
                while (i >= 0 && p.kinds[i] and BLACK == 0 && (skin || p.kinds[i] and LINK == 0)) if (note(p.kinds[i--])) found = true
                if (found) continue
                if (p.words[b].startsWith("ebon")) { out += BLACK_WOMAN; continue }
                if (p.has(GAY) && !p.has(MIXED)) { out += BLACK_MAN; continue }
            }
            out += BLACK_MAN; out += BLACK_WOMAN
        }
        return out.toList()
    }

    // ---- The other kinds the picture check was taught, by the words for them. ----

    private fun single(w: String) = when { w == "women" -> "woman"; w == "men" -> "man"; w == "ladies" -> "lady"; w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1); else -> w }

    /** [words] without small words, spaces and plurals, so that "a woman with tattoos" and "women with tattoo" are one entry. */
    private fun plainly(words: List<String>) = words.filter { (KINDS[it] ?: 0) and SKIP == 0 }.joinToString("", transform = ::single)

    private val CONCEPTS: Map<String, String> = HashMap<String, String>().apply {
        fun put(concept: String, words: String) = words.split(',').forEach { this[plainly(it.trim().split(' '))] = concept }
        /** The same for "asian women", "asian girls" and so on. */
        fun who(concept: String, words: String) = words.split(',').forEach { w -> for (n in listOf("", " women", " woman", " girls", " chicks", " ladies", " females", " people", " person")) put(concept, w.trim() + n) }
        who("trans", "trans, transgender, transsexual, transexual"); put("trans", "trans man, trans men, trans guys, tranny, trannies, shemale, ladyboy, lady boy, femboy, fem boy, femboi, tgirl, t girl, transgirl, transwoman, transwomen, girl dick, girl cock, women with dicks, women with cocks, girls with dicks, girls with cocks")
        put("women only", "lesbian, lesbian sex, lesbian couple, lesbian action, lesbian women, lesbian girl, girl on girl, woman on woman, women on women, two women, two girls, gay women, gay girls, women only, only women, girls only, only girls, just women, just girls, girls kissing, women kissing, solo women, solo girl")
        who("asian", "asian"); who("latin", "latin, latina"); who("indian", "indian, desi")
        who("fat", "fat, chubby, obese, overweight, plus size"); put("fat", "bbw, ssbbw")
        who("old", "old, older, elderly, mature"); put("old", "granny, grannies, grandma, gilf")
        put("hairy", "hairy, hairy pussy, hairy pussies, hairy women, hairy woman, hairy girls, hairy armpits, armpit hair, pubic hair, pubes, body hair, bush, hairy bush")
        who("tattoos", "tattooed"); put("tattoos", "tattoo, tats, women with tattoos, girls with tattoos, people with tattoos")
        put("feet", "feet, foot, foot fetish, footjob, foot job, toes, soles, barefoot, bare feet, foot worship, feet worship")
        put(DRAWN, "cartoon, hentai, anime, animated, animation, 3d, cgi, sfm, rule34, rule 34, drawing, drawn, manga, toon, 3d animation, 3d hentai, 3d animated, computer animated, computer animation, drawn or animated")
        put(PEGGING, "pegging, pegged, men getting pegged, guys getting pegged, women pegging men, girls pegging guys, strap on, women with strap ons, girls with strap ons, strap ons, women with strap on, girls with strap on")
        // (The owner says "femsub" for a woman in charge.)
        put(FEMDOM, "femdom, fem dom, femsub, fem sub, female domination, female dominance, female dom, female led, dominatrix, dominatrixes, mistress, mistresses, domme, goddess worship, findom, ballbusting, ball busting, cbt, " +
            "women in charge, girls in charge, dominant women, dominating women, dom women, women dominating men, girls dominating guys, women who dominate")
        put(CUCKOLD, "cuckold, cuckolding, cuck, cuckold husband, cuck husband")
        put("toys", "toy, sex toy, dildo, vibrator"); put("bondage", "bondage, bdsm, tied up, being tied up, rope, ropes"); put("group", "group, group sex, gangbang, orgy, orgies")
        put("pee", "pee, peeing, piss, pissing, golden shower, watersport, urine"); put("outdoors", "outdoor, outside, public, public sex, in public, outdoor sex, sex outside")
        who("pregnant", "pregnant"); put("pregnant", "pregnancy, preggo")
        for (n in listOf("tits", "titties", "boobs", "breasts")) { for (s in listOf("big", "huge", "fake", "large", "giant", "massive")) put("huge breasts", "$s $n, women with $s $n, girls with $s $n"); for (s in listOf("small", "tiny", "little")) put("small breasts", "$s $n") }
        put("huge breasts", "implants, silicone tits"); put("small breasts", "flat chest, flat chested")
        put("cum", "cum, cumshot, facial, creampie, semen, sperm, jizz"); put("anal", "anal, anal sex, ass fucking, butt sex, buttsex")
    }
}

/**
 * A name or title cut into whole words, lower case. [forms] holds it twice when there are capitals inside a word: as it
 * is written and cut at those capitals too, which is how subreddits and tags are often joined ("GayBros", "SoloMale").
 */
internal class Cut(text: String) {
    val forms: List<List<String>>
    /** The whole name without spaces and marks: "Solo Male", "solo-male" and "SoloMale" are the same name. */
    val key: String

    init {
        val t = if (text.any { it.code > 127 }) Normalizer.normalize(text, Normalizer.Form.NFKC) else text
        val whole = ArrayList<String>(4)
        var capitals: ArrayList<String>? = null
        val word = StringBuilder(); var cut = 0; var i = 0
        while (i <= t.length) {
            val c = if (i < t.length) t[i] else ' '
            when {
                // "Men's" is "men", "isn't" is "isnt".
                c == '\'' || c == '’' || c == '‘' || c == '`' -> if (t.getOrNull(i + 1).let { it == 's' || it == 'S' } && t.getOrNull(i + 2)?.isLetterOrDigit() != true) i++
                c.isLetterOrDigit() || c.code > 127 && (c.category == CharCategory.NON_SPACING_MARK || c.category == CharCategory.COMBINING_SPACING_MARK) -> {
                    if (word.length > cut && c.isUpperCase() && (!word.last().isUpperCase() || t.getOrNull(i + 1)?.isLowerCase() == true)) {
                        val list = capitals ?: ArrayList(whole).also { capitals = it }
                        list += word.substring(cut).lowercase()
                        cut = word.length
                    }
                    word.append(c)
                }
                word.isNotEmpty() -> {
                    val w = word.toString().lowercase()
                    whole += w
                    capitals?.add(if (cut == 0) w else word.substring(cut).lowercase())
                    word.clear(); cut = 0
                }
            }
            i++
        }
        key = if (whole.size == 1) whole[0] else whole.joinToString("")
        forms = capitals?.let { listOf(whole, it) } ?: listOf(whole)
    }
}

/**
 * What the words around a clip (tags, niches, title) say about it. For descriptions the picture decides; the words only
 * protect there: a clip that names a woman is never "men only" ([namesWoman]). The content filter goes by words and
 * labels alone and uses [menOnly] for clips no site labelled "gay".
 */
object Evidence {
    private fun set(words: String): Set<String> = words.split(' ').toSet()
    private fun Map<String, List<List<String>>>.joined(): Set<String> = values.flatten().mapTo(HashSet()) { it.joinToString("") }
    private fun phrases(list: String): Map<String, List<List<String>>> = list.split(", ").map { it.split(' ') }.groupBy { it[0] }

    /** Two names are the same tag when their keys are: capitals, spaces, hyphens and underscores don't count, nor does a "#" in front. Nothing else is overlooked: "Black" isn't "Tori Black". */
    fun key(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFC).trim().removePrefix("#").lowercase()
        .filterNot { it.isWhitespace() || it == '_' || it.category == CharCategory.DASH_PUNCTUATION }

    /** Men with men, wherever it stands in a name or title. */
    private val TOGETHER = phrases("m4m, mxm, frot, frotting, homoerotic, shounenai, male on male, man on man, men on men, guy on guy, guys on guys, boy on boy, boys on boys, dude on dude, dudes on dudes")
    /** The same, only as the whole name: too short or too common for a title. */
    private val TOGETHER_TAGS = TOGETHER.joined() + set("mm mmm msm bl bara musclebear")
    /** A man on his own, or men who like men. */
    private val HIMSELF = phrases("solo male, solo males, male solo, male solos, solo man, solo men, solo guy, solo guys, solo dude, solo dudes, male masturbation, " +
        "bisexual men, bisexual man, bisexual male, bisexual males, bi men, bi man, bi male, bi males, bi guy, bi guys")
    private val HIMSELF_TAGS = HIMSELF.joined() + set("maleonly malesonly menonly maleonlythread menonlythread")
    /** Only as the whole name: "Bear" the tag, not a bear in a title. That a man is there is not enough when anything says he has company ([PARTNER]). */
    private val MEN_TAGS = set("male males man men guy guys nakedmen nudemen hotmen hairymen muscularmen hotguys bear bears cub otter hunk hunks jock")

    private val WOMAN = set("female females girl girls woman women womans womens lady ladies gal gals chick chicks milf milfs mom moms mommy mommies mother mum mums mama wife wifes wives wifey hotwife hotwives girlfriend girlfriends gf gfs " +
        "she her hers herself stepmom stepmum stepmother stepsis stepsister stepdaughter granny gilf cougar mistress femdom goddess goddesses princess actress sister sisters sis stepsisters daughter daughters stepdaughters aunt aunts auntie aunty niece maid egirl egirls bimbo bimbos cheerleader camgirl camgirls schoolgirl secretary bride brides babe babes " +
        "blonde blondes brunette brunettes redhead redheads latina latinas pawg pawgs bbw busty lesbian lesbians cfnm fpov ffm fmf fmm mff ffmm mmff mmf mfm mfmm mf fm f4m m4f mf4m f4f ff fff wmbf bmwf bwwm " +
        "tit tits titty titties boob boobs breast breasts cleavage pussy pussies vagina vulva labia cunt clit squirt squirts squirting squirter cunnilingus titfuck titfucking tittyfuck tittyfucking titjob titjobs cameltoe upskirt skirt skirts miniskirt underboob sideboob braless breastfeeding panty panties bikini bikinis lingerie bra bras cowgirl")
    /** The same inside a longer word ("realgirls", "hotwifestories"). */
    private val WOMAN_IN = listOf("girl", "wife", "wives", "milf", "woman", "women", "female", "pussy", "titties", "boobs", "lesbian")
    private val HIS = set("boy boys man men mans guy guys male bro boi his")
    /** Things mostly done by a woman when nothing says "gay". */
    private val HER_ACTS = set("blowjob blowjobs bj bjs handjob handjobs deepthroat deepthroats deepthroating pegging pegged pegs")
    /** Somebody else is there: then a bare "Male" says no more than that one of them is a man. */
    private val PARTNER = set("couple couples sex fuck fucks fucked fucking hardcore creampie creampies creampied facial facials facefuck facefucking throatfuck throatfucking oral anal bang bangs banged banging cheating threesome threesomes foursome gangbang orgy cuckold cuckolds cuckolding interracial doggystyle doggy missionary riding rides footjob facesitting hotwifing swingers")

    /** A woman is named in [cuts]: by a word for her or for what only she has. "Boy pussy" and "no girls" don't. */
    internal fun woman(cuts: Iterable<Cut>): Boolean = cuts.any { c -> c.forms.any { ws -> ws.indices.any { i ->
        val w = ws[i]
        (w in WOMAN || w.length > 5 && WOMAN_IN.any { it in w } && HIS.none { w == it + "pussy" }) &&
            !(w.startsWith("puss") && ws.getOrNull(i - 1) in HIS) && !(w in PERSON && ws.getOrNull(i - 1).let { it == "no" || it == "without" || it == "zero" })
    } } }
    private val PERSON = set("female females girl girls woman women ladies chicks")

    private fun any(cuts: Iterable<Cut>, words: Set<String>) = cuts.any { c -> c.forms.any { ws -> ws.any { it in words } } }
    /** "Blow job", in two words. */
    private fun jobs(cuts: Iterable<Cut>) = cuts.any { c -> c.forms.any { ws -> ws.indices.any { i -> ws[i].startsWith("job") && ws.getOrNull(i - 1).let { it == "blow" || it == "hand" } } } }

    /** [list] holds words that stand together in [ws], beginning at one that [ok] accepts. */
    internal fun phrase(ws: List<String>, list: Map<String, List<List<String>>>, ok: (Int) -> Boolean = { true }): Boolean = ws.indices.any { i ->
        list[ws[i]]?.any { p -> i + p.size <= ws.size && p.indices.all { ws[i + it] == p[it] } } == true && ok(i)
    }

    /**
     * [cuts] say that only men are there. Never when a woman is named, in them or in [beside] (words that may only
     * protect): an MMF clip has men in it and stays. "Solo male" and a bare "Male" need more care than "man on man".
     */
    internal fun menOnly(cuts: List<Cut>, beside: Iterable<String> = emptyList()): Boolean {
        fun said(list: Map<String, List<List<String>>>, names: Set<String>) = cuts.any { c -> c.key in names || c.forms.any { ws -> phrase(ws, list) { i -> !denied(ws, i) } } }
        val together = said(TOGETHER, TOGETHER_TAGS)
        val himself = together || said(HIMSELF, HIMSELF_TAGS)
        if (!himself && cuts.none { it.key in MEN_TAGS }) return false
        val all = cuts + beside.map(::Cut)
        return !woman(all) && (together || !any(all, HER_ACTS) && !jobs(all) && (himself || !any(all, PARTNER)))
    }

    private val NO = set("no not non never anti without zero nothing isnt arent aint wasnt neither")
    /** Small words and labels a "no" reaches over: "no gay / trans thread", "not a gay clip". */
    private val REACH = set("or and nor any a an the bi all too so that really actually even") + ContentPrefs.labelWords

    /** The word at [i] is only there to say that it isn't: "no gay", "non-gay". */
    internal fun denied(ws: List<String>, i: Int): Boolean {
        var j = i - 1
        while (j >= 0 && ws[j] in REACH) j--
        return j >= 0 && ws[j] in NO
    }

    /** Every word a clip comes with, wherever it is from. */
    private fun texts(c: Clip) = c.tags + c.niches + c.nicheIds + c.sources + c.description

    /** The clip's tags, niches, title or caption name a woman: then "men only" may not hide it. */
    fun namesWoman(clip: Clip): Boolean = woman(texts(clip).map(::Cut))

    private val STANDS_FOR = mapOf(
        DislikeWords.BLACK_MAN to set("blacked blackedraw bmwf bmww snowbunny snowbunnies qos queenofspades ebonycouple ebonycouples ebonygay"),
        DislikeWords.BLACK_WOMAN to set("wmbf wmbw bwwm ebonycouple ebonycouples ebonybutts"),
    )

    /**
     * The clip's own words say it is a [want]: a tag or niche that means exactly that, or (elsewhere than on RedGifs,
     * where the title is often all there is) a title that does. Not what descriptions go by; the picture is.
     */
    fun byWords(want: Want, clip: Clip): Boolean {
        val names = clip.tags + clip.niches + clip.nicheIds
        if (want.concept == null) return Topics.key(want.text).let { k -> k.isNotEmpty() && names.any { Topics.key(it) == k } }
        if (want.concept == DislikeWords.MEN_ONLY) return !namesWoman(clip) && "gay" in ContentPrefs.labelsIn(ContentPrefs.texts(clip), listOf(clip.description))
        val said = if (OnlineSource.of(clip.id) == OnlineSource.RedGifs && OnlineSource.Reddit.label !in clip.sources) names else names + clip.description
        return said.any { n -> key(n) in STANDS_FOR[want.concept].orEmpty() || DislikeWords.read(n).let { it.size == 1 && it[0] == want } }
    }
}
