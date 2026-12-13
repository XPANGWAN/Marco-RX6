# MARCO RX6 8.57

- Includes the 8.56 startup update-gate behavior: check for a mandatory update while the splash screen is visible, then show the mandatory update immediately after splash without composing the game library first.
- Restores a cached mandatory update after splash, including when the device is offline.
- Keeps periodic foreground update checks at one-minute intervals after startup.
- Retains the flicker-reduced game-library card swap using a single suppressed-layout transaction.
- Fixes Blogger post deletion when the library feed refreshes during the delete request: remove the current entry by stable Blogger post ID or permalink rather than relying only on stale object equality.
- Records the deleted-post tombstone even if the selected in-memory item has already disappeared, preventing cached Blogger feed results from resurrecting the deleted post.
- Adds regression tests for stale selected entries and already-removed entries.
- Preserves existing library, filters, notifications, account, download, and APK installation behavior.

Version code: 74
Version name: 8.57
