# MARCO RX6 8.53 — Worker Budget and Cover Badge

- Moves the “رابط محدّث” badge onto the game cover, in the top-right corner opposite the PS platform badge.
- Keeps the badge conditional on a recent confirmed link update and removes the separate row beneath the game title.
- Repositions the favorite marker to the lower-left cover corner to prevent overlap with the new badge and language badge.
- Caps link-update processing to one changed game per cron cycle; remaining changed games stay uncommitted and are processed on later cycles.
- Reduces baseline writes and Blogger cursor-gap page scanning, and limits each notification delivery pass to eight pending items to protect Cloudflare's subrequest budget.
- Preserves Firestore link-watch snapshots until corresponding notifications and update metadata are safely written.
