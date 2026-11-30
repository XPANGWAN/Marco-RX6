package com.marcorx6.library.data

import android.content.Context
import java.util.Locale

/**
 * Persists local tombstones for Blogger posts deleted by an administrator.
 * The public feed proxy can briefly return cached entries after Blogger DELETE
 * succeeds, so imported copies must remain suppressed without clearing app data.
 */
internal class DeletedBloggerPostRegistry(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun contains(game: Game): Boolean {
        val stored = preferences.getStringSet(KEY_POSTS, emptySet()).orEmpty()
        return keys(game).any(stored::contains)
    }

    @Synchronized
    fun add(game: Game) {
        val keys = keys(game)
        if (keys.isEmpty()) return
        val stored = HashSet(preferences.getStringSet(KEY_POSTS, emptySet()).orEmpty())
        if (stored.addAll(keys)) {
            preferences.edit().putStringSet(KEY_POSTS, stored).apply()
        }
    }

    private fun keys(game: Game): Set<String> = buildSet {
        game.bloggerPostId.trim().takeIf { it.isNotBlank() }?.let {
            add("id:" + it.lowercase(Locale.ROOT))
        }
        game.sourcePostUrl.trim().trimEnd('/').takeIf { it.isNotBlank() }?.let {
            add("url:" + it.lowercase(Locale.ROOT))
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "deleted_blogger_posts"
        const val KEY_POSTS = "tombstones"
    }
}
