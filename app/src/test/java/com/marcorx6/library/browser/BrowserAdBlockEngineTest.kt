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

    @Test fun neverBlocksMainFrameOrWhenDisabled() {
        val engine = BrowserAdBlockEngine()
        engine.replaceFilters(listOf("||ads.example^"))
        assertFalse(engine.shouldBlock("https://ads.example/", "https://site.test/", true))
        engine.enabled = false
        assertFalse(engine.shouldBlock("https://ads.example/a.js", "https://site.test/", false))
    }
}
