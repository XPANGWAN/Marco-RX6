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
        val input = path.trim().replace('\\\\', '/')
        require(input.isNotEmpty()) { "FTP path cannot be empty" }
        require(input.none { it.code < 0x20 || it.code == 0x7f }) {
            "FTP path contains control characters"
        }

        val absolute = input.startsWith("/")
        val segments = mutableListOf<String>()
        input.split('/').forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    require(segments.isNotEmpty()) { "FTP path cannot escape the server root" }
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
        require(safeName.isNotEmpty()) { "FTP entry name cannot be empty" }
        require(safeName != "." && safeName != "..") { "Invalid FTP entry name" }
        require('/' !in safeName && '\\\\' !in safeName) {
            "FTP entry name must not contain path separators"
        }
        require(safeName.none { it.code < 0x20 || it.code == 0x7f }) {
            "FTP entry name contains control characters"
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
