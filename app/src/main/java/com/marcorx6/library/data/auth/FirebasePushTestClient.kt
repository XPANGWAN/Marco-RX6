package com.marcorx6.library.data.auth

import android.app.Activity
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Sends an authenticated, one-device-scope FCM smoke test without using the Blogger queue. */
internal class FirebasePushTestClient(private val activity: Activity) {
    fun send(onResult: (Boolean, String) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            onResult(false, "سجّل الدخول إلى MARCO أولاً ثم أعد الاختبار.")
            return
        }
        user.getIdToken(true)
            .addOnSuccessListener { tokenResult ->
                val idToken = tokenResult.token.orEmpty()
                if (idToken.isBlank()) {
                    onResult(false, "تعذر الحصول على رمز Firebase للتحقق.")
                    return@addOnSuccessListener
                }
                Thread {
                    var connection: HttpURLConnection? = null
                    val outcome = try {
                        connection = (URL(TEST_ENDPOINT).openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            connectTimeout = 10_000
                            readTimeout = 30_000
                            doOutput = true
                            setRequestProperty("Authorization", "Bearer $idToken")
                            setRequestProperty("Accept", "application/json")
                            setRequestProperty("Content-Length", "0")
                        }
                        connection.outputStream.use { }
                        val status = connection.responseCode
                        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                        val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                        val json = runCatching { JSONObject(response) }.getOrNull()
                        val accepted = json?.optInt("acceptedCount", 0) ?: 0
                        when {
                            status in 200..299 && accepted > 0 ->
                                true to "قبل FCM إرسال الاختبار إلى $accepted جهاز. تحقق من شريط إشعارات Android."
                            status == 404 && json?.optString("error") == "no_registered_device_tokens" ->
                                false to "لم يعثر الخادم على رمز FCM مسجل لهذا الحساب."
                            status == 401 ->
                                false to "رفض الخادم هوية Firebase. أعد فتح التطبيق وحاول مرة أخرى."
                            status == 429 ->
                                false to "انتظر قليلاً قبل إعادة اختبار الإشعارات."
                            else ->
                                false to "فشل اختبار FCM (HTTP $status)."
                        }
                    } catch (error: Exception) {
                        false to "تعذر الاتصال بخادم اختبار الإشعارات: ${error.javaClass.simpleName}"
                    } finally {
                        connection?.disconnect()
                    }
                    activity.runOnUiThread { onResult(outcome.first, outcome.second) }
                }.start()
            }
            .addOnFailureListener {
                onResult(false, "تعذر تحديث جلسة Firebase قبل الاختبار.")
            }
    }

    private companion object {
        const val TEST_ENDPOINT = "https://marco-rx6-notifications.xpangwan.workers.dev/v1/push/test"
    }
}
