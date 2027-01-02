package com.marcorx6.library.ui.library

import com.marcorx6.library.ui.*

import android.content.Context
import android.view.View

import android.widget.LinearLayout
import android.widget.TextView
import com.marcorx6.library.data.Game

/** Owns main library screen composition and its view lifecycle. */
internal class MainLibraryFeature(
    context: Context,
    setContentView: (View) -> Unit,
    darkMode: () -> Boolean,
    currentLanguage: () -> String,
    dp: (Int) -> Int,
    translate: (String) -> String,
    rounded: (Int, Int) -> android.graphics.drawable.GradientDrawable,
    createText: (String, Float, Int, Boolean) -> TextView,
    games: () -> List<Game>,
    bg: Int,
    panel: Int,
    red: Int,
    white: Int,
    gray: Int,
    adminSession: () -> Boolean,
    getSelected: () -> String,
    setSelected: (String) -> Unit,
    getSortMode: () -> String,
    setSortMode: (String) -> Unit,
    setFilters: (LinearLayout) -> Unit,
    setCountText: (TextView) -> Unit,
    setGameList: (LinearLayout) -> Unit,
    renderGames: () -> Unit,
    toggleDarkMode: () -> Unit,
    showAppearanceSettings: () -> Unit,
    showAdvancedFilters: () -> Unit,
    showGameDialog: () -> Unit,
    showProfile: () -> Unit,
    showDownloads: () -> Unit,
    showFtpManager: () -> Unit,
    showArchiveExtractor: () -> Unit,
    loadCover: (android.widget.ImageView, String, String) -> Unit,
    showDetails: (Game) -> Unit,
    applyTypography: (android.view.View) -> Unit,
    applyUnifiedSkin: (android.view.View) -> Unit,
    applyMotionPreferences: (android.view.View) -> Unit,
    showNotifications: () -> Unit,
    showMessages: () -> Unit,
    loadDownloadCount: (Game, (Long) -> Unit) -> Unit
) {
    private val controller = MainLibraryInterfaceController(
        context = context,
        setContentView = setContentView,
        darkMode = darkMode,
        currentLanguage = currentLanguage,
        dp = dp,
        tr = translate,
        rounded = rounded,
        createText = createText,
        games = games,
        bg = bg,
        panel = panel,
        red = red,
        white = white,
        gray = gray,
        adminSession = adminSession,
        getSelected = getSelected,
        setSelected = setSelected,
        getSortMode = getSortMode,
        setSortMode = setSortMode,
        setFilters = setFilters,
        setCountText = setCountText,
        setGameList = setGameList,
        renderGames = renderGames,
        toggleDarkMode = toggleDarkMode,
        showAppearanceSettings = showAppearanceSettings,
        showAdvancedFilters = showAdvancedFilters,
        showGameDialog = showGameDialog,
        showProfile = showProfile,
        showDownloads = showDownloads,
        showFtpManager = showFtpManager,
        showArchiveExtractor = showArchiveExtractor,
        loadCover = loadCover,
        showDetails = showDetails,
        applyTypography = applyTypography,
        applyUnifiedSkin = applyUnifiedSkin,
        applyMotionPreferences = applyMotionPreferences,
        showNotifications = showNotifications,
        showMessages = showMessages,
        loadDownloadCount = loadDownloadCount
    )

    fun openCategoryFromSection(category: String, title: String) = controller.openCategoryFromSection(category, title)
    fun refreshPalette(bg: Int, panel: Int, red: Int, white: Int, gray: Int) =
        controller.updatePalette(bg, panel, red, white, gray)
    fun create() = controller.create()
    fun restoreHomeIfDiscoveryList() = controller.restoreHomeIfDiscoveryList()
    fun refreshHomeDiscoverySections() = controller.refreshHomeDiscoverySections()
    fun refreshHomeDownloadCount(game: Game) = controller.refreshHomeDownloadCount(game)
    fun updateAdminAction() = controller.updateAdminAction()
    fun dispose() = controller.dispose()
}
