package com.marcorx6.library.data

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.io.File
import java.net.ServerSocket
import java.net.URL
import java.net.URI
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection

/**
 * Temporary HTTP bridge for BinLoader. The PS4 reads the manifest and each
 * piece from the phone; the phone fetches the corresponding byte range from
 * the original HTTPS source, preserving browser request headers.
 */
internal class BinLoaderPackageProxy(
    private val server: ServerSocket,
    private val sourceUrl: String,
    private val totalSize: Long,
    private val digest: String,
    private val userAgent: String,
    private val referrer: String,
    private val cookie: String,
    private val stagedFile: File? = null,
    private val onActivity: (String) -> Unit = {},
    private val onProgress: (Long, Long) -> Unit = { _, _ -> }
) {
    companion object {
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 60_000
    }

    private val pieces = BinLoaderProtocol.planPieces(totalSize)
    private val completed = BooleanArray(pieces.size)
    private val completedRanges = Array(pieces.size) { mutableListOf<BinLoaderProtocol.ByteRange>() }
    private val completedCount = AtomicInteger(0)
    private val lastReportedProgress = AtomicInteger(-1)
    private val lastProgressCallbackNanos = AtomicLong(0L)
    private val attempts = AtomicIntegerArray(pieces.size)
    private val fatalError = AtomicReference<String?>(null)
    private val manifestRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    private val packageRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    private val workers = Executors.newFixedThreadPool(4) { task ->
        Thread(task, "Marco-BinLoader-Proxy").apply { isDaemon = true }
    }

    fun manifestUrl(host: String): String = "http://$host:${server.localPort}/json/0.json"

    fun manifestJson(host: String): String =
        BinLoaderProtocol.buildManifestJson(host, server.localPort, totalSize, digest, pieces)

    /**
     * Serve manifest + pieces until every piece has been fully streamed to PS4.
     * A timeout is reported as a transfer failure, not a false install success.
     */
    fun serveUntilComplete(manifestHost: String, timeoutMinutes: Long = 180) {
        server.soTimeout = 1_000
        val startedAt = System.nanoTime()
        val deadline = startedAt + TimeUnit.MINUTES.toNanos(timeoutMinutes)
        try {
            while (completedCount.get() < pieces.size && System.nanoTime() < deadline) {
                fatalError.get()?.let { error(it) }
                val elapsedSeconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startedAt)
                if (!manifestRequested.get() && elapsedSeconds >= 90L) {
                    error("أُرسل payload إلى PS4 لكن الجهاز لم يطلب Manifest خلال 90 ثانية؛ تحقق من توافق BinLoader في GoldHEN ومن اتصال الهاتف وPS4 بالشبكة نفسها")
                }
                if (manifestRequested.get() && !packageRequested.get() && elapsedSeconds >= 180L) {
                    error("PS4 وصل إلى Manifest لكنه لم يبدأ طلب بيانات PKG؛ تحقق من بيانات الحزمة ونوعها ومساحة التخزين في الجهاز")
                }
                val client = try {
                    server.accept()
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                }
                workers.execute { handle(client, manifestHost) }
            }
            fatalError.get()?.let { error(it) }
            check(completedCount.get() == pieces.size) {
                "انتهت مهلة انتظار نقل أجزاء PKG من الهاتف إلى PS4"
            }
        } finally {
            // A piece can become fully covered while another duplicate/range request
            // is still streaming. Do not return (and close the HTTP server/delete a
            // staged PKG) while any handler is still using it.
            workers.shutdown()
            if (!workers.awaitTermination(65, TimeUnit.SECONDS)) {
                workers.shutdownNow()
                check(workers.awaitTermination(5, TimeUnit.SECONDS)) {
                    "انتهت جلسة BinLoader بينما بقيت طلبات HTTP معلقة"
                }
            }
        }
    }

    private fun handle(client: java.net.Socket, manifestHost: String) {
        client.use { socket ->
            socket.soTimeout = READ_TIMEOUT_MS
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
            val requestLine = reader.readLine().orEmpty()
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val separator = line.indexOf(':')
                if (separator > 0) {
                    headers[line.substring(0, separator).trim().lowercase(Locale.ROOT)] =
                        line.substring(separator + 1).trim()
                }
            }
            val method = requestLine.substringBefore(' ')
            val rawTarget = requestLine.split(' ').getOrNull(1).orEmpty()
            // Accept both origin-form and absolute-form request targets, and tolerate
            // a trailing slash just like the original DirectPackageInstaller server.
            val targetPath = runCatching {
                if (rawTarget.startsWith("http://", true) || rawTarget.startsWith("https://", true)) {
                    URI(rawTarget).rawPath.orEmpty()
                } else rawTarget.substringBefore('?')
            }.getOrDefault(rawTarget.substringBefore('?')).trimEnd('/')
            when {
                (method == "GET" || method == "HEAD") && targetPath == "/json/0.json" -> {
                    if (manifestRequested.compareAndSet(false, true)) {
                        onActivity("PS4 اتصل بخادم Manifest بنجاح؛ جارٍ انتظار طلب ملف PKG…")
                    }
                    respondBytes(socket, 200, "application/json; charset=utf-8",
                        manifestJson(manifestHost).toByteArray(Charsets.UTF_8), method == "HEAD")
                }
                (method == "GET" || method == "HEAD") && targetPath.startsWith("/pkg/") -> {
                    if (packageRequested.compareAndSet(false, true)) {
                        onActivity("PS4 بدأ طلب بيانات PKG؛ النقل جارٍ الآن…")
                    }
                    servePiece(
                        socket,
                        targetPath.substringAfterLast('/').toIntOrNull(),
                        method == "HEAD",
                        headers["range"]
                    )
                }
                else -> respondText(socket, 404, "Not Found")
            }
        }
    }

    private fun servePiece(
        socket: java.net.Socket,
        index: Int?,
        headOnly: Boolean,
        rangeHeader: String?
    ) {
        val piece = index?.let { pieces.getOrNull(it) }
        if (piece == null) {
            respondText(socket, 404, "Unknown package piece")
            return
        }
        val localRange = BinLoaderProtocol.parseRequestRange(rangeHeader, piece.size)
        if (localRange == null) {
            respondText(socket, 416, "Requested range is not satisfiable")
            return
        }
        val expected = localRange.length
        val partialRequest = !rangeHeader.isNullOrBlank()
        val localContentRange = if (partialRequest) {
            "bytes ${localRange.start}-${localRange.endInclusive}/${piece.size}"
        } else null
        if (headOnly) {
            writeHeaders(
                socket,
                if (partialRequest) 206 else 200,
                "application/octet-stream",
                expected,
                localContentRange
            )
            return
        }

        val remoteStart = piece.offset + localRange.start
        val remoteEnd = piece.offset + localRange.endInclusive
        stagedFile?.let { file ->
            serveStagedRange(socket, file, piece, localRange, expected, partialRequest, localContentRange, remoteStart)
            return
        }
        val connection = try {
            openRange(remoteStart, remoteEnd)
        } catch (error: Exception) {
            recordPieceFailure(piece, error)
            runCatching { respondText(socket, 502, error.message ?: "Upstream connection failed") }
            return
        }
        var responseStarted = false
        var upstreamReadFailed = false
        try {
            writeHeaders(
                socket,
                if (partialRequest) 206 else 200,
                "application/octet-stream",
                expected,
                localContentRange
            )
            responseStarted = true
            var sent = 0L
            val input = try {
                connection.inputStream
            } catch (error: Exception) {
                upstreamReadFailed = true
                throw error
            }
            input.use {
                val output = socket.getOutputStream()
                val buffer = ByteArray(128 * 1024)
                while (sent < expected) {
                    val count = try {
                        it.read(buffer, 0, minOf(buffer.size.toLong(), expected - sent).toInt())
                    } catch (error: Exception) {
                        upstreamReadFailed = true
                        throw error
                    }
                    if (count < 0) {
                        upstreamReadFailed = true
                        break
                    }
                    if (count == 0) continue
                    // A downstream PS4 socket write failure is not an upstream
                    // source failure; PS4 may legitimately retry that byte range.
                    output.write(buffer, 0, count)
                    recordPieceProgress(
                        piece,
                        BinLoaderProtocol.ByteRange(localRange.start + sent, localRange.start + sent + count - 1L)
                    )
                    sent += count
                }
                output.flush()
            }
            if (sent != expected) upstreamReadFailed = true
            check(sent == expected) {
                "انقطع مصدر PKG أثناء نقل الجزء ${piece.index + 1}: $sent/$expected"
            }
        } catch (error: Exception) {
            if (upstreamReadFailed) recordPieceFailure(piece, error)
            if (!responseStarted) {
                runCatching { respondText(socket, 502, error.message ?: "Upstream error") }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun serveStagedRange(
        socket: java.net.Socket,
        file: File,
        piece: BinLoaderProtocol.PieceRange,
        range: BinLoaderProtocol.ByteRange,
        expected: Long,
        partialRequest: Boolean,
        contentRange: String?,
        absoluteStart: Long
    ) {
        var responseStarted = false
        var stagedReadFailed = false
        try {
            check(file.isFile && file.length() == totalSize) { "نسخة PKG المؤقتة غير مكتملة أو حُذفت" }
            writeHeaders(socket, if (partialRequest) 206 else 200, "application/octet-stream", expected, contentRange)
            responseStarted = true
            RandomAccessFile(file, "r").use { input ->
                input.seek(absoluteStart)
                val output = socket.getOutputStream()
                val buffer = ByteArray(128 * 1024)
                var sent = 0L
                while (sent < expected) {
                    val count = try {
                        input.read(buffer, 0, minOf(buffer.size.toLong(), expected - sent).toInt())
                    } catch (error: Exception) {
                        stagedReadFailed = true
                        throw error
                    }
                    if (count < 0) {
                        stagedReadFailed = true
                        break
                    }
                    if (count == 0) continue
                    output.write(buffer, 0, count)
                    recordPieceProgress(
                        piece,
                        BinLoaderProtocol.ByteRange(range.start + sent, range.start + sent + count - 1L)
                    )
                    sent += count
                }
                output.flush()
                if (sent != expected) stagedReadFailed = true
                check(sent == expected) { "انتهى ملف PKG المؤقت قبل اكتمال الجزء ${piece.index + 1}" }
            }
        } catch (error: Exception) {
            if (stagedReadFailed) recordPieceFailure(piece, error)
            if (!responseStarted) runCatching { respondText(socket, 502, error.message ?: "Staged PKG read failed") }
        }
    }

    private fun recordPieceProgress(
        piece: BinLoaderProtocol.PieceRange,
        range: BinLoaderProtocol.ByteRange
    ) {
        val totalCovered: Long
        synchronized(completed) {
            if (completed[piece.index]) return
            val ranges = completedRanges[piece.index]
            ranges += range
            val merged = mutableListOf<BinLoaderProtocol.ByteRange>()
            for (candidate in ranges.sortedBy { it.start }) {
                val previous = merged.lastOrNull()
                if (previous != null && candidate.start <= previous.endInclusive + 1L) {
                    merged[merged.lastIndex] = BinLoaderProtocol.ByteRange(
                        previous.start,
                        maxOf(previous.endInclusive, candidate.endInclusive)
                    )
                } else {
                    merged += candidate
                }
            }
            ranges.clear()
            ranges.addAll(merged)
            if (BinLoaderProtocol.coversWholeResource(ranges, piece.size)) {
                completed[piece.index] = true
                completedCount.incrementAndGet()
            }
            totalCovered = completedRanges.sumOf { pieceRanges ->
                pieceRanges.sumOf { it.length }
            }
        }

        val now = System.nanoTime()
        val previousCallback = lastProgressCallbackNanos.get()
        if (now - previousCallback >= TimeUnit.MILLISECONDS.toNanos(500) ||
            totalCovered >= totalSize
        ) {
            if (lastProgressCallbackNanos.compareAndSet(previousCallback, now)) {
                onProgress(totalCovered.coerceAtMost(totalSize), totalSize)
            }
        }
        val percent = ((totalCovered * 100L) / totalSize).toInt().coerceIn(0, 100)
        val previous = lastReportedProgress.get()
        if (percent != previous && lastReportedProgress.compareAndSet(previous, percent)) {
            onActivity("تقدم نقل PKG: $percent%")
        }
    }

    private fun recordPieceFailure(piece: BinLoaderProtocol.PieceRange, error: Exception) {
        val failures = attempts.incrementAndGet(piece.index)
        if (failures >= 3) {
            fatalError.compareAndSet(
                null,
                "تعذر تنزيل جزء PKG رقم ${piece.index + 1} بعد ثلاث محاولات: ${error.message ?: "خطأ شبكة"}"
            )
        }
    }

    private fun openRange(start: Long, endInclusive: Long): HttpsURLConnection {
        var lastFailure: Exception? = null
        repeat(3) { attempt ->
            var connection: HttpsURLConnection? = null
            var responseStatus: Int? = null
            try {
                var current = URL(sourceUrl)
                var cookieHeader = cookie
                var refererHeader = referrer
                var redirects = 0
                while (true) {
                    val active = (current.openConnection() as HttpsURLConnection).apply {
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = READ_TIMEOUT_MS
                        instanceFollowRedirects = false
                        requestMethod = "GET"
                        setRequestProperty("Range", "bytes=$start-$endInclusive")
                        setRequestProperty("Accept-Encoding", "identity")
                        if (userAgent.isNotBlank()) setRequestProperty("User-Agent", userAgent)
                        if (refererHeader.isNotBlank()) setRequestProperty("Referer", refererHeader)
                        if (cookieHeader.isNotBlank()) setRequestProperty("Cookie", cookieHeader)
                    }
                    connection = active
                    val status = active.responseCode
                    responseStatus = status
                    if (status in setOf(301, 302, 303, 307, 308)) {
                        val location = active.getHeaderField("Location")
                            ?: throw java.io.IOException("مصدر PKG أعاد تحويلاً دون وجهة")
                        val next = URL(current, location)
                        require(next.protocol.equals("https", true) &&
                            com.marcorx6.library.network.SecureUrlPolicy.isAllowedDownloadUrl(next.toString())
                        ) { "وجهة تحويل مصدر PKG غير آمنة أو غير مسموحة" }
                        if (!current.host.equals(next.host, ignoreCase = true)) {
                            cookieHeader = ""
                            refererHeader = ""
                        }
                        active.disconnect()
                        connection = null
                        redirects += 1
                        check(redirects <= 8) { "تجاوز مصدر PKG الحد الأقصى للتحويلات" }
                        current = next
                        continue
                    }

                    check(com.marcorx6.library.network.SecureUrlPolicy.isAllowedDownloadUrl(active.url.toString())) {
                        "وجهة تحويل مصدر PKG غير آمنة أو غير مسموحة"
                    }
                    val parsed = BinLoaderProtocol.parseContentRange(active.getHeaderField("Content-Range"))
                    val expected = endInclusive - start + 1L
                    val validPartial = status == 206 && parsed != null &&
                        parsed.start == start &&
                        parsed.endInclusive == endInclusive &&
                        parsed.total == totalSize &&
                        (active.contentLengthLong == -1L || active.contentLengthLong == expected)
                    val validWhole = start == 0L && endInclusive == totalSize - 1L &&
                        status == 200 && active.contentLengthLong == totalSize
                    if (validPartial || validWhole) return active

                    val failure = java.io.IOException(
                        "مصدر PKG لم يُرجع نطاق HTTP صحيحاً للجزء (HTTP $status)"
                    )
                    active.disconnect()
                    connection = null
                    if (!BinLoaderProtocol.isRetryableUpstreamStatus(status)) throw failure
                    lastFailure = failure
                    break
                }
            } catch (error: java.io.IOException) {
                connection?.disconnect()
                if (responseStatus != null &&
                    !BinLoaderProtocol.isRetryableUpstreamStatus(responseStatus)
                ) throw error
                lastFailure = error
            } catch (error: Exception) {
                connection?.disconnect()
                throw error
            }
            if (attempt < 2) {
                try {
                    Thread.sleep(400L * (attempt + 1))
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.IOException("تم إيقاف إعادة محاولة مصدر PKG", interrupted)
                }
            }
        }
        throw lastFailure ?: java.io.IOException("تعذر فتح نطاق PKG")
    }

    private fun respondBytes(
        socket: java.net.Socket,
        status: Int,
        contentType: String,
        body: ByteArray,
        headOnly: Boolean
    ) {
        writeHeaders(socket, status, contentType, body.size.toLong())
        if (!headOnly) {
            socket.getOutputStream().apply { write(body); flush() }
        }
    }

    private fun respondText(socket: java.net.Socket, status: Int, message: String) {
        val body = message.toByteArray(Charsets.UTF_8)
        respondBytes(socket, status, "text/plain; charset=utf-8", body, false)
    }

    private fun writeHeaders(
        socket: java.net.Socket,
        status: Int,
        contentType: String,
        length: Long,
        contentRange: String? = null
    ) {
        val reason = when (status) {
            200 -> "OK"
            206 -> "Partial Content"
            404 -> "Not Found"
            416 -> "Range Not Satisfiable"
            else -> "Bad Gateway"
        }
        socket.getOutputStream().apply {
            write(("HTTP/1.1 $status $reason\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: $length\r\n" +
                (contentRange?.let { "Content-Range: $it\r\n" } ?: "") +
                "Accept-Ranges: bytes\r\n" +
                (if (contentType == "application/octet-stream") "Content-Disposition: attachment; filename=\"app.pkg\"\r\n" else "") +
                "Cache-Control: no-transform\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
            flush()
        }
    }

}
