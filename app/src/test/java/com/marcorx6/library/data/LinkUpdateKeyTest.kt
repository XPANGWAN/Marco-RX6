package com.marcorx6.library.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkUpdateKeyTest {
    @Test fun normalizesBloggerNumericAndTagIdsToTheSameKey() {
        assertEquals("123456", LinkUpdateKey.normalizePostId("123456"))
        assertEquals("123456", LinkUpdateKey.normalizePostId("tag:blogger.com,1999:blog-987.post-123456"))
        assertEquals("123456", LinkUpdateKey.normalizePostId("post-123456"))
    }

    @Test fun normalizesPostUrlAliasesAndTrackingParameters() {
        assertEquals(
            "example.blogspot.com/2026/12/game.html",
            LinkUpdateKey.normalizePostUrl("https://www.example.blogspot.com/2026/12/game.html/?utm_source=app#top")
        )
        assertEquals(
            "example.blogspot.com/2026/12/game.html",
            LinkUpdateKey.normalizePostUrl("https://example.blogspot.com/2026/12/game.html")
        )
    }

    @Test fun normalizesArabicAndLatinTitles() {
        assertEquals(
            LinkUpdateKey.normalizeTitle("UNCHARTED: لُعْبَة!"),
            LinkUpdateKey.normalizeTitle("uncharted لعبة")
        )
    }
}
