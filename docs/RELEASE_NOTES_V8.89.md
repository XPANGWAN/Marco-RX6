# MARCO RX6 8.89

## Browser and download rebuild
- Introduced the rebuilt in-app browser workspace with tabs, navigation, popup handling, lifecycle cleanup, and renderer-crash recovery.
- Added centralized HTTP(S) request policy and request-level ad and popup filtering with cached filter lists.
- Reworked browser downloads around Android DownloadManager while preserving the existing resumable game-download workflow.
- Restored PKG detection and the choice between downloading to the phone or sending the package to PS4 through BinLoader.
- Added ADM and 1DM external download-manager handoff, including installation checks and Google Play installation guidance.
- Added Arabic, English, French, and Spanish translations for the new download-manager prompts.
- Fixed WebView request interception to avoid accessing WebView state from a background thread.

## Compatibility notes
- Android WebView supplies the Chromium rendering runtime; this is not a separately bundled Chromium fork.
- Some protected hosts may still require normal site interaction and may not expose a direct downloadable URL.
- Filter-list support covers a safe subset of EasyList syntax.
- Provider-specific POST, token, and Blob download adapters are not included in this release.

## Validation
- Unit tests passed.
- Android lint passed.
- Signed ARM64, ARM32, and Universal APK builds passed.
- Release/debug signing-certificate checks and native payload integrity checks passed.
- Version code: 106.
