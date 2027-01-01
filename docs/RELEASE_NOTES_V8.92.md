# MARCO RX6 V8.92 — Experimental notification rebuild

This is an experimental APK build for isolating Android push delivery.

- Adds an authenticated direct FCM test that bypasses Blogger discovery, audience caches and the Durable Object notification queue.
- The test uses the signed-in Firebase ID token and targets only devices registered to that account.
- The test endpoint waits eight seconds before sending so the user can put MARCO in the background.
- The existing production notification pipeline is not replaced by this experiment.
- Integrated into main for the connected Cloudflare and Firebase test path. This remains an experimental APK, not a stable release.

Version code: 109

Stable release publishing is intentionally disabled for this experimental test build.
