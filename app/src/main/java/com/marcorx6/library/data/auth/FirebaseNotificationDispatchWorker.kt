package com.marcorx6.library.data.auth

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Durable handoff for inbox documents already committed to Firestore.
 *
 * WorkManager persists this request across process death and device restarts.
 * The worker never creates or edits inbox documents; it only asks the
 * authenticated Cloudflare endpoint to enqueue the exact committed IDs.
 */
class FirebaseNotificationDispatchWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val actorUid = inputData.getString(KEY_ACTOR_UID).orEmpty()
        val recipientUid = inputData.getString(KEY_RECIPIENT_UID).orEmpty()
        val notificationIds = inputData.getStringArray(KEY_NOTIFICATION_IDS)?.toList().orEmpty()
            .filter { it.isNotBlank() }
            .distinct()

        if (actorUid.isBlank() || recipientUid.isBlank() ||
            notificationIds.isEmpty() || notificationIds.size > MAX_IDS
        ) {
            Log.w(TAG, "Notification dispatch work rejected: invalid persisted input")
            return Result.failure()
        }

        val user = FirebaseAuth.getInstance().currentUser
        if (user == null || user.uid != actorUid) {
            // Never dispatch under a different signed-in account. Keep the
            // committed event pending until its creating account is available.
            Log.i(TAG, "Notification dispatch waiting for its authenticated account")
            return Result.retry()
        }

        return try {
            var token = Tasks.await(user.getIdToken(false), TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .token.orEmpty()
            if (token.isBlank()) return Result.retry()

            var response = postDispatch(recipientUid, notificationIds, token)
            if (response.status == 401 || response.status == 403) {
                token = Tasks.await(user.getIdToken(true), TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .token.orEmpty()
                if (token.isBlank()) return Result.retry()
                response = postDispatch(recipientUid, notificationIds, token)
            }

            when {
                response.status in 200..299 -> {
                    val body = runCatching { JSONObject(response.body) }.getOrNull()
                    val rejected = body?.optInt("rejected", 0) ?: 0
                    if (rejected > 0) {
                        Log.w(TAG, "Notification dispatch has $rejected unaccepted item(s); retry scheduled")
                        Result.retry()
                    } else {
                        Log.i(TAG, "Authenticated notification dispatch accepted")
                        Result.success()
                    }
                }
                response.status == 400 || response.status == 404 || response.status == 422 -> {
                    Log.e(TAG, "Notification dispatch rejected permanently: HTTP ${response.status}")
                    Result.failure()
                }
                else -> {
                    Log.w(TAG, "Notification dispatch deferred: HTTP ${response.status}")
                    Result.retry()
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Notification dispatch attempt failed; WorkManager will retry", error)
            Result.retry()
        }
    }

    private fun postDispatch(
        recipientUid: String,
        notificationIds: List<String>,
        idToken: String
    ): HttpResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(DISPATCH_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $idToken")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            val payload = JSONObject()
                .put("recipientUid", recipientUid)
                .put("notificationIds", JSONArray(notificationIds))
                .toString()
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText().take(MAX_RESPONSE_CHARS) }.orEmpty()
            HttpResult(status, body)
        } finally {
            connection?.disconnect()
        }
    }

    private data class HttpResult(val status: Int, val body: String)

    companion object {
        private const val TAG = "MarcoFCMDispatch"
        private const val DISPATCH_ENDPOINT =
            "https://marco-rx6-notifications.xpangwan.workers.dev/v1/notifications/dispatch"
        private const val KEY_ACTOR_UID = "actor_uid"
        private const val KEY_RECIPIENT_UID = "recipient_uid"
        private const val KEY_NOTIFICATION_IDS = "notification_ids"
        private const val MAX_IDS = 30
        private const val MAX_RESPONSE_CHARS = 8_000
        private const val TOKEN_TIMEOUT_SECONDS = 25L

        private val initializationLock = Any()

        private fun workManager(context: Context): WorkManager {
            val appContext = context.applicationContext
            synchronized(initializationLock) {
                try {
                    return WorkManager.getInstance(appContext)
                } catch (_: IllegalStateException) {
                    val configuration = (appContext as? Configuration.Provider)?.workManagerConfiguration
                        ?: throw IllegalStateException("Application does not provide WorkManager configuration")
                    runCatching { WorkManager.initialize(appContext, configuration) }
                    return WorkManager.getInstance(appContext)
                }
            }
        }

        fun enqueue(context: Context, actorUid: String, recipientUid: String, notificationIds: List<String>) {
            if (actorUid.isBlank() || recipientUid.isBlank() || notificationIds.isEmpty()) return
            val ids = notificationIds.filter { it.isNotBlank() }.distinct()
            if (ids.isEmpty()) return

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            ids.chunked(MAX_IDS).forEach { batch ->
                val stableIdentity = listOf(actorUid, recipientUid, batch.sorted().joinToString("|"))
                    .joinToString("|")
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest(stableIdentity.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }

                val request = OneTimeWorkRequestBuilder<FirebaseNotificationDispatchWorker>()
                    .setInputData(workDataOf(
                        KEY_ACTOR_UID to actorUid,
                        KEY_RECIPIENT_UID to recipientUid,
                        KEY_NOTIFICATION_IDS to batch.toTypedArray()
                    ))
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()

                workManager(context).enqueueUniqueWork(
                    "notification-dispatch-$digest",
                    ExistingWorkPolicy.KEEP,
                    request
                )
            }
        }
    }
}
