package com.marcorx6.library.ui

import android.app.Activity
import android.app.Dialog
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal class StartupExperienceController(
    private val activity: Activity,
    private val dp: (Int) -> Int,
    private val makeText: (String, Float, Int, Boolean) -> TextView,
    private val showFirstRunSetup: () -> Unit,
    private val showProfile: () -> Unit,
    private val translate: (String) -> String,
    private val isDarkMode: () -> Boolean,
    private val red: () -> Int,
    private val startupUpdateDecisionReady: () -> Boolean
) {
    private val handler = Handler(Looper.getMainLooper())
    private var animator: ValueAnimator? = null
    private var completion: Runnable? = null
    private var dialog: Dialog? = null
    fun show(onStartupFinished: () -> Unit) {
        if (!isActivityUsable() || dialog?.isShowing == true) {
            onStartupFinished()
            return
        }
        // Open directly on the splash screen; the legacy wolf intro is retired.
        showLoading(onStartupFinished = onStartupFinished)
    }

    private fun showLoading(existingWindow: Dialog? = null, onStartupFinished: () -> Unit) {
        if (!isActivityUsable() || (dialog?.isShowing == true && dialog !== existingWindow)) return
        animator?.cancel()
        completion?.let(handler::removeCallbacks)
        val silver = Color.rgb(190, 196, 207)
        val electricBlue = silver
        // The splash screen is the first app-owned screen shown at launch.
        val splash = existingWindow ?: Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        dialog = splash
        val content = FrameLayout(activity).apply {
            setBackground(GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(3, 4, 6), Color.rgb(13, 15, 19), Color.BLACK)))
        }
        val logo = ImageView(activity).apply {
            setImageResource(com.marcorx6.library.R.drawable.marco_splash)
            // Restore the original full-screen splash presentation.
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "MARCO RX6"
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            scaleX = 1.035f
            scaleY = 1.035f
        }
        content.addView(logo, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        // Keep the splash artwork unobstructed: loading feedback stays in a
        // compact footer instead of placing large branding text over the image.
        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(30), dp(10), dp(30), dp(24))
            setBackgroundColor(Color.TRANSPARENT)
        }
        val signature = makeText(translate("بدء تشغيل النظام"), 10f, silver, true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            letterSpacing = 0.20f
            alpha = 0.90f
        }
        footer.addView(signature, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(9)
        })
        val statusRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val status = makeText(translate("تهيئة واجهة التطبيق"), 11f, silver, true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            maxLines = 1
            alpha = 0.96f
        }
        statusRow.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        val percent = makeText("1%", 10f, electricBlue, true).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            letterSpacing = 0.04f
        }
        statusRow.addView(percent, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = dp(12)
        })
        footer.addView(statusRow, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(9)
        })
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            this.progress = 1
            progressTintList = android.content.res.ColorStateList.valueOf(electricBlue)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(48, 52, 60))
            progressDrawable = progressDrawable.mutate().apply {
                if (this is android.graphics.drawable.LayerDrawable) {
                    findDrawableByLayerId(android.R.id.background)?.let { it.setTint(Color.rgb(48, 52, 60)) }
                    findDrawableByLayerId(android.R.id.progress)?.let { it.setTint(electricBlue) }
                }
            }
        }
        footer.addView(progress, LinearLayout.LayoutParams(-1, dp(3)))
        content.addView(
            footer,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(42)
            }
        )
        splash.setContentView(content)
        splash.setCancelable(false)
        splash.setCanceledOnTouchOutside(false)
        splash.show()
        splash.window?.setBackgroundDrawableResource(android.R.color.transparent)
        splash.window?.setLayout(-1, -1)
        splash.window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            SystemBarPolicy.apply(window, darkMode = true)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
        }
        // Keep the artwork edge-to-edge; do not inset the image below system bars.
        val motionEnabled = activity.getSharedPreferences("app_settings", Activity.MODE_PRIVATE)
            .getBoolean("animations", true)
        if (motionEnabled) {
            // Restore the original restrained camera push-in animation.
            logo.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(1100L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.35f))
                .start()
        } else {
            logo.alpha = 1f
            logo.scaleX = 1f
            logo.scaleY = 1f
        }
        // Resolve localized stage labels once, rather than on every animation frame.
        val startupStages = listOf(
            translate("تهيئة واجهة التطبيق"),
            translate("تجهيز مكتبتك"),
            translate("تحميل عناصر البداية"),
            translate("ضبط المظهر والتفضيلات"),
            translate("إتمام التجهيزات"),
            translate("لحظات وننطلق")
        )
        var lastStage = 0
        // Keep numeric loading progress active: it reports startup work rather than
        // decorative motion and remains useful when animations are disabled.
        animator = ValueAnimator.ofInt(1, 100).apply {
            duration = 6500L
            addUpdateListener { valueAnimator ->
                if (isActivityUsable() && dialog === splash && splash.isShowing) {
                    val value = valueAnimator.animatedValue as Int
                    progress.progress = value
                    percent.text = "$value%"
                    val stage = when {
                        value < 18 -> 0
                        value < 36 -> 1
                        value < 54 -> 2
                        value < 72 -> 3
                        value < 90 -> 4
                        else -> 5
                    }
                    if (stage != lastStage) {
                        lastStage = stage
                        status.animate().cancel()
                        status.animate().alpha(0f).setDuration(100L).withEndAction {
                            status.text = startupStages[stage]
                            status.animate().alpha(0.96f).setDuration(160L).start()
                        }.start()
                    }
                }
            }
            start()
        }
        lateinit var finishSplashCheck: Runnable
        finishSplashCheck = Runnable {
            if (!isActivityUsable() || dialog !== splash || !splash.isShowing) {
                completion = null
                return@Runnable
            }
            // Keep the splash visible until the first mandatory-update check has
            // returned. This prevents the library from appearing for a frame (or
            // leaving a blank Activity) before a required-update dialog is shown.
            if (!startupUpdateDecisionReady()) {
                status.text = translate("التحقق من التحديثات")
                completion = finishSplashCheck
                handler.postDelayed(finishSplashCheck, 200L)
                return@Runnable
            }
            completion = null
            animator?.cancel()
            animator = null
            // Fade the splash window away before composing the library. The
            // Activity window already carries the same launch artwork, so this
            // overlap avoids both a black frame and a hard dialog-to-page cut.
            val finishStartup = Runnable {
                if (isActivityUsable() && dialog === splash && splash.isShowing) {
                    val settings = activity.getSharedPreferences("app_settings", Activity.MODE_PRIVATE)
                    // Put the next full-screen destination on top before composing
                    // the library. This prevents the library from flashing between
                    // the splash and first-run setup/community/profile screens.
                    if (!settings.getBoolean("setup_completed", false)) {
                        showFirstRunSetup()
                    } else if (!settings.getBoolean("community_channels_prompted", true)) {
                        settings.edit().putBoolean("community_channels_prompted", true).apply()
                        CommunityChannelsController(activity, dp, makeText, translate, isDarkMode, red).show()
                    } else if (!settings.getBoolean("profile_prompted", false)) {
                        settings.edit().putBoolean("profile_prompted", true).apply()
                        showProfile()
                    }
                    // Compose the real destination underneath the splash first.
                    // Dismissing the splash before setContentView exposed the Activity's
                    // plain theme window for a frame, producing a visible blank flash.
                    onStartupFinished()
                    dialog = null
                    splash.dismiss()
                }
            }
            val decor = splash.window?.decorView
            if (decor != null) {
                decor.animate().cancel()
                decor.animate().alpha(0f).setDuration(280L).withEndAction {
                    finishStartup.run()
                }.start()
            } else {
                finishStartup.run()
            }
        }
        completion = finishSplashCheck
        handler.postDelayed(finishSplashCheck, 6600L)
        splash.setOnDismissListener {
            animator?.cancel()
            animator = null
            completion?.let(handler::removeCallbacks)
            completion = null
            if (dialog === splash) dialog = null
        }
    }

    fun dismiss() {
        animator?.cancel()
        animator = null
        completion?.let(handler::removeCallbacks)
        completion = null
        dialog?.let { if (it.isShowing) it.dismiss() }
        dialog = null
    }

    private fun isActivityUsable(): Boolean =
        !activity.isFinishing && !activity.isDestroyed
}
