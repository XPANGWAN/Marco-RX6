# PS4 BinLoader — direct PKG installation

MARCO RX6 uses the DirectPackageInstaller (DPI) payload protocol to hand a compatible PS4 PKG URL to a PS4 running GoldHEN BinLoader.

## Requirements

- PS4 and Android phone on the same local IPv4 network.
- GoldHEN running on the PS4 with BinLoader listening on TCP **9090**.
- A direct HTTPS URL to one complete PS4 `.pkg` file.
- The phone must be reachable from the PS4 over the local network.

## Flow

1. Open a direct PKG link in the MARCO RX6 download browser.
2. Choose **تثبيت على PS4** in the confirmation panel.
3. Enter the PS4 IPv4 address.
4. MARCO RX6 reads the PKG header and, when available, its unencrypted PARAM.SFO metadata using HTTP Range requests.
5. The app starts a temporary callback TCP listener and a temporary manifest HTTP server on the phone.
6. It patches the six-byte callback endpoint placeholder in the bundled DPI payload, then sends that payload to the PS4 over TCP/9090.
7. The PS4 payload connects back to the phone, receives the package descriptor, fetches the JSON manifest, and downloads the PKG from its original HTTPS URL.

The PKG data is not copied through the phone. The PS4 downloads it directly from the supplied URL. This first implementation requires a direct HTTPS link and a host that supports HTTP Range requests for PKG inspection. Links requiring browser cookies, account authorization, or custom request headers may not be accessible to the PS4.

## Payload attribution

The unmodified DPI payload is sourced from [marcussacana/DirectPackageInstaller](https://github.com/marcussacana/DirectPackageInstaller) and is distributed under GPL-3.0. MARCO RX6 changes only the six-byte callback IP/port placeholder in memory at runtime. The corresponding license and notice are in `app/src/main/assets/ps4/`.

A successful handoff means the PS4 accepted the payload callback and fetched the package manifest. It does not prove that the entire PKG download or installation has finished; final installation status is shown by the PS4.
