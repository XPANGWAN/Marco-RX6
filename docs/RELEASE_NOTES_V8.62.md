# MARCO RX6 8.62 — Notification system rebuild

## Notification delivery
- Rebuilt FCM delivery to send both notification and data payloads.
- Android can now display push notifications natively while MARCO RX6 is in the background or its activity is not open.
- Foreground delivery continues through the app's Firebase Messaging service.
- Added an application-startup notification channel and a dedicated notification tap action.
- Updated notification tap routing for new games, app updates, and changed download links.

## Device registration
- Rebuilt FCM token registration to cache the latest token locally before cloud registration.
- Tokens received before Firebase Auth finishes restoring are retained and synchronized after the guest/account session becomes available.
- Device records now include a registration schema version and diagnostic app/device metadata.

## Preserved behavior
- Normal and mandatory app update checks remain in place.
- New Blogger game notifications and download-link change notifications remain supported.
- In-app notification inbox and Telegram bot behavior are unchanged.

## Validation
- Worker syntax and regression tests run in the notification deployment workflow.
- Android release build and tests run in GitHub Actions.
