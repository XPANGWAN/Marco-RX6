package com.marcorx6.library.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.Drawable
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.marcorx6.library.data.Game
import java.util.Calendar

internal class GameOfTheDayController(
    private val activity: Activity,
    private val games: () -> List<Game>,
    private val dp: (Int) -> Int,
    private val rounded: (Int, Int) -> Drawable,
    private val panel: () -> Int,
    private val white: () -> Int,
    private val red: () -> Int,
    private val gray: () -> Int,
    private val makeText: (String, Float, Int, Boolean) -> TextView,
    private val loadCover: (ImageView, String, String) -> Unit,
    private val showDetails: (Game) -> Unit,
    private val openGameLink: (String) -> Unit,
    private val styleAlertDialog: (AlertDialog) -> Unit,
    private val translate: (String) -> String,
    private val targetLanguage: () -> String
) {
    fun show() {
        val library = games()
        if (library.isEmpty()) {
            Toast.makeText(activity, translate("لا توجد ألعاب متاحة لاختيار لعبة اليوم"), Toast.LENGTH_SHORT).show()
            return
        }
        val game = GameOfDaySelector.select(library, Calendar.getInstance()) ?: return
        val darkMode = android.graphics.Color.luminance(panel()) < 0.5f
        val appearance = AppearancePreferencesStore.appearance(activity)
        val selectedAccentId = appearance.getString(AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID)
            ?.takeIf { id -> AccentPalette.options.any { it.id == id } } ?: AccentPalette.DEFAULT_ID
        val accentText = AccentPalette.readableAccentText(selectedAccentId, darkMode)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = MaterialGlassSurface.drawable(
                dp = dp,
                darkMode = darkMode,
                accent = red(),
                cornerRadius = 18,
                strength = 0.92f
            )
        }
        val cover = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(panel(), 14)
            contentDescription = game.name
        }
        if (game.coverUrl.isNotBlank() || game.coverLocalPath.isNotBlank()) {
            loadCover(cover, game.coverLocalPath, game.coverUrl)
        } else {
            cover.setImageResource(com.marcorx6.library.R.drawable.ic_game_cover_placeholder)
            cover.imageTintList = android.content.res.ColorStateList.valueOf(red())
            cover.scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        box.addView(cover, LinearLayout.LayoutParams(-1, dp(190)))
        box.addView(makeText(game.name, 18f, white(), true).apply {
            setPadding(0, dp(12), 0, dp(5))
        })
        val platformLabel = game.platform + if (game.genre.isNotBlank()) " • ${game.genre}" else ""
        val genreView = makeText(platformLabel, 11f, accentText, true)
        box.addView(genreView)
        val summary = game.description.ifBlank {
            translate("اكتشف تفاصيل هذه اللعبة وروابطها داخل مكتبة MARCO.")
        }
        val summaryView = makeText(summary, 12f, gray(), false).apply {
            setPadding(0, dp(8), 0, 0)
            maxLines = 5
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        box.addView(summaryView)
        AlertDialog.Builder(activity)
            .setTitle(translate("لعبة اليوم"))
            .setView(box)
            .setPositiveButton(translate("تفاصيل اللعبة")) { _, _ -> showDetails(game) }
            .setNeutralButton(translate("فتح الرابط")) { _, _ -> openGameLink(game.url) }
            .setNegativeButton(translate("إغلاق"), null)
            .create().apply { setOnShowListener { styleAlertDialog(this) } }
            .show()
    }
}
