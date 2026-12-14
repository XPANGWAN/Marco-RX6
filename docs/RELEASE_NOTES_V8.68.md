# MARCO RX6 8.68

## Higher-quality game notification images

- Prefer the original Blogger/Googleusercontent image URL over generated thumbnail variants.
- Select the highest-resolution candidate from Blogger HTML srcset metadata rather than assuming its final entry is the largest.
- Prefer broadly supported JPEG, PNG and WebP responses for Android notification artwork.
- Increase the safe image byte budget to 12 MB and retain high-resolution decoding up to 4096 pixels before Android renders the expanded notification.
- Keep the text notification immediate; cover download remains best-effort and updates the same notification after it is already visible.

## Preserved behavior

- FCM priority, event delivery cadence, deduplication, notification channels and click routing.
- Existing app update flow, user notification preferences, Firebase token registration and Telegram notifications.
