# MARCO RX6 8.63 — FCM device registration fix

## Root cause
The Android device-registration payload contained diagnostic metadata fields that were not permitted by the deployed Firestore security rules. Firestore therefore rejected the entire device document write, leaving the Cloudflare notification Worker without an eligible FCM token for the installation.

## Fix
- Restrict the device document payload to the exact fields allowed by `firestore.rules`: `token`, `platform`, `blogNotificationsEnabled`, `appUpdateNotificationsEnabled`, and `updatedAt`.
- Keep the SHA-256 token hash as the Firestore document ID; it is not duplicated as a document field.
- Preserve local token caching, auth-session retry, and token refresh registration.
- Log successful or failed Firestore registration so a rejected device write is visible in Android diagnostics.

## Preserved behavior
- FCM notification and data payload delivery, including native Android background display.
- In-app notification inbox, app updates, mandatory updates, Blogger game alerts, and download-link alerts.
- Telegram bot and all unrelated app features remain unchanged.

## Validation
- Android unit tests, lint, signed APK builds, and release publication are checked by GitHub Actions.
