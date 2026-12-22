package com.marcorx6.library.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.work.WorkManager
import com.marcorx6.library.data.auth.FirebasePushTokenRepository
import com.marcorx6.library.ui.LanguageTranslator

/**
 * Stores the opt-in preference and syncs it to the Cloudflare push service.
 * Runtime permission prompts and settings UI remain in MainActivity.
 */
internal class BlogNotificationScheduler(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val workManager = WorkManager.getInstance(appContext)

    init {
        // Remove any periodic Blogger poll left by an older app installation.
        workManager.cancelUniqueWork(BlogNotificationWorker.WORK_NAME)
    }

    fun isEnabled(): Boolean = preferences.getBoolean(KEY_ENABLED, true)

    fun isAppUpdateEnabled(): Boolean = preferences.getBoolean(KEY_APP_UPDATE_ENABLED, true)

    fun setEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ENABLED, enabled).apply()
        FirebasePushTokenRepository(appContext).syncCurrentToken()
    }

    fun setAppUpdateEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_APP_UPDATE_ENABLED, enabled).apply()
        FirebasePushTokenRepository(appContext).syncCurrentToken()
    }

    fun createNotificationChannel() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val language = appContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getString("language", "ar") ?: "ar"
            val localize: (String) -> String = { LanguageTranslator.translate(it, language) }
            val channel = NotificationChannel(
                BlogNotificationWorker.CHANNEL_ID,
                localize("منشورات MARCO الجديدة"),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = localize("تنبيهات عند نشر منشور جديد في مدونة MARCO")
            }
            appContext.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    // Cloudflare polls Blogger and delivers FCM; cancel the legacy on-device poller.
    fun schedule() {
        workManager.cancelUniqueWork(BlogNotificationWorker.WORK_NAME)
        FirebasePushTokenRepository(appContext).syncCurrentToken()
    }

    fun cancel() {
        workManager.cancelUniqueWork(BlogNotificationWorker.WORK_NAME)
        FirebasePushTokenRepository(appContext).syncCurrentToken()
    }

    private companion object {
        const val PREFERENCES_NAME = "notification_settings"
        const val KEY_ENABLED = "enabled"
        const val KEY_APP_UPDATE_ENABLED = "app_updates_enabled"
    }
}
