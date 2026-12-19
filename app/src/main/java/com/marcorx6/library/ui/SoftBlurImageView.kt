package com.marcorx6.library.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.widget.ImageView

/**
 * Blur-only artwork view used behind the featured carousel.
 *
 * The source cover is center-cropped to the view's fixed viewport before the
 * Android 12+ RenderEffect is applied. This prevents switching between portrait
 * and landscape source covers from changing the blur's apparent scale.
 * Android 8–11 use the downsampled software blur fallback below.
 */
internal class SoftBlurImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ImageView(context, attrs) {

    private var sourceBitmap: Bitmap? = null
    private var applyingViewportBitmap = false

    override fun setImageBitmap(bitmap: Bitmap?) {
        if (android.os.Build.VERSION.SDK_INT < 31) {
            showBlurredBitmap(bitmap)
            return
        }
        sourceBitmap = bitmap?.takeUnless { it.isRecycled }
        applyViewportCrop()
    }

    override fun setImageDrawable(drawable: android.graphics.drawable.Drawable?) {
        // ImageView.setImageBitmap delegates to setImageDrawable internally.
        // Let that final cropped bitmap reach the platform implementation directly.
        if (applyingViewportBitmap) {
            super.setImageDrawable(drawable)
            return
        }
        if (drawable == null) {
            sourceBitmap = null
            super.setImageDrawable(null)
            return
        }
        if (android.os.Build.VERSION.SDK_INT < 31) {
            val bitmapDrawable = drawable as? android.graphics.drawable.BitmapDrawable
            val source = bitmapDrawable?.bitmap
            if (source != null && !source.isRecycled) {
                showBlurredBitmap(source)
                return
            }
            val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 112
            val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 112
            val raster = Bitmap.createBitmap(width.coerceAtMost(512), height.coerceAtMost(512), Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(raster)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            showBlurredBitmap(raster)
            if (!raster.isRecycled) raster.recycle()
            return
        }

        val bitmapDrawable = drawable as? android.graphics.drawable.BitmapDrawable
        val source = bitmapDrawable?.bitmap
        if (source != null && !source.isRecycled) {
            sourceBitmap = source
            applyViewportCrop()
        } else {
            sourceBitmap = null
            super.setImageDrawable(drawable)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (android.os.Build.VERSION.SDK_INT >= 31 && (w != oldw || h != oldh)) {
            applyViewportCrop()
        }
    }

    private fun applyViewportCrop() {
        if (applyingViewportBitmap) return
        val source = sourceBitmap
        if (source == null || source.isRecycled || width <= 0 || height <= 0) {
            if (source == null) super.setImageBitmap(null)
            return
        }

        val targetRatio = width.toFloat() / height.toFloat()
        val sourceRatio = source.width.toFloat() / source.height.toFloat()
        val crop = if (sourceRatio > targetRatio) {
            val cropWidth = (source.height * targetRatio).toInt().coerceIn(1, source.width)
            val left = (source.width - cropWidth) / 2
            Bitmap.createBitmap(source, left, 0, cropWidth, source.height)
        } else {
            val cropHeight = (source.width / targetRatio).toInt().coerceIn(1, source.height)
            val top = (source.height - cropHeight) / 2
            Bitmap.createBitmap(source, 0, top, source.width, cropHeight)
        }

        applyingViewportBitmap = true
        try {
            // The cropped bitmap has exactly the viewport aspect ratio, so CENTER_CROP
            // uses the same scale for every selected game and never stretches the blur.
            super.setImageBitmap(crop)
        } finally {
            applyingViewportBitmap = false
        }
    }

    private fun showBlurredBitmap(bitmap: Bitmap?) {
        if (bitmap == null || android.os.Build.VERSION.SDK_INT >= 31 || bitmap.isRecycled) {
            super.setImageBitmap(bitmap)
            return
        }
        // Keep both dimensions bounded without distorting portrait or landscape covers.
        // createScaledBitmap may return the source itself when dimensions already match,
        // so never recycle it: image loaders can still own and reuse that bitmap.
        val maxDimension = 112
        val sourceWidth = bitmap.width.coerceAtLeast(1)
        val sourceHeight = bitmap.height.coerceAtLeast(1)
        val scale = minOf(
            maxDimension.toFloat() / sourceWidth,
            maxDimension.toFloat() / sourceHeight
        )
        val targetWidth = (sourceWidth * scale).toInt().coerceAtLeast(1)
        val targetHeight = (sourceHeight * scale).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        val blurred = boxBlur(small, 12)
        if (small !== bitmap && !small.isRecycled) small.recycle()
        super.setImageBitmap(blurred)
    }

    private fun boxBlur(source: Bitmap, radius: Int): Bitmap {
        val width = source.width
        val height = source.height
        val input = IntArray(width * height)
        val horizontal = IntArray(width * height)
        val output = IntArray(width * height)
        source.getPixels(input, 0, width, 0, 0, width, height)
        val span = radius * 2 + 1

        for (y in 0 until height) {
            var a = 0; var r = 0; var g = 0; var b = 0
            for (x in -radius..radius) {
                val color = input[y * width + x.coerceIn(0, width - 1)]
                a += color ushr 24
                r += (color shr 16) and 255
                g += (color shr 8) and 255
                b += color and 255
            }
            for (x in 0 until width) {
                horizontal[y * width + x] = ((a / span) shl 24) or
                    ((r / span) shl 16) or ((g / span) shl 8) or (b / span)
                val remove = input[y * width + (x - radius).coerceIn(0, width - 1)]
                val add = input[y * width + (x + radius + 1).coerceIn(0, width - 1)]
                a += (add ushr 24) - (remove ushr 24)
                r += ((add shr 16) and 255) - ((remove shr 16) and 255)
                g += ((add shr 8) and 255) - ((remove shr 8) and 255)
                b += (add and 255) - (remove and 255)
            }
        }

        for (x in 0 until width) {
            var a = 0; var r = 0; var g = 0; var b = 0
            for (y in -radius..radius) {
                val color = horizontal[y.coerceIn(0, height - 1) * width + x]
                a += color ushr 24
                r += (color shr 16) and 255
                g += (color shr 8) and 255
                b += color and 255
            }
            for (y in 0 until height) {
                output[y * width + x] = ((a / span) shl 24) or
                    ((r / span) shl 16) or ((g / span) shl 8) or (b / span)
                val remove = horizontal[(y - radius).coerceIn(0, height - 1) * width + x]
                val add = horizontal[(y + radius + 1).coerceIn(0, height - 1) * width + x]
                a += (add ushr 24) - (remove ushr 24)
                r += ((add shr 16) and 255) - ((remove shr 16) and 255)
                g += ((add shr 8) and 255) - ((remove shr 8) and 255)
                b += (add and 255) - (remove and 255)
            }
        }
        return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
    }
}
