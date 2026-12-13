package com.marcorx6.library.data

import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import java.net.URI
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Stable identity helpers shared by Blogger feed records and Worker metadata.
 * Blogger IDs can arrive as numeric IDs or full tag:blogger.com URIs.
 */
internal object LinkUpdateKey {
    fun normalizePostUrl(value: String): String {
        val raw = value.trim()
        if (raw.isBlank()) return ""
        return runCatching {
            val uri = URI(raw)
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            if (host.isBlank()) {
                raw.substringBefore('#').substringBefore('?').trimEnd('/').lowercase(Locale.ROOT)
            } else {
                val normalizedHost = host.removePrefix("www.").removePrefix("m.")
                val path = uri.rawPath.orEmpty().replace(Regex("/{2,}"), "/").trimEnd('/')
                normalizedHost + path.lowercase(Locale.ROOT)
            }
        }.getOrDefault(raw.substringBefore('#').substringBefore('?').trimEnd('/').lowercase(Locale.ROOT))
    }

    fun normalizePostId(value: String): String {
        val raw = value.trim()
        if (raw.isBlank()) return ""
        val bloggerId = Regex("(?:^|[^a-z0-9])post[-_]?([0-9]+)(?:$|[^0-9])", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)
        return bloggerId ?: Regex("(\\d+)$").find(raw)?.groupValues?.getOrNull(1) ?: raw.lowercase(Locale.ROOT)
    }

    fun normalizeTitle(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\p{Punct}\\s\\p{Z}\\p{Cf}]+"), "")
            .trim()
}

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
            val url = LinkUpdateKey.normalizePostUrl(game.sourcePostUrl.ifBlank { game.url })
            val id = LinkUpdateKey.normalizePostId(game.bloggerPostId)
            val title = LinkUpdateKey.normalizeTitle(game.name)
            val matchingTimes = buildList {
                if (url.isNotBlank()) updates["url:$url"]?.let(::add)
                if (id.isNotBlank()) updates["id:$id"]?.let(::add)
                if (title.isNotBlank()) updates["title:$title"]?.let(::add)
            }
            val updatedAt = matchingTimes.maxOrNull() ?: game.linkUpdatedAt
            if (updatedAt > game.linkUpdatedAt) game.copy(linkUpdatedAt = updatedAt) else game
        }
    }

    private fun loadUpdates(): Map<String, Long> = runCatching {
        val snapshot = Tasks.await(
            FirebaseFirestore.getInstance()
                .collection("linkUpdates")
                // The Android Firestore SDK does not support field projection.
                // Bound reads to the newest metadata records to keep badge sync predictable.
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

                val postUrl = LinkUpdateKey.normalizePostUrl(document.getString("postUrl").orEmpty())
                keepNewest("url:$postUrl", updatedAt)

                val postId = LinkUpdateKey.normalizePostId(document.getString("postId").orEmpty())
                keepNewest("id:$postId", updatedAt)

                val gameName = LinkUpdateKey.normalizeTitle(document.getString("gameName").orEmpty())
                keepNewest("title:$gameName", updatedAt)
            }
        }
    }.onFailure {
        android.util.Log.w("LinkUpdateRepository", "Unable to load shared link-update metadata", it)
    }.getOrDefault(emptyMap())
}
