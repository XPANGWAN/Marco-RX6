package com.marcorx6.library.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.widget.ImageView

/**
 * Lightweight bitmap blur fallback for Android 8–11.
 * The source is downsampled before a separable box blur to keep the work small.
 */
internal class SoftBlurImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ImageView(context, attrs) {

    override fun setImageBitmap(bitmap: Bitmap?) {
        showBlurredBitmap(bitmap)
    }

    // Image loaders commonly deliver covers through setImageDrawable rather than
    // setImageBitmap. Handle both paths so Android 8–11 never silently shows a sharp
    // rectangular image behind the featured carousel.
    override fun setImageDrawable(drawable: android.graphics.drawable.Drawable?) {
        if (drawable == null) {
            super.setImageDrawable(null)
            return
        }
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
    }

    private fun showBlurredBitmap(bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled) {
            super.setImageBitmap(bitmap)
            return
        }
        // Keep both dimensions bounded without distorting portrait or landscape covers.
        // createScaledBitmap may return the source itself when dimensions already match,
        // so never recycle it: image loaders can still own and reuse that bitmap.
        val maxDimension = 256
        val sourceWidth = bitmap.width.coerceAtLeast(1)
        val sourceHeight = bitmap.height.coerceAtLeast(1)
        val scale = minOf(
            maxDimension.toFloat() / sourceWidth,
            maxDimension.toFloat() / sourceHeight
        )
        val targetWidth = (sourceWidth * scale).toInt().coerceAtLeast(1)
        val targetHeight = (sourceHeight * scale).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        val blurred = boxBlur(small, 18)
        if (small !== bitmap && !small.isRecycled) small.recycle()
        val feathered = featherEdges(blurred)
        if (feathered !== blurred && !blurred.isRecycled) blurred.recycle()
        super.setImageBitmap(feathered)
    }

    /**
     * Fade the actual blurred pixels to transparency on every edge. Because the
     * alpha is part of the bitmap, no parent clipping rectangle or palette-colored
     * overlay can leave visible horizontal/vertical seams.
     */
    private fun featherEdges(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        if (width < 4 || height < 4) return source
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val fadeX = (width * 0.22f).coerceAtLeast(2f)
        val fadeY = (height * 0.22f).coerceAtLeast(2f)
        for (y in 0 until height) {
            val dy = minOf(y + 1f, height - y.toFloat())
            val fy = (dy / fadeY).coerceIn(0f, 1f)
            val sy = fy * fy * (3f - 2f * fy)
            for (x in 0 until width) {
                val dx = minOf(x + 1f, width - x.toFloat())
                val fx = (dx / fadeX).coerceIn(0f, 1f)
                val sx = fx * fx * (3f - 2f * fx)
                val index = y * width + x
                val color = pixels[index]
                val alpha = ((color ushr 24) * sx * sy).toInt().coerceIn(0, 255)
                pixels[index] = (alpha shl 24) or (color and 0x00FFFFFF)
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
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
