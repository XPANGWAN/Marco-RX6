package com.marcorx6.library.data

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale

internal data class ConsoleFtpConfig(
    val host: String,
    val port: Int = 2121,
    val username: String = "anonymous",
    val password: String = "",
    val passiveMode: Boolean = true,
    val timeoutMillis: Int = 15_000
) {
    fun validate() {
        require(host.isNotBlank() && host.none { it.code < 0x20 || it.code == 0x7f }) {
            "أدخل عنوان IP أو اسم مضيف صحيح"
        }
        require(port in 1..65535) { "منفذ FTP يجب أن يكون بين 1 و65535" }
        require(timeoutMillis in 1_000..120_000) { "مهلة الاتصال غير صالحة" }
        require(username.none { it == '\r' || it == '\n' }) { "اسم مستخدم FTP غير صالح" }
        require(password.none { it == '\r' || it == '\n' }) { "كلمة مرور FTP غير صالحة" }
    }
}

internal data class ConsoleFtpEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedAtMillis: Long?
)

/**
 * A short-lived FTP session for PS4/PS5 servers.
 *
 * The caller owns the session and must close it from a background thread.
 * Credentials are deliberately not persisted by this class.
 */
internal class ConsoleFtpClient private constructor(
    private val client: FTPClient
) : Closeable {
    fun list(path: String): List<ConsoleFtpEntry> {
        val remotePath = FtpRemotePath.normalize(path)
        val entries = client.listFiles(remotePath)
        if (entries.isEmpty() && !FTPReply.isPositiveCompletion(client.replyCode)) {
            throw IOException("تعذر قراءة المجلد: " + client.replyString)
        }
        return entries.asSequence()
            .filterNot { it.name == "." || it.name == ".." }
            .filterNot { it.isSymbolicLink }
            .map { file ->
                val entryPath = FtpRemotePath.child(remotePath, file.name)
                ConsoleFtpEntry(
                    name = file.name,
                    path = entryPath,
                    isDirectory = file.isDirectory,
                    sizeBytes = file.size.coerceAtLeast(0L),
                    modifiedAtMillis = file.timestamp?.timeInMillis
                )
            }
            .sortedWith(compareBy<ConsoleFtpEntry> { !it.isDirectory }
                .thenBy { it.name.lowercase(Locale.ROOT) })
            .toList()
    }

    fun makeDirectory(path: String) {
        val target = FtpRemotePath.normalize(path)
        if (target == "/" || target == ".") return
        if (!client.makeDirectory(target)) {
            val previous = runCatching { client.printWorkingDirectory() }.getOrNull()
            if (!client.changeWorkingDirectory(target)) {
                throw IOException("تعذر إنشاء المجلد: " + client.replyString)
            }
            if (!previous.isNullOrBlank()) client.changeWorkingDirectory(previous)
        }
    }

    fun ensureDirectory(path: String) {
        val target = FtpRemotePath.normalize(path)
        if (target == "/" || target == ".") return
        val absolute = target.startsWith("/")
        var current = if (absolute) "/" else "."
        target.split('/').filter { it.isNotBlank() }.forEach { segment ->
            current = FtpRemotePath.child(current, segment)
            makeDirectory(current)
        }
    }

    fun uploadStream(
        remotePath: String,
        input: InputStream,
        expectedSize: Long = -1L,
        onProgress: (transferred: Long, total: Long) -> Unit = { _, _ -> }
    ) {
        val target = FtpRemotePath.normalize(remotePath)
        var transferred = 0L
        val tracked = object : FilterInputStream(BufferedInputStream(input)) {
            override fun read(): Int {
                val value = super.read()
                if (value >= 0) {
                    transferred++
                    onProgress(transferred, expectedSize)
                }
                return value
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val count = super.read(buffer, offset, length)
                if (count > 0) {
                    transferred += count
                    onProgress(transferred, expectedSize)
                }
                return count
            }
        }
        if (!client.storeFile(target, tracked)) {
            throw IOException("فشل إرسال الملف إلى الجهاز: " + client.replyString)
        }
    }

    fun deleteFile(path: String) {
        val target = FtpRemotePath.normalize(path)
        if (!client.deleteFile(target)) throw IOException("تعذر حذف الملف: " + client.replyString + "")
    }

    fun deleteEmptyDirectory(path: String) {
        val target = FtpRemotePath.normalize(path)
        require(target != "/" && target != ".") { "لا يمكن حذف جذر خادم FTP" }
        if (!client.removeDirectory(target)) throw IOException("تعذر حذف المجلد: " + client.replyString + "")
    }

    fun rename(source: String, destination: String) {
        val from = FtpRemotePath.normalize(source)
        val to = FtpRemotePath.normalize(destination)
        if (!client.rename(from, to)) throw IOException("تعذر إعادة تسمية العنصر: " + client.replyString + "")
    }

    fun downloadStream(
        remotePath: String,
        output: java.io.OutputStream,
        expectedSize: Long = -1L,
        onProgress: (transferred: Long, total: Long) -> Unit = { _, _ -> }
    ) {
        val source = FtpRemotePath.normalize(remotePath)
        var transferred = 0L
        val tracked = object : FilterOutputStream(BufferedOutputStream(output)) {
            override fun write(value: Int) {
                out.write(value)
                transferred++
                onProgress(transferred, expectedSize)
            }
            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                out.write(buffer, offset, length)
                transferred += length
                onProgress(transferred, expectedSize)
            }
        }
        if (!client.retrieveFile(source, tracked)) {
            throw IOException("فشل تنزيل الملف من الجهاز: " + client.replyString)
        }
        tracked.flush()
    }

    fun uploadFile(
        localFile: File,
        remotePath: String,
        onProgress: (transferred: Long, total: Long) -> Unit = { _, _ -> }
    ) {
        require(localFile.isFile && localFile.canRead()) { "ملف الهاتف غير موجود أو لا يمكن قراءته" }
        val target = FtpRemotePath.normalize(remotePath)
        val total = localFile.length()
        FileInputStream(localFile).use { raw ->
            val tracked = object : FilterInputStream(BufferedInputStream(raw)) {
                var transferred = 0L
                override fun read(): Int {
                    val value = super.read()
                    if (value >= 0) {
                        transferred++
                        onProgress(transferred, total)
                    }
                    return value
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    val count = super.read(buffer, offset, length)
                    if (count > 0) {
                        transferred += count
                        onProgress(transferred, total)
                    }
                    return count
                }
            }
            if (!client.storeFile(target, tracked)) throw IOException("فشل رفع الملف: " + client.replyString + "")
        }
    }

    fun downloadFile(
        remotePath: String,
        localFile: File,
        expectedSize: Long = -1L,
        onProgress: (transferred: Long, total: Long) -> Unit = { _, _ -> }
    ) {
        val source = FtpRemotePath.normalize(remotePath)
        localFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs()) throw IOException("تعذر إنشاء مجلد الهاتف")
        }
        var transferred = 0L
        FileOutputStream(localFile).use { raw ->
            val tracked = object : FilterOutputStream(BufferedOutputStream(raw)) {
                override fun write(value: Int) {
                    out.write(value)
                    transferred++
                    onProgress(transferred, expectedSize)
                }
                override fun write(buffer: ByteArray, offset: Int, length: Int) {
                    out.write(buffer, offset, length)
                    transferred += length
                    onProgress(transferred, expectedSize)
                }
            }
            if (!client.retrieveFile(source, tracked)) {
                localFile.delete()
                throw IOException("فشل تنزيل الملف من الجهاز: " + client.replyString + "")
            }
        }
    }


    fun uploadDirectory(
        localDirectory: File,
        remoteDirectory: String,
        onProgress: (relativePath: String, transferred: Long, total: Long) -> Unit = { _, _, _ -> }
    ) {
        require(localDirectory.isDirectory && localDirectory.canRead()) {
            "مجلد الهاتف غير موجود أو لا يمكن قراءته"
        }
        val root = localDirectory.canonicalFile
        val remoteRoot = FtpRemotePath.normalize(remoteDirectory)
        makeDirectory(remoteRoot)
        root.walkTopDown().drop(1).forEach { item ->
            require(!java.nio.file.Files.isSymbolicLink(item.toPath())) {
                "لا يمكن رفع رابط رمزي من الهاتف"
            }
            val relative = item.relativeTo(root).invariantSeparatorsPath
            val target = FtpRemotePath.normalize(remoteRoot.trimEnd('/') + "/" + relative)
            if (item.isDirectory) {
                makeDirectory(target)
            } else if (item.isFile) {
                uploadFile(item, target) { transferred, total ->
                    onProgress(relative, transferred, total)
                }
            }
        }
    }

    fun downloadDirectory(
        remoteDirectory: String,
        localDirectory: File,
        onProgress: (relativePath: String, transferred: Long, total: Long) -> Unit = { _, _, _ -> }
    ) {
        val remoteRoot = FtpRemotePath.normalize(remoteDirectory)
        if (!localDirectory.exists() && !localDirectory.mkdirs()) {
            throw IOException("تعذر إنشاء مجلد الهاتف")
        }
        require(localDirectory.isDirectory) { "مسار الهاتف ليس مجلداً" }
        list(remoteRoot).forEach { entry ->
            val destination = File(localDirectory, entry.name)
            if (entry.isDirectory) {
                downloadDirectory(entry.path, destination) { relative, transferred, total ->
                    val nested = if (relative.isEmpty()) entry.name else entry.name + "/" + relative
                    onProgress(nested, transferred, total)
                }
            } else {
                downloadFile(entry.path, destination, entry.sizeBytes) { transferred, total ->
                    onProgress(entry.name, transferred, total)
                }
            }
        }
    }

    fun deleteDirectoryRecursively(path: String) {
        val target = FtpRemotePath.normalize(path)
        require(target != "/" && target != ".") { "لا يمكن حذف جذر خادم FTP" }
        list(target).forEach { entry ->
            if (entry.isDirectory) deleteDirectoryRecursively(entry.path)
            else deleteFile(entry.path)
        }
        deleteEmptyDirectory(target)
    }

    fun moveRemote(source: String, destination: String) = rename(source, destination)

    override fun close() {
        runCatching { if (client.isConnected) client.logout() }
        runCatching { if (client.isConnected) client.disconnect() }
    }

    companion object {
        fun connect(config: ConsoleFtpConfig): ConsoleFtpClient {
            config.validate()
            val ftp = FTPClient().apply {
                setControlEncoding("UTF-8")
                setConnectTimeout(config.timeoutMillis)
                setDefaultTimeout(config.timeoutMillis)
                setDataTimeout(config.timeoutMillis)
                setBufferSize(128 * 1024)
            }
            try {
                ftp.connect(config.host.trim(), config.port)
                if (!FTPReply.isPositiveCompletion(ftp.replyCode)) {
                    throw IOException("رفض خادم FTP الاتصال: " + ftp.replyString)
                }
                if (!ftp.login(config.username, config.password)) {
                    throw IOException("فشل تسجيل الدخول إلى FTP: " + ftp.replyString + "")
                }
                if (config.passiveMode) ftp.enterLocalPassiveMode() else ftp.enterLocalActiveMode()
                if (!ftp.setFileType(FTP.BINARY_FILE_TYPE)) {
                    throw IOException("تعذر تفعيل النقل الثنائي للملفات")
                }
                return ConsoleFtpClient(ftp)
            } catch (error: Exception) {
                runCatching { if (ftp.isConnected) ftp.disconnect() }
                throw error
            }
        }
    }
}
