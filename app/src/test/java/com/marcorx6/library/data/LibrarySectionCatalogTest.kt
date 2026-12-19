package com.marcorx6.library.data

import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySectionCatalogTest {
    @Test
    fun everyConsoleHasTheSameCoreLibrarySections() {
        val required = setOf("games", "themes", "apps", "save_data")
        LibrarySectionCatalog.platforms.forEach { platform ->
            val ids = platform.sections.map { it.id }.toSet()
            assertTrue("${platform.id} is missing core sections: ${required - ids}", ids.containsAll(required))
        }
    }

    @Test
    fun arabicPlatformVariantsAreAvailableAsSeparateBrowsers() {
        val ids = LibrarySectionCatalog.platforms.map { it.id }.toSet()
        assertTrue(ids.contains("PS2_ARABIC"))
        assertTrue(ids.contains("PS3_ARABIC"))
    }
}
