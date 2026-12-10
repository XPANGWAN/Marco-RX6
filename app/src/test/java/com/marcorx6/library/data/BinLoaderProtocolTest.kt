package com.marcorx6.library.data

import org.junit.Assert.*
import org.junit.Test

class BinLoaderProtocolTest {
    @Test fun parsesExactContentRange() {
        val range = BinLoaderProtocol.parseContentRange("bytes 200-299/1000")
        assertNotNull(range)
        assertEquals(200L, range!!.start)
        assertEquals(299L, range.endInclusive)
        assertEquals(100L, range.length)
        assertEquals(1000L, range.total)
    }

    @Test fun rejectsMalformedAndUnknownRanges() {
        assertNull(BinLoaderProtocol.parseContentRange("bytes 0-99/*"))
        assertNull(BinLoaderProtocol.parseContentRange("bytes 10-9/100"))
        assertNull(BinLoaderProtocol.parseContentRange("bytes 0-100/100"))
        assertNull(BinLoaderProtocol.parseContentRange("items 0-9/10"))
        assertNull(BinLoaderProtocol.parseContentRange(null))
    }

    @Test fun requiresExactRequestedRangeAndLength() {
        assertTrue(BinLoaderProtocol.isExactRange(206, "bytes 100-199/1000", 100, 100, 199, 1000))
        assertFalse(BinLoaderProtocol.isExactRange(200, "bytes 100-199/1000", 100, 100, 199, 1000))
        assertFalse(BinLoaderProtocol.isExactRange(206, "bytes 99-199/1000", 101, 100, 199, 1000))
        assertFalse(BinLoaderProtocol.isExactRange(206, "bytes 100-199/1000", 99, 100, 199, 1000))
    }
}
