package com.marcorx6.library.data

/**
 * Normalizes paths received from the FTP browser before they are sent to a console.
 *
 * FTP servers commonly expose a chrooted filesystem, so this helper does not
 * assume a particular PS4/PS5 root directory. It only prevents malformed paths
 * and traversal above the server-visible root.
 */
internal object FtpRemotePath {
    fun normalize(path: String): String {
        val input = path.trim().replace('\\', '/')
        require(input.isNotEmpty()) { "مسار FTP فارغ" }
        require(input.none { it.code < 0x20 || it.code == 0x7f }) {
            "مسار FTP يحتوي على محارف تحكم"
        }

        val absolute = input.startsWith("/")
        val segments = mutableListOf<String>()
        input.split('/').forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    require(segments.isNotEmpty()) { "لا يمكن تجاوز جذر خادم FTP" }
                    segments.removeAt(segments.lastIndex)
                }
                else -> segments += segment
            }
        }

        val joined = segments.joinToString("/")
        return when {
            absolute -> if (joined.isEmpty()) "/" else "/$joined"
            joined.isEmpty() -> "."
            else -> joined
        }
    }

    fun child(parent: String, name: String): String {
        val safeName = name.trim()
        require(safeName.isNotEmpty()) { "اسم عنصر FTP فارغ" }
        require(safeName != "." && safeName != "..") { "اسم عنصر FTP غير صالح" }
        require('/' !in safeName && '\\' !in safeName) {
            "اسم عنصر FTP يجب ألا يحتوي على فواصل مسار"
        }
        require(safeName.none { it.code < 0x20 || it.code == 0x7f }) {
            "اسم عنصر FTP يحتوي على محارف تحكم"
        }

        val base = normalize(parent)
        val combined = if (base == "/") "/$safeName" else "$base/$safeName"
        return normalize(combined)
    }

    fun parent(path: String): String {
        val normalized = normalize(path)
        if (normalized == "/" || normalized == ".") return normalized
        val separator = normalized.lastIndexOf('/')
        return when {
            separator < 0 -> "."
            separator == 0 -> "/"
            else -> normalized.substring(0, separator)
        }
    }

    fun name(path: String): String {
        val normalized = normalize(path)
        if (normalized == "/" || normalized == ".") return normalized
        return normalized.substringAfterLast('/')
    }
}
