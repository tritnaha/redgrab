package app.redgrab

import app.redgrab.DislikeWords.BLACK_MAN
import app.redgrab.DislikeWords.BLACK_WOMAN
import app.redgrab.DislikeWords.FEMDOM
import app.redgrab.DislikeWords.INTERRACIAL
import app.redgrab.DislikeWords.MEN_ONLY
import app.redgrab.DislikeWords.PEGGING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DislikeWordsTest {
    /** What [text] was read as, short: a concept by its name, own words in quotes. */
    private fun read(text: String) = DislikeWords.read(text).joinToString(" + ") { w -> w.concept ?: "\"${w.text}\"" }

    /** All that are read wrongly are listed at once: with this many phrases the first alone says little. */
    private fun allRead(expected: String, phrases: String) {
        val list = phrases.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
        assertEquals(emptyList<String>(), list.filter { read(it) != expected }.map { "$it -> ${read(it)}" })
    }

    private val both = "$BLACK_MAN + $BLACK_WOMAN"

    @Test fun blackMenHoweverTheyAreWritten() = allRead(BLACK_MAN, """
        black men
        Black Men
        BLACK MAN
        black guy
        black guys
        black dude
        black dudes
        black males
        two black guys
        big black cocks
        black cock
        black dicks
        bbc
        BBC's
        #BBC
        BBC sluts
        african american guys
        dark-skinned men
        dark skinned guys
        ebony men
        black bulls
        her black boyfriend
        black men's cocks
        black men having sex with women
        women with black men
        ugly black men
        balck men
        blck guys
        blackmen
        black mens
        black guys doing it
        the man is black
        he's black
        guy with dark skin
        black dudes, black guys
    """)

    @Test fun blackWomenHoweverTheyAreWritten() = allRead(BLACK_WOMAN, """
        black women
        Black Woman
        black girls
        black chicks
        black ladies
        black females
        black womens
        black wemen
        black gurls
        ebony
        Ebony girls
        ebony pussy
        black booty
        black milfs
        african women
        dark skinned girls
        black lesbians
        blackwomen
        she's black
        women who are black
        the woman is black
        no black women please
    """)

    @Test fun blackAloneIsBoth() = allRead(both, """
        black
        blacks
        Black people
        black persons
        black ppl
        black couples
        black stuff
        dark skin
        anything with black people
        African Americans
        black men and women
        black men & women
        black men/women
        black men or women
        black men, women
        black males and females
        black guys and girls
        black men and black women
        black man with black woman
        black people (men and women)
        black men, black
    """)

    @Test fun interracialHoweverItIsWritten() = allRead(INTERRACIAL, """
        interracial
        INTERRACIAL
        interracial couples
        interracial coples
        interacial
        inter-racial
        inter racial couple
        interraical
        interratial
        interracial stuff
        interracial w/ black men
        mixed couple
        mixed couples
        mixed race couples
        race mixing
        couples of different races
        black man with white woman
        black guys fucking white girls
        white girls with black guys
        white girl black guy
        white women taking black cock
        white women and bbc
        white girls on bbc
        black girls with white guys
        a black man and a white woman
        the man is black and the woman is white
        black guy/white girl
        black and white couples
        black/white couples
        white and black couples
        black on white
        blondes with black men
        BMWF
        bm/wf
        wmbf
        blacked
        snow bunnies
        videos of black guys with white girls
    """)

    /** Gay, or a man with no woman there. "Men" alone is read that way too; the chip says "Men only". */
    @Test fun menOnlyHoweverItIsWritten() = allRead(MEN_ONLY, """
        gay
        Gays
        gay stuff
        gay content
        gay actions
        gay sex
        gay men
        gay couples
        gay guys kissing
        no gay shit
        homosexuals
        twinks
        gay4pay
        no homo
        men
        Men!!!
        men only
        Men-Only
        only men
        just men
        just guys
        guys
        dudes
        males
        male only
        solo men
        solo male
        male solo
        single men
        men alone
        a man on his own
        guy by himself
        a guy filming himself
        two men
        2 guys
        two guys kissing
        men with men
        man on man
        m4m
        m/m
        guys fucking each other
        guys sucking dick
        guys jerking off
        men masterbating
        male masturbation
        naked men
        bi guys
        no women
        no girls
        no woman in it
        there isn't a woman in it
        without any woman
        men without women
        single men without any woman
        gay actions or single men without any woman
        just a guy jerking off, no girl
        men in the shower, no women
        a penis, no woman
        just cocks
        dick pics
    """)

    /** The app must not take these for one of the four: each stays the words that were typed. */
    @Test fun whatOnlyLooksLikeOneOfThemStaysYourOwnWords() {
        val own = """
            black dress
            black hair
            girls with black hair
            black lingerie
            black stockings
            women in black dresses
            women in black
            men in black
            black and white
            blacklight
            black light
            blacked out
            blackmail
            black cock ring
            black leather
            black car
            black screen
            ebony wood
            ebony furniture
            white men
            white women
            old men
            hairy men
            straight men
            men in uniform
            men in uniform with women
            men with women
            men and women
            two guys and girl
            man fucking a woman
            two guys one girl
            threesome with two guys
            guy and his wife
            husband and wife
            men getting blowjobs
            men with big dicks
            guys with tattoos
            male moaning
            male pov
            man bun
            mens underwear
            gay best friend
            gay bar
            gay flag
            mixed wrestling
            international
            interactive
            gayle
            black asian women
            black men in suits
            fat black women
        """.trimIndent().lines()
        assertEquals(emptyList<String>(), own.filter { DislikeWords.read(it) != listOf(Want(null, it)) }.map { "$it -> ${read(it)}" })
    }

    /** "I don't like", "please", "stuff": said around the thing itself, whichever thing it is. */
    @Test fun politeAndAngryWordsAroundItDontMatter() {
        val around = listOf("%s", "no %s", "No %s!", "no more %s", "i don't like %s", "I don’t like %s.", "i do not like %s", "I don't want to see %s please", "not into %s", "I'm not into %s", "not a fan of %s", "not interested in %s",
            "hate %s", "i really hate %s", "please hide %s", "stop showing me %s", "i want to hide %s", "can you remove %s from my feed", "%s please", "%s pls", "%s are gross", "%s, yuck", "%s aren't my thing", "%s turn me off",
            "%s ruin it for me", "too many %s", "so many %s lately", "anything with %s", "clips with %s in them", "videos of %s", "there are %s in it", "because there are %s in it", "I just don't want %s", "%s doing it", "nice clip but %s",
            "Hi, could you please hide clips with %s in them? Thanks!", "%s because it's not what I want to watch", "i like blondes but not %s", "I like women, not %s", "%s, but women are fine", "tired of %s", "  %s  ")
        val things = mapOf("black men" to BLACK_MAN, "Black Guys" to BLACK_MAN, "black women" to BLACK_WOMAN, "interracial couples" to INTERRACIAL, "gay guys" to MEN_ONLY, "men" to MEN_ONLY, "black people" to both)
        val wrong = things.flatMap { (thing, want) -> around.map { it.replace("%s", thing) to want } }.filter { (text, want) -> read(text) != want }
        assertEquals(emptyList<String>(), wrong.map { (text, _) -> "$text -> ${read(text)}" })
    }

    @Test fun aListOfThingsIsReadOneByOne() {
        fun check(text: String, vararg wants: String) = assertEquals(text, wants.joinToString(" + "), read(text))
        check("black women, black men, interracial coples or men", BLACK_WOMAN, BLACK_MAN, INTERRACIAL, MEN_ONLY)
        check("black persons or interracial stuff", BLACK_MAN, BLACK_WOMAN, INTERRACIAL)
        check("black men doing it, or black women", BLACK_MAN, BLACK_WOMAN)
        check("gay, black, interracial", MEN_ONLY, BLACK_MAN, BLACK_WOMAN, INTERRACIAL)
        check("gay/black/interracial", MEN_ONLY, BLACK_MAN, BLACK_WOMAN, INTERRACIAL)
        check("BBC / Interracial", BLACK_MAN, INTERRACIAL)
        check("Black Men; Black Women; Interracial; Men Only", BLACK_MAN, BLACK_WOMAN, INTERRACIAL, MEN_ONLY)
        check("black men\ngay stuff\nfeet", BLACK_MAN, MEN_ONLY, "feet")
        check("- black men\n- gay\n- interracial", BLACK_MAN, MEN_ONLY, INTERRACIAL)
        check("1. black men 2. gay", BLACK_MAN, MEN_ONLY)
        check("Black men. Gay. Feet.", BLACK_MAN, MEN_ONLY, "feet")
        check("no gay no black men no interracial", MEN_ONLY, BLACK_MAN, INTERRACIAL)
        check("not gay, not black men", MEN_ONLY, BLACK_MAN)
        check("I hate gay stuff and black guys", MEN_ONLY, BLACK_MAN)
        check("black and gay men", BLACK_MAN, MEN_ONLY)
        check("gay black men", BLACK_MAN, MEN_ONLY)
        check("black women and men", BLACK_WOMAN, BLACK_MAN)
        check("black women, men", BLACK_WOMAN, MEN_ONLY)
        check("men, black men and black women", MEN_ONLY, BLACK_MAN, BLACK_WOMAN)
        check("black or asian women", BLACK_WOMAN, "asian")
        check("black and white women", BLACK_WOMAN, "\"white women\"")
        // All white women can't be what is meant there.
        check("black man, white woman", BLACK_MAN, INTERRACIAL)
        check("black men, gay, tattoos and vertical video with text on it", BLACK_MAN, MEN_ONLY, "tattoos", "\"vertical video with text\"")
        check("black men, Black Men, bbc", BLACK_MAN)
    }

    /**
     * The worst mistake is to hide the opposite of what was said: "clips that don't have a woman" is not "a woman", and
     * what someone says must stay isn't asked for.
     */
    @Test fun theOppositeIsNeverHidden() {
        allRead(MEN_ONLY, """
            mind you i dont want to hide clips that contain men as such, just gay actions or single men without any woman
            clips that don't have a woman
            clips that dont have women in them
            clips that don't contain a woman
            videos that don't show any women
            clips where you don't see a woman
            clips where no woman is visible
            clips not showing a woman
            it doesn't have any women in it
            doesn't show any women
            there is no girl in this clip
            no woman to be seen
            where is the girl
            where's the girl?
            i dont want to hide men as such, just gay actions
            no men, only women
            no men, just women
            only women, no men
            women only, no men
            more women less men
            only straight please
            straight porn only
            gay stuff (lesbian is fine)
            gay men, lesbians ok
            men alone or with women
            I am not gay
            i am a straight man, no gay stuff please
            i'm a straight guy and don't want to see dudes
        """)
        allRead(BLACK_MAN, """
            i want fewer black guys
            black women are ok, black men are not
            black women ok, black men not ok
            black women yes, black men no
            yes to black women, no to black men
            black men (black women are fine)
            hide black men, keep black women
            i don't mind black women but black men no
            women not black men
            women, not black men
            a girl and a black guy
            no black men, only black women
            black men, dont hide black women
            black men with or without women
            black men alone or with women
        """)
        for (t in listOf("don't hide women", "i dont want to hide black women", "do not block interracial", "keep black women", "show only women", "only show women", "please show me only women", "not enough women", "needs more women", "only clips with women", "at least one woman", "it should have a woman in it", "must include a woman",
            "nothing against black people")) assertEquals(t, "", read(t))
        // "Without tattoos" isn't "tattoos", and "women" alone would be everything.
        for (t in listOf("women without tattoos", "women with no tattoos", "women not tattooed", "women who have no hair", "women who arent pregnant")) assertEquals(t, "\"$t\"", read(t))
        assertEquals("\"without tattoos\"", read("clips without tattoos"))
        assertEquals("\"women\"", read("i could do without women"))
        assertEquals("\"girl is on top\"", read("where the girl is on top"))
        assertEquals("\"nonwhite\"", read("anyone who isn't white"))
        // Both of them in one breath, but asked for.
        assertEquals("$MEN_ONLY + women only", read("men only, women only"))
        assertEquals("$MEN_ONLY + women only", read("solo men, solo women"))
        assertEquals("$BLACK_MAN + $MEN_ONLY", read("no black men, just men"))
        assertEquals(MEN_ONLY, read("no women, only men"))
        assertEquals(MEN_ONLY, read("i keep seeing gay stuff"))
    }

    /** One more kind than was asked for hides clips nobody complained about. */
    @Test fun nothingIsAddedToWhatWasAsked() {
        allRead(BLACK_MAN, """
            bbc only
            black cock only
            black dick pics
            black african men
            male black performers
            black man fucks girl
            black guy fucked my wife
            i'd rather not see black men
            Id rather not see black men
            I do not wish to see black men
            im not attracted to black men
            i dont care for black men
            exclude black men
            ban black men please
            black men or whatever
            anything BBC related
            a group of black men
            i find black men unattractive
            black male(s)
            bigblackcock
            blavk men
            black gyus
            blk guys
            blackmens
            black men, every time
            black men of any age
            i can do without black men
            i dont want to hide women, just black men
            keyword: black men
        """)
        allRead(both, """
            black people, men and women
            neither black men nor black women
            black males / females
        """)
        allRead(MEN_ONLY, """
            stop recommending gay stuff
            why am i seeing gay stuff
            another gay clip
            ugh, men
            not attracted to men
            gay or bi
            guy fucks another guy
            group of men
            only men visible
            clips where only men are visible
            anything gay related
            gay group sex
            man giving another man a blowjob
            a dick closeup with no woman
            single men without any woman in general
            men, alone or together
            men and others
            gay men make me sick
            women, not men
            more than one guy
        """)
        allRead(INTERRACIAL, """
            IR porn
            Blacked.com
            not into the whole interracial thing
            couples of mixed race
            interracial (black man, white woman)
            interracial, black men with white women
        """)
        assertEquals("$BLACK_MAN + $BLACK_WOMAN + $INTERRACIAL", read("i dont want to see tags like #BBC #Black #Interracial etc"))
        // The colour of things. "Black" there is nobody.
        for (t in listOf("black and white footage", "black and red lingerie", "black and blue bruises", "black or red nails", "blank screen", "small dick", "love handles", "love bites")) assertEquals(t, "\"${t.replace(" or ", " and ")}\"", read(t))
        assertEquals("\"black and white\"", read("b&w clips"))
        assertEquals("\"small dick\"", read("small dick pics"))
        assertEquals("$BLACK_MAN + $BLACK_WOMAN + feet", read("black and feet"))
        assertEquals("feet + \"makeup\"", read("feet, make-up"))
    }

    /** What you say you do like, or what may stay, is not hidden. */
    @Test fun whatMayStayIsLeftOut() {
        assertEquals(MEN_ONLY, read("gay stuff but lesbians are fine"))
        assertEquals(MEN_ONLY, read("men but not women"))
        assertEquals(MEN_ONLY, read("men, unless there's a woman"))
        assertEquals(MEN_ONLY, read("men instead of women"))
        assertEquals(BLACK_MAN, read("black men, not white men"))
        assertEquals(BLACK_MAN, read("i prefer white women, hide black men"))
        assertEquals(BLACK_WOMAN, read("black men are fine, black women not"))
        for (t in listOf("i like women", "I love interracial", "only show me women", "i only want white people", "everything except white women", "anything but white women")) assertEquals(t, "", read(t))
    }

    @Test fun nothingInNothingOut() {
        for (t in listOf("", "   ", "???", "...", "\n", "please", "stuff", "i don't like", "no", "\uD83C\uDF46")) assertEquals(t, emptyList<Want>(), DislikeWords.read(t))
        // Not a word the lists know, but words: they are kept.
        assertEquals(listOf(Want(null, "日本")), DislikeWords.read("日本"))
        assertEquals(listOf(Want(null, "café")), DislikeWords.read("Cafe\u0301"))
    }

    /** Whatever is pasted there by mistake: an answer, not a crash. */
    @Test fun aPageOfTextDoesntStopTheApp() {
        for (t in listOf("black men ", "no a the any single other ", "men, ", "no women or ", "i like ", "a", "interracia", "\n- ", "' ", "black and white ")) DislikeWords.read(t.repeat(100_000 / t.length))
        assertEquals(BLACK_MAN, read("black men ".repeat(5000)))
    }

    @Test fun theOtherKindsThePictureCheckKnows() {
        val expected = mapOf("trans women" to "trans", "Femboys" to "trans", "lesbians" to "women only", "girl on girl" to "women only", "asians" to "asian", "Latinas" to "latin", "indian girls" to "indian", "fat women" to "fat", "BBW" to "fat",
            "old women" to "old", "grannies" to "old", "hairy pussy" to "hairy", "tattooed girls" to "tattoos", "women with tattoos" to "tattoos", "Feet" to "feet", "i don't like feet stuff" to "feet", "hentai" to "cartoon", "3D animation" to "cartoon", "drawn or animated" to "cartoon", "cartoons" to "cartoon",
            "dildos" to "toys", "BDSM" to "bondage", "gangbangs" to "group", "golden showers" to "pee", "public sex" to "outdoors", "pregnant women" to "pregnant", "fake tits" to "huge breasts", "small tits" to "small breasts", "facials" to "cum", "anal" to "anal",
            "pegging" to "pegging", "I dont want pegging" to "pegging", "men getting pegged" to "pegging", "women with strap-ons" to "pegging", "femdom" to "femdom", "femsub stuff" to "femdom", "women in charge" to "femdom", "dominant women" to "femdom", "a dominatrix" to "femdom", "Mistresses" to "femdom",
            "strap-ons" to "pegging", "women with a strap on" to "pegging", "girls with strapons" to "pegging", "cock and ball torture" to "femdom", "cock & ball torture, feet" to "femdom + feet", "Cock-and-ball torture" to "femdom", "cock&ball torture" to "femdom", "CBT (cock and ball torture)" to "femdom", "cock and ball torture (CBT)" to "femdom",
            "cuckold" to "cuckold", "cuckolds" to "cuckold", "cucks" to "cuckold",
            // What only sounds like it stays what was typed.
            "submissive women" to "\"submissive women\"", "husbands" to "\"husbands\"", "lesbians with strap ons" to "\"lesbians with strap ons\"")
        assertEquals(expected, expected.mapValues { read(it.key) })
        assertEquals("$MEN_ONLY + women only + trans", read("LGBT stuff"))
    }

    @Test fun chipsSayWhatWasUnderstood() {
        assertEquals(listOf("Black men", "Black women", "Interracial", "Men only", "Pegging", "Women in charge", "Cuckold", "Drawn or animated"), DislikeWords.MAIN.map(DislikeWords::label))
        assertEquals("$PEGGING + $FEMDOM", read("I dont want pegging or femsub stuff neither"))
        assertEquals("Men only", DislikeWords.label(DislikeWords.read("dudes").single()))
        assertEquals("Women with glasses", DislikeWords.label(DislikeWords.read("I don't like women with glasses, please").single()))
        // However it was typed, it is the same want, so it is kept once.
        assertEquals(DislikeWords.read("BBC"), DislikeWords.read("black guys"))
        assertEquals(DislikeWords.of(BLACK_MAN), DislikeWords.read("black guys").single())
    }

    private fun clip(id: String = "somename", tags: List<String> = emptyList(), niches: List<String> = emptyList(), title: String = "", site: OnlineSource? = null) = Clip(id = (site?.prefix ?: "") + id, hd = "https://x/$id.mp4", sd = null,
        thumb = null, duration = 5.0, width = 1, height = 1, hasAudio = false, user = "", created = 0, sources = setOfNotNull(site?.label), tags = tags, niches = niches, description = title)

    /** What keeps "men only" from hiding a clip, wherever the woman is named. */
    @Test fun aWomanIsSeenInTagsNichesAndTitles() {
        for (t in listOf("Girls", "Big Tits", "Wife", "MILF", "Boobs", "Lesbian", "MMF", "Cowgirl", "RealGirls", "hotwifestories", "Woman's POV", "Pussy Licking", "Step-Sister", "Daughter", "Egirl")) {
            assertTrue(t, Evidence.namesWoman(clip(tags = listOf("Male", t))))
            assertTrue(t, Evidence.namesWoman(clip(niches = listOf(t))))
            assertTrue(t, Evidence.namesWoman(clip(site = OnlineSource.Reddit, title = "this is $t")))
            assertTrue("a RedGifs caption: $t", Evidence.namesWoman(clip(title = t)))
        }
        for (t in listOf("Male", "Solo Male", "Gay", "Boy Pussy", "BoyPussy", "boypussy", "Big Dick", "Bear", "Amateur", "Man Pussy", "no girls allowed", "guys without women")) assertFalse(t, Evidence.namesWoman(clip(tags = listOf(t))))
        assertFalse(Evidence.namesWoman(clip()))
    }

    @Test fun tagNamesAreTheSameWhateverTheirSpelling() {
        for (n in listOf("BBC Slut", "bbc slut", "bbc-slut", "BBC_Slut", "BBCSlut", "#BBCslut", " bbc  slut ")) assertEquals(n, "bbcslut", Evidence.key(n))
        assertEquals(Evidence.key("Café"), Evidence.key("Cafe\u0301"))
        assertFalse(Evidence.key("Black") == Evidence.key("Tori Black"))
        assertFalse(Evidence.key("Tights") == Evidence.key("Tight"))
        assertEquals("日本", Evidence.key("日本"))
        assertEquals("", Evidence.key(" #- "))
    }

    @Test fun aClipsOwnWordsNameAWant() {
        fun says(concept: String, c: Clip) = Evidence.byWords(DislikeWords.of(concept), c)
        assertTrue(says(BLACK_MAN, clip(tags = listOf("Amateur", "BBC"))))
        assertTrue(says(BLACK_MAN, clip(tags = listOf("Blacked"))))
        assertTrue(says(INTERRACIAL, clip(tags = listOf("Blacked"))))
        assertTrue(says(BLACK_WOMAN, clip(tags = listOf("Ebony"))))
        assertTrue(says(INTERRACIAL, clip(niches = listOf("Interracial Couples"))))
        assertTrue(says(BLACK_WOMAN, clip(site = OnlineSource.Reddit, tags = listOf("BlackGirls"), title = "hello")))
        // Performers' names and things that are black.
        for (t in listOf("Tori Black", "Black Dress", "Black", "Black Hair")) for (c in listOf(BLACK_MAN, BLACK_WOMAN, INTERRACIAL)) assertFalse("$t $c", says(c, clip(tags = listOf(t))))
        // Men only: never when a woman is named.
        assertTrue(says(MEN_ONLY, clip(tags = listOf("Gay", "Blowjob"))))
        assertTrue(says(MEN_ONLY, clip(tags = listOf("Solo Male"))))
        assertFalse(says(MEN_ONLY, clip(tags = listOf("Gay", "Big Tits"))))
        assertFalse(says(MEN_ONLY, clip(tags = listOf("Male", "Female"))))
        assertFalse(says(MEN_ONLY, clip(tags = listOf("Solo Male"), title = "for my girlfriend")))
        assertFalse(says(MEN_ONLY, clip(tags = listOf("Amateur"))))
        // Own words: a tag or niche of that name.
        assertTrue(Evidence.byWords(Want(null, "tan lines"), clip(tags = listOf("Tan Line"))))
        assertFalse(Evidence.byWords(Want(null, "tan lines"), clip(tags = listOf("Tan"))))
    }
}
