package com.marcorx6.library.ui.activity

import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat

/**
 * Coordinates Activity lifecycle with the independently owned runtime features.
 */
internal class MainActivityLifecycleCoordinator(
    private val activity: ComponentActivity,
    private val initializePreferredPlatform: () -> Unit,
    private val applySystemBarAppearance: () -> Unit,
    private val createNotificationChannel: () -> Unit,
    private val loadGames: () -> Unit,
    private val restoreAdminSession: () -> Unit,
    private val createInterface: () -> Unit,
    private val showStartupExperience: (onStartupFinished: () -> Unit) -> Unit,
    private val setupCompleted: () -> Boolean,
    private val notificationsEnabled: () -> Boolean,
    private val scheduleNotifications: () -> Unit,
    private val requestNotificationPermission: () -> Unit,
    private val syncFromBlog: () -> Unit,
    private val disposeAccount: () -> Unit,
    private val dismissUserExperience: () -> Unit,
    private val disposeLibrary: () -> Unit,
    private val shutdownServices: () -> Unit,
    private val closeCoverRuntime: () -> Unit
) {
    private var created = false
    private var started = false
    private var resumed = false
    private var destroyed = false

    fun onCreate() {
        if (created || destroyed) return
        created = true
        initializePreferredPlatform()
        applySystemBarAppearance()
        createNotificationChannel()
        loadGames()
        restoreAdminSession()
        // Keep the Activity library uncomposed while intro/loading are visible.
        // The startup controller invokes this continuation only after the splash ends.
        showStartupExperience {
            createInterface()

            // Background prompts and sync stay away from the full-screen first-run setup.
            // They resume on the next Activity creation after setup has been completed.
            if (setupCompleted()) {
                if (notificationsEnabled()) {
                    scheduleNotifications()
                    requestNotificationPermission()
                }
                syncFromBlog()
            }
        }
    }

    fun onStart() {
        if (!created || destroyed || started) return
        started = true
        applySystemBarAppearance()
    }

    fun onResume() {
        if (!created || destroyed) return
        if (!started) started = true
        resumed = true
        applySystemBarAppearance()
        ViewCompat.requestApplyInsets(activity.window.decorView)
    }

    fun onPause() {
        if (destroyed || !resumed) return
        resumed = false
    }

    fun onStop() {
        if (destroyed || !started) return
        resumed = false
        started = false
    }

    fun onDestroy() {
        if (destroyed) return
        resumed = false
        started = false
        destroyed = true
        disposeAccount()
        dismissUserExperience()
        disposeLibrary()
        shutdownServices()
        closeCoverRuntime()
    }
}
