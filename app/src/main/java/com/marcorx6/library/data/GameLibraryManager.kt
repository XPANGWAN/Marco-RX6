package com.marcorx6.library.data

import java.util.Locale
import java.net.URI
import org.json.JSONArray

internal data class GameMergeResult(
    val added: Int,
    val updated: Int,
)

/**
 * Pure library operations. It never owns Android views or persistence.
 */
internal object GameLibraryManager {
    private val platformSeparators = Regex("[\\s_-]+")

    /** Compare download destinations, not JSON ordering or translated button labels. */
    private fun normalizedDownloadLinks(value: String): List<String> {
        if (value.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(value)
            buildList {
                for (index in 0 until array.length()) {
                    val url = array.optJSONObject(index)?.optString("url").orEmpty().trim()
                    if (url.isNotBlank()) {
                        val normalized = runCatching {
                            val uri = URI(url)
                            val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
                            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
                            if (scheme.isBlank() || host.isBlank()) url
                            else buildString {
                                append(scheme).append("://").append(host)
                                if (uri.port >= 0) append(':').append(uri.port)
                                append(uri.rawPath.orEmpty())
                                uri.rawQuery?.let { append('?').append(it) }
                            }
                        }.getOrDefault(url)
                        add(normalized)
                    }
                }
            }.distinct().sorted()
        }.getOrElse { listOf(value.trim()) }
    }

    fun merge(current: MutableList<Game>, imported: List<Game>): GameMergeResult {
        var added = 0
        var updated = 0

        fun postKey(value: String): String =
            value.trim().trimEnd('/').lowercase(Locale.ROOT)

        // Clean duplicates left by older edit flows before indexing the catalog.
        val seenPostIds = HashSet<String>()
        val seenPostUrls = HashSet<String>()
        val duplicateIndexes = current.indices.filter { index ->
            val game = current[index]
            if (!game.blogImported) return@filter false
            val id = postKey(game.bloggerPostId)
            val url = postKey(game.sourcePostUrl)
            val duplicateId = id.isNotBlank() && !seenPostIds.add(id)
            val duplicateUrl = url.isNotBlank() && !seenPostUrls.add(url)
            duplicateId || duplicateUrl
        }
        duplicateIndexes.asReversed().forEach(current::removeAt)

        // Index both Blogger's immutable post ID and permalink. Editing a post can
        // change its URL; the Blogger post ID still identifies the same library item.
        val postIdIndexes = HashMap<String, Int>(current.size + imported.size)
        val postUrlIndexes = HashMap<String, Int>(current.size + imported.size)
        val manualNames = HashSet<String>(current.size)
        current.forEachIndexed { index, game ->
            if (game.bloggerPostId.isNotBlank()) {
                postIdIndexes.putIfAbsent(postKey(game.bloggerPostId), index)
            }
            if (game.sourcePostUrl.isNotBlank()) {
                postUrlIndexes.putIfAbsent(postKey(game.sourcePostUrl), index)
            }
            if (!game.blogImported) manualNames.add(game.name.lowercase(Locale.ROOT))
        }

        imported.forEach { incoming ->
            val byPostId = incoming.bloggerPostId.takeIf { it.isNotBlank() }
                ?.let { postIdIndexes[postKey(it)] }
            val byPostUrl = incoming.sourcePostUrl.takeIf { it.isNotBlank() }
                ?.let { postUrlIndexes[postKey(it)] }
            val byPost = byPostId ?: byPostUrl
            if (byPost != null) {
                val old = current[byPost]
                // Build the merged value first, preserving all user-owned fields.
                // Keep the original object when Blogger delivered identical content:
                // GameLibraryRenderer uses object identity to avoid rebuilding every card.
                val updatedGame = incoming.copy(
                    coverLocalPath = old.coverLocalPath,
                    coverUrl = if (old.coverLocalPath.isNotBlank()) old.coverUrl else incoming.coverUrl,
                    platform = if (old.platformManuallyCorrected) old.platform else incoming.platform,
                    platformManuallyCorrected = old.platformManuallyCorrected,
                    isFavorite = old.isFavorite,
                    genre = old.genre.ifBlank { incoming.genre },
                    releaseYear = old.releaseYear.ifBlank { incoming.releaseYear },
                    bloggerPostId = incoming.bloggerPostId.ifBlank { old.bloggerPostId },
                    bloggerHtml = incoming.bloggerHtml,
                    bloggerLabels = incoming.bloggerLabels.ifEmpty { old.bloggerLabels },
                    downloadLinks = incoming.downloadLinks.ifBlank { old.downloadLinks },
                    linkUpdatedAt = maxOf(old.linkUpdatedAt, incoming.linkUpdatedAt, if (incoming.downloadLinks.isNotBlank() && normalizedDownloadLinks(old.downloadLinks) != normalizedDownloadLinks(incoming.downloadLinks)) System.currentTimeMillis() else 0L)
                )
                val hasActualChanges = updatedGame != old
                if (hasActualChanges) current[byPost] = updatedGame
                if (updatedGame.bloggerPostId.isNotBlank()) {
                    postIdIndexes[postKey(updatedGame.bloggerPostId)] = byPost
                }
                if (updatedGame.sourcePostUrl.isNotBlank()) {
                    postUrlIndexes[postKey(updatedGame.sourcePostUrl)] = byPost
                }
                if (hasActualChanges) updated++
            } else {
                val manualDuplicate = manualNames.contains(incoming.name.lowercase(Locale.ROOT))
                if (!manualDuplicate) {
                    val newIndex = current.size
                    current.add(incoming)
                    if (incoming.bloggerPostId.isNotBlank()) {
                        postIdIndexes.putIfAbsent(postKey(incoming.bloggerPostId), newIndex)
                    }
                    if (incoming.sourcePostUrl.isNotBlank()) {
                        postUrlIndexes.putIfAbsent(postKey(incoming.sourcePostUrl), newIndex)
                    }
                    added++
                }
            }
        }
        return GameMergeResult(added, updated)
    }

