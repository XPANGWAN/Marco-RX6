package com.marcorx6.library.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.widget.LinearLayout
import android.widget.TextView

internal class GameDetailsBottomBarFactory(
    private val activity: Activity,
    private val dp: (Int) -> Int,
    private val rounded: (Int, Int) -> Drawable,
    private val isDarkMode: () -> Boolean,
    private val white: () -> Int,
    private val panel: () -> Int,
    private val translate: (String) -> String
) {
    fun create(
        offlineLabel: String,
        isAdmin: Boolean,
        onOffline: () -> Unit,
        onShare: () -> Unit,
        onComments: () -> Unit,
        onEdit: () -> Unit,
        onDelete: () -> Unit
    ): LinearLayout {
        val appearance = AppearancePreferencesStore.appearance(activity)
        val selectedAccentId = appearance.getString(
            AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID
        )?.takeIf { id -> AccentPalette.options.any { it.id == id } } ?: AccentPalette.DEFAULT_ID
        val dark = isDarkMode()
        val accent = AccentPalette.color(selectedAccentId)
        val accentText = AccentPalette.readableAccentText(selectedAccentId, dark)

        val bottom = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = MaterialGlassSurface.drawable(::dp, dark, accent, 18, 0.96f)
        }
        fun readerAction(label: String, action: () -> Unit, primary: Boolean = false) = TextView(activity).apply {
            text = label
            contentDescription = label
            textSize = 12f
            setTextColor(if (primary) AccentPalette.foregroundForColor(accent) else if (dark) Color.WHITE else Color.rgb(25, 29, 36))
            gravity = android.view.Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            background = if (primary) android.graphics.drawable.GradientDrawable().apply {
                setColor(accent)
                cornerRadius = dp(11).toFloat()
                setStroke(dp(1), AccentPalette.surface(accent, Color.WHITE, 0.22f))
            } else MaterialGlassSurface.drawable(::dp, dark, accent, 11, 0.72f)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            minHeight = dp(48)
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                foreground = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Color.argb(78, Color.red(accent), Color.green(accent), Color.blue(accent))),
                    null,
                    android.graphics.drawable.ColorDrawable(Color.WHITE)
                )
            }
            setOnClickListener { action() }
        }

        bottom.addView(readerAction(offlineLabel, onOffline, primary = true), LinearLayout.LayoutParams(0, -2, 1.2f).apply {
            rightMargin = dp(6)
        })
        bottom.addView(readerAction(translate("مشاركة"), onShare), LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(readerAction(translate("التعليقات"), onComments), LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = dp(6)
        })
        if (isAdmin) {
            bottom.addView(readerAction(translate("تعديل"), onEdit), LinearLayout.LayoutParams(-2, -2).apply {
                leftMargin = dp(8)
            })
            bottom.addView(readerAction(translate("حذف"), onDelete), LinearLayout.LayoutParams(-2, -2).apply {
                leftMargin = dp(8)
            })
        }
        return bottom
    }
}
