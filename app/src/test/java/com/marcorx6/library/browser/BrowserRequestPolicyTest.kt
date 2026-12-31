package com.marcorx6.library.browser

import com.marcorx6.library.browser.core.BrowserRequestPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserRequestPolicyTest {
    @Test fun acceptsHttpsAndPreservesSignedQuery() {
        val result = BrowserRequestPolicy.evaluate("https://cdn.example.com/file.pkg?token=a%2Fb")
        assertTrue(result.allowed)
        assertEquals("https://cdn.example.com/file.pkg?token=a%2Fb", result.normalizedUrl)
    }

    @Test fun preservesHttpForSitesWithoutTls() {
        val result = BrowserRequestPolicy.evaluate("http://legacy.example.com/a.pkg?x=1")
        assertTrue(result.allowed)
        assertEquals("http://legacy.example.com/a.pkg?x=1", result.normalizedUrl)
    }

    @Test fun explicitHttpsUpgradePreservesPathAndQuery() {
        val result = BrowserRequestPolicy.evaluate("http://cdn.example.com/a.pkg?x=1", allowHttpUpgrade = true)
        assertTrue(result.allowed)
        assertEquals("https://cdn.example.com/a.pkg?x=1", result.normalizedUrl)
    }

    @Test fun rejectsUnsupportedSchemesAndCredentials() {
        assertFalse(BrowserRequestPolicy.evaluate("file:///sdcard/a.pkg").allowed)
        assertFalse(BrowserRequestPolicy.evaluate("content://com.example.provider/item").allowed)
        assertFalse(BrowserRequestPolicy.evaluate("javascript:alert(1)").allowed)
        assertFalse(BrowserRequestPolicy.evaluate("data:text/html,hello").allowed)
        assertFalse(BrowserRequestPolicy.evaluate("https://user:pass@example.com/").allowed)
    }

    @Test fun appliesTheSamePolicyToEmbeddedFrameDestinations() {
        // The policy is deliberately context-independent: iframe destinations
        // must not receive a more permissive scheme/host policy than top-level URLs.
        assertFalse(BrowserRequestPolicy.evaluate("http://127.0.0.1:8080/frame").allowed)
        assertFalse(BrowserRequestPolicy.evaluate("file:///sdcard/private.html").allowed)
        assertTrue(BrowserRequestPolicy.evaluate("https://cdn.example.com/frame").allowed)
    }

    @Test fun rejectsLoopbackAndLocalDestinations() {
        assertFalse(BrowserRequestPolicy.evaluate("http://127.0.0.1:8080/").allowed)
        assertFalse(BrowserRequestPolicy.evaluate("https://router.local/").allowed)
    }

    @Test fun rejectsCarrierGradeNatAndUniqueLocalIpv6Literals() {
        assertFalse(BrowserRequestPolicy.evaluate("http://100.64.0.1/").allowed)
        assertFalse(BrowserRequestPolicy.evaluate("http://[fc00::1]/").allowed)
    }

    @Test fun rejectsMalformedNumericIpLiteralsInsteadOfTreatingThemAsHosts() {
        assertFalse(BrowserRequestPolicy.evaluate("http://999.999.999.999/").allowed)
    }
}
