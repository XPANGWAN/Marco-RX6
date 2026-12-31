package com.marcorx6.library.browser.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import com.marcorx6.library.browser.core.BrowserRequestPolicy

/** Independent background transfer owner for the rebuilt browser. */
internal class BrowserDownloadEngine(context: Context) {
    data class DownloadRequest(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?,
        val referrer: String?
    )
    data class EnqueueResult(val id: Long?, val error: String? = null)

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(DownloadManager::class.java)

    fun enqueue(request: DownloadRequest): EnqueueResult {
        val decision = BrowserRequestPolicy.evaluate(request.url, allowHttpUpgrade = false)
        if (!decision.allowed) return EnqueueResult(null, decision.reason ?: "رابط التنزيل غير صالح")
        val safeUrl = decision.normalizedUrl ?: return EnqueueResult(null, "رابط التنزيل غير صالح")
        val filename = safeFilename(URLUtil.guessFileName(safeUrl, request.contentDisposition, request.mimeType))
        if (manager == null) return EnqueueResult(null, "خدمة التنزيل في Android غير متاحة")

        return runCatching {
            val builder = DownloadManager.Request(Uri.parse(safeUrl))
                .setTitle(filename)
                .setDescription("MARCO RX6")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)

            safeHeader(request.userAgent)?.let { builder.addRequestHeader("User-Agent", it) }
            safeReferrer(request.referrer)?.let { builder.addRequestHeader("Referer", it) }
            CookieManager.getInstance().getCookie(safeUrl)
                ?.let(::safeCookieHeader)
                ?.let { builder.addRequestHeader("Cookie", it) }
            request.mimeType?.trim()?.takeIf(::isSafeMimeType)?.let(builder::setMimeType)
            EnqueueResult(manager.enqueue(builder))
        }.getOrElse { EnqueueResult(null, it.message ?: "تعذرت إضافة التنزيل إلى القائمة") }
    }

    internal companion object {
        fun safeFilename(candidate: String): String {
            // Keep only the leaf name so traversal segments never reach the public Downloads folder.
            val leaf = candidate.substringAfterLast('/').substringAfterLast('\\')
            val cleaned = leaf
                .replace(Regex("[\\u0000-\\u001F\\u007F\\\\/:*?\"<>|]"), "_")
                .trim()
                .trimStart('.', ' ')
                .trimEnd('.', ' ')
                .take(180)
            return cleaned.takeIf { it.isNotBlank() && it != "." && it != ".." }
                ?: "download"
        }

        internal fun safeHeader(value: String?): String? =
            value?.trim()?.takeIf { it.isNotEmpty() && it.length <= 1024 && it.none(::isHeaderControl) }

        internal fun safeCookieHeader(value: String?): String? =
            value?.takeIf { it.isNotBlank() && it.length <= 4096 && it.none(::isHeaderControl) }

        private fun isHeaderControl(char: Char): Boolean = char.code < 0x20 || char.code == 0x7f

        internal fun safeReferrer(value: String?): String? {
            val candidate = safeHeader(value) ?: return null
            val decision = BrowserRequestPolicy.evaluate(candidate, allowHttpUpgrade = false)
            return candidate.takeIf { decision.allowed }
        }

        private fun isSafeMimeType(value: String): Boolean =
            value.length <= 128 && value.matches(Regex("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+"))
    }
}
