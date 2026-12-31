package com.marcorx6.library.browser

import com.marcorx6.library.browser.adblock.BrowserAdBlockEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAdBlockEngineTest {
    @Test fun appliesDomainRulesAndExceptions() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||ads.example^", "@@||allowed.ads.example^"))
        assertTrue(engine.shouldBlock("https://ads.example/banner.js", "https://site.test/", false))
        assertTrue(engine.shouldBlock("https://sub.ads.example/banner.js", "https://site.test/", false))
        assertFalse(engine.shouldBlock("https://allowed.ads.example/banner.js", "https://site.test/", false))
        assertFalse(engine.shouldBlock("https://ads.example/banner.js", "https://ads.example/", false))
    }
    @Test fun supportsDomainScopedRulesAndExceptions() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||ads.example^\$domain=publisher.test|~allowed.publisher.test",
            "@@||safe.ads.example^\$domain=publisher.test"))
        assertTrue(engine.shouldBlock("https://ads.example/ad.js", "https://publisher.test/", false))
        assertFalse(engine.shouldBlock("https://ads.example/ad.js", "https://allowed.publisher.test/", false))
        assertFalse(engine.shouldBlock("https://ads.example/ad.js", "https://other.test/", false))
        assertFalse(engine.shouldBlock("https://safe.ads.example/ad.js", "https://publisher.test/", false))
    }
    @Test fun supportsUrlPathWildcardsAndSeparators() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||cdn.example/banners/*/ad.js^"))
        assertTrue(engine.shouldBlock("https://cdn.example/banners/728/ad.js?size=728", "https://site.test/", false))
        assertTrue(engine.shouldBlock("https://cdn.example/banners/728/ad.js", "https://site.test/", false))
        assertFalse(engine.shouldBlock("https://cdn.example/images/logo.png", "https://site.test/", false))
        assertFalse(engine.shouldBlock("https://notcdn.example/banners/728/ad.js", "https://site.test/", false))
    }
    @Test fun urlPatternExceptionsOverrideMatchingBlockRules() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||cdn.example/banners/*/ad.js^", "@@||cdn.example/banners/allowed/ad.js^"))
        assertTrue(engine.shouldBlock("https://cdn.example/banners/blocked/ad.js?x=1", "https://site.test/", false))
        assertFalse(engine.shouldBlock("https://cdn.example/banners/allowed/ad.js?x=1", "https://site.test/", false))
    }
    @Test fun appliesUrlPatternDomainScopes() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||cdn.example/ad.js\$domain=publisher.test|~allowed.publisher.test"))
        assertTrue(engine.shouldBlock("https://cdn.example/ad.js", "https://publisher.test/", false))
        assertFalse(engine.shouldBlock("https://cdn.example/ad.js", "https://allowed.publisher.test/", false))
        assertFalse(engine.shouldBlock("https://cdn.example/ad.js", "https://other.test/", false))
    }
    @Test fun ignoresUnsupportedModifiersInsteadOfBroadeningThem() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||ads.example^\$script"))
        assertFalse(engine.shouldBlock("https://ads.example/ad.js", "https://publisher.test/", false))
    }
    @Test fun hostsFileEntriesBlockEveryListedHost() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("0.0.0.0 ads-one.example ads-two.example"))
        assertTrue(engine.shouldBlock("https://ads-one.example/a.js", "https://publisher.test/", false))
        assertTrue(engine.shouldBlock("https://cdn.ads-two.example/a.js", "https://publisher.test/", false))
    }
    @Test fun publisherSubdomainDoesNotBypassAdRule() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||ads.publisher.test^"))
        assertTrue(engine.shouldBlock("https://ads.publisher.test/ad.js", "https://publisher.test/", false))
    }
    @Test fun neverBlocksMainFrameOrWhenDisabled() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||ads.example^"))
        assertFalse(engine.shouldBlock("https://ads.example/", "https://site.test/", true))
        engine.enabled = false
        assertFalse(engine.shouldBlock("https://ads.example/a.js", "https://site.test/", false))
    }
    @Test fun doesNotMatchLookalikeDomains() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||ads.example^"))
        assertFalse(engine.shouldBlock("https://notads.example/a.js", "https://site.test/", false))
    }
    @Test fun blocksAdRedirectsAndPopupDestinationsButKeepsOrdinarySites() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||popads.net^", "||doubleclick.net^"))

        assertTrue(engine.shouldBlockNavigation("https://popads.net/click", "https://publisher.test/article"))
        assertTrue(engine.shouldBlockNavigation("https://sub.doubleclick.net/open", "about:blank"))
        assertFalse(engine.shouldBlockNavigation("https://publisher.test/next", "https://publisher.test/article"))
        assertFalse(engine.shouldBlockNavigation("https://cdn.publisher.test/file.pkg", "https://publisher.test/article"))
    }

    @Test fun navigationExceptionsOverridePopupAndRedirectRules() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||ads.example^", "@@||safe.ads.example^"))

        assertTrue(engine.shouldBlockNavigation("https://ads.example/landing", "https://publisher.test/"))
        assertFalse(engine.shouldBlockNavigation("https://safe.ads.example/landing", "https://publisher.test/"))
    }

    @Test fun userAllowlistOverridesRulesAndUserBlocklistOverridesFirstPartyException() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||ads.example^"))
        engine.userAllowedHosts = setOf("ads.example")
        engine.userBlockedHosts = setOf("publisher.test")

        assertFalse(engine.shouldBlock("https://ads.example/ad.js", "https://publisher.test/", false))
        assertTrue(engine.shouldBlock("https://publisher.test/ad.js", "https://publisher.test/", false))
    }

}
