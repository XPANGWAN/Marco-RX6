# MARCO RX6 Browser Rebuild

This is an isolated clean implementation. It does not call the legacy
DownloadPageDialog, LocalBrowserAdBlocker, DownloadSourceResolver or DownloadRepository.

- core: renderer boundary, safe navigation policy and lifecycle.
- adblock: independent request filter snapshots and exceptions.
- download: independent background transfer queue with cookie, UA and referrer propagation.

Android WebView supplies the Chromium-based renderer. This rebuild replaces MARCO's
browser architecture and policies; it does not claim to compile a private Chromium
fork. A custom Chromium distribution would require a separate upstream Chromium
build and long-term security-update pipeline.

Do not route production traffic here until UI, navigation interception, popup
lifecycle, filter-list persistence, download handoff and real-device tests are complete.
The legacy browser remains untouched as the rollback path.
