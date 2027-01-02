
package com.marcorx6.library.ui.activity

import com.marcorx6.library.BuildConfig
import com.marcorx6.library.security.NativeSecurityConfig
import com.marcorx6.library.R

import com.marcorx6.library.ui.appearance.AppearanceRuntimeFeature
import com.marcorx6.library.ui.appearance.AppearancePaletteRuntimeFeature
import com.marcorx6.library.ui.blog.BloggerRuntimeFeature
import com.marcorx6.library.ui.covers.CoverRuntimeFeature
import com.marcorx6.library.ui.covers.CoverUploadRuntimeFeature
import com.marcorx6.library.ui.data.GameDataRuntimeFeature
import com.marcorx6.library.ui.experience.UserExperienceRuntimeFeature
import com.marcorx6.library.ui.game.GameExperienceRuntimeFeature
import com.marcorx6.library.ui.library.MainLibraryRuntimeFeature
import com.marcorx6.library.ui.ftp.ConsoleFtpManagerFeature
import com.marcorx6.library.ui.archive.ArchiveManagerFeature
import com.marcorx6.library.ui.GameImportMerger
import com.marcorx6.library.ui.LanguageTranslator
import com.marcorx6.library.ui.library.MainLibraryViewState
import com.marcorx6.library.data.Game
import com.marcorx6.library.data.GameEngagementRepository
import com.marcorx6.library.data.DownloadStoragePreferences
import com.marcorx6.library.data.DownloadDestination
import com.marcorx6.library.data.auth.FirebaseSessionCoordinator
import com.marcorx6.library.data.auth.FirebaseAuthRepository
import com.marcorx6.library.data.auth.FirebasePushTokenRepository
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.marcorx6.library.data.auth.FirebaseUserDocumentRepository
import com.marcorx6.library.ui.auth.FirebaseAccountController
import com.marcorx6.library.ui.auth.GoogleAccountRuntimeFeature
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.OnBackPressedCallback
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.net.Uri
import android.view.View
import android.widget.*

class MainActivity : ComponentActivity() {

    private companion object {
        var startupExperienceShown = false
        const val AUTOMATIC_UPDATE_CHECK_INTERVAL_MS = 15_000L
        const val STARTUP_UPDATE_RETRY_INTERVAL_MS = 2_000L
    }

    private val appUpdateChecker by lazy { com.marcorx6.library.ui.AppUpdateChecker(this, ::tr) }
    private val automaticUpdateCheckHandler by lazy { android.os.Handler(mainLooper) }
    private val automaticUpdateCheckRunnable: Runnable by lazy {
        Runnable {
            if (isFinishing || isDestroyed ||
                !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            ) {
                return@Runnable
            }
            // Startup/splash can take longer on slower devices. Keep the foreground
            // poll alive until the first screen is ready instead of silently losing
            // the recurring checker when its first tick arrives too early.
            if (!startupReady) {
                automaticUpdateCheckHandler.postDelayed(
                    automaticUpdateCheckRunnable,
                    STARTUP_UPDATE_RETRY_INTERVAL_MS
                )
                return@Runnable
            }

            // Check repeatedly while the Activity remains visible. A release published
            // after launch is therefore enforced without requiring an app restart.
            appUpdateChecker.checkAutomatically(force = false, showDialog = true)
            if (userExperienceRuntimeFeature.isSetupCompleted()) {
                bloggerRuntimeFeature.syncIfStale()
            }
            automaticUpdateCheckHandler.postDelayed(
                automaticUpdateCheckRunnable,
                AUTOMATIC_UPDATE_CHECK_INTERVAL_MS
            )
        }
    }

    // While the library is being rebuilt, Back must remain free to finish the Activity.
    private var renderingMainLibrary = false
    // Startup stays behind the splash until the mandatory-update decision is known.
    private var startupReady = false
    private var startupUpdateRequired: Boolean? = null
    private var startupContinuation: (() -> Unit)? = null

