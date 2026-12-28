package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The content filter's word lists: what a tag, niche, subreddit or title says about a clip nobody labelled. */
class ContentWordsTest {
    private val d = ContentPrefs.DEFAULT
    private fun shown(vararg texts: String, labels: List<String> = listOf("straight")) = ContentPrefs.allows(d, labels, texts.toList())
    private fun wrong(texts: List<String>, shown: Boolean) = assertEquals(emptyList<String>(), texts.filter { shown(it) != shown })

    @Test fun gayInAllItsSpellings() = wrong(listOf("Gay", "gays", "gay-porn", "Gay Couple", "GayCouples", "gaycouples", "GaySex", "gaysex", "gayporn", "GayBrosGoneWild", "gaybrosgonemild", "Gay4Pay", "Twink", "Twunks", "Yaoi", "Homosexual",
        "First gay kiss", "r/gaybrosgonewild", "Frotting", "frot", "M4M", "MxM", "MM", "MMM", "MSM", "BL", "Bara", "Muscle Bear", "Gay Bear", "gaybear", "Gay thread", "solo gay", "gay’s night"), shown = false)

    @Test fun transInAllItsSpellings() = wrong(listOf("Trans Woman", "TransGirls", "transgirls", "transwomen", "Transfem", "Femboi", "femboy", "GirlCock", "Girl Dick", "girldick", "Bussy", "Boy Pussy", "BoyPussy", "FTM", "MtF", "T-Girl", "tgirls",
        "Cross Dresser", "crossdressing", "My first femboy video", "Crossdressers", "crossdress", "Transsexuals", "transexuals", "Trannies", "Transvestite", "Ladyboys", "Lady Boy", "She Male"), shown = false)

    @Test fun aManAloneWithoutTheSiteSayingSo() = wrong(listOf("Solo Male", "solo-male", "SoloMale", "solomale", "Male Solo", "Solo Guy", "Male Masturbation", "Men Only", "MaleOnly", "male on male", "Man on man", "guys on guys", "GuyOnGuy", "dude on dude",
        "Bisexual Men", "bi guys", "Male", "Males", "Men", "Guys", "Hot Guys", "Naked Men", "Bear", "Hunks", "Jock", "Otter"), shown = false)

    @Test fun whatOnlyLooksLikeIt() = wrong(listOf("Gayle", "Nagaya", "Transparent Dress", "Translucent", "Twinkies", "Trans Am", "Trans Europe Express", "My gay best friend watches", "her gay friend", "Not gay", "non-gay", "this isn't gay", "No gay / trans thread",
        "No gays, no trans", "not gay or trans", "no trans or gay", "anti gay", "not male on male", "no solo guys", "No girl dick", "no T-Girls", "Male Moaning", "Male Dom", "Bearded", "Otterbox", "The bear outside", "Boyfriend", "My man", "Men only want one thing", "MMF", "Blonde", "Blowjob", "Ball", "Guy fucks his neighbour", ""), shown = true)

    /** "No" reaches only so far. */
    @Test fun aNoSomewhereElseDoesntCount() {
        assertFalse(shown("no more waiting, gay sex now"))
        assertFalse(shown("Never seen a gay clip like this"))
        assertFalse(shown("No Nut November, gay edition"))
    }

    /** The owner: clips with men in them stay; only gay sex and men with no woman there go. */
    @Test fun aClipThatNamesAWomanIsNeverHiddenForItsMen() {
        val men = listOf("Solo Male", "Male Masturbation", "Male", "Men", "Guys", "Bear", "Jock", "Hunk", "Bi Guys", "Man on Man", "Frotting", "MM", "BL", "Bisexual Male")
        val women = listOf("Female", "Girl", "girls", "Women", "Wife", "Wifes", "Hotwife", "Girlfriend", "MILF", "Mom", "Big Tits", "Boobs", "Pussy", "Squirting", "Femdom", "MMF", "MFM", "FFM", "CFNM", "PAWG", "BBW", "Babe", "Blonde", "Redhead", "Panties", "Lingerie",
            "Cowgirl", "Reverse Cowgirl", "Stepsister", "Step-Sister", "Sister", "Step-Daughter", "Aunt", "Cheerleader", "Maid", "Egirl", "Bimbo", "Skirt", "Underboob", "Braless", "Panty Peel", "Titjob", "Tittyfuck", "FMM", "FPOV", "Mistress", "RealGirls", "Pussyjob", "she loves it")
        val hidden = men.flatMap { m -> women.filter { w -> !shown(m, w) || !shown(w, "Amateur", m) || !shown(m, w, labels = emptyList()) }.map { "$m + $it" } }
        assertEquals(emptyList<String>(), hidden)
        // The word "gay" itself means what it always meant.
        assertFalse(shown("Gay", "Big Tits"))
        assertFalse(shown("Boy Pussy", "Male"))
    }

