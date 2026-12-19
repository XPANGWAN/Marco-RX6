package com.marcorx6.library.ui.archive

import android.app.AlertDialog
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.marcorx6.library.data.archive.ArchiveExtractionEngine
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.Executors

internal class ArchiveManagerFeature(
    private val activity: ComponentActivity,
    private val dp: (Int) -> Int,
    private val translate: (String) -> String,
    private val bg: () -> Int,
    private val panel: () -> Int,
    private val accent: () -> Int,
    private val foreground: () -> Int,
    private val muted: () -> Int,
    private val rounded: (Int, Int) -> android.graphics.drawable.GradientDrawable,
    private val makeText: (String, Float, Int, Boolean) -> TextView,
    private val setContentView: (View) -> Unit,
    private val applyTypography: (View) -> Unit,
    private val applyUnifiedSkin: (View) -> Unit,
    private val applyMotionPreferences: (View) -> Unit,
    private val launchPicker: () -> Unit,
    private val onBack: () -> Unit
) : java.io.Closeable {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Marco-Archive").apply { isDaemon = true }
    }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val engine = ArchiveExtractionEngine()
    private var selectedUris: List<Uri> = emptyList()
    private var selectedNames: List<String> = emptyList()
    private var passwordInput: EditText? = null
    private var selectionLabel: TextView? = null
    private var statusLabel: TextView? = null
    private var extractButton: TextView? = null
    private var busy = false
    private var disposed = false

    private fun text(value: String, size: Float = 13f, color: Int = foreground(), bold: Boolean = false) =
        makeText(translate(value), size, color, bold)

    private fun button(label: String, action: () -> Unit): TextView =
        TextView(activity).apply {
            text = translate(label)
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(foreground())
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = rounded(accent(), 14)
            isClickable = true
            isFocusable = true
            setOnClickListener { if (!busy) action() }
        }

    fun show() {
        disposed = false
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg())
            setPadding(dp(16), dp(14), dp(16), dp(22))
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(button("رجوع") { onBack() })
        header.addView(text("فك ضغط الملفات", 21f, foreground(), true),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        val intro = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = rounded(panel(), 18)
        }
        intro.addView(text("ZIP • 7Z • RAR", 18f, foreground(), true))
        intro.addView(text("يدعم كلمات المرور والأرشيفات المقسّمة. عند اختيار الأجزاء، حدّد جميع ملفات الأرشيف الواحد معاً.", 12f, muted()),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(intro, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        root.addView(button("اختيار الأرشيف أو جميع أجزائه") { launchPicker() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        selectionLabel = text("لم يتم اختيار أرشيف", 12f, muted())
        root.addView(selectionLabel, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(12)
        })

        passwordInput = EditText(activity).apply {
            hint = translate("كلمة المرور (اختياري)")
            textSize = 14f
            setSingleLine(true)
            setTextColor(foreground())
            setHintTextColor(muted())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = rounded(panel(), 14)
        }
        root.addView(passwordInput, LinearLayout.LayoutParams(-1, dp(52)).apply {
            bottomMargin = dp(12)
        })

        extractButton = button("فك الضغط على الهاتف") { extractOnPhone() }
        root.addView(extractButton, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(12)
        })
        statusLabel = text("سيتم حفظ الملفات داخل مجلد MARCO Extracted في مساحة التطبيق.", 11f, muted())
        root.addView(statusLabel, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root, ScrollView.LayoutParams(-1, -2))
        }
        applyTypography(scroll)
        applyUnifiedSkin(scroll)
        applyMotionPreferences(scroll)
        setContentView(scroll)
    }

    fun onArchivesPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        selectedUris = uris
        selectedNames = uris.mapIndexed { index, uri -> queryDisplayName(uri) ?: "archive-$index.bin" }
        val summary = selectedNames.joinToString("\n")
        selectionLabel?.text = translate("${uris.size} ملف/أجزاء محددة") + "\n" + summary
        statusLabel?.text = translate("جاهز لفك الضغط")
    }

    private fun extractOnPhone() {
        if (selectedUris.isEmpty()) return toast("اختر ملف الأرشيف أولاً")
        if (busy) return
        busy = true
        extractButton?.alpha = 0.55f
        statusLabel?.text = translate("جارٍ تجهيز الأرشيف...")
        val uris = selectedUris.toList()
        val names = selectedNames.toList()
        val password = passwordInput?.text?.toString()
        executor.execute {
            var inputDirectory: File? = null
            try {
                inputDirectory = File(activity.cacheDir, "marco-archive-${System.nanoTime()}")
                if (!inputDirectory.mkdirs()) throw IllegalStateException("تعذر تجهيز ملفات الأرشيف")
                val files = uris.mapIndexed { index, uri ->
                    val safeName = sanitizeName(names.getOrElse(index) { "archive-$index.bin" })
                    val target = File(inputDirectory, safeName)
                    activity.contentResolver.openInputStream(uri).use { input ->
                        if (input == null) throw IllegalStateException("تعذر قراءة ملف الأرشيف")
                        FileOutputStream(target).use { output -> input.copyTo(output, 256 * 1024) }
                    }
                    target
                }
                val mainArchive = findMainArchive(files)
                val outputBase = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    ?: activity.filesDir
                val outputDirectory = File(outputBase, "MARCO Extracted/${archiveBaseName(mainArchive.name)}")
                if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
                    throw IllegalStateException("تعذر إنشاء مجلد النتيجة")
                }
                val result = engine.extract(mainArchive, outputDirectory, password) { completed, total, current ->
                    main.post {
                        if (!disposed) statusLabel?.text = translate("جارٍ فك الضغط") +
                            " • $completed/$total • $current"
                    }
                }
                main.post {
                    if (!disposed) {
                        busy = false
                        extractButton?.alpha = 1f
                        statusLabel?.text = translate("اكتمل فك الضغط") +
                            "\n${result.extractedFiles} " + translate("ملف") +
                            " • ${formatSize(result.extractedBytes)}\n" + outputDirectory.absolutePath
                        AlertDialog.Builder(activity)
                            .setTitle(translate("اكتمل فك الضغط"))
                            .setMessage(outputDirectory.absolutePath)
                            .setPositiveButton(translate("حسناً"), null)
                            .show()
                    }
                }
            } catch (error: Exception) {
                main.post {
                    if (!disposed) {
                        busy = false
                        extractButton?.alpha = 1f
                        statusLabel?.text = translate(error.message ?: "فشل فك الضغط")
                        Toast.makeText(activity, translate(error.message ?: "فشل فك الضغط"), Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                inputDirectory?.deleteRecursively()
            }
        }
    }

    private fun findMainArchive(files: List<File>): File {
        val candidates = files.filter { file ->
            val name = file.name.lowercase(Locale.ROOT)
            name.endsWith(".zip") || name.endsWith(".rar") ||
                name.endsWith(".7z") || name.endsWith(".7z.001")
        }
        if (candidates.size == 1) return candidates.single()
        val firstRarVolume = candidates.filter {
            Regex("(?i).*\\.part0*1\\.rar$").matches(it.name)
        }
        if (firstRarVolume.size == 1) return firstRarVolume.single()
        throw IllegalArgumentException("حدّد أرشيفاً واحداً مع جميع أجزائه، وليس عدة أرشيفات مختلفة")
    }

    private fun queryDisplayName(uri: Uri): String? {
        return activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }

    private fun sanitizeName(name: String): String {
        val cleaned = name.substringAfterLast('/').substringAfterLast('\\')
            .filter { it.code >= 0x20 && it != ':' && it != '*' && it != '?' && it != '"' && it != '<' && it != '>' && it != '|' }
            .trim()
        return cleaned.ifBlank { "archive.bin" }
    }

    private fun archiveBaseName(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".7z.001") -> name.dropLast(8)
            lower.endsWith(".zip") || lower.endsWith(".rar") || lower.endsWith(".7z") -> name.substringBeforeLast('.')
            else -> "Archive"
        }.ifBlank { "Archive" }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    }

    private fun toast(message: String) =
        Toast.makeText(activity, translate(message), Toast.LENGTH_LONG).show()

    override fun close() {
        disposed = true
        executor.shutdownNow()
    }
}
