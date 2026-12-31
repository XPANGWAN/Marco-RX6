package com.marcorx6.library.browser

import com.marcorx6.library.browser.download.BrowserDownloadEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserDownloadEngineTest {
    @Test fun sanitizesPathSeparatorsAndControlCharacters() {
        assertEquals("folder_file.pkg", BrowserDownloadEngine.safeFilename("../folder\\file.pkg"))
        assertEquals("bad_name.pkg", BrowserDownloadEngine.safeFilename("bad\nname.pkg"))
    }

    @Test fun rejectsEmptyAndDotOnlyNames() {
        assertEquals("download", BrowserDownloadEngine.safeFilename("...  "))
        assertEquals("download", BrowserDownloadEngine.safeFilename(""))
    }

    @Test fun capsFilenameLength() {
        assertEquals(180, BrowserDownloadEngine.safeFilename("a".repeat(240)).length)
    }
}
