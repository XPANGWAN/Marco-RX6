# MARCO RX6 8.55

## Mandatory update detection
- Check the official update endpoint immediately whenever the app returns to the foreground, without waiting for the previous check cooldown.
- Repeat the check every 60 seconds while the app remains in the foreground.
- Stop foreground polling when the Activity pauses.
- Prevent overlapping update requests while a previous request is still running.
- Keep the previously confirmed mandatory-update dialog cache so a known required update can be shown at startup before the library is rendered.
- Preserve the existing APK download and Android installation hand-off.

## Release
- Version code: 72
- Version name: 8.55