    /** A bare "Male" says that a man is there, not that nobody else is. */
    @Test fun aManWithCompanyStays() {
        for (t in listOf("Blowjob", "Handjob", "Deepthroat", "Pegging", "Blow Job")) { assertTrue(t, shown("Male", t)); assertTrue(t, shown("Solo Male", t)) }
        for (t in listOf("Couple", "Creampie", "Fucking", "Threesome", "Missionary", "Hardcore Sex", "Gang Bang", "Facials", "Creampied", "Facefuck", "Oral", "Anal", "Cheating")) { assertTrue(t, shown("Male", t)); assertFalse(t, shown("Solo Male", t)) }
        assertFalse(shown("Male", "Cumshot", "Amateur"))
        // Men with men are what they are, whatever they do.
        assertFalse(shown("Man on Man", "Blowjob"))
    }

    @Test fun theOtherLabelsAreReadAsBefore() {
        assertEquals(setOf("lesbian"), ContentPrefs.labelsIn(listOf("Lesbians")))
        assertEquals(setOf("animated"), ContentPrefs.labelsIn(listOf("Hentai", "Rule34")))
        assertEquals(setOf("gay", "bisexual"), ContentPrefs.labelsIn(listOf("Bisexual Men")))
        assertEquals(emptySet<String>(), ContentPrefs.labelsIn(listOf("Amateur", "Beach")))
        // With "Gay" switched on nothing of this hides anything.
        assertTrue(ContentPrefs.allows(d + "gay", listOf("straight"), listOf("Solo Male", "Gay")))
        assertTrue(ContentPrefs.allows(ContentPrefs.ALL.toSet(), listOf("gay", "trans"), listOf("Gay", "FTM")))
    }

    private fun clip(id: String, tags: List<String> = emptyList(), title: String = "", sources: Set<String> = emptySet(), labels: List<String> = emptyList(), niches: List<String> = emptyList(), nicheIds: List<String> = emptyList()) =
        Clip(id = id, hd = "https://x/$id.mp4", sd = null, thumb = null, duration = 5.0, width = 1, height = 1, hasAudio = false, user = "", created = 0, sources = sources, tags = tags, niches = niches, nicheIds = nicheIds, sexuality = labels, description = title)

    /** A RedGifs clip has no title: its caption isn't judged. Elsewhere, and for a RedGifs clip found on Reddit, the title is. */
    @Test fun eachSiteIsJudgedByWhatItHas() {
        val reddit = setOf(OnlineSource.Reddit.label)
        assertEquals(listOf("Beach", "Seaside", "seaside"), ContentPrefs.texts(clip("somename", listOf("Beach"), "a caption", setOf("Online"), niches = listOf("Seaside"), nicheIds = listOf("seaside"))))
        assertEquals(listOf("Beach", "Reddit", "a title"), ContentPrefs.texts(clip("somename", listOf("Beach"), "a title", reddit)))
        assertEquals(listOf("4chan", "a thread"), ContentPrefs.texts(clip("4c-gif-1", title = "a thread", sources = setOf(OnlineSource.FourChan.label))))

        assertTrue(ContentPrefs.allows(d, clip("somename", listOf("Beach"), "my gay cousin filmed this")))
        assertFalse(ContentPrefs.allows(d, clip("somename", listOf("Beach"), "gay beach", reddit)))
        assertFalse(ContentPrefs.allows(d, clip("rd-abc", listOf("GayBrosGoneMild"), "hello", reddit)))
        assertFalse(ContentPrefs.allows(d, clip("4c-gif-1", title = "Gay thread")))
        assertTrue(ContentPrefs.allows(d, clip("4c-gif-1", title = "Blondes, no gay / trans")))
        assertFalse(ContentPrefs.allows(d, clip("somename", listOf("Beach"), labels = listOf("gay"))))
        // The caption of a RedGifs clip can only speak for it: the woman it names is there.
        assertFalse(ContentPrefs.allows(d, clip("somename", listOf("Male"))))
        assertTrue(ContentPrefs.allows(d, clip("somename", listOf("Male"), "with my girlfriend")))
    }
}
