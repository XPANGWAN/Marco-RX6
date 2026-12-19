package com.marcorx6.library.ui.covers

import com.marcorx6.library.ui.*

import android.content.Context
import android.widget.ImageView
import android.view.View
import android.view.ViewGroup
import com.marcorx6.library.data.CoverRepository
import com.marcorx6.library.data.Game
import com.marcorx6.library.network.BloggerFeedParser
import java.io.File

/** Owns the cover cache lifecycle and the UI-facing cover loading operations. */
internal class CoverRuntimeFeature(
    context: Context,
    private val filesDir: File,
    private val games: () -> List<Game>
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val repository = CoverRepository(appContext)
    private val displayController = CoverDisplayController(
        normalizeUrl = BloggerFeedParser::normalizeBloggerImageUrl,
        resolveKey = { localPath, imageUrl ->
            CoverKeyResolver.resolve(localPath, imageUrl, repository::stableCacheName)
        },
        loadBitmap = { localPath, imageUrl, callback ->
            repository.load(localPath, imageUrl, callback)
        },
        accentColor = {
            val appearance = AppearancePreferencesStore.appearance(appContext)
            val accentId = appearance.getString(
                AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID
            ) ?: AccentPalette.DEFAULT_ID
            AccentPalette.color(accentId)
        }
    )

    fun load(image: ImageView, localPath: String, imageUrl: String) =
        displayController.load(image, localPath, imageUrl)

    fun stableCacheName(value: String): String = repository.stableCacheName(value)

    fun restoreAttachedCovers(root: View) {
        fun visit(view: View) {
            if (!view.isAttachedToWindow || !view.isShown) return
            if (view is ImageView) {
                displayController.restore(view)
            } else if (view is ViewGroup) {
                for (index in 0 until view.childCount) visit(view.getChildAt(index))
            }
        }
        visit(root)
    }

    fun trimMemory(level: Int) = repository.trimMemory(level)

    fun deleteIfUnused(path: String) {
        CoverFileCleanup.deleteIfUnused(
            File(filesDir, "covers"),
            path,
            games().map { it.coverLocalPath }
        )
    }

    override fun close() = repository.close()
}
