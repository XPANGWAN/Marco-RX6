# MARCO RX6 8.51 — Link Badge and Performance

- Strengthens link-update matching across numeric Blogger IDs, full Blogger tag IDs, post URLs, and normalized Arabic/Latin titles.
- Uses the newest matching update timestamp instead of stopping at the first identity match.
- Displays the “رابط محدّث” indicator in a dedicated row below the game cover so it is not hidden by image overlays.
- Keeps badge metadata reads bounded to the newest 500 records and reuses the in-memory sync cache to avoid repeated Firestore reads.
- Carries forward the V8.50 notification, link tracking, inbox, and Cloudflare delivery improvements.
- Preserves the existing library, downloads, account, platform ordering, and notification preferences.
