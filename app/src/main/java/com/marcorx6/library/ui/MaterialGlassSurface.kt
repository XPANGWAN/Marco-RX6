package com.marcorx6.library.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable

/**
 * Shared medium-strength glass surface for the MARCO Material visual system.
 *
 * This uses translucent tonal layers, a restrained accent tint and
 * elevation. It deliberately avoids per-card bitmap blur so scrolling remains
 * smooth on Android 8+ devices and all existing palettes remain supported.
 */
internal object MaterialGlassSurface {
    fun drawable(
        dp: (Int) -> Int,
        darkMode: Boolean,
        accent: Int,
        cornerRadius: Int,
        strength: Float = 1f
    ): GradientDrawable {
        val amount = strength.coerceIn(0.65f, 1.15f)
        val topBase = if (darkMode) Color.rgb(48, 54, 65) else Color.rgb(255, 255, 255)
        val bottomBase = if (darkMode) Color.rgb(17, 21, 29) else Color.rgb(232, 237, 244)
        val tint = if (darkMode) 0.13f else 0.075f
        val top = AccentPalette.surface(topBase, accent, tint * amount)
        val bottom = AccentPalette.surface(bottomBase, accent, tint * amount * 0.82f)
        val topAlpha = if (darkMode) (190 * amount).toInt() else (212 * amount).toInt()
        val bottomAlpha = if (darkMode) (168 * amount).toInt() else (190 * amount).toInt()
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.argb(topAlpha.coerceIn(170, 245), Color.red(top), Color.green(top), Color.blue(top)),
                Color.argb(bottomAlpha.coerceIn(160, 240), Color.red(bottom), Color.green(bottom), Color.blue(bottom))
            )
        ).apply {
            this.cornerRadius = dp(cornerRadius).toFloat()
            // Borderless tonal glass: depth comes from translucent layers and
            // elevation, never from an enclosing outline. Accent is used as a tint.

        }
    }
}
