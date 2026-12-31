package com.marcorx6.library.browser.core

import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.marcorx6.library.browser.adblock.BrowserAdBlockEngine
import com.marcorx6.library.browser.download.BrowserDownloadEngine
import java.io.ByteArrayInputStream

/**
 * Connects the new renderer to its independent ad-block and download services.
 * This controller is intentionally not referenced by the legacy browser UI yet.
 */
internal class BrowserSessionController(
    private val adBlock: BrowserAdBlockEngine,
    private val downloads: BrowserDownloadEngine,
    private val onDownloadQueued: (Long) -> Unit,
    private val onDownloadRejected: (String) -> Unit
) {
    fun attach(view: WebView) {
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val page = view.url.orEmpty()
                if (adBlock.shouldBlock(request.url.toString(), page, request.isForMainFrame)) {
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }
        }
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val result = downloads.enqueue(
                BrowserDownloadEngine.DownloadRequest(
                    url = url,
                    userAgent = userAgent,
                    contentDisposition = contentDisposition,
                    mimeType = mimeType,
                    referrer = view.url
                )
            )
            result.id?.let(onDownloadQueued) ?: onDownloadRejected(result.error ?: "Download failed")
        }
    }
}
