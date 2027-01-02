package com.marcorx6.library.data.auth

import com.google.firebase.auth.FirebaseAuth
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Hands a committed inbox notification to the authenticated Cloudflare dispatcher.
 * Firestore remains the source of truth; this request only asks the server to
 * deliver the exact document after its creating batch has committed.
 */
internal object FirebaseNotificationDispatchClient {
    fun dispatch(actorUid: String, recipientUid: String, notificationIds: List<String>) {
        if (actorUid.isBlank() || recipientUid.isBlank() || notificationIds.isEmpty()) return
        val user = FirebaseAuth.getInstance().currentUser ?: return
        if (user.uid != actorUid) {
            android.util.Log.w(TAG, "Notification dispatch skipped: authenticated actor mismatch")
            return
        }
        user.getIdToken(true)
            .addOnSuccessListener { tokenResult ->
                val idToken = tokenResult.token.orEmpty()
                if (idToken.isBlank()) {
                    android.util.Log.w(TAG, "Notification dispatch skipped: empty Firebase ID token")
                    return@addOnSuccessListener
                }
                Thread {
                    var lastStatus = 0
                    var lastReason = "network_error"
                    for (attempt in 0..2) {
                        var connection: HttpURLConnection? = null
                        try {
                            connection = (URL(DISPATCH_ENDPOINT).openConnection() as HttpURLConnection).apply {
                                requestMethod = "POST"
                                connectTimeout = 8_000
                                readTimeout = 15_000
                                doOutput = true
                                setRequestProperty("Authorization", "Bearer $idToken")
                                setRequestProperty("Content-Type", "application/json")
                                setRequestProperty("Accept", "application/json")
                            }
                            val payload = JSONObject()
                                .put("recipientUid", recipientUid)
                                .put("notificationIds", JSONArray(notificationIds.take(30)))
                                .toString()
                            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                            lastStatus = connection.responseCode
                            val stream = if (lastStatus in 200..299) connection.inputStream else connection.errorStream
                            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                            val json = runCatching { JSONObject(response) }.getOrNull()
                            lastReason = json?.optString("error").orEmpty().ifBlank { "http_$lastStatus" }
                            if (lastStatus in 200..299) {
                                android.util.Log.i(TAG, "Authenticated notification dispatch accepted by Worker")
                                return@Thread
                            }
                            if (lastStatus in 400..499 && lastStatus != 429) break
                        } catch (error: Exception) {
                            lastReason = error.javaClass.simpleName
                        } finally {
                            connection?.disconnect()
                        }
                        if (attempt < 2) Thread.sleep(1_000L * (attempt + 1))
                    }
                    android.util.Log.w(TAG, "Notification dispatch deferred: HTTP=$lastStatus reason=$lastReason")
                }.start()
            }
            .addOnFailureListener { error ->
                android.util.Log.w(TAG, "Unable to obtain Firebase identity for notification dispatch", error)
            }
    }

    private const val TAG = "MarcoFCM"
    private const val DISPATCH_ENDPOINT =
        "https://marco-rx6-notifications.xpangwan.workers.dev/v1/notifications/dispatch"
}
