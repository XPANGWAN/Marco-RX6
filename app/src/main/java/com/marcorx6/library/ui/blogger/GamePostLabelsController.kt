package com.marcorx6.library.ui

import android.app.Activity
import android.graphics.drawable.Drawable
import android.widget.Button
import android.widget.Toast
import android.app.AlertDialog
import com.marcorx6.library.network.BloggerFeedParser

internal data class GamePostLabelsUi(
    val button: Button,
    val selectedLabels: MutableSet<String>
)

internal class GamePostLabelsController(
    private val activity: Activity,
    private val white: () -> Int,
    private val panel: () -> Int,
    private val rounded: (Int, Int) -> Drawable,
    private val fetchLabels: () -> List<String>,
    private val executeIo: (() -> Unit) -> Unit,
    private val postToUi: (() -> Unit) -> Unit,
    private val styleAlertDialog: (AlertDialog) -> Unit,
    private val translate: (String) -> String
) {
    fun create(initialLabels: List<String>, isNewPost: Boolean): GamePostLabelsUi {
        val appearance = AppearancePreferencesStore.appearance(activity)
        val accentId = appearance.getString(AccentPalette.PREFERENCE_KEY, AccentPalette.DEFAULT_ID)
            ?.takeIf { id -> AccentPalette.options.any { it.id == id } } ?: AccentPalette.DEFAULT_ID
        val button = Button(activity).apply {
            text = translate("تحميل تسميات المدونة...")
            setTextColor(white())
            background = MaterialGlassSurface.drawable(
                dp = { value -> (value * activity.resources.displayMetrics.density).toInt() },
                darkMode = AppearancePreferencesStore.isDarkMode(appearance),
                accent = AccentPalette.color(accentId),
                cornerRadius = 12,
                strength = 0.88f
            )
            minHeight = (activity.resources.displayMetrics.density * 52).toInt()
            contentDescription = translate("اختيار أقسام المقال من المدونة")
            isAllCaps = false
        }
        val selectedLabels = linkedSetOf<String>()
        val availableLabels = mutableListOf<String>()

        fun refreshButton() {
            button.text = if (selectedLabels.isEmpty()) {
                translate("اختيار Labels من المدونة")
            } else {
                translate("الأقسام") + " (${selectedLabels.size}): " + selectedLabels.joinToString("، ")
            }
            button.contentDescription = if (selectedLabels.isEmpty()) {
                translate("اختيار أقسام المقال من المدونة")
            } else {
                translate("الأقسام المحددة") + ": " + selectedLabels.joinToString("، ")
            }
        }

        fun labelKey(value: String): String =
            BloggerFeedParser.normalizePlatform(value)?.lowercase()
                ?: value.trim().lowercase()

        // Keep the original Blogger category labels when editing; the normalized
        // platform value (for example PS4) is only a fallback, not another label.
        selectedLabels.addAll(initialLabels.filter { it.isNotBlank() })

        fun reconcileSelectedLabels() {
            if (availableLabels.isEmpty()) return
            val availableByKey = availableLabels.associateBy(::labelKey)
            // Match aliases against Blogger's available terms, but never replace
            // the user's original category name with a shortened alias (PS5, PS4, ...).
            val availableKeys = availableByKey.keys
            selectedLabels.retainAll { labelKey(it) in availableKeys }
        }

        button.setOnClickListener {
            if (availableLabels.isEmpty()) {
                Toast.makeText(activity, translate("لم يتم تحميل تسميات المدونة بعد"), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val selectedKeys = selectedLabels.map(::labelKey).toSet()
            val checked = BooleanArray(availableLabels.size) {
                labelKey(availableLabels[it]) in selectedKeys
            }
            AlertDialog.Builder(activity)
                .setTitle(translate("اختر أقسام المقال من المدونة"))
                .setMultiChoiceItems(availableLabels.toTypedArray(), checked) { _, which, isChecked ->
                    if (isChecked) selectedLabels.add(availableLabels[which])
                    else selectedLabels.remove(availableLabels[which])
                    refreshButton()
                }
                .setPositiveButton(translate("تم"), null)
                .setNeutralButton(translate("تحديث التسميات")) { _, _ ->
                    executeIo {
                        try {
                            val latest = fetchLabels()
                            postToUi {
                                availableLabels.clear()
                                availableLabels.addAll(latest)
                                reconcileSelectedLabels()
                                refreshButton()
                                Toast.makeText(activity, translate("تم تحديث التسميات من المدونة") + " (${latest.size})", Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: Exception) {
                            postToUi {
                                Toast.makeText(activity, e.message ?: translate("تعذر تحديث التسميات"), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
                .show()
                .also(styleAlertDialog)
        }

        executeIo {
            try {
                val labels = fetchLabels()
                postToUi {
                    availableLabels.clear()
                    availableLabels.addAll(labels)
                    reconcileSelectedLabels()
                    refreshButton()
                    button.isEnabled = labels.isNotEmpty()
                    if (labels.isEmpty()) {
                        button.text = translate("لا توجد Labels في المقالات المنشورة")
                        button.contentDescription = button.text
                    }
                }
            } catch (_: Exception) {
                postToUi {
                    button.text = translate("تعذر تحميل Labels • حاول التحديث")
                    button.contentDescription = button.text
                    button.isEnabled = true
                }
            }
        }

        return GamePostLabelsUi(button, selectedLabels)
    }
}
