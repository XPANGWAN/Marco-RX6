# MARCO RX6 8.59

- Fixes Firestore quota detection so HTTP 429 and RESOURCE_EXHAUSTED responses correctly trigger stage-specific backoff.
- Keeps Blogger discovery, download-link discovery, app-update discovery, and FCM delivery isolated so one failing stage cannot block the others.
- Preserves detected download-link changes until at least one eligible user can receive the alert; changes are not silently acknowledged when nobody is opted in.
- Gives each distinct link change its own stable event identity, preventing duplicate alerts across multiple accounts on one device without suppressing future changes to the same game.
- Adds automated notification-worker regression tests and makes the production health check verify the exact deployed build.
- Preserves existing app-update notifications, mandatory-update behavior, game alerts, notification taps, and existing app features.

Version code: 76
Version name: 8.59
