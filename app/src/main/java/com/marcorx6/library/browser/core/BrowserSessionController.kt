package com.marcorx6.library.browser.core

import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.marcorx6.library.browser.adblock.BrowserAdBlockEngine
import com.marcorx6.library.browser.download.BrowserDownloadEngine
import java.io.ByteArrayInputStream

/**
 * Connects the new renderer to its independent ad-block, popup and download services.
 * This controller is intentionally not referenced by the legacy browser UI yet.
 */
internal class BrowserSessionController(
    private val engine: BrowserEngine,
    private val adBlock: BrowserAdBlockEngine,
    private val downloads: BrowserDownloadEngine,
    private val onDownloadQueued: (Long) -> Unit,
    private val onDownloadRejected: (String) -> Unit,
    private val onPopupCreated: (WebView) -> Unit,
    private val onPopupClosed: (WebView) -> Unit
) {
    fun attach(view: WebView) {
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (adBlock.shouldBlock(request.url.toString(), view.url.orEmpty(), request.isForMainFrame)) {
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                if (!isUserGesture) return false
                val popup = engine.createView(view.context)
                attach(popup)
                onPopupCreated(popup)
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: run {
                    engine.destroy(popup)
                    return false
                }
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                onPopupClosed(window)
            }

            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                request.deny()
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) {
                callback.invoke(origin, false, false)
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
