package com.marcorx6.library.data

import android.os.Handler
import android.os.Looper
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

/**
 * Sends a compatible GoldHEN payload (.bin) to the PS4 BinLoader TCP listener.
 * The payload is streamed directly from HTTPS to TCP; it is never stored on disk.
 */
internal object BinLoaderTransfer {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Marco-BinLoader").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    fun send(
        sourceUrl: String,
        fileName: String,
        ps4Address: String,
        onResult: (Result<Long>) -> Unit
    ) {
        val host = ps4Address.trim()
        executor.execute {
            val result = runCatching {
                require(fileName.substringAfterLast('.', "").equals("bin", true)) {
                    "BinLoader يقبل ملفات Payload بصيغة .bin فقط"
                }
                require(host.matches(Regex("""(?:\d{1,3}\.){3}\d{1,3}"""))) {
                    "أدخل عنوان IPv4 صحيحاً لجهاز PS4"
                }
                val octets = host.split('.').map { it.toIntOrNull() ?: -1 }
                require(octets.all { it in 0..255 } && octets[0] !in setOf(0, 127, 224, 255)) {
                    "عنوان IP غير صالح"
                }
                val url = URL(sourceUrl)
                require(url.protocol.equals("https", true)) { "مصدر Payload يجب أن يستخدم HTTPS" }
                val connection = (url.openConnection() as HttpsURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                }
                try {
                    val status = connection.responseCode
                    require(status in 200..299) { "فشل تنزيل Payload: HTTP $status" }
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(host, 9090), 8_000)
                        socket.soTimeout = 30_000
                        val output = BufferedOutputStream(socket.getOutputStream())
                        val input = BufferedInputStream(connection.inputStream)
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            total += count
                        }
                        output.flush()
                        require(total > 0L) { "ملف Payload فارغ" }
                        total
                    }
                } finally {
                    connection.disconnect()
                }
            }
            main.post { onResult(result) }
        }
    }
}
