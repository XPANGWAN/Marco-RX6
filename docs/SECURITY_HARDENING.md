# MARCO RX6 security hardening

This document describes the security controls added to the Android application and their boundaries.

## Build protection

- Release builds already use R8 optimization/obfuscation and resource shrinking.
- Additional keep rules preserve the existing WorkManager worker entry points and the JNI bridge required by the native security library.
- The Android NDK builds `libmarco_security.so` for the app's supported ARM ABIs.
- The release signing certificate's SHA-256 digest is embedded in native code. CI verifies that the configured digest matches the APK signing certificate before accepting the build.
- The official update API, public Blogger feed proxy, notification feed, website URL and official host validation value are stored as XOR-obfuscated native byte arrays and decoded only when requested at runtime. CI checks that these first-party host strings do not remain in DEX or native-library plaintext. These are public endpoints, not secret credentials.

## Runtime checks

- The installed package signing certificate is compared with the expected release certificate.
- Debugger, Frida and Xposed indicators are treated as strong instrumentation signals for sensitive app-owned operations.
- Root and emulator indicators are diagnostic only. They do not close the app or block legitimate users merely for using a rooted device or emulator.
- Blogger write requests and Google Drive cover uploads are denied when the signing or strong-instrumentation checks fail.
- Firebase Authentication, Firestore and messaging flows are not globally blocked by these client-side heuristics. Firebase App Check configuration remains controlled by the existing app distribution mode and backend enforcement.

## Transport protection

- Cleartext traffic remains disabled by default.
- The two existing Sony CDN HTTP exceptions are retained for legacy PlayStation package links.
- CI attempts to validate the live TLS chain for `marcorx6app.dpdns.org`, calculate SHA-256 SPKI pins for the leaf and issuing certificate, and inject a primary and backup pin into the packaged Android Network Security Config. If the live chain cannot be verified or a backup certificate is unavailable, CI emits a warning and continues without pinning; this control is therefore pending until the host provides a verifiable chain.
- The pin set has an expiry date and must be refreshed before certificate/key rotation. If both pinned keys are replaced, older installed builds may be unable to reach the update API until a compatible update is installed.
- Android Network Security Config applies to app-process platform networking such as `HttpURLConnection` and WebView. System-managed DownloadManager transfers may use the system process's trust configuration rather than the app's pin set.

## Important limitations

- Obfuscation and JNI increase reverse-engineering effort; they do not make client-side strings or public API keys secret.
- Real administrative credentials, service-account keys and long-lived server secrets must remain server-side.
- Root/emulator checks are heuristic and can be bypassed. They are not used as a sole reason to deny access.
- Release builds perform a preliminary R8 build, generate a SHA-256 manifest for every DEX entry and every packaged native library except `libmarco_security.so`, then embed that manifest in the final native library and rebuild the APK. At startup, the app hashes the installed DEX/native payload entries and compares them with the native manifest before allowing sensitive network operations. The security library itself is excluded from its own hash to avoid a circular build dependency; APK signing authenticates it at installation time. Debug builds skip the payload check for development.
- Certificate pinning must be managed as part of the server certificate rotation process, with both primary and backup keys kept current.

The goal is layered protection without terminating the app or removing existing library, download, notification, account or Drive features for ordinary users.
