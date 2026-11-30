package com.marcorx6.library.data

import java.util.Locale

internal data class GameMergeResult(
    val added: Int,
    val updated: Int,
)

/**
 * Pure library operations. It never owns Android views or persistence.
 */
internal object GameLibraryManager {
    private val platformSeparators = Regex("[\\s_-]+")

    fun merge(current: MutableList<Game>, imported: List<Game>): GameMergeResult {
        var added = 0
        var updated = 0

        // Index existing posts and manual titles once. The previous repeated
        // indexOfFirst/any scans became quadratic as Blogger catalogs grew.
        val postIndexes = HashMap<String, Int>(current.size + imported.size)
        val manualNames = HashSet<String>(current.size)
        current.forEachIndexed { index, game ->
            if (game.sourcePostUrl.isNotBlank()) {
                postIndexes.putIfAbsent(game.sourcePostUrl, index)
            }
            if (!game.blogImported) manualNames.add(game.name.lowercase(Locale.ROOT))
        }

        imported.forEach { incoming ->
            val byPost = if (incoming.sourcePostUrl.isBlank()) null
                else postIndexes[incoming.sourcePostUrl]
            if (byPost != null) {
                val old = current[byPost]
                current[byPost] = incoming.copy(
                    coverLocalPath = old.coverLocalPath,
                    coverUrl = if (old.coverLocalPath.isNotBlank()) old.coverUrl else incoming.coverUrl,
                    platform = if (old.platformManuallyCorrected) old.platform else incoming.platform,
                    platformManuallyCorrected = old.platformManuallyCorrected,
                    isFavorite = old.isFavorite,
                    genre = old.genre.ifBlank { incoming.genre },
                    releaseYear = old.releaseYear.ifBlank { incoming.releaseYear },
                    bloggerPostId = incoming.bloggerPostId,
                    bloggerHtml = incoming.bloggerHtml,
                    bloggerLabels = incoming.bloggerLabels.ifEmpty { old.bloggerLabels }
                )
                updated++
            } else {
                val manualDuplicate = manualNames.contains(incoming.name.lowercase(Locale.ROOT))
                if (!manualDuplicate) {
                    val newIndex = current.size
                    current.add(incoming)
                    if (incoming.sourcePostUrl.isNotBlank()) {
                        postIndexes.putIfAbsent(incoming.sourcePostUrl, newIndex)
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
            normalized == "ps2" || normalized.contains("playstation2") -> "PS2"
            normalized == "ps3" || normalized.contains("playstation3") -> "PS3"
            normalized == "ps4" || normalized.contains("playstation4") -> "PS4"
            normalized == "ps5" || normalized.contains("playstation5") -> "PS5"
            normalized == "ps3arabic" -> "PS3_ARABIC"
            normalized == "ps2arabic" || normalized == "بلايستيشن2معربة" -> "PS2_ARABIC"
            normalized == "ps2ps4" -> "PS2_PORT_PS4"
            normalized == "ps2ps3" || normalized == "ps2portps3" -> "PS2_PORT_PS3"
            normalized == "ps2portps4" -> "PS2_PORT_PS4"
            normalized == "3ds" || normalized.contains("nintendo3ds") -> "3DS"
            normalized == "gba" || normalized.contains("gameboyadvance") -> "GBA"
            else -> null
        }
    }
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
                // BLOG is the unclassified Blogger section (platform label BLOG),
                // not every Blogger-imported game. Platform-labelled posts such as PS2/PS3
                // must stay in their own console sections when BLOG is opened.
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
            "NEW" -> filtered.reversed()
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
            "PS2_ARABIC" -> 5
            "PS3_ARABIC" -> 6
            "BLOG" -> 7
            "PSP" -> 7
            else -> 8
        }
    }

}
