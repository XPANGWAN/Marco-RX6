# MARCO RX6 8.56

- Mandatory update decision is checked during the splash screen before the first game-library composition.
- A confirmed mandatory update is shown immediately after the splash screen; the library is not composed behind it.
- Cached mandatory-update state is also shown after the splash, including when the device is offline.
- The first startup update check defers its dialog until the splash has completed, avoiding overlapping startup windows.
- Foreground periodic update polling begins only after the initial startup gate has completed.
- Game-library card content is swapped in one suppressed-layout transaction to prevent an intermediate blank frame during refreshes.
- Existing library data, filters, navigation, download, and update installation flows are retained.

Version code: 73
Version name: 8.56
