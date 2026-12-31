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
        assertEquals(null, BrowserDownloadEngine.safeCookieHeader("session=ok\\nInjected: yes"))
        assertEquals(null, BrowserDownloadEngine.safeCookieHeader("x".repeat(4097)))
        assertEquals("session=ok; theme=dark", BrowserDownloadEngine.safeCookieHeader("session=ok; theme=dark"))
    }
}
