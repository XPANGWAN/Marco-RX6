package com.marcorx6.library.ui.library

import com.marcorx6.library.R
import com.marcorx6.library.data.Game
import com.marcorx6.library.data.GameLibraryManager
import com.marcorx6.library.data.LibrarySectionCatalog

import com.marcorx6.library.ui.*

import android.content.Context
import android.app.AlertDialog

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

internal class MainLibraryInterfaceController(
    private val context: Context,
    private val setContentView: (View) -> Unit,
    private val darkMode: () -> Boolean,
    private val currentLanguage: () -> String,
    private val dp: (Int) -> Int,
    private val tr: (String) -> String,
    private val rounded: (Int, Int) -> GradientDrawable,
    private val createText: (String, Float, Int, Boolean) -> TextView,
    private val games: () -> List<com.marcorx6.library.data.Game>,
    private var bg: Int,
    private var panel: Int,
    private var red: Int,
    private var white: Int,
    private var gray: Int,
    private val adminSession: () -> Boolean,
    private val getSelected: () -> String,
    private val setSelected: (String) -> Unit,
    private val getSortMode: () -> String,
    private val setSortMode: (String) -> Unit,
    private val setFilters: (LinearLayout) -> Unit,
    private val setCountText: (TextView) -> Unit,
    private val setGameList: (LinearLayout) -> Unit,
    private val renderGames: () -> Unit,
    private val toggleDarkMode: () -> Unit,
    private val showAppearanceSettings: () -> Unit,
    private val showAdvancedFilters: () -> Unit,
    private val showGameDialog: () -> Unit,
    private val showProfile: () -> Unit,
    private val showDownloads: () -> Unit,
    private val showFtpManager: () -> Unit,
    private val showArchiveExtractor: () -> Unit,
    private val loadCover: (ImageView, String, String) -> Unit,
    private val showDetails: (Game) -> Unit,
    private val applyTypography: (View) -> Unit,
    private val applyUnifiedSkin: (View) -> Unit,
    private val applyMotionPreferences: (View) -> Unit,
    private val showNotifications: () -> Unit,
    private val showMessages: () -> Unit,
    private val loadDownloadCount: (Game, (Long) -> Unit) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var searchRenderRunnable: Runnable? = null
    private lateinit var filters: LinearLayout
    private lateinit var countText: TextView
    private lateinit var gameList: LinearLayout
    private var publishAction: View? = null
    private var selected: String
        get() = getSelected()
        set(value) = setSelected(value)
    private var sortMode: String
        get() = getSortMode()
        set(value) = setSortMode(value)
    private var activeDockTab: String = "HOME"
    // Keep the exact home view tree while a discovery list is open. Reusing it
    // preserves scroll offsets, decoded covers and in-flight image requests.
    private var cachedHomeShell: View? = null
    private var discoveryListOpen: Boolean = false
    private var refreshLatestAdditions: (() -> Unit)? = null
    private var refreshMostDownloadedForGame: ((Game) -> Unit)? = null
    private var latestAdditionsSignature: List<String>? = null

    fun restoreHomeIfDiscoveryList(): Boolean {
        if (!discoveryListOpen) return false
        val home = cachedHomeShell ?: return false
        discoveryListOpen = false
        refreshLatestAdditions?.invoke()
        setContentView(home)
        return true
    }

    fun refreshHomeDiscoverySections() {
        if (!discoveryListOpen && activeDockTab == "HOME") {
            refreshLatestAdditions?.invoke()
        }
    }

    fun refreshHomeDownloadCount(game: Game) {
        // The home shell may be temporarily detached behind a discovery list;
        // refresh its retained most-downloaded shelf so it is correct on return.
        refreshMostDownloadedForGame?.invoke(game)
    }

    fun updatePalette(bg: Int, panel: Int, red: Int, white: Int, gray: Int) {
        this.bg = bg
        this.panel = panel
        this.red = red
        this.white = white
        this.gray = gray
    }

    /**
     * Four-column flow layout that keeps each platform chip as a direct TextView child.
     * GameLibraryRenderer relies on direct children to update the active chip state.
     */
    private inner class PlatformGridLayout : LinearLayout(context) {
        private val columns = 4
        private val horizontalGap = dp(5)
        private val verticalGap = dp(6)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = View.MeasureSpec.getSize(widthMeasureSpec)
            val available = (width - paddingLeft - paddingRight -
                horizontalGap * (columns - 1)).coerceAtLeast(0)
            val cellWidth = available / columns
            val rows = (childCount + columns - 1) / columns
            val rowHeights = IntArray(rows)
            val childHeightSpec = if (View.MeasureSpec.getMode(heightMeasureSpec) ==
                View.MeasureSpec.UNSPECIFIED) {
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            } else {
                View.MeasureSpec.makeMeasureSpec(
                    View.MeasureSpec.getSize(heightMeasureSpec),
                    View.MeasureSpec.AT_MOST
                )
            }
            for (index in 0 until childCount) {
                val child = getChildAt(index)
                if (child.visibility == View.GONE) continue
                child.measure(
                    View.MeasureSpec.makeMeasureSpec(cellWidth, View.MeasureSpec.EXACTLY),
                    childHeightSpec
                )
                val row = index / columns
                rowHeights[row] = maxOf(rowHeights[row], child.measuredHeight)
            }
            val contentHeight = rowHeights.sum() +
                (if (rows > 1) verticalGap * (rows - 1) else 0)
            val desiredHeight = paddingTop + contentHeight + paddingBottom
            setMeasuredDimension(
                View.resolveSize(width, widthMeasureSpec),
                View.resolveSize(desiredHeight, heightMeasureSpec)
            )
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val available = (width - paddingLeft - paddingRight -
                horizontalGap * (columns - 1)).coerceAtLeast(0)
            val cellWidth = available / columns
            val rows = (childCount + columns - 1) / columns
            val rowHeights = IntArray(rows)
            for (index in 0 until childCount) {
                val child = getChildAt(index)
                if (child.visibility != View.GONE) {
                    val row = index / columns
                    rowHeights[row] = maxOf(rowHeights[row], child.measuredHeight)
                }
            }
            var y = paddingTop
            for (row in 0 until rows) {
                for (column in 0 until columns) {
                    val index = row * columns + column
                    if (index >= childCount) break
                    val child = getChildAt(index)
                    if (child.visibility == View.GONE) continue
                    val visualColumn = if (layoutDirection == View.LAYOUT_DIRECTION_RTL)
                        columns - 1 - column else column
                    val x = paddingLeft + visualColumn * (cellWidth + horizontalGap)
                    child.layout(x, y, x + cellWidth, y + child.measuredHeight)
                }
                y += rowHeights[row] + verticalGap
            }
        }
    }

    private fun isDarkMode(): Boolean = darkMode()

    /** Reflect asynchronous Blogger permission changes without rebuilding the active screen. */
    fun updateAdminAction() {
        publishAction?.visibility = if (adminSession()) View.VISIBLE else View.GONE
    }

    private fun accentShade(): Int = Color.rgb(
        (Color.red(red) * 0.95f).toInt(),
        (Color.green(red) * 0.95f).toInt(),
        (Color.blue(red) * 0.95f).toInt()
    )

    private fun makeText(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        createText(value, size, color, bold)

    private fun runWhenVisible(view: View, action: () -> Unit) {
        VisibleViewWorkScheduler.watch(view, action)
    }

    private fun loadCoverWhenVisible(image: ImageView, localPath: String, imageUrl: String) {
        VisibleViewWorkScheduler.watch(image) {
            loadCover(image, localPath, imageUrl)
        }
    }

    fun dispose() {
        searchRenderRunnable?.let(mainHandler::removeCallbacks)
        searchRenderRunnable = null
        refreshLatestAdditions = null
        refreshMostDownloadedForGame = null
        latestAdditionsSignature = null
        mainHandler.removeCallbacksAndMessages(null)
    }


    private fun showSmartSearch() {
        val ink = bg
        val accent = red
        val appearance = AppearancePreferencesStore.appearance(context)
        val selectedAccentId = appearance.getString(AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID)
            ?.takeIf { id -> AccentPalette.options.any { it.id == id } } ?: AccentPalette.DEFAULT_ID
        val accentText = AccentPalette.readableAccentText(selectedAccentId, isDarkMode())
        val searchBaseTop = dp(18)
        val searchBaseBottom = dp(18)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            textDirection = if (currentLanguage() == "ar") View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            setPadding(dp(16), searchBaseTop, dp(16), searchBaseBottom)
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(makeText(tr("MARCO  /  البحث الذكي"), 9f, accentText, true))
        titleBlock.addView(makeText(tr("البحث الذكي"), 24f, white, true))
        val back = android.widget.ImageView(context).apply {
            setImageResource(R.drawable.ic_action_back)
            imageTintList = android.content.res.ColorStateList.valueOf(accent)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = tr("رجوع")
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 23) foreground = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(android.graphics.Color.argb(72, Color.red(accent), Color.green(accent), Color.blue(accent))),
                null,
                android.graphics.drawable.ColorDrawable(Color.WHITE)
            )
            setOnClickListener { create() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(titleBlock, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })

        val searchBox = EditText(context).apply {
            hint = tr("اكتب اسم اللعبة أو المنصة أو النوع أو السنة...")
            textSize = 14f
            setSingleLine(true)
            setTextColor(white)
            setHintTextColor(gray)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_action_search, 0, 0, 0)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(accent)
            compoundDrawablePadding = dp(10)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        root.addView(searchBox, LinearLayout.LayoutParams(-1, dp(58)).apply { bottomMargin = dp(12) })
        val count = makeText(tr("ابدأ بكتابة اسم اللعبة للبحث"), 11f, gray, false)
        root.addView(count, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        root.addView(results, LinearLayout.LayoutParams(-1, -2))

        fun renderResults(query: String) {
            results.removeAllViews()
            val matches = GameLibraryManager.filterAndSort(games(), "ALL", query, "", "", "LATEST")
            count.text = if (query.isBlank()) tr("جميع الألعاب") + " • " + matches.size
                else matches.size.toString() + " " + tr("نتيجة")
            if (matches.isEmpty()) {
                results.addView(makeText(tr("لم يتم العثور على ألعاب مطابقة"), 14f, gray, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(48), dp(12), dp(48))
                })
                // Empty-state views are created after the search screen's first skin pass.
                applyUnifiedSkin(results)
                return
            }
            matches.forEach { game ->
                val slot = FrameLayout(context).apply { minimumHeight = dp(110) }
                val buildCard = {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    background = MaterialGlassSurface.drawable(
                        dp = dp,
                        darkMode = isDarkMode(),
                        accent = red,
                        cornerRadius = 17,
                        strength = 0.92f
                    )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { showDetails(game) }
                }
                val cover = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = rounded(ink, 12)
                }
                if (game.coverUrl.isNotBlank() || game.coverLocalPath.isNotBlank()) {
                    loadCoverWhenVisible(cover, game.coverLocalPath, game.coverUrl)
                } else {
                    cover.setImageResource(com.marcorx6.library.R.drawable.ic_game_cover_placeholder)
                    cover.imageTintList = android.content.res.ColorStateList.valueOf(red)
                    cover.scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                val coverFrame = FrameLayout(context).apply {
                    background = rounded(ink, 12)
                    clipToOutline = true
                    addView(cover, FrameLayout.LayoutParams(-1, -1))
                }
                val languageLabel = GameLanguageBadge.resolve(game)
                if (GameLibraryManager.normalizePlatform(game.platform) != null && languageLabel.isNotBlank()) {
                    val languageBadge = TextView(context).apply {
                        text = languageLabel
                        textSize = 8f
                        setTextColor(AccentPalette.foregroundForColor(red))
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        gravity = Gravity.CENTER
                        setPadding(dp(6), dp(3), dp(6), dp(3))
                        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                            intArrayOf(red, accentShade())).apply {
                            cornerRadius = dp(7).toFloat()
                        }
                    }
                    coverFrame.addView(
                        languageBadge,
                        FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                            rightMargin = dp(4)
                            bottomMargin = dp(4)
                        }
                    )
                }
                card.addView(coverFrame, LinearLayout.LayoutParams(dp(68), dp(88)))
                val details = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(6), 0)
                }
                details.addView(makeText(game.name, 14f, white, true).apply { maxLines = 2 })
                val metadata = listOf(game.platform, game.genre, game.releaseYear)
                    .filter { it.isNotBlank() }.joinToString("  •  ")
                details.addView(makeText(metadata, 10f, gray, false).apply {
                    maxLines = 2
                    setPadding(0, dp(5), 0, 0)
                })
                card.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                slot.addView(card, FrameLayout.LayoutParams(-1, -2))
                // Search cards are built lazily after the initial screen skin pass.
                // Apply the selected palette now, without tinting the game's cover artwork.
                applyUnifiedSkin(card)
                }
                runWhenVisible(slot) { buildCard() }
                results.addView(slot, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(9)
                })
            }
        }
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                // Debounce rapid typing so filtering and rebuilding result cards happen
                // only after the user pauses, rather than once for every keystroke.
                searchRenderRunnable?.let(mainHandler::removeCallbacks)
                val query = s?.toString().orEmpty()
                val pendingRender = Runnable {
                    if (searchBox.isAttachedToWindow) renderResults(query)
                }
                searchRenderRunnable = pendingRender
                mainHandler.postDelayed(pendingRender, 180L)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        renderResults("")
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root, ViewGroup.LayoutParams(-1, -2))
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val safeTop = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.statusBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            ).top
            val safeBottom = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.navigationBars() or
                    androidx.core.view.WindowInsetsCompat.Type.mandatorySystemGestures()
            ).bottom
            root.setPadding(dp(16), searchBaseTop, dp(16), searchBaseBottom + safeBottom)
            insets
        }
        applyTypography(scroll)
        setContentView(scroll)
        androidx.core.view.ViewCompat.requestApplyInsets(scroll)
        applyUnifiedSkin(scroll)
        applyMotionPreferences(scroll)
        searchBox.requestFocus()
    }

    private fun showFullScreenSections() {
        val ink = bg
        val silver = if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(43, 47, 55)
        val snapshot = games()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(16), dp(12), dp(16), dp(20))
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = ImageView(context).apply {
            setImageResource(R.drawable.ic_action_back)
            imageTintList = android.content.res.ColorStateList.valueOf(red)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = tr("رجوع")
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 23) foreground = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(android.graphics.Color.argb(72, Color.red(red), Color.green(red), Color.blue(red))),
                null,
                android.graphics.drawable.ColorDrawable(Color.WHITE)
            )
            setOnClickListener { create() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(makeText(tr("المنصات"), 23f, silver, true), LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(14)
        })
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
        root.addView(makeText(tr("اختر المنصة لعرض ألعابها مباشرة"), 13f, gray, false),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val cards = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val platformOrder = listOf(
            "PS1", "PS2", "PS2_ARABIC", "PS3", "PS3_ARABIC",
            "PS4", "PS5", "BLOG"
        )
        val platformRows = platformOrder.mapNotNull { platform ->
            val count = snapshot.count { game ->
                (GameLibraryManager.normalizePlatform(game.platform) ?: game.platform.trim())
                    .equals(platform, ignoreCase = true)
            }
            val label = when (platform) {
                "PS3_ARABIC" -> "PS3 ARABIC"
                "PS2_ARABIC" -> "PS2 ARABIC"
                else -> platform
            }
            Triple(platform, label, count)
        } + listOf("FAVORITES").map { key ->
            val count = snapshot.count { it.isFavorite }
            Triple(key, tr("المفضلة"), count)
        }

        platformRows.forEach { (key, label, count) ->
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(17), dp(17), dp(17), dp(17))
                background = MaterialGlassSurface.drawable(
                    dp = dp,
                    darkMode = isDarkMode(),
                    accent = red,
                    cornerRadius = 18,
                    strength = 0.92f
                )
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    // Open the selected platform's game list directly; skip the
                    // intermediate subcategory screen while keeping catalog data intact.
                    selected = key
                    showFullScreenCategory(key, label)
                }
            }
            val info = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            info.addView(makeText(label, 17f, silver, true))
            info.addView(makeText("$count " + tr("لعبة"), 11f, gray, false).apply {
                setPadding(0, dp(5), 0, 0)
            })
            item.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_action_chevron)
                imageTintList = android.content.res.ColorStateList.valueOf(silver)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = tr("فتح القسم")
            }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(8) })
            cards.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(11) })
        }
        root.addView(cards, LinearLayout.LayoutParams(-1, -2))
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root, ViewGroup.LayoutParams(-1, -2))
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val safeBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.mandatorySystemGestures()).bottom
            root.setPadding(dp(16), dp(12), dp(16), dp(20) + safeBottom)
            insets
        }
        applyTypography(scroll)
        setContentView(scroll)
        ViewCompat.requestApplyInsets(scroll)
        applyUnifiedSkin(scroll)
        applyMotionPreferences(scroll)
    }



    private fun showMoreMenu() {
        val titleColor = if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(43, 47, 55)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(6))
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle(tr("المزيد"))
            .setView(content)
            .setNegativeButton(tr("إغلاق"), null)
            .create()

        fun addDestination(iconRes: Int, title: String, action: () -> Unit) {
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
                background = MaterialGlassSurface.drawable(
                    dp = dp,
                    darkMode = isDarkMode(),
                    accent = red,
                    cornerRadius = 16,
                    strength = 0.94f
                )
                isClickable = true
                isFocusable = true
                contentDescription = tr(title)
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
            }
            item.addView(ImageView(context).apply {
                setImageResource(iconRes)
                imageTintList = android.content.res.ColorStateList.valueOf(red)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = null
            }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(13) })
            item.addView(makeText(tr(title), 15f, titleColor, true),
                LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_action_chevron)
                imageTintList = android.content.res.ColorStateList.valueOf(red)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = tr("فتح")
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            content.addView(item, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(9)
            })
        }

        addDestination(R.drawable.ic_nav_tools, "الأدوات", ::showToolsHub)
        addDestination(R.drawable.ic_action_notifications, "الإشعارات", showNotifications)
        addDestination(R.drawable.ic_nav_messages, "الرسائل", showMessages)
        addDestination(R.drawable.ic_nav_profile, "حسابي", showProfile)

        dialog.show()
        dialog.window?.setBackgroundDrawable(
            MaterialGlassSurface.drawable(
                dp = dp,
                darkMode = isDarkMode(),
                accent = red,
                cornerRadius = 20,
                strength = 1.04f
            )
        )
    }

    private fun showToolsHub() {
        val titleColor = if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(43, 47, 55)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(6))
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle(tr("الأدوات"))
            .setView(content)
            .setNegativeButton(tr("إغلاق"), null)
            .create()

        fun addTool(iconRes: Int, title: String, description: String, action: () -> Unit) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
                background = MaterialGlassSurface.drawable(
                    dp = dp,
                    darkMode = isDarkMode(),
                    accent = red,
                    cornerRadius = 16,
                    strength = 0.94f
                )
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
            }
            card.addView(ImageView(context).apply {
                setImageResource(iconRes)
                imageTintList = android.content.res.ColorStateList.valueOf(red)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = tr(title)
            }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(13) })
            val labels = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(makeText(tr(title), 15f, titleColor, true))
                addView(makeText(tr(description), 11f, gray, false).apply {
                    setPadding(0, dp(4), 0, 0)
                })
            }
            card.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_action_chevron)
                imageTintList = android.content.res.ColorStateList.valueOf(red)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = tr("فتح")
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(8) })
            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        addTool(
            R.drawable.ic_ftp_folder,
            "مدير ملفات FTP",
            "تصفح وانقل ملفات PS4 وPS5",
            showFtpManager
        )
        addTool(
            R.drawable.ic_archive_box,
            "فك ضغط الملفات",
            "ZIP و7Z وRAR والملفات المقسمة",
            showArchiveExtractor
        )
        dialog.show()
        dialog.window?.setBackgroundDrawable(
            MaterialGlassSurface.drawable(
                dp = dp,
                darkMode = isDarkMode(),
                accent = red,
                cornerRadius = 20,
                strength = 1.04f
            )
        )
    }

    private fun showCategoryPlatforms(sectionId: String, title: String) {
        val appearance = AppearancePreferencesStore.appearance(context)
        val selectedAccentId = appearance.getString(AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID)
            ?.takeIf { id -> AccentPalette.options.any { it.id == id } } ?: AccentPalette.DEFAULT_ID
        val accentText = AccentPalette.readableAccentText(selectedAccentId, isDarkMode())
        val snapshot = games()
        val available = LibrarySectionCatalog.platforms.filter { platform ->
            platform.sections.any { it.id == sectionId }
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(16), dp(14), dp(16), dp(22))
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_action_back)
            imageTintList = android.content.res.ColorStateList.valueOf(red)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = tr("رجوع")
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 23) foreground = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(android.graphics.Color.argb(72, Color.red(red), Color.green(red), Color.blue(red))),
                null,
                android.graphics.drawable.ColorDrawable(Color.WHITE)
            )
            setOnClickListener { create() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(makeText(title, 21f, if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(43, 47, 55), true),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        root.addView(makeText(tr("اختر المنصة"), 12f, gray, false),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        available.forEach { platform ->
            val count = snapshot.count { LibrarySectionCatalog.matchesSection(it, platform.id, sectionId) }
            val platformTitle = when (platform.id) {
                "PS2_ARABIC" -> "PS2 ARABIC"
                "PS3_ARABIC" -> "PS3 ARABIC"
                else -> platform.id
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(15), dp(16), dp(15))
                background = MaterialGlassSurface.drawable(
                    dp = dp,
                    darkMode = isDarkMode(),
                    accent = red,
                    cornerRadius = 17,
                    strength = 0.92f
                )
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    showFullScreenCategory(
                        LibrarySectionCatalog.sectionKey(platform.id, sectionId),
                        "$platformTitle • $title"
                    )
                }
            }
            card.addView(makeText(platformTitle, 15f, if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(43, 47, 55), true),
                LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(makeText(count.toString(), 12f, gray, true))
            card.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_action_chevron)
                imageTintList = android.content.res.ColorStateList.valueOf(red)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = tr("فتح القسم")
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(8) })
            root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root, ViewGroup.LayoutParams(-1, -2))
        }
        applyTypography(scroll)
        setContentView(scroll)
        applyUnifiedSkin(scroll)
        applyMotionPreferences(scroll)
    }

    private fun showPlatformSections(platformId: String) {
        val platform = LibrarySectionCatalog.platforms.firstOrNull { it.id == platformId } ?: return
        val platformTitle = when (platform.id) {
            "PS2_ARABIC" -> "PS2 ARABIC"
            "PS3_ARABIC" -> "PS3 ARABIC"
            else -> platform.id
        }
        val ink = bg
        val silver = if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(43, 47, 55)
        val snapshot = games()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(16), dp(12), dp(16), dp(20))
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(context).apply {
            text = tr("رجوع إلى المنصات")
            textSize = 12f
            setTextColor(silver)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = rounded(panel, 14)
            isClickable = true
            isFocusable = true
            setOnClickListener { showFullScreenSections() }
        }
        header.addView(back)
        header.addView(makeText(platformTitle, 22f, silver, true), LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(12)
        })
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
        root.addView(makeText(tr("اختر القسم الفرعي"), 13f, gray, false),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val cards = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        platform.sections.forEach { subsection ->
            val count = snapshot.count { LibrarySectionCatalog.matchesSection(it, platform.id, subsection.id) }
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(17), dp(16), dp(17), dp(16))
                background = MaterialGlassSurface.drawable(
                    dp = dp,
                    darkMode = isDarkMode(),
                    accent = red,
                    cornerRadius = 18,
                    strength = 0.92f
                )
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    showFullScreenCategory(
                        LibrarySectionCatalog.sectionKey(platform.id, subsection.id),
                        platformTitle + " • " + subsection.title
                    )
                }
            }
            val sectionIcon = when (subsection.id) {
                "games", "arabic" -> R.drawable.ic_section_games
                "themes" -> R.drawable.ic_section_themes
                "apps", "emulators" -> R.drawable.ic_nav_tools
                "save_data" -> R.drawable.ic_section_save_data
                else -> R.drawable.ic_section_games
            }
            item.addView(ImageView(context).apply {
                setImageResource(sectionIcon)
                imageTintList = android.content.res.ColorStateList.valueOf(red)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = subsection.title
            }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(11) })
            item.addView(makeText(subsection.title, 15f, silver, true),
                LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(makeText(count.toString(), 12f, gray, true))
            item.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_action_chevron)
                imageTintList = android.content.res.ColorStateList.valueOf(silver)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = tr("فتح القسم")
            }, LinearLayout.LayoutParams(dp(25), dp(25)).apply { marginStart = dp(8) })
            cards.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        root.addView(cards, LinearLayout.LayoutParams(-1, -2))
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root, ViewGroup.LayoutParams(-1, -2))
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val safeBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.mandatorySystemGestures()).bottom
            root.setPadding(dp(16), dp(12), dp(16), dp(20) + safeBottom)
            insets
        }
        applyTypography(scroll)
        setContentView(scroll)
        ViewCompat.requestApplyInsets(scroll)
        applyUnifiedSkin(scroll)
        applyMotionPreferences(scroll)
    }

    fun openCategoryFromSection(category: String, title: String) = showFullScreenCategory(category, title)

    private fun showFullScreenCategory(category: String, title: String) {
        selected = category
        val ink = bg
        val silver = if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(43, 47, 55)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(14), dp(10), dp(14), dp(18))
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(context).apply {
            text = tr("رجوع إلى المنصات")
            textSize = 12f
            setTextColor(silver)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = rounded(panel, 14)
            isClickable = true
            isFocusable = true
            setOnClickListener { selected = "ALL"; showFullScreenSections() }
        }
        header.addView(back)
        header.addView(makeText(title, 20f, silver, true), LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(12)
        })
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(13) })

        val sectionFilters = LinearLayout(context).apply { visibility = View.GONE }
        val sectionCount = makeText("0 " + tr("لعبة"), 11f, gray, true)
        val sectionGames = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // BLOG's excess bottom space is removed at the category container; keep only safe system inset.
            val bottomGap = if (category.equals("BLOG", ignoreCase = true)) 0 else dp(18)
            setPadding(0, dp(4), 0, bottomGap)
        }
        setFilters(sectionFilters)
        setCountText(sectionCount)
        setGameList(sectionGames)
        renderGames()
        root.addView(sectionCount, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        })
        root.addView(sectionGames, LinearLayout.LayoutParams(-1, -2))
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(root, ViewGroup.LayoutParams(-1, -2))
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val safeTop = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()).top
            val safeBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.mandatorySystemGestures()).bottom
            val contentBottomGap = if (category.equals("BLOG", ignoreCase = true)) 0 else dp(18)
            root.setPadding(dp(14), dp(10), dp(14), contentBottomGap + safeBottom)
            insets
        }
        applyTypography(scroll)
        setContentView(scroll)
        ViewCompat.requestApplyInsets(scroll)
        applyUnifiedSkin(scroll)
        applyMotionPreferences(scroll)
    }

    fun create() {
        discoveryListOpen = false
        // Home always opens on ALL. The saved Favorite Platform preference is
        // managed separately in Settings and is never changed by this temporary filter.
        selected = "ALL"
        activeDockTab = "HOME"
        // MARCO visual system: charcoal surfaces with brushed-silver accents.
        val silver = if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(43, 47, 55)
        val muted = gray
        val ink = bg
        val glass = panel
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            textDirection = if (currentLanguage() == "ar") View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            setPadding(dp(12), dp(8), dp(12), dp(18))
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            // Allow the featured backdrop to bleed beyond the content padding.
            clipChildren = false
            clipToPadding = false
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safeTop = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            ).top
            val safeBottom = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or
                    WindowInsetsCompat.Type.mandatorySystemGestures()
            ).bottom
            view.setPadding(dp(12), dp(8), dp(12), dp(18) + safeBottom)
            insets
        }

        // The shared application bar now owns the brand. Keep the home page focused
        // on game content; do not duplicate the old MARCO/library title or actions.

        // Featured cover-flow sits above platform filters and uses only real library entries.
        val featuredPlatforms = setOf("PS5", "PS4", "PS3", "PS2")
        val featuredGroups = games()
            .mapNotNull { game ->
                val platform = GameLibraryManager.normalizePlatform(game.platform)
                if (platform in featuredPlatforms) platform to game else null
            }
            .groupBy({ it.first }, { it.second })
        // Keep the featured row deterministic and include up to three real PS5 titles
        // whenever they exist in the locally available library.
        val popularByPlatform = listOf("PS5", "PS4", "PS3", "PS2").flatMap { platform ->
            featuredGroups[platform].orEmpty()
                .sortedWith(compareByDescending<Game> { it.isFavorite }.thenBy { it.name.lowercase() })
                .take(3)
        }
        if (popularByPlatform.isNotEmpty()) {
            // Featured content gets a clear Material 3 section header rather than a
            // plain floating title. The glass panel, icon tile and accent edge make
            // the redesigned hierarchy immediately visible without changing content.
            val popularHeader = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = null
                elevation = 0f
            }
            val featuredIcon = ImageView(context).apply {
                setImageResource(R.drawable.ic_section_games)
                imageTintList = android.content.res.ColorStateList.valueOf(red)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = null
            }
            popularHeader.addView(featuredIcon, LinearLayout.LayoutParams(dp(26), dp(26)))
            val featuredTitles = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(4), 0)
            }
            featuredTitles.addView(makeText(tr("الألعاب الأكثر شعبية"), 20f, silver, true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            popularHeader.addView(featuredTitles, LinearLayout.LayoutParams(0, -2, 1f))
            // One section owns the entire featured header and carousel. The blurred
            // artwork is attached to this outer container, never to the carousel frame.
            val popularSection = FrameLayout(context).apply {
                // The featured backdrop must blend into the page instead of looking
                // like artwork trapped inside a rounded rectangular panel.
                background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                // Let only the backdrop extend beyond the content column horizontally.
                // Its own clip still constrains the blur; top and bottom remain unchanged.
                clipToOutline = false
                clipChildren = false
                clipToPadding = false
            }
            val popularContent = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            popularContent.addView(popularHeader, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(8)
                bottomMargin = dp(4)
            })

            val popularBackdrop = SoftBlurImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                // Keep the artwork atmospheric rather than letting it compete with
                // the featured covers. Older Android versions rely on the stronger
                // scrim below because RenderEffect is available only on Android 12+.
                alpha = if (android.os.Build.VERSION.SDK_INT >= 31) 0.34f else 0.20f
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                        dp(30).toFloat(), dp(30).toFloat(),
                        android.graphics.Shader.TileMode.CLAMP
                    ))
                    // Prevent the blur kernel from painting outside the ImageView's
                    // own fixed bounds before the parent edge fade is applied.
                    outlineProvider = android.view.ViewOutlineProvider.BOUNDS
                    clipToOutline = true
                }
            }
            // Restore the original RenderEffect blur and four-edge alpha mask.
            // The only visual adjustment is a wider fade so the blur blends beyond
            // the viewport edges without exposing a rectangular boundary.
            val popularBackdropClip = object : FrameLayout(context) {
                private val maskPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                private val edgeFade = dp(112).toFloat()

                override fun dispatchDraw(canvas: android.graphics.Canvas) {
                    val w = width.toFloat()
                    val h = height.toFloat()
                    if (w <= 0f || h <= 0f) {
                        super.dispatchDraw(canvas)
                        return
                    }
                    val fadeX = (edgeFade / w).coerceAtMost(0.48f)
                    val fadeY = (edgeFade / h).coerceAtMost(0.48f)
                    val horizontal = android.graphics.LinearGradient(
                        0f, 0f, w, 0f,
                        intArrayOf(Color.TRANSPARENT, Color.WHITE, Color.WHITE, Color.TRANSPARENT),
                        floatArrayOf(0f, fadeX, 1f - fadeX, 1f),
                        android.graphics.Shader.TileMode.CLAMP
                    )
                    val vertical = android.graphics.LinearGradient(
                        0f, 0f, 0f, h,
                        intArrayOf(Color.TRANSPARENT, Color.WHITE, Color.WHITE, Color.TRANSPARENT),
                        floatArrayOf(0f, fadeY, 1f - fadeY, 1f),
                        android.graphics.Shader.TileMode.CLAMP
                    )
                    val save = canvas.saveLayer(0f, 0f, w, h, null)
                    super.dispatchDraw(canvas)
                    maskPaint.shader = android.graphics.ComposeShader(
                        horizontal, vertical, android.graphics.PorterDuff.Mode.MULTIPLY
                    )
                    maskPaint.xfermode = android.graphics.PorterDuffXfermode(
                        android.graphics.PorterDuff.Mode.DST_IN
                    )
                    canvas.drawRect(0f, 0f, w, h, maskPaint)
                    maskPaint.xfermode = null
                    maskPaint.shader = null
                    canvas.restoreToCount(save)
                }
            }.apply {
                background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                // A bounds outline clips the GPU RenderEffect itself, not just the
                // child view's layout box, preventing blur spill when a lower card is selected.
                outlineProvider = android.view.ViewOutlineProvider.BOUNDS
                clipToOutline = true
                clipChildren = true
                clipToPadding = true
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
            }
            popularBackdropClip.addView(popularBackdrop, FrameLayout.LayoutParams(-1, -1))
            popularSection.addView(
                popularBackdropClip,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ).apply {
                    // Extend the fade past the page's side inset so no empty strip
                    // remains at either screen edge. Do not change vertical bounds.
                    val horizontalBleed = dp(128)
                    leftMargin = -horizontalBleed
                    rightMargin = -horizontalBleed
                }
            )
            val popularStage = FrameLayout(context).apply {
                background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                clipChildren = false
                clipToPadding = false
            }
            val popularScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                clipChildren = false
                clipToPadding = false
                overScrollMode = View.OVER_SCROLL_NEVER
                background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                setPadding(dp(12), dp(6), dp(12), dp(8))
            }
            val popularTrack = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            val popularCards = mutableListOf<View>()
            var activePopularIndex = -1

            // Build a restrained 3D cover-flow: the centered game rises forward,
            // while neighboring covers turn away with perspective and softer depth.
            fun updatePopularDepth() {
                if (popularScroll.width <= 0) return
                val viewportCenter = popularScroll.scrollX +
                    (popularScroll.width / 2f) - popularScroll.paddingLeft
                var nearestIndex = -1
                var nearestDistance = Float.MAX_VALUE
                popularCards.forEachIndexed { index, card ->
                    if (card.width <= 0) return@forEachIndexed
                    val cardCenter = card.left + card.width / 2f
                    val relative = ((cardCenter - viewportCenter) / card.width.toFloat())
                        .coerceIn(-1.35f, 1.35f)
                    val distance = kotlin.math.abs(cardCenter - viewportCenter)
                    if (distance < nearestDistance) {
                        nearestDistance = distance
                        nearestIndex = index
                    }
                    val depth = kotlin.math.abs(relative).coerceIn(0f, 1f)
                    card.pivotX = card.width / 2f
                    card.pivotY = card.height * 0.48f
                    card.cameraDistance = dp(1400).toFloat()
                    card.rotationY = 0f
                    card.rotationX = 0f
                    card.scaleX = 1f - depth * 0.045f
                    card.scaleY = 1f - depth * 0.045f
                    card.translationY = depth * dp(4).toFloat() - (1f - depth) * dp(2).toFloat()
                    card.translationZ = (dp(4) * (1f - depth))
                    card.elevation = (dp(5) + dp(4) * (1f - depth)).toFloat()
                    card.alpha = 1f - depth * 0.08f
                }
                // Keep the backdrop image fixed while the finger is moving. Loading
                // every intermediate cover causes async requests to race and makes the
                // blurred artwork appear to stretch or jump during horizontal dragging.
            }

            popularByPlatform.forEachIndexed { index, game ->
                // A layered shell gives the featured cover a raised-card silhouette.
                // Its metallic edge follows the selected app accent; cover artwork stays untouched.
                val card = FrameLayout(context).apply {
                    clipChildren = false
                    clipToPadding = false
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { showDetails(game) }
                }
                val surface = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    // Covers float directly over the ambient backdrop. Keep the
                    // card shell transparent: no metallic stroke, panel border or box.
                    setPadding(0, 0, 0, dp(7))
                    background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                    elevation = 0f
                }
                card.addView(surface, FrameLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(6)
                })
                val cover = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = rounded(ink, 15)
                    clipToOutline = true
                }
                if (game.coverUrl.isNotBlank() || game.coverLocalPath.isNotBlank()) {
                    loadCover(cover, game.coverLocalPath, game.coverUrl)
                } else {
                    cover.setImageResource(com.marcorx6.library.R.drawable.ic_game_cover_placeholder)
                    cover.scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                val coverFrame = FrameLayout(context).apply {
                    background = rounded(ink, 12)
                    clipToOutline = true
                    addView(cover, FrameLayout.LayoutParams(-1, -1))
                }
                val languageLabel = GameLanguageBadge.resolve(game)
                if (languageLabel.isNotBlank()) {
                    val languageBadge = TextView(context).apply {
                        text = languageLabel
                        textSize = 9f
                        // Keep the language label readable against every selected
                        // primary accent, including light and saturated palettes.
                        setTextColor(AccentPalette.foregroundForColor(red))
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        gravity = Gravity.CENTER
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                        background = GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(red, accentShade())
                        ).apply {
                            cornerRadius = dp(8).toFloat()
                                }
                        elevation = dp(5).toFloat()
                    }
                    coverFrame.addView(
                        languageBadge,
                        FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                            bottomMargin = dp(12)
                        }
                    )
                }
                surface.addView(coverFrame, LinearLayout.LayoutParams(dp(184), dp(244)))
                surface.addView(makeText(game.name, 13f, silver, true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setPadding(dp(4), dp(6), dp(4), dp(1))
                }, LinearLayout.LayoutParams(dp(184), -2))
                surface.addView(makeText(GameLibraryManager.normalizePlatform(game.platform) ?: game.platform,
                    10f, muted, true).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(-1, -2))
                popularTrack.addView(card, LinearLayout.LayoutParams(dp(212), -2).apply {
                    // Compact cards keep the centered cover prominent without oversized frames.
                    marginStart = dp(5)
                    marginEnd = dp(5)
                })
                popularCards.add(card)
            }
            popularScroll.addView(popularTrack)
            popularStage.addView(popularScroll, FrameLayout.LayoutParams(-1, dp(334), Gravity.CENTER))
            var popularSnapRunnable: Runnable? = null
            var popularSnapInProgress = false
            var popularFingerDown = false
            fun showPopularBackdrop(index: Int) {
                if (index !in popularByPlatform.indices || index == activePopularIndex) return
                activePopularIndex = index
                val selectedGame = popularByPlatform[index]
                popularBackdrop.scaleType = ImageView.ScaleType.CENTER_CROP
                if (selectedGame.coverUrl.isNotBlank() || selectedGame.coverLocalPath.isNotBlank()) {
                    loadCover(popularBackdrop, selectedGame.coverLocalPath, selectedGame.coverUrl)
                } else {
                    popularBackdrop.setImageResource(com.marcorx6.library.R.drawable.ic_game_cover_placeholder)
                    popularBackdrop.scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
            }

            fun snapPopularToNearest() {
                if (popularCards.isEmpty() || popularScroll.width == 0) return
                val viewportCenter = popularScroll.scrollX +
                    (popularScroll.width / 2f) - popularScroll.paddingLeft
                val nearest = popularCards.minByOrNull { card ->
                    kotlin.math.abs((card.left + card.width / 2f) - viewportCenter)
                } ?: return
                val target = nearest.left + nearest.width / 2 -
                    (popularScroll.width / 2 - popularScroll.paddingLeft)
                val maxScroll = (popularTrack.width + popularScroll.paddingLeft +
                    popularScroll.paddingRight - popularScroll.width).coerceAtLeast(0)
                val destination = target.coerceIn(0, maxScroll)
                if (kotlin.math.abs(destination - popularScroll.scrollX) <= dp(8)) {
                    showPopularBackdrop(popularCards.indexOf(nearest))
                    return
                }
                // Ignore scroll callbacks generated by our own settling animation;
                // otherwise each callback can restart smoothScrollTo and create jitter.
                popularSnapInProgress = true
                popularScroll.smoothScrollTo(destination, 0)
                popularScroll.postDelayed({
                    popularSnapInProgress = false
                    val settledCenter = popularScroll.scrollX +
                        (popularScroll.width / 2f) - popularScroll.paddingLeft
                    val settledIndex = popularCards.indices.minByOrNull { index ->
                        kotlin.math.abs(
                            (popularCards[index].left + popularCards[index].width / 2f) - settledCenter
                        )
                    } ?: -1
                    showPopularBackdrop(settledIndex)
                }, 360L)
            }
            popularScroll.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        popularFingerDown = true
                        popularSnapInProgress = false
                        popularSnapRunnable?.let(mainHandler::removeCallbacks)
                    }
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        popularFingerDown = false
                    }
                }
                false
            }
            popularScroll.setOnScrollChangeListener { _, _, _, _, _ ->
                updatePopularDepth()
                if (popularSnapInProgress || popularFingerDown) return@setOnScrollChangeListener
                popularSnapRunnable?.let(mainHandler::removeCallbacks)
                val pendingSnap = Runnable {
                    if (!popularFingerDown && !popularSnapInProgress) snapPopularToNearest()
                }
                popularSnapRunnable = pendingSnap
                // Do not switch the blurred cover during slow drags or fling frames.
                // Wait until horizontal motion has genuinely stopped.
                mainHandler.postDelayed(pendingSnap, 440L)
            }
            popularContent.addView(popularStage, LinearLayout.LayoutParams(-1, dp(334)).apply {
                bottomMargin = dp(8)
            })
            popularSection.addView(popularContent, FrameLayout.LayoutParams(-1, -2))
            root.addView(popularSection, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            })
            popularScroll.post {
                if (popularCards.isEmpty()) return@post
                val sideInset = ((popularScroll.width - popularCards.first().width) / 2)
                    .coerceAtLeast(dp(12))
                popularScroll.setPadding(sideInset, dp(8), sideInset, dp(12))
                // Start on a middle entry so neighboring covers are visible on BOTH sides.
                val initial = popularCards[popularCards.size / 2]
                val initialTarget = initial.left + initial.width / 2 -
                    (popularScroll.width / 2 - popularScroll.paddingLeft)
                val maxScroll = (popularTrack.width + popularScroll.paddingLeft +
                    popularScroll.paddingRight - popularScroll.width).coerceAtLeast(0)
                popularScroll.scrollTo(initialTarget.coerceIn(0, maxScroll), 0)
                popularTrack.post {
                    updatePopularDepth()
                    val center = popularScroll.scrollX +
                        (popularScroll.width / 2f) - popularScroll.paddingLeft
                    val initialIndex = popularCards.indices.minByOrNull { index ->
                        kotlin.math.abs(
                            (popularCards[index].left + popularCards[index].width / 2f) - center
                        )
                    } ?: -1
                    showPopularBackdrop(initialIndex)
                }
            }
        }


        // Cross-platform discovery shelves: never inherit the selected platform filter.
        val discoveryGames = games().filter { GameLibraryManager.normalizePlatform(it.platform) != null }
            .distinctBy { it.bloggerPostId.ifBlank { it.name + "|" + it.platform } }
        fun openDiscoveryList(title: String, items: List<Game>, counts: Map<String, Long>? = null) {
            val screen = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val heading = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                setPadding(dp(14), dp(12), dp(14), dp(10))
            }
            heading.addView(TextView(context).apply {
                text = tr("رجوع"); textSize = 12f; setTextColor(silver)
                setPadding(dp(12), dp(9), dp(12), dp(9)); background = rounded(panel, 12)
                isClickable = true; setOnClickListener { restoreHomeIfDiscoveryList() }
            })
            heading.addView(makeText(tr(title), 19f, silver, true), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            screen.addView(heading, LinearLayout.LayoutParams(-1, -2))
            screen.addView(makeText(items.size.toString() + " " + tr("لعبة"), 11f, gray, false).apply {
                setPadding(dp(16), 0, dp(16), dp(10))
            })
            val scroll = ScrollView(context).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
            val content = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                setPadding(dp(14), 0, dp(14), dp(20))
            }
            scroll.addView(content, ViewGroup.LayoutParams(-1, -2))
            screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            var rendered = 0
            val batchSize = 14
            fun appendBatch() {
                val endIndex = minOf(rendered + batchSize, items.size)
                for (index in rendered until endIndex) {
                    val game = items[index]
                    val item = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                        background = rounded(panel, 14); setPadding(dp(9), dp(9), dp(9), dp(9))
                        isClickable = true; isFocusable = true; setOnClickListener { showDetails(game) }
                    }
                    if (counts != null) item.addView(TextView(context).apply {
                        text = (index + 1).toString(); textSize = 29f
                        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                        setTextColor(if (index == 0) Color.rgb(52, 211, 153) else silver); gravity = Gravity.CENTER
                    }, LinearLayout.LayoutParams(dp(42), dp(64)).apply { marginEnd = dp(8) })
                    val coverFrame = FrameLayout(context).apply { background = rounded(ink, 9); clipToOutline = true }
                    val cover = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = game.name }
                    if (game.coverUrl.isNotBlank() || game.coverLocalPath.isNotBlank()) loadCoverWhenVisible(cover, game.coverLocalPath, game.coverUrl)
                    else cover.setImageResource(R.drawable.ic_game_cover_placeholder)
                    coverFrame.addView(cover, FrameLayout.LayoutParams(-1, -1))
                    item.addView(coverFrame, LinearLayout.LayoutParams(dp(76), dp(98)).apply { marginEnd = dp(11) })
                    val info = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    info.addView(makeText(game.name, 13f, silver, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                    val badges = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(7), 0, dp(4)) }
                    badges.addView(TextView(context).apply {
                        text = GameLibraryManager.normalizePlatform(game.platform) ?: game.platform
                        textSize = 9f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        setTextColor(AccentPalette.foregroundForColor(red)); setPadding(dp(7), dp(4), dp(7), dp(4)); background = rounded(red, 8)
                    })
                    val language = GameLanguageBadge.resolve(game)
                    if (language.isNotBlank()) badges.addView(TextView(context).apply {
                        text = language; textSize = 9f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        setTextColor(AccentPalette.foregroundForColor(red)); setPadding(dp(7), dp(4), dp(7), dp(4)); background = rounded(red, 8)
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
                    info.addView(badges)
                    if (counts != null) {
                        val key = game.bloggerPostId.ifBlank { game.name + "|" + game.platform }
                        info.addView(makeText("↓ " + (counts[key] ?: 0L), 11f, gray, false))
                    }
                    item.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                    content.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                }
                rendered = endIndex
            }
            appendBatch()
            scroll.setOnScrollChangeListener { view: View, _: Int, y: Int, _: Int, _: Int ->
                if (rendered < items.size && y + view.height >= content.height - dp(360)) appendBatch()
            }
            applyTypography(screen)
            discoveryListOpen = true
            setContentView(screen)
            ViewCompat.requestApplyInsets(screen)
            applyUnifiedSkin(screen); applyMotionPreferences(screen)
        }
        fun addDiscoveryShelf(
            title: String,
            items: List<Game>,
            ranked: Boolean,
            allItems: List<Game> = items,
            target: LinearLayout = root
        ) {
            if (items.isEmpty()) return
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                setPadding(dp(4), dp(12), dp(4), dp(8))
            }
            header.addView(makeText(tr(title), 18f, silver, true).apply {
                maxLines = 1
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(0, -2, 1f))
            header.addView(makeText(tr("عرض الكل") + "  ›", 12f, gray, true).apply {
                maxLines = 1
                isSingleLine = true
                includeFontPadding = false
                gravity = Gravity.CENTER
                minWidth = dp(64)
                isClickable = true
                isFocusable = true
                setOnClickListener { openDiscoveryList(title, allItems) }
            }, LinearLayout.LayoutParams(-2, dp(36)))
            target.addView(header, LinearLayout.LayoutParams(-1, -2))
            val horizontal = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipToPadding = false
                setPadding(dp(2), dp(2), dp(2), dp(12))
            }
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            items.forEachIndexed { index, game ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { showDetails(game) }
                }
                val frame = FrameLayout(context).apply { background = rounded(ink, 12); clipToOutline = true }
                val cover = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = rounded(ink, 12)
                    clipToOutline = true
                    contentDescription = game.name
                }
                if (game.coverUrl.isNotBlank() || game.coverLocalPath.isNotBlank()) loadCover(cover, game.coverLocalPath, game.coverUrl)
                else { cover.setImageResource(R.drawable.ic_game_cover_placeholder); cover.scaleType = ImageView.ScaleType.CENTER_INSIDE }
                frame.addView(cover, FrameLayout.LayoutParams(-1, -1))
                frame.addView(TextView(context).apply {
                    text =  (GameLibraryManager.normalizePlatform(game.platform) ?: game.platform)
                    textSize = 9f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(AccentPalette.foregroundForColor(red))
                    gravity = Gravity.CENTER
                    setPadding(dp(7), dp(4), dp(7), dp(4))
                    background = rounded(red, 10)
                }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { leftMargin = dp(7); topMargin = dp(7) })
                val languageLabel = GameLanguageBadge.resolve(game)
                if (languageLabel.isNotBlank()) frame.addView(TextView(context).apply { text = languageLabel; textSize = 8f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setTextColor(AccentPalette.foregroundForColor(red)); gravity = Gravity.CENTER; setPadding(dp(6), dp(3), dp(6), dp(3)); background = rounded(red, 8) }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { rightMargin = dp(5); bottomMargin = dp(5) })
                if (ranked) frame.addView(TextView(context).apply {
                    text = (index + 1).toString()
                    textSize = 26f
                    typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                    setTextColor(if (index == 0) Color.rgb(52, 211, 153) else silver)
                    gravity = Gravity.CENTER
                    setShadowLayer(dp(5).toFloat(), 0f, dp(2).toFloat(), Color.BLACK)
                }, FrameLayout.LayoutParams(dp(36), dp(40), Gravity.BOTTOM or Gravity.START))
                card.addView(frame, LinearLayout.LayoutParams(dp(142), dp(190)))
                card.addView(makeText(game.name, 12f, silver, true).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(2), dp(7), dp(2), 0)
                }, LinearLayout.LayoutParams(dp(142), dp(38)))
                row.addView(card, LinearLayout.LayoutParams(dp(148), -2).apply { marginEnd = dp(8) })
            }
            horizontal.addView(row)
            target.addView(horizontal, LinearLayout.LayoutParams(-1, -2))
        }

        // Keep the shelf attached to the home view but refresh only its contents
        // after Blogger syncs, so newly imported games appear without rebuilding
        // the page or resetting the user's scroll position.
        val latestAdditionsHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(latestAdditionsHost, LinearLayout.LayoutParams(-1, -2))
        fun renderLatestAdditions() {
            val currentDiscoveryGames = games()
                .filter { GameLibraryManager.normalizePlatform(it.platform) != null }
                .distinctBy { it.bloggerPostId.ifBlank { it.name + "|" + it.platform } }
            val signature = currentDiscoveryGames.map {
                listOf(it.bloggerPostId, it.name, it.platform, it.coverUrl, it.url).joinToString("|")
            }
            // Avoid rebuilding cover cards on unrelated library renders; this keeps
            // the home shelf visually stable while still reacting to real catalog changes.
            if (signature == latestAdditionsSignature) return
            latestAdditionsSignature = signature
            latestAdditionsHost.removeAllViews()
            val latestGames = GameLibraryManager.sortNewestFirst(currentDiscoveryGames)
            addDiscoveryShelf(
                "أحدث الإضافات",
                latestGames.take(12),
                false,
                latestGames,
                latestAdditionsHost
            )
        }
        refreshLatestAdditions = ::renderLatestAdditions
        latestAdditionsSignature = null
        renderLatestAdditions()

        val mostDownloadedShelf = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        root.addView(mostDownloadedShelf, LinearLayout.LayoutParams(-1, -2))
        val downloadCounts = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val pendingStats = java.util.concurrent.atomic.AtomicInteger(discoveryGames.size)
        fun renderMostDownloaded() {
            // Render the shelf immediately with the counts already available (initially
            // zero). A slow or failed stats request must never hide the whole section.
            mainHandler.post {
                mostDownloadedShelf.removeAllViews()
                val allRankedGames = discoveryGames.sortedWith(
                    compareByDescending<Game> { downloadCounts[it.bloggerPostId.ifBlank { it.name + "|" + it.platform }] ?: Long.MIN_VALUE }
                        .thenBy { it.name.lowercase() }
                )
                val rankedGames = allRankedGames.take(10)
                val header = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = if (currentLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                    setPadding(dp(4), dp(12), dp(4), dp(8))
                }
                header.addView(makeText(tr("الأكثر تنزيلاً"), 18f, silver, true), LinearLayout.LayoutParams(0, -2, 1f))
                header.addView(makeText(tr("عرض الكل") + "  ›", 12f, gray, true).apply {
                    isClickable = true
                    setOnClickListener { openDiscoveryList("الأكثر تنزيلاً", allRankedGames, downloadCounts) }
                })
                mostDownloadedShelf.addView(header)
                val horizontal = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    clipToPadding = false
                    setPadding(dp(2), dp(2), dp(2), dp(12))
                }
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                rankedGames.forEachIndexed { index, game ->
                    // Keep the cover as an independent, fixed-size FIT_CENTER surface.
                    // Ranking and download metrics live beside it, never on top of artwork.
                    val card = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { showDetails(game) }
                    }
                    // A clean editorial rank: no pill, panel, badge, or colored
                    // background. Let the larger numeral itself carry the hierarchy.
                    val rankLabel = (index + 1).toString()
                    val rankNumber = TextView(context).apply {
                        text = rankLabel
                        textSize = 46f
                        typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
                        setTextColor(silver)
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        letterSpacing = -0.035f
                        maxLines = 1
                        // Measure the rendered numeral, not the character count:
                        // 10, 11, 12 and larger ranks must remain fully visible.
                        val measuredRankWidth = paint.measureText(rankLabel).toInt() + dp(10)
                        tag = measuredRankWidth
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    val rankWidth = maxOf(dp(44), (rankNumber.tag as? Int) ?: dp(44))
                    card.addView(rankNumber, LinearLayout.LayoutParams(rankWidth, dp(190)).apply {
                        marginEnd = dp(7)
                    })

                    val coverColumn = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    }
                    val frame = FrameLayout(context).apply {
                        background = rounded(ink, 12)
                        clipToOutline = true
                    }
                    val hasCover = game.coverUrl.isNotBlank() || game.coverLocalPath.isNotBlank()
                    if (hasCover) {
                        // Preserve the blurred fill behind the complete sharp cover.
                        val blurredBackdrop = SoftBlurImageView(context).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            alpha = 0.78f
                            if (android.os.Build.VERSION.SDK_INT >= 31) {
                                setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                                    dp(20).toFloat(), dp(20).toFloat(),
                                    android.graphics.Shader.TileMode.CLAMP
                                ))
                            }
                        }
                        loadCover(blurredBackdrop, game.coverLocalPath, game.coverUrl)
                        frame.addView(blurredBackdrop, FrameLayout.LayoutParams(-1, -1))
                    }
                    val cover = ImageView(context).apply {
                        background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        clipToOutline = false
                        adjustViewBounds = false
                    }
                    if (hasCover) {
                        loadCover(cover, game.coverLocalPath, game.coverUrl)
                        cover.scaleType = ImageView.ScaleType.FIT_CENTER
                    } else {
                        cover.setImageResource(R.drawable.ic_game_cover_placeholder)
                        cover.scaleType = ImageView.ScaleType.CENTER_INSIDE
                    }
                    frame.addView(cover, FrameLayout.LayoutParams(-1, -1))
                    coverColumn.addView(frame, LinearLayout.LayoutParams(dp(142), dp(190)))

                    // Keep title and download count directly underneath their own cover.
                    val info = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.TOP or Gravity.START
                        setPadding(dp(2), dp(7), dp(2), 0)
                    }
                    info.addView(makeText(game.name, 12f, silver, true).apply {
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(dp(138), dp(34)))
                    val downloadInfo = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(4), 0, 0)
                    }
                    downloadInfo.addView(ImageView(context).apply {
                        setImageResource(R.drawable.ic_action_download)
                        imageTintList = android.content.res.ColorStateList.valueOf(gray)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        contentDescription = tr("التنزيلات")
                    }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) })
                    downloadInfo.addView(makeText(
                        (downloadCounts[game.bloggerPostId.ifBlank { game.name + "|" + game.platform }] ?: -1L)
                            .takeIf { it >= 0L }?.toString() ?: "—",
                        14f, silver, true
                    ).apply {
                        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                        includeFontPadding = false
                        maxLines = 1
                    })
                    info.addView(downloadInfo)
                    coverColumn.addView(info, LinearLayout.LayoutParams(dp(142), -2))
                    card.addView(coverColumn, LinearLayout.LayoutParams(dp(142), -2))
                    row.addView(card, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
                }
                horizontal.addView(row)
                mostDownloadedShelf.addView(horizontal)
            }
        }
        refreshMostDownloadedForGame = { game ->
            loadDownloadCount(game) { count ->
                downloadCounts[game.bloggerPostId.ifBlank { game.name + "|" + game.platform }] = count
                renderMostDownloaded()
            }
        }

        // Show the section before starting any network/statistics work.
        renderMostDownloaded()
        if (discoveryGames.isEmpty()) {
            pendingStats.set(0)
        } else {
            // Avoid launching hundreds of Firestore aggregate reads at once.
            // A small rolling window keeps the home screen responsive and prevents quota spikes.
            val nextStatIndex = java.util.concurrent.atomic.AtomicInteger(0)
            val activeStatReads = java.util.concurrent.atomic.AtomicInteger(0)
            lateinit var requestNextStat: () -> Unit
            requestNextStat = {
                while (activeStatReads.get() < 3) {
                    val index = nextStatIndex.getAndIncrement()
                    if (index >= discoveryGames.size) break
                    activeStatReads.incrementAndGet()
                    val game = discoveryGames[index]
                    loadDownloadCount(game) { count ->
                        downloadCounts[game.bloggerPostId.ifBlank { game.name + "|" + game.platform }] = count
                        activeStatReads.decrementAndGet()
                        if (pendingStats.decrementAndGet() == 0) renderMostDownloaded()
                        else mainHandler.post { requestNextStat() }
                    }
                }
            }
            requestNextStat()
        }

        val platformHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        platformHeader.addView(makeText(tr("اختر المنصة"), 12f, silver, true),
            LinearLayout.LayoutParams(0, -2, 1f).apply { bottomMargin = dp(8) })
        val exploreAction = TextView(context).apply {
            text = tr("اكتشف الألعاب")
            textSize = 10.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(silver)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_nav_home, 0, 0, 0)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(silver)
            compoundDrawablePadding = dp(6)
            background = MaterialGlassSurface.drawable(
                dp = dp, darkMode = isDarkMode(), accent = red,
                cornerRadius = 12, strength = 0.9f
            )
            isClickable = true
            isFocusable = true
            contentDescription = tr("عرض جميع الألعاب")
            if (android.os.Build.VERSION.SDK_INT >= 23) foreground = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(75, Color.red(red), Color.green(red), Color.blue(red))),
                null,
                GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(12).toFloat() }
            )
            setOnClickListener {
                selected = "ALL"
                renderGames()
            }
        }
        platformHeader.addView(exploreAction, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = dp(8)
        })
        root.addView(platformHeader, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(7)
        })

        filters = PlatformGridLayout()
        listOf("PS1", "PS2", "PS2_ARABIC", "PS3", "PS3_ARABIC", "PS4", "PS5", "BLOG").forEach { category ->
            val chip = object : TextView(context) {
                private val platformIcon = context.getDrawable(
                    if (category == "BLOG") R.drawable.ic_platform_blog
                    else R.drawable.ic_platform_controller
                )?.mutate()

                override fun onDraw(canvas: android.graphics.Canvas) {
                    // Keep every platform glyph centered and adapt its contrast to
                    // the selected accent, including bright custom palettes.
                    super.onDraw(canvas)
                    platformIcon?.let { icon ->
                        icon.setTint(if (isSelected) AccentPalette.foregroundForColor(red) else red)
                        val iconSize = dp(38)
                        val left = (width - iconSize) / 2
                        val top = dp(6)
                        icon.setBounds(left, top, left + iconSize, top + iconSize)
                        icon.draw(canvas)
                    }
                }
            }.apply {
                text = when (category) {
                    "PS5" -> "PS5"
                    "PS4" -> "PS4"
                    "PS3" -> "PS3"
                    "PS2" -> "PS2"
                    "PS1" -> "PS1"
                    "PS3_ARABIC" -> "PS3 ARABIC"
                    "PS2_ARABIC" -> "PS2 ARABIC"
                    "BLOG" -> "BLOG"
                    else -> category
                }
                tag = category
                textSize = 8.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                minimumHeight = dp(82)
                maxLines = 2
                includeFontPadding = false
                contentDescription = text.toString()
                // Reserve a dedicated icon area; the small label stays centered below it.
                setPadding(dp(2), dp(43), dp(2), dp(4))
                background = MaterialGlassSurface.drawable(
                    dp = dp, darkMode = isDarkMode(), accent = red,
                    cornerRadius = 14, strength = 0.96f
                )
                elevation = dp(1).toFloat()
                setTextColor(if (isDarkMode()) Color.rgb(232, 235, 240) else Color.rgb(52, 57, 66))
                isClickable = true
                isFocusable = true
                if (android.os.Build.VERSION.SDK_INT >= 23) foreground = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(
                        Color.argb(92, Color.red(red), Color.green(red), Color.blue(red))
                    ),
                    null,
                    GradientDrawable().apply {
                        setColor(Color.WHITE)
                        cornerRadius = dp(14).toFloat()
                    }
                )
                setOnClickListener {
                    selected = category
                    renderGames()
                }
            }
            filters.addView(chip, LinearLayout.LayoutParams(0, -2))
        }
        root.addView(filters, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(17)
        })

        val section = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val exploreTitle = makeText(tr("اكتشف الألعاب"), 21f, silver, true)
        section.addView(exploreTitle, LinearLayout.LayoutParams(0, -2, 1f))
        countText = makeText("0 " + tr("لعبة"), 10f, muted, true)
        section.addView(countText)
        val browseSections = TextView(context).apply {
            text = tr("الأقسام")
            textSize = 11f
            setTextColor(silver)
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(8), dp(11), dp(8))
            background = MaterialGlassSurface.drawable(dp, isDarkMode(), red, 12, 0.82f)
            isClickable = true
            isFocusable = true
            contentDescription = tr("تصفح أقسام المنصات")
            setOnClickListener { showFullScreenSections() }
        }
        section.addView(browseSections, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = dp(8)
        })
        val sort = ImageView(context).apply {
            setImageResource(R.drawable.ic_action_sort)
            imageTintList = android.content.res.ColorStateList.valueOf(silver)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = MaterialGlassSurface.drawable(
                dp = dp,
                darkMode = isDarkMode(),
                accent = red,
                cornerRadius = 13,
                strength = 0.82f
            )
            isClickable = true
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 23) foreground = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(78, Color.red(red), Color.green(red), Color.blue(red))),
                null,
                GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(13).toFloat() }
            )
            setPadding(dp(12), dp(7), dp(12), dp(7))
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = tr("ترتيب المقالات")
            setOnClickListener {
                sortMode = when (sortMode) { "LATEST" -> "NEW"; "NEW" -> "A-Z"; "A-Z" -> "FAVORITES"; else -> "LATEST" }
                renderGames()
                Toast.makeText(context, tr("الترتيب:") + " " + tr(when (sortMode) {
                    "LATEST" -> "الأحدث"; "NEW" -> "المضاف حديثاً"; "A-Z" -> "أبجدياً"; else -> "المفضلة"
                }), Toast.LENGTH_SHORT).apply {
                    setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(72))
                }.show()
            }
        }
        section.addView(sort, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(9) })
        val advancedFilter = ImageView(context).apply {
            setImageResource(R.drawable.ic_action_filter)
            imageTintList = android.content.res.ColorStateList.valueOf(silver)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = MaterialGlassSurface.drawable(
                dp = dp,
                darkMode = isDarkMode(),
                accent = red,
                cornerRadius = 13,
                strength = 0.82f
            )
            isClickable = true
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 23) foreground = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(78, Color.red(red), Color.green(red), Color.blue(red))),
                null,
                GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(13).toFloat() }
            )
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = tr("الفلاتر المتقدمة")
            setOnClickListener { showAdvancedFilters() }
        }
        section.addView(advancedFilter, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(7) })
        root.addView(section, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        gameList = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, if (selected == "ALL") dp(0) else dp(18))
        }

        // Publish the newly created views to the host before the first render.
        // renderGames() reads these fields, so leaving them unwired causes a lateinit crash.
        setFilters(filters)
        setCountText(countText)
        setGameList(gameList)

        root.addView(gameList, LinearLayout.LayoutParams(-1, -2))


        applyTypography(root)
        val pageScroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            // Reserve room for the floating dock so the final game card and actions
            // remain reachable instead of being hidden underneath it.
            setPadding(0, 0, 0, dp(84))
            addView(root, ViewGroup.LayoutParams(-1, -2))
        }
        val shell = FrameLayout(context).apply {
            tag = "marco_screen:main_library"
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            addView(pageScroll, FrameLayout.LayoutParams(-1, -1))
        }
        val dock = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = MaterialGlassSurface.drawable(
                dp = dp,
                darkMode = isDarkMode(),
                accent = red,
                cornerRadius = 24,
                // A more opaque glass dock keeps cover artwork from bleeding
                // through the navigation icons and labels.
                strength = 1.12f
            )
            elevation = dp(8).toFloat()
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        if (activeDockTab !in setOf("HOME", "SEARCH", "FAVORITES", "DOWNLOADS", "MORE")) activeDockTab = "HOME"
        val dockItems = linkedMapOf<String, LinearLayout>()
        val dockLabels = linkedMapOf<String, String>()
        val dockTextViews = linkedMapOf<String, TextView>()
        fun renderDockSelection() {
            dockItems.forEach { (tab, item) ->
                val active = tab == activeDockTab
                item.isSelected = active
                item.contentDescription = dockLabels[tab] ?: tab
                item.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                val iconTint = if (active) AccentPalette.foregroundForColor(red)
                    else if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(91, 98, 110)
                (item.getChildAt(0) as? ImageView)?.apply {
                    imageTintList = android.content.res.ColorStateList.valueOf(iconTint)
                    background = if (active) GradientDrawable().apply {
                        setColor(Color.argb(if (isDarkMode()) 82 else 54,
                            Color.red(red), Color.green(red), Color.blue(red)))
                        cornerRadius = dp(18).toFloat()
                    } else android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                }
                (item.getChildAt(1) as? TextView)?.setTextColor(iconTint)
                item.animate().cancel()
                item.scaleX = 1f
                item.scaleY = 1f
            }
        }
        fun dockItem(key: String, iconRes: Int, label: String, action: () -> Unit) {
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(1), dp(4), dp(1), dp(3))
                minimumWidth = 0
                minimumHeight = dp(56)
                isClickable = true
                isFocusable = true
                if (android.os.Build.VERSION.SDK_INT >= 23) foreground = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Color.argb(88, Color.red(red), Color.green(red), Color.blue(red))),
                    null,
                    GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(15).toFloat() }
                )
                setOnClickListener {
                    activeDockTab = key
                    renderDockSelection()
                    action()
                }
            }
            item.addView(ImageView(context).apply {
                setImageResource(iconRes)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    if (isDarkMode()) silver else Color.rgb(91, 98, 110)
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(6), dp(4), dp(6), dp(4))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(34), dp(30)))
            val labelView = TextView(context).apply {
                text = label
                textSize = 9.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (isDarkMode()) silver else Color.rgb(91, 98, 110))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            item.addView(labelView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            dockItems[key] = item
            dockLabels[key] = label
            dockTextViews[key] = labelView
            dock.addView(item, LinearLayout.LayoutParams(0, dp(56), 1f).apply {
                marginStart = dp(1); marginEnd = dp(1)
            })
        }
        dockItem("HOME", R.drawable.ic_nav_home, tr("الرئيسية")) {
            selected = "ALL"; renderGames(); pageScroll.smoothScrollTo(0, 0)
        }
        dockItem("SEARCH", R.drawable.ic_action_search, tr("بحث")) { showSmartSearch() }
        dockItem("FAVORITES", R.drawable.ic_nav_favorites, tr("المفضلة")) {
            selected = "FAVORITES"; renderGames(); pageScroll.smoothScrollTo(0, 0)
        }
        dockItem("DOWNLOADS", R.drawable.ic_nav_downloads, tr("التنزيلات")) { showDownloads() }
        // Secondary destinations remain available from More; the dock itself
        // stays limited to five evenly spaced destinations.
        dockItem("MORE", R.drawable.ic_ftp_more, tr("المزيد")) { showMoreMenu() }
        renderDockSelection()

        // Labels are retained on wider phones; compact widths switch to icon-only
        // tabs so six destinations never collide or shrink into unreadable text.
        fun updateDockDensity() {
            dockItems.forEach { (key, item) ->
                val compact = item.width < dp(52)
                dockTextViews[key]?.visibility = if (compact) View.GONE else View.VISIBLE
                item.contentDescription = dockLabels[key] ?: key
            }
        }
        dock.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) updateDockDensity()
        }
        val dockParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dp(12); rightMargin = dp(12); bottomMargin = dp(8)
        }
        shell.addView(dock, dockParams)

        // Admin-only floating publish action. The same Blogger composer and its
        // existing validation/save pipeline remain the single source of behavior.
        val publishFab = ImageView(context).apply {
            setImageResource(R.drawable.ic_action_add)
            imageTintList = android.content.res.ColorStateList.valueOf(
                AccentPalette.foregroundForColor(red)
            )
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = tr("نشر")
            tooltipText = tr("نشر")
            isClickable = true
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(red, accentShade())
            }
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                foreground = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(
                        Color.argb(105, Color.red(red), Color.green(red), Color.blue(red))
                    ),
                    null,
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.WHITE)
                    }
                )
            }
            elevation = dp(10).toFloat()
            translationZ = dp(2).toFloat()
            setOnClickListener {
                if (adminSession()) showGameDialog() else updateAdminAction()
            }
            visibility = if (adminSession()) View.VISIBLE else View.GONE
        }
        publishAction = publishFab
        val publishFabParams = FrameLayout.LayoutParams(dp(58), dp(58), Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(18)
            bottomMargin = dp(82)
        }
        // Add after the dock so the floating action remains visually above all navigation surfaces.
        shell.addView(publishFab, publishFabParams)
        dock.post { updateDockDensity() }

        // Hide the floating bottom dock while the user scrolls down and reveal it
        // while scrolling up. Translation keeps the content layout stable (no jump).
        var lastDockScrollY = 0
        var dockHidden = false
        fun setDockVisible(visible: Boolean) {
            if (dockHidden == !visible) return
            dockHidden = !visible
            dock.animate().cancel()
            val motionEnabled = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getBoolean("animations", true)
            val targetTranslation = if (visible) 0f
                else (dock.height + dockParams.bottomMargin + dp(12)).toFloat()
            if (visible) {
                dock.isClickable = true
                dock.isFocusable = true
            } else {
                dock.isClickable = false
                dock.isFocusable = false
            }
            if (motionEnabled) {
                dock.animate()
                    .translationY(targetTranslation)
                    .alpha(if (visible) 1f else 0f)
                    .setDuration(190L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            } else {
                dock.translationY = targetTranslation
                dock.alpha = if (visible) 1f else 0f
            }
        }
        pageScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            val delta = scrollY - lastDockScrollY
            if (scrollY <= dp(2)) {
                setDockVisible(true)
            } else if (delta >= dp(4)) {
                setDockVisible(false)
            } else if (delta <= -dp(4)) {
                setDockVisible(true)
            }
            lastDockScrollY = scrollY
        }

        // Apply the shared glass/ripple interaction layer after every screen control,
        // including the floating navigation dock, has been assembled.
        applyUnifiedSkin(shell)
        ViewCompat.setOnApplyWindowInsetsListener(shell) { _, insets ->
            val safeTop = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            ).top
            val safeBottom = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or
                    WindowInsetsCompat.Type.mandatorySystemGestures()
            ).bottom
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            // The floating navigation dock must never sit on top of the keyboard.
            setDockVisible(!imeVisible)
            dockParams.bottomMargin = dp(8) + safeBottom
            dock.layoutParams = dockParams
            publishFabParams.bottomMargin = dp(82) + safeBottom
            publishFab.layoutParams = publishFabParams
            // When typing, reclaim the dock's reserved space so the focused field
            // and the final form controls remain reachable above the keyboard.
            val effectiveSafeTop = 0
            // Explore games had an oversized empty tail below its final content.
            // Remove the remaining HOME/ALL reserved tail; preserve the
            // dock clearance for other destinations and always retain the system inset.
            val bottomContentSpace = when {
                imeVisible -> dp(16) + safeBottom
                activeDockTab == "HOME" && selected == "ALL" -> dp(0) + safeBottom
                else -> dp(52) + safeBottom
            }
            pageScroll.setPadding(0, effectiveSafeTop, 0, bottomContentSpace)
            insets
        }
        cachedHomeShell = shell
        setContentView(shell)
        applyMotionPreferences(shell)
        ViewCompat.requestApplyInsets(shell)
        renderGames()
    }
}