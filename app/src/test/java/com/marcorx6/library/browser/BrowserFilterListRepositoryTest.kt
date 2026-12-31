package com.marcorx6.library.browser

import com.marcorx6.library.browser.adblock.BrowserFilterListRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class BrowserFilterListRepositoryTest {
    @Test fun keepsSupportedNetworkPatternsAndHostsRulesOnly() {
        val input = listOf(
            "! comment",
            "||ads.example^",
            "@@||safe.ads.example^",
            "0.0.0.0 tracker.example cdn.tracker.example",
            "||ads.example^\$domain=publisher.example|~allowed.publisher.example",
            "||ads.example/banner.js",
            "||ads.example/banners/*/ad^",
            "||ads.example^\$script",
            "||ads.example^\$third-party",
            "##.sponsored",
            "||wild*card.example^"
        ).joinToString("\n")
        assertEquals(
            listOf(
                "||ads.example^",
                "@@||safe.ads.example^",
                "0.0.0.0 tracker.example cdn.tracker.example",
                "||ads.example^\$domain=publisher.example|~allowed.publisher.example",
                "||ads.example/banner.js",
                "||ads.example/banners/*/ad^",
            ),
            BrowserFilterListRepository.parseSupportedLines(input)
        )
    }

    @Test fun acceptsOnlyTrustedHttpsFilterSources() {
        assertTrue(BrowserFilterListRepository.isAllowedSource(URI("https://easylist.to/easylist/easylist.txt")))
        assertTrue(BrowserFilterListRepository.isAllowedSource(URI("https://easylist-downloads.adblockplus.org/easylist.txt")))
        assertTrue(!BrowserFilterListRepository.isAllowedSource(URI("http://easylist.to/easylist/easylist.txt")))
        assertTrue(!BrowserFilterListRepository.isAllowedSource(URI("https://evil.example/easylist.txt")))
        assertTrue(!BrowserFilterListRepository.isAllowedSource(URI("https://easylist.to.evil.example/list.txt")))
        assertTrue(!BrowserFilterListRepository.isAllowedSource(URI("https://user@easylist.to/list.txt")))
    }

    @Test fun enforcesDeclaredListSizeLimitAndAllowsUnknownLength() {
        assertTrue(BrowserFilterListRepository.isWithinSizeLimit(-1L))
        assertTrue(BrowserFilterListRepository.isWithinSizeLimit(8L * 1024L * 1024L))
        assertTrue(!BrowserFilterListRepository.isWithinSizeLimit(8L * 1024L * 1024L + 1L))
    }

    @Test fun ignoresBlankCommentsAndOverlongLines() {
        val parsed = BrowserFilterListRepository.parseSupportedLines(
            "! header\n\n" + "||" + "a".repeat(2_050) + "^\n||valid.example^"
        )
        assertEquals(listOf("||valid.example^"), parsed)
        assertTrue(parsed.none { it.startsWith("!") })
    }

    @Test fun rejectsMalformedHostnameLabelsInNetworkAndHostsRules() {
        val parsed = BrowserFilterListRepository.parseSupportedLines(
            "||-bad.example^\\n||bad-.example^\\n||good.example^\\n0.0.0.0 bad..host.example good-host.example"
        )
        assertEquals(listOf("||good.example^", "0.0.0.0 bad..host.example good-host.example").filter {
            it == "||good.example^"
        }, parsed)
    }
}
