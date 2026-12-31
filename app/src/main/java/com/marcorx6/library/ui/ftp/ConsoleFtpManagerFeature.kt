package com.marcorx6.library.ui.ftp

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.provider.OpenableColumns
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.marcorx6.library.data.ConsoleFtpClient
import com.marcorx6.library.data.ConsoleFtpConfig
import com.marcorx6.library.data.ConsoleFtpEntry
import com.marcorx6.library.data.ConsoleFtpTransferService
import com.marcorx6.library.data.FtpRemotePath
import com.marcorx6.library.ui.MaterialGlassSurface
import java.io.Closeable
import java.util.concurrent.Executors

/**
 * First connected FTP browser UI. All network operations run on one worker thread:
 * FTPClient sessions are not thread-safe and must not be shared across concurrent calls.
 */
internal class ConsoleFtpManagerFeature(
    private val activity: ComponentActivity,
    private val dp: (Int) -> Int,
    private val translate: (String) -> String,
    private val bg: () -> Int,
    private val panel: () -> Int,
    private val accent: () -> Int,
    private val foreground: () -> Int,
    private val muted: () -> Int,
    private val isDarkMode: () -> Boolean,
    private val rounded: (Int, Int) -> GradientDrawable,
    private val makeText: (String, Float, Int, Boolean) -> TextView,
    private val setContentView: (View) -> Unit,
    private val applyTypography: (View) -> Unit,
    private val applyUnifiedSkin: (View) -> Unit,
    private val applyMotionPreferences: (View) -> Unit,
    private val onBack: () -> Unit,
    private val launchUploadPicker: () -> Unit,
    private val launchDownloadPicker: (remotePath: String, suggestedName: String) -> Unit,
    private val launchUploadFolderPicker: () -> Unit,
    private val launchDownloadFolderPicker: (remotePath: String, suggestedName: String) -> Unit
) : Closeable {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Marco-FTP").apply { isDaemon = true }
    }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var ftp: ConsoleFtpClient? = null
    private var currentPath = "/"
    private var entries: List<ConsoleFtpEntry> = emptyList()
    private var listContainer: LinearLayout? = null
    private var pathLabel: TextView? = null
    private var statusLabel: TextView? = null
    private var connectButton: TextView? = null
    private var hostInput: EditText? = null
    private var portInput: EditText? = null
    private var userInput: EditText? = null
    private var passwordInput: EditText? = null
    private var disposed = false
    private var destroyed = false

    private fun text(value: String, size: Float = 13f, color: Int = foreground(), bold: Boolean = false) =
        makeText(translate(value), size, color, bold)

    private fun card(): GradientDrawable = MaterialGlassSurface.drawable(
        dp = dp,
        darkMode = isDarkMode(),
        accent = accent(),
        cornerRadius = 17,
        strength = 0.78f
    )

    private fun button(label: String, action: () -> Unit): TextView =
        TextView(activity).apply {
            text = translate(label)
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(foreground())
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = rounded(accent(), 13)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun input(hint: String, value: String = "", numeric: Boolean = false, secret: Boolean = false): EditText =
        EditText(activity).apply {
            this.hint = translate(hint)
            setText(value)
            textSize = 14f
            setTextColor(foreground())
            setHintTextColor(muted())
            setSingleLine(true)
            inputType = when {
                secret -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                numeric -> android.text.InputType.TYPE_CLASS_NUMBER
                else -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            }
            setPadding(dp(13), dp(8), dp(13), dp(8))
            background = card()
        }

    fun show() {
        disposed = false
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = MaterialGlassSurface.drawable(dp, isDarkMode(), accent(), 0, 0.98f)
            setPadding(dp(14), dp(12), dp(14), dp(18))
            layoutDirection = if (activity.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL)
                View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = android.view.View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(android.widget.ImageView(activity).apply {
            setImageResource(com.marcorx6.library.R.drawable.ic_action_back)
            imageTintList = android.content.res.ColorStateList.valueOf(accent())
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            contentDescription = translate("رجوع")
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 23) foreground = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(android.graphics.Color.argb(72, android.graphics.Color.red(accent()), android.graphics.Color.green(accent()), android.graphics.Color.blue(accent()))),
                null,
                android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)
            )
            setOnClickListener { leave(); onBack() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(text("مدير ملفات FTP", 21f, foreground(), true).apply { textDirection = View.TEXT_DIRECTION_LOCALE },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        root.addView(text("اتصل بخادم FTP المفعّل على جهاز PS4 أو PS5. يجب أن يكون الهاتف والجهاز على الشبكة نفسها.", 12f, muted()),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val connectionCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = card()
        }
        connectionCard.addView(text("بيانات الاتصال", 15f, foreground(), true))
        hostInput = input("عنوان IP للجهاز", "192.168.1.100")
        portInput = input("المنفذ", "2121", numeric = true)
        userInput = input("اسم المستخدم", "anonymous")
        passwordInput = input("كلمة المرور", "")
        listOf(hostInput!!, portInput!!, userInput!!, passwordInput!!).forEach { field ->
            connectionCard.addView(field, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        }
        val connectionActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        connectButton = button("اتصال") { connect() }
        connectionActions.addView(connectButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        connectionActions.addView(button("قطع الاتصال") { disconnect() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        connectionCard.addView(connectionActions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        statusLabel = text("غير متصل", 11f, muted())
        connectionCard.addView(statusLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(connectionCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val browserCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = card()
        }
        val browserHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pathLabel = text("/", 12f, foreground(), true)
        browserHeader.addView(pathLabel, LinearLayout.LayoutParams(0, -2, 1f))
        browserHeader.addView(button("أعلى") { navigateParent() })
        browserHeader.addView(button("تحديث") { refresh() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        browserCard.addView(browserHeader)
        val tools = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tools.addView(button("مجلد جديد") { promptNewFolder() })
        tools.addView(button("رفع ملف") { launchUploadPicker() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        tools.addView(button("رفع مجلد") { launchUploadFolderPicker() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        browserCard.addView(tools, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        listContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        browserCard.addView(listContainer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        root.addView(browserCard, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        applyTypography(scroll)
        applyUnifiedSkin(scroll)
        applyMotionPreferences(scroll)
        setContentView(scroll)
    }


    fun onUploadFilePicked(uri: Uri) {
        val config = currentConfig() ?: return
        val name = activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() } ?: "upload.bin"
        val remotePath = runCatching { FtpRemotePath.child(currentPath, name) }.getOrElse {
            toast(it.message ?: "اسم الملف غير صالح")
            return
        }
        runCatching {
            ConsoleFtpTransferService.startUploadFile(activity, config, uri, remotePath)
        }.onSuccess {
            setStatus(translate("بدأ رفع الملف في الخلفية") + ": $name")
        }.onFailure {
            toast(it.message ?: "تعذر بدء رفع الملف")
        }
    }

    fun onDownloadDestinationPicked(uri: Uri, remotePath: String) {
        val config = currentConfig() ?: return
        runCatching {
            ConsoleFtpTransferService.startDownloadFile(activity, config, uri, remotePath)
        }.onSuccess {
            setStatus(translate("بدأ تنزيل الملف في الخلفية") + ": ${FtpRemotePath.name(remotePath)}")
        }.onFailure {
            toast(it.message ?: "تعذر بدء تنزيل الملف")
        }
    }


    fun onUploadFolderPicked(uri: Uri) {
        val config = currentConfig() ?: return
        runCatching {
            ConsoleFtpTransferService.startUploadTree(activity, config, uri, currentPath)
        }.onSuccess {
            setStatus(translate("بدأ رفع المجلد في الخلفية") + " إلى $currentPath")
        }.onFailure {
            toast(it.message ?: "تعذر بدء رفع المجلد")
        }
    }

    fun onDownloadFolderDestinationPicked(uri: Uri, remotePath: String) {
        val config = currentConfig() ?: return
        runCatching {
            ConsoleFtpTransferService.startDownloadTree(activity, config, uri, remotePath)
        }.onSuccess {
            setStatus(translate("بدأ تنزيل المجلد في الخلفية") + ": ${FtpRemotePath.name(remotePath)}")
        }.onFailure {
            toast(it.message ?: "تعذر بدء تنزيل المجلد")
        }
    }

    private fun currentConfig(): ConsoleFtpConfig? {
        val config = ConsoleFtpConfig(
            host = hostInput?.text?.toString()?.trim().orEmpty(),
            port = portInput?.text?.toString()?.toIntOrNull() ?: 2121,
            username = userInput?.text?.toString().orEmpty(),
            password = passwordInput?.text?.toString().orEmpty()
        )
        return runCatching { config.validate(); config }.getOrElse {
            toast(it.message ?: "بيانات الاتصال غير صحيحة")
            null
        }
    }

    private fun connect() {
        val host = hostInput?.text?.toString()?.trim().orEmpty()
        val port = portInput?.text?.toString()?.toIntOrNull() ?: 2121
        val username = userInput?.text?.toString().orEmpty()
        val password = passwordInput?.text?.toString().orEmpty()
        val config = ConsoleFtpConfig(host = host, port = port, username = username, password = password)
        runCatching { config.validate() }.onFailure {
            toast(it.message ?: "بيانات الاتصال غير صحيحة")
            return
        }
        setStatus("جارٍ الاتصال...")
        executor.execute {
            try {
                ftp?.close()
                val session = ConsoleFtpClient.connect(config)
                val firstPage = session.list("/")
                ftp = session
                currentPath = "/"
                entries = firstPage
                main.post {
                    if (!disposed) {
                        setStatus(translate("متصل") + " • ${config.host}:${config.port}")
                        renderEntries()
                    }
                }
            } catch (error: Exception) {
                main.post { if (!disposed) setStatus(error.message ?: "فشل الاتصال") }
            }
        }
    }

    private fun disconnect() {
        executor.execute {
            runCatching { ftp?.close() }
            ftp = null
            main.post {
                if (!disposed) {
                    entries = emptyList()
                    currentPath = "/"
                    renderEntries()
                    setStatus("تم قطع الاتصال")
                }
            }
        }
    }

    private fun refresh() {
        val client = ftp ?: return toast("اتصل بالجهاز أولاً")
        val path = currentPath
        setStatus("جارٍ تحديث الملفات...")
        executor.execute {
            try {
                val result = client.list(path)
                entries = result
                main.post { if (!disposed) { setStatus("تم تحديث الملفات"); renderEntries() } }
            } catch (error: Exception) {
                main.post { if (!disposed) setStatus(error.message ?: "تعذر قراءة المجلد") }
            }
        }
    }

    private fun navigate(path: String) {
        val client = ftp ?: return
        val target = runCatching { FtpRemotePath.normalize(path) }.getOrElse {
            toast(it.message ?: "مسار غير صالح")
            return
        }
        setStatus("جارٍ فتح المجلد...")
        executor.execute {
            try {
                val result = client.list(target)
                currentPath = target
                entries = result
                main.post { if (!disposed) { setStatus("تم فتح المجلد"); renderEntries() } }
            } catch (error: Exception) {
                main.post { if (!disposed) setStatus(error.message ?: "تعذر فتح المجلد") }
            }
        }
    }

    private fun navigateParent() {
        if (currentPath == "/") return
        navigate(FtpRemotePath.parent(currentPath))
    }

    private fun renderEntries() {
        pathLabel?.text = currentPath
        val container = listContainer ?: return
        container.removeAllViews()
        if (ftp == null) {
            container.addView(text("اتصل بجهازك لعرض الملفات", 12f, muted()).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(22), 0, dp(22))
            })
            return
        }
        if (entries.isEmpty()) {
            container.addView(text("هذا المجلد فارغ", 12f, muted()).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(22), 0, dp(22))
            })
            return
        }
        entries.forEach { entry ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = MaterialGlassSurface.drawable(dp, isDarkMode(), accent(), 12, 0.78f)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (entry.isDirectory) navigate(entry.path) else showEntryActions(entry)
                }
                setOnLongClickListener {
                    showEntryActions(entry)
                    true
                }
            }
            row.addView(android.widget.ImageView(activity).apply {
                setImageResource(if (entry.isDirectory) com.marcorx6.library.R.drawable.ic_ftp_folder
                    else com.marcorx6.library.R.drawable.ic_ftp_file)
                imageTintList = android.content.res.ColorStateList.valueOf(accent())
                scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
                contentDescription = translate(if (entry.isDirectory) "مجلد" else "ملف")
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
            val details = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            details.addView(text(entry.name, 13f, foreground(), true), LinearLayout.LayoutParams(-1, -2))
            val metadata = if (entry.isDirectory) "مجلد" else formatSize(entry.sizeBytes)
            details.addView(text(metadata, 10f, muted()), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(android.widget.ImageView(activity).apply {
                setImageResource(com.marcorx6.library.R.drawable.ic_ftp_more)
                imageTintList = android.content.res.ColorStateList.valueOf(muted())
                contentDescription = translate("خيارات")
                setPadding(dp(8), dp(8), dp(8), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener { showEntryActions(entry) }
            }, LinearLayout.LayoutParams(dp(38), dp(38)))
            container.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
        }
    }

    private fun showEntryActions(entry: ConsoleFtpEntry) {
        val options = if (entry.isDirectory) arrayOf("فتح", "تنزيل المجلد إلى الهاتف", "نقل إلى مسار", "إعادة تسمية", "حذف المجلد ومحتوياته")
            else arrayOf("تنزيل إلى الهاتف", "نقل إلى مسار", "إعادة تسمية", "حذف")
        AlertDialog.Builder(activity)
            .setTitle(entry.name)
            .setItems(options) { _, which ->
                when {
                    entry.isDirectory && which == 0 -> navigate(entry.path)
                    entry.isDirectory && which == 1 -> launchDownloadFolderPicker(entry.path, entry.name)
                    entry.isDirectory && which == 2 -> promptMove(entry)
                    entry.isDirectory && which == 3 -> promptRename(entry)
                    entry.isDirectory && which == 4 -> confirmDelete(entry)
                    !entry.isDirectory && which == 0 -> launchDownloadPicker(entry.path, entry.name)
                    !entry.isDirectory && which == 1 -> promptMove(entry)
                    !entry.isDirectory && which == 2 -> promptRename(entry)
                    !entry.isDirectory && which == 3 -> confirmDelete(entry)
                }
            }
            .show()
    }

    private fun promptNewFolder() = promptName("اسم المجلد") { name ->
        val client = ftp ?: return@promptName
        val target = runCatching { FtpRemotePath.child(currentPath, name) }.getOrElse {
            toast(it.message ?: "اسم غير صالح")
            return@promptName
        }
        executor.execute {
            try {
                client.makeDirectory(target)
                val result = client.list(currentPath)
                entries = result
                main.post { if (!disposed) { setStatus("تم إنشاء المجلد"); renderEntries() } }
            } catch (error: Exception) {
                main.post { if (!disposed) setStatus(error.message ?: "تعذر إنشاء المجلد") }
            }
        }
    }


    private fun promptMove(entry: ConsoleFtpEntry) {
        val field = EditText(activity).apply {
            setSingleLine(true)
            hint = translate("مسار الوجهة الكامل")
            setTextColor(foreground())
            setHintTextColor(muted())
        }
        AlertDialog.Builder(activity)
            .setTitle(translate("نقل إلى مسار"))
            .setMessage(translate("أدخل مسار الوجهة الكامل على الجهاز"))
            .setView(field)
            .setNegativeButton(translate("إلغاء"), null)
            .setPositiveButton(translate("نقل")) { _, _ ->
                val rawTarget = field.text?.toString()?.trim().orEmpty()
                val target = runCatching { FtpRemotePath.normalize(rawTarget) }.getOrElse {
                    toast(it.message ?: "مسار غير صالح")
                    return@setPositiveButton
                }
                if (target == "/" || target == "." || target == entry.path) {
                    toast("مسار الوجهة غير صالح")
                    return@setPositiveButton
                }
                if (entry.isDirectory && target.startsWith(entry.path.trimEnd('/') + "/")) {
                    toast("لا يمكن نقل مجلد إلى داخل نفسه")
                    return@setPositiveButton
                }
                val client = ftp ?: return@setPositiveButton
                executor.execute {
                    try {
                        client.rename(entry.path, target)
                        val result = client.list(currentPath)
                        entries = result
                        main.post { if (!disposed) { setStatus("تم نقل العنصر"); renderEntries() } }
                    } catch (error: Exception) {
                        main.post { if (!disposed) setStatus(error.message ?: "تعذر نقل العنصر") }
                    }
                }
            }
            .show()
    }

    private fun promptRename(entry: ConsoleFtpEntry) = promptName("الاسم الجديد", entry.name) { name ->
        val client = ftp ?: return@promptName
        val target = runCatching { FtpRemotePath.child(FtpRemotePath.parent(entry.path), name) }.getOrElse {
            toast(it.message ?: "اسم غير صالح")
            return@promptName
        }
        executor.execute {
            try {
                client.rename(entry.path, target)
                val result = client.list(currentPath)
                entries = result
                main.post { if (!disposed) { setStatus("تمت إعادة التسمية"); renderEntries() } }
            } catch (error: Exception) {
                main.post { if (!disposed) setStatus(error.message ?: "تعذرت إعادة التسمية") }
            }
        }
    }

    private fun confirmDelete(entry: ConsoleFtpEntry) {
        AlertDialog.Builder(activity)
            .setTitle(translate("تأكيد الحذف"))
            .setMessage(translate(if (entry.isDirectory) "سيتم حذف المجلد وجميع محتوياته من الجهاز." else "سيتم حذف الملف من الجهاز."))
            .setNegativeButton(translate("إلغاء"), null)
            .setPositiveButton(translate("حذف")) { _, _ ->
                val client = ftp ?: return@setPositiveButton
                executor.execute {
                    try {
                        if (entry.isDirectory) client.deleteDirectoryRecursively(entry.path)
                        else client.deleteFile(entry.path)
                        val result = client.list(currentPath)
                        entries = result
                        main.post { if (!disposed) { setStatus("تم الحذف"); renderEntries() } }
                    } catch (error: Exception) {
                        main.post { if (!disposed) setStatus(error.message ?: "تعذر الحذف") }
                    }
                }
            }
            .show()
    }

    private fun promptName(title: String, initial: String = "", onSave: (String) -> Unit) {
        val field = EditText(activity).apply {
            setText(initial)
            setSingleLine(true)
            setTextColor(foreground())
            setHintTextColor(muted())
        }
        AlertDialog.Builder(activity)
            .setTitle(translate(title))
            .setView(field)
            .setNegativeButton(translate("إلغاء"), null)
            .setPositiveButton(translate("موافق")) { _, _ ->
                val value = field.text?.toString()?.trim().orEmpty()
                if (value.isNotBlank()) onSave(value)
            }
            .show()
    }

    private fun setStatus(message: String) {
        main.post {
            statusLabel?.text = translate(message)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(activity, translate(message), Toast.LENGTH_LONG).show()
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    }

    private fun leave() {
        if (disposed) return
        disposed = true
        executor.execute {
            runCatching { ftp?.close() }
            ftp = null
        }
    }

    override fun close() {
        if (destroyed) return
        destroyed = true
        disposed = true
        executor.execute {
            runCatching { ftp?.close() }
            ftp = null
            executor.shutdown()
        }
    }
}
