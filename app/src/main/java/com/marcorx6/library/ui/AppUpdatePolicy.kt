package com.marcorx6.library.ui

/** Validates release asset origins and decides whether an update is explicitly mandatory. */
internal object AppUpdatePolicy {
    private val releaseAssetPrefixes = listOf(
        "https://github.com/XPANGWAN/MARCO-RX6-RELEASES/releases/download/",
        // Keep the old source-repository URL during migration for existing metadata.
        "https://github.com/XPANGWAN/Marco-RX6/releases/download/"
    )

    fun isSupportedReleaseAssetUrl(value: String?): Boolean {
        val url = value?.trim().orEmpty()
        return releaseAssetPrefixes.any { url.startsWith(it) }
    }

    fun requiresMandatoryUpdate(
        currentVersionName: String,
        currentVersionCode: Int,
        latestVersionName: String,
        mandatory: Boolean,
        minimumVersionCode: Int?
    ): Boolean {
        if (!mandatory) return false
        val minimumCode = minimumVersionCode?.takeIf { it > 0 }
        return if (minimumCode != null) {
            currentVersionCode < minimumCode
        } else {
            compareVersions(latestVersionName, currentVersionName) > 0
        }
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = left.split('.').map { it.toIntOrNull() ?: 0 }
        val b = right.split('.').map { it.toIntOrNull() ?: 0 }
        for (index in 0 until maxOf(a.size, b.size)) {
            val leftPart = a.getOrElse(index) { 0 }
            val rightPart = b.getOrElse(index) { 0 }
            if (leftPart != rightPart) return leftPart.compareTo(rightPart)
        }
        return 0
    }
}
