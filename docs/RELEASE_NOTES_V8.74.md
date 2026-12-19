# MARCO RX6 8.74

## Fixes
- Restore missing game covers when returning to the app after Android has reclaimed their image resources.
- Avoid showing a temporary placeholder while the same cover image is being restored, reducing visible cover flicker.

## Improvements
- Keep cover restoration scoped to image views already attached to the visible app interface.

No unrelated app features or workflows were intentionally changed.
