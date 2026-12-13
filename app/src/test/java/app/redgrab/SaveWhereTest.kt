package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Remember this choice" on the save question, and the setting that shows the same. */
class SaveWhereTest {
    @Test fun anAnswerIsKeptOnlyWhenItIsToBeRemembered() {
        assertEquals(SaveWhere.PHONE, SaveWhere.after(online = false, remember = true))
        assertEquals(SaveWhere.ONLINE, SaveWhere.after(online = true, remember = true))
        // Without the tick it is asked every time: also when an answer was remembered before and the tick was taken away.
        assertEquals(SaveWhere.ASK, SaveWhere.after(online = false, remember = false))
        assertEquals(SaveWhere.ASK, SaveWhere.after(online = true, remember = false))
    }

    @Test fun aRememberedAnswerKeepsTheQuestionAwayUnlessSaveIsHeld() {
        assertTrue(SaveWhere.asks(SaveWhere.ASK, ask = false))
        assertFalse(SaveWhere.asks(SaveWhere.PHONE, ask = false))
        assertFalse(SaveWhere.asks(SaveWhere.ONLINE, ask = false))
        assertTrue(SaveWhere.asks(SaveWhere.PHONE, ask = true))
        assertTrue(SaveWhere.asks(SaveWhere.ONLINE, ask = true))
        // Something this version doesn't know is asked about.
        assertTrue(SaveWhere.asks("elsewhere", ask = false))
    }
}
