package com.marcorx6.library.data

/** Pure validation helpers shared by BinLoader transfer code and unit tests. */
internal object BinLoaderProtocol {
    data class ContentRange(val start: Long, val endInclusive: Long, val total: Long) {
        val length: Long get() = endInclusive - start + 1L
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
            contentLength == endInclusive - start + 1L
    }
}
