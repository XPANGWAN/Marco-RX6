# MARCO RX6 8.54 — Notification Reliability and Update Checks

- Improves Blogger cursor-gap recovery by persisting the last acknowledged post publication timestamp and using it before the legacy cursor-save timestamp.
- Extends bounded Blogger history scanning so a cursor that has moved beyond the first 100 visible posts can still be reconciled safely.
- Keeps the cursor unchanged whenever the feed cannot safely identify new posts; previously acknowledged posts are never replayed just to clear a gap.
- Batches Firestore link-update notification writes and link-watch state writes to prevent Cloudflare Worker subrequest exhaustion.
- Delivers newly discovered notifications on the next scheduled cycle instead of performing a second expensive Firestore delivery scan in the same cron invocation.
- Hardens mandatory update checks by bypassing stale website/API caches and refreshing the check more frequently.
- Preserves the in-cover “رابط محدّث” badge opposite the PS platform badge.
