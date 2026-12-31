package com.marcorx6.library.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GameLibraryManagerTest {
    private fun game(name: String, platform: String, favorite: Boolean = false, imported: Boolean = true) =
        Game(name, platform, "Description", "https://example.com/$name",
            sourcePostUrl = if (imported) "https://example.com/$name" else "",
            blogImported = imported, isFavorite = favorite)

    @Test fun unchangedFeedKeepsExistingGameInstanceAndDoesNotCountAnUpdate() {
        val original = game("Game A", "PS2", true).copy(
            platformManuallyCorrected = true)
        val current = mutableListOf(original)

        val result = GameLibraryManager.merge(current, listOf(game("Game A", "PS4")))

        assertEquals(0, result.added)
        assertEquals(0, result.updated)
        assertSame(original, current.single())
        assertEquals("PS2", current.single().platform)
        assertTrue(current.single().platformManuallyCorrected)
        assertTrue(current.single().isFavorite)
    }

    @Test fun mergeSkipsDuplicateManualEntryAndAddsNewPost() {
        val current = mutableListOf(game("Local Game", "PS3", imported = false))
        val result = GameLibraryManager.merge(current, listOf(
            game("Local Game", "PS3"), game("New Game", "PS4")))
        assertEquals(1, result.added)
        assertEquals(0, result.updated)
        assertEquals(2, current.size)
    }

    @Test fun mergeUpdatesOnlyTheFirstExistingMatchingPostForRepeatedImports() {
        val original = game("Game A", "PS2")
        val current = mutableListOf(original)
        val firstImport = game("Game A updated", "PS4").copy(sourcePostUrl = original.sourcePostUrl)
        val secondImport = game("Game A latest", "PS3").copy(sourcePostUrl = original.sourcePostUrl)

        val result = GameLibraryManager.merge(current, listOf(firstImport, secondImport))

        assertEquals(0, result.added)
        assertEquals(2, result.updated)
        assertEquals(1, current.size)
        assertEquals("Game A latest", current.single().name)
    }

    @Test fun mergeMatchesManualDuplicatesWithoutCaseSensitivity() {
        val current = mutableListOf(game("Local Game", "PS3", imported = false))
        val imported = game("local game", "PS4")
        val result = GameLibraryManager.merge(current, listOf(imported))

        assertEquals(0, result.added)
        assertEquals(0, result.updated)
        assertEquals(1, current.size)
    }

    @Test fun legacyPlatformsRemainInAllLibraryButNotCurrentPlatformFilter() {
        val legacy = game("Legacy PSP", "PSP")
        val current = game("Current PS3", "PS3", true)
        val games = listOf(legacy, current)
        assertEquals(2, GameLibraryManager.filterAndSort(games, "ALL", "", "", "", "الأحدث").size)
        assertEquals(listOf(current), GameLibraryManager.filterAndSort(games, "PS3", "", "", "", "الأحدث"))
        assertEquals(listOf(current), GameLibraryManager.filterAndSort(games, "FAVORITES", "", "", "", "الأحدث"))
    }

    @Test fun searchGenreYearAndSortWorkTogether() {
        val alpha = game("Alpha", "PS2").copy(genre = "Action", releaseYear = "2020")
        val beta = game("Beta", "PS4").copy(genre = "RPG", releaseYear = "2022")
        assertEquals(listOf(alpha), GameLibraryManager.filterAndSort(
            listOf(beta, alpha), "ALL", "Alpha", "Action", "2020", "A-Z"))
    }

    @Test fun searchFindsGamesByGenreAndReleaseYear() {
        val action = game("Alpha", "PS2").copy(genre = "Action", releaseYear = "2020")
        val rpg = game("Beta", "PS4").copy(genre = "RPG", releaseYear = "2022")
        assertEquals(listOf(action), GameLibraryManager.filterAndSort(
            listOf(rpg, action), "ALL", "action", "", "", "LATEST"))
        assertEquals(listOf(rpg), GameLibraryManager.filterAndSort(
            listOf(action, rpg), "ALL", "2022", "", "", "LATEST"))
    }

    @Test fun platformFilterIgnoresLetterCaseAndSurroundingSpaces() {
        val ps2 = game("Alpha", "PS2")
        assertEquals(listOf(ps2), GameLibraryManager.filterAndSort(
            listOf(ps2), " ps2 ", "", "", "", "LATEST"))
    }

    @Test fun searchAndAdvancedFiltersTrimUserInput() {
        val alpha = game("Alpha", "PS2").copy(genre = "Action", releaseYear = "2020")
        assertEquals(listOf(alpha), GameLibraryManager.filterAndSort(
            listOf(alpha), " ps2 ", " Alpha ", " Action ", " 2020 ", "A-Z"))
    }

    @Test fun favoritesSortPlacesFavoriteGamesFirst() {
        val regular = game("Regular", "PS2")
        val favorite = game("Favorite", "PS3", favorite = true)
        assertEquals(listOf(favorite, regular), GameLibraryManager.filterAndSort(
            listOf(regular, favorite), "ALL", "", "", "", "FAVORITES"))
    }
    @Test fun blogSectionShowsOnlyExplicitBlogPlatformPosts() {
        val blog = game("Unclassified post", "BLOG")
        val ps1 = game("PS1 game", "PS1")
        val ps3Arabic = game("Arabic PS3 game", "PS3_ARABIC")
        assertEquals(listOf(blog), GameLibraryManager.filterAndSort(
            listOf(blog, ps1, ps3Arabic), "BLOG", "", "", "", "LATEST"))
    }

    @Test fun ps3ArabicPlatformAliasIsRecognized() {
        assertEquals("PS3_ARABIC", GameLibraryManager.normalizePlatform("PS3 ARABIC"))
        assertEquals("PS1", GameLibraryManager.normalizePlatform("PS1"))
    }

    @Test fun mergeUsesBloggerPostIdWhenEditedPostPermalinkChanges() {
        val old = game("Old title", "PS3").copy(bloggerPostId = "post-123")
        val edited = game("New title", "PS4").copy(
            bloggerPostId = "post-123",
            sourcePostUrl = "https://example.com/new-permalink"
        )
        val current = mutableListOf(old)
        val result = GameLibraryManager.merge(current, listOf(edited))
        assertEquals(0, result.added)
        assertEquals(1, result.updated)
        assertEquals(1, current.size)
        assertEquals("New title", current.single().name)
        assertEquals("https://example.com/new-permalink", current.single().sourcePostUrl)
    }

    @Test fun storeUpsertFindsStaleExistingPostByIdAndRemovesDuplicates() {
        val original = game("Old title", "PS3").copy(bloggerPostId = "post-456")
        val duplicate = original.copy(name = "Old title duplicate")
        val staleExisting = original.copy(name = "Stale in-memory instance")
        val saved = original.copy(
            name = "Updated title",
            sourcePostUrl = "https://example.com/updated-permalink",
            bloggerHtml = "<article>updated</article>"
        )
        val current = mutableListOf(original, duplicate)
        val store = GameLibraryStore(current, persist = {}) {}
        store.upsert(saved, staleExisting)
        assertEquals(1, current.size)
        assertEquals("Updated title", current.single().name)
    }

    @Test fun deletedBloggerPostStaysHiddenWhenCachedFeedReturnsIt() {
        val deleted = game("Deleted game", "PS2").copy(bloggerPostId = "post-789")
        val current = mutableListOf(deleted)
        val tombstones = mutableSetOf<String>()
        val store = GameLibraryStore(
            games = current,
            persist = {},
            isDeletedBloggerPost = { it.bloggerPostId in tombstones },
            rememberDeletedBloggerPost = { tombstones.add(it.bloggerPostId) }
        )

        assertTrue(store.remove(deleted))
        val result = store.mergeImported(listOf(deleted.copy(name = "Cached deleted game")))

        assertEquals(0, result.added)
        assertTrue(current.isEmpty())
    }

    @Test fun storeRemoveFindsRefreshedInstanceByBloggerPostIdentity() {
        val selectedBeforeRefresh = game("Old title", "PS3").copy(bloggerPostId = "post-900")
        val currentAfterRefresh = selectedBeforeRefresh.copy(
            name = "Updated title",
            sourcePostUrl = "https://example.com/new-permalink"
        )
        val current = mutableListOf(currentAfterRefresh)
        val tombstones = mutableSetOf<String>()
        val store = GameLibraryStore(
            games = current,
            persist = {},
            isDeletedBloggerPost = { it.bloggerPostId in tombstones },
            rememberDeletedBloggerPost = { tombstones.add(it.bloggerPostId) }
        )

        assertTrue(store.remove(selectedBeforeRefresh))
        assertTrue(current.isEmpty())
        val imported = currentAfterRefresh.copy(name = "Cached deleted title")
        assertEquals(0, store.mergeImported(listOf(imported)).added)
        assertTrue(current.isEmpty())
    }

    @Test fun storeRemoveRemembersDeletedPostEvenWhenSelectedInstanceIsAlreadyGone() {
        val selected = game("Deleted title", "PS4").copy(bloggerPostId = "post-901")
        val tombstones = mutableSetOf<String>()
        val current = mutableListOf<Game>()
        val store = GameLibraryStore(
            games = current,
            persist = {},
            isDeletedBloggerPost = { it.bloggerPostId in tombstones },
            rememberDeletedBloggerPost = { tombstones.add(it.bloggerPostId) }
        )

        assertTrue(!store.remove(selected))
        assertEquals(setOf("post-901"), tombstones)
        assertEquals(0, store.mergeImported(listOf(selected)).added)
        assertTrue(current.isEmpty())
    }

    @Test fun mergeMarksOnlyActualDownloadLinkChanges() {
        val oldLinks = """[{"label":"Download","url":"https://files.example/old.pkg"}]"""
        val newLinks = """[{"label":"Download","url":"https://files.example/new.pkg"}]"""
        val old = game("Game A", "PS4").copy(downloadLinks = oldLinks)
        val current = mutableListOf(old)

        GameLibraryManager.merge(current, listOf(old.copy(downloadLinks = newLinks)))

        assertTrue(current.single().linkUpdatedAt > 0L)
    }

    @Test fun mergeDoesNotMarkTitleOnlyEditsAsLinkUpdates() {
        val old = game("Game A", "PS4").copy(
            downloadLinks = """[{"label":"Download","url":"https://files.example/game.pkg"}]"""
        )
        val current = mutableListOf(old)

        GameLibraryManager.merge(current, listOf(old.copy(name = "Game A Remastered")))

        assertEquals(0L, current.single().linkUpdatedAt)
    }

    @Test fun reorderedDownloadLinksDoNotCreateALinkUpdateBadge() {
        val oldLinks = """[{"label":"Download A","url":"https://files.example/a.pkg"},{"label":"Download B","url":"https://files.example/b.pkg"}]"""
        val reordered = """[{"label":"Télécharger B","url":"https://files.example/b.pkg"},{"label":"Télécharger A","url":"https://files.example/a.pkg"}]"""
        val old = game("Game A", "PS4").copy(downloadLinks = oldLinks)
        val current = mutableListOf(old)

        GameLibraryManager.merge(current, listOf(old.copy(downloadLinks = reordered)))

        assertEquals(0L, current.single().linkUpdatedAt)
    }

    @Test fun emptyPartialDownloadExtractionDoesNotEraseKnownLinksOrCreateBadge() {
        val oldLinks = """[{"label":"Download","url":"https://files.example/game.pkg"}]"""
        val old = game("Game A", "PS4").copy(downloadLinks = oldLinks)
        val current = mutableListOf(old)

        GameLibraryManager.merge(current, listOf(old.copy(downloadLinks = "")))

        assertEquals(oldLinks, current.single().downloadLinks)
        assertEquals(0L, current.single().linkUpdatedAt)
    }

    @Test fun recentlyAddedSortUsesNewestBloggerPostIdInsteadOfReversingLibraryOrder() {
        val older = game("Older", "PS2").copy(bloggerPostId = "post-99")
        val newest = game("Newest", "PS4").copy(bloggerPostId = "100")
        val middle = game("Middle", "PS3").copy(bloggerPostId = "post-1000")
        val manualA = game("Manual A", "PS1", imported = false)
        val manualB = game("Manual B", "PS1", imported = false)
        val source = listOf(older, manualA, newest, middle, manualB)

        assertEquals(
            listOf(middle, newest, older, manualA, manualB),
            GameLibraryManager.filterAndSort(source, "ALL", "", "", "", "NEW")
        )
    }

    @Test fun recentlyAddedSortHandlesLargeBloggerIdsWithoutLongOverflow() {
        val smaller = game("Smaller ID", "PS2").copy(bloggerPostId = "9223372036854775807")
        val larger = game("Larger ID", "PS4").copy(bloggerPostId = "9223372036854775808")

        assertEquals(listOf(larger, smaller), GameLibraryManager.sortNewestFirst(listOf(smaller, larger)))
    }

}
