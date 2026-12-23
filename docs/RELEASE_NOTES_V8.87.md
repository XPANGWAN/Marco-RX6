# MARCO RX6 8.87

## Library refresh stability
- Keep existing game objects when Blogger returns unchanged content, preventing unnecessary full-card rebuilds and cover reloads.
- Render the library only when a sync adds or actually changes game records.
- Skip rewriting the local library store when a feed contains no changes.
- Keep Blogger access/session refresh independent from visible library rendering.
- Reduce automatic Blogger catalog sync frequency to every 15 minutes while preserving manual refresh and startup sync.

## Compatibility and scope
- Preserve existing favorites, manual platform corrections, local cover paths, download links, link-update timestamps, and Blogger post identity.
- Preserve updated-link badge and notification behavior.
- No unrelated UI or feature changes.
- Version code: 104.
