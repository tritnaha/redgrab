package app.redgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningSpliceTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    /** Samples and settings are only joined when they are in the form with start codes; anything else is left to the slow way. */
    @Test fun aStartCodeIsToldFromALength() {
        assertTrue(OpeningSplice.startsWithStartCode(bytes(0, 0, 0, 1, 0x67, 0x64)))
        assertTrue(OpeningSplice.startsWithStartCode(bytes(0, 0, 1, 0x68, 0xEE)))
        // A sample that begins with its length instead (as in the file itself).
        assertFalse(OpeningSplice.startsWithStartCode(bytes(0, 0, 0x12, 0x34, 0x65)))
        assertFalse(OpeningSplice.startsWithStartCode(bytes(0, 0, 0, 2, 0x09)))
        assertFalse(OpeningSplice.startsWithStartCode(bytes(0, 0, 1)))
        assertFalse(OpeningSplice.startsWithStartCode(ByteArray(0)))
    }

    @Test fun theFirstUnitIsNamed() {
        assertEquals(7, OpeningSplice.firstUnit(bytes(0, 0, 0, 1, 0x67, 0x64)))
        assertEquals(8, OpeningSplice.firstUnit(bytes(0, 0, 1, 0x68, 0xEE)))
        assertEquals(5, OpeningSplice.firstUnit(bytes(0, 0, 0, 1, 0x65, 0x88)))
        assertEquals(-1, OpeningSplice.firstUnit(bytes(0, 0, 0x12, 0x34, 0x65)))
        assertEquals(-1, OpeningSplice.firstUnit(bytes(0, 0, 0, 1)))
    }

    /** The blurred picture stands for the fifth of a second the slow way covers. */
    @Test fun theLeadIsAsLongAsTheCoveredOpening() {
        assertEquals(ClipExporter.OPENING_MS * 1000, OpeningSplice.LEAD_US)
    }
}
