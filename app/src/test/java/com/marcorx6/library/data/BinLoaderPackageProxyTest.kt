package com.marcorx6.library.data

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

class BinLoaderPackageProxyTest {
    @Test
    fun manifestContainsExactPackageAndPieceMetadata() {
        val pieces = BinLoaderProtocol.planPieces(2_500L, maxPieceBytes = 1_024L)
        val manifest = JSONObject(
            BinLoaderProtocol.buildManifestJson(
                "192.168.1.8",
                43125,
                2_500L,
                "AABBCC",
                pieces
            )
        )
        assertEquals(2_500L, manifest.getLong("originalFileSize"))
        assertEquals("AABBCC", manifest.getString("packageDigest"))
        assertEquals(3, manifest.getInt("numberOfSplitFiles"))
        val array = manifest.getJSONArray("pieces")
        assertEquals(3, array.length())
        assertEquals(1_024L, array.getJSONObject(0).getLong("fileSize"))
        assertEquals(0L, array.getJSONObject(0).getLong("fileOffset"))
        assertEquals("http://192.168.1.8:43125/pkg/0", array.getJSONObject(0).getString("url"))
        assertEquals(1_024L, array.getJSONObject(1).getLong("fileOffset"))
        assertEquals(452L, array.getJSONObject(2).getLong("fileSize"))
    }

    @Test
    fun localProxyServesManifestAndOutOfOrderPieceRanges() {
        val bytes = ByteArray(1_024) { (it % 251).toByte() }
        val staged = File.createTempFile("binloader-proxy-test-", ".pkg")
        staged.writeBytes(bytes)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val latestProgress = AtomicReference("")
        val proxy = BinLoaderPackageProxy(
            server,
            "https://example.invalid/test.pkg",
            bytes.size.toLong(),
            "TEST-DIGEST",
            "",
            "",
            "",
            stagedFile = staged,
            onActivity = { message -> if (message.contains("%")) latestProgress.set(message) }
        )
        val serverFailure = AtomicReference<Throwable?>(null)
        val serving = Thread {
            try {
                proxy.serveUntilComplete("127.0.0.1", timeoutMinutes = 1)
            } catch (error: Throwable) {
                serverFailure.set(error)
            }
        }
        try {
            serving.start()
            val manifestResponse = request(server.localPort, "GET /json/0.json HTTP/1.1")
            assertEquals(200, statusCode(manifestResponse))
            val manifest = JSONObject(body(manifestResponse).toString(Charsets.UTF_8))
            assertEquals(1, manifest.getInt("numberOfSplitFiles"))
            assertEquals(1_024L, manifest.getJSONArray("pieces").getJSONObject(0).getLong("fileSize"))

            // HEAD must expose the same range metadata without marking bytes complete.
            val headRange = request(
                server.localPort,
                "HEAD /pkg/0 HTTP/1.1",
                "Range: bytes=512-1023"
            )
            assertEquals(206, statusCode(headRange))
            assertEquals("bytes 512-1023/1024", header(headRange, "content-range"))
            assertTrue(body(headRange).isEmpty())

            val invalidRange = request(
                server.localPort,
                "GET /pkg/0 HTTP/1.1",
                "Range: bytes=1024-1200"
            )
            assertEquals(416, statusCode(invalidRange))

            val unknownPiece = request(server.localPort, "GET /pkg/9 HTTP/1.1")
            assertEquals(404, statusCode(unknownPiece))

            val upperHalf = request(
                server.localPort,
                "GET /pkg/0 HTTP/1.1",
                "Range: bytes=512-1023"
            )
            assertEquals(206, statusCode(upperHalf))
            assertEquals("bytes 512-1023/1024", header(upperHalf, "content-range"))
            assertArrayEquals(bytes.copyOfRange(512, 1_024), body(upperHalf))

            val lowerHalf = request(
                server.localPort,
                "GET /pkg/0 HTTP/1.1",
                "Range: bytes=0-511"
            )
            assertEquals(206, statusCode(lowerHalf))
            assertEquals("bytes 0-511/1024", header(lowerHalf, "content-range"))
            assertArrayEquals(bytes.copyOfRange(0, 512), body(lowerHalf))

            serving.join(10_000)
            assertFalse("Proxy did not finish after all ranges were served", serving.isAlive)
            assertTrue("Proxy did not report final transfer progress", latestProgress.get().contains("100%"))
            serverFailure.get()?.let { throw AssertionError("Proxy server failed", it) }
        } finally {
            runCatching { server.close() }
            serving.join(1_000)
            staged.delete()
        }
    }

    private fun request(port: Int, requestLine: String, vararg headers: String): ByteArray =
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            val request = buildString {
                append(requestLine).append("\r\n")
                append("Host: 127.0.0.1\r\n")
                headers.forEach { append(it).append("\r\n") }
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.US_ASCII))
                flush()
            }
            socket.getInputStream().readBytes()
        }

    private fun statusCode(response: ByteArray): Int =
        response.toString(Charsets.US_ASCII).substringBefore("\r\n")
            .split(' ').getOrNull(1)?.toIntOrNull() ?: -1

    private fun header(response: ByteArray, name: String): String? {
        val head = response.toString(Charsets.US_ASCII).substringBefore("\r\n\r\n")
        return head.lineSequence().drop(1).firstOrNull {
            it.substringBefore(':').equals(name, ignoreCase = true)
        }?.substringAfter(':')?.trim()
    }

    private fun body(response: ByteArray): ByteArray {
        val separator = byteArrayOf(13, 10, 13, 10)
        val index = response.indices.firstOrNull { start ->
            start + 3 < response.size &&
                response[start] == separator[0] &&
                response[start + 1] == separator[1] &&
                response[start + 2] == separator[2] &&
                response[start + 3] == separator[3]
        } ?: error("HTTP response has no header terminator")
        return response.copyOfRange(index + 4, response.size)
    }
}
