package com.marcorx6.library.browser.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil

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
        val uri = runCatching { Uri.parse(request.url) }.getOrNull()
            ?: return EnqueueResult(null, "Invalid download URL")
        if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank() || uri.userInfo != null) {
            return EnqueueResult(null, "Only valid HTTP(S) downloads are supported")
        }
        val filename = URLUtil.guessFileName(request.url, request.contentDisposition, request.mimeType)
            .replace(Regex("[\\r\\n\\\\/:*?\"<>|]"), "_")
            .take(180)
            .ifBlank { "download_" + System.currentTimeMillis() }
        return runCatching {
            val builder = DownloadManager.Request(uri)
                .setTitle(filename)
                .setDescription("MARCO RX6")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
            request.userAgent?.takeIf { it.isNotBlank() }?.let { builder.addRequestHeader("User-Agent", it) }
            request.referrer?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?.let { builder.addRequestHeader("Referer", it) }
            CookieManager.getInstance().getCookie(request.url)?.takeIf { it.isNotBlank() }
                ?.let { builder.addRequestHeader("Cookie", it) }
            request.mimeType?.takeIf { it.isNotBlank() }?.let(builder::setMimeType)
            EnqueueResult(manager.enqueue(builder))
        }.getOrElse { EnqueueResult(null, it.message ?: "Download could not be queued") }
    }
}
