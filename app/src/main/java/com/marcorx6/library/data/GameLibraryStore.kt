package com.marcorx6.library.data

/**
 * Coordinates local library mutations and persists each completed change.
 * The UI remains responsible for rendering and user interaction.
 */
internal class GameLibraryStore(
    private val games: MutableList<Game>,
    private val persist: () -> Unit,
    private val isDeletedBloggerPost: (Game) -> Boolean = { false },
    private val rememberDeletedBloggerPost: (Game) -> Unit = {}
) {
    fun replaceAll(replacement: List<Game>) {
        games.clear()
        games.addAll(replacement.filterNot(isDeletedBloggerPost))
        persist()
    }

    private fun normalizedPostKey(value: String): String =
        value.trim().trimEnd('/').lowercase(java.util.Locale.ROOT)

    fun upsert(game: Game, existing: Game? = null) {
        if (isDeletedBloggerPost(game)) return
        // Blogger edits can finish after a feed refresh has replaced the in-memory
        // Game instance. Object equality alone is therefore not a safe update key.
        val existingIndex = existing?.let(games::indexOf) ?: -1
        val postIds = setOf(game.bloggerPostId, existing?.bloggerPostId.orEmpty())
            .map(::normalizedPostKey).filter { it.isNotBlank() }.toSet()
        val postUrls = setOf(game.sourcePostUrl, existing?.sourcePostUrl.orEmpty())
            .map(::normalizedPostKey).filter { it.isNotBlank() }.toSet()

        val matchingIndexes = games.indices.filter { index ->
            val candidate = games[index]
            val samePostId = candidate.bloggerPostId.isNotBlank() &&
                normalizedPostKey(candidate.bloggerPostId) in postIds
            val samePostUrl = candidate.sourcePostUrl.isNotBlank() &&
                normalizedPostKey(candidate.sourcePostUrl) in postUrls
            val sameOriginalRecord = index == existingIndex ||
                (existing != null && existing.blogImported && candidate.blogImported &&
                    candidate.name.trim().equals(existing.name.trim(), ignoreCase = true) &&
                    candidate.platform.trim().equals(existing.platform.trim(), ignoreCase = true))
            samePostId || samePostUrl || sameOriginalRecord
        }

        if (matchingIndexes.isEmpty()) {
            games.add(0, game)
        } else {
            val keepIndex = existingIndex.takeIf { it in matchingIndexes } ?: matchingIndexes.first()
            games[keepIndex] = game
            // Also collapse older duplicates for the same Blogger post in one pass.
            matchingIndexes.asReversed().filter { it != keepIndex }.forEach(games::removeAt)
        }
        persist()
    }

    fun correctPlatform(sourcePostUrl: String, platform: String): Boolean {
        val index = games.indexOfFirst { it.sourcePostUrl == sourcePostUrl }
        if (index < 0) return false
        games[index] = games[index].copy(
            platform = platform,
            platformManuallyCorrected = true
        )
        persist()
        return true
    }

    fun remove(game: Game): Boolean {
        val postId = normalizedPostKey(game.bloggerPostId)
        val postUrl = normalizedPostKey(game.sourcePostUrl)
        val hasStableIdentity = postId.isNotBlank() || postUrl.isNotBlank()

        // The Blogger feed can refresh the in-memory list while the delete request
        // is running. The selected Game may then be stale and data-class equality
        // no longer finds the currently displayed copy. Match by Blogger identity.
        if (hasStableIdentity) {
            // Record the tombstone even if the selected instance has already been
            // replaced or removed locally; a cached feed must never resurrect it.
            rememberDeletedBloggerPost(game)
        }
        val removed = games.removeAll { candidate ->
            val samePostId = postId.isNotBlank() &&
                normalizedPostKey(candidate.bloggerPostId) == postId
            val samePostUrl = postUrl.isNotBlank() &&
                normalizedPostKey(candidate.sourcePostUrl) == postUrl
            if (hasStableIdentity) samePostId || samePostUrl else candidate == game
        }

        if (removed || hasStableIdentity) persist()
        return removed
    }

    fun mergeImported(imported: List<Game>): GameMergeResult {
        val visibleImported = imported.filterNot(isDeletedBloggerPost)
        val previousSize = games.size
        val result = GameLibraryManager.merge(games, visibleImported)
        // Avoid rewriting the complete local library for a feed that contains
        // no additions, content changes, or duplicate cleanup.
        if (result.added > 0 || result.updated > 0 || games.size != previousSize) {
            persist()
        }
        return result
    }
}
