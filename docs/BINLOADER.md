# PS4 BinLoader — direct PKG installation

MARCO RX6 transfers a PS4 PKG to a console running GoldHEN BinLoader through the DirectPackageInstaller (DPI) payload protocol.

## Requirements

- PS4 and Android phone on the same reachable local IPv4 network.
- GoldHEN running with BinLoader listening on TCP port **9090**.
- A direct HTTPS URL to one complete PS4 `.pkg` file.
- The phone must remain powered on, connected to the same reachable network, and allowed to run MARCO RX6's existing foreground data-sync service. The screen may turn off; a partial Wake Lock is held during the transfer.
- If the source does not implement exact HTTP byte ranges, the app needs temporary cache space for a complete staged copy (PKG size plus a safety margin).

## PKG header validation

The total package size is read from the big-endian `pkg_size` field at offset `0x430` in the 0x1000-byte PS4 PKG header. Offset `0x20` is `body_offset` and must never be used as the total file size. The 36-byte Content ID is validated at offset `0x40`. The 32-byte PackageDigest field is read from offset `0xFE0` and passed unchanged into the DirectPackageInstaller manifest. Its presence and preservation are checked, but MARCO does not claim to independently verify the digest formula or the complete package payload.

## Transfer flow

1. Open a direct PKG link in the MARCO RX6 download browser and choose **تثبيت على PS4**.
2. Enter the PS4 IPv4 address.
3. Resolve supported landing pages/redirects and preserve the source site's request context where safe.
4. Read and validate the PKG magic, declared size, and Content ID; preserve the 32-byte PackageDigest field for the DPI manifest without assuming an unverified hash formula.
5. Probe exact one-byte HTTP ranges at the beginning, middle, and end of the source.
6. If all probes pass, relay exact source byte ranges. If they do not, stage a temporary complete copy in the app cache, validate its actual byte count and PKG identity, then serve local ranges from that copy.
7. Start the phone callback listener and local HTTP manifest/package proxy.
8. Patch the DPI payload's callback address in memory and send the payload to PS4 over TCP/9090.
9. The PS4 connects back, reads the manifest, and requests package pieces. The phone serves each requested range and tracks completed byte coverage.
10. Report transfer completion only after every byte range of every piece has been served. This confirms delivery to the PS4, not completion of console-side installation.

## Large files and splitting

- Piece size is 1 GiB; the current planner supports up to 512 pieces (512 GiB maximum by the planner).
- Piece offsets are contiguous, non-overlapping, and cover the declared PKG size.
- A 500 GB file is within the planner's piece-count limit, but this is not a promise that the phone, storage, network, source host, or PS4 can practically transfer a file of that size.
- When a source lacks reliable byte-range support, staging requires free phone cache space of at least the declared PKG size plus 64 MiB. The app does not enqueue this staged copy as a normal phone download.

## Network, errors, and verification

- Redirects are bounded and must remain HTTPS and pass the app's download URL policy. Cookies and referrers are not forwarded across host changes.
- Upstream range responses must match the requested start, end, total size, and expected response length. Truncated data is not marked complete.
- BinLoader runs inside the existing foreground data-sync service with a partial Wake Lock. Turning off the screen or leaving the Activity should not stop the session; removing the task from Recents normally leaves a foreground service running, but some Android vendors may impose additional battery/background restrictions. Android force-stop, process termination by the OS, network loss, device shutdown, or the Wake Lock's six-hour safety timeout can interrupt the transfer. The current session does not promise automatic recovery after process death.
- A successful transfer status means all package bytes were streamed to the PS4. Check the PS4's download/notification UI for the console-side result; the phone cannot certify that installation completed.

## Payload attribution

The DPI payload is sourced from [marcussacana/DirectPackageInstaller](https://github.com/marcussacana/DirectPackageInstaller) and distributed under GPL-3.0. MARCO RX6 patches the callback IP/port placeholder in memory at runtime. The corresponding license and notice are in `app/src/main/assets/ps4/`.
