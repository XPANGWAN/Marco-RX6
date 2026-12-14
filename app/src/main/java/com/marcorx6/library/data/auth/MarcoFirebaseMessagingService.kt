package com.marcorx6.library.data.auth

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import com.marcorx6.library.ui.LanguageTranslator
import com.marcorx6.library.ui.activity.MainActivity
import com.marcorx6.library.R
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/** Receives FCM data messages and displays them as Android notifications. */
class MarcoFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        android.util.Log.i("MarcoFCM", "FCM token rotated; synchronizing installation registration")
        FirebasePushTokenRepository(this).saveToken(token)
    }

    override fun onDeletedMessages() {
        super.onDeletedMessages()
        android.util.Log.w("MarcoFCM", "FCM reported deleted pending messages; next inbox sync will recover notification history")
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val receivedAt = System.currentTimeMillis()
        val data = message.data
        val fcmTransportLagMs = message.sentTime.takeIf { it > 0L }
            ?.let { (receivedAt - it).coerceAtLeast(0L) }
        android.util.Log.i(
            "MarcoFCM",
            "Push received: messageId=${message.messageId.orEmpty()} type=${data["type"].orEmpty()} " +
                "fcmTransportLagMs=${fcmTransportLagMs ?: -1L} keys=${data.keys.sorted()}"
        )
        val rawNotificationKey = data["notificationId"]?.takeIf { it.isNotBlank() }
            ?: message.messageId?.takeIf { it.isNotBlank() }
            ?: "${data["type"].orEmpty()}:${data["title"].orEmpty()}:${data["body"].orEmpty()}"
        // A release can reach the same installation through more than one
        // registered FCM token or a retried server delivery. Collapse every
        // app-update push for the same version into one durable local key.
        val notificationKey = when (data["type"]) {
            "app_update" -> {
                val version = data["version"]?.takeIf { it.isNotBlank() }
                if (version != null) "app_update:$version" else rawNotificationKey
            }
            "link_update" -> {
                val updateId = data["linkUpdateId"]?.takeIf { it.isNotBlank() }
                if (updateId != null) "link_update:$updateId" else rawNotificationKey
            }
            "blog_game", "game" -> {
                // One physical phone can temporarily be registered under more than
                // one Firebase user. Those user-scoped documents can describe the
                // same Blogger post, so dedupe game pushes by the post identity,
                // not by each user's different Firestore notification document ID.
                val postUrl = data["postUrl"]?.trim()?.trimEnd('/')?.lowercase().orEmpty()
                val gameName = data["gameName"]?.trim()?.replace(Regex("\\s+"), " ")?.lowercase().orEmpty()
                val platform = data["platform"]?.trim()?.lowercase().orEmpty()
                when {
                    postUrl.isNotBlank() -> "game:$postUrl"
                    gameName.isNotBlank() -> "game:$platform:$gameName"
                    else -> rawNotificationKey
                }
            }
            else -> rawNotificationKey
        }
        val title = data["title"]?.take(80)
            ?: message.notification?.title?.take(80)
            ?: "MARCO"
        val body = data["body"]?.take(180)
            ?: message.notification?.body?.take(180)
            ?: return
        val language = getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .getString("language", "ar") ?: "ar"
        val localizedTitle = LanguageTranslator.translate(title, language)
        val localizedBody = LanguageTranslator.translate(body, language)
        // Keep platform names in English as requested; do not run them through translation.
        val displayTitle = if (data["type"] == "blog_game") {
            data["platform"]?.take(40)?.takeIf { it.isNotBlank() } ?: localizedTitle
        } else localizedTitle

        val channelId = "marco_social_updates"
        ensureChannel(channelId)
        // App-update notifications open the official download page directly.
        // Other notification types continue to open MARCO as before.
        val isAppUpdate = data["type"] == "app_update"
        val isLinkUpdate = data["type"] == "link_update"
        val postUrl = data["postUrl"].orEmpty()
        val notificationIntent = if (isAppUpdate) {
            Intent(Intent.ACTION_VIEW, Uri.parse(OFFICIAL_DOWNLOAD_URL)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        } else if (isLinkUpdate && postUrl.startsWith("https://", ignoreCase = true)) {
            Intent(Intent.ACTION_VIEW, Uri.parse(postUrl)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        } else {
            Intent(this, MainActivity::class.java).apply {
                action = "com.marcorx6.library.OPEN_PUSH_NOTIFICATION"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                data.forEach { (key, value) -> putExtra("push_$key", value) }
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
            notificationIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_notification_marco)
            .setContentTitle(displayTitle)
            .setContentText(localizedBody)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        // Post the text notification immediately. Image downloads are best-effort
        // decoration and must never delay the visible push while Android is
        // granting this background service only a short execution window.
        builder.setStyle(NotificationCompat.BigTextStyle().bigText(localizedBody))
        val notification = builder.build()
        // Android 13+ can revoke notification permission at runtime.
        // Do not attempt to post when permission is unavailable.
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            android.util.Log.w("MarcoFCM", "Push received but not displayed: POST_NOTIFICATIONS permission is denied")
            return
        }

        notifyOnce(notificationKey, notification)
        android.util.Log.i(
            "MarcoFCM",
            "Push notification posted immediately: type=${data["type"].orEmpty()} " +
                "displayLatencyMs=${System.currentTimeMillis() - receivedAt}"
        )

        // Enhance the already-visible notification with the game cover only
        // after the text has been posted. A slow image host can no longer prevent
        // users from seeing the actual notification.
        val imageUrl = data["imageUrl"].orEmpty()
        val cover = downloadNotificationImage(preferOriginalNotificationImage(imageUrl))
        if (cover != null) {
            builder.setLargeIcon(cover)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(cover)
                    .bigLargeIcon(null as Bitmap?)
                    .setSummaryText(localizedBody)
            )
            val stableId = (notificationKey.hashCode() and Int.MAX_VALUE).let { if (it == 0) 1 else it }
            try {
                NotificationManagerCompat.from(this).notify(stableId, builder.build())
                android.util.Log.i("MarcoFCM", "Push cover attached after notification was posted")
            } catch (_: SecurityException) {
                android.util.Log.w("MarcoFCM", "Unable to update push with cover: notification permission changed")
            }
        }
    }

    /**
     * FCM may retry a message when delivery acknowledgement or the server status
     * update is delayed. A stable ID updates the same Android notification, while
     * this bounded local ledger prevents a dismissed notification from reappearing.
     */
    private fun notifyOnce(key: String, notification: android.app.Notification) {
        synchronized(notificationLock) {
            val preferences = getSharedPreferences("marco_push_dedupe", Context.MODE_PRIVATE)
            val delivered = preferences.getStringSet("delivered_ids", emptySet()).orEmpty()
            if (key in delivered) {
                android.util.Log.i("MarcoFCM", "Duplicate push ignored")
                return
            }
            try {
                val stableId = (key.hashCode() and Int.MAX_VALUE).let { if (it == 0) 1 else it }
                NotificationManagerCompat.from(this).notify(stableId, notification)
                val updated = LinkedHashSet(delivered)
                updated.add(key)
                while (updated.size > 300) updated.remove(updated.first())
                preferences.edit().putStringSet("delivered_ids", updated).apply()
            } catch (_: SecurityException) {
                // Permission may be revoked between the check and notify call.
            }
        }
    }

    private val notificationLock = Any()

    /** Upgrade Blogger/Googleusercontent thumbnail URLs to the original upload when available. */
    private fun preferOriginalNotificationImage(imageUrl: String): String {
        return try {
            val uri = Uri.parse(imageUrl)
            val host = uri.host.orEmpty().lowercase()
            if (!host.endsWith("googleusercontent.com")) return imageUrl
            val originalPath = uri.path.orEmpty()
                .replace(Regex("/(?:s\\d+(?:-[a-z0-9-]+)?|w\\d+-h\\d+(?:-[a-z0-9-]+)?)/", RegexOption.IGNORE_CASE), "/s0/")
                .replace(Regex("/s\\d+(?:-[a-z0-9-]+)?$", RegexOption.IGNORE_CASE), "/s0")
            uri.buildUpon().path(originalPath).clearQuery().fragment(null).build().toString()
        } catch (_: Exception) {
            imageUrl
        }
    }

    private fun downloadNotificationImage(imageUrl: String): Bitmap? {
        if (!imageUrl.startsWith("https://", ignoreCase = true)) {
            android.util.Log.w("MarcoFCM", "Big-picture skipped: image URL is not HTTPS")
            return null
        }
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("Accept", "image/jpeg,image/png,image/webp,image/*;q=0.8")
                setRequestProperty("User-Agent", "MARCO-Android-Notification/1.0")
            }
            connection.connect()
            if (!connection.url.protocol.equals("https", ignoreCase = true)) {
                android.util.Log.w("MarcoFCM", "Big-picture download rejected: redirect left HTTPS")
                return null
            }
            val status = connection.responseCode
            val contentType = connection.contentType.orEmpty().substringBefore(";").trim().lowercase()
            if (status !in 200..299 || !contentType.startsWith("image/")) {
                android.util.Log.w("MarcoFCM", "Big-picture download rejected: http=$status contentType=$contentType")
                return null
            }
            val length = connection.contentLengthLong
            if (length > MAX_NOTIFICATION_IMAGE_BYTES) {
                android.util.Log.w("MarcoFCM", "Big-picture skipped: image exceeds size limit")
                return null
            }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_NOTIFICATION_IMAGE_BYTES) {
                        android.util.Log.w("MarcoFCM", "Big-picture skipped: streamed image exceeds size limit")
                        return null
                    }
                    output.write(buffer, 0, count)
                }
            }
            val bytes = output.toByteArray()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                android.util.Log.w("MarcoFCM", "Big-picture response is not a decodable bitmap")
                return null
            }
            var sample = 1
            while (bounds.outWidth / sample > 4096 || bounds.outHeight / sample > 4096) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
            android.util.Log.i("MarcoFCM", "Big-picture loaded: " + bounds.outWidth + "x" + bounds.outHeight + ", bytes=" + bytes.size)
            bitmap
        } catch (error: Exception) {
            android.util.Log.w("MarcoFCM", "Big-picture download failed: " + error.javaClass.simpleName)
            null
        } finally {
            connection?.disconnect()
        }
    }

    private companion object {
        const val MAX_NOTIFICATION_IMAGE_BYTES = 12L * 1024L * 1024L
        const val OFFICIAL_DOWNLOAD_URL = "https://marcorx6app.dpdns.org/#download"
    }

    private fun ensureChannel(channelId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                LanguageTranslator.translate(
                    "إشعارات MARCO",
                    getSharedPreferences("app_settings", Context.MODE_PRIVATE).getString("language", "ar") ?: "ar"
                ),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = LanguageTranslator.translate(
                    "رسائل ومتابعون وتحديثات الألعاب",
                    getSharedPreferences("app_settings", Context.MODE_PRIVATE).getString("language", "ar") ?: "ar"
                )
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
