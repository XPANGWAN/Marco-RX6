package com.marcorx6.library.ui

import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.app.ProgressDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import com.marcorx6.library.BuildConfig
import com.marcorx6.library.security.NativeSecurityConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks the official MARCO RX6 website for stable app updates and downloads
 * the matching APK directly through Android DownloadManager.
 */
internal class AppUpdateChecker(
    private val activity: Activity,
    private val translate: (String) -> String
) {
    private val checkLock = Any()
    @Volatile private var checkInProgress = false
    @Volatile private var pendingDialogRequested = false
    private val pendingCallbacks = mutableListOf<(Boolean) -> Unit>()
    private var updateDialog: Dialog? = null

    private fun isActivityResumed(): Boolean =
        activity is androidx.lifecycle.LifecycleOwner &&
            activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)

    /** Check cached mandatory state without showing it; startup controls when it appears. */
    fun hasCachedRequiredUpdate(): Boolean {
        val preferences = activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
        if (!preferences.getBoolean(REQUIRED_UPDATE_MANDATORY, false)) return false
        val minimumCode = preferences.getInt(REQUIRED_UPDATE_MIN_VERSION_CODE, 0)
        if (minimumCode > 0) return BuildConfig.VERSION_CODE < minimumCode
        val version = preferences.getString(REQUIRED_UPDATE_VERSION, null)?.trim().orEmpty()
        return version.isNotBlank() && compareVersions(version, BuildConfig.VERSION_NAME) > 0
    }

    /** Reopen a previously confirmed mandatory update before the library UI is created. */
    fun showCachedRequiredUpdateIfPresent(): Boolean {
        if (!hasCachedRequiredUpdate()) return false
        val preferences = activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
        val version = preferences.getString(REQUIRED_UPDATE_VERSION, null)?.trim().orEmpty()
        val notes = preferences.getString(REQUIRED_UPDATE_NOTES, "").orEmpty()
        if (isActivityResumed()) showFullScreenUpdate(version, preferredVariant(), notes)
        return true
    }

    fun checkAutomatically(
        force: Boolean = false,
        showDialog: Boolean = true,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        val preferences = activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
        synchronized(checkLock) {
            // Do not drop a foreground request while the startup request is still
            // running with showDialog=false. Queue the prompt and callbacks.
            if (checkInProgress) {
                if (showDialog) pendingDialogRequested = true
                onComplete?.let { pendingCallbacks.add(it) }
                return
            }

            val lastCheck = preferences.getLong(LAST_CHECK_KEY, 0L)
            if (!force && System.currentTimeMillis() - lastCheck < CHECK_INTERVAL_MS) {
                val hasUpdate = hasCachedRequiredUpdate()
                if (hasUpdate && showDialog) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed && isActivityResumed()) {
                            showCachedRequiredUpdateIfPresent()
                        }
                    }
                }
                onComplete?.let { callback ->
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) callback(hasUpdate)
                    }
                }
                return
            }
            checkInProgress = true
            if (showDialog) pendingDialogRequested = true
        }

        Thread({
            var connection: HttpURLConnection? = null
            var shouldShowDialog = false
            var callbacks: List<(Boolean) -> Unit> = emptyList()
            try {
                val updateApiUrl = NativeSecurityConfig.updateApiUrl() ?: return@Thread
                connection = (URL("$updateApiUrl?_=${System.currentTimeMillis()}").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 12000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "MARCO-RX6-Android")
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("Pragma", "no-cache")
                }
                if (connection.responseCode !in 200..299) return@Thread

                val update = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val latestVersion = update.optString("versionName").trim()
                    .removePrefix("v").removePrefix("V")
                if (latestVersion.isBlank()) return@Thread

                val officialDownloadPage = NativeSecurityConfig.officialDownloadPage() ?: return@Thread
                val officialDownloadPrefix = NativeSecurityConfig.officialDownloadPrefix() ?: return@Thread
                val downloadPage = update.optString("downloadPageUrl").ifBlank { officialDownloadPage }
                if (!downloadPage.startsWith(officialDownloadPrefix)) return@Thread

                val downloadMap = update.optJSONObject("downloads")
                if (downloadMap != null) {
                    val editor = preferences.edit()
                    listOf("arm64", "arm32", "universal").forEach { abi ->
                        val candidate = downloadMap.optString(abi).trim()
                        if (AppUpdatePolicy.isSupportedReleaseAssetUrl(candidate)) {
                            editor.putString(DOWNLOAD_URL_PREFIX + abi, candidate)
                        } else {
                            editor.remove(DOWNLOAD_URL_PREFIX + abi)
                        }
                    }
                    editor.apply()
                }

                val mandatory = update.optBoolean("mandatory", false)
                val minimumVersionCode = if (update.has("minimumVersionCode") && !update.isNull("minimumVersionCode")) {
                    update.optInt("minimumVersionCode").takeIf { it > 0 }
                } else null
                val requiresUpdate = AppUpdatePolicy.requiresMandatoryUpdate(
                    currentVersionName = BuildConfig.VERSION_NAME,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    latestVersionName = latestVersion,
                    mandatory = mandatory,
                    minimumVersionCode = minimumVersionCode
                )
                preferences.edit().putLong(LAST_CHECK_KEY, System.currentTimeMillis()).apply()
                if (requiresUpdate) {
                    val notes = update.optString("releaseNotes").trim().take(MAX_NOTES_LENGTH)
                    preferences.edit()
                        .putString(REQUIRED_UPDATE_VERSION, latestVersion)
                        .putString(REQUIRED_UPDATE_NOTES, notes)
                        .putBoolean(REQUIRED_UPDATE_MANDATORY, true)
                        .putInt(REQUIRED_UPDATE_MIN_VERSION_CODE, minimumVersionCode ?: 0)
                        .apply()
                } else {
                    preferences.edit()
                        .remove(REQUIRED_UPDATE_VERSION)
                        .remove(REQUIRED_UPDATE_NOTES)
                        .remove(REQUIRED_UPDATE_MANDATORY)
                        .remove(REQUIRED_UPDATE_MIN_VERSION_CODE)
                        .apply()
                }
            } catch (error: Exception) {
                android.util.Log.w("MarcoAppUpdate", "Automatic update check failed; cached mandatory state is retained", error)
            } finally {
                connection?.disconnect()
                synchronized(checkLock) {
                    checkInProgress = false
                    shouldShowDialog = pendingDialogRequested
                    pendingDialogRequested = false
                    callbacks = pendingCallbacks.toList()
                    pendingCallbacks.clear()
                }
                val hasUpdate = hasCachedRequiredUpdate()
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        // Persisted mandatory state is authoritative. If backgrounded,
                        // onResume presents it before the user continues using the app.
                        if (hasUpdate && shouldShowDialog && isActivityResumed()) {
                            showCachedRequiredUpdateIfPresent()
                        }
                        callbacks.forEach { callback -> runCatching { callback(hasUpdate) } }
                        onComplete?.let { callback -> runCatching { callback(hasUpdate) } }
                    }
                }
            }
        }, "marco-update-check").start()
    }

    /**
     * Full-screen update experience. DownloadManager and the existing install
     * hand-off remain unchanged; this only replaces the old compact alert.
     */
    private fun showFullScreenUpdate(version: String, variant: String, notes: String) {
        if (updateDialog?.isShowing == true || !isActivityResumed()) return
        val preferences = activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
        val appearance = AppearancePreferencesStore.appearance(activity)
        val dark = AppearancePreferencesStore.isDarkMode(appearance)
        val accent = AccentPalette.color(appearance.getString(AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID) ?: AccentPalette.DEFAULT_ID)
        val accentText = AccentPalette.readableAccentText(
            appearance.getString(AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID) ?: AccentPalette.DEFAULT_ID,
            dark
        )
        val screenBackground = if (dark) android.graphics.Color.rgb(9, 11, 15) else android.graphics.Color.rgb(246, 248, 251)
        val surface = if (dark) android.graphics.Color.rgb(22, 25, 31) else android.graphics.Color.WHITE
        val foreground = if (dark) android.graphics.Color.rgb(239, 242, 247) else android.graphics.Color.rgb(27, 31, 38)
        val muted = if (dark) android.graphics.Color.rgb(165, 173, 185) else android.graphics.Color.rgb(103, 111, 123)
        val stroke = if (dark) android.graphics.Color.rgb(57, 63, 73) else android.graphics.Color.rgb(222, 226, 233)
        val dialog = Dialog(activity)
        val root = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(22))
            background = MaterialGlassSurface.drawable(::dp, dark, accent, 0, 0.98f)
            layoutDirection = if ((preferences.getString("language", "ar") ?: "ar") == "ar")
                android.view.View.LAYOUT_DIRECTION_RTL else android.view.View.LAYOUT_DIRECTION_LTR
        }
        val scroll = android.widget.ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            addView(root, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        fun label(value: String, size: Float, color: Int, bold: Boolean = false): android.widget.TextView =
            android.widget.TextView(activity).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                includeFontPadding = true
            }
        fun panel(): android.widget.LinearLayout = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = MaterialGlassSurface.drawable(::dp, dark, accent, 18, 0.82f)
        }
        root.addView(label("MARCO RX6", 13f, accentText, true), android.widget.LinearLayout.LayoutParams(-1, -2))
        val heading = label(translate("يتوفر تحديث جديد"), 27f, foreground, true).apply {
            setPadding(0, dp(16), 0, dp(8))
        }
        root.addView(heading)
        root.addView(label(translate("يجب تثبيت هذا التحديث للمتابعة. اختر طريقة التحديث:"), 14f, muted), android.widget.LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(22) })

        val versions = panel()
        val currentRow = android.widget.LinearLayout(activity).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        currentRow.addView(label(translate("الإصدار الحالي"), 14f, muted), android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        currentRow.addView(label(BuildConfig.VERSION_NAME, 16f, foreground, true))
        versions.addView(currentRow)
        val separator = android.view.View(activity).apply { setBackgroundColor(stroke) }
        versions.addView(separator, android.widget.LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(13); bottomMargin = dp(13) })
        val newRow = android.widget.LinearLayout(activity).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        newRow.addView(label(translate("الإصدار الجديد"), 14f, muted), android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        newRow.addView(label(version, 19f, accentText, true))
        versions.addView(newRow)
        val variantText = label("${translate("نسخة الجهاز")}: ${variantLabel(variant)}", 13f, muted).apply { setPadding(0, dp(12), 0, 0) }
        versions.addView(variantText)
        root.addView(versions, android.widget.LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        if (notes.isNotBlank()) {
            val notesPanel = panel()
            notesPanel.addView(label(translate("التغييرات"), 16f, foreground, true))
            notesPanel.addView(label(notes, 14f, muted).apply { setPadding(0, dp(10), 0, 0); setLineSpacing(dp(3).toFloat(), 1f) })
            root.addView(notesPanel, android.widget.LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
        }
        val spacer = android.view.View(activity).apply { minimumHeight = dp(8) }
        root.addView(spacer, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
        fun actionButton(text: String, filled: Boolean, click: () -> Unit): android.widget.TextView =
            android.widget.TextView(activity).apply {
                this.text = text
                textSize = 15f
                typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                gravity = android.view.Gravity.CENTER
                setTextColor(if (filled) AccentPalette.foregroundForColor(accent) else foreground)
                background = if (filled) android.graphics.drawable.GradientDrawable().apply {
                    setColor(accent)
                    cornerRadius = dp(15).toFloat()
                } else MaterialGlassSurface.drawable(::dp, dark, accent, 15, 0.76f)
                isClickable = true
                isFocusable = true
                setPadding(dp(16), dp(15), dp(16), dp(15))
                setOnClickListener { click() }
            }
        root.addView(actionButton(translate("تحميل من داخل التطبيق"), true) {
            startApkDownload(variant, version)
        }, android.widget.LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        root.addView(actionButton(translate("تحميل من الموقع"), false) {
            val officialPage = NativeSecurityConfig.officialDownloadPage()
            if (officialPage.isNullOrBlank()) {
                Toast.makeText(activity, translate("تعذر فتح موقع التحديث"), Toast.LENGTH_LONG).show()
            } else runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(officialPage)))
            }.onFailure {
                Toast.makeText(activity, translate("تعذر فتح موقع التحديث"), Toast.LENGTH_LONG).show()
            }
        }, android.widget.LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })

        dialog.setContentView(scroll)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(screenBackground))
        dialog.setOnDismissListener { if (updateDialog === dialog) updateDialog = null }
        try {
            dialog.show()
        } catch (error: Exception) {
            android.util.Log.w("MarcoAppUpdate", "Could not display mandatory update dialog; it will be retried on foreground", error)
            return
        }
        updateDialog = dialog
        dialog.window?.setLayout(-1, -1)
        dialog.window?.statusBarColor = screenBackground
        dialog.window?.navigationBarColor = screenBackground
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            dialog.window?.decorView?.systemUiVisibility = if (dark) 0 else android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    private fun startApkDownload(variant: String, version: String) {
        runCatching {
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val preferences = activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
            val directUrl = preferences.getString(DOWNLOAD_URL_PREFIX + variant, null)
                ?.takeIf { AppUpdatePolicy.isSupportedReleaseAssetUrl(it) }
            val officialDownloadPrefix = NativeSecurityConfig.officialDownloadPrefix()
                ?: throw IllegalStateException("Native update configuration is unavailable")
            val downloadUrl = directUrl ?: "${officialDownloadPrefix}download/$variant"
            // Unique names let users retry after a partial or previously completed download.
            val safeVersion = version.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val fileName = "MARCO-RX6-$safeVersion-${System.currentTimeMillis()}.apk"
            val request = DownloadManager.Request(Uri.parse(downloadUrl))
                .setTitle("MARCO RX6 $version")
                .setDescription(translate("جارٍ تنزيل تحديث التطبيق"))
                .setMimeType(APK_MIME)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, fileName)
            val id = manager.enqueue(request)
            activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
                .edit().putLong(PENDING_DOWNLOAD_ID, id).apply()
            monitorDownload(manager, id, version)
        }.onFailure {
            Toast.makeText(activity, translate("تعذر بدء تنزيل التحديث"), Toast.LENGTH_LONG).show()
        }
    }

    private fun monitorDownload(manager: DownloadManager, id: Long, version: String) {
        val progress = ProgressDialog(activity).apply {
            setTitle(translate("تنزيل تحديث MARCO RX6"))
            setMessage(translate("جارٍ الاتصال بخادم التنزيل..."))
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            progress = 0
            setCancelable(false)
            // A mandatory update download cannot be cancelled from this dialog.
            show()
        }
        val handler = Handler(Looper.getMainLooper())
        val startedAt = System.currentTimeMillis()
        lateinit var poll: Runnable
        poll = Runnable {
            if (activity.isFinishing || activity.isDestroyed) {
                handler.removeCallbacks(poll)
                return@Runnable
            }
            val query = DownloadManager.Query().setFilterById(id)
            val cursor = manager.query(query)
            if (cursor == null || !cursor.moveToFirst()) {
                cursor?.close()
                progress.dismiss()
                Toast.makeText(activity, translate("تعذر العثور على ملف التحديث"), Toast.LENGTH_LONG).show()
                return@Runnable
            }
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            cursor.close()

            val elapsed = System.currentTimeMillis() - startedAt
            if (elapsed > DOWNLOAD_TIMEOUT_MS) {
                manager.remove(id)
                progress.dismiss()
                activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
                    .edit().remove(PENDING_DOWNLOAD_ID).apply()
                Toast.makeText(activity, translate("انتهت مهلة التنزيل. افتح صفحة الموقع وحاول مجدداً."), Toast.LENGTH_LONG).show()
                NativeSecurityConfig.officialDownloadPage()?.let { page ->
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
                }
                return@Runnable
            }

            if (total > 0L) {
                val percent = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                progress.progress = percent
                progress.setMessage("$percent%  •  ${formatBytes(downloaded)} / ${formatBytes(total)}")
            } else {
                progress.setMessage("${translate("جارٍ الاتصال بخادم التنزيل")}  •  ${formatBytes(downloaded)}")
            }

            if (status == DownloadManager.STATUS_PAUSED) {
                val pauseText = when (reason) {
                    DownloadManager.PAUSED_WAITING_FOR_NETWORK -> translate("بانتظار اتصال الإنترنت")
                    DownloadManager.PAUSED_WAITING_TO_RETRY -> translate("إعادة محاولة الاتصال بالخادم")
                    DownloadManager.PAUSED_QUEUED_FOR_WIFI -> translate("التنزيل ينتظر شبكة Wi-Fi")
                    DownloadManager.PAUSED_UNKNOWN -> translate("التنزيل متوقف مؤقتاً")
                    else -> "${translate("التنزيل متوقف مؤقتاً")} ($reason)"
                }
                progress.setMessage(pauseText)
            }

            when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    progress.progress = 100
                    progress.dismiss()
                    activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
                        .edit().remove(PENDING_DOWNLOAD_ID).apply()
                    val uri = manager.getUriForDownloadedFile(id)
                    if (uri == null) {
                        Toast.makeText(activity, translate("اكتمل التنزيل لكن تعذر فتح ملف APK"), Toast.LENGTH_LONG).show()
                    } else {
                        activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
                            .edit().putString(PENDING_INSTALL_URI, uri.toString())
                            .putBoolean(INSTALL_PERMISSION_PROMPTED, false).apply()
                        installPendingUpdate(activity, translate)
                    }
                }
                DownloadManager.STATUS_FAILED -> {
                    progress.dismiss()
                    activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
                        .edit().remove(PENDING_DOWNLOAD_ID).apply()
                    val failure = when (reason) {
                        DownloadManager.ERROR_CANNOT_RESUME -> translate("تعذر استئناف التنزيل")
                        DownloadManager.ERROR_DEVICE_NOT_FOUND -> translate("مساحة التخزين غير متاحة")
                        DownloadManager.ERROR_FILE_ALREADY_EXISTS -> translate("ملف التحديث موجود مسبقاً")
                        DownloadManager.ERROR_FILE_ERROR -> translate("خطأ في حفظ ملف التحديث")
                        DownloadManager.ERROR_HTTP_DATA_ERROR -> translate("حدث خطأ أثناء نقل ملف APK")
                        DownloadManager.ERROR_INSUFFICIENT_SPACE -> translate("مساحة التخزين غير كافية")
                        DownloadManager.ERROR_TOO_MANY_REDIRECTS -> translate("تعذر إكمال التحويل إلى خادم APK")
                        DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> translate("خادم التنزيل أعاد استجابة غير مدعومة")
                        DownloadManager.ERROR_UNKNOWN -> translate("خطأ غير معروف في التنزيل")
                        else -> "${translate("فشل تنزيل التحديث")} ($reason)"
                    }
                    Toast.makeText(activity, failure, Toast.LENGTH_LONG).show()
                    NativeSecurityConfig.officialDownloadPage()?.let { page ->
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
                }
                }
                else -> handler.postDelayed(poll, POLL_INTERVAL_MS)
            }
        }
        handler.post(poll)
    }

    private fun preferredVariant(): String {
        val abis = Build.SUPPORTED_ABIS.map { it.lowercase() }
        return when {
            abis.any { it == "arm64-v8a" } -> "arm64"
            abis.any { it == "armeabi-v7a" || it == "armeabi" } -> "arm32"
            else -> "universal"
        }
    }

    private fun variantLabel(variant: String): String = when (variant) {
        "arm64" -> "ARM64"
        "arm32" -> "ARM32"
        else -> "Universal"
    }

    private fun formatBytes(value: Long): String {
        if (value < 1024L) return "$value B"
        val kb = value / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.ROOT, "%.1f KB", kb)
        return String.format(java.util.Locale.ROOT, "%.1f MB", kb / 1024.0)
    }

    private fun compareVersions(first: String, second: String): Int {
        val a = Regex("""\d+""").findAll(first).mapNotNull { it.value.toIntOrNull() }.toList()
        val b = Regex("""\d+""").findAll(second).mapNotNull { it.value.toIntOrNull() }.toList()
        if (a.isEmpty() || b.isEmpty()) return 0
        for (index in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(index) { 0 }
            val right = b.getOrElse(index) { 0 }
            if (left != right) return left.compareTo(right)
        }
        return 0
    }

    companion object {
        private const val PREFERENCES = "app_settings"
        private const val LAST_CHECK_KEY = "last_automatic_update_check"
        private const val REQUIRED_UPDATE_VERSION = "mandatory_update_version"
        private const val REQUIRED_UPDATE_NOTES = "mandatory_update_notes"
        private const val REQUIRED_UPDATE_MANDATORY = "mandatory_update_enabled"
        private const val REQUIRED_UPDATE_MIN_VERSION_CODE = "mandatory_update_min_version_code"
        private const val PENDING_DOWNLOAD_ID = "pending_app_update_download_id"
        private const val DOWNLOAD_URL_PREFIX = "app_update_download_url_"
        private const val PENDING_INSTALL_URI = "pending_app_update_install_uri"
        private const val INSTALL_PERMISSION_PROMPTED = "app_update_install_permission_prompted"
        private const val CHECK_INTERVAL_MS = 30L * 1000L
        private const val POLL_INTERVAL_MS = 1000L
        private const val DOWNLOAD_TIMEOUT_MS = 30L * 60L * 1000L
        private const val MAX_NOTES_LENGTH = 2400
        private const val APK_MIME = "application/vnd.android.package-archive"

        /** Called when the app returns to foreground after an update download. */
        fun resumePendingUpdate(activity: Activity) {
            val preferences = activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
            val id = preferences.getLong(PENDING_DOWNLOAD_ID, -1L)
            if (id <= 0L) {
                installPendingUpdate(activity) { it }
                return
            }
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val cursor = manager.query(DownloadManager.Query().setFilterById(id)) ?: return
            cursor.use {
                if (!it.moveToFirst()) return
                when (it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        manager.getUriForDownloadedFile(id)?.let { uri ->
                            preferences.edit().remove(PENDING_DOWNLOAD_ID)
                                .putString(PENDING_INSTALL_URI, uri.toString()).apply()
                            installPendingUpdate(activity) { it }
                        }
                    }
                    DownloadManager.STATUS_FAILED -> preferences.edit().remove(PENDING_DOWNLOAD_ID).apply()
                }
            }
        }

        fun installPendingUpdate(activity: Activity, translate: (String) -> String = { it }) {
            val preferences = activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE)
            val uriText = preferences.getString(PENDING_INSTALL_URI, null) ?: return
            if (activity is androidx.lifecycle.LifecycleOwner &&
                !activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            ) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !activity.packageManager.canRequestPackageInstalls()
            ) {
                if (preferences.getBoolean(INSTALL_PERMISSION_PROMPTED, false)) {
                    Toast.makeText(activity, translate("اسمح بتثبيت التطبيقات من هذا المصدر لإكمال التحديث"), Toast.LENGTH_LONG).show()
                    return
                }
                preferences.edit().putBoolean(INSTALL_PERMISSION_PROMPTED, true).apply()
                runCatching {
                    activity.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}"))
                    )
                }.onFailure {
                    preferences.edit().putBoolean(INSTALL_PERMISSION_PROMPTED, false).apply()
                    Toast.makeText(activity, translate("تعذر فتح إعدادات تثبيت التطبيقات"), Toast.LENGTH_LONG).show()
                }
                return
            }
            val uri = Uri.parse(uriText)
            runCatching {
                activity.startActivity(
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, APK_MIME)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                )
                preferences.edit().remove(PENDING_INSTALL_URI)
                    .putBoolean(INSTALL_PERMISSION_PROMPTED, false).apply()
            }.onFailure {
                Toast.makeText(activity, translate("تعذر فتح مثبت تحديث Android"), Toast.LENGTH_LONG).show()
            }
        }
    }
}
