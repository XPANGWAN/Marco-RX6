package com.marcorx6.library.ui

import android.app.AlertDialog
import android.app.Activity
import android.content.Intent
import android.content.ActivityNotFoundException
import android.net.Uri
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import com.marcorx6.library.network.BloggerFeedParser

internal class GameDownloadLinksViewFactory(
    private val activity: Activity,
    private val dp: (Int) -> Int,
    private val rounded: (Int, Int) -> Drawable,
    private val panel: () -> Int,
    private val red: () -> Int,
    private val white: () -> Int,
    private val enqueueDownload: (url: String, label: String, sourcePostUrl: String) -> Unit,
    private val onDownloadAccepted: () -> Unit,
    private val translate: (String) -> String
) {
    private data class DownloadItem(val url: String, val label: String)

    fun createFromHtml(bloggerHtml: String, gameName: String, sourcePostUrl: String): View? {
        if (bloggerHtml.isBlank()) return null
        return create(BloggerFeedParser.extractDownloadLinks(bloggerHtml), gameName, sourcePostUrl)
    }

    fun create(downloadLinks: String, gameName: String, sourcePostUrl: String): View? {
        val downloads = try { JSONArray(downloadLinks) } catch (_: Exception) { JSONArray() }
        if (downloads.length() == 0) return null

        val validLinks = mutableListOf<DownloadItem>()
        for (index in 0 until downloads.length()) {
            val item = downloads.optJSONObject(index) ?: continue
            val target = item.optString("url").trim()
            if (!(target.startsWith("https://", ignoreCase = true) || target.startsWith("http://", ignoreCase = true))) continue
            val targetPath = target.substringBefore('?').substringBefore('#').lowercase(java.util.Locale.ROOT)
            if (Regex("\\.(?:jpe?g|png|gif|webp|bmp|svg|avif|jfif)$").containsMatchIn(targetPath)) continue
            val label = item.optString("label").ifBlank { "${translate("تحميل")} ${validLinks.size + 1}" }
            validLinks += DownloadItem(target, label)
        }
        if (validLinks.isEmpty()) return null

        val downloadSection = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = MaterialGlassSurface.drawable(dp, Color.luminance(panel()) < 0.5f, red(), 18, 0.78f)
        }
        downloadSection.addView(TextView(activity).apply {
            text = translate("روابط التحميل")
            textSize = 16f
            setTextColor(white())
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        }, LinearLayout.LayoutParams(-1, -2))

        val primary = validLinks.first()
        downloadSection.addView(TextView(activity).apply {
            text = translate("تحميل اللعبة الآن")
            setCompoundDrawablesRelativeWithIntrinsicBounds(com.marcorx6.library.R.drawable.ic_action_download, 0, 0, 0)
            compoundDrawablePadding = dp(10)
            compoundDrawableTintList = ColorStateList.valueOf(AccentPalette.foregroundForColor(red()))
            contentDescription = translate("تحميل اللعبة الآن")
            textSize = 15f
            setTextColor(AccentPalette.foregroundForColor(red()))
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(red(), Color.rgb(
                    (Color.red(red()) * 0.84f).toInt(),
                    (Color.green(red()) * 0.84f).toInt(),
                    (Color.blue(red()) * 0.84f).toInt()
                ))
            ).apply {
                cornerRadius = dp(15).toFloat()
            }
            minHeight = dp(56)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            elevation = dp(3).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { chooseDownloadHandler(primary, gameName, sourcePostUrl) }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        if (validLinks.size > 1) {
            downloadSection.addView(TextView(activity).apply {
                text = translate("روابط بديلة")
                textSize = 12f
                setTextColor(white())
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(5), 0, dp(7))
            }, LinearLayout.LayoutParams(-1, -2))
            validLinks.drop(1).forEach { item ->
                downloadSection.addView(TextView(activity).apply {
                    text = item.label
                    setCompoundDrawablesRelativeWithIntrinsicBounds(com.marcorx6.library.R.drawable.ic_action_download, 0, 0, 0)
                    compoundDrawablePadding = dp(8)
                    compoundDrawableTintList = ColorStateList.valueOf(white())
                    textSize = 12f
                    setTextColor(white())
                    gravity = Gravity.CENTER
                    setTypeface(null, Typeface.BOLD)
                    background = MaterialGlassSurface.drawable(
                        dp = dp,
                        darkMode = Color.luminance(panel()) < 0.5f,
                        accent = red(),
                        cornerRadius = 12,
                        strength = 0.66f
                    )
                    minHeight = dp(46)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { chooseDownloadHandler(item, gameName, sourcePostUrl) }
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
            }
        }
        return downloadSection
    }

    private fun chooseDownloadHandler(item: DownloadItem, gameName: String, sourcePostUrl: String) {
        val choices = arrayOf(
            translate("تطبيق MARCO RX6"),
            "1DM",
            "ADM"
        )
        AlertDialog.Builder(activity)
            .setTitle(translate("اختر تطبيق التنزيل"))
            .setItems(choices) { _, selected ->
                when (selected) {
                    0 -> confirmDownload(item, gameName, sourcePostUrl)
                    1 -> handOffToExternalManager(
                        item, gameName, listOf(
                            "idm.internet.download.manager",
                            "idm.internet.download.manager.plus"
                        )
                    )
                    2 -> handOffToExternalManager(item, gameName, listOf("com.dv.adm"))
                }
            }
            .setNegativeButton(translate("إلغاء"), null)
            .show().also { dialog ->
                val dark = Color.luminance(panel()) < 0.5f
                dialog.window?.apply {
                    setBackgroundDrawable(MaterialGlassSurface.drawable(dp, dark, red(), 22, 0.90f))
                    addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    if (android.os.Build.VERSION.SDK_INT >= 31) {
                        addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        setBackgroundBlurRadius(dp(28))
                    }
                    attributes = attributes.apply { dimAmount = 0.48f }
                }
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(white())
            }
    }

    private fun handOffToExternalManager(
        item: DownloadItem,
        gameName: String,
        packageCandidates: List<String>
    ) {
        val title = item.label.ifBlank { gameName }
        val packageName = packageCandidates.firstOrNull { candidate ->
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    activity.packageManager.getPackageInfo(
                        candidate,
                        android.content.pm.PackageManager.PackageInfoFlags.of(0)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    activity.packageManager.getPackageInfo(candidate, 0)
                }
            }.isSuccess
        }
        if (packageName == null) {
            val storePackage = packageCandidates.first()
            val storeUri = Uri.parse("https://play.google.com/store/apps/details?id=" + Uri.encode(storePackage))
            AlertDialog.Builder(activity)
                .setTitle(translate("التطبيق غير مثبت"))
                .setMessage(translate("يجب تثبيت تطبيق التنزيل أولاً من Google Play."))
                .setNegativeButton(translate("إلغاء"), null)
                .setPositiveButton(translate("تثبيت من Google Play")) { _, _ ->
                    val marketIntent = Intent(Intent.ACTION_VIEW, storeUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { activity.startActivity(marketIntent) }
                        .onFailure {
                            Toast.makeText(activity, translate("تعذر فتح Google Play"), Toast.LENGTH_LONG).show()
                        }
                }
                .show().also { dialog ->
                    val dark = Color.luminance(panel()) < 0.5f
                    dialog.window?.setBackgroundDrawable(MaterialGlassSurface.drawable(dp, dark, red(), 22, 0.90f))
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(red())
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(white())
                }
            return
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(item.url)).apply {
            setPackage(packageName)
            putExtra(Intent.EXTRA_TITLE, title)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            activity.startActivity(intent)
            onDownloadAccepted()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, translate("تعذر فتح تطبيق التنزيل"), Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(activity, translate("تعذر فتح تطبيق التنزيل"), Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmDownload(item: DownloadItem, gameName: String, sourcePostUrl: String) {
        val downloadTitle = item.label.ifBlank { gameName }
        val host = android.net.Uri.parse(item.url).host.orEmpty()
        AlertDialog.Builder(activity)
            .setTitle(translate("تأكيد التنزيل"))
            .setMessage(
                translate("هل تريد بدء تنزيل هذا الملف؟") + "\n\n" +
                    translate("الملف") + ": " + downloadTitle + "\n" +
                    translate("المصدر") + ": " + host
            )
            .setNegativeButton(translate("إلغاء"), null)
            .setPositiveButton(translate("بدء التنزيل")) { _, _ ->
                enqueueDownload(item.url, downloadTitle, sourcePostUrl)
            }
            .show().also { dialog ->
                val dark = Color.luminance(panel()) < 0.5f
                dialog.window?.apply {
                    setBackgroundDrawable(
                        MaterialGlassSurface.drawable(dp, dark, red(), 22, 0.90f)
                    )
                    addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    if (android.os.Build.VERSION.SDK_INT >= 31) {
                        addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        setBackgroundBlurRadius(dp(28))
                    }
                    attributes = attributes.apply { dimAmount = 0.48f }
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(red())
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(white())
            }
    }
}
