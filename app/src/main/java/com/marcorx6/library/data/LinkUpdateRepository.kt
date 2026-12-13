package com.marcorx6.library.data

import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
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
            val urlKey = "url:" + normalizePostUrl(game.sourcePostUrl.ifBlank { game.url })
            val idKey = normalizePostId(game.bloggerPostId).takeIf { it.isNotBlank() }?.let { "id:$it" }
            val updatedAt = updates[urlKey] ?: idKey?.let(updates::get) ?: return@map game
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
            snapshot.documents.forEach { document ->
                val updatedAt = document.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                if (updatedAt <= 0L) return@forEach
                val postUrl = normalizePostUrl(document.getString("postUrl").orEmpty())
                if (postUrl.isNotBlank()) put("url:$postUrl", updatedAt)
                val postId = normalizePostId(document.getString("postId").orEmpty())
                if (postId.isNotBlank()) put("id:$postId", updatedAt)
            }
        }
    }.onFailure {
        android.util.Log.w("LinkUpdateRepository", "Unable to load shared link-update metadata", it)
    }.getOrDefault(emptyMap())

    private fun normalizePostUrl(value: String): String =
        value.trim().trimEnd('/').lowercase(Locale.ROOT)

    private fun normalizePostId(value: String): String {
        val raw = value.trim()
        if (raw.isBlank()) return ""
        return Regex("(?:post-)?(\\d+)$").find(raw)?.groupValues?.getOrNull(1) ?: raw
    }
}
