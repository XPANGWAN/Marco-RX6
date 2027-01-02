package com.marcorx6.library.data.auth

import android.app.Activity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Sends an authenticated FCM smoke test using this installation's current token. */
internal class FirebasePushTestClient(private val activity: Activity) {
    fun send(onResult: (Boolean, String, String) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            val report = buildReport("Firebase Auth", "not_signed_in", "لم يوجد مستخدم مسجل الدخول.", 0)
            onResult(false, "سجّل الدخول إلى MARCO أولاً ثم أعد الاختبار.", report)
            return
        }
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { fcmToken ->
                if (fcmToken.isBlank()) {
                    val report = buildReport("FCM token", "empty_token", "Firebase أعاد رمز FCM فارغاً.", 0)
                    onResult(false, "تعذر الحصول على رمز FCM لهذا الجهاز.", report)
                    return@addOnSuccessListener
                }
                user.getIdToken(true)
                    .addOnSuccessListener { tokenResult ->
                        val idToken = tokenResult.token.orEmpty()
                        if (idToken.isBlank()) {
                            val report = buildReport("Firebase ID token", "empty_token", "Firebase أعاد رمزاً فارغاً.", 0)
                            onResult(false, "تعذر الحصول على رمز Firebase للتحقق.", report)
                            return@addOnSuccessListener
                        }
                        Thread {
                            var connection: HttpURLConnection? = null
                            val outcome = try {
                                connection = (URL(TEST_ENDPOINT).openConnection() as HttpURLConnection).apply {
                                    requestMethod = "POST"
                                    connectTimeout = 10_000
                                    readTimeout = 35_000
                                    doOutput = true
                                    setRequestProperty("Authorization", "Bearer $idToken")
                                    setRequestProperty("Content-Type", "application/json")
                                    setRequestProperty("Accept", "application/json")
                                }
                                val payload = JSONObject().put("fcmToken", fcmToken).toString()
                                connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                                val status = connection.responseCode
                                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                                val json = runCatching { JSONObject(response) }.getOrNull()
                                val accepted = json?.optInt("acceptedCount", 0) ?: 0
                                val rejected = json?.optInt("rejectedCount", 0) ?: 0
                                val unregistered = json?.optInt("unregisteredCount", 0) ?: 0
                                val devices = json?.optInt("deviceCount", 0) ?: 0
                                val results = json?.optJSONArray("results")
                                val deviceErrors = buildString {
                                    if (results != null) {
                                        for (index in 0 until results.length()) {
                                            val item = results.optJSONObject(index) ?: continue
                                            append("\n- الجهاز ").append(index + 1)
                                                .append(": ").append(item.optString("status", "unknown"))
                                            if (item.has("httpStatus")) append(" / HTTP ").append(item.optInt("httpStatus"))
                                            if (item.has("errorCode")) append(" / ").append(item.optString("errorCode"))
                                            if (item.has("errorMessage")) append(" / ").append(item.optString("errorMessage"))
                                        }
                                    }
                                }
                                val backendError = json?.optString("error").orEmpty()
                                val stage = json?.optString("stage").orEmpty()
                                val reason = json?.optString("reason").orEmpty()
                                val report = buildReport(
                                    stage.ifBlank { "FCM delivery" },
                                    reason.ifBlank { backendError.ifBlank { "none" } },
                                    "HTTP $status; devices=$devices; accepted=$accepted; rejected=$rejected; unregistered=$unregistered$deviceErrors",
                                    status
                                )
                                val message = when {
                                    status in 200..299 && accepted > 0 ->
                                        "قبل FCM إرسال الاختبار إلى $accepted جهاز. تحقق من شريط إشعارات Android."
                                    status == 401 ->
                                        "رفض الخادم هوية Firebase. انسخ تقرير التشخيص وأرسله لي."
                                    status == 429 ->
                                        "انتظر قليلاً قبل إعادة اختبار الإشعارات."
                                    rejected > 0 || unregistered > 0 ->
                                        "رفض FCM رمز هذا الجهاز أو لم يعد صالحاً. انسخ تقرير التشخيص وأرسله لي."
                                    else ->
                                        "فشل اختبار الإشعارات (HTTP $status). انسخ تقرير التشخيص وأرسله لي."
                                }
                                Triple(status in 200..299 && accepted > 0, message, report)
                            } catch (error: Exception) {
                                val report = buildReport(
                                    "Android network",
                                    error.javaClass.simpleName,
                                    "تعذر إكمال طلب الاختبار: ${error.message.orEmpty().take(240)}",
                                    0
                                )
                                Triple(false, "تعذر الاتصال بخادم اختبار الإشعارات. انسخ تقرير التشخيص وأرسله لي.", report)
                            } finally {
                                connection?.disconnect()
                            }
                            activity.runOnUiThread { onResult(outcome.first, outcome.second, outcome.third) }
                        }.start()
                    }
                    .addOnFailureListener { error ->
                        val report = buildReport(
                            "Firebase Auth token refresh",
                            error.javaClass.simpleName,
                            error.message.orEmpty().take(240),
                            0
                        )
                        onResult(false, "تعذر تحديث جلسة Firebase. انسخ تقرير التشخيص وأرسله لي.", report)
                    }
            }
            .addOnFailureListener { error ->
                val report = buildReport(
                    "FCM token retrieval",
                    error.javaClass.simpleName,
                    error.message.orEmpty().take(240),
                    0
                )
                onResult(false, "تعذر الحصول على رمز FCM لهذا الجهاز. انسخ تقرير التشخيص وأرسله لي.", report)
            }
    }

    private fun buildReport(stage: String, reason: String, details: String, httpStatus: Int): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).format(Date())
        return listOf(
            "MARCO RX6 - FCM DIAGNOSTIC",
            "Time: $time",
            "App: V8.93 experimental",
            "HTTP: ${if (httpStatus == 0) "not_received" else httpStatus}",
            "Stage: ${stage.take(100)}",
            "Reason: ${reason.take(160)}",
            "Details: ${details.take(1200)}",
            "Sensitive data: Firebase token and device tokens are not included."
        ).joinToString("\n")
    }

    private companion object {
        const val TEST_ENDPOINT = "https://marco-rx6-notifications.xpangwan.workers.dev/v1/push/test"
    }
}