package com.marcorx6.library.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdatePolicyTest {
    @Test fun optionalNewReleaseDoesNotBlockAnOlderApp() {
        assertFalse(
            AppUpdatePolicy.requiresMandatoryUpdate(
                currentVersionName = "8.90",
                currentVersionCode = 107,
                latestVersionName = "9.00",
                mandatory = false,
                minimumVersionCode = null
            )
        )
    }

    @Test fun mandatoryReleaseBlocksOnlyVersionsBelowItsMinimumCode() {
        assertTrue(
            AppUpdatePolicy.requiresMandatoryUpdate(
                currentVersionName = "8.90",
                currentVersionCode = 107,
                latestVersionName = "9.00",
                mandatory = true,
                minimumVersionCode = 108
            )
        )
        assertFalse(
            AppUpdatePolicy.requiresMandatoryUpdate(
                currentVersionName = "9.00",
                currentVersionCode = 108,
                latestVersionName = "9.01",
                mandatory = true,
                minimumVersionCode = 108
            )
        )
    }

    @Test fun mandatoryReleaseWithoutMinimumCodeFallsBackToVersionName() {
        assertTrue(
            AppUpdatePolicy.requiresMandatoryUpdate(
                currentVersionName = "8.90",
                currentVersionCode = 107,
                latestVersionName = "9.00",
                mandatory = true,
                minimumVersionCode = null
            )
        )
        assertFalse(
            AppUpdatePolicy.requiresMandatoryUpdate(
                currentVersionName = "9.00",
                currentVersionCode = 108,
                latestVersionName = "8.90",
                mandatory = true,
                minimumVersionCode = null
            )
        )
    }

    @Test fun acceptsDedicatedAndLegacyReleaseAssetUrls() {
        assertTrue(
            AppUpdatePolicy.isSupportedReleaseAssetUrl(
                "https://github.com/XPANGWAN/MARCO-RX6-RELEASES/releases/download/V9.00/app-arm64-v8a-release.apk"
            )
        )
        assertTrue(
            AppUpdatePolicy.isSupportedReleaseAssetUrl(
                "https://github.com/XPANGWAN/Marco-RX6/releases/download/V8.90/app-universal-release.apk"
            )
        )
        assertFalse(
            AppUpdatePolicy.isSupportedReleaseAssetUrl(
                "https://example.com/MARCO-RX6-RELEASES/releases/download/V9.00/app.apk"
            )
        )
    }
}