    private val archiveDocumentsPicker: ActivityResultLauncher<Array<String>> = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        archiveManagerFeature.onArchivesPicked(uris)
    }

    private var pendingFtpDownloadPath: String? = null
    private val ftpUploadPicker: ActivityResultLauncher<Array<String>> = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            consoleFtpManagerFeature.onUploadFilePicked(uri)
        }
    }
    private val ftpDownloadPicker: ActivityResultLauncher<String> = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val remotePath = pendingFtpDownloadPath
        pendingFtpDownloadPath = null
        if (uri != null && remotePath != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            consoleFtpManagerFeature.onDownloadDestinationPicked(uri, remotePath)
        }
    }

    private var pendingFtpDownloadFolderPath: String? = null
    private val ftpUploadFolderPicker: ActivityResultLauncher<Uri?> = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            consoleFtpManagerFeature.onUploadFolderPicked(uri)
        }
    }
    private val ftpDownloadFolderPicker: ActivityResultLauncher<Uri?> = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val remotePath = pendingFtpDownloadFolderPath
        pendingFtpDownloadFolderPath = null
        if (uri != null && remotePath != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            consoleFtpManagerFeature.onDownloadFolderDestinationPicked(uri, remotePath)
        }
    }

    private val secondaryScreenBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (!libraryRuntimeFeature.restoreHomeIfDiscoveryList()) createInterface()
        }
    }

    private fun cancelScreenMotion(view: View) {
        // The outgoing root is detached immediately after this call. Cancel its own
        // transition without recursively visiting every game card; card reveal work
        // cancels itself from its detach listener.
        view.animate().cancel()
        view.clearAnimation()
        view.alpha = 1f
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        if (view is android.view.ViewGroup) view.layoutTransition = null
    }

    private fun showRootScreen(view: View) {
        secondaryScreenBackCallback.isEnabled = !renderingMainLibrary &&
            (view.tag as? String) != "marco_screen:main_library"
        // Finish outgoing transitions before replacing the screen, then normalize the incoming root.
        val content = findViewById<android.view.ViewGroup>(android.R.id.content)
        for (index in 0 until content.childCount) cancelScreenMotion(content.getChildAt(index))
        // Render each incoming page at its final visual state. A full-screen fade
        // can expose a blank frame while image-heavy pages decode covers on slower
        // devices. Keep deliberate in-screen motion, but skip root entrance fades.
        view.animate().cancel()
        view.alpha = 1f
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        // Apply one direction policy to every full-screen page. This prevents mixed
        // RTL/LTR roots from reversing tab order or pushing icons into adjacent labels.
        val pageLanguage = appearanceRuntimeFeature.currentLanguage()
        val isRtlPage = pageLanguage.equals("ar", ignoreCase = true)
        view.layoutDirection = if (isRtlPage) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        view.textDirection = if (isRtlPage) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        // Translate once before the first draw. A permanent global-layout listener
        // repeatedly traversed the entire view tree and could trigger needless text
        // updates during scrolling/resizing, contributing to visible flicker.
        LanguageTranslator.translateViewTree(view, pageLanguage)
        com.marcorx6.library.AppDiagnostics.setScreen(
            (view.tag as? String)?.takeIf { it.startsWith("marco_screen:") }
                ?: view.javaClass.simpleName
        )
        com.marcorx6.library.AppDiagnostics.log("INFO", "Navigation", "Root view rendered: ${view.javaClass.simpleName}")

        // Use one stable app-owned top bar on every Activity screen. The Android
        // status bar remains visible; the app bar receives the status-bar inset
        // so page content always begins below both bars instead of drawing behind them.
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val screenHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Use the exact same computed surface as the rest of the app. This keeps
            // the page host, system-bar backing and cards visually coherent for every
            // selected accent instead of leaving a fixed neutral strip behind pages.
            background = com.marcorx6.library.ui.MaterialGlassSurface.drawable(::dp, isDarkMode(), red, 0, 0.98f)
        }
        screenHost.addView(createApplicationTopBar())

        // The shared app bar is the single owner of the status-bar/cutout inset.
        // Several legacy pages also install their own system-bar listeners; without
        // isolating the content subtree they apply the same top inset a second time,
        // exposing the host's dark backing surface as a temporary black gap.
        // A cached library root may still belong to the detached page host from
        // the previous screen. Detach it before reusing the same view tree.
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        val pageHost = android.widget.FrameLayout(this).apply {
            clipToPadding = false
            clipChildren = false
            addView(view, android.widget.FrameLayout.LayoutParams(-1, -1))
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(pageHost) { _, insets ->
            val withoutTopBars = androidx.core.view.WindowInsetsCompat.Builder(insets)
                .setInsets(
                    androidx.core.view.WindowInsetsCompat.Type.statusBars() or
                        androidx.core.view.WindowInsetsCompat.Type.displayCutout(),
                    androidx.core.graphics.Insets.NONE
                )
                .build()
            withoutTopBars
        }
        screenHost.addView(pageHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(screenHost)
        androidx.core.view.ViewCompat.requestApplyInsets(screenHost)
        com.marcorx6.library.ui.KeyboardLayoutController.install(this, view)
        activityServicesRuntimeFeature.applySystemBarAppearance()
        applyMotionPreferences(screenHost)
        // Skin the actual Activity content root, not only the page body. This
        // includes the shared app bar and every screen child in one pass.
        applyUnifiedSkin(screenHost)
        // Full-screen root fade removed to prevent navigation flashes.
    }

    /**
     * The top bar is intentionally excluded from generic skin traversal because it
     * owns explicit palette colors. Rebuild it when the palette changes so it never
     * keeps the previous accent while the rest of the page updates live.
     */
    private fun refreshApplicationTopBar() {
        val current = window.decorView.findViewWithTag<View>("marco_primary_topbar") ?: return
        val parent = current.parent as? android.view.ViewGroup ?: return
        val index = parent.indexOfChild(current)
        if (index < 0) return
        val layoutParams = current.layoutParams
        parent.removeViewAt(index)
        parent.addView(createApplicationTopBar(), index, layoutParams)
    }

    private fun createApplicationTopBar(): View {
        val dark = isDarkMode()
        // Shared medium-glass Material surface; the selected accent palette remains the tint source.
        val foreground = if (dark) android.graphics.Color.rgb(238, 241, 246)
            else android.graphics.Color.rgb(25, 29, 36)
        val silver = red

        val topBar = LinearLayout(this).apply {
            tag = "marco_primary_topbar"
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(-1, dp(62))
        }
        val title = TextView(this).apply {
            text = "MARCO RX6"
            textSize = 18f
            setTextColor(foreground)
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            letterSpacing = 0.06f
            gravity = android.view.Gravity.CENTER_VERTICAL
            maxLines = 1
            contentDescription = "MARCO RX6"
        }
        row.addView(title, LinearLayout.LayoutParams(0, -1, 1f))

        fun action(icon: Int, label: String, click: () -> Unit): ImageView =
            ImageView(this).apply {
                setImageResource(icon)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                imageTintList = android.content.res.ColorStateList.valueOf(silver)
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                contentDescription = label
                isClickable = true
                isFocusable = true
                setPadding(dp(8), dp(8), dp(8), dp(8))
                minimumWidth = dp(44)
                minimumHeight = dp(44)
                if (android.os.Build.VERSION.SDK_INT >= 23) {
                    this.foreground = android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(
                            android.graphics.Color.argb(72, android.graphics.Color.red(red),
                            android.graphics.Color.green(red), android.graphics.Color.blue(red))
                        ),
                        null,
                        android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL
                            setColor(android.graphics.Color.WHITE)
                        }
                    )
                }
                setOnClickListener {
                    com.marcorx6.library.AppDiagnostics.recordAction("Top bar: $label")
                    click()
                }
            }

        row.addView(action(
            R.drawable.ic_action_notifications, tr("الإشعارات")
        ) { firebaseAccountController.openNotificationsFromLibrary() },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(3) })
        row.addView(action(
            R.drawable.ic_action_community, tr("قنوات المجتمع")
        ) {
            com.marcorx6.library.ui.CommunityChannelsController(
                activity = this,
                dp = ::dp,
                makeText = ::makeText,
                translate = ::tr,
                isDarkMode = ::isDarkMode,
                red = { red },
                showRootScreen = ::showRootScreen,
                onBack = ::createInterface
            ).showDirectory()
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(3) })
        row.addView(action(
            R.drawable.ic_action_settings, tr("الإعدادات")
        ) { appearanceRuntimeFeature.showAppearanceSettings() },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(3) })
        row.addView(action(
            if (dark) R.drawable.ic_action_sun else R.drawable.ic_action_moon,
            tr(if (dark) "الوضع الفاتح" else "الوضع الداكن")
        ) {
            com.marcorx6.library.AppDiagnostics.recordAction("Toggle appearance mode")
            // Use the same preference store read by AppearancePaletteRuntimeFeature.
            appearancePreferences().edit()
                .putBoolean("dark_mode", !isDarkMode())
                .apply()
            recreate()
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(3) })

        topBar.addView(row)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(topBar) { target, insets ->
            val statusTop = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.statusBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            ).top
            if (target.paddingTop != statusTop) target.setPadding(0, statusTop, 0, 0)
            insets
        }
        return topBar
    }

    private val downloadStoragePreferences by lazy { DownloadStoragePreferences(applicationContext) }

    private val gameEngagementRepository by lazy { GameEngagementRepository() }

    private val firebaseSessionCoordinator: FirebaseSessionCoordinator by lazy {
        FirebaseSessionCoordinator(
            onAuthenticatedUser = {
                // Re-register the FCM device after Firebase restores or changes
                // the signed-in account, even if the first Activity sync ran too early.
                FirebasePushTokenRepository(this).syncCurrentToken()
            }
        )
    }
    private val firebaseAuthRepository: FirebaseAuthRepository by lazy {
        FirebaseAuthRepository()
    }
    private val firebaseUserDocumentRepository: FirebaseUserDocumentRepository by lazy {
        FirebaseUserDocumentRepository()
    }

    private fun saveFirebaseProfile(nickname: String) {
        val user = firebaseAuthRepository.currentUser ?: return
        firebaseUserDocumentRepository.saveProfile(
            uid = user.uid,
            displayName = nickname,
            bio = null,
            photoUrl = user.photoUrl?.toString()
        ).addOnFailureListener { error ->
            android.util.Log.w("MarcoFirebaseProfile", "Cloud profile save failed; local profile was saved", error)
        }
    }
    private val firebaseAccountControllerDelegate: Lazy<FirebaseAccountController> = lazy {
        FirebaseAccountController(
            activity = this,
            authRepository = firebaseAuthRepository,
            onAccountChanged = {
                // Keep anonymous visitor sessions available after sign-out or deletion.
                firebaseSessionCoordinator.ensureGuestSession()
                createInterface()
            },
            onSignedIn = {
                FirebasePushTokenRepository(this).syncCurrentToken()
        com.marcorx6.library.ui.AppUpdateChecker.resumePendingUpdate(this)
                // After authentication, open the editable account profile directly.
                showFirebaseAccount()
            },
            launchGoogleSignIn = { intent -> activityResultRuntimeFeature.launchFirebaseGoogleSignIn(intent) },
            launchAdminGoogleSignIn = { intent -> activityResultRuntimeFeature.launchGoogleSignIn(intent) },
            signOutAdmin = {
                // Clear the admin UI state immediately. FirebaseAccountController invokes
                // onAccountChanged once after this, so avoid a second competing screen rebuild.
                googleAccountRuntimeFeature.isAdminSession = false
                googleAccountRuntimeFeature.signOut { }
            },
            styleDialog = ::styleAlertDialog,
            setContentView = ::showRootScreen,
            onBack = ::createInterface,
            dp = ::dp,
            isDarkMode = ::isDarkMode,
            applyUnifiedSkin = ::applyUnifiedSkin,
            launchProfilePhotoPicker = { intent -> activityResultRuntimeFeature.launchProfileAvatar(intent) },
            translate = ::tr,
            games = { games },
            loadCover = coverRuntimeFeature::load,
            openGameDetails = { game -> gameExperienceFeature.showDetails(game) },
            gameEngagementRepository = gameEngagementRepository,
            openGameNotification = ::openGameNotification
        )
    }

    private val firebaseAccountController: FirebaseAccountController by firebaseAccountControllerDelegate

    private fun showFirebaseAccount() = firebaseAccountController.show()

    private val activityServicesRuntimeFeature: ActivityServicesRuntimeFeature by lazy {
        ActivityServicesRuntimeFeature(this, ::styleAlertDialog, ::isDarkMode, ::tr, ::showRootScreen, ::createInterface) { source ->
            bloggerRuntimeFeature.refreshGame(source) { refreshed ->
                if (refreshed != null) gameExperienceFeature.showDetails(refreshed)
                else Toast.makeText(this, tr("تعذر تحديث معلومات اللعبة من المصدر؛ تحقق من الاتصال بالإنترنت"), Toast.LENGTH_LONG).show()
            }
        }
    }

    private val appearancePaletteFeature: AppearancePaletteRuntimeFeature by lazy { AppearancePaletteRuntimeFeature(this) }

    // A palette selection can happen while a page, RecyclerView or dialog is
    // already alive. Re-skin the current window immediately instead of waiting
    // for navigation or an Activity restart.
    private val appearancePreferenceListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == com.marcorx6.library.ui.AccentPalette.PREFERENCE_KEY || key == "dark_mode") {
                window.decorView.post {
                    if (!isFinishing && !isDestroyed) {
                        refreshApplicationTopBar()
                        applyUnifiedSkin(window.decorView)
                        // Main-library renderers keep cached palette values for fast list updates.
                        // Refresh those values too, so the next card/filter render uses the new accent.
                        if (libraryRuntimeFeatureDelegate.isInitialized()) {
                            libraryRuntimeFeature.refreshPalette(bg, panel, red, white, gray)
                        }
                        activityServicesRuntimeFeature.applySystemBarAppearance()
                    }
                }
            }
        }

    private fun appearancePreferences() = appearancePaletteFeature.preferences()
    private fun isDarkMode() = appearancePaletteFeature.isDarkMode()
    private val bg: Int get() = appearancePaletteFeature.bg
    private val panel: Int get() = appearancePaletteFeature.panel
    private val red: Int get() = appearancePaletteFeature.red
    private val white: Int get() = appearancePaletteFeature.white
    private fun accentForeground(): Int = appearancePaletteFeature.accentForeground()
    private val gray: Int get() = appearancePaletteFeature.gray

    private val games: MutableList<Game> get() = gameDataRuntimeFeature.games
    private val coverRuntimeFeatureDelegate: Lazy<CoverRuntimeFeature> = lazy {
        CoverRuntimeFeature(applicationContext, filesDir) { games }
    }
    private val coverRuntimeFeature: CoverRuntimeFeature by coverRuntimeFeatureDelegate

    private val libraryViewState: MainLibraryViewState get() = libraryRuntimeFeature.viewState

    private val coverFeature: CoverUploadRuntimeFeature by lazy {
        CoverUploadRuntimeFeature(
            context = this,
            filesDir = filesDir,
            contentResolver = contentResolver,
            accessToken = googleAccountRuntimeFeature::driveToken,
            executeIo = { task -> activityServicesRuntimeFeature.ioExecutor.execute { task() } },
            postToUi = activityServicesRuntimeFeature::postToUi,
            loadCover = coverRuntimeFeature::load,
            deleteCoverFileIfUnused = coverRuntimeFeature::deleteIfUnused,
            dp = ::dp,
            white = { white },
            styleDialog = ::styleAlertDialog,
            translate = ::tr,
            launchCoverPicker = activityResultRuntimeFeature::launchCoverPicker
        )
    }

    private val googleAccountRuntimeFeature: GoogleAccountRuntimeFeature by lazy {
        GoogleAccountRuntimeFeature(applicationContext, ::tr)
    }
    private val gameDataRuntimeFeature: GameDataRuntimeFeature by lazy { GameDataRuntimeFeature(this) }
    private val userExperienceRuntimeFeature: UserExperienceRuntimeFeature by lazy {
        UserExperienceRuntimeFeature(
            activity = this,
            contentResolver = contentResolver,
            filesDir = filesDir,
            executor = activityServicesRuntimeFeature.ioExecutor,
            postToUi = activityServicesRuntimeFeature::postToUi,
            settings = getSharedPreferences("app_settings", MODE_PRIVATE),
            appearancePreferences = ::appearancePreferences,
            games = { games },
            dp = ::dp,
            rounded = ::rounded,
            makeText = { value, size, color, bold -> makeText(value, size, color, bold) },
            makeInput = ::makeInput,
            translate = ::tr,
            currentLanguage = appearanceRuntimeFeature::currentLanguage,
            isDarkMode = ::isDarkMode,
            panel = { panel },
            red = { red },
            white = { white },
            gray = { gray },
            showLanguagePicker = appearanceRuntimeFeature::showLanguagePicker,
            showNotificationSettings = activityServicesRuntimeFeature::showNotificationSettings,
            showAccount = ::showFirebaseAccount,
            saveCloudProfile = ::saveFirebaseProfile,
            launchAvatarPicker = activityResultRuntimeFeature::launchProfileAvatar,
            styleAlertDialog = ::styleAlertDialog,
            applyUnifiedSkin = ::applyUnifiedSkin,
            applyMotionPreferences = ::applyMotionPreferences,
            onAvatarSaved = {
                Toast.makeText(this, tr("تم تحديث صورة الملف الشخصي"), Toast.LENGTH_SHORT).show()
                userExperienceRuntimeFeature.showProfile()
            },
            onAvatarError = { message ->
                Toast.makeText(this, "${tr("تعذر حفظ الصورة")}: $message", Toast.LENGTH_LONG).show()
            },
            isNotificationsEnabled = activityServicesRuntimeFeature::areNotificationsEnabled,
            setNotificationsEnabled = activityServicesRuntimeFeature::setNotificationsEnabled,
            scheduleNotifications = activityServicesRuntimeFeature::scheduleNotifications,
            cancelNotifications = activityServicesRuntimeFeature::cancelNotifications,
            requestNotificationPermission = activityServicesRuntimeFeature::requestNotificationPermissionIfNeeded,
            launchDownloadFolderPicker = activityResultRuntimeFeature::launchDownloadFolderPicker,
            downloadFolderName = downloadStoragePreferences::displayName,
            onPlatformSelected = { libraryViewState.selected = it },
            recreateActivity = ::recreate,
            showFirstRunSetup = ::showFirstRunSetup,
            showProfileForStartup = { userExperienceRuntimeFeature.showProfile() },
            setContentView = ::showRootScreen,
            onBack = ::createInterface,
            startupUpdateDecisionReady = { startupUpdateRequired != null }
        )
    }

    private var pendingGallerySelection: ((List<Uri>) -> Unit)? = null

    private val bloggerRuntimeFeature: BloggerRuntimeFeature by lazy {
        BloggerRuntimeFeature(
            activity = this,
            services = googleAccountRuntimeFeature.bloggerServices,
            executor = activityServicesRuntimeFeature.ioExecutor,
            currentAccount = googleAccountRuntimeFeature::currentAccount,
            currentBlogId = { googleAccountRuntimeFeature.blogId },
            setAdmin = { googleAccountRuntimeFeature.isAdminSession = it },
            isAdminSession = { googleAccountRuntimeFeature.isAdminSession },
            postToUi = activityServicesRuntimeFeature::postToUi,
            // Permission checks finish asynchronously. Refresh only the visible game list;
            // rebuilding the Activity root here would eject users from whichever section
            // they opened while Blogger access was being verified.
            refreshUi = ::renderGames,
            merge = { imported -> GameImportMerger.merge(gameDataRuntimeFeature.libraryStore, imported) },
            setBlogId = { googleAccountRuntimeFeature.blogId = it },
            refreshAccess = { bloggerRuntimeFeature.refreshAccess() },
            renderGames = ::renderGames,
            gameLibraryStore = gameDataRuntimeFeature.libraryStore,
            dp = ::dp,
            bg = { bg },
            isDarkMode = ::isDarkMode,
            panel = { panel },
            white = { white },
            gray = { gray },
            red = { red },
            makeText = { value, size, color, bold -> makeText(value, size, color, bold) },
            makeInput = ::makeInput,
            rounded = ::rounded,
            accentForeground = ::accentForeground,
            executeIo = { task -> activityServicesRuntimeFeature.ioExecutor.execute { task() } },
            styleAlertDialog = ::styleAlertDialog,
            applyUnifiedSkin = ::applyUnifiedSkin,
            setContentView = ::showRootScreen,
            onBack = ::createInterface,
            translate = ::tr,
            setCoverFields = { url, preview ->
                coverFeature.state.urlField = url
                coverFeature.state.preview = preview
            },
            pendingCoverLocalPath = { coverFeature.state.pendingLocalPath },
            setPendingCoverLocalPath = { coverFeature.state.pendingLocalPath = it },
            pendingCoverPublicUrl = { coverFeature.state.pendingPublicUrl },
            setPendingCoverPublicUrl = { coverFeature.state.pendingPublicUrl = it },
            coverUploadInProgress = { coverFeature.state.inProgress },
            loadCover = coverRuntimeFeature::load,
            chooseCover = coverFeature::chooseCover,
            chooseGalleryImages = { callback ->
                pendingGallerySelection = callback
                activityResultRuntimeFeature.launchGalleryPicker()
            },
            uploadGalleryImages = { uris, callback ->
                coverFeature.uploadGalleryImages(uris, callback)
            },
            deleteCoverFileIfUnused = coverRuntimeFeature::deleteIfUnused,
            resetCoverUploadFailed = { coverFeature.state.resetFailure() },
            saveGames = gameDataRuntimeFeature::saveGames
        )
    }

    private val activityResultRuntimeFeature: ActivityResultRuntimeFeature = ActivityResultRuntimeFeature(
        activity = this,
        onGoogleSignInResult = { data ->
            googleAccountRuntimeFeature.handleSignInResult(
                data = data,
                onSuccess = {
                    // Blogger/Drive OAuth is intentionally a separate Google session
                    // from the optional Firebase MARCO profile. Do not reject a valid
                    // Blogger owner account just because its email differs from Firebase.
                    googleAccountRuntimeFeature.isAdminSession = false
                    createInterface()
                    Toast.makeText(
                        this,
                        tr("تم ربط حساب Google؛ جارٍ تحميل مدونة MARCO والتحقق من صلاحيات النشر…"),
                        Toast.LENGTH_LONG
                    ).show()
                    // Resolve the active blog ID before checking write access. This also
                    // handles fresh installs where no Blogger blog ID has been cached yet.
                    bloggerRuntimeFeature.sync(showResult = false)
                },
                onFailure = { message ->
                    googleAccountRuntimeFeature.isAdminSession = false
                    createInterface()
                    Toast.makeText(this, "${tr("فشل تسجيل الدخول إلى Google")}: $message", Toast.LENGTH_LONG).show()
                }
            )
        },
        onFirebaseGoogleSignInResult = { data -> firebaseAccountController.handleGoogleSignInResult(data) },
        onAvatarSelected = { uri -> firebaseAccountController.handleProfilePhotoSelected(uri) },
        onCoverSelected = { uri -> coverFeature.selectionController.handle(uri) },
        onGalleryImagesSelected = { uris ->
            val callback = pendingGallerySelection
            pendingGallerySelection = null
            callback?.invoke(uris)
        },
        onDownloadFolderSelected = { uri ->
            try {
                downloadStoragePreferences.saveTree(uri)
                Toast.makeText(this, "${tr("تم حفظ مجلد التنزيلات")}: ${downloadStoragePreferences.displayName()}", Toast.LENGTH_LONG).show()
            } catch (error: Exception) {
                Toast.makeText(this, "${tr("تعذر حفظ صلاحية المجلد")}: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    )

    private val lifecycleCoordinator: MainActivityLifecycleCoordinator by lazy {
        MainActivityLifecycleCoordinator(
            activity = this,
            initializePreferredPlatform = { libraryRuntimeFeature.initializePreferredPlatform() },
            applySystemBarAppearance = activityServicesRuntimeFeature::applySystemBarAppearance,
            createNotificationChannel = activityServicesRuntimeFeature::createNotificationChannel,
            loadGames = gameDataRuntimeFeature::loadGames,
            restoreAdminSession = { bloggerRuntimeFeature.refreshAccess() },
            createInterface = {
                val continueStartup = {
                    startupContinuation = null
                    val cachedMandatoryUpdate = appUpdateChecker.showCachedRequiredUpdateIfPresent()
                    val mandatoryUpdate = startupUpdateRequired == true || cachedMandatoryUpdate
                    if (mandatoryUpdate) {
                        startupUpdateRequired = true
                        com.marcorx6.library.AppDiagnostics.log(
                            "INFO", "AppUpdate", "Mandatory update blocks initial library composition"
                        )
                    } else {
                        createInterface()
                        startupReady = true
                        automaticUpdateCheckHandler.removeCallbacks(automaticUpdateCheckRunnable)
                        automaticUpdateCheckHandler.post(automaticUpdateCheckRunnable)
                        // A notification can launch MainActivity before the splash finishes.
                        // Replay its still-unconsumed intent only after the main UI is ready.
                        handleDownloadNotificationIntent()
                    }
                }
                if (startupUpdateRequired == null) {
                    startupContinuation = continueStartup
                } else {
                    continueStartup()
                }
            },
            showStartupExperience = { onStartupFinished ->
                if (!startupExperienceShown) {
                    startupExperienceShown = true
                    showStartupExperience(onStartupFinished)
                } else {
                    onStartupFinished()
                }
            },
            setupCompleted = userExperienceRuntimeFeature::isSetupCompleted,
            notificationsEnabled = activityServicesRuntimeFeature::areNotificationsEnabled,
            scheduleNotifications = activityServicesRuntimeFeature::scheduleNotifications,
            requestNotificationPermission = activityServicesRuntimeFeature::requestNotificationPermissionIfNeeded,
            syncFromBlog = { bloggerRuntimeFeature.sync(showResult = false) },
            disposeAccount = { if (firebaseAccountControllerDelegate.isInitialized()) firebaseAccountController.dispose() },
            dismissUserExperience = { userExperienceRuntimeFeature.dismiss() },
            disposeLibrary = { libraryRuntimeFeature.dispose() },
            shutdownServices = { activityServicesRuntimeFeature.shutdown() },
            closeCoverRuntime = {
                if (coverRuntimeFeatureDelegate.isInitialized()) coverRuntimeFeature.close()
            }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Download/MARCO RX6 is created implicitly when the first download is saved.
        // Do not create a marker text file or touch shared storage on every app launch.
        com.marcorx6.library.ui.UiDiagnosticsMonitor.install(this)
        com.marcorx6.library.AppDiagnostics.recordAction("MainActivity onCreate")
        com.marcorx6.library.ui.UiDiagnosticsMonitor.logLifecycle(this, "onCreate")
        com.marcorx6.library.AppDiagnostics.log(
            "INFO",
            "ACTIVITY_STATE",
            "savedInstanceStatePresent=${savedInstanceState != null} sdk=${android.os.Build.VERSION.SDK_INT} " +
                "density=${resources.displayMetrics.density} scaledDensity=${resources.displayMetrics.scaledDensity} " +
                "screen=${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels}"
        )
        val appCheckProvider: AppCheckProviderFactory? = when {
            BuildConfig.DEBUG -> DebugAppCheckProviderFactory.getInstance()
            BuildConfig.PLAY_DISTRIBUTION -> PlayIntegrityAppCheckProviderFactory.getInstance()
            else -> null // GitHub/Telegram sideload builds must not require Play Integrity.
        }
        appCheckProvider?.let {
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(it)
        }
        onBackPressedDispatcher.addCallback(this, secondaryScreenBackCallback)
        appearancePreferences().registerOnSharedPreferenceChangeListener(appearancePreferenceListener)
        firebaseSessionCoordinator.start()
        // Resolve a cached mandatory update first. Otherwise check the release API
        // while the splash is visible, but defer its dialog until the splash ends.
        startupUpdateRequired = appUpdateChecker.hasCachedRequiredUpdate()
        if (startupUpdateRequired != true) {
            appUpdateChecker.checkAutomatically(force = true, showDialog = false) { required ->
                startupUpdateRequired = required
                startupContinuation?.invoke()
            }
        }
        lifecycleCoordinator.onCreate()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        com.marcorx6.library.ui.UiDiagnosticsMonitor.logWindowFocus(this, hasFocus)
        if (hasFocus && !isFinishing && !isDestroyed) {
            // Dialogs and external activities can temporarily change system-bar visibility.
            // Reapply the immersive policy only after this Activity regains focus.
            activityServicesRuntimeFeature.applySystemBarAppearance()
            // A mandatory release may be published while a secondary screen or
            // system surface has focus. Recheck as soon as the app regains focus;
            // the in-flight guard prevents overlapping network requests.
            if (hasFocus && startupReady &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            ) {
                appUpdateChecker.checkAutomatically(force = false, showDialog = true)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        com.marcorx6.library.ui.UiDiagnosticsMonitor.logLifecycle(this, "onStart")
        lifecycleCoordinator.onStart()
    }

    override fun onResume() {
        super.onResume()
        com.marcorx6.library.ui.UiDiagnosticsMonitor.logLifecycle(this, "onResume")
        FirebasePushTokenRepository(this).syncCurrentToken()
        firebaseSessionCoordinator.ensureGuestSession()
        lifecycleCoordinator.onResume()
        // A mandatory update may have been discovered while this Activity was stopped.
        // Present the persisted gate immediately on every foreground return.
        if (startupReady) {
            appUpdateChecker.showCachedRequiredUpdateIfPresent()
            appUpdateChecker.checkAutomatically(force = true, showDialog = true)
        }
        // Android may reclaim image drawables while this Activity remains in RAM.
        // Re-request only attached cover views whose drawable is actually missing;
        // existing covers stay in place and never flash a placeholder on resume.
        if (coverRuntimeFeatureDelegate.isInitialized()) {
            coverRuntimeFeature.restoreAttachedCovers(window.decorView)
        }
        // Refresh Blogger metadata on foreground entry; the stale guard keeps
        // the feed request to at most once per minute while the app is active.
        if (userExperienceRuntimeFeature.isSetupCompleted()) {
            bloggerRuntimeFeature.syncIfStale()
        }
        // Check immediately whenever the app enters the foreground. The runnable
        // reschedules itself every 15 seconds until onPause removes it.
        automaticUpdateCheckHandler.removeCallbacks(automaticUpdateCheckRunnable)
        automaticUpdateCheckHandler.post(automaticUpdateCheckRunnable)
        handleDownloadNotificationIntent()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            handleDownloadNotificationIntent()
        }
    }

    private fun handleDownloadNotificationIntent() {
        // Firebase's native background notification tray path adds the original
        // data keys, while foreground service notifications use the push_ prefix.
        // Accept both contracts so taps behave identically in either app state.
        fun pushValue(key: String): String? =
            intent.getStringExtra("push_$key") ?: intent.getStringExtra(key)

        val pushType = pushValue("type")
        if (pushType == "blog_game" || pushType == "game") {
            if (!startupReady) {
                com.marcorx6.library.AppDiagnostics.log(
                    "INFO", "MarcoPush", "Game notification deferred until startup is complete"
                )
                return
            }
            val gameName = pushValue("gameName").orEmpty()
            val platform = pushValue("platform").orEmpty()
            val postUrl = pushValue("postUrl").orEmpty()
            listOf("type", "gameName", "platform", "postUrl").forEach { key ->
                intent.removeExtra("push_$key")
                intent.removeExtra(key)
            }
            window.decorView.post {
                if (!isFinishing && !isDestroyed) openGameNotification(gameName, platform, postUrl)
            }
            return
        }
        if (pushType == "app_update") {
            val releaseUrl = pushValue("releaseUrl")
                ?: NativeSecurityConfig.officialDownloadPage().orEmpty()
            intent.removeExtra("push_type")
            intent.removeExtra("type")
            intent.removeExtra("push_releaseUrl")
            intent.removeExtra("releaseUrl")
            val uri = android.net.Uri.parse(releaseUrl)
            if (uri.scheme == "https" && uri.host == NativeSecurityConfig.officialHost()) {
                window.decorView.post {
                    if (!isFinishing && !isDestroyed) {
                        try {
                            startActivity(android.content.Intent(
                                android.content.Intent.ACTION_VIEW, uri
                            ))
                        } catch (error: android.content.ActivityNotFoundException) {
                            android.util.Log.e("MarcoPush", "No browser can open the official update page", error)
                        }
                    }
                }
            }
            return
        }
        if (pushType == "link_update") {
            val postUrl = pushValue("postUrl").orEmpty()
            listOf("type", "postUrl", "newDownloadUrl", "linkUpdateId").forEach { key ->
                intent.removeExtra("push_$key")
                intent.removeExtra(key)
            }
            val uri = android.net.Uri.parse(postUrl)
            if (uri.scheme == "https") {
                window.decorView.post {
                    if (!isFinishing && !isDestroyed) {
                        runCatching {
                            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri))
                        }.onFailure {
                            android.util.Log.e("MarcoPush", "Unable to open updated game links", it)
                        }
                    }
                }
            }
            return
        }
        if (!intent.getBooleanExtra("open_download_manager", false)) return
        intent.removeExtra("open_download_manager")
        intent.removeExtra("download_id")
        window.decorView.post {
            if (!isFinishing && !isDestroyed) {
                activityServicesRuntimeFeature.showDownloadManager()
            }
        }
    }

    private fun openGameNotification(gameName: String, platform: String, postUrl: String) {
        fun normalizedPlatform(value: String): String = value.uppercase().replace("PLAYSTATION", "PS").filter { it.isLetterOrDigit() }
        val localGame = games.firstOrNull { game ->
            gameName.isNotBlank() && game.name.equals(gameName, ignoreCase = true) &&
                (platform.isBlank() || normalizedPlatform(game.platform) == normalizedPlatform(platform))
        } ?: games.firstOrNull { game -> gameName.isNotBlank() && game.name.equals(gameName, ignoreCase = true) }
        if (localGame != null) {
            gameExperienceFeature.showDetails(localGame)
            return
        }

        val source = runCatching { android.net.Uri.parse(postUrl) }.getOrNull()
        val allowedHosts = setOf("marcorx6.blogspot.com", "www.marcorx6.blogspot.com")
        if (source?.scheme != "https" || source?.host !in allowedHosts) {
            Toast.makeText(this, tr("تعذر العثور على اللعبة في المكتبة."), Toast.LENGTH_LONG).show()
            return
        }
        bloggerRuntimeFeature.refreshGame(postUrl) { refreshed ->
            if (refreshed != null) gameExperienceFeature.showDetails(refreshed)
            else Toast.makeText(this, tr("تعذر تحميل معلومات اللعبة من Blogger. تحقق من الاتصال."), Toast.LENGTH_LONG).show()
        }
    }

    override fun onPause() {
        automaticUpdateCheckHandler.removeCallbacks(automaticUpdateCheckRunnable)
        lifecycleCoordinator.onPause()
        com.marcorx6.library.ui.UiDiagnosticsMonitor.logLifecycle(this, "onPause")
        super.onPause()
    }

    override fun onStop() {
        automaticUpdateCheckHandler.removeCallbacks(automaticUpdateCheckRunnable)
        lifecycleCoordinator.onStop()
        com.marcorx6.library.ui.UiDiagnosticsMonitor.logLifecycle(this, "onStop")
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (coverRuntimeFeatureDelegate.isInitialized()) {
            coverRuntimeFeature.trimMemory(level)
        }
    }

    override fun onDestroy() {
        com.marcorx6.library.ui.UiDiagnosticsMonitor.logLifecycle(this, "onDestroy")
        appearancePreferences().unregisterOnSharedPreferenceChangeListener(appearancePreferenceListener)
        lifecycleCoordinator.onDestroy()
        firebaseSessionCoordinator.stop()
        if (consoleFtpManagerFeatureDelegate.isInitialized()) consoleFtpManagerFeature.close()
        if (archiveManagerFeatureDelegate.isInitialized()) archiveManagerFeature.close()
        super.onDestroy()
    }



    private val appearanceRuntimeFeature: AppearanceRuntimeFeature by lazy {
        AppearanceRuntimeFeature(
            activity = this,
            appearancePreferences = ::appearancePreferences,
            isDarkMode = ::isDarkMode,
            bg = { bg },
            panel = { panel },
            red = { red },
            white = { white },
            gray = { gray },
            accentForeground = ::accentForeground,
            accentId = appearancePaletteFeature::accentId,
            showNotifications = activityServicesRuntimeFeature::showNotificationSettings,
            launchDownloadFolderPicker = activityResultRuntimeFeature::launchDownloadFolderPicker,
            downloadFolderName = downloadStoragePreferences::displayName,
            adminSessionConnected = { googleAccountRuntimeFeature.isAdminSession },
            onAdminSessionAction = {
                if (googleAccountRuntimeFeature.isAdminSession) {
                    googleAccountRuntimeFeature.signOut {
                        googleAccountRuntimeFeature.isAdminSession = false
                        createInterface()
                    }
                } else if (firebaseAuthRepository.currentUser?.email.isNullOrBlank()) {
                    Toast.makeText(this, tr("سجّل الدخول إلى حساب MARCO أولاً"), Toast.LENGTH_LONG).show()
                } else {
                    firebaseAccountController.connectAdminAccount()
                }
            },
            recreateActivity = ::recreate,
            recreateInterface = ::createInterface,
            setContentView = ::showRootScreen,
            onBack = ::createInterface
        )
    }

    private fun dp(v: Int): Int = appearanceRuntimeFeature.dp(v)
    private fun rounded(color: Int, radius: Int) = appearanceRuntimeFeature.rounded(color, radius)
    private fun makeText(value: String, size: Float, color: Int, bold: Boolean = false) =
        appearanceRuntimeFeature.makeText(value, size, color, bold)
    private fun applyUnifiedSkin(view: View) = appearanceRuntimeFeature.applyUnifiedSkin(view)
    private fun styleAlertDialog(dialog: AlertDialog) {
        appearanceRuntimeFeature.styleAlertDialog(dialog)
        dialog.window?.let { window ->
            com.marcorx6.library.ui.UiDiagnosticsMonitor.install(window, "AlertDialog")
            LanguageTranslator.translateViewTree(window.decorView, appearanceRuntimeFeature.currentLanguage())
            applyMotionPreferences(window.decorView)
        }
    }
    private fun makeInput(hintText: String): EditText = appearanceRuntimeFeature.makeInput(hintText)

    private fun tr(value: String): String = appearanceRuntimeFeature.translate(value)
    private fun applyMotionPreferences(view: View) = appearanceRuntimeFeature.applyMotionPreferences(view)
    private fun applyTypography(view: View) =
        appearanceRuntimeFeature.applyTypography(view, resources.displayMetrics.scaledDensity)
    private fun fontScale(): Float = appearanceRuntimeFeature.fontScale()
    private fun fontFamilyName(): String = appearanceRuntimeFeature.fontFamilyName()

    private val consoleFtpManagerFeatureDelegate: Lazy<ConsoleFtpManagerFeature> = lazy {
        ConsoleFtpManagerFeature(
            activity = this,
            dp = ::dp,
            translate = ::tr,
            bg = { bg },
            panel = { panel },
            accent = { red },
            foreground = { white },
            muted = { gray },
            isDarkMode = ::isDarkMode,
            rounded = ::rounded,
            makeText = { value, size, color, bold -> makeText(value, size, color, bold) },
            setContentView = ::showRootScreen,
            applyTypography = ::applyTypography,
            applyUnifiedSkin = ::applyUnifiedSkin,
            applyMotionPreferences = ::applyMotionPreferences,
            onBack = ::createInterface,
            launchUploadPicker = { ftpUploadPicker.launch(arrayOf("*/*")) },
            launchDownloadPicker = { remotePath, suggestedName ->
                pendingFtpDownloadPath = remotePath
                ftpDownloadPicker.launch(suggestedName)
            },
            launchUploadFolderPicker = { ftpUploadFolderPicker.launch(null) },
            launchDownloadFolderPicker = { remotePath, _ ->
                pendingFtpDownloadFolderPath = remotePath
                ftpDownloadFolderPicker.launch(null)
            }
        )
    }
    private val consoleFtpManagerFeature: ConsoleFtpManagerFeature by consoleFtpManagerFeatureDelegate

    private val archiveManagerFeatureDelegate: Lazy<ArchiveManagerFeature> = lazy {
        ArchiveManagerFeature(
            activity = this,
            dp = ::dp,
            translate = ::tr,
            bg = { bg },
            panel = { panel },
            accent = { red },
            foreground = { white },
            muted = { gray },
            rounded = ::rounded,
            makeText = { value, size, color, bold -> makeText(value, size, color, bold) },
            setContentView = ::showRootScreen,
            applyTypography = ::applyTypography,
            applyUnifiedSkin = ::applyUnifiedSkin,
            applyMotionPreferences = ::applyMotionPreferences,
            launchPicker = {
                archiveDocumentsPicker.launch(arrayOf(
                    "application/zip",
                    "application/x-7z-compressed",
                    "application/vnd.rar",
                    "application/octet-stream"
                ))
            },
            onBack = ::createInterface
        )
    }
    private val archiveManagerFeature: ArchiveManagerFeature by archiveManagerFeatureDelegate

    private val libraryRuntimeFeatureDelegate = lazy {
        MainLibraryRuntimeFeature(
            activity = this,
            context = this,
            setContentView = ::showRootScreen,
            games = games,
            darkMode = ::isDarkMode,
            currentLanguage = appearanceRuntimeFeature::currentLanguage,
            dp = ::dp,
            translate = ::tr,
            rounded = ::rounded,
            createText = { value, size, color, bold -> makeText(value, size, color, bold) },
            bg = bg,
            panel = panel,
            red = red,
            white = white,
            gray = gray,
            adminSession = { googleAccountRuntimeFeature.isAdminSession },
            accentForeground = ::accentForeground,
            loadCover = coverRuntimeFeature::load,
            showDetails = { game -> gameExperienceFeature.showDetails(game) },
            styleDialog = ::styleAlertDialog,
            toggleDarkMode = {
                appearancePreferences().edit()
                    .putBoolean("dark_mode", !isDarkMode())
                    .apply()
                recreate()
            },
            showAppearanceSettings = { appearanceRuntimeFeature.showAppearanceSettings() },
            showGameDialog = { bloggerRuntimeFeature.showComposer() },
            showProfile = { userExperienceRuntimeFeature.showProfile() },
            showDownloads = activityServicesRuntimeFeature::showDownloadManager,
            showFtpManager = { consoleFtpManagerFeature.show() },
            showArchiveExtractor = { archiveManagerFeature.show() },
            showNotifications = firebaseAccountController::openNotificationsFromLibrary,
            showMessages = firebaseAccountController::openMessagesFromLibrary,
            applyTypography = ::applyTypography,
            applyUnifiedSkin = ::applyUnifiedSkin,
            applyMotionPreferences = ::applyMotionPreferences,
            loadEngagementSummary = { game, callback ->
                gameEngagementRepository.loadSummary(
                    game,
                    { summary -> callback(summary.views, summary.ratingAverage, summary.ratingCount) },
                    { error ->
                        android.util.Log.w(
                            "GameEngagement",
                            "Engagement counters unavailable for ${game.name}; retaining displayed values",
                            error
                        )
                    }
                )
            },
            loadDownloadCount = { game, callback ->
                gameEngagementRepository.loadDownloadCount(game, callback) { error ->
                    // Do not replace an unavailable count with a false zero.
                    android.util.Log.w(
                        "GameEngagement",
                        "Download ranking count unavailable for ${game.name}; marking it unknown",
                        error
                    )
                    callback(-1L)
                }
            },
        )
    }
    private val libraryRuntimeFeature: MainLibraryRuntimeFeature by libraryRuntimeFeatureDelegate

    private fun showFirstRunSetup() = userExperienceRuntimeFeature.showFirstRunSetup()
    private fun showStartupExperience(onStartupFinished: () -> Unit) =
        userExperienceRuntimeFeature.showStartupExperience(onStartupFinished)

    private fun createInterface() {
        renderingMainLibrary = true
        try {
            libraryRuntimeFeature.create()
        } finally {
            renderingMainLibrary = false
            secondaryScreenBackCallback.isEnabled = false
        }
    }
    private fun renderGames() = libraryRuntimeFeature.renderGames()

    private val gameExperienceFeature: GameExperienceRuntimeFeature by lazy {
        GameExperienceRuntimeFeature(
            activity = this,
            games = games,
            bg = { bg },
            dp = ::dp,
            rounded = ::rounded,
            makeText = { value, size, color, bold -> makeText(value, size, color, bold) },
            isDarkMode = ::isDarkMode,
            fontFamilyName = ::fontFamilyName,
            fontScale = ::fontScale,
            enqueueGameDownload = { url, title, agent, disposition, mime, referrer, source, onEnqueued ->
                activityServicesRuntimeFeature.enqueueGameDownload(
                    url, title, agent, disposition, mime, referrer, source,
                    onEnqueued = onEnqueued
                )
            },
            white = { white },
            red = { red },
            gray = { gray },
            panel = { panel },
            translate = ::tr,
            targetLanguage = appearanceRuntimeFeature::currentLanguage,
            loadCover = coverRuntimeFeature::load,
            saveGames = gameDataRuntimeFeature::saveGames,
            renderGames = ::renderGames,
            styleAlertDialog = ::styleAlertDialog,
            filesDir = filesDir,
            stableCacheName = coverRuntimeFeature::stableCacheName,
            isAdmin = { googleAccountRuntimeFeature.isAdminSession },
            postToUi = activityServicesRuntimeFeature::postToUi,
            openGameLink = activityServicesRuntimeFeature::openGameLink,
            showGameDialog = { game -> bloggerRuntimeFeature.showComposer(game) },
            deleteGame = { game -> bloggerRuntimeFeature.delete(game) },
            applyMotionPreferences = ::applyMotionPreferences,
            applyUnifiedSkin = ::applyUnifiedSkin,
            showDetailsForDay = { game -> gameExperienceFeature.showDetails(game) },
            isRegisteredUser = gameEngagementRepository::isRegisteredUser,
            loadEngagementSummary = { game, callback ->
                gameEngagementRepository.loadSummary(
                    game,
                    callback = { summary ->
                        callback(summary.views, summary.ratingAverage, summary.ratingCount, summary.downloads)
                    }
                )
            },
            recordDownload = { game ->
                gameEngagementRepository.recordDownload(game)
                    .addOnSuccessListener { recorded ->
                        if (recorded) {
                            renderGames()
                            libraryRuntimeFeature.refreshHomeDownloadCount(game)
                        }
                    }
                    .addOnFailureListener { error ->
                        android.util.Log.w("MarcoGameDownloads", "Could not record game download", error)
                    }
            },
            loadMyRating = gameEngagementRepository::loadMyRating,
            submitRating = { game, rating, callback ->
                gameEngagementRepository.submitRating(game, rating)
                    .addOnSuccessListener {
                        renderGames()
                        callback(true, null)
                    }
                    .addOnFailureListener { callback(false, it.message) }
            },
            recordViewOnce = { game ->
                gameEngagementRepository.recordViewOnce(game)
                    .addOnSuccessListener { recorded ->
                        if (recorded) renderGames()
                    }
                    .addOnFailureListener { error ->
                        android.util.Log.w("MarcoGameViews", "Could not record game view", error)
                    }
            }
        )
    }







}