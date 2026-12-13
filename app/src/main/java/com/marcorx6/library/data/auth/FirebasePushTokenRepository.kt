package com.marcorx6.library.data.auth

import android.content.Context
import android.os.Build
import com.marcorx6.library.BuildConfig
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
            .joinToString("") { "%02x".format(it) }
        val settings = context.getSharedPreferences("notification_settings", Context.MODE_PRIVATE)
        val device = mapOf(
            "token" to token,
            "platform" to "android",
            "tokenHash" to documentId,
            "registrationSchema" to 2,
            "appVersion" to BuildConfig.VERSION_NAME,
            "androidSdk" to Build.VERSION.SDK_INT,
            "deviceModel" to Build.MODEL.orEmpty().take(80),
            "blogNotificationsEnabled" to settings.getBoolean("enabled", true),
            "appUpdateNotificationsEnabled" to settings.getBoolean("app_updates_enabled", true),
            "registeredAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
            "lastSeenAt" to FieldValue.serverTimestamp()
        )
        firestore.collection("users").document(uid)
            .collection("devices").document(documentId)
            .set(device, SetOptions.merge())
            .addOnSuccessListener {
                android.util.Log.i(
                    TAG,
                    "FCM registration active for account; blog=" + settings.getBoolean("enabled", true) +
                        " appUpdates=" + settings.getBoolean("app_updates_enabled", true)
                )
            }
            .addOnFailureListener { error ->
                android.util.Log.e(TAG, "FCM device registration failed for account", error)
            }
    }

    private companion object {
        const val TAG = "MarcoFCM"
        const val REGISTRATION_PREFERENCES = "marco_push_registration"
        const val KEY_TOKEN = "latest_fcm_token"
        const val KEY_TOKEN_UPDATED_AT = "latest_fcm_token_updated_at"
    }
}
