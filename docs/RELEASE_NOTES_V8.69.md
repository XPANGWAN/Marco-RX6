# MARCO RX6 8.69

## Updated download-link detection

- Improve recognition of download links in Blogger templates that use regular paragraphs, divs, or bold labels instead of heading tags.
- Preserve known link snapshots when Blogger temporarily returns an incomplete post body, preventing empty extraction results from creating false link-update events.
- Add discovery diagnostics for posts with extracted links and skipped empty extractions.
- Refresh link-update badge metadata at a one-minute cadence while the app is in the foreground.

## Preserved behavior

- New-game notifications, app-update notifications, mandatory-update handling, FCM delivery, notification preferences and existing notification click routing.
- Existing library, downloads, account, and publishing behavior.
