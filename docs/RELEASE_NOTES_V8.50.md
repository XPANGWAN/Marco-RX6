# MARCO RX6 8.50 — Link Update Tracker Fixes

- Detects when a download link is added to a post that previously had no recognized download links.
- Matches shared link-update records by Blogger post URL and stable post ID, so badges survive permalink differences.
- Logs Firestore metadata read failures instead of silently hiding them.
- Keeps the existing download, account, library, and push-notification systems intact.
