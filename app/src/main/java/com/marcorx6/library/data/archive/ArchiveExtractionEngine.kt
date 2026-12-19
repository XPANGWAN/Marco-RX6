package com.marcorx6.library.data.archive

import com.github.junrar.Junrar
import net.lingala.zip4j.ZipFile
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

internal enum class ArchiveFormat { ZIP, SEVEN_ZIP, RAR }

internal data class ArchiveExtractionResult(
    val format: ArchiveFormat,
    val extractedFiles: Int,
    val extractedBytes: Long
)

/**
 * Extracts ZIP (including split and encrypted ZIP), 7z (including encrypted and
 * concatenated multi-volume 7z), and RAR (including encrypted and multi-volume RAR).
 */
internal class ArchiveExtractionEngine {
    fun detectFormat(archive: File): ArchiveFormat {
        require(archive.isFile && archive.canRead()) { "ملف الأرشيف غير موجود أو لا يمكن قراءته" }
        val name = archive.name.lowercase(Locale.ROOT)
        return when {
            name.endsWith(".zip") -> ArchiveFormat.ZIP
            name.endsWith(".rar") -> ArchiveFormat.RAR
            name.endsWith(".7z") || name.endsWith(".7z.001") -> ArchiveFormat.SEVEN_ZIP
            name.endsWith(".z01") || name.endsWith(".z02") ->
                throw IOException("اختر ملف ZIP الرئيسي، وليس جزء Z01 أو Z02")
            name.endsWith(".r00") || name.endsWith(".r01") ->
                throw IOException("اختر ملف RAR الأول؛ الأجزاء التالية تُقرأ تلقائياً")
            else -> throw IOException("صيغة الأرشيف غير مدعومة: ${archive.extension}")
        }
    }

    fun extract(
        archive: File,
        destination: File,
        password: String? = null,
        onProgress: (completed: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): ArchiveExtractionResult {
        val format = detectFormat(archive)
        if (!destination.exists() && !destination.mkdirs()) throw IOException("تعذر إنشاء مجلد فك الضغط")
        require(destination.isDirectory && destination.canWrite()) { "مجلد فك الضغط غير قابل للكتابة" }
        val root = destination.canonicalFile
        return when (format) {
            ArchiveFormat.ZIP -> extractZip(archive, root, password, onProgress)
            ArchiveFormat.SEVEN_ZIP -> extractSevenZip(archive, root, password, onProgress)
            ArchiveFormat.RAR -> {
                onProgress(0, 1, archive.name)
                Junrar.extract(archive, root, password)
                onProgress(1, 1, archive.name)
                summarize(format, root)
            }
        }
    }

    private fun extractZip(
        archive: File,
        destination: File,
        password: String?,
        onProgress: (Int, Int, String) -> Unit
    ): ArchiveExtractionResult {
        val zip = if (password.isNullOrEmpty()) ZipFile(archive) else ZipFile(archive, password.toCharArray())
        val headers = zip.fileHeaders
        headers.forEach { header -> ArchiveEntryPath.resolve(destination, header.fileName) }
        if (zip.isEncrypted && password.isNullOrEmpty()) throw IOException("هذا الملف محمي بكلمة مرور")
        val total = headers.size.coerceAtLeast(1)
        onProgress(0, total, archive.name)
        zip.extractAll(destination.absolutePath)
        onProgress(total, total, archive.name)
        return summarize(ArchiveFormat.ZIP, destination)
    }

    private fun extractSevenZip(
        archive: File,
        destination: File,
        password: String?,
        onProgress: (Int, Int, String) -> Unit
    ): ArchiveExtractionResult {
        val joined = if (archive.name.lowercase(Locale.ROOT).endsWith(".7z.001")) {
            joinSevenZipVolumes(archive)
        } else archive

        try {
            val builder = SevenZFile.builder()
                .setFile(joined)
                .setMaxMemoryLimitKb(512 * 1024)
            if (!password.isNullOrEmpty()) builder.setPassword(password)
            var files = 0
            var bytes = 0L
            builder.get().use { seven ->
                val total = seven.entries.count().coerceAtLeast(1)
                var completed = 0
                var entry = seven.nextEntry
                while (entry != null) {
                    val entryName = entry.name ?: "unnamed-$completed"
                    val output = ArchiveEntryPath.resolve(destination, entryName)
                    if (entry.isDirectory) {
                        if (!output.exists() && !output.mkdirs()) {
                            throw IOException("تعذر إنشاء مجلد: $entryName")
                        }
                    } else {
                        output.parentFile?.let { parent ->
                            if (!parent.exists() && !parent.mkdirs()) throw IOException("تعذر إنشاء مجلد: $entryName")
                        }
                        FileOutputStream(output).use { stream ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                val count = seven.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                stream.write(buffer, 0, count)
                                bytes += count
                            }
                        }
                        files++
                    }
                    completed++
                    onProgress(completed, total, entryName)
                    entry = seven.nextEntry
                }
            }
            return ArchiveExtractionResult(ArchiveFormat.SEVEN_ZIP, files, bytes)
        } finally {
            if (joined != archive) joined.delete()
        }
    }

    private fun joinSevenZipVolumes(firstPart: File): File {
        val firstName = firstPart.name
        val base = firstName.dropLast(3)
        val output = File.createTempFile("marco-7z-volumes-", ".7z", firstPart.parentFile)
        try {
            FileOutputStream(output).use { target ->
                var index = 1
                var found = 0
                while (true) {
                    val suffix = index.toString().padStart(3, '0')
                    val part = File(firstPart.parentFile, "$base$suffix")
                    if (!part.isFile) break
                    part.inputStream().use { input -> input.copyTo(target, 256 * 1024) }
                    found++
                    index++
                }
                if (found == 0) throw IOException("لم يتم العثور على أجزاء أرشيف 7z")
                val next = File(firstPart.parentFile, "$base${index.toString().padStart(3, '0')}")
                if (next.exists()) throw IOException("ترقيم أجزاء 7z غير متسلسل")
            }
            return output
        } catch (error: Exception) {
            output.delete()
            throw error
        }
    }

    private fun summarize(format: ArchiveFormat, root: File): ArchiveExtractionResult {
        var files = 0
        var bytes = 0L
        root.walkTopDown().filter { it.isFile }.forEach {
            files++
            bytes += it.length()
        }
        return ArchiveExtractionResult(format, files, bytes)
    }
}

internal object ArchiveEntryPath {
    fun resolve(destination: File, entryName: String): File {
        val normalized = entryName.replace('\\', '/')
        require(normalized.isNotBlank()) { "اسم عنصر الأرشيف فارغ" }
        require(!normalized.startsWith("/") && !Regex("^[A-Za-z]:").containsMatchIn(normalized)) {
            "الأرشيف يحتوي على مسار مطلق غير آمن"
        }
        require(normalized.split('/').none { it == ".." }) {
            "الأرشيف يحتوي على مسار يحاول الخروج من مجلد فك الضغط"
        }
        require(normalized.none { it.code < 0x20 || it.code == 0x7f }) {
            "اسم عنصر الأرشيف يحتوي على محارف غير مسموحة"
        }
        val root = destination.canonicalFile
        val output = File(root, normalized).canonicalFile
        require(output.path == root.path || output.path.startsWith(root.path + File.separator)) {
            "مسار عنصر الأرشيف خارج مجلد فك الضغط"
        }
        return output
    }
}
