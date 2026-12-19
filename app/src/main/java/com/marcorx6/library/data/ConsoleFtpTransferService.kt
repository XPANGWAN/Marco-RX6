package com.marcorx6.library.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.marcorx6.library.R
import com.marcorx6.library.data.archive.ArchiveExtractionEngine
import com.marcorx6.library.ui.activity.MainActivity
import java.io.File
import java.util.concurrent.Executors

/**
 * Foreground owner for long FTP tasks. It keeps archive-to-console extraction
 * alive while the app is backgrounded and never writes decompressed entries locally.
 */
internal class ConsoleFtpTransferService : Service() {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Marco-FTP-Background").apply { isDaemon = false }
    }
    private val taskLock = Any()
    private var pendingTasks = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastByteNotification = 0L
    private val engine = ArchiveExtractionEngine()
    private val notifications by lazy { getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "MARCO FTP transfers", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress for transfers between MARCO and PlayStation consoles"
                    setShowBadge(false)
                }
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val isFileTransfer = action != null &&
            action in setOf(ACTION_UPLOAD_FILE, ACTION_DOWNLOAD_FILE, ACTION_UPLOAD_TREE, ACTION_DOWNLOAD_TREE)
        val isArchiveTransfer = action == ACTION_EXTRACT_ARCHIVE_TO_CONSOLE
        if (isFileTransfer || isArchiveTransfer) beginTask()

        val initial = buildNotification("Preparing FTP transfer", 0, 0, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, initial)
        }

        if (isFileTransfer) {
            val transferIntent = intent ?: return START_NOT_STICKY
            val transferAction = transferIntent.action.orEmpty()
            val config = ConsoleFtpConfig(
                host = transferIntent.getStringExtra(EXTRA_HOST).orEmpty(),
                port = transferIntent.getIntExtra(EXTRA_PORT, 2121),
                username = transferIntent.getStringExtra(EXTRA_USERNAME).orEmpty(),
                password = transferIntent.getStringExtra(EXTRA_FTP_PASSWORD).orEmpty()
            )
            val remotePath = transferIntent.getStringExtra(EXTRA_REMOTE_PATH).orEmpty()
            val destinationUri = transferIntent.getStringExtra(EXTRA_FILE_URI).orEmpty()
            executor.execute {
                var client: ConsoleFtpClient? = null
                try {
                    require(destinationUri.isNotBlank() && remotePath.isNotBlank()) { "Missing file transfer details" }
                    config.validate()
                    val ftpClient = ConsoleFtpClient.connect(config)
                    client = ftpClient
                    val uri = Uri.parse(destinationUri)
                    when (transferAction) {
                        ACTION_UPLOAD_FILE -> {
                            contentResolver.openInputStream(uri).use { input ->
                                if (input == null) throw IllegalStateException("Could not read selected phone file")
                                ftpClient.uploadStream(remotePath, input) { transferred, total ->
                                    updateByteProgress(transferred, total, remotePath)
                                }
                            }
                            finishWithNotification("Uploaded to console: " + remotePath)
                        }
                        ACTION_DOWNLOAD_FILE -> {
                            contentResolver.openOutputStream(uri, "w").use { output ->
                                if (output == null) throw IllegalStateException("Could not write selected phone destination")
                                ftpClient.downloadStream(remotePath, output) { transferred, total ->
                                    updateByteProgress(transferred, total, remotePath)
                                }
                            }
                            finishWithNotification("Downloaded from console: " + remotePath)
                        }
                        ACTION_UPLOAD_TREE -> {
                            val tree = DocumentFile.fromTreeUri(this, uri)
                                ?: throw IllegalStateException("Could not open selected phone folder")
                            require(tree.isDirectory) { "Selected item is not a folder" }
                            uploadTree(ftpClient, tree, remotePath)
                            finishWithNotification("Uploaded folder contents to console: " + remotePath)
                        }
                        ACTION_DOWNLOAD_TREE -> {
                            val tree = DocumentFile.fromTreeUri(this, uri)
                                ?: throw IllegalStateException("Could not open selected phone folder")
                            require(tree.isDirectory) { "Selected item is not a folder" }
                            downloadTree(ftpClient, remotePath, tree)
                            finishWithNotification("Downloaded console folder: " + remotePath)
                        }
                    }
                } catch (error: Exception) {
                    finishWithNotification("FTP transfer failed: " + (error.message ?: "Unknown error"))
                } finally {
                    runCatching { client?.close() }
                    completeTask(startId)
                }
            }
            return START_NOT_STICKY
        }

        if (!isArchiveTransfer) {
            finishWithNotification("Unsupported FTP task")
            synchronized(taskLock) {
                if (pendingTasks == 0) {
                    releaseTransferLocks()
                    stopForeground(STOP_FOREGROUND_DETACH)
                    stopSelf(startId)
                }
            }
            return START_NOT_STICKY
        }

        val archiveIntent = intent ?: return START_NOT_STICKY
        val archivePath = archiveIntent.getStringExtra(EXTRA_ARCHIVE_PATH).orEmpty()
        val tempDirectory = archiveIntent.getStringExtra(EXTRA_TEMP_DIRECTORY).orEmpty()
        val remoteDirectory = archiveIntent.getStringExtra(EXTRA_REMOTE_DIRECTORY).orEmpty()
        val config = ConsoleFtpConfig(
            host = archiveIntent.getStringExtra(EXTRA_HOST).orEmpty(),
            port = archiveIntent.getIntExtra(EXTRA_PORT, 2121),
            username = archiveIntent.getStringExtra(EXTRA_USERNAME).orEmpty(),
            password = archiveIntent.getStringExtra(EXTRA_FTP_PASSWORD).orEmpty()
        )
        val archivePassword = archiveIntent.getStringExtra(EXTRA_ARCHIVE_PASSWORD)

        executor.execute {
            var client: ConsoleFtpClient? = null
            try {
                val archive = File(archivePath)
                val temp = File(tempDirectory)
                require(temp.isDirectory) { "Temporary archive parts are not accessible" }
                require(archive.isFile && archive.canRead()) { "Archive file is not accessible" }
                config.validate()
                val ftpClient = ConsoleFtpClient.connect(config)
                client = ftpClient
                val result = engine.extractToFtp(archive, ftpClient, remoteDirectory, archivePassword) { completed, total, current ->
                    updateProgress(completed, total, current)
                }
                finishWithNotification(
                    "Extraction sent to console • " + result.extractedFiles + " files • " + formatSize(result.extractedBytes)
                )
            } catch (error: Exception) {
                finishWithNotification("FTP transfer failed: " + (error.message ?: "Unknown error"))
            } finally {
                runCatching { client?.close() }
                if (tempDirectory.isNotBlank()) File(tempDirectory).deleteRecursively()
                completeTask(startId)
            }
        }
        return START_NOT_STICKY
    }


    private fun uploadTree(client: ConsoleFtpClient, localDirectory: DocumentFile, remoteDirectory: String) {
        client.ensureDirectory(remoteDirectory)
        localDirectory.listFiles().forEach { child ->
            val name = child.name?.takeIf { it.isNotBlank() } ?: return@forEach
            val remoteChild = FtpRemotePath.child(remoteDirectory, name)
            if (child.isDirectory) {
                client.ensureDirectory(remoteChild)
                uploadTree(client, child, remoteChild)
            } else if (child.isFile) {
                contentResolver.openInputStream(child.uri).use { input ->
                    if (input == null) throw IllegalStateException("Could not read phone file: $name")
                    client.uploadStream(remoteChild, input, child.length()) { transferred, total ->
                        updateByteProgress(transferred, total, name)
                    }
                }
            }
        }
    }

    private fun downloadTree(client: ConsoleFtpClient, remoteDirectory: String, localDirectory: DocumentFile) {
        client.list(remoteDirectory).forEach { entry ->
            if (entry.isDirectory) {
                val directory = localDirectory.findFile(entry.name)?.takeIf { it.isDirectory }
                    ?: localDirectory.createDirectory(entry.name)
                    ?: throw IllegalStateException("Could not create phone folder: ${entry.name}")
                downloadTree(client, entry.path, directory)
            } else {
                val file = localDirectory.findFile(entry.name)?.takeIf { it.isFile }
                    ?: localDirectory.createFile("application/octet-stream", entry.name)
                    ?: throw IllegalStateException("Could not create phone file: ${entry.name}")
                contentResolver.openOutputStream(file.uri, "w").use { output ->
                    if (output == null) throw IllegalStateException("Could not write phone file: ${entry.name}")
                    client.downloadStream(entry.path, output, entry.sizeBytes) { transferred, total ->
                        updateByteProgress(transferred, total, entry.name)
                    }
                }
            }
        }
    }


    private fun beginTask() {
        synchronized(taskLock) {
            pendingTasks++
            if (pendingTasks == 1) {
                runCatching {
                    val power = getSystemService(POWER_SERVICE) as PowerManager
                    wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:FTP").apply {
                        setReferenceCounted(false)
                        acquire(6 * 60 * 60 * 1000L)
                    }
                }
                runCatching {
                    val wifi = getSystemService(WIFI_SERVICE) as WifiManager
                    wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$packageName:FTP").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }
            }
        }
    }

    private fun completeTask(startId: Int) {
        synchronized(taskLock) {
            pendingTasks = (pendingTasks - 1).coerceAtLeast(0)
            if (pendingTasks == 0) {
                releaseTransferLocks()
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf(startId)
            }
        }
    }

    private fun releaseTransferLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        wifiLock = null
    }

    private fun updateByteProgress(transferred: Long, total: Long, current: String) {
        if (transferred < lastByteNotification) lastByteNotification = 0L
        val hasKnownTotal = total > 0L
        if (transferred - lastByteNotification < 1024L * 1024L && (!hasKnownTotal || transferred < total)) return
        lastByteNotification = transferred
        notifications.notify(
            NOTIFICATION_ID,
            buildNotification(
                "Transferring: $current • ${formatSize(transferred)}",
                if (hasKnownTotal) transferred.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0,
                if (hasKnownTotal) total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0,
                !hasKnownTotal
            )
        )
    }

    private fun updateProgress(completed: Int, total: Int, current: String) {
        val max = total.coerceAtLeast(1)
        val progress = completed.coerceIn(0, max)
        notifications.notify(
            NOTIFICATION_ID,
            buildNotification("Sending: $current", progress, max, false)
        )
    }

    private fun finishWithNotification(message: String) {
        notifications.notify(NOTIFICATION_ID, buildNotification(message, 0, 0, false, ongoing = false))
    }

    private fun buildNotification(
        message: String,
        progress: Int,
        max: Int,
        indeterminate: Boolean,
        ongoing: Boolean = true
    ) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher)
        .setContentTitle("MARCO RX6 • FTP")
        .setContentText(message.take(180))
        .setStyle(NotificationCompat.BigTextStyle().bigText(message))
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .setOngoing(ongoing)
        .setOnlyAlertOnce(true)
        .setAutoCancel(!ongoing)
        .setProgress(max, progress, indeterminate)
        .build()

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        executor.shutdownNow()
        releaseTransferLocks()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "marco_ftp_transfer"
        private const val NOTIFICATION_ID = 8407
        private const val ACTION_EXTRACT_ARCHIVE_TO_CONSOLE = "com.marcorx6.library.FTP_EXTRACT_ARCHIVE"
        private const val ACTION_UPLOAD_FILE = "com.marcorx6.library.FTP_UPLOAD_FILE"
        private const val ACTION_DOWNLOAD_FILE = "com.marcorx6.library.FTP_DOWNLOAD_FILE"
        private const val ACTION_UPLOAD_TREE = "com.marcorx6.library.FTP_UPLOAD_TREE"
        private const val ACTION_DOWNLOAD_TREE = "com.marcorx6.library.FTP_DOWNLOAD_TREE"
        private const val EXTRA_FILE_URI = "file_uri"
        private const val EXTRA_REMOTE_PATH = "remote_path"
        private const val EXTRA_ARCHIVE_PATH = "archive_path"
        private const val EXTRA_TEMP_DIRECTORY = "temp_directory"
        private const val EXTRA_REMOTE_DIRECTORY = "remote_directory"
        private const val EXTRA_HOST = "ftp_host"
        private const val EXTRA_PORT = "ftp_port"
        private const val EXTRA_USERNAME = "ftp_username"
        private const val EXTRA_FTP_PASSWORD = "ftp_password"
        private const val EXTRA_ARCHIVE_PASSWORD = "archive_password"

        fun startUploadFile(context: Context, config: ConsoleFtpConfig, uri: Uri, remotePath: String) {
            startFileTransfer(context, ACTION_UPLOAD_FILE, config, uri, remotePath)
        }

        fun startDownloadFile(context: Context, config: ConsoleFtpConfig, uri: Uri, remotePath: String) {
            startFileTransfer(context, ACTION_DOWNLOAD_FILE, config, uri, remotePath)
        }

        private fun startFileTransfer(
            context: Context,
            action: String,
            config: ConsoleFtpConfig,
            uri: Uri,
            remotePath: String
        ) {
            val intent = Intent(context, ConsoleFtpTransferService::class.java).apply {
                this.action = action
                putExtra(EXTRA_HOST, config.host)
                putExtra(EXTRA_PORT, config.port)
                putExtra(EXTRA_USERNAME, config.username)
                putExtra(EXTRA_FTP_PASSWORD, config.password)
                putExtra(EXTRA_FILE_URI, uri.toString())
                putExtra(EXTRA_REMOTE_PATH, remotePath)
            }
            ContextCompat.startForegroundService(context, intent)
        }


        fun startUploadTree(context: Context, config: ConsoleFtpConfig, uri: Uri, remotePath: String) {
            startTreeTransfer(context, ACTION_UPLOAD_TREE, config, uri, remotePath)
        }

        fun startDownloadTree(context: Context, config: ConsoleFtpConfig, uri: Uri, remotePath: String) {
            startTreeTransfer(context, ACTION_DOWNLOAD_TREE, config, uri, remotePath)
        }

        private fun startTreeTransfer(
            context: Context,
            action: String,
            config: ConsoleFtpConfig,
            uri: Uri,
            remotePath: String
        ) {
            val intent = Intent(context, ConsoleFtpTransferService::class.java).apply {
                this.action = action
                putExtra(EXTRA_HOST, config.host)
                putExtra(EXTRA_PORT, config.port)
                putExtra(EXTRA_USERNAME, config.username)
                putExtra(EXTRA_FTP_PASSWORD, config.password)
                putExtra(EXTRA_FILE_URI, uri.toString())
                putExtra(EXTRA_REMOTE_PATH, remotePath)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startArchiveExtraction(
            context: Context,
            archive: File,
            tempDirectory: File,
            config: ConsoleFtpConfig,
            remoteDirectory: String,
            archivePassword: String?
        ) {
            val intent = Intent(context, ConsoleFtpTransferService::class.java).apply {
                action = ACTION_EXTRACT_ARCHIVE_TO_CONSOLE
                putExtra(EXTRA_ARCHIVE_PATH, archive.absolutePath)
                putExtra(EXTRA_TEMP_DIRECTORY, tempDirectory.absolutePath)
                putExtra(EXTRA_REMOTE_DIRECTORY, remoteDirectory)
                putExtra(EXTRA_HOST, config.host)
                putExtra(EXTRA_PORT, config.port)
                putExtra(EXTRA_USERNAME, config.username)
                putExtra(EXTRA_FTP_PASSWORD, config.password)
                putExtra(EXTRA_ARCHIVE_PASSWORD, archivePassword)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
