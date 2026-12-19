package com.marcorx6.library.ui

import android.widget.ImageView

internal class CoverDisplayController(
    private val normalizeUrl: (String) -> String,
    private val resolveKey: (String, String) -> String,
    private val loadBitmap: (String, String, (android.graphics.Bitmap?) -> Unit) -> Unit,
    private val accentColor: () -> Int
) {
    private data class RequestState(val key: String)

    fun load(image: ImageView, localPath: String, imageUrl: String) {
        val resolvedImageUrl = normalizeUrl(imageUrl)
        if (localPath.isBlank() && resolvedImageUrl.isBlank()) {
            image.tag = null
            // The vector cover placeholder stays centered and visually quiet until a real cover exists.
            // Keep the empty state centered and visually quiet until a real cover exists.
            image.scaleType = ImageView.ScaleType.CENTER_INSIDE
            image.setPadding(
                (image.resources.displayMetrics.density * 28).toInt(),
                (image.resources.displayMetrics.density * 28).toInt(),
                (image.resources.displayMetrics.density * 28).toInt(),
                (image.resources.displayMetrics.density * 28).toInt()
            )
            image.imageTintList = android.content.res.ColorStateList.valueOf(
                android.graphics.Color.rgb(145, 153, 166)
            )
            image.setImageResource(com.marcorx6.library.R.drawable.ic_game_cover_placeholder)
            return
        }

        val key = resolveKey(localPath, resolvedImageUrl)
        val previous = image.tag as? RequestState
        if (previous?.key == key) {
            // A matching request is already displayed or in flight. Do not reset the
            // drawable or enqueue another callback for the same ImageView.
            return
        }

        val state = RequestState(key)
        image.tag = state
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        image.setPadding(0, 0, 0, 0)
        image.imageTintList = null
        // Keep the currently displayed bitmap while the replacement is loading.
        // Clearing it here causes a visible gallery-icon flash whenever the user
        // swipes between images in the full-screen article viewer.
        if (image.drawable == null) {
            image.setImageResource(com.marcorx6.library.R.drawable.ic_game_cover_placeholder)
            image.imageTintList = android.content.res.ColorStateList.valueOf(
                android.graphics.Color.rgb(145, 153, 166)
            )
        }
        loadBitmap(localPath, resolvedImageUrl) { bitmap ->
            if (image.tag === state) {
                if (bitmap != null) {
                    image.imageTintList = null
                    image.setImageBitmap(bitmap)
                } else {
                    // Permit a later render to retry a failed cover request.
                    image.tag = null
                }
            }
        }
    }
}
