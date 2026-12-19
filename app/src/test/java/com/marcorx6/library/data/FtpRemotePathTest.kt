package com.marcorx6.library.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FtpRemotePathTest {
    @Test
    fun normalizesAbsoluteAndRelativePaths() {
        assertEquals("/data/games", FtpRemotePath.normalize("/data//games/./"))
        assertEquals("data/games", FtpRemotePath.normalize("data\\games"))
        assertEquals(".", FtpRemotePath.normalize("./"))
    }

    @Test
    fun keepsServerRootStable() {
        assertEquals("/", FtpRemotePath.normalize("/"))
    }

    @Test
    fun resolvesChildWithoutLosingAbsoluteRoot() {
        assertEquals("/data/games/Game.pkg", FtpRemotePath.child("/data/games/", "Game.pkg"))
        assertEquals("/Game.pkg", FtpRemotePath.child("/", "Game.pkg"))
    }

    @Test
    fun rejectsTraversalAboveServerRoot() {
        assertThrows(IllegalArgumentException::class.java) {
            FtpRemotePath.normalize("/../../system")
        }
    }

    @Test
    fun rejectsSeparatorsInsideEntryNames() {
        assertThrows(IllegalArgumentException::class.java) {
            FtpRemotePath.child("/data", "../system")
        }
        assertThrows(IllegalArgumentException::class.java) {
            FtpRemotePath.child("/data", "folder/file.pkg")
        }
    }

    @Test
    fun resolvesParentAndName() {
        assertEquals("/data/games", FtpRemotePath.parent("/data/games/Game.pkg"))
        assertEquals("Game.pkg", FtpRemotePath.name("/data/games/Game.pkg"))
        assertEquals("/", FtpRemotePath.parent("/Game.pkg"))
    }

    @Test
    fun rejectsControlCharacters() {
        assertThrows(IllegalArgumentException::class.java) {
            FtpRemotePath.normalize("/data/\u0001bad")
        }
    }
}
