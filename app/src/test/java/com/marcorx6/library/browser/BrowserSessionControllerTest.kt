package com.marcorx6.library.browser

import com.marcorx6.library.browser.core.BrowserSessionController
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSessionControllerTest {
    @Test fun recognizesCommonGameAndArchiveDownloads() {
        listOf(
            "https://cdn.example/game.pkg?token=abc",
            "https://cdn.example/archive.7z",
            "https://cdn.example/file.zip",
            "https://cdn.example/package.apk",
            "https://cdn.example/image.psarc"
        ).forEach { assertTrue(it, BrowserSessionController.isLikelyFileDownload(it)) }
    }

    @Test fun doesNotTreatOrdinaryPagesOrLookalikeExtensionsAsDownloads() {
        listOf(
            "https://cdn.example/game.pkg.html",
            "https://cdn.example/download",
            "https://cdn.example/archive.zipx",
            "https://cdn.example/page"
        ).forEach { assertFalse(it, BrowserSessionController.isLikelyFileDownload(it)) }
    }
}
