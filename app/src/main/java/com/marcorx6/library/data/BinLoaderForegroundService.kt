package com.marcorx6.library.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.net.wifi.WifiManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.marcorx6.library.R
import com.marcorx6.library.ui.LanguageTranslator
import com.marcorx6.library.ui.activity.MainActivity

/**
 * Owns a BinLoader session independently of the Activity lifecycle.
 * The callback socket and local package proxy remain alive while Android
 * keeps this foreground data-sync service running.
 */
internal class BinLoaderForegroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var sessionStarted = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (sessionStarted) return START_NOT_STICKY
        if (intent?.action != ACTION_START) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        startAsForeground(buildNotification(localize("جارٍ بدء جلسة BinLoader…"), ongoing = true))
        sessionStarted = true
        acquireTransferWakeLock()

        val sourceUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val fileName = intent.getStringExtra(EXTRA_FILE_NAME).orEmpty()
        val ps4Address = intent.getStringExtra(EXTRA_PS4_ADDRESS).orEmpty()
        val userAgent = intent.getStringExtra(EXTRA_USER_AGENT).orEmpty()
        val referrer = intent.getStringExtra(EXTRA_REFERRER).orEmpty()
        val cookie = intent.getStringExtra(EXTRA_COOKIE).orEmpty()
        val disposition = intent.getStringExtra(EXTRA_DISPOSITION).orEmpty()
        val mimeType = intent.getStringExtra(EXTRA_MIME_TYPE).orEmpty()
        BinLoaderTransferStore.begin(this, fileName, ps4Address)

        BinLoaderTransfer.send(
            applicationContext,
            sourceUrl,
            fileName,
            ps4Address,
            userAgent,
            referrer,
            cookie,
            sourceResolver = {
                DownloadRepository(applicationContext).resolveBinLoaderSource(
                    sourceUrl,
                    userAgent,
                    disposition,
                    mimeType,
                    referrer
                )
            },
            onStatus = { status ->
                BinLoaderTransferStore.updateStatus(applicationContext, status)
                updateNotification(status, ongoing = true)
            },
            onProgress = { transferred, total ->
                BinLoaderTransferStore.updateProgress(applicationContext, transferred, total)
            }
        ) { result ->
            val message = result.fold(
                onSuccess = { bytes ->
                    "أُرسلَت بيانات PKG ($bytes bytes). تحقق من إشعارات التنزيل على PS4."
                },
                onFailure = { error ->
                    "فشل BinLoader: ${error.message ?: "خطأ غير معروف"}"
                }
            )
            BinLoaderTransferStore.finish(applicationContext, result.isSuccess, message)
            updateNotification(message, ongoing = false)
            releaseTransferWakeLock()
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireTransferWakeLock() {
        val manager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = manager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "MARCO_RX6:BinLoaderTransfer"
        ).apply {
            setReferenceCounted(false)
            acquire(MAX_WAKE_LOCK_MILLIS)
        }
        // Keep the Wi-Fi radio active while the phone screen is off. This is
        // separate from the CPU wake lock and is released with the session.
        runCatching {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiLock = wifiManager.createWifiLock(
                WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                "MARCO_RX6:BinLoaderWifi"
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseTransferWakeLock() {
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
        runCatching {
            wakeLock?.takeIf { it.isHeld }?.release()
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                localize("نقل BinLoader"),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = localize("حالة إرسال ملفات PKG إلى PS4")
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String, ongoing: Boolean): Notification {
        val progress = Regex("""(\d{1,3})%""").find(message)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 100)
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download_mobile)
            .setContentTitle("MARCO RX6 · BinLoader")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pendingIntent)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress ?: 0, ongoing && progress == null)
            .setOngoing(ongoing)
            .build()
    }

    private fun localize(message: String): String {
        val language = getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .getString("language", "ar") ?: "ar"
        return LanguageTranslator.translate(message, language)
    }

    private fun updateNotification(message: String, ongoing: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(localize(message), ongoing))
    }

    override fun onDestroy() {
        val transfer = BinLoaderTransferStore.snapshot(this)
        if (transfer?.active == true) {
            BinLoaderTransferStore.finish(
                this,
                false,
                "انقطعت جلسة BinLoader قبل اكتمال النقل"
            )
        }
        releaseTransferWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val ACTION_START = "com.marcorx6.library.action.START_BINLOADER"
        private const val CHANNEL_ID = "marco_binloader_transfer"
        private const val NOTIFICATION_ID = 9090
        private const val MAX_WAKE_LOCK_MILLIS = 6L * 60L * 60L * 1000L

        private const val EXTRA_URL = "binloader.url"
        private const val EXTRA_FILE_NAME = "binloader.file_name"
        private const val EXTRA_PS4_ADDRESS = "binloader.ps4_address"
        private const val EXTRA_USER_AGENT = "binloader.user_agent"
        private const val EXTRA_REFERRER = "binloader.referrer"
        private const val EXTRA_COOKIE = "binloader.cookie"
        private const val EXTRA_DISPOSITION = "binloader.disposition"
        private const val EXTRA_MIME_TYPE = "binloader.mime_type"

        fun start(
            context: Context,
            sourceUrl: String,
            fileName: String,
            ps4Address: String,
            userAgent: String,
            referrer: String,
            cookie: String,
            contentDisposition: String,
            hintedMimeType: String
        ) {
            val intent = Intent(context, BinLoaderForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, sourceUrl)
                putExtra(EXTRA_FILE_NAME, fileName)
                putExtra(EXTRA_PS4_ADDRESS, ps4Address)
                putExtra(EXTRA_USER_AGENT, userAgent)
                putExtra(EXTRA_REFERRER, referrer)
                putExtra(EXTRA_COOKIE, cookie)
                putExtra(EXTRA_DISPOSITION, contentDisposition)
                putExtra(EXTRA_MIME_TYPE, hintedMimeType)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
