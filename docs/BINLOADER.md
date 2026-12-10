# PS4 BinLoader — direct PKG installation

MARCO RX6 uses the DirectPackageInstaller (DPI) payload protocol to hand a compatible PS4 PKG to a PS4 running GoldHEN BinLoader.

## Requirements

- PS4 and Android phone on the same reachable local IPv4 network.
- GoldHEN running on the PS4 with BinLoader listening on TCP **9090**.
- A direct HTTPS URL to one complete PS4 `.pkg` file.
- The source must allow the phone to read the PKG header. PKGs larger than 2 GB must support exact HTTP byte-range requests.
- The phone must remain awake/connected to the network while the PS4 downloads the package through the temporary local proxy.

## Flow

1. Open a direct PKG link in the MARCO RX6 download browser.
2. Choose **تثبيت على PS4** in the confirmation panel.
3. Enter the PS4 IPv4 address.
4. MARCO RX6 reads and validates the PKG magic, Content ID, declared package size, and header digest.
5. The app uses the browser User-Agent, referrer, and current source-site cookies for requests from the phone. Redirects are followed with a bounded hop count; cookies and referrers are not forwarded across host changes.
6. The app starts a temporary callback TCP listener and a local HTTP proxy on the phone.
7. It patches the six-byte callback IP/port placeholder in the bundled DPI payload, then sends that payload to the PS4 over TCP/9090.
8. The PS4 payload connects back to the phone, receives the package descriptor, fetches the JSON manifest, then requests each piece from the local proxy.
9. The phone fetches each corresponding byte range from the original HTTPS source and streams the exact bytes to the PS4. The app reports transfer completion only after every piece has been fully streamed.

## Large PKG files

The manifest uses independently served pieces, each no larger than 2,000,000,000 bytes. Piece offsets are contiguous, non-overlapping, and cover the complete package. The phone proxy gives each piece a separate local URL; the original full-file URL is never incorrectly repeated as if it were a separate split file.

If the source ignores Range requests or returns a mismatched Content-Range/Content-Length, the app rejects the piece instead of silently assembling a corrupt PKG. Very large files that exceed the supported piece-count limit are rejected before transfer.

## Network and status behavior

- The app distinguishes PKG validation, PS4 connection, callback wait, active transfer, and completed transfer.
- A callback timeout explains that GoldHEN/BinLoader, TCP/9090, and the local network should be checked.
- The phone acts as a relay for package bytes, so keep the app available and avoid switching networks during transfer.
- A completed transfer means all PKG bytes were sent to the PS4. It does **not** prove that console-side package installation has finished; verify the final result on the PS4.

## Payload attribution

The unmodified DPI payload is sourced from [marcussacana/DirectPackageInstaller](https://github.com/marcussacana/DirectPackageInstaller) and is distributed under GPL-3.0. MARCO RX6 changes only the six-byte callback IP/port placeholder in memory at runtime. The corresponding license and notice are in `app/src/main/assets/ps4/`.
