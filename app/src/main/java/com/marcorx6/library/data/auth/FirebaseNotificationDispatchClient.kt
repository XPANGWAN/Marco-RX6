package com.marcorx6.library.data.auth

import android.util.Log
import com.google.firebase.FirebaseApp

/**
 * Durable handoff for a committed Firestore inbox event.
 * WorkManager owns retries and validates that the original actor is signed in
 * before obtaining an ID token and dispatching the exact recipient/document IDs.
 * This facade deliberately does not depend on the current auth session, so a
 * sign-out or account switch cannot silently discard an already committed event.
 */
internal object FirebaseNotificationDispatchClient {
    fun dispatch(actorUid: String, recipientUid: String, notificationIds: List<String>) {
        if (actorUid.isBlank() || recipientUid.isBlank() || notificationIds.isEmpty()) return

        runCatching {
            val context = FirebaseApp.getInstance().applicationContext
            FirebaseNotificationDispatchWorker.enqueue(context, actorUid, recipientUid, notificationIds)
            Log.i(TAG, "Durable notification dispatch handoff persisted")
        }.onFailure { error ->
            Log.w(TAG, "Unable to persist notification dispatch work", error)
        }
    }

    private const val TAG = "MarcoFCM"
}
