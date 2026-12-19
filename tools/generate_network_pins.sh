#!/usr/bin/env bash
set -euo pipefail

HOST="marcorx6app.dpdns.org"
CERT_DIR="${RUNNER_TEMP:-/tmp}/marco-tls-chain"
mkdir -p "$CERT_DIR"

# Validate the live hostname against the runner's trusted CA store before
# deriving pins. Never pin an unverified or self-signed chain.
if ! openssl s_client -connect "${HOST}:443" -servername "$HOST" -showcerts \
  -verify_hostname "$HOST" -verify_return_error </dev/null 2>&1 | tee "$CERT_DIR/s_client.log" |
  awk -v dir="$CERT_DIR" '
    /-----BEGIN CERTIFICATE-----/ { n++; file=sprintf("%s/cert-%d.pem", dir, n) }
    n > 0 { print > file }
    /-----END CERTIFICATE-----/ { close(file) }
  '; then
  cat "$CERT_DIR/s_client.log" >&2 || true
  echo "::warning::Could not verify the live TLS chain for $HOST; certificate pinning was not injected into this APK."
  exit 0
fi

if [ ! -s "$CERT_DIR/cert-1.pem" ] || [ ! -s "$CERT_DIR/cert-2.pem" ]; then
  cat "$CERT_DIR/s_client.log" >&2 || true
  echo "::warning::The server did not provide a usable leaf and backup certificate; building without certificate pins."
  exit 0
fi

spki_pin() {
  openssl x509 -in "$1" -pubkey -noout |
    openssl pkey -pubin -outform DER |
    openssl dgst -sha256 -binary |
    openssl base64 -A
}

if ! PRIMARY_PIN="$(spki_pin "$CERT_DIR/cert-1.pem" 2>"$CERT_DIR/leaf-pin.log")" ||
   ! BACKUP_PIN="$(spki_pin "$CERT_DIR/cert-2.pem" 2>"$CERT_DIR/backup-pin.log")"; then
  cat "$CERT_DIR/s_client.log" "$CERT_DIR/leaf-pin.log" "$CERT_DIR/backup-pin.log" >&2 2>/dev/null || true
  echo "::warning::Could not derive primary and backup SPKI pins; building without certificate pins."
  exit 0
fi
if [ -z "$PRIMARY_PIN" ] || [ -z "$BACKUP_PIN" ] || [ "$PRIMARY_PIN" = "$BACKUP_PIN" ]; then
  echo "::warning::Could not derive distinct primary and backup SPKI pins; building without certificate pins."
  exit 0
fi

# Keep Sony's legacy HTTP-only CDN exception while pinning only our own host.
cat > app/src/main/res/xml/network_security_config.xml <<XML
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">zeus.dl.playstation.net</domain>
        <domain includeSubdomains="false">ares.dl.playstation.net</domain>
    </domain-config>
    <domain-config cleartextTrafficPermitted="false">
        <domain includeSubdomains="false">${HOST}</domain>
        <pin-set expiration="2028-12-31">
            <pin digest="SHA-256">${PRIMARY_PIN}</pin>
            <pin digest="SHA-256">${BACKUP_PIN}</pin>
        </pin-set>
    </domain-config>
</network-security-config>
XML

echo "Generated verified SHA-256 SPKI primary and backup pins for ${HOST}."