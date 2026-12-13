# MARCO RX6 8.52 — Notification Reliability and Image Quality

- Fixes Cloudflare Worker subrequest exhaustion by replacing per-post link-watch document reads with bounded Firestore batch queries.
- Limits first-time link-watch baseline writes per cron cycle so a large initial scan cannot consume the entire Worker request budget.
- Skips the second pending-notification scan on empty discovery cycles; newly queued notifications are still delivered immediately.
- Requests Blogger's original uploaded image variant for notification covers instead of the smaller resized thumbnail variant.
- Improves Android expanded-notification image handling with a larger safe download budget, higher decode resolution, and HTTPS redirect validation.
- Preserves the V8.51 link-update matching, visible update badge, notification inbox, delivery deduplication, and platform ordering.
