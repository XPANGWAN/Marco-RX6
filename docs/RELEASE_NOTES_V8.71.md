# MARCO RX6 8.71

## What's new

- Redesigned library navigation with quick access to Games, Themes, Tools, and Save Data.
- Unified platform section cards across PS1, PS2, PS2 Arabic, PS3, PS3 Arabic, PS4, and PS5.
- Added a redesigned Tools hub with vector-icon cards.
- Added a clearer primary game download action and organized alternative mirrors.
- Added an FTP file manager for compatible PS4/PS5 FTP servers:
  - Browse remote folders and files.
  - Upload and download individual files and complete folders.
  - Create folders, rename, move to a full remote path, and delete items.
  - Run transfers in a foreground service with progress notifications and power/network locks.
- Added ZIP, 7Z, and RAR extraction, including split and password-protected archives, to phone storage or directly to a console over FTP.
- Kept the existing accent palettes, light/dark appearance options, account flows, notifications, Blogger tools, and PS4 BinLoader path.

## Important notes

- FTP requires a compatible FTP server already running on the console. Standard FTP is unencrypted; use a trusted local network.
- Direct-to-console extraction does not save extracted output files on the phone, but the original archive may be staged temporarily in the app cache and removed after processing.
- Direct PS4 PKG transfer uses BinLoader on TCP port 9090. The app validates the package header and transfer completeness. Sources without byte-range support may require a temporary cache fallback.
- PS5 FTP file management depends on the FTP server available on the console; this release does not add PS5 PKG installation.

## Compatibility

- Minimum Android: 8.0 (API 26)
- Target SDK: 36
- App version: 8.71
- Version code: 88
