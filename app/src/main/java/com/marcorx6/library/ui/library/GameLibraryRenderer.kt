package com.marcorx6.library.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.os.Build
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.marcorx6.library.data.Game
import com.marcorx6.library.data.GameLibraryManager
import java.util.Locale

internal class GameLibraryRenderer(
    private val activity: Activity,
    private val dp: (Int) -> Int,
    private val rounded: (Int, Int) -> android.graphics.drawable.Drawable,
    private val makeText: (String, Float, Int, Boolean) -> TextView,
    private val isDarkMode: () -> Boolean,
    private val accentForeground: () -> Int,
    private val tr: (String) -> String,
    private val loadCover: (ImageView, String, String) -> Unit,
    private val showDetails: (Game) -> Unit,
    private val loadEngagementSummary: (Game, (Long, Double, Long) -> Unit) -> Unit,
    private val openCategory: (String, String) -> Unit,
) {
    private data class RenderSignature(
        val selected: String,
        val selectedGenre: String,
        val selectedYear: String,
        val sortMode: String,
        val filterLabels: List<String>,
        val colors: List<Int>,
        val darkMode: Boolean,
        val gameLabel: String,
        // Game records are immutable; this fingerprint only tracks the potentially
        // mutable Blogger labels collection without hashing large article bodies.
        val filterDataFingerprint: Long
    )

    private fun fingerprintFilterData(games: List<Game>): Long {
        var hash = -0x340d631b7bdddcdbL // FNV-1a 64-bit offset basis
        fun mix(value: Int) {
            hash = (hash xor value.toLong()) * 0x100000001b3L
        }
        games.forEach { game ->
            // Game is immutable (all properties are vals). Object-identity checks
            // below detect updated records without hashing large Blogger HTML bodies
            // or download strings on the UI thread. The labels list may be backed by
            // a mutable collection, so retain a lightweight fingerprint for it.
            mix(game.bloggerLabels.hashCode())
        }
        return hash
    }

    /**
     * Start expensive image/network and Firestore work only when the corresponding
     * row actually intersects the visible screen. Off-screen cards keep placeholders.
     */
    private fun runWhenVisible(view: View, action: () -> Unit) {
        VisibleViewWorkScheduler.watch(view, action)
    }

    private data class EngagementRefreshTarget(
        val view: View,
        val refresh: () -> Unit,
        var scheduled: Boolean = false
    )

    private val engagementRefreshTargets = mutableListOf<EngagementRefreshTarget>()

    private fun scheduleEngagementRefresh(target: EngagementRefreshTarget) {
        if (target.scheduled) return
        target.scheduled = true
        runWhenVisible(target.view) {
            target.scheduled = false
            target.refresh()
        }
    }

    private fun refreshVisibleEngagementSummaries() {
        engagementRefreshTargets.removeAll { !it.view.isAttachedToWindow }
        engagementRefreshTargets.forEach(::scheduleEngagementRefresh)
    }

    private var lastRenderedContainer: LinearLayout? = null
    private var lastRenderedGames: List<Game>? = null
    private var lastRenderSignature: RenderSignature? = null

    fun render(
        gameList: LinearLayout,
        filters: LinearLayout,
        countText: TextView,
        games: List<Game>,
        selected: String,
        selectedGenre: String,
        selectedYear: String,
        sortMode: String,
        bg: Int,
        panel: Int,
        red: Int,
        white: Int,
        gray: Int
    ) {
        // Game is a data class containing full Blogger HTML. Compare object identity
        // instead of deep equality so a refresh does not repeatedly compare hundreds
        // of potentially large article bodies just to decide whether to redraw cards.
        val previousGames = lastRenderedGames
        val sameGameInstances = previousGames != null &&
            previousGames.size == games.size &&
            previousGames.indices.all { previousGames[it] === games[it] }
        val signature = RenderSignature(
            selected = selected,
            selectedGenre = selectedGenre,
            selectedYear = selectedYear,
            sortMode = sortMode,
            filterLabels = (0 until filters.childCount).map { filters.getChildAt(it).let { child ->
                (child as? TextView)?.text?.toString().orEmpty()
            } },
            colors = listOf(bg, panel, red, white, gray),
            darkMode = isDarkMode(),
            gameLabel = tr("لعبة"),
            filterDataFingerprint = fingerprintFilterData(games)
        )
        // Skip rebuilding the entire carousel when a caller requests a render with
        // unchanged data and presentation state. This prevents card/cover flicker
        // and avoids re-issuing image and engagement requests on every refresh.
        if (lastRenderedContainer === gameList &&
            sameGameInstances &&
            lastRenderSignature == signature &&
            gameList.childCount > 0
        ) {
            // Re-query only visible engagement rows after a metric write. Keep the
            // existing card tree intact to avoid cover flicker and full-list rebuilds.
            refreshVisibleEngagementSummaries()
            return
        }

        engagementRefreshTargets.clear()
        lastRenderedContainer = gameList
        lastRenderedGames = games.toList()
        lastRenderSignature = signature
        val renderTarget = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = gameList.layoutDirection
        }
        fun publishRenderedContent() {
            // Swap the completed card tree in one layout transaction. Suppressing
            // intermediate layouts prevents a blank-frame flash while old cards are
            // detached and the freshly prepared cards are attached.
            // ViewGroup.suppressLayout was added in API 29. Keep the atomic
            // layout swap on Android 10+, and use the normal layout path on
            // Android 8/9 (minSdk 26) rather than calling an unavailable API.
            val canSuppressLayout = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            if (canSuppressLayout) gameList.suppressLayout(true)
            try {
                gameList.removeAllViews()
                while (renderTarget.childCount > 0) {
                    val child = renderTarget.getChildAt(0)
                    renderTarget.removeViewAt(0)
                    gameList.addView(child)
                }
            } finally {
                if (canSuppressLayout) gameList.suppressLayout(false)
                gameList.requestLayout()
            }
        }
        for (i in 0 until filters.childCount) {
            val chip = filters.getChildAt(i) as TextView
            val active = chip.tag?.toString() == selected
            chip.isSelected = active
            chip.contentDescription = chip.text.toString() + ", " +
                tr(if (active) "محدد" else "غير محدد")
            chip.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (active) intArrayOf(red, red)
                else intArrayOf(
                    AccentPalette.surface(
                        if (isDarkMode()) Color.rgb(35, 38, 45) else Color.rgb(255, 255, 255),
                        red,
                        if (isDarkMode()) 0.24f else 0.13f
                    ),
                    AccentPalette.surface(
                        if (isDarkMode()) Color.rgb(15, 17, 22) else Color.rgb(222, 226, 232),
                        red,
                        if (isDarkMode()) 0.20f else 0.17f
                    )
                )
            ).apply {
                cornerRadius = dp(18).toFloat()
            }
            chip.setTextColor(if (active) accentForeground() else gray)
            chip.compoundDrawables.forEach { drawable ->
                drawable?.mutate()?.setTint(if (active) accentForeground() else gray)
            }
        }

        val sorted = GameLibraryManager.filterAndSort(
            games, selected, "", selectedGenre, selectedYear, sortMode
        )
        countText.text = sorted.size.toString() + " " + tr("لعبة")
        if (sorted.isEmpty()) {
            renderTarget.addView(makeText(tr("لا توجد ألعاب حالياً"), 15f, gray, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(55), dp(10), dp(55))
            })
            publishRenderedContent()
            return
        }

        // Platform detail screens use a vertical two-column grid, not the horizontal
        // cover rail reserved for the combined ALL discovery screen.
        val gridMode = selected in setOf(
            "PS1", "PS2", "PS3", "PS4", "PS5",
            "PS3_ARABIC", "PS2_ARABIC", "BLOG", "FAVORITES"
        ) || selected.startsWith("SECTION:")
        // Keep box art at a consistent portrait ratio while adapting its height
        // to the actual phone/tablet width. This avoids stretched-looking covers
        // on narrow phones and overly short covers on wider devices.
        val screenWidthDp = (
            activity.resources.displayMetrics.widthPixels /
                activity.resources.displayMetrics.density
            ).toInt()
        val coverCardWidthDp = if (gridMode) {
            ((screenWidthDp - 32) / 2).coerceAtLeast(140)
        } else {
            // In ALL, size each horizontal cover tile to the viewport so users
            // can recognize multiple covers at once without making the rail cramped.
            (screenWidthDp * 0.46f).toInt().coerceIn(148, 184)
        }
        val coverHeightDp = (coverCardWidthDp / 0.70f)
            .toInt()
            .coerceIn(190, 260)
        // Give the box art a little breathing room inside each tile in every
        // library section, while preserving its original portrait proportions.
        val coverDisplayWidthDp = (coverCardWidthDp * 0.92f).toInt().coerceAtLeast(1)
        val coverDisplayHeightDp = (coverHeightDp * 0.92f).toInt().coerceAtLeast(1)
        val cardSlotMinHeightDp = coverDisplayHeightDp + 58
        val sectioned = selected == "ALL" || selected == "BLOG"
        val priority = listOf("PS1", "PS2", "PS2_ARABIC", "PS3", "PS3_ARABIC", "PS4", "PS5", "BLOG")
        // Remove invisible bidi/zero-width marks before grouping so visually identical
        // platform names cannot produce duplicate sections in Arabic locale.
        fun canonicalPlatform(raw: String): String {
            val clean = raw
                .replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069]"), "")
                .trim()
                .uppercase(Locale.ROOT)
            return GameLibraryManager.normalizePlatform(clean) ?: clean.replace(
                Regex("^PS\\s*([0-9]+)$"), "PS$1"
            )
        }

        val sections = if (sectioned) {
            val grouped = sorted.groupBy { canonicalPlatform(it.platform) }
            priority.filter { grouped[it].orEmpty().isNotEmpty() }.map { it to grouped.getValue(it) } +
                grouped.keys.filter { it !in priority }.sorted().map { it to grouped.getValue(it) }
        } else {
            val label = sorted.firstOrNull()?.platform?.let(::canonicalPlatform)
                ?.takeIf { it.isNotBlank() } ?: selected
            listOf(label to sorted)
        }

        sections.forEach { (platform, sectionGames) ->
            val sectionTitle = when (platform) {
                "PS2_ARABIC" -> "PS2 ARABIC"
                "PS3_ARABIC" -> "PS3 ARABIC"
                else -> platform
            }
            val heading = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                // Isolate Latin platform codes from Arabic text to avoid bidi reordering.
                layoutDirection = activity.resources.configuration.layoutDirection
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = null
                elevation = 0f
            }
            val platformTitle = makeText(sectionTitle, 17f, white, true).apply {
                textDirection = View.TEXT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
            }
            heading.addView(
                platformTitle,
                LinearLayout.LayoutParams(0, -2, 1f)
            )
            val sectionCount = makeText(
                sectionGames.size.toString() + " " + tr("لعبة"),
                11f,
                gray,
                true
            ).apply {
                textDirection = View.TEXT_DIRECTION_RTL
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = GradientDrawable().apply {
                    setColor(if (isDarkMode())
                        AccentPalette.surface(Color.rgb(35, 38, 45), red, 0.16f)
                    else AccentPalette.surface(Color.rgb(222, 226, 232), red, 0.09f))
                    cornerRadius = dp(12).toFloat()
                    }
            }
            if (selected == "ALL") {
                val openSection = TextView(activity).apply {
                    text = tr("فتح")
                    textSize = 10f
                    typeface = android.graphics.Typeface.create(
                        "sans-serif-medium", android.graphics.Typeface.BOLD
                    )
                    gravity = Gravity.CENTER
                    setTextColor(if (isDarkMode()) Color.rgb(225, 228, 234) else Color.rgb(43, 47, 55))
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    background = GradientDrawable().apply {
                        setColor(if (isDarkMode())
                            AccentPalette.surface(Color.rgb(35, 38, 45), red, 0.16f)
                        else AccentPalette.surface(Color.rgb(222, 226, 232), red, 0.09f))
                        cornerRadius = dp(11).toFloat()
                        }
                    isClickable = true
                    isFocusable = true
                    contentDescription = tr("فتح قسم") + " " + sectionTitle
                    setOnClickListener { openCategory(platform, sectionTitle) }
                }
                heading.addView(openSection, LinearLayout.LayoutParams(-2, -2).apply {
                    marginEnd = dp(7)
                })
            }
            heading.addView(sectionCount)
            if (!gridMode) renderTarget.addView(heading, LinearLayout.LayoutParams(-1, -2))

            val grid = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                // The final BLOG grid keeps a 1dp visual edge; other sections retain 2dp.
                val gridBottomGap = if (selected == "BLOG" && platform == sections.last().first) dp(1) else dp(2)
                setPadding(0, dp(2), 0, gridBottomGap)
            }
            var currentGridRow: LinearLayout? = null
            val horizontal = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipToPadding = false
                layoutDirection = activity.resources.configuration.layoutDirection
                setPadding(0, 0, 0, if (selected == "ALL") dp(0) else dp(1))
            }
            val carousel = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                layoutDirection = activity.resources.configuration.layoutDirection
                setPadding(dp(2), dp(2), dp(2), 0)
            }

            sectionGames.forEach { game ->
                // Keep only a lightweight slot in the layout until this card approaches the viewport.
                val slot = FrameLayout(activity).apply {
                    minimumHeight = dp(cardSlotMinHeightDp)
                }
                val buildCard = {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    // Covers are displayed directly on the library surface: no enclosing
                    // glass card, border, shadow, or inset padding.
                    background = null
                    foreground = android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(
                            Color.argb(if (isDarkMode()) 58 else 42, Color.red(red), Color.green(red), Color.blue(red))
                        ),
                        null,
                        GradientDrawable().apply {
                            setColor(Color.WHITE)
                            cornerRadius = dp(13).toFloat()
                        }
                    )
                    setPadding(0, 0, 0, 0)
                    elevation = 0f
                    stateListAnimator = null
                    isClickable = true
                    isFocusable = true
                    minimumHeight = dp(48)
                    contentDescription = listOf(game.name, game.platform, game.releaseYear)
                        .filter { it.isNotBlank() }.joinToString(", ") + ", " + tr("عرض التفاصيل")
                    setOnClickListener { showDetails(game) }
                }

                val imageFrame = FrameLayout(activity).apply {
                    // Keep a real, subtle outline around the complete cover without
                    // adding an enclosing card, shadow, or tinted surface.
                    clipToOutline = true
                    background = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = dp(12).toFloat()
                    }
                    foreground = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        setStroke(
                            dp(1),
                            if (isDarkMode()) Color.argb(115, 255, 255, 255)
                            else Color.argb(90, 25, 30, 38)
                        )
                        cornerRadius = dp(12).toFloat()
                    }
                }
                // A duplicate, enlarged cover sits behind the original artwork.
                // Its blur is only visible in the letterboxed empty space because
                // the sharp FIT_CENTER image is drawn above it at full opacity.
                val blurBackground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        contentDescription = null
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        alpha = 0.92f
                        scaleX = 1.08f
                        scaleY = 1.08f
                        setRenderEffect(
                            android.graphics.RenderEffect.createBlurEffect(
                                dp(20).toFloat(),
                                dp(20).toFloat(),
                                android.graphics.Shader.TileMode.CLAMP
                            )
                        )
                    }.also { blurred ->
                        imageFrame.addView(blurred, FrameLayout.LayoutParams(-1, -1))
                    }
                } else null
                val image = ImageView(activity).apply {
                    // Fit the complete box art inside the portrait slot. Never crop
                    // or zoom the source image to fill the available height.
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = null
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                imageFrame.addView(image, FrameLayout.LayoutParams(-1, -1))
                val platformBadge = TextView(activity).apply {
                    text = game.platform
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    textSize = 9f
                    setTextColor(accentForeground())
                    typeface = android.graphics.Typeface.create(
                        "sans-serif-medium", android.graphics.Typeface.BOLD
                    )
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    background = GradientDrawable().apply {
                        setColor(red)
                        cornerRadius = dp(9).toFloat()
                    }
                }
                imageFrame.addView(
                    platformBadge,
                    FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                        leftMargin = dp(7)
                        topMargin = dp(7)
                    }
                )

                // Resolve the game's language from its stored field, with the original
                // Blogger article as a fallback for older/imported entries.
                val languageLabel = GameLanguageBadge.resolve(game)
                if (languageLabel.isNotEmpty() && GameLibraryManager.normalizePlatform(game.platform) != null) {
                    val languageBadge = TextView(activity).apply {
                        text = languageLabel
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        textSize = 9f
                        setTextColor(accentForeground())
                        typeface = android.graphics.Typeface.create(
                            "sans-serif-medium", android.graphics.Typeface.BOLD
                        )
                        gravity = Gravity.CENTER
                        setPadding(dp(8), dp(4), dp(8), dp(4))
                        background = GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(
                                red,
                                Color.rgb((Color.red(red) * 0.72f).toInt(), (Color.green(red) * 0.72f).toInt(), (Color.blue(red) * 0.72f).toInt())
                            )
                        ).apply {
                            cornerRadius = dp(9).toFloat()
                            }
                    }
                    imageFrame.addView(
                        languageBadge,
                        FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                            rightMargin = dp(7)
                            bottomMargin = dp(7)
                        }
                    )
                }
                val linkUpdateAge = System.currentTimeMillis() - game.linkUpdatedAt
                val hasRecentLinkUpdate = game.linkUpdatedAt > 0L &&
                    linkUpdateAge in 0..(30L * 24L * 60L * 60L * 1000L)
                if (game.isFavorite) {
                    val favoriteBadge = ImageView(activity).apply {
                        setImageResource(com.marcorx6.library.R.drawable.ic_nav_favorites)
                        imageTintList = android.content.res.ColorStateList.valueOf(accentForeground())
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                        background = GradientDrawable().apply {
                            setColor(red)
                            cornerRadius = dp(17).toFloat()
                        }
                    }
                    imageFrame.addView(
                        favoriteBadge,
                        FrameLayout.LayoutParams(dp(28), dp(28), Gravity.BOTTOM or Gravity.START).apply {
                            leftMargin = dp(7)
                            bottomMargin = dp(7)
                        }
                    )
                }
                if (game.coverUrl.isNotBlank() || game.coverLocalPath.isNotBlank()) {
                    runWhenVisible(image) {
                        // Load the same source into a blurred backing layer on Android 12+.
                        // The foreground artwork remains untouched and fully readable.
                        blurBackground?.let { blurred ->
                            loadCover(blurred, game.coverLocalPath, game.coverUrl)
                            blurred.scaleType = ImageView.ScaleType.CENTER_CROP
                        }
                        loadCover(image, game.coverLocalPath, game.coverUrl)
                        // CoverDisplayController uses CENTER_CROP for generic thumbnails;
                        // override it for library box art after the request is configured.
                        image.scaleType = ImageView.ScaleType.FIT_CENTER
                    }
                } else {
                    image.setImageResource(com.marcorx6.library.R.drawable.ic_game_cover_placeholder)
                    image.imageTintList = android.content.res.ColorStateList.valueOf(accentForeground())
                    image.scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                // Consistent portrait cover proportions in both the grid and rail.
                // This gives box art room to read naturally instead of looking square.
                card.addView(
                    imageFrame,
                    LinearLayout.LayoutParams(
                        dp(coverDisplayWidthDp),
                        dp(coverDisplayHeightDp)
                    ).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                )

                card.addView(makeText(game.name, 14f, white, true).apply {
                    maxLines = 2
                    minLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    setLineSpacing(dp(1).toFloat(), 1f)
                    setPadding(0, dp(9), 0, dp(4))
                })

                // Place the link-update badge inside the cover, opposite the platform
                // badge. The favorite icon is anchored bottom-start, leaving this corner clear.
                if (hasRecentLinkUpdate) {
                    val linkUpdatedBadge = TextView(activity).apply {
                        text = tr("رابط محدّث")
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        textSize = 9f
                        setTextColor(Color.WHITE)
                        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                        gravity = Gravity.CENTER
                        setPadding(dp(8), dp(4), dp(8), dp(4))
                        background = GradientDrawable().apply {
                            setColor(Color.rgb(28, 132, 86))
                            cornerRadius = dp(9).toFloat()
                        }
                    }
                    imageFrame.addView(
                        linkUpdatedBadge,
                        FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                            rightMargin = dp(7)
                            topMargin = dp(7)
                        }
                    )
                }

                val engagement = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = activity.resources.configuration.layoutDirection
                    setPadding(0, dp(4), 0, dp(7))
                    background = null
                }
                val ratingValue = makeText("—", 10f, gray, true)
                val viewsValue = makeText("—", 10f, gray, true)
                fun metricItem(iconRes: Int, description: String, valueView: TextView, tint: Int): LinearLayout =
                    LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        contentDescription = description
                        addView(ImageView(activity).apply {
                            setImageResource(iconRes)
                            imageTintList = android.content.res.ColorStateList.valueOf(tint)
                            contentDescription = null
                        }, LinearLayout.LayoutParams(dp(14), dp(14)))
                        addView(valueView.apply { setPadding(dp(4), 0, 0, 0) })
                    }
                engagement.addView(
                    metricItem(
                        com.marcorx6.library.R.drawable.ic_engagement_rating,
                        tr("التقييمات"),
                        ratingValue,
                        red
                    ),
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                engagement.addView(
                    metricItem(
                        com.marcorx6.library.R.drawable.ic_engagement_views,
                        tr("المشاهدات"),
                        viewsValue,
                        red
                    ),
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                card.addView(engagement)
                val refreshEngagement = {
                    loadEngagementSummary(game) { views, average, count ->
                        activity.runOnUiThread {
                            if (!engagement.isAttachedToWindow) return@runOnUiThread
                            // The library displays the number of ratings, not the average score.
                            ratingValue.text = compactCount(count)
                            viewsValue.text = compactCount(views)
                        }
                    }
                }
                val engagementTarget = EngagementRefreshTarget(engagement, refreshEngagement)
                engagementRefreshTargets += engagementTarget
                scheduleEngagementRefresh(engagementTarget)

                slot.addView(card, FrameLayout.LayoutParams(-1, -2))
                }
                runWhenVisible(slot) { buildCard() }

                if (gridMode) {
                    val row = currentGridRow?.takeUnless { it.childCount == 2 }
                        ?: LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.TOP
                        }.also { newRow ->
                            currentGridRow = newRow
                            grid.addView(newRow, LinearLayout.LayoutParams(-1, -2))
                        }
                    row.addView(
                        slot,
                        LinearLayout.LayoutParams(0, -2, 1f).apply {
                            marginStart = dp(4)
                            marginEnd = dp(4)
                            bottomMargin = dp(10)
                        }
                    )
                } else {
                    carousel.addView(
                        slot,
                        LinearLayout.LayoutParams(dp(coverCardWidthDp), -2).apply {
                            marginStart = dp(5)
                            marginEnd = dp(5)
                        }
                    )
                }
            }
            if (gridMode) {
                // A final row with one remaining game must keep the same two-column
                // card width as every other row instead of stretching across the grid.
                currentGridRow?.takeIf { it.childCount == 1 }?.addView(
                    View(activity).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams(0, dp(cardSlotMinHeightDp), 1f).apply {
                        marginStart = dp(4)
                        marginEnd = dp(4)
                        bottomMargin = dp(10)
                    }
                )
                renderTarget.addView(grid, LinearLayout.LayoutParams(-1, -2))
            } else {
                // In the ALL library view, each game card participates in a subtle
                // 3D cover-flow as its position changes inside the horizontal rail.
                val motionEnabled = activity.getSharedPreferences(
                    "app_settings", Activity.MODE_PRIVATE
                ).getBoolean("animations", true)
                if (selected == "ALL" && motionEnabled) {
                    horizontal.clipChildren = false
                    horizontal.clipToPadding = false
                    carousel.clipChildren = false
                    carousel.clipToPadding = false

                    // Coalesce scroll callbacks to one update per display frame and
                    // transform only cards near the viewport. Updating every card on
                    // every scroll event made long libraries do O(all cards) UI work.
                    var depthUpdatePosted = false
                    val updateDepthOnNextFrame = Runnable {
                        depthUpdatePosted = false
                        if (horizontal.width <= 0 || carousel.childCount == 0) return@Runnable
                        val center = horizontal.scrollX + horizontal.width / 2f
                        val slotStep = dp(coverCardWidthDp + 10).coerceAtLeast(1)
                        val firstVisible = ((horizontal.scrollX / slotStep) - 2)
                            .coerceAtLeast(0)
                        val lastVisible = (((horizontal.scrollX + horizontal.width) / slotStep) + 2)
                            .coerceAtMost(carousel.childCount - 1)
                        for (index in firstVisible..lastVisible) {
                            val slot = carousel.getChildAt(index)
                            if (slot.width <= 0) continue
                            val relative = ((slot.left + slot.width / 2f - center) /
                                slot.width.toFloat()).coerceIn(-1.35f, 1.35f)
                            val depth = kotlin.math.abs(relative).coerceIn(0f, 1f)
                            slot.pivotX = slot.width / 2f
                            slot.pivotY = slot.height * 0.48f
                            slot.cameraDistance = dp(1400).toFloat()
                            slot.rotationY = 0f
                            slot.rotationX = 0f
                            slot.scaleX = 1f - depth * 0.035f
                            slot.scaleY = 1f - depth * 0.035f
                            slot.translationY = depth * dp(3).toFloat() -
                                (1f - depth) * dp(2).toFloat()
                            slot.translationZ = dp(4) * (1f - depth)
                            slot.elevation = (dp(3) + dp(4) * (1f - depth)).toFloat()
                            slot.alpha = 1f - depth * 0.06f
                        }
                    }
                    fun scheduleDepthUpdate() {
                        if (depthUpdatePosted) return
                        depthUpdatePosted = true
                        horizontal.postOnAnimation(updateDepthOnNextFrame)
                    }

                    horizontal.setOnScrollChangeListener { _, _, _, _, _ ->
                        scheduleDepthUpdate()
                    }
                    horizontal.post { scheduleDepthUpdate() }
                    carousel.post { scheduleDepthUpdate() }
                }
                horizontal.addView(carousel, FrameLayout.LayoutParams(-2, -2))
                renderTarget.addView(horizontal, LinearLayout.LayoutParams(-1, -2))
            }
        }
        publishRenderedContent()
    }

    private fun compactCount(value: Long): String = when {
        value < 0 -> "—"
        value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
        value >= 1_000 -> String.format(Locale.US, "%.1fK", value / 1_000.0)
        else -> value.toString()
    }
}
