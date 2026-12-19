package com.marcorx6.library.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.widget.ImageView
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong

/**
 * Blurs the featured artwork off the main thread. ImageView callbacks are commonly
 * delivered on the UI thread, so doing pixel processing directly here can freeze
 * library startup and trigger an ANR.
 */
internal class SoftBlurImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ImageView(context, attrs) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestGeneration = AtomicLong(0L)
    @Volatile private var blurTask: Future<*>? = null

    override fun setImageBitmap(bitmap: Bitmap?) = setSourceBitmap(bitmap)

    /** Explicit entry point for the cover pipeline; avoids drawable callback ambiguity. */
    fun setSourceBitmap(bitmap: Bitmap?) {
        val generation = requestGeneration.incrementAndGet()
        blurTask?.cancel(true)
        if (bitmap == null || bitmap.isRecycled) {
            mainHandler.post {
                if (requestGeneration.get() == generation) displayBitmap(bitmap)
            }
            return
        }

        // Keep the source bitmap owned by the image loader; only generated bitmaps
        // are recycled by this view.
        blurTask = blurExecutor.submit {
            var result: Bitmap? = null
            try {
                if (!Thread.currentThread().isInterrupted && !bitmap.isRecycled) {
                    result = createBlurredBitmap(bitmap)
                }
            } catch (_: Exception) {
                // If a source is recycled while loading, keep the last valid image.
            }
            val completed = result
            if (completed != null) {
                mainHandler.post {
                    if (requestGeneration.get() == generation && !completed.isRecycled) {
                        displayBitmap(completed)
                    } else if (!completed.isRecycled) {
                        completed.recycle()
                    }
                }
            }
        }
    }

    override fun setImageDrawable(drawable: android.graphics.drawable.Drawable?) {
        if (drawable == null) {
            setImageBitmap(null)
            return
        }
        val bitmap = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        if (bitmap != null && !bitmap.isRecycled) {
            setImageBitmap(bitmap)
        } else {
            // Non-bitmap drawables (for example vector placeholders) are cheap to
            // display directly and should not be rasterized on the UI thread.
            requestGeneration.incrementAndGet()
            blurTask?.cancel(true)
            super.setImageDrawable(drawable)
        }
    }

    private fun displayBitmap(bitmap: Bitmap?) {\n        // Use the Drawable overload directly. ImageView.setImageBitmap delegates to\n        // setImageDrawable internally, which would re-enter this override.\n        super.setImageDrawable(bitmap?.let { android.graphics.drawable.BitmapDrawable(resources, it) })\n    }\n\n    private fun createBlurredBitmap(bitmap: Bitmap): Bitmap {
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
        return feathered
    }

    /** Fade the blurred bitmap itself to transparency on all four edges. */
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

    private companion object {
        // A single worker bounds CPU and memory usage even when several covers load
        // at once. Per-view generations discard outdated results after a swipe.
        val blurExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "marco-popular-blur").apply { isDaemon = true }
        }
    }
}
