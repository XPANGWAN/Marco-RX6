package com.marcorx6.library.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import com.marcorx6.library.network.SecureUrlPolicy

/**
 * GoldHEN BinLoader + DirectPackageInstaller protocol.
 *
 * The PS4 payload is injected over TCP/9090. It then connects back to the
 * temporary TCP callback listener, receives the package descriptor, and
 * fetches a local JSON manifest and piece URLs. The phone relays byte ranges
 * from the original HTTPS source so protected links and large split PKGs work.
 */
internal object BinLoaderTransfer {
    private const val BINLOADER_PORT = 9090
    private const val PKG_MAGIC = "\u007fCNT"
    private const val PS3_PKG_MAGIC = "\u007fPKG"
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Marco-DPI-BinLoader").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    private data class PkgInfo(
        val title: String,
        val contentId: String,
        val category: String,
        val size: Long,
        val digest: String
    )

    fun send(
        context: Context,
        sourceUrl: String,
        fileName: String,
        ps4Address: String,
        userAgent: String = "",
        referrer: String = "",
        cookie: String = "",
        sourceResolver: (() -> BinLoaderSource)? = null,
        onStatus: (String) -> Unit = {},
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        onResult: (Result<Long>) -> Unit
    ) {
        executor.execute {
            fun status(message: String) { main.post { onStatus(message) } }
            val result = runCatching {
                status("جارٍ التحقق من ملف PKG وحجمه ورأسه…")
                val extension = fileName.substringAfterLast('.', "").lowercase()
                require(extension == "pkg") {
                    when (extension) {
                        "zip", "rar", "7z" -> "ملفات ZIP/RAR/7Z أرشيفات وليست حزم PS4 مباشرة؛ استخرج ملف PS4 PKG أولاً ثم أرسله"
                        "pkg" -> "ملف PKG غير صالح"
                        else -> "BinLoader يقبل حزم PS4 PKG فقط؛ هذا النوع غير قابل للإرسال"
                    }
                }
                val ps4Ip = validateIpv4(ps4Address)
                // Resolve landing pages and provider redirects exactly like the phone-download path.
                // This is isolated to BinLoader; the normal phone download flow is untouched.
                val resolved = sourceResolver?.invoke()
                val effectiveSourceUrl = resolved?.url ?: sourceUrl
                val effectiveCookie = resolved?.cookie?.takeIf { it.isNotBlank() } ?: cookie
                val effectiveFileName = resolved?.fileName?.takeIf { it.endsWith(".pkg", true) } ?: fileName
                val url = URL(effectiveSourceUrl)
                require(SecureUrlPolicy.isAllowedDownloadUrl(url.toString())) {
                    "مصدر PKG غير آمن؛ يجب استخدام HTTPS عام صالح"
                }

                val pkg = inspectPkg(effectiveSourceUrl, effectiveFileName, userAgent, referrer, effectiveCookie)
                // BinLoader's PS4-side downloader requires reliable byte ranges. If the
                // hosting origin ignores Range, stage this transfer privately in cache and
                // serve exact local ranges; the normal phone download queue is never touched.
                val stagedPackage = if (hasExactRangeSupport(
                    effectiveSourceUrl, pkg.size, userAgent, referrer, effectiveCookie
                )) null else {
                    status("المصدر لا يدعم HTTP Range بدقة؛ جارٍ تجهيز نسخة مؤقتة خاصة بإرسال PS4…")
                    stagePackage(context.cacheDir, effectiveSourceUrl, pkg.size, pkg.digest, pkg.contentId, userAgent, referrer, effectiveCookie)
                }
                try {
                    status("تم التحقق من PKG؛ جارٍ تجهيز اتصال الهاتف وتقسيم الملف…")
                val phoneAddress = localAddressFor(ps4Ip)
                val phoneIp = phoneAddress.hostAddress
                    ?: error("تعذر تحديد عنوان IP الهاتف على الشبكة المحلية")

                ServerSocket().use { callbackServer ->
                    callbackServer.reuseAddress = true
                    callbackServer.soTimeout = 15_000
                    callbackServer.bind(InetSocketAddress(phoneAddress, 0))

                    ServerSocket().use { httpServer ->
                        httpServer.reuseAddress = true
                        httpServer.bind(InetSocketAddress(phoneAddress, 0))

                        val proxy = BinLoaderPackageProxy(
                            httpServer,
                            effectiveSourceUrl,
                            pkg.size,
                            pkg.digest,
                            userAgent,
                            referrer,
                            effectiveCookie,
                            stagedFile = stagedPackage,
                            onActivity = { message -> status(message) },
                            onProgress = onProgress
                        )
                        val manifestUrl = proxy.manifestUrl(phoneIp)
                        val payload = loadAndPatchPayload(
                            context,
                            phoneAddress.address,
                            callbackServer.localPort
                        )

                        status("جارٍ الاتصال بجهاز PS4 على المنفذ 9090…")
                        Socket().use { ps4 ->
                            try {
                                ps4.connect(InetSocketAddress(ps4Ip, BINLOADER_PORT), 8_000)
                            } catch (_: java.net.SocketTimeoutException) {
                                error("انتهت مهلة الاتصال؛ تأكد من عنوان PS4 ومن تفعيل BinLoader على TCP/9090")
                            } catch (_: java.net.ConnectException) {
                                error("رفض PS4 الاتصال على المنفذ 9090؛ افتح GoldHEN وفعّل BinLoader")
                            }
                            ps4.soTimeout = 8_000
                            ps4.tcpNoDelay = true
                            ps4.getOutputStream().apply {
                                write(payload)
                                flush()
                            }
                        }

                        status("تم إرسال payload؛ بانتظار اتصال PS4 بالهاتف…")
                        val callbackClient = try {
                            callbackServer.accept()
                        } catch (_: java.net.SocketTimeoutException) {
                            error("لم يصل اتصال callback من PS4 خلال 15 ثانية؛ تحقق من GoldHEN وBinLoader والمنفذ 9090 واتصال الجهازين بالشبكة نفسها")
                        }
                        callbackClient.use { client ->
                            // Keep the DPI callback channel open for the lifetime
                            // of the manifest and package transfer session.
                            client.soTimeout = 10_000
                            val descriptor = buildPackageDescriptor(
                                manifestUrl,
                                pkg.title,
                                pkg.contentId,
                                "PS4${pkg.category.uppercase()}",
                                pkg.size
                            )
                            client.getOutputStream().apply {
                                write(descriptor)
                                flush()
                            }

                            // Keep the local proxy and callback channel alive until
                            // every PKG piece has been completely streamed to PS4.
                            status("تم تسليم بيانات الاتصال؛ ينتظر التطبيق تنزيل PS4 لجميع أجزاء PKG عبر الهاتف…")
                            proxy.serveUntilComplete(phoneIp)

                            // The bundled DirectPackageInstaller payload loops after starting
                            // a BGFT task and opens a fresh callback connection for the next
                            // package. Send its documented zero command so the one-shot mobile
                            // session exits cleanly instead of leaving the PS4 payload blocked
                            // (or producing a delayed GET INFO ERROR notification).
                            callbackServer.soTimeout = 10_000
                            runCatching { callbackServer.accept() }.getOrNull()?.use { exitClient ->
                                exitClient.soTimeout = 5_000
                                exitClient.getOutputStream().apply {
                                    write(byteArrayOf(0, 0, 0, 0))
                                    flush()
                                }
                            }
                            status("اكتمل إرسال بيانات PKG؛ تم إنهاء جلسة BinLoader بشكل سليم. تحقق من إشعارات التنزيل على PS4.")
                        }
                    }
                }
                    pkg.size
                } finally {
                    stagedPackage?.delete()
                }
            }
            main.post { onResult(result) }
        }
    }

    private fun validateIpv4(value: String): InetAddress {
        val host = value.trim()
        require(host.matches(Regex("""(?:\d{1,3}\.){3}\d{1,3}"""))) {
            "أدخل عنوان IPv4 صحيحاً لجهاز PS4"
        }
        val parts = host.split('.').map { it.toIntOrNull() ?: -1 }
        require(parts.all { it in 0..255 } && parts[0] in 1..223 && parts[0] != 127) {
            "عنوان IP غير صالح"
        }
        return InetAddress.getByName(host)
    }

    private fun localAddressFor(ps4: InetAddress): InetAddress =
        DatagramSocket().use { routeProbe ->
            routeProbe.connect(InetSocketAddress(ps4, BINLOADER_PORT))
            val local = routeProbe.localAddress
            require(!local.isAnyLocalAddress && local.address.size == 4) {
                "الهاتف ليس متصلاً بشبكة IPv4 يمكنها الوصول إلى PS4"
            }
            local
        }

    private fun loadAndPatchPayload(
        context: Context,
        phoneIp: ByteArray,
        callbackPort: Int
    ): ByteArray {
        require(phoneIp.size == 4 && callbackPort in 1..65535) {
            "عنوان callback غير صالح"
        }
        val encoded = context.assets.open("ps4/dpi-payload.b64").bufferedReader().use { it.readText() }
        val payload = Base64.getMimeDecoder().decode(encoded)
        val marker = ByteArray(6) { 0xB4.toByte() }
        val offset = payload.indexOf(marker)
        require(offset >= 0 && payload.indexOf(marker, offset + 1) < 0) {
            "تعذر التحقق من موضع عنوان callback داخل DPI payload"
        }
        System.arraycopy(phoneIp, 0, payload, offset, 4)
        // The payload expects the callback port in network byte order.
        payload[offset + 4] = ((callbackPort ushr 8) and 0xff).toByte()
        payload[offset + 5] = (callbackPort and 0xff).toByte()
        return payload
    }

    private fun inspectPkg(
        sourceUrl: String,
        fileName: String,
        userAgent: String,
        referrer: String,
        cookie: String
    ): PkgInfo {
        val header = fetchRange(sourceUrl, 0, 4095, userAgent, referrer, cookie)
        require(header.size >= 0x1000) {
            "مصدر PKG لا يدعم قراءة أجزاء الملف (HTTP Range)"
        }
        val packageMagic = String(header, 0, 4, Charsets.US_ASCII)
        require(packageMagic != PS3_PKG_MAGIC) {
            "هذه حزمة PS3 PKG وليست PS4؛ تم رفضها ولن تُرسل عبر BinLoader"
        }
        require(packageMagic == PKG_MAGIC) {
            "محتوى الملف ليس حزمة PS4 PKG صالحة؛ لن يتم إرسال ملفات PS3 أو الأرشيفات أو الملفات الأخرى"
        }

        // The PKG header is the authoritative source for the package's exact byte size.
        // Some hosting providers return a transformed/partial Content-Length for HEAD or
        // ignore the initial Range request; treating that value as the PKG size rejects
        // otherwise valid packages before BinLoader can start.
        // 0x20 is body_offset, NOT the total package size. The authoritative
        // pkg_size field is the big-endian uint64 at header offset 0x430.
        val declaredSize = BinLoaderProtocol.readPackageSize(header)
            ?: error("حجم PKG داخل الرأس غير صالح أو أن الرأس غير مكتمل")

        val contentId = BinLoaderProtocol.readContentId(header)
            ?: error("قيمة Content ID داخل PKG غير صالحة أو لا تطابق حقل PS4 ذي 36 حرفاً")

        // Do not reject large PKGs here. The caller decides whether the source
        // supports exact ranges or must be staged locally before the proxy starts.
        // Keeping this check out of inspection also allows packages above 2 GB.
        val size = declaredSize

        val headerType = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN).getInt(0x74)
        var category = when (headerType) {
            0x1A -> "gd"
            0x1B -> "ac"
            0x1C -> "al"
            0x1E -> "dp"
            else -> "gd"
        }
        var title = fileName.substringBeforeLast('.').ifBlank { "PS4 Package" }

        // Read the unencrypted PARAM.SFO entry when the source exposes it.
        runCatching {
            val entryCount = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN).getInt(0x10)
            val tableOffset = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN).getInt(0x18)
            require(entryCount in 1..4096 && tableOffset >= 0)
            val table = fetchRange(sourceUrl, tableOffset.toLong(), tableOffset.toLong() + entryCount * 32L - 1L, userAgent, referrer, cookie)
            for (index in 0 until entryCount) {
                val entry = ByteBuffer.wrap(table, index * 32, 32).order(ByteOrder.BIG_ENDIAN)
                if (entry.int != 0x1000) continue
                entry.int // name table offset
                val flags1 = entry.int
                entry.int // flags2
                val dataOffset = entry.int.toLong() and 0xffffffffL
                val dataSize = entry.int.toLong() and 0xffffffffL
                if ((flags1 and Int.MIN_VALUE) != 0 || dataSize !in 1..1_048_576) return@runCatching
                val sfo = fetchRange(sourceUrl, dataOffset, dataOffset + dataSize - 1L, userAgent, referrer, cookie)
                val values = parseSfo(sfo)
                title = values["TITLE"]?.takeIf { it.isNotBlank() } ?: title
                category = values["CATEGORY"]?.takeIf { it.isNotBlank() } ?: category
                return@runCatching
            }
        }

        val digest = BinLoaderProtocol.readPackageDigestField(header)
            ?: error("بصمة رأس PKG غير صحيحة: SHA-256 عند الإزاحة 0xFE0 لا يطابق الرأس")
        return PkgInfo(title, contentId, category, size, digest)
    }

    private fun contentRangeTotal(url: String, userAgent: String, referrer: String, cookie: String): Long? = runCatching {
        val connection = openSourceConnection(url, "GET", "bytes=0-0", userAgent, referrer, cookie)
        try {
            val status = connection.responseCode
            require(SecureUrlPolicy.isAllowedDownloadUrl(connection.url.toString())) {
                "وجهة تحويل مصدر PKG غير آمنة أو غير مسموحة"
            }
            when (status) {
                206 -> BinLoaderProtocol.parseContentRange(connection.getHeaderField("Content-Range"))
                    ?.takeIf { it.start == 0L && it.endInclusive == 0L && connection.contentLengthLong == 1L }
                    ?.total
                200 -> connection.contentLengthLong.takeIf { it > 0L }
                else -> null
            }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun hasExactRangeSupport(
        url: String,
        totalSize: Long,
        userAgent: String,
        referrer: String,
        cookie: String
    ): Boolean {
        if (totalSize < 2L) return false
        fun exactByte(position: Long): Boolean = runCatching {
            val connection = openSourceConnection(
                url, "GET", "bytes=$position-$position", userAgent, referrer, cookie
            ).apply {
                connectTimeout = 12_000
                readTimeout = 12_000
            }
            try {
                SecureUrlPolicy.isAllowedDownloadUrl(connection.url.toString()) &&
                    BinLoaderProtocol.isExactRange(
                        connection.responseCode,
                        connection.getHeaderField("Content-Range"),
                        connection.contentLengthLong,
                        position,
                        position,
                        totalSize
                    )
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
        // Probe the beginning, middle, and end. Some CDNs honor the first
        // and last byte but normalize or cache interior ranges incorrectly;
        // that failure otherwise appears only after the PS4 has started downloading.
        val middle = totalSize / 2L
        return exactByte(0L) && exactByte(middle) && exactByte(totalSize - 1L)
    }

    private fun stagePackage(
        cacheDir: java.io.File,
        url: String,
        expectedSize: Long,
        expectedDigest: String,
        expectedContentId: String,
        userAgent: String,
        referrer: String,
        cookie: String
    ): java.io.File {
        require(expectedSize > 0L) { "حجم PKG غير صالح للتجهيز المؤقت" }
        require(cacheDir.usableSpace >= expectedSize + 64L * 1024L * 1024L) {
            "المساحة الحرة في الهاتف غير كافية لتجهيز PKG مؤقتاً؛ وفّر مساحة لا تقل عن حجم الملف"
        }
        val staged = java.io.File.createTempFile("marco-binloader-", ".pkg", cacheDir)
        try {
            val connection = openSourceConnection(url, "GET", null, userAgent, referrer, cookie)
            try {
                require(connection.responseCode in 200..299) {
                    "تعذر تنزيل نسخة PKG المؤقتة (HTTP ${connection.responseCode})"
                }
                require(SecureUrlPolicy.isAllowedDownloadUrl(connection.url.toString())) {
                    "وجهة PKG المؤقتة غير آمنة"
                }
                // Content-Length is advisory: some CDN/proxy responses expose
                // a stale or transformed header even when the streamed entity is valid.
                // Verify the actual byte count at EOF against the PKG header instead.
                var written = 0L
                connection.inputStream.use { input ->
                    staged.outputStream().buffered(256 * 1024).use { output ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            written += count
                            require(written <= expectedSize) { "المصدر أرسل بيانات أكثر من حجم PKG المعلن" }
                            output.write(buffer, 0, count)
                        }
                    }
                }
                require(written == expectedSize && staged.length() == expectedSize) {
                    "اكتمل تجهيز PKG بحجم غير مطابق: $written/$expectedSize"
                }
                java.io.RandomAccessFile(staged, "r").use { file ->
                    val header = ByteArray(0x1000)
                    file.readFully(header)
                    require(String(header, 0, 4, Charsets.US_ASCII) == PKG_MAGIC) {
                        "النسخة المؤقتة ليست PKG صالحة"
                    }
                    require(BinLoaderProtocol.readPackageSize(header) == expectedSize) {
                        "حجم PKG الحقيقي عند الإزاحة 0x430 لا يطابق النسخة المؤقتة"
                    }
                    val stagedContentId = BinLoaderProtocol.readContentId(header)
                        ?: error("Content ID في النسخة المؤقتة غير صالح")
                    require(stagedContentId == expectedContentId) {
                        "Content ID في النسخة المؤقتة لا يطابق الحزمة التي تم فحصها"
                    }
                    val stagedDigest = BinLoaderProtocol.readPackageDigestField(header)
                        ?: error("بصمة رأس النسخة المؤقتة غير صحيحة")
                    require(stagedDigest.equals(expectedDigest, ignoreCase = true)) {
                        "بصمة PKG في النسخة المؤقتة لا تطابق الرأس الذي تم فحصه"
                    }
                }
            } finally {
                connection.disconnect()
            }
            return staged
        } catch (error: Exception) {
            staged.delete()
            throw error
        }
    }

    private fun headLength(url: String, userAgent: String, referrer: String, cookie: String): Long {
        val connection = openSourceConnection(url, "HEAD", null, userAgent, referrer, cookie)
        return try {
            require(connection.responseCode in 200..299) { "تعذر التحقق من مصدر PKG" }
            require(SecureUrlPolicy.isAllowedDownloadUrl(connection.url.toString())) {
                "وجهة تحويل مصدر PKG غير آمنة أو غير مسموحة"
            }
            connection.contentLengthLong
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchRange(
        url: String,
        start: Long,
        end: Long,
        userAgent: String,
        referrer: String,
        cookie: String
    ): ByteArray {
        require(start >= 0 && end >= start && end - start <= 1_048_575L)
        val connection = openSourceConnection(
            url, "GET", "bytes=$start-$end", userAgent, referrer, cookie
        )
        return try {
            val status = connection.responseCode
            require(SecureUrlPolicy.isAllowedDownloadUrl(connection.url.toString())) {
                "وجهة تحويل مصدر PKG غير آمنة أو غير مسموحة"
            }
            val range = BinLoaderProtocol.parseContentRange(connection.getHeaderField("Content-Range"))
            val accepted = BinLoaderProtocol.isAcceptableHeaderResponse(
                status, connection.getHeaderField("Content-Range"),
                connection.contentLengthLong, start, end
            )
            require(accepted) {
                if (status == 200) {
                    "خادم PKG تجاهل طلب HTTP Range؛ يمكن قراءة البداية فقط، ولا يمكن قراءة بيانات الحزمة من منتصف الملف"
                } else {
                    "تعذر قراءة رأس PKG من المصدر (HTTP $status)"
                }
            }
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                val expected = end - start + 1L
                while (output.size().toLong() < expected) {
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), expected - output.size()).toInt())
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                require(output.size().toLong() == expected) {
                    "استجابة مصدر PKG أقصر من بيانات الرأس المطلوبة"
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openSourceConnection(
        rawUrl: String,
        method: String,
        range: String?,
        userAgent: String,
        referrer: String,
        cookie: String
    ): HttpsURLConnection {
        var current = URL(rawUrl)
        require(current.protocol.equals("https", true)) { "مصدر PKG يجب أن يستخدم HTTPS" }
        var cookieHeader = cookie
        var refererHeader = referrer
        repeat(8) {
            val connection = (current.openConnection() as HttpsURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                requestMethod = method
                if (range != null) setRequestProperty("Range", range)
                applySourceHeaders(this, userAgent, refererHeader, cookieHeader)
            }
            val status = connection.responseCode
            if (status in setOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")
                    ?: run { connection.disconnect(); error("مصدر PKG أعاد تحويلاً دون وجهة") }
                val next = URL(current, location)
                require(next.protocol.equals("https", true) &&
                    SecureUrlPolicy.isAllowedDownloadUrl(next.toString())) {
                    "وجهة تحويل مصدر PKG غير آمنة أو غير مسموحة"
                }
                if (!current.host.equals(next.host, ignoreCase = true)) {
                    // Browser cookies and referrers must not cross origin boundaries.
                    cookieHeader = ""
                    refererHeader = ""
                }
                connection.disconnect()
                current = next
            } else {
                return connection
            }
        }
        error("تجاوز مصدر PKG الحد الأقصى للتحويلات")
    }

    private fun applySourceHeaders(
        connection: HttpsURLConnection,
        userAgent: String,
        referrer: String,
        cookie: String
    ) {
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (userAgent.isNotBlank()) connection.setRequestProperty("User-Agent", userAgent)
        if (referrer.isNotBlank()) connection.setRequestProperty("Referer", referrer)
        if (cookie.isNotBlank()) connection.setRequestProperty("Cookie", cookie)
    }

    private fun parseSfo(data: ByteArray): Map<String, String> {
        require(data.size >= 0x14 && data[0] == 0.toByte() &&
            data[1] == 0x50.toByte() && data[2] == 0x53.toByte() && data[3] == 0x46.toByte())
        fun u16(offset: Int) = ByteBuffer.wrap(data, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff
        fun i32(offset: Int) = ByteBuffer.wrap(data, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val keyTable = i32(8)
        val dataTable = i32(12)
        val count = i32(16)
        require(count in 1..2048 && keyTable in 0 until data.size && dataTable in 0 until data.size)
        val result = mutableMapOf<String, String>()
        repeat(count) { index ->
            val entry = 0x14 + index * 0x10
            if (entry + 0x10 > data.size) return@repeat
            val keyOffset = u16(entry)
            val format = u16(entry + 2)
            val length = i32(entry + 4)
            val dataOffset = i32(entry + 12)
            val keyStart = keyTable + keyOffset
            val valueStart = dataTable + dataOffset
            if (keyStart !in data.indices || length !in 1..65536 ||
                valueStart < 0 || valueStart.toLong() + length.toLong() > data.size.toLong()) return@repeat
            val keyEnd = (keyStart until data.size).firstOrNull { data[it] == 0.toByte() } ?: return@repeat
            val key = String(data, keyStart, keyEnd - keyStart, Charsets.US_ASCII)
            if (format == 0x204 || format == 0x4) {
                val value = String(data, valueStart, length, Charsets.UTF_8)
                    .trim('\u0000', ' ', '\r', '\n')
                if (key == "TITLE" || key == "CATEGORY") result[key] = value
            }
        }
        return result
    }

    private fun buildPackageDescriptor(
        manifestUrl: String,
        title: String,
        contentId: String,
        pkgType: String,
        packageSize: Long
    ): ByteArray {
        val output = ByteArrayOutputStream()
        fun intLE(value: Int) {
            output.write(value and 0xff)
            output.write((value ushr 8) and 0xff)
            output.write((value ushr 16) and 0xff)
            output.write((value ushr 24) and 0xff)
        }
        fun longLE(value: Long) {
            repeat(8) { index -> output.write(((value ushr (index * 8)) and 0xff).toInt()) }
        }
        fun field(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            intLE(bytes.size)
            output.write(bytes)
        }
        intLE(1) // New package descriptor
        field(manifestUrl)
        field(title)
        field(contentId)
        field(pkgType)
        longLE(packageSize)
        intLE(0) // No icon data
        return output.toByteArray()
    }

    private fun ByteArray.indexOf(needle: ByteArray, fromIndex: Int = 0): Int {
        if (needle.isEmpty()) return fromIndex.coerceAtMost(size)
        for (start in fromIndex.coerceAtLeast(0)..(size - needle.size)) {
            var match = true
            for (offset in needle.indices) {
                if (this[start + offset] != needle[offset]) {
                    match = false
                    break
                }
            }
            if (match) return start
        }
        return -1
    }
}
