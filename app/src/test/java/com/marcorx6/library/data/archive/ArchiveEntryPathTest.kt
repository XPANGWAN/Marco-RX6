package com.marcorx6.library.data.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

class ArchiveEntryPathTest {
    @Test
    fun resolvesNormalNestedEntries() {
        val root = File("/tmp/marco-archive-test")
        assertEquals(File(root, "PS4/game.pkg").canonicalPath,
            ArchiveEntryPath.resolve(root, "PS4/game.pkg").canonicalPath)
    }

    @Test
    fun rejectsTraversalAndAbsolutePaths() {
        val root = File("/tmp/marco-archive-test")
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveEntryPath.resolve(root, "../outside.txt")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveEntryPath.resolve(root, "/outside.txt")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveEntryPath.resolve(root, "C:\\outside.txt")
        }
    }

    @Test
    fun rejectsControlCharacters() {
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveEntryPath.resolve(File("/tmp/marco-archive-test"), "bad\u0001name")
        }
    }
}
