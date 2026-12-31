package com.marcorx6.library.browser

import com.marcorx6.library.browser.adblock.BrowserFilterListRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserFilterListRepositoryTest {
    @Test fun keepsSupportedDomainAndHostsRulesOnly() {
        val parsed = BrowserFilterListRepository.parseSupportedLines(
            """
            ! EasyList comment
            ||ads.example^
            @@||safe.ads.example^
            0.0.0.0 tracker.example cdn.tracker.example
            ||ads.example^$domain=publisher.example|~allowed.publisher.example
            ||ads.example/banner.js
            ||ads.example^$script
            ##.sponsored
            ||wild*card.example^
            """.trimIndent()
        )

        assertEquals(
            listOf(
                "||ads.example^",
                "@@||safe.ads.example^",
                "0.0.0.0 tracker.example cdn.tracker.example",
                "||ads.example^\$domain=publisher.example|~allowed.publisher.example"
            ),
            parsed
        )
    }

    @Test fun ignoresBlankCommentsAndOverlongLines() {
        val parsed = BrowserFilterListRepository.parseSupportedLines(
            "! header\n\n" + "||" + "a".repeat(2_050) + "^\n||valid.example^"
        )
        assertEquals(listOf("||valid.example^"), parsed)
        assertTrue(parsed.none { it.startsWith("!") })
    }
}
