# MARCO RX6 8.66

## Notifications rebuilt for faster background delivery

- Switches FCM to high-priority data-only messages so Android invokes the app's Firebase messaging service while the app is in the background.
- Posts the text notification immediately; cover artwork is loaded only after the notification is visible.
- Runs the Cloudflare Durable Object notification cycle every 10 seconds.
- Checks new Blogger games, changed game download links, and app releases on a 10-second cadence.
- Sends each newly created game, link-change, or app-update notification directly through FCM without waiting for the generic Firestore queue scan.
- Keeps the generic pending-notification recovery scan at a lower frequency to reduce Firestore quota pressure.
- Raises recovery-queue throughput from 3 to 20 notifications per scan and link-change processing from 1 to 5 updates per cycle.
- Caches eligible device tokens in Durable Object storage for immediate event delivery, while keeping the public health endpoint free of device tokens and user IDs.
- Preserves the existing notification categories, opt-in settings, Firestore inbox, duplicate protection, retry handling, and notification click routing.

## Preserved behavior

- Existing app update download flow and release variants.
- Firebase authentication and device-token registration.
- Telegram notifications and unrelated Worker services.
- Existing in-app notification inbox and link-update badges.
