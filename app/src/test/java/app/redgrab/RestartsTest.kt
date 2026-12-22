package app.redgrab

import app.redgrab.ui.Restarts
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestartsTest {
    @Test fun aPlayerThatKeepsFailingIsLeftAlone() {
        val r = Restarts(max = 3, windowMs = 1000)
        assertTrue(r.again(0)); assertTrue(r.again(10)); assertTrue(r.again(20))
        assertFalse(r.again(30))
        // One failure now and then is always started again, and a tap starts the count over.
        assertTrue(r.again(1021))
        r.reset()
        assertTrue(r.again(1022)); assertTrue(r.again(1023)); assertTrue(r.again(1024)); assertFalse(r.again(1025))
    }
}
