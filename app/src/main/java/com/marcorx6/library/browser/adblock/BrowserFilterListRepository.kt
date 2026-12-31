package com.marcorx6.library.browser.adblock

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Downloads and caches maintained filter sources off the UI thread.
 * Only domain-anchor and hosts-file rules supported by BrowserAdBlockEngine are consumed.
 */
internal class BrowserFilterListRepository(
    context: Context,
    private val engine: BrowserAdBlockEngine
) {
    private val cacheDirectory = File(context.applicationContext.filesDir, "browser-filters")
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "marco-browser-filters").apply { isDaemon = true }
    }
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        executor.execute {
            try {
                val cached = SOURCES.flatMap { readCache(it.cacheName) }
                if (cached.isNotEmpty()) engine.replaceFilters(cached)

                val merged = mutableListOf<String>()
                SOURCES.forEach { source ->
                    val cache = File(cacheDirectory, source.cacheName)
                    val fresh = cache.isFile &&
                        System.currentTimeMillis() - cache.lastModified() < REFRESH_INTERVAL_MS
                    if (fresh) {
                        merged += readCache(source.cacheName)
                    } else {
                        val downloaded = runCatching { download(source.url) }.getOrNull()
                        if (downloaded != null && parseSupportedLines(downloaded).isNotEmpty() &&
                            writeCache(source.cacheName, downloaded)
                        ) {
                            merged += parseSupportedLines(downloaded)
                        } else {
                            merged += readCache(source.cacheName)
                        }
                    }
                }
                if (merged.isNotEmpty()) engine.replaceFilters(merged)
            } finally {
                executor.shutdown()
            }
        }
    }

    private fun readCache(name: String): List<String> {
        val file = File(cacheDirectory, name)
        if (!file.isFile || file.length() !in 1..MAX_LIST_BYTES.toLong()) return emptyList()
        return runCatching { parseSupportedLines(file.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
    }

    private fun writeCache(name: String, contents: String): Boolean = runCatching {
        if (contents.toByteArray(Charsets.UTF_8).size > MAX_LIST_BYTES) return false
        if (!cacheDirectory.exists() && !cacheDirectory.mkdirs()) return false
        val target = File(cacheDirectory, name)
        val temporary = File(cacheDirectory, "$name.tmp")
        temporary.writeText(contents, Charsets.UTF_8)
        if (temporary.length() !in 1..MAX_LIST_BYTES.toLong()) {
            temporary.delete()
            return false
        }
        if (!temporary.renameTo(target)) {
            temporary.delete()
            return false
        }
        true
    }.getOrDefault(false)

    private fun download(source: String): String {
        var current = URI(source)
        for (redirectCount in 0..MAX_REDIRECTS) {
            require(isAllowedSource(current)) { "Untrusted filter-list URL" }
            val connection = (URL(current.toASCIIString()).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "MARCO-RX6-Browser/1.0")
                setRequestProperty("Accept", "text/plain,*/*;q=0.5")
            }
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    check(redirectCount < MAX_REDIRECTS) { "Too many filter-list redirects" }
                    val location = connection.getHeaderField("Location")
                        ?: error("Missing redirect location")
                    current = current.resolve(location)
                    check(isAllowedSource(current)) { "Filter-list redirect host is not trusted" }
                    continue
                }
                check(status == HttpURLConnection.HTTP_OK) { "Filter-list HTTP $status" }
                check(isWithinSizeLimit(connection.contentLengthLong)) { "Filter list exceeds size limit" }
                val output = ByteArrayOutputStream()
                connection.inputStream.use { input ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= MAX_LIST_BYTES) { "Filter list exceeds size limit" }
                        output.write(buffer, 0, count)
                    }
                }
                val body = output.toString(Charsets.UTF_8.name())
                val prefix = body.trimStart()
                check(!prefix.startsWith("<!DOCTYPE", true) && !prefix.startsWith("<html", true)) {
                    "Filter source returned HTML"
                }
                check(parseSupportedLines(body).isNotEmpty()) { "No supported filter rules found" }
                return body
            } finally {
                connection.disconnect()
            }
        }
        error("Could not download filter list")
    }

    internal companion object {
        private const val REFRESH_INTERVAL_MS = 24L * 60L * 60L * 1000L
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val MAX_LIST_BYTES = 8 * 1024 * 1024
        private const val MAX_REDIRECTS = 3
        private const val MAX_RULE_LINES = 500_000
        private const val MAX_RULE_LENGTH = 2_048
        private val TRUSTED_HOSTS = setOf("easylist.to", "easylist-downloads.adblockplus.org")

        internal fun isAllowedSource(uri: URI): Boolean {
            val host = uri.host?.lowercase() ?: return false
            return uri.scheme.equals("https", true) &&
                host in TRUSTED_HOSTS &&
                uri.userInfo == null &&
                uri.port in listOf(-1, 443)
        }

        internal fun isWithinSizeLimit(size: Long): Boolean = size < 0 || size <= MAX_LIST_BYTES

        private data class Source(val url: String, val cacheName: String)

        private val SOURCES = listOf(
            Source("https://easylist.to/easylist/easylist.txt", "easylist.txt"),
            Source("https://easylist.to/easylist/easyprivacy.txt", "easyprivacy.txt")
        )

        fun parseSupportedLines(contents: String): List<String> = buildList {
            contents.lineSequence().take(MAX_RULE_LINES).forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.length > MAX_RULE_LENGTH || line.startsWith("!")) return@forEach
                if (isSupportedDomainRule(line) || isHostsEntry(line)) add(line)
            }
        }

        private fun isSupportedDomainRule(line: String): Boolean {
            val domainModifier = Regex.escape("\$domain=")
            val pattern = "^(?:@@)?\\|\\|[A-Za-z0-9.-]+\\^(?:${domainModifier}[A-Za-z0-9.-]+(?:\\|~?[A-Za-z0-9.-]+)*)?$"
            return Regex(pattern).matches(line)
        }

        private fun isHostsEntry(line: String): Boolean {
            val fields = line.split(Regex("\\s+")).filter(String::isNotBlank)
            if (fields.size < 2 || fields.size > 20) return false
            if (fields.first() !in setOf("0.0.0.0", "127.0.0.1", "::", "::1")) return false
            return fields.drop(1).all { host ->
                host.length <= 253 && host.matches(Regex("[A-Za-z0-9.-]+")) &&
                    !host.startsWith(".") && !host.endsWith(".") && ".." !in host
            }
        }
    }
}
