# MARCO RX6 Browser Rebuild

This is an isolated clean implementation. It does not call the legacy
DownloadPageDialog, LocalBrowserAdBlocker, DownloadSourceResolver or DownloadRepository.

- core: renderer boundary, HTTP(S)-only navigation policy for top-level and embedded frames, filtered ad redirects/popup destinations, popup lifecycle and tab state.
- adblock: atomic filter snapshots, domain exceptions, hosts-file entries and built-in host rules.
- filter lists: EasyList and EasyPrivacy are fetched over HTTPS from allowlisted hosts, cached in `filesDir/browser-filters`, loaded off the UI thread, and refreshed after 24 hours. Redirects are manually checked, each list is capped at 8 MiB, and cache writes use a temporary file before replacement.
- download: independent Android background transfer queue with bounded, control-character-free cookie/user-agent/referrer headers and safe filename handling.
- destination policy: rejects loopback, link-local, private, carrier-grade NAT, unique-local IPv6 and multicast IP literals. This is a literal-address guard, not DNS-rebinding protection; hostnames are not resolved by this synchronous policy.

The filter parser supports a bounded network-rule subset: domain anchors, URL path patterns,
`*` wildcards, `^` separators, supported `$domain=` scopes, exceptions and hosts-file entries.
Cosmetic selectors, scriptlets, and unsupported modifiers are ignored rather than broadened.
This is not full EasyList grammar support and cannot guarantee removal of every in-page ad
or popup. Parser and URL matching behavior have unit tests.

Android WebView supplies the Chromium-based renderer. This rebuild replaces MARCO's
browser architecture and policies; it preserves HTTP origins by default instead of
forcing HTTPS upgrades, because some legacy sites do not support TLS. Callers can
explicitly request an HTTPS upgrade when appropriate. It does not claim to compile
a private Chromium fork. A custom Chromium distribution would require a separate
upstream Chromium build and long-term security-update pipeline.

Downloads currently use Android DownloadManager. Providers that require POST-body
replay, JavaScript Blob extraction, or provider-specific token handshakes need
dedicated adapters and real-device validation; they are not claimed as supported yet.

Do not route production traffic here until UI, localization, advanced download
handoff and real-device compatibility tests are complete. The legacy browser
remains untouched as the rollback path.
