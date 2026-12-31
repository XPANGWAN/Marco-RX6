#!/usr/bin/env python3
"""Fail the release build if MARCO RX6's security contract is accidentally weakened."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]


def read(path: str) -> str:
    file = ROOT / path
    if not file.is_file():
        raise SystemExit(f"SECURITY CHECK FAILED: missing {path}")
    return file.read_text(encoding="utf-8")


def require(condition: bool, message: str) -> None:
    if not condition:
        raise SystemExit(f"SECURITY CHECK FAILED: {message}")


gradle = read("app/build.gradle.kts")
native_config = read("app/src/main/cpp/security_config.h")
security = read("app/src/main/java/com/marcorx6/library/security/AppSecurity.kt")
activity = read("app/src/main/java/com/marcorx6/library/ui/activity/MainActivity.kt")
blogger = read("app/src/main/java/com/marcorx6/library/network/BloggerApiClient.kt")
drive = read("app/src/main/java/com/marcorx6/library/network/drive/GoogleDriveClient.kt")
rules = read("firestore.rules")

require('getByName("release")' in gradle and "isMinifyEnabled = true" in gradle,
        "release R8 minification must remain enabled")
require("isShrinkResources = true" in gradle,
        "release resource shrinking must remain enabled")

fingerprint = re.search(r'MARCO_EXPECTED_CERT_SHA256\s+"([0-9a-fA-F]{64})"', native_config)
require(fingerprint is not None,
        "native release signing certificate fingerprint must be a 64-character SHA-256")

require("signingCertificateDigests(context)" in security
        and "verifyInstalledPayload(context)" in security
        and "actual.any { it.equals(expected, true) }" in security,
        "runtime must validate both installed signing certificate and packaged payload")
require("!initialized || !trustedSignature || instrumentationDetected" in security,
        "sensitive operations must fail closed on untrusted or instrumented release builds")

require("BuildConfig.DEBUG -> DebugAppCheckProviderFactory.getInstance()" in activity,
        "debug builds must retain the registered Firebase App Check debug provider")
require("BuildConfig.PLAY_DISTRIBUTION -> PlayIntegrityAppCheckProviderFactory.getInstance()" in activity,
        "Play distribution builds must use Play Integrity")
require("else -> null" in activity,
        "GitHub/Telegram sideload builds must not be forced to use Play Integrity")
require("FirebaseAppCheck.getInstance().installAppCheckProviderFactory(it)" in activity,
        "selected Firebase App Check provider must be installed")

require("AppSecurity.requireTrustedForSensitiveNetwork()" in blogger,
        "Blogger write client must enforce app integrity before requests")
require("AppSecurity.requireTrustedForSensitiveNetwork()" in drive,
        "Google Drive upload client must enforce app integrity before requests")

require("rules_version = '2';" in rules and "// Everything else stays denied by default." in rules,
        "Firestore rules must retain explicit default-deny posture")

print("MARCO RX6 security contract: PASS")
