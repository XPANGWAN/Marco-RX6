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
    @Volatile private var cachedAtMillis: Long = 0L

    companion object {
        // A sync can run more often than link metadata changes. Reuse the shared
        // snapshot for five minutes instead of rereading every historical page.
        private const val CACHE_TTL_MS = 5L * 60L * 1000L
    }

    fun beginSync() {
        if (System.currentTimeMillis() - cachedAtMillis >= CACHE_TTL_MS) {
            cachedUpdates = null
        }
    }

    fun enrich(games: List<Game>): List<Game> {
        val updates = cachedUpdates ?: loadUpdates().also {
            cachedUpdates = it
            cachedAtMillis = System.currentTimeMillis()
        }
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
        val collection = FirebaseFirestore.getInstance().collection("linkUpdates")
        val pageSize = 500
        val baseQuery = collection
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .limit(pageSize.toLong())
        val updates = mutableMapOf<String, Long>()
        var lastDocument: com.google.firebase.firestore.DocumentSnapshot? = null

        // Read every page, not just the newest 500 records. Otherwise a game can
        // silently lose its badge once the global linkUpdates collection grows.
        while (true) {
            val pageQuery = if (lastDocument == null) baseQuery else baseQuery.startAfter(lastDocument)
            val snapshot = Tasks.await(pageQuery.get(), 15, TimeUnit.SECONDS)
            snapshot.documents.forEach { document ->
                val updatedAt = runCatching {
                    document.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                }.getOrDefault(0L)
                if (updatedAt <= 0L) return@forEach

                fun keepNewest(key: String) {
                    if (key.isNotBlank()) updates[key] = maxOf(updates[key] ?: 0L, updatedAt)
                }
                val postUrl = LinkUpdateKey.normalizePostUrl(document.getString("postUrl").orEmpty())
                keepNewest("url:$postUrl")

                val postId = LinkUpdateKey.normalizePostId(document.getString("postId").orEmpty())
                keepNewest("id:$postId")

                val gameName = LinkUpdateKey.normalizeTitle(document.getString("gameName").orEmpty())
                keepNewest("title:$gameName")
            }
            if (snapshot.size() < pageSize) break
            lastDocument = snapshot.documents.lastOrNull() ?: break
        }
        updates
    }.onFailure {
        android.util.Log.w("LinkUpdateRepository", "Unable to load shared link-update metadata", it)
    }.getOrDefault(emptyMap())
}
