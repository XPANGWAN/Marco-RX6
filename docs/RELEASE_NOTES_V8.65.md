# MARCO RX6 8.65

## Fixes
- Fixed in-app APK update downloads by preferring the exact published GitHub release asset URL for the selected device variant.
- Added unique APK filenames for each download attempt so a previous or partial download does not block retrying.
- Extended the download monitoring timeout to 30 minutes for larger APK downloads and slower connections.
- Kept the official download-page fallback when a direct release asset URL is unavailable.

## Included variants
- ARM64
- ARM32
- Universal
