# MARCO RX6 8.69

## Notification reliability completion

- Preserve high-priority data-only FCM delivery and the existing Android notification channel, preferences, deduplication and click actions.
- Record notification discovery/creation time, send start, FCM acceptance time/result, accepted device count, and end-to-end delivery latency without exposing device tokens.
- Remove only tokens explicitly reported by FCM as UNREGISTERED; do not delete tokens for INVALID_ARGUMENT, authentication, quota or transient errors.
- When a token is confirmed expired, remove cached Firestore device registrations containing that same token and invalidate related audience/device caches.
- When FCM rotates a token, register the new token first and then remove the previous token document for that account.
- Log FCM deleted-message callbacks for diagnostics.
- Validate link-update notification destinations against the official Blogger host before opening them.
- Keep existing retry/backoff, claim guard, poller cadence, image enhancement, app update flow, Firebase authentication, Telegram and website behavior.

## Validation

- Worker regression tests cover explicit UNREGISTERED cleanup classification and delivery telemetry.
- Android release unit tests, lint, signed APK builds and certificate checks run in GitHub Actions.
