package com.marcorx6.library.security

/** JNI boundary for build-specific security material and obfuscated public endpoints. */
internal object NativeSecurityConfig {
    private val libraryLoaded: Boolean = runCatching { System.loadLibrary("marco_security"); true }.getOrDefault(false)
    private external fun nativeExpectedSigningCertSha256(): String
    private external fun nativeUpdateApiUrl(): String
    private external fun nativeOfficialDownloadPage(): String
    private external fun nativeOfficialDownloadPrefix(): String
    private external fun nativeVerifyPayloadDigest(entryName: String, digest: String): Boolean
    fun expectedSigningCertSha256(): String? = invoke { nativeExpectedSigningCertSha256() }
    fun updateApiUrl(): String? = invoke { nativeUpdateApiUrl() }
    fun officialDownloadPage(): String? = invoke { nativeOfficialDownloadPage() }
    fun officialDownloadPrefix(): String? = invoke { nativeOfficialDownloadPrefix() }
    fun verifyPayloadDigest(entryName: String, digest: String): Boolean =
        libraryLoaded && runCatching { nativeVerifyPayloadDigest(entryName, digest) }.getOrDefault(false)
    private inline fun invoke(block: () -> String): String? {
        if (!libraryLoaded) return null
        return runCatching { block().takeIf { it.isNotBlank() } }.getOrNull()
    }
}