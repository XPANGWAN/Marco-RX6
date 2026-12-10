# PS4 BinLoader transfer

MARCO RX6 can stream a compatible GoldHEN payload directly from an HTTPS download URL to a PS4 on the same local network.

- Open a direct payload download link.
- Choose **BinLoader** in the download confirmation panel.
- Enter the PS4 IPv4 address. The app connects to TCP port **9090**.
- Only files ending in `.bin` are accepted for this destination.
- Keep GoldHEN's BinLoader listener enabled on the PS4 and ensure the phone and console can reach each other over the LAN.

The transfer is streamed in memory from HTTPS to the TCP socket and is not saved to the phone. Ordinary downloads continue to use the existing resumable download manager.

This feature sends payload binaries; it does not install PKG files, game archives, APKs, or arbitrary files on the console. Availability and compatibility depend on the payload and the PS4 listener.
