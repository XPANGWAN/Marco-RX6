package com.marcorx6.library.browser.core

import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.marcorx6.library.browser.adblock.BrowserAdBlockEngine
import com.marcorx6.library.browser.adblock.BrowserFilterListRepository
import com.marcorx6.library.browser.download.BrowserDownloadEngine
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Connects the new renderer to its independent navigation, ad-block, popup and download services.
 * This controller is intentionally not referenced by the legacy browser UI yet.
 */
internal class BrowserSessionController(
    private val engine: BrowserEngine,
    private val adBlock: BrowserAdBlockEngine,
    private val downloads: BrowserDownloadEngine,
    private val onDownloadQueued: (Long) -> Unit,
    private val onDownloadRejected: (String) -> Unit,
    private val onDownloadRequested: ((BrowserDownloadEngine.DownloadRequest, String?) -> Unit)? = null,
    private val onPopupCreated: (WebView) -> Boolean,
    private val onPopupClosed: (WebView) -> Unit,
    private val onPageStateChanged: (WebView, String?, String?, Boolean?) -> Unit = { _, _, _, _ -> },
    private val onPageProgressChanged: (WebView, Int) -> Unit = { _, _ -> },
    private val onPageError: (WebView, String) -> Unit = { _, _ -> },
    private val onRendererGone: (WebView) -> Unit = {}
) : AutoCloseable {
    private var filterListRepository: BrowserFilterListRepository? = null
    private val closed = AtomicBoolean(false)
    // WebChromeClient may report a popup close after another rejection/teardown path.
    // Track WebView identity so UI cleanup and WebView.destroy() happen only once.
    private val closedPopups = Collections.newSetFromMap(IdentityHashMap<WebView, Boolean>())

    private fun closePopupOnce(view: WebView) {
        val firstClose = synchronized(closedPopups) { closedPopups.add(view) }
        if (firstClose) runCatching { onPopupClosed(view) }
    }

    fun attach(view: WebView) {
        check(!closed.get()) { "Browser session is closed" }
        // shouldInterceptRequest runs on Chromium's background thread. Keep the
        // committed top-level URL in an atomic snapshot instead of querying WebView there.
        val mainFrameUrl = AtomicReference<String?>(null)
        if (filterListRepository == null) {
            filterListRepository = BrowserFilterListRepository(view.context, adBlock).also { it.start() }
        }
        if (closed.get()) {
            filterListRepository?.close()
            filterListRepository = null
            // The caller owns the view until attach succeeds and must perform
            // the single detach-and-destroy cleanup on this failure path.
            error("Browser session closed while attaching a page")
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                mainFrameUrl.set(url)
                if (!closed.get()) onPageStateChanged(view, url, null, true)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                mainFrameUrl.set(url)
                if (!closed.get()) onPageStateChanged(view, url, view.title, false)
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: android.webkit.SslErrorHandler,
                error: android.net.http.SslError
            ) {
                handler.cancel()
                if (!closed.get()) onPageError(view, "تعذر التحقق من أمان اتصال الموقع")
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError
            ) {
                if (request.isForMainFrame && !closed.get()) {
                    onPageError(view, "تعذر تحميل صفحة الموقع")
                }
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: android.webkit.RenderProcessGoneDetail
            ): Boolean {
                if (!closed.get()) onRendererGone(view)
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (closed.get()) return true
                // Apply the same scheme/host policy to iframe navigations as top-level
                // navigations. Otherwise an embedded frame could navigate to a local
                // or unsupported scheme even though the address bar is protected.
                val requestedUrl = request.url.toString()
                val decision = BrowserRequestPolicy.evaluate(requestedUrl, allowHttpUpgrade = false)
                if (!decision.allowed) return true
                // WebView's download callback does not cover top-level ad redirects
                // or every popup flow; filter those destinations before navigation.
                if (request.isForMainFrame &&
                    adBlock.shouldBlockNavigation(requestedUrl, view.url.orEmpty())
                ) return true
                val safeUrl = decision.normalizedUrl ?: return true
                if (request.isForMainFrame && android.os.Build.VERSION.SDK_INT >= 24 &&
                    request.hasGesture() && isLikelyFileDownload(safeUrl)
                ) {
                    dispatchDownload(view, safeUrl, view.settings.userAgentString, null, null)
                    return true
                }
                if (request.isForMainFrame && safeUrl != requestedUrl) {
                    engine.load(view, safeUrl)
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (closed.get()) return null
                val requestedUrl = request.url.toString()
                val scheme = request.url.scheme?.lowercase(java.util.Locale.ROOT)
                if (scheme == "http" || scheme == "https") {
                    // Block direct requests to loopback/private IPs and local hostnames,
                    // including subresources and iframe resources, before they reach the network.
                    if (!BrowserRequestPolicy.evaluate(requestedUrl, allowHttpUpgrade = false).allowed) {
                        return WebResourceResponse(
                            "text/plain", "utf-8", 403, "Forbidden", emptyMap(),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    if (adBlock.shouldBlock(requestedUrl, mainFrameUrl.get().orEmpty(), request.isForMainFrame)) {
                        return WebResourceResponse(
                            "text/plain", "utf-8", 204, "No Content", emptyMap(),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (!closed.get()) onPageProgressChanged(view, newProgress.coerceIn(0, 100))
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (!closed.get()) onPageStateChanged(view, view.url, title, null)
            }

            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message
            ): Boolean {
                if (closed.get() || !isUserGesture) return false
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                // Popup creation is an optional browser feature: renderer/provider failures
                // must reject the popup without crashing the opener page.
                val popup = runCatching { engine.createView(view.context) }.getOrNull() ?: return false
                val attached = runCatching { attach(popup) }.isSuccess
                if (!attached || closed.get()) {
                    runCatching { engine.destroy(popup) }
                    return false
                }
                // Never expose a popup to Chromium unless the UI has registered it.
                // Callback failures are treated as a rejected popup, not a browser crash.
                val accepted = runCatching { onPopupCreated(popup) }.getOrDefault(false)
                if (!accepted) {
                    closePopupOnce(popup)
                    return false
                }
                if (closed.get()) {
                    closePopupOnce(popup)
                    return false
                }
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                if (!closed.get()) {
                    // UI owns detaching, unregistering and destroying the popup exactly once.
                    // Avoid a fallback destroy here: the callback may already have destroyed it
                    // before a later UI notification throws.
                    closePopupOnce(window)
                }
            }

            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                request.deny()
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: android.webkit.GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, false, false)
            }
        }
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (!closed.get()) dispatchDownload(view, url, userAgent, contentDisposition, mimeType)
        }
    }

    private fun dispatchDownload(
        view: WebView,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        if (closed.get()) return
        val request = BrowserDownloadEngine.DownloadRequest(
            url = url,
            userAgent = userAgent,
            contentDisposition = contentDisposition,
            mimeType = mimeType,
            referrer = view.url
        )
        val handler = onDownloadRequested
        if (handler != null) {
            runCatching { handler(request, view.title) }
                .onFailure { onDownloadRejected(it.message ?: "فشل التنزيل") }
        } else {
            val result = downloads.enqueue(request)
            result.id?.let(onDownloadQueued) ?: onDownloadRejected(result.error ?: "فشل التنزيل")
        }
    }

    internal companion object {
        private val DOWNLOAD_EXTENSIONS = setOf(
            ".pkg", ".zip", ".rar", ".7z", ".iso", ".bin", ".apk", ".xapk",
            ".tar", ".gz", ".bz2", ".xz", ".torrent", ".psarc"
        )

        internal fun isLikelyFileDownload(url: String): Boolean {
            val path = runCatching { java.net.URI(url).path }.getOrNull()
                ?.lowercase(java.util.Locale.ROOT) ?: return false
            return DOWNLOAD_EXTENSIONS.any(path::endsWith)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        filterListRepository?.close()
        filterListRepository = null
        synchronized(closedPopups) { closedPopups.clear() }
    }
}
