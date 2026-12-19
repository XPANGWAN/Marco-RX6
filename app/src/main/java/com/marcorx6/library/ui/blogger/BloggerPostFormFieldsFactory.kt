package com.marcorx6.library.ui

import android.app.Activity
import android.graphics.drawable.Drawable
import android.widget.EditText
import android.widget.ImageView

internal data class BloggerPostFormFields(
    val title: EditText,
    val body: EditText,
    val coverUrl: EditText,
    val relatedLink: EditText,
    val genre: EditText,
    val releaseYear: EditText,
    val packageSize: EditText,
    val version: EditText,
    val fileFormat: EditText,
    val language: EditText,
    val password: EditText,
    val rights: EditText,
    val youtubeVideo: EditText,
    val coverPreview: ImageView
)

internal class BloggerPostFormFieldsFactory(
    private val activity: Activity,
    private val dp: (Int) -> Int,
    private val makeInput: (String) -> EditText,
    private val rounded: (Int, Int) -> Drawable,
    private val panel: () -> Int,
    private val translate: (String) -> String
) {
    fun create(): BloggerPostFormFields {
        fun input(hint: String, number: Boolean = false) = makeInput(translate(hint)).apply {
            setSingleLine(true)
            minHeight = dp(52)
            if (number) inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val title = input("عنوان المقال")
        // Retained as an empty compatibility field; free-form descriptions are no longer part of this template.
        val body = input("").apply { visibility = android.view.View.GONE }
        val coverUrl = input("رابط صورة الغلاف (اختياري)").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val relatedLink = input("رابط التحميل الأساسي (اختياري)").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val genre = input("").apply { visibility = android.view.View.GONE }
        val releaseYear = input("", number = true).apply { visibility = android.view.View.GONE }
        val packageSize = input("الحجم (مثال: 2.5 GB)")
        val version = input("النسخة (مثال: v1.5)")
        val fileFormat = input("الصيغة (مثال: PKG)")
        val language = input("اللغة (مثال: الإنجليزية)")
        val password = input("كلمة السر (اختياري)")
        val rights = input("الحقوق (اختياري)")
        val youtubeVideo = input("رابط فيديو YouTube (اختياري)").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val appearance = AppearancePreferencesStore.appearance(activity)
        val accentId = appearance.getString(AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID)
            ?.takeIf { id -> AccentPalette.options.any { it.id == id } } ?: AccentPalette.DEFAULT_ID
        val coverPreview = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = translate("معاينة صورة غلاف المقال")
            background = MaterialGlassSurface.drawable(
                dp = dp,
                darkMode = AppearancePreferencesStore.isDarkMode(appearance),
                accent = AccentPalette.color(accentId),
                cornerRadius = 15,
                strength = 0.94f
            )
            clipToOutline = true
            elevation = dp(2).toFloat()
        }
        return BloggerPostFormFields(
            title, body, coverUrl, relatedLink, genre, releaseYear,
            packageSize, version, fileFormat, language, password, rights, youtubeVideo, coverPreview
        )
    }
}
