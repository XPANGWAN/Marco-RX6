package com.marcorx6.library.browser

import com.marcorx6.library.browser.download.BrowserDownloadEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserDownloadEngineTest {
    @Test fun stripsPathTraversalAndControlCharacters() {
        assertEquals("file.pkg", BrowserDownloadEngine.safeFilename("../folder\\file.pkg"))
        assertEquals("bad_name.pkg", BrowserDownloadEngine.safeFilename("bad\nname.pkg"))
    }

    @Test fun rejectsEmptyAndDotOnlyNames() {
        assertEquals("download", BrowserDownloadEngine.safeFilename("...  "))
        assertEquals("download", BrowserDownloadEngine.safeFilename(""))
    }

    @Test fun capsFilenameLength() {
        assertEquals(180, BrowserDownloadEngine.safeFilename("a".repeat(240)).length)
    }

    @Test fun rejectsCookieHeadersWithControlCharactersOrExcessiveLength() {
        assertEquals(null, BrowserDownloadEngine.safeCookieHeader("session=ok\nInjected: yes"))
        assertEquals(null, BrowserDownloadEngine.safeCookieHeader("x".repeat(4097)))
        assertEquals("session=ok; theme=dark", BrowserDownloadEngine.safeCookieHeader("session=ok; theme=dark"))
    }

    @Test fun rejectsUnsafeUserAgentHeaders() {
        assertEquals(null, BrowserDownloadEngine.safeHeader("Mozilla/5.0\r\nCookie: injected"))
        assertEquals(null, BrowserDownloadEngine.safeHeader("x".repeat(1025)))
        assertEquals(null, BrowserDownloadEngine.safeHeader("header\tvalue"))
        assertEquals("MARCO RX6 Browser", BrowserDownloadEngine.safeHeader("MARCO RX6 Browser"))
    }

    @Test fun onlyForwardsPublicHttpReferrers() {
        assertEquals("https://publisher.example/watch", BrowserDownloadEngine.safeReferrer("https://publisher.example/watch"))
        assertEquals(null, BrowserDownloadEngine.safeReferrer("javascript:alert(1)"))
        assertEquals(null, BrowserDownloadEngine.safeReferrer("http://127.0.0.1/private"))
        assertEquals(null, BrowserDownloadEngine.safeReferrer("https://example.com/path\r\nX-Injected: yes"))
    }

    @Test fun stripsPathAndQueryFromCrossOriginDownloadReferrers() {
        assertEquals(
            "https://publisher.example/",
            BrowserDownloadEngine.safeReferrer(
                "https://publisher.example/watch?session=secret",
                "https://cdn.example/file.pkg"
            )
        )
    }

    @Test fun preservesFullReferrerForSameOriginDownloads() {
        assertEquals(
            "https://publisher.example/watch?session=secret",
            BrowserDownloadEngine.safeReferrer(
                "https://publisher.example/watch?session=secret",
                "https://publisher.example/download/file.pkg"
            )
        )
        assertEquals(
            "https://publisher.example:8443/",
            BrowserDownloadEngine.safeReferrer(
                "https://publisher.example:8443/watch?session=secret",
                "https://publisher.example/file.pkg"
            )
        )
    }
}
