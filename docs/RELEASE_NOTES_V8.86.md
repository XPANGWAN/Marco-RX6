# MARCO RX6 8.86

## Updated-link notification and badge reliability
- Added Blogger `media$thumbnail` as a fallback source for game-cover images in link-update notifications.
- Added revision-aware link-update event IDs based on the Blogger post update timestamp. Reverting a post to a previously used download URL set now creates a distinct event, while retries for the same edit keep the same ID.
- Expanded updated-post discovery from a single 30-entry feed page to up to four pages (200 posts) per polling cycle.
- Prevented already-delivered FCM messages from entering the asynchronous image-decoration path, so a duplicate push cannot re-post a dismissed notification while adding its cover.
- Paginated Android Firestore link-update metadata reads instead of limiting badge lookup to the newest 500 records.
- Compared normalized download URL destinations rather than JSON order or translated button labels when determining local link changes.
- Preserved known download links when an incomplete Blogger extraction returns an empty result.

## Compatibility and scope
- Preserved the existing library UI, game-card layout, platform navigation, and unrelated notification types.
- Version code: 103.