    /** Maps platform aliases to canonical labels used by sections and filters. */
    fun normalizePlatform(value: String): String? {
        val normalized = value.lowercase(Locale.ROOT).replace(platformSeparators, "")
        return when {
            normalized == "psp" || normalized.contains("playstationportable") -> "PSP"
            normalized == "ps1" || normalized.contains("playstation1") || normalized.contains("playstationone") -> "PS1"
            (normalized.contains("ps2") || normalized.contains("playstation2") || normalized.contains("بلايستيشن2")) &&
                (normalized.contains("arabic") || normalized.contains("عرب") || normalized.contains("معرب")) -> "PS2_ARABIC"
            normalized == "ps2" || normalized.contains("playstation2") || normalized.contains("بلايستيشن2") -> "PS2"
            (normalized.contains("ps3") || normalized.contains("playstation3") || normalized.contains("بلايستيشن3")) &&
                (normalized.contains("arabic") || normalized.contains("عرب") || normalized.contains("معرب")) -> "PS3_ARABIC"
            normalized == "ps3" || normalized.contains("playstation3") || normalized.contains("بلايستيشن3") -> "PS3"
            normalized == "ps4" || normalized.contains("playstation4") -> "PS4"
            normalized == "ps5" || normalized.contains("playstation5") -> "PS5"
            normalized == "ps3arabic" -> "PS3_ARABIC"
            normalized == "ps2arabic" -> "PS2_ARABIC"
            normalized == "ps2ps4" -> "PS2_PORT_PS4"
            normalized == "ps2ps3" || normalized == "ps2portps3" -> "PS2_PORT_PS3"
            normalized == "ps2portps4" -> "PS2_PORT_PS4"
            normalized == "3ds" || normalized.contains("nintendo3ds") -> "3DS"
            normalized == "gba" || normalized.contains("gameboyadvance") -> "GBA"
            else -> null
        }
    }
    /**
     * Blogger post IDs are monotonic creation identifiers. Sort them as decimal
     * strings (not Longs) so ordering remains correct for IDs of any length.
     * Records without a Blogger ID keep their relative order at the end because
     * the model has no trustworthy creation timestamp for manual entries.
     */
    fun sortNewestFirst(games: List<Game>): List<Game> =
        games.withIndex().sortedWith { left, right ->
            val leftId = left.value.bloggerPostId.filter { it.isDigit() }.trimStart('0')
            val rightId = right.value.bloggerPostId.filter { it.isDigit() }.trimStart('0')
            when {
                leftId.isEmpty() && rightId.isEmpty() -> left.index.compareTo(right.index)
                leftId.isEmpty() -> 1
                rightId.isEmpty() -> -1
                leftId.length != rightId.length -> rightId.length.compareTo(leftId.length)
                else -> rightId.compareTo(leftId)
            }
        }.map { it.value }

