package com.marcorx6.library.data

import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Reads trusted link-change metadata so fresh installs and secondary devices
 * can show the same updated-link badge as devices that detected the change locally.
 */
internal class LinkUpdateRepository {
    @Volatile private var cachedUpdates: Map<String, Long>? = null

    fun beginSync() {
        cachedUpdates = null
    }

    fun enrich(games: List<Game>): List<Game> {
        val updates = cachedUpdates ?: loadUpdates().also { cachedUpdates = it }
        if (updates.isEmpty()) return games
        return games.map { game ->
            val urlKey = normalizePostUrl(game.sourcePostUrl.ifBlank { game.url })
                .takeIf { it.isNotBlank() }?.let { "url:$it" }
            val idKey = normalizePostId(game.bloggerPostId)
                .takeIf { it.isNotBlank() }?.let { "id:$it" }
            val titleKey = normalizeTitle(game.name)
                .takeIf { it.isNotBlank() }?.let { "title:$it" }
            val updatedAt = urlKey?.let(updates::get)
                ?: idKey?.let(updates::get)
                ?: titleKey?.let(updates::get)
                ?: return@map game
            game.copy(linkUpdatedAt = maxOf(game.linkUpdatedAt, updatedAt))
        }
    }

    private fun loadUpdates(): Map<String, Long> = runCatching {
        val snapshot = Tasks.await(
            FirebaseFirestore.getInstance()
                .collection("linkUpdates")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(500)
                .get(),
            15,
            TimeUnit.SECONDS
        )
        buildMap {
            fun keepNewest(key: String, timestamp: Long) {
                if (key.isNotBlank()) put(key, maxOf(get(key) ?: 0L, timestamp))
            }
            snapshot.documents.forEach { document ->
                val updatedAt = runCatching {
                    document.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                }.getOrDefault(0L)
                if (updatedAt <= 0L) return@forEach

                val postUrl = normalizePostUrl(document.getString("postUrl").orEmpty())
                keepNewest("url:$postUrl", updatedAt)

                val postId = normalizePostId(document.getString("postId").orEmpty())
                keepNewest("id:$postId", updatedAt)

                // URL aliases and Blogger ID formats can differ between the Worker
                // feed and Android feed. The post title is a final cross-device key.
                val gameName = normalizeTitle(document.getString("gameName").orEmpty())
                keepNewest("title:$gameName", updatedAt)
            }
        }
    }.onFailure {
        android.util.Log.w("LinkUpdateRepository", "Unable to load shared link-update metadata", it)
    }.getOrDefault(emptyMap())

    private fun normalizePostUrl(value: String): String {
        val raw = value.trim()
        if (raw.isBlank()) return ""
        return runCatching {
            val uri = URI(raw)
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            val path = uri.rawPath.orEmpty().trimEnd('/')
            if (host.isBlank()) raw.substringBefore('#').substringBefore('?').trimEnd('/').lowercase(Locale.ROOT)
            else host.removePrefix("www.") + path
        }.getOrDefault(raw.substringBefore('#').substringBefore('?').trimEnd('/').lowercase(Locale.ROOT))
    }

    private fun normalizePostId(value: String): String {
        val raw = value.trim()
        if (raw.isBlank()) return ""
        return Regex("(?:post-)?(\\d+)$").find(raw)?.groupValues?.getOrNull(1) ?: raw
    }

    private fun normalizeTitle(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[\\p{Punct}\\s\\p{Z}]+"), "")
            .trim()
}
