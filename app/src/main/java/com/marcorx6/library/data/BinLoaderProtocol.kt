package com.marcorx6.library.data

/** Pure validation helpers shared by BinLoader transfer code and unit tests. */
internal object BinLoaderProtocol {
    data class ContentRange(val start: Long, val endInclusive: Long, val total: Long) {
        val length: Long get() = endInclusive - start + 1L
    }

    data class PieceRange(val index: Int, val offset: Long, val size: Long) {
        val endInclusive: Long get() = offset + size - 1L
    }

    data class ByteRange(val start: Long, val endInclusive: Long) {
        val length: Long get() = endInclusive - start + 1L
    }

    /** Parses one HTTP byte range relative to a piece URL. Null means malformed/out of bounds. */
    fun parseRequestRange(header: String?, resourceSize: Long): ByteRange? {
        if (resourceSize <= 0L) return null
        if (header.isNullOrBlank()) return ByteRange(0L, resourceSize - 1L)
        val match = Regex("""^bytes=(\d+)-(\d*)$""", RegexOption.IGNORE_CASE)
            .matchEntire(header.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].takeIf { it.isNotEmpty() }?.toLongOrNull()
            ?: (resourceSize - 1L)
        if (start < 0L || end < start || start >= resourceSize || end >= resourceSize) return null
        return ByteRange(start, end)
    }

    fun coversWholeResource(ranges: List<ByteRange>, resourceSize: Long): Boolean {
        if (resourceSize <= 0L || ranges.isEmpty()) return false
        var coveredUntil = 0L
        for (range in ranges.sortedBy { it.start }) {
            if (range.start > coveredUntil) return false
            if (range.endInclusive >= coveredUntil) coveredUntil = range.endInclusive + 1L
            if (coveredUntil >= resourceSize) return true
        }
        return false
    }

    /** Creates ordered, gap-free pieces whose URLs can each serve an independent byte stream. */
    // 1 GiB pieces keep offsets and piece lengths safely representable while
    // allowing packages up to 512 GiB (including the requested 500 GB range).
    fun planPieces(totalSize: Long, maxPieceBytes: Long = 1_073_741_824L, maxPieces: Int = 512): List<PieceRange> {
        require(totalSize > 0L) { "PKG size must be positive" }
        require(maxPieceBytes > 0L && maxPieces > 0) { "Invalid piece limits" }
        val countLong = totalSize / maxPieceBytes + if (totalSize % maxPieceBytes == 0L) 0L else 1L
        require(countLong <= maxPieces.toLong()) { "PKG requires too many split pieces" }
        var offset = 0L
        val result = List(countLong.toInt()) { index ->
            val pieceSize = minOf(maxPieceBytes, totalSize - offset)
            PieceRange(index, offset, pieceSize).also { offset += pieceSize }
        }
        check(offset == totalSize)
        check(result.first().offset == 0L && result.last().endInclusive == totalSize - 1L)
        check(result.zipWithNext().all { (a, b) -> a.endInclusive + 1L == b.offset })
        return result
    }

    /** Reads the authoritative total PKG size from the PS4 header (big-endian offset 0x430). */
    fun readPackageSize(header: ByteArray): Long? {
        if (header.size < 0x438) return null
        if (!header.copyOfRange(0, 4).contentEquals(byteArrayOf(0x7f, 0x43, 0x4e, 0x54))) return null
        val size = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.BIG_ENDIAN).getLong(0x430)
        return size.takeIf { it >= 0x1000L }
    }

    /** Reads and validates the fixed-width PS4 Content ID field (0x40..0x63). */
    fun readContentId(header: ByteArray): String? {
        if (header.size < 0x64) return null
        val value = String(header, 0x40, 0x24, Charsets.US_ASCII)
            .trimEnd('\u0000', ' ', '\r', '\n')
        return value.takeIf {
            it.length == 36 &&
                Regex("""[A-Z0-9]{6}-[A-Z0-9]{9}_00-[A-Z0-9]{16}""", RegexOption.IGNORE_CASE).matches(it)
        }
    }

    /**
     * PKG PackageDigest is SHA-256 over header bytes [0, 0xFE0).
     * This verifies the header digest; it is not a hash of the entire PKG payload.
     */
    fun readPackageDigest(header: ByteArray): String? {
        if (header.size < 0x1000) return null
        val expected = header.copyOfRange(0xFE0, 0x1000)
        val actual = java.security.MessageDigest.getInstance("SHA-256")
            .digest(header.copyOfRange(0, 0xFE0))
        if (!java.security.MessageDigest.isEqual(expected, actual)) return null
        return expected.joinToString("") { "%02X".format(it) }
    }

    fun parseContentRange(value: String?): ContentRange? {
        if (value.isNullOrBlank()) return null
        val match = Regex("""^bytes\s+(\d+)-(\d+)/(\d+)$""", RegexOption.IGNORE_CASE)
            .matchEntire(value.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull() ?: return null
        if (start < 0L || end < start || total <= end) return null
        return ContentRange(start, end, total)
    }

    /** Builds the DirectPackageInstaller manifest from the same ordered ranges used by the proxy. */
    fun buildManifestJson(
        host: String,
        port: Int,
        totalSize: Long,
        digest: String,
        pieces: List<PieceRange>
    ): String {
        require(host.isNotBlank() && port in 1..65535 && totalSize > 0L && digest.isNotBlank())
        require(pieces.isNotEmpty() && pieces.first().offset == 0L &&
            pieces.last().endInclusive == totalSize - 1L &&
            pieces.zipWithNext().all { (left, right) -> left.endInclusive + 1L == right.offset })
        val array = org.json.JSONArray()
        pieces.forEach { piece ->
            array.put(
                org.json.JSONObject()
                    .put("fileSize", piece.size)
                    .put("fileOffset", piece.offset)
                    .put("url", "http://$host:$port/pkg/${piece.index}")
                    .put("hashValue", "0000000000000000000000000000000000000000")
            )
        }
        return org.json.JSONObject()
            .put("originalFileSize", totalSize)
            .put("packageDigest", digest)
            .put("numberOfSplitFiles", pieces.size)
            .put("pieces", array)
            .toString()
    }

    /** HTTP statuses that commonly indicate a transient upstream failure. */
    fun isRetryableUpstreamStatus(statusCode: Int): Boolean =
        statusCode in setOf(408, 425, 429, 500, 502, 503, 504)

    /** Accepts exact 206 ranges even when Content-Length is omitted by chunked servers. */
    fun isAcceptableHeaderResponse(
        statusCode: Int,
        contentRange: String?,
        contentLength: Long,
        start: Long,
        endInclusive: Long
    ): Boolean {
        if (start < 0L || endInclusive < start) return false
        val expected = endInclusive - start + 1L
        if (statusCode == 206) {
            val range = parseContentRange(contentRange) ?: return false
            return range.start == start && range.endInclusive == endInclusive &&
                (contentLength == -1L || contentLength == expected)
        }
        return statusCode == 200 && start == 0L &&
            (contentLength == -1L || contentLength >= expected)
    }

    fun isExactRange(
        statusCode: Int,
        contentRange: String?,
        contentLength: Long,
        start: Long,
        endInclusive: Long,
        total: Long
    ): Boolean {
        val range = parseContentRange(contentRange) ?: return false
        return statusCode == 206 &&
            range.start == start &&
            range.endInclusive == endInclusive &&
            range.total == total &&
            (contentLength == -1L || contentLength == endInclusive - start + 1L)
    }
}
