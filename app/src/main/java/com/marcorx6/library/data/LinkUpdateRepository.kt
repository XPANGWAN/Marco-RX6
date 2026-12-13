package com.marcorx6.library.data

import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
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
            val key = normalizePostUrl(game.sourcePostUrl.ifBlank { game.url })
            val updatedAt = updates[key] ?: return@map game
            game.copy(linkUpdatedAt = maxOf(game.linkUpdatedAt, updatedAt))
        }
    }

    private fun loadUpdates(): Map<String, Long> = runCatching {
        val snapshot = Tasks.await(
            FirebaseFirestore.getInstance()
                .collection("linkUpdates")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(300)
                .get(),
            12,
            TimeUnit.SECONDS
        )
        snapshot.documents.mapNotNull { document ->
            val postUrl = normalizePostUrl(document.getString("postUrl").orEmpty())
            val updatedAt = document.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
            if (postUrl.isBlank() || updatedAt <= 0L) null else postUrl to updatedAt
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun normalizePostUrl(value: String): String =
        value.trim().trimEnd('/').lowercase(java.util.Locale.ROOT)
}
