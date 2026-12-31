package com.marcorx6.library.browser.core

import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient

/** Browser surface contract; UI code must not configure WebView directly. */
internal interface BrowserEngine {
    fun createView(context: Context): WebView
    fun load(view: WebView, url: String): BrowserRequestPolicy.Decision
    fun destroy(view: WebView)
}

/**
 * Chromium-backed Android renderer adapter. Browser policy and lifecycle are
 * owned by this module; the Chromium runtime itself is supplied by Android WebView.
 */
internal class AndroidChromiumBrowserEngine : BrowserEngine {
    override fun createView(context: Context): WebView = WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
            defaultTextEncodingName = "UTF-8"
            if (android.os.Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = true
        }
    }

    override fun load(view: WebView, url: String): BrowserRequestPolicy.Decision {
        val decision = BrowserRequestPolicy.evaluate(url, allowHttpUpgrade = false)
        if (decision.allowed) view.loadUrl(decision.normalizedUrl!!)
        return decision
    }

    override fun destroy(view: WebView) {
        view.stopLoading()
        view.webChromeClient = android.webkit.WebChromeClient()
        view.webViewClient = WebViewClient()
        view.removeAllViews()
        view.destroy()
    }
}
