package com.marcorx6.library.data.auth

import android.util.Log
import androidx.work.WorkManager
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth

/**
 * Durable handoff for a committed Firestore inbox event.
 * WorkManager owns retries; this facade only validates the creating account
 * and persists the exact recipient/document IDs for authenticated dispatch.
 */
internal object FirebaseNotificationDispatchClient {
    fun dispatch(actorUid: String, recipientUid: String, notificationIds: List<String>) {
        if (actorUid.isBlank() || recipientUid.isBlank() || notificationIds.isEmpty()) return
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null || user.uid != actorUid) {
            Log.w(TAG, "Notification dispatch was not scheduled: authenticated actor unavailable")
            return
        }

        runCatching {
            val context = FirebaseApp.getInstance().applicationContext
            FirebaseNotificationDispatchWorker.enqueue(context, actorUid, recipientUid, notificationIds)
            Log.i(TAG, "Durable notification dispatch scheduled")
        }.onFailure { error ->
            Log.w(TAG, "Unable to persist notification dispatch work", error)
        }
    }

    private const val TAG = "MarcoFCM"
}
