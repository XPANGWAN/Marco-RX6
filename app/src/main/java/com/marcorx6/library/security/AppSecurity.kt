package com.marcorx6.library.security

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import com.marcorx6.library.AppDiagnostics
import com.marcorx6.library.BuildConfig
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.io.InputStream
import java.util.zip.ZipFile
import java.security.MessageDigest

/** Runtime risk assessment; root/emulator signals are diagnostic only. */
internal object AppSecurity {
    private val DEX_ENTRY_PATTERN = Regex("^classes(?:[0-9]+)?\\.dex$")
    @Volatile private var initialized = false
    @Volatile private var trustedSignature = false
    @Volatile private var instrumentationDetected = false
    @Volatile private var payloadIntegrityValid = false

    fun initialize(context: Context) {
        val expected = NativeSecurityConfig.expectedSigningCertSha256()?.filterNot { it == ':' || it.isWhitespace() }?.lowercase().orEmpty()
        val actual = signingCertificateDigests(context)
        payloadIntegrityValid = BuildConfig.DEBUG || verifyInstalledPayload(context)
        trustedSignature = expected.length == 64 && actual.any { it.equals(expected, true) } && payloadIntegrityValid
        val signals = collectEnvironmentSignals()
        instrumentationDetected = signals.any { it == "debugger" || it == "frida" || it == "xposed" }
        initialized = true
        AppDiagnostics.log(if (trustedSignature && !instrumentationDetected) "INFO" else "WARN", "AppSecurity",
            "Startup assessment signatureValid=$trustedSignature payloadIntegrityValid=$payloadIntegrityValid instrumentationDetected=$instrumentationDetected signals=${signals.joinToString(",").ifBlank { "none" }}")
    }

    /** Strong tampering signals restrict sensitive operations; never block rooted/emulated devices. */
    fun requireTrustedForSensitiveNetwork() {
        if (BuildConfig.DEBUG) return
        if (!initialized || !trustedSignature || instrumentationDetected) {
            AppDiagnostics.log("WARN", "AppSecurity", "Sensitive network action denied")
            throw SecurityException("تعذر تنفيذ العملية بسبب فشل التحقق الأمني للتطبيق")
        }
    }

    @Suppress("DEPRECATION")
    private fun signingCertificateDigests(context: Context): Set<String> {
        val info: PackageInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            else context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        } catch (_: Exception) { return emptySet() }
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners?.toList().orEmpty() else info.signatures?.toList().orEmpty()
        return signatures.mapNotNull { signature -> runCatching {
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        }.getOrNull() }.toSet()
    }


    /** Verify DEX and non-security native libraries against hashes embedded in the native library. */
    private fun verifyInstalledPayload(context: Context): Boolean = runCatching {
        val appInfo = context.applicationInfo
        val apkPaths = buildList {
            add(appInfo.sourceDir)
            appInfo.splitSourceDirs?.forEach { add(it) }
        }.distinct()
        var verifiedDexCount = 0
        for (apkPath in apkPaths) {
            ZipFile(apkPath).use { archive ->
                val entries = archive.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val isDex = DEX_ENTRY_PATTERN.matches(entry.name)
                    val isNativeLibrary = entry.name.startsWith("lib/") && entry.name.endsWith(".so") &&
                        !entry.name.endsWith("/libmarco_security.so")
                    if (!isDex && !isNativeLibrary) continue
                    val digest = archive.getInputStream(entry).use(::sha256)
                    if (!NativeSecurityConfig.verifyPayloadDigest(entry.name, digest)) return false
                    if (isDex) verifiedDexCount++
                }
            }
        }
        verifiedDexCount > 0
    }.getOrDefault(false)

    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }
    private fun collectEnvironmentSignals(): List<String> = buildList {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) add("debugger")
        val rootPaths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/app/Superuser.apk", "/data/adb/magisk", "/data/adb/modules", "/sbin/.magisk")
        if (Build.TAGS?.contains("test-keys", true) == true || rootPaths.any { File(it).exists() }) add("root-indicator")
        val emulator = Build.FINGERPRINT.startsWith("generic", true) || Build.FINGERPRINT.contains("emulator", true) ||
            Build.MODEL.contains("Emulator", true) || Build.MODEL.contains("Android SDK built for", true) ||
            Build.HARDWARE.contains("goldfish", true) || Build.HARDWARE.contains("ranchu", true) || Build.PRODUCT.contains("sdk", true)
        if (emulator) add("emulator-indicator")
        val xposed = runCatching { Class.forName("de.robv.android.xposed.XposedBridge", false, javaClass.classLoader) }.isSuccess || File("/system/framework/XposedBridge.jar").exists()
        if (xposed) add("xposed")
        val fridaFiles = listOf("/data/local/tmp/frida-server", "/data/local/tmp/re.frida.server", "/data/local/tmp/frida")
        val fridaPortOpen = runCatching { Socket().use { socket -> socket.connect(InetSocketAddress("127.0.0.1", 27042), 150); true } }.getOrDefault(false)
        if (fridaFiles.any { File(it).exists() } || fridaPortOpen) add("frida")
    }
}