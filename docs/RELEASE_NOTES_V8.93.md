# MARCO RX6 V8.93 — Copyable FCM diagnostics

This is an experimental APK build for diagnosing Android push delivery.

- Adds a diagnostic report after every direct FCM test, including HTTP status, failure stage, safe error reason, device counts and per-device FCM response codes.
- Adds a **Copy diagnostic report** action so the report can be pasted into support chat.
- Never includes Firebase ID tokens, FCM registration tokens or user IDs in the copied report.
- The Worker returns safe stage and FCM error details instead of a generic HTTP 502 response.
- Keeps the isolated direct FCM test separate from the normal Blogger notification queue.

Version code: 110

This is an experimental APK, not a stable release. Stable release publishing remains disabled.
