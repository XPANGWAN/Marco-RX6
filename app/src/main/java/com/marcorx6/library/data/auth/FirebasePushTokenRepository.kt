package com.marcorx6.library.data.auth

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import java.security.MessageDigest

/**
 * Owns FCM registration for this installation.
 *
 * The latest token is cached locally before any Firestore operation. If Firebase
 * Auth is still restoring a guest/account session when FCM rotates the token,
 * the token is retained and synchronized as soon as the session is available.
 */
internal class FirebasePushTokenRepository(
    private val context: Context,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val messaging: FirebaseMessaging = FirebaseMessaging.getInstance()
) {
    private val preferences = context.applicationContext.getSharedPreferences(
        REGISTRATION_PREFERENCES,
        Context.MODE_PRIVATE
    )

    fun syncCurrentToken() {
        messaging.token
            .addOnSuccessListener { token ->
                cacheToken(token)
                val user = auth.currentUser
                if (user == null) {
                    android.util.Log.i(TAG, "FCM token cached; waiting for Firebase session")
                    return@addOnSuccessListener
                }
                registerToken(token, user.uid)
            }
            .addOnFailureListener { error ->
                android.util.Log.w(TAG, "Unable to retrieve FCM token", error)
                val cached = preferences.getString(KEY_TOKEN, null).orEmpty()
                val uid = auth.currentUser?.uid.orEmpty()
                if (cached.isNotBlank() && uid.isNotBlank()) registerToken(cached, uid)
            }
    }

    fun saveToken(token: String) {
        if (token.isBlank()) return
        cacheToken(token)
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            android.util.Log.i(TAG, "New FCM token cached until Firebase session is ready")
            return
        }
        registerToken(token, uid)
    }

    private fun cacheToken(token: String) {
        if (token.isBlank()) return
        preferences.edit()
            .putString(KEY_TOKEN, token)
            .putLong(KEY_TOKEN_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    private fun registerToken(token: String, uid: String) {
        if (token.isBlank() || uid.isBlank()) return
        val documentId = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val settings = context.getSharedPreferences("notification_settings", Context.MODE_PRIVATE)
        val blogEnabled = settings.getBoolean("enabled", true)
        val appUpdatesEnabled = settings.getBoolean("app_updates_enabled", true)
        val now = System.currentTimeMillis()

        // onResume and Firebase Auth restoration can both request registration.
        // Reuse a recent successful registration unless the account, token, or
        // notification preferences changed. Retry at least once per day; a preference change bypasses the throttle.
        val alreadyRegistered = preferences.getString(KEY_REGISTERED_UID, null) == uid &&
            preferences.getString(KEY_REGISTERED_TOKEN_HASH, null) == documentId &&
            preferences.getBoolean(KEY_REGISTERED_BLOG_ENABLED, !blogEnabled) == blogEnabled &&
            preferences.getBoolean(KEY_REGISTERED_APP_UPDATES_ENABLED, !appUpdatesEnabled) == appUpdatesEnabled &&
            now - preferences.getLong(KEY_REGISTERED_AT, 0L) < REGISTRATION_REFRESH_INTERVAL_MS
        if (alreadyRegistered) return

        val registrationKey = "$uid:$documentId:$blogEnabled:$appUpdatesEnabled"
        val shouldRegister = synchronized(registrationLock) {
            inFlightRegistrations.add(registrationKey)
        }
        if (!shouldRegister) return

        // Keep this payload exactly aligned with firestore.rules: only token,
        // platform, notification preferences, and updatedAt are writable.
        val device = mapOf(
            "token" to token,
            "platform" to "android",
            "blogNotificationsEnabled" to blogEnabled,
            "appUpdateNotificationsEnabled" to appUpdatesEnabled,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        firestore.collection("users").document(uid)
            .collection("devices").document(documentId)
            .set(device, SetOptions.merge())
            .addOnSuccessListener {
                preferences.edit()
                    .putString(KEY_REGISTERED_UID, uid)
                    .putString(KEY_REGISTERED_TOKEN_HASH, documentId)
                    .putBoolean(KEY_REGISTERED_BLOG_ENABLED, blogEnabled)
                    .putBoolean(KEY_REGISTERED_APP_UPDATES_ENABLED, appUpdatesEnabled)
                    .putLong(KEY_REGISTERED_AT, System.currentTimeMillis())
                    .apply()
                synchronized(registrationLock) { inFlightRegistrations.remove(registrationKey) }
                android.util.Log.i(
                    TAG,
                    "FCM registration active for account; blog=$blogEnabled appUpdates=$appUpdatesEnabled"
                )
            }
            .addOnFailureListener { error ->
                synchronized(registrationLock) { inFlightRegistrations.remove(registrationKey) }
                android.util.Log.e(TAG, "FCM device registration failed for account", error)
            }
    }

    private companion object {
        const val TAG = "MarcoFCM"
        const val REGISTRATION_PREFERENCES = "marco_push_registration"
        const val KEY_TOKEN = "latest_fcm_token"
        const val KEY_TOKEN_UPDATED_AT = "latest_fcm_token_updated_at"
        const val KEY_REGISTERED_UID = "registered_uid"
        const val KEY_REGISTERED_TOKEN_HASH = "registered_token_hash"
        const val KEY_REGISTERED_BLOG_ENABLED = "registered_blog_enabled"
        const val KEY_REGISTERED_APP_UPDATES_ENABLED = "registered_app_updates_enabled"
        const val KEY_REGISTERED_AT = "registered_at"
        const val REGISTRATION_REFRESH_INTERVAL_MS = 24L * 60L * 60L * 1000L
        val registrationLock = Any()
        val inFlightRegistrations = mutableSetOf<String>()
    }
}
