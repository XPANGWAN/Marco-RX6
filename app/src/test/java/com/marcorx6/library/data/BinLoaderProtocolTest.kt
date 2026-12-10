package com.marcorx6.library.data

import org.junit.Assert.*
import org.junit.Test

class BinLoaderProtocolTest {
    @Test fun readsTotalPackageSizeFromPkgHeaderOffset430NotBodyOffset() {
        val header = ByteArray(0x1000)
        header[0] = 0x7f
        header[1] = 0x43
        header[2] = 0x4e
        header[3] = 0x54
        val buffer = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.BIG_ENDIAN)
        buffer.putLong(0x20, 0x2000L) // body_offset
        buffer.putLong(0x430, 0x50BB0000L) // pkg_size
        assertEquals(0x50BB0000L, BinLoaderProtocol.readPackageSize(header))
        assertNull(BinLoaderProtocol.readPackageSize(ByteArray(0x437)))
        assertNull(BinLoaderProtocol.readPackageSize(ByteArray(0x1000)))
    }

    @Test fun acceptsDifferentTwoCharacterContentIdRevisionSuffixes() {
        listOf(
            "UP0001-CUSA00000_00-ABCDEFGHIJKLMNOP",
            "EP0001-CUSA00000_01-ABCDEFGHIJKLMNOP",
            "JP0001-CUSA00000_A2-ABCDEFGHIJKLMNOP"
        ).forEach { id ->
            val header = ByteArray(0x1000)
            id.toByteArray(Charsets.US_ASCII).copyInto(header, 0x40)
            assertEquals(id, BinLoaderProtocol.readContentId(header))
        }
    }

    @Test fun readsOnlyAWellFormed36CharacterPs4ContentId() {
        val header = ByteArray(0x1000)
        val id = "UP0001-CUSA00000_00-ABCDEFGHIJKLMNOP"
        id.toByteArray(Charsets.US_ASCII).copyInto(header, 0x40)
        assertEquals(id, BinLoaderProtocol.readContentId(header))
        header[0x40] = '!'.code.toByte()
        assertNull(BinLoaderProtocol.readContentId(header))
        assertNull(BinLoaderProtocol.readContentId(ByteArray(0x63)))
    }

    @Test fun readsPkgDigestFieldForManifestWithoutAssumingItsHashFormula() {
        val header = ByteArray(0x1000)
        val digest = ByteArray(0x20) { (it + 1).toByte() }
        digest.copyInto(header, 0xFE0)
        assertEquals(
            digest.joinToString("") { "%02X".format(it) },
            BinLoaderProtocol.readPackageDigestField(header)
        )
        assertNull(BinLoaderProtocol.readPackageDigestField(ByteArray(0xFFF)))
    }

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

    @Test fun splitsLargePackagesIntoContiguousIndependentPieces() {
        val total = 4_500_000_123L
        val pieces = BinLoaderProtocol.planPieces(total)
        val pieceBytes = 1_073_741_824L
        assertEquals(5, pieces.size)
        assertEquals(0L, pieces.first().offset)
        assertEquals(pieceBytes, pieces.first().size)
        assertEquals(pieceBytes, pieces[1].offset)
        assertEquals(pieceBytes, pieces[1].size)
        assertEquals(4L * pieceBytes, pieces.last().offset)
        assertEquals(total - 4L * pieceBytes, pieces.last().size)
        assertEquals(total - 1L, pieces.last().endInclusive)
        assertTrue(pieces.zipWithNext().all { (a, b) -> a.endInclusive + 1L == b.offset })
        assertEquals(466, BinLoaderProtocol.planPieces(500_000_000_000L).size)
        assertEquals(500, BinLoaderProtocol.planPieces(500L * 1_073_741_824L).size)
    }

    @Test fun keepsSmallPackageAsOnePieceAndRejectsInvalidSizes() {
        assertEquals(1, BinLoaderProtocol.planPieces(1_024L).size)
        try {
            BinLoaderProtocol.planPieces(0L)
            fail("Expected invalid size to be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun parsesPieceRelativeHttpRangesAndRejectsInvalidRanges() {
        val whole = BinLoaderProtocol.parseRequestRange(null, 1000)
        assertNotNull(whole)
        assertEquals(0L, whole!!.start)
        assertEquals(999L, whole.endInclusive)
        val partial = BinLoaderProtocol.parseRequestRange("bytes=120-199", 1000)
        assertNotNull(partial)
        assertEquals(120L, partial!!.start)
        assertEquals(199L, partial.endInclusive)
        val openEnded = BinLoaderProtocol.parseRequestRange("bytes=900-", 1000)
        assertNotNull(openEnded)
        assertEquals(999L, openEnded!!.endInclusive)
        assertNull(BinLoaderProtocol.parseRequestRange("bytes=1000-1100", 1000))
        assertNull(BinLoaderProtocol.parseRequestRange("bytes=10-9", 1000))
        assertNull(BinLoaderProtocol.parseRequestRange("bytes=0-1,4-5", 1000))
    }

    @Test fun detectsCompletePieceCoverageAcrossOutOfOrderRanges() {
        val ranges = listOf(
            BinLoaderProtocol.ByteRange(50, 99),
            BinLoaderProtocol.ByteRange(0, 24),
            BinLoaderProtocol.ByteRange(20, 59),
            BinLoaderProtocol.ByteRange(100, 149)
        )
        assertTrue(BinLoaderProtocol.coversWholeResource(ranges, 150))
        assertFalse(BinLoaderProtocol.coversWholeResource(ranges.dropLast(1), 150))
        assertFalse(
            BinLoaderProtocol.coversWholeResource(
                listOf(BinLoaderProtocol.ByteRange(0, 40), BinLoaderProtocol.ByteRange(50, 99)),
                100
            )
        )
    }

    @Test fun acceptsChunkedExactRangesWithoutContentLength() {
        assertTrue(BinLoaderProtocol.isAcceptableHeaderResponse(206, "bytes 0-4095/9000", -1L, 0, 4095))
        assertTrue(BinLoaderProtocol.isAcceptableHeaderResponse(206, "bytes 100-199/9000", 100L, 100, 199))
        assertFalse(BinLoaderProtocol.isAcceptableHeaderResponse(206, "bytes 100-199/9000", 99L, 100, 199))
        assertFalse(BinLoaderProtocol.isAcceptableHeaderResponse(206, "bytes 99-199/9000", -1L, 100, 199))
    }

    @Test fun acceptsInitial200WithoutLengthButNeverMiddleOfFile() {
        assertTrue(BinLoaderProtocol.isAcceptableHeaderResponse(200, null, -1L, 0, 4095))
        assertTrue(BinLoaderProtocol.isAcceptableHeaderResponse(200, null, 9000L, 0, 4095))
        assertFalse(BinLoaderProtocol.isAcceptableHeaderResponse(200, null, -1L, 4096, 8191))
        assertFalse(BinLoaderProtocol.isAcceptableHeaderResponse(200, null, 3000L, 0, 4095))
    }

    @Test fun retriesOnlyTransientUpstreamHttpStatuses() {
        listOf(408, 425, 429, 500, 502, 503, 504).forEach {
            assertTrue("Expected HTTP $it to be retryable", BinLoaderProtocol.isRetryableUpstreamStatus(it))
        }
        listOf(200, 206, 301, 302, 403, 404, 416).forEach {
            assertFalse("HTTP $it must not be retried as a transient failure", BinLoaderProtocol.isRetryableUpstreamStatus(it))
        }
    }

    @Test fun requiresExactRequestedRangeAndLength() {
        assertTrue(BinLoaderProtocol.isExactRange(206, "bytes 100-199/1000", 100, 100, 199, 1000))
        assertFalse(BinLoaderProtocol.isExactRange(200, "bytes 100-199/1000", 100, 100, 199, 1000))
        assertFalse(BinLoaderProtocol.isExactRange(206, "bytes 99-199/1000", 101, 100, 199, 1000))
        assertFalse(BinLoaderProtocol.isExactRange(206, "bytes 100-199/1000", 99, 100, 199, 1000))
        assertTrue(BinLoaderProtocol.isExactRange(206, "bytes 100-199/1000", -1, 100, 199, 1000))
    }
}