    fun filterAndSort(
        games: List<Game>,
        category: String,
        query: String,
        genre: String,
        year: String,
        sortMode: String
    ): List<Game> {
        val normalizedQuery = query.trim()
        val normalizedGenre = genre.trim()
        val normalizedYear = year.trim()
        // Resolve the selected platform once per search instead of normalizing it
        // again for every game in a large library.
        val selectedPlatform = normalizePlatform(category) ?: category.trim()
        val filtered = games.filter { item ->
            val categoryMatch = when (category) {
                "ALL" -> true
                "FAVORITES" -> item.isFavorite
                // BLOG is only the explicitly classified BLOG platform;
                // imported PS1/PS2/PS3/PS4 posts remain in their console sections.
                "BLOG" -> (normalizePlatform(item.platform) ?: item.platform.trim())
                    .equals("BLOG", ignoreCase = true)
                else -> {
                    val nestedSection = LibrarySectionCatalog.parseSectionKey(category)
                    if (nestedSection != null) {
                        LibrarySectionCatalog.matchesSection(item, nestedSection.first, nestedSection.second)
                    } else {
                    val itemPlatform = normalizePlatform(item.platform) ?: item.platform.trim()
                    itemPlatform.equals(selectedPlatform, ignoreCase = true)
                    }
                }
            }
            val searchMatch = normalizedQuery.isBlank() ||
                item.name.contains(normalizedQuery, ignoreCase = true) ||
                item.platform.contains(normalizedQuery, ignoreCase = true) ||
                item.description.contains(normalizedQuery, ignoreCase = true) ||
                item.genre.contains(normalizedQuery, ignoreCase = true) ||
                item.releaseYear.contains(normalizedQuery, ignoreCase = true)
            val genreMatch = normalizedGenre.isBlank() ||
                item.genre.trim().equals(normalizedGenre, ignoreCase = true)
            val yearMatch = normalizedYear.isBlank() || item.releaseYear.trim() == normalizedYear
            categoryMatch && searchMatch && genreMatch && yearMatch
        }
        return when (sortMode) {
            "A-Z" -> filtered.sortedBy { it.name.lowercase(Locale.ROOT) }
            "FAVORITES" -> filtered.sortedByDescending { it.isFavorite }
            "NEW" -> sortNewestFirst(filtered)
            else -> if (category == "ALL") filtered.sortedBy { allPlatformOrder(it) } else filtered
        }
    }

    /** Stable default grouping for the All tab: newest console generations first. */
    private fun allPlatformOrder(game: Game): Int {
        val platform = normalizePlatform(game.platform) ?: game.platform.trim().uppercase(Locale.ROOT)
        return when (platform) {
            "PS1" -> 0
            "PS2" -> 1
            "PS3", "PS2_PORT_PS3" -> 2
            "PS4", "PS2_PORT_PS4" -> 3
            "PS5" -> 4
            "PS3_ARABIC" -> 5
            "BLOG" -> 6
            "PSP" -> 7
            else -> 8
        }
    }

}
