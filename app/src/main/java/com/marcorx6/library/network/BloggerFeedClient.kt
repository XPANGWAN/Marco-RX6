package com.marcorx6.library.network

import com.marcorx6.library.data.Game
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class BloggerFeedResult(
    val blogId: String,
    val games: List<Game>,
    val rawEntryCount: Int = 0
)

/**
 * Downloads the main Blogger feed and dedicated OS-label feeds.
 * Pagination is based on raw Blogger entries, not parsed games, because some
 * posts may be intentionally skipped by the game parser.
 */
internal class BloggerFeedClient(
    private val feedUrl: String
) {
    private data class SectionFeed(
        val label: String,
        val platform: String,
        val fallbackLabels: List<String> = emptyList()
    )

    private val dedicatedSections = listOf(
        SectionFeed(
            "بلايستيشن 2 معربة",
            "PS2_ARABIC",
            listOf(
                "بلايستيشن 2 معربة",
                "PlayStation 2 — PlayStation 2 معربة",
                "PlayStation 2 - PlayStation 2 معربة",
                "ps2arabic",
                "PS2 Arabic"
            )
        ),
        SectionFeed(
            "بلايستيشن 3 معربة",
            "PS3_ARABIC",
            listOf("بلايستيشن 3 معربة", "ps3arabic", "PS3 Arabic")
        ),
    )

    fun fetch(): BloggerFeedResult = fetchProgressively { _, _ -> }

    /**
     * Emits each page as soon as it has been parsed. The callback runs on the
     * calling (background) thread; callers must dispatch UI work themselves.
     */
    fun fetchProgressively(onBatch: (String, List<Game>) -> Unit): BloggerFeedResult {
        val main = fetchAllPages(feedUrl) { page ->
            if (page.games.isNotEmpty()) onBatch(page.blogId, page.games)
        }
        val merged = LinkedHashMap<String, Game>()

        main.games.forEach { game ->
            val key = game.sourcePostUrl.ifBlank { game.url }
            if (key.isNotBlank()) merged[key] = game
        }

        dedicatedSections.forEach { section ->
            val labelsToTry = (listOf(section.label) + section.fallbackLabels).distinct()
            var sectionGames = emptyList<Game>()
            for (label in labelsToTry) {
                val result = runCatching {
                    fetchAllPages(labelFeedUrl(label)) { page ->
                        if (page.games.isNotEmpty()) {
                            onBatch(page.blogId.ifBlank { main.blogId }, page.games.map { it.copy(platform = section.platform) })
                        }
                    }
                }.getOrNull()
                if (result != null && result.games.isNotEmpty()) {
                    sectionGames = result.games
                    break
                }
            }
            sectionGames.forEach { game ->
                val key = game.sourcePostUrl.ifBlank { game.url }
                if (key.isNotBlank()) {
                    merged[key] = game.copy(platform = section.platform)
                }
            }
        }

        return BloggerFeedResult(
            blogId = main.blogId,
            games = merged.values.toList(),
            rawEntryCount = main.rawEntryCount
        )
    }

    private fun labelFeedUrl(label: String): String {
        val base = feedUrl.substringBefore('?').trimEnd('/')
        val encodedLabel = URLEncoder.encode(label, "UTF-8").replace("+", "%20")
        return "$base/-/$encodedLabel?alt=json&max-results=100"
    }

    /**
     * Blogger returns up to 100 raw entries per page. Continue while the raw
     * page is full even if the parser produced fewer Game objects from it.
     */
    private fun fetchAllPages(url: String, onPage: (BloggerFeedResult) -> Unit = {}): BloggerFeedResult {
        val base = url.substringBefore('?')
        val query = url.substringAfter('?', "")
        val allGames = LinkedHashMap<String, Game>()
        var blogId = ""
        var totalRawEntries = 0

        for (page in 0 until 50) {
            val startIndex = page * 100 + 1
            val pageUrl = buildString {
                append(base)
                append('?')
                if (query.isNotBlank()) {
                    append(query)
                    append('&')
                }
                append("start-index=")
                append(startIndex)
            }
            val result = fetchFeed(pageUrl)
            if (blogId.isBlank()) blogId = result.blogId
            totalRawEntries += result.rawEntryCount
            onPage(result)
            result.games.forEach { game ->
                val key = game.sourcePostUrl.ifBlank { game.url }
                if (key.isNotBlank()) allGames[key] = game
            }
            if (result.rawEntryCount < 100) break
        }

        return BloggerFeedResult(
            blogId = blogId,
            games = allGames.values.toList(),
            rawEntryCount = totalRawEntries
        )
    }

    private fun fetchFeed(url: String): BloggerFeedResult {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("User-Agent", "MarcoRX6-Android/3.0")
        connection.setRequestProperty("Accept", "application/json")

        val body = try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            if (status !in 200..299) {
                throw IllegalStateException("Blogger feed request failed: HTTP $status")
            }
            stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }

        val feed = JSONObject(body).optJSONObject("feed") ?: JSONObject()
        val feedId = feed.optJSONObject("id")
            ?.optString(36.toChar().toString() + "t", "")
            .orEmpty()
        val blogId = Regex("blog-(\\d+)").find(feedId)
            ?.groupValues?.getOrNull(1).orEmpty()

        val entries = feed.optJSONArray("entry") ?: JSONArray()
        val games = buildList {
            for (index in 0 until entries.length()) {
                val entry = entries.optJSONObject(index) ?: continue
                BloggerFeedParser.parseBlogEntry(entry)?.let(::add)
            }
        }
        return BloggerFeedResult(
            blogId = blogId,
            games = games,
            rawEntryCount = entries.length()
        )
    }
}
