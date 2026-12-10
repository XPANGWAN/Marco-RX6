package com.marcorx6.library.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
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
import org.json.JSONArray
import org.json.JSONObject

/**
 * GoldHEN BinLoader + DirectPackageInstaller protocol.
 *
 * The PS4 payload is injected over TCP/9090. It then connects back to the
 * temporary TCP callback listener, receives the package descriptor, and
 * fetches a local JSON manifest. The PKG itself is downloaded by the PS4
 * from its original HTTPS URL (it is not uploaded from the phone).
 */
internal object BinLoaderTransfer {
    private const val BINLOADER_PORT = 9090
    private const val PKG_MAGIC = "\u007fCNT"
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
        onResult: (Result<Long>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                require(fileName.substringAfterLast('.', "").equals("pkg", true)) {
                    "BinLoader يقبل ملفات PS4 بصيغة .pkg فقط"
                }
                val ps4Ip = validateIpv4(ps4Address)
                val url = URL(sourceUrl)
                require(url.protocol.equals("https", true)) {
                    "مصدر PKG يجب أن يستخدم HTTPS"
                }

                val pkg = inspectPkg(sourceUrl, fileName)
                val phoneAddress = localAddressFor(ps4Ip)
                val phoneIp = phoneAddress.hostAddress
                    ?: error("تعذر تحديد عنوان IP الهاتف على الشبكة المحلية")

                ServerSocket().use { callbackServer ->
                    callbackServer.reuseAddress = true
                    callbackServer.soTimeout = 15_000
                    callbackServer.bind(InetSocketAddress(phoneAddress, 0))

                    ServerSocket().use { httpServer ->
                        httpServer.reuseAddress = true
                        httpServer.soTimeout = 35_000
                        httpServer.bind(InetSocketAddress(phoneAddress, 0))

                        val manifestUrl = "http://$phoneIp:${httpServer.localPort}/json/0.json"
                        val manifest = buildManifest(sourceUrl, pkg)

                        val payload = loadAndPatchPayload(
                            context,
                            phoneAddress.address,
                            callbackServer.localPort
                        )

                        Socket().use { ps4 ->
                            ps4.connect(InetSocketAddress(ps4Ip, BINLOADER_PORT), 8_000)
                            ps4.soTimeout = 8_000
                            ps4.tcpNoDelay = true
                            ps4.getOutputStream().apply {
                                write(payload)
                                flush()
                            }
                        }

                        // Keep the payload callback socket open until it has fetched
                        // the manifest, matching DPI's persistent service connection.
                        callbackServer.accept().use { client ->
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

                            // The payload requests this manifest after receiving the
                            // package descriptor. Only report success after that request.
                            httpServer.accept().use { request ->
                                request.soTimeout = 8_000
                                val reader = BufferedReader(InputStreamReader(request.getInputStream(), Charsets.US_ASCII))
                                val requestLine = reader.readLine().orEmpty()
                                while (true) {
                                    val header = reader.readLine() ?: break
                                    if (header.isEmpty()) break
                                }
                                require(requestLine.startsWith("GET /json/0.json ")) {
                                    "وصل اتصال من PS4 لكن طلب ملف تعريف PKG غير متوقع"
                                }
                                val body = manifest.toByteArray(Charsets.UTF_8)
                                val response = request.getOutputStream()
                                response.write(
                                    ("HTTP/1.1 200 OK\r\n" +
                                        "Content-Type: application/json; charset=utf-8\r\n" +
                                        "Content-Length: ${body.size}\r\n" +
                                        "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                                )
                                response.write(body)
                                response.flush()
                            }
                        }
                    }
                }
                pkg.size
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
        require(parts.all { it in 0..255 } && parts[0] !in setOf(0, 127, 224, 255)) {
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

    private fun inspectPkg(sourceUrl: String, fileName: String): PkgInfo {
        val header = fetchRange(sourceUrl, 0, 4095)
        require(header.size >= 0x1000) {
            "مصدر PKG لا يدعم قراءة أجزاء الملف (HTTP Range)"
        }
        require(String(header, 0, 4, Charsets.US_ASCII) == PKG_MAGIC) {
            "الملف ليس حزمة PS4 PKG صالحة"
        }

        val sizeFromRange = contentRangeTotal(sourceUrl)
        val size = sizeFromRange ?: headLength(sourceUrl)
        require(size > 0L) { "تعذر معرفة حجم ملف PKG من المصدر" }

        val contentId = String(header, 0x40, 48, Charsets.US_ASCII)
            .trim('\u0000', ' ', '\r', '\n')
        require(contentId.isNotBlank()) { "لم يتم العثور على Content ID داخل PKG" }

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
            val table = fetchRange(sourceUrl, tableOffset.toLong(), tableOffset.toLong() + entryCount * 32L - 1L)
            for (index in 0 until entryCount) {
                val entry = ByteBuffer.wrap(table, index * 32, 32).order(ByteOrder.BIG_ENDIAN)
                if (entry.int != 0x1000) continue
                entry.int // name table offset
                val flags1 = entry.int
                entry.int // flags2
                val dataOffset = entry.int.toLong() and 0xffffffffL
                val dataSize = entry.int.toLong() and 0xffffffffL
                if ((flags1 and Int.MIN_VALUE) != 0 || dataSize !in 1..1_048_576) return@runCatching
                val sfo = fetchRange(sourceUrl, dataOffset, dataOffset + dataSize - 1L)
                val values = parseSfo(sfo)
                title = values["TITLE"]?.takeIf { it.isNotBlank() } ?: title
                category = values["CATEGORY"]?.takeIf { it.isNotBlank() } ?: category
                return@runCatching
            }
        }

        val digestBytes = header.copyOfRange(0xFE0, 0x1000)
        val digest = digestBytes.joinToString("") { "%02X".format(it) }
        return PkgInfo(title, contentId, category, size, digest)
    }

    private fun contentRangeTotal(url: String): Long? = runCatching {
        val connection = (URL(url).openConnection() as HttpsURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=0-0")
        }
        try {
            when (connection.responseCode) {
                206 -> connection.getHeaderField("Content-Range")
                    ?.substringAfterLast('/')
                    ?.toLongOrNull()
                200 -> connection.contentLengthLong.takeIf { it > 0L }
                else -> null
            }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun headLength(url: String): Long {
        val connection = (URL(url).openConnection() as HttpsURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            requestMethod = "HEAD"
        }
        return try {
            require(connection.responseCode in 200..299) { "تعذر التحقق من مصدر PKG" }
            connection.contentLengthLong
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchRange(url: String, start: Long, end: Long): ByteArray {
        require(start >= 0 && end >= start && end - start <= 1_048_575L)
        val connection = (URL(url).openConnection() as HttpsURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=$start-$end")
        }
        return try {
            val status = connection.responseCode
            require(status == 206 || (status == 200 && start == 0L)) {
                if (status == 200) {
                    "خادم PKG تجاهل طلب HTTP Range؛ لا يمكن قراءة بيانات الحزمة من منتصف الملف"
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
                valueStart < 0 || valueStart + length > data.size) return@repeat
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

    private fun buildManifest(sourceUrl: String, pkg: PkgInfo): String {
        val piece = JSONObject()
            .put("fileSize", pkg.size)
            .put("fileOffset", 0)
            .put("url", sourceUrl)
            .put("hashValue", "0000000000000000000000000000000000000000")
        return JSONObject()
            .put("originalFileSize", pkg.size)
            .put("packageDigest", pkg.digest)
            .put("numberOfSplitFiles", 1)
            .put("pieces", JSONArray().put(piece))
            .toString()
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
