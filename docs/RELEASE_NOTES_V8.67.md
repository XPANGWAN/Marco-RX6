# MARCO RX6 8.67

## Notification reliability and delivery diagnostics

- Adds a bounded 12-second timeout to each FCM send request so a stalled endpoint cannot hold the notification cycle indefinitely; failed sends continue through the existing retry path.
- Records successful push delivery time, server-side delivery latency, and attempt count on the existing notification document.
- Clears stale retry/error metadata after a successful delivery without deleting or recreating inbox notifications.
- Adds Android diagnostics for FCM transport lag and the time from message receipt to the immediate visible notification.
- Preserves high-priority data-only FCM, direct event delivery, the 10-second discovery cycle, notification categories, user opt-in settings, deduplication, and existing click routing.

## Preserved behavior

- Existing app update download flow and release variants.
- Firebase authentication and device-token registration.
- Firestore inbox and link-update badges.
- Telegram notifications and unrelated Worker services.
