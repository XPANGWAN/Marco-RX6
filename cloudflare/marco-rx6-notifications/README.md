# MARCO RX6 Push Service

A Cloudflare Worker with a ten-second Durable Object alarm for Blogger discovery, link-change detection, app-release detection, and Firebase Cloud Messaging delivery.

## Deployment

- Worker name: `marco-rx6-notifications`
- Build directory: `cloudflare/marco-rx6-notifications`
- Deploy command: `npx wrangler deploy`
- Cron: `*/1 * * * *` (keeps the poller initialized); Durable Object alarm: every 10 seconds
- New-game, link-change, and app-release discovery: every 10 seconds
- Newly created game/link/app-update notifications are sent directly through FCM immediately after their Firestore document is created
- Generic pending-notification recovery scan: once per minute
- Recovery batch: up to 20 items per scan
- Required encrypted secret: `FCM_SERVICE_ACCOUNT_JSON`

The JSON secret must be a Google service-account key from project
`marco-rx6-v2`, with a client email ending in
`@marco-rx6-v2.iam.gserviceaccount.com`. Never commit the JSON or share its private key.

## Behavior

1. Checks the MARCO Blogger feed every 10 seconds for new games.
2. On the first successful run, stores the newest post as a baseline and sends no historical alerts.
3. Queues deterministic per-user notifications only for users with a device whose `blogNotificationsEnabled` flag is true.
4. Sends newly created game, link-change, and app-update notifications directly through high-priority data-only FCM HTTP v1 without waiting for a collection-group scan. Android's `FirebaseMessagingService` posts the text notification immediately and loads cover art afterward. A slower one-minute Firestore scan remains as a recovery path for other pending notifications.
5. Blog notifications go only to opted-in devices; other app notifications go to all registered devices for that user.
6. Updates delivery state to `sent` or `skipped_no_devices`; temporary failures remain pending for retry.

## Endpoints

- `/` returns `Use the scheduled trigger.`
- `/health` returns a small readiness response. It does not validate Firebase credentials or send a push.

## Required Google Cloud roles

- Firebase Cloud Messaging API Admin
- Cloud Datastore User (`roles/datastore.user`)

Enable Firebase Cloud Messaging API and Cloud Firestore API in project `marco-rx6-v2`.


## App update notifications

- Every 10-second discovery cycle checks `XPANGWAN/MARCO-RX6-RELEASES` first, then falls back to the original `XPANGWAN/Marco-RX6` release feed until the new repository has a stable release; newly queued update alerts are sent immediately.
- The first cycle stores the current release as a baseline and deliberately sends no historical update alert.
- When a new stable release tag appears, one deterministic notification is queued per user with at least one Android device opted into notifications.
- App update alerts are delivered only to opted-in Android devices and include the trusted GitHub Release page URL.
- Tapping an app update alert opens that release page; Blogger and other notifications continue to open MARCO.
- No extra webhook secret or manual release action is required. The existing Firebase service-account secret and one-minute cron keep the Durable Object alive; its alarm runs the notification pipeline every 10 seconds.
