# MARCO RX6 Browser Rebuild

This is an isolated clean implementation. It does not call the legacy
DownloadPageDialog, LocalBrowserAdBlocker, DownloadSourceResolver or DownloadRepository.

- core: renderer boundary, HTTP(S)-only main-frame navigation policy, popup lifecycle and tab state.
- adblock: independent atomic filter snapshots, domain exceptions, hosts-file entries and built-in host rules.
- download: independent Android background transfer queue with cookie, user-agent and referrer propagation.

The current filter parser intentionally supports host/domain rules, not the complete
EasyList cosmetic and URL-pattern grammar. Unsupported rules are ignored instead of
being interpreted as broad blocking rules. A full maintained filter-list parser and
cosmetic filtering layer remain future work.

Android WebView supplies the Chromium-based renderer. This rebuild replaces MARCO's
browser architecture and policies; it preserves HTTP origins by default instead of forcing HTTPS upgrades, because some legacy sites do not support TLS. Callers can explicitly request an HTTPS upgrade when appropriate. It does not claim to compile a private Chromium
fork. A custom Chromium distribution would require a separate upstream Chromium
build and long-term security-update pipeline.

Downloads currently use Android DownloadManager. Providers that require POST-body
replay, JavaScript Blob extraction, or provider-specific token handshakes need
dedicated adapters and real-device validation; they are not claimed as supported yet.

Do not route production traffic here until UI, navigation interception, popup
lifecycle, filter-list persistence, advanced download handoff and real-device tests
are complete. The legacy browser remains untouched as the rollback path.
