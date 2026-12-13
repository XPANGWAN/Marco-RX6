# MARCO RX6 8.60

- Hardens the Cloudflare FCM delivery queue: failed sends and temporarily missing device registrations are retried with exponential backoff instead of being left in a stuck `sending` state or permanently skipped.
- Retry attempts are bounded and recorded on each notification; successful delivery clears the retry markers.
- Adds runtime health diagnostics for the 30-second Durable Object poller, last stage outcomes, and FCM delivery counts, without exposing user tokens or account identifiers.
- Keeps Blogger game alerts, download-link change alerts, app-update alerts, mandatory in-app update checks, and notification tap behavior intact.
- Fixes the build workflow so backend-only Worker changes do not trigger redundant APK releases.

Version code: 77
Version name: 8.60
