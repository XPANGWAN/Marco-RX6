package com.marcorx6.library.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.webkit.WebView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.marcorx6.library.R
import com.marcorx6.library.browser.adblock.BrowserAdBlockEngine
import com.marcorx6.library.browser.core.AndroidChromiumBrowserEngine
import com.marcorx6.library.browser.core.BrowserSessionController
import com.marcorx6.library.browser.core.BrowserTabRegistry
import com.marcorx6.library.browser.download.BrowserDownloadEngine

/**
 * New browser workspace UI. Kept separate from DownloadPageDialog until the
 * rebuilt engine and real-device compatibility tests are complete.
 */
internal class BrowserWorkspaceDialog(
    private val activity: Activity,
    private val translate: (String) -> String,
    private val onOpenDownloads: () -> Unit = {},
    private val onDownload: ((String, String, String?, String?, String?, String?) -> Unit)? = null
) {
    fun show(startUrl: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

        val appearance = AppearancePreferencesStore.appearance(activity)
        val dark = AppearancePreferencesStore.isDarkMode(appearance)
        val accentId = appearance.getString(AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID)
            ?: AccentPalette.DEFAULT_ID
        val accent = AccentPalette.color(accentId)
        val foreground = if (dark) Color.rgb(241, 244, 249) else Color.rgb(25, 29, 36)
        val muted = if (dark) Color.rgb(166, 174, 186) else Color.rgb(91, 98, 110)
        val surface = if (dark) Color.rgb(25, 29, 36) else Color.WHITE

        val dialog = Dialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(10))
            background = MaterialGlassSurface.drawable(::dp, dark, accent, 0, 0.92f)
        }
        val title = TextView(activity).apply {
            text = "MARCO RX6  /  " + translate("المتصفح")
            textSize = 12f
            letterSpacing = 0.08f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(foreground)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), 0, dp(5), dp(8))
        }
        root.addView(title, LinearLayout.LayoutParams(-1, dp(34)))

        val toolbar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(48)))

        val addressRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), if (dark) Color.rgb(70, 78, 91) else Color.rgb(210, 216, 225))
            }
        }
        val address = EditText(activity).apply {
            hint = translate("أدخل رابط الموقع")
            textSize = 14f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setTextColor(foreground)
            setHintTextColor(muted)
            setPadding(dp(12), 0, dp(8), 0)
            background = null
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        addressRow.addView(address, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(addressRow, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        })

        val pageProgress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
            visibility = View.GONE
        }
        root.addView(pageProgress, LinearLayout.LayoutParams(-1, dp(3)))

        val pageHost = FrameLayout(activity).apply {
            setBackgroundColor(if (dark) Color.rgb(9, 11, 15) else Color.rgb(248, 249, 251))
        }
        root.addView(pageHost, LinearLayout.LayoutParams(-1, 0, 1f))

        val navigation = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        root.addView(navigation, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })

        val engine = AndroidChromiumBrowserEngine()
        val adBlock = BrowserAdBlockEngine()
        val adPreferences = AppearancePreferencesStore.appearance(activity)
        adBlock.enabled = adPreferences.getBoolean("download_page_ad_blocker", true)
        fun savedHostSet(key: String): Set<String> = adPreferences.getString(key, "").orEmpty()
            .split(',', ';')
            .map { it.trim().lowercase(java.util.Locale.ROOT).trimEnd('.') }
            .filter { host ->
                host.length <= 253 && host.matches(Regex("(?=.{1,253}$)([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}"))
            }.toSet()
        adBlock.userAllowedHosts = savedHostSet("download_page_ad_allowlist")
        adBlock.userBlockedHosts = savedHostSet("download_page_blocked_sites")
        val downloads = BrowserDownloadEngine(activity)
        val registry = BrowserTabRegistry(maxTabs = 12)
        val views = LinkedHashMap<String, WebView>()
        lateinit var session: BrowserSessionController
        val lifecycleOwner = activity as? LifecycleOwner
        var lifecycleObserver: DefaultLifecycleObserver? = null
        var platformBackDispatcher: android.window.OnBackInvokedDispatcher? = null
        var platformBackCallback: android.window.OnBackInvokedCallback? = null

        fun activeView(): WebView? = registry.activeTabId()?.let(views::get)

        fun detachAndDestroy(view: WebView?) {
            if (view == null) return
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            runCatching { view.onPause() }
            runCatching { engine.destroy(view) }
        }

        fun renderActiveTab() {
            val active = activeView() ?: return
            (active.parent as? android.view.ViewGroup)?.removeView(active)
            pageHost.removeAllViews()
            pageHost.addView(active, FrameLayout.LayoutParams(-1, -1))
            address.setText(active.url.orEmpty())
        }

        // Android Back should first traverse the active page's history. If an ad
        // opened a popup tab, leaving that popup returns to its opener instead of
        // dismissing the whole browser dialog.
        fun navigateBack(): Boolean {
            val currentId = registry.activeTabId() ?: return false
            val currentView = views[currentId] ?: return false
            if (currentView.canGoBack()) {
                currentView.goBack()
                return true
            }
            val openerId = registry.snapshot().firstOrNull { it.id == currentId }?.openerId
            if (openerId != null && views.containsKey(openerId)) {
                views.remove(currentId)?.let(::detachAndDestroy)
                registry.close(currentId)
                registry.select(openerId)
                renderActiveTab()
                return true
            }
            return false
        }

        fun createTab(url: String, openerId: String? = null, alreadyAttached: WebView? = null): Boolean {
            val result = registry.add(openerId = openerId)
            val tab = (result as? BrowserTabRegistry.Result.Added)?.tab
            if (tab == null) {
                Toast.makeText(activity, translate("تم الوصول إلى الحد الأقصى من التبويبات"), Toast.LENGTH_SHORT).show()
                return false
            }
            val view = try {
                alreadyAttached ?: engine.createView(activity)
            } catch (_: Exception) {
                registry.close(tab.id)
                Toast.makeText(activity, translate("تعذر إنشاء صفحة المتصفح"), Toast.LENGTH_LONG).show()
                return false
            }
            views[tab.id] = view
            if (alreadyAttached == null) {
                val attached = runCatching { session.attach(view) }.isSuccess
                if (!attached) {
                    views.remove(tab.id)
                    registry.close(tab.id)
                    detachAndDestroy(view)
                    Toast.makeText(activity, translate("تعذر إنشاء صفحة المتصفح"), Toast.LENGTH_LONG).show()
                    return false
                }
            }
            renderActiveTab()
            if (url != "about:blank") {
                val decision = engine.load(view, url)
                if (!decision.allowed) {
                    Toast.makeText(activity, translate(decision.reason ?: "الرابط غير صالح أو غير آمن"), Toast.LENGTH_LONG).show()
                }
            }
            return true
        }

        session = BrowserSessionController(
            engine = engine,
            adBlock = adBlock,
            downloads = downloads,
            onDownloadQueued = {
                Toast.makeText(activity, translate("تمت إضافة الملف إلى التنزيلات"), Toast.LENGTH_LONG).show()
            },
            onDownloadRejected = { message ->
                Toast.makeText(activity, translate(message), Toast.LENGTH_LONG).show()
            },
            onDownloadRequested = onDownload?.let { callback ->
                { request, pageTitle ->
                    callback(
                        request.url,
                        pageTitle.orEmpty(),
                        request.userAgent,
                        request.contentDisposition,
                        request.mimeType,
                        request.referrer
                    )
                }
            },
            onPopupCreated = { popup ->
                createTab("about:blank", registry.activeTabId(), popup)
            },
            onPopupClosed = { popup ->
                // Detach before registry notifications can re-render another tab.
                (popup.parent as? android.view.ViewGroup)?.removeView(popup)
                val id = views.entries.firstOrNull { it.value === popup }?.key
                if (id != null) {
                    registry.close(id)
                    views.remove(id)
                }
                detachAndDestroy(popup)
                runCatching { renderActiveTab() }
            },
            onPageStateChanged = { page, pageUrl, pageTitle, loading ->
                val id = views.entries.firstOrNull { it.value === page }?.key
                if (id != null) registry.update(id, url = pageUrl, title = pageTitle, isLoading = loading)
                if (page === activeView() && !pageUrl.isNullOrBlank()) address.setText(pageUrl)
            },
            onPageProgressChanged = { page, progress ->
                if (page === activeView()) {
                    pageProgress.progress = progress
                    pageProgress.visibility = if (progress in 0..99) View.VISIBLE else View.GONE
                }
            },
            onPageError = { _, message ->
                Toast.makeText(activity, translate(message), Toast.LENGTH_LONG).show()
            },
            onRendererGone = { page ->
                val id = views.entries.firstOrNull { it.value === page }?.key
                (page.parent as? android.view.ViewGroup)?.removeView(page)
                if (id != null) {
                    views.remove(id)
                    registry.close(id)
                }
                detachAndDestroy(page)
                pageProgress.visibility = View.GONE
                Toast.makeText(activity, translate("توقف محرك الصفحة"), Toast.LENGTH_LONG).show()
                runCatching { renderActiveTab() }
            }
        )

        fun navigate(raw: String) {
            val value = raw.trim()
            if (value.isEmpty()) return
            val candidate = when {
                value.contains("://") -> value
                value.contains(' ') || !value.contains('.') -> "https://www.google.com/search?q=" + Uri.encode(value)
                else -> "https://$value"
            }
            val view = activeView() ?: return
            val decision = engine.load(view, candidate)
            if (!decision.allowed) {
                Toast.makeText(activity, translate(decision.reason ?: "الرابط غير صالح أو غير آمن"), Toast.LENGTH_LONG).show()
            } else {
                address.setText(decision.normalizedUrl.orEmpty())
                address.clearFocus()
                val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                    as? android.view.inputmethod.InputMethodManager
                imm?.hideSoftInputFromWindow(address.windowToken, 0)
            }
        }

        fun iconButton(icon: Int, description: String, parent: LinearLayout, action: () -> Unit): ImageButton {
            val button = ImageButton(activity).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(accent)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = translate(description)
                background = MaterialGlassSurface.drawable(::dp, dark, accent, 13, 0.78f)
                setPadding(dp(9), dp(9), dp(9), dp(9))
                isFocusable = true
                setOnClickListener { action() }
            }
            parent.addView(button, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            })
            return button
        }

        var shieldButton: ImageButton? = null
        shieldButton = iconButton(R.drawable.ic_action_shield, "إعدادات حجب الإعلانات", toolbar) {
            adBlock.enabled = !adBlock.enabled
            adPreferences.edit().putBoolean("download_page_ad_blocker", adBlock.enabled).apply()
            shieldButton?.imageTintList = android.content.res.ColorStateList.valueOf(
                if (adBlock.enabled) accent else muted
            )
            Toast.makeText(
                activity,
                translate(if (adBlock.enabled) "تم تفعيل حجب الإعلانات" else "تم إيقاف حجب الإعلانات"),
                Toast.LENGTH_SHORT
            ).show()
        }.also {
            it.imageTintList = android.content.res.ColorStateList.valueOf(if (adBlock.enabled) accent else muted)
        }

        iconButton(R.drawable.ic_action_back, "رجوع", toolbar) {
            navigateBack()
        }
        iconButton(R.drawable.ic_action_forward, "تقدم", toolbar) {
            activeView()?.let { if (it.canGoForward()) it.goForward() }
        }
        iconButton(R.drawable.ic_action_refresh, "تحديث", toolbar) {
            activeView()?.reload()
        }
        iconButton(R.drawable.ic_action_tabs, "التبويبات", toolbar) {
            val tabs = registry.snapshot()
            val rows = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(4), dp(12), dp(4))
            }
            tabs.forEachIndexed { index, tab ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(4), dp(4), dp(4))
                    background = MaterialGlassSurface.drawable(::dp, dark, accent, 12, 0.42f)
                }
                val label = TextView(activity).apply {
                    val name = tab.title.ifBlank { translate("تبويب") + " " + (index + 1) }
                    text = (if (tab.id == registry.activeTabId()) "● " else "") + name + "\n" + tab.url
                    textSize = 12f
                    maxLines = 2
                    setTextColor(foreground)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    setOnClickListener {
                        registry.select(tab.id)
                        renderActiveTab()
                    }
                }
                row.addView(label, LinearLayout.LayoutParams(0, dp(54), 1f))
                val closeTab = ImageButton(activity).apply {
                    setImageResource(R.drawable.ic_action_close)
                    imageTintList = android.content.res.ColorStateList.valueOf(accent)
                    contentDescription = translate("إغلاق")
                    background = MaterialGlassSurface.drawable(::dp, dark, accent, 10, 0.72f)
                    setPadding(dp(9), dp(9), dp(9), dp(9))
                    setOnClickListener {
                        val view = views[tab.id]
                        // WebView.destroy() must only run after detaching it from its parent.
                        (view?.parent as? android.view.ViewGroup)?.removeView(view)
                        registry.close(tab.id)
                        views.remove(tab.id)
                        detachAndDestroy(view)
                        rows.removeView(row)
                    }
                }
                row.addView(closeTab, LinearLayout.LayoutParams(dp(40), dp(40)))
                rows.addView(row, LinearLayout.LayoutParams(-1, dp(62)).apply {
                    bottomMargin = dp(5)
                })
            }
            val scroll = ScrollView(activity).apply {
                isFillViewport = true
                addView(rows)
            }
            AlertDialog.Builder(activity)
                .setTitle(translate("التبويبات المفتوحة") + " (" + tabs.size + "/12)")
                .setView(scroll)
                .setPositiveButton(translate("تبويب جديد")) { _, _ -> createTab("about:blank") }
                .setNegativeButton(translate("إغلاق"), null)
                .show()
        }
        iconButton(R.drawable.ic_action_download, "التنزيلات", toolbar, onOpenDownloads)
        iconButton(R.drawable.ic_action_close, "إغلاق", toolbar) { dialog.dismiss() }

        address.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP)
            ) {
                navigate(address.text.toString())
                true
            } else false
        }

        iconButton(R.drawable.ic_action_back, "رجوع", navigation) {
            activeView()?.let { if (it.canGoBack()) it.goBack() }
        }
        iconButton(R.drawable.ic_action_forward, "تقدم", navigation) {
            activeView()?.let { if (it.canGoForward()) it.goForward() }
        }
        iconButton(R.drawable.ic_action_refresh, "تحديث", navigation) {
            activeView()?.reload()
        }
        iconButton(R.drawable.ic_action_tabs, "تبويب جديد", navigation) {
            createTab("about:blank")
        }

        registry.addListener { tabs, activeId ->
            val activeTab = tabs.firstOrNull { it.id == activeId }
            val tabTitle = activeTab?.title?.takeIf { it.isNotBlank() }
            title.text = "MARCO RX6  /  " + (tabTitle ?: translate("المتصفح")) + "  ·  " + tabs.size + "/12"
            if (activeTab == null) {
                pageHost.removeAllViews()
                pageProgress.visibility = View.GONE
            } else if (activeView() !== pageHost.getChildAt(0)) {
                renderActiveTab()
            }
        }

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply {
                width = WindowManager.LayoutParams.MATCH_PARENT
                height = WindowManager.LayoutParams.MATCH_PARENT
                dimAmount = 0.28f
            }
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                if (!navigateBack()) dialog.dismiss()
                true
            } else false
        }
        // On Android 13+, predictive/system Back can bypass Dialog key events.
        // Disable automatic cancellation and route the platform callback through
        // the same history/popup-aware handler used by the browser controls.
        dialog.setCancelable(false)
        dialog.setOnDismissListener {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                val dispatcher = platformBackDispatcher
                val callback = platformBackCallback
                if (dispatcher != null && callback != null) {
                    runCatching { dispatcher.unregisterOnBackInvokedCallback(callback) }
                }
                platformBackDispatcher = null
                platformBackCallback = null
            }
            // Detach every WebView before destroy(); Android WebView must not be
            // destroyed while it is still attached to a parent view hierarchy.
            lifecycleObserver?.let { lifecycleOwner?.lifecycle?.removeObserver(it) }
            lifecycleObserver = null
            session.close()
            pageHost.removeAllViews()
            val ownedViews = views.values.toList()
            views.clear()
            ownedViews.forEach(::detachAndDestroy)
        }
        createTab(startUrl)
        dialog.show()
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val dispatcher = dialog.window?.onBackInvokedDispatcher
            val callback = android.window.OnBackInvokedCallback {
                if (!navigateBack()) dialog.dismiss()
            }
            if (dispatcher != null) {
                platformBackDispatcher = dispatcher
                platformBackCallback = callback
                dispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                    callback
                )
            }
        }
        val observer = object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                if (dialog.isShowing) views.values.forEach { runCatching { it.onResume() } }
            }

            override fun onPause(owner: LifecycleOwner) {
                views.values.forEach { runCatching { it.onPause() } }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                if (dialog.isShowing) dialog.dismiss()
                owner.lifecycle.removeObserver(this)
            }
        }
        lifecycleObserver = observer
        lifecycleOwner?.lifecycle?.addObserver(observer)
    }
}
